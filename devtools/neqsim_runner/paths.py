"""Default locations for the runner job database and job output.

The runner follows the same task root as ``neqsim new-task`` (explicit
``NEQSIM_TASK_ROOT``, saved settings, setup profile, then the
``<user-home>/neqsim-agentic-ai/tasks`` default). A job database that already
exists in a legacy location (``<checkout>/task_solve``, ``<user-home>/neqsim_tasks``
or the current folder) keeps being used so that queued jobs are not orphaned.
"""

import os
from pathlib import Path

DB_NAME = "neqsim_runner.db"
OUTPUT_NAME = "runner_output"


def _checkout_root():
    """Return the NeqSim source checkout containing this package, if any."""
    p = Path(__file__).resolve().parent
    for _ in range(5):
        if (p / "pom.xml").is_file() and (
            p / "neqsim-process" / "src" / "main" / "java" / "neqsim"
        ).is_dir():
            return p
        p = p.parent
    return None


def _legacy_dirs():
    """Folders where earlier runner versions created their job database."""
    dirs = []
    root = _checkout_root()
    if root is not None:
        dirs.append(root / "task_solve")
    dirs.append(Path.home() / "neqsim_tasks")
    dirs.append(Path.cwd())
    return dirs


def _task_root():
    """Resolve the configured task root, as used by ``neqsim new-task``."""
    try:
        from new_task import resolve_task_root

        return Path(resolve_task_root())
    except Exception:  # noqa: BLE001 - fall back to the documented default
        override = os.environ.get("NEQSIM_TASK_ROOT")
        if override:
            return Path(os.path.expanduser(override))
        return Path.home() / "neqsim-agentic-ai" / "tasks"


def runner_home():
    """Return the folder holding the runner database and default job output."""
    for folder in _legacy_dirs():
        if (folder / DB_NAME).is_file():
            return folder
    return _task_root()


def default_db_path():
    """Return the default job database path, creating its folder."""
    home = runner_home()
    home.mkdir(parents=True, exist_ok=True)
    return str(home / DB_NAME)


def default_output_base():
    """Return the default base folder for job output."""
    return str(runner_home() / OUTPUT_NAME)
