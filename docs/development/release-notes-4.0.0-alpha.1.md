---
title: "NeqSim 4.0.0-alpha.1 release and migration notes"
description: "First NeqSim 4.0 alpha release, Java runtime requirements, MCP distribution, process and thermodynamic updates, and migration guidance."
---

**Pre-release, published 22 December 2026.** This is the first 4.0.0 alpha,
following [NeqSim 3.32.0](https://github.com/equinor/neqsim/releases/tag/v3.32.0).
It establishes the Java 17 core and Java 21 MCP distribution boundary and
includes broad thermodynamic, process-simulation, and engineering-workflow
updates. See the [complete change history](https://github.com/equinor/neqsim/compare/v3.32.0...v4.0.0-alpha.1).

## Highlights

- **New release distributions:** a Java 17+ core library is available as a
  standalone JAR and Maven artifact. The MCP server is distributed separately
  for Java 21+ and as a container; its classes are not a separate Maven
  artifact ([#6161](https://github.com/equinor/neqsim/pull/6161),
  [#6224](https://github.com/equinor/neqsim/pull/6224)).
- **Thermodynamic and stream-result corrections:** updates include ISO 6976
  reference conditions and energy-basis reporting, water and electrolyte
  handling, and clearer standard-volume, stock-tank-oil, and aqueous-rate
  reporting ([#6115](https://github.com/equinor/neqsim/pull/6115),
  [#6119](https://github.com/equinor/neqsim/pull/6119),
  [#6188](https://github.com/equinor/neqsim/pull/6188)).
- **Process and engineering workflows:** JSON process models gain stronger
  input and result checks, timed valve actions, and support for dynamic
  preparation. The release also expands well, SURF, P&ID, and process-report
  workflows ([#6104](https://github.com/equinor/neqsim/pull/6104),
  [#6102](https://github.com/equinor/neqsim/pull/6102),
  [#6121](https://github.com/equinor/neqsim/pull/6121)).
- **MCP workflows:** MCP adds multi-area ProcessModel dynamics and further
  bounded engineering-study contracts, including HAZOP and flowsheet studies
  ([#6121](https://github.com/equinor/neqsim/pull/6121),
  [#6182](https://github.com/equinor/neqsim/pull/6182),
  [#6200](https://github.com/equinor/neqsim/pull/6200)).
- **Performance and model validation:** component and EOS interaction lookups
  are faster, with additional validation for process, field-development, and
  electrolyte workflows ([#6079](https://github.com/equinor/neqsim/pull/6079),
  [#6141](https://github.com/equinor/neqsim/pull/6141)).

## Compatibility and migration

- **Java 8 is no longer supported.** Compile and run the core library with
  Java 17 or newer; the MCP server requires Java 21 or newer
  ([#6225](https://github.com/equinor/neqsim/pull/6225)).
- The empty `FluidMech` marker is deprecated. Migrate integrations away from
  depending on that marker before a future removal
  ([#6076](https://github.com/equinor/neqsim/pull/6076)).
- This alpha includes numerical and physical-model corrections. Re-run
  representative cases and compare phase behavior, balances, and equipment
  results against the intended basis before adopting updated results.

## Distributions

The release includes a shaded standalone core JAR and Maven artifact for
Java 17+, plus an MCP runner JAR for Java 21+ and an MCP server container.
See the [alpha.1 release page](https://github.com/equinor/neqsim/releases/tag/v4.0.0-alpha.1)
for download assets and checksums.
