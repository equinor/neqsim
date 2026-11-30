---
title: Valve Equipment
description: >-
  Verified NeqSim examples for throttling valves, negative differential
  pressure handling, valve flow coefficients, characteristics, mechanical
  design, and dynamic travel.
keywords: "valve, throttling valve, control valve, Joule-Thomson, Cv, Kv, pressure drop, negative differential pressure, choke, mechanical design"
---

NeqSim represents pressure letdown and control-valve calculations with classes in
`neqsim.process.equipment.valve`. This page focuses on the current
`ThrottlingValve` API. For pressure-safety valves and production-choke
correlations, use the dedicated guides linked below.

## Available valve classes

| Class | Purpose |
|---|---|
| `ThrottlingValve` | Isenthalpic pressure letdown, specified outlet pressure, or Cv/Kv-based calculation |
| `ControlValve` | Named specialization of `ThrottlingValve` for control applications |
| `SafetyValve` | Scenario-based relieving valve with transient opening and blowdown behavior |
| `SafetyReliefValve` | Dynamic PSV model with configurable opening law and rated Cv |
| `BlowdownValve` | Timed emergency blowdown-valve opening |
| `ESDValve` | Emergency-shutdown valve with stroke-time behavior |

There is no `ChokeValve` class. Represent a production choke with
`ThrottlingValve` and select a multiphase choke model through its
`ValveMechanicalDesign` object.

## Complete pressure-letdown example

The following program creates a gas stream, flashes it through a valve, and
checks the defining isenthalpic relationship. Pressure units are absolute.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class ValveLetdownExample {
  private static final Logger logger = LogManager.getLogger(ValveLetdownExample.class);

  private ValveLetdownExample() {}

  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 80.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");

    Stream inlet = new Stream("feed", fluid);
    inlet.setFlowRate(10_000.0, "kg/hr");
    inlet.setTemperature(30.0, "C");
    inlet.setPressure(80.0, "bara");
    inlet.run();

    double inletEnthalpy = inlet.getFluid().getEnthalpy("J/mol");
    double inletTemperature = inlet.getTemperature("C");

    ThrottlingValve valve = new ThrottlingValve("PV-100", inlet);
    valve.setOutletPressure(30.0, "bara");
    valve.run();

    double outletEnthalpy = valve.getOutletStream().getFluid().getEnthalpy("J/mol");
    double outletTemperature = valve.getOutletStream().getTemperature("C");
    double enthalpyResidual = outletEnthalpy - inletEnthalpy;

    logger.info("Outlet temperature: {} C", outletTemperature);
    logger.info("Temperature change: {} K", outletTemperature - inletTemperature);
    logger.info("Molar-enthalpy residual: {} J/mol", enthalpyResidual);
  }
}
```

The outlet temperature is calculated by an isenthalpic flash. The sign and
magnitude of the Joule–Thomson temperature change depend on the fluid,
temperature, pressure, and thermodynamic model.

## Requested outlet pressure above the inlet

A throttling valve is a pressure-letdown device: it does not add shaft work or
compress the fluid. `ThrottlingValve` nevertheless accepts a specified outlet
pressure above the inlet by default. The `acceptNegativeDP` flag controls how
that requested **thermodynamic pressure state** is handled; it does not enable a
reverse-flow calculation.

| Requested pressure | `acceptNegativeDP` | Outlet thermodynamic pressure | Hydraulic driving differential |
|---|---:|---|---|
| `Pout <= Pin` | either value | Requested `Pout` | `Pin - Pout` |
| `Pout > Pin` | `false` | Clamped to `Pin` | Zero |
| `Pout > Pin` | `true` (default) | Requested `Pout` is retained | Zero |

Use `setAcceptNegativeDP(false)` for a one-way pressure-letdown model that
must not report an outlet pressure above its inlet:

```java
ThrottlingValve valve = new ThrottlingValve("PV-100", inlet);
valve.setOutletPressure(85.0, "bara");
valve.setAcceptNegativeDP(false);
valve.run();
```

With the flag set to `true`, a higher requested outlet pressure can represent
a boundary condition owned by another model. NeqSim retains that pressure for
the outlet thermodynamic state, but the valve hydraulic calculation clips the
driving differential to zero. This setting does **not** calculate compressor
work, valve reverse flow, or a bidirectional network solution. Model those
effects with the appropriate equipment or network formulation.

## Cv, Kv, and valve opening

When running a valve directly with a fresh flowing inlet stream, the valve runs the
inlet specification before evaluating its phase and sizing properties. Direct and
flowsheet runs therefore use the same equilibrium inlet for a given sizing method,
opening and pressure-drop ratio factor.

`Cv` uses the US convention and `Kv` the SI convention. NeqSim stores the
coefficient internally as Kv and converts with $C_v = 1.156K_v$.

```java
ThrottlingValve valve = new ThrottlingValve("FV-100", inlet);
valve.setCv(150.0, "US");
valve.setPercentValveOpening(50.0);

double cvUS = valve.getCv("US");
double kvSI = valve.getCv("SI");
double opening = valve.getPercentValveOpening();
```

Setting an outlet pressure and calling `run()` performs a specified-pressure
letdown. To solve outlet pressure from the inlet flow, coefficient, and opening,
set the Cv/Kv and call `setIsCalcOutPressure(true)` before running the valve.
The result depends on the selected gas/liquid sizing behavior and valid inlet
physical properties. The legacy `default` sizing strategy leaves choked-flow
capacity limiting disabled, which keeps the forward flow and reverse pressure
calculations continuous and mutually invertible. The named `IEC 60534`,
`IEC 60534 full`, and `prod choke` strategies enable the limit by default. Set
the intended behavior explicitly after selecting the sizing strategy when the
service and configured $x_T$ require it:

```java
valve.setAllowChoked(true);
```

When capacity limiting is enabled and the requested flow reaches the choked
limit, downstream pressure is no longer uniquely determined by flow and Kv
alone.

Initialize the inlet at the design conditions (for example, `inlet.run()`)
before calling `autoSize(safetyFactor, designOpeningPercent)`. Sizing preserves
the inlet flow, phase split, density, compressibility factor and heat-capacity
ratio. In particular, it must not reset an already flashed rich-gas inlet while
restoring an unchanged flow rate. A Cv copied with `setCv(sizedValve.getCv())`
then reproduces the same forward flow when the initialized inlet, opening,
sizing method, gas/liquid selection and correction settings are the same.

`calculateOutletPressure(adjustedKv)` and `getOutletPressure()` return **bara**.
Internally calculated absolute pressures are converted to the configured unit
before applying them, including when the original setpoint used `barg` or
`kPa`. This applies to both steady-state and transient calculations and avoids
adding atmospheric pressure twice. Use `getOutletStream().getPressure(unit)`
to read the resulting stream pressure in another unit. The one-argument
`setOutletPressure(value)` continues to use the previously configured unit;
use the two-argument setter when supplying a value in a different unit.

## Valve characteristic and mechanical design

The inherent characteristic belongs to `ValveMechanicalDesign`, not directly to
`ThrottlingValve`. Supported strings include `linear`, `equal percentage`, and
`quick opening`.

```java
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;

ThrottlingValve valve = new ThrottlingValve("PCV-101", inlet);
valve.setOutletPressure(60.0, "bara");
valve.run();

ValveMechanicalDesign design = valve.getMechanicalDesign();
design.setValveCharacterization("equal percentage");
design.setValveSizingStandard("IEC 60534");
design.calcDesign();

String characteristic = design.getValveCharacterization();
int ansiClass = design.getAnsiPressureClass();
double nominalSize = design.getNominalSizeInches();
double actuatorThrust = design.getRequiredActuatorThrust();
double totalWeight = design.getWeightTotal();
```

Mechanical-design results are preliminary sizing estimates. Review the selected
standard, service, correction factors, material requirements, vendor data, and
project design basis before engineering use.

## Production chokes

Use `ThrottlingValve`; configure the choke correlation through the existing
mechanical-design object. Do not import or instantiate `ChokeValve`.

```java
ThrottlingValve choke = new ThrottlingValve("Production choke", wellStream);
choke.setOutletPressure(30.0, "bara");

ValveMechanicalDesign design = choke.getMechanicalDesign();
design.setValveSizingStandard("Sachdeva");
design.setChokeDiameter(32.0, "64ths");
design.setChokeDischargeCoefficient(0.84);
```

The available multiphase methods and their input assumptions are documented in
[Multiphase Choke Flow Models](../MultiphaseChokeFlow.md).

## Dynamic valve travel

`ThrottlingValve` supports linear travel or a first-order lag. The current and
requested openings are separate during a transient. With physical-step UUID
idempotency enabled, a zero-duration hydraulic evaluation does not consume the
one actuator advance of a later positive interval. Repeating the same UUID after
that positive interval does not move the actuator again.

```java
import java.util.UUID;
import neqsim.process.equipment.valve.ValveTravelModel;

valve.setCalculateSteadyState(false);
valve.setTravelModel(ValveTravelModel.LINEAR_RATE_LIMIT);
valve.setTravelTime(10.0);
valve.setPercentValveOpening(20.0);
valve.setTargetPercentValveOpening(80.0);

valve.runTransient(1.0, UUID.randomUUID());

double currentOpening = valve.getPercentValveOpening();
double targetOpening = valve.getTargetPercentValveOpening();
```

For an on/off emergency function with a prescribed stroke time, use `ESDValve`.
For blowdown activation logic, use `BlowdownValve`.

## Fast enthalpy flash in transient runs

In `runTransient` a valve that is not isothermal finds its outlet state with a pressure-enthalpy flash. A profile of
a dynamic process with three valves, two separators and a compressor (13-component SRK gas condensate, 6,000
one-second steps, 2026-11-29) put 40 % of the run in that flash: it starts from the inlet temperature in every step
and took 7 temperature iterations, each a full flash of the fluid object.

`setFastEnthalpyFlashEnabled(true)` finds the outlet temperature with `CubicEosEnthalpyFlash`, a pressure-enthalpy
flash on the flat-array kernels of the [batch flash](../../thermo/batch_flash.md) that starts from the outlet
temperature of the previous step. The outlet fluid is then produced by one ordinary `TPflash` at that temperature
and accepted only when its enthalpy equals the inlet enthalpy within 1e-6 K (one corrected flash is tried first).
Otherwise the ordinary pressure-enthalpy flash runs.

```java
ThrottlingValve valve = new ThrottlingValve("inlet valve", feed);
valve.setOutletPressure(30.0);
valve.setCalculateSteadyState(false);
valve.setFastEnthalpyFlashEnabled(true);
// ... add to a ProcessSystem, run() and runTransient() ...
String status = valve.getFastEnthalpyFlashStatus(); // "fast enthalpy flash in 3 kernel flashes"
```

In a JSON process definition it is a property of the valve unit, written back by `toJson()` when it is on:
`"properties": {"outletPressure": [30.0, "bara"], "fastEnthalpyFlashEnabled": true}`. Both forms are covered by
`ThrottlingValveFastEnthalpyFlashTest`.

- It applies to SRK and PR fluids with the classic mixing rule (2) that contain only hydrocarbons and inert gases.
  With water, glycol, alcohols, CPA or another mixing rule the ordinary flash runs and the results are unchanged;
  `getFastEnthalpyFlashStatus()` then starts with `ordinary PH flash:` and gives the reason.
- Steady-state `run()` and isothermal valves are not affected. The default is off.
- Valve transient checkpoints retain the enabled flag, last flash diagnostic and warm-start temperature and slope.
  On rollback, the kernel and work arrays are discarded and the kernel is reconstructed from the restored fluid
  on the next applicable step. The rollback/replay regression is in `ThrottlingValveFastEnthalpyFlashTest`.
- The kernel copies the fluid model on first use. After changing interaction parameters during a simulation call
  `setFastEnthalpyFlashEnabled(true)` again.

Measured 2026-11-29 with `ThrottlingValveFastEnthalpyFlashBenchmark` (the process above, feed stepped between 18 and
22 t/h every 200 steps, 2,000 one-second steps, fastest of three runs, 4 cores):

| Valve flash | Time per step | Speed-up |
| --- | --- | --- |
| Ordinary pressure-enthalpy flash | 5.05 ms | |
| Fast enthalpy flash | 3.81 ms | 1.32x |

All 18,000 valve steps took the fast path. Over the whole transient the two runs differed by at most 1.4e-9 K in a
valve outlet temperature and 4.5e-12 relative in separator pressure; the liquid level was identical. The gain is
bounded by the valves' share of the run: separators, compressors and streams are untouched.

Two repeated calculations were removed from every transient step, for all fluids and without an option. The valve
no longer recalculates viscosity, conductivity and surface tension of its inlet when only the flow rate has changed
(`initThermoProperties()` instead of `initProperties()`), and the separator no longer runs its inlet mixer a second
time at the end of a step, because the next evaluation runs it first. Measured 2026-11-29 on the process above
against the code before the change (three alternating runs of 1,500 steps each): 5.57 to 5.22 ms per step with the
ordinary flash and 4.36 to 3.98 ms with the fast enthalpy flash. Step-by-step trajectories of five cases (dry, with
the fast flash, with water, and with entrainment with and without the fast flash) are unchanged by the mixer change
and differ by at most 7e-11 relative from the valve change.

A kernel volume-internal energy flash for the separator was evaluated and left out: with the vessel state checked
by one ordinary flash it gained 6 to 8 % on this process, and its pressures differed by up to 5e-4 relative from
the ordinary volume-energy flash, which stops at a looser tolerance. The ordinary flash already starts each step
from the previous state; forcing its warm-start option changed neither results nor run time.

## Passive check-valve dispatch

`CheckValve` uses the same ideal non-return gate for `run()`, `run(UUID)` and
`runTransient(dt, UUID)`. Declare the actual downstream pressure boundary before
execution. The valve opens only for a positive forward differential pressure at
or above `getCrackingPressure()`. That threshold is a pressure **difference in
bar**; port pressures are absolute and are read in bara, independently of setter
units. A previous zero-flow outlet does not replace the downstream pressure with
an estimated default.

An ideally seated valve publishes exact zero outlet flow and retains its native
Cv. In pressure-driven transient mode it also publishes zero upstream withdrawal;
a later forward pressure difference can recover from a valid zero-demand stream
using retained intensive state and the native Cv/choking calculation. Steady
prescribed inlet flow is not an invented valve inventory: if a valve closes, the
surrounding steady network must reconcile that boundary or report no steady
solution. The check valve is kept active so that it can reopen.

This is an instantaneous passive threshold model. It rejects external controllers
and configured actuator-travel models rather than silently overriding them.
Disc dynamics, slam, leakage and reverse rotation are outside its scope. The
cracking threshold does not add a manufacturer pressure-loss curve. The owned
snapshot restores passive state and native valve state while retaining stream
identities; upstream inventory remains owned by its source unit.

For algebraic network root trials, `calculateMolarFlow()` applies the same passive
gate and delegates to the shared native Cv calculation without a TP or PH flash.
A detached normalized intensive workspace supports valid zero/tiny/positive seed
throughputs while leaving connected port state untouched. The query does not publish actual withdrawal,
advance time or provide physical-step execution credit. Run the valve normally
after convergence to obtain actual flow and enthalpy evidence.

`CheckValveDispatchTest` covers actual ProcessSystem/UUID dispatch, pressure units,
zero-flow recovery, snapshot restoration and finite/nonnegative input validation.

## Physical and numerical checks

For every valve calculation, verify:

- the requested outlet pressure and `acceptNegativeDP` setting match the intended pressure-boundary model;
- mass flow is conserved;
- a normal throttling calculation preserves specific enthalpy within numerical tolerance;
- temperature and phase changes are physically plausible for the selected fluid model;
- Cv/Kv units and pressure basis are explicit;
- choked-flow and laminar-flow assumptions match the service;
- valve opening remains within configured minimum and maximum limits.

## Related documentation

- [Control Valves](control_valves.md)
- [Valve Mechanical Design](../ValveMechanicalDesign.md)
- [Multiphase Choke Flow Models](../MultiphaseChokeFlow.md)
- [HIPPS Implementation](../../safety/hipps_implementation.md)
- [Dynamic PSV sizing](../../safety/psv_dynamic_sizing_example.md)
- [Process equipment overview](README.md)
