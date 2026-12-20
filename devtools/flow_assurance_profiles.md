# Flow assurance profile studies

Use the existing runFlowAssurance and runChemistry tools with JSON input.
Report sample provenance, assumptions, tuning, holdouts, bounds and failures.

## Hydrate dose

```json
{"analysis":"hydrateDose","model":"CPA","components":{"methane":0.9,"water":0.1},
 "pressure_bara":60,"temperature_C":10,"requiredMargin_C":2,
 "waterBasis":"freeWater","waterKgPerHour":100,"maxKgPerKgWater":0.5,"inhibitor":"MEG"}
```

The dose is pure MEG, methanol or ethanol per total feed water mass.
The solver brackets the target formation temperature and retains a feasible
upper dose. A TP flash at operating conditions determines the aqueous
mass percent and loss to other phases. Check monotonicity, free water,
inhibitor purity and ice separately. This route does not infer saturation
water, convert water cut, or qualify salt dosing.

## Wax and thermal profile

Use analysis waxAppearance with model SRK or PR, components and optional
tbpFractions and plusFraction. Each cut takes name, moleFraction,
molarMass_kg_mol and density_g_cm3. Use one common mole basis. The
one-call Java method enableWaxModel already sets up the wax formers.
Choose waxModel Pedersen, Won, Wilson or Coutinho. waxBasis live retains
the feed. stockOil isolates oil flashed at 15 °C and 1.01325 bara.
Set temperatureRange with startC, endC and stepC. Bracket wax-free and
wax-positive raw samples. Bisection refines the 1e-8 mass threshold to
0.05 °C. Set onset tolerance to zero in Java for legacy interpolation.
No onset is inferred across failed points or beyond the grid.

Optional profilePoints contain km, temperature_C and pressure_bara.
Supply hydrateFluid separately with its own model and wet composition,
including any inhibitor. Positive margins mean the local temperature
exceeds onset. Use additional stations for a cooling history.
With sensitivityFraction 0.1 the mass changes by ±10% at fixed interactions.
That is a sensitivity study, not a confidence interval.

For calibration omit profilePoints. Provide waxCalibration with candidates
(an array of up to 24 objects with tripleFactor, fusionFactor and paraffinA),
wat_C and watSigma_C and/or fractions (temperature_C on the grid,
massFraction and sigma). Index -1 is the baseline. The lowest sum of squared
standardized deviations wins. Check against independent measurements.
Pour point does not equal equilibrium WAT. On a synthetic C19/C20+ stock
oil at 1 bara with a 10 °C grid, refined Pedersen, Won, Wilson and Coutinho
onsets were 63.65, 63.30, 62.91 and 62.44 °C. Coutinho reached 5.45 wt%
at 20 °C. A shared warm grid point can mask real differences. Check the
raw flash inventory before attributing a plateau to an activity model.

## Water analysis, mixing and precipitation

Use ScalePredictionCalculator.aqueousSpeciesMgL(stream.getFluid()) on a solved
aqueous stream. It uses corrected solution volume. Reconcile complexed
species and elemental totals before entering an analytical water analysis.
Convert mol/kg water using kg solvent/L times molecular mass in g/mol
times 1000. Never equate missing values with measured zeros.

```json
{"analysis":"multiMineralScale",
 "formationWater":{"ca_mgL":1500,"ba_mgL":80,"sr_mgL":200,"fe_mgL":0,"mg_mgL":0,"na_mgL":4000,"hco3_mgL":120,"so4_mgL":0,"tds_mgL":15000},
 "injectionWater":{"ca_mgL":400,"ba_mgL":0,"sr_mgL":8,"fe_mgL":0,"mg_mgL":1300,"na_mgL":11000,"hco3_mgL":120,"so4_mgL":2700,"tds_mgL":35000},
 "mixingFractions":[0,0.3,0.5,1],"waterFlow_LPerDay":1000000,"inhibitorDose_mgL":5,
 "profilePoints":[{"km":0,"temperature_C":106,"pressure_bara":100,"pCO2_bar":1},{"km":8,"temperature_C":20,"pressure_bara":60,"pCO2_bar":0.6}]}
```

These waters are illustrative. Use station-specific measured pH or positive
CO₂ partial pressure with bicarbonate for estimated pH. The independent
equilibrium states share ions within each station. Do not add their masses
along a line. Report the first station with positive initial SI and
inspect residuals. Java SI for an absent reactant is negative infinity.
The screening JSON marks ionAbsent. This does not establish low risk
after mixing. Davies above 0.5 mol/L is outside the screening range.

For separate gypsum and anhydrite set sulfateBrineModel to PITZER or
ELECTROLYTE_CPA and supply solventKgPerL and chlorideMolPerL per water,
fixed pH, charge-balanced sulfate/chloride chemistry and zero carbonate,
CO₂, magnesium and iron. Check dataset coverage. The phosphonate screen
is separate from untreated precipitation. It does not predict squeeze life.

Run python devtools/flow_assurance_plots.py result.json profile.svg for
either profile. For a PT overlay add --envelope envelope.json containing
branch names mapped to arrays of temperature_C and pressure_bara objects.
