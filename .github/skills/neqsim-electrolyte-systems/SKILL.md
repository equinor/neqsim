---
name: neqsim-electrolyte-systems
description: "Electrolyte and brine chemistry guidance for NeqSim. USE WHEN: modeling produced water, scale prediction, CO2/H2S in aqueous systems, MEG/DEG injection, hydrate inhibitor dosing, or any system with ions, salts, or electrolytes. Covers SystemElectrolyteCPAstatoil setup, ion components, scale risk assessment, and brine handling patterns."
last_verified: "2026-12-31"
---

# Electrolyte Systems Guide

Guide for modeling electrolyte/brine systems in NeqSim.

For a nonreactive MCP `runFlash` use `eos="ECPA"` with `TP` or `hydrateTP`,
positive water and explicit charge-balanced ions. The tool selects rule 10 and
multiphase checking. Read `data.fluid.properties.aqueous` with literal keys
such as `molality.Na+` (mol/kg water), `waterActivity` and
`meanMolalActivityCoefficient.Na+.Cl-`. Single-ion coefficients depend on the
reference convention. Use the thermo-fluid agent and the MCP server guide for
the input example. Reactive speciation still needs a separate workflow.

For CO2 in aqueous MEA or MDEA use the [dedicated molal Pitzer reactions](../../../docs/thermo/amine_co2_solubility.md#pitzer-equilibrium-for-mea-and-mdea)
via `AmineSystem.getPitzerEquilibrium()`. Keep their H+ convention separate from the generic
brine catalog and CPA-MM mole-fraction reaction data. See `neqsim-acid-gas-treating` for gas contact.

## When to Use Electrolyte Models

- Produced water with dissolved salts (NaCl, CaCl2, BaCl4)
- Scale prediction (CaCO3, BaSO4, CaSO4)
- CO2/H2S solubility in brines
- MEG injection rate calculations
- Hydrate inhibitor dosing
- Seawater injection and mixing
- Desalination process modeling

## EOS Selection for Electrolyte Systems

| System | NeqSim Class | Mixing Rule |
|--------|-------------|-------------|
| Water + salt + HC gas | `SystemElectrolyteCPAstatoil` | `10` |
| MEG/DEG + water + gas | `SystemSrkCPAstatoil` | `10` |
| MEG + NaCl brine + gas (activity model) | `SystemPitzer` | `"classic"` |
| Pure water + gas | `SystemSrkCPAstatoil` | `10` |
| Brine + multiple salts | `SystemElectrolyteCPAstatoil` | `10` |
| Nonreactive chloride brine of Na+/K+/Ca++/Mg++ + gas, oil, MEG or hydrate, within the documented tests | `SystemElectrolyteCPAMM` | `10` |

For reactive CO₂, MEG and Na/Ca chloride brine, preserve the flash diagnostic.
The 100 bara, 35 °C gas/oil/brine regression rejects the e-CPA phase split on
both NaOH and bicarbonate input bases. Pitzer reports missing MEG interaction
rows on both bases. After a rejected flash, `requirePitzerDatasetValidationFor(REACTIVE_SPECIATION)`
retains the list of missing interactions. Withhold pH and scale results downstream of that stage.
See [electrolyte CPA](../../../docs/thermo/ElectrolyteCPAModel.md) and
[Pitzer parameter evidence](../../../docs/thermo/pitzer_parameter_provenance.md).

## Basic Electrolyte Setup

### CPA-MM (`SystemElectrolyteCPAMM`)

Use for chloride brines of Na+, K+, Ca++ and Mg++ with gas, oil, MEG or gas hydrate. Set up like e-CPA: ions as
components, `setMixingRule(10)`, `setMultiPhaseCheck(true)`; `setHydrateCheck(true)` and
`hydrateFormationTemperature()` work. Measured 29 Nov 2026 (`docs/thermo/electrolyte_cpa_mm.md`):

- Warm median times: gas/brine flash 1.4 ms (e-CPA 12 ms), gas/oil/brine flash 5 ms (e-CPA 16 ms), gas/brine hydrate
  temperature 15 ms (e-CPA 190 ms).
- 43 of 57 measured CO2 hydrate temperatures in NaCl and mixed chloride brines are within 1 K (e-CPA: 18). It is
  within 1 K to about 20 wt% salt and 2-3 K low at 27 wt%.
- NaCl activity and osmotic coefficients to 3 mol/kg: 2-5 % and 1-3 % at 273-423 K. Brine density: 0.1-0.4 %.
- 10 wt% NaCl lowers methane solubility by 43-52 % (e-CPA: 19 %).
- `calcSaltSaturation` gives NaCl solubility within 3 % at 25-60 °C and KCl within 5 % at 0-60 °C (12 % low
  at 100 °C; `SystemPitzer` is within 5 % to 100 °C). Up to builds of 29 Dec 2026 KCl was 12 % too high at 60 °C. Up to 4.0.0-alpha.2 NaCl was 9-12 % too low.

Choose CPA-MM options by property before the flash. The 26 Dec 2026 comparison in
`docs/thermo/electrolyte_cpa_mm.md` used the original screening unless stated otherwise.

- For liquid heat capacity, `setUseCaloricWaterAlpha(true)` reduced mean absolute relative error from 15.52% to
  2.77% on 90 KCl, CaCl2 and MgCl2 points at 5–25 °C. It changes phase equilibrium too. Avoid extrapolating
  this result to cold brines or using it to qualify dissolved CO2.
- **Salt together with MEG or methanol:** the default form gives hydrate temperatures that are too low (mean -5.0 K,
  worst -13.4 K on 108 measured points, 28 Dec 2026), so it overstates the protection. Do not use it for inhibitor
  dosing in brine. Call `useFittedIonCosolventEnergies()` after all components are added: mean -0.15 K, mean absolute
  0.47 K, worst 1.8 K up to 15 wt% salt and 40 wt% inhibitor. It is off by default. Check that the returned list of
  pairs without a value is empty (Mg2+ with MEG has none). Above 15 wt% MgCl2 it is 2.3 K too warm on average. Do not use
  it for methanol lost to the vapour. Otherwise add the separate depressions of salt and inhibitor, both relative to the water alone (mean -0.1 K,
  worst 1.7 K), or select `SHORT_RANGE` explicitly (mean +0.6 K, worst 3.7 K). `setIonCosolventEnergy(ion, solvent,
  uRef, tAlpha, alpha)` sets your own ion-MEG or ion-methanol energy for one fluid.
- For aqueous NaCl + MgCl2 density, `setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL_DENSITY)`
  reduced mean absolute relative error from 2.11% to 0.32% on 250 measurements. Keep the original parameters for
  dilute divalent chloride activities. The explicit Huron-Vidal modes reject unsupported ions.
- Keep mean-diameter screening by default. `setIonSpecificDebyeHuckel(true)` improved the osmotic coefficient
  but increased mean ionic activity coefficient error from 1.93% to 3.64% on 13 NaCl points at 298.15 K.

Phase-set fixes of 29 Nov 2026 that also affect e-CPA and Pitzer: e-CPA returned gas + aqueous instead of gas + oil +
aqueous for some gas/oil/brine feeds (3.5 wt% NaCl or MEG brine at 40 °C), and `SystemPitzer` threw
`Hybrid EOS-GE TPflash did not produce an acceptable state` for gas with ethane/propane and no oil. Both are fixed;
after any brine flash compare the phase count with salt-free `SystemSrkCPAstatoil` on the same feed.
Up to 4.0.0-alpha.2 a flash of live oil and brine could also return oil and brine without the gas (11 % of random states
with MEG, 1-2 % with methanol or salt alone), which gave a wrong or missing hydrate temperature. This is corrected.

Do not use it for bromide, bicarbonate or other ions: one such ion in automatic mode switches the whole fluid to the
short-range form (`getIonSolventModel()` returns `SHORT_RANGE`), its parameters are unchecked and the brine density
drops by 1-3 %. A warning is logged and `getUncheckedShortRangeIons()` names the ions. Sr++, Ba++ and SO4-- also use the
short-range form, but were refitted on 29 Dec 2026: SrCl2, BaCl2 and Na2SO4 are within 3-8 % in activity and 4-5 % in
osmotic coefficient at 25 °C, and the barite saturation index in 1 and 3 mol/kg NaCl is 0.06 and 0.19 above Pitzer. Prefer
`SystemPitzer` for a sulfate brine without gas or oil. `calcSaltSaturation("Na2SO4")` is the
anhydrous salt; use `"Na2SO4-10H2O"` below 32.4 °C. With `SystemPitzer` both are within 7 % at 0-100 °C. Older builds have
a wrong solubility product (6.8 against 3.2 mol/kg at 60 °C) and no decahydrate. For a reactive calculation, inspect `getReactiveEquilibriumQualification()` after
`chemicalReactionInit()`: reaction ions change automatic model selection and the result remains unqualified.
The reaction-initialization warning and `requireQualifiedForReactiveEquilibrium()` expose that limit;
numerical convergence does not establish reactive CO2/H2S solubility or pH accuracy. Retain the reaction data and
concentration convention in the report. Reactive CPA-MM TP flashes now validate an isolated candidate and leave
the caller unchanged when material, charge, reaction or molecular-fugacity checks fail. Do not catch this rejection
and report the original feed as an equilibrium result. Explicit `reactiveTPflash()` also requires reaction
initialization before execution; it rejects automatic discovery on an uninitialized CPA-MM fluid.
For e-CPA (Statoil), Furst and Pitzer, call `chemicalReactionInit()` before `reactiveTPflash()`: the declared constants
then define equilibrium and undeclared species are conserved. Without it, formation data apply (Furst and e-CPA only) and
every element-balanced reaction is allowed, including hydrocarbon reforming. Amine ions need declared reactions.
`reactivePHflash()` and `reactivePSflash()` support reacting ions with Furst and e-CPA, not Pitzer. These flashes do not
throw: read `isConverged()` and `getFailureReason()` from `ThermodynamicOperations.getOperation()`. For CPA feeds `reactiveTPflash()` is also much
faster than `TPflash()` (CO2 brine 37 ms against 161 ms, Dec 2026). Limits: "Ion reference states and supported
electrolyte models" in `docs/thermo/reactive_flash.md`.
Ordinary `TPflash()` on these fluids now checks fugacities and element balance, and falls back to the same coupled solver.
Treat a non-empty `getReactiveEndpointWarning()` of the `TPflash` operation as a failed flash.
For the pH of a reactive carbonate brine with e-CPA, select `setUseMolalCarbonateChemistry(true)`. Default data give
`getpH()` 4.84 instead of about 3.9 for CO2-saturated water at 25 C and 1 bara (measured 2026-12-24, see "Known
standard-state offsets" in `docs/thermo/reaction_model_audit.md`). Do not use the default data for MDEA loading.
CPA-MM has its own mole-fraction carbonate constants and a molal `getpH()`. For a CO2 and bicarbonate brine at 65 C it gives
m(H3O+) 4.1e-6 mol/kg against 2.8e-6 with Pitzer (measured 2026-12-28); releases up to 4.0.0-alpha.2 have wrong constants there.
`SystemPitzer.getpH()` is on the molal scale. In releases up to 3.32.0 it and `getpH("molality")` are about 1.74 too
high; there, use `PhasePitzer.getPitzerPH()` or compute `-log10(gamma_m * m)` yourself.
Choose e-CPA or Pitzer only with their own applicable observable-specific
validation; do not transfer interaction parameters or reaction constants between these formalisms.
MEG has no fitted interaction with the ions: MEG + NaCl hydrate temperatures agree with Pitzer within 0.4 K at
20 wt% MEG and 5 wt% NaCl and are unchecked beyond that. Read activity coefficients with
`getMolalMeanIonicActivity` (molality scale), not `getMeanIonicActivity`.

### Pitzer hydrate and mixed-chloride route

For dense supercritical CO2/brine, a Wilson K below one does not by itself rule out a separate
CO2-rich EOS phase. At 373.15 K and 259.31 bara the previous hybrid role filter admitted only
an aqueous phase even with excess CO2. The candidate-role repair retains the EOS gas role
above the CO2 critical temperature; confirm phase count, component balance and fugacity closure.
High-pressure solubility accuracy remains subject to the frozen holdout assessment (#5470).

For Pitzer water activities use `SystemPitzer` with `setMixingRule("classic")` and
`setMultiPhaseCheck(true)`. The hydrate onset temperature/pressure/curve operations use
`PitzerHydrateFlash` and a matched liquid-water reference. See
`docs/thermo/pitzer_hydrate_equilibrium.md` for the tested setup and limits.
`applyPhreeqcCo2ChlorideParameters(Map<String, Double>)` loads the pinned PHREEQC Na/K/Ca/Mg-Cl
and CO2 lambda rows, but requires an explicit CO2-cation-Cl zeta for every present cation.
Zero is an explicit screening assumption, not a fitted catalog coefficient. It remains unqualified.
When both K+ and Mg++ are present (including zero-amount components), the pinned catalog also lacks their theta row.
Use `applyPhreeqcCo2ChlorideParameters(zeta, potassiumMagnesiumTheta)` with an explicit finite value;
the one-argument overload rejects that topology. For concentration sweeps retain the same components and neutral
parameter dataset at zero salt. See the guide's 57-point reference assessment: numerical convergence and a
passing regression suite do not mean every experimental comparison passed the 1 K accuracy criterion.
Do not silently fill missing tuples or equate parameter coverage with scientific validation.

For gas-brine solubility, call `getGasSolubilityDiagnostic(gas)` on `SystemPitzer` after composition initialization.
Retain the selected Henry-reference family, missing neutral rows, numerical insolubility cap and absence of an
aqueous pressure correction. An IAPWS pure-water temperature fit does not qualify high-pressure brine VLE.
The current diagnostic does not certify a temperature-pressure-composition state; use its
`requireValidatedAtCurrentState()` gate before presenting a state as independently validated.

MEG in `SystemPitzer`: the `PitzerMegParameters` dataset (`neqsim-pitzer-meg-nacl-v1`) loads automatically.
It is fitted to MEG–water freezing points and 298 K water activities (Tsurko et al. 2026) and to a
water/NaCl/MEG melting-point equation (Benson et al. 2010). Valid to 17.6 mol/kg MEG, with Na+/Cl- as the only
ions. K+/Ca++/Mg++ with MEG, or MEG with methanol, fail closed. Zero rows assumed for dissolved gases are listed by
`PhasePitzer.getMegAssumedZeroRows()`. Before this dataset existed, Pitzer put MEG in the gas phase and ignored it
in the water activity. Methanol still enters the Pitzer brine ideally (no parameters): screening only.

e-CPA speed (measured 21 Nov 2026): one flash takes 87–172 ms, against 430–530 ms before the volume-solver fixes and
13–24 ms for SRK-CPA. With no ions, use `SystemSrkCPAstatoil`.

Hand off to `neqsim-flow-assurance` / `flow.assurance` with the configured fluid, salt mole basis,
dataset identity, supplied zeta/theta values, pressure grid and operating temperature. Carry forward
the Henry-domain lower limit (CO2 274.19 K; methane 275.46 K) and onset-only scope; subzero
hydrate predictions require a qualified low-temperature aqueous gas reference.

```java
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;

// Create electrolyte system
SystemInterface brine = new SystemElectrolyteCPAstatoil(273.15 + 80.0, 200.0);

// Add gas components
brine.addComponent("CO2", 0.05);
brine.addComponent("methane", 0.80);

// Add water
brine.addComponent("water", 0.10);

// Add salt components (as ions)
brine.addComponent("Na+", 0.02);
brine.addComponent("Cl-", 0.02);
brine.addComponent("Ca++", 0.005);
brine.addComponent("SO4--", 0.005);

// Set mixing rule (MUST be numeric for CPA)
brine.setMixingRule(10);
brine.setMultiPhaseCheck(true);
```

## Common Ion Components in NeqSim

| Ion | NeqSim Name | Common Source |
|-----|------------|---------------|
| Sodium | `"Na+"` | NaCl |
| Chloride | `"Cl-"` | NaCl, CaCl2 |
| Calcium | `"Ca++"` | CaCl2, CaCO3 |
| Barium | `"Ba++"` | BaSO4, BaCl2 |
| Strontium | `"Sr++"` | SrSO4 |
| Sulfate | `"SO4--"` | Na2SO4, BaSO4 |
| Bicarbonate | `"HCO3-"` | NaHCO3 |
| Carbonate | `"CO3--"` | CaCO3, Na2CO3 |
| Magnesium | `"Mg++"` | MgCl2 |
| Potassium | `"K+"` | KCl |
| Iron(II) | `"Fe++"` | FeCl2, FeS |

## Produced Water Modeling

```java
// Typical produced water composition
SystemInterface prodWater = new SystemElectrolyteCPAstatoil(273.15 + 80.0, 50.0);

// Dissolved gas
prodWater.addComponent("CO2", 0.01);
prodWater.addComponent("H2S", 0.001);
prodWater.addComponent("methane", 0.005);

// Water (dominant)
prodWater.addComponent("water", 0.90);

// Ions (typical North Sea produced water)
prodWater.addComponent("Na+", 0.03);
prodWater.addComponent("Cl-", 0.035);
prodWater.addComponent("Ca++", 0.003);
prodWater.addComponent("Ba++", 0.0001);
prodWater.addComponent("SO4--", 0.001);
prodWater.addComponent("HCO3-", 0.005);

prodWater.setMixingRule(10);
prodWater.setMultiPhaseCheck(true);

// Flash to get gas/liquid split
ThermodynamicOperations ops = new ThermodynamicOperations(prodWater);
ops.TPflash();
prodWater.initProperties();
```

## Scale Risk Assessment

### Higher-level scale helpers (prefer for screening)

Before hand-rolling the flash, note these ready-made helpers (see the
`neqsim-flow-assurance` skill for full patterns):

- `ElectrolyteScaleCalculator` — activity-corrected SI for CaCO3, BaSO4, CaSO4,
  SrSO4 from ion mg/L. Davies in fresh water, Pitzer from an ionic strength of 0.5 mol/L (within 0.2 of PHREEQC at
  150 g/L and 80 C).
- `ScaleKinetics` — induction time and reaction-vs-transport growth regime on top
  of an SI (SI says *if*, kinetics says *how fast*).
- `BrineMixingScaleEvaluator` — seawater/formation-water mixing sweep; finds the
  worst mixing fraction and mineral (sulphate scale often peaks mid-mix).
- `ScaleDepositionAccumulator` / `PipeSegmentIntegrity` — deposition and coupled
  corrosion+scale along a `PipeBeggsAndBrills` profile.
- Rigorous scale potential (saturation ratio SR = IAP/Ksp per salt):
  `ops.checkScalePotential(phaseNumber)` then `ops.getResultTable()`. This uses
  in-situ ion molalities, so it **needs chemical reactions + speciation** — call
  `system.chemicalReactionInit()` before `createDatabase(true)`/`setMixingRule(10)`
  and flash first (otherwise carbonate/bicarbonate/pH speciation is missing and
  the SR is wrong).

For electrolyte CPA carbonate brines containing a dissolved spectator ion
such as sodium or chloride, select
`setUseMolalCarbonateChemistry(true)` before chemistry initialization, then
rebuild the mixing rule. Check conservative-ion balance and read pH on the
selected basis before interpreting calcite SR. The
[carbonate brine benchmark](../../../docs/thermo/ElectrolyteCPAModel.md#molality-carbonate-chemistry-and-calcite-screening)
covers the 44 to 3 bara PH path, with PHREEQC comparisons at the flashed states.
Use the default reaction data for sulfide or amine speciation.

For [gas over produced NaCl water](../../../docs/thermo/ElectrolyteCPAModel.md#gas-over-produced-nacl-water-with-standard-reactions)
with methane, CO₂ and optional ethane or nitrogen, keep multiphase checking enabled.
The standard reaction data retain the mole-fraction pH convention. Compare
each aqueous salt ion to its pre-flash moles and check inorganic carbon
across both phases before using the result.

Once the SI/SR is known, the **inhibitor** side (minimum inhibitor concentration, residual SI
after treatment, chemical compatibility, and what a pH adjuster or H2S scavenger does to the
brine) lives in `neqsim-production-chemistry`
(`ScaleInhibitorPerformance`, `ScaleControlAssessor`, `ProductionChemicalScaleScenario`).
A `StreamChemistryAdapter` / `fromStream(...)` helper reads the ion table straight off the
electrolyte stream built here — do not retype it.

### Activity-consistent calcium-sulfate equilibrium

Use the pure-mineral operation when the engineering question is gypsum/anhydrite equilibrium rather than screening
SI:

```java
MultiSaltPrecipitationResult solids =
    new ThermodynamicOperations(brine).precipitateScales("CaSO4_A", "CaSO4_G");

CalciumSulfatePhaseBoundaryQualification evidence =
    new ThermodynamicOperations(brine).qualifyCalciumSulfatePhaseBoundary();
```

`CaSO4_G` is hydrated gypsum: the authoritative operation includes $a_{\mathrm{w}}^2$, removes or returns two water
moles per formula unit, and reports hydrated mass. `CaSO4_A` remains water-free anhydrite. The qualification object
separates this mineral-standard-state evidence from the Pitzer or electrolyte-CPA aqueous activity model. It is
currently fail-closed against the CC BY 4.0 Voigt–Freyer pure-water and NaCl crossing envelopes and does not qualify
high-pressure use; do not fit or reinterpret Pitzer interactions to hide a mineral-correlation mismatch. See
`docs/pvtsimulation/scale_prediction_api.md` for the source matrix, numerical residuals, and limits.
The object registers the NIST ThermoML CaCl2 pressure series as independent finite-concentration
evidence, but explicitly leaves the dilute limiting-volume term unresolved; do not treat the presence
of pressure evidence as high-pressure calcium-sulfate qualification.

### CaCO3 (Calcite) Scaling

Scale forms when the product of ion activities exceeds the solubility product:

$$
SI = \log_{10}\left(\frac{a_{Ca^{2+}} \cdot a_{CO_3^{2-}}}{K_{sp}}\right)
$$

Where $SI > 0$ indicates supersaturation (scaling risk).

```java
// Rigorous route: mix formation water + seawater, solve speciation, check scale
SystemInterface mixed = new SystemElectrolyteCPAstatoil(273.15 + 80.0, 50.0);
// Add components from both waters (water, Na+, Cl-, Ca++, Ba++, SO4--, HCO3-, CO2 ...)
mixed.chemicalReactionInit();   // MANDATORY for pH + carbonate speciation + SR
mixed.createDatabase(true);
mixed.setMixingRule(10);
mixed.setMultiPhaseCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(mixed);
ops.TPflash();                  // solves aqueous speciation
mixed.initProperties();

// (1) Scale potential per salt: saturation ratio SR = IAP/Ksp (>1 => scaling)
int aq = mixed.getPhaseNumberOfPhase("aqueous");
ops.checkScalePotential(aq);
String[][] sr = ops.getResultTable();     // rows: {saltName, SR, ""}
double pH = mixed.getpH();                // speciated in-situ pH from same flash

// (2) Precipitation amount: a supersaturated brine drops a solid phase
if (mixed.hasPhaseType("solid")) {
    double solidMoles = mixed.getPhase("solid").getNumberOfMolesInPhase();
    double solidMassKg = solidMoles * mixed.getPhase("solid").getMolarMass();
}
```

### BaSO4 (Barite) Scaling

Most problematic scale in oil production — forms when Ba++ meets SO4--.

```java
// Formation water (high Ba++)
SystemInterface formWater = new SystemElectrolyteCPAstatoil(273.15 + 90.0, 200.0);
formWater.addComponent("water", 0.95);
formWater.addComponent("Na+", 0.025);
formWater.addComponent("Cl-", 0.020);
formWater.addComponent("Ba++", 0.001);  // High barium
formWater.addComponent("Sr++", 0.0005);
formWater.setMixingRule(10);

// Injection water (high SO4--)
SystemInterface injWater = new SystemElectrolyteCPAstatoil(273.15 + 20.0, 200.0);
injWater.addComponent("water", 0.96);
injWater.addComponent("Na+", 0.015);
injWater.addComponent("Cl-", 0.015);
injWater.addComponent("SO4--", 0.01);   // High sulfate
injWater.setMixingRule(10);
```

## Cathodic (high-pH) scaling in seawater electrochemical devices

Electrochlorination cells, seawater electrolysers and impressed-current cathodic protection all
evolve hydrogen at the cathode, which lifts the boundary-layer pH far above the bulk seawater
value of ≈ 8.1. The deposit there is **brucite Mg(OH)₂ together with CaCO₃**, not the sulphate
minerals produced-water work usually screens for. Set the **boundary-layer** pH, not the bulk pH:

```java
ElectrolyteScaleCalculator calc = new ElectrolyteScaleCalculator()
    .setTemperatureCelsius(8.0).setPressureBara(1.013)
    .setPH(10.5)                       // cathode boundary layer, NOT the bulk 8.1
    .setCations(412.0, 0.02, 7.9, 1290.0, 10780.0, 399.0, 0.002)  // S = 35 seawater, mg/L
    .setAnions(19350.0, 2710.0, 142.0, 0.0);
calc.calculate();
double siBrucite = calc.getBruciteSaturationIndex();   // Mg(OH)2 - two decades per pH unit
double siCalcite = calc.getCaCO3SaturationIndex();
double aOH = calc.getHydroxideActivity();
```

Bulk S = 35 seawater at 8 °C is already supersaturated in calcite (SI ≈ +0.58, Ω ≈ 3.8) but
strongly undersaturated in brucite (SI ≈ −4.8); brucite crosses SI = 0 near pH 10.5 at 8 °C and
near pH 10.1 at 14 °C (retrograde solubility, so it is *worse* in warm water).

`getpH()` on a loaded `SystemElectrolyteCPAstatoil` can return a flat 7.0 without an explicit
reaction/ion setup — for boundary-layer work set the pH explicitly on the scale calculator instead
of reading it back from a flash.

**Cell voltage is an electrolyte-transport question.** For a current-controlled device the applied
voltage floats with seawater resistivity, so a fixed voltage limit (vendor maximum, Ex/ATEX
certification) has a *temperature-dependent* margin. Use
`neqsim.process.chemistry.electrochlorination.SeawaterElectrolyteConductivity`
(UNESCO/PSS-78) for conductivity, resistivity and the ohmic voltage:

```java
SeawaterElectrolyteConductivity sw = new SeawaterElectrolyteConductivity()
    .setSalinityPsu(35.0).setTemperatureCelsius(8.0);
sw.calculate();
double kappa = sw.getConductivitySPerM();                       // ≈ 3.62 S/m
double ratio = sw.ohmicVoltageRatioVersusTemperature(15.0);     // ≈ 1.19 vs a 15 °C design basis
```

Chain: this skill → `neqsim-flow-assurance` (scale kinetics, remediation) for deposition rate and
dissolver selection; → `neqsim-standards-lookup` for NORSOK S-001 / ISO 13702 when the consequence
is firewater or seawater-system availability.

## MEG Injection Calculations

```java
// Wet gas with MEG injection for hydrate prevention
SystemInterface wetGas = new SystemSrkCPAstatoil(273.15 + 5.0, 100.0);
wetGas.addComponent("methane", 0.85);
wetGas.addComponent("ethane", 0.08);
wetGas.addComponent("propane", 0.03);
wetGas.addComponent("water", 0.03);
wetGas.addComponent("MEG", 0.01);  // Monoethylene glycol
wetGas.setMixingRule(10);
wetGas.setMultiPhaseCheck(true);

// Check hydrate temperature with MEG
ThermodynamicOperations ops = new ThermodynamicOperations(wetGas);
ops.hydrateFormationTemperature();
double hydrateT = wetGas.getTemperature() - 273.15;  // °C

// Compare with and without MEG to get suppression
```

## CO2 Solubility in Brine

For produced water, check Na and Cl inventories and report the gas composition, salt basis and
reaction setting. Verify salting-out magnitudes against independent data before estimating
emissions. See the [mixed-gas NaCl example](../../../docs/thermo/ElectrolyteCPAModel.md#methane-and-co2-in-produced-water)
for the limits of the default electrolyte CPA parameters.

Important for CCS and EOR projects:

```java
// CO2 solubility decreases with salinity (salting-out effect)
SystemInterface co2Brine = new SystemElectrolyteCPAstatoil(273.15 + 50.0, 100.0);
co2Brine.addComponent("CO2", 0.10);
co2Brine.addComponent("water", 0.80);
co2Brine.addComponent("Na+", 0.05);
co2Brine.addComponent("Cl-", 0.05);
co2Brine.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(co2Brine);
ops.TPflash();
co2Brine.initProperties();

// CO2 in aqueous phase
double co2InWater = co2Brine.getPhase("aqueous").getComponent("CO2").getx();

// In-situ pH — getpH() has a built-in acid-gas fallback, so a CO2/H2S brine
// returns an acidic pH even WITHOUT chemicalReactionInit() (no more silent 7.0).
double pH = co2Brine.getpH();               // ~3.9 for CO2-saturated water
// double pH = co2Brine.getPhase("aqueous").getpH("acidgas"); // force the estimate
```

> For a rigorous speciated pH in a buffered brine (explicit `H3O+`/`HCO3-`/`OH-`),
> run `system.chemicalReactionInit()` before `createDatabase(true)` /
> `setMixingRule(10)`. The `getpH("acidgas")` fallback is a screening estimate that
> ignores bicarbonate buffering and salt-ion alkalinity — see the electrolyte-CPA
> model docs and the flow-assurance skill for corrosion use.


## Key Units and Conversions

| Quantity | Unit | Conversion |
|----------|------|------------|
| Species molality | mol/kg water | `component.getMolalityPerKgWater(aqueous)` |
| Species mass concentration | mg/kg solution (mass ppm) | `component.getMolesPerKgSolution(aqueous) * component.getMolarMass() * 1e6` |
| Species volume concentration | mg/L | `component.getMolarity(aqueous) * component.getMolarMass() * 1e6`; initialize the phase volume first |
| TDS | mg/L | Sum of all dissolved ion concentrations |
| Salinity | wt% NaCl equiv | Based on Na+/Cl- content |
| pH | dimensionless | From H+ activity |

Use the actual equilibrated phase inventory, including water transfer to gas, for mass-basis reporting.
MEG, other cosolvents and salts count toward solution mass but not water mass. Molecular `CO2` excludes
bicarbonate and carbonate. Preserve internal `getMolality()` calls: its legacy denominator is model-specific.
For the Sun–Nesic–Woollam FeCO3 correlation in `NorsokM506ElectrolyteBridge`, use mol/L for both the ion product
and ionic strength, as required by the original paper; neither mass-basis getter matches that correlation.
See [explicit concentration bases](../../../docs/thermo/ElectrolyteCPAModel.md#explicit-aqueous-concentration-bases).

## Gas-solubility reference assessments

Match reported gas partial pressure and **final aqueous** salt molality. Account
for solvent evaporation: 1 kg feed water need not leave 1 kg aqueous water.
Rebuild independent trial fluids, compensate feed water, and bracket from valid
liquid-bearing states. Verify component inventory, ion confinement and molecular
fugacity equality before using a trial in a pressure root. Check that changing
the finite gas-reservoir size leaves the matched result unchanged. Use `init(1)`
for fixed-T/P fugacities, retaining accuracy deviations as evidence.
See `KClCO2SolubilityReferenceAssessmentTest` and the
[benchmark notes](../../../neqsim-process/src/test/resources/data/chemistry_benchmarks/co2_kcl_hydrate_dholabhai1993.md).

For H2 and methane, run `NeutralGasBrineQualificationAssessmentTest` and retain its absolute-solubility,
pure-water-reference and salt-effect reports separately. The ELEGANCY, Morrison–Billett and Eucken–Hertzberg
fixtures are diagnostic/holdout evidence, not permission to fit all points. Read the
[H2/CH4 qualification guide](../../../docs/thermo/hydrogen_methane_brine_qualification.md) before extrapolating
to high pressure or multicomponent natural gas. Do not change default coefficients from a model-to-model ratio.

## Common Pitfalls

1. **Charge balance**: Total positive charges must equal total negative charges
2. **Mixing rule is model-specific**: CPA requires numeric `10`; `SystemPitzer` uses `"classic"`
3. **Ion names are case-sensitive**: `"Na+"` not `"na+"` or `"NA+"`
4. **Multi-phase check**: Always enable for electrolyte systems (`setMultiPhaseCheck(true)`). Releases up to 3.32.0 can
   lose all ions in the second flash of a gas-free brine; there, switch it off for such a brine and check the ion moles.
   Not for `SystemPitzer`: up to 4.0.0-alpha.2 it solves a gas-free brine without the check in the SRK gas model (ion
   activity coefficients near 1, KCl solubility 2.8 instead of 4.6 mol/kg). Check that the aqueous phase is a
   `PhasePitzer`
5. **Temperature limits**: Electrolyte models may have narrower valid T range than HC models
6. **Convergence**: Electrolyte flashes can be slow — be patient or reduce component count. A slowdown of 10x or more
   that appears for one gas mixture only is usually a data error, not the solver: bisect by component, then print
   `ln(phi)` of each component in the aqueous phase at two trace concentrations (for example 1e-8 and 1e-5). It must
   not depend on concentration. Until 2026-12 nitrogen, oxygen, n-butane, ammonia and the light olefins had dielectric
   constants of 1e5 to 1e7; a natural gas with 3.5 wt% NaCl took 30-45 s per hydrate temperature instead of about 1 s
   and returned an unrefined phase split. `NonPolarGasDielectricTest` now bounds every correlation to 1-1000 at
   298.15 K. Some database rows still carry water's polynomial (relative permittivity 78.33 at 298.15 K).
   TBP and plus fractions use an estimate from liquid density (about 2). Up to 3.32.0 they had zero permittivity, and
   oil with cuts and brine could stop with `requires a finite positive dielectric constant`. If nearly all water
   evaporates, confirm that an aqueous phase holds the ions before using the split: `SaltBalanceCheck.find(fluid)`
   (`neqsim.thermo.util`) names the salt that is in no phase, and any component with the wrong amount.
   Check the [gas–NaCl parameter reference](../../../docs/thermo/ElectrolyteCPAModel.md#light-gases-in-nacl-brine)
   for the fitted gases, experimental concentration basis and high-pressure hydrogen limitation.
7. **Missing counter-ions**: Always add both cation and anion (e.g., Na+ with Cl-)
