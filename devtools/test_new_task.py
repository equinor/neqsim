"""Task output destination regression tests, isolated from user settings."""

import json
import os
import sys
from pathlib import Path

import new_task
import pytest

pytestmark = pytest.mark.ci


@pytest.fixture
def defaults(tmp_path, monkeypatch):
    config = tmp_path / "settings" / "task_defaults.json"
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(config))
    monkeypatch.setattr(new_task, "default_task_solve_dir", lambda: str(tmp_path / "fallback"))
    monkeypatch.setattr(
        new_task, "default_document_root", lambda: str(tmp_path / "fallback-docs")
    )
    monkeypatch.delenv("NEQSIM_TASK_ROOT", raising=False)
    monkeypatch.delenv("NEQSIM_REPORT_TEMPLATE", raising=False)
    monkeypatch.delenv("NEQSIM_DOCUMENT_ROOT", raising=False)
    monkeypatch.delenv("NEQSIM_AGENTIC_AI_ROOT", raising=False)
    # Never launch the editor or a file manager window from a test run.
    monkeypatch.setenv("NEQSIM_NO_VSCODE", "1")
    monkeypatch.setenv("NEQSIM_NO_EXPLORER", "1")
    return config


def test_task_root_precedence(defaults, tmp_path, monkeypatch):
    assert new_task.resolve_task_root() == str(tmp_path / "fallback")
    saved = new_task.save_default_task_root(str(tmp_path / "saved tasks"))
    assert json.loads(defaults.read_text())["task_root"] == saved
    assert new_task.resolve_task_root() == saved
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(tmp_path / "environment"))
    assert new_task.resolve_task_root() == str(tmp_path / "environment")
    assert new_task.resolve_task_root(str(tmp_path / "explicit")) == str(
        tmp_path / "explicit"
    )


def test_default_user_roots_on_all_platforms(tmp_path, monkeypatch):
    import setup_profiles

    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.delenv("NEQSIM_AGENTIC_AI_ROOT", raising=False)
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [])

    for platform in ("win32", "darwin", "linux"):
        monkeypatch.setattr(new_task.sys, "platform", platform)
        assert new_task.default_task_solve_dir() == str(
            tmp_path / "neqsim-agentic-ai" / "ai-tasks"
        )
        assert new_task.default_document_root() == str(
            tmp_path / "neqsim-agentic-ai" / "ai-docs"
        )


def test_explicit_project_root_retains_legacy_behavior(tmp_path, monkeypatch):
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    checkout = tmp_path / "checkout"
    checkout.mkdir()
    (checkout / "pom.xml").touch()

    assert new_task.default_task_solve_dir(str(checkout)) == str(checkout / "task_solve")
    assert new_task.default_task_solve_dir(str(tmp_path)) == str(tmp_path / "neqsim_tasks")


def test_shared_root_respects_existing_overrides(tmp_path, monkeypatch):
    settings = tmp_path / "settings" / "task_defaults.json"
    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(settings))
    for key in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT"):
        monkeypatch.delenv(key, raising=False)
    shared = tmp_path / "shared"
    monkeypatch.setenv("NEQSIM_AGENTIC_AI_ROOT", str(shared))

    assert new_task.resolve_task_root() == str(shared / "ai-tasks")
    assert new_task.resolve_document_root() == str(shared / "ai-docs")

    saved_tasks = tmp_path / "saved-tasks"
    saved_docs = tmp_path / "saved-docs"
    new_task.save_default_task_root(str(saved_tasks))
    new_task.save_default_document_root(str(saved_docs))
    assert new_task.resolve_task_root() == str(saved_tasks)
    assert new_task.resolve_document_root() == str(saved_docs)

    env_tasks = tmp_path / "env-tasks"
    env_docs = tmp_path / "env-docs"
    env_docs.mkdir()
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(env_tasks))
    monkeypatch.setenv("NEQSIM_DOCUMENT_ROOT", str(env_docs))
    assert new_task.resolve_task_root() == str(env_tasks)
    assert new_task.resolve_document_root() == str(env_docs)
    assert new_task.resolve_task_root(str(saved_tasks)) == str(saved_tasks)
    assert new_task.resolve_document_root(str(saved_docs)) == str(saved_docs)

    monkeypatch.delenv("NEQSIM_TASK_ROOT")
    monkeypatch.delenv("NEQSIM_DOCUMENT_ROOT")
    new_task.clear_default_task_root()
    new_task.clear_default_document_root()
    assert new_task.resolve_task_root() == str(shared / "ai-tasks")
    assert new_task.resolve_document_root() == str(shared / "ai-docs")


def test_blank_shared_root_is_rejected(monkeypatch):
    monkeypatch.setenv("NEQSIM_AGENTIC_AI_ROOT", " ")
    with pytest.raises(ValueError, match="NEQSIM_AGENTIC_AI_ROOT"):
        new_task.default_task_solve_dir()


def test_doctor_reports_root_source(tmp_path, monkeypatch):
    import neqsim_doctor
    import setup_profiles

    monkeypatch.setattr(new_task, "task_defaults_path", lambda: str(tmp_path / "settings"))
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [])
    for key in ("NEQSIM_TASK_ROOT", "NEQSIM_DOCUMENT_ROOT", "NEQSIM_AGENTIC_AI_ROOT"):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    checks = []
    monkeypatch.setattr(neqsim_doctor, "_check", lambda *args, **kwargs: checks.append(args))

    (tmp_path / "settings").write_text(json.dumps({"report_template": "report.docx"}))
    neqsim_doctor.check_task_root()
    assert "home default" in checks[-1][2]

    monkeypatch.setenv("NEQSIM_AGENTIC_AI_ROOT", str(tmp_path / "shared"))
    neqsim_doctor.check_task_root()
    neqsim_doctor.check_document_root()
    assert all("from NEQSIM_AGENTIC_AI_ROOT" in item[2] for item in checks[-2:])

    new_task.save_default_task_root(str(tmp_path / "saved-tasks"))
    new_task.save_default_document_root(str(tmp_path / "saved-docs"))
    neqsim_doctor.check_task_root()
    neqsim_doctor.check_document_root()
    assert all(new_task.task_defaults_path() in item[2] for item in checks[-2:])


def test_setup_show_commands_present_default_roots(defaults, tmp_path, monkeypatch, capsys):
    import neqsim_cli

    parent = tmp_path / "neqsim-agentic-ai"
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.setattr(new_task.sys, "platform", "linux")
    monkeypatch.setattr(
        new_task, "default_task_solve_dir", lambda: new_task.default_system_folder("ai-tasks")
    )
    monkeypatch.setattr(
        new_task, "default_document_root", lambda: new_task.default_system_folder("ai-docs")
    )

    for flag, expected in (
        ("--show-task-root", parent / "ai-tasks"),
        ("--show-document-root", parent / "ai-docs"),
    ):
        monkeypatch.setattr(sys, "argv", ["neqsim", flag])
        with pytest.raises(SystemExit) as exit_info:
            neqsim_cli.main()
        assert exit_info.value.code == 0
        assert capsys.readouterr().out.strip() == str(expected)
    assert not defaults.exists()


def test_create_and_list_external_task(defaults, tmp_path, capsys):
    root = new_task.save_default_task_root(str(tmp_path / "external tasks"))
    task = Path(new_task.create_task("External destination", prompt="Original request"))
    assert task.parent == Path(root)
    assert (task / "study_config.yaml").is_file()
    assert (task / "step3_report" / "generate_report.py").is_file()
    assert (task / "step1_scope_and_research" / "references").is_dir()
    assert not (tmp_path / "fallback").exists()
    new_task.list_tasks()
    assert root in capsys.readouterr().out


def test_invalid_default_fails_closed(defaults):
    defaults.parent.mkdir()
    defaults.write_text('{"task_root": 123}')
    with pytest.raises(ValueError, match="non-empty path"):
        new_task.resolve_task_root()


def test_word_brief_becomes_prompt_and_is_kept(defaults, tmp_path):
    docx = pytest.importorskip("docx")
    brief = tmp_path / "Increase production brief.docx"
    document = docx.Document()
    document.add_heading("Goal", level=1)
    document.add_paragraph("Find operational levers worth at least 2 MSm3/d.")
    document.add_paragraph("No modifications", style="List Bullet")
    table = document.add_table(rows=2, cols=2)
    table.cell(0, 0).text, table.cell(0, 1).text = "KPI", "Target"
    table.cell(1, 0).text, table.cell(1, 1).text = "uplift", "2 MSm3/d"
    document.save(str(brief))

    text = new_task.read_prompt_file(str(brief))
    assert text.splitlines()[0] == "# Goal"
    assert "- No modifications" in text
    assert "| uplift | 2 MSm3/d |" in text

    new_task.save_default_task_root(str(tmp_path / "tasks"))
    task = Path(new_task.create_task("Brief task", prompt_file=str(brief)))
    kept = task / "step1_scope_and_research" / "references" / "manual" / brief.name
    assert kept.is_file()
    assert "Find operational levers" in (task / "user_input.md").read_text(
        encoding="utf-8"
    )
    config = (task / "study_config.yaml").read_text(encoding="utf-8")
    assert (
        f'prompt_file: "step1_scope_and_research/references/manual/{brief.name}"'
        in config
    )


def test_markdown_brief_and_legacy_text_files(tmp_path, defaults, monkeypatch, capsys):
    brief = tmp_path / "brief.md"
    brief.write_text("# Goal\nReduce compressor power by 5 %.\n", encoding="utf-8")
    assert new_task.read_prompt_file(str(brief)).startswith("# Goal")
    legacy = tmp_path / "request.prompt"
    legacy.write_text("verbatim request", encoding="utf-8")
    assert new_task.read_prompt_file(str(legacy)) == "verbatim request"
    pdf = tmp_path / "brief.pdf"
    pdf.write_bytes(b"%PDF-1.4\n\xff\xfe\x00binary")
    with pytest.raises(ValueError, match="not UTF-8 text"):
        new_task.read_prompt_file(str(pdf))
    with pytest.raises(ValueError, match="not found"):
        new_task.read_prompt_file(str(tmp_path / "missing.md"))
    # Unreadable prompt files keep the historical behaviour: warn and still create the task.
    root = tmp_path / "cli tasks"
    monkeypatch.setattr(
        sys,
        "argv",
        [
            "new_task",
            "Legacy prompt",
            "--task-root",
            str(root),
            "--prompt-file",
            str(pdf),
        ],
    )
    new_task.main()
    assert "WARNING: could not read --prompt-file" in capsys.readouterr().out
    assert len(list(root.glob("*_legacy_prompt"))) == 1


def test_cli_settings_and_override(defaults, tmp_path, monkeypatch, capsys):
    saved = str(tmp_path / "saved")
    monkeypatch.setattr(sys, "argv", ["new_task", "--set-default-folder", saved])
    new_task.main()
    monkeypatch.setattr(sys, "argv", ["new_task", "--show-task-root"])
    new_task.main()
    assert saved in capsys.readouterr().out
    explicit = str(tmp_path / "one off")
    monkeypatch.setattr(
        sys,
        "argv",
        [
            "new_task",
            "CLI task",
            "--task-root",
            explicit,
            "--type",
            "A",
            "--scale",
            "quick",
        ],
    )
    new_task.main()
    tasks = list(Path(explicit).glob("*_cli_task"))
    assert len(tasks) == 1
    assert "quick" in (tasks[0] / "study_config.yaml").read_text(encoding="utf-8")
    assert new_task.resolve_task_root() == saved
    monkeypatch.setattr(sys, "argv", ["new_task", "--reset-default-folder"])
    new_task.main()
    assert not defaults.exists()
    assert tasks[0].exists()


def test_unified_cli_resolves_relative_destination_from_caller(
    defaults, tmp_path, monkeypatch
):
    import neqsim_cli

    monkeypatch.chdir(tmp_path)
    monkeypatch.setattr(
        sys, "argv", ["neqsim", "new-task", "--set-default-folder", "relative tasks"]
    )
    neqsim_cli.main()
    assert new_task.resolve_task_root() == str(tmp_path / "relative tasks")


def test_top_level_task_root_command(defaults, tmp_path, monkeypatch, capsys):
    import neqsim_cli

    chosen = tmp_path / "engineering tasks"
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-task-root", str(chosen)])
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0
    assert new_task.resolve_task_root() == str(chosen)

    monkeypatch.setattr(sys, "argv", ["neqsim", "--show-task-root"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert str(chosen) in capsys.readouterr().out

    monkeypatch.setattr(sys, "argv", ["neqsim", "--reset-task-root"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert not defaults.exists()


def test_default_can_follow_terminal_folder(defaults, tmp_path, monkeypatch):
    assert new_task.save_default_task_root("cwd") == "."
    first = tmp_path / "project a"
    second = tmp_path / "project b"
    for folder in (first, second):
        folder.mkdir()
        monkeypatch.chdir(folder)
        assert new_task.resolve_task_root() == str(folder)
    new_task.create_task("Terminal folder task")
    assert list(second.glob("*_terminal_folder_task"))


def test_report_template_precedence_and_validation(defaults, tmp_path, monkeypatch):
    company = tmp_path / "company template.docx"
    company.write_bytes(b"PK")
    assert new_task.resolve_report_template() is None
    assert new_task.save_default_report_template(str(company)) == str(company)
    assert new_task.resolve_report_template() == str(company)

    other = tmp_path / "other.dotx"
    other.write_bytes(b"PK")
    monkeypatch.setenv("NEQSIM_REPORT_TEMPLATE", str(other))
    assert new_task.resolve_report_template() == str(other)
    monkeypatch.delenv("NEQSIM_REPORT_TEMPLATE")

    with pytest.raises(ValueError, match="not found"):
        new_task.resolve_report_template(str(tmp_path / "missing.docx"))
    with pytest.raises(ValueError, match=r"\.docx or \.dotx"):
        new_task.resolve_report_template(str(tmp_path / "template.pdf"))


def test_report_template_and_task_root_settings_coexist(
    defaults, tmp_path, monkeypatch
):
    import neqsim_cli

    template = tmp_path / "brand.docx"
    template.write_bytes(b"PK")
    saved_root = new_task.save_default_task_root(str(tmp_path / "tasks"))

    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-report-template", str(template)])
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0

    assert json.loads(defaults.read_text()) == {
        "task_root": saved_root,
        "report_template": str(template),
    }

    monkeypatch.setattr(sys, "argv", ["neqsim", "--reset-task-root"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert new_task.resolve_report_template() == str(template)

    monkeypatch.setattr(sys, "argv", ["neqsim", "--reset-report-template"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert new_task.resolve_report_template() is None
    assert not defaults.exists()


def test_report_template_cli_rejects_unusable_path(
    defaults, tmp_path, monkeypatch, capsys
):
    import neqsim_cli

    monkeypatch.setattr(
        sys, "argv", ["neqsim", "--set-report-template", str(tmp_path / "missing.docx")]
    )
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 2
    assert "not found" in capsys.readouterr().out
    assert not defaults.exists()


def test_document_root_precedence_and_validation(defaults, tmp_path, monkeypatch):
    documents = tmp_path / "engineering documents"
    (documents / "stid").mkdir(parents=True)
    assert new_task.resolve_document_root() == str(tmp_path / "fallback-docs")
    assert new_task.save_default_document_root(str(documents)) == str(documents)
    assert json.loads(defaults.read_text())["document_root"] == str(documents)
    assert new_task.resolve_document_root() == str(documents)

    other = tmp_path / "shared documents"
    other.mkdir()
    monkeypatch.setenv("NEQSIM_DOCUMENT_ROOT", str(other))
    assert new_task.resolve_document_root() == str(other)
    monkeypatch.delenv("NEQSIM_DOCUMENT_ROOT")

    with pytest.raises(ValueError, match="not found"):
        new_task.resolve_document_root(str(tmp_path / "missing documents"))


def test_find_documents_walks_subfolders(defaults, tmp_path):
    documents = tmp_path / "documents"
    (documents / "stid" / "pid").mkdir(parents=True)
    (documents / "datasheet.pdf").write_text("a", encoding="utf-8")
    (documents / "stid" / "pid" / "C-12345.pdf").write_text("b", encoding="utf-8")
    (documents / ".hidden.pdf").write_text("c", encoding="utf-8")
    new_task.save_default_document_root(str(documents))

    assert new_task.find_documents() == [
        str(documents / "datasheet.pdf"),
        str(documents / "stid" / "pid" / "C-12345.pdf"),
    ]
    assert new_task.find_documents("c-123") == [
        str(documents / "stid" / "pid" / "C-12345.pdf")
    ]
    assert new_task.find_documents(limit=1) == [str(documents / "datasheet.pdf")]


def test_find_documents_matches_words_in_any_order(defaults, tmp_path):
    documents = tmp_path / "documents"
    (documents / "API").mkdir(parents=True)
    target = documents / "API" / "API STD 521 7th ed - Pressure-relieving systems.pdf"
    target.write_text("a", encoding="utf-8")
    (documents / "API" / "API STD 520 Part I.pdf").write_text("b", encoding="utf-8")
    new_task.save_default_document_root(str(documents))

    assert new_task.find_documents("API 521") == [str(target)]
    assert new_task.find_documents("relieving api") == [str(target)]
    assert new_task.find_documents("API 999") == []


def test_document_root_cli_and_listing(defaults, tmp_path, monkeypatch, capsys):
    import neqsim_cli

    documents = tmp_path / "documents"
    (documents / "vendor").mkdir(parents=True)
    (documents / "vendor" / "curve.pdf").write_text("x", encoding="utf-8")

    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-document-root", str(documents)])
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0
    assert new_task.resolve_document_root() == str(documents)

    monkeypatch.setattr(sys, "argv", ["neqsim", "documents", "curve"])
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0
    assert "curve.pdf" in capsys.readouterr().out

    monkeypatch.setattr(sys, "argv", ["neqsim", "--reset-document-root"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert new_task.resolve_document_root() == str(defaults.parent.parent / "fallback-docs")


def test_document_root_cli_creates_missing_folder(
    defaults, tmp_path, monkeypatch, capsys
):
    import neqsim_cli

    library = tmp_path / "standards library"
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-document-root", str(library)])
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0
    assert library.is_dir()
    assert new_task.resolve_document_root() == str(library)
    assert "standards" in capsys.readouterr().out


def test_roots_rejected_when_path_is_a_file(defaults, tmp_path):
    occupied = tmp_path / "not-a-folder.txt"
    occupied.write_text("x", encoding="utf-8")
    with pytest.raises(ValueError, match="is a file"):
        new_task.save_default_document_root(str(occupied))
    with pytest.raises(ValueError, match="is a file"):
        new_task.save_default_task_root(str(occupied))
    assert not defaults.exists()
    assert occupied.read_text(encoding="utf-8") == "x"


def test_setting_an_existing_root_keeps_its_content(defaults, tmp_path):
    library = tmp_path / "standards"
    (library / "norsok").mkdir(parents=True)
    (library / "norsok" / "P-002.pdf").write_text("standard", encoding="utf-8")
    tasks = tmp_path / "tasks"
    (tasks / "2026-01-01_existing").mkdir(parents=True)

    for _ in range(2):
        new_task.save_default_document_root(str(library))
        new_task.save_default_task_root(str(tasks))

    assert (library / "norsok" / "P-002.pdf").read_text(encoding="utf-8") == "standard"
    assert (tasks / "2026-01-01_existing").is_dir()


def test_set_root_adds_folder_to_vscode_only_when_asked(
    defaults, tmp_path, monkeypatch, capsys
):
    import neqsim_cli

    added = []
    monkeypatch.setattr(
        new_task,
        "add_folder_to_vscode_workspace",
        lambda path: (added.append(path), (True, ""))[1],
    )

    tasks = tmp_path / "my tasks"
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-task-root", str(tasks)])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert tasks.is_dir()
    assert added == []
    assert "Add Folder to Workspace" in capsys.readouterr().out

    monkeypatch.setattr(
        sys, "argv", ["neqsim", "--set-task-root", str(tasks), "--vscode"]
    )
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert added == [str(tasks)]
    assert "Added to the VS Code workspace." in capsys.readouterr().out

    # 'cwd' is re-resolved per command, so there is no single folder to add.
    added.clear()
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-task-root", "cwd", "--vscode"])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert added == []


def test_set_root_opens_file_explorer_only_when_asked(
    defaults, tmp_path, monkeypatch, capsys
):
    import neqsim_cli

    opened = []
    monkeypatch.setattr(
        new_task,
        "open_folder_in_file_manager",
        lambda path: (opened.append(path), (True, ""))[1],
    )

    tasks = tmp_path / "my tasks"
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-task-root", str(tasks)])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert opened == []
    assert "--explorer" in capsys.readouterr().out

    monkeypatch.setattr(
        sys, "argv", ["neqsim", "--set-task-root", str(tasks), "--explorer"]
    )
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert opened == [str(tasks)]
    assert "Opened in the file explorer." in capsys.readouterr().out


def test_set_document_root_opens_file_explorer_only_when_asked(
    defaults, tmp_path, monkeypatch, capsys
):
    import neqsim_cli

    opened = []
    monkeypatch.setattr(
        new_task,
        "open_folder_in_file_manager",
        lambda path: (opened.append(path), (True, ""))[1],
    )

    documents = tmp_path / "standards"
    monkeypatch.setattr(sys, "argv", ["neqsim", "--set-document-root", str(documents)])
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert opened == []
    assert "--explorer" in capsys.readouterr().out

    monkeypatch.setattr(
        sys, "argv", ["neqsim", "--set-document-root", str(documents), "--explorer"]
    )
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert opened == [str(documents)]
    assert "Opened in the file explorer." in capsys.readouterr().out


def test_set_root_accepts_both_vscode_and_explorer_flags_together(
    defaults, tmp_path, monkeypatch
):
    import neqsim_cli

    added = []
    opened = []
    monkeypatch.setattr(
        new_task,
        "add_folder_to_vscode_workspace",
        lambda path: (added.append(path), (True, ""))[1],
    )
    monkeypatch.setattr(
        new_task,
        "open_folder_in_file_manager",
        lambda path: (opened.append(path), (True, ""))[1],
    )

    tasks = tmp_path / "my tasks"
    monkeypatch.setattr(
        sys, "argv", ["neqsim", "--set-task-root", str(tasks), "--vscode", "--explorer"]
    )
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert added == [str(tasks)]
    assert opened == [str(tasks)]


def test_open_folder_in_file_manager_disabled_by_env(defaults, tmp_path, monkeypatch):
    monkeypatch.setenv("NEQSIM_NO_EXPLORER", "1")
    folder = tmp_path / "docs"
    folder.mkdir()
    opened, reason = new_task.open_folder_in_file_manager(str(folder))
    assert opened is False
    assert "NEQSIM_NO_EXPLORER" in reason


def test_open_folder_in_file_manager_rejects_missing_folder(
    defaults, tmp_path, monkeypatch
):
    monkeypatch.delenv("NEQSIM_NO_EXPLORER", raising=False)
    missing = tmp_path / "does-not-exist"
    opened, reason = new_task.open_folder_in_file_manager(str(missing))
    assert opened is False
    assert "not a folder" in reason


def test_open_folder_in_file_manager_launches_platform_handler(
    defaults, tmp_path, monkeypatch
):
    monkeypatch.delenv("NEQSIM_NO_EXPLORER", raising=False)
    folder = tmp_path / "docs"
    folder.mkdir()
    calls = []
    monkeypatch.setattr(os, "startfile", lambda path: calls.append(path), raising=False)
    monkeypatch.setattr(sys, "platform", "win32")
    opened, reason = new_task.open_folder_in_file_manager(str(folder))
    assert opened is True
    assert reason == ""
    assert calls == [str(folder)]


def test_setting_accepts_bare_flag_and_unquoted_path(defaults, tmp_path, monkeypatch):
    import neqsim_cli

    documents = tmp_path / "equinor work" / "TR and standards"
    documents.mkdir(parents=True)
    # A path typed without quotes reaches the CLI as several arguments.
    monkeypatch.setattr(
        sys, "argv", ["neqsim", "set-document-root"] + str(documents).split(" ")
    )
    with pytest.raises(SystemExit) as exit_info:
        neqsim_cli.main()
    assert exit_info.value.code == 0
    assert new_task.resolve_document_root() == str(documents)

    monkeypatch.setattr(
        sys, "argv", ["neqsim", "set-task-root"] + str(tmp_path / "my tasks").split(" ")
    )
    with pytest.raises(SystemExit):
        neqsim_cli.main()
    assert new_task.resolve_task_root() == str(tmp_path / "my tasks")


def test_task_records_document_root_when_set_and_unset(defaults, tmp_path):
    documents = tmp_path / "documents"
    documents.mkdir()
    new_task.save_default_task_root(str(tmp_path / "tasks"))

    unset = Path(new_task.create_task("No document library"))
    config = (unset / "study_config.yaml").read_text(encoding="utf-8")
    expected_default = str(tmp_path / "fallback-docs").replace("\\", "\\\\")
    assert 'document_root: "{}"'.format(expected_default) in config

    new_task.save_default_document_root(str(documents))
    configured = Path(new_task.create_task("With document library"))
    config = (configured / "study_config.yaml").read_text(encoding="utf-8")
    assert 'document_root: "{}"'.format(str(documents).replace("\\", "\\\\")) in config


def test_task_indexes_document_library_for_agents(defaults, tmp_path):
    documents = tmp_path / "documents"
    (documents / "standards").mkdir(parents=True)
    (documents / "standards" / "API 521.pdf").write_text("x", encoding="utf-8")
    (documents / "design basis.docx").write_text("x", encoding="utf-8")
    new_task.save_default_task_root(str(tmp_path / "tasks"))

    # The system default still leaves a file, so its absence never reads to an
    # agent as "there was nothing to find".
    unset = Path(new_task.create_task("No library"))
    index = unset / "step1_scope_and_research" / "references" / "document_root_index.md"
    assert str(tmp_path / "fallback-docs") in index.read_text(encoding="utf-8")

    new_task.save_default_document_root(str(documents))
    task = Path(new_task.create_task("With library"))
    index = task / "step1_scope_and_research" / "references" / "document_root_index.md"
    listing = index.read_text(encoding="utf-8")
    assert str(documents) in listing
    assert "## standards" in listing
    assert "- API 521.pdf" in listing
    assert "- design basis.docx" in listing

    (documents / "standards" / "NORSOK P-002.pdf").write_text("x", encoding="utf-8")
    new_task.write_document_root_index(str(task))
    assert "- NORSOK P-002.pdf" in index.read_text(encoding="utf-8")


def test_document_search_reaches_every_subfolder(defaults, tmp_path):
    documents = tmp_path / "library"
    deep = documents / "field development" / "instructions" / "appendix"
    deep.mkdir(parents=True)
    (documents / "top.pdf").write_text("x", encoding="utf-8")
    (deep / "buried datasheet.pdf").write_text("x", encoding="utf-8")
    hidden = documents / ".archive"
    hidden.mkdir()
    (hidden / "superseded.pdf").write_text("x", encoding="utf-8")
    new_task.save_default_document_root(str(documents))

    found = [os.path.relpath(p, str(documents)) for p in new_task.find_documents()]
    assert (
        os.path.join(
            "field development", "instructions", "appendix", "buried datasheet.pdf"
        )
        in found
    )
    assert "top.pdf" in found
    # Dot-folders are deliberately out of scope: superseded copies are not evidence.
    assert not any(name.startswith(".") for name in found)

    # A junction/symlink subfolder must not hide documents, and a link that
    # points back up must not make the walk run forever. Skip where the
    # platform refuses to create one.
    linked = tmp_path / "vendor"
    linked.mkdir()
    (linked / "linked manual.pdf").write_text("x", encoding="utf-8")
    try:
        (documents / "vendor").symlink_to(linked, target_is_directory=True)
        (deep / "loop").symlink_to(documents, target_is_directory=True)
    except (OSError, NotImplementedError):
        pytest.skip("symlink creation not permitted on this platform")
    found = [os.path.basename(p) for p in new_task.find_documents()]
    assert "linked manual.pdf" in found
    assert found.count("top.pdf") == 1


def test_plural_saved_roots_create_then_discover(defaults, tmp_path, monkeypatch):
    import task_roots

    monkeypatch.setattr(task_roots, "SETTINGS_FILE", defaults)
    first = tmp_path / "primary"
    second = tmp_path / "archive"
    second.mkdir()
    defaults.parent.mkdir()
    defaults.write_text(json.dumps({"task_roots": [str(first), str(second)]}))
    task = Path(new_task.create_task("Plural destination")).resolve()
    assert task.parent == first.resolve()
    assert task_roots.resolve_task_roots() == [first.resolve(), second.resolve()]
    assert task in task_roots.find_task_folders()
    assert task_roots.resolve_task_roots(str(second)) == [second.resolve()]

    new_task.save_default_task_root(str(second))
    assert new_task.resolve_task_root() == str(second)
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join([str(first), str(second)]))
    assert new_task.resolve_task_root() == str(first)
    assert new_task.resolve_task_root(str(second)) == str(second)


def test_quoted_root_create_then_discover(defaults, tmp_path, monkeypatch):
    import task_roots

    monkeypatch.setattr(task_roots, "SETTINGS_FILE", defaults)
    primary = tmp_path / "primary archive"
    terminal = tmp_path / "terminal"
    primary.mkdir()
    terminal.mkdir()
    monkeypatch.chdir(terminal)
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join([f'"{primary}"', "."]))

    task = Path(new_task.create_task("Quoted destination")).resolve()
    assert task.parent == primary.resolve()
    assert task_roots.resolve_task_roots() == [primary.resolve(), terminal.resolve()]
    assert task in task_roots.find_task_folders()
    assert task_roots.resolve_task_roots(str(terminal)) == [terminal.resolve()]


@pytest.mark.parametrize("alias", ["here", "HERE", "cwd", "CwD", ".", '"here"', "$PWD"])
def test_terminal_alias_create_then_discover(defaults, tmp_path, monkeypatch, alias):
    import task_roots

    monkeypatch.setattr(task_roots, "SETTINGS_FILE", defaults)
    primary = tmp_path / "terminal"
    archive = tmp_path / "archive"
    primary.mkdir()
    archive.mkdir()
    monkeypatch.chdir(primary)
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join([alias, str(archive)]))

    task = Path(new_task.create_task("Terminal destination")).resolve()
    assert task.parent == primary.resolve()
    assert task_roots.resolve_task_roots() == [primary.resolve(), archive.resolve()]
    assert task in task_roots.find_task_folders()
    assert task_roots.resolve_task_roots(alias) == [primary.resolve()]

def test_root_path_with_list_separator_create_then_discover(
    defaults, tmp_path, monkeypatch
):
    import task_roots

    monkeypatch.setattr(task_roots, "SETTINGS_FILE", defaults)
    primary = tmp_path / f"primary{os.pathsep}archive"
    other = tmp_path / "other"
    other.mkdir()
    new_task.save_default_task_root(str(primary))
    task = Path(new_task.create_task("Saved destination")).resolve()
    assert task.parent == primary.resolve()
    assert task_roots.resolve_task_roots() == [primary.resolve()]
    assert task in task_roots.find_task_folders()
    assert task_roots.resolve_task_roots(str(primary)) == [primary.resolve()]

    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join([f'"{primary}"', str(other)]))
    task = Path(new_task.create_task("Quoted list destination")).resolve()
    assert task.parent == primary.resolve()
    assert task_roots.resolve_task_roots() == [primary.resolve(), other.resolve()]
    assert task in task_roots.find_task_folders()
