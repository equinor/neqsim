---
title: "Dilute-water TPflash recovery benchmark"
description: "Frozen numerical and performance qualification for dry, trace, undersaturated, dilute-aqueous and three-phase TP flashes."
---


This benchmark advances [issue #4311](https://github.com/equinor/neqsim/issues/4311) under the
[TPflash roadmap](https://github.com/equinor/neqsim/issues/2937). It restores the frozen
eight-component workload that first exposed expensive rejected aqueous recovery at
`z_water = 1e-8`. It changes no production solver, stability rule, threshold or thermodynamic
parameter.

## Frozen families

| Family | Temperature (K) | Pressure (bara) | Water mole fraction | Expected role |
| --- | ---: | ---: | ---: | --- |
| `dry-gas` | 323.15 | 20.0 | 0 | Excluded dry control |
| `seed-floor` | 308.2 | 4.7 | 1e-12 | Existing seed-floor exclusion |
| `undersaturated` | 308.2 | 4.7 | 1e-8 | Original rejected-recovery workload |
| `dilute` | 308.2 | 4.7 | 0.007 | Material aqueous-minimum control |
| `three-phase` | 284.15 | 1.8 | 0.07767062724736153 | Gas-oil-aqueous control |

The four water-bearing cases use methane, ethane, propane, n-butane, n-pentane, n-heptane,
n-octane and water with classic SRK mixing. Hydrocarbon amounts are scaled from the original
three-phase feed so only the overall water fraction changes.

The JUnit qualification runs cold, unchanged repeat, nearby changed and independently constructed
changed states. Each endpoint must satisfy the shared repository gates for finite positive
properties, beta and phase-composition normalization, component inventory, fugacity equality,
total moles and total mass. The dilute and three-phase controls must retain an aqueous phase; the
dry, seed-floor and undersaturated controls must not create one.

## Matched performance protocol

Compile test utilities and build the test classpath:

```sh
./mvnw -q -DskipTests test-compile dependency:build-classpath \
  -Dmdep.outputFile=target/dilute-water-classpath
```

Run the complete benchmark on the frozen base and candidate using the same JDK, affinity, heap and
arguments. Alternate which version runs first in each independent pair:

```sh
java -Xbatch -Xms256m -Xmx768m -XX:+UseSerialGC \
  -cp "neqsim-process/target/test-classes:neqsim-process/target/classes:neqsim-thermo/target/test-classes:neqsim-thermo/target/classes:$(cat target/dilute-water-classpath)" \
  neqsim.thermodynamicoperations.flashops.DiluteWaterRecoveryBenchmark \
  results.json 128 7 1024
```

The output retains seven batches for complete cold, unchanged warm and alternating nearby-state
flashes. It reports elapsed time, current-thread CPU time, p95 latency and current-thread allocation
when supported. Construction, state changes and numerical snapshots are outside the timed interval.

Compare paired distributions and allocation counts, not one shared-host timing. A speed or allocation
claim is admissible only when every recorded endpoint has `validationPassed = true`, phase selection
is unchanged, and the result is reproducible across alternating independent JVM pairs. Do not use an
arbitrary water cutoff, skip a positive aqueous minimum, or relax material, fugacity or Gibbs gates
to obtain a performance result.

## Current evidence boundary

The original eight-component `z_water = 1e-8` workload now enters the existing exact EOS
water-fugacity screen instead of being skipped by a fixed `1e-6` dispatch cutoff. A focused
regression requires that this undersaturated case retain GAS+OIL, reject AQUEOUS, and perform zero
full-system clones and zero system Gibbs evaluations in the recovery screen. The `1e-12`
seed-floor family remains below the model-independent `20 * phaseFractionMinimumLimit` material
guard. This guard decides only whether an aqueous seed is materially possible; phase selection still
comes from exact fugacity, inventory, equilibrium and lower-Gibbs acceptance checks.

This numerical qualification does not establish master-versus-candidate timing parity. Until paired
alternating exact-head JVM results are committed and reviewed, no general speed or allocation
improvement is claimed.
