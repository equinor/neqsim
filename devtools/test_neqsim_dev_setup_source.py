"""Loaded-versus-requested NeqSim code-source checks in neqsim_dev_setup (issue #5632)."""

import sys
import zipfile
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

import neqsim_dev_setup as setup


def _jar(path, with_neqsim=True):
    with zipfile.ZipFile(path, "w") as archive:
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


def test_matching_jar_records_requested_loaded_and_hash(tmp_path, monkeypatch):
    requested = _jar(tmp_path / "neqsim-3.30.0.jar")
    dependency = _jar(tmp_path / "dep.jar", with_neqsim=False)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(
        setup, "loaded_neqsim_source", lambda probe=None: requested.resolve()
    )
    ns = setup._init_from_jars([requested, dependency], None, False, True)
    assert ns.REQUESTED_SOURCE == ns.LOADED_SOURCE == requested.resolve()
    assert ns.LOADED_SHA256 == setup.source_sha256(requested)


def test_two_neqsim_jars_are_rejected_before_jvm_start(tmp_path, monkeypatch):
    jars = [_jar(tmp_path / "neqsim-3.23.0.jar"), _jar(tmp_path / "neqsim-3.30.0.jar")]

    def fail_start(*args, **kwargs):
        raise AssertionError("JVM must not start with an ambiguous classpath")

    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: False)
    monkeypatch.setattr(setup.jpype, "startJVM", fail_start)
    with pytest.raises(setup.NeqSimSourceMismatchError, match="more than one"):
        setup._init_from_jars(jars, None, False, True)


def test_reused_jvm_from_other_build_fails_in_checkout(tmp_path, monkeypatch):
    (tmp_path / "pom.xml").write_text("<project/>", encoding="utf-8")
    monkeypatch.setattr(setup, "_ensure_jvm_available", lambda verbose=True: None)
    monkeypatch.setattr(setup.jpype, "isJVMStarted", lambda: True)
    monkeypatch.setattr(
        setup, "loaded_neqsim_source", lambda probe=None: tmp_path / "pip.jar"
    )
    with pytest.raises(setup.NeqSimSourceMismatchError, match="target"):
        setup.neqsim_init(project_root=tmp_path, verbose=False)
