"""Locate artifacts produced by the MCP server build."""

import xml.etree.ElementTree as ET
from pathlib import Path


def mcp_runner_jar(pom_path: Path = Path(__file__).parent / "pom.xml") -> Path:
    """Resolve the runner from the server POM's literal artifact version."""
    project = ET.parse(pom_path).getroot()
    version = project.findtext("{*}version")
    if not version or not version.strip() or "$" in version:
        raise ValueError(f"Missing literal MCP server version in {pom_path}")
    version = version.strip()
    return pom_path.parent / "target" / f"neqsim-mcp-server-{version}-runner.jar"
