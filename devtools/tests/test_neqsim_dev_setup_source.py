"""Loaded-versus-requested NeqSim code-source checks in neqsim_dev_setup (issue #5632)."""

import hashlib
import os
import subprocess
import sys
import textwrap
import time
import zipfile
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import neqsim_dev_setup as setup


def _jar(path, with_neqsim=True, comment=b""):
    with zipfile.ZipFile(path, "w") as archive:
        archive.comment = comment
        archive.writestr(
            setup._PROBE_ENTRY if with_neqsim else "org/other/Dep.class", b""
        )
    return path


def test_mismatch_reports_both_paths(tmp_path, monkeypatch):
    requested = _jar(tmp_path / "neqsim-3.30.0.jar")
    loaded = tmp_path / "neqsim-3.23.0.jar"
    monkeypatch.setattr(setup, "loaded_neqsim_source", lambda probe=None: loaded)
    with pytest.raises(setup.NeqSimSourceMismatchError) as error:
        setup.verify_loaded_source(requested)
    assert "neqsim-3.30.0.jar" in str(error.value)
    assert "neqsim-3.23.0.jar" in str(error.value)


def test_reused_jvm_on_other_jar_fails_before_returning(tmp_path, monkeypatch):
    requested = _jar(tmp_path / "neqsim-3.30.0.jar")
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(
        setup, "loaded_neqsim_source", lambda probe=None: tmp_path / "old.jar"
    )
    with pytest.raises(setup.NeqSimSourceMismatchError, match="restart Python"):
        setup._init_from_jars([requested], None, False, True)


def test_startup_digest_is_checked_on_reuse(tmp_path, monkeypatch):
    requested = _jar(tmp_path / "neqsim-3.30.0.jar", comment=b"old")
    dependency = _jar(tmp_path / "dep.jar", with_neqsim=False)
    monkeypatch.setattr(setup, "_startup_jar", None)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(setup, "_ensure_jvm_available", lambda verbose: None)
    monkeypatch.setattr(setup, "_jvm_args", lambda: [])
    monkeypatch.setattr(setup.jpype, "startJVM", lambda **kwargs: None)
    monkeypatch.setattr(setup, "loaded_neqsim_source", lambda probe: requested)
    ns = setup._init_from_jars([requested, dependency], [str(requested)], False, True)
    digest = hashlib.sha256(requested.read_bytes()).hexdigest()
    assert ns.REQUESTED_SOURCE == ns.LOADED_SOURCE == requested
    assert ns.LOADED_SHA256 == digest

    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    assert setup._init_from_jars([requested], None, False, True).LOADED_SHA256 == digest
    # Replace the JAR with a valid one of the same size and modification time.
    original_stat = requested.stat()
    _jar(tmp_path / "replacement.jar", comment=b"new").replace(requested)
    os.utime(requested, ns=(original_stat.st_atime_ns, original_stat.st_mtime_ns))
    with pytest.raises(
        setup.NeqSimSourceMismatchError, match="changed since JVM startup"
    ):
        setup._init_from_jars([requested], None, False, True)


def test_jar_directory_accepts_file_aliases(tmp_path, monkeypatch):
    jar = _jar(tmp_path / "engine.jar")
    alias = tmp_path / "alias.jar"
    try:
        alias.symlink_to(jar)
    except OSError:
        pytest.skip("symlinks unavailable")
    monkeypatch.setenv("NEQSIM_JAR", str(tmp_path))
    assert setup._requested_neqsim_jar(setup._find_packaged_jars()) == jar
    alias.unlink()
    alias.hardlink_to(jar)
    assert setup._requested_neqsim_jar([jar, alias]) == jar


def test_two_neqsim_jars_are_rejected_before_jvm_start(tmp_path, monkeypatch):
    jars = [_jar(tmp_path / "neqsim-3.23.0.jar"), _jar(tmp_path / "neqsim-3.30.0.jar")]

    def fail_start(*args, **kwargs):
        raise AssertionError("JVM must not start with an ambiguous classpath")

    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(setup.jpype, "startJVM", fail_start)
    with pytest.raises(setup.NeqSimSourceMismatchError, match="more than one"):
        setup._init_from_jars(jars, None, False, True)


def test_reused_jvm_from_other_build_fails_in_checkout(tmp_path, monkeypatch):
    (tmp_path / "neqsim-process/src/main/java").mkdir(parents=True)
    (tmp_path / "pom.xml").write_text("<project/>", encoding="utf-8")
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    monkeypatch.setattr(setup, "_ensure_jvm_available", lambda verbose=True: None)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    _mock_running_java_version(monkeypatch)
    monkeypatch.setattr(
        setup, "loaded_neqsim_source", lambda probe=None: tmp_path / "pip.jar"
    )
    with pytest.raises(setup.NeqSimSourceMismatchError, match="target"):
        setup.neqsim_init(project_root=tmp_path, verbose=False)


def _jvm_started_at(monkeypatch, epoch_seconds):
    bean = SimpleNamespace(getStartTime=lambda: epoch_seconds * 1000.0)
    factory = SimpleNamespace(getRuntimeMXBean=lambda: bean)
    monkeypatch.setattr(setup.jpype, "JClass", lambda name: factory)


def _mock_running_java_version(monkeypatch):
    java_system = SimpleNamespace(getProperty=lambda name: "21")
    monkeypatch.setattr(setup.jpype, "JClass", lambda name: java_system)


def test_class_rebuilt_after_jvm_start_is_detected(tmp_path, monkeypatch):
    classes = tmp_path / "neqsim-process" / "target" / "classes" / "neqsim"
    classes.mkdir(parents=True)
    (classes / "Old.class").write_bytes(b"")
    _jvm_started_at(monkeypatch, time.time() + 3600)
    assert setup.changed_since_jvm_start(
        tmp_path / "neqsim-process" / "target" / "classes"
    ) is None
    _jvm_started_at(monkeypatch, time.time() - 3600)
    with pytest.raises(setup.NeqSimStaleClassesError, match="Old.class"):
        setup.verify_classes_unchanged(
            tmp_path / "neqsim-process" / "target" / "classes"
        )


@pytest.mark.skipif(os.name != "nt", reason="MAX_PATH applies to Windows only")
def test_class_path_beyond_windows_max_path_is_scanned(tmp_path, monkeypatch):
    deep = setup._long_path(tmp_path) + "\\" + "\\".join(["d" * 60] * 4)
    os.makedirs(deep)
    open(deep + "\\" + "C" * 60 + ".class", "wb").close()
    _jvm_started_at(monkeypatch, time.time() - 3600)
    assert setup.changed_since_jvm_start(tmp_path).name == "C" * 60 + ".class"


def test_reused_jvm_with_rebuilt_checkout_fails(tmp_path, monkeypatch):
    (tmp_path / "neqsim-process/src/main/java").mkdir(parents=True)
    (tmp_path / "pom.xml").write_text("<project/>", encoding="utf-8")
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    classes = tmp_path / "neqsim-process" / "target" / "classes"
    classes.mkdir(parents=True)
    monkeypatch.setattr(setup, "_startup_jar", None)
    monkeypatch.setattr(setup, "_ensure_jvm_available", lambda verbose=True: None)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    _mock_running_java_version(monkeypatch)
    monkeypatch.setattr(setup, "loaded_neqsim_source", lambda probe=None: classes)
    monkeypatch.setattr(
        setup, "changed_since_jvm_start", lambda source: classes / "X.class"
    )
    with pytest.raises(setup.NeqSimStaleClassesError, match="recompile=True"):
        setup.neqsim_init(project_root=tmp_path, verbose=False)


def test_reused_jvm_with_rebuilt_thermo_module_fails(tmp_path, monkeypatch):
    (tmp_path / "neqsim-process/src/main/java").mkdir(parents=True)
    (tmp_path / "pom.xml").write_text("<project/>", encoding="utf-8")
    (tmp_path / "neqsim-mcp-server").mkdir()
    (tmp_path / "neqsim-mcp-server/pom.xml").touch()
    classes = tmp_path / "neqsim-process" / "target" / "classes"
    classes.mkdir(parents=True)
    thermo_classes = tmp_path / "neqsim-thermo" / "target" / "classes"
    thermo_classes.mkdir(parents=True)
    monkeypatch.setattr(setup, "_startup_jar", None)
    monkeypatch.setattr(setup, "_ensure_jvm_available", lambda verbose=True: None)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(
        setup.jpype,
        "JClass",
        lambda name: SimpleNamespace(getProperty=lambda _name: "21"),
    )
    monkeypatch.setattr(
        setup,
        "loaded_neqsim_source",
        lambda probe=None: (
            thermo_classes if probe == setup.THERMO_PROBE_CLASS else classes
        ),
    )
    monkeypatch.setattr(
        setup,
        "changed_since_jvm_start",
        lambda source: (
            thermo_classes / "SystemSrkEos.class"
            if Path(source) == thermo_classes
            else None
        ),
    )
    with pytest.raises(setup.NeqSimStaleClassesError, match="SystemSrkEos.class"):
        setup.neqsim_init(project_root=tmp_path, verbose=False)


def test_external_jvm_source_discovery(tmp_path):
    # JPype can start only once per process. Isolate the external loader from other tests.
    script = textwrap.dedent("""
        import sys
        import zipfile
        from pathlib import Path

        import jpype
        import pytest
        import neqsim_dev_setup as setup
        import pvt_study

        root = Path(sys.argv[1])
        jpype.startJVM(classpath=[], convertStrings=False)
        with pytest.raises(setup.NeqSimSourceMismatchError, match=setup.PROBE_CLASS):
            setup.neqsim_init(project_root=root, verbose=False)
        with pytest.raises(setup.NeqSimSourceMismatchError, match="Cannot determine") as error:
            setup.verify_loaded_source(root, "java.lang.String")
        assert "restart" not in str(error.value).lower()

        jar = setup._requested_neqsim_jar(setup._find_packaged_jars())
        classes = root / "classes with # and spaces"
        name = "neqsim.util.ExcludeFromJacocoGeneratedReport"
        with zipfile.ZipFile(jar) as archive:
            archive.extract(name.replace(".", "/") + ".class", classes)
        jpype.addClassPath(str(classes))
        assert setup.verify_loaded_source(classes, name) == classes

        # The pip wheel adds its JAR through the same JPype loader.
        jpype.addClassPath(str(jar))
        pvt_study.ROOT = root
        ns, adapter = pvt_study._runtime()
        assert str(adapter.class_.getName()) == "neqsim.pvtsimulation.util.PVTFluidStudy"
        assert ns.REQUESTED_SOURCE == ns.LOADED_SOURCE == jar
        assert ns.LOADED_SHA256 is None
        """)
    env = os.environ.copy()
    env.pop("NEQSIM_JAR", None)
    subprocess.run(
        [sys.executable, "-c", script, str(tmp_path)],
        cwd=Path(setup.__file__).parent,
        env=env,
        check=True,
        timeout=60,
    )


def test_devtools_only_checkout_does_not_trigger_maven(tmp_path):
    (tmp_path / "pom.xml").touch()
    assert not setup._is_source_checkout(tmp_path)
    (tmp_path / "neqsim-process/src/main/java").mkdir(parents=True)
    assert setup._is_source_checkout(tmp_path)
