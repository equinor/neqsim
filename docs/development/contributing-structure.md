---
title: Repository layout quick reference
description: Use this guide to place new files consistently across the repository.
---

# Repository layout quick reference

Use this guide to place new files consistently across the repository.

## Production code

* Java sources live under `neqsim-process/src/main/java` and follow the `neqsim` package root.
* Keep contributions inside the established functional modules:
  * `neqsim.thermo` – thermodynamic routines.
  * `neqsim.physicalproperties` – transport and thermophysical property models.
  * `neqsim.process` – unit operations, process models, and flowsheet orchestration.
  * `neqsim.chemicalreactions` – equilibrium and kinetic reactions.
  * `neqsim.statistics.parameterfitting` – parameter estimation tools.
* Shared helpers can go in `neqsim.util.*` when they are not domain-specific.
* Avoid inventing parallel hierarchies; extend the closest existing module instead.

## Tests

* Place JUnit tests in `neqsim-process/src/test/java`, mirroring the package of the code under test.
* Small fixtures and golden files belong in `neqsim-process/src/test/resources` within the same package path.
* Integration-style examples that demonstrate APIs should stay in `examples/` rather than under `neqsim-process/src/test/java`.

## Resources and data

* Runtime resources (configuration templates, lookup tables) belong in `neqsim-process/src/main/resources`.
* Test-only resources go in `neqsim-process/src/test/resources`.
* Larger datasets or notebooks should live in `data/` or `notebooks/` to keep the packaged library lean.
* Runnable samples and tutorial code belong in `examples/` and should avoid depending on internal test fixtures.
