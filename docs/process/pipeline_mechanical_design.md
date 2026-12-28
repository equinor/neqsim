---
title: Pipeline Mechanical Design
description: Legacy pipeline mechanical-design calculator documentation plus links to current typed standard kernels.
---

# Pipeline Mechanical Design

Documentation for the legacy pipeline mechanical-design calculator, including wall thickness,
stress, weight, and cost screening.

> **Current DNV-ST-F101 work:** use the typed
> [DNV-ST-F101 pipeline screening](dnv_st_f101_pipeline_screening) kernel. The
> `PipeMechanicalDesignCalculator.DNV_OS_F101` path documented below is a legacy
> DNV-OS-F101 screen. It is not a DNV-ST-F101 implementation, conformity assessment, or
> certification.

> **📘 See Also: Related Design Documentation**
>
> - [Topside Piping Design](topside_piping_design) - Topside/platform piping with velocity, support spacing, vibration (AIV/FIV), stress analysis per ASME B31.3
> - [Riser Mechanical Design](riser_mechanical_design) - Riser design with catenary mechanics, VIV analysis, fatigue life per DNV-OS-F201

Company lookup and factor precedence follow the
[mechanical design database policy](mechanical_design_database). Unknown company names fail;
select `default` explicitly for generic requirements. A restrictive project factor survives
company reloads, design-code mapping, repeated sizing and MAOP calculation, subject to the
code/location ceiling. The factor source is exported by the calculator. Location-class changes
invalidate cached thickness and pressure ratings.

An explicit pipeline location class also survives company reloads, including when selected on the
mechanical-design facade before its calculator exists. The calculator's
`clearLocationClassOverride()` restores the last loaded company class.

Calculated results stay tied to the current inputs. Geometry-only weights, areas and joint counts
use current inputs on every read. After a buoyancy, support, span, expansion, cost or labor
calculation has been requested, its getters and exports refresh it when inputs change. The calculator retains the supplied contents density, support-deflection limit,
current velocity and expansion-loop case; their values are included in the exported result.
Unrequested optional calculations retain their initial zero/default values. Cost estimation and
the bill of materials preserve an explicitly selected flange class and support-deflection limit.
Nominal wall, insulation thickness and concrete coating thickness remain selected design inputs:
call their sizing methods again when a new sizing decision is required.

## Table of Contents

- [Overview](#overview)
- [Architecture](#architecture)
- [Design Standards](#design-standards)
- [Wall Thickness Calculations](#wall-thickness-calculations)
- [Stress Analysis](#stress-analysis)
- [External Pressure and Buckling](#external-pressure-and-buckling)
- [Weight and Buoyancy](#weight-and-buoyancy)
- [Detailed Design Features](#detailed-design-features)
- [Cost Estimation](#cost-estimation)
- [Corrosion Analysis](#corrosion-analysis)
- [JSON Reporting](#json-reporting)
- [Database Integration](#database-integration)
- [Examples](#examples)

---

## Overview

The pipeline mechanical design system provides:

- **Wall thickness sizing** per ASME B31.3/B31.4/B31.8 and legacy DNV-OS-F101
- **Stress analysis** including hoop, longitudinal, and von Mises stress
- **External pressure design** for subsea pipelines
- **Weight and buoyancy** calculations
- **Support and expansion** design
- **Cost estimation** with bill of materials
- **JSON export** for reporting and integration

**Location:** `neqsim.process.mechanicaldesign.pipeline`

**Classes:**
- `PipelineMechanicalDesign` - Main design class
- `PipeMechanicalDesignCalculator` - Calculation engine
- `PipelineMechanicalDesignDataSource` - Database access

---

## Architecture

### Class Structure

```
PipelineMechanicalDesign extends MechanicalDesign
├── PipeMechanicalDesignCalculator (calculations)
├── PipelineMechanicalDesignDataSource (database)
├── NorsokM506CorrosionRate (CO2 corrosion rate per NORSOK M-506)
├── NorsokM001MaterialSelection (material selection per NORSOK M-001)
└── MechanicalDesignResponse (JSON export)
```

### Design Flow

```
1. Set design conditions (pressure, temperature)
2. Select material grade and design code
3. Load standards from database
4. Run corrosion analysis (NORSOK M-506 rate + M-001 material/CA)
5. Calculate wall thickness (includes corrosion allowance)
6. Perform stress analysis
7. Calculate weights and areas
8. Estimate costs
9. Export to JSON
```

---

## Design Standards

### Supported Standards

| Standard | Application | Key Features |
|----------|-------------|--------------|
| **ASME B31.3** | Process Piping | Explicit reviewed allowable stress at the selected material and temperature |
| **ASME B31.4** | Liquid Pipelines | Design factor 0.72 |
| **ASME B31.8** | Gas Transmission | Location classes 1-4 |
| **DNV-OS-F101 (legacy screen)** | Submarine Pipelines | Preliminary resistance calculations; use the typed kernel for current DNV-ST-F101 work |
| **API 5L** | Line Pipe Specs | Material grades A-X120 |
| **ISO 13623** | Petroleum Pipelines | International standard |
| **NORSOK L-002** | Piping System Design | Norwegian standard |

### Material Grades (API 5L)

| Grade | SMYS (MPa) | SMTS (MPa) | Typical Application |
|-------|------------|------------|---------------------|
| A25 | 172 | 310 | Low-pressure utility |
| B | 241 | 414 | General service |
| X42 | 290 | 414 | Low-pressure pipelines |
| X52 | 359 | 455 | Process piping |
| X60 | 414 | 517 | High-pressure pipelines |
| X65 | 448 | 531 | Offshore standard |
| X70 | 483 | 565 | High-pressure gas |
| X80 | 552 | 621 | Very high strength |
| X100 | 690 | 760 | Ultra high strength |
| X120 | 827 | 931 | Extreme applications |

The API 5L calculator accepts case and whitespace variations and equivalent ISO metric grade
labels, for example `L360` selects `X52`. See [material and process lookup keys](mechanical_design_database.md#material-and-process-lookup-keys)
for material-reader failure behavior and specification-loading precedence.

### ASME B31.8 Location Classes

| Class | Description | Design Factor (F) |
|-------|-------------|-------------------|
| Class 1, Division 1 | Explicitly selected applicable division | 0.80 |
| Class 1, Division 2 | Default Class 1 division | 0.72 |
| Class 2 | Semi-developed, 10-46 buildings | 0.60 |
| Class 3 | Developed, >46 buildings | 0.50 |
| Class 4 | High-density, multi-story | 0.40 |

These factors are calculator screening ceilings. A route study must establish the class and
division under the applicable jurisdiction and edition. Select Division 1 using
`setClass1Division(1)` before requesting `setDesignFactor(0.80)`; a conflicting explicit
factor now raises an exception rather than being silently ignored. A later code/class/division
change that conflicts with the explicit factor is rejected before changing the selection.

### Legacy DNV-OS-F101 Factor Scope

The legacy calculator uses a fixed `1.04` safety-class factor and `1.15` material factor.
It does not implement selectable safety classes or the complete current pressure-containment
equations. Use the typed DNV-ST-F101 path for those checks.

---

## Wall Thickness Calculations

### ASME B31.8 (Gas Transmission)

**Barlow Formula:**

$$t = \frac{P \cdot D}{2 \cdot S \cdot F \cdot E \cdot T}$$

Where:
- $t$ = minimum wall thickness (m)
- $P$ = design pressure (MPa)
- $D$ = outside diameter (m)
- $S$ = SMYS (MPa)
- $F$ = selected class/division design factor (0.4-0.80)
- $E$ = longitudinal joint factor (1.0 for seamless)
- $T$ = temperature derating factor

**Code:**
```java
PipeMechanicalDesignCalculator calc = new PipeMechanicalDesignCalculator();
calc.setDesignPressure(15.0);  // MPa
calc.setOuterDiameter(0.508, "m");  // 20 inch
calc.setMaterialGrade("X65");
calc.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_8);
calc.setLocationClass(2);  // Design factor = 0.60

double tMin = calc.calculateMinimumWallThickness();
System.out.println("Minimum wall thickness: " + (tMin * 1000) + " mm");
```

### ASME B31.3 (Process Piping)

$$t = \frac{P \cdot D}{2 \cdot (S \cdot E + P \cdot Y)}$$

Where:
- $S$ = reviewed allowable stress at the selected material and design temperature
- $E$ = weld joint efficiency
- $Y$ = retained screening coefficient 0.4; verify the applicable material/temperature domain separately

```java
calc.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_3);
calc.setDesignTemperature(50.0);
calc.setAllowableStress(177.0, "Synthetic project example: reviewed allowable at 50 C");
double wall = calc.calculateMinimumWallThickness();
```

The example's 177 MPa is a supplied project input, not an embedded licensed table lookup.
Changing the material or temperature requires a matching new allowable stress. No `SMYS/3`
fallback is used. The MAOP screen algebraically inverts the same equation using
`2*S*E*t / (D - 2*Y*t)` and the same effective wall.
Specialized calculators such as `TopsidePipingMechanicalDesignCalculator` retain their existing
validated material/temperature lookup through `calculateAllowableStress()`; inherited pressure
sizing uses that lookup when no explicit project allowable overrides it. Test stress ratios remain
bound to the material and design temperature even when that specialized lookup updates automatically.

### DNV-OS-F101 (Submarine Pipelines)

The legacy path calculates the preliminary pressure wall as

$$t = \frac{P D\,(1.04)}{2(SMYS/1.15)F}.$$

Its pressure-capacity calculation is now the algebraic inverse of this expression, with the
same corrosion allowance and remaining-wall factor. That consistency does not qualify the
formula as a current DNV-ST-F101 assessment. External pressure, incidental pressure, fabrication
route and safety-class selection are not included in this legacy pressure-wall expression.

**Code:**
```java
calc.setDesignCode(PipeMechanicalDesignCalculator.DNV_OS_F101);
calc.setWaterDepth(350.0);  // m
double tMin = calc.calculateMinimumWallThickness();
```

### Nominal Wall Thickness

After calculating minimum wall thickness, apply:

$$t_{nom} = \frac{t_{min} + t_{corr}}{f_{fab}}$$

Where:
- $t_{corr}$ = corrosion allowance (typically 3mm)
- $f_{fab}$ = remaining-wall factor under the selected code/project wall convention

The standalone **B31.4 and B31.8 defaults use nominal wall**, `f_fab = 1.0`. They do not apply an
extra blanket 12.5% reduction. B31.3 retains its `0.875` default, and the legacy DNV screen retains
its existing convention. An additional project allowance must be explicit:

```java
calc.setFabricationTolerance(0.875, "Project purchase specification: additional 12.5% wall allowance");
// Return to the selected code's default wall convention when this override no longer applies.
calc.clearFabricationToleranceOverride();
```

Pressure and stress use `t_effective = f_fab * t_nominal - corrosionAllowance`. Mass and contents
volume always use the selected nominal geometry. Corrosion and tolerance must not exhaust the wall.

Database `FabricationTolerance` / `fabricationTolerance` records use the negative
wall-tolerance fraction: 0.125 means a 12.5% reduction from nominal wall. The
`UNIT` value `negative_wall_tolerance_fraction` records this convention. The
pipeline data source converts the fraction to the remaining-wall factor once,
for both company data and design-standard overrides. It also accepts explicit
`remaining_wall_factor` and `%` units; legacy `-` rows mean negative tolerance
fractions. Invalid units or fractions raise `IllegalArgumentException` rather
than entering a pressure-containment calculation. The calculator's
`setFabricationTolerance(double)` API continues to take an explicit remaining-wall factor,
reported as `EXPLICIT_PROJECT_OVERRIDE` unless the source-labelled overload is used. Existing
database/company loading also supplies an explicit factor; inspect the loaded project specification
before retaining it for B31.4/B31.8.
For example, a required pressure wall of 11.8 mm plus a 3 mm corrosion allowance
requires `(11.8 + 3) / 0.875 = 16.91 mm` nominal wall at 12.5% tolerance.
These are database and API conventions, not a statement that one tolerance
applies to every material, product specification, or purchase order.

---

## Stress Analysis

### Hoop Stress (Barlow)

$$\sigma_h = \frac{P \cdot D}{2 \cdot t}$$

**Code:**
```java
double hoopStress = calc.calculateHoopStress(designPressure);
double ratio = hoopStress / calc.getSmys() * 100;
System.out.println("Hoop stress: " + hoopStress + " MPa (" + ratio + "% SMYS)");
```

### Stress and pressure screening limits

The stress screen initially assumes design pressure, full restraint and zero temperature
change. Pass the actual temperature change from installation and the restraint condition
to `calculateVonMisesStress` or `calculateLongitudinalStress`. Both retain the full case for later
stress getters and exports. A pressure setter updates the case pressure and retains those
two inputs. A separate hoop-only probe does not replace the equivalent-stress case.
The report records the case used. `isDesignSafe()` and `calculateSafetyMargin()` require
`setStressLimits(longitudinalFactor, equivalentFactor, source)`. They compare absolute
longitudinal stress and von Mises stress independently with the supplied factors times
SMYS and the applicable temperature factor. The margin is headroom to the governing supplied
limit. No fixed 90%-of-yield acceptance is inferred when these inputs are absent.

The result remains a bounded stress screen. Code edition, load category, hoop criteria, material
qualification and other applicable checks remain separate. Inspect the requested/effective factors
and the unbounded deflection span in JSON; a lower spacing bound can exceed the calculated span.

### Test-pressure basis and temperature range

Supply a reviewed minimum test factor, medium, edition and source using `setTestPressureBasis`.
The default pressure basis follows **design pressure**. The overload with a second numeric argument
uses an explicit intended MOP. Neither form derives operating intent from installed-wall capacity.
Changing the selected code or B31.8 class/division requires a matching new test basis.

```java
calc.setTestPressureBasis(1.25, "water", "project-screening", "Synthetic project minimum test factor");
double minimumTestPressure = calc.calculateTestPressure();
// A separate intended-MOP case, in MPa:
calc.setTestPressureBasis(1.25, 8.0, "water", "project-screening", "Synthetic intended-MOP test case");
```

For B31.3 also supply `setTestAllowableStressRatio(testAllowable/designAllowable, source)` after
the matching design allowable. These are explicit reviewed/project factors; the API does not
infer a licensed code table from an edition string. Upper test-pressure limits, test-temperature
strength, component ratings, static head, sectioning and hold/thermal effects require a test plan.
Exports report the upper-limit status as `NOT_EVALUATED`.

B31.8 retains unity derating through 121 C unless a reviewed table is supplied. Above that range,
use `setTemperatureDeratingTable(temperaturesC, factors, source)`. It linearly interpolates only
inside that supplied table's finite, ordered domain and never extrapolates. B31.4 uses its independent
unity screening range through 120 C and requires another reviewed method above it; it never borrows
the B31.8 table. These ranges do not establish material suitability or an edition-qualified design.

### Longitudinal Stress

Under full axial restraint the net axial strain is zero. For a thin wall in plane stress,

$$0 = (\sigma_L - \nu \sigma_h)/E + \alpha \Delta T,\qquad
\sigma_L = \nu \sigma_h - E \alpha \Delta T.$$

The restraint reaction balances the pressure thrust. Adding the free closed-end stress here
would count that load twice. See D. Roylance, *Mechanics of Materials*, §2.2, *Pressure Vessels*.

Where:
- $\nu$ = Poisson's ratio (0.3)
- $E$ = Young's modulus (207,000 MPa)
- $\alpha$ = thermal expansion coefficient (11.7×10⁻⁶ /K)
- $\Delta T$ = temperature change from installation

For unrestrained pipe:

$$\sigma_L = \frac{P \cdot D}{4 \cdot t}$$

**Code:**
```java
double deltaT = 60.0;  // Temperature rise from installation
boolean restrained = true;  // Buried or anchored
double longStress = calc.calculateLongitudinalStress(designPressure, deltaT, restrained);
```

### Von Mises Equivalent Stress

$$\sigma_{vm} = \sqrt{\sigma_h^2 + \sigma_L^2 - \sigma_h \cdot \sigma_L + 3\tau^2}$$

For pipeline design (assuming τ ≈ 0):

$$\sigma_{vm} = \sqrt{\sigma_h^2 + \sigma_L^2 - \sigma_h \cdot \sigma_L}$$

**Code:**
```java
double vonMises = calc.calculateVonMisesStress(designPressure, deltaT, true);
calc.setStressLimits(0.9, 0.9, "Synthetic project operating-case limits");
boolean safe = calc.isDesignSafe();  // Both supplied stress criteria pass
double margin = calc.calculateSafetyMargin();  // Headroom to the governing supplied limit
```

---

## External Pressure and Buckling

### External Pressure at Seabed

$$P_e = \rho_{sw} \cdot g \cdot h$$

Where:
- $\rho_{sw}$ = seawater density (1025 kg/m³)
- $g$ = gravity (9.81 m/s²)
- $h$ = water depth (m)

**Code:**
```java
calc.setWaterDepth(350.0);
double Pe = calc.calculateExternalPressure();  // MPa
```

### Collapse and propagation buckling

Use the [DNV-ST-F101 screening kernel](dnv_st_f101_pipeline_screening.md) with reviewed wall
bases, ovality and fabrication inputs. The deprecated legacy collapse method jumps at
diameter-to-thickness ratios of 15 and 30. The deprecated propagation estimate omits
the fabrication factor. They remain available to reproduce historical calculations.

### Legacy Allowable Free Span Estimate

Based on vortex-induced vibration (VIV) avoidance:

$$L_{allow} = \left(\frac{\pi^2 \cdot E \cdot I}{4 \cdot m_e \cdot f_n^2}\right)^{0.25}$$

Where:
- $I$ = moment of inertia
- $m_e$ = effective mass (steel + added mass)
- $f_n$ = target natural frequency > 1.3 × vortex shedding frequency

**Code:**
```java
double currentVelocity = 0.5;  // m/s
double spanLength = calc.calculateAllowableSpanLength(currentVelocity);
```

This method is a compatibility estimate with fixed assumptions and fallback/cap behavior. It is not
edition-aware and must not be presented as DNV-RP-F105 evidence. For an explicit current
`DNV-RP-F105 2025-12` basis, use `DnvRpF105FreeSpanScreeningKernel`. It exposes the effective mass,
axial force, hydrodynamic diameter, current/wave environment, and project-controlled response
triggers without claiming a safe span or DNV acceptance. See the
[DNV-RP-F105 first-mode free-span guide](mechanical_design/dnv_rp_f105_free_span).

---

## Weight and Buoyancy

### Weight Components

The weight and area getters, map and both JSON exports use the current
geometry. For example, at 609.6 mm OD and a steel density of 7850 kg/m³,
increasing the nominal wall from 15.9 to 25.4 mm changes the steel mass
from 232.80 to 365.94 kg/m. This follows directly from the annulus
area $\pi t(D-t)$ times density. With no nominal wall, the calculator
uses the current minimum wall. The layer contributions are available in
the map under `weightAndBuoyancy`.

The calculator remembers the last contents density, support deflection,
expansion loop and span load case. An explicit contents density of zero
requests an empty pipe. Without a submerged calculation the reported
content and submerged values remain zero. When reopening a serialized
calculator from an older version, run the optional load cases and estimates
again to supply inputs the older file did not retain.

```java
calc.setPipelineLength(50000.0);  // 50 km
calc.setCoatingType("3LPE");
calc.setCoatingThickness(0.003);  // 3mm
calc.setConcreteCoatingThickness(0.050);  // 50mm CWC

calc.calculateWeightsAndAreas();

// Results per meter
double steelWeight = calc.getSteelWeightPerMeter();      // kg/m
Map<?, ?> weights = (Map<?, ?>) calc.toMap().get("weightAndBuoyancy");
double coatingWeight = (double) weights.get("coatingWeight_kgm");
double concreteWeight = (double) weights.get("concreteWeight_kgm");
double totalDry = calc.getTotalDryWeightPerMeter();      // kg/m
```

Steel mass uses the selected nominal-wall annulus, while each coating layer adds its own annular
mass. `calculateSubmergedWeight(contentDensity)` adds contents mass and subtracts displaced
seawater mass; its result is in kg/m, including negative values for a buoyant pipe. Geometry and
coating setters preserve that density case, including zero for empty contents. Weight getters and
JSON/map exports then use the updated geometry without requiring another explicit weight call.

### Submerged Weight

$$W_{sub} = W_{dry} + W_{contents} - \rho_{sw} \cdot V_{disp}$$

These API quantities are mass per length in kg/m. Multiply the complete expression by gravity
when a force per length in N/m is required.

**Code:**
```java
double contentDensity = 800.0;  // kg/m³ (oil)
double submerged = calc.calculateSubmergedWeight(contentDensity);
// Negative = buoyant, Positive = sinks
```

### Concrete Coating for Stability

```java
double targetWeight = 50.0;  // kg/m submerged weight
double thickness = calc.calculateRequiredConcreteThickness(contentDensity, targetWeight);
```

---

## Detailed Design Features

### Support Spacing (Above-ground)

Based on deflection limits:

$$L = \left(\frac{384 \cdot E \cdot I \cdot \delta}{5 \cdot w}\right)^{0.25}$$

**Code:**
```java
double maxDeflection = 0.01;  // 10mm
double spacing = calc.calculateSupportSpacing(maxDeflection);
int numSupports = calc.getNumberOfSupports();
```

### Expansion Loop Sizing

$$L_{loop} = \sqrt{\frac{3 \cdot E \cdot D \cdot \Delta L}{\sigma_{allow}}}$$

Where $\Delta L = \alpha \cdot \Delta T \cdot L_{anchor}$

**Code:**
```java
double deltaT = 60.0;  // Temperature change
double loopLength = calc.calculateExpansionLoopLength(deltaT, "U-loop");
int numLoops = calc.getNumberOfExpansionLoops();
```

### Minimum Bend Radius

`calculateMinimumBendRadius()` requires a reviewed bend-method requirement. The former
unconditional 18-diameter estimate is no longer used. Supply either an explicit method/radius
ratio with `setBendRadiusRequirement`, or a size-dependent field-cold-bend table:

```java
calc.setFieldColdBendTable(
    new double[] {0.3239, 0.3556, 0.4064, 0.4572, 1.2192},
    new double[] {18.0, 21.0, 24.0, 27.0, 30.0},
    "Synthetic project cold-bend table; edition verification remains external");
double minimumRadius = calc.calculateMinimumBendRadius();
```

The first row covers positive outside diameters through its upper bound; subsequent rows cover
diameters above the previous bound through their own bound. Values are not interpolated or
extrapolated. This supplied example yields 18D, 24D, 30D and 30D for NPS 12, 16, 24 and 42.
It is a regression/project example, not a licensed table or fabrication qualification. Induction
and factory bends require their own method-specific input. Changing the design code invalidates
the recorded bend basis. JSON reports the method, source, radius and geometric angle per diameter.

### Flange Class Selection

Per ASME B16.5:

| Class | Rating at 38°C (MPa) |
|-------|---------------------|
| 150 | 1.93 |
| 300 | 5.07 |
| 600 | 10.13 |
| 900 | 15.20 |
| 1500 | 25.33 |
| 2500 | 42.22 |

**Code:**
```java
int flangeClass = calc.selectFlangeClass();  // Based on design pressure
```

### Legacy Fatigue Life Estimation

The compatibility calculator uses one embedded single-slope estimate:

$$N = \frac{10^{11.764}}{S^3}$$

**Code:**
```java
double stressRange = 50.0;  // MPa
double cyclesPerYear = 1e6;
double fatigueLife = calc.estimateFatigueLife(stressRange, cyclesPerYear);
```

This shortcut does not select an edition, environment, detail category, thickness basis, or
verified stress spectrum, and its embedded parameter differs from the riser data-source default.
Do not report it as current-edition DNV-RP-C203 evidence. For an explicit C203 basis, use
`DnvRpC203FatigueDesignKernel` with a project-controlled curve and verified stress bins; see
[DNV-RP-C203 S-N and Miner fatigue screening](mechanical_design/dnv_rp_c203_fatigue).

### Insulation Thickness

For temperature control:

```java
double inletTemp = 80.0;      // °C
double minArrivalTemp = 40.0; // °C
double massFlow = 50.0;       // kg/s
double cp = 2000.0;           // J/(kg·K)

double insThickness = calc.calculateInsulationThickness(
    inletTemp, minArrivalTemp, massFlow, cp);
```

---

## Cost Estimation

Once requested, cost and labor estimates refresh when read. Generating
the bill of materials also calculates costs. An explicit support deflection
takes precedence over the 10 mm costing default. That default applies
only to onshore lines at zero or negative water depth. Moving to a subsea
installation drops the automatic supports. Separate support studies retain
the specified deflection limit.

### Cost Components

| Component | Basis |
|-----------|-------|
| Steel | Weight × $/kg |
| Coating | Surface area × $/m² |
| Insulation | Volume × $/m³ |
| Concrete | Volume × $/m³ |
| Welding | Number of welds × $/weld |
| Flanges | Number of pairs × $/pair |
| Valves | Number × $/valve |
| Supports | Number × $/support |
| Anchors | Number × $/anchor |
| Installation | Length × $/m |
| Engineering | % of direct cost |
| Testing | % of direct cost |
| Contingency | % of direct cost |

### Cost Calculation

```java
// Set pipeline parameters
calc.setPipelineLength(50000.0);  // 50 km
calc.setNumberOfFlangePairs(10);
calc.setNumberOfValves(5);

// Set rates (optional - defaults available)
calc.setSteelPricePerKg(1.50);
calc.setFieldWeldCost(2500.0);
calc.setContingencyPercentage(0.15);

// Calculate costs
calc.calculateProjectCost();
calc.calculateLaborManhours();

// Get results
double totalCost = calc.getTotalProjectCost();
double directCost = calc.getTotalDirectCost();
double laborHours = calc.getTotalLaborManhours();
```

### Installation Cost Factors

| Method | Base Cost ($/m) | Depth Factor |
|--------|----------------|--------------|
| Onshore | 300 | +50 × burial_depth |
| S-lay | 800 | +2 × water_depth |
| J-lay | 1200 | +3 × water_depth |
| Reel-lay | 600 | +1.5 × water_depth |
| HDD | 1500 | - |

### Bill of Materials

```java
List<Map<String, Object>> bom = calc.generateBillOfMaterials();

for (Map<String, Object> item : bom) {
    System.out.println(item.get("item") + ": " + item.get("quantity") + " " +
                       item.get("unit") + " - $" + item.get("totalCost_USD"));
}
```

---

## JSON Reporting

### Complete JSON Export

```java
PipelineMechanicalDesign design = (PipelineMechanicalDesign) pipe.getMechanicalDesign();
design.calcDesign();
design.getCalculator().calculateProjectCost();

String json = design.toJson();
```

### Result status and migration

`toMap()`, `toJson()` and `generateDesignReport()` retain usable results when a reviewed basis is
missing. Affected calculated fields are `null` in JSON, with `NOT_EVALUATED` and an actionable
reason. Invalid scalar/material selections still raise an exception. Geometry-only weights, areas
and joint counts are calculated immediately. Optional load cases and cost/labor estimates must
first be requested; their direct getters retain zero/default values until then. Once requested,
they refresh on later reads after input changes.

For example, a B31.3 calculator with explicit nominal geometry but no reviewed allowable/test/stress
inputs retains physical stresses and geometry-only weights while emitting this **partial export**:

```json
{
  "designCode": "ASME_B31_3",
  "calculatedResults": {
    "minimumWallThickness_mm": null,
    "maop_MPa": null,
    "testPressure_MPa": null,
    "safetyMargin_percent": null,
    "designIsSafe": null
  },
  "calculationStatus": {
    "pressureDesign": "NOT_EVALUATED",
    "stress": "EVALUATED",
    "testPressure": "NOT_EVALUATED",
    "stressLimits": "NOT_EVALUATED",
    "weights": "EVALUATED"
  },
  "codeConformityStatus": "NOT_VERIFIED",
  "engineeringApprovalRequired": true
}
```

The complete export also includes sources and cases in `testPressureBasis`, `stressLimitBasis`,
`designFactors`, `weightAndBuoyancy`, `supportsAndExpansion` and `detailedDesignResults`.
`EVALUATED` means that the bounded calculation ran with its inputs; it is not engineering approval.

Current Java serialization preserves requested families and their density, support, expansion,
current-velocity and stress cases. When reading an older calculator stream, the migration discards
optional cached snapshots whose input cases were never stored. It preserves known inputs and
stress/support cases and sets `legacySerializedResultsDiscarded=true`. Streams written after the
quantity-refresh change also retain their saved contents, expansion and span cases, and cost/labor
request flags. Geometry-only quantities rebuild immediately. Reapply any optional cases absent
from an older stream; unreviewed legacy bend estimates are always discarded. Old default `0.875` tolerance is treated
as the new code default because the old stream cannot distinguish that default from an explicit
identical override; reapply a reviewed source-labelled allowance when needed. Other old explicit
factor values survive with `MIGRATED_LEGACY_EXPLICIT_VALUE` provenance. Class 1 migrates to Division 2.
When the stream did not record an automatic flange selection, its stored flange class is retained
as a fixed, unverified selection because its original selection provenance is unavailable. The export labels it `LEGACY_STORED_SELECTION_UNVERIFIED`.
Review the new pressure/temperature case and deliberately call `selectFlangeClass()` or
`setFlangeClass(...)`; later setters do not silently replace that migrated selection.

The strict migration APIs are `setAllowableStress`, `setTestPressureBasis`,
`setTestAllowableStressRatio`, `setStressLimits`, `setTemperatureDeratingTable`,
`setBendRadiusRequirement`/`setFieldColdBendTable`, and `setClass1Division`. For the integrated
`PipelineMechanicalDesign` wrapper, configure these through `getCalculator()` before invoking the
corresponding calculation. Confirm the calculator's material and temperature match the wrapper's
final synchronized inputs before supplying an allowable stress.

---

## Database Integration

### Loading Design Parameters

```java
PipelineMechanicalDesign design = new PipelineMechanicalDesign(pipe);
design.setCompanySpecificDesignStandards("Equinor");
design.setDesignStandardCode("DNV-OS-F101");
design.setMaterialGrade("X65");

// Load from database
design.readDesignSpecifications();

// This queries:
// 1. MaterialPipeProperties - SMYS/SMTS
// 2. TechnicalRequirements_Process - Company factors
// 3. dnv_iso_en_standards - DNV safety class factors
// 4. norsok_standards - Additional requirements
```

### Database Tables

| Table | Content |
|-------|---------|
| `MaterialPipeProperties` | API 5L grade properties |
| `TechnicalRequirements_Process` | Company design parameters |
| `TechnicalRequirements_Piping` | Piping code requirements |
| `api_standards` | API 5L specifications |
| `asme_standards` | ASME B31 requirements |
| `dnv_iso_en_standards` | DNV/ISO/EN factors |
| `norsok_standards` | NORSOK requirements |

---

## Corrosion Analysis

`PipelineMechanicalDesign` integrates with the `neqsim.process.corrosion` package for CO2 corrosion rate prediction (NORSOK M-506) and material selection (NORSOK M-001).

### Quick Usage

```java
PipelineMechanicalDesign design = (PipelineMechanicalDesign) pipe.getMechanicalDesign();
design.setDesignLifeYears(25);
design.setInhibitorEfficiency(0.0);
design.runCorrosionAnalysis();

double rate = design.getCorrosionRate();                     // mm/yr
String material = design.getRecommendedMaterial();           // e.g. "Carbon steel (CS)"
double ca = design.getRecommendedCorrosionAllowanceMm();     // mm
```

`runCorrosionAnalysis()` automatically extracts temperature, pressure, CO2/H2S mole fractions, and liquid properties from the pipeline's outlet stream. Set the pH and the flow velocity on `getCorrosionModel()`; without a pH it is estimated from the CO2 content. `getCorrosionAssessment()` gives the pH, the factors and any warnings behind the rate. In the JSON report, `corrosionAnalysis_NORSOK_M506` holds this rate and `corrosionScreening_deWaardMilliams` holds the older NeqSim screening rate. The resulting corrosion allowance is applied to the wall thickness calculator.

### Pipeline Convenience Methods

The `Pipeline` base class provides shortcut methods that delegate to `PipelineMechanicalDesign`:

```java
pipe.setDesignLifeYears(25);
pipe.setInhibitorEfficiency(0.80);
pipe.runCorrosionAnalysis();

pipe.getCorrosionRate();                    // mm/yr
pipe.getRecommendedMaterial();              // material grade
pipe.getRecommendedCorrosionAllowanceMm();  // CA in mm
```

### Detailed Documentation

See the [Corrosion Analysis Module](corrosion/) for full API reference:

| Document | Description |
|----------|-------------|
| [Corrosion Module Overview](corrosion/) | Package overview and quick start |
| [NORSOK M-506 API](corrosion/norsok_m506_corrosion_rate) | CO2 corrosion rate model |
| [NORSOK M-001 API](corrosion/norsok_m001_material_selection) | Material selection |
| [Pipeline Integration](corrosion/pipeline_corrosion_integration) | Integration workflow |

### Existing metal-loss defects

Corrosion-rate prediction and remaining-strength assessment are different workflows.
`NorsokM506CorrosionDesignKernel` predicts a simplified CO2 corrosion rate and projected uniform
wall loss. For an inspected isolated longitudinal metal-loss defect under internal pressure, use
`DnvRpF101CorrodedPipelineScreeningKernel` with verified measured geometry, depth allowance,
material strength, pressure basis, and caller-controlled factor. See the
[DNV-RP-F101 isolated metal-loss guide](mechanical_design/dnv_rp_f101_corroded_pipeline).

For CO2 pipeline transport work on the current `DNV-RP-F104 2021-02+AMD:2021-09` basis, use
`DnvRpF104Co2PipelineEnvelopeScreeningKernel` to compare a verified composition and ordered
pressure-temperature profile with project-controlled composition limits, composition-specific
single-phase pressure boundaries, MAOP, and design temperatures. The typed screen and its
cross-lifecycle requirement pack do not replace DNV-ST-F101 structural design, fracture control,
materials/corrosion qualification, construction, operation, safety, or requalification. See the
[DNV-RP-F104 CO2 pipeline guide](mechanical_design/dnv_rp_f104_co2_pipeline).

For exposed or buried submarine-pipeline pipe-soil interaction on the current
`DNV-RP-F114 2021-05` basis, use `DnvRpF114PipeSoilInteractionScreeningKernel` to compare verified,
externally established vertical, axial, and lateral design actions with caller-controlled
resistances. NeqSim burial depth and soil thermal resistance are not geotechnical resistance
models. Site investigation, soil interpretation, load-displacement response, cyclic/time effects,
uncertainty, structural actions, and the F109/F110/F105/ST-F101 interfaces remain external. See the
[DNV-RP-F114 pipe-soil interaction guide](mechanical_design/dnv_rp_f114_pipe_soil_interaction).

For global-buckling response-envelope screening on the current
`DNV-RP-F110 2019-09+AMD:2021-09` basis, use
`DnvRpF110GlobalBucklingResponseScreeningKernel` with responses from a verified external global
structural model and caller-controlled force, strain, displacement, and feed-in limits. The kernel
does not calculate buckling initiation or prevention, pipe-soil response, imperfections, triggers,
buckle sharing, or local capacity. All F109/F114/F105 interfaces and complete DNV-ST-F101 checks
remain external. See the
[DNV-RP-F110 global-buckling guide](mechanical_design/dnv_rp_f110_global_buckling).
Do not infer inspected defect dimensions from the M-506 rate output. The RP-F101 screen does not
handle interacting or complex defects, combined longitudinal compression, cracking, probabilistic
assessment, repair, or fitness-for-service approval. It also does not replace DNV-ST-F101 pressure
containment, collapse, propagation/local buckling, interaction, fatigue, pressure-case, de-rating,
safety-class, ovality, fabrication, or installation-strain checks.

---

## Examples

### Example 1: Onshore Gas Pipeline (ASME B31.8)

```java
import neqsim.process.mechanicaldesign.pipeline.*;

// Create calculator
PipeMechanicalDesignCalculator calc = new PipeMechanicalDesignCalculator();

// Set design conditions
calc.setDesignPressure(10.0, "MPa");
calc.setDesignTemperature(60.0);
calc.setOuterDiameter(0.762, "m");  // 30 inch
calc.setMaterialGrade("X65");
calc.setPipelineLength(100000.0);  // 100 km

// Set design code
calc.setDesignCode(PipeMechanicalDesignCalculator.ASME_B31_8);
calc.setLocationClass(2);  // Route-study class supplied by the project
calc.setTestPressureBasis(1.25, "water", "project-screening", "Synthetic project Class 2 test factor");
calc.setStressLimits(0.9, 0.9, "Synthetic project operating-case stress limits");

// Calculate
double tMin = calc.calculateMinimumWallThickness();
double maop = calc.calculateMAOP();
double testP = calc.calculateTestPressure();

System.out.println("=== ASME B31.8 Design ===");
System.out.println("Minimum wall thickness: " + (tMin * 1000) + " mm");
System.out.println("MAOP: " + (maop * 10) + " bar");
System.out.println("Test pressure: " + (testP * 10) + " bar");

// Stress analysis
double hoop = calc.calculateHoopStress(calc.getDesignPressure());
double vonMises = calc.calculateVonMisesStress(calc.getDesignPressure(), 40.0, true);

System.out.println("Hoop stress: " + hoop + " MPa (" + (100*hoop/calc.getSmys()) + "% SMYS)");
System.out.println("Von Mises stress: " + vonMises + " MPa");
System.out.println("Supplied stress limits pass: " + calc.isDesignSafe());
```

### Example 2: Subsea Pipeline (DNV-OS-F101)

```java
// Create calculator
PipeMechanicalDesignCalculator calc = new PipeMechanicalDesignCalculator();

// Set design conditions
calc.setDesignPressure(20.0, "MPa");
calc.setDesignTemperature(80.0);
calc.setOuterDiameter(0.508, "m");  // 20 inch
calc.setMaterialGrade("X65");
calc.setPipelineLength(50000.0);  // 50 km

// DNV design code
calc.setDesignCode(PipeMechanicalDesignCalculator.DNV_OS_F101);
calc.setWaterDepth(350.0);
calc.setInstallationMethod("S-lay");

// Coating and concrete
calc.setCoatingType("3LPE");
calc.setCoatingThickness(0.003);  // 3mm
calc.setConcreteCoatingThickness(0.050);  // 50mm CWC

// Calculate
double tMin = calc.calculateMinimumWallThickness();
calc.setNominalWallThickness(Math.ceil(tMin * 1000) / 1000.0 + 0.002);  // Round up + 2mm

// Hydrostatic external pressure only
double Pe = calc.calculateExternalPressure();

System.out.println("=== DNV-OS-F101 Design ===");
System.out.println("Minimum wall thickness: " + (tMin * 1000) + " mm");
System.out.println("External pressure: " + Pe + " MPa");

// Weight and buoyancy
calc.calculateWeightsAndAreas();
double submerged = calc.calculateSubmergedWeight(800.0);  // Oil @ 800 kg/m³

System.out.println("Steel weight: " + calc.getSteelWeightPerMeter() + " kg/m");
System.out.println("Total dry weight: " + calc.getTotalDryWeightPerMeter() + " kg/m");
System.out.println("Submerged weight: " + submerged + " kg/m");

// Free span analysis
double spanLength = calc.calculateAllowableSpanLength(0.5);  // 0.5 m/s current
System.out.println("Allowable span length: " + spanLength + " m");
```

### Example 3: Complete Cost Estimation

```java
// Create calculator with full specifications
PipeMechanicalDesignCalculator calc = new PipeMechanicalDesignCalculator();
calc.setDesignPressure(15.0, "MPa");
calc.setOuterDiameter(0.508, "m");
calc.setMaterialGrade("X65");
calc.setDesignCode(PipeMechanicalDesignCalculator.DNV_OS_F101);
calc.setPipelineLength(50000.0);

// Installation parameters
calc.setInstallationMethod("S-lay");
calc.setWaterDepth(350.0);
calc.setNumberOfFlangePairs(10);
calc.setNumberOfValves(5);

// Coatings
calc.setCoatingType("3LPE");
calc.setCoatingThickness(0.003);
calc.setConcreteCoatingThickness(0.050);

// Calculate everything
calc.calculateMinimumWallThickness();
calc.calculateWeightsAndAreas();
calc.calculateJointsAndWelds();
calc.selectFlangeClass();
calc.calculateProjectCost();
calc.calculateLaborManhours();

// Print cost summary
System.out.println("=== COST ESTIMATION ===");
System.out.println("Total pipeline weight: " + calc.getTotalPipelineWeight()/1000 + " tonnes");
System.out.println("Number of joints: " + calc.getNumberOfJoints());
System.out.println("Number of welds: " + calc.getNumberOfFieldWelds());
System.out.println();
System.out.println("Direct Costs:");
System.out.println("  Steel: $" + String.format("%,.0f", calc.getSteelMaterialCost()));
System.out.println("  Coating: $" + String.format("%,.0f", calc.getCoatingCost()));
System.out.println("  Installation: $" + String.format("%,.0f", calc.getInstallationCost()));
System.out.println("  Total Direct: $" + String.format("%,.0f", calc.getTotalDirectCost()));
System.out.println();
System.out.println("Total Project Cost: $" + String.format("%,.0f", calc.getTotalProjectCost()));
System.out.println("Labor manhours: " + String.format("%,.0f", calc.getTotalLaborManhours()));

// Generate BOM
System.out.println("\n=== BILL OF MATERIALS ===");
List<Map<String, Object>> bom = calc.generateBillOfMaterials();
for (Map<String, Object> item : bom) {
    System.out.printf("%-25s %8s %-10s $%,15.0f%n",
        item.get("item"),
        item.get("quantity"),
        item.get("unit"),
        item.get("totalCost_USD"));
}
```

### Example 4: Integration with Process Simulation

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.mechanicaldesign.pipeline.PipelineMechanicalDesign;

// Create fluid
SystemSrkEos gas = new SystemSrkEos(303.15, 150.0);
gas.addComponent("methane", 0.92);
gas.addComponent("ethane", 0.05);
gas.addComponent("propane", 0.03);
gas.setMixingRule("classic");

// Create stream
Stream inlet = new Stream("Inlet", gas);
inlet.setFlowRate(20.0, "MSm3/day");
inlet.run();

// Create pipeline
AdiabaticPipe pipeline = new AdiabaticPipe("Export Pipeline", inlet);
pipeline.setLength(100000.0, "m");
pipeline.setDiameter(0.762, "m");
pipeline.run();

// Initialize mechanical design
pipeline.initMechanicalDesign();
PipelineMechanicalDesign design = (PipelineMechanicalDesign) pipeline.getMechanicalDesign();

// Configure design
design.setMaxOperationPressure(150.0);  // bara
design.setMaxOperationTemperature(60.0);  // °C
design.setMaterialGrade("X65");
design.setLocationClass("Class 2");
design.setDesignStandardCode("ASME-B31.8");
design.setCompanySpecificDesignStandards("Equinor");

// Run design
design.readDesignSpecifications();
design.calcDesign();

// Get complete report
String jsonReport = design.toJson();
System.out.println(jsonReport);
```

---

## Related Documentation

- [Pipeline Simulation](equipment/pipeline_simulation) - Flow modeling
- [Mechanical Design Standards](mechanical_design_standards) - Standard details
- [Mechanical Design Database](mechanical_design_database) - Database tables
- [Mechanical Design Framework](mechanical_design) - Overall framework
