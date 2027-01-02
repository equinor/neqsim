---
title: NeqSim Reference Manual - Master Index
description: Curated source-level navigation for NeqSim guides, tutorials, references, examples, and engineering workflows.
---

This curated index groups the principal NeqSim guides, tutorials, references, examples, and engineering workflows. It is a maintained navigation layer, not an inventory of every Markdown, generated, test, or internal maintenance file in `docs/`.

**NeqSim Homepage:** [https://equinor.github.io/neqsimhome/](https://equinor.github.io/neqsimhome/)

---

## About NeqSim

- [Agent and MCP engineering capability coverage](development/ENGINEERING_CAPABILITY_COVERAGE.md)
- [Discover functionality for agentic work](development/AGENT_CAPABILITY_DISCOVERY.md)

NeqSim is an open-source library for calculation of fluid behavior, phase equilibrium, and process simulation. It is used for fluids such as oil and gas, carbon dioxide, refrigerants, hydrogen, ammonia, water, and chemicals.

NeqSim is distributed under the Apache-2.0 license and can be used via:
- **Java** - Core library
- **Python** - Via neqsim-python package
- **MATLAB** - Via NeqSim MATLAB toolbox
- **.NET/Excel** - Via NeqSim.NET
- **Cape-Open** - For integration with process simulators
- **Web Application** - Browser-based interface

### NeqSim Toolboxes

| Toolbox          | Repository                                                          | Description                    |
| ---------------- | ------------------------------------------------------------------- | ------------------------------ |
| NeqSim Java      | [equinor/neqsim](https://github.com/equinor/neqsim)                 | Core Java library              |
| NeqSim Python    | [equinor/neqsimpython](https://github.com/equinor/neqsimpython)     | Python bindings                |
| NeqSim MATLAB    | [equinor/neqsimmatlab](https://github.com/equinor/neqsimmatlab)     | MATLAB toolbox                 |
| NeqSim .NET      | [equinor/neqsimNET](https://github.com/equinor/neqsimNET)           | .NET/C# integration            |
| NeqSim Cape-Open | [equinor/neqsimcapeopen](https://github.com/equinor/neqsimcapeopen) | Cape-Open/Excel interface      |
| NeqSim Native    | [equinor/neqsim-native](https://github.com/equinor/neqsim-native)   | Native compilation via GraalVM |

### Web Applications & APIs

| Application    | Link                                                      | Description                            |
| -------------- | --------------------------------------------------------- | -------------------------------------- |
| NeqSim Web App | [neqsim.streamlit.app](https://neqsim.streamlit.app/)     | Browser-based calculations             |
| NeqSim Colab   | [NeqSim-Colab](https://github.com/EvenSol/NeqSim-Colab)   | Jupyter/Colab notebook examples        |
| NeqSimLive API | [Deployment workflow](process/plant-data-tagreader.md#step-5-neqsimapi-cloud-rest) | Container-based APIs for digital twins |
| Process Models | [neqsimprocess](https://github.com/equinor/neqsimprocess) | Pre-built process model library        |

### AI & Optimization

| Project   | Repository                                                                      | Description                                                 |
| --------- | ------------------------------------------------------------------------------- | ----------------------------------------------------------- |
| RL Agents | [RL Multi-Agent Integration notebook](https://github.com/equinor/neqsim/blob/master/examples/notebooks/RL_MultiAgent_Integration.ipynb) | Multi-agent reinforcement learning for process optimization |

### Support & Community

- **Discussions:** [GitHub Discussions](https://github.com/equinor/neqsim/discussions)
- **Academic Support:** [NTNU Energy and Process Engineering](https://www.ntnu.edu/employees/even.solbraa)
- **Benchmark:** [Performance benchmarks](https://equinor.github.io/neqsimhome/benchmark.html)

---

## Part I: Getting Started

### Chapter 1: Introduction

| Document              | Path                                                                                       | Description                                                             |
| --------------------- | ------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------- |
| Overview              | [docs/README.md](README.md)                                                                   | Package overview and quick start                                        |
| Modules               | [docs/modules.md](modules.md)                                                                 | Architecture and module structure                                       |

### Chapter 2: Quickstart Guides

| Document           | Path                                                                 | Description                                         |
| ------------------ | -------------------------------------------------------------------- | --------------------------------------------------- |
| **Quickstart Hub** | [docs/quickstart/index.md](quickstart/index.md)                         | **Get running in 5 minutes** - choose your platform |
| Java Quickstart    | [docs/quickstart/java-quickstart.md](quickstart/java-quickstart.md)     | Maven setup, first flash, first process             |
| Python Quickstart  | [docs/quickstart/python-quickstart.md](quickstart/python-quickstart.md) | pip install, jneqsim imports, gotchas               |
| Colab Quickstart   | [docs/quickstart/colab-quickstart.md](quickstart/colab-quickstart.md)   | One-click notebooks, no setup required              |

### Chapter 3: Tutorials & Learning Paths

| Document            | Path                                                                             | Description                                           |
| ------------------- | -------------------------------------------------------------------------------- | ----------------------------------------------------- |
| **Tutorials Hub**   | [docs/tutorials/index.md](tutorials/index.md)                                       | All tutorials organized by topic                      |
| Learning Paths      | [docs/tutorials/learning-paths.md](tutorials/learning-paths.md)                     | PVT Engineer, Process Engineer, Developer tracks      |
| **TEG Dehydration** | [docs/tutorials/teg_dehydration_tutorial.md](tutorials/teg_dehydration_tutorial.md) | **Mass-conserving equilibrium-contact screening with Java and Python examples** |
| **Solve Engineering Task** | [docs/tutorials/solve-engineering-task.md](tutorials/solve-engineering-task.md) | **Complete hands-on guide to the 3-step AI task-solving workflow** |
| **GOSP Tutorial**   | [docs/tutorials/gosp_tutorial.md](tutorials/gosp_tutorial.md)                       | **Gas-oil separation plant (multi-stage separation)** |
| **PVT Lab Tests**   | [docs/pvtsimulation/pvt_lab_tests.md](pvtsimulation/pvt_lab_tests.md)               | **CCE, CVD, DL, separator test simulations**          |

### Chapter 4: Installation & Setup

| Document        | Path                                                                                               | Description                   |
| --------------- | -------------------------------------------------------------------------------------------------- | ----------------------------- |
| Getting Started | [docs/wiki/getting_started.md](wiki/getting_started.md)                                               | Installation and first steps  |
| GitHub Setup    | [docs/wiki/Getting-started-with-NeqSim-and-Github.md](wiki/Getting-started-with-NeqSim-and-Github.md) | NeqSim and GitHub setup       |
| **Docker Setup** | [docs/docker-getting-started.md](docker-getting-started.md)                                          | **Build and run NeqSim in a Docker container; use it from Java and Python (jpype)** |
| Developer Setup | [docs/development/DEVELOPER_SETUP.md](development/DEVELOPER_SETUP.md)                                 | Development environment setup |
| Image Tools, Agents, and Skills | [docs/development/image_tools_agents_skills.md](development/image_tools_agents_skills.md)        | Engineering-image workflow for P&IDs, drawings, scanned PDFs, maps, screenshots, and related agents/skills |
| Benchmark Gallery | [docs/benchmarks/index.md](benchmarks/index.md)                                                    | Independent references and explicitly labeled deterministic regression evidence |
| Canonical Controls Benchmark | [docs/benchmarks/controls_benchmark.md](benchmarks/controls_benchmark.md)                | Six source-linked deterministic controller, protection, and coordination cases |
| Consolidated Benchmarks | [docs/benchmarks/consolidated_benchmarks.md](benchmarks/consolidated_benchmarks.md)          | All benchmark results from task-solving studies |

### Chapter 5: Quick Start Examples

| Document       | Path                                               | Description                |
| -------------- | -------------------------------------------------- | -------------------------- |
| Usage Examples | [docs/wiki/usage_examples.md](wiki/usage_examples.md) | Basic usage patterns       |
| FAQ            | [docs/wiki/faq.md](wiki/faq.md)                       | Frequently asked questions |
| Wiki Index     | [docs/wiki/index.md](wiki/index.md)                   | Wiki documentation index   |

### Chapter 6: Cookbook & Troubleshooting

| Document               | Path                                                                         | Description                                   |
| ---------------------- | ---------------------------------------------------------------------------- | --------------------------------------------- |
| **Cookbook Index**     | [docs/cookbook/index.md](cookbook/index.md)                                     | **Quick copy-paste recipes for common tasks** |
| Thermodynamics Recipes | [docs/cookbook/thermodynamics-recipes.md](cookbook/thermodynamics-recipes.md)   | Fluids, flash, properties, phase envelopes    |
| Process Recipes        | [docs/cookbook/process-recipes.md](cookbook/process-recipes.md)                 | Separators, compressors, heat exchangers      |
| Pipeline Recipes       | [docs/cookbook/pipeline-recipes.md](cookbook/pipeline-recipes.md)               | Pressure drop, multiphase flow                |
| Unit Conversion        | [docs/cookbook/unit-conversion-recipes.md](cookbook/unit-conversion-recipes.md) | All supported unit strings                    |
| **Troubleshooting**    | [docs/troubleshooting/index.md](troubleshooting/index.md)                       | **Solutions to common problems**              |

### External Getting Started Guides

| Platform     | Guide                                                                                                                                  |
| ------------ | -------------------------------------------------------------------------------------------------------------------------------------- |
| Java         | [Getting started in Java](https://github.com/equinor/neqsim/wiki/Getting-started-with-NeqSim-and-Github)                               |
| Python       | [Getting started in Python](https://github.com/equinor/neqsimpython/wiki/Getting-started-with-NeqSim-in-Python)                        |
| MATLAB       | [Getting started in MATLAB](https://github.com/equinor/neqsimmatlab/wiki/Getting-started-with-NeqSim-in-Matlab)                        |
| Excel        | [Getting started in Excel](https://github.com/equinor/neqsim.NET/wiki/Getting-started-with-NeqSim-in-Excel)                            |
| Google Colab | [Demo notebook](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/examples_of_NeqSim_in_Colab.ipynb) |

---

## Part II: Thermodynamics

### Chapter 4: Fundamentals

| Document             | Path                                                           | Description                        |
| -------------------- | -------------------------------------------------------------- | ---------------------------------- |
| Thermo Overview      | [docs/thermo/README.md](thermo/README.md)                               | Thermodynamics module overview     |
| Thermodynamics Guide | [docs/wiki/thermodynamics_guide.md](wiki/thermodynamics_guide.md) | Comprehensive thermodynamics guide |
| System Types         | [docs/thermo/system/README.md](thermo/system/README.md)                 | EoS system implementations         |

### Chapter 5: Fluid Creation & Components

| Document                 | Path                                                                       | Description                                                                                |
| ------------------------ | -------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ |
| Fluid Creation Guide     | [docs/thermo/fluid_creation_guide.md](thermo/fluid_creation_guide.md)         | Creating thermodynamic systems                                                             |
| **Fluid Classification** | [docs/thermo/fluid_classification.md](thermo/fluid_classification.md)         | **Whitson methodology: FluidClassifier, ReservoirFluidType, GOR/C7+ classification**       |
| **Component List**       | [docs/thermo/component_list.md](thermo/component_list.md)                     | **Searchable list of all 390 standard component records with CAS numbers and EoS availability** |
| Component Database       | [docs/thermo/component_database_guide.md](thermo/component_database_guide.md) | Component properties and database                                                          |
| Pure-water Henry Database | [docs/thermo/henry_water_database.md](thermo/henry_water_database.md) | Database-backed pure-water Henry coefficients, provenance, units, and validity limits |
| Henry-Law Reference States | [docs/thermo/henry_law_reference.md](thermo/henry_law_reference.md) | IAPWS pure-water Henry correlations, GE/Pitzer standard-state mapping, provenance, and validation boundaries |
| Component Package        | [docs/thermo/component/README.md](thermo/component/README.md)                       | Component class documentation                                                              |
| Mathematical Models      | [docs/thermo/mathematical_models.md](thermo/mathematical_models.md)           | Underlying mathematical models                                                             |

### Chapter 6: Equations of State

| Document                  | Path                                                               | Description                                                                                                          |
| ------------------------- | ------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------- |
| CPA Water Heat Capacity | [Caloric alpha option](thermo/cpa_water_caloric.md) | Opt-in IAPWS-95-fitted CPA water alpha, benchmarks and validity limits |
| Thermodynamic Models      | [docs/thermo/thermodynamic_models.md](thermo/thermodynamic_models.md) | **Comprehensive guide** to all thermodynamic models (EoS, CPA, GERG, electrolytes, GE models) with theory and usage  |
| Solid Helmholtz Models    | [docs/thermo/solid_helmholtz_models.md](thermo/solid_helmholtz_models.md) | Experimental pure solid argon and para-hydrogen state and freezing-point workflows with validity boundaries |
| Empirical Solid Fugacity  | [docs/thermo/empirical_solid_fugacity.md](thermo/empirical_solid_fugacity.md) | Liquid and sublimation-pressure reference selection, density units, domain checks, and solid-selection behavior |
| Mercury Thermodynamics    | [docs/thermo/mercury_thermodynamics.md](thermo/mercury_thermodynamics.md) | Mercury-focused SRK-TwuCoon-Statoil-EOS usage, UMR-PRU-MC with the mercury calculator parameters and a separate liquid or solid mercury phase, TPflash setup, and thesis-linked BIP/correlation guidance |
| **Søreide-Whitson Model** | [docs/thermo/SoreideWhitsonModel.md](thermo/SoreideWhitsonModel.md)   | **Gas solubility in brine** - Modified PR EoS with salinity effects, used in NeqSimLive for produced water emissions |
| GERG-2008                 | [docs/thermo/gerg2008_eoscg.md](thermo/gerg2008_eoscg.md)             | GERG-2008, GERG-2008-H2, GERG-2008-NH3, and EOS-CG equations of state                                               |
| EOS-CG CO2/SO2 Mixture    | [docs/thermo/eoscg_co2_so2.md](thermo/eoscg_co2_so2.md)             | Executable mixture flash, phase densities, pressure closure, material balance, and numerical validation boundary |
| GERG-2008-NH3 Notebook    | [docs/examples/GERG2008_NH3_Ammonia_Properties.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/GERG2008_NH3_Ammonia_Properties.ipynb) | Ammonia properties with Gao EOS — density validation, mixture properties, isotherms |
| Mixing Rules              | [docs/thermo/mixing_rules_guide.md](thermo/mixing_rules_guide.md)     | Mixing rules and BIPs                                                                                                |
| Mixing Rule Package       | [docs/thermo/mixingrule/README.md](thermo/mixingrule/README.md)             | Mixing rule implementations                                                                                          |
| Phase Package             | [docs/thermo/phase/README.md](thermo/phase/README.md)                       | Phase modeling                                                                                                       |
| Electrolyte CPA           | [docs/thermo/ElectrolyteCPAModel.md](thermo/ElectrolyteCPAModel.md)   | Electrolyte CPA model                                                                                                |
| Electrolyte Born Derivatives | [docs/thermo/ElectrolyteBornDerivatives.md](thermo/ElectrolyteBornDerivatives.md) | Born-term chain rules, phase-size invariance, derivative consistency, model coverage, validation requirements, and limitations |
| Electrolyte CPA-MM | [docs/thermo/electrolyte_cpa_mm.md](thermo/electrolyte_cpa_mm.md) | `SystemElectrolyteCPAMM`: chloride brine with gas, oil, MEG and hydrate; equations, parameters, measured accuracy, limits |
| Hydrogen and Methane in Brine | [docs/thermo/hydrogen_methane_brine_qualification.md](thermo/hydrogen_methane_brine_qualification.md) | Source-specific H2/CH4 absolute solubility, pure-water references, salt effects and qualification boundaries |
| Pitzer Parameters         | [docs/thermo/pitzer_parameter_provenance.md](thermo/pitzer_parameter_provenance.md) | Pitzer dataset identity, provenance, mixed-ion coverage diagnostics, and adoption gates                              |
| Pitzer Barite Qualification | [Barite mixing qualification](thermo/pitzer_barite_qualification.md) | Source gaps, frozen feeds and remaining independent precipitation evidence |
| Solid-Gas Reaction Equilibrium | [docs/thermo/solid_gas_reaction_equilibrium.md](thermo/solid_gas_reaction_equilibrium.md) | Mineral-water-gas equilibrium constants with pressure corrections and EOS fugacities (FeS + H2O + CO2 = FeCO3 + H2S) |
| Mercury Limits in Reservoir Fluids | [docs/thermo/reservoir_mercury_limits.md](thermo/reservoir_mercury_limits.md) | Upper limits of elemental mercury from equilibrium with cinnabar and liquid mercury, saturation index of a measured content |

### Chapter 7: Flash Calculations

| Document            | Path                                                                                           | Description                     |
| ------------------- | ---------------------------------------------------------------------------------------------- | ------------------------------- |
| Flash Guide         | [docs/thermo/flash_calculations_guide.md](thermo/flash_calculations_guide.md)                     | Flash calculation methods       |
| Flash Equations     | [docs/wiki/flash_equations_and_tests.md](wiki/flash_equations_and_tests.md)                       | Flash equations and testing     |
| Thermo Operations   | [docs/thermo/thermodynamic_operations.md](thermo/thermodynamic_operations.md)                     | Thermodynamic operations        |
| TP Flash Algorithm  | [docs/thermodynamicoperations/TPflash_algorithm.md](thermodynamicoperations/TPflash_algorithm.md) | TP flash algorithm details      |
| Reactive Flash      | [docs/thermo/reactive_flash.md](thermo/reactive_flash.md)                                        | Simultaneous chemical and phase equilibrium (Modified RAND method) |
| Reaction Model Audit | [docs/thermo/reaction_model_audit.md](thermo/reaction_model_audit.md)                             | Read-only reaction-source, basis, parameter, and validation-status comparison |
| Reactive PH Flash   | [examples/notebooks/reactive_ph_flash_examples.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/reactive_ph_flash_examples.ipynb) | Isenthalpic/isentropic reactive flash examples (PH, PS flash) |
| Reactive Distillation | [docs/process/reactive_distillation.md](process/reactive_distillation.md)                        | Reactive distillation column with equilibrium-based reactive flash on each tray |
| Phase Envelope Algorithm | [docs/thermodynamicoperations/phase_envelope_algorithm.md](thermodynamicoperations/phase_envelope_algorithm.md) | Michelsen continuation method, cricondenbar/cricondentherm Newton refinement, critical point detection |
| Thermo Ops Overview | [docs/thermodynamicoperations/README.md](thermodynamicoperations/README.md)                             | Thermodynamic operations module |
| CPA Water, Ice and Hydrate Boundaries | [CPA water-phase boundaries](thermodynamicoperations/cpa_water_phase_boundaries.md) | One-call Statoil-CPA/rule-10 onset comparison, inhibitors, multiphase references and convergence diagnostics |
| Water-Glycol Solid-Complex Temperature | [Solid-complex temperature](thermodynamicoperations/solid_complex_temperature.md) | Bracketed MEG-water and TEG-water complex equilibrium temperature with residual diagnostics |

### Chapter 8: Fluid Characterization

Fluid characterization handles plus fraction splitting, property estimation, and lumping. **New:** A fluent API (`configureLumping()`) makes lumping configuration clearer - see the mathematics document for details.

| Document                 | Path                                                                                                                         | Description                                         |
| ------------------------ | ---------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
| Characterization         | [docs/wiki/fluid_characterization.md](wiki/fluid_characterization.md)                                                           | Fluid characterization guide with lumping API       |
| TBP Fractions            | [docs/wiki/tbp_fraction_models.md](wiki/tbp_fraction_models.md)                                                                 | TBP fraction modeling                               |
| PVT Characterization     | [docs/thermo/pvt_fluid_characterization.md](thermo/pvt_fluid_characterization.md)                                               | PVT fluid characterization with lumping             |
| Characterization Package | [docs/thermo/characterization/README.md](thermo/characterization/README.md)                                                           | Characterization module                             |
| Refinery Assay and TBP Cuts | [docs/thermo/characterization/refinery_assay.md](thermo/characterization/refinery_assay.md) | Assay bases, TBP cut tables, queries, blending, and qualification boundaries |
| DOE Big Hill Atmospheric-to-Vacuum | [docs/thermo/characterization/refinery_big_hill_atmospheric_vacuum_workflow.md](thermo/characterization/refinery_big_hill_atmospheric_vacuum_workflow.md) | Composition-preserving public-assay handoff with material, energy, utility, and emissions closure |
| Catalytic Reforming Balance | [docs/thermo/characterization/refinery_catalytic_reforming_stoichiometric_balance.md](thermo/characterization/refinery_catalytic_reforming_stoichiometric_balance.md) | Single- and multi-cut naphthene/paraffin conversion, reformate, and hydrogen receipts |
| FCC Yield and Regenerator Balance | [docs/thermo/characterization/refinery_fcc_yield_regenerator_balance.md](thermo/characterization/refinery_fcc_yield_regenerator_balance.md) | Five-lump FCC yield plus coke-carbon, dry-air, CO/CO2, and dry-flue-gas screening receipt |
| Delayed-Coking Yield and Utility Balance | [docs/thermo/characterization/refinery_delayed_coking_balance.md](thermo/characterization/refinery_delayed_coking_balance.md) | Five-lump delayed-coking yield plus feed-basis heater-fuel and steam screening receipts |
| Combining Methods        | [docs/thermo/characterization/fluid_characterization_combining.md](thermo/characterization/fluid_characterization_combining.md) | Fluid combining methods                             |
| Char Mathematics         | [docs/pvtsimulation/fluid_characterization_mathematics.md](pvtsimulation/fluid_characterization_mathematics.md)                 | Characterization mathematics with lumping equations |

### Chapter 9: Physical Properties

See the [property method alignment audit](physical_properties/method_alignment_audit.md) for coverage against
*The Properties of Gases and Liquids*, verified transport repairs and remaining qualification work.

| Document                        | Path                                                                                                       | Description                                                                                       |
| ------------------------------- | ---------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------- |
| **Reading Fluid Properties**    | [docs/thermo/reading_fluid_properties.md](thermo/reading_fluid_properties.md)                                 | **Comprehensive guide to calculating and reading properties from fluids, phases, and components** |
| Properties Overview             | [docs/thermo/physical_properties.md](thermo/physical_properties.md)                                           | Physical property calculations                                                                    |
| Attainable Metastability        | [docs/thermo/attainable_metastability.md](thermo/attainable_metastability.md)                                 | Volume balancing method (Log, 2025) for the superheat / pressure-undershoot limit of a depressurising liquid |
| Physical Props Module           | [docs/physical_properties/README.md](physical_properties/README.md)                                                 | Physical properties module                                                                        |
| **H2S Distribution (Quick)**    | [docs/thermo/H2S_distribution_guide.md](thermo/H2S_distribution_guide.md)                                     | **H2S phase distribution with Python examples - quick reference**                                 |
| **H2S Distribution (Detailed)** | [docs/thermo/H2S_DISTRIBUTION_MODELING.md](thermo/H2S_DISTRIBUTION_MODELING.md)                               | **Comprehensive H2S modeling with Java examples and theory**                                      |
| **Amine CO2 Solubility**        | [docs/thermo/amine_co2_solubility.md](thermo/amine_co2_solubility.md)                                         | **Kent-Eisenberg screening model for CO2 solubility in MEA/DEA/MDEA/aMDEA solvents**              |
| Viscosity Models                | [docs/wiki/viscosity_models.md](wiki/viscosity_models.md)                                                     | Viscosity calculation models                                                                      |
| Viscosity Detailed              | [docs/physical_properties/viscosity_models.md](physical_properties/viscosity_models.md)                       | Detailed viscosity models                                                                         |
| **Density Models**              | [docs/physical_properties/density_models.md](physical_properties/density_models.md)                           | **COSTALD (Hankinson-Thomson), Peneloux volume translation, Rackett — liquid density for mixtures, TBP fractions, aqueous/polar systems** |
| Thermal Conductivity            | [docs/physical_properties/thermal_conductivity_models.md](physical_properties/thermal_conductivity_models.md) | Thermal conductivity models                                                                       |
| Diffusivity                     | [docs/physical_properties/diffusivity_models.md](physical_properties/diffusivity_models.md)                   | Gas and liquid diffusivity models (Chapman-Enskog, Wilke-Lee, Fuller, Siddiqi-Lucas, Wilke-Chang, Tyn-Calus, Hayduk-Minhas) with experimental validation |
| Interfacial Props               | [docs/physical_properties/interfacial_properties.md](physical_properties/interfacial_properties.md)           | Interfacial tension, etc.                                                                         |
| Scale Potential                 | [docs/physical_properties/scale_potential.md](physical_properties/scale_potential.md)                         | Scale potential calculations                                                                      |
| **Adsorption Isotherm Models**  | [docs/thermo/adsorption_isotherms.md](thermo/adsorption_isotherms.md)                                         | **Langmuir, BET, Freundlich, Sips, DRA potential theory, capillary condensation**                 |
| Steam Tables                    | [docs/wiki/steam_tables_if97.md](wiki/steam_tables_if97.md)                                                   | IF97 steam table implementation                                                                   |
| Thermodynamic Workflows         | [docs/thermo/thermodynamic_workflows.md](thermo/thermodynamic_workflows.md)                                   | Common thermodynamic workflows                                                                    |
| Interaction Tables              | [docs/thermo/inter_table_guide.md](thermo/inter_table_guide.md)                                               | Binary interaction parameters                                                                     |  |

### Chapter 10: Hydrates & Flow Assurance

| Document                         | Path                                                                                                               | Description                                                       |
| -------------------------------- | ------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------- |
| **Flow Assurance Overview**      | [docs/pvtsimulation/flow_assurance_overview.md](pvtsimulation/flow_assurance_overview.md)                             | **Integrated guide: hydrates, wax, asphaltenes, scale screening** |
| **Mineral Scale Formation**      | [docs/pvtsimulation/mineral_scale_formation.md](pvtsimulation/mineral_scale_formation.md)                             | **Carbonate/sulfate scale, seawater mixing, SR calculations**     |
| **Scale Prediction API**         | [docs/pvtsimulation/scale_prediction_api.md](pvtsimulation/scale_prediction_api.md)                                   | **API reference: empirical vs EOS, solid solution, compatibility** |
| **Process-Scale Troubleshooting** | [docs/pvtsimulation/process_scale_troubleshooting.md](pvtsimulation/process_scale_troubleshooting.md) | **Wet-route station screening, first-crossing evidence, matched-case diagnosis, and deposition boundaries** |
| **pH Stabilization & Corrosion** | [docs/pvtsimulation/ph_stabilization_corrosion.md](pvtsimulation/ph_stabilization_corrosion.md)                       | **Corrosion control, FeCO3 layer, Electrolyte CPA EoS**           |
| **Chemical Compatibility & RCA** | [docs/chemistry/chemical_compatibility_guide.md](chemistry/chemical_compatibility_guide.md)                           | **Production chemistry: compatibility, scale/CI/acid/scavenger, root cause analysis** |
| Hydrate Models                   | [docs/thermo/hydrate_models.md](thermo/hydrate_models.md)                                                             | Hydrate equilibrium models                                        |
| Structure-H Parameter Qualification | [docs/thermo/structure_h_parameter_qualification.md](thermo/structure_h_parameter_qualification.md) | Source-derived experimental data, offline preliminary fits, internal validation, and remaining component-parameter requirements |
| CO2–KCl Interaction Provenance   | [docs/thermo/co2_kcl_interaction_provenance.md](thermo/co2_kcl_interaction_provenance.md)                               | Electrolyte-CPA coefficient source, holdout diagnostics, override semantics, and qualification boundary |
| CO2-ion Furst Layer Ablation     | [docs/thermo/co2_divalent_furst_ablation.md](thermo/co2_divalent_furst_ablation.md)                                   | Controlled no-fit CaCl2/MgCl2 diagnostic; production parameter qualification remains on HOLD |
| Pitzer Hydrate Equilibrium       | [docs/thermo/pitzer_hydrate_equilibrium.md](thermo/pitzer_hydrate_equilibrium.md) | CO2/chloride brines, Pitzer water activities, bounded onset calculations and qualification limits |
| Hydrate Flash                    | [docs/thermodynamicoperations/hydrate_flash_operations.md](thermodynamicoperations/hydrate_flash_operations.md)       | Hydrate flash operations                                          |
| Wax Characterization             | [docs/thermo/characterization/wax_characterization.md](thermo/characterization/wax_characterization.md)               | Wax modeling, WAT calculation, flow assurance                     |
| Asphaltene Characterization      | [docs/thermo/characterization/asphaltene_characterization.md](thermo/characterization/asphaltene_characterization.md) | SARA analysis, CII, CPA parameters                                |

---

## Part III: Process Simulation

### Chapter 11: Process Fundamentals

| Document             | Path                                                                                           | Description                               |
| -------------------- | ---------------------------------------------------------------------------------------------- | ----------------------------------------- |
| Process Overview     | [docs/process/README.md](process/README.md)                                                             | Process simulation module                 |
| Energy Streams & Equipment Ports | [docs/process/energy_streams.md](process/energy_streams.md)                  | Typed heat, shaft-work, and electrical connections, unit-aware duties, buses, and shafts |
| Thermal Utility Quality and Exergy | [docs/process/thermal_utility_quality.md](process/thermal_utility_quality.md) | Temperature feasibility, Carnot factors, reversible-work quality, and utility selection |
| Thermal Utility Header Hydraulics | [docs/process/thermal_utility_hydraulics.md](process/thermal_utility_hydraulics.md) | Circulation flow, velocity, pressure loss, pump power, and capacity screening |
| Converter Load-Efficiency Curves | [docs/process/converter_load_efficiency_curves.md](process/converter_load_efficiency_curves.md) | Part-load performance for generators, transformers, and prime movers |
| Energy Network Dispatch | [docs/process/energy_dispatch.md](process/energy_dispatch.md) | Priority, minimum-cost, and minimum-emissions merit-order dispatch |
| Energy Time-Series Simulation | [docs/process/energy_time_series.md](process/energy_time_series.md) | Chronological profiles, transient execution, and integrated operational KPIs |
| Energy Unit Commitment | [docs/process/energy_unit_commitment.md](process/energy_unit_commitment.md) | Startup, minimum load, ramps, minimum up/down time, cost, and emissions |
| Offshore Energy Reference Case | [docs/process/offshore_energy_reference_case.md](process/offshore_energy_reference_case.md) | Fixed-KPI 24-hour offshore wind and gas-turbine benchmark |
| NeqSim Studio (Python) | [docs/process/neqsim-studio.md](process/neqsim-studio.md)                                        | Newcomer-friendly Python process builder (natural language, templates, wizard, edit-by-chat, gallery) |
| Process Guide        | [docs/wiki/process_simulation.md](wiki/process_simulation.md)                                     | Process simulation guide                  |
| Advanced Process     | [docs/wiki/advanced_process_simulation.md](wiki/advanced_process_simulation.md)                   | Advanced techniques                       |
| Logical Operations   | [docs/wiki/logical_unit_operations.md](wiki/logical_unit_operations.md)                           | Logical unit operations                   |
| Process Design       | [docs/process/process_design_guide.md](process/process_design_guide.md)                           | Process design guide                      |
| Design Framework     | [docs/process/DESIGN_FRAMEWORK.md](process/DESIGN_FRAMEWORK.md)                                   | Automated design & optimization framework |
| Pipeline Network Optimization | [docs/process/pipeline_network_optimization.md](process/pipeline_network_optimization.md) | NLP optimizer, sparse solver, Pareto, benchmarks |
| Gas Network Operations | [docs/process/gas_network_operations.md](process/gas_network_operations.md) | Conservative mixing, edge-local thermal hydraulics, quality, allocation, and linepack |
| Oil Network Operations | [docs/process/oil_network_operations.md](process/oil_network_operations.md) | Pumps, crude assays, tanks, parcels, blending, and cargo scheduling |

### Chapter 12: Process Systems & Models

| Document              | Path                                                                                                                       | Description               |
| --------------------- | -------------------------------------------------------------------------------------------------------------------------- | ------------------------- |
| ProcessModel Overview | [docs/process/processmodel/README.md](process/processmodel/README.md)                                                               | Process system management |
| ProcessSystem         | [docs/process/processmodel/process_system.md](process/processmodel/process_system.md)                                         | ProcessSystem class (connections, stream introspection, named controllers, unified elements) |
| ProcessModel          | [docs/process/processmodel/process_model.md](process/processmodel/process_model.md)                                           | Multi-process models      |
| ProcessModule         | [docs/process/processmodel/process_module.md](process/processmodel/process_module.md)                                         | Modular process units     |
| Process JSON Export   | [docs/process/process_json_export_and_e300_fluids.md](process/process_json_export_and_e300_fluids.md)                         | Export ProcessSystem and ProcessModel JSON for MCP, including E300-equivalent component properties, volume correction, stream-specific fluids, recycle settings, and convergence checks |
| Component Fate Report | [docs/process/component_fate_report.md](process/component_fate_report.md) | Automatic external stream discovery, independent component and phase mass rates, inlet shares and closure diagnostics |
| Graph Simulation      | [docs/process/processmodel/graph_simulation.md](process/processmodel/graph_simulation.md)                                     | Graph-based simulation    |
| Diagram Export        | [docs/process/processmodel/diagram_export.md](process/processmodel/diagram_export.md)                                         | PFD diagram export        |
| draw.io PFD Export    | [docs/process/processmodel/drawio_pfd_export.md](process/processmodel/drawio_pfd_export.md)                                   | Editable ISO-style PFD    |
| DEXPI Architecture    | [docs/process/processmodel/DIAGRAM_ARCHITECTURE_DEXPI_SYNERGY.md](process/processmodel/DIAGRAM_ARCHITECTURE_DEXPI_SYNERGY.md) | DEXPI integration         |
| Low-Flow Bypass       | [docs/process/processmodel/low_flow_bypass.md](process/processmodel/low_flow_bypass.md)                                       | Auto-bypass / manual deactivation of low-flow process sections; feed-flow configuration patterns for parallel trains |
| Parallel Scenario Sweeps | [docs/process/processmodel/parallel_scenario_sweeps.md](process/processmodel/parallel_scenario_sweeps.md)                  | Safe clone-and-run pattern for running parameter sweeps / DoE scenarios in parallel via ProcessSystem.copy() deep copy |
| Run Status            | [docs/process/processmodel/run_status.md](process/processmodel/run_status.md)                                                 | Detect failed runs and identify the failing unit via structured RunStatus / UnitRunStatus and schema-versioned JSON |
| Simulation Hooks      | [docs/process/simulation-hooks-and-events.md](process/simulation-hooks-and-events.md)                                         | Lifecycle hooks, ProcessEventBus, auto-validation for ProcessSystem and ProcessModel |
| **UniSim/HYSYS Conversion** | [docs/process/unisim-to-neqsim-conversion.md](process/unisim-to-neqsim-conversion.md)                                  | **Convert UniSim Design (.usc) models to NeqSim and export NeqSim back to UniSim — COM automation, mapping tables, topology reconstruction, verification** |
| **Exergy Analysis**   | [docs/process/exergy-analysis.md](process/exergy-analysis.md)                                                                 | **Plant-wide exergy destruction hotspots — ProcessSystem, ProcessModel, ExergyAnalysisReport API, JSON export** |
| **Production Allocation** | [docs/process/production-allocation.md](process/production-allocation.md)                                                  | **Back-allocate metered production to wells/sources via a linear recovery-factor proxy network — split factors, (I−A)v=b solve, mass closure, auto-detection, closed-form first-order uncertainty propagation, JSON export** |
| **Cached K-Value Fast Simulation** | [docs/process/k-value-fast-simulation.md](process/k-value-fast-simulation.md)                                      | **Run one rigorous base-case ProcessSystem, freeze separator K-values and fallback split factors, then execute fast source-rate scenarios without repeated EOS flashes** |
| **Screening & Sizing Calculators** | [docs/process/screening_calculators.md](process/screening_calculators.md)                                          | **Standalone serializable screening calculators — flare radiation (API 521), line sizing/erosion LOF (API RP 14E), flow-induced vibration (AVIFF), pump NPSH, control-valve sizing/noise (IEC 60534), thermowell strength (ASME PTC 19.3), pipeline overpressure protection, orifice metering (GPSA/ISO 5167), and crude desalting, each with optional Stream/Pump/Flare/Valve bridges and JSON output** |
| **Control-Valve Capacity Reserve** | [docs/process/valve_capacity_reserve.md](process/valve_capacity_reserve.md) | **Screen a saturated liquid control valve by comparing observed Cv reserve with the reserve predicted by its linear or equal-percentage characteristic, with explicit assumptions and limits** |

### Chapter 13: Streams & Mixers

| Document           | Path                                                                             | Description               |
| ------------------ | -------------------------------------------------------------------------------- | ------------------------- |
| Streams            | [docs/process/equipment/streams.md](process/equipment/streams.md)                   | Stream models             |
| Native aqueous tracers | [docs/process/aqueous_tracer_transport.md](process/aqueous_tracer_transport.md) | Native passive mass-flow ownership, mixer/splitter and separator entrainment, dry/rewet conservation, raw recycle residuals and explicit mg/kg/PTB bases |
| Mixers/Splitters   | [docs/process/equipment/mixers_splitters.md](process/equipment/mixers_splitters.md) | Mixer and splitter models |
| Equipment Overview | [docs/process/equipment/README.md](process/equipment/README.md)                           | Equipment module overview |
| Complete Equipment Catalog | [docs/process/equipment/equipment_catalog.md](process/equipment/equipment_catalog.md) | Source-generated inventory of every concrete `ProcessEquipmentInterface` class and its maintained guide |
| Energy Conversion Equipment | [docs/process/equipment/energy_conversion.md](process/equipment/energy_conversion.md) | Motors, generators, converters, typed utility sources and consumers, and energy-network solvers |

### Chapter 13b: Bio-Processing Unit Operations

| Document             | Path                                                   | Description                                                                                                                                                                                                 |
| -------------------- | ------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Bio-Processing Guide | [docs/process/bioprocessing.md](process/bioprocessing.md) | **Reactors, fermenters, enzyme treatment, solid-liquid separators, liquid-liquid extraction, multi-effect evaporators, dryers, crystallizers — mathematical models, design equations, simulation examples** |
| Solid Handling Equipment | [docs/process/equipment/solid_handling.md](process/equipment/solid_handling.md) | Feedstock preparation, dewatering, filtration, pressing, drying, evaporation, crystallization, and mass/energy closure |

### Chapter 14: Separation Equipment

| Document           | Path                                                                           | Description                                                                                                                                                                                                        |
| ------------------ | ------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Separators         | [docs/process/equipment/separators.md](process/equipment/separators.md)           | Two/three-phase separators, scrubbers, **entrainment specification (setEntrainment)**, design parameters, performance constraints (K-value, droplet cut size, retention time), Equinor TR3500 & API 12J compliance, **entrainment performance in mechanical design JSON**, **separation-efficiency report** (`calculateSeparationEfficiency()` → `SeparatorEfficiencyReport` with per-internal K-factor operating windows; `setEfficiencyModelEnabled` toggle), **GasScrubberMechanicalDesign internals API** (cyclones, mesh pads, vane packs, drain pipes, level alarms), **conformity checking** (`checkConformity()` with TR3500 rule set) |
| Separator Demisting Internals | (Java source) | **Demisting internal classes** (`process.mechanicaldesign.separator.internals`) — `DemistingInternal` (wire mesh, vane pack, cyclone; Souders-Brown velocity, Eu-number pressure drop, carry-over model), `DemistingInternalWithDrainage` (adds drainage efficiency). Used by `SeparatorMechanicalDesign` for mist eliminator sizing. |
| Separator Primary Separation | (Java source) | **Primary separation / inlet device classes** (`process.mechanicaldesign.separator.primaryseparation`) — `PrimarySeparation` (inlet momentum, bulk efficiency), `InletVane` (6000 Pa, 85%), `InletVaneWithMeshpad` (92%+mesh), `InletCyclones` (8000 Pa, 95%). Used by `SeparatorMechanicalDesign` bridge methods. |
| Gas Scrubber Internals API | (Java source) | **`GasScrubberMechanicalDesign`** — ~40 methods for configuring scrubber internals: `setInletDevice(String)`, `setDemistingCyclones(n, diam, deckElev, length)`, `setMeshPad(area, thickness)`, `setVanePack(area)`, drain pipes, level alarm elevations. Geometry owned by `SeparatorMechanicalDesign`; `Separator` delegates via computed getters. |
| Scrubber Conformity Checking | (Java source) | **Conformity checking package** (`process.mechanicaldesign.separator.conformity`) — `ConformityResult` (PASS/WARNING/FAIL, 90% threshold), `ConformityReport` (collection with `isConforming()`, `toTextReport()`), `ConformityRuleSet` (abstract base + `TR3500RuleSet`: K-factor ≤0.15, inlet momentum ≤15000 Pa, drainage head, cyclone-dp-to-drain ≤50 mbar, mesh-K ≤0.27). |
| Separator Entrainment Modeling | [docs/process/equipment/separator-entrainment-modeling.md](process/equipment/separator-entrainment-modeling.md) | **Enhanced physics-based separator performance** — droplet size distributions, flow regime prediction (Mandhane, Taitel-Dukler), inlet device modeling (7 types, Bothamley momentum), grade efficiency curves, Schiller-Naumann settling, **expanded internals database (70+ internals, 31 inlet devices, 25 vendor curves)**, K-factor flooding, three-phase liquid-liquid separation, **Csanady turbulence correction**, **API 12J compliance check**, **partial flooding model** (Fabian/GPSA), **auto liquid-liquid DSD** (Hinze/ε inlet dissipation), EOS-derived oil-water volume fractions, **vendor-certified efficiency curves** (from factory acceptance tests), **calibration framework** (manual, auto, grouped, CSV batch fitting, JSON reports), **mechanical design integration** (entrainment fractions, efficiency, calibration factors in `calcDesign()`/`toJson()`), **dynamic simulation integration** (transient entrainment via `runTransient()`, VU flash → performance calculator → outlet composition, vessel inventory preserved, two-phase and three-phase separators) |
| Emulsion Separation Studies | [Optional emulsion study](process/equipment/emulsion-separation-study.md) | Published dense-layer physics, critical capacity, conservative transient ledger, screening assumptions and agent discovery |
| Mercury Distribution Studies | [docs/process/mercury-distribution-study.md](process/mercury-distribution-study.md) | Mercury tracked through a process with UMR-PRU-MC: E300 fluid conversion, mercury in every stream and product, free liquid or solid mercury, accumulation in separators, mercury balance and agent discovery |
| Separator Entrainment Notebook | [examples/notebooks/separator_entrainment_modeling.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/separator_entrainment_modeling.ipynb) | **Jupyter notebook: separator entrainment modeling** — physics-based entrainment, droplet distributions, grade efficiency, internals selection, K-factor analysis, flow regime maps |
| Separator Vendor Curves & Calibration Notebook | [examples/notebooks/separator_vendor_curves_and_calibration.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/separator_vendor_curves_and_calibration.ipynb) | **Jupyter notebook: vendor curves & calibration** — expanded internals database (70+ records), 25 vendor-certified efficiency curves, vendor vs generic comparison, calibration framework (manual, auto, grouped, batch), JSON calibration reports, full database catalog export |
| Separator Dynamic Entrainment Notebook | [examples/notebooks/separator_dynamic_entrainment.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/separator_dynamic_entrainment.ipynb) | **Jupyter notebook: dynamic separator entrainment** — transient simulation with enhanced entrainment, entrainment tracking over time, feed rate disturbance response, with/without entrainment comparison, three-phase separator dynamic, matplotlib visualizations |
| Distillation       | [docs/process/equipment/distillation.md](process/equipment/distillation.md)       | Distillation columns, **ColumnSpecification**, builder pattern, solver options including **AUTO**, specification homotopy, side draws, pumparounds, condenser/reboiler modes, hydraulic pressure-drop coupling, shortcut initialization, tray efficiency, dynamic screening, rate-based packed columns, and MESH residual diagnostics |
| Distillation Wiki  | [docs/wiki/distillation_column.md](wiki/distillation_column.md)                   | Distillation column equations, solver details including **AUTO**, specification homotopy, outer tear variables for side draws, pumparounds, and hydraulics, convergence diagnostics, and MESH residual monitoring                                                                                                                |
| Absorbers          | [docs/process/equipment/absorbers.md](process/equipment/absorbers.md)             | Absorption equipment: **SimpleTEGAbsorber (Fs-factor sizing, dew point validation), SimpleAmineAbsorber (MDEA/DEA/MEA gas sweetening, design validation), RateBasedAbsorber (Onda/Billet-Schultes mass transfer, Hatta enhancement, packed column design)** |
| **H2S Scavenger**  | [docs/process/H2S_scavenger_guide.md](process/H2S_scavenger_guide.md)             | **Chemical scavenging of H2S from gas - triazine, glyoxal, iron sponge, caustic, liquid redox**                                                                                                                    |
| Membrane           | [docs/wiki/membrane_separation.md](wiki/membrane_separation.md)                   | Membrane separation                                                                                                                                                                                                |
| Membrane Equipment | [docs/process/equipment/membranes.md](process/equipment/membranes.md)             | Membrane equipment                                                                                                                                                                                                 |
| Filters            | [docs/process/equipment/filters.md](process/equipment/filters.md)                 | Oil and gas filter types, beta-ratio capture, measured/flow-scaled/Ergun pressure drop, dynamic loading, bypass, sulfur `S8` capture, and mechanical design                                                            |
| Water Treatment    | [docs/process/equipment/water_treatment.md](process/equipment/water_treatment.md) | **Hydrocyclones (physics-based d50, DSD integration, PDR model, liner sizing, OSPAR compliance, ASME VIII mechanical design), GasFlotationUnit (IGF/DGF, per-stage efficiency, reject flow)**, produced water treatment trains, OIW limits |
| Black-Oil Separator | [docs/process/equipment/black_oil_separator.md](process/equipment/black_oil_separator.md) | `SystemBlackOil` pressure-temperature separation with oil, free-gas, and water products for `ProcessSystem` |

### Chapter 15: Rotating Equipment

| Document          | Path                                                                                           | Description                                       |
| ----------------- | ---------------------------------------------------------------------------------------------- | ------------------------------------------------- |
| Compressors       | [docs/process/equipment/compressors.md](process/equipment/compressors.md)                         | Compressor models, drivers, speed-dependent power |
| Seal Support-System Monitoring | [docs/process/equipment/dry_gas_seal_monitoring.md](process/equipment/dry_gas_seal_monitoring.md) | Timed advisory supply/vent/buffer/separation monitoring |
| Compressor Seal Vent Studies | [docs/process/equipment/dry_gas_seal_vent_study.md](process/equipment/dry_gas_seal_vent_study.md) | Failure-case cavity pressures, vent sizing and process gas routed to flare, atmosphere and bearings |
| Dry Gas Seal Engineering Review | [docs/process/equipment/dry_gas_seal_engineering_review.md](process/equipment/dry_gas_seal_engineering_review.md) | Literature, standards scope, current-model audit, troubleshooting and validation roadmap |
| Compression Train Assessment | [docs/process/equipment/compression_train_assessment.md](process/equipment/compression_train_assessment.md) | Off-design acoustic coordinates, map queries and constrained net-export energy comparison |
| Seal Condensation and Conditioning | [docs/process/equipment/dry_gas_seal_conditioning.md](process/equipment/dry_gas_seal_conditioning.md) | Sampled liquid-risk evidence, flow bases and separated-gas thermal duties |
| Labyrinth Seal Leakage | [docs/process/equipment/labyrinth_seal_leakage.md](process/equipment/labyrinth_seal_leakage.md) | Straight-through seal leakage, tooth profiles, nozzle and Martin–Vermes options, choking, wet cavities and rig comparisons |
| Compressor Curves | [docs/process/equipment/compressor_curves.md](process/equipment/compressor_curves.md)             | Compressor performance curves                     |
| Compressor Anti-Surge Control | [docs/process/equipment/compressor_antisurge_control.md](process/equipment/compressor_antisurge_control.md) | Dynamic anti-surge recycle, pressure-speed control, predictive supervision, coordinated override philosophy, and application-design scan logic |
| Compressor Shaft (shared drive) | [docs/process/equipment/compressor_shaft.md](process/equipment/compressor_shaft.md) | Multiple compressor bodies on one shaft at a single common speed; iterate the common speed to the final discharge with floating intermediates |
| Integrated Compression and Power | [docs/process/equipment/integrated_compression_power.md](process/equipment/integrated_compression_power.md) | Match direct turbine, external electric and turbine-generator-motor supply to compressor duty, including conversion losses, fuel, shortfalls and validity limits |
| Compressor Thermal Model | [docs/compressor_thermal_model.md](compressor_thermal_model.md) | Metal-node temperature network, catalog templates, steady/transient screening, and deposition inputs |
| Compressor Design | [docs/process/CompressorMechanicalDesign.md](process/CompressorMechanicalDesign.md)               | Compressor mechanical design                      |
| Compressor Feasibility | [docs/process/compressor_design_feasibility.md](process/compressor_design_feasibility.md) | Feasibility report: mechanical, cost, suppliers, curves |
| Compressor Deposit / Degradation | [docs/process/compressor_deposit_degradation.md](process/compressor_deposit_degradation.md) | Mass-based fouling (S8, salt, scale, wax) → head/efficiency loss, degraded chart, per-impeller deposit location |
| Pumps             | [docs/process/equipment/pumps.md](process/equipment/pumps.md)                                     | Pump models                                       |
| Pump Guide        | [docs/wiki/pump_usage_guide.md](wiki/pump_usage_guide.md)                                         | Pump usage guide                                  |
| Pump Theory       | [docs/wiki/pump_theory_and_implementation.md](wiki/pump_theory_and_implementation.md)             | Pump theory                                       |
| Expanders         | [docs/process/equipment/expanders.md](process/equipment/expanders.md)                             | Expander models                                   |
| Turboexpander     | [docs/simulation/turboexpander_compressor_model.md](simulation/turboexpander_compressor_model.md) | Turboexpander model                               |
| Ejectors          | [docs/process/equipment/ejectors.md](process/equipment/ejectors.md)                               | Ejector systems                                   |

### Chapter 16: Heat Transfer Equipment

| Document                        | Path                                                                                                 | Description                                                                                                         |
| ------------------------------- | ---------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------- |
| Heat Exchangers                 | [docs/process/equipment/heat_exchangers.md](process/equipment/heat_exchangers.md)                       | Heat exchanger models                                                                                               |
| Heat Exchanger Automation | [Automatic instrumentation and tuning](process/equipment/heat_exchanger_automation.md) | Native four-port P&ID/DEXPI, conservative mixed-fluid/wall dynamics and source-bound PID studies |
| **Multi-Stream Heat Exchanger** | [docs/process/equipment/multistream_heat_exchanger.md](process/equipment/multistream_heat_exchanger.md) | **Comprehensive guide: composite curves, pinch analysis, LMTD, 1-3 unknown solvers for LNG/cryogenic applications** |
| **LNG Heat Exchanger (BAHX)**   | [docs/process/equipment/LNGHeatExchanger.md](process/equipment/LNGHeatExchanger.md)                     | **Brazed aluminium plate-fin: P1-P10 features, exergy, adaptive zones, Manglik-Bergles, transient, core sizing, freeze-out, maldistribution, mechanical design, cost** |
| **LNG Ageing Package**          | [docs/process/lng-ageing.md](process/lng-ageing.md)                                                     | **LNG weathering, stratification, rollover, BOG handling, methane number, sloshing, multi-tank ship models, ISO 6578** |
| Air Cooler                      | [docs/wiki/air_cooler.md](wiki/air_cooler.md)                                                           | Air cooler models                                                                                                   |
| **Process Sim Enhancements**    | [docs/process/process-simulation-enhancements.md](process/process-simulation-enhancements.md)           | **AirCooler thermal design, PackedColumn, column internals sizing, shortcut distillation, PVF flash, stream summary** |
| Reference Cooling Water | [Reference water and seawater cooling](process/equipment/reference_cooling_water.md) | IAPWS water/seawater properties, explicit exchanger utilities and supply sizing |
| Water Cooler                    | [docs/wiki/water_cooler.md](wiki/water_cooler.md)                                                       | Water cooler models                                                                                                 |
| Steam Heater                    | [docs/wiki/steam_heater.md](wiki/steam_heater.md)                                                       | Steam heater models                                                                                                 |
| **Water Cooler & Reboiler**     | [docs/process/equipment/water_cooler_reboiler.md](process/equipment/water_cooler_reboiler.md)           | **WaterCooler (IAPWS), ReBoiler for distillation**                                                                  |
| Mechanical Design               | [docs/wiki/heat_exchanger_mechanical_design.md](wiki/heat_exchanger_mechanical_design.md)               | HX mechanical design                                                                                                |
| Plate Heat Exchanger Design | [Plate design guide](process/mechanical_design/plate_heat_exchanger_design.md) | Martin correlations, channel/port losses, effectiveness–NTU, fouling and frame/bolt headroom |
| **Thermal-Hydraulic Design**    | [docs/process/mechanical_design/thermal_hydraulic_design.md](process/mechanical_design/thermal_hydraulic_design.md) | **Shell-and-tube thermal design: Gnielinski, Kern, Bell-Delaware, LMTD correction, vibration screening, zone analysis** |
| **Two-Phase Heat Transfer**     | [docs/process/mechanical_design/two_phase_heat_transfer.md](process/mechanical_design/two_phase_heat_transfer.md) | **Shah condensation, Chen/Gungor-Winterton boiling, Friedel/MSH two-phase pressure drop, Ebert-Panchal fouling, incremental zone analysis, tube inserts** |
| **Heat Integration (Pinch Analysis)** | [docs/process/equipment/heat_integration.md](process/equipment/heat_integration.md) | **PinchAnalysis class: Linnhoff method, composite curves, grand composite curve, minimum utility targeting, HeatStream model** |

### Chapter 17: Valves & Flow Control

| Document                      | Path                                                                                           | Description                                                                                                                                                            |
| ----------------------------- | ---------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Valves                        | [docs/process/equipment/valves.md](process/equipment/valves.md)                                   | Valve models                                                                                                                                                           |
| **Control Valves**            | [docs/process/equipment/control_valves.md](process/equipment/control_valves.md)                   | **CheckValve, LevelControlValve, PressureControlValve, ESD/PSD valves**                                                                                                |
| Valve Design                  | [docs/process/ValveMechanicalDesign.md](process/ValveMechanicalDesign.md)                         | Valve mechanical design                                                                                                                                                |
| **Multiphase Choke Flow**     | [docs/process/MultiphaseChokeFlow.md](process/MultiphaseChokeFlow.md)                             | **Sachdeva, Gilbert two-phase choke models**                                                                                                                           |
| **Well Choke Implementation** | [docs/process/well_choke_implementation.md](process/well_choke_implementation.md)                 | **Architecture, models, ThrottlingValve integration, Python usage**                                                                                                    |
| **Choke Valve Practice**      | [docs/process/choke_valve_practice.md](process/choke_valve_practice.md)                           | **Cv and discharge coefficient conversion, operating-range, clean-up and sand screening, Cv condition monitoring**                                                     |
| **Sand Management**           | [docs/process/sand_management.md](process/sand_management.md)                                     | **DNV-RP-O501 sand erosion (pipe, bend, tee, weld, reducer, probe, flexible pipe, choke gallery), tolerable sand rate, sand transport, acoustic sand detector calibration** |
| **Choke Collapse Analysis**   | [docs/process/choke-collapse.md](process/choke-collapse.md)                                       | **ChokeCollapseAnalyzer — critical pressure ratio, flashing & cavitation flags for throttling valves**                                                                 |
| **Inadvertent Valve Operation** | [docs/process/inadvertent-valve-operation.md](process/inadvertent-valve-operation.md)             | **InadvertentValveOperationAnalyzer — API 521 §4.4.13 / NORSOK P-002 §5.5 IVO scenario screening with severity, frequency and recommendations**                       |
| Flow Meters                   | [docs/wiki/flow_meter_models.md](wiki/flow_meter_models.md)                                       | Flow metering                                                                                                                                                          |
| Venturi                       | [docs/wiki/venturi_calculation.md](wiki/venturi_calculation.md)                                   | Venturi calculations                                                                                                                                                   |
| Tanks                         | [docs/process/equipment/tanks.md](process/equipment/tanks.md)                                     | Tank models                                                                                                                                                            |
| **Vessel Depressurization**   | [docs/process/equipment/vessel_depressurization.md](process/equipment/vessel_depressurization.md) | **Filling, blowdown, fire cases, transient wall HT, composite vessels, CNG/H2 tanks, flow assurance, real-gas beta, Biot correction, Rohsenow boiling, API reference** |
| **Measurement Devices**       | [docs/process/equipment/measurement_devices.md](process/equipment/measurement_devices.md)         | **Three-phase interface level (`OilLevelTransmitter` total liquid/oil-gas and `WaterLevelTransmitter` water-oil), CO2 emissions, FIV analysis, NMVOC, dew points, safety detectors**                                                                                                   |

### Chapter 18: Special Equipment

| Document                       | Path                                                                                       | Description                                                                                                        |
| ------------------------------ | ------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------ |
| Reactors                       | [docs/process/equipment/reactors.md](process/equipment/reactors.md)                           | All reactor types overview (PFR, CSTR, Gibbs, stoichiometric, ammonia, sulfur oxidation/deposition, bio-processing) |
| Multi-burner hot-oil heater | [docs/process/equipment/multi_burner_fired_heater.md](process/equipment/multi_burner_fired_heater.md) | Optional detailed chemistry, burner control and independent hot-oil energy balance |
| **Iron-Sulfide Wall Source**   | [docs/process/equipment/iron_sulfide_wall_source.md](process/equipment/iron_sulfide_wall_source.md) | **Historical FeS/FeCO3 wall inventory, oxygen-limited S8 source, uncertainty, condensate and warm-shaft deposition coupling** |
| **Plug Flow Reactor Guide**    | [docs/process/equipment/plug_flow_reactor.md](process/equipment/plug_flow_reactor.md)         | **Kinetic PFR: power-law/LHHW/reversible kinetics, catalyst bed, Ergun ΔP, energy modes, axial profiles, Python** |
| Gibbs Reactor                  | [docs/wiki/gibbs_reactor.md](wiki/gibbs_reactor.md)                                           | Gibbs reactor                                                                                                      |
| Electrolyzers                  | [docs/process/equipment/electrolyzers.md](process/equipment/electrolyzers.md)                 | Electrolyzer systems                                                                                               |
| CO2 Electrolyzer               | [docs/pvtsimulation/CO2ElectrolyzerExample.md](pvtsimulation/CO2ElectrolyzerExample.md)       | CO2 electrolyzer example                                                                                           |
| Flares                         | [docs/process/equipment/flares.md](process/equipment/flares.md)                               | Flare systems                                                                                                      |
| Flare Header Network           | [docs/process/equipment/flare_header_network.md](process/equipment/flare_header_network.md)   | Unit operation for relief header hydraulics: back pressure, Mach number and rho v2 per pipe, tees, parallel headers, knock-out drum, tip, transient |
| Legacy SimpleAdsorber boundary     | [docs/process/equipment/adsorbers.md](process/equipment/adsorbers.md)                         | Unqualified MDEA-loading prototype; use maintained absorber or adsorption-bed models for new work                 |
| **Adsorption Bed (Transient)** | [docs/process/equipment/adsorption_bed.md](process/equipment/adsorption_bed.md)               | **Fixed-bed adsorption with LDF mass transfer, MTZ, PSA/TSA cycles**                                               |
| **Mercury Removal Guard Bed**  | [docs/process/mercury_removal.md](process/mercury_removal.md)                                 | **Chemisorption (PuraSpec), transient bed loading, breakthrough, degradation, mechanical design, cost estimation** |
| Power Generation               | [docs/process/equipment/power_generation.md](process/equipment/power_generation.md)           | **GasTurbine, SteamTurbine, HRSG, CombinedCycleSystem, FuelCell, renewables (SolarPanel, WindTurbine, WindFarm). Capacity constraints, auto-sizing, and optimization integration. `gasturbine` sub-package: GasTurbineCatalog (14 aero/industrial models), GasTurbineUnit, TurbineDispatchOptimizer (N+1 reserve), LateLifeRetrofitStudy, CO2TaxSchedule (Norway 2020-2040), GasTurbineDegradation, GasTurbineEmissions** |
| Diff. Pressure                 | [docs/process/equipment/differential_pressure.md](process/equipment/differential_pressure.md) | Orifice plates, flow measurement                                                                                   |
| Manifolds                      | [docs/process/equipment/manifolds.md](process/equipment/manifolds.md)                         | Multi-stream routing                                                                                               |
| **Battery Storage**            | [docs/process/equipment/battery_storage.md](process/equipment/battery_storage.md)             | **Energy storage systems, charge/discharge cycles, grid integration**                                              |
| Solar Panel                    | [docs/wiki/solar_panel.md](wiki/solar_panel.md)                                               | Solar panel models                                                                                                 |
| **Failure Mode Modeling**      | [docs/process/equipment/failure_modes.md](process/equipment/failure_modes.md)                 | **Equipment failure modes, reliability analysis, MTBF/MTTR calculations**                                          |

### Chapter 19: Wells, Pipelines & Subsea

| Document                              | Path                                                                                               | Description                                                                                                                                              |
| ------------------------------------- | -------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Wells                                 | [docs/process/equipment/wells.md](process/equipment/wells.md)                                         | Well equipment                                                                                                                                           |
| Well Simulation                       | [docs/simulation/well_simulation_guide.md](simulation/well_simulation_guide.md)                       | Well simulation guide                                                                                                                                    |
| Well & Choke                          | [docs/simulation/well_and_choke_simulation.md](simulation/well_and_choke_simulation.md)               | Choke valve simulation                                                                                                                                   |
| Well Allocation                       | [docs/process/equipment/well_allocation.md](process/equipment/well_allocation.md)                     | Production allocation for commingled wells, VFM, well test methods                                                                                       |
| VFPPROD Table Pipelines | [VfpPipeline](process/equipment/vfp_pipeline.md) | Qualified-table interpolation and inversion with explicit thermal and standard-volume bases |
| Pipelines                             | [docs/process/equipment/pipelines.md](process/equipment/pipelines.md)                                 | Pipeline and riser models                                                                                                                                |
| **Piping Route Builder**              | [docs/process/piping_route_builder.md](process/piping_route_builder.md)                               | **STID/E3D line-list route hydraulics: build serial Beggs-and-Brill pipe models from route tables, fittings, valves, elevations, and equipment nodes**    |
| **TwoFluidPipe Model**                | [docs/process/TWOFLUIDPIPE_MODEL.md](process/TWOFLUIDPIPE_MODEL.md)                                   | **Two-fluid multiphase flow model**                                                                                                                      |
| **Sand from well screens to plant piping** | [docs/process/pipeline-sand-transport.md](process/pipeline-sand-transport.md) | Completion size-bin passing rates, piecewise-steady pipe deposition/pickup, connected-line mass closure, and completed-pig receiver ledger with explicit qualification limits |
| **Experimental pig mechanics** | [Pig motion](process/pig-motion.md) | Prescribed-pressure breakaway, stop/restart, reversal, first-position events and mechanical work; distributed hydraulic coupling pending |
| **Dewatering pig train and drying time** | [Pipeline dewatering and drying](process/pipeline-dewatering-and-drying.md) | Pig-train hydraulics on an elevation profile, film left by a train with MEG batches, outlet water content against time with CPA. |
| **Post-pigging MEG/water transfer** | [TwoFluidPipeFilmDrying](process/TwoFluidPipeFilmDrying.md) | Experimental non-equilibrium gas/aqueous component transfer and residual liquid inventories. |
| **Compositional Line-Pack Pipe**     | [docs/process/compositional-linepack-pipe.md](process/compositional-linepack-pipe.md)                 | **Conservative compositional transient of long gas/condensate lines: retrograde condensation, depressurisation, restart, dew-point-guarded delivery** |
| **Non-Equilibrium Two-Phase Pipe Flow** | [docs/process/non-equilibrium-two-phase-pipe-flow.md](process/non-equilibrium-two-phase-pipe-flow.md) | **Film-model interphase heat and mass transfer in the TwoFluidPipe transient: rate laws, interfaces, coefficients, verification and limits** |
| **Severe-Slug Analyser**              | [docs/process/severe-slug-analyser.md](process/severe-slug-analyser.md)                               | **Lumped dynamic flowline–riser severe-slugging screen: units, regime labels, pressure swing, limits; three-phase bounds of the Taitel diagnostic** |
| **TwoFluidPipe Detailed Review**      | [docs/wiki/two_fluid_model_review.md](wiki/two_fluid_model_review.md)               | **Mathematical equations, slug flow physics, Lagrangian tracking**                                                                                       |
| **TwoFluidPipe Tutorial (Jupyter)**   | [docs/examples/TwoFluidPipe_Tutorial.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/TwoFluidPipe_Tutorial.ipynb)                  | **Interactive notebook: multiphase flow, slug tracking, terrain effects, heat transfer**                                                                 |
| **TwoFluidPipe Comprehensive Tutorial** | [examples/notebooks/TwoFluidPipeMultiphaseFlowTutorial.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/TwoFluidPipeMultiphaseFlowTutorial.ipynb) | **Complete guide: steady-state, transient, three-phase (gas-oil-water), terrain effects, heat transfer, Beggs-Brill validation, slug tracking** |
| **Risers**                            | [docs/process/equipment/pipelines.md#risers](process/equipment/pipelines.md#risers)                   | **SCR, TTR, Flexible, Lazy-Wave risers**                                                                                                                 |
| Beggs & Brill                         | [docs/process/PipeBeggsAndBrills.md](process/PipeBeggsAndBrills.md)                                   | Beggs & Brill correlation                                                                                                                                |
| **Multiphase Flow Correlations**      | [docs/process/equipment/multiphase_flow_correlations.md](process/equipment/multiphase_flow_correlations.md) | **Hagedorn-Brown (1965), Mukherjee-Brill (1985), comparison with Beggs & Brill — holdup, pressure gradient, flow pattern** |
| **CO2 Injection Well Analysis**       | [docs/process/co2_injection_well_analysis.md](process/co2_injection_well_analysis.md)                  | **CO2InjectionWellAnalyzer, ImpurityMonitor, TransientWellbore, CO2FlowCorrections — integrated safety analysis for CO2 injection wells**                 |
| **Hydrogen Production**               | [docs/process/hydrogen_production.md](process/hydrogen_production.md)                                  | **SMR/ATR/POX route templates, WGS, CO2 capture/compression, H2 drying/compression, carbon intensity, PSACascade, Electrolyzer — blue/green H2 plant modeling** |
| **Solid Hydride Storage Screening** | [docs/process/hydride_storage_screening.md](process/hydride_storage_screening.md) | Stoichiometric and crystallographic H2 capacity, desorption Gibbs energy and pressure-dependent equilibrium from material inputs and NeqSim hydrogen fugacity |
| Networks                              | [docs/process/equipment/networks.md](process/equipment/networks.md)                                   | Pipeline network modeling                                                                                                                                |
| **Looped Pipeline Networks**          | [docs/process/equipment/looped_networks.md](process/equipment/looped_networks.md)                     | **Hardy Cross solver, ring mains, parallel pipelines, loop detection**                                                                                   |
| **Production Well Networks**          | [docs/process/equipment/production_well_networks.md](process/equipment/production_well_networks.md)   | **IPR (PI, Vogel, Fetkovich), chokes, tubing VLP, multiphase pipe, artificial lift, water handling, sand/solids, corrosion, emissions in NR-GGA solver** |
| **Production Network Tutorial**       | [examples/notebooks/production_well_network.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/production_well_network.ipynb) | **8-example notebook: IPR models, choke sensitivity, complete well system, multi-well gathering, choke allocation optimization**                    |
| **Advanced Network Features**         | [examples/notebooks/production_network_advanced_features.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/production_network_advanced_features.ipynb) | **Artificial lift, 120-well scale, water handling, sand erosion (DNV RP O501), corrosion (NORSOK M-506), GHG emissions** |
| **Looped Network Solver**             | [docs/process/PIPELINE_NETWORK_SOLVER_ENHANCEMENT.md](process/PIPELINE_NETWORK_SOLVER_ENHANCEMENT.md) | **Hardy Cross looped network solver for ring mains and parallel pipelines**                                                                              |
| **Looped Network Tutorial**           | [docs/examples/LoopedPipelineNetworkExample.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/LoopedPipelineNetworkExample.ipynb)    | **Interactive notebook: ring mains, offshore rings, loop detection, Hardy Cross**                                                                        |
| **Network Solver Tutorial**           | [docs/examples/NetworkSolverTutorial.md](examples/NetworkSolverTutorial.md)                           | **Tutorial for pipeline network solvers with worked examples**                                                                                           |
| **Pipe Fittings & Equivalent Length** | [docs/process/PIPE_FITTINGS_EQUIVALENT_LENGTH.md](process/PIPE_FITTINGS_EQUIVALENT_LENGTH.md)         | **Equivalent length method for fittings: elbows, tees, valves, reducers per CRANE TP-410**                                                               |
| Reservoirs                            | [docs/process/equipment/reservoirs.md](process/equipment/reservoirs.md)                               | Reservoir modeling                                                                                                                                       |
| **Out-of-Zone Injection**             | [docs/process/out_of_zone_injection.md](process/out_of_zone_injection.md)                             | **Multi-zone injection, fracture containment, annular leakage, MAASP (API RP 90), cement degradation, conformance monitoring**                           |
| **Out-of-Zone Injection Tutorial**    | [examples/notebooks/out_of_zone_injection.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/out_of_zone_injection.ipynb)| **Interactive notebook: WellFlow injection mode, thermal stress, cement CO2 degradation, Hall plot**                                                     |
| Subsea Systems                        | [docs/process/equipment/subsea_systems.md](process/equipment/subsea_systems.md)                       | Subsea wells and flowlines                                                                                                                               |
| Subsea Equipment                      | [docs/process/equipment/subsea_equipment.md](process/equipment/subsea_equipment.md)                   | SubseaWell, SimpleFlowLine, flow assurance                                                                                                               |
| **Subsea Trees**                      | [docs/process/equipment/subsea_trees.md](process/equipment/subsea_trees.md)                           | **Christmas trees: horizontal/vertical, dual-bore, valve configurations, wellhead integration**                                                          |
| **Subsea Manifolds**                  | [docs/process/equipment/subsea_manifolds.md](process/equipment/subsea_manifolds.md)                   | **Production/injection manifolds, valve skids, well routing, gathering systems**                                                                         |
| **Subsea Boosters**                   | [docs/process/equipment/subsea_boosters.md](process/equipment/subsea_boosters.md)                     | **Subsea pumps & compressors, helico-axial/multiphase, performance curves**                                                                              |
| **Umbilicals**                        | [docs/process/equipment/umbilicals.md](process/equipment/umbilicals.md)                               | **Control umbilicals: hydraulic, electrical, chemical injection lines**                                                                                  |
| **SURF Subsea Equipment**             | [docs/process/SURF_SUBSEA_EQUIPMENT.md](process/SURF_SUBSEA_EQUIPMENT.md)                             | **Comprehensive SURF equipment: PLET, PLEM, manifolds, trees, jumpers, umbilicals, flexible pipes, boosters with mechanical design and cost estimation** |
| **Well Mechanical Design**            | [docs/process/well_mechanical_design.md](process/well_mechanical_design.md)                           | **Standards-based well design: barrier elements/envelopes per NORSOK D-010, MAASP per API RP 90, CSV-driven design factors, cost estimation**            |

### Chapter 20: Utility Equipment

| Document                     | Path                                                                                                       | Description                                                                                      |
| ---------------------------- | ---------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| Utility Overview             | [docs/process/equipment/util/README.md](process/equipment/util/README.md)                                           | Utility equipment                                                                                |
| Adjusters                    | [docs/process/equipment/util/adjusters.md](process/equipment/util/adjusters.md)                               | **Adjuster (single-variable) and MultiVariableAdjuster (Broyden quasi-Newton for N simultaneous specs)** |
| Recycles                     | [docs/process/equipment/util/recycles.md](process/equipment/util/recycles.md)                                 | Recycle units                                                                                    |
| Calculators                  | [docs/process/equipment/util/calculators.md](process/equipment/util/calculators.md)                           | Calculator units                                                                                 |
| **Stream Saturator**         | [docs/process/equipment/util/saturators.md](process/equipment/util/saturators.md)                             | **Water saturation utility for simulating reservoir conditions and wet gas systems**             |
| **Stream Fitters**           | [docs/process/equipment/util/stream_fitters.md](process/equipment/util/stream_fitters.md)                     | **GORfitter, MPFMfitter: GOR/GVF adjustment, MPFM reference fluids**                             |
| **Fuel Gas System**          | [docs/process/equipment/util/fuel_gas_system.md](process/equipment/util/fuel_gas_system.md)                   | **Complete fuel gas conditioning: gas turbines, fired heaters, pilots, Wobbe Index, JT cooling** |
| **Utility Air System**       | [docs/process/equipment/util/utility_air_system.md](process/equipment/util/utility_air_system.md)             | **ISO 8573-1 utility air: instrument/plant/breathing air, compressor/dryer sizing**              |
| **Refrigeration Systems**    | [docs/process/equipment/refrigeration.md](process/equipment/refrigeration.md)                                 | **Rigorous multi-level vapour-compression refrigeration: economizers, flash inter-cooling, cascades, process-cooler integration** |
| **Produced Water Degassing** | [docs/process/equipment/util/produced_water_degassing.md](process/equipment/util/produced_water_degassing.md) | **Multi-stage degassing with GHG emissions per Norwegian regulations (Aktivitetsforskriften)**   |

### Chapter 21: Process Control

| Document                 | Path                                                                                       | Description                                      |
| ------------------------ | ------------------------------------------------------------------------------------------ | ------------------------------------------------ |
| Controllers              | [docs/process/controllers.md](process/controllers.md)                                         | Process controllers                              |
| Process Control          | [docs/wiki/process_control.md](wiki/process_control.md)                                       | Control systems                                  |
| Dynamic Simulation Guide | [docs/simulation/dynamic_simulation_guide.md](simulation/dynamic_simulation_guide.md)         | Comprehensive dynamic/transient simulation guide |
| Transient Simulation     | [docs/wiki/process_transient_simulation_guide.md](wiki/process_transient_simulation_guide.md) | Transient simulation patterns                    |

### Chapter 22: Optimization and Constraints

> **January 2026 Update:** ProductionOptimizer now includes configuration validation, stagnation detection, warm start, bounded LRU cache, and infeasibility diagnostics. See updated tutorials for details.

| Document                             | Path                                                                                                             | Description                                                                                                                               |
| ------------------------------------ | ---------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| **Engineering Utilities Reference**  | [docs/util/engineering_utilities.md](util/engineering_utilities.md)                                                  | **FluidBuilder, HMB, SensitivityAnalysis, MonteCarloSimulator, ConvergenceDiagnostics, HydrateRiskMapper, EOSComparison**                |
| **Process Engineering Utilities v2** | [docs/process/engineering_utilities_v2.md](process/engineering_utilities_v2.md)                                     | **PinchAnalyzer, DCFCalculator, DebottleneckAnalyzer, FiredHeater, ProcessValidator, CoolingWaterSystem**                                |
| **Optimization & Constraints Guide** | [docs/process/optimization/OPTIMIZATION_AND_CONSTRAINTS.md](process/optimization/OPTIMIZATION_AND_CONSTRAINTS.md)   | **COMPREHENSIVE: Complete guide to optimization algorithms, constraint types, bottleneck analysis, and practical examples**               |
| **Optimization Overview**            | [docs/process/optimization/OPTIMIZATION_OVERVIEW.md](process/optimization/OPTIMIZATION_OVERVIEW.md)                 | **START HERE: Introduction to process optimization, when to use ProcessOptimizationEngine vs ProductionOptimizer**                        |
| **Process Researcher**               | [docs/process/optimization/process-researcher.md](process/optimization/process-researcher.md)                       | **Generate, simulate, optimize, and rank candidate flowsheets from feed/product targets, including reaction routes**                      |
| **ProductionOptimizer Tutorial**     | [docs/examples/ProductionOptimizer_Tutorial.md](examples/ProductionOptimizer_Tutorial.md)                           | **Interactive Jupyter notebook with complete ProductionOptimizer guide: algorithms, single/multi-variable, Pareto, constraints**          |
| **Python Optimization Tutorial**     | [docs/examples/NeqSim_Python_Optimization.md](examples/NeqSim_Python_Optimization.md)                               | **Using SciPy/Python optimizers with NeqSim process simulations: constraints, Pareto, global optimization**                               |
| **Capacity Constraint Framework**    | [docs/process/CAPACITY_CONSTRAINT_FRAMEWORK.md](process/CAPACITY_CONSTRAINT_FRAMEWORK.md)                           | **Framework for equipment capacity limits, bottleneck detection, utilization tracking, and AIV/FIV vibration analysis**                   |
| **Equipment Utilization via Mechanical Design** | [docs/process/equipment_utilization_via_mechanical_design.md](process/equipment_utilization_via_mechanical_design.md) | **Set design limits on MechanicalDesign so capacity utilization can be calculated and reported for any equipment type**                 |
| **Optimizer Plugin Architecture**    | [docs/process/optimization/OPTIMIZER_PLUGIN_ARCHITECTURE.md](process/optimization/OPTIMIZER_PLUGIN_ARCHITECTURE.md) | **Equipment capacity strategies, throughput optimization, gradient descent, sensitivity analysis, shadow prices, and Eclipse VFP export** |
| **External Optimizer Integration**   | [docs/integration/EXTERNAL_OPTIMIZER_INTEGRATION.md](integration/EXTERNAL_OPTIMIZER_INTEGRATION.md)                 | **ProcessSimulationEvaluator for Python/SciPy/NLopt/Pyomo integration with gradient estimation**                                          |
| **Capacity Constraints Demo**        | [examples/notebooks/capacity_constraints_optimization_demo.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/capacity_constraints_optimization_demo.ipynb) | **Interactive notebook: constraint builder API, equipment/system queries, strategy registry, enable/disable, flow sweep, utilization charts** |
| **Web API / JSON Process Builder**   | [docs/integration/web_api_json_process_builder.md](integration/web_api_json_process_builder.md)                     | **Build and run process simulations from JSON, structured error responses, equipment wiring API, multi-user session management**          |
| **MCP Core Layer**                   | [docs/integration/mcp_neqsim_core_layer.md](integration/mcp_neqsim_core_layer.md)                                  | **MCP runners (FlashRunner, ProcessRunner, Validator, ComponentQuery), typed models, example/schema catalogs**                            |
| **MCP Getting Started**              | [docs/integration/mcp_getting_started.md](integration/mcp_getting_started.md)                                       | **5-minute guide: connect any LLM to NeqSim via MCP — setup, first calculation, tool selection, common patterns**                        |
| **MCP Server Guide**                | [docs/integration/mcp_server_guide.md](integration/mcp_server_guide.md)                                             | **Quarkus MCP Server for VS Code Copilot, Claude Desktop, Cursor — installation, tools, resources, testing**                              |
| **MCP Agentic Workflow Improvements** | [docs/integration/mcp_agentic_workflow_improvements.md](integration/mcp_agentic_workflow_improvements.md)          | **Response contracts, provenance, validation-first execution, all-tool schema/example coverage, setup templates, process JSON contracts, benchmark trust, lifecycle metadata, safety gates, and coverage tests for MCP agent workflows** |
| **Production Optimization Guide**    | [docs/examples/PRODUCTION_OPTIMIZATION_GUIDE.md](examples/PRODUCTION_OPTIMIZATION_GUIDE.md)                         | **Complete guide to production optimization with Java and Python examples**                                                               |
| **Reservoir-to-Market Optimization** | [docs/examples/reservoir_to_market_optimization.md](examples/reservoir_to_market_optimization.md)                   | **Notebook: integrated reservoir-to-market value chain optimization — production, plant operation, energy, CO₂, economics, multi-objective trade-offs** |
| **ProcessModel Plant Optimization**  | [docs/examples/processmodel_plant_optimization.md](examples/processmodel_plant_optimization.md)                     | **Notebook: closed-loop multi-area ProcessModel optimization via ProcessAutomation adjustable parameters, evaluate() gating, utilization snapshots** |
| **Oil & Gas Production & Energy Optimization** | [docs/examples/oilgas_production_energy_optimization.md](examples/oilgas_production_energy_optimization.md) | **Notebook: optimize production for throughput and energy efficiency, Pareto trade-off of rate vs compression power and CO₂ emissions** |
| **Autosize & Optimize Workflows**    | [docs/examples/autosize_and_optimize_workflows.md](examples/autosize_and_optimize_workflows.md)                     | **Notebook: auto-size equipment from mechanical design, then optimize operating setpoints with capacity-constraint awareness**            |
| **Pressure Boundary Optimization**   | [docs/process/pressure_boundary_optimization.md](process/pressure_boundary_optimization.md)                         | **Calculate flow rates for pressure boundaries, generate Eclipse VFP lift curves, optimize compressor power**                             |
| **VFP Export Contract** | [docs/process/optimization/vfp-export-contract.md](process/optimization/vfp-export-contract.md) | Supplied well BHP, complete axes, unit conversion and screening boundaries |
| **VFP Lift Curve Builder** | [docs/process/optimization/vfp-lift-curve-builder.md](process/optimization/vfp-lift-curve-builder.md) | VfpTableBuilder, tubing survey and forward-model lift providers, rate cap, sanity enforcement, deck round trip |
| **Flow Rate Optimization**           | [docs/process/optimization/flow-rate-optimization.md](process/optimization/flow-rate-optimization.md)               | **Comprehensive flow rate optimizer with lift curve generation for Eclipse reservoir simulation**                                         |
| **Compressor Optimization Guide**    | [docs/process/optimization/COMPRESSOR_OPTIMIZATION_GUIDE.md](process/optimization/COMPRESSOR_OPTIMIZATION_GUIDE.md) | **Specialized guide for compressor train optimization, anti-surge control, and power minimization**                                       |
| **Practical Examples**               | [docs/process/optimization/PRACTICAL_EXAMPLES.md](process/optimization/PRACTICAL_EXAMPLES.md)                       | **Working examples for optimization scenarios including gas processing, LNG, and offshore platforms**                                     |
| **SQP Optimizer**                    | [docs/process/optimization/sqp_optimizer.md](process/optimization/sqp_optimizer.md)                                 | **Sequential Quadratic Programming — constrained NLP with BFGS Hessian, active-set QP, L1 merit function**                              |

### Chapter 23: Mechanical Design

| Document                          | Path                                                                                                                                                   | Description                                                                                                                      |
| --------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------- |
| Mechanical Design                 | [docs/process/mechanical_design.md](process/mechanical_design.md)                                                                                         | Mechanical design overview, process design parameters, validation, and JSON export                                               |
| **Equipment Sizing Coverage**    | [docs/process/mechanical_design/equipment-sizing-coverage.md](process/mechanical_design/equipment-sizing-coverage.md)                                     | **Implemented sizing routes, separate sizing methods, and mechanical-design scope boundaries**                                   |
| **Process-Duty Sizing**           | [docs/process/mechanical_design/process_duty_sizing.md](process/mechanical_design/process_duty_sizing.md)                                                 | **Preliminary sizing routes, required engineering inputs, units, and validation limits**                                          |
| **Reactor Mechanical Sizing**     | [docs/process/reactor_mechanical_sizing.md](process/reactor_mechanical_sizing.md)                                                                         | **Reactor capacity bases, geometry, mechanical scope, required project inputs, and validation**                                   |
| **Equipment Design Parameters**   | [docs/process/EQUIPMENT_DESIGN_PARAMETERS.md](process/EQUIPMENT_DESIGN_PARAMETERS.md)                                                                     | **Comprehensive guide to autoSize vs MechanicalDesign, manual sizing, validation methods, and capacity constraints**             |
| **Process Design Parameters**     | [docs/process/mechanical_design.md#process-design-parameters](process/mechanical_design.md#process-design-parameters)                                     | **Industry-standard process design parameters for separators, compressors, pumps, heat exchangers**                              |
| **Design Validation**             | [docs/process/mechanical_design.md#design-validation](process/mechanical_design.md#design-validation)                                                     | **Validation methods per API-610, API-617, TEMA, API-12J standards**                                                             |
| **Mechanical Design Report**      | [docs/process/mechanical_design.md#comprehensive-mechanical-design-report-json](process/mechanical_design.md#comprehensive-mechanical-design-report-json) | **Combined JSON output for all mechanical design data (equipment + piping)**                                                     |
| **Line List & SAS Signal Budget** | [docs/process/mechanical_design/line_list_and_signal_budget.md](process/mechanical_design/line_list_and_signal_budget.md) | **LineList: per-line service, conditions, NORSOK P-002 line sizing, velocity, pressure gradient, erosional ratio, design P/T, CSV/JSON; InstrumentScheduleGenerator.getSignalBudget I/O counts with spare** |
| **Compressor Casing Design**      | [docs/process/CompressorMechanicalDesign.md#casing-wall-thickness-asme-viii-div-1-ug-27](process/CompressorMechanicalDesign.md#casing-wall-thickness-asme-viii-div-1-ug-27) | **Compressor casing design per API 617 / ASME VIII: wall thickness, material selection, flange rating, nozzle loads, NACE MR0175, thermal growth, split-line bolts, barrel casing** |
| Design Standards                  | [docs/process/mechanical_design_standards.md](process/mechanical_design_standards.md)                                                                     | Design standards                                                                                                                 |
| **Standards Implementation Program** | [docs/process/process_design_standards_program.md](process/process_design_standards_program.md)                                                         | Standards priorities, evidence gates, requirement coverage, and change control                                                   |
| **Typed Standards Migration**     | [docs/process/standard_design_kernel_migration.md](process/standard_design_kernel_migration.md)                                                           | Fail-closed migration to explicit editions, kernels, requirement packs, and complete case envelopes                              |
| Design Database                   | [docs/process/mechanical_design_database.md](process/mechanical_design_database.md)                                                                       | Design database                                                                                                                  |
| **Pipeline Mechanical Design**    | [docs/process/pipeline_mechanical_design.md](process/pipeline_mechanical_design.md)                                                                       | **Comprehensive pipeline mechanical design with wall thickness, stress analysis, cost estimation**                               |
| **Typed Onshore Pipeline Design** | [Onshore pipeline screening](process/onshore_pipeline_design.md) | Explicit B31.4/B31.8 factors, independent stress/test checks, stock-wall selection and specialist referrals |
| **Class Location and Development** | [Class-location route study](process/pipeline_class_location_study.md) | Exact building-count events, explicit class/boundary/facility rules, development comparison and segmented steel quantities |
| **Buried-Pipe Restraint** | [Buried restraint and transitions](process/buried_pipe_restraint_analysis.md) | Signed anchor force, soil-friction envelope, end movement and operation/test/shut-in/cold load cases |
| **Native Hydrotest Planning** | [Hydrotest planning](process/pipeline_hydrotest_planning.md) | Minimum section partition including both sides of material transitions; fill volume and sealed-liquid thermal response |
| **Decompression and Fracture Screening** | [Decompression and fracture](process/pipeline_decompression_fracture_screening.md) | Equilibrium acoustic derivative and wave curve, bounded Battelle comparison and explicit CO2/hydrogen/high-strength referrals |
| **Lined Pipe Gas Permeation** | [Lined pipe annulus](process/lined_pipe_annulus_permeation.md) | Transient gas permeation through a thermoplastic liner, annulus pressure, depressurisation rate limit and liner collapse screening |
| **Onshore Route Checks** | [Crossings, buoyancy and upheaval](process/mechanical_design/onshore_route_screening.md) | Explicit API RP 1102 chart factors, coating/restraint sizing and elastic overbend screening |
| **DNV-RP-F109 On-Bottom Stability** | [docs/process/dnv_rp_f109_on_bottom_stability.md](process/dnv_rp_f109_on_bottom_stability.md)                                                           | **Fail-closed vertical, transparent absolute-static lateral, and external-response displacement screening for pipelines, cables, and umbilicals** |
| **DNV-ST-F101 Pipeline Screening** | [docs/process/dnv_st_f101_pipeline_screening.md](process/dnv_st_f101_pipeline_screening.md)                                                               | **Fail-closed 2021 screening for containment, collapse, propagation, load interaction, fatigue, pressure cases, ovality, fabrication, and installation strain** |
| **Early-Phase Tie-back Design**   | [docs/process/tieback_early_phase_design.md](process/tieback_early_phase_design.md)                                                                       | **Tie-back workflow: shut-in wellhead pressure, API RP 14E sizing, two-fluid hydraulics on a surveyed route, F101 wall thickness, and the wall/insulation coupling** |
| **Topside Piping Design**         | [docs/process/topside_piping_design.md](process/topside_piping_design.md)                                                                                 | **Topside piping design with velocity, support spacing, vibration (AIV/FIV), stress analysis per ASME B31.3**                    |
| **Manifold Mechanical Design**    | [docs/process/equipment/manifold_design.md](process/equipment/manifold_design.md)                                                                         | **Manifold design for topside, onshore, and subsea with velocity limits, reinforcement, support per ASME B31.3 and DNV-ST-F101** |
| **Riser Mechanical Design**       | [docs/process/riser_mechanical_design.md](process/riser_mechanical_design.md)                                                                             | **Riser design with catenary mechanics, VIV, fatigue per DNV-OS-F201**                                                           |
| **Pipeline Design Math**          | [docs/process/pipeline_mechanical_design_math.md](process/pipeline_mechanical_design_math.md)                                                             | **Mathematical methods and formulas for pipeline design**                                                                        |
| **Subsea SURF Mechanical Design** | [docs/process/SURF_SUBSEA_EQUIPMENT.md#mechanical-design](process/SURF_SUBSEA_EQUIPMENT.md#mechanical-design)                                             | **Mechanical design for PLET, PLEM, trees, manifolds, jumpers, umbilicals, flexible pipes, boosters per DNV, API, ISO, NORSOK**  |
| **Well Mechanical Design**        | [docs/process/well_mechanical_design.md](process/well_mechanical_design.md)                                                                               | **Standards-based well design: barrier elements/envelopes per NORSOK D-010, MAASP per API RP 90, CSV-driven design factors, cost estimation**|
| **Equipment Datasheet Generator** | [docs/process/equipment_datasheets.md](process/equipment_datasheets.md)                                                                                   | **Structured JSON equipment datasheets from process simulation (separator, compressor, heater, valve)**                          |
| **Dual EoS Comparison**           | [docs/process/dual_eos_comparison.md](process/dual_eos_comparison.md)                                                                                     | **SRK vs PR78 cross-check per TR1244 for field development QA**                                                                  |
| TORG Integration                  | [docs/process/torg_integration.md](process/torg_integration.md)                                                                                           | TORG integration                                                                                                                 |
| Field Development                 | [docs/process/field_development_orchestration.md](process/field_development_orchestration.md)                                                             | Field development orchestration                                                                                                  |

### Chapter 24: Electrical Design

| Document                          | Path                                                                                                       | Description                                                                                                                      |
| --------------------------------- | ---------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| **Electrical Design Guide**       | [docs/process/electrical-design.md](process/electrical-design.md)                                             | **Comprehensive guide to electrical design: motor sizing (IEC 60034), VFD topology, cable sizing, transformer, switchgear, hazardous area, load list, equipment-specific designs (separator, heater/cooler, pipeline), plant-wide SystemElectricalDesign** |
| **Motor Mechanical Design**       | [docs/process/motor-mechanical-design.md](process/motor-mechanical-design.md)                                 | **Motor physical/mechanical design: foundation loads (IEEE 841), cooling (IEC 60034-6), bearings (ISO 281), vibration (ISO 10816-3), noise (IEC 60034-9, NORSOK S-002), enclosure (IEC 60034-5, IEC 60079), derating (IEC 60034-1)** |
| **Combined Equipment Design Report** | [docs/process/motor-mechanical-design.md#equipmentdesignreport](process/motor-mechanical-design.md#equipmentdesignreport) | **EquipmentDesignReport: combined mechanical + electrical + motor design report with feasibility verdict for any equipment** |
| **Compressor Electrical Design**  | [examples/notebooks/electrical/compressor_electrical_design.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/electrical/compressor_electrical_design.ipynb) | **Jupyter notebook: 2-stage compression electrical design with motor curves, power triangle, efficiency chain** |
| **Process Plant Load List**       | [examples/notebooks/electrical/process_plant_load_list.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/electrical/process_plant_load_list.ipynb) | **Jupyter notebook: plant-wide electrical load list, demand/diversity factors, transformer sizing** |
| **Motor & VFD Analysis**          | [examples/notebooks/electrical/motor_vfd_analysis.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/electrical/motor_vfd_analysis.ipynb) | **Jupyter notebook: motor efficiency classes IE1-IE4, VFD topology selection, harmonics, efficiency maps, cable sizing, hazardous area** |
| **Power-from-Shore Feasibility**  | [examples/notebooks/electrical/power_from_shore_feasibility.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/electrical/power_from_shore_feasibility.ipynb) | **Jupyter notebook: submarine cable sizing, HVAC/HVDC, cost estimation, CO₂ comparison, regional analysis (Norway, UK, Brazil, GoM)** |

### Chapter 25: Instrument Design

| Document                          | Path                                                                                                       | Description                                                                                                                      |
| --------------------------------- | ---------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| **Instrument Design Guide**       | [docs/process/instrument-design.md](process/instrument-design.md)                                             | **Comprehensive guide to instrument design: ISA-5.1 identification, SIL-rated safety instruments, I/O counting, DCS/SIS cabinet sizing, cost estimation, equipment-specific designs (separator, compressor, heat exchanger, pipeline, valve), plant-wide SystemInstrumentDesign** |

### Chapter 26: Dynamic Simulation

| Document                          | Path                                                                                                       | Description                                                                                                                      |
| --------------------------------- | ---------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| **Dynamic Simulation Guide**      | [docs/process/dynamic-simulation.md](process/dynamic-simulation.md)                                           | **DynamicProcessHelper utility — auto-instruments a sized steady-state process with transmitters and PID controllers for transient simulation, configurable PID tuning, flow and temperature control loops** |
| **Dynamic Simulation Enhancements** | [docs/process/dynamic-simulation-enhancements.md](process/dynamic-simulation-enhancements.md)               | **Advanced dynamic features: controller modes (AUTO/MANUAL/CASCADE), bumpless transfer, 2-DOF PID, SFC sequencing (IEC 61131-3), override/split-range control, sensor fault injection, transmitter filtering, alarm shelving, valve nonlinearities (deadband/stiction/hysteresis), separator internals (weir, mist eliminator), HX thermal ODE (wall + CSTR holdup), distillation MESH dynamics, adaptive time stepping, parallel transient, RK4 integration** |

### Chapter 23b: Cost Estimation

| Document                        | Path                                                                                                                                         | Description                                                                                                 |
| ------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| **Equipment List for Cost Estimation** | [docs/process/equipment_list_cost_estimation.md](process/equipment_list_cost_estimation.md) | **Professional equipment list (xlsx, HTML, CSV, JSON) from a ProcessSystem/ProcessModel: design data, sizes, weights, PEC and installed cost, holds** |
| **Early-Phase Process and Equipment Design** | [docs/process/early_phase_equipment_design.md](process/early_phase_equipment_design.md) | **Size equipment from a design-case H&MB without datasheets: SIZED equipment list, TR1965/NORSOK P-002 scrubber heights, separator liquid level, design flow factor, UniSim H&MB to NeqSim bridge, accuracy against built plants** |
| **Cost Estimation Framework**   | [docs/process/COST_ESTIMATION_FRAMEWORK.md](process/COST_ESTIMATION_FRAMEWORK.md)                                                               | **Comprehensive capital and operating cost estimation framework with scope-safe result reconciliation**      |
| **Cost Estimation API**         | [docs/process/COST_ESTIMATION_API_REFERENCE.md](process/COST_ESTIMATION_API_REFERENCE.md)                                                       | **Detailed API reference for all cost estimation classes and CostEstimateResult output maps**                |
| **Subsea SURF Cost Estimation** | [docs/process/SURF_SUBSEA_EQUIPMENT.md#cost-estimation](process/SURF_SUBSEA_EQUIPMENT.md#cost-estimation)                                       | **Cost estimation for all SURF equipment with regional factors, labor rates, vessel costs, BOM generation** |
| **Cost Result Schema**          | [docs/process/COST_ESTIMATION_FRAMEWORK.md#result-schema-and-reconciliation](process/COST_ESTIMATION_FRAMEWORK.md#result-schema-and-reconciliation) | **Additive cost, summary total, breakdown, quantity-basis, and located/base reconciliation rules**           |
| Equipment Costs                 | [docs/process/COST_ESTIMATION_FRAMEWORK.md#equipment-cost-estimation](process/COST_ESTIMATION_FRAMEWORK.md#equipment-cost-estimation)           | Equipment-specific cost correlations                                                                        |
| Tank Costs                      | [docs/process/COST_ESTIMATION_FRAMEWORK.md#tank-cost](process/COST_ESTIMATION_FRAMEWORK.md#tank-cost)                                           | Storage tank cost estimation (API 650/620)                                                                  |
| Expander Costs                  | [docs/process/COST_ESTIMATION_FRAMEWORK.md#expander-cost](process/COST_ESTIMATION_FRAMEWORK.md#expander-cost)                                   | Turboexpander cost estimation                                                                               |
| Ejector Costs                   | [docs/process/COST_ESTIMATION_FRAMEWORK.md#ejector-cost](process/COST_ESTIMATION_FRAMEWORK.md#ejector-cost)                                     | Ejector and vacuum system costs                                                                             |
| Absorber Costs                  | [docs/process/COST_ESTIMATION_FRAMEWORK.md#absorber-cost](process/COST_ESTIMATION_FRAMEWORK.md#absorber-cost)                                   | Absorption tower cost estimation                                                                            |
| Currency & Location             | [docs/process/COST_ESTIMATION_FRAMEWORK.md#currency-and-location-support](process/COST_ESTIMATION_FRAMEWORK.md#currency-and-location-support)   | Multi-currency and location factors                                                                         |
| OPEX Estimation                 | [docs/process/COST_ESTIMATION_FRAMEWORK.md#operating-cost-opex-estimation](process/COST_ESTIMATION_FRAMEWORK.md#operating-cost-opex-estimation) | Operating cost calculation                                                                                  |
| Financial Metrics               | [docs/process/COST_ESTIMATION_FRAMEWORK.md#financial-metrics](process/COST_ESTIMATION_FRAMEWORK.md#financial-metrics)                           | Payback, ROI, NPV calculations                                                                              |

### Chapter 23c: Corrosion Analysis

| Document                              | Path                                                                                                             | Description                                                                                                     |
| ------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| **Corrosion Module Overview**         | [docs/process/corrosion/index.md](process/corrosion/index.md)                                                           | **Package overview, quick start, standards coverage for NORSOK M-506 and M-001**                                 |
| **Process-Wide Materials Review**     | [docs/process/corrosion/materials_review.md](process/corrosion/materials_review.md)                                 | **STID-backed material selection, degradation, CUI, remaining-life, and MCP materials review workflow**           |
| **NORSOK M-506 Corrosion Rate**       | [docs/process/corrosion/norsok_m506_corrosion_rate.md](process/corrosion/norsok_m506_corrosion_rate.md)             | **CO2 corrosion rate prediction — fugacity, pH, correction factors, parameter sweeps, JSON reporting**           |
| **NORSOK M-001 Material Selection**   | [docs/process/corrosion/norsok_m001_material_selection.md](process/corrosion/norsok_m001_material_selection.md)     | **Material grade recommendation — sweet/sour classification, CRA selection, chloride SCC, corrosion allowance** |
| **Pipeline Corrosion Integration**    | [docs/process/corrosion/pipeline_corrosion_integration.md](process/corrosion/pipeline_corrosion_integration.md)     | **Automated corrosion analysis from process simulation — stream extraction, combined mechanical + corrosion**    |
| **Sour Service Assessment**           | [docs/process/corrosion/sour_service_assessment.md](process/corrosion/sour_service_assessment.md)                   | **ISO 15156 / NACE MR0175 sour region classification, SSC/HIC/SOHIC risk, material recommendations**           |
| **CO2 Corrosion Material Selection**  | [docs/process/corrosion/co2_corrosion_material_selection.md](process/corrosion/co2_corrosion_material_selection.md) | **CRA selection hierarchy — 13Cr/22Cr/25Cr/nickel alloy based on CO2 rate, H2S, chloride, temperature**        |
| **Chloride SCC Assessment**           | [docs/process/corrosion/chloride_scc_assessment.md](process/corrosion/chloride_scc_assessment.md)                   | **Chloride stress corrosion cracking risk for austenitic and duplex stainless steels per NORSOK M-001/MTI 15**  |
| **Oxygen Corrosion Assessment**       | [docs/process/corrosion/oxygen_corrosion_assessment.md](process/corrosion/oxygen_corrosion_assessment.md)           | **Dissolved O2 corrosion/pitting for injection water and utility systems per NORSOK M-001 / NACE SP0499**       |
| **Dense Phase CO2 Corrosion**         | [docs/process/corrosion/dense_phase_co2_corrosion.md](process/corrosion/dense_phase_co2_corrosion.md)               | **CCS pipeline corrosion — impurity specs, free water risk, water solubility per DNV-RP-J202 / ISO 27913**      |
| **Ammonia Compatibility**             | [docs/process/corrosion/ammonia_compatibility.md](process/corrosion/ammonia_compatibility.md)                       | **NH3 service material assessment — SCC, water and oxygen limits, copper restriction per CGA G-2.1 / ASME B31.3**         |

### Chapter 24: Serialization & Persistence

| Document                | Path                                                                                           | Description                                                          |
| ----------------------- | ---------------------------------------------------------------------------------------------- | -------------------------------------------------------------------- |
| Process Serialization   | [docs/simulation/process_serialization.md](simulation/process_serialization.md)                   | Save/load process models                                             |
| Process Model Lifecycle | [docs/process/lifecycle/process_model_lifecycle.md](process/lifecycle/process_model_lifecycle.md) | ProcessModelState, versioning, checkpointing, digital twin lifecycle |
| Process Automation API  | [docs/simulation/process_automation.md](simulation/process_automation.md)                         | String-addressable API for reading/writing simulation variables       |
| ProcessAutomation Foundations | [docs/simulation/automation/automation_foundations.md](simulation/automation/automation_foundations.md) | Address resolution, variable catalogs, unit handling, and safe-access schema |
| ProcessAutomation Integration Patterns | [docs/simulation/automation/automation_integrations.md](simulation/automation/automation_integrations.md) | Multi-area addressing plus optimizer/digital-twin integration workflows |
| ProcessAutomation Operations and Troubleshooting | [docs/simulation/automation/automation_operations.md](simulation/automation/automation_operations.md) | Diagnostics playbook, bounds validation, and troubleshooting checklist |

---

## Part IIIb: Engineering

### Engineering workflow and governance

| Document | Path | Description |
| --- | --- | --- |
| NeqSim Requests for Comments | [docs/rfcs/index.md](rfcs/index.md) | Architecture proposals, recorded decisions and qualification boundaries |
| NRC-2937: TP-flash state contracts | [docs/rfcs/2937-tpflash-state-contracts.md](rfcs/2937-tpflash-state-contracts.md) | Proposed shared fluid, hydrate and process-consumer contracts; not accepted |
| NRC-4707: Safety Shutdown acoustic inventory | [docs/rfcs/4707-conservative-acoustic-inventory.md](rfcs/4707-conservative-acoustic-inventory.md) | Accepted conservative characteristics and checkpoint migration |
| NRC-5372: Retire the legacy PropertyGenerator API | [docs/rfcs/5372-property-generator-removal.md](rfcs/5372-property-generator-removal.md) | Accepted 4.0 API removal, property mapping and migration gates |
| NRC-5953: NeqSim 4.0 Java 17 library and MCP distribution | [docs/rfcs/5953-java-17-core-and-mcp.md](rfcs/5953-java-17-core-and-mcp.md) | Proposed ownership, packaging and migration |
| NRC-6836: Retire the legacy TP-flash Newton solver | [docs/rfcs/6836-legacy-tpflash-removal.md](rfcs/6836-legacy-tpflash-removal.md) | Major-version API removal and migration |
| **Engineering Hub** | [docs/engineering/index.md](engineering/index.md) | **Dedicated entry point for design cases, closed-loop sizing, discipline verification, safety, handover, and lifecycle evidence** |
| **Engineering Guide** | [docs/engineering/guide.md](engineering/guide.md) | **Practical, gated workflow from a validated process model to review-ready deliverables** |
| **Current Engineering Capabilities** | [docs/engineering/current-capabilities.md](engineering/current-capabilities.md) | **Implemented entry points, discipline coverage, qualification layers, readiness levels, and accountable-review boundaries** |
| **Design Cases and Governing Envelopes** | [docs/engineering/design-cases-and-envelopes.md](engineering/design-cases-and-envelopes.md) | **Controlled cases, metric direction, acceptance limits, isolated execution, and governing-value selection** |
| **DEXPI Engineering Guide** | [docs/engineering/dexpi-guide.md](engineering/dexpi-guide.md) | **Choose, generate, validate, and qualify DEXPI Plant, Process, Proteus, and pyDEXPI exchanges, including SIS/HIPPS semantics** |
| **System Control Diagrams** | [docs/engineering/system-control-diagrams.md](engineering/system-control-diagrams.md) | **Revision-bound SCD function sheets with shared P&ID/DEXPI identities, explicit legacy standards basis and template/terminal inputs** |
| P&ID Quality and Standards Review | [docs/engineering/pid-quality-review.md](engineering/pid-quality-review.md) | Independent P&ID review with actual artifact hashes, native/drawing/register consistency and controlled standards evidence |
| **Engineering Deliverables and Handover** | [docs/engineering/deliverables-and-handover.md](engineering/deliverables-and-handover.md) | **Package layers, registers, DEXPI, CFIHOS, issue controls, approvals, and revisions** |
| Engineering Simulator Foundations | [docs/integration/engineering-simulator-foundations.md](integration/engineering-simulator-foundations.md) | Isolated case execution, provenance, readiness, uncertainty, and dynamic verification contracts |
| Process-to-Engineering Simulator | [docs/integration/process-to-engineering-simulator.md](integration/process-to-engineering-simulator.md) | Iterative process/design convergence and explicit discipline sizing modules |
| Process Model to Engineering Workflow | [docs/integration/process-to-engineering-workflow.md](integration/process-to-engineering-workflow.md) | Governed compilation, artifact contracts, approvals, and revision workflow |
| Numerical Health and Engineering Closure | [docs/integration/numerical-health-and-engineering-closure.md](integration/numerical-health-and-engineering-closure.md) | Convergence, closure, residual, and sensitivity evidence |

### Discipline engineering and deliverables

| Document | Path | Description |
| --- | --- | --- |
| Process Design Guide | [docs/process/process_design_guide.md](process/process_design_guide.md) | Process design, mechanical design, validation, and reporting |
| Mechanical Design | [docs/process/mechanical_design.md](process/mechanical_design.md) | Equipment sizing, ratings, standards, and design reports |
| Topside Piping Design | [docs/process/topside_piping_design.md](process/topside_piping_design.md) | Hydraulic, mechanical, vibration, and stress screening |
| **Pipe Stress Analysis (B31.3)** | [docs/process/mechanical_design/pipe_stress_model.md](process/mechanical_design/pipe_stress_model.md) | **PipeStressModel 3D beam FE: sustained, expansion, occasional and pressure checks, support lift-off and friction, bend SIFs, nozzle loads** |
| Instrument Design | [docs/process/instrument-design.md](process/instrument-design.md) | Instrument ranges, I/O, uncertainty, response, and SIS interfaces |
| Electrical Design | [docs/process/electrical-design.md](process/electrical-design.md) | Motors, VFDs, cables, transformers, switchgear, and load lists |
| DEXPI Engineering Generation | [docs/integration/dexpi-engineering-generation.md](integration/dexpi-engineering-generation.md) | Canonical graph, governed DEXPI, registers, datasheets, and calculation evidence |
| CFIHOS Engineering Handover | [docs/integration/cfihos-20-engineering-handover.md](integration/cfihos-20-engineering-handover.md) | Controlled engineering data handover and readiness assessment |

### Examples and lifecycle

| Document | Path | Description |
| --- | --- | --- |
| Complete Offshore Engineering Study | [docs/integration/complete-offshore-process-engineering-study.md](integration/complete-offshore-process-engineering-study.md) | Full-facility executed example from benchmark to review-governed package |
| Model Change Events | [docs/process/model-change-events.md](process/model-change-events.md) | Controlled model revisions and event identity |
| Model Impact Analysis | [docs/process/model-impact-analysis.md](process/model-impact-analysis.md) | Dependency-derived recalculation, revalidation, and reapproval scope |
| Operational Evidence Package | [docs/process/operational_evidence_package.md](process/operational_evidence_package.md) | Evidence linking simulation results, constraints, and review status |
| Industrial Method Qualification | [docs/integration/industrial-method-qualification.md](integration/industrial-method-qualification.md) | Method qualification boundaries and external evidence requirements |

---

## Part IV: Pipeline & Multiphase Flow

### Chapter 24: Pipeline Fundamentals

| Document                   | Path                                                                                   | Description                                                                                                     |
| -------------------------- | -------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| Fluid Mechanics Overview   | [docs/fluidmechanics/README.md](fluidmechanics/README.md)                                       | Fluid mechanics module                                                                                          |
| Pipeline Index             | [docs/wiki/pipeline_index.md](wiki/pipeline_index.md)                                     | Pipeline documentation index                                                                                    |
| **Pipeline Simulation**    | [docs/process/equipment/pipeline_simulation.md](process/equipment/pipeline_simulation.md) | **Comprehensive pipeline simulation guide with PipeLineInterface, all pipe types, flow regimes, heat transfer** |
| Flow Equations             | [docs/wiki/pipeline_flow_equations.md](wiki/pipeline_flow_equations.md)                   | Pipeline flow equations                                                                                         |
| Single Phase Flow          | [docs/fluidmechanics/single_phase_pipe_flow.md](fluidmechanics/single_phase_pipe_flow.md) | Single phase pipe flow                                                                                          |
| **Flow Pattern Detection** | [docs/fluidmechanics/flow_pattern_detection.md](fluidmechanics/flow_pattern_detection.md) | **Taitel-Dukler, Baker, Barnea models, FlowPatternDetector API**                                                |

### Chapter 25: Pressure Drop Calculations

| Document         | Path                                                                         | Description               |
| ---------------- | ---------------------------------------------------------------------------- | ------------------------- |
| Pressure Drop    | [docs/wiki/pipeline_pressure_drop.md](wiki/pipeline_pressure_drop.md)           | Pressure drop calculation |
| Beggs & Brill    | [docs/wiki/beggs_and_brill_correlation.md](wiki/beggs_and_brill_correlation.md) | Beggs & Brill correlation |
| Friction Factors | [docs/wiki/friction_factor_models.md](wiki/friction_factor_models.md)           | Friction factor models    |

### Chapter 26: Heat Transfer in Pipelines

| Document                               | Path                                                                                                       | Description                                                                             |
| -------------------------------------- | ---------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| Heat Transfer                          | [docs/wiki/pipeline_heat_transfer.md](wiki/pipeline_heat_transfer.md)                                         | Pipeline heat transfer                                                                  |
| Heat Transfer Module                   | [docs/fluidmechanics/heat_transfer.md](fluidmechanics/heat_transfer.md)                                       | Heat transfer module                                                                    |
| Pipe Wall                              | [docs/wiki/pipe_wall_heat_transfer.md](wiki/pipe_wall_heat_transfer.md)                                       | Pipe wall heat transfer                                                                 |
| Interphase                             | [docs/fluidmechanics/InterphaseHeatMassTransfer.md](fluidmechanics/InterphaseHeatMassTransfer.md)             | Interphase heat/mass transfer                                                           |
| **Droplet/Bubble Flow Correlations**   | [docs/fluidmechanics/droplet_flow_correlations.md](fluidmechanics/droplet_flow_correlations.md)               | **Ranz-Marshall, Kronig-Brink, Abramzon-Sirignano for dispersed flow**                 |
| Mass Transfer                          | [docs/fluidmechanics/mass_transfer.md](fluidmechanics/mass_transfer.md)                                       | Mass transfer models                                                                    |
| **Mass Transfer API**                  | [docs/fluidmechanics/MassTransferAPI.md](fluidmechanics/MassTransferAPI.md)                                   | **Complete API documentation for mass transfer with methods, parameters, and examples** |
| **Evaporation & Dissolution Tutorial** | [docs/fluidmechanics/EvaporationDissolutionTutorial.md](fluidmechanics/EvaporationDissolutionTutorial.md)     | **Practical tutorial for liquid evaporation and gas dissolution with worked examples**  |
| **Model Improvements**                 | [docs/fluidmechanics/MASS_TRANSFER_MODEL_IMPROVEMENTS.md](fluidmechanics/MASS_TRANSFER_MODEL_IMPROVEMENTS.md) | **Technical review of mass transfer model with improvement recommendations**            |

### Chapter 27: Two-Phase & Multiphase Flow

| Document             | Path                                                                                                                     | Description               |
| -------------------- | ------------------------------------------------------------------------------------------------------------------------ | ------------------------- |
| Two-Phase Model      | [docs/fluidmechanics/TwoPhasePipeFlowModel.md](fluidmechanics/TwoPhasePipeFlowModel.md)                                     | Two-phase pipe flow       |
| Two-Fluid Model      | [docs/wiki/two_fluid_model.md](wiki/two_fluid_model.md)                                                                     | Two-fluid model           |
| Multiphase Transient | [docs/wiki/multiphase_transient_model.md](wiki/multiphase_transient_model.md)                                               | Multiphase transient      |
| Transient Pipe Wiki  | [docs/wiki/transient_multiphase_pipe.md](wiki/transient_multiphase_pipe.md)                                                 | Transient multiphase pipe |
| Development Plan     | [docs/fluidmechanics/TwoPhasePipeFlowSystem_Development_Plan.md](fluidmechanics/TwoPhasePipeFlowSystem_Development_Plan.md) | Development plan          |

### Chapter 28: Transient Pipeline Simulation

| Document              | Path                                                                               | Description           |
| --------------------- | ---------------------------------------------------------------------------------- | --------------------- |
| Transient Simulation  | [docs/wiki/pipeline_transient_simulation.md](wiki/pipeline_transient_simulation.md)   | Transient pipeline    |
| Model Recommendations | [docs/wiki/pipeline_model_recommendations.md](wiki/pipeline_model_recommendations.md) | Model recommendations |
| Safety Shutdown water hammer | [docs/wiki/water_hammer_implementation.md](wiki/water_hammer_implementation.md) | Conservative acoustics, prescribed valve travel, forward pumps, experimental ideal lift/contact and qualification limits |

---

## Part V: Safety & Reliability

### Chapter 29: Safety Overview

| Document             | Path                                                                             | Description                 |
| -------------------- | -------------------------------------------------------------------------------- | --------------------------- |
| Safety Overview      | [docs/safety/README.md](safety/README.md)                                                 | Safety systems module       |
| Safety Roadmap       | [docs/safety/SAFETY_SIMULATION_ROADMAP.md](safety/SAFETY_SIMULATION_ROADMAP.md)     | Safety simulation roadmap   |
| Layered Architecture | [docs/safety/layered_safety_architecture.md](safety/layered_safety_architecture.md) | Layered safety architecture |
| Process Safety       | [docs/process/safety/README.md](process/safety/README.md)                                 | Process safety module       |
| Closed-loop SIF verification | [docs/process/safety/closed-loop-sif-verification.md](process/safety/closed-loop-sif-verification.md) | Executed detection, voting, logic delay, and final-element response |
| P&ID safety studies | [docs/process/safety/pid-safety-studies.md](process/safety/pid-safety-studies.md) | Relief, blowdown, flare load, trip set points, SIL screening and HAZOP evidence from the simulation |
| HAZOP/LOPA to SRS handoff | [docs/process/safety/hazop-lopa-srs-handoff.md](process/safety/hazop-lopa-srs-handoff.md) | IPL eligibility, LOPA arithmetic, and unapproved draft SRS traceability |
| Integrated facility response | [docs/process/safety/integrated-facility-safety-response.md](process/safety/integrated-facility-safety-response.md) | Joined ESD, trip, relief, blowdown, flare, and process-limit evidence |
| Live source-term sessions | [docs/process/safety/live-source-term-sessions.md](process/safety/live-source-term-sessions.md) | Versioned source frames from steady and transient process models |
| Model-explicit release flow | [docs/process/safety/release-flow-models.md](process/safety/release-flow-models.md) | Equilibrium, finite-rate, drift-flux, and ideal/real-gas release models |
| Safety change revalidation | [docs/process/safety/safety-change-revalidation-and-benchmarks.md](process/safety/safety-change-revalidation-and-benchmarks.md) | Lifecycle revalidation and controlled independent benchmarks |
| SIF reliability and degraded modes | [docs/process/safety/sif-reliability-and-degraded-modes.md](process/safety/sif-reliability-and-degraded-modes.md) | PFD/PFH uncertainty, bypass, maintenance, failure, and proof-test states |
| Source-term exchange contract | [docs/process/safety/source-term-contract.md](process/safety/source-term-contract.md) | Neutral JSON/NDJSON contract, SI quantities, diagnostics, and provenance |
| Source-term platform status | [docs/process/safety/source-term-platform-status.md](process/safety/source-term-platform-status.md) | Delivered capabilities, evidence boundaries, and remaining acceptance criteria |
| Source-term uncertainty | [docs/process/safety/source-term-uncertainty.md](process/safety/source-term-uncertainty.md) | Weighted joint scenarios, reproducible frames, quantiles, and validation |

### Chapter 30: Alarm Systems

| Document            | Path                                                                                 | Description                |
| ------------------- | ------------------------------------------------------------------------------------ | -------------------------- |
| Alarm System Guide  | [docs/safety/alarm_system_guide.md](safety/alarm_system_guide.md)                       | Alarm system configuration |
| Alarm Logic Example | [docs/safety/alarm_triggered_logic_example.md](safety/alarm_triggered_logic_example.md) | Alarm-triggered logic      |
| ESD Fire Alarm      | [docs/wiki/esd_fire_alarm_system.md](wiki/esd_fire_alarm_system.md)                     | ESD/Fire alarm systems     |

### Chapter 31: Pressure Relief Systems

| Document                    | Path                                                                                 | Description                                                                           |
| --------------------------- | ------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------- |
| Compressor Controls, Shutdown and P&ID | [docs/process/safety/compressor-automation-workflow.md](process/safety/compressor-automation-workflow.md) | Public native compressor workflow, configured-copy fault tests and DEXPI 2.0.1 feedback |
| Passive PSV Response and P&ID | [docs/process/safety/psv-pid-verification.md](process/safety/psv-pid-verification.md) | Native opening/reseat/flow tests, canonical configuration readback and DEXPI pressure basis |
| PSV Dynamic Sizing Wiki     | [docs/wiki/psv_dynamic_sizing_example.md](wiki/psv_dynamic_sizing_example.md)           | PSV dynamic sizing                                                                    |
| PSV Dynamic Sizing          | [docs/safety/psv_dynamic_sizing_example.md](safety/psv_dynamic_sizing_example.md)       | PSV sizing example                                                                    |
| Trapped Inventory Calculator | [docs/safety/trapped_inventory_calculator.md](safety/trapped_inventory_calculator.md) | Evidence-linked trapped inventory for isolation, blowdown, flare-load, and MDMT screening |
| Trapped Liquid Fire Rupture | [docs/safety/trapped_liquid_fire_rupture.md](safety/trapped_liquid_fire_rupture.md) | Blocked-in liquid segment fire rupture screening with material, flange, PFP, and source-term handoff |
| **Blocked-In Liquid Thermal Expansion** | [docs/safety/blocked_in_liquid_thermal_expansion.md](safety/blocked_in_liquid_thermal_expansion.md) | **Rigorous isochoric pressure-rise screening (API 521 §4.4.12) plus simplified beta/kappa relation for blocked-in liquid segments** |
| Vessel Thermomechanical Safety | [docs/safety/vessel_thermomechanical_safety.md](safety/vessel_thermomechanical_safety.md) | Transient non-equilibrium blowdown, dynamic PSV sizing, fast filling, cryogenic boil-off, composite-wall conduction, and fire/blowdown wall rupture |
| **Relief Valve Sizing API** | [docs/safety/relief_valve_sizing_api.md](safety/relief_valve_sizing_api.md)             | **API 520/521 PSV sizing for gas, liquid, and two-phase relief with fire heat input** |
| PSV Flare Rate Limit | [docs/safety/psv_flare_rate_limit.md](safety/psv_flare_rate_limit.md) | Maximum PSV rate into a flare network from TR1951 AIV per route, Mach and back pressure; PSV inlet pressure; vendor Cg = Cv x C1 |
| PSD Valve Trip              | [docs/wiki/psd_valve_hihi_trip.md](wiki/psd_valve_hihi_trip.md)                         | PSD valve HIHI trip                                                                   |
| Rupture Disks               | [docs/safety/rupture_disk_dynamic_behavior.md](safety/rupture_disk_dynamic_behavior.md) | Rupture disk behavior                                                                 |

### Chapter 32: HIPPS Systems

| Document             | Path                                                               | Description          |
| -------------------- | ------------------------------------------------------------------ | -------------------- |
| HIPPS Summary        | [docs/safety/HIPPS_SUMMARY.md](safety/HIPPS_SUMMARY.md)               | HIPPS summary        |
| HIPPS Implementation | [docs/safety/hipps_implementation.md](safety/hipps_implementation.md) | HIPPS implementation |
| HIPPS Safety Logic   | [docs/safety/hipps_safety_logic.md](safety/hipps_safety_logic.md)     | HIPPS safety logic   |

### Chapter 33: ESD & Fire Systems

| Document            | Path                                                                                     | Description                |
| ------------------- | ---------------------------------------------------------------------------------------- | -------------------------- |
| ESD Dynamic Testing | [docs/safety/esd_testing_workflow.md](safety/esd_testing_workflow.md)                       | ESD dynamic testing with process logic, tagreader evidence, and criteria reports |
| Executable Procedures | [docs/simulation/operating_procedure_execution.md](simulation/operating_procedure_execution.md) | Revisioned operator/automatic steps, physical feedback, timeout, recovery and deterministic evidence |
| ESD Blowdown        | [docs/safety/ESD_BLOWDOWN_SYSTEM.md](safety/ESD_BLOWDOWN_SYSTEM.md)                         | ESD blowdown system        |
| Pressure Monitoring | [docs/safety/PRESSURE_MONITORING_ESD.md](safety/PRESSURE_MONITORING_ESD.md)                 | Pressure monitoring ESD    |
| Fire Heat Transfer  | [docs/safety/fire_heat_transfer_enhancements.md](safety/fire_heat_transfer_enhancements.md) | Fire heat transfer         |
| Fire Blowdown       | [docs/safety/fire_blowdown_capabilities.md](safety/fire_blowdown_capabilities.md)           | Fire blowdown capabilities |

### Chapter 34: Integrated Safety Systems

| Document            | Path                                                                                   | Description                   |
| ------------------- | -------------------------------------------------------------------------------------- | ----------------------------- |
| Integrated Safety   | [docs/safety/INTEGRATED_SAFETY_SYSTEMS.md](safety/INTEGRATED_SAFETY_SYSTEMS.md)           | Integrated safety systems     |
| SIS Logic           | [docs/safety/sis_logic_implementation.md](safety/sis_logic_implementation.md)             | SIS logic implementation      |
| Choke Protection    | [docs/wiki/choke_collapse_psd_protection.md](wiki/choke_collapse_psd_protection.md)       | Choke collapse protection     |
| Safety Chain Tests  | [docs/safety/integration_safety_chain_tests.md](safety/integration_safety_chain_tests.md) | Safety chain tests            |
| Scenario Generation | [docs/process/safety/scenario-generation.md](process/safety/scenario-generation.md)       | Automatic scenario generation |
| Release Dispersion Scenarios | [docs/process/safety/release-dispersion-scenarios.md](process/safety/release-dispersion-scenarios.md) | Automatic leak source terms, gas dispersion screening, scenario taxonomy, trapped inventory, CFD source-term handoff cases, and industrial-readiness guidance from ProcessSystem streams |
| Coupled Release Inventory | [docs/process/safety/coupled-release-inventory.md](process/safety/coupled-release-inventory.md) | Rigid equilibrium and retained-phase depletion, opt-in separate phase energies, conservation, timestep convergence and live source frames from both process containers |
| Barrier Management  | [docs/safety/barrier_management.md](safety/barrier_management.md)                         | Evidence-linked PSF/SCE barrier register and safety-analysis handoffs |
| Automated HAZOP     | [docs/safety/automated_hazop_from_stid.md](safety/automated_hazop_from_stid.md)           | STID/P&ID, plant data, NeqSim process simulation, HAZOP worksheet, barrier handoff, and report workflow |
| Open Drain Review   | [docs/safety/open_drain_review.md](safety/open_drain_review.md)                           | NORSOK S-001 Clause 9 open-drain review using NeqSim-calculated liquid leak rate, firewater load, liquid density, pressure, and drain hydraulic capacity plus STID/tagreader evidence |

### Chapter 34b: Consequence Analysis & QRA

| Document                   | Path                                                                                | Description                                                                       |
| -------------------------- | ----------------------------------------------------------------------------------- | --------------------------------------------------------------------------------- |
| Depressurization (API 521) | [docs/safety/depressurization_per_API_521.md](safety/depressurization_per_API_521.md) | Transient blowdown via VU-flash, BDV sizing, fire heat input                      |
| MDMT Assessment            | [docs/safety/mdmt_assessment.md](safety/mdmt_assessment.md)                           | UCS-66 minimum design metal temperature screening and blowdown check              |
| Compressor settle-out      | [docs/safety/settle_out_pressure.md](safety/settle_out_pressure.md)                   | Pressure and temperature after a compressor trip, from an energy balance          |
| Dispersion & Consequence   | [docs/safety/dispersion_and_consequence.md](safety/dispersion_and_consequence.md)     | Gaussian/heavy-gas dispersion, jet/pool/VCE/BLEVE, probit, IRPA roll-up           |
| HAZOP Worksheet            | [docs/safety/HAZOP.md](safety/HAZOP.md)                                               | IEC 61882 guidewords, process parameters, deviation rows, and text reports        |
| FMEA / FMECA               | [docs/safety/FMEA.md](safety/FMEA.md)                                                 | IEC 60812 RPN = S·O·D, criticality threshold filtering                            |
| Event & Fault Trees        | [docs/safety/event_fault_trees.md](safety/event_fault_trees.md)                       | IEC 61025 / 62502 ETA + FTA with β-factor common-cause and k-of-N voting gates    |
| NOG 070 SIL / STS-0131 / ESD | [docs/safety/nog070_sil_sts0131_esd.md](safety/nog070_sil_sts0131_esd.md)           | Pre-determined SIL (NOG 070), STS-0131 acceptance gate, IEC 61511 ESD response time |
| API 14C SAFE / NORSOK P-002 | [docs/safety/api14c_norsok_p002.md](safety/api14c_norsok_p002.md)                    | API RP 14C SAFE chart, NORSOK P-002 flare/blowdown/vent screening, coupled blowdown |
| MAH Bow-Tie / EI AVIFF FIV | [docs/safety/mah_bowtie_fiv_screening.md](safety/mah_bowtie_fiv_screening.md)         | ISO 17776 major-accident-hazard bow-tie and EI AVIFF flow-induced-vibration screening |
| Flare Flame / Hazardous Area / PFP | [docs/safety/flare_flame_hazardous_area_pfp.md](safety/flare_flame_hazardous_area_pfp.md) | API 537 flare flame/radiation/noise, IEC 60079-10-1 zoning, API 521 PFP demand |
| Firewater supply assessment | [docs/safety/README.md#firewater-supply-assessment](safety/README.md#firewater-supply-assessment) | Coverage, spare flow, pressure margin, and missing-data verdicts |

### Chapter 35: Risk Simulation Framework

Comprehensive operational risk simulation framework for equipment failure analysis, production impact assessment, and degraded operation optimization. Includes Monte Carlo simulation, 5×5 risk matrix, process topology analysis, STID tagging per ISO 14224/NORSOK, and dependency analysis with cross-installation support.

| Document                       | Path                                                                               | Description                                                                               |
| ------------------------------ | ---------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| **Risk Framework Index**       | [docs/risk/index.md](risk/index.md)                                                   | **START HERE**: Quick start guide, architecture overview, package structure               |
| **Framework Overview**         | [docs/risk/overview.md](risk/overview.md)                                             | Core concepts, capabilities, industry standards compliance (ISO 14224, OREDA, NORSOK)     |
| **Equipment Failure Modeling** | [docs/risk/equipment-failure.md](risk/equipment-failure.md)                           | FailureType enum, capacity factors, OREDA reliability data, λ/R(t)/MTTF formulas          |
| **Risk Matrix**                | [docs/risk/risk-matrix.md](risk/risk-matrix.md)                                       | 5×5 probability/consequence matrix, risk scoring, cost calculations                       |
| **Monte Carlo Simulation**     | [docs/risk/monte-carlo.md](risk/monte-carlo.md)                                       | OperationalRiskSimulator, exponential sampling, P10/P50/P90 statistics, convergence       |
| **Production Impact Analysis** | [docs/risk/production-impact.md](risk/production-impact.md)                           | Loss calculations, criticality index, cascade analysis, economic impact                   |
| **Degraded Operation**         | [docs/risk/degraded-operation.md](risk/degraded-operation.md)                         | DegradedOperationOptimizer, recovery planning, operating modes                            |
| **Process Topology**           | [docs/risk/topology.md](risk/topology.md)                                             | ProcessTopologyAnalyzer, graph extraction, topological ordering, DOT/JSON export          |
| **STID Tagging**               | [docs/risk/stid-tagging.md](risk/stid-tagging.md)                                     | FunctionalLocation class, PPPP-TT-NNNNN[S] format, installation/equipment codes           |
| **Dependency Analysis**        | [docs/risk/dependency-analysis.md](risk/dependency-analysis.md)                       | DependencyAnalyzer, cascade failure trees, cross-installation effects                     |
| **Mathematical Reference**     | [docs/risk/mathematical-reference.md](risk/mathematical-reference.md)                 | Complete formulas: reliability, system availability, Monte Carlo, risk calculations       |
| **API Reference**              | [docs/risk/api-reference.md](risk/api-reference.md)                                   | Full API documentation for all risk simulation classes                                    |
| **Reliability Data Guide**     | [docs/risk/RELIABILITY_DATA_GUIDE.md](risk/RELIABILITY_DATA_GUIDE.md)                 | Multi-source reliability data (IOGP/SINTEF, CCPS, IEEE 493, Lees, OREDA), CSV format  |
| **Physics-Based Integration**  | [docs/risk/PHYSICS_BASED_RISK_INTEGRATION.md](risk/PHYSICS_BASED_RISK_INTEGRATION.md) | **Integration of physics-based models with risk simulation for dynamic failure analysis** |

### Chapter 35a: Advanced Risk Framework

Extended risk analysis capabilities implementing P1-P7 priority improvements for oil & gas industry applications.

| Document                            | Path                                                                                                | Description                                                   |
| ----------------------------------- | --------------------------------------------------------------------------------------------------- | ------------------------------------------------------------- |
| **Advanced Framework Overview**     | [docs/risk/README.md](risk/README.md)                                                                        | **START HERE**: Overview of all 7 priority packages           |
| **P1: Dynamic Simulation**          | [docs/risk/dynamic-simulation.md](risk/dynamic-simulation.md)                                          | Monte Carlo with transient effects, shutdown/startup modeling |
| **P2: SIS/SIF Integration**         | [docs/risk/sis-integration.md](risk/sis-integration.md)                                                | PFD and LOPA screening; independent assessment required              |
| **P4: Bow-Tie Analysis**            | [docs/risk/bowtie-analysis.md](risk/bowtie-analysis.md)                                                | Barrier analysis, threat/consequence visualization            |
| **P6: Condition-Based Reliability** | [docs/risk/condition-based.md](risk/condition-based.md)                                                | Health monitoring, RUL estimation, predictive maintenance     |
| **Tutorial Notebook**               | [docs/examples/AdvancedRiskFramework_Tutorial.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/AdvancedRiskFramework_Tutorial.ipynb) | Comprehensive Jupyter tutorial                                |

#### Advanced Risk Framework Packages

| Package                         | Purpose                  | Key Classes                                                            |
| ------------------------------- | ------------------------ | ---------------------------------------------------------------------- |
| `process.safety.risk.dynamic`   | P1: Transient simulation | `DynamicRiskSimulator`, `ProductionProfile`, `TransientLossStatistics` |
| `process.safety.risk.sis`       | P2: Safety systems       | `SafetyInstrumentedFunction`, `SISIntegratedRiskModel`, `LOPAResult`   |
| `process.safety.risk.realtime`  | P3: Digital twin         | `RealTimeRiskMonitor`, `RealTimeRiskAssessment`                        |
| `process.safety.risk.bowtie`    | P4: Barrier analysis     | `BowTieAnalyzer`, `BowTieModel`                                        |
| `process.safety.risk.portfolio` | P5: Portfolio risk       | `PortfolioRiskAnalyzer`, `PortfolioRiskResult`                         |
| `process.safety.risk.condition` | P6: CBR                  | `ConditionBasedReliability`                                            |
| `process.safety.risk.ml`        | P7: ML integration       | `RiskMLInterface`, `MLPrediction`                                      |
| `process.safety.risk.examples`  | Quick-start examples     | `RiskFrameworkQuickStart`                                              |

#### Key Classes in Risk Framework

| Class                        | Package                     | Purpose                                  |
| ---------------------------- | --------------------------- | ---------------------------------------- |
| `EquipmentFailureMode`       | `process.equipment.failure` | Failure mode definitions with reliability data |
| `ReliabilityDataSource`      | `process.equipment.failure` | Multi-source reliability data (IOGP/SINTEF, CCPS, IEEE 493, Lees, OREDA) |
| `ProductionImpactAnalyzer`   | `process.safety.risk`       | Production loss analysis                 |
| `DegradedOperationOptimizer` | `process.safety.risk`       | Degraded mode optimization               |
| `OperationalRiskSimulator`   | `process.safety.risk`       | Monte Carlo simulation engine            |
| `RiskMatrix`                 | `process.safety.risk`       | 5×5 risk assessment matrix               |
| `ProcessTopologyAnalyzer`    | `process.util.topology`     | Process graph extraction                 |
| `FunctionalLocation`         | `process.util.topology`     | STID tag parsing (ISO 14224)             |
| `DependencyAnalyzer`         | `process.util.topology`     | Equipment dependency analysis            |
| `RootCauseAnalyzer`          | `process.diagnostics`       | Bayesian-inspired equipment RCA          |
| `HypothesisGenerator`        | `process.diagnostics`       | Equipment-specific hypothesis libraries  |
| `EvidenceCollector`          | `process.diagnostics`       | Time-series evidence scoring             |
| `SimulationVerifier`         | `process.diagnostics`       | Clone-perturb-compare verification       |
| `RootCauseReport`            | `process.diagnostics`       | Ranked diagnosis with JSON/text output   |

### Chapter 35b: Equipment Diagnostics

Root cause analysis framework for equipment operational anomalies using Bayesian-inspired
hypothesis scoring with OREDA, historian, STID, and NeqSim simulation verification.

| Document                   | Path                                                                               | Description                                                               |
| -------------------------- | ---------------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| **Root Cause Analysis**    | [docs/diagnostics/root_cause_analysis.md](diagnostics/root_cause_analysis.md)         | Equipment RCA, inventory balances, flowmeter bias and fault isolation            |

#### Key Classes in Diagnostics Framework

| Class                  | Package                   | Purpose                                              |
| ---------------------- | ------------------------- | ---------------------------------------------------- |
| `Symptom`              | `process.diagnostics`     | 12 observable symptoms (TRIP, HIGH_VIBRATION, etc.)  |
| `Hypothesis`           | `process.diagnostics`     | Ranked failure hypothesis with evidence and actions  |
| `HypothesisGenerator`  | `process.diagnostics`     | Registry-based hypothesis generation with OREDA      |
| `EvidenceCollector`    | `process.diagnostics`     | Time-series trend, threshold, and correlation analysis |
| `SimulationVerifier`   | `process.diagnostics`     | Process model perturbation and verification scoring  |
| `RootCauseReport`      | `process.diagnostics`     | Ranked report with JSON, text, and map output        |
| `RootCauseAnalyzer`    | `process.diagnostics`     | Main orchestrator integrating all components         |

---

## Part VI: PVT & Flow Assurance

### Chapter 35: PVT Simulation

[Pedersen-method qualification matrix](pvtsimulation/pedersen_method_qualification.md):
capability routes, numerical evidence, measured-data gaps and gas-injection limitations.

| Document                                | Path                                                                                                       | Description                                                                                                      |
| --------------------------------------- | ---------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| **Phase Envelope Guide**                | [docs/pvtsimulation/phase_envelope_guide.md](pvtsimulation/phase_envelope_guide.md)                           | **Cricondenbar, cricondentherm, HCDP, bubble/dew points**                                                        |
| **PVT Lab Tests**                       | [docs/pvtsimulation/pvt_lab_tests.md](pvtsimulation/pvt_lab_tests.md)                                         | **CCE, CVD, DL, separator test, swelling test simulations**                                                      |
| PVT Overview                            | [docs/pvtsimulation/README.md](pvtsimulation/README.md)                                                             | PVT simulation module                                                                                            |
| PVT Workflows                           | [docs/wiki/pvt_simulation_workflows.md](wiki/pvt_simulation_workflows.md)                                     | PVT simulation workflows                                                                                         |
| **PVT Fluid-Study Report**              | [docs/pvtsimulation/pvt_fluid_study_report.md](pvtsimulation/pvt_fluid_study_report.md)                           | **Sample/analysis QC through characterization, experiments, calibration/hold-out evidence, complete parameters and fresh-process E300 replay with professional reporting** |
| **Laboratory DLE Audit** | [Differential liberation mass audit](pvtsimulation/dle_mass_audit.md) | Adjacent-stage oil and gas mass consistency, residual-oil provenance and standard-gas evidence |
| **Laboratory Separator Audit** | [Separator-train mass audit](pvtsimulation/separator_mass_audit.md) | Stage and whole-train balances, stock-tank basis and measurement provenance |
| PVT Forward-Proxy Surface Process       | [docs/pvtsimulation/pvt_forward_proxy.md](pvtsimulation/pvt_forward_proxy.md)                                     | One common forward separator/scrubber P/T set reproducing a detailed (recycle) NeqSim process over a fluid ensemble, for PVT-table generation (E300, PVTsim, FluidMagic, OLGA) |
| PVT Workflow Module                     | [docs/pvtsimulation/pvt_workflow.md](pvtsimulation/pvt_workflow.md)                                           | PVT workflow module                                                                                              |
| Property Flash                          | [docs/wiki/property_flash_workflows.md](wiki/property_flash_workflows.md)                                     | Property flash workflows                                                                                         |
| **Relative Permeability**               | [docs/pvtsimulation/relative_permeability.md](pvtsimulation/relative_permeability.md)                         | **Corey and LET relative permeability models, Eclipse table export (SWOF/SGOF/SOF3)**                            |
| **Reservoir Material Balance & Decline** | [docs/pvtsimulation/reservoir_material_balance.md](pvtsimulation/reservoir_material_balance.md)              | **Gas/oil and generalized Rs/Rv material balance, immutable original/tuned PVT and held-out laboratory residuals, measured/tank history, frozen-EOS compositional replay and bounded pore-volume fitting, OGIP/OOIP and drive indices, aquifer influx, decline history matching** |
| **Reservoir History Source Intake** | [Reservoir history source intake](pvtsimulation/reservoir_history_intake.md) | Check cumulative increments, calendar boundaries and field-average pressure provenance before tank replay. |
| Finite-Aquifer History and Uncertainty | [Finite-aquifer replay and discrete Bayesian uncertainty](pvtsimulation/reservoir_aquifer_uncertainty.md) | Physical reservoir-volume support, joint prior hypotheses and pressure posterior diagnostics |
| Phase-selective Reservoir Production | [Equilibrium withdrawal and separator outputs](pvtsimulation/reservoir_phase_production.md) | Predicted component withdrawals, refinement and explicit product-volume basis |
| Laboratory CVD Accounting | [Source-identified CVD component balance](pvtsimulation/laboratory_cvd_material_balance.md) | Saturated-cell basis, explicit phase limits and published NS-1 arithmetic with retained experimental discrepancy |
| Laboratory Gas-density Consistency | [Source-identified interval gate](pvtsimulation/laboratory_gas_density_consistency.md) | Independent p/T/Z/molar-mass/density checks and opt-in checkpoint provenance |
| Laboratory PVT Handoff | [Native CCE/CVD/DLE and bounded PVT generation](pvtsimulation/depletion_pvt_generation.md) | Closed-mass absolute CCE, native phase handoff, explicit-cell dry oil appearance/disappearance, fixed separator basis, separate Bw and bounded conversion closure |
| **Gas Pseudopressure & Pseudocritical** | [docs/pvtsimulation/gas_pseudopressure_pseudocritical.md](pvtsimulation/gas_pseudopressure_pseudocritical.md) | **Real gas pseudopressure integral, Standing/Sutton/Piper pseudocritical correlations, Wichert-Aziz correction** |
| Whitson Reader                          | [docs/pvtsimulation/whitson_pvt_reader.md](pvtsimulation/whitson_pvt_reader.md)                               | Whitson PVT reader                                                                                               |
| **Eclipse E300 Fluid Import**           | [docs/pvtsimulation/eclipse_e300_fluid_import.md](pvtsimulation/eclipse_e300_fluid_import.md)                 | **E300 file format reference, reading/writing Eclipse fluids, PVTsim integration, reservoir coupling workflows** |
| **JSON Fluid Format**                   | [docs/pvtsimulation/json_fluid_format.md](pvtsimulation/json_fluid_format.md)                                 | **JSON fluid file format reference, reading/writing/converting fluids, E300 interconversion, API integration**   |
| Solution Gas-Water Ratio                | [docs/pvtsimulation/SolutionGasWaterRatio.md](pvtsimulation/SolutionGasWaterRatio.md)                         | Rsw calculation methods (McCain, Søreide-Whitson, Electrolyte CPA)                                               |

### Chapter 36: Black Oil Models

| Document           | Path                                                                           | Description                                                                                    |
| ------------------ | ------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------- |
| Black Oil Overview | [docs/blackoil/README.md](blackoil/README.md)                                           | Black oil module                                                                               |
| Flash Playbook     | [docs/wiki/black_oil_flash_playbook.md](wiki/black_oil_flash_playbook.md)         | Black oil flash playbook                                                                       |
| Black Oil Export   | [docs/pvtsimulation/blackoil_pvt_export.md](pvtsimulation/blackoil_pvt_export.md) | Black oil PVT export, E300 compositional export, and E300 import with automatic water addition |

### Chapter 37: Flow Assurance

| Document                           | Path                                                                                                                             | Description                                                                                        |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| Flow Assurance                     | [docs/pvtsimulation/flowassurance/README.md](pvtsimulation/flowassurance/README.md)                                                       | Flow assurance module                                                                              |
| Asphaltene Modeling                | [docs/pvtsimulation/flowassurance/asphaltene_modeling.md](pvtsimulation/flowassurance/asphaltene_modeling.md)                       | Asphaltene modeling                                                                                |
| PC-SAFT Asphaltenes, Additives and Polymers | [docs/pvtsimulation/flowassurance/pcsaft_complex_molecules.md](pvtsimulation/flowassurance/pcsaft_complex_molecules.md) | PC-SAFT pseudo-components, titration onset, additive effect |
| Naphthenate Precipitation | [docs/pvtsimulation/flowassurance/naphthenate_precipitation.md](pvtsimulation/flowassurance/naphthenate_precipitation.md) | Calcium naphthenate (ARN) and carboxylate soap equilibrium, CO2-controlled pH, parameter regression |
| Asphaltene CPA                     | [docs/pvtsimulation/flowassurance/asphaltene_cpa_calculations.md](pvtsimulation/flowassurance/asphaltene_cpa_calculations.md)       | CPA calculations                                                                                   |
| De Boer Screening                  | [docs/pvtsimulation/flowassurance/asphaltene_deboer_screening.md](pvtsimulation/flowassurance/asphaltene_deboer_screening.md)       | De Boer screening                                                                                  |
| Method Comparison                  | [docs/pvtsimulation/flowassurance/asphaltene_method_comparison.md](pvtsimulation/flowassurance/asphaltene_method_comparison.md)     | Method comparison                                                                                  |
| Parameter Fitting                  | [docs/pvtsimulation/flowassurance/asphaltene_parameter_fitting.md](pvtsimulation/flowassurance/asphaltene_parameter_fitting.md)     | Parameter fitting                                                                                  |
| Validation                         | [docs/pvtsimulation/flowassurance/asphaltene_validation.md](pvtsimulation/flowassurance/asphaltene_validation.md)                   | Validation                                                                                         |
| **Asphaltene Stability Notebook**  | [examples/notebooks/AsphalteneStabilityAnalysis.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/AsphalteneStabilityAnalysis.ipynb)                  | **Jupyter notebook: 6-method asphaltene prediction (De Boer, FH, CPA, Pedersen, RI, benchmark), literature validation (7 cases), parity plot** |
| **Flow Assurance Screening Tools** | [docs/pvtsimulation/flowassurance/flow_assurance_screening_tools.md](pvtsimulation/flowassurance/flow_assurance_screening_tools.md) | **Pipeline cooldown, CO2 corrosion (de Waard-Milliams), scale prediction, wax curve monotonicity** |
| **Erosion Prediction**             | [docs/pvtsimulation/flowassurance/erosion_prediction.md](pvtsimulation/flowassurance/erosion_prediction.md)                         | **API RP 14E erosional velocity, DNV RP O501 sand erosion, sand load defaults by completion type, corrosion-limited velocity, risk assessment** |
| **Emulsion Viscosity**             | [docs/pvtsimulation/flowassurance/emulsion_viscosity_calculator.md](pvtsimulation/flowassurance/emulsion_viscosity_calculator.md)   | **Einstein, Taylor, Brinkman, Pal-Rhodes, Woelflin, Richardson models, phase inversion**           |


### Chapter 38: Gas Quality

| Document              | Path                                                                                   | Description            |
| --------------------- | -------------------------------------------------------------------------------------- | ---------------------- |
| Gas Quality Standards | [docs/wiki/gas_quality_standards_from_tests.md](wiki/gas_quality_standards_from_tests.md) | Gas quality standards  |
| Humid Air             | [docs/wiki/humid_air_math.md](wiki/humid_air_math.md)                                     | Humid air calculations |

---

## Part VII: Standards & Quality

### Chapter 39: ISO Standards

| Document                  | Path                                                                             | Description                                        |
| ------------------------- | -------------------------------------------------------------------------------- | -------------------------------------------------- |
| Standards Overview        | [docs/standards/README.md](standards/README.md)                                           | Standards module                                   |
| ISO 6976                  | [docs/standards/iso6976_calorific_values.md](standards/iso6976_calorific_values.md) | ISO 6976 calorific values                          |
| ISO 6578                  | [docs/standards/iso6578_lng_density.md](standards/iso6578_lng_density.md)           | ISO 6578 LNG density                               |
| ISO 15403                 | [docs/standards/iso15403_cng_quality.md](standards/iso15403_cng_quality.md)         | ISO 15403 CNG quality                              |
| EN 16726 / EN 16723       | [docs/standards/en16723_en16726_gas_quality.md](standards/en16723_en16726_gas_quality.md) | Natural-gas and biomethane composition screening   |
| Dew Point                 | [docs/standards/dew_point_standards.md](standards/dew_point_standards.md)           | Dew point standards                                |
| ASTM D6377                | [docs/standards/astm_d6377_rvp.md](standards/astm_d6377_rvp.md)                     | ASTM D6377 RVP                                     |
| **Oil Quality Standards** | [docs/standards/oil_quality_standards.md](standards/oil_quality_standards.md)       | **ASTM D86, D445, D4052, D4294, D6377, TVP, D4737, D611, D1322, EN 116, D3230, D2500, D97, BS&W** |
| Sales Contracts           | [docs/standards/sales_contracts.md](standards/sales_contracts.md)                   | Sales contracts                                    |
| **IEC 81346 Reference Designations** | [docs/standards/iec81346-reference-designations.md](standards/iec81346-reference-designations.md) | **IEC 81346 structured equipment identification — letter codes, automatic designation generation, hierarchical/flat function numbering, ProcessModel integration, lifecycle state persistence, engineering deliverables, ISA-5.1 cross-reference, DEXPI export, ProcessAutomation integration** |

---

## Part VIII: Advanced Topics

### Chapter 40: Future Infrastructure

| Document              | Path                                                                   | Description                   |
| --------------------- | ---------------------------------------------------------------------- | ----------------------------- |
| Future Infrastructure | [docs/process/future-infrastructure.md](process/future-infrastructure.md) | Future infrastructure classes |
| API Reference         | [docs/process/future-api-reference.md](process/future-api-reference.md)   | Future API reference          |

### Chapter 41: Digital Twins

| Document     | Path                                                                         | Description              |
| ------------ | ---------------------------------------------------------------------------- | ------------------------ |
| Digital Twin | [docs/process/digital-twin-integration.md](process/digital-twin-integration.md) | Digital twin integration |
| Plant Data & Tagreader | [docs/process/plant-data-tagreader.md](process/plant-data-tagreader.md) | Connecting NeqSim to plant historians (PI/IP.21) via tagreader |
| Operational Evidence Package | [docs/process/operational_evidence_package.md](process/operational_evidence_package.md) | Combine P&ID/STID references, tagreader values, NeqSim scenario actions, and bottleneck detection into one operational study |
| Process Replay | [docs/process/process_replay.md](process/process_replay.md) | Replay plant time series through a ProcessSystem/ProcessModel: tag-bound inputs and outputs, convergence-gated steps, residual bias/RMS, baseline standardisation, CUSUM change points, CSV/JSON export |
| Lifecycle    | [docs/process/lifecycle/README.md](process/lifecycle/README.md)                       | Lifecycle management     |

### Chapter 42: AI/ML Integration

| Document             | Path                                                                                     | Description             |
| -------------------- | ---------------------------------------------------------------------------------------- | ----------------------- |
| AI Platform          | [docs/integration/ai_platform_integration.md](integration/ai_platform_integration.md)       | AI platform integration |
| AI Validation        | [docs/integration/ai_validation_framework.md](integration/ai_validation_framework.md)       | AI validation framework |
| AI Validation PR     | [docs/integration/PR_AI_VALIDATION_FRAMEWORK.md](integration/PR_AI_VALIDATION_FRAMEWORK.md) | AI validation PR docs   |
| ML Integration       | [docs/integration/ml_integration.md](integration/ml_integration.md)                         | ML integration guide    |
| ML Surrogate         | [docs/process/ml/README.md](process/ml/README.md)                                                 | ML surrogate models     |
| Integration Overview | [docs/integration/README.md](integration/README.md)                                               | Integration module      |
| **Agentic Engineering Introduction** | [docs/integration/ai_agentic_programming_intro.md](integration/ai_agentic_programming_intro.md) | **NEW: Comprehensive introduction to AI agent-assisted engineering with NeqSim** |
| **Agents & Skills Reference** | [docs/integration/ai_agents_reference.md](integration/ai_agents_reference.md) | **Complete catalog of all 16 agents and 14 skills with commands and examples** |
| **Agentic Workflow Examples** | [docs/integration/ai_workflow_examples.md](integration/ai_workflow_examples.md) | **NEW: Step-by-step walkthroughs of agent-driven engineering workflows** |
| **Agentic Java Classes** | [docs/integration/ai_agentic_classes.md](integration/ai_agentic_classes.md) | **TaskResultValidator, SimulationQualityGate, AgentSession, AgentFeedbackCollector — Java infrastructure for AI-driven simulation QA** |
| **Skills and Agents Guide** | [docs/integration/skills_guide.md](integration/skills_guide.md) | **Creating, using, and managing skills and installable agents — core, community, and private extension workflows** |
| **PaperLab CLI and VS Code Install** | [docs/integration/paperlab_vscode_install.md](integration/paperlab_vscode_install.md) | **PaperLab CLI command reference for help, list, dry-run, and VS Code Chat install commands** |
| **Agent and Skill Catalog Schema** | [docs/integration/agent_skill_catalog_schema.md](integration/agent_skill_catalog_schema.md) | **Shared schema, trust namespace, and alias policy for agent and skill catalogs** |
| **Agent to Skill Map** | [docs/integration/agent_skill_map.md](integration/agent_skill_map.md) | **Generated cross-catalog map of community and enterprise agents and their required skill dependencies** |
| **Enterprise Agent and Skill Repositories** | [docs/integration/enterprise_agent_skill_repos.md](integration/enterprise_agent_skill_repos.md) | **How to set up private company NeqSim enterprise agent and skill repositories and configure Engineering Harness discovery/install** |

### Chapter 43: Sustainability & Emissions

| Document                                  | Path                                                                                                 | Description                                                                                                                  |
| ----------------------------------------- | ---------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------- |
| Emissions Tracking                        | [docs/process/sustainability/README.md](process/sustainability/README.md)                                     | Emissions tracking overview                                                                                                  |
| **Offshore Emission Reporting Guide**     | [docs/emissions/OFFSHORE_EMISSION_REPORTING.md](emissions/OFFSHORE_EMISSION_REPORTING.md)               | **Comprehensive guide for offshore platform GHG emission reporting with regulatory references**                              |
| **Produced Water Emissions Tutorial**     | [docs/examples/ProducedWaterEmissions_Tutorial.md](examples/ProducedWaterEmissions_Tutorial.md)         | **Comprehensive tutorial for produced water degassing emissions calculation**                                                |
| **Norwegian Emission Methods Comparison** | [docs/examples/NorwegianEmissionMethods_Comparison.md](examples/NorwegianEmissionMethods_Comparison.md) | **NeqSim vs Norwegian handbook method: validation, uncertainty, regulatory compliance**                                      |
| **GFMW 2023 Reference**                   | *External publication*                                                                               | **"Virtual Measurement of Emissions from Produced Water Using an Online Process Simulator" - Kristiansen et al., GFMW 2023** |

### Chapter 44: Optimization

| Document                                                | Path                                                                                                                                                                   | Description                                                                                                             |
| ------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------- |
| Optimization Overview                                   | [docs/process/optimization/README.md](process/optimization/README.md)                                                                                                           | Optimization module                                                                                                     |
| **Process Researcher**                                  | [docs/process/optimization/process-researcher.md](process/optimization/process-researcher.md)                                                                              | **Candidate flowsheet generation and ranking from feed/product specifications, including reaction-route candidates**     |
| **Flow Rate Optimization**                              | [docs/process/optimization/flow-rate-optimization.md](process/optimization/flow-rate-optimization.md)                                                                     | **Comprehensive flow rate optimizer with lift curve generation for Eclipse reservoir simulation**                       |
| **Multi-Objective Optimization**                        | [docs/process/optimization/multi-objective-optimization.md](process/optimization/multi-objective-optimization.md)                                                         | **Pareto front generation for competing objectives (throughput vs energy)**                                             |
| **Constraint Framework**                                | [docs/process/optimization/constraint-framework.md](process/optimization/constraint-framework.md)                                                                         | **Unified ProcessConstraint interface bridging equipment, internal, and external optimizer constraints**                |
| **Data Reconciliation and Steady-State Detection**      | [docs/process/optimization/data-reconciliation.md](process/optimization/data-reconciliation.md)                                                                           | **R-statistic steady-state detection, WLS data reconciliation, gross error detection, SSD-to-reconciliation bridge**    |
| Batch Studies                                           | [docs/process/optimization/batch-studies.md](process/optimization/batch-studies.md)                                                                                       | Batch studies                                                                                                           |
| Bottleneck Analysis                                     | [docs/wiki/bottleneck_analysis.md](wiki/bottleneck_analysis.md)                                                                                                           | Bottleneck analysis and ProductionOptimizer                                                                             |
| **Multi-Variable Optimization**                         | [docs/wiki/bottleneck_analysis.md#multi-variable-optimization-with-manipulatedvariable](wiki/bottleneck_analysis.md#multi-variable-optimization-with-manipulatedvariable) | **ManipulatedVariable for split factors, dual feeds, pressure setpoints**                                               |
| Calibration                                             | [docs/process/calibration/README.md](process/calibration/README.md)                                                                                                             | Model calibration                                                                                                       |
| **Calibration and Parameter Estimation Hub**             | [docs/calibration/index.md](calibration/index.md)                                                                                                                               | Data reconciliation, parameter fitting, and model calibration workflows                                                  |
| **Data Reconciliation → Parameter Estimation Workflow** | [docs/calibration/data_reconciliation_parameter_estimation.md](calibration/data_reconciliation_parameter_estimation.md)                                                   | **End-to-end plant-data-to-model-tuning: DataReconciliationEngine, BatchParameterEstimator (L-M), EnKF, Python helper** |
| Advisory                                                | [docs/process/advisory/README.md](process/advisory/README.md)                                                                                                                   | Advisory systems                                                                                                        |

### Chapter 45: Real-Time Integration

| Document        | Path                                                                                                   | Description           |
| --------------- | ------------------------------------------------------------------------------------------------------ | --------------------- |
| Real-Time Guide | [docs/integration/REAL_TIME_INTEGRATION_GUIDE.md](integration/REAL_TIME_INTEGRATION_GUIDE.md)             | Real-time integration |
| Seeq Data Lab   | [docs/integration/seeq_datalab.md](integration/seeq_datalab.md)                                           | NeqSim in Seeq Data Lab (JDK setup, SPy pull/push) |
| MPC Integration | [docs/integration/mpc_integration.md](integration/mpc_integration.md)                                     | MPC integration       |
| Industrial MPC  | [docs/integration/neqsim_industrial_mpc_integration.md](integration/neqsim_industrial_mpc_integration.md) | Industrial MPC        |

### Chapter 46: External Integrations

| Document        | Path                                                                           | Description     |
| --------------- | ------------------------------------------------------------------------------ | --------------- |
| DEXPI P&ID Import, Export & Visualization | [docs/integration/dexpi-reader.md](integration/dexpi-reader.md) | DEXPI import/export/round-trip, ISO 10628 shapes, auto-layout, instruments, SIL markers, fail-position, mechanical design, stream table, drawing border, symbol legend, configurable layout, topology, equipment factory, simulation builder, multi-area ProcessModel export, pyDEXPI namespace-omitted export, NORSOK Z-003 line numbers, connection line data, off-page boundary connectors, ISA-5.1 tag validation, Proteus 4.1.1 / DEXPI 2.0 schema version selection |
| Standards-based DEXPI Engineering Generation | [docs/integration/dexpi-engineering-generation.md](integration/dexpi-engineering-generation.md) | Canonical engineering graph, calculation provenance, design-case envelopes, revision impact, coordinated equipment/line/instrument/valve/SIF/relief/evidence registers, governed DEXPI generation, installed relief and disposal screening, dynamic shutdown evidence, per-object coverage, validation, package hashes, compressor maps and ProcessModel area packages |
| Process Model to Engineering Workflow | [docs/integration/process-to-engineering-workflow.md](integration/process-to-engineering-workflow.md) | End-to-end compiler guide, artifact contracts, approval and revision workflow, validation checklist, P&ID figure rendering, tests and executed notebook learning path |
| Engineering Simulator Foundations | [docs/integration/engineering-simulator-foundations.md](integration/engineering-simulator-foundations.md) | Isolated deterministic case execution, typed readiness/provenance/uncertainty contracts, coupled relief-blowdown-flare envelopes, and dynamic control/SIS scenario verification |
| Process-to-Engineering Simulator | [docs/integration/process-to-engineering-simulator.md](integration/process-to-engineering-simulator.md) | Iterative process/design convergence, discipline sizing modules, designed-process DEXPI export, and review-governed engineering handoff |
| QRA Integration | [docs/integration/QRA_INTEGRATION_GUIDE.md](integration/QRA_INTEGRATION_GUIDE.md) | QRA integration |
| OpenFOAM fluid property tables | [docs/integration/openfoam_property_tables.md](integration/openfoam_property_tables.md) | Export and check pressure-temperature tables for one or more fixed-composition fluids in OpenFOAM Foundation 13, and constant density, viscosity and interfacial tension for VOF cases |
| OLGA PVT Table and Hydrate Curve Generation | [docs/integration/olga_pvt_table_generation.md](integration/olga_pvt_table_generation.md) | Export any NeqSim fluid as an OLGA `.tab` PVT table and hydrate equilibrium curve: two-phase and three-phase generators, explicit and envelope-refined grids, standard-state insertion, produced water by water cut/mol/wt, salinity (Batzle-Wang), IAPWS reference water properties (`LiquidWaterReference`), monotonic absent-phase fill, `OlgaTableQualityReport` and Markdown table report, source phase-split conventions, hydrate curve export, and OLGA-run validation |

### Chapter 47: Process Logic Framework

| Document              | Path                                                                                                       | Description               |
| --------------------- | ---------------------------------------------------------------------------------------------------------- | ------------------------- |
| Simulation Overview   | [docs/simulation/README.md](simulation/README.md)                                                                   | Simulation module         |
| Process Logic         | [docs/simulation/process_logic_framework.md](simulation/process_logic_framework.md)                           | Process logic framework   |
| Advanced Logic        | [docs/simulation/advanced_process_logic.md](simulation/advanced_process_logic.md)                             | Advanced process logic    |
| Implementation        | [docs/simulation/process_logic_implementation_summary.md](simulation/process_logic_implementation_summary.md) | Implementation summary    |
| Enhancements          | [docs/simulation/ProcessLogicEnhancements.md](simulation/ProcessLogicEnhancements.md)                         | Logic enhancements        |
| Runtime Flexibility   | [docs/simulation/RuntimeLogicFlexibility.md](simulation/RuntimeLogicFlexibility.md)                           | Runtime flexibility       |
| Graph-Based           | [docs/simulation/graph_based_process_simulation.md](simulation/graph_based_process_simulation.md)             | Graph-based simulation    |
| Parallel Simulation   | [docs/simulation/parallel_process_simulation.md](simulation/parallel_process_simulation.md)                   | Parallel simulation       |
| Recycle Acceleration  | [docs/simulation/recycle_acceleration_guide.md](simulation/recycle_acceleration_guide.md)                     | Recycle acceleration      |
| Process Calculator    | [docs/simulation/process_calculator.md](simulation/process_calculator.md)                                     | Process calculator        |
| Integrated Workflow   | [docs/simulation/INTEGRATED_WORKFLOW_GUIDE.md](simulation/INTEGRATED_WORKFLOW_GUIDE.md)                       | Integrated workflow       |
| Numerical Mathematics | [docs/simulation/recent_numerical_mathematics.md](simulation/recent_numerical_mathematics.md) | Research selection, derivative qualification and reproducible performance evidence |
| Differentiable Thermo | [docs/simulation/differentiable_thermodynamics.md](simulation/differentiable_thermodynamics.md)               | Auto-differentiation      |
| Derivatives           | [docs/simulation/derivatives_and_gradients.md](simulation/derivatives_and_gradients.md)                       | Derivatives and gradients |
| Equipment Factory     | [docs/simulation/equipment_factory.md](simulation/equipment_factory.md)                                       | Equipment factory         |

### Chapter 48: Field Development

| Document                          | Path                                                                                                                       | Description                                                             |
| --------------------------------- | -------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| Field Development Overview        | [docs/fielddevelopment/README.md](fielddevelopment/README.md)                                                                       | Field development module overview                                       |
| **Digital Field Twin**            | [docs/fielddevelopment/DIGITAL_FIELD_TWIN.md](fielddevelopment/DIGITAL_FIELD_TWIN.md)                                         | Comprehensive architecture for lifecycle consistency            |
| **Mathematical Reference**        | [docs/fielddevelopment/MATHEMATICAL_REFERENCE.md](fielddevelopment/MATHEMATICAL_REFERENCE.md)                                 | Mathematical foundations for all calculations                   |
| Well and SURF Network Integration | [docs/fielddevelopment/SURF_NETWORK_INTEGRATION.md](fielddevelopment/SURF_NETWORK_INTEGRATION.md) | Current capability audit, pipe-edge hydraulic fidelity and production/injection integration roadmap |
| SURF Line-Design Optimization | [docs/fielddevelopment/SURF_LINE_DESIGN_OPTIMIZATION.md](fielddevelopment/SURF_LINE_DESIGN_OPTIMIZATION.md) | Uniform and route-profiled thermal alternatives on the canonical network edge |
| Published Arrival-Temperature Acceptance | [docs/fielddevelopment/PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md](fielddevelopment/PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md) | Open buried-pipeline comparator for steady thermal length scaling |
| Field Development API Guide      | [docs/fielddevelopment/API_GUIDE.md](fielddevelopment/API_GUIDE.md)                                                           | Current concept inputs, screening KPIs, option ranking, units, and boundaries |
| **Integrated Framework**          | [docs/fielddevelopment/INTEGRATED_FIELD_DEVELOPMENT_FRAMEWORK.md](fielddevelopment/INTEGRATED_FIELD_DEVELOPMENT_FRAMEWORK.md) | PVT→Reservoir→Well→Process integration guide                            |
| **Decision Engine Workflows**      | [docs/fielddevelopment/DECISION_ENGINE_WORKFLOWS.md](fielddevelopment/DECISION_ENGINE_WORKFLOWS.md)                           | Tieback, greenfield, portfolio, process, reservoir, and reporting workflows |
| **Host Tie-In Capacity**          | [docs/fielddevelopment/HOST_TIE_IN_CAPACITY.md](fielddevelopment/HOST_TIE_IN_CAPACITY.md)                                     | Base-host and satellite production capacity, holdback, process bottlenecks, and debottleneck decisions |
| **Integrated Production Modelling** | [docs/fielddevelopment/INTEGRATED_PRODUCTION_MODELLING.md](fielddevelopment/INTEGRATED_PRODUCTION_MODELLING.md)             | Reservoir-to-market IPM: reservoir drives, deliverability curves, network solver, gas-lift allocation, well-test matching, artificial-lift pumps, choke optimisation |
| **OLGA Well GENKEY Export**     | [docs/fielddevelopment/OLGA_WELL_GENKEY_EXPORT.md](fielddevelopment/OLGA_WELL_GENKEY_EXPORT.md)                         | Executable Java 17 workflow for generating an auditable OLGA well FLOWPATH fragment from inflow and trajectory data, with synthetic-screening provenance and qualification gates |
| **Hybrid Reservoir, Well and Network Model** | [docs/fielddevelopment/HYBRID_RESERVOIR_NETWORK_MODEL.md](fielddevelopment/HYBRID_RESERVOIR_NETWORK_MODEL.md)       | Production profiles and network what-ifs from Eclipse or OPM Flow results: state proxy against cumulative production, lift-curve lookup, tree network, fidelity modes, facility capacities, molar feed, measured accuracy |
| **Well Planning Physics**         | [docs/fielddevelopment/WELL_PLANNING_PHYSICS.md](fielddevelopment/WELL_PLANNING_PHYSICS.md)                                   | Screening well-planning physics: drift-flux tubing, wellbore temperature, gas-condensate inflow, APB and tubing movement, hydrate-inhibitor treatment, injector hydraulics, nodal analysis |
| **Strategy**                      | [docs/fielddevelopment/FIELD_DEVELOPMENT_STRATEGY.md](fielddevelopment/FIELD_DEVELOPMENT_STRATEGY.md)                         | Field development strategy and roadmap                                  |
| **Late-Life Operations**          | [docs/fielddevelopment/LATE_LIFE_OPERATIONS.md](fielddevelopment/LATE_LIFE_OPERATIONS.md)                                     | **Turndown, debottlenecking, and decommissioning timing analysis**      |
| **Multi-Scenario VFP Generation** | [docs/fielddevelopment/MULTI_SCENARIO_PRODUCTION_OPTIMIZATION.md](fielddevelopment/MULTI_SCENARIO_PRODUCTION_OPTIMIZATION.md) | VFP tables with varying GOR/water cut for reservoir simulation coupling |
| Field Planning                    | [docs/wiki/field_development_planning.md](wiki/field_development_planning.md)                                                 | Field development planning                                              |
| Field Engine                      | [docs/simulation/field_development_engine.md](simulation/field_development_engine.md)                                         | Field development engine                                                |
| **Economics**                     | [docs/process/economics/README.md](process/economics/README.md)                                                                     | Economics module: NPV, IRR, tax models, decline curves                  |
| **Subsea Systems**                | [docs/process/equipment/subsea_systems.md](process/equipment/subsea_systems.md)                                               | Subsea production systems, tieback analysis                             |

#### Digital Field Twin Lifecycle Components

| Lifecycle Phase     | Documentation               | Key Capabilities                                               |
| ------------------- | --------------------------- | -------------------------------------------------------------- |
| Screening (DG0-DG1) | DIGITAL_FIELD_TWIN §3       | Concept comparison, flow assurance screening, tieback analysis |
| Selection (DG2)     | MATHEMATICAL_REFERENCE §4-5 | NPV calculation, MCDA ranking, Norwegian tax model             |
| Definition (DG3)    | API_GUIDE § Move from screening to simulation | Screening-to-`ProcessSystem` ownership and validation boundaries |
| Execution (DG4)     | DIGITAL_FIELD_TWIN §4       | VFP table export, reservoir coupling                           |
| Operations          | DIGITAL_FIELD_TWIN §5       | Real-time optimization, Monte Carlo uncertainty                |
| Late-Life           | LATE_LIFE_OPERATIONS        | Turndown, debottlenecking, decommissioning timing              |

#### New Classes in This PR

| Class                       | Package      | Purpose                                  |
| --------------------------- | ------------ | ---------------------------------------- |
| `CashFlowEngine`            | `economics`  | Full-lifecycle NPV with tax models       |
| `NorwegianTaxModel`         | `economics`  | NCS fiscal regime before 2022 (22% + 56%) |
| `SURFCostEstimator`         | `subsea`     | SURF CAPEX with regional factors         |
| `PortfolioOptimizer`        | `economics`  | Multi-project investment optimization    |
| `DevelopmentOptionRanker`   | `evaluation` | MCDA-based concept ranking               |
| `MonteCarloRunner`          | `evaluation` | Probabilistic uncertainty analysis       |
| `ConceptToProcessLinker`    | `facility`   | Auto-generate ProcessSystem from concept |
| `MultiphaseFlowIntegrator`  | `network`    | Pipeline hydraulics integration          |
| `ReservoirCouplingExporter` | `reservoir`  | VFP tables and ECLIPSE keywords          |
| `TiebackAnalyzer`           | `tieback`    | Tieback feasibility screening            |

---

## Part IX: Developer Guide

### Chapter 49: Contributing

| Document                           | Path                                                                                             | Description                                                                           |
| ---------------------------------- | ------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------- |
| Development Overview               | [docs/development/README.md](development/README.md)                                                       | Development overview                                                                  |
| NeqSim 4.0.0 release notes (unreleased) | [docs/development/release-notes-4.0.0.md](development/release-notes-4.0.0.md) | Pending major-release API removals and migration |
| NeqSim 4.0.0-alpha.2 release notes | [docs/development/release-notes-4.0.0-alpha.2.md](development/release-notes-4.0.0-alpha.2.md) | Alpha 2 highlights, experimental ojAlgo backend, API removal, and migration guidance |
| NeqSim 4.0.0-alpha.1 release notes | [docs/development/release-notes-4.0.0-alpha.1.md](development/release-notes-4.0.0-alpha.1.md) | Alpha 1 highlights, Java runtime requirements, distributions, and migration guidance |
| NeqSim 3.32.0 release notes          | [docs/development/release-notes-3.32.0.md](development/release-notes-3.32.0.md)                         | Saved models, transient controls, numerical changes and publication gates |
| NeqSim 3.31.0 release notes          | [docs/development/release-notes-3.31.0.md](development/release-notes-3.31.0.md)                         | Release candidate, compatibility, CPA-MM migration, capabilities and publication gates |
| NeqSim 3.30.0 release notes          | [docs/development/release-notes-3.30.0.md](development/release-notes-3.30.0.md)                         | Release candidate, Aspen IP.21 removal, cryogenics, PVT and transient changes, migration and publication gates |
| NeqSim 3.29.0 release notes          | [docs/development/release-notes-3.29.0.md](development/release-notes-3.29.0.md)                         | Release candidate, viscosity/E300/ISO 6976 corrections, flash and column convergence changes, performance, migration and publication gates |
| NeqSim 3.28.0 release notes          | [docs/development/release-notes-3.28.0.md](development/release-notes-3.28.0.md)                         | Release candidate, DEXPI P&ID review, PVT and transient changes, migration and publication gates |
| NeqSim 3.27.0 release notes          | [docs/development/release-notes-3.27.0.md](development/release-notes-3.27.0.md)                         | Release candidate, numerical changes, experimental boundaries, distributions, and publication gates |
| NeqSim 3.26.0 release notes          | [docs/development/release-notes-3.26.0.md](development/release-notes-3.26.0.md)                         | Release candidate, highlights, migration requirements, distributions, and publication gates |
| Contributing Structure             | [docs/development/contributing-structure.md](development/contributing-structure.md)                 | Contributing guidelines                                                               |
| Developer Setup                    | [docs/development/DEVELOPER_SETUP.md](development/DEVELOPER_SETUP.md)                               | Developer setup                                                                       |
| **Extending Process Equipment**    | [docs/development/extending_process_equipment.md](development/extending_process_equipment.md)       | **Add custom equipment, stream introspection, MultiPortEquipment base class**         |
| **Extending Physical Properties**  | [docs/development/extending_physical_properties.md](development/extending_physical_properties.md)   | **NEW: Add viscosity, conductivity, diffusivity models**                              |
| **Extending Thermodynamic Models** | [docs/development/extending_thermodynamic_models.md](development/extending_thermodynamic_models.md) | **NEW: Add custom equations of state**                                                |
| **Python Extension Patterns**      | [docs/development/python_extension_patterns.md](development/python_extension_patterns.md)           | **NEW: Python integration, wrappers, JPype interfaces**                               |
| **Jupyter Development Workflow**   | [docs/development/jupyter_development_workflow.md](development/jupyter_development_workflow.md)     | **Live Java development from Jupyter notebooks with auto-compile and kernel restart** |
| **Task Solving Guide**             | [docs/development/TASK_SOLVING_GUIDE.md](development/TASK_SOLVING_GUIDE.md)                         | **Step-by-step workflow for solving engineering tasks, including study_config.yaml, intake pauses, document inputs, NeqSim Runner execution, and detailed multi-notebook studies** |
| **Process Utilities Design Report** | [docs/development/UTILITIES_DESIGN_REPORT.md](development/UTILITIES_DESIGN_REPORT.md) | **Agent workflow based on the process report: utility consumer/load/capacity registers, simultaneous cases, generation/distribution, utility-loss checks, drawings, standards and acceptance** |
| **Process-Study Report**           | [docs/development/PROCESS_STUDY_REPORT.md](development/PROCESS_STUDY_REPORT.md)                     | **One-step process-study report (`neqsim process-report`): all-stream tables per case, balances, BFD/PFD, standards register and fail-closed validation from a Python/JSON/.neqsim/extracted-data model; draft basis, cases.yaml, outputs, agent, troubleshooting** |
| **Process Overview (A3 PFD + 16:9)** | [docs/development/PROCESS_OVERVIEW.md](development/PROCESS_OVERVIEW.md)                           | **One-sheet A3 process flow diagram and 16:9 presentation version (`neqsim process-overview`): structured process graph with traceable reductions, hierarchical layout, ISO 5457/7200/10628-2 conventions, embedded fonts, detail sheets, validation record; skill `professional-process-overview`** |
| **Flow-Assurance Study Report**    | [docs/development/FLOW_ASSURANCE_STUDY_REPORT.md](development/FLOW_ASSURANCE_STUDY_REPORT.md)       | **One-step flow-assurance study report and ten-sheet A3 pipeline drawing package (`neqsim flow-assurance-report`): hydrate margin, cooldown, hydraulics, inhibitor balance, threat matrix, mitigation comparison, external-simulator hand-offs, fail-closed validation; supported/unsupported analyses, agent, skill** |
| **SURF Design Study**             | [docs/development/SURF_DESIGN_STUDY.md](development/SURF_DESIGN_STUDY.md)                           | **One-step SURF design study (`neqsim surf-study`): generated and solved NeqSim field network, concept comparison, 15 A3 drawings, MTO/cost, 20-chapter report, fail-closed validation; maturity, hand-offs, agent, skills** |
| **Plant Layout Study** | [docs/development/PLANT_LAYOUT_STUDY.md](development/PLANT_LAYOUT_STUDY.md) | **Physical onshore/offshore layout screening (`neqsim layout-study`): equipment/envelopes, checked alternatives, drawings, optional CAD, reports and independent review** |
| **Continuous Task Solving**        | [docs/development/CONTINUOUS_TASK_SOLVING.md](development/CONTINUOUS_TASK_SOLVING.md)               | **Living tasks: monitor cycles, solve loops, goal and cycle plan, stage scripts, backtesting and drift tuning, ensemble calibrate stage, value of information, scheduling, headless agents, improvement ledger, baseline promotion** |
| Code health and agentic maintenance | [docs/development/CODE_HEALTH.md](development/CODE_HEALTH.md) | Reviewed debt baselines, source dependency contracts, PMD/SpotBugs gates, maintenance agents and protected coding evaluations |
| **Code Patterns**                  | [docs/development/CODE_PATTERNS.md](development/CODE_PATTERNS.md)                                   | **Copy-paste starters for common coding tasks**                                       |
| **Agent Reference**                | [docs/development/AGENT_REFERENCE.md](development/AGENT_REFERENCE.md)                               | **Full detail behind AGENTS.md: task workflow, results.json schema, Automation API, key paths, JavaDoc and docs rules** |
| **Lessons Learned**                | [docs/development/LESSONS_LEARNED.md](development/LESSONS_LEARNED.md)                               | **Practical lessons from 45+ solved tasks (EOS, convergence, API gotchas)**           |
| Build Guide                        | [docs/development/BUILD.md](development/BUILD.md)                                                   | Build system, Maven profiles, packaging                                               |
| Getting Started (Developer)        | [docs/development/GETTING_STARTED_DEVELOPER.md](development/GETTING_STARTED_DEVELOPER.md)           | Quick-start guide for new contributors                                                |
| Project Structure Recommendations  | [docs/development/PROJECT_STRUCTURE_RECOMMENDATIONS.md](development/PROJECT_STRUCTURE_RECOMMENDATIONS.md) | Recommended package layout and module boundaries                                 |

### Chapter 50: Testing

| Document      | Path                                                                                   | Description          |
| ------------- | -------------------------------------------------------------------------------------- | -------------------- |
| Test Overview | [docs/wiki/test-overview.md](wiki/test-overview.md)                                       | Test overview        |
| Flash Tests   | [docs/wiki/flash_equations_and_tests.md](wiki/flash_equations_and_tests.md)               | Flash equation tests |
| Safety Tests  | [docs/safety/integration_safety_chain_tests.md](safety/integration_safety_chain_tests.md) | Safety chain tests   |

### Chapter 51: Notebooks & Examples

| Document                                  | Path                                                                                                           | Description                                                                                                        |
| ----------------------------------------- | -------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------ |
| **Reading Fluid Properties**              | [docs/examples/ReadingFluidProperties.md](examples/ReadingFluidProperties.md)                                     | **NEW: Comprehensive guide to reading thermodynamic and physical properties**                                      |
| Colab Notebooks                           | [docs/wiki/java_simulation_from_colab_notebooks.md](wiki/java_simulation_from_colab_notebooks.md)                 | Colab notebooks                                                                                                    |
| Transient Slug Example                    | [docs/examples/transient_slug_separator_control_example.md](examples/transient_slug_separator_control_example.md) | Transient slug example                                                                                             |
| Selective Logic                           | [docs/examples/selective-logic-execution.md](examples/selective-logic-execution.md)                               | Selective logic execution                                                                                          |
| Comparison Quickstart                     | [docs/examples/comparesimulations_quickstart.md](examples/comparesimulations_quickstart.md)                       | Simulation comparison                                                                                              |
| **PVT Simulation & Tuning**               | [docs/examples/PVT_Simulation_and_Tuning.md](examples/PVT_Simulation_and_Tuning.md)                               | **PVT simulation setup, EoS tuning, and characterization examples**                                                |
| **TVP/RVP Study**                         | [docs/examples/TVP_RVP_Study.md](examples/TVP_RVP_Study.md)                                                       | **True Vapor Pressure and Reid Vapor Pressure calculations**                                                       |
| **Separator Efficiency (Scrubber & 3-Phase)** | [docs/examples/SeparatorEfficiency_GasScrubber_ThreePhase.ipynb](https://github.com/equinor/neqsim/blob/master/docs/examples/SeparatorEfficiency_GasScrubber_ThreePhase.ipynb) | **Separation-efficiency report with per-internal K-factor operating windows** for a two-phase gas scrubber and a three-phase separator, plus a turndown sweep |
| **ESP Pump Tutorial**                     | [docs/examples/ESP_Pump_Tutorial.md](examples/ESP_Pump_Tutorial.md)                                               | **Electric Submersible Pump simulation and sizing**                                                                |
| **Graph-Based Simulation**                | [docs/examples/GraphBasedProcessSimulation.md](examples/GraphBasedProcessSimulation.md)                           | **Graph-based process simulation tutorial**                                                                        |
| **Dynamic Compressor Good Maps**          | [examples/notebooks/process/dynamic_compressor_good_maps.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/process/dynamic_compressor_good_maps.ipynb) | **Dynamic compressor examples with explicit GOOD compressor maps, map diagnostics, anti-surge sweep, ramped anti-surge transient validation, and steady-state-to-dynamic handoff** |
| **Field Development Workflow**            | [docs/examples/FieldDevelopmentWorkflow.md](examples/FieldDevelopmentWorkflow.md)                                 | **End-to-end field development workflow example**                                                                  |
| **Field Development Decision Engine**     | [examples/notebooks/field_development_decision_engine.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/field_development_decision_engine.ipynb) | **Concept templates, lifecycle emissions, MCDA ranking, portfolio optimization, and report-ready tables** |
| **Field Development Process Coupling**    | [examples/notebooks/field_development_process_reservoir_coupling.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/field_development_process_reservoir_coupling.ipynb) | **Tieback route networks, gathering allocation, process utility generation, and VFP/schedule export** |
| **Host Tie-In Capacity and Holdback**     | [examples/notebooks/host_tie_in_capacity_and_holdback.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/host_tie_in_capacity_and_holdback.ipynb) | **Brownfield host capacity, satellite holdback, process-equipment bottlenecks, and debottleneck value** |
| **Multi-Scenario VFP Tutorial**           | [docs/examples/MultiScenarioVFP_Tutorial.md](examples/MultiScenarioVFP_Tutorial.md)                            | **VFP generation with varying GOR/water cut scenarios**                                                            |
| **Production System Bottleneck Analysis** | [docs/examples/ProductionSystem_BottleneckAnalysis.md](examples/ProductionSystem_BottleneckAnalysis.md)        | **Multi-well system optimization, bottleneck identification, and well prioritization**                             |
| **Integrated Production & Risk Analysis** | [docs/examples/IntegratedProductionRiskAnalysis.md](examples/IntegratedProductionRiskAnalysis.md)              | **Complete operational workflow combining bottleneck analysis with risk simulation, Monte Carlo, and risk matrix** |
| **LNG Heat Exchanger Demo**               | [examples/notebooks/LNGHeatExchanger_ComprehensiveDemo.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/LNGHeatExchanger_ComprehensiveDemo.ipynb) | **Comprehensive BAHX demo: composite curves, exergy, adaptive zones, Manglik-Bergles, transient cool-down, core sizing, freeze-out, maldistribution, mechanical design, cost estimation, SMR cycle** |
| **LNG Ageing Basics**                     | [examples/notebooks/lng_ageing_basics.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/lng_ageing_basics.ipynb)                                   | **Single-tank LNG ageing simulation: composition evolution, BOG, Wobbe index, voyage profiles** |
| **LNG Ageing Advanced**                   | [examples/notebooks/lng_ageing_advanced.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/lng_ageing_advanced.ipynb)                               | **Advanced LNG ageing: tank geometry, sloshing, methane number, rollover detection, multi-zone heat transfer** |
| **LNG Ship Voyage**                       | [examples/notebooks/lng_ship_voyage.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/lng_ship_voyage.ipynb)                                       | **Multi-tank Q-Max carrier voyage: per-tank evolution, shared BOG handling, ship-level KPIs** |
| **MPC Integration Tutorial**              | [docs/examples/MPC_Integration_Tutorial.md](examples/MPC_Integration_Tutorial.md)                                 | **Model Predictive Control integration example**                                                                   |
| **AI Platform Integration**               | [docs/examples/AIPlatformIntegration.md](examples/AIPlatformIntegration.md)                                       | **AI platform integration tutorial**                                                                               |
| **Beer Brewing Bio-Process**              | [docs/examples/BeerBrewing_BioProcess_Simulation.md](examples/BeerBrewing_BioProcess_Simulation.md)               | **Bio-process simulation for brewing applications**                                                                |
| **H2S Distribution Modeling**             | [docs/examples/H2S_Distribution_Modeling.md](examples/H2S_Distribution_Modeling.md)                               | **H2S distribution and partitioning across phases**                                                                |
| **Multiphase Flow Pipeline Riser**        | [docs/examples/MultiphaseFlowPipelineRiser_Interactive.md](examples/MultiphaseFlowPipelineRiser_Interactive.md)   | **Interactive multiphase pipeline-riser simulation**                                                               |
| **Looped Pipeline Network**               | [docs/examples/LoopedPipelineNetworkExample.md](examples/LoopedPipelineNetworkExample.md)                         | **Looped pipeline network simulation example**                                                                     |
| **Advanced Risk Framework**               | [docs/examples/AdvancedRiskFramework_Tutorial.md](examples/AdvancedRiskFramework_Tutorial.md)                     | **Advanced risk framework tutorial**                                                                               |
| **Two-Fluid Pipe Tutorial**               | [docs/examples/TwoFluidPipe_Tutorial.md](examples/TwoFluidPipe_Tutorial.md)                                       | **Two-fluid pipe model tutorial**                                                                                  |
| Examples Index                            | [docs/examples/index.md](examples/index.md)                                                                       | Examples documentation index                                                                                       |

### Chapter 52: Documentation Infrastructure

| Document               | Path                                                                            | Description                                          |
| ---------------------- | ------------------------------------------------------------------------------- | ---------------------------------------------------- |
| **GitHub Pages Setup** | [docs/GITHUB_PAGES_SETUP.md](GITHUB_PAGES_SETUP.md)                                | Enable GitHub Pages for hosted documentation |
| Reference Manual       | [docs/manual/neqsim_reference_manual.html](manual/neqsim_reference_manual.html) | Interactive reference manual                         |
| Documentation Index    | [docs/index.md](index.md)                                                          | GitHub Pages home page                               |

---

## Appendices

### Appendix A: Chemical Reactions

| Document                   | Path                                                                                                       | Description                                                 |
| -------------------------- | ---------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------- |
| Chemical Reactions         | [docs/chemicalreactions/README.md](chemicalreactions/README.md)                                                     | Chemical reactions module                                   |
| CO2 transport reaction kinetics | [docs/chemicalreactions/co2_transport_reaction_kinetics.md](chemicalreactions/co2_transport_reaction_kinetics.md) | Qualified kinetic evidence and Damköhler transport-timescale screening |
| Sulfur Deposition Analysis | [docs/chemicalreactions/sulfur_deposition_analysis.md](chemicalreactions/sulfur_deposition_analysis.md)       | Sulfur formation, solubility, deposition, and FeS corrosion |
| Chemistry & Integrity      | [docs/chemistry/index.md](chemistry/index.md)                                                                      | Open standards-traceable chemical integrity stack (scale, corrosion, scavengers, RCA, MCP) |
| Electrolyte Scale | [docs/chemistry/electrolyte_scale.md](chemistry/electrolyte_scale.md)                                         | Saturation index with Davies or Pitzer, North Sea example   |
| High-salinity scale & chemicals | [docs/pvtsimulation/mineral_scale_chemical_treatment_validation.md](pvtsimulation/mineral_scale_chemical_treatment_validation.md) | Pitzer validation, production-chemical scenarios and RCA |
| Mechanistic CO2 Corrosion  | [docs/chemistry/mechanistic_corrosion.md](chemistry/mechanistic_corrosion.md)                                 | NORSOK + Nesic + Langmuir inhibitor with worked example     |
| Packed-bed Scavenger       | [docs/chemistry/packed_bed_scavenger.md](chemistry/packed_bed_scavenger.md)                                   | 1D PFR PDE for H2S scavenger sizing and breakthrough        |
| Flocculant Response Model | [docs/chemistry/flocculant_response.md](chemistry/flocculant_response.md) | Product-calibrated flocculant dose response: bottle-test fit, held-out validation, P10/P50/P90 |
| Closed-loop Deposition     | [docs/chemistry/closed_loop_deposition.md](chemistry/closed_loop_deposition.md)                               | Coupling pipe hydraulics with `ScaleDepositionAccumulator`  |
| MCP `runChemistry` tool    | [docs/chemistry/mcp.md](chemistry/mcp.md)                                                                     | JSON schema for the chemistry MCP tool                      |

### Appendix B: Statistics

| Document          | Path                                                                           | Description            |
| ----------------- | ------------------------------------------------------------------------------ | ---------------------- |
| Statistics        | [docs/statistics/README.md](statistics/README.md)                                       | Statistics module      |
| Parameter Fitting | [docs/statistics/parameter_fitting.md](statistics/parameter_fitting.md)           | Detailed parameter fitting guide with legacy API, CSV/YAML data files, specs, robust objectives, validation, and reports      |
| Monte Carlo       | [docs/statistics/monte_carlo_simulation.md](statistics/monte_carlo_simulation.md) | Monte Carlo simulation |
| Data Analysis     | [docs/statistics/data_analysis.md](statistics/data_analysis.md)                   | Data analysis          |

### Appendix C: Mathematical Library

| Document     | Path                               | Description          |
| ------------ | ---------------------------------- | -------------------- |
| Math Library | [docs/mathlib/README.md](mathlib/README.md) | Mathematical library |
| JAMA to EJML migration | [docs/development/jama-ejml-migration.md](development/jama-ejml-migration.md) | Numerical validation, compatibility and dependency retirement gates |

### Appendix D: Utilities

| Document                    | Path                                                                         | Description                                                                          |
| --------------------------- | ---------------------------------------------------------------------------- | ------------------------------------------------------------------------------------ |
| Utilities                   | [docs/util/README.md](util/README.md)                                                 | Utility functions                                                                    |
| Unit Conversion             | [docs/util/unit_conversion.md](util/unit_conversion.md)                         | Unit conversion guide                                                                |
| **Unit Conversion Recipes** | [docs/cookbook/unit-conversion-recipes.md](cookbook/unit-conversion-recipes.md) | Quick reference for all supported unit strings                               |
| **Optimizer Guide**         | [docs/util/optimizer_guide.md](util/optimizer_guide.md)                         | Comprehensive optimization framework with BFGS, Pareto, sensitivity analysis |

### Appendix E: Wiki Reference

| Document      | Path                         | Description        |
| ------------- | ---------------------------- | ------------------ |
| Wiki Overview | [docs/wiki/README.md](wiki/README.md) | Wiki documentation |

### Appendix F: Process Design Templates

| Document            | Path                                                                     | Description                                                                 |
| ------------------- | ------------------------------------------------------------------------ | --------------------------------------------------------------------------- |
| **Templates Guide** | [docs/process/design/templates_guide.md](process/design/templates_guide.md) | Pre-built process templates (compression, dehydration, CO2 capture) |

### Appendix G: Mechanical Design Standards

| Document                | Path                                                                                                   | Description                                                 |
| ----------------------- | ------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------- |
| **TEMA Standard Guide** | [docs/process/mechanical_design/tema_standard_guide.md](process/mechanical_design/tema_standard_guide.md) | TEMA shell and tube heat exchanger design standards |
| **Thermal-Hydraulic Design** | [docs/process/mechanical_design/thermal_hydraulic_design.md](process/mechanical_design/thermal_hydraulic_design.md) | Tube/shell HTC (Gnielinski, Kern, Bell-Delaware), overall U, pressure drops, LMTD correction, vibration screening, rating mode |
| **Two-Phase Heat Transfer** | [docs/process/mechanical_design/two_phase_heat_transfer.md](process/mechanical_design/two_phase_heat_transfer.md) | Shah condensation, Chen/Gungor-Winterton boiling, Friedel/MSH two-phase pressure drop, Ebert-Panchal fouling, incremental zone analysis, tube inserts |

### Appendix H: Cookbook (Quick Recipes)

| Document               | Path                                                                       | Description                                         |
| ---------------------- | -------------------------------------------------------------------------- | --------------------------------------------------- |
| **Cookbook Index**     | [docs/cookbook/index.md](cookbook/index.md)                                   | Quick copy-paste recipes for common tasks   |
| Thermodynamics Recipes | [docs/cookbook/thermodynamics-recipes.md](cookbook/thermodynamics-recipes.md) | Fluids, flash, properties, phase envelopes          |
| Process Recipes        | [docs/cookbook/process-recipes.md](cookbook/process-recipes.md)               | Separators, compressors, heat exchangers            |
| Pipeline Recipes       | [docs/cookbook/pipeline-recipes.md](cookbook/pipeline-recipes.md)             | Pressure drop, multiphase flow                      |
| **Adsorption Recipes** | [docs/cookbook/adsorption-recipes.md](cookbook/adsorption-recipes.md)         | **Adsorption bed simulation recipes and workflows** |

### Appendix I: Troubleshooting

| Document                  | Path                                                   | Description                          |
| ------------------------- | ------------------------------------------------------ | ------------------------------------ |
| **Troubleshooting Guide** | [docs/troubleshooting/index.md](troubleshooting/index.md) | Solutions to common problems |

## Index coverage and maintenance

This page is a curated navigation surface, not a hand-counted inventory. Repository CI builds the
search index from every publishable documentation source and reports the audited Markdown and
standalone HTML totals. Use the site search when a topic is not listed here.

The index is maintained by topic and source path. Entries do not carry date-sensitive "new"
badges; version history and merge dates remain available in Git.

---

## Navigation Tips

1. **Start Here**: If new to NeqSim, begin with [Quickstart Guides](quickstart/index.md) or [Getting Started](wiki/getting_started.md)
2. **Learning Path**: Follow the [Learning Paths](tutorials/learning-paths.md) for structured learning
3. **Quick Recipes**: Use the [Cookbook](cookbook/index.md) for copy-paste solutions
4. **By Task**: Use the chapter structure above to find relevant sections
5. **By Equipment**: See Part III, Chapters 13-20 for equipment-specific docs
6. **For Developers**: Jump to Part IX for contribution guidelines
7. **Problems?**: Check the [Troubleshooting Guide](troubleshooting/index.md)
8. **Process Serialization**: See [Chapter 23](simulation/process_serialization.md) for save/load

---

*Curated index entries are validated against repository source paths by CI.*

- [Safety Shutdown forward pump coastdown and evidence](wiki/water_hammer_implementation.md#safety-shutdown-forward-pump-coastdown):
  bounded actual-speed/forward-curve acoustic inlet; complete trip/slam remains unqualified.

- [Safety Shutdown ideal translating check valve and evidence](wiki/water_hammer_implementation.md#safety-shutdown-ideal-translating-check-valve):
  experimental signed jet/swept acoustic coupling, discrete energy, inelastic
  contact/refinement, local restart and explicit qualification limits.
