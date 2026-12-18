"""End-to-end tests for living tasks: cycles, backtest, solve, promote, schedule, CLI.

They run on the public reference case (synthetic compressor station) and need neither Java
nor enterprise access.
"""

import json
import os
import shutil
import subprocess
import sys
import textwrap
from datetime import UTC, datetime

import neqsim_continuous as nc
import pytest
import yaml
from neqsim_continuous import cli, schedule
from neqsim_continuous.cycle import list_cycles, run_cycle
from neqsim_continuous.drift import DriftMonitor
from neqsim_continuous.living import make_living, promote, read_state
from neqsim_continuous.reference_case import create_reference_task


@pytest.fixture(scope="module")
def reference(tmp_path_factory):
    return create_reference_task(str(tmp_path_factory.mktemp("ref")))


def _copy(task, tmp_path, name):
    target = str(tmp_path / name)
    shutil.copytree(task, target)
    return target


def _fresh_task_process(task, workdir, host, source):
    """Exercise persisted task state without a shared interpreter or task working directory."""
    environment = dict(os.environ)
    environment["PYTHONPATH"] = os.path.dirname(
        os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    )
    environment["NEQSIM_CONTINUOUS_HOST"] = host
    program = "import json, os, sys\ntask = sys.argv[1]\n" + textwrap.dedent(source)
    completed = subprocess.run(
        [sys.executable, "-c", program, str(task)],
        cwd=str(workdir),
        env=environment,
        capture_output=True,
        text=True,
        timeout=120,
    )
    assert completed.returncode == 0, completed.stdout + completed.stderr
    return json.loads(completed.stdout.strip().splitlines()[-1])


def test_drift_monitor_detects_step_and_ignores_noise():
    import random

    rng = random.Random(1)
    monitor = DriftMonitor({"warmup": 30, "confirm": 2})
    alarms = [
        monitor.update("x", rng.gauss(10.0, 1.0))["new_alarm"] for _ in range(200)
    ]
    assert not any(alarms)
    hits = [monitor.update("x", rng.gauss(14.0, 1.0))["new_alarm"] for _ in range(5)]
    assert any(hits)
    floored = DriftMonitor({"warmup": 30, "signals": {"x": {"min_sigma": 10.0}}})
    for _ in range(30):
        floored.update("x", rng.gauss(10.0, 1.0))
    assert not any(
        floored.update("x", rng.gauss(14.0, 1.0))["alarm"] for _ in range(20)
    )


def test_make_living_never_overwrites(tmp_path):
    from neqsim_continuous.plan import load_plan

    task = tmp_path / "old_task"
    task.mkdir()
    (task / "results.json").write_text(
        json.dumps(
            {
                "key_results": {"power_MW": 41.0},
                "recommendations": ["Wash compressor B"],
            }
        ),
        encoding="utf-8",
    )
    (task / "study_config.yaml").write_text("study:\n  title: old\n", encoding="utf-8")
    before = (task / "results.json").read_text(encoding="utf-8")
    report = make_living(str(task))
    assert (task / "results.json").read_text(encoding="utf-8") == before
    assert os.path.exists(os.path.join(str(task), "continuous", "cycle_plan.yaml"))
    assert "continuous:" in (task / "study_config.yaml").read_text(encoding="utf-8")
    items = nc.Ledger(
        os.path.join(str(task), "continuous", "ledger", "events.jsonl")
    ).current()
    assert [i["title"] for i in items.values()] == ["Wash compressor B"]
    assert report["created"]
    assert nc.analyze_evidence(str(task), load_plan(str(task)))["status"] == "unchanged"
    again = make_living(str(task))
    assert not again["created"]
    assert (
        len(
            nc.Ledger(
                os.path.join(str(task), "continuous", "ledger", "events.jsonl")
            ).current()
        )
        == 1
    )


def test_monitor_cycle_resume_and_degraded(reference, tmp_path):
    task = _copy(reference, tmp_path, "cycle")
    now = datetime(2025, 11, 1, tzinfo=UTC)
    first = run_cycle(task, now=now, no_agent=True)
    assert first["status"] == "complete" and not first["degraded"]
    kpis = json.load(
        open(os.path.join(task, "continuous", "cycles", first["cycle_id"], "kpis.json"))
    )
    assert 0.79 < kpis["polytropic_efficiency"] < 0.81
    rerun = run_cycle(task, now=now, no_agent=True)
    assert rerun["cycle_id"].endswith("-r2")
    plan_path = os.path.join(task, "continuous", "cycle_plan.yaml")
    plan = yaml.safe_load(open(plan_path))
    plan["sources"]["historian"] = {"adapter": "enterprise-only-adapter"}
    yaml.safe_dump(plan, open(plan_path, "w"))
    degraded = run_cycle(task, now=datetime(2025, 11, 2, tzinfo=UTC), no_agent=True)
    assert degraded["degraded"] and degraded["sources"]["historian"] == "not_installed"
    assert len(list_cycles(task)) == 3


def test_dry_run_leaves_state_unchanged(reference, tmp_path):
    task = _copy(reference, tmp_path, "dry")
    watermarks = os.path.join(task, "continuous", "watermarks.json")
    existed = os.path.exists(watermarks)
    run_cycle(
        task,
        now=datetime(2025, 11, 1, tzinfo=UTC),
        dry_run=True,
        no_agent=True,
    )
    assert os.path.exists(watermarks) == existed


def test_backtest_detects_injected_faults_without_false_alarms(reference, tmp_path):
    task = _copy(reference, tmp_path, "backtest")
    report = nc.run_backtest(
        task,
        datetime(2025, 10, 2, tzinfo=UTC),
        datetime(2026, 7, 16, tzinfo=UTC),
    )
    assert report["detected"] == 3, report["expected"]
    assert report["false_alarms"] == []
    delays = {e["trigger"]: e["delay_days"] for e in report["expected"]}
    assert (
        delays["drift:flow_meter_mismatch_pct"] <= 5
        and delays["drift:suction_pressure_bara"] <= 5
    )
    assert delays["drift:polytropic_efficiency"] <= 45
    assert os.path.exists(
        os.path.join(task, "continuous", "backtests", "backtest", "backtest_report.md")
    )
    # The live task state is untouched by a backtest.
    assert list_cycles(task) == []


def test_backtest_is_reproducible(reference, tmp_path):
    task = _copy(reference, tmp_path, "repro")
    report = nc.run_backtest(
        task,
        datetime(2025, 10, 2, tzinfo=UTC),
        datetime(2025, 10, 12, tzinfo=UTC),
        check_reproducibility=True,
    )
    assert report["reproducibility"] == 1.0


def test_solve_until_goal_and_infeasible(reference, tmp_path):
    task = _copy(reference, tmp_path, "solve")
    state = nc.solve(task, until="goal", no_agent=True)
    assert state["state"] == "goal_met" and state["details"]["value"] >= 2.0
    assert read_state(task)["phase"] == "monitoring"

    hard = _copy(reference, tmp_path, "solve_hard")
    goal_path = os.path.join(hard, "continuous", "goal.yaml")
    goal = yaml.safe_load(open(goal_path))
    goal["objective"]["target"] = 5.0
    yaml.safe_dump(goal, open(goal_path, "w"))
    state = nc.solve(hard, until="goal", no_agent=True)
    assert state["state"] == "infeasible"


def test_goal_edited_after_confirmation_needs_reconfirmation(reference, tmp_path):
    """A confirmed goal must not be loosened to declare it met (plugin#73)."""
    from neqsim_continuous.plan import load_goal
    from neqsim_continuous.solve import check_goal_confirmation

    task = _copy(reference, tmp_path, "goal_lock")
    goal_path = os.path.join(task, "continuous", "goal.yaml")
    check_goal_confirmation(task, load_goal(task))
    assert os.path.exists(os.path.join(task, "continuous", "goal_confirmation.json"))

    goal = yaml.safe_load(open(goal_path))
    goal["objective"]["target"] = 0.1
    yaml.safe_dump(goal, open(goal_path, "w"))
    with pytest.raises(ValueError, match="changed after it was confirmed"):
        nc.solve(task, until="goal", no_agent=True)

    goal["confirmed_by"] = "A. Engineer, re-confirmed lower target"
    yaml.safe_dump(goal, open(goal_path, "w"))
    check_goal_confirmation(task, load_goal(task))


def test_living_report_follows_every_change(reference, tmp_path):
    task = _copy(reference, tmp_path, "report")
    report = os.path.join(task, "continuous", "LIVING_REPORT.md")
    assert os.path.exists(report), "task-living writes the first living report"
    run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    text = open(report, encoding="utf-8").read()
    assert (
        "Latest values against the baseline" in text and "polytropic_efficiency" in text
    )
    state = nc.solve(task, until="goal", no_agent=True)
    text = open(report, encoding="utf-8").read()
    assert "Goal progress" in text and "goal_met" in text and "task-promote" in text
    promote(task, state["history"][-1]["cycle"], "Reviewer", note="accepted")
    text = open(report, encoding="utf-8").read()
    assert (
        "B-{} (current)".format(state["history"][-1]["cycle"]) in text
        and "Reviewer" in text
    )
    assert "task-promote" not in text
    kpis = json.load(open(os.path.join(task, "continuous", "baseline", "kpis.json")))
    assert kpis["polytropic_efficiency"] == 0.8 and kpis["power_reduction_pct"] >= 2.0
    assert (
        cli.main(["ledger", task, "set", "OPP-0001", "accepted", "--by", "Reviewer"])
        == 0
    )
    assert "| OPP-0001 | accepted |" in open(report, encoding="utf-8").read()
    os.remove(report)
    assert cli.main(["report", task]) == 0 and os.path.exists(report)


def test_living_report_never_breaks_a_cycle(reference, tmp_path, monkeypatch):
    from neqsim_continuous import living_report

    task = _copy(reference, tmp_path, "report_fail")
    monkeypatch.setattr(living_report, "build", lambda task_dir: 1 / 0)
    manifest = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    assert manifest["status"] == "complete"


def test_living_report_regenerates_formal_report_when_configured(
    reference, tmp_path, monkeypatch
):
    from neqsim_continuous import living_report

    task = _copy(reference, tmp_path, "report_formal")
    calls = []
    monkeypatch.setattr(
        living_report, "regenerate_formal", lambda task_dir: calls.append(task_dir)
    )
    plan_path = os.path.join(task, "continuous", "cycle_plan.yaml")
    plan = yaml.safe_load(open(plan_path))
    plan["report"] = {"formal": "on_promote"}
    yaml.safe_dump(plan, open(plan_path, "w"))
    manifest = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    assert calls == []
    promote(task, manifest["cycle_id"], "Reviewer")
    assert len(calls) == 1


def test_multi_day_final_report_uses_canonical_pipeline_and_is_immutable(
    reference, tmp_path
):
    docx = pytest.importorskip("docx")
    task = _copy(reference, tmp_path, "multi_day_final")

    # Day 1: collect a validated operating snapshot.  Day 2: solve and promote the
    # reviewed current-best result.  Day 3: issue the standalone Final Report.
    run_cycle(task, now=datetime(2026, 3, 10, tzinfo=UTC), no_agent=True)
    solved = nc.solve(task, until="goal", no_agent=True)
    source_cycle = solved["history"][-1]["cycle"]
    promote(
        task, source_cycle, "Engineering reviewer", note="accepted for final delivery"
    )
    final = nc.finalize_report(
        task,
        reviewer="Engineering reviewer",
        note="issued for delivery",
        now=datetime(2026, 3, 12, tzinfo=UTC),
    )

    assert final["revision"] == "FR-001" and final["status"] == "complete"
    assert not final["reused"]
    formats = {item["format"] for item in final["outputs"]}
    assert formats == {"docx", "html"}
    paths = {
        item["format"]: os.path.join(task, item["path"]) for item in final["outputs"]
    }
    with open(paths["docx"], "rb") as report_file:
        assert report_file.read(2) == b"PK"
    with open(paths["html"], encoding="utf-8") as report_file:
        html = report_file.read()
    assert "Final Report Record" in html
    assert "continuous/LIVING_REPORT.md" in html
    assert "Transient cycle history is deliberately not reproduced here" in html
    assert "How the Live Study Developed" in html
    assert "Inputs." in html and "separate" in html
    assert "<img" in html and "Objective after each solve round" in html
    figures_dir = os.path.join(task, "step3_report", "final", "FR-001", "figures")
    assert os.path.isfile(
        os.path.join(figures_dir, "objective_progress_by_solve_round.png")
    )
    assert os.path.isfile(os.path.join(figures_dir, "workflow_of_the_living_task.png"))
    # The original study's figures and report are not touched by the final report.
    original_figures = os.path.join(task, "figures")
    assert not os.path.isdir(original_figures) or not any(
        name.startswith(("objective_progress", "workflow_of"))
        for name in os.listdir(original_figures)
    )
    word = docx.Document(paths["docx"])
    word_text = "\n".join(paragraph.text for paragraph in word.paragraphs)
    assert "Final Report Record" in word_text
    assert "step3_report/WORK_RECORD.md" in word_text

    # Final generation has a dedicated output directory and does not replace the
    # ordinary current-best report output manifest.
    assert not os.path.exists(
        os.path.join(task, "step3_report", ".report_outputs.json")
    )
    five_second = nc.status(task)
    assert five_second["final_report"]["revision"] == "FR-001"
    assert not five_second["final_report"]["stale"]
    assert "FR-001" in five_second["next_action"]

    repeated = nc.finalize_report(
        task,
        reviewer="Engineering reviewer",
        note="issued for delivery",
        now=datetime(2026, 3, 13, tzinfo=UTC),
    )
    assert repeated["revision"] == "FR-001" and repeated["reused"]

    # Report-build environment provenance is not an engineering result change.
    results_path = os.path.join(task, "results.json")
    with open(results_path, encoding="utf-8") as results_file:
        results = json.load(results_file)
    results["environment"] = {"python": "different-report-host"}
    with open(results_path, "w", encoding="utf-8") as handle:
        json.dump(results, handle, indent=2)
    assert not nc.final_report_status(task)["stale"]

    # A changed engineering result invalidates the issued report and cannot be
    # finalized until the new result has been validated and promoted.
    results["key_results"]["power_reduction_pct"] += 0.1
    with open(results_path, "w", encoding="utf-8") as handle:
        json.dump(results, handle, indent=2)
    assert nc.final_report_status(task)["stale"]
    with pytest.raises(nc.FinalReportError, match="differs from the promoted baseline"):
        nc.finalize_report(task, reviewer="Engineering reviewer")


def test_relocated_task_resumes_updates_and_finalizes_in_fresh_processes(tmp_path):
    """Qualify the #4187 handoff using only copied task files and supported public commands."""
    first_root = tmp_path / "first host"
    first_root.mkdir()
    original = first_root / "study"
    started = _fresh_task_process(
        original,
        first_root,
        "host-a",
        """
        from datetime import datetime, timedelta, timezone
        import yaml
        from neqsim_continuous.cycle import run_cycle
        from neqsim_continuous.plan import load_plan, write_json
        from neqsim_continuous.reference_case import create_reference_task
        from neqsim_continuous.state import write_state

        now = datetime.now(timezone.utc)
        create_reference_task(os.path.dirname(task), name=os.path.basename(task),
                              start=now - timedelta(days=1), days=3)
        plan = load_plan(task)
        plan["evidence"]["rules"] = [{
            "name": "brief", "match": "**/brief.md", "stages": ["diff"],
            "conclusions": ["power-reduction conclusion"],
        }]
        with open(os.path.join(task, "continuous", "cycle_plan.yaml"), "w") as handle:
            yaml.safe_dump(plan, handle)
        # Fault injection at a persisted stage boundary: the process exits before
        # the solve history is checkpointed, while its solver state is already durable.
        cycle = run_cycle(task, mode="solve", now=now,
                          stages=plan["solve"]["stages"][:3], no_agent=True)
        cycle["status"] = "running"
        cycle.pop("finished_at", None)
        write_json(os.path.join(task, "continuous", "cycles", cycle["cycle_id"],
                                "cycle.json"), cycle)
        write_state(task, {
            "state": "solving", "phase": "solving", "history": [], "agent_sessions": 0,
            "solve_session": {"id": "S-portable", "status": "running", "until": "goal",
                              "started_at": cycle["started_at"]},
        })
        print(json.dumps({"cycle": cycle["cycle_id"], "value": cycle["solve"]["value"]}))
    """,
    )

    second_root = tmp_path / "second host"
    second_root.mkdir()
    relocated = second_root / "renamed study"
    shutil.move(str(original), str(relocated))
    assert not original.exists()
    resumed = _fresh_task_process(
        relocated,
        second_root,
        "host-b",
        """
        import neqsim_continuous as nc
        from neqsim_continuous.plan import read_json

        before = nc.status(task)
        assert before["resume"]["available"]
        assert before["evidence"]["inventory_status"] == "unchanged"
        result = nc.resume(task, no_agent=True)
        state = result["state"]
        assert result["resumed"] and state["state"] == "goal_met"
        assert state["solve_session"]["id"] == "S-portable"
        assert state["last_writer"]["host"] == "host-b"
        assert len(state["history"]) == 3
        first = state["history"][0]
        cycle = read_json(os.path.join(task, "continuous", "cycles", first["cycle"],
                                       "cycle.json"))
        assert cycle["resume_count"] == 1
        assert cycle["recovery"]["previous_host"] == "host-a"
        assert cycle["recovery"]["resumed_host"] == "host-b"
        assert len({row["cycle"] for row in state["history"]}) == 3
        nc.promote(task, state["history"][-1]["cycle"], "Test reviewer")
        print(json.dumps({"cycle": first["cycle"], "value": first["value"],
                          "schema": state["schema_version"]}))
    """,
    )
    assert resumed["cycle"] == started["cycle"]
    assert (
        resumed["value"] == started["value"]
    )  # completed solver was not executed twice
    assert resumed["schema"] == "1.1"

    final = _fresh_task_process(
        relocated,
        second_root,
        "host-c",
        """
        import contextlib
        import hashlib
        import io
        import subprocess
        import neqsim_continuous as nc
        from neqsim_continuous import cli

        brief = os.path.join(task, "step1_scope_and_research", "references", "manual", "brief.md")
        with open(brief, "a", encoding="utf-8") as handle:
            handle.write("\\nRevision B: clarify the public calculation basis.\\n")
        view = nc.status(task)
        assert view["evidence"]["changed_files"] == 1
        assert view["evidence"]["affected_conclusions"] == ["power-reduction conclusion"]
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            assert cli.main(["update", task, "--no-agent"]) == 0
        updated = json.loads(output.getvalue())
        assert updated["accepted"] and not updated["full_rerun"]
        assert "script:station_model" not in updated["selected_stages"]
        assert "refresh" not in updated["selected_stages"]
        assert updated["provenance"][0]["evidence"][0]["sha256"]
        nc.promote(task, updated["cycle"]["cycle_id"], "Test reviewer")

        # Generate an ordinary current-best report with the real canonical CLI,
        # then prove issuing the final revision preserves its files byte for byte.
        canonical = os.path.join(os.path.dirname(cli.__file__), "..", "neqsim_cli.py")
        generated = subprocess.run([sys.executable, canonical, "report", task],
                                   capture_output=True, text=True, timeout=120)
        assert generated.returncode == 0, generated.stdout + generated.stderr
        report_dir = os.path.join(task, "step3_report")
        current = {}
        for name in os.listdir(report_dir):
            path = os.path.join(report_dir, name)
            if os.path.isfile(path) and name.endswith((".docx", ".html", ".json")):
                with open(path, "rb") as handle:
                    current[name] = hashlib.sha256(handle.read()).hexdigest()
        assert any(name.endswith(".docx") for name in current)
        assert any(name.endswith(".html") for name in current)
        issued = nc.finalize_report(task, reviewer="Test reviewer")
        assert issued["revision"] == "FR-001" and issued["status"] == "complete"
        for name, expected in current.items():
            with open(os.path.join(report_dir, name), "rb") as handle:
                assert hashlib.sha256(handle.read()).hexdigest() == expected
        assert {row["format"] for row in issued["outputs"]} == {"docx", "html"}
        assert not nc.final_report_status(task)["stale"]
        print(json.dumps({"revision": issued["revision"], "outputs": issued["outputs"]}))
    """,
    )
    assert final["revision"] == "FR-001"

    third_root = tmp_path / "third host"
    third_root.mkdir()
    delivered = third_root / "delivered study"
    shutil.move(str(relocated), str(delivered))
    assert not relocated.exists()
    checked = _fresh_task_process(
        delivered,
        third_root,
        "host-d",
        """
        import neqsim_continuous as nc

        view = nc.status(task)
        assert view["evidence"]["inventory_status"] == "unchanged"
        assert view["final_report"]["available"]
        assert view["final_report"]["outputs_valid"]
        assert not view["final_report"]["stale"]
        repeated = nc.finalize_report(task, reviewer="Test reviewer")
        assert repeated["reused"] and repeated["revision"] == "FR-001"
        assert all(not os.path.isabs(item["path"]) for item in repeated["outputs"])
        print(json.dumps({"outputs": repeated["outputs"]}))
    """,
    )
    assert checked["outputs"] == final["outputs"]


def test_living_report_explains_itself_and_draws_improvement_figures(
    reference, tmp_path
):
    task = _copy(reference, tmp_path, "readable_report")
    run_cycle(task, now=datetime(2026, 3, 10, tzinfo=UTC), no_agent=True)
    solved = nc.solve(task, until="goal", no_agent=True)
    promote(task, solved["history"][-1]["cycle"], "Reviewer")
    with open(
        os.path.join(task, "continuous", "LIVING_REPORT.md"), encoding="utf-8"
    ) as handle:
        text = handle.read()
    for heading in (
        "## In short",
        "### What needs your attention",
        "### How to read this report",
        "## How the task works",
        "## How the task has improved",
        "## Inputs and how they changed",
    ):
        assert heading in text
    assert "**What is being tried:** maximize `power_reduction_pct`" in text
    assert "The goal is reached and the result is validated." in text
    figures = os.path.join(task, "continuous", "report")
    for name in (
        "workflow_of_the_living_task.png",
        "objective_progress_by_solve_round.png",
        "change_since_first_baseline.png",
        "how_the_inputs_changed.png",
    ):
        assert os.path.getsize(os.path.join(figures, name)) > 1000
        assert "report/" + name in text


def test_trigger_text_is_plain_language():
    from neqsim_continuous.living_report import _reading, _trigger_text

    assert "moved away from its normal level" in _trigger_text(
        "drift:polytropic_efficiency"
    )
    assert (
        _trigger_text("constraint_breach:min_temp") == "constraint min_temp is violated"
    )
    assert _trigger_text("something_new") == "something_new"
    objective = {"metric": "x", "direction": "minimize"}
    assert _reading(8.0, 10.0, objective, "x").endswith("better")
    assert _reading(12.0, 10.0, objective, "x").endswith("worse")
    assert _reading(10.0, 10.0, objective, "y") == "same as baseline"


def test_final_report_future_schema_fails_closed(reference, tmp_path):
    task = _copy(reference, tmp_path, "future_final_schema")
    path = os.path.join(task, "continuous", "final_report.json")
    with open(path, "w", encoding="utf-8") as handle:
        json.dump({"schema_version": "2.0", "revision": "FR-001"}, handle)
    with pytest.raises(nc.FinalReportError, match="supports up to"):
        nc.final_report_status(task)


def test_final_report_rejects_output_outside_task(reference, tmp_path):
    from neqsim_continuous.plan import file_sha256

    task = _copy(reference, tmp_path, "escaped_final_output")
    outside = tmp_path / "outside.html"
    outside.write_text("not a task report", encoding="utf-8")
    path = os.path.join(task, "continuous", "final_report.json")
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(
            {
                "schema_version": "1.0",
                "revision": "FR-001",
                "input_fingerprint": "invalid",
                "outputs": [
                    {
                        "path": "../outside.html",
                        "format": "html",
                        "sha256": file_sha256(str(outside)),
                    }
                ],
            },
            handle,
        )
    report = nc.final_report_status(task)
    assert not report["available"]
    assert not report["outputs_valid"]
    assert not report["outputs"][0]["exists"]


def test_solve_refuses_unconfirmed_goal(reference, tmp_path):
    task = _copy(reference, tmp_path, "unconfirmed")
    goal_path = os.path.join(task, "continuous", "goal.yaml")
    goal = yaml.safe_load(open(goal_path))
    goal["confirmed_by"] = None
    yaml.safe_dump(goal, open(goal_path, "w"))
    with pytest.raises(ValueError, match="not confirmed"):
        nc.solve(task, no_agent=True)
    assert (
        nc.solve(task, no_agent=True, allow_unconfirmed=True, reset=True)["state"]
        == "goal_met"
    )


def test_promote_archives_previous_baseline(reference, tmp_path):
    task = _copy(reference, tmp_path, "promote")
    manifest = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    result = promote(task, manifest["cycle_id"], reviewer="engineer", note="reviewed")
    assert (
        result["id"] == "B-" + manifest["cycle_id"]
        and result["promoted_by"] == "engineer"
    )
    history = os.path.join(task, "continuous", "baseline", "history")
    assert os.listdir(history)
    with pytest.raises(ValueError):
        promote(task, "no-such-cycle", reviewer="engineer")


def test_schedule_build_uses_shared_python(reference):
    spec = schedule.build(reference, daily="05:30")
    assert "task-cycle" in spec["command"] and "--mode monitor" in spec["command"]
    assert "--standard-first" in spec["command"]
    assert spec["windows"][spec["windows"].index("/ST") + 1] == "05:30"
    assert spec["cron"].startswith("30 5 * * *")
    # /TR always points at a short wrapper script (schtasks caps /TR at 261 chars,
    # which long OneDrive-style task paths can exceed).
    assert (
        spec["windows"][spec["windows"].index("/TR") + 1]
        == 'conhost.exe --headless "' + spec["wrapper_path"] + '"'
    )
    assert spec["command"] in spec["wrapper_script"]


def test_schedule_build_every_hours(reference):
    spec = schedule.build(reference, every_hours=2)
    assert spec["windows"][spec["windows"].index("/SC") + 1] == "HOURLY"
    assert spec["windows"][spec["windows"].index("/MO") + 1] == "2"
    assert spec["windows"][spec["windows"].index("/ST") + 1] == "00:00"
    assert spec["cron"] == "0 */2 * * * " + spec["command"]
    with pytest.raises(ValueError):
        schedule.build(reference, every_hours=0)


def test_cycle_standard_first_marks_degraded(reference, tmp_path, monkeypatch):
    from neqsim_continuous import standard_first

    task = _copy(reference, tmp_path, "standard_first")

    def fake_ensure(task_dir):
        return {
            "schema_version": "1.0",
            "ready": False,
            "readiness": "incomplete",
            "hard_missing": ["formal_report"],
            "checks": {"formal_report": False},
        }

    monkeypatch.setattr(standard_first, "ensure", fake_ensure)
    manifest = run_cycle(
        task,
        now=datetime(2025, 11, 1, tzinfo=UTC),
        no_agent=True,
        standard_first=True,
    )
    assert manifest["degraded"]
    assert manifest["standard_first"]["hard_missing"] == ["formal_report"]
    assert "standard_first:incomplete" in manifest["triggers"]


def test_validator_checks_living_tasks_only(reference, tmp_path):
    from pathlib import Path

    from validate_task_results import check_continuous, find_results_files

    task = Path(_copy(reference, tmp_path, "validate"))
    assert check_continuous(task) == []
    assert check_continuous(tmp_path) == []  # ordinary folder: silent
    run_cycle(str(task), now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    (task / "continuous" / "cycles" / "x-results").mkdir()
    (task / "continuous" / "cycles" / "x-results" / "results.json").write_text(
        "{}", encoding="utf-8"
    )
    assert find_results_files([task]) == [task / "results.json"]
    os.remove(str(task / "continuous" / "baseline" / "baseline.json"))
    assert any("baseline.json" in w for w in check_continuous(task))


def test_cli_status_and_ledger(reference, tmp_path, capsys):
    task = _copy(reference, tmp_path, "cli")
    assert cli.main(["status", task]) == 0
    assert '"phase"' in capsys.readouterr().out
    assert cli.main(["ledger", task, "list"]) == 0
    assert "OPP-0001" in capsys.readouterr().out
    assert (
        cli.main(["ledger", task, "set", "OPP-0001", "accepted", "--by", "engineer"])
        == 0
    )
    items = nc.Ledger(
        os.path.join(task, "continuous", "ledger", "events.jsonl")
    ).current()
    assert items["OPP-0001"]["status"] == "accepted"


def test_cli_final_report_dispatches_review_metadata(
    reference, tmp_path, monkeypatch, capsys
):
    from neqsim_continuous import final_report

    task = _copy(reference, tmp_path, "cli_final")
    calls = []

    def fake_finalize(task_dir, reviewer, note="", pdf=False):
        calls.append((task_dir, reviewer, note, pdf))
        return {"revision": "FR-001", "status": "complete"}

    monkeypatch.setattr(final_report, "finalize", fake_finalize)
    assert (
        cli.main(
            [
                "report",
                task,
                "--final",
                "--reviewer",
                "Reviewer",
                "--note",
                "issued",
                "--pdf",
            ]
        )
        == 0
    )
    assert calls == [(task, "Reviewer", "issued", True)]
    assert '"revision": "FR-001"' in capsys.readouterr().out


def test_cli_defaults_to_the_task_root(tmp_path, monkeypatch, capsys):
    root = tmp_path / "task_root"
    monkeypatch.setenv("NEQSIM_TASK_ROOT", str(root))
    monkeypatch.chdir(tmp_path)
    assert cli.task_root() == str(root)
    assert cli.main(["reference-case"]) == 0
    task = os.path.join(str(root), "reference_compressor_station")
    assert capsys.readouterr().out.strip() == task and os.path.isdir(task)
    assert cli.main(["status", "reference_compressor_station"]) == 0
    assert '"task": "reference_compressor_station"' in capsys.readouterr().out
    assert cli.main(["status"]) == 0
    assert "reference_compressor_station" in capsys.readouterr().out
    with pytest.raises(SystemExit, match="also looked in the task root"):
        cli.main(["cycle", "no_such_task"])


def test_state_schema_migrates_and_future_schema_fails_closed(reference, tmp_path):
    from neqsim_continuous.state import read_state

    task = _copy(reference, tmp_path, "state_schema")
    path = os.path.join(task, "continuous", "state.json")
    with open(path, encoding="utf-8") as state_file:
        legacy = json.load(state_file)
    legacy.pop("schema_version", None)
    with open(path, "w", encoding="utf-8") as state_file:
        json.dump(legacy, state_file)
    migrated = read_state(task)
    assert migrated["schema_version"] == "1.1"
    assert migrated["migrated_from"] == "1.0"
    with open(path, encoding="utf-8") as state_file:
        migrated_on_disk = json.load(state_file)
    assert migrated_on_disk["schema_version"] == "1.1"

    future = dict(migrated, schema_version="2.0")
    with open(path, "w", encoding="utf-8") as state_file:
        json.dump(future, state_file)
    with pytest.raises(nc.StateSchemaError, match="Upgrade NeqSim"):
        nc.status(task)


def test_cycle_resumes_same_id_on_another_day(reference, tmp_path):
    task = _copy(reference, tmp_path, "cross_day_cycle")
    first = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    cycle_path = os.path.join(
        task, "continuous", "cycles", first["cycle_id"], "cycle.json"
    )
    with open(cycle_path, encoding="utf-8") as cycle_file:
        interrupted = json.load(cycle_file)
    interrupted["status"] = "running"
    interrupted["stages"] = interrupted["stages"][:3]
    interrupted.pop("finished_at", None)
    with open(cycle_path, "w", encoding="utf-8") as cycle_file:
        json.dump(interrupted, cycle_file)

    resumed = run_cycle(task, now=datetime(2025, 11, 2, tzinfo=UTC), no_agent=True)
    assert resumed["cycle_id"] == first["cycle_id"]
    assert resumed["status"] == "complete"
    assert resumed["resume_count"] == 1
    assert resumed["recovery"]["kind"] == "interrupted_cycle"
    assert len(list_cycles(task)) == 1


def test_cycle_resume_preserves_completed_side_effect_metadata(reference, tmp_path):
    task = _copy(reference, tmp_path, "resume_side_effects")
    first = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    assert first["notifications"]
    assert first["agent_review"]
    cycle_path = os.path.join(
        task, "continuous", "cycles", first["cycle_id"], "cycle.json"
    )
    with open(cycle_path, encoding="utf-8") as cycle_file:
        interrupted = json.load(cycle_file)
    interrupted["status"] = "running"
    interrupted.pop("finished_at", None)
    with open(cycle_path, "w", encoding="utf-8") as cycle_file:
        json.dump(interrupted, cycle_file)

    resumed = run_cycle(task, now=datetime(2025, 11, 2, tzinfo=UTC), no_agent=True)
    assert resumed["cycle_id"] == first["cycle_id"]
    assert resumed["notifications"] == first["notifications"]
    assert resumed["agent_review"] == first["agent_review"]


def test_solve_adopts_completed_uncheckpointed_cycle(reference, tmp_path):
    from neqsim_continuous.solve import DEFAULT_SOLVE_STAGES
    from neqsim_continuous.state import write_state

    task = _copy(reference, tmp_path, "solve_recovery")
    manifest = run_cycle(
        task,
        mode="solve",
        now=datetime(2025, 11, 1, tzinfo=UTC),
        stages=DEFAULT_SOLVE_STAGES,
        no_agent=True,
    )
    write_state(
        task,
        {
            "state": "solving",
            "phase": "solving",
            "history": [],
            "agent_sessions": 0,
            "until": "goal",
            "solve_session": {
                "id": "S-test",
                "status": "running",
                "started_at": "2025-11-01T00:00:00+00:00",
                "until": "goal",
            },
        },
    )
    state = nc.solve(task, until="goal", no_agent=True)
    matching = [
        entry for entry in state["history"] if entry["cycle"] == manifest["cycle_id"]
    ]
    assert len(matching) == 1
    assert matching[0]["recovered"] is True
    assert state["solve_session"]["status"] == "complete"


def test_five_second_status_and_resume_cli(reference, tmp_path, capsys):
    task = _copy(reference, tmp_path, "five_second_status")
    state = nc.solve(task, until="goal", no_agent=True)
    view = nc.status(task)
    for key in (
        "goal",
        "conclusion",
        "baseline_result",
        "best_validated",
        "attempts",
        "rejected_hypotheses",
        "blockers",
        "evidence",
        "what_changed",
        "next_action",
        "last_run",
        "next_run",
        "resume",
        "state_schema",
    ):
        assert key in view
    assert view["attempts"] == len(state["history"])
    assert view["state_schema"] == "1.1"
    assert cli.main(["resume", task, "--no-agent"]) == 0
    payload = json.loads(capsys.readouterr().out)
    assert payload["resumed"] is False
    assert payload["status"]["state"] == "goal_met"


def test_evidence_inventory_detects_added_modified_and_removed_files(tmp_path):
    from neqsim_continuous.evidence import analyze, initialize

    task = tmp_path / "evidence_inventory"
    references = task / "step1_scope_and_research" / "references"
    references.mkdir(parents=True)
    first = references / "datasheet.txt"
    removed = references / "old-standard.pdf"
    first.write_text("revision A", encoding="utf-8")
    removed.write_bytes(b"old")
    plan = {
        "stages": ["sense", "evidence", "digest"],
        "evidence": {
            "include": ["step1_scope_and_research/references/**/*"],
            "rules": [
                {
                    "name": "documents",
                    "match": "**/*",
                    "stages": ["digest"],
                    "conclusions": ["document basis"],
                }
            ],
        },
    }
    initialized = initialize(str(task), plan)
    assert initialized["status"] == "initialized"

    first.write_text("revision B", encoding="utf-8")
    removed.unlink()
    (references / "new-data.csv").write_text("x\n1\n", encoding="utf-8")
    impact = analyze(str(task), plan)
    changes = {row["path"]: row for row in impact["changes"]}
    assert (
        changes["step1_scope_and_research/references/datasheet.txt"]["change"]
        == "modified"
    )
    assert (
        changes["step1_scope_and_research/references/old-standard.pdf"]["change"]
        == "removed"
    )
    assert (
        changes["step1_scope_and_research/references/new-data.csv"]["change"] == "added"
    )
    assert all(row["before_sha256"] or row["after_sha256"] for row in changes.values())
    assert not any(str(task) in row["path"] for row in changes.values())


def test_evidence_inventory_fails_closed_on_newer_schema(reference, tmp_path):
    task = _copy(reference, tmp_path, "future_evidence_schema")
    inventory_path = os.path.join(task, "continuous", "evidence", "inventory.json")
    with open(inventory_path, encoding="utf-8") as inventory_file:
        persisted = json.load(inventory_file)
    persisted["schema_version"] = "2.0"
    with open(inventory_path, "w", encoding="utf-8") as inventory_file:
        json.dump(persisted, inventory_file)
    from neqsim_continuous.plan import load_plan

    with pytest.raises(nc.EvidenceSchemaError, match="Upgrade NeqSim"):
        nc.analyze_evidence(task, load_plan(task))


def test_task_update_selectively_reruns_mapped_impact_and_retains_kpis(
    reference, tmp_path, capsys
):
    from neqsim_cli import CONTINUOUS_COMMANDS
    from neqsim_continuous.evidence import analyze
    from neqsim_continuous.plan import load_plan

    task = _copy(reference, tmp_path, "selective_evidence_update")
    assert "update" in CONTINUOUS_COMMANDS
    plan_path = os.path.join(task, "continuous", "cycle_plan.yaml")
    with open(plan_path, encoding="utf-8") as plan_file:
        plan = yaml.safe_load(plan_file)
    plan["evidence"] = {
        "rules": [
            {
                "name": "brief-method",
                "match": "**/brief.md",
                "stages": ["diff"],
                "conclusions": ["power-reduction conclusion"],
            }
        ],
        "dependencies": {},
    }
    with open(plan_path, "w", encoding="utf-8") as plan_file:
        yaml.safe_dump(plan, plan_file, sort_keys=False)

    first = run_cycle(task, now=datetime(2025, 11, 1, tzinfo=UTC), no_agent=True)
    with open(
        os.path.join(task, "continuous", "cycles", first["cycle_id"], "kpis.json"),
        encoding="utf-8",
    ) as kpi_file:
        previous_kpis = json.load(kpi_file)
    brief = os.path.join(
        task, "step1_scope_and_research", "references", "manual", "brief.md"
    )
    with open(brief, "a", encoding="utf-8") as brief_file:
        brief_file.write("\n## Revised evidence\nVendor revision B.\n")

    assert cli.main(["update", task, "--no-agent"]) == 0
    payload = json.loads(capsys.readouterr().out)
    assert payload["accepted"] is True
    assert payload["full_rerun"] is False
    assert payload["affected_conclusions"] == ["power-reduction conclusion"]
    assert payload["provenance"][0]["evidence"][0]["sha256"]
    selected = payload["selected_stages"]
    assert "evidence" in selected and "diff" in selected
    assert (
        "refresh" not in selected
        and "script:station_model" not in selected
        and "drift" not in selected
    )

    cycle_id = payload["cycle"]["cycle_id"]
    with open(
        os.path.join(task, "continuous", "cycles", cycle_id, "cycle.json"),
        encoding="utf-8",
    ) as cycle_file:
        manifest = json.load(cycle_file)
    with open(
        os.path.join(task, "continuous", "cycles", cycle_id, "kpis.json"),
        encoding="utf-8",
    ) as kpi_file:
        retained_kpis = json.load(kpi_file)
    assert manifest["selective_rerun"]["enabled"] is True
    assert "refresh" in manifest["selective_rerun"]["retained_stages"]
    assert (
        retained_kpis["polytropic_efficiency"] == previous_kpis["polytropic_efficiency"]
    )
    assert analyze(task, load_plan(task))["status"] == "unchanged"
    with open(
        os.path.join(task, "continuous", "LIVING_REPORT.md"), encoding="utf-8"
    ) as report_file:
        living_report = report_file.read()
    assert "Evidence changes and impact" in living_report


def test_unmapped_evidence_change_fails_closed_to_full_cycle(reference, tmp_path):
    from neqsim_continuous.evidence import analyze, selected_stages
    from neqsim_continuous.plan import load_plan

    task = _copy(reference, tmp_path, "unmapped_evidence")
    new_document = os.path.join(
        task, "step1_scope_and_research", "references", "vendor.pdf"
    )
    with open(new_document, "wb") as document_file:
        document_file.write(b"new revision")
    plan = load_plan(task)
    impact = analyze(task, plan)
    assert impact["full_rerun"] is True
    assert impact["unmapped_paths"] == [
        "step1_scope_and_research/references/vendor.pdf"
    ]
    selected = selected_stages(plan, impact)
    assert set(plan["stages"]).issubset(set(selected))


def test_degraded_evidence_update_keeps_change_pending(reference, tmp_path, capsys):
    from neqsim_continuous.evidence import analyze
    from neqsim_continuous.plan import load_plan

    task = _copy(reference, tmp_path, "degraded_evidence_update")
    plan_path = os.path.join(task, "continuous", "cycle_plan.yaml")
    with open(plan_path, encoding="utf-8") as plan_file:
        plan = yaml.safe_load(plan_file)
    plan["evidence"] = {
        "rules": [
            {
                "name": "failing-check",
                "match": "**/brief.md",
                "stages": ["diff"],
                "kpis": ["candidate_metric"],
                "conclusions": ["candidate result"],
            }
        ],
        "dependencies": {},
    }
    with open(plan_path, "w", encoding="utf-8") as plan_file:
        yaml.safe_dump(plan, plan_file, sort_keys=False)
    brief = os.path.join(
        task, "step1_scope_and_research", "references", "manual", "brief.md"
    )
    with open(brief, "a", encoding="utf-8") as brief_file:
        brief_file.write("\nValidation-relevant revision.\n")

    assert cli.main(["update", task, "--no-agent"]) == 0
    payload = json.loads(capsys.readouterr().out)
    assert payload["cycle"]["degraded"] is True
    assert payload["accepted"] is False
    assert payload["affected_kpis"] == ["candidate_metric"]
    assert analyze(task, load_plan(task))["status"] == "changed"
