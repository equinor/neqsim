---
title: "Slugging and severe slugging with the semi-implicit two-fluid solver"
description: "Transient two-fluid solver for terrain and riser-induced severe slugging in two- and three-phase pipelines: model, numerical method, study workflow, TwoFluidPipe option, validation against published experiments and limits."
---

The package `neqsim.process.equipment.pipeline.twophasepipe.slugging` holds a transient two-fluid solver built for
slugging and severe slugging, and the study tools around it. It answers questions that the steady pipe models and
the stability screens cannot:

- Does this flowline and riser slug, and which kind: stable, oscillating, or severe slugging of type 1, 2 or 3?
- What are the period, the pressure swing, the liquid surge volume and the peak liquid and gas rates into the
  separator?
- How much topside choking, riser-base gas lift or separator pressure removes the cycle?

Use it through `SevereSluggingStudy` for a flowline and riser study, or switch it on in `TwoFluidPipe` to run it
inside a process model. The other slugging tools in NeqSim remain: the
[severe-slug analyser](severe-slug-analyser.md) is a lumped screen, and `SevereSluggingSystemDiagnostic` in the
[two-fluid pipe model](TWOFLUIDPIPE_MODEL.md) evaluates the Taitel (1986) stability criterion. Neither predicts a
cycle on a real elevation profile.

## Quick start

### Laboratory rig

```java
SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 1.0);
ConstantSluggingFluid fluid = ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.020);

SevereSluggingStudy study = new SevereSluggingStudy(geometry, fluid);
study.setInletSuperficialVelocities(1.00, 0.50, 0.0, 1.204); // gas at standard conditions, liquid, water cut
study.setOutletPressure(101325.0);
study.setUpstreamGasVolume(0.0784);
study.setSimulationTime(300.0);

SevereSluggingStudy.Result result = study.run();
SluggingCycleAnalysis.Result cycle = result.getAnalysis();
SluggingType type = cycle.getType();
double periodSeconds = cycle.getPeriodSeconds();
double swingPa = cycle.getPressureAmplitudePa();
double surgeM3 = cycle.getLiquidSurgeVolumeM3();
String json = result.toJson();
```

`flowlineRiser(length, inclinationDeg, riserHeight, diameter, cellLength)` puts the bend on a cell face.
`fromProfile(distance[], elevation[], diameter, cellLength)` does the same for any route, and `withRoughness` sets
the wall roughness. All quantities are SI: m, kg/s, Pa (absolute), K, s.

### Field flowline and riser

`TabulatedSluggingFluid` tabulates the gas, oil and water properties of a NeqSim fluid at one temperature. It also
gives the gas, oil and water mass fractions of the feed, which split a total rate into the three inlet rates.

```java
SystemInterface oilGasWater = new SystemSrkEos(313.15, 30.0);
oilGasWater.addComponent("methane", 0.55);
oilGasWater.addComponent("ethane", 0.05);
oilGasWater.addComponent("n-heptane", 0.10);
oilGasWater.addComponent("n-decane", 0.10);
oilGasWater.addComponent("water", 0.20);
oilGasWater.setMixingRule("classic");
oilGasWater.setMultiPhaseCheck(true);

// 1 km flowline falling 1 degree toward a 100 m riser, 0.15 m bore
double[] distance = {0.0, 1000.0, 1100.0};
double[] elevation = {0.0, -17.45, 82.55};
SluggingPipeGeometry coarse = SluggingPipeGeometry.fromProfile(distance, elevation, 0.15, 20.0);

TabulatedSluggingFluid fluid = TabulatedSluggingFluid.fromFluid(oilGasWater, 313.15, 5.0e5, 80.0e5, 40);
double[] split = fluid.feedPhaseMassFractions(30.0e5); // gas, oil, water mass fractions of the feed
double feedKgPerS = 3.0;

SevereSluggingStudy study = new SevereSluggingStudy(coarse.withRoughness(4.5e-5), fluid);
study.setInletMassFlowRates(feedKgPerS * split[0], feedKgPerS * split[1], feedKgPerS * split[2]);
study.setOutletPressure(20.0e5);
study.setSimulationTime(3600.0);
study.setSampleInterval(2.0);

SevereSluggingStudy.Result base = study.run();
List<SevereSluggingStudy.SweepPoint> chokeSweep = study.runChokeSweep(new double[] {0.0, 50.0, 500.0});
study.setGasLift(Double.NaN, 0.5); // 0.5 kg/s at the riser base
SevereSluggingStudy.Result lifted = study.run();
```

The choke loss coefficient $\zeta$ is defined by $\Delta p = \zeta\,\rho_m\,j\,|j|/2$ with the mixture density and
mixture velocity in the pipe. `SevereSluggingStudy.chokeLossCoefficientFromJansen(C, rhoL)` converts the coefficient
$C$ of $\Delta p = C\,U_{SL}^2$ used by Jansen et al. (1996). `runGasLiftSweep`, `runUpstreamVolumeSweep` and
`runFlowMap` work the same way; every point is an independent run.

### Inside a process model

`TwoFluidPipe` keeps its steady-state solution and its existing transient routes. The slugging solver is an opt-in
transient route:

```java
TwoFluidPipe pipe = new TwoFluidPipe("flowline and riser", feed);
pipe.setLength(19.81 + 14.94);
pipe.setDiameter(0.0762);
pipe.setNumberOfSections(lengths.length);
pipe.setSectionLengths(lengths);
pipe.setCellFaceElevationProfile(faces);
pipe.setOutletPressure(1.01325, "bara");
pipe.setUseStreamPhaseSplit(true);
pipe.run(); // steady state first

pipe.setSluggingSolverEnabled(true);
pipe.setSluggingUpstreamGasVolume(0.0784);
UUID id = UUID.randomUUID();
for (int step = 0; step < 300; step++) {
  pipe.runTransient(0.5, id);
  double inletPressure = pipe.getPressureProfile()[0];
}
```

With the option on, `runTransient` builds the solver from the solved sections (cell lengths, face elevations,
pressures and holdups), tabulates the inlet fluid at the mean pipe temperature, and then advances it. After every
call it publishes pressures, holdups, phase velocities, densities and flow regimes to the pipe sections, a mass
balance report, and an outlet stream that carries the gas, oil and water that actually left during the call.
`setSluggingOutletChokeLossCoefficient`, `setSluggingGasLift` and `getSluggingSolver()` give access to the other
features. Temperatures are kept: the solver is isothermal. Options it does not model are rejected with a message
that names them: mass transfer, the energy equation and heat transfer, component transport, a closed outlet, a
pressure inlet and the other transient routes. Slug-tracking settings are ignored.

## Results

`SluggingCycleAnalysis.Result` holds the numbers a study reports:

| Result | Meaning |
| --- | --- |
| `getType()` | `STABLE`, `OSCILLATION`, `SEVERE_SLUGGING_1`, `SEVERE_SLUGGING_2`, `SEVERE_SLUGGING_3` or `NOT_SETTLED` |
| `getPeriodSeconds()` | Mean cycle period; NaN without two completed cycles |
| `getPressureAmplitudePa()`, `getRelativeAmplitude()` | Riser-base pressure swing, and the swing divided by the liquid head of the riser |
| `getRiserBasePressureMinimumPa()` / `MaximumPa()`, `getInletPressureMinimumPa()` / `MaximumPa()` | Pressure extremes |
| `getBlockedTimeFraction()` | Fraction of the time in which no gas enters the riser |
| `getLiquidSurgeVolumeM3()` | Largest liquid volume delivered above the mean rate in one cycle |
| `getPeakOutletLiquidRateKgPerS()`, `getPeakOutletGasRateKgPerS()` | Peak rates into the separator, each a mean over one sample interval; shorten `setSampleInterval` for sharper peaks |
| `getLongestNoProductionSeconds()` | Longest time without liquid production |
| `getMaximumLiquidPenetrationM()` | Longest liquid-filled length of flowline upstream of the riser base |

The flow type follows the usual taxonomy (Malekzadeh et al., 2012):

- **Severe slugging 1.** Liquid blocks the riser base and the liquid slug fills the riser, so the riser pressure
  difference reaches the full liquid head.
- **Severe slugging 2.** The riser base is blocked, but gas enters the riser before the slug reaches the top.
- **Severe slugging 3.** No blockage; gas enters the riser all the time, but the pressure still swings by at least
  40 % of the liquid head.
- **Oscillation.** A sustained cycle of smaller amplitude.
- **Stable.** The swing is below 5 % of the liquid head, or dies out while gas keeps entering the riser.
- **Not settled.** The pressure still changes, or the riser base is blocked, but fewer than two cycles completed.
  Simulate longer.

The thresholds are constants of `SluggingCycleAnalysis`. The riser is the last run of cells steeper than 30° at the
outlet end, optionally followed by topside piping shorter than the riser is high; on an S-shaped riser that is the
upper limb only. Without a riser the lowest point of the pipe is the probe. `SevereSluggingStudy.Result` adds the screening numbers of
Bøe (1981), Pots et al. (1987) and Taitel (1986) from `SevereSluggingCriteria`, evaluated at the simulated state, so
a study can show the dynamic result next to the classical criteria. `SluggingTimeSeries.toCsv()` writes the recorded
series, and `TwoFluidSluggingSolver` gives the full profiles.

`SlugFlowCharacteristics.estimate(gasVelocity, liquidVelocity, diameter, inclination)` gives the statistics of
hydrodynamic slugs for a cell that the solver treats as averaged slug flow: translational velocity (Bendiksen,
1984), slug-body holdup (Gregory et al., 1978), slug frequency (Gregory and Scott, 1969) and slug-unit length.

## Model

The solver advances an isothermal two-fluid model in one space dimension. Gas, oil and water each have a mass
equation. Gas and liquid each have a momentum equation; oil and water share the liquid velocity. There is no mass
transfer between the phases and one temperature applies to the whole pipe.

$$
\frac{\partial m_k}{\partial t} + \frac{\partial (m_k u_k)}{\partial x} = S_k, \qquad
m_k = \alpha_k \rho_k, \qquad k \in \{g, o, w\}, \qquad u_o = u_w = u_l
$$

$$
\alpha_g \rho_g \left( \frac{\partial u_g}{\partial t} + u_g \frac{\partial u_g}{\partial x} \right)
= -\alpha_g \frac{\partial p}{\partial x} - \alpha_g \rho_g g \frac{dz}{dx} - F_{wg} - F_i
$$

$$
\alpha_l \rho_l \left( \frac{\partial u_l}{\partial t} + u_l \frac{\partial u_l}{\partial x} \right)
= -\alpha_l \frac{\partial p}{\partial x} - \alpha_l \rho_l g \frac{dz}{dx}
- \alpha_l (\rho_l - \rho_g) g \cos\theta \frac{\partial h_l}{\partial x} - F_{wl} + F_i
$$

$m_k$ is mass per pipe volume [kg/m³], $\alpha_k$ volume fraction, $u_k$ velocity [m/s], $p$ pressure [Pa], $z$
elevation [m], $h_l$ the depth of a stratified liquid layer [m], $F_{wk}$ wall friction and $F_i$ interfacial friction
per pipe volume [N/m³], and $S_k$ the inlet and gas-lift sources [kg/(m³ s)].

### Closures

The closures of three flow patterns are blended with weights that vary smoothly in space and relax in time
(0.5 s by default), so neighbouring cells do not flip between patterns from one step to the next.

| Pattern | Where | Wall friction | Interfacial friction |
| --- | --- | --- | --- |
| Stratified | Within 10° of horizontal (fading out to 30°), Kelvin–Helmholtz stable by Taitel and Dukler (1976), pipe not liquid-filled | Each layer on its wetted perimeter with its hydraulic diameter | Gas–liquid shear on the interface width, friction factor the larger of the gas wall factor and 0.0142 |
| Slug and bubble | Steep pipes, unstable or liquid-filled near-horizontal pipes | Mixture friction factor, shared by the phases in proportion to their mass | Drag that makes steady flow reproduce the Bendiksen (1984) bubble velocity |
| Annular | Steep pipes with void fraction above 0.75 (complete at 0.92) | Liquid film on the whole wall | Wallis (1969), $f_i = 0.005\,(1 + 300\,\delta/D)$ |

The level-gradient term in the liquid momentum equation acts in stratified cells. It lets liquid drain to a low
point, form a level pool behind a blocked riser base, and back up the flowline.

The slug and bubble drag is written on the velocity difference that the drift-flux relation sets to the drift
velocity:

$$
F_i = K \left| u_r - U_{0h} \right| \left( u_r - U_{0h} \right), \qquad
u_r = (1 - C_0 \alpha_g) u_g - C_0 \alpha_l u_l = u_g - C_0 j
$$

$$
K = \frac{\alpha_g \alpha_l (\rho_l - \rho_g) g}{\left( 0.35 \sqrt{g D} \right)^2 \max(|\sin\theta|, 0.05)}, \qquad
U_{0h} = 0.54 \sqrt{g D} \cos\theta \quad (\mathrm{Fr} < 3.5)
$$

In steady, fully developed flow the buoyancy of the gas, $\alpha_g \alpha_l (\rho_l - \rho_g) g \sin\theta$, balances
this drag, which gives $u_g = C_0 j + 0.35 \sqrt{g D} \sin\theta + 0.54 \sqrt{g D} \cos\theta$: the Bendiksen (1984)
slug-bubble velocity, with $C_0 = 1.05 + 0.15 \sin^2\theta$ below a mixture Froude number of 3.5 and 1.2 above it. The
horizontal part of the drift points up-slope. A gas pocket in a liquid-filled, downward-sloping flowline therefore
moves back up the slope instead of being carried into the riser, and the riser base seals. In a vertical pipe the
solver reproduces the drift-flux holdup $1 - j_g / (1.2 j + 0.35 \sqrt{g D})$ to three decimals
(`TwoFluidSluggingSolverTest`).

Oil and water form one liquid. Its density is the volume-weighted mean. Its viscosity is by default that of a
dispersion: the continuous liquid is water above a water fraction of 0.5 and oil below, multiplied by the Brinkman
(1952) factor $(1 - \phi)^{-2.5}$ with the dispersed fraction $\phi$ capped at 0.7.

### Numerical method

- **Mesh.** Masses and pressure are stored in cells, the two velocities on cell faces. Elevation is given on faces,
  so a bend or a low point sits exactly on a face and the static head between two cell centres is exact.
- **Momentum.** The two momentum equations of a face are solved for the new velocities as linear functions of the new
  pressure difference across the face. Wall friction, interfacial friction and the outlet choke are linearised by
  Newton's method about the old velocities. Convection and the level gradient are explicit.
- **Pressure.** The mass equations, divided by the phase densities and summed, give one tridiagonal equation for the
  pressure change of every cell. Pressure waves are therefore implicit and the time step follows the fluid velocity,
  not the speed of sound.
- **Transport.** Masses move with face fluxes at the new velocities. The mass carried through a face is reconstructed
  linearly in the upwind cell with the van Leer (1974) limiter. Each phase is conserved to round-off.
- **Volume error.** The linearised pressure equation leaves a difference between the phase volumes and the pipe
  volume, normally below 0.5 % of a cell and up to 1 to 3 % in single cells during a blowout. It is carried into the
  next pressure equation, not discarded, and `getMaximumVolumeError()` reports the largest value of a run.
- **Vanishing phases.** A phase that is absent on both sides of a face takes the velocity of the other phase. The
  momentum equation of a nearly absent phase keeps a volume-fraction floor of $10^{-7}$ in every term.
- **Time step.** The step is the smallest of the user limit (default: shortest cell divided by 10 m/s), 1.2 times the
  previous step and a Courant number of 0.4 on the phase velocities. A step that would give a pressure below 1000 Pa,
  a negative phase mass or an outflow Courant number above 0.9 is repeated with half the step.

### Boundaries

- **Inlet.** Gas, oil and water mass rates enter the first cell with the momentum of the feed. Set the rates before
  the solver is initialized, so the fluids start in motion.
- **Upstream gas volume.** An optional gas-only volume upstream of the inlet stands for the compressible gas of an
  upstream line or well, or the buffer tank of a laboratory rig. It is a separate pressure node, solved together with
  the pipe pressures, that exchanges gas with the inlet cell. The inlet gas is fed into it.
- **Outlet.** The pressure downstream of the outlet is prescribed. An optional choke adds
  $\Delta p = \zeta\,\rho_m\,j\,|j| / 2$. Gas can flow back in from the separator. Liquid cannot.
- **Gas lift.** A gas mass rate can be injected into any cell.

## Validation

All comparisons below were run on 2026-12-23 with `SevereSluggingCycleBenchmark`. The data files, their sources and
how each number was read are in
`src/test/resources/neqsim/process/equipment/pipeline/twophasepipe/slugging/PROVENANCE.md`.

### Tengesdal (2002): 3 in. air–oil rig, 14.94 m riser

The rig is 19.81 m of 76.2 mm pipe at -1°, -3° or -5°, a 14.94 m vertical riser, air and a mineral oil of
856 kg/m³ at an atmospheric separator. The oil viscosity at the test temperature is not reported; 0.020 Pa s is
assumed. The report says gas tanks could extend the effective pipeline length to 280 ft, but not which volume was
connected. Without an upstream gas volume the solver predicts steady flow at the rates of the measured severe-slugging
cycles, so a volume was connected. **One number was fitted: the upstream gas volume, 0.0784 m³, chosen so that the
period of Test 3 is reproduced.** Everything else below uses that volume unchanged, on 0.5 m cells, with the solver
and `ConstantSluggingFluid` (ideal air, oil of 856 kg/m³ and 0.020 Pa s).

Through `TwoFluidPipe` with an SRK nitrogen and oil-fraction surrogate, as in `TwoFluidPipeSluggingSolverTest`, the
same volume gives a Test 3 period of 42.3 s against 37.4 s measured and a cycle minimum of 119.5 kPa against 132.6 kPa.
The surrogate oil has a viscosity of 0.0068 Pa s, and 13.5 % of the feed gas is dissolved in the oil of the 2.3 bara
inlet stream and stays there, because the solver has no mass transfer.

![Measured and simulated inlet pressure for Tengesdal Tests 1 to 4](figures/severe-slugging-tengesdal-tests.svg)

*Measured traces are read from the vector figures 5-4 to 5-7 of the report. The simulated trace is shifted in time
to align the first pressure minimum; nothing else is adjusted.*

Twelve measured cycles (Tests 1–4 and Figures 4-42 and B-1 to B-7):

| Quantity | Mean absolute error | Bias | Within 20 % | Within 30 % |
| --- | ---: | ---: | ---: | ---: |
| Period | 11.2 % | +5.7 % | 10 of 12 | 11 of 12 |
| Cycle maximum pressure | 1.9 % | +1.6 % | 12 of 12 | 12 of 12 |
| Cycle minimum pressure | 6.8 % | -2.8 % | 12 of 12 | 12 of 12 |
| Pressure swing | 13.6 % | +8.2 % | 10 of 12 | 12 of 12 |

| Case | Inclination | $v_{SL}$ m/s | $v_{SG}$ m/s (std) | Period measured / simulated, s | Maximum, kPa | Minimum, kPa |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Test 1 | -1° | 0.32 | 0.35 | 83.0 / 91.1 | 222.1 / 229.0 | 121.3 / 123.8 |
| Test 2 | -1° | 0.20 | 0.68 | 63.9 / 62.6 | 210.6 / 206.9 | 115.5 / 116.0 |
| Test 3 (fitted) | -3° | 0.50 | 1.00 | 37.4 / 37.0 | 227.4 / 231.6 | 132.6 / 125.0 |
| Test 4 | -5° | 0.51 | 1.01 | 38.4 / 39.9 | 217.4 / 230.9 | 119.6 / 120.0 |
| Fig. 4-42 | -5° | 0.71 | 0.39 | 68.5 / 85.7 | 225.9 / 225.7 | 148.1 / 129.6 |
| Fig. B-1 | -1° | 0.40 | 0.39 | 70.5 / 60.2 | 224.3 / 229.7 | 131.2 / 144.5 |
| Fig. B-2 | -1° | 0.60 | 0.24 | 65.6 / 55.4 | 225.4 / 229.8 | 157.7 / 175.3 |
| Fig. B-3 | -3° | 0.20 | 0.80 | 51.6 / 56.6 | 196.2 / 200.0 | 122.7 / 113.5 |
| Fig. B-4 | -3° | 0.50 | 0.60 | 53.8 / 57.7 | 225.9 / 229.1 | 131.9 / 123.6 |
| Fig. B-5 | -3° | 0.70 | 0.30 | 75.6 / 99.9 | 226.0 / 227.3 | 151.8 / 135.9 |
| Fig. B-6 | -5° | 0.30 | 1.01 | 41.8 / 44.2 | 209.9 / 210.1 | 122.9 / 113.3 |
| Fig. B-7 | -5° | 0.52 | 0.81 | 44.4 / 48.0 | 225.6 / 229.1 | 129.0 / 119.8 |

The two largest period errors are at the highest liquid rates with little gas (Fig. 4-42 and B-5), where the
solver empties the riser further than measured.

**Pressure fluctuation across the map.** Table 4-3 of the report gives the measured inlet-pressure fluctuation at
17 rate pairs at -3°, in the severe-slugging and transition regions of the map (31 to 106 kPa). The
simulated swing has a mean absolute error of 14.1 % and a bias of -0.1 %; 13 of 17 are within 20 % and 16 within 30 %.

**Flow maps.** The report classifies 166 rate pairs at -1°, -3° and -5° as severe slugging (80), transition (42) or
stable (44). Calling a simulated point severe when its inlet-pressure swing is at least half the liquid head of the
riser gives:

| Measured | Simulated severe | Simulated not severe |
| --- | ---: | ---: |
| Severe slugging | 72 | 8 |
| Stable | 7 | 37 |
| Transition (not scored) | 13 | 29 |

That is 87.9 % of the severe and stable points. With a threshold of 40 % of the head it is 91.1 % (78 of 80 severe,
35 of 44 stable), and with 60 % it is 84.7 %. The threshold was chosen after the runs, so read the three numbers as
a range. Each point was simulated for 600 s and scored on its swing alone
(`SevereSluggingCycleBenchmark.swingConfusionMatrix`): the slowest cycles complete fewer than two periods in that
time. The quasi-steady Taitel (1986) criterion scores 70.7 % on the -3° map
(`SevereSluggingBenchmarkHarnessTest`). All 172 runs completed.

### Malekzadeh (2012): 100 m air–water line, 15.5 m riser

The loop has 65 m of horizontal and 35 m of -2.54° pipe of 50.8 mm bore, a 15.5 m riser, a 250 L gas buffer and a
riser-top choke; the riser bore is 45 mm, and the solver uses 50.8 mm throughout. Table 7.1 of the thesis lists 46
cases with the measured regime, period and riser pressure swing, and the predictions of OLGA 6.3.0. Nothing was
fitted. On 1 m cells:

| Measured regime | Cases | Period error, solver | Period error, OLGA | Swing error, solver | Swing error, OLGA |
| --- | ---: | ---: | ---: | ---: | ---: |
| Severe slugging 1 | 10 | 9 % | 9 % | 1 % | 16 % |
| Severe slugging 2 | 8 | 37 % | 32 % | 32 % | 35 % |
| Severe slugging 3 | 11 | 3 % | 5 % | 12 % | 20 % |
| Unstable oscillation | 9 | 47 % | 37 % | 161 % | 229 % |
| Stable | 8 | 74 % | 228 % | 143 % | 138 % |

Errors are mean absolute relative errors against the measurement, over the cases with a simulated cycle; three
type 2 cases and one type 3 case completed fewer than two cycles. For severe slugging of type 1 and 3 the solver is
as close as the commercial code; type 2, the transition between them, is the least certain for both. In the oscillating and stable regimes both predict a swing two to three times
the measured one: the solver keeps cycling where the experiment shows small, irregular fluctuations.

### Taitel et al. (1990) and Jansen et al. (1996): 2.54 cm air–water rig, 3 m riser

The Tulsa rig has 9.1 m of 25.4 mm pipe and a 3 m riser, with a gas buffer given as a length of pipe.

Taitel et al. (1990) tabulate the flow type and cycle time of 122 points at -5° with buffers of 1.69, 5.1 and 10 m.
The pool of liquid behind the blocked riser base has a tail of length $D / \tan|\theta|$, here 0.29 m. The simulated
period depends on the cell length until cells are well below that: one point (buffer 5.1 m, gas 0.063 m/s, liquid
0.206 m/s, measured 34 s) gives 28.8, 33.6, 38.5 and 41.2 s on cells of 0.5, 0.25, 0.125 and 0.0625 m. The table
is for 0.125 m cells; the last column is the quasi-equilibrium model of the paper on the points it covers. The six
points measured as unstable oscillations with the 10 m buffer are counted as cyclic.

| Buffer | Measured cyclic, simulated cyclic | Measured steady, simulated steady | Period error (cases) | Period error, paper's model |
| --- | ---: | ---: | ---: | ---: |
| 1.69 m | 11 of 16 | 10 of 16 | 8.1 %, bias -2.5 % (11) | 12.0 %, bias -12.0 % |
| 5.1 m | 36 of 36 | 0 of 14 | 17.8 %, bias +15.9 % (36) | 9.1 %, bias +4.6 % |
| 10 m | 36 of 36 | 0 of 4 | 43.6 %, bias +43.6 % (36) | 36.4 %, bias +36.4 % |

Two limits show here. The period is over-predicted with the larger buffers, as it is by the model of the paper.
And with the two larger buffers every point measured as steady is predicted to cycle. A check from a choke-stabilised
steady state gave the same cycle, so the steady state of the model is unstable there and it is not a start-up effect.
A linear analysis of a drift-flux riser fed from a compressible volume gives the same instability; the measured
flows are more stable than both.

Jansen et al. (1996) used the same rig at -1° with a 10 m buffer, on 0.25 m cells:

| Data set | Measured cyclic, simulated cyclic | Measured steady, simulated steady | Period error (cases) |
| --- | ---: | ---: | ---: |
| Riser-top choke, $C = 120{,}000$ Pa s²/m² | 4 of 7 | 7 of 7 | 22.6 %, bias +22.6 % (5) |
| Riser-base gas lift, 0.091 m/s | 12 of 13 | 1 of 4 | 25.5 %, bias +25.5 % (13) |

### Fabre et al. (1990)

For the 25 m horizontal line and 13.5 m riser of 53 mm bore (air–water, 0.447 and 0.064 m/s), measured as a 55 s
cycle of about 40 kPa, the solver predicts steady flow. The thesis of Malekzadeh reports the same result for OLGA
5.3.2 without slug tracking. A horizontal feed line with no upstream gas volume is outside what the solver cycles on.

### Hydrodynamic slug statistics

`SlugFlowCharacteristics` against the horizontal air–water measurements of Mohmmed et al. (2018) in a 74 mm pipe:
translational velocity within 20 % for 14 of 15 points (mean absolute error 11 %), slug frequency within 30 % for 27
of 30 points (mean absolute error 20 %). The slug lengths of that 8 m test section, 3 to 14 diameters, are not
predicted.

### Numerical checks

- Mass of every phase is conserved to round-off (residual below $10^{-8}$ kg) through severe-slugging cycles with an
  upstream gas volume, a choke, gas lift and three phases.
- Single-phase liquid flow reproduces the Haaland pressure gradient to four digits, single-phase gas to 2.5 %.
- Liquid at rest under gas in a vertical pipe stays at rest.
- Tengesdal Test 3 on cells of 1.0, 0.5 and 0.25 m: period 37.8, 37.0 and 36.6 s.
- A 700 s run of the 35 m rig on 0.5 m cells takes about 20,000 steps and 3 s.

## Limits

- **Isothermal, no mass transfer.** Gas does not dissolve or flash as the pressure cycles. This suits air–liquid rigs
  and gas–liquid systems whose gas–oil ratio changes little over the pressure swing. Use the other `TwoFluidPipe`
  routes when phase change or temperature matters.
- **One liquid velocity.** Oil and water do not slip, so water does not collect at a low point or a riser base, and
  the dispersion viscosity applies also where the liquids would stratify. No three-phase severe-slugging measurements
  were available for validation; three-phase runs are checked for conservation and trend only.
- **One diameter** for the whole pipe.
- **Hydrodynamic slugs are averaged.** The solver resolves terrain and riser-induced slugs. Slug flow in a
  near-horizontal pipe is an averaged regime; `SlugFlowCharacteristics` gives its slug statistics from correlations.
- **Stability boundary.** On the small rig the solver predicts a cycle for part of the region measured as steady, and
  the predicted period depends on the cell length where a cell is longer than the liquid pool tail,
  $D / \tan|\theta|$. See the validation section.
- **Unknown upstream gas volume.** The period is roughly proportional to the compressible gas volume upstream of the
  riser. State it, and run `runUpstreamVolumeSweep` when it is uncertain.
- **No column separation.** In a pipe filled with liquid alone, a sudden drop of the outlet pressure by more than
  the pressure that the liquid's inertia can absorb sends the pressure below 1000 Pa, and the run stops with an
  `IllegalStateException` that names the cell. Ramp the outlet pressure, or start with some gas in the pipe.

## Reproducing the validation

```bash
./mvnw -pl :neqsim-process test -Dtest=PublishedSevereSluggingValidationTest -Dsurefire.failIfNoSpecifiedTests=true
./mvnw -pl :neqsim-process test -Dgroups=slow -DexcludedTestGroups= -Dtest=PublishedSevereSluggingValidationTest
./mvnw -pl :neqsim-process test -Dgroups=benchmark -DexcludedTestGroups= -Dtest=PublishedSevereSluggingValidationTest
```

The first command runs the fast subset, the second the regression bands of the Tengesdal data, and the third writes
every comparison table to the log.

## References

- Bendiksen, K. H. (1984). An experimental investigation of the motion of long bubbles in inclined tubes.
  *Int. J. Multiphase Flow* 10, 467–483. [doi:10.1016/0301-9322(84)90057-0](https://doi.org/10.1016/0301-9322(84)90057-0)
- Bøe, A. (1981). Severe slugging characteristics. *Selected Topics in Two-Phase Flow*, NTH, Trondheim.
- Brinkman, H. C. (1952). The viscosity of concentrated suspensions and solutions. *J. Chem. Phys.* 20, 571.
- Fabre, J., Peresson, L. L., Corteville, J., Odello, R., Bourgeois, T. (1990). Severe slugging in pipeline/riser
  systems. *SPE Production Engineering* 5, 299–305. [doi:10.2118/16846-PA](https://doi.org/10.2118/16846-PA)
- Gregory, G. A., Nicholson, M. K., Aziz, K. (1978). Correlation of the liquid volume fraction in the slug for
  horizontal gas-liquid slug flow. *Int. J. Multiphase Flow* 4, 33–39.
- Gregory, G. A., Scott, D. S. (1969). Correlation of liquid slug velocity and frequency in horizontal cocurrent
  gas-liquid slug flow. *AIChE J.* 15, 933–935.
- Jansen, F. E., Shoham, O., Taitel, Y. (1996). The elimination of severe slugging: experiments and modeling.
  *Int. J. Multiphase Flow* 22, 1055–1072.
  [doi:10.1016/0301-9322(96)00027-4](https://doi.org/10.1016/0301-9322(96)00027-4)
- Malekzadeh, R. (2012). *Severe slugging in gas-liquid two-phase pipe flow*. PhD thesis, TU Delft.
- Malekzadeh, R., Henkes, R. A. W. M., Mudde, R. F. (2012). Severe slugging in a long pipeline–riser system:
  experiments and predictions. *Int. J. Multiphase Flow* 46, 9–21.
  [doi:10.1016/j.ijmultiphaseflow.2012.06.004](https://doi.org/10.1016/j.ijmultiphaseflow.2012.06.004)
- Mohmmed, A. O., et al. (2018). Dataset of slug flow characteristics in a horizontal pipe. *Data in Brief* 16,
  527–530. [doi:10.1016/j.dib.2017.11.026](https://doi.org/10.1016/j.dib.2017.11.026)
- Pots, B. F. M., Bromilow, I. G., Konijn, M. J. W. F. (1987). Severe slug flow in offshore flowline/riser systems.
  *SPE Production Engineering* 2, 319–324. [doi:10.2118/13723-PA](https://doi.org/10.2118/13723-PA)
- Taitel, Y. (1986). Stability of severe slugging. *Int. J. Multiphase Flow* 12, 203–217.
  [doi:10.1016/0301-9322(86)90026-1](https://doi.org/10.1016/0301-9322(86)90026-1)
- Taitel, Y., Dukler, A. E. (1976). A model for predicting flow regime transitions in horizontal and near
  horizontal gas-liquid flow. *AIChE J.* 22, 47–55.
- Taitel, Y., Vierkandt, S., Shoham, O., Brill, J. P. (1990). Severe slugging in a riser system: experiments and
  modeling. *Int. J. Multiphase Flow* 16, 57–68.
  [doi:10.1016/0301-9322(90)90037-J](https://doi.org/10.1016/0301-9322(90)90037-J)
- Tengesdal, J. Ø. (2002). *Investigation of self-lifting concept for severe slugging elimination in deep-water
  pipeline/riser systems*. PhD thesis, The Pennsylvania State University; final report of the Tulsa University
  Severe Slugging Joint Industry Project; BSEE Technology Assessment Program report 397.
  [Report](https://www.bsee.gov/sites/bsee.gov/files/tap-technical-assessment-program/397aa.pdf)
- van Leer, B. (1974). Towards the ultimate conservative difference scheme II. *J. Comput. Phys.* 14, 361–370.
- Wallis, G. B. (1969). *One-Dimensional Two-Phase Flow*. McGraw-Hill.
