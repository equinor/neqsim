"""The process-study report reads as an engineering document: no file names, tool names or code words in generated text."""

import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))

import psr_report
import psr_validate


def test_reference_hints_follow_available_result_paths():
    data = {
        "equipment": [{"tag": "K-1", "results": {"B": {"extras": {"speed_rpm": 6000}}}}],
        "streams": [{"id": "S001", "results": {"B": {"mass_kg_h": 90}}}],
    }
    resolver = psr_report.Resolver(data, {}, {}, {})
    assert resolver.expand("[[unit:K-1:extras.speed_rpm:B|.0f]]") == "6000"
    assert resolver.expand("[[unit:K-1:speed_rpm:B]] [[stream:S001:mass_kg:B]]") == "n/a n/a"
    assert "extras.speed_rpm" in psr_validate._reference_detail(resolver.errors[0], data)
    assert "mass_kg_h" in psr_validate._reference_detail(resolver.errors[1], data)


def test_idle_streams_require_an_explanation_and_real_zero_flow():
    idle = {"mass_kg_h": 0.0, "zero_flow": True}
    data = {"streams": [{"id": "S001", "results": {"A": idle, "B": idle}}]}
    entry = {"id": "S001", "case": "A", "state": "closed", "explanation": "Anti-surge bypass idle"}
    basis = {"known_zero_flow_exceptions": [entry]}
    check = psr_validate._zero_flow_check(data, basis, ["A", "B"])
    assert check["status"] == "WARN" and "S001/B" in check["detail"]
    assert "closed: Anti-surge bypass idle" in check["detail"]
    del entry["case"]
    assert psr_validate._zero_flow_check(data, basis, ["A", "B"])["status"] == "PASS"
    idle["mass_kg_h"] = 100.0
    assert psr_validate._zero_flow_check(data, basis, ["A"])["status"] == "WARN"
    idle["mass_kg_h"] = 0.0
    entry["explanation"] = " "
    assert psr_validate._zero_flow_check(data, basis, ["A"])["status"] == "WARN"


FILE_NAME = re.compile(
    r"\b[\w.-]+\.(?:py|jsonl|json|csv|xlsx|ipynb|ps1)\b", re.IGNORECASE
)
TOOL_NAME = re.compile(r"\bpython\b|\bpytest\b|\bjupyter\b|\bcopilot\b", re.IGNORECASE)


def test_check_detail_has_no_python_list_reprs():
    detail = psr_validate._check(
        "X", "d", "WARN", "2 stream/case pairs: ['S022', 'S030']; first (S1, A)"
    )["detail"]
    assert "[" not in detail and "'" not in detail
    assert "S022; S030" in detail
    assert psr_validate._check("X", "d", "PASS", "none")["detail"] == "none"


def test_tolerance_labels_cover_every_default_tolerance():
    import psr_balances

    assert set(psr_balances.DEFAULT_TOLERANCES) <= set(psr_report.TOLERANCE_LABELS)
    for label in psr_report.TOLERANCE_LABELS.values():
        assert "_" not in label and "=" not in label


def test_generated_wording_has_no_file_or_tool_names():
    source = open(psr_report.__file__, encoding="utf-8").read()
    for phrase in (
        "machine-readable exports (",
        "validation_report.json.",
        "data/connectivity_audit.csv.",
        '"Python library"',
    ):
        assert phrase not in source
    for text in (
        "the connectivity audit table of the data package",
        "The full validation record is delivered with the data package.",
        "tables of the data package delivered with this report",
    ):
        assert text in source
    for label in psr_report.TOLERANCE_LABELS.values():
        assert not FILE_NAME.search(label) and not TOOL_NAME.search(label)
