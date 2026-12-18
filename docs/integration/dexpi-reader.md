---
title: "DEXPI P&ID Import, Export and Visualization"
description: "Profile-specific DEXPI exchange for Proteus-compatible simulation scaffolds, native writers, controlled bindings, visualization, SIS, and HIPPS semantics."
keywords: "DEXPI, P&ID, piping and instrumentation diagram, XML import, XML export, ISO 10628, process flow diagram, PFD, SIS, HIPPS, safety function, visualization"
---

> New to the available exchange profiles? Start with the
> [DEXPI Engineering Guide](../engineering/dexpi-guide.md) to choose between Proteus compatibility, pyDEXPI rendering,
> native DEXPI 2.0 Plant/P&ID, native Process/PFD/BFD, and governed engineering-package workflows.

NeqSim provides several [DEXPI](https://dexpi.org/) exchange paths with distinct profiles
and qualification boundaries:

- **Proteus-compatible import and simulation scaffold** — `DexpiXmlReader` and
  `DexpiSimulationBuilder` parse the supported Proteus P&ID subset. The builder rejects native
  DEXPI 2.x `Model` documents; it is not a general native DEXPI-to-`ProcessSystem` importer.
- **Proteus-compatible export and round-trip** — `DexpiXmlWriter` writes the established
  Proteus body for compatible consumers, simulation enrichment, and pyDEXPI visualization.
- **Native DEXPI export** — dedicated 2.0 and 2.0.1 Plant/Process writers emit and assess the
  official object/property/reference representation. A Proteus header override is not native
  DEXPI conformance.
- **Controlled native 2.0.1 binding intake** — `Dexpi201DynamicBindingReader` accepts only an
  exact, conformant Plant profile together with revision-bound runtime-binding evidence.
- **Visualization** — auto-layout uses ISO 10628:2012 shapes, instruments, signal lines, drawing
  borders, stream tables, and symbol legends.

## Architecture overview

| Class | Purpose |
|-------|---------|
| `DexpiXmlReader` | Parses DEXPI XML into lightweight `DexpiProcessUnit` / `DexpiStream` objects |
| `DexpiXmlWriter` | Exports the Proteus-compatible P&ID profile with layout and simulation metadata |
| `DexpiLayoutEngine` | Computes auto-layout positions; renders graphical elements (shapes, lines, instruments, borders) |
| `DexpiShapeCatalog` | Generates `ShapeCatalogue` with 22 ISO 10628:2012 equipment shapes |
| `DexpiLayoutConfig` | Configurable layout parameters (spacing, fonts, colors, feature toggles) |
| `DexpiMetadata` | Shared constants for `GenericAttribute` names used by both reader and writer |
| `DexpiSimulationBuilder` | Builds a runnable scaffold from the supported Proteus profile; rejects native DEXPI 2.x `Model` files |
| `PidDrawingRecordsDexpiWriter` | Drawing records extracted from a P&ID sheet to Proteus DEXPI with the drawing geometry |
| `Dexpi201DynamicBindingReader` | Fail-closed native DEXPI 2.0.1 identity check and executable binding restore |
| `DexpiTopologyResolver` | Nozzle/connection graph, topological sort, cycle detection |
| `DexpiEquipmentFactory` | Converts DEXPI placeholders to real NeqSim equipment with sizing |
| `DexpiMappingLoader` | Thread-safe cached loader for equipment mapping `.properties` files |
| `DexpiStreamUtils` | Shared outlet-stream resolution for separators, splitters, two-port equipment |
| `DexpiRoundTripProfile` | Validates minimal metadata for reliable round-trip fidelity |
| `DexpiStream` | Lightweight piping segment with DEXPI class, line number, and fluid code |
| `DexpiProcessUnit` | Imported equipment with original DEXPI class and mapped `EquipmentEnum` |
| `DexpiInstrumentInfo` | Instrument metadata (tag, type, function letter) |
| `DexpiActuatingFunctionInfo` | Immutable source-order actuating-function identity, reference, and resolved-target provenance |
| `DexpiConnectionInfo` | Immutable source-order material-connection evidence and endpoint resolution |

---

## Importing DEXPI XML

The `DexpiXmlReader` converts DEXPI XML P&ID exports into `ProcessSystem` models. It recognises
major equipment (pumps, heat exchangers, tanks, control valves, reactors, compressors, inline
analysers) and imports piping segments as runnable `DexpiStream` units tagged with the source line
number.

### P&ID and SCD handoffs from STID or PDF sources

DEXPI XML is the preferred direct import path because it preserves equipment, nozzles, piping
segments, instruments, and signal-line structure in a machine-readable form. When the source is STID
metadata, a scanned P&ID, a PDF drawing, or a System Control Diagram (SCD), first normalize the
evidence outside the DEXPI reader instead of treating the drawing as a runnable model.

Use this separation of responsibility:

| Source evidence | Normalize to | NeqSim target |
|-----------------|--------------|---------------|
| STID tag and document metadata | equipment, document, instrument, relief, and control-loop candidates | `StidHazopDataSource`, `OperationalTagMap`, task evidence packs |
| P&ID drawing content | process nodes, material edges, valves, nozzles, drains, vents, and line numbers | `ProcessSystem`, `ProcessConnection`, `DexpiSimulationBuilder` input, or manual flowsheet setup |
| SCD / cause-and-effect content | initiators, logic, final elements, trips, permissives, and setpoints | measurement devices, controllers, `ProcessConnection.ConnectionType.SIGNAL`, operational scenarios |
| Historian or plant-data tag map | public logical tags bound to private historian tags and automation addresses | `OperationalTagMap` and `ProcessAutomation` |

The current NeqSim scope is therefore not CAD recognition. It is deterministic use of normalized
P&ID/SCD evidence once a document reader, OCR step, DEXPI converter, or STID connector has extracted
the relevant structure. This keeps engineering evidence traceable: unreviewed metadata can seed a
model scaffold, while controlled drawing content is required before line routing, interlocks,
setpoints, or safeguard credit are used in a calculation.

#### From a vector PDF P&ID to DEXPI

A CAD-exported (vector) PDF P&ID, for example a drawing downloaded from STID, can be turned into
DEXPI in two steps:

1. The community skill `neqsim-pid-pdf-to-dexpi` (Python, PyMuPDF) reads the sheet into
   `neqsim_pid_drawing_records.v1` records. These hold:
   - equipment outlines and tags, and nozzles with process roles;
   - off-page connectors with FROM/TO direction, both pentagons and drain/flare boxes;
   - traced pipe runs with their drawn centre lines, and pipe tees;
   - inline valves with their normal position and locking, flanges, reducers and blinds;
   - instrument bubbles and the operating data block printed on the sheet.

   It stitches several sheets through matching connectors and reads scanned sheets best-effort
   with OCR. It also writes a review overlay and checklist; a named reviewer approves the records
   through a corrections file.
2. `PidDrawingRecordsDexpiWriter` writes the records as a Proteus-profile DEXPI file. The file keeps
   the drawing geometry, so `DexpiXmlSvgRenderer` regenerates a P&ID that follows the source sheet.
   Valves, flanges, reducers and blinds become `PipingComponent` elements with `NormalPosition` and
   `LockingStatus`. The reviewer and review date are kept on the drawing. `DexpiSimulationBuilder`
   builds the file into a runnable flowsheet:
   - pipe runs to drains, flare, chemicals or sampling carry `NormalFlow=false` and are left out of
     the steady-state flowsheet, and so are runs through a normally closed valve;
   - a blind marked `NormalPosition=Open` passes flow;
   - an off-page connector linked on both sides (two stitched sheets) passes flow;
   - side streams entering through other connectors get their own feed with `addBoundaryFeed`.

```java
PidDrawingRecordsDexpiWriter.Result result =
    PidDrawingRecordsDexpiWriter.write(new File("drawing_records.json"), new File("sheet.dexpi.xml"));
ProcessSystem process = new DexpiSimulationBuilder(new File("sheet.dexpi.xml")).setFluidTemplate(fluid)
    .setFeedPressure(16.0, "barg").setFeedTemperature(55.0, "C").setFeedFlowRate(200000.0, "kg/hr")
    .addBoundaryFeed("CONDENSATE RETURN", null, 5000.0, "kg/hr", 16.0, "barg", 55.0, "C").build();
process.run();
String svg = DexpiXmlSvgRenderer.render(new File("sheet.dexpi.xml"));
```

`addBoundaryFeed` finds the connector by DEXPI id, then by label, continuation sheet or connector
reference (exact match first, then a unique substring). A `null` fluid uses the builder template.
When boundary feeds are set, the other inbound connectors carry the builder feed. The first one
gets it unchanged, and each further one gets a copy with a `DEXPI_BUILD_ADDITIONAL_FEED` warning.

The fluid and feed rates are not on a P&ID and must be supplied. The extracted topology is a draft
until a named reviewer approves it against the controlled drawing revision. Scanned sheets are read
with lower recall than vector PDFs. `PidDrawingRecordsDexpiWriterTest` covers this API, including
boundary feeds, inline fittings and normally closed valves.

The same records also feed instrumentation and safety studies; see `safety.py` in the community
skill. It builds a safeguard register from the drawing: trip initiators, shutdown valves along each
line, relief valves named on connectors, and flare and drain connections. The register is then tested
with the existing NeqSim safety models:
- `Detector` and `SafetyInstrumentedFunction` with voting, `ESDLogic` and `ESDValve` on a transient
  `ThreePhaseSeparator`, for blocked-outlet and loss-of-inlet trips;
- `DepressurizationSimulator` for blowdown, flare load and the minimum temperature against the design
  minimum on the sheet.

It also drafts a HAZOP preparation worksheet. Trip set points and cause-and-effect links are not on a
P&ID and are supplied from the C&E chart, or recorded as assumptions. For evidence-grade ESD tests
built from a C&E row, use [ESD dynamic testing](../safety/esd_testing_workflow.md).
Reviewer corrections are drawn on the regenerated P&ID as revision clouds with a revision table.

For SCD-like workflows, model the control content as live simulation objects rather than as a drawing
file: transmitters, controller devices, signal connections, alarm/trip schedules, and operational
scenarios. This matches the existing dynamic-simulation and operations APIs and allows the same
logical tag map to support field-data comparison, HAZOP preparation, and what-if valve or trip
studies.

```java
Path xmlFile = Paths.get("/path/to/dexpi.xml");
SystemSrkEos exampleFluid = new SystemSrkEos(298.15, 50.0);
exampleFluid.addComponent("methane", 0.9);
exampleFluid.addComponent("ethane", 0.1);
exampleFluid.setMixingRule(2);
exampleFluid.init(0);

Stream template = new Stream("feed", exampleFluid);
template.setFlowRate(1.0, "MSm3/day");
template.setPressure(50.0, "bara");
template.setTemperature(30.0, "C");

ProcessSystem process = DexpiXmlReader.read(xmlFile.toFile(), template);

DexpiProcessUnit feedPump = (DexpiProcessUnit) process.getUnit("P4711");
if (feedPump.getMappedEquipment() == EquipmentEnum.Pump) {
  // handle pump metadata
}
```

### Structured supported-subset diagnostics

Use `readWithDiagnostics(...)` when an import must retain machine-readable evidence for source
objects that the reader cannot reconstruct. The returned process is built by the same Java parser
as `read(...)`; the additional report lists skipped objects in deterministic source-document order.

```java
DexpiXmlReader.ImportResult result =
    DexpiXmlReader.readWithDiagnostics(xmlFile.toFile(), template);
ProcessSystem process = result.getProcessSystem();
List<DexpiInstrumentInfo> instruments = result.getInstruments();
List<DexpiInstrumentationLoopInfo> instrumentationLoops = result.getInstrumentationLoops();
List<DexpiActuatingFunctionInfo> actuatingFunctions = result.getActuatingFunctions();
List<DexpiInformationFlowInfo> informationFlows = result.getInformationFlows();
List<DexpiConnectionInfo> connections = result.getConnections();

for (DexpiXmlReader.ImportDiagnostic diagnostic : result.getDiagnostics()) {
  System.out.printf("%s %s %s%n",
      diagnostic.getSeverity(), diagnostic.getCode(), diagnostic.getElementId());
}

String evidenceJson = result.toJson();
```

The JSON uses the stable report schema `neqsim_dexpi_proteus_import.v1` and records the exact
source ID, component class, XML element name, severity, and diagnostic code for every unsupported
or unclassified equipment or piping-component object. Warnings describe honest supported-subset
loss; malformed XML and parser failures still raise `DexpiXmlReaderException`. Existing `read(...)`
and `load(...)` calls keep their previous behavior and logging.

Piping-network diagnostics also distinguish source-backed values from reconstruction aids. Calling
`readWithDiagnostics(...)` without a template records `DEXPI_IMPORT_DEFAULT_TEMPLATE_USED`, because
the compatibility reader supplies a synthetic methane/ethane fluid and operating state. For every
segment, the report identifies operating values retained from the template, invalid source numbers,
and source numbers whose units had to use the documented default. Missing identity, component class,
line number, service/fluid code, nominal-size representation, piping class, and insulation are
reported separately. In particular, the reader never converts hydraulic bore into DN, NPS, or
schedule; absent nominal size remains an explicit source-data gap.

The same import now returns the source instrumentation inventory parsed from that one XML document.
These `DexpiInstrumentInfo` objects are metadata records, not live controllers or transmitters.
Instrumentation diagnostics report missing identity and function metadata, explicitly missing or
unresolved sensing attachments, unresolved loop membership, incomplete measuring-line and signal
source/target references, missing signal medium, and incomplete final-element or actuation-location
evidence. Valid source references resolve against the complete non-catalogue document identity set,
including equipment nozzles and actuating functions. The reader never promotes measurement-only or
incomplete source content into closed-loop control intent.

`DexpiXmlReader.readInstruments(...)` also reads native DEXPI 2.0.1 Plant
`Object` records typed as `ProcessInstrumentationFunction` or
`ProcessSafetyFunction`. It retains the exact native function number as the tag,
splits an alphabetic ISA-style prefix only for convenient category/function
metadata, and reads a nested native actuating-function number when present. It
does not infer loop membership, safety credit or executable control intent. This
is a bounded instrument-inventory intake path: the existing runnable equipment,
piping and topology reconstruction remains the documented Proteus-compatible
supported subset, not a claim of full native DEXPI 2.0.1 process-model import.

For native 2.0.1 `Object` records, the same structured import now retains the relationships emitted
by the NeqSim controlled profile. `ProcessSignalGeneratingFunction/SensingLocation` becomes resolved
measuring evidence, `SignalLineFunction/Source/Target` becomes exact source-target evidence, and
`ActuatingFunction/Systems/OperatedValveReference/Valve` becomes exact final-element evidence. The
records preserve native IDs and owning function tags; they do not invent a controller, process
attachment, actuator, fail action, or safeguard classification.

### Executable native DEXPI 2.0.1 binding intake

Use `Dexpi201DynamicBindingReader` when a controlled native 2.0.1 P&ID, governed engineering model,
and the companion `neqsim_pid_simulation_bindings.v1` artifact must be restored for a dynamic test.
The DEXPI file proves the drawing-side identities and relationships. The binding artifact proves the
explicit runtime names, Java types, project revision, P&ID fingerprint, and executable-topology
fingerprint. Neither artifact is silently substituted for the other.

```java
Dexpi201DynamicBindingReader.Result intake =
    Dexpi201DynamicBindingReader.read(
        Paths.get("plant-pid.dexpi.xml"),
        engineeringProject,
        pidDesignModel,
        Files.readString(Paths.get("pid-simulation-bindings.json")));

PidSimulationSession session = new PidSimulationSession(
    engineeringProject, pidDesignModel, intake.getBindings());
DynamicSafetyScenarioResult result = session.runDynamicScenario(
    scenario, Collections.singletonList("SDV-101"));
```

The intake accepts only the exact DEXPI 2.0.1 Plant profile and a conformant file. It then requires
one exact native function for each bound measurement/controller, a resolved sensing location for
each bound measurement, one exact physical object for each bound runtime equipment name, and an
exact actuation-to-final-element relationship for each bound operated valve. Every functional
connection declared by the governed P&ID must appear as the same native source-target tag pair.
Duplicate, missing, unresolved, type-incompatible, stale-revision, stale-P&ID, or stale-runtime
identities fail before a scenario can run.

This path deliberately does not reconstruct an arbitrary third-party process model from a drawing,
and it does not infer controller tuning, ranges, setpoints, alarm/trip limits, valve fail state, SIL,
voting, thermodynamic state, or missing geometry. Those remain explicit model inputs and reviewed
engineering decisions. `DexpiSimulationBuilder` remains a compatibility/scaffolding path; its
category-based auto-instrument renaming is not the production binding contract.

### Governed professional-package intake and semantic comparison

`ProfessionalPidPackageReader.read(project, packageDirectory)` reopens the complete professional
package rather than asking each caller to coordinate the four intake steps manually. It first verifies
the SHA-256 and size of every `package-manifest.json` entry and rejects missing, changed, duplicate,
path-escaping or unlisted files. It then restores `pid-design-model.json`, verifies
`pid-simulation-bindings.json` against the caller-restored executable project, assesses the exact
`plant.dexpi.xml`, and retains both the supported-subset import diagnostics and the native tag/signal/
actuation verification evidence.

The ordinary `read(...)` path is evidence-preserving: an incomplete native proposal projection or
unsupported import remains a stable package-level diagnostic and sets `hasImportLosses()`. Use
`readStrict(...)` only when that supported intake must fail closed on every such diagnostic. The
reader never treats an intact package manifest as semantic equivalence.

After exporting the restored canonical model and bindings to a new directory,
`ProfessionalPidPackageReader.compare(first, second)` compares the canonical P&ID, revision-bound
bindings, verified native relationships and supported import evidence. It returns `EQUIVALENT` only
when those supported semantics match and neither intake reports a loss. Byte-level DEXPI and package
manifest fingerprints remain separate evidence. Unknown or unsupported source content is not silently
promoted to a round-trip pass.

This controlled package path is bidirectional for the documented NeqSim professional-package subset.
It is not arbitrary vendor DEXPI-to-process reconstruction and does not preserve unknown external
extensions that the supported reader cannot represent. Those remain explicit diagnostics and require
an owning #2899/#1332 semantic extension before qualification.

`ImportResult.getActuatingFunctions()` exposes source-ordered `ActuatingFunction` and
`ActuatingElectricalFunction` occurrences as immutable `DexpiActuatingFunctionInfo` records. Each
record retains the explicit source kind, ID, component class, function number, enclosing
`ProcessInstrumentationFunction` identity, `FinalControlElementID`, and `is located in` identity,
together with resolution flags and resolved XML element names. For each resolved final-element and
location target, it also preserves the source object's explicit `ComponentClass`, `ComponentName`,
and `TagName`; absent source metadata remains an empty string. Missing and unresolved references
remain visible without invented target metadata. The API does not classify final-element type,
infer control intent, identify a safeguard or SIS function, or alter live simulation topology.

`ImportResult.getInformationFlows()` exposes the corresponding source-ordered
`MeasuringLineFunction` and `SignalLineFunction` evidence as immutable
`DexpiInformationFlowInfo` records. Each record retains its source ID and component class, logical
start and end IDs, whether those references resolve, and their resolved XML element names. For each
resolved logical source, logical target, and process attachment, the record also preserves the source
object's explicit `ComponentClass`, `ComponentName`, and `TagName`; absent source metadata and
unresolved references remain empty strings without invented values. Measuring lines additionally
retain explicit attachment identity and resolution; signal lines retain the source
`SignalConveyingTypeSpecialization`. Missing and unresolved references remain present beside the
diagnostics, so Java and JPype callers do not need to reparse XML or invent endpoints. These records
do not create live transmitters or controllers, infer control-loop intent, verify a loop, or classify
safety-instrumented or safeguard functions.

`ImportResult.getInstrumentationLoops()` exposes each source
`InstrumentationLoopFunction` as an immutable, source-ordered
`DexpiInstrumentationLoopInfo`. The record retains the loop ID, component class, explicit loop
number, and every direct `is a collection including` occurrence in source order. Membership
evidence preserves duplicate, blank, and unresolved references together with resolution status and
the resolved XML element name. For each resolved member, it also preserves the source object's
explicit `ComponentClass`, `ComponentName`, and `TagName`; absent source metadata and unresolved
references remain empty strings without invented values. It does not infer control intent, verify
functional completeness, construct executable control topology, or classify SIS or safeguard
functions.

The same result also preserves every source `Connection` in document order, including parallel
connections between the same endpoints. Each immutable `DexpiConnectionInfo` retains the owning
piping-network segment identity and its explicit `ComponentClass`, `ComponentName`, and
`TagName`, plus `FromID` and `ToID` direction, the resolved endpoint element names, resolution
status, and each resolved endpoint object's own explicit `ComponentClass`, `ComponentName`, and
`TagName`. Endpoint metadata is kept separate from segment and owner metadata; absent or unresolved
values remain empty without fallback or invented values. Missing source IDs receive deterministic
evidence-only identities; missing, duplicate, self-referential, or unresolved source references
remain explicit diagnostics. This inventory does not derive segment metadata, infer connectivity, or
rewire the returned `ProcessSystem`.

For resolved nozzle endpoints, the same record exposes only explicit source ownership: the nearest
ancestor `Equipment` or `PipingComponent` identity and XML element name. Direct equipment or
piping-component endpoints own themselves. For each resolved owner, the connection occurrence also
preserves the owner's explicit `ComponentClass`, `ComponentName`, and `TagName`; absent source
metadata remains an empty string. Orphaned nozzles and owner elements without source IDs remain
deterministic warnings; unresolved owners receive no invented metadata. The reader does not derive
ownership or owner metadata from coordinates, endpoint tags, stream order, simulation state, or
class heuristics.

`ImportResult.getConnectionEndpoints()` provides a distinct endpoint inventory in first-reference
order. Each immutable `DexpiConnectionEndpointInfo` separately records the resolved XML element
name, the endpoint object's own explicit `ComponentClass`, `ComponentName`, and `TagName`, its
explicit owner identity and XML element name, and the owner's explicit class, name, and tag. A direct
equipment or piping-component endpoint may therefore carry the same source values in both roles, but
the reader never copies or infers one role from the other. Incoming and outgoing connection-evidence
IDs remain in source order, and counts retain every occurrence, including parallel connections. Blank
endpoint references remain findings and are omitted from this keyed inventory; unresolved non-empty
IDs remain visible with empty endpoint and owner provenance.

`getIncidenceRole()` classifies only this directed source evidence: zero incoming and one outgoing
is `SOURCE`; one incoming and zero outgoing is `SINK`; one of each is `PASS_THROUGH`; one
incoming and multiple outgoing is `SPLIT`; multiple incoming and one outgoing is `MERGE`; and
all remaining non-empty patterns are `COMPLEX`. `isPotentialMultiConnectionNode()` reports
whether either directed side has multiple occurrences. These values help reviewers locate topology
that needs engineering interpretation. They do not prove hydraulic continuity, identify a physical
branch or fitting, create live process connectivity, or establish process intent.

`ImportResult.getConnectionComponents()` groups non-empty endpoint identities by weak connectivity
through explicit material-connection references. Components are ordered by their first endpoint;
their endpoint IDs retain first-reference order and their connection-evidence IDs retain source
order, including parallel occurrences. `getEndpoints()` exposes the corresponding complete immutable
`DexpiConnectionEndpointInfo` records in first-reference order, and `getConnections()` exposes
the complete immutable `DexpiConnectionInfo` occurrences in source order. Reader-produced records
therefore keep endpoint resolution, incidence, explicit endpoint and owner provenance, segment
provenance, direction, one-sided references, and parallel occurrences available locally without a
join against the global inventories. `hasCompleteEvidence()` distinguishes this projection from
legacy values created with the older constructor; legacy object lists are empty while all existing
identity and subset evidence remains unchanged. Each immutable `DexpiConnectionComponentInfo` also
lists source, sink, potential multi-connection, and unresolved endpoints from the endpoint evidence.
A connection with one non-empty endpoint remains visible as a singleton component. A connection
with two blank endpoint references remains diagnostic evidence and is not assigned invented nodes.
This grouping is a document-review aid, not proof that the grouped references form a hydraulically
continuous line or executable process network.

`ImportResult.getConnectionCycles()` exposes cyclic strongly connected groups in the directed graph
of explicit non-empty material-connection endpoint references. A group is reported when it has more
than one endpoint, or when a singleton endpoint has an explicit self-reference. Cycle groups are
ordered by their first endpoint; endpoint IDs retain first-reference order and internal connection
IDs retain source order, including parallel occurrences. `getEndpoints()` exposes the corresponding
immutable `DexpiConnectionEndpointInfo` records in first-reference order, including incidence role,
resolution state, resolved XML element name, and Equipment/PipingComponent ownership. This lets Java
and JPype reviewers inspect complete cycle-local endpoint evidence without joining against the global
endpoint inventory. `getConnections()` exposes the corresponding immutable
`DexpiConnectionInfo` records in the same order, including source connection and owning
`PipingNetworkSegment` identities, endpoint resolution, resolved element names, and explicit
Equipment/PipingComponent ownership. Each immutable `DexpiConnectionCycleInfo` retains its owning
weak connection-component ID and, for reader-produced values, exposes the exact complete immutable
`DexpiConnectionComponentInfo` from the global component inventory through
`getConnectionComponent()`. This keeps the component's endpoint, connection, incidence, resolution,
and provenance evidence local to the cycle without copying or re-resolving it.
`hasConnectionComponentEvidence()` distinguishes that projection from legacy values constructed
through the older overloads; their getter returns `null` while the component ID and all existing
cycle evidence remain unchanged. The cycle also keeps unresolved endpoint IDs visible and separately
lists source-ordered connection occurrences entering and leaving the cyclic group. Boundary lists preserve parallel
references and exclude connections whose source or target identity is blank.
`getBoundaryConnections()` additionally preserves the overall source order
across incoming and outgoing occurrences. Each immutable `DexpiConnectionCycleBoundaryInfo` records
the connection evidence ID, original source connection ID, owning `PipingNetworkSegment` ID,
direction relative to the cyclic group, explicit internal and external endpoint identities, whether
each endpoint resolves, and the resolved endpoint element and Equipment/PipingComponent owner
identities already present in the endpoint inventory. Reader-produced records also expose the
complete immutable source objects through `getConnection()`, `getInternalEndpoint()`, and
`getExternalEndpoint()`. Java and JPype callers can therefore inspect connection direction,
endpoint resolution and ownership, full source-ordered incidence lists, and incidence roles locally;
`hasCompleteEvidence()` distinguishes that projection from legacy values built with the older
constructors. Legacy object getters return `null` while their existing scalar evidence remains
unchanged. Missing source, segment, endpoint, or owner evidence remains an empty field. This avoids
joining separate inventories or inferring boundary orientation, provenance, or ownership while
retaining parallel and unresolved source evidence. It does not identify a hydraulic recycle,
enumerate elementary paths, assert convergence behavior, repair or rewire topology, or establish
process intent.

`ImportResult.getConnectionCycleTransitions()` provides a global source-ordered inventory of
connection occurrences crossing directed-cycle boundaries. Each immutable
`DexpiConnectionCycleTransitionInfo` contains the complete `DexpiConnectionInfo`, complete
from/to `DexpiConnectionEndpointInfo` records, optional from/to cycle IDs, and an `ENTERING`,
`LEAVING`, or `BETWEEN_CYCLES` classification. Reader-produced values also expose the exact
immutable cycle objects from `ImportResult.getConnectionCycles()` through `getFromCycle()` and
`getToCycle()`. They also expose the exact boundary objects already present in those cycles through
`getFromCycleBoundary()` and `getToCycleBoundary()`, and the exact immutable owning
`DexpiConnectionComponentInfo` objects through `getFromCycleComponent()` and
`getToCycleComponent()`. An entering transition carries only the target cycle's component and
`INCOMING` boundary, a leaving transition carries only the source cycle's component and
`OUTGOING` boundary, and a between-cycle transition carries both component and boundary pairs.
Corresponding evidence markers distinguish this reader projection from values created with the
ID-only legacy constructor, whose cycle, component, and boundary object getters return `null`
while scalar cycle IDs remain unchanged. A connection from one cyclic strongly connected group to
another appears once with both cycle IDs, both complete cycle objects, both exact owning components,
and both directional boundary objects; callers do not need to scan or join the cycle or component
inventories. Parallel occurrences remain distinct, unresolved non-empty endpoints
remain visible, and connections with a blank endpoint stay in the global connection and diagnostic
evidence because a transition cannot assign them to a cycle. `toJson()` includes the cycle- and
boundary-evidence markers and nested from/to cycle and boundary objects when present. This
exact-once inventory remains source-reference evidence only; it does not prove hydraulic continuity,
identify a physical recycle, enumerate paths, or alter simulation topology.

`toJson()` includes `instrumentCount`, `instrumentationLoopCount`,
`actuatingFunctionCount`, `informationFlowCount`, `connectionCount`,
`connectionEndpointCount`, `connectionComponentCount`, `connectionCycleCount`,
`connectionCycleTransitionCount`, and the ordered instrumentation-loop, actuating-function, information-flow, connection, endpoint,
component, directed-cycle, and cycle-transition inventories, including reference resolution,
incidence roles, review subsets, complete component- and cycle-local endpoint and connection
occurrences, explicit cycle-boundary occurrences, and exact-once transitions with nested connection, endpoint,
cycle, exact owning-component, and directional boundary evidence, alongside the process-unit count and findings. Python callers through JPype use the same
`ImportResult.getInstruments()`, `ImportResult.getInstrumentationLoops()`,
`ImportResult.getActuatingFunctions()`, `ImportResult.getInformationFlows()`,
`ImportResult.getConnections()`, `ImportResult.getConnectionEndpoints()`,
`ImportResult.getConnectionComponents()`, `ImportResult.getConnectionCycles()`, and
`ImportResult.getConnectionCycleTransitions()` getters; there is no separate Python reconstruction
model.

`INFO` entries carry provenance and do not make `hasLosses()` true by themselves. `WARNING` and
`ERROR` entries do. The diagnostic sequence and JSON are deterministic for the same XML and template.
The report schema is experimental: consumers should key on stable diagnostic codes rather than list
positions as additional supported-subset checks are added.

This evidence applies to NeqSim's Proteus-compatible DEXPI Plant/P&ID 4.1.1 supported subset. It is
not proof of full semantic or graphical round-trip equivalence, native DEXPI 2.0 support, DEXPI
certification, standards conformance, or engineering approval.

Each imported equipment item is represented as a lightweight `DexpiProcessUnit` that records the
original DEXPI class, mapped `EquipmentEnum` category, and contextual information (line numbers,
fluid codes). Piping segments become `DexpiStream` objects that clone pressure, temperature, and
flow settings from the template stream.

### Metadata conventions

Both the reader and writer share `DexpiMetadata` constants that describe the recommended generic
attributes for DEXPI exchanges. Equipment exports include tag names, line numbers, and fluid codes.
Piping segments carry segment numbers, nominal-diameter representations, piping-class and
insulation codes, and operating pressure/temperature/flow triples with explicit unit annotations.
The reader preserves these values on `DexpiStream`; it does not derive them from hydraulic inside
diameter. Query `DexpiMetadata.recommendedStreamAttributes()` and
`DexpiMetadata.recommendedEquipmentAttributes()` for the minimal metadata sets guaranteed by NeqSim.

---

## Exporting to DEXPI XML

The `DexpiXmlWriter` serializes any `ProcessSystem` into a DEXPI XML document with professional
P&ID visualization. The writer produces valid DEXPI XML with proper namespace declarations.

### Basic export

```java
// Build and run a process
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(separator);
process.add(compressor);
process.run();

// Export with auto-layout
DexpiXmlWriter.write(process, new File("output.xml"));
```

### NeqSim-native SVG rendering

`DexpiXmlSvgRenderer` renders the geometry in a Proteus-compatible DEXPI Plant/P&ID exchange
directly to SVG. It resolves each equipment, valve, nozzle, off-page connector, and instrument
instance against the document's `ShapeCatalogue`, and preserves process, signal, utility, label,
stream-table, drawing-border, and title-block primitives. The SVG is therefore a view of the DEXPI
document rather than a separately reconstructed process diagram.

```java
File dexpi = new File("plant.xml");
File svg = new File("plant.svg");

DexpiXmlWriter.write(process, dexpi);
DexpiXmlSvgRenderer.render(dexpi, svg);
```

For automated drawing-quality gates, assess the same Proteus-compatible exchange before publishing
the SVG:

```java
DexpiVisualQualityAssessment.Report visualReport =
    DexpiVisualQualityAssessment.assess(dexpi);
Files.write(
    new File("plant.visual-quality.json").toPath(),
    visualReport.toJson().getBytes(StandardCharsets.UTF_8)
);
if (visualReport.hasErrors()) {
  throw new IllegalStateException(visualReport.toJson());
}
```

The report records the exact `PlantInformation/@SchemaVersion`, drawing extent, source and SVG
primitive counts, catalogue-instance coverage, positioned-coordinate bounds, text-height risks,
duplicate identities, and the deterministic SVG SHA-256. Errors identify geometry that cannot be
rendered faithfully; warnings identify visible review risks. The assessment is a software quality
gate, not an ISO-conformance, DEXPI-certification, engineering-approval, or
fitness-for-construction decision.

The renderer is self-contained Java and does not require Graphviz or pyDEXPI. Generated title
blocks are marked `PROPOSAL`, and their initial revision is `Engineering Proposal`; a controlled
owner status and accountable review are required before a drawing can be issued for design or
construction. Use an independent DEXPI consumer as an interoperability check when qualifying an
exchange for a project handoff.

An intentionally unconfigured `new Stream("spare")` may remain registered in the `ProcessSystem`.
Its `run(UUID)` call completes as an inactive topology placeholder without inventing a fluid state,
and the DEXPI writers and renderer ignore unsupported empty geometry while preserving the connected
process. Equipment that consumes the placeholder still requires a real thermodynamic inlet before it
can run.

### Layout and visualization features

The export path applies NeqSim's built-in auto-layout and visualization defaults: equipment tag
labels, nozzles, routed connection lines, service labels, flow arrows, stream tables, battery-limit
connectors, symbol legends, and equipment bar labels when simulation data is available. `DexpiLayoutConfig`
collects the tunable layout fields used by the DEXPI layout workstream; check the writer API before
using custom layout configuration from application code, because the stable public export calls are the
`write(...)`, `writeForPyDexpi(...)`, and `writeSheets(...)` overloads shown below.

### Exporting a multi-area ProcessModel

A whole `ProcessModel` (several process areas) can be exported in a single call. All areas are
flattened into one drawing; equipment is added by object identity so a stream shared between two
areas is registered once, and genuine name collisions are skipped with a logged warning.

```java
ProcessModel plant = new ProcessModel();
plant.add("Inlet", inletArea);
plant.add("Compression", compressionArea);

// One call writes a single combined P&ID for the whole plant
DexpiXmlWriter.write(plant, new File("plant.xml"));

// Or split into one DEXPI sheet per area
List<File> sheets = DexpiXmlWriter.writeSheets(plant, new File("sheets"));
```

### pyDEXPI-friendly export (namespace omitted)

[pyDEXPI](https://github.com/process-intelligence-research/pyDEXPI) and other Proteus readers that
perform *unqualified* tag look-ups cannot resolve elements when the default
`xmlns="http://sandbox.dexpi.org/xml"` namespace is present. Use `writeForPyDexpi` (or the
`DexpiDiagramBridge.exportForPyDexpi` convenience method) to write content-identical XML with the
default namespace omitted while preserving the `OriginatingSystem*` `PlantInformation` metadata that
Proteus loaders expect, so the file loads directly without a namespace-stripping pre-pass.

```java
// Java — writer
DexpiXmlWriter.writeForPyDexpi(process, new File("plant.pydexpi.xml"));

// Java — diagram bridge convenience
DexpiDiagramBridge.exportForPyDexpi(process, Paths.get("plant.pydexpi.xml"));
```

The `examples/notebooks/professional_process_flow_diagrams.ipynb` notebook wraps this in a reusable
`render_dexpi_pid(process, name)` helper that exports the DEXPI file and renders genuine ISA-5.1
symbols via `pydexpi.loaders.svg_loader.DrawDiagram`, degrading gracefully when pyDEXPI is absent.

The same notebook also shows the **most compact recipe** — a P&ID figure in four working lines
(export → load → draw → display):

```python
from pydexpi.loaders.svg_loader import DrawDiagram
from IPython.display import SVG, display

DexpiDiagramBridge.exportForPyDexpi(process, JPaths.get("compact.dexpi.xml"))
model = ProteusSerializer().load(out_dir, "compact.dexpi.xml")
DrawDiagram(model.diagram, padding=5.0, pretty=True).save_svg("compact", str(out_dir))
display(SVG(filename=str(out_dir / "compact.svg")))
```

For a standalone, importable end-to-end pipeline (NeqSim build → DEXPI export → pyDEXPI render),
see [`examples/neqsim/render_neqsim_dexpi_with_pydexpi.py`](https://github.com/equinor/neqsim/blob/master/examples/neqsim/render_neqsim_dexpi_with_pydexpi.py).
Its `build_process`, `export_dexpi`, and `render` functions can be imported directly into a notebook
or run as a script via `python render_neqsim_dexpi_with_pydexpi.py`. The example uses
`writeForPyDexpi`, so it no longer needs a separate namespace-stripping compatibility pass.

### Round-trip (import, simulate, re-export)

```java
Stream templateStream = new Stream("feed", fluid);
templateStream.setFlowRate(1.0, "MSm3/day");
templateStream.setPressure(50.0, "bara");
templateStream.setTemperature(30.0, "C");

DexpiXmlWriter.roundTrip(
    new File("input_pid.xml"),
    new File("output_with_results.xml"),
    templateStream);
```

### XML namespace compliance

The writer produces namespace-aware DEXPI XML:

- Root `PlantModel` element includes `xmlns` (DEXPI namespace), `xmlns:xsi`, and `xsi:schemaLocation`
- Document factory is configured with `setNamespaceAware(true)`
- Equipment elements carry `ComponentClassURI` attributes mapped to RDL (Reference Data Library) URIs

For consumers that require *unqualified* tag look-ups (such as pyDEXPI), use
`writeForPyDexpi` / `DexpiDiagramBridge.exportForPyDexpi`, which emit the same content with the
default `xmlns` omitted (see *pyDEXPI-friendly export* above).

### Proteus compatibility and native DEXPI 2.0

`DexpiXmlWriter.write(...)`, `writeForPyDexpi(...)`, and `writeSheets(...)` retain the established
Proteus 4.1.1 path for compatible tools. Do not obtain native DEXPI 2.0 by changing only a Proteus
header: DEXPI 2.0 uses a different object/property/reference serialization with a `Model` root.

Use the native writers for the official DEXPI 2.0 information models:

```java
// Plant model: P&ID equipment, piping, instrumentation, safeguards, and diagrams
Dexpi20ConformanceAssessment.Report plantReport =
    Dexpi20XmlWriter.writeAndAssess(process, new File("plant.dexpi.xml"));

// Process model: PFD/BFD process steps, material ports, streams, and state quantities
Dexpi20ConformanceAssessment.Report processReport =
    Dexpi20ProcessModelWriter.writeAndAssess(process, new File("process.dexpi.xml"));
```

Both writers emit the official DEXPI XML structure, import the versioned `Core`, `Plant`, or
`Process` model at `https://data.dexpi.org/models/2.0.0/`, validate against the bundled official
V2.0.0 XSD, and run reference and supported-profile semantic checks. See
[DEXPI 2.0 native exchange and conformance](dexpi-20-conformance.md) for exact scope, mappings, and
qualification requirements.

### SIS and HIPPS semantics in Proteus-compatible exports

The `DexpiXmlWriter` path preserves configured safeguarding semantics in its Proteus-compatible plant-model body:

| Source model or tag | Exported semantics |
|---|---|
| `PSHH`, `PAHH`, `LSHH`, `TSHH`, or `FSL` instrument tag | `GenericAttributes Set="SystemAssignment"` containing `ControlSystem=SIS`; an ordinary process transmitter remains DCS |
| Existing shutdown identifiers such as `XV`, `SD`, `ZS`, `SV`, `ESD`, or `HIPPS` | SIS assignment according to the writer's tag classifier |
| `HIPPSValve` | `GateValve` final element with closed safe state |
| Pressure transmitter registered with `HIPPSValve.addPressureTransmitter(...)` | HIPPS sensor role and membership in the same safety function |

For a HIPPS final element and its registered sensors, the writer emits a `SafetyInstrumentedFunction` generic-attribute
set containing `SafetyFunctionType`, `SafetyFunctionTag`, `FunctionalRole`, `SensorTag`, `SensorTags`,
`FinalElementTag`, `SafetyIntegrityLevel`, `VotingArchitecture`, `SafeState`, `ProofTestInterval` in hours,
`ClosureTime` in seconds, and `ControlSystem=SIS`. Diagram SIL markers use the configured HIPPS SIL when the
instrument has a layout position.

Association is object-based: add the same transmitter objects both to the `HIPPSValve` and the `ProcessSystem`.
A similar tag that is not registered with the valve may still be classified as SIS by its tag, but it does not receive
HIPPS membership metadata.

These mappings are implemented by `DexpiXmlWriter.write(...)`, `writeForPyDexpi(...)`, and the related
Proteus-compatible export variants. They are not currently implemented by `Dexpi20XmlWriter`. Native DEXPI 2.0
exports therefore require a separate semantic coverage review; do not infer HIPPS preservation from a successful
schema/profile report. Exported SIL and voting data record configured model values only. They do not verify PFDavg,
hardware-fault tolerance, independence, proof-test effectiveness, an IEC 61511 safety-requirements specification, or
project approval.

See [HIPPS implementation](../safety/hipps_implementation.md) and
[SIS logic implementation](../safety/sis_logic_implementation.md) for the simulation-side models.

### Line data and NORSOK line numbers

Each piping connection carries operating line data and a NORSOK Z-003 line-identification label:

- A `FluidCode` generic attribute (service code: `PG` process gas, `PL` process liquid, `FL` flare,
  `DR` drain, `FG` fuel gas, `UT` utility) derived by `DexpiServiceClassifier`
- Operating pressure, temperature and flow generic attributes when available on the stream
- A line designation composed by `NorsokLineNumber`, with nominal size, fluid code, sequence,
  piping class, and insulation code when those values are available
- A visible `SIZE?` field and `LineSizeStatus=MISSING_SOURCE_DATA` when neither source nominal size
  nor a model inside diameter is available

Source-backed line data can be supplied by a `DexpiStream`:

```java
DexpiStream line = new DexpiStream("process-line", fluid, "PipingNetworkSegment", "1001", "PG");
line.setNominalDiameterRepresentation("DN 150");
line.setPipingClassCode("A1B");
line.setInsulationType("H25");

// Optional endpoint values make a real transition explicit.
line.setFlowInNominalDiameterRepresentation("DN 150");
line.setFlowOutNominalDiameterRepresentation("DN 100");
line.setFlowInPipingClassCode("A1B");
line.setFlowOutPipingClassCode("B2C");
```

If a NeqSim pipe model supplies only hydraulic diameter, the drawing identifies it explicitly as
`ID ... mm`; it is never relabelled as DN or NPS. A source-backed endpoint-size change produces a
`PipeReducer` with distinct flow-in and flow-out sizes and connection points. Explicit piping-class
or insulation changes produce a `PropertyBreak` marker. The exporter does not guess nominal size,
schedule, piping class, or insulation.

The writer serializes numeric generic-attribute values with eight significant digits. This
scale-aware canonical precision suppresses insignificant solver noise so repeated exports remain
stable without rounding small, non-zero engineering values to zero.

Battery-limit feeds and products that are not wired to another unit on the sheet are marked with
off-page connector symbols carrying `FEED` / `PRODUCT` cross references, and instrument tags are
checked against ISA-5.1 with a `TagConformanceWarning` attribute added for non-conforming tags.


### Equipment mapping (native NeqSim to DEXPI)

The writer reverse-maps Java classes to DEXPI `ComponentClass` strings:

| NeqSim class | DEXPI ComponentClass | RDL URI suffix |
|---|---|---|
| `ThreePhaseSeparator` | `ThreePhaseSeparator` | `RDS327962` |
| `Separator` | `Separator` | `RDS327962` |
| `Compressor` | `CentrifugalCompressor` | `RDS414622` |
| `Pump` | `CentrifugalPump` | `RDS415550` |
| `Cooler` | `AirCoolingSystem` | `RDS327938` |
| `HeatExchanger` | `ShellAndTubeHeatExchanger` | `RDS327918` |
| `Heater` | `FiredHeater` | `RDS327914` |
| `HIPPSValve` | `GateValve` | `RDS415208` |
| `ThrottlingValve` | `GlobeValve` (tag prefix may map to gate/ball/check/butterfly) | `RDS415212` |
| `Expander` | `Expander` | `RDS414776` |
| `Mixer` | `Mixer` | `RDS4149564` |
| `Splitter` | `Splitter` | `RDS4112354` |
| `DistillationColumn` | `DistillationColumn` | `RDS327902` |

Valve types are further distinguished by tag name prefix: `XV-` (gate valve), `BV-` (ball valve),
`NRV-` / `CV-` (check valve), `BFV-` (butterfly valve), or globe valve (default).

### Nozzles and connections

Every exported equipment element receives `<Nozzle>` children with phase-aware positioning:

| Equipment type | Outlet nozzles |
|---|---|
| `Separator` | 2 (gas top, liquid bottom) |
| `ThreePhaseSeparator` | 3 (gas top, oil middle, water bottom) |
| All other equipment | 1 |

`<Connection>` elements link outlet nozzles to inlet nozzles using **stream identity matching**.
Pass-through `Stream` wrappers are recognised by tracing the delegated fluid identity.

### Simulation results export

After `process.run()`, the writer exports converged simulation results (operating pressure,
temperature, and flow rate) as `GenericAttribute` entries on each equipment element.

### Mechanical design data export

When equipment has a `MechanicalDesign` associated, the writer exports:

- **Design pressure** (bara)
- **Design temperature** (°C, converted from Kelvin)
- **Wall thickness** (mm)
- **Material grade**
- **Outer diameter** (mm)
- **Weight** (kg)

These appear as rows in the equipment data bar and as `GenericAttribute` entries in the XML.

### Valve-specific data

For `ThrottlingValve` equipment, the writer exports the valve flow coefficient (Cv) as a
`GenericAttribute` when a non-zero value is available.

### Piping network export

`DexpiStream` segments are grouped by line number (or fluid code) into
`<PipingNetworkSystem>` / `<PipingNetworkSegment>` elements. Each segment carries piping class
and line size metadata when available. Networks are labelled with a `NeqSimGroupingKey` generic
attribute for downstream visualization tools.

---

## P&ID Layout and Visualization

The `DexpiLayoutEngine` computes auto-layout positions and renders a full set of graphical
elements that produce professional-quality P&ID drawings.

### ISO 10628:2012 shape catalogue

The `DexpiShapeCatalog` generates a `<ShapeCatalogue>` with 22 standardized shapes drawn using
DEXPI graphical primitives (Circle, PolyLine, TrimmedCurve). Each shape records its ISO 10628
registration number via a `ComponentName` attribute.

| Shape | ISO Reference | Description |
|-------|--------------|-------------|
| Vertical separator | ISO 10628:2012-2091-A | Vessel body with dished heads |
| Three-phase separator | ISO 10628:2012-2091-A | Vessel with weir partition |
| Centrifugal compressor | ISO 10628:2012-2331-A | Trapezoid with circle driver |
| Centrifugal pump | ISO 10628:2012-2301-A | Circle with discharge triangle |
| Air-cooled heat exchanger | ISO 10628:2012-2141-A | Rectangular with fan symbol |
| Fired heater | ISO 10628:2012-2191-A | Rectangular enclosure with flame |
| Shell-and-tube heat exchanger | ISO 10628:2012-2131-A | Rectangular with tube passes |
| Globe valve | ISO 10628:2012-X8058-A | Double-triangle (bowtie) |
| Gate valve | ISO 10628:2012-X8062-A | Bowtie with vertical bar |
| Ball valve | ISO 10628:2012-X8038-A | Bowtie with filled circle |
| Check valve | ISO 10628:2012-X8072-A | Triangle with vertical stop |
| Butterfly valve | ISO 10628:2012-X8042-A | Bowtie with vertical line |
| Expander/turbine | ISO 10628:2012-2331-A | Reversed trapezoid |
| Mixer | — | Converging tee |
| Splitter | — | Diverging tee |
| Nozzle | — | Small stub |
| Generic equipment | — | Dashed rectangle (fallback) |
| Distillation column | ISO 10628:2012-2092-A | Tall vessel with 5 internal tray lines |
| Relief valve | ISO 10628:2012-X8088-A | Triangle with spring/bonnet line and arrowhead |
| Solenoid valve | — | Diamond outline with coil symbol |
| Utility supply | — | Circle with incoming arrow |

### Auto-layout features

The layout engine automatically arranges equipment left-to-right following process flow topology.
Per ISO 10628 drafting practice, a separator's **gas/overhead branch routes to the upper part** of
the sheet and the **liquid/bottoms branch to the lower part**, with the inlet train and any
recombined streams kept on the centre line. This keeps the gas train (compressors, coolers,
scrubbers) visually above the liquid train (pumps, oil/water treatment) and stops bottoms lines
from crossing gas equipment. The engine produces the following visual elements:

**Drawing frame and border:**
- Auto-fit sheet size (A4 to A0) based on process extent
- ISO 5457 drawing border with margin lines
- Column/row grid markers (A-H columns, 1-6 rows) for location referencing
- Title block with drawing name, scale bar, and revision areas

**Equipment visualization:**
- Equipment data bars below each unit showing tag name, operating conditions (T, P, flow), and mechanical design data
- Automatic shape selection based on equipment type
- Equipment rotation support (rotation-aware position reference vectors)

**Process lines:**
- Process flow lines connecting equipment nozzles
- Flow direction arrows on each line segment
- Stream labels at midpoints
- Phase-aware nozzle positioning (gas exits top, liquid exits bottom, water exits lowest)

**Instrumentation (per ISA 5.1):**
- Instrument circles with function letter labels (PT, TT, FT, LT, AT)
- Proper ISA 5.1 function letter decomposition (first letter = measured variable, subsequent = function)
- Field transmitter bubbles connected by measuring lines to an explicit process-segment or nozzle sensing location
- Level-transmitter measuring lines terminate at a dedicated tank or separator sensing tap; oil
  level and water-interface functions use distinct taps and never reuse a process inlet or liquid outlet
- Central/control-room controller bubbles distinguished from field instruments by their symbol and DEXPI location metadata
- PID controller parameters displayed (Kp, Ti, Td) when controllers are present
- Typed signal lines from transmitters to controllers and from controllers to actual final control elements
- SIL-rated instrument visualization with concentric double-border circles for SIL 2 and above
- Fail-position markers on control valves: **FC** (red), **FO** (green), **FL** (amber)
- Solenoid valve symbols with diamond shape and wiring to controllers

When a process contains no explicit measurement devices, the writer may add measurement-only
engineering proposals. These are marked `[PROP]` on the sheet and carry
`Origin=SYNTHESIZED_PROPOSAL`, `ApprovalStatus=UNREVIEWED`, and `Scope=MEASUREMENT_ONLY` metadata.
Compatibility metadata also records `InstrumentationSource=SYNTHESIZED_PROPOSAL` and
`EngineeringStatus=PROPOSED`. Explicit transmitters expose `MeasurementAttachmentTargetID`; closed
loops expose both `FinalControlElementID` and `FinalControlElementTag`.
The writer does not synthesize controllers, manipulated variables, or final control elements. A
closed loop is drawn only when the model contains an explicit controller attached to a connected
valve or manipulated equipment item; otherwise the controller is retained as an incomplete-loop
warning without a command line to empty drawing space.

This representation follows the separation of sensing, signal-conveying, control, and actuation
functions used by DEXPI and the identification/location conventions used by ISA-5.1. It does not
imply that the transmitter circle must geometrically overlap the process line: the measuring line
and its `is located in` association identify the physical sensing point.

The implementation is informed by [ISO 10628-1 diagram rules](https://www.iso.org/standard/51840.html),
[ISO 10628-2 graphical symbols](https://www.iso.org/standard/51841.html),
[IEC 62424 PCE representation](https://webstore.iec.ch/en/publication/25442), the
[ISA-5 series](https://www.isa.org/standards-and-publications/isa-standards/isa-5-standard), and the
[DEXPI 1.4 model](https://dexpi.org/static/pid_specification_1.4/). These references guide the
projection; generated sheets still require project-specific engineering and drafting review.

**Safety elements:**
- PST (Partial Stroke Test) annotation boxes near safety valves
- Relief valve shapes with ISO 10628 spring/bonnet symbol

**Piping detail:**
- Heat trace indication marks (zigzag pattern with ET/ST type labels)
- Insulation marks on process lines
- Piping class and line size attribute export
- Source-backed reducer symbols for line-size transitions
- Property-break symbols for explicit piping-class or insulation changes

**Annotations:**
- Equipment weight annotations (dry and operating weight)
- Sample point markers (filled dot with stem and tag label)
- Gauge glass symbols (narrow rectangle with connection stubs and "LG" label)
- Utility connection point markers with utility code labels

**Additional drawing elements:**
- Stream table with equipment conditions (T, P, flow, phase, density, MW, Cp)
- Symbol legend identifying all shapes used in the drawing
- Revision history table
- Battery limit boundary (dashed rectangle)
- Multi-page drawing support with page grid computation and continuation arrows

### Layout configuration

`DexpiLayoutConfig` provides a builder-pattern API for customizing every aspect of the layout:

**Spacing and positioning:**

| Parameter | Default | Description |
|-----------|---------|-------------|
| `xSpacing` | 100.0 | Horizontal spacing between equipment (mm) |
| `yBranchOffset` | 60.0 | Vertical offset for liquid branches (mm) |
| `xStart` | 80.0 | X-coordinate of first equipment (mm) |
| `yBase` | 150.0 | Y-coordinate of main process line (mm) |
| `defaultScale` | 1.0 | Overall drawing scale factor |
| `instrumentOffsetY` | 45.0 | Vertical offset for instruments above process line (mm) |
| `instrumentXSpacing` | 15.0 | Horizontal spacing between instruments (mm) |
| `borderMargin` | 14.0 | Drawing border margin (mm) |
| `batteryLimitPadding` | 30.0 | Battery limit boundary padding (mm) |

**Typography and line styles:**

| Parameter | Default | Description |
|-----------|---------|-------------|
| `fontName` | `"Calibri"` | Font family for all text |
| `tagFontHeight` | 4.5 | Font height for tag labels (mm) |
| `processLineWeight` | 0.5 | Stroke weight for process lines |
| `signalLineWeight` | 0.2 | Stroke weight for signal/instrument lines |
| `lineColorR/G/B` | 0.5/0.5/0 | RGB color for process lines |

**Feature toggles:**

| Toggle | Default | Controls |
|--------|---------|----------|
| `showStreamTable` | `true` | Stream data table at bottom of drawing |
| `showSymbolLegend` | `true` | Symbol identification legend |
| `showRevisionHistory` | `true` | Revision history table |
| `showBatteryLimit` | `true` | Battery limit boundary |
| `showFlowArrows` | `true` | Flow direction arrows |
| `showStreamLabels` | `true` | Stream name labels on lines |
| `showEquipmentBars` | `true` | Equipment data bars |
| `showInsulationMarks` | `true` | Insulation tick marks on pipes |
| `showFailPositionMarkers` | `true` | FC/FO/FL markers on control valves |
| `showSilMarkers` | `true` | SIL-level double-border circles |
| `showOrientationMarkers` | `true` | Equipment orientation indicators |

---

## Building runnable simulations from DEXPI

The raw connection inventory returned by `DexpiXmlReader.readWithDiagnostics(...)` is loss
evidence. It deliberately preserves parallel edges and malformed references. The builder path below
has a different purpose: it resolves a supported subset into runnable equipment-level topology.

The `DexpiSimulationBuilder` provides a high-level API that goes beyond basic import: it resolves
the P&ID topology (nozzle/connection graph), instantiates real NeqSim equipment (separators,
compressors, valves, heat exchangers, etc.) with sizing attributes from DEXPI GenericAttributes,
and wires them into a runnable `ProcessSystem`.

### Equipment data in the Proteus round trip

For a standard isentropic compressor, the writer stores the specified efficiency
as `NeqSimIsentropicEfficiencyFraction` in the `NeqSimPerformance` attribute set.
This is a NeqSim extension. Supply a fraction greater than zero and at most one.
For example, 75% efficiency is stored as 0.75. The builder checks this input
before applying the outlet pressure. A missing or invalid value leaves the
default efficiency at 1.0 and adds `DEXPI_BUILD_PERFORMANCE_DEFAULT_APPLIED`
to `getDiagnostics()` with the equipment identifier. Check power and discharge
temperature against the equipment register. Polytropic methods and compressor
maps require separate configuration.

A HIPPS final element rebuilt as a throttling valve produces
`DEXPI_BUILD_HIPPS_NOT_SIMULATED`. Rebuild and verify trip logic and closure
dynamics separately before using the model for a safety study.

The equipment data bar prefers the declared `DesignConditions` nameplate.
The writer keeps actual outlet conditions separate from mechanical limits.
Unset 100 bara and 100 K placeholders and their derived 110 bara pressure
are omitted. Explicit maxima, including 100 bara, retain their mechanical
basis. A declared nameplate and a supplied sizing envelope can differ and
should be reconciled before approval. Older serialized designs cannot
distinguish an explicitly supplied 100 from an unset default.

### Building a process

```java
SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");

ProcessSystem process = new DexpiSimulationBuilder(new File("plant.xml"))
    .setFluidTemplate(fluid)
    .setFeedPressure(50.0, "bara")
    .setFeedTemperature(30.0, "C")
    .setFeedFlowRate(1.0, "MSm3/day")
    .setAutoInstrument(true)
    .build();

process.run();
```

The builder performs these steps internally:

1. **Profile check** — Native DEXPI 2.x files (root element `Model`) are rejected with a
   `DexpiXmlReaderException` that names the supported route. They are never silently turned into a
   feed-only process.
2. **Topology resolution** — `DexpiTopologyResolver` parses `<Equipment>`, `<Nozzle>` and
   `<Connection>` elements and produces an upstream-to-downstream ordering via Kahn's algorithm.
3. **Flowsheet graph** — `DexpiFlowsheetGraph` builds the material-flow graph used for simulation.
   In-line throttling valves that carry an `OperatingPressureValue` become `ThrottlingValve` units,
   including valves that sit inside a `PipingNetworkSegment` and are connected through their own
   nozzles. Tees, reducers, strainers and isolation valves without an operating pressure are
   collapsed as pass-through items. Branches through pressure-safety devices, rupture disks and
   blinds are excluded, because they carry no flow at normal operation. Piping segments with the
   generic attribute `NormalFlow=false` (drains, flare, chemicals, sampling, as written by
   `PidDrawingRecordsDexpiWriter`) are excluded for the same reason, as are piping components with
   `NormalPosition=Closed`. A blind with `NormalPosition=Open` passes flow. A `PipeOffPageConnector`
   with connections on both sides passes flow (stitched sheets). A connector with only one side ends
   the connection, unless it is a boundary feed.
4. **Equipment mapping** — `DexpiMappingLoader` reads `dexpi_equipment_mapping.properties` and
   `dexpi_piping_component_mapping.properties` from the classpath to translate DEXPI ComponentClass
   strings (e.g. `CentrifugalCompressor`) into `EquipmentEnum` values.
5. **Equipment instantiation** — `DexpiEquipmentFactory` creates real NeqSim equipment from the
   mapped enum, applying sizing attributes such as `InsideDiameter`, `TangentToTangentLength`,
   `DesignPressure`, `ValveCv` and `Orientation`. Distillation columns are instantiated with
   `NumberOfTrays` and `FeedTray` attributes when present. Column subtypes are detected from the
   DEXPI class name: absorbers (class containing "absorb") are created without condenser or
   reboiler, and strippers (class containing "strip") without a condenser.
6. **Port-aware stream wiring** — Each connection leaves the correct outlet of its source unit.
   For separators the outlet is resolved from, in order: the `PortRole` attribute that
   `DexpiXmlWriter` writes on every nozzle (`GasOutlet`, `LiquidOutlet`, `OilOutlet`,
   `WaterOutlet`), the downstream unit type (compressor or expander implies gas, pump implies
   liquid), the vertical nozzle position (Proteus is Y-up, so the highest outlet is gas), and
   document order. Splitters get one branch per outgoing connection, with split factors taken from
   the exported branch `OperatingFlowValue` when all are present. Mixers receive every incoming
   connection; other units with several inlets are fed through an inlet mixer.
7. **Recycle closure** — When only loops remain, the builder tears the connection into the unit
   with the most upstream units already built, inserts a tear stream at the source operating state,
   and closes the loop with a `Recycle`.
8. **Operating specifications** — `OperatingPressureValue` on compressors, pumps and throttling
   valves becomes the outlet pressure, and `OperatingTemperatureValue` on heaters and coolers
   becomes the outlet temperature. Units such as `bara`, `barg`, `kPa`, `MPa`, `psia`, `C`, `K`
   and `F` are converted. Operating values take precedence over design values.
9. **Auto-instrumentation** — When enabled, `DynamicProcessHelper.instrumentAndControl()` adds
   transmitters and PID controllers to separators, compressors and heat exchangers. DEXPI
   instrument tags are matched to auto-generated transmitters by category prefix (e.g. `PT-` for
   pressure transmitters) and the auto-generated names are **renamed** to the actual DEXPI tag
   names. Controller tags are derived by replacing the function letter (e.g. `PT-100` to `PC-100`).
10. **Namespace-aware parsing** — The builder supports an optional `setNamespaceAware(true)` flag
   for DEXPI documents that use XML namespaces. When enabled, the underlying DOM parser and
   equipment factory use namespace-aware element resolution.

### Build diagnostics and round-trip fidelity

`DexpiSimulationBuilder.getDiagnostics()` returns every judgement the last `build()` made, each with
a severity, a stable code, the DEXPI element id, and a message:

| Code | Severity | Meaning |
| --- | --- | --- |
| `DEXPI_BUILD_SPECIFICATION_MISSING` | WARNING | A compressor, pump, valve, heater or cooler has no operating outlet value; set it before `run()` |
| `DEXPI_BUILD_ADDITIONAL_FEED` | WARNING | A unit without an upstream connection, or an inbound connector without a boundary feed, received its own copy of the builder feed |
| `DEXPI_BUILD_BOUNDARY_FEED` | INFO | An off-page connector became a feed stream (its own boundary feed, or the builder feed) |
| `DEXPI_BUILD_BOUNDARY_FEED_UNRESOLVED` | WARNING | An `addBoundaryFeed` reference matched no connector, or several |
| `DEXPI_BUILD_SPLIT_FACTORS_ASSUMED` | WARNING | Branch flows were not available, so an equal split was assumed |
| `DEXPI_BUILD_RECYCLE_TEAR` | INFO | A loop was torn at the named connection and closed with a `Recycle` |
| `DEXPI_BUILD_INLET_MIXER` | INFO | Several connections enter a non-mixer unit and were combined |
| `DEXPI_BUILD_PASS_THROUGH` | INFO | A piping item or unsupported unit was collapsed |
| `DEXPI_BUILD_NO_FLOW_BRANCH_EXCLUDED` | INFO | A safety-device, blind or `NormalFlow=false` branch was excluded from the steady-state flowsheet |
| `DEXPI_BUILD_CONNECTION_UNRESOLVED` | INFO | A connection ends off-page or at an unknown item |

A model exported with `DexpiXmlWriter.write(...)` and rebuilt with the same fluid template and
feed reproduces the source flowsheet: separator outlets, in-line valves, all mixer inlets,
splitter branches and factors, outlet specifications, and recycle loops.
`DexpiSimulationRoundTripTest` pins this for a recycle train, a three-phase separator with a
three-way splitter, and a legacy file without port roles. DEXPI carries no fluid composition, so
the fluid template is always a separate input. A third-party P&ID normally lacks operating data;
the builder still connects the flowsheet and reports each specification you must add.

```java
DexpiSimulationBuilder builder = new DexpiSimulationBuilder(new File("plant.xml"))
    .setFluidTemplate(fluid).setFeedPressure(60.0, "bara")
    .setFeedTemperature(70.0, "C").setFeedFlowRate(50000.0, "kg/hr");
ProcessSystem process = builder.build();
for (DexpiSimulationBuilder.BuildDiagnostic diagnostic : builder.getDiagnostics()) {
  System.out.println(diagnostic);
}
process.run();
```

### Sizing attributes

The following DEXPI GenericAttributes are automatically extracted and applied to equipment:

| Attribute | Applied to | Effect |
|-----------|-----------|--------|
| `InsideDiameter` | Separators | Sets `setInternalDiameter()` |
| `TangentToTangentLength` | Separators | Sets `setSeparatorLength()` |
| `Orientation` | Separators | Sets vertical orientation flag |
| `DesignPressure` | Compressors, Valves | Sets outlet pressure |
| `DesignTemperature` | Heat exchangers | Sets outlet temperature |
| `ValveCv` | Valves | Sets flow coefficient via `setCv()` |
| `NumberOfTrays` | Distillation columns | Sets number of trays |
| `FeedTray` | Distillation columns | Sets feed tray location |

---

## Round-trip profile and validation

The `DexpiRoundTripProfile` utility validates that a process contains the minimal metadata required
for reliable imports and exports: runnable `DexpiStream` segments (with line/fluid references and
operating conditions), tagged equipment, and at least one piece of equipment alongside the piping
network. Regression tests enforce this profile on the reference training case and the re-imported
export artefacts to guarantee round-trip fidelity.

---

## Security considerations

Both the reader and writer configure their XML factories with hardened defaults:

- Secure-processing is enabled
- External entity resolution is disabled
- `ACCESS_EXTERNAL_DTD` and `ACCESS_EXTERNAL_SCHEMA` properties are cleared

These guardrails prevent XXE injection attacks and should be preserved if the parsing/serialisation
logic is extended.

---

## Generating PFD diagrams from DEXPI

The `DexpiDiagramBridge` class provides seamless integration between DEXPI imports and NeqSim's
PFD diagram generation system:

```java
// One-step: import DEXPI and create diagram exporter
ProcessDiagramExporter exporter = DexpiDiagramBridge.importAndCreateExporter(
    Paths.get("plant.xml"));
exporter.exportDOT(Paths.get("diagram.dot"));
exporter.exportSVG(Paths.get("diagram.svg"));  // Requires Graphviz

// Full round-trip: import, simulate, diagram, export
ProcessSystem system = DexpiDiagramBridge.roundTrip(
    Paths.get("input.xml"),     // Input DEXPI
    Paths.get("diagram.dot"),   // Output DOT diagram
    Paths.get("output.xml"));   // Re-exported DEXPI with simulation results
```

The bridge automatically configures the diagram exporter to display DEXPI metadata (tag names, line
numbers, fluid codes) alongside equipment labels.

---

## Tested examples

### Import test

`DexpiXmlReaderTest` imports the official
[C01V04-VER.EX01.xml](https://gitlab.com/dexpi/TrainingTestCases/-/blob/master/dexpi%201.3/example%20pids/C01%20DEXPI%20Reference%20P&ID/C01V04-VER.EX01.xml)
training case from the DEXPI Training Test Cases repository. It verifies that expected equipment
(heat exchangers, pumps, tanks, valves, piping segments) are discovered, streams remain active after
`process.run()`, and exported metadata (pressure, temperature, flow, units) survives a round-trip
reload.

### Export / visualization tests

`DexpiExportForViewerTest` exercises five export scenarios:

1. **Gas processing** — separator, compressor, cooler, valve with flow lines and equipment bars
2. **Two-stage compression** — multi-stage compressor train with intercooling
3. **Official DEXPI example** — reproduces the official DEXPI reference P&ID structure
4. **Instruments test** — transmitters, PID controllers, signal lines, SIL markers, fail-position markers
5. **Professional P&ID** — full-featured drawing with border, title block, stream table, symbol legend, revision history, battery limit

All five tests validate that the exported XML is well-formed and contains the expected DEXPI
elements (Equipment, PipingComponent, PipingNetworkSystem, Drawing, ShapeCatalogue, etc.).
