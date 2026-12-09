"""
neqsim_doctor.py - Diagnostic tool for NeqSim development environment.

Checks that your environment is correctly set up for NeqSim development and
agentic workflows. Reports issues with actionable fix suggestions.

Usage:
    neqsim doctor          # run all checks
    neqsim doctor --fix    # attempt auto-fixes where possible
    neqsim doctor --update # refresh the installed toolkit from the NeqSim plugin
    neqsim doctor --skip-jar  # check a CLI installation before the Java build
    neqsim doctor --verbose  # include setup details and toolkit synchronization status

Inspired by OpenClaw's `openclaw doctor` pattern.
"""

import argparse
import glob
import hashlib
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import sysconfig
import time
import tomllib
from datetime import datetime
from importlib import metadata as importlib_metadata
from importlib.metadata import entry_points
from pathlib import Path, PurePosixPath

try:
    import quiet_subprocess

    quiet_subprocess.install()
except ImportError:
    pass


SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PROJECT_ROOT = os.path.dirname(SCRIPT_DIR)
# Toolkit mode: installed via pip / the agent plugin, no source checkout beside us.
TOOLKIT_MODE = not os.path.isfile(os.path.join(PROJECT_ROOT, "pom.xml"))
MCP_MIN_JAVA = 21
MARKETPLACE_API_ENDPOINT = (
    "repos/equinor/neqsim-copilot-plugin/contents/marketplace.json"
)

# ── Result tracking ──────────────────────────────────────
_results = []
_VERBOSE_ENVIRONMENT_VARIABLES = (
    "NEQSIM_PYTHON",
    "NEQSIM_AGENTIC_AI_ROOT",
    "NEQSIM_TASK_ROOT",
    "NEQSIM_DOCUMENT_ROOT",
    "NEQSIM_REPORT_TEMPLATE",
    "NEQSIM_PROJECT_ROOT",
    "NEQSIM_NO_VSCODE",
    "NEQSIM_NO_EXPLORER",
    "NEQSIM_JAR",
    "NEQSIM_MCP_JAVA",
    "NEQSIM_VSCODE_FLAVOR",
    "NEQSIM_VSCODE_SKILLS_DIR",
    "NEQSIM_VSCODE_AGENTS_DIR",
    "NEQSIM_SKILL_NO_PIP",
    "NEQSIM_SKILLS_HOME",
    "NEQSIM_AGENTS_HOME",
    "NEQSIM_AGENT_PLUGINS_HOME",
    "JAVA_HOME",
    "VIRTUAL_ENV",
    "PLUGIN_DATA",
    "PLUGIN_ROOT",
    "APPDATA",
    "XDG_CONFIG_HOME",
)


def _check(name, passed, message, fix_hint=None):
    """Record a check result."""
    _results.append(
        {
            "name": name,
            "passed": passed,
            "message": message,
            "fix_hint": fix_hint,
        }
    )
    icon = "OK" if passed else "!!"
    print(f"  [{icon}] {name}: {message}")
    if not passed and fix_hint:
        print(f"       Fix: {fix_hint}")


def _warn(name, message, fix_hint=None):
    """Record a warning (not a failure)."""
    _results.append(
        {
            "name": name,
            "passed": True,
            "message": "WARN: " + message,
            "fix_hint": fix_hint,
        }
    )
    print(f"  [??] {name}: {message}")
    if fix_hint:
        print(f"       Hint: {fix_hint}")


def _verbose_value(value):
    """Return a single-line representation of a setup value."""
    if value is None or value == "":
        return "(unset)"
    return repr(value)


def _plugin_snapshot_manifests():
    """Find installed NeqSim plugin manifests and their installation roots."""
    import discovery_registry

    override = os.environ.get("NEQSIM_AGENT_PLUGINS_HOME")
    manifests = []
    seen = set()
    for base in discovery_registry.plugin_bases():
        if override and os.path.normcase(os.path.abspath(str(base))) == os.path.normcase(
            os.path.abspath(override)
        ):
            install_type = "custom plugin root (NEQSIM_AGENT_PLUGINS_HOME)"
        elif str(base).endswith(os.path.join(".copilot", "installed-plugins")):
            install_type = "Copilot CLI plugin snapshot"
        elif str(base).endswith(os.path.join(".vscode", "agent-plugins")):
            install_type = "VS Code marketplace plugin snapshot"
        elif str(base).endswith(os.path.join("Code", "agentPlugins")):
            install_type = "VS Code user-data plugin snapshot"
        else:
            install_type = "plugin snapshot"

        for depth in range(1, 5):
            pattern = "/".join(["*"] * depth + ["plugin.json"])
            for manifest in sorted(base.glob(pattern)):
                manifest = Path(manifest)
                normalized = os.path.normcase(os.path.abspath(str(manifest)))
                if normalized in seen or not manifest.is_file():
                    continue
                seen.add(normalized)
                try:
                    with manifest.open(encoding="utf-8") as handle:
                        data = json.load(handle)
                except (OSError, ValueError, UnicodeDecodeError):
                    data = {}
                if not isinstance(data, dict):
                    data = {}
                name = str(data.get("name") or manifest.parent.name)
                if name in ("neqsim", "neqsim-community", "neqsim-enterprise"):
                    manifests.append(
                        {
                            "name": name,
                            "version": str(data.get("version") or ""),
                            "manifest": manifest,
                            "install_type": install_type,
                        }
                    )
    return manifests


def _toolkit_source(plugin_root):
    """Return the version and installable file map for a plugin's bundled toolkit."""
    toolkit = Path(plugin_root) / "toolkit"
    pyproject = toolkit / "pyproject.toml"
    try:
        config = tomllib.loads(pyproject.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, tomllib.TOMLDecodeError) as error:
        return None, None, f"cannot read bundled toolkit metadata: {error}"

    project = config.get("project")
    tool = config.get("tool", {})
    setuptools = tool.get("setuptools", {}) if isinstance(tool, dict) else {}
    if not isinstance(setuptools, dict):
        return None, None, "bundled toolkit has invalid setuptools configuration"
    if not isinstance(project, dict) or project.get("name") != "neqsim-dev-setup":
        return None, None, "bundle is not a neqsim-dev-setup project"
    version = project.get("version")
    if not isinstance(version, str) or not version:
        return None, None, "bundled toolkit has no fixed project version"

    files = {}
    modules = setuptools.get("py-modules", [])
    packages = setuptools.get("packages", [])
    if not isinstance(modules, list) or not all(
        isinstance(module, str) and module.isidentifier() for module in modules
    ):
        return None, None, "bundled toolkit has an invalid setuptools py-modules list"
    if not isinstance(packages, list) or not all(
        isinstance(package, str)
        and all(part.isidentifier() for part in package.split("."))
        for package in packages
    ):
        return None, None, "bundled toolkit has an invalid setuptools packages list"

    for module in modules:
        path = toolkit / (module + ".py")
        if not path.is_file():
            return None, None, f"bundled toolkit module is missing: {path}"
        files[path.relative_to(toolkit).as_posix()] = path

    for package in packages:
        package_root = toolkit.joinpath(*package.split("."))
        if not package_root.is_dir():
            return None, None, f"bundled toolkit package is missing: {package_root}"
        for path in sorted(package_root.rglob("*")):
            relative = path.relative_to(toolkit)
            if (
                path.is_file()
                and "__pycache__" not in relative.parts
                and path.suffix != ".pyc"
            ):
                files[relative.as_posix()] = path

    return version, files, None


def _installed_toolkit():
    """Return the installed toolkit version and files from its distribution record."""
    try:
        distribution = importlib_metadata.distribution("neqsim-dev-setup")
    except importlib_metadata.PackageNotFoundError:
        return None, None, "neqsim-dev-setup is not installed for this interpreter"
    except (OSError, ValueError) as error:
        return None, None, f"cannot inspect installed toolkit metadata: {error}"

    recorded_files = distribution.files
    if not recorded_files:
        return distribution.version, None, "installed toolkit has no file manifest"

    files = {}
    for record in recorded_files:
        relative = PurePosixPath(str(record).replace("\\", "/"))
        if (
            relative.is_absolute()
            or ".." in relative.parts
            or any(part.endswith((".dist-info", ".data")) for part in relative.parts)
        ):
            continue
        path = Path(distribution.locate_file(record))
        if path.is_file():
            files[relative.as_posix()] = path
        else:
            return (
                distribution.version,
                None,
                f"installed toolkit file is missing: {path}",
            )
    return distribution.version, files, None


def _file_fingerprint(files):
    """Hash a sorted map of relative file names and file contents."""
    digest = hashlib.sha256()
    for relative, path in sorted(files.items()):
        digest.update(relative.encode("utf-8"))
        digest.update(b"\0")
        try:
            with path.open("rb") as handle:
                for chunk in iter(lambda: handle.read(65536), b""):
                    digest.update(chunk)
        except OSError as error:
            return None, f"cannot read toolkit file {path}: {error}"
        digest.update(b"\0")
    return digest.hexdigest(), None


def _toolkit_comparison(plugin_root):
    """Compare one plugin's toolkit bundle with the active Python installation."""
    source_version, source_files, error = _toolkit_source(plugin_root)
    if error:
        return {"error": error}
    source_hash, error = _file_fingerprint(source_files)
    if error:
        return {"error": error, "source_version": source_version}

    installed_version, installed_files, error = _installed_toolkit()
    if error:
        return {
            "source_version": source_version,
            "source_hash": source_hash,
            "installed_version": installed_version,
            "installed_error": error,
            "in_sync": False,
        }
    installed_hash, error = _file_fingerprint(installed_files)
    if error:
        return {
            "source_version": source_version,
            "source_hash": source_hash,
            "installed_version": installed_version,
            "installed_error": error,
            "in_sync": False,
        }
    return {
        "source_version": source_version,
        "installed_version": installed_version,
        "source_hash": source_hash,
        "installed_hash": installed_hash,
        "in_sync": source_version == installed_version
        and source_hash == installed_hash,
    }


def _plugin_toolkit_root(plugin_root):
    """Validate a NeqSim plugin root and return it, or a diagnostic error."""
    root = Path(plugin_root).expanduser().resolve()
    try:
        manifest = json.loads((root / "plugin.json").read_text(encoding="utf-8"))
    except (OSError, ValueError, UnicodeDecodeError) as error:
        return None, f"cannot read plugin manifest at {root}: {error}"
    if not isinstance(manifest, dict) or manifest.get("name") != "neqsim":
        return None, f"{root} is not the NeqSim core plugin"
    toolkit = root / "toolkit"
    if not (toolkit / "pyproject.toml").is_file():
        return None, f"NeqSim plugin at {root} has no bundled toolkit"
    return root, None


def _resolve_plugin_toolkit(plugin_root=None):
    """Resolve an explicit, active, or uniquely installed NeqSim plugin bundle."""
    if plugin_root:
        return _plugin_toolkit_root(plugin_root)

    active_root = os.environ.get("PLUGIN_ROOT")
    if active_root:
        return _plugin_toolkit_root(active_root)

    candidates = []
    for plugin in _plugin_snapshot_manifests():
        if plugin["name"] != "neqsim":
            continue
        root, error = _plugin_toolkit_root(Path(plugin["manifest"]).parent)
        if not error and root not in candidates:
            candidates.append(root)
    if not candidates:
        return None, (
            "no NeqSim plugin bundle with a toolkit was found; pass "
            "--plugin-root PATH to select its root"
        )
    if len(candidates) > 1:
        locations = ", ".join(str(path) for path in candidates)
        return None, (
            "multiple NeqSim plugin bundles are installed; select the intended "
            f"snapshot with --plugin-root PATH: {locations}"
        )
    return candidates[0], None


def _toolkit_dependency_issues():
    """Return unmet requirements reported specifically for the toolkit."""
    command = [sys.executable, "-m", "pip", "check"]
    try:
        result = subprocess.run(command, capture_output=True, text=True, timeout=30)
    except subprocess.TimeoutExpired:
        return [f"pip check timed out for {sys.executable}"]
    except OSError as error:
        return [f"could not check toolkit dependencies with {sys.executable}: {error}"]
    if result.returncode == 0:
        return []
    output = (result.stdout or "") + "\n" + (result.stderr or "")
    return [
        line.strip()
        for line in output.splitlines()
        if line.strip().lower().startswith("neqsim-dev-setup ")
    ]


def update_plugin_toolkit(plugin_root=None):
    """Refresh the current Python's toolkit from one selected plugin bundle."""
    root, error = _resolve_plugin_toolkit(plugin_root)
    if error:
        _check(
            "Plugin toolkit synchronization",
            False,
            error,
            fix_hint="Run `neqsim doctor --update --plugin-root PATH` with the intended plugin root.",
        )
        return

    comparison = _toolkit_comparison(root)
    if "error" in comparison:
        _check(
            "Plugin toolkit synchronization",
            False,
            comparison["error"],
            fix_hint="Check the plugin bundle and the active Python installation, then retry.",
        )
        return
    if comparison["in_sync"]:
        dependency_issues = _toolkit_dependency_issues()
        if dependency_issues:
            _check(
                "Plugin toolkit synchronization",
                False,
                "toolkit contents are synchronized, but dependencies are not: "
                + "; ".join(dependency_issues),
                fix_hint=(
                    f"Install or repair the listed requirements with `{sys.executable} "
                    "-m pip install <requirement>`; toolkit refresh does not change dependencies."
                ),
            )
            return
        _check(
            "Plugin toolkit synchronization",
            True,
            "already synchronized for {} (fingerprint {})".format(
                sys.executable, comparison["source_hash"][:12]
            ),
        )
        return

    toolkit = root / "toolkit"
    command = [
        sys.executable,
        "-m",
        "pip",
        "install",
        "--no-deps",
        "--force-reinstall",
        str(toolkit),
    ]
    try:
        result = subprocess.run(
            command,
            capture_output=True,
            text=True,
            timeout=300,
        )
    except subprocess.TimeoutExpired:
        _check(
            "Plugin toolkit synchronization",
            False,
            f"pip install timed out for {sys.executable}",
            fix_hint=f"Retry with `{sys.executable} -m pip install --no-deps --force-reinstall {toolkit}`.",
        )
        return
    except OSError as error:
        _check(
            "Plugin toolkit synchronization",
            False,
            f"could not run pip with {sys.executable}: {error}",
            fix_hint=f"Verify pip is available for {sys.executable}, then retry `neqsim doctor --update`.",
        )
        return

    if result.returncode:
        detail = (result.stderr or result.stdout).strip()
        if not detail:
            detail = f"pip exited with status {result.returncode}"
        _check(
            "Plugin toolkit synchronization",
            False,
            f"pip could not install the bundled toolkit: {detail}",
            fix_hint=f"Resolve the pip error for {sys.executable}, then retry `neqsim doctor --update`.",
        )
        return

    updated = _toolkit_comparison(root)
    if (
        "error" in updated
        or updated.get("installed_error")
        or not updated.get("in_sync")
    ):
        detail = updated.get("error") or updated.get("installed_error") or (
            "installed toolkit fingerprint still differs from the selected bundle"
        )
        _check(
            "Plugin toolkit synchronization",
            False,
            f"pip completed but toolkit verification failed: {detail}",
            fix_hint=f"Inspect pip output and the installation for {sys.executable}, then retry.",
        )
        return

    dependency_issues = _toolkit_dependency_issues()
    if dependency_issues:
        _check(
            "Plugin toolkit synchronization",
            False,
            "toolkit refreshed and verified, but dependencies are not satisfied: "
            + "; ".join(dependency_issues),
            fix_hint=(
                f"Install or repair the listed requirements with `{sys.executable} "
                "-m pip install <requirement>`; toolkit refresh does not change dependencies."
            ),
        )
        return

    _check(
        "Plugin toolkit synchronization",
        True,
        "refreshed from plugin v{} (toolkit {}) for {} (fingerprint {})".format(
            json.loads((root / "plugin.json").read_text(encoding="utf-8")).get(
                "version", "unknown"
            ),
            updated["source_version"],
            sys.executable,
            updated["source_hash"][:12],
        ),
    )


def _marketplace_plugin_versions():
    """Return Marketplace plugin versions, or a diagnostic-safe error string."""
    import base64
    import json

    try:
        result = subprocess.run(
            ["gh", "api", MARKETPLACE_API_ENDPOINT, "--jq", ".content"],
            capture_output=True,
            text=True,
            timeout=10,
            env={**os.environ, "GH_PROMPT_DISABLED": "1"},
        )
    except FileNotFoundError:
        return None, "GitHub CLI (gh) is not installed"
    except subprocess.TimeoutExpired:
        return None, "GitHub CLI Marketplace lookup timed out after 10 seconds"
    except OSError as error:
        return None, str(error) or error.__class__.__name__
    if result.returncode != 0:
        detail = result.stderr.strip().splitlines()
        return (
            None,
            detail[-1]
            if detail
            else f"gh api exited with status {result.returncode}",
        )
    try:
        encoded = "".join(result.stdout.split())
        if len(encoded) > 1400000:
            return None, "marketplace metadata exceeded the 1 MB safety limit"
        content = base64.b64decode(encoded, validate=True)
        if len(content) > 1000000:
            return None, "marketplace metadata exceeded the 1 MB safety limit"
        marketplace = json.loads(content.decode("utf-8"))
    except (ValueError, UnicodeDecodeError) as error:
        return None, str(error) or error.__class__.__name__

    entries = marketplace.get("plugins") if isinstance(marketplace, dict) else None
    if not isinstance(entries, list):
        return None, "marketplace metadata has no valid plugins list"
    versions = {
        entry["name"]: str(entry.get("version") or "")
        for entry in entries
        if isinstance(entry, dict) and isinstance(entry.get("name"), str)
    }
    return versions, None


def _plugin_version_key(version):
    """Return a sortable version tuple for the Marketplace's numeric releases."""
    if not re.fullmatch(r"\d+\.\d+\.\d+", version or ""):
        return None
    return tuple(int(part) for part in version.split("."))


def check_plugin_snapshots():
    """Report installed NeqSim plugin versions and their Marketplace status."""
    print("\n--- NeqSim plugin snapshots (--verbose) ---")
    installed = _plugin_snapshot_manifests()
    if not installed:
        print("  No installed NeqSim plugin manifests detected.")
        return

    print("  Installed version source: plugin.json manifest")
    print(f"  Marketplace version source: gh api {MARKETPLACE_API_ENDPOINT}")
    marketplace_versions, error = _marketplace_plugin_versions()
    if error:
        print(f"  Marketplace comparison unavailable: {error}")

    previous_name = None
    for plugin in sorted(
        installed,
        key=lambda item: (item["name"], item["install_type"], str(item["manifest"])),
    ):
        name = plugin["name"]
        installed_version = plugin["version"]
        marketplace_version = marketplace_versions.get(name) if not error else None
        if name != previous_name:
            print(f"  {name} (Marketplace: {marketplace_version or 'unavailable'})")
            previous_name = name
        if error:
            status = "comparison unavailable"
        elif marketplace_version is None:
            status = "comparison unavailable (plugin is not listed in Marketplace)"
        elif not marketplace_version:
            status = "comparison unavailable (Marketplace manifest has no version)"
        elif not installed_version:
            status = "comparison unavailable (installed manifest has no version)"
        else:
            installed_key = _plugin_version_key(installed_version)
            marketplace_key = _plugin_version_key(marketplace_version)
            if installed_key is None or marketplace_key is None:
                status = "comparison unavailable (unsupported version format)"
            elif installed_key == marketplace_key:
                status = "up-to-date"
            elif installed_key < marketplace_key:
                status = "update available"
            else:
                status = "installed version is newer than Marketplace"
        print(
            "    {install_type}: {version} - {status}\n"
            "      {manifest}".format(
                install_type=plugin["install_type"],
                version=installed_version or "(version unavailable)",
                status=status,
                manifest=plugin["manifest"],
            )
        )

    toolkit_plugins = [
        plugin
        for plugin in installed
        if plugin["name"] == "neqsim"
        and (
            Path(plugin["manifest"]).parent / "toolkit" / "pyproject.toml"
        ).is_file()
    ]
    print(f"  Toolkit target interpreter: {sys.executable}")
    if not toolkit_plugins:
        print("  No installed NeqSim toolkit bundle detected.")
    for plugin in toolkit_plugins:
        root = Path(plugin["manifest"]).parent
        comparison = _toolkit_comparison(root)
        if "error" in comparison:
            print(
                f"  Toolkit bundle {root}: comparison unavailable "
                f"({comparison['error']})"
            )
            continue
        if comparison.get("installed_error"):
            print(
                f"  Toolkit bundle {root} (toolkit {comparison['source_version']}): "
                f"installed comparison unavailable ({comparison['installed_error']}); "
                f"bundle fingerprint {comparison['source_hash']}"
            )
            continue
        status = "in sync" if comparison["in_sync"] else "out of sync"
        print(
            "  Toolkit bundle {root} (plugin {plugin_version}, toolkit "
            "{source_version}; installed toolkit {installed_version}): "
            "{status}; bundle fingerprint {source_hash}, installed fingerprint "
            "{installed_hash}".format(
                root=root,
                plugin_version=plugin["version"] or "(version unavailable)",
                source_version=comparison["source_version"],
                installed_version=comparison["installed_version"],
                status=status,
                source_hash=comparison["source_hash"],
                installed_hash=comparison["installed_hash"],
            )
        )


def _print_verbose_diagnostics():
    """Print allowlisted setup settings and runtime context without dumping env."""
    print("\n--- Diagnostic details (--verbose) ---")
    print(f"Python executable: {sys.executable!r}")
    print(f"Python version: {sys.version.split()[0]}")
    print(f"Python prefix: {sys.prefix!r}")
    print(f"Python base prefix: {sys.base_prefix!r}")
    print(f"Working directory: {os.getcwd()!r}")
    print(f"'neqsim' on PATH: {shutil.which('neqsim')!r}")
    print(f"'java' on PATH: {shutil.which('java')!r}")

    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import new_task

        settings_path = new_task.task_defaults_path()
        settings = new_task.read_task_defaults()
    except (ImportError, OSError, ValueError) as error:
        print(f"Saved setup settings: unavailable ({error})")
    else:
        state = "present" if os.path.isfile(settings_path) else "not created"
        print(f"Settings file: {settings_path!r} ({state})")
        for key in (
            "base_folder",
            "task_root",
            "task_roots",
            "document_root",
            "report_template",
        ):
            value = settings.get(key)
            if key == "task_roots" and value is None:
                continue
            purpose = {"task_root": " (preferred new-task destination)",
                       "task_roots": " (search roots; first is fallback destination)"}.get(key, "")
            print(f"  saved {key}: {_verbose_value(value)}{purpose}")
        try:
            from configure_folders import folder_status

            status = folder_status()
            for key, choice in status["current"].items():
                print(f"  effective {key}: {choice['path']} ({choice['source']})")
            print("  Existing task search/index roots: " + (", ".join(status["search_roots"]) or "(none)"))
        except (ValueError, OSError) as error:
            print(f"  Effective folders unavailable: {error}")

    profiles = sorted(
        {profile.name for profile in entry_points(group="neqsim.setup_profiles")}
    )
    print(
        "Installed setup profiles: "
        + (", ".join(profiles) if profiles else "(none)")
    )
    check_plugin_snapshots()
    print("NeqSim setup/plugin environment variables:")
    for name in _VERBOSE_ENVIRONMENT_VARIABLES:
        print(f"  {name}={_verbose_value(os.environ.get(name))}")
    print(
        "The full process environment is not shown. Values may contain local "
        "paths; review them before sharing this output."
    )


# ══════════════════════════════════════════════════════════
# Checks
# ══════════════════════════════════════════════════════════


def _portable_jdk_hint():
    """Return a no-admin, portable-JDK remediation hint for this platform.

    Installing a JDK system-wide often requires administrator rights. A portable
    (unpacked archive) JDK placed inside the user profile works without admin,
    which is the common situation on locked-down corporate PCs.

    @return a multi-line remediation string tailored to the current platform
    """
    jdk_home = os.path.join(os.path.expanduser("~"), "jdk-21")
    if sys.platform.startswith("win"):
        return (
            "First run `neqsim java`; it searches standard install locations, "
            "including Program Files. If no JDK is found, use an approved installer "
            "or a portable JDK (no installer needed):\n"
            "         1. Download a Temurin JDK 21 .zip from "
            "https://adoptium.net/temurin/releases/?package=jdk\n"
            "         2. Extract into a writable folder in your profile, e.g. {}\n"
            "         3. Review it with `neqsim java`. After you explicitly consent, "
            "save JAVA_HOME for your user with:\n"
            "            neqsim java --set-user-home \"{}\"\n"
            "            (This does not change PATH or machine-level settings.)\n"
            "         mvnw.cmd needs java on PATH or a valid JAVA_HOME to build."
        ).format(jdk_home, jdk_home)
    return (
        "First run `neqsim java`; it searches standard install locations. If no JDK "
        "is found, use your OS or organization-approved installer, or a portable JDK "
        "(no installer needed):\n"
        "         1. Download a Temurin JDK 21 .tar.gz from "
        "https://adoptium.net/temurin/releases/?package=jdk\n"
        "         2. Extract into a writable folder in your home directory, e.g. {}\n"
        "         3. Review it with `neqsim java`. After you explicitly consent, "
        "save JAVA_HOME for your user with:\n"
        "            neqsim java --set-user-home \"{}\"\n"
        "            (This does not change PATH or machine-level settings.)\n"
        "         ./mvnw needs java on PATH or a valid JAVA_HOME to build."
    ).format(jdk_home, jdk_home)


def _discovered_java_hint():
    """Return a hint listing suitable standalone JDKs and the selected candidate.

    Java is frequently installed on managed corporate machines without being
    exported, so point at what is already there before asking for a download.

    @return a remediation string for a discovered Java home, or None
    """
    sys.path.insert(0, SCRIPT_DIR)
    try:
        from java_locator import find_jdk_installs
    except ImportError:
        return None
    installs = find_jdk_installs()
    if not installs:
        return None
    best = installs[0]
    candidates = "; ".join(
        f"JDK {install.major} at {install.home} [{install.source}]"
        for install in installs
    )
    java_home_is_set = bool(os.environ.get("JAVA_HOME", "").strip())
    configure = (
        "Existing JAVA_HOME is set but invalid and will not be overwritten."
        if java_home_is_set
        else (
            "After you explicitly consent, save the selected user-level value with "
            f'`neqsim java --set-user-home "{best.home}"`.'
        )
    )
    return (
        "Standalone JDK candidates (newest first): {candidates}.\n"
        "Selected JDK {version} at {home}. {configure} The hook changes no persistent "
        "setting; fully restart VS Code/Copilot after saving."
    ).format(
        candidates=candidates,
        version=best.major,
        home=best.home,
        configure=configure,
    )


def _java_missing_hint():
    """Return the best available remedy when Java looks unavailable.

    @return a discovered-install hint when one exists, else the portable-JDK hint
    """
    return _discovered_java_hint() or _portable_jdk_hint()


def _parse_java_major(version_output):
    """Parse the Java major version from `java -version` output.

    Handles both legacy ("1.8.0_392") and modern ("21.0.2") version strings.

    @param version_output the combined stdout/stderr text from `java -version`
    @return the integer major version, or None when it cannot be determined
    """
    match = re.search(r'version "([^"]+)"', version_output or "")
    if not match:
        return None
    raw = match.group(1)
    parts = raw.split(".")
    try:
        if parts[0] == "1" and len(parts) > 1:
            return int(parts[1])  # 1.8.0_x -> 8
        return int(re.split(r"[^0-9]", parts[0])[0])  # 21.0.2 -> 21
    except (ValueError, IndexError):
        return None


def _java_home_is_valid():
    """Return whether JAVA_HOME points at a working JDK 8 or newer.

    @return a (is_valid, java_home) tuple; java_home is "" when unset
    """
    java_home = os.environ.get("JAVA_HOME", "").strip()
    if not java_home:
        return False, ""
    sys.path.insert(0, SCRIPT_DIR)
    try:
        from java_locator import inspect_jdk
    except ImportError:
        return False, java_home
    return inspect_jdk(java_home, source="JAVA_HOME", min_major=8) is not None, java_home


def check_java():
    """Check Java is installed, discoverable, and a supported version.

    Validates two independent discovery paths the Maven wrapper relies on:
    `java` on PATH and a valid `JAVA_HOME`. Emits a no-admin portable-JDK
    remedy when neither is usable — the most common failure on locked-down
    corporate machines where installing a JDK system-wide needs admin rights.
    """
    print("\n--- Java ---")
    java_on_path = shutil.which("java") is not None
    java_home_valid, java_home = _java_home_is_valid()

    version_output = ""
    major = None
    if java_on_path:
        try:
            try:
                result = subprocess.run(
                    ["java", "-version"], capture_output=True, text=True, timeout=10
                )
            except subprocess.TimeoutExpired:
                # Cold JVM startup can exceed ten seconds on busy Windows runners.
                # Retry only a timeout, with a bounded longer launch allowance.
                result = subprocess.run(
                    ["java", "-version"], capture_output=True, text=True, timeout=30
                )
            result.check_returncode()
            # Java writes its version banner to stderr.
            version_output = result.stderr or result.stdout or ""
            version_line = version_output.strip().split("\n")[0]
            major = _parse_java_major(version_output)
            _check("Java installed", True, version_line)
        except Exception as e:  # noqa: BLE001 - report any launch failure
            _check(
                "Java installed",
                False,
                f"java on PATH but failed to run: {e}",
                fix_hint=_java_missing_hint(),
            )
    elif java_home_valid:
        _check(
            "Java installed",
            True,
            f"Not on PATH, but JAVA_HOME is set ({java_home})",
        )
        _warn(
            "Java on PATH",
            "java is not on PATH; mvnw uses JAVA_HOME but other tools may not",
            fix_hint=f"Add {java_home}{os.sep}bin to PATH (user-scope, no admin)",
        )
    else:
        _check(
            "Java installed",
            False,
            "No java on PATH and JAVA_HOME is not set/valid",
            fix_hint=_java_missing_hint(),
        )

    # JAVA_HOME status (mvnw prefers it; a stale value silently breaks builds).
    if os.environ.get("JAVA_HOME", "").strip():
        _check(
            "JAVA_HOME",
            java_home_valid,
            (
                f"Valid: {java_home}"
                if java_home_valid
                else f"Set but invalid (no bin/java): {java_home}"
            ),
            fix_hint=(
                None
                if java_home_valid
                else "Point JAVA_HOME at a real JDK home. " + _java_missing_hint()
            ),
        )
    elif java_on_path:
        _warn(
            "JAVA_HOME",
            "Not set (java found on PATH, so mvnw still works)",
            fix_hint="Optional: set JAVA_HOME so all Java tooling agrees on one JDK",
        )

    # Version guard: NeqSim must compile/run on Java 8+.
    if major is not None:
        _check(
            "Java version >= 8",
            major >= 8,
            f"Detected Java {major}",
            fix_hint=(
                None
                if major >= 8
                else "NeqSim requires JDK 8 or newer. " + _portable_jdk_hint()
            ),
        )
        if major < MCP_MIN_JAVA and java_on_path:
            _check_shadowed_jdk(major, java_home_valid, java_home)

    sys.path.insert(0, SCRIPT_DIR)
    try:
        from java_locator import find_jdk_installs

        mcp_jdks = find_jdk_installs(min_major=MCP_MIN_JAVA)
    except ImportError:
        mcp_jdks = []
    mcp_name = f"Standalone JDK version >= {MCP_MIN_JAVA} (MCP server)"
    if mcp_jdks:
        selected = mcp_jdks[0]
        _check(
            mcp_name,
            True,
            f"Validated JDK {selected.major} at {selected.home}",
        )
    else:
        mcp_hint = (
            f"No working standalone JDK {MCP_MIN_JAVA}+ was found. "
            + (_discovered_java_hint() or _portable_jdk_hint())
        )
        if TOOLKIT_MODE:
            _check(mcp_name, False, "No validated standalone JDK 21+ found", fix_hint=mcp_hint)
        else:
            _warn(mcp_name, "No validated standalone JDK 21+ found", fix_hint=mcp_hint)
    return major


def _check_shadowed_jdk(path_major, java_home_valid, java_home):
    """Report a newer JDK at JAVA_HOME hidden behind an older ``java`` on PATH.

    The plugin's MCP server is started as plain ``java``, so PATH order decides.
    On Windows the machine PATH precedes the user PATH, so a user-installed JDK
    cannot overtake an Oracle ``javapath`` or Software Center Java 8 without
    the older entry being removed.

    @param path_major major version of the ``java`` found first on PATH
    @param java_home_valid whether JAVA_HOME points at a JDK
    @param java_home the JAVA_HOME value
    """
    if not java_home_valid:
        return
    java_bin = os.path.join(
        java_home, "bin", "java.exe" if sys.platform.startswith("win") else "java"
    )
    try:
        result = subprocess.run(
            [java_bin, "-version"], capture_output=True, text=True, timeout=10
        )
    except Exception:  # noqa: BLE001 - JAVA_HOME already reported above
        return
    home_major = _parse_java_major(result.stderr or result.stdout or "")
    if home_major is None or home_major <= path_major:
        return
    path_java = shutil.which("java")
    hint = (
        f"The MCP server runs `java` from PATH and finds the Java {path_major} at {path_java}. "
        f"The JDK {home_major} at JAVA_HOME is shadowed."
    )
    if sys.platform.startswith("win"):
        hint += (
            " On Windows the machine PATH comes before the user PATH, so adding your "
            "JDK to the user PATH is not enough: remove the old Java from the machine "
            "PATH (Software Center / IT), or start VS Code from a terminal where "
            f'$env:PATH = "{java_home}\\bin;$env:PATH" so the session inherits the right java.'
        )
    _check(
        "java on PATH is the newest JDK",
        False,
        f"PATH -> Java {path_major}, JAVA_HOME -> Java {home_major}",
        fix_hint=hint,
    )


def check_maven():
    """Check Maven wrapper is available."""
    print("\n--- Maven ---")
    if sys.platform == "win32":
        mvnw = os.path.join(PROJECT_ROOT, "mvnw.cmd")
    else:
        mvnw = os.path.join(PROJECT_ROOT, "mvnw")

    _check(
        "Maven wrapper",
        os.path.isfile(mvnw),
        (f"Found: {os.path.basename(mvnw)}" if os.path.isfile(mvnw) else "Not found"),
        fix_hint="mvnw / mvnw.cmd should be in the repo root",
    )

    # Check .mvn directory
    mvn_dir = os.path.join(PROJECT_ROOT, ".mvn")
    _check(
        ".mvn directory",
        os.path.isdir(mvn_dir),
        "Found" if os.path.isdir(mvn_dir) else "Missing",
        fix_hint="The .mvn/ directory with wrapper jar should exist",
    )

    # Check pom.xml
    pom = os.path.join(PROJECT_ROOT, "pom.xml")
    _check(
        "pom.xml",
        os.path.isfile(pom),
        "Found" if os.path.isfile(pom) else "Missing",
    )


def check_neqsim_jar():
    """Check if the NeqSim JAR has been built."""
    print("\n--- NeqSim JAR ---")
    target_dir = os.path.join(PROJECT_ROOT, "target")
    if not os.path.isdir(target_dir):
        _check(
            "JAR built",
            False,
            "target/ directory not found",
            fix_hint="Run: mvnw.cmd package -DskipTests",
        )
        return

    jars = glob.glob(os.path.join(target_dir, "neqsim-*.jar"))
    # Filter out sources/javadoc jars
    main_jars = [
        j for j in jars if not any(s in j for s in ["-sources", "-javadoc", "-tests"])
    ]

    if main_jars:
        # Old versions linger in target/ after a version bump; judge the newest build.
        jar = max(main_jars, key=os.path.getmtime)
        mod_time = datetime.fromtimestamp(os.path.getmtime(jar))
        age_hours = (datetime.now() - mod_time).total_seconds() / 3600
        age_str = (
            f"{age_hours:.1f} hours ago"
            if age_hours < 48
            else f"{age_hours / 24:.0f} days ago"
        )
        _check(
            "JAR built",
            True,
            f"{os.path.basename(jar)} (built {age_str})",
        )
        if age_hours > 168:  # 1 week
            _warn(
                "JAR freshness",
                "JAR is over a week old",
                fix_hint="Rebuild: mvnw.cmd package -DskipTests",
            )
    else:
        _check(
            "JAR built",
            False,
            "No neqsim-*.jar in target/",
            fix_hint="Run: mvnw.cmd package -DskipTests",
        )


_NEQSIM_JAR_VERSION = re.compile(r"^neqsim-(\d+(?:\.\d+){1,3})\.jar$", re.IGNORECASE)
_MCP_JAR_VERSION = re.compile(
    r"^neqsim-mcp-server-(\d+(?:\.\d+){1,3})-runner\.jar$", re.IGNORECASE
)


def _version_tuple(text):
    """Return a dotted numeric version as a comparable 3-tuple, or None."""
    match = re.match(r"^v?(\d+(?:\.\d+){0,3})$", str(text).strip())
    if not match:
        return None
    parts = [int(part) for part in match.group(1).split(".")]
    return tuple((parts + [0, 0, 0])[:3])


def _latest_known_neqsim_version():
    """Newest NeqSim release recorded on this machine, as ``(version, source)``.

    Uses only local evidence so the check stays offline: the release the MCP
    launcher resolved (``latest-release.txt``, refreshed daily) and the versions
    of cached MCP server jars, which are built from NeqSim releases.
    """
    cache = os.path.join(os.path.expanduser("~"), ".neqsim", "mcp-server")
    folders = [cache]
    if os.environ.get("PLUGIN_DATA"):
        folders.insert(0, os.environ["PLUGIN_DATA"])
    candidates = []
    for folder in folders:
        marker = os.path.join(folder, "latest-release.txt")
        try:
            with open(marker, encoding="utf-8") as handle:
                parts = handle.read().split()
            if parts and _version_tuple(parts[0]):
                candidates.append((parts[0].lstrip("v"), "latest release"))
        except OSError:
            pass
        for jar in glob.glob(os.path.join(folder, "neqsim-mcp-server-*-runner.jar")):
            match = _MCP_JAR_VERSION.match(os.path.basename(jar))
            if match:
                candidates.append((match.group(1), "MCP server jar"))
    if not candidates:
        return None
    return max(candidates, key=lambda item: _version_tuple(item[0]))


def _check_jar_is_current(jar_name, upgrade_hint):
    """Report a NeqSim JAR older than the newest release known on this machine.

    A JAR a minor or major version behind fails the check, because classes and
    fixes added since then are missing and scripts fail late or return old
    results. A patch-only difference is a warning, since the pip package can
    trail a fresh patch release.
    """
    match = _NEQSIM_JAR_VERSION.match(os.path.basename(jar_name))
    latest = _latest_known_neqsim_version()
    if not match or not latest:
        return
    jar_version = _version_tuple(match.group(1))
    latest_version, source = latest
    latest_tuple = _version_tuple(latest_version)
    name = "NeqSim JAR up to date"
    if jar_version >= latest_tuple:
        _check(name, True, f"{jar_name} (newest known: {latest_version}, {source})")
        return
    message = (
        f"{jar_name} is older than NeqSim {latest_version} ({source}); "
        "classes and fixes released since then are missing"
    )
    if jar_version[:2] < latest_tuple[:2]:
        _check(name, False, message, fix_hint=upgrade_hint)
    else:
        _warn(name, message, fix_hint=upgrade_hint)


def _jar_upgrade_hint():
    """Command that replaces the packaged NeqSim JAR with the current release."""
    if os.environ.get("NEQSIM_JAR"):
        return "Point NEQSIM_JAR at a current neqsim-<version>.jar, or unset it"
    return f'"{sys.executable}" -m pip install -U neqsim'


def check_packaged_jar():
    """Toolkit mode: the NeqSim engine is the JAR inside the pip `neqsim` package."""
    print("\n--- NeqSim engine (packaged JAR) ---")
    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import neqsim_dev_setup

        jars = neqsim_dev_setup._find_packaged_jars()
    except Exception as error:  # noqa: BLE001
        _check(
            "neqsim_dev_setup",
            False,
            str(error),
            fix_hint="Reinstall: pip install --force-reinstall neqsim-dev-setup",
        )
        return
    if not jars:
        _check(
            "Packaged NeqSim JAR",
            False,
            "no JAR from `pip install neqsim` and NEQSIM_JAR unset",
            fix_hint=f"{sys.executable} -m pip install neqsim   (or set NEQSIM_JAR)",
        )
        return
    jar = jars[-1]
    _check("Packaged NeqSim JAR", True, os.path.basename(jar))
    _check_jar_is_current(os.path.basename(jar), _jar_upgrade_hint())
    try:
        flash_script = "".join(
            [
                "from neqsim_dev_setup import neqsim_init, neqsim_classes;",
                "ns=neqsim_classes(neqsim_init(project_root='/nonexistent', verbose=False));",
                "f=ns.SystemSrkEos(298.15,50.0);f.addComponent('methane',1.0);f.setMixingRule('classic');",
                "ns.ThermodynamicOperations(f).TPflash();f.initProperties();",
                "print('FLASH_OK', round(float(f.getDensity('kg/m3')),2), len(ns.MISSING_CLASSES))",
            ]
        )
        result = subprocess.run(
            [sys.executable, "-c", flash_script],
            capture_output=True,
            text=True,
            timeout=120,
        )
        line = next(
            (
                line
                for line in result.stdout.splitlines()
                if line.startswith("FLASH_OK")
            ),
            None,
        )
        if line:
            _, rho, missing = line.split()
            _check(
                "JVM starts and flashes",
                True,
                f"methane at 25 C / 50 bara: {rho} kg/m3",
            )
            if int(missing):
                _warn(
                    "Classes newer than the JAR",
                    f"{missing} classes on master are not in this release",
                    fix_hint="Upgrade: pip install -U neqsim (or clone equinor/neqsim for latest)",
                )
        else:
            _check(
                "JVM starts and flashes",
                False,
                (result.stderr or result.stdout).strip().splitlines()[-1:]
                or "no output",
                fix_hint="Check java on PATH / JAVA_HOME and that jpype1 is installed",
            )
    except Exception as error:  # noqa: BLE001
        _check("JVM starts and flashes", False, str(error))


MCP_HOSTS = ("auto", "copilot-cli", "vscode", "vscode-legacy")


def _active_mcp_host():
    """Use active-session evidence. Installed editors alone say nothing about the host."""
    root = os.environ.get("COPILOT_PLUGIN_ROOT") or os.environ.get("PLUGIN_ROOT", "")
    if ".copilot" in Path(root).parts and "installed-plugins" in Path(root).parts:
        return "copilot-cli"
    vscode_root = any(
        part.lower() in (".vscode", ".vscode-insiders", "agentplugins")
        for part in Path(root).parts
    )
    if vscode_root and os.environ.get("TERM_PROGRAM", "").lower() == "vscode":
        version = re.match(r"(\d+)\.(\d+)", os.environ.get("TERM_PROGRAM_VERSION", ""))
        if version:
            return (
                "vscode"
                if tuple(map(int, version.groups())) >= (1, 141)
                else "vscode-legacy"
            )
    return None


def _legacy_mcp_file():
    if sys.platform.startswith("win"):
        base = Path(os.environ.get("APPDATA", Path.home() / "AppData" / "Roaming"))
    elif sys.platform == "darwin":
        base = Path.home() / "Library" / "Application Support"
    else:
        base = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config"))
    insiders = os.environ.get("NEQSIM_VSCODE_FLAVOR", "").lower() == "insiders"
    return base / ("Code - Insiders" if insiders else "Code") / "User" / "mcp.json"


def _host_mcp_file(host):
    if host == "vscode-legacy":
        return _legacy_mcp_file()
    for variable in ("PLUGIN_ROOT", "COPILOT_PLUGIN_ROOT"):
        root = os.environ.get(variable)
        if root:
            plugin = Path(root)
            if host == "vscode" and ".copilot" in plugin.parts:
                continue
            if host == "copilot-cli" and any(
                p in (".vscode", ".vscode-insiders") for p in plugin.parts
            ):
                continue
            try:
                manifest = json.loads(
                    (plugin / "plugin.json").read_text(encoding="utf-8-sig")
                )
            except (OSError, ValueError):
                continue
            if isinstance(manifest, dict) and manifest.get("name") == "neqsim":
                return plugin / "mcp.json"
    prefix = "Copilot CLI" if host == "copilot-cli" else "VS Code"
    candidates = [
        item["manifest"].parent / "mcp.json"
        for item in _plugin_snapshot_manifests()
        if item["name"] == "neqsim" and item["install_type"].startswith(prefix)
    ]
    if len(candidates) == 1:
        return candidates[0]
    return None


def _read_mcp_config(path, legacy):
    """VS Code user configuration permits JSON comments and trailing commas."""
    raw = path.read_text(encoding="utf-8-sig")
    if legacy:
        string = r'"(?:\\.|[^"\\])*"'
        raw = re.sub(
            string + r"|//[^\n\r]*|/\*[\s\S]*?\*/",
            lambda m: m[0] if m[0].startswith('"') else " ",
            raw,
        )
        raw = re.sub(
            string + r"|,(?=\s*[}\]])",
            lambda m: m[0] if m[0].startswith('"') else "",
            raw,
        )
    return json.loads(raw)


def mcp_registration(host, config=None):
    """Inspect one host configuration. The result does not assert live server activation."""
    if host == "auto":
        host = _active_mcp_host()
    if not host:
        return (
            "not checked",
            "active host unknown; specify --host and optionally --mcp-config",
            None,
        )
    path = Path(config).absolute() if config is not None else _host_mcp_file(host)
    if path is None:
        return (
            "not checked",
            f"{host}: identify the active plugin's mcp.json with --mcp-config",
            None,
        )
    location = f"{host} configuration {path}"
    hint = (
        "check this VS Code user/profile registration"
        if host == "vscode-legacy"
        else f"check the enabled NeqSim plugin in {host} or specify its active --mcp-config"
    )
    try:
        cfg = _read_mcp_config(path, host == "vscode-legacy")
    except FileNotFoundError:
        return "missing", f"{location}: file absent; {hint}", None
    except (OSError, ValueError) as error:
        return (
            "not checked",
            f"{location}: {error}; inspect the configuration in the host",
            None,
        )
    key = "servers" if host == "vscode-legacy" else "mcpServers"
    servers = cfg.get(key, {}) if isinstance(cfg, dict) else None
    if not isinstance(servers, dict):
        return "not checked", f"{location}: invalid {key} mapping", None
    if "neqsim" not in servers:
        return "missing", f"{location}: no neqsim entry in {key}; {hint}", None
    entry = servers["neqsim"]
    if not isinstance(entry, dict):
        return "not checked", f"{location}: invalid neqsim entry", None
    command, args = entry.get("command"), entry.get("args", [])
    if (
        not isinstance(command, str)
        or not command.strip()
        or not isinstance(args, list)
    ):
        return (
            "not checked",
            f"{location}: nonstandard entry; inspect transport in the host",
            None,
        )
    if entry.get("type", "stdio") != "stdio":
        return "not checked", f"{location}: inspect transport in the host", None
    launcher = next(
        (
            a
            for a in args
            if isinstance(a, str) and Path(a).name == "NeqsimMcpLauncher.java"
        ),
        None,
    )
    if host != "vscode-legacy" and launcher:
        launcher = launcher.replace("${PLUGIN_ROOT}", str(path.parent))
    if not launcher or not os.path.isabs(launcher):
        return (
            "not checked",
            f"{location}: inspect the custom or unresolved launcher in the host",
            None,
        )
    if Path(command).name.lower() not in ("java", "java.exe"):
        return (
            "not checked",
            f"{location}: inspect the custom launcher command in the host",
            None,
        )
    return (
        "verified",
        f"{location}: neqsim stdio declaration; live activation untested",
        (str(path), command, os.path.normpath(launcher)),
    )


def check_mcp_launcher(java_major, host="auto", config=None):
    """Report the host configuration separately from launcher and runtime evidence."""
    print("\n--- NeqSim MCP server ---")
    cache = os.path.join(os.path.expanduser("~"), ".neqsim", "mcp-server")
    jars = glob.glob(os.path.join(cache, "neqsim-mcp-server-*-runner.jar"))
    data = os.environ.get("PLUGIN_DATA")
    if data:
        jars += glob.glob(os.path.join(data, "neqsim-mcp-server-*-runner.jar"))
    status, detail, entry = mcp_registration(host, config)
    if status == "not checked":
        _warn("Host MCP registration", f"{status}: {detail}")
    else:
        _check("Host MCP registration", status == "verified", f"{status}: {detail}")
    launcher_java = None
    launcher_major = None
    if entry:
        mcp_path, command, launcher = entry
        launcher_java = (
            command if (os.sep in command or "/" in command) else shutil.which(command)
        )
        # An explicitly supplied configuration can be a shared or downloaded file.
        # Only probe a command from that file if it matches a locally selected Java.
        local_java = [shutil.which("java"), os.environ.get("NEQSIM_MCP_JAVA")]
        if os.environ.get("JAVA_HOME"):
            local_java.append(
                os.path.join(
                    os.environ["JAVA_HOME"],
                    "bin",
                    "java.exe" if os.name == "nt" else "java",
                )
            )
        probe_allowed = not config or (
            launcher_java
            and any(
                candidate and Path(candidate).resolve() == Path(launcher_java).resolve()
                for candidate in local_java
            )
        )
        if probe_allowed and launcher_java and os.path.isfile(launcher_java):
            try:
                result = subprocess.run(
                    [launcher_java, "-version"],
                    capture_output=True,
                    text=True,
                    timeout=15,
                )
                launcher_major = _parse_java_major(result.stderr or result.stdout or "")
            except Exception:  # noqa: BLE001 - reported as unknown below
                launcher_major = None
        pinned = "pinned" if launcher_java == command else f"bare `{command}` -> PATH"
        if not probe_allowed:
            _warn(
                "Registered server java",
                f"version not checked for custom command in {mcp_path}",
            )
        elif launcher_major is None:
            _check(
                "Registered server java",
                False,
                f"{command} ({pinned}) cannot be run",
                fix_hint=f"Check Java resolution in this host for the command declared in {mcp_path}.",
            )
        else:
            _check(
                "Registered server java",
                launcher_major >= MCP_MIN_JAVA,
                f"Java {launcher_major} via {pinned} ({launcher_java})",
                fix_hint=(
                    None
                    if launcher_major >= MCP_MIN_JAVA
                    else f"Java {launcher_major} cannot source-launch the .java launcher (fails with 'Could not find or "
                    f"load main class'). Install a JDK {MCP_MIN_JAVA}+ and re-run the plugin install script, or set "
                    f"the server's command in {mcp_path} to <jdk{MCP_MIN_JAVA}>/bin/java; then start a new chat."
                ),
            )
        _check(
            "Launcher file",
            os.path.isfile(launcher),
            launcher,
            fix_hint="The plugin folder moved or was uninstalled; re-run the plugin install script",
        )
    if jars:
        _check("Server jar cached", True, os.path.basename(sorted(jars)[-1]))
    else:
        java_hint = launcher_java or shutil.which("java") or "<jdk21+>/bin/java"
        launcher_hint = entry[2] if entry else "<plugin>/servers/NeqsimMcpLauncher.java"
        _warn(
            "Server jar cached",
            f"nothing in {cache} - the launcher has never completed a start (first start downloads "
            "~90 MB from github.com/equinor/neqsim/releases)",
            fix_hint="If this persists after a chat session the launcher is failing silently; run "
            f'it yourself to see the real error (exit 0 = OK):\n         "{java_hint}" "{launcher_hint}" '
            "--prefetch",
        )
    marker = os.path.join(data or cache, "latest-release.txt")
    if os.path.isfile(marker):
        try:
            with open(marker, encoding="utf-8") as handle:
                parts = handle.read().split()
            age_h = (time.time() * 1000 - int(parts[1])) / 3.6e6
            _check(
                "Tracking latest release",
                True,
                f"v{parts[0]}, checked {age_h:.0f} h ago (re-checked daily)",
            )
        except (IndexError, ValueError, OSError):
            _warn(
                "Tracking latest release",
                "latest-release.txt unreadable; the launcher re-resolves on next start",
            )
    effective = launcher_major if entry else java_major
    if effective is not None and effective < MCP_MIN_JAVA:
        _check(
            "Server can start",
            False,
            f"Java {effective} < {MCP_MIN_JAVA}",
            fix_hint=f"Install a JDK {MCP_MIN_JAVA}+ (winget install EclipseAdoptium.Temurin.{MCP_MIN_JAVA}.JDK / AccessIT) "
            "and re-run the plugin install script; MCP tools bind at chat-session start, so "
            "open a new chat or Developer: Reload Window afterwards",
        )


def check_python_neqsim():
    """Check if the Python neqsim package is installed."""
    print("\n--- Python neqsim ---")
    try:
        result = subprocess.run(
            [sys.executable, "-c", "import neqsim; print(neqsim.__file__)"],
            capture_output=True,
            text=True,
            timeout=15,
        )
        if result.returncode == 0:
            path = result.stdout.strip()
            _check("neqsim package", True, f"Installed at: {path[:80]}")

            # Verify the runtime classpath by loading a NeqSim class rather
            # than scanning for a JAR file on disk: the neqsim package resolves
            # its own classpath via jpype.addClassPath("lib/*") on JVM start.
            cls_check = subprocess.run(
                [
                    sys.executable,
                    "-c",
                    "from neqsim import jneqsim;"
                    "f = jneqsim.thermo.system.SystemSrkEos(298.15, 10.0);"
                    "f.addComponent('methane', 1.0);"
                    "print('CLASSPATH_OK', f.getNumberOfComponents())",
                ],
                capture_output=True,
                text=True,
                timeout=90,
            )
            if cls_check.returncode == 0 and "CLASSPATH_OK" in cls_check.stdout:
                _check("NeqSim classpath", True, "NeqSim classes load correctly")
                _check_duplicate_runtime_jars(path)
            else:
                _check(
                    "NeqSim classpath",
                    False,
                    f"Could not load NeqSim classes: {(cls_check.stderr.strip() or cls_check.stdout.strip())[:120]}",
                    fix_hint="Reinstall: pip install --force-reinstall neqsim",
                )
        else:
            # Fallback: local repository runtime via devtools/neqsim_dev_setup.py
            dev_setup = os.path.join(PROJECT_ROOT, "devtools", "neqsim_dev_setup.py")
            if os.path.isfile(dev_setup):
                local_check_code = (
                    "import sys;"
                    "sys.path.insert(0, {devtools_path!r});"
                    "from neqsim_dev_setup import neqsim_init, neqsim_classes;"
                    "ns = neqsim_init(project_root={project_root!r}, recompile=False, verbose=False);"
                    "ns = neqsim_classes(ns);"
                    "fluid = ns.SystemSrkEos(273.15 + 25.0, 60.0);"
                    "fluid.addComponent('methane', 1.0);"
                    "fluid.setMixingRule('classic');"
                    "print('LOCAL_RUNTIME_OK')"
                ).format(
                    devtools_path=os.path.join(PROJECT_ROOT, "devtools"),
                    project_root=PROJECT_ROOT,
                )
                local_result = subprocess.run(
                    [sys.executable, "-c", local_check_code],
                    capture_output=True,
                    text=True,
                    timeout=90,
                )
                if (
                    local_result.returncode == 0
                    and "LOCAL_RUNTIME_OK" in local_result.stdout
                ):
                    _warn(
                        "neqsim package",
                        "Not installed (optional in repository development mode)",
                    )
                    _check(
                        "Local dev runtime",
                        True,
                        "Available via devtools/neqsim_dev_setup.py",
                    )
                    return

            _check(
                "neqsim package",
                False,
                f"Not installed: {result.stderr.strip()[:100]}",
                fix_hint="pip install neqsim or run from the repo with devtools",
            )
    except Exception as e:
        _check(
            "neqsim package",
            False,
            str(e),
            fix_hint="pip install neqsim or run from the repo with devtools",
        )


def _check_duplicate_runtime_jars(neqsim_init_path):
    """Flag several neqsim-*.jar versions sharing the runtime lib/ directory.

    The package adds ``lib/*`` to the classpath, so a leftover older JAR is
    loaded alongside the current one. Classes then resolve across two versions
    of the same package and fail late with IllegalAccessError/NoSuchMethodError
    instead of anything that points at the real cause.
    """
    lib_dir = os.path.join(os.path.dirname(neqsim_init_path), "lib")
    if not os.path.isdir(lib_dir):
        return
    jars = [
        os.path.basename(j)
        for j in glob.glob(os.path.join(lib_dir, "neqsim-*.jar"))
        if not any(s in os.path.basename(j) for s in ("-sources", "-javadoc", "-tests"))
    ]
    if len(jars) > 1:
        _check(
            "Single NeqSim JAR on runtime classpath",
            False,
            "{n} versions in {d}: {names}".format(
                n=len(jars), d=lib_dir, names=", ".join(sorted(jars))
            ),
            fix_hint="Delete the stale JAR(s); keep only the current version",
        )
    elif jars:
        _check("Single NeqSim JAR on runtime classpath", True, jars[0])
    if jars:
        _check_jar_is_current(
            max(jars, key=lambda n: _version_tuple(n[7:-4]) or (0, 0, 0)),
            _jar_upgrade_hint()
            + " (source-checkout scripts can instead start through neqsim_init)",
        )


def check_agent_files():
    """Check agent and skill files are well-formed."""
    print("\n--- Agent System ---")

    # Check key instruction files exist
    for name, path in [
        ("AGENTS.md", os.path.join(PROJECT_ROOT, "AGENTS.md")),
        ("CONTEXT.md", os.path.join(PROJECT_ROOT, "CONTEXT.md")),
        (
            "copilot-instructions.md",
            os.path.join(PROJECT_ROOT, ".github", "copilot-instructions.md"),
        ),
        ("CLAUDE.md", os.path.join(PROJECT_ROOT, "CLAUDE.md")),
    ]:
        _check(
            name,
            os.path.isfile(path),
            "Found" if os.path.isfile(path) else "Missing",
            fix_hint=(
                "This file should exist in the repo root"
                if not os.path.isfile(path)
                else None
            ),
        )

    # Count agents
    agents_dir = os.path.join(PROJECT_ROOT, ".github", "agents")
    if os.path.isdir(agents_dir):
        agents = [f for f in os.listdir(agents_dir) if f.endswith(".agent.md")]
        _check("Agents", True, f"{len(agents)} agent files found")

        # Check each agent has YAML frontmatter
        bad_agents = []
        for a in agents:
            with open(os.path.join(agents_dir, a), "r", encoding="utf-8") as f:
                content = f.read(500)
                if not content.startswith("---"):
                    bad_agents.append(a)
        if bad_agents:
            _warn(
                "Agent frontmatter",
                "{n} agent(s) missing YAML frontmatter: {names}".format(
                    n=len(bad_agents), names=", ".join(bad_agents[:5])
                ),
            )
    else:
        _check("Agents", False, "No .github/agents/ directory")

    # Count skills
    skills_dir = os.path.join(PROJECT_ROOT, ".github", "skills")
    if os.path.isdir(skills_dir):
        skills = [
            d
            for d in os.listdir(skills_dir)
            if os.path.isdir(os.path.join(skills_dir, d))
        ]
        _check("Skills", True, f"{len(skills)} skill folders found")

        # Check each skill has SKILL.md
        missing_skill_md = []
        for s in skills:
            skill_file = os.path.join(skills_dir, s, "SKILL.md")
            if not os.path.isfile(skill_file):
                missing_skill_md.append(s)
        if missing_skill_md:
            _check(
                "Skill files",
                False,
                "{n} skill(s) missing SKILL.md: {names}".format(
                    n=len(missing_skill_md), names=", ".join(missing_skill_md[:5])
                ),
                fix_hint="Each skill folder needs a SKILL.md file",
            )
        else:
            _check("Skill files", True, "All skills have SKILL.md")

        # Check skills have YAML frontmatter with required fields
        bad_skills = []
        for s in skills:
            skill_file = os.path.join(skills_dir, s, "SKILL.md")
            if os.path.isfile(skill_file):
                with open(skill_file, "r", encoding="utf-8") as f:
                    content = f.read(500)
                    if (
                        not content.startswith("---")
                        or "description:" not in content[:500]
                    ):
                        bad_skills.append(s)
        if bad_skills:
            _warn(
                "Skill frontmatter",
                "{n} skill(s) with incomplete frontmatter: {names}".format(
                    n=len(bad_skills), names=", ".join(bad_skills[:5])
                ),
            )
    else:
        _check("Skills", False, "No .github/skills/ directory")


def check_cross_tool_files():
    """Check that cross-tool agent config files exist."""
    print("\n--- Cross-Tool Config ---")
    files = {
        "CLAUDE.md": "Claude Code",
        ".cursorrules": "Cursor",
        ".windsurfrules": "Windsurf",
    }
    for filename, tool in files.items():
        path = os.path.join(PROJECT_ROOT, filename)
        _check(
            f"{tool} config",
            os.path.isfile(path),
            (f"Found: {filename}" if os.path.isfile(path) else f"Missing: {filename}"),
            fix_hint=(
                f"Create {filename} pointing to AGENTS.md"
                if not os.path.isfile(path)
                else None
            ),
        )


def check_cli_on_path():
    """Check that the ``neqsim`` console script resolves on PATH.

    Every docs page, agent instruction and install message is written as
    ``neqsim <command>``. When the script directory is missing from PATH the
    command is "not recognized" and the user falls back to
    ``python -m neqsim_cli`` -- which works, so a broken PATH is easy to live
    with and easy to never report.

    @return ``None``
    """
    print("\n--- CLI command ---")
    executable = os.path.abspath(sys.executable)
    interpreter = (
        "& '" + executable.replace("'", "''") + "'"
        if sys.platform == "win32"
        else shlex.quote(executable)
    )
    module_form = f"{interpreter} -m neqsim_cli"
    resolved = shutil.which("neqsim")

    if resolved:
        _check("'neqsim' command", True, resolved)
        try:
            own_scripts = sysconfig.get_path("scripts")
        except (KeyError, ValueError):
            own_scripts = None
        if own_scripts and not _same_dir(os.path.dirname(resolved), own_scripts):
            _warn(
                "'neqsim' interpreter",
                f"the command on PATH comes from {os.path.dirname(resolved)}, not from the "
                f"interpreter running this check ({own_scripts})",
                fix_hint="These are different installs and can disagree. Use "
                f"`{module_form}` to be certain which one you "
                "run.",
            )
        return

    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import ensure_on_path

        script_dir = ensure_on_path.find_script_dir()
    except Exception:
        script_dir = None

    if script_dir:
        message = f"installed in {script_dir} but that folder is not on PATH"
        venv = os.environ.get("VIRTUAL_ENV")
        in_venv = venv and _same_dir(
            script_dir,
            os.path.join(venv, "Scripts" if sys.platform.startswith("win") else "bin"),
        )
        if in_venv:
            # A venv is activated per terminal, so "open a new terminal" is the
            # wrong advice here and a reboot changes nothing.
            fix = (
                f"activate the virtualenv in this terminal ({venv}); it is "
                "not activated, only VIRTUAL_ENV is set. A new terminal or "
                f"a reboot will not help. `{module_form}` works "
                "meanwhile."
            )
        else:
            fix = (
                f"run `{interpreter} -m ensure_on_path`, then open a NEW "
                "terminal -- in VS Code quit and reopen the window, a new "
                f"integrated terminal is not enough. `{module_form}` works "
                "meanwhile."
            )
    else:
        message = "not on PATH, and no installed script was found"
        fix = (
            "reinstall with 'install.cmd' (Windows) or './install.sh', then "
            f"open a new terminal. `{module_form}` works "
            "meanwhile."
        )
    _check("'neqsim' command", False, message, fix_hint=fix)


def _same_dir(a, b):
    """Return whether two paths refer to the same directory.

    @param a first path
    @param b second path
    @return ``True`` when both normalize to the same directory
    """
    return os.path.normcase(os.path.normpath(a)) == os.path.normcase(
        os.path.normpath(b)
    )


def check_devtools():
    """Check devtools scripts are available."""
    print("\n--- DevTools ---")
    scripts = [
        ("new_task.py", "Task scaffolding"),
        ("new_skill.py", "Skill scaffolding"),
        ("install_agent.py", "Agent installer"),
        ("consistency_checker.py", "Consistency checker"),
        ("neqsim_dev_setup.py", "Dev setup for notebooks"),
    ]
    for script, desc in scripts:
        path = os.path.join(SCRIPT_DIR, script)
        _check(
            desc,
            os.path.isfile(path),
            "Found" if os.path.isfile(path) else "Missing",
        )


def _root_source_description(source):
    import new_task

    if source == "unsaved default":
        return "default base folder (not saved)"
    if "saved" in source:
        return f"{source.replace('_', ' ')} in {new_task.task_defaults_path()}"
    return source


def check_task_root():
    """Report the folder new task folders are created in."""
    print("\n--- Task destination ---")
    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import new_task

        resolved, source = new_task.root_choice("task_root", new_task.read_task_defaults())
    except Exception as error:
        _check(
            "Task root",
            False,
            str(error),
            fix_hint='Set a valid folder: neqsim --set-task-root "PATH"',
        )
        return
    _check(
        "New tasks are created in",
        True,
        f"{resolved} ({_root_source_description(source)})",
    )


def check_report_template():
    """Report the Word template every generated task report is built from."""
    print("\n--- Report template ---")
    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import new_task

        template = new_task.resolve_report_template()
    except Exception as error:
        _check(
            "Report template",
            False,
            str(error),
            fix_hint='Set a valid file: neqsim --set-report-template "PATH" '
            "(or neqsim --reset-report-template)",
        )
        return
    if not template:
        _check(
            "Word reports use",
            True,
            'built-in styling - change with: neqsim --set-report-template "PATH"',
        )
        return
    source = (
        "from NEQSIM_REPORT_TEMPLATE"
        if os.environ.get("NEQSIM_REPORT_TEMPLATE")
        else f"saved in {new_task.task_defaults_path()}"
    )
    _check(
        "Word reports are built from",
        True,
        f"{template} ({source})",
    )


def check_document_root():
    """Report the folder agents read source documents from."""
    print("\n--- Source documents ---")
    if SCRIPT_DIR not in sys.path:
        sys.path.insert(0, SCRIPT_DIR)
    try:
        import new_task

        root, source = new_task.root_choice("document_root", new_task.read_task_defaults())
        if source in ("NEQSIM_DOCUMENT_ROOT", "saved document_root") and not os.path.isdir(root):
            raise ValueError(f"Document root folder not found: {root}")
    except Exception as error:
        _check(
            "Document root",
            False,
            str(error),
            fix_hint='Set an existing folder: neqsim --set-document-root "PATH" '
            "(or neqsim --reset-document-root)",
        )
        return
    _check(
        "Documents are read from",
        True,
        f"{root} and all subfolders ({_root_source_description(source)})",
    )


def check_git():
    """Check git status."""
    print("\n--- Git ---")
    try:
        result = subprocess.run(
            ["git", "rev-parse", "--abbrev-ref", "HEAD"],
            capture_output=True,
            text=True,
            timeout=5,
            cwd=PROJECT_ROOT,
        )
        if result.returncode == 0:
            branch = result.stdout.strip()
            _check("Git branch", True, branch)
        else:
            _check("Git", False, "Not a git repository")
    except FileNotFoundError:
        _check("Git", False, "git not found on PATH", fix_hint="Install git")
    except Exception as e:
        _check("Git", False, str(e))


# ══════════════════════════════════════════════════════════
# Main
# ══════════════════════════════════════════════════════════


def main(argv=None):
    """Run health checks and optional plugin toolkit refresh or diagnostics."""
    argv = sys.argv[1:] if argv is None else argv
    parser = argparse.ArgumentParser(description="Check your NeqSim environment.")
    parser.add_argument("--verbose", action="store_true")
    parser.add_argument(
        "--update",
        action="store_true",
        help="refresh the installed toolkit from the active NeqSim plugin",
    )
    parser.add_argument(
        "--plugin-root",
        metavar="PATH",
        help="select the NeqSim plugin root when refreshing its toolkit",
    )
    parser.add_argument("--skip-jar", action="store_true")
    parser.add_argument("--fix", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--host", choices=MCP_HOSTS, default="auto")
    parser.add_argument("--mcp-config", metavar="FILE", help="Active host configuration to inspect")
    args = parser.parse_args(argv)
    if args.plugin_root and not args.update:
        parser.error("--plugin-root requires --update")
    _results.clear()
    print("=" * 60)
    print("  NeqSim Doctor - Environment Diagnostic")
    print(
        "  Mode: {m}".format(
            m=(
                "toolkit (pip / agent plugin, no source checkout)"
                if TOOLKIT_MODE
                else f"workspace (source checkout at {PROJECT_ROOT})"
            )
        )
    )
    print("=" * 60)

    if args.update:
        update_plugin_toolkit(args.plugin_root)

    if "--verbose" in argv:
        _print_verbose_diagnostics()

    java_major = check_java()
    if TOOLKIT_MODE:
        # Build tooling is irrelevant here; what matters is that the packaged
        # engine, the MCP launcher, the CLI and the task/document folders work.
        check_packaged_jar()
        check_mcp_launcher(java_major, args.host, args.mcp_config)
        check_cli_on_path()
        check_task_root()
        check_report_template()
        check_document_root()
    else:
        if args.host != "auto" or args.mcp_config or _active_mcp_host():
            check_mcp_launcher(java_major, args.host, args.mcp_config)
        check_maven()
        if "--skip-jar" in argv:
            _warn(
                "JAR built",
                "Not checked (--skip-jar); build the JAR before simulations",
            )
        else:
            check_neqsim_jar()
        check_python_neqsim()
        check_cli_on_path()
        check_agent_files()
        check_cross_tool_files()
        check_devtools()
        check_task_root()
        check_report_template()
        check_document_root()
        check_git()

    # Summary
    passed = sum(1 for r in _results if r["passed"])
    failed = sum(1 for r in _results if not r["passed"])
    total = len(_results)

    print("\n" + "=" * 60)
    print(f"  Summary: {passed}/{total} checks passed")
    if failed > 0:
        print(f"  {failed} issue(s) found — see [!!] items above")
        print()
        print("  Quick fixes:")
        for r in _results:
            if not r["passed"] and r.get("fix_hint"):
                print("    - {name}: {hint}".format(name=r["name"], hint=r["fix_hint"]))
    else:
        print("  All checks passed! Environment is ready.")
    print("=" * 60)

    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
