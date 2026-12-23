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

## Reactive electrolyte state contract and qualification boundary

The following distinguishes the mathematical target from the guarantees of the
current implementation. A successful solver return is not a certificate of a
global Gibbs minimum.

### State and admissibility

At fixed absolute temperature and pressure, the unknowns are nonnegative
species amounts in each admissible phase. The feed defines the conserved
element inventory, not the final species inventory. Phase fractions and mole
fractions are derived from these amounts. Each phase must identify its model,
root and reference convention. The target is minimization of the sum of phase
Gibbs energies subject to element conservation and bulk electroneutrality.

For positive admissible species, the chemical potential equals the elemental
multiplier contribution plus the charge multiplier contribution where a
phase-local charge constraint applies. The charge multiplier is algebraic;
identifying it with a measurable electric potential requires an additional
electrochemical reference convention. For zero admissible species the
corresponding reduced chemical potential must be nonnegative when a finite
one-sided derivative exists. Forbidden species are excluded from these
stationarity conditions.

Ions in a vapor phase are physically excluded in this target formulation.
Numerical floors used by the current solver are not a physical vapor ion
solubility. Invariance of neutral fugacities to floor size or removal must be
tested before claiming equivalence of the two evaluations.

### Reference and caloric conventions

For a neutral species on an ideal-gas reference, the chemical potential is
the standard chemical potential plus RT times the logarithm of fugacity
divided by standard pressure. For ions, an aqueous infinite-dilution
reference must instead specify solvent, concentration scale, temperature,
pressure and the model-dependent conversion to the activity convention.
A finite dilute binary evaluation is an approximation to that limit, not a
universal standard state. Mixed-solvent and water-free extrapolations require
separate qualification.

For a single differentiable Gibbs potential, entropy is minus its temperature
derivative at fixed pressure and amounts; enthalpy is Gibbs energy plus
temperature times entropy; heat capacity is the fixed-pressure temperature
derivative of enthalpy at fixed composition. Equilibrium heat capacity along
a reacting path is distinct. Reference-state corrections must be included
consistently in these derivatives. The existing PH wrapper uses a formation
enthalpy inventory correction in legacy reference mode and avoids adding it
again when the explicit formation reference is enabled. This does not by
itself establish consistency with the ionic chemical potentials or PS entropy.

### Stability and return semantics

A reactive trial phase minimizes its molar Gibbs energy minus the elemental
multiplier contribution over admissible normalized compositions, with
electroneutrality for a bulk ionic trial. A negative minimum indicates an
instability if the trial is feasible with the conserved inventory. A local
trial search is not a proof that every possible phase is stable.

The current TP implementation can skip stability analysis when initialized
with multiple phases and can accept a converged RAND solution without a
final stability search. Therefore convergence is path-specific numerical
acceptance, not a global stability or uniqueness guarantee. At a degenerate
split compare conserved inventories, Gibbs energy and equilibrium residuals
rather than requiring identical phase fractions.

### Qualification matrix

Entry-point availability is not model qualification. The following is a
conservative evidence boundary, not a declaration that unqualified calls
are rejected by the current API.

| Direction | Furst electrolyte EOS | Statoil electrolyte CPA | Pitzer |
| --- | --- | --- | --- |
| Reactive TP | Requires model-specific qualification | Existing bounded regression and mixed-solvent gate; broader qualification open | Requires model-specific qualification |
| Reactive stability | Global certificate not established | Global certificate not established | Not established |
| Reactive PH / PS | Common wrapper; caloric consistency open | Common wrapper; caloric consistency open | Model support and caloric consistency open |
| Continuation / restart / fresh properties | Qualification open | Existing state consistency regression; broader qualification open | Qualification open |
| Equilibrium derivatives / dynamic reuse | Qualification open | Qualification open | Qualification open |

Before declaring a direction qualified, test element and phase charge closure,
active-species reduced chemical potentials, feasible trial-phase stability,
cold/warm/restart agreement for unique states, fresh property evaluation,
PH/PS round trips on a common reference, vapor ion-floor sensitivity and
phase-boundary behavior. Record model, reference convention, phase roots,
tolerances and residuals. Unsupported directions should eventually fail
explicitly rather than silently substitute a different model. Keep optional
diagnostic and stability certification costs separate from the ordinary fast
flash path.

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
standard state. Water activity uses water mole fraction times its activity coefficient. Do not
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

## API Reference

### ReactiveMultiphaseTPflash

Main entry point for the reactive flash.

| Method | Description |
|--------|-------------|
| `ReactiveMultiphaseTPflash(system)` | Constructor |
| `run()` | Execute the reactive flash |
| `isConverged()` | Check if the flash converged |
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

### Convergence for Multiphase Reactive Systems

Multiphase reactive flash is significantly harder than single-phase CE. The solver uses:

- **Adaptive damping** with a sliding window to balance stability and speed
- **Relaxed convergence** (tolerance 1e-4) for multiphase systems — engineering-accurate
- **Outer loop restart** to escape local minima
- **Near-convergence acceptance** for systems that asymptotically approach the solution

For complex systems (8+ components, 2+ phases, ionic reactions), convergence may take 30-60 seconds.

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

When `SystemInterface.setUseIdealGasEnthalpyOfFormation(true)` is enabled before
calculating the feed enthalpy, the PH solver uses that formation-referenced stream
enthalpy directly. It does not add the formation inventory a second time. With the
default legacy reference, the existing sensible-plus-formation correction remains
in place. The initial correction uses the overall component amounts once. Trial
phases can each contain the entire feed before the first reactive TP solve.
Subsequent residuals use the resolved phase amounts. See [formation enthalpy references](reading_fluid_properties.md#formation-enthalpy-reference)
for the 298.15 K convention, supported data and migration of numerical PH targets.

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
