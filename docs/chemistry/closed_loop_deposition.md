---
title: "Closed-loop mineral deposition"
description: "Use a solved Beggs-and-Brills pipe to screen calcite or to track dissolved, suspended and deposited sulfate with electrolyte CPA or Pitzer activities."
---

# Pipeline mineral deposition

Use `ScaleDepositionAccumulator` after running a `PipeBeggsAndBrills` pipe. The default calcite correlation
takes Ca, bicarbonate, sulfate, Ba, Na and TDS in mg/L via `setBrineChemistry`. The default uses calcite SI,
a base deposition rate in kg/(m²·year), inhibitor effectiveness, crystal density and service years.
For a finite supply of barite or celestite, select `setSulfateDeposition` and specify the water chemistry and flow below.

## Barite and celestite

`SulfateDeposition` models a liquid-filled circular tube with steady operating volumetric flow and a fully mixed
inlet. Select one mineral for the traversal. Compare separate runs as scenarios. For competition for the same
sulfate pool use the coupled equilibrium solver. Summing walls from separate traversals would count the same feed twice.

| Input | Definition |
|---|---|
| Mineral | `ScaleMineral.BARITE` for BaSO₄ or `ScaleMineral.CELESTITE` for SrSO₄ |
| Activity model | `ScaleBrineActivities.Model.ELECTROLYTE_CPA` selects electrolyte CPA-MM. `PITZER` selects full aqueous Pitzer with the explicit PHREEQC sulfate parameter convention. |
| Ion feed | Charge-balanced free ion molalities, mol/kg solvent water. Include counterions and the NaCl background. |
| Water loading and flow | kg solvent water/m³ actual brine and m³ brine/s at operating conditions. Their product is solvent mass flow. |
| Bulk formation | First-order rate of relaxation toward the locally saturated composition, s⁻¹ |
| Wall attachment | Velocity of suspended-particle capture, m/s |
| Direct wall growth | Optional net growth velocity from dissolved ions, m/s. Defaults to zero. |
| Exposure | `setServiceYears` sets flow duration, using 365 days/year. A new call to `evaluate()` starts a fresh profile. |

For the public barite reproducer, take 1 mol/L NaCl, 1 mmol/L BaCl₂ and 1 mmol/L Na₂SO₄,
with an explicit example solvent loading of 0.98 kg water/L of solution. There are 1.002 mol/L each
of Na and Cl. Divide all four ion concentrations by 0.98 to obtain molalities. The feed has no
calcium, carbonate or CO₂. The pH-7 assumption is consistent with treating the specified salts as dissociated.
This sulfate-only calculation takes free-ion inputs and does not solve acid-base speciation.

The following calculation assumes `pipe` has been solved. The two rates are illustrative.

```java
Map<String, Double> ions = new LinkedHashMap<>();
ions.put("Na+", 1.002 / 0.98);
ions.put("Cl-", 1.002 / 0.98);
ions.put("Ba++", 0.001 / 0.98);
ions.put("SO4--", 0.001 / 0.98);
SulfateDeposition transport = new SulfateDeposition(ScaleMineral.BARITE,
    ScaleBrineActivities.Model.PITZER, ions, 980.0, 1e-5, 0.04, 1e-4);
ScaleDepositionAccumulator deposition = new ScaleDepositionAccumulator(pipe)
    .setSulfateDeposition(transport).setServiceYears(1.0 / 365.0).evaluate();
```

Each hydraulic interval supplies its midpoint pressure and temperature. An isothermal pipe supplies one temperature
for all intervals. Residence time uses the physical tube length, cross-section and brine flow. Fitting equivalent
length contributes pressure loss only. SI is evaluated at the inlet composition of each interval. The model holds
local activity coefficients constant within that interval and updates them downstream. Check spatial convergence when
temperature, pressure or composition changes rapidly.

Only the excess over local saturation is available to precipitate. Bulk formation and direct wall growth compete for that
excess. Suspended particles travel with the brine and can attach downstream, including when local formation stops.
Wall fluxes use the tube wall area per liquid volume, $4/D$. An inhibitor reduces both wall rates by the specified
fraction. Formation, capture and direct growth integrate simultaneously over the residence time. Kinetic redissolution,
detachment, induction on evolving surfaces, porosity and multiphase wetting are outside this model.

`toMap()` and `toJson()` report per-interval SI, outlet ion and suspended inventories, wall mass and compact-solid
thickness. The `sulfateTransport` entry gives the feed, effluent, total suspension and captured solid in mol/kg water,
water processed in kg, activity dataset, source omissions and effective rates. For each reacting ion, feed equals
effluent dissolved plus suspended plus accumulated wall formula units. A sulfate-free control produces zero solid.
The blockage projection uses half the initial radius as its historical linear thickness threshold.

The screening output reports `OUT_OF_DOMAIN` for predictive wall rates. The coefficient and SI checks and the published
tube comparison have distinct validity limits. The celestite solubility-product correlation in
`ScalePredictionCalculator` follows Reardon and Armstrong's 10–90 °C measurements. Wall capture for celestite is
uncalibrated. The [barite flow-loop benchmark](barite_flow_loop.md) gives wall masses, axial profiles and uncertainty for both electrolyte models. [Reardon and Armstrong (1987)](https://doi.org/10.1016/0016-7037(87)90007-X)

## Coupling to pipe hydraulics

Construct `ClosedLoopDepositionSolver(pipe, deposition)` with the same pipe and accumulator. Each iteration runs
hydraulics at a trial diameter, evaluates deposition, and updates the effective diameter from twice the maximum
radial thickness. The solver restores the original diameter after the iterations. Inspect `isConverged()`,
`getFinalEffectiveDiameterM()` and the diameter and thickness histories. The returned thickness represents an
exposure at each trial geometry. This fixed-point calculation does not integrate a moving boundary over time.

## Regression coverage

- [Pipeline inventory and kinetic limits](../../neqsim-process/src/test/java/neqsim/process/chemistry/scale/SulfateDepositionTest.java)
- [Calcite deposition compatibility](../../neqsim-process/src/test/java/neqsim/process/chemistry/ChemistryDepositionAccumulatorTest.java)
- [Closed-loop solver](../../neqsim-process/src/test/java/neqsim/process/chemistry/ChemistryCoupledModelsTest.java)
- [Electrolyte scale prediction](electrolyte_scale.md)
