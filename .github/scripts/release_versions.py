"""Validate the core and MCP Maven version contract before release."""

import argparse
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
VERSION_PATTERN = re.compile(
    r"^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"
    r"(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$"
)


def parse_version(version: str) -> tuple[int, int, int]:
    """Return numeric SemVer components, rejecting malformed prereleases."""
    match = VERSION_PATTERN.fullmatch(version)
    if not match:
        raise ValueError(f"Invalid release version: {version!r}")
    prerelease = match.group(4)
    if prerelease and any(
        part.isdigit() and len(part) > 1 and part.startswith("0")
        for part in prerelease.split(".")
    ):
        raise ValueError(f"Invalid numeric prerelease identifier: {version!r}")
    return tuple(int(match.group(index)) for index in (1, 2, 3))


def validate_versions(core: str, dependency: str, server: str, combined: bool) -> None:
    """Require the server and its core dependency to match the release policy."""
    core_parts = parse_version(core)
    parse_version(dependency)
    server_parts = parse_version(server)
    if dependency != core:
        raise ValueError(f"MCP core revision {dependency!r} does not match {core!r}")
    if combined:
        if server != core:
            raise ValueError("A combined release requires identical core and MCP versions")
    elif server != core and not (
        server_parts[:2] == core_parts[:2] and server_parts[2] > core_parts[2]
    ):
        raise ValueError("MCP must match core or use a higher patch on the same major/minor")


def read_versions(root: Path) -> tuple[str, str, str]:
    """Read the explicit project versions from the two Maven descriptors."""
    core_pom = ET.parse(root / "pom.xml").getroot()
    mcp_pom = ET.parse(root / "neqsim-mcp-server" / "pom.xml").getroot()
    values = (
        core_pom.findtext("m:properties/m:revision", namespaces=NAMESPACE),
        mcp_pom.findtext("m:properties/m:revision", namespaces=NAMESPACE),
        mcp_pom.findtext("m:version", namespaces=NAMESPACE),
    )
    if any(not value or not value.strip() for value in values):
        raise ValueError("Core, MCP dependency, and MCP artifact versions must be explicit")
    return tuple(value.strip() for value in values)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--combined", action="store_true")
    args = parser.parse_args()
    try:
        versions = read_versions(args.root)
        validate_versions(*versions, combined=args.combined)
    except (OSError, ET.ParseError, ValueError) as error:
        print(f"Release version validation failed: {error}", file=sys.stderr)
        return 1
    print(f"Core: {versions[0]}; MCP dependency: {versions[1]}; MCP: {versions[2]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
