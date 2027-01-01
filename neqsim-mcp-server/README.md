# NeqSim MCP Server

NeqSim MCP Server provides a governed engineering calculation layer for AI-assisted workflows.

It exposes validated thermodynamic and process simulation capabilities from
[NeqSim](https://github.com/equinor/neqsim) through a structured
[Model Context Protocol](https://modelcontextprotocol.io/) (MCP) tool interface,
with built-in validation, traceability, and deployment profiles for controlled use
in engineering environments.

The MCP server does not perform autonomous decision-making; it executes explicit
tool calls under defined constraints.

Any MCP client — VS Code Copilot, Claude Desktop, Cursor, or others — can
connect and use these capabilities.

The system is designed to support controlled engineering use through:

- **3-tier tool model** — tools are classified by validation maturity and
  operational impact, with code-level enforcement that blocks disallowed
  tools with structured error JSON.
- **Auto-validation** — every calculation tool validates its output against
  engineering design rules. In governed deployment profiles, validation is
  automatically applied and cannot be disabled.
- **Benchmark trust** — each tool reports maturity level (VALIDATED / TESTED /
  EXPERIMENTAL), reference cases, accuracy bounds, and known limitations.
- **Four deployment profiles** — each profile defines enforced constraints on
  tool availability, validation behavior, and execution permissions.
- **Standard response envelope** — every tool returns `apiVersion`, `tool`,
  `status`, `data`, `validation`, `qualityGate`, and `warnings`, while preserving
  legacy top-level fields for older clients.
- **Traceability** — every response includes provenance metadata (EOS model,
  convergence status, assumptions, limitations, warnings).

Built with [Quarkus MCP Server](https://docs.quarkiverse.io/quarkus-mcp-server/dev/)
(STDIO + Streamable HTTP transport). Ships as a single uber-jar (~55 MB) — no extra services needed.

See [MCP_CONTRACT.md](MCP_CONTRACT.md) for the complete stable API contract.

---

## Deployment Profiles

Each profile defines enforced constraints on tool availability, validation behavior,
and execution permissions.

| Profile              | Tier 1             | Tier 2 | Tier 3 | Approval Gate |
| -------------------- | ------------------ | ------ | ------ | ------------- |
| `DESKTOP_ENGINEER` | ✅                 | ✅     | ✅     | Off           |
| `STUDY_TEAM`       | ✅                 | ✅     | ❌     | Off           |
| `DIGITAL_TWIN`     | ✅ (ADVISORY+CALC) | ❌     | ❌     | On            |
| `ENTERPRISE`       | ✅                 | ❌     | ❌     | On            |

Set the profile on startup with `NEQSIM_MCP_PROFILE` or the Java system property
`neqsim.mcp.profile`. Runtime profile changes use `manageIndustrialProfile` and
require an admin token configured with `NEQSIM_MCP_ADMIN_TOKEN` or
`neqsim.mcp.adminToken`:

```json
{"action": "setActive", "mode": "STUDY_TEAM", "adminToken": "..."}
```

For governed profiles, use `approveTool` to grant one execution of an approval-gated
tool:

```json
{"action": "approveTool", "toolName": "compareSimulationStates", "adminToken": "..."}
```

**ENTERPRISE** constraints:

- Restricted to approved industrial toolset
- Execution tools require explicit approval (if enabled)
- Platform-level tools disabled
- Validation is enforced and cannot be bypassed

### DIGITAL_TWIN Mode — Advisory Only

In `DIGITAL_TWIN` mode, the server operates as a read-only calculation and
decision-support tool. This means:

- **No direct plant control** — no tools can write back to operational systems.
- **No autonomous execution** — state-modifying tools (sessions, variable
  writes) are blocked; EXECUTION requires separate approval architecture.
- **No write-back to operational data** — the server computes answers and
  recommendations but does not act on them.

This makes it suitable for operator decision support, what-if analysis,
and monitoring dashboards without introducing control risk.

### Transport Security & Observability (opt-in)

Two enterprise capabilities are wired into the HTTP transport but **disabled by
default**, so STDIO/desktop and single-user HTTP keep working with zero
configuration and no external dependencies. Both activate automatically under
the Quarkus `enterprise` profile (`-Dquarkus.profile=enterprise` or
`QUARKUS_PROFILE=enterprise`).

- **OIDC authentication** (`quarkus-oidc`) — bearer-token auth for the `/mcp`
  HTTP endpoints, backing the ENTERPRISE governance gates. The tenant is
  disabled by default. To enable, point at your IdP:

  ```properties
  quarkus.oidc.tenant-enabled=true
  quarkus.oidc.auth-server-url=https://login.microsoftonline.com/<tenant-id>/v2.0
  quarkus.oidc.client-id=<client-id>
  ```

  In the `enterprise` profile, the `/mcp` and `/mcp/*` paths require an
  authenticated principal. STDIO remains unauthenticated.
- **OpenTelemetry tracing** (`quarkus-opentelemetry`) — distributed traces of
  MCP HTTP tool invocations for governance and observability, exportable to any
  OTLP collector (Jaeger, Tempo, Honeycomb, Azure Monitor). The SDK is disabled
  by default. To enable:

  ```properties
  quarkus.otel.sdk.disabled=false
  quarkus.otel.exporter.otlp.traces.endpoint=http://localhost:4317
  ```

These complement the existing application-level governance (`SecurityRunner`
API keys, audit log, rate limiting) by adding transport-level identity and
observability for enterprise deployments.

---

## Tier 1 — Trusted Core (24 tools)

Validated against NIST/experimental data. Available in all deployment modes.
Each tool has documented accuracy bounds and clear error behavior.

> For the full authoritative contract including version tracking, see
> [MCP_CONTRACT.md](MCP_CONTRACT.md).

| Tool                            | Category    | Description                                                     |
| ------------------------------- | ----------- | --------------------------------------------------------------- |
| `runFlash`                    | CALCULATION | Phase equilibrium flash (TP, PH, PS, TV, dew/bubble point, hydrate) |
| `runProcess`                  | CALCULATION | ProcessSystem or ProcessModel simulation from JSON definition   |
| `calculateStandard`           | CALCULATION | Gas/oil quality per 22 standards (ISO, AGA, GPA, EN)            |
| `getPropertyTable`            | CALCULATION | Property table across T or P range                              |
| `getPhaseEnvelope`            | CALCULATION | Full PT phase envelope                                          |
| `validateInput`               | ADVISORY    | Pre-flight input validation with typo correction                |
| `validateResults`             | ADVISORY    | Validate results against engineering design rules               |
| `searchComponents`            | ADVISORY    | Fuzzy search across 100+ components                             |
| `getCapabilities`             | ADVISORY    | Structured capabilities manifest                                |
| `getExample`                  | ADVISORY    | One runnable example call for each tool, and more by category   |
| `getSchema`                   | ADVISORY    | JSON Schema definitions                                         |
| `getBenchmarkTrust`           | ADVISORY    | Per-tool validation status and accuracy bounds                  |
| `checkToolAccess`             | ADVISORY    | Pre-flight tool access check                                    |
| `manageIndustrialProfile`     | ADVISORY    | Deployment profile management                                   |
| `listSimulationUnits`         | ADVISORY    | List addressable units in a process                             |
| `listUnitVariables`           | ADVISORY    | List INPUT/OUTPUT variables for a unit                          |
| `getSimulationVariable`       | ADVISORY    | Read one address or a batch on one solved model                |
| `compareSimulationStates`     | ADVISORY    | Diff two process state snapshots                                |
| `diagnoseAutomation`          | ADVISORY    | Self-healing diagnostics for automation addresses               |
| `getAutomationLearningReport` | ADVISORY    | Automation correction and failure history                       |
| `getProgress`                 | ADVISORY    | Progress query for tracked long-running work                    |
| `manageModel`                 | EXECUTION   | Register a process model once and reuse it by `modelId`         |
| `inspectApi`                  | ADVISORY    | Inspect version-matched public Java API signatures              |

### Model handles

Every tool that takes a process definition also accepts a `modelId` in place of the
full flowsheet JSON. Register the model once, then address it for the rest of the
conversation:

```jsonc
// 1. Register — returns modelId "model_a1b2c3d4e5f6a7b8"
manageModel({ "action": "register", "name": "HP separation", "processJson": { /* ... */ } })

// 2. Use the handle anywhere processJson is expected
runProcess("model_a1b2c3d4e5f6a7b8")
listSimulationUnits("model_a1b2c3d4e5f6a7b8")
getAdjustableParameters("model_a1b2c3d4e5f6a7b8")
```

Use the same registered `modelId` as `processJson` for `listSimulationUnits`,
`listUnitVariables` and `getSimulationVariable`. Sequential calls reuse the solved
flowsheet while it remains cached for the same caller and revision. A revision
invalidates the solve. Discover the addresses again if equipment or outlets change.
Inline definitions still run independently on each call.

This avoids re-sending and re-parsing a multi-kilobyte flowsheet on every question,
keeps a chat session anchored to one model, and gives results a revision to cite.
`manageModel(action='revise')` keeps the handle stable and increments the revision.
To edit existing operating conditions, call `manageModel` with this `modelJson`
after registering a model whose Stream named `feed` has
`properties.flowRate: [1000, "kg/hr"]`. Use the actual modelId and revision.

```json
{
  "action": "patch",
  "modelId": "model_a1b2c3d4e5f6a7b8",
  "baseRevision": 1,
  "preview": true,
  "changes": [
    {"unit": "feed", "property": "flowRate", "value": [1250, "kg/hr"]}
  ]
}
```

Review `changes[].before` and `changes[].after`. Send the same request with
`preview: false` to commit. The revision advances once for the batch. A stale
revision fails with `REVISION_CONFLICT`. Inspect the latest definition before
retrying. Call `runProcess` with the same handle to solve the changed model.
After committing the edit, compare with the original feed and run that
baseline again under its own handle. Use the actual ID from registration.

```jsonc
manageModel({"action":"compare","modelId":"model_a1b2c3d4e5f6a7b8","fromRevision":1})
// changes contains the feed flow before and after the edit.
manageModel({"action":"clone","modelId":"model_a1b2c3d4e5f6a7b8","fromRevision":1})
// Pass the NEW modelId to runProcess. The source stays at 1250 kg/hr.
```

Use `inspect` to find `earliestRevision` and `revision`. Comparison covers
retained operating changes only. Full model replacement clears that history.
Cloning copies a definition and its external references. It does not copy
reservoir files, simulation results or transient state. Delete the temporary
handle when finished.

### Reopen after restarting a server

On a server with [project storage](MCP_CONTRACT.md#saved-projects) enabled,
save the current working revision and keep the two identifiers in the reply.

```json
{"action":"saveProject","modelId":"model_a1b2c3d4e5f6a7b8","baseRevision":2}
```

After restarting on the same private volume, call `listProjects` to find the
latest revisions. Pass `projectId` and the desired `projectRevision` to
`openProject`. Run the returned `modelId` to calculate results. For an
append, include the latest project ID and revision in the save command.
External deck references require the portable E300 workflow.

### Transfer between servers

For a small model you can keep your original JSON and register it again.
To save the current revision, including edits, use `export` before the
session ends. A large `get` response may omit the definition.

```json
{"action":"export","modelId":"model_a1b2c3d4e5f6a7b8","baseRevision":2}
```

Join the returned `chunk` strings without changing whitespace. Until
`complete`, repeat with `offset` set to `nextOffset` and the same
`definitionSha256`. Verify the UTF-8 checksum and save both text and digest
in approved storage. On a fresh server call `register` with the exact
`processJson` string and `definitionSha256`. When one request is too large,
send `import` pages with `chunk`, `totalChars`, `definitionSha256` and
`offset` starting at zero. Continue with the returned `uploadId` and
`nextOffset` until the server issues a `modelId`. See the
[transfer contract](MCP_CONTRACT.md#saving-a-definition-for-another-server)
for limits. This transfers a definition only. Handles expire on restart.
External E300 files need a separate authorized transfer.

Models are scoped to the owner within the authenticated caller's tenant. Inline JSON keeps working
unchanged — a value is treated as a handle only when it starts with `model_`.

Run `python tests/protocol/benchmark_model_patch.py` from `neqsim-mcp-server` after packaging to measure warm registry edits and comparisons on 1,000 and 10,000 synthetic streams. It reports compact request size and elapsed STDIO time, excluding simulation.

### Auto-Validation

Seven calculation tools (`runFlash`, `runProcess`, `runPVT`, `runPipeline`,
`calculateStandard`, `runFlowAssurance`, and `runMaterialsReview`) automatically validate their
output against engineering design rules. In governed deployment profiles,
validation is automatically applied and cannot be disabled.

Validation results include:

- Convergence status
- Consistency checks
- Known limitations
- Warnings for out-of-range conditions

### Benchmark Trust

Before relying on a tool for design decisions, query its validation status:

```json
{"action": "getTool", "toolName": "runFlash"}
```

Returns maturity level, reference validation cases, accuracy bounds, known
limitations, and unsupported conditions.

---

## Tier 2 — Engineering Advanced (32 tools)

Tested against literature and industry cases. Available in `DESKTOP_ENGINEER`
and `STUDY_TEAM` modes. Blocked in `DIGITAL_TWIN` and `ENTERPRISE` by
code-level `enforceAccess()` — returns structured error JSON, not a silent skip.

| Tool                            | Description                                                                                                                                          |
| ------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------- |
| `runPVT`                      | PVT lab experiments (CME, CVD, DL, separator, swelling, GOR)                                                                                         |
| `runPipeline`                 | Multiphase pipeline flow (Beggs & Brill or two-fluid) with heat transfer to the surroundings and profiles                                            |
| `runFlowAssurance`            | Hydrate, wax, asphaltene, corrosion, erosion, cooldown, emulsion                                                                                     |
| `runChemistry`                | Pitzer qualification, activity-consistent single/competing scale equilibrium, screening scale, corrosion, inhibitors, scavengers, and CO2 over amines |
| `runWaterHammer`              | Water/liquid-hammer screening for valve closure, pump trip, and check-valve scenarios                                                                |
| `runRootCauseAnalysis`        | Ranked equipment root-cause hypotheses from reliability, historian, STID, and simulation evidence                                                    |
| `runMaterialsReview`          | Process-wide material selection, degradation, CUI, and remaining-life review from process/STID data                                                  |
| `runOpenDrainReview`          | NORSOK S-001 open-drain review from normalized STID/P&ID and tag evidence                                                                            |
| `runNorsokS001Clause10Review` | NORSOK S-001 process safety system review from C&E, SRS, PSV, and instrument evidence                                                                |
| `crossValidateModels`         | Cross-validate process under multiple EOS models                                                                                                     |
| `runParametricStudy`          | Multi-variable parametric sweep                                                                                                                      |
| `runAgenticEngineering`       | Plan engineering workflows, score result evidence, and rank candidate studies                                                                        |
| `runBatch`                    | Multi-point sensitivity sweep                                                                                                                        |
| `sizeEquipment`               | Quick equipment sizing (separator, compressor)                                                                                                       |
| `designUtilities`             | Screening-level utility design (boiler, deaerator, refrigeration, nitrogen, steam network)                                                           |
| `compareProcesses`            | Compare process configurations side by side                                                                                                          |
| `generateReport`              | Structured engineering report generation                                                                                                             |
| `generateVisualization`       | Inline SVG/Mermaid/HTML visualization                                                                                                                |
| `queryDataCatalog`            | Browse component, standards, material, and EOS databases                                                                                             |
| `setSimulationVariable`       | Set an input variable and re-run a simulation                                                                                                        |
| `saveSimulationState`         | Save process state as a JSON snapshot                                                                                                                |
| `runOperationalStudy`         | P&ID/tag-driven valve scenarios, field-data binding, controller response metrics, and evidence-package bottleneck reports on a local simulation copy |
| `runRelief`                   | PSV sizing per API 520/521                                                                                                                           |
| `runLOPA`                     | Bounded caller-supplied LOPA screening; IEC 61511/CCPS context only, with qualified process-safety review required                                   |
| `runSIL`                      | Bounded caller-supplied SIF PFD screening; indicative SIL band only, with independent functional-safety assessment required                           |
| `runRiskMatrix`               | Bounded generic 5x5 screening of caller-supplied probability and consequence inputs; no standards-conformance claim                                  |
| `runFlareNetwork`             | Flare radiation and safe-distance contours                                                                                                           |
| `runHAZOP`                    | Simulation-backed IEC 61882 HAZOP worksheets from ProcessSystem scenarios                                                                            |
| `runHazopScenario`            | Quantify a single HAZOP deviation (node + guide-word/parameter) against a process simulation                                                         |
| `runBarrierRegister`          | Evidence-linked PSF/SCE barrier register handoffs                                                                                                    |
| `runSafetySystemPerformance`  | Active/passive safety-system performance analysis with quantitative SIL/PFD bridge                                                                   |

### Capacity study: how far can the rate go, and what stops it?

`runParametricStudy` sizes the equipment at the base case when `baseProcess` holds
`"autoSizing": {"enabled": true, "safetyFactor": 1.2}`, and holds those sizes while the
inputs are swept. Supplied dimensions, compressor charts and valve Cv values are kept.

```json
{
  "baseProcess": {"autoSizing": {"enabled": true}, "fluid": {}, "process": []},
  "sweeps": [{"address": "feed.flowRate", "unit": "kg/hr", "from": 80000, "to": 140000, "steps": 7}]
}
```

Each case has a `utilization` object with the percentage and limiting constraint per
unit and the `bottleneck`. With one swept input, `capacityLimit` gives the highest
sampled value with every unit at or below 100 % and what stops the next one. Values are
not interpolated, so refine the sweep around the limit. Generated sizes and compressor
maps are screening estimates. Repeated `runProcess` calls with `autoSizing` size the
equipment again for each rate and cannot show a bottleneck.

With utilization enabled, each solved case also provides `byTag`. Use
`cases[i].byTag["V-101"]` for a unit with `tagName: "V-101"`. The key falls back
to the unit name for a blank or absent tag. Each value is an array so shared
tags and collisions with fallback names keep all rows. Read `name` and
`keySource` to identify the model unit. Check `converged` and `valid` before
using a case. These fields and the original name-keyed `utilization.units`
remain authoritative for the study.

Rows include shaft power in `power_kW` where available and the solved capacity
snapshot's `constraints`. Each constraint retains its unit, basis, applicable
limit, role and source when supplied. A disabled check reports
`status: "not_evaluated"` and omits its reading and utilization. A unit with
no evaluated checks has `capacityStatus: "not_evaluated"`. The snapshot
reflects the checks enabled by the study, including automatic sizing.

The per-unit `massBalance` reports the solver's residual in `unit` (kg/sec)
and `percentError` when `evaluated` is true. The case's `massBalanceStatus`
uses the configured per-unit threshold. Facility closure and instrument
registration are outside this report. `energyBalanceStatus` is
`not_evaluated` because the unit mass checks provide no energy residual.

`tagReportStatus` is `reported`, `not_evaluated` for a failed solve, or
`unavailable` if diagnostic collection failed. Complete `byTag` objects have
a shared 512 KiB budget per study, measured as individually serialized
UTF-8 JSON. The first case exceeding that budget and later solved cases
report `omitted_size_limit` without losing ordinary results. Use a smaller
sweep to retrieve their detail.

`runProcess` warns with `EQUIPMENT_NOT_SIZED` when a separator or compressor has no
design basis, because its utilization is then not meaningful.

---

## Tier 3 — Experimental (18 tools)

Use characterizeFluid with reportJson for the [Volve PVT example](docs/API_REFERENCE.md#experimental-oil-characterization).

The desktop flowsheet tools runOptimization and checkProductSpecs share a single-area evaluator. See the [screening guide](../devtools/process_capacity_basis.md) for definitions, units, limits and examples. Both are experimental and lack a qualified plant benchmark.

Functional but limited validation or high-autonomy tools. `DESKTOP_ENGINEER`
only. Blocked in all other modes by code-level `enforceAccess()`.
Interfaces may change between minor versions.

| Tool                           | Description                                                         |
| ------------------------------ | ------------------------------------------------------------------- |
| `runReservoir`               | Material balance reservoir simulation                               |
| `runFieldEconomics`          | NPV/IRR/cash flow with fiscal regimes + decline curves              |
| `runDynamic`                 | Transient dynamic simulation with auto-instrumented PID controllers |
| `runBioprocess`              | Bioprocessing reactors (AD, fermentation, gasification, pyrolysis)  |
| `solveTask`                  | Keyword-routed fixed plans — results require engineer review       |
| `composeWorkflow`            | Chain simulation steps into multi-domain workflows                  |
| `bridgeTaskWorkflow`         | Convert MCP tool output to task_solve results.json format           |
| `manageSession`              | Persistent simulation sessions                                      |
| `streamSimulation`           | Async simulation with incremental polling                           |
| `composeMultiServerWorkflow` | Bounded metadata-only multi-server planning                         |
| `manageSecurity`             | API key management, rate limiting, audit logging                    |
| `manageState`                | Save and load session reports                                   |
| `manageValidationProfile`    | Jurisdiction-specific validation profiles                           |
| `runPlugin`                  | Run or list registered MCP runner plugins                           |
| `runCapability`              | Discover runtime methods and invoke bounded JSON-safe static calculations |

### Bounded task-solver contract

`solveTask` requires a non-blank task description and recognizes only the
documented keyword families for compression, separation, dehydration,
pipeline, PVT, flow assurance, reservoir, economics, and dynamic studies.
Each family maps to a deterministic fixed plan of existing NeqSim runners.
The caller supplies the fluid and runner parameters; unsupported descriptions
fail closed. Step outputs are collected in the report but are not
semantically translated into later runner inputs.

This contract does not establish general natural-language planning, arbitrary
tool or code execution, semantic compatibility between steps, numerical
validity, convergence, conservation, facility completeness, certification, or
engineering approval. See
[the bounded qualification evidence](docs/evidence/TASK_SOLVER_CONTRACT.md).

### Enforcement Example

When a blocked tool is called, the response is:

```json
{
  "status": "blocked",
  "tool": "solveTask",
  "mode": "ENTERPRISE",
  "tier": "EXPERIMENTAL",
  "reason": "Tool 'solveTask' is not available in ENTERPRISE mode. This mode allows Tier 1 (TRUSTED_CORE) only.",
  "remediation": "Switch to DESKTOP_ENGINEER mode or request approval for this tool."
}
```

### Tool Categories

Tool categories reflect increasing levels of operational impact and therefore
increasing governance requirements.

| Category              | Description                                                 |
| --------------------- | ----------------------------------------------------------- |
| **ADVISORY**    | Read-only, always safe — discovery, validation, inspection |
| **CALCULATION** | Stateless engineering computation                           |
| **EXECUTION**   | State-modifying — sessions, variable writes, task solving  |
| **PLATFORM**    | Infrastructure — security, persistence, multi-server       |

---

## Install from GitHub Release (3 steps)

Pick **jar** or **Docker** — both are first-class paths.

<table>
<tr>
<th width="50%">Option A — Jar (requires Java 21+)</th>
<th width="50%">Option B — Docker (no Java needed)</th>
</tr>
<tr><td>

> **Find the latest release:** [github.com/equinor/neqsim/releases](https://github.com/equinor/neqsim/releases)
> — look for the assets named **`neqsim-mcp-server-*-runner.jar`** and **`neqsim-mcp-server-*-runner.jar.sha256`**.

<details>
<summary><strong>Install Java 21+ (if using the jar path)</strong></summary>

| OS                              | Command                                           |
| ------------------------------- | ------------------------------------------------- |
| **macOS**                 | `brew install openjdk@21`                       |
| **Linux (Ubuntu/Debian)** | `sudo apt install openjdk-21-jdk`               |
| **Windows**               | `winget install EclipseAdoptium.Temurin.21.JDK` |

Verify: `java -version` should show 21 or higher.

</details>

---

## Capabilities Overview

The server exposes 74 tools organized as 24 trusted-core, 32 engineering-advanced,
and 18 experimental tools, plus 9 guided-workflow prompts and 13 browsable resources.

Discovery is intentionally machine-readable. `getCapabilities` describes all 74 tools with schema
links, examples, setup templates, unit guidance, process JSON contracts, benchmark trust, lifecycle
metadata, and safety-review policy. High-use tools have detailed schemas and runnable examples; the
remaining tools have generic contract-level schemas and starter examples so agents can still detect
and route every advertised capability.

### Runtime Java Capability Discovery

Use `runCapability` when the required calculation is not represented by a curated domain tool.
Its search action indexes the NeqSim classes present in the running artifact, so discovery stays
matched to the deployed version. Each result declares one execution route:

- `static-json` — a public static method with JSON-safe parameters and return type; invoke it with
  `runCapability` using the exact class, method, parameter types, and ordered arguments.
- `process-json` — stateful process equipment; construct and run it through `runProcess` rather than
  reflective instantiation.
- `inspect-only` — discoverable API that is not eligible for generic execution; use `inspectApi` to
  confirm signatures and then select a curated tool or implement an explicit adapter.

Generic execution is intentionally narrower than discovery. It permits only public static methods
in approved NeqSim domain packages with scalar, enum, or bounded-array inputs and outputs. MCP
runners, agentic dispatchers, raw generic containers, unsafe Java/platform types, oversized
requests, and oversized results are rejected. Argument conversion and result serialization happen
inside the five-second worker budget. Timeout cancellation uses Java interruption and is therefore
cooperative; methods that ignore interruption may continue on a daemon thread, so long-running or
stateful calculations must use a curated runner or `runProcess`. This supports newly added
thermodynamic correlations without adding one MCP tool per Java method while preserving the safety
boundary for stateful simulations.

## Complete Tool Inventory

See the tier sections above for the governance model. Platform and automation
tools are summarized here for operational use:

### Process Automation (String-Addressable)

These tools enable direct variable access on running simulations.
Read-only tools are classified as **Tier 1** (available in all modes).
Write operations (`setSimulationVariable`, `saveSimulationState`) are
**Tier 2** — blocked in `DIGITAL_TWIN` and `ENTERPRISE` modes.

| Tool                            | Description                                                |
| ------------------------------- | ---------------------------------------------------------- |
| `listSimulationUnits`         | List all addressable equipment in a process                |
| `listUnitVariables`           | List all variables (INPUT/OUTPUT) for a unit               |
| `getSimulationVariable`       | Read one address or a batch on one solved model           |
| `setSimulationVariable`       | Set an INPUT variable and re-run the process               |
| `saveSimulationState`         | Save a complete process state as a JSON snapshot           |
| `compareSimulationStates`     | Diff two state snapshots to find what changed              |
| `diagnoseAutomation`          | Self-healing diagnostics with fuzzy name matching          |
| `getAutomationLearningReport` | Operation history, error patterns, and learned corrections |
| `getProgress`                 | Check progress of long-running simulations                 |

### Guided Workflow Prompts (9)

| Prompt                          | Description                              |
| ------------------------------- | ---------------------------------------- |
| `design_gas_processing`       | Step-by-step gas processing design       |
| `pvt_study`                   | Complete PVT study workflow              |
| `flow_assurance_screening`    | Pipeline flow assurance screening        |
| `field_development_screening` | Field development concept screening      |
| `co2_ccs_chain`               | CO2 CCS chain analysis                   |
| `teg_dehydration_design`      | TEG dehydration unit design              |
| `biorefinery_analysis`        | Biorefinery process analysis             |
| `dynamic_simulation`          | Dynamic simulation with controller setup |
| `pipeline_sizing`             | Multiphase pipeline sizing               |

### Browsable Resources (13)

| URI                                     | Description                                                  |
| --------------------------------------- | ------------------------------------------------------------ |
| `neqsim://example-catalog`            | Full catalog of all examples                                 |
| `neqsim://schema-catalog`             | Full catalog of all JSON schemas                             |
| `neqsim://setup-templates`            | Major workflow setup templates                               |
| `neqsim://examples/{category}/{name}` | Specific example by category and name                        |
| `neqsim://schemas/{tool}/{type}`      | Specific schema by tool and input/output                     |
| `neqsim://setup-templates/{id}`       | Specific setup template by id                                |
| `neqsim://components`                 | Component families (hydrocarbons, acid gases, glycols, etc.) |
| `neqsim://components/{name}`          | Full properties for a component (Tc, Pc, omega, MW)          |
| `neqsim://standards`                  | Design standards catalog (ASME, API, DNV, ISO, NORSOK)       |
| `neqsim://standards/{code}`           | Parameters for a specific design standard                    |
| `neqsim://models`                     | Equation of state models with recommendations                |
| `neqsim://materials/{type}`           | Material grades and properties                               |
| `neqsim://data-tables`                | All queryable database tables                                |

---

## Connect to Your LLM

### Claude Desktop

Edit `%APPDATA%\Claude\claude_desktop_config.json` (Windows) or
`~/Library/Application Support/Claude/claude_desktop_config.json` (macOS):

<table>
<tr>
<th width="50%">Jar</th>
<th width="50%">Docker</th>
</tr>
<tr><td>

Restart Claude Desktop.

### VS Code Copilot

Add to `.vscode/mcp.json`:

<table>
<tr>
<th width="50%">Jar</th>
<th width="50%">Docker</th>
</tr>
<tr><td>

Restart VS Code.

### Cursor / Other MCP Clients

Any MCP STDIO client works. Point it at one of:

```bash
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dquarkus.profile=stdio \
     -jar /path/to/neqsim-mcp-server-3.12.1-runner.jar          # jar
docker run -i --rm ghcr.io/equinor/neqsim-mcp-server:latest    # docker
```

> **Launching the jar directly?** Both flags matter. JSON-RPC framing is UTF-8, but
> `System.out` follows the platform console encoding — on a non-UTF-8 default
> (Windows cp1252) the server emits bytes that break a conforming client
> mid-response. `-Dquarkus.profile=stdio` binds an ephemeral HTTP port, so a busy
> port 8080 (a second editor window, or a stale server) cannot abort startup and
> take the stdio session with it. The Docker image sets the encoding flags
> already, and is isolated from host port conflicts.

### Streamable HTTP Transport

The server also supports Streamable HTTP transport for web-based clients and
remote access. By default, the current MCP HTTP endpoint is available at
`http://localhost:8080/mcp` when the server starts. The legacy HTTP/SSE endpoint
remains available at `http://localhost:8080/mcp/sse` for older clients. CORS is
configured for local development frontends (`localhost:3000`, `localhost:5173`).

To use Streamable HTTP with an MCP client that supports it, configure the server
URL instead of stdin/stdout command:

```json
{
  "mcpServers": {
    "neqsim": {
      "url": "http://localhost:8080/mcp"
    }
  }
}
```

---

## Quick Start: Example Conversation

**You:** "What is the dew point temperature of 85% methane, 10% ethane, 5% propane at 50 bara?"

**LLM** *(calls Tier 1 tool `runFlash` with `flashType: "dewPointT"`)*

**LLM responds:** "The dew point temperature is -42.3°C at 50 bara (SRK equation of state, converged in 12 iterations). Below this temperature, liquid will begin to condense."

Every response includes **provenance** (EOS model, convergence, limitations)
and **auto-validation** against engineering design rules.

**More examples:**

> "What is the density of natural gas (90% methane, 10% ethane) at 80 bara and 35°C?"

> "Plot the phase envelope for 85% methane, 10% ethane, 5% propane"

> "Simulate gas at 80 bara going through a separator then a compressor to 150 bara"

The LLM discovers NeqSim's tools automatically via MCP, reads the capability
manifest, embedded examples, schemas, and setup templates, then calls the tools
to compute rigorous answers.

---

## Task Workflow Bridge

The `bridgeTaskWorkflow` tool converts MCP tool outputs into the `results.json`
format used by the task-solving workflow. This enables end-to-end integration
between MCP-based AI assistants and the engineering task-solving pipeline in
`task_solve/`.

| Action            | Description                                                       |
| ----------------- | ----------------------------------------------------------------- |
| `toResultsJson` | Convert an MCP tool response to task_solve`results.json` schema |
| `getSchema`     | Get the full`results.json` schema documentation                 |

Example: after running a flash calculation via the MCP server, bridge the result
into the task-solving format for report generation:

```json
{
  "action": "toResultsJson",
  "toolOutput": {"status": "success", "flash": {"numberOfPhases": 1}},
  "sourceRunner": "runFlash",
  "taskTitle": "Dew Point Study"
}
```

The bridge takes key results from the replies of `runFlash`, `runProcess`,
`runPVT`, `runPipeline`, `calculateStandard` and `runFieldEconomics` and maps
them into the standard `results.json` structure with `key_results`,
`validation`, `approach`, and `conclusions` sections. `taskTitle` is written to
`task_title`.

The names state the unit. A flowsheet gives flow, temperature and pressure of its
streams and equipment outlets, and duty and power of the equipment, for example
`K-101.power_kW` or `HP Sep.gas.temperature_C`. The curves of a PVT experiment go
to `tables`. When no number is found, as for the other tools, the `qualityGate`
is `warning` and `warnings` says so; add the results yourself.

Send the whole reply of the calculation tool as `toolOutput`, not only its `data`. The bridge does not check the
results, but it repeats what the source says about them:

| Source | `qualityGate` of the bridge | `validation.acceptance_criteria_met` | Generated `conclusions` |
| --- | --- | --- | --- |
| success, gate `passed` | `passed` | `true` | names the tool |
| gate `warning`, status `partial`, not converged, or no status at all | `warning` | `false` | says that the results are not accepted, and why |
| gate `failed` or `blocked` | `failed` | `false` | says that the results are not accepted, and why |
| status `error` | `failed` | `false` | says that the calculation failed, and why |

The `status` of the reply is `success` when the conversion worked, also for a failed source. Your own `conclusions`
are used unchanged, so write them yourself for anything that goes into a report.

`toolOutput`, and `data` of `generateReport`, can be the reply as a JSON object or the JSON text of that object. When
the request cannot be read, the `status` is `error` and the `qualityGate` names the argument and says that no
calculation was judged.

---

## Session Management

The `manageSession` tool supports incremental workflows in the running server:

```
"Create a session" → "Add a compressor" → "Change the pressure" → "Compare states"
```

| Action           | Description                                             |
| ---------------- | ------------------------------------------------------- |
| `create`       | Start a new session with a fluid and process definition |
| `addEquipment` | Add equipment to the current process                    |
| `modify`       | Change a parameter and re-run                           |
| `run`          | Re-run the current process                              |
| `getState`     | Get current session state                               |
| `list`         | List the caller's live sessions                         |
| `close`        | End the session                                         |

Live sessions expire when the server restarts. Use [saved projects](MCP_CONTRACT.md#saved-projects)
to reopen a model definition in a fresh working model. Runtime checkpoints for resuming
transient trajectories are currently unsupported.

---

## Streaming & Async Simulations

The `streamSimulation` tool runs long simulations in the background with incremental polling:

| Operation                                    | Description                                                  |
| -------------------------------------------- | ------------------------------------------------------------ |
| `startSweep` / `startParametricSweep`    | Sweep a variable range and poll for results as they complete |
| `startDynamic` / `startDynamicStreaming` | Run a transient sim and poll for time-step results           |
| `startMonteCarlo`                          | Run N iterations with random inputs (uncertainty analysis)   |
| `poll` / `pollResults`                   | Get new results since last check                             |
| `cancel` / `cancelOperation`             | Cancel a running operation                                   |
| `list` / `listOperations`                | List all active operations                                   |

Starts fail closed unless work is explicitly bounded: 1–1000 sweep points,
1–10,000 dynamic steps, or 1–1000 Monte Carlo iterations. Poll cursors must be
non-negative and each poll returns at most 100 records, with
`nextPollIndex` and `hasMoreResults` for continuation. Standard response
`status` remains `success` or `error`; asynchronous lifecycle state is
reported separately as `operationStatus`. `listOperations`
reports these fixed request limits together with the shared execution policy.

Operations are visible only to their initiating principal, retained only in the
current server process, and removed 30 minutes after terminal activity. A
restart loses them; cancellation and timeout are cooperative rather than hard
process isolation. Streaming results preserve the underlying NeqSim model
behavior and require independent engineering review. See
[the bounded streaming contract](docs/evidence/STREAMING_SIMULATION_CONTRACT.md).

---

## Inline Visualization

The `generateVisualization` tool returns inline visual content:

| Canonical type     | Aliases                         | Format  | Description                                      |
| ------------------ | ------------------------------- | ------- | ------------------------------------------------ |
| `phaseEnvelope`  | —                               | SVG     | PT phase envelope                                |
| `flowsheet`      | `flowsheetDiagram`              | Mermaid | Process diagram from equipment and connections   |
| `compressorMap`  | —                               | SVG     | Compressor map with operating-point annotations  |
| `propertyTable`  | `styledTable`, `table`          | HTML    | Styled table from headers and rows                |
| `barChart`       | —                               | SVG     | Bar chart from labels and values                  |
| `pieChart`       | —                               | SVG     | Pie chart from categories and values              |
| `lineChart`      | —                               | SVG     | Line chart from xValues and yValues               |

Flowsheet diagrams take a non-empty `equipment` list. Give equipment unique names
and use those exact names in connection `from` and `to` fields. Names can contain
spaces, brackets, and punctuation. Omit `connections` to join adjacent equipment
in list order, or pass an empty list to draw unconnected nodes. A `process`
definition without an `equipment` list returns a warning instead of a diagram.

---

## Validation Profiles

The `manageValidationProfile` tool applies jurisdiction-specific design rules:

| Profile     | Standards               | Description                 |
| ----------- | ----------------------- | --------------------------- |
| `ncs`     | NORSOK, PSA, DNV        | Norwegian Continental Shelf |
| `ukcs`    | API, HSE, PD 8010       | UK Continental Shelf        |
| `gom`     | API, BSEE, 30 CFR 250   | Gulf of Mexico              |
| `brazil`  | ANP, Petrobras N-series | Brazil pre-salt             |
| `generic` | ISO, API, ASME          | International baseline      |

Each profile maps equipment types to applicable standards and
includes specific design factors (e.g., NCS separator design pressure
factor = 1.1, NCS pipeline design factor = 0.77).

---

## State Persistence

The `manageState` tool saves session reports as JSON and can read them after a server restart:

| Action      | Description                                           |
| ----------- | ----------------------------------------------------- |
| `save`    | Save current session state to a versioned JSON file   |
| `load`    | Read a saved report, or initialize a fresh session if the file includes a process definition |
| `list`    | List all saved simulation files                       |
| `compare` | Diff two saved states                                 |
| `delete`  | Remove a saved state file                             |
| `export`  | Export state in a portable format                     |

States are stored in `<user-home>/.neqsim/saved_simulations/` by default. File names are
validated and legacy `filePath` loads are accepted only when the target remains
inside the configured storage directory. External storage directories are blocked
unless `NEQSIM_MCP_ALLOW_EXTERNAL_STATE_DIR=true` or
`neqsim.mcp.allowExternalStateDir=true` is set explicitly.

---

## Multi-Server Composition

The `composeMultiServerWorkflow` tool orchestrates across MCP servers:

| Workflow Template     | Steps                                                        |
| --------------------- | ------------------------------------------------------------ |
| `digital-twin`      | NeqSim sim → plant historian comparison → tuning           |
| `feed-study`        | Multi-EOS flash → process sim → economics                  |
| `vendor-evaluation` | Process spec → vendor matching → cost comparison           |
| `safety-study`      | Process sim → hazard identification → consequence analysis |

Pre-registered server types: `cost-estimation`, `plant-historian`, `cad-3d`,
`document-extraction`, `safety-analysis`.

This is a bounded metadata-only surface. It never opens connections or invokes
external tools. Requests are capped at 16,384 UTF-8 bytes; plan tasks are
non-blank and at most 4096 characters; custom metadata is limited to 32 server
records with bounded, deduplicated tool and format lists. Built-ins are
protected, and endpoint, command, environment, header, credential, token, API
key, and secret fields fail closed. The authorized host remains responsible
for external discovery, authentication, transport security, data governance,
step execution, semantic compatibility, and independent engineering review.
Custom records are process-local and are not durable, distributed, or
tenant-isolated. See
[the bounded composition contract](docs/evidence/MULTI_SERVER_COMPOSITION_CONTRACT.md).

---

## Security & Audit

The `manageSecurity` tool provides API key management and audit logging:

| Action            | Description                                      |
| ----------------- | ------------------------------------------------ |
| `createApiKey`  | Generate a new API key with role and rate limits |
| `revokeApiKey`  | Revoke an existing key                           |
| `authenticate`  | Validate an API key                              |
| `getAuditLog`   | Query the audit trail                            |
| `getRateLimits` | View current rate limit status                   |
| `setConfig`     | Update security configuration                    |

Profile administration is separate from API-key authentication. Configure
`NEQSIM_MCP_ADMIN_TOKEN` or `neqsim.mcp.adminToken` before using
`manageIndustrialProfile.setActive` or `manageIndustrialProfile.approveTool`.

### Caller identity

Credentials are never accepted as tool arguments. The transport resolves the
caller once per request and binds a principal that governance then evaluates:

| Transport         | Identity source                                      |
| ----------------- | ---------------------------------------------------- |
| HTTP (enterprise) | OIDC bearer token — subject, tenant and roles claims  |
| STDIO             | `NEQSIM_MCP_API_KEY` environment variable            |
| Local desktop     | Anonymous (security enforcement disabled by default)  |

Server state is scoped to that principal: sessions, streaming operations and
registered models are visible only to their owner, one-shot approvals are bound
to the principal they were granted for, and audit entries record subject and
tenant. When enforcement is enabled, `manageSecurity` stays reachable so an
operator can recover, but its privileged actions require the admin token.

### Execution limits

Asynchronous work runs on a bounded pool with a wall-clock timeout and a
per-principal concurrency cap, so one caller cannot starve the server and a
non-converging run cannot hold a worker indefinitely. Current limits are
reported by `getCapabilities` under `modelLifecycle.executionPolicy` and by
`streamSimulation(action='list')`.

| Setting                                | Environment variable                       | Default              |
| -------------------------------------- | ------------------------------------------ | -------------------- |
| `neqsim.mcp.workers`                 | `NEQSIM_MCP_WORKERS`                     | CPU count (2..16)    |
| `neqsim.mcp.operationTimeoutSeconds` | `NEQSIM_MCP_OPERATION_TIMEOUT_SECONDS`   | 900 s                |
| `neqsim.mcp.maxOperationsPerPrincipal` | `NEQSIM_MCP_MAX_OPERATIONS_PER_PRINCIPAL` | 5                    |

Working sessions and operations are in-process. Saved project definitions
require the configured private volume and one server process per store.

### Hosting for remote MCP clients

Remote clients such as Microsoft Copilot Studio require a public HTTPS
Streamable HTTP endpoint with authentication on every connection and strict
Origin validation. Run with the enterprise Quarkus profile, which binds
`0.0.0.0`, enables the OIDC tenant, requires an authenticated principal on
`/mcp`, redirects insecure requests, and restricts CORS to an explicit
allowlist:

```bash
QUARKUS_PROFILE=enterprise \
NEQSIM_MCP_PROFILE=ENTERPRISE \
NEQSIM_MCP_ADMIN_TOKEN=<secret> \
NEQSIM_MCP_ALLOWED_ORIGINS=https://copilotstudio.microsoft.com \
QUARKUS_OIDC_AUTH_SERVER_URL=https://login.microsoftonline.com/<tenant-id>/v2.0 \
QUARKUS_OIDC_CLIENT_ID=<client-id> \
java -jar target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar
```

Never widen the CORS allowlist to `*` — it is the Origin gate that prevents
DNS-rebinding attacks against the Streamable HTTP transport. `NEQSIM_MCP_PROFILE=ENTERPRISE`
also reduces the exposed surface to the 24 trusted-core tools, which keeps the
tool list within what a Copilot Studio agent can reason about.

---

## Developer Build (from source)

If you want to build from source (for development or to use the latest unreleased code):

### Prerequisites

| Requirement | Version | Notes                                                                      |
| ----------- | ------- | -------------------------------------------------------------------------- |
| JDK         | 21+     | Quarkus requires 21+. The NeqSim core library targets Java 17. |
| Maven       | 3.9+    | Or use the Maven wrapper (`mvnw` / `mvnw.cmd`) from the parent project |
| NeqSim library | Matching reactor version | Install the core and MCP modules to the local Maven repo first (see below). |

### Build steps

**1. Install NeqSim to local Maven repo** (from the parent neqsim directory):

```bash
# Linux / macOS
./mvnw install -DskipTests -Dmaven.javadoc.skip=true

# Windows
.\mvnw.cmd install -DskipTests "-Dmaven.javadoc.skip=true"
```

**2. Build the MCP server:**

```bash
cd neqsim-mcp-server

# Linux / macOS (use the revision from the server POM)
../mvnw package -DskipTests -Dmaven.javadoc.skip=true

# Linux / macOS (use the local reactor revision)
../mvnw package -DskipTests -Dmaven.javadoc.skip=true -Plocal-dev

# Windows
..\mvnw.cmd package -DskipTests "-Dmaven.javadoc.skip=true"

# Windows (local reactor revision)
..\mvnw.cmd package -DskipTests "-Dmaven.javadoc.skip=true" -Plocal-dev
```

> **Tip:** The `-Plocal-dev` profile resolves NeqSim from Maven's configured local
> repository using the configured revision, so you can test MCP server changes
> against unreleased NeqSim core changes without publishing a release.

This produces: `target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar`.
The runner filename uses the MCP POM's version. Combined core and MCP releases
use exactly the same version; a separately dispatched MCP release may use a
higher patch version on the same core major/minor line. Prerelease images do not
replace the stable `latest` tag.

**3. Verify the server works:**

```bash
echo '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1.0.0"}}}' \
  | java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dquarkus.profile=stdio -jar target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar 2>/dev/null
```

**4. Run the comprehensive test suite:**

```bash
python tests/protocol/test_mcp_server.py
```

**5. (Optional) Test with MCP Inspector:**

```bash
npx @modelcontextprotocol/inspector java -jar target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar
```

---

## Connecting to LLM Clients (Developer Build)

> **Using a prebuilt jar or Docker?** See the [Install from GitHub Release](#install-from-github-release-3-steps)
> and [Connect to Your LLM](#connect-to-your-llm) sections above.

The workspace already includes `.vscode/mcp.json`. After building the uber-jar,
restart VS Code and Copilot will discover the NeqSim tools automatically.

For other clients, use the same config snippets from [Connect to Your LLM](#connect-to-your-llm),
replacing the jar path with your local build output:

```
target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar
```

---

## Tool & Resource Reference

For detailed parameter documentation, JSON formats, example calls, and
response schemas for all tools and browsable resources, see
**[docs/API_REFERENCE.md](docs/API_REFERENCE.md)**.

For the exact protocol-tested inventory of published tools, resources, resource templates, guided
prompts, deployment profiles, cross-layer capability coverage, test sources, guides, and current
known-limit/trust gaps, see
**[docs/SURFACE_INVENTORY.md](docs/SURFACE_INVENTORY.md)**.

---

## How the LLM Uses the Server (Typical Flow)

1. **Discovery** — The LLM calls `tools/list` and finds the 74 available tools. It reads
   the descriptions to understand what each tool does. Or it calls `getCapabilities`
   for a structured manifest of all NeqSim capabilities. It can also browse
   `neqsim://components`, `neqsim://models`, and `neqsim://setup-templates` to
   discover available data and setup patterns.
2. **Learning the format** — The LLM calls `getExample` or `getSchema`, or fetches
   `neqsim://setup-templates/{id}`, to see the expected JSON format and workflow setup.
   `getExample` with category `tool` and a tool name (`runPVT` or `run_pvt`) returns
   `{"tool": ..., "arguments": {...}}`. Send `arguments` unchanged in `tools/call`, then
   change the values. A `note` tells which call must come first or next.
3. **Validation (optional)** — Before running an expensive calculation, the LLM
   calls `validateInput` to catch typos and missing fields.
4. **Computation** — The LLM calls `runFlash`, `runProcess`, `runPVT`,
   `runFlowAssurance`, `runPipeline`, `runMaterialsReview`, `runFieldEconomics`, or any domain tool
   and gets physical results.
5. **Iteration** — Using `manageSession`, the LLM can incrementally build and
   modify processes. Using `streamSimulation`, it can run parametric sweeps and
   poll for results. Using `generateVisualization`, it can produce inline diagrams.
6. **Validation & Reporting** — The LLM calls `validateResults` to check
   against design rules, `manageValidationProfile` for jurisdiction-specific
   standards, and `generateReport` for structured output.
7. **Interpretation** — The LLM reads the JSON response and presents the
   results to the user in natural language, with units and context.

### Example Conversation

**User:** "What is the density of natural gas (90% methane, 10% ethane) at 80 bara and 35°C?"

**LLM internally calls:**

```json
runFlash({
  "components": "{\"methane\": 0.90, \"ethane\": 0.10}",
  "temperature": 35.0, "temperatureUnit": "C",
  "pressure": 80.0, "pressureUnit": "bara",
  "eos": "SRK", "flashType": "TP"
})
```

For `PH`, `PS` or `TV`, keep the same starting inputs and add the corresponding
top-level target: `enthalpy` (J/mol), `entropy` (J/molK) or `volume` (m3/mol).
Pass a number in the default unit or an object such as
`"volume": {"value": 0.28366408527, "unit": "L"}`. Litres specify total
volume, not molar volume. For `TV`, the volume is the real one: mass divided by
the density in the reply, so a volume from a `TP` reply gives its pressure back.
`flash.volumeBasis` in the reply repeats this. Missing required targets return `MISSING_SPEC`.

**LLM responds:** "The gas density is approximately 62.3 kg/m³ at 80 bara and 35°C
(SRK equation of state, single gas phase, Z-factor = 0.88)."

---

## Architecture

```
neqsim-mcp-server/                        # Separate Maven project (Java 21+)
├── pom.xml                                # Quarkus 3.33.1 + quarkus-mcp-server 1.12.0
├── tests/protocol/test_mcp_server.py                     # Comprehensive integration test suite
└── src/main/java/neqsim/mcp/server/
  ├── NeqSimTools.java                   # 74 @Tool-annotated MCP tools
    ├── NeqSimResources.java               # 7 @Resource + 6 @ResourceTemplate (13 endpoints)
    └── NeqSimPrompts.java                 # 9 @Prompt guided workflows

Delegates to the framework-independent neqsim-mcp module (neqsim-mcp/src/main/java/neqsim/mcp/):
├── runners/
│   │  ── Core ──
│   ├── FlashRunner.java                   # Flash calculations (9 flash types × 6 EOS)
│   ├── BatchRunner.java                   # Multi-point batch flash (sensitivity studies)
│   ├── PropertyTableRunner.java           # Property table sweep (T or P)
│   ├── PhaseEnvelopeRunner.java           # PT phase envelope calculation
│   ├── ProcessRunner.java                 # Process simulation via JsonProcessBuilder
│   ├── AutomationRunner.java              # String-addressable variable access
│   ├── CapabilitiesRunner.java            # Capabilities discovery manifest
│   ├── Validator.java                     # Pre-flight input validation (12+ check types)
│   ├── ComponentQuery.java                # Component database search & fuzzy matching
│   │  ── Domain Runners ──
│   ├── PVTRunner.java                     # PVT lab experiments (CME, CVD, DL, etc.)
│   ├── FlowAssuranceRunner.java           # Hydrate, wax, corrosion, etc.
│   ├── StandardsRunner.java               # Gas/oil quality per 22 industry standards
│   ├── PipelineRunner.java                # Multiphase pipeline flow (Beggs & Brill)
│   ├── ReservoirRunner.java               # Material balance reservoir simulation
│   ├── FieldDevelopmentRunner.java         # NPV, IRR, cash flow, decline curves
│   ├── DynamicRunner.java                 # Transient simulation with PID controllers
│   ├── BioprocessRunner.java              # AD, fermentation, gasification, pyrolysis
│   ├── CrossValidationRunner.java         # Multi-EOS cross-validation
│   ├── ParametricStudyRunner.java         # Multi-variable parametric sweeps
│   │  ── Strategic Runners ──
│   ├── SessionRunner.java                 # Persistent simulation sessions
│   ├── TaskSolverRunner.java              # Engineering task solving
│   ├── TaskWorkflowBridge.java            # Bridge MCP output to task_solve results.json
│   ├── EngineeringValidator.java          # Design rule validation
│   ├── ReportRunner.java                  # Structured report generation
│   ├── McpRunnerPlugin.java               # Plugin interface
│   ├── PluginRegistry.java                # Plugin lifecycle management
│   ├── ProgressTracker.java               # Long-running simulation tracking
│   │  ── Platform Runners ──
│   ├── StreamingRunner.java               # Async simulation with incremental polling
│   ├── VisualizationRunner.java           # SVG/Mermaid/HTML visualization
│   ├── CompositionRunner.java             # Multi-server orchestration
│   ├── SecurityRunner.java                # API keys, rate limiting, audit
│   ├── StatePersistenceRunner.java        # Simulation state save/load/compare
│   ├── ValidationProfileRunner.java       # Jurisdiction-specific profiles
│   └── DataCatalogRunner.java             # Database browsing (components, standards, materials)
├── model/
│   ├── ApiEnvelope.java                   # Standard response wrapper (status + data + warnings)
│   ├── FlashRequest.java                  # Typed flash input (builder pattern)
│   ├── FlashResult.java                   # Typed flash output
│   ├── ProcessResult.java                 # Typed process output
│   ├── ValueWithUnit.java                 # Numeric value with unit string
│   ├── DiagnosticIssue.java               # Validation issue (severity + code + fix hint)
│   └── ResultProvenance.java              # Trust metadata (EOS, assumptions, limitations)
└── catalog/
    ├── ExampleCatalog.java                # Examples for base categories and all MCP tools
    └── SchemaCatalog.java                 # JSON Schema definitions for all 74 MCP tools
```

The MCP server packages its runner layer and Quarkus transport together and
depends directly on `neqsim-process`. The core `com.equinor.neqsim:neqsim`
distribution remains independent of the MCP server, which is included in the
reactor only with the `server` profile. This design means:

- **Stability** — Runners are tested with JUnit 5 tests in the neqsim project
- **Portability** — Runners can be used with any other MCP framework, REST API, or CLI
- **Separation** — The server can be extracted to a standalone repo by copying this directory
- **Extensibility** — New domains are added as a Runner + a @Tool method, nothing else

---

## Testing

### Unit Tests (Runner Layer)

The runner layer has focused JUnit coverage across runners,
schemas, examples, capability descriptors, standard response contracts, capability-graph metadata,
setup templates, and validation behavior:

```bash
# From the repository root, install the matching core dependency first
./mvnw -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true

# Run all MCP runner tests; fail if no selected tests execute
./mvnw -f neqsim-mcp-server/pom.xml test -Dtest="neqsim.mcp.**" -Dsurefire.failIfNoSpecifiedTests=true
```

### Integration Tests (MCP Server)

Run protocol scripts from the `neqsim-mcp-server` directory so they can locate the
packaged JAR under `target/`. The `tests/protocol/` directory contains the comprehensive
harness and focused contract suites, `tests/documentation/` contains the dependency-free
Phase 0 accounting check, and `tests/support/` contains shared assertion helpers.
Keep Python tests under this hierarchy; the accounting check rejects root-level
`test_*.py` files.

The `tests/protocol/test_mcp_server.py` script launches the server, communicates over STDIO,
and validates all 74 tools across all three tiers:

| Category           | Checks | Description                                                                                                                        |
| ------------------ | ------ | ---------------------------------------------------------------------------------------------------------------------------------- |
| Protocol           | 9      | Tool/resource/template registration (74 tools, 7 resources, 7 templates)                                                           |
| Component search   | 9      | Exact, partial, empty, no-match                                                                                                    |
| Examples & schemas | 10     | Catalog retrieval                                                                                                                  |
| Flash calculations | 30     | SRK, PR, CPA; single/two-phase; density, Z, viscosity                                                                              |
| Dew/bubble point   | 6      | All 4 saturation flash types                                                                                                       |
| Process simulation | 13     | Separator, compressor, cooler, heater, valve, multi-unit trains                                                                    |
| Validation         | 22     | Valid input, unknown components, bad models, missing specs                                                                         |
| Error handling     | 2      | Graceful failure on bad input                                                                                                      |
| Tier 2 tools       | 16     | PVT, pipeline, flow assurance, materials review, standards, reservoir, economics, dynamic, sizing, comparison, operational studies |
| Tier 3 tools       | 17     | Sessions, task solver, workflow, reports, plugins, streaming, visualization, state, security                                       |
| Governance tools   | 6      | Industrial profile, benchmark trust, tool access                                                                                   |
| Catalog round-trip | 10     | All examples run end-to-end through the server                                                                                     |

### NIST Benchmark Validation

`BenchmarkValidationTest.java` validates claimed accuracy bounds against reference data:

| Test                               | Reference         | Tolerance       |
| ---------------------------------- | ----------------- | --------------- |
| Methane density at 25°C, 100 bara | NIST 66.16 kg/m³ | ±2%            |
| Methane-ethane VLE at 50 bara      | Two-phase check   | Phase count     |
| Natural gas dew point              | Physical range    | \[-80, 20\] °C |
| Separator mass balance             | Closure           | < 0.1%          |
| ISO 6976 methane GCV               | 37.706 MJ/Sm³    | ±0.5%          |
| Trust report completeness          | 16 tools          | All present     |
| Trust page structure               | Required fields   | Non-null        |

```bash
cd neqsim-mcp-server
python tests/protocol/test_mcp_server.py
```

---

## Troubleshooting

### Build Fails — "Could not find artifact com.equinor.neqsim:neqsim-mcp"

The matching NeqSim library modules must be installed first:

```bash
cd ..  # go to parent neqsim directory
./mvnw install -DskipTests -Dmaven.javadoc.skip=true
```

### Build Fails — "No matching toolchain found for JDK 21+"

This project requires JDK 21+. Check with `java -version`.
The parent NeqSim core targets Java 17 and builds with JDK 21 or newer. Ensure
`JAVA_HOME` points to JDK 21+ when building this project.

### Server Hangs or Returns Garbled Output

The STDIO transport uses stdin/stdout for JSON-RPC. All application logs go to
stderr. Check that:

- No library is writing directly to `System.out`
- Logging is set to WARN or higher (default in `application.properties`)
- You're sending one JSON-RPC message per line

### "Unknown component" Errors

Use `searchComponents` to find the exact component name NeqSim expects:

- `n-heptane` (not `nC7`)
- `i-butane` (not `isobutane`)
- `CO2` (not `carbon dioxide`)
- `H2S` (not `hydrogen sulfide`)
