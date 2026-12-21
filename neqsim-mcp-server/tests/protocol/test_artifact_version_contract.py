"""CI-safe tests for the MCP server's packaged reactor-version contract."""

import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
MCP_SERVER_ROOT = REPOSITORY_ROOT / "neqsim-mcp-server"
MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
CORE_MODULE = "neqsim-process"


def _read_revision(pom_path: Path) -> str:
    """Return a project's Maven revision property."""
    project = ET.parse(pom_path).getroot()
    revision = project.findtext("m:properties/m:revision", namespaces=MAVEN_NAMESPACE)
    if not revision:
        raise AssertionError(f"Missing Maven revision property in {pom_path}")
    return revision


def assert_jar_modules_match(jar_path: Path, expected_version: str) -> None:
    """Check the embedded core coordinates against the requested revision."""
    with zipfile.ZipFile(jar_path) as archive:
        path = f"META-INF/maven/com.equinor.neqsim/{CORE_MODULE}/pom.properties"
        if archive.namelist().count(path) != 1:
            raise AssertionError(
                f"Expected exactly one {path} metadata entry in {jar_path}"
            )
        metadata = archive.read(path).decode("utf-8")
        properties = dict(
            line.split("=", 1)
            for line in metadata.splitlines()
            if line and not line.startswith("#") and "=" in line
        )
        expected = {
            "groupId": "com.equinor.neqsim",
            "artifactId": CORE_MODULE,
            "version": expected_version,
        }
        for key, value in expected.items():
            if properties.get(key) != value:
                raise AssertionError(
                    f"{CORE_MODULE} metadata {key} is {properties.get(key)!r}, expected {value!r}"
                )


def assert_jar_contains_module(jar_path: Path, module_jar: Path) -> None:
    """Compare packaged classes with the reactor module built in this checkout."""
    with zipfile.ZipFile(jar_path) as runner, zipfile.ZipFile(module_jar) as module:
        classes = [entry for entry in module.namelist() if entry.endswith(".class")]
        if not classes:
            raise AssertionError(f"No classes found in reactor module {module_jar}")
        runner_entries = set(runner.namelist())
        for name in classes:
            if name not in runner_entries or runner.read(name) != module.read(name):
                raise AssertionError(
                    f"{module_jar.name} differs from packaged class {name}"
                )


def assert_runner_contents(jar_path: Path, classes: Path) -> None:
    """Compare plain Java runners to the build output before Quarkus packaging."""
    with zipfile.ZipFile(jar_path) as archive:
        entries = set(archive.namelist())
        # Quarkus may enhance the transport classes. Check their presence only.
        if "neqsim/mcp/server/NeqSimTools.class" not in entries:
            raise AssertionError("Missing MCP transport")
        for package in ("catalog", "model", "runners"):
            files = list((classes / "neqsim/mcp" / package).rglob("*.class"))
            if not files:
                raise AssertionError(f"Missing compiled MCP {package}")
            for path in files:
                name = path.relative_to(classes).as_posix()
                if name not in entries or archive.read(name) != path.read_bytes():
                    raise AssertionError(f"Missing or stale MCP class {name}")
        inventory = "neqsim/mcp/engineering-coverage.json"
        if inventory not in entries or archive.read(inventory) != (classes / inventory).read_bytes():
            raise AssertionError(f"Missing or stale {inventory}")


def assert_default_mcp_revision_matches_core() -> None:
    """Require the MCP POM default to stay aligned with the root core revision."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    mcp_revision = _read_revision(MCP_SERVER_ROOT / "pom.xml")
    if mcp_revision != core_revision:
        raise AssertionError(
            f"MCP POM default revision {mcp_revision} differs from core revision {core_revision}"
        )


def assert_packaged_modules_match() -> None:
    """Require the uber-JAR to embed the exact core and server from this build."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    server_pom = ET.parse(MCP_SERVER_ROOT / "pom.xml").getroot()
    server_version = server_pom.findtext("m:version", namespaces=MAVEN_NAMESPACE)
    if not server_version or "$" in server_version:
        raise AssertionError(
            "MCP server POM must declare a literal artifact version"
        )
    jar_path = MCP_SERVER_ROOT / "target" / (
        f"neqsim-mcp-server-{server_version}-runner.jar"
    )
    assert_jar_modules_match(jar_path, core_revision)
    core_jar = REPOSITORY_ROOT / "target" / f"{CORE_MODULE}-{core_revision}.jar"
    assert_jar_contains_module(jar_path, core_jar)
    assert_runner_contents(jar_path, MCP_SERVER_ROOT / "target/classes")


class McpArtifactVersionContractTest(unittest.TestCase):
    """CI-safe tests for matching, mismatched and missing module metadata."""

    @staticmethod
    def _write_jar(path, versions):
        """Create a small test archive with the specified reactor module versions."""
        with zipfile.ZipFile(path, "w") as archive:
            for module, version in versions.items():
                archive.writestr(
                    f"META-INF/maven/com.equinor.neqsim/{module}/pom.properties",
                    f"groupId=com.equinor.neqsim\nartifactId={module}\nversion={version}\n",
                )

    def test_module_versions_must_match(self):
        """An older core build must be rejected."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            self._write_jar(jar, {CORE_MODULE: "3.29.0"})
            with self.assertRaisesRegex(AssertionError, CORE_MODULE):
                assert_jar_modules_match(jar, "3.30.0")

    def test_missing_module_metadata_fails(self):
        """Missing metadata must not count as a matching dependency."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            self._write_jar(jar, {})
            with self.assertRaisesRegex(AssertionError, "neqsim-process"):
                assert_jar_modules_match(jar, "3.30.0")

    def test_matching_module_metadata_passes(self):
        """A matching core revision satisfies the metadata contract."""
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "runner.jar"
            self._write_jar(jar, {CORE_MODULE: "3.30.0"})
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

    def test_runner_classes_and_coverage_must_match(self):
        """Neither stale runners nor stale capability data can pass on core metadata."""
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            jar = root / "runner.jar"
            entries = (
                "neqsim/mcp/server/NeqSimTools.class",
                "neqsim/mcp/catalog/SchemaCatalog.class",
                "neqsim/mcp/model/FlashRequest.class",
                "neqsim/mcp/runners/FlashRunner.class",
                "neqsim/mcp/engineering-coverage.json",
            )
            with zipfile.ZipFile(jar, "w") as archive:
                for name in entries:
                    path = root / name
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_bytes(b"built")
                    archive.writestr(name, path.read_bytes())
            assert_runner_contents(jar, root)
            for name in entries[-2:]:
                with self.subTest(name=name):
                    (root / name).write_bytes(b"changed")
                    with self.assertRaisesRegex(AssertionError, name):
                        assert_runner_contents(jar, root)
                    (root / name).write_bytes(b"built")

    def test_default_mcp_revision_matches_core(self):
        """The MCP POM fallback revision must match the root core revision."""
        assert_default_mcp_revision_matches_core()

    def test_packaged_modules_match(self):
        """The real built runner must contain the matching reactor modules."""
        assert_packaged_modules_match()


if __name__ == "__main__":
    unittest.main()
