---
title: "NeqSim 4.0.0-alpha.2 release and migration notes"
description: "NeqSim 4.0 alpha 2 updates, experimental ojAlgo backend, well-network and process capabilities, compatibility changes, and migration guidance."
---

**Pre-release, published 30 December 2026.** This update builds on
[NeqSim 4.0.0-alpha.1](https://github.com/equinor/neqsim/releases/tag/v4.0.0-alpha.1)
with experimental numerical-backend work, broader well and process workflows,
and extensive calculation corrections. See the
[complete change history](https://github.com/equinor/neqsim/compare/v4.0.0-alpha.1...v4.0.0-alpha.2).

## Highlights

- **Experimental numerical backend:** adds an opt-in ojAlgo linear-algebra
  backend and migrates selected Commons Math algebra callers. The backend is
  experimental; verify numerical behavior for each application before use
  ([#6287](https://github.com/equinor/neqsim/pull/6287),
  [#6289](https://github.com/equinor/neqsim/pull/6289)).
- **Well and reservoir-network workflows:** JSON well networks gain gas-lift
  and VFP table support, gas-lift curve generation, water cut and gas
  breakthrough for simple oil producers, and linear production allocation
  ([#6265](https://github.com/equinor/neqsim/pull/6265),
  [#6266](https://github.com/equinor/neqsim/pull/6266),
  [#6267](https://github.com/equinor/neqsim/pull/6267),
  [#6280](https://github.com/equinor/neqsim/pull/6280)).
- **Capacity and operating limits:** adds service-based capacity rating for
  sized plants and improves the reporting and enforcement of limits across
  process equipment, compressor operation, and optimization
  ([#6268](https://github.com/equinor/neqsim/pull/6268),
  [#6309](https://github.com/equinor/neqsim/pull/6309),
  [#6337](https://github.com/equinor/neqsim/pull/6337)).
- **Thermodynamics, PVT, and chemistry:** improves flash and phase behavior,
  adds PC-SAFT parameters and water-property handling, and corrects
  electrolyte, hydrate-inhibitor, corrosion, and scale calculations
  ([#6272](https://github.com/equinor/neqsim/pull/6272),
  [#6308](https://github.com/equinor/neqsim/pull/6308),
  [#6353](https://github.com/equinor/neqsim/pull/6353),
  [#6383](https://github.com/equinor/neqsim/pull/6383),
  [#6453](https://github.com/equinor/neqsim/pull/6453)).
- **Equipment and safety calculations:** corrects pump and compressor
  performance, heat-exchanger behavior, relief sizing, pipeline hydraulics,
  water hammer, and dynamic separator balances
  ([#6314](https://github.com/equinor/neqsim/pull/6314),
  [#6354](https://github.com/equinor/neqsim/pull/6354),
  [#6361](https://github.com/equinor/neqsim/pull/6361),
  [#6368](https://github.com/equinor/neqsim/pull/6368),
  [#6452](https://github.com/equinor/neqsim/pull/6452)).

## Compatibility and migration

- **`PropertyGenerator` has been removed** as part of the 4.0 API cleanup.
  Remove dependencies on this class before upgrading
  ([#6302](https://github.com/equinor/neqsim/pull/6302)).
- The ojAlgo backend is experimental and opt-in. Do not assume it produces
  numerically identical results to other backends without application-specific
  validation.
- This release contains many physical-model and numerical corrections.
  Revalidate calibrated fluids and representative process cases, especially
  where results inform operating limits, equipment sizing, safety assessments,
  or economics.

## Distributions

As in alpha.1, the core library is distributed for Java 17+ as a standalone
JAR and Maven artifact. The MCP runner requires Java 21+; an MCP server
container is also available. See the
[alpha.2 release page](https://github.com/equinor/neqsim/releases/tag/v4.0.0-alpha.2)
for download assets and checksums.
