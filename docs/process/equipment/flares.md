---
title: Flare Systems
description: Documentation for flare equipment in NeqSim process simulation.
---

Documentation for flare equipment in NeqSim process simulation.

## Table of Contents
- [Overview](#overview)
- [Flare Class](#flare-class)
- [Combustion Calculations](#combustion-calculations)
- [Capacity Monitoring](#capacity-monitoring)
- [Dynamic Operation](#dynamic-operation)
- [Usage Examples](#usage-examples)

---

## Overview

**Location:** `neqsim.process.equipment.flare`

For the pressure, Mach number and back pressure in the header system upstream of the flare, see
[Flare header network](flare_header_network.md); its outlet stream is the inlet stream of a `Flare`.

**Classes:**
| Class | Description |
|-------|-------------|
| `Flare` | Main flare combustion unit |
| `FlareStack` | Heat release, emissions, ground radiation and tip pressure loss |
| `FlareCapacityDTO` | Capacity check results |
| `FlarePerformanceDTO` | Performance metrics |

Flares are safety devices that combust hydrocarbon gases that cannot be recovered. They are used for:
- Emergency depressuring
- Process upsets
- Maintenance activities
- Start-up/shutdown operations

---

## Flare Class

### Basic Usage

The following complete Java 17 program creates a methane-rich flare-gas stream,
runs the maintained `Flare` implementation through a `ProcessSystem`, and
checks finite, positive heat release and carbon-dioxide emissions. Pressure is
absolute, and the configured flow is mass flow.

<!-- flare-guide-example: java-quickstart -->
```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Runs a bounded flare heat-release and carbon-emission calculation.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class FlareQuickStart {
  private static final Logger logger = LogManager.getLogger(FlareQuickStart.class);

  /** Prevents instantiation of this example utility. */
  private FlareQuickStart() {}

  /**
   * Builds and validates one methane-rich flare case.
   *
   * @param args command-line arguments (unused)
   */
  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(298.15, 1.2);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule("classic");

    Stream flareGas = new Stream("flare gas", fluid);
    flareGas.setFlowRate(1000.0, "kg/hr");
    flareGas.setTemperature(25.0, "C");
    flareGas.setPressure(1.2, "bara");

    Flare flare = new Flare("HP flare", flareGas);

    ProcessSystem process = new ProcessSystem();
    process.add(flareGas);
    process.add(flare);
    process.run();

    double heatReleaseMW = flare.getHeatDuty("MW");
    double carbonDioxideKgPerHr = flare.getCO2Emission("kg/hr");

    if (!Double.isFinite(heatReleaseMW)
        || heatReleaseMW <= 0.0
        || heatReleaseMW >= 100.0) {
      throw new IllegalStateException("Unexpected flare heat release: " + heatReleaseMW + " MW");
    }
    if (!Double.isFinite(carbonDioxideKgPerHr)
        || carbonDioxideKgPerHr <= 0.0
        || carbonDioxideKgPerHr >= 5000.0) {
      throw new IllegalStateException(
          "Unexpected flare CO2 rate: " + carbonDioxideKgPerHr + " kg/hr");
    }

    logger.info(
        "Flare heat release: {} MW; CO2 emission: {} kg/hr",
        heatReleaseMW,
        carbonDioxideKgPerHr);
  }
}
```

The program deliberately treats the result as a screening calculation. Verify
the composition basis, flow units, combustion reference, operating scenario,
and applicable flare-design and process-safety requirements before engineering
use.

### Constructor Options

```java
// With name only
Flare flare = new Flare("Flare");
flare.setInletStream(flareGas);

// With name and inlet stream
Flare flare = new Flare("Flare", flareGas);
```

---

## Combustion Calculations

### Heat Release

The flare calculates heat release from the ISO 6976:1995 molar lower calorific
value, with the existing 15.55 °C combustion reference:

$$Q = LCV_{molar} \times \dot{n}$$

Here $LCV_{molar}$ is in J/mol and $\dot{n}$ is in mol/s, giving heat release
in watts. This avoids mixing the 0 °C real-volume basis of the legacy
`Stream.LCV()` with NeqSim's 15 °C standard-volume flow. It also avoids
mixing real-gas calorific volumes with ideal standard-volume flow conversions.
The legacy `Flare.getLCV()` getter retains its J/m³ at 0 °C value; its former
J/kg documentation was incorrect. Corrected heat release propagates to
radiation estimates, capacity checks and cumulative heat.

The 1995 and 2016 ISO constant tables remain separate. These flare results
use the 1995 table, not `Standard_ISO6976_2016`.

```java
// Get heat release rate
double heatDuty = flare.getHeatDuty();  // W

// Convert to MW
double heatMW = heatDuty / 1e6;
System.out.println("Heat release: " + heatMW + " MW");
```

### CO₂ Emissions

CO₂ emissions are calculated from the carbon content of the flared gas:

$$\dot{m}_{CO_2} = \sum_i (x_i \times \dot{n}_{total} \times n_{C,i} \times M_{CO_2})$$

Where:
- $x_i$ = mole fraction of component i
- $\dot{n}_{total}$ = total molar flow
- $n_{C,i}$ = number of carbon atoms in component i
- $M_{CO_2}$ = molecular weight of CO₂ (44.01 g/mol)

```java
// Get CO2 emission rate
double co2Rate = flare.getCO2Emission();  // kg/s

// Convert to tonnes per hour
double co2TonHr = co2Rate * 3.6;
System.out.println("CO2 emissions: " + co2TonHr + " t/hr");
```

---

## Flare Design Parameters

### Radiation

```java
// Set radiant fraction (fraction of heat released as radiation)
flare.setRadiantFraction(0.20);  // 20%

// Set flame height for radiation calculations
flare.setFlameHeight(40.0);  // m

// Get radiation at ground level
double radiation = flare.getRadiationAtDistance(100.0);  // W/m² at 100m
```

### Tip Diameter

```java
// Set tip diameter for velocity calculations
flare.setTipDiameter(0.5);  // m

// Get tip velocity and the state used for dispersion screening
var tip = flare.getDispersionSurrogate();
double tipVelocity = tip.getExitVelocityMs();  // m/s
Double tipPressure = tip.getTipExitPressureBar();  // bara; null without flow
Double tipMach = tip.getTipMachNumber();  // null if no gas or no flow
```

For the simple `Flare`, the inlet fluid is cloned and flashed at its supplied temperature and standard
atmospheric pressure (1.01325 bara), using the same tip-state calculation as `FlareStack`. The velocity and
momentum flux use the density in the opening, not the density at header pressure. If the specified rate
would exceed the gas speed of sound at atmospheric pressure, the screening calculation increases opening
pressure until Mach is one.
The result reports the opening density, gas-phase Mach number and whether the flashed state is all gas.
The inlet-pressure comparison is only a necessary pressure check; it does not account for tip or header losses.
A diameter must be finite and strictly positive. With zero flow, the velocity and momentum flux are zero and
the opening-state fields are absent. The assumed temperature, multiphase mean density and isothermal
sonic calculation are screening approximations, not a validated expansion, capacity or dispersion design.

---

## Capacity Monitoring

### Design Capacity

```java
// Set design capacity limits
flare.setDesignHeatDutyCapacity(100e6);  // 100 MW
flare.setDesignMassFlowCapacity(50.0);   // 50 kg/s
flare.setDesignMolarFlowCapacity(2000.0); // 2000 mol/s
```

### Capacity Check

```java
// Check if within capacity
flare.run();
CapacityCheckResult result = flare.getCapacityCheckResult();

if (result.isOverCapacity()) {
    System.out.println("WARNING: Flare over capacity!");
    System.out.println("Heat duty: " + result.getHeatDutyPercent() + "% of design");
    System.out.println("Mass flow: " + result.getMassFlowPercent() + "% of design");
}
```

---

## Dynamic Operation

### Transient Simulation

```java
// Track cumulative values during transient
double timeStep = 1.0;  // seconds
double totalTime = 900.0;  // 15 minutes

for (double t = 0; t < totalTime; t += timeStep) {
    // Update inlet conditions (e.g., from blowdown)
    updateFlareInlet(t);
    
    flare.run();
    flare.updateCumulative(timeStep);
}

// Get cumulative values
double totalHeatGJ = flare.getCumulativeHeatReleased();  // GJ
double totalGasBurned = flare.getCumulativeGasBurned();  // kg
double totalCO2 = flare.getCumulativeCO2Emission();  // kg

System.out.println("Total heat released: " + totalHeatGJ + " GJ");
System.out.println("Total gas burned: " + totalGasBurned + " kg");
System.out.println("Total CO2 emitted: " + totalCO2 + " kg");
```

### Reset Cumulative Counters

```java
// Reset for new transient event
flare.resetCumulative();
```

---

## FlareStack Class

`FlareStack` calculates the heat release, the emissions, the radiation at the ground and the pressure loss in the tip.
Use `Flare` for capacity checks, cumulative values and dispersion data.

```java
import neqsim.process.equipment.flare.FlareStack;

// inletStream: 36,000 kg/hr methane at 30 C and 1.5 bara
FlareStack flareStack = new FlareStack("Main Flare Stack");
flareStack.setReliefInlet(inletStream);
flareStack.setTipElevation(60.0);  // m
flareStack.setTipDiameter(0.6);    // m
flareStack.run();

double heat = flareStack.getHeatReleaseMW();                          // 493 MW
double co2 = flareStack.getEmissionsKgPerHr().get("CO2_kg_h");        // 96,500 kg/hr
double unburnt = flareStack.getEmissionsKgPerHr().get("THC_kg_h");    // 717 kg/hr
double nox = flareStack.getEmissionsKgPerHr().get("NOx_kg_h");        // 57.5 kg/hr
double flux = flareStack.heatFlux_W_m2(60.0);                         // 980 W/m2, 60 m from the stack
double tipVelocity = flareStack.getTipExitVelocity();                 // 54.7 m/s
double tipMach = flareStack.getTipMachNumber();                       // 0.12
double backPressure = flareStack.getTipBackpressureBar();             // 1.023 bara, needed upstream of the tip
```

**Combustion.** The heat release is the net heating value of the gas (ISO 6976, the same as in `Flare`) times the burning
efficiency, 98.5 % by default. An open flare takes its air from the surroundings, so assist air does not change the heat.
Nitrogen, CO2 and other gases that do not burn add no heat. For a closed flare that only gets the assist air, call
`setCombustionLimitedByAssistAir(true)`.

**Emissions.** The keys are `CO2_kg_h`, `H2O_kg_h`, `SO2_kg_h`, `NOx_kg_h`, `CO_kg_h` and `THC_kg_h`. The carbon in CO2,
CO and THC is equal to the carbon in the gas. THC is the unburnt gas, given as methane with the same amount of carbon. CO2
that was already in the gas is included in `CO2_kg_h`. NOx uses 0.0292 g per MJ of gross heat, which is 0.068 lb per
million Btu for elevated flares in [US EPA AP-42, section 13.5](https://www.epa.gov/sites/production/files/2020-10/documents/13.5_industrial_flares.pdf).
Use `setNOxEmissionFactor` when your authority requires another factor.

**Tip velocity and back pressure.** The gas expands before it leaves the tip. Density, velocity and speed of sound are
therefore calculated at ambient pressure (`setAmbient`) and the temperature of the relief stream, with a flash of the
relief gas. The pressure of the relief stream does not change the result. The back pressure is the pressure in the tip
opening plus the loss $K \tfrac{1}{2} \rho u^2$, with $K$ from `setTipLossK`.

- When the gas would be faster than sound at ambient pressure, the tip is choked. The pressure in the opening then rises
  until the Mach number is 1, and `getTipExitPressureBar()` is higher than the ambient pressure.
- The log has a warning when the Mach number is above 0.5 (change it with `setMaxTipMachNumber`), when the flow is sonic,
  when there is liquid at the tip, and when the relief stream has a lower pressure than the tip needs.
- Cooling from a valve between the relief stream and the tip is not included. Give the relief stream the temperature it
  has downstream of the valve. Assist air and steam are not included in the velocity.

**Radiation.** Both models spread the same radiated power (`setRadiantFraction`, 0.18 by default) and assume a receiver
that faces the flame, without loss in the air.

| `setRadiationModel` | Position of the heat | Flux for the case above, 60 m from the stack |
|---|---|---|
| `POINT_SOURCE` (default) | All heat at the tip | 980 W/m2 |
| `CHAMBERLAIN` | Along the flame, with length from API 521 and tilt from the wind | 696 W/m2 |

The point source gives more heat close to the stack, because the flame is really above the tip. In strong wind the flame
leans towards the receiver, so check both. `setChamberlainAttenuation` adds loss in the air. This is a screening model.
Use a qualified radiation study for the final safe distances.

---

## Usage Examples

### Emergency Blowdown Flare Load

```java
ProcessSystem process = new ProcessSystem();

// Vessel being depressured
Tank vessel = new Tank("HP Vessel", vesselFluid);
vessel.setVolume(100.0, "m3");
vessel.setPressure(100.0, "bara");
process.add(vessel);

// Blowdown valve
BlowdownValve bdv = new BlowdownValve("BDV-100", vessel);
bdv.setOrificeSize(100.0, "mm");
bdv.setDownstreamPressure(1.5, "barg");
process.add(bdv);

// Flare receiving blowdown
Flare flare = new Flare("HP Flare", bdv.getOutletStream());
flare.setDesignHeatDutyCapacity(200e6);  // 200 MW design
process.add(flare);

// Run transient blowdown
double dt = 1.0;
for (double t = 0; t < 900; t += dt) {
    vessel.runTransient(dt);
    bdv.run();
    flare.run();
    flare.updateCumulative(dt);
    
    System.out.println("t=" + t + "s, P=" + vessel.getPressure("barg") + 
        " barg, Q=" + flare.getHeatDuty()/1e6 + " MW");
}
```

### Flare Header System

```java
// Multiple sources to common flare header
Mixer flareHeader = new Mixer("Flare Header");
flareHeader.addStream(lpFlareSource1);
flareHeader.addStream(lpFlareSource2);
flareHeader.addStream(lpFlareSource3);
process.add(flareHeader);

// Flare KO drum
Separator flareKODrum = new Separator("Flare KO Drum", flareHeader.getOutletStream());
process.add(flareKODrum);

// Flare tip
Flare flareTip = new Flare("LP Flare", flareKODrum.getGasOutStream());
flareTip.setDesignHeatDutyCapacity(50e6);
process.add(flareTip);

process.run();

// Check overall flare load
double totalLoad = flareTip.getHeatDuty();
double percentCapacity = totalLoad / flareTip.getDesignHeatDutyCapacity() * 100;
System.out.println("Flare load: " + percentCapacity + "% of design");
```

### Relief Scenario Calculation

```java
// Calculate flare load for blocked outlet scenario
double reliefRate = calculateBlockedOutletRelief();  // kg/hr

// Create relief stream
SystemInterface reliefFluid = vesselFluid.clone();
Stream reliefStream = new Stream("Relief Flow", reliefFluid);
reliefStream.setFlowRate(reliefRate, "kg/hr");
reliefStream.run();

// Calculate flare load
Flare flare = new Flare("Scenario Flare", reliefStream);
flare.run();

System.out.println("Relief scenario:");
System.out.println("  Flow rate: " + reliefRate + " kg/hr");
System.out.println("  Heat release: " + flare.getHeatDuty()/1e6 + " MW");
System.out.println("  CO2 emission: " + flare.getCO2Emission()*3600 + " kg/hr");
```

---

## Performance Reporting

### Get Performance Summary

```java
FlarePerformanceDTO performance = flare.getPerformance();

System.out.println("=== Flare Performance ===");
System.out.println("Heat release: " + performance.getHeatDutyMW() + " MW");
System.out.println("Mass flow: " + performance.getMassFlowKgS() + " kg/s");
System.out.println("Tip velocity: " + performance.getTipVelocity() + " m/s");
System.out.println("CO2 emission: " + performance.getCO2EmissionKgS() + " kg/s");
System.out.println("Radiant heat: " + performance.getRadiantHeatMW() + " MW");
```

---

## Environmental Calculations

### Carbon Footprint

```java
// Calculate annual CO2 emissions from continuous flaring
double avgFlowRate = 1000.0;  // Sm3/hr average
double hoursPerYear = 8760.0;

flare.getInletStream().setFlowRate(avgFlowRate, "Sm3/hr");
flare.run();

double annualCO2 = flare.getCO2Emission() * 3600 * hoursPerYear / 1000;  // tonnes/year
System.out.println("Annual CO2 emissions: " + annualCO2 + " tonnes/year");
```

---

## Related Documentation

- [Safety Systems](../safety/) - PSV and blowdown
- [Valves](valves) - Blowdown valves
- [Tanks](tanks) - Vessel depressuring
