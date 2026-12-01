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
