---
title: "Web API Integration: JSON Process Builder and Session Management"
description: "Guide to building and running NeqSim process simulations from JSON definitions, structured error responses, equipment wiring API, and multi-user session management. Covers JsonProcessBuilder, SimulationResult, ProcessSimulationSession, and Python integration via JPype."
keywords: "JSON, API, web service, REST, JSON process builder, session, Python, JPype, simulation result, remote, process builder"
---

# Web API Integration: JSON Process Builder and Session Management

NeqSim provides a complete set of classes for building process simulations declaratively from JSON,
receiving structured error/success responses, and managing isolated multi-user sessions. These
features are designed for web services and Python-based applications that call NeqSim remotely.

## Architecture Overview

| Class | Purpose |
|-------|---------|
| `JsonProcessBuilder` | Parses JSON into a `ProcessSystem` with fluids, equipment, and stream wiring |
| `SimulationResult` | Structured success/error envelope with error codes, remediation hints, and report JSON |
| `ProcessSimulationSession` | Multi-user session manager with template-based copy-on-create and automatic expiry |
| `ProcessSystem.fromJson()` | Convenience entry points on `ProcessSystem` for JSON build and run |
| `ProcessSystem.fromYaml() / fromYamlFile()` | Build the same flowsheet from a YAML document or UTF-8 file, including the `autoRun` option |
| `ProcessSystem.resolveStreamReference()` | Resolves dot-notation stream references (e.g., `"HP Sep.gasOut"`) |
| `ProcessSystem.wireStream()` | Connects equipment by name using the wiring API |
| `ProcessDiagramExporter` | Exports built processes to Graphviz DOT, SVG, PNG, or PDF visuals |
| `DexpiXmlWriter` | Exports built processes to DEXPI XML with P&ID layout data |

All classes are in the `neqsim.process.processmodel` package.

For the full schema reference, supported port aliases, advanced `equipmentDesign` metadata, and
`ProcessModel` area JSON, see
[JSON Format for ProcessSystem and ProcessModel](../process/json_process_models_and_systems.md).

---

## 1. JSON Process Builder

### JSON Format

A JSON process definition has three top-level sections:

```json
{
  "fluid": { ... },
  "fluids": { ... },
  "process": [ ... ],
  "designCapacities": { ... },
  "equipmentDesign": { ... },
  "dataConnections": { ... },
  "autoRun": false
}
```

**Sections:**

- **`fluid`** (optional) — A single default fluid definition used by all streams unless overridden.
- **`fluids`** (optional) — A named map of fluid definitions for multi-fluid processes.
- **`process`** (required) — An ordered array of equipment definitions. Units are created and wired in order.
- **`designCapacities`** (optional) — Normalized capacity data applied to supported equipment.
- **`equipmentDesign`** (optional) — Advanced grouped sizing metadata; deterministic fields are applied and all fields are preserved in result metadata.
- **`dataConnections`** (optional) — Historian/API/tag mappings preserved in result metadata for downstream automation.
- **`autoRun`** (optional, default `false`) — If `true`, the process is run immediately after building.
- **`allowUnresolvedInlets`** (optional, default `false`) — If `true`, a run accepts an inlet without a source and calculates only the connected part. See [Missing connections](#missing-connections).

### Fluid Definition

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
    "mixingRule": "classic",
    "multiPhaseCheck": true,
    "components": {
      "methane": 0.85,
      "ethane": 0.10,
      "propane": 0.05
    }
  }
}
```

**Parameters:**

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `model` | string | `"SRK"` | Thermodynamic model: `SRK`, `PR`, `CPA`, `GERG2008`, `PCSAFT`, `UMRPRU` |
| `temperature` | number | `288.15` | Temperature in Kelvin |
| `pressure` | number | `1.01325` | Pressure in bara |
| `mixingRule` | string | `"classic"` | Mixing rule name |
| `multiPhaseCheck` | boolean | `true` for a fluid with water and ethane, a heavier hydrocarbon, CO2 or H2S, and for any fluid with water when the flowsheet has a three-phase separator; else `false` | Look for a third phase, such as water next to gas and oil |
| `solidPhaseCheck` | string | — | Name of one component that may freeze as a pure solid: `"CO2"` for dry ice, `"water"` for ice |
| `forceSinglePhase` | string | — | Hold the fluid as one phase: `"gas"`, `"liquid"`, `"oil"` or `"aqueous"` |
| `components` | object | — | Map of component name to mole fraction |

Without the check a flash stops at two phases. A fluid with gas, oil and water then gets one liquid with the water dissolved in the oil, and the gas from a separator holds several times too much water. The builder therefore switches the check on for such fluids.

A three-phase separator always looks for an aqueous phase. With `multiPhaseCheck` off, the streams that feed it can report the same fluid as two phases, and enthalpy does not close over the separator. An explicit `false` is kept, and the result then carries a warning. A fluid passed in from Java or an API is never changed, so call `setMultiPhaseCheck(true)` on it first.

Set `forceSinglePhase` to `"aqueous"` for an amine solvent in a model without the amine reactions. The CO2 is chemically bound in the real solvent, but such a model flashes it out of the hot lean amine as free gas. The solvent then stays liquid through pumps, coolers, valves, splitters and the simple amine absorber and regenerator. Do not use it where gas really leaves the solvent, for example in a flash drum, because the drum then gives no gas.

These units flash freely again:

- a mixer (also the one inside a separator) where not every inlet with flow is held in the same phase,
- a distillation column tray,
- the acid gas outlet of `SimpleAmineRegenerator`.

In Java, call `fluid.setForceSinglePhase("AQUEOUS")` after the mixing rule is set, and `fluid.setForcePhaseTypes(false)` to let the fluid split again. The choice stays through `init(0)`, clones and flashes. It can not be combined with `solidPhaseCheck`.

### Multiple Named Fluids

Use the `fluids` map when different streams need different compositions:

```json
{
  "fluids": {
    "rich_gas": {
      "model": "SRK",
      "temperature": 298.15,
      "pressure": 50.0,
      "components": { "methane": 0.85, "ethane": 0.10, "propane": 0.05 }
    },
    "lean_gas": {
      "model": "SRK",
      "temperature": 298.15,
      "pressure": 50.0,
      "components": { "methane": 0.95, "ethane": 0.05 }
    }
  },
  "process": [
    { "type": "Stream", "name": "rich feed", "fluidRef": "rich_gas" },
    { "type": "Stream", "name": "lean feed", "fluidRef": "lean_gas" }
  ]
}
```

### Couple independent fluid loops with one exchanger

For a cascade refrigeration cycle, define each refrigerant in `fluids` and assign
its template to its own suction Stream using `fluidRef`. The complete
[ethane–propane cascade library case](https://github.com/equinor/neqsim-plugins/blob/a4893834e57c03fe91376952794bb1276e2dbf3d/plugins/neqsim/skills/neqsim/library/core/ethane-propane-cascade-refrigeration.json)
shows two closed loops in one process definition:

- `Ethane suction` references `ethane`; `Propane suction` references `propane`.
  Each fluid template specifies its own composition and EOS.
- `Cascade exchanger` has the ordered `inlets` array
  `["Ethane compressor", "Propane expansion"]` and a specified `UAvalue`.
  This is one two-stream exchanger, not a separate cooler and heater with manually matched duties.
- `Cascade exchanger.hx0` feeds the ethane expansion valve; the ethane
  evaporator then returns to `Ethane suction` through its own Recycle.
  `Cascade exchanger.hx1` returns to `Propane suction` through a different
  Recycle. The two circuits exchange heat, not refrigerant.

Submit the complete case to `validateInput` and `runProcess` (or select
`ethane-propane-cascade-refrigeration` in the plugin process library).
Check convergence, the quality gate, both compressor suction vapour fractions,
and the signed enthalpy-rate changes of both exchanger streams in the same
units; their sum should be close to zero. Do not treat a passed quality gate as
proof of equipment sizing or a design guarantee.

The [upstream plugin distribution CI](https://github.com/equinor/neqsim-plugins/actions/runs/52400026724/job/162085815511)
ran this shipped case with success, a passed quality gate and valid input on
the 4.0.0-alpha.1 runner. This is a synthetic steady-state demonstration with
fixed circulation rates, compressor efficiencies and exchanger UA, not a
validated refrigeration equipment design or an automatic capacity-sizing study.

### Native refrigeration systems and an ethane–propane cascade

Use `RefrigerationSystem` when the study specifies refrigeration duty and
temperature levels rather than a detailed material-loop flowsheet. Each native
system has one refrigerant and its recommended EOS; link the condenser of the
cold circuit to a load on the warmer circuit. The following one MW duty
example is covered by the core and MCP process JSON tests. The two circuits
belong to one process definition, but exchange only heat, not refrigerant.

```json
{
  "process": [
    {"type": "RefrigerationSystem", "name": "cold", "properties": {
      "refrigerant": "ethane", "condensingTemperature_C": -10.0, "isentropicEfficiency": 0.75,
      "levels": [{"name": "cold level", "evaporatingTemperature_C": -65.0, "superheat_K": 3.0,
                  "loads": [{"name": "process duty", "duty_kW": 1000.0, "processOutletTemperature_C": -60.0}]}]}},
    {"type": "RefrigerationSystem", "name": "warm", "properties": {
      "refrigerant": "propane", "isentropicEfficiency": 0.78,
      "condenserCoolingMedium": {"supplyTemperature_C": 25.0, "returnTemperature_C": 32.0, "approach_K": 3.0},
      "levels": [{"name": "warm level", "evaporatingTemperature_C": -15.0,
                  "loads": [{"cascadeCondenserOf": "cold"}]}]}}
  ],
  "autoRun": true
}
```

- A refrigeration-only process does not need an unrelated default fluid.
  All refrigeration units must have their own `refrigerant`, condenser
  temperature (or cooling-medium basis), and nonempty level list.
- Put the cold system before the warm system. A live load can be
  `{"cascadeCondenserOf": "cold"}` or `{"cooler": "process cooler"}`, referencing
  a preceding native refrigeration system or Heater/Cooler respectively.
  Each complete live duty may be assigned only once. A fixed load has
  `name`, `duty_kW` and optional `processOutletTemperature_C`. An empty
  `loads` list is an economizer level, not a missing input.
- Optional configuration includes `subcooling_K`, `condenserPressureDrop_bar`,
  `driverEfficiency` (fraction), `economizerType` (`FLASH_TANK` or `NONE`),
  `interstageCooling` (`NONE` or `FLASH_INTERCOOLER`) and `minimumApproach_K`.
  A level can specify `superheat_K`, `suctionPressureDrop_bar`, its own
  `isentropicEfficiency` and `approachToProcess_K` to follow live loads.
  The cooling-medium heat capacity defaults to 4186 J/(kg K) and can be
  specified as `heatCapacity_J_per_kg_K`.
- In each named unit report, read `results` (COP, shaft/electrical power in kW,
  refrigeration and condenser duties in kW, circulating refrigerant in kg/h),
  `levels`, `compressorStages` and `condenserOutlet` (pressure in bara,
  enthalpy in kJ/kg). Verify that the warm refrigeration duty equals the cold
  condenser duty, and final heat rejection equals the original process duty
  plus both shaft powers. Overall shaft COP is the cold process duty divided
  by the sum of shaft powers, not the product of the individual COPs. Use
  the state points for pressure–enthalpy plots; never mix enthalpy reference
  states between refrigerants.
- The canonical process export preserves load references rather than
  substituting their solved duties. JSON replays native standard load
  types and recommended refrigerant EOSs, not arbitrary custom Java load
  implementations or custom refrigerant property models.

This is a steady-state native cycle and heat-load screening model, not a
material-stream network or detailed exchanger/compressor design. Check the
native warnings and energy balance; use the separate material-loop example
above where explicit stream ports, exchanger geometry or recycles are
needed. The native example requires a runtime containing this implementation.

### Change the equation of state at a process boundary

Use one `StreamTransition` between an upstream stream and the first unit in the receiving area. Set `fluidRef` to the receiving fluid in `fluids`. Include all flowing inlet components in that template. Additional components such as TEG can start at zero. The transition copies the component molar flows at inlet temperature and pressure and flashes with the receiving model. Phase count and calculated enthalpy can change. Route any resulting liquid to the appropriate separator outlet.

```json
{
  "fluid": {"model": "SRK", "mixingRule": "classic", "temperature": 308.15, "pressure": 50,
            "components": {"methane": 0.999, "water": 0.001}},
  "fluids": {"glycol": {"model": "CPA", "mixingRule": "CLASSIC_TX_CPA", "multiPhaseCheck": true,
                        "components": {"TEG": 0, "water": 0, "methane": 1}}},
  "process": [
    {"type": "Stream", "name": "Wet gas", "properties": {"flowRate": [1000, "kg/hr"]}},
    {"type": "StreamTransition", "name": "CPA boundary", "inlet": "Wet gas", "fluidRef": "glycol"},
    {"type": "Separator", "name": "Contactor inlet scrubber", "inlet": "CPA boundary.out"}
  ]
}
```

Pass this JSON to MCP `validateInput` and `runProcess`. Preflight checks the receiving template and component mapping for a directly declared feed. For upstream equipment outlets, external fluid files and recycle streams, the transition checks actual component flows before updating the receiving stream. The boundary report gives both models, phase counts and the total mass-flow difference in kg/h. A missing destination component with nonzero flow causes an error. For existing Java applications the three-argument constructor retains the historical projection behavior and logs any dropped flow. Select strict mapping with `setRequireAllComponents(true)`.

### Equipment Definitions

Each entry in the `process` array defines one equipment unit:

```json
{
  "type": "Separator",
  "name": "HP Sep",
  "inlet": "feed",
  "properties": {
    "internalDiameter": 2.0
  }
}
```

**Fields:**

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `type` | string | Yes | Equipment type name (matches `EquipmentFactory` types) |
| `name` | string | No | Unique name (auto-generated if omitted) |
| `tagName` | string | No | Process or instrument tag name preserved by JSON export/import |
| `inlet` | string | No | Stream reference for inlet (see Stream Wiring below) |
| `fluidRef` | string | No | Named fluid for a feed stream or required receiving fluid for a StreamTransition |
| `properties` | object | No | Property setters applied via reflection |

### Supported Equipment Types

Any type registered in `EquipmentFactory` is supported, including:

`Stream`, `Separator`, `ThreePhaseSeparator`, `Compressor`, `Expander`, `Pump`, `Heater`, `Cooler`, `HeatExchanger`, `Mixer`, `Splitter`, `ThrottlingValve` (`Valve`), `SafetyValve`, `Recycle`, `Adjuster`, `Tank`, `Flare`, `Ejector`, and more.

### Recycle loops

Give the return stream a start value as a `Stream`, and close the loop with a `Recycle` whose `outlet` is that stream.

A closed loop that loses material in every pass, such as glycol that leaves with the dry gas, needs a makeup stream.
Without one, the only steady state is an empty loop. The solver then converges and `isSuccess()` is true. The result
holds a warning that names the recycle and the flow its return stream started with. The same warning appears for a
return that is dry by design, for example a scrubber without liquid.

### Multistream exchangers

Order the exchanger feeds in an `inlets` array. `E.hx0`, `E.hx1`, and
`E.hx2` select the corresponding side outlets of a three-stream unit named
`E`. Indices start at zero. A two-stream `HeatExchanger` takes exactly two
inlets. `MultiStreamHeatExchanger`, `MultiStreamHeatExchanger2`, and
`LNGHeatExchanger` accept additional sides. For the latter two types,
`streamSpecs` can set the roles and fixed outlet temperatures in inlet order.
For example, this configuration specifies a 65 °C outlet for the second
cold stream and a 5 K approach.

```json
{
  "name": "E",
  "type": "MultiStreamHeatExchanger2",
  "inlets": ["Hot", "Cold A", "Cold B"],
  "properties": {
    "temperatureApproach": 5.0,
    "streamSpecs": [
      {"role": "hot"},
      {"role": "cold"},
      {"role": "cold", "outletTemperatureC": 65.0}
    ]
  }
}
```

### Property Setting

Properties are applied via reflection using setter methods. Two formats are supported:

**Simple value** — calls `setPropertyName(double)`, `setPropertyName(String)`, or `setPropertyName(boolean)`:

```json
"properties": {
  "outletPressure": 80.0,
  "isentropicEfficiency": 0.75,
  "usePolytropicCalc": true
}
```

**Value with unit** — calls `setPropertyName(double, String)`:

```json
"properties": {
  "flowRate": [50000.0, "kg/hr"],
  "outletPressure": [80.0, "bara"]
}
```

**Efficiency** is a fraction above 0 and at most 1. A percentage such as `75` on a `Pump`, `Compressor` or
`Expander` stops the build with the error `INVALID_EFFICIENCY`. A `Pump` with more than 1 vol% gas at the inlet runs,
but gives a warning.

**Flow rate** of a `Stream` is zero or positive. A negative value stops the build with the error `NEGATIVE_FLOW_RATE`.

**Pump suction:** every `Pump` with liquid at the inlet is screened. When the available NPSH is less than 1.3 times
(`NPSHMargin`) the required NPSH, or when the margin is unknown, the reply has a warning with the values and
`runProcess` gives the quality gate `warning`. The height of the vessel is not in the model, so a pump on boiling liquid
from a separator gives this warning until `suctionLiquidHeight` (m) is given. `suctionLinePressureDrop` (bar) is
subtracted. The two values are only used for the suction head, not for the pump power. Without an NPSH curve the required
value is a coarse estimate from the flow, and the message says so. The code is `PUMP_NPSH_MARGIN`, or `PUMP_CAVITATION`
when `checkNPSH` is `true`.

### Compressor Driver Limits

Compressor `properties` may include a nested `driver` object. It is imported into
`CompressorDriver` and exported back from `ProcessSystem.toJson()`, so web clients can preserve
driver capacity constraints and speed-dependent maximum power curves.

```json
"properties": {
  "outletPressure": [120.0, "bara"],
  "speed": 6000.0,
  "driver": {
    "type": "GAS_TURBINE",
    "ratedPower": 40500.0,
    "ratedSpeed": 7383.0,
    "maxPowerSpeedCurve": {
      "speeds": [4922.0, 6000.0, 7383.0],
      "powers": [21.8, 32.0, 44.4],
      "powerUnit": "MW"
    }
  }
}
```

For polynomial curves, use `maxPowerCurveCoefficients` with three coefficients `[a, b, c]`.
Power is stored internally in kW; tabular input accepts `kW`, `MW`, or `W`.

### Safety valves

A `SafetyValve` with `pressureSpec` (set pressure in bara) is closed in steady state as long as its inlet
pressure is below the set pressure. It then takes nothing from its inlet stream, so connect it to a stream
that also feeds other equipment:

<!-- safety-valve-example -->
```json
{
  "fluid": {"model": "SRK", "temperature": 288.15, "pressure": 18.0, "mixingRule": "classic",
            "components": {"ethane": 0.5, "propane": 0.5}},
  "process": [
    {"type": "Stream", "name": "feed", "properties": {"flowRate": [10000.0, "kg/hr"]}},
    {"type": "Separator", "name": "V-100", "inlet": "feed",
     "properties": {"internalDiameter": 1.2, "separatorLength": 4.0}},
    {"type": "SafetyValve", "name": "PSV-100", "inlet": "V-100.gasOut",
     "properties": {"pressureSpec": 25.0, "reliefSizing": {"backPressure_bara": 2.0, "cases": [
       {"type": "fire", "vessel": "V-100"},
       {"type": "blockedOutlet", "reliefRate_kg_h": 10000.0}]}}},
    {"type": "Heater", "name": "E-100", "inlet": "V-100.gasOut", "properties": {"outTemperature": [30.0, "C"]}},
    {"type": "ThrottlingValve", "name": "LV-100", "inlet": "V-100.liquidOut",
     "properties": {"outletPressure": [5.0, "bara"]}}
  ]
}
```

`reliefSizing` is optional. It sizes the orifice for every case and selects the API 526 orifice of the largest:

| Case `type` | Fields | Relief rate |
|---|---|---|
| `fire` | `vessel` (a separator with liquid) or `wettedArea_m2`; `drainageAndFirefighting` | API 521 heat input to the wetted area / latent heat |
| `blockedOutlet` | `reliefRate_kg_h` | The given rate, or the flow of the inlet stream |
| `thermalExpansion` | `heatInput_kW` | Expansion coefficient x heat input / heat capacity of the liquid at the inlet |

Every case also takes `name` and `relievingTemperature_C`. Without a temperature, a blocked outlet uses
isentropic compression from the operating pressure. The relieving pressure is the set pressure plus 21 % of
the gauge set pressure for a fire and 10 % for the other cases. `maximumAllowableWorkingPressure_bara` is the
set pressure when it is not given, and `backPressure_bara` is 1.01325.

In this example the fire case needs 221 mm2 and the blocked outlet 399 mm2, so the orifice is H (506 mm2).
The results are in `designReport`, in the equipment list and, with `includeOperatingReport`, in
`operatingReport.equipment`. If one case cannot be calculated, no orifice is selected and the warning
`SAFETY_VALVE` gives the reason. The same warning comes when the valve is open at the operating pressure, or
when its inlet stream goes nowhere else, because such a stream can be a relief load. An unknown field in `reliefSizing` is the error `INVALID_RELIEF_SIZING`.

Set `"closedBelowSetPressure": false` when the inlet stream is a relief load that always passes the valve.
The sizing is a screening and does not replace a relief study.

### Visualization and DEXPI Export

The JSON builder creates the simulation model; visualization is done from the resulting
`ProcessSystem`. The same JSON can be rendered as Graphviz/PFD output or exported as DEXPI XML for
P&ID-oriented tools.

```java
SimulationResult result = ProcessSystem.fromJsonAndRun(jsonString);
if (!result.isSuccess()) {
  throw new IllegalStateException(result.toJson());
}

ProcessSystem process = result.getProcessSystem();

// Lightweight topology/PFD visualization as Graphviz DOT text.
String dot = process.toDOT();

// DEXPI XML suitable for DEXPI/P&ID viewers or downstream exchange.
ByteArrayOutputStream dexpiXml = new ByteArrayOutputStream();
DexpiXmlWriter.write(process, dexpiXml);
String dexpi = new String(dexpiXml.toByteArray(), StandardCharsets.UTF_8);
```

For file outputs, use `process.createDiagramExporter().exportDOT(...)`, `exportSVG(...)`,
`exportPNG(...)`, or `exportPDF(...)`. SVG, PNG, and PDF export require Graphviz `dot` on the
server path. DEXPI export uses NeqSim's built-in layout engine and does not require Graphviz.

For a multi-area `ProcessModel`, you can plot either a single common DOT graph or one DOT file per
contained `ProcessSystem` area. The common DOT uses Graphviz clusters for the areas and draws
cross-area edges when the areas share live stream objects. JSON round-trips preserve those links
through `interAreaLinks`, so a rebuilt `ProcessModel` can still show the process-system boundary
connections in the common DOT.

```java
ProcessModel plant = ProcessModel.fromJsonAndRun(modelJsonString);

// One common plant-wide DOT graph.
String commonDot = plant.toDOT();
plant.exportToGraphviz("plant.dot");

// One detailed DOT file per area: separation.dot, compression.dot, etc.
Map<String, Path> areaDotFiles = plant.exportAreaDOT(Paths.get("plant-diagrams"));
```

See [Process Flow Diagram Export](../process/processmodel/diagram_export.md) for diagram styling
options and [DEXPI P&ID Import, Export and Visualization](dexpi-reader.md) for DEXPI import/export
details.

---

### Distillation column pressures and outlets

This process fragment connects both products of a `DistillationColumn` to coolers.
Define `feed` upstream. Plain `topPressure` and `bottomPressure` numbers are in
bara; pairs carry their own pressure units. Here the bottom pressure is 3.5 bara.

```json
[
  {"type":"DistillationColumn","name":"stab","inlet":"feed",
   "properties":{"numberOfTrays":8,"feedTray":4,"hasCondenser":true,"hasReboiler":true,
                 "refluxRatio":0.5,"topPressure":[3,"bara"],"bottomPressure":[350,"kPa"]}},
  {"type":"Cooler","name":"gas","inlet":"stab.gasOut"},
  {"type":"Cooler","name":"oil","inlet":"stab.liquidOut"}
]
```

`gasOut` is the overhead and `liquidOut` the bottoms. If a port appears unresolved
on older builds such as 3.32.0, try plain pressures in bara. Current builds report
`INVALID_COLUMN_PRESSURE` with the column and property for invalid pressure inputs.

The report of a column has `reboilerDuty_kW`, `condenserDuty_kW` (negative for cooling), `reboilerTemperature_C`,
`condenserTemperature_C`, the given ratios, and the solver with its status. Studies can read
`stab.reboilerDuty` and `stab.condenserDuty`. A partial condenser has one free choice: with `refluxRatio`, a
`condenserTemperature` is not used, and the reply has a warning.

## 2. Stream Wiring API

### Dot-Notation References

The `inlet` field on each equipment definition uses dot-notation to specify which outlet port of an upstream unit to connect:

| Reference | Resolves To |
|-----------|-------------|
| `"feed"` | The stream named `"feed"` (direct stream reference), or the default outlet of unit `"feed"` |
| `"HP Sep.gasOut"` | `HPSep.getGasOutStream()` |
| `"HP Sep.liquidOut"` | `HPSep.getLiquidOutStream()` |
| `"HP Sep.oilOut"` | `HPSep.getOilOutStream()` |
| `"HP Sep.waterOut"` | `HPSep.getWaterOutStream()` |
| `"Comp.outlet"` | `Comp.getOutletStream()` |

Port aliases are case-insensitive: `gasOut`, `gas`, `liquidOut`, `liquid`, `oilOut`, `oil`, `waterOut`, `water`, `outlet`.

For a three-phase separator, `waterOut` is initialized when the feed is connected.
After a JSON round trip, consumers of that port share one stream. Connecting
multiple consumers does not divide the flow; use a splitter for physical branches.
Additional aliases accepted by the builder include `out`, `outStream`, `gasOutStream`,
`liquidOutStream`, `split0`, `split1`, `splitStream_0`, `splitStream_1`, `outlet0`, `outlet1`,
`hx0`, and `hx1`. `outletN` selects an outlet by its zero-based number.

Other outlets are named after their getter: `getPermeateStream` gives `mem.permeate`,
`getRetentateStream` gives `mem.retentate` and `getAcidGasOutStream` gives `reg.acidGasOut`.

A water `Electrolyzer` exposes hydrogen as its default outlet, with aliases
`hydrogen`, `hydrogenOut` and `hydrogenOutStream`. Use `oxygen`, `oxygenOut`
or `oxygenOutStream` for the separate oxygen product. With positional ports,
`outlet0` is hydrogen and `outlet1` is oxygen. In power-driven mode the water
inlet is the consumed-water demand, not a residual-water product.

With `includeOperatingReport` enabled, the equipment entry reports
`stackPower_kW`, `hydrogenFlow_kg_h`, `oxygenFlow_kg_h` and, for positive
hydrogen production, `specificEnergy_kWh_per_kg_H2` (stack electricity per mass
of hydrogen, excluding balance-of-plant energy). Both products have separate
stream entries, `<unit>.outlet` and `<unit>.oxygenOut`.

A port that the unit does not have stops the build with `UNKNOWN_OUTLET_PORT`, and the message
lists the ports of that unit. A two-phase `Separator` has no `oilOut` or `waterOut`; use
`liquidOut`. Only a reference without a port, or with `outlet`, `out` or `outStream`, gives the
first outlet of a unit that has several. NeqSim 3.32.0 and older return the first outlet for an
unknown port, so `sep.oilOut` on a two-phase separator is the gas there.

### Missing connections

An inlet that names no unit of the flowsheet, for example because of a misspelled name, stops a run with
`UNRESOLVED_INLET`. There is one error for each missing inlet, also for the units after a disconnected unit,
and the error names the unit. Nothing is calculated, because a unit without its feed would be removed and a
`Mixer` without one of its feeds would run with too little flow. `getProcessSystem()` still returns the connected
part, not run.

`ProcessSystem.fromJson` without `autoRun` only builds. It reports the same inlets as warnings, so that code can
complete the flowsheet with `wireStream`.

An importer of incomplete models can set `allowUnresolvedInlets` to `true`. The connected part is then run, and
each missing inlet is a warning. Do not use the results as those of the whole plant. The MCP tool `runProcess`
refuses such a flowsheet also with this field.

### Number of feeds

`Mixer`, `Manifold`, separators, tanks, columns and exchangers accept several feeds in `inlets`.
Units with one inlet, such as `Cooler`, `Compressor`, `ThrottlingValve`, `Pump` and the pipes,
stop the build with `TOO_MANY_INLETS`. Add a `Mixer` in front of them, so that the pressure and
temperature of the mixing point are visible. NeqSim 3.32.0 and older keep only the last feed.

An `Ejector` needs exactly two `inlets`: the motive stream first, the suction stream second.
`SimpleTEGAbsorber` and `SimpleAmineAbsorber` need exactly two `inlets`: gas first, lean solvent
second. Use `gasOut` for the treated gas and `liquidOut` for the rich solvent.
`SimpleAmineRegenerator` takes the rich amine as `inlet` and has the ports `leanAmineOut` and
`acidGasOut`.

### Programmatic Wiring on ProcessSystem

After building a `ProcessSystem`, you can also wire streams programmatically:

```java
// Resolve a stream reference
StreamInterface gasStream = process.resolveStreamReference("HP Sep.gasOut");

// Wire a stream to a target unit
boolean success = process.wireStream("Compressor-1", "HP Sep.gasOut");
```

From Python via JPype:

```python
from neqsim import jneqsim

process = jneqsim.process.processmodel.ProcessSystem.fromJson(json_string).getProcessSystem()
gas = process.resolveStreamReference("HP Sep.gasOut")
process.wireStream("Compressor-1", "HP Sep.gasOut")
```

---

## 3. Structured Error Responses

All build and run operations return a `SimulationResult` with a well-defined JSON structure.

### Success Response

```json
{
  "status": "success",
  "processSystemName": "json-process",
  "report": { ... },
  "metadata": {
    "equipmentDesign": { ... },
    "dataConnections": { ... },
    "designDataApplied": { ... }
  },
  "warnings": [
    "Property outletPressure not found on Stream (tried setOutletPressure)"
  ]
}
```

`metadata` is present only when the request included advisory sections such as `equipmentDesign`,
`dataConnections`, `designCapacities`, or caller-supplied `metadata`.

### Error Response

```json
{
  "status": "error",
  "errors": [
    {
      "code": "STREAM_NOT_FOUND",
      "message": "Inlet reference 'HP Sep' not found for unit 'Compressor-1'",
      "unit": "Compressor-1",
      "remediation": "Ensure the referenced unit exists and was defined before this unit"
    }
  ],
  "warnings": []
}
```

### Error Codes

| Code | Meaning |
|------|---------|
| `JSON_PARSE_ERROR` | Input is null, empty, or malformed JSON |
| `MISSING_PROCESS` | JSON has no `process` array |
| `MISSING_TYPE` | A unit definition has no `type` field |
| `UNKNOWN_MODEL` | Unrecognized thermodynamic model name |
| `FLUID_ERROR` | Error creating a fluid (bad component, invalid parameters) |
| `NO_FLUID` | Stream has no fluid defined and no default fluid exists |
| `FLUID_NOT_FOUND` | `fluidRef` refers to a fluid name that does not exist |
| `STREAM_NOT_FOUND` | `inlet` refers to an unknown unit or port |
| `UNIT_ERROR` | Equipment creation or wiring failed |
| `SIMULATION_ERROR` | Process ran but threw an exception |
| `VALIDATION_*` | Validation issues from `validateSetup()` |
| `SESSION_NOT_FOUND` | Session ID not found or expired |
| `MAX_SESSIONS` | Maximum concurrent session limit reached |

### Java API

```java
// Build only
SimulationResult result = ProcessSystem.fromJson(jsonString);
if (result.isSuccess()) {
    ProcessSystem process = result.getProcessSystem();
    com.google.gson.JsonObject buildMetadata = result.getMetadata();
}

// Build and run
SimulationResult result = ProcessSystem.fromJsonAndRun(jsonString);
String reportJson = result.getReportJson();

// Validate and report
ProcessSystem process = ...;
SimulationResult validation = process.validateAndReport();

// Run and report
SimulationResult runResult = process.runAndReport();
String fullJson = runResult.toJson();  // Ready for HTTP response
```

---

## 4. Session Management

`ProcessSimulationSession` provides multi-user isolation for web services where each request or user gets their own `ProcessSystem` instance.

### Core Concepts

- **Templates** — Pre-built `ProcessSystem` objects registered by name. Creating a session from a template deep-copies it so each session is independent.
- **Sessions** — Isolated `ProcessSystem` instances identified by UUID. Each session has its own state and can be modified and run independently.
- **Expiry** — Sessions are automatically cleaned up after a configurable timeout (default 30 minutes).
- **Concurrency** — Thread-safe with `ConcurrentHashMap` backing and configurable maximum session count (default 100).

### Java Usage

```java
// Create session manager
ProcessSimulationSession manager = new ProcessSimulationSession();

// Register a template
ProcessSystem template = buildGasProcessingProcess();
template.run();
manager.registerTemplate("gas_processing", template);

// Create a user session from the template
String sessionId = manager.createSession("gas_processing");

// Get the session and modify it
ProcessSystem userProcess = manager.getSession(sessionId);
// ... modify parameters ...

// Run and get results
SimulationResult result = manager.runSession(sessionId);

// Clean up
manager.destroySession(sessionId);

// Shut down (destroys all sessions, stops cleanup thread)
manager.shutdown();
```

### JSON-Based Session Creation

```java
// Create a session directly from JSON
SimulationResult createResult = manager.createSessionFromJson(jsonDefinition);
if (createResult.isSuccess()) {
    // Session ID is in the first warning entry
    String sessionInfo = createResult.getWarnings().get(0);  // "sessionId:uuid-value"
    String sessionId = sessionInfo.substring("sessionId:".length());

    // Run the session
    SimulationResult runResult = manager.runSession(sessionId);
}
```

### Custom Configuration

```java
// Custom timeout (60 min) and max sessions (200)
ProcessSimulationSession manager = new ProcessSimulationSession(60, 200);

// Modify at runtime
manager.setMaxSessions(500);

// Manual cleanup
int removed = manager.cleanupExpiredSessions();

// Session info
int active = manager.getActiveSessionCount();
Map<String, String> info = manager.getSessionInfo();
```

---

## 5. Python Integration Examples

### Basic: Build and Run from JSON

```python
from neqsim import jneqsim

ProcessSystem = jneqsim.process.processmodel.ProcessSystem

json_def = '''{
  "fluid": {
    "model": "SRK",
    "temperature": 298.15,
    "pressure": 50.0,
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
      "name": "Gas Compressor",
      "inlet": "HP Sep.gasOut",
      "properties": { "outletPressure": 80.0 }
    }
  ],
  "autoRun": true
}'''

result = ProcessSystem.fromJsonAndRun(json_def)

if result.isSuccess():
    print("Simulation succeeded")
    print(result.getReportJson())
else:
    for err in result.getErrors():
        print(f"[{err.getCode()}] {err.getMessage()}")
        print(f"  Fix: {err.getRemediation()}")
```

### Session Management from Python

```python
from neqsim import jneqsim

SessionManager = jneqsim.process.processmodel.ProcessSimulationSession

manager = SessionManager()

# Create session from JSON
create_result = manager.createSessionFromJson(json_def)
if create_result.isSuccess():
    session_info = str(create_result.getWarnings().get(0))
    session_id = session_info.split(":", 1)[1]

    # Modify parameters
    process = manager.getSession(session_id)
    feed = process.getUnit("feed")
    feed.setFlowRate(60000.0, "kg/hr")

    # Re-run
    run_result = manager.runSession(session_id)
    print(run_result.toJson())

    # Clean up
    manager.destroySession(session_id)

manager.shutdown()
```

### Validate Before Running

```python
result = ProcessSystem.fromJson(json_def)
if result.isSuccess():
    process = result.getProcessSystem()
    validation = process.validateAndReport()
    if validation.isSuccess():
        run_result = process.runAndReport()
        print(run_result.toJson())
    else:
        print("Validation failed:")
        print(validation.toJson())
```

---

## 6. Complete Example: Gas Processing Plant

```json
{
  "fluid": {
    "model": "SRK",
    "temperature": 323.15,
    "pressure": 65.0,
    "mixingRule": "classic",
    "components": {
      "nitrogen": 0.01,
      "CO2": 0.02,
      "methane": 0.80,
      "ethane": 0.08,
      "propane": 0.05,
      "n-butane": 0.02,
      "n-pentane": 0.01,
      "n-hexane": 0.005,
      "n-heptane": 0.005
    }
  },
  "process": [
    {
      "type": "Stream",
      "name": "well stream",
      "properties": {
        "flowRate": [75000.0, "kg/hr"]
      }
    },
    {
      "type": "Cooler",
      "name": "inlet cooler",
      "inlet": "well stream",
      "properties": {
        "outTemperature": [303.15]
      }
    },
    {
      "type": "ThreePhaseSeparator",
      "name": "inlet separator",
      "inlet": "inlet cooler.outlet"
    },
    {
      "type": "Compressor",
      "name": "1st stage compressor",
      "inlet": "inlet separator.gasOut",
      "properties": {
        "outletPressure": 100.0,
        "isentropicEfficiency": 0.78
      }
    },
    {
      "type": "Cooler",
      "name": "aftercooler",
      "inlet": "1st stage compressor.outlet",
      "properties": {
        "outTemperature": [308.15]
      }
    },
    {
      "type": "Separator",
      "name": "scrubber",
      "inlet": "aftercooler.outlet"
    }
  ],
  "autoRun": true
}
```

---

## Related Documentation

- [AI Validation Framework](ai_validation_framework.md) — Structured validation with remediation hints
- [External Optimizer Integration](EXTERNAL_OPTIMIZER_INTEGRATION.md) — Python/SciPy optimization with NeqSim
- [Python Extension Patterns](../development/python_extension_patterns.md) — JPype integration patterns
- [Process Simulation](../simulation/) — Advanced simulation techniques

### Download the complete process report through MCP

Set `"includeFullReport": true` at the top level of the definition passed to
`runProcess`. This works for single systems and multi-area models. A successful
export places `fullReport` at the top level of the tool response. Base64-decode
`fullReport.content` and save it as `fullReport.fileName`. Extract the ZIP and
open `index.html` locally, or read `report.json` for the original equipment
values, units, phase compositions, model definition and available diagnostic
and design evidence. The archive uses the final result from the same execution.

Check `fullReport.status` before decoding. `AVAILABLE` means the archive was
created. `UNAVAILABLE` includes the reason. Validation errors can prevent a run
from producing a report. A simulation's quality gate and its individual balance
or capacity checks can disagree. The archive retains those findings. The MCP
response guard gives requested report and drawing artifacts priority over
optional inline fields. If an archive itself exceeds the configured response
budget, `truncation.omitted` identifies it. Request it on its own or increase
the server's `neqsim.mcp.maxResponseBytes` setting.

Set `"includeEquipmentList": true` for a professional equipment register in the
same `fullReport` ZIP. The archive includes a printable A3 HTML equipment report,
an Excel workbook, and the matching equipment JSON. The register uses the solved
system or areas to estimate size, dry weight, purchased and installed cost.
Read the basis, bulk valves and holds before using totals. Its default cost
basis for this JSON route is assumed Norway offshore (factor 1.30), USD,
CEPCI 810 (2025), class 5, with SIZED vessels, NORSOK P-002 pressure screening
and a design flow factor of 1.10. Override the cost basis for other locations.
Missing heater/cooler utility data require area review. GasTurbine packages
need separate pricing. Cost exclusions never suppress process balance failures.
Model a physical item once for
estimating. With optional `equipmentListOptions`, use `projectName`, a `tags`
map from equipment names to project tags, and an `excludeUnits` map from exact
names to written reasons (such as the second simulated side of one exchanger).
Exclusions are recorded in the estimate basis. Names apply across areas.
An excluded physical item is outside the priced subtotal until separately sized.

For a physical packed tower represented by equilibrium separators, supply
`equipmentListOptions.packedColumns`. Each entry requires `name`, `tag`, a
bottom-to-top `stages` array of exact two-phase Separator names in one area,
`packingPreset` (registered metal packing), `hetpM` (m per equilibrium stage),
`designFloodFraction` (between 0 and 1), `endAllowanceM` (combined upper and
lower tangent allowance, m), and `designFlowFactor` (at least 1). For example,
three stages with an assumed HETP of 0.60 m and 2.0 m of end allowance give
1.80 m of packing and 3.80 m tangent length. The engineer specifies the scope
and HETP for the actual service. Assign each member stage to one physical tower
only. The report includes one shell, one set of packing and one purchase price.
Its structured `packedColumnDesign` lists the governing stage, flood percentage,
bed pressure drop, wetting check, shell sizing pressure and input assumptions.
See [Equipment list for cost estimation](../process/equipment_list_cost_estimation.md#packed-absorbers-from-equilibrium-stages).

## Preparing a single-area dynamic model

Add these optional fields beside `processJson` in `runDynamic` (use actual valve names):

```json
{
  "duration_seconds": 60,
  "timeStep_seconds": 1,
  "dynamicPreparation": {
    "autoSize": true, "vesselBasis": "AUTO", "designFlowFactor": 1.1,
    "valveOpeningPercent": 60, "levelFraction": 0.3,
    "residenceTime_seconds": 180, "proposeControls": true
  },
  "events": [
    {"time_seconds": 30, "unit": "XV", "action": "close"},
    {"time_seconds": 20, "unit": "PCV", "property": "percentValveOpening",
     "value": 0, "rampSeconds": 5}
  ]
}
```

Run a no-disturbance case first. Review `data.dynamicPreparation.sizes`, `warnings`
and `processJson`. Reuse that definition **without** `dynamicPreparation` to replay
the rebuilt, steady-validated process. Existing dimensions, Cv, speed, mode and
control philosophy take precedence. AUTO calls native separator and valve sizing
at the solved design point. The factor defaults to 1.10 and the opening to 60%
(100% for ESD). These are sizing targets, not measured steady openings. Optional
residence time is subject to mechanical minima; level is a fraction in (0,1).
Use `vesselBasis: "SIZED"` without a residence target for equipment-list dimensions
generated from the same case. This does not import an edited workbook.

For chartless compressors autoSize selects `QUASI_STEADY` if no mode was given.
It checks the current speed first, then 1,000 through 30,000 rpm in 1,000 rpm
increments against the native impeller checks at solved head and flow. No feasible
candidate means retaining the original speed with a warning. Confirm high-speed
machines and driver availability with a vendor; no speed map is synthesized.
`proposeControls` writes direct level and pressure loops for unambiguous flowing
separator outlets with a free control/throttling valve, reporting missing actuators.
Review gains, direction, dry outlets, interface levels, anti-surge and protective
functions separately. It does not infer trip settings or SIL.

For steady `runProcess`, root `autoSizing: {"enabled":true,"safetyFactor":1.2}`
instead requests general native sizing (including screening compressor maps).

A compressor is sized as centrifugal unless its `properties.compressorType` is `screw`, `reciprocating` or
`auto`. `autoSizing.equipment[]` then holds `compressorType`, `compressorTypeReason` and, for a screw or
reciprocating machine, `compressorDesign`, `packageWeight_kg` and the package dimensions. Such a machine gets no
performance map. The method and its limits are in the
[compressor guide](../process/CompressorMechanicalDesign.md#compressor-type).

A `Heater` or `Cooler` gets an area only when its utility side is given:

```json
{"type": "Cooler", "name": "E201", "inlet": "propane feed", "properties": {
  "outTemperature": [40.0, "C"],
  "utilitySupplyTemperature": [25.0, "C"], "utilityReturnTemperature": [35.0, "C"],
  "utilityOverallHeatTransferCoefficient": 800.0, "heatExchangerType": "SHELL_AND_TUBE"}}
```

`autoSizing.equipment[].thermalDesign` then holds the mean and smallest temperature
difference, F-correction, coefficient and its source, area, dimensions, dry weight and,
for shell-and-tube, the weight full of water. The coefficient is in W/(m2 K). Without a
utility the status is `NOT_CALCULATED`. A temperature cross gives the entry status
`failed`. Read `thermalDesign.warnings` before the area is used. The method and its
limits are in the [heat exchanger guide](../wiki/heat_exchanger_mechanical_design.md).

Root `equipmentDesign` applies supplied values, not automatic sizing:
`separatorSizing` (unitNames, innerDiameterM, tanTanLengthM), `valveSizingGroups`
(unitNames, installedCv, normalOpeningPercent), `compressorSizing` and
`coolerSizing` are arrays. Do not combine these design routes with dynamic autoSize.

Events split the grid at start/end and apply at accepted boundaries, before the
following interval. Ramps are sampled and held, so use a step shorter than the
ramp. Submit moves in order per valve, without overlap. Ordinary opening moves
set travel directly and take manual ownership of any PID. ESD valves accept only
a single close demand, using native trip stroke time; no reset or bypass.
There are limits of 1,000 events and 10,000 integration steps after splitting.
Plot `eventOpening_percent` and `vessels` against `data.time_seconds`. Vessel
`inventory_kg`, `pressure_bara`, `peakPressure_bara` and `netInflow_kg_s`
(negative native balance) are sample diagnostics, not substep peaks or proof of
integrated mass closure. A successful simulation is not safety qualification.

## Dynamic separation, anti-surge control and pressure protection

The [three-stage recompression example](https://github.com/equinor/neqsim/blob/master/examples/process-json/three-stage-recompression.json)
is an executable process definition for both `runProcess` and `runDynamic`. It separates
50,000 kg/h in three stages, returns heated stabiliser-flash overhead to LP compression,
and includes two compressor maps, aftercoolers, knockout vessels and recycle valves.
The maps are synthetic. The compressors use `QUASI_STEADY` mode. The separators
integrate inventory and the inlet ESD valve travels over its configured stroke time.
Other equipment uses its native NeqSim transient implementation, which may evaluate a
steady-state relation on each step.

Send the example itself to `runProcess`. With `includeOperatingReport` enabled, inspect
`data.operatingReport.streams` for pressure, temperature, mass and molar flow, overall
composition and phase fractions at each named material port. Count the export gas,
stabilised liquid and both knockout liquids as products when checking total and component
balances. The stabiliser overhead and anti-surge returns are internal streams.
The equipment section includes vessel geometry, liquid holdup and wetted area, cooler
duty and outlet temperature, valve Cv, Kv and travel, and compressor chart and surge
diagnostics. Travel utilization is opening divided by the configured maximum opening.
For a compressor with a map, `chartExtrapolated` is `true` when the suction flow is outside
the curves at the current speed, and `speedExtrapolated` when the speed is outside the speed
lines. Check both, because a speed far outside the map can still have a flow inside the
extended curves.

For a transient, pass the same object in `processJson`. This command creates the complete
`runDynamic` input from the example, including a five-second feed disturbance.

`data.dynamicCapabilities` reports each unit's declared capability. Gas-only
separators in `runDynamic` start at zero liquid level unless explicitly set.
For a standard `Separator`, direct Java calls also fill the whole vessel with gas
at transient initialization when gas is the only phase. Initialization warns and
discards a positive level without a liquid phase. The optional `prepareDryGasStartup()`
clears an unspecified level before instrumentation samples it. A completed run
can return `qualityGate.verdict: warning`: check `warnings` for non-finite
measurements, nonpositive pressure, pressure changes over 50% from the start,
liquid levels reaching 90% or falling from positive to zero, and explicitly
bounded automatic loops at a limit for more than half the steps. These are
screening flags, not design limits or proof of steady-state stability.

```sh
jq '{processJson: ., duration_seconds: 5, timeStep_seconds: 0.5,
     boundarySchedule: {stream: "Feed", time_seconds: [0, 3],
       pressure_bara: [60, 65]}}' \
  examples/process-json/three-stage-recompression.json > dynamic-request.json
```

Schedule `massFlow_kg_h` only for a feed without a valve after it. A valve decides
the flow from its opening and the pressures, so a scheduled flow has no effect there.
`data.boundarySchedule.actualMassFlow_kg_h` gives the flow in each step, and the reply
has a warning when it differs more than 1% from the schedule.

The schedule can also be a list with one object for each point, for example
`[{"stream": "Feed", "time_seconds": 0, "massFlow_kg_h": 60000}, {"time_seconds": 120, "massFlow_kg_h": 30000}]`.
Every point must give the same quantities. A block with a wrong JSON shape stops the run before the
steady-state solve with `INPUT_ERROR`, the field name and the right shape. A field that `runDynamic`
does not read gives a warning, and the quality gate becomes `warning`.

Without `controlPhilosophy`, pressure and level controllers are added on the separator
outlet valves. A valve without `percentValveOpening`, Cv or Kv is then sized for 50%
opening at the steady flow, so that the controller can act both ways. `data.controllers`
gives set point, measured value, output, Cv and valve opening (start, end, minimum,
maximum). A `ThreePhaseSeparator` gets a level controller on the oil valve and an interface controller
(`WLC-`) on the water valve, with the levels of the start as set points. There is a warning when a pressure ends more than 1% from its set point, a level
more than 0.05 of the vessel, or a valve is fully open for more than five samples in a row.

Each valve needs its own inlet stream. Use a `Splitter` for a control valve and a blowdown
valve on the same outlet. With a `blowdownValve` in `highPressureTrip`, the reply gives
`blowdownFlow_kg_h`, `blowdownPeakFlow_kg_h` and `blowdownMass_kg`.

Boundary values are linearly interpolated at integration boundaries, held over the next
interval, and held at the final value after the last knot. A trip is evaluated on the
sample grid. The example's 63 bara demand first registers at 2 s and its inlet
valve finishes closing at 4 s. Shorten the time step when studying response time.
`data.time_seconds` starts at zero and ends at the requested duration. The supplied
decimal values determine the integration intervals: 2.1 s at 0.3 s takes seven
steps, while 2.15 s at 0.3 s keeps a final 0.05 s step. `data.totalSteps` counts
integration intervals, not samples. The runner rejects a grid with more than
10,000 intervals or with timestamps that are not distinct at double precision.

### Declaring control loops

Place `controlPhilosophy` in the process definition. Its `description` records the intent
and its `loops` array defines the controllers installed for the study. For example,
this loop opens the recycle valve when suction flow approaches the surge curve.

```json
{
  "tag": "ASC-LP", "measurement": "surgeMargin", "source": "LP compressor",
  "actuator": "LP recycle valve", "setpoint": 0.1, "reverseActing": true,
  "kp": 30, "ti_seconds": 5, "minOutput": 0, "maxOutput": 100
}
```

A model with `antiSurgeSystems` does not need this loop, see
[anti-surge systems in a dynamic run](#anti-surge-systems-in-a-dynamic-run).

| Measurement | Source | Setpoint unit |
| --- | --- | --- |
| `pressure_bara`, `temperature_K`, `massFlow_kg_h` | Exact material port, e.g. `HP.gasOut` | bara, K, kg/h respectively |
| `levelFraction` | Separator name | Fraction of vessel level, for all liquid together |
| `oilLevel_m`, `oilLevelFraction` | `ThreePhaseSeparator` name | Height of the oil surface above the vessel bottom, in m or as a fraction |
| `interfaceLevel_m`, `interfaceLevelFraction` | `ThreePhaseSeparator` name | Height of the oil/water interface above the vessel bottom, in m or as a fraction |
| `surgeMargin` | Compressor with an active surge curve | Actual inlet volume flow divided by native surge flow, minus one |

The two fractions are the height divided by the largest liquid height: the diameter of a horizontal
vessel and the length of a vertical one. The gain `kp` is in percent opening per unit of the
measurement, so a loop in metres needs another gain than a loop on the fraction.

The actuator can be a throttling or control valve (opening in percent), a mapped
compressor (speed in rpm), or a cooler (utility valve in percent). For cooler actuation,
supply a `coolerDesign` object with `massFlow_kg_h`, `inlet_K`, `outlet_K` and
`coolant_K`. Optional paired `actuatorTime_seconds` and `thermalTime_seconds` set
the actuator and thermal responses. Set `td_seconds` for derivative action or use
`mode: "MANUAL"` and `manualOutput` for a fixed command. `data.transmitters` gives
measured values and `data.controllerOutput` gives the commanded outputs. The first
command sample is null because the first controller scan follows initialization.
Use `controlPhilosophy.recordEquipment` with a list of equipment names or `["*"]`
to record native equipment states for every unit on the time grid.

For a steady-state calculator-driven split, declare a `Calculator` with
`properties.calculationType` set to `antiSurge`, one compressor in `calculatorInputs`
and the two-outlet splitter in `calculatorOutput`. Route the second outlet to the
recycle branch. The operating report exposes the requested flow and unit when the
calculator has set a flow target. Select a single controller for each final element.

### Anti-surge systems in a dynamic run

In `runDynamic` each stage of an `antiSurgeSystems` block gets an `AntiSurgeController`. When the surge margin falls
below the set point, the controller opens the recycle valve:

- **Set point:** `recycleDesign.controlMargin`, or 0.10 without it.
- **Valve:** the cold recycle valve, or the hot one when it is the only complete recycle path. It moves with
  `valveStrokeTimes` (6 s cold and 2 s hot without them), unless the valve has its own travel time.
- **Tuning:** 400 % opening per unit of margin and 20 s integral time. At or below the surge line the valve gets
  the command to open fully. For other tuning, declare a `surgeMargin` loop. That loop then replaces the one of
  the block for its compressor.

`data.antiSurgeSystems.loops` gives `surgeMargin`, `recycleValveOpening_percent` and `recycleFlow_kg_h` on the time
grid, and `minimumSurgeMargin` with its time. `appliedInTransient` is true when the block controls its compressors and
none is left without control.

Use a time step of about 0.25 s. In an invented export compressor where the export valve closes from 100 to 40 % in
30 s, steps of 0.25 and 0.1 s both keep the margin at or above 0.02 and end at the set point with the valve 60.6 % open.
With a step of 1 s the valve hunts between closed and open, and the reply says so. Give the recycle valve a `cv` that can
pass the surge flow, and put a gas volume, for example a separator, on the discharge side. Without a volume, opening the
valve does not lower the head at constant speed.

The reply has the gate `warning` when a compressor of the block has no control, for example because the recycle valve has
another controller or the splitter prescribes the split. The same holds when the margin reaches the surge line, when the
valve hunts, is fully open below the set point, has no flow, or is moved by an event or a trip, which ends its
control. In a dynamic run, `speedControl` and a hot valve beside a cold one do not act, and a model with several areas has
no anti-surge control from this block.
This is simulation control, not a certified protection function.

### Three-phase separator: levels, alarms and trips

The [three-phase separator example](https://github.com/equinor/neqsim/blob/master/examples/process-json/three-phase-separator-control.json)
has a gas valve on pressure, an oil valve on the oil level and a water valve on the interface. This
command creates a `runDynamic` input that starts at an oil level of 1.2 m and an interface of 0.6 m,
and closes the oil valve after 60 s:

```sh
jq '{processJson: ., duration_seconds: 600, timeStep_seconds: 1,
     initialLevels: [{separator: "V-101", oilLevel_m: 1.2, interfaceLevel_m: 0.6}],
     events: [{time_seconds: 60, unit: "LV-101", property: "percentValveOpening", value: 0}]}' \
  examples/process-json/three-phase-separator-control.json > dynamic-request.json
```

`initialLevels` stands beside `processJson`. Without it, oil and water share the liquid volume in the
ratio of their flows, so the interface can start far from its set point. `data.initialLevels` gives the
levels that the run started with.

`controlPhilosophy.alarms` reports and moves no valve. Give at least one of `lowLow`, `low`, `high` and
`highHigh`, and optionally `deadband` and `delay_seconds`:

```json
{"tag": "LT-101", "measurement": "oilLevel_m", "source": "V-101",
 "lowLow": 0.8, "low": 0.9, "high": 1.5, "highHigh": 1.7, "deadband": 0.05, "delay_seconds": 2}
```

`data.alarms.events` lists each alarm that was raised (`ACTIVATED`) or cleared (`CLEARED`) with time and
value, and `data.alarms.activeAtEnd` lists what is still active. A change from high to high-high clears
the first and raises the second.

`controlPhilosophy.trips` closes valves. Give either `low` or `high`, and the valves in `close`:

```json
{"tag": "LAHH-103", "measurement": "oilLevel_m", "source": "V-101",
 "high": 1.8, "delay_seconds": 3, "close": ["XV-101"]}
```

Each trip has its own transmitter, separate from the control loop. The delay counts from the first
sample past the limit and starts again when the value comes back. The trip is latched: the valves stay
closed for the rest of the run, also when the level returns or `events` asks for another opening. An
`ESDValve` moves with its stroke time, and a throttling or control valve closes at once. `data.trips`
gives `limitReached_seconds`, `tripTime_seconds`, `valueAtTrip` and the actual valve openings.

Alarms and trips are tested once for each time step, so use a step that is short compared with the
delay. The alarm delay also counts the step in which the limit was passed, so an alarm can come one
step earlier than a trip with the same limit and delay. An unknown field in an alarm, a trip or
`initialLevels` stops the run before the solve, because a misspelled limit would leave the vessel
without protection. The result shows the simulated response. It does not show the reliability or the
independence of a safety function.

### Shutdown and relief studies

Use a process-level `highPressureTrip` with `stream`, `setpoint_bara`, `esdValve`
and optional `blowdownValve` to latch a shutdown and record actual valve travel.
For voted protection, add an entry of this form to `controlPhilosophy.pressureProtection`.

```json
{
  "valve": "HIPPS-01", "voting": "TWO_OUT_OF_THREE",
  "sensors": [
    {"tag": "PT-A", "stream": "Feed", "highHigh_bara": 63},
    {"tag": "PT-B", "stream": "Feed", "highHigh_bara": 63},
    {"tag": "PT-C", "stream": "Feed", "highHigh_bara": 63}
  ]
}
```

Declare `HIPPS-01` in the equipment array as a `HIPPSValve`. A `PSDValve` takes one
sensor and has no voting field. The equipment histories include trip state and, for a
`SafetyReliefValve`, pressure demand and lift fraction. Use separate sensor thresholds
to exercise partial voting. Deterministic trip and valve histories establish simulated
response for the specified inputs. Reliability and SIL studies require their own
failure data, proof-test assumptions and independence assessment.

For process-linked relief screening, add `reliefCases` to the steady-state request.
The following cases take the wetted area from a modelled separator and the gas load
and molecular weight from a solved single-phase port.

```json
[
  {"case": "fireHeatInput", "vessel": "HP"},
  {"case": "gas", "loadStream": "HP.gasOut", "temperature_K": 320, "setPressure_bara": 70}
]
```

A gas case can use `psv` with the name of a modelled `SafetyReliefValve` to obtain
its set pressure. For multi-area steady-state cases also specify `area`. Choose a
load stream and relieving conditions representative of the event being screened.
