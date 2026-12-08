"""Installer folder-configuration prompt tests."""

import json
import sys
from io import StringIO
from types import SimpleNamespace

import configure_folders
import new_task
import pytest

pytestmark = pytest.mark.ci


def _patch_settings(monkeypatch, tmp_path):
    settings_path = tmp_path / ".neqsim" / "task_defaults.json"
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(settings_path))
    monkeypatch.setattr(
        new_task, "default_base_folder", lambda: str(tmp_path / "neqsim-agentic-ai")
    )
    return settings_path


def test_prompts_and_saves_proposed_base_and_child_folders(monkeypatch, tmp_path):
    settings_path = _patch_settings(monkeypatch, tmp_path)
    answers = iter(("", "", ""))
    prompts = []
    messages = []

    result = configure_folders.configure_folders(
        input_fn=lambda prompt: prompts.append(prompt) or next(answers),
        output_fn=messages.append,
    )

    base = tmp_path / "neqsim-agentic-ai"
    assert result == 0
    assert len(prompts) == 3
    assert str(base) in prompts[0]
    assert str(base / "tasks") in prompts[1]
    assert str(base / "docs") in prompts[2]
    saved = json.loads(settings_path.read_text(encoding="utf-8"))
    assert saved["base_folder"] == str(base)
    assert saved["task_root"] == str(base / "tasks")
    assert saved["document_root"] == str(base / "docs")
    assert (base / "tasks").is_dir()
    assert (base / "docs").is_dir()


def test_folder_prompt_uses_profile_base_folder(monkeypatch, tmp_path):
    settings_path = _patch_settings(monkeypatch, tmp_path)
    import setup_profiles

    base = tmp_path / "profile base"
    provider = SimpleNamespace(
        name="site",
        value="site:defaults",
        load=lambda: lambda: {"base_folder": str(base)},
    )
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    proposed = tmp_path / "replacement"
    status = configure_folders.folder_status(str(proposed))
    assert status["current"]["base_folder"] == {
        "path": str(base), "source": "installed setup profile",
    }
    assert status["preview"]["effective"]["document_root"] == {
        "path": str(proposed / "docs"), "source": "saved base_folder",
    }
    prompts = []
    answers = iter(("", "", ""))

    configure_folders.configure_folders(
        input_fn=lambda prompt: prompts.append(prompt) or next(answers),
        output_fn=lambda _message: None,
    )

    assert str(base) in prompts[0]
    assert str(base / "tasks") in prompts[1]
    assert str(base / "docs") in prompts[2]
    assert not settings_path.exists()
    assert not base.exists()


def test_folder_prompt_uses_profile_specific_roots(monkeypatch, tmp_path):
    _patch_settings(monkeypatch, tmp_path)
    import setup_profiles

    base = tmp_path / "profile base"
    tasks = tmp_path / "profile tasks"
    docs = tmp_path / "profile docs"
    provider = SimpleNamespace(
        name="site",
        value="site:defaults",
        load=lambda: lambda: {
            "base_folder": str(base),
            "task_root": str(tasks),
            "document_root": str(docs),
        },
    )
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    prompts = []
    answers = iter(("", "", ""))

    configure_folders.configure_folders(
        input_fn=lambda prompt: prompts.append(prompt) or next(answers),
        output_fn=lambda _message: None,
    )

    assert str(base) in prompts[0]
    assert str(tasks) in prompts[1]
    assert str(docs) in prompts[2]
    assert new_task.read_task_defaults() == {}


def test_prompts_allow_custom_folders_with_spaces(monkeypatch, tmp_path):
    _patch_settings(monkeypatch, tmp_path)
    base = tmp_path / "custom base"
    tasks = tmp_path / "separate task work"
    documents = tmp_path / "source documents"
    answers = iter((str(base), str(tasks), str(documents)))

    configure_folders.configure_folders(
        input_fn=lambda _prompt: next(answers), output_fn=lambda _message: None
    )

    settings = new_task.read_task_defaults()
    assert settings["base_folder"] == str(base)
    assert settings["task_root"] == str(tasks)
    assert settings["document_root"] == str(documents)
    assert tasks.is_dir()
    assert documents.is_dir()


def test_noninteractive_installer_skips_without_saving(monkeypatch, tmp_path, capsys):
    settings_path = _patch_settings(monkeypatch, tmp_path)
    monkeypatch.setattr(sys, "stdin", StringIO(""))

    assert configure_folders.main() == 0

    assert not settings_path.exists()
    assert "non-interactively" in capsys.readouterr().out


def test_migration_offered_separately_for_changed_existing_roots(monkeypatch, tmp_path):
    _patch_settings(monkeypatch, tmp_path)
    old = tmp_path / "old"
    new = tmp_path / "new"
    new_task.save_default_base_folder(str(old))
    (old / "tasks" / "study").mkdir()
    (old / "tasks" / "study" / "input").write_text("feed")
    (old / "tasks" / "conflict").write_text("old")
    (old / "docs" / "standard").write_text("source")
    (new / "tasks").mkdir(parents=True)
    (new / "tasks" / "conflict").write_text("keep")
    prompts, messages = [], []
    answers = iter([str(new), "", "", "yes", "no"])
    result = configure_folders.configure_folders(
        lambda prompt: prompts.append(prompt) or next(answers), messages.append
    )
    assert result == 1
    assert str(old / "tasks") in prompts[3] and str(new / "tasks") in prompts[3]
    assert str(old / "docs") in prompts[4] and str(new / "docs") in prompts[4]
    assert (new / "tasks" / "study" / "input").read_text() == "feed"
    assert not (old / "tasks" / "study").exists()
    assert (old / "docs" / "standard").read_text() == "source"
    assert (new / "tasks" / "conflict").read_text() == "keep"
    assert (old / "tasks" / "conflict").read_text() == "old"
    assert any("conflict" in message for message in messages)


def test_slash_setup_preview_consent_and_overrides(monkeypatch, tmp_path, capsys):
    from setup_migration import main

    _patch_settings(monkeypatch, tmp_path)
    assert main([]) == 0
    assert json.loads(capsys.readouterr().out) == {"tasks": None, "documents": None}
    old = tmp_path / "custom docs"
    old.mkdir()
    (old / "drawing").write_text("PFD")
    new_task.save_default_base_folder(str(tmp_path / "base"))
    new_task.save_default_document_root(str(old))
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(tmp_path / "fixed"))
    assert main([]) == 0
    previous = json.loads(capsys.readouterr().out)
    assert previous == {"tasks": str(tmp_path / "fixed"), "documents": str(old)}
    new = tmp_path / "new"
    new_task.save_default_base_folder(str(new))
    args = [
        "--previous-tasks",
        previous["tasks"],
        "--previous-documents",
        previous["documents"],
    ]
    assert main(args) == 0
    assert "Move documents" in capsys.readouterr().out
    assert (old / "drawing").exists()
    assert main(args + ["--move-documents-to", str(tmp_path / "stale")]) == 1
    assert (old / "drawing").exists()
    assert main(args + ["--move-documents-to", str(new / "docs")]) == 0
    assert (new / "docs" / "drawing").read_text() == "PFD"
    assert not (old / "drawing").exists()


def test_no_move_for_shared_nested_or_dynamic_roots(monkeypatch, tmp_path):
    import setup_migration

    _patch_settings(monkeypatch, tmp_path)
    new_task.save_default_task_root("cwd")
    assert setup_migration.configured_roots()["tasks"] is None
    old = tmp_path / "old"
    old.mkdir()
    (old / "source").touch()
    new = str(tmp_path / "new")
    for docs, dest in [(str(old), new), (None, str(old / "nested")), (new, new)]:
        assert (
            setup_migration.migrate(
                {"tasks": str(old), "documents": docs},
                {"tasks": dest, "documents": docs},
                approved={"tasks": dest},
            )
            == 1
        )
        assert (old / "source").is_file()
        assert not (tmp_path / "new").exists()


def test_failed_cross_volume_copy_keeps_original(monkeypatch, tmp_path):
    import errno
    import setup_migration

    old = tmp_path / "old"
    new = tmp_path / "new"
    old.mkdir()
    (old / "doc").write_text("original")
    monkeypatch.setattr(setup_migration.os, "link", lambda *args: raise_cross_device())
    monkeypatch.setattr(
        setup_migration.Path, "rename", lambda *args: raise_cross_device()
    )

    def raise_cross_device():
        error = OSError(errno.EXDEV, "different volumes")
        error.winerror = 17
        raise error

    def fail_copy(src, dst):
        dst.write(b"partial")
        raise OSError("disk full")

    monkeypatch.setattr(setup_migration.shutil, "copyfileobj", fail_copy)
    assert (
        setup_migration.migrate(
            {"documents": str(old)},
            {"tasks": None, "documents": str(new)},
            approved={"documents": str(new)},
        )
        == 1
    )
    assert (old / "doc").read_text() == "original"
    assert not (new / "doc").exists()
