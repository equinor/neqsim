"""Identify the Python for a solve and test only the requested imports."""

import argparse
import json
import os
import subprocess
import sys

# Run in the selected environment, without adding the probe's directory to its
# import path. A module may print during import, so identify our own result.
_MARKER = "NEQSIM_SOLVE_PYTHON="
_CHECK = """
import importlib, json, os, sys
result = {"python": os.path.abspath(sys.executable), "status": "ready"}
for module in sys.argv[1:]:
    try:
        importlib.import_module(module)
    except Exception as error:
        if getattr(error, "winerror", None) == 1260:
            status = "policy_blocked"
        elif isinstance(error, ModuleNotFoundError):
            status = "missing_package"
        else:
            status = "import_failed"
        result.update(status=status, module=module, detail=str(error))
        break
print("NEQSIM_SOLVE_PYTHON=" + json.dumps(result))
"""


def probe(selected, modules):
    """Check one interpreter and return a handoff or the first evidenced blocker."""
    python = selected or os.environ.get("NEQSIM_PYTHON") or sys.executable
    if not os.path.isabs(python):
        return {
            "status": "unavailable",
            "detail": f"Expected an absolute executable path: {python}",
        }
    try:
        proc = subprocess.run(
            [python, "-B", "-c", _CHECK, *modules],
            capture_output=True,
            text=True,
            errors="replace",
            timeout=30,
        )
    except subprocess.TimeoutExpired:
        return {
            "status": "timeout",
            "python": python,
            "detail": "Import check exceeded 30 seconds",
        }
    except OSError as error:
        if getattr(error, "winerror", None) == 1260:
            return {
                "status": "policy_blocked",
                "python": python,
                "detail": f"WinError 1260: {error}",
            }
        return {"status": "unavailable", "python": python, "detail": str(error)}
    if proc.returncode == 0:
        for line in reversed(proc.stdout.splitlines()):
            if line.startswith(_MARKER):
                return json.loads(line[len(_MARKER) :])
    detail = (proc.stderr or proc.stdout).strip()[-1500:]
    return {
        "status": "probe_failed",
        "python": python,
        "detail": f"exit {proc.returncode}: {detail}",
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--python", help="Absolute session or selected interpreter executable"
    )
    parser.add_argument(
        "--require",
        action="append",
        default=[],
        metavar="MODULE",
        help="Import needed for this task (repeatable)",
    )
    args = parser.parse_args(argv)
    result = probe(args.python, args.require)
    if result["status"] == "policy_blocked":
        result["remediation"] = (
            "Ask IT for an approved interpreter or environment. Keep the existing policy."
        )
    print(json.dumps(result))
    return 0 if result["status"] == "ready" else 1


if __name__ == "__main__":
    sys.exit(main())
