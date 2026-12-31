---
title: "Amine CO2 Solubility (Kent-Eisenberg)"
description: "Screening-level CO2 vapor-liquid equilibrium for aqueous alkanolamine solvents (MEA, DEA, MDEA, activated MDEA) using the Kent-Eisenberg apparent-equilibrium-constant model. Covers the validated screening API, validation status, equations, and usage examples."
keywords: "amine, CO2 solubility, Kent-Eisenberg, MEA, DEA, MDEA, aMDEA, acid gas, absorption, loading, partial pressure, gas sweetening, carbon capture"
---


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

## Validation status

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

### Amines without reactions in the electrolyte model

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
