---
title: Power Generation Equipment
description: "Documentation for power generation equipment in NeqSim: gas turbines, steam turbines, HRSG, combined-cycle systems, fuel cells, wind turbines, and solar panels."
---

See [Integrated compression and power supply](integrated_compression_power.md)
for `CompressorPowerTrain`: common-shaft demand matched to direct turbine,
external motor/VFD or turbine-generator-motor supply, with conversion losses,
explicit shortfalls and supplied part-load heat-rate tables.

Documentation for power generation equipment in NeqSim, including gas turbines, steam turbines, HRSG, combined-cycle systems, fuel cells, wind turbines, and solar panels.

## Table of Contents
- [Overview](#overview)
- [Gas Turbine](#gas-turbine)
- [Steam Turbine](#steam-turbine)
- [HRSG](#hrsg)
- [Combined Cycle System](#combined-cycle-system)
- [Fuel Cell](#fuel-cell)
- [Wind Turbine](#wind-turbine)
- [Solar Panel](#solar-panel)
- [Battery Storage](#battery-storage)
- [Right-Sizing, Dispatch & Retrofit (gasturbine sub-package)](#right-sizing-dispatch--retrofit-gasturbine-sub-package)
- [Driver Performance Curves (driver sub-package)](#driver-performance-curves-driver-sub-package)
- [Usage Examples](#usage-examples)
- [Capacity Constraints and Optimization](#capacity-constraints-and-optimization)
- [Related Documentation](#related-documentation)

---

## Overview

**Location:** `neqsim.process.equipment.powergeneration`

The power generation package provides equipment models for converting chemical and renewable energy sources into electrical power:

| Equipment | Energy Source | Output |
|-----------|---------------|--------|
| `GasTurbine` | Fuel gas combustion | Electricity + heat |
| `SteamTurbine` | High-pressure steam | Electricity |
| `HRSG` | Gas turbine exhaust | Steam |
| `CombinedCycleSystem` | Fuel gas (GT + HRSG + ST) | Electricity (high efficiency) |
| `FuelCell` | Hydrogen + oxygen | Electricity + water |
| `WindTurbine` | Wind | Electricity |
| `SolarPanel` | Solar radiation | Electricity |
| `BatteryStorage` | Stored electricity | Electricity |

---

## Gas Turbine

The `GasTurbine` class models a simple cycle gas turbine with integrated air compression, combustion, and expansion.

The thermal-efficiency and power-demand modes use ISO 6976:1995 molar LCV
at the legacy 15.55 °C combustion reference. Energy rate is molar LCV
(J/mol) times fuel molar flow (mol/s); inverse mode sizes that molar flow.
This corrects the former pairing of a 0 °C calorific volume with 15 °C
standard-volume flow. The detailed Brayton-cycle enthalpy calculation retains
its 0 °C combustion reference. `GasTurbineUnit` already uses mass-basis
ISO 6976:1995 LCV at 15.55 °C and is unchanged.

### Class Hierarchy

```
TwoPortEquipment
└── GasTurbine
```

### Constructor

```java
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.stream.Stream;

// Basic constructor
GasTurbine turbine = new GasTurbine("GT-101");

// Constructor with fuel stream
GasTurbine turbine = new GasTurbine("GT-101", fuelGasStream);
```

### Key Properties

| Property | Description | Unit |
|----------|-------------|------|
| `combustionPressure` | Combustor pressure | bara |
| `airGasRatio` | Air to fuel ratio | - |
| `expanderIsentropicEfficiency` | Expander efficiency in the detailed cycle, default 0.88 (`setExpanderIsentropicEfficiency`) | 0-1 |
| `combustorPressureLossFraction` | Combustor pressure loss in the detailed cycle, default 0 (`setCombustorPressureLossFraction`) | 0-1 |
| `excessAirFactor` | Combustion-air excess over stoichiometric O₂ (`setExcessAirFactor`) | - |
| `power` | Net electrical power output | W |
| `heat` | Heat output | W |
| `compressorPower` | Air compressor power | W |
| `expanderPower` | Expander power | W |

### Example Usage

```java
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

// Create fuel gas
SystemInterface fuelGas = new SystemSrkEos(288.15, 25.0);
fuelGas.addComponent("methane", 0.90);
fuelGas.addComponent("ethane", 0.05);
fuelGas.addComponent("propane", 0.03);
fuelGas.addComponent("nitrogen", 0.02);
fuelGas.setMixingRule("classic");

Stream fuelStream = new Stream("Fuel Gas", fuelGas);
fuelStream.setFlowRate(1000.0, "kg/hr");

// Create gas turbine
GasTurbine turbine = new GasTurbine("Power Turbine", fuelStream);
turbine.combustionpressure = 2.5;   // bara (public field) - simplified low-pressure cycle
turbine.setExcessAirFactor(2.5);    // sizes combustion air so O2 is not depleted

// Run simulation
turbine.run();

// Results
System.out.println("Net power: " + turbine.getPower() / 1e6 + " MW");
System.out.println("Heat output: " + turbine.getHeat() / 1e6 + " MW");
System.out.println("Ideal air/fuel ratio: " + turbine.calcIdealAirFuelRatio());
```

> The detailed cycle sizes combustion air using the stoichiometric oxygen demand
> and `excessAirFactor` (default 2.5). It obtains the fuel lower heating value from
> ISO 6976 on a molar basis (kJ/mol), using the 0 C combustion reference to match
> the EOS sensible-enthalpy reference, then multiplies by mol/s and 1000 to obtain W.
> This avoids mixing volumetric calorific values with molar flows or inconsistent
> standard-volume references. Combustion changes the product composition before
> solving its enthalpy; a heat-capacity temperature estimate initializes that
> solve, and an unconverged combustion energy balance raises an exception.
>
> `getPower()` is positive net shaft output: recovered expander work minus air
> compressor work. `getHeat()` estimates positive heat recoverable by cooling the
> exhaust to 288.15 K. `getOutletStream()` contains the hot combustion exhaust
> leaving the expander so a downstream HRSG can recover that energy. The detailed
> cycle balances inlet sensible enthalpy plus fuel heat against shaft output and
> hot exhaust enthalpy; do not add recoverable heat again to that balance.
> It is a simplified complete-combustion
> model without dissociation or blade cooling.
> The optional specified-efficiency and power-demand modes retain their separate
> fuel-sizing convention and are not detailed-cycle performance predictions.

### Losses in the detailed cycle

The expander has an isentropic efficiency of 0.88 by default. The air compressor is ideal and the combustor has no
pressure loss until you set them:

```java
turbine.combustionpressure = 18.0;                     // bara
turbine.airCompressor.setIsentropicEfficiency(0.86);   // default 1.0
turbine.setExpanderIsentropicEfficiency(0.88);         // default 0.88
turbine.setCombustorPressureLossFraction(0.04);        // default 0
turbine.run();
```

NeqSim 3.32.0 and older have an ideal expander that cannot be changed. Methane at 1 kg/s, with a compressor efficiency
of 0.86 and no combustor loss, gives:

| Combustion pressure | Efficiency, ideal expander | Efficiency, expander 0.88 | Exhaust, ideal expander | Exhaust, expander 0.88 |
|---|---|---|---|---|
| 10 bara | 42.2 % | 33.9 % | 604 °C | 683 °C |
| 18 bara | 49.4 % | 39.1 % | 534 °C | 634 °C |
| 25 bara | 53.0 % | 41.5 % | 500 °C | 611 °C |

These values are not used when a thermal efficiency is specified. Blade cooling is not modelled, so the efficiency at
a high combustion pressure is still optimistic.

### Exhaust inventory and heat rate

Use both inlets for the balance. The default `combustion air` recipe is outdoor
air with 0.04 mol% CO₂ and 1.0 mol% H₂O, which is about 60 % relative humidity
at 15 °C. Its relative molar amounts are 0.78084 N₂, 0.20946 O₂, 0.0004 CO₂ and
0.01 H₂O before normalization. Argon is left out. Read the actual inlet from
`turbine.airStream`. NeqSim 3.32.0 and older have 2.9 mol% CO₂ and 8.9 mol% H₂O
in this recipe, which gives far too much CO₂ in the exhaust.

Set another air temperature and humidity before the run:

```java
turbine.setAmbientAir(30.0, "C", 0.80);   // temperature, unit, relative humidity 0 to 1
turbine.run();
```

The temperature must be from -60 to 60 °C. Below 0 °C the humidity is relative to
ice. The air pressure stays 1 atm. For another air composition, make a stream with
that air and assign it to `turbine.airStream` before running.

For complete methane combustion, subtract the air inlet CO₂ rate from the
exhaust CO₂ rate to obtain the CO₂ formed from methane. Likewise the net water
production is twice the methane molar rate. Compare exhaust mass with the sum
of fuel and actual air mass rates. A dry 79/21 assumption based on nitrogen
alone misses both incoming CO₂ and water.

After a successful detailed run, `getThermalEfficiency()` gives the net shaft
power divided by the same fuel LHV rate used by the combustor. For positive
efficiency, `getHeatRate()` returns 3600 divided by that efficiency in kJ/kWh.
Before a result is available in detailed mode these return zero and NaN.
Use `getSpecifiedThermalEfficiency()` to read the input alone. It remains
zero in detailed mode, so rerunning the turbine cannot activate a simple-cycle
override. A positive specified efficiency or heat rate retains precedence.

---

## Steam Turbine

The `SteamTurbine` class models isentropic expansion of high-pressure steam to produce power. Outlet conditions are computed via PS-flash (isentropic) followed by PH-flash (actual) using the specified isentropic efficiency.

### Class Hierarchy

```
TwoPortEquipment
└── SteamTurbine
```

### Constructor

```java
import neqsim.process.equipment.powergeneration.SteamTurbine;

// Basic constructor
SteamTurbine st = new SteamTurbine("ST-100");

// Constructor with inlet steam stream
SteamTurbine st = new SteamTurbine("ST-100", steamStream);
```

### Key Properties

| Property | Setter | Default | Unit |
|----------|--------|---------|------|
| `outletPressure` | `setOutletPressure(p)` / `setOutletPressure(p, "bara")` | 1.01325 | bara |
| `isentropicEfficiency` | `setIsentropicEfficiency(e)` | 0.85 | 0-1 |
| `numberOfStages` | `setNumberOfStages(n)` | 1 | - |
| `power` | (result) | - | W |

### Example Usage

```java
import neqsim.process.equipment.powergeneration.SteamTurbine;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

// Create superheated steam
SystemInterface steam = new SystemSrkEos(273.15 + 450.0, 40.0);
steam.addComponent("water", 1.0);
steam.setMixingRule("classic");

Stream steamFeed = new Stream("HP Steam", steam);
steamFeed.setFlowRate(50000.0, "kg/hr");

// Create steam turbine
SteamTurbine turbine = new SteamTurbine("ST-100", steamFeed);
turbine.setOutletPressure(0.05, "bara");
turbine.setIsentropicEfficiency(0.88);
turbine.run();

System.out.println("Power output: " + turbine.getPower("MW") + " MW");
```

---

### Checking combined-cycle balances

- For complete oxidation, `CombustionEmissionsCalculator.getMeasuredValue("kg/hr")` reports total flue-gas CO2.
  Each mole of feed carbon contributes one mole of CO2, including CO2 already present.
  The result is NaN if a component with nonzero abundance lacks elemental data.
- When modelling a steam generator with a two-stream `HeatExchanger`, call
  `setThermalEffectiveness(0.8)` to transfer 80% of the limiting duty in the steady
  effectiveness-NTU calculation. Calling `setUAvalue(...)` restores UA-based calculation.
  The entropy generation rate is the sum of both outlet entropy rates minus both inlet rates.
  Heat passes between streams inside this boundary, so adding a separate duty term counts it twice.
- For an adiabatic `SteamTurbine`, check that positive shaft power equals the enthalpy rate drop.
  The entropy rate increase gives entropy generation, and the stream exergy change is
  minus shaft power minus ambient temperature in kelvin times entropy generation.
  Read the calculated outlet directly. At saturation, temperature and pressure alone cannot determine quality.
- `GibbsReactor` lacks a common reference for reacting entropy and chemical exergy.
  Its entropy production, exergy change and exergy destruction return NaN, which propagates
  through summed plant balances. Check for finite totals before reporting plant efficiency.

## HRSG

The `HRSG` (Heat Recovery Steam Generator) class models counter-current heat exchange between hot gas turbine exhaust and a water/steam loop. It calculates the heat transferred and the steam production rate for given steam conditions.

### Pinch-point model (single pressure level)

Steam, saturated-liquid and feedwater enthalpies are taken from IAPWS-IF97
(`neqsim.thermo.util.steam.Iapws_if97`). The flue-gas side uses the inlet stream's
equation of state. Steam production is limited by the evaporator pinch:

1. Hot section (superheater + evaporator): the gas can only be cooled to
   $T_{sat}(p_{steam}) + \Delta T_{pinch}$, so
   $Q_{hot} = \varepsilon \, [H_{gas}(T_{in}) - H_{gas}(T_{sat} + \Delta T_{pinch})]$ and
   $\dot m_s = Q_{hot} / (h_{steam} - h_{f,sat})$. The effectiveness $\varepsilon$ is 1.0 by default,
   so the boiler reaches the pinch that was set.
2. Economiser: $Q_{eco} = \dot m_s (h_{f,sat} - h_{fw})$. The gas outlet temperature
   follows from a PH flash.
3. If the gas would leave below $T_{fw} + \Delta T_{approach}$, the total duty is limited to
   cooling the gas to that temperature, and $\dot m_s = Q / (h_{steam} - h_{fw})$
   (`getPinchLimited()` is then `false`).
4. A steam temperature setpoint above $T_{gas,in} - \Delta T_{approach}$ is capped, with a warning.
   No steam is produced when $T_{gas,in} \le T_{sat} + \Delta T_{pinch}$.
   Supercritical steam pressures have no evaporator, so only the stack limit applies.

> **Behaviour change:** before this model the gas was cooled straight to
> feedwater temperature plus approach and steam enthalpies came from rough correlations.
> That overstated recovered heat and steam flow. For 90 kg/s of 505 °C exhaust producing 25 bara,
> 400 °C steam from 50 °C feedwater with a 12 K pinch, and the effectiveness of 0.85 that was then the default, the steam flow drops from 11.8 kg/s to 10.1 kg/s (duty 37.0 MW to 30.6 MW, stack 134 °C to 200 °C).

> **Behaviour change:** the default effectiveness of `HRSG` and `CombinedCycleSystem` is now 1.0, before 0.85.
> The old default was applied on top of the pinch, so the case above had an actual pinch of 53 K where 12 K was set.
> It now gives 11.9 kg/s of steam (duty 36.0 MW, stack 144 °C) with a pinch of 12 K. Models that set the
> effectiveness are unchanged. Set 0.85 to get the earlier default results.

An effectiveness below 1.0 means that the steam takes up only that fraction of the available heat. The rest stays in
the gas and leaves with it, so it is not a heat loss to the surroundings. `getActualPinchTemperature()` returns the
pinch that was obtained. It is larger than the pinch that was set when the effectiveness is below 1.0 or when
the stack limit governs. `setEffectiveness` refuses values outside 0 to 1, and `setPinchTemperature` refuses
negative values.

### Class Hierarchy

```
TwoPortEquipment
└── HRSG
```

### Constructor

```java
import neqsim.process.equipment.powergeneration.HRSG;

// Basic constructor
HRSG hrsg = new HRSG("HRSG-1");

// Constructor with hot gas inlet (gas turbine exhaust)
HRSG hrsg = new HRSG("HRSG-1", gasTurbineExhaust);
```

### Key Properties

| Property | Setter | Default | Unit |
|----------|--------|---------|------|
| `steamPressure` | `setSteamPressure(p)` | 40.0 | bara |
| `steamTemperature` | `setSteamTemperature(t)` / `setSteamTemperature(t, "C")` | 400 C | K |
| `feedWaterTemperature` | `setFeedWaterTemperature(t)` / `setFeedWaterTemperature(t, "C")` | 60 C | K |
| `approachTemperature` | `setApproachTemperature(dT)` | 15.0 | K |
| `pinchTemperature` | `setPinchTemperature(dT)` | 10.0 | K |
| `effectiveness` | `setEffectiveness(e)` | 1.0 | 0-1 |

### Results

| Method | Returns | Unit |
|--------|---------|------|
| `getHeatTransferred()` / `getHeatTransferred("MW")` | Heat to steam | W / MW |
| `getSteamFlowRate()` / `getSteamFlowRate("kg/hr")` | Steam production | kg/s / kg/hr |
| `getSteamOutletStream()` | Connectable IF97 water/steam outlet | Stream |
| `getGasOutletTemperature()` | Gas stack temperature | K |
| `getSteamSaturationTemperature()` | IF97 saturation temperature at steam pressure | K |
| `getPinchLimited()` | `true` when the evaporator pinch limits steam production | - |
| `getActualPinchTemperature()` | Pinch obtained in the run; NaN without steam or at supercritical pressure | K |
| `getEffectiveSteamTemperature()` | Steam temperature used after capping | K |

Connect `new SteamTurbine("ST-1", hrsg.getSteamOutletStream())` downstream
of the HRSG in the same `ProcessSystem`. The steam stream retains its identity
when the gas-turbine load changes. The HRSG publishes zero steam mass flow when
there is insufficient heat, and the turbine then produces zero shaft power.
The gas side continues to use `getOutletStream()`. Feedwater is specified by
temperature and boiler pressure for the IF97 heat balance.

### Example Usage

```java
HRSG hrsg = new HRSG("HRSG-1", turbine.getOutletStream());
hrsg.setSteamPressure(40.0);
hrsg.setSteamTemperature(400.0, "C");
hrsg.setFeedWaterTemperature(50.0, "C");
hrsg.setApproachTemperature(15.0);
hrsg.setPinchTemperature(10.0);
hrsg.run();

double heatMW = hrsg.getHeatTransferred("MW");
double steamKgHr = hrsg.getSteamFlowRate("kg/hr");
double tSatK = hrsg.getSteamSaturationTemperature();
boolean pinchLimited = hrsg.getPinchLimited();
```

The pinch, energy-balance and no-steam cases are verified in `HRSGTest`.

---

## Combined Cycle System

The combined cycle uses the fuel power already calculated by its gas turbine. The detailed
combustor multiplies the ISO 6976 molar lower heating value at the 0 °C combustion reference
by 1000 J/kJ and the fuel flow in mol/s. For 1 kg/s of methane this gives about 50.04 MW.
`getOverallEfficiency()` divides total net power by this input. The volumetric `Stream.LCV()`
requires a matching reference volume flow and cannot be multiplied by a molar rate.

The `CombinedCycleSystem` class integrates a `GasTurbine`, `HRSG`, and `SteamTurbine` into a single equipment unit. It models the full gas turbine combined cycle (GTCC) workflow:

1. Fuel gas combustion in the gas turbine
2. Exhaust heat recovery in the HRSG to produce steam
3. Steam expansion through the steam turbine

### Class Hierarchy

```
TwoPortEquipment
└── CombinedCycleSystem  (composes GasTurbine + HRSG + SteamTurbine)
```

### Constructor

```java
import neqsim.process.equipment.powergeneration.CombinedCycleSystem;

CombinedCycleSystem cc = new CombinedCycleSystem("CC-Plant");
CombinedCycleSystem cc = new CombinedCycleSystem("CC-Plant", fuelGasStream);
```

### Key Properties

| Property | Setter | Default | Unit |
|----------|--------|---------|------|
| `combustionPressure` | `combustionpressure` (public field) | 2.5 | bara |
| `steamPressure` | `setSteamPressure(p)` | 40.0 | bara |
| `steamTemperature` | `setSteamTemperature(t, "C")` | 400.0 | C |
| `steamTurbineEfficiency` | `setSteamTurbineEfficiency(e)` | 0.85 | 0-1 |
| `steamCondensorPressure` | `setSteamCondensorPressure(p)` | 0.05 | bara |
| `hrsgApproachTemperature` | `setHrsgApproachTemperature(dT)` | 15.0 | K |
| `hrsgEffectiveness` | `setHrsgEffectiveness(e)` | 1.0 | 0-1 |

### Results

| Method | Returns | Unit |
|--------|---------|------|
| `getTotalPower()` / `getTotalPower("MW")` | Combined GT + ST power | W / MW |
| `getGasTurbinePower()` | GT contribution | W |
| `getSteamTurbinePower()` | ST contribution | W |
| `getOverallEfficiency()` | LHV thermal efficiency | 0-1 |
| `getFuelEnergyInput()` | Fuel energy (LHV) | W |
| `toJson()` | Full results JSON | String |

### Example Usage

```java
CombinedCycleSystem cc = new CombinedCycleSystem("CC-1", fuelStream);
cc.setCombustionPressure(15.0);
cc.setSteamPressure(40.0);
cc.setSteamTemperature(400.0, "C");
cc.setSteamTurbineEfficiency(0.85);
cc.run();

System.out.println("Total power: " + cc.getTotalPower("MW") + " MW");
System.out.println("GT power: " + cc.getGasTurbinePower() / 1e6 + " MW");
System.out.println("ST power: " + cc.getSteamTurbinePower() / 1e6 + " MW");
System.out.println("Efficiency: " + cc.getOverallEfficiency() * 100 + "%");
System.out.println(cc.toJson());
```

---

## Fuel Cell

### Class Hierarchy

```
TwoPortEquipment
└── FuelCell
```

### Constructor

```java
import neqsim.process.equipment.powergeneration.FuelCell;

// Basic constructor
FuelCell cell = new FuelCell("FC-101");

// Constructor with fuel and oxidant streams
FuelCell cell = new FuelCell("FC-101", hydrogenStream, airStream);
```

### Key Properties

| Property | Description | Unit |
|----------|-------------|------|
| `efficiency` | Electrical efficiency | 0-1 |
| `power` | Electrical power output | W |
| `heatLoss` | Heat loss to environment | W |

### Example Usage

```java
import neqsim.process.equipment.powergeneration.FuelCell;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

// Create hydrogen fuel stream
SystemInterface h2Fluid = new SystemSrkEos(298.15, 5.0);
h2Fluid.addComponent("hydrogen", 1.0);
h2Fluid.setMixingRule("classic");

Stream hydrogenFeed = new Stream("Hydrogen", h2Fluid);
hydrogenFeed.setFlowRate(10.0, "kg/hr");

// Create air stream
SystemInterface airFluid = new SystemSrkEos(298.15, 1.01325);
airFluid.addComponent("nitrogen", 0.79);
airFluid.addComponent("oxygen", 0.21);
airFluid.setMixingRule("classic");

Stream airFeed = new Stream("Air", airFluid);
airFeed.setFlowRate(100.0, "kg/hr");

// Create fuel cell
FuelCell fuelCell = new FuelCell("SOFC", hydrogenFeed, airFeed);
fuelCell.setEfficiency(0.55);

// Run simulation
fuelCell.run();

// Results
System.out.println("Electrical power: " + fuelCell.getPower() / 1000 + " kW");
System.out.println("Heat loss: " + fuelCell.getHeatLoss() / 1000 + " kW");
```

---

## Wind Turbine

The `WindTurbine` class models wind power generation based on wind speed and turbine characteristics.

### Constructor

```java
import neqsim.process.equipment.powergeneration.WindTurbine;

WindTurbine turbine = new WindTurbine("WT-01");
turbine.setWindSpeed(12.0);          // m/s
turbine.setRotorArea(11310.0);       // m² (e.g. pi * 60² for 120m diameter)
turbine.setPowerCoefficient(0.45);   // Betz limit max ~0.593
```

### Key Properties

| Property | Description | Unit |
|----------|-------------|------|
| `windSpeed` | Wind velocity | m/s |
| `rotorArea` | Rotor swept area | m² |
| `powerCoefficient` | Aerodynamic efficiency (Cp) | 0-0.593 (Betz limit) |
| `airDensity` | Air density | kg/m³ |
| `power` | Electrical power output | W |

---

## Solar Panel

The `SolarPanel` class models photovoltaic power generation.

### Constructor

```java
import neqsim.process.equipment.powergeneration.SolarPanel;

SolarPanel panel = new SolarPanel("PV-Array");
panel.setPanelArea(1000.0);        // m²
panel.setIrradiance(800.0);        // W/m²
panel.setEfficiency(0.20);
```

### Key Properties

| Property | Description | Unit |
|----------|-------------|------|
| `panelArea` | Total panel area | m² |
| `irradiance` | Solar radiation | W/m² |
| `efficiency` | Panel efficiency | 0-1 |
| `power` | Electrical power output | W |

---

## Battery Storage

**Location:** `neqsim.process.equipment.battery`

The `BatteryStorage` class models electrical energy storage systems.

### Constructor

```java
import neqsim.process.equipment.battery.BatteryStorage;

BatteryStorage battery = new BatteryStorage("BESS-01");
battery.setCapacity(3.6e11);         // Joules (= 100 MWh)
// Note: charge/discharge efficiencies are internal (default 0.95 each)
```

### Key Properties

| Property | Description | Unit |
|----------|-------------|------|
| `capacity` | Total energy capacity | J |
| `stateOfCharge` | Current energy level | J |
| `stateOfChargeFraction` | SOC as fraction | 0-1 |

### Operations

```java
battery.charge(25e6, 2.0);         // charge at 25 MW for 2 hours
double delivered = battery.discharge(25e6, 1.0);  // discharge at 25 MW for 1 hour
double soc = battery.getStateOfChargeFraction();   // 0-1
```

---

## Right-Sizing, Dispatch & Retrofit (gasturbine sub-package)

For late-life turndown, fleet right-sizing, dispatch with N+1 reserve, and
retrofit NPV / CO₂-avoided studies, use the catalog-driven classes under
`neqsim.process.equipment.powergeneration.gasturbine`. These complement the
legacy `GasTurbine` class above: use the legacy class when you need full
thermodynamic GT + HRSG integration; use this sub-package when the question
is *“which turbines, how many, and at what load over 20 years?”*

| Class | Purpose |
|-------|---------|
| `GasTurbineCatalog` | Bundled `gas_turbine_catalog.csv` (14 aero + industrial models: LM2500, LM2500PLUS_G4, LM6000PF/PG, RB211_6562, Trent 60, SGT-700/750, Centaur 50, Taurus 60/70, Mars 100, Titan 130/250) |
| `GasTurbineSpec` | Immutable rating point (rated MW, ISO heat rate, exhaust flow/T, NOx, mass) |
| `GasTurbinePerformanceMap` | Part-load + ambient correction (straight fuel line with 20 % idle fuel for aero and 14 % for industrial, min-load fraction) |
| `GasTurbineDegradation` | Recoverable + non-recoverable fouling vs fired hours, water-wash and overhaul reset |
| `GasTurbineEmissions` | CO₂ from the carbon of every fuel component, NOx, methane slip. Carbon that is not known gives an error, see below |
| `CO2TaxSchedule` | Loads `co2_tax_norway.csv` (2020–2040 NOK/tonne, CO₂ tax + EU ETS), linear interpolation |
| `GasTurbineUnit` | `TwoPortEquipment` — runs inside a `ProcessSystem`, accepts fuel `Stream`, aggregates `Compressor` shaft load via `addPowerConsumer` |
| `TurbineDispatchOptimizer` | Selects the least-cost feasible enumerated on/off combination (≤8 units; heuristic merit order above) with static N+1 capacity screening |
| `LateLifeRetrofitStudy` | Year-by-year NPV / CO₂-avoided / payback for baseline vs retrofit fleet over a declining demand profile |

`GasTurbineUnit`, `GasTurbineVendorPerformance` and `FlareStack` count the atoms in the fuel with the same class,
`neqsim.thermo.atomelement.MoleculeAtoms`. It uses the formula in the component database when that agrees with the molar
mass, then the element table. A TBP or plus fraction counts as the alkane with the same molar mass, so its name does not
matter. The two gas turbine classes stop with an error that names the component when its carbon is not known. For a
component you define yourself, set the molar mass and call `setFormulae`, or add it as a TBP fraction. A component is
left out only when it can hold less than 1e-6 carbon atoms for each molecule of fuel.

### Catalog & site-corrected available power

```java
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineCatalog;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineSpec;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;

GasTurbineSpec spec = GasTurbineCatalog.get("LM2500");
GasTurbineUnit gt = new GasTurbineUnit("GT-A", fuelStream, spec);
gt.setAmbientTemperatureK(273.15 + 30.0);   // hot-day derate
gt.setDemandedPower(15.0e6);                 // 15 MW shaft
gt.run(UUID.randomUUID());
double availMW = gt.getAvailablePowerW() / 1.0e6;
double load    = gt.getLoadFraction();
double co2Tph  = gt.getCO2EmissionKgPerS() * 3.6;
```

### Linking turbine shaft to compressor demand

For a direct transient train, first run a steady case with equal compressor
speeds and the driver after its loads. Call `configureShaft` with rated,
minimum and maximum rpm, **driver-only** inertia (kg m²), fractional droop
and full valve strokes per second. Set the turbine's `calculateSteadyState`
to false. Keep the loads algebraic and disable independent speed solvers
and speed controllers. Each transient step uses the latest compressor power,
adds rotor inertias, integrates kinetic energy on `MechanicalShaft`, then
broadcasts one speed for the next step. The normalized fuel command limits
map load; available torque is constant below rated speed and power is
constant above rated speed at fixed ambient. This is a screening model,
not a vendor governor or an anti-surge controller. Resolve the governor
and trip crossings with short steps. `trip()` or crossing either speed
limit cuts fuel until reconfiguration; coastdown is not clamped at minimum.

For `JsonProcessBuilder`, use unit type `GasTurbineUnit`, `inlet` for fuel,
`catalogModel`, and optional `compressors` (array of preceding machine names).
A name and type alone declare an unconfigured unit for `autoRun: false`;
provide the catalogue model before running and at least one compressor for a shaft.
Optional unit-level `shaft` enables dynamics with numeric `ratedRpm`,
`minRpm`, `maxRpm`, `inertiaKgM2`, `droop` and `strokeRatePerS`.

Use `getExhaustStream()` for heat recovery, **not** the legacy consumed-fuel
`getOutletStream()`. `getAirInletStream()` returns calculated 21 mol % oxygen
dry air. Wet exhaust assumes complete CHON combustion, no trace pollutants,
ambient pressure and catalogue exhaust mass and temperature. Size the inlet
to `getFuelMassFlowKgPerHr()`; the unit never changes a shared feed.
Process reports show actual supply mismatches and use negative shaft work
for generation. Matching shaft tags identify common drives across sheets.
`getUnrecoveredPowerW()` is the signed LHV remainder after work and sensible
exhaust heat (configured constant Cp); a negative value flags inconsistent
map assumptions. The reported combustion duty uses the simulator enthalpy
reference and is inferred, not an independent heat-rate check.

Each `GasTurbineUnit` sums the live shaft demand from any number of
`Compressor` objects in the same flowsheet — the dispatcher reads it on
every `run()`:

```java
ProcessSystem plant = new ProcessSystem();
plant.add(exportCompressor);     // existing Compressor
plant.add(injectionCompressor);
GasTurbineUnit gt = new GasTurbineUnit("GT-A", fuelStream,
        GasTurbineCatalog.get("LM2500"));
gt.addPowerConsumer(exportCompressor);
gt.addPowerConsumer(injectionCompressor);
plant.add(gt);
plant.run();   // gt aggregates Compressor.getPower() automatically
```

### Closing the loop: feeding the available-power limit back to compressors

By default the link above is **one-way** — the turbine reads compressor shaft
power but does not constrain it. Enable `setEnforcePowerLimit(true)` to close
the loop: on every `run()` the unit distributes its site-corrected
`getAvailablePowerW()` across the attached compressors (in proportion to their
current demand) and installs each share as a
[`GasTurbineDriver`](#driver-performance-curves-driver-sub-package) performance
curve on the compressor via `Compressor.setDriverCurve(...)`. Because the
per-compressor caps sum to the turbine available power, the capacity /
bottleneck framework then enforces **Σ compressor power ≤ turbine available
power** automatically.

```java
GasTurbineUnit gt = new GasTurbineUnit("GT-A", fuelStream,
        GasTurbineCatalog.get("LM2500"));
gt.addPowerConsumer(exportCompressor);
gt.addPowerConsumer(injectionCompressor);
gt.setAmbientTemperatureK(273.15 + 30.0);   // hot-day derate shrinks the budget
gt.setEnforcePowerLimit(true);              // opt-in: cap the compressors
plant.add(gt);
plant.run();

if (gt.isOverloaded()) {
    System.out.println("Shortfall: " + gt.getPowerShortfallW() / 1e6 + " MW");
}
// Per-machine power budget actually installed on each compressor:
gt.getPowerAllocationW().forEach((name, watts) ->
        System.out.println(name + " allocated " + watts / 1e6 + " MW"));
// Each compressor now reports a finite capacity limit from its driver curve:
double capMW = exportCompressor.getCapacityMax() / 1e6;
```

> The default (`enforcePowerLimit = false`) preserves the historical
> snapshot-only behaviour, so existing dispatch and right-sizing studies are
> unaffected. Turn it on when you want the turbine's installed/derated power to
> act as a hard ceiling for the compression train in capacity and
> debottlenecking analysis.

### Fleet dispatch with N+1 redundancy

With `setRequireNplusOne(true)`, both dispatch paths require a standby
unit **and** enough site-corrected capacity, including the standby fleet,
to meet demand after losing the largest running turbine. For example,
30 + 30 + 5 MW cannot meet a 45 MW N+1 demand: only 35 MW survives
the loss of either 30 MW machine. Actual ambient and degradation
deratings are included. For a feasible dispatch, including when the N+1
constraint is disabled, read `spareAvailablePowerW`,
`postContingencyAvailablePowerW`, and `nPlusOneMarginW` (all W;
a negative margin indicates a capacity shortfall). The selected units
have their actual running/stopped duties applied.

This is a static capacity screen assuming all candidate turbines are
serviceable and standby machines can eventually start and share load.
It is not a spinning-reserve, response-time, frequency-transient,
or post-trip minimum stable load qualification. A fixed percentage reserve
is a separate criterion and can select a different fleet.

```java
import neqsim.process.equipment.powergeneration.gasturbine.TurbineDispatchOptimizer;

List<GasTurbineUnit> fleet = Arrays.asList(gt1, gt2, gt3);
TurbineDispatchOptimizer disp = new TurbineDispatchOptimizer(
        /*fuelPriceNOKPerKg*/ 4.5,
        /*co2CostNOKPerTonne*/ 1500.0);
disp.setRequireNplusOne(true);
TurbineDispatchOptimizer.DispatchResult r = disp.dispatch(fleet, 18.0e6);
if (r.feasible) {
    System.out.println(r.summary());   // running units, load, NOK/hr
}
```

### Retrofit NPV vs baseline

```java
import neqsim.process.equipment.powergeneration.gasturbine.CO2TaxSchedule;
import neqsim.process.equipment.powergeneration.gasturbine.LateLifeRetrofitStudy;

double[] demandMW = new double[20];
for (int i = 0; i < 20; i++) demandMW[i] = Math.max(8.0, 56.0 - i * 2.0);

LateLifeRetrofitStudy study = new LateLifeRetrofitStudy(
        baselineFleet,    // e.g. 2x LM6000PF
        retrofitFleet,    // e.g. 3x SGT-700
        demandMW,
        /*startYear*/ 2026,
        CO2TaxSchedule.loadDefault(),
        /*fuelPriceNOKPerKg*/ 4.5);
study.setRetrofitCapexMNOK(800.0);
study.setDiscountRate(0.08);
study.setAnnualOperatingHours(8000);
LateLifeRetrofitStudy.RetrofitResult res = study.run();
System.out.println("NPV (MNOK):      " + res.npvMNOK);
System.out.println("CO2 avoided (t): " + res.totalCO2AvoidedTonne);
System.out.println("Payback (yr):    " + res.simplePaybackYear);
```

### End-to-end notebooks

The [Gas Turbine & Compressor Driver Coupling](https://nbviewer.org/github/equinor/neqsim/blob/master/examples/notebooks/gas_turbine_compressor_driver.ipynb)
notebook is a focused, runnable introduction to the three abstractions on this
page: the `GasTurbine` Brayton-cycle thermo model (Part A), the catalog-driven
`GasTurbineUnit` accounting wrapper that caps a compressor train (Part B), and
a standalone `GasTurbineDriver` capacity ceiling with ambient derating (Part C).

The [Gas Turbine 20-Year Right-Sizing and Retrofit](https://nbviewer.org/github/equinor/neqsim/blob/master/examples/notebooks/gas_turbine_rightsizing_20yr.ipynb)
notebook walks through a complete late-life study:

1. Build a 50 MMSCFD export-compression train and link it to a `GasTurbineUnit`.
2. Sweep ambient temperature × load to map site-corrected available power.
3. Apply `GasTurbineDegradation` over fired hours and overhauls.
4. Dispatch a 3-unit fleet with `TurbineDispatchOptimizer` against an annual
   load-duration curve.
5. Run `LateLifeRetrofitStudy` with `CO2TaxSchedule.loadDefault()` to compare
   baseline (2 × LM6000PF) vs retrofit (3 × SGT-700) on NPV, payback, and CO₂
   avoided.
6. Layer an HRSG + steam-turbine bottoming cycle on the retrofit fleet to
   evaluate a combined-cycle alternative.
7. Replace the synthetic decline with a reservoir + Beggs-Brills riser +
   flowline model so the compressor suction — and therefore the shaft
   demand — is driven by reservoir physics.

The full skill reference lives at
[.github/skills/neqsim-power-generation/SKILL.md](https://github.com/equinor/neqsim/blob/master/.github/skills/neqsim-power-generation/SKILL.md).

---

## Driver Performance Curves (driver sub-package)

A `Compressor` can be given a richer **driver performance curve** from
`neqsim.process.equipment.compressor.driver`. Unlike the simpler enum-based
`CompressorDriver`, the `DriverCurve` family models speed-dependent available
power **with ambient-temperature and altitude derating**, and feeds that
derated limit into `Compressor.getCapacityMax()` for capacity and bottleneck
analysis.

| Class | Models |
|-------|--------|
| `DriverCurve` | Interface (extends `Serializable`) — available power, torque, efficiency vs speed |
| `DriverCurveBase` | Shared base: rated power/speed, ISO ambient, overspeed limit |
| `GasTurbineDriver` | Ambient + altitude derating, part-load efficiency, fuel consumption |
| `ElectricMotorDriver` | Constant-torque (VFD) or fixed-speed characteristics |
| `SteamTurbineDriver` | Steam flow from steam conditions, efficiency and extraction. Available power depends on speed, not on steam conditions |

### Attaching a driver curve to a compressor

```java
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.driver.GasTurbineDriver;

Compressor exportCompressor = new Compressor("Export", suctionStream);
exportCompressor.setOutletPressure(120.0);

// 20 MW gas-turbine driver, 35% design efficiency
GasTurbineDriver driver = new GasTurbineDriver(20000.0, 0.35); // kW, fraction
driver.setAmbientTemperature(30.0);   // hot-day derate
exportCompressor.setDriverCurve(driver);
exportCompressor.run();

// getCapacityMax() now uses the derated driver curve (highest priority)
double capMW = exportCompressor.getCapacityMax() / 1e6;
double availMW = driver.getAvailablePower(driver.getRatedSpeed()) / 1000.0; // kW->MW
boolean ok = driver.canSupplyPower(exportCompressor.getPower("kW"),
        driver.getRatedSpeed());
```

**Fuel at part load.** The fuel of `GasTurbineDriver` follows a straight line in load: 20 % of the full load fuel when idling, and the rest follows the load. With
30 MW, 38 % efficiency and 50 MJ/kg fuel this gives:

| Load | Fuel | Efficiency |
|---|---|---|
| 100 % | 5,684 kg/hr | 38.0 % |
| 75 % | 4,547 kg/hr | 35.6 % |
| 50 % | 3,411 kg/hr | 31.7 % |
| 30 % | 2,501 kg/hr | 25.9 % |

Use `setEfficiencyCurve(a, b, c)` for a vendor curve. `getFuelConsumption` throws an `IllegalArgumentException` when the
power is more than 120 % of the available power, or when the speed is outside the range of the turbine. For fuel and CO2
studies, use `GasTurbineUnit`, which also has ambient corrections, emissions and vendor tables.

`getCapacityMax()` resolves the limit in priority order:

1. **`DriverCurve`** (`getDriverCurve()`) — derated available power at the
   current/rated speed, if set.
2. **`CompressorDriver`** speed-dependent max-power curve (if speed is set).
3. **Mechanical design** maximum power.
4. **`CompressorDriver`** rated power with a 10% overload margin.

This is the same curve type that `GasTurbineUnit.setEnforcePowerLimit(true)`
installs automatically on each driven compressor (see
[Closing the loop](#closing-the-loop-feeding-the-available-power-limit-back-to-compressors)),
so a gas turbine's installed/derated power becomes a hard ceiling for its
compression train.

---

## Usage Examples

### Combined Heat and Power (CHP) System

```java
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.powergeneration.HRSG;

ProcessSystem chpSystem = new ProcessSystem("CHP Plant");

// Create fuel gas stream
Stream fuelGas = new Stream("Fuel", fuelFluid);
fuelGas.setFlowRate(500.0, "kg/hr");
chpSystem.add(fuelGas);

// Gas turbine
GasTurbine turbine = new GasTurbine("GT", fuelGas);
turbine.combustionpressure = 12.0;
chpSystem.add(turbine);

// Heat recovery steam generator
HRSG hrsg = new HRSG("HRSG", turbine.getOutletStream());
hrsg.setSteamPressure(20.0);
hrsg.setSteamTemperature(250.0, "C");
hrsg.setApproachTemperature(15.0);
chpSystem.add(hrsg);

// Run
chpSystem.run();

// Calculate efficiency
double electricalPower = turbine.getPower();
double thermalPower = hrsg.getHeatTransferred();
double fuelInput = fuelGas.getFlowRate("kg/hr") * 50e6 / 3600;  // LHV ~ 50 MJ/kg

double electricalEff = electricalPower / fuelInput;
double totalEff = (electricalPower + thermalPower) / fuelInput;

System.out.println("Electrical efficiency: " + electricalEff * 100 + "%");
System.out.println("Total CHP efficiency: " + totalEff * 100 + "%");
System.out.println("Steam production: " + hrsg.getSteamFlowRate("kg/hr") + " kg/hr");
```

### Combined Cycle Power Plant

```java
import neqsim.process.equipment.powergeneration.CombinedCycleSystem;

// One-call combined cycle with internal GT + HRSG + ST
CombinedCycleSystem ccPlant = new CombinedCycleSystem("GTCC", fuelGasStream);
ccPlant.setCombustionPressure(15.0);
ccPlant.setSteamPressure(40.0);
ccPlant.setSteamTemperature(400.0, "C");
ccPlant.setSteamTurbineEfficiency(0.85);
ccPlant.run();

System.out.println("Total power: " + ccPlant.getTotalPower("MW") + " MW");
System.out.println("GT power: " + ccPlant.getGasTurbinePower() / 1e6 + " MW");
System.out.println("ST power: " + ccPlant.getSteamTurbinePower() / 1e6 + " MW");
System.out.println("Overall efficiency: " + ccPlant.getOverallEfficiency() * 100 + "%");
```

### Hybrid Renewable System

```java
// Solar + Wind + Battery system
SolarPanel solar = new SolarPanel("PV");
solar.setPanelArea(5000.0);
solar.setIrradiance(600.0);
solar.setEfficiency(0.18);

WindTurbine wind = new WindTurbine("Wind");
wind.setWindSpeed(8.0);
wind.setRotorArea(5027.0);  // ~80m diameter

BatteryStorage battery = new BatteryStorage("Battery");
battery.setCapacity(3.6e10);  // 10 MWh in Joules

// Calculate total renewable generation
solar.run();
wind.run();

double totalGeneration = solar.getPower() + wind.getPower();
System.out.println("Total renewable power: " + totalGeneration / 1e6 + " MW");
```

---

## Capacity Constraints and Optimization

All four core power generation equipment types (`GasTurbine`, `SteamTurbine`, `HRSG`, `CombinedCycleSystem`) implement the `CapacityConstrainedEquipment` and `AutoSizeable` interfaces. This enables rated-capacity tracking, bottleneck detection, and integration with the plant-wide `ProcessOptimizationEngine`.

### Interfaces

| Interface | Purpose |
|-----------|---------|
| `CapacityConstrainedEquipment` | Tracks operating point vs rated capacity, detects violations |
| `AutoSizeable` | Sets rated capacity from current operating point with a safety factor |

`GasTurbineUnit` also implements `CapacityConstrainedEquipment`. It needs no rated capacity from the user: utilization is
demanded shaft power divided by the power available at site ambient conditions, with degradation, installation losses
and exhaust temperature limit included. The same machine therefore has higher utilization on a warm day. Operation below
minimum stable load does not raise utilization. Check it with `isBelowMinLoad()`.

### Setting Rated Capacity

Each equipment type has a rated capacity field that defines its design limit:

```java
// Gas turbine — rated power
GasTurbine gt = new GasTurbine("GT-1", fuelStream);
gt.setRatedPower(30.0, "MW");  // 30 MW design rating

// Steam turbine — rated power
SteamTurbine st = new SteamTurbine("ST-1", steamStream);
st.setRatedPower(15.0, "MW");

// HRSG — design heat duty
HRSG hrsg = new HRSG("HRSG-1", gt.getOutletStream());
hrsg.setDesignHeatDuty(50.0, "MW");

// Combined cycle — rated total power
CombinedCycleSystem cc = new CombinedCycleSystem("CC-1", fuelStream);
cc.setRatedTotalPower(45.0, "MW");
```

### Auto-Sizing

When design ratings are not known, auto-size from the current operating point:

```java
// Run the process first to establish operating conditions
process.run();

// Auto-size with a 20% safety margin (factor = 1.2)
gt.autoSize(1.2);
st.autoSize(1.2);
hrsg.autoSize(1.2);
cc.autoSize(1.2);

// Check sizing results
System.out.println(gt.getSizingReport());
System.out.println(gt.isAutoSized());  // true
```

### Querying Capacity

After running and setting rated capacity (manually or via auto-size), query the operating margin:

The registry's `PowerGenerationCapacityStrategy` reports power and heat-duty capacities in
**kW**. Its constraint design values and `evaluateMaxCapacity(equipment)` use the same equipment
rating: `getRatedPower("kW")` for either turbine, `getDesignHeatDuty("kW")` for an HRSG, and
`getRatedTotalPower("kW")` for a combined cycle. A positive equipment rating takes precedence
over the strategy's configured fallback (50,000 kW by default). Changing the equipment rating
is reflected by subsequent calls to both strategy APIs. `evaluateMaxCapacity` reports the
design rating; overload margins remain separate constraint limits. For example, a 25 MW turbine
reports 25,000 kW through this strategy, while the equipment's `getCapacityMax()` returns watts.

```java
// Current operating duty vs maximum
double duty = gt.getCapacityDuty();  // current power output (W)
double max = gt.getCapacityMax();    // rated power (W)

// Utilization fraction (0-1, where 1.0 = at capacity)
double utilization = gt.getMaxUtilization();

// Check if any constraint is violated
boolean exceeded = gt.isCapacityExceeded();    // soft or hard limit
boolean hardTrip = gt.isHardLimitExceeded();   // hard limit only

// Get the most-loaded constraint
CapacityConstraint bottleneck = gt.getBottleneckConstraint();
if (bottleneck != null) {
    System.out.println(bottleneck.getName() + ": " + bottleneck.getUtilization());
}

// Iterate all constraints
for (Map.Entry<String, CapacityConstraint> entry :
        gt.getCapacityConstraints().entrySet()) {
    System.out.println(entry.getKey() + " -> " + entry.getValue().getUtilization());
}
```

### Adding Custom Constraints

The built-in constraint (power or heat duty) covers the primary capacity limit. Add additional constraints for operational envelopes:

```java
import neqsim.process.equipment.capacity.CapacityConstraint;

// Add an exhaust temperature limit to the gas turbine
gt.addCapacityConstraint(
    new CapacityConstraint("exhaustTemp", "C", CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(550.0)
        .setMaxValue(600.0)
        .setWarningThreshold(0.90)
        .setDescription("Exhaust gas temperature limit")
        .setValueSupplier(() -> gt.getOutletStream().getTemperature("C")));

// Remove a constraint by name
gt.removeCapacityConstraint("exhaustTemp");

// Clear all constraints
gt.clearCapacityConstraints();
```

### Integration with ProcessOptimizationEngine

The `ProcessOptimizationEngine` reads capacity constraints from all equipment in a `ProcessSystem` to find the plant-wide maximum throughput and identify bottlenecks.

#### Bottleneck Detection

```java
import neqsim.process.util.optimizer.ProcessOptimizationEngine;

// Build a combined heat and power system
ProcessSystem chp = new ProcessSystem();
chp.add(fuelStream);
chp.add(gt);
chp.add(hrsg);
chp.run();

// Set rated capacities
gt.setRatedPower(30.0, "MW");
hrsg.setDesignHeatDuty(50.0, "MW");

// Evaluate constraints across the entire process
ProcessOptimizationEngine engine = new ProcessOptimizationEngine(chp);
ProcessOptimizationEngine.ConstraintReport report = engine.evaluateAllConstraints();

for (ProcessOptimizationEngine.EquipmentConstraintStatus status :
        report.getEquipmentStatuses()) {
    System.out.printf("%s %s: %.1f%% utilization%n",
        status.isWithinLimits() ? "OK" : "!!",
        status.getEquipmentName(),
        status.getMaxUtilization() * 100);
}
```

#### Maximum Throughput Optimization

Find how much fuel gas the system can handle before hitting a capacity limit:

```java
ProcessOptimizationEngine.OptimizationResult result =
    engine.findMaximumThroughput(
        25.0,       // inlet pressure (bara)
        25.0,       // outlet pressure (bara — no compression)
        100.0,      // min fuel flow (kg/hr)
        10000.0     // max fuel flow (kg/hr)
    );

System.out.println("Max fuel rate: " + result.getOptimalFlowRate() + " kg/hr");
System.out.println("Bottleneck: " + result.getBottleneckEquipment());
System.out.println("Total power at max: " + result.getTotalPower() + " kW");
```

#### Capacity Utilization Summary

For a quick overview of all equipment headroom in the process:

```java
Map<String, Double> utilization = chp.getCapacityUtilizationSummary();
for (Map.Entry<String, Double> entry : utilization.entrySet()) {
    System.out.printf("%-25s %.1f%%%n", entry.getKey(), entry.getValue() * 100);
}
// Example output:
// GT-1                      72.3%
// HRSG-1                    65.8%
```

### Python (Jupyter) Example

```python
from neqsim import jneqsim

# Create fuel gas
gas = jneqsim.thermo.system.SystemSrkEos(288.15, 25.0)
gas.addComponent("methane", 0.90)
gas.addComponent("ethane", 0.05)
gas.addComponent("propane", 0.03)
gas.addComponent("nitrogen", 0.02)
gas.setMixingRule("classic")

Stream = jneqsim.process.equipment.stream.Stream
GasTurbine = jneqsim.process.equipment.powergeneration.GasTurbine
HRSG = jneqsim.process.equipment.powergeneration.HRSG
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

fuel = Stream("Fuel Gas", gas)
fuel.setFlowRate(1000.0, "kg/hr")

gt = GasTurbine("GT-1", fuel)
hrsg = HRSG("HRSG-1", gt.getOutletStream())
hrsg.setSteamPressure(40.0)

process = ProcessSystem()
process.add(fuel)
process.add(gt)
process.add(hrsg)
process.run()

# Auto-size with 20% margin
gt.autoSize(1.2)
hrsg.autoSize(1.2)

# Check utilization
print(f"GT utilization:   {gt.getMaxUtilization() * 100:.1f}%")
print(f"HRSG utilization: {hrsg.getMaxUtilization() * 100:.1f}%")
print(f"GT capacity exceeded: {gt.isCapacityExceeded()}")

# Sizing report
print(gt.getSizingReport())
```

---

## Related Documentation

- [Capacity Constraint Framework](../CAPACITY_CONSTRAINT_FRAMEWORK) - Equipment capacity limits and bottleneck detection
- [Optimization Overview](../optimization/OPTIMIZATION_OVERVIEW) - When to use which optimizer
- [Optimization Practical Examples](../optimization/PRACTICAL_EXAMPLES) - Java and Python optimization code samples
- [Heat Integration (Pinch Analysis)](heat_integration) - Minimum utility targeting
- [Electrolyzers](electrolyzers) - Hydrogen production
- [Compressors](compressors) - Gas compression
- [Heat Exchangers](heat_exchangers) - Heat recovery
- [Sustainability](../sustainability/) - Emissions tracking
- [Gas Turbine 20-Year Right-Sizing and Retrofit Notebook](https://nbviewer.org/github/equinor/neqsim/blob/master/examples/notebooks/gas_turbine_rightsizing_20yr.ipynb) - End-to-end late-life study using `GasTurbineUnit`, `TurbineDispatchOptimizer`, `LateLifeRetrofitStudy`, and reservoir-driven demand
- [Gas Turbine & Compressor Driver Coupling Notebook](https://nbviewer.org/github/equinor/neqsim/blob/master/examples/notebooks/gas_turbine_compressor_driver.ipynb) - Focused intro to `GasTurbine`, `GasTurbineUnit`, and `GasTurbineDriver` with ambient derating

## Preliminary power-equipment sizing

`getMechanicalDesign().calcDesign()` calculates the following equipment sizes. Call
`setMaxDesignPower(kW)` on the same design object to specify a target. Without a
target, a positive operating duty or installed rating supplies the basis. For
solar, turbine, wind farm and battery models, `setDesign()` also applies the
calculated area, unit count or storage capacity to the process unit. The unit
keeps the design basis across calls. Functional dimensions and their units are
in `getMechanicalDesign().toJson()`.

| Equipment | Inputs | Result and applicability |
| --- | --- | --- |
| SolarPanel | Design irradiance in W/m² and DC conversion efficiency | Active area = DC power / (irradiance × efficiency). At 800 W/m² and 20%, 80 kW needs 500 m². Array spacing and access need a site layout. |
| WindTurbine | Wind speed in m/s, air density in kg/m³ and power coefficient | Swept area = power / (½ × density × wind speed³ × coefficient), rotor diameter = √(4 × area / π). The model checks the ideal rotor limit on the coefficient. Blade, tower and foundation loads need a separate structural design. |
| WindFarm | Target installed capacity and rated power per turbine | Minimum whole turbine count, rounded up. This nameplate criterion precedes wake, availability and wind-resource calculations. |
| BatteryStorage | Delivered discharge power, discharge efficiency, duration and usable state-of-charge window | Required installed energy in Wh = bus power in W × hours / (discharge efficiency × usable fraction). A 500 W load for 2 h at 80% discharge efficiency and a 50% usable window needs 2,500 Wh. Set the window and duration with `setDischargeService(hours, fraction)`. Charging duty, degradation and reserve require separate case assumptions. |
| FuelCell and CO2Electrolyzer | Loaded cell voltage in V and current density from a matched vendor operating point in A/m² | Total active electrode area in m² = stack DC power / (cell voltage × current density). Call `setElectrodeCurrentDensity` on the design. For a fuel cell also supply `setFuelCellVoltage`. The CO₂ unit uses the cell voltage on the process equipment. |
| GasTurbine | Rated shaft power, otherwise operating power or fuel flow | The normal mechanical design method returns gas turbine package dimensions and weight. Its retained turbine-specific view is available through `getTurbineMechanicalDesign()`; a fuel stream is required to include waste heat recovery. |
| GasTurbineUnit with vendor specification | Required shaft power in W, site ambient temperature in K and standby count | `selectInstalledUnitCount` counts identical machines based on available shaft power at site temperature and pressure, with degradation, installation pressure losses and exhaust temperature limits. Check minimum stable operating load separately for actual duty and dispatch. |
| EnergyConverter and its generator, inverter, transformer, gearbox and prime-mover subclasses | Peak useful power in W, output design factor, offered input real-power ratings in W | `selectInputPowerRatingW` finds the smallest qualifying rating using the unit’s inverse efficiency model and idle loss. For a transformer’s apparent-power rating, use `sizeForLoad(peakSecondaryW, powerFactor, primaryVoltageV)`. That method returns the existing transformer component design with standard kVA selection, losses, preliminary mass and cost. |
| ElectricMotor | Design shaft power in kW or attached drive nameplate, otherwise calculated operating shaft power | The unit's mechanical design returns the established motor calculation, including envelope, motor dry mass and foundation load. Installation parameters are available through `getMotorDesign()`. |
| SubseaPowerCable | Candidate conductor sections in mm², design current margin and permitted voltage drop in percent | `selectConductorArea` evaluates the installed cable type and selects the smallest passing section. The AC voltage is between two cores, and the drop is in percent of the load voltage, with 0.4 mH/km and 0.2 µF/km ([basis and example](umbilicals.md#free-standing-power-cable)). Selection leaves operating model and calculation results intact. The AC current includes the charging current. The route, seabed thermal resistance, compensation of the charging current and independent vendor cable rating need project verification. |

For the hydrogen fuel cell, the solved DC power equals electrical efficiency
times the LHV input of the hydrogen actually consumed. Oxygen supply limits
that reaction to two moles of hydrogen per mole of oxygen. The hydrogen LHV
is 241.826 kJ/mol at 298.15 K on the water-vapour basis.
[NIST Chemistry WebBook, gas-phase water thermochemistry](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7732185&Mask=1).

The active-area and storage-capacity methods require vendor package dimensions,
mass and price for an installed equipment estimate. `OffshoreEnergySystem`
dispatches the physical component units as a system. Its installed design and
cost scope belongs with the component equipment.

The wind calculation uses the wind-power relationship described in the
[US Department of Energy Small Wind Guidebook](https://www.energy.gov/cmei/systems/windexchange/small-wind-guidebook).
