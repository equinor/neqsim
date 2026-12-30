---
name: neqsim-equipment-cost-estimation
version: "1.2.0"
description: "Equipment and process CAPEX estimation - Turton/Peters/Seider correlations, CEPCI escalation, material/pressure factors, bare-module to grass-roots, AACE class 1-5, location and currency factors, mechanical-design-driven topsides/SURF/well rollups. USE WHEN: a task needs a Class 3/4 estimate for equipment, a flowsheet, topsides, SURF, wells or reservoir-to-market CAPEX. Anchors on CostEstimationCalculator and ProcessCostEstimate."
last_verified: "2026-12-19"
requires:
  java_packages: [neqsim.process.costestimation]
---

# NeqSim Equipment Cost Estimation Skill

`runProcess` with `includeEquipmentList:true` defaults to SIZED, NORSOK P-002,
1.10 design flow, CEPCI 810 (2025), assumed Norway offshore 1.30 and class 5.
Override `equipmentListOptions.costBasis` for other locations. Review utility holds,
unpriced packages and balance failures separately. Use `runDynamic` with
`dynamicPreparation` (`autoSize:true`, `vesselBasis:"SIZED"`) for JSON handoff.

Class-3/4 (AACE 18R-97) order-of-magnitude to study estimates for individual
process equipment and early process/facility CAPEX rollups - the bridge between
sized equipment and a project economics model. Wraps Turton (5e),
Peters–Timmerhaus, Ulrich, and Seider correlations with CEPCI escalation,
material factors, pressure factors, and Lang/Hand factors.
The preferred NeqSim path is mechanical-design driven: call each unit's
`initMechanicalDesign()`, `calcDesign()`, then
`getMechanicalDesign().getCostEstimate().calculateCostEstimate()` or let
`ProcessCostEstimate.calculateAllCosts()` do that rollup for a full flowsheet.

## When to Use

- Quickly cost a sized vessel, column, HX, pump, compressor, filter, reactor, mixer, splitter, or manifold
- Build a **bare-module** → **total-module** → **grass-roots** stackup
- Apply CEPCI to escalate published correlations to current year
- Compare alternatives (e.g. centrifugal vs reciprocating compressor)
- Produce a scope-safe `CostEstimateResult` for equipment, process, topsides, SURF, subsea, well, or field-development estimates
- Reconcile located process totals against located equipment rows while retaining base equipment costs
- Feed equipment cost into NPV / IRR via [`neqsim-field-economics`](../neqsim-field-economics/SKILL.md)

> For project-level economics, asset valuation, or fiscal regimes, use
> [`neqsim-field-economics`](../neqsim-field-economics/SKILL.md). This skill is
> the CAPEX basis skill that feeds those economics workflows.

## AACE Cost Estimate Classes

| Class | Maturity      | Accuracy      | Method                        |
| ----- | ------------- | ------------- | ----------------------------- |
| 5     | Concept       | −50% / +100%  | Capacity-factor (six-tenths)  |
| 4     | Pre-FEED      | −30% / +50%   | Equipment-factored (this skill) |
| 3     | FEED          | −20% / +30%   | Sized equipment + bulk MTOs   |
| 2     | Detailed      | −15% / +20%   | Detailed quantity takeoff     |
| 1     | Final         | −10% / +15%   | Vendor quotes                 |

## Correlation Validity Range (READ THIS FIRST)

The Turton correlations are fitted over a stated capacity range. NeqSim does **not** refuse a
capacity outside that range — it evaluates the polynomial anyway and returns a number that looks
ordinary.

Observed case: a 239 MW compression duty evaluated against a correlation valid to 3000 kW
returned about 6 MUSD — roughly **80× too low**, with no warning. In the same study the
weight-based `calcColumnShellCost` returned ~500 MUSD for a single contactor because it feeds a
shell **weight** into coefficients fitted on **volume**. The two errors partly cancelled, and the
study total was wrong by a factor of three while appearing internally consistent.

Rules:

1. **Check the range before calling.** Compressors 450–3000 kW; pumps 1–300 kW; vessels by volume.
2. **Oversized duties are parallel units, not extrapolation.** Split the duty into
   `ceil(capacity / max_capacity)` units at `capacity / n` each and cost each inside the range.
   `CostEstimationCalculator` now does this internally for compressors and pumps.
3. **Never use the weight-based vessel/column methods.** `calcVerticalVesselCost`,
   `calcHorizontalVesselCost` and `calcColumnShellCost` are deprecated: their capacity basis is
   volume, not shell weight. Use `calcVerticalVesselCostByVolume` and pass the actual volume.
4. **Anchor the total.** Cross-check specific CAPEX against a published comparable for the concept
   type before believing the sum. A result outside the expected band by more than a factor of 1.5
   is a bug until proven otherwise.

## Pattern 1 — Bare-module Cost for a Vessel

```java
import neqsim.process.costestimation.CostEstimationCalculator;

CostEstimationCalculator cost = new CostEstimationCalculator();
cost.setCurrentCepci(CostEstimationCalculator.CEPCI_2025);   // 810 (approx.)
cost.setMaterialOfConstruction("SS316");                     // sets Fm = 2.1
cost.setLocationByRegion("Norway");                          // location factor

double shellWeight_kg = 8500.0;        // from mechanical design
double designP_barg   = 110.0;
double Cp = cost.calcVerticalVesselCost(shellWeight_kg);
double Cbm = cost.calcBareModuleCost(Cp, designP_barg);      // applies Fp & Fm
double Ctm = cost.calcTotalModuleCost(Cbm);                  // + contingency + fees
double Cgr = cost.calcGrassRootsCost(Ctm);                   // + auxiliary facilities
```

## Pattern 2 — End-to-end via `calculateCostEstimate`

```java
cost.calculateCostEstimate(
    Cp,                  // purchased equipment cost
    designP_barg,        // for Fp
    shellWeight_kg,      // for installation man-hours
    "vertical_vessel"    // equipment category
);
String json = cost.toJson();   // structured output for results.json
```

## Pattern 3 — Volume-Based Vessel Cost

For screening work, use the volume-based methods when the mechanical design
knows vessel diameter and length but the shell weight is not yet reliable.
These are now the preferred basis for separator, absorber, column, filter, and
reactor vessel screening.

```java
double vesselVolume_m3 = Math.PI * diameter_m * diameter_m / 4.0 * tanTanLength_m;
double verticalCp = cost.calcVerticalVesselCostByVolume(vesselVolume_m3);
double horizontalCp = cost.calcHorizontalVesselCostByVolume(vesselVolume_m3);
```

Keep the legacy `calcVerticalVesselCost(weight_kg)` and
`calcHorizontalVesselCost(weight_kg)` methods for cases where the mechanical
design has already produced a defensible shell weight.

## Pattern 4 — CEPCI Escalation

```
C_today = C_published × CEPCI_today / CEPCI_published
```

Built-in indices: `CEPCI_2019` (607.5) through `CEPCI_2025` (810, approximate; 2023 = 797.9 published).
Correlation bases: Turton `CEPCI_TURTON_2001` (397), Seider `CEPCI_SEIDER_2013` (567), Towler & Sinnott
`CEPCI_TOWLER_2010` (532.9). Escalate any
literature correlation that's published with a base year.

## Pattern 5 — Equipment-Specific Methods

| Equipment                | Method                                 | Sizing input          |
| ------------------------ | -------------------------------------- | --------------------- |
| Vertical pressure vessel | `calcVerticalVesselCost(weight_kg)`    | shell weight          |
| Horizontal vessel        | `calcHorizontalVesselCost(weight_kg)`  | shell weight          |
| Vertical vessel screening | `calcVerticalVesselCostByVolume(volume_m3)` | vessel volume    |
| Horizontal vessel screening | `calcHorizontalVesselCostByVolume(volume_m3)` | vessel volume |
| Distillation column      | `calcColumnShellCost(weight_kg)` + `calcSieveTraysCost(D, N)` | weight + diameter + tray count |
| Shell-tube HX            | `calcShellTubeHeatExchangerCost(area_m2)` | area               |
| Plate HX                 | `calcPlateHeatExchangerCost(area_m2)`  | area                  |
| Air cooler               | `calcAirCoolerCost(area_m2)`           | bare-tube area        |
| Centrifugal pump         | `calcCentrifugalPumpCost(power_kW)`    | shaft power           |
| Centrifugal compressor   | `calcCentrifugalCompressorCost(power_kW)` | shaft power        |
| Reciprocating compressor | `calcReciprocatingCompressorCost(power_kW)` | shaft power      |
| Piping                   | `calcPipingCost(D_m, L_m, schedule)`   | diameter, length      |
| Control valve            | `calcControlValveCost(Cv)`             | Cv                    |

## Pattern 6 — Mechanical-Design Estimator Wiring

Equipment-specific mechanical designs own their estimator selection. This is
what makes full-process rollups work: `ProcessCostEstimate` does not need to
know every unit's detailed sizing correlation; it asks the unit for its
mechanical design and cost estimate.

```java
unit.initMechanicalDesign();
MechanicalDesign design = unit.getMechanicalDesign();
design.calcDesign();
design.getCostEstimate().calculateCostEstimate();
double grassRootsCostUSD = design.getCostEstimate().getGrassRootsCost();
```

Current topside coverage includes specialized mechanical-design/cost paths for
separators, scrubbers, columns, absorbers, adsorbers, mercury removal, pumps,
compressors, expanders, ejectors, heat exchangers, BAHX units, tanks, pipelines,
valves, mixers, splitters, filters, reactors, and manifolds. Header-like units
such as mixers and splitters should calculate dry weight during `calcDesign()`;
filter/reactor/manifold estimators reuse the mechanical design outputs instead
of duplicating sizing logic.

## Pattern 7 — Material and Pressure Factors (Turton)

```java
double Fp = CostEstimationCalculator.getPressureFactor(designP_barg);  // ~1.0–3.0 generic step table
// Vessels: Turton's factor from pressure and diameter, and the vessel B1/B2 (separators use this)
double FpVessel = CostEstimationCalculator.getVesselPressureFactor(designP_barg, diameter_m);
double cbm = calc.calcVesselBareModuleCost(cp0, designP_barg, diameter_m, horizontal);
// Fm constants: FM_CARBON_STEEL=1.0, FM_SS304=1.8, FM_SS316=2.1,
//               FM_SS316L=2.3, FM_MONEL=3.2, FM_HASTELLOY_C=3.8, FM_TITANIUM=4.5
```

## Pattern 8 — Stackup Convention

```
Cp        = purchased equipment, FOB factory          (input)
Cbm       = Cp × (B1 + B2 × Fm × Fp)                  bare module
Ctm       = Cbm × 1.18                                + contingency 15% + fees 3%
Cgr       = Ctm × 1.30                                + 30% auxiliary (utilities, storage, OSBL)
```

## Pattern 9 — Cost Estimate for a Whole Process

```java
ProcessCostEstimate processCost = new ProcessCostEstimate(process);
processCost.calculateAllCosts();
double totalCgr = processCost.getTotalGrassRootsCost();
```

Use this rollup for reservoir-to-market screening once the flowsheet contains
unit operations for the major equipment. It initializes each unit's mechanical
design, runs `calcDesign()`, calls the attached estimator, and aggregates the
result by equipment category.

## Pattern 9b — Equipment List for an Equipment-Factored Estimate

The deliverable that feeds a class 4/3 estimate is the process equipment list. `EquipmentList` builds it from a solved
`ProcessSystem` or `ProcessModel`: tag, service, type, quantities, process data, design pressure and temperature,
MDMT, screening material, size, driver rating, dry/operating/test weights, PEC and installed cost, holds.

```java
EquipmentList list = new EquipmentList(model).setProjectName("Field X").setDocumentNumber("X-P-LA-0001")
    .setCostBasis(CostEstimationCalculator.CEPCI_2025, 2025, 1.3, "Norway offshore")
    .setInstalledSpares(EquipmentListItem.Category.PUMP, 1);   // 2 x 100% pumps
list.export(Paths.get("equipment_list.xlsx"));   // cover, basis, list, valves, cost summary, holds
list.export(Paths.get("equipment_list.html"));   // printable A3 landscape
```

- It sets each unit's mechanical design operating envelope (`setMaxOperationPressure/Temperature`) from the
  simulation before `calcDesign()`. Without this, separator walls, weights and pressure factors use the default
  100 bara / 100 C.
- Design rules, material screening and weight checks are listed on the Basis sheet. Change them with `setDesign*Rule`,
  `setMaterialSelectionLimits`, `setMaterial` and `setTag`.
- Dry weight is shell (casing) + internals + nozzles. `getWeightTotal()` of separators is the skid weight (adds 58%
  for piping, steel and E&I), so it is not the equipment weight.
- Heat exchangers are costed on the sized area: `HeatExchangerMechanicalDesign.getHeatTransferArea()` returns the
  selected sizing result. Above 25 barg or 150 C the list forces shell and tube.
- Cost method: the default is the median of three methods, all for carbon steel at design pressure, FOB, with driver:
  - NeqSim/Turton, with Turton's vessel pressure factor;
  - Towler & Sinnott 2013, Table 7.2;
  - Seider et al. 2016, Section 16.5.

  The median is multiplied by the T&S material factor. Installed cost is the T&S factorial ISBL cost,
  C [1.8 fm + 1.4]. `EquipmentCostBenchmark` holds the references, and the Cost benchmark sheet lists them per item.
- `setCostMethod(NEQSIM)` keeps the pure NeqSim costs. `setCalibrationFactor(category, f)` applies company cost-history
  calibration.
- Column reboiler and condenser are listed as separate exchangers (`setColumnExchangerBasis` for U and MTD); the
  column cost is shell and trays at the listed size.
- Fixed from the platform benchmark: Turton costs escalated from CEPCI 397 (were 35% low), CEPCI constants corrected,
  separator bare module with Turton's vessel Fp and B1/B2, minimum practical wall, shell-and-tube weight with tubes and
  tubesheets, explosion-proof motor cost, Seider sieve trays in feet, column estimate fed with the listed size.
- Vessel pressure factor from the code wall (`getVesselPressureFactorFromWall`, actual S and E instead of Turton's
  850 bar); references below 3 USD/kg of shell are left out (`setVesselCostFloor`); multistage pumps carry sqrt(stages)
  (`PumpCostEstimate.getStageFactor`); compressors are priced per section from the pressure ratio
  (`getNumberOfSections`, `setMaxPressureRatioPerSection`).
- Remaining spread (documented): Turton compressors are 0.57-0.64 of Seider over 450-3000 kW and T&S is 2-3x Seider
  (data-set difference, calibrate with `setCalibrationFactor`); very small items 0.4-0.6 of the median.
- Doc: `docs/process/equipment_list_cost_estimation.md`.

## Pattern 9c — Master Equipment List of an Existing Plant and Reconciliation with a Register MEL

Qualified on five Norwegian-shelf plant models against the plant tag register and UniSim (2026-12, see the doc).

```java
EquipmentList mel = new EquipmentList(plantModel)                       // units named with plant tags
    .setDesignPressureRule(EquipmentList.DesignPressureRule.NORSOK_P002)  // NCS: NORSOK P-002 Table 1 + shut-in rules
    .setTagStyle(EquipmentList.TagStyle.NORSOK);                          // generated tags 20-VA001, 23-VG001, ...
// defaults: plant tags in unit names adopted (setAdoptPlantTags), "setter"/"dummy" units not listed
// (setNonEquipmentNamePattern), vessel size AUTO = dimensions set on the unit (as-built), else sized
List<EquipmentListComparison.Record> register = EquipmentListComparison.readCsv(Paths.get("register_mel.csv"));
EquipmentListComparison cmp = new EquipmentListComparison(EquipmentListComparison.fromEquipmentList(mel), register)
    .setScope(EnumSet.of(Category.VESSEL, Category.COLUMN, Category.HEAT_EXCHANGER, Category.COMPRESSOR, Category.PUMP));
cmp.compare();   // recall, precision, plant-tag rate, type-code agreement, counts, deviations, unmatched items
Files.write(Paths.get("mel_reconciliation.json"), cmp.toJson().getBytes(StandardCharsets.UTF_8));
```

- **Name units with the plant tag** (`20-VA001`, `23-KA001A`, `24-VG001 wet gas scrubber`). The tag is taken only
  when its type code fits the unit: a cooler named `23-KA001 aftercooler` keeps a generated tag. `EquipmentTag` reads
  `20-VA01A`, `20VA001`, `VA20001`, `HA-21-009A`, `C-VA-20-007`, grouped `20-VA01A/B`, `20-HB05A/D` (range) and
  `30-VG101A(1)`; all compare on one key (`23-KA01A` = `23KA001A`).
- Matching covers trains modelled once (`23-KA001` vs `23-KA001A/B`, "parallel unit") and one machine modelled as
  parallel machines (`25-KA001A/B` vs `25KA001`, "suffix variant").
- Precision is the tool-relevant metric; recall mostly measures how much of the plant the model represents
  (operations models leave out pumps, utilities and parallel trains). Report both and classify every miss.
- Tag matching does not check the service: a model that invents tags (a stage tag that the register gives to another stage)
  can produce a false match. Spot-check matched pairs on the description.
- Set both `setInternalDiameter` and `setSeparatorLength` for an as-built size. With only the diameter set, the
  length comes from NeqSim sizing, which over-lengthens vertical scrubbers (median 2x, up to 3.4x the datasheet T/T).
- `EquipmentList` no longer changes the model: separator geometry and design liquid level are restored after sizing.
- Driver rating is the minimum standard rating for the simulated duty unless the model attaches a
  `CompressorDriver` with `setRatedPower` - attach it to list the installed rating.
- Generic design-pressure rule margin (2 bar) is below the NORSOK 3.5 bar margin for MOP up to 35 barg; use
  `NORSOK_P002` on the NCS. Operating pressures from one plant-data window are not the design case.
- Company tag-register fetches (main-equipment tags) live in the enterprise skills; the comparison input is a CSV with
  `tag,typeCode,description[,designPressure_barg,designTemperature_C,power_kW,duty_kW,dryWeight_t]`.

## Pattern 9d — Early-Phase (Concept / FEED-Screening) Design from a Design-Case H&MB

No datasheets: size from the H&MB of the design case. Use SIZED, the NORSOK rule (NCS) and a design flow factor.

```java
EquipmentList list = new EquipmentList(process).setVesselSizeBasis(EquipmentList.VesselSizeBasis.SIZED)
    .setDesignPressureRule(EquipmentList.DesignPressureRule.NORSOK_P002)
    .setDesignFlowFactor(1.10); // NORSOK P-002 9.3.5.1 >= 10 % on scrubbers; TR1965 10-25 % gas, 20 % liquid
```

- UniSim H&MB to NeqSim: read with `devtools/unisim_reader.py` (power/duty now from RealVariable -> energy stream ->
  enthalpy balance, `power_source`/`duty_source`), rebuild one NeqSim unit per equipment item from its UniSim feed
  stream and outlet conditions, run the list. Check NeqSim power/duty against UniSim (median 1.08 and 1.00 found).
  Design-phase UniSim files carry no sizing utilities, and old cases often do not solve again: use the stored solved
  streams and the simulation report's 'design case for each main equipment' table.
- Vertical scrubbers: height from TR1965 / NORSOK P-002 9.3 levels and internal distances
  (`SeparatorMechanicalDesign.verticalVesselTanTanLength`); horizontal separators raise the liquid level to at most
  50 % before the diameter grows.
- Expect, against built plants: vessel T/T ratio about 1.0, vessel ID about 0.8 (datasheets carry envelope, TR1965
  margins and derating), exchanger area about 0.5 unless `UtilityStreamSpecification` is set
  (without it the area is a placeholder, see `getThermalWarnings()`; in JSON set `utilitySupplyTemperature`,
  `utilityReturnTemperature` and `utilityOverallHeatTransferCoefficient`), design pressure about
  0.7 (system design pressure comes from the protection philosophy, not the case MOP). Cost is US Gulf Coast: calibrate.
- Full guide: `docs/process/early_phase_equipment_design.md`.

## Pattern 10 — Result Schema and Reconciliation

Use `CostEstimateResult` when handing estimates to reports, agents, or downstream
economics. The map names encode whether rows are additive, summary totals, or
non-cost quantities:

| Map | Meaning | Reconciliation Rule |
| --- | ------- | ------------------- |
| `capitalCosts_USD` | Additive direct capital-cost lines | Sum only inside the same scope |
| `capitalCostBreakdown_USD` | Supplementary detail behind a capital line | Do not add to the parent line |
| `capitalCostSummary_USD` | Capital subtotals/totals | Show as totals; do not re-sum |
| `projectCosts_USD` | Additive project-cost lines | Sum only inside the matching project scope |
| `projectCostSummary_USD` | Project subtotals/totals | Show as totals; do not re-sum |
| `quantityBasis` | Non-cost quantities with units | Never mix into USD totals |
| `weightBasis_kg` and `materialTakeOff` | Physical basis and MTO traceability | Keep separate unless building a controlled MTO rollup |

Examples of intended placement:

- Unit estimators: `purchasedEquipmentCost` in `capitalCosts_USD`; `bareModuleCost`, `totalModuleCost`, and `grassRootsCost` in `capitalCostSummary_USD`; `installationManHours` in `quantityBasis`.
- `ProcessCostEstimate`: process PEC/BMC/TMC/grass-roots in `capitalCostSummary_USD`; `totalProjectCost` in `projectCostSummary_USD`; `totalInstallationManHours` in `quantityBasis`.
- Topsides facilities: direct field cost and excluded non-topsides scope in `capitalCostSummary_USD`; `totalTopsidesCapex` in `projectCostSummary_USD`; module detail in `capitalCostBreakdown_USD`.
- SURF/development: `totalSURF` and `totalDevelopment` in `capitalCostSummary_USD`; vessel days in `quantityBasis`.

`ProcessCostEstimate.toJson()` reports equipment rows with location-adjusted
costs in the standard `*_USD` fields, because those rows must reconcile with the
process totals and `costByEquipmentType_USD`. Base, unlocated rows remain under
`basePurchasedEquipmentCost_USD`, `baseBareModuleCost_USD`,
`baseTotalModuleCost_USD`, and `baseGrassRootsCost_USD`, with `locationFactor`
shown explicitly.

## Common Mistakes

- Early phase: sizing on the operating case without a design flow factor, and comparing small sized vessels with
  datasheets that cover the full envelope. Orientation is an input (gas-field inlet separators are often vertical).
- Early phase: dense-phase scrubber feeds are sized as liquid hold-up - check by hand.


| Mistake                                           | Fix                                                                 |
| ------------------------------------------------- | ------------------------------------------------------------------- |
| Using outdated CEPCI                              | Always set `setCurrentCepci(CEPCI_<year>)` before calculating       |
| Hardcoding Fm = 1                                 | Pick from `FM_*` constants based on actual material of construction |
| Missing pressure factor at high P                 | Use `getPressureFactor(P)` — silently × the cost at HP/HIPPS service |
| Reporting Cp as "installed cost"                  | Cp is FOB only; installed = at minimum Cbm                          |
| Mixing currencies                                 | Use `setCurrency(code, rate)` then read all costs through `convertFromUSD/convertToUSD` |
| Adding `capitalCostSummary_USD` into `capitalCosts_USD` totals | Summary rows are already subtotals/totals; show them separately |
| Treating `quantityBasis` rows as USD costs         | Quantity rows carry units like man-hour or vessel-day, not currency  |
| Comparing located process totals to base equipment rows | Use located `*_USD` equipment fields for reconciliation, base fields for pre-location analysis |
| Claiming Class-3 accuracy on capacity-factored    | Capacity factor (six-tenths) → Class 5; named in AACE 18R-97        |
| Ignoring location                                 | `setLocationByRegion("Norway")` ≈ 1.3× US Gulf Coast for offshore   |
| Adding a new mechanical design but leaving the base estimator | Assign the unit-specific `costEstimate` in the mechanical design constructor |
| Passing shell weight to a volume correlation       | Use `calc*ByVolume(volume_m3)` only with vessel volume               |
| Calling `calcDesign()` without the operating envelope | Set `setMaxOperationPressure(bara)` / `setMaxOperationTemperature(K)` first, or use `EquipmentList` |
| Reporting `getWeightTotal()` as vessel weight      | It is the skid weight; use shell + internals + nozzles (`EquipmentList` does) |
| Trusting one correlation for HP vessels or compressors | Methods differ 2-6x; use the median of methods and state the spread (`EquipmentList` default) |
| Generic tags (`20-V-001`) on an existing-plant MEL | Name units with plant tags; reconcile with `EquipmentListComparison` against the register |
| Listing temperature/pressure "setter" heaters as exchangers | Name them `... setter` (excluded by default) or set `setNonEquipmentNamePattern` |
| Generic design pressure on the NCS | `setDesignPressureRule(DesignPressureRule.NORSOK_P002)` (NORSOK P-002 Table 1) |
| Using `getPressureFactor(P)` step table for HP vessels | Use Turton's vessel factor (`CostEstimationCalculator.getVesselPressureFactor(P, D)`, `calcVesselBareModuleCost`) |
| Escalating Turton costs from CEPCI 607.5            | Turton's basis is 397 (`CEPCI_TURTON_2001`); Seider 567, Towler & Sinnott 532.9 |
| `SURFCostEstimator` for a tie-back or infill template | It adds a default 80 km x 24 in export pipeline (about 340 MUSD) and a 10 km x 14 in infield flowline; call `setExportPipelineLengthKm(0.0)` and set the infield length/diameter, otherwise the SURF total is 2-3 times too high |
| Expecting PiP, SS-clad or CRA flowline items       | `SURFCostEstimator` prices rigid carbon steel or flexible only; apply an explicit uplift or unit rate (MUSD/km) and state it as an assumption |
| `WellCostEstimator` well-type strings              | Use `OIL_PRODUCER`, `WATER_INJECTOR`, `GAS_INJECTOR`; rig `SEMI_SUBMERSIBLE`; completion `ICD`, `AICD`, `OPEN_HOLE`, `MULTI_ZONE`; a default rig day rate applies unless overridden |

## Validation Checklist

- [ ] CEPCI year matches the project base year
- [ ] Material of construction set per stream service (e.g. SS316L for wet sour)
- [ ] Pressure factor applied for design P > 10 barg
- [ ] AACE class declared in report (5/4/3) with stated accuracy band
- [ ] Stackup shown: Cp → Cbm → Ctm → Cgr with each multiplier
- [ ] Currency and location factor stated
- [ ] Additive cost rows, summary totals, supplementary breakdowns, and non-cost quantities are kept in separate `CostEstimateResult` maps
- [ ] Process equipment rows reconcile on the same basis as totals: located-to-located or base-to-base
- [ ] JSON saved via `cost.toJson()` to `results.json` under `capex` section
- [ ] Sensitivity to ±20% on key drivers (compressor power, column trays) reported
- [ ] Full-process screens include major reservoir-to-market equipment rather than only topside separators and compressors
- [ ] New equipment classes expose a specialized mechanical design and estimator before relying on `ProcessCostEstimate`
- [ ] Equipment list issued with the estimate (`EquipmentList`), holds register reviewed, weight checks resolved

## Related Skills

- [`neqsim-field-economics`](../neqsim-field-economics/SKILL.md) — project NPV / IRR / fiscal
- [`neqsim-api-patterns`](../neqsim-api-patterns/SKILL.md) — `CompressorDesignFeasibilityReport` includes integrated cost
- [`neqsim-standards-lookup`](../neqsim-standards-lookup/SKILL.md) — AACE 18R-97
