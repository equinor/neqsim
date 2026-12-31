---
title: "Electrolyte CPA-MM (SystemElectrolyteCPAMM)"
description: "Electrolyte CPA model with Debye-Hückel and Born terms for chloride brines in equilibrium with gas, oil, MEG and gas hydrate: equations, parameters and their sources, measured accuracy and limits."
keywords: "electrolyte CPA, e-CPA, CPA-MM, SystemElectrolyteCPAMM, Debye-Hückel, Born, Huron-Vidal, brine, NaCl, CaCl2, MEG, hydrate, salting out, activity coefficient, osmotic coefficient"
---

`SystemElectrolyteCPAMM` is SRK-CPA with a Debye-Hückel term, a Born term and an ion-water
interaction. It handles brine in equilibrium with gas, oil, MEG and gas hydrate, and a calculation
is 3 to 12 times faster than with `SystemElectrolyteCPAstatoil`.

The original benchmarks date from 2026-11-29. The joint density fit and screening comparison below use the 2026-12-26 assessment.

## When to use it

| Fluid | Model | Reason |
|---|---|---|
| Water, gas, oil or MEG without ions | `SystemSrkCPAstatoil` | CPA-MM gives the same result and is slower |
| Chloride brine of Na+, K+, Ca2+, Mg2+ with gas, oil or MEG | `SystemElectrolyteCPAMM` | parameters checked against data, fastest electrolyte equation of state |
| Brine that also holds Sr2+, Ba2+ or SO4 2- | `SystemPitzer` for aqueous activities; `SystemElectrolyteCPAMM` with gas or oil | CPA-MM is checked against activity data to 3 mol/kg, see [strontium, barium and sulfate](#strontium-barium-and-sulfate) |
| Brine with bromide, bicarbonate or other ions | `SystemElectrolyteCPAstatoil` | CPA-MM has unchecked parameters for these ions and logs a warning |
| Reactive CO2 or H2S chemistry, scale | `SystemElectrolyteCPAstatoil` or `SystemPitzer`, subject to their own qualification gates | CPA-MM reactive parameters and observables are unqualified; inspect `getReactiveEquilibriumQualification()` |
| Water activity of a single-phase brine to 6 mol/kg | `SystemPitzer` | fitted directly to activity data |

## Use

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(278.15, 100.0);
fluid.addComponent("methane", 40.0);
fluid.addComponent("ethane", 4.0);
fluid.addComponent("propane", 2.0);
fluid.addComponent("n-heptane", 4.0);
fluid.addComponent("nC10", 4.0);
fluid.addComponent("water", 55.508);   // 1 kg
fluid.addComponent("MEG", 6.905);      // 30 wt% of water + MEG
fluid.addComponent("Na+", 0.5292);     // 3 wt% NaCl of water + NaCl
fluid.addComponent("Cl-", 0.5292);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);

ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
operations.TPflash();                  // gas, oil and aqueous phase

fluid.setHydrateCheck(true);
operations.hydrateFormationTemperature();
double hydrateTemperature = fluid.getTemperature("C");   // 7.6 °C
```

Add ions as separate components and keep the fluid electrically neutral. Use mixing rule 10 and
`setMultiPhaseCheck(true)`, as for the other CPA systems. The ions stay in the aqueous phase.

Activity and osmotic coefficients come from the aqueous phase:

```java
SystemElectrolyteCPAMM brine = new SystemElectrolyteCPAMM(298.15, 1.01325);
brine.addComponent("water", 55.508);
brine.addComponent("Na+", 1.0);
brine.addComponent("Cl-", 1.0);
brine.setMixingRule(10);
new ThermodynamicOperations(brine).TPflash();
brine.init(1);
PhaseInterface aqueous = brine.getPhase(0);
int cation = aqueous.getComponent("Na+").getComponentNumber();
int anion = aqueous.getComponent("Cl-").getComponentNumber();
double gamma = aqueous.getMolalMeanIonicActivity(cation, anion);   // 0.635; Pitzer reference 0.657
brine.init(1);
double phi = aqueous.getOsmoticCoefficientOfWater();               // 0.937; Pitzer reference 0.936
```

Tabulated activity coefficients are on the molality scale: use `getMolalMeanIonicActivity`.
`getMeanIonicActivity` returns the mole-fraction scale, which is larger by $1/x_{water}$ (3.6 % at
1 mol/kg and 11 % at 3 mol/kg of a 1:1 salt) and does not satisfy the Gibbs-Duhem relation
together with `getOsmoticCoefficientOfWater()`.

## Model

$$A^{res} = A^{SRK} + A^{assoc} + A^{DH} + A^{Born} + A^{ion-solvent}$$

| Term | Form |
|---|---|
| SRK and association | as `SystemSrkCPAs`: simplified radial distribution function $g = 1/(1 - 1.9\eta)$, the CPA parameters of the NeqSim database, mixing rule 10 |
| Debye-Hückel | extended form with a charge-squared weighted mean diameter by default or individual ion diameters (`DebyeHuckelDerivativeState`) |
| Born | ion solvation with the solvent permittivity and one Born radius per ion |
| Ion-solvent | one of two forms, below |

Without ions the model is `SystemSrkCPAs`. Water vapour pressure, gas solubility and hydrate
temperature of a salt-free fluid equal those of `SystemSrkCPAstatoil` for the fluids tested here.

### Two forms of the ion-solvent interaction

The form follows the ions of the fluid: `HURON_VIDAL` when every ion has Huron-Vidal parameters
(Na+, K+, Ca2+, Mg2+ and Cl-), `SHORT_RANGE` as soon as one ion has none.
`SystemElectrolyteCPAMM.setIonSolventModel` selects a form explicitly and `getIonSolventModel`
returns the one in use. Automatic selection follows component additions and removals. Selecting
`HURON_VIDAL` for a fluid containing an unsupported ion, or adding such an ion to a fluid pinned
to that model, throws `IllegalStateException` before changing the model or component inventory.

Saved CPA-MM phases from before model selection was introduced load with `SHORT_RANGE` pinned,
preserving their stored short-range enabled/disabled flag. Newer saved phases retain their selected
or automatic model. This migration preserves the model choice, not necessarily numerical results
across versions that also changed the underlying equations.

| | `SHORT_RANGE` | `HURON_VIDAL` |
|---|---|---|
| Ion-water interaction | separate term $W / (n_T\,T\,(1-\eta))$ | in the SRK term, Huron-Vidal mixing rule with non-randomness zero |
| Temperature dependence | linear | quadratic, $\Delta U/R = U_{ref} + \alpha[(1-T/T_\alpha)^2 - (1-T_{ref}/T_\alpha)^2]$ |
| SRK parameters of ions | the same for every ion, from database critical properties ($b$ = 17.8 cm3/mol) | no energy parameter, $b = N_A \pi \sigma^3/6$ |
| Permittivity | solvent value reduced by the ion volume fraction in the Debye-Hückel term | solvent value, temperature only |
| Ions with parameters | 45 names (7 ions refitted) | Na+, K+, Ca2+, Mg2+ and Cl- |
| Source | NeqSim | Olsen et al. (2021, 2023) |

In the Huron-Vidal form the mixing rule adds
$\sum_s \sum_{ion} n_s n_{ion}\,[(a_s/b_s)\,b_{ion} - (b_{ion}+b_s)\,\Delta U_{s,ion}/\ln 2]$
to the SRK energy parameter. By default $\Delta U$ is non-zero for water only: MEG, methanol, CO2 and
hydrocarbons have no interaction energy with the ions unless one is set as described next.

### Ion energies with MEG and methanol

An energy between an ion and a neutral component other than water can be set for one fluid. It uses
the same temperature function as water, $\Delta U/R = U_{ref} + \alpha[(1-T/T_\alpha)^2 - (1-T_{ref}/T_\alpha)^2]$,
and an amplitude $\alpha$ of zero gives a constant energy.

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(280.0, 73.5);
fluid.addComponent("methane", 5.0);
fluid.addComponent("water", 33.52);
fluid.addComponent("methanol", 9.363);   // 30 wt%
fluid.addComponent("Mg++", 1.0093);      // 9.61 wt% MgCl2
fluid.addComponent("Cl-", 2.0187);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);
// ion, solvent, energy/R at 298.15 K, T_alpha, amplitude (all in K)
fluid.setIonCosolventEnergy("Mg++", "methanol", -2979.0, 2668.7, 0.0);
fluid.setIonCosolventEnergy("Cl-", "methanol", -730.0, 2668.7, 0.0);

fluid.setHydrateCheck(true);
new ThermodynamicOperations(fluid).hydrateFormationTemperature();
double hydrateTemperature = fluid.getTemperature();   // 254.4 K; measured 255.49 K, 244.4 K without the energies
```

The numbers in the example come from a trial fit to a few hydrate points and only show that the term works.
Without a setting the energy is zero and results are unchanged. The setting follows clones, and applies to the
Huron-Vidal forms only: it is rejected while the short-range form is in use, and ignored if an added ion switches
the fluid to that form.

### Fitted energies for MEG and methanol

`useFittedIonCosolventEnergies()` sets the fitted values for every ion in the fluid. Call it after all components
are added. It returns the pairs without a fitted value, which keep their setting.

```java
List<String> missing = fluid.useFittedIonCosolventEnergies();   // empty if all pairs are covered
```

The values are **not** used by default. $U_{ref}$ in K, fitted on 28 December 2026
([NeqSim-Colab #987](https://github.com/EvenSol/NeqSim-Colab/issues/987)):

| Ion | MEG | Methanol | $\alpha$ [K], as for water | Data for MEG | Data for methanol |
|---|---|---|---|---|---|
| Na+ and Cl- (one shared value) | -1092.6 | -863.6 | 11523.2 | NaCl solubility (6), freezing (1) | NaCl solubility in pure methanol (3), freezing (2) |
| K+ | 277.0 | 987.0 | 7492.1 | KCl activity (24), solubility (6) | KCl solubility in pure methanol (3), freezing (1) |
| Ca2+ | -4648.4 | -3095.5 | -8675.1 | water activity (2), freezing (1) | vapour pressure of pure methanol (9), freezing (1) |
| Mg2+ | none | -3760.8 | -14650.4 | no data found | freezing (12) |

Only $U_{ref}$ is fitted. $T_\alpha$ is 2668.7 K. The amplitude is taken from the ion-water pair, because the data
do not determine it. Single-salt data give only the sum of the cation and anion terms, so the split between Na+ and
Cl- is a convention. The freezing and water activity data were corrected for the error of the model without salt and
without inhibitor.

**No hydrate data were used in the fit.** They are not fully blind either: the hydrate deviations of earlier trial
fits were known when the amplitude was tied to water and the melting-point equation below was left out. Most methanol
points and the freezing data for MgCl2 come from the same laboratory. Hydrate temperature on the same 108 measured points with salt and
inhibitor, calculated minus measured, in K:

| Points | | Default | Fitted energies | `SHORT_RANGE` | Separate depressions added |
|---|---|---|---|---|---|
| Salt up to 15 wt%, inhibitor up to 40 wt% (78) | mean | -4.38 | -0.15 | 0.75 | -0.27 |
| | mean absolute | 4.38 | 0.47 | 1.12 | 0.41 |
| | largest | 11.85 | 1.83 | 3.66 | 1.23 |
| Salt above 15 wt% (30, all MgCl2) | mean | -6.47 | 2.34 | 0.11 | 0.39 |
| | mean absolute | 6.47 | 2.34 | 0.81 | 0.88 |
| | largest | 13.42 | 4.41 | 2.24 | 1.73 |

A negative value overstates the protection.

- **Above 15 wt% MgCl2 the result is too warm**, 4.4 K on average with 21.6 wt% MgCl2 and 10 wt% methanol. The model
  is about 2 K too warm for that brine without inhibitor too.
- Only 10 of the points have MEG. Mg2+ with MEG has no value, so a fluid with both keeps the error for that pair.
- K+ and Ca2+ rest on few compositions. The KCl and CaCl2 values for methanol come mostly from pure methanol.
- **Do not use the values for methanol in the vapour.** For NaCl in water and methanol at 313–316 K the calculated total
  pressure goes from 2.5 % to 15.9 % below 15 measured points; without salt it is 10.4 % below.
- A melting-point equation for NaCl, MEG and water disagrees with the fitted value by about 1 K and was left out of the
  fit. Its stated accuracy is similar.

Freezing data are from [Semenov et al. (2024)](https://doi.org/10.1016/j.dib.2024.110138) and the Heriot-Watt thesis of
Haghighi (2009); solubility, activity and vapour pressure from the ThermoML archive (10.1021/acs.jced.6b00842,
je900630n, je900690d, je049922y, je0502086).

### Differences from the published e-CPA

Three choices matter when comparing to [Olsen et al. (2023)](https://doi.org/10.1016/j.fluid.2023.113804).

- The default uses the mean ion diameter. The individual-diameter option evaluates each ion separately.
- The permittivity is that of the solvent at the temperature. The publication's other parameter
  sets use a permittivity that falls with salt concentration, with a matching Born term.
- Ion pairing is not modelled.

### Individual ion screening

Call `fluid.setIonSpecificDebyeHuckel(true)` before initialization to evaluate the charging
function at each ion diameter. With $X=\sum_i n_i z_i^2$, $w_i=n_i z_i^2/X$ and
$\tau(x)=3[\ln(1+x)-x+x^2/2]/x^3$, the extensive reduced contribution is

$$
F_{DH}=-\frac{V\kappa^3}{12\pi N_A}\sum_i w_i\tau(\kappa\sigma_i).
$$

The default replaces the sum by $\tau(\kappa\sum_i w_i\sigma_i)$. Both use the same
dilute limit and the same negative sign as [Maribo-Mogensen (2014), Eqs. 4.16–4.17](https://orbit.dtu.dk/en/publications/development-of-an-electrolyte-cpa-equationof-state-for-applicatio/).
The sign printed in Olsen et al. (2023), Eq. 7 differs from the charging derivation. NeqSim uses
$F=A/(RT)$ with total volume in cubic metres inside the screening calculation. Pressure, amount
derivatives (including the derivatives of the weights) and reference phases use the same selection.
The diameter option adds no fitted parameter. Keep it separate from the joint fit below, which
uses the original screening. In 14 NaCl measurements at 298.15 K, individual screening reduced
osmotic coefficient AARD from 1.68% to 1.33%. The 13 tabulated mean activity coefficients worsened
from 1.93% to 3.64%.

The Born and Debye-Hückel terms share the solvent permittivity and its amount and temperature
derivatives for all five rules. For the binary Oster rule the signed permittivity contrast uses
water first and otherwise lexical component order. This preserves the water-first convention
when a feed is reordered. Other solvent counts use the existing volume-average fallback.

### Reactive qualification diagnostic

`chemicalReactionInit()` retains the existing experimental reaction path and emits a qualification
warning once for a fluid. It does not fit parameters or certify a converged reactive result.
Call `getReactiveEquilibriumQualification()` before or after initialization to obtain an immutable
snapshot with the selected ion-solvent form, reaction data and concentration convention, and
the present ions outside the checked chloride family:

```java
ElectrolyteCPAMMReactiveQualification qualification = fluid.getReactiveEquilibriumQualification();
boolean reactiveAccuracyQualified = qualification.isQualifiedForReactiveEquilibrium(); // false
List<String> uncheckedIons = qualification.getUnqualifiedIonSpecies();
```

An automatic NaCl fluid initially uses `HURON_VIDAL`. Carbonate or sulfide initialization adds
ions such as H3O+, OH-, HCO3-, CO3-- and HS-, which have no Huron-Vidal parameter set. The entire
fluid then uses `SHORT_RANGE`; those reactive-ion parameters remain unqualified. Pinning
`HURON_VIDAL` retains the existing unsupported-ion exception. A zero-amount ion still participates
in model selection, so the report inspects component identities rather than only ionic strength.

The default class uses the `CPA_MM` reaction table and `MOLE_FRACTION` concentration convention;
the diagnostic reports the actual selections of the inspected system, including subclass overrides.
The molality-based carbonate option of `SystemElectrolyteCPAstatoil` and the Pitzer reaction
standard state are separate model choices and are not substituted into CPA-MM.
`qualification.requireQualifiedForReactiveEquilibrium()` is an explicit publication gate and
currently rejects every reactive CPA-MM state. Numerical closure does not validate molecular
CO2/H2S solubility, total dissolved carbon/sulfur, or pH. No reactive temperature, pressure or
salinity accuracy envelope is established by this diagnostic.

### Carbonate constants and pH scale

`REACTIONDATACPAMM.csv` holds the active rows of the shared `STANDARD` table with two differences. The first and second
dissociation constants of carbonic acid are the mole-fraction constants of Edwards et al. (1978), because this model
evaluates reactions with mole fractions. The `STANDARD` rows for these two reactions are on other scales, see
[the reaction audit](reaction_model_audit.md). In the brine below
they gave about 50 times too much H3O+.

From 0 to 90 °C the constants agree with the independent PHREEQC molality constants of `SystemPitzer`, converted to mole
fraction, within 0.03 log10 units. The `STANDARD` rows are 1.75 too high for the first dissociation and 3.0 too low for the
second. For a synthetic gas, oil and bicarbonate brine at 65 °C and 40 bara:

| Quantity | `STANDARD` rows | `CPA_MM` rows | `SystemPitzer` |
|---|---|---|---|
| m(H3O+), mol/kg | 2.20e-4 | 4.12e-6 | 2.80e-6 |
| m(CO3--), mol/kg | 2.2e-11 | 1.16e-6 | 2.84e-6 |
| m(H3O+) m(HCO3-) / m(CO2) | 1.1e-4 | 2.1e-6 | 1.1e-6 |

`getpH()` and `getpH("activity")` are on the molality scale, like `getpH("molality")`. The remaining difference from
Pitzer comes from the unqualified ion parameters. The `MDEAprot` row keeps the offset of the shared table.

### Conservative acceptance of reactive flashes

An initialized reactive CPA-MM `TPflash()` now solves on an isolated clone. It commits the result
only after checking finite positive molecular fugacities, phase fractions and amounts, spectator
inventories, total mass, element and charge balances, aqueous reaction closure and interphase
molecular fugacity equality. An unacceptable endpoint throws `IllegalStateException` and leaves
the caller's phase objects, inventories and chemical solver unchanged. The same boundary applies
to an initialized CPA-MM `reactiveTPflash()` using the modified RAND solver.

The explicit `reactiveTPflash()` entry requires the complete reaction basis first:

```java
fluid.chemicalReactionInit();
fluid.createDatabase(true);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);
new ThermodynamicOperations(fluid).reactiveTPflash();
```

Passing an uninitialized CPA-MM fluid to the explicit reactive operation fails before changing the
fluid, including when `setUseChemicalReactionInit(true)` is requested. Initialize the reaction
basis with the sequence above before selecting that operation. Ordinary nonreactive `TPflash()`
keeps its existing numerical path.

The numerical gate is needed even when the reaction residual is small. For a synthetic feed of
5 mol methane, 0.5 mol CO2, 55.508 mol water and 1 mol each Na+ and Cl- at 298.15 K and 10 bara,
the previous reactive path returned about 5.16372 mol methane and 0.912780 mol Na+ across its
phases. Its maximum reaction log residual was about `8.7e-12`, while the CO2 interphase log-fugacity
residual was about `0.1279`. These are material and phase-equilibrium failures, independently of
the separate experimental parameter question. Matched nonreactive calculations conserved the
input inventories. The regressions cover CO2 and H2S, repeated attempts, low flows and clones.

Reaction initialization adds missing species with small positive numerical seeds. The CPA-MM
transaction records only the net charge introduced by those added species and scales that
allowance with total flow; it clears the allowance after accepting an electroneutral endpoint.
This permits removal of the artificial seed charge in salt-free and dilute fluids without
relaxing the charge check for a physically unbalanced electrolyte feed. The `1e-8` relative charge
criterion uses the larger of the input and equilibrium ionic inventories, accounting for
cancellation of newly formed positive and negative ions. The existing MEG transaction retains
its original charge tolerance and scaling.

The gate preserves the model's own reaction constants, concentration convention and fugacity
equations. A state that passes it still has no qualified reactive CO2/H2S solubility or pH accuracy
envelope. Rejected multiphase states need a conservative coupled solver and independent reactive
parameter validation before they can be published as predictions.

## Parameters

Parameters are in `IonParametersMM`; its class documentation gives the origin of each value.

**Huron-Vidal form.** NaCl: Olsen et al. (2023), Table 8, scenario 1 with the Zuo-Fürst
permittivity, not refitted. K+, Ca2+ and Mg2+: fitted on 2026-11-29 with Na+ and Cl- kept at the
published values, each against the single chloride and six mixtures with NaCl from the PHREEQC
pitzer.dat catalogue (`PitzerParameterDatasets`). $T_\alpha$ = 2668.7 K for all ions.

| Ion | $\sigma$ [Å] | Born radius [Å] | $U_{ref}/R$ [K] | $\alpha$ [K] | Origin |
|---|---|---|---|---|---|
| Na+ | 1.909 | 1.6655 | -1245.9 | 11523.2 | published |
| Cl- | 3.523 | 1.8285 | -1245.9 | 11523.2 | published |
| K+ | 2.237 | 2.04 | 176.5 | 7492.1 | fitted here |
| Ca2+ | 3.756 | 1.73 | -1478.0 | -8675.1 | fitted here |
| Mg2+ | 3.749 | 1.46 | -2154.9 | -14650.4 | fitted here |

A fit to single KCl alone reproduced KCl to 0.5 % but gave up to 16 % in the activity coefficients
of NaCl-KCl mixtures at 3 mol/kg, so mixtures are part of each fit.

### Joint divalent chloride fit, opt-in

For a homogeneous chloride brine when density is important, choose the fit explicitly.
Automatic selection remains unchanged. Both pinned Huron-Vidal settings reject unsupported ions.

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 1.01);
fluid.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL_DENSITY);
fluid.addComponent("water", 1.0 / 0.01801528);
fluid.addComponent("Na+", 1.2439);
fluid.addComponent("Mg++", 2.7076);
fluid.addComponent("Cl-", 1.2439 + 2 * 2.7076);
fluid.setMixingRule(10);
fluid.setForceSinglePhase(PhaseType.AQUEOUS);
fluid.init(3);
double rho = fluid.getPhase(0).getDensity(); // 1210.06 kg/m3
```

Following the density objective of [Olsen et al. (2021)](https://doi.org/10.1016/j.fluid.2021.113167),
the fit adjusts the same three existing Huron-Vidal parameters per divalent cation. It retains
the ion-specific structure of [Schlaikjer et al. (2018)](https://doi.org/10.1016/j.fluid.2017.12.008).
These are NeqSim fits. The diameter also sets $b_i=N_A\pi\sigma_i^3/6$. There is no volume shift.
The Born radii, $T_\alpha$, Na+, K+ and Cl- are unchanged.

| Ion | $\sigma$ [Å] | $U_{ref}/R$ [K] | $\alpha$ [K] |
|---|---:|---:|---:|
| Ca2+ | 2.6616 | -5480.8 | 1307.5 |
| Mg2+ | 2.4967 | -8240.8 | -7068.4 |

For each cation, minimize the sum of squared log ratios of calculated to target properties.
Multiply each log density residual by 8 before squaring. The density targets at 3 mol/kg
from [Al Ghafri et al.](https://trc.nist.gov/ThermoML/10.1021/je2013704.html) are 1225.07 and
1212.47 kg/m³ for CaCl2 at 10.5 bar and 1194.98 and 1185.53 kg/m³ for MgCl2 at 11 bar, at
298.12 K and 323.07 K respectively. The other targets are NeqSim PHREEQC Pitzer osmotic
coefficients and mean activities at 298.15 and 323.15 K and 1.01325 bar. Single chloride
molalities are 0.1, 0.25, 0.5, 1, 1.5, 2, 3 and 4. Mixed (NaCl, divalent chloride) molalities
are (0.5, 0.5), (1, 0.25), (1, 1) and (2, 0.5), with both mean activity coefficients included.
The Pitzer values are model targets. Experimental comparisons follow.

| Quantity and source | Rows | Default AARD | Joint fit AARD |
|---|---:|---:|---:|
| [Qiblawey and Abu-Jdayil](https://trc.nist.gov/ThermoML/10.1021/je100111w.html), NaCl + MgCl2 density | 250 | 2.11% | 0.32% |
| [Zezin et al.](https://trc.nist.gov/ThermoML/10.1021/je500371u.html), density minus pure-water density at the same T and P | 1339 | 28.26% | 5.14% |
| Al Ghafri et al., CaCl2 and MgCl2 excluding the four targets | 397 | 7.66% | 1.25% |
| [El Guendouzi et al.](https://doi.org/10.1006/jcht.2000.0815), single CaCl2 and MgCl2 osmotic coefficient at or below 2 mol/kg | 12 | 2.44% | 5.64% |
| Same source, above 2 mol/kg | 14 | 21.18% | 6.59% |
| [Robinson and Bower](https://doi.org/10.6028/jres.070A.026), mixed CaCl2 + MgCl2 osmotic coefficient | 9 | 3.57% | 5.47% |
| [Toner and Catling](https://trc.nist.gov/ThermoML/10.1021/acs.jced.6b00812.html), CaCl2 and MgCl2 heat capacity at 278–298 K | 60 | 15.57% | 18.57% |

AARD is the arithmetic mean of absolute relative errors times 100. The first two studies were
excluded from fit development. The other Al Ghafri rows are a within-study check. Keep the
original fit for dilute activity work. Neither fit establishes reactive, caloric, scaling or solid
equilibrium accuracy.

### Short-range parameters

**Short-range form.** The thesis ion-water energies do not reproduce activity data in this form.
Those of Na+, K+, Ca2+ and Mg2+ were refitted on 2026-11-29 with Cl- kept at its thesis value, and
those of Sr2+, Ba2+ and SO4 2- on 2026-12-29 with Na+ and Cl- unchanged. All other ions, bromide and
bicarbonate included, keep thesis or estimated values and have not been checked against data: treat
results for their salts as unqualified. The model writes a warning to stderr once per ion
combination, and `getUncheckedShortRangeIons()` lists them for a fluid:

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 1.01325);
fluid.addComponent("water", 55.508);
fluid.addComponent("Na+", 1.0);
fluid.addComponent("Br-", 1.0);
List<String> uncheckedIons = fluid.getUncheckedShortRangeIons();   // [Br-]
```

| Ion | $u^0$, before to refitted [K] | $u^T$ [K/K] |
|---|---|---|
| Na+ | 241.5 to -163.5 | -9.286 |
| K+ | 1247.0 to -62.1 | -8.514 |
| Ca2+ | 3768.0 to -2697.6 | -17.185 |
| Mg2+ | 2800.0 to -3289.7 | -14.378 |
| Sr2+ | 4200.0 to -2558.9 | -30.927 |
| Ba2+ | 4800.0 to -2170.0 | -25.0, not refitted |
| SO4 2- | -4500.0 to -1783.8 | 11.262 |

## Accuracy

### Pure water

Vapour pressure and liquid density against IAPWS-95. Before 2026-11-29 the model used the
Carnahan-Starling radial distribution function with CPA parameters fitted for the simplified one,
and the vapour pressure was 12 to 15 % low at every temperature.

| T [°C] | 5 | 25 | 40 | 80 | 100 | 150 | 200 |
|---|---|---|---|---|---|---|---|
| Vapour pressure | +2.3 % | +0.4 % | -0.4 % | -1.2 % | -1.2 % | -0.4 % | +0.5 % |
| Liquid density | +1.9 % | +0.8 % | +0.2 % | -0.7 % | -0.9 % | -1.2 % | -1.0 % |

### Liquid heat capacity with the caloric water alpha

For liquid chloride heat capacities near ambient temperature, select the existing
[CPA water calibration](cpa_water_caloric.md) before flashing the brine.

```java
SystemElectrolyteCPAMM brine = new SystemElectrolyteCPAMM(298.15, 1.0);
brine.setUseCaloricWaterAlpha(true);
brine.addComponent("water", 1.0 / 0.01801528);
brine.addComponent("K+", 0.53);
brine.addComponent("Cl-", 0.53);
brine.setMixingRule(10);
new ThermodynamicOperations(brine).TPflash();
brine.initProperties();
double cpMass = brine.getPhase("aqueous").getCp("J/kgK");
```

The switch changes the water attraction in the Helmholtz energy. This affects fugacity,
entropy, enthalpy and heat capacity. The SRK attraction for every other species and the
ion parameters are unchanged. The same water function enters pure-solvent and
infinite-dilution references. Check the selection with `isUsingCaloricWaterAlpha()`.
Use `setUseCaloricWaterAlpha(false)` to restore the default. Reflash after switching.

The five coefficients were fitted to **pure water** at 278.15–333.15 K near 1 bar.
At 298.15 K and 1 bar CPA-MM gives 3651.5 and 4181.6 J/(kg K) with the default and
caloric alpha, respectively. IAPWS-IF97 gives 4181.9 J/(kg K) at this calibration condition.

[Toner and Catling](https://trc.nist.gov/ThermoML/10.1021/acs.jced.6b00812.html)
measured chloride solutions at 1 bar. The table reports mean absolute relative
errors in solution heat capacity at 278.15, 288.15 and 298.15 K. Divide extensive
phase heat capacity by moles of water plus moles of neutral salt formula units to
compare with the experimental molar basis. The ion-count molar basis differs.

| Brine | mol/kg water | Rows | Default | Caloric | Joint fit | Joint fit with caloric |
|---|---:|---:|---:|---:|---:|---:|
| KCl | 0.53–4.62 | 30 | 15.44% | 1.03% | 15.44% | 1.03% |
| CaCl2 | 0.49–6.39 | 30 | 17.30% | 4.54% | 20.25% | 5.93% |
| MgCl2 | 0.58–5.63 | 30 | 13.83% | 2.75% | 16.90% | 2.62% |
| All three series | 0.49–6.39 | 90 | 15.52% | 2.77% | 17.53% | 3.19% |

All 90 absolute errors decreased for each ion parameter set. With the original ions,
52 of 90 predictions fall within the reported expanded uncertainties. The largest
remaining error is 14.57% at 6.39 mol/kg CaCl2 and 298.15 K. Subtracting the pure-water
contribution on each side gives an apparent molar salt heat capacity mean absolute error
of 44.47 versus 44.65 J/(mol K). The improvement comes mainly from the water contribution.

**Limits.** There is no temperature cutoff. Treat extrapolations with caution. On the
63 MgCl2 measurements below 273.15 K the error increases from 15.76% to 23.95% with
the original ions. These calculations use the liquid branch without testing ice or salt
stability. On the 18 four-salt CO2 solubilities in
[Mousavi et al., Table A24](https://doi.org/10.1002/ghg.2298) the corresponding errors
are 61.32% and 60.86%. Use separate evidence for gas solubility and phase equilibrium.

### NaCl

Average absolute deviation of the mean ionic activity coefficient, the osmotic coefficient and
the ratio of brine to water density. References: PHREEQC pitzer.dat parameters, which this
repository has qualified to 3 mol/kg, and Batzle and Wang (1992) in `WaterPropertyCorrelations`.

| T [K] | Range [mol/kg] | `SHORT_RANGE` $\gamma_\pm$ / $\phi$ / density | `HURON_VIDAL` $\gamma_\pm$ / $\phi$ / density |
|---|---|---|---|
| 273.15 | 0.1 to 3 | 2.5 % / 1.8 % / 1.7 % | 3.3 % / 2.4 % / 0.4 % |
| 298.15 | 0.1 to 3 | 1.9 % / 1.1 % / 1.7 % | 2.2 % / 1.4 % / 0.3 % |
| 323.15 | 0.1 to 3 | 2.2 % / 1.3 % / 1.6 % | 2.8 % / 1.4 % / 0.2 % |
| 373.15 | 0.1 to 3 | 3.3 % / 2.4 % / 1.7 % | 3.3 % / 2.0 % / 0.1 % |
| 423.15 | 0.1 to 3 | 5.4 % / 3.9 % / 1.8 % | 4.8 % / 3.0 % / 0.1 % |
| 298.15 | 0.1 to 6 | 2.2 % / 1.3 % / 3.2 % | 2.1 % / 1.4 % / 0.5 % |
| 373.15 | 0.1 to 6 | 6.9 % / 4.1 % / 3.0 % | 5.4 % / 3.8 % / 0.2 % |
| 423.15 | 0.1 to 6 | 13.0 % / 7.6 % / 3.1 % | 9.4 % / 6.6 % / 0.5 % |

Olsen et al. (2023) report 3.2 %, 1.9 % and 0.5 % for this parameter set over 273 to 473 K and
0 to 6 mol/kg against experimental data. The short-range form underestimates the effect of salt
on density by a factor of about four, because every ion has the same co-volume: 1029.8 against
1040.9 kg/m3 at 1 mol/kg and 298.15 K, and 1072.8 against 1107.7 kg/m3 at 3 mol/kg. Adding one
ion without Huron-Vidal parameters switches the whole fluid to the short-range form and changes
the density by this amount.

### KCl, CaCl2, MgCl2 and mixed brines

Deviations at 298.15 K against the PHREEQC pitzer.dat catalogue, to 3 mol/kg for KCl and 2 mol/kg
for CaCl2 and MgCl2.

| Salt | `HURON_VIDAL` single salt, $\gamma_\pm$ / $\phi$ | `HURON_VIDAL` mixtures with NaCl | `SHORT_RANGE` single salt | `SHORT_RANGE` mixtures with NaCl |
|---|---|---|---|---|
| KCl | 2.5 % / 0.6 % | 2.2 % / 1.9 % | 1.5 % / 0.8 % | 2.0 % / 1.8 % |
| CaCl2 | 3.1 % / 2.1 % | 1.6 % / 1.6 % | 8.7 % / 4.6 % | 6.1 % / 5.2 % |
| MgCl2 | 3.6 % / 2.3 % | 1.5 % / 1.8 % | 9.4 % / 5.1 % | 8.2 % / 6.4 % |

Brines that were not part of any fit (Na-K-Ca, Na-Ca-Mg, K-Ca and Ca-Mg chlorides at 298.15 and
348.15 K) deviate 1.4 to 6.3 % in the activity coefficients and at most 0.053 in the osmotic
coefficient with the Huron-Vidal form, against 2.7 to 10.7 % and 0.069 with the short-range form.
The catalogue has no K-Mg mixing parameter, so brines holding both are not checked. The joint density fit section gives separate experimental density checks for divalent salts.

### Strontium, barium and sulfate

These ions use the short-range form. Each energy was fitted to one salt, by least squares on the logarithm of
$\gamma_\pm$ and on $\phi$: $u^0$ at 298.15 K and $u^T$ at 323.15 K. The ion diameters are unchanged.

| Salt, range | Reference | $\gamma_\pm$ / $\phi$ before | $\gamma_\pm$ / $\phi$ refitted |
|---|---|---|---|
| SrCl2, 0.1 to 3 mol/kg | PHREEQC pitzer.dat | 69 % / 64 % | 7.1 % / 4.4 % |
| BaCl2, 0.1 to 1.5 mol/kg | Pitzer and Mayorga (1973) | 56 % / 48 % | 7.7 % / 4.6 % |
| Na2SO4, 0.1 to 3 mol/kg | PHREEQC pitzer.dat | 131 % / 51 % | 3.4 % / 3.6 % |

These are mean absolute deviations at 298.15 K. SrCl2 stays within 8.8 % / 4.4 % from 278 to 373 K, and Na2SO4 within
7.8 % / 6.9 %. The osmotic coefficient of 3 mol/kg SrCl2 was -0.23, which is not physical. It is now 1.68,
and the measured value is 1.62.

BaCl2 has its own reference because the osmotic coefficient of the pitzer.dat row falls from 1.02 to 1.00 between 1 and
1.5 mol/kg, where the other equation rises from 0.94 to 1.02. No traceable temperature function for BaCl2 was
found, so $u^T$ of Ba2+ is not checked.

Results that were not fitted:

| Quantity | Before | Refitted | Reference |
|---|---|---|---|
| Barite saturation index in 1 mol/kg NaCl, 25 °C, against Pitzer | -0.42 | +0.06 | 0 |
| Barite saturation index in 3 mol/kg NaCl, 25 °C, against Pitzer | -1.20 | +0.19 | 0 |
| Celestite saturation index in 3 mol/kg NaCl, 80 °C, against Pitzer | -0.77 | +0.31 | 0 |
| Osmotic coefficient of 1 mol/kg MgSO4, 25 °C | 0.79 | 0.60 | 0.53 (Pitzer) |
| [Calcium sulfate solubility](../pvtsimulation/scale_prediction_api.md#gypsum-and-anhydrite-in-chloridesulfate-brines), 12 points, mean error | 23.4 % | 10.3 % | measured |

Calcium sulfate solubility without NaCl stays 23 to 33 % too low. Ion pairing, which the model leaves out, is strongest
in such dilute divalent solutions.

### Gas, oil and brine

Feed: methane 40, ethane 4, propane 2, n-heptane 4 and nC10 4 mol per kg water, with 3.5 or
10 wt% NaCl, or MEG and NaCl. At 5 °C/100 bara, 40 °C/50 and 200 bara and 80 °C/20 bara CPA-MM
finds the gas, oil and aqueous phases of salt-free `SystemSrkCPAstatoil`, with the same gas and
oil densities and no ions outside the aqueous phase. At 100 °C/300 bara both find two phases.
Values are relative to the salt-free result.

| State | Salt | Water in gas, CPA-MM / e-CPA | Methane in brine, CPA-MM / e-CPA |
|---|---|---|---|
| 5 °C, 100 bara | 3.5 wt% NaCl | 0.979 / 0.980 | 0.82 / 0.94 |
| 5 °C, 100 bara | 10 wt% NaCl | 0.934 / 0.937 | 0.57 / 0.81 |
| 40 °C, 200 bara | 10 wt% NaCl | 0.932 / 0.933 | 0.53 / 0.82 |
| 80 °C, 20 bara | 10 wt% NaCl | 0.930 / 0.930 | 0.50 / 0.81 |
| 5 °C, 100 bara | 30 wt% MEG, 3 wt% NaCl | 0.966 / 0.972 | 0.93 / 1.01 |

The two models agree on the water content of the gas. They differ on salting-out of methane:
10 wt% NaCl (1.9 mol/kg) lowers the methane solubility by 43 to 52 % in CPA-MM and by 19 % in
e-CPA. A Setchenow constant of 0.12 to 0.13 kg/mol, the usual literature value near 25 °C (not
checked against a source here), corresponds to 41 to 43 %.

### Gas hydrate

For a water-rich, nonreactive feed containing CO2, water and dissolved ions, the hydrate
temperature calculation compares vapor-like and liquid-like CO2 roots. It accepts a split
only after checking component balances, ion confinement and molecular fugacity equality.
The independent hydrate verification repeats the same fluid calculation. This matters near
CO2 condensation, where switching between metastable roots can interrupt a temperature search.

Measured CO2 hydrate dissociation temperatures in brine: all 57 points of Burgass et al. (2023)
and Jibril et al. (2025), in `neqsim-process/src/test/resources/data/chemistry_benchmarks/pitzer_co2_hydrate_dissociation.csv`.
No parameter was fitted to these data. The five points at 25 wt% NaCl involve salt precipitation,
which no model here represents.

| Brine | Points | CPA-MM mean / largest deviation [K] | CPA-MM within 1 K | e-CPA mean / largest deviation [K] | e-CPA within 1 K |
|---|---|---|---|---|---|
| NaCl 5 wt% | 6 | -0.03 / 0.20 | 6 | 0.00 / 0.21 | 6 |
| NaCl 10 wt% | 4 | 0.00 / 0.16 | 4 | +0.17 / 0.39 | 4 |
| NaCl 15 wt% | 3 | -0.72 / 0.94 | 3 | -0.77 / 1.12 | 2 |
| NaCl 20 wt% | 7 | -0.83 / 1.19 | 6 | -1.69 / 2.26 | 0 |
| NaCl 23 wt% | 4 | -0.93 / 2.51 | 3 | -2.81 / 4.91 | 0 |
| NaCl 25 wt% | 5 | -1.11 / 1.41 | 3 | -4.48 / 4.95 | 0 |
| Na-K-Ca-Mg chloride, 11.8 wt% | 8 | -0.46 / 0.79 | 8 | -0.70 / 1.16 | 6 |
| Na-K-Ca-Mg chloride, 13.65 wt% | 6 | -1.02 / 1.15 | 4 | -1.45 / 1.66 | 0 |
| Na-K-Ca-Mg chloride, 21.4 wt% | 7 | -0.59 / 1.05 | 6 | -2.78 / 3.48 | 0 |
| Na-K-Ca-Mg chloride, 27.3 wt% | 7 | -2.72 / 2.82 | 0 | -8.33 / 8.59 | 0 |
| All | 57 | | 43 | | 18 |

CPA-MM is within 1 K up to about 20 wt% salt and 2 to 3 K low at 27 wt%.

Natural gas (methane 40, ethane 4, propane 2 mol per kg water) has no measured reference in the
repository. The table compares models; `SystemPitzer` is fitted to water-activity data for NaCl
and to melting points of water-MEG-NaCl.

| P [bara] | MEG [wt%] | NaCl [wt%] | CPA-MM [°C] | e-CPA [°C] | Pitzer [°C] | CPA, no salt [°C] |
|---|---|---|---|---|---|---|
| 100 | 0 | 0 | 21.26 | 21.26 | 20.99 | 21.26 |
| 100 | 0 | 3.5 | 19.82 | 19.84 | 19.67 | |
| 100 | 0 | 10 | 16.51 | 16.69 | 16.44 | |
| 100 | 0 | 15 | 13.23 | 13.33 | 13.24 | |
| 100 | 20 | 0 | 15.82 | 15.82 | 15.70 | 15.82 |
| 100 | 20 | 5 | 12.16 | 12.76 | 12.21 | |
| 200 | 20 | 5 | 15.10 | 15.75 | 15.32 | |
| 100 | 30 | 3 | 9.51 | 10.01 | 9.17 | |
| 200 | 30 | 3 | 12.35 | 12.89 | 12.20 | |
| 100 | 40 | 5 | 2.78 | 3.72 | below its Henry limit | |
| 200 | 40 | 5 | 5.29 | 6.33 | 3.45 | |
| 100, with oil | 30 | 3 | 7.56 | 8.05 | 7.21 | |

With MEG and salt together CPA-MM is within 0.4 K of Pitzer up to 30 wt% MEG and 0.5 to 1.0 K
below e-CPA. On a grid of 30 to 40 wt% MEG and 0 to 5 wt% NaCl at 100 bara the largest difference
from Pitzer is 1.3 K (40 wt% MEG, 3 wt% NaCl); at 40 wt% MEG, 5 wt% NaCl and 200 bara the three
models span 2.9 K. The short-range form is 1.2 to 2.3 K above the Huron-Vidal form in these MEG brines.
The CPA columns use the SRK-CPA water–MEG pair fitted to binary water + MEG data (December 2026), which
raised the MEG rows by 0.2 to 0.6 K; `SystemPitzer` does not use it. 

### Speed

Median time of repeated calculations after warm-up on one machine, for the feeds above with 10 wt% NaCl.

| Calculation | CPA-MM | e-CPA |
|---|---|---|
| Gas and brine, flash at 40 °C and 50 bara | 1.4 ms | 12.3 ms |
| Gas, oil and brine, flash at 40 °C and 50 bara | 5.2 ms | 15.9 ms |
| Gas and brine, hydrate temperature at 100 bara | 15 ms | 190 ms |

Salt-free `SystemSrkCPAstatoil` takes 2.8 ms for the gas, oil and water flash and 7.4 ms for the hydrate
temperature.

#### Brine with MEG or methanol, 29 December 2026

The hydrate search and the phase split of fluids with salt were changed. Mean time per calculation on one machine,
before and after, with the fluid creation left out:

| Set | Calculation | Before | After |
|---|---|---|---|
| 1600 random feeds | flash (1200) | 33 ms | 11 ms |
| | hydrate temperature (400) | 202 ms | 74 ms |
| Grid of 2856 feeds | flash (2268) | 19.9 ms | 8.7 ms |
| | hydrate temperature (588) | 316 ms | 111 ms |

The feeds are three gases or gas-oil mixtures with 0 to 18 wt% chlorides and up to 90 wt% MEG or methanol, 3 to 500
bara and 245 to 400 K. Difficult feeds dominate the mean; for an ordinary feed the flash is up to 1.3 times and the
hydrate temperature 1.2 to 2.6 times faster, fluid creation included. The gain comes from fewer flashes in the hydrate
search (about 6 instead of 16), full Newton steps in the ion-free pre-solve, one instead of two volume solves in each
phase-fraction iteration, and an early stop when the split no longer improves.

The same sets were used to compare results. Hydrate temperatures agree within 0.0001 K on the grid. Four errors
in the phase split are corrected:

- One gas or dense phase was reported as two equal phases (33 of 2268 grid flashes).
- A split that did not converge was returned although the phases did not add up to the feed (12 of 1200 random
  flashes, 11 of them without ion-inhibitor energies). The brine is now solved with one other phase.
- The gas phase beside oil and brine was missing at some temperatures.
- The hydrate search ended without a result for 6 feeds that have one. 1 grid feed with oil and 1 random feed still fail.

The gas can still be missed. For one random feed (gas with oil, 7.2 wt% MgCl2 and 17 wt% methanol at 49 bara) it is
absent from 271 to 274 K, and the hydrate temperature is then uncertain by about 3 K. If all water evaporates, the salt has no phase to dissolve in and is left out of the result.

Before 2026-11-29 the hydrate temperature from CPA-MM was 11 K low for every fluid, salt-free
included (10.0 °C instead of 21.3 °C at 100 bara for the gas above), because of the water
vapour pressure error.

## Salt solubility

`calcSaltSaturation("NaCl")` and `calcSaltSaturationWithDiagnostics("NaCl")` add salt until the ion activity
product equals the solubility product in `COMPSALT`. The solubility products are for molalities, while the model gives
ion coefficients for mole fractions, so each coefficient is multiplied by the mole fraction of water. Versions up to
4.0.0-alpha.2 left this out for CPA-MM. Values in mol/kg water at 1.01325 bara:

| Salt | Temperature [°C] | 4.0.0-alpha.2 | Now | Measured |
|------|------------------|---------------|-----|----------|
| NaCl | 25 | 5.60 | 6.31 | 6.15 |
| NaCl | 60 | 5.56 | 6.23 | 6.34 |
| KCl | 20 | 3.87 | 4.74 | 4.59 |
| KCl | 40 | 4.87 | 5.52 | 5.41 |

The measured values are from [a study of NaCl solubility](https://pmc.ncbi.nlm.nih.gov/articles/PMC11079913/) and the
[Sigma-Aldrich solubility table](https://www.sigmaaldrich.com/US/en/support/calculators-and-apps/solubility-table-compounds-water-temperature)
for KCl. No parameter was fitted to them.

**KCl and Na2SO4 have new solubility products** from PHREEQC's `pitzer.dat`, see
[the scale potential guide](../physical_properties/scale_potential.md#sylvite-thenardite-and-mirabilite-correlations).
`Na2SO4` is the anhydrous solid, thenardite. It is stable above 32.4 °C. Below that, use the decahydrate
`Na2SO4-10H2O`. Solubility in mol anhydrous salt per kg water at 10 bara, with the old and the new product and
the same activity models:

| Salt | Temperature [°C] | CPA-MM, old | CPA-MM, new | Pitzer, old | Pitzer, new | Measured |
|------|------------------|-------------|-------------|-------------|-------------|----------|
| KCl | 0 | 3.21 | 3.64 | 3.20 | 3.62 | 3.78 |
| KCl | 60 | 6.87 | 6.07 | 6.94 | 6.12 | 6.12 |
| KCl | 80 | 8.09 | 6.42 | 8.69 | 6.77 | 6.84 |
| KCl | 100 | 9.33 | 6.65 | 11.06 | 7.40 | 7.54 |
| Na2SO4 | 40 | 13.9 | 3.90 | 7.17 | 3.41 | 3.39 |
| Na2SO4 | 60 | 6.80 | 3.10 | not solved | 3.10 | 3.19 |
| Na2SO4 | 80 | 4.20 | 2.64 | not solved | 2.93 | 3.03 |
| Na2SO4 | 100 | 2.92 | 2.32 | 3.94 | 2.84 | 2.98 |
| Na2SO4-10H2O | 0 | - | 0.28 | - | 0.30 | 0.32 |
| Na2SO4-10H2O | 20 | - | 1.20 | - | 1.39 | 1.35 |

The measured values are from the same Sigma-Aldrich table. Use `SystemPitzer` for these salts when there is no gas or oil:
CPA-MM is 12 % low for KCl and 22 % low for Na2SO4 at 100 °C, because its activity coefficients there are too high.
At 100 °C the old Na2SO4 product agreed better with CPA-MM, because two errors cancelled.
`SystemElectrolyteCPAstatoil` still gives about 20 mol/kg for Na2SO4 and finds no KCl saturation at 60 °C and above: its
activity coefficients do not fit these concentrated brines.

The conversion matters in concentrated brines. In pure water the solubility of calcium,
strontium and barium sulfate changes by about 0.1 % or less, but in 1 mol/kg NaCl the barite saturation ratio is 7 % lower.

The calculation needs liquid water. It stops with an error if the flash gives only gas.

## Limits

- Huron-Vidal parameters exist for Na+, K+, Ca2+, Mg2+ and Cl- only. Any other ion switches an
  automatically configured fluid to the short-range form. Its parameters are checked for Sr2+, Ba2+ and
  SO4 2- only, see [short-range parameters](#short-range-parameters).
- The original activity comparison covered 3 mol/kg (2 mol/kg for CaCl2 and MgCl2). Above 348 K only NaCl
  was compared; its deviation grows to 9.4 % at 423 K and 6 mol/kg.
- **Salt together with MEG or methanol: the default hydrate temperature is too low**, so it overstates the
  hydrate protection. On 108 measured points the mean deviation is -5.0 K and the largest 13.4 K
  (master 3eb7bc7, December 2026). The short-range form gives +0.6 K on average and 3.7 K at most. Adding the
  separate depressions of the salt and of the inhibitor, both relative to the water alone, gives -0.1 K
  and 1.7 K. Salt alone, and MEG or methanol alone up to 50 wt%, do not have this error.
  `useFittedIonCosolventEnergies()` reduces it to -0.15 K on average and 1.8 K at most up to 15 wt% salt and 40 wt%
  inhibitor.
- By default MEG, methanol and dissolved gases have no interaction energy with the ions. The MEG results
  above are predictions, checked against other models only. With 40 wt% MEG and 5 wt% NaCl the
  three models span 2 K. Salt solubility in MEG-water is not modelled.
- The flash does not form solid salt, and ion pairing is not modelled. See [salt solubility](#salt-solubility)
  for the separate saturation calculation. When dry gas evaporates all the water, the result has no aqueous phase
  and the ions are in no phase. `SaltBalanceCheck.find(fluid)` in `neqsim.thermo.util` tells this, with the mass of
  salt that is left out. `ProcessValidator` gives the warning `SALT_NOT_IN_PHASES` for the streams of a process.
- Reactive CO2 and H2S speciation remains experimentally unqualified. Use
  `getReactiveEquilibriumQualification()` to retain the model-selection and species diagnostic.
  Solid and scale equilibria and brine transport properties are unqualified. The caloric
  checks above cover liquid water and selected chlorides.
- The density comparison above covers aqueous chlorides. Extrapolation to other salts or solvents is unqualified.

## Numerical behaviour

During a coupled CPA-MM gas and water flash, each aqueous reaction solve conserves the inventory
present after the phase split. The Newton system includes $b-A n$, and a relative least-squares
correction removes residual imbalance in the proposed step before damping. This handles dependent
element and charge rows. The final phase, mass, charge and reaction acceptance criteria are unchanged.

- The five checks of `ThermodynamicModelTest` (Euler relation, composition, pressure and
  temperature derivatives of the fugacity coefficients) pass for both forms;
  `SystemElectrolyteCPAMMConsistencyTest` runs them.
- The molar-volume iteration refreshes the Debye-Hückel screening and the packing fraction at
  every trial volume. A build before 2026-11-29 refreshed them after the iteration and returned a
  liquid volume whose pressure was 0.53 instead of 1.00 bara for 3 mol/kg NaCl.
- The multiphase flash confines ions to the aqueous phase. The fugacity coefficient of a divalent
  ion there is 1e-200 to 1e-305, so the solver scales it before forming the phase-fraction
  equations. See [Flash calculations](flash_calculations_guide.md).
- `getFugacityCoefficient()` returns exactly 0 for an ion with a logarithm below about -745, for
  example Mg++ below about 305 K at 1 mol/kg. Use `getLogFugacityCoefficient()`, which keeps the value (-765 for
  1 mol/kg MgCl2 at 298.15 K and 10 bara). The consistency checks, `initNumeric` and the residual Gibbs energy
  of a component use the logarithm. `DivalentIonFugacityUnderflowTest` covers this.
- NeqSim 3.32.0 can lose the aqueous phase and all ions of gas, oil and brine, mostly near 1 to 4 bara, without
  an error. In these versions, compare the ion amounts before and after the flash.
- Master before the end of December 2026 could still return gas and two oils for a live oil with CaCl2 or MgCl2 brine
  over the whole pressure range. The second oil had not converged, and the brine was missing. In 4000 random states at
  270 to 360 K and 1.5 to 122 bara this happened in 343, and in none after the correction.
- The same versions could return oil and brine without the gas, with an oil supersaturated with methane. In random states
  of live oil and brine at 235 to 350 K and 2 to 300 bara this happened in 38 of 3000 without inhibitor, 51 of 3000 with
  methanol and 327 of 3000 with MEG. The converged oil is now tested for a gas phase, and 3 of the 9000 states are
  left. Six more states, before and after, give brine only although a gas should form. Most of these nine have two
  aqueous phases or more than 200 bara. The hydrate temperature follows the gas, so it could be some kelvin too high,
  or missing. For 7.22 wt% MgCl2 and 17.05 wt% methanol with live oil at 48.94 bara it
  goes from 274.2 to 271.1 K.

## References

- Edwards, T.J., Maurer, G., Newman, J. and Prausnitz, J.M. (1978). Vapor-liquid equilibria in multicomponent aqueous
  solutions of volatile weak electrolytes. AIChE J. 24, 966-976.
- Maribo-Mogensen, B. (2014). Development of an Electrolyte CPA Equation of State for Mixed
  Solvent Electrolytes. PhD thesis, Technical University of Denmark.
- Maribo-Mogensen, B., Kontogeorgis, G.M. and Thomsen, K. (2012). Comparison of the Debye-Hückel
  and the Mean Spherical Approximation Theories for Electrolyte Solutions. Ind. Eng. Chem. Res.
  51, 5353-5363.
- Olsen, M.D., Kontogeorgis, G.M., Liang, X. and von Solms, N. (2021). Investigation of the
  performance of e-CPA for a wide range of properties for aqueous NaCl solutions. Fluid Phase
  Equilib. 548, 113167.
- Olsen, M.D., Kontogeorgis, G.M., Liang, X. and von Solms, N. (2023). Comparison of models for
  the relative static permittivity with the e-CPA equation of state. Fluid Phase Equilib. 565,
  113632.
- Olsen, M.D., Kontogeorgis, G.M., de Hemptinne, J.-C., Liang, X. and von Solms, N. (2023).
  Comparisons of equation of state models for electrolytes: e-CPA and e-PPC-SAFT. Fluid Phase
  Equilib. 571, 113804.
- Schlaikjer, A., Thomsen, K. and Kontogeorgis, G.M. (2018). eCPA: An ion-specific approach to
  parametrization. Fluid Phase Equilib. 470, 176-187.
- Burgass, R., Chapoy, A., Askvik, K.M., Neeraas, B.O. and Li, X. (2023). CO2 hydrate formation in
  NaCl systems and undersaturated aqueous solutions. Sci. Technol. Energy Transit. 78, 8.
- Jibril, Burgass, Chapoy and Ahmadi (2025). CO2 and CO2-Rich Stream Hydrate Formation in
  Equilibrium with Brines in the Context of CO2 Injection. J. Chem. Eng. Data 70, 2869-2878.
- Batzle, M. and Wang, Z. (1992). Seismic properties of pore fluids. Geophysics 57, 1396-1408.

## Opt-in coupled acid-gas calculation

The experimental solver alternates a fixed-species gas/aqueous TP split and an
aqueous reaction solve. After each reaction step it recomputes the total moles
of each species from both phases, updates the overall fractions and preserves
the phase inventories. A clone isolates all trial steps. The final state must
pass the existing mass, element, spectator, ion and chemistry checks before
commit. The iteration also requires neutral log-fugacity residuals at most
1e-8 within 20 passes. Ordinary TPflash retains its existing behavior.

```java
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 10.0);
fluid.addComponent("methane", 5.0);
fluid.addComponent("CO2", 0.05);
fluid.addComponent("water", 55.508);
fluid.addComponent("Na+", 1.0);
fluid.addComponent("Cl-", 1.0);
fluid.chemicalReactionInit();
fluid.createDatabase(true);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);
ReactiveElectrolyteCPAMMFlash.solveCoupled(fluid);
```

For the same initialized Java fluid accessed via JPype use
`JClass("neqsim.thermo.system.ReactiveElectrolyteCPAMMFlash").solveCoupled(fluid)`.
Separate runs with 0.05 mol CO2 or H2S passed the numerical checks including
a repeated solve and a change to 318.15 K and 50 bara. The 0.5 mol CO2 case also
passes, and agrees with `reactiveTPflash()`. A feed with 5 mol CO2 at 50 bara
still fails mass closure by approximately 1.6e-8 kg and rolls back. Treat a
failure as an unresolved state. No pH or speciation accuracy is established.

### Explicit stoichiometric mass basis

For a new feed with a large reaction extent, replace the call to
`fluid.chemicalReactionInit()` in the preceding example with

```java
fluid = ReactiveElectrolyteCPAMMFlash.prepareStoichiometricFeed(fluid);
```

This initializes chemistry on a copy before database and mixing-rule setup.
Do not initialize reactions twice. The global database and supplied feed
remain unchanged. The default reaction CO2 + 2 H2O ⇌ H3O+ + HCO3− has
80.040 g/mol on the left and 80.020 g/mol on the right using the tabulated
component masses. A converged reaction can therefore violate mass closure
while preserving elemental inventories.

The explicit basis assigns 1.008 g/mol to the transferred hydrogen from
half the database H2 molar mass. It derives H3O+ and OH− from water by
adding and subtracting that mass. It derives HCO3− and CO3²− from CO2
plus water by subtracting one and two hydrogen masses. For the separate
H2S case it derives HS− and S²− from H2S the same way. The electron mass
cancels for charge-balanced reactions. This choice affects derived mass
properties of the newly generated species and is confined to the copy.

At 298.15 K and 10 bara, the prepared 0.5 mol CO2 control closed within
3 × 10⁻¹² kg in both component orders. The prepared 0.05 mol H2S control
closed within 2 × 10⁻¹¹ kg. These are inventory tests. Use the default
basis when comparing to historical model results.
