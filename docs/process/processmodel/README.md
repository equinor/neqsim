---
title: Process System and Flowsheet Management
description: This folder contains documentation for process system and flowsheet management in NeqSim.
---

This folder contains documentation for process system and flowsheet management in NeqSim.

## Contents

| Document | Description |
|----------|-------------|
| [ProcessSystem](process_system) | Main process system class and execution strategies |
| [ProcessModel](process_model) | Multi-process coordination and management |
| [ProcessModule](process_module) | Modular process units |
| [Graph-Based Simulation](graph_simulation) | Graph-based execution and optimization |
| [PFD Diagram Export](diagram_export) | Deterministic simulator-style process flow diagram export |
| [draw.io PFD Export](drawio_pfd_export) | Editable black-and-white draw.io PFDs with ISO 10628-style symbols for ProcessSystem, ProcessModel and DEXPI; instruments, control loops and safety systems as options |
| [draw.io PFD Symbol Map](drawio_pfd_symbols) | Which symbol each NeqSim unit operation gets, with its standard basis |
| [Architecture & DEXPI](DIAGRAM_ARCHITECTURE_DEXPI_SYNERGY) | Diagram architecture and DEXPI integration |
| [Low-Flow Section Bypass](low_flow_bypass) | Auto-bypass / manual deactivation of low-flow sections and feed-flow configuration patterns |
| [Parallel Scenario Sweeps](parallel_scenario_sweeps) | Safe clone-and-run pattern for running parameter sweeps / DoE scenarios in parallel |
| [Run Status](run_status) | Detect failed runs and identify the failing unit via structured RunStatus / UnitRunStatus |
| [Process Serialization](../../simulation/process_serialization) | Saving and loading process models |

---

## Overview

The `processmodel` package provides the framework for building and executing process simulations:

- **ProcessSystem**: Container for process equipment and execution engine
- **ProcessModule**: Encapsulated process modules for reuse
- **ProcessGraph**: Graph-based execution for complex flowsheets

---

## Execution Strategies

NeqSim provides multiple execution strategies optimized for different process types:

| Method | Best For | Description |
|--------|----------|-------------|
| `run()` | General use | Sequential execution (or optimized if enabled) |
| `runOptimized()` | **Recommended** | Auto-selects best strategy based on topology |
| `runParallel()` | Feed-forward processes | Maximum parallelism for no-recycle processes |
| `runHybrid()` | Complex processes | Parallel feed-forward + iterative recycle |

### Enabling Optimized Execution by Default

For best performance, enable optimized execution so `run()` automatically uses the best strategy:

```java
process.setUseOptimizedExecution(true);
process.run();  // Now uses runOptimized() internally
```

**Typical performance improvements:**
- Feed-forward processes: 40-57% speedup with parallel execution
- Processes with recycles: 28-38% speedup with hybrid execution

---

## Quick Start

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.separator.Separator;

// Create process system
ProcessSystem process = new ProcessSystem();

// Add equipment
process.add(feedStream);
process.add(separator);
process.add(compressor);

// Run simulation (recommended - auto-optimized)
process.runOptimized();

// Get results
process.display();
```

---

## Analyzing Process Topology

```java
// Check if process has recycles
boolean hasRecycles = process.hasRecycleLoops();

// Get execution partition analysis
System.out.println(process.getExecutionPartitionInfo());
```

---

## Saving and Loading

ProcessSystem and ProcessModel support saving to compressed `.neqsim` files and JSON state files:

```java
// Save process
process.saveToNeqsim("my_process.neqsim");

// Load process
ProcessSystem loaded = ProcessSystem.loadFromNeqsim("my_process.neqsim");

// Save multi-process model
model.saveToNeqsim("field_model.neqsim");
ProcessModel loaded = ProcessModel.loadFromNeqsim("field_model.neqsim");
```

For full documentation, see [Process Serialization Guide](../../simulation/process_serialization).

---

## Related Documentation

- [Equipment Overview](../equipment/) - Process equipment
- [Controllers](../controllers) - Control systems
- [Safety Systems](../safety/) - Safety equipment
- [Process Serialization](../../simulation/process_serialization) - Save/load processes
- [DEXPI Integration](../../integration/dexpi-reader) - DEXPI P&ID data exchange

## Checking transient balances across process areas

`LargePlantTransientBalanceTest` exercises independent rich-gas trains. The fixture uses SRK with methane, ethane, propane and n-heptane mole fractions of 0.78, 0.08, 0.06 and 0.08. Each feed starts at 35 bara and 303.15 K. Flow rises from 10 to 10.5 kg/s at 5 seconds and returns to 10 kg/s at 15 seconds. A sampled pressure controller adjusts the compressor discharge setting on the next step.

In the original refinement case the separator is the only inventory in each train. The compressor, cooler and 5 km export pipe process the starting gas withdrawal. The pump sends 90% of the liquid to export and returns 10% through a valve. The recycle and mixer run before the separator integrates. This ordering lets the separator receive the return generated from the same interval's withdrawals. The valve outlet must already be flashed when direct recycle transfer is enabled.

The test skips the first second of inventory initialization. At each later step, it compares the change in vessel mass and component moles with feed less external products. The energy audit counts inlet enthalpy, signed cooler duty and shaft work, subtracts both product enthalpies and includes the change in kinetic energy across the horizontal pipe. Limits are 0.001% of interval feed for mass and each component and 0.01% of interval shaft work for energy. The separator uses a conservative energy tolerance of `1e-9` because averaging over the full pulse can hide individual excursions.

Run the slow and benchmark cases together from the repository root with `./mvnw -pl :neqsim-process -Dtest=LargePlantTransientBalanceTest -DexcludedTestGroups= test`. The slow case checks pressure agreement between one and two areas and verifies their clocks. The benchmark compares eight trains at 1, 0.5 and 0.25 seconds with a 1% pressure tolerance at matching times. These refinement checks cover explicit stepping with an algebraic pipe.

The additional line-pack cases extend each export with a horizontal 10 km [compositional pipe](../compositional-linepack-pipe) of 0.3 m internal diameter, four sections and at most 0.5 s per internal step. The pipe exchanges heat with a 288.15 K environment at 2 W/(m² K) and includes steel wall storage. Initial delivery is held fixed except for shut-in from 8 to 12 seconds. The slow test runs one train for 18 seconds and the benchmark runs eight for 40 seconds at 1 s intervals.

The combined balance adds the pipe inventory change to the vessel change and replaces the intermediate gas product with integrated delivery. It includes heat into the line and the upstream pipe kinetic correction. Component moles are converted to kilograms with each component's molar mass. The same relative limits apply to each interval and the running totals. The line receives the export stream with no pressure feedback upstream. This tests inventory accounting and restart under prescribed demand. It does not qualify hydraulic coupling, parallel execution or adaptive rollback.
