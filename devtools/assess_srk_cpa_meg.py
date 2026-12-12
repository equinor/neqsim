"""Assess the SRK-CPA water/MEG pair against pure water + MEG data and methane hydrates.

The shipped pair (INTER row 7227, #5629) was fitted with the ASHRAE freezing table, which describes inhibited
ethylene glycol coolant. This script refits the pair to pure water + MEG data only and compares it with the shipped
pair and with the original symmetric pair:

* Cordray et al. (1996), Table 1: 13 ice-line freezing points, 10-58.7 mass% MEG;
* Fujita and Kikuchi (1989) total pressures, 20-51 mass% MEG, 263-333 K, converted to water-activity errors by
  removing the SRK-CPA pure-water vapour-pressure error;
* Kamihama et al. (2012) bubble temperatures at 101.3 kPa (376-463 K);
* Lancia et al. (1996) bubble pressures at 98-122 degC (second fit only).

``--refit`` reproduces two fits: the two composition limits, each with its own temperature coefficient, fitted to
the first three groups, and the two constant limits fitted to all four groups. No hydrate measurement enters any
fit. Methane hydrate temperatures (the 61 points of #5608 and 25 Semenov et al. 2023 points) and methane-water-MEG
phase compositions (Kruger 2018, Folas 2007) are evaluated for every pair.
"""

import argparse
import csv
import hashlib
import math
import os
import tempfile
from pathlib import Path

import jpype

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "src/test/resources"
MIXINGRULE = RESOURCES / "neqsim/thermo/mixingrule"
INTER = ROOT / "src/main/resources/data/INTER.csv"
ISSUE_SHA256 = "9be168416004d3d4ff4c8023ef82f7b7b307255890724beca30a43fb1855937f"
MW_WATER = 0.01801528
MW_MEG = 0.06206784
# (water-rich limit, MEG-rich limit, water-rich T coefficient, MEG-rich T coefficient); None = shared cpakijT_SRK.
PREVIOUS_PAIR = (-0.115, -0.115, None, None)
# Fits to pure water + MEG data only (6 December 2026); reproduced by --refit.
PURE_BINARY_FIT = (-0.15863, -0.041543, 0.00017367, -0.00027145)
PURE_BINARY_WITH_LANCIA_FIT = (-0.12272, -0.15485, None, None)
SIGMA_LANCIA = 0.04
# ASHRAE Handbook 2017, Fundamentals, chapter 31, Table 4: inhibited ethylene glycol (mass fraction, degC).
ASHRAE_INHIBITED = (
    (0.10, -3.2),
    (0.20, -7.8),
    (0.30, -14.1),
    (0.40, -22.3),
    (0.50, -33.8),
    (0.60, -48.3),
)
# Nominal uncertainties that scale each group's residuals in the fit.
SIGMA_FREEZING_K = 0.5
SIGMA_ACTIVITY = 0.015
SIGMA_BOILING_K = 1.0


def read_csv(path):
    with Path(path).open(newline="", encoding="utf-8") as stream:
        return list(csv.DictReader(stream))


class Pair:
    """Loads a trial water-MEG pair by replacing the INTER table of the running database."""

    def __init__(self):
        self.lines = INTER.read_text(encoding="utf-8").splitlines()
        self.columns = {name: i for i, name in enumerate(self.lines[0].split(","))}
        self.path = Path(tempfile.gettempdir()) / f"neqsim_inter_meg_{os.getpid()}.csv"
        self.current = None

    def set(self, water_rich, meg_rich, water_rich_t=None, meg_rich_t=None):
        pair = (float(water_rich), float(meg_rich), water_rich_t, meg_rich_t)
        if pair == self.current:
            return
        out = []
        for line in self.lines:
            if line.startswith("7227,water,MEG,"):
                fields = line.split(",")
                fields += [""] * (len(self.columns) - len(fields))
                fields[self.columns["cpakijx_SRK"]] = repr(pair[0])
                fields[self.columns["cpakjix_SRK"]] = repr(pair[1])
                for column, value in (
                    ("cpakijxT_SRK", pair[2]),
                    ("cpakjixT_SRK", pair[3]),
                ):
                    fields[self.columns[column]] = (
                        "" if value is None else repr(float(value))
                    )
                line = ",".join(fields)
            out.append(line)
        self.path.write_text("\n".join(out) + "\n", encoding="utf-8")
        jpype.JClass("neqsim.util.database.NeqSimDataBase").replaceTable(
            "INTER", str(self.path)
        )
        self.current = pair

    def restore(self):
        jpype.JClass("neqsim.util.database.NeqSimDataBase").replaceTable(
            "INTER", str(INTER)
        )
        self.current = None


def aqueous(water_kg, meg_kg):
    return {"water": water_kg / MW_WATER, "MEG": meg_kg / MW_MEG}


def fluid(temperature, pressure, amounts):
    system = jpype.JClass("neqsim.thermo.system.SystemSrkCPAstatoil")(
        temperature, pressure
    )
    for name, amount in amounts.items():
        if amount:
            system.addComponent(name, amount)
    system.setMixingRule(10)
    return system


def operations(system):
    return jpype.JClass("neqsim.thermodynamicoperations.ThermodynamicOperations")(
        system
    )


def freezing_point(w, guess):
    system = fluid(guess, 1.01325, aqueous(1 - w, w))
    system.setMultiPhaseCheck(True)
    system.setSolidPhaseCheck("water")
    result = operations(system).freezingPointTemperatureFlashResult()
    if not result.isConverged():
        raise ValueError(f"Unconverged freezing flash at {w} mass fraction MEG")
    return result.getTemperature("K")


def reference_water_vapour_pressure(temperature):
    """Liquid water, Pa: IAPWS (1992) above 273.16 K, Murphy and Koop (2005) eq. 10 below."""
    t = temperature
    if t < 273.16:
        return math.exp(
            54.842763
            - 6763.22 / t
            - 4.210 * math.log(t)
            + 0.000367 * t
            + math.tanh(0.0415 * (t - 218.8))
            * (53.878 - 1331.22 / t - 9.44523 * math.log(t) + 0.014025 * t)
        )
    tau = 1 - t / 647.096
    a = (-7.85951783, 1.84408259, -11.7866497, 22.6807411, -15.9618719, 1.80122502)
    exponents = (1, 1.5, 3, 3.5, 4, 7.5)
    return 22.064e6 * math.exp(
        647.096 / t * sum(c * tau**e for c, e in zip(a, exponents))
    )


_MODEL_PSAT = {}


def model_water_vapour_pressure(temperature):
    """SRK-CPA pure-water vapour pressure, Pa, from equal liquid and vapour fugacity."""
    if temperature not in _MODEL_PSAT:
        phase_type = jpype.JClass("neqsim.thermo.phase.PhaseType")

        def phi(p, kind):
            system = fluid(temperature, p, {"water": 1.0})
            system.init(0)
            system.setPhaseType(0, kind)
            system.init(1)
            return system.getPhase(0).getComponent(0).getFugacityCoefficient()

        p = reference_water_vapour_pressure(temperature) / 1e5
        for _ in range(60):
            new = p * phi(p, phase_type.LIQUID) / phi(p, phase_type.GAS)
            converged = abs(new / p - 1) < 1e-11
            p = new
            if converged:
                break
        _MODEL_PSAT[temperature] = p * 1e5
    return _MODEL_PSAT[temperature]


def total_pressure(w, temperature):
    system = fluid(temperature, 0.01, aqueous(1 - w, w))
    ops = operations(system)
    ops.bubblePointPressureFlash()
    ops.bubblePointPressureFlash()
    return system.getPressure()


def activity_error(w, temperature, observed_bar):
    """ln(calculated/measured water activity) from a total pressure dominated by water."""
    calculated = total_pressure(w, temperature)
    pure = model_water_vapour_pressure(temperature) / reference_water_vapour_pressure(
        temperature
    )
    return math.log(calculated / observed_bar) - math.log(pure)


def bubble_temperature(x_water, pressure, guess):
    system = fluid(guess, pressure, {"water": x_water, "MEG": 1 - x_water})
    operations(system).bubblePointTemperatureFlash()
    return system.getTemperature()


def hydrate_temperature(temperature, pressure, amounts):
    system = fluid(temperature, pressure, amounts)
    system.setMultiPhaseCheck(True)
    system.setHydrateCheck(True)
    result = operations(system).hydrateFormationTemperatureWithDiagnostics()
    if not result.isConverged():
        raise ValueError(f"Unconverged hydrate temperature at {pressure} bara")
    return result.getTemperature()


def cordray():
    for row in read_csv(MIXINGRULE / "cpa-meg-water/cordray-1996-ice-line.csv"):
        yield (
            float(row["meg_mass_percent"]) / 100,
            273.15 + float(row["freezing_point_C"]),
        )


def lancia():
    for row in read_csv(MIXINGRULE / "cpa-meg-water/lancia-1996.csv"):
        yield (
            273.15 + float(row["T_C"]),
            float(row["P_kPa"]) / 100,
            float(row["x_water"]),
            float(row["y_water"]),
        )


def bubble_pressure(x_water, temperature, guess):
    system = fluid(temperature, guess, {"water": x_water, "MEG": 1 - x_water})
    operations(system).bubblePointPressureFlash()
    return system.getPressure(), system.getPhase("gas").getComponent("MEG").getx()


def fujita():
    for row in read_csv(MIXINGRULE / "hv-meg-aqueous/fujita-1989.csv"):
        w = float(row["MEG_mass_percent"]) / 100
        if w > 0:
            yield w, 273.15 + float(row["t_degC"]), float(row["p_Torr"]) * 1.01325 / 760


def kamihama():
    for row in read_csv(MIXINGRULE / "cpa-meg-water/kamihama-2012.csv"):
        yield float(row["x_water"]), float(row["P_kPa"]) / 100, float(row["T_K"])


def issue_cases(path):
    if hashlib.sha256(Path(path).read_bytes()).hexdigest() != ISSUE_SHA256:
        raise ValueError(
            "Use the pinned 61-row methane-water-MEG.csv linked in the hydrate guide."
        )
    for row in read_csv(path):
        w = float(row["inhibitor_wt_frac"])
        yield (
            row["reference"],
            w,
            float(row["temperature_K"]),
            float(row["pressure_bar"]),
            {"methane": 5.0, **aqueous(1 - w, w)},
        )


def semenov_cases():
    charges = {
        r["sample"]: r
        for r in read_csv(RESOURCES / "data/hydrate/semenov_2023_charges.csv")
    }
    for row in read_csv(ROOT / "docs/thermo/data/semenov_2023_srk_cpa.csv"):
        if row["component"] != "MEG" or float(row["methane_factor"]) != 1.0:
            continue
        charge = charges[row["sample"]]
        water, meg = (
            float(charge["water_g"]) / 1000,
            float(charge["inhibitor_g"]) / 1000,
        )
        observed = float(row["calculated_K"]) - float(row["residual_K"])
        yield (
            f"Semenov2023 {row['sample']}",
            meg / (water + meg),
            observed,
            10 * float(row["pressure_MPa_abs"]),
            {"methane": float(row["methane_mol"]), **aqueous(water, meg)},
        )


def partition_cases():
    q = MIXINGRULE / "hv-meg-qualification"
    for row in read_csv(q / "kruger-2018.csv"):
        amounts = {
            "MEG": float(row["z1"]),
            "water": float(row["z2"]),
            "methane": float(row["z3"]),
        }
        ends = [
            ("gas", "water", 1e-6 * float(row["y2_ppm"])),
            ("aqueous", "methane", float(row["x3"])),
        ]
        if row["y1_ppm"] != "-":
            ends.append(("gas", "MEG", 1e-6 * float(row["y1_ppm"])))
        yield "Kruger2018", float(row["T_K"]), 10 * float(row["p_MPa"]), amounts, ends
    for row in read_csv(q / "folas-2007-ternary.csv"):
        x, m, y, v = (float(row[k]) for k in ("xMEG", "xMethane", "yMEG", "yWater"))
        amounts = {
            "MEG": (x + y) / 2,
            "water": (1 - x - m + v) / 2,
            "methane": (m + 1 - y - v) / 2,
        }
        yield (
            "Folas2007",
            float(row["T_K"]),
            float(row["P_kPa"]) / 100,
            amounts,
            [("gas", "MEG", y), ("gas", "water", v), ("aqueous", "methane", m)],
        )


def fit(pair, with_lancia):
    """Refit the pair. Without Lancia: four coordinates; with Lancia: two constant limits."""
    import numpy as np
    from scipy.optimize import least_squares

    cordray_rows = list(cordray())
    fujita_rows = list(fujita())
    boiling_rows = list(kamihama())
    lancia_rows = list(lancia())
    t0 = 273.15

    def database_values(x):
        if with_lancia:
            return x[0], x[1], None, None
        # Both limits at 273.15 K, then their temperature coefficients.
        return x[0] - t0 * x[2], x[1] - t0 * x[3], x[2], x[3]

    def residual(x):
        pair.set(*database_values(x))
        groups = [
            [(freezing_point(w, t) - t) / SIGMA_FREEZING_K for w, t in cordray_rows],
            [activity_error(w, t, p) / SIGMA_ACTIVITY for w, t, p in fujita_rows],
            [
                (bubble_temperature(xw, p, t) - t) / SIGMA_BOILING_K
                for xw, p, t in boiling_rows
            ],
        ]
        if with_lancia:
            groups.append(
                [
                    math.log(bubble_pressure(xw, t, p)[0] / p) / SIGMA_LANCIA
                    for t, p, xw, yw in lancia_rows
                ]
            )
        return np.concatenate([np.array(g) / math.sqrt(len(g)) for g in groups])

    steps = (2e-4, 2e-4) if with_lancia else (2e-4, 2e-4, 2e-6, 2e-6)
    start = [-0.115, -0.115] if with_lancia else [-0.115, -0.115, 0.0, 0.0]
    scale = [0.01, 0.01] if with_lancia else [0.01, 0.01, 1e-4, 1e-4]

    def jacobian(x):
        columns = []
        for i, h in enumerate(steps):
            step = np.zeros(len(steps))
            step[i] = h
            columns.append((residual(x + step) - residual(x - step)) / (2 * h))
        return np.column_stack(columns)

    result = least_squares(
        residual, np.array(start), jac=jacobian, x_scale=scale, xtol=1e-7, ftol=1e-9
    )
    if not result.success:
        raise ValueError(result.message)
    return database_values(result.x)


def observations(pair, label, values, issue_path):
    pair.set(*values)
    for w, t in cordray():
        yield (
            label,
            "Cordray1996",
            "freezing_T",
            "K",
            w,
            t,
            1.01325,
            t,
            freezing_point(w, t),
        )
    for t, p, xw, yw in lancia():
        w = (1 - xw) * MW_MEG / ((1 - xw) * MW_MEG + xw * MW_WATER)
        calculated_p, vapour_meg = bubble_pressure(xw, t, p)
        yield (
            label,
            "Lancia1996",
            "bubble_P_rel",
            "1",
            w,
            t,
            p,
            0.0,
            calculated_p / p - 1,
        )
        yield (label, "Lancia1996", "vapour_MEG", "1", w, t, p, 1 - yw, vapour_meg)
    for w, t in ASHRAE_INHIBITED:
        observed = 273.15 + t
        yield (
            label,
            "ASHRAE_inhibited",
            "freezing_T",
            "K",
            w,
            observed,
            1.01325,
            observed,
            freezing_point(w, observed),
        )
    for w, t, p in fujita():
        yield (
            label,
            "Fujita1989",
            "ln_water_activity_error",
            "1",
            w,
            t,
            p,
            0.0,
            activity_error(w, t, p),
        )
    for xw, p, t in kamihama():
        w = (1 - xw) * MW_MEG / ((1 - xw) * MW_MEG + xw * MW_WATER)
        yield (
            label,
            "Kamihama2012",
            "bubble_T",
            "K",
            w,
            t,
            p,
            t,
            bubble_temperature(xw, p, t),
        )
    for source, w, t, p, amounts in issue_cases(issue_path):
        yield (
            label,
            source,
            "hydrate_T",
            "K",
            w,
            t,
            p,
            t,
            hydrate_temperature(t, p, amounts),
        )
    for source, w, t, p, amounts in semenov_cases():
        yield (
            label,
            source,
            "hydrate_T",
            "K",
            w,
            t,
            p,
            t,
            hydrate_temperature(t, p, amounts),
        )
    for source, t, p, amounts, ends in partition_cases():
        system = fluid(t, p, amounts)
        system.setMultiPhaseCheck(True)
        operations(system).TPflash()
        for phase, species, observed in ends:
            calculated = system.getPhase(phase).getComponent(species).getx()
            yield (
                label,
                source,
                f"{phase}_{species}",
                "mole_fraction",
                None,
                t,
                p,
                observed,
                calculated,
            )


def teg_bubble_summary():
    """Water + TEG bubble temperatures at 85 kPa: SRK-CPA and ion-free electrolyte CPA, split by composition."""
    rows = read_csv(MIXINGRULE / "cpa-meg-water/mostafazadeh-2009-teg-water-85kPa.csv")
    for name in ("SystemSrkCPAstatoil", "SystemElectrolyteCPAstatoil"):
        errors = {"x_water < 0.3": [], "x_water >= 0.3": []}
        for row in rows:
            x, t = float(row["x_water"]), float(row["T_K"])
            system = jpype.JClass(f"neqsim.thermo.system.{name}")(
                t, float(row["P_kPa"]) / 100
            )
            system.addComponent("water", x)
            system.addComponent("TEG", 1 - x)
            system.setMixingRule(10)
            operations(system).bubblePointTemperatureFlash()
            key = "x_water < 0.3" if x < 0.3 else "x_water >= 0.3"
            errors[key].append(system.getTemperature() - t)
        for key, values in errors.items():
            mae = sum(abs(v) for v in values) / len(values)
            print(
                f"TEG-water 85 kPa {name:28s} {key:15s} n={len(values):2d} mean abs {mae:.3f} K"
            )


# A refit must reproduce the stored coefficients within these absolute tolerances. The stored limits and
# temperature coefficients are rounded to five significant digits.
REFIT_TOLERANCE_LIMIT = 5e-5
REFIT_TOLERANCE_COEFFICIENT = 5e-8


def check_reproduces(name, fitted, stored, names):
    """Stop if a refit does not reproduce the stored coefficients within the stated tolerances."""
    for n, f, s in zip(names, fitted, stored):
        if f is None or s is None:
            if f is not s:
                raise SystemExit(f"{name}: {n} fitted {f}, stored {s}")
            continue
        tolerance = (
            REFIT_TOLERANCE_COEFFICIENT
            if n.endswith("T_SRK")
            else REFIT_TOLERANCE_LIMIT
        )
        if abs(f - s) > tolerance:
            raise SystemExit(
                f"{name}: {n} fitted {f:.8g} differs from stored {s:.8g} by more than {tolerance:g}"
            )
    print(f"{name}: reproduces the stored coefficients")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--classpath", required=True, help="NeqSim classes and dependencies"
    )
    parser.add_argument("--issue-data", required=True, type=Path)
    parser.add_argument(
        "--output", required=True, type=Path, help="Per-observation comparison CSV"
    )
    parser.add_argument(
        "--refit", action="store_true", help="Also reproduce the fit (requires SciPy)"
    )
    parser.add_argument(
        "--teg",
        action="store_true",
        help="Also compare water + TEG bubble temperatures (SRK-CPA, e-CPA)",
    )
    args = parser.parse_args()
    jpype.startJVM(classpath=args.classpath.split(os.pathsep), convertStrings=True)
    pair = Pair()
    columns = dict(
        zip(
            pair.lines[0].split(","),
            next(
                line for line in pair.lines if line.startswith("7227,water,MEG,")
            ).split(","),
        )
    )
    names = ("cpakijx_SRK", "cpakjix_SRK", "cpakijxT_SRK", "cpakjixT_SRK")
    database = tuple(
        float(columns[n]) if columns.get(n, "").strip() else None for n in names
    )
    print("Database pair: " + ", ".join(f"{n} {v}" for n, v in zip(names, database)))
    pure_binary, pure_binary_lancia = PURE_BINARY_FIT, PURE_BINARY_WITH_LANCIA_FIT
    if args.refit:
        refits = {}
        for name, with_lancia, stored in (
            ("pure-binary fit", False, PURE_BINARY_FIT),
            ("pure-binary fit with Lancia", True, PURE_BINARY_WITH_LANCIA_FIT),
        ):
            fitted = fit(pair, with_lancia)
            print(
                f"{name}: "
                + ", ".join(
                    f"{n} {v:.6g}" for n, v in zip(names, fitted) if v is not None
                )
            )
            check_reproduces(name, fitted, stored, names)
            refits[with_lancia] = fitted
        # Evaluate the pairs just fitted, not the stored constants.
        pure_binary, pure_binary_lancia = refits[False], refits[True]
    rows = list(observations(pair, "previous", PREVIOUS_PAIR, args.issue_data))
    rows += list(observations(pair, "database", database, args.issue_data))
    rows += list(observations(pair, "pure_binary", pure_binary, args.issue_data))
    rows += list(
        observations(pair, "pure_binary_lancia", pure_binary_lancia, args.issue_data)
    )
    pair.restore()
    if args.teg:
        teg_bubble_summary()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.writer(stream)
        writer.writerow(
            [
                "pair",
                "source",
                "observable",
                "unit",
                "meg_mass_fraction",
                "T_K",
                "P_bara",
                "observed",
                "calculated",
            ]
        )
        writer.writerows(rows)
    summary = {}
    for label, source, observable, unit, *_rest, observed, calculated in rows:
        key = (observable, label)
        error = (
            calculated - observed
            if unit != "mole_fraction"
            else abs(calculated - observed) / observed
        )
        summary.setdefault(key, []).append(error)
    for (observable, label), errors in sorted(summary.items()):
        mae = sum(abs(e) for e in errors) / len(errors)
        print(
            f"{observable:24s} {label:18s} n={len(errors):3d} mean abs {mae:.4f} mean {sum(errors) / len(errors):+.4f}"
        )


if __name__ == "__main__":
    main()
