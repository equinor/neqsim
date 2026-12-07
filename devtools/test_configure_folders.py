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
    prompts = []
    answers = iter(("", "", ""))

    configure_folders.configure_folders(
        input_fn=lambda prompt: prompts.append(prompt) or next(answers),
        output_fn=lambda _message: None,
    )

    assert str(base) in prompts[0]
    assert str(base / "tasks") in prompts[1]
    assert str(base / "docs") in prompts[2]
    saved = json.loads(settings_path.read_text(encoding="utf-8"))
    assert saved["base_folder"] == str(base)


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
    saved = new_task.read_task_defaults()
    assert saved["base_folder"] == str(base)
    assert saved["task_root"] == str(tasks)
    assert saved["document_root"] == str(docs)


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
