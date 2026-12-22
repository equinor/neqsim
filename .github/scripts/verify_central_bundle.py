"""Verify the offline Central bundle before allowing a release deployment."""

import argparse
import hashlib
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path


def verify_bundle(bundle: Path, version: str) -> None:
    """Verify reactor coordinates, attached artifacts, checksums and signatures."""
    namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
    with zipfile.ZipFile(bundle) as archive, tempfile.TemporaryDirectory() as directory:
        names = archive.namelist()
        for artifact in ("neqsim-parent", "neqsim-process", "neqsim"):
            base = f"com/equinor/neqsim/{artifact}/{version}/{artifact}-{version}"
            suffixes = [".pom"]
            if artifact != "neqsim-parent":
                suffixes += [".jar", "-sources.jar", "-javadoc.jar"]
            for suffix in suffixes:
                name = base + suffix
                for entry in (name, name + ".asc", name + ".sha256"):
                    if names.count(entry) != 1:
                        raise ValueError(f"Expected exactly one {entry} in {bundle}")
                path = Path(directory) / (artifact + suffix)
                with archive.open(name) as source, path.open("wb") as target:
                    shutil.copyfileobj(source, target)
                with path.open("rb") as source:
                    digest = hashlib.file_digest(source, "sha256").hexdigest()
                if digest != archive.read(name + ".sha256").decode("ascii").strip():
                    raise ValueError(f"Checksum mismatch: {name}")
                signature = Path(directory) / (artifact + suffix + ".asc")
                signature.write_bytes(archive.read(name + ".asc"))
                subprocess.run(
                    ["gpg", "--batch", "--verify", str(signature), str(path)],
                    check=True,
                )
                if suffix == ".pom":
                    pom = ET.parse(path).getroot()
                    actual = tuple(
                        pom.findtext(f"m:{field}", namespaces=namespace)
                        for field in ("groupId", "artifactId", "version")
                    )
                    expected = ("com.equinor.neqsim", artifact, version)
                    if actual != expected:
                        raise ValueError(f"Incorrect POM coordinates: {actual!r}")
                else:
                    with zipfile.ZipFile(path) as jar:
                        entries = jar.namelist()
                        if suffix == ".jar":
                            present = "neqsim/thermo/system/SystemSrkEos.class" in entries
                        else:
                            extension = ".java" if suffix == "-sources.jar" else ".html"
                            present = any(entry.endswith(extension) for entry in entries)
                        if not present:
                            raise ValueError(f"Missing expected contents: {name}")
    print(f"Verified signed reactor bundle for {version}")


def main() -> None:
    """Run the bundle verifier from the command line."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("version")
    args = parser.parse_args()
    verify_bundle(args.bundle, args.version)


if __name__ == "__main__":
    main()
