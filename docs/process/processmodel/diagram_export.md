---
title: Process Flow Diagram (PFD) Export
description: Export deterministic simulator-style PFD topology and Graphviz diagrams from NeqSim process models.
---

NeqSim can export deterministic simulator-style process flow diagrams (PFDs) as Graphviz DOT and,
when Graphviz is installed, SVG or PDF. These exports help inspect simulation topology; they are not
qualified engineering drawings and do not claim ISO 10628 conformance.

For an editable draw.io drawing with ISO 10628-style symbols, phase bands, stream tables and title blocks, use
[`DrawioPfdExporter`](drawio_pfd_export).

For controlled multi-sheet drawing proposals, first create an `EngineeringDiagramDocumentSet` with
`ProcessDiagramDocumentSetAdapter`, then use `NativeEngineeringDiagramRenderer`. The native renderer
does not require Graphviz and emits deterministic vector SVG sheets plus one multi-page PDF from the
same semantic document model. It preserves pinned millimetre positions, protected routes,
reciprocal off-page references, and title/revision metadata. The result remains an engineering
proposal and is not a qualified P&amp;ID or standards-conformance claim. See
[Engineering diagram document and sheet model](../../integration/engineering-diagram-document-model.md).

## Canonical Topology Foundation

Use `ProcessDiagramGraphAdapter` when a downstream renderer or exchange workflow needs a stable,
format-neutral topology before layout:

```java
ProcessDiagramGraphAdapter.Result topology =
    ProcessDiagramGraphAdapter.fromProcessModel(plant, "PLANT-001", "A");

EngineeringGraph graph = topology.getGraph();
String fingerprint = topology.getFingerprint();
List<ProcessDiagramGraphAdapter.Diagnostic> diagnostics = topology.getDiagnostics();
```

The adapter creates one semantic plant graph with explicit area hierarchy, area-qualified equipment
and line identities, ports or nozzles, and distinct material, energy, and signal connection segments.
Shared live streams are represented as cross-area connections, and parallel material streams retain
separate connection identities. Parallel energy and signal declarations are likewise retained when
they use distinct source and target ports. Repeated declarations with the same connection type and
the same port endpoints cannot be distinguished by the current `ProcessConnection` contract; the
adapter retains one connection and emits `DIAGRAM_TOPOLOGY_DUPLICATE_CONNECTION_COLLAPSED` instead
of silently losing the ambiguity. The result owns a deterministic JSON snapshot and returns a
defensive graph copy. Consumers should review structured diagnostics before treating an adaptation
as complete.

### Operating-case enrichment

After a successful simulation, use the opt-in four-argument overload to capture selected current
stream results in the same canonical plant snapshot:

```java
process.run();
ProcessDiagramGraphAdapter.Result operatingSnapshot =
    ProcessDiagramGraphAdapter.fromProcessSystem(
        process, "PLANT-001", "A", "NORMAL-001");
```

The overload works for both `ProcessSystem` and multi-area `ProcessModel`. It creates one stable
plant-wide operating-case node and, when each result is finite and available, three calculation
nodes per registered stream:

- thermodynamic temperature in K;
- absolute pressure in bara; and
- mass flow in kg/s.

Every value names its unit and quantity basis, references its stream and operating case, and carries
`SIMULATION_RESULT` provenance with `CALCULATED` engineering state and
`REVIEW_REQUIRED` approval status. Values are captured only for areas whose latest run completed
successfully. An unrun or failed area remains in the topology and emits
`DIAGRAM_OPERATING_CASE_NOT_SUCCESSFUL` instead of publishing potentially stale values.

The established three-argument overload remains topology-only, so existing fingerprints and
consumers do not acquire simulation values silently. The opt-in five-argument
`Dexpi20ProcessModelWriter.writeAndAssessTopology(...)` overload consumes both the canonical
material projection and matching calculation nodes for one named operating case. It converts K to
degree Celsius and kg/s to kg/hour, keeps bara as absolute bar, records the canonical value source,
and reports omitted values without reading streams as a fallback. Legacy DOT, Graphviz, and DEXPI
compatibility APIs remain unchanged. This adapter is still a shared semantic contract rather than a
rendering or standards-conformance claim.

### Topology-equivalence reference cases

`ProcessDiagramTopologyEquivalenceTest` is the executable baseline for comparing the runnable
`ProcessGraph`, the canonical `EngineeringGraph`, and the current DOT projections. It fixes the
expected directed connectivity for three deliberately small cases:

- a simple feed, heater, and cooler train;
- a branched train with two distinct parallel material streams and a recycle loop; and
- one semantic plant containing upstream and downstream `ProcessSystem` areas joined by a live
  cross-area stream.

Equivalence is semantic rather than text-identical. In particular, the legacy Graphviz view may
retain a named stream as an explicit intermediate node while the canonical graph represents the
same physical connection directly between equipment ports. The reference tests require the same
directional path and multiplicity, including both parallel branches, without changing the existing
DOT serialization. These cases are topology fixtures only; they do not qualify layout, symbols,
drawing metadata, DEXPI round trips, or ISO 10628 conformance.

## Quick Start

```java
// Create and run your process
ProcessSystem process = new ProcessSystem("Gas Processing Plant");
// ... add equipment ...
process.run();

// Export to DOT format (text)
String dot = process.toDOT();

// Or use the diagram exporter for more control
process.createDiagramExporter()
    .setTitle("Gas Processing Plant")
    .setDetailLevel(DiagramDetailLevel.STANDARD)
    .exportSVG(Paths.get("diagram.svg"));
```

## Multi-Area ProcessModel Export

For full plant models built as a `ProcessModel`, NeqSim can generate both a common DOT graph and
one DOT file per process area.

```java
ProcessModel plant = ProcessModel.fromJsonAndRun(modelJsonString);

// Common plant-wide DOT with one cluster per ProcessSystem area.
String commonDot = plant.toDOT();
plant.exportToGraphviz("plant.dot");

// Detailed per-area DOT files written automatically to the directory.
Map<String, Path> areaFiles = plant.exportAreaDOT(Paths.get("plant-diagrams"));
```

The common graph is useful for plotting the whole plant in one view. The per-area files keep large
models readable and are named from the area names, for example `separation.dot` and
`compression.dot`. Cross-area edges are drawn when one `ProcessSystem` consumes a live stream
produced by another area; JSON builder round-trips recreate these shared streams from
`interAreaLinks`.

## Features

### Gravity-Based Layout

The diagram layout follows oil & gas conventions with left-to-right flow:
- **Feed streams** enter from the **left**
- **Products** exit from the **right**
- **Gas equipment** positioned at **top** (compressors, gas coolers)
- **Separators** positioned at **center** (anchor points)
- **Liquid equipment** positioned at **bottom** (pumps, liquid heaters)

### Phase-Aware Stream Styling

Streams are automatically colored based on phase composition:
- **Gas streams**: Light blue (#87CEEB), dashed lines
- **Oil streams**: Brown (#8B4513), solid lines
- **Aqueous streams**: Dodger blue (#1E90FF), solid lines
- **Liquid streams**: Dark blue (#4169E1), solid lines
- **Mixed streams**: Gold (#FFD700), bold lines
- **Recycle streams**: Purple (#9932CC), dashed bold lines

### Separator Outlet Semantics

For two-phase separators, outlets are positioned:
- Gas outlet exits from **top** (north port)
- Liquid outlet exits from **bottom** (south port)
- Feed enters from **side** (west port)

For **three-phase separators** (gas, oil, aqueous), outlets follow gravity:
- Gas outlet exits from **top** (lightest phase)
- Oil outlet exits from **middle/side** (intermediate density)
- Aqueous/water outlet exits from **bottom** (heaviest phase)

### Comprehensive Equipment Support

The diagram system maps common NeqSim equipment types to built-in Graphviz shapes:

#### Separators & Vessels

| Equipment | Shape | Color |
|-----------|-------|-------|
| Separator | Cylinder | Green |
| ThreePhaseSeparator | Cylinder | Green |
| Scrubber | Cylinder | Light Green |
| GasScrubber | Cylinder | Light Green |
| KnockOutDrum | Cylinder | Light Green |
| Flash | Cylinder | Light Green |

#### Columns

| Equipment | Shape | Color |
|-----------|-------|-------|
| DistillationColumn | Tall Cylinder | Green |
| Absorber | Rectangle | Light Green |
| Stripper | Rectangle | Light Green |
| WaterStripperColumn | Rectangle | Light Green |

#### Compressors & Expanders

| Equipment | Shape | Symbol |
|-----------|-------|--------|
| Compressor | Trapezoid | Simulator-style trapezoid |
| CompressorModule | Trapezoid | Simulator-style trapezoid |
| Expander | Inverted Trapezium | Inverted trapezoid |
| TurbineExpander | Inverted Trapezium | Inverted trapezoid |

#### Pumps

| Equipment | Shape | Symbol |
|-----------|-------|--------|
| Pump | Circle with impeller | Circle on triangle base |
| PumpModule | Circle with impeller | Circle on triangle base |
| ESP (Electrical Submersible Pump) | Circle with impeller | Circle on triangle base |

#### Heat Exchangers

| Equipment | Shape | Symbol |
|-----------|-------|--------|
| HeatExchanger | Circle | Simple circle |
| Cooler | Circle | Simple circle |
| Heater | Circle | Simple circle |
| Condenser | Circle | Simple circle |
| Reboiler | Circle | Simple circle |
| MultiStreamHeatExchanger | Circle | Simple circle |
| DirectContactHeater | Circle | Simple circle |

#### Valves

| Equipment | Shape | Symbol |
|-----------|-------|--------|
| ThrottlingValve | Bowtie (▶◀) | Two triangles tip-to-tip |
| ValveMoV | Bowtie (▶◀) | Two triangles tip-to-tip |
| ControlValve | Bowtie (▶◀) | Two triangles tip-to-tip |
| SafetyValve | Bowtie (▶◀) | Two triangles tip-to-tip |
| PressureReliefValve | Bowtie (▶◀) | Two triangles tip-to-tip |
| ESDValve | Bowtie (▶◀) | Two triangles tip-to-tip |
| HIPPSValve | Bowtie (▶◀) | Two triangles tip-to-tip |

#### Reactors

| Equipment | Shape | Color |
|-----------|-------|-------|
| Reactor | Hexagon | Orange |
| GibbsReactor | Hexagon | Orange |
| EquilibriumReactor | Hexagon | Orange |
| ElectrolyzerCell | Hexagon | Light Blue |

#### Other Equipment

| Equipment | Shape | Color |
|-----------|-------|-------|
| Mixer | Triangle | Light Gray |
| Splitter | Inverted Triangle | Light Gray |
| Stream | Ellipse | Light Green |
| Ejector | Pentagon | Light Gray |
| Flare | Diamond | Orange |
| Filter | Rectangle | Tan |
| Membrane | Rectangle | Light Blue |
| Tank | Cylinder | Gray |
| Pipeline | Rectangle | Gray |
| Well | House | Brown |
| GasGenerator/GasTurbine | Octagon | Steel Blue |

#### Control Equipment

| Equipment | Shape | Color |
|-----------|-------|-------|
| Recycle | Rectangle (dashed) | Gray |
| Adjuster | Rectangle (dashed) | Gray |
| Calculator | Rectangle (dashed) | Light Blue |
| Controller | Rectangle (dashed) | Light Yellow |
| SetPoint | Rectangle (dashed) | Light Gray |

### Diagram Styles

Choose a diagram style to match the intended use:

```java
import neqsim.process.processmodel.diagram.DiagramStyle;

ProcessDiagramExporter exporter = new ProcessDiagramExporter(process);
exporter.setDiagramStyle(DiagramStyle.HYSYS);
```

| Style | Description | Stream Color | Background |
|-------|-------------|--------------|------------|
| `NEQSIM` | Default NeqSim style with phase-based coloring | Phase-dependent | White |
| `HYSYS` | HYSYS/UniSim style | Blue (#0066CC) | Light Cyan |
| `PROII` | PRO/II style | Dark Blue (#003366) | White |
| `ASPEN_PLUS` | Aspen Plus style | Blue (#0066FF) | Light Gray |
| `ISO_10628` | Engineering SVG with catalogue symbols | Dark, dashed recycle highlights | White |

### Engineering SVG for notebooks

Select `DiagramStyle.ISO_10628` on a solved process and render with Graphviz `dot` on PATH.
The SVG uses NeqSim's own [ISO 10628-2](https://www.iso.org/standard/51841.html)-inspired vector catalogue.
It is a simulation view. Review routing, operating data and symbol choices before engineering use.

```python
from IPython.display import SVG, display
from neqsim import jneqsim

diagram = jneqsim.process.processmodel.diagram
exporter = plant.createDiagramExporter()
exporter.setDiagramStyle(diagram.DiagramStyle.ISO_10628)
exporter.setShowStreamValues(True)
display(SVG(str(exporter.toSVG())))
```

In the [separation and compression notebook](https://github.com/EvenSol/NeqSim-Colab/blob/b2d892f4c5091181b45c16ab6a1cca986aa6230b/notebooks/process/process_flow_diagram.ipynb),
use `pfd(plant, "ENGINEERING", style="ISO_10628").toSVG()` with a build containing this style.
[Open the full-size example SVG](separation_graphviz.svg). For a crowded train, set `values=False` in the helper
and present the stream data separately.

The exporter orders gas takeoffs first, uses connectivity for ranks and omits the phase colour legend.
Supported symbols include vertical and horizontal vessels, compressors, pumps, single-stream heaters and coolers,
and control, check and shutdown valves. Multi-stream exchangers retain their port tables. Other units use
labelled blocks or stream arrows. Graphviz routes polylines and may still introduce crossings on complex flowsheets.

Use `toSVG()` or `exportSVG(path)` for the vector symbols. Plain DOT, PNG, PDF and unrecognised Graphviz SVG
markup retain compact equipment codes. The default style remains `NEQSIM`.

### Simulator equipment symbols

Equipment symbols follow oil & gas PFD conventions:

| Equipment | Symbol | Description |
|-----------|--------|-------------|
| **Valve** | ▶◀ | Bowtie - two triangles tip-to-tip |
| **Heater/Cooler** | ○ | Simple circle |
| **Pump** | ○ on ▽ | Circle with impeller on triangle |
| **Compressor** | ⌂ | Trapezoid shape |
| **Mixer** | ▶ | Right-pointing triangle |
| **Splitter** | ◀ | Left-pointing triangle |
| **Separator** | ▭ | Vertical cylinder |

### Recycle Stream Highlighting

Anti-surge loops and recycle streams are automatically detected and highlighted:
- Distinct purple color (#9932CC)
- Dashed bold line style
- Backward constraint disabled (allows reverse flow in layout)
- Recycle indicator "(R)" in stream tables

### Stream Value Display

Two display modes for process values:

#### Simple Text Labels
```java
exporter.setShowStreamValues(true)
        .setUseStreamTables(false);
```
Shows: `Stream Name\n25.0°C, 50.0 bar\n1000 kg/hr`

#### HTML Table Labels
```java
exporter.setShowStreamValues(true)
        .setUseStreamTables(true);
```
Generates HTML tables with:
- Stream name header
- Temperature (T)
- Pressure (P)
- Flow rate (F)

### Control Equipment Filtering

Control equipment (Recycle, Adjuster, Calculator, etc.) can be hidden for cleaner diagrams:
```java
exporter.setShowControlEquipment(false);
```

## Detail Levels

Three detail levels are available:

### CONCEPTUAL
- A cooler feeding a two-phase separator whose gas outlet feeds one compressor appears as a single compression stage. Its tooltip lists the three units. Shared gas outlets and branched cooler outlets stay explicit.
- A single-inlet, single-outlet throttling valve on a forward material path folds into the following unit. Terminal and recycle valves stay visible.
- External connections, including scrubber liquid outlets and recycles, keep their direction. Grouped diagrams use connectivity for layout instead of equipment-level ranks and clusters.
- Use ENGINEERING or DEBUG to inspect individual units. The [draw.io exporter](drawio_pfd_export.md) has separate detail settings.
- No process conditions
- Ideal for teaching, AI agents, documentation

### ENGINEERING
- Full PFD with process data
- Temperature and pressure shown
- Flow rates included
- Equipment specifications
- Ideal for engineering review

### DEBUG
- Maximum detail
- Full stream compositions
- Solver convergence info
- Recycle loop indicators
- Ideal for troubleshooting

## API Reference

### ProcessSystem Methods

```java
// Quick DOT export
String dot = process.toDOT();

// DOT export with specific detail level
String dot = process.toDOT(DiagramDetailLevel.CONCEPTUAL);

// Full-featured exporter
ProcessDiagramExporter exporter = process.createDiagramExporter();

// Direct SVG/PNG export (requires Graphviz)
process.exportDiagramSVG(Path.of("diagram.svg"));
process.exportDiagramPNG(Path.of("diagram.png"));
```

### ProcessDiagramExporter Configuration

```java
ProcessDiagramExporter exporter = new ProcessDiagramExporter(process)
    .setTitle("My Process")
    .setDiagramStyle(DiagramStyle.HYSYS)  // NEQSIM, HYSYS, PROII, ASPEN_PLUS, ISO_10628
    .setDetailLevel(DiagramDetailLevel.ENGINEERING)
    .setVerticalLayout(false)   // LR layout (left-to-right flow) - default
    .setUseClusters(true)       // Group equipment by role
    .setShowLegend(true)        // Include legend
    .setShowStreamValues(true)  // Show T/P/F on streams
    .setUseStreamTables(false)  // Use HTML tables (true) or text (false)
    .setHighlightRecycles(true) // Highlight recycle streams
    .setShowControlEquipment(true)  // Show/hide control equipment
    .setShowDexpiMetadata(true);    // Show DEXPI line numbers/fluid codes

// Export options
String dot = exporter.toDOT();
exporter.exportDOT(Path.of("diagram.dot"));
exporter.exportSVG(Path.of("diagram.svg"));  // Requires Graphviz
exporter.exportPNG(Path.of("diagram.png"));  // Requires Graphviz
exporter.exportPDF(Path.of("diagram.pdf"));  // Requires Graphviz
```


## Rendering DOT Files

The DOT format can be rendered using Graphviz:

```bash
# Install Graphviz (if needed)
# Windows: choco install graphviz
# macOS: brew install graphviz
# Linux: apt-get install graphviz

# Render to SVG
dot -Tsvg process.dot -o process.svg

# Render to PNG
dot -Tpng process.dot -o process.png

# Render to PDF
dot -Tpdf process.dot -o process.pdf
```

## Example: Gas Separation Process

```java
// Create fluid
SystemInterface fluid = new SystemSrkEos(298.0, 50.0);
fluid.addComponent("methane", 0.7);
fluid.addComponent("ethane", 0.15);
fluid.addComponent("propane", 0.1);
fluid.addComponent("n-butane", 0.05);
fluid.setMixingRule("classic");

// Build process
ProcessSystem process = new ProcessSystem("Gas Separation");

Stream feed = new Stream("Well Fluid", fluid);
feed.setFlowRate(5000.0, "kg/hr");
feed.setTemperature(60.0, "C");
feed.setPressure(80.0, "bara");
process.add(feed);

Separator hpSep = new Separator("HP Separator", feed);
process.add(hpSep);

Compressor comp = new Compressor("Export Compressor", hpSep.getGasOutStream());
comp.setOutletPressure(120.0, "bara");
process.add(comp);

Cooler cooler = new Cooler("Gas Cooler", comp.getOutletStream());
cooler.setOutTemperature(40.0, "C");
process.add(cooler);

Pump pump = new Pump("Oil Pump", hpSep.getLiquidOutStream());
pump.setOutletPressure(60.0, "bara");
process.add(pump);

process.run();

// Export diagram
process.createDiagramExporter()
    .setTitle("Gas Separation Process")
    .setDetailLevel(DiagramDetailLevel.ENGINEERING)
    .exportSVG(Path.of("gas_separation.svg"));
```

This generates a configured simulator-style PFD with:

- Compressor and cooler at top (gas section)
- Separator in center
- Pump at bottom (liquid section)
- Correct stream colors and port positions

## Example: Three-Phase Separation

```java
// Create three-phase fluid (gas, oil, water)
SystemInterface fluid = new SystemSrkEos(298.0, 50.0);
fluid.addComponent("methane", 0.5);
fluid.addComponent("n-heptane", 0.3);
fluid.addComponent("water", 0.2);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);

// Build process
ProcessSystem process = new ProcessSystem("Production Separation");

Stream feed = new Stream("Well Fluid", fluid);
feed.setFlowRate(5000.0, "kg/hr");
feed.setTemperature(60.0, "C");
feed.setPressure(80.0, "bara");
process.add(feed);

// Three-phase separator
ThreePhaseSeparator separator = new ThreePhaseSeparator("Production Separator", feed);
process.add(separator);

// Gas compression
Compressor gasCompressor = new Compressor("Gas Compressor", separator.getGasOutStream());
gasCompressor.setOutletPressure(120.0, "bara");
process.add(gasCompressor);

// Oil export pump
Pump oilPump = new Pump("Oil Pump", separator.getOilOutStream());
oilPump.setOutletPressure(60.0, "bara");
process.add(oilPump);

// Produced water handling
Pump waterPump = new Pump("Water Pump", separator.getWaterOutStream());
waterPump.setOutletPressure(10.0, "bara");
process.add(waterPump);

process.run();

// Export diagram
process.createDiagramExporter()
    .setTitle("Production Separation")
    .setDetailLevel(DiagramDetailLevel.ENGINEERING)
    .exportSVG(Path.of("production_separation.svg"));
```

This generates a PFD where the three-phase separator shows:
- Gas outlet at top → compressor (gas section)
- Oil outlet at side → oil pump (liquid section)
- Water outlet at bottom → water pump (liquid section)

Each stream is color-coded by phase type for easy identification.

## Example: Compressor Anti-Surge System

```java
// Create gas fluid
SystemInterface gas = new SystemSrkEos(298.0, 50.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.1);
gas.setMixingRule("classic");

// Build process with recycle
ProcessSystem process = new ProcessSystem("Compressor Station");

Stream feed = new Stream("Feed Gas", gas);
feed.setFlowRate(1000.0, "kg/hr");
feed.setTemperature(25.0, "C");
feed.setPressure(50.0, "bara");
process.add(feed);

// Mixer for recycle
Mixer suctionMixer = new Mixer("Suction Mixer");
suctionMixer.addStream(feed);
process.add(suctionMixer);

// Main compressor
Compressor compressor = new Compressor("Main Compressor", suctionMixer.getOutletStream());
compressor.setOutletPressure(100.0, "bara");
process.add(compressor);

// Anti-surge splitter
Splitter splitter = new Splitter("Discharge Splitter", compressor.getOutletStream(), 2);
splitter.setSplitFactors(new double[] {0.9, 0.1});
process.add(splitter);

// Anti-surge recycle
Recycle recycle = new Recycle("Anti-Surge Recycle");
recycle.addStream(splitter.getSplitStream(1));
recycle.setOutletStream(suctionMixer.getOutletStream());
process.add(recycle);

process.run();

// Export with recycle highlighting
process.createDiagramExporter()
    .setTitle("Compressor Anti-Surge System")
    .setDetailLevel(DiagramDetailLevel.ENGINEERING)
    .setHighlightRecycles(true)    // Purple dashed lines for recycles
    .setShowStreamValues(true)
    .exportSVG(Path.of("anti_surge.svg"));
```

This generates a PFD with:
- Recycle stream highlighted in purple with dashed bold lines
- Recycle equipment visible (or hidden with `setShowControlEquipment(false)`)
- Legend includes recycle stream indicator

## DEXPI Integration

The diagram system integrates with DEXPI (Data Exchange in the Process Industry) for importing
P&ID data and generating PFD diagrams from industry-standard data exchange files.

### One-Step Import and Diagram

```java
// Import DEXPI XML and create pre-configured diagram exporter
ProcessDiagramExporter exporter = DexpiDiagramBridge.importAndCreateExporter(
    Paths.get("plant.xml"));

// DEXPI metadata (line numbers, fluid codes) shown in labels by default
exporter.exportDOT(Paths.get("diagram.dot"));
exporter.exportSVG(Paths.get("diagram.svg"));  // Requires Graphviz
```

### Full Round-Trip Workflow

```java
// Import DEXPI → run simulation → generate diagram → export enriched DEXPI
ProcessSystem system = DexpiDiagramBridge.roundTrip(
    Paths.get("input.xml"),     // Input DEXPI P&ID file
    Paths.get("diagram.dot"),   // Output diagram
    Paths.get("output.xml"));   // Re-exported DEXPI with simulation results
```

### DEXPI Metadata in Labels

Equipment imported from DEXPI files displays P&ID reference information:
- **Line numbers** - Cross-reference to P&ID line designations
- **Fluid codes** - Process fluid identification
- **Tag names** - Equipment tag from original P&ID

```java
// Enable/disable DEXPI metadata display
exporter.setShowDexpiMetadata(true);
```

### Creating Exporters for DEXPI-Imported Processes

```java
// Standard exporter with DEXPI features enabled
ProcessDiagramExporter exporter = DexpiDiagramBridge.createExporter(system);

// Detailed exporter with full operating conditions
ProcessDiagramExporter detailed = DexpiDiagramBridge.createDetailedExporter(system);
```

See [DEXPI XML Reader](../../integration/dexpi-reader) for complete DEXPI import/export documentation.

## Customization

### Custom Layout Policy

```java
PFDLayoutPolicy customPolicy = new PFDLayoutPolicy();
// Policy automatically classifies equipment by type

ProcessDiagramExporter exporter = new ProcessDiagramExporter(process, customPolicy);
```

### Equipment Visual Styles

Visual styles are defined in `EquipmentVisualStyle` with defaults for all common equipment types. The style includes:
- Graphviz shape
- Fill color
- Border color
- Font color
- Width and height

## Architecture

The diagram export system consists of:

1. **ProcessDiagramExporter** - Main entry point for diagram generation
2. **PFDLayoutPolicy** - Layout intelligence layer with gravity logic
3. **EquipmentRole** - Classification of equipment by function
4. **DiagramDetailLevel** - Control over information density
5. **EquipmentVisualStyle** - Visual styling for equipment types (unified with EquipmentEnum)
6. **DexpiDiagramBridge** - Integration bridge for DEXPI P&ID data exchange

## Design Philosophy

> NeqSim's simulator-style PFD layout is computed from deterministic rules.

The layout intelligence layer applies configured visual conventions:

1. Gravity logic (gas up, liquid down)
2. Functional zoning (separation center, gas upper, liquid lower)
3. Equipment semantics (separator outlets positioned correctly)
4. Stable layout (same model → same diagram)

This approach produces diagrams that are:

- Deterministic (same input → same output)
- Suitable for simulation-topology review and documentation drafts
- Available for downstream machine processing as DOT
