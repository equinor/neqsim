"""Validate engineering hand-offs offline using the receiving build's process schema."""

import argparse
import copy
import json
import math
import sys
from pathlib import Path

from jsonschema import Draft202012Validator
from referencing import Registry, Resource

MODULE = Path(__file__).resolve().parents[1] / "neqsim-mcp-server"
CASES = MODULE / "neqsim-process/src/test/resources/engineering-intake"
OUTPUT = MODULE / "target/engineering-intake"
FIXTURES = ("three-phase", "recycle")


def unique_keys(pairs):
    """Reject duplicate keys before a JSON decoder silently replaces a value."""
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON member {key!r}")
        result[key] = value
    return result


def read(path):
    return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique_keys)


def nonfinite(value, path="$"):
    """Python's JSON decoder also accepts NaN, Infinity and overflowing exponents."""
    if isinstance(value, float) and not math.isfinite(value):
        yield f"{path}: number must be finite"
    elif isinstance(value, dict):
        for key, child in value.items():
            yield from nonfinite(child, f"{path}.{key}")
    elif isinstance(value, list):
        for index, child in enumerate(value):
            yield from nonfinite(child, f"{path}[{index}]")


def validate(validator, payload, topology=None):
    """Check the profile and optionally match a synthetic reference by equipment tag."""
    problems = list(nonfinite(payload))
    if problems:
        return problems
    problems = [
        f"{error.json_path}: {error.message}"
        for error in validator.iter_errors(payload)
    ]
    if problems:
        return problems
    model = payload["model"]
    fluid = model["fluid"]
    # Additional cuts contribute to the full mole basis in the shared builder.
    # Only check the sum when the explicit components are the complete feed.
    if not any(fluid.get(k) for k in ("tbpFractions", "plusFraction", "e300FilePath")):
        total = math.fsum(fluid["components"].values())
        if abs(total - 1.0) > 1e-8:
            problems.append(
                f"$.model.fluid.components: mole fractions sum to {total}, expected 1"
            )
    names = set()
    for index, unit in enumerate(model["process"]):
        name = unit["name"]
        path = f"$.model.process[{index}]"
        if name in names:
            problems.append(f"{path}.name: duplicate {name}")
        names.add(name)
        if topology is None:
            continue
        if name not in topology:
            problems.append(f"{path}.name: unexpected unit {name}")
            continue
        # Compare ordered ports, including an explicitly named recycle outlet.
        # Forward references are valid. Unit declaration order is immaterial.
        for key in ("type", "inlet", "inlets", "outlet"):
            expected = topology[name].get(key)
            if unit.get(key) != expected or (key in unit) != (key in topology[name]):
                problems.append(f"{path}.{key}: expected {expected!r} for {name}")
    if topology is not None:
        for missing in sorted(topology.keys() - names):
            problems.append(f"$.model.process: missing unit {missing}")
        if model.get("connections"):
            problems.append("$.model.connections: fixture uses inline connections only")
    return problems


def load_validator():
    """Resolve the shared schema locally. No network or process execution is needed."""
    shared = read(OUTPUT / "process-input.json")
    profile = read(CASES / "profile.schema.json")
    Draft202012Validator.check_schema(profile)
    registry = Registry().with_resource(
        "urn:neqsim:SchemaCatalog:processInputSchema", Resource.from_contents(shared)
    )
    return Draft202012Validator(profile, registry=registry)


def fixture_topology(name):
    evidence = read(OUTPUT / f"{name}.evidence.json")
    if evidence["case"] != name:
        raise ValueError(f"incorrect evidence for {name}")
    return evidence["topology"]


def check_fixtures(validator):
    """Check positive and negative inputs against independent Java wiring."""
    for name in FIXTURES:
        topology = fixture_topology(name)
        payload = {"profileVersion": "1.0", "model": read(CASES / f"{name}.json")}
        problems = validate(validator, payload, topology)
        if problems:
            sys.exit("\n".join(problems))
        mutations = [
            (("profileVersion",), "2.0"),
            (("model", "fluid", "pressure"), -1),
            (("model", "fluid", "temperature"), math.inf),
            (("model", "fluid", "components"), {"methane": 0.0}),
            (("model", "process", 1, "name"), "feed"),
        ]
        if name == "recycle":
            mutations.extend(
                [
                    (("model", "process", 1, "inlets"), ["feed", "missing"]),
                    (("model", "process", 3, "inlet"), "HP.gasOut"),
                    (("model", "process", 7, "outlet"), "feed"),
                ]
            )
        else:
            mutations.append((("model", "process", 1, "inlet"), "missing"))
        for keys, value in mutations:
            variant = copy.deepcopy(payload)
            parent = variant
            expected = "$"
            for key in keys[:-1]:
                parent = parent[key]
                expected += f"[{key}]" if isinstance(key, int) else f".{key}"
            parent[keys[-1]] = value
            expected += f".{keys[-1]}"
            errors = validate(validator, variant, topology)
            if not any(p.startswith(expected + ":") for p in errors):
                sys.exit(f"{name}: expected a diagnostic at {expected}")
        print(f"{name}: valid, {len(mutations)} negative cases rejected")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("envelope", nargs="?", type=Path)
    parser.add_argument("--case", choices=FIXTURES, help="also compare fixture wiring")
    args = parser.parse_args()
    if args.case and not args.envelope:
        parser.error("--case requires an envelope file")
    try:
        validator = load_validator()
        if not args.envelope:
            check_fixtures(validator)
            return
        topology = fixture_topology(args.case) if args.case else None
        problems = validate(validator, read(args.envelope), topology)
        if problems:
            sys.exit("\n".join(problems))
        print("Profile and fixture wiring valid" if args.case else "Profile valid")
    except (OSError, ValueError) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
