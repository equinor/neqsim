"""Prompt for the shared NeqSim task and source-document folders."""

import os
import sys
from typing import Callable, Mapping, Optional

import new_task


def _expanded(path: str) -> str:
    """Return a path with home and environment variables expanded."""
    return os.path.abspath(os.path.expandvars(os.path.expanduser(path)))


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

    settings = new_task.read_task_defaults()
    old_base_value = settings.get("base_folder")
    if isinstance(old_base_value, str) and old_base_value.strip():
        old_base = new_task.resolve_base_folder(old_base_value)
        proposed_base = old_base
        profile = {}
    else:
        from setup_profiles import profile_defaults

        profile = profile_defaults()
        old_base = new_task.resolve_base_folder()
        proposed_base = old_base

    output_fn("Choose where NeqSim task and source-document data will be stored.")
    output_fn("Press Enter to accept each proposed folder, or enter a different path.")
    base_value = _ask_path("Base folder", proposed_base, input_fn)
    base_folder = new_task.resolve_base_folder(base_value)

    task_proposal = _proposed_child(
        settings, "task_root", "tasks", old_base, base_folder
    )
    document_proposal = _proposed_child(
        settings, "document_root", "docs", old_base, base_folder
    )
    if not settings.get("task_root") and "task_root" in profile:
        task_proposal = profile["task_root"]
    if not settings.get("document_root") and "document_root" in profile:
        document_proposal = profile["document_root"]
    task_root = _ask_path("Tasks folder", task_proposal, input_fn)
    document_root = _ask_path("Docs folder", document_proposal, input_fn)

    new_task.ensure_folder(base_folder, "Base folder")
    if task_root.strip().lower() not in ("cwd", "here", "."):
        new_task.ensure_folder(_expanded(task_root), "Task root")
    new_task.ensure_folder(_expanded(document_root), "Document root")

    saved_base = new_task.save_default_base_folder(base_folder)
    saved_tasks = new_task.save_default_task_root(task_root)
    saved_documents = new_task.save_default_document_root(document_root)
    output_fn("Saved folder settings:")
    output_fn(f"  Base folder: {saved_base}")
    output_fn(f"  Tasks folder: {saved_tasks}")
    output_fn(f"  Docs folder: {saved_documents}")
    return 0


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
