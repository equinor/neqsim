---
title: Compressor Anti-Surge and Coordinated Control
description: Guide to compressor anti-surge protection, speed/load control, recycle override, coordinated pressure-speed-recycle control, and anti-surge application design examples in NeqSim.
---

This guide explains how NeqSim represents compressor operating-envelope protection and coordinated compressor control in the dynamic compressor map example.

The focus is educational and simulation-oriented. The models illustrate common control philosophy patterns used for centrifugal compressors; they are not a replacement for vendor-certified compressor controls, machinery protection systems, or site-specific control narratives.

## Control Objectives

A centrifugal compressor control scheme normally has two different objectives:

| Objective | Typical manipulated variable | Purpose |
|-----------|------------------------------|---------|
| Process performance | Compressor speed, inlet guide vanes, or another load-control handle | Meet discharge pressure, suction pressure, flow, or header demand efficiently |
| Compressor protection | Anti-surge recycle valve | Keep the operating point to the safe side of the surge control line |

The anti-surge action is protective. It should override normal process-performance control when the compressor approaches the surge line. Recycle flow consumes power and reduces forward throughput, so the normal operating strategy is to keep recycle closed unless protection or minimum-flow handling requires it.

## Operating Envelope

The compressor map defines:

- speed curves: head and efficiency as functions of actual inlet flow,
- a surge curve on the low-flow side,
- a stonewall or choke curve on the high-flow side,
- the current operating point from flow, head, speed, and gas state.

NeqSim reports distance-to-surge with `Compressor.getDistanceToSurge()`. Positive distance means the point is to the safe side of the surge curve; negative distance means the point has crossed into the surge region for the configured map.

### Anti-surge control line and recycle energy penalty

Use `AntiSurgeRecycleCalculator.solve()` rather than the deprecated, non-solving
`Compressor.solveAntiSurge()`. Each call starts from the supplied fresh stream,
not the previous mixed suction. Check convergence and the returned recycle mass
flow (kg/h). This ideal cooled return does not calculate valve travel.

For common-shaft turndown, use `CompressorShaft.solveSpeed` with a callback
that solves each stage in order at each trial speed, passing **net** mass
and floating discharge pressure to the next intercooled stage. The bracket
selects one solution, not necessarily the lowest-power solution. Nonlinear
flowsheets can have multiple roots; compare independent starts and smaller
brackets. `AntiSurgeRecycleCalculatorTest` compares 100/85/70/55/40% with a
70-to-40% jump at 150 bara and 10% margin for three ideal cold returns.
Agreement for this synthetic train does not establish uniqueness for physical
valve loops with different inventories or starting states.

In `runDynamic`, a declared `surgeMargin` loop on a valve directly downstream
of a splitter raises a warning for a prescribed split or an open valve with
no forward flow at a transient sample. Inspect `warnings` and the quality
gate even on a successful run. A zero initial branch flow can prevent valve
flow from starting; check the split, pressure difference and valve sizing.
The diagnostic does not change hydraulic boundary conditions.

An `antiSurgeSystems` block controls its recycle valves in `runDynamic` with an
`AntiSurgeController`, and the reply gives margin, valve opening and recycle flow
against time. Settings, time step and limits are in
[anti-surge systems in a dynamic run](../../integration/web_api_json_process_builder.md#anti-surge-systems-in-a-dynamic-run).

The anti-surge **control line** sits a fixed flow margin to the right of the surge
line — it is the line the controller actually acts on. NeqSim exposes it as a
first-class concept on `Compressor` (operating-point schema `1.1`):

| Method | Returns |
|--------|---------|
| `setSurgeControlMargin(double frac)` / `getSurgeControlMargin()` | control-line flow margin as a fraction of surge flow (e.g. `0.10`; `0` disables) |
| `getControlLineFlow()` | control-line inlet volumetric flow (m³/hr) = `getSurgeFlowRate() * (1 + margin)` at the current head |
| `getDistanceToControlLine()` | `inletFlow / controlLineFlow − 1`; positive ⇒ right of the control line, so the anti-surge valve (ASV) can be closed |
| `getRequiredRecycleFractionToControlLine()` | recycle fraction of total suction flow needed to hold the point on the control line (`0` if already right of it) |
| `getAntiSurgeRecyclePower(recycleFraction, unit)` | shaft power wasted by recycling ≈ `getPower(unit) · recycleFraction` |
| `getAntiSurgeRecycleHeatDuty(recycleFraction, unit)` | recycle-cooler heat duty (equals the wasted shaft work at screening level) |

This supports the energy-efficiency question *"can the control line be moved so
the ASV closes?"* — recycled gas is compressed then throttled back to suction,
so its compression work is pure waste:

$$
P_\mathrm{wasted} \approx P_\mathrm{shaft}\,\frac{\dot m_\mathrm{recycle}}{\dot m_\mathrm{process}+\dot m_\mathrm{recycle}}
$$

```java
compressor.setSurgeControlMargin(0.10);          // control line 10 % right of surge
double controlFlow = compressor.getControlLineFlow();       // m3/hr at current head
double distCtrl = compressor.getDistanceToControlLine();    // > 0 => ASV can be closed
double wastedKW = compressor.getAntiSurgeRecyclePower(0.10, "kW"); // at 10 % recycle
```

### Calibrating a screening chart from a field surge test

A generated chart is a stand-in for the vendor map. Once a field surge test
(measured surge points) and a gas sample (actual molecular weight) are
available, `CompressorChartCalibrator` brings the chart closer to reality:

```java
CompressorChartCalibrator cal = new CompressorChartCalibrator(compressor);
cal.fitSurgeCurve(flowPoints, headPoints);   // installs a SafeSplineSurgeCurve
double f = CompressorChartCalibrator.molarMassHeadCorrectionFactor(mwRef, mwActual); // = mwRef/mwActual
double margin = cal.recommendControlMargin(0.10, measuredSurgeFlow); // widens with scatter
```

Polytropic head scales as `~1/MW` at fixed volumetric flow and speed, so a wrong
assumed molecular weight mis-places the whole map. Results remain
screening-level pending a qualified rotating-equipment (API 617 / API 692)
review.

For dynamic studies, the important trend is not only the instantaneous distance, but also how fast the operating point is moving toward the surge line. The newer anti-surge controller includes a predictive option that uses a filtered margin rate and a short look-ahead horizon:

$$
m_\mathrm{pred} = m + \dot{m}_f \Delta t_\mathrm{pred}
$$

where $m$ is current surge margin, $\dot{m}_f$ is the filtered margin rate, and $\Delta t_\mathrm{pred}$ is the prediction horizon.

## Coordinated Control Philosophy

The dynamic compressor map notebook demonstrates three levels of control behavior:

| Case | Behavior |
|------|----------|
| Fixed-speed turndown | Feed reduction moves the operating point left toward surge on one speed line. |
| Pressure and anti-surge control | Speed changes to meet a pressure target, while recycle opens when surge margin is low. |
| Coordinated pressure-speed-recycle control | Anti-surge protection has priority: speed integration is held back during recycle action, speed can run back, and recycle opens faster to preserve surge margin. |

The coordinated case is the closest representation of plant control philosophy in the example. The performance loop still manipulates speed, but it does not blindly increase speed while the anti-surge loop is opening recycle. This prevents the pressure controller from fighting the protective recycle action.

## Example Notebook

The executable example is:

- [Dynamic compressor good maps notebook](https://github.com/equinor/neqsim/blob/master/examples/notebooks/process/dynamic_compressor_good_maps.ipynb)

The notebook demonstrates:

- explicit multi-speed compressor maps,
- surge and stonewall curves installed in the compressor chart,
- mapped speed-step and flow-turndown trajectories,
- an anti-surge recycle sweep,
- a dynamic pressure plus anti-surge response with speed control,
- a coordinated pressure-speed-recycle comparison,
- predictive anti-surge supervision using the Java `AntiSurgeController` benchmark,
- a practical handoff from a solved steady-state recycle model to a dynamic anti-surge run.

The coordinated comparison intentionally plots both an independent-loop case and a coordinated-loop case. In the executed example, the independent loops cross the surge line during deep turndown, while the coordinated case uses earlier recycle action and speed runback to keep a positive minimum surge margin.

## From Steady State to Dynamic Mode

Use steady state to initialize the compressor train before starting a transient anti-surge study. The topology should be the same in both modes: suction valve or boundary, suction volume, compressor with map, discharge cooling or volume as needed, splitter, recycle valve, recycle stream, and outlet valve or boundary. The mode change is a handoff from a converged initial condition to time stepping; it is not a different process model.

The recommended sequence is:

1. Build the compressor recycle topology and install the compressor map, surge curve, and stonewall curve.
2. Run the flowsheet with `process.run()` to converge pressures, flows, recycle state, and the compressor operating point.
3. Record or check the initial point with `getDistanceToSurge()`, compressor inlet flow, head, speed, recycle valve opening, and discharge pressure.
4. Set the dynamic timestep with `process.setTimeStep(...)`.
5. Switch supported dynamic equipment to `setCalculateSteadyState(false)`. Typical candidates are valves, separators or volumes, compressor, cooler, splitter, and the standard `Recycle`.
6. Select `Compressor.TransientCalculationMode.QUASI_STEADY` when upstream dynamic equipment owns flow. The historical `MAP_FLOW_SOLVER` remains the default when the compressor map must solve upstream flow.
7. Select `Splitter.TransientSplitMode.PRESCRIBED_SPLIT` when the upstream train owns total flow, or retain the default `DOWNSTREAM_DEMAND` for pressure-driven branches.
8. Keep the same `Recycle` object that converged the steady-state tear stream. During `runTransient(...)` it performs one ordered direct-substitution transport update, then restores its configured steady-state acceleration method.
9. Attach the anti-surge controller to the recycle valve and run with `process.runTransient()`.

When the recycle valve calculates a pressure-driven request after the discharge
splitter has run, place a `RecycleFlowCoordinator` after the valve in flowsheet
order. It bounds recycle demand, preserves the main-plus-recycle mass balance,
and supplies the accepted branch specification for the next evaluation:

```java
compressor.setTransientCalculationMode(
    Compressor.TransientCalculationMode.QUASI_STEADY);
compressor.setControllerSpeedRateLimitEnabled(true);
splitter.setTransientSplitMode(Splitter.TransientSplitMode.PRESCRIBED_SPLIT);

RecycleFlowCoordinator coordinator = new RecycleFlowCoordinator(
    "anti-surge flow coordinator", compressor.getOutletStream(), splitter, recycleValve);
coordinator.setMaximumRecycleFraction(0.85);
process.add(coordinator); // after the recycle valve
```

`ProcessSystem` automatically uses sequential transient execution when it
contains a `Recycle` or `RecycleFlowCoordinator`, even if parallel transient
execution was requested. This protects the insertion-order dependency rather
than silently running the recycle loop concurrently.

This distinction is important because steady-state anti-surge and dynamic anti-surge are different problems. `AntiSurgeRecycleCalculator` is the preferred steady-state helper for a charted compressor when you want a cooled recycle stream mixed back into suction and solved to a configured surge-control margin. The older `AntiSurgeCalculator` is an algebraic splitter-based helper that adjusts recycle split flow during `process.run()`. `AntiSurgeController` is a transient controller that requests recycle valve opening during `runTransient()` based on the compressor surge margin, optional prediction, and actuator dynamics.

## Source-backed instrumentation and actuator handoff

`AntiSurgeController` publishes a **target opening**, while the native valve physical step owns actual position and travel. A standalone controller call no longer moves the valve immediately. This fixes the actuator bypass reported in [#4899](https://github.com/equinor/neqsim/issues/4899). Read `getTargetPercentValveOpening()` for demand and `getPercentValveOpening()` for simulated physical position, then advance the valve through its actual `ProcessSystem` scan. A slow or unavailable actuator must remain slow or unavailable even during an emergency anti-surge demand.

The standalone `AntiSurgeDynamicBenchmark` follows the same ownership rule by
calling the valve's `runController(dt, id)` once per sample. Its first-order gas
path uses the previous actual valve opening, rather than the controller command.
This exercises the controller and actuator without a hydraulic valve calculation;
use `CompressorAutomationStudy` for the finite-volume native recycle circuit.

A latched native `ESDValve` trip and an active partial-stroke test own their physical interval ahead of normal regulation. An unavailable actuator can retain the controller's requested target but cannot move. Repeated positive-time UUID dispatch advances the safety trajectory once; a zero-time solve does not consume the later positive interval. These are simulation actuator semantics, not proof of installed final-element performance or a completed proof-test procedure. See [#4901](https://github.com/equinor/neqsim/issues/4901).

The optional `CompressorSurgeMarginMeasurement` consumes a real, registered, held compressor-inlet `VolumeFlowTransmitter` sample. Its dimensionless calculation is:

$$m = Q_{\mathrm{FT,held}} / Q_{\mathrm{surge,native}}(H_{\mathrm{native}}, N_{\mathrm{native}}) - 1$$

The native map head, speed, composition and IGV references remain explicit simulation inputs. Pressure and temperature transmitters shown as monitoring channels do not become causal inputs to this equation. The FT's actual bias or freeze changes the computed margin and the executed anti-surge command. Both main-map flow/speed and surge-curve head domains must be checked before assigning any surge-protection response credit. An out-of-domain map does not become qualified merely because a fallback valve command exists.

```java
VolumeFlowTransmitter ft = new VolumeFlowTransmitter("30-FT-100", compressor.getInletStream());
ft.setUnit("m^3/hr");
ft.setTransientSamplingEnabled(true);
CompressorSurgeMarginMeasurement margin =
    new CompressorSurgeMarginMeasurement("30-XY-100", compressor, ft);
margin.setTransientSamplingEnabled(true);
process.add(ft);       // sample the actual FT before the calculated function
process.add(margin);
antiSurgeController.setSurgeMarginMeasurement(margin);
```

One physical UUID must cover the held FT, calculated function, controller and valve scan. The calculation retains the exact FT value, native surge reference, head, speed, map-domain result and UUID consumed at that sample; later live state changes do not rewrite that evidence. A missing or mistimed configured scan raises an error. The synthetic automation train can explicitly mark a scan as having no forward flow. On that UUID, the active controller requests its configured emergency opening, freezes the integral and clears its margin-rate history. The measurement and prediction remain unavailable until a fresh numeric scan. Valve travel and safety ownership apply to this demand. Leaving the optional binding unset retains the legacy direct `getDistanceToSurge()` source, which has no implied field-transmitter fault coverage.

`PidNativeControlSystem.fromProcess(project)` imports registered native instruments, actual controllers and actual final-element identities into the existing canonical P&ID graph. `applyCanonicalConfiguration(...)` applies supported settings to an isolated process copy; `validateConfigured(...)` checks actual configuration and causal wiring and returns a fingerprinted receipt. These receipts establish consumed configuration only. Dynamic response remains a separate native scenario result, and energy/component closure remains separate from the response verdict.

Actual native compressor speed control uses an explicit RPM command function and RPM bounds/rates, rather than treating the compressor as a percent-opening valve. Native driver stop is an actual stop-profile command function. Neither function adds a physical motor, VFD, utility valve, PLC or installed independence claim. DEXPI 2.0.1 and P&ID export retain the actual process topology and true functional signal chain. See [the runnable compressor automation workflow](../safety/compressor-automation-workflow).

## Sizing the Anti-Surge Valve

`AntiSurgeValveSizing` sizes the recycle valve from the compressor chart. It runs a copy of the compressor at the surge
point of every speed line, takes the full compressor flow through the valve, and uses the IEC 60534-2-1 gas equation with
choked flow. The largest coefficient governs. It is often found at the lowest speed, where the pressure ratio is small.

```java
AntiSurgeValveSizing sizing = new AntiSurgeValveSizing(compressor);
sizing.setValveInletTemperature(40.0, "C");   // cold recycle after the aftercooler; omit for hot recycle
sizing.setLinePressureDrops(0.5, 0.2);        // cooler and recycle line, bar
AntiSurgeValveSizing.Result result = sizing.size();
double cv = result.getDesignCv();             // surge-point Cv times the capacity factor
sizing.applyTo(antiSurgeValve);               // sets the coefficient and its xT on a ThrottlingValve
List<String> findings = sizing.check(antiSurgeValve);
```

The coefficient is only valid together with the pressure drop ratio factor xT it was calculated with: 0.70 by default,
or the vendor value from `setPressureDropRatioFactor`. `applyTo` therefore sets both. The default xT of a
`ThrottlingValve` is 0.137. If you set the coefficient yourself, also set xT with `getMechanicalDesign().setxT(...)`.
Select `setValveSizingStandard("IEC 60534")` first when the flow can be choked, because the default valve method does
not limit choked flow and selecting a standard resets xT.

The capacity factor is 2.0 by default (`setCapacityFactor`). `check` reports a valve outside 1.8 to 2.2 times the
surge-point requirement, or an opening time above 2 s (`setMaximumOpeningTime`). These are common screening limits. Use
the compressor vendor's values when they exist, and verify the trip case with a dynamic simulation.

## Advanced Screening and Fault-Tolerant Logic

NeqSim also provides `AdvancedAntiSurgeControlSystem` for public, screening-level implementations of the more advanced anti-surge ideas often described in compressor-control literature. It is intentionally separate from the basic dynamic `AntiSurgeController` so a normal process model can keep the simple PI/recycle-valve loop, while studies that need more instrumentation and supervisory behavior can opt in.

The class includes:

| Feature | API entry point | Use |
|---------|-----------------|-----|
| Reduced anti-surge coordinates | `calculateReducedCoordinates(...)` and `distanceToReducedControlLine(...)` | Represent the operating point in pressure-normalized flow/head coordinates before comparing against a surge-control line. |
| Fan-law invariant map coordinates | `calculateInvariantMapPoint(...)` | Compare operating points across speed lines using reduced flow and reduced head. |
| Transmitter range, lag, and faults | `InstrumentSignal` | Model filtered transmitter readings with range validation and stuck, bias, drift, or invalid faults. |
| Sensor voting | `vote(...)` | Combine redundant signals by median, average, select-low, or select-high voting and report degraded status when signals disagree or fail validation. |
| Fault-tolerant supervisory decision | `evaluateFaultTolerant(...)` | Vote redundant surge-margin signals, fall back to a conservative valve opening when the vote is degraded, and force recycle open when no valid signal remains. |
| Recycle valve and piping-volume screening | `sizeRecycleSystem(...)` | Estimate required recycle flow, a conservative one-point US Cv (use `AntiSurgeValveSizing` to size from the chart), and whether recycle piping volume can respond within a target time. |
| Dual hot/cold recycle command split | `splitDualRecycleCommand(...)` | Keep the normal cold recycle path active for sustained control and open a fast hot recycle command during low-margin or fast-approach events. |
| Advanced control policies | `setAlgorithm(...)` with `PI`, `PREDICTIVE_PI`, `FUZZY_SCREENING`, or `MPC_SCREENING` | Compare classical PI, predicted-margin PI, rule-based fuzzy screening, and one-step screening MPC valve demand. |
| Surge oscillation screening | `stepSurgeOscillation(...)` | Run a lumped two-state oscillation indicator for educational controller tests. |

### Low-flow screening from Python

The normalized oscillator uses `dP/dt = compressorFlow - throttleDemand - recycleFlow`.
Positive recycle leaves the discharge plenum. Remove any previous workaround that negated the valve flow.
Explicit Euler updates pressure first, so compressor flow responds on the following step.

The following synthetic example uses the conventions in [NeqSim-Colab #212](https://github.com/EvenSol/NeqSim-Colab/pull/212).
With a running NeqSim JVM, use suction flow in m³/s and head in kJ/kg at one speed.

```python
from jpype import JClass

model = JClass("neqsim.process.equipment.compressor.AdvancedAntiSurgeControlSystem")
head = model.lowFlowHead(1.0, 2.0, 40.0, 60.0, -4.0, 2.0)  # 51 kJ/kg
b = model.greitzerParameter(170.0, 340.0, 1.0, 2.0, 0.125)  # 0.5
```

Above surge flow, switch to the normal chart. Convert chart slopes to the same flow basis before
joining the curves. A negative tangent at surge gives a local maximum before the join.
The reverse coefficient and shutoff head require independent calibration.
The parameter B is a separate diagnostic and does not modify the normalized oscillator.
The notebook integrates its own dimensional equations with head lag and rotor dynamics.

### Supervisory calculation

```java
AdvancedAntiSurgeControlSystem supervisor = new AdvancedAntiSurgeControlSystem();
supervisor.setAlgorithm(AdvancedAntiSurgeControlSystem.ControlAlgorithm.MPC_SCREENING);
supervisor.setMarginSetPoint(0.10);
supervisor.setPredictionHorizon(3.0);

AdvancedAntiSurgeControlSystem.InstrumentSignal signalA =
	new AdvancedAntiSurgeControlSystem.InstrumentSignal("ASC margin A", -1.0, 1.0, 0.5);
AdvancedAntiSurgeControlSystem.InstrumentSignal signalB =
	new AdvancedAntiSurgeControlSystem.InstrumentSignal("ASC margin B", -1.0, 1.0, 0.5);
signalA.update(compressor.getDistanceToSurge(), dt);
signalB.update(compressor.getDistanceToSurge(), dt);

AdvancedAntiSurgeControlSystem.FaultTolerantDecision decision =
	supervisor.evaluateFaultTolerant(
		Arrays.asList(signalA, signalB),
		AdvancedAntiSurgeControlSystem.VotingMode.SELECT_LOW,
		marginRate,
		dt);
recycleValve.setPercentValveOpening(decision.getValveOpening());
```

The advanced class remains a simulation and screening layer. `getCertificationStatus()` returns `NOT_VENDOR_CERTIFIED` by design. Use it to test logic, demonstrate control philosophy, compare algorithms, and build defensible example studies; do not use it as a certified machinery-protection package.

## Application-Design Layer

`CompressorAntiSurgeApplication` wraps the lower-level anti-surge functions into an application-style simulation object. Use it when the study needs more than a single controller block: multiple compressor stages, shared suction or discharge headers, hot and cold recycle paths, startup and shutdown sequencing, commissioning checks, scan-cycle execution, and operator-facing diagnostics.

The class is intentionally deterministic and data-driven. It can be used with measured or simulated scan inputs, and stages can also bind directly to real NeqSim topology objects: compressor, hot recycle valve, cold recycle valve, aftercooler, suction mixer, recycle blocks, and the owning `ProcessSystem`. The scan result reports stage decisions, header decisions, recycle-valve commands, diagnostics, recommendations, sequence state, and certification status.

Key concepts:

| Capability | API entry point | What it represents |
|------------|-----------------|--------------------|
| Multiple stages | `addStage(...)` | Stage-level anti-surge supervision for each compressor. |
| Shared headers | `addHeader(...)` | Header coordination using the most limiting connected compressor margin. |
| Hot/cold recycle split | `StageDecision.getValveCommand()` | Fast hot recycle for low-margin or fast-approach events, normal cold recycle for sustained control. |
| Startup sequencing | `startStartupSequence()` and `scan(...)` | Permissive check, recycle pre-open, pressurization, speed ramp, load acceptance, and normal control state progression. |
| Shutdown and trip behavior | `startShutdownSequence()` and `forceTripMode()` | Conservative recycle opening during shutdown or trip/coastdown simulation. |
| Commissioning checks | `runCommissioningChecks()` | Stage configuration, recycle response, valve stroke, transmitter redundancy, header coordination, and non-certified boundary statement. |
| Real-time/advisory scan | `scan(ScanInput, dt)` | One deterministic application scan cycle for digital twin, operator-training, or dynamic simulation studies. |
| Direct topology writeback | `StageApplication.bindTopology(...)` and `runDynamicStep(...)` | Writes hot/cold recycle openings and optional speed commands to real NeqSim units, then advances the bound process one transient step. |
| Diagnostics | `ScanResult.getDiagnostics()` | Alarm/degraded/trip-demand codes with operator recommendations. |

Example application scan:

```java
CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("export compression");
CompressorAntiSurgeApplication.StageApplication lpStage = application.addStage("LP");
CompressorAntiSurgeApplication.StageApplication hpStage = application.addStage("HP");

lpStage.setDesignBasis(11000.0, 9000.0, 30.0);
hpStage.setDesignBasis(9000.0, 8800.0, 40.0);
application.addHeader("shared suction", "LP", "HP");
application.setRunningMode();

CompressorAntiSurgeApplication.ScanInput scanInput = new CompressorAntiSurgeApplication.ScanInput();
scanInput.putStageInput("LP", new CompressorAntiSurgeApplication.StageScanInput(
	0.18, 0.0, 11000.0, 9000.0, 30.0));
scanInput.putStageInput("HP", new CompressorAntiSurgeApplication.StageScanInput(
	0.03, -0.01, 9000.0, 8800.0, 40.0));

CompressorAntiSurgeApplication.ScanResult result = application.scan(scanInput, 0.25);
CompressorAntiSurgeApplication.StageDecision hpDecision = result.getStageDecisions().get(1);
double hotRecycleOpening = hpDecision.getValveCommand().getHotValveOpening();
double coldRecycleOpening = hpDecision.getValveCommand().getColdValveOpening();
```

Direct topology binding for an executable dynamic model:

```java
CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("export compression");
CompressorAntiSurgeApplication.StageApplication stage = application.addStage("K-101");

CompressorAntiSurgeApplication.TopologyBinding binding = stage.bindTopology(
	process,
	compressor,
	hotRecycleValve,
	coldRecycleValve,
	recycleCooler,
	suctionMixer,
	hotRecycle,
	coldRecycle);
binding.enableSpeedControl(95.0, 25.0, 8500.0, 12500.0, 150.0);

application.setRunningMode();
application.runDynamicStep(null, 0.25);
```

When `scanInput` is `null`, the stage reads the bound compressor margin and inlet flow where available, falls back to the stage design basis where needed, writes the hot/cold recycle valve openings, applies the optional compressor speed command, and then `runDynamicStep(...)` advances the bound process with `process.runTransient()`. The same `Recycle` objects used for steady-state convergence provide ordered direct-substitution transport between physical timesteps; the valve, compressor, cooler, mixer, and any volume-capable equipment carry the dynamic response.

The application layer does not replace `AntiSurgeController` in every transient process model. For simple dynamic examples, `AntiSurgeController` can still be attached directly to the recycle valve. For studies that need stage coordination, startup states, hot/cold recycle split, diagnostics, speed runback, direct topology writeback, or commissioning evidence, the application layer provides the extra supervisory context.

The commissioning checks use the bound compressor, or the design basis from `setDesignBasis` when no compressor is
bound. "Surge margin" fails in surge and warns below the control margin. "Recycle response" is 3600 times the recycle
volume divided by the recycle flow that is needed, or by the flow needed at the surge line when the compressor needs no
recycle. When only a hot or only a cold recycle valve is bound, that valve gets the whole demand.

Certification remains outside the open simulation model. `CompressorAntiSurgeApplication.getCertificationStatus()` returns `NOT_CERTIFIED_FOR_PROTECTION`; `runCommissioningChecks()` creates evidence useful for review and testing, but it does not certify the logic as a safety instrumented function or machinery protection package.

## Transactional Trial Steps

A concrete `AntiSurgeController` can participate in
`ProcessSystem.beginTransientStepTransaction()` and `ProcessModel.beginTransientStepTransaction()`.
Rollback restores the controller's PI integral, predictive margin-rate filter, actuator state, physical-step
identifier, configuration and equipment bindings. It also restores both the actual and target opening of the bound
recycle valve, so a rejected controller trial does not leave an actuator command behind.

Use one non-null physical-step identifier for every evaluation of the same physical step. Repeating that identifier is
idempotent; after rollback, replaying it from the restored inputs produces the same controller and valve outputs.
Register every other mutable process element separately: this controller snapshot owns only the anti-surge controller
and the two valve-command values it writes. It does not make the compressor, valve flow solution, streams, recycles,
event callbacks or external control-system I/O transactional.

This coverage supports numerical trial/rejection mechanics. It is not evidence of vendor-certified anti-surge
protection, machinery safety approval, scan-cycle fidelity, valve-stroke qualification, deterministic external I/O or
operator-training-system readiness.

## Practical Modeling Notes

- Use vendor-certified compressor maps for design work. The notebook map is illustrative.
- Treat the surge control line as a margin above the physical surge curve, not the physical surge curve itself.
- Attach control action to the equipment that owns the dynamic state where practical. For example, anti-surge valve control belongs on the recycle valve, and speed/load control belongs on the compressor or the surrounding control layer.
- Use rate limits and actuator lag in dynamic examples. Instantaneous recycle opening hides the control problem.
- Use anti-windup or override logic when recycle opens. Otherwise the speed or pressure controller can accumulate demand that works against protection.
- Keep the distinction clear between process control and machinery protection. Process control optimizes operation; anti-surge protection preserves compressor operability.

## Related Documentation

- [Compressor equipment](compressors)
- [Compressor curves and performance maps](compressor_curves)
- [Dynamic simulation](../dynamic-simulation)
- [Control valves](control_valves)
- [Recycles](util/recycles)
