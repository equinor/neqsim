---
title: Sand from well screens to plant piping
description: Route a size-resolved sand feed through connected two-fluid pipe segments and compare deposition and pickup scenarios.
---

# Sand from well screens to plant piping

A converged `TwoFluidPipe` exposes `createSandTransportStudy(depositionVelocity, pickupVelocity, exchangeTime)`.
Use one study per grain class and pipe, after running the normal streams and equipment in a `ProcessSystem`.
Inputs are in-situ liquid speeds in m/s and a time scale in seconds. Each study starts clean.
The analysis reads the solved hydraulic profile and has its own clock. Running a process or reading a result
does not advance sand. Re-run the original process at the next rate before advancing another stage.
The ordinary pipe has no sand bookkeeping cost unless the study is requested.

## Plant piping and completions

1. Identify each actual flow path and line tag from the P&ID or piping isometric. Supply **internal** diameter,
   length, elevation and orientation, active lineup, rates and local pressure/temperature.
   Model each diameter change or parallel path explicitly. A diameter change between axial cells in separate
   pipes does not resolve solids recirculation inside the fitting.
2. Use measured downstream kg/s by grain class where available. Alternatively pass formation rates, measured
   retained fractions and a bypassed sand mass fraction to `SandScreenRetention.passingRates`.
   Use the same sieve bins throughout. A measured downstream feed already includes filtration.
   Collect screen differential pressure at comparable flow and produced particle sizes to test competing
   hypotheses. Subsea completion type and slot width alone do not determine retention, plugging or failure.
   [ISO 17824](https://www.iso.org/standard/44632.html) excludes filtration performance criteria and retention test methods.
3. Choose deposition and pickup inputs for the relevant carrier, grain class and regime. Record the source and
   uncertainty for each threshold and the exchange time. Use a range when only assumptions are available.
   Report `getTransportMarginProfile()` aligned with the pipe's position and elevation profiles.
4. Advance each interval with `advanceTo(absoluteSeconds, inletKgPerSecond)`. The return is **kg delivered in
   that interval**. Divide by its duration to feed the downstream study in kg/s. Use short reporting intervals
   and refine them for time-of-arrival work; passing interval-mean flux smooths peaks.
   At a tee, supply measured or independently modeled size-specific solids splits that sum to one.
5. Report mobile, deposited, supplied and delivered mass in kg and check the balance over the complete network.
   Compare arrival timing, mass, and size distribution with an independent observation. Capture, sampling losses
   and separator residence time belong between pipe outlet and a separator cleanout measurement.

## Pig receiver sand

After an externally confirmed complete traversal, `recordCompletedPigPass(recoveredFraction)` transfers the chosen
fraction of the deposited mass to a separate receiver ledger for that size class. Use the traversal time as the
study endpoint before recording the pass. Repeating it at the same endpoint returns zero. Include
`getPigReceiverMassKg()` in network closure, separate from fluid-carried outlet kg. Apply to the pigged route
only. In the synthetic 200 mm line an assumed 75% removal of the 0.458 kg bed yields 0.344 kg at the receiver.
Use weighed dry receiver solids to check recovery. This sensitivity does not predict pig speed, differential
pressure, a sand bank ahead of the pig, stalling or pickup efficiency.

## Transport calculation

A first-order upwind balance moves mobile mass at local forward liquid speed. Deposition uses a first-order
rate coefficient of max(0, 1-u/uDep)/tau; pickup uses max(0, 1-uPickup/u)/tau for u above the pickup threshold.
Inventory exchange is exponential over each substep and axial transport uses a Courant number at most 0.5.
Mass moved into the bed leaves the mobile inventory. Intervals with unchanged endpoint add zero mass.
This is a dilute, one-way sensitivity model. Actual bed height, pressure-drop feedback, particle slip,
deposition in dry gas, stagnant blind branches, gravity fallback in vertical pipe, and local bend or valve erosion
require other models or measurements. Pipe states are piecewise steady; a rate increase after low flow is a
scenario for remobilization, not a resolved shutdown or slug transient.

## Executed examples and evidence

The reproducible Java workflow is in
[SandTransportStudyTest](../../src/test/java/neqsim/process/equipment/pipeline/SandTransportStudyTest.java).
The synthetic process feeds 9 t/h of 80:20 molar methane/n-decane at 303.15 K and 35 bara into two 20 m
horizontal sections in series (0.10 and 0.20 m ID). One gram of sand per second enters for ten minutes,
using assumed thresholds of 0.8/1.2 m/s and a 30 s exchange time. The local liquid speeds are approximately
1.75 and 0.25 m/s. The 200 mm section retains about 0.46 kg in its bed; roughly 0.094 kg leaves the line.
The balance includes mobile mass in both sections. These masses illustrate sensitivity to assumed parameters.

[Leporini et al. (2019), Table 4](https://doi.org/10.1016/j.petlm.2018.04.004) supplies a separate horizontal
air/water test. For 0.063 m ID, fine sand volume fraction 0.000065 and superficial liquid speed 0.05 m/s,
the test uses the observed 10 m/s superficial gas transition to calibrate the local liquid threshold; it
checks the stationary/moving ordering at gas speeds 8 and 16 m/s. The recreation assumes 20 °C and atmospheric
pressure over the 2 m visualization section. This within-series comparison covers regime ordering only.
Neither exchange kinetics nor deposited kilograms are fitted or validated by these observations.
For independent qualification retain a separate experiment for onset, deposited mass and outlet history.
For erosive wear, route the estimated downstream solids rate and actual component geometry to the separate
[erosion screening workflow](../pvtsimulation/flowassurance/erosion_prediction.md).
