---
title: "Batch flash of many states in one call"
description: "Where a NeqSim process simulation spends its CPU time, and how to flash thousands of temperature-pressure states of an SRK or PR fluid in one call with CubicEosBatchFlash, including measured speed-up and the evaluation of GPU offload."
keywords: "batch flash, performance, speedup, SRK, Peng-Robinson, TPflash, fugacity, profiling, two-fluid pipe, GPU"
---

`neqsim.thermo.util.accelerator.CubicEosBatchFlash` flashes many temperature-pressure points of an SRK or PR
fluid in one call. The numerical kernels are ordinary Java 8 code on flat arrays, without fluid objects per
state, and large batches are spread over all cores.

## Where the time goes in a process simulation

A Java Flight Recorder profile of a typical offshore process (17-component SRK well stream with water,
three-stage separation, recompression with two recycles, export compression and a 40-segment
`PipeBeggsAndBrills` export line; 150 solves with changed feed conditions; 5,734 samples; 2026-11-29) gave these
self-time shares:

| Method | Share of samples | What it does |
| --- | --- | --- |
| `PhaseEos.molarVolume` | 18.2 % | iterative volume root of the cubic EOS |
| `PhaseEos.calcAiT` (`ClassicSRK.calcAiT`) | 15.6 % | temperature derivative of the mixing-rule sums |
| `ClassicSRK.calcAi` | 9.8 % | composition derivative of the mixing-rule sum |
| `ThreadLocal` lookup in `Component.init` | 8.1 % | warm-start flag read once per component |
| `ClassicSRK.getkij` and `calcA` | 10.6 % | binary interaction lookup and mixing-rule double sum |
| `Phase.clone` | 3.8 % | copying fluids between unit operations |

Counted with their callers, `PhaseEos.init` is on the stack in 63.5 % of the samples. The CPU time is therefore
in the cubic-EOS kernel: mixing-rule sums over all component pairs, the volume root and the fugacity
coefficients. These are sampled stack shares including JIT warm-up, not exact CPU-time fractions.

## Why a batch, and not a faster single flash

The hot methods are called millions of times, each time with tiny data: a mixing-rule sum for 17 components is
289 multiply-adds and takes about 0.12 µs. What costs time around them is the per-state object work: cloning the
fluid, initialising every property and walking the component objects. A batch API removes that work when many
independent states are evaluated together, and it is where a process study has such work: property tables and
phase maps over a temperature-pressure grid, the cells of a discretised pipeline, Monte Carlo and sensitivity
cases, and screening of many feed compositions.

## Usage

```java
SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
fluid.addComponent("methane", 0.80);
fluid.addComponent("ethane", 0.08);
fluid.addComponent("propane", 0.05);
fluid.addComponent("n-heptane", 0.07);
fluid.setMixingRule(2);

// 10 000 temperature-pressure points of the same fluid
int points = 10000;
double[] temperatureK = new double[points];
double[] pressureBara = new double[points];
for (int i = 0; i < points; i++) {
  temperatureK[i] = 250.0 + 150.0 * (i % 100) / 99.0;
  pressureBara[i] = 5.0 + 145.0 * (i / 100) / 99.0;
}

CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid);
BatchFlashResult result = batch.flash(temperatureK, pressureBara);

double vapourFraction = result.getVapourFraction(0);
double heptaneInLiquid = result.getLiquidMoleFraction(0, 3);
String engine = result.getBackendName();
```

This example is the test `CubicEosBatchFlashTest.testDocumentationExample`.

Other entry points:

- `batch.flash(temperature, pressure, moleFractions)` takes one overall composition per point
  (`points * components` values; each nonnegative, finite block with a positive finite sum is normalised).
  A negative, non-finite or all-zero block receives `STATUS_INVALID_INPUT` rather than a clipped composition
  or a rigorous fallback; other points are still calculated.
- `batch.fugacity(temperature, pressure, CubicEosKernels.ROOT_STABLE)` returns compressibility factors and
  fugacity coefficients of the fluid composition as a single phase (`ROOT_VAPOUR`, `ROOT_LIQUID` or the root
  with the lowest Gibbs energy).
- `batch.flashWithProperties(temperature, pressure)` also returns the properties of the liquid and the vapour
  phase: mass density with volume translation, specific enthalpy, speed of sound, molar mass, Cp and Cv. Read
  them with `result.getLiquidProperty(point, CubicEosKernels.PROP_DENSITY)` and `getVapourProperty(...)`
  (`PROP_ENTHALPY`, `PROP_SOUND_SPEED`, `PROP_MOLAR_MASS`, `PROP_CP`, `PROP_CV`). They are the values the NeqSim
  phase objects give after `TPflash()` and `initProperties()`. Transport properties are not included.
- `CubicEosBatchFlash.isSupported(fluid)` tells whether the fluid can be used.

Every point has a status: `CubicEosKernels.STATUS_SINGLE_PHASE`, `STATUS_TWO_PHASE`, `STATUS_NOT_CONVERGED` or
`STATUS_INVALID_INPUT`. For a single-phase point the vapour fraction is 1 for a vapour and 0 for a liquid, using
the same volume criterion as `PhaseEos`.

The Java kernel checks every candidate two-phase split. Each phase must sum to one within
$10^{-12}$, each component balance must close within $10^{-10}$ mole fraction, and the
maximum liquid–vapour log-fugacity difference for components present in the feed must be
at most $10^{-8}$. The split must also have lower Gibbs energy than the most stable
homogeneous feed root. A split that fails these checks follows the same pointwise
rigorous fallback as an iteration failure. Disabling fallback exposes `STATUS_NOT_CONVERGED`.

## What is calculated, and what is not

The batch kernel solves vapour-liquid equilibrium with the model of the fluid it is created from:

- SRK or PR (`SystemSrkEos`, `SystemPrEos`) with the classic mixing rule (number 2) and the standard alpha
  function. Component constants, alpha slopes and binary interaction parameters are copied from the fluid.
- Each point runs a vapour-like and a liquid-like tangent-plane stability trial and, when the feed is unstable,
  successive substitution on the K-values with dominant-eigenvalue acceleration.
- Compressibility factors are the EOS values without volume translation.

Not covered: CPA and electrolyte models, Huron-Vidal and Wong-Sandler mixing rules, temperature-dependent
interaction parameters, other alpha functions, an aqueous or second liquid phase, solids and hydrates.
The constructor rejects other models with an `UnsupportedOperationException`; `CubicEosBatchModel.unsupportedReason`
gives the reason. A fluid with water is accepted when it uses SRK or PR with the classic mixing rule, but only two
phases are calculated; use the ordinary flash with multiphase check when a free water phase matters.

Close to the critical point successive substitution converges slowly. Points that reach an iteration limit get
`STATUS_NOT_CONVERGED` and are recalculated with the ordinary NeqSim flash (`setRigorousFallback(true)`, the
default). `result.getNumberOfRigorousPoints()` tells how many.

## Agreement with the ordinary flash

Measured 2026-11-29 on a 14-component gas condensate (N2, CO2, C1 to nC10), 40 x 40 grid over 150-540 K and
1-294 bara, which deliberately crosses the critical region:

| | SRK | PR |
| --- | --- | --- |
| Points where both find two phases | 594 | 556 |
| Largest difference in vapour fraction | 8.3e-8 | 1.2e-6 |
| Largest difference in a phase mole fraction | 3.0e-8 | 1.4e-7 |
| Converged batch points with another phase count | 0 | 0 |
| Points handed to the ordinary flash (not converged) | 21 (1.3 %) | 14 (0.9 %) |

The phase properties of `flashWithProperties` were compared with the NeqSim phase objects after `TPflash()` and
`initProperties()` on a 25 x 25 grid (200-440 K, 2-194 bara; 617 SRK and 619 PR points with the same phase count):
density, enthalpy, speed of sound, molar mass, Cp and Cv agree within 3.4e-8 relative for SRK and 5.4e-9 for PR.

On another grid one near-critical SRK point (320 K, 218.7 bara) came out two-phase in the batch kernel and
single-phase in the ordinary flash. The two-phase result has the lower Gibbs energy (by 1.9e-5 RT per mole) and
closes the material balance, so the batch result is the stable one there. The tests accept such a difference only
when the batch split has the lower Gibbs energy.

## Threads

`new CubicEosBatchFlash(fluid)` uses `JavaBatchFlashBackend`: the calling thread for batches below 64 points and
all cores (parallel streams) from 64 points. The points are independent, so the results do not depend on the
number of threads. `new CubicEosBatchFlash(fluid, new JavaBatchFlashBackend(Integer.MAX_VALUE))` keeps all work
on the calling thread. `result.getBackendName()` tells which variant ran.

## Measured performance

`BatchFlashBenchmark` (in `src/test/java`, a program with a `main` method) flashes the 14-component SRK gas
condensate at random points in 250-400 K and 5-150 bara, where almost every point is two-phase. Median of five
runs after one warm-up run, 2026-11-29, 4 virtual cores (Intel Xeon 2.3 GHz, AVX-512), OpenJDK 21.

Wall time of the flash in milliseconds, and speed-up relative to the ordinary flash loop:

| Points | Ordinary `TPflash` loop | Batch kernel, 1 thread | Batch kernel, 4 threads |
| --- | --- | --- | --- |
| 1,000 | 145 | 31 (4.6x) | 13 (11.5x) |
| 10,000 | 1,489 | 316 (4.7x) | 95 (15.7x) |
| 100,000 | 14,187 | 3,355 (4.2x) | 797 (17.8x) |

The ordinary loop reuses one fluid object and calls `setTemperature`, `setPressure` and `TPflash` per point; for
100,000 points it was timed on the first 20,000 and scaled. Of the 100,000 points, 208 (0.2 %) were flagged as
not converged by the batch kernel; recalculating them with the ordinary flash is not included in the batch times.

With the equilibrium acceptance checks enabled, a separate 10,000-point run of the same
seeded benchmark on Java 21.0.9 with four available processors gave the following medians
over five timed runs. All 15 points sent to the ordinary flash returned a result.

| Calculation | Elapsed time (ms) |
| --- | ---: |
| Ordinary TP flash, all 10,000 points | 1,849 |
| Four-thread batch kernel, before fallback | 160 |
| Four-thread complete batch, including 15 rigorous recalculations | 182 |

Wall time of the single-phase fugacity kernel (`batch.fugacity`) in milliseconds:

| Points | 1 thread | 4 threads |
| --- | --- | --- |
| 1,000 | 0.38 | 0.67 |
| 10,000 | 3.6 | 1.8 |
| 100,000 | 50.0 | 13.5 |

Reading the numbers:

- The batch kernel on one thread is 4.2 to 4.7 times faster than the ordinary flash loop for the same points,
  because it works on flat arrays without object allocation and does no property initialisation. It also
  calculates less: two phases only, and no properties unless `flashWithProperties` is used.
- On four cores it is 11.5 to 17.8 times faster than the ordinary flash loop.

To repeat the measurement:

```text
java -cp <neqsim test classes, classes and dependencies> \
  neqsim.thermo.util.accelerator.BatchFlashBenchmark 1000,10000,100000 result.json
```

## Use in the transient two-fluid pipe model

`TwoFluidPipe.setBatchThermodynamicsEnabled(true)` evaluates the periodic property update of all cells with
`flashWithProperties` instead of one cloned flash per cell. A profile of a 100-cell transient put 46 % of the run
in that update (flash 16 %, property initialisation and cloning 30 %) and 54 % in the two-fluid closures and
fluxes, which the option does not touch. Measured speed-up of the whole transient on 4 cores: 1.35x
at 30 cells, 1.55 to 1.58x at 100 to 400 cells with the default update interval, and 4.0x at 100 cells with an
update every substep; the profiles equal those of the flash-per-cell run within 6e-9 relative. The conditions and
the full table are in the performance section of the [TwoFluidPipe model](../process/TWOFLUIDPIPE_MODEL.md).

## Pressure-enthalpy flash on the kernels

`CubicEosEnthalpyFlash` finds the temperature at which the equilibrium mixture has a given specific enthalpy at a
given pressure. It iterates on temperature with a bracketed secant method, each iteration being one
`flashWithProperties` of a single point, and returns a temperature, not a fluid:

```java
CubicEosEnthalpyFlash flash = new CubicEosEnthalpyFlash(fluid); // SRK/PR, mixing rule 2, hydrocarbons and inerts
if (flash.solve(pressureBara, specificEnthalpyJPerKg, startTemperatureK, moleFractions)) {
  double temperature = flash.getTemperature();
} else {
  String reason = flash.getFailureReason(); // use the ordinary PHflash
}
```

Measured 2026-11-29 on a 9-component gas condensate (N2, CO2, C1 to nC10), 14 x 12 grid over 200-460 K and
2-200 bara with the start temperature 25 K off: for SRK 162 of 168 points and for PR 161 of 168 were solved and
agree with the temperature of the ordinary flash state within 7e-9 K. The other 6 and 7
points, in the near-critical region where the kernel flash does not converge, are declined with a reason; the
solver does not return an unverified temperature. The test is `CubicEosEnthalpyFlashTest`.

The transient `ThrottlingValve` uses it when `setFastEnthalpyFlashEnabled(true)` is set, see
[valves](../process/equipment/valves.md#fast-enthalpy-flash-in-transient-runs): 1.32x on a dynamic process with
three valves, with the outlet state still produced and checked by the ordinary flash.

## GPU offload: evaluated, not included

The same kernels were run on an OpenCL device through TornadoVM 8.2.0 (2026-11-29) before the batch API was
settled. That backend is not part of NeqSim. The findings, for anyone who takes it up again:

- One device launch costs about 0.7 ms. A mixing-rule sum for 17 components took 730 µs offloaded against 0.12 µs
  in Java, and 2,470 µs against 742 µs for 1,000 components. Offloading the hot methods call by call is therefore
  thousands of times slower; only a batch of many states per launch can pay off.
- The batch kernels compile unchanged for a device, because they use only primitive arrays, static methods,
  plain loops and `java.lang.Math`, and the device results equalled the Java results (vapour fraction within
  1e-7).
- No GPU was available, so GPU speed-up was never measured. On an OpenCL CPU device (PoCL 5.0, same 4 cores) the
  flash took 56, 210 and 1,782 ms for 1,000, 10,000 and 100,000 points, which is 2.2 to 4.3 times slower than the
  Java threads in the table above. A 100-cell two-fluid pipe update ran at 0.64 times the Java speed.
- TornadoVM 8.2 needs JDK 21 or later, while NeqSim is built for Java 8 and 17.
- The PoCL driver replaces the JVM signal handlers while it compiles a kernel. Java batch flashes followed by
  device flashes ended with a segmentation fault of the JVM in 5 of 6 runs; with
  `LD_PRELOAD=$JAVA_HOME/lib/libjsig.so` in 0 of 6.

## Extending the kernels

Keep `CubicEosKernels` to primitive arrays and scalars, static methods, plain loops and `java.lang.Math`: no
object allocation, no exceptions, no logging, no recursion. Each point may only write its own slice of the output
and work arrays, because the points of a batch are evaluated on several threads.

## Related

- [Flash Calculations Guide](flash_calculations_guide.md)
- [TwoFluidPipe model](../process/TWOFLUIDPIPE_MODEL.md)
- [Performance Tuning Guide](../development/performance_tuning.md)
- [Large steady-state process performance benchmark](../development/steady_state_performance_benchmark.md)
