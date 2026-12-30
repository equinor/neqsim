"""Exercise the inventory change detector against real Git snapshots."""

import json
import subprocess
import sys

import check_engineering_coverage_changes as detector
import pytest

pytestmark = pytest.mark.ci

JAVA = "neqsim-process/src/main/java/neqsim/thermo/Example.java"
REGISTERED = "neqsim-process/src/main/java/neqsim/thermo/Registered.java"
SKILL = ".github/skills/example/SKILL.md"
AGENT = ".github/agents/specialist.agent.md"
TEST = "neqsim-process/src/test/java/RegisteredTest.java"


def git(root, *args):
    """Run Git in the isolated fixture repository."""
    return subprocess.run(
        ["git", "-C", str(root), *args],
        check=True,
        capture_output=True,
        text=True,
    ).stdout.strip()


@pytest.fixture
def repo(tmp_path):
    git(tmp_path, "init", "-q")
    git(tmp_path, "config", "user.name", "Test")
    git(tmp_path, "config", "user.email", "test@example.invalid")
    files = {
        JAVA: "package neqsim.thermo; public class Example { void run() {} }",
        REGISTERED: (
            "package neqsim.thermo; public class Registered {"
            " public static void calculate() {} }"
        ),
        SKILL: "Use Example for a calculation.",
        AGENT: "---\nrequired_skills:\n- example\n---\ntext",
        TEST: "test source",
        "devtools/engineering_capabilities.json": json.dumps(
            {
                "capabilities": [
                    {
                        "apis": ["neqsim.thermo.Registered"],
                        "testSources": [TEST],
                    }
                ]
            }
        ),
    }
    for name, content in files.items():
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
    git(tmp_path, "add", ".")
    git(tmp_path, "commit", "-qm", "base")
    return tmp_path, git(tmp_path, "rev-parse", "HEAD")


def check(repo, path, content):
    """Commit a change and ask the detector about it."""
    root, base = repo
    target = root / path
    if content is None:
        target.unlink()
    else:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8")
    git(root, "add", "-A")
    git(root, "commit", "-qm", "change")
    head = git(root, "rev-parse", "HEAD")
    return detector.changes_need_rebuild(root, base, head)[0]


@pytest.mark.parametrize(
    "path,content,expected",
    [
        (
            JAVA,
            "package neqsim.thermo; public class Example { void run() { int x = 1; } }",
            False,
        ),
        (JAVA, "package neqsim.thermo; public interface Example {}", True),
        (JAVA, "package neqsim.other; public class Example {}", True),
        (JAVA, None, True),
        (
            "neqsim-process/src/main/java/neqsim/thermo/New.java",
            "package neqsim.thermo; public class New {}",
            True,
        ),
        (
            "neqsim-mcp-server/src/main/java/neqsim/mcp/New.java",
            "package neqsim.mcp; public class New {}",
            True,
        ),
        (REGISTERED, "package neqsim.thermo; public class Registered {}", True),
        (SKILL, "Use Example for a different calculation.", False),
        (SKILL, "Use Registered instead.", True),
        (SKILL, None, True),
        (AGENT, "---\nrequired_skills:\n- example\n---\nupdated", False),
        (AGENT, "---\nrequired_skills:\n- other\n---\ntext", True),
        (TEST, "changed test implementation", False),
        (TEST, None, True),
        ("docs/other.md", "unrelated", False),
        (detector.BINDINGS, "changed bindings", True),
        ("devtools/tests/test_engineering_coverage_workflow.py", "changed test", True),
    ],
)
def test_changed_inputs(repo, path, content, expected):
    assert check(repo, path, content) is expected


def test_java_rename_rebuilds(repo):
    root, base = repo
    target = root / JAVA
    target.rename(target.with_name("Renamed.java"))
    git(root, "add", "-A")
    git(root, "commit", "-qm", "rename")
    assert detector.changes_need_rebuild(root, base, git(root, "rev-parse", "HEAD"))[0]


def test_registered_evidence_rename_rebuilds(repo):
    root, base = repo
    target = root / TEST
    target.rename(target.with_name("RenamedTest.java"))
    git(root, "add", "-A")
    git(root, "commit", "-qm", "rename evidence")
    assert detector.changes_need_rebuild(root, base, git(root, "rev-parse", "HEAD"))[0]


def test_ambiguous_simple_skill_names_do_not_count(repo):
    root, _ = repo
    duplicate = root / "neqsim-process/src/main/java/neqsim/other/Example.java"
    duplicate.parent.mkdir(parents=True)
    duplicate.write_text(
        "package neqsim.other; public class Example {}", encoding="utf-8"
    )
    git(root, "add", "-A")
    git(root, "commit", "-qm", "duplicate")
    base = git(root, "rev-parse", "HEAD")
    assert not check((root, base), SKILL, "No API mention.")


def test_missing_base_fails_safe(repo, monkeypatch, capsys):
    root, head = repo
    monkeypatch.setattr(detector, "ROOT", root)
    monkeypatch.setattr(sys, "argv", ["detector", "missing-base", head])
    detector.main()
    assert capsys.readouterr().out == "rebuild=true\n"
