---
title: "MCP Getting Started: Connect Your LLM to NeqSim"
description: "5-minute guide for connecting any MCP-compatible LLM (Copilot, Claude Desktop, Cursor) to NeqSim's thermodynamic engine. Covers setup, first calculation, tool selection, and common patterns."
---

# MCP Getting Started: Connect Your LLM to NeqSim

This tutorial gets an external LLM agent running real thermodynamic calculations
through NeqSim in under 5 minutes.

## Prerequisites

| Requirement | Version |
|---|---|
| JDK | 17+ |
| Maven | 3.9+ (or use the bundled `mvnw` wrapper) |

## 1. Build the MCP Server (2 minutes)

```bash
# Clone and build NeqSim core
git clone https://github.com/equinor/neqsim.git
cd neqsim
./mvnw install -DskipTests -Dmaven.javadoc.skip=true

# Build the MCP server
cd neqsim-mcp-server
../mvnw package -DskipTests -Dmaven.javadoc.skip=true
```

This produces a single jar:
`neqsim-mcp-server/target/neqsim-mcp-server-4.0.0-alpha.2-runner.jar`.

## 2. Connect to Your LLM Client (1 minute)

### VS Code Copilot

Add to `.vscode/mcp.json`:

```json
{
  "servers": {
    "neqsim": {
      "type": "stdio",
      "command": "java",
      "args": ["-jar", "/path/to/neqsim-mcp-server-4.0.0-alpha.2-runner.jar"]
    }
  }
}
```

### Claude Desktop

Add to `claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "neqsim": {
      "command": "java",
      "args": ["-jar", "/path/to/neqsim-mcp-server-4.0.0-alpha.2-runner.jar"]
    }
  }
}
```

### Cursor / Other MCP Clients

Use the same STDIO transport — the server reads JSON-RPC from stdin
and writes responses to stdout.

## 3. Your First Calculation (30 seconds)

Ask the LLM:

> "What is the density of natural gas (90% methane, 10% ethane) at 80 bara and 35°C?"

The LLM will call `runFlash` behind the scenes and respond with something like:

> "The gas density is approximately 62.3 kg/m³ at 80 bara and 35°C
> (SRK equation of state, single gas phase, Z-factor = 0.88)."

## Which Tool Should I Use?

The MCP server exposes several tools. Here's how to pick the right one:

```
Need a single property value?
 └─ runFlash (TP, dew point, bubble point, hydrate temp, etc.)

Need properties across a range?
 ├─ getPropertyTable (sweep T or P, get a table of properties)
 └─ runBatch (custom multi-point sweep with full flexibility)

Need the phase boundary?
 └─ getPhaseEnvelope (returns PT bubble/dew curves + cricondenbar)

Need a multi-equipment flowsheet?
 └─ runProcess (JSON process definition → full simulation)

Don't know what's available?
 └─ getCapabilities (structured manifest of everything NeqSim can do)

Need to find a component name?
 └─ searchComponents (fuzzy search: "meth" → methane, methanol, ...)

Want to validate input before running?
 └─ validateInput (catches typos, bad ranges, wrong EOS)
```

### Quick Path vs Full Simulation

| Approach | Tools | When to Use |
|---|---|---|
| **Quick path** | `runFlash`, `runBatch`, `getPropertyTable`, `getPhaseEnvelope` | Single answers, sensitivity studies, phase boundaries. No flowsheet needed. |
| **Full simulation** | `runProcess` | Multi-equipment processes (separator → compressor → cooler, etc.). Requires a JSON process definition. |

## Common Patterns

### Pattern 1: Single Property Lookup

> "What is the dew point of this gas at 100 bara?"

The LLM calls `runFlash` with `flashType: "dewPointT"`.

### Pattern 2: Sensitivity Study

> "How does gas density change from 10 to 150 bara at 25°C? Give me a table."

The LLM calls `getPropertyTable` with `sweep: "pressure"`, or `runBatch`
with cases at different pressures.

### Pattern 3: Phase Envelope

> "Plot the phase envelope for 85% methane, 10% ethane, 5% propane"

The LLM calls `getPhaseEnvelope` and gets the PT boundary points back.

### Pattern 4: Process Simulation

> "Simulate feed gas at 50 bara through a separator, then compress the gas to 120 bara"

The LLM calls `runProcess` with a JSON definition:

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
    "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05}
  },
  "process": [
    {"type": "Stream", "name": "feed", "properties": {"flowRate": [50000, "kg/hr"]}},
    {"type": "Separator", "name": "HP Sep", "inlet": "feed"},
    {"type": "Compressor", "name": "Export Comp", "inlet": "HP Sep.gasOut",
     "properties": {"outletPressure": [120, "bara"]}}
  ]
}
```

### Pattern 5: Batch Temperature Sensitivity

> "Calculate density at 0, 10, 20, 30, 40, 50°C — all at 80 bara"

The LLM calls `runBatch`:

```json
{
  "model": "SRK",
  "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
  "flashType": "TP",
  "cases": [
    {"temperature": {"value": 0, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}},
    {"temperature": {"value": 10, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}},
    {"temperature": {"value": 20, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}},
    {"temperature": {"value": 30, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}},
    {"temperature": {"value": 40, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}},
    {"temperature": {"value": 50, "unit": "C"}, "pressure": {"value": 80, "unit": "bara"}}
  ]
}
```

### Checking a process before reuse

For a mutable flowsheet, call `manageSession` with `action: "create"` and the
full `processJson`. Use the returned `sessionId` for `modify`, `setValues`,
`evaluate` and `run`. These actions use the live process. Adding equipment
rebuilds the saved definition and reapplies accepted setpoints.

When importing `fluid.e300FilePath`, component names can be quoted and packed
on one line, for example `'C1' 'C2' 'H2O' /`. Keep each keyword on its own
line. The declared component count and required property arrays must agree.
JSON imports require nonnegative ZI fractions summing to one within 0.00001.

Check `qualityGate.verdict` after `runProcess`. An `outletPressure` of absolute
zero or less is refused before the run with `NON_POSITIVE_PRESSURE`, and a solved
stream with such a pressure fails the gate with the same code. Give a pressure
below the atmosphere in bara or as `[-0.5, "barg"]`. A solved throttling valve
raising pressure from 60 to 80 bara fails the gate with `VALVE_PRESSURE_RISE`
even if all mass balances close. The process study report flags the same
pressure rise under `EQ-VALVE-DP`. A pipe of type `pipe`, `pipeline` or
`AdiabaticPipe` that holds gas and liquid fails the gate with
`SINGLE_PHASE_PIPE_MODEL`, because these types are for one phase. Change the
type to `PipeBeggsAndBrills`. A `HeatExchanger` where a specified `outTemperature`
or `deltaT` makes the cold stream warmer than the hot stream fails the gate with
`HX_TEMPERATURE_CROSS`.

Equipment that is used outside its duty is reported in the same way:

| Code | Finding | Gate |
|------|---------|------|
| `COMPRESSOR_LIQUID_INLET` | Liquid at the inlet: above 0.1 mass% / above 5 mass%. Set `wetGas: true` for a wet gas machine | `warning` / `failed` |
| `COMPRESSOR_PRESSURE_DROP` | The compressor lowers the pressure | `failed` |
| `EXPANDER_PRESSURE_RISE` | The expander raises the pressure | `failed` |
| `COMPRESSOR_DISCHARGE_TEMPERATURE` | Above 180 °C | `warning` |
| `COMPRESSOR_OUTSIDE_MAP` | In surge, past the choke line, or more than 0.1 % outside the speeds of its map. A map with one speed line covers only that speed | `warning` |
| `COMPRESSOR_PRESSURE_NOT_MET` | With a map and a fixed speed, the delivered pressure is more than 0.5 % from the `outletPressure` that was set. Use `solveSpeed: true` to meet the pressure. When the point is also outside the map, the gate summary gives both findings | `warning` |
| `COMPRESSOR_NEAR_SURGE` | Less than 10 % above the surge flow. A note only | not changed |
| `COOLER_HEATS`, `HEATER_COOLS` | The duty has the wrong sign | `warning` |
| `COOLER_NEEDS_COLD_UTILITY` | Standard cooler below the 20 °C screening reference without a specified cooling supply | `warning` |
| `COOLER_CRITICAL_REGION` | Pure-fluid gas fraction falls near saturation within 5 K of criticality or at pressures at or above critical pressure | `warning` |
| `PUMP_GAS_INLET` | More than 0.1 mass% gas at the inlet | `warning` |
| `SEPARATOR_ENERGY_BALANCE` | The products of a separator carry another amount of energy than the feed and heat input: above 1 °C / above 10 °C in the feed temperature. Always `warning` for a wet feed with `multiPhaseCheck: false` | `warning` / `failed` |
| `PUMP_NPSH_MARGIN` | Available NPSH below 1.3 times the required NPSH, or unknown. Give `suctionLiquidHeight` when the pump stands below a vessel. The code is `PUMP_CAVITATION` with `checkNPSH: true` | `warning` |

`MISSING_HEAT_CAPACITY` gives `warning` when a neutral component has no ideal gas heat capacity in the
component database. All duties with that component are too low. `runFlash` gives the same warning.

`DENSE_CO2_DENSITY` gives `warning` when the density of a dense, CO2-rich phase differs from GERG-2008 by 2 % or more.
The message has both densities, for the stream with the largest difference. `runFlash`, `getPropertyTable` and
`runPipeline` give the same warning. Use `GERG2008` for the density of dense CO2, for example in a pipeline or an
injection well. The check needs at least 50 mol% CO2 in the phase, and at most 1 mol% of components that GERG-2008 does
not have. The default model is still SRK.

`runFlash` and `getPropertyTable` give `denseFluid` next to `phases`, with one flag per phase in the same order. It is
`true` when the density is above the estimated critical density. Above its critical temperature a fluid is named `gas` at
any density: CO2 at 100 bara is `liquid` at 25 °C (818 kg/m3) and `gas` at 31.5 °C (756 kg/m3), and `denseFluid` is
`true` for both. Use the flag, and not the name, to choose between a rule for gas and a rule for liquid. The streams of
`runProcess` with `includeOperatingReport: true` have the same flag for each phase.

`SOLVENT_DEGRADATION` gives `warning` when MEA, DEA or MDEA is above 125 °C, or TEG is above 204.4 °C (400 °F), which is
the top of the normal reboiler range. The message names the hottest unit. The models have no degradation, so the other
results look normal. A `SimpleAmineRegenerator` with a reboiler colder than the rich amine stops with an error.

`AMINE_LOADING` gives `warning` when the solvent of a `SimpleAmineAbsorber` cannot hold the acid gas that the unit
removes. The removal is an input by default, so the sweet gas looks right also with too little amine. Use more amine, a
lower lean loading or less removal, or set `usePitzerEquilibrium` to calculate the CO2 removal. No warning does not prove
that the column reaches the removal. With `includeOperatingReport: true` the reply has the loadings, the removal and the
[reboiler duty per kg CO2](../thermo/amine_co2_solubility.md#co2-removal-and-reboiler-duty-in-mcp).

`ELECTROLYZER_NEEDS_HEAT` gives `warning` when the cell voltage of an `Electrolyzer` is below the thermoneutral voltage
(1.48 V for liquid water). The reaction then takes up heat that is not in the stack power. A fixed voltage below the
reversible voltage (1.23 V at 25 °C) cannot split water, and the run stops with an error.

`SOLID_EXPECTED` gives `warning` when ice or dry ice would form in a stream, but the calculation has no solid. The
temperature after a valve is then too low, and the liquid in the result does not exist. `runFlash` gives the same
warning. Set `solidPhaseCheck` to `"CO2"` or `"water"` in the fluid, for one component only. `runFlash` takes it
with flash type `TP`, `PH` and `PS`. A separator cannot separate the solid, and hydrate is not checked.

Set `forceSinglePhase` to `"aqueous"` in the fluid of an amine solvent to keep it liquid through `runProcess`. The
default models have no amine reactions, and would flash the bound CO2 out of the hot lean amine.

`EMPTY_FEED` names a feed stream without flow while other units carry flow. It is given only when a unit did not
converge or a mass balance is open, and it does not change the gate. Check the `flowRate` of that stream first,
because an empty feed is a more likely cause than the recycles. A negative `flowRate` is refused with `status` `error`.

A point outside a compressor map is not feasible in the study tools below. `runProcessLoop` also gives
`withinEquipmentLimits` and `limitsExceeded` for each trial, and no readbacks after a failed run.

The tools that change a model and run it again use the same check, together with the
mass balances and estimated column products:

| Tool | A point that fails the check |
|------|------------------------------|
| `runOptimization` | `feasible: false` with the reason in `error`, never chosen as `best`, counted in `invalidTrialCount` |
| `runProcessLoop`, and `manageSession` with `evaluate` | `feasible: false` with `infeasibleReason`. The loop counts it in `invalidCount` and gives the gate `warning` |
| `runParametricStudy` | `valid: false` with `invalidReason`, left out of `outputSummary` and `capacityLimit`, counted in `invalidCases`. The gate is `warning`, or `failed` when no case can be used |
| `setSimulationVariable` | Same quality gate as `runProcess`. `status` is `success`, because the variable was written |

#### Addresses and status of a parametric study

`runParametricStudy` uses addresses of the form `unit.property`, or `unit.port.property` for a connected stream.
`listUnitVariables` lists the variables of a unit. Common ones are:

| Unit | Sweep (input) | Output |
|------|---------------|--------|
| Stream | `flowRate`, `temperature`, `pressure` | the same |
| Compressor | `outletPressure`, `isentropicEfficiency`, `polytropicEfficiency` | `power`, `outletTemperature`, `polytropicHead` |
| Cooler, heater | `outletTemperature` | `duty`, `outletTemperature` |
| Separator | | `gasOutStream.flowRate`, `liquidOutStream.flowRate` |

An address uses `outletPressure` and `outletTemperature`, also where process JSON accepts `outPressure` and
`outTemperature`.

`outputUnits` names the unit of each output, including the default when omitted; the corresponding
`outputSummary` uses the same unit. For efficiency and valve-opening sweeps, explicit
fraction and percent inputs are checked against equivalent physical bounds. Accepted units are:

| Output | Units |
|--------|-------|
| `power`, `duty` | `W` (when none is given), `kW`, `MW`, `hp`, `BTU/hr` |
| `pressure`, `outletPressure` | `bara` (when none is given), `barg`, `psi`, `Pa`, `kPa`, `MPa`, `atm` |
| `temperature`, `outletTemperature` | `K` (when none is given), `C`, `F`, `R` |
| `flowRate` | `kg/hr` (when none is given), `kg/sec`, `m3/hr`, `Sm3/hr`, `MSm3/day`, `mole/sec` |
| Efficiency, valve opening | `-`, `fraction`, `%` |
| `polytropicHead` | `kJ/kg`, `J/kg`, `meter` |

The cases decide the status:

| Result | `status` | Quality gate |
|--------|----------|--------------|
| All cases converged and all outputs were read | `success` | `passed` |
| Some cases failed, or an output could not be read | `success` | `warning`, with the reason in `warnings` |
| A `unit` does not belong to its variable, such as a power in `bar` (`UNSUPPORTED_UNIT`) | `error` | `failed` |
| No case converged (`NO_CASE_CONVERGED`), or no requested output had a value (`OUTPUT_NOT_READABLE`) | `error` | `failed` |

`outputs` of a case holds only addresses with a value. The others are in `outputErrors` of the case. `unreadOutputs`
lists each of them once, with similar addresses in `closestAddresses` and all addresses of the unit in `unitAddresses`.
A swept value outside the physical limits, such as a negative flow or an efficiency of 1.2, fails only its own case.

### Pattern 6: Reuse One Model Across a Conversation

> "Here's my separation train. What's the gas rate? ... Now raise the separator
> pressure to 70 bara. ... What are the adjustable parameters?"

Sending the whole flowsheet with every question is slow and lets the model drift
between answers. Register it once with `manageModel` and use the returned handle:

```json
{
  "action": "register",
  "name": "HP separation train",
  "processJson": {
    "fluid": {"model": "SRK", "temperature_C": 25.0, "pressure_bara": 50.0,
              "components": {"methane": 0.6, "propane": 0.3, "nC10": 0.1}},
    "process": [
      {"type": "stream", "name": "feed", "flowRate": {"value": 1000.0, "unit": "kg/hr"}},
      {"type": "separator", "name": "sep", "inlet": "feed"}
    ]
  }
}
```

The response contains a `modelId` such as `model_a1b2c3d4e5f6a7b8`. Pass it
wherever a tool expects `processJson`:

```
runProcess("model_a1b2c3d4e5f6a7b8")
listSimulationUnits("model_a1b2c3d4e5f6a7b8")
getAdjustableParameters("model_a1b2c3d4e5f6a7b8")
```

Edit the model with `manageModel(action='revise')` — the handle stays the same
and the `revision` number increments, so a report can cite exactly which version
produced a result. Inline JSON keeps working; a value is only treated as a
handle when it starts with `model_`.

For a server with project storage enabled, `saveProject` takes the working
`modelId` and `baseRevision`. Keep the returned `projectId` and
`projectRevision` for `openProject` after a restart. This restores the
definition into a new handle. Run it again to obtain fresh results.

To reopen a model on a fresh server, save your original JSON or use
`export` for the edited definition. Register the saved text with its
`definitionSha256` on the destination. For large requests use
[paged import](mcp_server_guide.md).
Save E300 decks separately. Server handles and solved state expire on restart.

## Understanding Provenance

Every response includes a `provenance` block:

```json
{
  "provenance": {
    "engine": "NeqSim",
    "thermodynamicModel": "SRK",
    "mixingRule": "classic",
    "calculationType": "TP flash",
    "converged": true,
    "computationTimeMs": 45,
    "assumptions": [
      "Ideal gas reference state",
      "Van der Waals one-fluid mixing rules"
    ],
    "limitations": [
      "SRK EOS may under-predict liquid densities by 5-15%",
      "Less accurate for polar/associating compounds (use CPA instead)"
    ],
    "validationsPassed": [
      "Phase stability check passed",
      "Mass balance closure < 1e-10"
    ]
  }
}
```

Use this to:
- **Present results with caveats** when limitations apply
- **Select a more appropriate EOS** (e.g., switch to CPA for water systems)
- **Report convergence issues** to the user
- **Track computation cost** for batch optimization

## EOS Selection Guide

| System | Recommended EOS | Why |
|---|---|---|
| Natural gas (C1–C10) | `SRK` or `GERG2008` | SRK is fast. GERG2008 is reference-quality. |
| Oil with heavy fractions | `PR` or `SRK` | PR slightly better for liquid density. |
| Water/methanol/MEG systems | `CPA` | Handles hydrogen bonding (association). |
| CO2-rich (CCS) | `SRK` or `PR` | Good for CO2/hydrocarbon mixtures. |
| Polymer systems | `PCSAFT` | Designed for chain molecules. |
| High-accuracy gas metering | `GERG2008` | ISO 20765 reference EOS. |

## Troubleshooting

| Problem | Solution |
|---|---|
| Server doesn't start | Check JDK 21+ is installed: `java -version` |
| "Component not found" | Use `searchComponents` to find the correct name |
| Zero density/viscosity | The flash may not have converged — check `provenance.converged` |
| Slow batch calculations | Reduce case count (max 500) or use `getPropertyTable` for uniform sweeps |
| Wrong phase results | Try `CPA` for water systems, `GERG2008` for custody-quality gas |

## Next Steps

- [MCP Server Reference](../integration/mcp_server_guide.md) — full tool documentation
- [MCP Core Layer](../integration/mcp_neqsim_core_layer.md) — architecture and extension
- [AI Agentic Programming](../integration/ai_agentic_programming_intro.md) — broader agentic patterns
- [Process JSON Format](../integration/web_api_json_process_builder.md) — detailed process definition schema
