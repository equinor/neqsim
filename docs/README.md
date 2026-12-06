---
title: NeqSim Documentation
description: Comprehensive Java library for thermodynamic, physical property, and process simulation. Includes guides for all major packages and application development.
---


**NeqSim** (Non-Equilibrium Simulator) is a comprehensive Java library for thermodynamic, physical property, and process simulation. This documentation covers all major packages and provides detailed guides for developing applications.

---

## Quick Start

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Runs a basic SRK TP-flash and validates its gas-state screening results.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class NeqSimQuickStart {
  private static final Logger logger = LogManager.getLogger(NeqSimQuickStart.class);

  /** Utility class. */
  private NeqSimQuickStart() {}

  /**
   * Run the quick-start flash and fail closed if its gas-state results are invalid.
   *
   * @param args command-line arguments; unused
   */
  public static void main(String[] args) {
    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.05);
    gas.addComponent("propane", 0.03);
    gas.addComponent("CO2", 0.02);
    gas.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(gas);
    operations.TPflash();
    gas.initProperties();

    double density = gas.getDensity("kg/m3");
    double compressibility = gas.getZ();
    require(Double.isFinite(density) && density > 0.0 && density < 200.0,
        "Gas density left the validated 0-200 kg/m3 screening range");
    require(Double.isFinite(compressibility) && compressibility > 0.0 && compressibility < 2.0,
        "Compressibility left the validated 0-2 screening range");

    logger.info("Density: {} kg/m3", density);
    logger.info("Compressibility: {}", compressibility);
  }

  /**
   * Fail closed when a quick-start engineering contract is not satisfied.
   *
   * @param condition contract result
   * @param message failure description
   */
  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new IllegalStateException(message);
    }
  }
}
```

---

## Package Documentation

### Core Thermodynamics

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.thermo` | [thermo/](thermo/) | Thermodynamic systems, phases, components, equations of state, mixing rules, fluid characterization |
| `neqsim.thermodynamicoperations` | [thermodynamicoperations/](thermodynamicoperations/) | Flash calculations, phase envelopes, saturation operations |
| `neqsim.physicalproperties` | [physical_properties/](physical_properties/) | Transport properties: viscosity, thermal conductivity, diffusivity, interfacial tension |

### Process Simulation

| Package / topic | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.process` | [process/](process/) | Process equipment, unit operations, controllers, process systems, safety systems |
| JSON builder input | [process/json_process_models_and_systems.md](process/json_process_models_and_systems.md) | Build hand-written ProcessSystem and ProcessModel JSON with validation, stream wiring, and supported ports |
| JSON model export | [process/process_json_export_and_e300_fluids.md](process/process_json_export_and_e300_fluids.md) | Export live models to portable JSON, including named and E300-equivalent fluids |
| `neqsim.fluidmechanics` | [fluidmechanics/](fluidmechanics/) | Pipeline flow, pressure drop, two-phase flow, flow nodes |
| Safety source terms | [process/safety/source-term-platform-status](process/safety/source-term-platform-status) | Select explicit release models, inspect evidence boundaries, and retain accountable qualification decisions |

### Engineering

| Topic | Documentation | Description |
|---------|---------------|-------------|
| Engineering workflows | [engineering/](engineering/) | Design cases, governing envelopes, sizing, discipline verification, deliverables, and lifecycle evidence |
| Engineering guide | [engineering/guide.md](engineering/guide.md) | Practical path from a validated process model to a review-ready engineering package |
| Current capabilities | [engineering/current-capabilities.md](engineering/current-capabilities.md) | Implemented entry points, discipline modules, qualification layers, readiness levels, and review boundaries |
| Design cases and envelopes | [engineering/design-cases-and-envelopes.md](engineering/design-cases-and-envelopes.md) | Controlled case definitions, metrics, limits, isolated execution, and governing values |
| DEXPI engineering guide | [engineering/dexpi-guide.md](engineering/dexpi-guide.md) | Select, generate, validate, and qualify DEXPI exchanges |
| Deliverables and handover | [engineering/deliverables-and-handover.md](engineering/deliverables-and-handover.md) | Coordinated packages, DEXPI, CFIHOS, approvals, manifests, and revisions |

### PVT and Reservoir

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.pvtsimulation` | [pvtsimulation/](pvtsimulation/) | PVT experiments: CME, CVD, DL, separator tests, swelling tests |
| `neqsim.blackoil` | [blackoil/](blackoil/) | Black oil model, PVT tables, Rs, Bo, Bg correlations |

### Flow Assurance

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.pvtsimulation.flowassurance` | [pvtsimulation/flowassurance/](pvtsimulation/flowassurance/) | Asphaltene stability, De Boer screening, CPA-based onset calculations |

### Chemical Reactions

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.chemicalreactions` | [chemicalreactions/](chemicalreactions/) | Chemical equilibrium, reaction kinetics |

### Quality Standards

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.standards` | [standards/](standards/) | ISO 6976, ISO 6578, ISO 15403, ASTM D6377, sales contracts |
| `neqsim.statistics` | [statistics/](statistics/) | Parameter fitting, Monte Carlo simulation, data analysis |

### Utilities

| Package | Documentation | Description |
|---------|---------------|-------------|
| `neqsim.util` | [util/](util/) | Database access, unit conversion, serialization, exceptions |
| `neqsim.mathlib` | [mathlib/](mathlib/) | Mathematical utilities, nonlinear solvers |

---

## Documentation Structure

```
docs/
├── README.md                      # This file - main index
├── modules.md                     # Module overview
│
├── thermo/                        # Thermodynamic package
│   ├── README.md                  # Package overview
│   ├── system/                    # EoS implementations
│   ├── phase/                     # Phase modeling
│   ├── component/                 # Component properties
│   ├── mixingrule/                # Mixing rules
│   └── characterization/          # Plus fraction handling
│
├── thermodynamicoperations/       # Flash operations
│   └── README.md
│
├── physical_properties/           # Transport properties
│   └── README.md
│
├── process/                       # Process simulation
│   ├── README.md                  # Package overview
│   ├── equipment/                 # Equipment documentation
│   ├── processmodel/              # ProcessSystem, modules
│   └── safety/                    # Safety systems
│
├── engineering/                   # Engineering workflows and guides
│   ├── index.md                   # Engineering topic hub
│   ├── guide.md                   # End-to-end engineering guide
│   ├── current-capabilities.md    # Implemented APIs, maturity, and boundaries
│   ├── design-cases-and-envelopes.md
│   ├── dexpi-guide.md             # DEXPI selection, validation, and qualification
│   └── deliverables-and-handover.md
│
├── fluidmechanics/               # Pipe flow
│   └── README.md
│
├── pvtsimulation/                # PVT experiments
│   ├── README.md
│   └── flowassurance/            # Flow assurance (asphaltene, wax, hydrates)
│       ├── README.md
│       ├── asphaltene_modeling.md
│       ├── asphaltene_cpa_calculations.md
│       ├── asphaltene_deboer_screening.md
│       ├── asphaltene_parameter_fitting.md
│       ├── asphaltene_method_comparison.md
│       └── asphaltene_validation.md
│
├── blackoil/                     # Black oil model
│   └── README.md
│
├── chemicalreactions/            # Reactions
│   └── README.md
│
├── standards/                    # Quality standards
│   └── README.md
│
├── statistics/                   # Statistics package
│   └── README.md
│
├── util/                         # Utilities
│   └── README.md
│
├── mathlib/                      # Math utilities
│   └── README.md
│
├── safety/                       # Safety system guides
│   ├── ESD_BLOWDOWN_SYSTEM.md
│   ├── HIPPS_SUMMARY.md
│   ├── hipps_implementation.md
│   ├── sis_logic_implementation.md
│   ├── fire_blowdown_capabilities.md
│   ├── psv_dynamic_sizing_example.md
│   └── alarm_system_guide.md
│
├── simulation/                   # Process simulation guides
│   ├── advanced_process_logic.md
│   ├── graph_based_process_simulation.md
│   ├── parallel_process_simulation.md
│   ├── recycle_acceleration_guide.md
│   ├── well_simulation_guide.md
│   └── turboexpander_compressor_model.md
│
├── integration/                  # Integration guides
│   ├── ai_platform_integration.md
│   ├── ml_integration.md
│   ├── mpc_integration.md
│   ├── REAL_TIME_INTEGRATION_GUIDE.md
│   └── dexpi-reader.md
│
├── development/                  # Developer guides
│   ├── DEVELOPER_SETUP.md
│   └── contributing-structure.md
│
├── examples/                     # Code examples
│   └── ...
│
└── wiki/                         # Additional wiki pages
    └── ...
```

---

## Topic Guides

Specialized guides for advanced features and use cases:

### Safety and Emergency Systems

| Guide | Description |
|-------|-------------|
| [ESD_BLOWDOWN_SYSTEM.md](safety/ESD_BLOWDOWN_SYSTEM.md) | Emergency shutdown and blowdown systems |
| [HIPPS_SUMMARY.md](safety/HIPPS_SUMMARY.md) | High Integrity Pressure Protection Systems |
| [hipps_implementation.md](safety/hipps_implementation.md) | HIPPS implementation details |
| [hipps_safety_logic.md](safety/hipps_safety_logic.md) | HIPPS safety logic |
| [INTEGRATED_SAFETY_SYSTEMS.md](safety/INTEGRATED_SAFETY_SYSTEMS.md) | Integrated safety systems overview |
| [layered_safety_architecture.md](safety/layered_safety_architecture.md) | Layered safety architecture |
| [sis_logic_implementation.md](safety/sis_logic_implementation.md) | SIS logic implementation |
| [SAFETY_SIMULATION_ROADMAP.md](safety/SAFETY_SIMULATION_ROADMAP.md) | Safety simulation roadmap |

### Process Logic and Control

| Guide | Description |
|-------|-------------|
| [process_logic_framework.md](simulation/process_logic_framework.md) | Process logic framework |
| [ProcessLogicEnhancements.md](simulation/ProcessLogicEnhancements.md) | Logic enhancements |
| [advanced_process_logic.md](simulation/advanced_process_logic.md) | Advanced process logic |
| [alarm_system_guide.md](safety/alarm_system_guide.md) | Alarm system guide |
| [alarm_triggered_logic_example.md](safety/alarm_triggered_logic_example.md) | Alarm-triggered logic |
| [mpc_integration.md](integration/mpc_integration.md) | MPC integration |

### Dynamic Simulation

| Guide | Description |
|-------|-------------|
| [fire_blowdown_capabilities.md](safety/fire_blowdown_capabilities.md) | Fire and blowdown simulation |
| [fire_heat_transfer_enhancements.md](safety/fire_heat_transfer_enhancements.md) | Fire heat transfer |
| [psv_dynamic_sizing_example.md](safety/psv_dynamic_sizing_example.md) | PSV dynamic sizing |
| [rupture_disk_dynamic_behavior.md](safety/rupture_disk_dynamic_behavior.md) | Rupture disk behavior |
| [turboexpander_compressor_model.md](simulation/turboexpander_compressor_model.md) | Turboexpander modeling |

### Well and Reservoir

| Guide | Description |
|-------|-------------|
| [well_simulation_guide.md](simulation/well_simulation_guide.md) | Well simulation guide |
| [well_and_choke_simulation.md](simulation/well_and_choke_simulation.md) | Choke simulation |
| [field_development_engine.md](simulation/field_development_engine.md) | Field development |

### PVT and Characterization

| Guide | Description |
|-------|-------------|
| [pvt_workflow.md](pvtsimulation/pvt_workflow.md) | PVT workflow |
| [blackoil_pvt_export.md](pvtsimulation/blackoil_pvt_export.md) | Black oil PVT export |
| [whitson_pvt_reader.md](pvtsimulation/whitson_pvt_reader.md) | Whitson PVT reader |
| [fluid_characterization_mathematics.md](pvtsimulation/fluid_characterization_mathematics.md) | Characterization math |

### Advanced Features

| Guide | Description |
|-------|-------------|
| [parallel_process_simulation.md](simulation/parallel_process_simulation.md) | Parallel simulation |
| [recycle_acceleration_guide.md](simulation/recycle_acceleration_guide.md) | Recycle convergence |
| [graph_based_process_simulation.md](simulation/graph_based_process_simulation.md) | Graph-based simulation |
| [differentiable_thermodynamics.md](simulation/differentiable_thermodynamics.md) | Auto-differentiation |
| [equipment_factory.md](simulation/equipment_factory.md) | Equipment factory |
| [dexpi-reader.md](integration/dexpi-reader.md) | DEXPI P&ID reader |

### Integration

| Guide | Description |
|-------|-------------|
| [ai_platform_integration.md](integration/ai_platform_integration.md) | AI/ML integration |
| [ml_integration.md](integration/ml_integration.md) | Machine learning |
| [REAL_TIME_INTEGRATION_GUIDE.md](integration/REAL_TIME_INTEGRATION_GUIDE.md) | Real-time systems |
| [QRA_INTEGRATION_GUIDE.md](integration/QRA_INTEGRATION_GUIDE.md) | QRA integration |

### Development

| Guide | Description |
|-------|-------------|
| [DEVELOPER_SETUP.md](development/DEVELOPER_SETUP.md) | Development environment setup |
| [contributing-structure.md](development/contributing-structure.md) | Contributing guidelines |

---

## Equations of State Quick Reference

| EoS | Class | Application |
|-----|-------|-------------|
| SRK | `SystemSrkEos` | General hydrocarbon systems |
| PR | `SystemPrEos` | General hydrocarbon systems |
| PR-1978 | `SystemPrEos1978` | Improved liquid densities |
| SRK-CPA | `SystemSrkCPAstatoil` | Associating fluids (water, alcohols, glycols) |
| PC-SAFT | `SystemPCSAFT` | Polymers, associating fluids |
| GERG-2008 | `SystemGERG2008Eos` | Natural gas reference |
| EOS-CG | `SystemEOSCGEos` | CO₂-rich systems (CCS) |
| UMR-PRU | `SystemUMRPRUMCEos` | Wide-range hydrocarbon systems |

---

## Process Equipment Quick Reference

| Category | Equipment | Class |
|----------|-----------|-------|
| Separation | 2-phase separator | `Separator` |
| | 3-phase separator | `ThreePhaseSeparator` |
| | Distillation column | `DistillationColumn` |
| Heat Transfer | Heater | `Heater` |
| | Cooler | `Cooler` |
| | Heat exchanger | `HeatExchanger` |
| Compression | Compressor | `Compressor` |
| | Pump | `Pump` |
| | Expander | `Expander` |
| Flow Control | Valve | `ThrottlingValve` |
| | Mixer | `Mixer`, `StaticMixer` |
| | Splitter | `Splitter` |
| Well/Reservoir | Well | `SimpleWell` |
| | Choke | `ChokeValve` |

---

## Getting Help

- **[GitHub Issues](https://github.com/equinor/neqsim/issues):** Report bugs and request features
- **[Discussions](https://github.com/equinor/neqsim/discussions):** Ask questions and share knowledge
- **[API JavaDoc](https://equinor.github.io/neqsim/javadoc/index.html):** Browse the generated Java API reference
- **[Examples](examples/index.md):** Find curated, runnable examples by topic

---

## Version Compatibility

| Interface | Supported runtime | Boundary |
| --- | --- | --- |
| Default Java artifact | Java 17+ | The `neqsim` artifact targets Java 17 bytecode. |
| Java 8 compatibility artifact | Java 8+ | Use the separate `-Java8` artifact built from `pomJava8.xml`. |
| Python | Python 3.9+ with a JVM bridge | Use the `neqsim` package through JPype. |
| MATLAB | Compatible JVM | Use the Java interface. |

---

## Related Resources

- [NeqSim GitHub Repository](https://github.com/equinor/neqsim)
- [neqsim-python](https://github.com/equinor/neqsim-python)
- [Example Notebooks](examples/index.md)
