---
name: neqsim-dynamic-simulation
description: "Dynamic simulation guidance for NeqSim. USE WHEN: running transient simulations, modeling startup/shutdown, tuning PID controllers, analyzing pressure/level dynamics, performing blowdown/depressurization, or setting up measurement devices and control loops. Covers runTransient, DynamicProcessHelper, controller tuning, and dynamic equipment configuration."
last_verified: "2026-12-31"
---

# Dynamic Simulation Guidance

Check `data.dynamicCapabilities`, `warnings` and `qualityGate` even on success.
`runDynamic` calls `prepareDryGasStartup()` on solved separators before instrumentation.
This helper retains explicit levels. At transient initialization a standard
`Separator` with only gas fills the whole vessel with gas in Java and MCP alike.
It warns and clears a positive level that has no liquid phase to support it. Review
pressure excursions, level limits and bounded AUTO loop saturation before using trends.

For a steady single-area JSON handoff use `runDynamic.dynamicPreparation`
with `autoSize:true`, optionally `vesselBasis:"SIZED"` and `proposeControls:true`.
Review missing actuators, speed screening and utility holds before reusing
`data.dynamicPreparation.processJson`. First replay with no disturbance, then
apply `events` beside `boundarySchedule`; check `eventOpening_percent` and
`vessels` (sampled only). See [preparation and timing](../../../docs/integration/web_api_json_process_builder.md#preparing-a-single-area-dynamic-model).
For native replay solve the prepared steady model first, bind measurements and
controllers, switch equipment out of steady mode, initialize vessel inventories,
then call `storeInitialState()` before stepping with fresh physical UUIDs.
`QUASI_STEADY` is a reduced model, not compressor map validation.

For JSON studies use the same process definition with `runProcess` and inside
`runDynamic.processJson`. Declare named PID loops and pressure protection in
`controlPhilosophy`. Inspect actual valve travel, measured surge margin and
controller command on the same time grid. `antiSurgeSystems` controls
its recycle valves in `runDynamic`: use a step of about 0.25 s and read `data.antiSurgeSystems.loops`
and `warnings`. Declare a `surgeMargin` loop instead for other tuning.
For a `ThreePhaseSeparator` use one loop on `oilLevel_m` (oil valve) and one on `interfaceLevel_m`
(water valve); `levelFraction` is all liquid together. Set the start with `initialLevels` beside
`processJson`, and declare `alarms` (report only) and latched `trips` (close valves) in
`controlPhilosophy`. Read `data.alarms.events` and `data.trips[].tripped`, because a trip does not
change the quality gate. See the
[three-phase example](../../../docs/integration/web_api_json_process_builder.md#three-phase-separator-levels-alarms-and-trips) and the
[JSON separation and control example](../../../docs/integration/web_api_json_process_builder.md#dynamic-separation-anti-surge-control-and-pressure-protection).

For a top-level `areas` definition, `runDynamic` retains the initialized
`ProcessModel` and advances every area with one transactional physical step.
The compact request accepts `processJson`, `duration_seconds` and
`timeStep_seconds`, including a registered `modelId`. Automatic instrumentation
and tool-level preparation, events, tuning and scenarios remain single-area
features; multi-area requests containing those fields fail closed until their
equipment references are area-qualified. Check `data.areaTime_seconds` and the
area-qualified `data.dynamicCapabilities` before accepting a run.

Guide for transient/dynamic process simulation in NeqSim.

For a synthetic producing field with parallel gas trains, oil export, anti-surge, process control and
shutdown, use `WellToExportDynamics(wellCount, trainCount)` and advance the assembled plant with
`runTransient(dt)`. Use the live area and train accessors for disturbances and observations.
The [qualification case](../../../docs/simulation/dynamic_simulation_guide.md#well-to-export-control-and-shutdown)
covers 12 wells and two packages with quasi-steady gathering and fixed disposal pressure.

For a feed-rate change in one line (ramp-up, turndown) call `runPipeline` with `solver: "twoFluid"` and a
`transient` object; no Java is needed. See the
[fields and checks](../../../neqsim-mcp-server/docs/API_REFERENCE.md#rate-change-over-time-with-twofluid).
It has a constant outlet pressure, so use Java for shut-in, line packing and a moving outlet pressure.

For the canonical synthetic wellhead-choke, two-fluid riser and three-phase
inlet-separator control replay, call `runPipeline` with analysis
`wellToTopsideSlugControl`. Preserve the exact fixed outlet-pressure boundary;
live separator-pressure feedback is not yet qualified by the `#5036` evidence.

For an explicitly selected unsplit `TwoFluidPipe` route, the accepted mass report exposes
`getRejectedAttempts()` and `getModelEvaluations()`. A non-negative value is available for unsplit
execution; -1 means the selected transient route does not publish that diagnostic. Do not infer
nonlinear quality only from elapsed time or an enforced flux sign. For tracked-force
rejections, compare the logged actual attempted step, residual row, termination reason and
accepted step range before altering the nonlinear operator. These records are written at
`DEBUG` on the `neqsim.process.equipment.pipeline.twophasepipe.numerics.TwoFluidUnsplitIntegrator`
logger; enable that one logger (the restart qualification workflow does) instead of raising
the root level. Compare accepted step ranges even for zero-rejection runs. Positive trace
velocities on detached probes follow the trial momentum with existing bounds; endpoint
recovery remains uncapped. For tracked subcell proportional mixture wall laws, preserve the
native mixture velocity in the coupled wall source; a zero individual phase velocity is not
zero mixture wall force. Sustained qualification remains required. The Euclidean residual
merit fallback was rejected on 30 November 2026: the 180 s and 600 s matrices still failed,
with unchanged final gas inventories. These repairs do not waive zero rejections or the 15%
gas-inventory gate. A 30 November 2026 replay of the 16-cell cases (180 s) found the endpoint
liquid-filled with no tracked slug left, and riser gas mass equal to the admitted gas flow
divided by the 100 m/s legacy trial gas-velocity guard; stored riser slip was 1.9 times larger
with the halved step. That inventory is set by the split friction owner and the guard, so do
not expect another Newton globalization candidate to close the gate. Keeping friction in the
Newton residual removes the step dependence on the pressure-interpolated route without tracking
(0.4% for a halved step and 10.9% for the refined mesh at 180 s, 30 November 2026). The same
ownership on the tracked fixture stalls or ends on different riser regimes; the model guide
tabulates the variants. The sustained Tengesdal gate uses
complete cycles from the final 300 s and runs `16 cells / 0.1 s`, `16 / 0.05 s` and `24 / 0.05 s`.
All current realizations reach 600 s but publish zero complete pressure and liquid-production cycles;
the 24-cell case also records two rejected attempts. Experimental amplitude, inlet-pressure period,
phase lock and amplitude/period refinement are unresolved. The route now accepts explicitly selected
`CONSERVATIVE_LAGRANGIAN` marker geometry: it reconstructs faces from the current accepted marker and
advances the tracker only after the nonlinear and conservation gates accept the substep. Rejected
attempts leave marker age and position unchanged. Accepted tracked cells may now opt into the
reconstructed body/film friction source; ordinary friction remains owned by untracked cells, and
the accepted ledger records the passive momentum impulse. The default 0.1 s 16/24-cell startup matrix
checks rollback, mass closure and time-step refinement. Run the opt-in tracking-enabled five-second
16/0.1, 16/0.05 and 24/0.05 matrix as the next hosted numerical gate before any 180/600 s or
settled-cycle claim. Completion and an enforced sign alone do not promote the experimental gate.

## Extend the existing unit operation

Add transient behavior to the existing equipment class through its mode/configuration APIs.
Do not create a separate `DynamicHeatExchanger`, `DynamicCompressor` or other unit operation
solely for a different execution mode. Internal solver/state helpers are appropriate; a distinct
physical/model abstraction requires a written rationale. Keep the same streams, ports, tags,
design data, controllers and DEXPI/P&ID bindings. Preserve default steady behavior and test
initialization, both mode transitions, cache invalidation, conservation, repeated-step identity,
rollback and serialized continuation. For the heat exchanger automation workflow, configure the
existing `HeatExchanger` and call `setDynamicModelEnabled(true)` before its initial run. For a
counterflow exchanger select cells with `setThermalCellCount(n)` and the second-order scheme with
`setThermalSecondOrderCellsEnabled(true)`; a stream that condenses or evaporates also needs
`setThermalPhaseEquilibriumEnabled(true)` (homogeneous equilibrium at fixed composition, no slip
or liquid holdup). See
[the coordinated workflow](../../../docs/process/equipment/heat_exchanger_automation.md).

## Pipeline phase-contact pressure balance

`TwoFluidPipe` now enables the consistent phase-pressure operator by default,
independently of Bestion stabilization. A stationary gas/oil/water contact at
uniform pressure must have zero momentum rate. The default-pipe regression checks
this at 2 and 200 bar. This numerical consistency fix does not qualify sustained
phase-transfer well dynamics: issue #5066 still records loss of throughflow and
trace-phase velocity failures. Check both held boundaries and rate changes, mass
balance, phase inventories and mesh/time refinement before interpreting holdup.
See [the model guide](../../../docs/wiki/two_fluid_model.md#pressure-balance-at-phase-contacts).

## When to Use Dynamic Simulation

- Startup and shutdown sequences
- Controller tuning and loop analysis
- Pressure relief / blowdown scenarios
- Level and pressure dynamics
- Compressor surge analysis
- Pipeline transients (slug flow)
- Emergency depressurization (EDP/ESD)
- P&ID-derived valve actions where pressure, level, controller response, or inventory release changes with time

For valve-action studies that start from P&ID symbols and plant data, also load
`neqsim-pid-process-operations` to define the process graph, valve semantics,
historian tag mapping, and event schedule before running `runTransient`.

## Dynamic Simulation Architecture

NeqSim dynamic simulation advances a `ProcessSystem` with `runTransient()`
(using the configured timestep) or `runTransient(double dt, UUID id)` (using an
explicit timestep and calculation identifier).
Pass a finite, positive timestep. Process and model entry points reject zero,
negative, NaN, and infinite values before any area or equipment state changes.
Adaptive stepping rejects invalid requests rather than clamping them.

`TwoFluidPipe` well shut-in and restart: a closed choke may feed a zero-mole
stream, which the inlet face accepts. With adaptive stepping and legacy primitive recovery, a substep that
would clip gas at 100 m/s or oil/water at 50 m/s in a phase holding at least
5 % of the cell mass is retried; if no step is stable the run throws
`IllegalStateException` ("velocity limiter engaged ..."). Treat that as a
numerical failure, not a result. Check `getTransientVelocityLimiterRejectionCount()`
after a successful step. Conservative energy recovery uses the transported phase momentum
and mass to recover endpoint velocities without those caps. For hydraulic shut-in/restart studies with reversing
phase flows, configure coupled pressure-momentum, independent oil/water faces
and `setMaterialWaveRusanovEnabled(true)`. Check per-phase mass balances and
repeat on a finer mesh. See the “Coupled hydraulic transport for shut-in and
restart” section in `docs/process/TWOFLUIDPIPE_MODEL.md`.

Each timestep:
1. Flowsheet-wide settings are applied. Each setter unit receives exactly one
   transient call, applying its specification and advancing its own clock once.
2. Simulation time advances, then due events and field inputs are applied.
3. Opt-in physical-step measurement devices are sampled once with the process UUID.
   Their held values are reused by controllers, history, and alarm evaluation.
4. Equipment updates, including its thermodynamic calculations, run in insertion
   order or dependency-aware graph levels when parallel transient execution is
   enabled. Setter units are excluded from these explicit, semi-implicit, and
   parallel equipment passes.
   Steady-state algebraic equipment still evaluates on every requested pass,
   but its local clock advances once per non-null timestep calculation identifier.
   Reusing an identifier may refine a recycle without advancing physical time;
   use a new identifier for the next physical timestep.
5. Explicitly registered control structures run in registration order after
   equipment and before standalone controllers. Duplicate registrations are
   coalesced by object identity and the process UUID is passed through unchanged.
6. Standalone controllers run; controllers actually executed inside equipment or
   by a registered control structure
   retain their equipment-specific timing for compatibility. Execution is
   coalesced by object identity and the timestep calculation identifier. Merely
   attaching a controller to equipment that does not execute it must not suppress
   the standalone update; repeated standalone registration runs once per step.
   `ControllerDeviceBaseClass` also makes repeated calls with one identifier
   idempotent, including semi-implicit equipment passes. Custom controllers
   integrated by equipment must implement the same identifier contract through
   `hasRunTransient(UUID)`.
7. History and alarms consume the held sample when present; otherwise they use the
   legacy direct measurement path.

A non-null UUID therefore identifies **one physical timestep**, not an entire
outer time-marching simulation. Refinements of that physical step reuse the
same physical-step UUID; the next accepted physical step must use a different
UUID. For ordinary loops `runTransient()` is safe because it creates a fresh
UUID each call. Deterministic safety/OTS workflows can use
`TransientStepIdentifier.deterministicPhysicalStep(scope, stepIndex)`.

The legacy two-argument `ProcessSystem.runTransientAdaptive(dt, id)` advances one
full step and recommends a following timestep using a temperature-change heuristic.
It does not reject/retry on a full-step versus two-half-step estimate. Its strict
qualification blocker remains; do not infer a different contract from its name.

For opt-in numerical acceptance, both `ProcessSystem` and `ProcessModel` provide
`runTransientAdaptive(requestedDt, parentId, AdaptiveTransientOptions)`. This first
profile requires concrete process/model owners, exactly aligned finite area clocks
and no shared mutable participant across different areas. Use explicit
minimum/maximum timestep, bounded attempts, integration order and a
`TransientErrorStateBinding` for every unique rollback participant, including
attached controllers. Each read-only serializable provider returns a nonempty
vector with stable owner/variable IDs, explicit units, finite values, positive
absolute tolerances and nonnegative relative tolerances. Numerical coverage must
be complete and the schema/tolerances must remain fixed across all trial states.
The caller remains responsible for auditing that the declared variables cover
the relevant physical and control state.

For concrete equilibrium separators, use `SeparatorTransientErrorStateProvider`
after inventory initialization. Supply explicit positive scales for `mol`,
`mol/s`, `m3`, `J`, `W`, `Pa`, `K` and `1`, plus a nonnegative relative tolerance.
It reads component/phase inventories, energy and outlet transport as well as
pressure/temperature. Feed, valve and controller bindings remain separate.
When initial oil/water pads are known, configure
`ThreePhaseSeparator.setInitialLiquidPhaseVolumes(oilM3, aqueousM3)` before
initialization. The default still allocates liquid holdup proportionally to
equilibrium throughput phase volumes. Explicit pads change the initial component
inventory while preserving global-equilibrium VU dynamics; finite-rate phase
transfer is outside this option. Use `setInitialLiquidLevels(oilLevelM, interfaceLevelM)` when
the heights are known and not the volumes. The CPA MEG regression requires breakthrough
and common-grid recovery refinement; pressure/level agreement alone is insufficient.
The bounded local evidence completes the composition-only case; pressure-disturbed
adaptive qualification remains open. Do not infer it from the fixed-step references.
Read [separator inventory and error-state guidance](../../../docs/process/equipment/separators.md#independent-initial-oil-and-aqueous-inventories).

The overload compares one full step with two half steps using maximum normalized
error, restores rejected trials in place, and commits the actual two-half-step
state. Distinct deterministic physical child UUIDs prevent idempotent controllers
from skipping the second half. Use a new parent UUID on the next call; preserve
result `getAcceptedStepSeconds()` versus `getSuggestedNextStepSeconds()` semantics.
Execution/provider/schema failures propagate after rollback; they are not accepted
as numerical progress. Exhausted bounds/attempts leave the step uncommitted.
Use `AdaptiveTransientException` reason (`MINIMUM_STEP`, `ATTEMPT_LIMIT`, or
`UNREPRESENTABLE_INTERVAL`), attempted-trial count, attempted step, normalized error
and limiting-variable evidence for numerical failure reports. A `NaN` error marks
an unavailable comparison; infinity marks an unbounded/overflowing error.

Only this new overload uses start-of-substep event timing and caps the interval at
the earliest future event across all area schedulers. Shared due events execute
before any area advances. Endpoint events remain pending until the following call,
so they cannot alter the interval that precedes their trigger time. Event actions
must have declared complete in-memory mutation scope; external effects are outside
the rollback contract. Callbacks must terminate and avoid due-now cross-scheduler
chains; the underlying scheduler has no callback budget. Newly inserted future
events trigger bounded rollback/localization, while a leftover past event fails
the interval. Keep exclusive ownership during adaptive execution.

Expect three physical evaluations per complete attempt plus snapshot/comparison and
rejected-trial cost. Default/legacy paths gain no adaptive work. The synthetic
quantitative tests establish the numerical acceptance/replay contract, while real
process-control and safety studies still need method/parameter qualification,
conservation/refinement evidence and explicit limits. Read the
[dynamic capability contract](../../../docs/process/dynamic-capability-contract.md#opt-in-numerical-adaptive-acceptance)
for the norm, provider contract, provenance, event and qualification boundaries.

## Basic Dynamic Setup

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;

// Build steady-state process first
SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 50.0);
fluid.addComponent("methane", 0.80);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);
fluid.addComponent("n-pentane", 0.05);
fluid.setMixingRule("classic");

Stream feed = new Stream("feed", fluid);
feed.setFlowRate(10000.0, "kg/hr");

Separator sep = new Separator("HP Sep", feed);
sep.setInternalDiameter(2.0);  // m — for dynamic simulation, set directly for level dynamics
sep.setSeparatorLength(6.0);   // m — for design purposes, use SeparatorMechanicalDesign instead

ThrottlingValve gasValve = new ThrottlingValve("gas valve", sep.getGasOutStream());
gasValve.setOutletPressure(20.0, "bara");

ThrottlingValve liqValve = new ThrottlingValve("liq valve", sep.getLiquidOutStream());
liqValve.setOutletPressure(10.0, "bara");

ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(sep);
process.add(gasValve);
process.add(liqValve);

// Run steady state first
process.run();
```

## TwoFluidPipe conservative thermal recovery

For blowdown or repressurization, the legacy post-step temperature update does not
recover temperature from transported total energy. The experimental
`setUseConservativeEnergyRecovery(true)` option must be selected before `run()`;
it initializes named-component inventories automatically, including pure fluids.
Select coupled pressure-momentum, Euler, energy enabled and slug tracking disabled.
Read [the two-fluid model guide](../../../docs/process/TWOFLUIDPIPE_MODEL.md#opt-in-conservative-transient-thermodynamic-recovery)
for unsupported combinations and qualification limits. Inspect
`getLastConservativeEnergyReport()` together with mass and component reports;
the legacy sensible thermal report is null in this mode. A successful interval
recovers common P/T from occupied volume and internal energy at each transported
phase composition. It does not qualify rich-fluid evaporation rates or asset
blowdown times. Regressions: `TwoFluidPipeConservativeEnergyTest` and
`ConservativeThermodynamicRecoveryTest`. Keep issue #4595 open until the complete
rich-phase-transition and refinement acceptance is demonstrated.

## Adding Measurement Devices

```java
// Pressure transmitter
PressureTransmitter PT100 = new PressureTransmitter("PT-100", sep);
PT100.setUnit("bara");
PT100.setMaximumValue(100.0);
PT100.setMinimumValue(0.0);
process.add(PT100);

// Level transmitter
LevelTransmitter LT100 = new LevelTransmitter("LT-100", sep);
LT100.setUnit("m");
process.add(LT100);

// Temperature transmitter
TemperatureTransmitter TT100 = new TemperatureTransmitter("TT-100", sep);
TT100.setUnit("C");
process.add(TT100);

// Flow transmitter
VolumeFlowTransmitter FT100 = new VolumeFlowTransmitter("FT-100", feed);
FT100.setUnit("kg/hr");
process.add(FT100);
```

## Controller Configuration

### PID Controller

```java
// Level controller on liquid OUTLET valve — DIRECT acting (reverseActing = false):
// level up (error > 0) -> output up -> outlet valve opens -> level falls. Setting
// reverseActing(true) here inverts the sign and makes the loop unstable (runaway).
ControllerDeviceInterface LC100 = new ControllerDeviceBaseClass();
LC100.setControllerSetPoint(1.0);          // Target level = 1.0 m
LC100.setTransmitter(LT100);              // Controlled variable
LC100.setReverseActing(false);            // liquid-outlet level valve is direct acting
LC100.setControllerParameters(0.5, 100.0, 10.0); // Kp, Ti (s), Td (s)

// Attach controller to valve
liqValve.addController("LC-100", LC100);

// Pressure controller on gas valve
ControllerDeviceInterface PC100 = new ControllerDeviceBaseClass();
PC100.setControllerSetPoint(50.0);         // Target pressure = 50 bara
PC100.setTransmitter(PT100);
PC100.setReverseActing(false);            // Pressure up -> valve opens more
PC100.setControllerParameters(1.0, 50.0, 0.0);

gasValve.addController("PC-100", PC100);
```

### Controller Tuning Guidelines

| Loop Type | Typical Kp | Typical Ti (s) | Typical Td (s) |
|-----------|-----------|----------------|-----------------|
| Level (averaging) | 0.5-2.0 | 60-300 | 0 |
| Level (tight) | 2.0-5.0 | 30-60 | 0-10 |
| Pressure (gas) | 0.5-2.0 | 20-100 | 0-5 |
| Flow | 0.3-1.0 | 5-30 | 0 |
| Temperature | 0.5-2.0 | 60-600 | 10-60 |

### Controller Deadband (SP-PV)

`ControllerDeviceBaseClass` supports a native SP-PV deadband via
`setDeadBand(double)` / `getDeadBand()`. While the absolute control error stays
inside the band the controller output is **frozen** (holds the last valve
position) and the integral term does **not** accumulate; default 0 disables it.
The deadband is in the controller error unit (percent in the default percent
mode, else the configured engineering unit). This is the standard DCS averaging-
level deadband used to stop valve cycling.

```java
levelController.setDeadBand(0.5);   // hold the valve while |PV - SP| <= 0.5 %
```

**Beware the deadband limit cycle.** On an integrating (level) process a
deadband delays correction until the level reaches the band edge; the delayed
correction then overshoots and the cycle repeats, giving a square-wave valve
trace. Removing (or shrinking) the deadband is the usual fix. If the installed
pip `neqsim` predates `setDeadBand`, emulate it by toggling controller mode
each step: `setMode(ControllerMode.MANUAL)` while `|PV%-SP%| <= deadband` (holds
output) and `setMode(ControllerMode.AUTO)` otherwise (bumpless resume) - this is
numerically identical to the native deadband.

### Dynamic level-loop recipe (get the sequence right)

A dynamic separator level loop only responds if the vessel is switched out of
steady-state mode **and** the liquid outlet valve is direct acting. The exact,
easy-to-get-wrong sequence is:

```java
// 1. Build and solve the steady state first (sets inventory, flows, holdup).
process.run();

// 2. Switch the vessel (and its outlet valve) to dynamic mode. If this is left
//    on, the separator recomputes steady state every step and the level is
//    pinned at its default (0.5 fraction) no matter what the controller does.
sep.setCalculateSteadyState(false);
liqValve.setCalculateSteadyState(false);

// 3. Set the physical geometry and the starting liquid level (as a 0..1 fraction
//    of the vessel). Do this AFTER run() so it is not overwritten by steady state.
sep.setInternalDiameter(2.0);   // m — drives holdup volume / level dynamics
sep.setSeparatorLength(6.0);    // m
sep.setLiquidLevel(0.30);       // start at 30 %

// 4. Direct-acting level controller on the liquid OUTLET valve (see above).
LevelTransmitter LT100 = new LevelTransmitter("LT-100", sep);
LT100.setUnit("m");
ControllerDeviceInterface LC100 = new ControllerDeviceBaseClass();
LC100.setTransmitter(LT100);
LC100.setControllerSetPoint(0.30 * sep.getInternalDiameter()); // SP in the LT unit
LC100.setReverseActing(false);                 // liquid-outlet level valve = direct acting
LC100.setControllerParameters(1.0, 300.0, 0.0); // averaging level: loose Kp, long Ti, no Td
liqValve.addController("LC-100", LC100);

// 5. Advance the transient with a fresh physical-step identity each step.
for (long step = 0; step < 600; step++) {
  java.util.UUID physicalStepId =
      neqsim.process.dynamics.TransientStepIdentifier.deterministicPhysicalStep("level-loop", step);
  process.runTransient(1.0, physicalStepId);   // dt = 1 s
}
```

**Gotchas:**
- **Level pinned at 0.5** — the vessel is still in steady-state mode; call
  `setCalculateSteadyState(false)` on the separator (and its outlet valve).
- A dynamic `Tank` is a closed vessel by default. To fill or empty an atmospheric
  storage tank, call `setVentPressure(bara)` and `setInitialLiquidLevel(fraction)`
  before `run()`, and read `getLiquidLevel()` or `getLiquidHeight()`.
- **Level runs away** — the liquid-outlet level controller is reverse acting; it
  must be `setReverseActing(false)` (direct acting). A gas-outlet pressure valve
  is also direct acting (`false`); reverse acting is for cases where more output
  reduces the measured value (e.g. a controller manipulating an inlet/feed valve).
- **Set `setLiquidLevel` after `run()`** — a steady-state solve resets the level,
  so set the starting level and geometry after the first `run()`.
- **One UUID per physical step** — do not create one UUID before the outer time
  loop and reuse it. Built-in controllers/equipment intentionally treat repeated
  calls with one UUID as refinements of the same physical timestep.
- For an averaging level loop, use a loose `Kp` and long `Ti` (see the tuning
  table) and consider an SP-PV deadband only with care (see the limit-cycle note
  above).

After the run, use `ControllerPerformanceMetrics.fromEventLog(LC100.getEventLog())`
(or `LC100.getPerformanceMetrics()`) to score the tuning (IAE/ISE/ITAE, PV
variability, valve travel and reversals, settling time) — see the KPI section below.

### Dynamic pressure-inventory loop recipe

A pressure loop needs a real compressible inventory. A valve between two imposed-pressure
streams verifies action and hydraulics, but it cannot demonstrate pressure regulation. For the
canonical separator chain:

1. Configure separator diameter, length and starting level, then disable steady-state calculation.
2. Put a gas pressure-control valve on the outlet with a lower declared downstream pressure,
   actuator lag and physical-step idempotency enabled.
3. Set the PCV embedded controller to manual when an external PID owns the command.
4. Register a physical-step-sampled `PressureTransmitter` on the separator gas outlet and attach an
   engineering-unit, direct-acting PID to the PCV.
5. Check each component inventory, the fixed-volume/internal-energy flash residual, pressure and
   temperature bounds, held scan order, valve travel and timestep sensitivity.

`SeparatorPressureControlChainTest` is the public reference implementation. Its SRK/classic wet-gas
case uses a 2.2 m by 7.0 m separator, 55 bara initial pressure, 45 bara downstream boundary,
20 to 28 kg/s feed step, one-second scans, `Kp = 6.0`, `Ti = 30 s` and 4 s actuator lag. The
70 s regression limits peak pressure to 56.68 bara, pressure IAE to 84.6 bar-s and PCV travel to
21.38 percentage points; it also requires exact rollback/restart/repeatability and 1.0/0.5 s
refinement. These values qualify only the synthetic numerical chain. Do not reuse the tuning or
limits as a plant design basis.

### Audit separator cumulative energy independently of response

Enable `setTransientEnergyBalanceTrackingEnabled(true)` on an exact concrete
`Separator` after steady/inventory initialization. Read availability and coverage
with `getTransientEnergyBalanceTrackingStatus()` and
`getTransientEnergyBalanceCoverageIssue()`; null last report means no measured
accepted update, not zero energy error. Reject uninstrumented subclasses,
including `ThreePhaseSeparator`, as unsupported.

Read `getLastTransientEnergyBalanceReport()` for consumed ordered enthalpy/heat
terms, accepted-dt elapsed time, epoch, local VU defect and final published
inventory energy. Compare `getAcceptedVuEnergyJ()` with `getPublishedEnergyJ()`;
do not confuse a locally accepted flash with complete-window energy closure.
Apply an explicit frozen criterion through `assessTransientEnergyBalance(limit)`;
it gates maximum absolute cumulative debt using the reported initial-U scale.
Keep response PASS, energy FAIL/INCOMPLETE and qualification HOLD separate.
Retain the original criterion during timestep refinement and report raw J
residuals, scale, extrema and sums of absolute local VU defects.

Require exact ordered external balance, on/off trajectory parity, reset/epoch,
snapshot/restart and rejected-step evidence. Treat skipped steps, excluded
nonzero liquid withdrawal and steady reevaluation as incomplete coverage.
Never reconstruct consumed inlet enthalpy from post-step ports after the mixer
has been refreshed. Read the [native diagnostic contract](../../../docs/process/dynamic-capability-contract.md#opt-in-separator-cumulative-energy-diagnostics)
for the bounded default-off API, scale and unsupported-mode limits.

### Advanced ESD, voting and manual trip with actual inputs

Use registered native held instruments with enabled transient sampling and
`SafetyFunctionChannel.highTripFromMeasurement(...)` or
`lowTripFromMeasurement(...)`. Derive channels from the actual executing process
copy; references captured from the source graph are rejected. For an unlinked
native `PushButton`, use `manualTripFromPushButton(...)`. Legacy custom extractors
have unverified input identity and are not a substitute for actual configured
instrument readback. Duplicate channel objects and duplicate normalized channel
tags are rejected. Distinct software tags do not establish hardware independence.

Preserve native semantics explicitly: response delay is continuous-demand
qualification on held samples; qualified channels latch until reset; bypass keeps
fixed m-out-of-n voting. Test nonoverlapping qualified pulses, pre-vote pause with
no actuation, post-actuation resume, failed-child preservation and reset/retrip.
Reset clears bookkeeping and does not reopen equipment or authorize operation.
Use current held conditions and a separate explicit operator reopening, retaining
each native trace epoch before reset.

For quantitative cases use event-exact timing and whole-window
`DynamicScenarioCriterion.EvaluationMode.MAINTAIN_BOUNDS` for pressure envelopes
and no-trip invariants. Set its positive deadline to the full intended event
window and require start/end coverage. Default reach-by-deadline can pass an
initial normal sample despite a later violation. Neither mode proves behavior
between samples. Read actual accepted physical UUID and dt from
`ProcessSystem.getCalculationIdentifier()` and `getTimeStep()`; rounding
wall-time/nominal-dt fails on real short final alignment steps.

Use actual finite-stroke `ESDValve`, native `ESDLogic`/`TripValveAction`, and
`ParallelActionGroup` where simultaneous valve commands are required. Legacy
HIPPS immediate commands or stored closure-time metadata do not prove physical
travel. Retain exact native target identities and supported trip-action readback;
an energizing/opening/opaque action with the same target is not equivalent trip
configuration. Command issuance, each actual valve closure, pressure response and
failed/slow/inhibited negative controls need separate assertions.

After canonical PID inputs/action configuration, definition IDs and evidence
references are frozen, use `EngineeringSimulationRunner.runStrict(project)` for
direct typed project evidence. Do not attach unrelated same-name results. The
public `AdvancedV101SafetyStudy` fixture uses actual V100/V101 inventories, three
PI loops and 17 devices (16 held plus 1 discrete manual input); its 18 profiles plus
five half-dt cases retain expected native FAIL results. Keep per-vessel energy
coverage/debt and independent raw consumed-boundary audits separate from response.
The frozen 1e-5 energy limit and qualification HOLD remain even if whole-slice
residuals partly cancel. This is a proposed design study, not SIL, ISO/IEC or
construction approval. See the [closed-loop verification contract](../../../docs/process/safety/closed-loop-sif-verification.md)
and public study resource README for the tested model and commands.

### Loop-tuning KPIs (ControllerPerformanceMetrics)

`ControllerPerformanceMetrics`
(`neqsim.process.controllerdevice.ControllerPerformanceMetrics`) computes the
standard loop-tuning KPIs from a controller event log (or from raw time / PV / SP
/ output arrays) so tuning studies report consistent numbers without
re-implementing the definitions. It is the preferred way to compare two PID
tunings on the same disturbance.

Metrics: `getIntegralAbsoluteError()` (IAE), `getIntegralSquaredError()` (ISE),
`getIntegralTimeAbsoluteError()` (ITAE, time referenced to the first sample),
`getProcessValueStandardDeviation()` (PV variability), `getPeakAbsoluteError()`,
`getControllerOutputTravel()` (total valve travel), `getControllerOutputReversals()`
(valve direction reversals), and `getSettlingTime()` (time of the last sample
outside the settling band, default 2 % of max(|SP|, 1)).

```java
// After a runTransient loop with a logging controller:
ControllerPerformanceMetrics kpi = LC100.getPerformanceMetrics();          // from getEventLog()
// or, explicitly / with a custom settling band:
ControllerPerformanceMetrics kpi2 =
    ControllerPerformanceMetrics.fromEventLog(LC100.getEventLog(), 0.05);   // 5 % band

double iae = kpi.getIntegralAbsoluteError();
double valveTravel = kpi.getControllerOutputTravel();
int reversals = kpi.getControllerOutputReversals();
double settlingTime = kpi.getSettlingTime();
logger.info("IAE={} travel={} reversals={} settle={} s", iae, valveTravel, reversals, settlingTime);

// Or build directly from arrays (e.g. PV/OP pulled from a historian):
ControllerPerformanceMetrics kpi3 =
    ControllerPerformanceMetrics.fromArrays(time, pv, sp, op);
```

- Integral criteria use trapezoidal integration over the sample intervals, so
  irregular time steps are handled correctly.
- A **lower** IAE/ISE/ITAE means tighter regulation; **lower** valve travel and
  reversals means gentler actuator duty. Tuning trade-offs usually pit the two
  against each other (tighter control costs more valve movement).
- `resetEventLog()` on the controller before the disturbance so the KPIs cover
  only the window of interest.

### Canonical controls qualification suite

Use `ControlsBenchmarkSuite` when a request needs a deterministic regression
check across NeqSim's canonical level, pressure, cascade, split-range,
anti-surge, and compressor speed/recycle control structures:

```java
import neqsim.process.controllerdevice.ControlsBenchmarkSuite;

ControlsBenchmarkSuite.Report report = ControlsBenchmarkSuite.runCanonicalSuite();
boolean qualified = report.isPassed();
```

Inspect `report.getCases()` for the uniform time/PV/SP/output traces,
`ControllerPerformanceMetrics`, physical acceptance detail, and final errors.
The report also exposes the dedicated `AgentBenchmarkSuite` verdict through
`getAgentBenchmarkReport()`. See
[`docs/benchmarks/controls_benchmark.md`](../../../docs/benchmarks/controls_benchmark.md)
for equations, declared challenges, numerical gates, and current CI reference
values.

The suite qualifies deterministic control execution and KPI reporting against
transparent surrogate plants. It is not a substitute for field tuning, vendor
compressor data, severe-slugging qualification, a safety-instrumented function,
or commissioning validation.

### Anti-Surge Control (dynamic)

`AntiSurgeController` (`neqsim.process.controllerdevice.AntiSurgeController`) is a
purpose-built **reverse-acting PI** controller that reads the compressor
`getDistanceToSurge()` and drives a recycle (spill-back) `ThrottlingValve` open
when the margin falls below the set point, then closes it again on recovery.

```java
import neqsim.process.controllerdevice.AntiSurgeController;

// distance to surge ~ (operating flow / surge flow - 1); only meaningful once a
// compressor chart with an active surge curve exists.
AntiSurgeController asc = new AntiSurgeController("anti-surge", compressor, recycleValve);
asc.setSurgeMarginSetPoint(0.10);   // protect a 10% distance-to-surge margin
asc.setProportionalGain(400.0);     // percent opening per unit margin error
asc.setIntegralTime(20.0);          // s
asc.setOpeningRange(0.0, 100.0);    // valve opening clamp (%) with anti-windup
asc.setActive(true);
recycleValve.addController("anti-surge", asc);
```

Control law each transient step: `error = setPoint - distanceToSurge`,
`integral += Kp/Ti * error * dt`, `opening = clamp(Kp*error + integral)` with
anti-windup; the controller applies the opening directly to the recycle valve.

**Reproducible benchmark.** `AntiSurgeDynamicBenchmark`
(`neqsim.process.util.scenario.AntiSurgeDynamicBenchmark`) drives the real
controller against a transparent first-order gas-path surrogate
`m_{k+1} = m_k - d*dt + a*(u/100)*dt` (m = distance to surge, d = disturbance
rate, a = recycle authority, u = valve opening %). It is deterministic and
always converges, so it is the preferred way to verify or tune the control law:

```java
import neqsim.process.util.scenario.AntiSurgeDynamicBenchmark;

AntiSurgeDynamicBenchmark bench = new AntiSurgeDynamicBenchmark();
bench.setInitialMargin(0.30);
bench.setDisturbanceRate(0.020);   // flow loss erodes the margin (/s)
bench.setRecycleAuthority(0.060);  // fully open recycle restores margin (/s)
bench.setTimeStep(1.0);
bench.setNumberOfSteps(120);
bench.getController().setSurgeMarginSetPoint(0.10);
bench.run(false);                   // open loop  -> surges (margin < 0)
bench.run(true);                    // closed loop -> margin held at set point
boolean safe = bench.isSurgeAvoided();
```

**Critical gotchas when wiring a full dynamic recycle flowsheet:**

- A fixed-factor `Splitter` (`setSplitFactors([0.97, 0.03])`) **pins the recycle
  fraction** in dynamic mode, so the anti-surge valve has no authority over the
  actual recycle flow — the controller can hit 100% with no effect. Let the
  recycle flow be set by the valve (`setCv`/resistance), or use the steady-state
  anti-surge `Calculator` pattern instead.
- Once the operating point crosses left of the surge line, `getDistanceToSurge()`
  **clamps at -1.0 and the steady solver cannot climb back out**; a flowsheet
  driven into deep surge will not self-heal even after the inlet is reopened.
  Apply *gradual/ramped* disturbances and keep the machine off deep surge.
- Aggressive proportional gain can slam the recycle valve to its minimum opening,
  starve a stream, and trigger an SRK flash `NaN`
  (`PhaseSrkEos:molarVolume ... NaN`). Keep gains moderate and the valve off hard
  minimum.
- To demonstrate or tune the control *law* cleanly, prefer
  `AntiSurgeDynamicBenchmark` (or a transparent gas-path surrogate) over a full
  recycle flowsheet that can stick in deep surge.

For coordinated compressor-train studies, use
`CompressorAntiSurgeApplication` (`neqsim.process.equipment.compressor`) as the
supervisory scan layer. Each `StageApplication` can bind directly to real NeqSim
topology objects with `bindTopology(process, compressor, hotRecycleValve,
coldRecycleValve, recycleCooler, suctionMixer, hotRecycle, coldRecycle)`. A scan
then writes hot/cold recycle valve openings and optional compressor speed
runback to the real units, and `runDynamicStep(scanInput, dt)` advances the
bound `ProcessSystem` with `runTransient()`.

Use this application layer when the study needs stage coordination,
startup/shutdown or trip states, hot/cold recycle split, operator diagnostics,
commissioning checks, or speed runback in one executable dynamic model. Keep
`Recycle` blocks algebraic unless they have explicit transient inventory
support; valve, compressor, cooler, mixer, and volume-capable equipment should
carry the dynamic response. The application layer reports
`NOT_CERTIFIED_FOR_PROTECTION` and is for simulation/advisory studies, not a
certified machinery-protection package.

For production-readiness evidence, pass the actual compressor cases and transient response
limits to `CompressorProtectionQualificationCalculation`; it checks map margins,
extrapolation, driver/start-up/rundown, response time, rotor separation, settle-out and
vendor acceptance without certifying the protection system. For piping, pass ordered
`TwoFluidPipe`, water-hammer, or externally governed solver samples to
`TransientPipingQualificationCalculation`. That module checks acoustic resolution and
line-pack balance before pressure, slug, velocity and stress limits, and deliberately does
not treat a quasi-steady time series as distributed-transient evidence. Production mode
requires the controlled context attribute `distributedTransientModel=approved`.

## TwoFluidPipe Phase Appearance and Disappearance

Read the
[TwoFluidPipe evidence matrix](../../../docs/process/twofluidpipe-evidence-matrix.md)
before selecting a steady or transient configuration. It is the canonical
distinction between implemented, numerically verified, experimentally qualified,
failed, and unsupported behavior.

A phase that has relaxed to less than one molecule in a cell is merged, with its momentum, into the
dominant phase after each accepted conservative-energy substep, so a revaporised liquid ends at
exactly zero instead of decaying to a subnormal mass that stops the run about 740 relaxation times
later. Expect `getFinalMassKg(Phase.OIL) == 0.0` and `SINGLE_PHASE_GAS` once the liquid is gone; do
not add a holdup floor or shorten the run to avoid the old "Endpoint primitive values must be
finite" stop. In annular flow a film thinner than the wall roughness no longer shields the wall
(gas wall shear on the exposed fraction `1 - delta / roughness`, full dry-wall shear below 1e-10 m).
The conservative-energy transient no longer depends on the internal step beyond a first-order time
error (corrected 2026-11-30: friction at the end-of-step velocity, momentum interpolation carried from
step to step). Measured on a 500 km, 10-cell rich-gas blowdown at CFL 0.3, 0.15, 0.075 and 0.0375: liquid
in the line changed 6.8, 3.0 and 1.4 % per halving before and less than 0.01 % after. Results made before
that date (the 707 km case: 5 to 12 % per halving) must be rerun, not rescaled. A repeat at half the CFL
number is still the check to report for a new line, and it is still required for the other transient
routes, which were not changed; the reporting interval passed to `runTransient` is not the step that
matters.
Check the gas velocity profile after a fast refill: values near 200 m/s in trace-liquid cells mean
the friction limits are missing from the build.

For non-equilibrium condensation and evaporation without a user-supplied rate, set
`pipe.setFilmInterphaseTransfer(new FilmInterphaseTransfer())` after
`prepareConservativeEnergyTransientFromSteadyState()`. Each wet cell is solved with the
Krishna-Standart film model of `neqsim.fluidmechanics` at its own holdup and phase speeds; the
default law starts every component at its Maxwell-Stefan film flux and approaches local equilibrium
exponentially, so it is stable on pipeline steps. Three routes are kept apart: a phase that is
unstable on its own splits in its bulk (gas below its dew point sheds fog, oil above its bubble
point flashes; `setBulkPhaseSplit`, 30 s split time), two stable phases exchange through the film,
and phases that are miscible at first contact mix with the radial turbulent mixing time
(`CellMode.MISCIBLE`, `setMiscibleMixingTime`). So a blowdown condenses close to equilibrium, while
evaporation during repressurisation is interface-limited: expect liquid to outlast the equilibrium
prediction in a refill. Do not switch the bulk split off except to show its effect. Run every case twice through the same
closure, with `setEquilibriumMode(true)` (relaxation to local equilibrium, no film solve) and without,
and report the difference as the non-equilibrium effect. The liquid can be oil, an aqueous phase
(water and glycol carry-over; use CPA with `setMultiPhaseCheck(true)`), or both: each liquid gets its
own film with the gas, they share the interface by volume, and `getAqueousModes()`,
`getAqueousCharacteristicTimesSeconds()` and `getLiquidLiquidRatesKgPerMetreSecond()` report the
aqueous side. A small aqueous phase beside condensate exchanges slowly; glycol absorbs water through
the interface without fog. For glycol carried from a TEG contactor into a dense-phase export line,
build the inlet fluid from the contactor equilibrium plus the entrained liquid (pattern in
`TwoFluidPipeTegCarryOverTest`): at 200 bara and 50 C it is one phase, the liquid that drops out along
the line is 94 to 98 wt% TEG, and in steady flow equilibrium mode gave the same inventory as
non-equilibrium mode at a third of the run time (707 km line, 2026-11-29). Hydrates and ice are not modelled. Read
`docs/process/non-equilibrium-two-phase-pipe-flow.md` first. Interfacial area is the largest
uncertainty: run the case twice, with `setDropletField(false)` (default, film interface only) and
`setDropletField(true)` (entrained droplets, close to equilibrium wherever the gas moves), and
report both as bounds. A liquid layer is by default spread up the wall by the gas
(`InterfaceWidthModel.GAS_DRIVEN_SPREADING`, the Grolman-Fortuin wetted-wall term, extrapolated from
15-51 mm pipes at ambient pressure) and liquid landing above the layer is a draining wall film
(`setDrainingWallFilm`, `setRetainedWallFilmThickness`); `getWettedWallFractions()` and
`getWallFilmKgPerMetre()` report them. For a lower bound of the layer interface use
`setInterfaceWidthModel(InterfaceWidthModel.FLAT_INTERFACE)` with `setDrainingWallFilm(false)`. On
a 707 km, 1 m rich-gas line (blowdown, 12 h hold, restart; 2026-11-29) the two together changed
the liquid at the end of the hold from 1,716 to 1,696 t at CFL 0.15 and from 1,778 to 1,806 t at
CFL 0.075 (equilibrium 1,324 and 1,440 t): less than the time-step scatter of the solver, so do not
expect them to close the gap to equilibrium. Call `setUpdateInterval(300.0)` on long lines (a film solve costs 10–100 ms per cell)
and read `getLastFilmInterphaseTransferResult()`: `getSlowestTimeConstantsSeconds()`,
`getCharacteristicTimesSeconds()`, `getModes()`, `getFogRatesKgPerMetreSecond()`,
`getFlashingRatesKgPerMetreSecond()`, `getMiscibleMixingTimesSeconds()`, `getCounterEquilibrium()`,
`getFilmFailureCount()`. Liquid in a `MISCIBLE` cell is a rich dense layer, not a second phase:
report it apart from immiscible liquid. Do not select
`TransferLaw.FILM_FLUX` on pipeline time steps: it is explicit and turned whole cells into oil at
the onset of condensation in a 50 km test. `TWO_RESISTANCE_RELAXATION` overstates the rates of butane
to heptane by a factor of 2 to 8 against the film flux. Report the interface assumptions with the result (`setWallCondensation`, regime-specific
film nodes via `setRegimeSpecificFilm`, interfacial-friction analogy with natural convection on
the gas side, 30 s fallback where no film exists) and run `setInterfaceAreaFactor` as a
sensitivity. The fallback, not a film rate, removes the last liquid once the local pressure passes
the phase envelope, so quote that liquid-free time as a lower estimate. It requires dry gas/oil of hydrocarbons and
inert gases and excludes `HydrocarbonPoolTransfer` and `NonEquilibriumFilmTransfer`.

When `TwoFluidPipe.setIncludeMassTransfer(true)` is enabled, flash-driven transfer is phase
resolved. In conservative-energy Euler mode on a dry gas/oil grid, use conserved component
inventory differences from the local flashed targets, rather than assigning all new oil its final
equilibrium composition. Carry opposing species transfers with their actual donor momentum and
keep one total-energy owner. This remains an approximate relaxation, not predictive evaporation.
Positive aqueous inventory/equilibrium retains the preceding source contract below.
For a dry hydrocarbon finite-rate sensitivity, use `HydrocarbonPoolTransfer` only with
conservative-energy Euler. Supply component $k_i$ values (m/s), evaporation enthalpies (J/kg),
interface-width fraction and available heat (W/m); never infer them from the relaxation time.
The closure uses the same equilibrium component target, component inventory, donor momentum and
total-energy owners. Require zero-drive/area, donor/heat-limit, unseeded appearance, refinement and
ledger gates. Label results parameterized screening until coefficients pass independent public
calibration and validation. Do not call this elapsed pool-depletion, physical restart or pigging
qualification.
The 100 W/m finite-heat 780 s rich-gas cycle is numerical mesh/time evidence only. It crosses the cubic
EOS diagnostic $V/B=1.75$ label transition by explicitly retaining the requested root while the
positive-compressibility, Jacobian and energy-admissibility guards remain active. Do not clip
composition or change the configured root to manufacture a restart result.
For a conservative pressure-driven restart, select `CONSTANT_PRESSURE`, optionally set an explicit
reservoir with `setInletBoundaryFluid(...)`, and ramp from `getInletFacePressure("Pa")`. The solver
reflashes the reservoir at the prescribed pressure and resolves signed phase speed from acoustic
impedance; it no longer treats pressure traction as zero-advection refill. The isolated-reservoir
route reuses one flash across internal stages at the same pressure; verify the
performance safeguard with `getPressureInletFlashCount()`. A live connected stream remains uncached.
The complete declared cycle closes mass, named-component and energy ledgers on 12/24 cells and
0.5/0.25 s intervals, but
the time-refined trace retains one small unfiltered opening reversal. Treat this as numerical
boundary/restart evidence, not independent surge, field, gelled-oil or repeated-cycle validation.
Use `HydrocarbonPoolTransfer.forHydrostaticPool(...)` only for stationary or slowly draining
stratified terrain pools. Use `forStratifiedFlow(...)` for a flowing circular-stratified interface:
its local holdup chord preserves integrated area and component sources under subdivision of a
uniform state, including nonuniform cells and finite heat limits. Independent per-cell horizontal
puddles introduce cell-length dependence during a flowing restart. The two area assumptions are
distinct models; retain the historical hydrostatic-cycle failure as evidence rather than claiming
the flowing closure validates static-pool convergence. Inspect interface-area, equilibrium-appearance and unresolved-trace-area
diagnostics. Representable long-cell trace wedges retain their leading-edge depth without a liquid
floor; any reported fallback remains a numerical-resolution warning. Configure deliberate wall
inventory with `setInitialWallTemperatureProfile(...)`
before `run()` and retain the wall profile through every event/replay. In multilayer mode, its one
temperature per cell initializes every radial layer uniformly; the layers evolve independently and
a new steady run clears the old radial inventory. Mesh refinement must preserve physical terrain
breakpoints and outlet length; a "last three cells" level-outlet rule compares different pipes.
The wall-coupled 12/24-cell cycle fixes the final 1250 m at -333.5 m on both meshes and retains
the 10% peak/final inventory gates. Consult its hydrocarbon-pool-transfer receipt for the executed
result. Maximum single-cell interface area is extensive and is not a convergence target.
A moving pig still needs separate distributed moving-volume, face-flux and pressure-work
conservation and qualified inlet states.
For a declared restart-opening window, use `TwoFluidPipeReport.analyzePressureTrace(...)` to report
unfiltered extrema, peak-to-peak pressure, maximum sample rate, total/excess variation and reversal
count with an explicit Pa gate. Preserve the sample interval and do not promote this diagnostic to a
surge qualification without mesh/time and independent evidence.
For pressure-protection, rating or allowable checks on a `TwoFluidPipe`, take zone peaks from
`getLastIntervalPeakPressureProfile("bara")` (and `getLastIntervalPeakInletFacePressure`) after each
`runTransient` call, not from `getPressureProfile()` samples. Require
`isLastIntervalPressureEnvelopeSubstepResolved()`. Riser-base gas-pocket collapse after shut-in can
rise and decay inside one outer step. Measured 2026-11-20 on the synthetic tie-back
(`examples/production-decision/tieback-protection.md`): at the default CFL 0.5 the substep envelope
moved by up to 7.9 bar with the outer step. A later replay on `5a09e550` with CFL 0.25 changed the
LC2 peak by 2.80 bar when halving the outer step and by 5.88 bar when refining from 60 to 120
cells. Use CFL 0.25 as the fixture's starting point and repeat outer-step, CFL and adjacent mesh
comparisons on the current source. Record the fixed riser-base pressure history and wave arrival
alongside zone-wide substep peaks. See `docs/wiki/two_fluid_reporting_and_validation.md`.
Condensation must use equilibrium hydrocarbon-liquid and aqueous-liquid **mass**
contributions; never use the current cell water cut to identify a phase that is not yet present.
For evaporation, withdraw from the actual oil and water conservative inventories and bound each
withdrawal by `phase mass / relaxation time`. An absent phase must have exactly zero evaporation
source.

Transferred momentum follows donor velocity. During condensation, gas loses mass and momentum at
gas velocity and the receiving oil/water phases gain that momentum. During evaporation, each liquid
loses momentum at its own velocity and gas receives their sum. Validate both invariants:

```text
gas mass source + oil mass source + water mass source = 0
gas momentum source + oil momentum source + water momentum source = 0
```

For a phase-transition regression, cross a real SRK/CPA dew point in both directions without finite
oil or water seeding. Check gas, oil, water, liquid, and total closure with
`TwoFluidMassBalanceReport`; sweep nearby temperatures, refine time step and mesh, repeat the run,
and compare rigorous flash with `FlashTable`. The flash table must retain the oil/aqueous liquid mass
split. Record EOS, mixing rule, composition, absolute pressure, temperature, mass-transfer
relaxation time, and units. With named-component transport, freeze component source compositions
and their partial-enthalpy latent source from the same RHS-stage equilibrium state as the
hydrodynamic phase source. A disappearing phase uses its conserved donor composition for the
property state; a receiving phase still uses only the equilibrium flash composition. Require
phase, total, named-component, interphase, bounded-fraction, and latent-inclusive energy closure.

The conservative Lagrangian slug/film + named-component + phase-transfer + thermal combination is
currently verified only with single-stage Euler. Reject a multi-stage selection before mutation
until intermediate phase appearance owns stage-local component inventories. Signed outlet backflow
with named-component transport requires `setOutletBoundaryFluid(externalFluid)` before
`setAllowOutletPhaseBackflow(true)`; this explicitly owns reversed phase composition, density, and
enthalpy. The last interior composition is not a valid inflow boundary. Treat the synthetic
same-gas pressure-ramp regression as boundary-contract evidence only, not complete restart or
evaporation-rate qualification. When the physical outlet is a gas takeoff above retained liquid,
use `setGasOnlyOutletTakeoff(true)` with a constant-pressure outlet; do not zero liquid inventories
or manufacture a separator mixture. The mode closes external oil/water mass, component and
advected-energy flux while preserving their traction and internal drainage. None of these numerical contracts establishes equivalence with a
commercial transient multiphase simulator.

A negative prescribed inlet mass rate is pipe outflow: phase split, composition and enthalpy come
from the first finite-volume cell, not the external feed. Audit countercurrent boundary cases with
`getLastBoundaryPhaseMomentumFluxes()` and `getLastBoundaryPhasePressureForces()` so donor advection
and interior pressure traction remain distinct. These are boundary diagnostics, not a whole-domain
momentum-conservation claim or physical restart qualification.

## TwoFluidPipe Regime-Transition Continuation

Transient wall-friction, interfacial-friction, interfacial-area, and entrainment sources must
consume the dimensionless normalized weights from `FlowRegimeDetector.classify(...)`. Do not
reintroduce `detectFlowRegime(...)` as a hard source switch: the steady hold-up and transient
momentum paths would then see different closures at the same state. Keep stratified geometry active
whenever a stratified weight is non-zero. Pure-regime endpoints must reproduce the original closure
exactly.

Blend interfacial forces directly as the weighted sum of each regime's shear times area;
separately averaging the two factors introduces spurious cross terms. Verify the actual
momentum source and equal/opposite phase reactions in transition tests.

This continuation does not authorize changes to regime criteria, transition-band widths, hold-up
correlations, or regime-specific friction models. It remains experimental until the public
Tengesdal envelope, the liquid-rich 1,800 s inventory criterion, conservation, nonlinear
convergence, nearby operating points, refinement, and runtime gates all pass. Continue to reject a
completed time loop whose sticky coupled-solver diagnostics fire.

## TwoFluidPipe Coupled Pressure-Momentum Gate

For a source-free steady-to-transient handoff, first verify that
`getGasMassFlowProfile()`, `getOilMassFlowProfile()` and `getWaterMassFlowProfile()` are each
flat. Local steady flashes may refresh properties but must not repartition transported phase mass
unless the transient phase-transfer sources are enabled. In dispersed oil-water flow, use the
regime detector's Hinze droplet size through
`calcOilWaterInterfacialAreaPerLength()`; a pipe-scale line interface under-resolves droplet drag.
The 5.4 km synthetic riser fixture is numerically verified for 60 s on 60/120 cells and 0.25/0.125 s
reporting steps with nonnegative accepted phase outlet transfer and less than 0.1% phase-inventory
drift. This is a fixed-boundary initialization gate, not severe-slugging or experimental evidence.

Before a choke move on a three-phase riser, check `getOilWaterFlowRegimeProfile()` against the
gas-liquid regime. Annular, churn, bubbly and mist cells must report a dispersed oil-water state:
gas shear sets the mixing scale (`TwoFluidSection.calcOilWaterMixingVelocity()`), and the steady
slip split uses the same velocity. If a stepped run shows water falling against rising oil in the
riser, check for an oil-water regime flip. The steady-consistency correction now drops its relative
oil-water force on such a flip and keeps only the combined liquid force. Measured 2026-11-15 on the
5.4 km fixture with a pressure-coupled choke stepped 65% to 58%: water outflow formerly stopped at
13 s on 60 cells, 0.25 s steps (12.75 s at 0.125 s, 13.25 s on 120 cells). It now stays positive
through 150 s (about 1.0 kg/s on 60 cells, 0.85 kg/s on 120) while the riser gains about 400-520 kg
of liquid as gas slows. Regression: `TwoFluidPipeThreePhaseChokeStepTest`
(equinor/neqsim#5046).

On the coupled route without mass transfer, component transport or non-equilibrium film transfer,
property updates advance gas and oil density at frozen composition
(`setFrozenCompositionDensityUpdate`, default true). Do not switch it off for a pack-up, shut-in or
HIPPS study: the equilibrium reset swells the oil at fixed mass and makes gas-bearing cells alternate
above about 180 bara. Measured 2026-11-22 on a closed 400 m line fed 50 kg/s for 20 s from 170 bara:
229 bara by frozen-composition compression of the pipe inventory, 234 bara with the default, 334 bara
with the reset (`TwoFluidPipeFrozenCompositionDensityTest`). The default describes phases that
exchange no mass; when gas dissolving into oil matters over the pack-up time, enable mass transfer
or component transport and say which was used.

A low rate in a hilly line drains the downhill film almost completely. Friction on such a film is too stiff
for the acoustic substep, so this route uses implicit friction for those substeps by itself
(`TwoFluidPipeStiffFrictionTest`). NeqSim 3.32.0 does not have this: the run stops with `velocity limiter
engaged` and a liquid at several hundred m/s. Catch the `IllegalStateException` of `runTransient` and check
`isSimulationValid()`, which is false after a stopped interval. A completed low-rate run shows numerical
stability only. Repeat it on a finer mesh before you use slug volumes or peak rates.

In a rising cell the regime detector requires a void fraction below 0.52 for bubble flow
(`FlowRegimeNearDryRiserTest`). A near-dry closed riser top can still change regime when its gas
velocity changes sign. Measured 2026-11-22 on a 15.6 km tie-back packing to 232 barg with the default
flux: 23 riser-top steps above 1 bar in 3000 s, 13 bar at most (131 bar before the frozen-composition
update); `setMaterialWaveRusanovEnabled(true)` gave steps up to 83 bar there. Read the pack-up rate
and inlet pressure from such a run, and do not read riser-top film velocities at the recovery limit,
or the pressure steps with them, as a pressure peak.

For a liquid-rich pressure outlet that physically permits phase fallback, the coupled path requires
all four options. Keep the nonlinear controls explicit in reproducible studies:

```java
pipe.setEnableInterfacialPressure(true);
pipe.setImplicitInterfacialPressureCoupling(true);
pipe.setEnableCoupledPressureMomentum(true);
pipe.setAllowOutletPhaseBackflow(true);
pipe.setCoupledPressureMomentumMaximumIterations(24); // default
pipe.setCoupledPressureMomentumRelativeVolumeTolerance(1.0e-7); // default
```

The previous budget of 12 stopped the public Tengesdal progress case near a `6e-7` relative
cell-volume residual, above the `1e-7` gate. The current 16-section Test 3 probe completes 50/50
calls of 0.1 s and a 24-section refinement completes 100/100 calls of 0.05 s. Neither rejects a
nonlinear substep, and phase and total discrete mass residuals remain below `1e-9`.

A coupled call that exhausts its adaptive retries throws with accepted/requested elapsed time,
residual/tolerance, iterations/cap, and limiter state. Do not catch that exception and advance the
flowsheet clock. Successful completion still requires the sticky diagnostics to be inspected after
the full window:

```java
if (pipe.isTransientOutletBackflowClamped()
    || pipe.isTransientCoupledPressureMomentumFailureDetected()
    || pipe.isTransientCoupledPressureMomentumCorrectionLimited()
    || pipe.getTransientCoupledPressureMomentumRejectedSubsteps() > 0) {
  throw new IllegalStateException("TwoFluidPipe transient is not qualified");
}
```

These flags reset on the next steady `run()`. A pressure-limiter event is not itself a rejected
substep because the volume residual can converge while the bounded correction is active, but it is
mandatory qualification evidence. Use
`isCoupledPressureMomentumPressureCorrectionLimited()` only for the latest correction; use the
`isTransient...` form for the complete window. The current Tengesdal progress run still activates that flag and
spans -18.55 to 6.88 kg/s liquid outlet versus the stored 0.375 to 4.03 kg/s comparison. It is
therefore numerical-progress evidence only, not sustained-severe-slugging or commercial-parity
evidence. Never tune a public closure to the commercial trace; validate the next boundary-coupling
increment against the public Tengesdal experiment, conservation, nearby points, and mesh/time-step
refinement.

The unsplit transactional callback exposes directional gas/oil/water face diagnostics: separate
forward/reverse mass transport, donor advective momentum, pressure traction, physical cell lengths,
and phase mass sources. The experimental directional-complementarity option augments the nonlinear
vector with nonnegative mass magnitude, advective momentum and a donor multiplier per internal
phase face and direction, conservatively replaces the free flux, and carries solved faces into prepared-step
verification. Physical AUSM transport and pressure correction retain separate donors. Exactly absent donors use
conflict-free exact donor-presence anchors, zero-flow rows and zero-momentum rows; do not add an
inventory floor. This is not yet a qualified phase-transition path: the six unchanged 0.1 s lanes
pass. The nonlinear path may now land exactly on a zero phase/face bound, project only outward
search components at an already active exact bound, and release each donor row independently.
Rejected line-search trials use independent active-set copies. These are conservative transition
mechanics, not a tolerance, inventory clip, or fitted donor smear. Exact disappearance, simultaneous
opposing streams and phase-free multi-cell cases pass. All no-pressure-interpolation five-second lanes
complete; pressure-interpolated baseline and augmented lanes still stop at 1.075--1.8427734375 s, so
the complete gate remains failed. Retain
all five-second, 180 s and 600 s gates.

For current unsplit preparation without transient pressure interpolation, passive wall and
interphase friction is advanced once by the conservative frozen-resistance source after transport
converges. Inspect `PreparedStep.getConservativeFrictionImpulsePerLength()` and the interval sum
alongside phase-mass and residual ledgers. All three unchanged midpoint five-second Tengesdal lanes
now complete, but the pressure-interpolated lanes still fail at 1.4000/1.8125/0.9750 s. Keep that
operator on its existing friction owner: combining the two currently regresses the exact
trace-phase/donor event. This is numerical source qualification, not severe-slugging, restart or
pigging evidence.

For the frozen-phase execution route, a negative outlet phase transfer must own
an explicit `setOutletBoundaryFluid(...)` donor. Conservation retains its sign;
the forward downstream stream contains only positive phase exports. With
backward Euler, pressure interpolation, transition blending and signed donor
transport, the historical-grid 16/24-cell five-second matrix and the 16-cell
180/600 s atomic-publication gates pass. Long intervals allocate a
duration-weighted share of the unchanged `1e-8` cumulative residual budget to
each nonlinear step without changing the configured solver tolerance. This is
numerical duration and transaction evidence, not the separate experimental
Tengesdal amplitude/period/cycle acceptance or restart/pigging qualification.

Make every cycle-count assertion feasible for its sampled window. A detector that reports `N`
completed intervals needs `N + 1` events, so the settled window must span at least `N` times the
largest admissible cycle period, plus phase and boundary margin. Keep shorter runs as numerical
characterization when they cannot contain the qualification cycle count; enforce the complete
cycle gate in the long-duration qualification run.

## Running Dynamic Simulation

```java
// Timestep loop
double dt = 1.0;  // seconds
int nSteps = 3600; // 1 hour

// Storage for time history
double[] time = new double[nSteps];
double[] pressure = new double[nSteps];
double[] level = new double[nSteps];

for (int i = 0; i < nSteps; i++) {
    time[i] = i * dt;

    // Introduce disturbance at t = 300 s
    if (i == 300) {
        feed.setFlowRate(15000.0, "kg/hr");  // Step change +50%
    }

    process.runTransient(dt);

    pressure[i] = PT100.getMeasuredValue();
    level[i] = LT100.getMeasuredValue();
}
```

For large flowsheets with independent branches, enable
`process.setParallelTransientEnabled(true)` and set the maximum worker count
with `process.setTransientThreadPoolSize(n)`. The per-process worker pool is
created lazily and reused across timesteps; changing the worker count or
disabling the option retires it. Execution follows cached process-graph levels,
so upstream groups complete before downstream equipment is submitted while
independent groups within a level remain parallel. A worker exception propagates to the caller with its runtime type and message,
cancels later queued groups, prevents downstream dependency levels from being
submitted, and skips controller, measurement/alarm/history, timestep-counter,
and calculation-identifier commit phases. The process clock, due-event effects,
and equipment state already mutated by a same-level sibling or earlier unit are
not rolled back; treat that timestep as incomplete. If the caller is interrupted
while waiting, NeqSim restores the interrupt status, cancels queued work without
interrupting equipment already updating state, does not submit downstream
levels, and likewise aborts the remaining timestep phases. Graph ordering does
not define transient recycle convergence or transactional rollback, so keep
parallel execution off for recycle loops and other implicit couplings until
their transient contract is explicitly supported.

## Python Dynamic Simulation

```python
from neqsim import jneqsim
import numpy as np
import matplotlib.pyplot as plt

# Build process (same pattern as Java)
# ... create fluid, equipment, controllers ...

process.run()  # Steady state

dt = 1.0
n_steps = 3600
times = np.zeros(n_steps)
pressures = np.zeros(n_steps)
levels = np.zeros(n_steps)

for i in range(n_steps):
    times[i] = i * dt
    if i == 300:
        feed.setFlowRate(15000.0, "kg/hr")

    process.runTransient(dt)
    pressures[i] = PT100.getMeasuredValue()
    levels[i] = LT100.getMeasuredValue()

fig, (ax1, ax2) = plt.subplots(2, 1, figsize=(10, 8))

ax1.plot(times / 60, pressures)
ax1.set_ylabel("Pressure (bara)")
ax1.set_xlabel("Time (min)")
ax1.grid(True)

ax2.plot(times / 60, levels)
ax2.set_ylabel("Level (m)")
ax2.set_xlabel("Time (min)")
ax2.grid(True)
plt.tight_layout()
```

## P&ID Valve-Action Dynamic Studies

Use this pattern when evaluating actions such as closing an outlet valve,
opening a bypass, tripping a shutdown valve, or opening a drain/vent:

1. Run and validate the steady-state base case.
2. Define an event schedule with action type, affected valve, start time, and ramp duration.
3. Map each P&ID valve to the correct NeqSim role: control valve, boundary switch, check-valve direction constraint, or blowdown/flare path.
4. Run `process.runTransient(dt)` for controller and inventory dynamics, or use `neqsim-depressurization-mdmt` for dedicated blowdown/MDMT cases.
5. Save time series for pressure, level, temperature, valve position, flow, and any flare or vent stream.

Minimum result keys: `max_pressure_bara`, `max_level_m`, `min_temperature_C`,
`peak_flare_flow_kg_s`, `time_to_alarm_s`, and `time_to_new_steady_state_s`.

## Depressurization / Blowdown

For long gas or gas-condensate export lines (hours to days, retrograde condensation, restart delivery
policy) use `CompositionalLinePackPipe.runTransient(dt, id)` with `DewPointGuardedOutletController`; see
`neqsim-flow-assurance` section 4 and [the docs](../../../docs/process/compositional-linepack-pipe.md).
An explicit steady run resets the outlet to the inlet rate. Set the demand afterwards, or before
the first automatically initialised transient step. Verify delivery as well as balance closure.

```java
// For vessel depressurization, use the safety/depressuring agent
// Key pattern: open a blowdown valve at t=0 and track P, T vs time

ThrottlingValve bdv = new ThrottlingValve("BDV", sep.getGasOutStream());
bdv.setOutletPressure(1.0, "bara");  // Vent to atmosphere
bdv.setCv(500.0);  // Valve Cv

// Controller: fully open at t=0
// Or use step change in valve opening
```

## Transfer Function Blocks

For more advanced control logic:

```java
import neqsim.process.controllerdevice.TransferFunctionBlock;

TransferFunctionBlock leadLag =
    new TransferFunctionBlock("feed-forward", TransferFunctionBlock.Type.LEAD_LAG);
leadLag.setGain(1.0);
leadLag.setLeadTime(30.0); // s
leadLag.setLagTime(120.0); // s
leadLag.setDeadTime(10.0); // s
leadLag.setTransmitter(flowTransmitter);
```

Other types are `FIRST_ORDER_LAG`, `SECOND_ORDER` and `DEAD_TIME`. The dead time holds for any time step,
also when the step changes during the run. A sharp input change is spread over up to two steps, so use
a step well below the dead time when tuning a loop.

## Common Pitfalls

Before relying on a mixed transient flowsheet, inspect its state-ownership inventory separately from runtime activation
and physics qualification:

```java
neqsim.process.dynamics.DynamicCapabilityReport report =
    neqsim.process.dynamics.DynamicCapabilityReport.from(process);
if (!report.isFullyAudited()) {
  throw new IllegalStateException(report.getReviewItems().toString());
}
report.assertStrictTransientReady();
```

All built-in process-element declarations of `runTransient(double, UUID)` are mapped, and CI rejects a new built-in
override unless it is classified or cites an explicit repository ADR. Custom/downstream overrides remain
`UNCLASSIFIED_DYNAMIC` until reviewed. `isFullyAudited()` is an inventory signal only: it does not certify numerical
stability, conservation, benchmark parity, controls performance, or safety suitability. In particular,
`PipeBeggsAndBrills` has distributed profile state but no conservative line-pack/storage term; do not use its capability
label to claim severe-slugging or liquid-rich transient validity. Use `TwoFluidPipe` only when the requested
configuration fits a numerically verified or experimentally qualified evidence-matrix row. Route failed or unsupported
severe-slugging, slug-statistics, and boundary-composition cases to a separately qualified model or controlled
experimental study.

For closed or near-static terrain initialization, the interior pressure operator is analytically well balanced for a
common mixture pressure: 90 flat/affine/curved, constant/smooth/alternating-density, 12--192-cell pure-gas/oil cases
and a separate 45-case pure-water extension remain below `1e-10 m/s2` with exactly zero local mass and energy rates.
Its signed energy correction is `Q * deltaP`
with the mass donor and its diagnostic is transaction-safe. This is numerical fixed-point evidence only. Do not use it
to qualify a two-density stationary pool, a moving interface, shutdown/restart, severe slugging, or pigging; those still
require their separate evidence-matrix gates.

For a gas/one-liquid circular section, the default-off
`setStratifiedHydrostaticPressureMomentsEnabled(true)` option adds the phase-density pressure moments to internal and
external momentum traction and the matching `Q * F / A` total-energy work with the mass donor. Exact phase endpoints,
closed-domain force telescoping, signed flow, rollback and default-off restoration are covered by
`StratifiedPressureMomentCouplingTest`. Simultaneous positive oil and water and diameter steps reject explicitly. This
completes an operator prerequisite only; do not route it as evidence of elapsed pool retention, shutdown/cooldown,
restart, severe slugging, hydraulic pigging or predictive evaporation.

For phase appearance, retain both face fractions in
`GeometryCalculator.calculateStratifiedPressureMomentsFromHoldups(gas, liquid, diameter)`.
The minority-area inversion uses relative accuracy and algebraic reflection; do not pass the legacy
general holdup-to-depth approximation into pressure work, where its absolute area cutoff distorts traces.
The enabled historical 12/24-cell ramp currently stops at 0.25 s on the unchanged face-volume
closure guard. Keep the executable coupling rejection record attached; instantaneous operator
identities do not qualify full elapsed transient operation.

For an explicitly reduced-order dry-gas pig calculation, inspect
`IdealGasPiggingModel`. It advances immutable conservative upstream/downstream
gas inventories with `PigMotion`, moving-volume work and the existing
`IdealGasReleaseModel` bypass. Preserve the user-declared maximum time,
donor-mass fraction and pig-travel fraction controls, and inspect total mass,
combined energy, contact impact and timestep-refinement evidence. This is two
well-mixed calorically perfect gas chambers, not distributed pipe dynamics.
Launcher/receiver contact uses `PigMotion.advanceToPosition`; that API finds the
first crossing on either side of a stop/reversal and retains the analytical work
ledger, but the caller still owns the physical response to other position events.
The Hendrix 62 m/52 mm dimensions do not qualify synthetic pressures, friction
or bypass parameters. Do not infer `TwoFluidPipe` moving boundaries, liquid
sweeping, receiver surge capacity, physical restart, severe slugging, pig
trains or experimental/field validation.

1. **Always run steady state first**: Call `process.run()` before `runTransient()`
2. **Timestep size**: `ProcessSystem.runTransient` sub-steps automatically below the smallest unit
   `getMaxStableTransientTimeStep()` (dynamic separators: 0.1 x gas mass / max boundary mass flow), so a
   long control-interval step such as 100 s is safe; the clock advances by the requested step and one
   history row is kept per call. Every `unit.getTime()` follows the process clock. A pipe report from
   `getLastMassBalanceReport()` covers only the last sub-step; use `pipe.getProcessStepMassBalanceReport()` for the
   whole call. Check `getLastTransientSubstepCount()` for cost. Turning it off with
   `setAutomaticTransientSubstepping(false)` restores one explicit step per call: then keep `dt` below the
   separator's stable step yourself (measured on the discussion-1574 separator, 2026-11-14: 100 s steps
   overshot to 25-28 bara from a 9 bara feed and failed; 10 s oscillated; sub-stepped 100 s matched a 1 s
   reference within 0.01 bara after 2000 s at 2.7x its speed). A `rejected transient VU state` error means the step was too long, or, when it says the
   vessel is liquid-full, that level control cannot make the liquid outflow exceed the inflow.
3. **Liquid-outlet level-controller direction**: use `setReverseActing(false)` so level up drives the outlet valve further open. Reverse acting on this configuration drives the loop the wrong way.
4. **Controller windup**: Large setpoint changes can cause integral windup
5. **Separator dimensions**: Must set `setInternalDiameter()` and `setSeparatorLength()` for meaningful level dynamics. For dynamic simulation, set directly on the separator; for design purposes, configure via `SeparatorMechanicalDesign` (see neqsim-api-patterns skill). With oil and free water, a two-phase `Separator` starts with both liquids sharing the set level and sends both through its one liquid outlet; use `ThreePhaseSeparator` for an interface level. The level is based on equation-of-state volumes, see [which volume the level is based on](../../../docs/process/equipment/separators.md#which-volume-the-level-is-based-on).
6. **Measurement range**: Set min/max on transmitters to match process range
7. **Enable dynamic (inventory) mode for level loops**: after `process.run()` (steady), call `setCalculateSteadyState(false)` on the separator AND every valve, then `separator.setLiquidLevel(startFraction)`, before `runTransient`. If steady-state mode is left on, the separator liquid level stays pinned at its default (0.5) and the level controller never acts. The valve `Cv` is auto-derived from the steady solve. A **liquid-outlet** level valve is `setReverseActing(false)` (level up -> valve opens); put a pressure controller on the gas-outlet valve so the vessel pressure is held and the level loop is isolated.
8. **Physical-step UUIDs**: never reuse one non-null UUID across multiple outer timesteps. Reuse is reserved for refinement/evaluation of one physical step.
9. **Restarting episodes**: `process.storeInitialState()` after `run()`, then `process.reset()` per episode (RL /
   Gymnasium loops). With complete transient checkpoint coverage (`isInPlaceResetAvailable()`), reset restores
   into the existing objects, so held references to separators, valves and controllers stay valid; otherwise it
   swaps in copies and they must be re-fetched with `getUnit(name)`. `setHistoryCapacity(n)` bounds the history.

## Pluggable Integrator Strategies

`ProcessSystem` accepts a pluggable `IntegratorStrategy`, but this hook does not
by itself make the complete flowsheet a stiff vector ODE/DAE system. Implementations
live in `neqsim.process.dynamics`:

| Strategy | Class | Notes |
|----------|-------|-------|
| Explicit Euler | `ExplicitEulerIntegrator` | Default; fast, conditionally stable |
| BDF-1 (Implicit Euler) | `BDFIntegrator` | Experimental local strategy. Newton + FD Jacobian; can fall back to explicit Euler when Newton diverges. Inspect `lastStepFellBack()` and do not treat fallback runs as qualified stiff/DAE evidence. |

```java
import neqsim.process.dynamics.BDFIntegrator;
import neqsim.process.dynamics.ExplicitEulerIntegrator;
import neqsim.process.dynamics.IntegratorStrategy;

BDFIntegrator bdf = new BDFIntegrator();
process.setIntegratorStrategy(bdf);
// process.setIntegratorStrategy(new ExplicitEulerIntegrator()); // explicit default
// process.setIntegratorStrategy(null);  // reset to default ExplicitEulerIntegrator
IntegratorStrategy current = process.getIntegratorStrategy();
```

For multi-area plants the strategy is propagated to every child area:
`plant.setIntegratorStrategy(new BDFIntegrator())`.

A professional stiff-solver acceptance path must fail loudly or expose explicit
fallback diagnostics; silent fallback is not an acceptable qualification result.

## Event Scheduling (ESD, IOA, setpoint changes)

Time-stamped events (ESD trips, valve closures, setpoint ramps) are managed by
`EventScheduler` in `neqsim.process.dynamics`. `ProcessSystem.runTransient(dt, id)`
advances the process clock, then fires events with `time <= currentTime` before
equipment runs.

```java
import neqsim.process.dynamics.EventScheduler;

EventScheduler events = new EventScheduler();
events.scheduleEvent(120.0, "ESD trip", new Runnable() {
  public void run() { esdValve.setPercentOpen(0.0); }
});
events.scheduleEvent(300.0, "Setpoint ramp", new Runnable() {
  public void run() { pressureController.setControllerSetPoint(45.0); }
});
process.setEventScheduler(events);

for (int i = 0; i < nSteps; i++) {
  process.runTransient(dt);   // fresh physical-step ID; due events fire automatically
}

int fired = events.getFiredEvents().size();
int pending = events.getPendingEvents().size();
```

For event-aware/adaptive work, inspect event state without mutating it and
checkpoint scheduler bookkeeping explicitly:

```java
EventScheduler.Snapshot eventState = events.snapshot();
double nextEventTime = events.getNextEventTime();
java.util.List<EventScheduler.ScheduledEvent> due = events.getDueEvents(process.getTime());

// If a trial is rejected, restore pending/fired membership.
events.restore(eventState);
```

`restore(...)` restores only scheduler pending/fired membership. It cannot undo
an already executed `Runnable` side effect. A rejected trial must defer external
actions until acceptance or restore every object those actions mutate as part of
the same transaction. This is required before safety/OTS event replay can be
called transactional.

For multi-area plants install the scheduler once on the `ProcessModel`; it is
propagated to every child area, and `plant.runTransient(dt, id)` advances all
areas:

```java
plant.setEventScheduler(events);
plant.runTransient(dt, java.util.UUID.randomUUID());
```

**Note**: `EventScheduler` is declared `transient` on `ProcessSystem` because
event `Runnable` payloads (lambdas, anonymous classes) are usually not
serializable. Re-install the scheduler after deserialising a saved process.
`EventScheduler.Snapshot` itself can be serialized when its event actions are
serializable, which is useful for explicit checkpoint/restart coordination.

## New Measurement Devices (v3.11)

Three new measurement devices in `neqsim.process.measurementdevice` complement
the existing PT/TT/LT/FT family:

| Class | Reads | Unit |
|-------|-------|------|
| `DifferentialPressureTransmitter(name, high, low)` | `pHigh - pLow` across two streams | bar |
| `CompositionAnalyzer(name, stream, component, phase)` | Mole fraction; phase `OVERALL` / `GAS` / `LIQUID` | mole/mole |
| `FlowRatioMeter(name, num, den, basis)` | Flow ratio; basis `MASS` / `MOLE` / `VOLUME` | dimensionless |

```java
import neqsim.process.measurementdevice.DifferentialPressureTransmitter;
import neqsim.process.measurementdevice.CompositionAnalyzer;
import neqsim.process.measurementdevice.FlowRatioMeter;

DifferentialPressureTransmitter dpdt = new DifferentialPressureTransmitter("dPT-1", upstream, downstream);
CompositionAnalyzer ax = new CompositionAnalyzer("AX-1", sweetGas, "methane",
    CompositionAnalyzer.AnalyzerPhase.GAS);
FlowRatioMeter rxn = new FlowRatioMeter("FR-1", recycleStream, feedStream,
    FlowRatioMeter.FlowBasis.MASS);
```

For physical-step ratio control, enable sampling on the meter, bind it to a
`ControllerDeviceBaseClass`, create `RatioControllerStructure(name, controller, meter)`,
and register all three with `ProcessSystem`. The structure multiplies the held
dimensionless sample by its configured ratio, sets the PID setpoint, and advances
the PID with the same process UUID. Managed dependencies are included in transaction
preflight once by identity. The concrete ratio structure supports exact rollback/replay
and serialized continuation.

For physical-step cascade control, create
`CascadeControllerStructure(name, outerController, innerController)` and register it with
`ProcessSystem`. The outer response becomes the inner setpoint, and both controllers execute
once with the same UUID before the standalone-controller scan. The structure exposes both
controllers and their transmitters for identity-coalesced transaction preflight and supports
exact rollback/replay and serialized continuation. Require distinct non-null controllers,
finite responses, a positive finite timestep, and a new UUID for each accepted scan. This
contract qualifies orchestration and state recovery, not tuning or safety integrity.

For physical-step override control, create
`OverrideControllerStructure(name, primaryController, overrideController, selectionType)` and
register it with `ProcessSystem`. Both controllers execute once with the same UUID before strict
HIGH-select or LOW-select logic publishes their common normalized output. Equal demands retain the
primary. The structure exposes both controllers and their non-null transmitters for
identity-coalesced transaction preflight and supports exact rollback/replay and serialized
continuation. Require distinct non-null controllers, a non-null selection type, finite outputs, a
positive finite timestep, and a new UUID for each accepted scan. This contract qualifies selector
orchestration and state recovery, not tuning, actuator physics, fail action, or safety integrity.
For physical-step feed-forward control, create
`FeedForwardControllerStructure(name, controller, disturbanceMeasurement)` and register the
controller and measurements with `ProcessSystem`. The structure advances the controller once on
the shared UUID and adds `gain * heldDisturbance` to its response. Declare the gain unit explicitly
as controller-output unit per disturbance-measurement unit. No unit conversion or clamping is
performed. Finite-value checks, identity-coalesced dependencies, rollback/replay, and serialized
continuation are covered.

For physical-step split-range control, create
`SplitRangeControllerStructure(name, controller, numberOfElements)` for equal ranges or pass
explicit lower and upper arrays. Every range must satisfy finite `0 <= low < high <= 100`.
Overlaps and gaps are preserved as declared. The UUID-aware path advances the controller once,
maps its normalized output deterministically, and supports exact rollback/replay and serialized
continuation. This qualifies signal mapping, not actuator lag, stiction, valve fail action, or flow.

The minimum-speed/recycle structure remains legacy/non-transactional pending compressor-owned
qualification. Feed-forward and split-range results do not establish tuning quality, alarm or trip
margins, SIL, voting, independence, or safety integrity.


### Use one physical pressure-, temperature-, flow- or interface-level sample per control scan

For qualified controller or alarm studies, explicitly enable physical-step sampling on the concrete
`PressureTransmitter`, `TemperatureTransmitter`, `VolumeFlowTransmitter`, `OilLevelTransmitter` or
`WaterLevelTransmitter` and register it in the `ProcessSystem`. The
process samples once after events and field inputs and before equipment/controllers; controller, history and alarm
consumers share that held value. For a flow loop, use for example `FT100.setUnit("kg/hr")` followed by
`FT100.setTransientSamplingEnabled(true)`. Declare the physical scan interval, configured phase/unit, filter time
constant, integer sample delay, noise basis and any sensor-fault rate. Flow conversions to `kg/hr`, `m^3/hr`,
`Nm^3/day` and `Sm^3/day` are frozen at the sample instant. Direct pressure/temperature reads retain the legacy
read-driven modifier path; direct flow and interface-level reads remain raw. For a three-phase vessel, use one shared
`ThreePhaseSeparator`: `WaterLevelTransmitter` reports the water/oil interface and `OilLevelTransmitter` reports the
total-liquid (oil/gas interface) height, both in metres or as a `fraction` of the maximum liquid height. This is separator-inventory sample/hold and transaction
qualification, not a bridle, displacer, nozzle-elevation or vendor response model. Treat a stuck or biased instrument as
a study failure mode, not an independent safeguard. Vendor dynamics, alarm/trip integrity, SIL, voting and independence
remain external evidence.

## Safety Shutdown forward acoustic pump boundary

Use `AcousticPumpBoundary` with upstream `WaterHammerPipe.BoundaryType.PUMP`
for a declared single-liquid forward curve and actual positive-speed table.
Its constructor fits copied reference data through existing `PumpChart`, checks
monotonicity/domain/units and preserves Java restart state. Configure before
`run()`; changing the boundary requires explicit reinitialization. Actual-speed
and valve-travel knots use the same pipe clock. Use an explicit empty
`eventSchedule` for pump-only `WaterHammerStudy` JSON. Study output includes
aligned speed/inlet-flow/inlet-pressure/hydraulic-work histories. Unsupported
curve transitions return an error with last accepted state and internal outlet
history, never a successful truncated trip.

Follow the [physical inputs, equations, public example and limits](../../../docs/wiki/water_hammer_implementation.md#safety-shutdown-forward-pump-coastdown).
Do not extrapolate clamped curves, turn stopped pumps into closed valves or
claim a prescribed-speed adapter supplies shaft inertia, four-quadrant operation,
check-valve disc/contact slam, NPSH/cavity physics, global rollback or integrated
Safety Shutdown qualification. Existing canonical coordinator and ESD APIs own
those integrations; do not create another scheduler or pressure-flow architecture.

## Safety Shutdown ideal acoustic lift/contact handoff

The experimental `AcousticLiftCheckValve` couples declared translating mechanics
and signed jet/swept flow inside existing WaterHammerPipe substeps. Numerical
inelastic contact and local Java restart do not qualify continuous impact/grazing
timing, a full pump trip or global coordinator rollback. Keep the existing
physical-step/event identities and ESD chain; no parallel scheduler or solver.
Read the [acoustic model, accepted histories and public evidence](../../../docs/wiki/water_hammer_implementation.md#safety-shutdown-ideal-translating-check-valve)
and hand specialist hydraulic cases to `neqsim-water-hammer`. Asset/vendor,
phase-change, structural and integrated Safety Shutdown remain NOT_EVALUATED.


### Cross-sectional gravitational energy budget

Use the existing `GeometryCalculator.StratifiedPressureMoments` derived centre-referenced phase
first moments [m3] and `getGravityPotentialEnergyPerLength(gasDensity, liquidDensity, normalGravity)`
[J/m] for an explicit static normal-gravity budget. No solver state or serialized field is added.
See [the executed analytical/high-precision energy record](../../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/hydrostatic-pressure-moments/gravity-energy/README.md).
This does not resolve the documented dry/wet pressure impulse or qualify dynamic pools, inlet refill
or hydrocarbon evaporation; those still require conservative phase-front transport/work and heat/mass transfer.


### Optional Rusanov phase-flux contract

The default remains AUSM+. `AUSMPlusFluxCalculator.calcRusanovFlux` is an explicit local query,
and `TwoFluidPipe.setRusanovInternalFluxEnabled(true)` selects the qualified two-donor operator on
independent gas/oil/water internal faces after `setEnableWaterOilSlip(true)`.
Its dissipated energy is `alpha * (rho * H - p)` with total specific enthalpy;
exact absence ignores unused properties and positive traces retain the same formula.
SRK gas/oil controls distinguish EOS-volume internal energy from physical-density mechanical
energy using explicit pressure-volume work; do not mix these API conventions in a reference.
See the [executed conservative-flux evidence](../../../neqsim-process/src/test/resources/neqsim/process/equipment/pipeline/rusanov-total-energy/README.md).
Forward and reverse donor streams remain separate through Runge-Kutta staging, pressure work and
transactional component transport; their difference must reproduce the hydrodynamic net. The
combined-liquid split, pressure interpolation, reconstructed slug faces and one-direction unsplit
complementarity route reject this option. Apply a wave-speed Courant bound and inspect component,
phase, total-energy and rollback reports.
Do not use it as proof of dry/wet fronts, terrain pools, refill or physical evaporation.

## Identified Dynamics from Plant Data (TimeSeriesAnalysis)

Dynamic parameters should come from data where data exists. `neqsim-dynamic-model-identification` (community skill; equinor/TimeSeriesAnalysis through pythonnet) identifies time constants, delays and PID tuning from historian windows. NeqSim `steady_gains` checks the identified gains, and `simulate_unit` replays the identified reduced model.

Use reduced models for stable regimes with identifiable dominant dynamics. Use the native NeqSim dynamic equipment in this skill for inventory, phase redistribution, network hydraulics and slugging. Calling a steady process repeatedly does not make a transient model. Worked example: [NeqSim x TimeSeriesAnalysis notebook](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/advanced_analytics/neqsim_timeseriesanalysis_large_process.ipynb).
