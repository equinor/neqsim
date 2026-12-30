---
title: "GibbsReactor and GibbsReactorCO2 — Reference Documentation"
description: "Comprehensive reference for NeqSim's Gibbs free energy minimisation reactors. Covers mathematical foundation, algorithm details, configuration parameters, usage examples, and literature references for chemical equilibrium calculations."
---

# GibbsReactor and GibbsReactorCO2 — Reference Documentation

## Isothermal heat duty

For a converged isothermal `GibbsReactor`, `getEnthalpyOfReactions()` is the
outlet minus inlet enthalpy rate in kW. Both streams are evaluated on copies
with the ideal-gas formation reference enabled. This includes the EOS residual
enthalpy once and preserves the connected streams' reference settings.

The existing `getPower()` convention gives heat **released** in W, so an
endothermic reformer reports negative power. Use `-getPower("kW")` for the
required heat input. An unconverged isothermal solve or an unavailable
formation reference gives NaN. Check `hasConverged()` and
`getElementMassBalanceConverged()` before using duty. For adiabatic service, see the energy modes below.

## 1. Overview

NeqSim provides two reactor classes for computing **chemical equilibrium** via Gibbs free energy minimisation:

| Class | Package | Purpose |
|-------|---------|---------|
| `GibbsReactor` | `neqsim.process.equipment.reactor` | Core solver — Newton-Raphson with Lagrange multipliers |
| `GibbsReactorCO2` | `neqsim.process.equipment.reactor` | Wrapper for acid gas (CO₂/H₂S/SO₂/NOₓ) systems |

Both are `TwoPortEquipment` (one inlet stream, one outlet stream) and integrate seamlessly with `ProcessSystem` flowsheets.

---

## 2. Mathematical Foundation

### 2.1 The Gibbs Minimisation Problem

At fixed temperature $T$ and pressure $P$, a closed system reaches chemical equilibrium when its total Gibbs free energy is minimised subject to conservation of each chemical element.

**Objective:**

$$
\min_{\mathbf{n}} \; G(\mathbf{n}) = \sum_{i=1}^{N_c} n_i \mu_i
$$

where $n_i$ is the molar amount of species $i$ and $\mu_i$ is its chemical potential:

$$
\mu_i = G_{f,i}^{\circ}(T) + RT\ln\varphi_i + RT\ln y_i + RT\ln\left(\frac{P}{P^{\circ}}\right)
$$

- $G_{f,i}^{\circ}(T)$: standard Gibbs energy of formation at temperature $T$ (from Gibbs database, polynomial in $T$)
- $\varphi_i$: fugacity coefficient from the equation of state (SRK, PR, CPA, etc.)
- $y_i = n_i / N$: mole fraction, $N = \sum_j n_j$
- $P^{\circ} = 1$ bar: reference pressure

**Constraints:** Element balance for each element $k$:

$$
\sum_{i=1}^{N_c} a_{ki} n_i = b_k, \quad k = 1, \ldots, N_e
$$

where $a_{ki}$ is the number of atoms of element $k$ in species $i$, and $b_k$ is the total moles of element $k$ in the feed.

**References:**
- White, W. B., Johnson, S. M., and Dantzig, G. B. (1958). *Chemical Equilibrium in Complex Mixtures.* J. Chem. Phys. **28**(5), 751–755.
- Smith, W. R. and Missen, R. W. (1982). *Chemical Reaction Equilibrium Analysis: Theory and Algorithms.* Wiley.

### 2.2 Lagrangian Formulation

Introducing Lagrange multipliers $\lambda_k$ for the element constraints:

$$
\mathcal{L}(\mathbf{n}, \boldsymbol{\lambda}) = G(\mathbf{n}) - \sum_{k=1}^{N_e} \lambda_k \left(\sum_i a_{ki} n_i - b_k\right)
$$

The KKT (stationarity) conditions give the equilibrium equations $F_i = 0$:

$$
F_i \equiv \frac{\partial \mathcal{L}}{\partial n_i} = G_{f,i}^{\circ}(T) + RT\ln\varphi_i + RT\ln y_i + RT\ln P - \sum_{k} \lambda_k a_{ki} = 0
$$

Combined with the element balance constraints, this forms a system of $N_c + N_e$ nonlinear equations in $N_c + N_e$ unknowns ($\mathbf{n}$ and $\boldsymbol{\lambda}$).

### 2.3 Newton-Raphson Solver

The system is solved by Newton-Raphson iteration. At iteration $(m)$, solve:

$$
\begin{pmatrix} \mathbf{J} & -\mathbf{A}^T \\ \mathbf{A} & \mathbf{0} \end{pmatrix}
\begin{pmatrix} \Delta\mathbf{n} \\ \Delta\boldsymbol{\lambda} \end{pmatrix}
= -\begin{pmatrix} \mathbf{F} \\ \mathbf{b} - \mathbf{A}\mathbf{n}^{(m)} \end{pmatrix}
$$

where the Jacobian entries are:

$$
J_{ii} = \frac{\partial F_i}{\partial n_i} = RT\left(\frac{1}{n_i} - \frac{1}{N} + \frac{\partial \ln\varphi_i}{\partial n_i}\right)
$$

$$
J_{ij} = \frac{\partial F_i}{\partial n_j} = RT\left(-\frac{1}{N} + \frac{\partial \ln\varphi_i}{\partial n_j}\right), \quad i \neq j
$$

The fugacity coefficient derivatives $\partial\ln\varphi_i / \partial n_j$ are **dimensionless** quantities computed by the equation of state (stored in `logfugcoefdN` in the phase model).

**Update with damping:**

$$
n_i^{(m+1)} = n_i^{(m)} + \alpha \cdot \Delta n_i
$$

$$
\lambda_k^{(m+1)} = \lambda_k^{(m)} + \alpha_\lambda \cdot \Delta\lambda_k
$$

where $\alpha \in (0, 1]$ is the composition damping factor (typically 0.01--0.05).

### 2.3.1 LU Decomposition for the Linear System

The Newton step $\Delta\mathbf{x} = -J^{-1}\mathbf{F}$ is computed by solving $J \cdot \Delta\mathbf{x} = -\mathbf{F}$ via LU decomposition rather than explicitly inverting $J$. This is the standard approach recommended by Nocedal & Wright (2000, Ch. 3):

- **Cost:** $O(n^3/3)$ vs $O(n^3)$ for explicit inversion — roughly 3× faster
- **Stability:** avoids amplifying round-off errors through matrix inversion
- **Fallback:** if LU decomposition fails (singular matrix), the solver falls back to Moore-Penrose pseudo-inverse

### 2.3.2 Adaptive Step Sizing (NASA CEA-Style)

When enabled (`setUseAdaptiveStepSize(true)`), the fixed damping factor is replaced with an adaptive step size computed each iteration, following the NASA CEA approach (Gordon & McBride, 1994):

$$
\alpha = \min\left(1,\; \min_{i \in \text{major}} \frac{\ln 5 \cdot n_i}{|\Delta n_i|}\right)
$$

where "major" components are those with $n_i > 0.001 \cdot N$. Minor species (< 0.1% of total) are excluded from the limiting so they can grow rapidly from near-zero. An additional negativity guard ensures $n_i + \alpha \cdot \Delta n_i > 0$.

**References:**
- Nocedal, J. and Wright, S. J. (2006). *Numerical Optimization.* 2nd ed., Springer. — Chapter 3 (LU solve), Chapters 18-19 (equality-constrained optimisation).
- Gordon, S. and McBride, B. J. (1994). *Computer Program for Calculation of Complex Chemical Equilibrium Compositions and Applications.* NASA RP-1311. — Step limiting algorithm.

### 2.4 Log-Mole Column Scaling (Gordon-McBride)

For systems with trace species (e.g., S₈ at ppb alongside CO₂ at 99.9%), the standard Jacobian is ill-conditioned because the diagonal term $RT/n_i$ becomes very large for small $n_i$.

The **log-mole scaling** transforms the Newton variable from $\Delta n_j$ to $\Delta\ln n_j$ by multiplying each Jacobian column $j$ by $n_j$:

$$
J'_{ij} = J_{ij} \cdot n_j
$$

After solving for $\Delta\ln n_j$, compositions are updated as:

$$
n_j^{(m+1)} = n_j^{(m)} + \alpha \cdot n_j^{(m)} \cdot \Delta\ln n_j
$$

The fixed-damping isothermal solver starts with a lower bound of 1e-6 mol on
the amount used in the Jacobian diagonal. This lets trace products grow. If
the full step falls below the default 1e-3 threshold after the minimum iteration
count and the requested tolerance still requires refinement, the solver switches
to the logarithmic derivative at the updated amount (minimum 1e-15 mol).
It scales only columns for species below 1e-6 mol, including their element
balance entries. Convergence still uses the full unscaled Newton step, including
the Lagrange multiplier changes. Adaptive, Armijo, regularized and adiabatic
runs keep their existing treatment.

The [steam reforming regression](../../neqsim-process/src/test/java/neqsim/process/equipment/reactor/GibbsReactorTraceReformingTest.java)
checks a 3e-5 tolerance at 25 bara and independently counts C, H, O and N atoms
in both streams. A small step alone does not establish agreement with experimental
equilibrium compositions.

**References:**
- Gordon, S. and McBride, B. J. (1994). *Computer Program for Calculation of Complex Chemical Equilibrium Compositions and Applications.* NASA Reference Publication 1311.
- Reynolds, W. C. (1986). *The Element Potential Method for Chemical Equilibrium Analysis.* Stanford University, Dept. Mechanical Engineering.

### 2.5 Adiabatic Mode

With the formation balance enabled, the adiabatic temperature target is

$$
H_\text{outlet}(T^{(m+1)}) = H_\text{inlet}
$$

The temperature update is computed from:

$$
\Delta T = \frac{H_\text{inlet} - H_\text{outlet}(T^{(m)})}{\overline{C}_p}
$$

where $\overline{C}_p$ is the mixture heat capacity. The formation balance uses the same EOS reference for both streams.

---

## 3. GibbsReactor — Detailed API

### 3.1 Construction

```java
// With inlet stream (standard usage)
GibbsReactor reactor = new GibbsReactor("name", inletStream);

// Name only (stream set later)
GibbsReactor reactor = new GibbsReactor("name");
```

### 3.2 Configuration Methods

#### Energy Mode

```java
// Enum-based (preferred)
reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
reactor.setEnergyMode(GibbsReactor.EnergyMode.ADIABATIC);

// String-based
reactor.setEnergyMode("isothermal");
reactor.setEnergyMode("adiabatic");
```

| Mode | Behaviour |
|------|-----------|
| `ISOTHERMAL` | Temperature fixed at inlet value. Reactor reports power released to the surroundings. |
| `ADIABATIC` | No external heat. Select the fixed formation-basis target explicitly. |

The default adiabatic calculation retains the incremental reaction-enthalpy
update for compatibility. Its power diagnostic does not measure heat transfer
across the adiabatic boundary.

For adiabatic `GibbsReactor` studies with reviewed formation data, select
`setUseFormationEnthalpyBalance(true)` before running. Check `hasConverged()`,
`getAdiabaticEnergyResidual()` in W and each element balance. A passing
element-derived mass check can coexist with a failed stream-mass check
when component molar masses are rounded. Report both.

The opt-in balance holds the actual feed enthalpy fixed before adding any
species seeds. It evaluates each Newton composition in a separate homogeneous
fluid with the same EOS and ideal-gas formation reference. The step is
$(H_{feed}-H_{trial})/C_{p,trial}$ at fixed pressure and trial amounts.
The composition criterion and a temperature correction within $10^{-6}$ K
must both pass. The flashed outlet must also satisfy that temperature-equivalent
energy tolerance. The signed residual is outlet minus inlet in W. It is NaN
if no final balance was evaluated. Missing formation data raise an error.
A converged run reports zero external power. A failed solve reports NaN.

For example, feed 1 mol/s methane and 3 mol/s water at 1000 K and 10 bara with
SRK, classic mixing and zero initial hydrogen, CO and CO2. Restrict the species
to those five, use damping 0.05, 3000 maximum iterations and composition
tolerance $10^{-7}$. The formation balance gives 789.856 K, matching the root
of the isothermal equilibrium outlet enthalpy minus the original feed enthalpy.
The legacy update gives 799.41 K. This comparison checks energy consistency,
not experimental conversion or reactor sizing.

#### Solver Parameters

| Method | Default | Description |
|--------|---------|-------------|
| `setMaxIterations(int n)` | 5000 | Maximum Newton-Raphson iterations |
| `setConvergenceTolerance(double tol)` | 1e-3 | Convergence criterion: $\lVert\Delta\mathbf{x}\rVert < \text{tol}$ |
| `setDampingComposition(double alpha)` | 0.05 | Step size damping factor $\alpha$ for composition updates |
| `setMinIterations(int n)` | 100 | Minimum iterations before convergence is checked |
| `setUseAdaptiveStepSize(boolean)` | false | Enable NASA CEA-style adaptive step sizing |
| `setUseArmijoLineSearch(boolean)` | false | Enable Armijo backtracking line search |
| `setUseRegularization(boolean)` | false | Enable Tikhonov regularization for ill-conditioned Jacobians |

**Guidance for choosing $\alpha$:**
- `0.001`–`0.01`: Very conservative, for stiff acid gas systems or near-pure compositions
- `0.01`–`0.05`: Standard range for most applications
- `0.05`–`0.1`: Aggressive, for well-conditioned simple systems (e.g., combustion)

#### Adaptive Step Sizing

When `setUseAdaptiveStepSize(true)` is enabled, the solver automatically computes the step size each iteration using NASA CEA-style step limiting (Gordon & McBride, 1994). Instead of a fixed damping factor, the algorithm:

1. Starts with $\alpha = 1.0$ (full Newton step)
2. Limits $\alpha$ so that no major component (> 0.1% of total moles) changes by more than a factor of $e^{\ln 5} \approx 5$ in a single step
3. Prevents any component from going negative
4. Floors $\alpha$ at $10^{-4}$ to avoid vanishingly small steps

This allows larger steps when safe and smaller steps near steep gradients, typically reducing iteration count significantly for isothermal systems.

#### Minimum Iterations

The solver requires at least `minIterations` iterations before declaring convergence, even if $\lVert\Delta\mathbf{x}\rVert < \text{tol}$. This prevents premature termination in adiabatic mode where the temperature update lags behind composition convergence. The default of 100 is conservative; for simple isothermal cases, `setMinIterations(3)` combined with adaptive step sizing can reduce total iterations from hundreds to tens.

#### Armijo Backtracking Line Search

When enabled (`setUseArmijoLineSearch(true)`), the solver performs a backtracking line search after each Newton step to ensure the Gibbs energy decreases sufficiently — the Armijo (sufficient decrease) condition:

$$
G(\mathbf{n} + \alpha \Delta\mathbf{n}) \leq G(\mathbf{n}) + c_1 \alpha \nabla G^T \Delta\mathbf{n}
$$

If the condition is not met, the step size $\alpha$ is reduced by the contraction factor $\rho$ and retried.

| Parameter | Method | Default | Description |
|-----------|--------|---------|-------------|
| Sufficient decrease | `setArmijoC1(double)` | 1e-4 | Armijo constant $c_1$ |
| Contraction factor | `setArmijoRho(double)` | 0.5 | Step size reduction per backtrack |
| Max backtracks | `setArmijoMaxBacktracks(int)` | 20 | Maximum number of backtracking steps |

```java
reactor.setUseArmijoLineSearch(true);
reactor.setArmijoC1(1e-4);          // default
reactor.setArmijoRho(0.5);           // default
reactor.setArmijoMaxBacktracks(20);  // default
```

#### Tikhonov Regularization

When enabled (`setUseRegularization(true)`), the solver regularizes the Hessian block of the Jacobian when its condition number exceeds a threshold:

$$
\tilde{H} = H + \tau I, \quad \tau = \max(\tau_0, 10^{-8}\max_i |H_{ii}|)
$$

The trigger uses the condition number of the full constrained Jacobian. The
composition block is shifted **before** solving for the Newton direction. The
modified matrix is used even if its condition number remains above the threshold.
The recorded condition number is measured after this optional shift. The full
matrix remains a saddle-point system; regularization does not guarantee that
every singularity or thermodynamic convergence problem can be resolved.

| Parameter | Method | Default | Description |
|-----------|--------|---------|-------------|
| Condition threshold | `setRegularizationThreshold(double)` | 1e10 | $\kappa_{\max}$: trigger regularization when condition number exceeds this |
| Regularization scale | `setRegularizationTau(double)` | 1e-6 | $\tau_0$: minimum diagonal shift |

```java
reactor.setUseRegularization(true);
reactor.setRegularizationThreshold(1e10);  // default
reactor.setRegularizationTau(1e-6);        // default
```

#### Species Management

```java
// Mark a component as non-reactive (excluded from equilibrium)
reactor.setComponentAsInert("nitrogen");
reactor.setComponentAsInert("CO2");

// Include all species from the GibbsReactDatabase (not just those in the inlet)
reactor.setUseAllDatabaseSpecies(true);  // default: false
```

#### Jacobian Formulation

The off-diagonal Jacobian elements always use the thermodynamically correct formulation
with the `RT` factor: `∂gᵢ/∂nⱼ = RT·(-1/N + dfugdn)`. The legacy `setUseConsistentOffDiagonal()`
API is deprecated — the correct formulation is always enabled.

### 3.3 Running the Reactor

```java
reactor.run();  // standard execution

// Or with UUID for tracking
reactor.run(UUID.randomUUID());
```

Internally, `run()` calls `solveGibbsEquilibrium(dampingComposition)` which executes the full Newton-Raphson iteration loop. The linear system $J \cdot \Delta\mathbf{x} = -\mathbf{F}$ is solved using LU decomposition (EJML `solve()`), which is ~3× faster and more numerically stable than explicit matrix inversion.

### 3.4 Results — Convergence Diagnostics

```java
boolean ok = reactor.hasConverged();              // Did Newton-Raphson converge?
int niter = reactor.getActualIterations();         // Iterations performed
double err = reactor.getFinalConvergenceError();   // Final ||Δx|| norm
double mbErr = reactor.getMassBalanceError();       // Mass balance error (%)
boolean mbOk = reactor.getMassBalanceConverged();   // Mass balance < 0.001%?
double elementMbErr = reactor.getElementMassBalanceError();
boolean elementMbOk = reactor.getElementMassBalanceConverged();
```

For reacting systems, prefer the element-derived diagnostic when verifying
physical conservation. It converts the conserved C/H/O/N/S/Ar inventories to
mass with one consistent set of atomic molar masses. The legacy stream-based
diagnostic uses component molar masses, which are rounded independently and can
show a small apparent imbalance even when every element is conserved exactly.
The legacy stream mass criterion remains unchanged. The element diagnostics use
the actual stream after its outlet flash. A change in species amounts across that
flash or a change in an inert feed rate invalidates solver convergence. Check the
separate element criterion too, since a small Newton step alone need not meet the
0.001% element-derived mass limit.

#### Choosing the fugacity basis

The default isothermal iteration retains the initial fugacity coefficients while
updating mole fractions. This is a fixed-coefficient approximation. For an EOS
evaluation at each accepted homogeneous composition, enable
`setReconcileCompositionBeforeFugacity(true)` before running the reactor.
For example, in SRK methanol synthesis the equilibrium reaction quotient for
CO + 2 H₂ ⇌ CH₃OH depends only on temperature. Use $a_i = y_i \phi_i P/(1\,\mathrm{bar})$ and
compare $a_{\mathrm{CH_3OH}}/(a_{\mathrm{CO}} a_{\mathrm{H_2}}^2)$ at two
pressures with a common temperature, species set and thermodynamic reference.

`getFugacityCoefficient(0)` returns an array in component order for the
homogeneous reaction state. Its argument selects a phase. A component name
such as `methanol` is not a component selector. The outlet stream then performs
a separate TP flash. If it splits, use each outlet phase's own composition
and fugacity coefficients together. Combining bulk fractions with one phase's
coefficients gives an inconsistent quotient. This sequential calculation does
not solve simultaneous chemical and multiphase equilibrium.

### 3.5 Results — Thermodynamic Quantities

```java
double dH = reactor.getEnthalpyOfReactions();     // Isothermal heat input (kW)
double dT = reactor.getTemperatureChange();        // Cumulative ΔT (K, adiabatic mode)
double power = reactor.getPower();                 // Power in W
double powerKW = reactor.getPower("kW");           // Power in kW
double powerMW = reactor.getPower("MW");           // Power in MW
```

### 3.6 Results — Outlet Composition

```java
// Access the outlet stream's thermo system
SystemInterface outlet = reactor.getOutletStream().getThermoSystem();

// Component mole fractions
double z_i = outlet.getComponent("H2S").getz();

// Convert to ppm
double ppm_i = z_i * 1e6;

// Full fluid properties
outlet.initProperties();
double rho = outlet.getDensity("kg/m3");
```

### Convergence return values and fallback thermodynamics

`solveGibbsEquilibrium()` returns `false` when the iteration limit is reached
without convergence, consistent with `hasConverged()`. `run()` retains the last
iterate for diagnosis, so callers must check convergence before using results.
The convergence tolerance applies to the norm of the full Newton vector,
including multiplier changes, **before** composition damping.

When direct Gibbs polynomial coefficients are unavailable, the fallback obtains
heat capacities from the thermodynamic component database and subtracts the
elemental reference contributions. Stored Cp columns in the Gibbs CSV remain
available through the legacy getter; they do not control that fallback. The
corrected integration constant is
$J = \Delta H_f^\circ - (\Delta A T_r + \Delta B T_r^2/2 + \Delta C T_r^3/3 + \Delta D T_r^4/4)/1000$,
in kJ/mol. This preserves both the reference Gibbs energy and
$H=-T^2\,d(G/T)/dT$. The diagnostic `calculateEntropy()` returns kJ/(mol K).

### 3.7 Advanced — Jacobian Inspection

For diagnostic purposes, the Jacobian and its inverse can be inspected:

```java
double[][] J = reactor.getJacobianMatrix();          // Deep copy
double[][] Jinv = reactor.getJacobianInverse();       // Deep copy
List<String> rowLabels = reactor.getJacobianRowLabels();  // e.g., ["F_H2S", "F_SO2", ..., "Balance_S"]
List<String> colLabels = reactor.getJacobianColLabels();  // e.g., ["n_H2S", "n_SO2", ..., "lambda_S"]
boolean valid = reactor.verifyJacobianInverse();       // J * J^-1 ≈ I?
```

### 3.8 Advanced — Convergence History

When Armijo or regularization is enabled, diagnostic histories are recorded at each iteration. These are also available with the baseline solver for monitoring convergence behavior:

```java
// Gibbs energy at each iteration — should decrease monotonically
List<Double> gibbsHistory = reactor.getGibbsEnergyHistory();

// Condition number at each iteration — monitors numerical stability
List<Double> condHistory = reactor.getConditionNumberHistory();

// Step size at each iteration — tracks damping/Armijo behavior
List<Double> stepHistory = reactor.getStepSizeHistory();

// Element balance error at each iteration — monitors constraint satisfaction
List<Double> balanceHistory = reactor.getElementBalanceErrorHistory();
```

These histories enable post-hoc analysis of convergence difficulties and can be plotted to diagnose solver behavior.

### 3.9 Advanced — Objective Function Inspection

```java
// Get the residual vector F (should be ≈0 at equilibrium)
Map<String, Double> fValues = reactor.getObjectiveFunctionValues();

// Get the full minimisation vector [F; b-An] and its labels
double[] minVec = reactor.getObjectiveMinimizationVector();
List<String> minLabels = reactor.getObjectiveMinimizationVectorLabels();
```

### 3.10 Mixture Thermodynamic Properties

```java
double H = reactor.getMixtureEnthalpy();           // H(T) in kJ using Gibbs database
double G = reactor.getMixtureGibbsEnergy();         // G(T) in kJ using Gibbs database
double Hstd = reactor.calculateMixtureEnthalpyStandard(names, moles, componentMap);  // H(298.15K)
```

---

## 4. GibbsReactorCO2 — Acid Gas Wrapper

### 4.1 Purpose

`GibbsReactorCO2` is a convenience wrapper that automatically selects the appropriate reaction pathway for acid gas systems. It is designed for CO₂ transport and storage applications where trace contaminants (H₂S, SO₂, NOₓ, O₂) undergo reactions in the dense CO₂ phase.

### 4.2 Construction

```java
GibbsReactorCO2 reactor = new GibbsReactorCO2("acid gas reactor", inletStream);
reactor.run();
StreamInterface outlet = reactor.getOutletStream();
```

The wrapper selects the stages from the feed composition. It solves on a cloned
feed at 10⁸ mol/s so that 1 ppm represents 100 mol/s, well above the fixed
component seeds and Newton tolerance. It restores the physical inlet mass rate
before flashing the outlet. Specify the actual pipeline rate on the inlet.

Check `isReactionSkipped()` first. For a reacting feed, `hasConverged()` requires
each internal stage to converge and the published outlet to pass the element
audit. `getElementBalanceErrors()` gives signed outlet minus inlet amounts in
mol/s for elements represented in the Gibbs database. The audit checks every
element against 0.1% of its own feed inventory and requires zero for an absent
element. `isElementBalanceSatisfied()` reports this check independently. A
balanced outlet can still be an unconverged iterate.

### 4.3 Automatic Routing Logic

The reactor inspects inlet composition (in ppm) and selects one of three pathways:

| Condition | Pathway | Description |
|-----------|---------|-------------|
| NO₂ > 0.01 ppm AND H₂S > 0.01 ppm | Single reactor | Both species react together |
| O₂ > 0.01 ppm | Two-stage oxidation | Stage 1: H₂S oxidation; Stage 2: SO₂ processing |
| Otherwise | Single reactor with SO₂ inert | SO₂ is marked non-reactive |

The second stage retains the historical rule that oxygen is inert at or
below 0.01 **mole fraction** (1%). This is separate from the 0.01 ppm inlet
routing test. Changing the second-stage rule changes the predicted products
and requires separate chemistry validation.

### 4.4 CO₂ Density Guard

The wrapper uses bulk fluid density as a proxy for CO₂ density. It passes the
inlet through unchanged below 300 kg/m³ or at zero flow. A bypass reports
`isReactionSkipped()` true, `hasConverged()` false and an empty residual map.

### 4.5 Default Configuration

Each internal `GibbsReactor` is created with:

| Parameter | Value |
|-----------|-------|
| Damping ($\alpha$) | 0.01 |
| Max iterations | 15000 |
| Convergence tolerance | 1e-3 |
| Energy mode | Isothermal |
| Database species | false (inlet species only) |

**Default inert components:** CO, COS, CO₂, ammonia, hydrogen, N₂O₃, nitrogen, N₂H₄, N₂O

The two-stage pathway uses the RT-corrected Jacobian (now always enabled) on both the H₂S and SO₂ reactors.

### 4.6 Limitations

- Only **bulk (homogeneous) phase reactions** are modelled. Surface reactions, heterogeneous catalysis, and interfacial phenomena are not included.
- The model assumes thermodynamic equilibrium is reached. No kinetic rate expressions or residence time effects.
- The CO₂ density threshold (300 kg/m³) is a heuristic — real reaction rates depend on temperature, catalysis, and contact time.

---

## 5. Gibbs Thermodynamic Database

### 5.1 Data Source

The reactor reads species thermodynamic data from `GibbsReactDatabase.csv` in `neqsim-process/src/main/resources/data/`. Each entry provides:

- Gibbs energy of formation $G_f^{\circ}(T)$ via polynomial coefficients
- Enthalpy of formation $H_f^{\circ}(T)$ via polynomial coefficients
- Elemental composition ($a_{ki}$): number of O, N, C, H, S, Ar, Na atoms per molecule, plus signed charge

### 5.2 Available Elements

The balance arrays use **O, N, C, H, S, Ar, Z, Na**. The original indices
0–6 retain their names; sodium is appended at index 7. Use `getElementNames()`
to interpret diagnostic arrays rather than assuming a fixed length. CSV columns
are matched by name, so sodium, argon, and charge have distinct balances. `Z`
is signed net charge in molar charge equivalents and has zero atomic mass.

Zero net feed charge does not exclude ionic candidates. The solver enforces an
independent set of stoichiometric constraints; a charge row that is already a
linear combination of atom balances is redundant and is omitted from the
Jacobian. Diagnostics still report all eight balances. Charge conservation does
not establish that the selected EOS and standard-state data are suitable for
aqueous electrolyte equilibrium.

### 5.3 Species Matching

Components in the inlet stream are matched (case-insensitive) to the Gibbs database. Unmatched components are treated as pass-through (moles unchanged). When `setUseAllDatabaseSpecies(true)` is called, missing database species are added at zero feed inventory. Candidates requiring an absent atom are excluded before the remaining reaction variables are seeded. Existing feed quantities are preserved.

---

## 6. Usage Examples

### 6.1 Methane Combustion (Adiabatic)

```java
SystemInterface system = new SystemSrkEos(298.15, 100.0);
system.addComponent("methane", 0.25);
system.addComponent("oxygen", 1.0);
system.addComponent("nitrogen", 1.0);
system.addComponent("CO2", 0.0);
system.addComponent("water", 0.0);
system.addComponent("CO", 0.0);
system.setMixingRule(2);

Stream inlet = new Stream("Feed", system);
inlet.run();

GibbsReactor reactor = new GibbsReactor("Combustion", inlet);
reactor.setEnergyMode(GibbsReactor.EnergyMode.ADIABATIC);
reactor.setDampingComposition(0.01);
reactor.setMaxIterations(5000);
reactor.setConvergenceTolerance(1e-3);
reactor.run();

// Adiabatic flame temperature
double T_flame = reactor.getOutletStream().getThermoSystem().getTemperature(); // ~2200 K
```

### 6.2 Ammonia Synthesis (Isothermal, High Pressure)

```java
SystemInterface system = new SystemSrkEos(298.15, 100.0);
system.addComponent("hydrogen", 1.5);
system.addComponent("nitrogen", 0.5);
system.addComponent("ammonia", 0.0);
system.setMixingRule(2);

Stream inlet = new Stream("Feed", system);
inlet.setPressure(300, "bara");
inlet.setTemperature(450, "K");
inlet.run();

GibbsReactor reactor = new GibbsReactor("Haber-Bosch", inlet);
reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
reactor.setDampingComposition(0.05);
reactor.setMaxIterations(2500);
reactor.setConvergenceTolerance(1e-6);
reactor.run();

// At 450 K, 300 bar: ~93% ammonia conversion
double z_NH3 = reactor.getOutletStream().getThermoSystem().getComponent("ammonia").getz();
```

### 6.3 Sulfur Deposition from Sour Gas (Isothermal)

```java
SystemInterface system = new SystemSrkCPAstatoil(298.15, 1.0);
system.addComponent("methane", 1e6);
system.addComponent("H2S", 10.0);
system.addComponent("oxygen", 2.0);
system.addComponent("SO2", 0.0);
system.addComponent("SO3", 0.0);
system.addComponent("sulfuric acid", 0.0);
system.addComponent("water", 0.0);
system.addComponent("S8", 0.0);
system.setMixingRule(2);

Stream inlet = new Stream("Sour Gas", system);
inlet.setPressure(10, "bara");
inlet.setTemperature(100, "C");
inlet.run();

GibbsReactor reactor = new GibbsReactor("Sulfur Formation", inlet);
reactor.setUseAllDatabaseSpecies(false);
reactor.setDampingComposition(0.001);
reactor.setMaxIterations(10000);
reactor.setConvergenceTolerance(1e-3);
reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
reactor.run();

// Check S8 formation
double ppm_S8 = reactor.getOutletStream().getThermoSystem().getComponent("S8").getz() * 1e6;
```

### 6.4 Acid Gas Equilibrium in CO₂ Transport (GibbsReactorCO2)

```java
SystemSrkEos system = new SystemSrkEos(283.15, 100.0);
system.addComponent("CO2", 999920.0);
system.addComponent("water", 50.0);
system.addComponent("H2S", 10.0);
system.addComponent("oxygen", 20.0);
for (String name : new String[] {"SO2", "NO2", "NO", "sulfuric acid", "nitric acid", "S8"}) {
    system.addComponent(name, 0.0);
}
system.setMixingRule("classic");
Stream inlet = new Stream("CO2 pipeline", system);
inlet.setFlowRate(100000.0, "kg/hr");
inlet.run();

GibbsReactorCO2 reactor = new GibbsReactorCO2("Acid gas equilibrium", inlet);
reactor.run();
if (reactor.isReactionSkipped()) {
    throw new IllegalStateException("Reaction bypassed");
}
if (!reactor.hasConverged()) {
    throw new IllegalStateException("Diagnostic outlet only. Residuals in mol/s " + reactor.getElementBalanceErrors());
}
SystemInterface outlet = reactor.getOutletStream().getThermoSystem();
double sulfurPpm = outlet.getComponent("S8").getz() * 1e6;
```

This nitrogen-free numerical control gives about 1.25 ppm S₈ molecules, or
10 ppm sulfur atoms. Use element molar rates for conservation checks because
the total molar flow can change.

---

## 7. Troubleshooting

### Non-Convergence

| Symptom | Likely Cause | Fix |
|---------|-------------|-----|
| Oscillating residuals, never converges | Damping too large | Reduce `setDampingComposition()` (try 0.001) |
| Very slow convergence (> 10000 iter) | Damping too small or stiff system | Enable `setUseAdaptiveStepSize(true)` with `setMinIterations(3)` for isothermal, or increase damping |
| `GibbsReactorCO2.hasConverged()` is false | Bypass, a stage reached its iteration limit, or element imbalance | Inspect `isReactionSkipped()`, the logged stage status and `getElementBalanceErrors()`. Use an unconverged outlet for diagnostics only. |
| Mass balance error > 0.1% | Premature convergence | Decrease `setConvergenceTolerance()` (try 1e-6) |
| Converges but takes 100+ iterations for simple system | `minIterations` too high | Set `setMinIterations(3)` + `setUseAdaptiveStepSize(true)` |

### Zero or Unexpected Moles

- Ensure product species are added to the fluid at **0.0 moles** before running — the solver can only produce species that exist in the system.
- Check that species are in the Gibbs database (`GibbsReactDatabase.csv`). Unrecognised species pass through unchanged.

### Phase Issues

- All phases in the inlet contribute their **total component inventory**. The cloned working fluid is consolidated into one homogeneous phase before reaction iterations. The final outlet stream is flashed.
- Immediately before the outlet flash, the working fluid's bulk and phase mole fractions are reconciled with its component inventories. This makes `getz()` in the flashed stream describe the reported component moles. Check `hasConverged()` and the element-balance diagnostics separately before treating those amounts as an equilibrium prediction.
- The `GibbsReactorCO2` wrapper also refreshes the working composition and fugacity properties after each iteration. Absolute Newton-vector amounts are synchronized into every stored phase slot before deriving bulk fractions. This prevents incremental trace-species updates beside a large CO₂ inventory, or later reactivation of an inactive slot, from feeding a non-normalized composition to the outlet flash. Components outside the Gibbs database retain their feed inventory. Generic reactors opt into this iterative update with `setReconcileCompositionBeforeFugacity(true)`. Both modes synchronize bulk inventory before the outlet flash. Some acid-gas cases can still exhaust the iteration limit; matching selected ppm assertions is not proof of convergence.
- This is a homogeneous reaction calculation followed by a phase flash, not simultaneous multiphase reactive equilibrium. A condensed feed does not by itself establish validity of the homogeneous reaction model.
- For solid sulfur (S₈) precipitation, use `ThermodynamicOperations.TPSolidflash()` on the outlet.

---

## 8. Literature References

1. White, W. B., Johnson, S. M., and Dantzig, G. B. (1958). *Chemical Equilibrium in Complex Mixtures.* J. Chem. Phys. **28**(5), 751–755.
2. Smith, W. R. and Missen, R. W. (1982). *Chemical Reaction Equilibrium Analysis: Theory and Algorithms.* Wiley.
3. Gordon, S. and McBride, B. J. (1994). *Computer Program for Calculation of Complex Chemical Equilibrium Compositions and Applications.* NASA Reference Publication 1311.
4. Reynolds, W. C. (1986). *The Element Potential Method for Chemical Equilibrium Analysis.* Stanford University.
5. Nocedal, J. and Wright, S. J. (2006). *Numerical Optimization.* 2nd ed., Springer.
6. Eriksson, G. (1971). *Thermodynamic Studies of High Temperature Equilibria. III. SOLGAS, a computer program for calculating the composition and heat condition of an equilibrium mixture.* Acta Chem. Scand. **25**, 2651–2658.
7. Koukkari, P. and Pajarre, R. (2006). *Calculation of constrained equilibria by Gibbs energy minimization.* Calphad **30**(1), 18–26.
