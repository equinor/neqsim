---
title: "Equipment list for cost estimation"
description: "Generate a professional process equipment list (Excel, HTML, CSV, JSON) from a solved NeqSim ProcessSystem or ProcessModel, with process, design, size, weight and cost data for an equipment-factored estimate."
---

# Equipment list for cost estimation

`EquipmentList` (package `neqsim.process.costestimation.equipmentlist`) turns a solved `ProcessSystem` or
multi-area `ProcessModel` into a process equipment list. It is the input to an equipment-factored (AACE class 4 or 3)
estimate, like the equipment summary that process simulators export to cost-estimating tools.

Every item carries:
- identification;
- process data from the simulation;
- design data from documented rules;
- size and rating from the NeqSim mechanical design;
- weights;
- purchased and installed cost from the NeqSim cost estimators;
- data status and holds.

## Quick start

```java
ProcessModel model = ...;            // solved
EquipmentList list = new EquipmentList(model)
    .setProjectName("Example field development")
    .setPlantName("Example platform")
    .setDocumentNumber("EXP-P-LA-0001")
    .setRevision("A", "Issued for cost estimate")
    .setSignatures("ABC", "DEF", "GHI");
list.export(Paths.get("equipment_list.xlsx"));   // workbook
list.export(Paths.get("equipment_list.html"));   // printable A3 landscape document
list.export(Paths.get("equipment_list.csv"));    // one row per item, for import to estimating tools
list.export(Paths.get("equipment_list.json"));   // schema neqsim.equipment_list.v1

for (EquipmentListItem item : list.getItems()) {
  System.out.println(item.getTag() + " " + item.getService() + " " + item.getBareModuleCostTotal());
}
```

Changing the cost basis, currency, sparing, tags or sizing rules refreshes the items on the next getter or export. Call `generate()` after changing or re-running the process itself. Installed driver power includes standby units.

A `ProcessSystem` works the same way: `new EquipmentList(processSystem)`.

## Document structure

The workbook and the HTML document have the same sections:

| Sheet / section | Content |
|---|---|
| Cover | Title, project, plant, document number, revision, status, date, revision record (prepared / checked / approved), contents |
| Basis | Units, operating and design conditions, material selection, insulation, sizing rules, sparing, weights, cost basis, holds |
| Equipment list | Major equipment grouped by area and category. Group headers, column headers and a units row are repeated on every printed page. Totals at the end |
| Valves (bulk) | Control, choke, shutdown, HIPPS, blowdown and safety valves, with estimated size and cost; not in the equipment total |
| Cost summary | Installed units, dry weight, driver power, purchased and installed cost and man-hours, by category and by area |
| Cost benchmark | Every cost method per item (NeqSim, Towler & Sinnott, Seider et al.), median, deviation, class-band check, NeqSim bare-module cost |
| Holds | Every value still to be confirmed, by tag |

The workbook is written with the JDK only (no extra library). It is set up for printing: A3 landscape, fit to page
width, frozen panes, and a footer with the document number, revision and page.

## Columns of the equipment list

| Group | Columns |
|---|---|
| Identification | Tag, service, equipment type, number operating, number installed, sparing |
| Process data | Fluid (gas / oil-condensate / water), mass flow, max. operating pressure, max. and min. operating temperature |
| Design data | Design pressure, vacuum / ATM, design temperature, minimum design metal temperature (MDMT), material, corrosion allowance, insulation |
| Size and rating | Size, volume, duty, area, shaft power, driver rating, driver, key process data |
| Code | Design code (ASME VIII Div. 1, TEMA, API 610, API 617/618, API 650, API 537 / 521, ...) |
| Weight per unit | Dry, operating, hydrotest |
| Cost | Purchased equipment cost (FOB) each and total, installed (bare-module) cost total, installation man-hours |
| Status | Cost basis, data status, holds and remarks |

Size depends on the equipment:
- vessels and columns: inside diameter x tangent-to-tangent length in mm;
- exchangers: area;
- pumps: flow x differential head;
- compressors: inlet actual flow and pressure ratio.

Tags are `area-code-number`, for example `20-V-001`:
- area numbers are 10, 20, 30 in model order, or set with `setAreaNumber`;
- codes: T column, V vessel, TK tank, E exchanger, EA air cooler, H fired heater, K compressor, KT expander, P pump,
  X package;
- valve codes: CV, HCV (choke), ESDV, HIPPS, BDV, PSV.

`setTag(unitName, tag)` replaces a generated tag with a project tag.

## Engineering rules (configurable)

| Item | Rule | Setter |
|---|---|---|
| Operating conditions | Max. and min. over all inlet and outlet streams of the unit in the simulated case | - |
| Design pressure | `GENERIC` (default): larger of MOP + 10% and MOP + 2.0 bar, rounded up to 0.5 bar; minimum 3.5 barg. `NORSOK_P002`: NORSOK P-002:2023 clause 5.2.1 Table 1 (up to 35 barg +3.5 bar; 35-70 barg +10%; 70-200 barg +8.5%, 7-10 bar; above 200 barg +5%) with compressor shut-in = suction + 1.3 x rise and pump shut-in = suction + 1.25 x dP. FV below atmospheric; ATM for atmospheric tanks | `setDesignPressureRule(...)` |
| Design temperature | Max. operating + 30 C, rounded up to 5 C | `setDesignTemperatureRule` |
| MDMT | Lower of min. operating - 5 C and minimum ambient (default -10 C), rounded down to 5 C | `setDesignTemperatureRule` |
| Material (screening) | CS (1 mm CA dry, 3 mm wet); LTCS below -29 C; SS316L below -46 C; 22Cr duplex with free water and pCO2 above 0.5 bara; sour service flagged above 0.003 bara H2S with water (ISO 15156). Rotating equipment: CS casing, API material class to be confirmed | `setMaterialSelectionLimits`, `setMaterial` |
| Insulation | PP at 60 C and above, CC below 0 C | - |
| Vessel size | `AUTO` (default): per dimension the ID / T/T set on the separator in the model (as-built), else the NeqSim sizing; `MODELLED`; `SIZED`. The model geometry is never changed by the list | `setVesselSizeBasis` |
| Tags | Plant tag in the unit name when its type code fits the unit (`setAdoptPlantTags`); else generated, `GENERIC` 20-V-001 or `NORSOK` 20-VA001 (`setTagStyle`); units named `setter`/`set point`/`dummy` are calculation blocks (`setNonEquipmentNamePattern`) | `setTag`, `setAreaNumber` |
| Heat exchanger type | NeqSim sizing selection; shell and tube when design pressure > 25 barg or design temperature > 150 C (gasketed plate limit) | - |
| Column height | From the column mechanical design (actual trays from the NeqSim tray efficiency); else trays x 0.61 m + 3.0 m | `setColumnHeightRule` |
| Column reboiler and condenser | Listed as separate exchangers (E). Area = duty / (U x MTD), default reboiler 800 W/m2K and 25 K, condenser 600 W/m2K and 15 K, with a hold on the heating or cooling medium. The column cost covers shell and trays only | `setColumnExchangerBasis` |
| Driver rating | Pumps 125 / 115 / 110% of shaft power (<= 22, <= 55, > 55 kW, API 610); compressors 110% (API 617); next standard IEC motor size | `setGasTurbineDriverAbove` |
| Sparing | As modelled; installed spares per category | `setInstalledSpares` |
| Weights | Dry = shell (casing), internals and nozzles from the mechanical design. Skid piping, structure and E&I are bulk weights and are left out. Operating adds liquid at normal level; test = dry + water-filled volume | - |
| Cost | Median of NeqSim, Towler & Sinnott and Seider et al. (see below), material factor, factorial installed cost; CEPCI, location factor and currency | `setCostMethod`, `setCalibrationFactor`, `setCostBasis`, `setCurrency`, `setEstimateClass` |

Before sizing, the list sets each unit's maximum operating pressure and temperature on its mechanical design. Wall
thickness, weight and the pressure factor of the cost therefore follow the simulation, not the default design basis.

## Checks and holds

The list does not hide gaps. Each of these is written as a HOLD or a remark on the item:
- **Missing data:** values that are not available (unsized exchanger area, missing shaft power, a flare with no cost
  correlation).
- **Values to confirm:** casing design pressure from settle-out or shut-off pressure, and depressurisation
  temperatures.
- **Weight checks:**
  - vessel and column weights are compared with an independent shell-and-heads weight (ASME VIII-1 UG-27 thickness,
    not below the minimum practical wall of Sinnott Section 13.5, 2:1 heads, +10%); a difference of more than 1.5x is
    noted;
  - shell-and-tube weights are compared with 30 kg/m2;
  - where the mechanical design gives no weight, the independent estimate is used and labelled.
- **Correlation range:** compressors above 3 MW and pumps above 300 kW, which the calculator costs as parallel units.
- **Model faults:** for example a pump whose outlet pressure is not above its inlet pressure.

The data status is `Sized` or `Sized - holds`.

## Cost method and benchmark

By default (`CostMethod.MEDIAN_OF_METHODS`) every item is costed with three independent published methods on one
basis: carbon steel at design pressure, FOB, including the electric motor of pumps and compressors, US Gulf Coast,
escalated with the CEPCI.

| Method | Basis | Sizing parameter |
|---|---|---|
| NeqSim | Turton et al. (2018) correlations of the unit's cost estimator (escalated from CEPCI 397), brought to design pressure with Turton's vessel pressure factor (vessels, columns) or Seider's shell-side factor (exchangers); explosion-proof motor of Towler & Sinnott for electric drivers | Volume, area, power |
| Towler & Sinnott (2013), Table 7.2 | C = a + b S^n, January 2010, CEPCI 532.9 | Shell mass (from the ASME VIII-1 check), area, driver power, flow, tray diameter, volume |
| Seider et al. (2016), Section 16.5 | ln C = K1 + K2 ln S + K3 (ln S)^2, 2013, CE 567 | Weight of shell and heads, area with pressure factor, consumed power, Q H^0.5 plus motor, tray diameter |

How the costs are combined:
- **Purchased cost:** the median of the methods. A reference outside its capacity range is marked "extrapolated" and
  left out when another reference is in range.
- **Material:** the median is multiplied by the Towler & Sinnott material factor (316SS 1.3; 22Cr duplex 1.5 as a
  proxy).
- **Installed cost:** the Towler & Sinnott factorial ISBL direct cost for fluid plants, C_CS [1.8 fm + 1.4]. This covers
  erection, piping, instruments, electrical, civil, structures and lagging.
- **Pumps:** textbook pump correlations are for general-purpose pumps, so the API 610 factor 1.5 used by NeqSim is
  applied to them as well.
- **Outliers:** items where NeqSim falls outside -30%/+50% of the median (the class 4 band) get a remark.

`setCostMethod(CostMethod.NEQSIM)` keeps the NeqSim estimator costs (Turton bare module). The Cost benchmark sheet
shows every method per item in both modes.

`setCalibrationFactor(category, factor)` applies a calibration factor from the company's own cost history. Use the
ratio of actual cost to estimate on completed projects. Calibrating against your own data is the step that moves a
list from textbook accuracy to company accuracy.

### Benchmark result on a 7-area offshore platform

The test model has 37 major equipment items:
- 3-stage separation and oil export;
- recompression and export compression with anti-surge;
- dew-point control, condensate stabiliser (with its reboiler listed separately), produced water, fuel gas and flare.

| Category | Items | NeqSim / median of methods (min - median - max) |
|---|---|---|
| Pressure vessels | 11 | 0.44 - 1.00 - 1.30 |
| Heat exchangers | 13 | 1.00 - 1.00 - 1.20 |
| Pumps | 6 | 0.63 - 1.05 - 1.12 |
| Compressors | 4 | 0.65 - 0.91 - 0.97 |
| Columns | 1 | 0.98 |

Installed cost: NeqSim bare module 66.7 MUSD against the factorial median-of-methods 56.7 MUSD (+18%). Before the
corrections below the figures were 29.3 against 47.4 MUSD (-38%).

Corrections made in NeqSim from this benchmark:
- **Turton CEPCI basis:** the Turton correlations were escalated from CEPCI 607.5 (2019) instead of their own basis,
  397 (2001), so every Turton cost was 35% low. `CostEstimationCalculator.CEPCI_TURTON_2001` is now used.
- **CEPCI values:** `CEPCI_2021` 708.8, `CEPCI_2023` 797.9 (published annual averages), `CEPCI_2024` 797.0 and
  `CEPCI_2025` 810.0 (approximate; set the published value with `setCostBasis` when it is available).
- **Vessel bare module:** separators now use Turton's vessel pressure factor and the vessel constants (horizontal B1
  1.49 / B2 1.52, vertical 2.25 / 1.82) through `calcVesselBareModuleCost`, instead of a pressure step table that
  gave 1.65 at 120 barg.
- **Minimum wall:** separator walls are not thinner than the minimum practical wall for rigidity (5 mm up to 1 m
  diameter, rising to 12 mm above 3 m; Sinnott, Section 13.5).
- **Shell-and-tube weight:** the sizing weight now includes tubes (19.05 mm, 14 BWG), tubesheets, channels and
  baffles, with the bundle diameter from Sinnott Eq. 12.3b. Typical results are 20-30 kg/m2; before, only the shell
  was counted.
- **Motors:** pump motors and electric compressor drivers use the Towler & Sinnott explosion-proof motor
  correlation; the previous curve was about 5x below the published motor costs.
- **Sieve trays:** Seider's correlation is now applied with the diameter in feet and the factor for fewer than 20
  trays (it was evaluated with metres).
- **Columns:** the list feeds the column cost estimate with its listed diameter, height, trays and design pressure;
  before, the estimate used its defaults (1.0 m x 10 m, 20 trays, 1000 kW reboiler).

- **Vessel pressure factor from the code wall:** Turton's vessel factor is the ratio of the required wall to the
  6.3 mm base wall, with the wall at S E = 850 bar (an old carbon-steel allowable). NeqSim now takes the wall of the
  vessel itself: `SeparatorCostEstimate` uses the designed wall, and the list the ASME VIII-1 UG-27 wall of the
  listed allowable stress and joint efficiency (`getVesselPressureFactorFromWall`). For the 110 barg HP separator
  the factor drops from 44 to 31.
- **Fabrication floor:** a reference below 3 USD per kg of shell and heads (CEPCI 797.9, escalated;
  `setVesselCostFloor`) is left out of the median and marked "below fabrication floor". The plate alone costs about
  1 to 1.5 USD/kg. Seider's horizontal-vessel curve flattens for heavy walls and gives 1.7 USD/kg for the 350 t HP
  separator.
- **Multistage pumps:** `PumpCostEstimate` multiplies the pump (not the motor) by the square root of the number of
  stages of the pump design (API 610 selection, about 200 m per stage). This gives 1.41 for two stages, against the
  ratio 1.59 of Seider's two-stage and single-stage type factors (2.7 / 1.7). High-head pumps went from 0.78 to
  1.05-1.12 of the median.
- **Compression sections:** `CompressorCostEstimate` derives the number of sections from the overall pressure ratio
  (at most 3.5 per section, `setMaxPressureRatioPerSection`) when it is not set, and applies its multi-section
  factor. The ratio-8.3 LP recompressor is now two sections (0.64 to 0.76 of the median).

Remaining differences, documented rather than corrected:
- **Compressors between correlations:** in its 450-3000 kW range Turton's centrifugal compressor with the
  explosion-proof motor is 0.57-0.64 of Seider at every size, and Towler & Sinnott is 2-3x Seider. This is a
  difference between the published data sets, not a size-range effect. Large trains agree only because they are
  priced as parallel units. The 600 kW MP recompressor is 0.65 of the median. No published factor closes this gap,
  so none is applied; calibrate with `setCalibrationFactor(Category.COMPRESSOR, f)` from company data.
- **Small items** (a 500 mm flare drum, a 1 m3/h pump) are 0.4-0.6 of the median. The fixed costs in the references
  dominate at this size; the cost impact is small.

This benchmark compares methods with each other, not with actual project costs. The spread between methods is a
measure of the estimate uncertainty. Calibration to company data is still needed for class 3 accuracy.

## Master equipment list of an existing plant

For an existing plant the list should carry the plant tags and the as-built sizes, and it should be checked against
the plant register. Every item has a NORSOK Z-DP-002 style type code (`getTypeCode()`: VA separator, VG scrubber,
VB/VE column, HA/HB/HC/HJ exchangers, KA compressor, PA pump) and the source of its tag (`getTagSource()`).

```java
EquipmentList mel = new EquipmentList(plantModel)
    .setDesignPressureRule(EquipmentList.DesignPressureRule.NORSOK_P002)
    .setTagStyle(EquipmentList.TagStyle.NORSOK);
EquipmentListComparison cmp = new EquipmentListComparison(EquipmentListComparison.fromEquipmentList(mel),
    EquipmentListComparison.readCsv(Paths.get("register_mel.csv")));
cmp.compare();
double precision = cmp.getPrecision();   // listed items found in the register
double recall = cmp.getRecall();         // register items (in scope) found in the list
String report = cmp.toJson();            // metrics, counts per category, matches with deviations, unmatched items
```

`EquipmentTag` normalises the tag styles of different registers and simulators to one key: `20-VA01A`, `20VA001A`,
`VA20001`, `HA-21-009A`, `C-VA-20-007`, grouped `20-VA01A/B` and `20-HB05A/D` (range A to D) and sub-units
`30-VG101A(1)`. The comparison matches exact tags, a train modelled once against its parallel units ("parallel
unit"), and one registered machine modelled as parallel machines ("suffix variant").

### Qualification against five plants (2026-12)

The list was generated from five operations models of producing offshore plants. It was compared with the
main-equipment tags of each plant register and with the unit operations of the UniSim model of the same plant. Findings and fixes:

| Finding | Evidence | Fix |
|---|---|---|
| Plant tags in unit names were replaced by generic tags, so 0% of the list matched the register | 0 of 190 listed items matched | Plant tags adopted; precision 35-86% (median 61%) |
| Temperature/pressure "setter" heaters listed as exchangers | 12-22 extra items per plant (4 of 5 plants) | Name-pattern exclusion |
| The list re-sized vessels and overwrote the model's as-built geometry | 50 dimensions vs datasheets: -63% to +236% before; 37 within 3% after (13 lengths not modelled) | Geometry restored; as-modelled size used |
| Generic design-pressure margin below NORSOK for MOP up to 35 barg | 40 items (e.g. MOP 10 barg: 12.0 vs 13.5 barg) | `NORSOK_P002` rule |
| Register tag styles and simulator grouped names not comparable | 5 tag styles across the plants | `EquipmentTag`, `EquipmentListComparison` |

Not changed, with reason:
- Operating pressures differ from UniSim by up to 34 bar. This is a basis difference: the NeqSim models use one
  plant-data window, the UniSim case is a design or as-built study case.
- Installed driver ratings are larger than the listed ratings. The list gives the minimum standard rating for the
  simulated duty. It already uses `CompressorDriver.getRatedPower()` when the model attaches a driver.
- Vertical scrubbers sized by NeqSim (when only the diameter is modelled) are up to 3.4 times longer than the datasheets (median 2.0x for 13 scrubber lengths).
  This is a `SeparatorMechanicalDesign` sizing weakness, recorded as an improvement proposal.
- Recall of the register was 5-12% (UniSim 9-31%). It measures how much of the plant the operations model represents
  (pumps, utilities and parallel trains are left out), not the list.

## Early-phase design (no datasheets)

For concept and FEED-screening work, use `setVesselSizeBasis(VesselSizeBasis.SIZED)`, the NORSOK P-002 design pressure
rule and `setDesignFlowFactor(1.10)` (NORSOK P-002 9.3.5.1 requires at least 10 % on scrubber flows; TR1965 Table 2-1
10-25 % gas, 20 % liquid). The factor scales the vessel gas and liquid sizing flows, the driver rating basis and the
exchanger duty and area, and it is written to the basis sheet. Vertical scrubbers get their height from the TR1965 /
NORSOK P-002 levels and internal distances, and horizontal separators may raise the liquid level up to half the
cross-section before the diameter grows. See [Early-phase process and equipment design](early_phase_equipment_design.md)
for the workflow (UniSim H&MB to NeqSim) and the accuracy against built plants.

## Scope of the costs

- Purchased equipment cost is FOB.
- Installed cost is the bare-module cost: equipment plus the materials and labour to install it, with material and
  pressure factors.
- Bulk materials, indirects, contingency and owner's costs are not included; add them with
  `ProcessCostEstimate` or the project estimate.
- Correlations are on a US Gulf Coast basis. Use `setCostBasis(cepci, year, locationFactor, "Norway offshore")` for
  another location.

## Related

- [Cost estimation framework](COST_ESTIMATION_FRAMEWORK.md): the correlations and the process cost rollup.
- [Equipment datasheets](equipment_datasheets.md): per-equipment JSON datasheets.
- Skill `neqsim-equipment-cost-estimation`, agent `mechanical-design`.

The compressor's configured driver type and nameplate shaft power take precedence over sizing rules.
When the model has no driver, the list infers an electric motor or gas turbine using
`setGasTurbineDriverAbove` and applies the sizing margin. The NeqSim purchase estimate sizes the
compressor body on shaft duty and its driver on the listed rating. Package comparison with the electric-motor
references applies only to a conventional electric motor. Gas and steam turbines use their respective NeqSim
cost correlations. A reciprocating engine uses the gas-engine proxy with a fuel-basis remark.
A variable-frequency motor package requires a vendor quote for the drive and motor. A directly
expander-driven compressor lists the compressor body, with the expander costed separately.
A turboexpander uses its own mechanical design and the expander correlation for its configured shaft load.

### Packed absorbers from equilibrium stages

Use `EquipmentList.addPackedColumn(PackedColumnSpecification)` to combine solved
equilibrium separators into one physical packed tower. Supply a unique equipment
name and tag, unambiguous bottom-to-top stage names in the same process area,
the registered metal packing, the project HETP in m/stage, the allowable fraction
of flood, the combined end allowance in m, and the design-to-operating flow
ratio. The equivalent hydraulic calculation rates every stage, selects one
shell diameter at the governing load, and reports packing height, shell tangent
length, wall, calculated pressure drop and a minimum wetting check. Each member
is recorded in the scope reconciliation. The report calculates boundary mass
flow from top gas and bottom liquid products.

For the median-of-methods estimate the three methods benchmark the carbon-steel
shell. Each carries the same absorber-estimator allowance for packing, liquid
distributor and mist eliminator before material and installation factors. The
purchase estimate excludes a separate condenser or reboiler. Confirm HETP,
liquid distribution and turndown against project or supplier data.

### Packed absorbers, strippers and equivalent equilibrium stages

The packed-tower mechanical design sizes one physical shell from the simultaneous vapour and liquid loads. With a
`SimpleTEGAbsorber` or `WaterStripperColumn`, configure the persistent `getMechanicalDesign()` and call
`calcDesign()`, or call `autoSize()` to apply the result. The legacy `SimpleAbsorber` uses its configured stage count
only as a mechanical design input. For a tower built from distinct solved `Separator` stages, pass the ordered list to
`AbsorberMechanicalDesign.forEquilibriumStages(stages)`. This creates a separate physical design object and preserves
the stage vessels' geometry. Sizing each equilibrium stage as a vessel would count the same tower several times.

`configurePacking(preset, hetpM, designFloodFraction, endAllowanceM)` sets the physical packing and height basis.
The preliminary defaults are metal Mellapak-250Y, 0.60 m per theoretical stage, a 0.70 flooding fraction,
2.0 m total tangent-to-tangent end allowance and a simultaneous flow factor of 1.10. These are screening assumptions.
Specify a service-specific HETP, end clearances for feed distribution, disengagement and sump volume, material and
weld efficiency at design temperature, corrosion allowance and project design pressure before refining the estimate.
`setMinimumDesignPressureBarg` accepts a design-pressure floor, and `setShellMaterialBasis` accepts allowable stress
in MPa and weld joint efficiency.

For `SimpleAmineAbsorber`, specify HTU and NTU with `calcPackingHeight(htuM, ntu)`. Sizing compares the two terminal
vapour and solvent loads and retains the required bed height from that mass-transfer calculation. The legacy
`RateBasedAbsorber` uses the solved mass rates and properties of its individual segments and its physical bed height,
specific surface and void fraction. Select a mechanical packing preset with a hydraulic factor representative of the
process packing.

For `RateBasedPackedColumn`, the mechanical design uses the process model's own packing, active bed height and
converged segment loads. Changing its discretization does not multiply the packing height. Re-run the process after
applying a new diameter and assess the resulting profile. For `SimpleAmineRegenerator`, its lumped overhead after
condensation cannot establish internal steam traffic. Supply `configureRegeneratorLoads(vapor, liquid, bedHeightM)`
with internal operating streams including stripping steam and reflux, and the project's mass-transfer height. Sizing
rejects absent phase flow, invalid properties and an incomplete operating basis.

The existing NeqSim packing hydraulics calculate each section's GPDC flooding capacity. The largest rounded-up
diameter is rated across all sections. `getFloodingPercent()`, `getGoverningStage()`,
`isWettingAdequate()` and `getPackedBedPressureDropPa()` describe the design throughput. The pressure drop covers
packing only. The gas/liquid distribution, operating/turndown wetting, foaming, outlet demisting and high-pressure
vendor hydraulic and mass-transfer performance need separate confirmation. GPDC is a preliminary screening method
for structured packing. Product data and vendor rating requirements are available in the
[Sulzer structured packing brochure](https://www.sulzer.com/en/-/media/files/products/separation-technology/brochures/english/structured_packings_e10686_en_web.pdf).

The pressure-vessel standard calculates the shell at the selected inside diameter and positive internal differential
design pressure, including corrosion allowance. A practical minimum wall is applied before rounding up to a millimetre.
Dry weight uses the cylindrical shell, two 2:1 ellipsoidal heads at screening shell thickness, metal packing solid
fraction and a 10% allowance on shell and heads for supports and attachments. The native absorber cost estimate
receives the actual vessel dimensions, active packing volume and internal type. External pressure, supports, wind,
seismic loads, local stresses, nozzle reinforcement, actual head thickness, shipping and framing require further
mechanical design. The results are conceptual sizing and estimating outputs.

### Preliminary process sizes and referenced packages

A reactor model that sizes only a chamber, process tube, solids inventory or
utility reports that scope and its native engineering quantity. Complete package
weight and purchase cost remain open. A configured vendor-module bank reports
the project reference, installed net envelope, duty and standby counts, and
dry mass per unit. The dry-weight total includes every installed unit once.
A project quote is required for the purchase cost.
