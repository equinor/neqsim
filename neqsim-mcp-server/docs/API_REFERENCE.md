# NeqSim MCP Server — API Reference

Detailed parameter documentation for MCP tools and resources.
For the governance model, tier structure, and stability promises, see
[MCP_CONTRACT.md](../MCP_CONTRACT.md).

The exact protocol-tested tool, resource, resource-template, prompt, deployment-profile,
capability, test-source, guide, and known-limit/trust baseline is recorded in
[MCP published-surface inventory](SURFACE_INVENTORY.md).

---

## `runFlash` — Thermodynamic Flash Calculation

Computes phase equilibrium for a fluid mixture. Returns per-phase densities,
viscosities, thermal conductivities, heat capacities, compressibility factors,
and compositions.

**Parameters:**

| Parameter | Type | Description |
|---|---|---|
| `components` | JSON string | Component-to-mole-fraction map, e.g. `{"methane": 0.85, "ethane": 0.15}` |
| `temperature` | number | Temperature value |
| `temperatureUnit` | string | `C`, `K`, or `F` |
| `pressure` | number | Pressure value |
| `pressureUnit` | string | `bara`, `barg`, `Pa`, `kPa`, `MPa`, `psi`, or `atm` |
| `eos` | string | Equation of state (see table below) |
| `flashType` | string | Flash algorithm (see table below) |

**Supported Equations of State:**

| EOS | Full Name | Best For |
|---|---|---|
| `SRK` | Soave-Redlich-Kwong | General hydrocarbon systems (default) |
| `PR` | Peng-Robinson | General purpose, slightly different liquid densities |
| `CPA` | CPA-SRK | Systems with water, methanol, MEG, or other associating fluids |
| `GERG2008` | GERG-2008 | High-accuracy natural gas (reference-quality) |
| `PCSAFT` | PC-SAFT | Polymers and non-polar mixtures. No association term for water, alcohols or glycols, so these give a warning |
| `UMRPRU` | UMR-PRU with Mathias-Copeman | Advanced mixing rules |

**Supported Flash Types:**

| Flash Type | Description |
|---|---|
| `TP` | Temperature-Pressure flash (most common) |
| `PH` | Pressure-Enthalpy flash (requires `enthalpy` in input) |
| `PS` | Pressure-Entropy flash (requires `entropy` in input) |
| `TV` | Temperature-Volume flash (requires `volume` in input) |
| `dewPointT` | Dew point temperature at given pressure. The warmer one when there are two; an error when there is none. With water in the fluid: the water dew point |
| `dewPointP` | Dew point pressure at given temperature |
| `bubblePointT` | Bubble point temperature at given pressure; an error when there is none |
| `bubblePointP` | Bubble point pressure at given temperature |
| `hydrateTP` | Hydrate equilibrium temperature at given pressure |

**Third phase:** for a mixture, the `TP`, `PH`, `PS` and `TV` flashes look for a third phase, such as water next to gas
and oil. `flash.multiPhaseCheck` in the reply tells whether this check was on. `getPropertyTable`, `runBatch` and the
streamed sweeps do the same. When two liquids have the same type, the second one has its phase index in the key, for
example `oil` and `oil[2]`. A liquid that still holds more than 10 mol% of both water and hydrocarbons gives a warning,
because the model could not split them. This happens with `PCSAFT` and `GERG2008`.

**Example call (via MCP JSON-RPC):**

```json
{
  "method": "tools/call",
  "params": {
    "name": "runFlash",
    "arguments": {
      "components": "{\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}",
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
  "status": "success",
  "flash": {
    "model": "SRK",
    "flashType": "TP",
    "numberOfPhases": 1,
    "multiPhaseCheck": true,
    "phases": ["gas"]
  },
  "fluid": {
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
  }
}
```

---

## `runProcess` — Process Simulation

Builds and runs a flowsheet from a JSON definition. Supports single-area
`ProcessSystem` JSON (`fluid` + `process`) and multi-area `ProcessModel` JSON
with top-level `areas`. The stable core supports streams, separators,
compressors, coolers, heaters, valves, mixers, splitters, heat exchangers,
distillation columns, and pipelines; the builder also accepts additional
factory-backed equipment types where their constructor and stream wiring fit the
generic JSON pattern.

**Parameters:**

| Parameter | Type | Description |
|---|---|---|
| `processJson` | JSON string | Complete process definition (see format below), **or** a `modelId` returned by [`manageModel`](#managemodel--reusable-process-models), **or** an absolute path to a `.json` file containing the definition |

**Process JSON format:**

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
    "mixingRule": "classic",
    "components": {
      "methane": 0.85,
      "ethane": 0.10,
      "propane": 0.05
    }
  },
  "process": [
    {
      "type": "Stream",
      "name": "feed",
      "properties": { "flowRate": [50000.0, "kg/hr"] }
    },
    {
      "type": "Separator",
      "name": "HP Sep",
      "inlet": "feed"
    },
    {
      "type": "Compressor",
      "name": "Comp",
      "inlet": "HP Sep.gasOut",
      "properties": { "outletPressure": [80.0, "bara"] }
    }
  ]
}
```

**Equipment types:** `Stream`, `Separator`, `Compressor`, `Cooler`, `Heater`,
`Valve`, `Mixer`, `Splitter`, `HeatExchanger`, `DistillationColumn`, `Pipe`

**Outlet port selectors** (for connecting equipment):

| Port | Description |
|---|---|
| `<name>.gasOut` | Gas outlet from separator |
| `<name>.liquidOut` | Liquid outlet from separator |
| `<name>.oilOut` | Oil outlet from three-phase separator |
| `<name>.waterOut` | Water outlet from three-phase separator |
| `<name>.permeate`, `<name>.retentate` | Outlets of a membrane separator |

A port that the unit does not have is refused with `UNKNOWN_OUTLET_PORT`. The message lists the ports
of the unit. Two feeds to a unit with one inlet are refused with `TOO_MANY_INLETS`; add a `Mixer`.

**Multiple fluids** — use `"fluids"` (plural) with named references:

```json
{
  "fluids": {
    "gas": { "model": "SRK", "temperature": 298.15, "pressure": 50.0, "components": {"methane": 0.9} },
    "oil": { "model": "PR", "temperature": 350.0, "pressure": 100.0, "components": {"nC10": 1.0} }
  },
  "process": [
    { "type": "Stream", "name": "gasFeed", "fluidRef": "gas", "properties": {"flowRate": [10000.0, "kg/hr"]} },
    { "type": "Stream", "name": "oilFeed", "fluidRef": "oil", "properties": {"flowRate": [50000.0, "kg/hr"]} }
  ]
}
```

**Multi-area process models** — use top-level `"areas"` with one standard
process JSON object per area:

```json
{
  "areas": {
    "separation": {
      "fluid": { "model": "SRK", "temperature": 298.15, "pressure": 50.0,
        "components": { "methane": 0.9, "ethane": 0.1 } },
      "process": [
        { "type": "Stream", "name": "feed", "properties": { "flowRate": [10000.0, "kg/hr"] } },
        { "type": "Separator", "name": "Sep", "inlet": "feed" }
      ]
    },
    "compression": {
      "fluid": { "model": "SRK", "temperature": 298.15, "pressure": 50.0,
        "components": { "methane": 0.9, "ethane": 0.1 } },
      "process": [
        { "type": "Stream", "name": "compFeed", "properties": { "flowRate": [10000.0, "kg/hr"] } },
        { "type": "Compressor", "name": "Comp", "inlet": "compFeed",
          "properties": { "outletPressure": [80.0, "bara"] } }
      ]
    }
  }
}
```

**Extended factory-backed equipment:** `Pump`, `Expander`, `Tank`,
`ComponentSplitter`, `Recycle`, `Adjuster`, `GasScrubber`,
`ThreePhaseSeparator`, `SimpleReservoir`, `Flare`, `FlareStack`, `FuelCell`,
`Electrolyzer`, `CO2Electrolyzer`, `WindTurbine`, `WindFarm`,
`BatteryStorage`, `SolarPanel`, `OffshoreEnergySystem`,
`AmmoniaSynthesisReactor`, and `SubseaPowerCable` are recognized by validation
and routed through `EquipmentFactory`. Equipment that needs non-generic
construction or custom multi-port semantics may still require a dedicated MCP
runner or builder extension.

The `getCapabilities` response also includes `implementationInventory`, a compact
machine-readable trace from all published tools to their implementation classes,
the canonical name-only `EquipmentFactory` surface, and the bounded
`generateReport` / `bridgeTaskWorkflow` reporting paths. Use this inventory for
discovery and audit; availability is not equivalent to benchmark validation or
engineering approval.

`phase0EvidenceInventory` adds source-counted Java and real-protocol test inventories, eight MCP
guide paths, acceptance fixtures and their bounded baseline contract, the campaign matrix, and a
runtime reconciliation of `getBenchmarkTrust`. Its `complete` flag remains false: all 74 tools
have coverage records, but only 20 have tool-specific trust pages; all 54 generic-fallback tools have
bounded `CONTRACT_TESTED` evidence and none remain `CONFIRMED_GAP`. Scientific validation remains
incomplete outside each tool's explicitly bounded evidence. Test presence is not test
execution, and generic `TESTED` maturity is not a benchmark, accuracy,
applicability, or no-limitations claim. The default 300 KiB transport response-size guard retains both
`implementationInventory` and `phase0EvidenceInventory` when larger capability-catalog sections
must be omitted.

If omission metadata would exceed the remaining byte budget, the guard drops
optional `summary` prose from omission records. The omitted field names, byte
counts, retrieval guidance and complete discovery inventories remain available
when this is sufficient. If necessary, the guard also drops optional per-field
`approximateBytes` estimates, reason and configuration prose, and shortens
retrieval guidance. It retains every omitted field name, exact original/returned
byte counts, the configured limit, and the complete protected inventories in both
response views. Clients must treat omission summaries and per-field sizes as
optional metadata.

---

## `runOperationalStudy` — P&ID and Plant-Data Operational Studies

Runs plant-agnostic operational studies using the `neqsim.process.operations`
helpers. The tool works on a local simulation copy only; it does not write to
plant historians, control systems, or field devices.

**Parameters:**

| Parameter | Type | Description |
|---|---|---|
| `operationalJson` | JSON string | Operational study input. Use `{"action":"getSchema"}` for the full input guide. |

**Actions:**

| Action | Purpose |
|---|---|
| `getSchema` | Return supported actions, binding fields, and action types |
| `validateTagMap` | Validate logical tag bindings against a `runProcess`-style model |
| `applyFieldData` | Apply logical or historian-keyed values through automation addresses and measurement field inputs |
| `runScenario` | Execute ordered operational actions such as valve opening changes, variable writes, steady-state runs, or transient steps |
| `runEvidencePackage` | Apply field data, compare BENCHMARK tags, run scenarios, and return base/scenario bottleneck reports |
| `evaluateControllerResponse` | Calculate controller-response metrics from time, process-value, and controller-output arrays |

**Scenario action types:** `SET_VARIABLE`, `SET_VALVE_OPENING`,
`APPLY_FIELD_INPUTS`, `RUN_STEADY_STATE`, and `RUN_TRANSIENT`.

**Example:**

```json
{
  "action": "runScenario",
  "processJson": { "fluid": {}, "process": [] },
  "actions": [
    { "type": "SET_VALVE_OPENING", "target": "Outlet Valve", "value": 15.0 },
    { "type": "SET_VARIABLE", "target": "Outlet Valve.outletPressure", "value": 45.0, "unit": "bara" },
    { "type": "RUN_STEADY_STATE" }
  ]
}
```

For P&ID-driven studies, keep public inputs limited to logical names and
automation addresses. Store private historian tag names in task-local or private
configuration files.

**Evidence package example:**

```json
{
  "action": "runEvidencePackage",
  "studyName": "operations screen",
  "processJson": { "fluid": {}, "process": [] },
  "tagBindings": [
    {
      "logicalTag": "outlet_valve_position",
      "automationAddress": "Outlet Valve.percentValveOpening",
      "unit": "%",
      "role": "INPUT"
    },
    {
      "logicalTag": "outlet_pressure",
      "automationAddress": "Outlet Valve.outletPressure",
      "unit": "bara",
      "role": "BENCHMARK"
    }
  ],
  "fieldData": {
    "outlet_valve_position": 70.0,
    "outlet_pressure": 49.0
  },
  "benchmarkToleranceFraction": 0.05,
  "scenarios": [
    {
      "scenarioName": "raise valve loading",
      "actions": [
        { "type": "SET_VALVE_OPENING", "target": "Outlet Valve", "value": 90.0 },
        { "type": "RUN_STEADY_STATE" }
      ]
    }
  ]
}
```

The response contains `evidencePackage.baseCapacity.bottleneck` and one
`evidencePackage.scenarioStudies[].capacity.bottleneck` per scenario. Bottleneck
fields include `equipmentName`, `constraintName`, `utilizationPercent`,
`marginPercent`, `exceeded`, `nearLimit`, and detailed constraint metadata. The
base bottleneck first uses `ProcessSystem.findBottleneck()` and then falls back
to the registered equipment capacity strategies when equipment-specific
constraints are not attached directly to the process units.

---

## `runHAZOP` — Simulation-backed HAZOP Study

Generates a first-pass IEC 61882 HAZOP worksheet from a NeqSim process
definition, optional STID/P&ID-extracted nodes, selected failure modes, and an
optional barrier register. The tool runs the baseline process, generates
equipment-failure scenarios, executes those scenarios against copied process
models, and returns HAZOP rows with simulation evidence.

**Parameters:**

| Parameter | Type | Description |
|---|---|---|
| `hazopJson` | JSON string | HAZOP study input with `processDefinition`, optional `nodes`, `failureModes`, `barrierRegister`, and `runSimulations` |

**Input highlights:**

- `processDefinition` uses the same JSON format as `runProcess`.
- `nodes[]` may include `nodeId`, `designIntent`, `equipment`, `safeguards`, and `evidenceRefs`.
- `failureModes[]` may include `COOLING_LOSS`, `VALVE_STUCK_CLOSED`, `COMPRESSOR_TRIP`, `PUMP_TRIP`, or `BLOCKED_OUTLET`.
- `barrierRegister` is passed to `runBarrierRegister` and returned as a handoff block.

**Output highlights:**

- `hazopRows` with node, guideword, parameter, cause, consequence, safeguards, recommendation, and evidence references.
- `scenarioResults` with per-scenario status, execution time, and captured KPI values.
- `qualityGates` showing human review, document evidence, and generated-row checks.
- `reportMarkdown` for engineering report generation.

Use `getExample` with category `safety` and name `hazop-study` for a complete
template. Use `getSchema` with tool name `run_hazop` for JSON Schema.

Inventory 1.51 classifies this surface as `CONTRACT_TESTED` for bounded
first-pass HAZOP preparation through the canonical `ProcessSystem`, existing
failure-mode/worksheet machinery, normal access enforcement, and packaged MCP
transport. The classification does not establish source/tag/model fidelity;
hazard, node, deviation, cause, consequence, safeguard, action, or scenario
completeness; numerical or risk accuracy; standards applicability or
conformance; safe operating limits; plant or control authority; certification;
workshop completion; or accountable HAZOP/process-safety approval. See
`docs/evidence/HAZOP_STUDY_CONTRACT.md`.

---

## `manageModel` — Reusable Process Models

Registers a process definition once and returns a stable `modelId`. Every tool
that accepts a process definition also accepts that handle, so a chat session
can anchor on one model instead of re-sending and re-parsing the flowsheet on
every question.

**Parameters:**

| Parameter | Type | Description |
|---|---|---|
| `modelJson` | JSON string | Object with `action` and action-specific fields |

**Actions:**

| Action | Required fields | Optional fields | Returns |
|---|---|---|---|
| `register` | `processJson` | `name`, `version`, `definitionSha256` for exact strings | `modelId`, `revision` |
| `revise` | `modelId`, `processJson` | `version` | same `modelId`, incremented `revision` |
| `patch` | `modelId`, `baseRevision`, `changes` | `preview` | before/after operating values |
| `compare`, `clone` | `modelId`, `fromRevision` | — | net changes or independent handle |
| `export` | `modelId`, `baseRevision` | `maxChars`, then `offset` and `definitionSha256` | exact text page and digest |
| `import` | `offset`, `totalChars`, `chunk`, `definitionSha256` | `uploadId` required after first page | acknowledgement, then handle |
| `cancelImport` | `uploadId` | — | `cancelled` |
| `saveProject` | `modelId`, `baseRevision` | `projectId` and `projectRevision` together for append | saved project metadata and digest |
| `listProjects` | — | — | latest saved revision of each visible project |
| `openProject` | `projectId`, `projectRevision` | — | new working handle at revision 1 |
| `get` | `modelId` | — | parsed definition subject to response limits |
| `inspect` | `modelId` | — | `equipment`, `areas`, `equipmentCount` |
| `list` | — | — | `models` visible to the caller |
| `delete` | `modelId` | — | `deleted` |

`processJson` may be a JSON string **or** a nested JSON object — the object form
avoids escaping a JSON document inside a string.

**Example — register:**

```json
{
  "action": "register",
  "name": "HP separation train",
  "version": "1.0.0",
  "processJson": {
    "fluid": {
      "model": "SRK",
      "temperature_C": 25.0,
      "pressure_bara": 50.0,
      "components": { "methane": 0.6, "propane": 0.3, "nC10": 0.1 }
    },
    "process": [
      { "type": "stream", "name": "feed", "flowRate": { "value": 1000.0, "unit": "kg/hr" } },
      { "type": "separator", "name": "sep", "inlet": "feed" }
    ]
  }
}
```

**Response:**

```json
{
  "status": "success",
  "modelId": "model_a1b2c3d4e5f6a7b8",
  "name": "HP separation train",
  "version": "1.0.0",
  "revision": 1,
  "tenant": "default",
  "useCount": 0,
  "usage": "Pass 'model_a1b2c3d4e5f6a7b8' wherever a tool expects processJson to reuse this model without resending it"
}
```

**Then use the handle anywhere a process definition is expected:**

```
runProcess("model_a1b2c3d4e5f6a7b8")
listSimulationUnits("model_a1b2c3d4e5f6a7b8")
getAdjustableParameters("model_a1b2c3d4e5f6a7b8")
```

**Behaviour notes:**

- Registration is **content-addressed**: identical definitions return the same
  handle while its content still matches. If the handle was revised to
  different content, registration fails with `MODEL_CONTENT_CONFLICT`.
- Save the current definition with [export](../MCP_CONTRACT.md#saving-a-definition-for-another-server)
  and use [paged import](../MCP_CONTRACT.md#paged-import) for a limited request
  budget. Transfer E300 files separately. This does not restore solved state.
- `revise` keeps the handle stable and increments `revision` — cite it in results.
- A value is treated as a handle only when it starts with `model_`; inline JSON
  keeps working unchanged.
- Handles resolve only within the calling principal's tenant, and do not survive
  a server restart. With [project storage](../MCP_CONTRACT.md#saved-projects) enabled,
  reopen a saved revision to obtain a new handle.
- Invalid definitions are rejected at registration (`INVALID_DEFINITION`) rather
  than at first run.

Accepting tools: `runProcess`, `validateInput`, `listSimulationUnits`,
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

Use the exact `address` and `defaultUnit` returned by `listUnitVariables`. For
example, a two-phase separator exposes `HP Sep.liquidOutStream.flowRate`.
A three-phase separator exposes `HP Sep.oilOutStream.flowRate` and
`HP Sep.waterOutStream.flowRate`. The oil row can be named `HP Sep.liquidOut`
in the compact report. A report label or JSON connection such as `HP Sep.oil`
is not a variable address.

---

## `validateInput` — Pre-flight Validation

Validates a flash or process JSON **before running it**. Catches common mistakes
and returns actionable fix suggestions.

**Checks performed:**
- Component names exist in the database (suggests corrections for typos)
- Temperature and pressure are in physically reasonable ranges
- EOS model is recognized
- Flash type is valid, and required specs are present (e.g. enthalpy for PH flash)
- Composition sums are reasonable
- Process equipment types are recognized
- Duplicate equipment names detected
- Fields that the tool does not read (`UNKNOWN_FIELD`, a warning with an unambiguous suggestion when available),
  for the request routes listed in the [server guide](../../docs/integration/mcp_server_guide.md).
  Other routes, including water hammer through `runPipeline`, disclose that the unknown-field check was skipped.
  Schema violations, including `additionalProperties: false`, remain errors.
- Number limits, array sizes, map values and component names for `{"tool": ..., "input": {...}}`
- Unknown tool names (`UNKNOWN_TOOL`), and flash input without the temperature or pressure that the flash type
  needs (`MISSING_CONDITION`)

**Example response (with errors):**

```json
{
  "valid": false,
  "issues": [
    {
      "severity": "error",
      "code": "UNKNOWN_COMPONENT",
      "message": "'metane' is not a known component. Did you mean 'methane'?"
    },
    {
      "severity": "error",
      "code": "UNKNOWN_MODEL",
      "message": "'FAKEOS' is not a supported model. Valid: SRK, PR, CPA, GERG2008, PCSAFT, UMRPRU"
    }
  ]
}
```

---

## `searchComponents` — Component Database Search

Searches the NeqSim component database by name (partial matching, case-insensitive).

**Examples:**
- `query: "methane"` → `["methane"]`
- `query: "meth"` → `["methane", "methanol", "dimethylether", ...]`
- `query: ""` → all 100+ components

---

## `getExample` — Example Templates

Returns ready-to-use JSON examples. The LLM reads these to learn the format,
then modifies them based on the user's requirements.

**Available examples:**

| Category | Name | Description |
|---|---|---|
| `flash` | `tp-simple-gas` | TP flash of a simple natural gas |
| `flash` | `tp-two-phase` | TP flash producing gas + liquid phases |
| `flash` | `dew-point-t` | Dew point temperature calculation |
| `flash` | `bubble-point-p` | Bubble point pressure calculation |
| `flash` | `cpa-with-water` | CPA EOS flash with water (associating fluid) |
| `process` | `simple-separation` | Stream → Separator |
| `process` | `compression-with-cooling` | Stream → Compressor → Cooler |
| `validation` | `error-flash` | A deliberately invalid flash input |
| `safety` | `hazop-study` | Simulation-backed HAZOP from process scenarios and document evidence |
| `safety` | `barrier-register` | Evidence-linked PSF/SCE barrier register |
| `tool` | `<tool name>` | Canonical or contract-level example for any advertised MCP tool, such as `run_dynamic` or `run_relief` |

---

## `getSchema` — JSON Schemas

Returns JSON Schema (Draft 2020-12) definitions for tool inputs and outputs.
The `type` path segment must be either `input` or `output`; invalid values return a
schema-not-found response instead of defaulting to an output schema.

**Available schemas:**

`SchemaCatalog.getToolNames()` advertises all 64 MCP server tools. Every listed tool has an
`input` and `output` schema URI under `neqsim://schemas/{tool}/{type}`. High-use calculation and
workflow tools have detailed tool-specific schemas. The remaining server, lifecycle, governance,
and orchestration tools have generic contract schemas that expose common fields such as `action`,
`inputJson`, `processJson`, `arguments`, `options`, `unitSystem`, and the standard response
envelope.

| Tool Name | Types | Description |
|---|---|---|
| `run_flash` | `input`, `output` | Flash calculation JSON format |
| `run_process` | `input`, `output` | Process simulation JSON format |
| `run_hazop` | `input`, `output` | Simulation-backed HAZOP study JSON format |
| `run_barrier_register` | `input`, `output` | Barrier register JSON format |
| `validate_input` | `input`, `output` | Validator JSON format |
| `list_components` | `input`, `output` | Component search JSON format |
| `run_dynamic`, `run_pvt`, `run_flow_assurance`, and others | `input`, `output` | Domain workflow JSON formats |
| `run_relief`, `run_lopa`, `run_sil`, `run_risk_matrix`, `run_flare_network` | `input`, `output` | Safety and risk workflow contracts |
| `manage_state`, `manage_security`, `manage_validation_profile`, `check_tool_access`, and other platform tools | `input`, `output` | Generic MCP contract schemas with standard response envelopes |

---

## `runRiskMatrix` — bounded screening

`runRiskMatrix` deterministically scores 1–100 caller-supplied events on the
existing NeqSim 5×5 matrix. The complete request is limited to 16,384 UTF-8
bytes. Each event uses exactly one input mode:

- integer `probabilityLevel` and `consequenceLevel`, each from 1 through 5; or
- non-negative `failuresPerYear` and `productionLossPercent` from 0 through
  100.

Names are limited to 256 characters and optional mitigation text to 2,048
characters. Partial or mixed modes, malformed shapes, fractional levels,
negative frequencies, out-of-range losses, oversized collections, and
oversized requests fail closed with stable error codes.

The response identifies whether each score came from explicit levels or the
generic frequency/production-loss thresholds. `screeningOnly=true` and
`standardConformanceClaimed=false` are mandatory. The existing `standard` key
is retained with a generic-screening descriptor for response compatibility; it
does not assert conformance. The matrix does not identify
hazards, validate safeguards, establish risk acceptance, demonstrate ISO 31000
or NORSOK Z-013 compliance, authorize plant action, or replace project-specific
criteria and qualified safety review. See
[`RISK_MATRIX_SCREENING_CONTRACT.md`](evidence/RISK_MATRIX_SCREENING_CONTRACT.md).

---

## Browsable MCP Resources (13 Endpoints)

### Catalog Resources (Static)

| URI | Description |
|---|---|
| `neqsim://example-catalog` | Full catalog of all examples with descriptions |
| `neqsim://schema-catalog` | Full catalog of all JSON schemas |
| `neqsim://setup-templates` | Full catalog of major workflow setup templates |
| `neqsim://components` | Component families: hydrocarbons, acid gases, glycols, olefins, etc. |
| `neqsim://standards` | Design standards catalog: ASME, API, DNV, ISO, NORSOK |
| `neqsim://models` | Equation of state models with usage recommendations |
| `neqsim://data-tables` | All queryable tables in thermodynamic and design databases |

### Template Resources (Parameterized)

| URI Pattern | Description |
|---|---|
| `neqsim://examples/{category}/{name}` | Specific example by category and name |
| `neqsim://schemas/{tool}/{type}` | Specific schema by tool name and type |
| `neqsim://setup-templates/{id}` | Specific workflow setup template by id |
| `neqsim://components/{name}` | Full properties for a component (Tc, Pc, omega, MW, etc.) |
| `neqsim://standards/{code}` | Parameters for a specific design standard |
| `neqsim://materials/{type}` | Material grades by type: pipe, plate, casing, etc. |


## `compareProcesses` bounded comparison contract

`compareProcesses` accepts one JSON object containing `cases`. The request
is limited to 1 MiB of UTF-8 text and two to 32 cases. Each case must contain a
`fluid` object and `process` array in canonical `runProcess` format; an
optional trimmed case name must be unique and at most 256 characters.

Cases execute sequentially in request order through `ProcessRunner`. The
response preserves every canonical result and reports `caseCount`,
`successfulCaseCount`, `failedCaseCount`, and `complete`. When one case
fails, the outer comparison remains a successful bounded operation with
`complete=false`, the failed case's canonical error result, and an `errors`
summary, so partial output cannot be mistaken for full comparison evidence.

The contract validates admission, routing, accounting, discovery, response
shape, and packaged transport only. Callers remain responsible for compatible
case definitions, units and comparison bases, convergence, numerical and
thermodynamic validity, conservation, uncertainty, engineering interpretation,
and accountable approval.


---

## `designUtilities` — Utility-system screening

`designUtilities` accepts one JSON design basis and dispatches `utilityType` to
the existing NeqSim `Boiler`, `Deaerator`, `RefrigerationCycle`,
`NitrogenSystem`, or `SteamNetwork` implementation. The result is returned
through the standard MCP envelope with provenance and validation evidence.

The `CONTRACT_TESTED` classification covers deterministic five-type routing,
native-model delegation, packaged transport, access enforcement, result
envelopes, and fail-closed blank, malformed, and unsupported utility types. It
does not validate the caller's design basis, correlations, property data,
equipment sizing, reliability, availability, network optimization, emissions
or cost forecasts, detailed mechanical design, safe operating limits,
standards conformance, certification, plant action, or accountable engineering
approval. See
[`UTILITY_DESIGN_SCREENING_CONTRACT.md`](evidence/UTILITY_DESIGN_SCREENING_CONTRACT.md).


---

## `runChemistry` — Canonical chemistry dispatch

`runChemistry` accepts one JSON chemistry specification and delegates its
`analysis` to the existing `ChemistryRunner`. The runner supports electrolyte
and multi-mineral scale screening, mechanistic corrosion, Langmuir inhibitor
screening, packed-bed scavenger breakthrough, authoritative single- and
multi-mineral electrolyte equilibrium, and Pitzer qualification.

The `CONTRACT_TESTED` classification covers deterministic eight-analysis
dispatch, packaged transport, access enforcement, structured result and error
envelopes, and fail-closed blank, malformed, and unknown analyses. It does not
validate composition or design-basis suitability, model or dataset
applicability, thermodynamic or kinetic accuracy, convergence for arbitrary
inputs, uncertainty, chemical dose, safe operating limits, standards
conformance, certification, plant action, or accountable engineering approval.
See
[`CHEMISTRY_SCREENING_CONTRACT.md`](evidence/CHEMISTRY_SCREENING_CONTRACT.md).


### runFlareNetwork bounded screening contract

The tool accepts exactly one positive heat-duty basis and up to 200 positive finite
distances in a request no larger than 16,384 UTF-8 bytes. It delegates to the
canonical NeqSim `Flare` model and returns deterministic radiation profiles,
reference-threshold contours, stable error codes, and explicit advisory metadata.
The result is screening only and does not claim standards conformance or replace
qualified engineering review.


### runHazopScenario simulation-backed software contract

The existing tool builds and runs the caller-supplied canonical `ProcessSystem`, filters quantified
findings by node, guide word, and parameter, and returns the computed value, caller-owned design
limit, verdict, standard reference, and auditable limit basis. Inventory 1.48 records the direct Java,
catalog, server-facade, documentation, comprehensive-protocol, and focused packaged-MCP evidence as
`CONTRACT_TESTED`.

The MCP response uses `status: "success"` and `validation.valid: true` for a completed calculation,
with the runner's `status: "ok"` and the full finding payload in `data`. Existing top-level finding
fields remain available. An invalid scenario retains an error envelope and failed validation.

This classification qualifies software-contract behavior only. It does not establish hazard-
identification or scenario completeness, source-document fidelity, thermodynamic or process-model
accuracy, suitability of caller limits, governing-standard applicability or conformance, safe
operating limits, plant authority, certification, or accountable HAZOP/process-safety approval.


### runSafetySystemPerformance software contract

Inventory 1.48 records direct runner, analyzer, Java-test, server-facade, comprehensive-protocol,
focused packaged-MCP, and documentation evidence for the existing
`runSafetySystemPerformance` surface as `CONTRACT_TESTED`. The catalog example deterministically
returns the performance report and its assessment summary together with NORSOK S-001,
ISO 13702, TR1055-style, and STID-extraction templates through the standard MCP envelope.

This classification qualifies software behavior only. It does not establish source-document or tag
extraction fidelity, hazard or demand completeness, barrier or safeguard adequacy, SIL/PFD validity,
independence, common-cause, proof-test or lifecycle evidence, facility fidelity, governing-standard
applicability or conformance, safe operating limits, plant authority, certification, or accountable
functional-safety and process-safety approval.


### runOpenDrainReview software contract

Inventory 1.49 records the existing `OpenDrainReviewRunner`, canonical
`OpenDrainReviewEngine`, Java tests, server facade, catalog example, comprehensive protocol,
focused packaged-MCP qualification, and evidence documentation for `runOpenDrainReview` as
`CONTRACT_TESTED`. The `open-drain-review/norsok-s001-stid` example deterministically returns
two reviewed items, a `PASS_WITH_WARNINGS` verdict (zero failures and one missing-standards
warning), NORSOK S-001 Clause 9 attribution, per-item results, and
provenance through the standard MCP response envelope. Empty input fails closed.

The tool consumes caller-normalized STID/P&ID and optional tagreader/historian evidence; it does
not open a direct connection to those systems. This classification does not establish evidence
fidelity or completeness, drainage/fire-water/leak-rate design-basis accuracy, hydraulic or CFD
performance, segregation/backflow/seal/vent/utility adequacy, NORSOK S-001, NORSOK P-002, or
ISO 13702 applicability or conformance, safe operating limits, plant authority, certification,
or accountable process-safety approval.


### runNorsokS001Clause10Review software contract

Inventory 1.50 records the existing `NorsokS001Clause10ReviewRunner`,
canonical `ProcessSafetySystemReviewEngine`, direct Java tests, server facade,
catalog example, comprehensive protocol, focused packaged-MCP qualification,
and evidence documentation for `runNorsokS001Clause10Review` as
`CONTRACT_TESTED`. The
`process-safety-review/norsok-s001-clause10` example deterministically returns
five passing review items, NORSOK S-001 Clause 10 attribution, per-item
findings, extraction templates, and provenance through the standard MCP
response envelope. Empty input fails closed.

The contract covers caller-normalized C&E, SRS, PSV, STID/P&ID, instrument, and
tagreader evidence plus optional embedding of existing performance,
operational-study, and dynamic runners. It does not establish live evidence
connectivity, evidence completeness or fidelity, hazard/scenario completeness,
SIL/PFD/SIF or lifecycle validity, PSV adequacy, controller/transient validity,
independence or common cause, standards applicability or conformance, safe
operating limits, plant or control authority, certification, or accountable
engineering/process-safety approval.

## `runFlowAssurance` — Condition units

For `asphalteneStability`, `CO2Corrosion`, `erosion` and `pipelineCooldown`,
prefer the explicit `temperature_C` and `pressure_bara` fields. Alternatively,
the `temperature` and `pressure` value objects use the same unit convention as
`runFlash`: K, C, F and R; bara, barg, Pa, kPa, MPa, psi, psia and atm.
Both psi and psia are absolute pressure. Bare values or missing object units
default to K and bara. Unsupported explicit units and nonfinite values in
these alternative condition fields return an analysis error. Other analyses
retain their own condition-field contracts.

## `runFlowAssurance` — Shut-in and restart

`shutInRestart` runs one pipe through a shut-in and a restart, and reports pressure, temperature and liquid holdup in
each section, with the first time each section reaches the wax and hydrate temperature. `getExample` with category
`flow-assurance` and name `shut-in-restart` returns an input that runs. All fields are at the top level, not in a `pipe`
object.

| Required field | Meaning | Name in `runPipeline`, also accepted |
| --- | --- | --- |
| `components` | Composition map | |
| `temperature_C`, `pressure_bara` | Inlet state before the shut-in | |
| `flow_kg_s` | Mass flow before the shut-in | |
| `length_m` | Pipe length | |
| `internalDiameter_m` | Inner diameter | `diameter_m` |
| `sections` | Number of pipe sections, 3 to 100 | |
| `ambientTemperature_C` | Temperature around the pipe | `surfaceTemperature_C` |
| `overallUValue_W_m2K` | Overall heat transfer coefficient | `heatTransferCoefficient_W_m2K` |
| `shutIn_s`, `restart_s` | Durations, together at most 86 400 s | |
| `restart_kg_s`, `restartPressure_bara` | Inlet mass flow and outlet pressure in the restart | |
| `sample_s` | Time between the reported profiles | |
| `wax_C` | Wax appearance temperature | |

Optional fields are `hydrate_C`, `depressurizeTo_bara`, `wallThickness_m`, `wallDensity_kg_m3` and
`wallHeatCapacity_J_kgK`. Without `hydrate_C` the hydrate temperature is calculated at the local pressure, and
`components` must contain water.

All missing and invalid fields are named in one `INPUT_ERROR`. A quantity given with both names is refused.

The outlet has no check valve. When `restartPressure_bara` is more than 1 % above the pressure in the shut-in pipe, fluid
flows back from downstream until the pressures are equal. The result is then returned with a warning.

`waterPhaseBoundaries` needs `pressure_bara` and `components` with water. See the
[CPA water boundary guide](../../docs/thermodynamicoperations/cpa_water_phase_boundaries.md).

## `runFlowAssurance` — Hydrate inhibitor dose limit

`maxKgPerKgWater` of `hydrateDose` is the limit of the total dose: pure inhibitor already in `components` plus
inhibitor added, per kg total feed water. It must be above 0 and at most 2.

When the required margin is not met at this limit, the answer is the error `DOSE_LIMIT_TOO_LOW` and no dose. The message
and `partialData` tell how far away the limit is. A study of many stations can collect these fields:

| Field in `partialData` | Meaning |
| --- | --- |
| `marginMet` | Always `false` |
| `targetHydrateTemperature_C` | `temperature_C` minus `requiredMargin_C` |
| `hydrateTemperatureAtMaxDose_C` | Hydrate temperature at the limit |
| `shortfall_C` | How much the hydrate temperature at the limit is above the target |
| `marginAtMaxDose_C`, `requiredMargin_C` | Margin at the limit, and the margin asked for |
| `initialHydrateTemperature_C` | Hydrate temperature of the feed as given |
| `maxKgPerKgWater` | The limit of the total dose |
| `initialKgPerKgWater`, `maxAddedKgPerKgWater` | The part of the limit that is in the feed, and the part that can be added |

A small `shortfall_C` can be solved with a higher limit. A large one needs a lower margin, a lower pressure, less cooling
or another inhibitor.

## `runPipeline` — Pipeline heat transfer, profiles and warnings

For the inlet condition objects, both solvers use the same conversions as
`runFlash`: temperature units K, C, F and R; pressure units bara, barg, Pa, kPa,
MPa, psi, psia and atm. The `psi` and `psia` values are absolute pressure (725.19
psia is approximately 50 bara). Bare numbers, or value objects without a unit,
keep the K/bara defaults. An invalid explicit unit or nonfinite value returns
`INPUT_ERROR` before a hydraulic calculation starts.

Both solvers read `heatTransferCoefficient_W_m2K` and `surfaceTemperature_C`
(or `surfaceTemperature_K`) from the `pipe` object or from the top level.

| Input | `beggsBrill` (default) | `twoFluid` |
| --- | --- | --- |
| No coefficient | Isothermal | Adiabatic, cools on expansion |
| Coefficient and surface temperature | Heat exchange with the surroundings | Heat exchange with the surroundings |
| Coefficient of 0 | Adiabatic, cools on expansion | Adiabatic, cools on expansion |
| Coefficient without surface temperature | 15 °C is assumed, with a warning | 15 °C is assumed, with a warning |
| Surface temperature without coefficient | No effect, with a warning | No effect, with a warning |
| `heatTransferProfile_W_m2K`, `surfaceTemperatureProfile_C/K`, `elevationProfile_m`, `sectionLengths_m` | Ignored, with a warning | Applied |

`data.thermal.model` states what was calculated: `isothermal`, `adiabatic` or
`heatTransferToSurroundings`. In the last case the block also gives the uniform
coefficient and surface temperature that were used.

Each pipe setting that the chosen solver ignores, also a misspelled name in the
`pipe` object, is named in `warnings`. The verdict in `qualityGate` is then
`warning`. A negative coefficient or a temperature at or below absolute zero
returns an error.

With `detailLevel` `FULL`, which is the default, `data.profile` holds `positionM`,
`elevationM`, `pressureBara`, `temperatureC`, `liquidHoldup`, `gasVelocityMS`,
`liquidVelocityMS` and `flowRegime` for both solvers. Two differences remain:

- `beggsBrill` gives values at the inlet and at the end of each increment.
  `twoFluid` gives values at the middle of each section.
- Each solver uses the flow-regime names of its own flow-regime map.

### Hydrate and wax risk with `twoFluid`

`twoFluid` compares the temperature of each section with two temperatures from the `pipe` object:

- `hydrateFormationTemperature_C` (or `_K`). Use the value at the highest pressure in the line. `runFlash`
  with `flashType` `hydrateTP` calculates it.
- `waxAppearanceTemperature_C` (or `_K`). `runFlowAssurance` with `analysis` `waxAppearance` calculates it.

| Case | `hydrateRiskAssessed` | `hydrateRiskSectionCount` | `distanceToHydrateRiskM` | Warning |
| --- | --- | --- | --- | --- |
| Not given | `false` | left out | left out | Not assessed, for a fluid with water |
| Given, line is warmer | `true` | 0 | -1 | None |
| Given, line is colder | `true` | Number of sections | Distance to the first one | Number of sections and distance |

`waxRiskAssessed` and `hasWaxRisk` work in the same way. The warning for a missing wax temperature is given for a
fluid with hydrocarbons from C7. A temperature outside 100 to 500 K returns an error, because the unit is then wrong.
`beggsBrill` has no such comparison and names both settings as ignored. A `TwoFluidPipe` in `runProcess` gives the
same fields, and reads `"hydrateFormationTemperature": [20.8, "C"]` in `properties`, but gives no warning.

### Rate change over time with `twoFluid`

`transient` beside `pipe` runs a ramp-up or a turndown. The line starts from the steady state at the first rate of
`boundarySchedule`, and the outlet pressure is constant.

```json
{
  "solver": "twoFluid",
  "model": "SRK",
  "components": {"methane": 0.85, "propane": 0.07, "n-heptane": 0.08},
  "temperature_C": 60.0,
  "pressure_bara": 110.0,
  "pipe": {
    "diameter_m": 0.30,
    "length_m": 2400.0,
    "roughness_m": 4.5e-5,
    "numberOfSections": 8,
    "cellFaceElevationProfile_m": [0, 7, 10, 7, 0, -7, -10, -7, 0]
  },
  "transient": {
    "duration_s": 900,
    "timeStep_s": 1.0,
    "sampleInterval_s": 30,
    "boundarySchedule": [
      {"time_s": 0, "massFlow_kg_h": 125000},
      {"time_s": 300, "massFlow_kg_h": 125000},
      {"time_s": 600, "massFlow_kg_h": 175000}
    ],
    "outletPressure_bara": 98
  }
}
```

| Field | Meaning |
| --- | --- |
| `duration_s` | Simulated time, required |
| `boundarySchedule` | Feed rate, required. Linear between the points. The first point is at `time_s` 0. Two points with the same time make a step, and the last rate holds to the end |
| `timeStep_s` | Step at which the feed rate changes, 1 s by default. The solver divides it further by itself |
| `sampleInterval_s` | Interval of the time series. The default gives about 100 samples |
| `profileInterval_s` | Interval of the holdup and pressure profiles. Without it only the first and the last profile are returned, with `detailLevel` `FULL` |
| `outletPressure_bara` | Constant outlet pressure. The inlet pressure is then calculated, and `pressure_bara` only sets the state of the feed. Without it the outlet keeps the pressure of the steady state |
| `maxWallClockTime_s` | Calculation time after which the run stops, 90 s by default. Raise it only when the client waits longer |

Both intervals must be multiples of `timeStep_s`. `flowRate` is not needed; when it is given, it must be equal to the
first rate. A wrong or unknown field is refused, and so is `transient` with `beggsBrill`, which only gives a steady state.
Composition and temperature of the feed do not change.

The other fields in `data` are for the end of the run. `data.transient` holds:

- `timeSeries`: `time_s`, `inletMassFlow_kg_h`, outlet flow of gas, oil and water, `inletPressure_bara` and
  `liquidInventory_m3` and `_kg`. A flow is the mean since the previous sample, so no slug is lost between two samples.
- `peakOutletLiquid`: the largest outlet liquid flow of one time step. **The peak depends on the mesh.** Repeat the run with
  about 1.5 times as many sections before using it. A shorter time step does not replace this check.
- `checks`: the solver diagnostics behind the verdict.

| `qualityGate` | Reason |
| --- | --- |
| `failed` | The run stopped early. `completed` is `false`, and `reachedTime_s` and `stopReason` tell where and why. The results cover the finished part |
| `failed` | A phase wanted to flow back into the outlet. This also happens when the feed stops |
| `failed` | The state of the line is not valid, or the mass balance is open by more than 0.1 % |
| `warning` | The pressure correction was limited, substeps were rejected, or the mass balance is open by more than 0.0001 % |
| `warning` | The outlet liquid moved by more than 5 % of the feed rate before the rate changed |

The steady solve and the time-dependent equations use different closures, so a line can move although the rate is
constant. Keep the first rate constant until the outflow has settled; `outletLiquidDriftBeforeChange_kg_h` tells how far it
moved. Without a constant period at the start this movement cannot be seen.

The example gives these values (synthetic line, 8 sections, 5 s calculation time):

| `time_s` | Feed, t/h | Outlet gas, t/h | Outlet oil, t/h | Inlet pressure, bara | Liquid, m³ |
| --- | --- | --- | --- | --- | --- |
| 0 | 125.0 | 83.6 | 41.4 | 99.21 | 19.71 |
| 300 | 125.0 | 83.7 | 40.8 | 99.20 | 19.84 |
| 600 | 172.5 | 114.0 | 58.3 | 100.80 | 19.92 |
| 900 | 175.0 | 117.1 | 57.5 | 100.88 | 19.77 |

`cellFaceElevationProfile_m` in `pipe` gives the elevations at the ends of the sections, one more value than there are
sections, for a steady state too. Use it for a riser: the solver then takes the whole height into account.

### Severe slugging with `twoFluid`

`severeSlugging` beside `pipe` finds out if a flowline and riser cycle at a constant feed rate, and how large the cycle
is. It uses the severe-slugging mode of `TwoFluidPipe`.

```json
{
  "solver": "twoFluid",
  "model": "SRK",
  "components": {"nitrogen": 0.022, "nC16": 0.978},
  "temperature_C": 25.0,
  "pressure_bara": 1.8,
  "flowRate": {"value": 7000, "unit": "kg/hr"},
  "pipe": {
    "diameter_m": 0.0762,
    "roughness_m": 1.5e-6,
    "sectionLengths_m": [2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5, 2.5],
    "cellFaceElevationProfile_m": [0, -0.125, -0.25, -0.375, -0.5, -0.625, -0.75, -0.875, -1,
      1.5, 4, 6.5, 9, 11.5, 14]
  },
  "severeSlugging": {
    "upstreamGasVolume_m3": 0.08,
    "outletPressure_bara": 1.01325,
    "duration_s": 600,
    "warmUp_s": 60
  }
}
```

| Field | Meaning |
| --- | --- |
| `upstreamGasVolume_m3` | Required. Gas space that is connected to the inlet and is not part of the pipe, 0 for none. Gas in the flowline itself is already counted. **It has a large influence on the cycle** |
| `outletPressure_bara` | Required. Constant separator pressure |
| `duration_s` | Required. Simulated time. Cover the warm-up and several cycles |
| `warmUp_s` | Time at the start that the statistics leave out, 20 % of `duration_s` by default |
| `sampleInterval_s` | Interval of the time series. The default gives about 200 samples. It does not change the statistics |
| `profileInterval_s` | Interval of the holdup and pressure profiles, a multiple of `sampleInterval_s`. Without it there are no profiles |
| `maxWallClockTime_s` | Calculation time after which the run stops, 90 s by default |

Put a section end at each bend, and give an S-riser with its real elevations. `flowRate` is required. The gas and liquid
amounts are those of the feed at `pressure_bara` during the whole run, so give a pressure close to that of the flowline; a
warning tells when it does not fit. Heat transfer settings, `transient` in the same request, a feed with one phase, and
wrong or unknown fields are refused.

The other fields in `data` are for the end of the run, which is one moment of a cycle. A workflow step can therefore not
start from the outlet of such a run. `data.severeSlugging` holds:

- `cycles`: `repeatedUnloading` is `true` with at least 3 complete pressure cycles and 3 blowouts after the warm-up.
  With it come the period, the peak-to-peak inlet pressure, the lowest and highest outlet liquid rate and
  `peakLiquidSurge_kg`. `swingToRiserHead` compares the pressure swing with a riser full of liquid: a small value means
  short slugs and not severe slugging. Read both values. `peakOutletLiquidAverages` has the highest outlet liquid rate
  averaged over 1, 5, 10 and 20 s (`window_s`, `massFlow_kg_h`). A window that is longer than the time after the warm-up
  is left out.
- `screening`: the Taitel check and the pressure build-up ratio of the steady start. They do not decide the answer.
  When the line ends with level or slightly descending pipe after the riser top, `topsideSectionsLeftOut` and
  `topsideLengthLeftOut_m` tell how much of it is not part of the screened riser.
- `massBalance`: each phase over the ends of the pipe, and the feed against outflow and stored mass.
- `timeSeries`, and `profiles` on request.

`qualityGate` is `failed` when the run stopped early (`completed` is `false`, and the finished part is returned), when the
state of the line is not valid, or when the mass balance is open by more than 0.1 %. It is `warning` when there are
blowouts but too few cycles to say that they repeat.

The example, and the same line with other meshes and without the gas space:

| Sections | Gas space, m³ | Period, s | Swing, bar | Swing to riser head | Highest liquid rate, t/h | Over 5 s, t/h | Over 10 s, t/h | Surge, kg |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 14 | 0.08 | 43.2 | 0.98 | 0.84 | 44.5 | 33.4 | 24.1 | 51.8 |
| 21 | 0.08 | 42.1 | 1.00 | 0.85 | 51.2 | 34.3 | 24.3 | 52.1 |
| 32 | 0.08 | 41.8 | 1.02 | 0.87 | 58.6 | 34.5 | 24.4 | 52.4 |
| 48 | 0.08 | 41.8 | 1.02 | 0.88 | 71.6 | 34.6 | 24.4 | 52.6 |
| 14 | 0 | no cycle | 0.00 | 0.00 | 7.0 | 7.0 | 7.0 | 0.1 |

The Taitel check gives `STABLE` for all of these lines, although four of them cycle. The highest liquid rate does not settle
with a finer mesh, so size receiving equipment from the surge and from a rate averaged over the response time of the
equipment, not from that rate. Shorter averages, and lines with short irregular cycles, settle less well than in this
table, see the [model guide](../../docs/process/TWOFLUIDPIPE_MODEL.md#resolved-severe-slugging-with-twofluidpipe). The model was compared with three
cycles measured on a 15 m laboratory riser, with a fitted gas space; see the
[model guide](../../docs/process/TWOFLUIDPIPE_MODEL.md#staggered-step-benchmark-and-limits). It is not qualified for
field scale.


### Coupled severe-slugging riser, choke and receiver in runDynamic

The native receiving-choke coupling is available from `runDynamic` for one
ordered six-unit `processJson`: a rate-fed Stream, TwoFluidPipe, ThrottlingValve,
two-phase Separator, and its gas and liquid outlet valves. All material connections
must be direct. The following short synthetic example uses SRK/classic and mole
fractions, not field data. It closes the choke at 1 s and reports the transient;
two seconds are **not** enough to establish a slug cycle or a choke setting.

```json
{
  "duration_seconds": 2,
  "timeStep_seconds": 0.25,
  "processJson": {
    "fluid": {"model": "SRK", "temperature": 303.15, "pressure": 15,
      "mixingRule": "classic", "components": {"methane": 0.47, "nC10": 0.53}},
    "process": [
      {"type": "Stream", "name": "feed", "properties": {"flowRate": [17000, "kg/hr"]}},
      {"type": "TwoFluidPipe", "name": "riser", "inlet": "feed", "properties": {
        "diameter_m": 0.2, "roughness_m": 1.5e-6, "outletPressure_bara": 10.05,
        "sectionLengths_m": [500,500,500,500,15,15,15,15,15,15,15,15,15,20],
        "cellFaceElevationProfile_m": [0,-8.75,-17.5,-26.25,-35,-20,-5,10,25,10,25,40,55,70,70],
        "severeSlugging": {"upstreamGasVolume_m3": 10}}},
      {"type": "ThrottlingValve", "name": "choke", "inlet": "riser.outlet",
        "properties": {"outletPressure": 10, "kv": 290.5, "percentValveOpening": 100}},
      {"type": "Separator", "name": "receiver", "inlet": "choke.outlet",
        "properties": {"internalDiameter": 2.5, "separatorLength": 8, "liquidLevel": 0.5}},
      {"type": "ThrottlingValve", "name": "PV", "inlet": "receiver.gasOut",
        "properties": {"outletPressure": 9, "percentValveOpening": 50}},
      {"type": "ThrottlingValve", "name": "LV", "inlet": "receiver.liquidOut",
        "properties": {"outletPressure": 9, "percentValveOpening": 50}}
    ],
    "controlPhilosophy": {"loops": [
      {"tag": "PC", "measurement": "pressure_bara", "source": "receiver.gasOut", "actuator": "PV",
        "setpoint": 10, "kp": 1, "ti_seconds": 20, "reverseActing": false},
      {"tag": "LC", "measurement": "levelFraction", "source": "receiver", "actuator": "LV",
        "setpoint": 0.5, "kp": 1.5, "ti_seconds": 70, "reverseActing": false}
    ]}
  },
  "events": [{"time_seconds": 1, "unit": "choke", "action": "close"}]
}
```

`diameter_m`, initial `outletPressure_bara`, 2–1000 positive cell lengths in m,
and N+1 face elevations in m are required. The native geometry checks arc length
and elevation differences. Optional `roughness_m` is in metres.
`upstreamGasVolume_m3` is actual gas-space volume (nonnegative); no separate
fixed outlet-pressure boundary is used after coupling. The choke needs explicit
positive `kv` and `percentValveOpening` in [0, 100]. The initial separator pressure comes from
the choke's steady outlet pressure. The usual control philosophy and valve events
are reused; the event command affects the following interval.

`data.coupledRiser.history` follows `data.time_seconds`, with inlet and pre-choke
pressures in bara, separator pressure and level, all valve openings, interval mean
signed gas and liquid discharge (kg/s), gas returned to the pipe (kg per interval),
pipe step residual and total inventory (kg). The first interval values are null
because no transient step has occurred. `massBalance` reports the sum of native
outer-step pipe residuals, external gas-space/feed residual, receiver residual and
their combined local residual. `independentBoundaryResidual_kg` and exported mass
are provided only when every outer step used one process step; the smaller
internal pipe steps remain integrated by its native ledger. With automatic
process subdivision the export integral is not independently sampled, the
availability flag is false and a warning is returned. No last-substep rate is
used as if it were the whole process interval.

This is a bounded constant-feed train, not an arbitrary connected plant;
multi-area, automatic dynamic preparation and boundary schedules are refused.
The native frozen-phase coupling is unchanged: component/energy conservation,
long-duration mesh convergence and physical validation are separate gates.

## Pipeline control replay evidence

For `runPipeline` with `analysis="wellToTopsideSlugControl"`, the runner returns
`quantityEvidence` alongside `data` and `provenance`. It gives the benchmark,
fixed outlet boundary, mesh cells, requested step in seconds and separate
open-loop and regulated quantities. Each mode includes `pipePhaseResidualKg`,
`peakRiserLiquidKgPerSecond` and `meanInletProductionKgPerSecond`.
`pairedRefinementExecuted` and `independentFieldComparison` are false for this
single-grid synthetic replay. The [two-well restart workflow](../../examples/production-decision/README.md)
provides a separate local MCP server for a moving outlet boundary, cross-grid
comparison and blind scoring.

In review mode the local server also exposes `restart_observation_evidence` when `NEQSIM_RESTART_OBSERVATIONS` identifies a predeclared event manifest. The response retains requested and paired sample counts, measurement origin, file hash, errors and numerical rejections for each matching policy run. Challenge mode exposes coarse model evidence only. The assessment groups receipts by event, steady-handoff protocol and compressor-chart hash as well as solver revision and equipment basis.

## Experimental oil characterization

Pass the [Volve input](../examples/volve-single-flash.json) as reportJson to
characterizeFluid. The source is [PROLAB 93.104](https://manual.pvt.whitson.com/files/Volve-PVT-Data/01-PVT-data/1993-PROLAB-15-9-19SR-PL037.pdf),
printed page 5, bottle TS-29-06. Use PR or SRK and Pedersen lumping.
Light components and TBP and plus cuts must total 100 mol% within 0.05.
Temperature is in °C, masses in g/mol and cut densities in g/cm³.
The example assumes C6–C9 densities and eight groups. The report gives the
C10+ mass of 320 g/mol. Omit fit to leave it fixed. Set massSource to
measured only for a reported mass. Initial methane to plus-group kij
defaults to zero.

The input is used as written or refused. An unknown field, such as a misspelled
`groups` or another split model, is refused with the allowed fields. `groups` is a
whole number from 1 to 40, and the plus fraction gets that many groups. Use 8 to 12:
for an invented near-critical oil 8, 12 and 40 groups give the same bubble point
within 1 %, and one group is 6 % low, which gives a warning.

The density of each cut is compared with its molar mass through the Watson
characterization factor, estimated as `4.5579 M^0.15178 / SG^0.84573` (Whitson, 1983):

| Watson factor | Density of a cut of 255 g/mol | Result |
| --- | --- | --- |
| 11 to 13 | 0.78 to 0.95 g/cm³ | Ordinary petroleum cut |
| 8.5 to 11 and 13 to 14.5 | 0.69 to 0.78 and 0.95 to 1.29 g/cm³ | Result with a warning and quality gate `warning` |
| Below 8.5 or above 14.5 | Below 0.69 or above 1.29 g/cm³ | Refused |

The check finds typing errors. It does not confirm a density inside the range.

For a gas or condensate without a resolved bubble point, omit `fit`, `lab`
and `flashLabMolPct`. The component split and E300 deck remain available
with a warning, and `pbBara`, `gor`, `bo` and `pbDensityKgM3` are null.
`upperDewBara` is returned only if the dry sample passes the CVD upper
dew equilibrium checks. No wet dew point is inferred.

With fit present, a bounded two-variable Newton iteration rebuilds the fluid
and recomputes the single flash for each perturbation. Acceptance requires
absolute residuals below 0.01 bara and 0.01 standard m³/m³. Fitting this
one bottle gives an effective mass of about 317.08 g/mol and kij 0.02851.
The two matched targets do not establish predictive validity.

At 15 °C and 1.01325 bara GOR uses corrected gas and oil volumes. Bo uses
corrected bubble liquid volume over stock oil volume. Gas gravity uses a
28.965 g/mol air basis. Holdouts include Bo (1.487 versus 1.505), bubble
density (712 versus 701 kg/m³), stock oil density (887 versus 883 kg/m³)
and gas gravity (0.882 versus 0.885). Flash composition errors are predicted
minus observed mole percentage points after aggregating the plus groups.
The result includes cut properties and an E300 deck with RTEMP. Pass the complete `data.e300` string to `runPVT` as `e300` to run a PVT experiment on the characterized feed. The regression
test reimports that deck and compares bubble pressure and GOR.

Inventory 1.53 qualifies only this public bottle, its same-bottle holdouts,
deterministic runner behavior, fail-closed admission and E300 replay as a
bounded `CONTRACT_TESTED` record. It does not establish uncertainty, an
independent hold-out bottle, other fluids or EOS/lumping choices, general
thermodynamic accuracy, portable-storage completeness, facility applicability,
or accountable engineering approval. See the
[fluid-characterization evidence](evidence/FLUID_CHARACTERIZATION_CONTRACT.md).
