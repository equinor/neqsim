---
title: Two-Phase Pipe Flow Model with Heat and Mass Transfer
description: "Theory, numerical methods, and usage of NeqSim's non-equilibrium two-phase gas-liquid pipe-flow model with coupled heat and mass transfer."
---

## Overview

The NeqSim two-phase pipe flow model implements a **non-equilibrium thermodynamic approach** for simulating gas-liquid flow in pipes. This document describes the theoretical foundation, numerical methods, and practical usage in NeqSim.

**Related Documentation:**
- [MassTransferAPI.md](MassTransferAPI) - API reference for mass transfer calculations
- [InterphaseHeatMassTransfer.md](InterphaseHeatMassTransfer) - Detailed transfer theory
- [EvaporationDissolutionTutorial.md](EvaporationDissolutionTutorial) - Practical examples
- [flow_pattern_detection.md](flow_pattern_detection) - Flow regime identification

**Key Features:**
- Non-equilibrium mass and heat transfer between phases
- Multiple flow pattern support (stratified, annular, slug, bubble, droplet, churn)
- Inclined and vertical pipe support
- Wall heat transfer with multiple boundary conditions
- Steady-state and transient simulation capabilities
- Bidirectional mass transfer (evaporation and dissolution)
- Java 8+ compatible

**Compatibility:** Java 8 and above (no Java 9+ features used)

---

## 1. Governing Equations

### 1.1 Mass Conservation

For each phase $k$ (gas $G$ or liquid $L$):

$$\frac{\partial}{\partial t}(\alpha_k \rho_k) + \frac{\partial}{\partial z}(\alpha_k \rho_k u_k) = \Gamma_k$$

| Symbol | Description | Units |
|--------|-------------|-------|
| $\alpha_k$ | Volume fraction of phase $k$ | [-] |
| $\rho_k$ | Density of phase $k$ | [kg/m³] |
| $u_k$ | Velocity of phase $k$ | [m/s] |
| $\Gamma_k$ | Mass transfer rate to phase $k$ | [kg/(m³·s)] |
| $z$ | Axial position | [m] |

**Constraint:** $\alpha_G + \alpha_L = 1$

### 1.2 Momentum Conservation

$$\frac{\partial}{\partial t}(\alpha_k \rho_k u_k) + \frac{\partial}{\partial z}(\alpha_k \rho_k u_k^2) = -\alpha_k \frac{\partial P}{\partial z} - \tau_{wk}\frac{S_k}{A} \mp \tau_i\frac{S_i}{A} - \alpha_k \rho_k g \sin\theta$$

| Symbol | Description | Units |
|--------|-------------|-------|
| $P$ | Pressure | [Pa] |
| $\tau_{wk}$ | Wall shear stress for phase $k$ | [Pa] |
| $\tau_i$ | Interfacial shear stress | [Pa] |
| $S_k$ | Wetted perimeter of phase $k$ | [m] |
| $S_i$ | Interfacial perimeter | [m] |
| $A$ | Pipe cross-sectional area | [m²] |
| $g$ | Gravitational acceleration | [m/s²] |
| $\theta$ | Pipe inclination angle | [rad] |

### 1.3 Energy Conservation

$$\frac{\partial}{\partial t}(\alpha_k \rho_k H_k) + \frac{\partial}{\partial z}(\alpha_k \rho_k u_k H_k) = q_{ik} + q_{wk} + \Gamma_k H_k^{int}$$

| Symbol | Description | Units |
|--------|-------------|-------|
| $H_k$ | Specific enthalpy of phase $k$ | [J/kg] |
| $q_{ik}$ | Interphase heat flux to phase $k$ | [W/m³] |
| $q_{wk}$ | Wall heat flux to phase $k$ | [W/m³] |
| $H_k^{int}$ | Interface enthalpy | [J/kg] |

---

## 2. Heat Transfer Model

### 2.1 Interphase Heat Transfer

Heat transfer between gas and liquid phases at the interface:

$$q_{GL} = h_{GL} \cdot a \cdot (T_G - T_L)$$

Where:
- $h_{GL}$ = overall interphase heat transfer coefficient [W/(m²·K)]
- $a$ = specific interfacial area [m²/m³]
- $T_G, T_L$ = gas and liquid temperatures [K]

### 2.2 Heat Transfer Coefficient Correlations

#### Dittus-Boelter (Turbulent Flow, Re > 10,000)

$$Nu = 0.023 \cdot Re^{0.8} \cdot Pr^n$$

Where $n = 0.4$ for heating, $n = 0.3$ for cooling.

$$h = \frac{Nu \cdot k}{D_h}$$

#### Gnielinski (Transitional Flow, 2300 < Re < 10,000)

$$Nu = \frac{(f/8)(Re - 1000)Pr}{1 + 12.7\sqrt{f/8}(Pr^{2/3} - 1)}$$

#### Laminar Flow (Re < 2300)

| Boundary Condition | Nusselt Number |
|-------------------|----------------|
| Constant wall temperature | $Nu = 3.66$ |
| Constant heat flux | $Nu = 4.36$ |

### 2.3 Wall Heat Transfer Models

| Model | Equation | NeqSim Setting |
|-------|----------|----------------|
| Adiabatic | $q_w = 0$ | `WallHeatTransferModel.ADIABATIC` |
| Constant Wall Temp | $q_w = h_w(T_w - T_{fluid})$ | `WallHeatTransferModel.CONSTANT_WALL_TEMPERATURE` |
| Constant Heat Flux | $q_w = q_0$ | `WallHeatTransferModel.CONSTANT_HEAT_FLUX` |
| Convective Boundary | $q_w = U(T_{ambient} - T_{fluid})$ | `WallHeatTransferModel.CONVECTIVE_BOUNDARY` |

### 2.4 Overall Heat Transfer Coefficient

For a pipe with wall and insulation:

$$\frac{1}{U} = \frac{1}{h_{inner}} + \frac{r_i \ln(r_o/r_i)}{k_{wall}} + \frac{r_i \ln(r_{ins}/r_o)}{k_{ins}} + \frac{r_i}{r_{ins} \cdot h_{outer}}$$

---

## 3. Mass Transfer Model

### 3.1 Krishna-Standart Film Theory

The model uses the Krishna-Standart film theory for multicomponent mass transfer:

$$N_i = k_{i,L} \cdot a \cdot (x_i^{int} - x_i^{bulk}) = k_{i,G} \cdot a \cdot (y_i^{bulk} - y_i^{int})$$

| Symbol | Description | Units |
|--------|-------------|-------|
| $N_i$ | Molar flux of component $i$ | [mol/(m²·s)] |
| $k_{i,L}, k_{i,G}$ | Mass transfer coefficients | [m/s] |
| $a$ | Specific interfacial area | [m²/m³] |
| $x_i, y_i$ | Mole fractions in liquid/gas | [-] |

### 3.2 Chilton-Colburn Analogy

Mass transfer coefficients are related to heat transfer via:

$$Sh = Nu \cdot \left(\frac{Sc}{Pr}\right)^{1/3}$$

Where:
- $Sh = k \cdot D_h / D_{AB}$ (Sherwood number)
- $Sc = \mu / (\rho \cdot D_{AB})$ (Schmidt number)
- $D_{AB}$ = binary diffusion coefficient [m²/s]

### 3.3 Condensation/Evaporation Rate

$$\Gamma = \sum_{i=1}^{n} M_i \cdot N_i \cdot a$$

Interface equilibrium: $y_i^{int} = K_i(T^{int}, P) \cdot x_i^{int}$

---

## 4. Pressure Drop Calculation

### 4.1 Total Pressure Gradient

$$-\frac{dP}{dz} = \left(-\frac{dP}{dz}\right)_{friction} + \left(-\frac{dP}{dz}\right)_{gravity} + \left(-\frac{dP}{dz}\right)_{acceleration}$$

### 4.2 Lockhart-Martinelli Correlation

$$\left(-\frac{dP}{dz}\right)_{friction} = \phi_L^2 \cdot \left(-\frac{dP}{dz}\right)_{L,alone}$$

Two-phase multiplier:
$$\phi_L^2 = 1 + \frac{C}{X} + \frac{1}{X^2}$$

Lockhart-Martinelli parameter:
$$X = \sqrt{\frac{(dP/dz)_L}{(dP/dz)_G}}$$

| Gas Flow | Liquid Flow | C Value |
|----------|-------------|---------|
| Turbulent | Turbulent | 20 |
| Laminar | Turbulent | 12 |
| Turbulent | Laminar | 10 |
| Laminar | Laminar | 5 |

### 4.3 Gravitational Pressure Drop

$$\left(-\frac{dP}{dz}\right)_{gravity} = \rho_m \cdot g \cdot \sin\theta$$

Mixture density: $\rho_m = \alpha_G \rho_G + (1-\alpha_G) \rho_L$

### 4.4 Acceleration Pressure Drop

$$\left(-\frac{dP}{dz}\right)_{acc} = G^2 \frac{d}{dz}\left[\frac{x^2}{\rho_G \alpha_G} + \frac{(1-x)^2}{\rho_L \alpha_L}\right]$$

---

## 5. Numerical Discretization

### 5.1 Staggered Grid

The solver uses a staggered grid where:
- **Scalar variables** (P, T, ρ, α) are stored at cell centers
- **Vector variables** (velocities) are stored at cell faces

```
    |----[i-1]----|-----[i]-----|----[i+1]----|
    |      ●      |      ●      |      ●      |   ← Scalars (P, T, ρ, α)
    |             ↑             ↑             |   ← Velocities (u_G, u_L)
         face i-½      face i+½
```

### 5.2 Finite Volume Method

General conservation equation:
$$\frac{\partial \phi}{\partial t} + \frac{\partial (u\phi)}{\partial z} = S_\phi$$

Discretized form:
$$\frac{\phi_i^{n+1} - \phi_i^n}{\Delta t} + \frac{(u\phi)_{i+½} - (u\phi)_{i-½}}{\Delta z} = S_{\phi,i}$$

### 5.3 TDMA Solver

The tri-diagonal system:
$$a_i \phi_{i-1} + b_i \phi_i + c_i \phi_{i+1} = d_i$$

**Forward Sweep:**
$$c'_1 = \frac{c_1}{b_1}, \quad d'_1 = \frac{d_1}{b_1}$$
$$c'_i = \frac{c_i}{b_i - a_i c'_{i-1}}, \quad d'_i = \frac{d_i - a_i d'_{i-1}}{b_i - a_i c'_{i-1}}$$

**Back Substitution:**
$$\phi_n = d'_n, \quad \phi_i = d'_i - c'_i \phi_{i+1}$$

### 5.4 Iterative Solution Procedure

```
1. Initialize: Set initial P, T, u_G, u_L, α profiles
2. Solve Momentum: Update velocities from pressure gradient
3. Solve Pressure: Apply pressure correction
4. Solve Mass: Update phase fractions from continuity
5. Solve Energy: Update temperatures from energy equation
6. Update Properties: Recalculate ρ, μ, k, h from EOS
7. Check Convergence: If ||residual|| < tolerance, stop; else goto 2
```

#### Steady vertical gas lift

Use the default steady solver for one straight upward leg with a nonreactive, multicomponent
gas and liquid at a common bulk temperature. Set the rise equal to the measured length.
This path accepts phase-specific flows in mol/s and uses the selected flow pattern for the
film area and transport coefficients. It assumes continuous liquid at the wall. It does not
predict flow-regime transitions, the injection valve, or the creation of a missing phase.

1. Flash the reservoir stream at the injection pressure and temperature. Add its gas and the
   lift gas to phase 0 and its oil to phase 1 of a fresh fluid. Keep both phase rates positive.
   Call `initProperties()` after setting the mixing rule. A TP flash of the combined inlet
   would remove the imposed initial split.
2. For a direct setup use `setLegPositions` and `setLegHeights` with endpoints 0 and $L$ in
   metres. Omit all three leg thermal arrays for an adiabatic run, or supply temperatures
   and both coefficient arrays at every endpoint. Call `createSystem()`, then `init()`.
   The factory `verticalPipe(fluid, diameter, length, nodes, true)` initializes the pipe for
   you. It takes diameter first, rejects lengths below one diameter, and defaults to a bubble
   film. Select `WallHeatTransferModel.ADIABATIC` explicitly for an insulated factory pipe.
3. Call `enableNonEquilibriumMassTransfer()`, choose a `MassTransferMode` and call `solve()`.
   The legacy `solveSteadyState(2)` also uses the configured solver enum. Leave separate
   phase heat transfer off for this common-temperature model. `FULL`, `SIMPLE`, equilibrium
   mass transfer and transient calculations use other paths.

The drift-flux closure follows the vertical Taylor-bubble relation used in
`TubingPerformance`. With phase superficial velocities $j_g,j_l$ in m/s, ID $D$ in m
and physical densities in kg/m³, the void fraction is

$$\alpha_g=\frac{j_g}{1.2(j_g+j_l)+0.35\sqrt{gD(\rho_l-\rho_g)/\rho_l}}.$$

Each pressure step uses the upstream holdup-weighted hydrostatic head and liquid wall
friction over the actual vertical distance, including half cells at the boundaries.
The energy step accounts for wall heat and the increase in potential energy. It solves for
temperature at fixed phase inventories. Acceleration and kinetic energy changes are neglected.
The Krishna–Standart film flux is limited by donor availability and a TP flash **on a copy**.
Adaptive integration subdivides a step when the permitted transfer would move more than 1%
of a component's total flow. Positive transfer adds to the liquid. `getMassTransferProfile`
reports the applied cumulative rate in mol/s starting at zero.

Check the pressure and holdup profiles, `getComponentMassBalance`, `getMassBalanceError`
and `getEnergyBalanceError` before using results. Repeat on a finer grid. An infeasible
pressure at or below 0.001 bara, failed film or energy convergence, or lost component balance
raises an exception. Discard partial profiles after a failed solve.

The executable example in `VerticalGasLiftTest` uses SRK with mixing rule 2 at 120 bara
and 363.15 K. Its 100 mol/s feed contains CO₂, C1, C2, C3, nC4, nC5, nC6, nC7, nC8
and nC10 at 2, 42, 7, 5, 4, 4, 4, 5, 5 and 22 mol/s respectively. Injection of
40 mol/s of 88 mol% methane and 12 mol% CO₂ gives about 109 bara after 300 m in
0.1 m ID adiabatic tubing. CO₂ dissolves while methane evaporates. This synthetic example
checks conservation and grid sensitivity. Qualify the slip and interfacial area against
measurements for the intended well, especially in gas-dominated or annular flow.

#### Steady bubble flow with finite-rate mass transfer

Outside the vertical case above, the default steady solver marches the phase component flow
rates for a two-phase bubble-flow inlet. Each film transfer removes a component from one phase and adds the same
amount to the other. The available donor flow and a local TP flash at the liquid temperature
and local pressure bound the transfer, so an explicit step cannot drive a component past that
reference equilibrium. This reference uses the continuous-liquid temperature even when the two
phase temperatures differ. Trace dispersed gas is retained for the phase property calculations.

The pressure march uses the liquid wall friction and the mixture hydrostatic head. Each
component's reported total mass transfer in mol/s is the change in its liquid-phase flow rate
between inlet and outlet, positive for dissolution. Both `getTotalMassTransferRate(component)`
and `getTotalMolarMassTransferRate(component)` report this applied rate in mol/s. Passing a node
index as the second argument to `getTotalMolarMassTransferRate` gives the cumulative transfer
from the inlet through that node. The local film flux is evaluated before limiting.

### 5.5 Boundary Conditions

| Location | Variable | Condition |
|----------|----------|-----------|
| Inlet (z=0) | P, T, u, α | Dirichlet (specified) |
| Outlet (z=L) | P | Dirichlet or extrapolated |
| Outlet (z=L) | T, u, α | Zero-gradient (Neumann) |

---

## 6. Flow Pattern Models

### 6.1 Supported Flow Patterns

| Pattern | Description | NeqSim Enum |
|---------|-------------|-------------|
| Stratified | Liquid bottom, gas top | `FlowPattern.STRATIFIED` |
| Stratified-Wavy | With interfacial waves | `FlowPattern.STRATIFIED_WAVY` |
| Annular | Liquid film, gas core | `FlowPattern.ANNULAR` |
| Slug | Alternating slugs/bubbles | `FlowPattern.SLUG` |
| Bubble | Gas bubbles in liquid | `FlowPattern.BUBBLE` |
| Droplet/Mist | Liquid drops in gas | `FlowPattern.DROPLET` |
| Churn | Chaotic oscillating | `FlowPattern.CHURN` |

### 6.2 Flow Pattern Detection Models

| Model | Description | NeqSim Enum |
|-------|-------------|-------------|
| Manual | User-specified | `FlowPatternModel.MANUAL` |
| Taitel-Dukler | Horizontal/near-horizontal | `FlowPatternModel.TAITEL_DUKLER` |
| Baker Chart | General correlation | `FlowPatternModel.BAKER_CHART` |
| Barnea | Unified model | `FlowPatternModel.BARNEA` |

---

## 7. NeqSim Implementation

### 7.1 Simplified API (Recommended)

The simplified API provides static factory methods and a structured result container for the most common use cases:

```java
// Create fluid system
SystemInterface fluid = new SystemSrkEos(293.15, 50.0);
fluid.addComponent("methane", 0.85, 0);
fluid.addComponent("water", 0.15, 1);
fluid.createDatabase(true);
fluid.setMixingRule(2);

// Create horizontal pipe using factory method
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.horizontalPipe(fluid, 0.15, 500, 50);

// Solve and get structured results
PipeFlowResult result = pipe.solve();

// Access results via the container
System.out.println("Pressure drop: " + result.getTotalPressureDrop() + " bar");
System.out.println("Outlet temperature: " + result.getOutletTemperature() + " K");
System.out.println(result);  // Prints formatted summary

// Export profiles for plotting
Map<String, double[]> data = result.toMap();
```

#### Static Factory Methods

| Method | Description |
|--------|-------------|
| `horizontalPipe(fluid, diameter, length, nodes)` | Horizontal pipe with stratified flow |
| `verticalPipe(fluid, diameter, length, nodes, upward)` | Vertical pipe (upward or downward flow) |
| `inclinedPipe(fluid, diameter, length, nodes, angleDeg)` | Inclined pipe at specified angle |
| `subseaPipe(fluid, diameter, length, nodes, seawaterTempC)` | Subsea pipeline with seawater cooling |
| `buriedPipe(fluid, diameter, length, nodes, groundTempC)` | Buried onshore pipeline |

#### Solve Methods

| Method | Description |
|--------|-------------|
| `solve()` | Solve and return `PipeFlowResult` |
| `solveWithMassTransfer()` | Enable mass transfer, solve, return result |
| `solveWithHeatAndMassTransfer()` | Enable heat & mass transfer, solve, return result |

### 7.2 Builder Pattern (Full Control)

For advanced configurations, use the fluent builder pattern:

```java
// Build pipe system with full control
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.builder()
    .withFluid(fluid)
    .withDiameter(0.15, "m")
    .withLength(500, "m")
    .withNodes(50)
    .withFlowPattern(FlowPattern.STRATIFIED)
    .withConvectiveBoundary(278.15, "K", 10.0)  // Ambient temp, U-value
    .build();

// Solve using simplified API
PipeFlowResult result = pipe.solve();
```

### 7.3 Inclined Pipe Configuration

```java
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.inclinedPipe(fluid, 0.1, 1000, 100, 15.0);

// Or using builder for more control
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.builder()
    .withFluid(fluid)
    .withDiameter(0.1, "m")
    .withLength(1000, "m")
    .withNodes(100)
    .withInclination(15, "degrees")  // 15° upward
    .withFlowPattern(FlowPattern.SLUG)
    .build();

// Check inclination
System.out.println("Inclination: " + pipe.getInclinationDegrees() + " degrees");
System.out.println("Is upward flow: " + pipe.isUpwardFlow());
```

### 7.4 Extracting Results

#### Using PipeFlowResult (Recommended)

```java
PipeFlowResult result = pipe.solve();

// Get summary values
double pressureDrop = result.getTotalPressureDrop();
double outletTemp = result.getOutletTemperature();
double tempChange = result.getTemperatureChange();

// Get profiles
double[] pressure = result.getPressureProfile();
double[] temperature = result.getTemperatureProfile();
double[] holdup = result.getLiquidHoldupProfile();
double[] gasVelocity = result.getGasVelocityProfile();
double[] liquidVelocity = result.getLiquidVelocityProfile();

// Export to map (for Jupyter/Python integration)
Map<String, double[]> data = result.toMap();
Map<String, Object> summary = result.getSummary();

// Print formatted summary
System.out.println(result);
```

#### Direct Access (Legacy)

```java
// Get profiles
double[] temperature = pipe.getTemperatureProfile();
double[] pressure = pipe.getPressureProfile();
double[] gasVelocity = pipe.getVelocityProfile(0);
double[] liquidVelocity = pipe.getVelocityProfile(1);
double[] liquidHoldup = pipe.getLiquidHoldupProfile();

// Get pressure drop breakdown
double totalDP = pipe.getTotalPressureDrop();
double frictionalDP = pipe.getFrictionalPressureDrop();
double gravitationalDP = pipe.getGravitationalPressureDrop();

// Get heat transfer info
double[] htc = pipe.getOverallInterphaseHeatTransferCoefficientProfile();
double totalHeatLoss = pipe.getTotalHeatLoss();

// Export to CSV
pipe.exportToCSV("results.csv");

// Get summary report
System.out.println(pipe.getSummaryReport());
```

**Pressure drop (steady-state):** The steady-state solver updates the pressure profile from an
integrated momentum balance (friction + gravity) after solving the phase momentum equations. This
ensures a physically consistent pressure drop along the pipe instead of keeping pressure nearly
constant due to a density-only correction.

### 7.5 Flow Pattern Detection

```java
// Enable automatic flow pattern detection
pipe.setFlowPatternModel(FlowPatternModel.TAITEL_DUKLER);
pipe.detectFlowPatterns();

// Get flow pattern at each node
FlowPattern[] patterns = pipe.getFlowPatternProfile();
int transitions = pipe.getFlowPatternTransitionCount();
```

### 7.6 Non-Equilibrium Mode

```java
// Using simplified API
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.horizontalPipe(fluid, 0.1, 100, 50);
PipeFlowResult result = pipe.solveWithHeatAndMassTransfer();

// Or using builder
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.builder()
    .withFluid(fluid)
    .withDiameter(0.1, "m")
    .withLength(100, "m")
    .withNodes(50)
    .enableNonEquilibriumMassTransfer()  // Enable mass transfer
    .enableNonEquilibriumHeatTransfer()  // Enable heat transfer
    .build();

PipeFlowResult result = pipe.solve();
```

---

## 8. Key Classes and Methods

### TwoPhasePipeFlowSystem

#### Static Factory Methods (Recommended)

| Method | Description |
|--------|-------------|
| `horizontalPipe(fluid, diam, len, nodes)` | Create horizontal pipe |
| `verticalPipe(fluid, diam, len, nodes, up)` | Create vertical pipe |
| `inclinedPipe(fluid, diam, len, nodes, angle)` | Create inclined pipe |
| `subseaPipe(fluid, diam, len, nodes, seaTemp)` | Create subsea pipeline |
| `buriedPipe(fluid, diam, len, nodes, groundTemp)` | Create buried pipeline |

#### Solve Methods

| Method | Description |
|--------|-------------|
| `solve()` | Solve and return `PipeFlowResult` |
| `solveWithMassTransfer()` | Enable mass transfer, solve |
| `solveWithHeatAndMassTransfer()` | Enable heat & mass transfer, solve |
| `solveSteadyState(UUID)` | Solve steady-state equations |
| `solveTransient(int, UUID)` | Solve transient equations |

#### Result Methods

| Method | Description |
|--------|-------------|
| `getTemperatureProfile()` | Temperature along pipe [K] |
| `getPressureProfile()` | Pressure along pipe [bar] |
| `getVelocityProfile(int phase)` | Phase velocity [m/s] |
| `getLiquidHoldupProfile()` | Liquid holdup [-] |
| `getTotalPressureDrop()` | Total ΔP [bar] |
| `exportToCSV(String path)` | Export results to CSV |
| `getSummaryReport()` | Formatted text summary |

### PipeFlowResult

| Method | Description |
|--------|-------------|
| `getTotalPressureDrop()` | Total pressure drop [bar] |
| `getInletPressure()` / `getOutletPressure()` | Inlet/outlet pressure [bar] |
| `getInletTemperature()` / `getOutletTemperature()` | Inlet/outlet temperature [K] |
| `getTemperatureChange()` | Temperature change [K] |
| `getPressureGradient()` | Pressure gradient [bar/m] |
| `getPressureProfile()` | Pressure array [bar] |
| `getTemperatureProfile()` | Temperature array [K] |
| `getLiquidHoldupProfile()` | Liquid holdup array [-] |
| `getGasVelocityProfile()` / `getLiquidVelocityProfile()` | Velocity arrays [m/s] |
| `getFlowPatternProfile()` | Flow pattern array |
| `toMap()` | Export profiles to Map (Jupyter-friendly) |
| `getSummary()` | Export summary to Map |

### TwoPhasePipeFlowSystemBuilder

| Method | Description |
|--------|-------------|
| `withFluid(SystemInterface)` | Set thermodynamic system |
| `withDiameter(double, String)` | Set pipe diameter |
| `withLength(double, String)` | Set pipe length |
| `withNodes(int)` | Set number of nodes |
| `withInclination(double, String)` | Set pipe inclination |
| `withFlowPattern(FlowPattern)` | Set initial flow pattern |
| `withWallTemperature(double, String)` | Constant wall temp BC |
| `withConvectiveBoundary(double, String, double)` | Convective BC |
| `withAdiabaticWall()` | Adiabatic BC |
| `build()` | Create the pipe system |

---

## 9. References

1. **Solbraa, E. (2002)**. "Measurement and Calculation of Two-Phase Flow in Pipes." PhD Thesis, Norwegian University of Science and Technology.

2. **Taitel, Y., & Dukler, A.E. (1976)**. "A model for predicting flow regime transitions in horizontal and near horizontal gas-liquid flow." AIChE Journal, 22(1), 47-55.

3. **Lockhart, R.W. and Martinelli, R.C. (1949)**. "Proposed Correlation of Data for Isothermal Two-Phase, Two-Component Flow in Pipes." Chemical Engineering Progress, 45(1), 39-48.

4. **Krishna, R. and Standart, G.L. (1976)**. "A multicomponent film model incorporating a general matrix method of solution to the Maxwell-Stefan equations." AIChE Journal, 22(2), 383-389.

5. **Gnielinski, V. (1976)**. "New equations for heat and mass transfer in turbulent pipe and channel flow." International Chemical Engineering, 16(2), 359-368.

---

*Document generated for NeqSim Two-Phase Pipe Flow Module*
