"""
validate_task_results.py - Lightweight Python validator for task_solve/**/results.json.

Mirrors the schema rules from neqsim.util.agentic.TaskResultValidator (Java) so it
can run in CI without building the JAR or invoking the JVM.

For stricter validation use the Java TaskResultValidator at runtime (called from
notebooks via JPype). This script is the CI gate that catches the most common
schema violations on PRs that add or modify task folders.

Usage:
    python devtools/validate_task_results.py task_solve/2026-04-21_my_task
    python devtools/validate_task_results.py task_solve/2026-04-21_my_task task_solve/2026-04-22_other
    python devtools/validate_task_results.py --all
    python devtools/validate_task_results.py --changed  # via env vars CHANGED_FILES
    python devtools/validate_task_results.py --all --enterprise-gate  # strict

With ``--enterprise-gate`` a Standard/Comprehensive task that carries neither a
benchmark comparison nor a model-vs-plant comparison fails instead of warning.
That is the only check here that looks at whether the answer was verified rather
than whether the file is well formed.

Exit codes:
    0 — all results.json files valid (warnings allowed)
    1 — at least one results.json has schema errors
    2 — usage / I/O error
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

REQUIRED_KEYS = ["key_results", "validation", "approach", "conclusions"]
RECOMMENDED_KEYS = [
    "figure_captions",
    "figure_discussion",
    "equations",
    "tables",
    "references",
    "uncertainty",
    "risk_evaluation",
    "standards_applied",
    "benchmark_validation",
]

#: Phrases that mean the task tuned a fluid model to measured PVT data.
PVT_TUNING_HINTS = (
    "tuned to pvt",
    "tuned to the pvt",
    "tune to pvt",
    "fluid symphony",
    "pvt tuning",
    "eos tuning",
    "tuned the eos",
    "split factor",
    "regression against measured pvt",
    "kij tuning",
)

#: Words that mean the task assesses overpressure, relief or a pressure-limiting barrier. Word-bounded
#: matching; a task counts as an overpressure study when at least OVERPRESSURE_MIN_HINTS distinct hints appear.
OVERPRESSURE_HINTS = (
    r"overpressure",
    r"overtrykk",
    r"\bpsv\b",
    r"\bpzv\b",
    r"relief",
    r"avlast",
    r"hipps",
    r"pahh",
    r"choke[- ]collapse",
    r"choke[- ]kollaps",
    r"inadvertent valve opening",
    r"\bivo\b",
    r"blocked outlet",
    r"blokkert utl",
)
OVERPRESSURE_MIN_HINTS = 4


def _validate_pvt_tuning_quality(block) -> tuple[list[str], list[str]]:
    """Validate the pvt_tuning_quality block (the fluid-tuning reporting standard).

    Required content: a before/after error for every experiment type used, the tuned parameters with their
    bounds and an at-bound flag, and the samples or data left out of the tuning with the reason.
    Returns (errors, warnings).
    """
    errors: list[str] = []
    warnings: list[str] = []
    if not isinstance(block, dict):
        return ["pvt_tuning_quality: must be a JSON object"], warnings
    exps = block.get("experiments")
    if not isinstance(exps, list) or not exps:
        warnings.append(
            "pvt_tuning_quality.experiments: add one row per sample and experiment type with before/after error"
        )
    else:
        for i, e in enumerate(exps):
            if not isinstance(e, dict):
                errors.append(f"pvt_tuning_quality.experiments[{i}]: must be an object")
                continue
            for need in ("sample", "type", "metric", "before", "after"):
                if need not in e:
                    warnings.append(
                        f"pvt_tuning_quality.experiments[{i}].{need}: missing field"
                    )
    params = block.get("parameters")
    if not isinstance(params, list) or not params:
        warnings.append(
            "pvt_tuning_quality.parameters: list the tuned parameters with initial, tuned, lower, upper and at_bound"
        )
    else:
        for i, p in enumerate(params):
            if not isinstance(p, dict):
                errors.append(f"pvt_tuning_quality.parameters[{i}]: must be an object")
                continue
            for need in ("name", "tuned", "lower", "upper", "at_bound"):
                if need not in p:
                    warnings.append(
                        f"pvt_tuning_quality.parameters[{i}].{need}: missing field"
                    )
    if "exclusions" not in block:
        warnings.append(
            "pvt_tuning_quality.exclusions: list excluded samples/data with reasons (use [] when none)"
        )
    if not block.get("figures"):
        warnings.append(
            "pvt_tuning_quality.figures: add the parity/curve figure files of the tuning"
        )
    return errors, warnings


def _mentions_overpressure_study(results: dict) -> bool:
    """True when the task text is about overpressure/relief (at least OVERPRESSURE_MIN_HINTS distinct hints).

    Args:
        results: parsed results.json

    Returns:
        True for a substantial overpressure, relief or pressure-limiting-barrier study
    """
    parts = [
        str(results.get(k, "")) for k in ("task_statement", "approach", "conclusions")
    ]
    kr = results.get("key_results")
    if isinstance(kr, dict):
        parts.extend(str(k) for k in kr)
    text = " ".join(parts).lower()
    hits = sum(1 for pat in OVERPRESSURE_HINTS if re.search(pat, text))
    return hits >= OVERPRESSURE_MIN_HINTS


def _first_present(block: dict, names: tuple[str, ...]):
    """Return the first non-empty value among the alias keys, else None."""
    for name in names:
        val = block.get(name)
        if val:
            return val
    return None


def _validate_existing_wells_comparison(block) -> tuple[list[str], list[str]]:
    """Validate the existing_wells_comparison block of an overpressure study.

    The block records the comparison of a new well/source with the existing or previous wells and inputs to the
    receiving separator/header, and the blocked-outlet check as a function of current inflow. Structural problems are
    errors; missing parts are warnings. ``{"not_applicable": "<reason>"}`` is accepted for systems without existing inputs.

    Args:
        block: the parsed ``existing_wells_comparison`` value

    Returns:
        (errors, warnings)
    """
    errors: list[str] = []
    warnings: list[str] = []
    if not isinstance(block, dict):
        return ["existing_wells_comparison: must be a JSON object"], warnings
    if "not_applicable" in block:
        if not str(block.get("not_applicable") or "").strip():
            warnings.append(
                "existing_wells_comparison.not_applicable: give the reason (e.g. no existing producers on the receiving system)"
            )
        return errors, warnings
    if not _first_present(block, ("existing_inputs", "wells")):
        warnings.append(
            "existing_wells_comparison.existing_inputs: list the existing/previous wells or inputs to the receiving separator/header "
            "(riser/inlet pressure, SIWHP, rates, choke dP)"
        )
    if not _first_present(block, ("relief_basis", "doc_basis")):
        warnings.append(
            "existing_wells_comparison.relief_basis: state what the PSV/relief basis was sized for (or that it is not documented)"
        )
    if not _first_present(block, ("ratios",)):
        warnings.append(
            "existing_wells_comparison.ratios: give the ratio new versus historical source pressure (and rate/choke dP)"
        )
    if not _first_present(block, ("relief_effect", "model_cases")):
        warnings.append(
            "existing_wells_comparison.relief_effect: give the effect on the failed-open / choke-collapse relief load at the historical pressures"
        )
    blocked = block.get("blocked_outlet")
    if not isinstance(blocked, dict):
        warnings.append(
            "existing_wells_comparison.blocked_outlet: add the blocked-outlet check as a function of current inflow (object with governs, statement, inflow_cases)"
        )
    else:
        if "governs" not in blocked:
            warnings.append(
                "existing_wells_comparison.blocked_outlet.governs: state explicitly whether blocked outlet governs the PSV case"
            )
        if not str(blocked.get("statement") or "").strip():
            warnings.append(
                "existing_wells_comparison.blocked_outlet.statement: add the verdict with the caveats (lower production today, stationary estimate)"
            )
        if not blocked.get("inflow_cases"):
            warnings.append(
                "existing_wells_comparison.blocked_outlet.inflow_cases: give margins for current (not design) inflow, forecast and design inflow"
            )
    return errors, warnings


def _rows_of(block, key: str) -> list:
    """Return the list of rows of a block that is either a list or an object holding the list under ``key``."""
    if isinstance(block, list):
        return block
    if isinstance(block, dict):
        rows = block.get(key)
        if isinstance(rows, list):
            return rows
    return []


def _validate_scenario_cv_blocks(results: dict) -> tuple[list[str], list[str]]:
    """Validate scenario_register, valve_cv_inputs and cv_sensitivity of an overpressure / failed-open study.

    A reviewer must see which scenario each relief rate belongs to (study status, valve states, limiting mechanism,
    governing or not), which installed valve Cv the rates rest on (value, source, quality) and how the rates depend on
    Cv for failed-open and for blocked outlet. Structural problems are errors; missing parts are warnings.
    ``{"not_applicable": "<reason>"}`` is accepted for each block.

    Args:
        results: parsed results.json

    Returns:
        (errors, warnings)
    """
    errors: list[str] = []
    warnings: list[str] = []
    specs = (
        (
            "scenario_register",
            "scenarios",
            (
                ("study_status", "status"),
                ("valves", "valve_states"),
                ("limit", "limiting_mechanism"),
                ("governing", "governs"),
            ),
            "one row per scenario with study status (calculated / simple estimate / qualitative), valve states, limiting mechanism, relief result and governing yes/no",
        ),
        (
            "valve_cv_inputs",
            "inputs",
            (
                ("element", "valve", "tag"),
                ("value",),
                ("source",),
                ("grade", "quality"),
            ),
            "every flow-limiting valve and PSV with installed Cv or capacity, source (document, revision, page or ASSUMED) and quality grade",
        ),
        (
            "cv_sensitivity",
            None,
            (),
            "relief rate, time to set pressure and peak pressure against installed Cv for failed-open and for blocked outlet",
        ),
    )
    for key, rows_key, fields, hint in specs:
        block = results.get(key)
        if block is None:
            warnings.append(
                f"{key}: the task is an overpressure / failed-open study but has no {key} block ({hint}; "
                "see neqsim-hp-lp-interface-overpressure section 2c)"
            )
            continue
        if not isinstance(block, (dict, list)):
            errors.append(f"{key}: must be a JSON object")
            continue
        if isinstance(block, dict) and "not_applicable" in block:
            if not str(block.get("not_applicable") or "").strip():
                warnings.append(f"{key}.not_applicable: give the reason")
            continue
        if key == "cv_sensitivity":
            if not isinstance(block, dict):
                errors.append("cv_sensitivity: must be a JSON object")
                continue
            if not _first_present(block, ("ivo_cc", "failed_open", "ivocc")):
                warnings.append(
                    "cv_sensitivity.ivo_cc: add the failed-open (IVO/choke collapse) sensitivity against choke Cv, PV Cv and source pressure"
                )
            if not _first_present(block, ("blocked_outlet", "blocked")):
                warnings.append(
                    "cv_sensitivity.blocked_outlet: add the blocked-outlet sensitivity (source cap against choke Cv at the actual dP)"
                )
            if not _first_present(block, ("findings", "statement")):
                warnings.append(
                    "cv_sensitivity.findings: state what the relief rate depends on and what it does not"
                )
            continue
        rows = _rows_of(block, rows_key)
        if not rows:
            warnings.append(f"{key}.{rows_key}: list the rows ({hint})")
            continue
        for names in fields:
            if not any(
                isinstance(r, dict) and any(r.get(n) for n in names) for r in rows
            ):
                warnings.append(f"{key}.{rows_key}: no row gives {'/'.join(names)}")
            else:
                missing = [
                    i
                    for i, r in enumerate(rows)
                    if isinstance(r, dict) and not any(r.get(n) for n in names)
                ]
                if len(missing) > len(rows) // 2:
                    warnings.append(
                        f"{key}.{rows_key}: most rows lack {'/'.join(names)} (rows {missing[:5]}...)"
                    )
    return errors, warnings


def _mentions_pvt_tuning(results: dict) -> bool:
    text = " ".join(
        str(results.get(k, ""))
        for k in ("approach", "conclusions", "objective", "task_statement")
    ).lower()
    return any(h in text for h in PVT_TUNING_HINTS)


def _validate_benchmark(bench) -> list[str]:
    """Validate the benchmark_validation block. Returns a list of error strings.

    Accepts a list of benchmark entries, or a dict that either is a single
    benchmark entry or wraps the entries under a ``benchmarks``/``cases`` key.
    Per-entry field checks are emitted as warnings by returning nothing here;
    only structural (type) problems are treated as errors so a screening task
    with a lightweight benchmark is not blocked.
    """
    errors: list[str] = []
    if isinstance(bench, list):
        entries = bench
    elif isinstance(bench, dict):
        if isinstance(bench.get("benchmarks"), list):
            entries = bench["benchmarks"]
        elif isinstance(bench.get("cases"), list):
            entries = bench["cases"]
        else:
            entries = [bench]
    else:
        errors.append("benchmark_validation: must be a JSON object or array")
        return errors
    for i, item in enumerate(entries):
        if not isinstance(item, dict):
            errors.append(f"benchmark_validation[{i}]: entry must be an object")
            continue
        status = item.get("status")
        if isinstance(status, str) and status.upper() not in (
            "PASS",
            "FAIL",
            "WARN",
            "INFO",
        ):
            errors.append(
                f"benchmark_validation[{i}].status: unexpected '{status}' — expected PASS, FAIL, WARN, or INFO"
            )
    return errors


def validate(results: dict) -> tuple[list[str], list[str]]:
    """Return (errors, warnings) for a parsed results.json dict."""
    errors: list[str] = []
    warnings: list[str] = []

    if not isinstance(results, dict):
        errors.append("root: results.json must be a JSON object")
        return errors, warnings

    for k in REQUIRED_KEYS:
        if k not in results:
            errors.append(f"{k}: required key is missing")
    for k in RECOMMENDED_KEYS:
        if k not in results:
            warnings.append(f"{k}: recommended key is missing")

    # key_results
    kr = results.get("key_results")
    if kr is not None:
        if not isinstance(kr, dict):
            errors.append("key_results: must be a JSON object")
        elif not kr:
            warnings.append("key_results: empty — add numerical outputs")
        else:
            for k, v in kr.items():
                if isinstance(v, dict) and isinstance(
                    v.get("value"), (int, float, str, bool)
                ):
                    continue  # headline-marked entry: {"value": ..., "headline": true}
                if not isinstance(v, (int, float, str, bool)):
                    warnings.append(
                        f"key_results.{k}: value should be a primitive (number or string)"
                    )

    # validation
    val = results.get("validation")
    if val is not None and not isinstance(val, dict):
        errors.append("validation: must be a JSON object")

    # approach
    ap = results.get("approach")
    if ap is not None:
        if not isinstance(ap, str):
            errors.append("approach: must be a string")
        elif not ap.strip():
            warnings.append("approach: is empty")

    # conclusions
    co = results.get("conclusions")
    if co is not None:
        if not isinstance(co, str):
            errors.append("conclusions: must be a string")
        elif not co.strip():
            warnings.append("conclusions: is empty")

    # uncertainty section (Standard/Comprehensive scope)
    unc = results.get("uncertainty")
    if unc is not None:
        if not isinstance(unc, dict):
            errors.append("uncertainty: must be a JSON object")
        else:
            status = str(unc.get("status") or "").strip().lower()
            if status == "not_quantified":
                rationale = unc.get("rationale")
                if not isinstance(rationale, str) or not rationale.strip():
                    errors.append(
                        "uncertainty.rationale: required when status is not_quantified"
                    )
            else:
                for need in ("p10", "p50", "p90"):
                    if need not in unc:
                        warnings.append(f"uncertainty.{need}: missing percentile")
                # Percentiles must be numeric and ordered p10 <= p50 <= p90.
                pcts = {}
                for need in ("p10", "p50", "p90"):
                    val = unc.get(need)
                    if val is not None:
                        if isinstance(val, bool) or not isinstance(val, (int, float)):
                            errors.append(f"uncertainty.{need}: must be a number")
                        else:
                            pcts[need] = float(val)
                if "p10" in pcts and "p50" in pcts and pcts["p10"] > pcts["p50"]:
                    errors.append(
                        f"uncertainty.p10: p10 ({pcts['p10']}) must be <= p50 ({pcts['p50']})"
                    )
                if "p50" in pcts and "p90" in pcts and pcts["p50"] > pcts["p90"]:
                    errors.append(
                        f"uncertainty.p50: p50 ({pcts['p50']}) must be <= p90 ({pcts['p90']})"
                    )

    # risk_evaluation
    risk = results.get("risk_evaluation")
    if risk is not None and not isinstance(risk, dict):
        errors.append("risk_evaluation: must be a JSON object")

    # benchmark_validation (independent-reference comparison)
    bench = results.get("benchmark_validation")
    if bench is not None:
        errors.extend(_validate_benchmark(bench))

    # pvt_tuning_quality (mandatory reporting block when a fluid is tuned to PVT data)
    ptq = results.get("pvt_tuning_quality")
    if ptq is not None:
        e, w = _validate_pvt_tuning_quality(ptq)
        errors.extend(e)
        warnings.extend(w)
    elif _mentions_pvt_tuning(results):
        warnings.append(
            "pvt_tuning_quality: the task tunes a fluid to PVT data but reports no pvt_tuning_quality block "
            "(before/after error per experiment, tuned parameters with bounds, exclusions, figures)"
        )

    # existing_wells_comparison (mandatory reporting block for overpressure studies of a new source on an existing system)
    ewc = results.get("existing_wells_comparison")
    if ewc is not None:
        e, w = _validate_existing_wells_comparison(ewc)
        errors.extend(e)
        warnings.extend(w)
    elif _mentions_overpressure_study(results):
        warnings.append(
            "existing_wells_comparison: the task assesses overpressure/relief but has no existing_wells_comparison block "
            "(compare the new source with existing/previous wells and inputs to the receiving separator/header, and check "
            "blocked outlet against current inflow; see neqsim-hp-lp-interface-overpressure section 2b)"
        )

    # scenario_register, valve_cv_inputs, cv_sensitivity (mandatory reporting blocks for overpressure / failed-open studies)
    if _mentions_overpressure_study(results) or any(
        k in results for k in ("scenario_register", "valve_cv_inputs", "cv_sensitivity")
    ):
        e, w = _validate_scenario_cv_blocks(results)
        errors.extend(e)
        warnings.extend(w)

    # figure_discussion entries
    fd = results.get("figure_discussion")
    if fd is not None:
        if not isinstance(fd, list):
            errors.append("figure_discussion: must be a JSON array")
        else:
            for i, item in enumerate(fd):
                if not isinstance(item, dict):
                    errors.append(f"figure_discussion[{i}]: must be an object")
                    continue
                for need in (
                    "figure",
                    "observation",
                    "mechanism",
                    "implication",
                    "recommendation",
                ):
                    if need not in item:
                        warnings.append(f"figure_discussion[{i}].{need}: missing field")

    warnings.extend(_check_analytical_depth(results))
    warnings.extend(_check_table_layout(results))

    return errors, warnings


# The depth moves of Principle 0 in the neqsim-professional-reporting skill.
# Without them a report can pass every hygiene gate and still only restate its
# source document, so the absence is reported rather than silently accepted.
DEPTH_KEYS = (
    "contributor_ranking",
    "source_recommendation_assessment",
    "ruled_out",
    "robustness",
    "conservatism",
    "discriminating_test",
    "evidence_against",
)
DEPTH_MIN_MOVES = 2

_MULTI_NUMBER_CELL = re.compile(r"^\s*[-+]?\d+(\.\d+)?\s*(/|;|\|)\s*[-+]?\d")
MAX_TABLE_COLUMNS = 9


def _check_table_layout(results: dict) -> list[str]:
    """Warn about tables that are hard to read: several numbers in one cell, or too many columns.

    A cell such as ``"12.3 / 4.5"`` hides two quantities in one place; give each quantity its own
    column or row, with the unit in the header. Tables wider than MAX_TABLE_COLUMNS should be split by topic.

    Args:
        results: parsed results.json

    Returns:
        list of warning strings
    """
    out: list[str] = []
    tables = results.get("tables")
    if not isinstance(tables, list):
        return out
    for i, tbl in enumerate(tables):
        if not isinstance(tbl, dict):
            continue
        title = str(tbl.get("title", i))[:50]
        headers = tbl.get("headers") or []
        if len(headers) > MAX_TABLE_COLUMNS:
            out.append(
                f"tables[{i}] '{title}': {len(headers)} columns; split into tables of at most {MAX_TABLE_COLUMNS}"
            )
        bad = 0
        for row in tbl.get("rows") or []:
            for cell in row if isinstance(row, list) else []:
                if isinstance(cell, str) and _MULTI_NUMBER_CELL.match(cell):
                    bad += 1
        if bad:
            out.append(
                f"tables[{i}] '{title}': {bad} cell(s) hold several numbers (e.g. '12.3 / 4.5'); use one value per cell"
            )
    return out


def _check_analytical_depth(results: dict) -> list[str]:
    """Warn when a substantial study reports no analytical-depth moves."""
    present = [key for key in DEPTH_KEYS if results.get(key)]
    # A study with figure discussion, uncertainty or a risk register is past the
    # quick-answer scale, so depth is expected of it.
    substantial = any(
        results.get(key)
        for key in ("figure_discussion", "uncertainty", "risk_evaluation")
    )
    if not substantial or len(present) >= DEPTH_MIN_MOVES:
        return []
    missing = ", ".join(key for key in DEPTH_KEYS if key not in present)
    return [
        f"analytical depth: only {len(present)}/{len(DEPTH_KEYS)} depth moves reported "
        f"(add at least {DEPTH_MIN_MOVES}). Missing: {missing}"
    ]


def check_capability_assessment(task_folder: Path) -> list[str]:
    """Return warning list if capability_assessment.md is missing or empty.

    Mandatory for Standard/Comprehensive tasks; the validator emits a warning
    rather than an error so Quick tasks are not blocked.
    """
    warnings: list[str] = []
    cap = task_folder / "step1_scope_and_research" / "capability_assessment.md"
    if not cap.exists():
        warnings.append(
            f"{task_folder.name}: capability_assessment.md is missing — run @capability-scout (mandatory for Standard/Comprehensive)"
        )
        return warnings
    try:
        text = cap.read_text(encoding="utf-8")
    except OSError:
        warnings.append(f"{task_folder.name}: capability_assessment.md is unreadable")
        return warnings
    # Strip the template scaffolding to detect actual content
    stripped = "\n".join(
        line for line in text.splitlines() if not line.lstrip().startswith("<!--")
    )
    # Heuristic: must have at least one non-empty table row beyond the header
    if "| 1 |" in stripped and stripped.count("| 1 |") == 1 and "|  |" in stripped:
        # Looks like the unfilled template — only template placeholders
        if all(s in stripped for s in ["| 1 |  |", "| 2 |  |"]):
            warnings.append(
                f"{task_folder.name}: capability_assessment.md is the unfilled template — populate sections 2 and 3"
            )

    # Agent / workflow discovery must be recorded (run devtools/agent_search.py).
    # Accept either a filled §4b agent table row or a persisted agent_plan.json.
    if "Agents to Delegate To" in stripped:
        agent_plan = cap.parent / "agent_plan.json"
        empty_agent_table = "| 1 |  |  |  |  |" in stripped
        if empty_agent_table and not agent_plan.exists():
            warnings.append(
                f"{task_folder.name}: capability_assessment.md §4b/§4c agent + workflow "
                f'plan is empty — run `python devtools/agent_search.py "<task>" '
                f"--json --out step1_scope_and_research/agent_plan.json` and record "
                f"the selected agents/workflow"
            )
    return warnings


AGENT_INVOCATION_KINDS = ("subagent", "pattern", "skill-only")

# High-precision cues (task text -> governed evidence agent). Kept narrow on purpose:
# a false warning costs more trust than a missed one. See neqsim-task-workflow s5.
# Cues for plugin-supplied data agents are not listed here: an installed agent publishes
# its own in an ``evidence-source-cues`` fenced block (see ``load_evidence_source_cues``).
EVIDENCE_SOURCE_CUES: tuple = ()
EVIDENCE_STATUS = ("used", "not_applicable", "no_access", "not_registered")
EVIDENCE_AGENT_ALIASES: dict = {}
_EVIDENCE_CUE_BLOCK = re.compile(r"```evidence-source-cues[ \t]*\n(.*?)```", re.DOTALL)


def parse_evidence_cue_block(text: str) -> tuple[list[tuple[str, str]], dict]:
    """Parse ``agent :: regex`` and ``alias A = B`` lines from evidence-source-cues blocks."""
    cues: list[tuple[str, str]] = []
    aliases: dict = {}
    for block in _EVIDENCE_CUE_BLOCK.findall(text):
        for line in block.splitlines():
            line = line.strip()
            if line.startswith("alias ") and " = " in line:
                name, target = line[6:].split(" = ", 1)
                aliases[name.strip()] = target.strip()
            elif " :: " in line:
                agent, cue = line.split(" :: ", 1)
                try:
                    re.compile(cue.strip())
                except re.error:
                    continue
                cues.append((agent.strip(), cue.strip()))
    return cues, aliases


def load_evidence_source_cues() -> tuple[list[tuple[str, str]], dict]:
    """Collect cues published by agents found in a checkout, ``<user-home>/.neqsim/agents`` or a plugin.

    Best-effort: without an agent catalog the check simply has no cues to apply.
    """
    cues: list[tuple[str, str]] = list(EVIDENCE_SOURCE_CUES)
    aliases: dict = dict(EVIDENCE_AGENT_ALIASES)
    try:
        import agent_search

        roots = agent_search._discover_roots(Path(__file__).resolve().parents[1], None)
    except Exception:  # noqa: BLE001 - discovery must never break validation
        return cues, aliases
    for agents_dir, _label, pattern, _fallback in roots:
        try:
            files = sorted(agents_dir.glob(pattern))
        except OSError:
            continue
        for f in files:
            try:
                text = f.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            if "```evidence-source-cues" not in text:
                continue
            found, found_aliases = parse_evidence_cue_block(text)
            cues.extend(c for c in found if c not in cues)
            aliases.update(found_aliases)
    return cues, aliases


def check_evidence_sources(task_folder: Path, results: dict) -> list[str]:
    """Warn when the task text cues a governed evidence agent that the plan does not account for.

    The 2026-10 audit of 156 tasks found Thelma applicable in 22 tasks and used in 2,
    Synergi 33/3, alarm events 17/1, PEPO 73/0, Emisoft 94/0, GeoX 83/0. Data-source
    agents describe a system rather than a discipline, so similarity ranking never
    surfaces them; this check reads the task text directly. An agent counts as
    accounted for when it appears in ``agents_used`` or in
    ``evidence_sources`` with any status (``not_applicable`` / ``no_access`` with a
    reason is a valid answer). Warning only.
    """
    warnings: list[str] = []
    if not _is_standard_or_comprehensive(results, task_folder):
        return warnings
    text = ""
    for rel in (
        "user_input.md",
        os.path.join("step1_scope_and_research", "task_spec.md"),
    ):
        f = task_folder / rel
        if f.exists():
            try:
                text += f.read_text(encoding="utf-8", errors="ignore").lower()
            except OSError:
                # Evidence discovery is best-effort; inspect the remaining task files.
                continue
    if not text:
        return warnings
    plan = results.get("agent_workflow_plan") or {}
    accounted = set()
    for entry in (plan.get("agents_used") or []) + (plan.get("evidence_sources") or []):
        if isinstance(entry, dict):
            accounted.add(
                str(entry.get("name") or entry.get("agent") or "").split(" ")[0]
            )
        elif isinstance(entry, str):
            accounted.add(entry.split(" ")[0])
    cues, aliases = load_evidence_source_cues()
    accounted |= {aliases[a] for a in list(accounted) if a in aliases}
    bad_status = [
        str(e.get("agent"))
        for e in (plan.get("evidence_sources") or [])
        if isinstance(e, dict) and e.get("status") not in EVIDENCE_STATUS
    ]
    if bad_status:
        warnings.append(
            f"{task_folder.name}: evidence_sources entries with an unknown status "
            f"(use {' | '.join(EVIDENCE_STATUS)}): {', '.join(bad_status)}"
        )
    missing = []
    for agent, cue in cues:
        if re.search(cue, text) and agent not in accounted and agent not in missing:
            missing.append(agent)
    if missing:
        warnings.append(
            f"{task_folder.name}: task text cues governed evidence agents that the plan does not "
            f"account for - invoke them or record not_applicable/no_access with a reason in "
            f"agent_workflow_plan.evidence_sources: {', '.join(missing)}"
        )
    return warnings


def check_agent_workflow_plan(task_folder: Path, results: dict) -> list[str]:
    """Return warnings when a Standard/Comprehensive task did not record how agents were used.

    A 2026-10 audit of 269 solved tasks found an ``agent_workflow_plan`` in only
    57, and most of those listed specialist agents as "(pattern)" - the
    orchestrator re-did their work by hand instead of invoking them. Each
    ``agents_used`` entry therefore needs an ``invocation`` value
    (``subagent`` = invoked through the agent runtime, ``pattern`` = its
    workflow was followed by hand, ``skill-only`` = only its skills were loaded)
    and, for anything but ``subagent``, a ``reason``. Warning, not error, so
    Quick tasks are not blocked.
    """
    warnings: list[str] = []
    if not _is_standard_or_comprehensive(results, task_folder):
        return warnings
    plan = results.get("agent_workflow_plan")
    if not isinstance(plan, dict) or not plan.get("agents_used"):
        warnings.append(
            f"{task_folder.name}: results.json has no agent_workflow_plan.agents_used — "
            f"record the agents invoked (invocation: subagent | pattern | skill-only) "
            f"so the report states how the task was solved"
        )
        return warnings
    pattern_without_reason = []
    missing_invocation = []
    for entry in plan.get("agents_used") or []:
        if not isinstance(entry, dict):
            continue
        name = str(entry.get("name", "?"))
        kind = entry.get("invocation")
        if kind not in AGENT_INVOCATION_KINDS:
            missing_invocation.append(name)
        elif kind != "subagent" and not str(entry.get("reason", "")).strip():
            pattern_without_reason.append(name)
    if missing_invocation:
        warnings.append(
            f"{task_folder.name}: agent_workflow_plan entries without an `invocation` "
            f"(subagent | pattern | skill-only): {', '.join(missing_invocation)}"
        )
    if pattern_without_reason:
        warnings.append(
            f"{task_folder.name}: agents followed as a pattern instead of invoked, with no "
            f"`reason` (e.g. agent not registered, no data access): "
            f"{', '.join(pattern_without_reason)}"
        )
    return warnings


def check_tooling_improvements(task_folder: Path, results: dict) -> list[str]:
    """Return warnings when the task did not record whether it improved the tooling.

    Every task is also a test of NeqSim, the agents and the skills. The record may
    legitimately say "nothing needed changing", but it may not be silent: a blank
    record means the question was never asked. Warning, not error, so Quick tasks
    are not blocked.
    """
    warnings: list[str] = []
    doc = task_folder / "step1_scope_and_research" / "neqsim_improvements.md"

    declared = results.get("improvements")
    has_json = isinstance(declared, list) and len(declared) > 0
    if isinstance(declared, str) and declared.strip():
        has_json = True

    if not doc.exists():
        if not has_json:
            warnings.append(
                f"{task_folder.name}: no tooling-improvement record — add "
                f"step1_scope_and_research/neqsim_improvements.md or an `improvements` "
                f"block in results.json (state 'No tooling gaps identified' if none)"
            )
        return warnings

    try:
        text = doc.read_text(encoding="utf-8")
    except OSError:
        warnings.append(f"{task_folder.name}: neqsim_improvements.md is unreadable")
        return warnings

    body_lines = [
        line
        for line in text.splitlines()
        if not line.lstrip().startswith("<!--")
        # the template tells the author which sentence to write; that instruction
        # line must not itself satisfy the check
        and "if nothing needed changing" not in line.lower()
        and "if no gaps were found" not in line.lower()
    ]
    body = "\n".join(body_lines)
    lowered = body.lower()
    said_none = (
        "no tooling gaps identified" in lowered
        or "no neqsim gaps identified" in lowered
    )
    # The template's own example row must not count as a delivered improvement.
    template_row = "| 1 | neqsim / agent / skill |" in body
    has_delivered = ("| 1 |" in body and not template_row) or has_json

    if not (said_none or has_delivered):
        warnings.append(
            f"{task_folder.name}: neqsim_improvements.md has no delivered rows and does "
            f"not state that no gaps were found — record what the task changed in "
            f"NeqSim / agents / skills, or say explicitly that nothing needed changing"
        )
    if has_delivered and not has_json:
        warnings.append(
            f"{task_folder.name}: tooling improvements are in neqsim_improvements.md but "
            f"not in results.json `improvements` — the report and gate read results.json"
        )
    return warnings


def check_continuous(task_folder: Path) -> list[str]:
    """Return warnings for a living task (``continuous/``); silent for ordinary tasks.

    Checks the plan, a confirmed goal before any solve loop has run, the baseline,
    ledger integrity (every event parses and every status transition is legal) and
    that the last cycle was not left incomplete.
    """
    cont = task_folder / "continuous"
    if not cont.is_dir():
        return []
    name = task_folder.name
    warnings: list[str] = []
    if not (cont / "cycle_plan.yaml").exists():
        warnings.append(
            f"{name}: continuous/cycle_plan.yaml is missing — run `neqsim task-living`"
        )
    baseline = cont / "baseline" / "baseline.json"
    if not baseline.exists():
        warnings.append(f"{name}: continuous/baseline/baseline.json is missing")
    state = {}
    try:
        state = json.loads((cont / "state.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        pass
    goal_text = ""
    try:
        goal_text = (cont / "goal.yaml").read_text(encoding="utf-8")
    except OSError:
        pass
    if state.get("history") and re.search(
        r"^confirmed_by:\s*(null|~)?\s*$", goal_text, re.MULTILINE
    ):
        warnings.append(
            f"{name}: a solve loop ran on an unconfirmed goal.yaml — set confirmed_by"
        )
    ledger = cont / "ledger" / "events.jsonl"
    if ledger.exists():
        try:
            sys.path.insert(0, str(Path(__file__).resolve().parent))
            from neqsim_continuous.ledger import Ledger, LedgerError

            try:
                Ledger(str(ledger)).current()
            except (LedgerError, ValueError) as exc:
                warnings.append(f"{name}: continuous ledger is inconsistent — {exc}")
        except ImportError:
            pass
    cycles = cont / "cycles"
    if cycles.is_dir():
        names = sorted(p.name for p in cycles.iterdir() if p.is_dir())
        if names:
            try:
                last = json.loads(
                    (cycles / names[-1] / "cycle.json").read_text(encoding="utf-8")
                )
                if last.get("status") not in ("complete", "dry_run"):
                    warnings.append(
                        f"{name}: last cycle {names[-1]} is {last.get('status')} — "
                        f"rerun `neqsim task-cycle` to resume it"
                    )
            except (OSError, ValueError):
                warnings.append(
                    f"{name}: last cycle {names[-1]} has no readable cycle.json"
                )
    return warnings


def check_work_record(task_folder: Path) -> list[str]:
    """Return warnings when the method-and-data record is missing or unfilled.

    The report carries the conclusion; ``step3_report/WORK_RECORD.md`` carries
    how it was produced — scripts, source systems, data files, and the folder
    map. A warning (not an error) so Quick tasks are not blocked.
    """
    warnings: list[str] = []
    record = task_folder / "step3_report" / "WORK_RECORD.md"
    if not record.exists():
        warnings.append(
            f"{task_folder.name}: WORK_RECORD.md is missing — run "
            f"`neqsim work-record <task folder>` (method, data, and file map)"
        )
        return warnings
    try:
        text = record.read_text(encoding="utf-8")
    except OSError:
        warnings.append(f"{task_folder.name}: WORK_RECORD.md is unreadable")
        return warnings

    blocks = re.findall(
        r"<!--\s*WORK_RECORD:NARRATIVE id=([A-Za-z0-9_\-]+)\s*-->\n?(.*?)\n?"
        r"<!--\s*/WORK_RECORD:NARRATIVE\s*-->",
        text,
        re.DOTALL,
    )
    unfilled = [
        block_id
        for block_id, body in blocks
        if re.fullmatch(r"\[[^\]]*\]", (body or "").strip() or "[]")
    ]
    if unfilled:
        warnings.append(
            f"{task_folder.name}: WORK_RECORD.md narrative is still template text "
            f"({', '.join(unfilled)}) — write the background, method, and limitations"
        )
    return warnings


def check_document_evidence(task_folder: Path) -> list[str]:
    """Return warnings when reference documents lack extraction evidence."""
    warnings: list[str] = []
    step1 = task_folder / "step1_scope_and_research"
    references = step1 / "references"
    if not references.exists():
        return warnings

    # The reference index is generated from the sources; it is not itself a source.
    # Kept in sync with SKIP_FILES in devtools/generate_sources_md.py.
    generated = {
        "SOURCES.md",
        "README.md",
        "collection_manifest.json",
        "manifest.json",
        "retrieval_manifest.json",
        "document_evidence_manifest.json",
        "related_peprs.json",
        "document_root_index.md",
    }
    source_files = [
        path
        for path in references.rglob("*")
        if path.is_file()
        and path.name not in generated
        and not path.name.startswith(".")
    ]
    if not source_files:
        return warnings

    manifest = step1 / "document_evidence_manifest.json"
    if not manifest.exists():
        warnings.append(
            f"{task_folder.name}: {len(source_files)} reference file(s) exist but "
            "document_evidence_manifest.json is missing — route every file through "
            "technical-document-intelligence-agent before solving"
        )
        return warnings

    try:
        payload = json.loads(manifest.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError) as exc:
        warnings.append(
            f"{task_folder.name}: document_evidence_manifest.json is unreadable: {exc}"
        )
        return warnings

    entries = payload.get("sources") if isinstance(payload, dict) else None
    if not isinstance(entries, list):
        warnings.append(
            f"{task_folder.name}: document_evidence_manifest.json must contain a sources array"
        )
        return warnings

    if len(entries) != len(source_files):
        warnings.append(
            f"{task_folder.name}: document evidence covers {len(entries)} of "
            f"{len(source_files)} reference file(s)"
        )

    incomplete: list[str] = []
    for entry in entries:
        if not isinstance(entry, dict):
            incomplete.append("<invalid entry>")
            continue
        status = str(entry.get("status", "not_started")).lower()
        if status in ("not_started", "pending", "unprocessed", ""):
            incomplete.append(str(entry.get("path", "<unknown>")))
    if incomplete:
        warnings.append(
            f"{task_folder.name}: {len(incomplete)} document source(s) remain unprocessed: "
            + ", ".join(incomplete[:5])
        )
    return warnings


def _is_standard_or_comprehensive(results: dict, task_folder: Path) -> bool:
    """Heuristic task-scale classifier so Quick tasks skip the correctness gate.

    A task counts as Standard/Comprehensive when it carries an uncertainty or
    risk section, or has produced a Step 3 report.

    Parameters
    ----------
    results : dict
        Parsed results.json.
    task_folder : Path
        Folder holding results.json.

    Returns
    -------
    bool
        True when the engineering-validation requirement applies.
    """
    for key in ("uncertainty", "risk_evaluation"):
        block = results.get(key)
        if isinstance(block, dict) and block:
            return True
    step3 = task_folder / "step3_report"
    if step3.is_dir():
        for produced in step3.glob("*"):
            if produced.suffix.lower() in (".docx", ".html"):
                return True
    return False


def _has_engineering_validation(results: dict) -> bool:
    """True when the task compared its answer against something independent.

    Accepts a benchmark block, an explicit plant/model comparison block, or a
    validation block whose keys name a measured or reference comparison.

    Parameters
    ----------
    results : dict
        Parsed results.json.

    Returns
    -------
    bool
        True when independent validation evidence is present.
    """
    bench = results.get("benchmark_validation")
    if isinstance(bench, (list, dict)) and bench:
        return True
    for key in ("plant_comparison", "model_validation", "measured_comparison"):
        block = results.get(key)
        if isinstance(block, (list, dict)) and block:
            return True
    val = results.get("validation")
    if isinstance(val, dict):
        keys = " ".join(val.keys()).lower()
        if any(
            t in keys
            for t in ("measured", "plant", "benchmark", "reference", "deviation")
        ):
            return True
    return False


def _read_config_block(task_folder: Path, block: str) -> dict:
    """Read the direct children of one top-level block of study_config.yaml.

    Uses the same dependency-free approach as :func:`_read_gate_waivers`. A
    child with an inline scalar maps to that string; a child whose value is a
    nested list maps to the list of its ``- ...`` item lines; ``[]`` maps to an
    empty list.

    Parameters
    ----------
    task_folder : Path
        Task folder holding study_config.yaml.
    block : str
        Top-level key, for example ``"notebooks"``.

    Returns
    -------
    dict
        Child key to scalar string or list of item lines; empty when absent.
    """
    config = task_folder / "study_config.yaml"
    if not config.is_file():
        return {}
    try:
        text = config.read_text(encoding="utf-8-sig")
    except OSError:
        return {}
    children: dict = {}
    in_block = False
    child_indent = None
    current = None
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].rstrip()
        if not line.strip():
            continue
        if not line.startswith((" ", "\t")):
            in_block = line.strip().rstrip(":") == block
            child_indent = None
            current = None
            continue
        if not in_block:
            continue
        indent = len(line) - len(line.lstrip())
        if child_indent is None:
            child_indent = indent
        stripped = line.strip()
        if indent == child_indent and ":" in stripped and not stripped.startswith("-"):
            key, _, value = stripped.partition(":")
            value = value.strip().strip("'\"")
            if value in ("", "[]"):
                children[key.strip()] = []
                current = key.strip() if value == "" else None
            else:
                children[key.strip()] = value
                current = None
        elif current is not None and stripped.startswith("-") and indent > child_indent:
            children[current].append(stripped)
    return children


def check_study_config_consistency(task_folder: Path) -> list[str]:
    """Warn when study_config.yaml settings contradict its quality gates.

    A script-backed study legitimately sets ``notebooks.required: false``, but
    the ``notebook_execution`` gate still asks for executed analysis. Without
    declared scripts under ``analysis.scripts`` nothing can satisfy that gate,
    and an agent may be tempted to relax the gate instead of reporting the
    conflict (equinor/neqsim-copilot-plugin#73). Warning only.

    Parameters
    ----------
    task_folder : Path
        Task folder holding study_config.yaml.

    Returns
    -------
    list of str
        Warnings, empty when the configuration is consistent or absent.
    """
    notebooks = _read_config_block(task_folder, "notebooks")
    gates = _read_config_block(task_folder, "quality_gates")
    analysis = _read_config_block(task_folder, "analysis")
    if not notebooks or not gates:
        return []
    warnings: list[str] = []
    notebooks_required = str(notebooks.get("required", "true")).lower() != "false"
    gate = str(gates.get("notebook_execution", "")).lower()
    scripts = analysis.get("scripts") or []
    if not notebooks_required and gate == "required" and not scripts:
        warnings.append(
            "study_config: notebooks.required is false but "
            "quality_gates.notebook_execution is required and analysis.scripts is "
            "empty - declare the executed analysis scripts under analysis.scripts, "
            "or ask the user to approve a waiver; do not relax the gate silently"
        )
    return warnings


#: Values that turn a quality gate off or weaken it below the template default.
_WEAKENED_GATE_VALUES = {"skip", "optional"}

#: Gates the template sets to ``required``; ``optional`` weakens these.
_TEMPLATE_REQUIRED_GATES = {
    "figure_discussion",
    "consistency_checker",
    "notebook_execution",
}


def check_gate_waiver_approvals(task_folder: Path, results: dict) -> list[str]:
    """Warn when a quality gate is weakened without a recorded approval.

    Gates define what "done" means. Turning one off must be a reviewable
    decision, so each weakened gate needs a ``results.json`` ``gate_waivers``
    entry ``{"gate", "reason", "approved_by"}``. Weakened means ``skip``,
    ``optional`` for a gate the template requires, ``minimum_figures: 0`` or
    ``require_results_json: false``. Warning only.

    Parameters
    ----------
    task_folder : Path
        Task folder holding study_config.yaml.
    results : dict
        Parsed results.json.

    Returns
    -------
    list of str
        One warning listing the gates without an approval, or empty.
    """
    gates = _read_config_block(task_folder, "quality_gates")
    weakened = []
    for gate, value in gates.items():
        if not isinstance(value, str):
            continue
        val = value.lower()
        if val == "skip" or (val == "optional" and gate in _TEMPLATE_REQUIRED_GATES):
            weakened.append(gate)
        elif gate == "minimum_figures" and val in ("0", "0.0"):
            weakened.append(gate)
        elif gate == "require_results_json" and val == "false":
            weakened.append(gate)
    if not weakened:
        return []
    approved = set()
    for entry in results.get("gate_waivers") or []:
        if (
            isinstance(entry, dict)
            and str(entry.get("reason") or "").strip()
            and str(entry.get("approved_by") or "").strip()
        ):
            approved.add(str(entry.get("gate") or "").strip())
    missing = [g for g in weakened if g not in approved]
    if not missing:
        return []
    return [
        "quality gates weakened in study_config.yaml without a recorded approval: "
        + ", ".join(missing)
        + " - add results.json gate_waivers entries {gate, reason, approved_by} "
        "for user-approved waivers, otherwise restore the gate"
    ]


#: Sidecar written by ``neqsim new-task`` with a hash of the seeded prompt.
PROMPT_FINGERPRINT_FILE = ".user_input_fingerprint.json"
_PROMPT_MARKER = "<!-- ORIGINAL_USER_PROMPT -->"


def original_prompt_text(user_input: str) -> str | None:
    """Return the original-prompt block of user_input.md, or None if absent.

    The block runs from the ``ORIGINAL_USER_PROMPT`` marker to the closing code
    fence. Line endings and surrounding whitespace are normalised so that a
    file re-saved on another platform keeps the same fingerprint.
    """
    if _PROMPT_MARKER not in user_input:
        return None
    tail = user_input.split(_PROMPT_MARKER, 1)[1].replace("\r\n", "\n")
    block = tail.split("\n```", 1)[0]
    return block.strip()


def prompt_fingerprint(prompt: str) -> str:
    """Return the SHA-256 hex digest of a normalised prompt block."""
    import hashlib

    return hashlib.sha256(prompt.encode("utf-8")).hexdigest()


def record_prompt_fingerprint(task_folder: Path) -> bool:
    """Write the fingerprint of the seeded original prompt next to user_input.md.

    Called by ``neqsim new-task`` after it seeds the prompt. Nothing is written
    when the prompt is still the template placeholder.

    Returns
    -------
    bool
        True when a fingerprint was written.
    """
    log = Path(task_folder) / "user_input.md"
    try:
        prompt = original_prompt_text(log.read_text(encoding="utf-8-sig"))
    except OSError:
        return False
    if not prompt or prompt.startswith("[Paste the user's original prompt"):
        return False
    record = {
        "file": "user_input.md",
        "original_prompt_sha256": prompt_fingerprint(prompt),
        "note": "Written by neqsim new-task. user_input.md is append-only; "
        "corrections go to its Corrections section.",
    }
    (Path(task_folder) / PROMPT_FINGERPRINT_FILE).write_text(
        json.dumps(record, indent=2) + "\n", encoding="utf-8"
    )
    return True


def check_user_input_log(task_folder: Path) -> list[str]:
    """Warn when the seeded original prompt in user_input.md was removed or edited.

    ``user_input.md`` is the task's audit log. Corrections are appended, never
    written over the original record (equinor/neqsim-copilot-plugin#73). Only
    tasks created with a fingerprint are checked. Warning only.
    """
    fingerprint = task_folder / PROMPT_FINGERPRINT_FILE
    if not fingerprint.is_file():
        return []
    try:
        expected = json.loads(fingerprint.read_text(encoding="utf-8-sig")).get(
            "original_prompt_sha256"
        )
    except (OSError, json.JSONDecodeError, AttributeError):
        return [f"{PROMPT_FINGERPRINT_FILE}: unreadable - do not edit this file"]
    if not expected:
        return []
    log = task_folder / "user_input.md"
    if not log.is_file():
        return [
            "user_input.md: the audit log is missing - restore it; the log is "
            "append-only and must not be deleted or recreated"
        ]
    try:
        prompt = original_prompt_text(log.read_text(encoding="utf-8-sig"))
    except OSError:
        return ["user_input.md: cannot be read"]
    if prompt is None or prompt_fingerprint(prompt) != expected:
        return [
            "user_input.md: the original prompt recorded at task creation was "
            "removed or edited - restore it and append any correction to "
            "section 6 (Corrections) instead"
        ]
    return []


def _read_gate_waivers(task_folder: Path) -> dict:
    """Read explicitly waived quality gates from study_config.yaml.

    A study may legitimately not need a gate: a measurement review of plant data
    has no model to benchmark and no propagated uncertainty to quantify. The
    report generator already honours ``quality_gates.<gate>: skip``, so this
    validator must agree with it, otherwise the same task passes one gate and is
    warned by the other. Only an explicit ``skip`` counts - ``auto`` and any
    other value leave the check in force.

    Parsed with a deliberately small reader rather than a YAML dependency, since
    only one flat block of scalar values is needed.

    Parameters
    ----------
    task_folder : Path
        Folder holding results.json.

    Returns
    -------
    dict
        Mapping of gate name to True for each gate explicitly set to ``skip``.
    """
    config = task_folder / "study_config.yaml"
    if not config.is_file():
        return {}
    waived = {}
    in_block = False
    try:
        text = config.read_text(encoding="utf-8-sig")
    except OSError:
        return {}
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].rstrip()
        if not line.strip():
            continue
        if not line.startswith((" ", "\t")):
            in_block = line.strip().rstrip(":") == "quality_gates"
            continue
        if not in_block or ":" not in line:
            continue
        key, _, value = line.strip().partition(":")
        if value.strip().strip("'\"").lower() == "skip":
            waived[key.strip()] = True
    return waived


def apply_gate_waivers(
    warnings: list[str], waived: dict
) -> tuple[list[str], list[str]]:
    """Drop warnings for gates the study explicitly waived.

    Returns the waivers as separate notes rather than discarding them, so a
    reviewer still sees that a gate was turned off and by whose decision.

    Parameters
    ----------
    warnings : list of str
        Warnings produced for this task.
    waived : dict
        Output of :func:`_read_gate_waivers`.

    Returns
    -------
    tuple
        ``(kept_warnings, waiver_notes)``.
    """
    if not waived:
        return warnings, []
    suppress = {
        "benchmark_validation": (
            "benchmark_validation: recommended key is missing",
            "engineering validation:",
        ),
        "uncertainty_analysis": ("uncertainty: recommended key is missing",),
        "risk_register": ("risk_evaluation: recommended key is missing",),
    }
    patterns = []
    notes = []
    for gate, prefixes in suppress.items():
        if waived.get(gate):
            patterns.extend(prefixes)
            notes.append(
                f"{gate}: waived in study_config.yaml (quality_gates.{gate}: skip)"
            )
    if not patterns:
        return warnings, []
    kept = [w for w in warnings if not any(w.startswith(p) for p in patterns)]
    return kept, notes


def find_results_files(roots: list[Path]) -> list[Path]:
    out: list[Path] = []
    for root in roots:
        if root.is_file() and root.name == "results.json":
            out.append(root)
            continue
        if root.is_dir():
            # Cycle and baseline snapshots of a living task are not task roots.
            out.extend(
                p
                for p in sorted(root.glob("**/results.json"))
                if "continuous" not in p.relative_to(root).parts
            )
    # dedupe
    seen = set()
    unique = []
    for p in out:
        rp = p.resolve()
        if rp not in seen:
            seen.add(rp)
            unique.append(p)
    return unique


def validate_file(path: Path) -> tuple[list[str], list[str]]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except json.JSONDecodeError as e:
        return [f"root: invalid JSON: {e}"], []
    except OSError as e:
        return [f"root: cannot read file: {e}"], []
    return validate(data)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Validate task_solve results.json files"
    )
    parser.add_argument("paths", nargs="*", help="Task folders or results.json files")
    parser.add_argument(
        "--all",
        action="store_true",
        help="Validate every results.json in the configured task roots",
    )
    parser.add_argument(
        "--task-root",
        action="append",
        metavar="PATH",
        help="Task root for --all (repeatable). Defaults to NEQSIM_TASK_ROOT, "
        "the saved neqsim --set-task-root value, then the installed setup "
        "profile or checkout / installed-toolkit default (see neqsim --show-task-root).",
    )
    parser.add_argument(
        "--changed",
        action="store_true",
        help="Read changed paths from env CHANGED_FILES (newline separated)",
    )
    parser.add_argument(
        "--strict-warnings",
        action="store_true",
        help="Treat warnings as errors (exits 1 on any warning)",
    )
    parser.add_argument(
        "--enterprise-gate",
        action="store_true",
        help="Promote the engineering-validation requirement to an error for "
        "Standard/Comprehensive tasks",
    )
    parser.add_argument(
        "--record-prompt",
        metavar="TASK_DIR",
        help="Fingerprint the original prompt in TASK_DIR/user_input.md once it has "
        "been filled in by hand (when new-task ran without --prompt). Refuses to "
        "replace an existing fingerprint.",
    )
    args = parser.parse_args()

    if args.record_prompt:
        task = Path(args.record_prompt)
        if (task / PROMPT_FINGERPRINT_FILE).exists():
            print(
                f"{PROMPT_FINGERPRINT_FILE} already exists - the recorded prompt is "
                "not replaced; append corrections to user_input.md section 6",
                file=sys.stderr,
            )
            return 1
        if not record_prompt_fingerprint(task):
            print(
                "user_input.md has no original prompt yet - paste it under "
                "<!-- ORIGINAL_USER_PROMPT --> first",
                file=sys.stderr,
            )
            return 1
        print(f"Recorded {task / PROMPT_FINGERPRINT_FILE}")
        return 0

    repo_root = Path(__file__).resolve().parent.parent

    roots: list[Path] = []
    if args.all:
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from task_roots import resolve_task_roots

        roots.extend(resolve_task_roots(args.task_root))
    if args.changed:
        changed = os.environ.get("CHANGED_FILES", "")
        for line in changed.splitlines():
            line = line.strip()
            if not line:
                continue
            p = repo_root / line
            # if a file inside a task folder, include the task folder
            if "task_solve/" in line.replace("\\", "/"):
                # walk upward to the task folder (immediate child of task_solve)
                rel = Path(line.replace("\\", "/"))
                parts = rel.parts
                if "task_solve" in parts:
                    idx = parts.index("task_solve")
                    if idx + 1 < len(parts):
                        roots.append(repo_root / Path(*parts[: idx + 2]))
    for p in args.paths:
        roots.append(Path(p))

    if not roots:
        print(
            "No paths supplied. Use positional args, --all, or --changed.",
            file=sys.stderr,
        )
        return 2

    files = find_results_files(roots)
    if not files:
        print("No results.json files found in supplied paths. Skipping validation.")
        return 0

    total_errors = 0
    total_warnings = 0
    failures: list[str] = []
    capability_warnings_seen: set = set()

    for f in files:
        # Task folders may live outside the repo (see `neqsim --set-task-root`),
        # so only shorten the path when it is genuinely inside the repo.
        try:
            rel = f.relative_to(repo_root)
        except ValueError:
            rel = f
        errors, warnings = validate_file(f)
        # Add Step 1 evidence checks (once per task folder)
        task_folder = f.parent
        try:
            with open(f, "r", encoding="utf-8-sig") as handle:
                parsed = json.load(handle)
        except (OSError, json.JSONDecodeError):
            parsed = {}
        if str(task_folder) not in capability_warnings_seen:
            capability_warnings_seen.add(str(task_folder))
            warnings.extend(check_capability_assessment(task_folder))
            warnings.extend(check_document_evidence(task_folder))
            warnings.extend(check_work_record(task_folder))
            warnings.extend(check_continuous(task_folder))
            warnings.extend(check_study_config_consistency(task_folder))
            warnings.extend(check_user_input_log(task_folder))
            warnings.extend(
                check_gate_waiver_approvals(
                    task_folder, parsed if isinstance(parsed, dict) else {}
                )
            )
            warnings.extend(
                check_tooling_improvements(
                    task_folder, parsed if isinstance(parsed, dict) else {}
                )
            )
            warnings.extend(
                check_agent_workflow_plan(
                    task_folder, parsed if isinstance(parsed, dict) else {}
                )
            )
            warnings.extend(
                check_evidence_sources(
                    task_folder, parsed if isinstance(parsed, dict) else {}
                )
            )
        if isinstance(parsed, dict) and _is_standard_or_comprehensive(
            parsed, task_folder
        ):
            if not _has_engineering_validation(parsed):
                msg = (
                    "engineering validation: Standard/Comprehensive task has neither a "
                    "benchmark_validation nor a model-vs-plant comparison — add one"
                )
                (errors if args.enterprise_gate else warnings).append(msg)
        waived = _read_gate_waivers(task_folder)
        warnings, waiver_notes = apply_gate_waivers(warnings, waived)
        errors, _ = apply_gate_waivers(errors, waived)
        total_errors += len(errors)
        total_warnings += len(warnings)
        if errors or warnings or waiver_notes:
            print(f"\n--- {rel} ---")
            for e in errors:
                print(f"  ERROR   {e}")
            for w in warnings:
                print(f"  WARN    {w}")
            for n in waiver_notes:
                print(f"  WAIVED  {n}")
        else:
            print(f"OK      {rel}")
        if errors:
            failures.append(str(rel))

    print(
        f"\nSummary: {len(files)} file(s) checked, "
        f"{total_errors} error(s), {total_warnings} warning(s) "
        f"({'enterprise-gate' if args.enterprise_gate else 'advisory'} mode)."
    )
    if failures:
        print("Failed files:")
        for fp in failures:
            print(f"  - {fp}")
        return 1
    if args.strict_warnings and total_warnings > 0:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
