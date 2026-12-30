---
title: "Dispersion and Consequence Analysis"
description: "Quantitative consequence analysis with NeqSim — Gaussian and heavy-gas dispersion, jet/pool fire radiation, vapour-cloud explosion, BLEVE, probit fatality models, and individual-risk roll-up via ConsequenceAnalysisEngine per API 521, API 752, NORSOK Z-013 and CCPS QRA Guidelines."
---

# Dispersion and Consequence Analysis

The `neqsim.process.safety` package provides the building blocks for a
quantitative risk assessment (QRA): dispersion footprints, fire/explosion
radiation and overpressure contours, probit-based fatality probabilities, and
an aggregate IRPA (individual risk per annum) calculation.

## Dispersion

`GaussianPlume` implements the standard Pasquill–Gifford / Briggs model.
Stability classes A (very unstable) through F (stable) are encoded as the
`Stability` enum; terrain is `RURAL` or `URBAN`.

```java
GaussianPlume plume = new GaussianPlume(
    10.0,                 // mass release rate [kg/s]
    0.0,                  // source height [m] — use 0 for ground-level release
    4.0,                  // wind speed [m/s]
    GaussianPlume.Stability.D,
    GaussianPlume.Terrain.RURAL);
double cAt100m = plume.centerlineGroundConcentration(100.0); // kg/m³
double rLfl    = plume.distanceToConcentration(0.025);       // m to 2.5 % CH4
```

For dense releases (CO₂, propane, chlorine), use `HeavyGasDispersion`
(Britter–McQuaid screening).

## Fire and explosion

| Model | Class | Citation |
|-------|-------|----------|
| Jet fire | `JetFireModel` | API 521 §6.4.4, Chamberlain solid-flame |
| Pool fire | `PoolFireModel` | API 521 §6.4.3 |
| VCE | `VCEModel` | TNO multi-energy / Baker-Strehlow |
| BLEVE | `BLEVECalculator` | TNO Yellow Book Ch. 6 |

```java
JetFireModel jet = new JetFireModel(30.0, 50.0e6, 0.25);  // ṁ, HoC, η
double q50 = jet.incidentHeatFlux(50.0);          // W/m² at 50 m
double r12 = jet.distanceToFlux(12500.0);       // m to 12.5 kW/m²
```

`JetFireModel` and `BLEVECalculator` use unit transmissivity at zero
relative humidity in their water-vapour-dependent approximation.
`BLEVECalculator` accepts a radiative fraction in the inclusive range 0 to 1.

Construct a pool-fire model with `PoolFireModel(poolDiameterM, burnRateKgPerM2PerS)`.
The diameter is in m and the prescribed mass burning rate per unit area is in
kg/(m²·s). Mudan's smoke-corrected surface emissive power depends on pool
diameter. `viewFactorVertical(distanceM)` is the exact view factor from a vertical
cylinder to a vertical target at the level of the flame base. For a project-specific
case, `setSurfaceEmissivePowerWPerM2(power, source)` replaces only the emissive
power used consistently by incident flux and contour calculations. The caller must supply
a positive finite value in W/m² (not kW/m²) and a non-blank measurement, model or
project-assumption identifier; `getSurfaceEmissivePowerSource()` reports the basis.
Use `clearSurfaceEmissivePowerOverride()` to return to the default correlation.
No validation of the prescribed value, automatic LNG-specific correlation, wind tilt,
target elevation or atmospheric attenuation is provided. Independently qualify the
chosen power and geometry before using results in a safety design. NeqSim 3.32.0 and
earlier used a wrong expression. For a 10 m pool it gave less than half of the correct
factor at 7.5 m and eight times too much at 100 m. The deprecated five-argument constructor delegates to the two-input
constructor for compatibility.

The pool-fire and BLEVE `distanceToFlux` methods and the VCE
`distanceToOverpressure` method require a positive, finite target in W/m² or
Pa, respectively. They throw `IllegalArgumentException` for invalid targets
and return `Double.NaN` when the target is outside the modeled values over
the search interval. The pool-fire and BLEVE intervals start 0.1 m outside
the modeled radius and end at 1000 m and 5000 m, respectively. The VCE
interval is 0.1 to 50,000 m. Check the result before using it as a contour
distance.

## Probit fatality

`ProbitModel` exposes ready-made factories for thermal radiation, overpressure,
and toxic gases. The form is

$$
Y = a + b \ln\!\left(C^{n}\,t\right), \qquad
P_{fatality} = \tfrac{1}{2}\!\left[1 + \mathrm{erf}\!\left(\tfrac{Y-5}{\sqrt{2}}\right)\right]
$$

Use `probabilityFromToxicExposure(concentrationPpm, exposureMinutes)` for
constant exposure with NeqSim's built-in toxic probits. For a time-varying
exposure, integrate the concentration raised to the model exponent over time,
then pass the integrated load to `probabilityFromDose`.

The [HSE consequence assessment guidance](https://www.hse.gov.uk/foi/internalops/hid_circs/technical_osd/spc_tech_osd_30/spctecosd30.pdf)
describes this form in equation 2. Check the units of the source correlation
when using custom probit coefficients.

## QRA roll-up

`ConsequenceAnalysisEngine` aggregates branches into an IRPA at a receptor
distance. `addToxicDispersion` accepts a Gaussian plume, a toxic probit, gas
molar mass in kg/mol, temperature in kelvin, pressure in bara, and exposure
duration in minutes, along with the branch probability.

```java
ConsequenceAnalysisEngine eng = new ConsequenceAnalysisEngine("Jet fire scenario", 1.0e-4);
eng.addJetFire(0.30, jet, ProbitModel.thermalFatality(), 60.0);
double irpa = eng.individualFatalityRiskPerYear(50.0);
String report = eng.report(50.0);
```

## Acceptance criteria

| Criterion | Limit | Source |
|-----------|-------|--------|
| Process equipment radiation | 12.5 kW/m² | API 521 |
| Personnel egress radiation | 4.7 kW/m² | API 521 |
| Occupied building overpressure | 0.21 bar | API 752 |
| Broadly acceptable IRPA | < 1·10⁻⁶ /yr | UK HSE R2P2 |
| Tolerable IRPA (worker) | < 1·10⁻³ /yr | UK HSE R2P2 |

## See also

- [HAZOP Worksheet](HAZOP.md)
- [FMEA Worksheet](FMEA.md)
- [Event and Fault Trees](event_fault_trees.md)
- [Depressurization per API 521](depressurization_per_API_521.md)
