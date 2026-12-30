---
title: "Electrolyte Scale Prediction"
description: "Reference guide to ElectrolyteScaleCalculator — saturation indices with Davies or Pitzer activity coefficients for CaCO3, BaSO4, CaSO4 and SrSO4 in produced and injection brines. Covers ion table conventions, ionic strength, Debye-Huckel A, temperature/pressure dependence, and worked examples per NACE TM0374."
---

# Electrolyte Scale Prediction

`neqsim.process.chemistry.scale.ElectrolyteScaleCalculator` computes
saturation indices (SI = log(IAP/Ksp)) for the four common oilfield mineral
scales. It uses the Davies equation for fresh water and the Pitzer model for salty water. For chloride-sulfate brines, the
pipeline sulfate screen also offers electrolyte CPA.

## Theory

The saturation index of a sparingly soluble mineral $M_aA_b$ is

$$
\mathrm{SI} = \log_{10}\frac{(\gamma_M[M])^a(\gamma_A[A])^b}{K_{sp}(T,P)}
$$

In fresh water, activity coefficients $\gamma_i$ are computed from the Davies equation:

$$
\log_{10}\gamma_i = -A z_i^2 \left( \frac{\sqrt{I}}{1+\sqrt{I}} - 0.3\,I \right)
$$

with ionic strength $I = \tfrac{1}{2}\sum_i c_i z_i^2$ and the Debye-Huckel
constant $A(T)$ evaluated from water dielectric and density.

### Salty water

The Davies equation holds up to an ionic strength of about 0.5 mol/L (about 25 g/L of salt). Above that it gives
coefficients that are far too high. The calculator selects the model from the ionic strength:

| Ionic strength, mol/L | Model | `getActivityModel()` |
|---|---|---|
| up to 0.3 | Davies, with ion pairs | `DAVIES` |
| 0.3 to 0.5 | gradual change between the two | `DAVIES_AND_PITZER` |
| from 0.5 | Pitzer with the parameters of PHREEQC, without separate ion pairs | `PITZER` |

`ScalePredictionCalculator` and the default mode of `MultiMineralScaleEquilibrium` use the same model and the same
solubility products. Saturation indices against PHREEQC with `pitzer.dat`, for a 150 g/L formation water at 80 °C and
pH 6.5:

| Mineral | PHREEQC | NeqSim |
|---|---|---|
| Calcite | 1.69 | 1.50 |
| Barite | 0.77 | 0.80 |
| Celestite | -0.84 | -0.89 |
| Anhydrite | -1.30 | -1.36 |

Limits of the Pitzer part:

- Barium and strontium use the sulfate parameters, with magnesium counted as calcium.
- Iron has no parameters, and uses the coefficient of magnesium. The result has a warning.
- The water must have electrical balance. The calculator uses chloride for this, and reports the chloride it used.
- Calcium sulfate is reported as gypsum or anhydrite, the one that is least soluble at the temperature
  (`getCalciumSulfateMineral()`).

Solubility products $K_{sp}$ are temperature- and pressure-corrected using
NIST critically evaluated data (Plummer & Busenberg 1982 for CaCO3; Monnin
1999 for sulfates).

## API

| Method | Purpose |
|--------|---------|
| `setTemperatureCelsius(double)` | Operating temperature |
| `setPressureBara(double)` | Operating pressure (affects sulfate Ksp) |
| `setPH(double)` | pH of the aqueous phase |
| `setCO2PartialPressureBar(double)` | CO2 partial pressure (drives carbonate equilibrium) |
| `setCations(Ca, Ba, Sr, Mg, Na, K, Fe)` | Cation concentrations [mg/L] |
| `setAnions(Cl, SO4, HCO3, CO3)` | Anion concentrations [mg/L] |
| `getCaCO3SaturationIndex()` | SI for calcite |
| `getBaSO4SaturationIndex()` | SI for barite |
| `getCaSO4SaturationIndex()` | SI for gypsum or anhydrite, see `getCalciumSulfateMineral()` |
| `getSrSO4SaturationIndex()` | SI for celestite |
| `getIonicStrength()` | I [mol/L] |
| `getDebyeHueckelA()` | A(T) |
| `getActivityModel()` | Model that was used |

Cation and anion setters take **mg/L** (the produced-water analysis
convention). Internally they are converted to mol/L using molar masses
40.08 (Ca), 137.33 (Ba), 87.62 (Sr), 24.31 (Mg), 22.99 (Na), 39.10 (K),
55.85 (Fe), 35.45 (Cl), 96.06 (SO4), 61.02 (HCO3), 60.01 (CO3).

## SI interpretation

| SI | Risk |
|----|------|
| < -0.5 | Undersaturated, dissolution possible |
| -0.5 to 0 | Near saturation, low scale risk |
| 0 to 0.5 | Slightly oversaturated, monitor |
| 0.5 to 1.0 | Moderate scaling, inhibitor recommended |
| > 1.0 | Severe scaling, immediate action |

These thresholds align with NACE TM0374 (laboratory test for scale
inhibitors) and NORSOK M-001 (materials selection guidance for produced
water systems).

## Worked example — North Sea injection-water mixing

A formation brine high in barium and strontium meets sulfate-rich seawater
injection. Predict barite and celestite scale risk at the wellbore (80 °C,
120 bara, pH 6.5):

```java
ElectrolyteScaleCalculator scale = new ElectrolyteScaleCalculator()
    .setTemperatureCelsius(80.0)
    .setPressureBara(120.0)
    .setPH(6.5)
    .setCO2PartialPressureBar(4.0)
    .setCations(1500.0,  // Ca
                 5.0,    // Ba
                80.0,    // Sr
               800.0,    // Mg
             12000.0,    // Na
               400.0,    // K
                 0.0)    // Fe
    .setAnions(20000.0,  // Cl
                 100.0,  // SO4
                 400.0,  // HCO3
                   0.0); // CO3

System.out.printf("Ionic strength I = %.3f mol/L%n", scale.getIonicStrength());
System.out.printf("SI(CaCO3) = %+.2f%n", scale.getCaCO3SaturationIndex());
System.out.printf("SI(BaSO4) = %+.2f%n", scale.getBaSO4SaturationIndex());
System.out.printf("SI(CaSO4) = %+.2f%n", scale.getCaSO4SaturationIndex());
System.out.printf("SI(SrSO4) = %+.2f%n", scale.getSrSO4SaturationIndex());
```

Typical output for this brine:

```
Ionic strength I = 0.696 mol/L
SI(CaCO3) = +0.69
SI(BaSO4) = +0.07
SI(CaSO4) = -1.42
SI(SrSO4) = -1.07
```

Barite is above saturation even with only 5 mg/L Ba, since its Ksp is very low (about 10⁻¹⁰). The index rises further when
seawater with about 2700 mg/L SO4 mixes in.
Standard mitigation is downhole or topside dosing of a phosphonate inhibitor
(see `ScaleInhibitorPerformance`).

## Coupling with deposition

### Locating the onset during brine mixing

`SulfateMixingOnset.locate` brackets a predicted sulfate saturation crossing at
fixed temperature and pressure, before any solid is removed. Supply two
charge-balanced **free-ion** analyses in mol/kg solvent water, not total-ion
analyses in mg/L. The mixing coordinate is the fraction of solvent water
contributed by the second brine. For example, for barium chloride and sodium
sulfate end members each at $0.001\ \mathrm{mol/kg}$:

```java
SulfateMixingOnset onset = SulfateMixingOnset.locate(
    ScaleBrineActivities.Model.ELECTROLYTE_CPA, SulfateMixingOnset.Mineral.BARITE,
    298.15, 1.01325, bariumBrine, sulfateBrine, 0.0, 0.5, 1e-6);
```

The lower and upper fractions bound the change from $\mathrm{SI}\leq0$ to
$\mathrm{SI}>0$. Select a bracket containing **one upward crossing**: both pure
brines can be undersaturated while intermediate mixtures are supersaturated.
The method does not search for unbracketed or tangential events. The electrolyte
CPA option uses CPA-MM `SHORT_RANGE`. Gypsum includes
the solvent activity factor $a_w^2$. Anhydrite uses the paired anhydrite
dissolution constant. Bracket width is numerical resolution, not experimental
uncertainty. This is not a prediction of induction time or deposited mass.

When the bracket is unknown, use
`SulfateMixingOnset.findFirstSampledCrossing(model, mineral, temperatureK, pressureBara, a, b, intervals, tolerance)`.
It steps from A toward B on a uniform grid in solvent-water mass fraction.
It refines the first interval ending at a positive SI and returns an
`Optional<SulfateMixingOnset>`. A positive SI at A is an invalid start for
an upward crossing. An empty result means all sampled SI values were
nonpositive. A narrow supersaturated interval can fall entirely between
samples. Compare finer grids before drawing conclusions. With the barite
example above, one interval misses the interior crossing. Ten intervals
detect it using either CPA-MM or Pitzer. The interval count controls
detection and cost, while the tolerance controls refinement after detection.

For calcium sulfate, there is a known limit to onset accuracy: against the
12 near-atmospheric [Power, Fabuss and Satterfield equilibrium measurements](https://doi.org/10.1021/je60029a005)
in the repository benchmark, CPA-MM has a mean absolute relative error of $10.27\%$, versus $2.68\%$ for Pitzer.
It is 23 to 33 % low without NaCl and within 4 % in 0.25 and 1 mol/kg NaCl.
These are **solubility errors**, not mixing-fraction errors. They do not
distinguish an error in free-ion activities from omitted ion association.
Use the Pitzer result as a comparison on this grid rather than interpreting
more bisection digits as a better onset prediction.

The separate Statoil electrolyte CPA scale flash uses molal ion activities for
screening, ion dosing and the native salt saturation, precipitation and
dissolution solvers. Its infinite-dilution ion coefficients are on the
mole-fraction scale, so $\gamma_i^{m}=x_w\gamma_i^{x}$ before multiplying by
molality. Water of crystallization uses $a_w$ relative to pure liquid water,
not water molality. This correction can change the predicted saturation ratio
and equilibrium solid amount in concentrated brines. Fitted interaction
parameters are unchanged. The comparison of screening with precipitation
covers sodium sulfate and gypsum in an aqueous chloride brine. Other
mineral reactions require their own checks of stoichiometry and constants.
The CPA-Advanced subclass retains its previous convention.

`ElectrolyteScaleCalculator` is a thermodynamic indicator only — it tells you
*if* scale is favoured. To estimate *how much* deposits where, pair it with
[`ScaleDepositionAccumulator`](closed_loop_deposition.md) which integrates
the default calcite correlation. Its sulfate mode evaluates the selected electrolyte model at each interval,
depletes dissolved ions and tracks suspended and deposited solid.

## Validation

The class is regression-tested in
[`ChemistryAdvancedModelsTest`](../../neqsim-process/src/test/java/neqsim/process/chemistry/ChemistryAdvancedModelsTest.java)
against the NACE TM0374 reference brines and synthetic mixing cases.

## Related

- [Mechanistic CO2 corrosion](mechanistic_corrosion.md)
- [Closed-loop deposition](closed_loop_deposition.md)
- [Compatibility & RCA guide](chemical_compatibility_guide.md)
- [MCP `electrolyteScale` schema](mcp.md#electrolytescale)
