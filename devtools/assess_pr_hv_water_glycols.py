"""Screen staged ordinary-PR/HV glycol-water fits; never updates INTER.csv.

Only Chouireb2018 is calibration. Mostafazadeh2009 and Aniya2015 remain
reserved source families. Native-current-head and primary-image admission
remain pending. This independent model is not a new NeqSim formulation.
"""

import argparse
import csv
import itertools
import json
import math
from pathlib import Path

import numpy as np
from scipy.optimize import brentq, least_squares

ROOT = Path(__file__).resolve().parents[1]
FIXTURE = (
    ROOT
    / "neqsim-process/src/test/resources/neqsim/thermo/mixingrule/pr-hv-water-fit"
)
PURE = {
    r["NAME"]: (float(r["TC"]) + 273.15, float(r["PC"]), float(r["ACSFACT"]))
    for r in csv.DictReader(
        (ROOT / "neqsim-thermo/src/main/resources/data/COMP.csv").open()
    )
}
PAIRS = {
    r["COMP1"]: r
    for r in csv.DictReader(
        (ROOT / "neqsim-thermo/src/main/resources/data/INTER.csv").open()
    )
    if r["COMP2"] == "water" and r["COMP1"] in ("TEG", "DEG")
}
LITERAL = json.loads((FIXTURE / "calibration.json").read_text())["tables"]


def baseline_pair(row):
    """Reject unhandled selected or temperature-dependent tuples before fitting."""
    selected = [
        (row.get(key) or "").strip()
        for key in (
            "HVTYPE_PR",
            "HVALPHA_PR",
            "HVGIJ_PR",
            "HVGJI_PR",
            "HVGIJT_PR",
            "HVGJIT_PR",
        )
    ]
    if any(selected):
        raise ValueError(
            "PR-specific tuple present: explicitly rebaseline this staged zero-DT "
            "screen before using its shared-tuple comparison"
        )
    if row["HVTYPE"] != "HV":
        raise ValueError("This screen requires an explicitly selected HV pair")
    values = [
        float(row[key]) for key in ("HVALPHA", "HVGIJ", "HVGJI", "HVGIJT", "HVGJIT")
    ]
    if not all(math.isfinite(value) for value in values):
        raise ValueError("Baseline tuple must contain finite values")
    if values[3:] != [0.0, 0.0]:
        raise ValueError("This staged screen requires zero baseline DT values")
    return values[0], np.array(values[1:3])


def bubble_temperature(t, p, x, pure, params, alpha):
    """Return the nearest distinct-root bubble solution on the declared scan."""

    def equation(tt):
        return residual(tt, p, x, pure, params, alpha)[0]

    trials = []
    for tt in np.linspace(280, 600, 81):
        try:
            trials.append((tt, equation(tt)))
        except ValueError:
            continue
    roots = []
    for (ta, fa), (tb, fb) in itertools.pairwise(trials):
        if fa * fb < 0 and tb - ta < 5:
            try:
                roots.append(brentq(equation, ta, tb, xtol=1e-9))
            except ValueError:
                continue
    if not roots:
        raise ValueError("No distinct-root bracket in 280-600 K")
    return min(roots, key=lambda value: abs(value - t))


def extensive(n, t, pure, params, alpha):
    total = sum(n)
    x = n / total
    aa, bb = [], []
    for tc, pc, w in pure:
        m = 0.37464 + 1.54226 * w - 0.26992 * w * w
        aa.append(0.45724333333 * tc * tc / pc * (1 + m * (1 - np.sqrt(t / tc))) ** 2)
        bb.append(0.077803333 * tc / pc)
    aa, bb = np.array(aa), np.array(bb)
    tau = np.array([[0.0, params[0] / t], [params[1] / t, 0.0]])
    ge = 0.0
    for j in range(2):
        weights = x * bb * np.exp(-alpha * tau[:, j])
        ge += x[j] * np.sum(weights * tau[:, j]) / np.sum(weights)
    b = np.sum(x * bb)
    lam = np.log((2 + np.sqrt(2)) / (2 - np.sqrt(2))) / (2 * np.sqrt(2))
    return total * total * b * (np.sum(x * aa / bb) - t * ge / lam), b, bb


def phi(x, t, p, pure, params, alpha, gas):
    n = np.asarray(x, dtype=float)
    a, b, bb = extensive(n, t, pure, params, alpha)
    derivative = []
    for i in range(2):
        perturb = n.astype(complex)
        perturb[i] += 1e-24j
        derivative.append(extensive(perturb, t, pure, params, alpha)[0].imag / 1e-24)
    A, B = a * p / t**2, b * p / t
    zs = np.roots([1, B - 1, A - 2 * B - 3 * B * B, -A * B + B * B + B**3])
    zs = sorted(z.real for z in zs if abs(z.imag) < 1e-8 and z.real > B)
    if not zs:
        raise ValueError("No cubic root")
    z = zs[-1] if gas else zs[0]
    factor = (
        A
        / (2 * np.sqrt(2) * B)
        * np.log((z + (1 + np.sqrt(2)) * B) / (z + (1 - np.sqrt(2)) * B))
    )
    return (
        bb / b * (z - 1) - np.log(z - B) - factor * (np.array(derivative) / a - bb / b),
        z,
    )


def residual(t, p, xw, pure, params, alpha):
    x = np.array([1 - xw, xw])
    liquid, zl = phi(x, t, p, pure, params, alpha, False)
    y = np.array([0.001, 0.999])
    for _ in range(30):
        vapor, zv = phi(y, t, p, pure, params, alpha, True)
        k = np.exp(np.clip(liquid - vapor, -200, 200))
        s = np.dot(x, k)
        yn = x * k / s
        if np.max(abs(np.log(yn / y))) < 1e-12:
            y = yn
            break
        y = yn
    else:
        raise ValueError("Vapor iteration failed")
    if zv - zl < 1e-4:
        raise ValueError("Trivial equal roots")
    return math.log(s), float(y[0])


def run(name, output):
    pure = [PURE[name], PURE["water"]]
    alpha, base = baseline_pair(PAIRS[name])
    data = [(p, x, t) for p, xs, ts in LITERAL[name] for x, t in zip(xs, ts)]

    def objective(params):
        try:
            return np.array(
                [residual(t, p, x, pure, params, alpha)[0] / 0.035 for p, x, t in data]
            )
        except (ValueError, FloatingPointError):
            return np.full(len(data), 1000.0)

    fits = []
    for start in [base, [0.0, 0.0], [1000.0, -1000.0], [-1000.0, 1000.0]]:
        f = least_squares(
            objective, start, bounds=(-8000, 8000), diff_step=1e-4, max_nfev=180
        )
        fits.append(f)
    fit = min(fits, key=lambda f: np.dot(f.fun, f.fun))
    svals = np.linalg.svd(fit.jac, compute_uv=False)
    results = []
    for model, params in [("shipped", base), ("two_D_candidate", fit.x)]:
        errors = []
        for p, x, t in data:
            try:
                root = bubble_temperature(t, p, x, pure, params, alpha)
                _, glycol_vapor = residual(root, p, x, pure, params, alpha)
                liquid_composition = np.array([1 - x, x])
                vapor_composition = np.array([glycol_vapor, 1 - glycol_vapor])
                liquid_phi, _ = phi(
                    liquid_composition, root, p, pure, params, alpha, False
                )
                vapor_phi, _ = phi(
                    vapor_composition, root, p, pure, params, alpha, True
                )
                fugacity_residual = float(
                    np.max(
                        abs(
                            np.log(liquid_composition / vapor_composition)
                            + liquid_phi
                            - vapor_phi
                        )
                    )
                )
                if not math.isfinite(fugacity_residual) or fugacity_residual > 1e-8:
                    raise ValueError("Bubble component fugacity closure failed")
                error = root - t
                errors.append(error)
                results.append(
                    {
                        "model": model,
                        "p_bar": p,
                        "x_water": x,
                        "t_measured": t,
                        "t_predicted": root,
                        "error_K": error,
                        "vapor_glycol_mole_fraction": glycol_vapor,
                        "max_log_fugacity_residual": fugacity_residual,
                        "max_composition_sum_residual": float(
                            max(
                                abs(sum(liquid_composition) - 1),
                                abs(sum(vapor_composition) - 1),
                            )
                        ),
                    }
                )
            except ValueError:
                results.append(
                    {
                        "model": model,
                        "p_bar": p,
                        "x_water": x,
                        "t_measured": t,
                        "failure": True,
                    }
                )
        print(
            json.dumps(
                {
                    "pair": name,
                    "model": model,
                    "n": len(errors),
                    "failures": len(data) - len(errors),
                    "MAE_K": float(np.mean(np.abs(errors))),
                    "bias_K": float(np.mean(errors)),
                }
            ),
            flush=True,
        )
    report = {
        "pair": name,
        "pure": pure,
        "alpha_fixed": alpha,
        "DT_fixed": [0, 0],
        "bounds_D_K": [-8000, 8000],
        "fit_D_K": fit.x.tolist(),
        "singular_values": svals.tolist(),
        "multistart_cost": [float(np.dot(f.fun, f.fun)) for f in fits],
        "calibration_source": "Chouireb2018 SI S2/S3",
        "reserved_source_families": ["Mostafazadeh2009", "Aniya2015"],
        "qualification": "EXPLORATORY; no native-current-head, primary-image or independent-holdout acceptance",
        "pointwise": results,
    }
    (output / (name + "-screen.json")).write_text(
        json.dumps(report, indent=2, allow_nan=False)
    )
    print(json.dumps({k: v for k, v in report.items() if k != "pointwise"}), flush=True)


def main():
    """Write only to an explicit output directory outside the source fixture."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    destination = args.output.resolve()
    if destination == FIXTURE or FIXTURE in destination.parents:
        parser.error("Output must be outside the read-only fixture")
    destination.mkdir(parents=True, exist_ok=True)
    for name in ["TEG", "DEG"]:
        run(name, destination)


if __name__ == "__main__":
    main()
