"""CI-safe tests for the source-checkout JVM bootstrap."""

import os
from types import SimpleNamespace

import neqsim_dev_setup


def test_dependency_classpath_uses_core_module(monkeypatch, tmp_path):
    dependency = tmp_path / "dependency.jar"

    def run(command, **kwargs):
        assert command[command.index("-pl") + 1] == ":neqsim-core"
        assert kwargs["cwd"] == str(tmp_path)
        classpath = tmp_path / "target" / "neqsim-dev-classpath.txt"
        classpath.write_text(str(dependency) + os.pathsep, encoding="utf-8")
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", run)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(dependency)]


def test_unshaded_checkout_prefers_relocated_mcp_outputs(monkeypatch, tmp_path):
    captured = {}
    monkeypatch.setattr(neqsim_dev_setup, "_is_source_checkout", lambda root: True)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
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
        str(tmp_path / "target" / "classes"),
        str(tmp_path / "src" / "main" / "resources"),
        "dependency.jar",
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
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_run_compile", lambda root: captured.append(root))
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(neqsim_dev_setup, "_build_dependency_classpath", lambda root: [])
    monkeypatch.setattr(neqsim_dev_setup.jpype, "startJVM", lambda *args, **kwargs: None)
    monkeypatch.delenv("NEQSIM_JVM_AUTOSTART", raising=False)

    neqsim_dev_setup.neqsim_init(project_root=tmp_path, verbose=False)

    assert captured == [tmp_path]
