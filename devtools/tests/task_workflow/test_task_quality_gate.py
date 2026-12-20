"""Tests for the task correctness gate and the `neqsim report` command.

Covers the two guarantees that make the quality gate meaningful:
  * a Standard/Comprehensive task without independent validation fails under
    ``--enterprise-gate`` but only warns in advisory mode;
  * the canonical report generator can be pointed at any task folder, so a fix
    in devtools reaches tasks that vendored an older generator.
"""

import json
import os
import subprocess
import sys

import pytest

DEVTOOLS = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
VALIDATOR = os.path.join(DEVTOOLS, "validate_task_results.py")
CLI = os.path.join(DEVTOOLS, "neqsim_cli.py")


def _write_task(root, results):
    """Create a minimal task folder and return its path."""
    task = root / "2026-01-01_gate_test"
    (task / "step1_scope_and_research").mkdir(parents=True)
    (task / "step3_report").mkdir(parents=True)
    (task / "step3_report" / "Report.docx").write_bytes(b"stub")
    (task / "results.json").write_text(json.dumps(results), encoding="utf-8")
    return task


def _run_validator(task, *extra):
    return subprocess.run(
        [sys.executable, VALIDATOR, str(task)] + list(extra),
        capture_output=True,
        text=True,
    )


BASE_RESULTS = {
    "key_results": {"outlet_temperature_C": 25.0},
    "validation": {"mass_balance_error_pct": 0.01},
    "approach": "SRK EOS flash at fixed T and P.",
    "conclusions": "Outlet temperature is within spec.",
    "uncertainty": {"method": "Monte Carlo", "p50": 1.0},
}


def test_enterprise_gate_fails_unvalidated_standard_task(tmp_path):
    task = _write_task(tmp_path, BASE_RESULTS)

    advisory = _run_validator(task)
    assert advisory.returncode == 0
    assert "engineering validation" in advisory.stdout

    strict = _run_validator(task, "--enterprise-gate")
    assert strict.returncode == 1
    assert "ERROR   engineering validation" in strict.stdout
    assert "enterprise-gate" in strict.stdout


def test_enterprise_gate_accepts_benchmarked_task(tmp_path):
    results = dict(BASE_RESULTS)
    results["benchmark_validation"] = [
        {"case": "NIST methane density", "status": "PASS", "deviation_pct": 0.3}
    ]
    task = _write_task(tmp_path, results)

    strict = _run_validator(task, "--enterprise-gate")
    assert strict.returncode == 0
    assert "engineering validation" not in strict.stdout


def _waive(task, *gates):
    """Write a study_config.yaml that skips the named quality gates."""
    lines = ["study:", '  title: "Waiver test"', "quality_gates:"]
    lines.extend(f"  {gate}: skip" for gate in gates)
    (task / "study_config.yaml").write_text("\n".join(lines) + "\n", encoding="utf-8")


def test_explicit_waiver_satisfies_enterprise_gate(tmp_path):
    """A study with no model to benchmark may waive the gate in study_config.

    The report generator honours ``quality_gates.benchmark_validation: skip``,
    so the validator must agree with it rather than warn about the same task.
    """
    task = _write_task(tmp_path, BASE_RESULTS)
    _waive(task, "benchmark_validation")

    strict = _run_validator(task, "--enterprise-gate")
    assert strict.returncode == 0
    assert "ERROR   engineering validation" not in strict.stdout
    assert "WAIVED  benchmark_validation" in strict.stdout


def test_waiver_is_reported_not_silent(tmp_path):
    """A waived gate is printed, so a reviewer sees the check was turned off."""
    task = _write_task(tmp_path, BASE_RESULTS)
    _waive(task, "benchmark_validation", "uncertainty_analysis", "risk_register")

    out = _run_validator(task).stdout
    assert "WAIVED  uncertainty_analysis" in out
    assert "WAIVED  risk_register" in out
    assert "uncertainty: recommended key is missing" not in out
    assert "risk_evaluation: recommended key is missing" not in out


def test_auto_gate_is_not_treated_as_a_waiver(tmp_path):
    """Only an explicit `skip` waives a gate; `auto` leaves it in force."""
    task = _write_task(tmp_path, BASE_RESULTS)
    (task / "study_config.yaml").write_text(
        "quality_gates:\n  benchmark_validation: auto\n", encoding="utf-8"
    )

    strict = _run_validator(task, "--enterprise-gate")
    assert strict.returncode == 1
    assert "ERROR   engineering validation" in strict.stdout


def test_waiver_does_not_mask_structural_errors(tmp_path):
    """Waiving a gate must not suppress a malformed benchmark block."""
    results = dict(BASE_RESULTS)
    results["benchmark_validation"] = [{"case": "bad status", "status": "ok"}]
    task = _write_task(tmp_path, results)
    _waive(task, "benchmark_validation")

    out = _run_validator(task, "--enterprise-gate")
    assert out.returncode == 1
    assert "unexpected 'ok'" in out.stdout


def test_waiver_without_recorded_approval_is_flagged(tmp_path):
    """Weakening a gate needs a reviewable approval in results.json (plugin#73)."""
    task = _write_task(tmp_path, BASE_RESULTS)
    _waive(task, "benchmark_validation", "consistency_checker")
    with open(task / "study_config.yaml", "a", encoding="utf-8") as handle:
        handle.write("  minimum_figures: 0\n")

    out = _run_validator(task).stdout
    assert "weakened in study_config.yaml without a recorded approval" in out
    assert "benchmark_validation, consistency_checker, minimum_figures" in out

    results = dict(BASE_RESULTS)
    results["gate_waivers"] = [
        {"gate": g, "reason": "No model to benchmark.", "approved_by": "user"}
        for g in ("benchmark_validation", "consistency_checker", "minimum_figures")
    ]
    (task / "results.json").write_text(json.dumps(results), encoding="utf-8")
    assert "without a recorded approval" not in _run_validator(task).stdout


def test_script_backed_config_conflicting_with_notebook_gate_is_flagged(tmp_path):
    task = _write_task(tmp_path, BASE_RESULTS)
    config = (
        "analysis:\n  engine: script\n  scripts: []\n"
        "notebooks:\n  required: false\n  plan: []\n"
        "quality_gates:\n  notebook_execution: required\n"
    )
    (task / "study_config.yaml").write_text(config, encoding="utf-8")
    assert "quality_gates.notebook_execution is required" in _run_validator(task).stdout

    declared = config.replace(
        "  scripts: []\n",
        "  scripts:\n    - file: 01_pull.py\n      purpose: Read OTS.\n",
    )
    (task / "study_config.yaml").write_text(declared, encoding="utf-8")
    assert "notebook_execution is required" not in _run_validator(task).stdout


def test_rewritten_original_prompt_is_flagged(tmp_path):
    """user_input.md is append-only; editing or deleting the seeded prompt warns."""
    sys.path.insert(0, DEVTOOLS)
    import validate_task_results as vtr

    task = _write_task(tmp_path, BASE_RESULTS)
    log = task / "user_input.md"
    seeded = "# Log\n\n```text\n<!-- ORIGINAL_USER_PROMPT -->\nFind step tests\n```\n"
    log.write_text(seeded, encoding="utf-8")
    assert vtr.record_prompt_fingerprint(task)
    assert vtr.check_user_input_log(task) == []

    log.write_text(seeded + "\n## 6. Corrections\n\nfacility is X\n", encoding="utf-8")
    assert vtr.check_user_input_log(task) == []

    log.write_text(seeded.replace("Find step tests", "Find step tests, read-only"))
    assert "removed or edited" in _run_validator(task).stdout
    log.unlink()
    assert "audit log is missing" in vtr.check_user_input_log(task)[0]


def test_record_prompt_locks_a_hand_filled_prompt_once(tmp_path):
    task = _write_task(tmp_path, BASE_RESULTS)
    log = task / "user_input.md"
    log.write_text("```text\n<!-- ORIGINAL_USER_PROMPT -->\nPasted later\n```\n")

    first = _run_validator(task, "--record-prompt", str(task))
    assert first.returncode == 0 and (task / ".user_input_fingerprint.json").exists()
    again = _run_validator(task, "--record-prompt", str(task))
    assert again.returncode == 1 and "not replaced" in again.stderr


def test_enterprise_gate_skips_quick_tasks(tmp_path):
    results = {k: v for k, v in BASE_RESULTS.items() if k != "uncertainty"}
    task = tmp_path / "2026-01-01_quick"
    task.mkdir()
    (task / "results.json").write_text(json.dumps(results), encoding="utf-8")

    strict = _run_validator(task, "--enterprise-gate")
    assert strict.returncode == 0
    assert "engineering validation" not in strict.stdout


def test_report_command_rejects_non_task_folder(tmp_path):
    proc = subprocess.run(
        [sys.executable, CLI, "report", str(tmp_path)],
        capture_output=True,
        text=True,
    )
    assert proc.returncode == 2
    assert "does not look like a task folder" in proc.stdout


@pytest.mark.skipif(
    not os.path.isfile(
        os.path.join(DEVTOOLS, "task_template", "step3_report", "generate_report.py")
    ),
    reason="report generator template not present",
)
def test_report_command_generates_into_external_task_folder(tmp_path):
    pytest.importorskip("docx")
    task = _write_task(tmp_path, BASE_RESULTS)
    os.remove(str(task / "step3_report" / "Report.docx"))

    proc = subprocess.run(
        [sys.executable, CLI, "report", str(task), "--no-template"],
        capture_output=True,
        text=True,
    )
    assert proc.returncode == 0, proc.stdout + proc.stderr
    # File names follow the report title, which here comes from the folder name.
    assert (task / "step3_report" / "Gate_test.docx").is_file()
    assert (task / "step3_report" / "Gate_test.html").is_file()
