---
title: draw.io Process Flow Diagram Export
description: Export editable, black-and-white draw.io PFDs with ISO 10628-style symbols, phase bands, stream numbers, stream tables and title blocks from a NeqSim ProcessSystem, multi-area ProcessModel or DEXPI P&ID.
---

`DrawioPfdExporter` writes an editable [draw.io / diagrams.net](https://www.drawio.com) file from a NeqSim
`ProcessSystem` or a multi-area `ProcessModel`. The result is a draft process flow diagram (PFD) that an engineer
can open, move symbols in and issue after review. It is not a certified ISO drawing: the symbols are drawn close to
ISO 10628-2 and every sheet says so.

## Quick start

```java
import java.nio.file.Paths;
import neqsim.process.processmodel.diagram.DrawioPfdExporter;

process.run();
new DrawioPfdExporter(process)
    .setTitle("Gas compression")
    .setPlantName("Field X - topside")
    .setDrawingNumber("PFD-230")        // sheets become PFD-230-001, -002, ...
    .setCaseName("Design case 2030")
    .setTag("1st stage compressor", "23-KA-001")
    .export(Paths.get("gas_compression.drawio"));
```

A multi-area model gives one or more sheets per process system, reciprocal off-page connectors between areas and a
block-flow overview sheet:

```java
ProcessModel plant = new ProcessModel();
plant.add("Inlet separation", separation);
plant.add("Gas compression", compression);
plant.run();
new DrawioPfdExporter(plant).setTitle("Offshore processing").setDrawingNumber("PFD-200")
    .export(Paths.get("offshore_processing.drawio"));
```

For a plant of several platforms, give each area to its platform and declare the hand-offs between the platforms.
The overview sheet then shows one dashed frame per platform, blocks in flow order, numbered lines between areas and
labelled lines between the frames (see "Large processes"):

```java
new DrawioPfdExporter(plant)
    .setAreaGroup("P1 Separation", "P1").setAreaGroup("P1 Compression", "P1").setAreaGroup("P2 Separation", "P2")
    .addAreaConnection("P1", "P2", "Export gas B1").addAreaConnection("P2", "P1", "Return gas B2")
    .export(Paths.get("two_platforms.drawio"));
```

From Python (neqsim-python):

```python
from neqsim import jneqsim
from java.nio.file import Paths

Exporter = jneqsim.process.processmodel.diagram.DrawioPfdExporter
Exporter(process).setTitle("Gas compression").setDrawingNumber("PFD-230").export(Paths.get("gas_compression.drawio"))
```

## From a DEXPI P&ID

Two routes, depending on whether stream data is needed:

```java
// 1. PFD straight from the P&ID: main equipment and its DEXPI connections, no process conditions.
DrawioPfdExporter.fromDexpi(new File("plant.dexpi.xml")).setDrawingNumber("PFD-300")
    .export(Paths.get("plant_pfd.drawio"));

// 2. PFD with stream data: build and run the simulation from the P&ID, then export it like any process.
ProcessSystem process = new DexpiSimulationBuilder(new File("plant.dexpi.xml")).setFluidTemplate(fluid).build();
process.run();
new DrawioPfdExporter(process).setDrawingNumber("PFD-300").export(Paths.get("plant_pfd.drawio"));
```

`fromDexpi` reads the equipment with `DexpiXmlReader` and the equipment-to-equipment connections with
`DexpiTopologyResolver`. Symbols follow the DEXPI class (for example `ReciprocatingPump` becomes a positive
displacement pump, `SwingCheckValve` a check valve, `PlateHeatExchanger` a heat exchanger), then the mapped NeqSim
equipment type. DEXPI tag names (P4711, T4750) are used as equipment tags. Inline piping components (manual valves,
reducers, flanges, blinds) belong on the P&ID: they are not drawn on the PFD and the notes give their number. Stream
tables are off, because a P&ID carries no process conditions. The status reads "derived from DEXPI P&ID".

Not yet covered: writing the draw.io drawing back to DEXPI. For NeqSim to DEXPI, use the DEXPI writers in
`neqsim.process.processmodel.dexpi`.

## What the drawing contains

| Element | Convention |
|---|---|
| Symbols | Monochrome stencils close to ISO 10628-2 (vessels, columns, exchangers, machines, valves, reactors, storage, pipelines, wells, subsea, energy). Library: `neqsim-process/src/main/resources/neqsim/process/processmodel/diagram/neqsim-iso10628-pfd-symbols.xml`; each symbol is embedded in the file, so no draw.io library is needed. |
| Colour | Black on white by default. `setColorMode(ColorMode.PHASE_COLOR)` colours process lines by phase (gas, oil, water, mixed); symbols stay black. |
| Line weights | Main process lines heavier than symbol outlines (ISO 10628-1 hierarchy); energy/utility lines thin and dashed. |
| Layout | Process flow left to right; equipment in three horizontal phase bands - gas on top, oil and mixed fluids in the middle, water at the bottom. Gas leaves vessels at the top, oil at the side, water at the bottom. Recycles are routed outside the main flow. |
| Stream numbers | Every process line carries a number in a diamond. Off-page connector pairs share one number. |
| Sheets | Large areas are split at the rank with the fewest crossing lines (`setMaxEquipmentPerSheet`, default 14; A3 landscape by default, a larger sheet is chosen if content does not fit). Lines that continue elsewhere end in off-page connectors that show the other drawing number and, above the connector, the destination equipment and area. |
| Sheet furniture | Frame; legend of the symbols used on the sheet; notes (units, calculation blocks not drawn, analysis objects not drawn); title block with owner, title, document type, drawing number, sheet n of N, revision, date and status. |
| Stream data | One or more heat and material balance sheets per area: from/to, phase, vapour fraction, temperature (deg C), pressure (bara), mass and molar flow, molar mass, actual volume flow (Am3/hr), standard volume flow (Sm3/hr for streams with a vapour phase, idSm3/hr for streams with a liquid phase) and overall composition (mol%). Distinct stream objects keep separate lines and table entries even when their names match. Disable with `setIncludeStreamTables(false)` or `setIncludeComposition(false)`. |

## Large processes

| Feature | Behaviour | Option |
|---|---|---|
| Sections | An area with more equipment than the sheet limit is split by system function: separation and liquids, gas, produced water. Fragments of fewer than three symbols join the section they exchange most lines with. Each section gets its own sheets, titled "area - section (n of m)". | `setSection(unitName, "Compression")`, `setMaxEquipmentPerSheet(n)` |
| Typical trains | Identical parallel trains (same equipment, connections and headers) are drawn once, marked "typical of N"; the header line shows "x N". Trains without a shared material header are drawn separately. Stream data are for the train drawn. | `setCollapseParallelTrains(false)` |
| Routing | Every line is routed orthogonally through column gaps and band channels, avoiding symbols and labels and minimising overlaps, crossings and bends; the route is stored as waypoints, so draw.io keeps it when symbols are moved. | - |
| Layout check | Each process sheet can be written as a `neqsim.pfd_layout.v1` spec and checked with `neqsim pfd-check` (skill `neqsim-pfd-layout-review`). | `exportLayoutSpecs(dir, stem)` |
| Columns | Condenser and reboiler of a `DistillationColumn` are drawn beside the column with overhead, reflux, bottoms and vapour-return lines. | `setDrawColumnAuxiliaries(false)` |
| Process modules | Drawn as package blocks, or expanded into their unit operations. | `setExpandModules(true)` |
| Recycle loops | Short loops (anti-surge, minimum flow, local returns, reflux) are ranked as a block, and sheet cuts avoid them, so a compressor and its anti-surge return stay on one sheet. A valve that only feeds a return line is lifted out of the main row, so the main line runs straight. | - |
| Long recycles | A recycle spanning six or more columns (lean-oil return, whole-plant recycle) is drawn as a pair of connectors with one stream number, as on a P&ID, instead of a line across the sheet. | `setLongRecycleConnectors(n)` (0 = always lines) |
| Off-page captions | "From/To area / unit: stream" above each connector, sized to its text and kept clear of lines. A signal line split across sheets stays a dashed signal line. | - |
| Overview sheet | A `ProcessModel` gets a block-flow sheet: one block per area (drawing numbers of its sheets, number of units), placed in columns in flow order (longest path; lines that close a loop are left out of the ranking), inter-area lines routed through the gaps between the blocks with one lane per line and numbered with the stream numbers of the sheets. The sheet grows to A2 or A1 with the number of blocks. | `setIncludeOverview(false)` |
| Platforms | `setAreaGroup(area, group)` puts areas into a dashed frame with the group name; frames are placed left to right in flow order. | `setAreaGroup(areaName, group)` |
| Hand-offs between platforms | Areas that pass fluid through copied boundary streams share no stream object, so no line can be found from the topology. `addAreaConnection(from, to, label)` draws the hand-off on the overview, between two areas or, with group names, between the two frames (next frame through the gap, any other under the frames, one lane per line). | `addAreaConnection(from, to, label)` |
| Boundary streams | A stream no line connects to is not drawn; an area that has only such streams gets no sheet. The overview block and the notes name them. | - |
| Notes | Notes are shortened to the notes box (two lines each, then "..."), so they never run into the title block. | - |

## Tags, services and utilities

Name the units in the model after the plant: a unit named `VA20300 crude flash drum` is drawn with the bold tag
`VA20300` and the service `crude flash drum`; `HB20300 A-M` and `HA20301 A/B` keep their train suffix in the tag. The
tag is read from the start of the name (letters, digits, optional `A/B` or `A-M`, optional `20-` prefix) and the rest
is the service. `setTag`, `setService(unitName, service)` and `setTagFromUnitName(false)` override or switch this off;
without a tag in the name the generic symbol description is shown. A service text longer than about 26 characters
is broken into several label lines so it does not widen the column of the symbol.

```java
new DrawioPfdExporter(process)
    .setUtility("HA20301 A/B crude / hot oil heater", "Hot oil")             // dashed supply and return, "Q = ..., Hot oil"
    .setTag("VE24300 deethaniser reboiler", "HA24301")                       // column reboiler: "<column name> reboiler"
    .setUtility("VE24300 deethaniser reboiler", "Hot oil")
    .setLongRecycleConnectors(6)
    .export(Paths.get("scup.drawio"));
```

The reboiler and condenser that a `DistillationColumn` draws beside itself are addressed as
`"<column name> reboiler"` and `"<column name> condenser"`; they show their duty (`Q = 2.44 MW`). A utility is drawn as a
dashed supply line into and a dashed return line out of the symbol (on the side without process lines), each with the
medium name; nothing is drawn unless `setUtility` names a medium, because the model has no utility network.

## Tags, services and utilities

Name the units in the model after the plant: a unit named `VA20300 crude flash drum` is drawn with the bold tag
`VA20300` and the service `crude flash drum`; `HB20300 A-M` and `HA20301 A/B` keep their train suffix in the tag. The
tag is read from the start of the name (letters, digits, optional `A/B` or `A-M`, optional `20-` prefix) and the rest
is the service. `setTag`, `setService(unitName, service)` and `setTagFromUnitName(false)` override or switch this off;
without a tag in the name the generic symbol description is shown. A service text longer than about 26 characters
is broken into several label lines so it does not widen the column of the symbol.

```java
new DrawioPfdExporter(process)
    .setUtility("HA20301 A/B crude / hot oil heater", "Hot oil")             // dashed supply and return, "Q = ..., Hot oil"
    .setTag("VE24300 deethaniser reboiler", "HA24301")                       // column reboiler: "<column name> reboiler"
    .setUtility("VE24300 deethaniser reboiler", "Hot oil")
    .setLongRecycleConnectors(6)
    .export(Paths.get("scup.drawio"));
```

The reboiler and condenser that a `DistillationColumn` draws beside itself are addressed as
`"<column name> reboiler"` and `"<column name> condenser"`; they show their duty (`Q = 2.44 MW`). A utility is drawn as a
dashed supply line into and a dashed return line out of the symbol (on the side without process lines), each with the
medium name; nothing is drawn unless `setUtility` names a medium, because the model has no utility network.

## Instrumentation, control loops and safety systems

The default drawing is a PFD: equipment and process lines only. Add detail with one switch:

```java
exporter.setDetail(DrawioPfdExporter.Detail.SAFETY)          // PROCESS < CONTROL < INSTRUMENTED < SAFETY
    .addSafetyLogic(esdLogic, hippsLogic)                       // ESDLogic, HIPPSLogic, SafetyInstrumentedFunction, ...
    .setInstrumentStandard(DrawioPfdExporter.InstrumentStandard.ISA_5_1);   // or IEC_62424
```

| Level | Adds |
|---|---|
| `CONTROL` | Controllers attached to equipment (`setController`) as BPCS bubbles (LIC, PIC, ...) with dashed signal lines to the final element, and to the transmitter they use |
| `INSTRUMENTED` | Every measurement device of the process system (`process.add(transmitter)`): PT, PDT, TT, LT, FT, AT, gas and fire detectors, connected to the vessel or the line they measure |
| `SAFETY` | Safety data on the equipment (PSV set pressure, HIPPS closure time; ESD, PSD, HIPPS and blowdown valves drawn as actuated valves) and the safety logic passed to `addSafetyLogic` as SIS interlock symbols with signal lines to every final element |

If control loops are enabled and no controller bubbles appear anywhere in the drawing, `getWarnings()`
reports this once per export. Check the controller attachments or select `PROCESS` for a process-only drawing.

Anti-surge: bind each anti-surge valve with `asv.setController(new AntiSurgeController("UIC-4101", compressor, asv))`.
From `CONTROL` up, the valve gets a UIC bubble (ISA 5.1: U = multivariable) with a dashed signal from the compressor.
The return line is drawn back to the suction mixer above the main flow.

Symbols: ISA 5.1 by default - field instrument circle, controller circle-in-square (shared display / BPCS), safety
function diamond-in-square (SIS); identification letters per ISA 5.1 with the loop number from the device tag
(`PT-1002` is drawn as PT over 1002). `IEC_62424` draws process control engineering requests as ovals. Individual
switches: `setShowControlLoops`, `setShowInstruments`, `setShowSafetySystems`. Every symbol carries cell data in
draw.io (Edit Data): NeqSim class and name, service, section, tag, DEXPI id and typical-train members.

## How unit operations are drawn

`DrawioSymbolClassifier` covers every concrete NeqSim unit operation (a unit test scans the class path and fails if a
new class has no rule). Classification walks the class hierarchy, so a new subclass of `Separator`, `Compressor` or
`Pipeline` inherits its parent's symbol.

| Role | Examples | Drawn as |
|---|---|---|
| Equipment | `Separator`, `ThreePhaseSeparator`, `GasScrubber`, `DistillationColumn`, `SimpleTEGAbsorber`, `HeatExchanger`, `Cooler`, `AirCooler`, `Compressor`, `Expander`, `Pump`, `ThrottlingValve`, `ControlValve`, `SafetyValve`, `Mixer`, `Splitter`, `Manifold`, `GibbsReactor`, `PlugFlowReactor`, `Tank`, `Pipeline` family, `WellFlow`, `SubseaTree`, `Electrolyzer`, `GasTurbine`, process modules, ... | ISO-style symbol with tag, service and key data (power or duty) |
| Stream | `Stream` and subclasses | Line; a stream without an upstream producer is a battery-limit terminal |
| Calculation block | `Recycle`, `Adjuster`, `SetPoint`, `Calculator`, fitters, ... | Not drawn; the process line passes through it and the notes list it |
| Analysis / non-process | release inventories, cement degradation, umbilicals, moorings | Not drawn; listed in the notes |

The full class-to-symbol table, with the standard basis of each symbol, is in [draw.io PFD symbol map](drawio_pfd_symbols).

Overrides: `setSymbol(unitName, symbolKey)` (for example a separator drawn as `scrubber`, a valve as `choke_valve`),
`setTag(unitName, tag)`, `setService(unitName, service)` and `setUtility(unitName, medium)`. Unit names containing
*scrubber*, *knock* or *kod* are drawn as scrubbers, names containing
*choke* as chokes, and separators with vertical orientation as vertical vessels.

Solve the model before drawing: a flowsheet with recycles and exchangers must be converged (`runUntilConverged(25)`
and check the result), otherwise stream tables, duties and phases on the drawing can be from an unfinished pass.

## Built-in self-check and repair

Every export checks each process sheet before it is written and repairs it when needed, so the drawing is
improved as part of generating it, not only reviewed afterwards.

Checked: overlapping symbols, content outside the drawing area, lines through symbols, labels on symbols or other
labels, stream numbers on other numbers, symbols or labels, lines through labels, unrelated lines on top of each
other, and line crossings (counted).

Repairs, keeping the cleanest result: the other routing order, more spacing (x1.25, x1.5), the next page size, and
- when a sheet is still crowded - laying out the area again with fewer equipment per sheet. Column widths reserve
room for the label under each symbol.

```java
DrawioPfdExporter exporter = new DrawioPfdExporter(model);
exporter.export(Paths.get("pfd.drawio"));
for (String line : exporter.getQualityReport()) {
  System.out.println(line); // "Sheet 2 (Gas compression): clean"
}
```

Defects that remain are listed per sheet in `getQualityReport()`; overlapping symbols, lines through symbols and
content off the sheet are also added to `getWarnings()`. `setSelfCheck(false)` turns the check off. The check is
geometric: nozzle sides, flow direction and symbol choice still need a look at the rendered pages.

## Review before issue

1. Render a preview without draw.io: `python .github/skills/neqsim-drawio-pfd/scripts/drawio_preview.py case.drawio out/`.
   For the exact draw.io rendering, use `scripts/drawio_render.mjs` (headless Chrome with the draw.io viewer) or the
   `[Core] draw.io PFD render check` workflow, which renders the test drawings with draw.io and uploads the PNGs.
2. Check the layout: `exporter.exportLayoutSpecs(dir, "case")`, then `neqsim pfd-check dir/case-p01.layout.json`.
3. Open the file in draw.io; move symbols where the automatic layout crosses lines (connections stay attached).
4. Check every phase outlet, recycle and off-page reference; check the stream table against the simulation.
5. Replace the illustrative symbols with the project symbol library if the project requires it, and change the status
   in the title block only after engineering review.

## Related

- [PFD diagram export (Graphviz, native SVG/PDF)](diagram_export)
- Agent and skill: `.github/agents/drawio-pfd.agent.md`, `.github/skills/neqsim-drawio-pfd/SKILL.md`

### Strict Draw.io output through the MCP server

Set the top-level boolean `includeDrawio` to `true` in the process definition passed to
`runProcess`. The server reuses the final calculated process and returns a top-level
`drawio` object. This option covers single-area and multi-area models. Each returned
page is a process sheet. Request `includeFullReport` for the accompanying tabular data.

For `drawio.status = PASS`, base64-decode `drawio.content`, decompress it with gzip and
save the resulting UTF-8 XML as `process.drawio`. The server runs its packaged
`pfd-check --strict` on the geometry of every sheet and also checks the exporter's
own label, symbol, numbering and routing diagnostics. A failed layout returns
`drawio.status = FAIL` with sheet findings. An unavailable checker or unsolved process
returns `UNAVAILABLE`. Both cases withhold the drawing and preserve the calculation.
Layout PASS covers automated geometry. Visually review the result before issue.

For an editable working copy, also set `allowDrawioWarnings` to `true`. This
option alone does not request a drawing. With both options enabled, a warning-only
layout returns `drawio.status = WARN`, `reviewOnly = true` and gzip+base64
`content` for `process-review.drawio`. Inspect `sheets[].findings` and
`nativeReview`. The checker reports warnings separately in this mode. The native
review permits only crossings and stream-number collisions. Line overlaps,
other native defects, exporter warnings, checker errors, incomplete reviews
and unsolved processes still withhold the entire file, including in multi-area
models. Clean drawings keep their ordinary PASS response.

A WARN file is for editing. Correct the findings, repeat the strict layout check
and visually inspect all sheets before issuing the drawing.

The optional check uses Python 3, included in the server Docker image. A standalone
server may select an installed interpreter with `-Dneqsim.mcp.pfdPython=/path/to/python`.
Ordinary process runs do not start the interpreter.
