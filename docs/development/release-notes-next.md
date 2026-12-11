---
title: "Next NeqSim JAR release review"
description: "Proposed release review since NeqSim 3.30.0, including compatibility and publication gates."
---

# Next NeqSim JAR release review

**Status: draft for review; 3.31.0 proposed, publication not approved.** This
proposal covers the 381 commits from the published
[v3.30.0](https://github.com/equinor/neqsim/releases/tag/v3.30.0) through
`3d44fe92f0875172a37c91b378d16934a93571eb`.
The [complete comparison](https://github.com/equinor/neqsim/compare/v3.30.0...3d44fe92f0875172a37c91b378d16934a93571eb)
is the review scope; the highlights below are not a complete change log.

## Selected changes to review

- The PVTO exporter writes the bubble-point record when an explicit pressure
  grid is supplied ([#5790](https://github.com/equinor/neqsim/pull/5790)).
- Well-network calculations preserve the Beggs-Brill inlet temperature and
  report undetermined or unconverged results
  ([#5787](https://github.com/equinor/neqsim/pull/5787),
  [#5786](https://github.com/equinor/neqsim/pull/5786)).
- Aqueous NaCl brine viscosity and constrained CO2/brine flash behavior were
  updated ([#5751](https://github.com/equinor/neqsim/pull/5751),
  [#5796](https://github.com/equinor/neqsim/pull/5796)). Recheck affected
  numerical results against the applicable fluid and operating range.
- New capabilities include valve capacity reserve diagnostics
  ([#5735](https://github.com/equinor/neqsim/pull/5735)) and flocculant response
  modelling ([#5626](https://github.com/equinor/neqsim/pull/5626)).
- Public CEPCI constants changed: 2021 from 708.0 to 708.8, 2023 from 800.0 to
  797.9, 2024 from 820.0 to 797.0, and 2025 from 840.0 to 810.0. Recheck
  affected cost estimates. Java clients compiled against the old constant
  values may retain those inlined values until recompiled.

## Compatibility evidence

The published 3.30.0 JAR and a candidate JAR built from the snapshot above
were compared with japicmp 0.28.0 for `neqsim.*`. The binary incompatibility
check returned exit code 0; its report also flags serialized-field and
superclass changes that still require review.

A `MultiEffectEvaporator` serialized using the published 3.30.0 JAR loads in
the candidate, but its `getTotalHeatTransferArea()` changes from `0.0` to
`NaN` when no sizing basis is supplied. This result needs a compatibility
disposition; one object does not establish compatibility of other saved models.

## Release gates

Version **3.31.0** is proposed, not qualified. The additive capabilities above
are not proof that a minor release is compatible. Before changing the core revision:

1. Review the binary comparison findings, including the reported superclass
   changes, for source and behavioral compatibility.
2. Verify supported 3.30.0 serialized objects and model graphs load and retain
   their intended state in the candidate. Same-version round trips are not
   sufficient.
3. Review changed numerical behavior, public constant values and migration
   notes. Complete the change log against the full release comparison.
4. Apply the [API lifecycle policy](api-lifecycle.md) to any incompatible
   contract and obtain the required review before selecting a version.
5. After selecting a version, update the core revision consistently in both
   root POMs and the MCP POM; validate the standard, Java 8 and MCP artifacts,
   including the packaged MCP version contract.

This draft does not change a POM revision, create a release tag, or publish a
JAR. The normal release workflow creates a draft release after a version-changing
PR is merged; publication requires a separate authorized decision.
