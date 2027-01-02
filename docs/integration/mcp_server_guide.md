---
title: "NeqSim MCP Server: LLM-Powered Thermodynamics"
description: "Complete guide to the NeqSim MCP Server — a Quarkus-based Model Context Protocol server that gives any LLM (VS Code Copilot, Claude Desktop, Cursor) the ability to run rigorous thermodynamic flash calculations, process simulations, and agent-discoverable engineering workflows through NeqSim. Covers installation, configuration, tools, resources, examples, testing, and troubleshooting."
---

The NeqSim MCP Server is a [Model Context Protocol](https://modelcontextprotocol.io/) server
that gives any LLM the ability to run rigorous thermodynamic calculations and process
simulations through NeqSim. It ships as a single uber-jar and communicates
via STDIO transport for local clients or Streamable HTTP for web-based clients.

## What Can an LLM Do With This?

| Capability | Example Prompt |
|---|---|
| **Flash calculations** | "What is the dew point temperature of 85% methane, 10% ethane, 5% propane at 50 bara?" |
| **Phase equilibrium** | "How many phases exist for this rich gas at 0 °C and 100 bara?" |
| **Physical properties** | "Get the density, viscosity, and thermal conductivity of natural gas at 25 °C, 80 bara" |
| **Process simulation** | "Simulate gas going through a separator then a compressor to 120 bara" |
| **Water hammer screening** | "Screen a water line for a 0.15 s ESD valve closure using STID route geometry and tagreader flow data" |
| **Input validation** | "Check if my process JSON is valid before running it" |
| **Component lookup** | "What components does NeqSim have that contain 'butane'?" |

The LLM discovers the tools automatically via MCP, reads the capability manifest, embedded
examples, schemas, and setup templates to learn the JSON format, and then calls the tools
to compute answers with rigorous thermodynamic models.

---

## Architecture

```
neqsim-mcp-server/                         # Separate Maven project (Java 21+)
├── pom.xml                                 # Quarkus 3.33.1 + MCP Server 1.12.0
├── tests/protocol/test_mcp_server.py                      # Comprehensive integration test suite
└── neqsim-process/src/main/java/neqsim/mcp/server/
  ├── NeqSimTools.java                    # 71 @Tool MCP tools
    ├── NeqSimResources.java                # 7 @Resource + 6 @ResourceTemplate
    └── NeqSimPrompts.java                  # 9 @Prompt guided workflows

The Java 21 MCP server module contains the runner layer and Quarkus transport:
├── runners/   → FlashRunner, ProcessRunner, WaterHammerRunner, Validator, ComponentQuery, CapabilitiesRunner
├── model/     → ApiEnvelope, FlashRequest, FlashResult, ValueWithUnit, DiagnosticIssue
└── catalog/   → ExampleCatalog and SchemaCatalog for examples and JSON schemas
```

The MCP server packages its runner layer and Quarkus transport together, with
the runner and server packages kept distinct in source. It depends directly on
`neqsim-process`.
The core `com.equinor.neqsim:neqsim` distribution remains independent of the MCP
server. The Quarkus server is included in the reactor only with the `server` profile.
This means:

- **Stability** — Runners, schemas, examples, capability descriptors, and response contracts are covered by focused JUnit tests in the neqsim project
- **Portability** — Runners can be reused with any MCP framework, REST API, or CLI
- **Separation** — The server can be extracted to a standalone repository

### Build and release version contract

The MCP server is a separate Maven project and executable artifact. Its
`neqsim-process` dependency must match the root `pom.xml` revision. The MCP server POM's `revision` is a development
fallback and must stay aligned with that revision. CI builds the reactor first
and passes its resolved version to the MCP server package. The packaged-artifact
contract test checks the fallback, the embedded process module's Maven metadata,
its classes against the reactor JAR, and the presence of MCP runner classes.
The MCP server's own artifact version remains independent.

---

## Prerequisites

| Requirement | Version | Notes |
|---|---|---|
| JDK | 21+ | Quarkus requires Java 21. The core library targets Java 17. |
| Maven | 3.9+ | Or use the Maven wrapper (`mvnw`/`mvnw.cmd`) from the parent project |
| NeqSim library | Matching reactor version | Install the core and MCP modules to the local Maven repository first. |

---

## Installation

### Step 1: Install NeqSim library modules

From the **parent neqsim directory**:

```bash
# Linux / macOS
./mvnw install -DskipTests -Dmaven.javadoc.skip=true

# Windows
.\mvnw.cmd install -DskipTests "-Dmaven.javadoc.skip=true"
```

This installs the core, MCP and compatibility artifacts to your local Maven repository.

### Step 2: Build the MCP Server

```bash
cd neqsim-mcp-server

# Linux / macOS
../mvnw package -DskipTests -Dmaven.javadoc.skip=true

# Windows
..\mvnw.cmd package -DskipTests "-Dmaven.javadoc.skip=true"
```

Output: `target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar` (uber-jar)

### Step 3: Verify

**Quick STDIO test** — send an MCP initialize request:

```bash
echo '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1.0.0"}}}' \
  | java -jar target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar 2>/dev/null
```

Expected: a JSON-RPC response with `serverInfo.name: "neqsim"` and tool capabilities.

---

## Connecting to LLM Clients

### VS Code Copilot

Add to `.vscode/mcp.json` in your workspace:

```json
{
  "servers": {
    "neqsim": {
      "type": "stdio",
      "command": "java",
      "args": [
        "-jar",
        "${workspaceFolder}/neqsim-mcp-server/target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar"
      ]
    }
  }
}
```

Restart VS Code. Copilot will discover the NeqSim tools automatically.

### Streamable HTTP Clients

For web-based MCP clients, start the server normally and connect to
`http://localhost:8080/mcp`. The Quarkiverse HTTP transport also exposes the
legacy HTTP/SSE endpoint at `http://localhost:8080/mcp/sse` for older clients.

### Claude Desktop

Edit the config file:
- **Windows:** `%APPDATA%\Claude\claude_desktop_config.json`
- **macOS:** `$HOME/Library/Application Support/Claude/claude_desktop_config.json`

```json
{
  "mcpServers": {
    "neqsim": {
      "command": "java",
      "args": [
        "-jar",
        "/absolute/path/to/neqsim-mcp-server/target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar"
      ]
    }
  }
}
```

Restart Claude Desktop to activate.

### Cursor / Other MCP Clients

Any client supporting MCP STDIO transport can connect:

```bash
java -jar /path/to/neqsim-mcp-server-4.0.0-alpha.2-runner.jar
```

### MCP Inspector (Development)

For interactive testing with Node.js:

```bash
npx @modelcontextprotocol/inspector java -jar target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar
```

---

## MCP Tools Reference

The server exposes 71 tools via the Model Context Protocol. The tools are organized by
governance tier in the server README; this guide highlights the common entry points and
discovery surface most agents use first. Use `getCapabilities`, `getExample`, and
`getSchema` to discover the full tool set.

**Structured arguments.** Send a JSON object for a composition or process definition.
Send arrays of objects for `runBatch.cases` and `runProcessLoop.trials`, and an array of
address strings for `runProcessLoop.readbacks`. Each argument also accepts its original
JSON-encoded string. Existing model handles and supported file paths still use strings.
The `tools/list` input schema gives the accepted forms for each parameter.

**Client hints.** The `initialize` response describes the discovery, validation and
calculation workflow. Each tool publishes a title and behavior hints. For example,
`runFlash` is read-only, `manageModel` can replace a saved model, and
`streamSimulation` can cancel a running job. `runPlugin` delegates to installed code.
`runProcess` and `validateInput` can read a process definition from a file.
Clients choose how to use these hints. Deployment profiles and server-side access
checks still apply to each call.

### 1. `runFlash` — Thermodynamic Flash Calculation

Computes phase equilibrium for a fluid mixture. Returns per-phase densities, viscosities,
thermal conductivities, heat capacities, compressibility factors, and compositions.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `components` | JSON object (or the same object encoded as a string) | Yes | Component-to-mole-fraction map |
| `temperature` | number | Yes | Temperature value |
| `temperatureUnit` | string | Yes | `C`, `K`, or `F` |
| `pressure` | number | Yes | Pressure value |
| `pressureUnit` | string | Yes | `bara`, `barg`, `Pa`, `kPa`, `MPa`, `psi`, or `atm` |
| `eos` | string | Yes | Equation of state model |
| `flashType` | string | Yes | Flash type algorithm |

**Supported EOS models:** `SRK`, `PR`, `CPA`, `GERG2008`, `PCSAFT`, `UMRPRU`, `ECPA`

For `runFlowAssurance` with `analysis: "hydrateRiskMap"`, use `model: "ECPA"` to account for dissolved
salt on the same molar basis as the wet feed. Supply both counterions (for NaCl, equal moles of
`Na+` and `Cl-`), not molecular salt names; rule 10 is selected by default. Other flow-assurance
analyses do not accept ECPA through this adapter. Non-electrolyte model requests with dissolved
salt species carry an applicability warning rather than a passed quality gate. No automatic salt
dissociation, reactive speciation or validation outside the model's qualified domain is implied.

`PCSAFT` has no association term, so `runFlash` and `getPropertyTable` give a warning
for water, alcohols, glycols and amines. A component without PC-SAFT parameters gives
an error in `runFlash`. In `getPropertyTable` its points are left out, and the warning
names the component.

Use `eos: "ECPA"` (`model: "ECPA"` in the runner JSON) for nonreactive `TP` and
`hydrateTP` flashes with water. This selects `SystemElectrolyteCPAstatoil`, rule 10
and multiphase checking. Supply explicit, charge-balanced ions on the same molar
basis as water and gas. For example, these tool arguments add about 1 mol NaCl
per kilogram of feed water.

```json
{
  "components": {"methane": 0.9, "water": 0.1, "Na+": 0.0018015, "Cl-": 0.0018015},
  "temperature": 20, "temperatureUnit": "C", "pressure": 100, "pressureUnit": "bara",
  "eos": "ECPA", "flashType": "TP"
}
```

Read the following literal keys in `data.fluid.properties.aqueous`. Each entry
has a `value` and a `unit`. For multiple aqueous phases use `aqueous[i]` with the
zero-based phase index in `data.flash.phases`.

| Property | Meaning |
|---|---|
| `waterActivity` | Water mole fraction times `activityCoefficient.water`, relative to pure water |
| `activityCoefficient.Na+`, `activityCoefficient.Cl-` | Single-ion mole-fraction coefficients at infinite-dilution reference in water, convention dependent |
| `meanMolalActivityCoefficient.Na+.Cl-` | Mean molal coefficient for the ion pair |
| `molality.Na+`, `molality.Cl-` | Moles per kg of water remaining in the aqueous phase |

For the hydrate boundary, change `flashType` to `hydrateTP` and read
`data.fluid.conditions.temperature_K`. The calculation requires a hydrate guest.
The result describes the model boundary. It does not establish salt precipitation,
reactive speciation, or experimental accuracy for a particular brine.

**Supported flash types:** `TP`, `PH`, `PS`, `TV`, `dewPointT`, `dewPointP`, `bubblePointT`, `bubblePointP`, `hydrateTP`

**Example MCP tool call:**

```json
{
  "method": "tools/call",
  "params": {
    "name": "runFlash",
    "arguments": {
      "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
      "temperature": 25.0,
      "temperatureUnit": "C",
      "pressure": 50.0,
      "pressureUnit": "bara",
      "eos": "SRK",
      "flashType": "TP"
    }
  }
}
```

**Example response (abbreviated):**

```json
{
  "apiVersion": "1.0",
  "status": "success",
  "tool": "runFlash",
  "data": { "flash": { "model": "SRK", "flashType": "TP" } },
  "flash": {
    "model": "SRK",
    "flashType": "TP",
    "numberOfPhases": 1,
    "multiPhaseCheck": true,
    "phases": ["gas"],
    "denseFluid": [false]
  },
  "fluid": {
    "conditions": {
      "overall": { "temperature": 298.15, "pressure": 50.0 }
    },
    "properties": {
      "gas": {
        "density": { "value": 38.9, "unit": "kg/m3" },
        "compressibilityFactor": { "value": 0.907, "unit": "" },
        "viscosity": { "value": 1.17e-5, "unit": "Pa·s" },
        "thermalConductivity": { "value": 0.038, "unit": "W/(m·K)" },
        "Cp": { "value": 2350, "unit": "J/(kg·K)" }
      }
    },
    "composition": {
      "gas": {
        "methane": { "value": 0.85 },
        "ethane": { "value": 0.10 },
        "propane": { "value": 0.05 }
      }
    }
  },
  "provenance": { "calculationType": "flash", "model": "SRK" },
  "validation": { "valid": true, "phase": "runner" },
  "qualityGate": { "verdict": "passed", "engineeringReviewRequired": true },
  "warnings": []
}
```

The standard fields are common across MCP runners. Legacy top-level fields such as `flash`
and `fluid` remain for backward compatibility; `data` is the canonical payload for new clients.

**Dew/bubble point results:** The converged temperature appears in
`fluid.conditions.overall.temperature` (Kelvin). Subtract 273.15 for Celsius.

### 2. `runProcess` — Process Simulation

Builds and runs a process flowsheet from a JSON definition using `ProcessSystem.fromJsonAndRun()`.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `processJson` | JSON string | Yes | Complete process definition with fluid and equipment array |

**Process JSON structure:**

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
    "mixingRule": "classic",
    "components": { "methane": 0.85, "ethane": 0.10, "propane": 0.05 }
  },
  "process": [
    { "type": "Stream", "name": "feed",
      "properties": { "flowRate": [50000.0, "kg/hr"] } },
    { "type": "Separator", "name": "HP Sep", "inlet": "feed" },
    { "type": "Compressor", "name": "Comp", "inlet": "HP Sep.gasOut",
      "properties": { "outletPressure": [80.0, "bara"] } }
  ]
}
```

**Supported equipment:** Stream, Separator, ThreePhaseSeparator, Compressor, Expander,
Heater, Cooler, HeatExchanger, Mixer, Splitter, Valve, Pump, DistillationColumn,
AdiabaticPipe, PipeBeggsAndBrills, Recycle, Adjuster, and more.

**Outlet port selectors:** `<name>.gasOut`, `<name>.liquidOut`, `<name>.oilOut`, `<name>.waterOut`
(the last two on three-phase separators only). `validateInput` and `runProcess` refuse a port that
the unit does not have (`UNKNOWN_OUTLET_PORT`) and two feeds to a unit with one inlet
(`TOO_MANY_INLETS`). A feed that nothing uses gives the warning `UNUSED_FEED`.

**Multiple fluids:** Use `"fluids"` (plural) with `"fluidRef"` on each stream.

### 3. `validateInput` — Pre-flight Validation

Validates a flash or process JSON before running. Auto-detects input type.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `inputJson` | JSON string | Yes | Flash or process JSON, or `{"tool": "runRelief", "input": {...}}` for any tool |

**Checks performed:** component names, temperature/pressure ranges, EOS model, flash type,
required specs (enthalpy for PH, etc.), composition sum, equipment types, duplicate names.

**Misspelled fields:** a tool uses its default for a field that it can not find. The warning
`UNKNOWN_FIELD` names an unknown field on the covered request routes, with an unambiguous suggestion when available:

```json
{
  "severity": "warning",
  "code": "UNKNOWN_FIELD",
  "message": "Input 'overpressure' is not used by run_relief. Did you mean 'overpressureFraction'?"
}
```

This works for `runFlash`, `getPropertyTable`, `getPhaseEnvelope`, `runPipeline`, `runRelief`,
`designUtilities`, `runFieldEconomics`, `runBioprocess`, `runSIL`, `runLOPA`, `runFlareNetwork`,
`runWaterHammer`, `runChemistry`, `runFlowAssurance`, `runPVT`, `calculateStandard`, `sizeEquipment`, `runReservoir`,
`runRiskMatrix` and `runDynamic`.
A water-hammer request through `runPipeline` is checked against the `runWaterHammer` schema. For uncovered requests, the `SCHEMA_OK` message states that field names outside the schema were not
checked; if the schema itself fails, `FIELD_CHECK_SKIPPED` makes the same limitation explicit.
An unknown-field warning alone does not make `valid` false, but an actual schema violation, including a field
forbidden by `additionalProperties: false`, is an error. Ambiguous field hints are omitted, especially for units
such as absolute versus gauge pressure.
`runPipeline`, `runRelief`, `designUtilities`, `runFieldEconomics`, `runBioprocess`, `runSIL`,
`runLOPA`, `runFlareNetwork`, `runWaterHammer`, `runChemistry`, `runFlowAssurance`, `runPVT`, `calculateStandard`,
`sizeEquipment`, `runReservoir` and `runRiskMatrix` also give the warning in the result and lower a
passed quality gate to `warning`. `runDynamic` does this for every block of the request, such as `events`, `tuning` and
`dynamicPreparation`, and for the process definition in `processJson`. `runProcess`, `runDynamic`, `compareProcesses`
and `manageSession` do the same for the fields directly inside `fluid`; a session repeats it in every later reply with
results. The gate of
`compareProcesses` is the worst gate of its cases. For `runChemistry` the check does not tell that a known field
belongs to another `analysis`; the schema descriptions name the analyses that read each field. `runFlowAssurance` does
tell it: `wallThickness_m` in an erosion analysis gives "is not used by run_flow_assurance in the analysis erosion. Did you
mean 'wallThickness_mm'?". `model`, `mixingRule`, `components`, `temperature_C` and `pressure_bara` are accepted for every
flow assurance analysis, also where they have no effect. An unknown model or an unknown unit there is an error.
For `asphalteneStability`, `CO2Corrosion`, `erosion` and `pipelineCooldown`, the alternative
`temperature` and `pressure` values accept K, C, F, R and bara, barg, Pa, kPa, MPa, psi, psia, atm.
Both psi and psia denote absolute pressure; bare values default to K and bara.

In a process definition, `validateInput`, `runProcess`, `runDynamic` and process steps of `composeWorkflow` and
`solveTask` also check the names outside the fluids and the units, with the code `UNKNOWN_PROCESS_FIELD`:

- **Names at the top and in each area.** `interAreaLink` instead of `interAreaLinks` leaves the areas unconnected.
- **Names at the wrong level.** `autoSizing`, `antiSurgeSystems` and the report options count only at the top, beside
  `areas`. `fluid`, `process` and `connections` count only inside each area when there are areas. `maxIterations`, the
  tolerances, `runStep` and `interAreaLinks` have no effect without `areas`. The warning says where the field belongs.
- **Entries of blocks.** `antiSurgeSystems`, `autoSizing`, `interAreaLinks`, `connections`, `controlPhilosophy` and
  `highPressureTrip` are compared with the schema at every level, for example
  `antiSurgeSystems[0].stages[0].recycleDesing`.

The entries of `reliefCases`, `equipmentDesign` and `designCapacities` are not checked in this way. `compareProcesses`
uses only `fluid` and `process` of each case, and says nothing about other fields.

`calculateStandard` and `sizeEquipment` also tell when a known field has no effect for the selected standard or
equipment: `energyReferenceTemperature_C` with ISO 13443, or `orientation` for a compressor. An option of a standard
that is written beside `standardConfig` gives the hint `standardConfig.maxBSW_volPercent`. `runPVT` and
`calculateStandard` read `temperature` and `pressure` in the same units as above. An unknown unit, and an unknown
`model` in `calculateStandard`, is an error. `runPVT` has no `temperatureUnit`: a number in `temperature` is always in
K, and the extra unit gives a warning. Prefer `temperature_C` and `pressure_bara`.

`runReservoir` tells when a known field belongs to another `action`, such as `simulationYears` with `subsea`. The
material balance takes the models SRK, PR and CPA, and lift tables take SRK and PR. Another `model` or `wellType` is an
error. Give the simulated time as `simulationYears` or as the number of steps in `timeSteps`, not both.

`composeWorkflow` and `solveTask` check the input of each step in the same way, and name the step in the warning. They
also warn about an unknown name at the top of the request, beside `input` in a step (`inlet_from` instead of `inletFrom`),
and in the shared `fluid`. Every step of a task gets all `parameters`, so a parameter gives a warning only when no step of
the plan reads it. The runners read `temperatureUnit` and `pressureUnit` only as arguments of `runFlash` and similar tools.
In a step, write `"temperature": {"value": 25, "unit": "C"}`; a separate unit gives a warning.

Unsupported units and nonfinite alternative condition values return an analysis error.
`MISSING_CONDITION` tells when a flash uses a default temperature or pressure, and
`UNKNOWN_TOOL` is an error for a tool name that does not exist.

**Response format:**

```json
{
  "valid": false,
  "issues": [
    {
      "severity": "error",
      "code": "UNKNOWN_COMPONENT",
      "message": "'metane' is not a known component",
      "fix": "Did you mean 'methane'?"
    }
  ]
}
```

### 4. `searchComponents` — Component Database Search

Searches the NeqSim component database by substring match (case-insensitive).
An exact alias supported by the thermodynamic engine also returns its canonical
database name, for example `n-decane` returns `nC10`. Existing substring matches
are retained, and each database name appears once.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `query` | string | Yes | Component name or partial name. Empty string returns all. |

**Example:** `query: "meth"` returns `["methane", "methanol", "dimethylether", ...]`

### 5. `getExample` — Example Templates

Returns input that runs. With category `tool` and a tool name, the reply is
`{"tool": ..., "arguments": {...}}`. Send `arguments` unchanged in `tools/call`, then change the
values. A `note` tells which call must come first or next.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `category` | string | Yes | `tool`, or a category in the table below |
| `name` | string | Yes | Tool name (`runPVT` or `run_pvt`), or example name (see table below) |

**Available examples:**

| Category | Name | Description |
|----------|------|-------------|
| `flash` | `tp-simple-gas` | TP flash of a simple natural gas |
| `flash` | `tp-two-phase` | TP flash producing gas + liquid phases |
| `flash` | `dew-point-t` | Dew point temperature calculation |
| `flash` | `bubble-point-p` | Bubble point pressure calculation |
| `flash` | `cpa-with-water` | CPA EOS flash with water |
| `process` | `simple-separation` | Stream → Separator |
| `process` | `compression-with-cooling` | Stream → Compressor → Cooler |
| `validation` | `error-flash` | Deliberately invalid input |
| `safety` | `hazop-study` | Simulation-backed HAZOP study template |
| `safety` | `barrier-register` | Evidence-linked barrier register template |
| `tool` | `<tool name>` | One runnable call for each MCP tool |

The table shows a selection. See `neqsim://example-catalog` for all examples. An example in `flash`,
`batch`, `property-table` or `phase-envelope` has the arguments of its tool. Other examples are the
value of the one JSON argument of their tool, such as `processJson`.

### 6. `getSchema` — JSON Schemas

Returns JSON Schema (Draft 2020-12) definitions for tool inputs and outputs.

**Parameters:**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `toolName` | string | Yes | Tool name, for example `runFlash` or `run_flash` |
| `schemaType` | string | Yes | `input` or `output` |

Use `getCapabilities` or `neqsim://schema-catalog` to discover the full schema-backed tool list.
All 56 advertised MCP tools have input and output schema URIs. High-use calculation and workflow
tools have detailed schemas; long-tail server, lifecycle, governance, and orchestration tools have
generic contract schemas with standard envelope fields.

### 7. `getCapabilities` — Capability Manifest

Returns the machine-readable MCP capability map, including schema-backed tool descriptors,
setup-template references, supported models and units, process JSON contract fields,
validation coverage, response-contract coverage, examples, and benchmark-trust metadata.
It also exposes graph metadata, an equipment/property ontology, unit-system guidance, model
lifecycle metadata, optimization and uncertainty workflow descriptors, and safety-gate policy.

Agents should call this before building unfamiliar workflows.

---

### 8. `manageModel` — Reusable Process Models

Registers a process definition once and returns a stable `modelId`. Every tool
that takes a process definition also accepts that handle, so a conversation can
stay anchored to one model instead of re-sending the flowsheet with each
question.

```json
{
  "action": "register",
  "name": "HP separation train",
  "processJson": { "fluid": { }, "process": [ ] }
}
```

| Action | Purpose |
|--------|---------|
| `register` | Store a definition, return `modelId` and `revision` |
| `revise` | Update the definition; handle stays stable, revision increments |
| `patch` | Preview or commit supported operating changes against a base revision |
| `compare`, `clone` | Inspect recent changes or create an independent scenario |
| `export`, `import` | Transfer exact definition text in checksum-verified pages |
| `cancelImport` | Discard an incomplete upload |
| `saveProject` | Save a self-contained definition with modelId and baseRevision. Include projectId and current projectRevision to append. |
| `listProjects` | Find the latest saved revision for each visible project |
| `openProject` | Open projectId and projectRevision as an independent working handle |
| `get` | Inspect a definition within the response budget |
| `inspect` | List equipment and areas without running the model |
| `list` | Show models visible to the caller |
| `delete` | Remove a handle |

Accepting tools: `runProcess`, `validateInput`, `listSimulationUnits`,
`listUnitVariables`, `getSimulationVariable`, `setSimulationVariable`,
`saveSimulationState`, `diagnoseAutomation`, `getAutomationLearningReport`,
`getAdjustableParameters`, `runProcessLoop`.

For scalar and batch reads, `getSimulationVariable` also accepts an absolute path to a readable
UTF-8 `.json` process file on the server (up to 25 MB). A local client path is only
usable when the server has access to that file. Prefer a registered model for reuse.

`getSimulationVariable` accepts a single dot-notation address or a JSON array encoded
as a string in `address`. Each of the 1–64 objects has an `address` and an optional
`unit` overriding the call’s default. All rows use one solved model. Check `status`
and `data.failedCount` before consuming `data.readings`. Failed rows have a code
and no value. Successful rows retain their order even if another lookup fails.

For example, use `unit` = `C` and pass this text as the `address` argument
with the simple-separation example.

```json
[
  {"address": "HP Sep.gasOutStream.temperature"},
  {"address": "HP Sep.gasOutStream.pressure", "unit": "bara"},
  {"address": "HP Sep.gasOutStream.temperature", "unit": "K"}
]
```

Use the same registered `modelId` as `processJson` for `listSimulationUnits`,
`listUnitVariables` and `getSimulationVariable`. Sequential calls reuse the solved
flowsheet while it remains cached for the same caller and revision. A revision
invalidates the solve. Discover the addresses again if equipment or outlets change.
Inline definitions still run independently on each call.

Use the exact `address` and `defaultUnit` returned by `listUnitVariables`. For
example, a two-phase separator exposes `HP Sep.liquidOutStream.flowRate`.
A three-phase separator exposes `HP Sep.oilOutStream.flowRate` and
`HP Sep.waterOutStream.flowRate`. The oil row can be named `HP Sep.liquidOut`
in the compact report. A report label or JSON connection such as `HP Sep.oil`
is not a variable address.

Batch reads skip fuzzy correction and
keep repeated addresses. `requestedUnit` is the unit of the value. A unit of
another quantity, such as a power in bar, gives an error row without a value.
Invalid request shapes fail before
solving. Limit the array text to 32,768 characters, each address to 256 and
each unit to 32. Split larger requests and reuse a registered model ID.

To request a stream table without a ZIP, set `includeOperatingReport` to `true` inside
the `runProcess` definition. Read `operatingReport.streams` by stream name for a single
system. For a `ProcessModel`, select the area first, for example
`operatingReport["separation"].streams["feed"]`.
When trimming, the server prefers this requested table to the automatic `report`.
Both the top-level table and its copy under `data` count toward the byte limit.
Requested drawing and ZIP downloads retain priority over the table. Check
`truncation.omitted` since large tables can also exceed the response budget. For
selected values use `manageSession` with `create` followed by `getValues` on the
same session and close the session afterwards.

For a compact MCP table set `includeStreamSummary` to `true` **instead of**
`includeOperatingReport`. Use the same stream and area keys. Each material
port with fluid reports pressure (bara), temperature (K), mass flow (kg/h)
and molar flow (mol/s). For a flowing stream, `vaporMoleFraction` is the sum
of the gas phase mole fractions of the total stream. It is unavailable for an
empty outlet. Read `operatingReport.equipment` for compressor and pump
`power_kW` and heater or cooler `duty_kW`. Cooling duty is negative. The warnings of
the operating report are also in the top-level `warnings` of the reply.

Successful compact responses omit composition and phase arrays, the bulk
`report`, `processDefinition` and `pythonScript`. Add `includeDesignReport: true`
to retain the inline design report. Outside compact mode this report remains on
by default and `includeDesignReport: false` hides it. This selection happens at
the MCP transport boundary after validation and requested download generation.
A direct Java runner call still has the untrimmed fields. Leave both
`includeFullReport` and `includeEquipmentList` off for a table without a ZIP.
Check `truncation.omitted` even in compact mode.

Registration is content-addressed, so registering the same definition twice
returns the same handle while the content matches. Handles expire on server
restart. If the operator enables [project storage](https://github.com/equinor/neqsim/blob/master/neqsim-mcp-server/MCP_CONTRACT.md#saved-projects),
use a project ID and revision to reopen on the same server volume. For other
servers save the current revision with `export` and transfer external assets
separately. See the [transfer contract](https://github.com/equinor/neqsim/blob/master/neqsim-mcp-server/MCP_CONTRACT.md#paged-import)
for offset, checksum and quota rules. Inline JSON keeps working — a value is treated as a
handle only when it starts with `model_`.

---

## Hosted Deployment: Identity and Limits

For local desktop use (STDIO, security disabled) nothing below applies. When the
server is hosted for a team or a remote MCP client, three things change.

**Identity is resolved by the transport, never passed as a tool argument.**
Under the Quarkus `enterprise` profile the OIDC bearer token establishes the
caller; on STDIO a service credential can be supplied through
`NEQSIM_MCP_API_KEY`.

**Server state is scoped to that caller.** Sessions, streaming operations and
registered models are visible only to their owner, one-shot approvals are bound
to the principal they were granted for, and audit entries record subject and
tenant.

**Asynchronous work is bounded.** Operations run on a sized worker pool with a
wall-clock timeout and a per-caller concurrency cap, so a single user cannot
occupy the server and a non-converging run cannot hold a worker forever:

| Setting | Environment variable | Default |
|---------|----------------------|---------|
| `neqsim.mcp.workers` | `NEQSIM_MCP_WORKERS` | CPU count, clamped 2..16 |
| `neqsim.mcp.operationTimeoutSeconds` | `NEQSIM_MCP_OPERATION_TIMEOUT_SECONDS` | 900 |
| `neqsim.mcp.maxOperationsPerPrincipal` | `NEQSIM_MCP_MAX_OPERATIONS_PER_PRINCIPAL` | 5 |

Active limits are reported by `getCapabilities` under
`modelLifecycle.executionPolicy`. For the full configuration, including the
`Origin` allowlist required by the MCP Streamable HTTP specification, see the
[MCP server README](../../neqsim-mcp-server/README.md) and
[MCP_CONTRACT.md](../../neqsim-mcp-server/MCP_CONTRACT.md).

---

## MCP Resources

The server also exposes static resources and resource templates:

| Type | URI | Description |
|------|-----|-------------|
| Resource | `neqsim://example-catalog` | Full catalog of all examples with descriptions |
| Resource | `neqsim://schema-catalog` | Full catalog of all JSON schemas |
| Resource | `neqsim://setup-templates` | Full catalog of major workflow setup templates |
| Template | `neqsim://examples/{category}/{name}` | Specific example by category and name |
| Template | `neqsim://schemas/{tool}/{type}` | Specific schema by tool and type |
| Template | `neqsim://setup-templates/{id}` | Specific setup template by id |

---

## How the LLM Uses the Server

A typical interaction follows this flow:

```
1. DISCOVERY     → LLM calls tools/list and getCapabilities, then reads descriptors
2. LEARNING      → LLM fetches a setup template, example, and schema for the selected tool
3. VALIDATION    → LLM calls validateInput or uses schema constraints before execution
4. COMPUTATION   → LLM calls runFlash, runProcess, or another schema-backed tool
5. INTERPRETATION → LLM reads data, provenance, validation, qualityGate, and warnings
```

### Chat Example 1: Gas Density Lookup

> **User:** What is the density of natural gas (90% methane, 10% ethane) at 80 bara and 35 °C?

The LLM calls `runFlash` behind the scenes:

```json
{
  "components": "{\"methane\": 0.90, \"ethane\": 0.10}",
  "temperature": 35.0, "temperatureUnit": "C",
  "pressure": 80.0, "pressureUnit": "bara",
  "eos": "SRK", "flashType": "TP"
}
```

### Advanced: `runWaterHammer` — Water/Liquid Hammer Screening

Screens hydraulic surge from fast valve closure, pump trip, check-valve slam, or
other rapid liquid-flow changes. The tool accepts either a compact `pipe` object
or STID/E3D-style `stidRoute.segments`, plus optional tagreader-style `fieldData`
and an `eventSchedule`.

Key outputs include maximum/minimum pressure envelopes, Joukowsky surge estimate,
wave speed, acoustic round-trip time, Courant-limited timestep, and design-pressure
validation flags.

When a pump or lift boundary stops a study early, the response carries a failed
quality gate. Use `partialResults.coveredThrough_s` and `plannedDuration_s` to
interpret the sampled outlet pressure series, envelope and extrema. These values
cover the accepted part of the study, so they do not establish a full-study
pressure margin.

```json
{
  "method": "tools/call",
  "params": {
    "name": "runWaterHammer",
    "arguments": {
      "waterHammerJson": "{\"studyName\":\"ESD closure\",\"components\":{\"water\":1.0},\"temperature_C\":20.0,\"pressure_bara\":45.0,\"flowRate\":{\"value\":120000.0,\"unit\":\"kg/hr\"},\"designPressure_bara\":95.0,\"pipe\":{\"length_m\":1200.0,\"diameter_m\":0.2032,\"wallThickness_m\":0.0127,\"roughness_m\":0.000046,\"numberOfNodes\":80},\"eventSchedule\":[{\"type\":\"VALVE_CLOSURE\",\"startTime_s\":0.1,\"duration_s\":0.15,\"startOpening\":1.0,\"endOpening\":0.0}]}"
    }
  }
}
```

For the normal Beggs & Brill and two-fluid pipeline solvers, bare inlet temperature
and pressure are in K and bara. The value-with-unit object accepts temperature
K, C, F or R and pressure bara, barg, Pa, kPa, MPa, psi, psia or atm. Both psi and
psia represent absolute pressure. Invalid explicit units are input errors, not
defaults. A missing unit in a value object still defaults to K or bara.

For workflow-style agents, the same runner can be reached through `runPipeline`
when the payload sets `analysis` or `mode` to `waterHammer`,
`liquidHammer`, or `hydraulicTransient`.

A rate change over time (ramp-up, turndown) of a pipeline runs with `solver: "twoFluid"`
and a `transient` object with `duration_s` and `boundarySchedule`. The reply has time
series of outlet flow, inlet pressure and liquid inventory. Fields, checks and an example:
[API reference](../../neqsim-mcp-server/docs/API_REFERENCE.md#rate-change-over-time-with-twofluid).

Severe slugging of a flowline and riser runs with a `severeSlugging` object instead. The reply has a
screening, the cycle (period, pressure swing, liquid surge) and the mass balance. See the
[API reference](../../neqsim-mcp-server/docs/API_REFERENCE.md#severe-slugging-with-twofluid).

For a native coupled riser with a topside choke and pressure/level-controlled
receiver, use `runDynamic` with the ordered six-unit train, explicit geometry
and `severeSlugging` pipe properties. See the
[coupled riser JSON example and balance limitations](../../neqsim-mcp-server/docs/API_REFERENCE.md#coupled-severe-slugging-riser-choke-and-receiver-in-rundynamic).
The fixed-outlet `runPipeline` study remains separate.

The synthetic wellhead-choke/riser/inlet-separator replay is selected with
`analysis: "wellToTopsideSlugControl"`. The response contains both open-loop
and regulated metrics plus sampled time series. Use the committed input in
`docs/benchmarks/data/well_to_topside_slug_control_input.json`; do not route
this case through a second scheduler or topology implementation.

> **Assistant:** The gas density is **62.3 kg/m3** at 80 bara and 35 °C.
>
> | Property | Value | Unit |
> |---|---|---|
> | Density | 62.3 | kg/m3 |
> | Z-factor | 0.88 | — |
> | Viscosity | 1.3 × 10⁻⁵ | Pa·s |
> | Thermal conductivity | 0.042 | W/(m·K) |
> | Cp | 2580 | J/(kg·K) |
>
> The fluid is single-phase gas at these conditions (SRK equation of state).

---

### Chat Example 2: Dew Point Temperature

> **User:** What is the dew point of this gas at 50 bara?
> Composition: 85% methane, 10% ethane, 5% propane.

The LLM calls `runFlash` with `flashType: "dewPointT"`:

```json
{
  "components": "{\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}",
  "temperature": 25.0, "temperatureUnit": "C",
  "pressure": 50.0, "pressureUnit": "bara",
  "eos": "SRK", "flashType": "dewPointT"
}
```

The converged dew point temperature is in `fluid.conditions.overall.temperature` (Kelvin).

> **Assistant:** The **dew point temperature is 8.2 °C** at 50 bara (SRK EOS).
>
> Below this temperature, liquid will start condensing from the gas. This is
> important for pipeline design — if the gas cools below 8 °C at 50 bara,
> you will get two-phase flow.
>
> Want me to check the bubble point or calculate properties at a different pressure?

---

### Chat Example 3: Component Lookup

> **User:** Does NeqSim have data for butane? What's the exact name I should use?

The LLM calls `searchComponents` with `query: "butane"`:

> **Assistant:** NeqSim has these butane-related components:
>
> | Component | Description |
> |---|---|
> | `n-butane` | Normal butane (C4H10) |
> | `i-butane` | Isobutane (C4H10) |
>
> Use `n-butane` for normal butane and `i-butane` for isobutane in your
> compositions. The engine also accepts the exact aliases `nC4` and `isobutane`;
> MCP validation resolves these to the same database components.

---

### Chat Example 4: Process Simulation

> **User:** Simulate a gas separation process: feed gas at 50 bara and 25 °C
> goes into a separator, then compress the gas to 120 bara. Use 80% methane,
> 10% ethane, 5% propane, 5% n-butane. Flow rate is 50000 kg/hr.

The LLM first calls `getExample("process", "compression-with-cooling")` to learn the
format, then constructs and calls `runProcess`:

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
    "mixingRule": "classic",
    "components": {
      "methane": 0.80,
      "ethane": 0.10,
      "propane": 0.05,
      "n-butane": 0.05
    }
  },
  "process": [
    { "type": "Stream", "name": "feed",
      "properties": { "flowRate": [50000.0, "kg/hr"] } },
    { "type": "Separator", "name": "HP Sep", "inlet": "feed" },
    { "type": "Compressor", "name": "Gas Compressor",
      "inlet": "HP Sep.gasOut",
      "properties": { "outletPressure": [120.0, "bara"] } }
  ]
}
```

> **Assistant:** Here are the simulation results:
>
> **Separator (HP Sep) at 50 bara, 25 °C:**
>
> | Stream | Flow Rate (kg/hr) | Temperature (°C) | Pressure (bara) |
> |---|---|---|---|
> | Feed | 50,000 | 25.0 | 50.0 |
> | Gas out | 47,800 | 25.0 | 50.0 |
> | Liquid out | 2,200 | 25.0 | 50.0 |
>
> About 4.4% of the feed condenses as liquid (mostly heavier components).
>
> **Compressor (Gas Compressor):**
>
> | Property | Value | Unit |
> |---|---|---|
> | Outlet pressure | 120.0 | bara |
> | Outlet temperature | ~105 | °C |
> | Power consumption | ~1,850 | kW |
>
> The discharge temperature is quite high — you may want to add an aftercooler.
> Want me to add a cooler after the compressor?

---

### Chat Example 5: Input Validation

> **User:** Check this flash input for errors:
> ```json
> {"model": "SRK", "components": {"metane": 0.85, "ethane": 0.15},
>  "temperature": {"value": 25, "unit": "C"},
>  "pressure": {"value": 50, "unit": "bara"}, "flashType": "TP"}
> ```

The LLM calls `validateInput`:

> **Assistant:** I found one error in your input:
>
> | Severity | Issue | Fix |
> |---|---|---|
> | ❌ Error | `metane` is not a known component | Did you mean **methane**? |
>
> Fix the component name from `"metane"` to `"methane"` and it will work.

---

### Chat Example 6: Multi-Step Engineering Workflow

> **User:** I have a rich gas coming from a well at 150 bara and 80 °C. Composition:
> 70% methane, 12% ethane, 8% propane, 5% n-butane, 3% n-pentane, 2% CO2.
> I need to know: (1) how many phases at wellhead conditions, (2) the dew point
> at 80 bara (export pipeline pressure), and (3) what happens after cooling to 20 °C
> in a separator at 80 bara.

> **Assistant:** I'll answer all three questions using NeqSim. Let me run the calculations...
>
> **1. Phase check at wellhead (150 bara, 80 °C):**
>
> Single gas phase. The fluid is above its dew point at these conditions.
>
> **2. Dew point at 80 bara (export pipeline):**
>
> The **dew point temperature is 42.5 °C** at 80 bara. If the pipeline operates
> below 42.5 °C, liquid will condense. Since export pipelines on the seabed can
> reach 4-10 °C, you will definitely have two-phase flow.
>
> **3. Separation at 80 bara, 20 °C:**
>
> | Stream | Flow Rate | Methane (mol%) | C3+ (mol%) |
> |---|---|---|---|
> | Gas out | 87% of feed | 78.5% | 8.2% |
> | Liquid out | 13% of feed | 25.1% | 52.3% |
>
> About 13% of the feed condenses as NGL-rich liquid. The liquid contains
> most of the propane, butane, and pentane — this could be valuable as a
> separate NGL product.
>
> Would you like me to add a second-stage separator or check hydrate
> formation temperatures?

---

### Chat Example 7: CPA Equation of State for Water Systems

> **User:** I need to check how much water dissolves in natural gas at 100 bara and 40 °C.
> Gas is 95% methane, 5% CO2. Use CPA since there's water.

The LLM uses `eos: "CPA"` which is the correct choice for associating fluids:

> **Assistant:** Using the CPA (Cubic Plus Association) equation of state, which properly
> models water's hydrogen bonding behavior:
>
> **At 100 bara, 40 °C (95% CH4, 5% CO2, saturated with water):**
>
> | Property | Value | Unit |
> |---|---|---|
> | Water content in gas | ~850 | ppm (molar) |
> | Water content in gas | ~0.55 | g/Sm3 |
> | Number of phases | 2 | gas + aqueous |
>
> The gas is saturated with about 850 ppm water at these conditions. For a typical
> pipeline spec of 50 mg/Sm3, you would need a dehydration unit (TEG or molecular
> sieves) to remove most of this water.
>
> CPA is the right EOS choice here — SRK or PR would significantly underpredict
> the water content in the gas phase.

---

## Reusable SVG chart data

`generateVisualization` returns the existing SVG and MIME type plus `chartData` and
`chartProvenance` for line charts, phase envelopes, compressor maps, bar charts and
pie charts. The JSON is suitable for redrawing a figure without reading rounded pixel
coordinates from the SVG.

- XY data contains the title, axis labels (include units in supplied labels), series
  with exact numeric `x`/`y` arrays, labelled points and limits. A null coordinate
  marks a missing sample; the SVG does not join the line across the gap.
- Category data contains `labels`, signed numeric `values` for bars, and
  `valueLabel`. Pie data must be non-negative with a finite positive total; a sole
  positive category is drawn as a full circle.
- `chartProvenance.rendererNeqSimVersion` is the version generating the chart.
  `dataOrigin: phaseEnvelopeCalculation` reports the actual model; other chart data
  are `callerSupplied`. Rendering does not establish the calculation method or
  suitability of externally supplied values. Include source/date details in the
  optional line-chart `footer` when known.
- The existing phase-envelope `dataPoints` and `criticalPoints` fields remain.
  PNG export and additional ready-made engineering figure adapters are separate.

Example (supplied data, not a NeqSim fluid calculation):

```json
{"type":"lineChart","title":"Pipeline pressure","xLabel":"Distance (km)",
 "yLabel":"Pressure (bara)","xValues":[0,10,20,30],
 "series":[{"name":"Case A","y":[80,77,null,72]},
           {"name":"Case B","y":[80,78,76,74]}],
 "limits":[{"label":"Minimum operating pressure","axis":"y","value":70}]}
```

## Testing

### Integration Test Suite

The `tests/protocol/test_mcp_server.py` script launches the server as a subprocess, communicates
over STDIO, and validates protocol behavior, catalogs, core calculations,
advanced tools, governance, and error handling:

| Category | Checks | Description |
|---|---|---|
| Protocol | 9 | Tool/resource/template registration |
| Component search | 9 | Exact, partial, empty, no-match queries |
| Examples and schemas | 10 | Catalog retrieval and format validation |
| Flash calculations | 30 | SRK, PR, CPA; single/two-phase; density, Z, viscosity |
| Dew/bubble point | 6 | All 4 saturation flash types |
| Process simulation | 13 | Separator, compressor, cooler, heater, valve, multi-unit |
| Validation | 22 | Valid input, unknown components, bad models, missing specs |
| Error handling | 2 | Graceful failure on malformed input |
| Catalog round-trip | 10 | All examples run end-to-end through the server |

**Run:**

```bash
cd neqsim-mcp-server
python tests/protocol/test_mcp_server.py
```

### Unit Tests (MCP API Module)

The runner layer has focused JUnit coverage for runners, schemas,
examples, capability descriptors, standard response contracts, and validation behavior:

```bash
# From the repository root: install core, then run MCP tests with Java 21.
./mvnw -pl :neqsim-process -am install -DskipTests -Dmaven.javadoc.skip=true
./mvnw -f neqsim-mcp-server/pom.xml test -Dtest="neqsim.mcp.**" -Dsurefire.failIfNoSpecifiedTests=true
```

---

## Troubleshooting

### "Could not find artifact com.equinor.neqsim:neqsim:3.12.0"

Install NeqSim core first:

```bash
cd ..  # parent neqsim directory
./mvnw install -DskipTests -Dmaven.javadoc.skip=true
```

### "No matching toolchain found for JDK 21+"

The MCP server requires JDK 21+. Check with `java -version`. The parent NeqSim
core targets Java 17 and builds with JDK 21 or newer.

### Server Hangs or Returns Garbled Output

STDIO transport uses stdin/stdout for JSON-RPC. All logs go to stderr.
- Check no library writes to `System.out`
- Logging is set to WARN (default in `application.properties`)
- Send one JSON-RPC message per line

### "Unknown component" Errors

MCP validation accepts database names and the explicit aliases supported by
`ComponentNameResolver`, including `nC7` for `n-heptane`, `isobutane` for
`i-butane`, `carbon dioxide` for `CO2`, `hydrogen sulfide` for `H2S`, and
`n-decane` for `nC10`. Matching is case-insensitive. Use `searchComponents` to
discover canonical database names.

Unknown names and ambiguous stereoisomer names remain errors. A spelling
suggestion is advisory and is never substituted automatically. Do not replace a
rejected name with a suggested component unless it is the intended molecule.

### Diagnosing a failed pipe pressure calculation

For a single-area `runProcess` call, a nonpositive or nonfinite trial pressure in a forward
`PipeBeggsAndBrills` calculation keeps the status at `error` and the quality gate at `failed`.
When the failed pipe and its pressure trace are available, look for `PROCESS_EXECUTION_FAILED`
in `errors`. The entry names the unit and includes `partialResults` with the following fields.

| Field | Meaning |
|---|---|
| `failedIncrement`, `totalIncrements` | First rejected step and configured number of steps |
| `lastValidIncrement`, `lastValidPressureBara` | Final accepted point, with the inlet numbered zero |
| `firstReportedIncrement`, `pressureBara` | Starting point and up to 32 consecutive accepted pressures ending at the last valid point |

The rejected trial is excluded. Use these pressures only for diagnosis. They do not establish an
outlet pressure or downstream conditions. Check the inlet state, rate, diameter and elevation,
then rerun and check the effect of step size. The typed Java error carries the step and pressure
in its message. Inverse boundary searches do not expose trial profiles as partial results.

### `runProcess` reports a standby compressor or missing design basis

A zero flow rate is valid for a standby train. A completed zero-flow compressor bypass has zero
shaft power and volumetric flow. The response reports `compressionStateAvailable: false`: suction
density is evaluated on a separate reference amount at the inlet state, while discharge temperature
and density are absent because no compression state was calculated. Do not interpret the bypass
as a flowing compression calculation at the specified pressure ratio.

The utilization snapshot retains a numeric compatibility value and reports
`capacityAssessmentAvailable: false` for a compressor without an enabled finite constraint.
Such a compressor is excluded from the bottleneck ranking. The `EQUIPMENT_NOT_SIZED` warning
continues to identify missing sizing data; configure an actual chart or rated power to assess
capacity. This does not certify surge margin for an inactive machine.

### `runProcess` warns `COLUMN_PRODUCTS_ESTIMATED` or `UNIT_NOT_SOLVED`

A run can finish without an error and still not be solved. `status` is then `success`, `provenance.converged` is
`false`, and `unsolvedUnits` lists each unit with its name, type and reason (and its area in a multi-area model).
The field is left out when every active unit converged. Bypassed and locked units are not checked.

| Warning | `qualityGate.verdict` | Meaning | What to do |
|---------|-----------------------|---------|------------|
| `COLUMN_PRODUCTS_ESTIMATED` | `failed` | The column rejected its tray solution. Its products are a flash of the mixed feed, not a separation result | Do not use the products or duties. Check that the feed can boil at the reboiler temperature and column pressure, or try `"solverType": "AUTO"` in the column's `properties` |
| `UNIT_NOT_SOLVED` | `warning` | A column, recycle loop, adjuster or other unit stopped before its tolerance was met | Read the reason, adjust the specification or solver, and rerun before using the numbers |
| `EMPTY_FEED` | not changed | A feed stream has no flow although other units carry flow. Given together with an unsolved unit or an open mass balance | Check the `flowRate` of the named stream before the recycles and specifications |

With `includeStreamSummary` or `includeOperatingReport`, the entry for a column in `operatingReport.equipment` gives
`solved`, `solveStatus`, `solveStatusReason`, `reboilerDuty_kW` and `condenserDuty_kW`. `runParametricStudy` and
`compareProcesses` use the same check for `converged`. `setSimulationVariable` gives the same verdict as `runProcess`,
and `runOptimization`, `runProcessLoop` and `runParametricStudy` do not accept a point with estimated products. `runDynamic` does not
start from estimated column products.

### `runProcess` returns `UNIT_NOT_CREATED`, `INLET_NOT_WIRED` or `PROPERTY_NOT_APPLIED`

A process whose units could not all be created, wired and configured is reported as an error, with
`qualityGate.verdict` set to `failed`. It used to come back as `success` with a warning.

| Code | Cause | Fix |
|------|-------|-----|
| `UNIT_NOT_CREATED` | The equipment `type` is not known to the JSON builder | Use a type from `getSchema` for `run_process` |
| `INLET_NOT_WIRED` | The type takes no process inlet from the builder, for example a network class | See the next section for networks |
| `PROPERTY_NOT_APPLIED` | A property name has no matching setter, or the value form does not fit it | Check the name with `inspectApi`; give a plain number, or `[value, unit]` |

Pipe `length`, `diameter`, `elevation`, `inletElevation`, `outletElevation`, `pipeWallRoughness` and
`wallThickness` accept `[value, unit]` with `m`, `km`, `cm`, `mm`, `inch` or `ft` as well as a plain number in
metres. The fluid `temperature` and `pressure` accept `[60.0, "C"]` and `[81.0, "barg"]` as well as plain numbers
in K and bara. When the fluid itself cannot be created, the response reports `FLUID_ERROR` and not the unresolved
inlet that follows from it. A unit-bearing equipment property requires exactly two entries.
Empty arrays, extra entries and unsupported object or null values produce `PROPERTY_NOT_APPLIED`.
The same build diagnostics apply to typed Java results and named areas. An area build error identifies
the area. An inter-area link that cannot be applied fails the model build.
`TwoFluidPipe` can be used as a process unit.

### Wells, templates and flowlines with a pressure balance

`runProcess` runs a flowsheet forward with given rates. It does not find the rates that balance reservoir pressure
against the host back pressure. For that, call the network solver through `runCapability`:

```json
{
  "action": "invoke",
  "className": "neqsim.process.equipment.network.WellNetworkJsonSolver",
  "methodName": "solve",
  "arguments": ["{\"fluid\": {...}, \"nodes\": [...], \"elements\": [...]}"]
}
```

The definition format is described in
[Production Well Networks](../process/equipment/production_well_networks.md#json-entry-point). The generic
capability tool stops a calculation after 5 seconds and takes a definition of up to 16 384 characters. Use
`SIMPLIFIED` tubing and `DARCY_WEISBACH` pipes through this route, and run Beggs-Brill, Hagedorn-Brown or two-fluid
networks from Java or Python. Check `status`, `converged` and `warnings` in the result. A dedicated network tool
with DNV line design and SURF cost is not part of the server yet.

### LLM Doesn't See the Tools

1. Ensure the JAR is built: check `target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar` exists
2. Verify `.vscode/mcp.json` (or equivalent config) points to the correct jar path
3. Restart VS Code / Claude Desktop after configuration changes
4. Open a **new** chat session — existing sessions don't see newly added MCP servers

---

## Related Documentation

- [MCP Core Layer](mcp_neqsim_core_layer) — Framework-agnostic runners, models, and catalogs in neqsim core
- [MCP Agentic Workflow Improvements](mcp_agentic_workflow_improvements) — All-tool schema/example coverage, setup templates, capability graph, lifecycle metadata, benchmark trust, and safety gates
- [Web API / JSON Process Builder](web_api_json_process_builder) — JSON process definition format and session management
- [AI Agents Reference](ai_agents_reference) — Full catalog of NeqSim AI agents and skills
- [Model Context Protocol specification](https://spec.modelcontextprotocol.io/)
- [Quarkus MCP Server extension](https://docs.quarkiverse.io/quarkus-mcp-server/dev/)
