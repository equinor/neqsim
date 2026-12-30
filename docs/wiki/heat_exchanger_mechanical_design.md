---
title: "Heat Exchanger Mechanical Design"
description: "The `HeatExchangerMechanicalDesign` class provides sizing estimates for shell-and-tube, plate-and-frame, air cooler, and double-pipe exchangers. It can be attached to a full two-stream `HeatExchanger`..."
---

# Heat Exchanger Mechanical Design

## Overview

For deposits inside tubes and their effect on process heat recovery and outlet pressures, see
[Fouling thermal-hydraulic rating](../process/mechanical_design/fouling_thermal_hydraulic_rating).

The `HeatExchangerMechanicalDesign` class provides sizing estimates for shell-and-tube, plate-and-frame, air cooler, and double-pipe exchangers. It can be attached to a full two-stream `HeatExchanger` or to single-stream `Heater` and `Cooler` units that supply an auxiliary utility specification. The mechanical design routine evaluates the candidate exchanger types, computes the required UA and approach temperatures, and selects a preferred configuration based on area, weight, or pressure-drop criteria.

## Prerequisites

For geometry-based gasketed plate rating, use
[`PlateHeatExchangerDesignCalculator`](../process/mechanical_design/plate_heat_exchanger_design).
It adds Martin chevron correlations, channel and port losses, effectiveness–NTU,
fouling, and separate frame and bolt plate limits. The generic `PLATE_AND_FRAME`
selection described below remains an area estimate.

- Run the process simulation so that the process-side temperatures, pressures, and duty are available.
- Ensure the equipment has been initialized (`initMechanicalDesign`) before requesting the sizing results.

## Two-Stream Heat Exchangers

For a `HeatExchanger`, the design routine uses the duty, stream inlet/outlet temperatures, and (if provided) UA or thermal effectiveness to compute the log-mean temperature difference (LMTD) and overall heat-transfer requirements. The selected exchanger geometry is exposed through `HeatExchangerSizingResult`.

```java
HeatExchanger exchanger = new HeatExchanger("hx", hotStream, coldStream);
exchanger.run();

exchanger.initMechanicalDesign();
HeatExchangerMechanicalDesign design = exchanger.getMechanicalDesign();
design.calcDesign();

HeatExchangerSizingResult result = design.getSelectedSizingResult();
System.out.println(result.getType() + " area = " + result.getRequiredArea());
```

## Single-Stream Heaters and Coolers

A `Heater` or `Cooler` needs a `UtilityStreamSpecification` so the mechanical design can derive the utility-side temperatures or heat capacity rate.

```java
Heater heater = new Heater("heater", feed);
heater.setOutTemperature(80.0, "C");

UtilityStreamSpecification utility = new UtilityStreamSpecification();
utility.setSupplyTemperature(180.0, "C");
utility.setReturnTemperature(160.0, "C");
utility.setOverallHeatTransferCoefficient(650.0);
heater.setUtilitySpecification(utility);

heater.run();
heater.initMechanicalDesign();
HeatExchangerMechanicalDesign design = heater.getMechanicalDesign();
design.calcDesign();
```

The specification supports setting:

- Supply and return temperature (in K or degC). Equal values describe a boiling or condensing utility.
- Approach temperature. Alone, it defines the supply temperature. Together with a supply temperature, it is the minimum that the result is checked against.
- Heat-capacity rate (`m*Cp`) to back-calculate the return temperature from duty.
- Overall heat-transfer coefficient. The given value is used for every exchanger type. Without it, the typical value of the type is used and reported as assumed.

You can also configure the utility through convenience setters such as `setUtilitySupplyTemperature`, `setUtilityReturnTemperature`, `setUtilityHeatCapacityRate`, and `setUtilityApproachTemperature`. `setHeatExchangerType("SHELL_AND_TUBE")` on the heater or cooler selects the exchanger type.

### How the area is calculated

1. The process stream is divided into 20 steps of equal heat. A flash at each step gives the real cooling or heating curve, so a condensing plateau is included.
2. The utility runs counter-current, with a temperature that is linear in the transferred heat.
3. Each step has its own logarithmic mean temperature difference. The mean for the exchanger is the total duty divided by the sum of UA over the steps.
4. For shell-and-tube, the area is divided by the correction factor F for shells with two or more tube passes. Shells are added in series until F is at least 0.75.

For a synthetic propane condenser (23,690 kg/h, 15 bara, 78 to 40 °C, water 25 to 35 °C, U = 800 W/(m2 K)) the end temperatures alone give a mean difference of 26.6 K. The cooling curve gives 15.5 K, and the shell-and-tube area is 227 m2.

`getThermalDesignSummary()` returns the result with units, and `getThermalWarnings()` returns the assumptions:

| Code | Meaning |
|---|---|
| `UTILITY_NOT_SPECIFIED` | No utility temperature. The area, dimensions and weight are placeholders based on the process temperature change. |
| `UTILITY_RETURN_ASSUMED` | Only a supply temperature or an approach was given, so the utility is taken as isothermal. |
| `OVERALL_COEFFICIENT_ASSUMED` | The typical coefficient of the type was used. |
| `APPROACH_BELOW_MINIMUM` | The smallest difference anywhere in the exchanger is below the given approach, or below `getMinApproachTemperatureC()`. |
| `SHELLS_IN_SERIES` | More than one shell is needed. The dimensions are for the total area in one shell. |
| `HEATING_CURVE_NOT_RESOLVED` | A flash failed, and only the end temperatures were used. |

`calcDesign()` throws an `IllegalStateException` when the utility is on the wrong side of the process temperature anywhere in the exchanger.

The result is a screening estimate for the solved duty, without area margin. One coefficient is used for desuperheating, condensing and subcooling. F is based on the end temperatures.

## Inspecting Sizing Alternatives

All evaluated designs are available through `getSizingResults()`. Use the selection helpers to control the preferred configuration:

```java
design.setCandidateTypes(
    HeatExchangerType.SHELL_AND_TUBE,
    HeatExchangerType.PLATE_AND_FRAME);

design.setSelectionCriterion(SelectionCriterion.MIN_WEIGHT);
design.calcDesign();
```

- `setManualSelection` forces a specific exchanger type when benchmarking alternatives.
- `setSelectionCriterion` controls the automatic choice (area, weight, or pressure drop).
- `getSizingSummary()` returns a short formatted overview suitable for logs or reports.

## Related Topics

- [Thermal-Hydraulic Design Guide](../process/mechanical_design/thermal_hydraulic_design) — tube-side/shell-side HTC correlations (Gnielinski, Kern, Bell-Delaware), overall U, pressure drops, LMTD correction factors, vibration screening, zone-by-zone analysis, and rating mode.
- [TEMA Standard Guide](../process/mechanical_design/tema_standard_guide) — TEMA classification and shell-and-tube design standards.
- `UtilityStreamSpecification` (JavaDoc) for the full list of utility parameters.
- Unit tests in `HeaterCoolerMechanicalDesignTest` illustrate heater and cooler sizing workflows.
- The README section "Heat exchanger mechanical design" (see below) for a short summary.
