---
title: Public API and schema lifecycle
description: Compatibility, deprecation, and migration rules for NeqSim public contracts.
---

# Public API and schema lifecycle

NeqSim public contracts include Java and Python APIs, JSON schemas, DEXPI
representations, MCP tools, command-line interfaces, and persisted model or
engineering packages.

## Compatibility rules

- Additive optional fields and methods are permitted within a major contract
  version.
- Required fields, identifiers, enum meanings, and existing method behavior are
  not removed or redefined within a major version.
- Readers reject unknown major schema versions instead of interpreting them as
  the current contract.
- Writers emit one declared schema version and include an explicit schema URI.
- Deterministic artifacts retain stable ordering and content fingerprints.

## Unreleased contracts

Before classifying removal or replacement as a public breaking change, verify
that the contract has actually been released or explicitly committed to
external consumers. A source tree, Maven POM, configured publishing workflow,
or proposed API is not evidence that an artifact or contract has shipped.

An unimplemented or unpublished contract with no external commitment may be
changed before its first release without a major-version migration or NRC
solely for public-API compatibility. Record the release-provenance check in
the change. Other NRC triggers in `GOVERNANCE.md`, including material
cross-subsystem architecture, safety semantics, or qualification changes,
remain applicable.

## Deprecation

Deprecation requires documentation of the replacement and migration path. A
deprecated public contract remains supported through at least one subsequent
minor- or major-version release after the deprecation is announced. A
patch-version release does not satisfy this minimum. For the current NeqSim
release workflow, count the minor- or major-version release when it is published
using the version set in the POM. Removal is a separate breaking change and
must follow the rules below, including a new major contract version.

An LTS release does not by itself extend this minimum period. If the contract
has an explicit LTS support commitment, keep supporting it for that LTS line
until its published end-of-support date, unless a security or correctness issue
makes that unsafe.

## Breaking changes

A breaking change requires an accepted NRC, a new major contract version,
migration documentation, compatibility tests, and release notes. Where
practical, NeqSim should provide a reader or converter for the immediately
preceding major version.

## Qualification boundary

API stability says that integrations can rely on a contract. It does not say
that the underlying calculation is qualified for a particular project,
standard, operating range, or engineering decision.

## Legacy TP-flash solver migration

`SysNewtonRhapsonTPflashNew` was deprecated in NeqSim 3.24.0 following issue
[#4212](https://github.com/equinor/neqsim/issues/4212) and retained through the
subsequent published 3.25.0 minor release. It is removed on the NeqSim 4.0
major-version line under [NRC-6836](../rfcs/6836-legacy-tpflash-removal.md).

Direct callers must migrate to `ThermodynamicOperations.TPflash()`, which
keeps the supported phase-stability and equilibrium orchestration in control.
The production `TPflash` implementation continues to use
`SysNewtonRhapsonTPflash`. Do not substitute that low-level class directly:
the former solver uses logarithmic K-value variables and phase fraction,
whereas the active Newton solver uses Michelsen's u variables. Compare
equilibrium results and convergence for each representative fluid case after
migration.

Recompile applications against the new major release. A serialized object graph
containing the removed solver cannot be deserialized with the 4.0 library;
recreate the calculation from the original model inputs using the supported
public API. Normal model graphs that do not reference the removed class are
not affected by this removal. Keep historical distributions unchanged.

## Numerical backend migration

Replacing internal JAMA calculations with EJML does not retire public Matrix
signatures or serialized state. Follow the
[JAMA to EJML migration and dependency retirement guide](jama-ejml-migration.md)
before removing the dependency. Its release gates apply independently to each
deprecated public contract.

## Legacy Aspen IP.21 historian integration

`AspenIP21Database`, `OnlineSignal`, and the measurement-device methods that
exposed or configured the legacy signal (`getOnlineSignal()`, `setOnlineSignal(...)`,
`isOnlineSignal()`, `setIsOnlineSignal(...)`, `getOnlineValue()`) were deprecated in
NeqSim 3.25.0 (issue [#4186](https://github.com/equinor/neqsim/issues/4186)), first
published in 3.26.0, and are removed in 3.30.0 after the required minor-release
deprecation period. The legacy path used the removed `sun.jdbc.odbc` bridge driver and a
placeholder connection string, so no working integration is lost.

Move historian acquisition, authentication, tag mapping, sample quality and
freshness checks into the application integration layer using a supported client
for the chosen historian. For NeqSim condition analysis, pass the checked numeric
sample and engineering unit to
`MeasurementDeviceBaseClass.setOnlineMeasurementValue(double, String)` and read it
with `getOnlineMeasurementValue()`. Offline calculated measurements remain available
through `getMeasuredValue(...)`.

Compatibility notes for 3.30.0:

- `serialVersionUID` values of the measurement-device classes are unchanged. Serialized
  models whose `onlineSignal` field was `null` (every model that never called
  `setIsOnlineSignal`) still deserialize; the removed field is skipped. A stream that
  contains a non-null `OnlineSignal` instance fails with `ClassNotFoundException` and
  must be recreated from its model inputs.
- The `onlineSignal` key is no longer written to the native instrument configuration of
  P&ID engineering packages (`PidNativeControlSystem`). Packages exported earlier with
  `onlineSignal: false` still validate and apply; a package declaring `onlineSignal: true`
  is rejected because that state can no longer be represented.
- Custom `MeasurementDeviceInterface` implementations must drop their `getOnlineSignal()`
  and `isOnlineSignal()` overrides.
