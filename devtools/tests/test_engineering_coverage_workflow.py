"""Keep inventory validation compatible with protected default branches."""

import os
import shutil
import subprocess
from pathlib import Path

import pytest
import yaml

WORKFLOW = Path(__file__).resolve().parents[2] / (
    ".github/workflows/ai-engineering-capability-coverage.yml"
)
INVENTORY = "neqsim-mcp-server/src/main/resources/neqsim/mcp/engineering-coverage.json"


def test_inventory_writes_require_an_internal_non_dependabot_pull_request():
    workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
    writers = [
        step
        for step in workflow["jobs"]["coverage"]["steps"]
        if "git push" in step.get("run", "")
    ]
    assert writers, "Retain automatic inventory updates on eligible PR branches"
    for writer in writers:
        condition = writer["if"]
        assert "||" not in condition, "No alternative event may enable a push"
        guards = {part.strip() for part in condition.split("&&")}
        assert "github.event_name == 'pull_request'" in guards
        assert "github.actor != 'dependabot[bot]'" in guards
        assert (
            "github.event.pull_request.head.repo.full_name == github.repository"
            in guards
        )
        assert (
            "github.event.pull_request.head.ref != github.event.repository.default_branch"
            in guards
        )


def test_validated_inventory_is_retained_before_any_optional_push():
    workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
    steps = workflow["jobs"]["coverage"]["steps"]
    generator = next(
        i
        for i, step in enumerate(steps)
        if "build_engineering_coverage.py" in step.get("run", "")
    )
    tests = next(i for i, step in enumerate(steps) if "pytest" in step.get("run", ""))
    uploads = [
        (i, step)
        for i, step in enumerate(steps)
        if step.get("uses", "").startswith("actions/upload-artifact@")
    ]
    assert uploads, "Protected branches need a retrievable generated inventory"
    upload_index, upload = uploads[0]
    assert generator < tests < upload_index
    assert upload["with"]["path"] == INVENTORY
    assert upload["with"]["if-no-files-found"] == "error"
    assert upload["if"] == "steps.detect.outputs.rebuild == 'true'"
    assert not any(step.get("continue-on-error", False) for step in steps)
    assert all(
        upload_index < i
        for i, step in enumerate(steps)
        if "git push" in step.get("run", "")
    )


def test_manual_run_forces_rebuild_and_other_events_compare_commits():
    workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
    events = workflow.get("on", workflow.get(True))
    assert "workflow_dispatch" in events
    steps = workflow["jobs"]["coverage"]["steps"]
    detector = next(step for step in steps if step.get("id") == "detect")
    assert '"$EVENT_NAME" = "workflow_dispatch"' in detector["run"]
    assert 'echo "rebuild=true"' in detector["run"]
    assert (
        'check_engineering_coverage_changes.py "$BASE_SHA" "$HEAD_SHA"'
        in detector["run"]
    )
    assert 'git fetch --no-tags --depth=1 origin "$BASE_SHA" ||' in detector["run"]
    assert detector["env"]["BASE_SHA"].startswith("${{")
    rebuild_steps = [
        step
        for step in steps
        if any(
            name in step.get("name", "")
            for name in (
                "Rebuild and validate",
                "Verify engineering",
                "Retain validated",
            )
        )
    ]
    assert len(rebuild_steps) == 3
    assert all(
        step["if"] == "steps.detect.outputs.rebuild == 'true'" for step in rebuild_steps
    )


@pytest.mark.parametrize("event", ["pull_request", "workflow_dispatch"])
def test_missing_detector_or_manual_run_forces_rebuild(tmp_path, event):
    workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
    detector = next(
        step
        for step in workflow["jobs"]["coverage"]["steps"]
        if step.get("id") == "detect"
    )
    output = tmp_path / "output"
    subprocess.run(
        ["bash", "-e", "-c", detector["run"]],
        cwd=tmp_path,
        env={
            **os.environ,
            "EVENT_NAME": event,
            "BASE_SHA": "",
            "HEAD_SHA": "",
            "GITHUB_OUTPUT": str(output),
        },
        check=True,
        capture_output=True,
    )
    assert output.read_text(encoding="utf-8").strip() == "rebuild=true"


def _git(cwd, *args):
    return subprocess.run(
        ["git", *args], cwd=cwd, check=True, capture_output=True, text=True
    ).stdout.strip()


def _bare_git(cwd, *args):
    """Address the test's known bare repository explicitly."""
    return _git(cwd, "--git-dir=.", *args)


@pytest.fixture
def inventory_push_repo(tmp_path):
    """Create isolated real Git repositories for exercising the workflow shell."""
    if not shutil.which("git") or not shutil.which("bash"):
        pytest.skip("Git and Bash are required for inventory push contracts")
    remote = tmp_path / "remote.git"
    local = tmp_path / "local"
    remote.mkdir()
    local.mkdir()
    _git(remote, "init", "--bare")
    _git(local, "init", "-b", "main")
    _git(local, "config", "user.name", "Inventory contract")
    _git(local, "config", "user.email", "inventory@example.invalid")
    _git(local, "config", "commit.gpgsign", "false")
    _git(local, "config", "core.hooksPath", ".git/hooks")
    inventory = local / INVENTORY
    inventory.parent.mkdir(parents=True)
    inventory.write_text("original\n", encoding="utf-8")
    _git(local, "add", INVENTORY)
    _git(local, "commit", "-m", "original")
    expected = _git(local, "rev-parse", "HEAD")
    _git(local, "remote", "add", "origin", str(remote))
    _git(local, "push", "origin", "HEAD:refs/heads/topic")
    return local, remote, inventory, expected


def _run_inventory_push(local, expected):
    workflow = yaml.safe_load(WORKFLOW.read_text(encoding="utf-8"))
    writer = next(
        step["run"]
        for step in workflow["jobs"]["coverage"]["steps"]
        if "git push" in step.get("run", "")
    )
    return subprocess.run(
        ["bash", "-e", "-c", writer],
        cwd=local,
        env={**os.environ, "TARGET_BRANCH": "topic", "EXPECTED_SHA": expected},
        capture_output=True,
        text=True,
        check=False,
    )


@pytest.mark.parametrize("state", ["current", "deleted", "advanced", "unreachable"])
def test_inventory_push_distinguishes_obsolete_ref_from_error(
    inventory_push_repo, state
):
    local, remote, inventory, expected = inventory_push_repo
    remote_ref = "refs/heads/topic"
    advanced = None
    if state == "deleted":
        _bare_git(remote, "update-ref", "-d", remote_ref)
    elif state == "advanced":
        _git(local, "commit", "--allow-empty", "-m", "new source")
        advanced = _git(local, "rev-parse", "HEAD")
        _git(local, "push", "origin", f"HEAD:{remote_ref}")
        _git(local, "reset", "--hard", expected)
    elif state == "unreachable":
        _git(local, "remote", "set-url", "origin", str(remote / "absent"))

    inventory.write_text("generated\n", encoding="utf-8")
    result = _run_inventory_push(local, expected)
    if state == "unreachable":
        assert result.returncode != 0
        assert "Cannot verify source branch" in result.stderr
    else:
        assert result.returncode == 0, result.stderr
    if state == "current":
        assert _bare_git(remote, "rev-parse", f"{remote_ref}^") == expected
        assert _bare_git(remote, "show", f"{remote_ref}:{INVENTORY}") == "generated"
    elif state == "deleted":
        assert "Source branch was deleted" in result.stdout
        assert _bare_git(remote, "for-each-ref", remote_ref) == ""
    elif state == "advanced":
        assert "Source branch has advanced" in result.stdout
        assert _bare_git(remote, "rev-parse", remote_ref) == advanced
    else:
        assert _bare_git(remote, "rev-parse", remote_ref) == expected


def test_inventory_push_does_not_recreate_branch_deleted_during_push(
    inventory_push_repo,
):
    local, remote, inventory, expected = inventory_push_repo
    # The pre-push hook runs after the remote ref is advertised. Delete it
    # there to simulate a merge followed by automatic source-branch deletion.
    hook = local / ".git/hooks/pre-push"
    hook.parent.mkdir(parents=True, exist_ok=True)
    hook.write_text(
        '#!/bin/sh\ngit --git-dir="$2" update-ref -d refs/heads/topic\n',
        encoding="utf-8",
    )
    hook.chmod(0o755)
    inventory.write_text("generated\n", encoding="utf-8")
    result = _run_inventory_push(local, expected)
    assert result.returncode == 0, result.stderr
    assert "Source branch was deleted" in result.stdout
    assert _bare_git(remote, "for-each-ref", "refs/heads/topic") == ""


def test_inventory_push_failure_on_unchanged_ref_remains_failure(inventory_push_repo):
    local, remote, inventory, expected = inventory_push_repo
    # Reject a push without changing the target, e.g. branch protection.
    hook = remote / "hooks/pre-receive"
    hook.write_text("#!/bin/sh\nexit 1\n", encoding="utf-8")
    hook.chmod(0o755)
    inventory.write_text("generated\n", encoding="utf-8")
    result = _run_inventory_push(local, expected)
    assert result.returncode != 0
    assert "Inventory push failed for unchanged source branch" in result.stderr
    assert _bare_git(remote, "rev-parse", "refs/heads/topic") == expected
