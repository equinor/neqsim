"""Tests for the workspace JVM bootstrap."""

import pytest

import neqsim_dev_setup


def test_workspace_uses_maven_dependencies_when_thin_jar_exists(tmp_path, monkeypatch):
    """A packaged thin JAR must not replace the runtime dependency classpath."""
    (tmp_path / "pom.xml").touch()
    target = tmp_path / "target"
    target.mkdir()
    (target / "neqsim-1.0.jar").touch()
    classes = target / "classes"
    classes.mkdir()

    started = {}
    monkeypatch.setattr(neqsim_dev_setup, "loaded_neqsim_source", lambda probe: classes)
    monkeypatch.setattr(neqsim_dev_setup, "_ensure_jvm_available", lambda verbose: None)
    monkeypatch.setattr(neqsim_dev_setup, "_has_compiled_classes", lambda path: True)
    monkeypatch.setattr(neqsim_dev_setup, "_build_dependency_classpath", lambda root: ["dep.jar"])
    monkeypatch.setattr(neqsim_dev_setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(neqsim_dev_setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(
        neqsim_dev_setup.jpype,
        "startJVM",
        lambda *args, **kwargs: started.update(kwargs),
    )

    session = neqsim_dev_setup.neqsim_init(tmp_path, extra_classpath=["extra.jar"], verbose=False)

    assert session.LOADED_SOURCE == classes

    assert started["classpath"] == [
        str(classes),
        str(tmp_path / "src" / "main" / "resources"),
        "dep.jar",
        "extra.jar",
    ]


def test_dependency_classpath_cache(tmp_path, monkeypatch):
    """A changed POM or missing dependency must trigger real cache regeneration."""
    pom = tmp_path / "pom.xml"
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


@pytest.mark.parametrize(
    "relative_path", [".mvn/wrapper/maven-wrapper.properties", "mvnw", "mvnw.cmd"]
)
def test_wrapper_changes_invalidate_dependency_classpath(tmp_path, monkeypatch, relative_path):
    """Wrapper changes must invalidate a cache even when all cached JARs still exist."""
    (tmp_path / "pom.xml").touch()
    wrapper = tmp_path / relative_path
    wrapper.parent.mkdir(parents=True, exist_ok=True)
    wrapper.write_text("original", encoding="utf-8")
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    calls = []

    def fake_maven(command, **kwargs):
        calls.append(command)
        dependency = first if len(calls) == 1 else second
        output = tmp_path / "target" / "neqsim-dev-classpath.txt"
        output.write_text(str(dependency), encoding="utf-8")
        return neqsim_dev_setup.types.SimpleNamespace(returncode=0)

    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 1

    wrapper.write_text("changed", encoding="utf-8")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 2


@pytest.mark.parametrize("variable", ["JAVA_HOME", "MAVEN_ARGS", "MAVEN_OPTS"])
def test_maven_environment_changes_invalidate_dependency_classpath(tmp_path, monkeypatch, variable):
    """A different JDK or Maven profile configuration must refresh cached dependencies."""
    (tmp_path / "pom.xml").touch()
    first = tmp_path / "first.jar"
    second = tmp_path / "second.jar"
    first.touch()
    second.touch()
    calls = []

    def fake_maven(command, **kwargs):
        calls.append(command)
        dependency = first if len(calls) == 1 else second
        output = tmp_path / "target" / "neqsim-dev-classpath.txt"
        output.write_text(str(dependency), encoding="utf-8")
        return neqsim_dev_setup.types.SimpleNamespace(returncode=0)

    monkeypatch.setenv(variable, "original")
    monkeypatch.setattr(neqsim_dev_setup.subprocess, "run", fake_maven)
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(first)]
    assert len(calls) == 1

    monkeypatch.setenv(variable, "changed")
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert neqsim_dev_setup._build_dependency_classpath(tmp_path) == [str(second)]
    assert len(calls) == 2
