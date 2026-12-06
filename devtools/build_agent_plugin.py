#!/usr/bin/env python
"""Build VS Code / Copilot CLI **Agent Plugins 1.0** packages from the NeqSim repos.

One plugin is emitted per source (core, community, enterprise) so public and
plant-specific content never share a package, plus a ``marketplace.json`` that
lists them so a single ``chat.plugins.marketplaces`` entry exposes all three.

Layout emitted per plugin (https://agent-plugins.org):

    <out>/<plugin>/
      plugin.json                 # $schema + name/version/description
      skills/<name>/SKILL.md ...  # portable; folder name == frontmatter name
      mcp.json                    # portable; copied from .github/mcp/mcp.json
      servers/NeqsimMcpLauncher.java   # `java` source-launch: fetch release jar, run it
      servers/neqsim-mcp-server.properties  # pinned server version (from pom <revision>)
      toolkit/                    # core only: devtools/ packaged as neqsim-dev-setup (vendored)
      com.github.copilot/
        agents/<id>.agent.md      # rendered with install_agent.render_vscode_agent
        rules/*.instructions.md   # copied from .github/instructions
        hooks/hooks.json          # SessionStart (sh / PowerShell launchers below)
      scripts/install_skill_packages.{sh,ps1,py}  # pip install the bundled packages (background)
      requirements-live.txt       # skills plugins: the skills' live-path deps (API clients, SSO)
      automations/                # reserved (empty)
      BUILD_MANIFEST.json         # content hash + inputs, drives the version gate

Sources of truth are the existing repos; nothing is hand-edited in the output.
Agents are read through ``agent_frontmatter`` and skills are copied verbatim,
so this script stays a thin packager.

The generated installer publishes per-skill interpreter and readiness records in
``~/.neqsim/plugin-install/<plugin>/skill-registry.json``. Its ``--skill-python
[plugin:]skill`` lookup rejects pending, missing and ambiguous runtimes, while
``--refresh-registry`` verifies an existing installation without repeating pip.

Version gate: ``plugin.json`` ``version`` is read from ``<out>/<plugin>/plugin.json``
when present. If the content hash changed but the version did not, the build
fails unless ``--bump {patch,minor,major}`` or ``--set-version X.Y.Z`` is given.
This mirrors VS Code's update rule (a plugin only updates on a version change).

Usage:
    python devtools/build_agent_plugin.py --out ../neqsim-copilot-plugin
    python devtools/build_agent_plugin.py --out ../neqsim-copilot-plugin --bump patch
    python devtools/build_agent_plugin.py --out ../neqsim-copilot-plugin --check   # CI
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import sys
import time
from collections.abc import Iterable
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import agent_frontmatter as af
import install_agent

REPO_ROOT = Path(__file__).resolve().parent.parent
WORKSPACE = REPO_ROOT.parent
PLUGIN_SCHEMA = "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json"
MARKETPLACE_SCHEMA = "https://agent-plugins.org/schemas/1.0.0/marketplace.schema.json"
CANONICAL_MCP = REPO_ROOT / ".github" / "mcp" / "mcp.json"
MCP_SERVERS_DIR = REPO_ROOT / ".github" / "mcp" / "servers"
ROOT_POM = REPO_ROOT / "pom.xml"
CORE_INSTRUCTIONS = REPO_ROOT / ".github" / "instructions"
DEVTOOLS = REPO_ROOT / "devtools"
# Sub-folder of the core plugin that carries the vendored toolkit (devtools/ packaged as
# `neqsim-dev-setup`). The hook pip-installs it from disk, so a new user needs neither
# git nor a clone of the NeqSim repository.
TOOLKIT_SUBDIR = "toolkit"
# Optional interpreter pinned into the hook for site-specific builds (--python).
# Unset by default so the package is portable and the content hash does not
# depend on the build machine; the hook then resolves NEQSIM_PYTHON at run time.
DEFAULT_PYTHON = os.environ.get("NEQSIM_PLUGIN_PYTHON") or ""
# The task-solving toolkit (neqsim CLI, neqsim_dev_setup, runner, validators, report
# generator) is devtools/ packaged as `neqsim-dev-setup`; it pulls the `neqsim` wheel
# so plugin users get a packaged JAR without a source checkout. By default the toolkit
# is vendored into the plugin (TOOLKIT_SUBDIR) and installed from disk. `--toolkit-ref`
# switches to a git requirement on the given ref instead (needs git on the user's PATH).
# Override the whole spec with NEQSIM_TOOLKIT_REQUIREMENT once published to PyPI.
TOOLKIT_REQUIREMENT_TEMPLATE = "neqsim-dev-setup @ git+https://github.com/equinor/neqsim.git@{ref}#subdirectory=devtools"
TOOLKIT_REQUIREMENT = (
    os.environ.get("NEQSIM_TOOLKIT_REQUIREMENT") or TOOLKIT_REQUIREMENT_TEMPLATE
)
# Placeholder in a pip target that the hook replaces with the plugin root at run time.
PLUGIN_ROOT_TOKEN = "${PLUGIN_ROOT}"
VENDORED_TOOLKIT_REQUIREMENT = PLUGIN_ROOT_TOKEN + "/" + TOOLKIT_SUBDIR
# `--mcp-version` value that makes the launcher follow the newest NeqSim release.
MCP_LATEST = "latest"
# Skills plugins: every bundled skill declares its runtime API clients / SSO libraries
# as optional extras (``[project.optional-dependencies] live = [...]``) so the package
# stays importable offline. A plugin-only user never runs ``pip install .[live]``, so
# the builder aggregates those extras into one requirements file that the SessionStart
# hook installs (best effort, wheelhouse first). ``dependencies`` is always included.
LIVE_REQUIREMENTS_FILE = "requirements-live.txt"
INTERNAL_REQUIREMENTS_FILE = "requirements-internal.txt"
SESSION_WARMUP_FILE = "session_warmup.json"
WARMUP_PLUGIN_FILE = "session-warmup.json"
_WARMUP_MODULE_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_.]*$")
# Community skills publish as ``neqsim-skill-*`` distributions that are never on an index;
# an enterprise skill that depends on one gets it from the neqsim-community plugin.
SKILL_DIST_PREFIX = "neqsim-skill-"
LIVE_EXTRAS = ("live", "network")
# ``build`` / ``dist`` are setuptools output left behind by ``pip install <skill>``;
# they duplicate the package under build/lib and must never ship in the plugin.
# Tool caches (.ruff_cache, .mypy_cache) appear when a linter runs inside a skill
# folder; they are machine-local and would make the content hash differ per checkout.
SKIP_DIRS = {
    "__pycache__",
    ".pytest_cache",
    ".ruff_cache",
    ".mypy_cache",
    "node_modules",
    ".git",
    "build",
    "dist",
    "_out",
}
SKIP_SUFFIXES = {".pyc"}
# Local state a live API session drops next to a skill (MSAL/DPAPI token cache,
# dotenv secrets). The skills repos gitignore them, but the builder copies skill
# folders verbatim from the checkout, so they must be filtered here too.
SKIP_FILES = {"token_cache.bin", ".env"}
# Plugins whose content is Equinor-internal and ships under LicenseRef-Internal.
INTERNAL_PLUGINS = {"neqsim-enterprise", "energy-project-agents"}


class PluginSpec:
    """Where a plugin's content comes from."""

    def __init__(
        self,
        name: str,
        description: str,
        skills_roots: list[Path],
        agents_roots: list[Path],
        rules_roots: list[Path],
        include_mcp: bool,
        pip_install_roots: list[Path],
        pip_targets: list[str] | None = None,
        verify_imports: list[str] | None = None,
    ) -> None:
        self.name = name
        self.description = description
        self.skills_roots = skills_roots
        self.agents_roots = agents_roots
        self.rules_roots = rules_roots
        self.include_mcp = include_mcp
        self.pip_install_roots = pip_install_roots
        # Extra pip requirement specs the SessionStart hook installs (non-editable).
        self.pip_targets = pip_targets or []
        # Package names the hook import-checks after a successful install, so a plugin
        # with no bundled skill packages (the core plugin) still gets confirmation that
        # its Python API is usable, not just that pip exited 0.
        self.verify_imports = verify_imports or []


def default_specs() -> list[PluginSpec]:
    community_skills = WORKSPACE / "neqsim-community-skills" / "skills"
    community_agents = WORKSPACE / "neqsim-community-agents" / "agents"
    enterprise_skills = WORKSPACE / "neqsim-enterprise-skills" / "skills"
    enterprise_agents = WORKSPACE / "neqsim-enterprise-agents" / "agents"
    # Project-orchestration layer: agents and skills live in one repo (agents/ + skills/).
    project_root = WORKSPACE / "energy-project-agents"
    return [
        PluginSpec(
            "neqsim",
            "NeqSim core: thermodynamics and process-simulation skills, specialist "
            "agents, the NeqSim MCP server, and the task-solving toolkit (neqsim CLI, "
            "runner, validators, report generator) installed on first session.",
            [REPO_ROOT / ".github" / "skills"],
            [REPO_ROOT / ".github" / "agents"],
            [CORE_INSTRUCTIONS],
            True,
            [],
            # The vendored toolkit already declares `neqsim` (PyPI) as a dependency, but
            # it is listed again explicitly so the full NeqSim Python API is guaranteed
            # to be pip-installed - and import-checked below - even if that dependency
            # is ever dropped from devtools/pyproject.toml.
            pip_targets=[VENDORED_TOOLKIT_REQUIREMENT, "neqsim"],
            verify_imports=["neqsim", "neqsim_cli", "neqsim_runner"],
        ),
        PluginSpec(
            "neqsim-community",
            "Public NeqSim community skills and agents (screening-level engineering "
            "methods with runnable Python packages).",
            [community_skills],
            [community_agents],
            [],
            False,
            [community_skills.parent],
        ),
        PluginSpec(
            "neqsim-enterprise",
            "Enterprise-only NeqSim skills and agents (governed data sources and "
            "company policies). Internal use only.",
            [enterprise_skills],
            [enterprise_agents],
            [enterprise_skills.parent / "plugin-rules"],
            False,
            [enterprise_skills.parent],
        ),
        PluginSpec(
            "energy-project-agents",
            "Agentic project development for Equinor investment projects (DG0-DG2 on the "
            "Capital Value Process): project manager, planning, concept, integration, "
            "assurance and decision-gate agents with the common contracts, DG workflows and "
            "WR2704 deliverables. Uses the enterprise and community plugins. Internal use only.",
            [project_root / "skills"],
            [project_root / "agents"],
            [],
            False,
            [project_root],
        ),
    ]


# ----------------------------------------------------------------------------
# discovery
# ----------------------------------------------------------------------------


def iter_skills(roots: Iterable[Path]) -> Iterable[tuple[str, Path]]:
    """Yield ``(name, skill_dir)`` for every SKILL.md under the given roots.

    Handles both flat (``skills/<name>/SKILL.md``) and categorised
    (``skills/<category>/<name>/SKILL.md``) layouts.
    """
    for root in roots:
        if not root.is_dir():
            continue
        for skill_md in sorted(
            list(root.glob("*/SKILL.md")) + list(root.glob("*/*/SKILL.md"))
        ):
            fm = af.parse_frontmatter(skill_md.read_text(encoding="utf-8"))
            name = fm.get("name")
            if not isinstance(name, str) or not name:
                raise SystemExit(f"skill without frontmatter name: {skill_md}")
            yield name, skill_md.parent


def iter_agents(roots: Iterable[Path]) -> Iterable[tuple[str, Path]]:
    for root in roots:
        for md in af.iter_agent_files(root):
            yield af.agent_id_for_path(md), md


# ----------------------------------------------------------------------------
# copying
# ----------------------------------------------------------------------------


def _ignore(_dir: str, names: list[str]) -> list[str]:
    return [
        n
        for n in names
        if n in SKIP_DIRS
        or n in SKIP_FILES
        or n.endswith(".egg-info")
        or Path(n).suffix in SKIP_SUFFIXES
    ]


REPO_BLOB_URL = "https://github.com/equinor/neqsim/blob/master/"
REPO_TREE_URL = "https://github.com/equinor/neqsim/tree/master/"
_MD_LINK_RE = re.compile(r"\]\(([^)\s#]+)(#[^)\s]*)?\)")
_URL_SCHEME_RE = re.compile(r"^[A-Za-z][A-Za-z0-9+.-]*:")


def rewrite_repo_links(source: Path, dest: Path, repo_root: Path = REPO_ROOT) -> int:
    """Point relative links that leave the skill folder at the public GitHub repo.

    A skill links to ``docs/``, ``src/`` or ``.github/`` of the NeqSim repository with
    ``../../../docs/x.md``. Those files do not travel with the plugin, so the link would
    be dead for a plugin-only user. A relative link is rewritten only when it does not
    resolve inside the skill folder but does resolve to a file or folder of ``repo_root``
    (also tried relative to the repository root, for ``docs/...`` style links); anything
    else, such as example image names inside code samples, is left alone.
    Returns the number of links rewritten.
    """
    source = source.resolve()
    repo_root = repo_root.resolve()
    bases_extra = [repo_root] if repo_root in source.parents else []
    rewritten = 0
    for md in source.rglob("*.md"):
        if any(part in SKIP_DIRS for part in md.relative_to(source).parts):
            continue
        text = md.read_bytes().decode("utf-8")

        def replace(match: re.Match[str]) -> str:
            nonlocal rewritten
            link = match.group(1)
            if _URL_SCHEME_RE.match(link) or link.startswith(("/", "#")):
                return match.group(0)
            for base in [md.parent] + bases_extra:
                try:
                    target = (base / link).resolve()
                    inside_skill = target.relative_to(source)
                except ValueError:
                    inside_skill = None
                except OSError:
                    continue
                if inside_skill is not None:
                    if target.exists():
                        return match.group(0)
                    continue
                try:
                    rel = target.relative_to(repo_root).as_posix()
                except ValueError:
                    continue
                if target.is_file() or target.is_dir():
                    rewritten += 1
                    url = (REPO_TREE_URL if target.is_dir() else REPO_BLOB_URL) + rel
                    return "](" + url + (match.group(2) or "") + ")"
            return match.group(0)

        updated = _MD_LINK_RE.sub(replace, text)
        if updated != text:
            (dest / md.relative_to(source)).write_bytes(updated.encode("utf-8"))
    return rewritten


_UV_CMD_RE = re.compile(
    r"uv run --project devtools(?: --locked)?\s+devtools[/\\]([A-Za-z0-9_]+)\.py"
)
_PY_CMD_RE = re.compile(r"(?<![\w-])(?:python3?|py)\s+devtools[/\\]([A-Za-z0-9_]+)\.py")


def toolkit_modules(devtools: Path = DEVTOOLS) -> set:
    """Names of the flat modules the vendored toolkit installs (``py-modules``)."""
    text = (devtools / "pyproject.toml").read_text(encoding="utf-8")
    return set(_toml_string_list(text, "py-modules"))


def localize_commands(text: str, modules: set | None = None) -> str:
    """Turn checkout-only script commands into ones a plugin-only user can run.

    ``uv run --project devtools --locked devtools/NAME.py ARGS`` and
    ``python devtools/NAME.py ARGS`` need a source checkout (and uv). When ``NAME``
    is a toolkit module the plugin installs, the command becomes ``<python> -m NAME ARGS``,
    run with the interpreter the session hook reports. Commands for scripts the toolkit
    does not ship (build and CI tooling) are left unchanged.
    """
    known = toolkit_modules() if modules is None else modules

    def replace(match: re.Match[str]) -> str:
        return (
            "<python> -m " + match.group(1)
            if match.group(1) in known
            else match.group(0)
        )

    return _PY_CMD_RE.sub(replace, _UV_CMD_RE.sub(replace, text))


def localize_markdown_tree(root: Path, modules: set | None = None) -> int:
    """Apply ``localize_commands`` to every markdown file under ``root``.

    Returns the number of files changed.
    """
    known = toolkit_modules() if modules is None else modules
    changed = 0
    for md in root.rglob("*.md"):
        if any(part in SKIP_DIRS for part in md.relative_to(root).parts):
            continue
        text = md.read_bytes().decode("utf-8")
        updated = localize_commands(text, known)
        if updated != text:
            md.write_bytes(updated.encode("utf-8"))
            changed += 1
    return changed


def copy_skill(name: str, source: Path, dest_root: Path, errors: list[str]) -> None:
    if source.name != name:
        errors.append(
            f"skill dir '{source.name}' != name '{name}' ({source})"
        )
    dest = dest_root / name
    if dest.exists():
        errors.append(f"duplicate skill name '{name}' from {source}")
        return
    shutil.copytree(str(source), str(dest), ignore=_ignore)
    rewrite_repo_links(source, dest)
    localize_markdown_tree(dest)


def write_agent(
    agent_id: str,
    source: Path,
    dest_root: Path,
    known_skills: set,
    errors: list[str],
    warnings: list[str],
) -> None:
    if not af.KEBAB_RE.match(agent_id):
        errors.append(f"agent id '{agent_id}' is not kebab-case ({source})")
    dest = dest_root / (agent_id + ".agent.md")
    if dest.exists():
        errors.append(f"duplicate agent id '{agent_id}' from {source}")
        return
    content = install_agent.render_vscode_agent(agent_id, source)
    content = localize_commands(content)
    for skill in af.extract_required_skills(content):
        if skill not in known_skills:
            warnings.append(
                f"{agent_id}: required skill '{skill}' not in any bundled plugin"
            )
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(content, encoding="utf-8")


HOOK_PY = '''"""SessionStart hook: install this plugin's Python packages.

Targets: the bundled skills (editable, when this plugin ships a pyproject) and
any pinned requirement specs such as the NeqSim task-solving toolkit (vendored
under ${{PLUGIN_ROOT}}/toolkit, so no git clone is needed). Target interpreter, in
order: NEQSIM_PYTHON, then the first of a pinned build-time interpreter (if any), the
interpreter running this script, or a versioned python3.11-3.15 that is Python 3.11 or
newer. Never selects or creates an environment.

The install runs in a detached background process so the first chat prompt is
not delayed; progress is written to ~/.neqsim/plugin-install/<plugin>/install.log
and a version stamp marks success. Exits 0 on every path so the hook cannot block
a chat session; stdout carries only the JSON that VS Code parses.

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
The hook therefore resolves a JDK 21+ itself (NEQSIM_MCP_JAVA, JAVA_HOME, PATH,
then the usual JDK install folders), warns in chat when none exists, and pins
the absolute java path into the ``neqsim`` server entry of the VS Code user
mcp.json whenever that entry would otherwise run an unusable ``java``.
"""
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

MIN_PYTHON = (3, 11)
PREFERRED_MINORS = (13, 12, 11, 14, 15)
PINNED_PYTHON = {pinned!r}
EDITABLE_SELF = {editable_self!r}
REQUIREMENTS = {requirements!r}
LIVE_REQUIREMENTS = {live_requirements!r}
INTERNAL_REQUIREMENTS = "requirements-internal.txt"
VERIFY_IMPORTS = {verify_imports!r}
PREFETCH_MCP = {prefetch_mcp!r}
WARMUP_FILE = {warmup_file!r}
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
plugin_name = json.loads((root / "plugin.json").read_text(encoding="utf-8")).get("name", root.name)
version = json.loads((root / "plugin.json").read_text(encoding="utf-8")).get("version", "")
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


def detached(cmd, out=None):
    """Start ``cmd`` fully detached from the hook process (no window, survives exit)."""
    kwargs = dict(stdin=subprocess.DEVNULL, stdout=out or subprocess.DEVNULL,
                  stderr=out or subprocess.DEVNULL, close_fds=True)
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


def java_major(java):
    """Major version of the JDK that owns ``java`` (8, 21, ...), or None.

    Reads ``<jdk>/release`` beside ``bin/`` first (no process start), then falls
    back to ``java -version``. Handles legacy ``1.8.0_392`` and modern ``21.0.2``.
    """
    def parse(text):
        m = re.search(r'([0-9]+(?:\\.[0-9]+)*)', text)
        if not m:
            return None
        parts = m.group(1).split(".")
        return int(parts[1]) if parts[0] == "1" and len(parts) > 1 else int(parts[0])
    try:
        release = Path(java).resolve().parent.parent / "release"
        if release.is_file():
            m = re.search(r'^JAVA_VERSION="?([^"\\r\\n]+)', release.read_text(encoding="utf-8", errors="ignore"), re.M)
            if m:
                return parse(m.group(1))
    except OSError:
        pass
    try:
        r = subprocess.run([str(java), "-version"], capture_output=True, text=True, timeout=20,
                           creationflags=NO_WINDOW)
        m = re.search(r'version "([^"]+)"', (r.stderr or "") + (r.stdout or ""))
        if m:
            return parse(m.group(1))
    except (OSError, subprocess.SubprocessError, ValueError):
        pass
    return None


def java_install_roots():
    """Folders whose children are JDK homes on this OS (best effort, no admin)."""
    home = Path.home()
    if os.name == "nt":
        bases = [os.environ.get("ProgramFiles"), os.environ.get("ProgramFiles(x86)"),
                 os.environ.get("ProgramW6432"),
                 str(Path(os.environ.get("LOCALAPPDATA", str(home / "AppData" / "Local"))) / "Programs")]
        vendors = ["Eclipse Adoptium", "Eclipse Foundation", "Java", "Microsoft", "Zulu",
                   "Amazon Corretto", "BellSoft", "OpenJDK", "RedHat", "Semeru", "SapMachine"]
        roots = [Path(b) / v for b in bases if b for v in vendors]
        roots += [home / ".jdks", home / "scoop" / "apps", home / "graalvm", home,
                  Path("C:/tools"), Path("C:/appl")]
    elif sys.platform == "darwin":
        roots = [Path("/Library/Java/JavaVirtualMachines"), home / "Library" / "Java" / "JavaVirtualMachines",
                 Path("/opt/homebrew/opt"), Path("/usr/local/opt"), home / ".sdkman" / "candidates" / "java",
                 home / ".jdks", home / "graalvm", home]
    else:
        roots = [Path("/usr/lib/jvm"), Path("/usr/java"), Path("/opt"), Path("/opt/java"),
                 home / ".sdkman" / "candidates" / "java", home / ".jdks", home / "graalvm", home]
    return roots


def explicit_java_candidates():
    """Java executables the user chose: NEQSIM_MCP_JAVA, JAVA_HOME, then PATH."""
    explicit = os.environ.get("NEQSIM_MCP_JAVA")
    if explicit:
        p = Path(explicit)
        yield p / "bin" / JAVA_EXE if p.is_dir() else p
    jhome = os.environ.get("JAVA_HOME")
    if jhome:
        yield Path(jhome) / "bin" / JAVA_EXE
    from shutil import which
    on_path = which("java")
    if on_path:
        yield Path(on_path)


def vscode_java_candidates():
    """JREs bundled with the VS Code Java extension.

    On a managed machine this is often the only JDK 21+ present, and it is never
    on PATH.
    """
    home = Path.home()
    for editor in (".vscode", ".vscode-insiders", ".vscode-server"):
        ext = home / editor / "extensions"
        if not ext.is_dir():
            continue
        try:
            for pack in sorted(ext.glob("redhat.java-*"), reverse=True):
                for jre in sorted((pack / "jre").glob("*"), reverse=True):
                    cand = jre / "bin" / JAVA_EXE
                    if cand.is_file():
                        yield cand
        except OSError:
            continue


def installed_java_candidates():
    """Java executables under the usual JDK install folders (newest folder name first)."""
    for root in java_install_roots():
        try:
            children = sorted(root.iterdir(), reverse=True) if root.is_dir() else []
        except OSError:
            continue
        for child in children:
            name = child.name.lower()
            if root == Path.home() and not any(k in name for k in ("jdk", "temurin", "graalvm", "zulu", "corretto")):
                continue
            for cand in (child / "bin" / JAVA_EXE, child / "Contents" / "Home" / "bin" / JAVA_EXE,
                         child / "current" / "bin" / JAVA_EXE,
                         child / "libexec" / "openjdk.jdk" / "Contents" / "Home" / "bin" / JAVA_EXE):
                if cand.is_file():
                    yield cand
                    break
    for cand in vscode_java_candidates():
        yield cand
    for cand in registry_java_candidates():
        yield cand


def registry_java_candidates():
    """JDK homes that vendor MSI installers record in the Windows registry.

    Catches a JDK installed outside the usual folders when neither PATH nor
    JAVA_HOME points at it.
    """
    if os.name != "nt":
        return
    try:
        import winreg
    except ImportError:
        return
    sep = chr(92)  # backslash, kept out of this template's escaping
    vendors = (("JavaSoft", "JDK"), ("Eclipse Adoptium", "JDK"), ("Eclipse Foundation", "JDK"),
               ("Microsoft", "JDK"), ("Azul Systems", "Zulu"), ("Amazon Corretto", "JDK"),
               ("BellSoft", "Liberica"))

    def walk(hive, key, depth):
        try:
            handle = winreg.OpenKey(hive, key)
        except OSError:
            return
        with handle:
            for value in ("JavaHome", "Path", "InstallationPath"):
                try:
                    home, _kind = winreg.QueryValueEx(handle, value)
                except OSError:
                    continue
                if home:
                    yield Path(str(home)) / "bin" / JAVA_EXE
            if depth <= 0:
                return
            index = 0
            while True:
                try:
                    sub = winreg.EnumKey(handle, index)
                except OSError:
                    break
                index += 1
                yield from walk(hive, key + sep + sub, depth - 1)

    for hive in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
        for vendor, product in vendors:
            yield from walk(hive, sep.join(("SOFTWARE", vendor, product)), 3)


def find_mcp_java():
    """Best JDK for the MCP launcher.

    Returns ``(java, major, path_java, path_major)``: the first explicit candidate
    (NEQSIM_MCP_JAVA, JAVA_HOME, PATH) with major >= MCP_MIN_JAVA, else the highest
    version among installed JDKs; plus what a bare ``java`` on PATH resolves to
    (None when there is none). ``java`` is None when no usable JDK exists.
    """
    from shutil import which
    path_java = which("java")
    path_major = java_major(path_java) if path_java else None
    seen = set()

    def usable(cand):
        try:
            key = str(cand.resolve())
        except OSError:
            key = str(cand)
        if key in seen or not cand.is_file():
            return None
        seen.add(key)
        major = java_major(cand)
        return major if major is not None and major >= MCP_MIN_JAVA else None

    for cand in explicit_java_candidates():
        major = usable(cand)
        if major:
            return str(cand), major, path_java, path_major
    best = None
    for cand in installed_java_candidates():
        major = usable(cand)
        if major and (best is None or major > best[1]):
            best = (str(cand), major)
    if best is None:
        return None, None, path_java, path_major
    return best[0], best[1], path_java, path_major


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
            dirs += [Path(code).resolve().parent.parent / "resources" / "app",
                     Path(code).resolve().parent.parent]
        except OSError:
            pass
    if os.name == "nt":
        for var in ("LOCALAPPDATA", "ProgramFiles"):
            base = os.environ.get(var)
            if base:
                sub = ("Programs" if var == "LOCALAPPDATA" else "")
                dirs.append(Path(base) / sub / "Microsoft VS Code" / "resources" / "app")
    elif sys.platform == "darwin":
        dirs.append(Path("/Applications/Visual Studio Code.app/Contents/Resources/app"))
    else:
        dirs += [Path("/usr/share/code/resources/app"), Path("/opt/visual-studio-code/resources/app")]
    # VS Code 1.14x system installs keep resources/app under <install>/<commit-hash>/.
    for d in list(dirs):
        try:
            base = d.parent.parent if d.name == "app" and d.parent.name == "resources" else d
            dirs += sorted((p / "resources" / "app" for p in base.iterdir() if p.is_dir()),
                           key=lambda p: p.stat().st_mtime if p.exists() else 0, reverse=True)
        except OSError:
            pass
    for d in dirs:
        try:
            ver = json.loads((d / "package.json").read_text(encoding="utf-8")).get("version", "")
            parts = ver.split(".")
            return int(parts[0]), int(parts[1])
        except (OSError, ValueError, IndexError, AttributeError):
            continue
    return None


def vscode_expands_plugin_root():
    """True when VS Code resolves ``${{PLUGIN_ROOT}}`` in a plugin mcp.json itself (1.141+).

    Then the plugin's own ``neqsim`` server works and the user mcp.json workaround is
    unnecessary - and harmful: newer VS Code treats entries in the user mcp.json as legacy
    and nags the user to migrate them. ``NEQSIM_SKIP_USER_MCP=1`` forces the same opt-out.
    """
    if os.environ.get("NEQSIM_SKIP_USER_MCP", "").strip().lower() in ("1", "true", "yes"):
        return True
    version = vscode_version()
    return version is not None and version >= (1, 141)


def ensure_mcp_entry(java, path_major):
    """Register / repair the plugin's ``neqsim`` server in the VS Code user mcp.json.

    VS Code (1.138, microsoft/vscode#336882) does not expand ``${{PLUGIN_ROOT}}`` in an
    Agent Plugins mcp.json, so the plugin's own server entry fails with "Could not
    find or load main class ${{PLUGIN_ROOT}}.servers..." and the only working entry is
    one with the launcher's absolute path. The installer writes it; this hook now
    does the same on every session so a marketplace install works without it.

    Per user mcp.json (folder must exist; JSONC with comments is skipped):
    - no ``neqsim`` server: add ``{{type: stdio, command, args: [<abs launcher>]}}``;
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
        cfg = {{}}
        if path.is_file():
            try:
                cfg = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue  # JSONC with comments: leave it to the user / installer
            if not isinstance(cfg, dict):
                continue
        servers = cfg.get("servers") if isinstance(cfg.get("servers"), dict) else {{}}
        entry = servers.get("neqsim")
        changed = False
        if entry is None:
            servers["neqsim"] = {{"type": "stdio", "command": "java" if path_ok else java, "args": [launcher]}}
            created.append(str(path))
            changed = True
        elif isinstance(entry, dict) and "NeqsimMcpLauncher.java" in " ".join(str(a) for a in entry.get("args", [])):
            args = [str(a) for a in entry.get("args", [])]
            recorded = next(a for a in args if a.endswith("NeqsimMcpLauncher.java"))
            if recorded != launcher and not Path(recorded).is_file():
                entry["args"] = [launcher if a == recorded else a for a in args]
                changed = True
            cmd = str(entry.get("command", "java"))
            bare = Path(cmd).name.lower() in ("java", "java.exe") and os.sep not in cmd and "/" not in cmd
            usable = path_ok if bare else (Path(cmd).is_file() and (java_major(cmd) or 0) >= MCP_MIN_JAVA)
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
            path.write_text(json.dumps(cfg, indent=2) + "\\n", encoding="utf-8")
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
    java, major, path_java, path_major = find_mcp_java()
    note = None
    if java is None:
        found = ("java on PATH is Java {{}} at {{}}".format(path_major, path_java) if path_java
                 else "no java on PATH or JAVA_HOME")
        note = ("NeqSim MCP server cannot start: it needs a JDK {{}}+ and {{}}. The neqsim_* tools will "
                "not appear until one is installed (Windows: `winget install EclipseAdoptium.Temurin.{{}}.JDK` "
                "or AccessIT; portable: unzip a Temurin JDK and set NEQSIM_MCP_JAVA to its folder), then "
                "start a new chat.").format(MCP_MIN_JAVA, found, MCP_MIN_JAVA)
    else:
        created, patched = ensure_mcp_entry(java, path_major)
        shadow = ("java on PATH is Java {{}} ({{}})".format(path_major, path_java) if path_java
                  else "no java on PATH")
        if created:
            note = ("NeqSim MCP server registered in {{}} (absolute launcher path; VS Code does not expand "
                    "${{{{PLUGIN_ROOT}}}} for plugins, so the plugin's own 'neqsim' entry stays in error - ignore it)"
                    ).format(", ".join(created))
            if not (path_major is not None and path_major >= MCP_MIN_JAVA):
                note += ", using the JDK {{}} at {{}} because {{}}".format(major, java, shadow)
            note += ". Start a new chat (or Developer: Reload Window) for the neqsim_* tools to appear."
        elif patched:
            note = ("NeqSim MCP server: {{}}, so the 'neqsim' server in {{}} was pinned to the JDK {{}} at "
                    "{{}}. Start a new chat (or Developer: Reload Window) for the neqsim_* tools to appear."
                    ).format(shadow, ", ".join(patched), major, java)
        elif path_major is None or path_major < MCP_MIN_JAVA:
            note = ("NeqSim MCP server: {{}}; a JDK {{}} exists at {{}}. If the neqsim_* tools are missing, "
                    "set the 'neqsim' server's command in the VS Code user mcp.json to that java (or run the "
                    "plugin install script / set JAVA_HOME) and start a new chat.").format(shadow, major, java)
    try:
        state.mkdir(parents=True, exist_ok=True)
        with open(str(mcp_log), "a", encoding="utf-8") as out:
            out.write("== {{}} java: {{}}\\n".format(time.strftime("%Y-%m-%d %H:%M:%S"),
                                                     "{{}} (Java {{}})".format(java, major) if java else "NONE >= {{}}".format(MCP_MIN_JAVA)))
            if note:
                out.write("== {{}}\\n".format(note))
    except OSError:
        pass
    if java is None or not mcp_needs_prefetch():
        return False, note
    try:
        out = open(str(mcp_log), "a", encoding="utf-8")
        out.write("== {{}} prefetch\\n".format(time.strftime("%Y-%m-%d %H:%M:%S")))
        out.flush()
        detached([java, str(root / "servers" / "NeqsimMcpLauncher.java"), "--root", str(root),
                  "--data", str(mcp_data), "--prefetch"], out)
        return True, note
    except OSError:
        return False, note


def python_version(python):
    """Return (major, minor) of an interpreter, or None when it cannot be run."""
    try:
        if Path(python).resolve() == Path(sys.executable).resolve():
            return sys.version_info[0], sys.version_info[1]
        res = subprocess.run([python, "-c", "import sys; print(sys.version_info[0], sys.version_info[1])"],
                             stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=30,
                             universal_newlines=True, creationflags=NO_WINDOW)
        major, minor = res.stdout.split()[:2]
        return int(major), int(minor)
    except (OSError, ValueError, subprocess.SubprocessError):
        return None


def alternate_pythons():
    """Versioned interpreters to try when the default one is older than MIN_PYTHON."""
    for minor in PREFERRED_MINORS:
        found = shutil.which("python3.{{}}".format(minor))
        if found:
            yield found
        if os.name == "nt" and shutil.which("py"):
            try:
                res = subprocess.run(["py", "-3.{{}}".format(minor), "-c", "import sys; print(sys.executable)"],
                                     stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=30,
                                     universal_newlines=True, creationflags=NO_WINDOW)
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
        yield req.replace("${{PLUGIN_ROOT}}", str(root))

def stamp_text(python):
    """Reinstall after a version, interpreter or editable package location change."""
    return version + "\\n" + os.path.abspath(python) + "\\n" + str(root.resolve())


def stamp_matches(python):
    """Read the success stamp once, tolerating concurrent invalidation."""
    try:
        return stamp.read_text(encoding="utf-8") == stamp_text(python)
    except FileNotFoundError:
        return False


def runtime_context(python, ready):
    """Give plugin-only sessions usable commands without assuming a source checkout."""
    if not python:
        return ("NeqSim plugin-only runtime: Python is unavailable; do not run toolkit "
                "commands until setup succeeds. Use available MCP tools for calculations.")
    quoted = ("& '" + python.replace("'", "''") + "'" if os.name == "nt"
              else shlex.quote(python))
    command = quoted + " -m neqsim_cli"
    status = ("NeqSim plugin-only runtime ({{}}): plugin root={{}}; Python={{}}; "
              "Python package setup={{}}; install log={{}}. "
              "If setup is pending or failed, inspect the log and run /neqsim-setup; "
              "do not claim the toolkit is ready. Enterprise access still requires the "
              "user's own permissions; never treat installed packages as access grants."
              .format(plugin_name, root, python, "verified" if ready else "pending or failed", log))
    script = str(root / "scripts" / "install_skill_packages.py")
    quoted_script = ("'" + script.replace("'", "''") + "'" if os.name == "nt"
                     else shlex.quote(script))
    status += (" Before running a skill's Python, look up its interpreter with `{{}} {{}} "
               "--skill-python <plugin>:<skill-name>` (omit the plugin prefix only when "
               "unambiguous). Use the returned absolute path, quoted, for every Python "
               "command; do not assume `python` is on PATH. If lookup fails or setup is "
               "pending, inspect the reported registry and install log rather than guessing."
               .format(quoted, quoted_script))
    if plugin_name != "neqsim":
        return status
    return (status + " Use available NeqSim MCP tools first for one-off calculations. "
            "For task folders, runner and reports use `{{}} <arguments>`; do not assume "
            "the neqsim executable is on PATH. In agent/skill recipes, replace "
            "`devtools/NAME.py` with the installed module using this interpreter "
            "(`-m NAME`); load skills by name instead of reading .github/skills paths. "
            "No source checkout, Maven, uv or git clone is required for normal use. "
            "Do not run checkout-only build/CI scripts or try to edit installed plugin files."
            .format(command))

def pip_install(python, req, out):
    """pip install one requirement, preferring a bundled ${{PLUGIN_ROOT}}/wheels folder.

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
            m = re.search(r'^name\\s*=\\s*["\\']([^"\\']+)', pyproject.read_text(encoding="utf-8"),
                          re.M)
            if m:
                target = m.group(1)
        rc = subprocess.run([python, "-m", "pip", "install", "--no-index", "--find-links",
                             str(wheels), target], stdout=out, stderr=out, check=False,
                            creationflags=NO_WINDOW).returncode
        if rc == 0:
            return True
        out.write("== wheelhouse install failed (rc={{}}); retrying against the package index\\n"
                  .format(rc))
        out.flush()
    return subprocess.run([python, "-m", "pip", "install", req],
                          stdout=out, stderr=out, check=False,
                          creationflags=NO_WINDOW).returncode == 0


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
    out.write("== {{}} live dependencies ({{}} requirements) from {{}}\\n".format(
        time.strftime("%Y-%m-%d %H:%M:%S"), len(reqs), req_file))
    out.flush()
    base = [python, "-m", "pip", "install", "--disable-pip-version-check"]
    wheels = root / "wheels"
    if wheels.is_dir() and any(wheels.glob("*.whl")):
        if subprocess.run(base + ["--no-index", "--find-links", str(wheels), "-r", str(req_file)],
                          stdout=out, stderr=out, check=False,
                          creationflags=NO_WINDOW).returncode == 0:
            out.write("== live dependencies: all {{}} installed from the bundled wheelhouse\\n".format(len(reqs)))
            return []
        out.write("== wheelhouse install of live dependencies failed; retrying against the package index\\n")
        out.flush()
    if subprocess.run(base + ["-r", str(req_file)], stdout=out, stderr=out, check=False,
                      creationflags=NO_WINDOW).returncode == 0:
        out.write("== live dependencies: all {{}} installed\\n".format(len(reqs)))
        return []
    out.write("== bulk install failed; installing live dependencies one by one\\n")
    out.flush()
    failed = []
    for req in reqs:
        if subprocess.run(base + [req], stdout=out, stderr=out, check=False,
                          creationflags=NO_WINDOW).returncode != 0:
            failed.append(req)
    out.write("== live dependencies: {{}} installed, {{}} failed{{}}\\n".format(
        len(reqs) - len(failed), len(failed), ": " + ", ".join(failed) if failed else ""))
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
    out.write("== {{}} internal dependencies ({{}} from private repositories)\\n".format(
        time.strftime("%Y-%m-%d %H:%M:%S"), len(reqs)))
    out.flush()
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="never")
    skipped = []
    for req in reqs:
        try:
            rc = subprocess.run([python, "-m", "pip", "install", "--disable-pip-version-check", req],
                                stdout=out, stderr=out, check=False, env=env, timeout=300,
                                creationflags=NO_WINDOW).returncode
        except (OSError, subprocess.SubprocessError):
            rc = 1
        if rc != 0:
            skipped.append(req.split("@")[0].strip())
    out.write("== internal dependencies: {{}} installed, {{}} skipped{{}}\\n".format(
        len(reqs) - len(skipped), len(skipped),
        " ({{}}; needs git and access to the private repository)".format(", ".join(skipped))
        if skipped else ""))
    return skipped


def skill_packages():
    """Top-level import names of the bundled skills (``skills/**/src/<pkg>/__init__.py``)."""
    names = set()
    for pattern in ("skills/*/src/*/__init__.py", "skills/*/*/src/*/__init__.py"):
        for init in root.glob(pattern):
            names.add(init.parent.name)
    return sorted(names)


def skill_package_map(plugin_root=None):
    """Map shipped skill names to their top-level Python packages."""
    if plugin_root is None:
        plugin_root = root
    skills = {{}}
    for pattern in ("skills/*/SKILL.md", "skills/*/*/SKILL.md"):
        for manifest in plugin_root.glob(pattern):
            skill = manifest.parent
            packages = sorted(p.parent.name for p in (skill / "src").glob("*/__init__.py"))
            skills[skill.name] = packages
    return skills


def write_skill_registry(python, status, failed_packages=()):
    """Atomically publish this plugin's local, interpreter-specific skill status."""
    failed = set(failed_packages)
    entries = {{}}
    for name, packages in skill_package_map().items():
        entry_status = status
        if status == "ready" and (failed.intersection(packages)
                                  or (not packages and failed.intersection(VERIFY_IMPORTS))):
            entry_status = "failed"
        entries[name] = {{"interpreter": os.path.abspath(python) if python else None,
                         "status": entry_status, "packages": packages}}
    data = {{"schema_version": 1, "plugin": plugin_name, "version": version,
            "plugin_root": str(root.absolute()), "skills": entries}}
    state.mkdir(parents=True, exist_ok=True)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=str(state),
                                         delete=False) as out:
            temporary = out.name
            json.dump(data, out, indent=2)
            out.write("\\n")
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


def registry_matches(python):
    """Whether a completed registry reflects this plugin and interpreter."""
    try:
        data = json.loads(registry.read_text(encoding="utf-8"))
        skills = data["skills"]
        expected_packages = skill_package_map()
        return (isinstance(skills, dict)
                and data["schema_version"] == 1 and data["version"] == version
                and data["plugin"] == plugin_name
                and data["plugin_root"] == str(root.absolute())
                and set(skills) == set(expected_packages)
                and all(entry["interpreter"] == os.path.abspath(python)
                        and entry["status"] in ("ready", "failed")
                        and entry["packages"] == expected_packages[name]
                        for name, entry in skills.items()))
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
            print("Cannot read skill registry {{}}: {{}}".format(path, exc), file=sys.stderr)
            return 1
    if not matches:
        print("Skill {{!r}} not found in {{}}. Run the plugin installer."
              .format(query, state.parent), file=sys.stderr)
        return 1
    if len(matches) != 1:
        print("Skill {{!r}} is ambiguous; use plugin:skill ({{}})."
              .format(query, ", ".join(item[0]["plugin"] for item in matches)), file=sys.stderr)
        return 1
    data, entry, path = matches[0]
    owner = data["plugin"]
    try:
        python = entry["interpreter"]
        plugin_root = Path(data["plugin_root"])
        manifest = json.loads((plugin_root / "plugin.json").read_text(encoding="utf-8"))
        packages = skill_package_map(plugin_root)
        worker_lock = path.parent / "install.lock"
        busy = worker_is_active(worker_lock)
        valid = (data["schema_version"] == 1 and manifest["name"] == owner
                 and manifest["version"] == data["version"] and not busy
                 and entry["status"] == "ready" and python
                 and name in packages and entry["packages"] == packages[name]
                 and Path(python).is_file() and os.access(python, os.X_OK))
    except (OSError, ValueError, KeyError, TypeError):
        valid = False
    if not valid:
        print("Skill {{}}:{{}} cannot be used (status {{}}, installation busy or stale, "
              "or interpreter unavailable); see {{}} and {{}}."
              .format(owner, name, entry.get("status", "invalid"), path,
                      path.parent / "install.log"), file=sys.stderr)
        return 1
    print(python)
    return 0


def import_check(python, out):
    """Import every bundled skill package, plus any name in VERIFY_IMPORTS, once and
    log the ones that fail.

    VERIFY_IMPORTS covers a plugin (the core one) that ships no skill packages but
    still pip-installs a real Python API, such as ``neqsim``, so the same after-
    install confirmation applies to it.

    This is the line /neqsim-setup reads to tell a healthy plugin install from one
    whose live dependencies are missing: ``IMPORT_OK=<n> IMPORT_FAILED=<m>`` followed
    by one ``FAILED <package> (<error>)`` line per broken import.
    """
    pkgs = sorted(set(skill_packages()) | set(VERIFY_IMPORTS))
    if not pkgs:
        return True, set()
    code = ("import importlib, sys\\n"
            "bad = []\\n"
            "for name in sys.argv[1:]:\\n"
            "    try:\\n"
            "        if name == 'neqsim':\\n"
            "            from java_locator import ensure_java_home\\n"
            "            ensure_java_home()\\n"
            "        importlib.import_module(name)\\n"
            "    except Exception as exc:\\n"
            "        bad.append('%s (%s: %s)' % (name, type(exc).__name__, exc))\\n"
            "print('IMPORT_OK=%d IMPORT_FAILED=%d' % (len(sys.argv) - 1 - len(bad), len(bad)))\\n"
            "for line in bad:\\n"
            "    print('  FAILED ' + line)\\n"
            "sys.exit(1 if bad else 0)\\n")
    out.write("== {{}} import check of {{}} skill packages\\n".format(
        time.strftime("%Y-%m-%d %H:%M:%S"), len(pkgs)))
    out.flush()
    result = subprocess.run([python, "-c", code] + pkgs, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, check=False,
                            creationflags=NO_WINDOW)
    out.write(result.stdout)
    failed = {{line.strip().split()[1] for line in result.stdout.splitlines()
              if line.strip().startswith("FAILED ")}}
    if result.returncode and not failed:
        failed = set(pkgs)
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
                busy = busy or (fresh and other.read_text(encoding="utf-8").strip() != "check")
            except OSError:
                continue
        if not busy:
            return
        time.sleep(2)


def run_install(python):
    """Foreground worker (called with --run in the detached process)."""
    shared = None
    released = []

    def release():
        if shared is not None and not released:
            released.append(True)
            try:
                shared.unlink()
            except OSError:
                pass

    try:
        state.mkdir(parents=True, exist_ok=True)
        shared = acquire_pip_lock()
        return install_packages(python, release)
    finally:
        release()
        # Release the worker lock even if setup or registry publication fails.
        try:
            lock.unlink()
        except OSError:
            pass


def install_packages(python, release=lambda: None):
    """Install, then import-check; ``release`` frees the shared pip lock after the pip stage."""
    state.mkdir(parents=True, exist_ok=True)
    with open(str(log), "a", encoding="utf-8") as out:
        out.write("== {{}} {{}} -> {{}}\\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), plugin_name, python))
        out.flush()
        ok = True
        if EDITABLE_SELF:
            ok &= subprocess.run([python, "-m", "pip", "install", "-e", str(root), "--no-deps"],
                                 stdout=out, stderr=out, check=False,
                                 creationflags=NO_WINDOW).returncode == 0
        for req in targets():
            ok &= pip_install(python, req, out)
        failed_live = install_live_requirements(python, out) if ok else []
        failed_packages = set()
        installed = ok
        if ok:
            install_internal_requirements(python, out)
        release()
        if ok:
            try:
                lock.write_text("check", encoding="utf-8")
            except OSError:
                pass
            wait_for_other_installs()
            ok, failed_packages = import_check(python, out)
        status = "OK" if ok else "FAILED"
        if ok and failed_live:
            status = "OK (skill packages installed; {{}} live dependencies missing, see above)".format(
                len(failed_live))
        out.write("== {{}} {{}}\\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), status))
    write_skill_registry(python, "ready" if installed else "failed", failed_packages)
    if ok:
        stamp.write_text(stamp_text(python), encoding="utf-8")
        run_warmups(python)
    elif stamp.exists():
        stamp.unlink()
    return 0 if ok else 1


def launch_worker(python, mode):
    """Release the readiness lock if the detached worker cannot be started."""
    state.mkdir(parents=True, exist_ok=True)
    lock.write_text(str(os.getpid()), encoding="utf-8")
    try:
        detached([python, str(Path(__file__).resolve()), mode])
    except OSError:
        lock.unlink(missing_ok=True)
        raise


def spawn_worker(python):
    launch_worker(python, "--run")


def refresh_registry(python):
    """Verify an existing installation without repeating pip installs."""
    try:
        lock.write_text("check", encoding="utf-8")
        wait_for_other_installs()
        with open(str(log), "a", encoding="utf-8") as out:
            ok, failed = import_check(python, out)
        write_skill_registry(python, "ready", failed)
        if not ok and stamp.exists():
            stamp.unlink()
        return 0 if ok else 1
    finally:
        if lock.exists():
            lock.unlink()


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
                out.write("== " + time.strftime("%Y-%m-%d %H:%M:%S") + " " + module + " " + " ".join(args) + "\\n")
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
    text = version + "\\n" + note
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
            print("Usage: install_skill_packages.py --skill-python [plugin:]skill", file=sys.stderr)
            return 2
        return lookup_skill_python(sys.argv[2])
    python = pick_python()
    if "--run" in sys.argv:
        return run_install(python) if python else 1
    if "--refresh-registry" in sys.argv:
        return refresh_registry(python) if python else 1
    mcp_started, java_note = False, None
    if PREFETCH_MCP and (root / "servers" / "NeqsimMcpLauncher.java").exists() and not os.environ.get("NEQSIM_MCP_JAR"):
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
            messages.append("NeqSim plugin '{{}}': no Python interpreter found (set NEQSIM_PYTHON or put "
                            "python on PATH); MCP tools still work, the task toolkit is not installed."
                            .format(plugin_name))
    elif not stamp_matches(python) \\
            and not worker_is_active(lock):
        write_skill_registry(python, "pending")
        spawn_worker(python)
        mcp_note = (" The NeqSim MCP server jar (~90 MB) is downloading alongside; its tools appear "
                    "as soon as the server reports running." if mcp_started else "")
        messages.append("NeqSim plugin '{{}}' v{{}}: installing its Python packages into {{}} in the "
                        "background (first session only, a few minutes). Log: {{}}. Run /neqsim-setup "
                        "afterwards to verify.{{}}".format(plugin_name, version, python, log, mcp_note))
    ready = bool(python and stamp_matches(python))
    if ready and not registry_matches(python) and not worker_is_active(lock):
        write_skill_registry(python, "pending")
        launch_worker(python, "--refresh-registry")
        messages.append("NeqSim plugin '{{}}': verifying the existing skill installation; "
                        "see {{}}.".format(plugin_name, log))
    ready = bool(ready and registry_matches(python)
                 and not worker_is_active(lock)
                 and stamp_matches(python))
    if ready:
        run_warmups(python)
    print(json.dumps({{"systemMessage": " ".join(messages),
                      "hookSpecificOutput": {{"hookEventName": "SessionStart",
                                             "additionalContext": runtime_context(python, ready)}}}}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
'''

# POSIX launcher: first interpreter that exists wins; silent no-op otherwise.
HOOK_SH = """#!/bin/sh
# SessionStart launcher; the Python script picks the pip target interpreter.
root="${PLUGIN_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
for py in "$NEQSIM_PYTHON" python3 python; do
  [ -n "$py" ] || continue
  if command -v "$py" >/dev/null 2>&1; then
    exec "$py" "$root/scripts/install_skill_packages.py"
  fi
done
exit 0
"""

# Windows launcher: `py -3` before `python` so the Store alias stub is not hit first.
HOOK_PS1 = """# SessionStart launcher; the Python script picks the pip target interpreter.
$root = if ($env:PLUGIN_ROOT) { $env:PLUGIN_ROOT } else { Split-Path -Parent $PSScriptRoot }
$script = Join-Path $root "scripts/install_skill_packages.py"
if ($env:NEQSIM_PYTHON -and (Test-Path $env:NEQSIM_PYTHON)) { & $env:NEQSIM_PYTHON $script; exit 0 }
if (Get-Command py -ErrorAction SilentlyContinue) { & py -3 $script; exit 0 }
$py = Get-Command python -CommandType Application -ErrorAction SilentlyContinue | Where-Object { $_.Source -notlike '*\\WindowsApps\\*' } | Select-Object -First 1
if ($py) { & $py.Source $script; exit 0 }
exit 0
"""


# Hook commands. The Agent Plugins spec says the client expands ``${PLUGIN_ROOT}`` and
# sets it in the hook's environment; VS Code (1.138, microsoft/vscode#336882) does
# neither for Agent Plugins-format packages. Worse, whatever resolves the hook's
# ``windows`` string before invoking it treats *any* ``$identifier`` / ``${identifier}``
# token as a template placeholder and blindly replaces it with an empty string -
# not just ``${PLUGIN_ROOT}``, but plain PowerShell variables like ``$r``, ``$_`` and
# ``$env:PLUGIN_ROOT`` too. An inline ``-Command "$r = ...; if ($r) { ... }"`` string
# therefore comes out mangled (``$r`` -> ``` `` ```, ``$_.DirectoryName`` ->
# ``.DirectoryName``, ...) and PowerShell fails with "Missing expression after unary
# operator '-not'". The fix is to never expose a literal ``$`` in the ``windows``
# string: the real script (below) is base64-encoded (UTF-16LE, as ``-EncodedCommand``
# requires) so the command line handed to VS Code contains only base64 alphabet
# characters and cannot be touched by that substitution pass. The script itself
# resolves the plugin root in order: the ``PLUGIN_ROOT`` / ``CLAUDE_PLUGIN_ROOT`` /
# ``COPILOT_PLUGIN_ROOT`` environment variables (spec-conformant clients, Copilot
# CLI, install scripts), then the plugin's own folder under the known VS Code plugin
# install roots (``~/.vscode/agent-plugins/<host>/<owner>/<marketplace>/<name>`` or
# the older ``agentPlugins`` user-data folder), matched on the plugin name.
# The POSIX ``sh`` command is not known to suffer the same mangling (it is not
# read on Windows) and keeps its plain inline form.
#
# The encoded script must also never *call a .ps1 file*. A managed Windows PC
# (Equinor default) sets the PowerShell execution policy through Group Policy,
# whose MachinePolicy / UserPolicy scope overrides the ``-ExecutionPolicy Bypass``
# on our own command line, so ``& <plugin>\\scripts\\install_skill_packages.ps1``
# dies with "...is not digitally signed. You cannot run this script on the current
# system." - one error block per installed plugin, no Python packages, no MCP
# registration, and the user is left with an unusable install. An
# ``-EncodedCommand`` payload is a *command*, not a script file, and is exempt; so
# is a ``.py`` file. The script therefore finds an interpreter itself and runs
# ``scripts/install_skill_packages.py`` (which does the pip install *and* repairs
# the VS Code user mcp.json) directly.
_HOOK_WINDOWS_SCRIPT_TEMPLATE = (
    "$r = $env:PLUGIN_ROOT; "
    "if (-not $r) {{ $r = $env:CLAUDE_PLUGIN_ROOT }}; "
    "if (-not $r) {{ $r = $env:COPILOT_PLUGIN_ROOT }}; "
    "if (-not $r) {{ $r = Get-ChildItem -Path $env:USERPROFILE\\.vscode\\agent-plugins, "
    "$env:APPDATA\\Code\\agentPlugins -Recurse -Depth 4 -Filter plugin.json "
    "-ErrorAction SilentlyContinue | Where-Object {{ $_.Directory.Name -eq '{name}' }} | "
    "Sort-Object LastWriteTime -Descending | Select-Object -First 1 | "
    "ForEach-Object {{ $_.DirectoryName }} }}; "
    "if (-not $r) {{ exit 0 }}; "
    "$env:PLUGIN_ROOT = $r; "
    "$s = Join-Path $r 'scripts/install_skill_packages.py'; "
    # Python off PATH is common on managed PCs; the Store alias stub under WindowsApps
    # opens the Store instead of running, so it is skipped.
    "$p = @(); "
    "if ($env:NEQSIM_PYTHON -and (Test-Path $env:NEQSIM_PYTHON)) {{ $p = @($env:NEQSIM_PYTHON) }} "
    "elseif (Get-Command py -ErrorAction SilentlyContinue) {{ $p = @('py', '-3') }} "
    "else {{ $c = Get-Command python -CommandType Application -ErrorAction SilentlyContinue | "
    "Where-Object {{ $_.Source -notlike '*\\WindowsApps\\*' }} | Select-Object -First 1; "
    "if ($c) {{ $p = @($c.Source) }} "
    'else {{ $f = Get-ChildItem -Path "$env:LOCALAPPDATA\\Programs\\Python\\Python3*\\python.exe", '
    "\"$env:ProgramFiles\\Python3*\\python.exe\", 'C:\\appl\\*\\Scripts\\python.exe' "
    "-ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1; "
    "if ($f) {{ $p = @($f.FullName) }} }} }}; "
    "if ($p.Count -gt 0) {{ $x = $p[0]; $a = @($p | Select-Object -Skip 1) + @($s); & $x @a }} "
    'else {{ Write-Output \'{{"systemMessage":"NeqSim plugin {name}: no Python 3.11+ found '
    "(checked NEQSIM_PYTHON, py, python on PATH and the usual install folders). Install Python "
    "from AccessIT or set NEQSIM_PYTHON to a python.exe, then start a new chat. Until then the "
    "neqsim_* MCP tools cannot be registered and the task toolkit is not installed.\"}}' }}"
)

_HOOK_POSIX_TEMPLATE = (
    'sh -c \'r="${{PLUGIN_ROOT:-${{CLAUDE_PLUGIN_ROOT:-$COPILOT_PLUGIN_ROOT}}}}"; '
    '[ -n "$r" ] || r=$(ls -d "$HOME"/.vscode/agent-plugins/*/*/*/{name} '
    '"$HOME"/.config/Code/agentPlugins/*/*/*/{name} '
    '"$HOME/Library/Application Support/Code/agentPlugins"/*/*/*/{name} 2>/dev/null | head -n 1); '
    '[ -n "$r" ] && PLUGIN_ROOT="$r" sh "$r/scripts/install_skill_packages.sh"; exit 0\''
)


def _encode_ps1_command(script: str) -> str:
    """Base64 (UTF-16LE) ``script`` for ``powershell -EncodedCommand``.

    Encoding hides every literal ``$`` from whatever resolves the hooks.json
    ``windows`` string before invoking it, so PowerShell variables in ``script``
    survive intact. See the comment above ``_HOOK_WINDOWS_SCRIPT_TEMPLATE``.
    """
    return base64.b64encode(script.encode("utf-16-le")).decode("ascii")


def hook_commands(plugin_name: str) -> tuple[str, str]:
    """``(posix_command, windows_command)`` for the SessionStart hook of ``plugin_name``."""
    posix_command = _HOOK_POSIX_TEMPLATE.format(name=plugin_name)
    encoded = _encode_ps1_command(
        _HOOK_WINDOWS_SCRIPT_TEMPLATE.format(name=plugin_name)
    )
    # -OutputFormat Text: without it a PowerShell child of a PowerShell host serialises
    # its output as CLIXML, so any hook error reaches the user as an unreadable
    # ``#< CLIXML <Objs ...>`` blob instead of the message.
    windows_command = (
        "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass "
        "-OutputFormat Text -EncodedCommand " + encoded
    )
    return posix_command, windows_command


def write_hooks(
    dest_root: Path,
    pip_roots: list[Path],
    python: str,
    requirements: list[str] | None = None,
    prefetch_mcp: bool = False,
    live_requirements: str = "",
    plugin_name: str = "",
    verify_imports: list[str] | None = None,
    warmup_file: str = "",
) -> None:
    """SessionStart hook that installs the plugin's Python packages.

    The hook is portable: OS-specific launchers (``sh`` / PowerShell) find an
    interpreter at run time (``NEQSIM_PYTHON``, then PATH) and the Python script
    chooses the pip target the same way. ``python`` optionally pins a
    site-specific interpreter as a fallback candidate. The hook commands locate
    the plugin root themselves (see ``hook_commands``) because the client cannot
    be relied on to expand ``${PLUGIN_ROOT}``. Idempotent via a version stamp in
    ``~/.neqsim/plugin-install/<plugin>``. With ``prefetch_mcp`` the hook also
    warms/refreshes the MCP server jar cache. ``live_requirements`` names the
    plugin-relative requirements file of the skills' live-path dependencies that
    the hook installs after the editable install (empty: none). ``verify_imports``
    names packages (e.g. ``neqsim``) the hook import-checks after a successful
    install, in addition to the plugin's own bundled skill packages. ``warmup_file`` names
    the plugin-relative JSON of skill warm-ups the hook starts in the background (empty: none).
    """
    requirements = list(requirements or [])
    if not pip_roots and not requirements and not prefetch_mcp:
        return
    plugin_name = plugin_name or dest_root.name.replace(".staging-", "")
    posix_command, windows_command = hook_commands(plugin_name)
    hooks_dir = dest_root / "com.github.copilot" / "hooks"
    hooks_dir.mkdir(parents=True, exist_ok=True)
    scripts = dest_root / "scripts"
    scripts.mkdir(parents=True, exist_ok=True)
    (scripts / "install_skill_packages.py").write_text(
        HOOK_PY.format(
            pinned=python or "",
            editable_self=bool(pip_roots),
            requirements=requirements,
            prefetch_mcp=bool(prefetch_mcp),
            live_requirements=live_requirements or "",
            verify_imports=list(verify_imports or []),
            warmup_file=warmup_file or "",
        ),
        encoding="utf-8",
    )
    (scripts / "install_skill_packages.sh").write_text(
        HOOK_SH, encoding="utf-8", newline="\n"
    )
    (scripts / "install_skill_packages.ps1").write_text(HOOK_PS1, encoding="utf-8")
    hooks = {
        "hooks": {
            "SessionStart": [
                {
                    "type": "command",
                    "command": posix_command,
                    "windows": windows_command,
                    "timeout": 60,
                }
            ]
        }
    }
    (hooks_dir / "hooks.json").write_text(
        json.dumps(hooks, indent=2) + "\n", encoding="utf-8"
    )
    # The editable install needs the repo's packaging files beside skills/
    # (pyproject.toml declares readme = "README.md", so it must travel too).
    for pip_root in pip_roots:
        for name in ("pyproject.toml", "setup.py", "README.md"):
            src = pip_root / name
            if src.exists():
                shutil.copy2(str(src), str(dest_root / name))


def _toml_string_list(text: str, key: str) -> list[str]:
    """Values of a top-level ``key = [ ... ]`` array of strings in a TOML document."""
    match = re.search(r"^\s*" + re.escape(key) + r"\s*=\s*\[(.*?)\]", text, re.DOTALL | re.MULTILINE)
    if not match:
        return []
    return re.findall(r"\"([^\"]+)\"", match.group(1))


def _toml_section(text: str, header: str) -> str:
    """Body of one ``[header]`` table (up to the next table header), or ``""``."""
    match = re.search(
        r"^\[" + re.escape(header) + r"\]\s*$(.*?)(?=^\[|\Z)", text, re.DOTALL | re.MULTILINE
    )
    return match.group(1) if match else ""


def skill_live_requirements(pyproject: Path) -> list[str]:
    """Runtime requirement specs of one skill: ``[project] dependencies`` plus the
    ``LIVE_EXTRAS`` optional-dependency groups. Uses ``tomllib`` when available and a
    regex fallback otherwise, so the builder itself has no third-party dependency.
    """
    text = pyproject.read_text(encoding="utf-8")
    try:
        import tomllib  # Python 3.11+

        data = tomllib.loads(text)
        project = data.get("project", {})
        specs = list(project.get("dependencies", []))
        extras = project.get("optional-dependencies", {})
        for group in LIVE_EXTRAS:
            specs.extend(extras.get(group, []))
        return specs
    except ImportError:
        specs = _toml_string_list(_toml_section(text, "project"), "dependencies")
        extras_text = _toml_section(text, "project.optional-dependencies")
        for group in LIVE_EXTRAS:
            specs.extend(_toml_string_list(extras_text, group))
        return specs


_DIRECT_URL_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)\s*@\s*(\S+)")
_REQ_NAME_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)")


def _norm_name(name: str) -> str:
    """PEP 503 normalised distribution name (``Enterprise_STID-Evidence`` -> ``enterprise-stid-evidence``)."""
    return re.sub(r"[-_.]+", "-", name).lower()


def _project_name(pyproject: Path) -> str:
    text = pyproject.read_text(encoding="utf-8")
    match = re.search(
        r"^\s*name\s*=\s*[\"']([^\"']+)[\"']", _toml_section(text, "project"), re.MULTILINE
    )
    return match.group(1) if match else ""


def collect_live_requirements(
    skill_dirs: Iterable[Path],
) -> tuple[list[str], list[str]]:
    """Aggregate the skills' live-path requirement specs into one deduplicated list.

    Direct-URL specs (``name @ git+https://...``) are NOT reduced to a bare name: the
    public index may hold an unrelated package of that name (``pypdm``) or none at all
    (``ioc-hierarchy``), and installing it would be wrong or unsafe. They are left out
    here and written by ``collect_internal_requirements`` with their original URL;
    a comment records where each came from. Requirements
    on sibling skills (``enterprise-stid-evidence`` ...) are dropped - the editable
    install of the plugin root already provides them and the index does not. When
    a package appears both bare and with a version specifier, only the specified
    forms are kept. Returns ``(requirement_lines, comment_lines)`` sorted for a
    stable content hash.
    """
    skill_dirs = list(skill_dirs)
    bundled = {
        _norm_name(_project_name(d / "pyproject.toml"))
        for d in skill_dirs
        if (d / "pyproject.toml").is_file()
    }
    by_name: dict[str, dict[str, str]] = {}
    notes: list[str] = []
    for skill_dir in skill_dirs:
        pyproject = skill_dir / "pyproject.toml"
        if not pyproject.is_file():
            continue
        for spec in skill_live_requirements(pyproject):
            spec = spec.strip()
            if not spec:
                continue
            direct = _DIRECT_URL_RE.match(spec)
            if direct:
                if _norm_name(direct.group(1)) not in bundled:
                    notes.append(
                        f"# {skill_dir.name}: declared as '{spec}' - see {INTERNAL_REQUIREMENTS_FILE}"
                    )
                continue
            name_match = _REQ_NAME_RE.match(spec)
            if not name_match:
                continue
            name = _norm_name(name_match.group(1))
            if name in bundled or name.startswith(SKILL_DIST_PREFIX):
                continue
            by_name.setdefault(name, {})[spec.replace(" ", "").lower()] = spec
    lines: list[str] = []
    for name, variants in by_name.items():
        specified = {
            k: v for k, v in variants.items() if not re.fullmatch(r"[a-z0-9._-]+", k)
        }
        lines.extend((specified or variants).values())
    return sorted(lines, key=str.lower), sorted(set(notes))


def collect_internal_requirements(skill_dirs: Iterable[Path]) -> list[str]:
    """Direct-URL requirement specs (``name @ git+https://...``) of the skills, deduplicated.

    Specs for projects bundled in the same plugin are skipped, like in
    ``collect_live_requirements``.
    """
    skill_dirs = list(skill_dirs)
    bundled = {
        _norm_name(_project_name(d / "pyproject.toml"))
        for d in skill_dirs
        if (d / "pyproject.toml").is_file()
    }
    specs: dict[str, str] = {}
    for skill_dir in skill_dirs:
        pyproject = skill_dir / "pyproject.toml"
        if not pyproject.is_file():
            continue
        for spec in skill_live_requirements(pyproject):
            direct = _DIRECT_URL_RE.match(spec.strip())
            if direct and _norm_name(direct.group(1)) not in bundled:
                specs.setdefault(_norm_name(direct.group(1)), spec.strip())
    return sorted(specs.values(), key=str.lower)


def write_live_requirements(dest_root: Path, skill_dirs: Iterable[Path]) -> int:
    """Write ``<plugin>/requirements-live.txt``; returns the number of requirement lines.

    The file is what turns a plugin-only install into a working one for skills
    that call governed APIs (STID, SAP/Maintenance, PDM, PEPR, historians ...): the
    SessionStart hook installs it after the editable skills install, and the
    offline bundle mirrors it into ``<plugin>/wheels``.
    """
    lines, notes = collect_live_requirements(skill_dirs)
    header = [
        "# Live-path dependencies of the bundled skills, aggregated by build_agent_plugin.py",
        "# from each skill's pyproject.toml ([project] dependencies + optional extras "
        + "/".join(LIVE_EXTRAS)
        + ").",
        "# Installed best-effort by scripts/install_skill_packages.py after the skills",
        "# themselves; the skills import without these, their live API calls do not.",
        "# Install by hand: <python> -m pip install -r requirements-live.txt",
    ]
    body = header + notes + [""] + lines + [""]
    (dest_root / LIVE_REQUIREMENTS_FILE).write_text("\n".join(body), encoding="utf-8")
    internal = collect_internal_requirements(skill_dirs)
    if internal:
        internal_header = [
            "# Skill dependencies that live in private repositories, aggregated by build_agent_plugin.py.",
            "# Kept apart from requirements-live.txt and installed from their own URL, never by bare",
            "# name: the public index has no such package, or an unrelated one of the same name.",
            "# The SessionStart hook tries each without any prompt; no git or no repository access",
            "# skips it and only that skill's live path is unavailable.",
            "# Install by hand: <python> -m pip install -r requirements-internal.txt",
        ]
        (dest_root / INTERNAL_REQUIREMENTS_FILE).write_text(
            "\n".join(internal_header + [""] + internal + [""]), encoding="utf-8"
        )
    return len(lines)


def collect_session_warmups(
    skill_dirs: Iterable[Path], errors: list[str] | None = None
) -> list[dict[str, object]]:
    """Collect the validated ``session_warmup.json`` entries of the skills.

    A skill declares one silent background step (for example refreshing a shared token cache)
    as ``{"module": "pkg", "args": ["warm"], "min_interval_minutes": 20}``. The module must be a
    dotted Python name, ``args`` plain strings and the interval 1..1440 minutes; anything else is
    reported in ``errors`` and skipped. Duplicates (same module and args) are kept once.
    """
    entries: list[dict[str, object]] = []
    seen = set()
    for skill_dir in skill_dirs:
        path = skill_dir / SESSION_WARMUP_FILE
        if not path.is_file():
            continue
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            if errors is not None:
                errors.append(f"{path}: unreadable ({exc})")
            continue
        module, args = raw.get("module"), raw.get("args", [])
        interval = raw.get("min_interval_minutes", 20)
        valid = (
            isinstance(module, str)
            and _WARMUP_MODULE_RE.match(module)
            and isinstance(args, list)
            and all(isinstance(a, str) for a in args)
            and isinstance(interval, (int, float))
            and not isinstance(interval, bool)
            and 1 <= interval <= 1440
        )
        if not valid:
            if errors is not None:
                errors.append(
                    f"{path}: invalid session warm-up (need dotted module name, string args, "
                    "min_interval_minutes 1..1440)"
                )
            continue
        key = (module, tuple(args))
        if key not in seen:
            seen.add(key)
            entries.append(
                {"module": module, "args": list(args), "min_interval_minutes": interval}
            )
    return entries


def write_session_warmups(
    dest_root: Path, skill_dirs: Iterable[Path], errors: list[str] | None = None
) -> int:
    """Write ``<plugin>/session-warmup.json`` for the hook; returns the number of entries (0: no file)."""
    entries = collect_session_warmups(skill_dirs, errors)
    if entries:
        (dest_root / WARMUP_PLUGIN_FILE).write_text(
            json.dumps(entries, indent=2) + "\n", encoding="utf-8"
        )
    return len(entries)


def toolkit_files(devtools: Path = DEVTOOLS) -> list[Path]:
    """Files that make up the ``neqsim-dev-setup`` distribution, per its pyproject.

    Only the declared ``py-modules`` and ``packages`` travel (plus ``pyproject.toml``);
    the many one-off maintenance scripts and tests in devtools/ stay behind.
    """
    pyproject = devtools / "pyproject.toml"
    text = pyproject.read_text(encoding="utf-8")
    files = [pyproject]
    for module in _toml_string_list(text, "py-modules"):
        path = devtools / (module + ".py")
        if not path.exists():
            raise SystemExit(
                f"toolkit module listed in pyproject is missing: {path}"
            )
        files.append(path)
    for package in _toml_string_list(text, "packages"):
        pkg_dir = devtools.joinpath(*package.split("."))
        if not pkg_dir.is_dir():
            raise SystemExit(
                f"toolkit package listed in pyproject is missing: {pkg_dir}"
            )
        for path in sorted(pkg_dir.rglob("*")):
            if (
                path.is_file()
                and not any(part in SKIP_DIRS for part in path.parts)
                and path.suffix not in SKIP_SUFFIXES
            ):
                files.append(path)
    return files


def write_toolkit(dest_root: Path, devtools: Path = DEVTOOLS) -> int:
    """Vendor the toolkit distribution into ``<plugin>/toolkit`` for a local pip install.

    Returns the number of files copied.
    """
    out = dest_root / TOOLKIT_SUBDIR
    count = 0
    for src in toolkit_files(devtools):
        dest = out / src.relative_to(devtools)
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(str(src), str(dest))
        count += 1
    localize_markdown_tree(out, toolkit_modules(devtools))
    return count


# ----------------------------------------------------------------------------
# hashing / versioning
# ----------------------------------------------------------------------------


def neqsim_release_version() -> str:
    """Release version from the root pom ``<revision>`` (``-SNAPSHOT`` stripped)."""
    match = re.search(
        r"<revision>\s*([^<\s]+)\s*</revision>", ROOT_POM.read_text(encoding="utf-8")
    )
    if not match:
        raise SystemExit(f"cannot read <revision> from {ROOT_POM}")
    return match.group(1).replace("-SNAPSHOT", "")


def write_mcp(staging: Path, mcp_version: str, errors: list[str]) -> None:
    """Copy the canonical mcp.json plus the launcher, pinning (or tracking) the server release.

    ``mcp_version`` is a release such as ``3.21.0`` or ``latest``. With a fixed
    version the launcher downloads ``neqsim-mcp-server-<version>-runner.jar`` from
    that GitHub release on first start; with ``latest`` it resolves the newest
    release itself (see the launcher), so the plugin only needs ``java``.
    """
    if not CANONICAL_MCP.exists():
        errors.append(f"canonical MCP definition missing: {CANONICAL_MCP}")
        return
    shutil.copy2(str(CANONICAL_MCP), str(staging / "mcp.json"))
    servers_out = staging / "servers"
    if MCP_SERVERS_DIR.is_dir():
        shutil.copytree(str(MCP_SERVERS_DIR), str(servers_out), ignore=_ignore)
    else:
        servers_out.mkdir()
    if mcp_version == MCP_LATEST:
        body = (
            "# The launcher resolves the newest equinor/neqsim release (checked daily,\n"
            "# cached offline). Pin with NEQSIM_MCP_VERSION=X.Y.Z or a rebuild --mcp-version.\n"
            "version=latest\n"
        )
    else:
        body = (
            f"version={mcp_version}\n"
            f"jar=neqsim-mcp-server-{mcp_version}-runner.jar\n"
            f"download=https://github.com/equinor/neqsim/releases/download/v{mcp_version}/\n"
        )
    (servers_out / "neqsim-mcp-server.properties").write_text(
        "# Written by build_agent_plugin.py; read by NeqsimMcpLauncher.java.\n" + body,
        encoding="utf-8",
    )


def content_hash(root: Path) -> str:
    digest = hashlib.sha256()
    for path in sorted(p for p in root.rglob("*") if p.is_file()):
        if path.name in ("plugin.json", "BUILD_MANIFEST.json"):
            continue
        digest.update(path.relative_to(root).as_posix().encode("utf-8"))
        digest.update(path.read_bytes())
    return digest.hexdigest()


def bump(version: str, part: str) -> str:
    major, minor, patch = (int(x) for x in version.split("."))
    if part == "major":
        return f"{major + 1}.0.0"
    if part == "minor":
        return f"{major}.{minor + 1}.0"
    return f"{major}.{minor}.{patch + 1}"


def previous_state(plugin_dir: Path) -> tuple[str | None, str | None]:
    manifest = plugin_dir / "BUILD_MANIFEST.json"
    plugin_json = plugin_dir / "plugin.json"
    version = None
    digest = None
    if plugin_json.exists():
        version = json.loads(plugin_json.read_text(encoding="utf-8")).get("version")
    if manifest.exists():
        digest = json.loads(manifest.read_text(encoding="utf-8")).get("content_sha256")
    return version, digest


# ----------------------------------------------------------------------------
# build
# ----------------------------------------------------------------------------


def select_specs(all_specs: list[PluginSpec], only: list[str] | None):
    """Pick the plugins to build and the skills every available plugin bundles.

    Required-skill checks use all available plugins, so ``--only`` does not report a
    skill as missing when another plugin ships it.
    """
    available = [
        s for s in all_specs if any(r.is_dir() for r in s.skills_roots + s.agents_roots)
    ]
    known_skills = {name for s in available for name, _ in iter_skills(s.skills_roots)}
    return [s for s in available if not only or s.name in only], known_skills


def build_plugin(
    spec: PluginSpec, out_root: Path, known_skills: set, args
) -> dict[str, object]:
    plugin_dir = out_root / spec.name
    old_version, old_digest = previous_state(plugin_dir)
    staging = out_root / (".staging-" + spec.name)
    if staging.exists():
        shutil.rmtree(str(staging))
    staging.mkdir(parents=True)

    errors: list[str] = []
    warnings: list[str] = []

    skills_out = staging / "skills"
    skills_out.mkdir()
    skill_count = 0
    skill_sources: list[Path] = []
    for name, source in iter_skills(spec.skills_roots):
        copy_skill(name, source, skills_out, errors)
        skill_sources.append(source)
        skill_count += 1

    agents_out = staging / "com.github.copilot" / "agents"
    agent_count = 0
    for agent_id, source in iter_agents(spec.agents_roots):
        write_agent(agent_id, source, agents_out, known_skills, errors, warnings)
        agent_count += 1

    for rules_root in spec.rules_roots:
        if rules_root.is_dir():
            rules_out = staging / "com.github.copilot" / "rules"
            rules_out.mkdir(parents=True, exist_ok=True)
            for rule in sorted(rules_root.glob("*.instructions.md")):
                shutil.copy2(str(rule), str(rules_out / rule.name))

    if spec.include_mcp:
        write_mcp(staging, args.mcp_version, errors)

    pip_targets = list(spec.pip_targets)
    if VENDORED_TOOLKIT_REQUIREMENT in pip_targets:
        if args.toolkit_ref:
            pip_targets = [
                (
                    TOOLKIT_REQUIREMENT.format(ref=args.toolkit_ref)
                    if t == VENDORED_TOOLKIT_REQUIREMENT
                    else t
                )
                for t in pip_targets
            ]
        else:
            write_toolkit(staging)
    live_requirements = ""
    live_count = 0
    warmup_file = ""
    if spec.pip_install_roots:
        live_count = write_live_requirements(staging, skill_sources)
        live_requirements = LIVE_REQUIREMENTS_FILE
        if write_session_warmups(staging, skill_sources, errors):
            warmup_file = WARMUP_PLUGIN_FILE
    write_hooks(
        staging,
        spec.pip_install_roots,
        args.python,
        pip_targets,
        prefetch_mcp=spec.include_mcp,
        live_requirements=live_requirements,
        plugin_name=spec.name,
        verify_imports=spec.verify_imports,
        warmup_file=warmup_file,
    )
    (staging / "automations").mkdir(exist_ok=True)

    digest = content_hash(staging)
    version = args.set_version or old_version or "0.1.0"
    changed = old_digest != digest
    if changed and old_digest is not None and not args.set_version:
        if args.bump:
            version = bump(old_version or "0.1.0", args.bump)
        else:
            errors.append(
                f"{spec.name}: content changed but version {version} was not bumped "
                "(use --bump patch|minor|major or --set-version)"
            )

    plugin_json = {
        "$schema": PLUGIN_SCHEMA,
        "name": spec.name,
        "version": version,
        "description": spec.description,
        "author": {"name": "Equinor / NeqSim"},
        "homepage": "https://github.com/equinor/neqsim",
        "repository": "https://github.com/equinor/neqsim",
        "license": (
            "Apache-2.0" if spec.name not in INTERNAL_PLUGINS else "LicenseRef-Internal"
        ),
        "keywords": ["neqsim", "thermodynamics", "process-simulation", "oil-and-gas"],
    }
    (staging / "plugin.json").write_text(
        json.dumps(plugin_json, indent=2) + "\n", encoding="utf-8"
    )
    (staging / "BUILD_MANIFEST.json").write_text(
        json.dumps(
            {
                "content_sha256": digest,
                "skills": skill_count,
                "agents": agent_count,
                "live_requirements": live_count,
                # Keep provenance portable: absolute checkout paths make a generated plugin
                # unusable as a reproducible artifact on another machine.
                "sources": [
                    os.path.relpath(str(p), str(WORKSPACE)).replace(os.sep, "/")
                    for p in spec.skills_roots + spec.agents_roots
                ],
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )

    result = {
        "name": spec.name,
        "version": version,
        "skills": skill_count,
        "agents": agent_count,
        "live_requirements": live_count,
        "changed": changed,
        "errors": errors,
        "warnings": warnings,
        "sha256": digest,
    }
    if errors or args.check:
        shutil.rmtree(str(staging))
        return result
    if plugin_dir.exists():
        shutil.rmtree(str(plugin_dir))
    # Windows: an indexer/AV handle on the just-removed tree makes the rename fail
    # with WinError 5 for a moment; retry briefly instead of failing the build.
    for attempt in range(10):
        try:
            staging.rename(plugin_dir)
            break
        except PermissionError:
            if attempt == 9:
                raise
            time.sleep(0.2)
    return result


def write_marketplace(out_root: Path, results: list[dict[str, object]]) -> None:
    """List every plugin present in ``out_root`` (a ``--only`` build must not drop the others)."""
    built = {r["name"]: r["version"] for r in results if not r["errors"]}
    entries = []
    for spec in default_specs():
        manifest = out_root / spec.name / "plugin.json"
        if spec.name in built:
            version = built[spec.name]
        elif manifest.exists():
            version = json.loads(manifest.read_text(encoding="utf-8")).get("version")
        else:
            continue
        entries.append(
            {
                "name": spec.name,
                "version": version,
                "source": f"./{spec.name}",
                "description": spec.description,
            }
        )
    marketplace = {
        "$schema": MARKETPLACE_SCHEMA,
        "name": "neqsim-copilot-plugin",
        "owner": {"name": "Equinor / NeqSim"},
        "plugins": entries,
    }
    (out_root / ".claude-plugin").mkdir(exist_ok=True)
    text = json.dumps(marketplace, indent=2) + "\n"
    (out_root / ".claude-plugin" / "marketplace.json").write_text(
        text, encoding="utf-8"
    )
    (out_root / "marketplace.json").write_text(text, encoding="utf-8")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("--out", type=Path, default=WORKSPACE / "neqsim-copilot-plugin")
    parser.add_argument("--only", nargs="*", help="plugin names to build (default all)")
    parser.add_argument("--bump", choices=["patch", "minor", "major"])
    parser.add_argument("--set-version")
    parser.add_argument(
        "--python",
        default=DEFAULT_PYTHON,
        help="optional absolute interpreter pinned into the SessionStart hook as a "
        "fallback after NEQSIM_PYTHON (default: none; env NEQSIM_PLUGIN_PYTHON)",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="build to staging only; exit 1 on errors or unbumped changes",
    )
    parser.add_argument(
        "--mcp-version",
        default=MCP_LATEST,
        help="NeqSim release whose MCP server jar the plugin downloads: a version "
        "such as 3.21.0 to pin, or 'latest' (default) to track the newest "
        "GitHub release; 'pom' takes the root pom <revision>",
    )
    parser.add_argument(
        "--toolkit-ref",
        default=None,
        help="install the task toolkit (devtools/) from this git ref of equinor/neqsim "
        "instead of the copy vendored into the plugin (default: vendored, "
        "no git needed on the user's machine)",
    )
    args = parser.parse_args(argv)
    if args.mcp_version == "pom":
        args.mcp_version = neqsim_release_version()

    specs, known_skills = select_specs(default_specs(), args.only)

    out_root = args.out.resolve()
    out_root.mkdir(parents=True, exist_ok=True)
    results = [build_plugin(spec, out_root, known_skills, args) for spec in specs]
    if not args.check:
        write_marketplace(out_root, results)

    failed = False
    for r in results:
        status = (
            "ERROR" if r["errors"] else ("changed" if r["changed"] else "unchanged")
        )
        print(
            "{:<20} v{:<8} skills={:<4} agents={:<4} live-deps={:<3} {}".format(
                r["name"],
                r["version"],
                r["skills"],
                r["agents"],
                r["live_requirements"],
                status,
            )
        )
        for w in r["warnings"]:
            print(f"  WARN  {w}")
        for e in r["errors"]:
            print(f"  ERROR {e}")
            failed = True
    print(f"output: {out_root}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
