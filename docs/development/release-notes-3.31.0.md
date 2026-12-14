---
title: "NeqSim 3.31.0 release and migration notes"
description: "Changes since 3.30.0, saved-model and API compatibility, CPA-MM migration, and publication requirements."
---

# NeqSim 3.31.0

**Status: prepared release candidate, not yet published.** This candidate builds
on master `daee661407ce963f5fa07fbb6cd0cac496ed1e88`, with 380 commits after
[v3.30.0](https://github.com/equinor/neqsim/releases/tag/v3.30.0), plus the
compatibility repairs in the release preparation.
[Compare the base and candidate](https://github.com/equinor/neqsim/compare/v3.30.0...daee661407ce963f5fa07fbb6cd0cac496ed1e88).

## Compatibility and migration

- For `Stream.getGCV` and `Stream.getWI`, pass metering and combustion temperatures in °C. Replace a pressure passed as the third argument with the intended combustion temperature. To obtain MJ/Sm³ across versions, request `volume` at a 15 °C metering reference and divide the J/m³ result by 1,000,000. See the [ISO 6976 migration guide](../standards/iso6976_calorific_values.md#stream-convenience-method-summary).

- The public and protected NeqSim binary API was compared with the published
  3.30.0 GitHub release JAR using japicmp. No binary incompatibilities were
  reported. This does not establish compatibility of every external integration.
- New graph and compact-chain entry points use `writeAndAssessGraph`,
  `createFromCompactChain` and `verifyCompactChain`, rather than overloads
  that made existing calls with untyped `null` ambiguous. The 3.30.0 signatures
  remain available.
- The previous serialization identifiers for four public interface class tokens
  are preserved. Code that inherits an unrelated field also named
  `serialVersionUID` may need to qualify that field.
- Historical 3.30.0 CPA-MM Java streams and `.neqsim` archives retain the
  legacy short-range selection and stored parameters. Hydrate pressure-flash
  diagnostic defaults and legacy adsorber separator geometry are restored.
  Tests also read historical sulfur-equipment and interface-class fixtures.
  These checks cover representative objects, not all saved models.
- Java object streams containing initialized EJML matrices are not interchangeable
  between the Java 8 and newer distributions: their EJML versions have incompatible
  serialization identifiers. The Java 8 CI jobs skip `SavedModel330CompatibilityTest`,
  so that class does not verify Java 8 saved-model compatibility. Evaluate
  `.neqsim` archives when exchanging models across distributions.
- CPA-MM association and volume-root changes can change results after
  reinitialization. A migrated fluid can retain older fitted parameters while a
  newly constructed fluid uses current defaults. Revalidate fluid results and
  calibration against the intended laboratory basis before use; see
  [electrolyte CPA-MM](../thermo/electrolyte_cpa_mm.md) and
  [#5349](https://github.com/equinor/neqsim/pull/5349).

## Highlights

- Explicit TP-flash solver entry points, CPA and electrolyte corrections,
  hydrate-boundary diagnostics, and PVTO bubble-point handling
  ([#5714](https://github.com/equinor/neqsim/pull/5714),
  [#5349](https://github.com/equinor/neqsim/pull/5349),
  [#5607](https://github.com/equinor/neqsim/pull/5607),
  [#5790](https://github.com/equinor/neqsim/pull/5790)).
- Flowline well groups, wellstream recombination, compositional line pack,
  and flowline and riser hydraulic improvements
  ([#5754](https://github.com/equinor/neqsim/pull/5754),
  [#5306](https://github.com/equinor/neqsim/pull/5306),
  [#5787](https://github.com/equinor/neqsim/pull/5787)).
- Sand-management screening, relief and flare network methods, and safety
  and dynamic-equipment capabilities
  ([#5605](https://github.com/equinor/neqsim/pull/5605),
  [#5441](https://github.com/equinor/neqsim/pull/5441),
  [#5756](https://github.com/equinor/neqsim/pull/5756)).
- DEXPI and editable process-diagram support, equipment sizing, and MCP
  workflow improvements
  ([#5391](https://github.com/equinor/neqsim/pull/5391),
  [#5750](https://github.com/equinor/neqsim/pull/5750)).

Capabilities and correlations have their own documented applicability and
qualification limits; inclusion in a release is not project-specific validation.

## Planned distributions

| Distribution | Version or expected asset | Runtime |
| --- | --- | --- |
| Core Maven artifact | `com.equinor.neqsim:neqsim:3.31.0` | Java 17+ |
| Core standalone library | `neqsim-3.31.0.jar` | Java 17+ |
| Java 8 artifact | `com.equinor.neqsim:neqsim:3.31.0-Java8` | Java 8+ |
| Java 8 standalone library | `neqsim-3.31.0-Java8.jar` | Java 8+ |
| MCP runner and checksum | `neqsim-mcp-server-3.31.0-runner.jar` and `.jar.sha256` | Java 21+ |

The MCP module keeps its separate `1.0.0-SNAPSHOT` identity and depends on
core 3.31.0. Python and plugin packages have separate releases.

The publishing wrapper is restored to Maven 3.9.16, qualified for previous
releases. The Java 8 profile still uses Sonatype central-publishing 0.11.0;
Maven 3.10.0 previously produced invalid local metadata in its publication
bundle ([#4318](https://github.com/equinor/neqsim/pull/4318)). Maven 3.10.1
has not been qualified for that release bundle.

## Before publication

Run the final-head Java 8 and Java 21 suites, model specifications, code-health,
documentation, security and MCP protocol checks. Verify representative saved
models and numerical results, both release bundles and the MCP runner checksum.
Independent domain review and release-owner approval remain required. Merging
the version PR initiates the existing draft-release workflow; publication is a
separate step.
