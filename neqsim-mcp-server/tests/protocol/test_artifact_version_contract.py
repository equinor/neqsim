"""Verify that the packaged MCP server contains the repository's exact core version."""

import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
MCP_SERVER_ROOT = REPOSITORY_ROOT / "neqsim-mcp-server"
MCP_ARTIFACT = MCP_SERVER_ROOT / "target"
MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
CORE_METADATA = "META-INF/maven/com.equinor.neqsim/neqsim/pom.properties"


def _read_revision(pom_path: Path) -> str:
    """Return a project's Maven revision property."""
    project = ET.parse(pom_path).getroot()
    revision = project.findtext("m:properties/m:revision", namespaces=MAVEN_NAMESPACE)
    if not revision:
        raise AssertionError("Missing Maven revision property in {}".format(pom_path))
    return revision


def _read_core_version_from_jar(jar_path: Path) -> str:
    """Return the NeqSim core version recorded inside the MCP uber-JAR."""
    with zipfile.ZipFile(jar_path) as archive:
        try:
            metadata = archive.read(CORE_METADATA).decode("utf-8")
        except KeyError as error:
            raise AssertionError(
                "MCP uber-JAR is missing NeqSim Maven metadata: {}".format(CORE_METADATA)
            ) from error

    properties = dict(
        line.split("=", 1)
        for line in metadata.splitlines()
        if line and not line.startswith("#") and "=" in line
    )
    version = properties.get("version")
    if not version:
        raise AssertionError("NeqSim Maven metadata has no version property")
    return version


def assert_default_mcp_revision_matches_core() -> None:
    """Require the MCP POM default to stay aligned with the root core revision."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    mcp_revision = _read_revision(MCP_SERVER_ROOT / "pom.xml")
    if mcp_revision != core_revision:
        raise AssertionError(
            "MCP POM default revision {} differs from core revision {}".format(
                mcp_revision, core_revision
            )
        )


def assert_packaged_core_version_matches() -> None:
    """Require the built MCP uber-JAR to embed the repository's core revision."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    jars = sorted(MCP_ARTIFACT.glob("*-runner.jar"))
    if len(jars) != 1:
        raise AssertionError(
            "Expected exactly one MCP runner JAR in {}, found {}".format(
                MCP_ARTIFACT, len(jars)
            )
        )
    packaged_version = _read_core_version_from_jar(jars[0])
    if packaged_version != core_revision:
        raise AssertionError(
            "MCP runner embeds NeqSim {}, but core POM revision is {}".format(
                packaged_version, core_revision
            )
        )


class McpArtifactVersionContractTest(unittest.TestCase):
    """Test the MCP POM and packaged artifact version contract."""

    def test_default_mcp_revision_matches_core(self):
        """The MCP POM fallback revision must match the root core revision."""
        assert_default_mcp_revision_matches_core()

    def test_packaged_core_version_matches(self):
        """The built MCP runner must contain the exact core revision."""
        assert_packaged_core_version_matches()


if __name__ == "__main__":
    unittest.main()
