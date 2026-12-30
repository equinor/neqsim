---
title: Fire and blowdown calculation enhancements
description: This note summarizes how to extend NeqSim blowdown calculations with rigorous fire exposure models.
---

# Fire and blowdown calculation enhancements

This note summarizes how to extend NeqSim blowdown calculations with rigorous fire exposure models.

## Heat transfer modelling (wetted vs. unwetted)
- Use the `FireHeatTransferCalculator` utility to compute inner/outer wall temperatures with
  separate film coefficients for wetted and unwetted regions. The calculator solves a 1-D thermal
  resistance network so that external fire temperatures and internal boiling/convective coefficients
  can be applied consistently. Wetted and dry areas can be pulled directly from a `Separator` via
  `getWettedArea()` / `getUnwettedArea()`, so dynamic level changes during blowdown feed into the
  fire heat flux sizing automatically.
- Representative coefficients:
  - Wetted zones: high internal film coefficients (nucleate boiling/forced convection)
  - Unwetted zones: lower internal coefficients to reflect vapor-side natural convection
- The `SurfaceTemperatureResult` object reports heat flux and both metal surface temperatures so
  material-strength checks can be driven by actual wall metal temperature.

## Fire heat loads
- **Legacy API 521 pool fire**: `FireHeatLoadCalculator.api521PoolFireHeatLoad(wettedArea, F)` gives
  the total heat input in W from 43,200·F·A^0.82 with A in m², the SI form of 21,000·F·A^0.82 Btu/h
  with A in ft². It applies with adequate drainage and firefighting. Otherwise use
  `ReliefValveSizing.calculateAPI521FireHeatInput(area, false, false)` (coefficient 70,900) and multiply by F.
  NeqSim 3.32.0 and earlier used 6.19e6 here, which gave 143 times too much heat. Recalculate results from
  this method, `FireExposureScenario.api521PoolFire` and `SeparatorFireExposure`.
- **Generalized Stefan–Boltzmann**: `FireHeatLoadCalculator.generalizedStefanBoltzmannHeatFlux(...)`
  provides radiative heat flux using emissivity and view/configuration factors. Combine with
  convective terms for jet fires or shielding adjustments.
- **Live flare radiation**: `SeparatorFireExposure.evaluate(config, flare, distanceM)` can fold in the
  actual flare heat duty and radiant fraction (via `Flare.estimateRadiationHeatFlux`) at a specified
  horizontal distance so you can compare environmental fire sizing vs. radiation from the burning
  gas itself.

## Vessel rupture assessment (Scandpower guideline)
- Use `VesselRuptureCalculator.vonMisesStress(P, r, t)` to derive von Mises stress from hoop and
  axial components for thin-walled vessels.
- Compare against material allowable tensile strength via `ruptureMargin` or
  `isRuptureLikely` to flag impending rupture. Feeding these checks with the metal temperatures from
  the heat-transfer calculator allows temperature-dependent strength curves to be implemented later.

These utilities are designed to plug into existing blowdown scenarios and flare models so that
transient depressurization can be tracked alongside external fire loads and structural integrity.
The helper `SeparatorFireExposure.evaluate(...)` (or `separator.evaluateFireExposure(...)`) wraps
area lookup, heat-load estimation, wall temperatures, and rupture checks into a single call so the
fire calculations can be dropped into a process simulation loop without hand-wiring each piece.
If you want the separator inventory to warm up from the calculated fire load, set the duty on the
separator (`separator.setDuty(fireResult.totalFireHeat())`) and call `separator.runTransient(...)`
so the energy balance absorbs that heat during the timestep.

## VesselDepressurization integrated S-B fire model

For `VesselDepressurization` blowdown simulations, a built-in Stefan-Boltzmann fire model is
available that applies fire heat at the outer wall boundary of the transient wall heat conduction
solver. This is the recommended approach for vessel/tank fire depressurization cases because:

- Fire heat goes through the wall (1-D conduction) before reaching the gas, producing physically
  correct temperature profiles
- Preset fire types cover common Scandpower and API 521 scenarios (`SCANDPOWER_JET`,
  `SCANDPOWER_POOL`, `API_JET`, `API_POOL`)
- Custom radiative and convective parameters are supported via `setSBFireParameters()`
- Results match HydDown and Unisim behavior

See [Vessel Depressurization - Stefan-Boltzmann Fire Model](../process/equipment/vessel_depressurization.md#stefan-boltzmann-fire-model) for full API reference and worked examples.

## Separator fire blowdown worked example
The runnable `SeparatorFireDepressurizationExample` (`neqsim-process/src/test/java/neqsim/process/util/example/SeparatorFireDepressurizationExample.java`)
illustrates how to couple a separator depressurization to the flare with the fire utilities:
- Dynamic separator blowdown via `BlowdownValve` + `Orifice` feeding a `Flare`
- API 521 pool-fire loads plus generalized Stefan–Boltzmann radiative flux
- Wetted vs. unwetted wall temperatures from `FireHeatTransferCalculator`
- Von Mises rupture margin from `VesselRuptureCalculator`
- Optional separator temperature rise using `separator.setDuty(fireResult.totalFireHeat())`

To run the illustration:
```bash
./mvnw -Dexec.classpathScope=test -Dexec.mainClass="neqsim.process.util.example.SeparatorFireDepressurizationExample" exec:java
```
The output prints separator pressure, flow to flare, wall temperatures, rupture margin, and fire
heat metrics at each timestep so the fire impact on depressurization can be reviewed end-to-end.
