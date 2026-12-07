"""Offer opt-in migration between fixed NeqSim task and document folders."""

import argparse
import errno
import json
import os
import shutil
import stat
from pathlib import Path

import new_task
from task_roots import _split, normalize_task_root_alias


def configured_roots(previous_only=True):
    """Snapshot fixed roots from an existing setup, ignoring unsaved defaults."""
    settings = new_task.read_task_defaults()
    base = settings.get("base_folder")
    tasks = (
        _split(os.environ.get("NEQSIM_TASK_ROOT"))
        or _split(settings.get("task_root"), path_list=False)
        or _split(settings.get("task_roots"))
    )
    docs = os.environ.get("NEQSIM_DOCUMENT_ROOT") or settings.get("document_root")
    # An environment variable alone does not mean that initial setup has happened.
    task = normalize_task_root_alias(tasks[0]) if tasks else None
    if previous_only and not (
        base or settings.get("task_root") or settings.get("task_roots")
    ):
        task = None
    elif task is None:
        task = new_task.default_task_solve_dir()
    elif task == ".":
        task = None
    if previous_only and not (base or settings.get("document_root")):
        docs = None
    elif docs is None:
        docs = new_task.default_document_root()

    def fixed(value):
        return (
            str(Path(os.path.expandvars(value)).expanduser().resolve())
            if value
            else None
        )

    return {"tasks": fixed(task), "documents": fixed(docs)}


def _overlap(a, b):
    return a == b or a in b.parents or b in a.parents


def _move_entry(source, target):
    """Move into a new name only. An existing directory is a conflict too."""
    if os.name == "nt":
        # Windows rename never replaces an existing destination, and preserves ACLs.
        try:
            source.rename(target)
            return
        except OSError as exc:
            if exc.errno != errno.EXDEV and exc.winerror != 17:
                raise
    info = source.lstat()
    if stat.S_ISLNK(info.st_mode):
        target.symlink_to(os.readlink(source), target_is_directory=source.is_dir())
    elif getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise OSError(f"reparse point requires a manual move: {source}")
    elif stat.S_ISDIR(info.st_mode):
        target.mkdir()
        for item in source.iterdir():
            _move_entry(item, target / item.name)
        shutil.copystat(source, target)
        source.rmdir()
        return
    elif stat.S_ISREG(info.st_mode):
        try:
            os.link(source, target)
        except FileExistsError:
            raise
        except OSError:
            with source.open("rb") as src, target.open("xb") as dst:
                try:
                    shutil.copyfileobj(src, dst)
                    dst.flush()
                    end = source.stat()
                    if (end.st_size, end.st_mtime_ns) != (
                        info.st_size,
                        info.st_mtime_ns,
                    ):
                        raise OSError(f"file changed during copy: {source}")
                    shutil.copystat(source, target)
                except OSError:
                    dst.close()
                    target.unlink()
                    raise
    else:
        raise OSError(f"unsupported file type: {source}")
    source.unlink()


def migrate(previous, current, *, input_fn=None, approved=None, output=print):
    """Report proposals or move only explicitly approved source/destination pairs."""
    complete = True
    for kind in ("tasks", "documents"):
        old, new = previous.get(kind), current[kind]
        requested = (approved or {}).get(kind)
        if requested and (not old or not new or Path(requested).resolve() != Path(new)):
            output(
                f"Skipped {kind}: the confirmed paths do not match the current setup."
            )
            complete = False
            continue
        if not old or not new:
            continue
        if not Path(old).is_absolute():
            output(f"Skipped {kind}: the previous root must be an absolute path.")
            complete = False
            continue
        source, target = Path(old).resolve(), Path(new).resolve()
        if source == target:
            continue
        if not source.name or not target.name:
            output(f"Skipped {kind}: a filesystem root requires a manual move.")
            complete = False
            continue
        other = "documents" if kind == "tasks" else "tasks"
        others = [Path(p).resolve() for p in (previous.get(other), current[other]) if p]
        try:
            if not source.exists():
                if requested:
                    output(f"Could not move {kind}: previous folder {source} is missing.")
                    complete = False
                continue
            if not any(source.iterdir()):
                continue
            if _overlap(source, target) or any(
                _overlap(path, root) for path in (source, target) for root in others
            ):
                output(f"Skipped {kind}: overlapping roots for {source} -> {target}.")
                complete = False
                continue
            proposal = f"Move {kind} from {source} to {target}"
            if input_fn is None and not requested:
                output(proposal)
                continue
            if input_fn is not None:
                try:
                    answer = input_fn(proposal + "? [y/N] ")
                except EOFError:
                    answer = ""
                if answer.strip().lower() not in ("yes", "y"):
                    output(f"Kept {kind} in {source}.")
                    continue
            target.mkdir(parents=True, exist_ok=True)
            moved = 0
            for item in source.iterdir():
                try:
                    _move_entry(item, target / item.name)
                    moved += 1
                except OSError as exc:
                    output(f"Incomplete move of {item} to {target / item.name}: {exc}")
                    complete = False
            output(f"Moved {moved} top-level entries from {source} to {target}.")
        except (OSError, RuntimeError) as exc:
            output(f"Could not migrate {kind} from {source} to {target}: {exc}")
            complete = False
    return 0 if complete else 1


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    for kind in ("tasks", "documents"):
        parser.add_argument(f"--previous-{kind}", metavar="OLD")
        parser.add_argument(f"--move-{kind}-to", metavar="CONFIRMED_DESTINATION")
    args = parser.parse_args(argv)
    current = configured_roots(previous_only=not argv)
    if not argv:
        print(json.dumps(current))
        return 0
    previous = {"tasks": args.previous_tasks, "documents": args.previous_documents}
    approved = {"tasks": args.move_tasks_to, "documents": args.move_documents_to}
    return migrate(previous, current, approved=approved)
