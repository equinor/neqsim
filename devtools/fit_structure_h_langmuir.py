"""Fit ternary sH large-cage constants and score independent four-phase measurements.

Run with Python 3 from any directory. Inputs, units and provenance are documented
in docs/thermo/structure_h_parameter_qualification.md. No network or packages required.
"""

import csv
import math
from collections import defaultdict
from pathlib import Path
from statistics import mean

DATA = Path(__file__).resolve().parents[1] / "neqsim-process/src/test/resources/data/chemistry_benchmarks/structure_h_methane_promoters.csv"
# Critical T (K), critical P (bar), acentric factor from NeqSim COMP.
PROPERTIES = {
    "methane": (190.56, 45.99, 0.0115),
    "M-cy-C6": (572.19, 34.714, 0.235),
    "22-dim-C4": (488.78, 30.80, 0.2339),
    "i-pentane": (460.43, 33.812, 0.2275),
}
R = 8.314462618


def linear_fit(xs, ys):
    xm, ym = mean(xs), mean(ys)
    slope = sum((x - xm) * (y - ym) for x, y in zip(xs, ys)) / sum((x - xm) ** 2 for x in xs)
    return ym - slope * xm, slope


def methane_constant(t, radius):
    """Midpoint quadrature in angstroms; convert the integral to inverse bar."""
    sigma, core, epsilon = 3.14, 0.383, 155.593
    step = (radius - core) / 384
    integral = 0.0
    for i in range(384):
        r = (i + 0.5) * step

        def delta(n):
            return ((1 - (r + core) / radius) ** -n - (1 + (r - core) / radius) ** -n) / n

        repulsion = (sigma / radius) ** 12 * (delta(10) + core / radius * delta(11))
        attraction = (sigma / radius) ** 6 * (delta(4) + core / radius * delta(5))
        potential_k = 40 * epsilon * radius / r * (repulsion - attraction)
        integral += math.exp(-potential_k / t) * r * r
    return 4 * math.pi * integral * step * 1e-25 / (1.380649e-23 * t)


def fugacity_coefficients(t, p, methane_fraction, promoter, vapor):
    """Peng-Robinson, classical mixing with zero binary interaction, on a dry binary basis."""
    fractions = [methane_fraction, 1 - methane_fraction]
    a, b = [], []
    for name in ("methane", promoter):
        tc, pc, w = PROPERTIES[name]
        kappa = 0.37464 + 1.54226 * w - 0.26992 * w * w
        a.append(0.45724 * tc * tc / pc * (1 + kappa * (1 - math.sqrt(t / tc))) ** 2)
        b.append(0.07780 * tc / pc)
    am = sum(x * math.sqrt(ai) for x, ai in zip(fractions, a)) ** 2
    bm = sum(x * bi for x, bi in zip(fractions, b))
    aa, bb = am * p / t**2, bm * p / t
    u, v, w = bb - 1, aa - 3 * bb**2 - 2 * bb, -aa * bb + bb**2 + bb**3
    cp, cq = v - u**2 / 3, 2 * u**3 / 27 - u * v / 3 + w
    discriminant = cq**2 / 4 + cp**3 / 27
    if discriminant >= 0:
        parts = [-cq / 2 + math.sqrt(discriminant), -cq / 2 - math.sqrt(discriminant)]
        z = sum(math.copysign(abs(part) ** (1 / 3), part) for part in parts) - u / 3
    else:
        angle = math.acos(max(-1, min(1, -cq / (2 * math.sqrt(-cp**3 / 27)))))
        roots = [2 * math.sqrt(-cp / 3) * math.cos((angle + 2 * math.pi * j) / 3) - u / 3 for j in range(3)]
        z = (max if vapor else min)(value for value in roots if value > bb)
    sqrt2 = math.sqrt(2)
    log_ratio = math.log((z + (1 + sqrt2) * bb) / (z + (1 - sqrt2) * bb))
    return [math.exp(bi / bm * (z - 1) - math.log(z - bb)
                     - aa / (2 * sqrt2 * bb) * (2 * math.sqrt(ai / am) - bi / bm) * log_ratio)
            for ai, bi in zip(a, b)]


def guest_fugacities(t, p, promoter):
    x, y = 0.14, 0.99
    for _ in range(100):
        liquid = fugacity_coefficients(t, p, x, promoter, False)
        gas = fugacity_coefficients(t, p, y, promoter, True)
        k1, k2 = [l / g for l, g in zip(liquid, gas)]
        new_x = (1 - k2) / (k1 - k2)
        new_y = k1 * new_x
        if not 0 <= new_x < new_y <= 1:
            raise ValueError("Dry binary split left its two-phase region")
        if abs(new_x - x) + abs(new_y - y) < 1e-13:
            return new_y * gas[0] * p, (1 - new_y) * gas[1] * p
        x, y = new_x, new_y
    raise ValueError("Dry binary split did not converge")


def coefficient(params, t):
    return math.exp(params[0] + params[1] * (1 / t - 1 / 280))


def host_minus_helper(t, p, methane, helper):
    empty = 914.38 / (R * 273.15) + (846.57 - 6009.5) / R * (1 / t - 1 / 273.15) + 5.451e-6 * p * 1e5 / (R * t)
    return empty - sum(n * math.log1p(coefficient(h, t) * methane) for n, h in zip((3, 2), helper)) / 34


def fit_promoter(rows, name, helper):
    xs, ys = [], []
    for t, p in rows:
        methane, promoter = guest_fugacities(t, p, name)
        product = math.expm1(34 * host_minus_helper(t, p, methane, helper))
        xs.append(1 / t - 1 / 280)
        ys.append(math.log(product / promoter))
    return linear_fit(xs, ys)


def predict(t, lower, upper, name, helper, large):
    def residual(p):
        methane, promoter = guest_fugacities(t, p, name)
        return host_minus_helper(t, p, methane, helper) - math.log1p(coefficient(large, t) * promoter) / 34

    if residual(lower) * residual(upper) > 0:
        raise ValueError("Pressure interval does not bracket a root")
    for _ in range(60):
        mid = (lower + upper) / 2
        if residual(mid) > 0:
            lower = mid
        else:
            upper = mid
    return (lower + upper) / 2


def main():
    temperatures = range(265, 302)
    helper = [linear_fit([1 / t - 1 / 280 for t in temperatures],
                         [math.log(methane_constant(t, radius)) for t in temperatures])
              for radius in (3.91, 4.06)]
    print("Methane small and medium (log C280, B/K):", helper)
    data = defaultdict(lambda: defaultdict(list))
    with DATA.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream):
            data[row["promoter"]][row["role"]].append((float(row["temperature_K"]), 10 * float(row["pressure_MPa"])))
    for name, groups in data.items():
        large = fit_promoter(groups["fit"], name, helper)
        print(name, "large (log C280, B/K):", large)
        for role, rows in groups.items():
            errors = [100 * abs(predict(t, 0.6 * p, 1.42 * p, name, helper, large) / p - 1) for t, p in rows]
            print(f"  {role}: n={len(rows)}, pressure AARD={mean(errors):.3f}%, max={max(errors):.3f}%")
        loo = []
        for i, (t, p) in enumerate(groups["fit"]):
            rest = groups["fit"][:i] + groups["fit"][i + 1:]
            pars = fit_promoter(rest, name, helper)
            loo.append(100 * abs(predict(t, 0.6 * p, 1.42 * p, name, helper, pars) / p - 1))
        print(f"  leave-one-out pressure AARD={mean(loo):.3f}%")


if __name__ == "__main__":
    main()
