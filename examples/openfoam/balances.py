"""Control-volume diagnostics for the fixed, uniform Foundation 13 example meshes."""

import math
import re
import sys
from pathlib import Path

from check_fields import check, field


def table(path, key):
    """Independently interpolate the example's 46 x 46 p-major SI grid."""
    block = path.read_text().split(f"\n        {key}\n")[1].split(";", 3)
    if "low (50000.0 280.0)" not in block[0] or "high (500000.0 325.0)" not in block[1]:
        raise ValueError("Unexpected grid")
    data = list(map(float, re.findall(r"[^()\s]+", block[2].split("values 46 46")[1])))
    if len(data) != 46**2 or not all(map(math.isfinite, data)):
        raise ValueError(f"Invalid {key} matrix")

    def interpolate(p, t):
        x, y = (p - 50000) / 10000, t - 280
        if not (0 <= x < 45 and 0 <= y < 45):
            raise ValueError("Outside material table")
        i, j = int(x), int(y)
        a, b = x - i, y - j
        k = i * 46 + j
        return (1 - a) * ((1 - b) * data[k] + b * data[k + 1]) + a * (
            (1 - b) * data[k + 46] + b * data[k + 47]
        )

    return interpolate


def inventory(folder, phase, count, density, enthalpy):
    """Integrate mass and sensible internal plus kinetic energy, u = hs - p/rho."""
    p = field(folder, "p", count, verbose=False)
    t = field(folder, "T" + phase, count, verbose=False)
    u = field(folder, "U" + phase, count, 3, verbose=False)
    alpha = (
        field(folder, "alpha" + phase, count, verbose=False) if phase else [1.0] * count
    )
    # blockMeshDict dimensions in metres, one layer through the depth.
    volume = (0.15 * 1 * 0.1 if phase else 0.1 * 0.1 * 0.01) / count
    rho = list(map(density, p, t))
    if not phase and folder.name != "0":
        actual = field(folder, "rho", count, verbose=False)
        mismatch = max(abs(a / b - 1) for a, b in zip(actual, rho, strict=True))
        print(f"Maximum relative solver density mismatch {mismatch:.6g}")
        if mismatch > 1e-5:
            raise ValueError("Solver and independent density lookup disagree")
    mass = [volume * a * r for a, r in zip(alpha, rho, strict=True)]
    energy = math.fsum(
        m
        * (
            enthalpy(p[i], t[i])
            - p[i] / rho[i]
            + 0.5 * sum(v * v for v in u[3 * i : 3 * i + 3])
        )
        for i, m in enumerate(mass)
    )
    return math.fsum(mass), energy


def flux(folder, phase, enthalpy):
    """Sum signed mass and advective energy rates through the 25-face end patches."""
    mass = energy = 0.0
    for patch in ("inlet", "outlet"):
        rates = field(folder, "alphaRhoPhi" + phase, 25, 1, patch, False)
        p = field(folder, "p", 25, 1, patch, False)
        t = field(folder, "T" + phase, 25, 1, patch, False)
        u = field(folder, "U" + phase, 25, 3, patch, False)
        mass += math.fsum(rates)
        energy += math.fsum(
            rate
            * (enthalpy(p[i], t[i]) + 0.5 * sum(v * v for v in u[3 * i : 3 * i + 3]))
            for i, rate in enumerate(rates)
        )
    return mass, energy


def audit(case):
    """Use every Euler step for open boundaries. Never extrapolate one final rate."""
    phases, count = check(case)
    energy_change = 0.0
    for phase in phases:
        path = case / "constant" / ("physicalProperties" + phase)
        rho, hs = table(path, "rho"), table(path, "hs")
        m0, e0 = inventory(case / "0", phase, count, rho, hs)
        m1, e1 = inventory(case / "0.001", phase, count, rho, hs)
        dm, de = m1 - m0, e1 - e0
        print(
            f"{case.name}{phase} initial kg={m0:.12g} delta kg={dm:.9g} delta J={de:.9g}"
        )
        if phase:
            rates = [flux(case / f"{i / 10000:g}", phase, hs) for i in range(1, 11)]
            dm += math.fsum(r[0] for r in rates) / 10000
            de += math.fsum(r[1] for r in rates) / 10000
        print(f"Signed mass residual / initial mass = {dm / m0:.8g}")
        if not phase and abs(dm / m0) > 1e-6:
            raise ValueError("Closed cavity mass drift exceeds 1 ppm")
        energy_change += de
    print(f"Energy change plus net advective export [J] = {energy_change:.9g}")


if __name__ == "__main__":
    audit(Path(sys.argv[1]))
