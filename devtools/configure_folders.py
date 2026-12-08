"""Prompt for the shared NeqSim task and source-document folders."""

import argparse
import json
import os
import sys
from typing import Callable, Mapping, Optional

import new_task
import setup_migration


def _expanded(path: str) -> str:
    """Return a path with home and environment variables expanded."""
    return os.path.abspath(os.path.expandvars(os.path.expanduser(path)))


def folder_status(proposed_base=None):
    """Describe current roots and exactly what an explicit base save would replace."""
    from task_roots import resolve_task_roots

    settings = new_task.read_task_defaults()

    def effective(values):
        base = values.get("base_folder")
        result = {
            "base_folder": {
                "path": new_task.base_path(base),
                "source": "saved base_folder" if base else "unsaved default",
            }
        }
        for key in ("task_root", "document_root"):
            path, source = new_task.root_choice(key, values)
            result[key] = {"path": path, "source": source}
        return result

    current = effective(settings)
    report = {
        "current": current,
        "search_roots": [str(p) for p in resolve_task_roots()],
    }
    if proposed_base is not None:
        base = new_task.base_path(proposed_base)
        after = effective({"base_folder": base})
        clears = {
            k: settings[k]
            for k in ("task_root", "task_roots", "document_root")
            if k in settings
        }
        report["preview"] = {
            "effective": after,
            "clears": clears,
            "settings_changed": bool(clears) or settings.get("base_folder") != base,
            "paths_changed": [
                k
                for k in current
                if os.path.normcase(current[k]["path"])
                != os.path.normcase(after[k]["path"])
            ],
        }
    return report


def status_main(argv):
    parser = argparse.ArgumentParser(
        description="Show folder sources without changing settings."
    )
    parser.add_argument(
        "--base", help="Preview saving this base and clearing saved root overrides"
    )
    args = parser.parse_args(argv)
    try:
        print(json.dumps(folder_status(args.base), indent=2))
    except (OSError, ValueError) as error:
        print(f"Folder configuration unavailable: {error}", file=sys.stderr)
        return 1
    return 0


def _ask_path(label: str, proposed: str, input_fn: Callable[[str], str]) -> str:
    """Ask for a folder, accepting the proposal when the answer is blank."""
    answer = input_fn(f"{label} [{proposed}]: ").strip()
    if len(answer) >= 2 and answer[0] == answer[-1] and answer[0] in ("'", '"'):
        answer = answer[1:-1]
    return answer or proposed


def _proposed_child(
    settings: Mapping[str, object],
    setting: str,
    child: str,
    old_base: Optional[str],
    new_base: str,
) -> str:
    """Keep saved custom roots unless they were the old base's standard child."""
    saved = settings.get(setting)
    if not isinstance(saved, str) or not saved.strip():
        return os.path.join(new_base, child)
    if old_base:
        saved_path = _expanded(saved)
        if saved_path == os.path.join(old_base, child) and old_base != new_base:
            return os.path.join(new_base, child)
    return saved


def configure_folders(
    input_fn: Optional[Callable[[str], str]] = None,
    output_fn: Optional[Callable[[str], None]] = None,
) -> int:
    """Prompt for and save the base, task, and document folders.

    Blank input explicitly accepts the displayed proposal. All answers are
    collected before the settings are written.
    """
    if input_fn is None:
        input_fn = input
    if output_fn is None:
        output_fn = print

    previous = setup_migration.configured_roots()
    settings = new_task.read_task_defaults()
    old_base_value = settings.get("base_folder")
    if isinstance(old_base_value, str) and old_base_value.strip():
        old_base = new_task.resolve_base_folder(old_base_value)
        proposed_base = old_base
    else:
        old_base = None
        proposed_base = new_task.default_base_folder()

    output_fn("Choose where NeqSim task and source-document data will be stored.")
    current = folder_status()["current"]
    for key, choice in current.items():
        output_fn(f"  {key}: {choice['path']} ({choice['source']})")
    if settings.get("task_roots"):
        output_fn(f"  Additional configured task locations: {settings['task_roots']}")
    output_fn("Press Enter to accept each proposed folder, or enter a different path.")
    base_value = _ask_path("Base folder", proposed_base, input_fn)
    base_folder = new_task.resolve_base_folder(base_value)

    task_proposal = _proposed_child(
        settings, "task_root", "tasks", old_base, base_folder
    )
    document_proposal = _proposed_child(
        settings, "document_root", "docs", old_base, base_folder
    )
    base_changed = os.path.normcase(base_folder) != os.path.normcase(proposed_base)
    # Keep profile, environment, plural and dynamic roots when accepting the current setup.
    if not base_changed or current["task_root"]["source"] == "NEQSIM_TASK_ROOT":
        task_proposal = current["task_root"]["path"]
    if not base_changed or current["document_root"]["source"] == "NEQSIM_DOCUMENT_ROOT":
        document_proposal = current["document_root"]["path"]
    task_root = _ask_path("Tasks folder", task_proposal, input_fn)
    document_root = _ask_path("Docs folder", document_proposal, input_fn)

    first_setup = not any(
        key in settings
        for key in ("base_folder", "task_root", "task_roots", "document_root")
    )
    initialize = first_setup and all(
        v["source"] == "unsaved default" for v in current.values()
    )
    save_base = base_changed or initialize
    save_tasks = initialize or task_root != task_proposal
    save_docs = initialize or document_root != document_proposal
    if base_changed:
        # Moving a base updates saved child overrides while preserving auxiliary index roots.
        save_tasks |= current["task_root"]["source"] in (
            "saved task_root",
            "first saved task_roots entry",
        )
        save_docs |= current["document_root"]["source"] == "saved document_root"
    if not (save_base or save_tasks or save_docs):
        output_fn("Keeping current folder settings.")
        return 0
    if save_tasks and new_task._normalize_task_root(task_root) != ".":
        new_task.ensure_folder(_expanded(task_root), "Task root")
    if save_docs:
        new_task.ensure_folder(_expanded(document_root), "Document root")
    if save_base:
        new_task.save_default_base_folder(base_folder, clear_root_overrides=False)
    if save_tasks:
        new_task.save_default_task_root(task_root)
    if save_docs:
        new_task.save_default_document_root(document_root)
    output_fn("Effective folder settings:")
    for key, choice in folder_status()["current"].items():
        output_fn(f"  {key}: {choice['path']} ({choice['source']})")
    return setup_migration.migrate(
        previous,
        setup_migration.configured_roots(previous_only=False),
        input_fn=input_fn,
        output=output_fn,
    )


def main() -> int:
    """Run interactive setup, skipping prompts in non-interactive shells."""
    if not sys.stdin.isatty():
        print(
            "Folder prompts skipped because this installer is running "
            "non-interactively; no folder settings were changed."
        )
        print('Run `neqsim --set-base-folder "PATH"` to configure them later.')
        return 0
    try:
        return configure_folders()
    except EOFError:
        print("Folder setup cancelled; no folder settings were changed.")
        return 0
    except (OSError, ValueError) as error:
        print(
            f"ERROR: could not configure task and document folders: {error}",
            file=sys.stderr,
        )
        return 1


if __name__ == "__main__":
    sys.exit(main())
