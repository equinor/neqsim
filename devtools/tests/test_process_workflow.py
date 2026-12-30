"""Admission, failure and off-design regressions for opt-in process studies."""

import math
import os
from pathlib import Path

import pytest

from process_workflow import (
    FluidSnapshot,
    bracketed_specification,
    nonselective_recycle_seed,
)

pytestmark = pytest.mark.ci

TOL = dict(xtol=1e-8, rtol=1e-12, residual_tol=1e-8, maxiter=80)


@pytest.mark.parametrize(
    "low,high,options",
    [
        (1, 0, {}),
        (1, 1, {}),
        (math.nan, 2, {}),
        (-1, math.inf, {}),
        (-1, 1, {"xtol": 0}),
        (-1, 1, {"rtol": 1e-20}),
        (-1, 1, {"residual_tol": -1}),
        (-1, 1, {"maxiter": 0}),
    ],
)
def test_invalid_inputs_do_not_run_the_plant(low, high, options):
    with pytest.raises(ValueError):
        bracketed_specification(
            lambda _: pytest.fail("invalid input evaluated"),
            low,
            high,
            **(TOL | options),
        )


def test_bracket_and_acceptance():
    pytest.importorskip("scipy.optimize")
    assert bracketed_specification(lambda x: x, 0, 1, **TOL) == 0
    with pytest.raises(ValueError):  # no sign change
        bracketed_specification(lambda x: 1 + x * x, -2, 2, **TOL)
    with pytest.raises(ValueError, match="non-finite"):
        bracketed_specification(lambda x: math.nan if x == 0 else x, -1, 1, **TOL)
    with pytest.raises(ValueError, match="exceeds tolerance"):  # jump, not a root
        bracketed_specification(lambda x: -1 if x < 0 else 1, -1, 1, **TOL)
    with pytest.raises(RuntimeError):  # exhausted budget
        bracketed_specification(lambda x: x * x - 2, 0, 2, **(TOL | {"maxiter": 1}))


@pytest.mark.parametrize("fraction", [-0.1, 0, 1, 1.1, float("nan"), float("inf")])
def test_reject_nonloop_or_unbounded_return_before_cloning(fraction):
    with pytest.raises(ValueError, match="return fraction"):
        nonselective_recycle_seed(None, fraction)


@pytest.fixture(scope="module")
def runtime():
    """Never implicitly compile, download or use a packaged simulator in these tests."""
    root = Path(os.getenv("NEQSIM_PROJECT_ROOT", Path(__file__).resolve().parents[2]))
    if (
        not (
            root
            / "neqsim-thermo/target/classes/neqsim/thermo/system/SystemSrkEos.class"
        ).is_file()
        or not (
            root
            / "neqsim-process/target/classes/neqsim/process/processmodel/ProcessSystem.class"
        ).is_file()
    ):
        pytest.skip("requires a compiled checkout; set NEQSIM_PROJECT_ROOT")
    if not (
        (root / "target/neqsim-dev-classpath.txt").is_file()
        or list((root / "target").glob("neqsim-*.jar"))
    ):
        pytest.skip("requires a prebuilt runtime dependency classpath")
    from neqsim_dev_setup import neqsim_init

    return neqsim_init(project_root=root, recompile=False, verbose=False).JClass


def feed(runtime, kg_h=100, methane=0.9):
    f = runtime("neqsim.thermo.system.SystemSrkEos")(290.0, 35.0)
    f.addComponent("methane", methane)
    f.addComponent("n-butane", 1 - methane)
    f.setMixingRule("classic")
    f.setTotalFlowRate(kg_h, "kg/hr")
    return f


def test_snapshot_isolates_upstream_and_cases(runtime):
    source = feed(runtime)
    stored = FluidSnapshot(source)
    source.setPressure(50.0)
    first = stored.new_fluid()
    first.setTemperature(260.0)
    first.addComponent("methane", 2.0)
    runtime("neqsim.thermodynamicoperations.ThermodynamicOperations")(first).TPflash()
    second = stored.new_fluid()
    assert second.getTemperature() == 290
    assert second.getPressure() == 35
    assert second.getFlowRate("kg/hr") == pytest.approx(100)
    assert second.getComponent("methane").getz() == pytest.approx(0.9)
    assert FluidSnapshot(source).new_fluid().getPressure() == 50


@pytest.mark.parametrize(
    "kg_h,fraction,methane",
    [(37.0, 0.15, 0.75), (100.0, 0.8, 0.9), (250.0, 0.95, 0.83)],
)
def test_fixed_nonselective_split_off_design(runtime, kg_h, fraction, methane):
    fresh = feed(runtime, kg_h, methane)
    seed = nonselective_recycle_seed(fresh, fraction)
    rate = seed.getFlowRate("kg/hr")
    assert rate == pytest.approx(fraction * (kg_h + rate))
    assert (1 - fraction) * (kg_h + rate) == pytest.approx(kg_h)
    assert fresh.getFlowRate("kg/hr") == pytest.approx(kg_h)
    assert seed.getComponent("methane").getz() == pytest.approx(methane)
    assert seed.getTemperature() == fresh.getTemperature()
    assert seed.getPressure() == fresh.getPressure()
    unit = "neqsim.process.equipment."
    stream = runtime(unit + "stream.Stream")
    inlet, tear = stream("fresh", fresh), stream("tear", seed)
    mixer = runtime(unit + "mixer.Mixer")("mixer")
    mixer.addStream(inlet)
    mixer.addStream(tear)
    splitter = runtime(unit + "splitter.Splitter")("split", mixer.getOutletStream(), 2)
    splitter.setSplitFactors([fraction, 1 - fraction])
    recycle = runtime(unit + "util.Recycle")("return")
    recycle.addStream(splitter.getSplitStream(0))
    recycle.setOutletStream(tear)
    recycle.setFlowTolerance(1e-5)
    process = runtime("neqsim.process.processmodel.ProcessSystem")()
    for equipment in (inlet, tear, mixer, splitter, recycle):
        process.add(equipment)
    process.run()
    assert recycle.solved()
    product = splitter.getSplitStream(1)
    assert product.getFlowRate("kg/hr") == pytest.approx(kg_h, rel=5e-4)
    assert product.getFluid().getComponent("methane").getz() == pytest.approx(methane)


@pytest.mark.parametrize(
    "pressure,methane,known_temperature", [(22.0, 0.76, 257.0), (42.0, 0.82, 275.0)]
)
def test_temperature_spec_at_changed_pressure_and_composition(
    runtime, pressure, methane, known_temperature
):
    pytest.importorskip("scipy.optimize")
    fluid = feed(runtime, methane=methane)
    fluid.setPressure(pressure)
    ops = runtime("neqsim.thermodynamicoperations.ThermodynamicOperations")

    def gas_fraction(f, t):
        f.setTemperature(t)
        ops(f).TPflash()
        assert f.hasPhaseType("gas") and f.hasPhaseType("oil")
        return f.getBeta(f.getPhaseNumberOfPhase("gas"))

    target = gas_fraction(fluid.clone(), known_temperature)
    snapshot = FluidSnapshot(fluid)
    root = bracketed_specification(
        lambda t: gas_fraction(snapshot.new_fluid(), t) - target,
        known_temperature - 6.0,
        known_temperature + 8.0,
        **TOL,
    )
    assert root == pytest.approx(known_temperature, rel=0, abs=1e-6)
