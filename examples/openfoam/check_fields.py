"""Check internal fields after ten transient steps in Foundation 13 cases."""

import math
import re
import sys
from pathlib import Path


def field(folder, name, count, width=1, patch=None, verbose=True):
    """Read ASCII uniform or nonuniform fields and require a value for every cell."""
    text = (folder / name).read_text(encoding="ascii")
    key = "internalField"
    if patch:
        block = re.search(rf"\b{patch}\s*\{{([^}}]*)\}}", text)
        if not block:
            raise ValueError(f"Missing {patch} in {name}")
        key, text = "value", block[1]
    entry = re.search(rf"\b{key}\s+(.*?);", text, re.DOTALL)
    if not entry:
        raise ValueError(f"Missing internalField in {name}")
    declaration, data = entry.group(1).split(maxsplit=1)
    if declaration == "nonuniform":
        prefix, data = data.split("(", 1)
        if int(prefix.split()[-1]) != count:
            raise ValueError(f"Unexpected mesh size in {name}")
    elif declaration != "uniform":
        raise ValueError(f"Unexpected declaration in {name}")
    values = [float(x) for x in data.replace("(", " ").replace(")", " ").split()]
    if declaration == "uniform":
        values *= count
    if len(values) != width * count or not all(map(math.isfinite, values)):
        raise ValueError(f"Invalid field {name}")
    if verbose:
        print(f"{name}: min={min(values):.10g}, max={max(values):.10g}")
    return values


def check(case):
    """Require real solver output, in-range absolute p and T, motion and phase closure."""
    column = case.name in ("column", "three")
    phases = (".air", ".water") if column else ("",)
    if case.name == "three":
        phases += (".oil",)
    count = 1875 if column else (1600 if case.name == "fine" else 400)
    folder = case / "0.001"
    log = (case / "log.foamRun").read_text()
    solver = "multiphaseEuler" if column else "fluid"
    steps = 20 if case.name == "half" else 10
    if f"Selecting solver {solver}\n" not in log or not re.search(
        r"^End\s*$", log, re.MULTILINE
    ):
        raise ValueError("Wrong solver or incomplete run")
    if len(re.findall(r"^Time = ", log, re.MULTILINE)) != steps or log.count(
        "rhoTabulated"
    ) < len(phases):
        raise ValueError("Missing time steps or tabulated equation of state")
    if re.search(r"No Iterations 1000\b", log):
        raise ValueError("A linear solve hit its iteration limit")
    pressure = field(folder, "p", count)
    if not 50000 < min(pressure) <= max(pressure) < 500000:
        raise ValueError("Pressure outside the grid")
    for suffix in phases:
        if f"Solving for h{suffix}," not in log:
            raise ValueError(f"Missing enthalpy solve for {suffix}")
        temperature = field(folder, "T" + suffix, count)
        if not 280 < min(temperature) <= max(temperature) < 325:
            raise ValueError("Temperature outside the grid")
        if not column and max(temperature) <= 300.0001:
            raise ValueError("No measurable heating from the moving wall")
        velocity = field(folder, "U" + suffix, count, 3)
        if all(value == velocity[i % 3] for i, value in enumerate(velocity)):
            raise ValueError("No motion detected")
    if column:
        fractions = [field(folder, "alpha" + phase, count) for phase in phases]
        error = max(abs(sum(cell) - 1) for cell in zip(*fractions, strict=True))
        print(f"Maximum phase sum error = {error:.8g}")
        if error > 1e-6 or any(min(a) < -1e-6 or max(a) > 1.000001 for a in fractions):
            raise ValueError("Invalid phase fractions")
    return phases, count


if __name__ == "__main__":
    check(Path(sys.argv[1]))
    print(f"Verified {sys.argv[1]} at 0.001 s")
