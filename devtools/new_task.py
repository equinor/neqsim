"""
new_task.py - Create a new task-solving workspace and task folders.

This script lives in devtools/ (tracked in git) and is always available
after cloning. It auto-creates the task_solve/ folder structure on first run.

Usage:
    neqsim new-task "JT cooling for rich gas"
    neqsim new-task "TEG dehydration sizing" --type B
    neqsim new-task "hydrate formation temperature" --type A --author "Your Name"
    neqsim new-task "task title" --prompt "verbatim user request"
    neqsim new-task "task title" --prompt-file path/to/request.txt
    neqsim new-task "task title" --prompt-file path/to/task_brief.docx   # or .md
    neqsim new-task "field study" --scale comprehensive --report-depth detailed
    neqsim new-task "field study" --notebooks "01_basis.ipynb,02_model.ipynb"
    neqsim new-task "field study" --intake-pause always
    neqsim new-task "field study" --config-file study_config.yaml
    neqsim new-task "PEPR title" --slug 2026-09-25_pepr_80298789_x   # exact folder name;
                                         # scaffolds around files already in it
    neqsim new-task --setup              # just create task_solve/ without a task
    neqsim new-task --list               # list existing tasks
    neqsim new-task --set-default-folder "D:/Engineering Tasks"
    neqsim new-task --set-default-folder cwd   # follow the terminal folder
    neqsim new-task --show-task-root     # print the resolved destination
    neqsim new-task "task title" --task-root "D:/One-off Studies"
    neqsim new-task "task title" --task-root .    # into the terminal folder
    neqsim new-task --reset-default-folder
    neqsim new-task --set-base-folder "D:/Engineering"
    neqsim new-task --show-base-folder
    neqsim new-task --reset-base-folder
    neqsim new-task --set-report-template "C:/…/company template.docx"
    neqsim new-task --show-report-template
    neqsim new-task --reset-report-template
    neqsim new-task --set-document-root "C:/…/Engineering Documents"
    neqsim new-task --show-document-root
    neqsim new-task --reset-document-root

Destination precedence: --task-root, NEQSIM_TASK_ROOT, saved task root,
saved base folder `tasks/`, installed setup profile root or profile base
`tasks/`, then the unsaved
<user-home>/neqsim-agentic-ai/tasks/ default. Settings:
<user-home>/.neqsim/task_defaults.json.
The short top-level equivalents are `neqsim --set-task-root PATH`,
`neqsim --show-task-root`, and `neqsim --reset-task-root`.
Select a shared parent with `neqsim --set-base-folder PATH`; tasks and source
documents use its `tasks/` and `docs/` children. The default base folder is
<user-home>/neqsim-agentic-ai and is not saved unless selected explicitly.

Word reports are built from the template resolved as: generate_report.py
--template PATH, NEQSIM_REPORT_TEMPLATE, then the saved `report_template`
setting. The short top-level equivalents are `neqsim --set-report-template
PATH`, `neqsim --show-report-template`, and `neqsim --reset-report-template`.

The document root is the folder agents read source documents from, including
every subfolder. It resolves as: explicit path, NEQSIM_DOCUMENT_ROOT, the
saved `document_root` setting, saved base `docs/`, installed setup profile
root or profile base `docs/`, then
the unsaved `<user-home>/neqsim-agentic-ai/docs/` default. The short top-level equivalents are
`neqsim --set-document-root PATH`, `neqsim --show-document-root`,
`neqsim --reset-document-root`, and `neqsim documents [PATTERN]` to search it.
"""

import argparse
import json
import os
import shutil
import subprocess
import sys
from collections import OrderedDict
from datetime import date

try:
    import quiet_subprocess

    quiet_subprocess.install()
except ImportError:
    pass


# ── Paths ────────────────────────────────────────────────
SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PROJECT_ROOT = os.path.dirname(SCRIPT_DIR)
CWD_TASK_ROOT = "."
CWD_ALIASES = ("cwd", "here", ".")
REPORT_TEMPLATE_EXTENSIONS = (".docx", ".dotx")

# Recorded by the tooling, not chosen by the user: never keeps the file alive.
BOOKKEEPING_SETTINGS = ("project_root",)


def task_defaults_path():
    """Return the user-level task destination configuration file."""
    return os.path.join(os.path.expanduser("~"), ".neqsim", "task_defaults.json")


def read_task_defaults():
    """Return the saved user settings, or an empty mapping when unset."""
    path = task_defaults_path()
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8-sig") as source:
        settings = json.load(source)
    if not isinstance(settings, dict):
        raise ValueError(f"{path} must contain a JSON object")
    return settings


def default_base_folder():
    """Return the conventional, unsaved base folder under the user's home."""
    return os.path.abspath(os.path.expanduser("~/neqsim-agentic-ai"))


def resolve_base_folder(base_folder=None):
    """Resolve the explicit, saved, profile, or conventional shared base folder."""
    if base_folder:
        return base_path(base_folder)
    return default_folder_choice("base_folder", read_task_defaults())[0]


def base_path(selected):
    """Expand a base setting or return the conventional unsaved default."""
    if selected is None:
        return default_base_folder()
    if not isinstance(selected, str) or not selected.strip():
        raise ValueError("Base folder must be a non-empty path string")
    return os.path.abspath(os.path.expandvars(os.path.expanduser(selected)))


def default_folder_choice(key, settings):
    """Return the base or child folder and its source after per-root overrides."""
    base = settings.get("base_folder")
    source = "saved base_folder"
    if base is None:
        from setup_profiles import profile_defaults

        profile = profile_defaults()
        if key in profile:
            return profile[key], "installed setup profile"
        base = profile.get("base_folder")
        source = "installed setup profile base folder" if base else "unsaved default"
    path = base_path(base)
    if key != "base_folder":
        path = os.path.join(path, "tasks" if key == "task_root" else "docs")
    return path, source


def root_choice(key, settings, explicit=None):
    """Return the effective absolute path and its source without touching disk."""
    from task_roots import _split

    env_key = "NEQSIM_" + key.upper()
    value, source = explicit, "explicit path"
    if not value:
        env = os.environ.get(env_key)
        values = _split(env) if key == "task_root" else ([env] if env else [])
        if values:
            value, source = values[0], env_key
        else:
            if settings is None:
                settings = read_task_defaults()
            value, source = settings.get(key), "saved " + key
            if key == "task_root" and value is None:
                roots = _split(settings.get("task_roots"))
                if roots:
                    value, source = roots[0], "first saved task_roots entry"
    if value is None:
        return default_folder_choice(key, settings)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(
            f"{key.replace('_', ' ').capitalize()} must be a non-empty path string"
        )
    if key == "task_root":
        value = _normalize_task_root(value)
    return os.path.abspath(os.path.expandvars(os.path.expanduser(value))), source


def default_task_solve_dir(project_root=None):
    """Return the task root, preferring explicit setup-profile defaults.

    An explicitly supplied project root retains the legacy checkout behavior.
    A profile's ``task_root`` takes precedence over its ``base_folder``.

    @param project_root optional legacy checkout or installation root
    @return the selected or conventional task root
    """
    if project_root is not None:
        if os.path.isfile(os.path.join(project_root, "pom.xml")):
            return os.path.join(project_root, "task_solve")
        return os.path.join(os.path.expanduser("~"), "neqsim_tasks")
    return default_folder_choice("task_root", read_task_defaults())[0]


def default_document_root():
    """Return the document root from saved base, profile, or home default."""
    return default_folder_choice("document_root", read_task_defaults())[0]


def save_default_base_folder(base_folder, *, clear_root_overrides=True):
    """Persist an explicitly selected base and create its standard subfolders."""
    if not isinstance(base_folder, str) or not base_folder.strip():
        raise ValueError("Base folder must be a non-empty path string")
    stored = resolve_base_folder(base_folder)
    ensure_folder(stored, "Base folder")
    ensure_folder(os.path.join(stored, "tasks"), "Task root")
    ensure_folder(os.path.join(stored, "docs"), "Document root")
    settings = read_task_defaults()
    settings["base_folder"] = stored
    if clear_root_overrides:
        for key in ("task_root", "task_roots", "document_root"):
            settings.pop(key, None)
    _write_task_defaults(settings)
    return stored


def clear_default_base_folder():
    """Remove saved base, task, and document roots without changing other settings."""
    settings = read_task_defaults()
    removed = False
    for key in ("base_folder", "task_root", "task_roots", "document_root"):
        if settings.pop(key, None) is not None:
            removed = True
    _write_task_defaults(settings)
    return removed


def _write_task_defaults(settings):
    """Persist user settings, removing the file once no setting remains."""
    path = task_defaults_path()
    if not any(key not in BOOKKEEPING_SETTINGS for key in settings):
        if os.path.exists(path):
            os.remove(path)
        return
    _write_file(path, json.dumps(settings, indent=2) + "\n")


def _normalize_task_root(task_root):
    """Map follow-the-terminal aliases onto the current working directory."""
    from task_roots import normalize_task_root_alias

    return normalize_task_root_alias(task_root)


def ensure_folder(path, label="Folder"):
    """Create a configured folder so a first-time setting is immediately usable.

    Never deletes, empties, or replaces anything: an existing folder is left
    exactly as it is, and a path occupied by a file is reported instead of being
    overwritten.

    Parameters
    ----------
    path : str
        Absolute folder path to create when it does not exist.
    label : str
        Human-readable name used in error messages.

    Returns
    -------
    bool
        True when the folder was created by this call, False when it existed.

    Raises
    ------
    ValueError
        If the path exists but is a file, or cannot be created.
    """
    if os.path.isdir(path):
        return False
    if os.path.exists(path):
        raise ValueError(f"{label} is a file, not a folder: {path}")
    try:
        os.makedirs(path, exist_ok=True)
    except OSError as error:
        raise ValueError(f"Could not create {label.lower()} {path}: {error}")
    return True


def add_folder_to_vscode_workspace(path):
    """Add a folder to the active VS Code workspace through the `code` CLI.

    Parameters
    ----------
    path : str
        Absolute folder to add to the last active VS Code window.

    Returns
    -------
    tuple of (bool, str)
        Whether the folder was handed to VS Code, and a reason when it was not.
    """
    if os.environ.get("NEQSIM_NO_VSCODE", "").strip():
        return False, "disabled by NEQSIM_NO_VSCODE"
    executable = shutil.which("code") or shutil.which("code-insiders")
    if not executable:
        return False, (
            "VS Code command line not found on PATH "
            "(run 'Shell Command: Install code command in PATH')"
        )
    try:
        completed = subprocess.run(
            [executable, "--add", path],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
        )
    except OSError as error:
        return False, f"Could not run {executable}: {error}"
    if completed.returncode != 0:
        detail = (completed.stdout or b"").decode("utf-8", "replace").strip()
        return False, detail or f"{executable} --add exited with {completed.returncode}"
    return True, ""


def open_folder_in_file_manager(path):
    """Open ``path`` in the OS file manager (Explorer / Finder / the default handler).

    Parameters
    ----------
    path : str
        Absolute folder to reveal. Must already exist.

    Returns
    -------
    tuple of (bool, str)
        Whether a file manager was launched, and a reason when it was not.
    """
    if os.environ.get("NEQSIM_NO_EXPLORER", "").strip():
        return False, "disabled by NEQSIM_NO_EXPLORER"
    if not os.path.isdir(path):
        return False, f"not a folder: {path}"
    try:
        if sys.platform.startswith("win"):
            os.startfile(path)
            return True, ""
        executable = "open" if sys.platform == "darwin" else shutil.which("xdg-open")
        if not executable:
            return False, "no file manager launcher found (xdg-open not on PATH)"
        completed = subprocess.run(
            [executable, path], stdout=subprocess.PIPE, stderr=subprocess.STDOUT
        )
    except OSError as error:
        return False, f"Could not open a file manager: {error}"
    if completed.returncode != 0:
        detail = (completed.stdout or b"").decode("utf-8", "replace").strip()
        return False, detail or f"{executable} exited with {completed.returncode}"
    return True, ""


def resolve_task_root(task_root=None):
    """Resolve the explicit, per-folder, saved, then shared default task root."""
    return root_choice("task_root", None, task_root)[0]


def save_default_task_root(task_root, create=True):
    """Persist an absolute task root, or '.' to follow the terminal folder.

    A folder that does not exist yet is created, so the setting a user just
    typed is usable straight away instead of failing at the first task.
    """
    if not task_root or not task_root.strip():
        raise ValueError("Task root must be a non-empty path string")
    stored = _normalize_task_root(task_root)
    if stored != CWD_TASK_ROOT:
        stored = resolve_task_root(task_root)
        if create:
            ensure_folder(stored, "Task root")
    settings = read_task_defaults()
    settings["task_root"] = stored
    _write_task_defaults(settings)
    return stored


def clear_default_task_root():
    """Remove the saved task root, keeping other settings intact."""
    settings = read_task_defaults()
    removed = settings.pop("task_root", None) is not None
    _write_task_defaults(settings)
    return removed


TASK_SOLVE_DIR = os.path.join(default_base_folder(), "tasks")
TEMPLATE_DIR = os.path.join(TASK_SOLVE_DIR, "TASK_TEMPLATE")


# Task folders carry a launcher, not a copy, of this generator.
VENDORED_GENERATOR_REL = "step3_report/generate_report.py"


def canonical_generator_path():
    """Return the absolute path of the one report generator everyone runs."""
    return os.path.join(
        SCRIPT_DIR, "task_template", "step3_report", "generate_report.py"
    )


def save_project_root():
    """Record this checkout so task folders elsewhere can find the tooling."""
    try:
        settings = read_task_defaults()
    except (OSError, ValueError):
        return None
    if settings.get("project_root") == PROJECT_ROOT:
        return PROJECT_ROOT
    settings["project_root"] = PROJECT_ROOT
    try:
        _write_task_defaults(settings)
    except OSError:
        return None
    return PROJECT_ROOT


def resolve_report_template(report_template=None):
    """Resolve explicit, environment, then saved-user Word report template.

    Returns an absolute path to an existing .docx/.dotx file, or None when no
    template is configured. Raises ValueError for a configured but unusable
    template so the branding failure is reported instead of silently dropped.

    Parameters
    ----------
    report_template : str or None
        Explicit template path that overrides environment and saved settings.

    Returns
    -------
    str or None
        Absolute template path, or None when the built-in styling applies.

    Raises
    ------
    ValueError
        If the resolved template is blank, not a Word file, or missing.
    """
    selected = report_template or os.environ.get("NEQSIM_REPORT_TEMPLATE")
    if not selected:
        selected = read_task_defaults().get("report_template")
    if selected is None:
        return None
    if not isinstance(selected, str) or not selected.strip():
        raise ValueError(
            "Report template must be a non-empty path to a .docx or .dotx file"
        )
    path = os.path.abspath(os.path.expandvars(os.path.expanduser(selected)))
    if os.path.splitext(path)[1].lower() not in REPORT_TEMPLATE_EXTENSIONS:
        raise ValueError(f"Report template must be a .docx or .dotx file: {path}")
    if not os.path.isfile(path):
        raise ValueError(f"Report template not found: {path}")
    return path


def save_default_report_template(report_template):
    """Persist the Word template every generated report should be built from."""
    if not report_template or not report_template.strip():
        raise ValueError(
            "Report template must be a non-empty path to a .docx or .dotx file"
        )
    stored = resolve_report_template(report_template)
    settings = read_task_defaults()
    settings["report_template"] = stored
    _write_task_defaults(settings)
    return stored


def clear_default_report_template():
    """Remove the saved report template, keeping other settings intact."""
    settings = read_task_defaults()
    removed = settings.pop("report_template", None) is not None
    _write_task_defaults(settings)
    return removed


def resolve_document_root(document_root=None, *, create_profile=True):
    """Resolve explicit, environment, saved, then base-folder document root.

    The document root is the folder agents read source documents from, and every
    subfolder below it is in scope. An installed setup profile supplies a
    default when no base folder or explicit root is configured. A profile
    document root takes precedence over a profile base folder. The conventional
    base-folder default is returned even before its directory exists; it is not
    created or persisted by this resolver. An explicitly configured but
    missing folder raises.

    Parameters
    ----------
    document_root : str or None
        Explicit folder that overrides environment and saved settings.

    create_profile : bool
        Create a profile-supplied root on use. Pass False for read-only diagnostics.

    Returns
    -------
    str
        Absolute folder path.

    Raises
    ------
    ValueError
        If the resolved document root is blank or a configured folder is missing.
    """
    path, source = root_choice("document_root", None, document_root)
    if source == "installed setup profile":
        if create_profile:
            ensure_folder(path, "Document root")
    elif source in ("explicit path", "NEQSIM_DOCUMENT_ROOT", "saved document_root"):
        if not os.path.isdir(path):
            raise ValueError(f"Document root folder not found: {path}")
    return path


def save_default_document_root(document_root, create=True):
    """Persist the folder every task reads source documents from.

    A folder that does not exist yet is created, so a user can point the setting
    at a new library and start filling it with standards and datasheets. A root
    that is configured but later disappears still raises on resolve, so the
    missing library is reported as a blocker rather than silently ignored.
    """
    if not document_root or not document_root.strip():
        raise ValueError("Document root must be a non-empty folder path")
    if create:
        ensure_folder(
            os.path.abspath(os.path.expandvars(os.path.expanduser(document_root))),
            "Document root",
        )
    stored = resolve_document_root(document_root)
    settings = read_task_defaults()
    settings["document_root"] = stored
    _write_task_defaults(settings)
    return stored


def clear_default_document_root():
    """Remove the saved document root, keeping other settings intact."""
    settings = read_task_defaults()
    removed = settings.pop("document_root", None) is not None
    _write_task_defaults(settings)
    return removed


def find_documents(pattern="", document_root=None, limit=0):
    """List documents under the configured document root and all subfolders.

    Parameters
    ----------
    pattern : str
        Case-insensitive words, each of which must occur in the path relative to
        the document root (so "API 521" finds "API STD 521 ..."). Empty lists
        every file.
    document_root : str or None
        Explicit folder that overrides environment and saved settings.
    limit : int
        Maximum number of matches to return; 0 returns all of them.

    Returns
    -------
    list of str
        Absolute file paths, sorted, from the root and every subfolder.
    """
    root = resolve_document_root(document_root)
    if root is None:
        raise ValueError(
            'No document root resolved. Set one with neqsim --set-document-root "PATH"'
        )
    needles = (pattern or "").lower().split()
    matches = []
    visited = set()
    # followlinks reaches a junction/symlink subfolder, which a library assembled
    # from several drives relies on; visited real paths stop the resulting cycles.
    for folder, subfolders, files in os.walk(root, followlinks=True):
        real = os.path.realpath(folder)
        if real in visited:
            subfolders[:] = []
            continue
        visited.add(real)
        subfolders[:] = sorted(name for name in subfolders if not name.startswith("."))
        for name in sorted(files):
            if name.startswith("."):
                continue
            path = os.path.join(folder, name)
            relative = os.path.relpath(path, root).lower()
            if not all(word in relative for word in needles):
                continue
            matches.append(path)
            if limit and len(matches) >= limit:
                return matches
    return matches


DOCUMENT_ROOT_INDEX_NAME = "document_root_index.md"

_DOCUMENT_INDEX_HEADER = """# Source Document Library Index

- Document root: {root}
- Indexed: {today}
- Files: {count} (root folder and every subfolder)

This library is **read-only**. Search it before reporting a standard, datasheet,
drawing, or vendor document as unavailable, then copy the documents this task
actually uses into a per-source subfolder here (`stid/`, `vendor/`, `literature/`,
`manual/`, ...) so the task folder stays self-contained.

```bash
neqsim documents "API 521"          # recursive search of the library
neqsim documents --index .          # refresh this index after the library changes
```

File names are indicative only: a document may cover standards its name does not
mention, so open a likely candidate before concluding the library lacks a source.
"""

_DOCUMENT_INDEX_NONE = """# Source Document Library Index

No source documents were found in the resolved document root. Work from the
documents the user supplies directly, and record unavailable sources as data
gaps in `results.json`.
"""

_DOCUMENT_INDEX_BLOCKED = """# Source Document Library Index

A document root is configured but could not be read, so no local source library
is available to this task:

    {error}

Report this as a blocker rather than silently working document-free. Fix the
setting with `neqsim --set-document-root "PATH"` or clear it with
`neqsim --reset-document-root`.
"""


def write_document_root_index(task_dir, document_root=None, limit=2000):
    """Write the task-local listing of the configured source-document library.

    Agents read the task folder, not the user settings, so a configured library
    stays invisible unless it is listed where they already look. The file is
    written even when the resolved default folder does not exist, so its absence
    never reads as "there was nothing to find".

    Parameters
    ----------
    task_dir : str
        Task folder that receives the index under step1_scope_and_research.
    document_root : str or None
        Explicit folder that overrides environment and saved settings.
    limit : int
        Maximum number of files listed; the rest are reported as a remainder.

    Returns
    -------
    str
        Path of the index file written.
    """
    path = os.path.join(
        task_dir, "step1_scope_and_research", "references", DOCUMENT_ROOT_INDEX_NAME
    )
    try:
        root = resolve_document_root(document_root)
    except (OSError, ValueError) as error:
        _write_file(path, _DOCUMENT_INDEX_BLOCKED.format(error=error))
        return path
    if root is None:
        _write_file(path, _DOCUMENT_INDEX_NONE)
        return path

    documents = find_documents(document_root=root) if os.path.isdir(root) else []
    sections = OrderedDict()
    for document in documents[:limit]:
        folder = os.path.dirname(os.path.relpath(document, root))
        sections.setdefault(folder.replace("\\", "/") or "(root)", []).append(
            os.path.basename(document)
        )

    lines = [
        _DOCUMENT_INDEX_HEADER.format(
            root=root, today=date.today().isoformat(), count=len(documents)
        )
    ]
    if not documents:
        lines.append("No source documents were found in this folder.\n")
    for folder, names in sections.items():
        lines.append(f"## {folder}\n")
        lines.extend(f"- {name}" for name in names)
        lines.append("")
    if len(documents) > limit:
        lines.append(
            f"_{len(documents) - limit} further file(s) not listed. Search them with "
            "`neqsim documents PATTERN`._\n"
        )
    _write_file(path, "\n".join(lines))
    return path


TASK_TYPES = {
    "A": "Property",
    "B": "Process",
    "C": "PVT",
    "D": "Standards",
    "E": "Feature",
    "F": "Design",
    "G": "Workflow",
}

# Synonyms accepted by --type besides the letter, so that an agent passing a
# descriptive type does not silently fall back to type B (Process).
TASK_TYPE_ALIASES = {
    "FIELD DEVELOPMENT": "F",
    "FIELD-DEVELOPMENT": "F",
    "EXPLORATION": "F",
    "FEL": "F",
    "ECONOMICS": "F",
    "CONCEPT": "F",
    "CONCEPT SELECTION": "F",
    "FLOW ASSURANCE": "B",
    "SIMULATION": "B",
    "STANDARD": "D",
    "COMPLIANCE": "D",
}


def resolve_task_type(value):
    """Resolve a task type given as letter, name or synonym to a letter code.

    Args:
        value: Raw --type argument (case-insensitive), for example ``F``,
            ``Design`` or ``field development``.

    Returns:
        The single-letter key of TASK_TYPES when recognised, otherwise the
        upper-cased input unchanged so the caller can warn about it.
    """
    key = str(value or "").strip().upper()
    if key in TASK_TYPES:
        return key
    for letter, name in TASK_TYPES.items():
        if key == name.upper():
            return letter
    return TASK_TYPE_ALIASES.get(key, key)


# ══════════════════════════════════════════════════════════
# Embedded templates — these are the "source of truth" so
# new users get them even though task_solve/ is gitignored.
# ══════════════════════════════════════════════════════════

WORKSPACE_README = r"""# AI-Supported Task Solving While Developing

This folder is a **local working area** for solving engineering tasks using the
3-step AI-assisted workflow. It is in `.gitignore` — nothing here is committed.
Each task gets its own subfolder with scope & research notes, simulation results,
figures, and reports.

## Quick Start

Open VS Code Copilot Chat and type:

```
@solve-task JT cooling for rich gas at 100 bara
```

That's it. The agent creates the folder, researches the topic, builds and runs
a simulation, validates the results, and generates reports (Word + HTML) — all
in one session. You solve advanced engineering tasks while simultaneously
improving the NeqSim toolbox.

> **Alternative:** If you prefer a manual step-by-step approach, run
> `neqsim new-task "your task"` and follow the prompts in the
> generated README.

---

## Prerequisites

| Requirement | Install / Setup | Used In |
|-------------|----------------|---------|
| Python 3.8+ | [python.org](https://python.org) | All steps |
| Java JDK 8+ | Bundled via `devtools/` setup | Step 2 simulations |
| NeqSim dev tools | `pip install -e devtools/` (from repo root) | Step 2 — boots the JVM and gives you `neqsim_dev_setup` |
| VS Code + GitHub Copilot Chat | VS Code marketplace | All steps |
| python-docx | `pip install python-docx matplotlib` | Step 3 reports |
| Google NotebookLM (optional) | [notebooklm.google.com](https://notebooklm.google.com) | Step 1 research (or use Copilot — see below) |

> **Important:** For the task-solving workflow use `pip install -e devtools/` — this
> installs the `neqsim_dev_setup` helper that boots the JVM from your local build.
> Do **not** use `pip install neqsim` here (that installs the released package, not
> your working copy).

**Quick setup (one-time):**

```powershell
cd path/to/neqsim
pip install -e devtools/          # installs neqsim_dev_setup for Jupyter
pip install python-docx matplotlib # for Word reports and plots
```

---

## Who Is This For?

### Path A: Process Engineer (I just want answers)

You have an engineering question — "What's the hydrate temperature for this
gas?" or "Size a 3-stage compressor train." You don't want to learn Java or git.

1. Open VS Code Copilot Chat
2. Type: `@solve-task hydrate temperature for wet gas at 100 bara`
3. The agent creates a folder, runs the simulation, and gives you results
4. Find reports in `task_solve/.../step3_report/`

### Path B: Developer (I want to extend NeqSim)

You're solving a task AND improving the NeqSim codebase. When the API is
missing something, you add it mid-task — new methods, equipment, or models.

1. Type: `@solve-task add JT coefficient method` (or run `neqsim new-task` for manual control)
2. Work through all 3 steps — the agent flags API gaps as it goes
3. Add the missing Java code, rebuild, and the notebook picks it up immediately
4. Promote reusable code back into `neqsim-process/src/main/`, `neqsim-process/src/test/`, or `examples/`

### Path C: Researcher (I need a technical assessment)

You're producing a deliverable — a report, technology screening, or design
study. The 3 steps map directly to a professional workflow.

1. Type: `@solve-task field development concept selection for deepwater gas`
2. Review and refine the scope and research notes the agent produces
3. Iterate on analysis — the agent refines until results validate
4. Run report generation to produce Word + HTML deliverables

### Path D: Other AI Tools (OpenAI Codex, Claude Code, Cursor, etc.)

The workflow is **not tied to VS Code Copilot Chat**. The script, folder
structure, templates, and report generator work from any terminal. Any AI
coding agent that can read files and run commands can drive the workflow.

**How to start a task from OpenAI Codex (or any AI agent):**

1. Run the setup: `neqsim new-task "your task" --type B`
2. Point the agent to the guide:
   ```
   Read docs/development/TASK_SOLVING_GUIDE.md for the full workflow.
   Read the task README at task_solve/YYYY-MM-DD_your_task/README.md.
   Follow the 3-step workflow: fill task_spec.md, create a notebook
   in step2_analysis/, then run step3_report/generate_report.py.
   ```
3. The AI agent reads the templates, fills in the task spec, creates notebooks,
   and runs the report generator — same output, different tool.

**What works everywhere** (no VS Code required):
- `neqsim new-task` — creates task folders
- `task_spec.md` — scope document (plain markdown)
- Jupyter notebooks — work in any Python environment
- `python step3_report/generate_report.py` — generates Word + HTML
- `git` + `gh pr create` — contributing back via PR

**What's VS Code Copilot-specific** (optional convenience):
- `@solve-task` agent — automates the full workflow (the agent reads
  `.github/agents/solve-task.agent.md` for its instructions)
- Specialist agents (`@thermo-fluid`, `@solve-process`, etc.)

---

## Common Task Examples

| Type | Example Tasks |
|------|--------------|
| **A - Property** | Density of CO2 at 200 bar; viscosity of MEG-water; JT coefficient for rich gas |
| **B - Process** | TEG dehydration unit; 3-stage compression; HP/LP separation train |
| **C - PVT** | CME test for reservoir oil; CCE at 100C; swelling test with CO2 injection |
| **D - Standards** | Wobbe index per ISO 6976; hydrocarbon dew point; AGA flow measurement |
| **E - Feature** | Add anti-surge to compressor; fix CPA solver for CO2-water; new property method |
| **F - Design** | Pipeline wall thickness per DNV; separator mechanical design; PSV sizing |
| **G - Workflow** | Field development concept selection; technology screening; design basis |

---

## Adaptive Complexity — One Workflow, Any Scale

The framework adapts automatically. You don't need to configure anything — the
agent scales its depth based on what you ask for:

| Scale | Example | What Happens |
|-------|---------|-------------|
| **Quick** | "density of CO2 at 200 bar" | Minimal task_spec, one notebook cell, brief summary — done in minutes |
| **Standard** | "TEG dehydration for 50 MMSCFD" | Full task_spec, complete notebook, Word + HTML reports |
| **Comprehensive** | "field development concept selection per NORSOK" | Detailed task_spec with all standards, multiple notebooks per discipline, full HTML report with navigation |

**The same `@solve-task` command handles all of these.** The agent reads your
request and decides how deep to go. Specify standards ("per DNV-OS-F101") and
deliverables ("with sensitivity analysis and cost estimate") to guide depth.

### Guiding the Analysis

You control the scope through your request — the more you specify, the deeper
the analysis. Compare:

- **Simple:** `@solve-task hydrate temperature for wet gas at 100 bara`
  → Quick calculation, one-page result

- **Medium:** `@solve-task hydrate temperature for wet gas at 100 bara, per NORSOK P-001, with inhibitor dosing curve`
  → Standard analysis with standards compliance and sensitivity plot

- **Full study:** `@solve-task field development flow assurance assessment per NORSOK P-001 and DNV-RP-F109, covering hydrate, wax, corrosion, and slugging for 50 km subsea tieback, deliver phase envelopes, inhibitor curves, pipeline profiles, and design basis document`
  → Multi-notebook comprehensive study with full deliverable set

---

## The 3-Step Workflow

```
 STEP 1                    STEP 2                    STEP 3
 Scope & Research          Analysis & Evaluation     Report

 Define standards,         Build simulation,         Word + HTML
 methods, deliverables     run, validate, iterate    deliverables

 Google NotebookLM         NeqSim API +              python-docx
  or Copilot               GitHub Copilot            + HTML template
 + open sources
                           Iteration is implicit:
 Build knowledge base      refine until validated
```

### Step 1: Scope & Research

This step has two parts: **define the scope** (what to do) and **research** (gather background).

#### Part A: Task Specification (scope)

Before any analysis, define what governs the work:

- **Applicable standards**: Which codes and standards apply? (e.g., NORSOK P-001,
  ISO 6976, DNV-OS-F101, API 520, ASME B31.3, company TR documents)
- **Calculation methods/models**: Which EOS, correlations, or pipe flow models
  to use? (e.g., SRK-CPA for polar systems, Beggs & Brill for multiphase flow,
  OLGA-style thermal-hydraulic)
- **Required deliverables**: What must the final output include? (e.g., phase
  envelopes, pressure profiles, sizing calculations, sensitivity plots, VFP tables)
- **Acceptance criteria**: Tolerances, design factors, safety margins, convergence
  targets (e.g., mass balance < 0.1%, design factor per DNV = 0.72)
- **Operating envelope**: Range of conditions to cover (pressures, temperatures,
  flow rates, compositions)

Fill in `step1_scope_and_research/task_spec.md` — this is the "brief" that
guides everything in Step 2.

#### Part B: Research (background knowledge)

**Providing literature papers and reference documents:**

If you have PDF papers, standards documents, lab reports, or other background
material, place them in the `step1_scope_and_research/references/` folder.
Then summarise their key contributions in `notes.md` under "Literature &
Reference Documents". See `references/README.md` for naming conventions and
tips on how the AI can use these files.

Use **either** Google NotebookLM or Copilot — or both:

**Option A: Google NotebookLM** (best for deep literature review)
- Upload PDFs from `step1_scope_and_research/references/` to NotebookLM
- Ask questions across all your sources at once
- Get cited answers with references back to source pages
- Paste findings into `notes.md`

**Option B: GitHub Copilot in VS Code** (best for code-adjacent research)
- Open Copilot Chat and ask research questions directly
- Copilot can search the web, read repo docs, and summarise findings
- For PDFs, extract pages as images using `devtools/pdf_to_figures.py`:
  ```bash
  python devtools/pdf_to_figures.py step1_scope_and_research/references/ --outdir figures/
  ```
  Then use `view_image` on the extracted PNGs to read diagrams, charts, and tables

**Copilot research workflow:**

1. Open VS Code Copilot Chat (Ctrl+Shift+I)
2. Paste this prompt:
   ```
   I'm researching [TOPIC] for a NeqSim task.
   Search the web and this repository for:
   1. Key physical principles and governing equations
   2. Typical operating ranges and design rules of thumb
   3. Relevant industry standards (API, ASME, ISO, NORSOK, DNV)
   4. What NeqSim classes/methods already exist for this
   Write the findings to step1_scope_and_research/notes.md in my task folder.
   ```
3. Review and refine — ask follow-up questions
4. Save the final notes in `step1_scope_and_research/`

### Step 2: Analysis & Evaluation

This step combines building, running, and validating the simulation in one
iterative flow. You don't need to separate "analysis" from "evaluation" — it's
a natural loop:

1. Build the simulation (notebook or Java test)
2. Run it and inspect results
3. Check physics (mass/energy balance, reasonable ranges)
4. Compare against reference data from Step 1
5. If results are off → adjust and rerun (iteration is implicit)
6. When satisfied → save final results and figures
7. **Create a benchmark validation notebook** (`XX_benchmark_validation.ipynb`)
   comparing NeqSim results against independent reference data (NIST, textbook,
   published cases, industry benchmarks). Include at least 3 data points, a
   parity/deviation plot, and save `benchmark_validation` to `results.json`.

All simulation code, results, and validation notes go to `step2_analysis/`.

### Step 3: Report (Word + HTML)

The deliverables are a **Word report** (`.docx`) and optionally an **HTML report**.

- Word report: formal document for sharing/review, generated via `generate_report.py`
- HTML report: interactive, navigable document — ideal for large workflows with
  many sections, embedded plots, and linked references
- Run: `python step3_report/generate_report.py`
- Both formats embed all figures from `figures/` directory

---

## VS Code Agent Quick Reference

| Agent | Best For | Example |
|-------|----------|---------|
| `@solve-task` | **Full 3-step workflow** (does everything) | "JT cooling for rich gas at 100 bara" |
| `@thermo-fluid` | Fluid setup, EOS, flash, properties | "Density of CO2-methane mix at 200 bar" |
| `@solve-process` | Complete simulation -> notebook | "TEG dehydration for 50 MMSCFD" |
| `@process-study-report` | Process-study report (stream tables, PFD/BFD, balances) from a model | "Report with PFDs for model.py, cases A and B" |
| `@pvt-simulation` | PVT lab experiments | "CME test at 100C for this oil" |
| `@gas-quality` | Gas standards (ISO, GPA) | "Wobbe index per ISO 6976" |
| `@mechanical-design` | Wall thickness, sizing | "20-inch pipe per DNV-OS-F101" |
| `@flow-assurance` | Hydrates, wax, corrosion | "Hydrate curve for wet gas at 100 bara" |
| `@safety-depressuring` | Blowdown, PSV, fire | "Fire-case blowdown for HP separator" |

---

## Contributing Back

### Minimum (everyone should do this)
Add a task log entry to `docs/development/TASK_LOG.md`.

### Medium (if you wrote a useful notebook)
Copy your notebook to `examples/notebooks/`.

### Full (if you extended the API)
Write a test in `neqsim-process/src/test/java/neqsim/` and run `mvnw.cmd test`.

### Create a Pull Request (if you want to contribute code or examples)

When your task produces reusable outputs — new methods, tests, notebooks, or
documentation — create a PR directly from the task:

```powershell
# 1. Create a branch from your current branch
git checkout -b task/your-task-name

# 2. Stage the files you want to contribute
git add neqsim-process/src/test/java/neqsim/...             # tests
git add examples/notebooks/your_notebook.ipynb # notebook

# 3. Commit and push
git commit -m "Add [description] from task solving workflow"
git push -u origin task/your-task-name

# 4. Create the PR (requires GitHub CLI: https://cli.github.com/)
gh pr create --title "Add [description]" --body "From task: [task title]"
```

> **Tip:** The `@solve-task` agent can do this for you — just ask
> "create a PR with the reusable outputs from this task".

---

## Troubleshooting

| Problem | Solution |
|---------|----------|
| `python` not found | Use `python3` or install Python from python.org |
| Copilot Chat doesn't know NeqSim | Start prompt with "Read CONTEXT.md for orientation" |
| Simulation gives wrong numbers | Check EOS choice, mixing rule, units (Kelvin vs Celsius!) |
| Want to share task with colleague | Zip the task folder and send it - it's self-contained |

---

## Large Workflows (e.g., Field Development, Class A Studies)

For complex tasks that span multiple engineering disciplines (field development
concept selection, design basis studies, technology screening, Class A/B
estimates), the framework scales naturally:

1. **Step 1 (Scope)** becomes critical — define ALL standards, methods, and
   deliverables upfront in `task_spec.md`. For Class A studies, this may
   reference 10+ standards and produce a detailed work breakdown.
2. **Step 2 (Analysis)** can contain multiple notebooks, each covering a
   sub-analysis (e.g., `01_reservoir_fluid.ipynb`, `02_pipeline_sizing.ipynb`,
   `03_process_train.ipynb`, `04_flow_assurance.ipynb`, `05_cost_estimation.ipynb`)
3. **Step 3 (Report)** produces a comprehensive HTML document with navigation
   sidebar, linking all sub-analyses — plus a Word summary for formal distribution

The task type **G (Workflow)** is intended for these multi-discipline studies.

### Example: Field Development Concept Selection

```
@solve-task field development concept selection for 200 MMSCFD deepwater gas,
  per NORSOK P-001, Z-013, L-001, and DNV-OS-F101.
  Evaluate subsea tieback vs. FPSO vs. fixed platform.
  Deliver: reservoir fluid characterization, process train sizing,
  pipeline hydraulics, flow assurance assessment (hydrate + wax + corrosion),
  mechanical design summary, CAPEX/OPEX ranking, and recommendation report.
```

This generates 5-8 notebooks, a full task_spec.md referencing all standards,
and a navigable HTML report — a complete engineering study.
"""

TASK_README = r"""# Task: [Title]

**Date:** YYYY-MM-DD
**Type:** A (Property) | B (Process) | C (PVT) | D (Standards) | E (Feature) | F (Design) | G (Workflow)
**Status:** In Progress | Complete

## Problem Statement

[Describe the engineering question or task]

---

## Step 1: Scope & Research

### Part A: Task Specification

Fill in `step1_scope_and_research/task_spec.md` before starting analysis.

- [ ] Applicable standards defined
- [ ] Calculation methods/models specified
- [ ] Required deliverables listed
- [ ] Acceptance criteria set
- [ ] Operating envelope defined

### Part B: Research

- [ ] Literature search completed
- [ ] Reference documents placed in `step1_scope_and_research/references/`
- [ ] Reference data collected
- [ ] Key sources documented in `step1_scope_and_research/notes.md`

**Providing literature papers and reference documents:**

If you have PDF papers, standards documents, lab reports, or other background
material, place them in the `step1_scope_and_research/references/` folder.
Then summarise their key contributions in `notes.md` under "Literature &
Reference Documents". See `references/README.md` for naming conventions and
tips on how the AI can use these files.

**Option A — Google NotebookLM** (upload PDFs, get cited answers):

```
I need to understand [TOPIC] for oil & gas process engineering.
Give me:
1. Key physical principles and governing equations
2. Typical operating ranges and design rules of thumb
3. Relevant industry standards (API, ASME, ISO, NORSOK, DNV)
4. Common correlations used in practice
5. Known limitations or edge cases
```

**Option B — VS Code Copilot Chat** (Ctrl+Shift+I, web search + repo context):

```
I'm researching [TOPIC] for a NeqSim task.
Read the task specification in step1_scope_and_research/task_spec.md first.
Search the web and this repository for:
1. Key physical principles and governing equations
2. Requirements from the specified standards
3. What NeqSim classes/methods already exist for this
Write the findings to step1_scope_and_research/notes.md in my task folder.
```

---

## Step 2: Analysis & Evaluation

- [ ] NeqSim simulation written (notebook or test)
- [ ] Results extracted and saved
- [ ] Results validated against references and acceptance criteria
- [ ] Physics checks passed (mass/energy balance, ranges)
- [ ] API gaps identified (if any)

The analysis and evaluation happen in one iterative loop — build, run, validate,
refine until results meet the acceptance criteria from Step 1.

**AI prompt - paste into VS Code Copilot Chat:**

```
I'm working on a task in task_solve/[THIS_FOLDER]/.
Read the task specification in step1_scope_and_research/task_spec.md.
Read the research notes in step1_scope_and_research/notes.md.

Task: [DESCRIBE YOUR TASK]

Create a Jupyter notebook in step2_analysis/ that:
1. Sets up the fluid system with appropriate EOS (per task spec)
2. Builds the process flowsheet
3. Runs the simulation
4. Validates results against acceptance criteria
5. Extracts key results and saves figures to figures/
```

**Which VS Code agent to use:**

| Task Type | Agent | Example prompt |
|-----------|-------|----------------|
| Fluid properties | `@thermo-fluid` | "Create a CPA fluid for gas with 5% MEG" |
| Process simulation | `@solve-process` | "3-stage compression from 5 to 150 bara" |
| Process-study report | `@process-study-report` | "Stream tables and PFDs for this model, two cases" |
| PVT study | `@pvt-simulation` | "CME test for reservoir fluid at 100C" |
| Gas quality | `@gas-quality` | "Wobbe index per ISO 6976 for this gas" |
| Mechanical design | `@mechanical-design` | "Wall thickness for 20-inch pipe per DNV" |
| Flow assurance | `@flow-assurance` | "Hydrate formation curve for wet gas" |
| Safety | `@safety-depressuring` | "Fire-case blowdown for HP separator" |

---

## Step 3: Report (Word + HTML)

The deliverables are a **Word report** (`.docx`) and optionally an **HTML report**.

- [ ] Figures saved to `figures/`
- [ ] Hand-written report prose in `step3_report/report_sections.json` (never edit `generate_report.py`)
- [ ] Report(s) generated in `step3_report/`
- [ ] `WORK_RECORD.md` generated and its narrative blocks filled
- [ ] All required deliverables from task spec produced
- [ ] Task logged in `docs/development/TASK_LOG.md`

**To generate reports:**

```powershell
pip install python-docx matplotlib    # one-time setup
python step3_report/generate_report.py
```

The report files are named after the report title (from `study.title` in
`study_config.yaml`, or `--title`), e.g. `Hydrate_margin_export_line.docx`, so a
deliverable is identifiable outside its task folder. The Word file is built from
the template saved with
`neqsim --set-report-template "PATH"` (check it with `neqsim --show-report-template`),
so it carries your organisation's styles, fonts, headers, and footers. Override
for one run with `--template "PATH"`, or ignore it with `--no-template`.

**The work record is generated with the report** (`step3_report/WORK_RECORD.md`).
Rebuild it alone with:

```powershell
neqsim work-record .          # run from the task folder
neqsim work-record . --check  # verify it is filled in
```

The report says what the answer is; the work record says how it was produced —
every script and notebook with its purpose and outputs, every source system and
collected document, the cached data files, an annotated folder map, and the
commands to reproduce the study. Write the `background`, `method`, and
`limitations` NARRATIVE blocks by hand; they are preserved on regeneration.
Declaring `analysis.scripts` and `inputs.data_sources` in `study_config.yaml`
is what turns the auto-built sections into a real method and data record.

**AI prompt - paste into VS Code Copilot Chat:**

```
Prepare the Step 3 report for this task with `neqsim report <this task folder>`.
Put hand-written prose (executive_summary, problem_description, approach, conclusions)
in step3_report/report_sections.json under "manual_sections"; do not open or edit
generate_report.py. Read step1_scope_and_research/task_spec.md for required deliverables.
Fill in the report sections with actual results from step2_analysis/.
Embed all figures from figures/.
Generate both Word (.docx) and HTML output.
```

---

## Key Results

[Summary of findings - fill in when complete]

---

## Saving Results for the Report (results.json)

The report generator (`step3_report/generate_report.py`) auto-reads a `results.json`
file from the task root. Add a cell at the end of your notebook to save results:

```python
import json, os, pathlib

# Resolve task directory from the notebook's own location
# (os.getcwd() is unreliable in VS Code notebooks — it returns workspace root)
NOTEBOOK_DIR = pathlib.Path(globals().get(
    "__vsc_ipynb_file__", os.path.abspath("step2_analysis/notebook.ipynb")
)).resolve().parent
TASK_DIR = NOTEBOOK_DIR.parent
FIGURES_DIR = TASK_DIR / "figures"
FIGURES_DIR.mkdir(exist_ok=True)

results = {
    "key_results": {
        # Add your key numerical results here (units in the key name)
        "outlet_temperature_C": 25.3,
        "pressure_drop_bar": 5.2,
        "power_kW": 1250.0,
    },
    "validation": {
        # Each check: True = pass, False = fail, or a numeric value
        "mass_balance_error_pct": 0.01,
        "energy_balance_error_pct": 0.5,
        "temperature_in_range": True,
        "pressure_positive": True,
        "acceptance_criteria_met": True,
    },
    "approach": "Used SRK EOS with classic mixing rule. Process: ...",
    "conclusions": "The analysis shows that ...",
    # Optional: custom figure captions (map filename -> caption text)
    "figure_captions": {
        # "my_plot.png": "Temperature and pressure profiles during simulation",
    },
    # Optional: key equations used in the analysis (rendered in reports)
    "equations": [
        # {"label": "Energy Balance", "latex": "Q = m C_p \\\\Delta T"},
    ],
    # Optional: custom tables (rendered in both Word and HTML)
    "tables": [
        # {"title": "Sensitivity Analysis",
        #  "headers": ["Parameter", "Base Case", "Low", "High"],
        #  "rows": [["Pressure (bar)", 60.0, 40.0, 80.0],
        #           ["Temperature (C)", 25.0, 15.0, 35.0]]}
    ],
    # Optional: references (rendered as numbered list in References section)
    "references": [
        # {"id": "Smith2019", "text": "Smith, J. (2019). CNG Tank Thermal Analysis. J. Energy Storage, 25, 100-115."},
        # {"id": "API521", "text": "API 521, 7th Edition (2020). Pressure-Relieving and Depressuring Systems."},
    ],
}

results_path = str(TASK_DIR / "results.json")
with open(results_path, "w") as f:
    json.dump(results, f, indent=2)
print(f"Results saved to {results_path}")
```

**Saving figures** — use `FIGURES_DIR` (set above) so plots end up in the right place:

```python
import matplotlib.pyplot as plt

fig, ax = plt.subplots()
ax.plot(x, y)
ax.set_xlabel("X Label")
ax.set_ylabel("Y Label")
fig.savefig(str(FIGURES_DIR / "my_plot.png"), dpi=150, bbox_inches="tight")
plt.show()
```

When you run `python step3_report/generate_report.py`, the Results and Validation
sections are auto-populated from this file. Figures in `figures/` are also embedded.
Equations from results.json are rendered with KaTeX in HTML and as native OMML
equations in Word (editable, scalable, matching document font). Falls back to
matplotlib images if latex2mathml/lxml/MML2OMML.XSL are unavailable.

---

## Contribute Back - Reusable Outputs

When your task is done, promote valuable work back into the repo so others
benefit. Check what applies:

- [ ] **Test** - Copy simulation to `neqsim-process/src/test/java/neqsim/` (proves it keeps working)
- [ ] **Notebook** - Copy notebook to `examples/notebooks/` (others can rerun it)
- [ ] **API extension** - New methods added to `neqsim-process/src/main/java/neqsim/`
- [ ] **Documentation** - Guide or recipe added to `docs/`
- [ ] **Task log** - Entry added to `docs/development/TASK_LOG.md`

Don't worry if you can't do all of these. Even just the task log entry helps
the next person (or AI session) find your solution.

### Create a Pull Request

If this task produced reusable code, tests, or notebooks, create a PR to
contribute them back:

```powershell
# Create a feature branch
git checkout -b task/[SHORT_NAME]

# Stage reusable outputs (pick what applies)
git add neqsim-process/src/test/java/neqsim/...              # new tests
git add examples/notebooks/...                 # example notebooks
git add docs/...                               # documentation
git add docs/development/TASK_LOG.md           # task log entry

# Commit and push
git commit -m "Add [description] from task: [TITLE]"
git push -u origin task/[SHORT_NAME]

# Create PR (requires GitHub CLI)
gh pr create --title "Add [description]" \\
  --body "From task-solving workflow: [TITLE]"
```

> **Tip:** Ask the `@solve-task` agent to do this:
> "create a PR with the test and notebook from this task"
"""

STEP1_NOTES = """# Step 1: Research Notes

## Sources

| # | Source | Type | Key Finding |
|---|--------|------|-------------|
| 1 | | | |

## Literature & Reference Documents

Place PDF papers, standards, and technical reports in the `references/` folder
next to this file. Then summarise each document's key contributions here.

**How to add a reference:**
1. Copy the PDF/document to `step1_scope_and_research/references/`
2. Add a row to the Sources table above
3. Write a brief summary below noting the relevant equations, data, or design rules

### Paper/Document Summaries

<!--
For each reference document, add a subsection like this:

### Smith (2019) — CNG Tank Thermal Analysis
- **File:** `references/Smith_2019_CNG_Tank_Thermal_Analysis.pdf`
- **Relevance:** Provides heat transfer correlations for compressed gas filling
- **Key equations:** Eq. 12 — convective HTC = 15-25 W/m2K for turbulent fill
- **Key data:** Table 3 — experimental fill temperatures vs. time
- **Limitations:** Only covers Type III tanks, ambient temperature 20C
-->

## Background

[Summary of the engineering context]

## Key Data / Correlations

[Reference values, correlations, experimental data]

## Open Questions

- [ ]
"""

REFERENCES_README = """# References Folder

Place literature papers, standards documents, and other reference material here.

## Where source documents come from

The resolved document root is recorded as `inputs.document_root` in
`study_config.yaml` and printed by `neqsim --show-document-root`. By default it
is `<user-home>/neqsim-agentic-ai/docs/`, unless a saved base folder or installed
setup profile supplies another root. The default is derived and is not saved.
That folder **and all its subfolders** are the source library for this task. Its
file listing is in `document_root_index.md` next to this README — read it before
concluding a standard or datasheet is unavailable.

```bash
neqsim --show-document-root       # show the configured or default library folder
neqsim documents "API 521"        # recursive search of the library
neqsim documents --index .        # refresh document_root_index.md
```

Search the library before reporting a standard, datasheet, or drawing as
unavailable. The library is read-only: copy the documents this task actually
uses into a per-source subfolder here (`stid/`, `vendor/`, `literature/`,
`manual/`, ...) so the task folder stays self-contained.

## What to put in this folder

- **PDF papers** -- journal articles, conference papers, technical reports
- **Standards excerpts** -- relevant sections from ASME, API, DNV, ISO, NORSOK, etc.
- **Company documents** -- TR documents, design basis, operating philosophy
- **Data sheets** -- equipment data sheets, material certificates
- **Lab reports** -- PVT reports, fluid analysis, corrosion test results

## How the AI uses these files

1. **PDF figure extraction (PREFERRED for visual content):** Use `devtools/pdf_to_figures.py`
   to convert PDF pages to PNG images, then use `view_image` to analyze engineering
   drawings, P&IDs, charts, data tables, and compressor maps:
   ```bash
   python devtools/pdf_to_figures.py step1_scope_and_research/references/ --outdir figures/
   ```
   This is the fastest way to make PDF content available for AI analysis.

2. **Google NotebookLM (recommended for deep literature review):** Upload the PDFs from this
   folder to NotebookLM. It can read, cross-reference, and cite multiple
   documents at once. Ask it targeted questions and paste the answers into
   `notes.md`.

3. **VS Code Copilot Chat:** Copilot can read text-based files (`.txt`, `.md`,
   `.csv`) placed here. For PDFs, first extract pages as images using
   `pdf_to_figures.py`, then use `view_image` to read the content.

4. **Manual notes:** Read the papers yourself and capture key equations,
   data points, and design rules in `notes.md` under the "Literature &
   Reference Documents" section.

## Naming convention

Use descriptive filenames that include author/org and year:

```
Smith_2019_CNG_Tank_Thermal_Analysis.pdf
API_521_6th_Ed_Relief_Systems.pdf
DNV-ST-F101_2021_Submarine_Pipelines.pdf
OperatorA_TR2000_Pressure_Vessel_Design.pdf
Lab_Report_Fluid_Analysis_2024.pdf
```

## Documenting references

After placing files here, add each to the Sources table in `notes.md`:

| # | Source | Type | Key Finding |
|---|--------|------|-------------|
| 1 | Smith (2019) -- see `references/Smith_2019_CNG_Tank_...pdf` | Paper | Heat transfer coefficient 15-25 W/m2K |
| 2 | API 521 6th Ed | Standard | Relief sizing per Section 5.4 |

And add structured entries to the `references` list in `results.json` so they
appear in the final report (see `results.json` schema in
docs/development/AGENT_REFERENCE.md, Part A).
"""

TASK_SPEC = """# Task Specification

This file defines the scope and requirements that guide the analysis in Step 2.
Fill this in before starting any simulation work.

## Objective

[State, in 2-4 sentences, what was asked and what the study must deliver. This
text is quoted at the top of the report under "Task", so write it as the task
statement a reader should see first.]

## Background

[Why the task was raised: the operational trigger, the decision it feeds, and any
constraint that frames it. Delete this section if the objective is
self-contained.]

## Applicable Standards

List the codes, standards, and company requirements that govern this task.

| Standard | Scope | Key Requirements |
|----------|-------|-----------------|
| | | |

Examples: NORSOK P-001, ISO 6976, DNV-OS-F101, API 520, ASME B31.3, Operator TR1414

## Calculation Methods & Models

Specify which methods, equations of state, and correlations to use.

- **Equation of State:** [e.g., SRK, PR, SRK-CPA for polar systems]
- **Pipe flow model:** [e.g., Beggs & Brill, OLGA-style, single-phase]
- **Heat transfer:** [e.g., adiabatic, U-value based, ambient loss]
- **Other correlations:** [e.g., API 520 for PSV sizing, NORSOK M-001 for materials]

## Required Deliverables

What must the final output include? Check all that apply and add specifics.

- [ ] Phase envelope / phase diagram
- [ ] Pressure-temperature profiles
- [ ] Equipment sizing calculations
- [ ] Sensitivity analysis (specify parameters)
- [ ] Comparison with reference/experimental data
- [ ] VFP tables
- [ ] Material selection
- [ ] Cost estimation
- [ ] Other: [specify]

## Acceptance Criteria

Define what \"good enough\" means for this task.

- **Mass balance tolerance:** [e.g., < 0.1%]
- **Energy balance tolerance:** [e.g., < 1%]
- **Design factor:** [e.g., 0.72 per DNV]
- **Safety margin:** [e.g., 10% on design pressure]
- **Convergence:** [e.g., solver residual < 1e-6]
- **Other:** [specify]

## Operating Envelope

Define the range of conditions to be covered.

| Parameter | Min | Design | Max | Unit |
|-----------|-----|--------|-----|------|
| Pressure | | | | bara |
| Temperature | | | | C |
| Flow rate | | | | kg/hr |
| Composition | | | | mol% |

## Input Data

Reference any input data files, lab reports, or composition tables.

- [ ] Fluid composition: [source]
- [ ] Operating conditions: [source]
- [ ] Equipment data: [source]
- [ ] Literature papers: [place PDFs in `references/` folder, summarise in `notes.md`]
- [ ] Other: [specify]

## Reference Fluid Compositions

Pick a starting composition or define your own. All values in mol%.

### Typical Lean Pipeline Gas

| Component | mol% |
|-----------|------|
| methane | 85.0 |
| ethane | 7.0 |
| propane | 3.0 |
| i-butane | 0.5 |
| n-butane | 0.5 |
| i-pentane | 0.1 |
| n-pentane | 0.1 |
| nitrogen | 1.5 |
| CO2 | 2.3 |

### Typical Rich Gas (with condensate potential)

| Component | mol% |
|-----------|------|
| methane | 75.0 |
| ethane | 10.0 |
| propane | 5.0 |
| i-butane | 1.5 |
| n-butane | 2.0 |
| i-pentane | 0.5 |
| n-pentane | 0.5 |
| n-hexane | 0.3 |
| nitrogen | 1.0 |
| CO2 | 4.2 |

### Typical Wet Gas (with water for hydrate/dehydration studies)

| Component | mol% |
|-----------|------|
| methane | 80.0 |
| ethane | 6.0 |
| propane | 3.0 |
| n-butane | 1.0 |
| CO2 | 2.0 |
| nitrogen | 1.0 |
| water | 7.0 |

### Typical CO2-Rich Stream (CCS)

| Component | mol% |
|-----------|------|
| CO2 | 95.0 |
| nitrogen | 2.0 |
| methane | 1.5 |
| water | 1.0 |
| H2S | 0.5 |

> **Note:** Adapt these to your specific project data. For oil systems with
> C7+ fractions, use the `@thermo-fluid` agent or define TBP/plus fractions.
"""

STUDY_CONFIG = "\n".join(
    [
        "# Study configuration for NeqSim task solver.",
        "# Values here override scale inferred from the prompt when an agent plans the task.",
        "",
        "study:",
        '  title: "[Title]"',
        '  task_type: "B"',
        "  scale: auto          # auto | quick | standard | comprehensive",
        "  mode: auto           # auto | screening | design | development",
        "  aace_class: auto     # auto | 5 | 4 | 3 | 2 | 1",
        "  fel_stage: auto      # auto | FEL-1 | FEL-2 | FEL-3",
        "  deliverable_mode: auto  # auto | answer-first | notebook-first | report-first",
        "",
        "intake:",
        "  pause_after_folder_creation: auto  # auto | always | never",
        "  ask_for_missing_info: true",
        "  allow_user_file_drop: true",
        "  confirm_before_notebooks: true",
        "",
        "inputs:",
        '  prompt_file: ""       # Optional task brief (.md/.txt/.docx) used as the original task prompt.',
        '  document_root: ""     # Source document library, root + all subfolders. Empty uses the configured default.',
        "  documents_required: false",
        "  document_extraction_required: auto  # auto | required | optional | skip",
        "  documents:",
        "    - path: step1_scope_and_research/references/",
        "      role: reference_documents",
        "      required: false",
        "      extraction: classify_extract_normalize_validate",
        "  data_sources_required: false  # true when the answer comes from source systems, not documents",
        "  data_sources: []",
        "  # Declare every source system the study reads so the report gate can check that",
        "  # captured evidence exists for each one.",
        "  #  - system: sap_maintenance   # historian | stid | sap_maintenance | pdm | synergi | lab | vendor",
        '  #    scope: "plant 1820, notifications 2015-2026"',
        "  #    access: read_only",
        "  #    evidence: step2_analysis/sap_pull.json",
        "",
        "analysis:",
        "  engine: auto           # auto | notebook | script | hybrid",
        "  resumable_jobs: false  # long source-system pulls must restart without re-reading everything",
        "  scripts: []",
        "  # Script-backed studies (API pulls, long batch jobs, non-NeqSim data analysis)",
        "  # declare their scripts here instead of notebooks, and set notebooks.required: false.",
        "  #  - file: 01_pull_source_data.py",
        "  #    purpose: Read the source systems and cache the raw records.",
        "  #    produces: step2_analysis/raw_records.json",
        "",
        "notebooks:",
        "  required: true                   # false for script-backed studies (see analysis.engine)",
        "  execution_required: true",
        "  execution_engine: neqsim_runner  # neqsim_runner | interactive | auto",
        "  runner_mode: execute             # execute | script",
        "  runner_max_retries: 3",
        "  runner_timeout_seconds: 3600",
        "  runner_max_parallel: 1           # JVM-heavy jobs should stay serial by default",
        "  runner_merge_results: true       # Merge multi-notebook results.json updates",
        "  require_successful_jobs: true    # Report gate warns on failed/timed-out jobs",
        "  isolated_subprocess: true",
        "  minimum_count: 1",
        "  plan:",
        "    - file: 01_main_analysis.ipynb",
        "      purpose: Main NeqSim model, result extraction, figures, and results.json.",
        "    - file: 02_benchmark_validation.ipynb",
        "      purpose: Independent benchmark checks when required by scale or scope.",
        "    - file: 03_uncertainty_and_risk.ipynb",
        "      purpose: Monte Carlo, tornado sensitivity, and risk register when applicable.",
        "",
        "report:",
        "  formats:",
        "    - docx",
        "    - html",
        "    # - pdf",
        "  depth: auto          # auto | brief | standard | detailed",
        "  language: en         # en (default) | nb/no | any ISO code",
        "  # Language of the report: section headings, cover labels, caption prefixes,",
        "  # and the document language used for spell-check. Write the study content in",
        "  # the same language. The scientific paper stays English.",
        "  include_paper: false",
        "  work_record: auto    # auto | required | skip -> step3_report/WORK_RECORD.md",
        "  # The work record is the method-and-provenance companion to the report: what was",
        "  # done, how, which data and scripts were used, and where every file lives.",
        "  # Build it with: neqsim work-record <task folder>",
        "  required_sections:",
        "    - executive_summary",
        "    - scope_and_standards",
        "    - information_sources   # how many documents from which source system",
        "    - methodology",
        "    - results",
        "    - discussion",
        "    - validation",
        "    - assumptions_and_gaps  # every assumption, and what was assumed where data was missing",
        "    - conclusions",
        "    - references",
        "",
        "quality_gates:",
        "  require_results_json: true",
        "  benchmark_validation: auto     # auto | required | optional | skip",
        "  benchmark_kind: auto           # auto | reference_data | peer_fleet | plant_data | none",
        "  provenance_closure: auto       # every declared data source must have captured evidence",
        "  work_record: auto              # auto | required | skip (method and data record)",
        "  human_review: auto             # auto | required | optional (decision-grade output)",
        "  uncertainty_analysis: auto     # auto | required | optional | skip",
        "  risk_register: auto            # auto | required | optional | skip",
        "  figure_discussion: required    # required | optional | skip",
        "  consistency_checker: required  # required | optional | skip",
        "  minimum_figures: 2",
        "  notebook_execution: required   # required | optional | skip",
        "",
    ]
)

STEP2_NOTES = """# Step 2: Analysis & Validation Notes

## Analysis Log

### Run 1 - YYYY-MM-DD

**Setup:**

**Results:**

**Validation against acceptance criteria:**

**Status:** Pass / Needs refinement

---

## Validation Summary

Fill this table as you validate each check. This maps directly to the
`validation` section in `results.json` and auto-populates the report.

| Check | Status | Value / Note |
|-------|--------|--------------|
| Mass balance (in = out +/- tolerance) | | |
| Energy balance | | |
| Temperatures in reasonable range | | |
| Pressures positive | | |
| Densities in expected range | | |
| Results consistent with literature | | |
| Acceptance criteria from task_spec met | | |
| Sensitivity to key parameters checked | | |
| All deliverables from task_spec produced | | |

## Sensitivity Analysis (if applicable)

Document any parameter sweeps performed:

| Parameter Varied | Range | Effect on Output | Conclusion |
|------------------|-------|------------------|------------|
| | | | |

## Comparison with Reference Data (if applicable)

| Source | Parameter | Reference Value | NeqSim Value | Deviation |
|--------|-----------|----------------|--------------|----------|
| | | | | |

## results.json Status

- [ ] results.json saved from notebook (see task README for pattern)
- [ ] key_results section populated with all key outputs
- [ ] validation section populated with all checks above
- [ ] approach and conclusions fields filled in
- [ ] figure_captions populated with custom captions for key plots
- [ ] figure_discussion populated for each decision-critical figure
      (observation, mechanism, implication, recommendation, linked_results)
- [ ] equations populated with key equations used in the analysis
- [ ] benchmark_validation populated if comparing against reference data
- [ ] uncertainty populated if sensitivity/Monte Carlo was performed
- [ ] risk_evaluation populated if risk assessment was performed
- [ ] Figures saved to figures/ using absolute TASK_DIR path (not os.getcwd!)
"""

GENERATE_REPORT = '''#!/usr/bin/env python3
"""Run the canonical NeqSim report generator against this task folder.

Task folders used to vendor a full copy of the generator, which then forked as
the generator improved — two tasks with identical results.json could render
different reports. This launcher keeps the familiar entry point while the code
stays in one place: <neqsim>/devtools/task_template/step3_report/.

    python step3_report/generate_report.py [--paper] [--template PATH]
    neqsim report .                              # identical

The generator is located via NEQSIM_PROJECT_ROOT, the path recorded when this
task was created, the saved project root in the user settings file
`<user-home>/.neqsim/task_defaults.json`, then a walk up from this file looking for a
NeqSim checkout.
"""
import json
import os
import runpy
import sys

TASK_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GENERATOR_HINT = r"__GENERATOR_HINT__"
RELATIVE = os.path.join("devtools", "task_template", "step3_report",
                        "generate_report.py")


def _saved_project_root():
    """Return the project root recorded by the task tooling, if any."""
    path = os.path.join(os.path.expanduser("~"), ".neqsim", "task_defaults.json")
    try:
        with open(path, "r", encoding="utf-8-sig") as handle:
            return json.load(handle).get("project_root") or ""
    except (OSError, ValueError, AttributeError):
        return ""


def _candidates():
    """Yield possible locations of the canonical generator, best first."""
    for root in (os.environ.get("NEQSIM_PROJECT_ROOT"), _saved_project_root()):
        if root:
            yield os.path.join(root, RELATIVE)
    if GENERATOR_HINT:
        yield GENERATOR_HINT
    # pip-installed toolkit (agent-plugin installs without a source checkout)
    try:
        import importlib.util
        spec = importlib.util.find_spec("task_template")
        for loc in (spec.submodule_search_locations or []) if spec else []:
            yield os.path.join(loc, "step3_report", "generate_report.py")
    except (ImportError, ValueError):
        pass
    here = os.path.abspath(__file__)
    for _ in range(8):
        parent = os.path.dirname(here)
        if parent == here:
            break
        here = parent
        if os.path.isfile(os.path.join(here, "pom.xml")):
            yield os.path.join(here, RELATIVE)


def _find_generator():
    """Return the first canonical generator that exists on disk."""
    for candidate in _candidates():
        if candidate and os.path.isfile(candidate):
            return os.path.abspath(candidate)
    return None


def main():
    """Execute the canonical generator with this task folder as the target."""
    generator = _find_generator()
    if not generator:
        print("ERROR: canonical report generator not found.")
        print("Set NEQSIM_PROJECT_ROOT to your NeqSim checkout, or run:")
        print('  neqsim report "{}"'.format(TASK_DIR))
        return 2
    argv = list(sys.argv[1:])
    if "--task-dir" not in argv:
        argv = ["--task-dir", TASK_DIR] + argv
    sys.argv = [generator] + argv
    runpy.run_path(generator, run_name="__main__")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
'''


# ══════════════════════════════════════════════════════════
# Functions
# ══════════════════════════════════════════════════════════


def slugify(title, max_length=60):
    """Convert a title to a folder-safe slug.

    The slug is capped at ``max_length`` characters (cut at a word boundary
    where possible) so the resulting task folder path stays well under the
    Windows 260-character limit once nested step folders are added.

    @param title the human-readable task title
    @param max_length the maximum slug length in characters
    @return a lowercase underscore-separated slug, truncated if needed
    """
    slug = title.lower().strip()
    for ch in ",:;!?()[]{}'\"/\\.":
        slug = slug.replace(ch, "")
    slug = slug.replace(" ", "_").replace("-", "_")
    while "__" in slug:
        slug = slug.replace("__", "_")
    slug = slug.strip("_")
    if len(slug) > max_length:
        cut = slug[:max_length]
        # Prefer to break at the last whole word to keep the slug readable.
        last_us = cut.rfind("_")
        if last_us >= max_length // 2:
            cut = cut[:last_us]
        slug = cut.strip("_")
    return slug


def _write_file(path, content):
    """Write content to a file, creating parent dirs as needed."""
    parent = os.path.dirname(path)
    if parent and not os.path.exists(parent):
        os.makedirs(parent)
    with open(path, "w", encoding="utf-8") as f:
        f.write(content)


def setup_workspace(task_root=None):
    """
    Create the task_solve/ folder with README and TASK_TEMPLATE.

    Safe to call multiple times — skips files that already exist.
    Returns True if anything was created.
    """
    task_root = resolve_task_root(task_root)
    template_dir = os.path.join(task_root, "TASK_TEMPLATE")
    created = False

    # Main README
    readme = os.path.join(task_root, "README.md")
    if not os.path.exists(readme):
        _write_file(readme, WORKSPACE_README)
        created = True

    # Template structure
    template_files = {
        os.path.join(TEMPLATE_DIR, "README.md"): TASK_README,
        os.path.join(TEMPLATE_DIR, "study_config.yaml"): STUDY_CONFIG,
        os.path.join(
            TEMPLATE_DIR, "step1_scope_and_research", "task_spec.md"
        ): TASK_SPEC,
        os.path.join(TEMPLATE_DIR, "step1_scope_and_research", "notes.md"): STEP1_NOTES,
        os.path.join(
            TEMPLATE_DIR, "step1_scope_and_research", "references", "README.md"
        ): REFERENCES_README,
        os.path.join(TEMPLATE_DIR, "step2_analysis", "notes.md"): STEP2_NOTES,
        os.path.join(TEMPLATE_DIR, "step2_analysis", ".gitkeep"): "",
        os.path.join(
            TEMPLATE_DIR, "step3_report", "generate_report.py"
        ): GENERATE_REPORT,
        os.path.join(TEMPLATE_DIR, "figures", ".gitkeep"): "",
    }

    for path, content in template_files.items():
        path = os.path.join(template_dir, os.path.relpath(path, TEMPLATE_DIR))
        if not os.path.exists(path):
            _write_file(path, content)
            created = True

    # Overlay tracked canonical templates from devtools/task_template/ if present.
    # These are the authoritative versions of files like starter notebooks, so
    # improvements made to devtools/task_template/ automatically propagate to
    # new tasks without updating the embedded strings in this script.
    # generate_report.py is deliberately NOT copied: tasks get a launcher shim
    # so the 4800-line generator has exactly one copy that everyone runs.
    canonical_dir = os.path.join(
        os.path.dirname(os.path.abspath(__file__)), "task_template"
    )
    if os.path.isdir(canonical_dir):
        for root, dirs, files in os.walk(canonical_dir):
            dirs[:] = [dirname for dirname in dirs if dirname != "__pycache__"]
            for fname in files:
                if fname.endswith((".pyc", ".pyo")):
                    continue
                src = os.path.join(root, fname)
                rel = os.path.relpath(src, canonical_dir)
                if rel.replace("\\", "/") == VENDORED_GENERATOR_REL:
                    continue
                dst = os.path.join(template_dir, rel)
                # Always overwrite with canonical version
                _write_file(dst, open(src, "r", encoding="utf-8").read())
                created = True

    # Always refresh the launcher so a template created before this change
    # stops carrying a full copy of the generator.
    _write_file(
        os.path.join(template_dir, "step3_report", "generate_report.py"),
        GENERATE_REPORT,
    )

    return created


def normalize_scale(scale):
    """Normalize task scale names used by agents and CLI users."""
    if not scale:
        return ""
    value = scale.strip().lower()
    aliases = {
        "auto": "auto",
        "quick": "quick",
        "screening": "quick",
        "standard": "standard",
        "design": "standard",
        "comprehensive": "comprehensive",
        "development": "comprehensive",
    }
    return aliases.get(value, "")


def normalize_intake_pause(intake_pause):
    """Normalize intake pause settings used by agents and CLI users."""
    if not intake_pause:
        return ""
    value = intake_pause.strip().lower()
    aliases = {
        "auto": "auto",
        "always": "always",
        "yes": "always",
        "true": "always",
        "on": "always",
        "never": "never",
        "no": "never",
        "false": "never",
        "off": "never",
    }
    return aliases.get(value, "")


def _yaml_quote(value):
    """Return a simple double-quoted YAML scalar."""
    text = str(value).replace("\\", "\\\\").replace('"', '\\"')
    text = text.replace("\r", " ").replace("\n", " ")
    return f'"{text}"'


def _replace_section_key(content, section, key, value):
    """Replace an indented YAML key inside a top-level section."""
    lines = content.splitlines()
    in_section = False
    section_marker = f"{section}:"
    key_marker = f"{key}:"
    for line_index, line in enumerate(lines):
        stripped = line.strip()
        if stripped == section_marker and not line.startswith(" "):
            in_section = True
            continue
        if in_section and stripped and not line.startswith(" "):
            in_section = False
        if in_section and stripped.startswith(key_marker):
            indent = line[: len(line) - len(line.lstrip())]
            lines[line_index] = f"{indent}{key}: {value}"
            return "\n".join(lines) + "\n"
    return content


def _scale_defaults(scale):
    """Return default mode, AACE class, FEL stage, and report depth for a scale."""
    defaults = {
        "quick": ("screening", "5", "FEL-1", "brief"),
        "standard": ("design", "3", "FEL-2", "standard"),
        "comprehensive": ("development", "2", "FEL-3", "detailed"),
    }
    return defaults.get(scale, ("auto", "auto", "auto", "auto"))


def _notebook_files_from_option(notebooks):
    """Parse --notebooks as either a count or comma/semicolon-separated files."""
    if not notebooks:
        return []
    text = notebooks.strip()
    if text.isdigit():
        count = max(1, int(text))
        return [f"{number:02d}_analysis.ipynb" for number in range(1, count + 1)]
    filenames = []
    for item in text.replace(";", ",").split(","):
        filename = item.strip()
        if not filename:
            continue
        if not filename.lower().endswith(".ipynb"):
            filename += ".ipynb"
        filenames.append(filename)
    return filenames


def _default_notebook_plan(scale):
    """Return a default notebook plan for explicit task scales."""
    if scale == "quick":
        return ["01_main_analysis.ipynb"]
    if scale == "standard":
        return ["01_main_analysis.ipynb", "02_benchmark_validation.ipynb"]
    if scale == "comprehensive":
        return [
            "01_scope_basis_and_fluid.ipynb",
            "02_process_simulation.ipynb",
            "03_benchmark_validation.ipynb",
            "04_uncertainty_and_risk.ipynb",
            "05_report_tables_and_figures.ipynb",
        ]
    return []


def _replace_notebook_plan(content, notebook_files):
    """Replace the notebooks.plan list in the YAML config."""
    if not notebook_files:
        return content
    lines = content.splitlines()
    updated = []
    line_index = 0
    while line_index < len(lines):
        line = lines[line_index]
        updated.append(line)
        if line.strip() == "plan:":
            plan_indent = len(line) - len(line.lstrip())
            line_index += 1
            while line_index < len(lines):
                next_line = lines[line_index]
                next_indent = len(next_line) - len(next_line.lstrip())
                if next_line.strip() and next_indent <= plan_indent:
                    break
                line_index += 1
            item_indent = " " * (plan_indent + 2)
            field_indent = " " * (plan_indent + 4)
            for number, filename in enumerate(notebook_files, 1):
                updated.append(f"{item_indent}- file: {_yaml_quote(filename)}")
                updated.append(
                    f"{field_indent}purpose: Notebook {number} from configured task plan."
                )
            continue
        line_index += 1
    return "\n".join(updated) + "\n"


def _apply_study_config_overrides(
    content, title, task_type, scale, report_depth, notebooks, intake_pause
):
    """Apply CLI/default values to study_config.yaml content."""
    content = _replace_section_key(content, "study", "title", _yaml_quote(title))
    content = _replace_section_key(
        content, "study", "task_type", _yaml_quote(task_type)
    )

    try:
        document_root = resolve_document_root()
    except (OSError, ValueError) as error:
        print(f"  WARNING: document root is not usable: {error}")
        document_root = None
    content = _replace_section_key(
        content, "inputs", "document_root", _yaml_quote(document_root or "")
    )

    normalized_scale = normalize_scale(scale)
    if normalized_scale:
        mode, aace_class, fel_stage, default_depth = _scale_defaults(normalized_scale)
        content = _replace_section_key(content, "study", "scale", normalized_scale)
        content = _replace_section_key(content, "study", "mode", mode)
        content = _replace_section_key(content, "study", "aace_class", aace_class)
        content = _replace_section_key(content, "study", "fel_stage", fel_stage)
        if not report_depth:
            report_depth = default_depth
        if normalized_scale == "comprehensive":
            content = _replace_section_key(
                content, "quality_gates", "benchmark_validation", "required"
            )
            content = _replace_section_key(
                content, "quality_gates", "uncertainty_analysis", "required"
            )
            content = _replace_section_key(
                content, "quality_gates", "risk_register", "required"
            )

    if report_depth:
        content = _replace_section_key(
            content, "report", "depth", report_depth.strip().lower()
        )

    normalized_intake_pause = normalize_intake_pause(intake_pause)
    if normalized_intake_pause:
        content = _replace_section_key(
            content, "intake", "pause_after_folder_creation", normalized_intake_pause
        )

    notebook_files = _notebook_files_from_option(notebooks)
    if not notebook_files and normalized_scale:
        notebook_files = _default_notebook_plan(normalized_scale)
    if notebook_files:
        content = _replace_section_key(
            content, "notebooks", "minimum_count", str(len(notebook_files))
        )
        content = _replace_notebook_plan(content, notebook_files)
    return content


def _seed_study_config(
    task_dir,
    title,
    task_type,
    scale,
    report_depth,
    notebooks,
    config_file,
    intake_pause,
):
    """Create or update study_config.yaml for a new task."""
    config_path = os.path.join(task_dir, "study_config.yaml")
    if config_file:
        source_path = os.path.abspath(config_file)
        try:
            with open(source_path, "r", encoding="utf-8") as source:
                content = source.read()
        except Exception as error:
            print(f"  WARNING: could not read --config-file: {error}")
            content = STUDY_CONFIG
    elif os.path.exists(config_path):
        with open(config_path, "r", encoding="utf-8") as existing:
            content = existing.read()
    else:
        content = STUDY_CONFIG

    content = _apply_study_config_overrides(
        content, title, task_type, scale, report_depth, notebooks, intake_pause
    )
    with open(config_path, "w", encoding="utf-8") as config:
        config.write(content)


def _docx_table_to_markdown(table):
    rows = []
    for row in table.rows:
        cells = [" ".join(cell.text.split()).replace("|", "\\|") for cell in row.cells]
        rows.append("| " + " | ".join(cells) + " |")
    if not rows:
        return ""
    width = len(table.rows[0].cells)
    rows.insert(1, "|" + "|".join(["---"] * width) + "|")
    return "\n".join(rows)


def _docx_to_markdown(path):
    """Convert a Word task brief to Markdown, keeping headings, lists and tables in order."""
    try:
        import docx
        from docx.table import Table
        from docx.text.paragraph import Paragraph
    except ImportError:
        raise ValueError(
            "Reading a .docx prompt file needs python-docx (pip install python-docx)"
        )
    document = docx.Document(path)
    blocks = []
    for child in document.element.body.iterchildren():
        tag = child.tag.rsplit("}", 1)[-1]
        if tag == "tbl":
            text = _docx_table_to_markdown(Table(child, document))
        elif tag == "p":
            paragraph = Paragraph(child, document)
            text = paragraph.text.strip()
            if not text:
                continue
            style = (
                paragraph.style.name if paragraph.style is not None else ""
            ).lower()
            if style == "title":
                text = "# " + text
            elif style.startswith("heading"):
                level = style.replace("heading", "").strip()
                text = "#" * (int(level) if level.isdigit() else 2) + " " + text
            elif "list" in style:
                text = ("1. " if "number" in style else "- ") + text
        else:
            continue
        if text:
            blocks.append(text)
    return "\n\n".join(blocks)


def read_prompt_file(path):
    """Return the text of a task brief as Markdown.

    A .docx brief is converted (headings, lists and tables in order); any other
    file is read as UTF-8 text, as before. Raises ValueError for a missing or
    unreadable file.
    """
    if not path or not os.path.isfile(path):
        raise ValueError(f"Prompt file not found: {path}")
    if os.path.splitext(path)[1].lower() == ".docx":
        return _docx_to_markdown(path)
    try:
        with open(path, "r", encoding="utf-8-sig") as f:
            return f.read()
    except UnicodeDecodeError:
        raise ValueError(
            f"Prompt file is not UTF-8 text or .docx: {path}. For a PDF, place it "
            "in references/ and extract it in Step 1."
        )


def _attach_prompt_file(task_dir, prompt_file):
    """Copy the brief into references/manual/ and record it in study_config.yaml."""
    manual_dir = os.path.join(
        task_dir, "step1_scope_and_research", "references", "manual"
    )
    os.makedirs(manual_dir, exist_ok=True)
    target = os.path.join(manual_dir, os.path.basename(prompt_file))
    shutil.copy2(prompt_file, target)
    relative = os.path.relpath(target, task_dir).replace("\\", "/")
    config_path = os.path.join(task_dir, "study_config.yaml")
    if os.path.exists(config_path):
        with open(config_path, "r", encoding="utf-8") as f:
            config = f.read()
        config = config.replace('prompt_file: ""', f'prompt_file: "{relative}"', 1)
        with open(config_path, "w", encoding="utf-8") as f:
            f.write(config)
    return relative


def _copy_template_missing(template_dir, task_dir, ignore):
    """Copy template files into an existing folder, never overwriting a file.

    @param template_dir the TASK_TEMPLATE folder
    @param task_dir the existing task folder
    @param ignore a shutil ignore callable
    """
    for root, dirs, files in os.walk(template_dir):
        skipped = ignore(root, dirs + files)
        dirs[:] = [d for d in dirs if d not in skipped]
        dest_root = os.path.join(task_dir, os.path.relpath(root, template_dir))
        os.makedirs(dest_root, exist_ok=True)
        for name in files:
            dest = os.path.join(dest_root, name)
            if name not in skipped and not os.path.exists(dest):
                shutil.copy2(os.path.join(root, name), dest)


def create_task(
    title,
    task_type="B",
    author="",
    prompt="",
    scale="",
    report_depth="",
    notebooks="",
    config_file="",
    intake_pause="",
    task_root=None,
    prompt_file="",
    slug="",
):
    """Create a new task folder from the template.

    Parameters
    ----------
    title : str
        Short task title (used for slug and headings).
    task_type : str
        One of A/B/C/D/E/F/G — see TASK_TYPES.
    author : str
        Optional author name written into README and report.
    prompt : str
        Optional verbatim user request. Written into user_input.md so the
        task can be reproduced from the original chat input.
    scale : str
        Optional task scale override: quick, standard, or comprehensive.
    report_depth : str
        Optional report detail override: brief, standard, or detailed.
    notebooks : str
        Optional notebook plan as a count or comma-separated notebook files.
    config_file : str
        Optional path to a study_config.yaml file to copy into the task.
    intake_pause : str
        Optional intake pause setting: auto, always, or never.
    task_root : str
        Optional parent folder overriding the environment and saved default.
    prompt_file : str
        Optional task brief (.md, .txt or .docx). Its text becomes the prompt
        when ``prompt`` is empty; the original is kept in references/manual/.
    slug : str
        Optional exact folder name. When the folder already exists but has not
        been scaffolded (no README.md) - e.g. created by a PEPR/M1 intake tool
        that downloaded attachments first - the template is filled in around
        the existing files instead of creating a second folder.
    """
    if prompt_file and not prompt:
        prompt = read_prompt_file(prompt_file)
    task_root = resolve_task_root(task_root)
    template_dir = os.path.join(task_root, "TASK_TEMPLATE")
    # Ensure workspace exists
    if not os.path.exists(template_dir):
        print(f"Setting up task workspace: {task_root}")
        setup_workspace(task_root)
        print()
    else:
        # Always refresh the canonical overlay so updates to
        # devtools/task_template/ propagate to new tasks without requiring
        # a full --setup re-run.
        setup_workspace(task_root)

    today = date.today().isoformat()
    slug = (slug or "").strip()
    if slug and (
        slug in (".", "..")
        or os.path.basename(slug) != slug
        or "/" in slug
        or "\\" in slug
    ):
        raise ValueError(f"--slug must be a single folder name, got: {slug}")
    folder_name = slug or f"{today}_{slugify(title)}"
    task_dir = os.path.join(task_root, folder_name)
    ignore = shutil.ignore_patterns("__pycache__", "*.pyc", "*.pyo")

    if os.path.exists(task_dir):
        if not slug or os.path.exists(os.path.join(task_dir, "README.md")):
            print(f"ERROR: Folder already exists: {task_dir}")
            sys.exit(1)
        # Pre-created by an intake tool: add the template without touching its files.
        _copy_template_missing(template_dir, task_dir, ignore)
        print(f"Scaffolding existing folder: {task_dir}")
    else:
        shutil.copytree(template_dir, task_dir, ignore=ignore)

    # Seed explicit task-depth configuration before the agent starts planning.
    _seed_study_config(
        task_dir,
        title,
        task_type,
        scale,
        report_depth,
        notebooks,
        config_file,
        intake_pause,
    )
    brief_path = _attach_prompt_file(task_dir, prompt_file) if prompt_file else ""

    # List the source-document library where agents already look, so a
    # configured root is discoverable without knowing the CLI exists.
    try:
        write_document_root_index(task_dir)
    except (OSError, ValueError) as error:
        print(f"  WARNING: could not index the document root: {error}")

    # Fill in the README
    readme_path = os.path.join(task_dir, "README.md")
    with open(readme_path, "r", encoding="utf-8") as f:
        content = f.read()

    type_label = "{} ({})".format(task_type, TASK_TYPES.get(task_type, ""))
    content = content.replace("[Title]", title)
    content = content.replace("YYYY-MM-DD", today)
    content = content.replace(
        "A (Property) | B (Process) | C (PVT) | D (Standards) | E (Feature) | F (Design) | G (Workflow)",
        type_label,
    )
    content = content.replace("task_solve/[THIS_FOLDER]", task_dir.replace("\\", "/"))
    content = content.replace("[THIS_FOLDER]", folder_name)
    if author:
        content = content.replace(
            "**Status:**",
            f"**Author:** {author}\n**Status:**",
        )

    with open(readme_path, "w", encoding="utf-8") as f:
        f.write(content)

    # Fill in the step1 notes
    notes_path = os.path.join(task_dir, "step1_scope_and_research", "notes.md")
    with open(notes_path, "r", encoding="utf-8") as f:
        notes = f.read()
    notes = notes.replace(
        "[Summary of the engineering context]",
        f"Task: {title}",
    )
    with open(notes_path, "w", encoding="utf-8") as f:
        f.write(notes)

    # Point the launcher at the canonical generator in this checkout, and
    # record the same root so later tooling can find it from anywhere.
    report_path = os.path.join(task_dir, "step3_report", "generate_report.py")
    with open(report_path, "r", encoding="utf-8") as f:
        report = f.read()
    report = report.replace("__GENERATOR_HINT__", canonical_generator_path())
    report = report.replace('TITLE = "Task Report"', f'TITLE = "{title}"')
    if author:
        report = report.replace('AUTHOR = ""', f'AUTHOR = "{author}"')
    with open(report_path, "w", encoding="utf-8") as f:
        f.write(report)
    save_project_root()

    # Seed user_input.md with the original user request so the task can be
    # reproduced from the same chat input. The agent should append clarifying
    # Q&A and follow-up instructions to this file as the conversation evolves.
    user_input_path = os.path.join(task_dir, "user_input.md")
    if os.path.exists(user_input_path):
        try:
            with open(user_input_path, "r", encoding="utf-8") as f:
                ui = f.read()
            from datetime import datetime

            stamp = datetime.now().strftime("%Y-%m-%d %H:%M")
            ui = ui.replace(
                "**Date/Time:** YYYY-MM-DD HH:MM", f"**Date/Time:** {stamp}"
            )
            if prompt:
                marker = "<!-- ORIGINAL_USER_PROMPT -->"
                placeholder_block = (
                    "<!-- ORIGINAL_USER_PROMPT -->\n"
                    "[Paste the user's original prompt here, verbatim. "
                    'Do not paraphrase, summarise,\nor "clean up" wording. '
                    "Include code blocks, file paths, numbers, units, and\n"
                    "typos as given.]"
                )
                if placeholder_block in ui:
                    ui = ui.replace(placeholder_block, marker + "\n" + prompt.strip())
            if brief_path:
                attachment = (
                    "- [List any files, images, PDFs, links, or pasted tables "
                    "the user provided]"
                )
                ui = ui.replace(
                    attachment,
                    f"- `{brief_path}` - task brief supplied with --prompt-file "
                    "(its text is the original request above)",
                    1,
                )
            with open(user_input_path, "w", encoding="utf-8") as f:
                f.write(ui)
        except Exception as e:
            print(f"  WARNING: could not seed user_input.md ({e})")
        else:
            # Fingerprint the seeded prompt so the validator can tell when the
            # append-only audit log was overwritten or recreated.
            try:
                from validate_task_results import record_prompt_fingerprint

                record_prompt_fingerprint(task_dir)
            except Exception as e:
                print(f"  WARNING: could not fingerprint user_input.md ({e})")

    # Pull controlled documents automatically when a retrieval backend is
    # configured (same zero-argument path agents use in chat). Non-fatal.
    try:
        from enterprise_stid_document_retrieval import doc_retriever

        retrieval = doc_retriever.retrieve_for_task(task_dir, quiet=True)
        if retrieval.get("status") == "ok":
            print(
                "  Documents: {} retrieved into step1_scope_and_research/references/stid/".format(
                    retrieval.get("documents_downloaded", 0)
                    + retrieval.get("documents_cached", 0)
                )
            )
        elif retrieval.get("status") not in (
            "no_backend",
            "disabled",
            "no_installation",
        ):
            print(
                "  Document retrieval {}: {}".format(
                    retrieval.get("status"), retrieval.get("message", "")
                )
            )
    except ImportError:
        pass  # enterprise-stid-document-retrieval not installed: nothing to retrieve
    except Exception as error:  # noqa: BLE001
        print(f"  WARNING: automatic document retrieval skipped ({str(error)[:120]})")

    print(f"Created: {task_dir}")
    print()
    print("Task input can be added before analysis starts:")
    print(f"  Config: {task_dir}/study_config.yaml")
    print(f"  Prompt/log: {task_dir}/user_input.md")
    print(f"  Document input: {task_dir}/step1_scope_and_research/references/")
    print("  Supported documents include PDFs, Word files, Excel stream tables,")
    print("  P&IDs, vendor data sheets, standards, and lab reports.")
    print(
        f"  Source library listed in: step1_scope_and_research/references/{DOCUMENT_ROOT_INDEX_NAME}"
    )
    intake_setting = normalize_intake_pause(intake_pause) or "auto"
    if intake_setting == "always":
        print(
            "  Intake pause: requested - wait for user confirmation before notebooks."
        )
    print()
    print("Next steps (pick one):")
    print()
    print("  Recommended - Let Copilot do everything:")
    print("    Open VS Code Copilot Chat and type:")
    print()
    print(f"    @solve-task {title}")
    print()
    print("  Alternative - Follow prompts manually:")
    print(f"    Open {task_dir}/README.md")
    print()
    return task_dir


def list_tasks(task_root=None):
    """List existing task folders."""
    task_root = resolve_task_root(task_root)
    if not os.path.exists(task_root):
        print(f"No task folder at {task_root}. Run: neqsim new-task --setup")
        return

    entries = sorted(os.listdir(task_root))
    tasks = [
        e
        for e in entries
        if os.path.isdir(os.path.join(task_root, e)) and e != "TASK_TEMPLATE"
    ]

    if not tasks:
        print('No tasks yet. Create one with: neqsim new-task "your task"')
    else:
        print(f"Tasks in {task_root}:")
        for t in tasks:
            readme = os.path.join(task_root, t, "README.md")
            status = ""
            if os.path.exists(readme):
                with open(readme, "r", encoding="utf-8") as f:
                    for line in f:
                        if "**Status:**" in line:
                            status = line.split("**Status:**")[-1].strip()
                            break
            print("  {} {}".format(t, f"[{status}]" if status else ""))


def main():
    """Handle destination settings before forwarding task creation arguments."""
    parser = argparse.ArgumentParser(add_help=False, allow_abbrev=False)
    parser.add_argument("--task-root")
    settings = parser.add_mutually_exclusive_group()
    settings.add_argument("--set-default-folder")
    settings.add_argument("--reset-default-folder", action="store_true")
    settings.add_argument("--show-task-root", action="store_true")
    settings.add_argument("--set-base-folder")
    settings.add_argument("--reset-base-folder", action="store_true")
    settings.add_argument("--show-base-folder", action="store_true")
    settings.add_argument("--set-report-template")
    settings.add_argument("--reset-report-template", action="store_true")
    settings.add_argument("--show-report-template", action="store_true")
    settings.add_argument("--set-document-root")
    settings.add_argument("--reset-document-root", action="store_true")
    settings.add_argument("--show-document-root", action="store_true")
    options, remaining = parser.parse_known_args()
    try:
        if options.set_base_folder is not None:
            print(
                f"Saved base folder: {save_default_base_folder(options.set_base_folder)}"
            )
            return
        if options.reset_base_folder:
            clear_default_base_folder()
            print(
                "Saved base, task-root, and document-root settings removed. "
                "Report-template settings and existing folders are unchanged."
            )
            return
        if options.show_base_folder:
            print(resolve_base_folder())
            return
        if options.set_default_folder is not None:
            stored = save_default_task_root(options.set_default_folder)
            if stored == CWD_TASK_ROOT:
                print("Saved default task folder: the terminal's current folder.")
            else:
                print(f"Saved default task folder: {stored}")
            return
        if options.reset_default_folder:
            clear_default_task_root()
            print("Saved default removed. Existing tasks are unchanged.")
            return
        if options.show_task_root:
            print(resolve_task_root(options.task_root))
            return
        if options.set_report_template is not None:
            print(
                f"Saved report template: {save_default_report_template(options.set_report_template)}"
            )
            return
        if options.reset_report_template:
            clear_default_report_template()
            print("Saved report template removed. Reports use built-in styling.")
            return
        if options.show_report_template:
            print(resolve_report_template() or "(none — reports use built-in styling)")
            return
        if options.set_document_root is not None:
            print(
                f"Saved document root: {save_default_document_root(options.set_document_root)}"
            )
            return
        if options.reset_document_root:
            clear_default_document_root()
            print("Saved document root removed.")
            return
        if options.show_document_root:
            print(resolve_document_root())
            return
        _main([sys.argv[0]] + remaining, options.task_root)
    except (OSError, ValueError, TypeError, AttributeError) as error:
        parser.error(str(error))


def _main(argv, task_root=None):
    """Run task commands using the selected output root."""
    if len(argv) < 2 or argv[1] in ("-h", "--help"):
        print(__doc__)
        sys.exit(0)

    if argv[1] == "--setup":
        if setup_workspace(task_root):
            print(f"Created task workspace at {resolve_task_root(task_root)}")
        else:
            print(f"Task workspace already exists at {resolve_task_root(task_root)}")
        print('\nCreate a task: neqsim new-task "your task title"')
        return

    if argv[1] == "--list":
        list_tasks(task_root)
        return

    title = argv[1]
    task_type = "B"
    author = ""
    prompt = ""
    prompt_file = ""
    scale = ""
    report_depth = ""
    notebooks = ""
    config_file = ""
    intake_pause = ""
    slug = ""

    i = 2
    while i < len(argv):
        if argv[i] == "--type" and i + 1 < len(argv):
            task_type = argv[i + 1].upper()
            i += 2
        elif argv[i] == "--author" and i + 1 < len(argv):
            author = argv[i + 1]
            i += 2
        elif argv[i] == "--prompt" and i + 1 < len(argv):
            prompt = argv[i + 1]
            i += 2
        elif argv[i] == "--prompt-file" and i + 1 < len(argv):
            try:
                prompt = read_prompt_file(argv[i + 1])
                prompt_file = argv[i + 1]
            except ValueError as e:
                print(f"WARNING: could not read --prompt-file: {e}")
            i += 2
        elif argv[i] == "--scale" and i + 1 < len(argv):
            scale = argv[i + 1]
            i += 2
        elif argv[i] == "--report-depth" and i + 1 < len(argv):
            report_depth = argv[i + 1]
            i += 2
        elif argv[i] == "--notebooks" and i + 1 < len(argv):
            notebooks = argv[i + 1]
            i += 2
        elif argv[i] == "--intake-pause" and i + 1 < len(argv):
            intake_pause = argv[i + 1]
            i += 2
        elif argv[i] == "--config-file" and i + 1 < len(argv):
            config_file = argv[i + 1]
            i += 2
        elif argv[i] == "--slug" and i + 1 < len(argv):
            slug = argv[i + 1]
            i += 2
        else:
            i += 1

    task_type = resolve_task_type(task_type)
    if task_type not in TASK_TYPES:
        print(
            "WARNING: Unknown task type '{}'. Valid: {}".format(
                task_type, ", ".join(sorted(TASK_TYPES.keys()))
            )
        )
        print("Using type B (Process) as default.")
        task_type = "B"

    if scale and not normalize_scale(scale):
        print(
            f"WARNING: Unknown scale '{scale}'. Valid: quick, standard, comprehensive."
        )
        print("Using scale auto-detection in study_config.yaml.")
        scale = ""

    if intake_pause and not normalize_intake_pause(intake_pause):
        print(
            f"WARNING: Unknown intake pause '{intake_pause}'. Valid: auto, always, never."
        )
        print("Using intake pause auto-detection in study_config.yaml.")
        intake_pause = ""

    create_task(
        title,
        task_type,
        author,
        prompt,
        scale,
        report_depth,
        notebooks,
        config_file,
        intake_pause,
        task_root=task_root,
        prompt_file=prompt_file,
        slug=slug,
    )


if __name__ == "__main__":
    main()
