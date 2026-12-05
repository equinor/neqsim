"""CI-safe tests for the MCP server's packaged reactor-version contract."""

import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
MCP_SERVER_ROOT = REPOSITORY_ROOT / "neqsim-mcp-server"
MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
MODULES = ("neqsim-agentic", "neqsim-core")


def _read_revision(pom_path: Path) -> str:
    """Return a project's Maven revision property."""
    project = ET.parse(pom_path).getroot()
    revision = project.findtext("m:properties/m:revision", namespaces=MAVEN_NAMESPACE)
    if not revision:
        raise AssertionError("Missing Maven revision property in {}".format(pom_path))
    return revision


def assert_jar_modules_match(jar_path: Path, expected_version: str) -> None:
    """Require the packaged MCP and core modules to have the expected coordinates."""
    with zipfile.ZipFile(jar_path) as archive:
        for module in MODULES:
            path = "META-INF/maven/com.equinor.neqsim/{}/pom.properties".format(module)
            if archive.namelist().count(path) != 1:
                raise AssertionError(
                    "Expected exactly one {} metadata entry in {}".format(path, jar_path)
                )
            metadata = archive.read(path).decode("utf-8")
            properties = dict(
                line.split("=", 1)
                for line in metadata.splitlines()
                if line and not line.startswith("#") and "=" in line
            )
            expected = {
                "groupId": "com.equinor.neqsim",
                "artifactId": module,
                "version": expected_version,
            }
            for key, value in expected.items():
                if properties.get(key) != value:
                    raise AssertionError(
                        "{} metadata {} is {!r}, expected {!r}".format(
                            module, key, properties.get(key), value
                        )
                    )


def assert_jar_contains_module(jar_path: Path, module_jar: Path) -> None:
    """Compare packaged classes with the reactor module built in this checkout."""
    with zipfile.ZipFile(jar_path) as runner, zipfile.ZipFile(module_jar) as module:
        classes = [entry for entry in module.namelist() if entry.endswith(".class")]
        if not classes:
            raise AssertionError("No classes found in reactor module {}".format(module_jar))
        runner_entries = set(runner.namelist())
        for name in classes:
            if name not in runner_entries or runner.read(name) != module.read(name):
                raise AssertionError(
                    "{} differs from packaged class {}".format(module_jar.name, name)
                )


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


def assert_packaged_modules_match() -> None:
    """Require the built MCP uber-JAR to embed both reactor modules at its revision."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    server_pom = ET.parse(MCP_SERVER_ROOT / "pom.xml").getroot()
    server_version = server_pom.findtext("m:version", namespaces=MAVEN_NAMESPACE)
    if not server_version or "$" in server_version:
        raise AssertionError(
            "MCP server POM must declare a literal artifact version"
        )
    jar_path = MCP_SERVER_ROOT / "target" / (
        "neqsim-mcp-server-{}-runner.jar".format(server_version)
    )
    assert_jar_modules_match(jar_path, core_revision)
    for module, directory in (
        ("neqsim-agentic", REPOSITORY_ROOT / "neqsim-agentic" / "target"),
        ("neqsim-core", REPOSITORY_ROOT / "target"),
    ):
        module_jar = directory / "{}-{}.jar".format(module, core_revision)
        assert_jar_contains_module(jar_path, module_jar)


class McpArtifactVersionContractTest(unittest.TestCase):
    """CI-safe tests for matching, mismatched and missing module metadata."""

    @staticmethod
    def _write_jar(path, versions):
        """Create a small test archive with the specified reactor module versions."""
        with zipfile.ZipFile(path, "w") as archive:
            for module, version in versions.items():
                archive.writestr(
                    "META-INF/maven/com.equinor.neqsim/{}/pom.properties".format(module),
                    "groupId=com.equinor.neqsim\nartifactId={}\nversion={}\n".format(
                        module, version
                    ),
                )

    def test_module_versions_must_match(self):
        """Either stale reactor module makes the artifact fail closed."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            for mismatched in MODULES:
                with self.subTest(module=mismatched):
                    versions = {name: "3.30.0" for name in MODULES}
                    versions[mismatched] = "3.29.0"
                    self._write_jar(jar, versions)
                    with self.assertRaisesRegex(AssertionError, mismatched):
                        assert_jar_modules_match(jar, "3.30.0")

    def test_missing_module_metadata_fails(self):
        """Missing metadata must not count as a matching dependency."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            self._write_jar(jar, {"neqsim-agentic": "3.30.0"})
            with self.assertRaisesRegex(AssertionError, "neqsim-core"):
                assert_jar_modules_match(jar, "3.30.0")

    def test_matching_module_metadata_passes(self):
        """Both matching module coordinates satisfy the artifact contract."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            self._write_jar(jar, {name: "3.30.0" for name in MODULES})
            assert_jar_modules_match(jar, "3.30.0")

    def test_module_classes_must_match(self):
        """A same-version but different module cannot pass on metadata alone."""
        with tempfile.TemporaryDirectory() as directory:
            runner = Path(directory) / "runner.jar"
            module = Path(directory) / "module.jar"
            with zipfile.ZipFile(module, "w") as archive:
                archive.writestr("neqsim/Example.class", b"built")
            with zipfile.ZipFile(runner, "w") as archive:
                archive.writestr("neqsim/Example.class", b"stale")
            with self.assertRaisesRegex(AssertionError, "Example.class"):
                assert_jar_contains_module(runner, module)

    def test_default_mcp_revision_matches_core(self):
        """The MCP POM fallback revision must match the root core revision."""
        assert_default_mcp_revision_matches_core()

    def test_packaged_modules_match(self):
        """The real built runner must contain the matching reactor modules."""
        assert_packaged_modules_match()


if __name__ == "__main__":
    unittest.main()
