"""CI-safe tests for synchronizing the installed toolkit from a plugin bundle."""

import os
import subprocess
import sys
from pathlib import PurePosixPath
from types import SimpleNamespace

import neqsim_doctor as doctor
import pytest

pytestmark = pytest.mark.ci


def _plugin_root(path, source_text="def main():\n    print('bundle-v2')\n"):
    path.mkdir(parents=True)
    (path / "plugin.json").write_text(
        '{"name": "neqsim", "version": "2.0.0"}', encoding="utf-8"
    )
    toolkit = path / "toolkit"
    toolkit.mkdir()
    (toolkit / "pyproject.toml").write_text(
        '[project]\nname = "neqsim-dev-setup"\nversion = "1.0.0"\n'
        '[tool.setuptools]\npy-modules = ["neqsim_cli"]\npackages = []\n',
        encoding="utf-8",
    )
    (toolkit / "neqsim_cli.py").write_text(source_text, encoding="utf-8")
    return path


def _install_metadata(monkeypatch, install_root, version="1.0.0"):
    return monkeypatch.setattr(
        doctor.importlib_metadata,
        "distribution",
        lambda name: SimpleNamespace(
            version=version,
            files=[PurePosixPath("neqsim_cli.py")],
            locate_file=lambda record: install_root / str(record),
        ),
    )


def test_update_reinstalls_same_version_bundle_and_cli_runs_new_code(
    monkeypatch, tmp_path
):
    """Content differences trigger a targeted reinstall even when versions match."""
    plugin = _plugin_root(tmp_path / "plugin")
    installed = tmp_path / "site-packages"
    installed.mkdir()
    (installed / "neqsim_cli.py").write_text(
        "def main():\n    print('installed-v1')\n", encoding="utf-8"
    )
    _install_metadata(monkeypatch, installed)
    calls = []

    def install(command, **kwargs):
        calls.append(command)
        if command[3] == "check":
            return subprocess.CompletedProcess(command, 0, "No broken requirements found.", "")
        assert command[0] == sys.executable
        assert command[1:6] == [
            "-m",
            "pip",
            "install",
            "--no-deps",
            "--force-reinstall",
        ]
        assert command[6] == str(plugin / "toolkit")
        (installed / "neqsim_cli.py").write_bytes(
            (plugin / "toolkit" / "neqsim_cli.py").read_bytes()
        )
        return subprocess.CompletedProcess(command, 0, "", "")

    with monkeypatch.context() as patch:
        patch.setattr(doctor.subprocess, "run", install)
        doctor._results.clear()
        doctor.update_plugin_toolkit(str(plugin))

    assert sum(command[3] == "install" for command in calls) == 1
    assert doctor._results[-1]["passed"]
    result = subprocess.run(
        [sys.executable, "-c", "import neqsim_cli; neqsim_cli.main()"],
        capture_output=True,
        text=True,
        check=True,
        cwd=tmp_path,
        env={**os.environ, "PYTHONPATH": str(installed)},
    )
    assert result.stdout.strip() == "bundle-v2"


def test_matching_toolkit_is_not_reinstalled(monkeypatch, tmp_path):
    plugin = _plugin_root(tmp_path / "plugin")
    installed = tmp_path / "site-packages"
    installed.mkdir()
    (installed / "neqsim_cli.py").write_bytes(
        (plugin / "toolkit" / "neqsim_cli.py").read_bytes()
    )
    _install_metadata(monkeypatch, installed)

    def run_pip(command, **_kwargs):
        assert command[3] == "check"
        return subprocess.CompletedProcess(command, 0, "No broken requirements found.", "")

    monkeypatch.setattr(doctor.subprocess, "run", run_pip)
    doctor._results.clear()
    doctor.update_plugin_toolkit(str(plugin))

    assert doctor._results[-1]["passed"]
    assert "already synchronized" in doctor._results[-1]["message"]


def test_toolkit_dependency_issues_are_reported_without_installing_dependencies(
    monkeypatch, tmp_path
):
    plugin = _plugin_root(tmp_path / "plugin")
    installed = tmp_path / "site-packages"
    installed.mkdir()
    (installed / "neqsim_cli.py").write_text(
        "def main():\n    print('installed-v1')\n", encoding="utf-8"
    )
    _install_metadata(monkeypatch, installed)

    def run_pip(command, **_kwargs):
        if command[3] == "install":
            (installed / "neqsim_cli.py").write_bytes(
                (plugin / "toolkit" / "neqsim_cli.py").read_bytes()
            )
            return subprocess.CompletedProcess(command, 0, "", "")
        return subprocess.CompletedProcess(
            command,
            1,
            "neqsim-dev-setup 1.0.0 has requirement fake-lib>=2, "
            "but you have fake-lib 1.0.",
            "",
        )

    monkeypatch.setattr(doctor.subprocess, "run", run_pip)
    doctor._results.clear()
    doctor.update_plugin_toolkit(str(plugin))

    result = doctor._results[-1]
    assert not result["passed"]
    assert "fake-lib>=2" in result["message"]
    assert "does not change dependencies" in result["fix_hint"]


def test_verbose_plugin_diagnostics_report_toolkit_fingerprints(
    monkeypatch, tmp_path, capsys
):
    import discovery_registry

    plugin_base = tmp_path / "plugins"
    plugin = _plugin_root(plugin_base / "neqsim")
    installed = tmp_path / "site-packages"
    installed.mkdir()
    (installed / "neqsim_cli.py").write_bytes(
        (plugin / "toolkit" / "neqsim_cli.py").read_bytes()
    )
    _install_metadata(monkeypatch, installed)
    monkeypatch.setattr(discovery_registry, "plugin_bases", lambda: [plugin_base])
    monkeypatch.setattr(
        doctor, "_marketplace_plugin_versions", lambda: ({"neqsim": "2.0.0"}, None)
    )

    doctor.check_plugin_snapshots()

    output = capsys.readouterr().out
    assert f"Toolkit target interpreter: {sys.executable}" in output
    assert "plugin 2.0.0, toolkit 1.0.0; installed toolkit 1.0.0" in output
    assert "in sync; bundle fingerprint" in output
    assert "installed fingerprint" in output


def test_ambiguous_plugin_bundles_require_explicit_selection(
    monkeypatch, tmp_path
):
    import discovery_registry

    plugin_base = tmp_path / "plugins"
    _plugin_root(plugin_base / "vscode" / "neqsim")
    _plugin_root(plugin_base / "copilot" / "neqsim")
    monkeypatch.setattr(discovery_registry, "plugin_bases", lambda: [plugin_base])
    monkeypatch.delenv("PLUGIN_ROOT", raising=False)
    monkeypatch.delenv("NEQSIM_AGENT_PLUGINS_HOME", raising=False)

    def unexpected_install(*_args, **_kwargs):
        pytest.fail("ambiguous bundles must not be installed")

    monkeypatch.setattr(doctor.subprocess, "run", unexpected_install)
    doctor._results.clear()
    doctor.update_plugin_toolkit()

    assert not doctor._results[-1]["passed"]
    assert "multiple NeqSim plugin bundles" in doctor._results[-1]["message"]
    assert "--plugin-root PATH" in doctor._results[-1]["message"]


def test_installation_failure_is_reported_with_actionable_context(
    monkeypatch, tmp_path
):
    plugin = _plugin_root(tmp_path / "plugin")
    installed = tmp_path / "site-packages"
    installed.mkdir()
    (installed / "neqsim_cli.py").write_text(
        "def main():\n    print('installed-v1')\n", encoding="utf-8"
    )
    _install_metadata(monkeypatch, installed)
    calls = []

    def fail_install(command, **_kwargs):
        calls.append(command)
        return subprocess.CompletedProcess(command, 1, "", "build backend failed")

    monkeypatch.setattr(doctor.subprocess, "run", fail_install)
    doctor._results.clear()
    doctor.update_plugin_toolkit(str(plugin))

    assert calls[0][0] == sys.executable
    assert not doctor._results[-1]["passed"]
    assert "build backend failed" in doctor._results[-1]["message"]
    assert "neqsim doctor --update" in doctor._results[-1]["fix_hint"]
