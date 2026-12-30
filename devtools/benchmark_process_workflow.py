"""Paired synthetic manifold/specification and nonselective recycle benchmarks.

Sweep timings cover construction through the final checked flash for six targets.
Recycle timings cover construction (including seed selection) through process.run().
Compare only measured blocks and, for recycle, pairs marked comparable.
"""

import argparse
import csv
from itertools import permutations
import math
from pathlib import Path
from time import perf_counter


COMPONENTS = dict(
    zip(
        (
            "nitrogen",
            "CO2",
            "methane",
            "ethane",
            "propane",
            "n-butane",
            "n-pentane",
            "n-hexane",
        ),
        (0.01, 0.02, 0.67, 0.12, 0.08, 0.05, 0.03, 0.02),
    )
)
WELL_FLOWS = tuple(1500.0 + 100 * i for i in range(12))
TARGETS = (0.70, 0.74, 0.78, 0.82, 0.86, 0.90)
BRACKET = (215.0, 315.0)
ROOT_OPTIONS = dict(xtol=1e-6, rtol=1e-12, maxiter=80)
RESIDUAL_TOL = 1e-8
SWEEP_MODES = ("independent_bisection", "snapshot_bisection", "snapshot_brent")
FLOW_RTOL = 5e-4


def manifold(ns):
    plant, mixer = ns.ProcessSystem(), ns.Mixer("manifold")
    for i, flow in enumerate(WELL_FLOWS):
        fluid = ns.SystemSrkEos(324.0 + i, 72.0 + 2 * i)
        for name, z in COMPONENTS.items():
            fluid.addComponent(name, z)
        fluid.setMixingRule("classic")
        fluid.setTotalFlowRate(flow, "kg/hr")
        feed = ns.Stream(f"well {i}", fluid)
        valve = ns.ThrottlingValve(f"choke {i}", feed)
        valve.setOutletPressure(35.0, "bara")
        plant.add(feed)
        plant.add(valve)
        mixer.addStream(valve.getOutletStream())
    plant.add(mixer)
    plant.run()
    fluid = mixer.getOutletStream().getFluid()
    if not plant.solved() or not math.isclose(
        fluid.getFlowRate("kg/hr"), sum(WELL_FLOWS)
    ):
        raise RuntimeError("Unsolved or unbalanced manifold")
    return fluid


def specification(ns, new_fluid, target, solver):
    feed = new_fluid()
    calls = 0

    def flash(t):
        fluid = feed.clone()
        fluid.setTemperature(t, "K")
        ns.ThermodynamicOperations(fluid).TPflash()
        return fluid

    def gas_fraction(fluid):
        return (
            fluid.getBeta(fluid.getPhaseNumberOfPhase("gas"))
            if fluid.hasPhaseType("gas")
            else 0.0
        )

    def residual(t):
        nonlocal calls
        calls += 1
        return gas_fraction(flash(t)) - target

    t = solver(residual, *BRACKET, **ROOT_OPTIONS)
    fluid = flash(t)
    fluid.init(3)
    if fluid.getNumberOfPhases() != 2 or not all(
        fluid.hasPhaseType(p) for p in ("gas", "oil")
    ):
        raise RuntimeError(f"Expected gas and oil at {t} K")
    gas, oil = fluid.getPhase("gas"), fluid.getPhase("oil")
    beta = gas_fraction(fluid)
    gm, lm = gas.getFlowRate("kg/hr"), oil.getFlowRate("kg/hr")
    q = (fluid.getEnthalpy("kJ/kg") - feed.getEnthalpy("kJ/kg")) * feed.getFlowRate(
        "kg/sec"
    )
    errors = [
        abs(
            beta * gas.getComponent(n).getx()
            + (1 - beta) * oil.getComponent(n).getx()
            - z
        )
        for n, z in COMPONENTS.items()
    ]
    row = dict(
        target=target,
        temperature_K=t,
        gas_mol_fraction=beta,
        gas_kg_h=gm,
        liquid_kg_h=lm,
        duty_kW=q,
        pressure_bara=fluid.getPressure(),
        mass_error_kg_h=abs(gm + lm - sum(WELL_FLOWS)),
        composition_error=max(errors),
        root_calls=calls,
    )
    if not (
        all(map(math.isfinite, row.values()))
        and all(e <= 1e-8 for e in errors)
        and abs(beta - target) <= RESIDUAL_TOL
        and gm > 0
        and lm > 0
        and row["mass_error_kg_h"] <= 1e-4
        and abs(row["pressure_bara"] - 35) <= 1e-9
    ):
        raise RuntimeError(f"Invalid specification: {row}")
    return row


def sweep(ns, mode):
    from functools import partial
    from scipy.optimize import bisect
    from process_workflow import FluidSnapshot, bracketed_specification

    solver = (
        partial(bracketed_specification, residual_tol=RESIDUAL_TOL)
        if mode == "snapshot_brent"
        else bisect
    )
    start = perf_counter()
    if mode == "independent_bisection":

        def new_fluid():
            return manifold(ns)

        manifolds = len(TARGETS)
    else:
        new_fluid = FluidSnapshot(manifold(ns)).new_fluid
        manifolds = 1
    cases = [specification(ns, new_fluid, target, solver) for target in TARGETS]
    return dict(
        seconds=perf_counter() - start,
        manifolds=manifolds,
        root_calls=sum(row["root_calls"] for row in cases),
    ), cases


def recycle_trial(ns, fraction, seed):
    from process_workflow import nonselective_recycle_seed

    start = perf_counter()
    fluid = ns.SystemSrkEos(300.0, 35.0)
    fluid.addComponent("methane", 0.95)
    fluid.addComponent("ethane", 0.05)
    fluid.setMixingRule(2)
    flow = 100.0
    fluid.setTotalFlowRate(flow, "kg/hr")
    feed = ns.Stream("feed", fluid)
    initial = (
        nonselective_recycle_seed(fluid, fraction)
        if seed == "balance"
        else fluid.clone()
    )
    tear = ns.Stream("return", initial)
    mixer = ns.Mixer("mixer")
    mixer.addStream(feed)
    mixer.addStream(tear)
    splitter = ns.Splitter("splitter", mixer.getOutletStream(), 2)
    splitter.setSplitFactors([fraction, 1 - fraction])
    loop = ns.Recycle("recycle")
    loop.addStream(splitter.getSplitStream(0))
    loop.setOutletStream(tear)
    loop.setFlowTolerance(1e-5)
    plant = ns.ProcessSystem()
    for unit in (feed, tear, mixer, splitter, loop):
        plant.add(unit)
    run_start = perf_counter()
    plant.run()
    end = perf_counter()
    product = splitter.getSplitStream(1)
    prod, ret = product.getFlowRate("kg/hr"), tear.getFlowRate("kg/hr")
    z = product.getFluid().getComponent("methane").getz()
    solved = bool(plant.solved() and loop.solved())
    valid = (
        solved
        and math.isclose(prod, flow, rel_tol=FLOW_RTOL)
        and math.isclose(ret, flow * fraction / (1 - fraction), rel_tol=FLOW_RTOL)
        and abs(z - 0.95) <= 1e-8
    )
    return dict(
        fraction=fraction,
        seed=seed,
        seconds=end - start,
        run_seconds=end - run_start,
        iterations=loop.getIterations(),
        solved=solved,
        product_kg_h=prod,
        return_kg_h=ret,
        product_methane_z=z,
        valid=valid,
    )


def compare(left, right, tolerances):
    for key, (atol, rtol) in tolerances.items():
        if not math.isclose(left[key], right[key], abs_tol=atol, rel_tol=rtol):
            raise RuntimeError(f"Paired {key} mismatch: {left} vs {right}")


def write_rows(path, rows):
    with path.open("x", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)


def run_sweeps(ns, blocks, output):
    orders = tuple(permutations(SWEEP_MODES))
    timings, cases = [], []
    for phase, block in blocks:
        paired = {}
        for position, mode in enumerate(orders[(block - 1) % len(orders)], 1):
            ident = dict(phase=phase, block=block, position=position, mode=mode)
            timing, paired[mode] = sweep(ns, mode)
            timings.append({**ident, **timing})
            cases.extend({**ident, **row} for row in paired[mode])
        for reference, *others in zip(*(paired[m] for m in SWEEP_MODES)):
            for row in others:
                compare(
                    reference,
                    row,
                    {
                        "target": (0, 0),
                        "temperature_K": (2e-6, 0),
                        "gas_mol_fraction": (2 * RESIDUAL_TOL, 0),
                        "gas_kg_h": (1e-3, 0),
                        "liquid_kg_h": (1e-3, 0),
                        "duty_kW": (1e-4, 0),
                        "pressure_bara": (1e-9, 0),
                    },
                )
    write_rows(output / "timings.csv", timings)
    write_rows(output / "cases.csv", cases)


def run_recycles(ns, blocks, output):
    rows = []
    for phase, block in blocks:
        for fraction in (0.8, 0.95):
            seeds = ("feed", "balance") if block % 2 else ("balance", "feed")
            pair = [recycle_trial(ns, fraction, seed) for seed in seeds]
            comparable = all(row["valid"] for row in pair)
            for position, row in enumerate(pair, 1):
                # At high return fraction the feed seed may exhaust the process iteration cap.
                if not row["valid"] and not (
                    fraction == 0.95
                    and row["seed"] == "feed"
                    and not row["solved"]
                    and row["iterations"] >= 100
                ):
                    raise RuntimeError(f"Invalid recycle: {row}")
                rows.append(
                    dict(
                        phase=phase,
                        block=block,
                        position=position,
                        comparable=comparable,
                        **row,
                    )
                )
            if comparable:
                compare(
                    *pair,
                    {
                        "product_kg_h": (0, FLOW_RTOL),
                        "return_kg_h": (0, FLOW_RTOL),
                        "product_methane_z": (1e-8, 0),
                    },
                )
    write_rows(output / "recycle.csv", rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--runtime-checkout",
        type=Path,
        default=Path(__file__).resolve().parents[1],
        help="compiled NeqSim checkout with cached Maven classpath",
    )
    parser.add_argument(
        "--output", required=True, type=Path, help="new directory for raw CSV"
    )
    parser.add_argument("--suite", choices=("all", "sweep", "recycle"), default="all")
    parser.add_argument(
        "--warmups", type=int, default=1, help="warm-up blocks per suite"
    )
    parser.add_argument(
        "--repeats", type=int, default=6, help="measured paired blocks per suite"
    )
    args = parser.parse_args()
    if args.warmups < 0 or args.repeats < 1:
        parser.error("--warmups must be nonnegative and --repeats positive")
    root = args.runtime_checkout.resolve()
    classes = root / "neqsim-process" / "target" / "classes"
    if not all(
        path.is_file()
        for path in (
            root / "pom.xml",
            root / "target/neqsim-dev-classpath.txt",
            classes / "neqsim/thermo/system/SystemSrkEos.class",
        )
    ):
        parser.error(
            "--runtime-checkout requires precompiled classes and cached dependency classpath"
        )

    from neqsim_dev_setup import neqsim_classes, neqsim_init

    ns = neqsim_classes(neqsim_init(project_root=root, recompile=False, verbose=False))
    for cls in (
        ns.SystemSrkEos,
        ns.ProcessSystem,
        ns.Stream,
        ns.Mixer,
        ns.ThrottlingValve,
        ns.ThermodynamicOperations,
        ns.Splitter,
        ns.Recycle,
    ):
        uri = cls.class_.getProtectionDomain().getCodeSource().getLocation().toURI()
        if Path(str(ns.JClass("java.io.File")(uri))).resolve() != classes:
            raise RuntimeError(f"Expected {cls} from {classes}, not {uri}")
    args.output.mkdir(parents=True, exist_ok=False)
    blocks = [
        (phase, i + 1)
        for phase, n in (("warmup", args.warmups), ("measured", args.repeats))
        for i in range(n)
    ]
    if args.suite in ("all", "sweep"):
        run_sweeps(ns, blocks, args.output)
    if args.suite in ("all", "recycle"):
        run_recycles(ns, blocks, args.output)


if __name__ == "__main__":
    main()
