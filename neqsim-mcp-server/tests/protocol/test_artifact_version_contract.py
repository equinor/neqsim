"""CI-safe tests for the MCP server's packaged reactor-version contract."""

import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from unittest.mock import patch

REPOSITORY_ROOT = Path(__file__).resolve().parents[3]
MCP_SERVER_ROOT = REPOSITORY_ROOT / "neqsim-mcp-server"
sys.path.insert(0, str(MCP_SERVER_ROOT))
from mcp_artifacts import mcp_runner_jar

MAVEN_NAMESPACE = {"m": "http://maven.apache.org/POM/4.0.0"}
MODULES = ("neqsim-process",)


def compiled_classes(classes_dir: Path) -> dict[str, Path]:
    """Return all module class files, rejecting an absent or empty build."""
    classes = {
        path.relative_to(classes_dir).as_posix(): path
        for path in classes_dir.rglob("*.class")
    }
    if not classes:
        raise AssertionError(f"No compiled classes found in {classes_dir}")
    return classes


def assert_packaged_mcp_classes(jar_path: Path, classes_dir: Path) -> None:
    """Check all relocated classes against current build output."""
    classes = {
        name: path for name, path in compiled_classes(classes_dir).items()
        if not name.startswith("neqsim/mcp/server/")
    }
    if not classes:
        raise AssertionError(f"No relocated classes found in {classes_dir}")
    with zipfile.ZipFile(jar_path) as archive:
        entries = set(archive.namelist())
        for name, path in classes.items():
            if name not in entries or archive.read(name) != path.read_bytes():
                raise AssertionError(f"Packaged MCP class differs: {name}")


def _read_revision(pom_path: Path) -> str:
    """Return a project's Maven revision property."""
    project = ET.parse(pom_path).getroot()
    revision = project.findtext("m:properties/m:revision", namespaces=MAVEN_NAMESPACE)
    if not revision:
        raise AssertionError(f"Missing Maven revision property in {pom_path}")
    return revision


def assert_jar_modules_match(jar_path: Path, expected_version: str) -> None:
    """Require the packaged process module to have the expected coordinates."""
    with zipfile.ZipFile(jar_path) as archive:
        for module in MODULES:
            path = f"META-INF/maven/com.equinor.neqsim/{module}/pom.properties"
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
                "artifactId": module,
                "version": expected_version,
            }
            for key, value in expected.items():
                if properties.get(key) != value:
                    raise AssertionError(
                        f"{module} metadata {key} is {properties.get(key)!r}, expected {value!r}"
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


def assert_default_mcp_revision_matches_core() -> None:
    """Require the MCP POM default to stay aligned with the root core revision."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    mcp_revision = _read_revision(MCP_SERVER_ROOT / "pom.xml")
    if mcp_revision != core_revision:
        raise AssertionError(
            f"MCP POM default revision {mcp_revision} differs from core revision {core_revision}"
        )


def assert_packaged_modules_match() -> None:
    """Require the MCP uber-JAR to embed the matching process module and MCP runners."""
    core_revision = _read_revision(REPOSITORY_ROOT / "pom.xml")
    jar_path = mcp_runner_jar()
    classes_dir = MCP_SERVER_ROOT / "target" / "classes"
    if not (classes_dir / "neqsim/mcp/runners/FlashRunner.class").is_file():
        raise AssertionError(f"MCP runners are missing from {classes_dir}")
    assert_packaged_mcp_classes(jar_path, classes_dir)
    for module, directory in (("neqsim-process", REPOSITORY_ROOT / "neqsim-process" / "target"),):
        module_jar = directory / f"{module}-{core_revision}.jar"
        assert_jar_modules_match(module_jar, core_revision)
        assert_jar_contains_module(jar_path, module_jar)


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
            self._write_jar(jar, {})
            with self.assertRaisesRegex(AssertionError, "neqsim-process"):
                assert_jar_modules_match(jar, "3.30.0")

    def test_matching_module_metadata_passes(self):
        """The matching process module coordinate satisfies the artifact contract."""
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

    def test_runner_without_metadata_checks_reactor_coordinates(self):
        """Quarkus may omit metadata, but the matching reactor JAR must have it."""
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            server = root / "neqsim-mcp-server"
            classes = server / "target/classes"
            flash = classes / "neqsim/mcp/runners/FlashRunner.class"
            flash.parent.mkdir(parents=True)
            flash.write_bytes(b"flash")
            (root / "pom.xml").write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                "<properties><revision>4.0.0</revision></properties></project>",
                encoding="utf-8",
            )
            (root / "neqsim-process/target").mkdir(parents=True)
            module = root / "neqsim-process/target/neqsim-process-4.0.0.jar"
            runner = server / "target/runner.jar"
            with zipfile.ZipFile(runner, "w") as archive:
                archive.writestr("neqsim/Example.class", b"built")
                archive.writestr("neqsim/mcp/runners/FlashRunner.class", b"flash")

            def write_module(version):
                with zipfile.ZipFile(module, "w") as archive:
                    archive.writestr("neqsim/Example.class", b"built")
                    archive.writestr(
                        "META-INF/maven/com.equinor.neqsim/neqsim-process/pom.properties",
                        "groupId=com.equinor.neqsim\n"
                        f"artifactId=neqsim-process\nversion={version}\n",
                    )

            with (
                patch.object(sys.modules[__name__], "REPOSITORY_ROOT", root),
                patch.object(sys.modules[__name__], "MCP_SERVER_ROOT", server),
                patch.object(sys.modules[__name__], "mcp_runner_jar", return_value=runner),
            ):
                write_module("4.0.0")
                assert_packaged_modules_match()
                write_module("3.32.0")
                with self.assertRaisesRegex(AssertionError, "neqsim-process metadata version"):
                    assert_packaged_modules_match()

    def test_relocated_classes_must_all_match(self):
        """Missing or stale helpers fail even when the flash runner is present."""
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            classes = root / "classes"
            for name in ("neqsim/mcp/runners/FlashRunner.class", "neqsim/util/agentic/AgentSession.class"):
                path = classes / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"current")
            runner = root / "runner.jar"
            with zipfile.ZipFile(runner, "w") as archive:
                archive.writestr("neqsim/mcp/runners/FlashRunner.class", b"current")
                archive.writestr("neqsim/util/agentic/AgentSession.class", b"stale")
            with self.assertRaisesRegex(AssertionError, "AgentSession"):
                assert_packaged_mcp_classes(runner, classes)

    def test_default_mcp_revision_matches_core(self):
        """The MCP POM fallback revision must match the root core revision."""
        assert_default_mcp_revision_matches_core()

    def test_runner_uses_server_version(self):
        """Select the declared server version even when other JARs exist."""
        with tempfile.TemporaryDirectory() as directory:
            pom = Path(directory) / "pom.xml"
            pom.write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                "<version>4.0.2-alpha.1</version></project>",
                encoding="utf-8",
            )
            self.assertEqual(
                mcp_runner_jar(pom),
                pom.parent / "target" / "neqsim-mcp-server-4.0.2-alpha.1-runner.jar",
            )

    def test_packaged_modules_match(self):
        """The real built runner must contain the matching reactor modules."""
        assert_packaged_modules_match()


if __name__ == "__main__":
    unittest.main()
