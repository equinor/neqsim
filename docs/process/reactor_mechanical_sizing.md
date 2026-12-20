---
title: Mechanical sizing for reactors
description: Capacity bases, geometry and mechanical scope for reactor shells, tubes, catalytic beds, hot chambers and quench.
---

# Preliminary reactor sizing

Call `getMechanicalDesign()` on the installed process unit, supply the project design basis and call `calcDesign()`. Run the flowsheet first for designs that use actual outlet flow or heat removal. The versioned snapshot from `toDesignDataJson()` gives SI units and the geometry basis. The following routes use the same equipment objects as the process calculation.

| Equipment | Project or model inputs | Calculated quantity and scope |
|---|---|---|
| StirredTankReactor, Fermenter, FermentationReactor, AnaerobicDigester, EnzymeTreatment | Specified vessel volume or inlet space time, optional working fill fraction | Cylindrical vessel volume, diameter, length, shell/head thickness, bare vessel and equipped weight. A specified capacity takes precedence. Catalyst mass and bed support allowance are zero. |
| WaterGasShiftReactor, AmmoniaSynthesisReactor, ClausCatalyticConverter and SubDewPointSulfurReactor | Single gas-phase feed, explicit standard GHSV, material allowable stress at design temperature, catalyst bulk density | Packed volume, catalyst charge, shell and head thickness, bed pressure drop and vessel cost screen. The standard feed basis uses NeqSim Sm³ at 288.15 K and 101325 Pa. |
| GibbsReactorCO2 and SulfurOxidationReactor | Actual inlet flow, specified space time, working fill fraction and material allowable stress | Homogeneous cylindrical vessel volume and shell, excluding catalyst. The equilibrium or screening reaction alone supplies no residence-time criterion. |
| GibbsReactor (also exposed as Reactor) | Existing actual-flow GHSV/LHSV basis or an explicitly supplied standard GHSV | Existing pressure-vessel and bed design. The new standard gas method has a separate setter so existing studies retain their space-velocity basis. |
| PlugFlowReactor, CatalyticTubeReformer, ReformerFurnace | Active tube length, inside diameter and number in parallel from the process model. Optional tube stock thickness and alloy density | Inside area and reaction volume of the coil, minimum parallel count for a target volume and optional straight tube metal mass. Furnace enclosure, headers and creep qualification remain separate. |
| CO2ImpurityKineticReactor and QualifiedCO2ImpurityKineticReactor | Cylindrical laboratory diameter and test-cell volume passed to `setReactorGeometry` | Test-cell bore, effective length, area and volume. Selecting pipeline time/length invalidates the laboratory geometry basis. |
| SyngasBurnerZone, FurnaceBurner, FiniteRateCombustionReactor, AutothermalReformer, PartialOxidationReactor, ClausReactionFurnace, ThermalIncinerator | Solved actual hot gas volumetric flow, required hot-gas hold-up time, clear chamber L/D | Clear reaction-zone volume and dimensions. The ATR and POX use the burner outlet upstream of reaction-bed or quench sections. MultiBurnerFiredHeater uses its specified chamber geometry when present. |
| QuenchSection | Solved heat removal and coolant enthalpy rise between delivery and discharge | Direct-contact coolant rate in kg/s. Spray/nozzle selection, contacting performance, entrainment and vessel size require additional design. |
| BiomassGasifier and PyrolysisReactor | Dry feed, design bed inventory per unit feed and effective bulk bed density, bed L/D | Dry solids inventory and active bulk bed volume/dimensions. Freeboard, refractory, solid transport and pressure shell remain separate. |

## Volume and weight basis

For an inlet-volume space time, working volume equals actual inlet flow multiplied by the specified time. Use `setWorkingFillFraction` when the shell includes a freeboard allowance. For a standard gas hourly space velocity, packed volume equals standard feed volume per hour divided by GHSV, and charge equals packed volume multiplied by catalyst bulk density. A preliminary bed fill of 70% of the cylindrical vessel volume and a vessel length/diameter ratio of four are used for fixed beds. The stirred vessel ratio is two. The fixed-bed route requires `setStandardGasHourlySpaceVelocity` and `setAllowableStressMPa` for the shift, ammonia and Claus catalyst models. Confirm pressure-vessel material, design metal temperature, catalyst loading, distribution and allowable bed pressure drop for each service. The separate maximum operating pressure/temperature inputs can capture design cases beyond the simulation.

For identical parallel tubes, inside area is $N\pi D_i L$ and active volume is inside area multiplied by $D_i/4$. `tubesForRequiredVolume` rounds the required number of tubes up and leaves the current process configuration intact. Tube metal takeoff uses the annulus between the selected OD and ID and excludes headers, supports and end closures.

For hot chambers, the specified hold-up time applies to actual gas flow at the process model's hot outlet. The result assumes the outlet density throughout the clear zone. A material balance across the burner, a vendor residence-time criterion and separate combustion, flame-envelope and refractory review govern the final geometry. The quench utility calculation divides the modeled heat removal in kW by the specified net coolant enthalpy rise in kJ/kg.

The biomass bed input `inventoryHours` means bed inventory (kg) per dry feed rate (kg/h). Select it on a consistent solids-conversion or pilot basis. The design reports bed inventory separately from dry equipment weight.

## Validation

`ReactorSizingRoutesTest` checks the equations against process streams, repeated design initialization, absent project inputs, invalidated lab geometry, tube unit conversion and count rounding. The core calculations size equipment for screening. Mechanical pressure and tube stock calculations require an independent materials, temperature, code and vendor review before procurement.

[Chemical-reaction engineering space-time definition, University of Michigan](https://public.websites.umich.edu/~elements/7e/02chap/summary.html)
