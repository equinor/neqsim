"""Validate emitted source frames and deliberate corruptions against Draft 2020-12.

Requires jsonschema only in the validation environment, never in the NeqSim runtime.
Run SourceTermFrameTest, IdealGasFannoPipeReleaseModelTest and ReleaseQualificationDecisionTest first.
"""

import copy
import hashlib
import json
import re
from datetime import datetime
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker


def validate_decisions(root):
    """Audit only the synthetic decision fixtures, never infer reviewer authority."""
    schema = root / "neqsim-process/src/main/resources/neqsim/process/safety/release/schema/release-qualification.schema.json"
    definition = json.loads(schema.read_text(encoding="utf-8"))
    Draft202012Validator.check_schema(definition)
    formats = FormatChecker()

    @formats.checks("date-time", raises=ValueError)
    def utc_instant(value):
        """Check explicit UTC instants even without optional format libraries."""
        if not isinstance(value, str) or not re.fullmatch(
            r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z",
            value,
        ):
            return False
        datetime.fromisoformat(value[:-1])
        return True

    validator = Draft202012Validator(definition, format_checker=formats)
    directory = root / "neqsim-process/target/source-term-benchmarks/qualification"
    # Compare the wire text too: datetime.fromisoformat truncates sub-microsecond digits.
    boundary_times = {
        "first": "0001-01-01T00:00:00Z",
        "leap": "2024-02-29T23:59:59.123456789Z",
        "last": "9999-12-31T23:59:59.999999999Z",
    }
    fixtures = {}
    for name in ("UNQUALIFIED", "REJECTED", "QUALIFIED_FOR_SCOPE", *boundary_times):
        path = directory / f"{name}.json"
        state = "REJECTED" if name in boundary_times else name
        decision = json.loads(path.read_text(encoding="utf-8"))
        validator.validate(decision)
        payload = {k: v for k, v in decision.items() if k != "fingerprint"}
        canonical = json.dumps(payload, separators=(",", ":"), sort_keys=True, ensure_ascii=False)
        if hashlib.sha256(canonical.encode("utf-8")).hexdigest() != decision["fingerprint"]:
            raise AssertionError(f"Fingerprint mismatch: {name}")
        if decision["disposition"] != state or decision["manifestId"] != "test-model:1.0.0":
            raise AssertionError(f"Unexpected synthetic qualification fixture: {name}")
        if name in boundary_times and decision["review"]["reviewedAt"] != boundary_times[name]:
            raise AssertionError(f"Review instant changed: {name}")
        fixtures[name] = decision
    qualified = fixtures["QUALIFIED_FOR_SCOPE"]
    review = qualified["review"]
    invalid = [
        {**qualified, "reviewedApplicability": []},
        {**qualified, "review": {**review, "independent": "true"}},
        {**qualified, "evidenceRecordIds": qualified["evidenceRecordIds"] * 2},
        {**qualified, "unknown": True},
        {**fixtures["UNQUALIFIED"], "review": review},
        {**fixtures["REJECTED"], "pendingActions": ["REVIEW"]},
    ]
    for timestamp in (
        "yesterday",
        "0000-01-01T00:00:00Z",
        "+10000-01-01T00:00:00Z",
        "2025-02-29T12:00:00Z",
        "2024-02-29T23:59:59.1234567890Z",
        "2024-02-29T23:59:59+01:00",
    ):
        invalid.append({**qualified, "review": {**review, "reviewedAt": timestamp}})
    for index, decision in enumerate(invalid):
        if validator.is_valid(decision):
            raise AssertionError(f"Invalid qualification mutation {index} was accepted")
    print(f"Validated {len(fixtures)} synthetic decisions and rejected {len(invalid)} invalid mutations")


def main():
    """Check schema, emitted fixtures and invalid unit/status/version mutations."""
    root = Path(__file__).resolve().parents[1]
    validate_decisions(root)
    schema_path = root / (
        "neqsim-process/src/main/resources/neqsim/process/safety/release/schema/"
        "safety-source-term.schema.json"
    )
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    Draft202012Validator.check_schema(schema)
    validator = Draft202012Validator(schema, format_checker=FormatChecker())
    fixtures = sorted((root / "neqsim-process/target/source-term-contract-fixtures").glob("*.json"))
    if len(fixtures) < 6:
        raise RuntimeError(
            "Run SourceTermFrameTest to generate the six required fixtures"
        )
    for path in fixtures:
        frame = json.loads(path.read_text(encoding="utf-8"))
        validator.validate(frame)
        if "model" in frame:
            evidence = frame["model"].get("evidence")
            if evidence is None:
                raise AssertionError(f"Missing explicit model evidence in {path.name}")
            has_independent_record = any(
                record["independent"] for record in evidence["records"]
            )
            if evidence["independentEvidence"] != has_independent_record:
                raise AssertionError(
                    f"Inconsistent independent-evidence flag in {path.name}"
                )
        for station in frame.get("source", {}).get("stations", {}).values():
            for field in (
                "componentMoleFractions",
                "componentMassFractions",
                "phaseMassFractions",
            ):
                if abs(sum(station[field].values()) - 1.0) > 1e-8:
                    raise AssertionError(f"Unclosed {field} in {path.name}")
    valid = json.loads(
        (root / "neqsim-process/target/source-term-contract-fixtures/valid.json").read_text()
    )
    pipe = json.loads(
        (root / "neqsim-process/target/source-term-contract-fixtures/fanno-pipe.json").read_text()
    )
    if pipe["source"]["flowPathLength"]["unit"] != "m":
        raise AssertionError("Finite-pipe fixture is missing SI path length")
    if pipe["source"]["darcyFrictionFactor"]["unit"] != "1":
        raise AssertionError(
            "Finite-pipe fixture is missing dimensionless Darcy friction"
        )
    mutations = []
    changed = copy.deepcopy(valid)
    changed["schemaVersion"] = "neqsim_safety_source_term.v2"
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["source"]["massFlowRate"]["unit"] = "kg/hr"
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["source"]["massFlowRate"]["value"] = -1.0
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["status"] = "STALE"
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    del changed["source"]
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["calculationId"] = "not-a-uuid"
    mutations.append(changed)
    changed = copy.deepcopy(pipe)
    del changed["source"]["darcyFrictionFactor"]
    mutations.append(changed)
    changed = copy.deepcopy(pipe)
    changed["source"]["flowPathLength"]["value"] = 0.0
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["model"]["evidence"]["applicability"][0] = "not-a-stable-code"
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["model"]["evidence"]["unexpected"] = True
    mutations.append(changed)
    changed = copy.deepcopy(valid)
    changed["model"]["evidence"]["records"][0]["type"] = "SELF_CERTIFIED"
    mutations.append(changed)
    for field, value in (
        ("diameter", -1),
        ("dischargeCoefficient", 1.1),
        ("physicalArea", 0),
        ("backPressure", 0),
    ):
        changed = copy.deepcopy(valid)
        changed["source"][field]["value"] = value
        mutations.append(changed)
    for index, changed in enumerate(mutations):
        if validator.is_valid(changed):
            raise AssertionError(f"Invalid mutation {index} was accepted")
    print(
        f"Validated {len(fixtures)} emitted frames and rejected {len(mutations)} invalid mutations"
    )


if __name__ == "__main__":
    main()
