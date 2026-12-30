"""Reproduce the methane-hydrate PR-HV water/MEG fit and its transfer checks."""

import argparse
import csv
import hashlib
import math
import os
from pathlib import Path
from statistics import mean

import jpype

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "neqsim-process/src/test/resources"
HV = RESOURCES / "neqsim/thermo/mixingrule"
ISSUE_SHA256 = "9be168416004d3d4ff4c8023ef82f7b7b307255890724beca30a43fb1855937f"
# (water -> MEG) directed HVGIJ [K], HVGIJT [1], in tau = HVGIJ/T + HVGIJT.
LEGACY_FORWARD_PAIR = (1506.3, 4.11)
# ASHRAE Handbook 2017, Fundamentals, chapter 31, Table 4. (mass fraction, degC).
FREEZING = (
    (0.10, -3.2),
    (0.20, -7.8),
    (0.30, -14.1),
    (0.40, -22.3),
    (0.50, -33.8),
    (0.60, -48.3),
)


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as stream:
        return list(csv.DictReader(stream))


def set_trial_pair(fluid, coefficients):
    """Apply to an assembled ordinary PR, rule-4 fluid after enabling phase options."""
    if str(fluid.getClass().getName()) != "neqsim.thermo.system.SystemPrEos":
        raise ValueError("This fit requires SystemPrEos.")
    hv_rule = jpype.JClass("neqsim.thermo.mixingrule.HVMixingRulesInterface")
    phase_pr = jpype.JClass("neqsim.thermo.phase.PhasePrEos")
    phases = [phase for phase in fluid.getPhases() if isinstance(phase, phase_pr)]
    if not phases or any(
        not isinstance(phase.getMixingRule(), hv_rule)
        or phase.getMixingRuleType().getValue() != 4
        for phase in phases
    ):
        raise ValueError("Set mixing rule 4 before applying the fit.")
    for phase in phases:
        water = phase.getComponent("water").getComponentNumber()
        meg = phase.getComponent("MEG").getComponentNumber()
        rule = phase.getMixingRule()
        rule.setHVDijParameter(water, meg, coefficients[0])
        rule.setHVDijTParameter(water, meg, coefficients[1])


def fluid_at(temperature, pressure, amounts, operation, coefficients):
    fluid = jpype.JClass("neqsim.thermo.system.SystemPrEos")(temperature, pressure)
    for name, amount in amounts.items():
        if amount:
            fluid.addComponent(name, amount)
    fluid.setMixingRule(4)
    if operation != "bubble":
        fluid.setMultiPhaseCheck(True)
    if operation == "hydrate":
        fluid.setHydrateCheck(True)
    elif operation == "ice":
        fluid.setSolidPhaseCheck("water")
    if coefficients is not None and amounts.get("MEG", 0.0):
        set_trial_pair(fluid, coefficients)
    return fluid, jpype.JClass(
        "neqsim.thermodynamicoperations.ThermodynamicOperations"
    )(fluid)


def aqueous(water_kg, meg_kg):
    return {"water": water_kg / 0.01801528, "MEG": meg_kg / 0.06206784}


def meg_mass_fraction(amounts):
    meg_mass = amounts.get("MEG", 0.0) * 0.06206784
    return meg_mass / (meg_mass + amounts["water"] * 0.01801528)


def hydrate(case, coefficients):
    temperature, pressure, amounts = case
    _, ops = fluid_at(temperature, pressure, amounts, "hydrate", coefficients)
    result = ops.hydrateFormationTemperatureWithDiagnostics()
    if (
        not result.isConverged()
        or str(result.getWaterReference()) != "AQUEOUS_WATER"
        or result.getHydrateStructureName() != "sI"
        or not (0 <= result.getComponentBalanceResidual() < 1e-7)
    ):
        raise ValueError(
            f"Unqualified liquid-water/sI hydrate result at {pressure} bara"
        )
    return result.getTemperature()


def freezing(w, observed, coefficients):
    _, ops = fluid_at(observed, 1.01325, aqueous(1 - w, w), "ice", coefficients)
    result = ops.freezingPointTemperatureFlashResult()
    if not result.isConverged():
        raise ValueError(f"Unconverged freezing flash at {w} mass fraction MEG")
    return result.getTemperature("K")


def fit(cases):
    import numpy as np
    from scipy.optimize import least_squares

    # Center the forward interaction at 273.15 K to condition the two coordinates.
    def coefficients(shifts):
        energy, slope = shifts
        return 1506.3 + energy - 273.15 * slope, 4.11 + slope

    def residual(shifts):
        pair = coefficients(shifts)
        h = [hydrate(case, pair) - case[0] for case in cases]
        ice = [freezing(w, 273.15 + t, pair) - (273.15 + t) for w, t in FREEZING]
        return np.r_[
            np.array(h) / math.sqrt(len(h)), np.array(ice) / math.sqrt(len(ice))
        ]

    def jacobian(shifts):
        columns = []
        for step in (np.array([1.0, 0.0]), np.array([0.0, 0.03])):
            columns.append(
                (residual(shifts + step) - residual(shifts - step)) / (2 * max(step))
            )
        return np.column_stack(columns)

    result = least_squares(
        residual,
        [80.0, 2.0],
        jac=jacobian,
        bounds=([-600.0, -8.0], [600.0, 8.0]),
        ftol=1e-6,
        xtol=1e-5,
    )
    if not result.success:
        raise ValueError(result.message)
    return coefficients(result.x)


def cases_from_issue(path):
    if hashlib.sha256(path.read_bytes()).hexdigest() != ISSUE_SHA256:
        raise ValueError(
            "Use the pinned 61-row methane-water-MEG.csv linked in the guide."
        )
    for row in read_csv(path):
        w = float(row["inhibitor_wt_frac"])
        case = (
            float(row["temperature_K"]),
            float(row["pressure_bar"]),
            {"methane": 5.0, **aqueous(1 - w, w)},
        )
        yield row["reference"], row["id"], case


def cases_from_semenov():
    # Reuse the same weighed charges and published NeqSim nominal methane inventories for both models.
    charges = {
        r["sample"]: r
        for r in read_csv(RESOURCES / "data/hydrate/semenov_2023_charges.csv")
    }
    for row in read_csv(ROOT / "docs/thermo/data/semenov_2023_srk_cpa.csv"):
        if (
            row["component"] not in {"MEG", "water"}
            or float(row["methane_factor"]) != 1.0
        ):
            continue
        charge = charges[row["sample"]]
        amounts = aqueous(
            float(charge["water_g"]) / 1000, float(charge["inhibitor_g"]) / 1000
        )
        observed = float(row["calculated_K"]) - float(row["residual_K"])
        case = (
            observed,
            10 * float(row["pressure_MPa_abs"]),
            {"methane": float(row["methane_mol"]), **amounts},
        )
        yield row["sample"], row["point"], case


def partition(rows, coefficients):
    for source, point, temperature, pressure, amounts, endpoints in rows:
        fluid, ops = fluid_at(temperature, pressure, amounts, "flash", coefficients)
        ops.TPflash()
        if fluid.getNumberOfPhases() != 2 or not all(
            fluid.hasPhaseType(p) for p in ("gas", "aqueous")
        ):
            raise ValueError(
                f"Missing observed gas/aqueous phases at {source} row {point}"
            )
        for phase, species, observed in endpoints:
            calc = fluid.getPhase(phase).getComponent(species).getx()
            yield (
                source,
                point,
                f"{phase}_{species}",
                "mole_fraction",
                temperature,
                pressure,
                meg_mass_fraction(amounts),
                observed,
                calc,
            )


def partition_cases():
    for row in read_csv(HV / "hv-meg-qualification/kruger-2018.csv"):
        amounts = {
            name: float(row[key])
            for name, key in [("MEG", "z1"), ("water", "z2"), ("methane", "z3")]
        }
        endpoints = [
            ("gas", "water", 1e-6 * float(row["y2_ppm"])),
            ("aqueous", "methane", float(row["x3"])),
        ]
        if row["y1_ppm"] != "-":
            endpoints.append(("gas", "MEG", 1e-6 * float(row["y1_ppm"])))
        yield (
            "Kruger",
            row["id"],
            float(row["T_K"]),
            10 * float(row["p_MPa"]),
            amounts,
            endpoints,
        )
    for i, row in enumerate(
        read_csv(HV / "hv-meg-qualification/folas-2007-ternary.csv"), 1
    ):
        x, m, y, v = (float(row[key]) for key in ("xMEG", "xMethane", "yMEG", "yWater"))
        amounts = {
            "MEG": (x + y) / 2,
            "water": (1 - x - m + v) / 2,
            "methane": (m + 1 - y - v) / 2,
        }
        endpoints = [
            ("gas", "MEG", y),
            ("gas", "water", v),
            ("aqueous", "methane", m),
            ("aqueous", "MEG", x),
        ]
        yield (
            "Folas",
            i,
            float(row["T_K"]),
            float(row["P_kPa"]) / 100,
            amounts,
            endpoints,
        )


def observations(issue, coefficients):
    for source, point, case in issue + list(cases_from_semenov()):
        yield (
            source,
            point,
            "hydrate",
            "K",
            case[0],
            case[1],
            meg_mass_fraction(case[2]),
            case[0],
            hydrate(case, coefficients),
        )
    for w, t in ((0.0, 0.0), *FREEZING):
        yield (
            "ASHRAE",
            w,
            "ice",
            "K",
            273.15 + t,
            1.01325,
            w,
            273.15 + t,
            freezing(w, 273.15 + t, coefficients),
        )
    for i, row in enumerate(read_csv(HV / "hv-meg-aqueous/fujita-1989.csv"), 1):
        w = float(row["MEG_mass_percent"]) / 100
        fluid, ops = fluid_at(
            273.15 + float(row["t_degC"]),
            0.01,
            aqueous(1 - w, w),
            "bubble",
            coefficients,
        )
        ops.bubblePointPressureFlash()
        ops.bubblePointPressureFlash()
        if abs(fluid.getPhase(0).getZ() - fluid.getPhase(1).getZ()) < 1e-6:
            raise ValueError(f"Indistinguishable vapor/liquid roots at Fujita row {i}")
        observed = float(row["p_Torr"]) * 1.01325 / 760
        yield (
            "Fujita",
            i,
            "total_pressure",
            "bara",
            273.15 + float(row["t_degC"]),
            observed,
            w,
            observed,
            fluid.getPressure(),
        )
    yield from partition(partition_cases(), coefficients)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--classpath",
        required=True,
        help="NeqSim classes and dependencies, or an all-dependencies JAR",
    )
    parser.add_argument("--issue-data", required=True, type=Path)
    parser.add_argument(
        "--output", required=True, type=Path, help="Per-observation comparison CSV"
    )
    parser.add_argument(
        "--refit",
        action="store_true",
        help="Also reproduce the least-squares fit (requires SciPy)",
    )
    args = parser.parse_args()
    issue = list(cases_from_issue(args.issue_data))
    jpype.startJVM(classpath=args.classpath.split(os.pathsep), convertStrings=True)
    if args.refit:
        pair = fit([case for source, _, case in issue if source == "Haghighi2009a"])
        print(f"Fitted HVGIJ: {pair[0]:.4f} K, HVGIJT: {pair[1]:.7f}")
    baseline = list(observations(issue, LEGACY_FORWARD_PAIR))
    database = list(observations(issue, None))
    errors = []
    with args.output.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(
            (
                "source",
                "point",
                "observable",
                "unit",
                "observed_T_K",
                "observed_P_bara",
                "gas_free_feed_meg_mass_fraction",
                "observed",
                "legacy_pr_hv",
                "database_pr_hv",
            )
        )
        for first, second in zip(baseline, database, strict=True):
            if first[:-1] != second[:-1] or not all(
                math.isfinite(v) for v in (*first[-2:], second[-1])
            ):
                raise ValueError(f"Invalid comparison for {first[:3]}")
            writer.writerow((*first, second[-1]))
        for column in (baseline, database):
            errors.append(mean(abs(r[-1] - r[-2]) for r in column[: len(issue)]))
    print(
        f"Issue data ({len(issue)} points), mean absolute error: {errors[0]:.3f} -> {errors[1]:.3f} K"
    )


if __name__ == "__main__":
    main()
