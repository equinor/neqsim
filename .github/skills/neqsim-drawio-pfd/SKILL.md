---
name: neqsim-drawio-pfd
description: Generate and validate an editable draw.io or diagrams.net file from a NeqSim process, including requests to "generate draw.io file", "generate process in draw.io", or export a PFD with equipment symbols, recycle loops, stream conditions and composition.
---

# Editable draw.io process diagrams

1. Resolve the source process. Reuse the supplied model or build and run the requested NeqSim case. For an illustrative request, state the assumptions. Confirm convergence, external material balance and both ends of each physical recycle before reporting calculated data.
2. Use `devtools/pfd_diagram.py` to build the editable layout source (`.layout.json`) from the actual topology. Reuse existing layout and geometry when available. DEXPI can be a topology source after its equipment, ports and links are reconciled with the model.
3. Put the gas train on top, left to right. Put oil and water on separate lower routes. Draw separation vessels horizontally and gas scrubbers vertically, including three-phase scrubbers. Identify service from the process so a scrubber implemented with a separator class still draws vertically. Route gas from a top nozzle initially upwards, oil or condensate from a side nozzle initially outwards, and water from a bottom nozzle initially downwards. Anchor connectors to the vessel outline and check the first segment of every outlet, including zero-flow outlets. Use distinct ports and stream IDs for gas, oil and water on three-phase separators and three-phase scrubbers, including modeled zero-flow outlets. When a separator or scrubber has multiple modeled inlets, draw the main feed and each independent return on the same inlet side, staggered vertically with the main feed above the return. Give each inlet its own attached arrow and stream ID. If the model or piping documentation shows an upstream junction or mixer, show that junction and a single downstream connection. Treat PFD port positions as schematic and use documented nozzle locations for P&IDs. Keep physical recycle loops, route them outside the main train and use the layout role `recycle`. Omit numerical tear blocks while retaining their physical connections.
4. Choose symbols by function, actual construction and orientation. Use ISO 10628-2 or an approved project symbol library where available. Treat the writer's shipped shapes as illustrative. Record unresolved symbol choices and never infer ISO compliance or substitute an unknown valve, instrument or safety device automatically.
5. Add a `tables` array to the layout JSON. Each table has a `title`, `columns` (array of column headings) and `rows` (array of arrays). Supply stream conditions and overall molar composition in separate tables with the same IDs as the PFD. Use mass flow, pressure and temperature with explicit units. Verify full compositions sum to 100 mol-% before rounding. Label phase compositions separately and leave unavailable entries blank. Include the case and revision in the source layout.
6. Run the existing `neqsim pfd-check case.layout.json --out-dir review` gate and inspect the drawing. Export with:

   ```sh
   python3 .github/skills/neqsim-drawio-pfd/scripts/export_drawio.py case.layout.json case.drawio
   ```

7. Check the output in draw.io if available. Move a symbol and confirm its attachments, then check the phase outlets, recycle paths and tables. State what was verified and deliver the `.drawio` file. If the model was supplied without results, identify the data still required and mark the document draft.

## Project-reviewed symbol libraries

The built-in symbols are illustrative. For a standards-controlled deliverable, attach a `drawio_symbol` object to each equipment node in the layout JSON and run the exporter with `--require-reviewed-symbols`. Each object requires:

- `standard`, `edition` and `reference` for the exact symbol or approved project convention.
- `source` and `reviewed_by` for the authorized project symbol library and engineering review.
- Exactly one of `stencil` (self-contained draw.io shape XML) and `native_shape` (an exact `mxgraph.pid.*` Process Engineering shape key). Use the same orientation and normalized port positions as the layout.

Maintain class-to-symbol mappings in the project library and override where the physical equipment or service differs from the Java class default. A supplied stencil can support equipment outside the illustrative families. Class presence in NeqSim alone does not verify its symbol or drawing conventions. Review the finished sheet against the applicable standards and check all ports, pipelines and instruments. The strict flag checks completeness of equipment symbol provenance; it does not certify the drawing.

To reuse symbols, define a top-level `drawio_symbol_catalog` object keyed by project symbol ID. Set each node's `drawio_symbol` to that ID. Inline objects remain supported. For a native symbol, enable [Process Engineering shapes](https://www.drawio.com/docs/diagram-types/engineering-process-flow-diagrams/), place the chosen symbol, copy its exact `shape` value from the editor, and verify it against the specified standard and project convention before registering it. An editor library name is not evidence of ISO conformity.

For new catalogue entries, open a generated diagram in the supported draw.io version, verify the silhouette and connection anchors, and check three-phase and recycle ports wherever applicable. Record the render review separately from the layout check. Do not mark a catalogue family complete until its variants and device-specific port requirements are reviewed.
