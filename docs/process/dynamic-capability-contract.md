---
title: Dynamic capability contract
description: Machine-readable classification and audit of algebraic, lumped, distributed, boundary, and control-system transient behaviour in ProcessSystem and ProcessModel.
---

NeqSim distinguishes **participation in a transient flowsheet** from **having audited dynamic state**. This is important
because an algebraic unit operation can be re-evaluated at every physical timestep without containing inventory, inertia,
or another state that is integrated through time.

The capability contract is a Phase-0 foundation for professional dynamic simulation on both `ProcessSystem` and
multi-area `ProcessModel`. It is diagnostic metadata, not a claim of commercial-simulator parity, quantitative model
validation, standards conformance, or accountable safety approval.

## Capability categories

| Capability | Meaning |
|---|---|
| `ALGEBRAIC` | No audited stored physical state. The element may still be solved as an algebraic relation at each timestep. |
| `DYNAMIC_LUMPED` | Audited lumped state such as vessel inventory, thermal storage, actuator position, rotating inertia, or rate-limited converter output. |
| `DYNAMIC_DISTRIBUTED` | Spatially distributed transient state, for example finite-volume or method-of-characteristics pipeline state. |
| `BOUNDARY_DYNAMIC` | Time-varying boundary/source state such as reservoir depletion or another imposed dynamic boundary. |
| `CONTROL_DYNAMIC` | Controller, transmitter, signal, logic, or sampled control-system transient state. |
| `UNCLASSIFIED_DYNAMIC` | A custom `runTransient` implementation exists, but its state/equations have not yet been audited. |
| `UNSUPPORTED_DYNAMIC` | The element explicitly declares that a transient interpretation is unsupported. |

`UNCLASSIFIED_DYNAMIC` is deliberately conservative. The presence of a `runTransient()` override is not sufficient
evidence that an implementation is a physically complete dynamic model.

## Inspect a ProcessSystem

```java
import neqsim.process.dynamics.DynamicCapabilityReport;

DynamicCapabilityReport report = DynamicCapabilityReport.from(process);

report.getCapabilityCounts();
report.getActivationCounts();
report.getExecutionIssues();
report.getBlockingIssues();
report.getReviewItems();
report.isFullyAudited();
report.getUnverifiedActivationElements();
report.getInactiveAuditedDynamicElements();
String json = report.toJson();
```

A normal algebraic element is **not** a blocking issue. It becomes a blocking configuration only when the caller sets
`calculateSteadyState = false` even though the element has no audited difference-equation implementation. This catches a
common failure mode where a flowsheet appears to be configured for dynamics but the selected unit cannot execute the
requested dynamic path.

`getInactiveAuditedDynamicElements()` has the opposite purpose: it identifies equipment that has audited dynamic state
but is currently left in its steady-state/algebraic mode. This is not automatically wrong. Mixed algebraic/dynamic
flowsheets are normal, but the list makes the modelling choice explicit for engineering review.

## Runtime activation is separate from state ownership

`DynamicCapability` answers **what kind of state an implementation can own**. `DynamicActivationStatus` answers a
different question: **is that stateful path actually active for this runtime configuration?** Keeping these dimensions
separate prevents a `DYNAMIC_LUMPED` or `DYNAMIC_DISTRIBUTED` label from being mistaken for proof that the current case is
executing the state equations.

| Activation status | Meaning |
|---|---|
| `NOT_APPLICABLE` | The audited element is algebraic and has no independent stateful path to activate. |
| `ACTIVE` | A type-specific audit verifies that the current configuration selects the stateful path. |
| `INACTIVE` | A type-specific audit verifies that the current configuration selects a non-stateful path. |
| `INCOMPLETE_CONFIGURATION` | Dynamic execution is requested or inherent, but a required physical/runtime prerequisite is missing. |
| `UNVERIFIED` | The element owns audited state, but its runtime activation rules have not yet been audited explicitly. |

Activation is intentionally type-specific rather than inferred from `calculateSteadyState` alone. Current audited
examples illustrate why:

- `GasTurbineUnit` is inactive in steady mode. In dynamic mode, `isShaftConfigured()` checks for a configured
  governor and shaft, specification, fuel connection and synchronized compressor loads with positive finite
  rotor inertias and no conflicting steady overrides. Activation does not validate the running map or fuel quality.
- `ElectricMotor` with connected compressors is inactive in steady mode. In dynamic mode, `isShaftConfigured()` checks for
  a performance model, a configured shaft and compressors with inertia and speeds that match the gear ratios. A motor
  that is used only through energy ports remains `UNVERIFIED`.
- `HeatExchanger` enters its wall-energy transient path only when `dynamicModelEnabled` is true and both wall mass and
  heat-transfer area are positive. Requesting dynamic mode while those prerequisites are missing is reported as
  `INCOMPLETE_CONFIGURATION` and blocks strict preflight.
- `BatteryStorage.runTransient(...)` always evaluates stored-energy and ramped-power state. A positive storage capacity
  is therefore an activation prerequisite, while the inherited `calculateSteadyState` flag does not decide whether the
  battery state is integrated.
- `Expander` uses `calculateSteadyState` directly: true selects algebraic expansion thermodynamics for the timestep;
  false activates nozzle-position, recovered-power and shaft-speed/inertia state integration.

Other state-owning families remain `UNVERIFIED` until their actual runtime branch conditions and physical prerequisites
are audited. `UNVERIFIED` is visible through `getUnverifiedActivationElements()` but is not yet a strict-preflight failure;
this lets the Phase-0 inventory improve incrementally without silently promoting generic flags to engineering evidence.
Activation status is also not quantitative maturity: an `ACTIVE` implementation can still lack conservation,
timestep/mesh, benchmark, safety or OTS qualification.

## Strict transient preflight

The report also provides an explicit, opt-in preflight for workflows that must not continue with known unsupported,
incompletely configured, unaudited, or execution-contract-incomplete transient configurations:

```java
DynamicCapabilityReport report = DynamicCapabilityReport.from(process);

if (!report.isStrictPreflightReady()) {
  for (String issue : report.getStrictPreflightIssues()) {
    logger.warn("Dynamic preflight: {}", issue);
  }
}

report.assertStrictTransientReady();
```

Strict preflight combines known unsupported runtime configurations, type-specific `INCOMPLETE_CONFIGURATION` activation
findings, `UNCLASSIFIED_DYNAMIC` review items, and known process-level execution modes whose numerical/error semantics are
not yet safe for strict professional qualification. `getExecutionIssues()` exposes those process-level findings
separately so they are not confused with equipment state ownership or activation.

The legacy two-argument `ProcessSystem.runTransientAdaptive(dt, id)` remains explicitly blocked by the
Phase-0 strict execution contract: it mutates one full timestep and derives a following timestep recommendation without
full-step/two-half-step error estimation, rejected-step restore or retry. The separate three-argument overload described
below supplies an opt-in numerical acceptance path. Its presence does not change the legacy method or automatically
qualify a process model.

## Identity-preserving transient step transactions

`ProcessSystem` and `ProcessModel` expose an opt-in transaction boundary for equipment families that implement the
typed `TransientStateParticipant<S extends Serializable>` contract. The participant captures its complete mutable
one-step state and restores that state to the same object instance. A stable, area-local state identity provides
diagnostic and replay provenance while rollback remains keyed by Java object identity.

```java
TransientTransactionCoverage coverage = process.getTransientTransactionCoverage();
coverage.assertComplete(); // fails before any trial mutation

process.runTransientTransactional(dt, physicalStepId);
```

`runTransientTransactional(...)` captures all participants, the process clock, timestep counter, calculation
identifier, measurement history, alarm-history bookkeeping, and the attached event scheduler's pending/fired
bookkeeping. It commits only after the full event/equipment/controller/measurement/alarm step succeeds. Runtime failures
close the transaction and restore captured state in reverse participant order. `ProcessModel` coordinates the same
boundary across areas in insertion order and rolls back areas in reverse order, so a later-area failure does not leave an
earlier area advanced. Its commit uses a non-mutating prepare phase across every child transaction before accepting any
child, preventing a later area's identity/structure failure from leaving an earlier area partially committed.

Coverage is quantitative: `getProcessElementCount()`, `getParticipantCount()`, and `getBlockingIssues()` distinguish
complete participation from API presence. Equipment-attached controllers are included even when they are not registered
as standalone process controllers. Duplicate registration of the same object is counted once; duplicate or changing
state identities are rejected. Systems containing a mutable process element without the participant contract, or a
configured recycle whose equipment or shared `RecycleController` state cannot be restored in place, fail before opening a trial.

Concrete `TransferFunctionBlock` and `LogicBlock` instances are covered participants. Transfer-function snapshots
include both lag states, the complete dead-time history with its sample times, output, physical-step identifier, tuning,
biases, activity, unit, name, and the original transmitter binding. Logic snapshots include evaluated output,
physical-step identifier, comparison tolerance, activity, unit, name, and an identity-preserving copy of the input-list
membership. Both blocks reject duplicate advancement for the same non-null physical-step identifier and allow exact
continuation after rollback or Java serialization. Subclasses fail closed until they extend the snapshot for any
additional mutable state.

Registered process-level control structures execute after equipment and before standalone controllers. The process
passes the same physical-step UUID to the structure and then suppresses a standalone controller scan when that
controller reports the UUID as already accepted. Structure registration is opt-in; legacy direct structure calls and
unregistered process behavior are unchanged. Managed dependencies exposed by the structure are included in transaction
preflight once by Java object identity.

The concrete `RatioControllerStructure` is a covered participant. Its snapshot includes stable transaction identity,
name/tag, controller and reference-measurement bindings, ratio, output, activity, and accepted UUID. It consumes the
current held `TransientMeasurementDevice` sample when present, rejects non-finite ratio/input/setpoint/output values,
and advances its controller with the same UUID.

The concrete `CascadeControllerStructure` is also covered. It executes the outer controller, transfers the finite outer
response to the inner setpoint, and executes the inner controller with the same UUID. Its managed dependencies include
both controllers and their non-null transmitters, coalesced once by Java identity. The snapshot preserves stable
transaction identity, name/tag, exact controller bindings, output, activity, and accepted UUID; controller and sampled
measurement snapshots are supplied by those managed dependencies. Null or aliased controller bindings, invalid time
steps, and non-finite responses fail before structure completion. The analytical regression uses a held measurement of
4.0, outer manual response 6.0, inner output initialized to 0.0, and inner PI parameters $K_p=2$,
$T_i=10\ \mathrm{s}$ at 0.5 s: the first accepted scan has output -0.2 and dimensionless IAE 1.0, while the next has
output -0.4 and IAE 2.0. Duplicate-UUID execution is idempotent, and rejected-step replay is bit-identical.

The concrete `OverrideControllerStructure` is covered on the same transaction boundary. It executes distinct non-null
primary and override controllers once on the shared UUID, then applies strict HIGH-select or LOW-select comparison to
their common normalized output basis. Its managed dependencies include both controllers and non-null transmitters,
coalesced once by Java identity. The snapshot preserves stable transaction identity, name/tag, exact controller bindings,
selection type, output, override-active flag, active state, and accepted UUID; controller and sampled-measurement state
comes from those dependencies. The selector regression requires 40%/70% HIGH-select to return 70%, 70%/40% LOW-select
to return 40%, and 50%/50% to return 50% with the primary retained. Duplicate UUIDs do not advance events, output, or
controller state. Rollback replay is bit-identical and serialization preserves next-step continuation. Null or aliased
bindings, a null selection type, invalid time steps, and non-finite responses fail before structure completion.

The concrete `FeedForwardControllerStructure` is covered for a declared signal transform
`u = u_fb + K_ff d`. It advances the feedback controller once on the shared UUID and consumes a held disturbance sample
when available. The gain unit is controller-output unit per declared disturbance-measurement unit; no conversion or
clamping is inferred. The analytical regression requires 40% feedback plus gain 2%/unit times disturbance 5 to return
exactly 50%. Managed dependencies preserve the controller, its transmitter, and the separate disturbance measurement
once by identity. Snapshot, rollback, replay, and serialization preserve exact bindings, gain, output, activity, and
accepted UUID. Non-finite gain, input, controller response, or combined output fails before completion.

The concrete `SplitRangeControllerStructure` is covered for normalized 0-100% controller output. Each element has
finite bounds `0 <= low < high <= 100`; its demand is zero below the lower bound, 100 above the upper bound, and linear
between them. Overlaps and gaps remain caller-declared. Equal [0,50]/[50,100] ranges map 75% to 100%/50%, while a
[0,40]/[60,100] gap maps 50% to 100%/0%. The structure advances its controller once per UUID, exposes the controller and
transmitter for transaction coverage, and snapshots exact bindings, copied ranges, raw and element outputs, activity,
and accepted UUID. Invalid ranges, timing, or non-finite controller responses fail before completion.

Subclasses and the minimum-speed/recycle control structure remain fail-closed until they provide complete snapshots and
dependency declarations. Passing these gates proves scan, transform, rollback, replay, and restart mechanics only; it
does not qualify loop tuning, actuator physics, final-element flow, or safety integrity.

This is an additive compatibility boundary. Legacy `runTransient(...)`, `reset()`, and the two-argument
`runTransientAdaptive(dt, id)` retain their current behavior. Built-in equipment must adopt the participant contract
family by family with inventory, controller, conservation, timestep, and replay evidence before transactional execution
becomes available for those flowsheets. An open transaction is an in-memory trial and is deliberately not serialized as
a restart checkpoint.

A standalone `Mixer` or `StaticMixer` with concrete local streams can participate in a rejected step.
The checkpoint keeps the same inlet and outlet objects and restores fluid state, clock, calculation ID, live outlet
specifications and pressure diagnostics. Inlet state matters because the mixer may initialize feeds or propagate
temperature and pressure changes to them. Reuse of a cached flash is invalidated on rollback. Unsupported subclasses,
delegating streams, attached controllers and capacity constraints block standalone coverage. Keep the process graph
and mechanical design fixed during trials. A separator's internal mixer continues to checkpoint only its own state,
leaving upstream feeds to their owners. The two-area regression in `MixerTransientTransactionTest` checks this
algebraic mixing boundary. It does not qualify rollback for a complete compressor or pump train.

A concrete `AdiabaticPipe` checkpoints both stream states because an imposed outlet pressure solves for flow
and updates the inlet. Rollback also restores the last hydraulic results, clock, calculation ID, geometry used
by the pressure calculation, thermal mode and any pending outlet specifications. Re-evaluating the same non-null
step ID refreshes the outlet while advancing time only once. Use a new ID for each physical step. Calls with
a null ID each advance time.

In fixed-pressure mode the flow solver checks the incoming rate first. Otherwise a second solve can change
flow solely because the previous solution changed the bisection interval. The solver targets a pressure
error of 1e-9 times the absolute pressure difference or a relative flow bracket below 1e-9, with at most
50 bisections. Before bisection, it tries up to six hydraulic evaluations using a secant update in squared
flow. Each rate must still satisfy the same pressure check for early acceptance. An unchanged solved boundary can reuse the rate after a single hydraulic evaluation.
A changed boundary can require additional trial flashes. The default forward calculation is unaffected.

Keep the connections and mechanical design fixed. Use distinct local `Stream` fluids. Subclasses, fittings,
thermowells, initialized capacity constraints, attached controllers and detached results block coverage.
`AdiabaticPipeTransientTransactionTest` rejects a trial in two independent areas, retries with adaptive
step doubling and checks serialization and replay. This algebraic pipe stores no line inventory. The
test covers neither a connected pressure network nor adaptive rollback of the downstream line-pack model.

A concrete `Cooler` with an internal calculated `heatDuty` port and two independent local streams supports
rollback in steady dispatch and in the utility-valve temperature model. The inherited pressure-feedback path
can change the inlet, so both streams participate. Rejection restores the live heater settings and caches,
heat duty, utility availability, valve position, thermal state, clock and start-of-step values. A repeated
non-null step ID refreshes the steady flash without repeating pressure feedback or counting time twice.
Use a fresh ID for each physical step. Keep the connections, mechanical design and port configuration fixed.
External heat specifications, attached controllers, custom utility specifications, runtime capacity constraints
and subclasses require additional state coverage.

`CoolerTransientTransactionTest` couples a cooler to a 5 km adiabatic export pipe through the same stream
object. At 6 kg/s of methane and 70 bara, cooling reduces the feed from 80 to 35 °C with utility at 20 °C.
The test trips cooling from 4 to 10 s and raises inlet pressure by 2 bar from 6 to 12 s. It compares one
process area with two ordered areas at 1, 0.5 and 0.25 s, and separately forces an adaptive retry at loss of
cooling. A scheduled 10 percentage point valve reduction must appear exactly once in the accepted state.
During the outage the outlet temperature approaches 80 °C with a 10 s time constant. The analytical rise
after six seconds is 45 × (1 − exp(−6/10)) K. The duty measures the process enthalpy change. This model
has no separate utility inventory or wall energy ledger.

A concrete `Compressor` in algebraic dispatch (`setCalculateSteadyState(true)`) can participate in
pressure-specified, isentropic-efficiency trials with an internal calculated shaft port. The gas path has
no storage in this mode. The vessel owns the inventory. Keep both material connections, design, capacity
rules and model configuration fixed. Pressure and efficiency commands, previous flash inputs, work, head,
both fluids, clock and calculation identity roll back together. A pending pressure command can differ
from the accepted discharge pressure. Use a new UUID for each physical step. This contract excludes map
and speed solves, anti-surge control, attached controllers and drivers, external power, polytropic or
temperature specifications, machine history, thermal and loss models and subclasses.

`LargePlantTransientBalanceTest.eightTrainAdaptiveRetry` checks the base train before the distributed
line-pack extension. Each train uses its own process area. After 1 s at 10 kg/s the feed rises to
10.5 kg/s and an event increments requested discharge pressure by 2 bar from 70 bara. The controller
continues sampling export pressure while discharge pressure is held during the trial. A 2 s proposal
is compared with two half steps using a separate signal for each of the twelve participants. After
rejection, the accepted state must match a fresh train run through two steps of half the accepted duration.
The reference audits material, component and first-law residuals on each half step. The test covers
synchronized independent areas and one accepted interval. It does not establish adaptive accuracy over
an entire operating cycle, distributed pipe rollback or speedup from parallel execution.

**Distributed delivery during an adaptive retry**

Initialize a concrete `CompositionalLinePackPipe` with `run()` or `initializeUniform` before starting
a transaction. Use independent concrete inlet and outlet streams. Keep the process graph, components
and design fixed. Subclasses, fittings, attached flow systems, thermowells and external constraint
state need separate coverage. A delivery event can call `line.setOutletMassFlowRate(0.0)` with
`line.getTransientStateIdentity()` as its transactional owner. A separate controller or scheduler
must account for its own state.

Use `getBalanceSnapshot()` for accounting. To repeat a rejected trial the transaction also restores
section compositions and energies (including wall storage), face momentum, phase and property caches,
the working fluid, internal time and substep history, delivered fluid and integrated boundary transfers.
Reinitializing from a pressure profile loses that history. Each checkpoint stores data proportional to
the section count times the component count. A direct line step does not copy this state.
When the line completes transaction coverage, `ProcessSystem.runTransient` can now checkpoint the
whole process before a finite, automatically limited substep. This also applies when the substep
is accepted on the first try. Disabling the automatic initial-state snapshot does not disable
substep rollback.

`LargePlantTransientBalanceTest.eightTrainLinePackRetry` adds a 10 km, 0.3 m bore, four-section
line with a 0.5 s internal step limit per area. The pressure pulse coincides with a delivery stop.
The additional error signal is delivery pressure with a 0.001 bar absolute tolerance. Compare the
accepted profiles, components, heat and energy against two independently audited half steps, then
restore nominal delivery for 0.5 s and compare again. This checks one retry and restart in independent
areas. Coupled pressure networks, long adaptive trajectories and parallel speed remain outside this test.

A concrete `Pump` can roll back a pressure-controlled liquid transfer with independent inlet and outlet
streams and a local calculated `shaftPower` port. Keep design data, performance curves and connections
fixed. Chart operation, cavitation and NPSH checks, specified power or temperature, attached controllers,
runtime capacity constraints and subclasses require separate coverage. Use a fresh UUID per physical step.
A repeated UUID recalculates the fluid at the revised inlet from the original driver and pressure states.
Rollback restores both streams, shaft duty, targets, speed, pressure, load, trip status and clock.

`PumpTransientTransactionTest` delivers 2 kg/s of liquid n-decane at 25 °C from 5 bara through a pump
and a 100 m pipe of 0.1 m diameter. Discharge rises from a 20 bara initial condition toward 30 bara
with a 2 s time constant. The driver trips at 2 s and restarts at 4 s with a 20 bara target. The pressure
target continues to evolve during the trip. Below the stop threshold the fluid passes through at inlet
pressure with zero shaft duty. The prescribed flow and head do not model flow reversal or rotor hydraulics.
The test compares one and two ordered areas at 1, 0.5 and 0.25 s. A separate 3.5 bar/s ramp limit makes
the 2 s trial cross the transition between limited and exponential response, forcing an adaptive retry.
Use the shaft port for the enthalpy balance. The ramped driver-load signal can lag the fluid work.

Concrete `Separator` and `ThreePhaseSeparator` instances are covered participants. Before a dynamic inventory update,
they checkpoint the vessel inventory, phase and level state, outlet streams, and their owned inlet mixer without
replacing any process-graph object. A returned VU state is accepted only when pressure, temperature, volume, and energy
are finite, both relative volume and internal-energy residuals are at most $10^{-3}$, and the multicomponent optimized
VU operation reports convergence. Rejection restores separator-owned state before propagating a deterministic failure;
the enclosing process or model transaction then restores the clock and other participants. Separator subclasses remain
blocked until they extend the snapshot for every subclass-owned mutable field.

Scheduler rollback restores pending/fired membership, not arbitrary external side effects from event or alarm callbacks.
Actions used inside a rejectable trial must mutate covered participants or defer external effects until commit. Passing
transaction coverage proves rollback mechanics only; it does not establish physical validation, numerical convergence,
safety approval, or OTS qualification.

Parallel transient execution is no longer blocked solely because of worker error handling. Equipment worker exceptions
now propagate to the caller, stop later dependency levels, and prevent the controller, measurement/alarm/history,
timestep-counter, and calculation-identifier commit phases from running. The original runtime exception type and message
are preserved when it crosses the worker future.

This fail-loud boundary is deliberately narrower than transaction or rollback. The process clock and due-event effects
occur before equipment execution, and state already mutated by a same-level sibling or earlier equipment is not restored.
Parallel mode therefore remains unsuitable as evidence of whole-step rollback, transient recycle convergence, or
qualified adaptive/stiff integration. Passing strict preflight means only that the former swallowed-worker-failure defect
is absent.

Execution diagnostics are collected recursively through initialized process modules and preserve `ProcessModel` area
paths. They make remaining limitations explicit instead of presenting an execution mode as quantitatively qualified.

Strict preflight does **not** reject an audited dynamic unit merely because the unit is intentionally inactive, and it
does not yet reject a state-owning family solely because activation remains `UNVERIFIED`. The preflight is not
automatically called by `runTransient(...)`; it is an explicit qualification gate so existing transient APIs and mixed
algebraic/dynamic models remain backwards compatible.

Passing strict preflight only means that the capability audit found no currently known unsupported/incomplete
configuration, unqualified process execution mode, or unaudited custom transient method. It does not establish
conservation accuracy, timestep independence, pressure-flow correctness, control/safety fidelity, OTS real-time
performance, or engineering approval.

## Opt-in numerical adaptive acceptance

Both `ProcessSystem` and `ProcessModel` provide the overload
`runTransientAdaptive(double requestedDt, UUID parentId, AdaptiveTransientOptions options)`. It returns an
`AdaptiveTransientResult` after accepting one bounded interval, which may be shorter than `requestedDt`. This first
profile accepts concrete `ProcessSystem` and `ProcessModel` instances only: a subclass may override transient
execution with state or effects outside the audited trial path. Model areas must have exactly aligned finite clocks,
and a mutable participant shared by different areas is rejected rather than advanced twice. The caller
must use `getAcceptedStepSeconds()` when advancing its own scenario bookkeeping and must supply a new parent ID for
the next accepted interval. `getSuggestedNextStepSeconds()` is a recommendation for a subsequent call, not additional
elapsed time.

`AdaptiveTransientOptions` explicitly declares minimum/maximum timesteps in seconds, a maximum attempt count, the
underlying integration order and a list of `TransientErrorStateBinding` objects. Each binding associates the actual
`TransientStateParticipant` instance with a serializable, read-only `TransientErrorStateProvider`. Every unique
participant, including equipment-attached controllers, requires a binding. Complete rollback coverage and complete
numerical provider coverage are separate requirements. A provider must report every numerical state relevant to its
participant's error assessment; binding an object does not audit the physical completeness of that declaration.

Each provider returns a nonempty list of immutable `TransientErrorStateVariable` values. Every variable declares a
stable owner identity, stable variable identity, explicit unit, finite value, strictly positive absolute tolerance and
nonnegative relative tolerance. The local owner identity must match its bound participant's state identity. The engine
qualifies identities by process area. It rejects missing/duplicate participant bindings, duplicate scalar identities,
empty vectors and changes in identity, unit or tolerance policy between the initial, full-step and half-step states.
Units are compared as labels; the integrator performs no implicit unit conversion. Providers must not mutate the model
or produce external effects.

For a full-step state $x_f$ and the state $x_h$ after two half steps, acceptance uses the deterministic maximum
normalized difference

$$e=\max_i\frac{|x_{h,i}-x_{f,i}|}{a_i+r_i\max(|x_{h,i}|,|x_{f,i}|)}$$

where $a_i$ has the declared state unit and $r_i$ is dimensionless. The interval is acceptable when $e\leq 1$.
The engine accepts the actual two-half-step state; it does not reconstruct opaque snapshots or apply Richardson
extrapolation. The full-step trial is rolled back before the half-step trial. Excess error causes complete rollback
and a smaller retry within the configured bounds. Nonfinite state, changed coverage/schema, event failure and other
execution failures restore the original model and propagate an error rather than being reported as accepted progress.
Minimum-step or attempt exhaustion also leaves the requested step uncommitted.

Concrete initialized equilibrium separators can use `SeparatorTransientErrorStateProvider` for component/phase
inventories, energy, pressure, temperature and outlet transport rates. Its eight absolute physical-unit scales and
relative tolerance are explicit caller inputs; it performs no flash or timestep selection. The bounded CPA MEG
regression includes complete test-owned providers for the feed and four valves and compares actual outlet breakthrough
and common-grid recovery against independent fixed-step references. It does not qualify arbitrary attached controllers
or other equipment automatically. Local evidence completed the composition-only comparisons; the pressure-disturbed
adaptive trajectory remains unqualified after a bounded incomplete run. See [separator initial inventories and numerical state](equipment/separators.md#independent-initial-oil-and-aqueous-inventories)
for the API, physical volume basis and operating limits.

`AdaptiveTransientException` distinguishes `MINIMUM_STEP`, `ATTEMPT_LIMIT` and `UNREPRESENTABLE_INTERVAL` termination.
Its getters expose the reason, number of attempted trials, attempted interval in seconds, last normalized error and
limiting-variable evidence when available. A `NaN` error means that no valid comparison was available; positive
infinity records an overflowing or unbounded normalized difference. These are failure diagnostics, never accepted
numerical results. Invalid configuration or schema and ordinary equipment/event failures retain their own exception
contracts after rollback.

Full, first-half and second-half evaluations use distinct deterministic **physical child identifiers**. These are
separate from `deterministicEvaluation(...)` diagnostic IDs. The second half uses the remaining representable duration
to the full-step endpoint, keeping the accepted area clocks at the same endpoint as the full trial. Accepted
participants retain their actual child-step provenance; the result retains the caller's parent ID and the two accepted half-step IDs. The result also records
accepted and suggested timesteps, normalized error, limiting variable, attempt count and rejected-attempt count.

### Events, replay and cost

The new overload uses start-of-substep event semantics. Due scoped events execute before the interval is integrated;
the interval is shortened to the earliest future event across all process-area schedulers. A shared scheduler is
handled once before areas advance. An event at an accepted endpoint remains pending and takes effect at the start of
the following call. This prevents a shutdown or setpoint change at the endpoint from changing the preceding physical
interval. A newly inserted future event inside a proposed interval causes rollback and a bounded localization retry.
Legacy transient entry points retain their existing event timing.

Callbacks must terminate and must avoid chains that insert new due-now events into a scheduler that has already been
processed in the current substep. A leftover event before the trial endpoint fails the interval. The existing
`EventScheduler` has no callback-execution budget, so unbounded self-scheduling callbacks are outside this contract;
the adaptive attempt limit cannot interrupt a callback that never returns.

Rejected full/half trials restore participant state, clocks, controller state, histories and scheduler bookkeeping
through the existing transaction boundary. Use exclusive ownership of the process and its areas during adaptive
execution. Transaction-scoped callbacks must mutate only their declared, covered in-memory participants; the engine
cannot compensate for external I/O or undeclared changes. Serialize only committed models. Providers/configuration
must be preserved or explicitly rebuilt against the restored participant instances when continuing a checkpoint.

A completed numerical attempt normally requires three physical evaluations: one full step and two half steps, plus
state capture/comparison and any rejected attempts. No speedup is implied. No numerical-provider evaluation or
adaptive trial is added to the default steady-state or legacy transient paths.

`AdaptiveTransientStepTest` provides quantitative synthetic inventory-transfer/decay, refinement, conservation,
rejection/rollback, event-boundary, multi-area and restart/replay evidence. These checks qualify the stated integration
contract for those fixtures. Real separator, compressor, instrument, valve, control and safeguarding studies still
require audited provider coverage, physical conservation/refinement benchmarks, valid vendor/site parameters and
explicit operating/design limits. This API alone does not qualify stiff integration, whole-plant pressure-flow
coupling, P&ID design, SIL, or safety-study approval.

## Physical-step versus refinement identity

A non-null calculation identifier supplied to `ProcessSystem.runTransient(dt, id)` or `ProcessModel.runTransient(dt, id)`
identifies **one physical timestep**. Stateful equipment and controllers use that identifier to prevent repeated
algebraic/nonlinear evaluations inside the same physical timestep from advancing clocks, controller integrals or other
mutable state more than once. Therefore:

- repeated evaluations/refinements inside physical step A reuse physical-step ID A;
- the next physical timestep uses a different physical-step ID B;
- a fixed UUID must not be reused across an outer time-marching loop;
- `runTransient(dt)` is safe for ordinary loops because it creates a fresh UUID for each call;
- deterministic safety/OTS/replay workflows can use `TransientStepIdentifier.deterministicPhysicalStep(scope, index)`.

```java
import neqsim.process.dynamics.TransientStepIdentifier;

for (long step = 0; step < 600; step++) {
  java.util.UUID physicalStepId =
      TransientStepIdentifier.deterministicPhysicalStep("startup-case-A", step);
  process.runTransient(1.0, physicalStepId);
}
```

Do **not** create one UUID before the loop and pass it to every timestep. That pattern can suppress later controller
updates because built-in controller execution is idempotent for one physical-step identifier.

`TransientStepIdentifier.deterministicEvaluation(physicalStepId, evaluationIndex)` provides a separate deterministic
identity for nonlinear/refinement diagnostics. It is metadata for residual histories and solver bookkeeping; it must not
replace the parent physical-step ID in equipment/controller `runTransient` calls. This preserves the A/refine-A/B
contract: refinements share A for state idempotency while their diagnostic evaluations can still be distinguished.

`DynamicSafetyScenarioRunner` uses deterministic physical-step identifiers derived from scenario ID and step index so a
replayed scenario is reproducible without freezing controllers after its first timestep.

### Multi-area safety-scenario execution

`DynamicSafetyScenario` definitions are bound explicitly to either one `ProcessSystem` or one multi-area
`ProcessModel`. Model-scoped definitions use `modelInitiatingEvent(...)`, `addModelLogic(...)`, optional
`configureModelCase(...)`, and criteria created with `DynamicScenarioCriterion.processModelBuilder(...)`. The builder
rejects mixed system/model actions or observations, and the runner overload rejects a scenario bound to the other
container type. This prevents an area-local observation from being applied silently as plant-wide evidence.

```java
DynamicSafetyScenario scenario = DynamicSafetyScenario
    .builder("PLANT-HP-001", "Cross-area high-pressure isolation")
    .durationSeconds(30.0)
    .timeStepSeconds(1.0)
    .triggerTimeSeconds(0.4)
    .eventExactTiming(true)
    .modelInitiatingEvent("HP-EVENT-v1", model -> applyHighPressure(model))
    .addModelLogic("ESD-LOGIC-v1", model -> buildPlantEsdLogic(model))
    .addCriterion(DynamicScenarioCriterion
        .processModelBuilder("export-pressure", "Export pressure", "bara", "PT-301-v1",
            model -> readExportPressure(model))
        .acceptanceRange(null, 80.0)
        .deadlineSeconds(5.0)
        .build())
    .build();

DynamicSafetyScenarioResult result = DynamicSafetyScenarioRunner.runStrict(processModel, scenario);
```

The runner serializes an isolated `ProcessModel` copy, applies configuration only to that copy, initializes steady
state, binds cross-area protection logic, and optionally performs strict dynamic-capability preflight. Every model
physical step uses `ProcessModel.runTransientTransactional(...)`; failure in a later area therefore restores earlier
areas before final logic evidence is collected. Event-exact execution splits at the trigger and final-duration
boundaries and reports every accepted physical-step duration. Repeated runs with the same scenario ID and inputs use the
same deterministic physical-step identities and must produce identical structured evidence.

This execution contract establishes isolation, timing, rollback, and replay mechanics. It does not establish hazard
completeness, independence, SIL, detector coverage, equipment physics validity, or engineering approval.

## Inspect a ProcessModel

```java
DynamicCapabilityReport plantReport = DynamicCapabilityReport.from(processModel);

for (DynamicCapabilityReport.Entry entry : plantReport.getEntries()) {
  String object = entry.getQualifiedName();  // e.g. "compression::K-100"
  DynamicCapability capability = entry.getCapability();
}
```

Multi-area reports preserve the process-area identity so identical equipment or stream names in separate areas do not
collapse into one audit entry. Controllers attached directly to equipment are included and de-duplicated by object
identity if they are also registered as standalone controllers. Process-level execution issues are area-qualified by the
same report so an unsafe execution mode in one area does not become an untraceable plant-wide diagnostic.

## Nested process modules

`DynamicCapabilityReport` recursively inspects initialized `ModuleInterface` contents instead of stopping at the module
container. Nested entries retain a deterministic container path:

```text
separation train::Inlet separator
topside::separation train::HP gas scrubber
```

The module container itself remains visible in the report but is classified as `ALGEBRAIC`. The established
`ProcessModuleBaseClass.runTransient(...)` implementation delegates transient execution to its internal `ProcessSystem`;
the container does not own an additional independent physical inventory merely because that delegating method is an
override. Its instantiated child operations are audited recursively, and any `UNCLASSIFIED_DYNAMIC` child remains a
strict-preflight review item. Module initialization, restart and error-propagation semantics still require their own
engineering qualification, but the composite container must not create a false capability-review blocker on top of its
children.

The report never initializes a module as a side effect. A module whose internal `ProcessSystem` has not yet been built
can only expose the container at audit time. Initialize/build the module through its normal model lifecycle before using
the report as a complete nested-unit inventory.

Identity-based de-duplication prevents the same process element or nested `ProcessSystem` object from being counted
repeatedly and prevents accidental recursive container cycles from causing unbounded traversal.

## Built-in audited mapping

Every built-in `ProcessElementInterface` class that declares the standard two-argument `runTransient(double, UUID)`
boundary has an audited state-ownership category:

- algebraic: standard `Stream` execution, composite module containers, `EnergyNetworkSolver`, ISO-5167 `Orifice`,
  `WellFlow` IPR pressure-flow relations, `Heater`, `Mixer`, `Splitter`, `MembraneSeparator`, the quasi-steady
  `AdiabaticPipe`, and the quasi-steady `FlareHeaderNetwork` (no line pack; it re-solves the header hydraulics for the
  source flows of each timestep);
- lumped: separators, `Tank`, `MountainCavern` and `VesselDepressurization`, two-stream heat exchangers, compressors/expanders, `GasTurbineUnit`, pumps,
  throttling/control/safety valves, `EnergyConverter` families, `BatteryStorage`, `Filter`,
  `CommittedEnergyGenerator`, `Electrolyzer`, `ReleaseInventory`, and `NonEquilibriumReleaseInventory`;
- distributed: `OnePhasePipeLine`, `TwoFluidPipe`, drift-flux `TransientPipe`, `WaterHammerPipe`, the generic
  `Pipeline` family (including `MultiphasePipe` and `PipeBeggsAndBrills`), `DistillationColumn`, `AdsorptionBed`,
  `MercuryRemovalBed`, `PipeFlowNetwork`, and `WellFlowlineNetwork`;
- boundary: `SimpleReservoir` and `IronSulfideOxidationSource`;
- control: registered controllers and measurement devices.

`DynamicCapabilityReport.isFullyAudited()` is true when a concrete report contains no
`UNCLASSIFIED_DYNAMIC` entries. It is intentionally separate from `isStrictPreflightReady()`: a fully classified
inventory can still have an unsupported runtime request, incomplete activation, unsafe execution mode, or inadequate
numerical/benchmark evidence.

### Built-in source-inventory CI gate

`DynamicCapabilityBuiltInInventoryTest` scans production process sources for declarations of the standard transient
boundary. A new built-in `ProcessElementInterface` override fails CI unless its declaring class has an explicit mapping
in `DynamicCapabilityResolver` or cites an existing repository-relative Markdown ADR in the resolver's exemption
registry. The WS6 closure has no ADR exemptions. A user or downstream subclass that overrides an audited built-in method
still resolves fail-closed to `UNCLASSIFIED_DYNAMIC`; a subclass that merely inherits the built-in method inherits its
audited category.

An audit category states what kind of state the implementation owns. It does **not** establish conservation,
timestep/mesh independence, transient stability, benchmark parity, restart, rollback, controls, or safety maturity.
`MountainCavern` owns a persistent component inventory and a scalar pressure-relaxation state, so its category is
`DYNAMIC_LUMPED`. Runtime activation remains `UNVERIFIED`. This is an isothermal screening model: the drop line is
represented by an empirical relaxation time rather than coupled hydraulic and mass-transfer equations. Its current
transient step uses hours, and the vent modifies an equilibrium-target clone rather than removing gas from the
persistent inventory. The classification does not qualify seconds-based `ProcessSystem` integration, conservative
vent discharge, outlet-flow accounting, or relief sizing; those require separate implementation and validation.

In particular, `PipeBeggsAndBrills` owns spatially distributed transient profile state but has no conservative
mass-storage/line-pack term. Its distributed category must not be used as evidence for severe slugging, liquid-rich
transients, line pack, or another storage-driven claim; route those studies to the separately qualified `TwoFluidPipe`
path and apply the relevant numerical and public-benchmark gates.

The `OnePhasePipeLine` distributed classification is supported by merged ProcessSystem-level quantitative evidence for
the conservative one-phase, positive-flow finite-volume path: the pipeline owns spatial hydraulic/species state,
component inventories and accepted-step diagnostics, and its ProcessSystem snapshot/event path has verified conservation,
boundedness, synchronized thermodynamic composition, clocks and calculation identifiers. The classification describes
**distributed state ownership**, not blanket validity of every pipeline mode. Legacy staged compositional transport,
zero/reversed flow, phase appearance and multiphase operation remain outside that evidence until separately qualified.

`ReleaseInventory` owns well-mixed gas component masses and internal energy, so its capability is
`DYNAMIC_LUMPED`. Closing the release opening retains that stored state and does not change the capability category.
The classification applies to both process containers and does not elevate runtime activation or qualification:
activation remains `UNVERIFIED`, and source-frame evidence remains `UNQUALIFIED`. See the
[coupled gas inventory guide](safety/coupled-release-inventory) for the rigid, adiabatic, single-gas-phase boundary.

`NonEquilibriumReleaseInventory` also has capability `DYNAMIC_LUMPED`: it retains separate gas/liquid component masses
and total internal energy between accepted substeps at a common pressure and temperature. Closing its release opening
preserves that state and category. Runtime activation remains `UNVERIFIED` and source-frame evidence remains
`UNQUALIFIED`. This mapping does not qualify the prescribed interphase-transfer coefficients or imply whole-process
transaction participation. See the [retained-phase inventory contract](safety/coupled-release-inventory#retained-phase-finite-rate-inventory).

`IdealGasPipeDecompression` and `RealGasPipeDecompression` own cell-resolved conservative mass, momentum and
total-energy state, so their capability is `DYNAMIC_DISTRIBUTED`. The category describes spatial state ownership only:
the models remain limited to their documented one-sided single-gas boundaries, and their source-frame evidence remains
`UNQUALIFIED`.

`EnergyConverter` owns the previous useful-output state when a finite ramp rate is configured. Its transient ramp is
therefore classified as `DYNAMIC_LUMPED`. Repeated nonlinear/refinement evaluations with the same non-null physical-step
identifier recompute from the output that existed at the start of that step, so refinement cannot consume the ramp a
second time or advance the converter clock again. A new physical-step identifier captures the previously accepted output
as the next step's starting state. Infinite ramp rate remains a memoryless runtime configuration, illustrating why state
ownership and runtime activation/maturity are separate dimensions.

`BatteryStorage` owns stored electrical energy in Wh plus the ramp-limited converter-power state. Same-ID refinement
restores both values to physical-step start before recomputation. Runtime activation is independent of the inherited
generic steady-state flag; a non-positive storage capacity is instead surfaced as incomplete configuration by the
activation audit. This classification is an execution/state-ownership statement, not an electrochemical-fidelity claim.

`Expander` owns nozzle/guide-vane position, ramped recovered shaft power and rotor speed/inertia when its dynamic branch
is selected. Same-ID refinement restores those states to physical-step start before re-solving the same timestep. With
`calculateSteadyState=true`, the expander performs the algebraic thermodynamic calculation without integrating those
states, so the activation report records the stateful path as inactive.

`Stream` and stream subclasses that inherit the standard `Stream.runTransient(...)` boundary are classified as
`ALGEBRAIC`: that method re-evaluates the stream and advances its execution clock, but does not integrate stored physical
state. A stream subclass that provides its own transient override remains `UNCLASSIFIED_DYNAMIC` until its state and
equations are audited.

`WellFlow` is also algebraic: its IPR/Vogel/Fetkovich/backpressure/table calculations map the current reservoir/well
pressure-flow boundary without owning an additional transient inventory, and it inherits the standard physical-step
clock contract. `Orifice` is a custom pressure-driven transient relation, but still owns no accumulation. Its ISO-5167
relation is re-evaluated for every requested refinement while its local execution clock and calculation ID follow the
same A/refine-A/B physical-step contract as other algebraic equipment, including the negligible-flow early return.

Custom transient implementations remain `UNCLASSIFIED_DYNAMIC` until their state variables, conservation equations,
initialization, timestep constraints, event behaviour, snapshot/restart semantics, and quantitative validation are
reviewed. Built-in exceptions require an explicit ADR and are rejected by CI when the cited document is absent.

## Event-scheduler rollback boundary

Transactional timestep rejection must restore more than process thermodynamic state. The event scheduler itself owns
mutable bookkeeping: a due event moves from the pending queue into the fired-event log. `EventScheduler.snapshot()` and
`restore(snapshot)` provide an explicit checkpoint for that pending/fired membership so a trial step can recover the
scheduler state that existed before the trial.

```java
EventScheduler.Snapshot eventState = scheduler.snapshot();

// trial work that may move events from pending -> fired

scheduler.restore(eventState);
```

This is deliberately **not** presented as complete event rollback. Restoring scheduler membership cannot reverse an
external side effect already performed by an event `Runnable`: a file write, network call, external DCS command, or
mutation of an object that is not part of the separately restored process state remains observable. Therefore a qualified
rejected adaptive trial must either defer externally visible event actions until the physical timestep is accepted, or
execute only actions whose complete mutated state participates in the same transaction. This boundary is especially
important for safety replay, virtual commissioning and OTS integration.

The scheduler attached to `ProcessSystem` is a transient runtime service and is not automatically serialized by
`ProcessSystem.copy()`/Java serialization. Scheduler checkpointing must therefore be coordinated explicitly by the future
whole-step transaction boundary rather than assumed to come from the process graph copy.

## What this does not solve

This contract does not yet provide the plant-wide vector ODE/DAE solver required for strongly coupled professional
dynamics. In particular, it does not add global pressure-flow residual assembly, sparse Jacobians, whole-model timestep
rejection/rollback, event localization, or multi-rate pipeline subcycling. The strict execution diagnostics keep the adaptive blocker explicit, while the parallel failure contract documents its
remaining non-transactional boundary. Neither provides the missing whole-step transaction. Those capabilities build on
this contract so the solver can reason explicitly about which objects own dynamic state, which objects are algebraic
constraints, and which execution modes have qualified transaction/error semantics.

The report also does not certify that a model is suitable for a control, relief, HIPPS/SIS, HAZOP, DEXPI/P&ID, virtual
commissioning, OTS, or other safety-critical study. Those studies require scenario-specific modelling, validation
evidence, engineering limits, deterministic timing/replay evidence where applicable, and appropriate review.


## Base PID and anti-surge controller transaction coverage

The concrete `ControllerDeviceBaseClass` participates in identity-preserving step transactions. Its snapshot covers the
name and calculation identifier, PID error history, integral and filtered-derivative state,
output/manual/bumpless-transfer state, clock and performance metrics, event log, gain schedule, transmitter binding,
setpoint/tuning/limits, activation state, and engineering reference binding. Gain-schedule arrays and event-log
membership are defensively copied. Protected fail-closed extension hooks let a qualified concrete subclass append its
state without weakening the default subclass blocker.

The concrete `AntiSurgeController` is the first qualified extension. Its appended snapshot covers compressor and recycle
valve bindings, all PI/predictive/actuator/emergency configuration, integral and margin-rate histories, predicted margin,
target and actual controller output, and both the actual and target recycle-valve opening. Rejected steps therefore
restore the external valve command as well as controller memory. A repeated non-null physical-step identifier is
idempotent, and exact continuation is covered for one `ProcessSystem`, coordinated two-area `ProcessModel` rollback,
and Java-serialization restart.

Coverage remains deliberately fail-closed for every other controller subclass and for descendants of
`AntiSurgeController`. A subclass inherits the marker interface but reports an incomplete-coverage blocker until its
concrete class explicitly extends the snapshot for every subclass-owned mutation and external command side effect.
Passing this rollback gate establishes transaction mechanics only; it does not qualify loop tuning, scan-time fidelity,
compressor or valve physics, deterministic external I/O, machinery protection, safety action, vendor certification, or
OTS behavior.


## Local signal-modifying transmitter transaction coverage

The concrete `PressureTransmitter`, `TemperatureTransmitter`, and `DifferentialPressureTransmitter` participate when
registered in a `ProcessSystem`. Their snapshots preserve the one- or two-stream binding and the inherited measurement
configuration, instrument tags and field value, condition-analysis state, discrete-delay queue, first-order-filter
memory, injected-fault accumulator, alarm configuration, and mutable alarm state. The Java `Random` generator is captured
independently, including its cached Gaussian value, so a rejected noisy sample replays exactly rather than merely
repeating the same nominal process input. The alarm object is restored in place to preserve references held by alarm and
operator interfaces.

A transmitter consumed by a controller must also be registered as a process measurement device; the controller's
transmitter reference does not transfer ownership of the transmitter's delay, filter, noise, fault, or alarm state.
Coverage fails closed for subclasses of these transmitter types until they extend the snapshot for subclass fields. It
also blocks online-signal mode because database reads and their externally visible timing do not yet have a rejected-step
commit/defer contract. Other measurement-device families are not transaction participants merely because they inherit
signal configuration; each family must first demonstrate that its measured-value path actually advances that mutable
signal state and that all subclass-owned state is covered.

This coverage establishes in-memory rollback, deterministic replay, and Java-serialization mechanics. It does not qualify
sensor accuracy, sample-time or network jitter, alarm or trip integrity, external historian/DCS writes, safety action,
virtual commissioning, or OTS behavior.

## Local process-quality instrument transaction coverage

The concrete local `MolarMassAnalyser`, `WaterContentAnalyser`, `CompositionAnalyzer`, `FlowRatioMeter`, and
`ImpurityMonitor` families participate when registered as measurement devices in a `ProcessSystem`. Each snapshot
includes its original stream binding or bindings plus all inherited signal state described above. The flow-ratio snapshot
also preserves the selected mass, mole, or volume basis. The impurity-monitor snapshot defensively copies the primary
component and ordered tracked-component/threshold map, then restores the original map object in place.

Rejected trials therefore restore Gaussian continuation, drift, first-order-filter memory, sample delay, alarm state and
event-editable configuration together with analyser-specific bindings and configuration. Coverage is quantitative across
one process system and coordinated multi-area process models, and restart evidence serializes both the participant and
its closed snapshot. Concrete descendants and online-signal operation remain fail-closed.

Transaction coverage applies to local instruments whose measured-value path calls
`applySignalModifiers(...)`. `VolumeFlowTransmitter` and the total/oil/water level-transmitter families are covered
separately by opt-in physical-scan contracts below; their legacy direct-read paths intentionally remain raw for
compatibility. Other state-owning analysers remain unaudited until all device-specific iteration, cache, configuration
and binding state is covered.

Passing this rollback gate does not qualify laboratory or online analyser accuracy, phase-sampling fidelity, wet-gas or
metering standards, allocation, emissions or export-spec decisions, alarm/trip integrity, external I/O, safety action,
virtual commissioning or OTS use.

## Differential-pressure primary flow-meter transaction coverage

The concrete local `OrificeFlowMeter`, `NozzleFlowMeter`, `VenturiFlowMeter`, `ConeFlowMeter`, and
`WedgeFlowMeter` families participate when registered as measurement devices in a `ProcessSystem`. The common
snapshot preserves stable transaction identity, the stream and optional differential-pressure-transmitter bindings,
geometry, explicit differential pressure, density/isentropic-exponent/viscosity overrides, the last accepted pipe
Reynolds number, and all inherited signal/alarm state.

Subtype snapshots preserve orifice tapping and wet-gas settings, nozzle type, Venturi discharge and wet-gas settings, and
wedge geometry state. Orifice and Venturi wet-gas result caches are derived from snapshotted inputs, so rollback
invalidates them and deterministically recomputes rather than retaining a result from a rejected trial. Cone meters
explicitly record that they own no additional mutable state beyond the common snapshot.

Coverage is quantitative across one `ProcessSystem` and coordinated multi-area `ProcessModel` rollback, exact replay
of Reynolds iteration plus noise/drift/filter/delay state, a nearby differential-pressure square-root trend, and
Java-serialization restart with wet-gas cache invalidation. Concrete descendants and online-signal operation fail closed.
A linked `DifferentialPressureTransmitter` must be registered separately in the same process transaction because its
own signal state is not owned by the primary flow meter.

This transaction gate does not alter or newly qualify ISO 5167 or ISO/TR 11583 physics, wet-gas correlation validity,
meter uncertainty, installation effects, sampling accuracy, allocation/fiscal metering, external I/O, alarm/trip
integrity, safety action, virtual commissioning or OTS use.


## Local fire-and-gas detector transaction coverage

Concrete local `GasDetector` and `FireDetector` instances participate when registered as
measurement devices in a `ProcessSystem`. Their snapshots include stable transaction identity,
all inherited measurement/alarm state, and every detector field that an event or operator action
can change. Gas snapshots preserve detector type, concentration, species, location, LEL,
configured response time, opt-in physical-scan enablement, intrinsic response, held output/unit and
physical-step provenance. Fire snapshots preserve the fire latch, signal level, threshold,
configured delay, opt-in physical-scan enablement, consecutive confirmation duration, held
output/unit and physical-step provenance.

A `ProcessSystem` transaction already snapshots its `EventScheduler` pending/fired membership.
Combining that bookkeeping snapshot with registered detector participants closes the in-memory
side effect for scheduled fire/gas actions: rejection restores both the event boundary and detector
state, while replay reproduces the same action and accepted commit retains it. Quantitative tests
cover coordinated multi-area rollback, replay, commit, delayed-alarm continuation, object identity,
fail-closed subclass/online modes, foreign-snapshot rejection and Java-serialization restart.

Only registered, in-memory detector state is covered. Arbitrary event callbacks may mutate other
objects or external systems and remain outside the transaction unless those objects participate
independently. When explicitly enabled, a concrete local `GasDetector` integrates its configured
T90 as an exact first-order response once per physical-step UUID. An enabled concrete
`FireDetector` instead executes a deterministic confirmation state machine: unique UUIDs
accumulate consecutive above-threshold physical duration, a below-threshold interval before
confirmation resets it, and reaching `detectionDelay` latches the binary state until explicit
reset. Both detectors then apply the inherited signal chain once and share one held sample with
controllers, history and alarm evaluation. Disabled direct reads retain legacy immediate
behaviour.

The supplied gas concentration and normalized fire signal remain local external or synthetic
exposure inputs. This gate does not qualify fire growth, radiation/smoke/heat transport, detector
placement or coverage, gas dispersion, cross-sensitivity, poisoning, obscuration, vendor response,
voting, reliability, alarm/trip integrity, ESD action, external I/O, SIL/SRS, certification,
virtual commissioning or OTS use.

## Local manual push-button transaction coverage

A concrete local `PushButton` participates when registered as a measurement device in a
`ProcessSystem`. Its snapshot preserves stable transaction identity, the pushed latch, optional
blowdown-valve binding, automatic-activation configuration, logic-binding list and complete
inherited measurement/alarm state. A lazily recreated empty logic-binding list also keeps older
serialized buttons restartable after the field was introduced as transient state.

Together with the existing `EventScheduler` snapshot, this closes the local side effect of a
scheduled manual push: rejection restores both pending/fired event membership and the button,
replay produces the same latch and alarm continuation, and accepted commit retains the push.
Quantitative evidence covers two coordinated `ProcessModel` areas, binding/configuration rollback,
alarm delay, exact binary replay, stable identity, foreign/null snapshots and Java-serialization
restart.

Automatic activation of a linked `BlowdownValve` and every linked `ProcessLogic` remain
fail-closed because those paths mutate equipment or sequence state that does not yet have complete
transaction coverage. A valve may remain bound with automatic activation disabled; then pushing
the button changes only the snapshotted local latch. Concrete descendants and online-signal mode
also fail closed. This gate proves numerical rollback mechanics only; it does not qualify manual
input reliability, ESD action, safety integrity, external DCS/I/O, virtual commissioning or OTS
use.

## Thermodynamic-limit analyser transaction coverage

Concrete local `CricondenbarAnalyser`, `HydrateEquilibriumTemperatureAnalyser`,
`HydrocarbonDewPointAnalyser`, and `WaterDewPointAnalyser` instances participate when registered
as measurement devices in a `ProcessSystem`. Every snapshot preserves stable transaction identity,
the original stream binding and complete inherited measurement/alarm state. The hydrate analyser
also preserves its reference pressure; both dew-point analysers preserve reference pressure and
method.

Together with the existing `EventScheduler` snapshot, this closes scheduled in-memory changes to
those analyser bindings and settings. Quantitative evidence covers four coordinated
`ProcessModel` areas, exact reference-pressure and method rollback, deterministic Bukacek result
replay, delayed-alarm continuation, commit, foreign/null snapshots and Java-serialization restart
for every family member.

Concrete descendants and online/external-I/O operation fail closed. The thermodynamic calculations
continue to use temporary fluid clones and are unchanged by this transaction contract. This gate
does not newly validate phase-envelope, dew-point, hydrate or empirical-correlation physics, fluid
characterization, sampling, analyser accuracy, alarm/trip integrity, external I/O, virtual
commissioning or OTS use.

## State-mutating derived-instrument transaction coverage

Concrete local `pHProbe`, `SoftSensor`, and `FlowInducedVibrationAnalyser` instances participate
when registered as measurement devices in a `ProcessSystem`. Their snapshots include stable
transaction identity and inherited measurement/alarm state. Device-specific state covers the pH
probe's stream/reactive-system bindings, alkalinity, reaction scratch objects and last cached
input/result; the soft sensor's stream binding, selected property, defensively copied input map,
last estimate and sensitivity vector; and the vibration analyser's pipe binding, support and
method configuration, segment set and implicitly selected segment.

Quantitative tests place one participant in each of three coordinated `ProcessModel` areas.
Rejection restores original bindings, configuration and exact cached or derived readings, replay
is deterministic, and commit retains accepted edits. Restart evidence serializes each participant
together with its closed snapshot. Concrete descendants, online-signal operation, null snapshots
and snapshots belonging to another participant fail closed.

The contract covers transaction mechanics for state mutated when readings are taken. It
does not newly qualify aqueous reaction chemistry, soft-sensor estimate accuracy, FIV correlations
or pipe physics, sampling, external I/O, alarm/trip integrity, safety action, virtual commissioning
or OTS use. `VirtualFlowMeter` remains outside this gate because its wall-clock result timestamps
need a separate deterministic time/provenance design. `SevereSlugAnalyser` is outside this gate.

## Local model-predictive-controller transaction coverage

A concrete local `ModelPredictiveController` participates when registered as a controller in a
`ProcessSystem`. Its immutable snapshot covers the controller name, stable transaction identity,
transmitter binding, set point, unit, activation and reverse-action configuration, output and move
limits, process model, quadratic weights, prediction horizon, last physical-step identity,
measurement/control history and current response.

Multivariable state is included rather than treated as an independent side channel: control names,
current/previous vectors, limits, weights and preferred values are defensively copied. Each quality
constraint snapshots its measurement binding, unit, limit/margin, control/composition/rate
sensitivities and mutable observed/predicted values. Feedforward composition/rate state, predicted
quality values, moving-horizon sample windows and the last identified model are also restored.
Quality constraints and moving-horizon estimates are serializable so restart preserves the same
configured optimization problem and estimator continuation.

Quantitative evidence covers exact single-input and multivariable rejected-trial replay,
physical-step idempotence, coordinated two-area `ProcessModel` rollback, moving-horizon
continuation, foreign/null snapshot rejection and Java-serialization restart. Concrete descendants
fail closed until they extend the snapshot for their own state. Online/external-I/O transmitter or
quality-measurement bindings also fail closed because their timing and side effects do not yet have
a rejected-step commit/defer contract.

This gate establishes deterministic in-memory rollback and restart mechanics only. It does not
qualify the MPC model structure, optimization quality, constraint tuning, plant identification,
closed-loop stability, scan-time fidelity, external DCS commands, safety action, virtual
commissioning or OTS use.


## Shared recycle-controller transaction coverage

`ProcessSystem` now captures its shared `RecycleController` orchestration state in the same
identity-preserving step transaction as registered process elements. The controller snapshot preserves a stable
provenance identity, recycle registration and priority order, current/minimum/maximum priority, coordinated-acceleration
configuration, accepted-state seed membership, and the complete Broyden continuation state. Rollback restores the same
controller and accelerator instances. Java serialization also retains coordinated Broyden and accepted-seed continuation
instead of silently restarting those solver memories.

The controller snapshot is orchestration state, so it is intentionally outside the quantitative process-element and
participant counts reported by `TransientTransactionCoverage`. Every configured `Recycle` remains a separate
participant: its checkpoint preserves the same inlet, mixed, last-iteration and outlet stream identities while restoring
independent thermodynamic clones, calculation identifiers, clocks, activation flags, convergence residuals and tolerances,
adaptive/Wegstein memory, local Broyden continuation, priority and low-flow tuning. Java serialization retains the stable
recycle identity and Broyden continuation rather than silently cold-starting the solver.

`ProcessEquipmentBaseClass` supplies a protected reusable checkpoint for simulation identity/clock, activation,
low-flow ownership, specification, report/properties, capacity-analysis enablement and IEC 81346 designation. It remains
fail-closed when a concrete equipment snapshot would omit independently mutable attached controllers, active energy ports,
failure state, design conditions or runtime capacity constraints. `Recycle` also fails closed for subclasses and
incompletely connected streams. These diagnostics prevent a nominal participant count from overstating rollback coverage.

Coverage includes exact in-memory rollback of controller priority and coordinated Broyden state plus recycle-owned stream,
base-equipment, convergence and local acceleration state; stable object identity; defensive thermodynamic/matrix/vector
copies; foreign/null snapshot rejection; recycle-registration restoration; and Java-serialization continuation. It does
not qualify thermodynamic model accuracy, convergence of every recycle topology, strongly coupled DAE behaviour, timestep
independence, external side effects, safety action, virtual commissioning or OTS use.

## Local stream-source transaction coverage

Concrete local `Stream` objects participate in the same identity-preserving transaction. A stream checkpoint captures
its thermodynamic system defensively, run/cache inputs, property-initialization mode, gas-quality
configuration and reusable base-equipment state. Rollback retains the registered stream object and restores an independent
thermodynamic clone; property-derived criconden and vapour-pressure caches are invalidated so a rejected trial cannot leak
a stale result. Stream clones receive a distinct transaction identity, while Java serialization retains the original
identity and restart state.

During `ProcessSystem.beginTransientStepTransaction()`, repeated calls to `Stream.captureTransientState()`
on the same concrete port share one immutable checkpoint. Each owner still restores its own state. The
lookup uses Java object identity, so streams with matching names, compositions or conditions remain
independent. This also applies to finite automatic substeps and adaptive trials that open a transaction.

`Stream.captureWithSharedStreamStates(...)` groups synchronous, read-only checkpoint collection.
The group ends before any event or trial mutation. It is local to one thread and gets discarded even
if capture fails. Nested groups have separate snapshots. Do not change a stream or advance a model
inside a capture group. Direct captures outside a group always create independent checkpoints.

A fully connected registered `Stream` plus classic `Recycle` reports quantitative 2/2 participant coverage and rolls both
objects back together.

Wrapper `Stream` objects remain fail-closed because their run path delegates fluid mutation to a separately owned stream.
`VirtualStream` also remains fail-closed: every run constructs a new output `Stream` and increments legacy process-global
stream-numbering state, which cannot be safely rewound across concurrent models. Stream subclasses, attached controllers,
energy ports, failure state, design conditions and runtime capacity constraints remain blocked until their additional
ownership is composed explicitly. This coverage establishes transaction and restart mechanics only; it does not qualify
source-boundary physics, stream flash accuracy, property-package accuracy, adaptive full-step/two-half-step rejection,
external I/O, safety action, virtual commissioning or OTS use.

## Transaction-scoped scheduled events

An `EventScheduler` action can affect more than scheduler bookkeeping, so ordinary `scheduleEvent(...)` callbacks now
fail the `ProcessSystem` transaction preflight while they remain pending. Transactional execution requires
`scheduleTransactionalEvent(time, label, action, stateIdentities...)`, with the stable identity of every registered
`TransientStateParticipant` the callback may mutate. Coverage fails before trial execution when the declaration is
missing, empty, duplicated or names an absent/incomplete participant. Scheduler replacement and trial-added unscoped
events are also rejected during commit preparation; rollback restores the original scheduler identity plus pending/fired
membership.

For a shared multi-area scheduler, `ProcessModel` validates declarations against the union of completely covered
participant identities in every child area and passes that same frozen identity scope into each area transaction. This
allows one scheduled action to target a registered participant across an area boundary without weakening standalone
`ProcessSystem` preflight checks. Area clocks and object identities remain coordinated by the existing two-phase model
transaction.

The declaration is a contract, not a sandbox. A scoped callback must not mutate undeclared objects, perform external I/O,
publish externally visible events or schedule an unscoped callback. Such effects cannot be inferred from a Java
`Runnable` or undone by participant snapshots. Java serialization of scheduler snapshots retains the declared identity
list, while the callback itself must still implement `Serializable` for checkpoint/restart. This gate establishes
fail-closed in-memory orchestration and deterministic replay only; it does not qualify event localization, external
side-effect compensation, safety action, virtual commissioning, OTS behavior or adaptive timestep rejection.


## Opt-in physical transmitter, interface-level and flow-ratio scans

A registered concrete `PressureTransmitter`, `TemperatureTransmitter`, `VolumeFlowTransmitter`, `FlowRatioMeter`,
`LevelTransmitter`, `OilLevelTransmitter` or `WaterLevelTransmitter` can opt into one sample-and-hold update per physical
transient step. The devices are disabled by default for compatibility. When enabled,
`ProcessSystem` samples them after due events and INPUT field values have been applied and before equipment and controller
execution. An equipment-owned or standalone controller, the measurement-history row and alarm evaluation then consume
the same held value for that physical-step UUID.

The signal order is fault transformation, Gaussian noise, exact first-order filter and discrete sample delay. The
first-order coefficient is `1 - exp(-dt/tau)` using the actual finite positive physical timestep. On this opt-in path a
`LINEAR_DRIFT` parameter is an engineering-unit rate per second, so its increment is rate times accepted seconds.
Repeated sampling with the same physical-step UUID is idempotent. Rejected transactional/adaptive trials restore the
held value, engineering unit, UUID, delay/filter/fault state and random-generator continuation before replay.

For flow-ratio sampling, the selected `MASS`, `MOLE` or `VOLUME` basis is evaluated from both bound streams at the scan
boundary. The accepted value is dimensionless and can be requested only as the empty unit, `1` or `dimensionless`.
Both basis flows must be finite and the denominator must be positive; rejection occurs before the previous held value or
its physical-step provenance is replaced. Disabled direct reads retain the historical NaN result for an invalid
denominator and the one-second-per-read signal-modifier convention.

For flow sampling, the configured unit is held together with frozen sample-instant equivalents in `kg/hr`, `m^3/hr`,
`Nm^3/day` and `Sm^3/day`; actual- and standard-volume readings retain the configured phase number. A modified nonzero
signal cannot be converted from a zero raw-flow basis and therefore fails explicitly. The public synthetic inlet chain
uses a 90/10 methane/ethane feed, a 20-to-24 bara upstream disturbance, 10 bara downstream pressure, a 4 s valve-actuator
lag and a 1 s scan. Across 150 s the sampled FT/PID/valve chain reaches 1120.365 kg/hr from a 1106.734 kg/hr setpoint,
with 1440.835 kg/hr peak, 123 s settling, 10836.375 kg/hr-s IAE and 22.298 percentage-point actuator travel. Maximum
mass, component and relative enthalpy-rate residuals are respectively 2.274e-13 kg/hr, 3.553e-15 mol/s and 1.054e-14.
Changing the scan from 1.0 s to 0.5 s changes the 60 s flow by 0.653 kg/hr and opening by 0.023 percentage points.

The three-phase interface pair binds to one `ThreePhaseSeparator`: `WaterLevelTransmitter` samples the water/oil
interface and `OilLevelTransmitter` samples the total liquid height (oil/gas interface), both in metres from the vessel
bottom. Each owns an independent stable transaction identity and held sample while both snapshots preserve the shared
separator reference. With a 2 s signal-filter time constant and a 1 s step, a 0.4-to-0.8 m water-interface change gives
0.557387736115 m and a 1.2-to-1.8 m total-liquid change gives 1.436081604172 m from the exact constant-input exponential.
Two 0.5 s scans agree with each 1 s result within 1e-12 m. A 0.5 s scan with declared linear drifts of +0.02 and
-0.01 m/s gives 0.360 and 1.095 m respectively. Tests also cover same-UUID idempotence, coordinated two-area
`ProcessModel` rollback/replay with noise/filter/delay/drift, complete `ProcessSystem` transaction coverage, foreign
snapshot rejection, fail-closed subclasses and shared-binding Java restart continuation.

These interface signals reuse the separator's existing lumped phase inventories; they add no instrument chamber,
bridle, displacer, nozzle-elevation, impulse-line or wet-leg inventory. The numerical contract therefore qualifies scan
ordering and deterministic signal/transaction mechanics, not vendor technology, installation response, calibration,
range selection, alarm/trip margins, voting, independence or SIL credit.

Legacy direct `getMeasuredValue(...)` calls retain their prior behavior: pressure, temperature and flow ratio use the
historical one-second-per-read modifier path, while flow and all three level families remain unmodified raw readings.
Other instrument families
remain on their existing paths until separately audited. The device must be registered in the process measurement list to
participate in the shared scan. Sample delay is a discrete scan delay, not a continuous transport delay. The synthetic
stuck-FT case demonstrates that a frozen sensor can hide more than 300 kg/hr of actual error; it is a failed-control
limitation, not safeguarding credit. Noise, fault, process and tuning parameters remain study inputs. This contract does
not validate vendor sensor/valve data, alarm or trip settings, detector coverage, SIL, voting, independence or safety
approval.

### Optional forward acoustic pump inlet

`WaterHammerPipe` can use `AcousticPumpBoundary` with upstream `PUMP` for a
single-liquid, positive-speed, forward-curve calculation. It reuses the existing
pipe clock and conservative cells; it adds no scheduler, topology, pump driver
or process coordinator. Actual-speed knots and physical valve knots localize
that same step. The immutable optional boundary and hydraulic-work ledger
survive Java restart. Replacing the boundary requires explicit reinitialization.

See the [physical/numerical contract and public evidence](../wiki/water_hammer_implementation.md#safety-shutdown-forward-pump-coastdown).
This additive capability does not change the equipment's dynamic classification,
qualify complete pump trips/slam or satisfy exact-once coordinator identities.
Rejected internal intervals preserve accepted pipe state; a full request is not
an atomic global transaction. Full EOS/shaft energy, stopped/reverse operation,
cavity formation and integrated Safety Shutdown remain `NOT_EVALUATED`.



## Opt-in separator cumulative-energy diagnostics

The exact concrete `Separator` provides observational, constant-storage energy
accounting. Enable it with `setTransientEnergyBalanceTrackingEnabled(true)`
after steady initialization and explicit inventory configuration. It defaults
to off; the disabled hot path allocates no diagnostic tracker/report and makes
no diagnostic thermodynamic-property calls. Other runtime subclasses, including
`ThreePhaseSeparator`, report `UNSUPPORTED` and reject enabling: their separate
integration algorithms have not been instrumented by this contract.
This diagnostic does not change dynamic capability classification, complete
transaction coverage, or any strict preflight/qualification requirement.

Read `getTransientEnergyBalanceTrackingStatus()` and
`getTransientEnergyBalanceCoverageIssue()` even before a report exists.
`getLastTransientEnergyBalanceReport()` returns null while disabled or before
the first measured accepted update. The immutable report retains only bounded
scalar sums/extrema and the latest accepted numerical values. A later skipped
attempt refreshes its current coverage to `INCOMPLETE`; a previously returned
report remains immutable. No unbounded history is stored.

The report captures the actual ordered inlet, gas-outlet and phase-conditional
liquid-outlet enthalpies consumed before outlet updates, plus applied external
heat in W. It integrates their already-grouped native net rate once with dt.
Exactly zero molar flux contributes exactly zero extensive enthalpy. Supplied
nonzero liquid flow excluded by the native phase condition, component-removal
limiting, empty/depleted inventory, caught initialization failure and unavailable
observations make coverage incomplete. This energy diagnostic does not replace
independent external mass/component and valve-port consistency checks.

`getAcceptedVuEnergyJ()` and `getLocalVuDefectJ()` describe the returned VU state
and its signed difference from the target. `getPublishedEnergyJ()` describes
the actual final inventory after all successful physical postprocessing.
`getCumulativeDebtJ()` compares that published inventory with initial U plus
the integrated consumed boundary/heat energy. Read its maximum absolute value,
the sum of absolute local defects and `getNonVuEnergyDifferenceJ()` to detect
drift, cancellation and changes outside the local VU solve. Volume residuals
are separate. The diagnostic does not change the solver or its tolerances.

Call `assessTransientEnergyBalance(relativeLimit)` with an explicit finite,
nonnegative numerical policy. It gates the maximum absolute cumulative debt,
not merely the final value, against `max(abs(initial U), 1 J)`. The report also
exposes raw absolute initial U and the normalization scale; this EOS-reference
scale is not universally meaningful near zero U. `DISABLED`, `NOT_STARTED`,
`INCOMPLETE` and `UNSUPPORTED` are distinct from measured `PASS`/`FAIL`.
Keep process-response verdict, numerical-energy verdict and engineering/safety
qualification separate. A study's frozen limit, such as `1e-5`, must not be relaxed
to match the solver's per-step tolerance or make a response pass.

Accepted elapsed time is the sum of accepted dt, independent of the legacy
equipment clock. `resetTransientEnergyBalanceTracking()` and explicit inventory
initialization begin a new visible epoch with a lazy initialized-U baseline.
Disabling discards the ledger; reenabling starts a new epoch. A steady-state
reevaluation retains prior accepted numerical evidence but marks the current
window incomplete until explicit reset/reinitialization. Rejected VU solves
and later physical exceptions restore the whole ledger, last report and epoch
with the native separator checkpoint. Serialization and copies retain independent
continuation state. Tracking-enabled calls reject invalid dt before mutation.

`SeparatorTransientEnergyBalanceTest` covers analytic zero/heat/outflow balance,
on/off trajectory equality, horizon cancellation, published-versus-VU energy,
snapshot/restart, skips, reinitialization and rollback. Require an independent
ordered-boundary audit and timestep refinement for each actual study. Post-step
inlet enthalpy is not a valid substitute for consumed inlet enthalpy when
`setTempPres` has rerun the mixer after the integration.

## Exact closed-valve boundaries

For native flow-driven `ThrottlingValve` transient operation, a closed or
non-driving valve publishes exactly zero flow at both its inlet and outlet.
This matters when the inlet is the same stream that a dynamic `Separator`
uses as its withdrawal boundary: zeroing only the downstream stream would
leave a fictitious vessel withdrawal. Positive-flow recovery preserves the
valve-owned intensive composition without adding an epsilon leak. An initially
dry source remains dry; arbitrary phase disappearance and a later external
dry-source change require separate qualification. Steady-state flow-given and
fixed-pressure behavior retain their existing contract.

A separator excludes exactly zero inlet and outlet fluxes from extensive
enthalpy transport. Intensive property calculations on zero-mole streams are
not an energy source. Check external mass, component and energy balances,
timestep refinement and reopen behavior in addition to strict activation.
Passing the capability audit alone does not establish these numerical checks.

Engineering dynamic-scenario tags admit actual registered or
equipment-attached controllers and their exposed input transmitters, matching
the executable P&ID binding namespace. Unknown controller-like tags remain
validation errors.
