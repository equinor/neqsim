---
title: "NRC-6836: Retire the legacy TP-flash Newton solver"
description: "NeqSim 4.0 removal of an unused public solver and migration to the supported TP-flash API."
---

# NRC-6836: Retire the legacy TP-flash Newton solver

- Status: ACCEPTED (effective only when the accepting pull request merges)
- Owners: @EvenSol (thermodynamics and physical properties)
- Created: 2027-01-01
- Target release: 4.0.0
- Related work: [#6836](https://github.com/equinor/neqsim/issues/6836),
  [#4212](https://github.com/equinor/neqsim/issues/4212) and
  [deprecation PR #4294](https://github.com/equinor/neqsim/pull/4294)

## Context and problem

The public `SysNewtonRhapsonTPflashNew` is a legacy Newton solver formerly
using JAMA and subsequently migrated to EJML. It is not used by production
NeqSim code. The normal two-phase flash uses `SysNewtonRhapsonTPflash`.

The deprecated class is present at the published
[v3.24.0](https://github.com/equinor/neqsim/releases/tag/v3.24.0)
and [v3.25.0](https://github.com/equinor/neqsim/releases/tag/v3.25.0)
tags (published 11 and 13 October 2026, respectively).
The latter is a subsequent published minor release. Both have downloadable
core artifacts and the tagged source contains the deprecation and migration
notice. Published 3.26.0 retained the class as well. No separate LTS support
commitment for this class was identified in repository policy or documentation;
published historical distributions are not modified.

## Decision

Remove the class on the 4.0 major line and recommend
`ThermodynamicOperations.TPflash()`. Neither the supported production
solver nor its selection, equations or tolerances change.

## Public contracts affected

Direct Java and Python callers of the removed class must migrate. Existing
binaries require migration and recompilation. Old serialized instances and
object graphs containing this class cannot be deserialized using the new
major release. Preserve historical release artifacts for consumers unable to
migrate immediately. The Python binding's generated stubs must reflect the
new core artifact when its version is updated.

## Engineering and safety boundary

This is a public API retirement, not a change to the production flash
method, EOS, qualification or engineering-use approval.

## Compatibility and migration

Construct or restore the fluid system from its model inputs, then run
`ThermodynamicOperations.TPflash()`. This public entry point owns phase
stability and equilibrium orchestration. The legacy solver iterated on
logarithmic K-values and beta; the supported low-level solver uses
Michelsen's u variables. Their intermediate states are not interchangeable.
Direct users must revalidate convergence and equilibrium results on their
fluids and recreate serialized legacy solver instances from their model inputs.

## Validation and qualification evidence

Before merge, obtain independent review and pass the focused supported
TP-flash and Newton solver regressions, build and repository quality gates.
Keep the legacy medium-gas fixture as a public-API equilibrium, component
balance and repeatability regression. Remove only tests specific to the
retired implementation; retain independent numerical-backend benchmarks.
Confirm no remaining production callers and no removed class in the artifact.
Record actual test and review evidence in the accepting pull request.

## Alternatives considered

- Retain the deprecated class indefinitely: preserves direct callers but
  duplicates maintenance for an unused production path.
- Redirect its methods: rejected because the low-level Newton state and
  method semantics differ and cannot be transparently substituted.

## Rollback strategy

Before release, revert the removal if the compatibility or review gates
fail. After release, advise consumers to pin a compatible prior release or
migrate; never rewrite published artifacts.

## Decision record

Proposed for acceptance with the implementing pull request for
[#6836](https://github.com/equinor/neqsim/issues/6836). Acceptance takes effect
on merge after the required independent approvals; the PR review history
records reviewers. Acceptance is not release authorization.
