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

When a liquid begins to boil, latent heat can make the equilibrium enthalpy
rise steeply over a small temperature interval. The [mixture PH solver](../../thermodynamicoperations/README.md#fixed-temperature-entropy-and-fixed-pressure-enthalpy)
uses the temperatures already evaluated on each side of the target to limit
overshoot. For wet feeds that can split into gas, oil and water, enable the
multiphase check before running the inlet stream so the inlet enthalpy and
valve outlet use the same phase policy.

## Valid range of the outlet pressure

The outlet pressure must be above absolute zero. `setOutletPressure(value)` uses bara unless another unit was set
before, and `setOutletPressure(value, unit)` converts the value before the check:

| Setting | Absolute pressure | Result |
|---|---:|---|
| `setOutletPressure(0.5, "bara")` | 0.5 bara | Accepted |
| `setOutletPressure(-0.5, "barg")` | 0.51325 bara | Accepted |
| `setOutletPressure(0.0, "bara")` | 0 bara | `IllegalArgumentException`, the last setting is kept |
| `setOutletPressure(-5.0, "bara")` | -5 bara | `IllegalArgumentException`, the last setting is kept |

An outlet pressure that is **calculated** from Kv and opening, or from `setDeltaPressure`, can still become zero or
negative when the flow or the drop is too large. The valve then logs a warning and the run continues, because a recycle
can pass through such a state. Check the solved flowsheet with `ProcessValidator.nonPositivePressureIssues(process)`.
It reads the outlet streams of every unit. `runProcess` and the study tools use the same check and fail the quality
gate with `NON_POSITIVE_PRESSURE`.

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
Specify the **full-open** coefficient. The valve applies the travel characteristic
to obtain the effective Kv used for the pressure calculation. For unchoked,
turbulent liquid flow without reducers, the IEC pressure drop in bar is
$(\rho/999.103)(Q/K_{v,\mathrm{eff}})^2$, with density in kg/m³ and actual inlet
flow in m³/h. At half travel a linear valve therefore has four times its
full-open pressure drop at the same flow and density.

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

For a tabulated Cv or Kv characteristic the default interpolation between vendor points
is monotone cubic Hermite. Select `TabulatedValveCharacteristic.Interpolation.LINEAR`
in the constructor or the network edge's three-argument `setChokeOpeningCurve` to
interpolate linearly. Both modes normalize to the coefficient at the final point.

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

For the `IEC 60534` gas-sizing method, set the vendor's trim-specific factor with
`design.setxT(factor)` after selecting the sizing method. The `calcValveSize()`
result reports `xT`, `xTFromDefault` and the dimensionless
`chokePressureDropRatio` (`Fgamma * xT`). The untouched legacy value 0.137
returns an `xTWarning` because it can materially change the required flow
coefficient and choking classification. Use the vendor's data for the actual
trim and opening.

The default warning includes a deliberately illustrative comparison: at pressure-drop
ratio 1/3 and `Fgamma` near 0.86, inherited `xT = 0.137` requires roughly twice
as much Kv as `xT = 0.70` with choking enabled. The latter is only a comparison
factor, not an assumed or vendor-qualified globe-valve trim. `xTAssumption`
identifies `LEGACY_DEFAULT` versus `SPECIFIED_FACTOR`. For positive, finite gas
sizing with choking enabled and an inherited factor, `xTIllustrativeReference`,
`xTIllustrativeChokePressureDropRatio` and `KvRatioToIllustrativeXt` report the
comparison at the actual gas state and opening (required Kv divided by the Kv
with the illustrative factor). This is a sensitivity, not a replacement sizing
result. The reference fields are absent for explicit factors or disabled choking.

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

For a flowing gas valve with positive pressure drop and the basic IEC 60534
method, the design JSON and process sizing report expose
`currentIecGasSizingBasis`. This describes the current required-Cv screening,
not historical design dimensions. The solved-process quality gate reports
`VALVE_XT_DEFAULT` when the factor is inherited, even if an installed Cv was
supplied. An explicitly supplied 0.137 is distinguishable from the default;
a transient rollback or serialized checkpoint preserves that distinction.
For older checkpoints without provenance, the legacy number is conservatively
reported as inherited. Liquid sizing and other sizing methods are not assigned
this diagnostic.

For process JSON, use the valve's `mechanicalDesign` object with
`valveSizingStandard` equal to `IEC 60534` and the dimensionless `xT` from
the trim data. Both JSON member orders are accepted. Replay definitions
preserve the selected basic method and an explicit xT, and omit xT when it was
inherited, so replay cannot turn the legacy assumption into vendor data.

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

## Safety valves in a steady-state flowsheet

In Java, a steady-state `SafetyValve` passes its complete inlet stream at any pressure. That suits an
inlet stream that is a relief load by itself. Call `setClosedBelowSetPressure(true)` for a valve that
sits beside other equipment: it then has no flow until the inlet pressure reaches `pressureSpec`.
In process JSON this is the default when `pressureSpec` is given. See the
[JSON guide](../../integration/web_api_json_process_builder.md#safety-valves) for the relief cases
fire, blocked outlet and thermal expansion and the orifice that covers them.

## Transient safety valve lift

With steady-state calculation disabled, `SafetyValve` opens linearly from
the set pressure to full lift. When pressure falls, the model interpolates
from the highest lift attained in this cycle to zero at the reseat pressure.
A partial pressure recovery follows that same line until the previous peak.
At reseat, the next cycle starts closed. Touching the set pressure without
lifting does not start a closing cycle.

For a simulated valve set at 60 bara, fully open at 66 bara with 7% blowdown,
the reseat pressure is 55.8 bara. After full lift, the predicted openings at
61 and 58 bara are 50.98% and 21.57%. These are values of the idealized
characteristic. Actual lift, capacity and dynamic response require independent
validation against the equipment data.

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
