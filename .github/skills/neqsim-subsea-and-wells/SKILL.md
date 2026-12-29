---
name: neqsim-subsea-and-wells
description: "Subsea systems, DNV-RP-F109 on-bottom stability, DNV-RP-F105 free span, DNV-RP-F101 corroded pipe, well design, SURF cost and tieback analysis with NeqSim. USE WHEN: designing subsea fields, screening pipeline/cable/umbilical stability or metal loss, sizing flowlines and umbilicals, estimating well cost, casing design, comparing tiebacks, or configuring trees, manifolds, boosters and risers."
last_verified: "2026-12-27"
---

# NeqSim Subsea & Wells Skill

Reference for subsea production system design, well mechanical design, SURF cost
estimation, and tieback analysis using NeqSim.

For platform-drilled extended-reach wells (reach, torque and drag, slot and riser census) see the
community skill `neqsim-erd-reach-screening`; NeqSim has no torque-and-drag class yet (NIP-1).
For 3D well paths, position uncertainty and ISCWSA separation-factor anti-collision against offset
wells (slot occupancy, sidetrack parent exit, target pull-back) see the community skill
`neqsim-well-trajectory-anticollision`; NeqSim has no wellbore-positioning class.

---

## General well/SURF network integration

Load `neqsim-pipeline-and-terminal-networks` for arbitrary gathering/injection
pressure-flow topology and mixed pipe fidelity. See
`docs/fielddevelopment/SURF_NETWORK_INTEGRATION.md` for the current source audit.
Keep mechanical/design equipment as geometry and cost owners; use the existing
LoopedPipeNetwork for detailed steady hydraulics and TwoFluidPipeNetwork for its
bounded storage-node transient scope. Architecture builders and PLEM/template
labels alone do not establish pressure-flow or conservation qualification.

For the pressure balance of wells through templates, flowlines and risers to a host, including dead and shut-in
wells, the reservoir-to-host temperature profile and the JSON entry point `WellNetworkJsonSolver.solve`, see the
"Well networks" section of that skill.

`LineDesign.designCode(...)` selects a legacy screening code and accepts the constant or its written form
(`"DNV-OS-F101"`, `"ASME B31.8"`). `"DNV-ST-F101"` is rejected with a message: attach the current limit states with
`dnvStF101Input(...)`. A mechanical design, its cost estimate and its design standards can now be hashed and
printed; `hashCode()` used to recurse without end.

## Subsea Development Architecture

A typical subsea development consists of:

```
Reservoir → Wells → Subsea Trees → Jumpers → Manifold → Flowlines → Riser → Host
                                                    ↑
                                            Umbilical (power, control, chemicals)
```

### Equipment Classes in NeqSim

| Equipment | NeqSim Class | Package |
|-----------|-------------|---------|
| Subsea well | `SubseaWell` | `process.equipment.subsea` |
| Christmas tree | `SubseaTree` | `process.equipment.subsea` |
| Manifold | `SubseaManifold` | `process.equipment.subsea` |
| Subsea booster | `SubseaBooster` | `process.equipment.subsea` |
| Jumper | `SubseaJumper` | `process.equipment.subsea` |
| Flowline | `SimpleFlowLine` | `process.equipment.subsea` |
| Flexible riser | `FlexiblePipe` | `process.equipment.subsea` |
| Steel/rigid riser | `SimpleFlowLine` | `process.equipment.subsea` |
| Umbilical | `Umbilical` (design and drawings: skill `neqsim-umbilical-design`) | `process.equipment.subsea` |
| PLET | `PLET` | `process.equipment.subsea` |
| PLEM | `PLEM` | `process.equipment.subsea` |
| Floating production | `FloatingSubstructure` | `process.equipment.subsea` |
| Mooring | `MooringSystem` | `process.equipment.subsea` |

`SubseaBooster` runs a NeqSim `Compressor` or `Pump`. The pressure setting given last decides the discharge pressure
(`setOutletPressure`, `setPressureRatio` or `setDifferentialPressure`), and `getPower("MW")` is the shaft power. NeqSim
3.32.0 and older ignore the ratio and the differential pressure and give a wrong power: use `Compressor` or `Pump` there.

`MooringSystem` is a check of lines at rest, without waves, vessel motion, current on the line or stretch. For chain and
wire rope it calculates the tension from the horizontal force and the weight of the hanging line. Set
`setPretensionHorizontalForce` to get the offset; without it the offset is an upper limit. For polyester and
chain-polyester-chain, `setDesignVerticalForce` is an input: check `isVerticalForceSufficient()`. Stiffness and offset are
`NaN` for these. NeqSim 3.32.0 and older leave out the line weight, so the safety factor is too high (5.87 in place of
2.73 in 1,000 m of water): use `T = H + w h` there, and do not use the stiffness and the offset. See
`docs/process/equipment/subsea_equipment.md`.

---

## Well Design

### Casing Design (API 5C3 / NORSOK D-010)

```java
SubseaWell well = new SubseaWell("Producer-1", stream);
well.setWellType(SubseaWell.WellType.OIL_PRODUCER);
well.setCompletionType(SubseaWell.CompletionType.CASED_PERFORATED);
well.setRigType(SubseaWell.RigType.SEMI_SUBMERSIBLE);
well.setWellLocationType(WellCostEstimator.WellLocationType.SUBSEA_WET_TREE);

// Geometry
well.setMeasuredDepth(3800.0);
well.setTrueVerticalDepth(3200.0);
well.setWaterDepth(350.0);
well.setMaxWellheadPressure(345.0);
well.setReservoirPressure(400.0);

// Casing program
well.setConductorOD(30.0);          well.setConductorDepth(100.0);
well.setSurfaceCasingOD(20.0);       well.setSurfaceCasingDepth(800.0);
well.setIntermediateCasingOD(13.375); well.setIntermediateCasingDepth(2500.0);
well.setProductionCasingOD(9.625);    well.setProductionCasingDepth(3800.0);
well.setTubingOD(5.5);
well.setTubingWeight(23.0);
well.setTubingGrade("L80");

// Barrier elements (NORSOK D-010 two-barrier principle)
well.setPrimaryBarrierElements(3);
well.setSecondaryBarrierElements(3);
well.setHasDHSV(true);

// Drilling schedule & costs
well.setDrillingDays(45.0);
well.setCompletionDays(25.0);
well.setRigDayRate(540000.0);

// Mechanical design
well.initMechanicalDesign();
WellMechanicalDesign design = (WellMechanicalDesign) well.getMechanicalDesign();
design.calcDesign();
design.calculateCostEstimate();

// Results
double burstDF = design.getProductionCasingBurstDF();     // >= 1.10
double collapseDF = design.getProductionCasingCollapseDF(); // >= 1.00
double tensionDF = design.getProductionCasingTensionDF();   // >= 1.60
boolean barrierOk = design.isBarrierVerificationPassed();
double totalCost = design.getTotalCostUSD();
String json = design.toJson();
```

### Dry vs Wet Wells

Use `WellCostEstimator.WellLocationType` to distinguish subsea wet-tree wells
from platform dry-tree wells. The same flag is carried by `SubseaWell` and fed
into `WellMechanicalDesign.calculateCostEstimate()`.

```java
SubseaWell wetWell = new SubseaWell("Subsea producer", stream);
wetWell.setWellLocationType(WellCostEstimator.WellLocationType.SUBSEA_WET_TREE);

SubseaWell dryWell = new SubseaWell("Platform producer", stream);
dryWell.setWellLocationType(WellCostEstimator.WellLocationType.PLATFORM_DRY_TREE);
```

### API 5CT Casing Grades

| Grade | SMYS (MPa) | Typical Use |
|-------|-----------|-------------|
| H40 | 276 | Conductor |
| K55 | 379 | Surface casing |
| N80 / L80 | 552 | Intermediate casing, tubing |
| C90 | 621 | Sour service (H2S) |
| P110 | 758 | Production casing (high pressure) |
| Q125 | 862 | Ultra-deep / HP-HT |

### NORSOK D-010 Design Factors

| Check | Minimum DF | Formula |
|-------|-----------|---------|
| Burst | 1.10 | DF = Burst_rating / (P_internal - P_external) |
| Collapse | 1.00 | DF = Collapse_rating / (P_external - P_internal) |
| Tension | 1.60 | DF = Yield_strength / Axial_load |
| Triaxial (VME) | 1.25 | Von Mises equivalent stress check |

---

## SURF Cost Estimation

### SURFCostEstimator

```java
SURFCostEstimator surf = new SURFCostEstimator();
surf.setRegion(SubseaCostEstimator.Region.NORWAY);
surf.setNumberOfWells(4);
surf.setWaterDepthM(350.0);          // m
surf.setTreePressureRatingPsi(10000);
surf.setTreeBoreSizeInches(6.0);
surf.setHorizontalTrees(true);
surf.setManifoldSlots(4);
surf.setNumberOfPLETs(2);
surf.setNumberOfPLEMs(1);
surf.setNumberOfJumpers(4);
surf.setJumperLengthM(30.0);
surf.setUmbilicalLengthKm(27.0);
surf.setUmbilicalHydraulicLines(8);
surf.setUmbilicalChemicalLines(2);
surf.setUmbilicalElectricalCables(2);
surf.setIncludeRisers(true);
surf.setFlexibleRiser(true);
surf.setRiserDiameterInches(12.0);
surf.setRiserLengthM(525.0);
surf.setInfieldFlowlineLengthKm(8.0);
surf.setExportPipelineLengthKm(25.0);
surf.setExportPipelineDiameterInches(12.0);
surf.setContingencyPct(0.35);        // FRACTION, not a percent - see the warning below

surf.calculate();
double surfCapex = surf.getTotalSURFCostUSD();
double subseaHardware = surf.getSubseaCostUSD();
double umbilicals = surf.getUmbilicalCostUSD();
double risers = surf.getRiserCostUSD();
double flowlines = surf.getFlowlineCostUSD();
List<Map<String, Object>> lineItems = surf.getLineItems();
```

### WARNING: `setContingencyPct` takes a FRACTION, not a percent

Despite the `Pct` in the name, both `SURFCostEstimator.setContingencyPct` and
`WellCostEstimator.setContingencyPct` multiply the subtotal by the value **as given**:

```java
est.setContingencyPct(30.0);   // WRONG - contingency = 30 x subtotal
est.setContingencyPct(0.30);   // RIGHT - contingency = 0.30 x subtotal
```

The symptom is a cost that is roughly 100x too large and still looks internally
consistent, e.g. a subsea gas well at 2 295 MUSD instead of 96 MUSD. Always sanity-check
the result against `getCostBreakdown()` / `getLineItems()`, where the reported
`contingencyPct` field shows the value actually applied.

### Regional Cost Factors

`SubseaCostEstimator` applies these factors once to all reported monetary costs
and BOM rates relative to GOM. Region changes revalue an existing estimate and
preserve quantities, vessel days and manhours; repeated setters do not compound.
The default constructor selects NORWAY. The factors and baseline labor/vessel
rates are Java screening assumptions; `SubseaLaborRates.csv` and
`SubseaVesselRates.csv` are reference tables, not consumed data sources.


| Region | Factor | Basis |
|--------|--------|-------|
| Norway (NCS) | 1.35 | Uniform screening cost factor |
| UK (UKCS) | 1.25 | Uniform screening cost factor |
| Gulf of Mexico | 1.00 | Reference |
| Brazil (pre-salt) | 0.85 | Uniform screening cost factor |
| West Africa | 1.10 | Uniform screening cost factor |

---

## Tieback Analysis

### Workflow

1. Define the satellite field (reservoir, fluid, wells)
2. Define candidate host facilities with available capacity
3. Configure tieback options (distance, diameter, insulation, boosting)
4. Screen flow assurance (hydrate margin, arrival temperature, pressure drop)
5. Estimate SURF CAPEX for each option
6. Rank by NPV or unit technical cost

### Usage

```java
FieldConcept discovery = FieldConcept.builder("Satellite")
    .reservoir(ReservoirInput.richGas().resourceEstimate(30.0, "GSm3").recoveryFactor(0.70).build())
    .wells(WellsInput.builder().producerCount(4).ratePerWell(1.5, "MSm3/d").tubeheadPressure(180.0).build())
    .infrastructure(InfrastructureInput.subseaTieback().waterDepth(350.0).build()).build();

List<HostFacility> hosts = Arrays.asList(
    HostFacility.builder("Platform A").location(61.18, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
        .minTieInPressure(60.0).build(),
    HostFacility.builder("Platform B").location(61.81, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
        .minTieInPressure(60.0).build());

TiebackReport report = new TiebackAnalyzer().analyze(discovery, hosts, 61.0, 3.0);
TiebackOption best = report.getBestFeasibleOption();
String table = report.getSummary();
```

- Give the rate per well in `Sm3/d` or `MSm3/d` for gas, and in `bbl/d` or `Sm3/d` for oil. Other units give an error.
- With more than one host, each host gets the distance from its own coordinates. The tie-back length in the concept is
  used for a single host, or when a location is missing. `getDistanceBasis()` tells which one was used.
- Production stops at the resource estimate times the recovery factor. `getProductionBasis()` tells whether the wells or
  the volume limit it.
- `Hydraulics` is `CHECK` when the arrival conditions did not pass. Such a host is still ranked by value, so read the
  reason in the summary before you recommend it.

---

## Subsea System Configuration

### Complete Subsea Layout

```java
SubseaProductionSystem subseaSystem = new SubseaProductionSystem("Field Layout");
subseaSystem.setArchitecture(SubseaProductionSystem.SubseaArchitecture.MANIFOLD_CLUSTER);
subseaSystem.setWellCount(6);
subseaSystem.setManifoldCount(2);          // 2 manifolds x 3 wells
subseaSystem.setWaterDepthM(400.0);
subseaSystem.setTiebackDistanceKm(30.0);   // km to host
subseaSystem.setUmbilicalLengthKm(32.0);   // slightly longer routing
subseaSystem.setFlowlineDiameterInches(12.0);
subseaSystem.setTubingDiameterInches(6.0);
subseaSystem.setCostRegion(SubseaCostEstimator.Region.NORWAY);
subseaSystem.setWellLocationType(WellCostEstimator.WellLocationType.SUBSEA_WET_TREE);
subseaSystem.setIncludeRisers(true);
subseaSystem.setFlexibleRiser(true);
subseaSystem.setProductionRiserCount(1);
subseaSystem.setReservoirDevelopmentCostMusd(25.0);
subseaSystem.setReservoirFluid(reservoirFluid);

subseaSystem.build();
subseaSystem.run();

int treeCount = subseaSystem.getTrees().size();
int jumperCount = subseaSystem.getJumpers().size();
int manifoldCount = subseaSystem.getManifolds().size();
int pletCount = subseaSystem.getPLETs().size();
int plemCount = subseaSystem.getPLEMs().size();
int umbilicalCount = subseaSystem.getUmbilicals().size();
int flexibleRiserCount = subseaSystem.getRisers().size();
int steelRiserCount = subseaSystem.getSteelRisers().size();

SubseaProductionSystem.SubseaSystemResult result = subseaSystem.getResult();
double surfCapexMusd = result.getTotalSubseaCapexMusd();
double wellsMusd = result.getWellCostMusd();
double reservoirMusd = result.getReservoirCostMusd();
double developmentCapexMusd = result.getTotalDevelopmentCapexMusd();
```

`SubseaProductionSystem.build()` creates the main process and design equipment:
`SubseaWell`, `SubseaTree`, `SubseaJumper`, `SubseaManifold`, `PLET`, `PLEM`,
`SimpleFlowLine`, `Umbilical`, and risers. With `setFlexibleRiser(true)` risers
are generated as `FlexiblePipe`; with `setFlexibleRiser(false)` steel/rigid
risers are generated as vertical `SimpleFlowLine` unit operations. All of these
classes expose mechanical design objects, and `SURFCostEstimator` includes trees,
manifolds, PLETs, PLEMs, jumpers, umbilicals, risers, flowlines, and pipelines in
the SURF CAPEX. The result separates SURF, well, reservoir, and total development
CAPEX.

Check `subseaSystem.getLineVelocities()` after the run: `getWarning()` tells when a
flowline or riser is below 0.1 m/s or above the API RP 14E erosional velocity.
`getArrivalPressureBara()` is at the end of the flowline on the seabed; the pressure
at the host is the outlet of the riser. In MCP, `runReservoir` with `action: subsea`
reports the same as `lines`, `risers` and `warnings`.

---

## Flowline and Pipeline Sizing

### Size selection (API RP 14E)

Do not hand-roll the erosional sweep. `FlowlineSizeSelector` returns the smallest
standard size that passes, with every candidate and its utilisation:

```java
FlowlineSizeSelector selector = new FlowlineSizeSelector()
    .setBasisFromFluid(fluidAtArrivalConditions, 16.13)   // kg/s
    .setWallThickness(0.0159);
Map<String, Object> selected = selector.select();   // null when nothing passes
```

**Evaluate at the least-dense condition — normally the arrival, not the inlet.**
The erosional velocity is $v_e = 1.22c/\sqrt{\rho}$, so the lowest density gives
the lowest limit and the highest velocity. Sizing on inlet density under-sizes
the line.

### Use the two-fluid model for a wellstream

`PipeBeggsAndBrills` is a correlation fitted on small-diameter air-water
laboratory loops at liquid fractions around 1-2% and above. A wet-gas tie-back
runs well below that, where the two-phase friction multiplier is extrapolated
and over-predicts pressure drop substantially. **Prefer `TwoFluidPipe` for
wellstream and wet-gas lines**, and always assert both convergence conditions:

```java
pipe.run();
if (!pipe.isSteadyStateConverged() || pipe.getSteadyStateIterationsUsed() <= 1) {
  // A single-iteration exit means the pressure profile was frozen on the inlet
  // densities and never picked up the flash. Reject the result.
}
```

`MultiphaseFlowIntegrator` defaults to `HydraulicModel.TWO_FLUID`; switch to
`BEGGS_BRILL` only for a fast check on a liquid-dominated line.

### Route geometry from a survey

`RouteProfile` converts survey data once and feeds either model. Depths are
positive downwards as surveyed, elevations negative downwards as the models
expect:

```java
RouteProfile route = RouteProfile.fromDepths(kpMetres, depthMetres)
    .withRiser(216.0, 25.0)
    .resample(60);
route.applyTo(twoFluidPipe);            // sets sections, lengths, elevations
route.getLowPointKp();                  // terrain-slug traps
```

`getElevationProfile()` has one more entry than `getSectionLengths()` — that
off-by-one is what `TwoFluidPipe.setElevationProfile` requires.

### Solving for the required inlet pressure

The host imposes an arrival pressure; the question is what inlet the reservoir
must supply. Both pipe models march forward from a fixed inlet, so use the
solver rather than bisecting by hand:

```java
pipe.setCalculationMode(PipeBeggsAndBrills.CalculationMode.CALCULATE_INLET_PRESSURE);
pipe.setOutletPressure(70.0, "bara");
pipe.run();
double requiredInlet = pipe.getSolvedInletPressure();
```

### Shut-in wellhead pressure sets the design pressure

Start the containment design here, not at the flowing pressure:

```java
double shutIn = well.calculateShutInWellheadPressure(reservoirFluid, 40.0, 60);
```

The static column is re-flashed at each step so density follows pressure and
temperature; a single-density estimate over-predicts the drop badly for gas. The
result decides whether the line is rated for full shut-in or protected by HIPPS
— and that choice feeds straight into the cooldown design below.

### Steady-State Pipe Flow

```java
// Beggs & Brill multiphase correlation
PipeBeggsAndBrills pipeline = new PipeBeggsAndBrills("Export Line", feedStream);
pipeline.setLength(50000.0);           // m
pipeline.setDiameter(0.508);           // m (20 inch)
pipeline.setPipeWallRoughness(5e-5);   // m
pipeline.setAngle(0.0);               // horizontal
pipeline.setNumberOfIncrements(50);

// With formation temperature gradient (subsea/buried)
pipeline.setFormationTemperatureGradient(4.0, -0.03, "C");
// 4°C at seabed, -0.03 °C/m depth gradient

pipeline.run();
double pressureDrop = feedStream.getPressure() - pipeline.getOutletPressure();
double arrivalTemp = pipeline.getOutletTemperature() - 273.15;  // °C
```

### Free-span screening (DNV-RP-F105)

For an explicit current `DNV-RP-F105 2025-12` basis, use
`DnvRpF105FreeSpanScreeningKernel`. Supply surveyed span/pipe geometry, a separate hydrodynamic
diameter, accepted effective modal mass and axial force, normal current/wave inputs, and verified
project response triggers. The kernel reports a simply supported first-mode frequency and common
dimensionless groups only.

Do not use `PipeMechanicalDesignCalculator.calculateAllowableSpanLength(...)` as F105 evidence. It
is a legacy fixed-assumption estimate with fallback/cap behavior. Do not turn the typed kernel's
caller-controlled response triggers into PASS/FAIL against DNV: soil and span-shoulder stiffness,
multi-span interaction, detailed VIV/direct-wave response, ULS/FLS, fatigue, monitoring, and
intervention remain a controlled external assessment.

### Corroded-pipeline screening (DNV-RP-F101)

For an explicit current `DNV-RP-F101 2019-09+AMD:2025-09` basis, use
`DnvRpF101CorrodedPipelineScreeningKernel` only for one verified isolated longitudinal metal-loss
defect under internal pressure. Supply assessment wall thickness, measured maximum depth and axial
length, caller-controlled depth allowance, characteristic ultimate tensile strength,
internal/external absolute pressures, and a verified project-controlled pressure factor.

Keep interacting/complex defects, combined longitudinal compression, probabilistic and inspection-
accuracy models, corrosion growth, crack/dent/gouge/blister or weld damage, repair, inspection
interval, and fitness-for-service approval external. M-506 rate prediction is not inspected defect
sizing. RP-F101 does not replace DNV-ST-F101 pressure containment, collapse, propagation/local
buckling, interaction, fatigue, pressure cases, de-rating, safety class, ovality, fabrication, or
installation-strain checks.

### Pipeline Mechanical Design

```java
AdiabaticPipe pipe = new AdiabaticPipe("Pipeline", feedStream);
pipe.setLength(50000.0);
pipe.setDiameter(0.508);

PipelineMechanicalDesign mechDesign =
    (PipelineMechanicalDesign) pipe.getMechanicalDesign();
mechDesign.setMaxOperationPressure(150.0);
mechDesign.setMaterialGrade("X65");
mechDesign.setDesignStandardCode("DNV-OS-F101");
mechDesign.calcDesign();

double wallThickness = mechDesign.getWallThickness();  // mm
String report = mechDesign.toJson();
```

### DNV-RP-F109 On-Bottom Stability Screening

Use `DnvRpF109OnBottomStabilityKernel` for typed, fail-closed vertical and lateral
screening of a pipeline, cable, or umbilical. The exact supported edition is
`2021-05+AMD 2025-09`. Supply every project coefficient, factor, soil resistance,
environmental load case, and submerged weight explicitly; there are no numerical
project defaults.

Build `DnvRpF109OnBottomStabilityInput` with the exact edition, matching asset and
equipment types, geometry, engineering-basis reference, and one or more explicit
`LoadCase` values. Call `DnvRpF109OnBottomStabilityKernel.calculate(input,
context)` and retain its readiness findings and full input provenance. See
`docs/process/dnv_rp_f109_on_bottom_stability.md` for the complete Java pattern.

The absolute-static route separately checks static flotation from specific gravity,
normal Morison drag/inertia and hydrodynamic lift, then checks horizontal demand against friction plus explicit
passive soil resistance. External-response routes check supplied displacement at
0.5D, 10D, or a project limit, and require affirmative response-model validity plus
a traceable basis. `EXTERNAL_REQUIRED_WEIGHT` instead checks a qualified external
required submerged weight against the actual weight and retains that requirement in
the case result. NeqSim does not reproduce generalized design tables, generate
dynamic response, qualify pipe-soil inputs, or claim DNV conformity. Treat every
result, including a pass, as `CALCULATED_REVIEW_REQUIRED`.

The public StableLines v1.7 Appendix A regressions check the 2017-era static-flotation
equation and its rounded 284 N/m minimum submerged weight, then import the KP 0 empty
and operating required weights as external evidence. They do not qualify the
supported edition, environmental transformations, generalized tables, soils, or response methods.

---

## Flowline Cooldown and No-Touch Time

### CRITICAL: the fluid must carry water

Without water no hydrate temperature can be calculated, so `SurfCooldownAnalyzer`
reports `NOT_EVALUATED`, a no-touch time of NaN, and the reason in
`getVerdictReason()`. It cannot tell a deliberately dry gas from a **wet** line whose
fluid file has no water component. A design workflow should stop on it:

```java
analyzer.isWaterPresent();        // false for a dry gas AND for the wrong file
analyzer.setRequireWater(true);   // design workflows: throw instead
```

`TiebackThermalDesign` sets `setRequireWater(true)` by default.

Add water through NeqSim's own path, which sets the water kij and enables the
VLLE flash — **not** a bare `addComponent`:

```java
SystemInterface wet = EclipseFluidReadWrite.read(file, true);     // kij 0.5
EclipseFluidReadWrite.addWaterToFluid(existingFluid, 0.5);        // in place
```

And never call `setMixingRule` after `EclipseFluidReadWrite.read`: `read`
installs the mixing rule and the file's BIC block, and `setMixingRule` reloads
database kij, silently discarding the characterisation's regressed values.

### Wall thickness and insulation are coupled

The steel wall is part of the cooldown thermal mass. Thinning the wall — typically
by crediting HIPPS so the line need not be rated for full shut-in — removes
stored heat and **lengthens** the insulation needed for the same no-touch time.

A worked case: full shut-in required a 22.2 mm wall, and 75 mm of insulation
comfortably exceeded an 8 h target. HIPPS dropped the wall to 14.3 mm, and the
same 75 mm then gave only 7.9 h. Use `TiebackThermalDesign` to sweep both
together rather than fixing one and then the other:

```java
TiebackThermalDesign design = new TiebackThermalDesign(wetFluid)
    .setWallThicknesses(new double[] {0.0143, 0.0222})
    .setInsulationThicknesses(new double[] {0.050, 0.075, 0.100})
    .setRequiredNoTouchTime(8.0);
design.calculate();
double insulation = design.getRequiredInsulationForWall(14.3);
```

After a planned or unplanned shutdown, an insulated subsea flowline or riser
cools toward the seabed temperature. The **no-touch time** is how long operators
can wait before the fluid reaches the hydrate formation temperature (plus a
safety margin) and remedial action (depressurization, MEG/methanol injection) is
required. NeqSim couples a live fluid to a lumped cooldown engine with
`SurfCooldownAnalyzer`.

```java
// Live fluid carries composition; analyzer auto-extracts density, Cp, hydrate Teq
SurfCooldownAnalyzer analyzer = new SurfCooldownAnalyzer(fluid);  // SystemInterface
analyzer.setInternalDiameter(0.254);        // m
analyzer.setWallThickness(0.0159);          // m
analyzer.setInsulationThickness(0.060);     // m
analyzer.setInsulationConductivity(0.17);   // W/m·K (wet insulation, PP foam)
analyzer.setSeabedTemperature(4.0);         // °C
analyzer.setHydrateMargin(3.0);             // K above hydrate Teq
analyzer.setRequiredNoTouchTimeHours(8.0);  // operational target (optional)

// Either give an overall U-value directly, or let the layer model compute it:
analyzer.setOverallUValue(2.5);             // W/m²·K  (skip for layer calc)

analyzer.calculate();
double noTouch = analyzer.getNoTouchTimeHours();
String verdict = analyzer.getVerdict();     // OK / MARGINAL / CRITICAL / NO_HYDRATE_RISK / NOT_EVALUATED
double hydrateTeqC = analyzer.getHydrateEquilibriumTemperatureK() - 273.15;
double tau = analyzer.getTimeConstantHours();
String json = analyzer.toJson();
```

**How it works:**
- Clones the fluid, runs `TPflash` + `initProperties`, and reads `getDensity("kg/m3")`
  and `getCp("J/kgK")` for the lumped thermal mass.
- Computes the hydrate equilibrium temperature via `hydrateFormationTemperature()`.
  Without water, or when this calculation fails, the verdict is `NOT_EVALUATED`.
- `NO_HYDRATE_RISK` needs the full hydrate margin at the seabed temperature. When the line
  cools into the margin but not to the hydrate temperature, the verdict is `MARGINAL`.
- Delegates the transient to `PipelineCooldownCalculator` (exponential lumped
  cooldown, layer or direct U-value). No-touch time is the time to reach
  `hydrateTeq + margin`.
- Verdict bands: with a required no-touch time, `OK` ≥ required, `MARGINAL` ≥ 0.75×,
  else `CRITICAL`. Without one, `OK` ≥ 12 h, `MARGINAL` ≥ 6 h, else `CRITICAL`.

**Basis:** project thermal-management requirements and API RP 17A subsea-system
context. DNV-RP-F109 is an on-bottom stability document and is not a cooldown or
no-touch-time basis. This is a screening-level lumped model — use a distributed
transient thermal-hydraulic tool for detailed design.

`package`: `neqsim.pvtsimulation.flowassurance` —
`SurfCooldownAnalyzer`, `PipelineCooldownCalculator`.

---

## Artificial Lift Screening

```java
ArtificialLiftScreener alScreener = new ArtificialLiftScreener();
alScreener.setReservoirPressure(250.0);     // bara
alScreener.setWaterDepth(350.0);
alScreener.setGOR(200.0);                   // Sm3/Sm3
alScreener.setWaterCut(0.30);
alScreener.setDepth(3000.0);                // m TVD
alScreener.setProductionRate(5000.0);       // boe/d

// Screen all methods
Map<String, String> recommendations = alScreener.screen();
// Returns: {"ESP": "RECOMMENDED", "Gas Lift": "FEASIBLE",
//           "Rod Pump": "NOT_RECOMMENDED", ...}
```

---

## Gas Lift Design

```java
GasLiftCalculator gasLift = new GasLiftCalculator();
gasLift.setWellDepth(3000.0);
gasLift.setReservoirPressure(250.0);
gasLift.setProductionRate(5000.0);
gasLift.setGLR(500.0);                    // Sm3/Sm3
gasLift.setInjectionPressure(150.0);      // bara

double optimalGLR = gasLift.calculateOptimalGLR();
double injectionRate = gasLift.calculateInjectionRate();

// Multi-well gas lift optimization
GasLiftOptimizer optimizer = new GasLiftOptimizer();
optimizer.addWell(well1, gasLift1);
optimizer.addWell(well2, gasLift2);
optimizer.setTotalGasAvailable(500000.0);  // Sm3/d
Map<String, Double> allocation = optimizer.optimize();
```

> For a *choke-back / open-up* decision across a well fleet under **multiple** shared
> facility ceilings (gas handling + produced-water/PWRI + lift-gas budget) with discrete
> on/off locks, use `ChokeAndGasLiftAllocationOptimizer` + `StrupeOkeReport`
> (`neqsim.process.fielddevelopment.integrated`). Build each well's response with
> `GasLiftPerformanceCurve.fromWellSystem(...)`. See the `neqsim-production-optimization`
> skill for the full pattern.

---

## Production choke with a measured opening curve

`ThrottlingValve` takes a full-open `setCv(cv, "US")` (US Cv = 1.156 x Kv, the gal/min/psi of historian choke data) and an opening 0-100. The opening curve is a `ValveCharacteristic`; use `TabulatedValveCharacteristic` for a measured or vendor curve instead of linear or equal percentage:

```java
TabulatedValveCharacteristic curve = TabulatedValveCharacteristic.fromMeasurements(openingPercent, cv); // sorts, averages repeats, makes it monotone
valve.getMechanicalDesign().setValveCharacterizationMethod(curve);
valve.setCv(cvAtLastPoint, "US");   // full-open value = Cv at the last curve point
```

The curve is monotone (no overshoot, flat dead band kept), so `openingForFlowFraction` has one answer. The Kv path and the multiphase choke path (`setValveSizingStandard("Sachdeva")`, Gilbert and others) both follow the same curve; the choke path scales the open area (diameter times the square root of the curve factor), so with a linear characteristic nothing changes. A 202-point Johan Castberg choke curve (dead band 14.4 %, Cv 205 at 100 %) is reproduced within 1 % (p95 0.1 %). `setFoulingFraction` can only lower the flow; to represent erosion (a choke passing more than its curve) set the observed Cv with `setCv` (Kv path) or `ValveMechanicalDesign.setChokeFlowCoefficient(observedCv, cd)` (choke path). Choke sizing, operating-range screening and Cv condition monitoring: see `neqsim-choke-valve-practice`.

IOC choke data (`enterprise-ioc-bottleneck-utilisation`, `choke.py`): the curve is on the choke surveillance model; its measured-looking `Choke Cv` series equals the curve at the measured opening (ratio 1.000 on 12 wells), so it carries no fouling information. Use the daily PDM choke performance models (Cv from measured flow and dP, ELF/Sachdeva/FlowCurve) for calibration.

## Calibrating a daisy-chained tie-back flowline from historian data

Pattern used for Breidablikk to Grane (two flowlines, templates in series, `PipeBeggsAndBrills` per segment):

- Choke margin of a well = wellhead pressure minus the downstream (template) pressure; a well with less than about 3 bar margin is already back-pressure limited, so rate added elsewhere on the line is lost there first. PDM `WH_DSC_PRESS_BARG` is the wellhead downstream-choke pressure.
- Fit the effective inner diameter of each segment from the measured template-to-template pressure gradient at the measured rates (fit, do not assume the nominal ID), then check line against line (the two parallel flowlines must reproduce each other's pressures) and common-arrival closure (both lines end at the same arrival pressure).
- Report the unexplained pressure at the receiving end separately instead of hiding it in the roughness (Breidablikk: 6-14 bar unexplained at the Grane end) and use the calibrated chain only for sensitivity per added rate (+0.9 to +1.8 bar per +1000 Sm3/d).
- Pair with a topside LP-gas model: LP gas per unit oil often binds before the flowline does.
- **A second fluid on the same calibrated line is a multiplier, not a new calibration.** Run the added wells as BB-type and as the other field's fluid at the same added rate and report the ratio of mean back-pressure rise (Grane Nord heavy oil, GOR 76, lift 150: 1.8 times Breidablikk oil on the same lines; GOR 250 and lift 180: 3 times). Carry the ratio as an oil-equivalent factor into the profile model and keep it in the Monte Carlo (1.3-2.6).
- **Third-flowline value flips with the trunk diameter.** With the chain-gradient fit (trunk 0.35 m) the back-pressure relief of a third line is worth +30 to +50 MNOK; with the common-arrival fit (0.40 m) the same line is -260 to -310 MNOK. Report both, do not mix them in a median, and name the Grane-end pressure measurement as the discriminating test.

## Siting a new template next to a second field (Sodir polygons)

Pull `fldName` polygons from the Sodir DataService layer 7100 (`returnGeometry=true`, `outSR=4326`; field `rings`) and compute, with haversine, distance from each existing template to (a) the other field's outline vertices and (b) its extreme vertex (the northern tip). Breidablikk J is 2.8 km from the Grane outline and 3.5 km from its north tip, so Grane Nord targets are inside normal reach of a template at or next to J; a template at the far end of the chain (M) is 8 km away. Use the result to decide placement (daisy chain to the nearest template, `J` curves of the back-pressure table) and to test whether spare slots or the host platform can reach the same targets before a new template is bought. Reach is a screening number: the drilling and well team confirms it.

## Shut-in pressure and pressure-rating gate for HPHT gas/condensate tie-backs

For a deep HPHT gas/condensate discovery the pressure rating, not the hydraulics, usually decides concept and cost. Check it before any line sizing:

- **Shut-in tubing head pressure (SITHP)** = reservoir pressure minus the static fluid column, with density from a TP flash at each step and a linear temperature profile. Use `neqsim.process.mechanicaldesign.subsea.ShutInPressureEstimator.estimateShutInTubingHeadPressure(fluid, pRes, tRes, tSeabed, columnHeight, steps)` (about 40 steps) and `classifyPressureRating(sithp, margin)` for the 5/10/15/20 ksi class. Never use a constant gradient: the dense rich gas (about 500 kg/m3 average, 0.05 bar/m) removes about a quarter of the pressure over 4.6 km.
- Compare SITHP (not the reservoir pressure) with the tree/flowline rating (10 ksi = 689.5 bar, 15 ksi = 1,034 bar) with a 5 % margin; for Kristin-type fluid the 10 ksi margin is lost near 880 bara and the rating is exceeded near 920 bara reservoir pressure.
- If the virgin pressure is not known, treat the pressure class (A depleted/communicating, B virgin low, C virgin high) as a discrete uncertainty with a prior, cost class C as HIPPS (API STD 17O) or a 15 ksi system plus qualification, and let the value-of-information analysis decide if a data well is justified. Extrapolating the analogue gradient to the deeper reservoir (Kristin 910 bara at 4,605 m, 0.19 bar/m) gave about 977 bara for Ragnfrid.
- Flowing wellhead pressure is much lower than SITHP (440-640 bara at 1-3 MSm3/d for 700-850 bara bottom-hole pressure); the choke absorbs the difference, so the tie-back line is sized by erosional velocity and arrival pressure, not by the reservoir pressure.
- `PipeBeggsAndBrills` throws a hydraulic-domain exception (NaN row) when a small line (8 in) is pushed to a rate that makes the outlet pressure negative; record those rows as infeasible instead of retrying.

## Gas-well VLP/IPR chain calibrated on downhole gauges (Troll A integrated model, 2026-10)

Use this when a gas/condensate well + flowline + compressor model must give a production forecast, not a lumped back-pressure.

- **Tubing correlation:** for lean gas with traces of condensate/water use `TubingPerformance` with `CorrelationType.GRAY`.
  `PipeBeggsAndBrills` over-predicts the vertical pressure drop 2x in the same case (liquid holdup of a 3 % mass-fraction heavy tail at 4 m/s);
  `HAGEDORN_BROWN`, `HASAN_KABIR` and `DUNS_ROS` gave absurd results with a 26-component PR78 fluid while they read phases by number. They now read them by type. Check each correlation on one point first.
- **One inclination per instance (single-section mode):** `TubingPerformance` (pipeline package) takes one length/diameter/inclination unless a survey is set. For a deviated well call
  `setSurvey(md, tvd, innerDiameter)` (wellhead first, one ID per interval); it integrates section by section and `calculateInletPressureForOutlet(fluid, whp, tol)` gives the BHP for a wellhead pressure.
  Chained instances (inclination from `asin(dTVD/dMD)`, outlet pressure carried forward) agree with the survey within 0.05 bar. All correlations read gas and liquid by phase type, so a trace of water no longer jumps the pressure drop.
- **VFP tables from this chain:** see `neqsim-vfp-lift-curves` (builder, axes, rate cap, validation).
- **Calibrate roughness, nothing else, on gauge rows:** 173 TWGP downhole-gauge rows gave roughness 1.2e-5 m, wellhead-pressure bias 0.0 bar, RMSE 0.4 bar.
  Reuse the same roughness for wells without gauges and flag it.
- **Forward tables:** pipes only run forward. Tabulate p_out(q, p_in) on a (q, p_in) grid once, invert by bisection, and chain forward from the reservoir
  (IPR -> tubing -> hook-up -> separator); fail points (outlet pressure collapse, trace-water flash repair errors) are set to a very low p_out, not dropped.
- **IPR identifiability:** with no BHP data the Forchheimer `a` and a reservoir-pressure offset are confounded (recent years fit `a` to its lower bound with delta -4 bar).
  Constrain b >= 0, fit (a, b, delta) on the last 5-8 years, hold out the last 2-3, and anchor the per-well multipliers to the latest snapshot so the model reproduces today exactly.
  Parameterise tank uncertainty by the *remaining* volume (pressure at the start state fixed), otherwise a GIIP change moves today's pressure by 10 bar.
- **`SimpleReservoir` stops producing below 50 bar by default:** call `setLowPressureLimit(1.0, "bara")` for depleted gas tanks (a warning is logged once and `isLowPressureLimitReached()` reports it). It is exact p/z with the NeqSim Z (0.004 bar vs a table tank over 3 years). In MCP `runReservoir`, set `lowPressureLimit_bara` and check `productionStopped_years`; servers up to 3.32.0 stop without a message. Give the size as `gasInPlace_GSm3` or `oilInPlace_MSm3` (15 °C and 1.01325 bara); `gasVolume_m3` and the old `gasVolume_Sm3` are both m3 in the reservoir. Servers without `gasInPlace_GSm3` in `getSchema` take only the reservoir volume, so compare the first `gasInPlace_GSm3` in the reply with the field.
- **Compressor feasibility:** a charted `Compressor` with `setSolveSpeed(true)` throws when the duty is unreachable; treat the exception as "infeasible" in a capacity bisection,
  and retry once with a tiny flow or temperature perturbation because the trace-water TPflash repair can fail on a perfectly valid point.

## Design Standards Reference

| Domain | Standard | Used For |
|--------|---------|----------|
| Casing design | API 5CT / ISO 11960 | Casing/tubing grades, SMYS |
| Casing formulas | API Bull 5C3 / TR 5C3 | Burst, collapse, tension |
| Well barriers | NORSOK D-010 | Design factors, two-barrier principle |
| Submarine pipelines | DNV-ST-F101 | Pressure containment and structural limit states |
| On-bottom stability | DNV-RP-F109 | Vertical stability, absolute lateral stability, displacement acceptance |
| Process piping | ASME B31.3 | Onshore/topsides piping |
| Pressure vessels | ASME VIII Div.1/2 | Separator, vessel sizing |
| Subsea production | API 17A-17Q | Subsea equipment specs |
| Risers | API 2RD / DNV-OS-F201 | Riser design |
| Flowlines | DNV-RP-F105 2025-12 | Use `DnvRpF105FreeSpanScreeningKernel` for first-mode/dimensionless escalation screening; retain detailed response and acceptance externally |
| Corroded flowlines/risers | DNV-RP-F101 2019-09+AMD:2025-09 | Use `DnvRpF101CorrodedPipelineScreeningKernel` only for verified isolated longitudinal metal loss under internal pressure; retain full integrity assessment and ST-F101 design checks externally |
| Fatigue | DNV-RP-C203 | S-N curves, fatigue life |

---

## Common Subsea Design Pitfalls

| Pitfall | Impact | Prevention |
|---------|--------|------------|
| Inferring F22 forging strength without its class, or silently falling back for an unknown alloy | Underestimated tree/hub/jumper wall | Use the table-backed material setters; generic F22 assumes Class 3 (310 MPa), F22-Class1 is 205 MPa; cladding has no structural credit. See `docs/process/SURF_SUBSEA_EQUIPMENT.md` |
| Ignoring hydrate sub-cooling margin | Hydrate blockage | Design for 3-6°C subcooling below hydrate T |
| Undersized flowline (low rate sensitivity) | Cannot achieve design rate | Size for peak + 20% surge capacity |
| Missing umbilical in cost estimate | 10-15% CAPEX underestimate | Always include umbilical with routing factor 1.1× |
| Wrong water depth for cost curve | Non-physical costs | Verify depth matches field data |
| Ignoring slugging in riser | Separator flooding, trips | Include slug catcher sizing, check riser stability |
| No pipeline end expansion | Structural failure | Account for thermal expansion, expansion loops |
| Cooldown run on a dry E300 fluid | `NOT_EVALUATED` and a no-touch time of NaN | `EclipseFluidReadWrite.read(file, true)`; check `isWaterPresent()`; `setRequireWater(true)` in design |
| `setMixingRule` after `EclipseFluidReadWrite.read` | Silently wipes the file BIC block and the regressed kij | Never call it after `read`; `read` installs the mixing rule already |
| Beggs & Brill on a wet-gas tie-back | Pressure drop over-predicted; concept looks infeasible | Use `TwoFluidPipe`; assert `getSteadyStateIterationsUsed() > 1` |
| Sizing the flowline on inlet density | Under-sized line — velocity peaks where the mixture is least dense | Evaluate API RP 14E at the arrival condition |
| Designing wall and insulation independently | Thin HIPPS wall silently fails the no-touch target | `TiebackThermalDesign` sweeps both together |
| Assuming the shut-in wellhead pressure | Wrong flowline design pressure, wrong wall | `SubseaWell.calculateShutInWellheadPressure(fluid)` |

## Gotchas from the HEP Nordflanken line study (2026-10)

| Pitfall | Impact | Prevention |
|---------|--------|------------|
| Tuning GOR by scaling a light-end multiplier on a normalised composition | GOR cannot move (the light-end total is fixed by the C7+ fraction), brentq fails with equal signs | Tune the C7+ multiplier (more C7+ = lower GOR) and scan first for a bracket |
| `getMolarMass()` on a fresh TBP fluid before init | Returns 0 and a ZeroDivisionError in mole bookkeeping | Call `fluid.init(0)` first; take mass per Sm3 oil from a standard flash |
| Water-cut applied as `oil / (1 - wc)` on the reservoir fluid | Inflates oil and gas, 2x too high velocity, false infeasible line | Add water as a component (water moles from the WOR) and set the mass flow oil_sm3d x (kg/Sm3 oil + WOR x 1000) |
| Capacity result taken from an uncalibrated line model | Wrong conclusion on which line limits | Reproduce the PDM median flowing wellhead pressure with the line known to carry the flow before using headroom |
| `PipeBeggsAndBrills` throws `HydraulicDomainException` (non-positive pressure) | The iteration for required inlet pressure crashes | Catch it and treat as infeasible; raise the trial inlet pressure |
| Cooldown with only fluid heat capacity | Hydrate time too short by a factor 3-6 | Include the pipe wall (steel m cp) and use the shut-in inventory (liquid-dominated at shut-in pressure, with water) |
