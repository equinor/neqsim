"""Independent Laplace inversion outside the first qualified radius interval [2, 10].

Reuses the transform, the two working precisions and the acceptance rule of
laplace_reference.py. Times are given as multiples of the squared annulus width,
because the reflection from the outer wall arrives on that scale at every radius.
"""

import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

from laplace_reference import invert

RADII = ("1.01", "1.1", "1.5", "15", "100", "1000", "1000000", "1000000000000")
SCALED_TIMES = (0.001, 0.0156, 0.0157, 0.1, 0.5, 5.0, 100.0)


def tasks():
    """List each radius with its times as exactly the binary64 values used in Java."""
    for radius in RADII:
        for scaled in SCALED_TIMES:
            yield radius, str(scaled), repr((float(radius) - 1.0) ** 2 * scaled)


def main():
    lines = ["radius,time,pressure,derivative"]
    with ProcessPoolExecutor(max_workers=int(sys.argv[1])) as pool:
        for row in pool.map(invert, tasks()):
            if not row["accepted"]:
                raise ArithmeticError(f"The two precisions disagree: {row}")
            values = (row["radius"], row["time"], row["pressure"][:26], row["derivative"][:26])
            if any("e" in value for value in (row["pressure"], row["derivative"])):
                values = (row["radius"], row["time"], row["pressure"], row["derivative"])
            lines.append(",".join(values))
            print(lines[-1], flush=True)
    output = Path(__file__).with_name("wide_range_reference.csv")
    output.write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
