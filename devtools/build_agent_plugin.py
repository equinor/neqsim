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

try:
    from pip._vendor.packaging.requirements import InvalidRequirement, Requirement
except ImportError:
    from packaging.requirements import InvalidRequirement, Requirement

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
SKILL_RUNTIME_CHECKS_FILE = "skill-runtime-checks.json"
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
        errors.append(f"skill dir '{source.name}' != name '{name}' ({source})")
    dest = dest_root / name
    if dest.exists():
        errors.append(f"duplicate skill name '{name}' from {source}")
        return
    shutil.copytree(str(source), str(dest), ignore=_ignore)
    rewrite_repo_links(source, dest)
    localize_markdown_tree(dest)


SKILL_BLOCK_HEADING = "## Skills for this agent"


def _context_skills(content: str) -> list[str]:
    value = af.parse_frontmatter(content).get("context_skills")
    if isinstance(value, str):
        value = [value] if value else []
    return [s for s in (af.strip_yaml_scalar(v) for v in value or []) if s]


def _mentions(body: str, skill: str) -> bool:
    return re.search(r"(?<![\w-])" + re.escape(skill) + r"(?![\w-])", body) is not None


def add_skill_loading_block(content: str) -> str:
    """Make front-matter-only skill declarations visible to the running agent.

    VS Code ignores ``required_skills`` and ``context_skills`` in agent front
    matter, so a skill named only there is never opened. When any declared
    skill is missing from the body, insert one generated section after the
    front matter that lists every declared skill. The wording avoids the
    ``Loaded skills`` forms that ``agent_frontmatter`` parses as required.
    """
    front, body = af.split_frontmatter(content)
    if front is None or SKILL_BLOCK_HEADING in body:
        return content
    required = af.extract_required_skills(content)
    context = [s for s in _context_skills(content) if s not in required]
    if all(_mentions(body, s) for s in required + context):
        return content
    lines = [
        SKILL_BLOCK_HEADING,
        "",
        "Generated from this agent's front matter. Open each skill by name"
        " with the skill tool.",
        "",
    ]
    if required:
        lines.append(
            "- Load before starting: " + ", ".join(f"`{s}`" for s in required) + "."
        )
    if context:
        lines.append(
            "- Also load when the task touches their topic: "
            + ", ".join(f"`{s}`" for s in context)
            + "."
        )
    head = content[: len(content) - len(body)]
    return head + "\n".join(lines) + "\n\n" + body.lstrip("\r\n")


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
    for skill in _context_skills(content):
        if skill not in known_skills:
            warnings.append(
                f"{agent_id}: context skill '{skill}' not in any bundled plugin"
            )
    content = add_skill_loading_block(content)
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(content, encoding="utf-8")


HOOK_PY = '''"""Configure and run the plugin's bundled installer."""
import sys

import plugin_installer as installer

installer.PINNED_PYTHON = {pinned!r}
installer.EDITABLE_SELF = {editable_self!r}
installer.REQUIREMENTS = {requirements!r}
installer.PREFETCH_MCP = {prefetch_mcp!r}
installer.LIVE_REQUIREMENTS = {live_requirements!r}
installer.VERIFY_IMPORTS = {verify_imports!r}
installer.WARMUP_FILE = {warmup_file!r}

if __name__ == "__main__":
    sys.exit(installer.main())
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
# install roots (``.vscode/agent-plugins/<host>/<owner>/<marketplace>/<name>``
# under the user's home folder, or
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
    be relied on to expand ``${PLUGIN_ROOT}``. Idempotent via a version stamp under
    the user's home directory at ``.neqsim/plugin-install/<plugin>``. With
    ``prefetch_mcp`` the hook also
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
    shutil.copyfile(
        REPO_ROOT / "devtools" / "plugin_installer.py", scripts / "plugin_installer.py"
    )
    shutil.copyfile(
        REPO_ROOT / "devtools" / "java_locator.py", scripts / "java_locator.py"
    )
    shutil.copyfile(
        REPO_ROOT / "devtools" / "quiet_subprocess.py", scripts / "quiet_subprocess.py"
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
    match = re.search(
        r"^\s*" + re.escape(key) + r"\s*=\s*\[(.*?)\]", text, re.DOTALL | re.MULTILINE
    )
    if not match:
        return []
    return re.findall(r"\"([^\"]+)\"", match.group(1))


def _toml_section(text: str, header: str) -> str:
    """Body of one ``[header]`` table (up to the next table header), or ``""``."""
    match = re.search(
        r"^\[" + re.escape(header) + r"\]\s*$(.*?)(?=^\[|\Z)",
        text,
        re.DOTALL | re.MULTILINE,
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


def skill_required_dependencies(pyproject: Path) -> list[str]:
    """Return a skill project's mandatory dependencies, excluding optional extras."""
    text = pyproject.read_text(encoding="utf-8")
    try:
        import tomllib

        project = tomllib.loads(text).get("project", {})
        return list(project.get("dependencies", []))
    except ImportError:
        return _toml_string_list(_toml_section(text, "project"), "dependencies")


_DIRECT_URL_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)\s*@\s*(\S+)")
_REQ_NAME_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)")


def _norm_name(name: str) -> str:
    """PEP 503 normalised distribution name (``Enterprise_STID-Evidence`` -> ``enterprise-stid-evidence``)."""
    return re.sub(r"[-_.]+", "-", name).lower()


def _project_name(pyproject: Path) -> str:
    text = pyproject.read_text(encoding="utf-8")
    match = re.search(
        r"^\s*name\s*=\s*[\"']([^\"']+)[\"']",
        _toml_section(text, "project"),
        re.MULTILINE,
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


def _declared_skill_packages(skill: Path) -> list[str]:
    """Return Python requirements declared in a skill's frontmatter."""
    try:
        metadata = af.parse_frontmatter((skill / "SKILL.md").read_text(encoding="utf-8"))
    except OSError:
        return []
    requirements = set()
    for key in ("python_packages", "required_packages"):
        declared = metadata.get(key, [])
        if isinstance(declared, str):
            declared = [declared]
        for item in declared if isinstance(declared, list) else []:
            if item.strip():
                requirements.add(item.strip())
    return sorted(requirements, key=str.lower)


def _declared_skill_dependencies(skill: Path) -> list[str]:
    """Return other skills listed as required in the skill's frontmatter."""
    try:
        metadata = af.parse_frontmatter((skill / "SKILL.md").read_text(encoding="utf-8"))
    except OSError:
        return []
    required = metadata.get("required_skills", [])
    if isinstance(required, str):
        required = [required]
    return sorted(
        {item.strip().strip("\"'") for item in required if item.strip()}
        if isinstance(required, list)
        else set(),
        key=str.lower,
    )


def skill_runtime_checks(
    skill_dirs: Iterable[Path],
    all_skill_dirs: Iterable[Path] | None = None,
    warnings: list[str] | None = None,
) -> dict[str, dict[str, list[str]]]:
    """Map each skill to imports and transitive requirements from required skills."""
    skill_dirs = list(skill_dirs)
    all_skill_dirs = list(all_skill_dirs or skill_dirs)
    packages_by_skill = {
        skill.name: sorted(
            path.parent.name
            for path in (skill / "src").glob("*/__init__.py")
        )
        for skill in all_skill_dirs
    }
    dependencies_by_skill = {}
    skill_by_distribution = {}
    required_skills_by_skill = {}
    skill_by_name = {}
    for skill in all_skill_dirs:
        skill_by_name.setdefault(skill.name, skill)
        pyproject = skill / "pyproject.toml"
        dependencies = _declared_skill_packages(skill)
        if pyproject.is_file():
            distribution = _project_name(pyproject)
            if distribution:
                skill_by_distribution[_norm_name(distribution)] = skill.name
            dependencies += skill_required_dependencies(pyproject)
        dependencies_by_skill[skill.name] = []
        for spec in dependencies:
            try:
                Requirement(spec)
            except InvalidRequirement:
                message = (
                    f"{skill.name}: invalid Python requirement {spec!r}; not checked"
                )
                if warnings is None:
                    print(f"WARNING: {message}", file=sys.stderr)
                else:
                    warnings.append(message)
            else:
                dependencies_by_skill[skill.name].append(spec)
        required_skills_by_skill[skill.name] = _declared_skill_dependencies(skill)

    checks = {}
    for skill in skill_dirs:
        packages = set()
        requirements = set()
        visited = set()
        required_skills = set()
        missing_skills = set()
        pending = [skill.name]
        while pending:
            name = pending.pop()
            if name in visited:
                continue
            visited.add(name)
            if name != skill.name:
                required_skills.add(name)
            packages.update(packages_by_skill.get(name, []))
            for spec in dependencies_by_skill.get(name, []):
                match = _REQ_NAME_RE.match(spec.strip())
                if not match:
                    continue
                dependency = skill_by_distribution.get(_norm_name(match.group(1)))
                if dependency:
                    if dependency not in visited:
                        pending.append(dependency)
                    continue
                requirements.add(spec.strip())
            for dependency in required_skills_by_skill.get(name, []):
                if dependency not in skill_by_name:
                    missing_skills.add(dependency)
                elif dependency not in visited:
                    pending.append(dependency)
        checks[skill.name] = {
            "packages": sorted(packages),
            "requirements": sorted(requirements, key=str.lower),
            "required_skills": sorted(required_skills, key=str.lower),
            "missing_skills": sorted(missing_skills, key=str.lower),
        }
    return checks


def write_skill_runtime_checks(
    dest_root: Path,
    skill_dirs: Iterable[Path],
    all_skill_dirs: Iterable[Path] | None = None,
    warnings: list[str] | None = None,
) -> None:
    """Write the runtime checks used to determine per-skill installation readiness."""
    data = {
        "schema_version": 2,
        "skills": skill_runtime_checks(skill_dirs, all_skill_dirs, warnings),
    }
    (dest_root / SKILL_RUNTIME_CHECKS_FILE).write_text(
        json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )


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
            raise SystemExit(f"toolkit module listed in pyproject is missing: {path}")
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
    spec: PluginSpec,
    out_root: Path,
    known_skills: set,
    args,
    all_skill_dirs: Iterable[Path] | None = None,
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
        write_skill_runtime_checks(staging, skill_sources, all_skill_dirs, warnings)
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

    all_specs = default_specs()
    specs, known_skills = select_specs(all_specs, args.only)
    all_skill_dirs = [
        skill
        for available_spec in all_specs
        for _, skill in iter_skills(available_spec.skills_roots)
    ]

    out_root = args.out.resolve()
    out_root.mkdir(parents=True, exist_ok=True)
    results = [
        build_plugin(spec, out_root, known_skills, args, all_skill_dirs)
        for spec in specs
    ]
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
