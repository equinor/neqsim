#!/usr/bin/env python3
"""Resolve the folders that hold solved task folders.

Task folders do not have to live in the repository: `neqsim --set-task-root`
stores a destination in `<user-home>/.neqsim/task_defaults.json` and NEQSIM_TASK_ROOT
overrides it per shell. Cross-task tooling (search, audit, index, bulk
validation) must look in the same places the task creator writes to, otherwise
it silently reports on a stale corpus.

Resolution order, most specific first:
  1. explicit roots passed by the caller (``--task-root``) — exclusive
  2. NEQSIM_TASK_ROOT (may list several roots separated by os.pathsep)
  3. ``task_root`` and ``task_roots`` in the user settings file
  4. ``tasks/`` under the saved base folder
  5. an installed setup profile root or its ``base_folder``/``tasks/``, then
     the unsaved ``<user-home>/neqsim-agentic-ai/tasks`` default when no
     configured root resolves to an existing directory

An explicit root replaces the others so a write command only touches the folder
it was pointed at. Otherwise environment and saved roots are kept together, so
a corpus split across several destinations is searched as one. If none of
those roots resolves to an existing directory, the configured profile or
conventional default is used. The task creator writes to the first environment
root, then the saved singular root, then the first saved plural root, before
considering the default.

Usage:
    from task_roots import resolve_task_roots, find_task_folders
    folders = find_task_folders(resolve_task_roots(args.task_root))
"""

import argparse
import json
import os
from pathlib import Path

SETTINGS_FILE = Path.home() / ".neqsim" / "task_defaults.json"

# Support folders inside a task root that are not themselves tasks.
NON_TASK_FOLDERS = {"TASK_TEMPLATE", ".task_template", "runner_output", "__pycache__"}


def _settings():
    """Return the saved task settings, or an empty dict when unreadable."""
    try:
        with open(SETTINGS_FILE, "r", encoding="utf-8-sig") as handle:
            data = json.load(handle)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _split(value, path_list=True):
    """Split a root list, keeping separators inside double-quoted paths."""
    if not value:
        return []
    if isinstance(value, (list, tuple)):
        return [str(item) for item in value if str(item).strip()]
    text = str(value)
    if not path_list:
        return [text] if text.strip() else []
    parts = []
    start = 0
    quoted = False
    for index, character in enumerate(text):
        if character == '"':
            quoted = not quoted
        elif character == os.pathsep and not quoted:
            parts.append(text[start:index])
            start = index + 1
    parts.append(text[start:])
    return [part for part in parts if part.strip()]


def normalize_task_root_alias(value):
    """Normalize quotes, whitespace and terminal aliases for both resolvers."""
    text = str(value).strip().strip('"')
    return "." if text.lower() in ("cwd", "here", ".") or text == "$PWD" else text


def _normalize(value):
    """Expand a configured root; '.' means the current working directory."""
    text = normalize_task_root_alias(value)
    if not text:
        return None
    if text == ".":
        return Path.cwd()
    return Path(os.path.expandvars(os.path.expanduser(text)))


def resolve_task_roots(explicit=None, include_repo=True):
    """Return every existing task root, most specific first, deduplicated.

    Explicit roots are exclusive: a caller that names a root gets only that
    root, so a write command cannot reach task folders it was not pointed at.
    """
    explicit_roots = _split(explicit, path_list=False)
    if explicit_roots:
        candidates = explicit_roots
    else:
        candidates = list(_split(os.environ.get("NEQSIM_TASK_ROOT")))
        settings = _settings()
        candidates.extend(_split(settings.get("task_root"), path_list=False))
        candidates.extend(_split(settings.get("task_roots")))

    roots = []
    seen = set()
    for candidate in candidates:
        try:
            path = _normalize(candidate)
            if path is None:
                continue
            resolved = path.resolve()
            if not resolved.is_dir():
                continue
        except (OSError, RuntimeError, ValueError):
            # Keep healthy roots when a configured path is inaccessible,
            # malformed (for example, contains an embedded NUL), or has a
            # symlink loop; older pathlib versions raise RuntimeError for loops.
            continue
        key = str(resolved).lower() if os.name == "nt" else str(resolved)
        if key in seen:
            continue
        seen.add(key)
        roots.append(resolved)
    if include_repo and not explicit_roots and not roots:
        from new_task import default_task_solve_dir

        return resolve_task_roots([default_task_solve_dir()], include_repo=False)
    return roots


def is_task_folder(path):
    """Return True when a folder looks like a task folder rather than clutter."""
    if path.name.startswith(".") or path.name in NON_TASK_FOLDERS:
        return False
    markers = (
        "results.json",
        "study_config.yaml",
        "step1_scope_and_research",
        "step2_analysis",
        "step3_report",
        "task_spec.md",
    )
    try:
        return path.is_dir() and any((path / marker).exists() for marker in markers)
    except OSError:
        # An inaccessible entry must not suppress discovery of healthy tasks.
        return False


def find_task_folders(roots=None, explicit=None):
    """Return all task folders across the given roots, newest name last.

    When the same folder name exists in several roots the first root wins, so
    an explicit ``--task-root`` shadows a duplicate in the saved default.
    """
    if roots is None:
        roots = resolve_task_roots(explicit)
    folders = []
    by_name = {}
    for root in roots:
        try:
            entries = sorted(root.iterdir())
        except OSError:
            continue
        for entry in entries:
            if not is_task_folder(entry):
                continue
            if entry.name in by_name:
                continue
            by_name[entry.name] = entry
            folders.append(entry)
    folders.sort(key=lambda p: p.name)
    return folders


def duplicate_task_folders(roots=None, explicit=None):
    """Return {folder name: [paths]} for task folders present in several roots."""
    if roots is None:
        roots = resolve_task_roots(explicit)
    seen = {}
    for root in roots:
        try:
            entries = sorted(root.iterdir())
        except OSError:
            continue
        for entry in entries:
            if is_task_folder(entry):
                seen.setdefault(entry.name, []).append(entry)
    return {name: paths for name, paths in seen.items() if len(paths) > 1}


def add_task_root_argument(parser):
    """Register the shared --task-root option on an argparse parser."""
    parser.add_argument(
        "--task-root",
        action="append",
        metavar="PATH",
        help="Folder holding task folders (repeatable). Defaults to "
        "NEQSIM_TASK_ROOT, the saved neqsim --set-task-root value, "
        "then saved base tasks/, an installed setup profile root or profile "
        "base/tasks/, or the unsaved "
        "<user-home>/neqsim-agentic-ai/tasks default.",
    )
    return parser


def describe(roots):
    """Return a one-line human summary of the roots being used."""
    if not roots:
        return "no task root found"
    return ", ".join(str(root) for root in roots)


def main():
    """Print the resolved roots and the task folders found in them."""
    parser = argparse.ArgumentParser(
        description="Show which task roots the cross-task tooling will use."
    )
    add_task_root_argument(parser)
    parser.add_argument("--json", action="store_true", help="Machine-readable output")
    args = parser.parse_args()

    roots = resolve_task_roots(args.task_root)
    folders = find_task_folders(roots)
    duplicates = duplicate_task_folders(roots)

    if args.json:
        print(
            json.dumps(
                {
                    "roots": [str(root) for root in roots],
                    "task_count": len(folders),
                    "tasks": [str(folder) for folder in folders],
                    "duplicates": {
                        name: [str(p) for p in paths]
                        for name, paths in duplicates.items()
                    },
                },
                indent=2,
            )
        )
        return 0

    print(f"Task roots ({len(roots)}):")
    for root in roots:
        try:
            count = sum(1 for entry in root.iterdir() if is_task_folder(entry))
        except OSError:
            print(f"  {root}  (unavailable)")
            continue
        print(f"  {root}  ({count} tasks)")
    print(f"\n{len(folders)} unique task folders")
    if duplicates:
        print(
            f"\n{len(duplicates)} folder name(s) exist in more than one root — the copies will "
            "diverge:"
        )
        for name in sorted(duplicates)[:20]:
            print(f"  {name}")
            for path in duplicates[name]:
                print(f"      {path}")
        if len(duplicates) > 20:
            print(f"  ... and {len(duplicates) - 20} more")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
