---
name: neqsim-drawio-pfd
description: Generate and validate an editable draw.io or diagrams.net file from a NeqSim process, including requests to "generate draw.io file", "generate process in draw.io", or export a PFD with equipment symbols, recycle loops, stream conditions and composition.
---

# Editable draw.io process diagrams

1. Resolve the source process. Reuse the supplied model or build and run the requested NeqSim case. For an illustrative request, state the assumptions. Confirm convergence, external material balance and both ends of each physical recycle before reporting calculated data.
2. Use `devtools/pfd_diagram.py` to build the editable layout source (`.layout.json`) from the actual topology. Reuse existing layout and geometry when available. DEXPI can be a topology source after its equipment, ports and links are reconciled with the model.
3. Put the gas train on top, left to right. Put oil and water on separate lower routes. Use distinct ports and stream IDs for gas, oil and water on three-phase separators and three-phase scrubbers, including modeled zero-flow outlets. Keep physical recycle loops, route them outside the main train and use the layout role `recycle`. Omit numerical tear blocks while retaining their physical connections.
4. Choose symbols by function, actual construction and orientation. Use ISO 10628-2 or an approved project symbol library where available. Treat the writer's shipped shapes as illustrative. Record unresolved symbol choices and never infer ISO compliance or substitute an unknown valve, instrument or safety device automatically.
5. Add a `tables` array to the layout JSON. Each table has a `title`, `columns` (array of column headings) and `rows` (array of arrays). Supply stream conditions and overall molar composition in separate tables with the same IDs as the PFD. Use mass flow, pressure and temperature with explicit units. Verify full compositions sum to 100 mol-% before rounding. Label phase compositions separately and leave unavailable entries blank. Include the case and revision in the source layout.
6. Run the existing `neqsim pfd-check case.layout.json --out-dir review` gate and inspect the drawing. Export with:

   ```sh
   python3 .github/skills/neqsim-drawio-pfd/scripts/export_drawio.py case.layout.json case.drawio
   ```

7. Check the output in draw.io if available. Move a symbol and confirm its attachments, then check the phase outlets, recycle paths and tables. State what was verified and deliver the `.drawio` file. If the model was supplied without results, identify the data still required and mark the document draft.
