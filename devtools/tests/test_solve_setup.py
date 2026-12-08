"""Cross-platform contracts for plugin solve, folder previews and host diagnostics."""

import json
import os
import subprocess
import sys
from pathlib import Path

import new_task
import pytest

pytestmark = pytest.mark.ci
DEVTOOLS = Path(__file__).resolve().parents[1]


def test_selected_python_is_reused_by_children(tmp_path, monkeypatch):
    import solve_python

    monkeypatch.setenv("NEQSIM_PYTHON", str(tmp_path / "wrong python"))
    result = solve_python.probe(sys.executable, ["json", "pathlib"])
    assert result == {"status": "ready", "python": os.path.abspath(sys.executable)}
    child = subprocess.check_output(
        [result["python"], "-c", "import sys; print(sys.executable)"], text=True
    )
    assert child.strip() == result["python"]
    assert solve_python.probe(None, [])["status"] == "unavailable"
    assert (
        solve_python.probe(sys.executable, ["neqsim_absent_test_module"])["status"]
        == "missing_package"
    )


def test_policy_block_stops_after_one_attempt(monkeypatch):
    import solve_python

    calls = []

    def blocked(args, **kwargs):
        calls.append(args)
        error = OSError("blocked by group policy")
        error.winerror = 1260
        raise error

    monkeypatch.setattr(subprocess, "run", blocked)
    result = solve_python.probe(sys.executable, [])
    assert result["status"] == "policy_blocked"
    assert "1260" in result["detail"]
    assert len(calls) == 1


def test_exported_solve_routes_use_preflight(tmp_path):
    import build_agent_plugin as build

    for name in ("solve-task", "solve-process"):
        source = DEVTOOLS.parent / ".github" / "agents" / (name + ".agent.md")
        errors = []
        build.write_agent(name, source, tmp_path, set(), errors, [])
        assert not errors
        recipe = (tmp_path / source.name).read_text(encoding="utf-8")
        assert "solve-python" in recipe
        assert "configurePythonEnvironment" in recipe
        assert "delegat" in recipe.lower().split("solve-python", 1)[1][:1300]
    assert "solve_python" in build.toolkit_modules()


def test_folder_preview_preserves_config_and_search_locations(tmp_path, monkeypatch):
    import configure_folders
    import task_roots

    settings_file = tmp_path / "settings.json"
    base = tmp_path / "base"
    tasks, archive, docs = base / "tasks", tmp_path / "archive", base / "docs"
    for directory in (tasks, archive, docs):
        directory.mkdir(parents=True)
    settings_file.write_text(
        json.dumps(
            {
                "task_root": str(tasks),
                "task_roots": [str(archive), str(tasks)],
                "document_root": str(docs),
            }
        )
    )
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(settings_file))
    monkeypatch.setattr(task_roots, "SETTINGS_FILE", settings_file)
    monkeypatch.delenv("NEQSIM_TASK_ROOT", raising=False)
    monkeypatch.setenv("NEQSIM_DOCUMENT_ROOT", str(docs))
    original = settings_file.read_bytes()
    report = configure_folders.folder_status(str(base))
    assert report["current"]["task_root"] == {
        "path": str(tasks),
        "source": "saved task_root",
    }
    assert report["current"]["document_root"]["source"] == "NEQSIM_DOCUMENT_ROOT"
    assert report["current"]["base_folder"]["source"] == "unsaved default"
    assert report["search_roots"] == [str(tasks.resolve()), str(archive.resolve())]
    assert report["preview"]["paths_changed"] == ["base_folder"]
    assert set(report["preview"]["clears"]) == {
        "task_root",
        "task_roots",
        "document_root",
    }
    assert report["preview"]["settings_changed"]
    elsewhere = tmp_path / "does not exist"
    future = configure_folders.folder_status(str(elsewhere))["preview"]
    assert future["effective"]["task_root"]["path"] == str(elsewhere / "tasks")
    assert future["effective"]["document_root"]["path"] == str(docs)
    assert not elsewhere.exists()
    assert settings_file.read_bytes() == original


@pytest.mark.parametrize(
    "host,section",
    [
        ("vscode", "mcpServers"),
        ("copilot-cli", "mcpServers"),
        ("vscode-legacy", "servers"),
    ],
)
def test_registration_is_scoped_to_host_and_config(tmp_path, host, section):
    import neqsim_doctor as doctor

    config = tmp_path / "mcp.json"
    launcher = tmp_path / "servers" / "NeqsimMcpLauncher.java"
    launcher.parent.mkdir()
    launcher.touch()
    arg = (
        str(launcher)
        if section == "servers"
        else "${PLUGIN_ROOT}/servers/NeqsimMcpLauncher.java"
    )
    server = {"command": "java", "args": [arg]}
    config.write_text(json.dumps({section: {"neqsim": server}}))
    status, _, entry = doctor.mcp_registration(host, config)
    assert status == "verified"
    assert entry[2] == str(launcher)
    config.write_text(
        json.dumps(
            {"servers" if section == "mcpServers" else "mcpServers": {"neqsim": server}}
        )
    )
    assert doctor.mcp_registration(host, config)[0] == "missing"
    if host == "vscode-legacy":
        config.write_text(
            '/* header */ {"servers": '
            + json.dumps({"neqsim": server})
            + ", // user setting\n}"
        )
        assert doctor.mcp_registration(host, config)[0] == "verified"
    config.write_text("{ invalid")
    assert doctor.mcp_registration(host, config)[0] == "not checked"
    config.unlink()
    assert doctor.mcp_registration(host, config)[0] == "missing"


def test_accepted_installer_paths_keep_plural_and_dynamic_root(tmp_path, monkeypatch):
    import configure_folders
    import task_roots

    monkeypatch.chdir(tmp_path)
    for name in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(name, raising=False)
    settings = tmp_path / "settings.json"
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(settings))
    monkeypatch.setattr(task_roots, "SETTINGS_FILE", settings)
    archive = tmp_path / "archive"
    archive.mkdir()
    settings.write_text(json.dumps({"task_root": "cwd", "task_roots": [str(archive)]}))
    original = settings.read_bytes()
    assert configure_folders.configure_folders(lambda _: "", lambda _: None) == 0
    assert settings.read_bytes() == original
    docs = tmp_path / "new docs"
    replies = iter(["", "", str(docs)])
    assert (
        configure_folders.configure_folders(lambda _: next(replies), lambda _: None)
        == 0
    )
    assert json.loads(settings.read_text()) == {
        "task_root": "cwd",
        "task_roots": [str(archive)],
        "document_root": str(docs),
    }


def test_profile_read_only_and_noop_base(tmp_path, monkeypatch):
    import configure_folders
    import setup_profiles
    import task_roots

    for name in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(name, raising=False)
    settings = tmp_path / "settings"
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(settings))
    monkeypatch.setattr(task_roots, "SETTINGS_FILE", settings)
    docs = tmp_path / "profile docs"
    monkeypatch.setattr(
        setup_profiles, "profile_defaults", lambda: {"document_root": str(docs)}
    )
    report = configure_folders.folder_status()
    assert report["current"]["document_root"] == {
        "path": str(docs),
        "source": "installed setup profile",
    }
    assert new_task.resolve_document_root(create_profile=False) == str(docs)
    assert not docs.exists()
    base = tmp_path / "base"
    settings.write_text(json.dumps({"base_folder": str(base)}))
    preview = configure_folders.folder_status(str(base))["preview"]
    assert not preview["settings_changed"] and not preview["paths_changed"]
    assert not base.exists()


def test_unknown_and_ambiguous_hosts_do_not_borrow_other_registrations(
    tmp_path, monkeypatch
):
    import neqsim_doctor as doctor

    for name in (
        "TERM_PROGRAM",
        "TERM_PROGRAM_VERSION",
        "PLUGIN_ROOT",
        "COPILOT_PLUGIN_ROOT",
    ):
        monkeypatch.delenv(name, raising=False)
    snapshots = [
        {
            "name": "neqsim",
            "manifest": tmp_path / str(i) / "plugin.json",
            "install_type": "VS Code marketplace plugin snapshot",
        }
        for i in (1, 2)
    ]
    monkeypatch.setattr(doctor, "_plugin_snapshot_manifests", lambda: snapshots)
    assert doctor.mcp_registration("auto")[0] == "not checked"
    assert doctor.mcp_registration("copilot-cli")[0] == "not checked"
    monkeypatch.setenv("TERM_PROGRAM", "vscode")
    monkeypatch.setenv("TERM_PROGRAM_VERSION", "1.141.2")
    assert doctor.mcp_registration("auto")[0] == "not checked"
    snapshots.pop()
    assert doctor.mcp_registration("auto")[0] == "not checked"
    monkeypatch.setenv(
        "PLUGIN_ROOT", str(tmp_path / ".vscode" / "agent-plugins" / "neqsim")
    )
    assert doctor.mcp_registration("auto")[0] == "missing"


def test_solve_cli_without_environment_configuration(tmp_path):
    env = {**os.environ, "PYTHONPATH": str(DEVTOOLS)}
    python = os.path.abspath(sys.executable)
    run = subprocess.run(
        [
            python,
            "-m",
            "neqsim_cli",
            "solve-python",
            "--python",
            python,
            "--require",
            "json",
        ],
        cwd=tmp_path,
        env=env,
        capture_output=True,
        text=True,
    )
    assert run.returncode == 0, run.stderr
    assert json.loads(run.stdout) == {"status": "ready", "python": python}
    assert not list(tmp_path.iterdir())
