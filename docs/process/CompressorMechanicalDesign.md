---
title: Compressor Mechanical Design
description: "Mechanical design calculations for compressors in NeqSim: centrifugal, screw or reciprocating type, staging, impeller sizing, casing wall thickness per ASME VIII, flange rating per ASME B16.5, nozzle loads per API 617, NACE MR0175 compliance, thermal growth, split-line bolting, and barrel casing design."
---

# Compressor Mechanical Design

This document describes the mechanical design calculations for centrifugal compressors in NeqSim, implemented in the `CompressorMechanicalDesign` and `CompressorCasingDesignCalculator` classes.

## Overview

The mechanical design module provides sizing and design calculations for centrifugal compressors based on **API 617** (Axial and Centrifugal Compressors) and industry practice. The calculations enable:

- Preliminary equipment sizing for cost estimation
- Module footprint planning
- Driver selection
- Verification of operating point against mechanical limits
- **Casing pressure containment design per ASME Section VIII**
- **Material selection and NACE MR0175 sour-service compliance**
- **Flange rating verification per ASME B16.5/B16.47**
- **Nozzle load analysis per API 617 Table 3**
- **Thermal growth and differential expansion analysis**
- **Split-line bolt and barrel casing end-cover design**

## Design Standards Reference

| Standard | Description |
|----------|-------------|
| API 617 | Axial and Centrifugal Compressors and Expander-compressors |
| API 672 | Packaged, Integrally Geared Centrifugal Air Compressors |
| API 692 | Dry Gas Sealing Systems |
| API 614 | Lubrication, Shaft-Sealing and Oil-Control Systems |
| ASME Section VIII Div. 1 | Pressure Vessel Design (UG-27, UG-34, UG-99) |
| ASME Section II Part D | Material Properties (allowable stress tables) |
| ASME B16.5 | Pipe Flanges and Flanged Fittings (NPS 1/2–24) |
| ASME B16.47 | Large Diameter Steel Flanges (NPS 26–60) |
| NACE MR0175 / ISO 15156 | Materials for Sour (H2S) Service |

## Compressor Type

The design is centrifugal by default. `Compressor.setCompressorType(...)`, or `compressorType` in
the JSON properties of a compressor, selects another machine:

| Value | Design |
|-------|--------|
| not set, `centrifugal` | Centrifugal, as described under Design Calculations |
| `screw` | Oil-injected twin screw, one stage, direct-driven motor |
| `reciprocating` | Balanced-opposed frame with double-acting cylinders |
| `auto` | The first type that fits the duty |

```java
compressor.setCompressorType("auto");
compressor.run();
CompressorMechanicalDesign design = compressor.getMechanicalDesign();
design.calcDesign();
String type = design.getDesignedType().getLabel();
String reason = design.getCompressorTypeReason();
double weight = design.getWeightTotal();
boolean usable = design.isGeometryAndWeightValid();
```

Below 1500 kW shaft power `auto` tries screw, reciprocating and centrifugal in that order. From
1500 kW it tries centrifugal first. The limit is a screening value. A compressor with an active
performance map stays centrifugal. `getCompressorTypeReason()` says why each other type was
rejected. When no type fits, the centrifugal result and its warnings are shown.

An example is an ethane refrigeration compressor, 10,760 kg/h from 2 to 15 bara at -75 °C suction
(0.78 m³/s, 492 kW, isentropic efficiency 0.75):

| Type | Size | Weight | Length x width of the package |
|------|------|--------|-------------------------------|
| `centrifugal` at 3000 rpm | Fails: flow coefficient 0.0016 | not valid | not valid |
| `screw` (also `auto`) | 321 mm rotor, L/D 1.15, 3000 rpm | 7.5 t | 5.8 x 4.0 m |
| `reciprocating` | 2 throws, 2 stages, 1000 rpm | 11.9 t | 4.8 x 7.3 m |

**Screw.** The swept volume is $0.48 D^3 (L/D) N$. The method takes the smallest rotor diameter
(163, 204, 255, 321 or 510 mm), and then the lowest motor speed (1500 or 3000 rpm), that sweeps
the inlet flow with 85 % volumetric efficiency and a rotor length of 1.10 to 1.93 diameters.
Limits: tip speed 54 m/s, pressure ratio 20, discharge 25 bara.

**Reciprocating.** The number of stages is the lowest that keeps the ratio per stage at or below 4
and each discharge at or below 135 °C. Cooling to 40 °C between the stages is assumed only when it
is needed, and a note says so. Each bore follows from the stage flow and the volumetric efficiency
$0.94 - 0.12 (r^{1/n} - 1)$. Two frames with 2, 4 or 6 throws are checked for bore, gas rod load
and power, and the lightest that fits is used.

**Data basis.** The screw data come from the
[WRV 204 data sheet](https://souzimport.ru/upload/files/Product%20spec%20sheet%20-%20WRV%20204.pdf), the
[WRVT 510 leaflet](https://files.chartindustries.com/Howden_ScrewCompressor_WRV510_Leaflet.pdf) and the
[oil-injected screw brochure](https://www.cobey.com/Images/Howden%20Oil%20Injected%20Screw%20Compressor%20Brochure.pdf).
The weight is fitted to the 204 mm machine within 3 % and scaled with $D^3$ to the other sizes,
which is an assumption. The reciprocating frames use published data of the
[140 mm](https://www.dayamitra.com.my/site/pdf/JGK-T.pdf) and
[165 mm](https://www.arielcorp.com/compressors/compressor-landing-page/jgc-jgd-jgf.html) stroke
machines of one vendor. The skid, piping, oil system and access space use the same factors as a
centrifugal package. The total weight of a screw or reciprocating package includes the motor; the
centrifugal weight does not.

The type does not change the process calculation. A screw compressor with oil cooling, or a
reciprocating compressor with intercoolers, has a lower discharge temperature than the process
model gives. Oil separator, oil cooler and intercoolers are not separate units in the model.
Integrally geared and oil-free screw compressors are not included. All sizes are screening
results, not a vendor selection.

`autoSize()` attaches no performance map to a screw or reciprocating compressor. Cost estimation
uses the designed type unless `CompressorCostEstimate.setCompressorType(...)` is called.

## Design Calculations

### 1. Number of Stages

The initial number of compression stages is determined by the total polytropic head and the maximum allowable head per stage:

```
numberOfStages = ceil(totalPolytropicHead / maxHeadPerStage)
```

**Design Limit:** Maximum head per stage = **30 kJ/kg** (typical for process gas centrifugal compressors)

The actual head per stage is then:
```
headPerStage = totalPolytropicHead / numberOfStages
```

Impeller sizing tries this stage count and then additional equal-head stages up to
`getMaxStagesPerCasing()` (default 10). It selects the first count satisfying all the
preliminary impeller limits below while keeping the specified shaft speed and total
head unchanged. For a fixed speed, an infeasible screen retains the initial
head-based candidate for diagnostics. With an unspecified speed the search also
varies the preliminary mechanical speed as described below.

### 2. Impeller Sizing

#### Tip Speed Calculation

The impeller tip speed is derived from the head requirement using the work coefficient:

```
tipSpeed = sqrt(headPerStage [J/kg] / workCoefficient)
```

Where:
- `workCoefficient` = 0.50 (typical for backward-curved impellers, range 0.4-0.6)

**Design Limit:** Maximum tip speed = **350 m/s** (material limit for steel impellers)

#### Impeller Diameter

From the tip speed and rotational speed:

```
impellerDiameter [mm] = (tipSpeed × 60) / (π × speedRPM) × 1000
```

The design verifies the flow coefficient is within acceptable range (0.01-0.15):

```
flowCoefficient = volumeFlow [m³/s] / (D² × U)
```

Here `D` is the diameter in metres, `U` is tip speed in m/s, and volume flow is actual
inlet flow, not standard flow. Every candidate satisfies both identities:

$$U=\frac{\pi D N}{60}$$
$$H_{\mathrm{stage}}=\frac{0.50 U^2}{1000}\quad[\mathrm{kJ/kg}]$$

`N` is the fixed or selected shaft speed in rpm. The diameter must be 100–1500 mm, tip speed
must be at most 350 m/s, head per stage at most 30 kJ/kg, and inlet flow coefficient
0.01–0.15. These are the model's preliminary screening limits, not a vendor map or
universal API 617 acceptance criteria. The work coefficient remains fixed at 0.50.
Increasing the stage count reduces diameter and tip speed and increases the inlet
flow coefficient. The calculation never resizes or clamps diameter independently
of shaft speed and required head.

Check `isImpellerSizingFeasible()` and `getImpellerSizingIssues()` after `calcDesign()`.
An infeasible candidate can have dimensions outside the screening bounds; do not use
those dimensions as a qualified CAD or equipment design. Invalid or nonpositive speed,
inlet flow or head produces unavailable impeller quantities (`NaN` in Java, `null`
in JSON), not a default diameter. Changes to sizing inputs or manual stage/diameter
overrides invalidate qualification; rerun the process and `calcDesign()`.

#### Preliminary speed selection

When an efficiency-only compressor has no assigned speed, active map, driver,
controller or speed solve, the process retains its initial 3000 rpm. Mechanical
sizing considers each stage count in ascending order. For each tip speed `U`,
it intersects the diameter bounds with the interval from
`sqrt(Q / (0.15 U))` to `sqrt(Q / (0.01 U))`, using inlet flow in m³/s.
It converts the resulting diameter interval to rpm and intersects it with
`getMinimumSpeed()` and `getMaximumSpeed()`. The geometric mean of the first
feasible speed interval gives equal multiplicative margins to its endpoints.
The shaft, mechanical losses and rotor screening use this candidate without
changing the process speed. Calling `setSpeed(3000.0)` or the builder's
`speed(3000.0)` explicitly keeps the speed fixed.

Read `isImpellerSpeedSelected()` and `getImpellerSizingSpeedRPM()` for the
selection and speed. `getTwoPoleGearRatio(50.0)` and `getTwoPoleGearRatio(60.0)`
report compressor rpm divided by synchronous motor rpm (3000 or 3600).
A ratio above one implies a speed increase. This preliminary comparison assumes
two poles and zero slip. Motor, gearbox, map and rotor qualification remain separate.

If no speed and stage count pass, automatic sizing leaves dimensions and weights
unavailable and returns no ratio. Check `isGeometryAndWeightValid()` or the JSON
field `geometryAndWeightValid` before using the results. For a failed fixed-speed
screen, diagnostic numbers remain available for compatibility and the flag is
false. The system keeps that diagnostic weight in its totals and exposes the
warning through `SystemMechanicalDesign.getSizingWarnings()` and the summary reports.
In JSON, check `sizingWarnings` on the mechanical design and
`detailedEstimateResult.qualityFlags` on the cost estimate. A power-based purchase
cost can stay the same while the weight changes substantially. Rerun the process
and design after changing speed.

Each `calcDesign()` attempt clears the previous calculated geometry, shaft and rotor
results, driver sizing, weights and module dimensions before recalculating them.
If the compressor is uninitialized or sizing inputs are invalid, these dependent
results remain unavailable (`NaN` in Java, `null` in JSON), the stage count is zero,
and the casing calculator is absent. A reused JSON response also drops the previous
casing calculation. Restore valid inputs and rerun to obtain a new complete design.

`validateDesign()` includes impeller sizing issues, and `CompressorDesignFeasibilityReport`
classifies them as `IMPELLER_SIZING` blockers. Passing this screen only checks equal-head
staging and the inlet-stage flow coefficient; downstream-stage aerodynamics, diffuser
geometry, surge/choke maps, shaft clearances and full mechanical qualification require
separate checks.

### 3. Shaft Diameter

Shaft diameter is calculated from torque requirements and allowable shear stress:

```
torque [Nm] = power [kW] × 1000 × 60 / (2π × speedRPM)
shaftDiameter [mm] = ((16 × torque) / (π × allowableShear))^(1/3) × 1000 × safetyFactor
```

Where:
- `allowableShear` = 50 MPa (typical for alloy steel shafts)
- `safetyFactor` = 1.5

### 4. Driver Sizing

Driver power includes margins per API 617:

| Shaft Power | Driver Margin |
|-------------|---------------|
| < 150 kW | 25% |
| 150-750 kW | 15% |
| > 750 kW | 10% |

```
driverPower = (shaftPower + mechanicalLosses) × driverMargin
```

### 5. Casing Design

#### Design Pressure and Temperature

```
designPressure = dischargePressure × 1.10  (10% margin)
designTemperature = dischargeTemperature + 30°C
```

#### Casing Type Selection

| Design Pressure | Casing Type |
|-----------------|-------------|
| > 100 bara | Barrel |
| 40-100 bara | Horizontally Split |
| < 40 bara | Vertically Split |

#### Casing Wall Thickness (ASME VIII Div. 1 UG-27)

The `CompressorCasingDesignCalculator` computes the required casing wall thickness for the cylindrical shell under internal pressure:

$$
t = \frac{P \times R}{S \times E - 0.6 \times P}
$$

where:
- $P$ = design pressure [MPa]
- $R$ = casing inner radius [mm]
- $S$ = allowable stress at design temperature [MPa] (per ASME II Part D)
- $E$ = weld joint efficiency (per ASME VIII UW-12, typically 0.85)

The minimum wall thickness includes:
- Corrosion allowance (default 1.5 mm, configurable)
- API 617 minimum of 12.7 mm (0.5 inch) for compressor casings
- Round-up to the nearest standard plate thickness

#### Maximum Allowable Working Pressure (MAWP)

MAWP is back-calculated from the selected wall thickness:

$$
P_{MAWP} = \frac{S \times E \times t_{eff}}{R + 0.6 \times t_{eff}}
$$

where $t_{eff}$ = selected thickness minus corrosion allowance.

#### Material Selection

Materials are selected from a built-in database covering ASME II Part D properties:

| Grade | Type | SMYS [MPa] | SMTS [MPa] | NACE Compliant | Typical Use |
|-------|------|-----------|-----------|----------------|-------------|
| SA-516-70 | Carbon Steel | 260 | 485 | No | Standard service |
| SA-516-60 | Carbon Steel | 220 | 415 | No | Low-pressure service |
| SA-266-Gr2 | CS Forging | 250 | 485 | No | Forged casings |
| SA-266-Gr4 | CS Forging | 310 | 550 | No | High-pressure barrel casings |
| SA-350-LF2 | Low-Alloy | 250 | 485 | No | Low-temperature service (to -46°C) |
| SA-182-F316L | Austenitic SS | 170 | 485 | Yes | Sour service / corrosive gas |
| SA-182-F304L | Austenitic SS | 170 | 485 | Yes | Cryogenic / sour service |
| SA-182-F22 | CrMo Forging | 310 | 515 | No | High-temperature service (>400°C) |
| Inconel-718 | Nickel Alloy | 1035 | 1241 | Yes | High-pressure sour / HP-HT |

Automatic material recommendation via `recommendMaterial()` considers:
- Sour service → SA-182-F316L or Inconel-718
- Low temperature (<-29°C) → SA-350-LF2 or SA-182-F304L
- High temperature (>450°C) → SA-182-F22
- High pressure barrel → SA-266-Gr4
- Standard service → SA-516-70

Temperature derating of allowable stress is applied per ASME II Part D Table 1A for design temperatures above 200°C.

#### Hydrostatic Test Pressure (ASME VIII UG-99)

$$
P_{test} = 1.3 \times MAWP \times \frac{S_{test}}{S_{design}}
$$

With the additional requirement that the test pressure is at least 1.5 × design pressure per API 617. The test stress must not exceed 90% of SMYS.

#### Flange Rating (ASME B16.5 / B16.47)

Flange class selection follows ASME B16.5 (NPS ≤ 24) or B16.47 (NPS > 24) pressure-temperature tables with Group 1.1 carbon steel derating:

| Flange Class | Ambient Rating [barg] |
|-------------|----------------------|
| 150 | 19.6 |
| 300 | 51.1 |
| 600 | 102.1 |
| 900 | 153.0 |
| 1500 | 255.0 |
| 2500 | 425.0 |

Ratings are derated for temperatures above 38°C.

#### Nozzle Load Analysis (API 617 Table 3)

Allowable nozzle forces and moments scale with nozzle size:

$$
F_{allow} = F_{ref} \times \left(\frac{D}{D_{ref}}\right)^{1.5} \times k
$$

$$
M_{allow} = M_{ref} \times \left(\frac{D}{D_{ref}}\right)^{2.5} \times k
$$

where $k$ = 1.85 (API 617 amplification factor), $D_{ref}$ = 200 mm (8 inch reference nozzle).

#### Thermal Growth and Differential Expansion

$$
\Delta L_{casing} = L \times \alpha \times (T_{op} - T_{amb})
$$

Differential expansion between casing and rotor is monitored to ensure seal clearances remain adequate. An acceptable limit of 2 mm is applied; values beyond this trigger a design warning.

#### Split-Line Bolt Design (Horizontally-Split Casings)

For horizontally-split casings, the split-line bolts must resist:
- Internal pressure separating force: $F_p = P \times D \times L$
- Gasket seating force (~30% of pressure force)

Bolt material is SA-193 B7 with allowable stress of 172 MPa at ambient. The calculator iterates through standard metric bolt sizes (M16–M48) and selects the smallest configuration that meets the stress requirement with minimum bolt spacing of 2.5–4× bolt diameter per API 617.

#### Barrel Casing Design

For barrel casings, the calculator also sizes:
- **Outer barrel**: cylindrical shell wall thickness via the same ASME VIII UG-27 formula
- **Inner bundle**: 2 mm radial clearance from casing ID
- **End cover**: flat head per ASME VIII UG-34 formula $t = d\sqrt{C \times P / (S \times E)}$ with $C = 0.33$
- **End cover bolting**: legacy preliminary default M36 on a bolt circle, minimum 12 bolts (even count).

For a project configuration, provide a `CompressorCasingDesignCalculator.BarrelEndCoverBoltInput`
to `setBarrelEndCoverBoltInput(input)` before `calculate()`. It requires the nominal diameter
(mm), bolt count, effective thread tensile stress area per bolt (mm²), tensile stress limit
(MPa at the governing temperature), and a source label for the area and stress basis.
A null input restores the legacy default. Invalid values are rejected rather than replaced.

The `getBarrelEndCoverBoltScreen()` result (also in `barrelCasing.endCoverBoltScreen`)
reports the selected input, pressure force, average pressure-only tensile stress, stated
allowable, basis source and `pressureOnlyPass`. The calculation distributes
the pressure force $F=P\pi D^2/4$ uniformly over the total tensile area: $\sigma=F/(N A_t)$.
Use a differential design pressure in MPa with the diameter and area in mm and mm².
The default 172 MPa is an illustrative legacy assumption, not a verified code-table value.
This screen does not calculate gasket seating, preload, prying or bending, joint separation,
thread engagement, fatigue, thermal effects, bolt-circle fit or vendor conformity.
See [Barrett, Fastener Design Manual, NASA RP-1228 (1990)](https://ntrs.nasa.gov/citations/19900009424)
for general bolted-joint loading considerations. A passing pressure-only screen does not
approve the design.

#### NACE MR0175 / ISO 15156 Sour Service

When sour service is flagged or H2S partial pressure exceeds 0.3 kPa, the calculator:
- Classifies SSC Region (0, 1, or 3) based on H2S partial pressure
- Checks material NACE compliance status
- Verifies SMYS ≤ 360 MPa for carbon steel in sour service
- Reports hardness limit (22 HRC for CS/low-alloy)
- Issues BLOCKER if material is NON_COMPLIANT and recommends alternatives

### 6. Rotor Dynamics

#### Speed envelope and bare-shaft screening

```
maxContinuousSpeed = operatingSpeed × 1.05
tripSpeed = maxContinuousSpeed × 1.05
```

The automatic mechanical design reports an ideal first bare-shaft bending frequency in Hz.
It assumes a uniform solid steel shaft on simple supports and uses
$f_1 = (\pi / L)^2 \sqrt{EI/(\rho A)} / (2\pi)$, with bearing span $L$ in m,
Young's modulus $E$ in Pa, second area moment $I$ in m⁴ and linear mass
$\rho A$ in kg/m. See [Egle (1969), NASA CR-1317, p. 6](https://ntrs.nasa.gov/citations/19690014678).

The assembled rotor critical speed is unavailable from these inputs. The shaft screen excludes
impeller masses and inertia, gyroscopic effects, bearings and seals. Use a qualified
rotor-bearing analysis or vendor data for critical speeds and separation margins.

#### Bearing Span

```
bearingSpan = numberOfStages × (impellerDiameter × 0.8) + impellerDiameter
```

### 7. Weight Estimation

#### Rotor Weight
```
impellerWeight = numberOfStages × 0.5 × (impellerDiameter/100)^2.5
shaftWeight = bearingSpan/1000 × 7850 × π × (shaftDiameter/2000)²
rotorWeight = impellerWeight + shaftWeight
```

#### Casing Weight
```
casingThickness = max(10mm, designPressure × impellerDiameter / (2 × 150))
casingWeight = π × casingOD × casingLength × casingThickness × 7850 × 1.2
```

For barrel-type casing, add 30% additional weight.

#### Total Skid Weight

| Component | Estimation Method |
|-----------|-------------------|
| Casing | As calculated above |
| Bundle (rotor + internals) | rotorWeight + stage internals |
| Seal system | 100 × (shaftDiameter/100) kg |
| Lube oil system | 200 + driverPower × 0.1 kg |
| Baseplate | casingWeight × 0.3 |
| Piping | emptyVesselWeight × 0.2 |
| Electrical | driverPower × 0.5 kg |
| Structural steel | emptyVesselWeight × 0.15 |

### 8. Module Dimensions

```
moduleLength = compressorLength + driverLength + couplingSpace + auxiliarySpace
moduleWidth = casingOD + 3.0m (access each side)
moduleHeight = casingOD + 2.0m (piping and lifting)
```

Minimum dimensions: 4m × 3m × 3m

## Integration with CompressorMechanicalLosses

The mechanical design integrates with `CompressorMechanicalLosses` for:

- **Seal gas consumption** - Primary/secondary leakage, buffer gas, separation gas
- **Bearing losses** - Radial and thrust bearing power dissipation
- **Lube oil system sizing** - Based on heat removal requirements

When `setDesign()` is called, the mechanical losses model is automatically initialized with the calculated shaft diameter.

When the compressor has a mechanical losses model, `calcDesign()` updates it with the calculated shaft diameter and the operating point, and adds the loss to the shaft power before the driver margin. Without the model the driver power contains no mechanical loss.

## Executable Casing-Design Example

The standalone calculator is useful when a process simulation has already supplied the
design basis. The following complete Java 17 program configures a high-pressure, sour-service
barrel case and checks the calculated pressure containment, hydro-test, flange, barrel
geometry, and NACE screening results before reporting them.

<!-- compressor-mechanical-design-example: sour-service-barrel -->
```java
import neqsim.process.mechanicaldesign.compressor.CompressorCasingDesignCalculator;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Runs a bounded sour-service barrel-casing screening calculation. */
public final class CompressorCasingDesignExample {
  private static final Logger logger =
      LogManager.getLogger(CompressorCasingDesignExample.class);

  /** Prevents construction of this utility example. */
  private CompressorCasingDesignExample() {}

  /**
   * Calculates a preliminary casing design and fails closed on invalid results.
   *
   * @param args command-line arguments; not used
   */
  public static void main(String[] args) {
    CompressorCasingDesignCalculator calculator =
        new CompressorCasingDesignCalculator();
    calculator.setDesignPressureBara(200.0);
    calculator.setDesignTemperatureC(250.0);
    calculator.setCasingInnerDiameterMm(400.0);
    calculator.setCasingLengthMm(1200.0);
    calculator.setMaterialGrade("Inconel-718");
    calculator.setCorrosionAllowanceMm(1.5);
    calculator.setJointEfficiency(0.85);
    calculator.setCasingType(CompressorMechanicalDesign.CasingType.BARREL);
    calculator.setSourService(true);
    calculator.setH2sPartialPressureKPa(5.0);
    calculator.calculate();

    double wallThicknessMm = calculator.getSelectedWallThicknessMm();
    double mawpBarg = calculator.getMawpBarg();
    double hydroTestBarg = calculator.getHydroTestPressureBarg();
    double barrelOuterDiameterMm = calculator.getBarrelOuterODMm();
    double endCoverThicknessMm = calculator.getBarrelEndCoverThicknessMm();

    if (!Double.isFinite(wallThicknessMm) || wallThicknessMm < 12.7) {
      throw new IllegalStateException("Invalid casing wall thickness");
    }
    if (!Double.isFinite(mawpBarg) || mawpBarg < 200.0) {
      throw new IllegalStateException("MAWP is below the design pressure");
    }
    if (!Double.isFinite(hydroTestBarg) || !calculator.isHydroTestAcceptable()) {
      throw new IllegalStateException("Hydrostatic test calculation is not acceptable");
    }
    if (!calculator.isFlangeRatingAdequate()) {
      throw new IllegalStateException("Selected flange class is not pressure-rated");
    }
    if (!Double.isFinite(barrelOuterDiameterMm) || barrelOuterDiameterMm <= 400.0
        || !Double.isFinite(endCoverThicknessMm) || endCoverThicknessMm < 25.0
        || calculator.getBarrelEndCoverBoltCount() < 12) {
      throw new IllegalStateException("Invalid barrel casing geometry");
    }
    if (!"COMPLIANT".equals(calculator.getNaceComplianceStatus())) {
      throw new IllegalStateException("Material is not qualified by the NACE screen");
    }

    logger.info(
        "wallThicknessMm={}, mawpBarg={}, hydroTestBarg={}, flangeClass={}, naceStatus={}",
        wallThicknessMm, mawpBarg, hydroTestBarg, calculator.getFlangeClass(),
        calculator.getNaceComplianceStatus());
  }
}
```

This is a preliminary screening calculation. It does not replace a certified pressure-vessel
design, the licensed standards, vendor mechanical design, material qualification, fracture or
fatigue assessment, nozzle-load qualification, or project-specific design review. Treat the
hard-coded conditions as example inputs, not a reusable design basis.

## Design Output Parameters

### Process & Sizing Parameters (CompressorMechanicalDesign)

| Parameter | Method | Unit |
|-----------|--------|------|
| Number of stages | `getNumberOfStages()` | - |
| Head per stage | `getHeadPerStage()` | kJ/kg |
| Impeller diameter | `getImpellerDiameter()` | mm |
| Tip speed | `getTipSpeed()` | m/s |
| Shaft speed used for impeller sizing | `getImpellerSizingSpeedRPM()` | rpm |
| Inlet flow coefficient | `getFlowCoefficient()` | - |
| Preliminary impeller sizing passes | `isImpellerSizingFeasible()` | boolean |
| Sizing limit / freshness diagnostics | `getImpellerSizingIssues()` | List of strings |
| Shaft diameter | `getShaftDiameter()` | mm |
| Bearing span | `getBearingSpan()` | mm |
| Design pressure | `getDesignPressure()` | bara |
| Design temperature | `getDesignTemperature()` | °C |
| Casing type | `getCasingType()` | enum |
| Driver power | `getDriverPower()` | kW |
| Max continuous speed | `getMaxContinuousSpeed()` | rpm |
| Trip speed | `getTripSpeed()` | rpm |
| First critical speed (unavailable from automatic sizing) | `getFirstCriticalSpeed()` | rpm |
| Ideal bare-shaft first bending frequency | `getBareShaftFirstBendingFrequencyHz()` | Hz |
| Casing weight | `getCasingWeight()` | kg |
| Bundle weight | `getBundleWeight()` | kg |
| Total skid weight | `getWeightTotal()` | kg |
| Module dimensions | `getModuleLength/Width/Height()` | m |

### Casing Design Parameters (CompressorCasingDesignCalculator)

Access via `comp.getMechanicalDesign().getCasingDesignCalculator()`:

| Parameter | Method | Unit |
|-----------|--------|------|
| Required wall thickness | `getRequiredWallThicknessMm()` | mm |
| Selected wall thickness | `getSelectedWallThicknessMm()` | mm |
| MAWP | `getMawpBarg()` | barg |
| Hoop stress | `getHoopStressMPa()` | MPa |
| Stress ratio | `getStressRatio()` | - |
| Hydro test pressure | `getHydroTestPressureBarg()` | barg |
| Hydro test acceptable | `isHydroTestAcceptable()` | boolean |
| Flange class | `getFlangeClass()` | - |
| Flange rating | `getFlangeRatingBarg()` | barg |
| Flange rating adequate | `isFlangeRatingAdequate()` | boolean |
| Suction nozzle allowable force | `getSuctionNozzleAllowableForceN()` | N |
| Suction nozzle allowable moment | `getSuctionNozzleAllowableMomentNm()` | Nm |
| Discharge nozzle allowable force | `getDischargeNozzleAllowableForceN()` | N |
| Discharge nozzle allowable moment | `getDischargeNozzleAllowableMomentNm()` | Nm |
| Casing axial thermal growth | `getCasingAxialGrowthMm()` | mm |
| Differential expansion | `getDifferentialExpansionMm()` | mm |
| Thermal growth acceptable | `isThermalGrowthAcceptable()` | boolean |
| Split-line bolt count | `getSplitLineBoltCount()` | - |
| Split-line bolt diameter | `getSplitLineBoltDiameterMm()` | mm |
| Split-line bolts adequate | `isSplitLineBoltsAdequate()` | boolean |
| Barrel outer OD | `getBarrelOuterODMm()` | mm |
| Barrel end cover thickness | `getBarrelEndCoverThicknessMm()` | mm |
| NACE compliance status | `getNaceComplianceStatus()` | String |
| Material SMYS | `getSmysMPa()` | MPa |
| Material SMTS | `getSmtsMPa()` | MPa |
| Recommended material | `recommendMaterial()` | String |
| Applied standards list | `getAppliedStandards()` | List |
| Design issues list | `getDesignIssues()` | List |

## Limitations and Assumptions

1. **Single-shaft configuration** - Does not handle integrally geared or multi-body compressors
2. **Empirical correlations** - Weight and dimension estimates are approximate; vendor data should be used for detailed design
3. **Steel impellers** - Tip speed limit assumes conventional steel; titanium or composites allow higher speeds
4. **Backward-curved impellers** - Work coefficient assumes standard backward-curved blade geometry
5. **No intercooling** - Multi-stage calculations assume adiabatic compression; intercooled designs require separate handling
6. **Simplified flange derating** - Linear approximation of ASME B16.5 pressure-temperature tables; rigorous interpolation should be used for final design
7. **Bolt sizing** - Gasket load estimated at 30% of pressure force; consult ASME PCC-1 for detailed gasket analysis

## JSON Output Structure

The `toJson()` method returns a comprehensive JSON report including all design sections.
It includes `impellerSizingFeasible`, `impellerSizingIssues`, `impellerSizingSpeedRPM`
and `flowCoefficient`; `headPerStage` and `totalHead` are in kJ/kg.
The casing design is nested under the `casingDesign` key:

For CAD handoff, `toDesignDataJson()` also includes `impellerSizingFeasible` and
`impellerSizingIssues`. Its `designBasis` contains unit-labelled `impellerSizingSpeed`
(rpm), `impellerTipSpeed` (m/s), `inletFlowCoefficient` (dimensionless), `headPerStage`
(J/kg), and `numberOfStages`. Its impeller diameter is in metres. Shell
`geometryConsistency` is a separate check and does not qualify the impeller.

```json
{
  "equipmentName": "export compressor",
  "designStandard": "API 617",
  "casingDesign": {
    "inputs": { "designPressure_MPa": 5.0, "materialGrade": "SA-516-70", ... },
    "materialProperties": { "SMYS_MPa": 260, "SMTS_MPa": 485, ... },
    "wallThickness": { "selectedThickness_mm": 16.0, "MAWP_barg": 55.2, ... },
    "hydrostaticTest": { "testPressure_barg": 82.8, "acceptable": true },
    "flangeRating": { "class": 600, "rating_barg": 102.1, "adequate": true },
    "nozzleLoads": { "suctionAllowableForce_N": 24789, ... },
    "thermalGrowth": { "differentialExpansion_mm": 0.45, "acceptable": true },
    "splitLineBolts": { "boltCount": 42, "boltDiameter_mm": 24, ... },
    "naceAssessment": { "status": "NOT_APPLICABLE" },
    "appliedStandards": ["API 617 8th Ed.", "ASME Section VIII Div. 1", ...],
    "designIssues": []
  }
}
```

## Related Classes

- `Compressor` - Main compressor process equipment class
- `CompressorCasingDesignCalculator` - Casing wall thickness, material, flange, nozzle, bolt, barrel, NACE calculations
- `CompressorMechanicalLosses` - Seal gas and bearing loss calculations
- `CompressorChart` - Performance curve handling
- `CompressorCostEstimate` - Cost estimation based on mechanical design
- `CompressorDesignFeasibilityReport` - Unified feasibility assessment combining mechanical design, cost, supplier matching, and curve generation (see [Compressor Design Feasibility Report](compressor_design_feasibility.md))
- `CompressorMechanicalDesignResponse` - JSON serialization DTO

## References

1. API 617, 8th Edition - Axial and Centrifugal Compressors
2. Bloch, H.P. - "A Practical Guide to Compressor Technology"
3. Japikse, D. - "Centrifugal Compressor Design and Performance"
4. Lüdtke, K.H. - "Process Centrifugal Compressors"
