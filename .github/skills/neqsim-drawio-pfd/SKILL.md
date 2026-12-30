---
name: neqsim-drawio-pfd
description: "Editable draw.io PFDs from a NeqSim ProcessSystem, ProcessModel or DEXPI P&ID: black-and-white ISO 10628 symbols for every unit operation, sections and typical trains, routed lines, off-page connectors, stream tables, title block; optional ISA 5.1 instruments, control loops and safety systems (ESD, HIPPS, PSV). USE WHEN: 'generate draw.io file', 'draw the process in draw.io', 'PFD with instrumentation/safety'."
last_verified: "2026-12-01"
---

# Professional draw.io PFDs from NeqSim models

Goal: a drawing an engineer can open in draw.io, move symbols in, and issue after review - not a picture of the
simulation graph. It follows ISO 10628-1 conventions for flow diagrams and uses symbols drawn close to
ISO 10628-2, black on white unless colour is asked for. It is a **draft**: never call it ISO-certified or
"for construction".

## Route A (default): `DrawioPfdExporter` straight from the model

Java (`neqsim.process.processmodel.diagram`):

```java
process.run();                                   // phases, duties and stream tables need a solved model
DrawioPfdExporter exporter = new DrawioPfdExporter(process)   // or new DrawioPfdExporter(processModel)
    .setTitle("Gas compression and export")
    .setPlantName("Field X - topside")             // title block "Owner / project"
    .setDrawingNumber("PFD-230")                   // sheets: PFD-230-001, -002, ...
    .setRevision("A").setCaseName("Design case 2030")
    .setTag("1st stage compressor", "23-KA-001")   // project tags; default tag = unit name
    .setSymbol("inlet separator", "vessel_vertical"); // only where service/construction differs
exporter.export(Paths.get("task/figures/gas_compression.drawio"));
List<String> warnings = exporter.getWarnings();    // must be empty or explained
```

**Name units after the plant.** A unit named `VA20300 crude flash drum` is drawn with the bold tag `VA20300` and the
service `crude flash drum` (`HB20300 A-M`, `HA20301 A/B` keep the train suffix in the tag). `setService(unit, text)`
and `setTagFromUnitName(false)` override. Column reboilers and condensers are `"<column name> reboiler"` /
`"<column name> condenser"` and show `Q = x MW`. `setUtility(unit, "Hot oil")` draws a dashed supply and return line
with the medium name at an exchanger or reboiler (only where P&IDs or datasheets name the medium).
`setLongRecycleConnectors(n)` (default 6) draws recycles that span n or more columns as a connector pair.

**Solve first, then draw.** Use `process.runUntilConverged(25)` and check the flag: with recycles and two-stream
exchangers a single `run()` left downstream units (a KO drum) on values from the unfinished pass. Read specifications
of a two-stream `HeatExchanger` as: `setOutTemperature` applies to stream 0 (the first inlet); duty accessors of a
two-stream exchanger can return 0, so take duties from the stream enthalpies; `Splitter.setFlowRates(new double[]{x,
Splitter.REMAINDER}, "kg/hr")` fixes one outlet and sends the rest to the other.

Python (neqsim-python, same class):

```python
from neqsim import jneqsim
from java.nio.file import Paths
exporter = jneqsim.process.processmodel.diagram.DrawioPfdExporter(process)
exporter.setTitle("Gas compression and export").setDrawingNumber("PFD-230").export(Paths.get("gas_compression.drawio"))
```

Options: `setDetail(Detail.PROCESS | CONTROL | INSTRUMENTED | SAFETY)` with `addSafetyLogic(esdLogic, hippsLogic, ...)`
(see below), `setInstrumentStandard(ISA_5_1 | IEC_62424)`, `setSection(unit, "Compression")`,
`setCollapseParallelTrains(false)`, `setDrawColumnAuxiliaries(false)`, `setExpandModules(true)`,
`setColorMode(ColorMode.PHASE_COLOR)` (lines coloured by phase; only on request),
`setPageFormat(PageFormat.A3|A2|A1)` (A3 landscape default; a larger sheet is chosen only if the content does not
fit), `setMaxEquipmentPerSheet(n)` (default 14), `setIncludeStreamTables`, `setIncludeComposition`,
`setIncludeOverview` (block-flow overview for a `ProcessModel`), `setAreaGroup(area, platform)`,
`addAreaConnection(from, to, label)`, `setStatus`, `setDate`.

### Large plants (several platforms, tens of areas)

Build one `ProcessModel` with one `ProcessSystem` per process area (name areas `<platform> <area>`), then:

1. `setAreaGroup(areaName, platform)` for every area: the overview sheet draws one dashed frame per platform and
   places the area blocks in flow order inside it; inter-area lines carry the stream numbers of the sheets.
2. Platforms coupled through copied boundary streams (the usual case when each platform is its own simulation and a
   registry hands streams over) share no stream object, so the topology gives no line between them. Declare each
   hand-off once with `addAreaConnection("OSB", "OSA", "Wellstreams B04, B05")` (group names draw the line between
   the frames; area names draw it between two blocks). Take the labels from the boundary registry of the model,
   never from memory.
3. A stream no line connects to is not drawn and an area holding only such streams gets no sheet; the overview
   block names them. Do not pad the model with dummy equipment to get a sheet.
4. Check the overview first (blocks in flow order, no line through a block, every hand-off present), then the area
   sheets. Raise `setMaxEquipmentPerSheet` (16-20) when sheets are mostly empty because of the width limit, lower it
   when a sheet is crowded; keep the quality report clean or explained.
5. Known limit: a header that merges more than four lines (ten parallel valves into one header) still gets
   overlapping lines at the junction; say so in the hand-off or draw the header as one typical branch.

### What the exporter does for you

| Topic | Behaviour |
|---|---|
| Unit operations | `DrawioSymbolClassifier` maps **every** NeqSim unit operation (test-enforced): equipment -> symbol; `Stream` -> line or battery-limit terminal; `Recycle`, `Adjuster`, `SetPoint`, calculators, fitters -> not drawn, the line passes through and the notes list them; analysis objects (release inventories, cement models, umbilicals) -> listed in the notes. New subclasses inherit the parent's symbol. |
| Symbols | `neqsim-process/src/main/resources/neqsim/process/processmodel/diagram/neqsim-iso10628-pfd-symbols.xml` (draw.io stencil format, ~70 symbols). Embedded per cell, so the file opens anywhere. Name rules: *scrubber/knock/kod* -> scrubber, *choke* -> adjustable choke, vertical separators -> vertical vessel. |
| Layout | Left-to-right ranks; gas band on top, oil/mixed in the middle, water at the bottom. Gas leaves vessels at the top, oil at the side, water at the bottom; absorber gas enters low and solvent high; second inlets of vessels enter at the top-left or lower side; recycles are routed in lanes outside the main flow; symbols stacked in one column are staggered so nozzle lines do not overlap. |
| Sections and typical trains | A large area is split by system function (separation and liquids, gas, produced water; or `setSection`), then by width at the fewest crossing lines. Identical parallel trains are drawn once, "typical of N", with "x N" on the header line. |
| Routing | Lines are routed orthogonally through column gaps and band channels, avoiding symbols and labels; waypoints are stored so draw.io keeps the route when symbols move. `exportLayoutSpecs(dir, stem)` writes a `neqsim.pfd_layout.v1` spec per sheet for `neqsim pfd-check`. |
| Columns | Condenser and reboiler of a `DistillationColumn` drawn beside it with reflux and vapour-return lines. |
| Sheets | An area is split at the rank with the fewest crossing lines when width, height or the equipment limit is exceeded; a tiny last sheet is merged back. A `ProcessModel` gives an overview BFD, then the sheets of each area in model order. Every cut line ends in a reciprocal off-page connector pair: drawing number inside, destination equipment (and area) above, same stream number on both sides. |
| Lines | Main process lines heavier than symbol outlines; energy lines thin and dashed; filled arrowheads; stream number in a diamond on every process line. |
| Furniture | Frame, legend of the symbols used on the sheet, notes (units, not-drawn blocks, recycles, what is not modelled), ISO 7200-style title block (owner, title, document type, drawing number, sheet n of N, revision, date, status). |
| Stream data | Heat and material balance sheets per area with the same numbers: from/to, phase, vapour fraction, T (deg C), P (bara), mass and molar flow, molar mass, Am3/hr, Sm3/hr (vapour) and idSm3/hr (liquid), overall composition mol%. Generic names such as `gasOutStream` are shown as `<equipment> gas`. |

## Instrumentation, control loops and safety systems (options)

Default is a clean PFD. Choose the detail the reader needs:

| `setDetail(...)` | Draws |
|---|---|
| `PROCESS` (default) | equipment and process lines |
| `CONTROL` | controllers attached with `unit.setController(...)` as BPCS bubbles (LIC, PIC, TIC, FIC) with dashed signal lines to the final element and to their transmitter |
| `INSTRUMENTED` | also every measurement device added to the process (`process.add(transmitter)`): PT, PDT, TT, LT, FT, AT, gas/fire detectors, connected to the vessel or line measured |
| `SAFETY` | also PSV set pressures, HIPPS closure times, ESD/PSD/HIPPS/blowdown valves as actuated valves, rupture discs, and the logic passed to `addSafetyLogic(...)` (ESDLogic, HIPPSLogic, SafetyInstrumentedFunction, ShutdownLogic) as SIS interlocks with signal lines to their final elements |

When control loops are requested, check `getWarnings()` after export. A drawing with no controller bubbles
raises one warning across all areas. Check controller attachments or use `PROCESS` when loops are out of scope.

Standards: ISA 5.1 symbols and identification letters by default (field circle, BPCS circle-in-square, SIS
diamond-in-square, loop number from the device tag); `IEC_62424` gives PCE-request ovals. Process systems do not store
safety logic, so pass the logic objects of the safety simulation. Tag devices and controllers with project tags
(`PT-1002`, `LIC-1001`) so bubbles show letters over loop number. Symbols per class: `docs/process/processmodel/drawio_pfd_symbols.md`.

**Anti-surge.** Model each loop as discharge `Splitter` -> anti-surge `ThrottlingValve` -> `Recycle` -> suction
`Mixer` (upstream of the suction cooler), and bind it with
`asv.setController(new AntiSurgeController("UIC-4101", compressor, asv))`. The drawing then shows:
- the return line routed above the main flow, with the anti-surge valve lifted out of the main row;
- with `CONTROL` or more: a **UIC** bubble (ISA 5.1 U = multivariable) on the valve and a dashed signal from the
  compressor;
- compressor, anti-surge valve and return line kept on one sheet: short recycle loops (up to eight columns) are ranked
  as a block, and sheet cuts avoid loops.

Recycle pattern that converges: a guess `Stream` (cloned discharge fluid, about 3 % of the flow, at suction pressure)
added to the suction mixer and passed to `recycle.setOutletStream(guess)`. `recycle.getOutletStream()` is null until
then.

## From a DEXPI P&ID

- PFD of the P&ID topology (no process conditions): `DrawioPfdExporter.fromDexpi(new File("x.dexpi.xml"))`. Symbols
  come from the DEXPI class (ReciprocatingPump, SwingCheckValve, PlateHeatExchanger, ...) and then the mapped
  `EquipmentEnum`; DEXPI tags are the equipment tags; inline piping components (manual valves, reducers, flanges)
  are not drawn and are counted in the notes; stream tables are off.
- PFD with stream data: `new DexpiSimulationBuilder(file).setFluidTemplate(fluid).build()`, run it, then route A.
- Validate the P&ID side with `neqsim-dexpi-conformance-validation` / `@dexpi-validation`. draw.io back to DEXPI is
  not supported; NeqSim to DEXPI uses the DEXPI writers in `neqsim.process.processmodel.dexpi`.

## Route B: layout JSON for a hand-controlled or reviewed-symbol drawing

Use when the layout must match an existing drawing, a DEXPI source, or a project symbol library.

1. Build `case.layout.json` with `devtools/pfd_diagram.py` (`PfdDiagram`, phase bands, `role="recycle"`) and pass
   `neqsim pfd-check case.layout.json --out-dir review` (skill `neqsim-pfd-layout-review`).
2. Optional `symbol` per node (a key of the library above); otherwise kind + orientation + text choose it.
3. Add `tables` (`title`, `columns`, `rows`) for stream conditions and composition with the PFD stream IDs.
4. Export (black and white; `--color` keeps the layout's fluid colours):
   `<python> .github/skills/neqsim-drawio-pfd/scripts/export_drawio.py case.layout.json case.drawio`
5. Project-controlled symbols: give each equipment node a `drawio_symbol` (`standard`, `edition`, `reference`,
   `source`, `reviewed_by` and exactly one of `stencil` or `native_shape`), or a key into a top-level
   `drawio_symbol_catalog`, and export with `--require-reviewed-symbols`. The flag checks provenance only; it does not
   certify the drawing. Copy native shape names (`mxgraph.pid...`) from the draw.io editor, never from memory.

## Drawing rules (both routes)

Verify clause text in the standards library (`neqsim-standards-lookup`) before quoting it; do not paraphrase from memory.

1. **One system function per sheet.** Split sensibly: separation, compression, export, water treatment,
   dehydration, utilities. For a `ProcessModel`, one `ProcessSystem` per area is the natural split; if an area is
   still too dense, lower `setMaxEquipmentPerSheet` rather than shrinking text. A3 landscape: about 8-14 symbols.
2. **Flow left to right**, feeds enter at the left, products leave at the right; battery limits and off-page
   connectors carry the stream name and the other drawing number.
3. **Phase bands**: gas on top, oil/condensate and separators in the middle, water at the bottom
   (TR2329 SR-15794 / ISO 10628 flow direction; see `neqsim-pfd-layout-review`).
4. **Symbols by function and construction**, not by Java class alone: a separator used as a knock-out drum is a
   scrubber; a throttling valve in a wellhead service is a choke. Override with `setSymbol`. Never invent a valve,
   instrument or safety device the model does not have; PFDs show only main control valves and safety devices that
   are modelled.
5. **Black and white by default.** Colour only on request and never as the only carrier of meaning.
6. **Text**: equipment tag first (bold), service, key data (power, duty). Use project tags when known (`setTag`).
7. **Numbers**: stream numbers identical on the PFD and the stream table; units P bara, T deg C, flow kg/h.
8. **Status**: keep "DRAFT" until engineering review; state symbols are "close to ISO 10628-2".

## Built-in self-check (runs on every export)

`toXml()` / `export()` check every process sheet after layout and routing, and repair it before writing:

| Code | Defect | Weight |
|---|---|---|
| `SYMBOL_OVERLAP` | two symbols overlap | 100 |
| `OFF_SHEET` | symbol or line outside the drawing area (above the title strip) | 100 |
| `LINE_THROUGH_SYMBOL` | line passes through a symbol other than its own ends | 50 |
| `LABEL_OVERLAP` | equipment label on a symbol or another label | 20 |
| `NUMBER_OVERLAP` | stream-number diamond on another number, a symbol or a label | 15 |
| `LINE_THROUGH_LABEL` | line passes through an equipment label | 10 |
| `LINE_OVERLAP` | two unrelated lines drawn on top of each other | 10 |
| `CROSSING` | two lines cross (counted, rarely avoidable) | 1 |

Off-page captions ("From area / unit: stream") are treated as labels in routing and in the check, and their box grows
with the text. Lines that merge before a common target or split after a common source count as `LINE_OVERLAP`,
as in `neqsim pfd-check`. Known limit: a junction with more than four lines (a production manifold, a flare header, a
condensate collection header) cannot give every line its own side, so one overlap is reported there.

Repair moves, cheapest first, keeping the layout with the lowest score: reverse routing order, spacing x1.25 / x1.5,
next page size (penalised so it is used only when it pays off). A sheet still crowded after that (any hard defect,
score >= 100 or more than 12 crossings, at least 6 equipment) makes the whole drawing be laid out again with fewer
equipment per sheet for that area (up to three passes; kept only if the total score drops). Column widths already
reserve room for the label under each symbol.

- `exporter.getQualityReport()`: one line per sheet, e.g. `Sheet 2 (Gas compression): clean` or
  `Sheet 1 (...): 1 LINE_OVERLAP, 9 CROSSING; repaired with spacing x1.25; LINE_OVERLAP: lines A -> B and C -> B`.
- Hard defects left (`SYMBOL_OVERLAP`, `LINE_THROUGH_SYMBOL`, `OFF_SHEET`) also go to `getWarnings()`.
- `setSelfCheck(false)` turns it off (faster for very large models; then rely on pfd-check).
- The self-check is geometric only. It does not judge nozzle sides, flow direction or symbol choice: look at the
  render for those.

## Verify before delivering (mandatory)

1. Model solved, mass balance closed, `exporter.getWarnings()` empty (or each warning explained), and
   `exporter.getQualityReport()` read: every sheet `clean` or only crossings / explained defects.
2. Check the layout: `exporter.exportLayoutSpecs(dir, "case")` and `neqsim pfd-check dir/case-p01.layout.json`;
   ERRORs must be zero (a SYMBOL_INCONSISTENT warning for valves is expected: control, on/off and safety valves have
   different symbols).
3. Render and look at every page without draw.io:
   `<python> .github/skills/neqsim-drawio-pfd/scripts/drawio_preview.py case.drawio review/`
   (SVG per page, plus PNG when cairosvg, rsvg-convert or PyMuPDF is installed; `--library <symbols.xml>` renders the symbol catalogue). The preview approximates draw.io; for the
   exact rendering use `node scripts/drawio_render.mjs case.drawio out/ --viewer <draw.io viewer-static.min.js>` or the
   `[Core] draw.io PFD render check` workflow.
4. Check: each phase outlet leaves at the right nozzle; recycles are visible; no symbol overlaps; every off-page
   connector has a partner with the same stream number; the stream table matches the simulation; legend lists only
   symbols on the sheet.
5. Where automatic routing crosses badly, either change the model order/tags/symbols and re-export, or move symbols
   in draw.io (connections stay attached) and say so.
6. Improve the generator, not only the drawing: when a defect is generic (would appear for other models), fix
   `DrawioPfdExporter` (placement, routing, `checkSheet` when the self-check missed it) or the stencil, add a test
   to `DrawioPfdExporterTest`, and update this skill, the agent and the docs in the same change.
7. Deliver the `.drawio` plus the preview PNGs; report model, case, sheets, the quality report, warnings, what was
   checked and what still needs engineering review.

## Extending

- New unit operation: add a rule in `DrawioSymbolClassifier` (simple class name -> symbol, description). The test
  `DrawioPfdExporterTest.everyUnitOperationHasADrawingRule` fails until you do.
- New symbol: add a `<shape>` to the stencil library (named ports as `<constraint name=...>`; monochrome; draw with
  `fillstroke` so the cell colours apply), add its legend name in `DrawioSymbolClassifier`, render the catalogue with
  `drawio_preview.py --library` and look at it.
- Related: `professional-process-overview` (one-sheet A3 PDF/SVG overview), `neqsim-pfd-layout-review` (layout gate),
  `neqsim-dexpi-conformance-validation` (DEXPI P&IDs). Docs: `docs/process/processmodel/drawio_pfd_export.md`.

For MCP, set `includeDrawio` to true inside the `runProcess` definition. Read the per-sheet verdicts before using the compressed editable drawing. The server withholds XML on a failed or unavailable check.

For a working copy, explicitly set both `includeDrawio` and `allowDrawioWarnings`
to true. A WARN result is an editable review copy only. Keep the findings with
the file. Correct them, repeat strict checking and inspect the rendered sheets
before issue. FAIL and UNAVAILABLE still withhold the drawing.
