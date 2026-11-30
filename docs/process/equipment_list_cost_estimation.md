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
| Design pressure | Larger of MOP + 10% and MOP + 2.0 bar, rounded up to 0.5 bar; minimum 3.5 barg; FV below atmospheric; ATM for atmospheric tanks | `setDesignPressureRule` |
| Design temperature | Max. operating + 30 C, rounded up to 5 C | `setDesignTemperatureRule` |
| MDMT | Lower of min. operating - 5 C and minimum ambient (default -10 C), rounded down to 5 C | `setDesignTemperatureRule` |
| Material (screening) | CS (1 mm CA dry, 3 mm wet); LTCS below -29 C; SS316L below -46 C; 22Cr duplex with free water and pCO2 above 0.5 bara; sour service flagged above 0.003 bara H2S with water (ISO 15156). Rotating equipment: CS casing, API material class to be confirmed | `setMaterialSelectionLimits`, `setMaterial` |
| Insulation | PP at 60 C and above, CC below 0 C | - |
| Heat exchanger type | NeqSim sizing selection; shell and tube when design pressure > 25 barg or design temperature > 150 C (gasketed plate limit) | - |
| Column height | Theoretical trays x 0.61 m + 3.0 m when not designed | `setColumnHeightRule` |
| Driver rating | Pumps 125 / 115 / 110% of shaft power (<= 22, <= 55, > 55 kW, API 610); compressors 110% (API 617); next standard IEC motor size | `setGasTurbineDriverAbove` |
| Sparing | As modelled; installed spares per category | `setInstalledSpares` |
| Weights | Dry = shell (casing), internals and nozzles from the mechanical design. Skid piping, structure and E&I are bulk weights and are left out. Operating adds liquid at normal level; test = dry + water-filled volume | - |
| Cost | NeqSim estimator of each unit, with the selected material, CEPCI, location factor and currency | `setCostBasis`, `setCurrency`, `setEstimateClass` |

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
    2:1 heads, +10%); a difference of more than 1.5x is noted;
  - shell-and-tube weights are compared with 30 kg/m2;
  - where the mechanical design gives no weight, the independent estimate is used and labelled.
- **Correlation range:** compressors above 3 MW and pumps above 300 kW, which the calculator costs as parallel units.
- **Model faults:** for example a pump whose outlet pressure is not above its inlet pressure.

The data status is `Sized` or `Sized - holds`.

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
