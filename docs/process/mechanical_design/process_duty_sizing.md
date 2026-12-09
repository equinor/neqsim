---
title: Process-duty sizing for separation and thermal equipment
description: Preliminary sizing routes, required engineering inputs, units and validation limits.
---

# Process-duty sizing for separation and thermal equipment

Use the solved design case at actual stream pressure and temperature. The following routes produce preliminary equipment dimensions or capacities. Some calculations determine a shell, while others determine only the active surface, working volume or vendor rating needed to select the equipment. Nameplate mechanical loads and package costs require their own design basis.

The equipment-specific design returned by `getMechanicalDesign()` is live. Repeated calls on the same unit retain its configured inputs and results. Use `copyForSizing()` for an independent study. Designs derived from `EquipmentBoundMechanicalDesign` have instance identity, so editing or sizing them preserves their hash key.

| Physical unit | Entry point | Required basis and calculated result |
|---|---|---|
| Black-oil separator | `getMechanicalDesign().setSizingBasis(...)`, then `calcDesign()` | Supply the seconds represented by the flash inventories, gas load factor in m/s, oil and water residence times in s, tangent length/ID, and design gauge pressure in bar. The larger diameter required by gas capacity at half-full level or total retained liquid inventory controls. Reports shell ID, tangent length, wall thickness and shell-and-head mass. |
| Flare or flare stack | `getMechanicalDesign().calcDesign()` | Screen the design relief-gas load using complete-combustion duty in MW. Tip density and speed of sound use the isothermally flashed gas at the selected tip pressure (default 1.01325 bara). Returns tip ID, header ID, point-source radiation distance, stack height and screening weight. |
| Membrane separator | `getMechanicalDesign().calcDesign()` | Set active membrane area in m² or set `setDesignPermeateFlux` in mol/(m²·s) and solve a positive permeate flow. Required area equals permeate molar flow divided by the net design flux. Module choice and `setAreaPerModule` determine element count. The spiral-wound screen accommodates up to six elements per housing. |
| Standalone reboiler | `setUtilitySpecification(...)`, then `getMechanicalDesign().calcDesign()` | The reboiler copies the supplied utility specification. Edit the unit-owned basis with `getUtilitySpecification()` or submit a replacement. Use solved duty, a design overall coefficient in W/(m²·K), and utility supply temperature or approach. The heat-exchanger design reports area, geometry, estimated weight and heat-transfer basis. |
| Adsorption or PSA bed | `sizeForWorkingCapacity` | Supply component, on-stream hours, capture fraction, usable cyclic capacity in kg/kg and inlet superficial gas velocity in m/s. Sets bed diameter and length from actual gas throughput and required adsorbent inventory. Uses the same void-fraction and density convention as `getAdsorbentMass()`. |
| Single adsorber pressure housing | `getMechanicalDesign().setVesselBasis(...)`, then `calcDesign()` | Sizes the pressure shell from active bed ID and length, design internal differential pressure and an explicit end allowance. For a packed adsorption/PSA bed the dry weight includes its charge. For `SimpleAdsorber`, supply superficial gas velocity and transfer height via HTU × NTU. |
| Pressure filter or rotary vacuum filter | `sizeForFiltrateFlux` | Sets cloth area from solved, single-liquid filtrate flow divided by measured net flux in m³/(m²·h). Use flux averaged over the full operating cycle, including wash and discharge. |
| Hydrocyclone in the separator package | `getMechanicalDesign().setLinerDesignBasis(...)`, then `calcDesign()` | Provide vendor capacity per active liner at a minimum upstream-to-underflow pressure drop, cone diameter, reject fraction, housing slots and spares. The solved aqueous and oil feed rates determine the active liner count. Free gas requires an explicit vendor-qualified limit. The shared housing design provides shell, heads, nozzles, liner inventory and package weight. |
| Sharp-edged orifice | `sizeForDesignDifferential` | Supply actual upstream pipe ID in m, downstream tapping pressure in bara and tapping arrangement. Solves the bore for the inlet mass flow using the existing discharge and expansibility models and applies the resulting geometry. |
| Contact dryer | `sizeHeatingSurface` | Supply the design overall coefficient in W/(m²·K) and effective utility-to-product mean driving temperature in K. Returns heat-transfer area in m² for the solved positive heat input. |
| Continuous crystallizer | `sizeForResidenceTime` | Gross volume in m³ equals the actual liquid inlet rate times the specified residence time divided by the normal working fill fraction. |
| Liquid–liquid mixer-settler | `sizeContactStageVolume` | Returns gross contact volume in m³ **per stage** from additive inlet liquid rates, the configured contact time and the supplied working fill fraction. |
| Solids centrifuge | `sizeEquivalentSettlingArea` | Returns the manufacturer's required nominal equivalent settling area in m² from actual slurry rate, limiting gravity settling velocity in m/s and a tested efficiency relative to ideal sigma theory. |
| Screw press | `sizeInletFlightDiameter` | Calculates feed-end flight diameter from wet-feed volumetric rate, configured rpm, shaft/flight diameter ratio, pitch/flight diameter ratio and test-based net conveying fraction. |

## Interpretation and validation

The black-oil result sizes a horizontal barrel with half its area and volume allocated to each service. The reported steel mass assumes two 2:1 ellipsoidal heads of shell thickness and a density of 7,850 kg/m³. Oil/water settling, internals, supports, nozzle loads, surge capacity, external pressure, final head thickness and code verification require separate checks. Flash input amounts must share a declared time basis.

The flare calculation screens relief gas at a nominated pressure and inlet temperature. Check credible combined relief cases, header backpressure, assisted tip vendor geometry, radiation at each receptor, dispersion and structural loads separately. The stack may calculate a lower heat release for its emissions scenario; the thermal sizing screen uses the available heat of complete combustion. For membrane skids, the net flux must represent the same feed composition, recovery and pressure conditions as the solved case. Confirm winding/packing, skid layout, membrane replacement and pressure-housing details with a supplier.

Orifice sizing is restricted to single-phase, turbulent, subcritical duty, a pipe ID of 71.12 mm to 1 m, a minimum bore of 12.5 mm and a diameter ratio of 0.1 to 0.75. Compressible service requires a downstream-to-upstream tapping-pressure ratio of at least 0.75. Check tapping geometry, installation, roughness and metering uncertainty for the final application.

Verify adsorption breakthrough and pressure drop after setting bed size. For liquid–liquid extraction, verify phase separation, transfer efficiency, emulsion and settling capacity. For the crystallizer, specify residence time from the applicable kinetics. Centrifuge sigma is an equivalent settling area, and the screw result covers the feed end. Vendor solids-discharge capacity, torque and mechanical integrity require separate checks.

The analytical closure and API integration tests are in `AdditionalProcessEquipmentSizingTest`, `EquipmentMechanicalDesignTest` and `BlackOilSeparatorTest`.
