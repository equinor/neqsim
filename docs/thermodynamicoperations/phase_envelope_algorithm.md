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

The tracer reuses this Jacobian for the tangent of the curve, so it relies on exact fugacity derivatives. The cubic
equations, CPA and UMR-PRU supply them analytically. GERG-2008, its hydrogen and ammonia variants and EOS-CG supply
them analytically as well (`MultiFluidResidualDerivatives`): at fixed reduced density and inverse reduced
temperature the residual Helmholtz energy is linear in each mole fraction, so the composition derivatives follow from
the pure-fluid and departure functions that the kernels already differentiate in the reduced variables, and from the
reducing functions differentiated in closed form. PC-SAFT differentiates its analytical $\partial F/\partial n_i$
numerically at constant volume. The corrector converges on the equilibrium point with an approximate Jacobian too,
only more slowly; section 3.3 describes how the predictor protects itself against one.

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

The step is taken along the tangent at the current point, in the direction that continues the last chord: the sign
of $\Delta s$ is the sign of $(d\mathbf{u}/ds) \cdot (\mathbf{u}_k - \mathbf{u}_{k-1})$. The tangent of the current
point is the only quantity that is right where the specification variable is about to pass an extremum; the sign of
one variable, or the tangent of the previous point, sends the trace back along itself there. When the tangents are
not trusted (section 3.3) the new specification variable instead continues the way it moved over the last step.

A converged point whose chord from the last point opposes the previous chord lies on the part already traced and is
rejected, like a failed corrector. The first four points are exempt, because they settle from the starting estimate.

### 3.3 Predictor

Two predictors are evaluated for every step.

**Tangent predictor (default).** The Jacobian of a converged point gives the tangent $d\mathbf{u}/ds$ at no extra
cost. The cubic Hermite polynomial through the last two points and their tangents, with the specification variable
$\sigma$ as parameter and $t = (\sigma - \sigma_{k-1})/h$, $h = \sigma_k - \sigma_{k-1}$, is

$$
\mathbf{u}(t) = (2t^3 - 3t^2 + 1)\,\mathbf{u}_{k-1} + (t^3 - 2t^2 + t)\,h\,\mathbf{u}'_{k-1}
  + (3t^2 - 2t^3)\,\mathbf{u}_k + (t^3 - t^2)\,h\,\mathbf{u}'_k
$$

and is evaluated at $t > 1$. It has the order of a cubic through four points on a third of the stencil, so it is more
accurate for a given step and needs no long history after a change of specification variable or a critical point. It
is used when the specification variable keeps its direction and neither tangent is nearly normal to it.

**Point predictor (fallback).** The cubic through the last four points, described below, uses no derivatives.

**Choosing between them.** Tangents from a Jacobian that is only approximate put the tangent predictor off by a share
of the step however short the step is, and the corrector then needs many iterations. Two checks guard against that.
Before a step, the mean of the two tangents, scaled to the last chord, must reproduce that chord to within a quarter
of its length (the trapezoidal rule leaves a few percent for a smooth curve). After a point is accepted, the errors
of both predictions are compared; the tangent predictor is set aside while its error exceeds four times that of the
point predictor (and $10^{-6}$), and taken up again when it does better. With trusted tangents the trace also uses
the tangent-based step direction (section 3.2), the fast step growth (section 3.4) and the extremum refinement
(section 10).

The point predictor uses **cubic polynomial extrapolation** from the last 4 converged points. Given stored solutions $\mathbf{u}_1, \mathbf{u}_2, \mathbf{u}_3, \mathbf{u}_4$ at specification values $s_1, s_2, s_3, s_4$, the cubic polynomial coefficients are found by solving:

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

A variable is a function of the specification variable only over a monotone run of it. Right after the specification
changes to a variable that passed an extremum, the oldest history points lie on the other side of that extremum and a
cubic through all four predicts a state there. The predictor therefore uses only the monotone tail of the history: a
quadratic through three points, or the tangent when fewer remain.

### 3.4 Adaptive Step Size

The step $\Delta s$ is scaled by the number of Newton iterations $n$ that the previous point needed:

| $n$ | 1-2 | 3 | 4 | 5-6 | 7 or more |
|---|---|---|---|---|---|
| factor | 2.0 (1.1 without trusted tangents) | 1.0 | 0.9 | 0.7 | 0.5 |

The step is then limited so that the predicted point lies within $\Delta T_{\max} = 10$ K and
$\Delta P_{\max} = 10$ bar of the last point. The limit is applied to the tangent first,

$$
|\Delta \ln T| \le \ln\left(1 + \frac{\Delta T_{\max}}{T}\right), \qquad |\Delta \ln P| \le \ln\left(1 + \frac{\Delta P_{\max}}{P}\right)
$$

and then to the predicted point itself, by shortening the step until both changes are within the limit. The tangent
alone underestimates the change where the envelope curves, which used to produce steps of up to 2.8 times the limit.
Away from the critical region the limits, not the iteration count, set the step, so the number of points on an
envelope is close to the temperature and pressure range divided by the limits.

**Cost per point.** The solver keeps the evaluated state of an accepted point, so the next step takes its Jacobian
without evaluating the equation of state again. A point then costs one evaluation for the predicted state and one per
Newton iteration: about 3.1 evaluations for a cubic equation of state, down from 4.1. Together with the longer steps
this removes 37 to 56 % of the equation-of-state evaluations of an envelope.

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

`PTPhaseEnvelopeMichelsen` also rejects a converged point whose $\ln K$ of the reference component (largest
$|\ln K|$ in the prediction) is below one fifth of the predicted value or has the opposite sign. Such a point has
collapsed towards the trivial solution or crossed a critical point unplanned, and is retried with a shorter step. The
point is kept when the volume difference between the phases is still there, because $\ln K$ then passes zero at an
azeotrope (section 6.3).

### 4.3 Backtracking

If Newton iteration does not converge within 50 iterations, or converges on a point that is not accepted (the checks
in section 4.2, a reversed chord, a jump of more than three step limits), the solver backtracks to the last converged
point and halves the step size:

$$
\Delta s_{\text{bt}} = \Delta s \cdot 0.5^k, \quad k = 1, 2, \dots, 15
$$

Retries use the tangent predictor until four history points are available,
then use the cubic predictor. A singular cubic history falls back to the
current tangent, never coefficients from a different variable. Non-finite
residuals, trivial multicomponent K=1 solutions and stalled specification
steps cannot be accepted. Only converged states update the solution history. Corrected points may not
jump more than three configured temperature or pressure steps from the previous
accepted point. A pressure or point-limit exit reports the limit and the active
continuation branch, throws and leaves extrema unavailable; the cutoff is not a
computed cricondenbar. The exception is a bubble line that rises towards low
temperature after the critical point, with the pressure limit at least twice the
highest dew point pressure. That line has no end, so the trace is returned with
`isBubbleLineOpen()` true. The dew line itself can rise to several hundred bara, with hydrogen, much nitrogen or a few
percent of a heavy component in methane. The pressure at the highest dew point temperature is then used for this check:
both the critical pressure and the limit must be more than twice as high. An ordinary envelope closes near the pressure
of its cricondentherm, so a line that is still rising at twice that pressure has left the cricondentherm behind. If the
dew line reaches the limit in this way, the trace is returned with `isDewLineOpen()` true, the cricondentherm, and no
cricondenbar. A second pass from the bubble side then adds the bubble line at low temperature, except with hydrogen,
helium or neon, which do not condense at the start pressure.

The jump across a steep critical point can cover more than 100 bar. The critical point is therefore recorded before the
pressure limit is checked, so that one just below the limit is not lost when the jump ends above it.

After 15 failed backtrack attempts, an `IllegalStateException` signals failure to `PTPhaseEnvelopeMichelsen`, which then either terminates the current tracing pass or starts a second pass from the opposite end.

## 5. Two-Pass Envelope Tracing

The envelope is traced in up to two passes:

**Pass 1**: Start from the specified end (dew or bubble) at low pressure but trace towards and through the critical point to the other branch.

**Pass 2** (if needed): If Pass 1 fails before completing (solver divergence near the critical region), or returns to low
pressure without a critical point (a dew line that turns back along unstable states, as with 6 % H2S in methane), the
algorithm:
1. Saves all cricondenbar/cricondentherm data from Pass 1
2. Flips `bubblePointFirst` and `phaseFraction`
3. Restarts from the opposite end

The second pass recovers the other branch when continuation fails. It stops in a
critical point that the first pass already located, since the branch beyond it is
stored; the two passes then share that point. When the first pass fails elsewhere,
the two branches are not guaranteed to meet. A pass that moves less than `1e-3` K
and `1e-3` bar per point over ten consecutive points is abandoned as stalled. If neither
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

## 6. Critical Point Passage

All $\ln K_i$ vanish together at a critical point, where the equilibrium equations also admit the trivial solution
$K_i = 1$. A point converged too close to it is attracted by that solution, so `PTPhaseEnvelopeMichelsen` passes a
critical point in a controlled way (Michelsen, 1980) instead of inferring it from K-values near unity.

### 6.1 Approach, landing and jump

The reference component is the one with the largest $|\ln K|$ at the current point. Its $\ln K$ varies linearly
through the critical point, whereas temperature and pressure are stationary at the tip of a narrow envelope. The
landing distance is

$$
\delta = \min\left(0.04,\; |\ln K_{\mathrm{ref}}| \, \frac{0.02}{|v_1 - v_2| / \max(v_1, v_2)}\right)
$$

where $v_1, v_2$ are the molar volumes of the two phases. The first term is the limit for ordinary mixtures. The
second places the landing where the phase volumes differ by 2 %; it governs mixtures of similar components
(isomers, propane/propene), whose $\ln K$ is small along the whole envelope. Two liquids can have equal volumes far
from any critical point, so the volume term only shortens the landing.

Each predicted step is examined:

1. **Approach.** A step that leaves less than 75 % of $|\ln K_{\mathrm{ref}}|$ is closing in on $K = 1$. It is
   re-specified in $\ln K_{\mathrm{ref}}$ with the same target, so the corrector cannot converge arbitrarily close
   to the critical point as it can with temperature or pressure specified.
2. **Landing.** A step predicted to end inside $\delta$ or beyond $K = 1$ is shortened to end at $\delta$ when the
   current point is further away than $1.5\,\delta$.
3. **Jump.** From within $1.5\,\delta$ the step goes to the mirrored value $-\ln K_{\mathrm{ref}}$ with the phase
   types exchanged. If the corrector fails there, longer jumps ($-1.5$, $-2$, ... times the value) are tried, since
   halving the step would aim at the critical point itself. The jump has a fixed length in $\ln K$, not in pressure.
   Near a steep critical point at high pressure it covers 30 to 120 bar, so it is also accepted when it ends within
   three step limits of the predicted point.

The first step after a jump keeps $\ln K_{\mathrm{ref}}$ as specification and its direction, because the last tangent
belongs to the far side of the critical point.

If $|\ln K_{\mathrm{ref}}|$ still rises at the current point, it has a maximum inside the step and cannot be the
specification variable: a smaller value would lead back along the trace. The step is then halved until it ends just past
the maximum.

### 6.2 Critical point and branch closure

The initial estimate is the value at $\ln K_{\mathrm{ref}} = 0$ on the Lagrange polynomial through the
first point beyond the critical point and up to three points before it. The tracer uses a monotone run of
$\ln K_{\mathrm{ref}}$. After a successful jump, the mean phase molar volume seeds a local fixed-volume
Heidemann–Khalil refinement. The refinement accepts a stable root within one continuation step of the
estimate and inside the pressure ceiling. The estimate is retained when the local bracket or derivative
checks fail, or when the fluid model does not support specified-volume evaluation.
`PTPhaseEnvelopeMichelsen.isCriticalPointRefined(index)` reports whether a recorded point passed the refinement.

The critical point is stored as the last point of the branch that ends in it and as the first point of the branch
that starts in it, so the dew and bubble curves share it and there is no gap between them. Its incipient-phase
enthalpy, density and entropy are interpolated between the adjoining points. It also takes part in cricondentherm
and cricondenbar tracking, because it is the highest temperature of a narrow envelope. Every passage is counted, so
mixtures with several critical points need no separate rule.

If no jump converges, the critical point is extrapolated from the near side, appended to the branch, and the pass
ends; the opposite pass then meets the same point.

### 6.3 Azeotropes

Gas and liquid have the same composition at an azeotrope, so all $\ln K_i$ of a binary mixture also pass zero there.
Nothing else is special: the phases stay different, the equations stay regular, and both branches go on to higher
temperature. Examples are CO2/ethane, H2S/propane, H2S/ethane and benzene/cyclohexane.

The signed volume difference $g = (v_1 - v_2) / \max(v_1, v_2)$ separates the two cases. It goes to zero together with
$\ln K_{\mathrm{ref}}$ at a critical point, and it hardly changes at an azeotrope. The tracer extrapolates $g$ along the
last step to $\ln K_{\mathrm{ref}} = 0$. When more than 80 % of it is left there, and $|g| > 0.1$, the critical passage is
left out and an ordinary step crosses the azeotrope without an exchange of phase types. The lower limit on $|g|$ is
needed for steep critical points at high pressure, where two dense phases differ by a few percent only.

`PTPhaseEnvelopeMichelsen.isTopMissing()` is true for a mixture when neither pass reached a critical point and no line is
open. The cricondentherm and cricondenbar are then only the highest values of the traced part, a warning is logged, and
`isEnvelopeClosed()` is false.

### 6.4 Pure components

For a pure component $K = 1$ holds along the entire saturation curve and cannot identify criticality. The passage
logic is skipped, and candidate saturation points whose two volume roots coincide (relative volume separation at
most `1e-6`) are rejected.

### 6.5 Legacy refinement

The legacy `PTphaseEnvelope` operation, used by the direct cricondenbar and cricondentherm refinement, still detects
a critical point when $K_{\mathrm{light}} < 1.05$ and $K_{\mathrm{heavy}} > 0.95$ and refines a polynomial
extrapolation with `calcCrit()`: Newton-Raphson on the continuation equations with the specification replaced by
$\sum_i (\ln K_i)^2 = 0$. Refinement evaluates trial states on a private clone and transfers only the critical
temperature and pressure back.

## 7. Envelope Closure Check

After tracing completes, the envelope is considered **closed** if both branches contain at least 3 finite points (NaN separators do not count):

$$
\text{closed} = (n_{\text{dew}} \ge 3) \quad \text{AND} \quad (n_{\text{bub}} \ge 3)
$$

This legacy check is available via `isEnvelopeClosed()`. It also returns false
after a pressure or point-limit exit. The MCP
`getPhaseEnvelope` error then retains finite diagnostic samples and branch counts
under `data.envelope`, with `traceComplete: false`, a failed quality gate and no
global extrema.

A gas with water, methanol, ethanol or a glycol has two boundaries that one two-phase trace cannot give together. Such a
fluid is always started on the dew side. The pass is taken as an aqueous dew line when it ends without a critical point
and more than half of the moles in the incipient liquid are aqueous components. The envelope of the whole fluid is still
kept when the other pass went over the critical point and back to low pressure, and the aqueous line stays inside its
extrema. Otherwise the aqueous line is stored apart, up to its highest pressure, and the trace is repeated on a copy of
the feed without these components. The result is flagged with `isAqueousDewLineSeparated()`. The MCP tool returns the
line as `data.aqueousDewLine`, names the components in `data.separatedComponents`, and sets the quality gate to
`warning`. Flashes of the whole fluid confirm both lines in `PTPhaseEnvelopeAqueousDewLineTest`. The
point-count heuristic alone does not prove that independently restarted segments meet or that the full boundary is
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

The [independent reference and reproduction](../../neqsim-process/src/test/resources/neqsim/thermodynamicoperations/phaseenvelopeops/asymmetric-srk-liquid-liquid/README.md)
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

The highest traced point underestimates an extremum by up to the curvature times the squared step over eight, a few
tenths of a kelvin or bar with 10 K steps. `PTPhaseEnvelopeMichelsen` therefore converges each extremum as a point of
the curve. When the slope of temperature or pressure along the chord changes sign between two accepted points, the
Hermite polynomial of section 3.3 locates the extremum between them, and one corrector solve with the other
coordinate specified at that location makes it a point of the envelope. An error of fourth order in the location
gives an error of eighth order in the extremum, because the coordinate is stationary there. The point is inserted
in the branch in trace order, so `max(dewT)` and `max(dewP)` over the returned arrays equal the reported extrema. For
the 123 closed envelopes among 150 random SRK and PR mixtures the cricondentherm agrees within 0.01 K with a trace of
0.25 K steps, and the cricondenbar within 0.01 bar for all but one, a mixture with two critical points.

A critical point located during tracing is a point of the envelope and takes part in both comparisons.

Both include the phase compositions $\mathbf{x}$ and $\mathbf{y}$ at the extremum, accessible via `"cricondenbarX"`, `"cricondenbarY"`, `"cricondenthermX"`, `"cricondenthermY"`.

Direct callers of the legacy `PTphaseEnvelope` operation receive `NaN` in both
the temperature (K) and pressure (bara) coordinates of an extremum when
neither branch yields a finite, positive pressure–temperature point. Check
both coordinates before reading the corresponding phase compositions. Each
call to `run()` starts a fresh trace. The public
`ThermodynamicOperations.calcPTphaseEnvelope(...)` facade uses the Michelsen
implementation described in this guide.


## 11. Direct Cricondenbar and Cricondentherm Refinement

Automatic initialization uses the difference between the Wilson dew temperature at the
composition-weighted critical pressure and the weighted critical temperature. Empirical
T,P predictors use this spread to initialize the local correctors. The dominant mole fraction
sets the pressure branch search order. A second pressure seed for spreads below 50 K helps
narrow envelopes. Temperature starts on the dew branch. Failed searches or inconsistent
ordering trigger a single trace for both points. The calculation does not prove global
maximality across disconnected branches.

The maximum sampled by the tracer provides local starting coordinates and a tie line for the
two-phase equilibrium. `calcCricoP` and `calcCricoT` refine that estimate using the same
fugacity and phase-summation equations as the tracer.

The two-argument overloads accept a local T,P estimate and a bulk-phase choice. They initialize
the incipient composition using normalized Wilson ratios, then perform four fixed-T,P fugacity
updates before the tangent solve. They skip continuation and cannot establish global maximality.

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
| `SysNewtonRhapsonPhaseEnvelope` | Newton-Raphson solver: Jacobian assembly, sensitivity vector, specification variable selection, tangent and point predictors, step-size control, extremum solve, critical-point passage and interpolation |
| `MultiFluidResidualDerivatives` | Analytical mole-number, temperature and volume derivatives of the residual Helmholtz energy of GERG-2008 and EOS-CG, behind their fugacity derivatives |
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
