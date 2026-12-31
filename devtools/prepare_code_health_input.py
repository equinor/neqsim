#!/usr/bin/env python3
"""Prepare a canonical class archive for order-sensitive static analyzers.

SpotBugs enumerates directories in filesystem order. A single archive with sorted
entries supplies the same complete class order on local and hosted filesystems.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ARCHIVE = "neqsim-classes.jar"


def prepare(classes: Path, output: Path, additional_classes=()) -> dict:
    """Archive every compiled class, rejecting empty or ambiguous input."""
    output = output.resolve()
    sources = {}
    for directory in (classes, *additional_classes):
        if directory.is_symlink() or any(p.is_symlink() for p in directory.rglob("*")):
            raise ValueError("Compiled-class file and directory symlinks are not supported")
        directory = directory.resolve()
        if output == directory or output.is_relative_to(directory):
            raise ValueError("Analysis output must be outside the compiled-class directory")
        found = list(directory.rglob("*.class"))
        if not found:
            raise ValueError(f"No compiled classes found in {directory}; compile before analysis")
        for source in found:
            name = source.relative_to(directory).as_posix()
            if name in sources:
                raise ValueError("Duplicate class in analysis inputs: " + name)
            sources[name] = source
    output.mkdir(parents=True, exist_ok=True)
    unexpected = [
        p.name for p in output.iterdir() if p.name not in {ARCHIVE, "manifest.json"}
    ]
    if unexpected:
        raise ValueError(
            "Unexpected files in analysis-only directory: "
            + ", ".join(sorted(unexpected))
        )
    descriptor, temporary = tempfile.mkstemp(
        prefix=".classes-", suffix=".tmp", dir=output
    )
    os.close(descriptor)
    digest = hashlib.sha256()
    try:
        with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_STORED) as archive:
            for name, source in sorted(sources.items()):
                content = source.read_bytes()
                # Fixed metadata plus stored bytes avoids clock, permission and zlib drift.
                entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
                entry.create_system = 3
                entry.external_attr = 0o100644 << 16
                archive.writestr(entry, content)
                digest.update(
                    name.encode("utf-8") + b"\0" + hashlib.sha256(content).digest()
                )
        destination = output / ARCHIVE
        os.replace(temporary, destination)
    finally:
        Path(temporary).unlink(missing_ok=True)
    manifest = {
        "schema_version": 1,
        "format": "sorted-class-archive-v1",
        "archive": ARCHIVE,
        "classes": len(sources),
        "class_content_sha256": digest.hexdigest(),
        "archive_sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
    }
    (output / "manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    return manifest


def main(argv=None) -> int:
    """Prepare the exact input used by the opt-in Maven code-health profile."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classes", type=Path)
    parser.add_argument("--additional-classes", type=Path, action="append", default=[])
    parser.add_argument(
        "--output", type=Path, default=ROOT / "target/code-health-input"
    )
    args = parser.parse_args(argv)
    try:
        classes = args.classes or ROOT / "neqsim-process/target/classes"
        additional = args.additional_classes
        if args.classes is None:
            additional = [
                ROOT / "neqsim-thermo/target/classes",
                ROOT / "neqsim-mcp-server/target/classes",
                *additional,
            ]
        manifest = prepare(classes, args.output, additional)
    except (OSError, ValueError) as error:
        parser.exit(1, str(error) + "\n")
    print(f"Prepared {manifest['classes']} classes in canonical archive order")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
