"""CI-safe tests for the explicit plugin toolkit refresh."""

import os
import subprocess
import venv
from pathlib import Path

import neqsim_doctor as doctor
import pytest

pytestmark = pytest.mark.ci


def _plugin(path):
    path.mkdir(parents=True)
    (path / "plugin.json").write_text('{"name": "neqsim"}', encoding="utf-8")
    toolkit = path / "toolkit"
    toolkit.mkdir()
    (toolkit / "pyproject.toml").write_text(
        '[build-system]\nrequires = []\nbuild-backend = "backend"\n'
        'backend-path = ["."]\n'
        '[project]\nname = "neqsim-dev-setup"\nversion = "1.0.0"\n',
        encoding="utf-8",
    )
    (toolkit / "backend.py").write_text(
        """\
from pathlib import Path
from zipfile import ZipFile

def build_wheel(wheel_directory, config_settings=None, metadata_directory=None):
    name = "neqsim_dev_setup-1.0.0-py3-none-any.whl"
    info = "neqsim_dev_setup-1.0.0.dist-info"
    with ZipFile(Path(wheel_directory) / name, "w") as wheel:
        wheel.write("neqsim_cli.py")
        wheel.writestr(info + "/METADATA", "Metadata-Version: 2.1\\nName: neqsim-dev-setup\\nVersion: 1.0.0\\n")
        wheel.writestr(info + "/WHEEL", "Wheel-Version: 1.0\\nGenerator: test\\nRoot-Is-Purelib: true\\nTag: py3-none-any\\n")
        wheel.writestr(info + "/RECORD", "")
    return name
""",
        encoding="utf-8",
    )
    return path


def test_refresh_reinstalls_same_version_in_selected_interpreter(tmp_path):
    """Run real pip offline and then execute the newly installed CLI."""
    plugin = _plugin(tmp_path / "plugin")
    toolkit = plugin / "toolkit"
    cli = toolkit / "neqsim_cli.py"
    cli.write_text("print('old toolkit')\n", encoding="utf-8")
    env_dir = tmp_path / "python environment"
    venv.EnvBuilder(with_pip=True).create(env_dir)
    python = env_dir / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    env = {
        **os.environ,
        "PIP_NO_INDEX": "1",
        "PIP_DISABLE_PIP_VERSION_CHECK": "1",
        "PYTHONPATH": "",
    }

    def run(*args):
        return subprocess.run(
            [str(python), *map(str, args)],
            cwd=tmp_path,
            env=env,
            capture_output=True,
            text=True,
            check=True,
            timeout=120,
        )

    run("-m", "pip", "install", "--no-deps", toolkit)
    assert run("-m", "neqsim_cli").stdout.strip() == "old toolkit"
    cli.write_text("print('new toolkit')\n", encoding="utf-8")

    runner = (
        "import sys; sys.path.insert(0, sys.argv[1]); "
        "import neqsim_doctor; sys.exit(neqsim_doctor.main(sys.argv[2:]))"
    )
    result = run(
        "-c", runner, Path(doctor.__file__).parent, "--update", "--plugin-root", plugin
    )

    assert f"Target Python: {python}" in result.stdout
    assert f"Plugin: {plugin}" in result.stdout
    assert run("-m", "neqsim_cli").stdout.strip() == "new toolkit"


def test_multiple_snapshots_require_an_explicit_root(monkeypatch, tmp_path, capsys):
    first = _plugin(tmp_path / "first")
    second = _plugin(tmp_path / "second")
    monkeypatch.delenv("PLUGIN_ROOT", raising=False)
    monkeypatch.setattr(
        doctor,
        "_plugin_snapshot_manifests",
        lambda: [
            {"name": "neqsim", "manifest": root / "plugin.json"}
            for root in (first, second)
        ],
    )

    assert doctor.main(["--update"]) == 1
    output = capsys.readouterr().out
    assert "--plugin-root PATH" in output
    assert str(first) in output and str(second) in output


@pytest.mark.parametrize("selection", ["active", "unique"])
def test_selects_active_or_unique_plugin(monkeypatch, tmp_path, selection):
    plugin = _plugin(tmp_path / "plugin")
    if selection == "active":
        monkeypatch.setenv("PLUGIN_ROOT", str(plugin))
    else:
        monkeypatch.delenv("PLUGIN_ROOT", raising=False)
        monkeypatch.setattr(
            doctor,
            "_plugin_snapshot_manifests",
            lambda: [{"name": "neqsim", "manifest": plugin / "plugin.json"}],
        )
    commands = []

    def install(command, **kwargs):
        commands.append(command)
        return subprocess.CompletedProcess(command, 0)

    monkeypatch.setattr(doctor.subprocess, "run", install)
    assert doctor.main(["--update"]) == 0
    assert commands[0][-1] == str(plugin / "toolkit")


def test_install_failure_is_not_reported_as_success(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(command, 1),
    )

    assert doctor.main(["--update", "--plugin-root", str(plugin)]) == 1
    assert "Toolkit installation failed (pip exit 1)" in capsys.readouterr().out


def test_invalid_plugin_does_not_run_pip(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    (plugin / "plugin.json").write_text('{"name": "other"}', encoding="utf-8")
    monkeypatch.setattr(
        doctor.subprocess, "run", lambda *args, **kwargs: pytest.fail("pip was run")
    )

    assert doctor.main(["--update", "--plugin-root", str(plugin)]) == 1
    assert "Not a NeqSim plugin" in capsys.readouterr().out
