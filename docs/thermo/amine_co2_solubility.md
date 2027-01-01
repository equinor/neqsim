---
title: "Amine CO2 Solubility (Kent-Eisenberg and Pitzer)"
description: "Pitzer speciation and natural gas contact for MEA and MDEA. Screening-level CO2 vapor-liquid equilibrium for aqueous alkanolamine solvents (MEA, DEA, MDEA, activated MDEA) using the Kent-Eisenberg apparent-equilibrium-constant model. Covers the validated screening API, validation status, equations, and usage examples."
keywords: "amine, Pitzer, CO2 solubility, Kent-Eisenberg, MEA, DEA, MDEA, aMDEA, acid gas, absorption, loading, partial pressure, gas sweetening, carbon capture"
---


For reactive MEA or MDEA, see [Pitzer equilibrium](#pitzer-equilibrium-for-mea-and-mdea) below.

NeqSim provides a fast, screening-level model for the solubility of carbon dioxide
in aqueous alkanolamine solvents. It implements the classic
**Kent-Eisenberg** approach: acid-gas speciation is governed by a small set of
*apparent* (lumped) equilibrium constants, and the physically dissolved free CO2
is related to its partial pressure through Henry's law.

The model is intended for **process screening** — solvent selection, loading and
circulation-rate estimates, and qualitative comparison of primary, secondary and
tertiary amines. It is **not** a custody-grade VLE package.

---

## Supported amines

| Amine | Type | Class enum | Molar mass (g/mol) | Typical loading window (mol CO2 / mol amine) |
|-------|------|------------|--------------------|----------------------------------------------|
| MEA   | Primary   | `MEA`   | 61.08  | 0.2 – 0.5 |
| DEA   | Secondary | `DEA`   | 105.14 | 0.2 – 0.5 |
| MDEA  | Tertiary  | `MDEA`  | 119.16 | 0.1 – 1.0 |
| aMDEA | Activated MDEA (MDEA + piperazine) | `AMDEA` | 119.16 | 0.1 – 1.0 |

Primary and secondary amines (MEA, DEA) form a stable carbamate, bind CO2
strongly at low loading, and saturate near a stoichiometric limit of about
0.5 mol/mol. Tertiary MDEA cannot form a carbamate; it promotes bicarbonate
formation, binds CO2 more weakly, and can be loaded toward 1.0 mol/mol.

`AmineKentEisenberg` (the core static model) supports `MEA`, `DEA` and `MDEA`.
`AmineSystem` (the convenience wrapper) additionally accepts `AMDEA`, which is
mapped to the MDEA correlation for the screening partial-pressure path.

---

## Theory

CO2 absorbed into an aqueous amine is partitioned between a small amount of
*physically dissolved* (free) molecular CO2 and a much larger pool of chemically
bound species (bicarbonate, carbonate, carbamate). Only the free CO2 sets the
vapor-phase partial pressure through Henry's law:

$$
p_{CO_2} = H_{CO_2}(T)\,[CO_2]_{\text{free}}
$$

The free-CO2 concentration is found from the loading (total absorbed CO2 per mole
of amine) by solving the apparent-equilibrium speciation. For a tertiary amine
the dominant reaction is bicarbonate formation:

$$
CO_2 + R_3N + H_2O \;\rightleftharpoons\; R_3NH^+ + HCO_3^-
$$

For primary and secondary amines, carbamate formation dominates at low loading:

$$
CO_2 + 2\,R_2NH \;\rightleftharpoons\; R_2NCOO^- + R_2NH_2^+
$$

The temperature dependence of the Henry coefficient drives the absorber /
stripper duality: cold solvent holds CO2 at low partial pressure (absorption),
while hot solvent rejects it at high partial pressure (regeneration).

---

## Validated screening API

The **design-default, validated** entry point is the partial-pressure calculation.
There are two ways to call it.

### 1. Static model (`AmineKentEisenberg`)

```java
import neqsim.thermo.util.amines.AmineKentEisenberg;
import neqsim.thermo.util.amines.AmineKentEisenberg.AmineType;

// Solvent molarity from mass fraction and amine molar mass
double molarity = AmineKentEisenberg.amineMolarity(0.50, 119.16); // 50 wt% MDEA -> ~4.36 mol/L

// CO2 partial pressure [bara] at 40 C and loading 0.4 mol CO2 / mol MDEA
double pCO2 = AmineKentEisenberg.partialPressureCO2Bara(
    AmineType.MDEA, 313.15, molarity, 0.40); // ~0.229 bara
```

`partialPressureCO2Bara(type, temperatureK, amineMolarity, loading)` returns the
equilibrium CO2 partial pressure in **bara**. It returns `0.0` at zero loading and
throws `IllegalArgumentException` for non-physical inputs (negative temperature,
molarity, or loading).

### 2. Convenience wrapper (`AmineSystem`)

```java
import neqsim.thermo.util.amines.AmineSystem;
import neqsim.thermo.util.amines.AmineSystem.AmineType;

AmineSystem solvent = new AmineSystem(AmineType.MDEA, 313.15, 1.0);
solvent.setAmineConcentration(0.50); // 50 wt% MDEA
solvent.setCO2Loading(0.40);          // mol CO2 / mol amine

double pCO2 = solvent.getCO2PartialPressure(); // validated screening path, ~0.229 bara
```

`AmineSystem.getCO2PartialPressure()` is the validated screening path used in
design workflows. For `AMDEA` it uses the MDEA correlation.

### Heat of absorption (optional)

```java
import neqsim.thermo.util.amines.AmineHeatOfAbsorption;
import neqsim.thermo.util.amines.AmineHeatOfAbsorption.AmineType;

AmineHeatOfAbsorption hoa = new AmineHeatOfAbsorption(AmineType.MEA, 0.30, 0.30, 313.15);
double dH = hoa.calcHeatOfAbsorptionCO2(); // kJ/mol CO2 (negative = exothermic)
```

---

## Pitzer equilibrium for MEA and MDEA

Use `AmineSystem.getPitzerEquilibrium()` to obtain the CO2 fugacity, pH, individual species,
ionic strength and water activity of a loaded solvent. This calculation leaves the existing
Kent-Eisenberg getter and electrolyte CPA flash unchanged. Use the total analytical amount
of CO2 for loading, including chemically bound carbon.

```java
import neqsim.thermo.util.amines.AmineSystem;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium;

AmineSystem solvent = new AmineSystem(AmineType.MEA, 313.15, 60.0);
solvent.setAmineConcentration(0.30);
solvent.setCO2Loading(0.35);
PitzerAmineEquilibrium.Result r = solvent.getPitzerEquilibrium();
double fugacityBar = r.co2FugacityBar();
double leanLoading = PitzerAmineEquilibrium.loadingAtFugacity(
    AmineType.MEA, 393.15, 2.0, 0.30, 0.20);
```

At 40 °C this gives 0.000680 bar CO2 fugacity, pH 9.145 and 2.402 mol of carbamate per kg
of **free** water. At 120 °C and an imposed stripping fugacity of 0.20 bar the predicted
lean loading is 0.249 mol CO2/mol MEA. The fugacity above a specified liquid can exceed
total pressure. This indicates a driving force for desorption and does not describe a
stable two-phase flash.

### Reactions, activities and parameters

Let A denote MEA or MDEA and AH+ the protonated amine. All logarithms in the parameter
correlations are natural logs with temperature in K. Each solute activity is the molality
times its activity coefficient divided by 1 mol/kg. Water uses a pure liquid standard state.

| Reaction | Parameter source |
|---|---|
| H₂O ⇌ H⁺ + OH⁻ | Wagner et al., Table 9, I |
| CO₂ + H₂O ⇌ H⁺ + HCO₃⁻ | Wagner et al., Table 9, II |
| HCO₃⁻ ⇌ H⁺ + CO₃²⁻ | Wagner et al., Table 9, III |
| AH⁺ ⇌ A + H⁺ | Wagner et al., Table 9, IV for MEA and Kamps and Maurer for MDEA |
| MEA + HCO₃⁻ ⇌ MEACOO⁻ + H₂O | Wagner et al., Table 9, V, MEA only |

The solver balances amine, carbon, charge and free water using H⁺ as the proton convention.
One mole of water is consumed for each mole of hydroxide, bicarbonate or carbonate.
The carbamate reaction returns the water consumed in bicarbonate formation. Multiply
each reported molality by `freeWaterKg()` to recover moles per kg of **initial** water.

- [Wagner et al. (2013)](https://doi.org/10.1021/je301030z) give the reaction and Henry
  coefficients in Tables 9 and 10 and MEA interactions in Table 13.
- [Ermatchkov et al. (2006)](https://doi.org/10.1021/ie0604270) give MDEA set II in
  Table 4 and the ordered Pitzer sums in Appendix I. [Kamps and Maurer (1996)](https://doi.org/10.1021/je960141+)
  give the dissociation constant of MDEAH⁺.
- The implementation differentiates the same molal excess Gibbs energy for solutes and
  water. It reuses NeqSim's Pitzer water Debye-Hückel coefficient and attenuation function.
  It includes the ionic-strength dependence of MDEA–bicarbonate and the multiplicities of
  repeated species in third virial terms. Unlisted interactions are zero only within each
  specified amine fit. The ordinary [Pitzer salt catalog](pitzer_parameter_provenance.md) is unchanged.
- CO2 fugacity equals the Henry coefficient times molecular CO2 activity times the Poynting
  factor. NeqSim uses the water saturation pressure and the limiting molar volume from
  [Villafáfila García, equation 2-23](https://backend.orbit.dtu.dk/ws/files/5459463/Ada%20Villafafila%20Garcia%2C%20ph.d..pdf).
  Reaction constants have no additional pressure correction here.

### Natural gas contact and regeneration

Open the complete [MEA process](../../examples/process-json/pitzer-mea-co2-removal.json) or
[MDEA process](../../examples/process-json/pitzer-mdea-co2-removal.json) using `ProcessSystem.fromJsonAndRun(json)`.
The executable [process test](../../neqsim-process/src/test/java/neqsim/process/equipment/absorber/PitzerAmineProcessTest.java)
shows both solvents, stream construction, repeat runs and a JSON round trip. Use a flashed
dry gas with CO2 and a hydrocarbon or nitrogen carrier. Supply the solvent as apparent amine,
water and optional CO2 at the same pressure. Hold the solvent stream aqueous with
`setForceSinglePhase(PhaseType.AQUEOUS)` to keep the analytical carbon inventory intact.

1. Connect the two feeds to `SimpleAmineAbsorber`, set its amine type, and enable
   `setUsePitzerEquilibrium(true)`. Each trial updates the EOS gas composition as carbon
   transfers. The outlet satisfies the gas and liquid CO2 fugacity equality at the inlet
   solvent temperature. Gas fugacity is the product of mole fraction, fugacity coefficient
   and total pressure. A loaded solvent can release CO2 into a cleaner gas.
2. Connect the rich stream to `SimpleAmineRegenerator`. Set the same amine type, choose the
   reboiler temperature in °C, set `setOverheadWaterMolRatio(0.0)` for full water reflux
   and call `setPitzerEquilibrium(2.0, 0.20)` for 2 bara and 0.20 bar CO2 fugacity in the
   stripping vapour. The imposed fugacity controls desorption. If the feed already contains
   less CO2 than the equilibrium amount, the unit strips none.
3. Read the sweet gas, rich solvent, lean solvent and overhead CO2 streams. The fixed
   efficiencies and target loading are inactive in equilibrium mode. Process JSON records
   `usePitzerEquilibrium` on the contactor and `pitzerEquilibrium` with `pressureBar` and
   `co2FugacityBar` on the regenerator.

The example uses 100 mol/s of dry gas at 60 bara with 88% methane, 5% ethane, 1% nitrogen
and 6% CO2 by mole. An SRK gas at 35 °C contacts 12 mol/s of amine at 40 °C. The initial
lean loading is the value returned by the 120 °C regeneration calculation. This closes
the solvent material balance in one pass. Cooling and repressurisation are external.

| Solvent | Lean loading | Rich loading | Sweet gas CO2, mol% | CO2 in overhead, mol/s |
|---|---:|---:|---:|---:|
| 30 wt% MEA | 0.2485 | 0.6011 | 1.847 | 4.231 |
| 40 wt% MDEA | 0.0241 | 0.4787 | 0.575 | 5.456 |

This is one isothermal equilibrium contact with a specified stripping boundary. Only CO2
transfers. The results depend on the selected concentration and lean loading. They do not
rank solvent kinetics or predict a column's stage count. Heat estimates use the existing
shortcut correlations. The model does not solve the water vapour balance in the reboiler,
hydrocarbon solubility, an adiabatic temperature profile or a closed energy recycle.

### Countercurrent absorber

Use the same flashed dry gas and apparent solvent streams at equal pressure. For example,

```java
SimpleAmineAbsorber column = new SimpleAmineAbsorber("Contactor", sourGas);
column.setAmineType("MDEA");
column.setLeanAmineInStream(leanAmine);
column.setPitzerEquilibriumStages(4);
column.run();
double capture = column.getCO2RemovalEfficiency();
```

The setter enables Pitzer and selects 1 to 500 ideal contacts independently of sizing trays.
The original boolean switch alone defaults to one. Gas enters the bottom and liquid enters
the top. Each stage matches EOS gas and Pitzer solvent CO2 fugacities at the lean temperature.
The solver updates the liquid profile until both the largest stage change and the overall
CO2 imbalance are within 1e-10 times the combined inlet CO2 flow. It throws after 500
unsuccessful sweeps. A single contact is solved directly.

For the 100 mol/s gas above and 12 mol/s amine at a lean loading of 0.15 mol/mol, four
ideal stages predict 98.88% capture with 40 wt% MDEA. This is a numerical example.
The single-contact exclusions also apply here. Only the outlet gas is checked for phase
stability. Use independent measurements before drawing conclusions about real packing.

### CO2 removal and reboiler duty in MCP

`runChemistry` with `analysis: "amineCO2Solubility"` gives the CO2 pressure or the loading of a solvent. See the
[tool reference](../chemistry/mcp.md#amineco2solubility).

`runProcess` takes the JSON examples above. Add `"includeOperatingReport": true` to get these values under
`operatingReport.equipment`:

| Unit | Fields |
|---|---|
| `SimpleAmineAbsorber` | `co2RemovalEfficiency`, `co2RemovalBasis`, `leanLoading_molPerMol`, `richLoading_molPerMol`, `heatOfAbsorption_kW`, `loadingWarnings` |
| `SimpleAmineRegenerator` | `richLoading_molPerMol`, `leanLoading_molPerMol`, `reboilerDuty_kW`, `desorptionDuty_kW`, `sensibleDuty_kW`, `strippingDuty_kW`, `specificReboilerDuty_MJPerKgCO2` |

`co2RemovalBasis` tells if the removal is calculated or is your own input. The MEA example gives a calculated removal of
70.5 % and 7.49 MJ/kg CO2. The duty is high because the example has no heat exchanger between lean and rich amine. With
a specified removal of 95 % in the same flowsheet, the gate is `warning` with the code `AMINE_LOADING`, because the rich
amine has a CO2 pressure of 22.1 bara and the gas has 3.6.

Set `pitzerEquilibriumStages` to 4 in the `properties` of the absorber, instead of `usePitzerEquilibrium`, for four ideal
countercurrent contacts. The same example then gives 85.2 % removal and 6.73 MJ/kg CO2.

`RateBasedAbsorber` does not work in process JSON. The solvent inlet is not connected, and the gate is `failed`. In Java
it uses the fugacities of the fluid and not the amine equilibrium on this page, so its result for a reactive amine can be
far wrong without an error.

### Checks and limits

The numerical domain is 293.15–393.15 K and 0.1–100 bara. MEA accepts 10–35 wt% and
0–0.80 mol CO2/mol amine. MDEA accepts 10–50 wt% and 0–1.20 mol/mol. Concentrations
exclude CO2. These bounds exclude the turnover observed when extrapolating the MEA fit.
The interaction regressions start at 313 K. The MEA carbamate constant above 333 K is
extrapolated as in Wagner. H2S, other solutes and blends need separate parameters.

[PitzerAmineEquilibriumTest](../../neqsim-process/src/test/java/neqsim/thermo/util/amines/PitzerAmineEquilibriumTest.java)
compares liquid fugacity with measured low-pressure CO2 partial pressure, using 1 bara
at 40 and 80 °C and 2.5 bara near 120 °C for the small Poynting correction. Mean absolute
relative differences are 5.96% for six MEA points and 2.62% for eight MDEA points from
the fitting studies. Those deviations include the approximation of gas fugacity by partial
pressure. The test also checks the Gibbs–Duhem identity and the analytical balances.

Five additional 30 wt% MEA measurements at 120 °C from
[Arshad, Table 4.1](https://backend.orbit.dtu.dk/ws/portalfiles/portal/105171968/Muhammad_Waseem_Arshad_978_87_93054_55_4_Web.pdf)
give loadings from 0.207 to 0.398 mol/mol. Using the reported partial pressures as
fugacities gives 0.203 to 0.375 mol/mol, with a maximum absolute error of 0.023 mol/mol.

High loading in concentrated MDEA needs particular care. [Dicko et al. (2010)](https://doi.org/10.1016/j.fluid.2009.11.012)
report 0.886 mol/mol at 323.15 K and 70.30 bara in methane, with CO2 fugacity near
4.09 bar. At this fugacity the model predicts 0.782 mol/mol. Conversely, at the measured
loading it predicts 8.70 bar, over twice the reported fugacity. Use measured equilibrium
data for the intended solvent and gas before sizing a contactor or regenerator.

## Experimental electrolyte CPA-MM comparison

Use this calculation only to diagnose liquid-model errors at a specified loading.
It does not change the reaction table, ordinary TP flash or absorber defaults.

```java
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.ElectrolyteCPAMMAmineEquilibrium;

var check = ElectrolyteCPAMMAmineEquilibrium.diagnose(AmineType.MDEA, 323.15, 70.30, 0.50, 0.886);
double fugacityBar = check.liquid().co2FugacityBar();
boolean needsReview = check.waterActivityAboveUnity() || check.fugacityAbovePressure();
```

The comparison holds the preceding molal reaction constants and Henry reference fixed.
It includes water dissociation, both carbonate equilibria, MEA or MDEA protonation,
and carbamate formation for MEA. The solvent basis uses H+ and free water.
For each solute, the molal activity coefficient is the CPA-MM fugacity coefficient
divided by its dilute aqueous value and multiplied by the water mole fraction.
The reference calculation uses 1e-14 mol of each active solute per mole of water
at the same temperature and pressure. Water uses the pure liquid limit.
MEACOO- has four sites with scheme zero in COMP. The private calculation assumes
no association for that ion. This assumption and the amine ion parameters need
independent qualification.

The table compares liquid fugacity with low-pressure CO2 partial pressure in kPa
using the Wagner and Ermatchkov points cited above. Exact feed amounts are in
`ElectrolyteCPAMMAmineEquilibriumTest`. The Pitzer model used these studies for fitting.

| Solvent | T (K) | Measured | Pitzer | CPA-MM |
|---|---:|---:|---:|---:|
| MEA | 313.21 | 9.02 | 9.505 | 15.691 |
| MEA | 313.21 | 29.2 | 31.559 | 64.949 |
| MEA | 352.83 | 11.8 | 12.102 | 12.884 |
| MEA | 352.83 | 55.2 | 61.972 | 73.292 |
| MEA | 392.0 | 12.2 | 12.116 | 10.781 |
| MEA | 392.0 | 41.6 | 44.429 | 40.430 |
| MDEA | 313.15 | 3.17 | 3.340 | 7.249 |
| MDEA | 313.15 | 5.68 | 5.562 | 19.097 |
| MDEA | 313.15 | 12.0 | 11.549 | 58.906 |
| MDEA | 313.15 | 19.0 | 19.297 | 185.414 |
| MDEA | 353.15 | 25.9 | 25.278 | 23.623 |
| MDEA | 353.15 | 19.5 | 19.933 | 21.782 |
| MDEA | 393.15 | 35.6 | 34.617 | 16.854 |
| MDEA | 393.15 | 21.5 | 21.670 | 15.545 |

Mean absolute relative deviation is 42.13% for MEA and 216.56% for MDEA with
CPA-MM versus 5.96% and 2.62% with Pitzer. All six MEA calculations with CPA-MM
give water activity above one. At the independent Dicko point above the imposed
liquid gives 121.70 bar with CPA-MM versus 8.70 bar with Pitzer and 4.09 bar measured.
Convergence therefore does not qualify these parameters for process design.
On the five independent Arshad MEA points above, evaluating pressure at measured
loading instead of inverting for loading gives 20.52% mean absolute relative deviation
for Pitzer and 13.00% for CPA-MM. The latter still predicts water activity of
1.031 to 1.048. The two diagnostic flags are screening checks and cannot establish phase stability.

### Experimental fitted CPA-MM interactions

Call `ElectrolyteCPAMMAmineEquilibrium.diagnoseFitted` with the same arguments as
`diagnose` to reproduce the trial. The two calculations share the reaction
constants, Henry reference, molecular parameters and nonassociating carbamate assumption.
The fitted model changes only the following dimensionless symmetric offsets to
the database binary interactions on a private liquid before evaluating either reference
or mixture fugacity. Temperature T is in kelvin.

| Pair | Offset |
|---|---:|
| Water / MEA | −0.125 |
| Water / MEA+ | −0.129 |
| Water / MEACOO− | −0.204 |
| Water / MDEA+ | −0.033 − 0.001325 (T − 353.15) |
| MDEA+ / HCO3− | −0.403 |

The neutral MEA offset was screened against the water-rich points at 374.09 and
362.81 K in [Cai et al. (1996), Tables 2 and 3](https://doi.org/10.1021/je960118o).
Approximating water activity by vapour mole fraction times total pressure divided
by pure water saturation pressure gives 0.9638 and 0.9604. The fitted values are
0.9617 and 0.9606. These are unloaded solutions. No measurements of water
activity in loaded solvent were fitted.

For each amine, the other offsets were estimated by finite-difference
least-squares updates of log(predicted fugacity / measured partial pressure)
with equal point weights on the six Wagner or eight Ermatchkov observations
above, then rounded. Only MDEA uses a linear temperature term. The offsets are
empirical and can compensate for errors in the pure-component and ionic data.
They are specific to this CPA-MM parameter set and the molal reference.

| Pressure comparison | Original CPA-MM | Fitted CPA-MM | Pitzer |
|---|---:|---:|---:|
| Wagner MEA, six calibration points | 42.13% | 3.55% | 5.96% |
| Ermatchkov MDEA, eight calibration points | 216.56% | 4.63% | 2.62% |
| Arshad MEA, five independent hot points | 13.00% | 16.07% | 20.52% |
| Dicko MDEA, four independent points near 13 bara | 680.64% | 38.80% | 7.85% |

Entries are mean absolute relative deviations at measured loading. The fitted
model gives water activity below unity for all eleven loaded MEA cases but
worsens hot MEA pressure predictions on average. At the separate 70.30 bara
Dicko state, fitted fugacity is 2.38 bar versus 4.09 bar measured. Neither
the low-pressure fit nor the water activity checks establish accuracy for
speciation, energy balances or absorber design. No general flash or process
unit selects these offsets.

## Kent-Eisenberg validation status

The model is adequate for solvent screening and loading/circulation estimates,
but not for final tower rating.

| Amine | Compared with | Deviation in CO2 pressure |
|-------|---------------|---------------------------|
| MEA | 235 points, 40 to 170 °C, 15 to 44 wt%, loading 0.1 to 1.3 | factor 1.2 on average. Above loading 0.2, 99 % of the points are within a factor of two |
| MDEA | Jou et al. (1982), 40 °C | within about a factor of two |
| DEA | not compared with data | unknown, use only for trends |

Below a loading of 0.2 the pressure over MEA is up to four times too low.

CO2 pressure over 30 wt% MEA, measured and calculated:

| Temperature, °C | Loading | Measured, kPa | NeqSim, kPa | Source |
|---|---|---|---|---|
| 40 | 0.25 | 0.0157 | 0.0128 | Dugas |
| 40 | 0.35 | 0.077 | 0.0661 | Dugas |
| 40 | 0.43 | 0.465 | 0.396 | Dugas |
| 40 | 0.50 | 4.22 | 3.73 | Dugas |
| 60 | 0.35 | 0.66 | 0.559 | Dugas |
| 80 | 0.37 | 4.44 | 4.68 | Dugas |
| 100 | 0.37 | 19.0 | 23.2 | Dugas |
| 120 | 0.39 | 62 | 122 | Xu |
| 120 | 0.42 | 237 | 202 | Xu |
| 120 | 0.49 | 387 | 549 | Xu |
| 140 | 0.41 | 613 | 512 | Xu |
| 160 | 0.36 | 724 | 704 | Xu |
| 40 | 0.71 | 442 | 496 | Wagner |
| 80 | 0.73 | 2,670 | 2,490 | Wagner |
| 120 | 0.71 | 7,070 | 5,330 | Wagner |

Selected regression anchors (verified in
`AmineCO2SolubilityTest`):

| Case | Condition | Verified result |
|------|-----------|-----------------|
| 50 wt% MDEA molarity | mass fraction 0.50, MW 119.16 | ≈ 4.36 mol/L |
| 30 wt% MEA molarity  | mass fraction 0.30, MW 61.08  | ≈ 5.03 mol/L |
| MDEA partial pressure | 40 °C, loading 0.10 | ≈ 0.0093 bara |
| MDEA partial pressure | 40 °C, loading 0.40 | ≈ 0.229 bara  |
| Carbamate vs bicarbonate | below half loading | MEA binds CO2 tighter than MDEA |
| Stripping ratio | 100 °C vs 40 °C, same loading | hot / cold pCO2 > 5× |

> **Experimental rigorous path.** `AmineSystem.getCO2PartialPressureRigorous()`
> runs a full electrolyte-CPA equilibrium (`SystemElectrolyteCPAstatoil`, mixing
> rule 10, amine physical-property model, chemical reactions enabled). It is
> **experimental and not yet calibrated** — it may return `NaN` when the
> equilibrium does not converge or the CO2 property cannot be read. An unavailable
> result is never substituted with zero partial pressure; check that the returned
> value is finite before using it. Use `getCO2PartialPressure()` for design work.

### Amines without reactions in the generic electrolyte flash

Some amine reactions are switched off in the reaction database, because their constants are not qualified. The
electrolyte models, such as `SystemElectrolyteCPAstatoil`, then keep the CO2 as dissolved gas:

| Amine | Active | Missing |
|---|---|---|
| MDEA | protonation | none |
| DEA | protonation | carbamate (`DEACOO-`) |
| MEA | none | protonation (`MEA+`) and carbamate (`MEACOO-`) |
| Piperazine | none | protonation (`Piperazine+`) and carbamate (`PZCOO-`) |

For 30 wt% MEA at 40 °C and a loading of 0.25, `SystemElectrolyteCPAstatoil` gives a CO2 pressure of 1,652 kPa,
where 0.0157 kPa is measured. NeqSim therefore does the following:

- `chemicalReactionInit()` logs a warning for a fluid with CO2 or H2S and one of these amines, once for each
  combination of missing reactions.
- `getChemicalReactionOperations().getMissingAmineReactions()` lists the missing reactions of a fluid.
- `AmineSystem.getCO2PartialPressureRigorous()` returns `NaN` for MEA, DEA and activated MDEA.

Other results of such a fluid, for example the pH, the bubble point and the gas from a flash, are still calculated and
are also wrong. Use `getCO2PartialPressure()` or `AmineKentEisenberg` for the CO2 pressure.

```java
SystemInterface fluid = new SystemElectrolyteCPAstatoil(313.15, 1.0);
fluid.addComponent("CO2", 0.12);
fluid.addComponent("MEA", 0.49);
fluid.addComponent("water", 3.89);
fluid.chemicalReactionInit();
List<String> missing = fluid.getChemicalReactionOperations().getMissingAmineReactions();
// [MEA protonation (MEA+), MEA carbamate (MEACOO-)]
```

### Coupled MDEA flash

For the standard eight-species CO2–water–MDEA system, `AmineSystem.runTPflash()`
uses the gas and aqueous roots selected by the phase search. For an ordinary
two-phase calculation, the MDEA solver takes over before repeated substitution
at fixed species amounts. Multiphase requests retain the full phase search.

The predictor holds the neutral activities and ionic activity coefficients
fixed for one update. It solves electroneutrality for the hydronium change,
then uses the carbon, amine and oxygen balances to update the species amounts.
A bounded secant step accelerates CO2 transfer. Each phase split recalculates
the fugacity coefficients and reaction residuals. Ions remain in the aqueous
phase. If the prediction is unsuitable or fails to converge, the solver restores
the feed and alternates full aqueous speciation with constrained phase splits.

The returned two-phase state must satisfy both the neutral log fugacity
tolerance (1e-8) and the reaction log residual tolerance (2e-6). Callers do
not need to repeat the flash. If absorption consumes the gas, the solver checks
an incipient vapor before accepting the aqueous state.

`ReactiveAmineFlashTest` checks loadings on either side of gas disappearance,
temperatures from 303.15 to 323.15 K and a pressure cycle from 1.01325 to 5 bara
and back. These tests establish numerical closure. Experimental solubility
accuracy, other amines, mixed acid gases and three-phase systems remain outside
this check.

To measure the median of 15 fresh flashes after eight warm-ups per case, run

```bash
./mvnw -Dtest=ReactiveAmineFlashTest -Dgroups=benchmark -DexcludedTestGroups=slow test
```

The timer includes property initialization in `runTPflash()` and excludes feed
construction. The test checks equilibrium and feed conservation after each run.

---

## References

- Kent, R.L., Eisenberg, B. (1976). *Better data for amine treating.*
  Hydrocarbon Processing, 55(2), 87–90.
- Jou, F.-Y., Mather, A.E., Otto, F.D. (1982). *Solubility of H2S and CO2 in
  aqueous methyldiethanolamine solutions.* Ind. Eng. Chem. Process Des. Dev.,
  21(4), 539–544.
- Dugas, R.E., Rochelle, G.T. (2011). *CO2 absorption rate into concentrated aqueous
  monoethanolamine and piperazine.* J. Chem. Eng. Data, 56, 2187–2195.
- Wagner, M., von Harbou, I., Kim, J., Ermatchkova, I., Maurer, G., Hasse, H. (2013).
  *Solubility of carbon dioxide in aqueous solutions of monoethanolamine in the low and
  high gas loading regions.* J. Chem. Eng. Data, 58, 883–895.
- Xu, Q. (2011). *Thermodynamics of CO2 loaded aqueous amines.* PhD thesis, University of Texas at Austin.
- Versteeg, G.F., van Swaaij, W.P.M. (1988). *Solubility and diffusivity of acid
  gases (CO2, N2O) in aqueous alkanolamine solutions.* J. Chem. Eng. Data, 33, 29–34.

---

## Related documentation

- [H2S Distribution Guide](H2S_distribution_guide)
- [Electrolyte CPA Model](ElectrolyteCPAModel)
- [Reactive Flash](reactive_flash)
- [Mass Transfer (CO2-amine systems)](../fluidmechanics/mass_transfer)
