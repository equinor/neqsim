import os
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

import java_locator as jl

pytestmark = pytest.mark.ci


def _make_java_home(root, name, version=None, with_javac=True):
    """Create a directory that looks like a real Java home to the locator."""
    home = root / name
    (home / "bin").mkdir(parents=True)
    exe = ".exe" if sys.platform.startswith("win") else ""
    (home / "bin" / ("java" + exe)).write_text("")
    if with_javac:
        (home / "bin" / ("javac" + exe)).write_text("")
    if sys.platform.startswith("win"):
        lib = home / "bin" / "server" / "jvm.dll"
    elif sys.platform == "darwin":
        lib = home / "lib" / "server" / "libjvm.dylib"
    else:
        lib = home / "lib" / "server" / "libjvm.so"
    lib.parent.mkdir(parents=True)
    lib.write_text("")
    if version:
        (home / "release").write_text(f'JAVA_VERSION="{version}"\n')
    return home


def _successful_jdk_probe(monkeypatch, java_major, javac_major=None):
    """Mock successful JDK version probes for files created by the test."""
    javac_major = javac_major or java_major

    def run(command, **kwargs):
        executable = os.path.basename(command[0])
        version = javac_major if executable.startswith("javac") else java_major
        prefix = "javac " if executable.startswith("javac") else 'openjdk version "'
        output = prefix + str(version) + ".0.1"
        if not executable.startswith("javac"):
            output += '"'
        return type(
            "CompletedProcess",
            (),
            {"returncode": 0, "stdout": output, "stderr": ""},
        )()

    monkeypatch.setattr(jl.subprocess, "run", run)


@pytest.mark.parametrize(
    "text,expected",
    [
        ('openjdk version "21.0.12.1" 2026-08-18 LTS', 21),
        ('java version "1.8.0_392"', 8),
        ('"25.0.1"', 25),
        ("javac 21.0.4", 21),
        ("", None),
        ("not a version", None),
    ],
)
def test_parse_java_major(text, expected):
    assert jl.parse_java_major(text) == expected


def test_inspect_rejects_directory_without_jvm_library(tmp_path):
    home = tmp_path / "fake"
    (home / "bin").mkdir(parents=True)
    exe = ".exe" if sys.platform.startswith("win") else ""
    (home / "bin" / ("java" + exe)).write_text("")
    assert jl._inspect(str(home), "test") is None


def test_inspect_reads_version_from_release_file(tmp_path):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    install = jl._inspect(str(home), "test", allow_binary_probe=False)
    assert install.major == 21
    assert install.is_jdk is True


def test_find_installs_prefers_jdk_then_newest(tmp_path, monkeypatch):
    old_jdk = _make_java_home(tmp_path, "jdk-17", version="17.0.10")
    new_jdk = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    new_jre = _make_java_home(tmp_path, "jre-25", version="25.0.1", with_javac=False)
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test")])

    installs = jl.find_java_installs()

    assert [i.home for i in installs] == [str(new_jdk), str(old_jdk), str(new_jre)]


def test_find_installs_skips_versions_below_minimum(tmp_path, monkeypatch):
    _make_java_home(tmp_path, "jdk-8", version="1.8.0_392")
    _make_java_home(tmp_path, "jdk-16", version="16.0.2")
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test")])

    assert jl.find_java_installs() == []


@pytest.mark.parametrize("version", ["1.8.0_392", "16.0.2", "17.0.10"])
def test_java_home_must_meet_core_runtime_minimum(tmp_path, monkeypatch, version):
    home = _make_java_home(tmp_path, "jdk", version=version)
    monkeypatch.setenv("JAVA_HOME", str(home))
    expected = str(home) if version.startswith("17.") else None
    assert jl.ensure_java_home() == expected
    assert os.environ["JAVA_HOME"] == str(home)


def test_inspect_jdk_requires_working_matching_java_and_javac(tmp_path, monkeypatch):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    _successful_jdk_probe(monkeypatch, 21, javac_major=17)

    assert jl.inspect_jdk(str(home), min_major=21) is None

    _successful_jdk_probe(monkeypatch, 21)
    install = jl.inspect_jdk(str(home), min_major=21)
    assert install.major == 21
    assert install.is_jdk is True


def test_inspect_jdk_rejects_jre_and_unrunnable_binaries(tmp_path, monkeypatch):
    jre = _make_java_home(tmp_path, "jre-21", version="21.0.12.1", with_javac=False)
    jdk = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    _successful_jdk_probe(monkeypatch, 21)

    assert jl.inspect_jdk(str(jre), min_major=21) is None

    monkeypatch.setattr(
        jl.subprocess,
        "run",
        lambda *args, **kwargs: type(
            "CompletedProcess", (), {"returncode": 1, "stdout": "", "stderr": ""}
        )(),
    )
    assert jl.inspect_jdk(str(jdk), min_major=21) is None


def test_find_jdk_installs_returns_only_working_standalone_jdk_21_plus(
    tmp_path, monkeypatch
):
    old_jdk = _make_java_home(tmp_path, "jdk-17", version="17.0.10")
    current_jdk = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    runtime = _make_java_home(
        tmp_path, "jre-25", version="25.0.1", with_javac=False
    )
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.delenv("NEQSIM_MCP_JAVA", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(
        jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test location")]
    )
    _successful_jdk_probe(monkeypatch, 21)

    installs = jl.find_jdk_installs(min_major=21)

    assert [install.home for install in installs] == [str(current_jdk)]
    assert old_jdk.exists()
    assert runtime.exists()


def test_glob_roots_do_not_include_ide_runtimes():
    assert all(
        "redhat.java" not in pattern and "JetBrains" not in pattern
        for pattern, _ in jl._glob_roots()
    )


@pytest.mark.parametrize("path", ["JetBrains/IDE/jbr", ".vscode/extensions/redhat.java-1/jre"])
def test_inspect_jdk_rejects_ide_owned_homes(tmp_path, monkeypatch, path):
    home = _make_java_home(tmp_path, path, version="21")
    _successful_jdk_probe(monkeypatch, 21)
    assert jl.inspect_jdk(home) is None


def test_explicit_java_symlink_resolves_to_jdk(tmp_path, monkeypatch):
    home = _make_java_home(tmp_path, "jdk-21", version="21")
    link = tmp_path / "java"
    try:
        link.symlink_to(home / "bin" / jl._exe("java"))
    except OSError:
        pytest.skip("symlink creation unavailable")
    monkeypatch.setenv("NEQSIM_MCP_JAVA", str(link))
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", list)
    _successful_jdk_probe(monkeypatch, 21)
    assert jl.find_jdk_installs()[0].home == str(home)


def test_jdk_discovery_respects_total_probe_deadline(tmp_path, monkeypatch):
    import subprocess

    for name in ("jdk-a", "jdk-b", "jdk-c"):
        _make_java_home(tmp_path, name, version="21")
    clock = [0.0]
    monkeypatch.setattr(jl.time, "monotonic", lambda: clock[0])
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.delenv("NEQSIM_MCP_JAVA", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test")])

    def stalled(command, **kwargs):
        clock[0] += kwargs["timeout"]
        raise subprocess.TimeoutExpired(command, kwargs["timeout"])

    monkeypatch.setattr(jl.subprocess, "run", stalled)
    assert jl.find_jdk_installs(deadline=2.0) == []
    assert clock[0] == 2.0


def test_jdk_discovery_reaches_valid_candidate_after_stalled_jdks(tmp_path, monkeypatch):
    import subprocess

    for name in ("jdk-a", "jdk-b", "jdk-c"):
        _make_java_home(tmp_path, name, version="21")
    clock = [0.0]
    monkeypatch.setattr(jl.time, "monotonic", lambda: clock[0])
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.delenv("NEQSIM_MCP_JAVA", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda **kwargs: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test")])

    def run(command, **kwargs):
        if "jdk-c" not in command[0]:
            clock[0] += kwargs["timeout"]
            raise subprocess.TimeoutExpired(command, kwargs["timeout"])
        output = "javac 21" if "javac" in command[0] else 'openjdk version "21"'
        return type("Result", (), {"returncode": 0, "stdout": output, "stderr": ""})()

    monkeypatch.setattr(jl.subprocess, "run", run)
    installs = jl.find_jdk_installs(deadline=10.0)
    assert [item.home for item in installs] == [str(tmp_path / "jdk-c")]
    assert clock[0] == 4.0


def test_ensure_java_home_keeps_a_valid_existing_value(tmp_path, monkeypatch):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    monkeypatch.setenv("JAVA_HOME", str(home))
    monkeypatch.setattr(
        jl,
        "find_java_installs",
        lambda **kw: pytest.fail("should not search when JAVA_HOME already works"),
    )

    assert jl.ensure_java_home() == str(home)


def test_ensure_java_home_sets_discovered_home_in_process(tmp_path, monkeypatch):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setenv("PATH", "")
    monkeypatch.setattr(jl, "_java_home_from_path", lambda: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(jl, "_glob_roots", lambda: [(str(tmp_path / "*"), "test")])

    resolved = jl.ensure_java_home()

    assert resolved == str(home)
    assert os.environ["JAVA_HOME"] == str(home)
    assert os.environ["PATH"] == ""


def test_ensure_java_home_does_not_replace_invalid_existing_value(monkeypatch):
    monkeypatch.setenv("JAVA_HOME", "/not/a/jdk")
    monkeypatch.setattr(
        jl,
        "find_java_installs",
        lambda **kw: pytest.fail("must not replace an invalid existing JAVA_HOME"),
    )

    assert jl.ensure_java_home() is None
    assert os.environ["JAVA_HOME"] == "/not/a/jdk"


def test_ensure_java_home_returns_none_when_nothing_found(tmp_path, monkeypatch):
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(jl, "_java_home_from_path", lambda: None)
    monkeypatch.setattr(jl, "_registry_java_homes", list)
    monkeypatch.setattr(
        jl, "_glob_roots", lambda: [(str(tmp_path / "empty" / "*"), "test")]
    )

    assert jl.ensure_java_home() is None


@pytest.mark.skipif(
    sys.platform.startswith("win"), reason="POSIX login-profile persistence"
)
def test_configure_user_java_home_requires_validated_jdk_and_preserves_existing(
    tmp_path, monkeypatch
):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    _successful_jdk_probe(monkeypatch, 21)
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("SHELL", "/bin/bash")

    message = jl.configure_user_java_home(str(home))

    assert str(tmp_path / ".profile") in message
    assert (tmp_path / ".profile").read_text().count("JAVA_HOME") == 1
    with pytest.raises(ValueError, match="login profile already sets JAVA_HOME"):
        jl.configure_user_java_home(str(home))


def test_configure_user_java_home_refuses_existing_process_value(
    tmp_path, monkeypatch
):
    home = _make_java_home(tmp_path, "jdk-21", version="21.0.12.1")
    monkeypatch.setenv("JAVA_HOME", "/existing/value")

    with pytest.raises(ValueError, match="already set in this process"):
        jl.configure_user_java_home(str(home))


def test_configure_user_java_home_writes_only_windows_user_registry(
    tmp_path, monkeypatch
):
    """Windows setup changes HKCU only and leaves machine configuration untouched."""
    home = tmp_path / "jdk-21"
    bin_dir = home / "bin"
    bin_dir.mkdir(parents=True)
    (bin_dir / "java.exe").write_text("")
    (bin_dir / "javac.exe").write_text("")
    library = bin_dir / "server" / "jvm.dll"
    library.parent.mkdir()
    library.write_text("")
    (home / "release").write_text('JAVA_VERSION="21.0.12.1"\n')
    _successful_jdk_probe(monkeypatch, 21)
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(jl, "_IS_WINDOWS", True)
    monkeypatch.setattr(jl, "_IS_MAC", False)
    user_values = {}

    class RegistryKey:
        def __init__(self, hive):
            self.hive = hive

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

    def open_key(hive, path, *args):
        raise FileNotFoundError(path)

    def create_key(hive, path, *args):
        return RegistryKey(hive)

    def query_value(key, name):
        if key.hive == 1 and name in user_values:
            return user_values[name], 1
        raise FileNotFoundError(name)

    def set_value(key, name, reserved, value_type, value):
        user_values[name] = value

    fake_winreg = type(
        "FakeWinreg",
        (),
        {
            "HKEY_CURRENT_USER": 1,
            "HKEY_LOCAL_MACHINE": 2,
            "KEY_QUERY_VALUE": 1,
            "KEY_SET_VALUE": 2,
            "REG_SZ": 1,
            "OpenKey": staticmethod(open_key),
            "CreateKeyEx": staticmethod(create_key),
            "QueryValueEx": staticmethod(query_value),
            "SetValueEx": staticmethod(set_value),
        },
    )
    monkeypatch.setitem(sys.modules, "winreg", fake_winreg)

    result = jl.configure_user_java_home(str(home))

    assert user_values == {"JAVA_HOME": str(home)}
    assert "Saved user-level JAVA_HOME" in result
