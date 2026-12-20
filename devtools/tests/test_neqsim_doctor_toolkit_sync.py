"""CI-safe tests for the explicit plugin toolkit refresh."""

import os
import subprocess
import venv
from pathlib import Path
from types import SimpleNamespace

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
        '[project]\nname = "neqsim-dev-setup"\nversion = "1.0.0"\n'
        '[tool.setuptools]\npy-modules = ["neqsim_cli"]\npackages = []\n',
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

    def run(*args, check=True):
        return subprocess.run(
            [str(python), *map(str, args)],
            cwd=tmp_path,
            env=env,
            capture_output=True,
            text=True,
            check=check,
            timeout=120,
        )

    run("-m", "pip", "install", "--no-deps", toolkit)
    assert run("-m", "neqsim_cli").stdout.strip() == "old toolkit"
    runner = (
        "import sys; sys.path.insert(0, sys.argv[1]); "
        "import neqsim_doctor; sys.exit(neqsim_doctor.main(sys.argv[2:]))"
    )
    matching = run(
        "-c", runner, Path(doctor.__file__).parent, "--update", "--plugin-root", plugin
    )
    assert "already synchronized" in matching.stdout
    cli.write_text("print('new toolkit')\n", encoding="utf-8")

    diagnostic = run(
        "-c",
        "import sys; sys.path.insert(0, sys.argv[1]); "
        "import neqsim_doctor; from pathlib import Path; "
        "neqsim_doctor._report_toolkit_sync(Path(sys.argv[2]))",
        Path(doctor.__file__).parent,
        plugin,
    )
    assert "out of sync" in diagnostic.stdout
    result = run(
        "-c", runner, Path(doctor.__file__).parent, "--update", "--plugin-root", plugin
    )

    assert f"Target Python: {python}" in result.stdout
    assert f"Plugin: {plugin}" in result.stdout
    assert run("-m", "neqsim_cli").stdout.strip() == "new toolkit"
    matching = run(
        "-c", runner, Path(doctor.__file__).parent, "--update", "--plugin-root", plugin
    )
    assert "already synchronized" in matching.stdout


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

    comparisons = iter((False, True))
    monkeypatch.setattr(doctor, "_report_toolkit_sync", lambda root: next(comparisons))
    monkeypatch.setattr(doctor, "_check_toolkit_dependencies", lambda: 0)
    monkeypatch.setattr(doctor.subprocess, "run", install)
    assert doctor.main(["--update"]) == 0
    assert commands[0][-1] == str(plugin / "toolkit")


def test_install_failure_is_not_reported_as_success(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(doctor, "_report_toolkit_sync", lambda root: False)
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


def test_dependency_failure_is_reported_without_reinstall(
    monkeypatch, tmp_path, capsys
):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(doctor, "_report_toolkit_sync", lambda root: True)
    calls = []

    def run(command, **kwargs):
        calls.append(command)
        return subprocess.CompletedProcess(command, 1, "missing dependency\n", "")

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--update", "--plugin-root", str(plugin)]) == 1
    assert calls == [[doctor.sys.executable, "-m", "pip", "check"]]
    assert "missing dependency" in capsys.readouterr().out


@pytest.mark.parametrize(
    ("saved", "expected"),
    [
        (r"c:\APPL\project", r"c:\APPL\project"),
        (r"C:\appl-other\project", r"C:\appl\neqsim-agentic-ai"),
        (r"C:\appl\..\elsewhere", r"C:\appl\neqsim-agentic-ai"),
        (None, r"C:\appl\neqsim-agentic-ai"),
    ],
)
def test_repair_base_respects_windows_path_boundaries(monkeypatch, saved, expected):
    import new_task

    monkeypatch.setattr(new_task, "read_task_defaults", lambda: {"base_folder": saved})
    assert str(doctor._repair_environment_base()).casefold() == expected.casefold()


def test_repair_base_accepts_explicit_approved_path(monkeypatch):
    import new_task

    monkeypatch.setattr(
        new_task, "read_task_defaults", lambda: pytest.fail("saved settings not needed")
    )
    assert str(doctor._repair_environment_base(r"D:\approved")) == r"D:\approved"
    with pytest.raises(ValueError, match="not an absolute path"):
        doctor._repair_environment_base(r"D:relative")


@pytest.mark.parametrize("consent", ["yes", "no"])
def test_repair_requires_consent_before_switching(monkeypatch, tmp_path, consent):
    plugin = _plugin(tmp_path / "plugin")
    skill = tmp_path / "neqsim-enterprise"
    skill.mkdir()
    (plugin / "wheels").mkdir()
    (skill / "wheels").mkdir()
    (skill / "requirements-live.txt").write_text("example\n", encoding="utf-8")
    old = "old-interpreter"
    changes = []
    commands = []
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(doctor, "_repair_plugins", lambda root: [plugin, skill])
    monkeypatch.setattr(
        doctor, "_repair_environment_base", lambda override: tmp_path / "base"
    )
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: changes.append(value) if write else old,
    )
    monkeypatch.setattr("builtins.input", lambda prompt: consent)
    monkeypatch.setattr(doctor, "_notify_windows_environment_changed", lambda: True)

    def run(command, **kwargs):
        commands.append((command, kwargs["env"]))
        return subprocess.CompletedProcess(command, 0)

    monkeypatch.setattr(doctor.subprocess, "run", run)
    result = doctor.main(["--repair-python", "--plugin-root", str(plugin)])

    assert result == (0 if consent == "yes" else 1)
    assert len(changes) == (1 if consent == "yes" else 0)
    assert any("requirements-live.txt" in str(cmd) for cmd, _ in commands)
    installs = [cmd for cmd, _ in commands if "install" in cmd]
    assert all("--find-links" in cmd for cmd in installs)
    assert any(str(plugin / "wheels") in cmd for cmd in installs)
    assert any(str(skill / "wheels") in cmd for cmd in installs)
    assert sum("-c" in cmd for cmd, _ in commands) == 4
    assert all(env["PIP_NO_INPUT"] == "1" for _, env in commands)
    assert all("PYTHONPATH" not in env for _, env in commands)


def test_repair_install_failure_never_changes_selection(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(doctor, "_repair_plugins", lambda root: [plugin])
    monkeypatch.setattr(
        doctor, "_repair_environment_base", lambda override: tmp_path / "base"
    )
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: (
            pytest.fail("unexpected write") if write else None
        ),
    )
    monkeypatch.setattr(
        "builtins.input", lambda prompt: pytest.fail("unexpected prompt")
    )
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(command, 1),
    )
    assert doctor.main(["--repair-python"]) == 1
    assert "Existing selection is unchanged" in capsys.readouterr().out


def test_repair_unwritable_base_preserves_selection(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    base = tmp_path / "not-a-directory"
    base.write_text("existing file", encoding="utf-8")
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(doctor, "_repair_plugins", lambda root: [plugin])
    monkeypatch.setattr(doctor, "_repair_environment_base", lambda override: base)
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: (
            pytest.fail("unexpected write") if write else None
        ),
    )
    monkeypatch.setattr(
        doctor.subprocess, "run", lambda *args, **kwargs: pytest.fail("unexpected run")
    )
    assert doctor.main(["--repair-python"]) == 1
    assert "--repair-base" in capsys.readouterr().out
    assert base.read_text(encoding="utf-8") == "existing file"


def test_repair_verification_failure_never_changes_selection(
    monkeypatch, tmp_path, capsys
):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(doctor, "_repair_plugins", lambda root: [plugin])
    monkeypatch.setattr(
        doctor, "_repair_environment_base", lambda override: tmp_path / "base"
    )
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: (
            pytest.fail("unexpected write") if write else None
        ),
    )
    monkeypatch.setattr(
        "builtins.input", lambda prompt: pytest.fail("unexpected prompt")
    )
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, int("-c" in command and "import_check" in command[2])
        ),
    )
    assert doctor.main(["--repair-python"]) == 1
    assert "runtime verification failed" in capsys.readouterr().out


def test_repair_does_not_overwrite_concurrent_selection(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    selections = iter(("before", "after"))
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(doctor, "_repair_plugins", lambda root: [plugin])
    monkeypatch.setattr(
        doctor, "_repair_environment_base", lambda override: tmp_path / "base"
    )
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: (
            pytest.fail("unexpected write") if write else next(selections)
        ),
    )
    monkeypatch.setattr("builtins.input", lambda prompt: "yes")
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(command, 0),
    )
    assert doctor.main(["--repair-python"]) == 1
    assert "refusing to overwrite" in capsys.readouterr().out


@pytest.mark.skipif(
    os.name == "nt", reason="POSIX smoke test remaps the venv interpreter"
)
def test_repair_installs_and_verifies_a_local_offline_plugin(monkeypatch, tmp_path):
    plugin = _plugin(tmp_path / "plugin")
    (plugin / "toolkit" / "neqsim_cli.py").write_text("VALUE = 1\n", encoding="utf-8")
    scripts = plugin / "scripts"
    scripts.mkdir()
    (scripts / "install_skill_packages.py").write_text(
        "import plugin_installer as installer\n", encoding="utf-8"
    )
    (scripts / "plugin_installer.py").write_text(
        "import shutil\n"
        "def copy_source_tree(source, destination, project=False):\n"
        "    shutil.copytree(source, destination)\n"
        "def import_check(python, out):\n"
        "    import neqsim_cli\n"
        "    return neqsim_cli.VALUE == 1, set()\n",
        encoding="utf-8",
    )
    actual_run = subprocess.run
    selected = []
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor, "_plugin_toolkit_root", lambda root: plugin)
    monkeypatch.setattr(
        doctor, "_repair_environment_base", lambda override: tmp_path / "base"
    )
    monkeypatch.setattr(
        doctor,
        "_windows_user_python",
        lambda value=None, write=False: selected.append(value) if write else None,
    )
    monkeypatch.setattr(doctor, "_notify_windows_environment_changed", lambda: True)
    monkeypatch.setattr("builtins.input", lambda prompt: "yes")
    monkeypatch.setenv("PIP_NO_INDEX", "1")

    def run(command, **kwargs):
        executable = Path(command[0])
        if executable.name == "python.exe" and executable.parent.name == "Scripts":
            command = [str(executable.parent.parent / "bin" / "python"), *command[1:]]
        return actual_run(command, **kwargs)

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--repair-python", "--plugin-root", str(plugin)]) == 0
    assert len(selected) == 1
    target = Path(selected[0]).parent.parent
    assert (target / "sources" / "toolkit" / "neqsim_cli.py").is_file()
    assert (target / "bin" / "python").is_file()


def test_verbose_reports_selected_plugin_and_sync(monkeypatch, tmp_path, capsys):
    plugin = _plugin(tmp_path / "plugin")
    monkeypatch.setattr(doctor, "TOOLKIT_MODE", True)
    monkeypatch.setattr(
        doctor, "_toolkit_comparison", lambda root: ("1", "abc", "1", "def", False)
    )
    monkeypatch.setattr(doctor, "check_plugin_snapshots", lambda: None)
    monkeypatch.setitem(
        doctor.sys.modules,
        "new_task",
        SimpleNamespace(task_defaults_path=lambda: "", read_task_defaults=lambda: {}),
    )
    monkeypatch.setitem(
        doctor.sys.modules,
        "configure_folders",
        SimpleNamespace(folder_status=lambda: {"current": {}, "search_roots": []}),
    )
    for name in (
        "check_java",
        "check_uv",
        "check_packaged_jar",
        "check_mcp_launcher",
        "check_cli_on_path",
        "check_task_root",
        "check_report_template",
        "check_document_root",
    ):
        monkeypatch.setattr(doctor, name, lambda *args: None)

    assert doctor.main(["--verbose", "--plugin-root", str(plugin)]) == 0
    output = capsys.readouterr().out
    assert f"Plugin: {plugin}" in output
    assert "Bundled toolkit: 1, SHA-256 abc" in output
    assert "Installed toolkit: 1, SHA-256 def" in output
    assert "Toolkit status: out of sync" in output


def test_comparison_detects_package_data_and_requirement_changes(monkeypatch, tmp_path):
    plugin = _plugin(tmp_path / "plugin")
    toolkit = plugin / "toolkit"
    (toolkit / "neqsim_cli.py").write_text("cli\n", encoding="utf-8")
    package = toolkit / "example"
    package.mkdir()
    (package / "__init__.py").write_text("", encoding="utf-8")
    (package / "data.yaml").write_text("old\n", encoding="utf-8")
    (toolkit / "pyproject.toml").write_text(
        '[project]\nname = "neqsim-dev-setup"\nversion = "1.0.0"\n'
        'dependencies = ["example>=1"]\n'
        '[tool.setuptools]\npy-modules = ["neqsim_cli"]\npackages = ["example"]\n'
        '[tool.setuptools.package-data]\nexample = ["*.yaml"]\n',
        encoding="utf-8",
    )
    installed = tmp_path / "installed"
    installed.mkdir()
    (installed / "example").mkdir()
    files = ["neqsim_cli.py", "example/__init__.py", "example/data.yaml"]
    for name in files:
        (installed / name).write_bytes((toolkit / name).read_bytes())
    dist = SimpleNamespace(
        version="1.0.0",
        files=[Path(name) for name in files],
        requires=["example>=1"],
        entry_points=[],
        metadata={},
        locate_file=lambda name: installed / name,
        read_text=lambda name: None,
    )
    monkeypatch.setattr(doctor.metadata, "distributions", lambda **kwargs: [dist])
    assert doctor._toolkit_comparison(plugin)[-1] is True
    (package / "data.yaml").write_text("new\n", encoding="utf-8")
    assert doctor._toolkit_comparison(plugin)[-1] is False
    (package / "data.yaml").write_text("old\n", encoding="utf-8")
    dist.requires = ["example>=2"]
    assert doctor._toolkit_comparison(plugin)[-1] is False


def test_recursive_package_data_ignores_undeclared_hidden_files(tmp_path):
    """Use the recursive example package layout without hashing local caches."""
    examples = tmp_path / "examples"
    nested = examples / "nested"
    cache = examples / ".cache"
    nested.mkdir(parents=True)
    cache.mkdir()
    for path in (
        examples / "__init__.py",
        nested / "__init__.py",
        nested / "data.yaml",
        nested / ".local.yaml",
        cache / "data.yaml",
    ):
        path.write_text("data", encoding="utf-8")
    project = {
        "tool": {
            "setuptools": {
                "py-modules": [],
                "packages": ["examples", "examples.nested"],
                "package-data": {"examples": ["**/*.yaml", "**/*.py"]},
            }
        }
    }
    assert set(doctor._toolkit_files(tmp_path, project)) == {
        "examples/__init__.py",
        "examples/nested/__init__.py",
        "examples/nested/data.yaml",
    }
    project["tool"]["setuptools"]["package-data"]["examples.nested"] = [".local.yaml"]
    assert "examples/nested/.local.yaml" in doctor._toolkit_files(tmp_path, project)
