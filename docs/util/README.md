---
title: "Utilities Package"
description: "The `util` package provides common utilities for database access, unit conversion, serialization, exceptions, and threading."
---

The `util` package provides common utilities for database access, unit conversion, serialization, exceptions, and threading.

## Table of Contents
- [Overview](#overview)
- [Package Structure](#package-structure)
- [PropertyGenerator removal in NeqSim 4.0](#propertygenerator-removal-in-neqsim-40)
- [Database Access](#database-access)
- [Unit Conversion](#unit-conversion)
- [Serialization](#serialization)
- [Exceptions](#exceptions)
- [Threading](#threading)

---

## Overview

**Location:** `neqsim.util`

**Purpose:**
- Database connectivity and queries
- Unit conversion utilities
- Object serialization and deserialization
- Custom exception handling
- Thread pool management
- Python integration

---

## Package Structure

```
util/
├── NamedBaseClass.java           # Base class with name property
├── NamedInterface.java           # Named interface
├── NeqSimLogging.java            # Logging utilities
├── NeqSimThreadPool.java         # Thread pool management
├── ExcludeFromJacocoGeneratedReport.java
│
├── database/                     # Database access
│   ├── NeqSimDataBase.java       # Main database class
│   ├── NeqSimContractDataBase.java
│   ├── NeqSimExperimentDatabase.java
│   └── NeqSimFluidDataBase.java
│
├── exception/                    # Custom exceptions
│   ├── InvalidInputException.java
│   ├── ThermoException.java
│   └── NotImplementedException.java
│
├── manifest/                     # Manifest handling
│   └── ManifestHandler.java
│
├── python/                       # Python integration
│   └── PythonIntegration.java
│
├── serialization/                # Serialization utilities
│   └── SerializationManager.java
│
├── unit/                         # Unit conversion
│   ├── Units.java
│   └── UnitConverter.java
│
└── util/                         # General utilities
    └── Utilities.java
```

## PropertyGenerator removal in NeqSim 4.0

`PropertyGenerator` has been removed on the NeqSim 4.0 release line as a major-version API break. For a single PT point, flash the fluid with `ThermodynamicOperations.TPflash()`, call `fluid.init(2)` and `fluid.initPhysicalProperties()`, then use `fluid.getProperties().getProperties()` for the named `HashMap<String, Double>`.

For multiple PT points, use `ThermodynamicOperations.propertyFlash()` with paired pressure (bara) and temperature (K) lists and flash mode 1. Initialize the fixed fluid composition with `init(0)` before the sweep. The returned `CalculationResult` has a `fluidProperties` row and a `calculationError` entry per point. Check each error before reading its row; failed points do not produce usable property values. Use `SystemProperties.getPropertyNames()` to interpret the `Double[]` columns rather than relying on numeric positions.

`propertyFlash` supports fixed-composition PT sweeps, but it does not preserve the legacy `HashMap<String, double[]>` schema or every legacy phase-specific property. The following mixture properties are directly mappable; the values below describe the legacy numeric values and their actual units, not always the units written in the legacy key:

| Legacy map key | Legacy value unit | `SystemProperties` column | Conversion from `propertyFlash` value to legacy value |
|---|---|---|---|
| `numberofphases[-]` | count | `Mix Number of Phases` | unchanged |
| `pressure[Pa]` | Pa | `Mix Pressure [Pa]` | unchanged |
| `temperature[K]` | K | `Mix Temperature [K]` | unchanged |
| `molefraction[-]` | fraction | `Mix Mole Percent` | divide by 100 |
| `molarvolume[m3/mol]` | m3/mol | `Mix Molar Volume [m3/mol]` | unchanged |
| `density[kg/m3]` | kg/m3 | `Mix Density [kg/m3]` | unchanged |
| `Z[-]` | dimensionless | `Mix Z Factor` | unchanged |
| `molarmass[kg/mol]` | kg/mol | `Mix Molecular Weight [g/mol]` | divide by 1000 |
| `enthalpy[J/mol]` | J/mol | `Mix Enthalpy [J/mol]` | unchanged |
| `entropy[J/molK]` | J/molK | `Mix Entropy [J/molK]` | unchanged |
| `Cp[J/molK]` | kJ/kgK | `Mix Heat Capacity-Cp [J/molK]` | divide by molecular weight in g/mol |
| `Cv[J/molK]` | kJ/kgK | `Mix Heat Capacity-Cv [J/molK]` | divide by molecular weight in g/mol |
| `viscosity[kg/msec]` | cP | `Mix Viscosity [Pa s] or [kg/(m*s)]` | multiply by 1000 |
| `thermalconductivity[W/mK]` | W/mK | `Mix Thermal Conductivity [W/mK]` | unchanged |

`PropertyFlashMigrationTest` compares the named PT-sweep columns with direct flashes and checks the corresponding unit conversions for a methane/ethane mixture at two conditions; other fluids and phase behavior require separate validation. The removed legacy output also contained phase-specific values that are not all represented by `SystemProperties`; callers needing those should check the available named columns and phase semantics before migrating. Absent-phase properties are `NaN`, not zeros, and some properties are `NaN` even when the phase exists. Its `getValue(String)` method returned a constant zero and has no replacement.

Some phase-property names in the named map differ in spacing depending on whether that phase is present, so use the actual map keys for single-point access. See [Property flash workflows](../wiki/property_flash_workflows) for tested usage and online compositions.

---

## Database Access

### NeqSimDataBase

Main class for database connectivity.

```java
import neqsim.util.database.NeqSimDataBase;

// Get database connection
try (NeqSimDataBase db = new NeqSimDataBase()) {
    // Execute query
    ResultSet rs = db.getResultSet(
        "SELECT * FROM comp WHERE compname = 'methane'"
    );

    while (rs.next()) {
        double Tc = rs.getDouble("TC");
        double Pc = rs.getDouble("PC");
        double omega = rs.getDouble("ACF");
    }
}
```

### Database Configuration

```java
// Set database path (for embedded Derby)
NeqSimDataBase.setDataBaseType("Derby");
NeqSimDataBase.setConnectionString("jdbc:derby:NeqSimDatabase");

// Or use PostgreSQL
NeqSimDataBase.setDataBaseType("PostgreSQL");
NeqSimDataBase.setConnectionString("jdbc:postgresql://localhost:5432/neqsim");
NeqSimDataBase.setUsername("user");
NeqSimDataBase.setPassword("password");
```

### Predefined Queries

```java
// Component data
NeqSimFluidDataBase.getComponentData("methane");

// Binary interaction parameters
NeqSimFluidDataBase.getInteractionParameters("methane", "ethane", "SRK");

// Experiment data
NeqSimExperimentDatabase.getExperimentData("VLE_CH4_CO2");
```

---

## Unit Conversion

For comprehensive unit conversion documentation, see **[Unit Conversion Guide](unit_conversion)**.

### Shared constants and modularization

`neqsim.util.constants.PhysicalConstants` is the authoritative, thermo-independent
source for the existing physical constants. Values, spellings and reference-state
conventions are unchanged; these are legacy NeqSim values, not updated CODATA values.
`ThermodynamicConstantsInterface` retains its declared public fields as compile-time
aliases, so existing thermo consumers and reflective field lookup remain supported.
`PressureUnit` and `RateUnit` use the utility constants directly, including the
288.15 K standard-volume basis already used by the legacy rate conversions.

`neqsim.util.constants.PureGasDensity` has the densities of pure CO2 and methane that convert a gas volume to mass. Use
the density that belongs to the volume: Sm3 is at 15 °C and Nm3 is at 0 °C, both at 1 atm. The values follow from the
constants above and the compression factors of ISO 6976:2016.

| Constant | Value |
|---|---|
| `CO2_KG_PER_SM3` | 1.8719 kg/Sm3 |
| `METHANE_KG_PER_SM3` | 0.67982 kg/Sm3 |
| `METHANE_KG_PER_NM3` | 0.71744 kg/Nm3 |

This is preparation for separate artifacts, **not an independent utilities JAR**.
`BaseUnit` still implements `ThermodynamicConstantsInterface` to preserve existing
assignments, casts, subclasses and serialization. That inherited dependency remains
until an approved compatibility migration; other thermo/process integrations in
`neqsim.util` also require separate work. See
[the unit-decoupling issue](https://github.com/equinor/neqsim/issues/5380).

### Quick Reference

```java
import neqsim.util.unit.Units;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

// Direct unit conversion
PressureUnit pu = new PressureUnit(50.0, "bara");
double p_psia = pu.getValue("psia");

TemperatureUnit tu = new TemperatureUnit(25.0, "C");
double t_K = tu.getValue("K");

// In fluid properties
double T_C = fluid.getTemperature("C");
fluid.setTemperature(25.0, "C");

double P_bara = fluid.getPressure("bara");
fluid.setPressure(50.0, "bara");

double flow = stream.getFlowRate("kg/hr");
stream.setFlowRate(1000.0, "kg/hr");

// Specific enthalpy
double enthalpyKjPerKg = fluid.getEnthalpy("kJ/kg");
```

### Supported Units

| Property | Units |
|----------|-------|
| Temperature | K, C, F, R |
| Pressure | Pa, bara, barg, psia, psig, atm, mmHg, kPa, MPa |
| Flow rate | kg/s, kg/hr, lb/hr, Sm3/hr, MSm3/day, mol/s, kmol/hr |
| Volume | m3, L, ft3, bbl, gal |
| Density | kg/m3, g/cm3, lb/ft3 |
| Viscosity | Pa.s, cP, mPa.s |
| Energy | J, kJ, MJ, cal, BTU |
| Power | W, kW, MW, hp |

---

## Serialization

NeqSim provides multiple serialization options for saving and loading simulations.

### Process System Serialization

```java
// Save process system to compressed .neqsim file
ProcessSystem process = new ProcessSystem("My Process");
// ... add equipment ...
process.saveToNeqsim("myprocess.neqsim");

// Load from file (auto-runs after loading)
ProcessSystem loaded = ProcessSystem.loadFromNeqsim("myprocess.neqsim");

// Auto-detect format by extension
process.saveAuto("myprocess.neqsim");  // Compressed
process.saveAuto("myprocess.json");    // JSON state
```

### Process Model Serialization (Multi-Process)

```java
// Save ProcessModel containing multiple ProcessSystems
ProcessModel model = new ProcessModel();
model.add("upstream", upstreamProcess);
model.add("downstream", downstreamProcess);

model.saveToNeqsim("field_model.neqsim");

// Load (auto-runs after loading)
ProcessModel loaded = ProcessModel.loadFromNeqsim("field_model.neqsim");
```

### JSON State for Version Control

```java
// Export to Git-friendly JSON format
ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
state.setVersion("1.0.0");
state.saveToFile("process_v1.0.0.json");

// Load and validate
ProcessSystemState loaded = ProcessSystemState.loadFromFile("process_v1.0.0.json");
if (loaded.validate().isValid()) {
    ProcessSystem restored = loaded.toProcessSystem();
}
```

### Deep Copy via Serialization

```java
// Clone using serialization (deep copy)
SystemInterface clone = fluid.clone();

// Or for process equipment
ProcessEquipmentInterface copy = equipment.copy();
```

**For full documentation:** See [Process Serialization Guide](../simulation/process_serialization)

---

## Exceptions

### Custom Exceptions

```java
import neqsim.util.exception.*;

// Invalid input
if (temperature < 0) {
    throw new InvalidInputException("Temperature",
        "Temperature must be positive");
}

// Thermodynamic calculation failure
try {
    ops.TPflash();
} catch (ThermoException e) {
    System.err.println("Flash calculation failed: " + e.getMessage());
}

// Not implemented feature
throw new NotImplementedException("This feature",
    "Will be available in next release");
```

### Exception Handling Pattern

```java
try {
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
} catch (InvalidInputException e) {
    // Handle invalid inputs
    logger.error("Invalid input: " + e.getMessage());
} catch (ThermoException e) {
    // Handle calculation failures
    logger.error("Calculation failed: " + e.getMessage());
} catch (Exception e) {
    // Handle unexpected errors
    logger.error("Unexpected error", e);
}
```

---

## Threading

### NeqSimThreadPool

Manage parallel calculations.

```java
import neqsim.util.NeqSimThreadPool;

// Configure thread pool
NeqSimThreadPool.setNumberOfThreads(8);

// Submit tasks
Future<Double> result1 = NeqSimThreadPool.submit(() -> {
    // Parallel calculation
    return calculateProperty1();
});

Future<Double> result2 = NeqSimThreadPool.submit(() -> {
    return calculateProperty2();
});

// Get results
double prop1 = result1.get();
double prop2 = result2.get();
```

### Parallel Flash Calculations

```java
// Run multiple flashes in parallel
List<SystemInterface> fluids = prepareFluids();

List<Future<SystemInterface>> futures = fluids.stream()
    .map(f -> NeqSimThreadPool.submit(() -> {
        ThermodynamicOperations ops = new ThermodynamicOperations(f);
        ops.TPflash();
        return f;
    }))
    .collect(Collectors.toList());

// Collect results
for (Future<SystemInterface> future : futures) {
    SystemInterface result = future.get();
    // Process result
}
```

---

## Logging

### NeqSimLogging

Configure logging.

```java
import neqsim.util.NeqSimLogging;

// Set log level
NeqSimLogging.setLogLevel(Level.DEBUG);

// Log messages
NeqSimLogging.info("Process started");
NeqSimLogging.debug("Temperature: " + T);
NeqSimLogging.error("Calculation failed", exception);
```

### Log4j2 Configuration

NeqSim uses Log4j2. Configure via `log4j2.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<Configuration status="WARN">
  <Appenders>
    <Console name="Console" target="SYSTEM_OUT">
      <PatternLayout pattern="%d{HH:mm:ss.SSS} [%t] %-5level %logger{36} - %msg%n"/>
    </Console>
  </Appenders>
  <Loggers>
    <Root level="info">
      <AppenderRef ref="Console"/>
    </Root>
    <Logger name="neqsim" level="debug"/>
  </Loggers>
</Configuration>
```

---

## Python Integration

### Direct Java Access

```python
import jpype
import jpype.imports
from jpype.types import *

# Start JVM
jpype.startJVM(classpath=['neqsim.jar'])

from neqsim.thermo.system import SystemSrkEos
from neqsim.thermodynamicoperations import ThermodynamicOperations

# Create fluid
fluid = SystemSrkEos(300.0, 50.0)
fluid.addComponent("methane", 0.9)
fluid.addComponent("ethane", 0.1)
fluid.setMixingRule("classic")

# Flash
ops = ThermodynamicOperations(fluid)
ops.TPflash()

print(f"Density: {fluid.getDensity('kg/m3'):.2f} kg/m³")
```

---

## Named Objects

### NamedBaseClass

Base class for named objects.

```java
public class MyEquipment extends NamedBaseClass {
    public MyEquipment(String name) {
        super(name);
    }
}

// Usage
MyEquipment eq = new MyEquipment("E-100");
String name = eq.getName();
eq.setName("E-101");
```

---

## Best Practices

1. **Close database connections** - Use try-with-resources
2. **Handle units explicitly** - Always specify units in API calls
3. **Use thread pool** for parallel calculations
4. **Serialize for persistence** - Save/load complex objects
5. **Log appropriately** - Use debug for details, info for important events

---

## Related Documentation

- [Developer Setup](../development/DEVELOPER_SETUP) - Environment configuration
- [Component Database Guide](../thermo/component_database_guide) - Database tables
