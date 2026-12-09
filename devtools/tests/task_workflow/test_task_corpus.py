#!/usr/bin/env python3
"""Tests for task_roots.py and task_corpus.py.

These cover the two behaviours that silently broke the corpus before: tooling
that only looked in <repo>/task_solve while tasks were written somewhere else,
and task folders vendoring their own copy of the report generator.
"""

import json
import os
import sys
from types import SimpleNamespace

import pytest

sys.path.insert(
    0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
)

import new_task
import task_corpus

pytestmark = pytest.mark.ci
import task_roots

pytestmark = pytest.mark.ci


def make_task(root, name, results=None, study_title=None):
    """Create a minimal but recognisable task folder and return its path."""
    task = root / name
    (task / "step1_scope_and_research").mkdir(parents=True)
    (task / "step2_analysis").mkdir()
    (task / "step3_report").mkdir()
    if results is not None:
        (task / "results.json").write_text(json.dumps(results), encoding="utf-8")
    title = study_title or name.replace("_", " ")
    (task / "study_config.yaml").write_text(
        f'study:\n  title: "{title}"\n  task_type: "B"\n', encoding="utf-8"
    )
    return task


@pytest.fixture
def isolated(tmp_path, monkeypatch):
    """Point the resolver at a temporary settings file and clear the env."""
    monkeypatch.setattr(task_roots, "SETTINGS_FILE", tmp_path / "task_defaults.json")
    monkeypatch.setattr(
        new_task,
        "task_defaults_path",
        lambda: str(task_roots.SETTINGS_FILE),
    )
    monkeypatch.setattr(
        new_task, "default_base_folder", lambda: str(tmp_path / "neqsim-agentic-ai")
    )
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.delenv("NEQSIM_TASK_ROOT", raising=False)
    import setup_profiles

    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [])
    return tmp_path


def test_saved_root_is_used_when_tasks_live_outside_the_repo(isolated):
    external = isolated / "elsewhere"
    external.mkdir()
    make_task(external, "2026-01-01_outside_task")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"task_root": str(external)}), encoding="utf-8"
    )

    roots = task_roots.resolve_task_roots()
    assert external.resolve() in roots
    names = [folder.name for folder in task_roots.find_task_folders(roots)]
    assert names == ["2026-01-01_outside_task"]


def test_unresolvable_root_does_not_hide_healthy_corpus(isolated, monkeypatch):
    broken = isolated / "loop"
    healthy = isolated / "healthy"
    healthy.mkdir()
    task = make_task(healthy, "2026-01-01_healthy")
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join(map(str, (broken, healthy))))
    original_resolve = task_roots.Path.resolve

    def resolve(path, *args, **kwargs):
        if path == broken:
            # Emulate pathlib on Python 3.11/3.12 independently of host OS.
            raise RuntimeError("Symlink loop")
        return original_resolve(path, *args, **kwargs)

    monkeypatch.setattr(task_roots.Path, "resolve", resolve)
    assert task_roots.resolve_task_roots() == [healthy.resolve()]
    assert task_roots.find_task_folders() == [task.resolve()]


def test_malformed_saved_root_does_not_hide_healthy_corpus(isolated):
    healthy = isolated / "healthy"
    healthy.mkdir()
    task = make_task(healthy, "2026-01-01_healthy")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"task_roots": ["bad\x00root", str(healthy)]}),
        encoding="utf-8",
    )

    assert task_roots.resolve_task_roots() == [healthy.resolve()]
    assert task_roots.find_task_folders() == [task.resolve()]


def test_inaccessible_directory_does_not_hide_healthy_tasks(isolated, monkeypatch):
    blocked_root = isolated / "blocked"
    healthy = isolated / "healthy"
    blocked_root.mkdir()
    healthy.mkdir()
    blocked_entry = make_task(healthy, "2026-01-01_blocked")
    task = make_task(healthy, "2026-01-02_healthy")
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join(map(str, (blocked_root, healthy))))
    original_is_dir = task_roots.Path.is_dir

    def is_dir(path):
        if path in (blocked_root, blocked_entry):
            raise PermissionError("Access denied")
        return original_is_dir(path)

    monkeypatch.setattr(task_roots.Path, "is_dir", is_dir)
    assert task_roots.resolve_task_roots() == [healthy.resolve()]
    assert task_roots.find_task_folders() == [task]
    assert task_roots.duplicate_task_folders() == {}


def test_cli_reports_unreadable_root_and_keeps_healthy_tasks(
    isolated, monkeypatch, capsys
):
    blocked = isolated / "blocked"
    healthy = isolated / "healthy"
    blocked.mkdir()
    healthy.mkdir()
    make_task(healthy, "2026-01-01_healthy")
    monkeypatch.setenv("NEQSIM_TASK_ROOT", os.pathsep.join(map(str, (blocked, healthy))))
    original_iterdir = task_roots.Path.iterdir

    def iterdir(path):
        if path == blocked.resolve():
            raise PermissionError("Access denied")
        return original_iterdir(path)

    monkeypatch.setattr(task_roots.Path, "iterdir", iterdir)
    monkeypatch.setattr(sys, "argv", ["task_roots"])
    assert task_roots.main() == 0
    output = capsys.readouterr().out
    assert f"{blocked.resolve()}  (unavailable)" in output
    assert f"{healthy.resolve()}  (1 tasks)" in output
    assert "1 unique task folders" in output


def test_saved_base_folder_discovers_its_tasks_child(isolated):
    base = isolated / "agentic data"
    tasks = base / "tasks"
    tasks.mkdir(parents=True)
    make_task(tasks, "2026-01-01_base_task")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"base_folder": str(base)}), encoding="utf-8"
    )

    roots = task_roots.resolve_task_roots()

    assert tasks.resolve() in roots
    assert [folder.name for folder in task_roots.find_task_folders(roots)] == [
        "2026-01-01_base_task"
    ]


def test_environment_overrides_saved_setting(isolated, monkeypatch):
    saved, env = isolated / "saved", isolated / "env"
    saved.mkdir()
    env.mkdir()
    make_task(saved, "2026-01-01_saved")
    make_task(env, "2026-01-02_env")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"task_root": str(saved)}), encoding="utf-8"
    )
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(env))

    roots = task_roots.resolve_task_roots()
    assert roots[0] == env.resolve()
    # Both corpora stay searchable so no prior work is invisible.
    assert saved.resolve() in roots


@pytest.mark.parametrize("configured_by", ["environment", "saved", "saved_list", "explicit"])
def test_configured_roots_do_not_evaluate_conflicting_profiles(
    isolated, monkeypatch, configured_by
):
    import setup_profiles

    root = isolated / "configured"
    root.mkdir()
    providers = [
        SimpleNamespace(
            name=name,
            value=f"{name}:defaults",
            load=lambda: lambda: {"task_root": str(root)},
        )
        for name in ("first", "second")
    ]
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: providers)
    if configured_by == "environment":
        monkeypatch.setenv("NEQSIM_TASK_ROOT", str(root))
    elif configured_by == "saved":
        task_roots.SETTINGS_FILE.write_text(json.dumps({"task_root": str(root)}))
    elif configured_by == "saved_list":
        task_roots.SETTINGS_FILE.write_text(json.dumps({"task_roots": [str(root)]}))

    explicit = str(root) if configured_by == "explicit" else None
    assert task_roots.resolve_task_roots(explicit) == [root.resolve()]


def test_conflicting_profiles_fail_when_default_is_needed(isolated, monkeypatch):
    import setup_profiles

    providers = [
        SimpleNamespace(
            name=name,
            value=f"{name}:defaults",
            load=lambda: lambda: {"task_root": str(isolated)},
        )
        for name in ("first", "second")
    ]
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: providers)
    with pytest.raises(ValueError, match="both provide task_root"):
        task_roots.resolve_task_roots()


def test_profile_root_is_searched_when_no_roots_are_configured(isolated, monkeypatch):
    import setup_profiles

    root = isolated / "profile"
    root.mkdir()
    provider = SimpleNamespace(
        name="site", value="site:defaults", load=lambda: lambda: {"task_root": str(root)}
    )
    monkeypatch.setattr(setup_profiles, "entry_points", lambda **kwargs: [provider])
    assert task_roots.resolve_task_roots() == [root.resolve()]


def test_default_base_root_is_searched(isolated):
    task_root = isolated / "neqsim-agentic-ai" / "tasks"
    task_root.mkdir(parents=True)

    assert task_roots.resolve_task_roots() == [task_root.resolve()]


def test_several_roots_are_searched_as_one_corpus(isolated):
    first, second = isolated / "a", isolated / "b"
    first.mkdir()
    second.mkdir()
    make_task(first, "2026-01-01_alpha")
    make_task(second, "2026-01-02_beta")

    folders = task_roots.find_task_folders(
        task_roots.resolve_task_roots([str(first), str(second)])
    )
    assert [folder.name for folder in folders] == [
        "2026-01-01_alpha",
        "2026-01-02_beta",
    ]


def test_search_ranks_earlier_tasks_and_skips_the_current_one(isolated):
    root = isolated / "tasks"
    root.mkdir()
    make_task(root, "2026-01-01_compressor_vibration_trip", {"title": "x"})
    make_task(root, "2026-01-02_pipeline_wall_thickness", {"title": "y"})
    make_task(root, "2026-01-03_compressor_surge_review")

    hits = task_corpus.find_similar_tasks(
        "compressor vibration", [root], exclude="2026-01-03_compressor_surge_review"
    )
    assert [h["folder"] for h in hits] == ["2026-01-01_compressor_vibration_trip"]
    assert hits[0]["matched"] == ["compressor", "vibration"]


def test_duplicate_folder_names_are_reported_once_and_flagged(isolated):
    first, second = isolated / "a", isolated / "b"
    first.mkdir()
    second.mkdir()
    make_task(first, "2026-01-01_same")
    make_task(second, "2026-01-01_same")

    roots = task_roots.resolve_task_roots([str(first), str(second)])
    assert len(task_roots.find_task_folders(roots)) == 1
    duplicates = task_roots.duplicate_task_folders(roots)
    assert "2026-01-01_same" in duplicates
    assert len(duplicates["2026-01-01_same"]) == 2


def test_clutter_folders_are_not_mistaken_for_tasks(isolated):
    root = isolated / "root"
    (root / "TASK_TEMPLATE").mkdir(parents=True)
    (root / "__pycache__").mkdir()
    (root / "notes").mkdir()
    make_task(root, "2026-01-01_real")

    folders = task_roots.find_task_folders(task_roots.resolve_task_roots([str(root)]))
    assert [folder.name for folder in folders] == ["2026-01-01_real"]


def test_index_lists_every_task_with_its_headline_results(isolated):
    root = isolated / "root"
    root.mkdir()
    make_task(
        root,
        "2026-01-01_alpha",
        results={
            "objective": "Screen the export line for hydrate risk.",
            "key_results": {"margin_C": 4.2},
            "standards_applied": [{"standard": "NORSOK P-002"}],
            "benchmark_validation": {"tests": []},
        },
        study_title="Hydrate margin, export line",
    )
    make_task(root, "2026-01-02_beta")

    records = [
        task_corpus.summarize_task(folder)
        for folder in task_roots.find_task_folders([root])
    ]
    index = task_corpus.render_index(records, [root])

    assert "Hydrate margin, export line" in index
    assert "2026-01-02_beta" in index
    assert len(records) == 2
    alpha = next(r for r in records if r["folder"] == "2026-01-01_alpha")
    assert alpha["has_results"] is True
    assert alpha["headline"] == "margin_C"
    assert alpha["standards"] == ["NORSOK P-002"]
    assert alpha["benchmark_validation"] is True
    beta = next(r for r in records if r["folder"] == "2026-01-02_beta")
    assert beta["has_results"] is False


@pytest.mark.parametrize(
    "flag, column",
    [
        ("has_results", 3),
        ("benchmark_validation", 4),
        ("uncertainty", 5),
        ("risk_evaluation", 6),
        ("work_record", 7),
        ("sources_md", 8),
    ],
)
def test_index_keeps_every_status_in_its_declared_column(isolated, flag, column):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_status")
    record = task_corpus.summarize_task(task)
    record[flag] = True

    index = task_corpus.render_index([record], [root])
    rows = [line for line in index.splitlines() if line.startswith("|")]
    cells = [[cell.strip() for cell in row.strip("|").split("|")] for row in rows]

    assert len(cells[0]) == len(cells[1]) == len(cells[2]) == 9
    expected = [""] * 6
    expected[column - 3] = "x"
    assert cells[2][3:] == expected


def test_index_links_stay_valid_for_tasks_outside_the_index_folder(isolated):
    first, second = isolated / "a", isolated / "b"
    first.mkdir()
    second.mkdir()
    make_task(first, "2026-01-01_inside")
    make_task(second, "2026-01-02_outside")

    roots = task_roots.resolve_task_roots([str(first), str(second)])
    records = [
        task_corpus.summarize_task(f) for f in task_roots.find_task_folders(roots)
    ]
    index = task_corpus.render_index(records, roots, first)

    assert "(2026-01-01_inside/)" in index
    # A task in another root cannot be reached by a relative link.
    assert "file:///" in index
    assert "(2026-01-02_outside/)" not in index


def test_relink_is_dry_run_by_default(isolated):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_fork")
    vendored = task / "step3_report" / "generate_report.py"
    original = "# a full vendored generator\n" + "x = 1\n" * 500
    vendored.write_text(original, encoding="utf-8")

    forked, relinked, _, _, _ = task_corpus.relink_reports(
        task_roots.find_task_folders([root])
    )
    assert len(forked) == 1
    assert relinked == []
    assert vendored.read_text(encoding="utf-8") == original


def test_relink_replaces_the_fork_and_preserves_hand_written_sections(isolated):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_fork")
    vendored = task / "step3_report" / "generate_report.py"
    vendored.write_text(
        "MANUAL_SECTIONS = {\n"
        '    "executive_summary": "The bed removes 99.99% of the mercury.",\n'
        '    "conclusions": "[Placeholder]",\n'
        "}\n" + "filler = 1\n" * 500,
        encoding="utf-8",
    )

    _, relinked, preserved, _, _ = task_corpus.relink_reports(
        task_roots.find_task_folders([root]), apply_changes=True
    )
    assert len(relinked) == 1
    assert preserved == ["2026-01-01_fork"]

    launcher = vendored.read_text(encoding="utf-8")
    assert task_corpus.LAUNCHER_MARKER in launcher
    assert len(launcher) < 10000

    sections = json.loads(
        (task / "step3_report" / "report_sections.json").read_text(encoding="utf-8")
    )
    manual = sections["manual_sections"]
    assert manual["executive_summary"].startswith("The bed removes")
    # Placeholders are not content and must not be carried over.
    assert "conclusions" not in manual


def test_relink_leaves_tasks_with_custom_report_sections_alone(isolated):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_custom")
    vendored = task / "step3_report" / "generate_report.py"
    original = (
        "MANUAL_SECTIONS = {\n"
        '    "tank_specification": "DN500 cylinder, 250 bar design.",\n'
        "}\n" + "filler = 1\n" * 500
    )
    vendored.write_text(original, encoding="utf-8")

    _, relinked, _, custom, _ = task_corpus.relink_reports(
        task_roots.find_task_folders([root]), apply_changes=True
    )
    assert relinked == []
    assert custom and custom[0][0] == "2026-01-01_custom"
    assert "tank_specification" in " ".join(custom[0][1])
    assert vendored.read_text(encoding="utf-8") == original


def test_env_stamp_records_the_software_that_produced_the_results(isolated):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_alpha", results={"key_results": {"a": 1}})

    assert task_corpus.stamp_environment(task) == "written"

    results = json.loads((task / "results.json").read_text(encoding="utf-8"))
    env = results["environment"]
    assert env["schema"] == task_corpus.ENVIRONMENT_SCHEMA
    assert env["python"].startswith(str(sys.version_info.major))
    assert env["recorded"]
    # A ${revision} placeholder is not a version anyone can reproduce from.
    assert "${" not in env.get("neqsim_version", "")
    # The results themselves must be untouched.
    assert results["key_results"] == {"a": 1}


def test_env_stamp_keeps_an_existing_block_and_reports_missing_results(isolated):
    root = isolated / "root"
    root.mkdir()
    task = make_task(root, "2026-01-01_alpha", results={"key_results": {"a": 1}})
    assert task_corpus.stamp_environment(task) == "written"
    first = json.loads((task / "results.json").read_text(encoding="utf-8"))

    # A second pass must not silently rewrite the recorded environment.
    assert task_corpus.stamp_environment(task) == "kept"
    assert json.loads((task / "results.json").read_text(encoding="utf-8")) == first
    assert task_corpus.stamp_environment(task, force=True) == "written"

    bare = make_task(root, "2026-01-02_no_results")
    assert task_corpus.stamp_environment(bare) == "no results.json"


def test_environment_version_is_resolvable_not_a_pom_placeholder():
    # pom.xml declares <version>${revision}</version>; stamping that helps nobody.
    pom = (
        "<project><artifactId>neqsim</artifactId>"
        "<version>${revision}</version>"
        "<properties><revision>3.20.0</revision></properties></project>"
    )
    assert task_corpus._resolve_pom_property(pom, "${revision}") == "3.20.0"
    assert task_corpus._resolve_pom_property(pom, "3.19.0") == "3.19.0"
    assert task_corpus._resolve_pom_property(pom, "${missing}") == "${missing}"


def test_explicit_root_is_exclusive_so_writes_cannot_escape_it(isolated, monkeypatch):
    named, other = isolated / "named", isolated / "other"
    named.mkdir()
    other.mkdir()
    make_task(named, "2026-01-01_named")
    make_task(other, "2026-01-02_other")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"task_root": str(other)}), encoding="utf-8"
    )
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(other))

    roots = task_roots.resolve_task_roots([str(named)])
    assert roots == [named.resolve()]
    folders = task_roots.find_task_folders(roots)
    assert [folder.name for folder in folders] == ["2026-01-01_named"]



@pytest.mark.parametrize("error", [OSError, RuntimeError, ValueError])
def test_unresolvable_root_does_not_hide_healthy_base(isolated, monkeypatch, error):
    bad = isolated / "bad"
    base = isolated / "base"
    healthy = base / "tasks"
    healthy.mkdir(parents=True)
    task = make_task(healthy, "2026-01-01_healthy")
    task_roots.SETTINGS_FILE.write_text(
        json.dumps({"base_folder": str(base), "task_roots": [str(bad)]}),
        encoding="utf-8",
    )
    path_type = type(bad)
    original = path_type.resolve

    def resolve(path, *args, **kwargs):
        if path == bad:
            raise error("unavailable")
        return original(path, *args, **kwargs)

    monkeypatch.setattr(path_type, "resolve", resolve)
    assert task_roots.find_task_folders() == [task.resolve()]


def test_inaccessible_task_entry_does_not_hide_healthy_task(isolated, monkeypatch):
    root = isolated / "tasks"
    bad = make_task(root, "2026-01-01_bad")
    healthy = make_task(root, "2026-01-02_healthy")
    path_type = type(bad)
    original = path_type.is_dir

    def is_dir(path):
        if path == bad:
            raise PermissionError("unavailable")
        return original(path)

    monkeypatch.setattr(path_type, "is_dir", is_dir)
    assert task_roots.find_task_folders([root]) == [healthy]


if __name__ == "__main__":
    raise SystemExit(pytest.main([__file__, "-q"]))
