---
title: Integration Guides
description: Documentation for integrating NeqSim with external systems and platforms.
---


Documentation for integrating NeqSim with external systems and platforms.

---

## Overview

This folder contains guides for integrating NeqSim with machine learning platforms, model predictive control systems, real-time data systems, and P&ID tools.

---

## Documentation Index

### Machine Learning and AI

| Document | Description |
|----------|-------------|
| [agents_and_skills_setup.md](agents_and_skills_setup) | **Start here — install the `neqsim` CLI and agents/skills into VS Code; link to private enterprise setup** |
| [ai_validation_framework.md](ai_validation_framework) | **AI-friendly validation framework with structured error handling** |
| [ai_platform_integration.md](ai_platform_integration) | AI platform integration guide |
| [ml_integration.md](ml_integration) | Machine learning integration |
| [ai_agentic_programming_intro.md](ai_agentic_programming_intro) | **Introduction to agentic engineering with NeqSim — concepts, architecture, getting started** |
| [ai_agents_reference.md](ai_agents_reference) | **Complete catalog of all 16 AI agents and 14 skills** |
| [ai_workflow_examples.md](ai_workflow_examples) | **Step-by-step walkthroughs of agent-driven engineering workflows** |
| [skills_guide.md](skills_guide) | **Creating, using, and managing skills — core, community, and local private** |
| [paperlab_vscode_install.md](paperlab_vscode_install) | **PaperLab CLI commands and VS Code Chat install flow** |
| [agentic_capability_rating.md](agentic_capability_rating) | **Dimensional capability rating for NeqSim's agentic process simulation stack** |

### Control Systems

| Document | Description |
|----------|-------------|
| [mpc_integration.md](mpc_integration) | Model Predictive Control integration |
| [neqsim_industrial_mpc_integration.md](neqsim_industrial_mpc_integration) | Industrial MPC integration |

### Real-Time Systems

| Document | Description |
|----------|-------------|
| [REAL_TIME_INTEGRATION_GUIDE.md](REAL_TIME_INTEGRATION_GUIDE) | Real-time systems integration |
| [QRA_INTEGRATION_GUIDE.md](QRA_INTEGRATION_GUIDE) | Quantitative Risk Assessment integration |

### Data Historians and Analytics Platforms

| Document | Description |
|----------|-------------|
| [seeq_datalab.md](seeq_datalab) | **Using NeqSim in Seeq Data Lab — JDK setup, NeqSim install, pulling signals with SPy, running calculations on plant data, and pushing results back** |

### Web API and Online Simulation

| Document | Description |
|----------|-------------|
| [web_api_json_process_builder.md](web_api_json_process_builder) | **JSON Process Builder, structured error responses, stream wiring API, and session management for online simulators** |

### MCP / Model Context Protocol

| Document | Description |
|----------|-------------|
| [mcp_getting_started.md](mcp_getting_started) | **Getting Started — 5-minute guide to connecting any LLM to NeqSim via MCP** |
| [mcp_neqsim_core_layer.md](mcp_neqsim_core_layer) | **MCP core layer — FlashRunner, ProcessRunner, Validator, ComponentQuery, typed models, example/schema catalogs** |
| [mcp_server_guide.md](mcp_server_guide) | **NeqSim MCP Server — Quarkus-based server for VS Code Copilot, Claude Desktop, and other LLM clients** |
| [mcp_agentic_workflow_improvements.md](mcp_agentic_workflow_improvements) | **Agentic MCP improvements — standard response contracts, all-tool schema/example coverage, setup templates, process JSON contracts, benchmark trust, lifecycle metadata, safety gates, and coverage tests** |

### P&ID and Design

| Document | Description |
|----------|-------------|
| [dexpi-reader.md](dexpi-reader) | **DEXPI P&ID import/export with P&ID shapes (not verified against ISO 10628-2), auto-layout, instruments, mechanical design data, configurable visualization, and round-trip support** |
| [dexpi-pid-current-master-audit.md](dexpi-pid-current-master-audit) | **Current-source DEXPI/P&ID inventory, #2443 reconciliation, executable baseline, qualification boundaries, and #2899 criterion traceability** |
| [dexpi-reference-cases.md](dexpi-reference-cases) | **Synthetic public simple, branched, and multi-area DEXPI/P&ID regression cases and qualification boundaries** |
| [dexpi-physics-bridge-evaluation.md](dexpi-physics-bridge-evaluation) | **Executed evaluation of simulation-to-DEXPI and DEXPI-to-simulation fidelity, pyDEXPI cross-checks, round-trip fixes, and prioritised roadmap** |
| [engineering-diagram-delivery.md](engineering-diagram-delivery) | **Fail-closed publication and independent intake assessment of controlled semantic JSON, DEXPI, native SVG/PDF, hashes, and review-required diagnostics** |
| [engineering-diagram-performance.md](engineering-diagram-performance) | **Deterministic DEXPI package, native rendering, and revision-impact regression evidence with conservative CI budgets** |
| [engineering-diagram-document-model.md](engineering-diagram-document-model) | **Immutable controlled drawings and sheets with stable identities, paired off-page references, revision metadata, and proposal boundaries** |
| [dexpi-engineering-generation.md](dexpi-engineering-generation) | **Standards-based engineering compiler with a canonical graph, design-case envelopes, revision impact, coordinated equipment/line/instrument/valve/SIF/relief/evidence registers, installed relief and disposal screening, enhanced SIF/PFD/PFH, dynamic shutdown evidence, validation, integrity hashes, and ProcessModel support** |
| [cfihos-20-engineering-handover.md](cfihos-20-engineering-handover) | **Controlled CFIHOS 2.0 staging handover with verified project RDL mappings, deterministic CSV/JSON packages, gap registers, and fail-closed Principal-transformation readiness** |
| [process-to-engineering-workflow.md](process-to-engineering-workflow) | **End-to-end implementation guide from ProcessSystem/ProcessModel through design cases, calculation DAGs, approvals, validated registers, DEXPI P&IDs, automation studies, and revision-controlled engineering handoff** |
| [engineering-simulator-foundations.md](engineering-simulator-foundations) | **Deterministic isolated design cases, typed calculation provenance and uncertainty, coupled PSV/blowdown/flare envelopes, and dynamic control/SIS response testing** |
| [process-to-engineering-simulator.md](process-to-engineering-simulator) | **Closed-loop process cases, equipment/piping/valve/instrument/safety/material/mechanical design, convergence, and designed-process DEXPI handoff** |
| [complete-offshore-process-engineering-study.md](complete-offshore-process-engineering-study) | **Full `comparesimulations` offshore oil-and-gas train: published benchmark, seven-case design loop, every discipline calculation, coordinated DEXPI package, results, and fail-closed readiness gaps** |

---

### Multiphase Flow Simulators

| Document | Description |
|----------|-------------|
| [OpenFOAM property tables](openfoam_property_tables) | Native pressure-temperature dictionaries for single fluids and fixed-composition gas, oil and aqueous phases in OpenFOAM Foundation 13, and constant VOF properties for the OpenCFD and Foundation releases |
| [olga_pvt_table_generation.md](olga_pvt_table_generation) | **Export any NeqSim fluid as an OLGA `.tab` PVT table and hydrate equilibrium curve - two-phase and three-phase generators, explicit and envelope-refined grids, standard-state insertion, produced water, salinity, IAPWS reference water properties, monotonic absent-phase fill, quality report and Markdown table report, hydrate curve export, and how to validate output by running it in OLGA** |

---

## Related Documentation

- [Process Package](../process/) - Process simulation
- [Simulation Guides](../simulation/) - Advanced simulation
- [PFD Diagram Export](../process/processmodel/diagram_export) - Professional diagram generation
