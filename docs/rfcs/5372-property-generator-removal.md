---
title: "NRC-5372: Retire the legacy PropertyGenerator API"
description: "Proposed NeqSim 4.0 removal and migration path for the legacy PT property generator."
---

# NRC-5372: Retire the legacy PropertyGenerator API

- Status: ACCEPTED
- Owners: @EvenSol, @fannemel (shared Java utilities)
- Created: 2026-12-23
- Target release: 4.0
- Related work: [issue #5372](https://github.com/equinor/neqsim/issues/5372)
  and [deprecation PR #5383](https://github.com/equinor/neqsim/pull/5383)

## Context and problem

`neqsim.util.generator.PropertyGenerator` generates pressure-temperature (PT)
property series in a `HashMap<String, double[]>`. It overlaps with
`ThermodynamicOperations.propertyFlash`, but uses a different output schema.
Some legacy labels do not match their values: mixture Cp and Cv are labelled
J/molK but calculated in kJ/kgK; mixture viscosity is labelled kg/msec but
calculated in cP. Flash exceptions are skipped and may leave zeros, while
`getValue(String)` always returns zero.

The class and `calculate()` were deprecated in PR #5383. The deprecated class
is present in the published 3.31.0 release, published on 2026-12-11, and
3.32.0 is a subsequent published minor release. Its removal is still an
incompatible public Java API change: external consumers may exist even though
the current source tree has no production call sites.

## Decision

Remove `PropertyGenerator` on the 4.0 major release line. Recommend
`propertyFlash` for fixed-composition bulk PT sweeps,
and a direct TP flash followed by `SystemProperties` for a single point.
This proposal does not implement the removal. The separately reviewed
implementation must link to the accepted NRC and provide migration and release
notes before publication.

`propertyFlash` is not a drop-in replacement. Do not promise identical coverage
of all legacy phase-specific properties or silently reinterpret missing values.
If a needed property is unavailable or has different phase semantics, callers
must assess a direct flash and property getter separately.

## Public contracts affected

The class, constructor, `calculate()` and `getValue(String)` disappear from
the Java API. Source callers must migrate; existing binaries that reference the
class require recompilation and migration, or a supported prior release.
No replacement for `getValue(String)` is proposed: the old method returned a
constant, not a selected property.

The new path takes paired pressure values in bara and temperatures in K with
flash mode 1. Fixed compositions require `init(0)` before the sweep.
`CalculationResult.fluidProperties` is row-oriented and aligned with
`SystemProperties.getPropertyNames()`; `calculationError` must be checked for
each point before reading its row.

## Engineering and safety boundary

This is an API retirement and migration proposal, not a change to an EOS,
flash algorithm, model qualification, or an approval for engineering use.
Differences between direct TP flashes, bulk property-flash execution and
phase-specific results must be investigated for the fluids and operating
regions used by each consumer.

## Compatibility and migration

The implementation must publish an explicit legacy-key-to-column and unit
mapping, including the legacy Cp, Cv and viscosity label discrepancies.
For example, `propertyFlash` mixture molecular weight is in g/mol, Cp and Cv
are in J/molK, and viscosity is in Pa s. To reproduce the legacy numeric
values, divide molecular weight by 1000 for kg/mol, divide molar Cp or Cv by
molecular weight in g/mol for kJ/kgK, and multiply viscosity by 1000 for cP.
Only apply these conversions to successfully calculated rows.

Document missing and unavailable phase properties, absent-phase `NaN`
semantics, differing phase-property naming, and error handling. Maintain
access to historical releases for consumers that cannot migrate. Do not alter
the behavior of an already published release.

## Validation and qualification evidence

Before an implementation is merged:

1. Compare both APIs on identical fixed-composition fluids and multiple PT
   points, using explicit schema and unit mappings for common properties.
   Include representative phase behavior and document unsupported mappings.
2. Verify row ordering, units, absent phases and per-point error handling;
   never treat a failed result row as valid.
3. Build and test the implementation at its exact revision, validate the
   migration documentation and release notes, and confirm the resulting
   artifact no longer exposes the retired class.
4. Record any cases where `propertyFlash` does not reproduce the legacy
   calculation or where numerical behavior requires separate qualification.

These are migration checks, not independent validation of thermodynamic
accuracy across all fluid systems.

## Alternatives considered

- **Keep the deprecated API:** avoids an immediate binary break but retains
  inconsistent units, silent failures and a second schema.
- **Fix the legacy API:** preserves the class but changes behavior for existing
  callers and continues maintaining two interfaces.
- **Add a new bulk-property API:** may be needed for uncovered use cases, but
  should not be assumed necessary before the missing properties and semantics
  are established.

## Rollback strategy

Before publication, revert the implementation removal if migration or
compatibility evidence is insufficient. After publication, keep prior releases
available and advise affected consumers to pin a compatible version or migrate;
do not replace immutable published artifacts.

## Decision record

The proposal was merged in [#6284](https://github.com/equinor/neqsim/pull/6284)
under the prior process without recording acceptance. ACCEPTED by the merge of
[reconciliation PR #6288](https://github.com/equinor/neqsim/pull/6288); its
merge timestamp is the decision date. The removal is not implemented by this
decision. Independent implementation review, migration evidence and release
approval remain separate requirements.
