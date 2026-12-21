"""Health-check regressions for CLI installation before building the JAR."""

import ntpath
import os
import subprocess
import sysconfig
from types import SimpleNamespace

import neqsim_doctor as doctor
import java_locator
import pytest
from neqsim_doctor import check_uv

pytestmark = pytest.mark.ci


def test_portable_jdk_hint_uses_current_users_native_home_path():
    """Portable setup examples use an actual native path, not shell-specific syntax."""
    home = os.path.join(os.path.expanduser("~"), "jdk-21")

    hint = doctor._portable_jdk_hint()

    assert home in hint
    assert 'neqsim java --set-user-home "{}"'.format(home) in hint
    assert "$HOME" not in hint
    assert "<id>" not in hint


def test_windows_jdk_hint_mentions_standard_location_and_native_user_path(monkeypatch):
    """Windows users get their profile path and normal install locations."""
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    monkeypatch.setattr(doctor.os, "path", ntpath)
    monkeypatch.setenv("USERPROFILE", r"C:\Users\testuser")

    hint = doctor._portable_jdk_hint()

    assert "Program Files" in hint
    assert r"C:\Users\testuser\jdk-21" in hint
    assert r'neqsim java --set-user-home "C:\Users\testuser\jdk-21"' in hint
    assert "<id>" not in hint


@pytest.mark.parametrize("recovered", [True, False])
def test_java_startup_timeout_is_retried_once(monkeypatch, recovered):
    """A slow cold JVM launch gets one bounded retry; persistent timeouts still fail."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/jdk/bin/java")
    monkeypatch.setattr(doctor, "_java_home_is_valid", lambda: (False, ""))
    monkeypatch.setattr(doctor, "_java_missing_hint", lambda: "Check the JVM")
    monkeypatch.setattr(doctor, "_discovered_java_hint", lambda: None)
    monkeypatch.setattr(java_locator, "find_jdk_installs", lambda min_major=21: [])
    monkeypatch.delenv("JAVA_HOME", raising=False)
    calls = []

    def run_java(command, **kwargs):
        calls.append(kwargs["timeout"])
        if len(calls) == 1 or not recovered:
            raise subprocess.TimeoutExpired(command, kwargs["timeout"])
        return subprocess.CompletedProcess(command, 0, "", 'openjdk version "17.0.20"')

    monkeypatch.setattr(doctor.subprocess, "run", run_java)
    doctor.check_java()

    assert calls == [10, 30]
    installed = next(
        result for result in doctor._results if result["name"] == "Java installed"
    )
    assert installed["passed"] is recovered
    if recovered:
        assert any(
            result["name"] == "Java version >= 17" and result["passed"]
            for result in doctor._results
        )


def test_java_8_runtime_fails_supported_version_gate(monkeypatch):
    """Java 8 is no longer sufficient for NeqSim core."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/jdk/bin/java")
    monkeypatch.setattr(doctor, "_java_home_is_valid", lambda: (False, ""))
    monkeypatch.setattr(doctor, "_java_missing_hint", lambda: "Check the JVM")
    monkeypatch.setattr(doctor, "_discovered_java_hint", lambda: None)
    monkeypatch.setattr(java_locator, "find_jdk_installs", lambda min_major=21: [])
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, 0, "", 'openjdk version "1.8.0_392"'
        ),
    )

    doctor.check_java()

    result = next(
        result for result in doctor._results if result["name"] == "Java version >= 17"
    )
    assert not result["passed"]


def test_java_nonzero_exit_is_a_health_failure(monkeypatch):
    """A broken JVM executable must not be reported as a successful installation."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/jdk/bin/java")
    monkeypatch.setattr(doctor, "_java_home_is_valid", lambda: (False, ""))
    monkeypatch.setattr(doctor, "_java_missing_hint", lambda: "Check the JVM")
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, 1, "", "Could not create the JVM"
        ),
    )

    doctor.check_java()

    installed = next(
        result for result in doctor._results if result["name"] == "Java installed"
    )
    assert not installed["passed"]


def test_discovered_jdk_without_path_or_java_home_is_a_warning(monkeypatch, capsys):
    """A discovered JDK is not a hard Java failure just because the shell lacks config."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor, "TOOLKIT_MODE", True)
    monkeypatch.setattr(doctor.shutil, "which", lambda name: None)
    monkeypatch.setattr(doctor, "_java_home_is_valid", lambda: (False, ""))
    monkeypatch.setattr(
        doctor,
        "_discovered_java_hint",
        lambda: "Use `neqsim java --set-user-home` to configure the discovered JDK.",
    )
    monkeypatch.setattr(
        java_locator,
        "find_jdk_installs",
        lambda min_major=21: [SimpleNamespace(major=21, home="/jdk-21")],
    )
    monkeypatch.delenv("JAVA_HOME", raising=False)

    doctor.check_java()

    installed = next(
        result for result in doctor._results if result["name"] == "Java installed"
    )
    assert installed["passed"]
    assert installed["message"].startswith("WARN:")
    assert "[??] Java installed:" in capsys.readouterr().out


def test_java_21_runtime_without_standalone_jdk_does_not_pass_mcp_check(monkeypatch):
    """A Java 21 JRE on PATH is not enough to satisfy the MCP JDK requirement."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor, "TOOLKIT_MODE", True)
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/runtime/bin/java")
    monkeypatch.setattr(doctor, "_java_home_is_valid", lambda: (False, ""))
    monkeypatch.delenv("JAVA_HOME", raising=False)
    monkeypatch.setattr(
        java_locator,
        "find_jdk_installs",
        lambda min_major=21: [],
    )
    monkeypatch.setattr(doctor, "_discovered_java_hint", lambda: None)
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, 0, "", 'openjdk version "21.0.4"'
        ),
    )

    doctor.check_java()

    result = next(
        item
        for item in doctor._results
        if item["name"] == "Standalone JDK version >= 21 (MCP server)"
    )
    assert not result["passed"]


@pytest.fixture
def isolated_doctor(tmp_path, monkeypatch):
    """Keep the JAR check real while isolating unrelated host diagnostics."""
    monkeypatch.setattr(doctor, "PROJECT_ROOT", str(tmp_path))
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor, "check_plugin_snapshots", lambda: None)
    for name in (
        "check_java",
        "check_uv",
        "check_maven",
        "check_python_neqsim",
        "check_agent_files",
        "check_cross_tool_files",
        "check_devtools",
        "check_task_root",
        "check_report_template",
        "check_document_root",
        "check_git",
        "check_cli_on_path",
    ):
        monkeypatch.setattr(doctor, name, lambda: None)
    return tmp_path


@pytest.mark.parametrize("toolkit_mode", [False, True])
@pytest.mark.parametrize("available", [False, True])
def test_doctor_checks_uv_without_making_it_required(
    isolated_doctor, monkeypatch, capsys, toolkit_mode, available
):
    monkeypatch.setattr(doctor, "TOOLKIT_MODE", toolkit_mode)
    monkeypatch.setattr(doctor, "check_uv", check_uv)
    monkeypatch.setattr(
        doctor.shutil, "which", lambda name: "/tools/uv" if available else None
    )
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, 0, "uv 1.0\n", ""
        ),
    )
    monkeypatch.setattr(doctor, "check_packaged_jar", lambda: None)
    monkeypatch.setattr(doctor, "check_mcp_launcher", lambda *args: None)
    monkeypatch.setattr(doctor, "_active_mcp_host", lambda: None)

    assert doctor.main(["--skip-jar"]) == 0
    output = capsys.readouterr().out
    if available:
        assert "[OK] uv: uv 1.0 (/tools/uv)" in output
        assert "uv venv" in output
    else:
        assert "[??] uv: Not found on PATH (optional)" in output


@pytest.mark.parametrize("failure", ["exit", "timeout", "oserror"])
def test_unusable_uv_is_an_optional_warning(monkeypatch, capsys, failure):
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/tools/uv")

    def run(command, **kwargs):
        if failure == "timeout":
            raise subprocess.TimeoutExpired(command, kwargs["timeout"])
        if failure == "oserror":
            raise OSError("permission denied")
        return subprocess.CompletedProcess(command, 1, "", "broken executable")

    monkeypatch.setattr(doctor.subprocess, "run", run)
    doctor.check_uv()

    assert doctor._results[0]["passed"]
    assert "[??] uv:" in capsys.readouterr().out


@pytest.mark.parametrize("build_state", ["missing", "empty", "sources_only"])
def test_default_doctor_requires_a_runtime_jar(isolated_doctor, build_state):
    target = isolated_doctor / "target"
    if build_state != "missing":
        target.mkdir()
    if build_state == "sources_only":
        (target / "neqsim-3.20.0-sources.jar").touch()

    assert doctor.main([]) == 1
    assert any(
        result["name"] == "JAR built" and not result["passed"]
        for result in doctor._results
    )


def test_skip_jar_is_explicit_and_does_not_leave_stale_failures(
    isolated_doctor, capsys
):
    assert doctor.main([]) == 1
    assert doctor.main(["--skip-jar"]) == 0
    assert len(doctor._results) == 1
    assert "Not checked (--skip-jar)" in capsys.readouterr().out


def test_skip_jar_keeps_other_health_failures_blocking(isolated_doctor, monkeypatch):
    monkeypatch.setattr(
        doctor,
        "check_document_root",
        lambda: doctor._check("Document root", False, "Configured folder is missing"),
    )

    assert doctor.main(["--skip-jar"]) == 1
    assert any(
        result["name"] == "Document root" and not result["passed"]
        for result in doctor._results
    )


def test_saved_settings_report_the_expanded_settings_file_path(monkeypatch, tmp_path):
    """Doctor identifies the actual settings file behind saved destinations."""
    import new_task

    monkeypatch.setattr(doctor, "_results", [])
    settings_path = str(tmp_path / ".neqsim" / "task_defaults.json")
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: settings_path)
    monkeypatch.setattr(
        new_task,
        "read_task_defaults",
        lambda: {
            "task_root": str(tmp_path / "tasks"),
            "document_root": str(tmp_path / "docs"),
            "report_template": str(tmp_path / "template.docx"),
        },
    )
    monkeypatch.setattr(
        new_task, "resolve_report_template", lambda: str(tmp_path / "template.docx")
    )
    (tmp_path / "docs").mkdir()
    monkeypatch.delenv("NEQSIM_TASK_ROOT", raising=False)
    monkeypatch.delenv("NEQSIM_REPORT_TEMPLATE", raising=False)
    monkeypatch.delenv("NEQSIM_DOCUMENT_ROOT", raising=False)
    monkeypatch.delenv("NEQSIM_AGENTIC_AI_ROOT", raising=False)

    doctor.check_task_root()
    doctor.check_report_template()
    doctor.check_document_root()

    messages = {result["name"]: result["message"] for result in doctor._results}
    assert f"saved task root in {settings_path}" in messages["New tasks are created in"]
    assert f"saved in {settings_path}" in messages["Word reports are built from"]
    assert f"saved document root in {settings_path}" in messages["Documents are read from"]


def test_cli_not_on_path_is_reported_with_the_module_fallback(monkeypatch, capsys):
    """A working `python -m neqsim_cli` must not hide a broken `neqsim` command."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(doctor.shutil, "which", lambda name: None)

    doctor.check_cli_on_path()

    result = next(r for r in doctor._results if r["name"] == "'neqsim' command")
    assert not result["passed"]
    assert "-m neqsim_cli" in result["fix_hint"]
    assert "new terminal" in capsys.readouterr().out.lower()


def test_cli_on_path_passes_and_reports_the_resolved_location(monkeypatch):
    """The check must report where the command actually resolves from."""
    monkeypatch.setattr(doctor, "_results", [])
    resolved = os.path.join(sysconfig.get_path("scripts"), "neqsim")
    monkeypatch.setattr(doctor.shutil, "which", lambda name: resolved)

    doctor.check_cli_on_path()

    names = [r["name"] for r in doctor._results]
    assert names == ["'neqsim' command"]  # no interpreter-mismatch warning
    assert doctor._results[0]["passed"]
    assert doctor._results[0]["message"] == resolved


def test_cli_from_a_different_interpreter_is_flagged(monkeypatch, tmp_path):
    """A `neqsim` belonging to another install silently shadows this one."""
    monkeypatch.setattr(doctor, "_results", [])
    monkeypatch.setattr(
        doctor.shutil, "which", lambda name: str(tmp_path / "other" / "neqsim")
    )

    doctor.check_cli_on_path()

    assert any(r["name"] == "'neqsim' interpreter" for r in doctor._results)


def test_fix_cli_uses_configured_interpreter_in_powershell(monkeypatch, capsys):
    selected = os.path.abspath("/configured/Sam's Python/python")
    monkeypatch.setenv("NEQSIM_PYTHON", selected)
    monkeypatch.setattr(doctor.sys, "platform", "win32")
    calls = []

    def run(command, **kwargs):
        calls.append(command)
        return subprocess.CompletedProcess(
            command,
            0,
            '{"python": "C:\\\\Python\\\\Sam\'s python.exe", '
            '"cli": "C:\\\\site\\\\neqsim_cli.py"}',
            "",
        )

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--fix-cli"]) == 0
    assert calls[0][0] == selected
    output = capsys.readouterr().out
    assert "function global:neqsim { & 'C:\\Python\\Sam''s python.exe'" in output
    assert "alias" in output and "PATH" in output


def test_fix_cli_fails_when_configured_python_cannot_load_cli(monkeypatch, capsys):
    selected = os.path.abspath("/configured/python")
    monkeypatch.setenv("NEQSIM_PYTHON", selected)
    monkeypatch.setattr(
        doctor.subprocess,
        "run",
        lambda command, **kwargs: subprocess.CompletedProcess(
            command, 0, '{"python": "/configured/python", "cli": null}', ""
        ),
    )
    assert doctor.main(["--fix-cli"]) == 1
    assert "not installed" in capsys.readouterr().out


def test_fix_cli_fails_without_falling_back_if_configured_python_is_missing(
    monkeypatch, tmp_path, capsys
):
    monkeypatch.setenv("NEQSIM_PYTHON", str(tmp_path / "missing-python"))
    assert doctor.main(["--fix-cli"]) == 1
    assert "Cannot check the selected Python" in capsys.readouterr().out


@pytest.mark.skipif(os.name == "nt", reason="requires a POSIX shell")
@pytest.mark.parametrize("existing_alias", [False, True])
def test_fix_cli_printed_posix_function_runs_selected_python(
    monkeypatch, tmp_path, capsys, existing_alias
):
    import sys

    monkeypatch.delenv("NEQSIM_PYTHON", raising=False)
    monkeypatch.setattr(doctor.sys, "platform", "linux")
    (tmp_path / "neqsim_cli.py").write_text(
        "import sys; print(sys.executable); print(repr(sys.argv[1:]))\n"
    )
    monkeypatch.setenv("PYTHONPATH", str(tmp_path))
    assert doctor.main(["--fix-cli"]) == 0
    output = capsys.readouterr().out
    unalias = next(line for line in output.splitlines() if line.startswith("unalias "))
    function = next(line for line in output.splitlines() if line.startswith("neqsim()"))
    setup = "alias neqsim='echo OLD'\n" if existing_alias else ""
    result = subprocess.run(
        [
            "/bin/sh",
            "-c",
            setup + unalias + "\n" + function + "\nneqsim 'argument with spaces'",
        ],
        capture_output=True,
        text=True,
        check=True,
        cwd=tmp_path,
    )
    assert result.stdout.splitlines() == [sys.executable, "['argument with spaces']"]


def test_doctor_help_lists_available_options(capsys):
    with pytest.raises(SystemExit) as exc:
        doctor.main(["--help"])
    assert exc.value.code == 0
    output = capsys.readouterr().out
    assert output.startswith("usage: neqsim doctor ")
    for option in (
        "--verbose",
        "--update",
        "--update-neqsim",
        "--fix-cli",
        "--plugin-root",
        "--skip-jar",
        "--fix",
        "--repair-python",
        "--repair-base",
        "--host",
        "--mcp-config",
    ):
        assert option in output
    assert "without applying fixes" in " ".join(output.split())


@pytest.mark.parametrize("argument", ["--not-an-option", "--update-neq", "invalid"])
def test_doctor_cli_rejects_invalid_arguments(tmp_path, argument):
    import sys

    env = {**os.environ, "PYTHONPATH": os.path.dirname(doctor.__file__)}
    result = subprocess.run(
        [sys.executable, "-m", "neqsim_cli", "doctor", argument],
        cwd=tmp_path,
        env=env,
        capture_output=True,
        text=True,
        timeout=30,
    )
    assert result.returncode == 2
    assert "unrecognized arguments" in result.stderr
    assert "NeqSim Doctor - Environment Diagnostic" not in result.stdout


def test_verbose_doctor_reports_settings_and_allowlisted_environment(
    isolated_doctor, monkeypatch, capsys, tmp_path
):
    """Verbose output helps setup diagnosis without exposing the full environment."""
    import new_task

    settings_path = str(tmp_path / ".neqsim" / "task_defaults.json")
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: settings_path)
    monkeypatch.setattr(
        new_task,
        "read_task_defaults",
        lambda: {
            "base_folder": str(tmp_path / "base"),
            "task_root": str(tmp_path / "tasks"),
            "document_root": str(tmp_path / "docs"),
            "report_template": None,
            "project_root": "not a user setup setting",
        },
    )
    monkeypatch.setattr(
        doctor,
        "entry_points",
        lambda **kwargs: [SimpleNamespace(name="enterprise")],
    )
    monkeypatch.setattr(doctor.sys, "executable", str(tmp_path / "python"))
    monkeypatch.setenv("NEQSIM_PYTHON", str(tmp_path / "python"))
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(tmp_path / "tasks"))
    monkeypatch.setenv("NEQSIM_API_TOKEN", "do-not-print")
    monkeypatch.setenv("NEQSIM_SMTP_PASSWORD", "also-do-not-print")

    assert doctor.main(["--verbose", "--skip-jar"]) == 0

    output = capsys.readouterr().out
    assert "Diagnostic details (--verbose)" in output
    assert f"Python executable: {str(tmp_path / 'python')!r}" in output
    assert f"Settings file: {settings_path!r} (not created)" in output
    assert f"saved base_folder: {str(tmp_path / 'base')!r}" in output
    assert f"saved task_root: {str(tmp_path / 'tasks')!r}" in output
    assert "saved report_template: (unset)" in output
    assert "Installed setup profiles: enterprise" in output
    assert f"NEQSIM_TASK_ROOT={str(tmp_path / 'tasks')!r}" in output
    assert "NEQSIM_API_TOKEN" not in output
    assert "NEQSIM_SMTP_PASSWORD" not in output
    assert "do-not-print" not in output
    assert "also-do-not-print" not in output
    assert "project_root" not in output


@pytest.mark.ci
def test_plugin_snapshot_check_compares_installed_versions_with_marketplace(
    monkeypatch, tmp_path, capsys
):
    """Installed plugin manifests are compared without changing the snapshots."""
    import base64
    import json

    import discovery_registry

    plugin_root = tmp_path / "home" / ".vscode" / "agent-plugins"
    cli_root = tmp_path / "home" / ".copilot" / "installed-plugins"
    monkeypatch.delenv("NEQSIM_AGENT_PLUGINS_HOME", raising=False)
    monkeypatch.setattr(
        discovery_registry, "plugin_bases", lambda: [plugin_root, cli_root]
    )
    manifests = {
        "neqsim": "1.2.0",
        "neqsim-community": "1.5.1",
        "neqsim-enterprise": "1.13.4",
    }
    for name, version in manifests.items():
        plugin_dir = (
            plugin_root
            / "github.com"
            / "equinor"
            / "neqsim-copilot-plugin"
            / name
        )
        plugin_dir.mkdir(parents=True)
        (plugin_dir / "plugin.json").write_text(
            json.dumps({"name": name, "version": version}), encoding="utf-8"
        )
    cli_dir = cli_root / "neqsim-copilot-plugin" / "neqsim"
    cli_dir.mkdir(parents=True)
    (cli_dir / "plugin.json").write_text(
        json.dumps({"name": "neqsim", "version": "1.2.1"}), encoding="utf-8"
    )

    marketplace = {
        "plugins": [
            {"name": "neqsim", "version": "1.2.1"},
            {"name": "neqsim-community", "version": "1.5.1"},
        ]
    }
    calls = []

    def run_gh(command, **kwargs):
        calls.append((command, kwargs))
        encoded = base64.b64encode(json.dumps(marketplace).encode("utf-8")).decode(
            "ascii"
        )
        return subprocess.CompletedProcess(
            command,
            0,
            encoded[:20] + "\n" + encoded[20:],
            "",
        )

    monkeypatch.setattr(doctor.subprocess, "run", run_gh)
    doctor.check_plugin_snapshots()

    output = capsys.readouterr().out
    assert output.count("  neqsim (Marketplace: 1.2.1)") == 1
    assert (
        "Copilot CLI plugin snapshot: 1.2.1 - up-to-date\n"
        f"      {cli_dir / 'plugin.json'}"
    ) in output
    assert "VS Code marketplace plugin snapshot: 1.2.0 - update available" in output
    assert output.index("  neqsim (Marketplace:") < output.index(
        "  neqsim-community (Marketplace:"
    ) < output.index("  neqsim-enterprise (Marketplace:")
    assert "neqsim-community (Marketplace: 1.5.1)" in output
    assert "VS Code marketplace plugin snapshot: 1.5.1 - up-to-date" in output
    assert "neqsim-enterprise (Marketplace: unavailable)" in output
    assert "comparison unavailable (plugin is not listed in Marketplace)" in output
    assert len(calls) == 1
    assert calls[0][0] == [
        "gh",
        "api",
        doctor.MARKETPLACE_API_ENDPOINT,
        "--jq",
        ".content",
    ]
    assert calls[0][1]["timeout"] == 10
    assert calls[0][1]["env"]["GH_PROMPT_DISABLED"] == "1"


@pytest.mark.ci
def test_plugin_snapshot_check_reports_unavailable_when_marketplace_is_offline(
    monkeypatch, tmp_path, capsys
):
    """An offline Marketplace lookup is explicit and does not imply currency."""
    import json

    plugin_root = tmp_path / "plugins"
    plugin_dir = plugin_root / "neqsim"
    plugin_dir.mkdir(parents=True)
    (plugin_dir / "plugin.json").write_text(
        json.dumps({"name": "neqsim", "version": "1.2.0"}), encoding="utf-8"
    )
    monkeypatch.setenv("NEQSIM_AGENT_PLUGINS_HOME", str(plugin_root))

    def fail_offline(command, **_kwargs):
        assert command[0] == "gh"
        return subprocess.CompletedProcess(command, 1, "", "could not resolve host")

    monkeypatch.setattr(doctor.subprocess, "run", fail_offline)
    doctor.check_plugin_snapshots()

    output = capsys.readouterr().out
    assert "Marketplace comparison unavailable: could not resolve host" in output
    assert "neqsim (Marketplace: unavailable)" in output
    assert (
        "custom plugin root (NEQSIM_AGENT_PLUGINS_HOME): "
        "1.2.0 - comparison unavailable"
    ) in output
    assert "could not resolve host" in output
    assert "up-to-date" not in output


@pytest.mark.ci
@pytest.mark.parametrize(
    ("installed", "marketplace", "expected"),
    [
        ("2.0.0", "1.0.0", "installed version is newer than Marketplace"),
        ("1.0.0-beta", "1.0.0", "comparison unavailable (unsupported version format)"),
        ("", "1.0.0", "comparison unavailable (installed manifest has no version)"),
        ("1.0.0", "", "comparison unavailable (Marketplace manifest has no version)"),
    ],
)
def test_plugin_snapshot_check_preserves_comparison_statuses(
    monkeypatch, capsys, installed, marketplace, expected
):
    """Unusual versions remain distinguishable in the grouped output."""
    monkeypatch.setattr(
        doctor,
        "_plugin_snapshot_manifests",
        lambda: [
            {
                "name": "neqsim",
                "version": installed,
                "install_type": "test installation",
                "manifest": "/test/plugin.json",
            }
        ],
    )
    monkeypatch.setattr(
        doctor, "_marketplace_plugin_versions", lambda: ({"neqsim": marketplace}, None)
    )

    doctor.check_plugin_snapshots()

    assert expected in capsys.readouterr().out


def test_normal_doctor_does_not_print_verbose_details(isolated_doctor, capsys):
    assert doctor.main(["--skip-jar"]) == 0
    assert "Diagnostic details (--verbose)" not in capsys.readouterr().out


@pytest.mark.parametrize("on_path", [True, False])
@pytest.mark.parametrize("windows", [True, False])
def test_module_hint_uses_selected_interpreter(monkeypatch, tmp_path, windows, on_path):
    import shlex

    executable = str(tmp_path / "Sam's Python" / "python3.14.exe")
    expected = "& '" + executable.replace("'", "''") + "'" if windows else shlex.quote(executable)
    monkeypatch.setattr(doctor.sys, "executable", executable)
    monkeypatch.setattr(doctor.sysconfig, "get_path", lambda key: "/selected/scripts")
    monkeypatch.setattr(doctor.sys, "platform", "win32" if windows else "linux")
    monkeypatch.setattr(doctor.shutil, "which", lambda name: "/other/neqsim" if on_path else None)
    monkeypatch.setattr(doctor, "_results", [])
    doctor.check_cli_on_path()
    assert expected + " -m neqsim_cli" in doctor._results[-1]["fix_hint"]



def test_printed_command_runs_selected_virtualenv(monkeypatch, tmp_path):
    import re
    import sys
    import venv
    from pathlib import Path

    virtualenv = tmp_path / "Sam's Python"
    venv.EnvBuilder(with_pip=False).create(virtualenv)
    windows = sys.platform == "win32"
    executable = virtualenv / ("Scripts/python.exe" if windows else "bin/python")
    monkeypatch.setattr(doctor.sys, "executable", str(executable))
    monkeypatch.setattr(doctor.shutil, "which", lambda name: None)
    monkeypatch.setattr(doctor, "_results", [])
    doctor.check_cli_on_path()
    command = re.search(r"`([^`]+ -m neqsim_cli)`", doctor._results[-1]["fix_hint"]).group(1)
    (tmp_path / "neqsim_cli.py").write_text("import sys; print(sys.executable)")
    shell = ["powershell.exe", "-NoProfile", "-Command"] if windows else ["/bin/sh", "-c"]
    output = subprocess.check_output([*shell, command], cwd=tmp_path, text=True)
    assert Path(output.strip()) == executable


@pytest.mark.parametrize(
    ("jar", "passed", "warned"),
    [
        ("neqsim-3.30.0.jar", True, False),
        ("neqsim-3.31.0.jar", True, False),
        ("neqsim-3.29.4.jar", False, False),
        ("neqsim-2.31.0.jar", False, False),
    ],
)
def test_outdated_neqsim_jar_fails_against_latest_release(
    monkeypatch, tmp_path, jar, passed, warned
):
    """A JAR a minor version behind the recorded latest release must be reported."""
    cache = tmp_path / ".neqsim" / "mcp-server"
    cache.mkdir(parents=True)
    (cache / "latest-release.txt").write_text("3.30.0 1796676826687", encoding="utf-8")
    monkeypatch.setattr(doctor.os.path, "expanduser", lambda path: str(tmp_path))
    monkeypatch.delenv("PLUGIN_DATA", raising=False)
    monkeypatch.setattr(doctor, "_results", [])

    doctor._check_jar_is_current(jar, "pip install -U neqsim")

    result = doctor._results[-1]
    assert result["name"] == "NeqSim JAR up to date"
    assert result["passed"] is passed
    assert result["message"].startswith("WARN:") is warned
    if not passed:
        assert "older than NeqSim 3.30.0" in result["message"]
        assert result["fix_hint"] == "pip install -U neqsim"


def test_patch_behind_is_a_warning_and_mcp_jar_counts_as_release(
    monkeypatch, tmp_path
):
    """A patch-only gap warns; a cached MCP server jar supplies the reference."""
    cache = tmp_path / ".neqsim" / "mcp-server"
    cache.mkdir(parents=True)
    (cache / "neqsim-mcp-server-3.30.2-runner.jar").touch()
    monkeypatch.setattr(doctor.os.path, "expanduser", lambda path: str(tmp_path))
    monkeypatch.delenv("PLUGIN_DATA", raising=False)
    monkeypatch.setattr(doctor, "_results", [])

    doctor._check_jar_is_current("neqsim-3.30.0.jar", "upgrade")

    result = doctor._results[-1]
    assert result["passed"] is True
    assert result["message"].startswith("WARN:")
    assert "3.30.2 (MCP server jar)" in result["message"]


def test_jar_currency_is_skipped_without_a_known_release(monkeypatch, tmp_path):
    """Offline machines with no recorded release get no false alarm."""
    monkeypatch.setattr(doctor.os.path, "expanduser", lambda path: str(tmp_path))
    monkeypatch.delenv("PLUGIN_DATA", raising=False)
    monkeypatch.setattr(doctor, "_results", [])

    doctor._check_jar_is_current("neqsim-3.18.0.jar", "upgrade")

    assert doctor._results == []


def test_runtime_lib_jar_is_checked_for_currency(monkeypatch, tmp_path):
    """The pip package's lib/ JAR is compared with the latest release in workspace mode."""
    package = tmp_path / "site" / "neqsim"
    (package / "lib").mkdir(parents=True)
    (package / "lib" / "neqsim-3.18.0.jar").touch()
    cache = tmp_path / ".neqsim" / "mcp-server"
    cache.mkdir(parents=True)
    (cache / "latest-release.txt").write_text("3.30.0 1", encoding="utf-8")
    monkeypatch.setattr(doctor.os.path, "expanduser", lambda path: str(tmp_path))
    monkeypatch.delenv("PLUGIN_DATA", raising=False)
    monkeypatch.delenv("NEQSIM_JAR", raising=False)
    monkeypatch.setattr(doctor, "_results", [])

    doctor._check_duplicate_runtime_jars(str(package / "__init__.py"))

    stale = next(r for r in doctor._results if r["name"] == "NeqSim JAR up to date")
    assert not stale["passed"]
    assert "neqsim-3.18.0.jar is older than NeqSim 3.30.0" in stale["message"]
    assert "-m neqsim_cli doctor --update-neqsim" in stale["fix_hint"]


def test_update_neqsim_uses_current_interpreter_and_verifies_jar(monkeypatch, capsys):
    """The explicit update targets the caller, not whichever CLI is on PATH."""
    commands = []
    monkeypatch.setattr(doctor.sys, "executable", "/selected/python")
    monkeypatch.delenv("NEQSIM_JAR", raising=False)
    monkeypatch.setattr(
        doctor, "_latest_known_neqsim_version", lambda: ("3.32.0", "cache")
    )

    def run(command, **kwargs):
        commands.append(command)
        if "-c" in command:
            return subprocess.CompletedProcess(
                command, 0, '["/site/neqsim/lib/neqsim-3.32.0.jar"]', ""
            )
        return subprocess.CompletedProcess(command, 0)

    monkeypatch.setattr(doctor.subprocess, "run", run)

    assert doctor.main(["--update-neqsim"]) == 0
    assert commands[0] == [
        "/selected/python",
        "-m",
        "pip",
        "install",
        "--upgrade",
        "neqsim",
    ]
    assert commands[1][:2] == ["/selected/python", "-c"]
    assert "Verified packaged NeqSim JAR" in capsys.readouterr().out


def test_update_neqsim_probes_package_in_fresh_interpreter(
    monkeypatch, tmp_path, capsys
):
    package = tmp_path / "neqsim"
    (package / "lib").mkdir(parents=True)
    (package / "__init__.py").write_text("raise RuntimeError('must not import')\n")
    dist = tmp_path / "neqsim-3.32.0.dist-info"
    dist.mkdir()
    (dist / "METADATA").write_text("Name: neqsim\nVersion: 3.32.0\n")
    jar = package / "lib" / "neqsim-3.32.0.jar"
    jar.touch()
    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("PYTHONPATH", str(tmp_path))
    monkeypatch.delenv("NEQSIM_JAR", raising=False)
    monkeypatch.setattr(
        doctor, "_latest_known_neqsim_version", lambda: ("3.32.0", "cache")
    )
    real_run = subprocess.run

    def run(command, **kwargs):
        if "-m" in command:
            return subprocess.CompletedProcess(command, 0)
        return real_run(command, **kwargs)

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--update-neqsim"]) == 0
    assert jar.name in capsys.readouterr().out


@pytest.mark.parametrize(
    ("probe_output", "latest", "message"),
    [
        ("[]", ("3.32.0", "cache"), "Expected one packaged"),
        (
            '["/site/neqsim/lib/neqsim-3.30.0.jar"]',
            ("3.32.0", "cache"),
            "remains older",
        ),
        (
            '["/site/neqsim/lib/neqsim-3.30.0.jar", '
            '"/site/neqsim/lib/neqsim-3.32.0.jar"]',
            ("3.32.0", "cache"),
            "Expected one packaged",
        ),
        ("not JSON", None, "Could not verify"),
    ],
)
def test_update_neqsim_rejects_unverified_install(
    monkeypatch, capsys, probe_output, latest, message
):
    monkeypatch.setattr(doctor, "_latest_known_neqsim_version", lambda: latest)

    def run(command, **kwargs):
        return subprocess.CompletedProcess(
            command, 0, probe_output if "-c" in command else ""
        )

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--update-neqsim"]) == 1
    assert message in capsys.readouterr().out


def test_update_neqsim_reports_pip_failure_without_probing(monkeypatch, capsys):
    calls = []

    def run(command, **kwargs):
        calls.append(command)
        return subprocess.CompletedProcess(command, 7)

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--update-neqsim"]) == 1
    assert len(calls) == 1
    assert "pip exit 7" in capsys.readouterr().out


def test_update_neqsim_warns_about_jar_override(monkeypatch, capsys):
    monkeypatch.setenv("NEQSIM_JAR", "/external/neqsim.jar")
    monkeypatch.setattr(doctor, "_latest_known_neqsim_version", lambda: None)

    def run(command, **kwargs):
        return subprocess.CompletedProcess(
            command,
            0,
            '["/site/neqsim/lib/neqsim-3.32.0.jar"]' if "-c" in command else "",
        )

    monkeypatch.setattr(doctor.subprocess, "run", run)
    assert doctor.main(["--update-neqsim"]) == 0
    output = capsys.readouterr().out
    assert "will not update or replace that override" in output
    assert "currency could not be verified" in output


def test_update_neqsim_cannot_be_combined_with_python_repair():
    with pytest.raises(SystemExit) as exc:
        doctor.main(["--update-neqsim", "--repair-python"])
    assert exc.value.code == 2
