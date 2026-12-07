"""Execute a native V-101 cold-fill procedure with measured permissives."""

import json
import math
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "devtools"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

from neqsim_dev_setup import neqsim_init

ns = neqsim_init(project_root=REPO, verbose=False)
J = ns.JClass

from steady import ROOT, Z

INITIAL_PRESSURE_BARA = 1.2
SOURCE_PRESSURE_BARA = 26.0
DESIGN_RATE_KG_S = 100_000.0 / 3600.0
VESSEL_VOLUME_M3 = 45.0
VESSEL_DIAMETER_M = 3.0
VESSEL_LENGTH_M = VESSEL_VOLUME_M3 / (
    math.pi * (VESSEL_DIAMETER_M / 2.0) ** 2
)
ENERGY_LIMIT = 1.0e-5
PHYSICAL_SUBSTEP_S = 0.05
VALVE_TRAVEL_TIME_S = 4.0


def _mean_linear_rate_limited_opening(
    start_fraction, end_fraction, duration_seconds
):
    """Integrate a clipped linear actuator ramp and any target hold exactly."""
    if duration_seconds <= 0.0:
        raise ValueError("Actuator integration duration must be positive")
    movement = abs(end_fraction - start_fraction)
    if movement == 0.0:
        return end_fraction
    ramp_time = min(
        duration_seconds, movement * VALVE_TRAVEL_TIME_S
    )
    return (
        0.5 * (start_fraction + end_fraction) * ramp_time
        + end_fraction * (duration_seconds - ramp_time)
    ) / duration_seconds


def _absolute_difference_or_none(first, second):
    """Return a refinement delta without masking an incomplete procedure."""
    if first is None or second is None:
        return None
    return abs(first - second)


def _component_moles(fluid):
    """Return named extensive component inventories in mol."""
    return {
        str(fluid.getComponent(index).getName()): fluid.getComponent(
            index
        ).getNumberOfmoles()
        for index in range(fluid.getNumberOfComponents())
    }


def _event_time(record, event_type, step_id=None):
    """Return the first matching procedure event time."""
    for event in record["events"]:
        if event["type"] == event_type and (
            step_id is None or event["stepId"] == step_id
        ):
            return float(event["timeSeconds"])
    return None


def _build_case(stiction=0.0):
    """Build one independently initialized actuator and native cold vessel."""
    fluid = J("neqsim.thermo.system.SystemSrkEos")(343.15, 55.0)
    for component, parts in Z.items():
        fluid.addComponent(component, float(parts))
    fluid.setMixingRule("classic")
    fluid.setMultiPhaseCheck(True)

    source = J("neqsim.process.equipment.stream.Stream")("F-001", fluid)
    source.setFlowRate(100_000.0, "kg/hr")
    source.run()

    valve = J("neqsim.process.equipment.valve.ThrottlingValve")(
        "CHV-100", source
    )
    valve.setOutletPressure(SOURCE_PRESSURE_BARA, "bara")
    valve.setPercentValveOpening(100.0)
    valve.run()
    valve.setPercentValveOpening(0.0)
    valve.setTargetPercentValveOpening(0.0)
    valve.setTravelModel(
        J("neqsim.process.equipment.valve.ValveTravelModel").LINEAR_RATE_LIMIT
    )
    valve.setTravelTime(VALVE_TRAVEL_TIME_S)
    valve.setValveStiction(stiction)
    valve.setPhysicalStepIdempotencyEnabled(True)
    valve.setCalculateSteadyState(False)

    inlet_fluid = valve.getOutletStream().getFluid().clone()
    inlet_fluid.setPressure(SOURCE_PRESSURE_BARA, "bara")
    J("neqsim.thermodynamicoperations.ThermodynamicOperations")(
        inlet_fluid
    ).TPflash()
    inlet_fluid.init(3)

    seed_fluid = inlet_fluid.clone()
    seed_fluid.setPressure(INITIAL_PRESSURE_BARA, "bara")
    J("neqsim.thermodynamicoperations.ThermodynamicOperations")(
        seed_fluid
    ).TPflash()
    seed_fluid = seed_fluid.phaseToSystem("gas")
    seed_fluid.init(3)
    seed = J("neqsim.process.equipment.stream.Stream")(
        "V-101-COLD-SEED", seed_fluid
    )
    seed.setFlowRate(1.0, "kg/sec")
    seed.run()

    inlet = J("neqsim.process.equipment.stream.Stream")(
        "V-101-COLD-INLET", inlet_fluid.clone()
    )
    inlet.setFlowRate(0.0, "kg/sec")
    inlet.run()

    separator = J("neqsim.process.equipment.separator.Separator")("V-101", seed)
    separator.addStream(inlet)
    separator.setOrientation("horizontal")
    separator.setInternalDiameter(VESSEL_DIAMETER_M)
    separator.setSeparatorLength(VESSEL_LENGTH_M)
    separator.setLiquidLevel(0.0)
    separator.run()
    separator.setCalculateSteadyState(False)
    separator.initializeTransientCalculation()
    seed.setFlowRate(0.0, "kg/sec")
    separator.getGasOutStream().setFlowRate(0.0, "kg/sec")
    separator.getLiquidOutStream().setFlowRate(0.0, "kg/sec")
    separator.setTransientEnergyBalanceTrackingEnabled(True)
    separator.setConservativeTransientEnergyIntegrationEnabled(True)
    separator.setConservativeTransientEnergyTolerance(ENERGY_LIMIT)
    return valve, inlet, inlet_fluid, separator


def _procedure(valve, separator):
    """Create the revisioned cold-fill procedure."""
    procedure = J("neqsim.process.logic.procedure.OperatingProcedure")(
        "OPS-COLD-START-001", "DYN-C063-A", "V-101 cold fill and readiness"
    )
    set_target = J("neqsim.process.logic.action.SetValveTargetAction")
    valve_position = J("neqsim.process.logic.condition.ValvePositionCondition")
    pressure = J("neqsim.process.logic.condition.PressureCondition")
    level = J("neqsim.process.logic.condition.SeparatorLevelCondition")
    procedure.addPrerequisite(
        pressure(separator.getGasOutStream(), 1.3, "<=", 0.02)
    )
    procedure.setPrerequisiteTimeout(2.0)
    close = set_target(valve, 0.0, 0.5)
    procedure.addOperatorStep(
        "CRACK-CHV-100",
        None,
        set_target(valve, 20.0, 0.5),
        valve_position(valve, ">=", 19.5, 0.5),
        8.0,
        close,
    )
    procedure.addAutomaticStep(
        "PRESSURIZE-V-101",
        None,
        set_target(valve, 55.0, 0.5),
        pressure(separator.getGasOutStream(), 8.0, ">=", 0.05),
        120.0,
        close,
    )
    procedure.addAutomaticStep(
        "ESTABLISH-V-101-LEVEL",
        None,
        set_target(valve, 55.0, 0.5),
        level(separator, 0.10, ">=", 0.002),
        120.0,
        close,
    )
    procedure.addAutomaticStep(
        "ESTABLISH-TURNDOWN-FEED",
        None,
        set_target(valve, 55.0, 0.5),
        valve_position(valve, ">=", 54.5, 0.5),
        8.0,
        close,
    )
    return procedure


def _run_case(case_id, time_step, authorize=True, stiction=0.0):
    """Execute one cold-fill case and independently audit its balances."""
    valve, inlet, inlet_fluid, separator = _build_case(stiction)
    procedure = _procedure(valve, separator)
    procedure.activate()
    procedure.execute(0.0)
    if authorize:
        procedure.authorizeOperatorStep("CRACK-CHV-100")
        procedure.execute(0.0)

    state = separator.getThermoSystem()
    initial_mass = state.getMass("kg")
    expected_energy = state.getInternalEnergy()
    initial_energy = expected_energy
    expected_components = _component_moles(state)
    feed_h_molar = inlet_fluid.getEnthalpy() / inlet_fluid.getTotalNumberOfMoles()
    feed_molar_mass = inlet_fluid.getMolarMass()
    feed_fractions = {
        name: inlet_fluid.getComponent(name).getz()
        for name in expected_components
    }
    admitted_mass = 0.0
    max_mass_residual = 0.0
    max_component_residual = 0.0
    max_energy_residual = 0.0
    trace = []
    identifier = J("neqsim.process.dynamics.TransientStepIdentifier")
    index = 0
    elapsed = 0.0
    while procedure.isActive() and elapsed < 240.0:
        physical_id = identifier.deterministicPhysicalStep(
            case_id + "-dt-" + str(time_step), index
        )
        substep_count = round(time_step / PHYSICAL_SUBSTEP_S)
        substep = time_step / substep_count
        interval_admitted = 0.0
        last_child_id = None
        for sub_index in range(substep_count):
            child_id = identifier.deterministicPhysicalStep(
                case_id
                + "-dt-"
                + str(time_step)
                + "-scan-"
                + str(index),
                sub_index,
            )
            opening_start = (
                float(valve.getPercentValveOpening()) / 100.0
            )
            valve.runTransient(substep, child_id)
            opening_end = (
                float(valve.getPercentValveOpening()) / 100.0
            )
            # LINEAR_RATE_LIMIT moves at constant speed, then holds if the
            # target is reached partway through this physical substep.
            substep_opening = _mean_linear_rate_limited_opening(
                opening_start, opening_end, substep
            )
            vessel_pressure = float(
                separator.getThermoSystem().getPressure("bara")
            )
            pressure_fraction = max(
                0.0,
                (SOURCE_PRESSURE_BARA - vessel_pressure)
                / (SOURCE_PRESSURE_BARA - INITIAL_PRESSURE_BARA),
            )
            inlet_rate = DESIGN_RATE_KG_S * substep_opening * math.sqrt(
                pressure_fraction
            )
            inlet.setFluid(inlet_fluid.clone())
            inlet.setFlowRate(inlet_rate, "kg/sec")
            inlet.run(child_id)
            separator.getGasOutStream().setFlowRate(0.0, "kg/sec")
            separator.getLiquidOutStream().setFlowRate(0.0, "kg/sec")
            separator.runTransient(substep, child_id)

            admitted = substep * inlet_rate
            interval_admitted += admitted
            admitted_mass += admitted
            admitted_moles = admitted / feed_molar_mass
            expected_energy += admitted_moles * feed_h_molar
            for name, component_fraction in feed_fractions.items():
                expected_components[name] += (
                    admitted_moles * component_fraction
                )
            last_child_id = child_id
        elapsed += time_step
        procedure.execute(time_step)

        closing = separator.getThermoSystem()
        actual_components = _component_moles(closing)
        mass_residual = closing.getMass("kg") - initial_mass - admitted_mass
        component_residual = max(
            abs(actual_components[name] - expected_components[name])
            for name in expected_components
        )
        energy_residual = closing.getInternalEnergy() - expected_energy
        max_mass_residual = max(max_mass_residual, abs(mass_residual))
        max_component_residual = max(max_component_residual, component_residual)
        max_energy_residual = max(max_energy_residual, abs(energy_residual))
        trace.append(
            {
                "time_s": elapsed,
                "physical_step_id": str(physical_id),
                "last_child_physical_step_id": str(last_child_id),
                "physical_substeps": substep_count,
                "chv_100_target_pct": float(
                    valve.getTargetPercentValveOpening()
                ),
                "chv_100_actual_pct": float(valve.getPercentValveOpening()),
                "inlet_kg_s": interval_admitted / time_step,
                "v101_pressure_bara": float(closing.getPressure("bara")),
                "v101_temperature_K": float(closing.getTemperature("K")),
                "v101_liquid_level_fraction": float(separator.getLiquidLevel()),
                "v101_mass_kg": float(closing.getMass("kg")),
                "mass_residual_kg": float(mass_residual),
                "component_residual_mol": float(component_residual),
                "energy_residual_J": float(energy_residual),
            }
        )
        index += 1

    if procedure.isActive():
        procedure.abort("Cold-start procedure exceeded 240 s execution horizon")
    record = json.loads(str(procedure.snapshot().toJson()))
    report = separator.getLastTransientEnergyBalanceReport()
    if report is None:
        raise RuntimeError("Native V-101 energy report is unavailable")
    record.update(
        {
            "caseId": case_id,
            "timeStepSeconds": time_step,
            "authorized": authorize,
            "stictionPercentagePoints": stiction,
            "completionTimeSeconds": _event_time(record, "COMPLETED"),
            "pressureReadyTimeSeconds": _event_time(
                record, "STEP_COMPLETED", "PRESSURIZE-V-101"
            ),
            "levelReadyTimeSeconds": _event_time(
                record, "STEP_COMPLETED", "ESTABLISH-V-101-LEVEL"
            ),
            "finalValveOpeningPercent": float(valve.getPercentValveOpening()),
            "finalPressureBara": float(separator.getThermoSystem().getPressure("bara")),
            "finalTemperatureK": float(separator.getThermoSystem().getTemperature("K")),
            "finalLiquidLevelFraction": float(separator.getLiquidLevel()),
            "peakPressureBara": max(
                [INITIAL_PRESSURE_BARA]
                + [sample["v101_pressure_bara"] for sample in trace]
            ),
            "admittedMassKg": admitted_mass,
            "maxAbsMassResidualKg": max_mass_residual,
            "maxComponentResidualMol": max_component_residual,
            "maxAbsEnergyResidualJ": max_energy_residual,
            "relativeIndependentEnergyResidual": max_energy_residual
            / max(1.0, abs(initial_energy), abs(expected_energy)),
            "relativeVolumeResidual": abs(
                separator.getThermoSystem().getVolume("m3") - VESSEL_VOLUME_M3
            )
            / VESSEL_VOLUME_M3,
            "nativeEnergyReportComplete": bool(report.isComplete()),
            "nativeMaximumRelativeEnergyResidual": float(
                report.getMaximumRelativeCumulativeResidual()
            ),
            "acceptedSteps": int(report.getAcceptedStepCount()),
            "trace": trace,
        }
    )
    return record


def execute():
    """Run healthy, refinement, replay and fault cases."""
    healthy = _run_case("OPS-COLD-START-001", 0.50)
    refined = _run_case("OPS-COLD-START-001-REFINED", 0.25)
    replay = _run_case("OPS-COLD-START-001", 0.50)
    stuck = _run_case("OPS-COLD-START-001-STUCK", 0.50, stiction=150.0)
    inhibited = _run_case("OPS-COLD-START-001-INHIBITED", 0.50, authorize=False)
    deterministic = json.dumps(healthy, sort_keys=True) == json.dumps(
        replay, sort_keys=True
    )
    result = {
        "revision": "stabilization-commissioning/DYN-C063-A",
        "geometry": {
            "vesselVolumeM3": VESSEL_VOLUME_M3,
            "vesselDiameterM": VESSEL_DIAMETER_M,
            "vesselLengthM": VESSEL_LENGTH_M,
            "initialPressureBara": INITIAL_PRESSURE_BARA,
            "sourcePressureBara": SOURCE_PRESSURE_BARA,
        },
        "healthy_dt_0_50": healthy,
        "healthy_dt_0_25": refined,
        "stuck_actuator": stuck,
        "inhibited_start": inhibited,
        "deterministicReplayMatches": deterministic,
        "reviewedMidScanMeanOpeningPercent": 100.0
        * _mean_linear_rate_limited_opening(0.125, 0.20, 0.50),
        "completionTimeSensitivitySeconds": _absolute_difference_or_none(
            healthy["completionTimeSeconds"],
            refined["completionTimeSeconds"],
        ),
        "peakPressureSensitivityBar": _absolute_difference_or_none(
            healthy["peakPressureBara"], refined["peakPressureBara"]
        ),
        "finalLevelSensitivityFraction": _absolute_difference_or_none(
            healthy["finalLiquidLevelFraction"],
            refined["finalLiquidLevelFraction"],
        ),
    }
    # Retain failed-case traces before evaluating acceptance, so a physical
    # readiness gap cannot be hidden by a report-construction exception.
    (ROOT / "cold-start.json").write_text(json.dumps(result, indent=2))
    assert abs(result["reviewedMidScanMeanOpeningPercent"] - 17.75) <= 1.0e-12
    assert healthy["state"] == "COMPLETED"
    assert refined["state"] == "COMPLETED"
    assert deterministic
    assert result["completionTimeSensitivitySeconds"] <= 0.50
    assert result["peakPressureSensitivityBar"] <= 0.25
    assert result["finalLevelSensitivityFraction"] <= 0.01
    for case in (healthy, refined):
        assert case["nativeEnergyReportComplete"]
        assert case["nativeMaximumRelativeEnergyResidual"] <= ENERGY_LIMIT
        assert case["relativeIndependentEnergyResidual"] <= ENERGY_LIMIT
        assert case["relativeVolumeResidual"] <= 1.0e-5
        assert case["maxAbsMassResidualKg"] <= 1.0e-8
        assert case["maxComponentResidualMol"] <= 1.0e-8
        assert 0.10 <= case["finalLiquidLevelFraction"] < 1.0
        assert case["peakPressureBara"] <= SOURCE_PRESSURE_BARA + 1.0e-9
    assert stuck["state"] == "FAILED"
    assert stuck["firstOutStepId"] == "CRACK-CHV-100"
    assert stuck["finalValveOpeningPercent"] == 0.0
    assert inhibited["state"] == "FAILED"
    assert inhibited["failureReason"] == "Timeout waiting for operator authorization"
    assert inhibited["admittedMassKg"] == 0.0
    return result


if __name__ == "__main__":
    print(json.dumps(execute(), indent=2))
