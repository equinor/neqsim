---
name: neqsim-sand-management
version: "1.0.0"
description: "Screen DNV-RP-O501 particle erosion and tolerable sand rates in piping, fittings, probes, flexible pipe and choke galleries. Assess deposition in horizontal liquid lines, interpret erosion probes and calibrate acoustic sand detectors. Use for sand management, erosion allowance, minimum transport velocity or sand monitoring with neqsim.process.sandmanagement."
last_verified: "2026-12-23"
requires:
  java_packages: [neqsim.process.sandmanagement]
---

# NeqSim Sand Management Skill

Implements the calculations of DNV-RP-O501 "Managing sand production and erosion" (August 2015,
amended September 2025) plus sand-transport and acoustic-detector helpers, on rigorous NeqSim fluid
properties. Docs: [docs/process/sand_management.md](../../../docs/process/sand_management.md).

## Classes (`neqsim.process.sandmanagement`)

| Class | Use |
| --- | --- |
| `DnvO501ErosionModel` | Component erosion models, mixture/black-oil bulk properties, sand-content basis, class of erosive service |
| `ErosionResult` | mm/ton, mm/year, particle velocity, warnings; `sandToConsumeAllowanceTon`, `yearsToConsumeAllowance`, `maxTolerableSandRateKgPerDay` |
| `ErosionMaterial`, `ErosiveAgent` | Table 3-2 materials (K, n, rho_t, ductile/brittle) and Table 5-2 agents (barite/calcite 1/50, crushed proppant x3) |
| `SandTransportCalculator` | Settling velocity, Oroskar-Turian critical velocity, Shields bed mobilisation, Rouse number, regime |
| `AcousticSandDetector` | Background-corrected calibration, velocity exponent fit, quantification, detection limit, accumulated mass |

## Workflow

1. **Basis.** Pipe ID (m), phase flow, particle d50 (m), sand rate or ppm, material, geometry.
   Take bulk properties from the flashed fluid: `model.setFromFluid(fluid, diameterM)` (clones the
   fluid; needs `setTotalFlowRate` before the flash). Without a fluid use `setBlackOilFlow(...)`
   (Sec. 4.4.2) or `setLiquidProperties/setGasProperties/setSuperficialVelocities`.
2. **Sand basis.** `setSandRateGramPerS`, `setSandRateTonPerYear`, `setSandConcentrationPpmW/PpmV`.
   Erosion is linear in sand, so also report mm/ton.
3. **Component.** `straightPipe()`, `weldFlowFacing(60)`, `weldDownstream(h)`, `bend(R/D)`,
   `blindedTee()`, `reducer(D2, angle)`, `probe(angle, conservativeF)`, `flexiblePipeBend(R/D)`,
   `chokeGallery(R, gap, H, Q)`. Set `setGeometryFactor` (Table 4-2: 2 for components in one plane
   closer than 10 D, 3-4 out of plane). The code default is GF = 1; the standard says use GF = 2 for
   bends, tees and reducers when the isometric is unknown, so set it explicitly.
4. **Judge.** Compare `yearsToConsumeAllowance` with the design life; erosion allowance per Sec.
   2.6.1 (0.5 mm minimum, PCS or corrosion allowance). Treat invalid-loss exceptions as an
   unresolved assessment, never as unlimited sand capacity. Report `getWarnings()` (Table 4-1 ranges)
   and the class of erosive service (`getErosionClass()`).
5. **Monitoring.** `probe(...)` then `sandRateFromProbeKgPerS(measuredMmPerYear, angle, false)`
   (invalid below 5 m/s). For ASD: `calibrate` with injection points, `fitVelocityExponent` when
   injections span velocities, then `quantifySandRateGPerS` and `detectionLimitGPerS`.
6. **Transport.** `SandTransportCalculator.assess(v)` for deposition risk in horizontal liquid lines.

## Capacity utilization

For production optimization give the inputs to the equipment's `MechanicalDesign` (allowable erosion
rate, sand rate or content, API RP 14E C-factor, minimum transport velocity) and call
`applyMechanicalDesignCapacityConstraints()`. Declared `DesignConditions` pressure and temperature
become hard limits. Checks without inputs are not added.

## Gotchas

- Models are plain quartz-sand erosion, mixture properties, > 10 D straight upstream; accuracy about
  a factor of 3 (choke gallery explicitly +/- 3). Use CFD for complex geometry; do not add corrosion,
  droplet or cavitation damage.
- `weldDownstream` and `straightPipe` use the standard's fixed steel coefficients and ignore
  material choice; the others scale with the selected `ErosionMaterial`.
- `ErosiveAgent` factors (Table 5-2) are for steel targets. `setErosiveAgent` also resets the particle
  density; call `setParticleDensity` afterwards to override.
- Eq. 4.63 in the printed standard writes Cunit = 3.15E4 for the probe inversion; the code uses
  mm/ton and kg/s consistently (`C_UNIT / 1e6`).
- Set the carrier phase explicitly. `SandTransportCalculator.assess` requires a horizontal single-phase
  liquid. Gas supports settling and friction only. A stopped line has an undefined Rouse number.
  The Oroskar–Turian calculation assumes unit turbulent eddy fraction. Use the
  [two-fluid sand study](../../../docs/process/pipeline-sand-transport.md) with independently supported
  thresholds for multiphase inventories and pigging.
- For a gallery, ppm conversions use actual gallery throughput at the specified mixture conditions.
  Split an explicit sand mass rate between parallel paths before use.
- Set the detector background and velocity scaling before fitting. Recalibrate after changing the mean
  or scaling. Integrate aligned samples in strictly increasing time order. Follow vendor procedures.
- The older `ErosionPredictionCalculator` (pvtsimulation.flowassurance) is a simplified correlation;
  prefer `DnvO501ErosionModel` for DNV-RP-O501 results.

## Validation

`DnvO501ErosionModelTest` reproduces the Sec. 4.7 worked example (4 in. bend, R = 1.5 D, 250 um sand:
0.014 mm/ton, 0.0014 mm/year for 0.1 ton/year), the Fig. 3-2 angle function, Eq. 4.14-4.18 black-oil
properties and the probe round trip. Re-run after changing the model:
`mvnw test -Dtest=DnvO501ErosionModelTest,SandTransportAndDetectorTest`.

## Source basis

DNV-RP-O501 (2015, amended 2025) Sec. 2.6-2.7, 3.2, 4.1-4.12, 5, App. A.6 and A.16; Oroskar and
Turian, AIChE J. 26 (1980) 550; Soulsby and Whitehouse (1997) threshold of sediment motion;
ISO 13703:2000 (practical liquid-line velocity guidance of 1 m/s). Not derived from the GPL-licensed pysand code.
