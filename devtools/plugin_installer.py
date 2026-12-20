"""SessionStart hook: install this plugin's Python packages.

Targets: the bundled skills (editable, when this plugin ships a pyproject) and
any pinned requirement specs such as the NeqSim task-solving toolkit (vendored
under ${PLUGIN_ROOT}/toolkit, so no git clone is needed). Target interpreter, in
order: NEQSIM_PYTHON, then the first of a pinned build-time interpreter (if any), the
interpreter running this script, or a versioned python3.11-3.15 that is Python 3.11 or
newer. Never selects or creates an environment.

On Windows, local source trees are copied into persistent staging directories
under the user's home directory at
``.neqsim/plugin-install/<plugin>/sources/<version>/...`` before pip builds them.
This avoids MAX_PATH failures in deeply nested skill packages.

The install runs in a detached background process so the first chat prompt is
not delayed; progress is written under the user's home directory at
``.neqsim/plugin-install/<plugin>/install.log`` and a version stamp marks success.
Exits 0 on every path so the hook cannot block a chat session; stdout carries only
the JSON that VS Code parses.

When the plugin ships the NeqSim MCP server launcher, the hook also prefetches
the server jar in the background (``java servers/NeqsimMcpLauncher.java
--prefetch``): on the first session this overlaps the ~90 MB download with the
user's first prompt, and afterwards it fetches a newer release once a day so the
next server start is instant. Skipped when java is missing or the cache is fresh.

Skills may declare a silent background warm-up in ``session_warmup.json`` (for example
refreshing a shared sign-in token cache). The build collects them into one file and the
hook starts each detached once the packages are installed, throttled per module.

The launcher runs in Java source-launch mode and therefore needs a JDK 21+. A
Java 8 first on PATH (Oracle javapath, an old Software Center install) makes
``java NeqsimMcpLauncher.java`` fail before the launcher's own version check can
run, so the MCP server silently never starts and no ``neqsim_*`` tools appear.
The hook uses the shared standalone-JDK locator (NEQSIM_MCP_JAVA, JAVA_HOME,
PATH, supported install locations and Windows registry); bundled IDE runtimes
are excluded. It warns in chat when no suitable JDK exists, offers an explicit
user-consented JAVA_HOME configuration when one is found, and pins the
validated absolute java path into the VS Code user mcp.json when required.
"""

import hashlib
import json
import ntpath
import os
import re
import shlex
import shutil
import secrets
import subprocess
import sys
import tempfile
import time
from pathlib import Path

MIN_PYTHON = (3, 11)
PREFERRED_MINORS = (13, 12, 11, 14, 15)
PINNED_PYTHON = ""
EDITABLE_SELF = False
REQUIREMENTS = []
LIVE_REQUIREMENTS = ""
INTERNAL_REQUIREMENTS = "requirements-internal.txt"
VERIFY_IMPORTS = []
PREFETCH_MCP = False
WARMUP_FILE = ""
LOCK_MAX_AGE_S = 45 * 60
MCP_REFRESH_S = 24 * 3600
MCP_MIN_JAVA = 21
JAVA_EXE = "java.exe" if os.name == "nt" else "java"

# Slow proxies and flaky corporate networks time out the default 15 s pip read; a failed first
# install otherwise costs the user a whole session. Explicit user settings still win.
os.environ.setdefault("PIP_DEFAULT_TIMEOUT", "90")
os.environ.setdefault("PIP_RETRIES", "8")
os.environ.setdefault("PIP_DISABLE_PIP_VERSION_CHECK", "1")

root = Path(os.environ.get("PLUGIN_ROOT") or Path(__file__).resolve().parents[1])
plugin_name = json.loads((root / "plugin.json").read_text(encoding="utf-8")).get(
    "name", root.name
)
version = json.loads((root / "plugin.json").read_text(encoding="utf-8")).get(
    "version", ""
)
state = Path.home() / ".neqsim" / "plugin-install" / plugin_name
stamp = state / "installed_version"
lock = state / "install.lock"
log = state / "install.log"
registry = state / "skill-registry.json"
mcp_data = Path(os.environ.get("PLUGIN_DATA") or Path.home() / ".neqsim" / "mcp-server")
mcp_log = state / "mcp-prefetch.log"


# CREATE_NO_WINDOW: every console child (python, pip, java) must get a hidden console.
# Without it, a parent that has no console makes Windows pop up one window per child.
NO_WINDOW = 0x08000000 if os.name == "nt" else 0
IS_WINDOWS = os.name == "nt"


def detached(cmd, out=None):
    """Start ``cmd`` fully detached from the hook process (no window, survives exit)."""
    kwargs = dict(
        stdin=subprocess.DEVNULL,
        stdout=out or subprocess.DEVNULL,
        stderr=out or subprocess.DEVNULL,
        close_fds=True,
    )
    if os.name == "nt":
        # new process group + hidden console; no DETACHED_PROCESS, because a console-less worker
        # would open a visible window for every pip/python child it starts. Try to leave the
        # caller's job object too.
        flags = 0x00000200 | NO_WINDOW
        try:
            subprocess.Popen(cmd, creationflags=flags | 0x01000000, **kwargs)
            return
        except OSError:
            pass
        kwargs["creationflags"] = flags
    else:
        kwargs["start_new_session"] = True
    subprocess.Popen(cmd, **kwargs)


def mcp_needs_prefetch():
    """True when no server jar is cached or the daily release check is due."""
    if not PREFETCH_MCP or not (root / "servers" / "NeqsimMcpLauncher.java").exists():
        return False
    if os.environ.get("NEQSIM_MCP_JAR"):
        return False
    if not any(mcp_data.glob("neqsim-mcp-server-*-runner.jar")):
        return True
    marker = mcp_data / "latest-release.txt"
    if not marker.exists():
        return False  # pinned version, jar present: nothing to refresh
    try:
        checked_ms = int(marker.read_text(encoding="utf-8").split()[1])
    except (IndexError, ValueError, OSError):
        return True
    return time.time() * 1000 - checked_ms > MCP_REFRESH_S * 1000


def java_major(java, timeout=20):
    """Major version of the JDK that owns ``java`` (8, 21, ...), or None.

    Reads ``<jdk>/release`` beside ``bin/`` first (no process start), then falls
    back to ``java -version``. Handles legacy ``1.8.0_392`` and modern ``21.0.2``.
    """

    def parse(text):
        m = re.search(r"([0-9]+(?:\.[0-9]+)*)", text)
        if not m:
            return None
        parts = m.group(1).split(".")
        return int(parts[1]) if parts[0] == "1" and len(parts) > 1 else int(parts[0])

    try:
        release = Path(java).resolve().parent.parent / "release"
        if release.is_file():
            m = re.search(
                r'^JAVA_VERSION="?([^"\r\n]+)',
                release.read_text(encoding="utf-8", errors="ignore"),
                re.M,
            )
            if m:
                return parse(m.group(1))
    except OSError:
        pass
    try:
        r = subprocess.run(
            [str(java), "-version"],
            capture_output=True,
            text=True,
            timeout=timeout,
            creationflags=NO_WINDOW,
        )
        m = re.search(r'version "([^"]+)"', (r.stderr or "") + (r.stdout or ""))
        if m:
            return parse(m.group(1))
    except (OSError, subprocess.SubprocessError, ValueError):
        pass
    return None


def explicit_java_candidates():
    """Java homes the user chose: NEQSIM_MCP_JAVA, then JAVA_HOME."""
    explicit = os.environ.get("NEQSIM_MCP_JAVA")
    if explicit:
        p = Path(explicit).resolve()
        yield p if p.is_dir() else p.parent.parent
    jhome = os.environ.get("JAVA_HOME")
    if jhome:
        yield Path(jhome)


def _shared_java_locator():
    """Import the shared JDK discovery module bundled beside this installer."""
    import java_locator

    return java_locator


def find_mcp_java(installs=None, deadline=None):
    """Best JDK for the MCP launcher.

    Returns ``(java, major, path_java, path_major)``: the first explicit candidate
    (NEQSIM_MCP_JAVA, JAVA_HOME, PATH) that passes shared standalone-JDK
    validation, else the highest version among discovered JDKs; plus what a bare
    ``java`` on PATH resolves to (None when there is none).

    @param installs optional previously discovered JDK list
    @return selected java executable, its major, PATH java, and PATH major
    """
    from shutil import which

    locator = _shared_java_locator()
    path_java = which("java")
    candidates = (
        installs
        if installs is not None
        else locator.find_jdk_installs(min_major=MCP_MIN_JAVA, deadline=deadline)
    )
    path_home = Path(path_java).resolve().parent.parent if path_java else None
    path_install = next(
        (
            item
            for item in candidates
            if item.source == "PATH"
            or (path_home and Path(item.home).resolve() == path_home)
        ),
        None,
    )
    remaining = (
        20 if deadline is None else min(1.0, max(0.0, deadline - time.monotonic()))
    )
    path_major = (
        java_major(path_java, timeout=remaining) if path_java and remaining > 0 else None
    )
    if path_major is not None and path_major >= MCP_MIN_JAVA and (
        path_install is None or path_major != path_install.major
    ):
        path_major = None
    for home in explicit_java_candidates():
        install = next(
            (item for item in candidates if Path(item.home).resolve() == home.resolve()),
            None,
        )
        if install is not None:
            java = Path(install.home) / "bin" / JAVA_EXE
            return str(java), install.major, path_java, path_major
    if path_install is not None:
        return (
            str(Path(path_install.home) / "bin" / JAVA_EXE),
            path_install.major,
            path_java,
            path_major,
        )
    if not candidates:
        return None, None, path_java, path_major
    install = candidates[0]
    java = Path(install.home) / "bin" / JAVA_EXE
    return str(java), install.major, path_java, path_major


def vscode_user_mcp_files():
    """VS Code user ``mcp.json`` locations whose parent folder exists."""
    if os.name == "nt":
        base = Path(os.environ.get("APPDATA", str(Path.home() / "AppData" / "Roaming")))
        dirs = [base / "Code" / "User", base / "Code - Insiders" / "User"]
    elif sys.platform == "darwin":
        base = Path.home() / "Library" / "Application Support"
        dirs = [base / "Code" / "User", base / "Code - Insiders" / "User"]
    else:
        base = Path(os.environ.get("XDG_CONFIG_HOME", str(Path.home() / ".config")))
        dirs = [base / "Code" / "User", base / "Code - Insiders" / "User"]
    return [d / "mcp.json" for d in dirs if d.is_dir()]


def vscode_version():
    """Installed VS Code ``(major, minor)`` read from its package.json, or None when not found."""
    dirs = []
    askpass = os.environ.get("VSCODE_GIT_ASKPASS_NODE")
    if askpass:
        dirs.append(Path(askpass).parent / "resources" / "app")
    code = shutil.which("code")
    if code:
        try:
            dirs += [
                Path(code).resolve().parent.parent / "resources" / "app",
                Path(code).resolve().parent.parent,
            ]
        except OSError:
            pass
    if os.name == "nt":
        for var in ("LOCALAPPDATA", "ProgramFiles"):
            base = os.environ.get(var)
            if base:
                sub = "Programs" if var == "LOCALAPPDATA" else ""
                dirs.append(
                    Path(base) / sub / "Microsoft VS Code" / "resources" / "app"
                )
    elif sys.platform == "darwin":
        dirs.append(Path("/Applications/Visual Studio Code.app/Contents/Resources/app"))
    else:
        dirs += [
            Path("/usr/share/code/resources/app"),
            Path("/opt/visual-studio-code/resources/app"),
        ]
    # VS Code 1.14x system installs keep resources/app under <install>/<commit-hash>/.
    for d in list(dirs):
        try:
            base = (
                d.parent.parent
                if d.name == "app" and d.parent.name == "resources"
                else d
            )
            dirs += sorted(
                (p / "resources" / "app" for p in base.iterdir() if p.is_dir()),
                key=lambda p: p.stat().st_mtime if p.exists() else 0,
                reverse=True,
            )
        except OSError:
            pass
    for d in dirs:
        try:
            ver = json.loads((d / "package.json").read_text(encoding="utf-8")).get(
                "version", ""
            )
            parts = ver.split(".")
            return int(parts[0]), int(parts[1])
        except (OSError, ValueError, IndexError, AttributeError):
            continue
    return None


def vscode_expands_plugin_root():
    """True when VS Code resolves ``${PLUGIN_ROOT}`` in a plugin mcp.json itself (1.141+).

    Then the plugin's own ``neqsim`` server works and the user mcp.json workaround is
    unnecessary - and harmful: newer VS Code treats entries in the user mcp.json as legacy
    and nags the user to migrate them. ``NEQSIM_SKIP_USER_MCP=1`` forces the same opt-out.
    """
    if os.environ.get("NEQSIM_SKIP_USER_MCP", "").strip().lower() in (
        "1",
        "true",
        "yes",
    ):
        return True
    version = vscode_version()
    return version is not None and version >= (1, 141)


def ensure_mcp_entry(java, path_major, deadline=None):
    """Register / repair the plugin's ``neqsim`` server in the VS Code user mcp.json.

    VS Code (1.138, microsoft/vscode#336882) does not expand ``${PLUGIN_ROOT}`` in an
    Agent Plugins mcp.json, so the plugin's own server entry fails with "Could not
    find or load main class ${PLUGIN_ROOT}.servers..." and the only working entry is
    one with the launcher's absolute path. The installer writes it; this hook now
    does the same on every session so a marketplace install works without it.

    Per user mcp.json (folder must exist; JSONC with comments is skipped):
    - no ``neqsim`` server: add ``{type: stdio, command, args: [<abs launcher>]}``;
    - ours (args name NeqsimMcpLauncher.java): re-point the launcher when the recorded
      one no longer exists (plugin moved / reinstalled), and re-pin ``command`` when it
      cannot run the launcher - a bare ``java`` while PATH resolves below MCP_MIN_JAVA,
      or an absolute path that vanished / is too old (JDK upgrade renamed its folder);
    - a foreign ``neqsim`` server is never modified.
    ``command`` stays the portable bare ``java`` while PATH java is usable.
    Returns ``(created, patched)`` lists of file paths. Does nothing (``([], [])``) when
    VS Code 1.141+ expands the placeholder itself (see ``vscode_expands_plugin_root``).
    """
    if vscode_expands_plugin_root():
        return [], []
    launcher = str(root / "servers" / "NeqsimMcpLauncher.java")
    path_ok = path_major is not None and path_major >= MCP_MIN_JAVA
    created, patched = [], []
    for path in vscode_user_mcp_files():
        cfg = {}
        if path.is_file():
            try:
                cfg = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue  # JSONC with comments: leave it to the user / installer
            if not isinstance(cfg, dict):
                continue
        servers = cfg.get("servers") if isinstance(cfg.get("servers"), dict) else {}
        entry = servers.get("neqsim")
        changed = False
        if entry is None:
            servers["neqsim"] = {
                "type": "stdio",
                "command": "java" if path_ok else java,
                "args": [launcher],
            }
            created.append(str(path))
            changed = True
        elif isinstance(entry, dict) and "NeqsimMcpLauncher.java" in " ".join(
            str(a) for a in entry.get("args", [])
        ):
            args = [str(a) for a in entry.get("args", [])]
            recorded = next(a for a in args if a.endswith("NeqsimMcpLauncher.java"))
            if recorded != launcher and not Path(recorded).is_file():
                entry["args"] = [launcher if a == recorded else a for a in args]
                changed = True
            cmd = str(entry.get("command", "java"))
            bare = (
                Path(cmd).name.lower() in ("java", "java.exe")
                and os.sep not in cmd
                and "/" not in cmd
            )
            if bare:
                usable = path_ok
            elif Path(cmd).resolve() == Path(java).resolve():
                usable = True
            else:
                cmd_home = Path(cmd).resolve().parent.parent
                install = _shared_java_locator().inspect_jdk(
                    cmd_home, min_major=MCP_MIN_JAVA, deadline=deadline
                )
                usable = (
                    install is not None
                    and Path(cmd).is_file()
                    and Path(cmd).resolve()
                    == (Path(install.home) / "bin" / JAVA_EXE).resolve()
                )
            if not usable and Path(cmd) != Path(java):
                entry["command"] = java
                changed = True
            if changed:
                patched.append(str(path))
        if not changed:
            continue
        cfg["servers"] = servers
        cfg.setdefault("inputs", [])
        try:
            if path.is_file():
                path.with_suffix(".json.bak").write_bytes(path.read_bytes())
            path.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
        except OSError:
            if str(path) in created:
                created.remove(str(path))
            if str(path) in patched:
                patched.remove(str(path))
    return created, patched


def prefetch_mcp():
    """Kick off the launcher's --prefetch in the background; never raises.

    Returns ``(started, note)``: ``note`` is a chat-visible message about the MCP
    server setup (None when nothing needs the user's attention), independent of
    whether a prefetch ran.
    """
    deadline = time.monotonic() + 10
    installs = _shared_java_locator().find_jdk_installs(
        min_major=MCP_MIN_JAVA, deadline=deadline
    )
    java, major, path_java, path_major = find_mcp_java(
        installs=installs, deadline=deadline
    )
    note = None
    if java is None:
        found = (
            "java on PATH is {} at {}".format(
                "Java {}".format(path_major)
                if path_major is not None
                else "not a validated JDK",
                path_java,
            )
            if path_java
            else "no java on PATH or JAVA_HOME"
        )
        note = (
            "NeqSim MCP server cannot start: it needs a JDK {}+ and {}. The neqsim_* tools will "
            "not appear until one is installed (Windows: `winget install EclipseAdoptium.Temurin.{}.JDK` "
            "or AccessIT; portable: unzip a Temurin JDK and set NEQSIM_MCP_JAVA to its folder), then "
            "start a new chat."
        ).format(MCP_MIN_JAVA, found, MCP_MIN_JAVA)
        if time.monotonic() >= deadline:
            note += (
                " JDK discovery reached its startup time limit;"
                " run `neqsim java` for a full search."
            )
    else:
        created, patched = ensure_mcp_entry(java, path_major, deadline=deadline)
        shadow = (
            "java on PATH is {} ({})".format(
                "Java {}".format(path_major)
                if path_major is not None
                else "not a validated JDK",
                path_java,
            )
            if path_java
            else "no java on PATH"
        )
        if created:
            note = (
                "NeqSim MCP server registered in {} (absolute launcher path; VS Code does not expand "
                "${{PLUGIN_ROOT}} for plugins, so the plugin's own 'neqsim' entry stays in error - ignore it)"
            ).format(", ".join(created))
            if not (path_major is not None and path_major >= MCP_MIN_JAVA):
                note += ", using the JDK {} at {} because {}".format(
                    major, java, shadow
                )
            note += ". Start a new chat (or Developer: Reload Window) for the neqsim_* tools to appear."
        elif patched:
            note = (
                "NeqSim MCP server: {}, so the 'neqsim' server in {} was pinned to the JDK {} at "
                "{}. Start a new chat (or Developer: Reload Window) for the neqsim_* tools to appear."
            ).format(shadow, ", ".join(patched), major, java)
        elif (
            path_major is None or path_major < MCP_MIN_JAVA
        ) and vscode_expands_plugin_root():
            entry = {
                "servers": {
                    "neqsim-standalone": {
                        "type": "stdio",
                        "command": java,
                        "args": [str(root / "servers" / "NeqsimMcpLauncher.java")],
                    }
                }
            }
            note = (
                "NeqSim MCP server: {}; the plugin's bare java cannot use the selected JDK. "
                "Add this server to your VS Code user mcp.json (merge it with existing servers), "
                "then start a new chat: {}"
            ).format(shadow, json.dumps(entry))
        elif path_major is None or path_major < MCP_MIN_JAVA:
            note = (
                "NeqSim MCP server: {}; a JDK {} exists at {}. If the neqsim_* tools are missing, "
                "start a new chat."
            ).format(shadow, major, java)
    java_home = os.environ.get("JAVA_HOME", "").strip()
    if not java_home and installs:
        candidate_text = "; ".join(
            "Java {} at {} [{}]".format(item.major, item.home, item.source)
            for item in installs
        )
        selected_home = str(Path(java).parent.parent) if java else installs[0].home
        offer = (
            "JAVA_HOME is unset. Standalone JDK candidates: {}. Selected for NeqSim MCP: "
            "{}. No environment setting was changed. If you want JAVA_HOME saved, ask "
            "/neqsim-setup; it will ask for your confirmation before running "
            "`neqsim java --set-user-home \"{}\"`. Fully restart VS Code/Copilot after saving."
        ).format(candidate_text, selected_home, selected_home)
        note = (note + " " if note else "") + offer
    elif java_home and time.monotonic() < deadline and not any(
        os.path.normcase(os.path.abspath(java_home))
        == os.path.normcase(os.path.abspath(item.home))
        for item in installs
    ):
        warning = (
            "JAVA_HOME is set to {}, but it is not a validated standalone JDK {}+; "
            "the existing value was not changed."
        ).format(java_home, MCP_MIN_JAVA)
        note = (note + " " if note else "") + warning
    try:
        state.mkdir(parents=True, exist_ok=True)
        with open(str(mcp_log), "a", encoding="utf-8") as out:
            out.write(
                "== {} java: {}\n".format(
                    time.strftime("%Y-%m-%d %H:%M:%S"),
                    (
                        "{} (Java {})".format(java, major)
                        if java
                        else "NONE >= {}".format(MCP_MIN_JAVA)
                    ),
                )
            )
            if note:
                out.write("== {}\n".format(note))
    except OSError:
        pass
    if java is None or not mcp_needs_prefetch():
        return False, note
    try:
        out = open(str(mcp_log), "a", encoding="utf-8")
        out.write("== {} prefetch\n".format(time.strftime("%Y-%m-%d %H:%M:%S")))
        out.flush()
        detached(
            [
                java,
                str(root / "servers" / "NeqsimMcpLauncher.java"),
                "--root",
                str(root),
                "--data",
                str(mcp_data),
                "--prefetch",
            ],
            out,
        )
        return True, note
    except OSError:
        return False, note


def python_version(python):
    """Return (major, minor) of an interpreter, or None when it cannot be run."""
    try:
        if Path(python).resolve() == Path(sys.executable).resolve():
            return sys.version_info[0], sys.version_info[1]
        res = subprocess.run(
            [
                python,
                "-c",
                "import sys; print(sys.version_info[0], sys.version_info[1])",
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            timeout=30,
            universal_newlines=True,
            creationflags=NO_WINDOW,
        )
        major, minor = res.stdout.split()[:2]
        return int(major), int(minor)
    except (OSError, ValueError, subprocess.SubprocessError):
        return None


def alternate_pythons():
    """Versioned interpreters to try when the default one is older than MIN_PYTHON."""
    for minor in PREFERRED_MINORS:
        found = shutil.which("python3.{}".format(minor))
        if found:
            yield found
        if os.name == "nt" and shutil.which("py"):
            try:
                res = subprocess.run(
                    [
                        "py",
                        "-3.{}".format(minor),
                        "-c",
                        "import sys; print(sys.executable)",
                    ],
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                    timeout=30,
                    universal_newlines=True,
                    creationflags=NO_WINDOW,
                )
            except (OSError, subprocess.SubprocessError):
                continue
            exe = res.stdout.strip()
            if res.returncode == 0 and exe:
                yield exe


def pick_python():
    """NEQSIM_PYTHON if set, else the first interpreter that is at least MIN_PYTHON.

    The default interpreter (``py -3``, ``python3``) can be older than the toolkit
    supports, so versioned interpreters are tried before falling back to it; the
    install log then shows the real pip error instead of a silent no-op.
    """
    explicit = os.environ.get("NEQSIM_PYTHON")
    if explicit and Path(explicit).exists():
        return explicit
    first = None
    for cand in (PINNED_PYTHON, sys.executable):
        if cand and Path(cand).exists():
            first = first or cand
            found = python_version(cand)
            if found and found >= MIN_PYTHON:
                return cand
    for cand in alternate_pythons():
        found = python_version(cand)
        if found and found >= MIN_PYTHON:
            return cand
    return first


def targets():
    for req in REQUIREMENTS:
        target = req.replace("${PLUGIN_ROOT}", str(root))
        if IS_WINDOWS and req == "${PLUGIN_ROOT}/toolkit":
            target = str(staged_source(root / "toolkit", "toolkit"))
        yield target


def windows_long_path(path, is_windows=None):
    """Return a Windows extended-length path for filesystem operations."""
    value = os.fspath(path)
    if is_windows is None:
        is_windows = IS_WINDOWS
    if not is_windows:
        return value
    value = ntpath.abspath(value)
    slash = chr(92)
    prefix = slash * 2 + "?" + slash
    if value.startswith(prefix):
        return value
    if value.startswith(slash * 2):
        return prefix + "UNC" + slash + value[2:]
    return prefix + value


def copy_source_tree(source, destination, project=False):
    """Copy build inputs from a potentially deep plugin path."""
    source = Path(source)
    destination = Path(destination)
    if not project:
        shutil.copytree(windows_long_path(source), str(destination))
        return
    destination.mkdir(parents=True)
    shutil.copytree(windows_long_path(source / "skills"), str(destination / "skills"))
    for filename in ("setup.py", "pyproject.toml", "README.md"):
        shutil.copy2(windows_long_path(source / filename), str(destination / filename))


def source_identity():
    """Share built releases across hosts, while keeping editable or unverified sources local."""
    location = str(root.resolve())
    try:
        manifest = json.loads((root / "BUILD_MANIFEST.json").read_text(encoding="utf-8"))
        digest = manifest.get("content_sha256") if isinstance(manifest, dict) else None
    except (OSError, ValueError):
        digest = None
    if isinstance(digest, str) and re.fullmatch(r"[0-9a-f]{64}", digest):
        return location + "\n" + digest if EDITABLE_SELF else digest
    return location


def staging_id():
    """Keep Windows staging paths short while using the same identity as the stamp."""
    return hashlib.sha256(source_identity().encode("utf-8")).hexdigest()[:12]


def staged_source(source, name, project=False):
    """Stage build inputs under a stable, short per-user path on Windows."""
    source = Path(source)
    if not IS_WINDOWS:
        return source
    destination = state / "sources" / version / staging_id() / name
    if destination.is_dir():
        return destination
    destination.parent.mkdir(parents=True, exist_ok=True)
    staging = destination.with_name(destination.name + ".staging-v2")
    complete = staging / ".neqsim-source-complete"
    if complete.is_file():
        return staging
    if staging.exists():
        shutil.rmtree(staging)
    copy_source_tree(source, staging, project=project)
    for attempt in range(5):
        try:
            staging.rename(destination)
            return destination
        except PermissionError as exc:
            if attempt == 4:
                with open(str(log), "a", encoding="utf-8") as out:
                    out.write(
                        "== staging rename failed after 5 attempts; using completed "
                        "staging tree {}: {}\n".format(staging, exc)
                    )
                complete.touch()
                return staging
            time.sleep(min(0.2 * (2**attempt), 1.0))


def stamp_text(python):
    """Include the build, version and interpreter that owns the installed packages."""
    # Virtualenvs can have symlinks to the same base interpreter.
    executable = os.path.normcase(os.path.abspath(python))
    return "\n".join((version, executable, source_identity()))


def stamp_matches(python):
    """Read the success stamp once, tolerating concurrent invalidation."""
    try:
        return stamp.read_text(encoding="utf-8") == stamp_text(python)
    except FileNotFoundError:
        return False


def runtime_context(python, ready):
    """Give plugin-only sessions usable commands without assuming a source checkout."""
    if not python:
        return (
            "NeqSim plugin-only runtime: Python is unavailable; do not run toolkit "
            "commands until setup succeeds. Use available MCP tools for calculations."
        )
    quoted = (
        "& '" + python.replace("'", "''") + "'"
        if os.name == "nt"
        else shlex.quote(python)
    )
    command = quoted + " -m neqsim_cli"
    status = (
        "NeqSim plugin-only runtime ({}): plugin root={}; Python={}; "
        "Python package setup={}; install log={}. "
        "If setup is pending or failed, inspect the log and run /neqsim-setup; "
        "do not claim the toolkit is ready. Enterprise access still requires the "
        "user's own permissions; never treat installed packages as access grants.".format(
            plugin_name, root, python, "verified" if ready else "pending or failed", log
        )
    )
    script = str(root / "scripts" / "install_skill_packages.py")
    quoted_script = (
        "'" + script.replace("'", "''") + "'"
        if os.name == "nt"
        else shlex.quote(script)
    )
    status += (
        " Before running a skill's Python, look up its interpreter with `{} {} "
        "--skill-python <plugin>:<skill-name>` (omit the plugin prefix only when "
        "unambiguous). Use the returned absolute path, quoted, for every Python "
        "command. If a parent solve already supplied an executable, compare it with "
        "the lookup and report any mismatch before running the skill. If lookup fails or setup is "
        "pending, inspect the reported registry and install log rather than guessing.".format(
            quoted, quoted_script
        )
    )
    if plugin_name != "neqsim":
        return status
    return (
        status + " For a Python solve, pass the session or selected absolute executable to solve-python "
        "and pass its ready python path to every delegated agent. Do not invoke "
        "configurePythonEnvironment for discovery. Use available NeqSim MCP tools first for one-off calculations. "
        "For task folders, runner and reports use `{} <arguments>`; do not assume "
        "the neqsim executable is on PATH. In agent/skill recipes, replace "
        "`devtools/NAME.py` with the installed module using this interpreter "
        "(`-m NAME`); load skills by name instead of reading .github/skills paths. "
        "No source checkout, Maven, uv or git clone is required for normal use. "
        "Do not run checkout-only build/CI scripts or try to edit installed plugin files.".format(
            command
        )
    )


def pip_install(python, req, out):
    """pip install one requirement, preferring a bundled ${PLUGIN_ROOT}/wheels folder.

    The offline bundle ships a wheelhouse (toolkit wheel + dependencies); try it
    first with --no-index so an unzipped folder installs without PyPI, then fall
    back to the normal index. A local-directory requirement is installed by its
    distribution name from the wheelhouse, so nothing has to be built offline.
    """
    wheels = root / "wheels"
    if wheels.is_dir() and any(wheels.glob("*.whl")):
        target = req
        pyproject = Path(req) / "pyproject.toml"
        if pyproject.is_file():
            import re

            m = re.search(
                r'^name\s*=\s*["\']([^"\']+)',
                pyproject.read_text(encoding="utf-8"),
                re.M,
            )
            if m:
                target = m.group(1)
        rc = subprocess.run(
            [
                python,
                "-m",
                "pip",
                "install",
                "--no-index",
                "--find-links",
                str(wheels),
                target,
            ],
            stdout=out,
            stderr=out,
            check=False,
            creationflags=NO_WINDOW,
        ).returncode
        if rc == 0:
            return True
        out.write(
            "== wheelhouse install failed (rc={}); retrying against the package index\n".format(
                rc
            )
        )
        out.flush()
    return (
        subprocess.run(
            [python, "-m", "pip", "install", req],
            stdout=out,
            stderr=out,
            check=False,
            creationflags=NO_WINDOW,
        ).returncode
        == 0
    )


def install_live_requirements(python, out):
    """Install the bundled skills' live-path dependencies (API clients, SSO libraries).

    The skills themselves are installed editable with --no-deps because each one
    declares its runtime clients as optional extras; this file is the builder's
    aggregate of those extras. Best effort: one pip call for the whole file
    (wheelhouse first when bundled), then line by line so a single unavailable
    package does not block the rest. Failures are logged, never fatal - the skill
    packages stay importable, only their live path needs the missing package.
    Returns the requirement lines that could not be installed.
    """
    if not LIVE_REQUIREMENTS:
        return []
    req_file = root / LIVE_REQUIREMENTS
    if not req_file.is_file():
        return []
    reqs = [l.strip() for l in req_file.read_text(encoding="utf-8").splitlines()]
    reqs = [l for l in reqs if l and not l.startswith("#")]
    if not reqs:
        return []
    out.write(
        "== {} live dependencies ({} requirements) from {}\n".format(
            time.strftime("%Y-%m-%d %H:%M:%S"), len(reqs), req_file
        )
    )
    out.flush()
    base = [python, "-m", "pip", "install", "--disable-pip-version-check"]
    wheels = root / "wheels"
    if wheels.is_dir() and any(wheels.glob("*.whl")):
        if (
            subprocess.run(
                base + ["--no-index", "--find-links", str(wheels), "-r", str(req_file)],
                stdout=out,
                stderr=out,
                check=False,
                creationflags=NO_WINDOW,
            ).returncode
            == 0
        ):
            out.write(
                "== live dependencies: all {} installed from the bundled wheelhouse\n".format(
                    len(reqs)
                )
            )
            return []
        out.write(
            "== wheelhouse install of live dependencies failed; retrying against the package index\n"
        )
        out.flush()
    if (
        subprocess.run(
            base + ["-r", str(req_file)],
            stdout=out,
            stderr=out,
            check=False,
            creationflags=NO_WINDOW,
        ).returncode
        == 0
    ):
        out.write("== live dependencies: all {} installed\n".format(len(reqs)))
        return []
    out.write("== bulk install failed; installing live dependencies one by one\n")
    out.flush()
    failed = []
    for req in reqs:
        if (
            subprocess.run(
                base + [req],
                stdout=out,
                stderr=out,
                check=False,
                creationflags=NO_WINDOW,
            ).returncode
            != 0
        ):
            failed.append(req)
    out.write(
        "== live dependencies: {} installed, {} failed{}\n".format(
            len(reqs) - len(failed),
            len(failed),
            ": " + ", ".join(failed) if failed else "",
        )
    )
    return failed


def install_internal_requirements(python, out):
    """Install packages that live in private repositories (``name @ <git url>``).

    They are not on the public index: a bare name there is an unrelated, or hostile,
    package. Each one is installed from its own URL and git is never allowed to prompt,
    so missing git, missing cached credentials or no repository access just skips it
    (logged). Never affects the install status. Returns the names that were skipped.
    """
    req_file = root / INTERNAL_REQUIREMENTS
    if not req_file.is_file():
        return []
    reqs = [l.strip() for l in req_file.read_text(encoding="utf-8").splitlines()]
    reqs = [l for l in reqs if l and not l.startswith("#")]
    if not reqs:
        return []
    out.write(
        "== {} internal dependencies ({} from private repositories)\n".format(
            time.strftime("%Y-%m-%d %H:%M:%S"), len(reqs)
        )
    )
    out.flush()
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="never")
    skipped = []
    for req in reqs:
        try:
            rc = subprocess.run(
                [python, "-m", "pip", "install", "--disable-pip-version-check", req],
                stdout=out,
                stderr=out,
                check=False,
                env=env,
                timeout=300,
                creationflags=NO_WINDOW,
            ).returncode
        except (OSError, subprocess.SubprocessError):
            rc = 1
        if rc != 0:
            skipped.append(req.split("@")[0].strip())
    out.write(
        "== internal dependencies: {} installed, {} skipped{}\n".format(
            len(reqs) - len(skipped),
            len(skipped),
            (
                " ({}; needs git and access to the private repository)".format(
                    ", ".join(skipped)
                )
                if skipped
                else ""
            ),
        )
    )
    return skipped


def skill_packages():
    """Top-level import names of the bundled skills (``skills/**/src/<pkg>/__init__.py``)."""
    names = set()
    for init in package_source_root().glob("skills/**/src/*/__init__.py"):
        names.add(init.parent.name)
    return sorted(names)


def package_source_root():
    """Use the staged source for package discovery after a Windows installation."""
    staged = state / "sources" / version / staging_id() / "project"
    if staged.is_dir():
        return staged
    staging = staged.with_name(staged.name + ".staging-v2")
    complete = staging / ".neqsim-source-complete"
    return staging if complete.is_file() else root


def skill_package_map(plugin_root=None):
    """Map shipped skill names to their top-level Python packages."""
    if plugin_root is None:
        plugin_root = root
    skills = {}
    skills_root = Path(windows_long_path(plugin_root / "skills"))
    for manifest in skills_root.rglob("SKILL.md"):
        skill = manifest.parent
        packages = sorted(p.parent.name for p in (skill / "src").glob("*/__init__.py"))
        skills[skill.name] = packages
    return skills


def skill_runtime_map(plugin_root=None):
    """Load each skill's packages and transitive mandatory requirements."""
    if plugin_root is None:
        plugin_root = root
    expected_packages = skill_package_map(plugin_root)
    runtime_file = Path(plugin_root) / "skill-runtime-checks.json"
    try:
        data = json.loads(runtime_file.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return {
            name: {
                "packages": packages,
                "requirements": [],
                "required_skills": [],
                "missing_skills": [],
            }
            for name, packages in expected_packages.items()
        }
    skills = data["skills"]
    if data["schema_version"] != 2 or not isinstance(skills, dict):
        raise ValueError("invalid skill runtime-check manifest")
    if set(skills) != set(expected_packages):
        raise ValueError("skill runtime-check manifest does not match bundled skills")
    checks = {}
    for name, entry in skills.items():
        if not isinstance(entry, dict):
            raise ValueError("skill runtime-check entry must be an object")
        packages = entry["packages"]
        requirements = entry["requirements"]
        required_skills = entry["required_skills"]
        missing_skills = entry["missing_skills"]
        if (
            not isinstance(packages, list)
            or not all(isinstance(item, str) for item in packages)
            or not isinstance(requirements, list)
            or not all(isinstance(item, str) for item in requirements)
            or not isinstance(required_skills, list)
            or not all(isinstance(item, str) for item in required_skills)
            or not isinstance(missing_skills, list)
            or not all(isinstance(item, str) for item in missing_skills)
        ):
            raise ValueError("skill runtime-check fields must be lists of strings")
        checks[name] = {
            "packages": packages,
            "requirements": requirements,
            "required_skills": required_skills,
            "missing_skills": missing_skills,
        }
    return checks


def canonical_python(python):
    """Return a case-normalized absolute interpreter path for identity comparisons."""
    return os.path.normcase(os.path.abspath(python))


def requirement_distribution_keys(requirements):
    """Return normalized distribution names for valid requirement specifications."""
    keys = set()
    for spec in requirements:
        match = re.match(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)", spec)
        if match:
            keys.add("distribution:" + re.sub(r"[-_.]+", "-", match.group(1)).lower())
    return keys


def bundled_skill_distributions(plugin_root=None):
    """Map bundled distributions to their top-level import packages."""
    plugin_root = Path(windows_long_path(Path(plugin_root or root)))
    marketplace_root = Path(windows_long_path(plugin_root.parent))
    distributions = {}
    try:
        plugin_roots = [plugin_root]
        plugin_roots.extend(
            candidate
            for candidate in marketplace_root.iterdir()
            if candidate != plugin_root
            and candidate.is_dir()
            and (candidate / "plugin.json").is_file()
        )
    except OSError as exc:
        raise OSError(
            "Unable to inspect sibling marketplace plugins for bundled skill "
            "distributions: {}".format(exc)
        ) from exc

    for bundled_root in plugin_roots:
        skills_root = Path(windows_long_path(bundled_root / "skills"))
        for manifest in skills_root.rglob("SKILL.md"):
            pyproject = manifest.with_name("pyproject.toml")
            if not pyproject.is_file():
                continue
            text = pyproject.read_text(encoding="utf-8")
            project = re.search(
                r"^\[project\]\s*$(.*?)(?=^\[|\Z)", text, re.DOTALL | re.MULTILINE
            )
            if project:
                name = re.search(
                    r"^\s*name\s*=\s*[\"']([^\"']+)[\"']",
                    project.group(1),
                    re.MULTILINE,
                )
                if name:
                    packages = {
                        path.parent.name
                        for path in (manifest.parent / "src").glob("*/__init__.py")
                    }
                    for key in requirement_distribution_keys([name.group(1)]):
                        distributions.setdefault(key, set()).update(packages)
    return {key: sorted(packages) for key, packages in distributions.items()}


def write_skill_registry(python, status, failed_packages=()):
    """Atomically publish this plugin's local, interpreter-specific skill status."""
    failed = set(failed_packages)
    entries = {}
    for name, checks in skill_runtime_map().items():
        packages = checks["packages"]
        requirements = checks["requirements"]
        entry_status = status
        if status == "ready" and (
            failed.intersection(packages)
            or failed.intersection(requirement_distribution_keys(requirements))
            or checks["missing_skills"]
            or (not packages and failed.intersection(VERIFY_IMPORTS))
        ):
            entry_status = "failed"
        entries[name] = {
            "interpreter": canonical_python(python) if python else None,
            "status": entry_status,
            "packages": packages,
            "requirements": requirements,
            "required_skills": checks["required_skills"],
            "missing_skills": checks["missing_skills"],
        }
    data = {
        "schema_version": 2,
        "plugin": plugin_name,
        "version": version,
        "plugin_root": str(root.absolute()),
        "status": status,
        "skills": entries,
    }
    state.mkdir(parents=True, exist_ok=True)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w", encoding="utf-8", dir=str(state), delete=False
        ) as out:
            temporary = out.name
            json.dump(data, out, indent=2)
            out.write("\n")
        os.replace(temporary, str(registry))
    finally:
        if temporary and os.path.exists(temporary):
            os.unlink(temporary)


def worker_is_active(path):
    """Check worker age with one stat, allowing normal concurrent cleanup."""
    try:
        return time.time() - path.stat().st_mtime < LOCK_MAX_AGE_S
    except FileNotFoundError:
        return False


def current_worker_token():
    """Return the token currently recorded in this plugin's worker lock."""
    try:
        contents = lock.read_text(encoding="utf-8").split()
    except (OSError, ValueError):
        return None
    return contents[0] if contents else None


def owns_worker_lock(token):
    """Whether this worker still owns the readiness lock."""
    return bool(token and current_worker_token() == token)


def set_worker_lock_phase(token, phase):
    """Update the lock phase only while the caller still owns it."""
    if not owns_worker_lock(token):
        return False
    lock.write_text("{} {}".format(token, phase), encoding="utf-8")
    return True


def release_worker_lock(token):
    """Remove the readiness lock only if it still belongs to this worker."""
    if owns_worker_lock(token):
        try:
            lock.unlink()
        except FileNotFoundError:
            pass


def worker_token_from_args():
    """Read the explicit lock token passed to a detached worker."""
    try:
        index = sys.argv.index("--lock-token")
        return sys.argv[index + 1]
    except (ValueError, IndexError):
        return None


def claim_worker_lock(phase):
    """Atomically claim the readiness lock, reclaiming an expired worker record."""
    state.mkdir(parents=True, exist_ok=True)
    while True:
        token = secrets.token_hex(16)
        try:
            fd = os.open(str(lock), os.O_CREAT | os.O_EXCL | os.O_WRONLY)
        except FileExistsError:
            if worker_is_active(lock):
                return None
            try:
                lock.unlink()
            except FileNotFoundError:
                continue
            except OSError:
                return None
            continue
        try:
            os.write(fd, "{} {}".format(token, phase).encode("ascii"))
        except OSError:
            try:
                lock.unlink()
            except OSError:
                pass
            raise
        finally:
            os.close(fd)
        return token


def registry_matches(python):
    """Whether a completed registry reflects this plugin and interpreter."""
    try:
        data = json.loads(registry.read_text(encoding="utf-8"))
        skills = data["skills"]
        expected_checks = skill_runtime_map()
        return (
            isinstance(skills, dict)
            and data["schema_version"] == 2
            and data["version"] == version
            and data["plugin"] == plugin_name
            and data["plugin_root"] == str(root.absolute())
            and data["status"] == "ready"
            and set(skills) == set(expected_checks)
            and all(
                entry["interpreter"] == canonical_python(python)
                and entry["status"] in ("ready", "failed")
                and entry["packages"] == expected_checks[name]["packages"]
                and entry["requirements"] == expected_checks[name]["requirements"]
                and entry["required_skills"]
                == expected_checks[name]["required_skills"]
                and entry["missing_skills"] == expected_checks[name]["missing_skills"]
                for name, entry in skills.items()
            )
        )
    except (OSError, ValueError, KeyError, TypeError):
        return False


def lookup_skill_python(query):
    """Print the verified interpreter for a uniquely identified installed skill."""
    prefix, separator, name = query.partition(":")
    plugin = prefix if separator else None
    name = name if separator else prefix
    matches = []
    for path in sorted(state.parent.glob("*/skill-registry.json")):
        if plugin and path.parent.name != plugin:
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            owner = data["plugin"]
            if not isinstance(owner, str) or not owner:
                raise ValueError("invalid plugin name")
            if owner != path.parent.name:
                raise ValueError("plugin name does not match registry directory")
            skills = data["skills"]
            if not isinstance(skills, dict):
                raise ValueError("skills must be an object")
            if name in skills:
                entry = skills[name]
                if not isinstance(entry, dict):
                    raise ValueError("skill entry must be an object")
                matches.append((data, entry, path))
        except (OSError, ValueError, KeyError, TypeError) as exc:
            print(
                "Cannot read skill registry {}: {}".format(path, exc), file=sys.stderr
            )
            return 1
    if not matches:
        print(
            "Skill {!r} not found in {}. Run the plugin installer.".format(
                query, state.parent
            ),
            file=sys.stderr,
        )
        return 1
    if len(matches) != 1:
        print(
            "Skill {!r} is ambiguous; use plugin:skill ({}).".format(
                query, ", ".join(item[0]["plugin"] for item in matches)
            ),
            file=sys.stderr,
        )
        return 1
    data, entry, path = matches[0]
    owner = data["plugin"]
    try:
        python = entry["interpreter"]
        plugin_root = Path(data["plugin_root"])
        manifest = json.loads((plugin_root / "plugin.json").read_text(encoding="utf-8"))
        runtime_checks = skill_runtime_map(plugin_root)
        worker_lock = path.parent / "install.lock"
        busy = worker_is_active(worker_lock)
        selected_python = os.environ.get("NEQSIM_PYTHON")
        valid = (
            data["schema_version"] == 2
            and manifest["name"] == owner
            and manifest["version"] == data["version"]
            and (
                owner != plugin_name
                or (
                    data["plugin_root"] == str(root.absolute())
                    and data["version"] == version
                )
            )
            and not busy
            and not worker_is_active(path.parent.parent / "pip.lock")
            and entry["status"] == "ready"
            and python
            and name in runtime_checks
            and entry["packages"] == runtime_checks[name]["packages"]
            and entry["requirements"] == runtime_checks[name]["requirements"]
            and entry["required_skills"] == runtime_checks[name]["required_skills"]
            and entry["missing_skills"] == runtime_checks[name]["missing_skills"]
            and not runtime_checks[name]["missing_skills"]
            and (
                not selected_python
                or canonical_python(python) == canonical_python(selected_python)
            )
            and Path(python).is_file()
            and os.access(python, os.X_OK)
        )
    except (OSError, ValueError, KeyError, TypeError):
        valid = False
    if not valid:
        print(
            "Skill {}:{} cannot be used (status {}, installation busy or stale, "
            "or interpreter unavailable); see {} and {}.".format(
                owner,
                name,
                entry.get("status", "invalid"),
                path,
                path.parent / "install.log",
            ),
            file=sys.stderr,
        )
        return 1
    print(python)
    return 0


def import_check(python, out):
    """Verify skill imports and mandatory distribution requirements, logging failures.

    Skill distributions bundled by this or a sibling marketplace plugin are installed
    through aggregate editable projects, not as separate distributions.

    VERIFY_IMPORTS covers a plugin (the core one) that ships no skill packages but
    still pip-installs a real Python API, such as ``neqsim``, so the same after-
    install confirmation applies to it.

    This is the line /neqsim-setup reads to tell a healthy plugin install from one
    whose packages or mandatory dependencies are missing:
    ``IMPORT_OK=<n> IMPORT_FAILED=<m>`` followed by one ``FAILED`` line per failure.
    """
    checks = skill_runtime_map()
    packages = set(VERIFY_IMPORTS)
    requirements = set()
    missing_skills = set()
    for entry in checks.values():
        packages.update(entry["packages"])
        requirements.update(entry["requirements"])
        missing_skills.update(entry["missing_skills"])
    imports = sorted(packages | set(skill_packages()))
    bundled_distributions = bundled_skill_distributions()
    requirements = sorted(requirements, key=str.lower)
    if not imports and not requirements and not missing_skills:
        return True, set()
    code = (
        "import importlib, json, platform, sys\n"
        "packages = json.loads(sys.argv[1])\n"
        "requirements = json.loads(sys.argv[2])\n"
        "missing_skills = json.loads(sys.argv[3])\n"
        "bundled_distributions = json.loads(sys.argv[4])\n"
        "bad = []\n"
        "for name in packages:\n"
        "    try:\n"
        "        if name == 'neqsim':\n"
        "            from java_locator import ensure_java_home\n"
        "            ensure_java_home()\n"
        "        importlib.import_module(name)\n"
        "    except Exception as exc:\n"
        "        bad.append('%s (%s: %s)' % (name, type(exc).__name__, exc))\n"
        "if requirements:\n"
        "    try:\n"
        "        from pip._vendor.packaging.requirements import InvalidRequirement, Requirement\n"
        "    except ImportError:\n"
        "        from packaging.requirements import InvalidRequirement, Requirement\n"
        "    from importlib import metadata\n"
        "    checked = 0\n"
        "    for spec in requirements:\n"
        "        try:\n"
        "            req = Requirement(spec)\n"
        "        except InvalidRequirement:\n"
        "            print('  WARNING invalid requirement %r; not checked' % spec)\n"
        "            continue\n"
        "        name = __import__('re').sub(r'[-_.]+', '-', req.name).lower()\n"
        "        if req.marker and not req.marker.evaluate():\n"
        "            continue\n"
        "        checked += 1\n"
        "        bundled = bundled_distributions.get('distribution:' + name, [])\n"
        "        if bundled:\n"
        "            errors = []\n"
        "            for package in bundled:\n"
        "                try:\n"
        "                    importlib.import_module(package)\n"
        "                except Exception as exc:\n"
        "                    errors.append('%s: %s: %s' % (package, type(exc).__name__, exc))\n"
        "            if errors:\n"
        "                bad.append('distribution:%s (bundled imports failed: %s)' % (name, '; '.join(errors)))\n"
        "            continue\n"
        "        if req.name.lower() == 'python':\n"
        "            installed = platform.python_version()\n"
        "        else:\n"
        "            try:\n"
        "                installed = metadata.distribution(req.name).version\n"
        "            except metadata.PackageNotFoundError:\n"
        "                installed = None\n"
        "        if installed is None or (req.specifier and not req.specifier.contains(installed, prereleases=True)):\n"
        "            name = __import__('re').sub(r'[-_.]+', '-', req.name).lower()\n"
        "            bad.append('distribution:%s (missing or incompatible: %s)' % (name, spec))\n"
        "else:\n"
        "    checked = 0\n"
        "for name in missing_skills:\n"
        "    bad.append('skill:%s (required skill is not bundled)' % name)\n"
        "total = len(packages) + checked + len(missing_skills)\n"
        "print('IMPORT_OK=%d IMPORT_FAILED=%d' % (total - len(bad), len(bad)))\n"
        "for line in bad:\n"
        "    print('  FAILED ' + line)\n"
        "sys.exit(1 if bad else 0)\n"
    )
    out.write(
        "== {} runtime check of {} import packages, {} requirements, and {} unresolved skills\n".format(
            time.strftime("%Y-%m-%d %H:%M:%S"),
            len(imports),
            len(requirements),
            len(missing_skills),
        )
    )
    out.flush()
    result = subprocess.run(
        [
            python,
            "-c",
            code,
            json.dumps(imports),
            json.dumps(requirements),
            json.dumps(sorted(missing_skills)),
            json.dumps(bundled_distributions),
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        check=False,
        creationflags=NO_WINDOW,
    )
    out.write(result.stdout)
    failed = {
        line.strip().split()[1]
        for line in result.stdout.splitlines()
        if line.strip().startswith("FAILED ")
    }
    if result.returncode and not failed:
        failed = set(imports) | requirement_distribution_keys(requirements)
        failed.update("skill:" + name for name in missing_skills)
    return result.returncode == 0, failed


def acquire_pip_lock(timeout_s=1800):
    """Wait for the other plugins' installers, then claim the shared pip lock.

    All three plugin hooks start together and install into the same interpreter;
    concurrent pip runs collide on files (WinError 32) and flip shared packages
    between versions. Returns the lock path, or None when it could not be claimed
    (the install then proceeds unserialised). A lock older than LOCK_MAX_AGE_S is
    stale, left by a killed worker.
    """
    shared = state.parent / "pip.lock"
    deadline = time.time() + timeout_s
    state.parent.mkdir(parents=True, exist_ok=True)
    while True:
        try:
            fd = os.open(str(shared), os.O_CREAT | os.O_EXCL | os.O_WRONLY)
            os.write(fd, str(os.getpid()).encode("ascii"))
            os.close(fd)
            return shared
        except FileExistsError:
            try:
                if time.time() - shared.stat().st_mtime > LOCK_MAX_AGE_S:
                    shared.unlink()
                    continue
            except OSError:
                continue
            if time.time() > deadline:
                return None
            time.sleep(2)
        except OSError:
            return None


def wait_for_other_installs(timeout_s=900):
    """Wait until the other plugins' workers have finished their pip stage.

    A skill may import a package that ships in a sibling plugin (an enterprise skill
    uses a community one), so the import check is only meaningful once every plugin
    that is installing has put its packages in place. A worker whose lock reads
    ``check`` is past its pip stage and is not waited for, so two workers can never
    wait on each other. Gives up after ``timeout_s``.
    """
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        busy = False
        for other in state.parent.glob("*/install.lock"):
            if other.parent == state:
                continue
            try:
                fresh = time.time() - other.stat().st_mtime < LOCK_MAX_AGE_S
                busy = busy or (
                    fresh and other.read_text(encoding="utf-8").split()[-1] != "check"
                )
            except OSError:
                continue
        if not busy:
            return
        time.sleep(2)


def run_install(python, token=None):
    """Foreground worker (called with --run in the detached process)."""
    shared = None
    released = []
    token = token or current_worker_token()
    if token is None:
        token = claim_worker_lock("install")
    if token is None:
        return 1

    def release():
        if shared is not None and not released:
            released.append(True)
            try:
                shared.unlink()
            except OSError:
                pass

    try:
        state.mkdir(parents=True, exist_ok=True)
        if not owns_worker_lock(token):
            return 1
        shared = acquire_pip_lock()
    except BaseException:
        # install_packages has not started, so its finally block cannot clean up.
        release_worker_lock(token)
        raise
    try:
        return install_packages(python, release, token)
    finally:
        release()


def install_packages(python, release=lambda: None, token=None):
    """Install, then import-check; ``release`` frees the shared pip lock after the pip stage."""
    token = token or current_worker_token()
    try:
        return _install_packages(python, release, token)
    finally:
        release_worker_lock(token)


def _install_packages(python, release, token=None):
    state.mkdir(parents=True, exist_ok=True)
    with open(str(log), "a", encoding="utf-8") as out:
        out.write(
            "== {} {} -> {}\n".format(
                time.strftime("%Y-%m-%d %H:%M:%S"), plugin_name, python
            )
        )
        out.flush()
        ok = True
        try:
            editable_root = (
                staged_source(root, "project", project=True) if EDITABLE_SELF else None
            )
            install_targets = list(targets())
        except OSError as exc:
            out.write("== failed to stage package sources: {}\n".format(exc))
            ok = False
        else:
            if editable_root is not None and not skill_packages():
                out.write(
                    "== no skill package inventory found under {}\n".format(
                        package_source_root()
                    )
                )
                ok = False
            elif editable_root is not None:
                ok &= (
                    subprocess.run(
                        [
                            python,
                            "-m",
                            "pip",
                            "install",
                            "-e",
                            str(editable_root),
                            "--no-deps",
                        ],
                        stdout=out,
                        stderr=out,
                        check=False,
                        creationflags=NO_WINDOW,
                    ).returncode
                    == 0
                )
            for req in install_targets:
                ok &= pip_install(python, req, out)
        failed_live = install_live_requirements(python, out) if ok else []
        failed_packages = set()
        installed = ok
        if ok:
            install_internal_requirements(python, out)
        release()
        if ok:
            if token and not set_worker_lock_phase(token, "check"):
                out.write("== worker lock ownership lost before runtime checks\n")
                ok = False
            wait_for_other_installs()
            if ok:
                ok, failed_packages = import_check(python, out)
        status = "OK" if ok else "FAILED"
        if ok and failed_live:
            status = "OK (skill packages installed; {} live dependencies missing, see above)".format(
                len(failed_live)
            )
        out.write("== {} {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), status))
    if token and not owns_worker_lock(token):
        return 1
    write_skill_registry(python, "ready" if installed else "failed", failed_packages)
    if ok:
        stamp.write_text(stamp_text(python), encoding="utf-8")
        run_warmups(python)
    else:
        stamp.unlink(missing_ok=True)
    return 0 if ok else 1


def launch_worker(python, mode):
    """Claim the readiness lock and start a worker with its ownership token."""
    phase = "check" if mode == "--refresh-registry" else "install"
    if phase == "check" and not stamp_matches(python):
        return False
    token = claim_worker_lock(phase)
    if token is None:
        return False
    try:
        write_skill_registry(python, "pending")
        detached(
            [
                python,
                str(Path(__file__).resolve().with_name("install_skill_packages.py")),
                mode,
                "--lock-token",
                token,
            ]
        )
    except BaseException:
        release_worker_lock(token)
        raise
    return True


def spawn_worker(python):
    launch_worker(python, "--run")


def refresh_registry(python, token=None):
    """Verify an existing installation without repeating pip installs."""
    token = token or current_worker_token()
    if not owns_worker_lock(token):
        return 1
    if not stamp_matches(python):
        try:
            with open(str(log), "a", encoding="utf-8") as out:
                out.write(
                    "== {} registry refresh refused: installation stamp is missing or stale\n".format(
                        time.strftime("%Y-%m-%d %H:%M:%S")
                    )
                )
        finally:
            release_worker_lock(token)
        return 1
    try:
        if not set_worker_lock_phase(token, "check"):
            return 1
        wait_for_other_installs()
        if not owns_worker_lock(token) or not stamp_matches(python):
            return 1
        with open(str(log), "a", encoding="utf-8") as out:
            ok, failed = import_check(python, out)
        if not owns_worker_lock(token) or not stamp_matches(python):
            return 1
        write_skill_registry(python, "ready", failed)
        if not ok:
            stamp.unlink(missing_ok=True)
        return 0 if ok else 1
    finally:
        release_worker_lock(token)


def run_warmups(python):
    """Start each skill-declared warm-up detached (silent background step such as a token cache refresh).

    Entries come from the skills' session_warmup.json files, collected at build time into
    WARMUP_FILE. Each runs as ``python -m module args`` with a hidden console, throttled per module by
    ``min_interval_minutes``. Never raises, never waits and never opens a window.
    """
    if not WARMUP_FILE or not python:
        return 0
    try:
        entries = json.loads((root / WARMUP_FILE).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return 0
    started = 0
    for entry in entries if isinstance(entries, list) else []:
        try:
            module = str(entry["module"])
            args = [str(a) for a in entry.get("args", [])]
            minutes = float(entry.get("min_interval_minutes", 20))
            if not re.match(r"^[A-Za-z_][A-Za-z0-9_.]*$", module):
                continue
            mark = state / ("warmup-" + module + ".stamp")
            if mark.is_file() and time.time() - mark.stat().st_mtime < minutes * 60:
                continue
            state.mkdir(parents=True, exist_ok=True)
            mark.write_text(str(int(time.time())), encoding="utf-8")
            with open(str(state / "warmup.log"), "a", encoding="utf-8") as out:
                out.write(
                    "== "
                    + time.strftime("%Y-%m-%d %H:%M:%S")
                    + " "
                    + module
                    + " "
                    + " ".join(args)
                    + "\n"
                )
                out.flush()
                detached([python, "-m", module] + args, out)
            started += 1
        except Exception:
            continue
    return started


def java_note_is_new(note):
    """True when ``note`` differs from the last Java warning shown for this plugin version.

    Keeps the chat message to one occurrence per distinct finding, and clears the
    marker as soon as the setup is healthy so a relapse (JDK removed, PATH changed)
    is reported again.
    """
    marker = state / "java_notified"
    if note is None:
        try:
            marker.unlink()
        except OSError:
            pass
        return False
    text = version + "\n" + note
    try:
        if marker.is_file() and marker.read_text(encoding="utf-8") == text:
            return False
        state.mkdir(parents=True, exist_ok=True)
        marker.write_text(text, encoding="utf-8")
    except OSError:
        pass
    return True


def main():
    if "--skill-python" in sys.argv:
        if len(sys.argv) != 3 or sys.argv[1] != "--skill-python":
            print(
                "Usage: install_skill_packages.py --skill-python [plugin:]skill",
                file=sys.stderr,
            )
            return 2
        return lookup_skill_python(sys.argv[2])
    python = pick_python()
    if "--run" in sys.argv:
        token = worker_token_from_args()
        if not owns_worker_lock(token):
            return 1
        if not python:
            release_worker_lock(token)
            return 1
        return run_install(python, token)
    if "--refresh-registry" in sys.argv:
        token = worker_token_from_args()
        if not owns_worker_lock(token):
            return 1
        if not python:
            release_worker_lock(token)
            return 1
        return refresh_registry(python, token)
    mcp_started, java_note = False, None
    if (
        PREFETCH_MCP
        and (root / "servers" / "NeqsimMcpLauncher.java").exists()
        and not os.environ.get("NEQSIM_MCP_JAR")
    ):
        mcp_started, java_note = prefetch_mcp()
    if not java_note_is_new(java_note):
        java_note = None
    messages = []
    if java_note:
        messages.append(java_note)
    if python is None:
        write_skill_registry(None, "failed")
        marker = state / "no_python_notified"
        if not marker.exists():
            state.mkdir(parents=True, exist_ok=True)
            marker.write_text(version, encoding="utf-8")
            messages.append(
                "NeqSim plugin '{}': no Python interpreter found (set NEQSIM_PYTHON or put "
                "python on PATH); MCP tools still work, the task toolkit is not installed.".format(
                    plugin_name
                )
            )
    elif not stamp_matches(python) and not worker_is_active(lock):
        spawn_worker(python)
        mcp_note = (
            " The NeqSim MCP server jar (~90 MB) is downloading alongside; its tools appear "
            "as soon as the server reports running."
            if mcp_started
            else ""
        )
        messages.append(
            "NeqSim plugin '{}' v{}: installing its Python packages into {} in the "
            "background (first session only, a few minutes). Log: {}. Run /neqsim-setup "
            "afterwards to verify.{}".format(
                plugin_name, version, python, log, mcp_note
            )
        )
    ready = bool(python and stamp_matches(python))
    if ready and not registry_matches(python) and not worker_is_active(lock):
        launch_worker(python, "--refresh-registry")
        messages.append(
            "NeqSim plugin '{}': verifying the existing skill installation; see {}.".format(
                plugin_name, log
            )
        )
    ready = bool(
        ready
        and registry_matches(python)
        and not worker_is_active(lock)
        and stamp_matches(python)
    )
    if ready:
        run_warmups(python)
    print(
        json.dumps(
            {
                "systemMessage": " ".join(messages),
                "hookSpecificOutput": {
                    "hookEventName": "SessionStart",
                    "additionalContext": runtime_context(python, ready),
                },
            }
        )
    )
    return 0
