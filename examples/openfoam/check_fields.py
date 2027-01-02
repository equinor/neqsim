"""Check internal fields after transient steps in Foundation 13 cases."""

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


def column_mesh(case):
    """Return inlet faces and vertical rows in the single block, one cell deep."""
    return (50, 150) if "fine" in case.name.split("-") else (25, 75)


def step_count(case):
    """All cases stop at 1 ms, with 12.5, 25, 50 or 100 microsecond steps."""
    return {"half": 20, "quarter": 40, "eighth": 80}.get(case.name.split("-")[-1], 10)


def lid_columns(case):
    """Double the number of faces along the lid independently of grading."""
    return 40 if "wide" in case.name.split("-") else 20


def lid_rows(case):
    """Count rows in the graded wall-normal refinement study."""
    return 160 if "fine" in case.name.split("-") else 80


def column_history(log, case, phases):
    """Compare incoming and outgoing residuals on the last pass of every step."""
    variants = case.name.split("-")
    outer = 6 if "outer" in variants else 3
    if "tight" in variants:
        token = variants[variants.index("tight") + 1]
        outer = 9 if token == "fine" else int(token)
    steps = re.split(r"^Time = ", log, flags=re.MULTILINE)[1:]
    if len(steps) != step_count(case):
        raise ValueError("Unexpected column step count")
    fields = ["p_rgh", *("h" + phase for phase in phases)]
    history = {name: [] for name in fields}
    tolerance = 1e-11 if "pressure" in variants else 1e-8
    skipped = last_skipped = iterations = 0
    for step in steps:
        passes = re.split(r"^PIMPLE: Iteration (\d+)$", step, flags=re.MULTILINE)
        if list(map(int, passes[1::2])) != list(range(1, outer + 1)):
            raise ValueError("Unexpected PIMPLE iteration history")
        # The tutorial has one GAMG solve per outer pass and relTol=0.
        # A zero-iteration exit means the incoming residual already passed.
        for index, block in enumerate(passes[2::2], start=1):
            solves = re.findall(
                r"Solving for p_rgh, Initial residual = ([^,]+), "
                r"Final residual = ([^,]+), No Iterations (\d+)$",
                block,
                re.MULTILINE,
            )
            if len(solves) != 1:
                raise ValueError("Expected one pressure solve per outer pass")
            initial, final, count = solves[0]
            if not 0 <= float(final) <= tolerance:
                raise ValueError("Pressure solve outside absolute tolerance")
            iterations += int(count)
            if int(count) == 0:
                if not 0 <= float(initial) <= tolerance:
                    raise ValueError("Unconverged pressure solve skipped")
                skipped += 1
                last_skipped += index == outer
        for name in fields:
            matches = re.findall(
                rf"Solving for {re.escape(name)}, Initial residual = ([^,]+), "
                r"Final residual = ([^,]+), No Iterations",
                passes[-1],
            )
            if len(matches) != 1:
                raise ValueError(f"Expected one final-pass solve for {name}")
            pair = tuple(map(float, matches[0]))
            if not all(math.isfinite(x) and x >= 0 for x in pair):
                raise ValueError(f"Invalid residual for {name}")
            history[name].append(pair)
    print(
        f"Pressure iterations={iterations} zero iterations={skipped}/{outer * len(steps)} "
        f"last pass zero iterations={last_skipped}/{len(steps)}"
    )
    for name, values in history.items():
        incoming, outgoing = zip(*values, strict=True)
        print(
            f"Last pass {name}: first incoming={incoming[0]:.8g} "
            f"later peak incoming={max(incoming[1:]):.8g} "
            f"peak outgoing={max(outgoing):.8g}"
        )
    return history


def check(case):
    """Require real solver output, in-range absolute p and T, motion and phase closure."""
    base = case.name.partition("-")[0]
    column = base in ("column", "three")
    phases = (".air", ".water") if column else ("",)
    if base == "three":
        phases += (".oil",)
    count = (
        math.prod(column_mesh(case))
        if column
        else (1600 if case.name == "fine" else 400)
    )
    if base == "lid":
        count = lid_columns(case) * lid_rows(case)
    folder = case / "0.001"
    log = (case / "log.foamRun").read_text()
    solver = "multiphaseEuler" if column else "fluid"
    steps = step_count(case)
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
        # Count actual iterations, since a dictionary edit can be ignored or
        # a convergence control can terminate the loop early.
        column_history(log, case, phases)
        worst = 0.0
        ranges = {"p": (50000, 500000)}
        ranges.update({"T" + phase: (280, 325) for phase in phases})
        peaks = dict.fromkeys(ranges, -math.inf)
        for i in range(steps + 1):
            time = case / f"{0.001 * i / steps:g}"
            for name, (lower, upper) in ranges.items():
                values = field(time, name, count, verbose=False)
                if not lower < min(values) <= max(values) < upper:
                    raise ValueError(f"{name} outside material grid at {time}")
                peaks[name] = max(peaks[name], max(values))
            fractions = [
                field(time, "alpha" + phase, count, verbose=i == steps)
                for phase in phases
            ]
            if i == 0:
                # Check equal initial inventories across meshes, including oil.
                low, high = (0.04, 0.94) if len(phases) == 3 else (0.05, 0.95)
                expected = [low, high] + ([0.02] if len(phases) == 3 else [])
                for j, values in enumerate(fractions):
                    above = expected[1 - j] if j < 2 else expected[j]
                    split = count * 53 // 75
                    if values != [expected[j]] * split + [above] * (count - split):
                        raise ValueError(
                            f"Unexpected initial inventory for {phases[j]}"
                        )
            error = max(abs(sum(cell) - 1) for cell in zip(*fractions, strict=True))
            worst = max(worst, error)
            if error > 1e-6 or any(
                min(a) < -1e-6 or max(a) > 1.000001 for a in fractions
            ):
                raise ValueError(f"Invalid phase fractions at {time}")
        print(f"Peak internal values over all times (Pa, K) = {peaks}")
        print(f"Maximum phase sum error over all times = {worst:.8g}")
    return phases, count


if __name__ == "__main__":
    check(Path(sys.argv[1]))
    print(f"Verified {sys.argv[1]} at 0.001 s")
