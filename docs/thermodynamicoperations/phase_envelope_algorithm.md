---
title: "Phase Envelope Algorithm: Michelsen's Continuation Method"
description: "Detailed mathematical and algorithmic documentation for the PT phase envelope tracer in NeqSim. Covers the Newton-Raphson continuation method, variable system, critical point detection, quality line tracing, and step size control."
---


NeqSim traces the PT phase envelope using Michelsen's continuation method (Michelsen & Mollerup, *Thermodynamic Models: Fundamentals & Computational Aspects*, 2nd ed., 2007). This document describes the mathematical formulation, the Newton-Raphson solver, critical point detection, quality line tracing, and the adaptive step-size control implemented in `PTPhaseEnvelopeMichelsen` and `SysNewtonRhapsonPhaseEnvelope`.

For a characterized fluid, specify the units of each cut before tracing the envelope.
For example, `fluid.addTBPfraction2("C10", 0.02, 0.142, 174.0, "C")` supplies 0.02 mol,
0.142 kg/mol and 174 °C (447.15 K). The four-argument overload expects kelvin. The inferred
specific gravity and critical properties influence where the phase boundary lies.

## 1. Problem Formulation

At every point on the phase boundary, the following $n_c + 2$ equations hold simultaneously:

$$
\ln K_i + \ln \hat{\varphi}_i^{\text{vap}}(T, P, \mathbf{y}) - \ln \hat{\varphi}_i^{\text{liq}}(T, P, \mathbf{x}) = 0, \quad i = 1, \dots, n_c
$$

$$
\sum_i y_i - \sum_i x_i = 0
$$

$$
u_{s} - S = 0 \qquad \text{(specification equation)}
$$

where:

- $K_i = y_i / x_i$ is the equilibrium ratio for component $i$
- $\hat{\varphi}_i$ is the fugacity coefficient from the equation of state
- $T$ and $P$ are temperature and pressure
- $u_s$ is the specification variable (one of $\ln K_i$, $\ln T$, or $\ln P$)
- $S$ is the specification value

The unknowns are collected into a vector $\mathbf{u}$:

$$
\mathbf{u} = [\ln K_1, \ln K_2, \dots, \ln K_{n_c}, \ln T, \ln P]^T
$$

Using logarithmic variables ensures positivity of $K$, $T$, and $P$ naturally.

### Phase Compositions

The liquid and vapor mole fractions are computed from the Rachford-Rice equation at a given vapor mole fraction $\beta$:

$$
x_i = \frac{z_i}{1 - \beta + \beta K_i}, \qquad y_i = \frac{K_i z_i}{1 - \beta + \beta K_i}
$$

For the **dew point curve**, $\beta \to 1$ (i.e., `phaseFraction` $\approx 1 - 10^{-10}$).
For the **bubble point curve**, $\beta \to 0$ (i.e., `phaseFraction` $\approx 10^{-10}$).
For **quality lines**, $0 < \beta < 1$.

## 2. Jacobian Matrix

The Jacobian $\mathbf{J}$ of the system has $(n_c + 2) \times (n_c + 2)$ entries:

**Rows 1 to $n_c$** (fugacity equations):

$$
J_{ij} = \delta_{ij} + \sum_k \left( \frac{\partial \ln \hat{\varphi}_i^{\text{vap}}}{\partial y_k} \frac{\partial y_k}{\partial \ln K_j} - \frac{\partial \ln \hat{\varphi}_i^{\text{liq}}}{\partial x_k} \frac{\partial x_k}{\partial \ln K_j} \right)
$$

$$
J_{i, n_c+1} = T \left( \frac{\partial \ln \hat{\varphi}_i^{\text{vap}}}{\partial T} - \frac{\partial \ln \hat{\varphi}_i^{\text{liq}}}{\partial T} \right)
$$

$$
J_{i, n_c+2} = P \left( \frac{\partial \ln \hat{\varphi}_i^{\text{vap}}}{\partial P} - \frac{\partial \ln \hat{\varphi}_i^{\text{liq}}}{\partial P} \right)
$$

**Row $n_c + 1$** (material balance):

$$
J_{n_c+1, j} = \frac{\partial y_j}{\partial \ln K_j} - \frac{\partial x_j}{\partial \ln K_j}
$$

**Row $n_c + 2$** (specification):

$$
J_{n_c+2, s} = 1, \quad J_{n_c+2, j \ne s} = 0
$$

## 3. Continuation Method

### 3.1 Sensitivity Vector

At each converged point, the **sensitivity vector** $d\mathbf{u}/ds$ is computed by solving:

$$
\mathbf{J} \cdot \frac{d\mathbf{u}}{ds} = \mathbf{e}_{n_c+2}
$$

where $\mathbf{e}_{n_c+2}$ is a unit vector with 1 in the last row (specification equation).

### 3.2 Specification Variable Selection

Michelsen (2007) recommends choosing the specification variable as the component of $d\mathbf{u}/ds$ with the largest absolute value:

$$
s = \arg\max_j \left| \frac{du_j}{ds} \right|
$$

This keeps the Jacobian well-conditioned near turning points (cricondenbar, cricondentherm) and the critical region where the standard choices ($\ln P$ or $\ln T$) would lead to singular or near-singular systems.

In NeqSim, the first 5 points use $\ln P$ as the specification variable (simple pressure stepping from the starting low pressure), then switch to the sensitivity-based selection.

### 3.3 Polynomial Extrapolation

The next point estimate uses **cubic polynomial extrapolation** from the last 4 converged points. Given stored solutions $\mathbf{u}_1, \mathbf{u}_2, \mathbf{u}_3, \mathbf{u}_4$ at specification values $s_1, s_2, s_3, s_4$, the cubic polynomial coefficients are found by solving:

$$
\begin{bmatrix} 1 & s_1 & s_1^2 & s_1^3 \\ 1 & s_2 & s_2^2 & s_2^3 \\ 1 & s_3 & s_3^2 & s_3^3 \\ 1 & s_4 & s_4^2 & s_4^3 \end{bmatrix}
\begin{bmatrix} c_0 \\ c_1 \\ c_2 \\ c_3 \end{bmatrix}
=
\begin{bmatrix} u_j^{(1)} \\ u_j^{(2)} \\ u_j^{(3)} \\ u_j^{(4)} \end{bmatrix}
$$

The next specification value is $s_5 = s_4 + \Delta s \cdot (d\mathbf{u}/ds)_s$, and the initial estimate is:

$$
u_j^{(5)} = c_0 + c_1 s_5 + c_2 s_5^2 + c_3 s_5^3
$$

### 3.4 Adaptive Step Size

The arc-length step $\Delta s$ is adjusted adaptively based on Newton convergence:

$$
\Delta s_{\text{new}} = \Delta s_{\text{old}} \cdot \sqrt{\frac{n_{\text{target}}}{n_{\text{actual}}}}
$$

where $n_{\text{target}} = 4$ (target Newton iterations) and $n_{\text{actual}}$ is the actual iteration count. The scale factor is clamped to $[0.25, 2.0]$ to avoid excessively large or small steps.

Additionally, absolute step limits enforce:

$$
|\Delta \ln T| \le \ln\left(1 + \frac{\Delta T_{\max}}{T}\right), \qquad |\Delta \ln P| \le \ln\left(1 + \frac{\Delta P_{\max}}{P}\right)
$$

with $\Delta T_{\max} = 10$ K and $\Delta P_{\max} = 10$ bar.

## 4. Newton-Raphson Solver

Each point on the envelope is converged using Newton-Raphson iteration with **damped steps** and **iterative backtracking**:

### 4.1 Damped Newton Step

At each iteration $k$:

$$
\mathbf{u}^{(k+1)} = \mathbf{u}^{(k)} - \lambda \cdot \mathbf{J}^{-1} \mathbf{f}
$$

The damping factor is $\lambda = \min(1, 1/\max(1, \|\Delta \mathbf{u}\|_\infty))$,
which limits each logarithmic correction to one before re-evaluating the
residual. It prevents a single Newton update from making an unbounded
multiplicative change in temperature, pressure or K-values.

### 4.2 Convergence Criteria

Convergence requires **both** norms to be small (dual criterion):

$$
\|\mathbf{J}^{-1} \mathbf{f}\|_2 < 10^{-5} \quad \text{AND} \quad \|\mathbf{f}_{\mathrm{updated}}\|_2 < 10^{-8}
$$

The dual check prevents false convergence where the correction is small but the residual is not.

### 4.3 Backtracking

If Newton iteration does not converge within 50 iterations, the solver backtracks to the last converged point and halves the step size:

$$
\Delta s_{\text{bt}} = \Delta s \cdot 0.5^k, \quad k = 1, 2, \dots, 15
$$

Retries use the tangent predictor until four history points are available,
then use the cubic predictor. A singular cubic history falls back to the
current tangent, never coefficients from a different variable. Non-finite
residuals, trivial multicomponent K=1 solutions and stalled specification
steps cannot be accepted. Only converged states update the solution history. Corrected points may not
jump more than three configured temperature or pressure steps from the previous
accepted point. A pressure or point-limit exit throws and leaves extrema
unavailable; the cutoff is not a computed cricondenbar.

After 15 failed backtrack attempts, an `IllegalStateException` signals failure to `PTPhaseEnvelopeMichelsen`, which then either terminates the current tracing pass or starts a second pass from the opposite end.

## 5. Two-Pass Envelope Tracing

The envelope is traced in up to two passes:

**Pass 1**: Start from the specified end (dew or bubble) at low pressure but trace towards and through the critical point to the other branch.

**Pass 2** (if needed): If Pass 1 fails before completing (solver divergence near the critical region), the algorithm:
1. Saves all cricondenbar/cricondentherm data from Pass 1
2. Flips `bubblePointFirst` and `phaseFraction`
3. Restarts from the opposite end

The second pass can recover the other branch when continuation fails near the
critical point, but does not guarantee that the two branches meet. If neither
pass yields any converged point, tracing throws `IllegalStateException` and
returns no invented extrema. The physical branch labels are independent of
which side was traced first.
The restart is not stopped by comparing its temperature with the last
temperature of the failed pass. A dew branch can be warmer than the entire
low-pressure bubble segment without overlapping it, as in the SAFT-VR Mie
methane/propane regression. Each pass follows its own continuation and pressure
termination criteria.

The Michelsen tracer removes negligible species from its private working fluid before solving the continuation equations.
For standard SRK and PR phases with the classic rule, the reduced phase retains the interaction coefficients of each surviving pair, including
user-fitted values. An explicitly zero nitrogen or H2S entry therefore gives the same envelope coordinates as omitting
it in the characterized SRK case. The caller retains its original component list and pair parameters.
Read the dew coordinates with `dewT` and `dewP`, and the bubble coordinates with `bubT` and `bubP`.
These arrays include both continuation passes with NaN breaks. The legacy separate second-pass keys return null.

## 6. Critical Point Detection

### 6.1 Criterion

For the first multicomponent crossing, the tracer monitors the lightest and heaviest
components: $K_{\mathrm{light}} < 1.05$ and $K_{\mathrm{heavy}} > 0.95$.
After that crossing, another critical point requires both ratios to approach
unity from either direction: $|\ln K| < \ln(1.05)$. The ratios must first
diverge, at least 50 points must separate the detections, and pressure must
exceed 5 bara. A light-component ratio far below unity and a heavy-component
ratio far above unity are not evidence of another critical point. These
heuristics do not replace a stability analysis.
For a pure component, $K=1$ holds along the entire saturation curve and cannot
identify criticality. The tracer therefore skips this K-based detection and
rejects candidate saturation points whose two volume roots coincide (relative
volume separation at most `1e-6`).

### 6.2 Newton Refinement

After detection, the critical point estimate from polynomial extrapolation is refined by Newton-Raphson iteration. The specification equation (last row) is replaced with the critical constraint:

$$
f_{n_c+2} = \sum_{i=1}^{n_c} (\ln K_i)^2 = 0
$$

The corresponding Jacobian row becomes:

$$
J_{n_c+2, j} = \begin{cases} 2 \ln K_j & j \le n_c \\ 0 & j = n_c+1 \text{ or } n_c+2 \end{cases}
$$

This gives a well-conditioned system at the critical point where the standard specification equation becomes degenerate (the sensitivity of any single variable vanishes as all K-values converge).

Up to 10 Newton iterations are performed with convergence tolerance $\|\mathbf{f}\|_2 < 10^{-8}$.
Refinement evaluates trial states on a private clone. Only the estimated
critical temperature and pressure are transferred back; the accepted
continuation state, phase properties and material-balance sums are preserved.

## 7. Envelope Closure Check

After tracing completes, the envelope is considered **closed** if both branches contain at least 3 finite points (NaN separators do not count):

$$
\text{closed} = (n_{\text{dew}} \ge 3) \quad \text{AND} \quad (n_{\text{bub}} \ge 3)
$$

This legacy check is available via `isEnvelopeClosed()`. It also returns false
after a pressure or point-limit exit. The point-count heuristic alone does not
prove that independently restarted segments meet or that the full boundary is
stable. Inspect the structured segments before treating a partial trace as a
complete dew-bubble-critical loop.

A highly asymmetric hydrocarbon boundary can continue into liquid-liquid
coexistence after a critical crossing. The historical dew/bubble array names do
not certify vapor-liquid phase identity throughout that continuation. For SRK
with classic mixing and methane/n-hexane/nC10 mole fractions 0.8/0.1/0.1, an
independent direct-equation reference locates a liquid-liquid onset at
162.0398908893 K and 152.9444304898 bara, with two distinct pressure-valid liquid
roots. Nearby multiphase flashes qualify oil/oil coexistence on the lower-pressure
side and one oil phase on the higher-pressure side. The default continuation
ultimately reaches its 1000-bara pressure bound; it retains diagnostic segments,
reports `isEnvelopeClosed() == false`, throws an explicit incomplete-trace
exception and leaves overall extrema NaN. Do not report the largest retained
point as a certified cricondenbar or silently discard this liquid-liquid branch
in order to manufacture a closed VLE loop.

The [independent reference and reproduction](../../src/test/resources/neqsim/thermodynamicoperations/phaseenvelopeops/asymmetric-srk-liquid-liquid/README.md)
and `AsymmetricSrkLiquidLiquidEnvelopeTest` qualify the numerical topology.
They do not validate cryogenic interaction parameters against experiments or
account for solid formation.

## 8. Quality Lines

Quality lines are curves of **constant molar vapor fraction** $\beta$ inside the two-phase region. They connect the bubble curve ($\beta = 0$) to the dew curve ($\beta = 1$).

### 8.1 Tracing Algorithm

Each quality line is traced using the same continuation method as the phase boundary, but with fixed $\beta$:

1. **Initialization**: Wilson K-value correlation estimates the starting temperature at low pressure for the specified $\beta$. A flash calculation (bubble-point if $\beta < 0.5$, dew-point if $\beta \ge 0.5$) refines the K-values.

2. **Continuation**: The Newton-Raphson solver traces the curve in $P$-$T$ space using the same Jacobian, but the Rachford-Rice equation uses the specified $\beta$ instead of $\beta \to 0$ or $\beta \to 1$.

3. **Exit criteria**: Tracing stops when any of:
   - Pressure exceeds the maximum envelope pressure
   - Pressure drops below minimum after passing a peak (the curve turns around)
   - The solver fails to converge
   - 5000 points are traced

### 8.2 Volume and Mass Fractions

At each point on a quality line, the volume fraction $\beta_V$ and mass fraction $\beta_W$ are computed from the molar vapor fraction $\beta$:

$$
\beta_V = \frac{\beta \cdot V_m^{\text{vap}}}{\beta \cdot V_m^{\text{vap}} + (1-\beta) \cdot V_m^{\text{liq}}}
$$

$$
\beta_W = \frac{\beta \cdot M_w^{\text{vap}}}{\beta \cdot M_w^{\text{vap}} + (1-\beta) \cdot M_w^{\text{liq}}}
$$

where $V_m = M_w / \rho$ is the molar volume and $M_w$ is the phase molar mass.

These three fractions differ because the vapor and liquid phases have different densities and molar masses. For example, at $\beta = 0.5$ (50% of moles are vapor):
- $\beta_V > 0.5$ because vapor occupies more volume per mole
- $\beta_W \ne 0.5$ when vapor and liquid have different average molecular weights

### 8.3 Data Access

Quality line data is accessed via the `get()` method with string keys:

| Key Pattern | Returns | Example |
|-------------|---------|---------|
| `"qualityT_X"` | Temperatures (K) along quality line $\beta = X$ | `"qualityT_0.5"` |
| `"qualityP_X"` | Pressures (bara) along quality line $\beta = X$ | `"qualityP_0.5"` |
| `"qualityVolFrac_X"` | Volume fractions along the line | `"qualityVolFrac_0.5"` |
| `"qualityMassFrac_X"` | Mass fractions along the line | `"qualityMassFrac_0.5"` |

## 9. Starting Temperature from Wilson K-Values

The initial temperature estimate at a given pressure $P$ and vapor fraction $\beta$ is found by solving:

$$
g(\beta, T) = \sum_i \frac{z_i (K_i^W - 1)}{1 + \beta(K_i^W - 1)} = 0
$$

where the Wilson K-values are:

$$
K_i^W = \frac{P_{c,i}}{P} \exp\left[5.373(1 + \omega_i)\left(1 - \frac{T_{c,i}}{T}\right)\right]
$$

Newton's method is used: starting from $T_0 \approx T_{c,\text{ref}} \cdot 5.373(1+\omega_{\text{ref}}) / [5.373(1+\omega_{\text{ref}}) - \ln(P/P_{c,\text{ref}})]$ where the reference component is the lightest (for bubble) or heaviest (for dew).

## 10. Cricondenbar and Cricondentherm Tracking

These extrema are tracked incrementally during tracing:

- **Cricondenbar**: The point with the highest pressure encountered. Updated whenever $P_{\text{current}} > P_{\text{cricondenbar}}$.
- **Cricondentherm**: The point with the highest temperature encountered. Updated whenever $T_{\text{current}} > T_{\text{cricondentherm}}$.

Both include the phase compositions $\mathbf{x}$ and $\mathbf{y}$ at the extremum, accessible via `"cricondenbarX"`, `"cricondenbarY"`, `"cricondenthermX"`, `"cricondenthermY"`.

Direct callers of the legacy `PTphaseEnvelope` operation receive `NaN` in both
the temperature (K) and pressure (bara) coordinates of an extremum when
neither branch yields a finite, positive pressure–temperature point. Check
both coordinates before reading the corresponding phase compositions. Each
call to `run()` starts a fresh trace. The public
`ThermodynamicOperations.calcPTphaseEnvelope(...)` facade uses the Michelsen
implementation described in this guide.


## 11. Direct Cricondenbar and Cricondentherm Refinement

The maximum sampled by the tracer provides local starting coordinates and a tie line for the
two-phase equilibrium. `calcCricoP` and `calcCricoT` refine that estimate using the same
fugacity and phase-summation equations as the tracer.

Let $u=(\ln K_1,\ldots,\ln K_n,\ln T,\ln P)$ and let $F(u)=0$ denote the $n+1$
equilibrium equations. Fix a log coordinate $s$ and add the row $u_j=s$. The corrector solves
this square system. Its Jacobian also gives the tangent along the equilibrium branch:

$$
\begin{bmatrix} F_u \\ e_j^T \end{bmatrix}\frac{du}{ds}
=\begin{bmatrix}0\\1\end{bmatrix}.
$$

For maximum pressure, choose $s=\ln T$ and solve for $d\ln P/ds=0$. For maximum
temperature, choose $s=\ln P$ and solve for $d\ln T/ds=0$. The bounded outer iteration
estimates curvature from two corrected points and requires negative curvature. A converged
point must have distinct phase compositions, an equilibrium residual norm below $10^{-10}$
and an absolute log-coordinate slope below $10^{-8}$. Failure is reported to the caller.

For the Java example and array conventions, see the
[phase envelope guide](../pvtsimulation/phase_envelope_guide#direct-cricondenbar-and-cricondentherm-refinement).

## 12. Implementation Classes

| Class | Responsibility |
|-------|---------------|
| `PTPhaseEnvelopeMichelsen` | Orchestration: two-pass tracing, point storage, critical/cricondenbar/cricondentherm tracking, quality line management, data access via `get()` |
| `SysNewtonRhapsonPhaseEnvelope` | Newton-Raphson solver: Jacobian assembly, sensitivity vector, specification variable selection, polynomial extrapolation, step-size control, critical point refinement |
| `CricondenBarFlash` | Direct cricondenbar refinement: local zero of the pressure slope with negative curvature |
| `CricondenThermFlash` | Direct cricondentherm refinement: local zero of the temperature slope with negative curvature |
| `ThermodynamicOperations` | Public API: `calcPTphaseEnvelope()`, `calcCricoP()`, `calcCricoT()`, and `calcPTphaseEnvelopeWithQualityLines()` |

## References

1. Michelsen, M.L. & Mollerup, J.M., *Thermodynamic Models: Fundamentals & Computational Aspects*, 2nd ed., Tie-Line Publications, 2007.
2. Michelsen, M.L., "Calculation of phase envelopes and critical points for multicomponent mixtures", *Fluid Phase Equilibria*, 4(1-2), 1-10, 1980.
3. Wilson, G.M., "A modified Redlich-Kwong equation of state, application to general physical data calculations", Paper No. 15C, AIChE 65th National Meeting, Cleveland, Ohio, 1968.
4. Hoteit, H., Segtovich, I., Freistühler, A., "An efficient and robust algorithm for the calculation of gas-liquid critical point of multicomponent fluid mixtures", *Fluid Phase Equilibria*, 241(1-2), 186-195, 2006.
5. Nikolaidis, I.K., Experiment-based assessment of the accuracy of several EoS in predicting the phase envelope of natural gas, Paper presented at SPE Annual Technical Conference and Exhibition, 2016.

## See Also

- [Phase Envelope and Critical Points Guide](../pvtsimulation/phase_envelope_guide) - Usage guide with examples
- [TP Flash Algorithm](TPflash_algorithm) - The TP flash used for initialization
- [Thermodynamic Operations Package](README) - Overview of all operations
