"""CI-safe tests for the Maven Central bundle verification gate."""

import hashlib
import importlib.util
import io
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from unittest.mock import patch

REPOSITORY = Path(__file__).resolve().parents[2]
SCRIPT = REPOSITORY / ".github/scripts/verify_central_bundle.py"
SPEC = importlib.util.spec_from_file_location("verify_central_bundle", SCRIPT)
VERIFIER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFIER)
POM = {"m": "http://maven.apache.org/POM/4.0.0"}


def module_path(module: Path, value: str) -> Path:
    """Resolve a POM path that is relative to the module's base directory."""
    return (module / value.replace("${project.basedir}/", "")).resolve()


def jar(entry: str) -> bytes:
    """Create a small JAR with one required content entry."""
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        archive.writestr(entry, b"content")
    return data.getvalue()


class ReleaseBundleTest(unittest.TestCase):
    """Require all reactor artifacts and reject missing or modified content."""

    def create_bundle(self, bundle: Path, *, bad_checksum=False, missing=False):
        """Create a synthetic bundle with matching artifact metadata."""
        version = "4.0.0-alpha.1"
        with zipfile.ZipFile(bundle, "w") as archive:
            for artifact in ("neqsim-parent", "neqsim-process", "neqsim"):
                base = f"com/equinor/neqsim/{artifact}/{version}/{artifact}-{version}"
                pom = (
                    '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                    f"<groupId>com.equinor.neqsim</groupId><artifactId>{artifact}</artifactId>"
                    f"<version>{version}</version></project>"
                ).encode()
                files = {".pom": pom}
                if artifact != "neqsim-parent":
                    files.update({
                        ".jar": jar("neqsim/thermo/system/SystemSrkEos.class"),
                        "-sources.jar": jar("Example.java"),
                        "-javadoc.jar": jar("index.html"),
                    })
                for suffix, content in files.items():
                    name = base + suffix
                    archive.writestr(name, content)
                    if not (missing and artifact == "neqsim" and suffix == "-sources.jar"):
                        archive.writestr(name + ".asc", b"signature")
                    digest = hashlib.sha256(content).hexdigest()
                    if bad_checksum and artifact == "neqsim-process" and suffix == ".jar":
                        digest = "0" * 64
                    archive.writestr(name + ".sha256", digest)

    @patch.object(VERIFIER.subprocess, "run")
    def test_complete_bundle_checks_each_signature(self, verify):
        with tempfile.TemporaryDirectory() as directory:
            bundle = Path(directory) / "bundle.zip"
            self.create_bundle(bundle)
            VERIFIER.verify_bundle(bundle, "4.0.0-alpha.1")
            self.assertEqual(verify.call_count, 9)

    @patch.object(VERIFIER.subprocess, "run")
    def test_missing_signature_and_bad_checksum_fail(self, verify):
        with tempfile.TemporaryDirectory() as directory:
            bundle = Path(directory) / "bundle.zip"
            for options, message in (
                ({"missing": True}, "Expected exactly one"),
                ({"bad_checksum": True}, "Checksum mismatch"),
            ):
                with self.subTest(options=options):
                    self.create_bundle(bundle, **options)
                    with self.assertRaisesRegex(ValueError, message):
                        VERIFIER.verify_bundle(bundle, "4.0.0-alpha.1")
        self.assertTrue(verify.called)


class ReleaseProfileLayoutTest(unittest.TestCase):
    """Keep the distribution's source and Javadoc archives tied to the process module."""

    def test_process_documentation_is_copied_from_the_process_build_directory(self):
        process = REPOSITORY / "neqsim-process"
        distribution = REPOSITORY / "neqsim-distribution"
        build_directory = ET.parse(process / "pom.xml").getroot().findtext(
            "m:build/m:directory", default="target", namespaces=POM
        )
        copied_from = ET.parse(distribution / "pom.xml").getroot().findtext(
            "m:profiles/m:profile[m:id='release']//m:execution"
            "[m:id='copy-process-documentation']//m:resource/m:directory",
            namespaces=POM,
        )
        self.assertIsNotNone(copied_from, "release profile no longer copies the archives")
        self.assertEqual(
            module_path(distribution, copied_from), module_path(process, build_directory)
        )


if __name__ == "__main__":
    unittest.main()
