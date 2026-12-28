---
title: "Reactive Flash: Simultaneous Chemical and Phase Equilibrium"
description: "Guide to the Modified RAND method for simultaneous chemical and phase equilibrium in NeqSim. Covers single-phase chemical equilibrium, multiphase VLE+CE, ionic reactions in aqueous systems, auto-discovery of reaction products, and reactive PH/PS flash (isenthalpic/isentropic) for adiabatic reactor temperature calculation."
---

## Overview

The reactive flash solves **simultaneous chemical equilibrium (CE) and phase equilibrium (PE)** by minimizing the total Gibbs energy subject to element balance constraints. Unlike stoichiometric methods that require explicit reactions and equilibrium constants, this **non-stoichiometric approach** (Modified RAND method) only needs the elemental composition of each component — reactions are discovered automatically from the formula matrix.

For a converged neutral `reactiveTPflash`, read amounts from the updated system.
The modified RAND solver minimizes Gibbs energy subject to the feed element
inventory. The total can change when the stoichiometric mole change is nonzero.
Use the equilibrium total rather than multiplying final fractions by feed moles.
Check `isConverged()` and `getFinalElementResidual()` before accepting a result.

After acceptance, a small residual from the relaxed stopping criterion is
corrected on the original element balances. The correction minimizes the sum
of squared changes divided by each amount. It applies the same relative change
to a species across all phases. A nonpositive correction factor or a remaining
normalized element residual above 1e-8 rejects the update. The existing ionic
path retains its own charge and element checks.

For a neutral two-phase candidate, the final publication also checks the
existing phase-fraction cutoff of 1e-12. A vanishing trial phase can remain
when RAND accepts a small residual before the regular phase-removal step.
Its inventory is included in the retained phase. Two finite phases are only
coalesced when both compressibility and composition agree. Read the active
phases from the fluid after the flash. `getEquilibriumMoles()` exposes the
solver rows before coalescence.

For a deliberately homogeneous calculation, call `init(0)` before setting
both the maximum and active phase counts to one. Reversing that order can
restore a second phase slot and turn the calculation into a phase search.

**Key capabilities:**

- Single-phase chemical equilibrium (gas-phase reactions, aqueous chemistry)
- Multiphase reactive equilibrium (VLE + CE, VLLE + CE)
- Ionic / electrolyte reactions (CO2 hydration, water dissociation)
- Auto-discovery of reaction products via `chemicalReactionInit`
- Electroneutrality enforcement for charged species

## Algorithm

The algorithm follows the state-of-the-art approach from Tsanas, Stenby & Yan (2017) and Ascani, Sadowski & Held (2023):

1. **Build the formula matrix** $A$ from component elemental composition, where $A_{ki}$ is the number of atoms of element $k$ in component $i$
2. **Determine independent reactions**: $N_R = N_C - \text{rank}(A)$, where $N_C$ is the number of components
3. **Reactive stability analysis**: Check if the single-phase chemically equilibrated feed is stable with respect to phase splitting
4. **Modified RAND iteration**: Solve the Lagrangian system for moles in each phase plus element-balance multipliers
5. **Phase addition/removal**: Add or remove phases as needed
6. **Convergence check**: Verify all equilibrium conditions are satisfied

The optimality condition for each species $i$ in each phase $j$ is:

$$
g_i^0 + \ln x_{ji} + \ln \hat{\varphi}_{ji} = \sum_k \lambda_k A_{ki}
$$

where $g_i^0$ is the dimensionless standard Gibbs energy, $x_{ji}$ is the mole fraction, $\hat{\varphi}_{ji}$ is the fugacity coefficient, and $\lambda_k$ are the Lagrange multipliers for element balance constraints.

## Mixed-solvent electrolyte-CPA acceptance boundary

The ordinary reactive-flash workflow is not sufficient evidence for every mixed-solvent
electrolyte state. NeqSim applies an additional fail-closed gate when all of the following are
true:

- the fluid is a `SystemElectrolyteCPAstatoil`;
- chemical reactions and multiphase checking are enabled; and
- the feed contains positive hydrocarbon, CO₂, water, MEG, and chloride inventories.

Both `ThermodynamicOperations.TPflash()` and `reactiveTPflash()` route this bounded family
through the same acceptance boundary. The solver works on an isolated clone. It transfers the
candidate phases and reaction state back to the caller only after every check below passes.

| Acceptance evidence | Required boundary |
| --- | --- |
| Phase structure | An aqueous phase remains present and the species basis is unchanged. |
| Phase accounting | Phase amounts, phase fractions, compositions, and total moles close. |
| Conserved inventory | Total mass, elemental inventories, and non-reacting spectator species close against the feed. |
| Ionic ownership | Ions remain in the aqueous phase and total/reactive-phase charge closes. |
| Reaction equilibrium | The maximum absolute reaction log residual is at most `2.0e-6`. |
| Phase equilibrium | Every active neutral component has an interphase log-fugacity residual at most `1.0e-5`. |

A failed check raises `IllegalStateException` before the candidate is published. The caller's
original phase objects, chemical-reaction state, total moles, and component feed amounts remain
available for diagnosis or a corrected retry. Do not catch the exception and continue the
flowsheet with an apparent outlet. Record the station, model, component inventory, reaction-data
source, exception message, and operating condition, then withhold dependent outlet rates,
compositions, pH, and scale results. A rejected flash is not a dry-station result and is not
evidence of zero scale potential.

`SystemPitzer` has a separate boundary. Its automatic reactive-carbonate carrier-brine dataset
can be combined with the reviewed MEG overlay, but the complete neutral-solute interaction audit
must still pass. Missing MEG interactions with the active reaction basis raise an error; NeqSim
does not silently install fitted parameters or promote the state to a qualified result. See
[Electrolyte CPA Model](ElectrolyteCPAModel) for the electrolyte-CPA operating boundary and
[Pitzer Parameter Provenance](pitzer_parameter_provenance) for dataset identity, missing-row
diagnostics, held-out evidence, and remaining qualification work.

## Quick Start

### Java

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.reactiveflash.*;

// Water-gas shift reaction: CO + H2O = CO2 + H2
SystemInterface system = new SystemSrkEos(600.0, 1.0);  // 600 K, 1 bar
system.addComponent("CO", 0.25);
system.addComponent("water", 0.25);
system.addComponent("CO2", 0.25);
system.addComponent("hydrogen", 0.25);
system.setMixingRule("classic");
system.init(0);
system.setMaxNumberOfPhases(1);
system.setNumberOfPhases(1);
system.init(1);

// Option 1: Via ThermodynamicOperations (simplest)
ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.reactiveTPflash();

// Option 2: Direct use (more control)
ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
flash.run();

// Read equilibrium compositions
double xCO2 = system.getPhase(0).getComponent("CO2").getx();
double xH2 = system.getPhase(0).getComponent("hydrogen").getx();
```

### Python

```python
from neqsim import jneqsim

# Create fluid
SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
system = SystemSrkEos(600.0, 1.0)
system.addComponent("CO", 0.25)
system.addComponent("water", 0.25)
system.addComponent("CO2", 0.25)
system.addComponent("hydrogen", 0.25)
system.setMixingRule("classic")
system.init(0)
system.setMaxNumberOfPhases(1)
system.setNumberOfPhases(1)
system.init(1)

# Option 1: Via ThermodynamicOperations
ThermodynamicOperations = jneqsim.thermodynamicoperations.ThermodynamicOperations
ops = ThermodynamicOperations(system)
ops.reactiveTPflash()

# Option 2: Direct use
import jpype
ReactiveMultiphaseTPflash = jpype.JClass(
    "neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash")
flash = ReactiveMultiphaseTPflash(system)
flash.run()

xCO2 = system.getPhase(0).getComponent("CO2").getx()
```

## Examples

### 1. Single-Phase Gas-Phase Reaction

Reactions where all species are in one phase (e.g., combustion, reforming):

```java
// Steam methane reforming: CH4 + H2O = CO + 3H2  (and WGS)
// 5 components, 3 elements (C, H, O) => 2 independent reactions
SystemInterface system = new SystemSrkEos(1100.0, 1.0);
system.addComponent("methane", 0.20);
system.addComponent("water", 0.30);
system.addComponent("CO", 0.15);
system.addComponent("CO2", 0.10);
system.addComponent("hydrogen", 0.25);
system.setMixingRule("classic");
system.init(0);
system.setMaxNumberOfPhases(1);
system.setNumberOfPhases(1);
system.init(1);

ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
flash.run();
// At 1100 K, methane is significantly converted to syngas
```

### 2. Ammonia Synthesis at High Pressure

The classic Haber-Bosch reaction demonstrates pressure effects:

```java
// N2 + 3H2 = 2NH3 at 500 K, 300 bar
SystemInterface system = new SystemSrkEos(500.0, 300.0);
system.addComponent("nitrogen", 0.375);
system.addComponent("hydrogen", 0.375);
system.addComponent("ammonia", 0.25);
system.setMixingRule("classic");
system.init(0);
system.setMaxNumberOfPhases(1);
system.setNumberOfPhases(1);
system.init(1);

ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
flash.run();
// High pressure shifts equilibrium toward NH3 (fewer moles on product side)
```

### 3. Multiphase VLE + Chemical Equilibrium

For systems with both phase splitting and reactions (e.g., hydrocarbon/water with CO2 hydration), use a **two-step approach**: standard VLE flash first, then reactive flash:

```java
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 50.0);
system.addComponent("methane", 0.50);
system.addComponent("CO2", 0.05);
system.addComponent("n-heptane", 0.10);
system.addComponent("water", 0.35);
// Ionic products of CO2/water equilibrium (charge-balanced)
system.addComponent("HCO3-", 1.0e-10);
system.addComponent("H3O+", 4.0e-10);  // = HCO3- + OH- + 2*CO3--
system.addComponent("OH-", 1.0e-10);
system.addComponent("CO3--", 1.0e-10);
system.setMixingRule(10);  // electrolyte CPA
system.init(0);
system.init(1);

// Step 1: Standard VLE flash for phase splitting
ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();

// Step 2: Reactive flash for chemical equilibrium on top of VLE
ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
flash.run();
// Result: gas phase (methane, n-heptane) + aqueous phase (water, CO2, ions)
```

### 4. Auto-Discovery of Reactions (chemicalReactionInit)

When you provide only molecular species, the flash can automatically discover ionic products from the reaction database:

`chemicalReactionInit()` captures the component identities present at that call. If a component is
later added, removed, or renamed, NeqSim rejects access to the stale reaction state. Repeat
`chemicalReactionInit()`, `createDatabase(true)`, and `setMixingRule(...)` before the next reactive
calculation. Changing only the amount of an existing component does not invalidate the reaction
topology.

This lifecycle rule is shared by electrolyte EOS systems and electrolyte GE systems such as Pitzer.
Reinitialization reruns the existing reaction-database selection for that system; it does not make the
reaction tables or equilibrium-constant parameters interchangeable between thermodynamic models.

Reaction data selection is explicit and inspectable. `SystemKentEisenberg` selects the dedicated
`KENT_EISENBERG` source of apparent equilibrium constants, electrolyte EOS systems select the
`STANDARD` mole-fraction source, and `SystemPitzer` selects the dedicated `PITZER`
molality-standard-state source. This mapping records the implemented database choice—it is not
evidence that a parameter set has been independently validated for every model or salinity range.

For water with CO2 and/or H2S, Na/K/Ca cations, chloride and/or sulfate, ordinary
`SystemPitzer` reaction initialization enables the reviewed automatic acid-base definition set.
Sulfate also works without either acid gas; the initialization adds HSO4- automatically. Add every feed component first,
call `chemicalReactionInit()`, set the mixing rule and multiphase option, and run the flash.
Methane and hydrocarbon oil components retain their EOS roles. A Python parameter loader or an
explicit dataset call is unnecessary for this bounded family. The executable example is
`examples/neqsim/pitzer_reactive_carbonate.py`; its Java setup and pH calculation are covered by
`PitzerAutomaticCalciumSulfurTest.sourGasOilCalciumSulfateBrineClosesWithoutRedoxOrMinerals`.
Use the exact ion names `Ca++`, `SO4--`, `HSO4-`, and `HS-`. Charge-balance the feed: each calcium
ion contributes +2 equivalents and sulfate contributes -2. The example uses 0.05 mol Ca++,
0.01 mol SO4--, 0.5 mol each Na+/K+, and 1.08 mol Cl-. Sulfate/bisulfate and H2S/HS-
undergo acid-base reactions while their sulfur oxidation-state inventories remain separate;
elemental sulfur, redox conversion, S--, ion pairs and mineral precipitation are outside this setup.

For characterized oil, add TBP cuts with `addTBPfraction(...)` and the heavy end with
`addPlusFraction(...)`, then finish `getCharacterization().characterisePlusFraction()` before
calling `chemicalReactionInit()`. Molecular weights are kg/mol and fraction densities are g/cm3.
The pseudo components retain their EOS roles and require no extra Pitzer parameter setter.
The executable [characterized-oil example](../../examples/neqsim/pitzer_characterized_oil_brine.py)
is exercised by `PitzerCharacterizedOilBrineTest`, including default/PVT lumping, brine addition
on either side of characterization, repeated flashes and cloning. The existing insoluble-Henry
approximation for pseudo hydrocarbons remains in use; see the provenance guide for limits.

`PhasePitzer.getPitzerPH()` reports pH from native hydrogen-ion activity and
`getPitzerActivity(int)` reports native dimensionless activity for ions and neutral solutes.
Pitzer pH uses hydrogen-ion molality times its activity coefficient, divided by the 1 mol/kg
standard state; `getpH()` returns the same value when H3O+ is present. Water activity uses water mole fraction times its activity coefficient. Do not
apply a mole-fraction hydrogen-ion formula to these molality-scale Pitzer coefficients.

The automatic selector uses a finite audited list of source-defined zero interactions and exposes
that list through `PhasePitzer.getReactiveCarbonateSourceZeroDefinitions()`. It does not assume
that an arbitrary missing interaction is zero. Its independent aqueous-reference and experimental
comparison limits, including retained high-concentration failures, are documented in
[Pitzer parameter provenance](pitzer_parameter_provenance.md#automatic-carbonate-parameter-evidence-and-qualification-boundary).
Full reactive-speciation qualification remains closed; automatic loading alone does not qualify
an engineering operating range.

For reactive sodium-chloride/carbonate calculations, `SystemPitzer` also exposes the narrow,
opt-in `applyPhreeqcReactiveSodiumChlorideCarbonateParameters()` mode. Add water, CO2, Na+, and
Cl-, call `chemicalReactionInit()` so the carbonate species exist, set the mixing rule, then apply
the mode before the first flash. It accepts exactly water, CO2, Na+, Cl-, H3O+, OH-, HCO3-, and
CO3--; an extra or missing species is rejected. This explicit compatibility mode remains unchanged.

The mode uses the pinned public-domain PHREEQC source, maps NeqSim H3O+ to the source H+ identity,
and installs explicit six-term zeros only where PHREEQC executable source treats an omitted tuple as
zero. It does not fit a coefficient or apply a temperature offset. Ten frozen IPhreeqc states at
293.15 and 323.15 K bound the implementation regression to 0.001 pH unit and 0.00003 water-activity
unit. A coupled 293.15 K, 0.7 MPa gas-aqueous check gives pH 3.41090 versus 3.40870 and dissolved CO2
0.22016 versus 0.22198 mol/kg, with reaction-log residual below 0.000002. These are implementation
parity checks, not universal experimental, mixed-brine, hydrate, mineral, or extrapolation
qualification.

```java
SystemPitzer system = new SystemPitzer(293.15, 7.0);
system.addComponent("water", 55.5084350618);
system.addComponent("CO2", 1.0);
system.addComponent("Na+", 1.0);
system.addComponent("Cl-", 1.0);
system.chemicalReactionInit();
system.setMixingRule("classic");
system.setMultiPhaseCheck(true);
system.applyPhreeqcReactiveSodiumChlorideCarbonateParameters();
new ThermodynamicOperations(system).TPflash();
```
Use `system.getChemicalReactionDataSource()` before initialization and
`system.getChemicalReactionOperations().getReactionDataSource()` after initialization to record the
selection in calculation provenance. Use
`ChemicalReactionModelAudit.inspect(system).requireValidatedEvidenceForAllActiveReactions()` when a
published workflow must reject an active reaction row without declared model-specific validation
evidence.

```java
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.0);
system.addComponent("CO2", 0.01);
system.addComponent("water", 0.99);
system.setMixingRule(10);
system.init(0);
system.setMaxNumberOfPhases(1);
system.setNumberOfPhases(1);
system.init(1);

ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
flash.setUseChemicalReactionInit(true);  // auto-discover ionic species
flash.setMaxNumberOfPhases(1);           // single aqueous phase
flash.run();

// The flash automatically adds HCO3-, H3O+, OH-, CO3-- from database
// and solves the aqueous-phase chemical equilibrium
```

## Ion reference states and supported electrolyte models

The modified-RAND solver uses one datum for all species, $H - TS$ with formation enthalpies and absolute entropies at
298.15 K and 1 bar. For a neutral species the reference is the ideal gas. For an ion it is infinite dilution in water
at 1 mol/kg, converted to the mole-fraction scale of the equation of state:

$$
g^0_i = \frac{H_{f,i} - T S_i}{RT} - \ln \varphi_i^{\infty}(T, P) + \ln \frac{1}{M_w}
$$

$M_w$ is the molar mass of water in kg/mol. $\varphi_i^{\infty}$ comes from the liquid root of the aqueous phase, never
from a gas root. The standard heat capacity and volume of ions are taken as zero, so the temperature dependence is a
van 't Hoff extrapolation. Ions stay at the numerical floor in every phase except the aqueous one, which makes that
phase electrically neutral by itself.

Which data define equilibrium depends on the fluid:

- **With declared reactions** (`chemicalReactionInit()`), the equilibrium constants on the fluid define equilibrium. The
  ion potentials are shifted so that $\ln(Q_r/K_r) = 0$ for every reaction, on the selected data and concentration
  basis. `reactiveTPflash()` and `TPflash()` then use the same chemistry. Only species in the declared reactions can
  react; dissolved hydrocarbons and salt are conserved individually. Constants that contradict each other are refused.
- **Without declared reactions**, the formation data above define equilibrium, and every reaction that conserves elements
  and charge is allowed. This includes reforming of hydrocarbons by water, so declare the reactions of a fluid that
  contains hydrocarbons. Species that can react and have missing or inconsistent formation data are refused.

The formation-data check needs the standard entropies of the elements, which are included for H, C, O, N, S, Cl and F.
It accepts H3O+, OH-, HCO3-, CO3--, HS-, S--, HSO4-, SO4--, NO3-, Cl- and F-. A reactive ion with another element, for
example Na+ or Ca++, is refused; as a spectator, which is the normal case, it needs no data. Neutral species need an
entropy. Ethylene, propene, the butenes and NH2OH have an enthalpy but no entropy in the component database, and are
refused when they can react.

| Model | Declared reactions, TP | Formation data, TP | PH and PS |
|-------|------------------------|--------------------|-----------|
| `SystemFurstElectrolyteEos`, `SystemElectrolyteCPAstatoil` | Supported | Supported for water, CO2 and H2S ions | Supported |
| `SystemElectrolyteCPA`, `SystemElectrolyteCPAAdvanced` | Supported, less tested | Supported for water, CO2 and H2S ions | Supported, less tested |
| `SystemPitzer` | Supported | Refused | Refused with reacting ions |
| `SystemFurstElectrolyteEosMod2004` and equations of state without an ion model | Not tested | Refused | Refused with reacting ions |
| `SystemElectrolyteCPAMM` | Own acceptance rules, see [e-CPA-MM](electrolyte_cpa_mm.md) | - | - |

Amine, piperazine and acetate ions have only placeholder formation data and need declared reactions. "Refused" means that
`isConverged()` is false and the reason is logged.

The ions are placed in the phase, other than a gas, with the highest water fraction. All other phases hold them at a
numerical floor near $10^{-30}$. The floor is not a solubility. Neutral fugacities in the gas do not change for floors
from $10^{-40}$ to $10^{-16}$.

For PH and PS flashes the enthalpy and entropy follow from the same $g^0_i(T,P)$ as the equilibrium, by
$H = -RT^2\,\partial(g^0)/\partial T$ and the corresponding relation for the entropy. They include the temperature
derivative of the shift from declared constants, so the heat of reaction agrees with $d\ln K/dT$.

### Which reference was used

`getStandardState().getDescription()` lists what is needed to reproduce a result: the source of the constants, the
concentration basis, the reference solvent, the ionic phase, $\ln K$ of each declared reaction with its literature
source, and the standard potential of each reacting species.

### Where the model-specific parts are

The flash algorithm uses only fugacity coefficients and one object from the thermodynamic system,
`SystemInterface.createReactionStandardState(boolean[])`. `ReactionStandardState` supplies the standard potentials, the
phase that holds the ions, the declared constants and the caloric reference. A new model overrides
`hasAqueousIonReference()`, `getAqueousPhaseSlot()`, `needsCoupledReactionCheck()` or the standard state itself. The
flash classes need no change.

### Comparison with literature

The table below compares calculated equilibrium constants with literature values that the solver does not use
(December 2026).

| Quantity | Conditions | Fürst | CPA-Statoil | Literature |
|----------|------------|-------|-------------|------------|
| $\mathrm{p}K_w$, molality scale | 25 °C, 1 bara | 13.99 | 13.99 | 14.00 |
| $\mathrm{p}K_w$, molality scale | 80 °C, 50 bara | 12.54 | 12.57 | 12.60 |
| Heat of neutralization, kJ/mol | 25 °C | 58.5 | 55.3 | 55.8 |

`SystemElectrolyteCPA` gives $\mathrm{p}K_w = 14.13$ at 25 °C.

For CO2 in water with `SystemElectrolyteCPAstatoil` at 10 bara, the formation data give these mole-fraction constants.
The published values are from Edwards et al. (1978), *AIChE J.* 24, 966-976.

| Temperature (K) | $\ln K_w$ (published) | $\ln K_1$ (published) | $\ln K_2$ (published) |
|---|---|---|---|
| 278.15 | -41.86 (-41.95) | -18.62 (-19.02) | -28.24 (-28.34) |
| 298.15 | -40.24 (-40.27) | -18.45 (-18.66) | -27.81 (-27.81) |
| 323.15 | -38.58 (-38.59) | -18.44 (-18.48) | -27.39 (-27.44) |
| 348.15 | -37.26 (-37.27) | -18.62 (-18.54) | -27.07 (-27.32) |
| 373.15 | -36.19 (-36.25) | -18.93 (-18.76) | -26.84 (-27.39) |

The deviation grows away from 298.15 K because the ionic heat capacity is neglected.

### What convergence means

`isConverged()` is true when the returned phases satisfy the element, charge and chemical-potential equations to the
tolerance of the solver, and every declared reaction has $|\ln(Q/K)| \le 10^{-6}$. All species count, also trace ions and
dissolved hydrocarbons. Below the phase limit, a tangent-plane test from a set of trial phases must also find no
further phase. This is not a proof of the global Gibbs energy minimum, and it does not validate the model parameters.
A gas with traces of ions and only ionic reactions is accepted as it is, since no reaction can take place. Two
identical phases are merged. `getStabilityStatus()` tells how far the stability test went:

| Status | Meaning |
|---|---|
| `NO_INSTABILITY_FOUND` | None of the tested trial compositions gave a further phase |
| `UNSTABLE_AT_PHASE_LIMIT` | A further phase would lower the Gibbs energy, but the phase limit prevented it |
| `NOT_TESTED` | No test was made, for example at the phase limit |

`reactiveTPflash()` does not throw when the solver fails, so read the flag. A failed flash gives a reason in
`getFailureReason()`. When the coupled ionic solver exhausts its starting points, it restores the feed in one
active phase with unit phase fraction and evaluates its caloric properties. This is a starting state for a retry.
Only a converged flash supplies equilibrium properties. A failed ionic PH or PS search also restores the starting
temperature. Feeds with a net charge above 5 % of their ionic charge are refused:

```java
SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 1.0);
brine.addComponent("CO2", 0.028);
brine.addComponent("water", 55.5);
brine.addComponent("H3O+", 1.0e-7);
brine.addComponent("OH-", 1.0e-7);
brine.addComponent("HCO3-", 0.0);
brine.addComponent("CO3--", 0.0);
brine.setMixingRule(10);

ThermodynamicOperations operations = new ThermodynamicOperations(brine);
operations.reactiveTPflash();
ReactiveMultiphaseTPflash flash = (ReactiveMultiphaseTPflash) operations.getOperation();
if (!flash.isConverged()) {
  throw new IllegalStateException("Reactive flash failed: " + flash.getFailureReason());
}
```

## API Reference

### ReactiveMultiphaseTPflash

Main entry point for the reactive flash.

| Method | Description |
|--------|-------------|
| `ReactiveMultiphaseTPflash(system)` | Constructor |
| `run()` | Execute the reactive flash |
| `isConverged()` | Local convergence of the returned phases, see [What convergence means](#what-convergence-means) |
| `getFailureReason()` | Reason for a failed flash, otherwise an empty text |
| `getStabilityStatus()` | Extent of the stability test |
| `getStandardState()` | Standard state of the last flash, with `getDescription()` for its provenance |
| `getTotalIterations()` | Total RAND iterations used |
| `getNumberOfReactions()` | Number of independent reactions ($N_R = N_C - \text{rank}(A)$) |
| `getEquilibriumTotalMoles()` | Extensive total moles at equilibrium (may differ from the feed when reactions change total moles) |
| `getFinalResidual()` | Final normalized chemical-potential/element-balance residual |
| `getFinalElementResidual()` | Element-balance contribution to the final normalized residual |
| `getFinalGibbsEnergy()` | Final Gibbs energy of the equilibrium state |
| `setUseChemicalReactionInit(boolean)` | Enable auto-discovery of reaction products |
| `setMaxNumberOfPhases(int)` | Override the system's max phases (use when `init()` resets it) |
| `setUseDIIS(boolean)` | Enable/disable DIIS acceleration (default: true) |

### Reaction-equilibrium diagnostics

Use `ChemicalReactionOperations` after a chemical-equilibrium or reactive-flash calculation to
inspect the database-selected reaction set without multiplying trace activities in product space.

| Method | Description |
|--------|-------------|
| `getReactionLogResiduals()` | Immutable reaction-name map of signed `ln(Q/K)` residuals in reaction-list order |
| `getMaximumAbsoluteReactionLogResidual()` | Largest absolute `ln(Q/K)`, or `NaN` if no reactive liquid phase or reaction is available |
| `getElementBalanceResiduals()` | Immutable element-name map of signed `A n - b` residuals in moles |
| `getMaximumAbsoluteElementBalanceResidual()` | Largest absolute elemental-balance residual in moles |
| `getReactivePhaseChargeMoles()` | Signed aqueous/reactive-phase charge inventory in moles of elementary charge |
| `getNormalizedReactivePhaseChargeResidual()` | Absolute net charge divided by total absolute ionic charge inventory |
| `getReactionDataSource()` | Typed source selected for the loaded reaction set |

Individual `ChemicalReaction` objects also expose `calcLogReactionQuotient(system, phase)` and
`calcLogReactionResidual(system, phase)`. These methods use the system-selected concentration and
activity convention—solute molality for Pitzer and the established mole-fraction path for
Electrolyte-CPA and Kent-Eisenberg—and sum logarithms directly so trace ionic activities do not
underflow or overflow before the residual is evaluated.

Element residuals compare the current active-reaction inventory with the `b` vector captured during
reaction initialization or immediately before the most recent chemical-equilibrium solve. Only
components in the active reaction basis have columns in `A`; spectator species outside that basis do not
change `A n - b`. Charge diagnostics include all phase components, so spectator ions are included even
when they do not participate in an active reaction. The normalized charge residual is scale independent;
a value of zero denotes exact electroneutrality.

For parameter-level provenance, `getReference()`, `getEquilibriumConstantCoefficients()`, and
`getReferenceTemperature()` expose the reference identifier and a defensive copy of the stored
temperature-correlation data. The `CO2water` entry in `STANDARD`, for example, cites Plummer and
Busenberg (1982), DOI: [10.1016/0016-7037(82)90056-4](https://doi.org/10.1016/0016-7037(82)90056-4).
Kent-Eisenberg parameters are kept distinct because that screening model uses apparent constants;
see Kent and Eisenberg, *Hydrocarbon Processing* 55 (1976), 87–90. For rigorous MDEA modeling,
Huttenhuis et al. describe activity-based constants on a mole-fraction, infinite-dilution-in-water
reference state and report their temperature validity ranges, DOI:
[10.1016/j.fluid.2007.10.020](https://doi.org/10.1016/j.fluid.2007.10.020).

### FormulaMatrix

Builds the element-component mapping from the thermodynamic system.

| Method | Description |
|--------|-------------|
| `FormulaMatrix(system)` | Constructor; extracts elemental composition from database |
| `getNumberOfElements()` | Number of elements (rows of $A$) |
| `getRank()` | Rank of the formula matrix |
| `getNumberOfIndependentReactions()` | $N_R = N_C - \text{rank}(A)$ |
| `hasIonicSpecies()` | Whether the system has charged species |
| `getElementNames()` | Element names (includes "charge" if ions present) |

### ThermodynamicOperations Integration

```java
ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.reactiveTPflash();  // convenience method
```

## Important Notes

### Electrolyte Systems and `init()` Behavior

When using `SystemElectrolyteCPAstatoil` with `setMixingRule(10)`, calling `init(0)` or `init(1)` resets `maxNumberOfPhases` to 2 regardless of what you set. If you need single-phase chemical equilibrium for an electrolyte system, use:

```java
flash.setMaxNumberOfPhases(1);  // on the flash, not the system
```

### Charge Balance for Ionic Species

When manually adding ionic species, ensure the feed is charge-balanced:

$$
\sum_i z_i \cdot n_i = 0
$$

where $z_i$ is the ionic charge and $n_i$ is the moles of species $i$. For the CO2/water system:

```
HCO3- (z=-1):  1e-10
H3O+  (z=+1):  4e-10    = 1e-10 + 1e-10 + 2*1e-10
OH-   (z=-1):  1e-10
CO3-- (z=-2):  1e-10
```

The formula matrix automatically adds a charge balance row for systems with ionic species.

### Ordinary `TPflash` for Reactive Electrolyte Fluids

`TPflash` solves the phase split and the aqueous reactions in turn. For some feeds that sequence satisfied the reactions
but left CO2 out of gas and liquid equilibrium, or lost part of the salt from the phases. For electrolyte CPA, Furst and
Pitzer fluids with declared reactions, `TPflash` now checks a split with an aqueous phase before returning it:

- the fugacity of every neutral species present must agree between the phases within $10^{-4}$ in $\ln f$;
- the phases must hold the elements, undeclared species and charge of the feed within $10^{-6}$ of the total amount.

A split that passes is returned unchanged. Otherwise the original feed is solved with the modified RAND method on a copy.
The copy replaces the split only when elements, charge, reactions and fugacities all close. The same applies when the
ordinary solver throws an `IllegalStateException`. The material balance is also checked for a single aqueous phase. If the coupled solution
is rejected too, the ordinary result is kept, a warning is logged, and `getReactiveEndpointWarning()` of the `TPflash`
operation gives the reason. This also applies to feeds with a net charge above 5 % of their ionic charge, for example after
dosing one ion without its counter-ion. In the timed cases a corrected flash took up to four times as long as before.

The check does not apply to CPA-MM and MEG feeds, which have their own acceptance rules, or to hydrate, solid and wax
requests, fixed phase types and single-phase results. `ReactiveElectrolyteTPflashTest` covers CO2 brines, MDEA, H2S and
an oil phase, and compares the result with `reactiveTPflash`.

`TPflash` still throws for a MEG feed whose ordinary split fails its acceptance rules. `reactiveTPflash` can solve such a
feed; `ReactiveMegFlashTest` checks one.

### Solution Method and Robustness

Each iteration solves the full modified-RAND equations for the element potentials and the phase amounts together. For an
ideal mixture this is a Newton method. Fluids with ions also use these steps:

1. **Convex starting point.** At fixed fugacity coefficients the element potentials minimize a convex function. A Newton
   method with line search therefore always converges, without evaluating the equation of state. This handles
   neutralization, where trace amounts change by many orders of magnitude.
2. **Starting splits in order of cost.** The present split, an estimated aqueous phase with a second phase, one gas, one
   liquid, and last the split of an ordinary flash. The ordinary flash can be a thousand times slower.
3. **Changes of the phase set.** Vanishing phases are removed, identical phases are merged, and the stability test starts
   a missing phase from its converged trial composition. When no gas is present, one trial always starts on the gas root,
   since carbon dioxide just below its critical temperature otherwise starts as a liquid.
4. **No hidden acceptance.** A non-finite fugacity coefficient or an unconverged state gives `isConverged() == false`.

In December 2026, 1000 random feeds were solved for each of five model and data combinations (water, CO2, methane,
n-heptane, NaCl and NaOH at 278-393 K and 1-200 bara). Elements, neutral fugacities, declared constants and the volume
root of each equation-of-state phase were checked outside the solver.

| Model and data | Converged of 1000 | Verified of converged | Median time | 95 % of cases |
|---|---|---|---|---|
| Fürst, declared | 998 | 998 | 5 ms | 15 ms |
| Fürst, formation data | 975 | 975 | 4 ms | 11 ms |
| CPA-Statoil, declared | 1000 | 1000 | 17 ms | 49 ms |
| CPA-Statoil, formation data | 969 | 969 | 14 ms | 80 ms |
| Pitzer, declared | 994 | 994 | 5 ms | 13 ms |

Of the 64 unconverged feeds, 57 contain n-heptane. An unconverged feed can take up to half a minute, because the
ordinary flash is tried last. Each feed was also solved 15 K warmer and then at the original temperature. The 4931
restarts that converged gave the same phases and Gibbs energy as the cold start. This does not prove that no phase was
missed. `ReactiveFlashSweepTest` repeats a smaller set.

Smaller sweeps cover other feeds. For 1200 feeds of nearly pure water, 1195 converged and passed the same checks. For
1178 PH and PS flashes started 10-15 K away from a known state, 1174 converged, all at the right temperature. A feed
without ions and without reactions uses an older route, which can leave an empty second phase; use `TPflash` for it.

## Supported Systems

| System Type | EOS | Example |
|-------------|-----|---------|
| Ideal gas reactions | `SystemSrkEos` | WGS, SMR, ammonia synthesis |
| Non-ideal gas reactions | `SystemSrkEos`, `SystemPrEos` | High-pressure synthesis |
| Aqueous ionic equilibria | `SystemElectrolyteCPAstatoil` | CO2/water, acid-base |
| Multiphase VLE + CE | `SystemElectrolyteCPAstatoil` | Hydrocarbon/water/ions |

## Reactive PH Flash (Isenthalpic) and PS Flash (Isentropic)

The **reactive PH flash** finds the equilibrium temperature when pressure and total enthalpy are specified, while simultaneously satisfying chemical and phase equilibrium. Similarly, the **PS flash** does the same for an entropy specification.

### Algorithm

The solver uses a **secant + bisection hybrid** on temperature, wrapping an inner reactive TP flash (Modified RAND) at each iteration:

1. Run an initial reactive TP flash at the current temperature guess
2. Compute enthalpy residual: $Q(T) = [H(T) - H_{\text{spec}}] / |H_{\text{spec}}|$
3. First iteration: Cp-based Newton step; subsequent iterations: secant method
4. If a bracket is found and the secant step falls outside, use bisection
5. Repeat until $|Q(T)| < 10^{-8}$

The **secant method** is essential for reactive systems because it naturally captures the effective $dH/dT$ including reaction enthalpy contributions (Le Chatelier shift), unlike a Cp-only derivative that misses the enthalpy change from equilibrium composition shifts. For strongly endothermic reactions like steam methane reforming ($\Delta H \approx +206$ kJ/mol), the effective $dH/dT$ can be 3-5× larger than the sensible $C_p$ alone.

Specify the enthalpy or entropy that the system itself reports, `getEnthalpy()` or `getEntropy()`. These values omit
the reaction reference by default, so the solver compares the specification with

$$
H(T) = H_{\text{system}} + \sum_i (n_i - n_i^{\text{feed}}) \, \Delta h_i, \qquad
S(T) = S_{\text{system}} + \sum_i (n_i - n_i^{\text{feed}}) \, \Delta s_i
$$

where $\Delta h_i$ and $\Delta s_i$ follow from the same standard states as the chemical potentials. This gives
$dH = T\,dS$ along the equilibrium path at constant pressure. The feed amounts are those in the system when the flash
object is created, so read the specification from the same composition.

With `SystemInterface.setUseIdealGasEnthalpyOfFormation(true)` the system enthalpy already contains the formation heat
of neutral species, and the solver does not add it a second time. Both settings give the same outlet temperature. See
[formation enthalpy references](reading_fluid_properties.md#formation-enthalpy-reference) for the 298.15 K convention,
supported data and migration of numerical PH targets.

**Convergence**: Typically 5-10 outer iterations for perturbations up to ±400 K, with sub-millikelvin temperature accuracy.

### Java Example

```java
// Step 1: Get reference enthalpy from reactive TP flash
SystemInterface system = new SystemSrkEos(800.0, 10.0);
system.addComponent("CO", 0.3);
system.addComponent("water", 0.3);
system.addComponent("CO2", 0.2);
system.addComponent("hydrogen", 0.2);
system.setMixingRule("classic");

ReactiveMultiphaseTPflash tpFlash = new ReactiveMultiphaseTPflash(system);
tpFlash.run();
system.init(2);
double Hspec = system.getEnthalpy();

// Step 2: Perturb temperature and recover via PH flash
system.setTemperature(600.0); // Large perturbation
ReactiveMultiphasePHflash phFlash = new ReactiveMultiphasePHflash(system, Hspec);
phFlash.run();
// system.getTemperature() ≈ 800.0 K (recovered)
```

### PS Flash (Entropy Specification)

```java
system.setTemperature(600.0);
ReactiveMultiphasePHflash psFlash = new ReactiveMultiphasePHflash(system, 0.0);
psFlash.setEntropySpec(Sspec); // Switches to entropy mode
psFlash.run();
```

### Convenience API

```java
ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.reactivePHflash(Hspec, 0);  // PH flash
ops.reactivePSflash(Sspec);     // PS flash
```

### Python Example

```python
from neqsim import jneqsim
import jpype

SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
ReactiveMultiphaseTPflash = jpype.JClass(
    "neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash")
ReactiveMultiphasePHflash = jpype.JClass(
    "neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphasePHflash")

system = SystemSrkEos(800.0, 10.0)
system.addComponent("CO", 0.3)
system.addComponent("water", 0.3)
system.addComponent("CO2", 0.2)
system.addComponent("hydrogen", 0.2)
system.setMixingRule("classic")

# Reactive TP flash → get Hspec
tpFlash = ReactiveMultiphaseTPflash(system)
tpFlash.run()
system.init(2)
Hspec = float(system.getEnthalpy())

# Perturb and recover
system.setTemperature(600.0)
phFlash = ReactiveMultiphasePHflash(system, Hspec)
phFlash.run()
print(f"Recovered T = {float(system.getTemperature()):.4f} K")
```

### Application: Adiabatic Reactor Outlet Temperature

A key practical use is computing the adiabatic outlet temperature of a reactor. Given a feed at known conditions (unreacted), the PH flash finds the temperature at which the equilibrium composition has the same total enthalpy:

```java
// Compute feed enthalpy (non-reactive flash)
ThermodynamicOperations ops = new ThermodynamicOperations(feed);
ops.TPflash();
feed.initProperties();
double Hfeed = feed.getEnthalpy();

// Find adiabatic outlet temperature (reactive PH flash)
ReactiveMultiphasePHflash phFlash = new ReactiveMultiphasePHflash(feed, Hfeed);
phFlash.run();
double T_outlet = feed.getTemperature(); // Adiabatic reactor outlet temperature
```

## References

1. White, W.B., Johnson, S.M., Dantzig, G.B. (1958). Chemical equilibrium in complex mixtures. *J. Chem. Phys.* 28, 751-755.
2. Eriksson, G. (1971). Thermodynamic studies of high temperature equilibria. *Acta Chem. Scand.* 25, 2651-2658.
3. Smith, W.R., Missen, R.W. (1982). *Chemical Reaction Equilibrium Analysis: Theory and Algorithms*. Wiley.
4. Michelsen, M.L. (1987). Multiphase isenthalpic and isentropic flash algorithms. *Fluid Phase Equilib.* 33, 13-27.
5. Tsanas, C., Stenby, E.H., Yan, W. (2017). Calculation of multiphase chemical equilibrium by the modified RAND method. *Ind. Eng. Chem. Res.* 56, 11983-11995.
6. Paterson, D., Michelsen, M.L., Stenby, E.H., Yan, W. (2018). RAND-based formulations for isothermal multiphase flash. *SPE Journal* 23(03), 609-622.
7. Ascani, M., Sadowski, G., Held, C. (2023). Calculation of multiphase equilibria containing mixed solvents and mixed electrolytes using the heterogeneous approach. *Molecules* 28, 1768.

## Related Documentation

- [Flash Calculations Guide](flash_calculations_guide.md) — Standard TP, PH, PS flash methods
- [Electrolyte CPA Model](ElectrolyteCPAModel.md) — The EOS used for ionic systems
- [Thermodynamic Operations](thermodynamic_operations.md) — All available thermodynamic operations
- [PH Flash Examples (Notebook)](https://github.com/equinor/neqsim/blob/master/examples/notebooks/reactive_ph_flash_examples.ipynb) — Jupyter notebook with 8 PH/PS flash examples
