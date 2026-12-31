# Equipment category to symbol map (psr_diagrams)

Symbols are schematic and follow the ISO 10628-2 / ISO 14617 conventions in spirit. Conformance is not
claimed and every drawing says so.

The class decides the symbol. `psr_symbols.find_symbol` looks up the exact class, then its superclasses, in
`devtools/psr_templates/equipment_symbols.json`. That file holds the rules of the Java class `DrawioSymbolClassifier`, so
the draw.io export follows the same map. To add a class, add a Java rule and copy the file that
`DrawioSymbolMapExportTest` writes. The category (`psr_extract.classify`) selects the calculations, and is used for the
symbol only when the class has no rule.

| Category or type | Symbol | Notes |
|---|---|---|
| separator (2-phase) | horizontal vessel (capsule) | outlets ordered by dominant phase: gas top, hydrocarbon liquid middle, aqueous bottom |
| separator (three-phase) | horizontal vessel with weir | class name contains `ThreePhase` |
| separator (scrubber) | vertical vessel with demister marks | class name contains `Scrubber` |
| compressor | circle with converging lines (centrifugal), dashed shaft-power stub, "driver (not modelled)" | efficiency and power on the data lines |
| expander | mirrored compressor symbol | |
| pump | circle with triangle | |
| heater / cooler / exchanger | circle with zig-zag coil, dashed utility stubs "heating utility" / "cooling utility" | the medium is never named unless modelled |
| valve | bow-tie | |
| mixer | vertical header bar that grows with the number of inlets | |
| splitter | filled dot (tee), header bar above three outlets | |
| ejector | nozzle and diffuser double trapezoid | |
| tray column, extractor | tall rectangle with tray lines | |
| absorber, packed column | tall rectangle with two packed beds | gas in near the bottom, solvent in near the top |
| amine regenerator | tray column with overhead condenser and reboiler | rich solvent in near the top; reboiler duty and temperature and lean/rich loading under the tag |
| adsorber, filter, membrane, hydrocyclone, conical or vertical vessel, tank | own symbol | |
| kettle reboiler, fired heater, furnace, stirred reactor | own symbol | |
| safety, control, check and on/off (ESD, PSD, HIPPS, blowdown) valve, rupture disc, orifice | own symbol | balanced as a valve |
| steam turbine, turbo-expander with compressor, motor, generator, electrolyzer | own symbol | |
| manifold, flare, well, reservoir, chemical injection | own symbol | |
| package or system | box with dashed inner frame | the type is written under the tag; not flagged |
| recycle | small dashed circle "R" | numerical convergence element, not plant equipment |
| other | rectangle | flagged by `EQ-GENERIC-SYMBOL`; the allowed boxes are listed in `psr_symbols.BOXED_SYMBOLS` |

Line and label conventions: process streams solid with arrowheads and a numbered diamond (`S001`) on the
longest segment; boundary feeds/products carry the stream label; off-page connectors carry sheet number, other
drawing number and stream number; utility and shaft-power interfaces dashed; recycles and back flows routed in
lanes above/below the drawing; legend lists only the symbols used on the sheet; notes state the unmodelled
systems and that pressures are absolute.
