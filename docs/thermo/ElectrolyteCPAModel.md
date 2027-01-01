---
title: "Electrolyte CPA Model Documentation"
description: "Theory, supported interactions, implementation structure, and usage boundaries for NeqSim's electrolyte CPA model for aqueous electrolyte solutions."
---

## Overview

The electrolyte CPA (Cubic Plus Association) model in NeqSim extends the standard CPA equation of state to handle aqueous electrolyte solutions. The model is based on the work of Solbraa (2002) and combines:

1. **CPA equation of state** for non-electrolyte interactions (van der Waals + association)
2. **Fürst electrostatic contribution** for ion-ion and ion-solvent interactions
3. **Short-range Wij parameters** for specific ion-solvent and ion-ion correlations

## Implementation Classes

### SystemElectrolyteCPAstatoil (Recommended)

For 1 mol NaCl per kg water, add the species and flash directly.

```java
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(298.15, 1.0);
system.addComponent("water", 1.0 / 0.018015);
system.addComponent("Na+", 1.0);
system.addComponent("Cl-", 1.0);
new ThermodynamicOperations(system).TPflash();
system.init(1);
double gamma = system.getPhase("aqueous").getMolalMeanIonicActivity(1, 2);
double rho = system.getPhase("aqueous").getDensity();
```

### Petroleum cuts and oil density

Both overloads of `SystemElectrolyteCPAstatoil.addTBPfraction` use
`SystemSrkCPAstatoil` for the isolated hydrocarbon at 15 °C and reference
pressure. The neutral cut has no association sites or ions. The molecular
model shares its attractive term and gives the liquid molar volume needed
to fit the Rackett parameter from the supplied density. Previously, evaluating
electrostatic derivatives at the placeholder cut's zero permittivity could
return an ideal-gas reference volume and disable the density correction.

The mixture still uses electrolyte CPA. After a flash, call `initProperties()`
before reading the corrected oil density with `getDensity("kg/m3")`. Recreate
previously characterized fluids from the original cut data to refit their
parameters. The change applies to the reference calculation even when the
mixture contains salt. It leaves the MM model's volume-correction default
unchanged.

In the [salt-free oil example](https://github.com/EvenSol/NeqSim-Colab/issues/580)
at 60 °C and 30 bara, corrected oil density changes from 687.9 to 776.0 kg/m³,
compared with 775.9 kg/m³ for molecular CPA. This is a comparison between
models. It does not establish the accuracy of brine partitioning for methanol
or MEG. That requires liquid-liquid equilibrium data for the relevant oil,
salt composition, temperature and pressure.

### Automatic sodium chloride joint fit

The first initialization selects CPA rule 10 if no rule has been specified.
For exactly water, sodium and chloride, rule 10 loads the NaCl calibration
in every fluid phase. Ion-water reference states inherit the same parameters.
Other species sets retain their native interactions. Rebuild the mixing rule
after adding species, including reaction products. Explicit rules take precedence.

Selection depends on species, so changes in temperature, pressure and concentration
during a solve never switch parameter sets. The comparison below covers a single
aqueous liquid at 298.15 K and 1 bar. Other conditions are extrapolations.
The one-argument `StatoilNaClJointFit.calculate(molality)` convenience method
covers 0.001 to 6 mol/kg at these conditions. Select `StatoilElectrolyteProfile.LEGACY`
in that method to reproduce the unadjusted comparison.

| Root mean square error | Native CPA parameters | New NaCl default |
| --- | ---: | ---: |
| Osmotic coefficient, 9 points | 0.09848 | 0.02974 |
| Mean ionic activity coefficient, 9 points | 0.11264 | 0.02653 |
| EOS density, 6 points (kg/m³) | 67.12 | 20.09 |

Errors decrease overall. The native correlation is closer at some dilute points.
At 6 mol/kg the fitted EOS density still falls about 40 kg/m³ below the target.

Both fitted profiles read `COMP.ECPA_DIAMETER_SCALE` for monovalent ions. The dimensionless
factor $f$ scales the native effective diameter by $f$ and the covolume by $f^3$;
the physical component diameters are unchanged. `INTER_ECPA.csv` extends `INTER` with
profile-specific additive shifts in native $W_{ij}$ units, including pairs that have
no explicit `INTER` row. These shifts apply after native correlations, not instead of them.
Custom databases must supply these data for the fitted species sets.

```java
import neqsim.thermo.system.StatoilElectrolyteProfile;
import neqsim.thermo.system.StatoilElectrolyteProfile.Salt;
import neqsim.thermo.system.StatoilNaClJointFit;

StatoilNaClJointFit baseline = StatoilNaClJointFit.calculate(1.0, StatoilElectrolyteProfile.LEGACY);
double density = StatoilElectrolyteProfile.EXPERIMENTAL_JOINT
    .liquid(Salt.POTASSIUM_CHLORIDE, 1.0, 0.0, 0.30, 1.01).getDensity();
```

`EXPERIMENTAL_JOINT` is a separate research fit at $298.15\,\mathrm{K}$ for aqueous sodium
chloride, potassium chloride with $0$–$40$ wt% MEG in salt-free solvent, and aqueous magnesium
chloride with optional magnesium sulfate. Arguments after the salt are chloride salt and
magnesium sulfate molalities per kilogram of solvent, MEG mass fraction and pressure in bar.
Use freshly calculated liquid properties only, not a flash. The shared potassium and chloride
MEG shifts are not independently determined. None of the 26 withheld
[potassium chloride measurements](https://doi.org/10.1021/je900690d) at $40$ wt% MEG
were reproduced within reported expanded uncertainty. Do not transfer the fit to scaling.

```java
import neqsim.thermo.system.StatoilNaClJointFit;

StatoilNaClJointFit result = StatoilNaClJointFit.calculate(1.0);
double waterActivity = result.getWaterActivity();
double gamma = result.getMeanIonicActivityCoefficient();
double phi = result.getOsmoticCoefficient();
double density = result.getEosDensity();
```

Density is untranslated EOS density in $\mathrm{kg/m^3}$. The molal mean ionic
coefficient in the helper extrapolates to infinite dilution. The phase API uses a finite trace amount.
Both ion diameters reached the lower fit bound of $0.88$ times their defaults;
covolumes scale by $0.88^3$. Interaction shifts in native units are
$+8.47891394\times10^{-5}$ for the ion pair and $-1.02257240\times10^{-5}$
for each ion with water. Treat this as a calibration, not measured ion sizes.

The fit used [Hamer and Wu, Table 16](https://doi.org/10.1063/1.3253108)
and six [density estimates](https://advancedthermo.com/electrolytes/density_NaCl.html).
The objective sums squared residuals in $\phi$, $\ln\gamma_\pm$ and density
scaled by $0.002\,\mathrm{m^3/kg}$. The density targets are not independent
validation. These results do not qualify mixed brines, reactions or vapor-liquid equilibria.

### Experimental CO₂ solubility in chloride brines

Use the factory for nonreactive CO₂, water and explicit chloride salts. The
ordinary constructor retains existing gas interactions. Include every ion
in the feed and balance charge. No manual interaction parameters are needed.

```java
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

SystemElectrolyteCPAstatoil brine = SystemElectrolyteCPAstatoil.forCO2ChlorideBrine(323.15, 217.24);
brine.addComponent("water", 1.0 / 0.01801528);
brine.addComponent("Na+", 0.22 / (0.78 * 0.05844277));
brine.addComponent("Cl-", 0.22 / (0.78 * 0.05844277));
brine.addComponent("CO2", 5.0);
new ThermodynamicOperations(brine).TPflash();
brine.init(1);
double x = brine.getPhase("aqueous").getComponent("CO2").getx();
double saltFreeX = x / (x + brine.getPhase("aqueous").getComponent("water").getx());
```

This example specifies the feed. The comparison below additionally iterates
the water feed to leave exactly one kilogram of water in the liquid. A
constrained CO₂-rich root search checks molecular fugacities, ion confinement
and component balances. It uses 5 mol CO₂ initially, increased to 15 and 25 mol
for A18 and A23 respectively to keep a separate CO₂ reservoir in both models.

**Calibration.** The liquid NaCl parameters remain fixed when sodium is present.
This also scales the shared chloride diameter in mixed brines. Other liquid
pairs retain native interactions. For each salt with cation charge z, the
gas fit uses the neutral sum S = W₀(CO₂,cation) + z W₀(CO₂,Cl⁻).
The cation term receives S [a + b (1/T − 1/298.15)] with T in kelvin.
Fixing the chloride term defines the convention for allocating the fitted sum.
Individual ion contributions cannot be identified from these measurements.
The existing EOS handles pressure and temperature derivatives. No pressure
offset or multiplier is applied to reported solubility.

The regression uses 89 single-salt rows from
[Mousavi, Chapoy and Burgass (2024)](https://doi.org/10.1002/ghg.2298)
at 323.15, 373.15 and 423.15 K and 27.86–595.86 bara. Each row contributes
one log-solubility residual with equal weight. A secant between native gas
interaction multipliers 1 and 0.9 estimates the sensitivity, then a
two-parameter linear least-squares solve estimates a and b for each salt.
The tabulated errors use new nonlinear equilibrium calculations.

| Salt | Training tables | a | b (K) | Mean absolute relative error, native → fitted |
| --- | --- | ---: | ---: | ---: |
| NaCl | A8–A9 | −0.23196915 | −108.13543 | 27.41% → 4.95% |
| KCl | A11–A12 | −0.13613495 | 85.48115 | 10.42% → 4.12% |
| CaCl₂ | A15–A17 | −0.93657454 | −87.02345 | 251.53% → 10.46% |
| MgCl₂ | A20–A21 | −0.70692203 | 1.69729 | 133.43% → 5.43% |

**Transfer.** The 109 rows below were excluded from regression. Tables in
the same paper test different concentrations and mixtures. Kamps and Liu
are independent sources.

| Test set | Rows | Native error | Fitted error |
| --- | ---: | ---: | ---: |
| A10, 22 wt% NaCl | 6 | 68.16% | 6.55% |
| A13, 22 wt% KCl | 7 | 5.63% | 17.21% |
| A18, 23.4 wt% CaCl₂ | 11 | 1139.14% | 5.52% |
| A22, 18 wt% MgCl₂ | 9 | 564.78% | 16.84% |
| A23, 29 wt% MgCl₂ | 8 | 3399.26% | 213.39% |
| A24, NaCl/KCl/CaCl₂/MgCl₂ | 18 | 140.73% | 10.64% |
| [Kamps et al. (2007)](https://doi.org/10.1021/je060430q), KCl | 14 | 8.43% | 11.62% |
| [Liu et al. (2021)](https://doi.org/10.3390/en14217222), dilute NaCl | 36 | 8.63% | 10.28% |

The four-salt comparison represents one hydrated preparation only. Keep
the native model for dilute NaCl and high KCl. Neither model is reliable
for 29 wt% MgCl₂. These comparisons do not qualify reactive speciation,
other gases, glycols, solids or hydrates. Temperature and pressure coverage
does not imply accuracy between all combinations.

Run `StatoilChlorideTransferTest` including slow tests to refit the coefficients
and generate `target/statoil-chloride-transfer.csv`. Source units are
salt-free mole percent for Mousavi, mol/kg water for Kamps and mol/kg
solution including dissolved CO₂ for Liu. Source data and preparation
notes are in `neqsim-process/src/test/resources/data/chemistry_benchmarks`.

**Liquid check.** In a separate comparison with
[Rogers and Pitzer (1982), Table A-4](https://doi.org/10.1063/1.555660),
the default binary NaCl density RMSE decreases from 69.42 to 20.15 kg/m³.
All 27 tabulated states improve across 1, 3 and 5 mol/kg, 50, 100 and
150 °C and 200, 400 and 600 bar. These are reference specific volumes
converted to density. No gas parameters enter this comparison.

### Reaction species and mixing-rule initialization order

`chemicalReactionInit()` can add species such as `H3O+`, `OH-`, `HCO3-`, and
`CO3--`. Select the mixing rule **after** reaction initialization and
`createDatabase(true)`, for reactive systems. The interaction matrices must
cover the final component set.

If the rule was selected first and the component count subsequently changes,
Fürst/electrolyte-CPA `init(...)` throws an `IllegalStateException` reporting the configured and
current counts and the recovery steps. Direct electrolyte `calcWij(...)` calls
also reject this stale state. Previously the reported four-to-eight-component
case failed with an `ArrayIndexOutOfBoundsException`. The check covers species
addition and removal in both Fürst phase implementations and their electrolyte
CPA subclasses. It is not a global guard on ordinary cubic-EOS initialization:
non-electrolyte component projection, characterization, and stream-union setup
retain their existing initialization sequence.

To recover, complete reaction initialization, call `createDatabase(true)`, and
reapply the chosen mixing rule (10 for electrolyte CPA). Apply any custom
interaction parameters **after** rebuilding the rule, then call `init(0)` before
property calculations or a flash. The check does not silently reload fitted
parameters or fill missing interactions with zeros. Changing only component
amounts, or repeating chemistry initialization without adding species, does not
require a mixing-rule refresh.

This count check does not detect same-count component replacement or renaming;
rebuild the database and mixing rule after those changes as well. The separate
chemical-reaction topology guard still requires `chemicalReactionInit()` again
when component identities change after chemistry was initialized.

Regression coverage: `MixingRuleComponentCountTest` checks all five Fürst/CPA
electrolyte variants, species removal, explicit recovery, unchanged initialized properties and
inventories relative to a correctly ordered setup, and preservation of custom
parameters when stale state is rejected.

### Key Features of the Statoil Implementation

| Feature | Description |
|---------|-------------|
| **Model Name** | `Electrolyte-CPA-EOS-statoil` |
| **Base Class** | Extends `SystemFurstElectrolyteEos` |
| **Phase Class** | `PhaseElectrolyteCPAstatoil` |
| **Component Class** | `ComponentElectrolyteCPAstatoil` |
| **Attractive Term** | Legacy CPA alpha by default, with an opt-in caloric water alpha |
| **Volume Correction** | Enabled by default |
| **Fürst Parameters** | Uses `electrolyteCPA` parameter set |

### Caloric water alpha for brine

Enable `setUseCaloricWaterAlpha(true)` on `SystemElectrolyteCPAstatoil` to apply
the pure-water caloric calibration to the cubic water attraction. At 10 wt%
NaCl and 25 °C, it reduced the heat-capacity error from 13.4% to 1.4%. For
aqueous NaCl or KCl density reporting, `getWaterDensity("kg/m3")` gives the
empirical density benchmarked separately from the EOS density. See
[CPA water caloric guidance](cpa_water_caloric.md#electrolyte-cpa-and-dissolved-salts)
for the executable setup and the scope of caloric, density, activity, CO₂
solubility, and pH comparisons.

### Ionic covolume selection and compatibility

CPA ionic components read covolume coefficients `[0]` and `[1]` directly from
`FurstElectrolyteConstants.furstParamsCPA`, including construction and
`initFurstParam()` reinitialization. This also applies to the Statoil and Advanced
subclasses. ScRK components retain their separate `furstParams` defaults.
Constructing an electrolyte CPA system no longer reassigns those shared ScRK
defaults. Interleaving systems, adding ions later, cloning and serialization must
therefore preserve each model's covolume identity.

For a non-associating ion, `setb(value)` changes the active EOS covolume
on that component only. Reinitialize the phase before reading properties.
The setter does not change the molecular diameter. To retain the default
relation $b \propto \sigma^3$ during a fit, scale the diameter by
$(b_{\mathrm{new}}/b_{\mathrm{old}})^{1/3}$ separately. Calling
`initFurstParam()` restores both values from the model correlation.

For density regression, `phase.getDensity()` uses the EOS molar volume.
For physical-property density, call `system.initPhysicalProperties()` after
the latest state change, then use `phase.getDensity("kg/m3")`. The latter
can include a volume correction; the two calls need not agree.

With the default tables, Na+ covolume is approximately `2.58461732544` for ScRK
and `3.87214760778` for unscaled CPA in NeqSim internal units. The NaCl default multiplies the latter by 0.88³. Earlier versions could give
the CPA value to ScRK solely because a CPA system had been constructed first.
Removing that construction-order dependence can change affected ScRK results; it
is not a new parameter fit or an estimate of fluid-property error.

For deliberate customization, use `setFurstParamCPA(index, value)` for the CPA
table and `setFurstParam(index, value)` for the ScRK table, then reinitialize the
affected components/phases. These remain process-wide mutable customization APIs,
not per-system or thread-safe parameter stores. The legacy
`setFurstParams("electrolyteCPA")` explicitly aliases the ScRK table to CPA and
should not be used to select a system model. Code that relied on a CPA constructor
making `setFurstParam` target CPA must migrate to `setFurstParamCPA`.

The covolume correction is independent of the reference-interaction correction
described below. Neither changes fitted database pairs.

### Class Hierarchy

```
SystemThermo
  └── SystemSrkEos
        └── SystemFurstElectrolyteEos
              └── SystemElectrolyteCPAstatoil
                    ├── PhaseElectrolyteCPAstatoil (phase calculations)
                    └── ComponentElectrolyteCPAstatoil (component properties)
```

## Mixing Rule 10 - CPA with Temperature/Composition Dependency

### Overview

Mixing rule 10 is the **recommended mixing rule** for all CPA and electrolyte CPA systems. It automatically selects the appropriate sub-type based on the binary interaction parameters:

```java
system.setMixingRule(10);  // Automatically selects optimal sub-type
```

### Automatic Sub-Type Selection

The mixing rule analyzes the binary interaction parameter matrices and selects:

| Condition | Sub-Type | Class | Description |
|-----------|----------|-------|-------------|
| Symmetric kij, no T-dependency | `classic-CPA` | `ClassicSRK` | Simple symmetric mixing |
| Symmetric kij, with T-dependency | `classic-CPA_T` | `ClassicSRKT2` | Temperature-dependent symmetric |
| Asymmetric kij (kij ≠ kji), or two limits with different temperature coefficients | `classic-CPA_Tx` | `ClassicSRKT2x` | Full asymmetric + T-dependent |

### Mathematical Formulation

The `a` parameter mixing rule:

$$a = \sum_i \sum_j x_i x_j \sqrt{a_i a_j} (1 - k_{ij})$$

For asymmetric mixing (ClassicSRKT2x):

$$k_{ij} \neq k_{ji}$$

Temperature dependency:

$$k_{ij}(T) = k_{ij,0} + k_{ij,T} \cdot T$$

In `classic-CPA_Tx` each of the two limits of a pair can have its own temperature coefficient
(`cpakijxT_SRK`, `cpakjixT_SRK`); a blank value uses the pair's `cpakijT_SRK`. See
[composition-dependent pairs](mixing_rules_guide.md#composition-dependent-pairs-four-parameters).

### Why Mixing Rule 10?

1. **Automatic optimization**: Selects the simplest sufficient mixing rule
2. **Temperature dependency**: Captures T-dependent phase behavior
3. **Asymmetric parameters**: Handles non-symmetric ion-solvent interactions
4. **Database integration**: Uses binary parameters from NeqSim database

## Theoretical Background

### Helmholtz Energy Decomposition

The total residual Helmholtz energy is decomposed as:

$$A^{res} = A^{CPA} + A^{elec}$$

Where:
- $A^{CPA}$ = Standard CPA contribution (SRK + association)
- $A^{elec}$ = Electrostatic contribution (Fürst model)

### Fürst Electrostatic Model

The electrostatic contribution follows the Fürst model, which combines:

1. **Mean Spherical Approximation (MSA)** for ion-ion interactions
2. **Born solvation term** for ion-solvent interactions
3. **Short-range Wij terms** for specific ion interactions

$$A^{elec} = A^{MSA} + A^{Born} + A^{SR}$$

### Mean Spherical Approximation (MSA)

The MSA term accounts for the electrostatic screening between ions:

$$\frac{A^{MSA}}{RT} = -\frac{V}{3\pi} \left[ \Gamma^3 + \frac{3\Gamma\sigma_+ \sigma_-}{1 + \Gamma\sigma_{+-}} \right]$$

Where:
- $\Gamma$ = MSA screening parameter
- $\sigma_i$ = ionic diameter of species $i$

### Born Solvation Term

The Born term accounts for the solvation energy of ions in the dielectric medium:

$$\frac{A^{Born}}{RT} = -\frac{e^2 N_A}{4\pi\varepsilon_0 RT} \sum_i n_i \frac{z_i^2}{\sigma_i} \left(1 - \frac{1}{\varepsilon_r}\right)$$

Where:
- $z_i$ = ionic charge
- $\sigma_i$ = ionic diameter
- $\varepsilon_r$ = relative permittivity (dielectric constant) of the solvent mixture

Here $n_i$ is in mol and $\sigma_i$ is the diameter in metres used by the
Furst-based implementation. The equivalent radius convention uses
$8\pi\varepsilon_0 RT$ and $r_i=\sigma_i/2$. Do not combine a diameter with the
radius prefactor, or use $N_A/k_B$ in place of $N_A/R$ for this molar expression.

The mole derivative includes both the ionic contribution and the derivative of
solvent permittivity. The latter must scale inversely with phase amount so that
the chemical potential stays intensive. See
[Born derivatives and phase-size invariance](ElectrolyteBornDerivatives.md) for
the chain rule, the legacy Mod2004 correction, the related EOS audit, and the
literature-based development recommendations.

The base Furst/electrolyte CPA derivative implementation includes the implicit
response of the stationary shielding parameter and the complete dielectric/Born
second-derivative chain rules. See the same guide for finite-difference
qualification. The component tables now supply a measured liquid n-hexane
reference. Nitrogen and n-butane still share malformed default coefficients.
Predictive use for salting-out requires gas permittivity and independent brine
solubility validation. [Liquid reference data and ranges](component_database_guide.md#static-relative-permittivity-of-pure-liquids)

Call `system.init(3)` before inspecting composition derivatives or running their
consistency checks. A flash followed only by `initProperties()` may leave those
arrays uninitialized. Derivative initialization refreshes electrolyte and CPA
association caches at the final returned volume; repeated initialization and
detached copies are covered by the final-volume regression tests.
Component clones preserve fugacity composition-derivative caches in independently
owned arrays. Electrolyte CPA component clones also own their association-composition
derivative rows, so initializing one liquid phase cannot overwrite another phase's
component derivatives. This does not qualify concurrent access to all cloned phase
workspaces.

Ionic shielding requires finite positive phase permittivity. If an extrapolated
dielectric correlation violates that domain, the calculation raises an explicit
error; ion-free states retain exactly zero shielding. In particular, a 1000 K
endpoint for aqueous-phase disappearance in gas/oil/brine is invalid with the
current solvent correlation. These model corrections do not qualify the legacy
TP-flash boundary solver: brine boiling and gas/oil/brine pressure boundaries
require the [general equilibrium solver work](https://github.com/equinor/neqsim/pull/4306)
for strict conservation, ion-confinement and fugacity-closure checks.

## Short-Range Interaction Parameters (Wij)

### Overview

The short-range Wij parameters capture specific ion-solvent and ion-ion interactions not described by the electrostatic terms. These are fitted to experimental activity coefficient and osmotic coefficient data.

### Parameter Correlations

The reference coefficient `wij[0]` for calculated cation-water and ordinary
cation-anion pairs follows the phase's EOS family. `SystemFurstElectrolyteEos`
and `SystemFurstElectrolyteEosMod2004` use the existing ScRK `furstParams` table;
the three electrolyte CPA variants use `furstParamsCPA`. Selection follows the
phase type, including CPA subclasses, and is independent of construction order.
Database pairs marked fitted (`CalcWij != 0`) retain their reference and
temperature coefficients. The named-solvent tables, the Piperazine approximation,
the MDEA+ ion-ion override, and gas-ion/organic-inhibitor overrides are unchanged.

**Ca++ and Mg++ with the Huron-Vidal rule.** With mixing rule 4, the database parameters for Ca++ and Mg++ in water give
ln(gamma) of about -1,970 and -29,300. NeqSim uses these values without overflow, so a trace of the ion no longer
changes the density of the water, and logs a warning once per ion. The parameters remain outside a physical range: with
0.1 mol MgCl2 in 1 kg of water at 30 °C, `SystemFurstElectrolyteEos` gives 1,110 kg/m3 with rule 4 and 995 kg/m3 with
the classic rule (2). Use rule 2 for brines with Ca++ or Mg++ in the two Fürst systems. Rule 4 has the same limit with SRK, Peng-Robinson and
`SystemElectrolyteCPAstatoil`.

For ScRK, the existing six-coefficient table gives the same correlation for
monovalent and divalent cations, with diameters in angstroms:

```
Wij(cation-water, 298.15 K) = 6.99219e-5 * stokesDiameter + 4.3984e-6
Wij(cation-anion, 298.15 K) = -6.06e-8 * (d_cat + d_an)^4 - 2.1795e-5
```

These are the current ScRK table values, not a new fit. The separate ScRK/CPA
model identity follows the correlations discussed by Solbraa (2002), equations
8.14-8.15 and table 8-12; the mutable repository tables remain the exact numerical
source. The CPA-specific valence fits are described below and are unchanged.

**Numerical compatibility:** correcting the unconditional CPA dispatch introduced
in #1787 changes calculated ScRK pairs. With the default Na+ Stokes diameter
of 5.68 angstroms, `wij[0](Na+, water)` changes from `1.6297556353584585e-4`
to `4.01554792e-4`. ScRK phase equilibria and properties that depend on these
pairs can therefore change. This is a model-selection regression correction
(#3850), not evidence that the original or corrected calibration meets a given
experimental accuracy target. CPA reference interactions retain their values.

The current shared `furstParamsCPA_TDep` temperature correction is deliberately
retained for both families; the correction does **not** restore a complete
historical ScRK calibration. Regressions check the reference coefficients,
symmetric/reversed pairs, both valences, repeated initialization, CPA interleaving,
fitted precedence, and the retained temperature formula at 298.15 and 323.15 K.
Qualification of the combined ScRK correlation against experimental data,
including temperature dependence, remains part of [#3144](https://github.com/equinor/neqsim/issues/3144).

The CPA Wij values are calculated using the following ionic-diameter correlations:

#### Monovalent (1+) Cations

```
Wij(cation-water) = furstParamsCPA[2] × stokesDiameter + furstParamsCPA[3]
Wij(cation-anion) = furstParamsCPA[4] × (d_cat + d_an)^4 + furstParamsCPA[5]
```

Current fitted values (2024):
- `[2]` = 4.985e-05 (slope for cation-water)
- `[3]` = -1.215e-04 (intercept for cation-water)
- `[4]` = -2.059e-08 (prefactor for cation-anion)
- `[5]` = -9.495e-05 (intercept for cation-anion)

#### Divalent (2+) Cations

```
Wij(2+ cation-water) = furstParamsCPA[6] × stokesDiameter + furstParamsCPA[7]
Wij(2+ cation-anion) = furstParamsCPA[8] × (d_cat + d_an)^4 + furstParamsCPA[9]
```

Current fitted values (refitted December 2024):
- `[6]` = 5.40e-05 (slope for 2+ cation-water)
- `[7]` = -1.72e-04 (intercept for 2+ cation-water)
- `[8]` = -4.398e-08 (prefactor for 2+ cation-anion)
- `[9]` = -5.970e-17 (intercept for 2+ cation-anion)

### Why Separate Parameters for Divalent Cations?

The divalent cation parameters differ significantly from monovalent:
- **Intercept**: 42% more negative for 2+ cations
- **Physical interpretation**: Stronger ion-water interaction for doubly-charged ions

Using unified parameters would give dramatically wrong Wij values for divalent cations (sometimes even wrong sign), making separate parameters essential for accuracy.

| Parameter | Monovalent | Divalent | Ratio |
|-----------|------------|----------|-------|
| Slope | 4.98e-05 | 5.40e-05 | 1.08 |
| Intercept | -1.22e-04 | -1.72e-04 | 1.42 |

## Validation Against Experimental Data

### CO₂ solubility in NaCl brines

Messabeb et al. measured the CO₂ recovered by titration in mol per kilogram of water.
Use the *equilibrated aqueous water mass* for that comparison. For a physical flash, divide the
aqueous CO₂ moles by that mass. For a reactive CO₂/NaCl feed, sum aqueous CO₂, HCO₃⁻ and CO₃²⁻
before dividing. The inherited component `getMolality(phase)` on electrolyte CPA evaluates
molarity divided by phase density. A water-basis calculation can use
`water.getNumberOfMolesInPhase() * water.getMolarMass()` for kilograms of aqueous solvent.

At 323.15 K, 50.3 bara and 1 mol NaCl/kg water the measured loading is 0.650 ± 0.058 mol/kg water
(95% expanded uncertainty). The caloric-water-alpha reactive regression evaluates this observable
and retains its independent enthalpy-flash closure check.
[Original data](https://trc.nist.gov/ThermoML/10.1021/acs.jced.6b00505.html).

### Robinson & Stokes Data (1965)

The model has been validated against Robinson & Stokes experimental data for mean activity coefficients (γ±) and osmotic coefficients (φ) at 25°C.

#### Monovalent Salts (1:1 electrolytes)

| Salt | Type | γ± Error | φ Error |
|------|------|----------|---------|
| NaCl | 1-1 | 2.4% | 1.6% |
| KCl | 1-1 | 4.3% | 1.0% |
| LiCl | 1-1 | 3.4% | 2.5% |
| NaBr | 1-1 | 2.8% | 2.0% |
| KBr | 1-1 | 1.4% | 2.0% |

#### Divalent Cation Salts (2:1 electrolytes)

| Salt | Type | γ± Error | φ Error |
|------|------|----------|---------|
| CaCl₂ | 2-1 | 7.0% | 4.2% |
| MgCl₂ | 2-1 | 9.6% | 4.6% |
| BaCl₂ | 2-1 | 2.3% | 1.5% |

#### Divalent Anion Salts (1:2 electrolytes)

| Salt | Type | γ± Error | φ Error |
|------|------|----------|---------|
| Na₂SO₄ | 1-2 | 20.0% | 19.7% |
| K₂SO₄ | 1-2 | 2.9% | 1.6% |

#### Overall Performance

- **Mean activity coefficient (γ±)**: 6.0% average error
- **Osmotic coefficient (φ)**: 4.3% average error

## Computational cost

The specialized CO₂/brine flash tests both gas-like and liquid-like trial roots against the same
aqueous reference. Its tangent-plane calculation updates only the trial phase. An unstable candidate
initializes both phases at the start of the split. The bracketed phase-fraction solve stops when
its midpoint rounds to an endpoint. Both stability tests and the conserved-inventory Gibbs comparison
remain active. The twelve-feed benchmark in
[`CO2BrineFlashBenchmark.java`](../../devtools/benchmarks/CO2BrineFlashBenchmark.java) reports
warmed wall and current-thread CPU time for this solver. Run it with `--count` to report the number
of level-1 phase evaluations for each feed. Inputs span 323.15–423.15 K and 50–200 bara.

Measured 21 Nov 2026 (gas + C6–C10 oil + water + 30 wt% MEG, no ions, 100 bara, one TP flash):

| Model | Before | After |
|---|---|---|
| `SystemSrkCPAstatoil` | 13–24 ms | unchanged |
| `SystemElectrolyteCPAstatoil` | 430–530 ms | 87–172 ms |
| e-CPA hydrate temperature, gas + oil + 30 wt% MEG | 9.1 s | 1.7 s |
| e-CPA hydrate temperature, gas + oil + 30 wt% MEG + 5 wt% NaCl | 43.1 s | 2.6 s |
| e-CPA hydrate temperature, methane + water | 0.81 s | 0.76 s |

Two changes, with identical results on the hydrate benchmark set (all temperatures equal to 0.01 K):

- `PhaseModifiedFurstElectrolyteEos.volInit()` evaluates the volume-independent terms — short-range `W`, `WT`,
  `WTT`, solvent dielectric constant and derivatives, and the per-component packing-fraction numerators — once per
  temperature and composition instead of in every volume iteration. The cache is cleared at every `init`. The
  packing fractions keep the original summation order, so results are bit-identical. This matters: a
  near-degenerate CO2/brine flash at 323 K and 399 bar changed phase split when only the rounding order changed.
- `PhaseElectrolyteCPA.calcRootVolFinder(GAS)` returns 1.0 directly. Its 2000-point scan could never record a gas
  root (`solvedBonVlow` starts at 1.0 and is only assigned while below 1e-3), so every GAS call scanned the whole
  grid and returned 1.0. This fallback ran about 26 times per flash for gas-type trial phases with liquid-like
  composition. The intended lowest-density-root search was never active and is not introduced here.

The remaining gap to SRK-CPA is the association-site solver (`PhaseElectrolyteCPA.solveX`/`initCPAMatrix`).
Use `SystemSrkCPAstatoil` when no ions are present.

## Dielectric Constant Mixing Rules

The model supports three dielectric constant mixing rules:

### 1. MOLAR_AVERAGE (Default, Recommended)

$$\varepsilon_{mix} = \sum_i x_i \varepsilon_i$$

- Validated by the targeted derivative checks described above
- Recommended for general use

### 2. VOLUME_AVERAGE

$$\varepsilon_{mix} = \sum_i \phi_i \varepsilon_i$$

Where $\phi_i$ is the volume fraction.

The Statoil implementation weights neutral components by $n_i V_{c,i}$, not by measured partial molar volumes.

### 3. LOOYENGA

$$\varepsilon_{mix}^{1/3} = \sum_i \phi_i \varepsilon_i^{1/3}$$

Both alternative rules differentiate the same normalized critical-volume weights as the
permittivity calculation. For Looyenga the first, second and mixed temperature and
composition derivatives include the outer cube. Ions enter the separate packing correction.
Reinitialize after changing the rule. Molar averaging remains the default.

### Petroleum cuts

TBP and plus fractions get a permittivity of about 2 from their
[liquid density](component_database_guide.md#static-relative-permittivity-of-pure-liquids).
Versions up to 3.32.0 used zero, so an oil trial phase with only cuts and trace ions
could stop the flash with `Electrolyte shielding requires a finite positive dielectric constant`.

Check the phase split where most of the water evaporates, for example 3 mol NaCl per
30 mol water with 38 mol methane at 80 °C and 1.2 bara. The remaining brine is then far
above halite solubility, outside the range of the model, and the flash can return a
split without an aqueous phase.

## Thermodynamic Consistency

The model has been verified for thermodynamic consistency using built-in checks:

### Fugacity Coefficient Identities

✅ $\sum_i x_i \ln\phi_i = \frac{G^{res}}{RT}$ - PASSED

### Derivative Consistency

✅ $\left(\frac{\partial \ln\phi_i}{\partial P}\right)_T = \frac{\bar{V}_i - V_{ig}}{RT}$ - PASSED

✅ $\left(\frac{\partial \ln\phi_i}{\partial T}\right)_P = \frac{H_{ig} - \bar{H}_i}{RT^2}$ - PASSED

✅ $\left(\frac{\partial \ln\phi_i}{\partial n_j}\right)_{T,P,n_{k\neq j}} = \left(\frac{\partial \ln\phi_j}{\partial n_i}\right)_{T,P,n_{k\neq i}}$ (symmetry) - PASSED

## Usage Example

```java
// Create electrolyte CPA system
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.01325);

// Add water (solvent)
system.addComponent("water", 55.5); // mol

// Add electrolyte
system.addComponent("Na+", 1.0);
system.addComponent("Cl-", 1.0);

// Initialize
system.chemicalReactionInit();
system.createDatabase(true);
system.setMixingRule(10); // Electrolyte CPA mixing rule

// Run flash calculation
ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();

// Get activity coefficients
int aq = system.getPhaseNumberOfPhase("aqueous");
int naIdx = system.getPhase(aq).getComponent("Na+").getComponentNumber();
int clIdx = system.getPhase(aq).getComponent("Cl-").getComponentNumber();
int waterIdx = system.getPhase(aq).getComponent("water").getComponentNumber();

double gammaNa = system.getPhase(aq).getActivityCoefficient(naIdx, waterIdx);
double gammaCl = system.getPhase(aq).getActivityCoefficient(clIdx, waterIdx);
double meanGamma = Math.sqrt(gammaNa * gammaCl); // Mean activity coefficient

double phi = system.getPhase(aq).getOsmoticCoefficientOfWater();
```

## Mixed Solvent Systems

The model supports mixed solvent systems including:

- Water + MEG (monoethylene glycol)
- Water + TEG (triethylene glycol; initial parameter estimates)
- Water + Methanol
- Water + MDEA (methyldiethanolamine)

Separate Wij parameters are available for each solvent system.

For calculated cation-glycol pairs, `TEG` and the mixing-rule alias
`triethylene glycol` use `furstParamsCPA_TEG`; `MEG` and `ethylene glycol`
use `furstParamsCPA_MEG`. Each set uses indices `[2]`/`[3]` for the
monovalent slope/intercept and `[6]`/`[7]` for divalent cations. The TEG
parameters are initial estimates based on water parameters and have **not
been fitted to experimental TEG-water-electrolyte data**.

The correction in [issue #3846](https://github.com/equinor/neqsim/issues/3846)
removes an earlier MEG fallback that shadowed the TEG-specific branch. With
the default parameters and the Na+ Stokes diameter of 5.68, the calculated
Na+-TEG reference parameter is now `0.000160864`, instead of the MEG value
`0.0003394`. TEG-containing calculations using the shared Furst short-range
mixing rule can therefore change. Explicitly fitted pair parameters retain
precedence, and the existing temperature-dependent coefficients are unchanged.
This corrects parameter selection; it does not validate the TEG estimates
against experimental data.

## Gas-Ion Interaction Parameters

The electrolyte CPA model includes legacy gas-ion short-range interaction
parameters. They are model coefficients in m3/mol, not measured Setschenow
coefficients, and the original generic parameter provenance has not been
independently reconstructed. Gas-ion behavior therefore requires a
source-specific check rather than relying on the generic labels alone.

### Setschenow Equation

$$\log\left(\frac{S_0}{S}\right) = k_s \cdot c_{salt}$$

Where:
- $S_0$ = gas solubility in pure water
- $S$ = gas solubility in salt solution
- $k_s$ = Setschenow (salting-out) coefficient (L/mol)
- $c_{salt}$ = salt concentration (mol/L)

The default CO2/K+ coefficient in `SystemElectrolyteCPAstatoil` reproduces the Onda et al. (1970) KCl ion-contribution
correlation at 298.15 K. The calibration, coefficient units, override priority,
independent holdouts, and unqualified regions are documented in
[CO2–KCl interaction provenance](./co2_kcl_interaction_provenance.md).

For nitrogen in NaCl brine, `SystemElectrolyteCPAstatoil` uses an effective
N2/Na+ coefficient of −7.355 × 10⁻⁵ m³/mol with the N2/Cl− coefficient fixed
at 1.05 × 10⁻⁴ m³/mol. NaCl measurements determine the combined salt effect.
The fit uses Morrison and Billett’s 303.15 K result at 101.325 kPa and
1 mol NaCl/kg water. Their base-10 salt coefficient is 0.121 kg/mol, equivalent
to a brine-to-water dissolved-nitrogen molality ratio of 0.757 at equal nitrogen
fugacity. See [IUPAC Solubility Data Series, vol. 10, p. 69](https://srdata.nist.gov/solubility/IUPAC/SDS-10/SDS-10.pdf#page=114).

The high-pressure regression checks separate measurements at 323 K, 61–62 bar
and 1.0 and 2.5 mol NaCl/kg water. The constant coefficient has limited
temperature coverage. Its transfer to other sodium salts has not been qualified.
Explicit pair fits and user-set nitrogen gas–ion coefficients retain precedence.
See [Chen and Trusler (2024), Table 9](https://doi.org/10.1016/j.ces.2024.120038).

### Methane and CO2 in produced water

**Check the magnitude before using this model for a gas inventory.** The default
`SystemElectrolyteCPAstatoil` parameters have no verified fit to methane and CO2 solubility
for the mixed-gas NaCl case below. A decreasing dissolved mole fraction alone does not establish
accuracy. The nitrogen and CO2–KCl checks above do not validate this different gas and salt basis.

[Produced-water notebook, Part D](https://github.com/EvenSol/NeqSim-Colab/blob/70566ecf7cb8a3062121d5b0b5db6eaad0b2142a/notebooks/process/producedwatertreatment.ipynb)
gives a reproducible screening example. At 343.15 K and 60 bara, mix one mole of gas
(87% methane, 3.5% CO2, 9.5% ethane by mole) with one mole of brine. Use
`ProducedWaterFluidBuilder.createFromTDS` only for the water, Na+ and Cl- amounts.
Add those components and the gas to a fresh electrolyte CPA system, enable multiphase
checking and flash with mixing rule 10 **without** chemical reactions. Check each ion
balance before comparing phase compositions.

| Component | Fresh-water x/y | x/y at 250 g/L | Fraction retained | Apparent slope (kg/mol) |
|---|---:|---:|---:|---:|
| Methane | 0.000858 | 0.000571 | 0.666 | 0.0406 |
| CO2 | 0.01085 | 0.00792 | 0.730 | 0.0302 |

Here x/y is aqueous mole fraction divided by gas mole fraction. Fit the base-10 logarithm
of the fresh-to-brine x/y ratio against aqueous NaCl molality (mol/kg water), using a free
intercept and the six recipe concentrations 35, 70, 100, 150, 200 and 250 g/L. These
slopes use a different concentration basis from the mol/L equation above. The ratios
describe partitioning in a finite gas charge, not an experiment at fixed gas fugacity.

These [core results](https://github.com/equinor/neqsim/commit/bd9b7d8cc00a91dc0035bb7b83d46a8ed56ef4d6)
are model outputs. Compare with independent data at matched temperature, pressure,
composition and salt basis before estimating degassing emissions. Track
[methane qualification](https://github.com/equinor/neqsim/issues/5831) separately from
[reactive flash ion balance](https://github.com/EvenSol/NeqSim-Colab/issues/342).
Omitting reactions also omits aqueous CO2 speciation and cannot validate pH.

### Light gases in NaCl brine

The electrolyte model uses pure-component relative permittivities in its solvent mixing rule.
The standard component table supplies shared neutral components in both database modes.
When reading CSV files outside NeqSim, use `COMP.csv` for matching neutral names.
The raw extended table retains legacy water-polynomial entries for these six names.
Hydrogen, para-hydrogen and ortho-hydrogen use a constant liquid reference of 1.228
(H₂ at 20.4 K). Argon and helium use rounded normal-boiling liquid references of 1.50
and 1.05. Isobutane uses the same nonpolar model value of 2.0 as its database alias
and n-butane. These constants approximate the pure-component contribution in the
electrolyte EOS. Pure-fluid permittivity depends on temperature and density.
[Hydrogen reference, NBS Circular 514, p. 1](https://nvlpubs.nist.gov/nistpubs/Legacy/circ/nbscircular514.pdf#page=9) ·
[Argon and helium references, Table 3.3](https://publikationen.bibliothek.kit.edu/1000082999/13655758#page=33)

The default effective sodium coefficients below apply to `SystemElectrolyteCPAstatoil`.
Each fit holds the existing gas–chloride coefficient fixed. Neutral NaCl experiments
constrain the combined interaction. The regression compares flashed gas solubilities
per unit gas fugacity and uses the final aqueous NaCl molality. Hydrogen spin isomers
use the normal-hydrogen gas–ion parameters as an approximation.

| Gas | Sodium coefficient (m³/mol) | T (K) | NaCl (mol/kg water) | Measured salt coefficient (kg/mol) | Dissolved-gas basis |
|---|---:|---:|---:|---:|---|
| H₂ | −1.11276 × 10⁻⁴ | 303.15 | 1 | 0.092 | Molality |
| He | 1.5883 × 10⁻⁵ | 298.15 | 1 | 0.081 | Molality |
| O₂ | −4.6513 × 10⁻⁵ | 298.15 | 0.64 | 0.139 | Per solution volume (Ostwald) |
| Ar | 6.7027 × 10⁻⁵ | 303.15 | 1.0337 | 0.129 | Per solution volume (Bunsen) |

The measured coefficient is $\log_{10}(S_0/S)/m$, where $S_0$ and $S$ denote
fresh-water and brine solubilities at equal gas fugacity and $m$ is NaCl molality.
Measurements are at 101.325 kPa.
[H₂, Morrison and Billett](https://srdata.nist.gov/solubility/IUPAC/SDS-5-6/SDS-5-6.pdf#page=85) ·
[He, Morrison and Johnstone, p. 30](https://iupac.github.io/SolubilityDataSeries/volumes/SDS-1.pdf#page=48) ·
[O₂, Eucken and Hertzberg, p. 142](https://srdata.nist.gov/solubility/IUPAC/SDS-7/SDS-7.pdf#page=159) ·
[Ar, Clever and Holland, p. 49](https://iupac.github.io/SolubilityDataSeries/volumes/SDS-4.pdf#page=66)

The O₂ result at 1.53 mol/kg and 298.15 K is 0.1435 kg/mol (measured 0.141).
For Ar at 2.1119 mol/kg and 303.15 K the result is 0.1308 kg/mol (measured 0.126).
The H₂ salt-response fit has limited temperature coverage. At 322.55 K it gives
0.099 kg/mol (measured 0.082). Absolute H₂ solubility in concentrated brine also
remains low. At 323.15 K, 120.1 bar and 2.5 mol/kg, the model gives 0.0264 mol H₂/kg
water against 0.0611 measured. Applications that need absolute H₂ inventories at
reservoir pressure require separate qualification of H₂–water equilibrium.
[ELEGANCY measurements, Table 1](https://www.sintef.no/globalassets/project/elegancy/deliverables/elegancy_d2.1.6_h2-solubility-in-brine_v2.pdf#page=10)

During multiphase e-CPA hydrate calculations with ions, the initial two-phase flash
uses successive substitution to keep ions out of the vapour. The subsequent multiphase
refinement checks the full salt inventory. For the regression mixture with 1 mol% each
of isobutane and n-butane at 100 bar, the computed onset temperatures are 294.165 K
in fresh water, 292.738 K with 3.5 wt% NaCl and 289.578 K with 10 wt% NaCl.
These are numerical regression values for the specified synthetic feed.

**Usage Example - Methane Solubility with Salt:**
```java
SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 50.0);
fluid.addComponent("methane", 0.1);
fluid.addComponent("water", 10.0);
fluid.addComponent("Na+", 0.5);
fluid.addComponent("Cl-", 0.5);
fluid.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Methane solubility decreases with salt (salting-out effect)
double ch4InAqueous = fluid.getPhase(PhaseType.AQUEOUS).getComponent("methane").getx();
```

## Organic Inhibitor-Ion Interaction Parameters

### Hu-Lee-Sum Correlation for Hydrate Inhibition

For hydrate equilibrium calculations with combined salt + organic inhibitor systems, the Hu-Lee-Sum universal correlation (AIChE Journal 2017, 2018) states that water activity effects should be **additive**:

$$\ln(a_w^{combined}) = \ln(a_w^{salt}) + \ln(a_w^{OI})$$

This is critical for accurate hydrate inhibitor dosing calculations when both thermodynamic inhibitors (MEG, methanol) and formation water salts are present.

### OI-Ion Interaction Parameters

Without explicit organic inhibitor-ion (OI-ion) parameters, the combined effect may not be additive. The following parameters ensure correct additive behavior:

| Inhibitor | W_MeOH-cation | W_MeOH-anion | Purpose |
|-----------|---------------|--------------|---------|
| Methanol | 1.5e-4 | 1.5e-4 | Ensures MEG+salt gives more inhibition |
| MEG | 0.0 | 0.0 | Default calculation works correctly |
| Ethanol | 1.3e-4 | 1.3e-4 | Interpolated value |

### Validation Results

| System | Hydrate T (°C) | Validation |
|--------|---------------|------------|
| Pure gas + water | +20.0 | Baseline |
| With NaCl only | +10.8 | ✅ Salt inhibition |
| With MEG only | -2.3 | ✅ MEG inhibition |
| With methanol only | -4.6 | ✅ Methanol inhibition |
| MEG + NaCl | -18.9 | ✅ ~16°C additional depression |
| Methanol + NaCl | -5.4 | ✅ ~0.8°C additional depression |

**Example - Combined Inhibitor Hydrate Calculation:**
```java
SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 100.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("water", 0.12);
fluid.addComponent("methanol", 0.03);
fluid.addComponent("Na+", 0.01);
fluid.addComponent("Cl-", 0.01);
fluid.setMixingRule(10);
fluid.setHydrateCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.hydrateFormationTemperature();

// Combined effect is additive per Hu-Lee-Sum correlation
System.out.println("Hydrate T: " + fluid.getTemperature("C") + " °C");
```

### Component conservation in hydrate-temperature calculations

Non-reactive brines retain the supplied molecular and ionic inventories. The
multiphase solver temporarily uses a normalized, ion-free molecular feed for
phase discovery. Stripped ions are excluded from its phase-fraction equations;
their very small fugacity coefficients must not enter the molecular Newton
matrix. Restoring the ions transforms both phase fractions and aqueous
composition back to the full feed basis. Charge balance alone does not establish
component conservation.

The final ionic gas/aqueous refinement compares Gibbs energies only when the
reference state conserves the feed. A converged, normalized, conservative
candidate must not be rejected because a state with a different inventory has
a lower extensive Gibbs energy.

At every fluid evaluation, the hydrate-temperature operation checks phase and
composition normalization, each component's recovered inventory against the
input, and aqueous ion confinement. An invalid non-reactive electrolyte state
raises `IllegalStateException` with the failed diagnostic instead of returning
a hydrate temperature. The caller's multiphase-check setting is restored on
success and failure. Reactive calculations retain their existing species and
element-balance handling.

Regression coverage includes CO2 with NaCl–CaCl2 and NaCl–KCl mixtures on a
1 kg water / 10 mol CO2 basis, nearby pressures and salt concentrations, and
equivalent salt-addition orders and repeated calculations. These are numerical
conservation checks, not experimental qualification of mixed-salt hydrate
temperatures.

For the CO2/water/explicit-ion subset, including brines with MEG,
hydrate-temperature calculations also compare independently initialized vapour and liquid CO2 trials with a conserved
aqueous feed. The constrained solver keeps ions in water, checks molecular
fugacity equality for both gas/aqueous and liquid-CO2/aqueous splits, and accepts
a single aqueous phase only after CO2 stability testing. This addresses the
phase-state failures in [issue #3584](https://github.com/equinor/neqsim/issues/3584).
The hydrate-temperature calculation includes MEG in the molecular fugacity and
material balances for this brine subset. The generic `TPflash()` API continues
to use the ordinary fluid solver.

Use the operation's `getDiagnostics()` snapshot to distinguish a numerically
converged finite-inventory result from a saturated CO2 boundary. The
[hydrate phase-state guide](../thermodynamicoperations/hydrate_flash_operations#co2brine-phase-state-diagnostics)
documents the public API and the separate saturated/undersaturated experimental
assessment. The selected public data give maximum absolute temperature errors
of 1.12 K for saturated systems and 4.10 K for undersaturated systems, so this
numerical correction does not establish full-range experimental accuracy or
high-pressure drilling-fluid applicability.

## Known Limitations

1. **Divalent anions (SO₄²⁻)**: Higher errors for 1:2 electrolytes like Na₂SO₄ (~20%)
2. **High concentrations**: Accuracy decreases above ~2 mol/kg for some salts
3. **VOLUME_AVERAGE/LOOYENGA mixing rules**: Critical volumes approximate solvent volumes; validate against mixture data
4. **Temperature range**: Parameters fitted at 25°C, extrapolation accuracy may vary

## Comparison: CPA vs Electrolyte CPA

| Feature | SystemSrkCPAstatoil | SystemElectrolyteCPAstatoil |
|---------|---------------------|------------------------------|
| **Use Case** | Non-ionic associating systems | Aqueous electrolyte solutions |
| **Electrostatics** | None | MSA + Born solvation |
| **Ions** | Not supported | Na+, K+, Ca++, Mg++, Cl-, etc. |
| **Mixing Rule** | 10 (recommended) | 10 (required) |
| **Chemical Reactions** | Optional | Recommended (pH, speciation) |
| **Phase Class** | `PhaseSrkCPAs` | `PhaseElectrolyteCPAstatoil` |

## Quick Start Examples

### Simple NaCl Solution

```java
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
system.addComponent("water", 55.5);
system.addComponent("Na+", 0.5);
system.addComponent("Cl-", 0.5);
system.createDatabase(true);
system.setMixingRule(10);
system.init(0);
system.init(1);

// Get mean activity coefficient
double gammaMean = system.getPhase(0).getMeanIonicActivityCoefficient("Na+", "Cl-");
```

### With Chemical Reactions (pH Calculation)

```java
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
system.addComponent("water", 55.5);
system.addComponent("CO2", 0.01);
system.addComponent("Na+", 0.1);
system.addComponent("Cl-", 0.1);
system.chemicalReactionInit();  // Enable pH and speciation
system.createDatabase(true);
system.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();

// Access aqueous phase
int aq = system.getPhaseNumberOfPhase("aqueous");
double pH = -Math.log10(system.getPhase(aq).getComponent("H3O+").getx() * 55.5);
```

### Closed brine with optional monoethylene glycol (MEG)

Use `ClosedCalciteBrine` for a single liquid at $25\,^\circ\mathrm{C}$ and $1\,\mathrm{bar}$
with no gas exchange. Specify neutral salt, dissolved carbon dioxide and initial solid
inventories in $\mathrm{mol/kg}$ of **initial water**. The MEG input is
$m_{\mathrm{MEG}}/(m_{\mathrm{MEG}}+m_{\mathrm{water}})$ by mass, excluding salts.
The calculation keeps MEG in the liquid instead of using the legacy scale check's water substitution.

```java
import java.util.EnumMap;
import neqsim.thermodynamicoperations.flashops.saturationops.ClosedCalciteBrine;
import neqsim.thermodynamicoperations.flashops.saturationops.ClosedCalciteBrine.Salt;

EnumMap<Salt, Double> extra = new EnumMap<>(Salt.class);
extra.put(Salt.POTASSIUM_CHLORIDE, 0.01);
extra.put(Salt.MAGNESIUM_CHLORIDE, 0.01);
extra.put(Salt.BARIUM_CHLORIDE, 1e-5);
extra.put(Salt.STRONTIUM_CHLORIDE, 5e-4);
extra.put(Salt.SODIUM_SULFATE, 0.01);
// Sodium chloride, calcium chloride, sodium bicarbonate, dissolved CO2, solid calcite, MEG, extra salts
ClosedCalciteBrine brine = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 0.30, extra);
double initialPH = brine.getInitialPH();
double precipitated = brine.getNetCalciteMoles(); // negative for dissolution
double bariteSI = brine.getFinalSaturationIndices().get("BaSO4");
```

`getInitialSaturationIndices()` and `getFinalSaturationIndices()` report
$\mathrm{SI}=\log_{10}(\mathrm{IAP}/K_{\mathrm{sp}})$ before and after **calcite only**
equilibrates. Positive values indicate supersaturation. Absent ion pairs are omitted.
The keys identify calcite (`CaCO3`), barite (`BaSO4`), celestite (`SrSO4`),
gypsum (`CaSO4_G`, includes $a_w^2$) and anhydrite (`CaSO4_A`).
Sulfates do not compete for dissolved ions in this default screen. To enable competition,
pass `true` as the last argument:

```java
ClosedCalciteBrine coupled = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 0.30, extra, true);
double bariteMoles = coupled.getFinalMineralMoles().get("BaSO4");
```

The coupled mode starts without sulfate solids. It adjusts each mineral inventory by
bisection, solving the liquid reactions after every transfer. Gypsum removes two water
molecules per formula unit. Newly formed solids may redissolve as other minerals remove
calcium or sulfate. The solver checks all enabled minerals against the same final liquid:
$|\mathrm{SI}|\le 10^{-7}$ for solids present and $\mathrm{SI}\le 10^{-7}$ otherwise.
It throws if convergence fails within 60 sweeps. `getFinalSolidMoles()` still reports
calcite alone; `getFinalMineralMoles()` reports each enabled mineral in moles per initial
kilogram of water. These are equilibrium inventories, not deposition rates.
Positive calcium chloride, bicarbonate and dissolved carbon dioxide are required.

Mixed-solvent results are exploratory: native carbonate chemistry and mineral constants
have not been calibrated here against mixed-solvent measurements. The model's water-based
$\mathrm{pH}$ is not a calibrated mixed-solvent electrode reading. Relevant experiments:
[calcite and carbonate chemistry](https://doi.org/10.2118/121562-PA) and
[calcium sulfate phase stability](https://doi.org/10.2118/130697-MS).

### Molality carbonate chemistry and calcite screening

For water-solvent brines with the water and carbonate reaction set, select
`setUseMolalCarbonateChemistry(true)` before `chemicalReactionInit()`.
It uses the existing PHREEQC-derived `REACTIONDATAPITZER.csv` rows for water
autoprotolysis and the two carbonate dissociations, with the eCPA activity
coefficients. The option selects these three reaction rows. Use the default
reaction data for other chemistries such as sulfide and amine speciation. The
option also reports `getpH()`, `getpH("activity")` and `getpH("molality")` on
the reaction's molality standard state in the aqueous phase.

```java
SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(323.15, 44.0);
fluid.setUseMolalCarbonateChemistry(true);
fluid.addComponent("water", 55.508);
fluid.addComponent("Na+", 1.0);
fluid.addComponent("Cl-", 1.01);
fluid.addComponent("Ca++", 0.020);
fluid.addComponent("HCO3-", 0.030);
fluid.addComponent("CO2", 2.0);
fluid.addComponent("methane", 20.0);
fluid.chemicalReactionInit();
fluid.createDatabase(true);
fluid.setMixingRule(10);
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();
double inletEnthalpy = fluid.getEnthalpy();
fluid.setPressure(3.0);
ops.PHflash(inletEnthalpy);
fluid.initProperties();
double pH = fluid.getpH();
double calciteSR = ops.getRelativeScalePotential("CaCO3");
```

For carbonate brines with the molality option enabled, TP and PH flashes couple
reaction-adjusted species inventories to phase equilibrium. The coupled path
requires a dissolved ion outside the carbonate reactions, such as sodium or
chloride. Salt-free CO₂–water feeds use the established electrolyte CPA flash.
The molality regression checks Na, Cl, Ca, methane,
reactive C/H/O, and aqueous charge through the pressure drop with additional
phase stability analysis both enabled and disabled.

| Pressure, bara | NeqSim temperature, °C | NeqSim pH | PHREEQC pH | NeqSim calcite SR | PHREEQC calcite SR |
|---:|---:|---:|---:|---:|---:|
| 44 | 50.00 | 5.98 | 5.71 | 1.89 | 1.22 |
| 15 | 47.35 | 6.38 | 6.12 | 4.70 | 2.92 |
| 3 | 42.20 | 7.04 | 6.78 | 18.95 | 11.70 |

The comparison uses PHREEQC 3.7.3 with its
[`pitzer.dat`](https://github.com/phreeqc-dev/iphreeqc/blob/v3.7.3/database/pitzer.dat)
database. Each reference is an aqueous speciation calculation at the NeqSim
temperature and pressure, with charge-balanced pH, the same strong-ion totals
per kg of aqueous water, and dissolved inorganic carbon of 0.079908, 0.050171,
and 0.034770 mol/kg, respectively. The comparison qualifies the saturation
classification on this case and gives the model spread in pH and saturation
ratio. It is an aqueous speciation comparison at fixed states, with the gas
partition and PH path supplied by NeqSim. The demonstrated envelope covers
these synthetic carbonate states.

### Gas over produced NaCl water with standard reactions

With multiphase checking enabled, a gas–aqueous split containing water,
NaCl, methane and CO₂, optionally with ethane, propane or nitrogen, uses the coupled inventory
during phase refinement. The final chemical solve retains the standard
mole-fraction reaction data and pH convention. The same rule applies to
`ProducedWaterFluidBuilder.addGasToWater` and a directly assembled feed.
It excludes additional salts, H₂S, amines, other solvents and hydrate checks.

For example, at 343.15 K and 60 bara the builder creates about 0.02904 mol
of each salt ion per mole of 100 000 mg/L TDS brine. With 87% methane,
3.5% CO₂ and 9.5% ethane by mole, the regression checks gas/brine mole
ratios of 0.05 and 1.0 and repeats both with nitrogen or propane in place of ethane.
A separate five-gas regression at 333.15 K and 80 bara includes all three
light hydrocarbons, nitrogen and CO₂ with 1.25 kg/s of water. It checks that
each of the 0.025 mol/s Na⁺ and Cl⁻ feeds stays in the aqueous phase across
two flashes. This scope requires a gas and an aqueous phase. It does not
qualify a condensate phase, divalent salts or a change of pH basis.
Compare the aqueous amount of each ion with its
pre-flash amount. The gas should contain only numerical traces of either
ion. Check inorganic carbon by summing CO₂, bicarbonate and carbonate
across both phases. The balance test does not validate pH against measurements.

### Reactive gas, oil and chloride brine with MEG

For a hydrocarbon feed containing CO₂, water, MEG and chloride, a multiphase
`TPflash()` or `reactiveTPflash()` on a chemically initialized
`SystemElectrolyteCPAstatoil` solves on a copy. Acceptance requires an aqueous
phase, consistent phase amounts and fractions, conservation of mass, elements
and spectator species, aqueous electroneutrality, small reaction residuals and
equal neutral-component fugacities across the active phases. A failed check
raises `IllegalStateException` and preserves the input for diagnosis or retry.

The [reactive separator example](https://github.com/equinor/neqsim/issues/5450)
exceeds these limits at 100 bara and 35 °C. Changing the alkalinity input from
NaOH to bicarbonate with the matching CO₂ adjustment also gives a rejected
endpoint. Withhold outlet rates, pH and scale predictions for a rejected stage.
The regression at 30 and 5 bara uses independently conserved oil and 10% aqueous
carry-under from nonreactive reference splits.

### Explicit aqueous concentration bases

Choose an explicit basis when reporting gas solubility, salt concentration or
charge balance. The additive methods on `ComponentInterface` are available to
Java and Python/JPype callers:

| Method on the aqueous component | Numerator | Denominator |
| --- | --- | --- |
| `getMolalityPerKgWater(aqueous)` | Species moles in the supplied phase | Water mass in that phase, kg |
| `getMolesPerKgSolution(aqueous)` | Species moles in the supplied phase | Total phase mass, kg |
| `getMolarity(aqueous)` | Species moles | Phase volume, L; requires a current initialized phase volume |
| Legacy `getMolality(aqueous)` | Model dependent | eCPA inherits the solution-mass basis; Pitzer uses water and Deshmukh-Mather uses its model solvent mass |

The explicit mass-basis getters use current component inventories and require no
density or physical-property initialization. Water evaporated into a gas phase
does not remain in the aqueous denominator. MEG, alcohol, amines, salts and
dissolved gases contribute to solution mass, but not to water mass. For an
analytical 1 kg water + 3 mol NaCl inventory, the solution-basis concentration
is about 0.8508 times the water-basis value before adding any dissolved gas.

For example, after a successful flash:

```java
PhaseInterface aqueous = fluid.getPhase("aqueous");
double dissolvedCo2MolPerKgWater = aqueous.getComponent("CO2").getMolalityPerKgWater(aqueous);
double dissolvedCo2MolPerKgSolution = aqueous.getComponent("CO2").getMolesPerKgSolution(aqueous);
```

The same methods can be called on the Java objects from Python/JPype. Both
methods read the component with the receiver's name in the supplied phase,
including a cloned phase. Missing components or missing water raise
`IllegalArgumentException` for the water-basis getter. The solution-basis getter
requires the named component but also works in water-free phases. A zero/nonfinite
denominator or invalid inventory raises `IllegalStateException`. A registered
species with zero moles returns zero when the denominator is defined.

Two phase methods report ion inventories across models. Use
`aqueous.getIonicStrengthPerKgWater()` for half the sum of ion molalities
weighted by squared charge and `aqueous.getChargeResidualPerKgWater()`
for the signed charge sum. Both use the water remaining in that phase.
For 1 mol NaCl and 0.25 mol CaCl2 in 0.5 kg water, complete dissociation
gives 3.5 mol/kg water ionic strength and zero net charge. In reactive
calculations the methods use actual species after speciation. The phase
boundary check uses the signed residual of the aqueous phase with the
largest absolute imbalance. Opposite imbalances cannot cancel across phases.

Pitzer and Desmukh–Mather retain their native solvent definitions for
activity calculations. For a Pitzer neutral solute at zero mole fraction,
the limiting molality-to-mole-fraction ratio is total phase moles divided
by kilograms of water. This preserves continuity with trace loading and
does not supply any missing Henry or salt interaction parameters.

`CO2` means molecular dissolved CO2. Total inorganic carbon requires an explicit
sum including `HCO3-`, `CO3--` and any additional carbon-bearing species in the
chosen reaction model. A water-basis concentration by itself is not an activity
or a pH convention. The legacy method and all internal Pitzer/Deshmukh-Mather
activity and reaction uses remain unchanged. These semantics are covered by
`ComponentConcentrationBasisTest`, including equilibrated water transfer,
mixed NaCl/CaCl2/MEG inventories, reactive CO2 and model-specific legacy dispatch.

### In-situ pH — `getpH()` and the acid-gas fallback

The recommended way to read the aqueous pH is `getpH()` on the aqueous phase (or
`SystemInterface.getpH()`, which delegates to it). It supports several scales:

| Method | Definition | Notes |
|--------|-----------|-------|
| `getpH()` / `getpH("activity")` | `-log10(a_H3O+)` | electrolyte CPA with the default reaction data uses mole-fraction activity, which is 1.74 above the molal pH. The molality carbonate option, `SystemElectrolyteCPAMM` and `SystemPitzer` return the molal pH |
| `getpH("molality")` | `-log10(γ_m · m_H3O+)` | IUPAC standard (mol H₃O⁺ / kg water) |
| `getpH("molarity")` | `-log10(γ_c · c_H3O+)` | mol/L solution, with `γ_c` approximated by `γ_m` |
| `getpH("acidgas")` | carbonic/hydrosulfuric acid dissociation estimate | screening in-situ pH from dissolved CO₂/H₂S |

`getActivityCoefficient(i, "molality")` returns `γ_m = γ_x · x_water` for ions and dissolved gases. It approaches 1 at
infinite dilution and agrees with `getMolalMeanIonicActivity`. In `SystemPitzer` the coefficients are molal already, so
only `"molefraction"` converts them. NeqSim 3.32.0 and earlier divided the molal coefficient by a further 55.51, which
made `getpH("molality")` 1.74 too high, and `SystemPitzer.getpH()` was too high by about the same amount.

The molal pH is only as good as the reaction data. With the default data, CO₂-saturated water at 25 °C and 1 bara gives
3.09 instead of about 3.9 (see [the reaction audit](reaction_model_audit.md)); use `setUseMolalCarbonateChemistry(true)`
for carbonate brines.

**Acid-gas fallback (no `chemicalReactionInit()` required).** The rigorous
`activity`/`molality`/`molarity` scales need explicit `H3O+` species, which only
exist after `chemicalReactionInit()` has solved the water/carbonic dissociation
equilibria. If those reactions were **not** initialised (or the electrolyte
solver is numerically unstable and yields no/NaN `H3O+`, e.g. at low pressure),
`getpH()` now falls back to an acid-gas dissociation estimate whenever the
aqueous phase contains water together with dissolved CO₂ and/or H₂S — instead of
silently returning a flat, unphysical `7.0`.

The fallback uses the first-dissociation equilibria of carbonic and
hydrosulfuric acid and an electroneutrality balance dominated by the conjugate
bases (HCO₃⁻, HS⁻):

$$[\mathrm{H}^+] = \sqrt{K_1^{\mathrm{CO_2}}\,C_{\mathrm{CO_2}} + K_1^{\mathrm{H_2S}}\,C_{\mathrm{H_2S}} + K_w}, \qquad \mathrm{pH} = -\log_{10}[\mathrm{H}^+]$$

where $C_i$ are aqueous molar concentrations (mol/L) obtained from the aqueous
phase density and molar mass. The constants are temperature-dependent:
$K_1^{\mathrm{CO_2}}$ from Plummer &amp; Busenberg (1982), $K_1^{\mathrm{H_2S}}$
from a van't Hoff fit anchored at pK₁ = 7.05 (25 °C), and $K_w$ from a van't Hoff
fit anchored at 1.0×10⁻¹⁴ (25 °C). For CO₂-saturated water at ambient conditions
this reproduces the textbook value **pH ≈ 3.9**; acid-gas-free water returns
≈ 7.0.

```java
// Plain electrolyte fluid — NO chemicalReactionInit(), excess CO2 over water
SystemInterface system = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
system.addComponent("CO2", 5.0);
system.addComponent("water", 10.0);
system.createDatabase(true);
system.setMixingRule(10);
system.setMultiPhaseCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();
system.initProperties();

double pH = system.getpH();   // ≈ 3.9 for CO2-saturated water (acidic)
```

> **Screening scope.** The acid-gas fallback ignores alkalinity from other ions
> (bicarbonate buffering, dissolved salts) and the second dissociation steps. It
> is intended for acid-gas corrosion screening (e.g. NORSOK M-506), not for
> buffered-brine speciation. For a fully rigorous speciated pH in a buffered
> brine, run `chemicalReactionInit()` so explicit `H3O+`/`HCO3-`/`OH-` species
> are solved. For corrosion work that must always return a finite, source-tagged
> value, see `neqsim.process.corrosion.RobustAqueousPH`.

### Gas-Liquid Equilibrium with Electrolytes

```java
SystemInterface system = new SystemElectrolyteCPAstatoil(323.15, 50.0);
system.addComponent("methane", 10.0);
system.addComponent("water", 100.0);
system.addComponent("MEG", 20.0);
system.addComponent("Na+", 1.0);
system.addComponent("Cl-", 1.0);
system.createDatabase(true);
system.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(system);
ops.TPflash();

// Check phase compositions
for (int i = 0; i < system.getNumberOfPhases(); i++) {
    System.out.println("Phase " + i + ": " + system.getPhase(i).getType());
}
```

## References

1. Solbraa, E. (2002). "Measurement and Modelling of Absorption of Carbon Dioxide into Methyldiethanolamine Solutions at High Pressures." PhD Thesis, Norwegian University of Science and Technology.

2. Fürst, W., & Renon, H. (1993). "Representation of excess properties of electrolyte solutions using a new equation of state." AIChE Journal, 39(2), 335-343.

3. Robinson, R.A., & Stokes, R.H. (1965). "Electrolyte Solutions." 2nd Edition, Butterworths, London.

4. Kontogeorgis, G.M., & Folas, G.K. (2010). "Thermodynamic Models for Industrial Applications." Wiley.

5. Michelsen, M.L., & Mollerup, J.M. (2007). "Thermodynamic Models: Fundamentals & Computational Aspects." Tie-Line Publications.

6. Hu, Y., Lee, B.R., Sum, A.K. (2017). "Universal correlation for gas hydrates suppression temperature of inhibited systems: I. Single salts." *AIChE Journal*, 63(11), 5111-5124. DOI: 10.1002/aic.15868

7. Hu, Y., Lee, B.R., Sum, A.K. (2018). "Universal correlation for gas hydrates suppression temperature of inhibited systems: II. Mixed salts and structure type." *AIChE Journal*, 64(6), 2240-2250. DOI: 10.1002/aic.16generalized

## Parameter History

| Date | Change | Impact |
|------|--------|--------|
| 2002 | Initial parameters from Solbraa thesis | Baseline model |
| 2024 | Refitted monovalent parameters to Robinson & Stokes | γ± error: 2.8% |
| Dec 2024 | Refitted divalent cation parameters [6-9] | CaCl₂: 16%→7%, MgCl₂: 22%→10% |
| Dec 2024 | Updated chemical equilibrium solver | Improved pH accuracy |
| Dec 2024 | Added gas-ion parameters for C2-C5+, N₂, H₂S, H₂ | Gas-specific qualification required |
| Feb 2026 | Added OI-ion parameters for Hu-Lee-Sum compliance | Additive hydrate inhibition with combined inhibitors |
| Jul 2026 | `getpH()` acid-gas dissociation fallback | Acidic in-situ pH for CO₂/H₂S water without `chemicalReactionInit()`; no more silent 7.0 |

## Source Code References

### System Classes
- `SystemElectrolyteCPAstatoil.java` - Main system class (Statoil implementation)
- `SystemElectrolyteCPA.java` - Generic electrolyte CPA system
- `SystemSrkCPAstatoil.java` - Non-electrolyte CPA (for comparison)

### Phase Classes
- `PhaseElectrolyteCPAstatoil.java` - Phase calculations (Statoil g-function)
- `PhaseElectrolyteCPA.java` - Base electrolyte CPA phase
- `PhaseModifiedFurstElectrolyteEos.java` - Fürst electrostatic contributions

### Component Classes
- `ComponentElectrolyteCPAstatoil.java` - Component properties
- `ComponentElectrolyteCPA.java` - Base electrolyte CPA component

### Mixing Rules
- `EosMixingRuleHandler.java` - Mixing rule selection and Wij calculations
- `CPAMixingRuleHandler.java` - CPA association mixing rules

### Parameters
- `FurstElectrolyteConstants.java` - Wij correlation parameters

### Tests
- `SystemElectrolyteCPATest.java` - Basic electrolyte CPA tests
- `ElectrolyteCPAThermodynamicConsistencyTest.java` - Thermodynamic consistency
- `ElectrolyteCPARobinsonValidationTest.java` - Validation against experimental data

---

*Last updated: December 27, 2024*
