"""Check internal fields after ten transient steps in the two Foundation 13 tutorials."""

import math
import re
import sys
from pathlib import Path


def field(folder, name, count, width=1):
    """Read ASCII uniform or nonuniform fields and require a value for every cell."""
    text = (folder / name).read_text(encoding="ascii")
    entry = re.search(r"\binternalField\s+(.*?);", text, re.DOTALL)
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
    print(f"{name}: min={min(values):.10g}, max={max(values):.10g}")
    return values


def check(case):
    """Require real solver output, in-range absolute p and T, motion and phase closure."""
    column = case.name == "column"
    count = 1875 if column else 400
    folder = case / "0.001"
    log = (case / "log.foamRun").read_text()
    if len(re.findall(r"^Time = ", log, re.MULTILINE)) < 10 or log.count(
        "rhoTabulated"
    ) < (2 if column else 1):
        raise ValueError("Missing time steps or tabulated equation of state")
    if re.search(r"No Iterations 1000\b", log):
        raise ValueError("A linear solve hit its iteration limit")
    pressure = field(folder, "p", count)
    if not 50000 < min(pressure) <= max(pressure) < 500000:
        raise ValueError("Pressure outside the grid")
    for suffix in (".air", ".water") if column else ("",):
        temperature = field(folder, "T" + suffix, count)
        if not 280 < min(temperature) <= max(temperature) < 325:
            raise ValueError("Temperature outside the grid")
        if not column and max(temperature) <= 300.0001:
            raise ValueError("No measurable heating from the moving wall")
        velocity = field(folder, "U" + suffix, count, 3)
        if all(value == velocity[i % 3] for i, value in enumerate(velocity)):
            raise ValueError("No motion detected")
    if column:
        air = field(folder, "alpha.air", count)
        water = field(folder, "alpha.water", count)
        error = max(abs(a + b - 1) for a, b in zip(air, water, strict=True))
        print(f"Maximum phase sum error = {error:.8g}")
        if error > 1e-6 or min(air + water) < -1e-6 or max(air + water) > 1.000001:
            raise ValueError("Invalid phase fractions")
    print(f"Verified {case.name} at 0.001 s")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
