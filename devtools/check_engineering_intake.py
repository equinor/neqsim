"""Check the engineering profile against the schema emitted by EngineeringIntakeTest."""

import copy
import json
import sys
from pathlib import Path

from jsonschema import Draft202012Validator
from referencing import Registry, Resource

MODULE = Path(__file__).resolve().parents[1] / "neqsim-agentic"
CASES = MODULE / "src/test/resources/engineering-intake"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def validate(validator, payload):
    """Return diagnostics without mutating the canonical builder input."""
    problems = [
        f"{error.json_path}: {error.message}"
        for error in validator.iter_errors(payload)
    ]
    if problems:
        return problems
    names = set()
    for index, unit in enumerate(payload["model"]["process"]):
        name = unit["name"]
        if name in names:
            problems.append(f"$.model.process[{index}].name: duplicate {name}")
        names.add(name)
    return problems


def main():
    """Resolve the shared schema locally and exercise positive and negative cases."""
    path = MODULE / "target/engineering-intake/process-input.json"
    shared = read(path)
    profile = read(CASES / "profile.schema.json")
    Draft202012Validator.check_schema(profile)
    registry = Registry().with_resource(
        "urn:neqsim:SchemaCatalog:processInputSchema", Resource.from_contents(shared)
    )
    validator = Draft202012Validator(profile, registry=registry)
    for name in ("three-phase", "recycle"):
        payload = {"profileVersion": "1.0", "model": read(CASES / f"{name}.json")}
        problems = validate(validator, payload)
        if problems:
            sys.exit("\n".join(problems))
        for field, value, expected in (
            ("profileVersion", "2.0", "$.profileVersion"),
            ("pressure", -1, "$.model.fluid.pressure"),
            ("name", "feed", "$.model.process[1].name"),
        ):
            variant = copy.deepcopy(payload)
            if field == "profileVersion":
                variant[field] = value
            elif field == "pressure":
                variant["model"]["fluid"][field] = value
            else:
                variant["model"]["process"][1][field] = value
            if not any(p.startswith(expected + ":") for p in validate(validator, variant)):
                sys.exit(f"{name}: expected a diagnostic at {expected}")
        print(f"{name}: valid, three negative cases rejected")


if __name__ == "__main__":
    main()
