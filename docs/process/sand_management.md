---
title: "Sand Management: DNV-RP-O501 Erosion, Sand Transport and Sand Detection"
description: "Sand-particle erosion models of DNV-RP-O501 for pipe, bends, tees, welds, reducers, probes, flexible pipe and choke gallery, with sand transport screening and acoustic sand detector calibration in neqsim.process.sandmanagement."
---

# Sand Management

The package `neqsim.process.sandmanagement` implements the component erosion calculations based on [DNV-RP-O501](https://www.dnv.com/energy/standards-guidelines/dnv-rp-o501-managing-sand-production-and-erosion/)
*Managing sand production and erosion* (August 2015, amended September 2025) and supporting sand
transport and sand detection helpers. It is written from the published equations, tables and
literature; it is not derived from the GPL-licensed pysand package.

| Class | Purpose |
| --- | --- |
| `DnvO501ErosionModel` | Erosion response model and component models; bulk properties; sand basis |
| `ErosionResult` | Thickness loss per ton and per year, particle velocity, erosion class, warnings |
| `ErosionMaterial`, `ErosiveAgent` | Table 3-2 materials and Table 5-2 erosive agents |
| `SandTransportCalculator` | Settling velocity, critical transport velocity, bed mobilisation |
| `AcousticSandDetector` | Calibration and quantification of acoustic sand detectors |

## Erosion response model

The material loss is $E_{m,m}=K\,U_p^{n}\,F(\alpha)$ (Eq. 3.1) and the thickness loss per kg of sand is

$$E_{L,m}=\frac{K\,F(\alpha)\,U_p^{n}}{\rho_t A_t}\,G\,C_1\,GF\qquad(\text{Eq. 4.34})$$

where $A_t$ is the impact area, $G$ the particle size correction, $C_1$ the model factor and $GF$
the geometry factor of Table 4-2. The annual loss is $E_{L,y}=E_{L,m}\,\dot m_p\,C_{unit}$ with
$C_{unit}=1000\cdot3600\cdot24\cdot365$ mm/year per m/s. Ductile materials use
$F(\alpha)=0.6\,[\sin\alpha+7.2(\sin\alpha-\sin^2\alpha)]^{0.6}(1-e^{-20\alpha})$, brittle ones $F=2\alpha/\pi$.

Supported components: `straightPipe()` (4.5), `weldFlowFacing(angle)` and `weldDownstream(h)` (4.6),
`bend(R/D)` (4.7), `blindedTee()` (4.8), `reducer(D2, angle)` (4.9), `probe(angle, conservativeF)`
(4.10), `flexiblePipeBend(R/D)` (4.11) and `chokeGallery(R, gap, H, Q)` (4.12.5).

## Example: standard's bend worked example

```java
DnvO501ErosionModel model = new DnvO501ErosionModel();
model.setPipeDiameter(0.1);
model.setSuperficialVelocities(5.0, 10.0); // liquid, gas in m/s
model.setLiquidProperties(800.0, 1.0e-3);
model.setGasProperties(100.0, 1.5e-5);
model.setParticleDiameter(250.0e-6);
model.setSandRateTonPerYear(0.1);
ErosionResult bend = model.bend(1.5);
double mmPerTon = bend.getRelativeLossMmPerTon(); // 0.014 as in DNV-RP-O501 Sec. 4.7
double mmPerYear = bend.getAnnualLossMmPerYear(); // 0.0014
double years = bend.yearsToConsumeAllowance(0.5);
```

Bulk properties can also come from a flashed fluid with `setFromFluid(fluid, diameterM)`, which uses
the rigorous phase densities, viscosities and volumetric flows (gas phase as gas, oil and aqueous
phases combined as liquid), or from the DNV black-oil model with `setBlackOilFlow(...)`.

Use positive dimensions, densities and viscosities and finite, nonnegative flow magnitudes.
The black-oil route requires water cut below one because the rate is specified on an oil basis.
The reducer requires an outlet smaller than its inlet. For a choke gallery, supply the actual
volumetric throughput at the same conditions as the configured mixture properties. A ppmV
input uses particle density and that throughput. A ppmW input uses mixture density and that
throughput. A mass rate in kg/s, g/s or t/year specifies the sand passing through the gallery
directly. Divide the sand feed between parallel chokes before specifying a mass rate.

## Class of erosive service and tolerable sand

`DnvO501ErosionModel.classOfErosiveService(Vm)` returns the class 1 to 6 of Table 2-1.
`ErosionResult` gives `sandToConsumeAllowanceTon`, `yearsToConsumeAllowance` and
`maxTolerableSandRateKgPerDay(allowanceMm, designLifeYears)`. The erosion allowance follows
Sec. 2.6.1 (at least 0.5 mm, the piping class allowance, or the usable part of the corrosion
allowance). A negative or nonfinite thickness loss is not evidence of zero erosion: the limit
helpers throw `IllegalStateException` for an invalid loss and `IllegalArgumentException` for
an invalid allowance or nonpositive/nonfinite design life. A valid zero loss retains the
infinite-limit convention; it does not establish that the underlying screening model is qualified.

## Monitoring

The forward probe calculation warns below 5 m/s. The inverse
`sandRateFromProbeKgPerS` requires a bulk velocity of at least 5 m/s, a probe angle of
10–90 degrees and a finite nonnegative measured loss in mm/year.

`AcousticSandDetector` models the signal as $S=S_0+k_{ref}(V/V_{ref})^a\dot m_p$.
Set the background and velocity scaling before calibration. A change in background mean,
reference speed or exponent clears the sensitivity. Supply aligned finite samples at positive
injected rates and speeds. `calibrate` fits a positive sensitivity for the configured exponent.
`fitVelocityExponent` also fits a nonnegative exponent and requires distinct speeds and signals
above background. A failed fit preserves the previous parameters. The detector clips measured
signals at or below background to zero rate. `accumulatedSandKg` integrates g/s over at least
two strictly increasing times in seconds. Vendor calibration procedures take precedence.

## Sand transport

Use `SandTransportCalculator.assess(v)` for a local screen in a horizontal, single-phase
liquid line. `setCarrierProperties(density, viscosity)` declares a liquid. When the phase
is known, pass it explicitly as the first argument, e.g. `PhaseType.AQUEOUS` or
`PhaseType.GAS` from `neqsim.thermo.phase`. A declared gas supports settling and pipe
friction only. Phase identity cannot be inferred from density. Specify the actual sand
volume fraction and size, pipe ID, wall roughness and liquid properties in SI units.

The [Oroskar–Turian slurry correlation](https://doi.org/10.1002/aic.690260405) uses a
turbulent eddy fraction of one here. Fine particles and dilute loadings can fall outside the
experimental range. The Shields bed-motion speed solves a wall shear balance using laminar
friction below Re 2300, Haaland above Re 4000 and a linear blend in between. This blend is
an interpolation assumption. The suspension label requires both thresholds to be met,
Re at least 4000 and a Rouse number at most 0.8. Treat the label as a heuristic. The
separate 1 m/s flag refers to the practical liquid-line guidance of ISO 13703:2000.

At zero flow a sand-bearing liquid screens for deposition and the Rouse number is
`null` in the assessment and JSON. The standalone `rouseNumber` requires positive
speed. Zero feed fraction leaves the existing bed inventory unknown. For segmented
multiphase lines, accumulation over time, restart and pigging, use the
[two-fluid sand transport study](pipeline-sand-transport.md) with independently supported
deposition and pickup thresholds and exchange time for each grain class.

## Utilization of risers, flowlines and chokes

The inputs live on the equipment's `MechanicalDesign`, and
`applyMechanicalDesignCapacityConstraints()` (on the equipment or the `ProcessSystem`) turns them
into capacity constraints that follow the rate. Only checks with inputs are added. Run the process
first, and apply after other pipe design limits have been set.

```java
riser.setDesignPressure(100.0); // FlexiblePipe; other units use getDesignConditions()
MechanicalDesign design = riser.getMechanicalDesign();
design.setSandContentPpmW(20.0); // or setSandRateKgPerS
design.setMaxDesignErosionRate(0.1); // mm/year
design.setMaxDesignErosionalCFactor(100.0); // API RP 14E, ft/s and lb/ft3 basis
design.setMinDesignSandTransportVelocity(1.0); // m/s, user basis
riser.applyMechanicalDesignCapacityConstraints();
double utilization = riser.getMaxUtilization();
```

Pipes need `initMechanicalDesign()` before the design is configured. Set `setErosionFlowDiameter`
for units without a diameter (jumpers, chokes, manifolds). A choke gets an erosion constraint only
with `setErosionChokeGallery` or `setErosionBendRadiusRatio`. For `SimpleFlowLine`, declare design
conditions on `getPipeline()`. External pressure, minimum design temperature and multiphase
sand-transport velocity are not calculated.

## Limits

Plain quartz-sand erosion only; mixture properties; at least 10 pipe diameters of straight upstream
pipe; inputs should lie within Table 4-1 (violations are returned in `getWarnings()`); about a factor
three accuracy; CFD for complex geometry. Corrosion, droplet and cavitation damage are not included.
The older simplified [`ErosionPredictionCalculator`](../pvtsimulation/flowassurance/erosion_prediction.md)
is not the DNV-RP-O501 component model.

Tests: `DnvO501ErosionModelTest` (reproduces the Sec. 4.7 worked example) and
`SandTransportAndDetectorTest`. Skill: `neqsim-sand-management`; agent: `@sand-management`.
