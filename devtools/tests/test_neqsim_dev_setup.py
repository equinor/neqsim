"""CI-safe tests for the source-checkout JVM bootstrap."""

import os
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import neqsim_dev_setup  # noqa: E402


def test_checkout_selects_jdk21_when_java_home_is_older(monkeypatch):
    import java_locator

    monkeypatch.setenv("JAVA_HOME", "/old-jdk")
    monkeypatch.setattr(java_locator, "inspect_jdk", lambda home, min_major: None)
    monkeypatch.setattr(
        java_locator, "find_jdk_installs",
        lambda min_major: [SimpleNamespace(home="/jdk21", jvm_library="/jdk21/libjvm")],
    )
    assert neqsim_dev_setup._ensure_checkout_jdk() == "/jdk21/libjvm"
    assert os.environ["JAVA_HOME"] == "/jdk21"


def test_checkout_requires_jdk21(monkeypatch):
    import java_locator

    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(java_locator, "find_jdk_installs", lambda min_major: [])
    with pytest.raises(RuntimeError, match="JDK 21"):
        neqsim_dev_setup._ensure_checkout_jdk()


def test_dependency_classpath_uses_core_module(monkeypatch, tmp_path):
    dependency = tmp_path / "dependency.jar"
    dependency.touch()

    def run(command, **kwargs):
        assert command[command.index("-pl") + 1] == ":neqsim-process"
        assert kwargs["cwd"] == str(tmp_path)
        classpath = tmp_path / "target" / "neqsim-dev-classpath.txt"
        classpath.write_text(str(dependency) + os.pathsep, encoding="utf-8")
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(dependency)]


def test_checkout_ignores_packaged_jars_and_prefers_mcp_module_outputs(monkeypatch, tmp_path):
    target = tmp_path / "target"
    target.mkdir()
    (target / "neqsim-1.0.jar").touch()
    (target / "neqsim-1.0-standalone.jar").touch()
    module = tmp_path / "neqsim-mcp-server"
    runner = module / "target/classes/neqsim/mcp/runners/FlashRunner.class"
    runner.parent.mkdir(parents=True)
    runner.touch()
    (module / "pom.xml").touch()
    captured = {}
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_checkout_jdk", lambda: "/jdk21/libjvm")
    # startJVM is stubbed below, so the loaded-source verification cannot query a JVM.
    monkeypatch.setattr(neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None)
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(
        neqsim_dev_setup, "_build_dependency_classpath", lambda root: ["dependency.jar"]
    )
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "startJVM",
        lambda *args, **kwargs: captured.update(args=args, **kwargs),
    )
    monkeypatch.delenv("NEQSIM_JVM_AUTOSTART", raising=False)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured["args"] == ("/jdk21/libjvm",)
    assert captured["classpath"] == [
        str(tmp_path / "neqsim-mcp-server" / "target" / "classes"),
        str(tmp_path / "neqsim-mcp-server" / "src" / "main" / "resources"),
        str(tmp_path / "target" / "classes"),
        str(tmp_path / "src" / "main" / "resources"),
        "dependency.jar",
    ]


def test_checkout_uses_pre_consolidation_runner_outputs(monkeypatch, tmp_path):
    module = tmp_path / "neqsim-agentic"
    (module / "pom.xml").parent.mkdir(parents=True)
    (module / "pom.xml").touch()
    (module / "src/main/resources").mkdir(parents=True)
    runner = module / "target/classes/neqsim/mcp/runners/FlashRunner.class"
    runner.parent.mkdir(parents=True)
    runner.touch()
    (tmp_path / "target/classes").mkdir(parents=True)
    captured = {}

    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_checkout_jdk", lambda: "/jdk21/libjvm")
    monkeypatch.setattr(neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None)
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda _path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(neqsim_dev_setup, "_build_dependency_classpath", lambda _root: [])
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "startJVM",
        lambda *args, **kwargs: captured.update(args=args, **kwargs),
    )

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured["classpath"][:2] == [
        str(module / "target/classes"),
        str(module / "src/main/resources"),
    ]


def test_compile_cleans_only_legacy_embedded_mcp_outputs(monkeypatch, tmp_path):
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    commands = []

    def run(command, **kwargs):
        commands.append(command[1:])
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    neqsim_dev_setup._run_compile(tmp_path)
    assert commands[-1] == [
        "-Pserver",
        "-pl",
        ":neqsim-mcp-server",
        "-am",
        "compile",
        "-q",
    ]

    core = tmp_path / "target" / "classes" / "neqsim" / "mcp"
    for marker in (
        core / "runners" / "FlashRunner.class",
        core / "engineering-coverage.json",
    ):
        marker.parent.mkdir(parents=True, exist_ok=True)
        marker.touch()
        neqsim_dev_setup._run_compile(tmp_path)
        assert commands[-1] == [
            "-Pserver",
            "-pl",
            ":neqsim-mcp-server",
            "-am",
            "clean",
            "compile",
            "-q",
        ]
        marker.unlink()

    assert not neqsim_dev_setup._has_legacy_embedded_mcp_outputs(tmp_path)


def test_legacy_embedded_mcp_output_forces_compile_even_when_modules_exist(
    monkeypatch, tmp_path
):
    module = tmp_path / "neqsim-mcp-server"
    (module / "pom.xml").parent.mkdir(parents=True)
    (module / "pom.xml").touch()
    captured = []
    marker = (
        tmp_path / "target" / "classes" / "neqsim" / "mcp" / "engineering-coverage.json"
    )
    marker.parent.mkdir(parents=True)
    marker.touch()
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_checkout_jdk", lambda: None)
    # startJVM is stubbed below, so the loaded-source verification cannot query a JVM.
    monkeypatch.setattr(neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None)
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_run_compile", lambda root: captured.append(root))
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(neqsim_dev_setup, "_build_dependency_classpath", lambda root: [])
    monkeypatch.setattr(neqsim_dev_setup.jpype, "startJVM", lambda *args, **kwargs: None)
    monkeypatch.delenv("NEQSIM_JVM_AUTOSTART", raising=False)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured == [tmp_path]


def test_transport_only_mcp_output_forces_compile(monkeypatch, tmp_path):
    for name in (
        "target/classes/neqsim/thermo/System.class",
        "neqsim-mcp-server/target/classes/neqsim/mcp/server/Server.class",
    ):
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.touch()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    compiled = []
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_checkout_jdk", lambda: "/jdk21/libjvm")
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_run_compile", lambda root: compiled.append(root))
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(neqsim_dev_setup, "_build_dependency_classpath", lambda root: [])
    monkeypatch.setattr(neqsim_dev_setup.jpype, "startJVM", lambda *args, **kwargs: None)
    monkeypatch.setattr(neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert compiled == [tmp_path]


def test_checkout_rejects_running_old_jvm(monkeypatch, tmp_path):
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_checkout_jdk", lambda: "/jdk21/libjvm")
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(
        neqsim_dev_setup.jpype, "JClass",
        lambda name: SimpleNamespace(getProperty=lambda property_name: "17"),
    )
    with pytest.raises(RuntimeError, match="restart the JVM"):
        neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)


def test_checkout_supports_pre_consolidation_runner_module(tmp_path):
    module = tmp_path / "neqsim-agentic"
    module.mkdir()
    (module / "pom.xml").touch()

    assert neqsim_dev_setup._mcp_module_root(tmp_path) == module


def test_compile_selects_pre_consolidation_runner_module(monkeypatch, tmp_path):
    module = tmp_path / "neqsim-agentic"
    module.mkdir()
    (module / "pom.xml").touch()
    commands = []

    def run(command, **kwargs):
        commands.append(command)
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    neqsim_dev_setup._run_compile(tmp_path)

    assert "-Pserver" not in commands[0]
    assert commands[0][commands[0].index("-pl") + 1] == ":neqsim-agentic"


def test_reuses_running_jvm_without_locating_another_jdk(monkeypatch, tmp_path):
    module = tmp_path / "neqsim-mcp-server"
    runner = module / "target/classes/neqsim/mcp/runners/FlashRunner.class"
    runner.parent.mkdir(parents=True)
    runner.touch()
    (module / "pom.xml").touch()
    core_classes = tmp_path / "target/classes"
    core_classes.mkdir(parents=True)
    (tmp_path / "pom.xml").touch()

    location = SimpleNamespace(
        toURI=lambda: SimpleNamespace(getPath=lambda: str(runner.parents[3]))
    )
    protection_domain = SimpleNamespace(
        getCodeSource=lambda: SimpleNamespace(getLocation=lambda: location)
    )
    runner_class = SimpleNamespace(
        class_=SimpleNamespace(getProtectionDomain=lambda: protection_domain)
    )

    def java_class(name):
        if name == "java.lang.System":
            return SimpleNamespace(getProperty=lambda _name: "21")
        return runner_class

    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda _root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda _verbose: None)
    monkeypatch.setattr(
        neqsim_dev_setup,
        "_ensure_checkout_jdk",
        lambda: pytest.fail("A running JVM does not need JDK discovery"),
    )
    monkeypatch.setattr(neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None)
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(neqsim_dev_setup.jpype, "JClass", java_class)
    monkeypatch.setattr(neqsim_dev_setup, "changed_since_jvm_start", lambda _source: None)

    ns = neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert ns.PROJECT_ROOT == tmp_path


def test_reused_mcp_runner_must_match_requested_build(monkeypatch, tmp_path):
    classes = tmp_path / "neqsim-mcp-server/target/classes"
    runner = classes / "neqsim/mcp/runners/FlashRunner.class"
    runner.parent.mkdir(parents=True)
    runner.touch()
    other_classes = tmp_path / "old-build/classes"
    other_classes.mkdir(parents=True)

    location = SimpleNamespace(
        toURI=lambda: SimpleNamespace(getPath=lambda: str(other_classes))
    )
    protection_domain = SimpleNamespace(
        getCodeSource=lambda: SimpleNamespace(getLocation=lambda: location)
    )
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "JClass",
        lambda _name: SimpleNamespace(
            class_=SimpleNamespace(getProtectionDomain=lambda: protection_domain)
        ),
    )

    with pytest.raises(neqsim_dev_setup.NeqSimSourceMismatchError, match="different build"):
        neqsim_dev_setup._verify_mcp_runner_source(classes)


def test_reused_mcp_runner_rejects_classes_rebuilt_after_start(monkeypatch, tmp_path):
    classes = tmp_path / "neqsim-mcp-server/target/classes"
    runner = classes / "neqsim/mcp/runners/FlashRunner.class"
    runner.parent.mkdir(parents=True)
    runner.touch()
    location = SimpleNamespace(
        toURI=lambda: SimpleNamespace(getPath=lambda: str(classes))
    )
    protection_domain = SimpleNamespace(
        getCodeSource=lambda: SimpleNamespace(getLocation=lambda: location)
    )
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "JClass",
        lambda _name: SimpleNamespace(
            class_=SimpleNamespace(getProtectionDomain=lambda: protection_domain)
        ),
    )
    monkeypatch.setattr(
        neqsim_dev_setup, "changed_since_jvm_start", lambda _source: runner
    )

    with pytest.raises(neqsim_dev_setup.NeqSimStaleClassesError, match="MCP runner"):
        neqsim_dev_setup._verify_mcp_runner_source(classes, reused=True)


@pytest.mark.parametrize("pom_name", ["pom-process.xml", "pom-processJava8.xml"])
def test_dependency_classpath_cache(tmp_path, monkeypatch, pom_name):
    """A changed process module POM or missing dependency triggers cache regeneration."""
    pom = tmp_path / pom_name
    pom.write_text("original", encoding="utf-8")
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    calls = []

    def fake_maven(command, **kwargs):
        calls.append(command)
        output = tmp_path / "target" / "neqsim-dev-classpath.txt"
        dependency = first if len(calls) == 1 else second
        output.write_text(str(dependency), encoding="utf-8")
        return neqsim_dev_setup.types.SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 1

    pom.write_text("changed!", encoding="utf-8")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 2

    second.unlink()
    # Maven may restore the missing artifact during dependency resolution.
    def restore_maven(command, **kwargs):
        second.touch()
        return fake_maven(command, **kwargs)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", restore_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 3


def test_compile_refreshes_runtime_dependency_classpath(tmp_path, monkeypatch):
    """A successful workspace compile invalidates even an otherwise valid cache."""
    (tmp_path / "pom.xml").touch()
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    resolved = []

    def fake_maven(command, **kwargs):
        if "dependency:build-classpath" in command:
            dependency = first if not resolved else second
            resolved.append(dependency)
            output = tmp_path / "target" / "neqsim-dev-classpath.txt"
            output.write_text(str(dependency), encoding="utf-8")
        return neqsim_dev_setup.types.SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    neqsim_dev_setup._run_compile(tmp_path)
    # The JVM can restart here; the invalidation survives the process boundary.
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert resolved == [first, second]


@pytest.mark.parametrize("variable", ["JAVA_HOME", "MAVEN_ARGS", "MAVEN_OPTS"])
def test_maven_environment_changes_invalidate_dependency_classpath(
    tmp_path, monkeypatch, variable
):
    """A different JDK or Maven profile configuration must refresh cached dependencies."""
    (tmp_path / "pom.xml").touch()
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    calls = []

    def fake_maven(command, **kwargs):
        assert command[command.index("-pl") + 1] == ":neqsim-process"
        calls.append(command)
        dependency = first if len(calls) == 1 else second
        output = tmp_path / "target" / "neqsim-dev-classpath.txt"
        output.write_text(str(dependency), encoding="utf-8")
        return SimpleNamespace(returncode=0)

    monkeypatch.setenv(variable, "original")
    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 1

    monkeypatch.setenv(variable, "changed")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 2
