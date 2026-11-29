---
title: "Batch flash with optional GPU acceleration (TornadoVM)"
description: "Where a NeqSim process simulation spends its CPU time, why a single flash cannot be offloaded to a GPU, and how to flash thousands of states in one call with CubicEosBatchFlash - on a GPU through TornadoVM when available, in ordinary Java otherwise."
keywords: "GPU, TornadoVM, OpenCL, batch flash, performance, speedup, SRK, Peng-Robinson, TPflash, fugacity, profiling"
---

`neqsim.thermo.util.accelerator.CubicEosBatchFlash` flashes many temperature-pressure points of an SRK or PR
fluid in one call. The numerical kernels are ordinary Java 8 code. When NeqSim is built with the optional
`tornadovm` Maven profile and [TornadoVM](https://www.tornadovm.org/) finds a GPU, the same kernels are compiled
to the GPU. In every other case they run as ordinary Java code, so the result is available on any machine.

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

## Why one flash cannot go to the GPU

The hot methods are called millions of times, each time with tiny data: a mixing-rule sum for 17 components is
289 multiply-adds. Starting a device kernel costs far more than that. Measured on the same machine
(TornadoVM 8.2.0, OpenCL CPU device, 2026-11-29), one offloaded mixing-rule sum against the same loop in Java:

| Components | TornadoVM, per call | Java, per call |
| --- | --- | --- |
| 17 | 730 µs | 0.12 µs |
| 100 | 690 µs | 5.2 µs |
| 1,000 | 2,470 µs | 742 µs |

Offloading `calcA`, `calcAi` or `molarVolume` call by call would make a process simulation thousands of times
slower. A GPU only helps when many independent states are evaluated in one kernel launch. That is what the
batch API provides, and it is where a process study has such work: property tables and phase maps over a
temperature-pressure grid, the cells of a discretised pipeline, Monte Carlo and sensitivity cases, and
screening of many feed compositions.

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

CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid); // GPU if available, otherwise Java
BatchFlashResult result = batch.flash(temperatureK, pressureBara);

double vapourFraction = result.getVapourFraction(0);
double heptaneInLiquid = result.getLiquidMoleFraction(0, 3);
String engine = result.getBackendName();
```

This example is the test `CubicEosBatchFlashTest.testDocumentationExample`.

Other entry points:

- `batch.flash(temperature, pressure, moleFractions)` takes one overall composition per point
  (`points * components` values; each block is normalised).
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

## Which engine runs

`BatchFlashBackends.getDefault()` chooses once per JVM:

| Situation | Engine |
| --- | --- |
| NeqSim built without the `tornadovm` profile, or TornadoVM not on the class path, or Java older than 21 | Java |
| TornadoVM present, but no GPU or accelerator device | Java |
| TornadoVM present with a GPU | TornadoVM, with Java as fallback |
| The device fails at run time (no double precision, out of memory, driver error) | Java from that call on |

The Java engine uses the calling thread for small batches and all cores (parallel streams) from 64 points.
The results do not depend on the number of threads. In automatic mode a batch below 1,024 points runs in Java even
when a GPU is present, because starting a device kernel costs about a millisecond.

| System property | Values | Meaning |
| --- | --- | --- |
| `neqsim.accelerator` | `auto` (default), `java`, `tornadovm` | `java` never uses TornadoVM; `tornadovm` also accepts an OpenCL CPU device |
| `neqsim.accelerator.allowCpuDevice` | `false` (default), `true` | let `auto` use an OpenCL CPU device when there is no GPU |
| `neqsim.accelerator.minPoints` | points, default 1024 (1 in `tornadovm` mode) | smallest batch that is sent to the device |
| `neqsim.accelerator.chunkSize` | points, default 131072 | largest number of points sent to the device in one execution |

A backend can also be passed explicitly: `new CubicEosBatchFlash(fluid, BatchFlashBackends.java())`.

## Building and running with TornadoVM

TornadoVM 8.2 is a set of ordinary Maven Central artifacts; no separate SDK is needed. It requires JDK 21 or
later and an OpenCL driver for the device (the GPU vendor driver).

```bash
./mvnw -Ptornadovm package -DskipTests
```

The profile compiles one extra class, `TornadoBatchFlashBackend` in `src/tornadovm/java`, with Java 21 bytecode.
All other NeqSim classes are unchanged, and the Java 8 build (`pomJava8.xml`) has no such profile. At run time
put `tornado-api`, `tornado-runtime`, `tornado-drivers-opencl` and their dependencies (group
`io.github.beehive-lab`, version `8.2.0-jdk21`) on the class path and start the JVM with:

```text
--enable-preview --add-modules ALL-SYSTEM --enable-native-access=ALL-UNNAMED
```

`--enable-preview` is needed on JDK 21 only, because TornadoVM uses the foreign-memory API that became final in
JDK 22. On JDK 22 or later build with `-Dtornadovm.version=8.2.0-jdk22plus` and leave the flag out.

On Linux also start the JVM with the signal-chaining library of the JDK preloaded:

```text
LD_PRELOAD=$JAVA_HOME/lib/libjsig.so java ...
```

An OpenCL driver may install its own signal handlers while it compiles a kernel. The PoCL CPU driver does: a
sequence of Java batch flashes followed by device flashes ended with a segmentation fault of the JVM in 5 of 6
runs without the library and in 0 of 6 runs with it (2026-11-29). The JVM uses these signals itself, and such a
crash cannot be caught by the Java fallback. The `tornadovm` profile sets the variable for the tests.

The first call for a new batch size compiles the kernel for the device (about 1 to 3 s in the measurement below).
Batch sizes are rounded up to a power of two, so repeated calls reuse the compiled kernel.

## Measured performance

`BatchFlashBenchmark` (in `src/test/java`, a program with a `main` method) flashes the 14-component SRK gas
condensate at random points in 250-400 K and 5-150 bara, where almost every point is two-phase. Median of five
runs after one warm-up run, 2026-11-29, 4 virtual cores (Intel Xeon 2.3 GHz, AVX-512), OpenJDK 21,
TornadoVM 8.2.0 on the PoCL 5.0 OpenCL **CPU** device. **The machine has no GPU, so GPU speed-up has not been
measured.**

Wall time of the flash in milliseconds, and speed-up relative to the ordinary flash loop:

| Points | Ordinary `TPflash` loop | Batch kernel, Java, 1 thread | Batch kernel, Java, 4 threads (fallback) | Batch kernel, TornadoVM on OpenCL CPU |
| --- | --- | --- | --- | --- |
| 1,000 | 145 | 31 (4.6x) | 13 (11.5x) | 56 (2.6x) |
| 10,000 | 1,489 | 316 (4.7x) | 95 (15.7x) | 210 (7.1x) |
| 100,000 | 14,187 | 3,355 (4.2x) | 797 (17.8x) | 1,782 (8.0x) |

The ordinary loop reuses one fluid object and calls `setTemperature`, `setPressure` and `TPflash` per point; for
100,000 points it was timed on the first 20,000 and scaled. Of the 100,000 points, 208 (0.2 %) were flagged as
not converged by the batch kernel; recalculating them with the ordinary flash is not included in the batch times.

Wall time of the single-phase fugacity kernel (`batch.fugacity`) in milliseconds:

| Points | Java, 1 thread | Java, 4 threads | TornadoVM on OpenCL CPU |
| --- | --- | --- | --- |
| 1,000 | 0.38 | 0.67 | 2.5 |
| 10,000 | 3.6 | 1.8 | 8.3 |
| 100,000 | 50.0 | 13.5 | 60.8 |

Reading the numbers:

- The batch kernel on one thread is 4.2 to 4.7 times faster than the ordinary flash loop for the same points,
  because it works on flat arrays without object allocation and does no property initialisation. It also
  calculates less: two phases only, no enthalpy or density.
- The Java fallback on four cores is 11.5 to 17.8 times faster than the ordinary flash loop.
- TornadoVM on a CPU through OpenCL is 2.2 to 4.3 times slower than the Java fallback on the same cores. An OpenCL
  CPU device is useful for testing the device code path, not for speed, which is why `auto` ignores CPU devices.

To measure on a machine with a GPU:

```text
java --enable-preview --add-modules ALL-SYSTEM --enable-native-access=ALL-UNNAMED \
  -cp <neqsim test classes, classes, dependencies and TornadoVM jars> \
  neqsim.thermo.util.accelerator.BatchFlashBenchmark 1000,10000,100000,1000000 result.json
```

## Use in the transient two-fluid pipe model

`TwoFluidPipe.setBatchThermodynamicsEnabled(true)` evaluates the periodic property update of all cells with
`flashWithProperties` instead of one cloned flash per cell. A profile of a 100-cell transient put 46 % of the run
in that update (flash 16 %, property initialisation and cloning 30 %) and 54 % in the two-fluid closures and
fluxes, which the option does not touch. Measured speed-up of the whole transient on 4 cores without a GPU: 1.35x
at 30 cells, 1.55 to 1.58x at 100 to 400 cells with the default update interval, and 4.0x at 100 cells with an
update every substep; the profiles equal those of the flash-per-cell run within 6e-9 relative. The conditions and
the full table are in the performance section of the [TwoFluidPipe model](../process/TWOFLUIDPIPE_MODEL.md).

## Extending the kernels

`CubicEosKernels` is compiled by TornadoVM from its bytecode, so its methods must stay within what a device can
run: primitive arrays and scalars, static methods, plain loops and `java.lang.Math`. No object allocation, no
exceptions, no logging, no recursion. Each point may only write its own slice of the output and work arrays.
`TornadoBatchFlashBackendTest` compares the device results with the Java results; it runs when NeqSim is built
with `-Ptornadovm` and an OpenCL device exists, and is skipped otherwise.

## Related

- [Flash Calculations Guide](flash_calculations_guide.md)
- [TwoFluidPipe model](../process/TWOFLUIDPIPE_MODEL.md)
- [Performance Tuning Guide](../development/performance_tuning.md)
- [Large steady-state process performance benchmark](../development/steady_state_performance_benchmark.md)
