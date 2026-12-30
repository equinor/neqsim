#!/usr/bin/env python3
"""Decide conservatively whether a Git change needs an inventory rebuild."""

import argparse
import json
import subprocess
import sys
from pathlib import Path

import build_engineering_coverage as coverage

ROOT = Path(__file__).resolve().parents[1]
BINDINGS = (
    "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/McpImplementationInventory.java"
)
JAVA_ROOTS = (
    "neqsim-process/src/main/java/neqsim/",
    "neqsim-thermo/src/main/java/neqsim/",
    "neqsim-mcp-server/src/main/java/neqsim/",
)
FORCE_FILES = {
    str(coverage.REGISTRY),
    str(coverage.OUTPUT),
    "devtools/build_engineering_coverage.py",
    "devtools/check_engineering_coverage_changes.py",
    "devtools/pyproject.toml",
    "devtools/uv.lock",
    ".github/workflows/ai-engineering-capability-coverage.yml",
}


def git(root, *args):
    """Run a read-only Git query and return its output."""
    return subprocess.run(
        ["git", "-C", str(root), *args],
        check=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    ).stdout


def changes_need_rebuild(root, base, head):
    """Compare changed inventory inputs in two commits, raising on uncertainty."""
    if git(root, "rev-parse", "HEAD").decode().strip() != head:
        raise ValueError("checked-out HEAD does not match the requested head")
    raw = git(root, "diff", "--name-status", "-z", "--no-renames", base, head)
    parts = raw.decode("utf-8").split("\0")
    if parts[-1] != "" or len(parts) % 2 != 1:
        raise ValueError("unexpected Git diff output")
    changes = list(zip(parts[0:-1:2], parts[1:-1:2]))
    registry = json.loads((root / coverage.REGISTRY).read_text(encoding="utf-8"))
    registered = {api for row in registry["capabilities"] for api in row["apis"]}
    test_sources = {
        path for row in registry["capabilities"] for path in row["testSources"]
    }
    apis = None
    names = None

    def content(ref, path):
        return git(root, "show", f"{ref}:{path}").decode("utf-8")

    for status, path in changes:
        if status not in {"A", "M", "D"}:
            return True, f"unrecognized change status {status}"
        if (
            path in FORCE_FILES
            or path == BINDINGS
            or path.startswith("devtools/tests/test_engineering_coverage")
        ):
            return True, f"coverage implementation or input changed: {path}"
        if path in test_sources and status in {"A", "D"}:
            return True, f"registered test source changed: {path}"
        if path.startswith(JAVA_ROOTS) and path.endswith(".java"):
            before = (
                coverage.primary_java_type(content(base, path), Path(path).stem)
                if status != "A"
                else None
            )
            after = (
                coverage.primary_java_type(content(head, path), Path(path).stem)
                if status != "D"
                else None
            )
            if before != after or any(
                identity and identity[0] in registered for identity in (before, after)
            ):
                return True, f"public type or registered API changed: {path}"
        elif path.startswith(".github/skills/") and path.endswith("/SKILL.md"):
            if status != "M":
                return True, f"skill added or removed: {path}"
            if apis is None:
                apis = coverage.java_types(root)
                names = {}
                for fqn in apis:
                    names.setdefault(fqn.rsplit(".", 1)[-1], []).append(fqn)
            if coverage.mentioned_apis(content(base, path), apis, names) != (
                coverage.mentioned_apis(content(head, path), apis, names)
            ):
                return True, f"skill API mentions changed: {path}"
        elif path.startswith(".github/agents/") and path.endswith(".agent.md"):
            if status != "M" or coverage.required_skills(
                content(base, path)
            ) != coverage.required_skills(content(head, path)):
                return True, f"agent skill bindings changed: {path}"
    return False, "no inventory inputs changed"


def main():
    """Emit a GitHub Actions output; uncertainty always requests a rebuild."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base")
    parser.add_argument("head")
    args = parser.parse_args()
    try:
        rebuild, reason = changes_need_rebuild(ROOT, args.base, args.head)
    except (
        OSError,
        ValueError,
        KeyError,
        TypeError,
        subprocess.SubprocessError,
    ) as exc:
        rebuild, reason = True, f"unable to establish changed inputs: {exc}"
    print(f"Coverage change detection: {reason}", file=sys.stderr)
    print(f"rebuild={str(rebuild).lower()}")


if __name__ == "__main__":
    main()
