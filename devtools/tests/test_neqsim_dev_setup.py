"""CI-safe tests for the source-checkout JVM bootstrap."""

import os
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import neqsim_dev_setup  # noqa: E402


def test_dependency_classpath_uses_core_module(monkeypatch, tmp_path):
    dependency = tmp_path / "dependency.jar"
    dependency.touch()
    commands = []

    def run(command, **kwargs):
        commands.append(command)
        assert kwargs["cwd"] == str(tmp_path)
        if "dependency:build-classpath" in command:
            assert command[command.index("-pl") + 1] == ":neqsim-process"
            assert "-am" in command
            classpath = tmp_path / "target" / "neqsim-dev-classpath.txt"
            classpath.write_text(str(dependency) + os.pathsep, encoding="utf-8")
        else:
            assert command[command.index("-pl") + 1] == ":neqsim-thermo"
            assert "-am" in command
            assert "install" in command
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(dependency)]
    assert len(commands) == 2


def test_dependency_classpath_stops_when_thermo_install_fails(monkeypatch, tmp_path):
    commands = []

    def run(command, **kwargs):
        commands.append(command)
        return SimpleNamespace(returncode=1, stdout="install output", stderr="failure")

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    with pytest.raises(RuntimeError, match="thermodynamics module installation failed"):
        neqsim_dev_setup._build_dependency_classpath(tmp_path)
    assert len(commands) == 1


def test_checkout_ignores_packaged_jars_and_prefers_relocated_mcp_outputs(
    monkeypatch, tmp_path
):
    target = tmp_path / "target"
    target.mkdir()
    (target / "neqsim-1.0.jar").touch()
    (target / "neqsim-1.0-standalone.jar").touch()
    captured = {}
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
    # startJVM is stubbed below, so the loaded-source verification cannot query a JVM.
    monkeypatch.setattr(
        neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None
    )
    verified = []
    monkeypatch.setattr(
        neqsim_dev_setup,
        "verify_loaded_source",
        lambda requested, probe_class=neqsim_dev_setup.PROBE_CLASS: verified.append(
            (Path(requested), probe_class)
        )
        or Path(requested),
    )
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(
        neqsim_dev_setup, "_build_dependency_classpath", lambda root: ["dependency.jar"]
    )
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "startJVM",
        lambda *args, **kwargs: captured.update(kwargs),
    )
    monkeypatch.delenv("NEQSIM_JVM_AUTOSTART", raising=False)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured["classpath"] == [
        str(tmp_path / "neqsim-agentic" / "target" / "classes"),
        str(tmp_path / "neqsim-agentic" / "src" / "main" / "resources"),
        str(tmp_path / "neqsim-thermo" / "target" / "classes"),
        str(tmp_path / "neqsim-thermo" / "src" / "main" / "resources"),
        str(tmp_path / "target" / "classes"),
        str(tmp_path / "src" / "main" / "resources"),
        "dependency.jar",
    ]
    assert verified == [
        (
            tmp_path / "neqsim-thermo" / "target" / "classes",
            neqsim_dev_setup.THERMO_PROBE_CLASS,
        )
    ]


def test_compile_cleans_only_legacy_agentic_outputs(monkeypatch, tmp_path):
    commands = []

    def run(command, **kwargs):
        commands.append(command[1:])
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    neqsim_dev_setup._run_compile(tmp_path)
    assert commands[-1] == ["compile", "-q"]

    core = tmp_path / "target" / "classes" / "neqsim" / "mcp"
    for marker in (
        core / "runners" / "FlashRunner.class",
        core / "engineering-coverage.json",
    ):
        marker.parent.mkdir(parents=True, exist_ok=True)
        marker.touch()
        neqsim_dev_setup._run_compile(tmp_path)
        assert commands[-1] == ["clean", "compile", "-q"]
        marker.unlink()

    assert not neqsim_dev_setup._has_legacy_agentic_outputs(tmp_path)


def test_legacy_output_forces_compile_even_when_both_modules_exist(
    monkeypatch, tmp_path
):
    captured = []
    marker = (
        tmp_path / "target" / "classes" / "neqsim" / "mcp" / "engineering-coverage.json"
    )
    marker.parent.mkdir(parents=True)
    marker.touch()
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
    # startJVM is stubbed below, so the loaded-source verification cannot query a JVM.
    monkeypatch.setattr(
        neqsim_dev_setup, "_attach_source", lambda *args, **kwargs: None
    )
    monkeypatch.setattr(
        neqsim_dev_setup,
        "verify_loaded_source",
        lambda requested, probe_class=neqsim_dev_setup.PROBE_CLASS: Path(requested),
    )
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(
        neqsim_dev_setup, "_run_compile", lambda root: captured.append(root)
    )
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(
        neqsim_dev_setup, "_build_dependency_classpath", lambda root: []
    )
    monkeypatch.setattr(
        neqsim_dev_setup.jpype, "startJVM", lambda *args, **kwargs: None
    )
    monkeypatch.delenv("NEQSIM_JVM_AUTOSTART", raising=False)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured == [tmp_path]


@pytest.mark.parametrize(
    "pom_name",
    [
        "pom-process.xml",
        "pom-processJava8.xml",
        "neqsim-thermo/pom.xml",
        "neqsim-thermo/pomJava8.xml",
    ],
)
def test_dependency_classpath_cache(tmp_path, monkeypatch, pom_name):
    """A changed module POM or missing dependency triggers cache regeneration."""
    pom = tmp_path / pom_name
    pom.parent.mkdir(parents=True, exist_ok=True)
    pom.write_text("original", encoding="utf-8")
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    calls = []
    classpath_calls = []

    def fake_maven(command, **kwargs):
        calls.append(command)
        if "dependency:build-classpath" in command:
            classpath_calls.append(command)
            output = tmp_path / "target" / "neqsim-dev-classpath.txt"
            dependency = first if len(classpath_calls) == 1 else second
            output.write_text(str(dependency), encoding="utf-8")
        return neqsim_dev_setup.types.SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 2
    assert len(classpath_calls) == 1

    pom.write_text("changed!", encoding="utf-8")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 4
    assert len(classpath_calls) == 2

    second.unlink()

    # Maven may restore the missing artifact during dependency resolution.
    def restore_maven(command, **kwargs):
        second.touch()
        return fake_maven(command, **kwargs)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", restore_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 6
    assert len(classpath_calls) == 3


def test_compile_refreshes_runtime_dependency_classpath(tmp_path, monkeypatch):
    """A successful workspace compile invalidates even an otherwise valid cache."""
    (tmp_path / "pom.xml").touch()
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
        calls.append(command)
        if "dependency:build-classpath" in command:
            assert command[command.index("-pl") + 1] == ":neqsim-process"
            dependency = first if len(calls) == 2 else second
            output = tmp_path / "target" / "neqsim-dev-classpath.txt"
            output.write_text(str(dependency), encoding="utf-8")
        else:
            assert command[command.index("-pl") + 1] == ":neqsim-thermo"
        return SimpleNamespace(returncode=0)

    monkeypatch.setenv(variable, "original")
    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 2

    monkeypatch.setenv(variable, "changed")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 4
