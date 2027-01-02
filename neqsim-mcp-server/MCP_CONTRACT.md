# MCP Tool Contract v1

This document defines the stable API surface for the NeqSim MCP Server.
Agent builders and application developers can rely on these guarantees
when integrating with NeqSim.

Tools are organized into four tiers: **Stable Industrial Core** (the minimum
trusted surface), **Stable Platform** (discovery and automation plumbing),
**Advanced** (functional but not yet formally qualified), and **Experimental**
(interfaces may change between minor versions).

## Stability Promise

- **Required input fields** will not be removed or renamed within v1.
- **Required response fields** will not be removed within v1.
- **New optional fields** may be added to inputs or outputs at any time.
- **Advanced tools** have stable interfaces but may be reclassified.
- **Experimental tools** may change or be removed between minor versions.
- Every MCP response includes `"apiVersion": "1.0"` for contract identification.

## Stable Industrial Core

These tools form the approved industrial subset for governed deployments.
Each has documented validation basis, known accuracy bounds, and clear
error/warning behavior. Available in all deployment modes including
`ENTERPRISE`.

The industrial core toolset represents tools intended for controlled engineering use.
These tools vary in validation maturity and should be interpreted according to their
benchmark trust metadata.

| Tool | Category | Since | Description |
|------|----------|-------|-------------|
| `runFlash` | CALCULATION | v1.0 | Flash calculation (TP, PH, PS, dew, bubble, hydrate) |
| `runProcess` | CALCULATION | v1.0 | ProcessSystem or ProcessModel simulation from JSON definition |
| `calculateStandard` | CALCULATION | v1.1 | Gas/oil quality per 22 standards (ISO, AGA, GPA, EN, ASTM) |
| `getPropertyTable` | CALCULATION | v1.0 | Property table across T or P range |
| `getPhaseEnvelope` | CALCULATION | v1.0 | Phase envelope (PT curve) |
| `validateInput` | ADVISORY | v1.0 | Pre-flight input validation |
| `validateResults` | ADVISORY | v1.1 | Validate results against engineering design rules |
| `searchComponents` | ADVISORY | v1.0 | Component database search |
| `getCapabilities` | ADVISORY | v1.0 | Capabilities discovery manifest |
| `getExample` | ADVISORY | v1.0 | One runnable example call for each tool, and more by category |
| `getSchema` | ADVISORY | v1.0 | JSON Schema definitions |
| `getBenchmarkTrust` | ADVISORY | v1.2 | Per-tool validation status, accuracy bounds, limitations |
| `checkToolAccess` | ADVISORY | v1.2 | Pre-flight tool access check for governed deployments |
| `manageIndustrialProfile` | ADVISORY | v1.2 | Deployment profiles, tool access, validation enforcement |
| `listSimulationUnits` | ADVISORY | v1.0 | List addressable equipment in a process |
| `listUnitVariables` | ADVISORY | v1.0 | List variables for a specific unit |
| `getSimulationVariable` | ADVISORY | v1.0 | Read one variable or an ordered batch on one solved model |
| `getAdjustableParameters` | ADVISORY | v1.7 | Enumerate the bounded optimization decision space (adjustable INPUT variables) for a process |
| `compareSimulationStates` | ADVISORY | v1.0 | Diff two state snapshots |
| `diagnoseAutomation` | ADVISORY | v1.0 | Self-healing diagnostics for failed operations |
| `getAutomationLearningReport` | ADVISORY | v1.0 | Automation operation history and insights |
| `getProgress` | ADVISORY | v1.1 | Check progress of long-running simulations |
| `manageModel` | EXECUTION | v1.8 | Register a process model once and address it by `modelId` |

### Feed composition and validation verdicts

`getPhaseEnvelope` accepts finite, nonnegative relative mole amounts with a finite positive total.
A successful response includes `data.feed.components` with the normalized overall fractions and
`data.feed.basis = "mole_fraction"`. Invalid amounts return `INVALID_COMPOSITION` before tracing.
When water, methanol, ethanol or a glycol forms an aqueous liquid of its own, `data.envelope` and `criticalPoints` are for
the feed without the components in `data.separatedComponents`. The dew line of the aqueous liquid is in
`data.aqueousDewLine`, with the same point fields and branch `aqueousDew`, and the quality gate is `warning`.

For `validateInput`, `status` records completion of the validation request. The engineering verdict
is available in `valid`, `data.valid` and `validation.valid`. The quality gate is `failed` for
rejected input, `warning` for accepted input with warnings, and `passed` for clean input.

`runProcess` includes per-unit mass-balance evidence in `report.massBalanceEvidence`. A failed
configured unit threshold fails the quality gate even when the process run completes.

For a compressor driver, put the catalogue model, the list of preceding compressors
and the optional dynamic shaft settings on the `GasTurbineUnit` itself. For example,
after defining a fuel stream and compressor K1, use

```json
{"type":"GasTurbineUnit","name":"GT1","inlet":"fuel","catalogModel":"TAURUS_60","compressors":["K1"]}
```

A loaded turbine requires a fuel inlet with a positive ISO 6976 lower heating value.
The outlet represents consumed fuel. Reconcile the supplied flow with the reported
`fuelMassFlowKgPerS` when checking the mass balance. Read `report.GT1.demandedPowerW`
against `availablePowerW`. The delivered `shaftPowerW` may be capped even when
`overloaded` is true. The optional `shaft` object takes `ratedRpm`, `minRpm`,
`maxRpm`, `inertiaKgM2`, `droop` and `strokeRatePerS`.

## Stable Platform

Automation and process-inspection tools. Advisory automation tools are also part
of the Stable Industrial Core because they are allowed in `ENTERPRISE`; execution
tools are governed as Advanced tools. "Stable" indicates API stability and
availability, not necessarily full industrial validation.

| Tool | Category | Since | Description |
|------|----------|-------|-------------|
| `setSimulationVariable` | EXECUTION | v1.0 | Set an INPUT variable and re-run |
| `saveSimulationState` | EXECUTION | v1.0 | Save process state as JSON snapshot |

## Advanced Tools

Functional and useful, but not yet formally qualified for the industrial core.
Interfaces are stable; classification may change as qualification evidence
is added. Available in `DESKTOP_ENGINEER` and `STUDY_TEAM` modes.

"Stable" in this context indicates API stability and availability, not full
industrial validation.

| Tool | Category | Since | Description |
|------|----------|-------|-------------|
| `runPVT` | CALCULATION | v1.1 | PVT lab experiments (CME, CVD, DL, saturation, separator, swelling, GOR, viscosity) |
| `runPipeline` | CALCULATION | v1.1 | Multiphase pipeline flow (Beggs & Brill) |
| `runFlowAssurance` | CALCULATION | v1.1 | Flow assurance (hydrate, wax, asphaltene, corrosion, erosion, cooldown, emulsion) |
| `runChemistry` | CALCULATION | v1.6 | Open chemistry and integrity calculations for scale, corrosion, inhibitors, and scavengers |
| `runWaterHammer` | CALCULATION | v1.5 | Water/liquid hammer screening for fast valve closures, pump trips, STID routes, tagreader event windows, and pressure envelopes |
| `runMaterialsReview` | CALCULATION | v1.5 | Process-wide material selection, degradation, CUI, remaining-life, and STID-backed integrity review |
| `runOpenDrainReview` | CALCULATION | v1.6 | NORSOK S-001 open-drain review from normalized STID/P&ID and tag evidence |
| `runNorsokS001Clause10Review` | CALCULATION | v1.6 | NORSOK S-001 process safety system review from C&E, SRS, PSV, and instrument evidence |
| `crossValidateModels` | CALCULATION | v1.1 | Cross-validate process under multiple EOS models |
| `runParametricStudy` | CALCULATION | v1.1 | Multi-variable parametric sweep |
| `runAgenticEngineering` | CALCULATION | v1.6 | Plan engineering workflows, score result evidence, and rank candidate studies without executing them |
| `runBatch` | CALCULATION | v1.0 | Multi-point sensitivity sweep |
| `sizeEquipment` | CALCULATION | v1.2 | Quick equipment sizing (separator, compressor) |
| `compareProcesses` | CALCULATION | v1.2 | Compare process configurations side by side |
| `generateReport` | ADVISORY | v1.1 | Generate structured engineering reports |
| `queryDataCatalog` | ADVISORY | v1.2 | Browse thermodynamic databases (components, standards, materials, EOS models) |
| `generateVisualization` | CALCULATION | v1.2 | Inline SVG/Mermaid/HTML visualization |
| `runRelief` | CALCULATION | v1.3 | PSV sizing per API 520 (gas/liquid/two-phase) and API 521 fire heat input |
| `runLOPA` | CALCULATION | v1.3 | Bounded caller-supplied LOPA screening with canonical numerical evidence; no IPL, SIL, risk-acceptance, or standards-conformance claim |
| `runSIL` | CALCULATION | v1.3 | Bounded caller-supplied SIF PFD screening; indicative SIL band only, with no standards-conformance or approval claim |
| `runRiskMatrix` | CALCULATION | v1.3 | Bounded generic 5×5 screening; caller owns project criteria and qualified review |
| `runFlareNetwork` | CALCULATION | v1.3 | Flare radiation profile and API 521 safe-distance contour |
| `runHAZOP` | CALCULATION | v1.4 | Simulation-backed IEC 61882 HAZOP worksheets from ProcessSystem scenarios and document evidence |
| `runBarrierRegister` | CALCULATION | v1.4 | Evidence-linked PSF/SCE barrier register validation with LOPA/SIL/bow-tie/QRA handoffs |
| `runSafetySystemPerformance` | CALCULATION | v1.4 | Active/passive safety-system performance analysis with quantitative SIL/PFD bridge |
| `runOperationalStudy` | EXECUTION | v1.5 | P&ID/tag-driven valve scenarios, field-data binding, controller response metrics, evidence-package bottleneck reports, and operating-envelope margin/trip screening on local simulation copies |
| `runRootCauseAnalysis` | CALCULATION | v1.6 | Bayesian root cause analysis integrating OREDA, historian, STID, and simulation for ranked failure hypotheses |
| `runProcessLoop` | CALCULATION | v1.7 | Build a process once, then sweep many setpoint trials through the cached `ProcessAutomation.evaluate()` primitive (per-trial convergence gating, feasibility flag, objective read-backs) for closed-loop optimization |

### Root-cause analysis contract

`runRootCauseAnalysis` requires `equipmentName` and `processJson`. Its `symptom` is optional:
omitting it or supplying `AUTO` or `AUTONOMOUS` selects historian-driven autonomous inference,
while a named symptom selects the existing symptom-directed analysis. Existing named-symptom
requests remain compatible.

The optional `diagnosisCase` carries a caller-defined case ID, paired
`windowStartEpochSeconds`/`windowEndEpochSeconds`, canonical process-model identity and revision,
and string-valued `dataSources`, `operatingContext`, and `dataQuality` maps. Missing case fields
are derived when possible. The optional string-valued `tagToEquipment` map classifies historian
relationships against equipment from the submitted process model during autonomous analysis.
The response identifies the selected `mode`, inferred symptom, diagnosis case, anomalies,
relationships, and topology-classified causal edges in addition to the established ranked
hypotheses.

These fields carry evidence and identity supplied by the caller; they do not authenticate a data
source, retrieve plant data, or grant asset access. The tool analyzes an in-memory model copy and
does not write plant tags, sessions, or control setpoints. Results are diagnostic advice and must
be reviewed by a qualified engineer before operational use.

## Multi-area dynamic execution

The steady-state library saves the `runProcess` response as `result.json`.
With `includeStreamSummary` or `includeOperatingReport`, solved entries in
`data.operatingReport.streams` include `specificEnthalpy_kJ_kg`,
`specificEntropy_kJ_kg_K` and `density_kg_m3` where available. These are bulk
stream properties from the model identified by `fluidModel`. Enthalpy and
entropy use the model's own reference states. `includesFormationEnthalpy`
records the stream's NeqSim formation enthalpy setting. Compare caloric
properties only on a consistent model, composition and reference basis.
Empty streams and unavailable properties omit the corresponding fields.

`runDynamic` accepts the same compact top-level `areas` object as `runProcess`, both inline and through a
principal-scoped registered `modelId`. Every physical interval is delegated to
`ProcessModel.runTransientTransactional` with one shared calculation identifier. A successful response reports the
area list, an area-qualified clock series, and an area-qualified dynamic-capability inventory.

The first multi-area contract intentionally accepts only `processJson`, `duration_seconds`, and
`timeStep_seconds`. Tool-level `dynamicPreparation`, `events`, `tuning`, and `scenario` fields are rejected
until their equipment references can be area-qualified. Native controllers already declared in an area still execute.
Automatic transmitter/controller instrumentation and tool-level event histories remain available for single-area
requests. These limitations are returned as explicit warnings; they are never silently ignored.

A `runDynamic` block with a wrong JSON shape returns `INPUT_ERROR` before the solve, with the field name in `message`
and the right shape in `remediation`. `boundarySchedule` is one object with parallel lists or a list of points. A field
that is not read adds a warning and sets the quality gate to `warning`. `antiSurgeSystems` controls its recycle
valves in a run with one process area: `data.antiSurgeSystems.loops` holds `surgeMargin`,
`recycleValveOpening_percent` and `recycleFlow_kg_h` on the time grid. An automatic `surgeMargin` loop in
`controlPhilosophy` replaces it for its compressor. `appliedInTransient` is false, with a warning for each compressor
without surge control, when the block cannot act. This includes every multi-area run.

`initialLevels` gives the oil and interface level of three-phase separators at time zero. `controlPhilosophy.alarms`
and `controlPhilosophy.trips` give `data.alarms` and `data.trips`. An unknown field in one of these three lists returns
`INPUT_ERROR`. A trip that was demanded does not change the quality gate; read `data.trips[].tripped`.

## Experimental Tools

Functional but interfaces may evolve between minor versions. Includes
high-autonomy execution tools that require external validation and
domain-specific runners with limited qualification evidence.

`DESKTOP_ENGINEER` only. Blocked in all other modes by code-level
`enforceAccess()` guards.

| Tool | Category | Since | Description |
|------|----------|-------|-------------|
| `solveTask` | EXECUTION | v1.1 | Autonomous task solver — results require independent engineer review |
| `composeWorkflow` | EXECUTION | v1.1 | Chain simulation steps into multi-domain workflows |
| `manageSession` | EXECUTION | v1.1 | In-process simulation sessions (`create`, `addEquipment`, `modify`, `run`, `getState`, `list`, `close`). Also supports closed-loop automation on the cached live process without rebuilding: `evaluate` (apply setpoints, run to convergence, read back objectives), `getValues`, `setValues`, `adjustables` |
| `runReservoir` | CALCULATION | v1.1 | Material balance reservoir simulation |
| `runFieldEconomics` | CALCULATION | v1.1 | NPV/IRR/cash flow with fiscal regimes + decline curves |
| `runDynamic` | CALCULATION | v1.1 | Dynamic transient simulation from inline process JSON or a principal-scoped registered `modelId`. Single-area runs retain auto-instrumented controllers; multi-area `ProcessModel` runs use native transactional stepping |
| `runBioprocess` | CALCULATION | v1.1 | Bioprocessing reactors (AD, fermentation, gasification, pyrolysis) |
| `streamSimulation` | PLATFORM | v1.2 | Async simulation with incremental polling |
| `composeMultiServerWorkflow` | PLATFORM | v1.2 | Bounded metadata-only planning across MCP servers |
| `manageSecurity` | PLATFORM | v1.2 | API key management, rate limiting, audit logging |
| `manageState` | PLATFORM | v1.2 | Save and load session reports. A file containing a process definition can initialize a fresh session. |
| `manageValidationProfile` | PLATFORM | v1.2 | Jurisdiction-specific validation profiles (NCS, UKCS, GoM, Brazil) |
| `runPlugin` | PLATFORM | v1.1 | Run or list registered MCP runner plugins |
| `bridgeTaskWorkflow` | ADVISORY | v1.2 | Convert MCP tool output to task_solve results.json format |

`solveTask` picks the first matching family in this order — compression, separation,
dehydration (including the whole word TEG), pipeline, PVT, flow assurance,
reservoir, economics and dynamic. A failed required step or required quality gate
stops the task with an error. Optional failures and step warnings identify the
affected step in `warnings` and raise the task gate to `warning` if required steps
succeeded. Inspect `stepResults` for the original diagnostics.

Execution tools (`solveTask`, `composeWorkflow`, `manageSession`) perform
multi-step or stateful operations. They are **not part of any governed tier**
and must not be used for engineering decisions without independent validation.

### Bounded multi-server composition metadata

`composeMultiServerWorkflow` publishes metadata and deterministic host-execution
plans only. It does not connect to, authenticate with, or execute another
server. The complete request is limited to 16,384 UTF-8 bytes, a plan task to
4096 characters, each name to 64 characters, each description to 512
characters, each tool/format list to 64 unique entries, and the process-local
custom registry to 32 records. Built-in metadata is immutable. Connection URLs,
commands, arguments, environment data, headers, credentials, tokens, API keys,
and secrets are rejected.

The host is responsible for external identity, authorization, transport
security, schema/unit compatibility, data governance, execution, and
engineering review. Custom records are not durable, distributed, authenticated,
encrypted, or tenant-isolated. Suggested steps are not proof of availability,
feasibility, model fidelity, convergence, conservation, standards
applicability, safety adequacy, plant authority, certification, or accountable
engineering approval. See
[`MULTI_SERVER_COMPOSITION_CONTRACT.md`](docs/evidence/MULTI_SERVER_COMPOSITION_CONTRACT.md).

## Examples and Schemas

`getExample` and `getSchema` accept the tool name as `runPVT` or `run_pvt`. An unknown
name gives an error with the closest tool names.

`getExample` with category `tool` returns:

| Field | Content |
|-------|---------|
| `tool` | Name for `tools/call`, such as `runPVT` |
| `arguments` | Arguments that run unchanged, with invented or public data |
| `note` | Only when needed: the call that must come first or next |

The other categories give more examples. In `flash`, `batch`, `property-table` and
`phase-envelope`, an example has the arguments of the tool: one number and one unit for
each value, and `eos` for the model. In all other categories, an example is the value of
the one JSON argument of the tool, such as `processJson`. `validation/error-flash` is
wrong on purpose, and `session/add-equipment` needs the `sessionId` of an open session.

`validateInput` accepts `{"tool": ..., "input": {...}}` and also a whole tool example. A field that the tool does
not read gives the warning `UNKNOWN_FIELD` on the request routes listed in the
[server guide](../docs/integration/mcp_server_guide.md). The warning does not invalidate the request by itself.
Ambiguous suggestions are omitted rather than choosing a different unit or pressure basis.
A schema violation, including a field forbidden by `additionalProperties: false`, is an error
and makes `valid` false. Outside the covered routes, `SCHEMA_OK` qualifies the schema check with
a skipped-field caveat (or `FIELD_CHECK_SKIPPED` accompanies a schema error). A water-hammer
request through `runPipeline` is checked against the `runWaterHammer` schema. An unknown tool name gives the error `UNKNOWN_TOOL`.
For process definitions, a narrower check reports `UNKNOWN_PROCESS_FLUID_FIELD` for unknown named
fields directly inside `fluid` or named `fluids` definitions, including each area of a ProcessModel.
These warnings also appear in successful `runProcess`, `runDynamic`, `compareProcesses` and `manageSession` results
and lower a passed quality gate to warning. The gate of `compareProcesses` is the worst gate of its cases, so it is
`failed` when one case failed, while `status` stays `success`.
`UNKNOWN_PROCESS_FIELD` does the same for unknown names at the top of a definition, in each area, and in the entries of
`antiSurgeSystems`, `autoSizing`, `interAreaLinks`, `connections`, `controlPhilosophy` and `highPressureTrip`, and for a
known name at a level where it is not read. `validateInput`, `runProcess`, `runDynamic` and process steps of
`composeWorkflow` and `solveTask` give this warning. `compareProcesses` does not.
The calculation is not rewritten. This is not complete checking of nested cut/component data, equipment
properties, or case-specific inputs; the request-level skipped-field caveat still applies.

## Browsable Resources (Stable)

| URI | Status | Since | Description |
|-----|--------|-------|-------------|
| `neqsim://example-catalog` | **Stable** | v1.0 | Full catalog of examples |
| `neqsim://schema-catalog` | **Stable** | v1.0 | Full catalog of JSON schemas |
| `neqsim://examples/{category}/{name}` | **Stable** | v1.0 | Specific example |
| `neqsim://schemas/{tool}/{type}` | **Stable** | v1.0 | Specific schema |
| `neqsim://components` | **Stable** | v1.2 | Component families |
| `neqsim://components/{name}` | **Stable** | v1.2 | Component properties (Tc, Pc, omega, MW) |
| `neqsim://standards` | **Stable** | v1.2 | Design standards catalog |
| `neqsim://standards/{code}` | **Stable** | v1.2 | Specific standard parameters |
| `neqsim://models` | **Stable** | v1.2 | EOS model catalog |
| `neqsim://materials/{type}` | **Stable** | v1.2 | Material grades and properties |
| `neqsim://data-tables` | **Stable** | v1.2 | All queryable database tables |

## Guided Workflow Prompts

| Prompt | Description |
|--------|-------------|
| `design_gas_processing` | Step-by-step gas processing design |
| `pvt_study` | Complete PVT study workflow |
| `flow_assurance_screening` | Pipeline flow assurance screening |
| `water_hammer_screening` | Fast valve-closure and pump-trip hydraulic surge screening |
| `field_development_screening` | Field development concept screening |
| `co2_ccs_chain` | CO2 CCS chain analysis |
| `teg_dehydration_design` | TEG dehydration unit design |
| `biorefinery_analysis` | Biorefinery process analysis |
| `dynamic_simulation` | Dynamic simulation with controller setup |
| `pipeline_sizing` | Multiphase pipeline sizing |

## Response Envelope (Stable)

Every tool response follows this envelope structure:

```json
{
  "apiVersion": "1.0",
  "status": "success | error | blocked | approval_required",
  "tool": "runFlash",
  "data": { "canonicalPayload": "..." },
  "provenance": {
    "model": "SRK",
    "flashType": "TP",
    "convergence": { "converged": true, "iterations": 8 },
    "assumptions": ["..."],
    "limitations": ["..."]
  },
  "validation": {
    "valid": true,
    "phase": "runner",
    "message": "Runner input checks completed"
  },
  "qualityGate": {
    "verdict": "passed",
    "summary": "Calculation completed",
    "engineeringReviewRequired": true
  },
  "warnings": []
}
```

For `runBatch`, read the ordered case objects from top-level `results`. The
`data` block carries the summary, and the case array is serialized only once.
The byte limit applies to the reply, so the case count that fits depends on the
case payload. With the default limit, 56 TP flashes of 2 components, 28 of
6 components and 21 of 12 components came back from a sweep of 200 cases (SRK,
NeqSim 4.0.0-alpha.2, 30 December 2026). If the budget is exceeded, the response preserves the longest
fitting prefix and the summary of all executed calculations. It reports
`status: partial` if every calculation succeeded and raises a passed quality
gate to warning. Read `truncation.omitted[0].droppedCaseIndices` to rerun
the omitted cases in smaller batches. With a very small configured budget,
the start index and count may describe the omitted suffix.

String-based runners may also preserve legacy top-level fields such as `flash`, `fluid`,
`process`, `units`, or `diff` for backward compatibility. New clients should read the canonical
payload from `data` and use `tool` to identify the MCP operation that produced the response.

### Stable response fields

| Field | Type | Guaranteed |
|-------|------|------------|
| `apiVersion` | string | Always present |
| `status` | `"success"`, `"error"`, `"blocked"`, or `"approval_required"` | Always present |
| `tool` | string | Present for tool runner responses |
| `data` | object | Present for successful responses and standardized automation/lifecycle responses |
| `provenance` | object | Present on standardized runner responses |
| `validation.valid` | boolean | Present on standardized runner responses |
| `qualityGate.verdict` | string | Present on standardized runner responses |
| `warnings` | array | Always present on standardized runner responses |

For `runMaterialsReview`, `runOpenDrainReview` and `runNorsokS001Clause10Review`, a completed review
returns `status: success` even when `overallVerdict` is `FAIL`. In that case `qualityGate.verdict` is
`warning`. Inspect the failed items before using the result. The convergence flag describes execution
of the review and does not certify compliance or the convergence of an embedded simulation.

For `runMaterialsReview`, the nested service object accepts `hydrogen_partial_pressure_bara` or
`hydrogen_mole_fraction` (also `h2_mole_fraction` and its legacy aliases). Explicit partial pressure requires total
absolute or gauge pressure and cannot exceed absolute total pressure. Conflicting hydrogen inputs give
`INPUT_ERROR`; unrecognized service keys produce item and report warnings. When hydrogen partial pressure exceeds
0.1 bara, the material-selection recommendation is `NOT_ASSESSED` and the corrosion-only candidate is reported
separately. See [materials review service inputs](../docs/process/corrosion/materials_review.md#recognized-service-inputs).

Schema resource paths use snake_case tool names such as `run_flash`, but response `tool` values use
the MCP method names such as `runFlash`. Schema lookups accept only `input` and `output` as schema
types; any other type is treated as schema-not-found.

Responses larger than 300 KiB are reduced by the shared transport guard unless
`neqsim.mcp.maxResponseBytes` or `NEQSIM_MCP_MAX_RESPONSE_BYTES` configures another limit. The
`truncation` block identifies omitted root fields and focused retrieval routes, and the legacy
top-level and canonical `data` views are reduced together. For `getCapabilities`,
`implementationInventory` and `phase0EvidenceInventory` are retained because neither has an
equivalent selective-retrieval route; larger catalog sections may be queried through `getSchema`,
`getExample`, `getBenchmarkTrust`, and the MCP catalog resources.

### Viscosity and thermal conductivity

The `runFlash` and `getPropertyTable` tools accept optional, case-sensitive
`viscosityModel` and `conductivityModel` strings. The input schemas list valid values.
Omitting either field keeps the corresponding phase default. The flash metadata and
each sweep row include `transportModels`, with the selected name or default method
class for each active phase. An explicit property-table selection includes that
property in the table. Applicability warnings appear in the response `warnings`
and the quality gate reports `warning`.

Use `Muzny` or `Muzny_mod` for pure hydrogen when selecting a viscosity method
explicitly. Friction-theory viscosity emits an applicability warning on
hydrogen- or helium-rich phases. Pure-CO₂ `CO2Model` transport uses reference
density where supported. The conductivity fit has a high-temperature limitation
and does not model critical enhancement. The equation of state still determines
the thermodynamic phase state and the density reported to the caller.

### Warning taxonomy

Warnings in the root `warnings` array, and any tool-specific warning details, use these standard
codes where a machine-readable code is available:

| Code | Severity | Description |
|------|----------|-------------|
| `MODEL_LIMITATION` | INFO | Known limitation of the selected EOS model |
| `EXTRAPOLATION` | WARNING | Operating outside validated T/P/composition range |
| `MISSING_REFERENCE_DATA` | WARNING | No experimental data available for this binary pair |
| `TWO_PHASE_UNCERTAINTY` | CAUTION | Near phase boundary; small input changes may shift phase count |
| `NEAR_CRITICAL` | CAUTION | Operating within 10% of critical point |
| `COLUMN_PRODUCTS_ESTIMATED` | ERROR | A distillation column did not converge and its products are an estimate. The quality gate is `failed` |
| `UNIT_NOT_SOLVED` | WARNING | Another unit in the process did not converge. The quality gate is `warning` |
| `EMPTY_FEED` | WARNING | A feed stream has no flow although other units carry flow. Given with an unsolved unit or an open mass balance, as the likely cause. Does not change the quality gate |
| `CONVERGENCE_WARNING` | WARNING | Converged but residual above typical threshold |
| `COMPOSITION_NORMALIZED` | INFO | Input composition did not sum to 1.0; was normalized |
| `HYDRATE_APPROXIMATE` | INFO | Hydrate model is correlative, not rigorous |

## What May Change

- New tools may be added at any time.
- New optional fields may be added to existing tool inputs and outputs.
- A documented JSON-text argument also accepts its native JSON shape. For example,
  `components` accepts a composition object and `runBatch.cases` accepts an array
  of case objects. The transport schema advertises these alongside the existing
  string form. Process definition arguments continue to accept model handles where documented.
- Warning messages (human-readable text) may be reworded.
- Experimental tools may be promoted to stable or removed.
- Default EOS model may change between major versions (currently SRK).

## What Will Not Change (Within v1)

- Required input field names for core tools.
- Required response field names listed above.
- Tool names for core and discovery tools.
- Warning code identifiers (machine-parseable codes).
- Response envelope structure.

## Versioning

The MCP server version follows `{neqsim-version}-mcp-{mcp-version}`.
The `apiVersion` field in responses tracks the contract version independently
of the server version.

| Contract Version | Server Versions | Notes |
|-----------------|-----------------|-------|
| 1.0 | 1.0.0+ | Initial stable release |
| 1.1 | 1.1.0+ | Extended domain, session, workflow tools |
| 1.2 | 1.2.0+ | Platform tools, industrial governance, benchmark trust |
| 1.5 | 1.5.0+ | Operational evidence packages, materials review, and water-hammer screening |
| 1.6 | 1.6.0+ | Admin-gated profile changes, one-shot approvals, state sandboxing, SQL hardening |
| 1.7 | 1.7.0+ | Bounded optimization decision space (`getAdjustableParameters`, `runProcessLoop`) |
| 1.8 | 1.8.0+ | Model handles (`manageModel`), transport-resolved caller identity, principal-scoped state, bounded execution limits |

---

## Industrial Governance (v1.2)

### Deployment Profiles

The `manageIndustrialProfile` tool controls which tools are exposed and
what validation level is enforced. Each profile defines enforced constraints
on tool availability, validation behavior, and execution permissions.

| Profile | Description | Tool Access | Auto-Validation |
|---------|-------------|-------------|-----------------|
| `DESKTOP_ENGINEER` | Full access for individual engineering work | Core + Advanced + Experimental (all tiers, labeled) | On by default |
| `STUDY_TEAM` | Collaborative team environment | Core + Advanced (no PLATFORM) | Enforced |
| `DIGITAL_TWIN` | Advisory-only for live operations | ADVISORY + CALCULATION only; no plant control, no write-back, no autonomous execution | Enforced |
| `ENTERPRISE` | Restricted to approved industrial core | Industrial core only (24 tools) | Enforced, approval gates on EXECUTION |

**ENTERPRISE** constraints:

- Restricted to approved industrial toolset
- Execution tools require explicit approval (if enabled)
- Platform-level tools disabled
- Validation is enforced and cannot be bypassed

Default mode: `DESKTOP_ENGINEER`.

Startup mode can be set with `NEQSIM_MCP_PROFILE` or `neqsim.mcp.profile`.
Runtime `setActive` profile changes require `NEQSIM_MCP_ADMIN_TOKEN` or
`neqsim.mcp.adminToken` and an `adminToken` field in the tool call. The same
admin token is required for `approveTool`, which grants one execution of an
approval-gated tool.

### Code-Level Enforcement

Governance is not just documented — it is enforced in code. Every Advanced and
Experimental tool calls `IndustrialProfile.enforceAccess(toolName)` as its first
operation. When a tool is blocked, the response is:

```json
{
  "status": "blocked",
  "tool": "runReservoir",
  "mode": "ENTERPRISE",
  "tier": "EXPERIMENTAL",
  "reason": "Tool 'runReservoir' is not available in ENTERPRISE mode.",
  "remediation": "Switch to DESKTOP_ENGINEER mode or request approval."
}
```

The enforcement method returns null (allowed) or a structured error JSON (blocked).
This ensures no Advanced/Experimental tool can execute in a restricted mode
regardless of how it is called.

Approval-gated tools return `status: "approval_required"` until an administrator
calls `manageIndustrialProfile` with `action: "approveTool"`, the target
`toolName`, and a valid `adminToken`. Approvals are consumed on the next matching
tool invocation.

**DIGITAL_TWIN advisory:** This mode supports operator decision support and
what-if analysis. It does not provide plant control, write-back to operational
systems, or autonomous action execution. A separate approval architecture
is required for any actions that affect plant operations.

### Tool Categories

Every tool is classified into exactly one category. Tool categories reflect
increasing levels of operational impact and therefore increasing governance
requirements.

| Category | Description | Examples |
|----------|-------------|---------|
| `ADVISORY` | Read-only discovery and validation; always allowed | `getCapabilities`, `getExample`, `getSchema`, `validateInput`, `searchComponents` |
| `CALCULATION` | Stateless engineering calculations | `runFlash`, `runProcess`, `runPVT`, `runPipeline`, `runWaterHammer`, `runMaterialsReview`, `calculateStandard` |
| `EXECUTION` | State-modifying operations; may require approval | `setSimulationVariable`, `runOperationalStudy`, `manageSession`, `solveTask` |
| `PLATFORM` | Security, persistence, multi-server; restricted in production | `manageSecurity`, `manageState`, `composeMultiServerWorkflow` |

### State Storage Sandbox

`manageState` stores files under `<user-home>/.neqsim/saved_simulations/` by default.
File names are validated, path traversal is rejected, and legacy `filePath`
loads are allowed only when the target remains inside the configured storage
directory. External storage directories require explicit opt-in with
`NEQSIM_MCP_ALLOW_EXTERNAL_STATE_DIR=true` or
`neqsim.mcp.allowExternalStateDir=true`.
### Model Handles (v1.8)

`manageModel` registers a process definition once and returns a stable
`modelId`. Any tool that accepts a process definition also accepts that handle,
so a conversation can anchor on one model instead of re-transmitting and
re-parsing the flowsheet on every call.

| Action | Input | Result |
|--------|-------|--------|
| `register` | `processJson` (JSON string **or** nested JSON object), optional `name`, `version` | `modelId`, `revision` |
| `revise` | `modelId`, updated `processJson` | same `modelId`, incremented `revision` |
| `patch` | `modelId`, integer `baseRevision`, `changes`, optional boolean `preview` | Before/after values and resulting revision |
| `compare` | `modelId`, integer `fromRevision` | Net operating changes through the current revision |
| `clone` | `modelId`, integer `fromRevision` | Separate scenario handle starting at revision 1 |
| `import` | `offset`, `chunk`, `totalChars`, `definitionSha256`, continuation `uploadId` | `nextOffset` and `uploadId` until complete, then registered model metadata |
| `cancelImport` | `uploadId` | discard incomplete upload |
| `saveProject` | `modelId`, `baseRevision`, optionally `projectId` and `projectRevision` together | immutable saved revision |
| `listProjects` | no other fields | latest metadata per visible project |
| `openProject` | `projectId`, `projectRevision` | independent handle and saved metadata |
| `get` | `modelId` | parsed definition, subject to the response limit |
| `export` | `modelId`, `baseRevision`, optional `maxChars`, continuation `offset` and `definitionSha256` | one page of exact definition text |
| `inspect` | `modelId` | equipment and area inventory, without running the model |
| `list` | — | models visible to the caller |
| `delete` | `modelId` | handle removed |

Patch accepts 1–100 replacements of existing properties. Each entry names
`unit`, `property`, `value` and, only for multi-area definitions, the exact
`area` key. Use the names in `process` or `process.equipment`. Each target
may occur once. Only canonical `properties` fields are editable.

| Equipment | Property | Accepted value |
|---|---|---|
| Stream | flowRate | Nonnegative [number, "kg/hr"] |
| Stream | temperature, pressure | [number, "K" or "C"] above absolute zero, or positive [number, "bara"] |
| ThrottlingValve, Compressor | outletPressure | Positive [number, "bara"] |
| Heater, Cooler | outletTemperature | [number, "K" or "C"] above absolute zero |
| Compressor | isentropicEfficiency | Fraction greater than zero and at most one |

Keep the original units. Use `revise` for topology, fluids and other fields.
Preview validates edits without mutating or solving. Omitting preview commits
the entire batch unless an edit fails (`INVALID_PATCH`) or the base is stale
(`REVISION_CONFLICT`). Preview and commit return the requested fields with
`before` and `after`, without a copy of the flowsheet. Neither establishes
physical feasibility. A successful update retires the previous
solved state.

### Comparing revisions and cloning a scenario

`inspect` returns the inclusive range `earliestRevision` through `revision`.
Pass exactly `action`, `modelId` and a positive integer `fromRevision`.
Unknown or inaccessible handles return `UNKNOWN_MODEL`. Malformed revisions
return `INVALID_REVISION`. A request outside the retained range returns
`REVISION_UNAVAILABLE` and never a partial result.

- `compare` returns the current revision and one entry per changed area,
  unit and property in first-edit order. Repeated edits collapse to their
  original and current values. A value restored to its starting point drops
  out. Comparing the current revision with itself returns an empty array.
- `clone` creates an independent handle for the requested operating point,
  including the current revision. The result identifies `sourceModelId`
  and `fromRevision`. Each call consumes a new slot in the same tenant's
  100-model quota. Delete unused clones. A clone inherits the definition,
  name and version label and starts with no cached solution or prior edits.
  E300 file references still refer to the same external files. Keep those
  files available and unchanged when replaying a scenario.

Only the latest definition and a bounded suffix of committed patch receipts
are kept in memory. The window holds at most 16 complete batches, 100 total
field edits and 32 KiB of compact UTF-8 receipt arrays per model. Eviction
removes whole oldest batches. A larger single batch can commit but clears
the window. Full `revise` also clears it. Preview and rejected edits leave
the range unchanged. Save required baselines and their assets separately
before they expire or the server exits.

### Saving a definition for another server

A small inline model still needs only `processJson`. Use `get` for inspection.
A large response can be truncated even with a successful status. For exact
transfer, use `export` before the server exits.

1. Read the current revision from registration, an edit receipt or `list`.
   Send `{"action":"export","modelId":"model_example","baseRevision":2}`.
2. Collect each decoded `chunk` once, in order. Until `complete` is true,
   repeat the same request with `offset` equal to the previous `nextOffset`
   and the first page's `definitionSha256`. Treat offsets as opaque integers.
   `offset`, `nextOffset`, `totalChars` and `maxChars` count UTF-16 code units.
   The first offset is zero. Pages never split a surrogate pair. The default
   maximum is 8192 and permitted values are integers from 2 to 16384.
3. Reject missing, truncated or inconsistent pages. Retry with a smaller
   `maxChars` for a lower transport limit. Save the concatenated string
   as UTF-8 without formatting or newline changes. Verify its lowercase
   SHA-256 against `definitionSha256`. Keep the digest with the file in
   authorized project storage.
4. On the destination call `register` with the exact text as a **string**
   in `processJson` and its `definitionSha256`. Use the returned handle
   and revision. Use paged import below if the request would exceed the
   destination limit. Registration without a digest still accepts objects.

Unknown options and invalid ranges return `INVALID_EXPORT`. A changed
revision returns `REVISION_CONFLICT`. A missing continuation digest,
mismatched checksum or object in a verified registration returns
`DEFINITION_MISMATCH`. Discard an incomplete transfer and start over.
The digest checks integrity only. It cannot authenticate an untrusted file.

The text is the stored definition, which may differ in formatting from a
nested object submitted at registration. Export never opens files. Transfer
authorized E300 assets separately and verify them before solving. A reference
alone cannot reproduce an external deck. Handles, history, name and version
labels, solved results and dynamic checkpoints are outside this transfer.
No server-side durability or cross-client storage is implied.

### Paged import

Use the same authenticated destination server for the entire upload.
Use `import` when verified registration would exceed the per-request
budget. Send only the following fields in `modelJson`.

| Field | Rule |
|---|---|
| `action` | `import` |
| `offset` | Start with integer 0. Then echo the acknowledged `nextOffset`. |
| `chunk` | Next string of 1–16,384 UTF-16 code units. Never split a Unicode character. |
| `totalChars` | Fixed integer length of the full text in UTF-16 code units, at most 2,097,152. |
| `definitionSha256` | Same lowercase SHA-256 of the complete UTF-8 text on every page. |
| `uploadId` | Omit on the first page. Echo the server-issued ID on every subsequent page. |

Account for escaping and JSON-RPC framing when choosing page size. A partial
acknowledgement has `complete=false`, `uploadId` and `nextOffset`. The server
does not expose a model until the final page passes checksum verification
and normal registry validation. Require `complete=true`, the expected
digest and a `modelId` before using that handle. An existing identical
definition retains its revision. An edited handle with different content
returns `MODEL_CONTENT_CONFLICT`. Registration does not run a simulation.

Send `cancelImport` with only `uploadId` to discard a partial transfer.
Incomplete uploads are limited to two per owner within a tenant, four per
tenant and eight per server. Each expires ten minutes after its first page.
The next import or cancellation reclaims expired buffers. Restart loses
all staged data. Unauthenticated desktop callers share one anonymous scope.

- `INVALID_IMPORT` rejects malformed pages. `IMPORT_CONFLICT` rejects an
  unexpected offset, digest or total without appending anything.
- `UPLOAD_LIMIT` means finish or cancel pending work before starting more.
- `UNKNOWN_UPLOAD` covers expired, foreign, cancelled and consumed IDs.
  A terminal page consumes the buffer even on checksum or validation failure.
  If acknowledgement is lost, cancel any remaining partial transfer and start
  at zero. Retrying identical content uses the normal registration rules.

See [the executable transfer example](tests/protocol/test_model_registry_protocol.py)
for independent hashing, page acknowledgements and verification after restart.

### Saved projects

Use this optional feature for a self-contained definition that must survive
a normal restart of one server. For transfer between hosts use export and
import. For E300 assets use the portable case workflow with explicit decks.
A project cannot resolve a reference to a file on a previous machine.

1. Call `saveProject` with the working handle and its current `baseRevision`.
   Keep the server-issued `projectId`, integer `projectRevision` and
   `definitionSha256`. A new project starts at 1.
2. Edit the working model normally. To append, also pass `projectId` and
   the latest `projectRevision` to `saveProject`. A stale working revision
   returns `REVISION_CONFLICT`. A stale project head returns `PROJECT_CONFLICT`.
   Review the newer definition before retrying. Successful saves never
   overwrite earlier revisions.
3. After restart, use `listProjects` as the same caller. Each entry gives
   the latest saved revision, name, version and digest. Use `openProject`
   with the ID and any saved revision number. Missing and foreign revisions
   return `UNKNOWN_PROJECT`. An invalid checksum returns `PROJECT_CORRUPT`.
4. Use the new `modelId` at working revision 1. Call `runProcess` to solve.
   Opening twice gives independent scenarios. Deleting a working handle
   leaves saved revisions intact. A project saves exact UTF-8 definition
   text, name and version only. No patch history, results, control state,
   transient checkpoint or native object archive is loaded.

**Operator configuration**

Project storage is disabled by default (`PROJECTS_DISABLED`). Supply the JVM
property `-Dneqsim.mcp.projectDirectory=/absolute/private/directory` with an
existing operator-owned directory on persistent storage. Restrict permissions
to the server account. Use a dedicated directory outside all upload, state
and shared file roots. Never allow client writes there. The embedded H2
database uses the fixed basename `models`. Run one process per store. Protect
the volume and its backups as sensitive data. A checksum detects corruption
and cannot establish authorship. Back up or retire the database offline.

Authenticated callers are scoped by tenant and credential identity, including
issuer for token subjects. Rotating an API key changes its scope. For a private
single-user desktop only, `-Dneqsim.mcp.allowAnonymousProjects=true` also
enables one shared anonymous namespace. Leave this off on hosted services.
No project command accepts a directory, owner, file path or connection string.

The maximum definition is 4 MiB. Name and version are each at most 128 UTF-16
units. Each owner has 32 projects, 128 total revisions and 32 MiB of logical
definition bytes. The store permits 1024 revisions and 256 MiB in total.
Database overhead is additional. `PROJECT_LIMIT` never evicts prior data.
There is no remote purge. `PROJECT_STORE_ERROR` requires operator inspection.
Any nested `e300FilePath` returns `EXTERNAL_ASSET_REQUIRED` without opening
the file. Storage validation does not establish physical validity.

### Working handle rules

- Handles issued by `register` are **content-addressed** — registering identical content returns the
  existing handle while the definition still matches. If that handle has been
  revised to different content, registration returns `MODEL_CONTENT_CONFLICT`
  instead of handing back a model with different operating conditions.
- `revise` keeps the handle stable and increments `revision`, giving results a
  revision to cite.
- A value is treated as a handle only when it starts with `model_`. Inline JSON
  and file-path inputs are unaffected, so this is a widening, not a breaking
  change.
- Handles resolve only within the calling principal's tenant. An unknown or
  out-of-tenant handle returns an actionable error rather than silently falling
  through to a parse failure.
- Working handles are in-process. Only explicitly saved projects persist.

Tools accepting a handle: `runProcess`, `validateInput`, `listSimulationUnits`,
`listUnitVariables`, `getSimulationVariable`, `setSimulationVariable`,
`saveSimulationState`, `diagnoseAutomation`, `getAutomationLearningReport`,
`getAdjustableParameters`, `runProcessLoop`.

`getSimulationVariable` accepts a single dot-notation address or a JSON array encoded
as a string in `address`. Each of the 1–64 objects has an `address` and an optional
`unit` overriding the call’s default. All rows use one solved model. Check `status`
and `data.failedCount` before consuming `data.readings`. Failed rows have a code
and no value. Successful rows retain their order even if another lookup fails.

Use the same registered `modelId` as `processJson` for `listSimulationUnits`,
`listUnitVariables` and `getSimulationVariable`. Sequential calls reuse the solved
flowsheet while it remains cached for the same caller and revision. A revision
invalidates the solve. Discover the addresses again if equipment or outlets change.
Inline definitions still run independently on each call.

### Caller Identity and State Scoping (v1.8)

Credentials are never accepted as tool arguments. The transport resolves the
caller once per request and binds a principal (subject, tenant, roles, issuer)
that the governance layer evaluates.

| Transport | Identity source |
|-----------|-----------------|
| HTTP (`enterprise` profile) | OIDC bearer token claims |
| STDIO | `NEQSIM_MCP_API_KEY` environment variable |
| Local desktop | Anonymous — enforcement disabled by default |

Server state is scoped to that principal:

- **Sessions** are owned by the authenticated subject. A client-supplied
  `ownerId` is ignored when authenticated, and listing shows only the caller's
  own sessions.
- **Streaming operations** can be polled, cancelled and listed only by their
  owner.
- **Registered models and saved projects** are scoped to the caller within the tenant.
- **One-shot approvals** are bound to the principal they were granted for.
- **Audit entries** record subject and tenant.

When enforcement is enabled, `manageSecurity` remains reachable so an operator
can inspect or disable enforcement, but its privileged actions
(`createApiKey`, `revokeApiKey`, `setConfig`, `getAuditLog`, `getRateLimits`)
require the configured admin token.

### Execution Limits (v1.8)

Asynchronous work runs on a bounded pool with a wall-clock timeout and a
per-principal concurrency cap, so one caller cannot starve the server and a
non-converging run cannot hold a worker indefinitely.

| Setting | Environment variable | Default |
|---------|----------------------|---------|
| `neqsim.mcp.workers` | `NEQSIM_MCP_WORKERS` | CPU count, clamped 2..16 |
| `neqsim.mcp.operationTimeoutSeconds` | `NEQSIM_MCP_OPERATION_TIMEOUT_SECONDS` | 900 |
| `neqsim.mcp.maxOperationsPerPrincipal` | `NEQSIM_MCP_MAX_OPERATIONS_PER_PRINCIPAL` | 5 |

An operation exceeding its timeout is cancelled and reported with status
`timed_out`. Exceeding the per-principal cap returns a `CONCURRENCY_LIMIT`
error rather than queueing. Active limits are reported by `getCapabilities`
under `modelLifecycle.executionPolicy` and by `streamSimulation(action='list')`.

`streamSimulation` also applies fixed request bounds: 1–1000 parametric
points, 1–10,000 dynamic time steps, 1–1000 Monte Carlo iterations, a 256 KiB
dynamic process definition, and at most 100 result records per poll. Invalid
variables, units, ranges, distributions, compositions, process definitions,
timings, and negative poll cursors fail closed before background work is
registered. Retained terminal results do not consume the 20-operation global
active-work allowance. Operations and results are in-process and
principal-scoped; they are not durable or distributed. Cancellation and timeout
remain cooperative, not hard process isolation. The detailed evidence and
advisory boundary are recorded in
`docs/evidence/STREAMING_SIMULATION_CONTRACT.md`.

`runCapability(action='invoke')` has a separate five-second in-process worker budget for bounded
static calculations. It rejects MCP runners and dispatchers, raw generic containers, requests over
64 KiB, argument arrays over 4096 elements, and results over 256 KiB. Conversion and serialization
are included in that budget. Cancellation uses Java interruption and is cooperative, not a hard
process kill; calculations that may run for a long time or ignore interruption must use a curated
runner, `runProcess`, or an isolated external execution environment.

### Transport Security & Observability (opt-in)

The HTTP transport supports two enterprise-grade, transport-layer capabilities
that complement the application-level governance described above. Both are
**disabled by default** so the server starts with no external dependencies, and
both activate together under the Quarkus `enterprise` profile
(`-Dquarkus.profile=enterprise` or `QUARKUS_PROFILE=enterprise`).

| Capability | Default | Enable | Purpose |
|------------|---------|--------|---------|
| OIDC bearer-token auth | off (`quarkus.oidc.tenant-enabled=false`) | `enterprise` profile + `quarkus.oidc.auth-server-url` and `quarkus.oidc.client-id` | Authenticate `/mcp` requests against an enterprise identity provider |
| OpenTelemetry tracing | off (`quarkus.otel.sdk.disabled=true`) | `enterprise` profile + OTLP endpoint (`quarkus.otel.exporter.otlp.traces.endpoint`) | Export distributed traces for governance/observability |

These are transport-level concerns and do **not** change the tool contract,
response envelope, or governance enforcement. They apply only to the HTTP
transport; the STDIO transport is unaffected.

Hosting the server for a remote MCP client (for example Microsoft Copilot
Studio) additionally requires, per the MCP Streamable HTTP specification, a
public HTTPS endpoint, authentication on every connection, and strict `Origin`
validation. The `enterprise` profile provides these: it binds `0.0.0.0`,
requires an authenticated principal on `/mcp`, redirects insecure requests, and
restricts CORS to the explicit allowlist in `NEQSIM_MCP_ALLOWED_ORIGINS`. That
allowlist is the `Origin` gate against DNS-rebinding and must never be widened
to `*`. Note that the identity established here is what
[Caller Identity and State Scoping](#caller-identity-and-state-scoping-v18)
consumes, so transport configuration does affect which state a caller can reach.

### Industrial Core Toolset

These 24 tools form the approved industrial subset for governed deployments.
The industrial core toolset represents tools intended for controlled engineering use.
These tools vary in validation maturity and should be interpreted according to their
benchmark trust metadata.

Each has documented validation basis, known accuracy bounds, and clear
error/warning behavior:

```
runFlash, runProcess, calculateStandard,
getPropertyTable, getPhaseEnvelope, validateInput, validateResults,
searchComponents, getCapabilities, getExample, getSchema,
getBenchmarkTrust, checkToolAccess, manageIndustrialProfile,
listSimulationUnits, listUnitVariables, getSimulationVariable,
getAdjustableParameters, compareSimulationStates, diagnoseAutomation,
getAutomationLearningReport, getProgress, manageModel, inspectApi
```

Tools such as `runFlowAssurance`, `runWaterHammer`, `runMaterialsReview`, `crossValidateModels`, `runParametricStudy`,
`runBatch`, `sizeEquipment`, `compareProcesses`, and `generateReport` are
available as **Advanced** tools and may be promoted to the core as formal
qualification evidence is added.

### Governance Tools (Stable)

Governance tools provide visibility into access control, validation maturity,
and deployment configuration.

| Tool | Status | Since | Description |
|------|--------|-------|-------------|
| `manageIndustrialProfile` | **Stable** | v1.2 | Deployment profiles, tool access, validation enforcement |
| `getBenchmarkTrust` | **Stable** | v1.2 | Per-tool validation status, accuracy bounds, limitations |
| `checkToolAccess` | **Stable** | v1.2 | Pre-flight tool access check for governed deployments |

### Auto-Validation Pipeline

When auto-validation is enabled (default in all modes), selected
CALCULATION tools automatically append an `"autoValidation"` block to the
response:

In governed deployment profiles, validation is automatically applied and cannot
be disabled.

Validation results include:

- Convergence status
- Consistency checks
- Known limitations
- Warnings for out-of-range conditions

```json
{
  "autoValidation": {
    "validationContext": "process",
    "totalFindings": 1,
    "errors": 0,
    "warnings": 1,
    "infos": 0,
    "warningCount": 1,
    "checksRun": 2,
    "checks": ["TEMPERATURE_RANGE", "PRESSURE_RANGE"],
    "passed": true,
    "verdict": "PASS_WITH_WARNINGS — 1 warning(s). Review before finalizing design.",
    "findings": [
      { "code": "LOW_TEMPERATURE", "severity": "WARNING", "message": "...", "remediation": "..." }
    ]
  }
}
```

`checks` lists the rules that found a value to check. When there are none, the verdict starts with
`NOT_CHECKED` and `passed` is `false`: the result is neither approved nor rejected.

Auto-validated tools: `runFlash`, `runProcess`, `runPVT`, `runFlowAssurance`,
`runWaterHammer`, `runMaterialsReview`, `calculateStandard`, `runPipeline`.

### Benchmark Trust Metadata

The `getBenchmarkTrust` tool returns per-tool validation metadata:

| Field | Description |
|-------|-------------|
| `maturityLevel` | `VALIDATED`, `TESTED`, or `EXPERIMENTAL` |
| `validationCases` | Reference cases with expected results |
| `accuracyBounds` | Typical accuracy ranges (e.g., density ±0.5%) |
| `knownLimitations` | Conditions where results are unreliable |
| `unsupported` | Explicitly unsupported scenarios |

**Maturity levels:**

| Level | Meaning |
|-------|---------|
| `VALIDATED` | Verified against NIST/experimental data; suitable for design decisions |
| `TESTED` | Tested against literature/industry cases; suitable for screening studies |
| `EXPERIMENTAL` | Functional but limited validation; use for exploration only |

**Tool maturity classification:**

- **Qualified:** Validated against reference data and suitable for governed use
- **Engineering:** Generally applicable but with limited validation coverage
- **Experimental:** Research-grade, not intended for production use

## Experimental flowsheet studies

The desktop experimental tier adds `characterizeFluid`, `runOptimization`, and
`checkProductSpecs` (74 tools overall). The two process tools take `studyJson`
and share the bounded `FlowsheetStudy` evaluator, so a constraint is checked on
the same canonical `ProcessSystem` basis as the grid search. Product screening
performs one evaluation; optimization accepts only a deterministic grid and at
most 256 independent trials. Each accepted trial must complete without process
warnings or errors and pass the canonical solved, completion, and unit
mass-balance gates. Unknown fields, constraints without a numeric `min` or `max`
and units that do not fit the method are refused before the first trial. Use
`"readOnly": true` to read a value without a limit.

The `CCT_C` and `CCB_bara` product checks require extrema from the product
composition. When the envelope trace excluded aqueous components, the
corresponding row is uncalculated. A fixed-pressure hydrocarbon dew point
can still establish that a `CCT_C` upper limit is exceeded.

Inventory 1.52 classifies the two process tools as `CONTRACT_TESTED` software
contracts; neither has a qualified engineering-accuracy benchmark. Inventory
1.53 separately classifies `characterizeFluid` as `CONTRACT_TESTED` against one
public Volve bottle, same-bottle holdouts and E300 replay. That bounded record
does not establish uncertainty, independent validation or general fluid
accuracy. The flowsheet contract does not establish product
specification completeness, governing limits, arbitrary-input convergence, a
local or global optimum, economic truth, safe operating limits, plant or
control authority, certification, or accountable approval. See
[the bounded flowsheet-study evidence](docs/evidence/FLOWSHEET_STUDY_CONTRACT.md),
[the fluid-characterization evidence](docs/evidence/FLUID_CHARACTERIZATION_CONTRACT.md),
and [screening examples](../devtools/process_capacity_basis.md).

## PVT experiment inputs and result rows

Pass a JSON object as `pvtJson` to `runPVT`. Set `experiment`, `temperature_C` and `pressure_bara`.
For database fluids, provide a `components` mole-fraction map and optionally `model` and `mixingRule`.
For a characterized fluid, pass the complete `characterizeFluid` result's `data.e300` string as `e300`
and omit `components`, `model` and `mixingRule`. The inline deck carries the overall feed, EOS and
binary interactions. Reported phase compositions such as `after.oilMolPct` lack the cut properties.
The experiment uses its request temperature and pressure. The two reservoir conditions default to
100 °C and 100 bara. Legacy `temperature` and `pressure` accept values in K and bara or
objects with value and unit. Use just one spelling for each condition.

| Experiment | Fields inside `experimentConfig` | Example name for `getExample` with category `pvt` |
| --- | --- | --- |
| CME | `pressures_bara` in measurement order | `cme-oil` |
| CVD | Strictly decreasing `pressures_bara` | `cvd` |
| differentialLiberation | Strictly decreasing `pressures_bara` | |
| viscosity | `pressures_bara` in measurement order | |
| separatorTest | Nonempty `stages` in separation order. Each needs `pressure_bara` and either `temperature_C` or `temperature_K` | `separator-test` |
| GOR | Same stage format, with independent flashes instead of sequential gas removal | |
| swellingTest | `injectionGas` component map and `cumulativeMolePercInjected`, nondecreasing mole percentages relative to initial oil moles | `swelling` |
| saturationPressure, saturationTemperature | Omit the configuration. Supply the fixed temperature or pressure at the top level | `saturation-pressure` |

Specify each schedule once. Flat `pressures` and `pressures_bara` work alongside
the legacy spellings `experimentConfig.pressures` and `experimentConfig.pressure_bara`
as alternatives for the pressure array. A top-level `pressure_bara` is always the
initial pressure. Flat `separatorConditions`, `injectionGas` and
`cumulativeMolePercInjected` remain supported. The default CME, CVD and differential
liberation grid has eight distinct points from 381.5 to 49.3 bara. Viscosity and
GOR default to the initial conditions. For swelling, the runner disables the
multiphase check on its own fluid for the oil bubble-point calculation. Do not
use this route to establish stability against a second liquid.

Read `data.pressures_bara` alongside each pressure scan or separator result.
Stage temperatures are in `temperatures_K`. Swelling returns the injection
schedule and `saturationPressures_bara`. The viscosity experiment reports cP
(1 Pa s = 1000 cP), with nulls for absent phases. Earlier runner builds put
unconverted Pa s values in the cP fields. Check the runner revision before
comparing archived data.

`data.saturationPointType` is `BUBBLE_POINT`, `DEW_POINT`, `OTHER` (for example a boundary with a
water phase) or `NOT_FOUND`. All experiments search between 1 and 1000 bara:

- `saturationPressure` and `saturationTemperature` return the error `NO_SATURATION_POINT` when the
  fluid has no phase boundary in the searched range. They never return the end of the range.
- `CME` and `CVD` then leave out `saturationPressure_bara` and give null for `relativeVolume`. Density,
  Z and other absolute results are still valid. The quality gate is `warning`, with the reason in
  `warnings`. `CVD` returns an error when the fluid also splits into phases at a requested pressure.
- `differentialLiberation` refuses a gas or a gas condensate. Use `CVD` for these.

An unknown `model` returns the error `UNKNOWN_MODEL` instead of an SRK result. A missing or nonfinite
main result, such as Bo in a differential liberation, also returns an error.

For `separatorTest`, `GOR` holds the gas from each stage only. `stockTankGOR` is the gas released in
the stock tank at 15 °C and 1.01325 bara, and `totalGOR` is the sum of all stages and the tank.
`stockTankOilDensity` is in kg/m3. When the request has a reservoir temperature and the fluid has a
bubble point there, `BoAtBubblePoint` is the oil volume at the bubble point per volume of stock-tank oil.
`data.units` states the unit of each result.

For CME, `viscosity` in Pa s and `isoThermalCompressibility` in 1/bar are
single-phase columns. Multiphase rows contain JSON null. Use
`oilViscosity_Pa_s` and `oilDensity_kg_m3` where oil is present.
Legacy `density` reports phase zero, which may change identity. Liquid relative
volume is a percentage and total relative volume is a ratio. Nonfinite array
entries become null without shifting row positions. Do not treat null as zero.


## Wax appearance temperature window

For `runFlowAssurance` with `analysis: "waxAppearance"`, the optional
`temperatureRange` object accepts `startC`, `endC` and `stepC` (default 5 °C).
A numeric onset requires a bracket within the sampled range. If the warm boundary
already contains wax or no wax is found across the sampled grid, the result has
status `partial` and a warning. `waxOnsetStatus` distinguishes those cases,
a bracketed onset, a fluid without wax formers, and a failed flash search.
`warmBoundary` and `coldBoundary` retain raw wax mass fractions. The onset is
unavailable outside a valid bracket. Calibration and profile margins still
require a numeric onset.


## Parametric study status and unread outputs

The cases decide the status of `runParametricStudy`. `status` is `error` only when no case converged
(`NO_CASE_CONVERGED`) or when no requested output has a value in any converged case (`OUTPUT_NOT_READABLE`).
Failed cases and single outputs without a value give `status: success` with the quality gate `warning`.

`cases[].outputs` holds only requested addresses with a value. `cases[].outputErrors` maps the other addresses to the
reason, and replaces the former `<address>_error` keys inside `outputs`. `unreadOutputs` lists each such address once
with `reason`, `casesWithoutValue`, `closestAddresses` and `unitAddresses`. These fields are absent when every output
was read. A swept value outside the physical limits of `runProcessLoop` fails its own case.

A `unit` that does not belong to its output or sweep, such as `bar` for a power, stops the study with
`UNSUPPORTED_UNIT` and no cases. `outputUnits` maps each output that was read to its unit, also when no unit was
requested. Each `outputSummary` entry uses that same unit. Efficiency and valve-opening bounds are evaluated
in the explicit fraction or percentage unit (for example, 80% and 0.8 are equivalent). `getSimulationVariable` refuses such a unit with the category `UNKNOWN_UNIT`, or with
`INVALID_ADDRESS_OR_UNIT` in a batch, and evaluation trials list the read-back in `readbackErrors`.
