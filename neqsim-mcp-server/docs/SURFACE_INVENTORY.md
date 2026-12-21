# MCP published-surface inventory

This inventory records the public MCP protocol surface on campaign issue #3153's Phase 0
baseline. The focused protocol regression in `tests/protocol/test_mcp_server.py` obtains every entry through the
running server's standards-conforming list operations; it does not infer publication from a
manually maintained Java method list.

All focused `tests/protocol/test_*_protocol.py` harnesses freeze the same current inventory
as the primary harness: version `1.53`, 54 contract-tested tools and 0 confirmed
gaps. `tests/documentation/test_phase0_documentation.py` checks these executable expectations before
packaging, so a promotion cannot leave a later protocol step on an older baseline.
Per-tool evidence counts and historical promotion records remain independent.

| Surface | Count | Protocol evidence | Authoritative implementation |
| --- | ---: | --- | --- |
| Tools | 74 | `tools/list` | `NeqSimTools` MCP annotations |
| Static resources | 7 | `resources/list` | `NeqSimResources` MCP annotations |
| Resource templates | 7 | `resources/templates/list` | `NeqSimResources` MCP annotations |
| Guided prompts | 9 | `prompts/list` | `NeqSimPrompts` MCP annotations |
| Schema entries | 74 tools / 148 documents | `resources/read` | `SchemaCatalog` |
| Example entries | 24 categories / 117 documents | `resources/read` | `ExampleCatalog` |
| Tool implementations | 74 bindings / 62 classes | `getCapabilities.implementationInventory` | `McpImplementationInventory` |
| Factory equipment | 207 types | `getCapabilities.implementationInventory` | `EquipmentFactory` |
| Engineering report paths | 2 | `getCapabilities.implementationInventory` | `ReportRunner`, `TaskWorkflowBridge` |
| MCP Java test classes | 88 | `getCapabilities.phase0EvidenceInventory` | `neqsim-agentic/src/test/java/neqsim/mcp/**/*Test.java` |
| MCP protocol scenarios | 103 | `getCapabilities.phase0EvidenceInventory` | `tests/protocol/test_mcp_server.py` |
| Focused API protocol scenarios | 3 | `getCapabilities.phase0EvidenceInventory` | `tests/protocol/test_inspect_api_protocol.py` |
| MCP guides | 8 | `getCapabilities.phase0EvidenceInventory` | Core guides, foundation traceability, fixtures, baseline harness, and campaign matrix |
| Explicit benchmark-trust pages | 20 of 74 tools | `getBenchmarkTrust` and `getCapabilities.phase0EvidenceInventory` | `BenchmarkTrust` |
| Trust coverage records | 74 = 20 explicit benchmark + 54 bounded contract-tested software contracts + 0 confirmed gaps | `getCapabilities.phase0EvidenceInventory` | `BenchmarkTrust`, `McpImplementationInventory`, MCP contract tests |
| Contract-promotion candidates | 0 | `getCapabilities.phase0EvidenceInventory` | No candidate is queued in inventory 1.53; any future promotion must move machine-readable coverage and primary protocol accounting atomically |

The tool regression asserts the exact 74-name set grouped by its current trust tier. It also calls
`getCapabilities` and requires `toolCatalogCoverage.complete`, equal published and described tool
counts, and empty missing/undeclared descriptor lists. That reconciles transport publication with
the governance and capability registries without introducing a second MCP-only simulator.

## Resources

| Static resource | Resource template |
| --- | --- |
| `neqsim://components` | `neqsim://components/{name}` |
| `neqsim://data-tables` | `neqsim://materials/{type}` |
| `neqsim://example-catalog` | `neqsim://examples/{category}/{name}` |
| `neqsim://models` | `neqsim://api/{className}` |
| `neqsim://schema-catalog` | `neqsim://schemas/{tool}/{type}` |
| `neqsim://setup-templates` | `neqsim://setup-templates/{id}` |
| `neqsim://standards` | `neqsim://standards/{code}` |

The two columns are independent inventories; rows do not imply a one-to-one relationship.

## Schemas and examples

Every one of the 74 schema-backed tool names has an input and output document at the canonical
`neqsim://schemas/{tool}/input` and `neqsim://schemas/{tool}/output` resource URIs. The protocol
regression reads all 148 documents and requires each to decode as a JSON Schema object with a
top-level `properties` map. It also requires the schema catalog's URI fields to match the requested
resource exactly, preventing stale or redirected catalog entries from passing silently.

The example catalog contains 117 entries across 24 categories. Seventy-four are canonical
`tool/{schema_tool_name}` starters, and their names must exactly equal the schema catalog names.
The regression reads every catalog entry through `neqsim://examples/{category}/{name}` and requires
valid JSON objects. Domain examples remain representative inputs or contract-level starters; their
presence does not by itself establish scientific validation, benchmark maturity, or fitness for a
specific facility decision.

## Implementation, equipment, and reporting traceability

`getCapabilities.implementationInventory` preserves a compact exact binding from every one of the
74 public MCP tools to the Java class that performs its work. The 74 bindings currently resolve to
62 implementation classes. Contract tests require the registry to have no missing or undeclared
tool and load every named class from the running NeqSim version. This supplements the existing
`runnerClass` descriptor: server-facade tools retain that compatibility field while
`implementationClass` identifies the actual catalog, runner, registry, validator, or policy class.

Process construction continues through the canonical
`neqsim.process.equipment.EquipmentFactory` and
`neqsim.process.processmodel.JsonProcessBuilder`. The inventory exposes the same 207 name-only
factory-supported equipment types as `processJsonContract.supportedEquipmentTypes`; it does not
claim that every type has the same input grammar, validation maturity, or multi-port construction
support. Equipment requiring additional constructor context remains outside this name-only list.

Two bounded reporting paths are explicit:

| Path | MCP tool | Implementation | Output boundary |
| --- | --- | --- | --- |
| Engineering report | `generateReport` | `ReportRunner` | Markdown, tables, chart data, validation, and summary in the MCP response |
| Task-workflow handoff | `bridgeTaskWorkflow` | `TaskWorkflowBridge` | `results.json`-compatible handoff for a separately reviewed rendering step |

Neither path writes to a live plant system. The direct path does not persist a file, and the bridge
does not claim that an external Word/HTML artifact has been generated or engineering-approved.

## Tests, guides, and known limitations

`getCapabilities.phase0EvidenceInventory` freezes the remaining source-evidence dimensions of the
Phase 0 inventory. The exact current source contains 88 JUnit test classes under
`neqsim-agentic/src/test/java/neqsim/mcp`, 103 named scenarios in the primary real-STDIO JSON-RPC harness
`neqsim-mcp-server/tests/protocol/test_mcp_server.py`, and three focused packaged-MCP API-inspection scenarios in
`neqsim-mcp-server/tests/protocol/test_inspect_api_protocol.py`. The primary protocol regression independently
recounts its source tree and fails if the manifest drifts. The dependency-free
`tests/documentation/test_phase0_documentation.py` check also reconciles the primary scenario count with the Java
inventory and this guide before packaging; the focused harnesses are separately
executed by the read-only `MCP protocol qualification` workflow. The validation-profile and
automation-advisory harnesses add bounded software-contract scenarios but do not alter the frozen
primary-scenario count. These counts identify evidence locations; they are not a claim that a test
ran or passed. Exact-head CI and recorded command output remain the execution evidence.

The eight MCP guides have distinct roles:

| Guide | Role |
| --- | --- |
| `neqsim-mcp-server/README.md` | Installation, profiles, tools, workflows, testing, and troubleshooting |
| `neqsim-mcp-server/MCP_CONTRACT.md` | Versioning, stability, envelopes, governance, security, and trust metadata |
| `neqsim-mcp-server/docs/API_REFERENCE.md` | Parameters, schemas, examples, resources, and selected result contracts |
| `neqsim-mcp-server/docs/SURFACE_INVENTORY.md` | Exact protocol, implementation, equipment, reporting, and evidence inventory |
| `neqsim-mcp-server/docs/FOUNDATION_TRACEABILITY.md` | Merged foundation capability evidence and remaining boundaries |
| `neqsim-mcp-server/docs/ACCEPTANCE_FIXTURES.md` | Four public synthetic scales and canonical execution routes |
| `neqsim-mcp-server/docs/ACCEPTANCE_BASELINES.md` | Bounded exact-run measurements, interpretation limits, and explicit evidence gaps |
| `neqsim-mcp-server/docs/CAMPAIGN_MATRIX.md` | All 66 campaign criteria and discipline-level trust maturity with explicit gaps |

The default response-size guard may omit large capability-catalog sections when the full manifest
exceeds 300 KiB. It retains `implementationInventory` and `phase0EvidenceInventory` because those
contracts have no equivalent selective-retrieval routes. Omitted catalog detail remains identified
in `truncation` and can be queried through `getSchema`, `getExample`, `getBenchmarkTrust`, and the
MCP catalog resources.

`BenchmarkTrust` currently contains 20 tool-specific numerical/engineering trust pages with 64
known-limit entries and 30 validation cases, of which 5 name a concrete `verifiedBy` test. The
other 54 published tools still use the compatibility-level generic `TESTED` benchmark fallback
from `getBenchmarkTrust`.

Phase 0 does not equate that generic benchmark fallback with an unresolved scientific gap when the
tool's qualified scope is a bounded software contract. `knownLimitations.coverageRecords` contains
one deterministic record for every published tool and uses three bounded states:

- `EXPLICIT_TRUST` — a tool-specific `BenchmarkTrust` page exists, with its declared maturity and
  counts for validation cases, verified cases, limitations, and unsupported conditions;
- `CONTRACT_TESTED` — bounded MCP software-contract behavior has direct source, regression, and
  real-protocol evidence listed in `contractEvidenceSources`. This applies to capability/schema/
  example discovery, trust-catalog retrieval, industrial-profile access/governance policy,
  component-name search, read-only data-catalog discovery, bounded progress retrieval,
  validation-profile governance, bounded runtime API inspection, the reusable model-registry
  lifecycle, the canonical-process session lifecycle, persisted-state lifecycle,
  adjustable-parameter discovery, process-local plugin execution, bounded runtime-capability discovery and invocation, and the five automation advisory
  discovery/read/diagnostic contracts. It does not validate advertised calculations, database
  contents, standards applicability, EOS accuracy, scientific claims inside trust pages, numerical
  model accuracy, calculation convergence, cancellation, durability, deployment isolation,
  external identity or authorization, facility topology completeness, a facility deployment,
  plant authority, or accountable engineering approval; or
- `CONFIRMED_GAP` — no tool-specific benchmark trust page or bounded software-contract
  classification closes the gap. The record names the implementation class, retains the
  compatibility maturity, and explicitly states that generic `TESTED` is not benchmark, accuracy,
  applicability, or no-limitations evidence.

Accordingly, `coverageComplete=true` means all 74 published tools have an explicit trust-coverage
classification. It does **not** mean the MCP surface is scientifically validated: no record remains
`CONFIRMED_GAP`, all fifty-four generic records are `CONTRACT_TESTED`,
`scientificValidationComplete=false`, and the
overall Phase 0 `complete` flag remains false. The benchmark registry itself remains unchanged at
20 explicit pages and 54 generic benchmark fallbacks, so existing benchmark-report accounting and
protocol contracts are preserved.

### Promoted read-only catalog contracts

The two evidence-qualified candidates from inventory version 1.9 were promoted atomically to
`CONTRACT_TESTED`. The promotion changed only the non-numerical trust classification and its
frozen protocol accounting:

| Tool | Direct evidence | Boundary |
| --- | --- | --- |
| `searchComponents` | `ComponentQuery`, `ComponentQueryTest`, and real MCP searches for exact, partial, empty, and no-match queries | Component lookup behavior only; no thermodynamic calculation or component-property-model validation |
| `queryDataCatalog` | `DataCatalogRunner`, `DataCatalogRunnerTest`, and real MCP EOS/component-family catalog calls | Read-only catalog dispatch/retrieval only; no database-content, standards-applicability, EOS-accuracy, materials, or design validation |

Their full source lists and boundaries are carried directly on their `coverageRecords` entries.
The generic `BenchmarkTrust` registry is unchanged, and neither promotion adds an engineering
accuracy claim.

### Promoted progress-retrieval contract

Inventory version 1.12 promotes `getProgress` to `CONTRACT_TESTED` using the already merged bounded
evidence: `ProgressTracker`, the focused lifecycle regression in
`McpEvidenceInventoryFoundationTests`, the real-MCP `getProgress(action=listActive)` scenario, and
`docs/evidence/PROGRESS_RETRIEVAL_CONTRACT.md`. The machine-readable classification and packaged
protocol expectation move together on the same exact head, changing coverage accounting from
20/8/43 to 20/9/42.

This is a software-contract classification only. It covers active-operation discovery, point
retrieval, milestone visibility, successful completion state, missing-operation errors, and
real-protocol `listActive` retrieval. It does not validate the underlying calculation, convergence,
cancellation, durability across process restarts, deployment isolation, authorization, delivery
guarantees, or plant authority.

### Promoted runtime API-inspection contract

Inventory version 1.15 promotes `inspectApi` to `CONTRACT_TESTED` after the transport-qualified
candidate from version 1.14 completed its atomic classification gate. Current source confines
runtime reflection to fully qualified `neqsim.*` classes, a small explicit common-class map, and
canonical `EquipmentFactory` aliases. `ApiKnowledgeRunnerTest` covers representative alias/class
resolution, member filtering and source pointers, and rejects `java.lang.Runtime`; the MCP server
facade preserves normal access enforcement and the standard response envelope.

`tests/protocol/test_inspect_api_protocol.py` starts the packaged STDIO server and calls `inspectApi` through
`tools/call`, requiring `ProcessModel` to resolve to the exact runtime class with a filtered public
`run` method and requiring `java.lang.Runtime` to fail closed. It also calls `getCapabilities` and
now reconciles inventory 1.53 with 20/54/0 coverage accounting while retaining
`inspectApi=CONTRACT_TESTED`. The primary `tests/protocol/test_mcp_server.py` independently includes `inspectApi`
among its fifty-four bounded software contracts and requires no confirmed gap. The read-only
`MCP protocol qualification` workflow builds the exact NeqSim/MCP artifacts and executes the
focused scenarios on pull requests and `master`.

This is discovery-contract evidence only. The inspected method is not executed, arbitrary JVM
reflection remains outside the accepted boundary, and no thermodynamic/process accuracy or
engineering applicability claim is added. The detailed evidence and safety boundary are recorded
in `docs/evidence/API_INSPECTION_CONTRACT.md`.

### Promoted validation-profile contract

Inventory version 1.17 promoted `manageValidationProfile` to `CONTRACT_TESTED` after the
promotion-ready candidate from version 1.16 completed its atomic classification gate. Merged PR
#3266 established the bounded Java and real packaged-MCP evidence: built-in profile discovery,
structural preservation of validation metadata, isolated custom-profile create/activate/read/delete
lifecycle with recovery to `generic`, equipment-standard retrieval, and fail-closed mutation
errors. The focused protocol harness verifies the promoted coverage state through
`getCapabilities`, while the primary `tests/protocol/test_mcp_server.py` now includes
`manageValidationProfile` in its thirty-four bounded software contracts and requires 17 confirmed
gaps.

This is software/governance evidence only. The named standards and design factors are not asserted
to be current, complete, legally applicable, licensed for redistribution, or correct for a real
facility; `validateWithProfile` scientific correctness, persistence, multi-tenant isolation,
external authorization, and plant authority remain outside the evidence boundary. Its historical
promotion moved coverage from 20/10/41 to 20/11/40. Current inventory 1.42 retains that contract
alongside the later automation, model-registry, and session-lifecycle promotions below. See
`docs/evidence/VALIDATION_PROFILE_CONTRACT.md`.

### Promoted automation advisory contracts

Inventory version 1.18 atomically promotes `listSimulationUnits`, `listUnitVariables`,
`getSimulationVariable`, `diagnoseAutomation`, and `getAutomationLearningReport` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving overall Phase 0 accounting from 20/11/40 to 20/16/35.
Merged #3302 established direct Java and packaged-MCP evidence for the three discovery/read tools;
merged #3309 established the same bounded evidence for diagnostic and learning-report retrieval.
That promotion moved the five machine-readable coverage records, the focused
`tests/protocol/test_automation_read_protocol.py` assertions, and the authoritative `tests/protocol/test_mcp_server.py`
accounting together on one exact head.

All five routes resolve the supplied definition or model handle through the canonical solved
NeqSim `ProcessSystem` and use `ProcessAutomation`/`AutomationDiagnostics`; no MCP-only simulator
or second process representation is added. The contract covers unit discovery, variable registry
metadata, addressed variable-read routing and requested-unit handling, standard envelope/provenance/
validation/quality-gate preservation, structured advisory diagnostics, fresh-process learning-report
shape, fail-closed inputs, and packaged transport.

For `getSimulationVariable`, the returned numerical value, model fidelity, convergence adequacy,
and engineering applicability are **not benchmark-validated by this classification**. Diagnostic
suggestions do not establish causality and are not plant measurements, control instructions, or
accountable engineering approval. Learning persistence across processes/restarts/tenants and
learning quality remain outside the evidence boundary. See
`docs/evidence/AUTOMATION_READ_CONTRACT.md`.

### Promoted reusable model-registry contract

Inventory version 1.19 atomically promotes `manageModel` after merged #3325 established direct Java
and packaged-MCP evidence for the reusable model-registry lifecycle. The contract remains the core
`ModelRegistry` foundation from #2875: registered handles resolve back into canonical NeqSim
`ProcessSystem`/`ProcessModel` execution, with no MCP-only simulator or second flowsheet
representation. Machine-readable coverage, focused Java/protocol expectations, and the authoritative
`tests/protocol/test_mcp_server.py` accounting move together from 20/16/35 to 20/17/34.

The qualified boundary covers registration and idempotency, get/list/inspect, canonical process and
automation routing, revisioning, fail-closed malformed/unknown requests, deletion/invalidation,
source-level principal/tenant isolation, and packaged transport. It does **not** establish restart
persistence, distributed coherence, external identity correctness, numerical accuracy, convergence,
component or energy closure, facility fidelity, plant authority, control-system permission, design
certification, or accountable engineering approval. See
`docs/evidence/MODEL_REGISTRY_CONTRACT.md`.

### Promoted stateful session-lifecycle contract

Inventory version 1.20 atomically promotes `manageSession` after merged #3335 established direct
Java and packaged-MCP evidence for the existing canonical-process lifecycle. `SessionRunner`
continues to hold the normal NeqSim `ProcessSystem`; no MCP-only simulator or second process
representation is introduced. Machine-readable coverage, focused Java assertions,
`tests/protocol/test_session_protocol.py`, all synchronized focused protocol expectations, and the authoritative
`tests/protocol/test_mcp_server.py` accounting move together from 20/17/34 to 20/18/33.

The qualified boundary covers canonical process-backed creation, caller-visible list/state
identity, authenticated owner isolation, fail-closed unknown actions, close/invalidation, existing
evaluate/read/write routes, the current 50-session and 30-minute inactivity bounds, and packaged
transport. It does **not** establish restart durability, distributed coherence, external identity
correctness, numerical accuracy, convergence, component or energy closure, facility fidelity,
causal troubleshooting, plant authority, control-system permission, design certification, or
accountable engineering approval. See `docs/evidence/SESSION_LIFECYCLE_CONTRACT.md`.

### Promoted persisted-state lifecycle contract

Inventory version 1.21 atomically promotes `manageState` after merged #3348 established direct
Java and real packaged-MCP evidence for the existing local persisted-state lifecycle. The saved
payload retains the canonical process definition owned by `SessionRunner`; loading reconstructs a
normal canonical NeqSim session rather than introducing an MCP-only simulator. Machine-readable
coverage, focused Java assertions, `tests/protocol/test_state_persistence_protocol.py`, synchronized protocol
expectations, and the authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/18/33
to 20/19/32.

The qualified boundary covers save without silent overwrite, list/info, definition comparison,
load, JSON/YAML export, delete, caller-scoped isolated storage, traversal/external-path rejection,
and packaged transport. It does **not** establish numerical replay equality, thermodynamic
accuracy, convergence, component or energy closure, distributed durability or coherence,
transactions, encryption, signing, facility fidelity, causal troubleshooting, plant authority,
control-system permission, design certification, or accountable engineering approval. See
`docs/evidence/STATE_PERSISTENCE_CONTRACT.md`.

### Promoted adjustable-parameter discovery contract

Inventory version 1.22 atomically promotes `getAdjustableParameters` after merged #3365
established direct Java and real packaged-MCP evidence for canonical adjustable-parameter metadata
discovery. `AutomationRunner` resolves an explicit definition or reusable model handle to the same
solved NeqSim `ProcessSystem` and delegates discovery to `ProcessAutomation`; no MCP-only simulator
or second parameter registry is introduced. Machine-readable coverage, focused Java assertions,
`tests/protocol/test_adjustable_parameters_protocol.py`, synchronized protocol expectations, and authoritative
`tests/protocol/test_mcp_server.py` accounting move together from 20/19/32 to 20/20/31.

The qualified boundary covers deterministic parameter names and addresses, engineering units,
optional bounds, target metadata, direct-definition/model-handle equivalence, fail-closed input,
and packaged transport. It does **not** establish physical feasibility of declared bounds,
thermodynamic or process-model fidelity, convergence, mass or energy conservation, optimization
quality or global optimality, facility fidelity, plant authority, control-system permission,
design certification, or accountable engineering approval. See
`docs/evidence/ADJUSTABLE_PARAMETERS_CONTRACT.md`.

### Promoted pre-flight input-validation contract

Inventory version 1.23 atomically promotes `validateInput` after merged #3391 established direct
Java and real packaged-MCP evidence for the existing pre-flight validator. `NeqSimTools` resolves
reusable handles through `ModelRegistry` and delegates to `Validator`; no simulation is executed
and no MCP-only model is introduced. Machine-readable coverage, focused Java assertions,
`tests/protocol/test_validate_input_protocol.py`, synchronized protocol expectations, and authoritative
`tests/protocol/test_mcp_server.py` accounting move together from 20/20/31 to 20/21/30.

The qualified boundary covers deterministic syntax, structure, explicit unit and range checks,
component/equipment recognition, model-handle equivalence, issue severity/remediation, fail-closed
inputs, and packaged transport. It does **not** establish completeness, physical fidelity,
convergence, conservation, performance, facility suitability, plant authority, certification, or
engineering approval. See `docs/evidence/VALIDATE_INPUT_CONTRACT.md`.

### Promoted result-validation contract

Inventory version 1.24 atomically promotes `validateResults` after merged #3406 established direct Java and real
packaged-MCP evidence for the existing advisory `EngineeringValidator`, and merged #3416/#3421 preserved complete
inventory transport under the response-size guard. Machine-readable coverage, Java assertions,
`tests/protocol/test_validate_results_protocol.py`, synchronized focused protocol expectations, and authoritative
`tests/protocol/test_mcp_server.py` accounting move together from 20/21/30 to 20/22/29.

This software-contract classification covers deterministic engineering-rule findings, stable severity/remediation,
fail-closed malformed inputs, and packaged transport. It does not execute or independently verify a model, recompute
component, energy, or facility-wide conservation, establish numerical fidelity or convergence, grant plant authority,
or replace accountable engineering approval. The detailed evidence is in
`docs/evidence/VALIDATE_RESULTS_CONTRACT.md`.

### Promoted reporting handoff contracts

Inventory version 1.25 atomically promotes `generateReport` and `bridgeTaskWorkflow` after merged #3440 established
direct Java and real packaged-MCP evidence for the paired transient reporting and task-workflow handoff contracts.
Machine-readable coverage, Java assertions, `tests/protocol/test_reporting_protocol.py`, synchronized focused protocol expectations,
and authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/22/29 to 20/24/27.

This software-contract classification covers requested report metadata, transient Markdown, bounded numeric tables,
optional chart-ready arrays and embedded advisory validation, shallow counts, results-schema and supported-runner
handoff mapping, status-derived validation, approach/conclusion/provenance/placeholders, fail-closed invalid input,
standard response guarding, and packaged transport. It does not execute or recompute a simulation, independently
validate units, results, convergence or conservation, prove report or workflow completeness, create or approve a
persisted artifact, grant plant authority, or replace accountable engineering approval. The detailed evidence is in
`docs/evidence/REPORTING_CONTRACT.md`.

### Promoted security-management contract

Inventory version 1.26 atomically promotes `manageSecurity` after merged #3470 established direct Java and real
packaged-MCP evidence for the bounded application-security contract. Machine-readable coverage, Java assertions,
`tests/protocol/test_security_protocol.py`, synchronized focused protocol expectations, and authoritative `tests/protocol/test_mcp_server.py`
accounting move together from 20/24/27 to 20/25/26.

This software-contract classification covers default-disabled desktop compatibility, bootstrap reachability,
transport-bound principal enforcement, administrator gating, process-local audit/rate-limit/status views, structured
fail-closed errors, and packaged transport. It does not establish TLS, OIDC/OAuth, external IAM, vault-backed secrets,
durable or distributed security, penetration resistance, certification, production hardening, plant authority, or
accountable engineering approval. The detailed evidence is in
`docs/evidence/SECURITY_MANAGEMENT_CONTRACT.md`.

### Promoted simulation-variable mutation contract

Inventory version 1.27 atomically promotes `setSimulationVariable` after merged #3478 established direct Java and real packaged-MCP evidence for the canonical mutation/rerun contract. Machine-readable coverage, Java assertions, `tests/protocol/test_simulation_variable_write_protocol.py`, synchronized focused protocol expectations, and authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/25/26 to 20/26/25.

This software-contract classification covers typed INPUT-address mutation, requested-unit handling, rerun/report sequencing, inline/model-handle equivalence, exact OUTPUT-only and physical-bound rejection, fail-closed missing inputs, fuzzy recovery, and packaged transport. It does not establish numerical accuracy, convergence, conservation, persistence, optimization quality, plant or control authority, certification, or accountable engineering approval. The detailed evidence is in `docs/evidence/SIMULATION_VARIABLE_WRITE_CONTRACT.md`.

### Promoted simulation-state snapshot contract

Inventory version 1.28 atomically promotes `saveSimulationState` and `compareSimulationStates` after merged #3500 established direct Java and real packaged-MCP evidence for the paired canonical snapshot contract. Machine-readable coverage, Java assertions, `tests/protocol/test_simulation_state_snapshot_protocol.py`, synchronized focused protocol expectations, and authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/26/25 to 20/28/23.

This software-contract classification covers bounded snapshot serialization, requested name/version, equipment and stream structural presence, inline/model-handle equivalence, identical and metadata-version comparison, fail-closed inputs, standard envelope evidence, and packaged transport. It does not establish complete process-state capture or diff semantics, replay/restoration, persistence or durability, numerical accuracy, convergence, conservation, isolation/security, causal diagnosis, optimization quality, plant/control authority, certification, or accountable engineering approval. The detailed evidence is in `docs/evidence/SIMULATION_STATE_SNAPSHOT_CONTRACT.md`.


### Promoted visualization-generation contract

Inventory version 1.29 atomically promotes `generateVisualization` after merged #3510 established direct Java and real packaged-MCP evidence for the bounded visualization contract. Machine-readable coverage, Java assertions, `tests/protocol/test_visualization_protocol.py`, synchronized focused protocol expectations, and authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/28/23 to 20/29/22.

This software-contract classification covers documented aliases, canonical response types, stable SVG, Mermaid and HTML media fields, XML/HTML escaping, fail-closed malformed and structurally invalid inputs, standard response evidence, and packaged transport. It does not establish browser fidelity, markup sandbox security, accessibility, complete topology, numerical or thermodynamic accuracy, convergence, conservation, facility validity, plant/control authority, certification, or accountable engineering approval. The detailed evidence is in `docs/evidence/VISUALIZATION_CONTRACT.md`.

### Promoted process-local plugin contract

Inventory version 1.30 atomically promotes `runPlugin` after merged #3534 established direct Java
and real packaged-MCP evidence for its bounded process-local execution contract. Machine-readable
coverage, Java assertions, `tests/protocol/test_plugin_protocol.py`, synchronized focused protocol expectations,
and authoritative `tests/protocol/test_mcp_server.py` accounting move together from 20/29/22 to 20/30/21.

This classification covers process-local registration/listing/metadata, exact invocation
input/output, same-name replacement, cleanup, structured absent/empty/unknown-action/malformed-input
failures, exception normalization, normal MCP access enforcement, standard response evidence, and
packaged transport. It does not establish plugin provenance, installation, signing, isolation,
sandboxing, resource or tenant controls, persistence, external IAM, transport security, schema
enforcement, scientific validity, plant/control authority, certification, or accountable
engineering approval. A registered plugin runs application code in the MCP server process. The
detailed evidence is in `docs/evidence/PLUGIN_EXECUTION_CONTRACT.md`.

### Promoted bounded runtime-capability contract

Inventory version 1.31 atomically promotes `runCapability` after merged #3554
established direct Java and real packaged-MCP evidence for bounded discovery,
explicit static/process/inspection routing, exact public-static invocation,
and fail-closed unsafe or malformed requests. Machine-readable coverage, Java
assertions, `tests/protocol/test_capability_protocol.py`, synchronized focused protocol
expectations, authoritative `tests/protocol/test_mcp_server.py` accounting, and
documentation move together from 20/30/21 to 20/31/20.

This classification does not establish arbitrary-classloader completeness,
semantic search completeness, scientific validity, method-specific units or
ranges, purity/thread safety, cooperative interruption, OS/process sandboxing,
resource quotas, tenant isolation, external IAM/transport security, arbitrary
stateful execution, plant/control authority, certification, or accountable
engineering approval. The detailed boundary is in
`docs/evidence/RUNTIME_CAPABILITY_CONTRACT.md`.

No promotion candidate remains queued in inventory 1.42. A future transition must again move the
machine-readable coverage record and primary packaged-protocol accounting atomically from direct
evidence.

Per-result provenance, convergence, warnings, assumptions, units, and limitations remain
authoritative for an executed calculation. The evidence inventory is advisory discovery metadata;
it does not certify a facility, claim causality, replace qualified engineering review, or write to
a live plant system.

## Guided prompts

- `biorefinery_analysis`
- `co2_ccs_chain`
- `design_gas_processing`
- `dynamic_simulation`
- `field_development_screening`
- `flow_assurance_screening`
- `pipeline_sizing`
- `pvt_study`
- `teg_dehydration_design`

## Governance and compatibility

The published tools are classified by `IndustrialProfile` as trusted core, engineering advanced,
or experimental, and as advisory, calculation, execution, or platform operations. The supported
deployment profiles are `DESKTOP_ENGINEER`, `STUDY_TEAM`, `DIGITAL_TWIN`, and `ENTERPRISE`.
Publication does not mean that every tool is enabled in every profile or has the same engineering
validation maturity. Call `getCapabilities`, `getBenchmarkTrust`, and `checkToolAccess` before
execution and preserve each calculation's provenance, convergence, validation, assumptions, and
limitations.

This increment changes no tool name, tool input, deployment default, thermodynamic model, process
model, or response envelope. It updates additive discovery metadata inside the existing
`getCapabilities.phase0EvidenceInventory` object. Process execution continues to use canonical
NeqSim fluids, streams, `ProcessSystem`, and `ProcessModel` objects.

## Phase 0 stop boundary

The baseline now freezes the exact transport-facing tools, resources, resource templates, prompts,
deployment-profile names, tool-capability reconciliation, schema resource graph, example resource
graph, tool implementation bindings, factory-backed equipment, report paths, test sources, guides,
merged-foundation reconciliation, four public synthetic acceptance scales, bounded acceptance
baseline harness, campaign traceability/maturity matrix, and explicit trust-coverage status for
every published tool. Thirty-eight bounded discovery, catalog, lookup, progress, trust-retrieval,
governance, validation-profile, API-inspection, model-registry, session-lifecycle, security-management,
persisted-state, adjustable-parameter discovery, pre-flight validation, result-validation, reporting handoff,
process-local plugin execution, automation advisory, simulation-variable mutation, paired snapshot, and
visualization-generation, bounded runtime-capability, composed-workflow, task-solver, streaming-simulation, multi-server-composition, risk-matrix-screening, LOPA-screening, and SIF-PFD-screening contracts are contract-tested, leaving 14 confirmed trust gaps and no queued promotion candidate.

Follow-up work should continue auditing remaining confirmed gaps and promote only when concrete
source/test/public-benchmark evidence or a clearly bounded software contract supports a precise
classification. Explicit numeric component, energy, and facility-wide conservation/report gaps
remain separate work and must not be reconstructed as a second MCP-side physics model. Later-phase
campaign criteria remain incomplete until their own merged acceptance evidence exists.

DEXPI/P&ID ingestion remains owned by #2899, dynamics by #2911, flash/stability/performance by
#2937, and merged production-optimization foundations by #2941. This inventory audits existing
publication only and does not implement competing domain functionality.

## Promoted bounded composed-workflow contract

Inventory version 1.32 atomically promotes `composeWorkflow` after merged
#3566 established direct Java and packaged-MCP evidence for a bounded,
caller-authored orchestration contract. Machine-readable coverage, Java
assertions, `tests/protocol/test_compose_workflow_protocol.py`, synchronized focused
protocol expectations, authoritative `tests/protocol/test_mcp_server.py` accounting, and
documentation move together from 20/31/20 to 20/32/19.

The contract covers ordered curated-runner dispatch, one real shared-fluid
flash route, explicit workflow and per-step accounting, additive shared-fluid
normalization, step-specific override precedence, stop-on-first-failure
behavior, structured invalid-request errors, normal access enforcement,
standard response evidence, and packaged JSON-RPC/STDIO transport. The
original nested `fluid` object remains available while its model/components
are exposed at the selected runner's input root; no thermodynamic model or
calculation is reimplemented.

This classification does not establish natural-language planning, arbitrary
code, tool, plugin, shell, class, or network execution, semantic compatibility
or unit conversion between steps, transactionality, rollback, persistence,
distributed execution, scheduling, resource or tenant isolation, numerical
fidelity, convergence, conservation, uncertainty, optimization quality,
facility completeness, external IAM or transport security, plant or control
authority, certification, or accountable engineering approval. No promotion
candidate remains queued.

## Promoted bounded task-solver contract

Inventory version 1.33 atomically promotes `solveTask` after merged #3575
established direct Java and packaged-MCP evidence for a bounded task-orchestration
contract. Machine-readable coverage, Java assertions,
`tests/protocol/test_solve_task_protocol.py`, synchronized focused protocol expectations,
authoritative `tests/protocol/test_mcp_server.py` accounting, and documentation move
together from 20/32/19 to 20/33/18.

The contract covers non-blank task enforcement, nine deterministic
keyword-routed fixed plans, fail-closed unsupported descriptions, one real
shared-fluid PVT route, canonical fluid preservation and native runner input
projection, explicit plan/completion accounting, required-step stop behavior,
underlying runner diagnostic preservation, normal access enforcement,
standard response evidence, and packaged JSON-RPC/STDIO transport. No
thermodynamic or process model is reimplemented.

This classification does not establish general natural-language
understanding, open-ended planning, arbitrary runner, tool, plugin, code,
shell, class, or network execution, semantic result chaining, numerical
fidelity, convergence, conservation, uncertainty, optimization quality,
facility completeness, persistence, distributed execution, external IAM or
transport security, tenant isolation, plant or control authority,
certification, or accountable engineering approval. No promotion candidate
remains queued.

## Promoted bounded streaming-simulation contract

Inventory version 1.34 atomically promotes `streamSimulation` after merged
#3589 established direct Java and packaged-MCP evidence for a bounded streaming
lifecycle contract. Machine-readable coverage, Java assertions,
`tests/protocol/test_streaming_protocol.py`, synchronized focused protocol expectations,
authoritative `tests/protocol/test_mcp_server.py` accounting, and documentation move together
from 20/33/18 to 20/34/17.

The contract covers bounded sweep, dynamic, and Monte Carlo admission;
fail-closed composition, variable, unit, range, distribution, timing, process,
and cursor validation; paginated polling; atomic active-work accounting;
principal-scoped opaque identifiers; terminal-state and slot-release behavior;
canonical runner delegation; normal access enforcement; standard response
evidence; and packaged JSON-RPC/STDIO transport. No thermodynamic or process
model is reimplemented.

This classification does not establish EOS or process-model numerical accuracy,
convergence for arbitrary inputs, statistical or uncertainty validity,
completeness of sampled distributions, real-time deadlines, durability,
restart recovery, multi-instance coordination, distributed execution, external
queues, hard process isolation, cooperative interruption of every numerical
kernel, external IAM or transport security, tenant isolation beyond the
request context, plant or control authority, standards compliance,
certification, or accountable engineering approval. No promotion candidate
remains queued.

## Promoted bounded multi-server-composition contract

Inventory version 1.35 atomically promotes `composeMultiServerWorkflow` after
merged #3614 established direct Java and packaged-MCP evidence for bounded
process-local composition metadata and planning. Machine-readable coverage,
Java assertions, `tests/protocol/test_composition_protocol.py`, synchronized focused protocol
expectations, authoritative `tests/protocol/test_mcp_server.py` accounting, and
documentation move together from 20/34/17 to 20/35/16.

The contract covers bounded metadata-only request admission; deterministic
built-in and custom-server discovery; fixed workflows; sequential task plans;
protected built-ins; bounded process-local custom metadata; fail-closed
malformed, oversized, blank, unknown, connection, and credential input; normal
access enforcement; standard response evidence; and packaged JSON-RPC/STDIO
transport. No thermodynamic or process model is reimplemented.

This classification does not establish external-server connection, discovery,
reachability, tool invocation, workflow execution, result chaining, credential
access, transport/IAM/authentication, persistence/durability, distributed
transactions/rollback, semantic/unit compatibility, scientific or numerical
validity, convergence, conservation, plant/control authority, certification,
or accountable engineering approval. No promotion candidate remains queued.

## Promoted bounded risk-matrix screening

`runRiskMatrix` has direct source and packaged-MCP qualification for its
generic software-screening contract. Requests are limited to 16,384 UTF-8 bytes,
1–100 events, 256-character names, and 2,048-character mitigation strings.
Every event must provide exactly one complete input basis: integer caller levels
from 1 through 5, or a non-negative frequency with production loss from 0
through 100 percent. Malformed shapes, partial or ambiguous modes, non-integral
levels, invalid ranges, and oversized inputs fail closed.

The response preserves the canonical `RiskMatrix` category and score mapping,
adds per-event input-basis evidence, and explicitly reports
`screeningOnly=true` and `standardConformanceClaimed=false`. This
qualification does not identify hazards, validate scenario completeness,
safeguards, acceptance criteria, standards applicability or compliance,
operating decisions, or accountable engineering approval. See
`docs/evidence/RISK_MATRIX_SCREENING_CONTRACT.md`.

After merged #3645 established that direct evidence, inventory version 1.36
atomically promoted `runRiskMatrix` to `CONTRACT_TESTED`. Machine-readable
coverage, Java assertions, the focused packaged protocol, synchronized protocol
expectations, authoritative comprehensive accounting, and documentation move
together from `20/35/16` to `20/36/15`.

### Promoted bounded LOPA-screening contract

Merged #3655 qualifies `runLOPA` through direct Java and packaged-MCP evidence
while retaining the existing canonical `SafetyInstrumentedFunction`
calculation. The runner accepts only caller-supplied scenario, initiating-event,
target, and independent-protection-layer inputs; enforces finite probability,
request, collection, and text bounds; preserves deterministic order and
defaults; emits stable fail-closed errors; and returns explicit screening and
advisory metadata through the normal response and access-control paths.

Inventory version 1.37 atomically promotes `runLOPA` to `CONTRACT_TESTED`.
Machine-readable coverage, Java assertions, `tests/protocol/test_lopa_protocol.py`, synchronized
focused protocol expectations, authoritative comprehensive accounting, and
documentation move together from `20/36/15` to `20/37/14`. This is a bounded
software and transport contract only. It does not identify hazards, establish
scenario completeness, verify IPL independence or effectiveness, select or
verify SIL, decide tolerability or risk acceptance, establish standards
compliance, authorize plant action, certify design, or replace qualified
process-safety review and accountable approval. No promotion candidate remains
queued. See `docs/evidence/LOPA_SCREENING_CONTRACT.md`.

### Promoted bounded SIF PFD-screening contract

The current increment qualifies `runSIL` through direct Java and packaged-MCP
evidence while retaining the canonical `SafetyInstrumentedFunction` and
`SILVerificationResult`. The runner bounds the request, component collection,
text, supported architectures, claimed SIL, proof-test interval, PFD, and
failure-rate inputs; rejects conflicting or non-finite inputs; preserves
component order and deterministic defaults; and returns explicit screening,
caller-assumption, and independent-assessment metadata.

After merged #3664 established that direct evidence, inventory version 1.38
atomically promotes `runSIL` to `CONTRACT_TESTED`. Machine-readable coverage,
Java assertions, `tests/protocol/test_sil_protocol.py`, synchronized focused protocol
expectations, authoritative comprehensive accounting, acceptance baselines, and
documentation move together from `20/37/14` to `20/38/13`. This is a bounded
software and transport contract only. It does not establish SRS completeness,
validate reliability data, verify independence, common cause, architecture
suitability, diagnostic coverage, proof-test effectiveness or systematic
capability, select or approve SIL, demonstrate standards conformance, certify
design, authorize plant action, or replace independent functional-safety
assessment and accountable approval. No promotion candidate remains queued. See
`docs/evidence/SIL_SCREENING_CONTRACT.md`.


### Promoted bounded canonical process-comparison contract

Inventory version 1.39 atomically promotes `compareProcesses` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/38/13` to `20/39/12`. The runner admits a maximum 1 MiB UTF-8 request,
two to 32 cases, and optional unique names of at most 256 characters. It
preserves request order and delegates every case to the canonical
`ProcessRunner`.

The response reports `caseCount`, `successfulCaseCount`,
`failedCaseCount`, `complete`, and each canonical case result. A failed case
remains visible beside successful results instead of being mistaken for a
complete comparison. This bounded software contract does not establish
compatible units or bases between cases, numerical or thermodynamic accuracy,
convergence for arbitrary inputs, conservation, uncertainty, optimization
quality, facility fidelity, persistence, parallel execution, plant authority,
certification, or engineering approval. See
`docs/evidence/PROCESS_COMPARISON_CONTRACT.md`.


### Promoted bounded barrier-register screening contract

Inventory version 1.40 atomically promotes `runBarrierRegister` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/39/12` to `20/40/11`. Merged PR #3711 supplies bounded UTF-8 and
structural admission, deterministic accounting, canonical NeqSim barrier-model
construction, traceable direct or performance-standard evidence, quantitative
handoff exclusions, advisory metadata, normal access enforcement, standard
response evidence, focused Java qualification, and seven packaged-STDIO
scenarios. The classification does not validate hazards, documents, scenarios,
PFD, barrier independence or effectiveness, proof testing, SIL, tolerability,
standards compliance, plant action, or design. Qualified process-safety and
independent-maintainer review remain mandatory. No promotion candidate is queued
and `scientificValidationComplete=false`.

### Promoted bounded operational-study orchestration contract

Inventory version 1.41 atomically promotes `runOperationalStudy` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/40/11` to `20/41/10`. Merged PR #3747 supplies bounded request
admission, fail-closed errors, eight-action discovery, deterministic controller
screening, canonical local `JsonProcessBuilder` and `ProcessSystem` execution,
invariant screening-only and no-plant-write metadata, normal access enforcement,
standard response evidence, focused Java qualification, and six packaged-STDIO
scenarios. The classification does not establish causality; validate documents,
tags, P&IDs, instrumentation, controller tuning or stability, process fidelity,
thermodynamic accuracy, convergence, conservation, equipment condition,
operating envelopes, trips, mitigations, safe limits, or standards conformance;
authorize plant or control action; certify design; or replace qualified and
accountable engineering review. No promotion candidate is queued and
`scientificValidationComplete=false`.

### Promoted bounded pressure-relief sizing screening contract

Inventory version 1.42 atomically promotes `runRelief` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/41/10` to `20/42/9`. Merged PR #3787 supplies bounded 16,384-byte
UTF-8 request admission, fail-closed malformed, non-finite, non-positive, and
out-of-range inputs, gas, liquid, two-phase, and fire-heat-input routing through
canonical NeqSim `ReliefValveSizing` calculations, backpressure validation,
finite positive and conservative selected-area evidence, explicit
screening-only and standards-conformance metadata, normal access enforcement,
standard response evidence, focused Java qualification, and packaged-STDIO
qualification. The classification does not establish relief-scenario
completeness, standards applicability, relieving-rate or property validity,
allowable accumulation, coefficient applicability, relief-system hydraulics or
disposal capacity, reaction loads, installation suitability, certification,
plant authorization, or accountable engineering approval. Qualified
pressure-relief/process-safety and independent-maintainer review remain
mandatory. No promotion candidate is queued and
`scientificValidationComplete=false`.



### Promoted bounded canonical process-loop orchestration contract

Inventory version 1.43 atomically promotes `runProcessLoop` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/42/9` to `20/43/8`. The existing runner builds the caller-supplied
canonical `ProcessSystem` once and delegates ordered trials to
`ProcessAutomation.evaluate`; it does not introduce an MCP-side process or
optimization model. Direct Java and packaged-STDIO qualification cover ordered
trial indices and counts, feasible-result accounting, readback routing,
per-trial rejected-setpoint evidence, fail-closed blank and malformed inputs,
normal access enforcement, and standard response evidence.

This classification does not establish global or local optimization,
feasible-space completeness, numerical or thermodynamic accuracy, convergence
for arbitrary inputs, conservation, uncertainty, controller stability,
equipment or facility fidelity, safe operating limits, persistence, parallel
execution, plant or control authority, certification, or accountable
engineering approval. See `docs/evidence/PROCESS_LOOP_CONTRACT.md`.


### Promoted canonical utility-design screening contract

Inventory version 1.44 atomically promotes `designUtilities` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving Phase 0 accounting from
`20/43/8` to `20/44/7`. The existing runner dispatches the caller's design
basis to the native NeqSim `Boiler`, `Deaerator`, `RefrigerationCycle`,
`NitrogenSystem`, or `SteamNetwork`; it does not introduce a second utility
model. Direct utility-component tests plus focused and comprehensive packaged
STDIO qualification cover all five routes, standard response evidence, and
fail-closed blank, malformed, and unsupported utility types.

This classification does not establish design-basis completeness, property or
correlation accuracy, equipment sizing adequacy, utility availability or
reliability, network optimization, emissions or cost forecast accuracy,
mechanical design, safe operating limits, standards or regulatory compliance,
plant or control authority, certification, or accountable engineering
approval. See `docs/evidence/UTILITY_DESIGN_SCREENING_CONTRACT.md`.


### Promoted canonical chemistry dispatch contract

Inventory version 1.45 atomically promotes `runChemistry` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving current Phase 0 accounting
from `20/44/7` to `20/45/6`. The existing MCP facade delegates all eight
supported analyses to the canonical `ChemistryRunner`; it does not introduce
a second chemistry, electrolyte, scale, corrosion, adsorption, reaction, or
transport model. Direct Java runner tests plus focused and comprehensive
packaged STDIO qualification cover routing, standard response evidence, and
fail-closed blank, malformed, and unknown analyses.

This classification does not establish composition or design-basis
suitability, model or dataset applicability, thermodynamic or kinetic
accuracy, convergence for arbitrary inputs, uncertainty, chemical dose, safe
operating limits, standards or regulatory compliance, plant or control
authority, certification, or accountable engineering approval. See
`docs/evidence/CHEMISTRY_SCREENING_CONTRACT.md`.


### Inventory 1.49 open-drain review promotion

`runOpenDrainReview` is `CONTRACT_TESTED` for deterministic execution of the existing
NORSOK S-001 Clause 9 review engine through the packaged MCP server. Evidence covers discovery,
the normalized STID/P&ID catalog example, two-item `PASS_WITH_WARNINGS` report (zero failures
and one missing-standards warning), standards/provenance fields,
deterministic replay, fail-closed empty input, access enforcement, and the standard response
envelope. It does not certify source/tag fidelity, completeness, hydraulic adequacy, standards
conformance, plant authority, or accountable process-safety approval.


### Inventory 1.50 NORSOK S-001 Clause 10 review promotion

Inventory 1.50 promotes `runNorsokS001Clause10Review` from `CONFIRMED_GAP` to
`CONTRACT_TESTED`, moving current Phase 0 accounting from 20/49/2 to 20/50/1.
The published facade continues to delegate to the existing
`NorsokS001Clause10ReviewRunner`, which normalizes caller-supplied evidence for
the canonical `ProcessSafetySystemReviewEngine`. Optional performance,
operational-study, and dynamic evidence remains embedded through the existing
runners; no parallel safety, process, or transient model is introduced.

Direct runner and engine tests, the deterministic
`process-safety-review/norsok-s001-clause10` catalog example, comprehensive
protocol coverage, five focused packaged-STDIO scenarios, normal access
enforcement, and the standard response envelope move with the machine-readable
classification on the same exact head.

This bounded software contract does not establish direct STID, tagreader, C&E,
SRS, or PSV connectivity; source-document or tag completeness and fidelity;
hazard or scenario completeness; SIL/PFD/SIF, proof-test, or lifecycle validity;
PSV or relief adequacy; controller, transient, or dynamic validity;
independence or common-cause claims; standards applicability or conformance;
safe operating limits; plant or control authority; certification; or
accountable engineering or process-safety approval.


### Inventory 1.51 HAZOP study preparation promotion

Inventory 1.51 promotes `runHAZOP` from `CONFIRMED_GAP` to
`CONTRACT_TESTED`, moving current Phase 0 accounting from 20/50/4 to
20/51/3. The facade continues to delegate to the existing
`HAZOPStudyRunner`, which builds and executes the canonical
`ProcessSystem`, derives or accepts HAZOP nodes, uses the existing
failure-mode and worksheet machinery, and optionally runs generated scenarios
against copied process models. No parallel process, safety, consequence, or
risk model is introduced.

Direct runner tests, five focused packaged-STDIO scenarios, comprehensive
protocol accounting, explicit discovery boundaries, normal access
enforcement, response evidence, and current-state documentation move with the
machine-readable classification on the same exact head.

This bounded software contract does not establish source/tag/model fidelity;
hazard, node, deviation, cause, consequence, safeguard, action, or scenario
completeness; model, numerical, risk, LOPA, SIL, or QRA accuracy; safeguard
independence or effectiveness; standards applicability or conformance; safe
operating limits; plant or control authority; certification; workshop
completion; or accountable HAZOP, process-safety, functional-safety, or
engineering approval. See `docs/evidence/HAZOP_STUDY_CONTRACT.md`.


### Inventory 1.52 bounded flowsheet-study promotion

Inventory 1.52 promotes `checkProductSpecs` and `runOptimization` from
`CONFIRMED_GAP` to `CONTRACT_TESTED`, moving current Phase 0 accounting from
20/51/3 to 20/53/1. Both published tools continue to delegate to the shared
`FlowsheetStudy` evaluator, the canonical `JsonProcessBuilder`, and normal
`ProcessSystem` units and streams. Product checking executes one model;
optimization samples a deterministic grid of at most 256 independent model
copies. No parallel process, thermodynamic, optimization, persistence, E300,
engineering-mapping, case-overlay, identity, fixture, or handover model is
introduced.

Direct runner tests, five focused packaged-STDIO scenarios, comprehensive
protocol accounting, explicit discovery boundaries, normal access enforcement,
response evidence, and current-state documentation move with both
machine-readable classifications on the same exact head. Canonical completion,
simulation-error/warning, solved-state, and unit mass-balance gates are part of
the bounded execution contract.

This evidence does not establish product-specification completeness, governing
limits, process-model or property accuracy, arbitrary-input convergence,
uncertainty, a local or global optimum, feasible-space completeness, economic
truth, safe operating limits, plant or control authority, certification, or
accountable approval. At the inventory 1.52 head, `characterizeFluid` remained
the sole confirmed gap and required separate scientific/numerical evidence. See
`docs/evidence/FLOWSHEET_STUDY_CONTRACT.md`.

### Inventory 1.53 bounded fluid-characterization promotion

Inventory 1.53 promotes `characterizeFluid` from `CONFIRMED_GAP` to
`CONTRACT_TESTED`, moving current Phase 0 accounting from 20/53/1 to 20/54/0.
The existing `FluidCharacterizationRunner` uses NeqSim PR/SRK systems, Pedersen
heavy-end characterization and the existing E300 writer. No parallel fluid,
EOS, heavy-end, persistence, canonical JSON/XML, engineering-mapping,
case-overlay, identity, fixture or handover model is introduced.

The bounded numerical record fits bubble pressure and stock-tank GOR for public
Volve PROLAB 93.104 bottle TS-29-06, checks same-bottle Bo, bubble density,
stock-oil density and gas-gravity holdouts, reports phase-composition residuals,
rejects invalid totals, verifies deterministic packaged-MCP execution and
reimports the E300 deck. It does not establish source uncertainty, an
independent hold-out bottle, other samples or model choices, broad PVT accuracy,
portable-storage completeness, facility applicability, safe limits,
certification or accountable engineering approval. See
`docs/evidence/FLUID_CHARACTERIZATION_CONTRACT.md`.
