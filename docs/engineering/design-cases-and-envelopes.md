---
title: "Engineering Design Cases and Governing Envelopes"
description: "Guide to defining controlled NeqSim engineering cases, metrics, acceptance limits, isolated execution, and governing design envelopes."
keywords: "engineering design cases, governing envelope, design basis, maximum production, turndown, engineering metrics"
---

An engineering result is meaningful only when its governing condition is known. NeqSim design cases bind controlled
input changes to isolated process simulations, evaluate declared metrics, and retain the case that governs each value.

## Select the correct case model

| Case family | Typical examples | Recommended representation |
| --- | --- | --- |
| Normal operation | expected feed, ambient, utilities, and setpoints | Steady `EngineeringDesignCase` |
| Capacity | maximum production, rich/lean composition, high inlet pressure | Steady `EngineeringDesignCase` |
| Turndown | minimum stable rate, low pressure, minimum utility demand | Steady `EngineeringDesignCase` plus control/operability checks |
| Environmental or utility envelope | hot/cold ambient, cooling-medium limits, reduced utility capacity | Steady case when equilibrium is sufficient; dynamic case when response matters |
| Startup and shutdown | inventory establishment, sequencing, heating/cooling, recycle transitions | Dynamic scenario with initial conditions and sequence evidence |
| Equipment trip and settle-out | compressor trip, pump trip, blocked train, pressure equalization | Dynamic scenario; use a steady settle-out calculation only for its valid endpoint |
| Fire, blowdown, or blocked outlet | relief load, depressurization, minimum temperature, flare concurrency | Controlled safety scenario and dynamic/relief calculation |

The `EngineeringDesignCase.Type` taxonomy includes steady and accidental names so cases can be registered consistently.
The name does not make the calculation method credible: a case called `FIRE` that only changes a steady feed rate is
not a fire analysis.

## Apply a case sheet before building the process

Use `neqsim.process.engineering.designcase.EngineeringCaseSheet` when several operating cases share one
single-area process JSON definition. Resolve a fresh model for each run. This lets a case select a named
fluid before the builder constructs streams. Use `EngineeringDesignCase` for a configurator on an already
constructed process. A case sheet does not register a live case or change a running model.

For example, the following input changes the mass rate of the stream named `feed` to 9,000 kg/h.

```json
{
  "caseId": "turndown",
  "inputs": [
    {
      "target": "feed",
      "field": "flowRate",
      "value": [2.5, "kg/sec"],
      "source": "synthetic design basis",
      "revision": "A",
      "assumed": false,
      "approval": "REVIEW_REQUIRED"
    }
  ]
}
```

With Gson objects `definition` (the sheet above) and `base` (the unmodified process), construct
`EngineeringCaseSheet sheet = new EngineeringCaseSheet(definition)`. Pass
`sheet.resolve(base).toString()` to `JsonProcessBuilder.buildAndRun` or `ProcessRunner.run`.
Check the returned diagnostics and convergence. Save `sheet.toJsonObject()` with the original model revision
and results. The resolved JSON contains only process inputs. Source, revision, assumption flag and approval
text are mandatory per value and remain in the separate sheet. Recording approval does not grant approval.

| Target | Field | Value and behavior |
| --- | --- | --- |
| Stream | `flowRate` | Nonnegative mass rate with kg/sec, kg/min, kg/hr or kg/day |
| Stream | `temperature`, `pressure` | Temperature and pressure pairs converted by NeqSim to K and bara |
| Stream | `fluidRef` | Key in the model's `fluids` object. The builder handles embedded E300 data and checksum validation. The sheet never reads a file. |
| Heater or Cooler | `outTemperature` | Outlet temperature pair, for example `[25, "C"]` |
| Compressor or ThrottlingValve | `outletPressure` | Outlet pressure pair, for example `[1.2, "MPa"]` |
| ThrottlingValve | `deltaPressure` | Positive pressure drop, for example `[3000, "kPa"]`. Only the scale changes, with no gauge offset. |
| Single-inlet consumer | `inletPhase` | Select gas or liquid on the existing Separator, or gas, oil or water on a ThreePhaseSeparator. Supports heaters, coolers, valves, compressors and separators. |
| Recycle | `tear` | Confirm the named outlet Stream, or assign an unused seed Stream when a consumer already references the recycle by its explicit outlet port. Target the seed flow rate to change the initial guess. |
| Recycle | `tolerance`, `maxIterations` | Positive solver settings such as `[1e-9, "1"]` and `[100, "1"]`. Tolerance sets the existing combined convergence setting. The iteration limit must be an integer. |

Use exact equipment names from the selected model revision. A new value replaces the same field.
Remove competing constraints from the base first, such as a fixed valve outlet pressure when studying
pressure drop. Phase and tear specifications require inline connections. Replacing an already assigned tear,
omitting a valve or remapping renamed equipment requires an explicit topology revision. Unrecognized
fields, duplicate targets for the same field and incompatible quantities fail before execution. A valid
sheet does not guarantee hydraulic feasibility or complete specification of the base model.

The synthetic `engineering-intake/recycle.json` and `engineering-intake/turndown.sheet.json` resources
in the MCP server module are exercised by `EngineeringCaseSheetTest`. It compares the resolved result with
an independent inline definition, checks the gas and liquid outlets against the fresh feed and verifies
the runner report. Internal recycle is excluded from the external mass balance.

## Check steady separator-train wiring before execution

For a single-area separator train, call `SteadyStateIntake.prepare(model)` in
`neqsim.process.engineering.designcase` with the resolved canonical Gson object. This opt-in route forces
`autoRun` off on a copy. On failure inspect `getErrors()` and `getWarnings()`. A failed check never
returns a partial process. On success call `getProcessSystem().run()` separately, then check recycle
convergence and external balances. Successful preparation alone does not establish feasibility.

The steady profile checks a limited set of explicit specifications. Unsupported equipment or properties
are reported instead of silently skipped. Use the ordinary builder for other supported process models.

| Operation | Required steady information |
| --- | --- |
| Stream | Explicit fluid model, mixing rule and normalized mole fractions, or a checksum-verified embedded E300 source. Specify temperature, absolute pressure and a positive mass rate with units. Use named fluids for distinct feeds. |
| Separator | Use `gasOut` or `liquidOut` for downstream references. |
| ThreePhaseSeparator | Use `gasOut`, `oilOut` or `waterOut`. A bare separator name is ambiguous. |
| Mixer | Two or more ordered inlets, all resolved. |
| ThrottlingValve | Either an outlet pressure or a pressure drop with units. |
| Compressor | Outlet pressure and isentropic efficiency as a fraction. |
| Heater or Cooler | One outlet temperature specification. |
| Recycle | A named tear stream, initial conditions and a return path to the recycle inlet. Tolerance and maximum iterations are optional. |

Use inline `inlet` or `inlets` fields and exact unit names without dots. Reference streams by name and
other single outlets as `name.outlet`. One material stream cannot feed multiple consumers in this profile.
For example, `HP.liquidOut` can supply the letdown valve, but another consumer needs a separate split.
The checker verifies the actual Java inlet objects after construction. A warning, such as a mixer inlet
that could only be partially connected, prevents release.

**Steady material outlets**

With all declared branches active, every return must have a downstream path to a product.
Sum the mass balances over a loop at steady state. The internal flows cancel, so the
total incoming mass rate must equal the total outgoing mass rate. A total return with
fresh feed would require $R = F + R$. For $F = 10{,}000$ kg/h this leaves a 10,000 kg/h
imbalance for every tear guess, even if the compressor fixes the return pressure.

In `engineering-intake/recycle.json`, HP gas and LP liquid leave the train. Returning
LP gas through the compressor and cooler is valid because the mixer leads back to those
outlets. If you instead route the entire mixer discharge through the compressor and
cooler back to the tear, preparation fails with `returnGas: no path to a material outlet`.
A product upstream of a trapped branch or on a separate train cannot drain that branch.

After restoring the returns, intake walks upstream from free material ports. A separator
has two phase ports, or three for a three-phase separator. Recombining all phases uses
every port even when they enter the same mixer. The tear is internal. The extra traversal
visits each unit and connection at most once and skips trains without recycles.
A free phase can still have zero flow. After running, verify phase rates, component
and mass balances and recycle convergence separately.

**Check the solved material boundary**

After a successful preparation, run the returned process and immediately call
`SteadyStateIntake.verifyMaterialBalance(prepared, 1e-8, 1e-6)`. The first number is the
flow floor in kg/h for connected streams. The second is the dimensionless external mass
tolerance. These example settings distinguish empty phase placeholders from active
streams in the public fixtures and allow 0.01 kg/h residual at 10,000 kg/h feed.
Choose both limits for the study. The verifier never runs the process.

The check requires a successful, completed and converged steady run, active equipment,
finite nonnegative rates and flow strictly above the floor at every consumed port.
For example, remove water from the three-phase fixture and use methane and n-heptane
mole fractions of 0.8 and 0.2. The unused water outlet may be empty. If you connect
`V101.waterOut` to a cooler, the same dry feed cannot supply that branch even if the
solver reports convergence.

For each connected train, let $F$ be total fresh feed and $P$ the sum of unconsumed
product rates, both in kg/h. The signed residual is $F-P$, positive for missing
production. The check requires $F>0$ and $|F-P|/F$ at or below the specified tolerance.
A standalone feed cannot count as its own product. Internal streams, including recycle tears, cancel. A mixer joins its feeds into one
train. Opposite errors in separate trains cannot cancel.

Check `isSuccess()` before using the returned result. On success it shares the original
process and preserves the register metadata. Read `engineeringMaterialBalance.trains`
in `getMetadata()` for the per-train `feedsKgPerHour` and `productsKgPerHour` maps,
`residualKgPerHour` and `relativeError`. A failure returns diagnostics without a
process. The original result remains available for investigation. Treat the snapshot
as evidence for the unchanged process at verification time. Prepare again after
editing the model. Check component, energy and individual equipment balances separately.

**Steady pressure basis**

The check assumes that every declared branch carries material. Feed pressure comes from the
stream override or its fluid. The checker propagates absolute pressure in bara across each
phase outlet, heater and cooler with zero specified loss. It uses the lowest inlet pressure
for a mixer, following `Mixer.mixStream()` for active streams. The running mixer can ignore
a branch with negligible flow. Exclude inactive branches explicitly from the study.

A specified valve drop gives $p_{out} = p_{in} - \Delta p$ with $\Delta p$ in bar.
The outlet must stay positive. A valve cannot raise pressure and a compressor cannot reduce it.
Equal setpoints are permitted. The direction check allows four units in the last place at the
larger pressure for conversion round-off. This allowance has no physical design margin.

For example, in `engineering-intake/recycle.json` the feed and compressor return are both
40 bara. A 3000 kPa valve drop leaves 10 bara at the LP separator. A 4000 kPa drop would
leave zero absolute pressure. With a 30 bara return the mixer instead supplies 30 bara,
so a valve targeting 35 bara fails even if the tear starts at 50 bara.

The tear pressure initializes iteration. Only an independent absolute pressure setting breaks
the pressure dependency around a recycle. With a passive loop, a positive loss cannot be
recovered and a zero loss leaves the return pressure undetermined. Check the resolved case
before running it. These checks do not predict phase availability, hydraulic capacity or
convergence. See the pressure cases in `SteadyStateIntakeTest` and `SteadyMaterialProjectionTest`.

Keep the fluid definition to the fields in the table and optional boolean `multiPhaseCheck` and
`useVolumeCorrection` flags. Embedded E300 supplies its own equation of state and interactions.
Inline petroleum cuts and interaction overrides are outside this profile.

For a merged register, call `SteadyStateIntake.prepare(topology, sheet, graph, omissions)`. Supply an
`EngineeringCaseSheet`, an `EngineeringGraph` and a map of registered node IDs to reasons for omission.
The graph may contain several sheet occurrences per asset. Equipment, lines, boundaries and instruments
require register identities. Every registered asset needs a binding for this
case or a nonblank reason, such as an indicator excluded from steady material flow. Direct `CONNECTS_TO`
links with role `MATERIAL:liquidOut:inlet`, for example, must match exactly one mapped source and consumer.
Inspect `getMetadata().getAsJsonObject("engineeringIntake")` for the graph revision, original sheet,
bindings and exclusions. Keep the graph as the authoritative drawing record.

With explicit inlets, `engineeringIntake.wiringSource` is `EXPLICIT_INLETS`. The register may
omit entire units and links. Each supplied material link must identify a distinct canonical
inlet. Supply both the direct link and its matching endpoints when including a detailed
segment. Unsupported signal or energy coupling, inconsistent tags and orphan taps block
preparation. A documented indicator without a tap remains an omission and has no reading.

For example, a tap on a registered feed line can resolve to `feed` even if the downstream
valve is absent from the register. A tap on the line containing the outlet segment of the
valve resolves to `letdown.outlet`. At a feed pressure of 40 bara and a letdown setting of
10 bara, those streams have different pressures. Linking the feed line to that outlet
segment is a conflict, even if both pressures happen to agree in another case.

On either register route, inspect `measurements` for the canonical stream reference and
`measurementEvidence` for the supporting tap, line, segment and material edge IDs. These
describe a location. They do not supply a measured value or validate a controller. Only
the full graph route reports `wiringSource=REGISTER` and `materialPaths`. See
`SteadyRegisterEvidenceTest` for both routes at 10 and 12 bara.

The tests in `SteadyStateIntakeTest` cover the synthetic recycle and three-phase examples. They exercise
a vessel on two sheets, an outlet-pressure valve and an omitted pressure indicator. This route consumes
already merged inputs. It does not parse native drawings, prove a full equation rank, bind controllers
or qualify dynamic and safety studies.

### Derive inlets from a complete material register

Use `SteadyStateIntake.prepareFromGraph(template, sheet, graph, omissions)` when the merged graph
is authoritative for **every** material connection. Keep the equipment list, fluid definitions,
stream conditions, ordered mixer references and recycle tear in the canonical template. Single inlets
may be absent. If present, they must agree with the drawing. Pass the original case sheet so that a
phase choice conflicting with a nozzle stops preparation. The template and graph remain unchanged.

Each runtime unit needs one registered owner for this case. Bind a stream to a line or equipment
asset. Map a pressure-changing valve to a `ThrottlingValve` and specify either a pressure drop or
an outlet pressure. An omitted isolation valve needs a reason and must be outside the material path.
Removing an in-line valve would change the pressure constraints, so this check never bypasses one.

For example, the synthetic turndown case connects the HP separator to the letdown valve over two
sheets. These are the direct `CONNECTS_TO` edges of the existing `EngineeringGraph`.

| Edge ID | Source | Target | Role |
| --- | --- | --- | --- |
| HP-tie | HP | tie | `MATERIAL:liquidOut:inlet` |
| tie-pipe | tie | pipe | `MATERIAL:outlet:inlet` |
| pipe-letdown | pipe | letdown | `MATERIAL:outlet:inlet` |

The excluded boundary `tie` has `resolved=true`, a nonblank `connectedDocumentReference` and
registered occurrences on the two sheets. The excluded line `pipe` has negligible pressure loss
in this study. Each continuation has exactly one incoming and one outgoing link. With no storage,
loss or mixing along that path, the same material stream reaches the downstream valve. Preparation
therefore assigns `HP.liquidOut` to `letdown.inlet`. A branch requires explicit equipment outside
this profile. Detailed port and pipe-segment edges, when present, must agree with the direct links.

Before simplifying this path, `prepareFromGraph` checks the omitted line and boundary and the
matched segment and both endpoints. For example, if the segment on `HP-tie` declares
`pidElementType=SHUTDOWN_VALVE`, preparation reports the segment ID, edge ID and conflicting
field and returns no process. Check the register against the drawing. A real valve needs its
own equipment record and an appropriate operating model. Even an open valve cannot be
represented by a continuation with a `NormalPosition` or `normalPosition` field.

These declarations are optional. A passive member can declare its own graph kind as
`physicalCategory`, and a pipe segment can also declare `LINE`. Only a line can declare the
`javaClass` of `neqsim.process.equipment.stream.Stream`. Supported `pidElementType` annotations
are `OFF_PAGE_CONNECTOR` on a boundary, `NOZZLE` on a nozzle and `SPEC_BREAK` or `INSULATION`
on a line or pipe segment. The latter two describe the drawing under the assumed negligible
losses. They supply neither a pressure drop nor a heat duty. Omit the role on a plain port.
Other declared roles require review before projection.

Inspect `result.getMetadata().getAsJsonObject("engineeringIntake")` on success. The
`materialPaths` entry keyed by `HP-tie` contains the ordered edge IDs, source reference and consumer.
A pressure indicator attached through `HAS_PORT` to a process tap that `MEASURES` the line appears
in `measurements` under its register ID with the value `HP.liquidOut`. It consumes no flow.
This records the measurement location only. Signal and energy coupling require separate qualification.

Run `SteadyMaterialProjectionTest` in the MCP server module for the complete examples. The tests compare
the two-sheet model at 2.5 kg/s with explicit canonical wiring and check gas, oil and water ports on
the three-phase case. The graph must already be merged and use explicit material roles. This method
does not pair raw off-page symbols, infer hydraulic losses, or infer controller actions.

#### Check registered valves before a steady run

Both registered preparation routes check each mapped asset against the actual builder result.
An optional `javaClass` is the fully qualified implementation name. A declared `physicalCategory`
of `VALVE` requires a throttling valve. Use these optional properties on the registered equipment
node for the normal operating case. The process JSON and case sheet stay unchanged.

| Register evidence | Interpretation in this steady profile |
| --- | --- |
| `pidElementType` | Supply the exact `PidElementType` name from the drawing. Only `CONTROL_VALVE` represents a specified letdown. |
| `NormalPosition` | If supplied, the position must be `Open` (case insensitive). The spelling `normalPosition` is also checked. Conflicting values block preparation. |
| No function or position supplied | Preserve the generic throttle. Do not infer a function, position or controller from a tag. |

For example, the synthetic `V-20` control valve maps to `letdown`. A feed at 4 MPa absolute
enters at 40 bara. Specifying 10 bara at the outlet fixes the pressure independently of valve
travel. Alternatively, a 2800 kPa loss leaves 12 bara. An actuator that fails closed may be
open in normal operation. A normally closed path cannot carry this steady feed.

Inspect `engineeringIntake.valveEvidence` by registered node ID and then runtime name.
The entry records the actual Java class and the checked function and position when declared.
Shutdown, isolation, check, blowdown and relief valves and rupture disks need a different
operating model. A standby branch outside the projected material path can have a documented
omission. A successful pressure calculation does not establish a controller response, valve
capacity, trip action or relief performance. See `SteadyRegisterEvidenceTest` for both routes.

## Complete executable example

This Java 17 example creates a controlled methane feed, evaluates normal and maximum absolute-pressure cases, and
retains the governing value without mutating the source process. Temperature is in K, pressure is absolute bara, and
mass flow is in kg/h.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.engineering.designcase.EngineeringCaseRunOptions;
import neqsim.process.engineering.designcase.EngineeringCaseRunReport;
import neqsim.process.engineering.designcase.EngineeringCaseRunner;
import neqsim.process.engineering.designcase.EngineeringCaseSet;
import neqsim.process.engineering.designcase.EngineeringDesignCase;
import neqsim.process.engineering.designcase.EngineeringDesignEnvelope;
import neqsim.process.engineering.designcase.EngineeringMetric;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

public final class DesignCaseEnvelopeExample {
  private static final Logger logger = LogManager.getLogger(DesignCaseEnvelopeExample.class);

  private DesignCaseEnvelopeExample() {}

  public static void main(String[] args) {
    SystemSrkEos fluid = new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("20-FEED-001", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    ProcessSystem sourceProcess = new ProcessSystem();
    sourceProcess.add(feed);
    sourceProcess.run();
    double sourcePressureBara = feed.getPressure("bara");

    EngineeringDesignCase normal = pressureCase(
        "CASE-NORMAL", "Normal production", EngineeringDesignCase.Type.NORMAL, 50.0, 10);
    EngineeringDesignCase maximum = pressureCase(
        "CASE-MAX", "Maximum production", EngineeringDesignCase.Type.MAXIMUM_PRODUCTION, 80.0, 20);

    EngineeringMetric pressure = EngineeringMetric.equipmentPressure("20-FEED-001")
        .setAcceptanceRange(null, Double.valueOf(90.0));
    EngineeringCaseSet caseSet = new EngineeringCaseSet("feed-pressure-envelope")
        .addCase(normal)
        .addCase(maximum)
        .addMetric(pressure);

    EngineeringCaseRunReport report = EngineeringCaseRunner.run(
        sourceProcess, caseSet, EngineeringCaseRunOptions.sequential());
    EngineeringDesignEnvelope.GoverningValue governing = report.getEnvelope()
        .getGoverningValues()
        .get("20-FEED-001.pressure");

    assert report.isComplete();
    assert report.isAccepted();
    assert governing != null;
    assert "CASE-MAX".equals(governing.getDesignCaseId());
    assert Math.abs(governing.getValue() - 80.0) < 1.0e-10;
    assert Math.abs(feed.getPressure("bara") - sourcePressureBara) < 1.0e-10;

    logger.info("governingCase={} governingPressure={} bara accepted={}",
        governing.getDesignCaseId(), governing.getValue(), report.isAccepted());
  }

  private static EngineeringDesignCase pressureCase(String id, String name,
      EngineeringDesignCase.Type type, final double pressureBara, int priority) {
    return new EngineeringDesignCase(id, name, type,
        new EngineeringDesignCase.Configurator() {
          private static final long serialVersionUID = 1000L;

          @Override
          public void configure(ProcessSystem process) {
            ((Stream) process.getUnit("20-FEED-001")).setPressure(pressureBara, "bara");
          }
        })
        .setCaseGroup("PRODUCTION")
        .setPriority(priority)
        .setApprovalStatus("REVIEW_REQUIRED")
        .addInput(new EngineeringDesignCase.Input(
            "feed pressure", pressureBara, "bara", "PROCESS-DESIGN-BASIS-REV-A"));
  }
}
```

The documentation regression compiles this exact fence with `-source 8 -target 8` and executes it with assertions
enabled. The example uses pressure only to make isolation and governing-case selection explicit; a real design basis
normally includes flow, composition, ambient, utilities, equipment limits, and credible accidental scenarios.
The exact example and the policy boundaries below are covered by
[EngineeringCaseRunnerTest](../../neqsim-process/src/test/java/neqsim/process/engineering/designcase/EngineeringCaseRunnerTest.java).

## Minimum controlled case definition

Every case should retain:

- stable `id`, name, type, and case group;
- whether it is required and enabled;
- case-specific input values with units;
- an evidence reference for each controlled input;
- approval or review status;
- priority and intended engineering use; and
- convergence and acceptance requirements.

Use the configurator only for the declared case change. The runner applies it to an isolated `ProcessSystem.copy()`;
it should not access or mutate the controlled source process through another reference.

The runner records `required` and approval metadata, but does not enforce them as execution or acceptance
gates. Priority controls case ordering, as described below. The example's `REVIEW_REQUIRED` cases can produce
`isAccepted() == true`: this is metric-limit
acceptance, not engineering approval. Review required-case coverage and approval separately before using an envelope
as a controlled design basis.

## Define metrics before running cases

An `EngineeringMetric` defines:

- a stable metric and subject identity;
- display name and unit;
- an extractor evaluated on each case copy;
- governing direction: `MAXIMUM`, `MINIMUM`, or `MAXIMUM_ABSOLUTE`; and
- optional lower and upper acceptance limits.

Built-in factories cover common process and rotating-equipment quantities, including:

- equipment pressure, temperature, inlet mass/volume flow, density, and pressure drop;
- compressor power, head, speed, efficiency, discharge temperature, and chart extrapolation;
- surge, stonewall, and anti-surge control-line margins;
- required recycle fraction and recycle-cooler duty; and
- pump power/NPSH and heater duty metrics where applicable.

Choose the direction from the engineering question. Maximum pressure can govern a pressure rating, minimum density can
govern a gas-velocity check, and minimum surge margin can govern compressor operability. A single generic maximum does
not describe all design limits.

## Execute isolated cases

`EngineeringCaseRunner` executes enabled cases on independent process copies. `EngineeringCaseRunOptions` controls
parallelism, whether convergence is required, and incomplete-result propagation. The default `RETURN_PARTIAL` policy
retains all available evidence. `THROW_WITH_PARTIAL_RESULT` raises an `EngineeringCaseExecutionException`; its
`getPartialReport()` preserves the same auditable case and metric findings. The report retains definition and result
fingerprints so a case-set change can be distinguished from a result change.

Convergence is required by default. With `requireConvergence(false)`, the runner deliberately admits evaluated values
even when `ProcessSystem.solved()` is false. In that mode, `DesignCaseResult.isConverged()` records satisfaction of the
configured policy, not independent evidence of physical convergence; a fully evaluated case can be `CALCULATED` and
its envelope can be accepted. Do not use this bypass to qualify an unsolved process for engineering design.

Case status remains explicit:

| Status | Meaning |
| --- | --- |
| `CALCULATED` | The configured convergence policy is satisfied and all declared metrics were evaluated |
| `CALCULATED_WITH_METRIC_FAILURES` | The convergence policy is satisfied, but only some metrics were evaluated |
| `CALCULATED_NOT_CONVERGED` | At least one metric value exists, but required process convergence was not reported |
| `FAILED` | Case execution failed, or all metric evaluations failed |
| `SKIPPED` | Case was disabled; its configurator and metrics were not executed |

Successful metrics from a partial case may still identify a candidate governing value, but the envelope remains
explicitly incomplete. Failed/non-converged cases and metrics with no governing value remain visible and must be
resolved before a complete report can be required.

The failure policy responds to an incomplete report, not to every omission or engineering-review concern.
`THROW_WITH_PARTIAL_RESULT` does not reject a complete but limit-violating report; check `isAccepted()` separately.

## Interpret the governing envelope

For every successfully evaluated metric, `EngineeringDesignEnvelope` selects the value according to its governing
direction and retains:

- metric identity, subject, name, and unit;
- governing case ID and case name;
- governing value;
- acceptance-limit status and margin; and
- case summary counts and violations.

The envelope is a selection result, not an approval. Review it for physical discontinuities, phase changes,
extrapolation, unexpected governing cases, and missing coverage.

Equal governing candidates retain the first case in `EngineeringCaseSet.getCases()` order: ascending numeric
priority, then lexicographic case ID, not insertion order or approval status. This also applies to equal absolute
magnitudes under `MAXIMUM_ABSOLUTE`. Sequential and parallel runs preserve the same selection order. Priority only
breaks equal-value ties; it does not override a more extreme metric value.

`isComplete()` means every configured metric has a governing value and no case is failed or partial. It does not mean
limits pass. `isAccepted()` is deliberately stricter: the envelope must be complete, every governing metric must have
at least one configured acceptance limit, and no evaluated case may violate a limit. Therefore an otherwise successful
envelope with unconfigured limits remains review-required rather than reporting a false acceptance.

A disabled required case is `SKIPPED`, not failed or partial. If another enabled case supplies every metric, that
omission does not prevent completeness or acceptance. If all cases are disabled, configured metrics have no governing
values and the report is incomplete. Conversely, an enabled case marked `required=false` still contributes failures
and limit violations: optional metadata does not remove it from the calculation. Check the required/enabled case
matrix separately; `isComplete()` alone is not a case-coverage certificate.

## Connect cases to the closed design loop

The process-to-engineering simulator repeatedly:

1. runs the controlled cases;
2. builds the governing envelope;
3. proposes sizes or ratings from that envelope;
4. applies selected values to an isolated design copy;
5. reruns the cases and constraints; and
6. stops only when physical variables and process results are stable.

If a selected pipe diameter, separator geometry, valve Cv, or exchanger area changes the process hydraulics, the old
envelope is stale. The rerun is what closes the engineering loop.

Within each iteration, declared module dependencies are evaluated as topological levels. A downstream module sees
upstream selections from that same iteration. Conflicting proposals for one state key are rejected unless every
proposer declares the same governing maximum or minimum rule; the loop never uses module list order as an implicit
engineering-selection rule.

## Case-coverage review

Use a case matrix to review equipment and metric coverage:

| Review question | Required evidence |
| --- | --- |
| Are all required cases present? | Case IDs, types, required/enabled state, and controlled basis |
| Did every required case converge? | Per-case process and unit run status, with convergence checking enabled |
| Did every metric evaluate? | Per-case metric status and units |
| Is the envelope complete? | No failed/partial case and no missing governing metric ID |
| Is the governing direction correct? | Engineering rationale for maximum/minimum/absolute selection |
| Are limits explicit and accepted? | Lower/upper limits, units, source, margin, and `isAccepted()` state |
| Are accidental cases modeled with adequate physics? | Dynamic/safety method, initial conditions, sequence, and credibility reference |
| Is the envelope still current? | Definition fingerprint, result fingerprint, process revision, and design-loop iteration |

## Common mistakes

- Treating normal operation as the only design case.
- Encoding several physical changes in a case without recording each input and source.
- Calling a steady-state perturbation startup, fire, trip, or blowdown.
- Selecting all governing quantities by maximum value.
- Ignoring failed cases when publishing a clean envelope.
- Treating skipped required cases, a convergence bypass, or unreviewed approval metadata as design approval.
- Applying selected dimensions to the controlled source model rather than an isolated design copy.
- Reusing an envelope after a geometry, method, composition, or design-basis revision.

## Related documentation

- [Engineering Guide](guide.md)
- [Engineering Simulator Foundations](../integration/engineering-simulator-foundations.md)
- [Process-to-Engineering Simulator](../integration/process-to-engineering-simulator.md)
- [Numerical Health and Engineering Closure](../integration/numerical-health-and-engineering-closure.md)
- [Complete Offshore Engineering Study](../integration/complete-offshore-process-engineering-study.md)
