---
title: "Engineering with NeqSim"
description: "Engineering workflows that convert NeqSim process models into governed design cases, equipment and discipline calculations, safety evidence, and review-ready deliverables."
keywords: "engineering, design cases, equipment sizing, discipline calculations, DEXPI, CFIHOS, engineering handover"
---

Engineering is a distinct NeqSim topic. Process simulation predicts how a modeled facility behaves. Engineering uses
those results to establish governing cases, select dimensions and ratings, verify constraints, document assumptions,
and prepare controlled deliverables for review and handover.

The software workflow for cases, iterative design, discipline calculations, safety evidence, coordinated packages,
qualification gates, and revision impact is implemented. Individual methods and results remain preliminary or
review-required unless the required project, vendor, independent-validation, safety-lifecycle, and authority evidence
has been supplied and accepted for the declared purpose.

## Start here

| Resource | Use it for |
| --- | --- |
| [Current Engineering Capabilities](current-capabilities.md) | The implemented APIs, discipline scope, qualification gates, deliverables, and lifecycle workflow available now |
| [Engineering Guide](guide.md) | A practical, gated path from a validated process model to a review-ready package |
| [Design Cases and Governing Envelopes](design-cases-and-envelopes.md) | Controlled case definitions, metrics, isolated execution, limits, and governing-value selection |
| [DEXPI Engineering Guide](dexpi-guide.md) | Selecting, generating, validating, and qualifying DEXPI Plant, Process, Proteus, and pyDEXPI exchanges |
| [System Control Diagrams](system-control-diagrams.md) | Shared SCD/P&ID/DEXPI tags, project-selected standard editions, explicit function templates and native SVG/PDF |
| [P&ID Quality and Standards Review](pid-quality-review.md) | Independent source/drawing review, deterministic package checks and controlled standards evidence |
| [Engineering Deliverables and Handover](deliverables-and-handover.md) | Coordinated packages, registers, DEXPI, CFIHOS, approvals, manifests, and revisions |
| [Engineering Simulator Foundations](../integration/engineering-simulator-foundations.md) | Core concepts: isolated cases, provenance, readiness, uncertainty, and verification |
| [Process-to-Engineering Simulator](../integration/process-to-engineering-simulator.md) | Closed-loop case execution, sizing, application of selected dimensions, reruns, and convergence |
| [Complete Offshore Engineering Study](../integration/complete-offshore-process-engineering-study.md) | A full-facility executed example with discipline calculations and handover artifacts |

## Engineering workflow

```mermaid
flowchart TD
    A["Validated process model"] --> B["Controlled design cases"]
    B --> C["Governing envelopes"]
    C --> D["Sizing and ratings"]
    D --> E["Hydraulic and dynamic reruns"]
    E --> F["Constraints and safety verification"]
    F --> G["Deliverables, review, and handover"]
```

The process model remains the physics source. Engineering calculations operate on isolated copies so selected design
variables can be applied and evaluated without mutating the original model. The resulting package retains its input
basis, governing case, method identity, units, warnings, uncertainty, constraints, and approval state.

## Core API map

| Purpose | Primary API |
| --- | --- |
| Governed project, design basis, standards, evidence, and approvals | `EngineeringProject`, `EngineeringDesignBasis`, `NorsokOffshoreEngineeringBuilder` |
| Executable cases and envelopes | `EngineeringDesignCase`, `EngineeringCaseRunner`, `EngineeringDesignEnvelope` |
| Closed process/design loop | `EngineeringDesignLoop`, `ProcessToEngineeringSimulator`, `ProcessToEngineeringDesignBuilder`, `EngineeringDesignModule` |
| Policy-driven discipline configuration | `EngineeringAutoConfigurationPolicy`, `EngineeringAutoConfigurator` |
| Typed discipline calculations | `EngineeringCalculationModule` and the calculation classes under `neqsim.process.engineering` |
| Canonical model and deliverables | `EngineeringGraph`, `EngineeringDeliverableCompiler` |
| Multi-area and shared-system execution | `ProcessModelEngineeringSimulator`, `EngineeringSharedSystemPolicy` |
| Controlled-pilot qualification | `ProductionVerticalSliceSimulator`, `ProductionVerticalSlicePreflight` |
| Production-readiness assessment | `EngineeringProductionReadinessAssessment`, `EngineeringProductionReadinessBasis` |
| Portable model package and revision impact | `NeqSimModelPackage`, `ModelChangeEvent`, `GeneralizedImpactAnalyzer` |

## Documentation by engineering activity

### Basis, cases, and convergence

| Topic | Documentation |
| --- | --- |
| Controlled case definitions and governing metrics | [Design Cases and Governing Envelopes](design-cases-and-envelopes.md) |
| Process design workflow | [Process Design Guide](../process/process_design_guide.md) |
| Explicit design framework and constraints | [Design Framework](../process/DESIGN_FRAMEWORK.md) |
| Isolated deterministic case execution | [Engineering Simulator Foundations](../integration/engineering-simulator-foundations.md) |
| Iterative sizing and process/design convergence | [Process-to-Engineering Simulator](../integration/process-to-engineering-simulator.md) |
| Numerical health and engineering closure | [Numerical Health and Engineering Closure](../integration/numerical-health-and-engineering-closure.md) |
| Current implementation and workflow selection | [Current Engineering Capabilities](current-capabilities.md) |

### Equipment and discipline engineering

| Discipline | Documentation |
| --- | --- |
| Equipment and mechanical | [Mechanical Design](../process/mechanical_design.md), [Design Standards](../process/mechanical_design_standards.md), [Equipment Datasheets](../process/equipment_datasheets.md) |
| Piping and pipelines | [Topside Piping Design](../process/topside_piping_design.md), [Pipeline Mechanical Design](../process/pipeline_mechanical_design.md), [Piping Route Builder](../process/piping_route_builder.md) |
| Valves and instruments | [Valve Mechanical Design](../process/ValveMechanicalDesign.md), [Instrument Design](../process/instrument-design.md) |
| Electrical and drivers | [Electrical Design](../process/electrical-design.md), [Motor Mechanical Design](../process/motor-mechanical-design.md) |
| Wells and subsea | [Well Mechanical Design](../process/well_mechanical_design.md), [SURF and Subsea Equipment](../process/SURF_SUBSEA_EQUIPMENT.md) |
| Utilities and energy | [Engineering Utilities](../process/engineering_utilities_v2.md), [Exergy Analysis](../process/exergy-analysis.md) |

### Safety and operability

Engineering cases and dimensions must be checked together with the facility's control and safeguarding response.
NeqSim provides calculation and evidence structures for relief, blowdown, flare, ESD, HIPPS, SIS, dynamic safe-state
verification, consequence analysis, and reliability. Scenario credibility, safeguards, SIL targets, and acceptance
remain controlled engineering decisions.

| Topic | Documentation |
| --- | --- |
| Safety systems | [Safety Documentation](../safety/) |
| Risk, reliability, and SIS integration | [Risk and Reliability](../risk/) |
| Governed scenario and design-loop integration | [Process-to-Engineering Simulator](../integration/process-to-engineering-simulator.md#safety-and-scenario-integration) |
| P&ID control and safeguarding synthesis | [P&ID Design Synthesis](../pid-design-synthesis.md) |
| HAZOP, LOPA, and draft SRS traceability | [HAZOP and LOPA to Draft SRS Handoff](../process/safety/hazop-lopa-srs-handoff.md) |
| NCS ESD/HIPPS verification | [NOG-070, SIL, and STS-0131 ESD](../safety/nog070_sil_sts0131_esd.md) |

### Deliverables, exchange, and handover

| Topic | Documentation |
| --- | --- |
| DEXPI workflow selection and qualification | [DEXPI Engineering Guide](dexpi-guide.md) |
| Package layers, issue workflow, and consumer checks | [Engineering Deliverables and Handover](deliverables-and-handover.md) |
| Canonical engineering graph and DEXPI | [DEXPI Engineering Generation](../integration/dexpi-engineering-generation.md) |
| End-to-end artifact and approval workflow | [Process Model to Engineering Workflow](../integration/process-to-engineering-workflow.md) |
| Controlled engineering data handover | [CFIHOS 2.0 Engineering Handover](../integration/cfihos-20-engineering-handover.md) |
| Controlled-pilot qualification | [Engineering Production Vertical Slice](../integration/engineering-production-vertical-slice.md) |
| Evidence and production readiness | [Process-to-Engineering Production Readiness](../integration/process-to-engineering-simulator.md#production-readiness-qualification), [Industrial Method Qualification](../integration/industrial-method-qualification.md) |

### Change management

#### Preserve asset identity across P&ID revisions

When the register supplies a persistent key, build one `EngineeringAssetIdentity` per asset. Use a stable source
namespace and the exact register key. Both are case-sensitive after trimming. Keep leading zeros. Calling
`toNode` captures the mapping in the node's register provenance and keeps the current tag in `externalKey`.
The graph key is independent of the tag, drawing revision, runtime name and equipment classification.

```java
EngineeringAssetIdentity asset = new EngineeringAssetIdentity("example", "001")
    .addOccurrence("P-02", "A", "42").addOccurrence("P-01", "B", "42")
    .bind("normal", "train/vessel").bind("normal", "train/drain");
EngineeringGraph original = new EngineeringGraph("demo", "01")
    .addNode(asset.toNode(EngineeringNode.Kind.EQUIPMENT, "V-101", "Inlet vessel"));
EngineeringGraph renamed = new EngineeringGraph("demo", "02")
    .addNode(asset.toNode(EngineeringNode.Kind.EQUIPMENT, "V-201", "Inlet vessel"));
Set<String> casesToReview = original.affectedDesignCaseIds(renamed);
```

This example uses `java.util.Set` and classes in `neqsim.process.engineering.model`. The comparison reports
one modified node and the case `normal`. The executable example is in `EngineeringAssetIdentityTest`.

- A drawing location consists of a sheet ID, sheet revision and local occurrence ID. Use project-qualified
  sheet IDs. Call `validateAssetOccurrences()` after assembly. Validation also runs during graph export and
  import. A single occurrence cannot identify two assets in the same namespace.
- Pass the case ID and a case-local, area-qualified object ID to `bind`. Use `assetsForRuntime` to find all
  contributors to a lumped object. These mappings are declarations. They do not resolve live process objects.
- Review both the previous and current case links when a connection moves or an object disappears.
  `affectedDesignCaseIds` reports explicit cases on impacted nodes. An empty set cannot establish that an
  unmapped process is unaffected. No simulation object is rebound automatically.
- Legacy graphs keep their original IDs and fingerprints. Assigning a register identity to a legacy node
  requires explicit migration of its edges and case references. Never infer a match from similar tags.
  Exchange identity-bearing snapshots with readers that understand the optional `assetIdentity` provenance
  field. An older reader that drops this field cannot reproduce the fingerprint.

#### Revision review

A design is not complete when the first package is generated. NeqSim can retain revision identity, represent a model
change as an event, traverse engineering dependencies, and identify calculations, documents, validations, and
approvals that have become stale.

Use `EngineeringCaseReview` when a changed segment, instrument or calculation has no direct case key.
For example, changing the bore of an east-train segment from 100 to 150 mm can affect the pressure
drop of its registered line. The west train can keep its previous result for review if the only
connection is shared drawing membership.

```java
// With the original and renamed graph above, no case sheets are in use.
EngineeringCaseReview review = EngineeringCaseReview.compare(
    original, renamed, java.util.List.of(), java.util.List.of());
System.out.println(review.getInvalidatedCaseIds());
System.out.println(review.getHeldCaseIds());
System.out.println(review.getRetainedCaseIds());
System.out.println(review.toJson());
```

Supply the complete old and proposed `EngineeringCaseSheet` collections when using overlays. Match
each target to its exact case-local runtime ID. Reordering rows preserves the result. Changes to a value,
unit, source revision, assumption or approval assertion invalidate the corresponding case. Comparison
uses the supplied value representation, so even equivalent unit conversions can trigger review.

The graph comparison seeds a breadth-first search across both revisions. Material, energy, signal,
measurement, protection and technical dependency links carry impact in both directions to account
for feedback and back pressure. A moved connection can therefore affect both trains. A shared
`CONTAINS` or `APPROVES` edge alone cannot carry impact. The traversal visits each reachable node
and edge a bounded number of times, in addition to graph comparison, sheet indexing and evidence sorting.

| Proposal | Reviewer action |
| --- | --- |
| Invalidated | Exclude stale results. Recalculate current cases and archive removed cases. |
| Held | Resolve missing bindings, attribute disconnected changes or calculate a new case. |
| Retained | Check that the register and input scope are complete before carrying results forward. |

`getReasons()` reports one affected node per connected component or the changed target and field.
Use `getGraphDiff()` for the full graph delta. An impacted component with no case link holds all
otherwise reusable cases. Missing links in a partially mapped component cannot be inferred.
This proposal leaves stored results, approved revisions and the canonical model untouched.

Before using a retained result, match the project and both revisions. Call
`bindings.assertCurrent(project, pid)` and `bindings.requireBindings(requiredTags)` on the
`PidSimulationBindings` for each study. See `EngineeringCaseReviewTest` for the two-train example.

### Comparing a separator study across revisions

A retained graph can hide a changed runtime setpoint. For one separator and one measured loop, capture
the original inputs **before** changing the process. Repeat on the proposed revision using its own
drawing and bindings. In this synthetic example the case register names the vessel, sensor, controller,
shutdown valve and relief valve by their exact simulation names.

```java
SeparatorStudyInputs original = SeparatorStudyInputs.capture(
    oldProject, oldPid, oldBindings, "vessel", "PT-1", "PIC-1", "SDV-1", "PSV-1");
SeparatorStudyInputs candidate = SeparatorStudyInputs.capture(
    newProject, newPid, newBindings, "vessel", "PT-1", "PIC-1", "SDV-1", "PSV-1");
List<String> dynamic = original.blockersFor(review, "west", candidate, SeparatorStudyInputs.Study.DYNAMIC);
```

| Input check | Additional evidence required in both revisions |
| --- | --- |
| STEADY | Matching project and revision pair, retained case and registered separator of the same class |
| DYNAMIC | Same orientation and explicitly supplied positive length and internal diameter in metres, active controller with the bound transmitter, same finite setpoint and engineering unit |
| SAFETY | Distinct shutdown and relief tags in the required roles with unchanged registered targets |

Each check includes the rows above it. Vessel dimensions determine the available inventory volume.
Automatic sizing can supply positive dimensions without evidence of installed geometry. Compare the
specified values exactly, including the unit string, because these are configuration changes.
For example, changing 50 to 49 bara requires dynamic and safety review even when the graph is unchanged.
An unbound PSV alone blocks only the safety check. Stale bindings reject capture.

An empty list means the compared inputs agree. Recapture after edits. Check process connectivity,
units, controller tuning, initial liquid level, protection logic and scenario performance independently.
This comparison neither runs a study nor changes approvals. See `SeparatorStudyInputsTest`.

| Topic | Documentation |
| --- | --- |
| Controlled change events | [Model Change Events](../process/model-change-events.md) |
| Dependency-derived impact scope | [Model Impact Analysis](../process/model-impact-analysis.md) |
| Portable integrity-protected model packages | [Process-to-Engineering Simulator](../integration/process-to-engineering-simulator.md#coordinated-package-outputs) |
| Revision-aware package generation | [Process Model to Engineering Workflow](../integration/process-to-engineering-workflow.md) |

## Executable learning path

1. Review [Current Engineering Capabilities](current-capabilities.md), then use the [Engineering Guide](guide.md) to choose
   the appropriate workflow and gates.
2. Run the focused [`process_to_engineering_simulator.ipynb`](https://github.com/equinor/neqsim/blob/master/examples/notebooks/process_to_engineering_simulator.ipynb)
   example for the closed design loop.
3. Run the
   [`complete_offshore_process_engineering_study.ipynb`](https://github.com/equinor/neqsim/blob/master/examples/notebooks/complete_offshore_process_engineering_study.ipynb)
   example to see a multi-discipline facility package.
4. Use the [Process Model to Engineering Workflow](../integration/process-to-engineering-workflow.md) when moving from a
   single `ProcessSystem` to governed multi-area delivery.
5. Run the
   [`engineering_production_qualification_workflow.ipynb`](https://github.com/equinor/neqsim/blob/master/examples/notebooks/engineering_production_qualification_workflow.ipynb)
   before claiming that preliminary results are qualified for a controlled engineering purpose.

## Engineering status boundary

NeqSim can calculate, organize, trace, and validate engineering evidence. It does not grant approval, make a HAZOP or
LOPA decision, replace vendor guarantees, perform independent verification, or declare a design fit for construction.
Production-readiness and handover contracts therefore fail closed when required evidence or accountable review is
missing.
