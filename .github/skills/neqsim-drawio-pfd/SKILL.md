---
name: neqsim-drawio-pfd
description: "Editable draw.io / diagrams.net process flow diagrams from a NeqSim ProcessSystem, multi-area ProcessModel or DEXPI P&ID: black-and-white ISO 10628-style symbols for every unit operation, phase bands, stream numbers, sensible multi-sheet split with off-page connectors, stream data sheets, legend and title block. USE WHEN: 'generate draw.io file', 'draw the process in draw.io/diagrams.net', 'professional PFD of this model'."
last_verified: "2026-11-30"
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

Python (neqsim-python, same class):

```python
from neqsim import jneqsim
from java.nio.file import Paths
exporter = jneqsim.process.processmodel.diagram.DrawioPfdExporter(process)
exporter.setTitle("Gas compression and export").setDrawingNumber("PFD-230").export(Paths.get("gas_compression.drawio"))
```

Options: `setColorMode(ColorMode.PHASE_COLOR)` (lines coloured by phase; only on request),
`setPageFormat(PageFormat.A3|A2|A1)` (A3 landscape default; a larger sheet is chosen only if the content does not
fit), `setMaxEquipmentPerSheet(n)` (default 14), `setIncludeStreamTables`, `setIncludeComposition`,
`setIncludeOverview` (block-flow overview for a `ProcessModel`), `setStatus`, `setDate`.

### What the exporter does for you

| Topic | Behaviour |
|---|---|
| Unit operations | `DrawioSymbolClassifier` maps **every** NeqSim unit operation (test-enforced): equipment -> symbol; `Stream` -> line or battery-limit terminal; `Recycle`, `Adjuster`, `SetPoint`, calculators, fitters -> not drawn, the line passes through and the notes list them; analysis objects (release inventories, cement models, umbilicals) -> listed in the notes. New subclasses inherit the parent's symbol. |
| Symbols | `src/main/resources/neqsim/process/processmodel/diagram/neqsim-iso10628-pfd-symbols.xml` (draw.io stencil format, ~70 symbols). Embedded per cell, so the file opens anywhere. Name rules: *scrubber/knock/kod* -> scrubber, *choke* -> adjustable choke, vertical separators -> vertical vessel. |
| Layout | Left-to-right ranks; gas band on top, oil/mixed in the middle, water at the bottom. Gas leaves vessels at the top, oil at the side, water at the bottom; absorber gas enters low and solvent high; second inlets of vessels enter at the top-left or lower side; recycles are routed in lanes outside the main flow; symbols stacked in one column are staggered so nozzle lines do not overlap. |
| Sheets | An area is split at the rank with the fewest crossing lines when width, height or the equipment limit is exceeded; a tiny last sheet is merged back. A `ProcessModel` gives an overview BFD, then the sheets of each area in model order. Every cut line ends in a reciprocal off-page connector pair: drawing number inside, destination equipment (and area) above, same stream number on both sides. |
| Lines | Main process lines heavier than symbol outlines; energy lines thin and dashed; filled arrowheads; stream number in a diamond on every process line. |
| Furniture | Frame, legend of the symbols used on the sheet, notes (units, not-drawn blocks, recycles, what is not modelled), ISO 7200-style title block (owner, title, document type, drawing number, sheet n of N, revision, date, status). |
| Stream data | Heat and material balance sheets per area with the same numbers: from/to, phase, vapour fraction, T (deg C), P (bara), mass and molar flow, molar mass, overall composition mol%. Generic names such as `gasOutStream` are shown as `<equipment> gas`. |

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

## Verify before delivering (mandatory)

1. Model solved, mass balance closed, `exporter.getWarnings()` empty (or each warning explained).
2. Render and look at every page without draw.io:
   `<python> .github/skills/neqsim-drawio-pfd/scripts/drawio_preview.py case.drawio review/`
   (PNG per page; `--library <symbols.xml>` renders the symbol catalogue). The preview approximates draw.io routing.
3. Check: each phase outlet leaves at the right nozzle; recycles are visible; no symbol overlaps; every off-page
   connector has a partner with the same stream number; the stream table matches the simulation; legend lists only
   symbols on the sheet.
4. Where automatic routing crosses badly, either change the model order/tags/symbols and re-export, or move symbols
   in draw.io (connections stay attached) and say so.
5. Deliver the `.drawio` plus the preview PNGs; report model, case, sheets, warnings, what was checked and what still
   needs engineering review.

## Extending

- New unit operation: add a rule in `DrawioSymbolClassifier` (simple class name -> symbol, description). The test
  `DrawioPfdExporterTest.everyUnitOperationHasADrawingRule` fails until you do.
- New symbol: add a `<shape>` to the stencil library (named ports as `<constraint name=...>`; monochrome; draw with
  `fillstroke` so the cell colours apply), add its legend name in `DrawioSymbolClassifier`, render the catalogue with
  `drawio_preview.py --library` and look at it.
- Related: `professional-process-overview` (one-sheet A3 PDF/SVG overview), `neqsim-pfd-layout-review` (layout gate),
  `neqsim-dexpi-conformance-validation` (DEXPI P&IDs). Docs: `docs/process/processmodel/drawio_pfd_export.md`.
