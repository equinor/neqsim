---
title: Valve Mechanical Design
description: This document describes the mechanical design calculations for control valves in NeqSim, implemented in the `ValveMechanicalDesign` class.
---

# Valve Mechanical Design

This document describes the mechanical design calculations for control valves in NeqSim, implemented in the `ValveMechanicalDesign` class.

## Overview

The valve mechanical design module provides sizing and design calculations for control valves based on **IEC 60534**, **ANSI/ISA-75**, and **ASME B16.34** standards. The calculations enable:

- Valve body sizing and pressure rating selection
- Vendor trim-capacity selection and Cv utilization
- Body wall thickness estimation
- Weight estimation for procurement and installation planning
- Actuator sizing for control applications
- Module dimension calculation for layout planning

## Required Cv versus available trim Cv

`ValveMechanicalDesign` distinguishes the process-case requirement from the capacity of an
available physical trim:

| Quantity | Meaning |
| --- | --- |
| Required Cv | Full-open Cv required for the simulated flow, pressure drop, valve characteristic, and opening |
| Trim maximum design Cv | Vendor-qualified capacity limit for one body/trim configuration |
| Trim Cv utilization | `required Cv / selected maximum design Cv` |
| Cv capacity margin | `selected maximum design Cv - required Cv` |

The available trim catalog is explicit input. NeqSim does not embed vendor product tables or infer
a universal derating from a material/construction label. This is important for severe-service
tungsten-carbide trims: a metallic **brickstopper** protects brittle carbide components from impact
by large debris, but it is not itself a universal Cv correction. Use the maximum design Cv values
qualified by the applicable vendor for the body, trim, pressure class, flow direction, and service.

### Carbide trim with brickstopper example

```java
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.process.mechanicaldesign.valve.ValveTrimOption;
import neqsim.process.mechanicaldesign.valve.ValveTrimSizingResult;

ValveMechanicalDesign design = valve.getMechanicalDesign();
design.setMaximumAllowedTrimUtilization(0.80); // reserve at least 20% Cv capacity
design.addAvailableTrimOption(
    "TC-BS-50", 50.0, 42.0, "tungsten carbide", "metallic brickstopper");
design.addAvailableTrimOption(
    "TC-BS-75", 75.0, 68.0, "tungsten carbide", "metallic brickstopper");
design.addAvailableTrimOption(
    "TC-BS-100", 100.0, 95.0, "tungsten carbide", "metallic brickstopper");

design.calcDesign();
ValveTrimSizingResult trimResult = design.getTrimSizingResult();

boolean feasible = trimResult.isFeasible();
double requiredCv = trimResult.getRequiredCv();
double utilization = trimResult.getUtilization();
double marginCv = trimResult.getCapacityMarginCv();
ValveTrimOption selectedTrim = trimResult.getSelectedTrimOption();
```

Automatic selection chooses the smallest relative trim satisfying the configured utilization
limit. Equal-size options are ordered by maximum design Cv and then identifier. If none is
feasible, `getSelectedTrimOption()` returns `null`; the result status is `NO_FEASIBLE_TRIM`, and
utilization/margin are evaluated against the largest supplied maximum design Cv so the bottleneck
stays visible.

For a required Cv that already includes project-specific flow cases, safety factors, or target
opening, call `assessTrimOptionsForRequiredCv(requiredCv)` directly. Setting
`setMaxDesignCv(value)` without a catalog also works: the operating numerator is the latest
calculated required Cv.

The assessment is exposed through `ValveMechanicalDesignResponse`/JSON and through the generic
mechanical-design utilization bridge:

```java
double cvUtilization = design.getDesignUtilization().get("design Cv");
valve.applyMechanicalDesignCapacityConstraints();
double bottleneckUtilization = valve.getMaxUtilization();
```

The trim-capacity assessment is a preliminary engineering screen, not vendor certification.

Engineering context:

- [Trillium Flow Technologies BV992/BV993 choke valves](https://www.trilliumflow.com/product/blakeborough-bv992-and-bv993-choke/)
  lists non-collapsible brickstopper and high-toughness carbide trim options.
- S. Tattersall, *Choke Valve Technology in Subsea Environments*, Measurement and Control 49(3),
  2016, [DOI 10.1177/0020294016640556](https://doi.org/10.1177/0020294016640556), describes
  metallic brick stoppers as impact protection and identifies trim capacity and design Cv as key
  selection inputs.

## Pure-liquid choking in the IEC methods

For a single liquid phase with one component, `IEC 60534` and `IEC 60534 full`
use the component vapour-pressure correlation at inlet temperature and the
component critical pressure. Both are converted from bara to Pa for the
scalar equations. Sizing, flow, travel and pressure inversion share these
inputs. No additional flash is performed. With choking enabled, unavailable
or invalid pure-component pressure inputs raise an exception.

For turbulent flow without attached fittings, IEC 60534-2-1 limits the
pressure drop to `FL² (P1 − FF Pv)`, with `FF = 0.96 − 0.28 sqrt(Pv/Pc)`.
Use absolute pressures in consistent units. For example, at 90 °C, 6 bara
and 50,000 kg/h of water with SRK-CPA Statoil, the component correlation
gives about 0.700 bara. At FL = 0.9 the limiting drop is about 4.32 bar
and the required full-travel Kv levels off near 24.39. A bubble-point flash
can give a slightly different vapour pressure. Check the correlation range
and use the applicable valve data before interpreting these estimates.

The automatic mixture paths retain their legacy approximations. For a
liquid mixture with independently established pressures, call
`sizeControlValveLiquid(rho, Psat, Pc, P1, P2, Q, percentOpening)` with
pressures in Pa, density in kg/m³ and actual flow in m³/s. A pure-component
correlation does not establish a mixture bubble point. This calculation
does not predict cavitation damage.

## Consistent sizing and pressure inversion

Run the inlet stream at the design conditions before `valve.autoSize(1.0, 100.0)`.
With no safety margin and full opening, the resulting Cv must reproduce the
design flow through `calculateMolarFlow()`, including on a second valve with an
independent copy of the initialized inlet and the same sizing settings.
Autosizing retains the flashed phase state; resetting a rich-gas stream's flow
through an initialization routine can change its density and invalidate the Cv.

The outlet-pressure solver and `getOutletPressure()` return absolute bar.
Steady and transient valve execution convert that result into the configured
pressure unit before applying it. Setting a design pressure in `barg` or `kPa`
therefore gives the same physical result as setting it in `bara`.
These consistency guarantees do not make pressure unique on a choked-flow
plateau: when capacity limiting is enabled, an additional downstream boundary
condition is needed at the limiting flow.

See [Cv, Kv, and valve opening](equipment/valves.md#cv-kv-and-valve-opening)
for the initialization and unit conventions.

## Design Standards Reference

| Standard       | Description                                                          |
| -------------- | -------------------------------------------------------------------- |
| IEC 60534      | Industrial-process control valves                                    |
| ANSI/ISA-75.01 | Flow Equations for Sizing Control Valves                             |
| ANSI/ISA-75.08 | Face-to-Face Dimensions for Flanged Globe-Style Control Valve Bodies |
| ASME B16.34    | Valves - Flanged, Threaded, and Welding End                          |
| API 6D         | Pipeline and Piping Valves                                           |

## Design Calculations

### 1. ANSI Pressure Class Selection

The pressure class is automatically selected based on the design pressure:

| Design Pressure | ANSI Class |
| --------------- | ---------- |
| ≤ 19.6 bara     | Class 150  |
| ≤ 51.1 bara     | Class 300  |
| ≤ 102.1 bara    | Class 600  |
| ≤ 153.2 bara    | Class 900  |
| ≤ 255.3 bara    | Class 1500 |
| ≤ 425.5 bara    | Class 2500 |

```java
// Design pressure with 10% margin
designPressure = operatingPressure × 1.10
```

### 2. Nominal Valve Size

The nominal valve size is calculated from the Cv coefficient using the ISA correlation for globe valves:

```
Cv ≈ 10 × d²
```

Where `d` is the nominal pipe size in inches. Rearranging:

```
d = sqrt(Cv / 10)
```

The calculated size is then rounded to the nearest standard pipe size:
- 0.5", 0.75", 1", 1.5", 2", 3", 4", 6", 8", 10", 12", 14", 16", 18", 20", 24"

### 3. Face-to-Face Dimensions

Face-to-face dimensions are per ANSI/ISA-75.08 for globe-style control valves:

| Nominal Size (in) | Face-to-Face (mm)      |
| ----------------- | ---------------------- |
| ≤ 1.0             | 108                    |
| 1.5               | 117                    |
| 2.0               | 152                    |
| 3.0               | 203                    |
| 4.0               | 241                    |
| 6.0               | 292                    |
| 8.0               | 356                    |
| 10.0              | 432                    |
| 12.0              | 495                    |
| > 12.0            | 508 + (size - 12) × 30 |

**Adjustment for Pressure Class:**
- Class 600+: multiply by 1.05
- Class 900+: multiply by 1.15

### 4. Body Wall Thickness

Wall thickness is calculated using the ASME B16.34 pressure vessel formula:

```
t = (P × R) / (S × E - 0.6 × P) + CA
```

Where:
- `P` = design pressure (MPa)
- `R` = inner radius (mm)
- `S` = allowable stress = 138 MPa (carbon steel at ambient)
- `E` = joint efficiency = 1.0 (forged body)
- `CA` = corrosion allowance

**Minimum:** 3.0 mm wall thickness

### 5. Actuator Sizing

The required actuator thrust is calculated from:

1. **Fluid Force:** Force to overcome pressure across the seat
   ```
   F_fluid = P_design × A_seat
   ```

2. **Packing Friction:** Typically 15% of fluid force
   ```
   F_packing = 0.15 × F_fluid
   ```

3. **Seat Load:** For tight shutoff (Class IV/V)
   ```
   F_seat = π × d_seat × 7 N/mm
   ```

4. **Total Thrust:**
   ```
   F_total = (F_fluid + F_packing + F_seat) × 1.25
   ```

### 6. Weight Estimation

Valve weight is estimated using empirical correlations:

#### Body Weight
```
W_body = 2.5 × (size_inches)^2.5 × (class / 150)^0.5
```

#### Trim and Bonnet
```
W_trim = 0.3 × W_body
```

#### Actuator Weight
```
W_actuator = 0.015 × F_thrust + 5.0 kg (minimum 10 kg)
```

#### Total Weight
```
W_total = W_body + W_trim + W_actuator
```

## Usage Example

```java
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;

// Create and run valve
ThrottlingValve valve = new ThrottlingValve("PCV-101", inletStream);
valve.setOutletPressure(60.0, "bara");
valve.run();

// Get mechanical design
ValveMechanicalDesign mechDesign = (ValveMechanicalDesign) valve.getMechanicalDesign();
mechDesign.calcDesign();

// Access results
System.out.println("ANSI Class: " + mechDesign.getAnsiPressureClass());
System.out.println("Nominal Size: " + mechDesign.getNominalSizeInches() + " inches");
System.out.println("Face-to-Face: " + mechDesign.getFaceToFace() + " mm");
System.out.println("Body Wall: " + mechDesign.getBodyWallThickness() + " mm");
System.out.println("Actuator Thrust: " + mechDesign.getRequiredActuatorThrust() + " N");
System.out.println("Total Weight: " + mechDesign.getWeightTotal() + " kg");
```

## API Reference

### `ValveMechanicalDesign` Class

| Method                        | Return | Description                                         |
| ----------------------------- | ------ | --------------------------------------------------- |
| `calcDesign()`                | void   | Performs all mechanical design calculations         |
| `getAnsiPressureClass()`      | int    | Returns ANSI class (150, 300, 600, 900, 1500, 2500) |
| `getNominalSizeInches()`      | double | Returns nominal valve size in inches                |
| `getFaceToFace()`             | double | Returns face-to-face dimension in mm                |
| `getBodyWallThickness()`      | double | Returns body wall thickness in mm                   |
| `getRequiredActuatorThrust()` | double | Returns required actuator thrust in N               |
| `getActuatorWeight()`         | double | Returns estimated actuator weight in kg             |
| `getDesignPressure()`         | double | Returns design pressure in bara                     |
| `getDesignTemperature()`      | double | Returns design temperature in °C                    |
| `getWeightTotal()`            | double | Returns total valve weight in kg                    |
| `getRequiredCv()`             | double | Returns the calculated required full-open Cv        |
| `addAvailableTrimOption(...)` | void   | Adds an explicit relative trim size and maximum Cv  |
| `getTrimSizingResult()`       | `ValveTrimSizingResult` | Returns selection, utilization, margin, and feasibility |

## Valve Sizing Standards

NeqSim supports multiple valve sizing standards that can be selected via `setValveSizingStandard()`:

### Single-Phase Standards (Control Valves)

| Standard         | Description                         | Best For                 |
| ---------------- | ----------------------------------- | ------------------------ |
| `default`        | IEC 60534-based calculation         | General control valves   |
| `IEC 60534`      | Full IEC 60534-2-1 implementation   | Engineering calculations |
| `IEC 60534 full` | Extended IEC 60534 with all factors | Detailed sizing studies  |
| `prod choke`     | Production choke sizing with Cd     | Wellhead chokes          |

### Multiphase Standards (Production Chokes)

| Standard    | Description                             | Best For                        |
| ----------- | --------------------------------------- | ------------------------------- |
| `Sachdeva`  | Mechanistic two-phase model (SPE 15657) | When fluid composition is known |
| `Gilbert`   | Empirical correlation (1954)            | Quick estimates, field matching |
| `Baxendell` | Empirical correlation (1958)            | Higher flow rates               |
| `Ros`       | Empirical correlation (1960)            | Low GLR systems                 |
| `Achong`    | Empirical correlation (1961)            | High GLR systems                |

### Example: Setting Sizing Standard

```java
ValveMechanicalDesign mechDesign = (ValveMechanicalDesign) valve.getMechanicalDesign();

// For control valves (single-phase)
mechDesign.setValveSizingStandard("IEC 60534");

// For production chokes (two-phase)
mechDesign.setValveSizingStandard("Sachdeva");
mechDesign.setChokeDiameter(0.5, "in");
mechDesign.setChokeDischargeCoefficient(0.84);
```

### Multiphase Choke Helper Methods

For production choke sizing, additional methods are available:

| Method                             | Description                                          |
| ---------------------------------- | ---------------------------------------------------- |
| `setChokeDiameter(value, unit)`    | Set choke diameter (units: "m", "mm", "in", "64ths") |
| `getChokeDiameter()`               | Get choke diameter in meters                         |
| `setChokeDischargeCoefficient(Cd)` | Set discharge coefficient (0.75-0.90 typical)        |

See [Multiphase Choke Flow Models](./MultiphaseChokeFlow) for detailed two-phase choke documentation.

## Valve Characteristics

Available valve characteristics for flow control:

| Characteristic     | Formula                          | Application                   |
| ------------------ | -------------------------------- | ----------------------------- |
| Linear             | `Cv/Cv₁₀₀ = opening/100`         | Constant ΔP systems           |
| Equal Percentage   | `Cv/Cv₁₀₀ = R^((opening/100)-1)` | Variable ΔP, process control  |
| Quick Opening      | `Cv/Cv₁₀₀ = sqrt(opening/100)`   | On/off, safety applications   |
| Modified Parabolic | `Cv/Cv₁₀₀ = opening²/10000`      | Compromise between linear/EQ% |

### Example: Setting Valve Characteristic

```java
ValveMechanicalDesign mechDesign = (ValveMechanicalDesign) valve.getMechanicalDesign();
mechDesign.setValveCharacterization("equal percentage");
```

## Configuring Valve Sizing Parameters

### Selecting the Sizing Standard

Use `setValveSizingStandard()` on the `ValveMechanicalDesign` object to select which
sizing model to use:

```java
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.stream.Stream;

// Create fluid and stream
SystemInterface fluid = new SystemSrkEos(273.15 + 25, 50);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");

Stream feed = new Stream("feed", fluid);
feed.setFlowRate(10000.0, "kg/hr");

// Create valve
ThrottlingValve valve = new ThrottlingValve("PCV-100", feed);
valve.setOutletPressure(25.0);
valve.setPercentValveOpening(100);

// Select sizing standard
ValveMechanicalDesign mechDesign = (ValveMechanicalDesign) valve.getMechanicalDesign();
mechDesign.setValveSizingStandard("IEC 60534");
```

### Configuring IEC 60534 Parameters

Select the standard before setting the factors. Selecting a standard creates a fresh
sizing method. The design reports the active method's factors, including changes made
directly on the IEC sizing object. The legacy `default` method leaves choking disabled.
For gas sizing with a choked capacity limit, select `IEC 60534` or explicitly enable
the limit on the default method. Supply the valve data sheet value for $x_T$.

| Parameter | Method | Default | Description |
|-----------|--------|---------|-------------|
| $x_T$ | `setxT(double)` | 0.137 | Pressure drop ratio factor at choked flow. Typical values: globe valve 0.69-0.80, butterfly 0.25-0.50, ball 0.15-0.25 |
| $F_L$ | `setFL(double)` | 0.90 | Liquid pressure recovery factor for IEC methods |
| $F_D$ | `setFd(double)` | 1.0 | Valve style modifier |
| Choked-flow capacity limit | `setAllowChoked(boolean)` | `true` | Caps gas flow at the configured $F_\gamma x_T$ limit; the legacy `default` sizing strategy instead defaults to `false` |

```java
// Illustrative factors. Use the applicable trim and travel data for the selected service.
mechDesign.setValveSizingStandard("IEC 60534");
mechDesign.setxT(0.75);
mechDesign.setFL(0.90);  // Available on IEC 60534 and IEC 60534 full
valve.setAllowChoked(true);
```

### Computing and Retrieving Cv/Kv

After running the valve in a `ProcessSystem` or standalone, call `calcKv()` to compute
the flow coefficient:

```java
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(valve);
process.run();

// Calculate Cv/Kv
valve.calcKv();

double kv = valve.getKv();  // Flow coefficient (metric)
double cv = valve.getCv();  // Flow coefficient (US/imperial, Cv = 1.156 * Kv)
double cg = valve.getCg();          // Legacy ISA scale, 1360 times Cv
double vendorCg = valve.getCg(32.0); // Example only, replace 32 with the vendor C1

System.out.printf("Kv = %.2f, Cv = %.2f, Cg = %.2f%n", kv, cv, cg);
```

### Complete Gas Valve Sizing Example

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;

// 1. Create fluid
SystemInterface fluid = new SystemSrkEos(273.15 + 25, 50);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");
fluid.setTotalFlowRate(10000.0, "kg/hr");

// 2. Build process
Stream feed = new Stream("feed", fluid);
ThrottlingValve valve = new ThrottlingValve("PCV-100", feed);
valve.setOutletPressure(25.0);
valve.setPercentValveOpening(100);

// 3. Select sizing standard and configure
ValveMechanicalDesign mechDesign = (ValveMechanicalDesign) valve.getMechanicalDesign();
mechDesign.setValveSizingStandard("IEC 60534");
mechDesign.getValveSizingMethod().setxT(0.75);

// 4. Run and size
ProcessSystem process = new ProcessSystem();
process.add(feed);
process.add(valve);
process.run();
valve.calcKv();

// 5. Read results
System.out.printf("Cv = %.2f%n", valve.getCv());
System.out.printf("Kv = %.2f%n", valve.getKv());
```

### Complete Liquid Valve Sizing Example

```java
// Liquid valve - water service
SystemInterface water = new SystemSrkEos(273.15 + 60, 10);
water.addComponent("water", 1.0);
water.setMixingRule("classic");
water.setTotalFlowRate(50000.0, "kg/hr");

Stream waterFeed = new Stream("water feed", water);
ThrottlingValve lcv = new ThrottlingValve("LCV-200", waterFeed);
lcv.setOutletPressure(5.0);
lcv.setPercentValveOpening(100);

// Use default sizing (adequate for liquid)
ProcessSystem process = new ProcessSystem();
process.add(waterFeed);
process.add(lcv);
process.run();
lcv.calcKv();

System.out.printf("Liquid Cv = %.2f%n", lcv.getCv());
```

### Python (Jupyter Notebook) Example

```python
from neqsim import jneqsim

# Create fluid
fluid = jneqsim.thermo.system.SystemSrkEos(273.15 + 25.0, 50.0)
fluid.addComponent("methane", 0.9)
fluid.addComponent("ethane", 0.1)
fluid.setMixingRule("classic")
fluid.setTotalFlowRate(10000.0, "kg/hr")

# Build process
Stream = jneqsim.process.equipment.stream.Stream
ThrottlingValve = jneqsim.process.equipment.valve.ThrottlingValve
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

feed = Stream("feed", fluid)
valve = ThrottlingValve("PCV-100", feed)
valve.setOutletPressure(25.0)
valve.setPercentValveOpening(100)

# Configure sizing standard
mech_design = valve.getMechanicalDesign()
mech_design.setValveSizingStandard("IEC 60534")
mech_design.getValveSizingMethod().setxT(0.75)

# Run
process = ProcessSystem()
process.add(feed)
process.add(valve)
process.run()

valve.calcKv()
print(f"Cv = {valve.getCv():.2f}")
print(f"Kv = {valve.getKv():.2f}")
```

## IEC 60534 Gas Sizing Formula

For compressible fluids, the Kv (or Cv) is calculated per IEC 60534-2-1 using the volumetric
flow rate at **standard conditions** (273.15 K, 101.325 kPa):

$$K_v = \frac{Q_{std}}{N_9 \cdot P_1 \cdot Y} \sqrt{\frac{M \cdot T \cdot Z}{x}}$$

Where:
- $Q_{std}$ = volumetric flow rate at standard conditions (m³/h at 273.15 K, 101.325 kPa)
- $N_9$ = 24.6 (numerical constant for SI units with standard flow)
- $P_1$ = inlet pressure (kPa abs)
- $Y$ = expansion factor = $1 - \frac{x}{3 \cdot F_\gamma \cdot x_T}$
- $M$ = molecular weight (g/mol)
- $T$ = temperature (K)
- $Z$ = compressibility factor
- $x$ = pressure drop ratio = $\Delta P / P_1$
- $F_\gamma$ = specific heat ratio factor = $\gamma / 1.40$
- $x_T$ = pressure drop ratio factor at choked flow

The conversion from actual volumetric flow to standard flow is:

$$Q_{std} = Q_{actual} \cdot \frac{P_1}{P_{std}} \cdot \frac{T_{std}}{T} \cdot \frac{1}{Z}$$

where $P_{std}$ = 101.325 kPa and $T_{std}$ = 273.15 K.

The default and simple gas sizing methods use the standard volumetric flow in
the sizing formula. When checking a result by hand, convert actual flow to the
standard conditions above before substituting it.

### Choked Flow

When $x \geq F_\gamma \cdot x_T$, flow becomes choked and:

$$Y = \frac{2}{3}$$
$$x_{effective} = F_\gamma \cdot x_T$$

## Related Documentation

- [Valve Equipment](equipment/valves) - Valve simulation overview
- [Compressor Mechanical Design](CompressorMechanicalDesign) - Compressor mechanical design
- [Process Package](index.md) - Package overview
- [Safety Systems](safety/) - Safety valve sizing

---

## Acoustic-Induced Vibration (AIV) Analysis

Throttling valves are primary sources of Acoustic-Induced Vibration (AIV) due to the turbulent flow and acoustic energy generated during pressure reduction. AIV can cause fatigue failures in downstream piping.

### AIV Calculation

The sound power level of a let-down source is calculated from gas flow and pressure ratio (Carucci and Mueller):

$$L_W = 10 \log_{10}\left[\left(\frac{\Delta P}{P_1}\right)^{3.6} \dot{m}^2 \left(\frac{T_1}{M}\right)^{1.2}\right] + 126.1$$

with $L_W$ in dB (reference $10^{-12}$ W), $\dot{m}$ gas flow in kg/s, $T_1$ in K and $M$ in g/mol. The sound power in W is
$10^{-12} \cdot 10^{L_W/10}$. For example, 14 kg/s of natural gas let down from 100 to 50 bara gives about 1.8 kW (152 dB).

### AIV Risk Levels

The likelihood of failure score compares $L_W$ with the acceptance level $173.6 - 0.125\,D_i/t$ dB of the downstream pipe:

| Margin to acceptance level | Score | Risk |
|---|---|---|
| More than 10 dB below | 0.1 | LOW |
| 0 to 10 dB below | 0.3 | MEDIUM |
| 0 to 10 dB above | 0.6 | HIGH |
| 10 dB or more above | 0.9 | VERY HIGH |

The limit set with `setMaxDesignAIV` is a sound power in kW and does not depend on the wall thickness. A pipe with
$D_i/t$ = 100 accepts about 13 kW, and one with $D_i/t$ = 40 about 72 kW.

### Using AIV Analysis

```java
// Create valve with significant pressure drop
ThrottlingValve valve = new ThrottlingValve("PCV-100", feed);
valve.setOutletPressure(30.0, "bara");  // Large ΔP from ~80 bara inlet
valve.run();

// Calculate AIV power
double aivPower = valve.calculateAIV();  // Returns kW
System.out.printf("AIV Power: %.2f kW%n", aivPower);

// Calculate AIV likelihood of failure (requires downstream pipe geometry)
double downstreamDiameter = 0.2032;  // 8 inch
double downstreamThickness = 0.008;  // 8mm wall
double aivLOF = valve.calculateAIVLikelihoodOfFailure(
    downstreamDiameter, downstreamThickness);
System.out.printf("AIV LOF: %.3f%n", aivLOF);

// Set AIV design limit as capacity constraint
valve.setMaxDesignAIV(10.0);  // kW (default is 10 kW for valves)

// Access AIV constraint
CapacityConstraint aivConstraint = valve.getCapacityConstraints().get("AIV");
double utilization = aivConstraint.getUtilization();  // Current/Design ratio
```

### AIV Mitigation Strategies

When AIV is identified as a concern:

1. **Increase downstream pipe wall thickness** - Reduces LOF
2. **Use acoustic/vibration analysis software** - Detailed assessment
3. **Install acoustic dampeners** - Reduces transmitted energy
4. **Multi-stage pressure reduction** - Reduces ΔP per stage
5. **Increase pipe diameter** - Reduces velocity and acoustic intensity

---

## Seat Leakage Tightness Classification

For ranking candidate valve tightness requirements during a safety study (for example, comparing
isolation/ESDV block valves against throttling control valves), the
`ValveSeatLeakageClass` enum (`neqsim.process.equipment.valve`) classifies seat-leakage tightness
across two standards:

- **EN 12266-1 Rates A–G** — used widely for on/off and isolation valves (e.g. ESDV/HIPPS block
  valves). The constants carry only a qualitative description; the exact numeric acceptance criteria
  vary with valve size and test medium and must be taken from EN 12266-1 itself.
- **ANSI/FCI 70-2 Classes II–VI** — used for throttling control valves. Class IV (0.01% of rated
  capacity) is the typical default for general control-valve duty; Class VI is the resilient
  (soft-seat) class with essentially zero liquid leakage.

| Constant | Standard | Notes |
|----------|----------|-------|
| `EN_12266_RATE_A` … `EN_12266_RATE_G` | EN 12266-1 | Rate A least stringent, Rate G essentially bubble-tight metal seat |
| `FCI_70_2_CLASS_II` | ANSI/FCI 70-2 | 0.5% of rated capacity |
| `FCI_70_2_CLASS_III` | ANSI/FCI 70-2 | 0.1% of rated capacity |
| `FCI_70_2_CLASS_IV` | ANSI/FCI 70-2 | 0.01% of rated capacity — typical control-valve default |
| `FCI_70_2_CLASS_V` | ANSI/FCI 70-2 | Leak rate scales with port diameter and differential pressure |
| `FCI_70_2_CLASS_VI` | ANSI/FCI 70-2 | Resilient (soft) seat, essentially zero liquid leakage |

```java
import neqsim.process.equipment.valve.ValveSeatLeakageClass;

ValveSeatLeakageClass esdvClass = ValveSeatLeakageClass.EN_12266_RATE_F;
String designation = esdvClass.getStandardDesignation();      // "EN 12266-1 Rate F"
String description = esdvClass.getDescription();              // qualitative description
boolean tight = esdvClass.isEssentiallyZeroLeakage();         // false for EN 12266-1 rates

// ANSI/FCI 70-2 Class V provides a closed-form liquid leak-rate screening estimate
double diffPressurePa = 50.0e5;   // 50 bar across the closed seat
double portDiameterM = 0.10;      // 100 mm port
double leakRateMlPerMin =
    ValveSeatLeakageClass.estimateFciClassVLeakRate(diffPressurePa, portDiameterM);
```

`estimateFciClassVLeakRate(diffPressurePa, portDiameterM)` implements the standard correlation
$Q\,[\text{mL/min}] = 5\times10^{-4} \cdot d\,[\text{inch}] \cdot \Delta P\,[\text{psi}]$ (test medium
water). It is valid near the valve's rated test differential pressure and is intended for screening
and comparison only — not as a certified leakage guarantee. This classification is not a substitute
for a manufacturer seat-leakage test certificate.
