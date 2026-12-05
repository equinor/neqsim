---
title: "Sand Management: DNV-RP-O501 Erosion, Sand Transport and Sand Detection"
description: "Sand-particle erosion models of DNV-RP-O501 for pipe, bends, tees, welds, reducers, probes, flexible pipe and choke gallery, with sand transport screening and acoustic sand detector calibration in neqsim.process.sandmanagement."
---

# Sand Management

The package `neqsim.process.sandmanagement` implements the calculations of DNV-RP-O501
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

- **Erosion probe.** `probe(angle, false)` gives the probe loss rate; `sandRateFromProbeKgPerS`
  inverts a measured rate to a sand rate (Eq. 4.63). Not valid below 5 m/s.
- **Acoustic sand detector.** `AcousticSandDetector` fits $S=S_0+k_{ref}(V/V_{ref})^a\,\dot m_p$ to
  sand injection data (`calibrate`, `fitVelocityExponent`), then `quantifySandRateGPerS`,
  `detectionLimitGPerS` and `accumulatedSandKg`. The model is generic; the vendor's calibration
  procedure takes precedence.

## Sand transport

`SandTransportCalculator.assess(v)` combines the Schiller-Naumann settling velocity, the
Oroskar-Turian (1980) critical velocity, bed mobilisation from the Soulsby-Whitehouse Shields
parameter with the Haaland friction factor, the Rouse number and the ISO 13703 1 m/s liquid-line
flag. It is a single-phase carrier screening; use the in-situ liquid velocity for gas-liquid lines.

## Limits

Plain quartz-sand erosion only; mixture properties; at least 10 pipe diameters of straight upstream
pipe; inputs should lie within Table 4-1 (violations are returned in `getWarnings()`); about a factor
three accuracy; CFD for complex geometry. Corrosion, droplet and cavitation damage are not included.
The older simplified [`ErosionPredictionCalculator`](../pvtsimulation/flowassurance/erosion_prediction.md)
is not the DNV-RP-O501 component model.

Tests: `DnvO501ErosionModelTest` (reproduces the Sec. 4.7 worked example) and
`SandTransportAndDetectorTest`. Skill: `neqsim-sand-management`; agent: `@sand-management`.
