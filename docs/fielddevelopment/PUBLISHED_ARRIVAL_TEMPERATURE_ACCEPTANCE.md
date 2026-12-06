---
title: "Published Steady Arrival-Temperature Acceptance"
description: "Open-access buried-pipeline comparator for the canonical NeqSim route thermal solver."
---

# Published steady arrival-temperature acceptance

`PublishedBuriedPipelineArrivalTemperatureAcceptanceTest` exercises the existing
`FieldNetworkTopology` / `LoopedPipeNetwork` route and
`SubseaProductionSystem.applyLineThermalDesigns(...)` contract. It does not introduce a second
thermal model, topology, hydraulic solver, or design-optimization path.

## Public comparison basis

The open-access study by Yuan et al., *Energy Science & Engineering* (2023),
[doi:10.1002/ese3.1446](https://doi.org/10.1002/ese3.1446), reports one-dimensional and
cross-dimensional steady heat-transfer results for a buried hot-oil pipeline. Its length sweep
uses a 600 mm inside diameter, 1.5 m burial depth, a 40 degrees Celsius inlet, and a uniform
0 degrees Celsius natural-soil temperature field.

| Length | Published 1-D outlet | Published cross-dimensional outlet |
| ---: | ---: | ---: |
| 50 km | 33.51 °C | 33.45 °C |
| 100 km | 28.39 °C | 28.31 °C |
| 150 km | 24.41 °C | 24.34 °C |

The acceptance fixture identifies one uniform effective U-value from the 100 km
cross-dimensional result, then holds that value fixed for the 50 km and 150 km predictions. This
separates the externally supplied thermal boundary from the canonical route solver's length
scaling. The route remains one typed pipeline edge with its existing Darcy-Weisbach hydraulic
selection.

## NeqSim acceptance result

The exact local fixture produced the following values:

| Length | Published cross-dimensional outlet | NeqSim outlet | Absolute difference |
| ---: | ---: | ---: | ---: |
| 50 km | 33.45 °C | 33.6512 °C | 0.2012 K |
| 100 km | 28.31 °C | 28.3100 °C | 0.0000 K |
| 150 km | 24.34 °C | 23.8166 °C | 0.5234 K |

The 100 km point is the calibration point. The 50 km and 150 km values are predictions under the
same effective U-value and must remain within 0.7 K of the independent cross-dimensional results.
Run the acceptance with:

```bash
./mvnw -Dtest=PublishedBuriedPipelineArrivalTemperatureAcceptanceTest test
```

## Qualification boundary

This is independently traceable, published cross-model evidence for steady **length scaling when
an effective uniform U-value and buried-depth ambient temperature are supplied**. It does not
qualify NeqSim prediction of soil temperature, soil conductivity, burial resistance, crude-oil
properties, wax, temperature-dependent U-values, route-varying thermal profiles, multiphase heat
transfer, field arrival temperature, cooldown, startup, or a commercial simulator.

The NeqSim fixture uses a single-component liquid to isolate the existing route energy equation;
it does not reproduce the paper's heavy-oil PVT model. The calibrated U-value is evidence input,
not a NeqSim prediction. Project use still requires measured or independently qualified fluid,
insulation, burial and ambient-temperature data and a separately accepted arrival-temperature
tolerance.
