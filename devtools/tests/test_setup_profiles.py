"""CI-safe tests for installed NeqSim setup profiles."""

import os
from types import SimpleNamespace

import new_task
import pytest
import setup_profiles

pytestmark = pytest.mark.ci


def entry(name, value, result):
    return SimpleNamespace(name=name, value=value, load=lambda: lambda: result)


def test_profile_defaults_and_precedence(tmp_path, monkeypatch):
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(tmp_path / "settings"))
    monkeypatch.setenv("HOME", str(tmp_path))
    for key in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(key, raising=False)
    tasks, docs = tmp_path / "tasks", tmp_path / "docs"
    provider = entry("site", "site:defaults", {"task_root": str(tasks), "document_root": str(docs)})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    assert new_task.resolve_task_root() == str(tasks)
    assert new_task.resolve_document_root() == str(docs)
    assert not (tmp_path / "settings").exists()
    saved = tmp_path / "saved"
    new_task.save_default_task_root(str(saved))
    assert new_task.resolve_task_root() == str(saved)
    saved_docs = tmp_path / "saved-docs"
    new_task.save_default_document_root(str(saved_docs))
    assert new_task.resolve_document_root() == str(saved_docs)
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(tmp_path / "env"))
    assert new_task.resolve_task_root() == str(tmp_path / "env")
    assert new_task.resolve_task_root(str(tasks)) == str(tasks)
    monkeypatch.setenv("NEQSIM_DOCUMENT_ROOT", str(docs))
    assert new_task.resolve_document_root() == str(docs)
    assert new_task.resolve_document_root(str(saved_docs)) == str(saved_docs)


def test_profile_can_supply_base_folder(tmp_path, monkeypatch):
    base = tmp_path / "profile-base"
    provider = entry("site", "site:defaults", {"base_folder": str(base)})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    monkeypatch.setattr(
        new_task, "task_defaults_path", lambda: str(tmp_path / "settings")
    )
    monkeypatch.setenv("HOME", str(tmp_path))
    for key in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(key, raising=False)

    assert new_task.resolve_base_folder() == str(base)
    assert new_task.default_task_solve_dir() == str(base / "tasks")
    assert new_task.default_document_root() == str(base / "docs")
    assert new_task.resolve_document_root() == str(base / "docs")
    assert not (tmp_path / "settings").exists()
    assert not base.exists()


def test_profile_specific_roots_override_profile_base(tmp_path, monkeypatch):
    base = tmp_path / "profile-base"
    tasks = tmp_path / "profile-tasks"
    docs = tmp_path / "profile-docs"
    provider = entry(
        "site",
        "site:defaults",
        {
            "base_folder": str(base),
            "task_root": str(tasks),
            "document_root": str(docs),
        },
    )
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    monkeypatch.setattr(
        new_task, "task_defaults_path", lambda: str(tmp_path / "settings")
    )
    monkeypatch.setenv("HOME", str(tmp_path))
    for key in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(key, raising=False)

    assert new_task.resolve_base_folder() == str(base)
    assert new_task.default_task_solve_dir() == str(tasks)
    assert new_task.default_document_root() == str(docs)
    assert new_task.resolve_base_folder(str(tmp_path / "explicit")) == str(
        tmp_path / "explicit"
    )

    saved_base = tmp_path / "saved-base"
    new_task.save_default_base_folder(str(saved_base))
    assert new_task.resolve_base_folder() == str(saved_base)
    assert new_task.default_task_solve_dir() == str(saved_base / "tasks")
    assert new_task.default_document_root() == str(saved_base / "docs")


def test_invalid_and_conflicting_profiles_fail(monkeypatch, tmp_path):
    bad = entry("bad", "bad:defaults", {"task_root": "relative"})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [bad])
    with pytest.raises(ValueError, match="absolute path"):
        setup_profiles.profile_defaults()
    bad_base = entry("bad-base", "bad:base", {"base_folder": "relative"})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [bad_base])
    with pytest.raises(ValueError, match="absolute path"):
        setup_profiles.profile_defaults()
    first = entry("first", "first:defaults", {"task_root": str(tmp_path)})
    second = entry("second", "second:defaults", {"task_root": str(tmp_path)})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [first, second])
    with pytest.raises(ValueError, match="both provide task_root"):
        setup_profiles.profile_defaults()
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [first, first])
    assert setup_profiles.profile_defaults() == {"task_root": os.fspath(tmp_path)}


@pytest.mark.skipif(os.name != "nt", reason="Windows path semantics")
@pytest.mark.parametrize("key", ["base_folder", "document_root"])
@pytest.mark.parametrize(
    ("value", "valid"),
    [
        (r"\dept\docs", False),
        (r"C:dept\docs", False),
        (r"C:\dept\docs", True),
        (r"\\server\share\docs", True),
    ],
)
def test_windows_profile_requires_fully_qualified_path(
    monkeypatch, key, value, valid
):
    provider = entry("site", "site:defaults", {key: value})
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    if valid:
        assert setup_profiles.profile_defaults() == {key: value}
    else:
        with pytest.raises(ValueError, match="absolute path"):
            setup_profiles.profile_defaults()
