---
title: "Bio-Processing Unit Operations"
description: "Comprehensive guide to NeqSim's bio-processing equipment including reactors, fermenters, solid-liquid separators, liquid-liquid extractors, evaporators, dryers, and crystallizers. Covers mathematical models, design equations, and simulation examples."
---

# Bio-Processing Unit Operations

NeqSim provides a suite of unit operations for modeling bio-processing and biorefinery flowsheets. These integrate with NeqSim's rigorous thermodynamic engine so that phase equilibria, energy balances, and physical properties are handled consistently across the entire process.

## Contents

- [Overview](#overview)
- [Reactors](#reactors)
  - [StoichiometricReaction](#stoichiometricreaction)
  - [StirredTankReactor (CSTR)](#stirredtankreactor-cstr)
  - [Fermenter](#fermenter)
  - [EnzymeTreatment](#enzymetreatment)
- [Solid-Liquid Separators](#solid-liquid-separators)
  - [SolidsSeparator (Base)](#solidsseparator)
  - [SolidsCentrifuge](#solidscentrifuge)
  - [RotaryVacuumFilter](#rotaryvacuumfilter)
  - [PressureFilter](#pressurefilter)
  - [ScrewPress](#screwpress)
- [Liquid-Liquid Extraction](#liquid-liquid-extraction)
  - [LiquidLiquidExtractor](#liquidliquidextractor)
- [Thermal Processing](#thermal-processing)
  - [MultiEffectEvaporator](#multieffectevaporator)
  - [Dryer](#dryer)
- [Crystallization](#crystallization)
  - [Crystallizer](#crystallizer)
- [Integration with ProcessSystem](#integration-with-processsystem)
- [Complete Biorefinery Example](#complete-biorefinery-example)
- [Bioenergy Classes](#bioenergy-classes)
  - [BioFeedstock](#biofeedstock)
  - [BioFeedstockPreparation](#biofeedstockpreparation)
  - [AnaerobicDigester](#anaerobicdigester)
  - [BiomassGasifier](#biomassgasifier)
  - [PyrolysisReactor](#pyrolysisreactor)
  - [BiogasUpgrader](#biogasupgrader)
  - [FermentationReactor](#fermentationreactor)
  - [SustainabilityMetrics](#sustainabilitymetrics)
- [Concept Evaluation](#concept-evaluation)
- [Pre-Built Biorefinery Modules](#pre-built-biorefinery-modules)
  - [BiogasToGridModule](#biogastoGridmodule)
  - [GasificationSynthesisModule](#gasificationsynthesismodule)
  - [WasteToEnergyCHPModule](#wastetoenergychpmodule)

---

## Overview

All bio-processing equipment follows the standard NeqSim pattern:

1. Create a thermodynamic system (`SystemSrkEos`, `SystemPrEos`, etc.)
2. Set up a feed `Stream`
3. Instantiate the equipment, connecting the feed stream
4. Configure operating parameters
5. Call `run()`, which clones the feed, applies the unit model, performs a thermodynamic flash, and populates outlet streams

### Class Hierarchy

```
ProcessEquipmentBaseClass
  +-- TwoPortEquipment (single inlet, single outlet)
  |     +-- StirredTankReactor
  |           +-- Fermenter
  |           +-- EnzymeTreatment
  +-- ProcessEquipmentBaseClass (multi-outlet)
        +-- SolidsSeparator
        |     +-- SolidsCentrifuge
        |     +-- RotaryVacuumFilter
        |     +-- PressureFilter
        |     +-- ScrewPress
        +-- LiquidLiquidExtractor
        +-- Crystallizer
        +-- MultiEffectEvaporator
        +-- Dryer
```

### Using Bio-Processing Components (COMP_EXT)

Bio-processing simulations typically require components such as sugars, organic acids, and sugar alcohols that are not in the default component database (COMP). NeqSim's **extended component database** (COMP_EXT) contains thousands of additional components including many bio-relevant species.

**Enable COMP_EXT before creating the fluid system:**

```java
import neqsim.util.database.NeqSimDataBase;

// Enable extended database
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 1.01325);
fluid.addComponent("glucose", 0.10);
fluid.addComponent("ethanol", 0.05);
fluid.addComponent("water", 0.85);
fluid.setMixingRule("classic");

// Reset when done (especially in tests)
NeqSimDataBase.useExtendedComponentDatabase(false);
```

**Available bio-processing components in COMP_EXT:**

| Category | Components |
|----------|------------|
| **Sugars** | glucose, fructose, sucrose, dl-Xylose, arabinose, mannose, galactose, cellobiose, maltose monohydrate |
| **Organic acids** | lactic acid, citric acid, succinic acid, gluconic acid, acetic acid, propionic acid, butyric acid, itaconic acid, levulinic acid, pyruvic acid, fumaric acid, malic acid |
| **Alcohols** | ethanol, methanol, 1-butanol, 2-butanol, glycerol, 2-methyl-1-propanol (isobutanol) |
| **Sugar alcohols** | d-sorbitol, xylitol, d-mannitol, erythritol |
| **Platform chemicals** | 5-hydroxymethylfurfural, 5-methylfurfural, furfural, vanillin, phenol |
| **Amino acids** | l-lysine, l-glutamic acid |
| **Other** | urea, ethylene glycol, 1,2-propanediol, acetone, 2,3-butanediol |

---

## Reactors

### StoichiometricReaction

**Package:** `neqsim.process.equipment.reactor`

A standalone reaction object that defines stoichiometry, a limiting reactant, and a fractional conversion. It is not process equipment itself but is added to a `StirredTankReactor` or its subclasses.

#### Mathematical Model

Given a general reaction:

$$
\nu_A A + \nu_B B \;\longrightarrow\; \nu_C C + \nu_D D
$$

where $\nu_i$ are stoichiometric coefficients (negative for reactants, positive for products), the limiting reactant $A$ has $n_{A,0}$ moles in the feed and fractional conversion $X$:

$$
n_{A,\text{reacted}} = n_{A,0} \cdot X
$$

The moles consumed or produced for each species $i$ are:

$$
\Delta n_i = n_{A,\text{reacted}} \cdot \frac{\nu_i}{|\nu_A|}
$$

After reaction, the system composition becomes:

$$
n_i = n_{i,0} + \Delta n_i
$$

#### API

| Method | Description |
|--------|-------------|
| `addReactant(name, coeff)` | Add reactant with positive coefficient (stored as negative internally) |
| `addProduct(name, coeff)` | Add product with positive coefficient |
| `setLimitingReactant(name)` | Designate limiting reactant |
| `setConversion(X)` | Set fractional conversion $X \in [0, 1]$ |
| `react(system)` | Apply reaction to a `SystemInterface`, returns moles consumed |

#### Example

```java
// Ethanol fermentation: C6H12O6 -> 2 C2H5OH + 2 CO2
StoichiometricReaction rxn = new StoichiometricReaction("EthanolFermentation");
rxn.addReactant("glucose", 1.0);
rxn.addProduct("ethanol", 2.0);
rxn.addProduct("CO2", 2.0);
rxn.setLimitingReactant("glucose");
rxn.setConversion(0.90);
```

---

### StirredTankReactor (CSTR)

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `TwoPortEquipment` (single inlet, single outlet)

Models a continuous stirred-tank reactor (or batch reactor). Reactions are applied sequentially to the cloned feed system, followed by a thermodynamic flash at specified outlet conditions.

#### Mathematical Model

**Reaction step** — Each `StoichiometricReaction` is applied in sequence using the $\Delta n_i$ formula above.

**Energy balance** — Two operating modes:

*Isothermal* (fixed temperature $T_\text{out}$):

After applying reactions, a TP-flash is performed at $(T_\text{out}, P_\text{out})$. The required heat duty is:

$$
\dot{Q} = H_\text{out} - H_\text{in} \qquad [\text{W}]
$$

where $H$ denotes stream enthalpy evaluated at init level 3.

*Adiabatic* ($\dot{Q} = 0$):

A PH-flash is performed at constant enthalpy $H_\text{in}$ and outlet pressure $P_\text{out}$. The outlet temperature is determined by the flash.

**Pressure:**

$$
P_\text{out} = \begin{cases} P_\text{set} & \text{if reactor pressure specified} \\ P_\text{in} - \Delta P & \text{otherwise} \end{cases}
$$

**Agitator power:**

$$
W_\text{agitator} = \left(\frac{P}{V}\right) \cdot V \qquad [\text{kW}]
$$

where $P/V$ is the specific power in kW/m$^3$ and $V$ is the vessel volume.

#### API

| Method | Description |
|--------|-------------|
| `addReaction(rxn)` | Add a `StoichiometricReaction` |
| `setReactorTemperature(T)` | Set outlet temperature [K] (enables isothermal mode) |
| `setReactorTemperature(T, unit)` | Set temperature with unit ("K", "C", "F") |
| `setReactorPressure(P)` | Set outlet pressure [bara] |
| `setVesselVolume(V)` | Set vessel volume [m$^3$] |
| `setResidenceTime(t, unit)` | Set residence time ("hr", "min", "s") |
| `setAgitatorPowerPerVolume(PV)` | Set agitator power [kW/m$^3$] |
| `setPressureDrop(dP)` | Set pressure drop [bar] |
| `setIsothermal(bool)` | Toggle isothermal/adiabatic mode |
| `getHeatDuty()` | Get heat duty [W] after run |
| `getHeatDuty(unit)` | Get heat duty in "W", "kW", or "MW" |
| `getAgitatorPower()` | Get total agitator power [kW] |

#### Simulation Example

```java
// Enable extended component database for bio-relevant components
NeqSimDataBase.useExtendedComponentDatabase(true);

// Create fluid system with bio-processing components from COMP_EXT
SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 1.01325);
fluid.addComponent("water", 0.80);
fluid.addComponent("glucose", 0.10);
fluid.addComponent("ethanol", 0.05);
fluid.addComponent("lactic acid", 0.05);
fluid.setMixingRule("classic");

// Feed stream
Stream feed = new Stream("Reactor Feed", fluid);
feed.setFlowRate(1000.0, "kg/hr");
feed.run();

// Create CSTR for lactic acid fermentation
StirredTankReactor cstr = new StirredTankReactor("CSTR-1", feed);
cstr.setReactorTemperature(273.15 + 37.0);  // 37 C, isothermal
cstr.setVesselVolume(20.0);                  // 20 m3
cstr.setResidenceTime(24.0, "hr");
cstr.setAgitatorPowerPerVolume(1.5);         // 1.5 kW/m3

// Define lactic acid fermentation: C6H12O6 -> 2 C3H6O3
StoichiometricReaction rxn = new StoichiometricReaction("LacticFermentation");
rxn.addReactant("glucose", 1.0);
rxn.addProduct("lactic acid", 2.0);
rxn.setLimitingReactant("glucose");
rxn.setConversion(0.90);
cstr.addReaction(rxn);

// Run
cstr.run();

// Results
System.out.println("Heat duty: " + cstr.getHeatDuty("kW") + " kW");
System.out.println("Agitator power: " + cstr.getAgitatorPower() + " kW");
System.out.println("Outlet T: " + (cstr.getOutletStream().getTemperature() - 273.15) + " C");
```

---

### Fermenter

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `StirredTankReactor`

A bioreactor with additional bio-process features: aeration, oxygen mass transfer, pH control, and cell growth.

#### Mathematical Model

The fermenter inherits the CSTR model and adds:

**Aeration power** (simplified):

$$
W_\text{aeration} = 0.5 \cdot q_\text{vvm} \cdot V \qquad [\text{kW}]
$$

where $q_\text{vvm}$ is the aeration rate in volume of air per volume of liquid per minute (vvm).

**Total power:**

$$
W_\text{total} = W_\text{agitator} + W_\text{aeration}
$$

**Oxygen transfer rate (OTR):**

$$
\text{OTR} = k_L a \cdot (C^* - C_L) \qquad [\text{mol}\,\text{O}_2 / (\text{L} \cdot \text{hr})]
$$

where $k_L a$ is the volumetric mass transfer coefficient [1/hr], $C^*$ is the saturation dissolved oxygen concentration, and $C_L$ is the actual dissolved oxygen.

**Cell growth** (when cell yield $Y_{X/S}$ is specified):

$$
\Delta X = Y_{X/S} \cdot \Delta S
$$

where $\Delta S$ is the substrate consumed [g] and $\Delta X$ is the biomass produced [g].

#### Typical Operating Ranges

| Parameter | Aerobic | Anaerobic |
|-----------|---------|-----------|
| Temperature | 25-37 C | 30-55 C |
| Agitator power | 0.5-3 kW/m$^3$ | 0.3-1 kW/m$^3$ |
| Aeration rate | 0.5-2.0 vvm | 0 |
| $k_L a$ | 50-500 hr$^{-1}$ | N/A |
| Residence time | 12-72 hr | 24-120 hr |

#### API (additions over StirredTankReactor)

| Method | Description |
|--------|-------------|
| `setAerobic(bool)` | Enable aerobic mode |
| `setAerationRate(vvm)` | Aeration rate [vvm] |
| `setKLa(kLa)` | Volumetric mass transfer coefficient [1/hr] |
| `setTargetPH(pH)` | Target pH for controlled fermentation |
| `setCellYield(Y)` | Cell yield [g cells / g substrate] |
| `getTotalPower()` | Agitator + aeration power [kW] |
| `getAerationPower()` | Aeration compressor power [kW] |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface broth = new SystemSrkEos(273.15 + 32.0, 1.01325);
broth.addComponent("water", 0.80);
broth.addComponent("glucose", 0.15);
broth.addComponent("ethanol", 0.0);
broth.addComponent("CO2", 0.0);
broth.addComponent("glycerol", 0.05);
broth.setMixingRule("classic");

Stream feed = new Stream("Broth Feed", broth);
feed.setFlowRate(5000.0, "kg/hr");
feed.run();

Fermenter fermenter = new Fermenter("EtOH Fermenter", feed);
fermenter.setReactorTemperature(273.15 + 32.0);
fermenter.setResidenceTime(48.0, "hr");
fermenter.setVesselVolume(200.0);
fermenter.setAerobic(false);  // anaerobic ethanol fermentation

// Gay-Lussac equation: C6H12O6 -> 2 C2H5OH + 2 CO2
StoichiometricReaction etoh = new StoichiometricReaction("EtOHFermentation");
etoh.addReactant("glucose", 1.0);
etoh.addProduct("ethanol", 2.0);
etoh.addProduct("CO2", 2.0);
etoh.setLimitingReactant("glucose");
etoh.setConversion(0.90);
fermenter.addReaction(etoh);

fermenter.run();

System.out.println("Total power: " + fermenter.getTotalPower() + " kW");
```

---

### EnzymeTreatment

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `StirredTankReactor`

Models enzyme-catalyzed reactions (hydrolysis, saccharification, proteolysis). Operates at mild conditions with lower agitator power than a standard CSTR.

#### Mathematical Model

Inherits the full CSTR model. Adds an enzyme activity model:

**Relative activity:**

$$
a_\text{rel} = \max\left(0,\; 1 - k_T \cdot |T - T_\text{opt}|\right)
$$

where $k_T$ is the temperature sensitivity coefficient [1/K] (default 0.02) and $T_\text{opt}$ is the optimal enzyme temperature.

**Enzyme consumption:**

$$
\dot{m}_\text{enzyme} = E_L \cdot \dot{m}_\text{feed} \times 10^{-6} \qquad [\text{kg/hr}]
$$

where $E_L$ is the enzyme loading [mg enzyme / g substrate].

**Enzyme cost:**

$$
C_\text{enzyme} = \dot{m}_\text{enzyme} \cdot c_\text{enzyme} \qquad [\$/\text{hr}]
$$

#### Typical Conditions by Enzyme Type

| Enzyme | $T_\text{opt}$ | pH$_\text{opt}$ | Typical Loading (mg/g) |
|--------|:---------:|:---------:|:---:|
| Cellulase | 50 C | 4.8-5.0 | 10-30 |
| Amylase | 60-70 C | 5.5-6.5 | 0.5-2 |
| Glucoamylase | 55-65 C | 4.0-4.5 | 0.5-1 |
| Protease | 50-60 C | 6.5-8.0 | 1-5 |
| Lipase | 35-45 C | 7.0-8.0 | 1-10 |

#### API (additions over StirredTankReactor)

| Method | Description |
|--------|-------------|
| `setEnzymeLoading(EL)` | Loading [mg enzyme / g substrate] |
| `setEnzymeType(type)` | "cellulase", "amylase", "protease", etc. |
| `setOptimalPH(pH)` | Optimal enzyme pH |
| `setOptimalTemperature(T)` | Optimal temperature [K] |
| `setEnzymeHalfLife(t)` | Half-life at operating conditions [hr] |
| `setEnzymeCostPerKg(c)` | Enzyme cost [$/kg] |
| `getRelativeActivity()` | Activity factor $a_\text{rel} \in [0,1]$ |
| `getEnzymeConsumption()` | Enzyme usage rate [kg/hr] |
| `getEnzymeCostPerHour()` | Operating enzyme cost [$/hr] |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface substrate = new SystemSrkEos(273.15 + 50.0, 1.01325);
substrate.addComponent("water", 0.80);
substrate.addComponent("sucrose", 0.15);
substrate.addComponent("glucose", 0.03);
substrate.addComponent("fructose", 0.02);
substrate.setMixingRule("classic");

Stream feed = new Stream("Substrate Feed", substrate);
feed.setFlowRate(2000.0, "kg/hr");
feed.run();

EnzymeTreatment hydrolysis = new EnzymeTreatment("Invertase Treatment", feed);
hydrolysis.setReactorTemperature(273.15 + 50.0);
hydrolysis.setResidenceTime(4.0, "hr");
hydrolysis.setEnzymeLoading(5.0);
hydrolysis.setEnzymeType("invertase");
hydrolysis.setOptimalPH(4.5);
hydrolysis.setEnzymeCostPerKg(10.0);

// Sucrose inversion: C12H22O11 + H2O -> C6H12O6 + C6H12O6
StoichiometricReaction rxn = new StoichiometricReaction("SucroseInversion");
rxn.addReactant("sucrose", 1.0);
rxn.addProduct("glucose", 1.0);
rxn.addProduct("fructose", 1.0);
rxn.setLimitingReactant("sucrose");
rxn.setConversion(0.95);
hydrolysis.addReaction(rxn);

hydrolysis.run();

System.out.println("Relative activity: " + hydrolysis.getRelativeActivity());
System.out.println("Enzyme consumption: " + hydrolysis.getEnzymeConsumption() + " kg/hr");
System.out.println("Enzyme cost: $" + hydrolysis.getEnzymeCostPerHour() + "/hr");
```

---

## Solid-Liquid Separators

### SolidsSeparator

**Package:** `neqsim.process.equipment.separator`
**Extends:** `ProcessEquipmentBaseClass` (two outlets: solids + liquid)

Base class for all solid-liquid separation equipment. Splits the feed into a solids-rich stream (cake) and a liquid-clear stream (filtrate) using component-specific split fractions.

#### Mathematical Model

For each component $i$ in the feed, the split is governed by a split fraction $\alpha_i$:

$$
n_{i,\text{solids}} = n_{i,\text{feed}} \cdot \alpha_i
$$

$$
n_{i,\text{liquid}} = n_{i,\text{feed}} \cdot (1 - \alpha_i)
$$

where $\alpha_i$ is the fraction of component $i$ directed to the solids outlet.

Components without an explicit $\alpha_i$ use the default split fraction $\alpha_\text{default}$ (typically 0 — everything goes to liquid).

After the split, both outlet systems are flashed at the feed conditions (temperature, pressure minus $\Delta P$) using a TP-flash.

**Power consumption:**

$$
W = E_s \cdot \dot{V}_\text{feed} \qquad [\text{kW}]
$$

where $E_s$ is the specific energy [kWh/m$^3$] and $\dot{V}_\text{feed}$ is the feed volumetric flow rate [m$^3$/hr].

#### API

| Method | Description |
|--------|-------------|
| `setInletStream(stream)` | Set feed stream |
| `setSolidsSplitFraction(name, alpha)` | Set split fraction $\alpha_i$ for component |
| `setDefaultSolidsSplit(alpha)` | Default $\alpha$ for unspecified components |
| `setMoistureContent(wt)` | Target cake moisture (mass fraction) |
| `setPressureDrop(dP)` | Pressure drop [bar] |
| `setSpecificEnergy(E)` | Specific energy [kWh/m$^3$] |
| `getSolidsOutStream()` | Get cake/retentate outlet |
| `getLiquidOutStream()` | Get filtrate/permeate outlet |
| `getPowerConsumption()` | Get power [kW] after run |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface slurry = new SystemSrkEos(273.15 + 25.0, 1.01325);
slurry.addComponent("water", 0.85);
slurry.addComponent("glucose", 0.10);
slurry.addComponent("lactic acid", 0.05);
slurry.setMixingRule("classic");

Stream feed = new Stream("Slurry Feed", slurry);
feed.setFlowRate(500.0, "kg/hr");
feed.run();

SolidsSeparator sep = new SolidsSeparator("Separator", feed);
sep.setSolidsSplitFraction("glucose", 0.95);      // 95% glucose to solids
sep.setSolidsSplitFraction("lactic acid", 0.10);   // 10% acid to solids
// water defaults to 0% solids
sep.setMoistureContent(0.50);
sep.run();

StreamInterface cake = sep.getSolidsOutStream();
StreamInterface filtrate = sep.getLiquidOutStream();
```

---

### SolidsCentrifuge

**Extends:** `SolidsSeparator`

Centrifugal solid-liquid separation. Higher energy, better separation.

| Parameter | Default | Range |
|-----------|---------|-------|
| Specific energy | 5.0 kWh/m$^3$ | 3-10 |
| Moisture content | 0.40 | 0.30-0.60 |
| G-force | 3000 g | 1000-10000 |

**Additional method:** `setGForce(g)` — set relative centrifugal force.

```java
SolidsCentrifuge centrifuge = new SolidsCentrifuge("Centrifuge", feed);
centrifuge.setSolidsSplitFraction("biomass", 0.99);
centrifuge.setGForce(5000.0);
centrifuge.run();
```

### RotaryVacuumFilter

**Extends:** `SolidsSeparator`

Continuous vacuum filtration. Lower energy, wetter cake.

| Parameter | Default | Range |
|-----------|---------|-------|
| Specific energy | 2.0 kWh/m$^3$ | 1-3 |
| Moisture content | 0.60 | 0.50-0.70 |
| Vacuum pressure | 0.5 bara | 0.3-0.7 |

**Additional methods:** `setVacuumPressure(P)`, `setFilterArea(A)`, `setSpecificCakeResistance(r)`.

### PressureFilter

**Extends:** `SolidsSeparator`

Batch/semi-continuous pressure filtration.

| Parameter | Default | Range |
|-----------|---------|-------|
| Specific energy | 3.0 kWh/m$^3$ | 2-5 |
| Moisture content | 0.45 | 0.35-0.55 |
| Operating pressure | 5.0 barg | 2-10 |

**Additional methods:** `setOperatingPressure(P)`, `setFilterArea(A)`.

### ScrewPress

**Extends:** `SolidsSeparator`

Mechanical dewatering via rotating screw compression. Lowest energy consumption.

| Parameter | Default | Range |
|-----------|---------|-------|
| Specific energy | 1.0 kWh/m$^3$ | 0.5-2 |
| Moisture content | 0.65 | 0.55-0.75 |
| Screw speed | 5 RPM | 1-20 |

**Additional methods:** `setScrewSpeed(rpm)`, `setCompressionRatio(r)`.

### Equipment Selection Guide

| Equipment | Best For | Energy | Cake Dryness |
|-----------|----------|--------|:------------:|
| Centrifuge | Fine particles, cell mass, high throughput | High | Best |
| Rotary Vacuum Filter | Coarse solids, continuous operations | Low | Moderate |
| Pressure Filter | Fine particles, clarification, pharma | Medium | Good |
| Screw Press | Fiber dewatering, large particles | Lowest | Poorest |

---

## Liquid-Liquid Extraction

### LiquidLiquidExtractor

**Package:** `neqsim.process.equipment.separator`
**Extends:** `ProcessEquipmentBaseClass` (two inlets, two outlets)

Models liquid-liquid extraction as a train of equilibrium stages in counter-current flow. The feed enters stage 1 and the solvent enters the last stage. The extract (solvent-rich) leaves stage 1, and the raffinate (feed-rich) leaves the last stage.

#### Mathematical Model

**Stage balance** — Stage $n$ receives the raffinate $R_{n-1}$ and the extract $E_{n+1}$. For each component:

$$
E_n = \eta \, \phi_n (R_{n-1} + E_{n+1}) + (1 - \eta) E_{n+1}
$$

$$
R_n = \eta \, (1 - \phi_n) (R_{n-1} + E_{n+1}) + (1 - \eta) R_{n-1}
$$

where $\phi_n$ is the fraction that goes to the extract phase at equilibrium and $\eta$ is the stage efficiency: the part of the inlet flows that takes part in the contact.

**Equilibrium flash** — $\phi_n$ comes from a TP flash of the stage inlet with `multiPhaseCheck = true`. All stages have

$$
T = T_\text{feed}, \qquad P = P_\text{feed} - \Delta P
$$

Heat of mixing and a solvent with another temperature are not included.

**Solution** — The balances are solved exactly for given $\phi_n$, and the flashes are repeated until the flows are constant. The mass balance is closed for each component.

**Phase names** — The main solvent component is the one that is most enriched in the solvent compared with the feed. The phase that is richest in it is the extract. All other phases follow the raffinate. If feed and solvent form only one phase, one of the outlets has zero flow and a warning is logged.

#### Distribution Coefficient

The partition of a solute $s$ between the two liquid phases is characterized by:

$$
K_D = \frac{x_{s,\text{extract}}}{x_{s,\text{raffinate}}}
$$

This is computed rigorously from the equation of state (SRK, PR, CPA, etc.) — no empirical partition coefficients are needed.

#### API

| Method | Description |
|--------|-------------|
| `setFeedStream(stream)` | Set aqueous/original feed |
| `setSolventStream(stream)` | Set extraction solvent |
| `setNumberOfStages(n)` | Number of counter-current equilibrium stages |
| `setStageEfficiency(eta)` | Part of the stage inlet that reaches equilibrium [0-1] |
| `setPressureDrop(dP)` | Pressure drop [bar] |
| `getExtractStream()` | Get solvent-rich extract outlet |
| `getRaffinateStream()` | Get feed-rich raffinate outlet |

Feed and solvent do not have to declare the same components. A component that only one of them has is added to the mixture.

#### Simulation Example

Wash methanol out of butane with water. Use a model with association, such as CPA, for water, alcohols and glycols. The classic mixing rule can give wrong or extra liquid phases for them.

```java
SystemInterface butane = new SystemSrkCPAstatoil(298.15, 10.0);
butane.addComponent("n-butane", 0.97);
butane.addComponent("methanol", 0.03);
butane.setMixingRule(10);
Stream feed = new Stream("Feed", butane);
feed.setFlowRate(10000.0, "kg/hr");
feed.run();

SystemInterface water = new SystemSrkCPAstatoil(298.15, 10.0);
water.addComponent("water", 1.0);
water.setMixingRule(10);
Stream solvent = new Stream("Wash water", water);
solvent.setFlowRate(300.0, "kg/hr");
solvent.run();

LiquidLiquidExtractor lle = new LiquidLiquidExtractor("Extractor", feed, solvent);
lle.setNumberOfStages(2);
lle.run();

StreamInterface extract = lle.getExtractStream();     // 466 kg/hr water with methanol
StreamInterface raffinate = lle.getRaffinateStream(); // 9834 kg/hr butane
```

Methanol taken out of the butane in this case: 91.4 % with one stage, 99.4 % with two and 99.96 % with three.

---

## Thermal Processing

### MultiEffectEvaporator

**Package:** `neqsim.process.equipment.heatexchanger`
**Extends:** `ProcessEquipmentBaseClass` (two outlets: concentrate + vapor condensate)

Models a series of evaporator effects at decreasing pressures with forward feed. Heat is added only to the first effect. The vapor from each effect condenses and heats the next one, which saves steam.

#### Mathematical Model

**Pressure distribution** — Effect pressures are spaced geometrically between $P_1$ (first) and $P_N$ (last):

$$
P_k = P_1 \cdot \left(\frac{P_N}{P_1}\right)^{\frac{k-1}{N-1}}, \qquad k = 1, \ldots, N
$$

One effect works at $P_N$.

**Per-effect calculation** — Each effect $k$ is a flash at given pressure and enthalpy of the liquid from the effect before:

$$
H_{\text{liquid},k-1} + Q_k = H_{\text{vapor},k} + H_{\text{liquid},k}
$$

**Heat to the next effect** — The vapor condenses at its own pressure and leaves at its bubble point:

$$
Q_{k+1} = H_{\text{vapor},k} - H_{\text{condensate},k}
$$

Heat cannot flow to a warmer place. If the next effect is warmer than the bubble point of the vapor, the condensate leaves at the temperature of that effect, and a warning is logged. This happens with gas in the feed and with a high boiling point elevation.

**Target** — The heat $Q_1$ to the first effect is found so that the concentrate is the feed mass flow divided by the target concentration factor. The run stops with an error if the target needs more than the volatile part of the feed. A component counts as not volatile if its vapor mole fraction is less than 0.001 of its liquid mole fraction at the bubble point in the first effect. For a feed with 64 weight % sugar the factor must be below 1.57.

**Steam** — Steam consumption and economy follow from the calculated heat:

$$
\dot{m}_\text{steam} = \frac{Q_1}{\Delta h_\text{steam}}, \qquad
\eta_\text{steam} = \frac{\dot{m}_\text{vapor}}{\dot{m}_\text{steam}}
$$

The heat of condensation of the steam, $\Delta h_\text{steam}$, is 2200 kJ/kg unless you set another value. The economy depends on the feed temperature as much as on the number of effects. For water with 0.1 mole % MEG, half evaporated between 1.5 and 0.2 bara:

| Effects | Feed temperature | Steam economy |
|---------|------------------|---------------|
| 3 | 25 °C | 1.75 |
| 4 | 25 °C | 2.07 |
| 4 | 95 °C | 4.18 |

**Outlets** — The vapor condensate outlet has the condensate from all effects and the vapor from the last one, at the last pressure. The energy balance is closed: the enthalpy of both outlets is the enthalpy of the feed plus $Q_1$. There is no heat loss.

#### Heating surface

Supply one design heat duty and one net positive temperature approach per effect with
`sizeForEffectDuties(dutiesKw, approachesK)`. The thermal calculation uses
$A_i = 1000 Q_i / (U \Delta T_i)$ with duty in kW, $U$ in W/(m² K), and area in m².
Use the condensing-to-boiling temperature difference corrected for boiling point elevation,
inter-effect pressure loss and the thermal design case. The calculated duties are in
`getEffectDuties()` and the boiling temperatures in `getEffectTemperatures()`. The temperature
of the live steam is not part of the calculation.

For three effects at 700, 600 and 500 kW, temperature approaches of 14, 10 and 5 K and
$U = 2000$ W/(m² K), the individual surfaces are 25, 30 and 50 m². The total of 105 m²
is available from `getMechanicalDesign().getHeatTransferArea()`. The JSON report
includes the thermal design inputs and the individual surfaces. A change in the number of
effects clears the basis. Shell thickness, installed geometry, dry mass and procurement cost
require a separate construction design. The single-effect heat-transfer equation follows
K. A. Gavhane, *Unit Operations II*, chapter 6, equation (6.12).

#### Typical Parameters

| Parameter | Range |
|-----------|-------|
| Number of effects | 2-7 |
| First effect pressure | 1.5-4 bara |
| Last effect pressure | 0.1-0.5 bara |
| Heat transfer coefficient U | 1000-3000 W/(m$^2$K) |
| Concentration factor | 2-10x |

#### API

| Method | Description |
|--------|-------------|
| `setInletStream(stream)` | Set dilute feed |
| `setNumberOfEffects(N)` | Number of effects |
| `setFirstEffectPressure(P)` | Highest pressure [bara] |
| `setLastEffectPressure(P)` | Lowest pressure [bara] |
| `setTargetConcentrationFactor(f)` | Target feed/concentrate mass ratio, at least 1 (standard 3) |
| `setSteamHeatOfCondensation(h)` | Heat from the live steam [kJ/kg] (standard 2200) |
| `setOverallHeatTransferCoefficient(U)` | U-value [W/(m$^2$K)] |
| `sizeForEffectDuties(dutiesKw, approachesK)` | Set an explicit thermal design basis and calculate total surface [m²] |
| `getEffectHeatTransferAreas()` | Required heating surface per effect [m²] |
| `getConcentrateStream()` | Concentrated product outlet |
| `getVaporCondensateStream()` | Combined vapor/condensate outlet |
| `getHeatDuty()` | Heat to the first effect [W] |
| `getEffectDuties()` | Heat to each effect [kW] |
| `getEffectTemperatures()` | Temperature in each effect [K] |
| `getConcentrationFactor()` | Calculated feed/concentrate mass ratio |
| `getSteamConsumption()` | Live steam [kg/hr] |
| `getSteamEconomy()` | Mass evaporated per mass of live steam, NaN without steam |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface juice = new SystemSrkEos(273.15 + 80.0, 1.5);
juice.addComponent("water", 0.98);
juice.addComponent("glucose", 0.02); // 17 weight %
juice.setMixingRule("classic");

Stream feed = new Stream("Dilute Juice", juice);
feed.setFlowRate(10000.0, "kg/hr");
feed.run();

MultiEffectEvaporator mee = new MultiEffectEvaporator("MEE-3", feed);
mee.setNumberOfEffects(3);
mee.setFirstEffectPressure(2.0);
mee.setLastEffectPressure(0.2);
mee.setTargetConcentrationFactor(3.0); // to 51 weight % glucose
mee.run();

double steamEconomy = mee.getSteamEconomy(); // 2.33
StreamInterface concentrate = mee.getConcentrateStream();
StreamInterface condensate = mee.getVaporCondensateStream();
```

---

### Dryer

**Package:** `neqsim.process.equipment.heatexchanger`
**Extends:** `ProcessEquipmentBaseClass` (two outlets: dried product + vapor)

Models drying equipment (drum, spray, flash, rotary) that removes moisture from a wet feed by heating and phase separation. Give one of these:

- **No outlet temperature:** the dryer finds the temperature that gives the target moisture. The run stops with an error if the whole feed evaporates first. A feed that is dry enough is not heated.
- **An outlet temperature:** the moisture is a result, see `getProductMoistureContent()`. A warning is logged if it is above the target.

Product and vapor are in equilibrium. Drying air and the drying rate are not included.

#### Mathematical Model

**Flash model** — The feed is flashed at the outlet temperature and pressure:

$$
\text{TP-flash}(T_\text{out}, P_\text{out}) \;\to\; \text{vapor (moisture)} + \text{dried product}
$$

**Energy balance:**

$$
\dot{Q}_\text{actual} = \frac{H_\text{out} - H_\text{in}}{\eta_\text{thermal}} \qquad [\text{W}]
$$

where $\eta_\text{thermal}$ is the thermal efficiency (fraction of heat input used for evaporation, typically 0.80-0.95).

**Phase separation** — After the flash:
- Gas phase $\to$ vapor stream (evaporated moisture)
- All other phases $\to$ dried product stream

If the whole feed evaporates, the dried product has zero flow.

#### Typical Operating Conditions

| Dryer Type | Outlet Temp | Typical $\eta$ | Applications |
|------------|:-----------:|:---------:|--------------|
| Drum | 100-140 C | 0.80-0.90 | Pastes, slurries |
| Spray | 80-200 C | 0.50-0.70 | Milk powder, detergents |
| Flash | 100-300 C | 0.60-0.80 | Starches, minerals |
| Rotary | 80-120 C | 0.70-0.85 | Biomass, grain |

#### API

| Method | Description |
|--------|-------------|
| `setInletStream(stream)` | Set wet feed |
| `setDryerType(type)` | "drum", "spray", "flash", "rotary" |
| `setOutletTemperature(T)` | Outlet temperature [K]. Leave it out to use the target moisture |
| `setOutletTemperature(T, unit)` | With unit ("K", "C", "F") |
| `setTargetMoistureContent(wt)` | Target moisture mass fraction (standard 0.10) |
| `setMoistureComponent(name)` | Component that counts as moisture (standard water) |
| `setThermalEfficiency(eta)` | Thermal efficiency [0-1] |
| `setPressureDrop(dP)` | Pressure drop [bar] |
| `getDriedProductStream()` | Dried product outlet |
| `getVaporStream()` | Vapor/moisture outlet |
| `getHeatDuty()` | Heat duty [W] after run |
| `getHeatDuty(unit)` | Heat duty in "W", "kW", "MW" |
| `getProductMoistureContent()` | Calculated moisture mass fraction of the product |
| `getSpecificEnergy()` | Heat per evaporated moisture [kWh/kg], NaN without evaporation |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface wetProduct = new SystemSrkEos(273.15 + 60.0, 1.01325);
wetProduct.addComponent("water", 0.70);
wetProduct.addComponent("d-sorbitol", 0.30);
wetProduct.setMixingRule("classic");

Stream feed = new Stream("Wet Feed", wetProduct);
feed.setFlowRate(800.0, "kg/hr");
feed.run();

Dryer dryer = new Dryer("Drum Dryer", feed);
dryer.setDryerType("drum");
dryer.setTargetMoistureContent(0.05);
dryer.setThermalEfficiency(0.85);
dryer.run();

double heatDuty = dryer.getHeatDuty("kW");
StreamInterface dried = dryer.getDriedProductStream(); // 684 kg/hr at 131 C
StreamInterface vapor = dryer.getVaporStream();
```
---

## Crystallization

### Crystallizer

**Package:** `neqsim.process.equipment.separator`
**Extends:** `ProcessEquipmentBaseClass` (two outlets: crystals + mother liquor)

Models crystallization processes: cooling, evaporative, or anti-solvent crystallization.

#### Mathematical Model

**Cooling crystallization** — The feed is cooled to a target temperature and flashed. The solute that exceeds solubility precipitates.

**Simplified split model** — For the target solute component, a recovery fraction $R$ defines the crystal yield:

$$
n_{\text{solute},\text{crystal}} = n_{\text{solute},\text{feed}} \cdot R
$$

For all other components, a small entrainment fraction $\varepsilon$ (default 0.02) accounts for mother liquor trapped in the crystal cake:

$$
n_{i,\text{crystal}} = n_{i,\text{feed}} \cdot \varepsilon \qquad (i \neq \text{solute})
$$

$$
n_{i,\text{mother liquor}} = n_{i,\text{feed}} - n_{i,\text{crystal}}
$$

**Energy balance:**

$$
\dot{Q} = H_\text{out} - H_\text{in} \qquad [\text{W}]
$$

where $H_\text{out}$ is evaluated at the target temperature/pressure after a TP-flash.

#### Crystallization Types

| Type | Mechanism | Key Parameter |
|------|-----------|---------------|
| Cooling | Reduce temperature | `setOutletTemperature(T)` |
| Evaporative | Reduce pressure (remove solvent) | `setOutletPressure(P)` |
| Anti-solvent | Add anti-solvent | Combine streams before crystallizer |

#### API

| Method | Description |
|--------|-------------|
| `setInletStream(stream)` | Set saturated feed |
| `setCrystallizationType(type)` | "cooling", "evaporative", "antisolvent" |
| `setOutletTemperature(T)` | Cooling target [K] |
| `setOutletTemperature(T, unit)` | With unit ("K", "C", "F") |
| `setOutletPressure(P)` | Evaporative target [bara] |
| `setTargetSolute(name)` | Component to crystallize |
| `setSolidRecovery(R)` | Recovery fraction [0-1] |
| `setCrystalPurity(p)` | Crystal purity (mass fraction) |
| `setResidenceTime(hr)` | Residence time [hr] |
| `getCrystalStream()` | Crystal/solid outlet |
| `getMotherLiquorStream()` | Mother liquor outlet |
| `getHeatDuty()` | Heat duty [W] |

#### Simulation Example

```java
NeqSimDataBase.useExtendedComponentDatabase(true);

SystemInterface solution = new SystemSrkEos(273.15 + 80.0, 1.01325);
solution.addComponent("water", 0.70);
solution.addComponent("citric acid", 0.30);
solution.setMixingRule("classic");

Stream feed = new Stream("Saturated Solution", solution);
feed.setFlowRate(1000.0, "kg/hr");
feed.run();

Crystallizer cryst = new Crystallizer("Cooling Crystallizer", feed);
cryst.setCrystallizationType("cooling");
cryst.setOutletTemperature(30.0, "C");
cryst.setTargetSolute("citric acid");
cryst.setSolidRecovery(0.85);
cryst.setCrystalPurity(0.98);
cryst.setResidenceTime(4.0);
cryst.run();

StreamInterface crystals = cryst.getCrystalStream();
StreamInterface liquor = cryst.getMotherLiquorStream();
System.out.println("Heat duty: " + cryst.getHeatDuty() + " W");
```

---

## Integration with ProcessSystem

All bio-processing equipment can be added to a `ProcessSystem` and run as part of a complete flowsheet:

```java
ProcessSystem process = new ProcessSystem();

// Build flowsheet
process.add(feed);
process.add(fermenter);
process.add(centrifuge);
process.add(evaporator);
process.add(dryer);

// Run entire process
process.run();

// Access any equipment results
double fermentationHeat = fermenter.getHeatDuty("kW");
double centrifugePower = centrifuge.getPowerConsumption();
double dryerHeat = dryer.getHeatDuty("kW");
```

### Connecting Equipment

Equipment is connected through stream objects. The outlet of one unit becomes the inlet of the next:

```java
// Fermenter -> Centrifuge -> Dryer
Fermenter fermenter = new Fermenter("Fermenter", feed);
// ... configure ...

SolidsCentrifuge centrifuge = new SolidsCentrifuge("Centrifuge");
// Must set the inlet after fermenter runs, or use ProcessSystem which handles sequencing

// With ProcessSystem, connections are implicit through shared stream objects
Stream fermentedBroth = (Stream) fermenter.getOutletStream();
centrifuge.setInletStream(fermentedBroth);
```

---

## Complete Biorefinery Example

```java
import neqsim.process.equipment.reactor.*;
import neqsim.process.equipment.separator.*;
import neqsim.process.equipment.heatexchanger.*;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.database.NeqSimDataBase;

// Enable extended component database for bio-processing components
NeqSimDataBase.useExtendedComponentDatabase(true);

// 1. Create feed fluid with glucose substrate
SystemInterface feedFluid = new SystemSrkEos(273.15 + 30.0, 1.01325);
feedFluid.addComponent("water", 0.80);
feedFluid.addComponent("glucose", 0.15);
feedFluid.addComponent("ethanol", 0.0);
feedFluid.addComponent("CO2", 0.0);
feedFluid.addComponent("glycerol", 0.05);
feedFluid.setMixingRule("classic");

Stream feed = new Stream("Sugar Feed", feedFluid);
feed.setFlowRate(5000.0, "kg/hr");
feed.run();

// 2. Fermentation: C6H12O6 -> 2 C2H5OH + 2 CO2
StoichiometricReaction fermentation = new StoichiometricReaction("GlucoseToEthanol");
fermentation.addReactant("glucose", 1.0);
fermentation.addProduct("ethanol", 2.0);
fermentation.addProduct("CO2", 2.0);
fermentation.setLimitingReactant("glucose");
fermentation.setConversion(0.90);

Fermenter fermenter = new Fermenter("Fermenter", feed);
fermenter.setReactorTemperature(273.15 + 32.0);
fermenter.setVesselVolume(500.0);
fermenter.setResidenceTime(48.0, "hr");
fermenter.setAerobic(false);
fermenter.addReaction(fermentation);
fermenter.run();

// 3. Centrifuge - remove cell mass and residual glucose
SolidsCentrifuge centrifuge = new SolidsCentrifuge("Cell Separator",
    fermenter.getOutletStream());
centrifuge.setSolidsSplitFraction("glucose", 0.95);
centrifuge.setGForce(5000.0);
centrifuge.run();

// 4. Evaporator - concentrate ethanol
MultiEffectEvaporator evaporator = new MultiEffectEvaporator("Concentrator",
    centrifuge.getLiquidOutStream());
evaporator.setNumberOfEffects(3);
evaporator.setFirstEffectPressure(1.5);
evaporator.setLastEffectPressure(0.3);
evaporator.run();

// 5. Results
System.out.println("=== Biorefinery Results ===");
System.out.println("Fermenter heat duty: " + fermenter.getHeatDuty("kW") + " kW");
System.out.println("Fermenter total power: " + fermenter.getTotalPower() + " kW");
System.out.println("Centrifuge power: " + centrifuge.getPowerConsumption() + " kW");
System.out.println("Evaporator steam economy: " + evaporator.getSteamEconomy());

// Reset database
NeqSimDataBase.useExtendedComponentDatabase(false);
```

---

## Summary of Classes

| Class | Package | Ports | Key Parameters |
|-------|---------|:-----:|----------------|
| `StoichiometricReaction` | `reactor` | N/A | stoichiometry, conversion, limiting reactant |
| `StirredTankReactor` | `reactor` | 1 in, 1 out | temperature, pressure, volume, reactions |
| `Fermenter` | `reactor` | 1 in, 1 out | aeration, kLa, pH, cell yield |
| `EnzymeTreatment` | `reactor` | 1 in, 1 out | enzyme loading, type, optimal T/pH |
| `SolidsSeparator` | `separator` | 1 in, 2 out | split fractions, moisture, energy |
| `SolidsCentrifuge` | `separator` | 1 in, 2 out | G-force |
| `RotaryVacuumFilter` | `separator` | 1 in, 2 out | vacuum pressure, filter area |
| `PressureFilter` | `separator` | 1 in, 2 out | operating pressure, filter area |
| `ScrewPress` | `separator` | 1 in, 2 out | screw speed, compression ratio |
| `LiquidLiquidExtractor` | `separator` | 2 in, 2 out | stages, efficiency |
| `MultiEffectEvaporator` | `heatexchanger` | 1 in, 2 out | effects, pressures, concentration factor |
| `Dryer` | `heatexchanger` | 1 in, 2 out | type, outlet T, moisture, efficiency |
| `Crystallizer` | `separator` | 1 in, 2 out | type, solute, recovery, purity |

---

## Bioenergy Classes

The bioenergy classes model the full value chain from biomass feedstock to energy product.

### Model fidelity and evidence

Biological-feedstock properties and biological-conversion models carry different uncertainty from thermodynamic
properties. NeqSim therefore reports a model-fidelity label with digestion results:

| Fidelity | Intended use | Minimum next step |
|----------|--------------|-------------------|
| `SCREENING` | Early route and sensitivity screening | Replace default yields and costs with measured values |
| `ENGINEERING` | Concept studies with residence-time or transport effects | Calibrate kinetic and separation parameters |
| `CALIBRATED` | A model tied to a named laboratory, pilot, or operating data set | Retain the evidence reference and calibration range |

Mass and carbon closure should remain within the study tolerance independently of fidelity. A precise numerical result
from a screening model is still a screening result.

### BioFeedstock

**Package:** `neqsim.thermo.characterization`

`BioFeedstock` records as-received total solids, VS/TS, maximum degradability, methane-yield basis, hydrolysis rate,
dry-gas composition, lignocellulosic and elemental analyses, bulk densities, and an evidence reference. The built-in
library values are generic screening defaults, not design guarantees.

```java
BioFeedstock feedstock = BioFeedstock.library("crop_residue");
feedstock.setEvidenceReference("laboratory composite, campaign 4");
List<String> characterizationWarnings = feedstock.validate();
```

Use `copy()` before applying scenario-specific changes so the evidence basis is not accidentally mutated across cases.

### BioFeedstockPreparation

**Package:** `neqsim.process.equipment.solidhandling`

`BioFeedstockPreparation` closes the mass ledger around water removal and dry-solids loss and calculates handling,
size-reduction, densification, and water-removal energy from explicit intensities.

```java
BioFeedstockPreparation preparation = new BioFeedstockPreparation("feed preparation");
preparation.setFeedstock(feedstock, 1000.0); // kg/hr as received
preparation.setTargetTotalSolidsFraction(0.90);
preparation.setTargetDensityKgPerM3(650.0);
preparation.setEnergyIntensities(15.0, 70.0, 0.75);
preparation.run();

BioFeedstock prepared = preparation.getPreparedFeedstock();
double preparationPowerKW = preparation.getPowerKW();
double preparationMassClosure = preparation.getMassClosureFraction();
```

The energy intensities are scenario inputs. They should be split into electrical and thermal utilities in a detailed
flowsheet when the utility source affects cost or carbon intensity.

### AnaerobicDigester

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `Fermenter`

Models anaerobic digestion of organic feedstocks producing biogas and digestate. The legacy substrate-family API is
retained for compatibility, while the evidence-bearing API separates feedstock data from the selected conversion model.

**Legacy substrate types:** `FOOD_WASTE`, `SEWAGE_SLUDGE`, `MANURE`, `CROP_RESIDUE`, `ENERGY_CROP`, and `CUSTOM`.

Three conversion-model levels are available:

- `EmpiricalYieldDigestionModel` uses prescribed VS destruction and methane yield for screening.
- `FirstOrderHydrolysisDigestionModel` calculates conversion from maximum degradability, hydrolysis rate, hydraulic
  retention time, and a bounded temperature correction.
- `CalibratedFirstOrderHydrolysisDigestionModel` applies fitted kinetic parameters, an evidence reference, and explicit
  retention-time and temperature validity ranges.

`EmpiricalYieldDigestionModel` is the default. **It gives the same biogas at every digester temperature and in every
vessel volume.** Call `useFirstOrderHydrolysisModel()` when temperature or retention time is part of the question, and
set the vessel volume too. Sewage sludge at 10 t/hr with 8 % total solids gives this dry biogas in Nm³/day:

| Digester temperature | Default model | First-order, 5000 m³ (21 days) | First-order, default 10 m³ (1 hour) |
|---|---|---|---|
| 20 °C | 3716 | 1280 | 29 |
| 38 °C | 3716 | 3716 | 50 |
| 55 °C | 3716 | 3716 | 69 |

The first-order temperature factor is limited to 0.25 to 2.0, so it is constant below 15 °C and above 45 °C with the
default basis. It does not fall when a culture gets too hot.

The first-order model uses:

$$X = X_{max}\left(1-e^{-k\theta}\right)f_T$$

Methane production then follows:

$$V_{CH_4}=\dot{m}_{wet}\,TS\,\frac{VS}{TS}\,X\,Y_{CH_4}$$

Hydrogen sulfide is derived from feed sulfur and the configured sulfur-to-gas fraction. It is not generated as a fixed
fraction of methane. The default wet stream uses SRK-CPA (Statoil, mixing rule 10) for the
water saturation calculation at digester temperature and 1.01325 bara. Downstream units that clone
this stream retain the same equation of state. At 37 °C, food-waste biogas contains about 6.25 mol%
water. Use `setSaturateBiogasWithWater(false)` to keep the dry SRK stream.

```java
AnaerobicDigester digester = new AnaerobicDigester("AD-1", feedStream);
digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
digester.setDigesterTemperature(37.0, "C");
digester.setFeedRate(10000.0, 0.25);  // kg/hr, total solids fraction
digester.setVesselVolume(5000.0);     // m3
digester.run();

StreamInterface biogas = digester.getBiogasOutStream();
StreamInterface digestate = digester.getDigestateOutStream();
```

Total solids, VS/TS, VS destruction and methane content are fractions. A percentage such as 8 for 8 % is refused, and
the message gives the fraction. Total solids must be above 0 and below 1. The digester temperature must be between 0 and
100 °C, with the unit `K`, `C` or `F`.

`getCalculationWarnings()` returns the limits of the conversion model and the operating warnings. The JSON result has
them as `calculationWarnings`. `getOperatingWarnings()` returns only the second group, which is empty at normal
conditions. These are screening limits, not design criteria:

| Condition | Warning |
|---|---|
| Temperature below 4 °C or above 70 °C | No active culture; the biogas is not valid |
| Default model and default yields outside 30 to 60 °C | The yield is not corrected to this temperature |
| Total solids above 40 % | Too little water, also for dry digestion |
| Retention time below 5 days | The culture is washed out; check the vessel volume |

The default model gives the last warning only when you have set a vessel volume.

For concept studies, configure the characterized feed and kinetic model explicitly:

```java
AnaerobicDigester digester = new AnaerobicDigester("AD-2", feedStream);
digester.setFeedstock(prepared);
digester.setFeedRate(preparation.getPreparedFeedRateKgPerHr(), prepared.getTotalSolidsFraction());
digester.setVesselVolume(5000.0);
digester.setDigesterTemperature(37.0, "C");
digester.useFirstOrderHydrolysisModel();
digester.setSulfurToGasFraction(0.10);
digester.run();

AnaerobicDigestionResult ledger = digester.getDigestionResult();
double dryMassClosure = ledger.getMassClosureFraction();
double carbonClosure = ledger.getCarbonClosureFraction();
ModelFidelity fidelity = ledger.getFidelity();
List<String> warnings = ledger.getWarnings();
```

Fit the first-order model to measured volatile-solids destruction at two or more distinct retention times:

```java
FirstOrderHydrolysisModelCalibrator calibrator = new FirstOrderHydrolysisModelCalibrator();
calibrator.addObservation(10.0, 308.15, 0.40); // HRT days, temperature K, measured VS destruction
calibrator.addObservation(20.0, 308.15, 0.57);
calibrator.addObservation(30.0, 308.15, 0.64);

CalibrationResult calibration = calibrator.calibrate("pilot campaign A, reconciled VS balance");
CalibratedFirstOrderHydrolysisDigestionModel calibratedModel = calibration.getModel();
digester.setDigestionModel(calibratedModel);
```

The calibrator fits maximum degradability and the first-order hydrolysis rate by deterministic least squares and reports
RMSE, R-squared, and whether the rate reached a configured search boundary. A calibrated label requires a non-empty
evidence reference. Calculations outside the observed retention-time or temperature range remain executable but carry
extrapolation warnings. Use measured, reconciled VS destruction for fitting; fitting methane production alone confounds
kinetics with methane-yield uncertainty. Temperature-only variation at one retention time does not identify both fitted
parameters.

The thermodynamic digestate stream represents the aqueous carrier. Nonvolatile residual solids are reported explicitly
in `AnaerobicDigestionResult.getDigestateSolidsKgPerDay()` because they are not conventional fluid components. Biogas,
digestate stream and these solids add up to the wet feed.

### BiomassGasifier

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `ProcessEquipmentBaseClass`

Thermochemical gasification of biomass, producing syngas (H2, CO, CO2, CH4, H2O, N2, H2S).

```java
BiomassGasifier gasifier = new BiomassGasifier("Gasifier-1");
BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
gasifier.setBiomass(wood, 1000.0);  // kg/hr, dry basis
gasifier.setEquivalenceRatio(0.3);
gasifier.setGasificationTemperature(273.15 + 850.0);
gasifier.run();

StreamInterface syngas = gasifier.getSyngasOutStream();
double yield = gasifier.getSyngasYieldNm3PerKg();       // 3.10 Nm3 wet syngas per kg dry biomass
double efficiency = gasifier.getColdGasEfficiency();    // 0.78
List<String> warnings = gasifier.getWarnings();         // empty for this case
```

**How it works**

1. The dry-ash-free biomass, its moisture and the agent are converted to flows of C, H, O, N and S.
2. The equivalence ratio is the supplied oxygen divided by the oxygen for complete combustion of the dry biomass,
   C + H/4 + S - O/2 in mol O2.
3. Carbon that is not converted (`setCarbonConversionEfficiency`, default 0.95) leaves with the ash.
4. The rest is brought to gas-phase equilibrium at the gasification temperature.

If no temperature is set, it is calculated from an energy balance without heat loss. Air, oxygen and biomass enter at
25 °C, and agent steam enters as vapour at 25 °C. The example above then gives 923 K. The balance covers 700 to 2500 K;
outside this range `run()` throws an exception. It also throws an exception when the equilibrium does not converge, or
when the carbon has too little oxygen and hydrogen to become a gas.

**Limits**

- Tar and solid carbon are not product species. Equilibrium gives less methane than most real gasifiers below about
  900 °C.
- The gasifier type and `setAgentInletStream` do not change the result.
- A cold gas efficiency outside 0.1 to 1 gives a warning. Above 1, the set temperature needs external heat that the
  efficiency does not include.
- The char stream carries its carbon as the same molar flow of methane. Use `getCharYieldFraction()` for the mass.

### PyrolysisReactor

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `ProcessEquipmentBaseClass`

Slow, fast or flash pyrolysis of biomass to gas, bio-oil and char.

```java
PyrolysisReactor reactor = new PyrolysisReactor("Pyrolysis-1");
reactor.setBiomass(BiomassCharacterization.library("wood_chips"), 1000.0);  // kg/hr, dry basis
reactor.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.FAST);
reactor.setPyrolysisTemperature(500.0, "C");
reactor.run();

double gas = reactor.getGasOutStream().getFlowRate("kg/hr");       // 555, of which 333 is moisture in the feed
double oil = reactor.getBioOilOutStream().getFlowRate("kg/hr");    // 600
double biochar = reactor.getBiocharOutStream().getFlowRate("kg/hr");  // 178
double heatingValue = reactor.getGasLHVMjPerNm3();                 // 4.1 MJ per Nm3 wet gas
List<String> warnings = reactor.getWarnings();                     // empty for this case
```

**How it works**

1. The yields come from the mode, the temperature and the volatile matter, or from `setProductYields`. The estimates
   apply to the ash-free biomass, and all ash is added to the char.
2. Char and bio-oil get an assumed composition. Ash-free char has 86 % C, 3 % H and 11 % O. Bio-oil is 25 % water, and
   its dry part has 55 % C, 7 % H, 37 % O and up to 1 % N.
3. The gas gets the elements that are left. If they hold less than one oxygen atom per carbon atom, the bio-oil is made
   richer in carbon and poorer in oxygen until they do. A dry bio-oil with more than 65 % C gives a warning.
4. The gas and the moisture of the biomass are brought to equilibrium at the pyrolysis temperature.

The three streams add up to the dry feed and its moisture. `run()` throws an exception when the yields do not fit the
composition or the ash of the biomass, or when the equilibrium does not converge.

**Limits**

- Real pyrolysis gas is not at equilibrium, and tar and light olefins are not included. Use measured yields and gas data
  for design.
- The gas heating value is per Nm3 of wet gas, so it falls with the moisture of the biomass.
- The bio-oil stream is water and n-pentane, and the char stream is methane. They have the mass of the product, but not
  its composition or its volume.
- The energy yield does not include the heat supplied to the reactor. It can be slightly above 1 at very high
  temperature.

### BiogasUpgrader

**Package:** `neqsim.process.equipment.splitter`
**Extends:** `ProcessEquipmentBaseClass`

Purifies raw biogas to biomethane spec by removing CO2, H2S, and moisture.

**Technologies:** WATER_SCRUBBING, AMINE_SCRUBBING, PSA, MEMBRANE — each with specific CO2 removal efficiency, CH4 recovery, and energy consumption.

```java
BiogasUpgrader upgrader = new BiogasUpgrader("Upgrader", biogasStream);
upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
upgrader.getGridSpecification().setWobbeIndexRange(48.0, 56.5);
upgrader.getGridSpecification().setMaximumH2S(5.0);
upgrader.run();

StreamInterface biomethane = upgrader.getBiomethaneOutStream();
StreamInterface offgas = upgrader.getOffgasOutStream();
double wobbeIndex = upgrader.getWobbeIndex();
boolean gridReady = upgrader.meetsGridInjectionSpec();
List<String> reasons = upgrader.getGridSpecificationFailures();
```

The Wobbe index is the superior real-gas value from ISO 6976, with combustion at 25 °C and metering at 0 °C and 1 atm.
It includes every component in the product. Components that may burn but have no known heating value are listed in
`getResults()` under `componentsWithoutHeatingValue`; the Wobbe index is then too low.

`meetsGridInjectionSpec` is true only when all limits below are met. `gridSpecFailures` in the results names each limit
that is not met. The defaults are typical European values for screening, so set the limits of the actual grid code on
`getGridSpecification()`.

| Property | Default limit | Setter |
|----------|---------------|--------|
| Methane | at least 95 vol% | `setMinimumMethanePercent` |
| CO2 | at most 2.5 vol% | `setMaximumCO2Percent` |
| Superior Wobbe index | 48.0 to 56.5 MJ/Nm³ | `setWobbeIndexRange` |
| H2S | at most 5 mg/Nm³ | `setMaximumH2S` |
| Water | at most 50 mg/Nm³ | `setMaximumWater` |
| Oxygen | at most 1.0 vol% | `setMaximumOxygenPercent` |

The upgrader leaves 5 % of the water in the product, so a wet raw biogas normally fails the water limit and needs a
dryer. COS, mercaptans, ammonia, siloxanes, hydrogen and the hydrocarbon dew point are not checked.

### FermentationReactor

**Package:** `neqsim.process.equipment.reactor`
**Extends:** `Fermenter`

Advanced fermentation modeling with multiple kinetic models and operation modes.

**Kinetic models:**

| Model | Growth Rate Equation |
|-------|---------------------|
| MONOD | $\mu = \mu_{max} \frac{S}{K_s + S}$ |
| CONTOIS | $\mu = \mu_{max} \frac{S}{K_{sx} X + S}$ |
| SUBSTRATE_INHIBITED | $\mu = \mu_{max} \frac{S}{K_s + S + S^2/K_i}$ |
| PRODUCT_INHIBITED | $\mu = \mu_{max} \frac{S}{K_s + S}(1 - P/P_{max})$ |

**Operation modes:** CONTINUOUS (steady-state CSTR), BATCH (time integration), FED_BATCH (variable volume).

```java
FermentationReactor reactor = new FermentationReactor("FR-1", feed);
reactor.setKineticModel(FermentationReactor.KineticModel.MONOD);
reactor.setOperationMode(FermentationReactor.OperationMode.CONTINUOUS);
reactor.setSubstrateConcentration(100.0);  // g/L
reactor.setBiomassConcentration(1.0);      // g/L
reactor.setMaxSpecificGrowthRate(0.30);    // 1/hr
reactor.setMonodConstant(1.0);             // g/L
reactor.setYieldBiomass(0.10);
reactor.setYieldProduct(0.45);
reactor.setResidenceTime(10.0, "hr");
reactor.run();

Map<String, Object> results = reactor.getResults();
// Keys: finalProductConc_g_per_L, finalSubstrateConc_g_per_L,
//       substrateConversion, productivity_g_per_L_hr, etc.
```

### SustainabilityMetrics

**Package:** `neqsim.process.util.fielddevelopment`
**Implements:** `Serializable`

LCA/sustainability KPI calculator for biorefinery processes. Tracks CO2-equivalent
emissions (IPCC AR6 GWP values), carbon intensity, EROI, and fossil fuel displacement.

```java
SustainabilityMetrics metrics = new SustainabilityMetrics();
metrics.setBiogasProductionNm3PerYear(2_000_000.0);
metrics.setMethaneContentFraction(0.60);
metrics.setElectricityProductionMWhPerYear(5000.0);
metrics.setHeatProductionMWhPerYear(6000.0);
metrics.setParasiticElectricityMWhPerYear(500.0);
metrics.setMethaneSlipPercent(1.5);
metrics.setFossilReferenceEmissionFactor(0.450);
metrics.calculate();

double carbonIntensity = metrics.getCarbonIntensityKgCO2PerMWh();
double netCarbon = metrics.getNetCarbonBalanceTCO2PerYear();
double eroi = metrics.getEnergyReturnOnInvestment();
String json = metrics.toJson();
```

## Concept Evaluation

`BioprocessConceptEvaluator` compares arbitrary process concepts on a consistent annual basis. It calculates net present
value, levelized product cost, and carbon intensity, while retaining mass closure, carbon closure, model fidelity, and
the evidence reference as qualification gates.

```java
BioprocessConceptEvaluator evaluator = new BioprocessConceptEvaluator();
evaluator.setEconomicBasis(0.10, 20);
evaluator.setClosureTolerance(0.001); // absolute fraction; 0.1%

ConceptCase concept = new ConceptCase("base configuration")
    .setAnnualProduct(4.0e6, "Nm3")
    .setEnergyMWhPerUnit(0.00997)
    .setProductPricePerUnit(0.80)
    .setCosts(12.0e6, 1.8e6)
    .setAnnualEmissionsTCO2Equivalent(800.0)
    .setClosure(dryMassClosure, carbonClosure)
    .setQualification(fidelity, prepared.getEvidenceReference());
evaluator.addConcept(concept);

List<ConceptResult> ranked =
    evaluator.getRankedResults(BioprocessConceptEvaluator.RankingMetric.NET_PRESENT_VALUE);
```

Ranking does not remove unqualified cases. Warnings remain attached to each result so users can see when a concept is
economically attractive but physically unclosed, screening-only, or unsupported by a recorded data source. Use
`BiorefineryCostEstimator` and `SustainabilityMetrics` to build the annual cost and emission inputs from the process
simulation.

---

## Pre-Built Biorefinery Modules

These modules extend `ProcessModule` and compose multiple equipment into
ready-to-use biorefinery process chains.

### BiogasToGridModule

Anaerobic digestion + biogas upgrading + compression + cooling for grid injection.

`getBiomethaneFlowNm3PerHour()` and the JSON field `biomethaneFlow_Nm3_per_hr` report the
upgrader product's total molar flow multiplied by 22.414 L/mol at 0 °C and 1 atm, converted to
Nm³/h. The product includes residual water. Compression and cooling conserve total moles.
Use `getBiomethaneOutStream().getFlowRate("kg/hr")` for mass flow.

```java
BiogasToGridModule module = new BiogasToGridModule("BTG-Plant");
module.setFeedStream(wasteStream);
module.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
module.setTotalSolidsFraction(0.25); // explicit; no hidden solids assumption
module.setUpgradingTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
module.setGridPressureBara(40.0);
module.setGridTemperatureC(25.0);
module.run();

StreamInterface biomethane = module.getBiomethaneOutStream();
```

`setFeedstock(BioFeedstock)` and `setDigestionModel(AnaerobicDigestionModel)` propagate the characterized basis and
selected fidelity to the internal digester. The module result map includes dry mass closure, carbon closure, model
fidelity, and the digester's `calculationWarnings` for use in concept-evaluation tables.

### GasificationSynthesisModule

Biomass gasification + syngas cooling + Fischer-Tropsch synthesis + product separation.

```java
GasificationSynthesisModule module = new GasificationSynthesisModule("GTL");
BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
module.setBiomass(wood, 5000.0);
module.setGasifierTemperatureC(850.0);
module.setFtReactorTemperatureC(220.0);
module.setFtConversion(0.5);   // requested CO conversion
module.setFtAlpha(0.90);       // chain growth probability
module.run();

double liquid = module.getFtLiquidFlowKgPerHr();      // C5+ products
double conversion = module.getActualFtConversion();   // below 0.5 if hydrogen ran out
```

**Synthesis model.** Paraffins and water are made with n CO + (2n+1) H2 → CnH2n+2 + n H2O. The chain growth
probability `ftAlpha` sets the products with the Anderson-Schulz-Flory distribution: chains with n carbon atoms get the
share n (1 − α)² αⁿ⁻¹ of the reacted carbon. C1 to C19 are separate components, and all heavier products are lumped as
`nC30`.

**Outlets.** The FT liquid holds the products with five or more carbon atoms (C5+), as with an ideal product recovery.
The tail gas holds everything else: unreacted hydrogen and CO, the nitrogen, CO2, H2S and water of the syngas, the C1 to
C4 products and the water made by the synthesis. The two outlets together have the mass of the syngas. The module stops
with an error if they differ by more than 1 %. Both streams are at the reactor temperature and pressure. A real
separator at reactor temperature gives less liquid, because naphtha and diesel are mostly vapour there. To size a
separator train, mix the two streams, cool the mixture and flash it.

**Results.** `ftConversion` is the CO conversion that the run used, and `ftConversionRequested` the one that was asked
for. When the hydrogen runs out first, `ftHydrogenLimited` is true and the conversion is lower. Wax needs about 2 mol
hydrogen per mol CO and methane needs 3, so syngas from air gasification (H2/CO about 1.2) reaches at most about 55 %
without a water-gas shift step. The module has no shift step.

### WasteToEnergyCHPModule

Anaerobic digestion + CHP engine for combined heat and power from waste.

```java
WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-Plant");
module.setFeedStream(wasteStream);
module.setSubstrateType(AnaerobicDigester.SubstrateType.SEWAGE_SLUDGE);
module.setElectricalEfficiency(0.38);
module.setThermalEfficiency(0.45);
module.setOperatingHoursPerYear(8000.0);
module.run();

double powerKW = module.getElectricalPowerKW();
double heatKW = module.getHeatOutputKW();
double co2 = module.getCO2EmissionsKgPerHr();
```

The module takes the mass flow from the feed stream and counts 25 % of it as solids. Results for food waste with the
default settings (37 °C, electrical efficiency 0.38, thermal efficiency 0.45, 8000 hours per year):

| Result | 1 t/h wet waste | 10 t/h wet waste |
|--------|-----------------|------------------|
| Methane | 82.8 Nm³/h | 828 Nm³/h |
| Electricity | 314 kW | 3,137 kW |
| Heat | 371 kW | 3,715 kW |
| CO₂ with the exhaust | 271 kg/h | 2,710 kg/h |
| Electricity per year | 2,510 MWh | 25,095 MWh |

The CO₂ is the sum of the CO₂ from burned methane and the CO₂ that was already in the biogas. All of it is biogenic, so
do not add it to fossil emissions. The exhaust stream holds the products of burning with exactly enough air. Excess air
and the water vapour in the biogas are not included.
