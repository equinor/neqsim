---
title: "NeqSim Requests for Comments"
description: "Architecture proposals and recorded decisions, with explicit status and qualification boundaries."
---

Follow the [NRC process](../development/rfc-process.md) and
[repository governance](../../GOVERNANCE.md). An accepting NRC pull request
records acceptance when merged into the default branch. Historical proposals
merged under the earlier process require an explicit reconciliation; their
original merges did not establish acceptance. NRC-4707 is accepted by the merge
of [reconciliation PR #6288](https://github.com/equinor/neqsim/pull/6288).
NRC-5372 is accepted on merge of its implementing pull request. Acceptance is
architectural agreement, not engineering-method qualification.

| Proposal | Recorded status | Scope |
| --- | --- | --- |
| [NRC-2899: Agentic compressor automation and native P&ID feedback](2899-agentic-compressor-automation.md) | PROPOSED | Native controls, fixed-step process execution, canonical feedback and separate engineering qualification |
| [NRC-2937: TP-flash state and process-consumer contracts](2937-tpflash-state-contracts.md) | PROPOSED | Shared fluid constraints, state ownership, compatibility adapters, hydrate and process consumers |
| [NRC-2998: Shared flow-rate unit registry](2998-flow-rate-unit-registry.md) | PROPOSED | Explicit physical bases and flow-rate conversion contracts |
| [NRC-3144: Default Pitzer parameter catalog](3144-default-pitzer-parameter-catalog.md) | PROPOSED | Qualified catalog selection and migration boundary |
| [NRC-3860: Source-term platform](3860-source-term-platform.md) | PROPOSED | Model-explicit release physics and safety-simulator exchange |
| [NRC-4707: Safety Shutdown conservative acoustic inventory](4707-conservative-acoustic-inventory.md) | ACCEPTED | Cell characteristics, physical balance diagnostics and checkpoint migration |
| [NRC-5372: Retire the legacy PropertyGenerator API](5372-property-generator-removal.md) | ACCEPTED | Major-version API removal, property mapping and migration gates |
| [NRC-5953: NeqSim 4.0 Java 17 library and MCP distribution](5953-java-17-core-and-mcp.md) | PROPOSED | Runtime boundaries, published artifacts and migration from Java 8 |
| [NRC-6836: Retire the legacy TP-flash Newton solver](6836-legacy-tpflash-removal.md) | ACCEPTED (on merge of implementing PR) | Major-version API retirement and migration to the public TP-flash entry point |
