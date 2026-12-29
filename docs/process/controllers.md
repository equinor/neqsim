---
title: Process Controllers and Logic
description: Runnable examples of adjusters, recycles, setters, calculators, PID controllers, and dynamic control blocks in NeqSim.
---

# Process Controllers and Logic

Use steady-state utilities to satisfy process specifications and dynamic controllers to update
actuators from measured signals. These have different execution and connection requirements.

## Table of Contents

- [Overview](#overview)
- [Named Controller Map](#named-controller-map)
- [Adjusters](#adjusters)
- [Recycles](#recycles)
- [Automatic recycle insertion](#automatic-recycle-insertion)
- [Setters](#setters)
- [Calculators](#calculators)
- [PID Controllers](#pid-controllers)
- [Native Dynamic Control Blocks](#native-dynamic-control-blocks)
- [Sampled MPC for a platform inlet choke](#sampled-mpc-for-a-platform-inlet-choke)
- [Process Logic](#process-logic)

## Overview

| Class | Package | Purpose |
| --- | --- | --- |
| `Adjuster` | `neqsim.process.equipment.util` | Iterate a manipulated variable toward a target |
| `Recycle` | `neqsim.process.equipment.util` | Update a tear stream until a recycle converges |
| `Setter` | `neqsim.process.equipment.util` | Apply supported constant pressure or temperature specifications |
| `Calculator` | `neqsim.process.equipment.util` | Execute a Java calculation callback |
| `ControllerDeviceBaseClass` | `neqsim.process.controllerdevice` | PID control using a measurement device |
| `TransferFunctionBlock`, `LogicBlock` | `neqsim.process.controllerdevice` | Signal dynamics and Boolean decisions |

Each Java block below is a complete Java 17 program. Save it using its public class name and run
with NeqSim and its dependencies on the classpath. Enable assertions with `java -ea` to check the
stated results. `ControllersAndWellsDocumentationTest` compiles and executes these exact blocks.

## Named Controller Map

Equipment supports tagged controller registration through `addController(tag, controller)`,
`getController(tag)`, and `getControllers()`. `setController(controller)` selects the legacy
primary controller and also registers it under its name. The first `addController` call also
selects a primary controller when none exists.

The map records associations; it does not implement arbitration between two outputs that both
request the same valve position. `ThrottlingValve` executes its primary controller. Use an
explicit control structure when several measurements must determine one actuator command.

Registering a controller with `ProcessSystem.add(controller)` makes it available to the
system-level transient scan. Equipment-owned controllers that already executed for the step's
UUID are not integrated a second time. System-level registration alone does not connect the
controller response to an actuator. The [PID example](#pid-controllers) demonstrates both the
actuator connection and registration.

## Adjusters

An adjuster is a steady-state specification solver. Register it after the equipment whose
result it measures. For a direct temperature specification, a heater's `setOutTemperature`
is sufficient. To solve for the required duty, use explicit getter, setter, and measurement
callbacks:

```java
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class HeaterDutyAdjusterExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    Heater heater = new Heater("heater", feed);
    heater.setDuty(10000.0); // W

    Adjuster adjuster = new Adjuster("outlet temperature specification");
    adjuster.setAdjustedEquipment(heater);
    adjuster.setTargetEquipment(heater);
    adjuster.setAdjustedValueGetter(() -> heater.getDuty());
    adjuster.setAdjustedValueSetter(value -> heater.setDuty(value));
    adjuster.setTargetValueCalculator(() -> heater.getOutletStream().getTemperature("C"));
    adjuster.setTargetValue(80.0); // C, matching the measurement callback
    adjuster.setMinAdjustedValue(0.0); // W, matching the manipulated variable
    adjuster.setMaxAdjustedValue(100000.0);
    adjuster.setTolerance(1.0e-5); // C

    ProcessSystem process = new ProcessSystem("heater specification");
    process.add(feed);
    process.add(heater);
    process.add(adjuster);
    process.run();

    // Check the physical target too: an adjuster can stop at a bound.
    assert adjuster.solved();
    assert Math.abs(heater.getOutletStream().getTemperature("C") - 80.0) < 1.0e-4;
    assert heater.getDuty() > 0.0 && heater.getDuty() < 100000.0;
    assert Math.abs(heater.getOutletStream().getFlowRate("kg/hr") - 1000.0) < 1.0e-6;
  }
}
```

The string-based API supports selected stream properties; it is not general property reflection.
For example, adjusted `"flow"` needs an explicit flow unit. A target `"temperature"` does not
select a built-in temperature measurement in the current `Adjuster`, so the callback above is
essential. Use callbacks for heater duty, component fractions, and other custom quantities.
See [Adjusters](equipment/util/adjusters.md) for the supported property contract.

## Recycles

Connect the recycle outlet to a **stream** that already feeds the upstream mixer. A mixer itself
is not a valid argument to `Recycle.setOutletStream`. This example recycles 25% of the mixed
flow and exports 75%. At convergence, export equals the fresh feed and recycle is one third of
that fresh feed.

```java
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.AccelerationMethod;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class MaterialRecycleExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("fresh feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    Stream tear = new Stream("recycle guess", fluid.clone());
    tear.setFlowRate(100.0, "kg/hr");

    Mixer mixer = new Mixer("mixer");
    mixer.addStream(feed);
    mixer.addStream(tear);
    Splitter splitter = new Splitter("product and recycle", mixer.getOutletStream());
    splitter.setSplitFactors(new double[] {0.75, 0.25});
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(splitter.getSplitStream(1));
    recycle.setOutletStream(tear);
    recycle.setTolerance(1.0e-8);
    recycle.setMaxIterations(100);
    recycle.setAccelerationMethod(AccelerationMethod.DIRECT_SUBSTITUTION);

    ProcessSystem process = new ProcessSystem("material recycle");
    process.add(feed);
    process.add(tear);
    process.add(mixer);
    process.add(splitter);
    process.add(recycle);
    process.run();

    assert recycle.solved();
    assert Math.abs(splitter.getSplitStream(0).getFlowRate("kg/hr") - 1000.0) < 1.0e-3;
    assert Math.abs(tear.getFlowRate("kg/hr") - 1000.0 / 3.0) < 1.0e-3;
    assert Math.abs(tear.getPressure("bara") - 20.0) < 1.0e-6;
  }
}
```

`DIRECT_SUBSTITUTION` is the default acceleration method. `WEGSTEIN` and `BROYDEN` are opt-in
alternatives; their benefit depends on the coupled variables and flowsheet. Current Wegstein
acceleration operates on composition, so it does not accelerate the pure-methane flow balance
above. Its default q bounds are -5 to 0, with a two-iteration warm-up. Both `ProcessSystem`
and `ProcessModel` also provide `setRecycleAccelerationMethod` to update all their recycle units.
See [Recycle Acceleration](../simulation/recycle_acceleration_guide.md) for tuning and diagnostics.

## Automatic recycle insertion

A loop wired straight back into an upstream mixer - no `Recycle` unit anywhere in it - is an
**implicit tear**. It still converges, because the surrounding sweep keeps re-evaluating it, but it
has no tolerance, no acceleration and no convergence report of its own. In a `ProcessModel` that is
worse: a stream produced by an area that runs *after* its consumer can only be closed by the outer
Gauss-Seidel pass, which has no relaxation setting, so the plant residual sits on a floor no
tolerance setting can reach.

`makeRecycles()` finds those loops and closes them:

| Method | Scope |
| --- | --- |
| `ProcessSystem.makeRecycles()` | Strongly connected components of one flowsheet |
| `ProcessModel.makeRecycles()` | Cross-area feedback streams, then every area |
| `makeRecycles(double tolerance)` | Same, with an explicit relative tear tolerance (default `1e-2`) |
| `setAutoRecycles(boolean)` | Do it automatically on `run()` / `runUntilConverged(...)` |

For each loop the inlet with the smallest **recycle ratio** - tear flow divided by the total flow
into the consuming unit - is swapped for a tear stream seeded from the current loop fluid, and a
`Recycle` is registered to close it. That ratio governs how fast a direct-substitution tear
contracts, so tearing a small side stream into a large mixer converges in a few passes where
tearing the main line would make the loop iterate on its own throughput. One edge is torn per
round and the loop structure is recomputed afterwards, so nested cycles get the tears they need
and no more - every extra tear is another sub-iteration at run time.

Each generated recycle starts on direct substitution with `setAdaptiveAcceleration(true)`, so it
upgrades itself to Wegstein only once its flow error stops contracting, and gets an absolute flow
tolerance at 1e-6 of the largest flow in its area, so a tear on a near-zero leg converges on its
absolute change instead of a relative error it can never meet.

Only inlets that can be rewired are torn - `Mixer` and `Manifold` expose
`replaceStream(int, StreamInterface)`. A loop that closes on any other equipment type is logged and
left untouched rather than silently mis-wired; route it through a mixer to make it tearable.

```java
import java.util.List;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class AutomaticRecycleExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(273.15 + 30.0, 50.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("ethane", 0.1);
    fluid.addComponent("n-heptane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");

    Mixer mixer = new Mixer("inlet mixer");
    mixer.addStream(feed);
    Separator separator = new Separator("separator", mixer.getOutletStream());
    Splitter splitter = new Splitter("gas splitter", separator.getGasOutStream());
    splitter.setSplitFactors(new double[] {0.9, 0.1});

    ProcessSystem process = new ProcessSystem("automatic recycle");
    process.add(feed);
    process.add(mixer);
    process.add(separator);
    process.add(splitter);
    process.run();

    // Close the loop implicitly: the recycle branch goes straight back to the mixer.
    mixer.addStream(splitter.getSplitStream(1));

    List<Recycle> created = process.makeRecycles();
    assert created.size() == 1;
    assert created.get(0).isAdaptiveAcceleration();
    assert created.get(0).getAbsoluteFlowTolerance() > 0.0;
    // The mixer now reads the generated tear stream, not the splitter outlet.
    assert mixer.getInletStreams().get(1) == created.get(0).getOutletStream();

    process.run();
    assert process.solved();
    double products = splitter.getSplitStream(0).getFlowRate("kg/hr")
        + separator.getLiquidOutStream().getFlowRate("kg/hr");
    assert Math.abs(products - 1000.0) < 1.0;

    // Idempotent: the loop is closed, so nothing more is inserted.
    assert process.makeRecycles().isEmpty();
  }
}
```

`makeRecycles()` seeds itself: if the flowsheet has streams without a fluid it runs once first, so
the call order is not the caller's problem. To drop the explicit call entirely, enable auto mode -
the first run then seeds and closes every implicit loop, and later runs use the generated tears:

```python
plant.setAutoRecycles(True)
plant.runUntilConverged(30)
```

Auto mode is **off by default**, because inserting a tear changes how an existing flowsheet
iterates and would silently move results in models that rely on the implicit-loop pass.

## Setters

`Setter` applies supported constant specifications with `addTargetEquipment` and `addParameter`.
It does not flash the target after changing its inputs: run the target afterward. Assign flow
directly with `Stream.setFlowRate`. Define feed composition on the thermodynamic system, in
component insertion order when using `setMolarComposition`.

```java
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Setter;
import neqsim.thermo.system.SystemSrkEos;

public class ConstantSpecificationExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("CO2", 0.10);
    fluid.setMixingRule("classic");
    fluid.setMolarComposition(new double[] {0.98, 0.02});
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");

    Setter setter = new Setter("feed specifications");
    setter.addTargetEquipment(feed);
    setter.addParameter("temperature", "C", 40.0);
    setter.addParameter("pressure", "bara", 30.0);
    setter.run();
    feed.run();

    assert Math.abs(feed.getTemperature("C") - 40.0) < 1.0e-8;
    assert Math.abs(feed.getPressure("bara") - 30.0) < 1.0e-8;
    assert Math.abs(feed.getFlowRate("kg/hr") - 1000.0) < 1.0e-6;
    assert Math.abs(feed.getFluid().getComponent("CO2").getz() - 0.02) < 1.0e-10;
  }
}
```

Composition specification changes the input definition. To model physical injection or removal,
include the corresponding material streams and equipment in the flowsheet. The available
`MoleFractionControllerUtil` modifies component inventory and is described in
[Calculators and Setters](equipment/util/calculators.md); there is no `MoleFractionSetter` class.

## Calculators

Use `Calculator.setCalculationMethod` with a Java callback. Register whole equipment objects
as inputs and output; `setExpression` and property-name overloads are not part of this API.
Here a separate auxiliary-feed specification is set to 10% of a main-feed mass rate.

```java
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class FlowSpecificationCalculatorExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream mainFeed = new Stream("main feed", fluid);
    mainFeed.setFlowRate(1000.0, "kg/hr");
    Stream auxiliaryFeed = new Stream("auxiliary feed", fluid.clone());
    auxiliaryFeed.setFlowRate(1.0, "kg/hr");

    Calculator calculator = new Calculator("auxiliary feed specification");
    calculator.addInputVariable(mainFeed);
    calculator.setOutputVariable(auxiliaryFeed);
    calculator.setCalculationMethod((inputs, output) -> {
      Stream source = (Stream) inputs.get(0);
      Stream target = (Stream) output;
      target.setFlowRate(0.10 * source.getFlowRate("kg/hr"), "kg/hr");
      target.run();
    });

    ProcessSystem process = new ProcessSystem("calculated feed specification");
    process.add(mainFeed);
    process.add(calculator);
    process.run();

    assert Math.abs(auxiliaryFeed.getFlowRate("kg/hr") - 100.0) < 1.0e-6;
    assert Math.abs(mainFeed.getFlowRate("kg/hr") - 1000.0) < 1.0e-6;
    assert Math.abs(auxiliaryFeed.getTemperature("C") - 25.0) < 1.0e-6;
  }
}
```

This callback establishes the rate of an independent source; splitting one feed into products
requires a `Splitter`. Registered calculator inputs and outputs also describe graph dependencies.
Validate callback results explicitly, because callback exceptions are logged by `Calculator`.

## PID Controllers

Use `ControllerDeviceBaseClass` with a transmitter. `setControllerParameters(Kp, Ti, Td)` takes
gain, integral time in seconds, and derivative time in seconds. `Ti` is not an integral gain.
With an explicit engineering unit, the controller uses measurement minus set point as its error;
`setReverseActing(true)` reverses the output response. Select the action from the actual process
and actuator response.

If the set point has no unit, the error is in percent of the transmitter range
(`setMinimumValue`, `setMaximumValue`). Output limits, anti-windup and the first step are the same
in both cases: an error that is already there at the start only gives the integral part.

`autoTuneStepResponse(processGain, timeConstant, deadTime, tuneDerivative)` tunes from a step test
and `autoTune(ultimateGain, ultimatePeriod, tuneDerivative)` from a test with sustained swings.

- With `tuneDerivative` false, the PI values of Ziegler and Nichols are used: `0.9 T/(K L)` and
  `L/0.3` from a step test, `0.45 Ku` and `Pu/1.2` from sustained swings.
- The sign of the process gain sets the direction. A positive gain means that the measured value
  rises with the output, and gives reverse acting. Give a negative gain when the measured value
  falls, for example pressure upstream of a valve that opens. `autoTune` cannot know the direction.
- `setStepResponseTuningMethod(StepResponseTuningMethod.SIMC)` gives a much calmer loop. For a gain
  of 0.5, a time constant of 20 s and a dead time of 4 s, PI control has 2 % overshoot after a set
  point step with `SIMC`, and 58 % with the default `CLASSIC`.

The example initializes a valve at 50% opening, then performs one dynamic step with pressure
above set point. The controller opens the valve to 51%. The imposed feed pressure stays fixed:
this verifies wiring and action, while pressure regulation requires upstream inventory dynamics.

```java
import java.util.UUID;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class PressureControllerWiringExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 25.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    ThrottlingValve valve = new ThrottlingValve("pressure valve", feed);
    valve.setOutletPressure(10.0, "bara");
    valve.setPercentValveOpening(50.0);

    PressureTransmitter transmitter = new PressureTransmitter("PT-100", feed);
    transmitter.setUnit("bara");
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC-100");
    controller.setTransmitter(transmitter);
    controller.setControllerSetPoint(20.0, "bara");
    controller.setControllerParameters(2.0, 10.0, 0.0);
    controller.setReverseActing(false);
    controller.setOutputLimits(0.0, 100.0);
    valve.setController(controller);

    ProcessSystem process = new ProcessSystem("pressure controller wiring");
    process.add(feed);
    process.add(valve);
    process.add(controller);
    process.run(); // Initialize outlet state and valve sizing before the dynamic step.
    valve.setCalculateSteadyState(false);
    process.runTransient(1.0, UUID.randomUUID());

    assert valve.getController("PC-100") == controller;
    assert valve.getControllers().contains(controller);
    assert Math.abs(controller.getMeasuredValue("bara") - 25.0) < 1.0e-8;
    assert Math.abs(controller.getResponse() - 51.0) < 1.0e-8;
    assert Math.abs(valve.getPercentValveOpening() - 51.0) < 1.0e-8;
    assert valve.getOutletStream().getFlowRate("kg/hr") > 0.0;
  }
}
```

For time series, call `process.runTransient(dt, UUID.randomUUID())` once per physical step,
with `dt` in seconds. Read the measured value, `getControllerSetPoint`, and `getResponse` for
results. Reuse a UUID only for repeated evaluations of the same physical step.

When an opt-in sampled transmitter uses its default unit, percent-domain PID scaling is calculated from the held value
already selected for that scan. The controller does not read the mutable instrument chain a second time. For a sampled
vessel-level loop, the scan order is scheduled events and field inputs, instrument sample, equipment and equipment-owned
controller, standalone controllers not already executed, then history and alarm evaluation. The held level is therefore
the start-of-step value and the updated vessel inventory appears on the next scan.

The public synthetic separator-level regression uses a 2.2 m diameter by 7.0 m separator at 55 bara, a 20 to 28 kg/s
wet-gas feed step, one-second scans, a direct-acting PID (`Kp = 0.8`, `Ti = 120 s`) and a liquid valve with a 4 s travel
time constant. It is a numerical qualification fixture, not proposed plant tuning.

| 30 s result | Observed | Test limit |
| --- | ---: | ---: |
| Peak total level fraction | 0.51223755 | 0.513 |
| Peak liquid-valve opening | 51.08374% | 51.1% |
| Held-sample peak absolute error | 0.01193237 | 0.012 |
| Level IAE | 0.18775940 fraction-s | 0.19 fraction-s |
| Controller-output travel | 1.08374023 percentage points | 1.09 percentage points |
| Maximum component inventory residual per step | 3.64e-12 mol | 1e-8 mol |

The fixture also requires exact rejected-step replay, exact next-step serialization/restart agreement, bit-for-bit
repeatability between independent chains, physical bounds, and one shared held sample across the controller event log
and process history. It does not establish vendor sizing, alarm/trip margins, SIL, independence, voting, or project
acceptance.

The corresponding pressure-inventory fixture uses the same public wet-gas basis and separator geometry. The separator
gas inventory is the pressure capacitance: a fixed-volume/internal-energy flash advances pressure from the discrete
component and energy balances. A sampled `PressureTransmitter` drives an engineering-unit PID (`Kp = 6.0`,
`Ti = 30 s`) attached to a `PressureControlValve` with a 4 s travel time constant and a fixed 45 bara downstream
boundary. A 20 to 28 kg/s feed step is run for 70 one-second scans. This is a public numerical reference case, not
proposed plant tuning or a general pressure-flow network qualification.

| 70 s result | Observed | Test limit |
| --- | ---: | ---: |
| Peak separator pressure | 56.67285 bara | 56.68 bara |
| Final separator pressure | 55.71307 bara | 55.72 bara |
| Peak gas-PCV opening | 71.36980% | 71.38% |
| Held-sample peak absolute error | 1.67285 bar | 1.68 bar |
| Pressure IAE | 84.53193 bar-s | 84.6 bar-s |
| Controller-output travel | 21.36980 percentage points | 21.38 percentage points |
| Default 2% settling-band time | 53 s | 53 s |
| Maximum component inventory residual per step | 7.28e-12 mol | 1e-8 mol |
| Maximum relative energy residual | 3.70e-6 | 5e-6 |
| Maximum relative fixed-volume residual | 5.07e-7 | 1e-6 |

The qualification also requires a shared start-of-step pressure across the controller event and process history, exact
rollback/replay, exact serialization/restart, deterministic independent repeat, and 1.0/0.5 s refinement. At 10 s,
the refined pressure differs by less than 0.05 bar and PCV opening by less than 0.35 percentage point. The fixed
downstream pressure remains an algebraic boundary; this fixture does not establish a simultaneous plant-wide
pressure-flow solve, compressor response, linepack, relief/depressuring sizing, alarm/trip margins or safety credit.

### Reading a PI step response with automatic substeps

A single `ProcessSystem.runTransient()` call can advance the plant through several shorter intervals.
Check `getLastTransientSubstepCount()` and compare the controller's `getEventLog()` before and after the call.
For a valve that evaluates its controller on each substep, the first event records the first requested opening.
After the call, `getResponse()` reports the last request and `getPercentValveOpening()` reports the valve's
actual position. Travel limits can clip an intermediate request even when the final position is inside the limits.

For the default percent-of-span PI calculation with direct action, no dead band and integral time Ti > 0,
the change in requested opening relative to the current valve position is
`Kp × [(e − e_previous) + e × h / Ti]`. Here e is measurement minus set point as a percentage of transmitter
span, and h is the elapsed time between controller events. Use the event interval for this calculation.

In the [separator pressure example](https://github.com/EvenSol/NeqSim-Colab/blob/5dd2e9b381c11b13d5028849c6fca087063f1b3a/notebooks/process/process_control_with_neqsim.ipynb)
a step from 5.0 to 4.6 bara on a 1–10 bara transmitter gives an initial error of 4.44 percentage points.
With Kp = 174 and Ti = 16 s, the 2 s output interval contains six evaluations spaced about 0.333 s apart.
Starting near 50% opening, the first request is about 839%, which the valve limits to 95%.
The pressure then drops to about 4.968 bara. The proportional term becomes negative and outweighs the
positive integral increment, so the second request falls to about 48.56%. The last request is about 60.93%.

The net travel over 2 s can therefore shrink as gain increases. Compare the first request, intermediate
clipping and final position separately when checking gain sensitivity. The number of substeps depends
on the model and operating point. These example gains illustrate saturation and are not tuning guidance.

## Ratio-control physical-step orchestration

Register a `RatioControllerStructure` explicitly when a held reference measurement must set a PID setpoint once per
physical step. `ProcessSystem` runs registered control structures after equipment and before the standalone-controller
phase. It passes the process UUID unchanged, coalesces duplicate structure registrations by object identity, and skips a
standalone controller that the structure already advanced with that UUID.

```java
import java.util.UUID;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.structure.RatioControllerStructure;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowRatioMeter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class RatioControlExample {
  private static Stream feed(String name, double rate) {
    SystemSrkEos gas = new SystemSrkEos(298.15, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream stream = new Stream(name, gas);
    stream.setFlowRate(rate, "kg/hr");
    stream.run();
    return stream;
  }

  public static void main(String[] args) {
    Stream numerator = feed("Numerator", 800.0);
    Stream denominator = feed("Denominator", 200.0);
    ProcessSystem process = new ProcessSystem("Ratio control");
    UUID physicalStepId = UUID.randomUUID();
    FlowRatioMeter reference = new FlowRatioMeter(
        "FIT-201", numerator, denominator, FlowRatioMeter.FlowBasis.MASS);
    reference.setTransientSamplingEnabled(true);

    ControllerDeviceBaseClass ratioController = new ControllerDeviceBaseClass("RIC-201");
    ratioController.setTransmitter(reference);
    ratioController.setUnit("dimensionless");
    ratioController.setControllerParameters(1.0, 10.0, 0.0);

    RatioControllerStructure ratio =
        new RatioControllerStructure("RATIO-201", ratioController, reference);
    ratio.setRatio(1.5);

    process.add(reference);
    process.add(ratioController);
    process.add(ratio);
    process.runTransient(1.0, physicalStepId);
    assert Math.abs(reference.getTransientSample("dimensionless") - 4.0) < 1e-10;
    assert Math.abs(ratioController.getControllerSetPoint() - 6.0) < 1e-10;
    assert ratioController.getEventLog().size() == 1;

    process.runTransient(1.0, physicalStepId);
    assert ratioController.getEventLog().size() == 1;
  }
}
```

When the reference implements `TransientMeasurementDevice` and holds the current UUID, the structure uses that held
value; otherwise it preserves the legacy direct-read path. Invalid UUIDs, non-positive/non-finite time steps, non-finite
ratio inputs, setpoints, or controller outputs fail before the structure publishes completion. Reusing the same UUID
does not advance the ratio structure or PID twice.

The public regression uses a measured numerator/denominator ratio of 4.0 and multiplier 1.5, so the expected PID
setpoint is exactly 6.0 on mass (`kg/hr`), molar (`mole/sec`), and actual-volume (`m3/hr`) bases. A separate 0.5 s scan
with linear drift of 0.2 unit/s requires one shared held value of 4.1 in the structure, PID event log, and process
history, a setpoint of 6.15, and dimensionless IAE of 1.025 for that scan. It also requires exact rollback/replay,
serialization continuation, and one PID event for a duplicated UUID.

The ratio structure and its managed measurement/controller dependencies participate in transaction preflight once by
Java object identity even when only the structure is explicitly registered. Its snapshot preserves name/tag, bindings,
ratio, output, active state, and last physical-step UUID. Other built-in control structures keep their legacy direct
execution, but remain fail-closed for transactional use until their own mutable state and dependencies are qualified.
This orchestration evidence does not qualify tuning, valve/actuator behavior, alarm/trip margins, SIL, voting,
independence, or a safety function.

### Physical-step cascade control

Register a `CascadeControllerStructure` when an outer controller's response is the setpoint of an inner controller.
For the UUID-aware path, `ProcessSystem` executes the outer controller, transfers its finite response to the inner
setpoint, and executes the inner controller with the same non-null physical-step UUID. The later standalone-controller
scan recognizes both accepted UUIDs and does not integrate either controller twice. Reusing the UUID is idempotent;
each accepted physical step requires a new UUID.

The concrete cascade structure exposes both controllers and their transmitters as managed dependencies. Transaction
preflight coalesces shared objects by Java identity, and rollback restores the structure identity, name/tag, exact
controller bindings, output, active state, accepted UUID, both controller memories, and sampled transmitter state.
Java serialization preserves the same bindings and continuation. Null or aliased controller bindings, invalid time
steps, and non-finite outer or inner responses fail before the structure publishes completion. The original no-UUID
entry point remains available with its historical direct-execution behavior.

The public quantitative regression holds the shared dimensionless measurement at 4.0, holds the outer controller in
manual at 6.0, initializes the inner output to 0.0, and configures the inner PI with $K_p=2$,
$T_i=10\ \mathrm{s}$ and a 0.5 s scan. The first accepted scan therefore transfers a setpoint of 6.0, produces an
inner output of -0.2 and accumulates dimensionless IAE of 1.0. The next accepted scan continues to -0.4 and IAE 2.0.
Duplicate-UUID execution leaves those values unchanged, while
transaction rollback/replay is bit-identical. This qualifies scheduling and state recovery for the concrete cascade
structure; it does not qualify tuning, sensor/actuator dynamics, valve fail action, alarm/trip margins, SIL, voting,
independence, or a safety function.

### Physical-step override control

Register an `OverrideControllerStructure` when two controller responses share one declared normalized output basis and a
HIGH-select or LOW-select determines the published demand. The UUID-aware path executes both controllers once with the
same non-null process UUID before selection. The standalone-controller scan then recognizes both accepted UUIDs and does
not integrate either controller twice. Reusing the UUID is idempotent; each accepted physical step requires a new UUID.

The concrete structure exposes both controllers and their non-null transmitters as managed dependencies. Transaction
preflight coalesces shared objects by Java identity. Rollback and Java serialization preserve stable structure identity,
name/tag, exact controller bindings, selection type, selected output, override-active flag, active flag, controller and
sampled-transmitter state, and accepted UUID. Null or aliased bindings, a missing selection type, invalid time steps, and
non-finite controller responses fail before the structure publishes completion. Equal demands retain the primary because
override activation uses strict greater-than or less-than comparison.

The public selector regression uses dimensionless manual demands on the same normalized output basis. HIGH-select of 40%
primary and 70% override returns 70% with the override active; LOW-select of 70% primary and 40% override returns 40%
with the override active; equal 50% demands return 50% with the primary retained. These values are not inferred valve
travel or engineering-unit conversions. Passing this contract qualifies deterministic scan, selection, rollback, replay,
and restart mechanics only; it does not qualify tuning, actuator or valve physics, fail action, alarm/trip margins, SIL,
independence, voting, or safety credit.

### Physical-step feed-forward control

Register a `FeedForwardControllerStructure(name, controller, disturbanceMeasurement)` with its controller and both
measurements. On one accepted UUID it advances the feedback controller once, reads the scan-held disturbance when the
device exposes one, and publishes

$$u=u_{fb}+K_{ff}d$$

where `u` and `u_fb` share the controller-output unit, `d` uses the declared measurement unit, and `K_ff` is
declared in controller-output units per disturbance-measurement unit. The structure performs no unit conversion or
output clamping. The public regression uses `u_fb=40%`, `d=5` and `K_ff=2%/unit`, giving exactly 50%. Duplicate
UUIDs do not advance the controller or reread the disturbance. Managed dependencies, rollback/replay, and serialized
continuation preserve exact controller and measurement identities. Non-finite gains, samples, controller responses, or
combined outputs fail before structure completion.

### Physical-step split-range control

Register a `SplitRangeControllerStructure(name, controller, ...)` when one normalized 0-100% controller response is
mapped to two or more final-element demands. Each element declares finite bounds satisfying
`0 <= low < high <= 100`. The demand is 0% at or below `low`, 100% at or above `high`, and
`100 (u-low)/(high-low)` between them. Bounds are not sorted, clipped, or filled: overlaps and gaps are explicit design
choices. At `u=75%`, equal [0,50] and [50,100] ranges give 100% and 50%. At `u=50%`, custom [0,40] and [60,100]
ranges give 100% and 0%, preserving the declared gap.

The UUID-aware split-range path advances its controller once and preserves the raw and mapped outputs through duplicate
suppression, rollback/replay, and restart. These two signal-transform contracts do not qualify controller tuning,
actuator lag, stiction, valve fail action, final-element flow, alarm/trip margins, SIL, voting, independence, or safety
credit. The minimum-speed/recycle structure remains legacy and fail closed pending the compressor-owned qualification.

## Native Dynamic Control Blocks

`TransferFunctionBlock` supplies first-order lag, lead-lag, dead-time, and second-order signal
dynamics. `LogicBlock` evaluates threshold, fixed, or chained Boolean inputs. Both read a
transmitter's configured measurement unit, so set that unit explicitly.

```java
import java.util.UUID;
import neqsim.process.controllerdevice.LogicBlock;
import neqsim.process.controllerdevice.TransferFunctionBlock;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public class DynamicControlBlocksExample {
  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("measured stream", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    PressureTransmitter transmitter = new PressureTransmitter("PT-100", feed);
    transmitter.setUnit("bara");

    TransferFunctionBlock lag = new TransferFunctionBlock(
        "pressure filter", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    lag.setTransmitter(transmitter);
    lag.setLagTime(5.0); // s
    LogicBlock highPressure = new LogicBlock("high pressure", LogicBlock.Operator.AND);
    highPressure.addInput(transmitter, 30.0, LogicBlock.Comparator.GREATER_EQUAL);

    ProcessSystem process = new ProcessSystem("signal dynamics");
    process.add(feed);
    process.add(lag);
    process.add(highPressure);
    process.run();
    process.runTransient(1.0, UUID.randomUUID());
    assert Math.abs(lag.getOutput() - 20.0) < 1.0e-8;
    assert !highPressure.getOutputBoolean();

    feed.setPressure(32.0, "bara");
    process.runTransient(1.0, UUID.randomUUID());
    // Backward-Euler first-order lag: 20 + (32 - 20) * 1 / (5 + 1) = 22 bara.
    assert Math.abs(lag.getOutput() - 22.0) < 1.0e-8;
    assert highPressure.getOutputBoolean();
  }
}
```

`setDeadTime` delays the output of any block type. The block stores each sample with its time and
interpolates linearly between the two samples around the wanted time:

$$y(t)=x(t-\theta)$$

where `x` is the undelayed output and `θ` the dead time. The delay is therefore the requested one for
every time step, also when the step does not divide the dead time, is longer than it, or changes during
the run. An input change faster than the time step is spread over up to two steps, so use a step well
below the dead time when the shape of the response matters. The block starts from steady state at its first
call, after `reset()` and after a new `setDeadTime`. With a dead time, a time step that is negative or not
finite is refused with an `IllegalArgumentException`.

Both concrete block classes participate in `ProcessSystem` and multi-area `ProcessModel`
transient-step transactions. A rejected step restores dynamic state, delay history, output,
calculation identity, configuration, and original transmitter/input bindings. Replaying that
physical-step identifier after rollback reproduces the control-block continuation. Repeated
evaluation with an already accepted identifier is ignored. `TransferFunctionBlock.reset()` also
clears the remembered identifier so a run can restart from its initial state.

Subclasses must supply snapshots for their own mutable state to obtain transaction coverage.
The transaction mechanism does not validate tuning or safety integrity, or defer external
side effects from callbacks.

## Sampled MPC for a platform inlet choke

For a platform production study, connect the well and riser to the platform
choke and then to the three-phase inlet separator. A separator liquid-load
controller can trim the choke using the liquid rate after the choke flash.
Keep pressure, total liquid height and interface level on their independent
gas, oil and water outlet loops. Couple the choke pressure drop back to the
riser boundary and verify that the accepted mass flow crosses the choke.

Identify the local gain with a paired transient: hold the well input and the
separator PI tuning fixed, perturb the choke opening, and compare post-flash
liquid flow with a fixed-opening reference. A scalar `ModelPredictiveController`
uses a first-order approximation and optimizes one held future command over
the horizon. Run it at a fixed controller scan, with one measurement and the
actual applied opening per scan. Hold its bounded output across the smaller
plant integration steps. The `getPredictedTrajectory(N, dt)` diagnostic returns
finite-time samples at `dt, 2*dt, ..., N*dt` under a held input.

Use matched fixed-opening, PI and MPC replays with separate disturbances from
identification. Report after-choke liquid peaks, vessel excursions, opening and
move limits, and mass closure. Repeat at a finer plant timestep without
retuning the controller or changing its scan, and at a finer pipe mesh.
Brief numerical peaks can reverse a controller ranking even with a closed
mass balance. Retain the unfiltered traces, control tuning and limitations.

## Process Logic

A `LogicBlock` produces a Boolean signal; it does not automatically shut a valve. Connect the
signal to an explicit action or sequence. The implemented `neqsim.process.logic` subpackages
contain `StartupLogic`, `ShutdownLogic`, conditions, and actions for these workflows. See
[Advanced Process Logic](../simulation/advanced_process_logic.md) for sequence integration.

### Alarm Integration

Configure limits on a measurement device using `AlarmConfig`, then register that measurement
with `ProcessAlarmManager`. Alarm values and thresholds must use the same engineering unit.
There is no equipment/property overload of `addAlarm` as previously shown on this page.
See the [Alarm System Guide](../safety/alarm_system_guide.md) for configuration, evaluation,
acknowledgment, and history.

## Related Documentation

- [ProcessSystem](processmodel/process_system.md) - Named controllers and process execution
- [Dynamic Simulation Guide](../simulation/dynamic_simulation_guide.md) - Equipment dynamics and controller scans
- [Dynamic Simulation Helper](dynamic-simulation.md) - Instrumentation for dynamic simulation
- [Adjusters](equipment/util/adjusters.md) - Supported property names and callbacks
- [Recycles](equipment/util/recycles.md) - Tear streams and convergence
- [Calculators and Setters](equipment/util/calculators.md) - Calculation callbacks and specifications
