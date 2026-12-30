---
title: "TPflash Algorithm Documentation"
description: "Temperature-pressure flash algorithm reference for NeqSim, covering VLE, VLLE, LLE, Rachford-Rice, tangent-plane stability analysis, Newton refinement, multiphase flash workflow, performance, and robustness recommendations."
---

## Overview

The Temperature-Pressure (TP) flash calculation is a fundamental operation in chemical engineering thermodynamics. Given a mixture composition, temperature, and pressure, the TP flash determines:
- The number and type of equilibrium phases
- The phase fractions (vapor/liquid split)
- The composition of each phase

NeqSim implements the classical Michelsen flash algorithm with stability analysis, as described in the landmark work *Thermodynamic Models: Fundamentals and Computational Aspects* (Michelsen & Mollerup, 2007). The implementation supports:
- Two-phase vapor-liquid equilibrium (VLE)
- Multi-phase equilibrium (VLLE, LLE)
- Systems with electrolytes and chemical reactions

For neutral fluids containing an active TBP or plus fraction with invalid stored
critical properties and multiphase checking enabled, the final TPflash state is
checked after the bounded refinement paths. Invalid properties are non-finite or
non-positive critical values, or a critical temperature at or below the normal
boiling point. Active phase fractions and compositions must be finite,
nonnegative, and normalized; recombined component mole fractions must agree
with the feed within an absolute tolerance of `1e-8`. An invalid result throws
`IllegalStateException` before streams or separators can use its phase
inventories. Independently normalizing the compositions of a failed phase split
does not restore component conservation. Reactive, ionic, solid, wax,
specialized EOS-GE, and valid characterized fluids retain their existing
acceptance paths; this guard does not itself certify equilibrium or global
stability.

If a saved Twu fluid contains invalid critical properties, [recreate its
pseudo-components](../wiki/tbp_fraction_models#34-twu-model) before retrying.

---

## Water-and-ion electrolyte-CPA endpoint

A reactive electrolyte-CPA feed whose only neutral component is water has a constrained vapor
composition: ions stay in the aqueous phase. TP flash therefore tests an aqueous chemical-equilibrium
candidate before the general phase search. It accepts this candidate only if aqueous water fugacity
is no greater than pure-water vapor-root trial fugacity at the requested temperature and pressure.
Both fugacities must be finite and positive. At higher pressure the pure-water cubic equation can
have a single liquid-like root; relative compressibility alone does not determine solvent stability.
The comparison uses the same electrolyte-CPA model and retains the input phase options.

The candidate must pass the existing reaction, charge, and element closure gates. Feeds with any
positive neutral solute, including trace methane or CO2, and water-and-ion feeds above their boiling
boundary retain the general algorithm. Solid and hydrate calculations retain their existing route.

## Table of Contents

1. [Two-Phase Flash Algorithm](#1-two-phase-flash-algorithm)
   - [1.0 Complete TPflash Algorithm Flow](#10-complete-tpflash-algorithm-flow)
   - [1.1 Problem Formulation](#11-problem-formulation)
   - [1.2 Rachford-Rice Equation](#12-rachford-rice-equation)
   - [1.3 Successive Substitution](#13-successive-substitution)
   - [1.4 Accelerated Successive Substitution](#14-accelerated-successive-substitution)
   - [1.5 Second-Order Newton-Raphson Method](#15-second-order-newton-raphson-method)
   - [1.6 SAFT flash convergence](#16-saft-flash-convergence)
2. [Stability Analysis](#2-stability-analysis)
   - [2.1 Theoretical Foundation](#21-theoretical-foundation)
   - [2.2 Tangent Plane Distance Function](#22-tangent-plane-distance-function)
   - [2.3 Stationary Points and Stability Criterion](#23-stationary-points-and-stability-criterion)
   - [2.4 Solution Algorithm](#24-solution-algorithm)
3. [Multi-Phase Flash Algorithm](#3-multi-phase-flash-algorithm)
   - [3.0 Complete TPmultiflash Algorithm Flow](#30-complete-tpmultiflash-algorithm-flow)
   - [3.0.1 Stability Analysis Detailed Flow](#301-stability-analysis-detailed-flow)
   - [3.0.2 Multiphase Stability Analysis Additional Details](#302-multiphase-stability-analysis-additional-details)
   - [3.0.3 Enhanced Stability Analysis](#303-enhanced-stability-analysis)
   - [3.1 Multiphase Equilibrium Formulation](#31-multiphase-equilibrium-formulation)
   - [3.2 Q-Function Minimization](#32-q-function-minimization)
   - [3.3 Phase Addition and Removal](#33-phase-addition-and-removal)
   - [3.4 Complete Multiphase Flash Workflow](#34-complete-multiphase-flash-workflow)
   - [3.5 Phase Seeding Strategies](#35-phase-seeding-strategies)
4. [Electrolytes and Chemical Reactions](#4-electrolytes-and-chemical-reactions)
   - [4.1 Chemical Equilibrium Coupling](#41-chemical-equilibrium-coupling)
   - [4.2 Ion Handling in Stability Analysis](#42-ion-handling-in-stability-analysis)
   - [4.3 Aqueous Phase Management](#43-aqueous-phase-management)
5. [Performance Optimizations](#5-performance-optimizations)
   - [5.1 Fugacity Coefficient Cache](#51-fugacity-coefficient-cache)
   - [5.2 EJML Matrix Operations](#52-ejml-matrix-operations)
   - [5.3 Wilson K Early Exit](#53-wilson-k-early-exit)
   - [5.4 Two-Stage Trial Strategy](#54-two-stage-trial-strategy)
6. [State-of-the-Art Comparison and Recommendations](#6-state-of-the-art-comparison-and-recommendations)
    - [6.1 Current Position](#61-current-position)
    - [6.2 Strengths](#62-strengths)
    - [6.3 Recommended Improvements](#63-recommended-improvements)
    - [6.4 Regression and Benchmark Coverage](#64-regression-and-benchmark-coverage)
7. [References](#7-references)

---

## 1. Two-Phase Flash Algorithm

### 1.0 Complete TPflash Algorithm Flow

The following flowchart shows the complete two-phase flash algorithm as implemented in `TPflash.run()`:

```
╔═══════════════════════════════════════════════════════════════════════════════╗
║                         TPflash.run() ALGORITHM FLOW                          ║
╚═══════════════════════════════════════════════════════════════════════════════╝

┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 1: INITIALIZATION                                                          │
├─────────────────────────────────────────────────────────────────────────────────┤
│  • system.init(0) - Initialize molar composition                                │
│  • system.init(1) - Calculate thermodynamic properties                          │
│  • Determine minimum Gibbs energy phase (gas or liquid)                         │
│  • Store reference: minGibsPhaseLogZ[i], minGibsLogFugCoef[i]                   │
│  • Handle single-component or single-phase systems → return early               │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 2: INITIAL K-VALUES (Wilson Equation)                                      │
├─────────────────────────────────────────────────────────────────────────────────┤
│  K-values are pre-initialized using Wilson's correlation:                       │
│                                                                                 │
│    Ki = (Pc,i / P) × exp[5.373(1 + ωi)(1 - Tc,i/T)]                            │
│                                                                                 │
│  • Solve Rachford-Rice equation to get initial β                                │
│  • Calculate initial x, y from material balance                                 │
│  • system.init(1) - Update fugacity coefficients                                │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 3: INITIAL SSI (3 iterations)                                              │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF β is at bounds (all liquid or all vapor):                                   │
│     • Reset β = 0.5                                                             │
│     • Run 1 sucsSubs() iteration                                                │
│                                                                                 │
│  FOR k = 0 to 2:  (exactly 3 preliminary SSI iterations)                        │
│     • IF β is in valid range (not at bounds):                                   │
│         - Run sucsSubs() iteration                                              │
│         - IF Gibbs energy decreased significantly → break early                 │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 4: QUICK STABILITY CHECK (TPD-based)                                       │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Calculate tangent plane distances for both phases:                             │
│                                                                                 │
│    tpdy = Σ yi × [ln(φi^V) + ln(yi) - ln(zi) - ln(φi^ref)]                     │
│    tpdx = Σ xi × [ln(φi^L) + ln(xi) - ln(zi) - ln(φi^ref)]                     │
│    dgonRT = β × tpdy + (1-β) × tpdx                                            │
│                                                                                 │
│  IF dgonRT > 0 AND tpdx > 0 AND tpdy > 0:                                      │
│     → Single phase is stable                                                    │
│     → Run full stability analysis if checkStability() enabled                   │
│     → If multiPhaseCheck: delegate to TPmultiflash                              │
│     → return                                                                    │
│                                                                                 │
│  ELSE IF tpdx < 0 or tpdy < 0:                                                 │
│     → Re-estimate K-values from fugacity ratios                                 │
│     → Continue to main iteration loop                                           │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 5: PHASE TYPE DETERMINATION                                                │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Compare Gibbs energy of phase 0 as GAS vs LIQUID:                              │
│     • Calculate G(gas), G(liquid)                                               │
│     • Set phase type to lower Gibbs energy option                               │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 6: MAIN ITERATION LOOP                                                     │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Parameters:                                                                    │
│     • accelerateInterval = 5 (use DEM every 5 iterations)                       │
│     • newtonLimit = 12 (switch to Newton after 12 SSI iterations)               │
│     • Enhanced multiphase systems may lower these thresholds adaptively          │
│     • maxNumberOfIterations = 50 (default)                                      │
│     • convergence tolerance = 1e-10                                             │
│                                                                                 │
│  DO (outer loop for chemical systems):                                          │
│  │   iterations = 0                                                             │
│  │   DO (inner loop):                                                           │
│  │   │   iterations++                                                           │
│  │   │                                                                          │
│  │   │   IF iterations < 12 (or chemical system, or no fugacity derivatives):   │
│  │   │   │   IF timeFromLastGibbsFail > 6 AND iterations % 5 == 0:              │
│  │   │   │       → accselerateSucsSubs()  [DEM acceleration]                    │
│  │   │   │   ELSE:                                                              │
│  │   │   │       → sucsSubs()  [standard SSI]                                   │
│  │   │   │                                                                      │
│  │   │   ELSE IF iterations >= 12:                                              │
│  │   │   │   IF solver is new or component count changed:                       │
│  │   │   │       → Create SysNewtonRhapsonTPflash solver                        │
│  │   │   │   → secondOrderSolver.solve()  [Newton-Raphson]                      │
│  │   │   │                                                                      │
│  │   │   Check Gibbs energy:                                                    │
│  │   │   IF G increased OR β at bounds:                                         │
│  │   │       → resetK() [restore previous K-values]                             │
│  │   │       → timeFromLastGibbsFail = 0                                        │
│  │   │   ELSE:                                                                  │
│  │   │       → setNewK() [store current K-values]                               │
│  │   │       → timeFromLastGibbsFail++                                          │
│  │   │                                                                          │
│  │   WHILE (deviation > 1e-10 AND iterations < 50)                              │
│  │                                                                              │
│  │   IF chemical system:                                                        │
│  │       → Solve chemical equilibrium in liquid phase                           │
│  │       → Calculate chemical equilibrium deviation                             │
│  │                                                                              │
│  WHILE (chemdev > 1e-6 AND totiter < 300) OR (chemical system AND totiter < 2)  │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 7: POST-PROCESSING                                                         │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF multiPhaseCheck enabled:                                                    │
│     → Preserve an already balanced neutral two-phase aqueous reference          │
│     → Delegate to TPmultiflash for stability analysis and phase split           │
│     → If a rejected third-phase trial leaves the same topology invalid,         │
│       restore the balanced reference; retain GAS↔OIL root transitions          │
│     → If cleanup collapses a strong water/non-water K split to one phase, retry │
│       the ordinary flash and retain it only when balanced and lower in Gibbs    │
│     → If a neutral three-phase beta solve stalls, test the three two-phase      │
│       active sets and retain only a balanced, equilibrated lower-Gibbs endpoint │
│  ELSE:                                                                          │
│     → Final phase type check (gas vs liquid Gibbs energy)                       │
│                                                                                 │
│  IF solidCheck enabled:                                                         │
│     → Run solid phase flash                                                     │
│                                                                                 │
│  Remove phases with β < βmin                                                    │
│  Order phases by density                                                        │
│  Final system.init(1)                                                           │
│                                                                                 │
│  IF aqueous multiphase checking follows an accepted stable single-phase test:    │
│     → Reject an endpoint only when a phase composition contains non-finite or     │
│       out-of-range values, or fails |Σxᵢ - 1| ≤ 1e-8                            │
│     → Keep normalized endpoints for model-specific convergence and refinement    │
│       paths                                                                       │
│                                                                                 │
│  IF ordinary flash and water feed ≥ 0.01:                                       │
│     → Refine a missing aqueous phase, or an existing two-phase aqueous           │
│       endpoint when max |Δ ln(fᵢ)| ≥ 1e-8 or max |Δzᵢ| ≥ 1e-8                   │
│     → Evaluate a cloned TPmultiflash candidate                                  │
│     → Accept a lower-Gibbs physical candidate, or replace a non-conservative     │
│       reference only with a balanced, equilibrated physical candidate            │
│                                                                                 │
│  IF ordinary CPA flash ends in one AQUEOUS phase with water feed ≥ 0.01:        │
│     → Require f_water / p_water_sat ≥ 0.8 and at least 0.01 condensable          │
│       hydrocarbon feed with T_c > T + 80 K; these checks gate cost only          │
│     → Evaluate one cloned multiphase stability candidate                         │
│     → Accept only an exactly-two-phase, normalized, balanced, fugacity-equal,    │
│       distinct, lower-Gibbs OIL+AQUEOUS endpoint                                │
│                                                                                 │
│  IF trace water, GAS+OIL, min(β) ≤ 0.01, and x_water,oil ≥ 10 z_water:           │
│     → Run the existing aqueous tangent-plane stability trial on a clone          │
│     → Solve the multiphase beta problem, remove exactly one disappearing phase   │
│       or merge exactly one composition-identical duplicate, then rebuild and     │
│       reconverge the resulting two-phase active set                              │
│     → Replace only with a normalized, balanced, fugacity-equal, distinct,        │
│       lower-Gibbs GAS+AQUEOUS endpoint; otherwise retain the original state       │
│                                                                                 │
│  IF ordinary CPA flash ends in one phase with water feed < 0.01:                │
│     → Screen water fugacity against pure-water vapor pressure                    │
│     → If f_water / p_water_sat >= 0.8, run the same aqueous TPD trial on a clone │
│     → Rebuild and solve the two-phase active set when the trial adds a phase     │
│     → Accept only a normalized, balanced, fugacity-equal, distinct GAS+AQUEOUS   │
│       state that lowers Gibbs energy beyond max(1e-8 J, 1e-12 abs(G))            │
│     → The saturation ratio gates cost only; TPD and strict acceptance decide     │
│       stability                                                                   │
│                                                                                 │
│  IF ordinary, neutral, exactly-two-phase result contains an aqueous phase:       │
│     → Evaluate gas-like and liquid-like roots of the non-aqueous cubic phase     │
│     → Replace only with a lower-Gibbs root that already satisfies                │
│       max |Δ ln(fᵢ)| < 1e-8; phase fractions and compositions stay unchanged     │
│                                                                                 │
│  IF multiphase, neutral GAS+AQUEOUS has a lower alternate cubic root:            │
│     → Evaluate one ordinary candidate from the unchanged feed                    │
│     → Accept exactly one AQUEOUS plus one GAS/OIL/LIQUID phase; the cubic root   │
│       may change label only when balance, fugacity, and lower-Gibbs gates pass    │
│                                                                                 │
│  IF a final neutral two-phase aqueous endpoint with water feed ≥ 0.01 fails:     │
│     → Audit max |Δzᵢ| and max |Δ ln(fᵢ)| against 1e-8                            │
│     → Retain the selected two-phase active set and run at most three              │
│       TPmultiflash Q-function/beta refinements                                   │
│     → Keep only a normalized, material-balanced, fugacity-equal endpoint;         │
│       otherwise restore the pre-refinement state                                 │
│     → Reject a Gibbs increase unless the reference was non-conservative,          │
│       because Gibbs energies of an unbalanced reference are not comparable       │
│                                                                                 │
│  IF a final neutral gas/oil endpoint is balanced but near-converged:             │
│     → Trigger only for 1e-8 ≤ max |Δ ln(fᵢ)| ≤ 1e-5                              │
│     → Run at most eight SSI updates without changing the selected phase types     │
│     → Keep only a normalized, balanced, fugacity-equal result with no Gibbs       │
│       increase; otherwise restore beta, compositions, K-values, and phase types   │
│                                                                                 │
│  IF ordinary, neutral, dry two-phase hydrocarbon roots are inconsistent:         │
│     → Trigger for inverted mean-molar-mass order or max |Δ ln(fᵢ)| ≥ 1e-8        │
│     → For inverted order, evaluate vapor/light and liquid/heavy roots together   │
│     → Otherwise evaluate both roots on each phase while leaving the other fixed  │
│     → Retain the selected root seed and public phase identity only for lower     │
│       Gibbs energy and max |Δ ln(fᵢ)| < 1e-8                                     │
│     → In both cases, beta, x, and material balance stay unchanged                │
│                                                                                 │
│  IF chemical system:                                                            │
│     → Final chemical equilibrium solve in aqueous/liquid phases                 │
│                                                                                 │
│  FINALIZE active phase fractions:                                               │
│     → If multiphase checking returns the unchanged stable one-phase state,       │
│       normalize its stale beta to one                                            │
│     → That unchanged one-phase endpoint therefore returns beta = 1              │
└─────────────────────────────────────────────────────────────────────────────────┘
```

#### Key Algorithm Parameters

| Parameter | Value | Description |
|-----------|-------|-------------|
| `phaseFractionMinimumLimit` | ~1e-12 | Minimum allowed phase fraction |
| Unchanged one-phase closure | `abs(beta - 1) < 1e-12`; `abs(delta Z) <= 1e-11`; `max abs(delta x_i) <= 1e-11` | When multiphase checking finds no new stable phase and returns the same phase type, compressibility factor, and composition as the accepted one-phase reference, normalize a stale beta and reinitialize. Different roots, chemical-equilibrium states, and internal multiphase trial states retain their existing finalization paths. |
| Ionic GAS+AQUEOUS closure | exactly two phases, ions present, and `isChemicalSystem() == false` | Set ionic gas-to-aqueous K-values to zero, retain molecular fugacity-coefficient K-values, and solve the constrained Rachford-Rice equation by safeguarded bisection. Successive substitution continues until beta and compositions change by less than `1e-12`. Accept only normalized phases with `1e-10` component balance, `1e-8` molecular log-fugacity equality, gas-phase ion exclusion, and no Gibbs increase; otherwise restore the original endpoint and emit a diagnostic. One-phase, OIL+AQUEOUS, reactive, and genuine three-phase paths are unchanged. |
| Trace duplicate phase cleanup | `min(beta_i, beta_j) < 10 beta_min`, same `PhaseType`, and `max abs(x_i - x_j) < 1e-6` | Merge and remove an already-disappeared numerical duplicate for any EOS while conserving phase fraction. Material-fraction duplicate cleanup remains limited to CPA models to protect near-critical cubic-EOS splits. |
| Initial SSI iterations | 3 | Preliminary iterations before stability check |
| `accelerateInterval` | 5 | Apply DEM every 5th iteration in the ordinary TPflash loop |
| `newtonLimit` | 12 | Switch to Newton-Raphson after 12 SSI iterations when derivatives are available |
| Enhanced multiphase adaptation | 3-4 / 8-10 | Lower acceleration and Newton thresholds when enhanced stability checks are active and the SSI deviation is already small |
| `maxNumberOfIterations` | 50 | Maximum iterations per convergence loop |
| Convergence tolerance | 1e-10 | Update threshold for substitution and Newton steps |
| Gibbs increase tolerance | 1e-8 | Relative increase that triggers K-reset |
| Direct normalized TPD limit | -1e-8 | Re-evaluate the fugacities of a normalized, downhill VLE trial. Require finite K values and a Rachford–Rice root strictly inside the phase-fraction interval before seeding the ordinary split. |
| Supplementary stability TPD limit | -1e-6 | Accept a converged amplified-K or composition-perturbation trial only when its reduced TPD exceeds that SSI solve's residual/step resolution and the trial composition is non-trivial |
| Low-pressure heavy-tail stability retry | Unconstrained cubic-EOS VLE, `P < 50 bar`, at least four active hydrocarbon/inert components, `z_methane >= 0.5`, `sum(z_i; T_ci > T + 80 K) >= 0.01`, active `Delta T_c >= 300 K`, and both Wilson sums `> 2.4` | Run up to five tangent-plane trials, including heavy/light composition perturbations. Use a non-trivial negative-TPD trial to start a material-balanced Newton solve. Transfer K-values only from a distinct equilibrium with lower Gibbs energy, closed component balances, and log-fugacity residual below `1e-8`. |
| Ordinary water-rich refinement feed threshold | 0.01 mole fraction water | Avoid phase-search overhead for valid trace-water flashes. An already-active neutral aqueous split bypasses only this feed threshold when `max abs(Delta z_i)` is non-finite or above `1e-8`, allowing the bounded beta correction below without another stability calculation. An incipient trace-water GAS+OIL endpoint with `min(beta) <= 1e-4` also bypasses the threshold when its confirmed log-fugacity residual is non-finite or at least `1e-8`; the guarded candidate must then pass the strict feasibility and lower-Gibbs gates. |
| Water-rich cross-algorithm fallback | water feed `>= 0.01` and current `max abs(Delta ln(f_i)) >= 1e-8`, material-balance failure, or multiphase collapse to one hydrocarbon phase | Evaluate the existing cold candidate through the alternate path first. If an invalid ordinary two-phase split remains after that candidate is rejected, preserve its compositions as the seed for one fully initialized `TPmultiflash` trial. A multiphase endpoint collapsed to one phase may try the ordinary path, including the same seeded refinement when the cold ordinary result is invalid, but accepts only a result that restores an AQUEOUS phase; ordinary gas appearance remains outside this aqueous-recovery fallback. Genuine OIL+AQUEOUS liquid-liquid endpoints remain on the multiphase path. Prevent reciprocal recursion and replace the endpoint only when the candidate has exactly two distinct bounded phases, normalized beta and compositions, material balance and fugacity residuals below `1e-8`, and a Gibbs reduction larger than `max(1e-6 J, 1e-8 abs(G))`. Already-feasible two-phase endpoints incur only the residual acceptance scan. |
| CPA high-water hydrocarbon-liquid stability screen | ordinary one-phase AQUEOUS CPA endpoint, water feed `>= 0.01`, `f_water / p_water_sat >= 0.8`, and at least 0.01 hydrocarbon feed with `T_c > T + 80 K` | Use the water saturation, composition, and critical-temperature checks only as a performance gate for one cloned multiphase stability calculation. Accept only an exactly-two-phase, distinct, bounded, normalized result with material-balance and log-fugacity residuals below `1e-8` and a Gibbs reduction larger than `max(1e-8 J, 1e-12 abs(G))`. Chemical, ionic, solid, wax, non-CPA, explicit-multiphase, gas, and non-aqueous endpoints retain their existing paths. |
| Trace-water aqueous-stability screen | water feed `< 0.01`, GAS+OIL, `min(beta) <= 0.01`, and `x_water,oil >= 10 z_water` | Use the structural conditions only as a performance gate for an aqueous TPD trial. The TPD result, reduced-active-set convergence below `1e-10`, phase normalization, `1e-8` material/fugacity checks, distinct compositions, and lower Gibbs energy determine acceptance. Full recursive TPmultiflash is not run. |
| GAS+OIL aqueous-recovery dispatch | overall water fraction above `20 * phaseFractionMinimumLimit` | Treat the threshold only as a material phase-seed floor. The exact EOS gas-water versus pure-liquid-water fugacity comparison decides whether recovery is unnecessary; a negative result avoids a full-system clone and Gibbs evaluation. A positive result still requires the existing material-balanced three-phase solve, fugacity and inventory closure, distinct normalized phases, and lower molar Gibbs energy. |
| CPA one-phase aqueous-stability screen | water feed `< 0.01`, one ordinary phase, CPA model, and `f_water / p_water_sat >= 0.8` | Use the fugacity ratio only as a conservative performance gate for the existing aqueous TPD trial. When the trial adds one phase, rebuild the two-phase active set and require beta-solver residual `< 1e-10`, phase normalization, `1e-8` material/fugacity checks, distinct compositions, and a Gibbs reduction larger than `max(1e-8 J, 1e-12 abs(G))`. The tighter Gibbs tolerance retains independently converged incipient aqueous fractions without treating the saturation screen itself as a stability criterion. |
| Water-rich material-balance tolerance | 1e-8 in `max abs(Delta z_i)` | Reject a non-conservative reference before comparing feasible Gibbs minima |
| Dry cubic-root screen and acceptance | Screen normally ordered GAS+OIL endpoints when `max abs(Delta ln(f_i)) >= 1e-8`; accept below `1e-8` | Evaluate both roots for one phase at a time and retain a lower-Gibbs root seed only when the resulting unchanged composition split restores fugacity equality. Inverted mean-molar-mass order retains the paired-root comparison. |
| Dry hydrocarbon collapse requalification | Ordinary neutral SRK/PR endpoint with one phase, a normalized hydrocarbon/inert feed, phase removal in the current run, and component residual above `1e-10` | Rebuild the conserved feed and evaluate the bounded multiphase retry. If a recovered gas/liquid pair narrowly misses fugacity closure, refine the same pair using successive substitution and a Rachford–Rice material balance before the cold retry. A recovered one-phase state may differ from the better homogeneous root only within `max(1e-6 J, 1e-8 abs(G))`. A recovered split must have strictly lower Gibbs energy than that root, distinct positive phases, normalized beta/compositions, component balance below `1e-10`, and log-fugacity equality below `1e-8`. The larger material-improvement Gibbs margin used to replace a valid state is not applied because the rejected endpoint is non-conservative; failure to qualify still throws. Explicit multiphase, chemical, aqueous, solid, wax, and specialized-model paths are unchanged. |
| Aqueous cubic-root equilibrium tolerance | 1e-8 in `max abs(Delta ln(f_i))` | Ordinary flashes accept an alternate root only when it lowers Gibbs energy and already satisfies component fugacity equality. A multiphase GAS+AQUEOUS endpoint may replay a lower-Gibbs ordinary candidate containing exactly one AQUEOUS and one cubic GAS/OIL/LIQUID phase, so a valid gas-to-oil root transition is not rejected by its new label. The candidate must additionally retain normalized positive phases, distinct compositions, and component balance below `1e-8`. |
| Stable-single-phase aqueous-seed gate | `1e-8` in phase-composition normalization | Reject only a structurally invalid aqueous trial whose composition is non-finite, out of `[0, 1]`, or unnormalized; leave normalized endpoints to model-specific convergence and refinement paths |
| Post-removal aqueous recovery | `1e-8` in `max abs(Delta z_i)` and `max abs(Delta ln(f_i))` | Restore a balanced neutral two-phase aqueous reference only when a rejected third-phase trial leaves the same two-phase topology infeasible; a valid GAS↔OIL root transition, genuine three-phase result, or already feasible endpoint is retained |
| Final aqueous active-set refinement | water feed `>= 0.01`, or an active aqueous split with `max abs(Delta z_i) > 1e-8`; at most 3 beta refinements; `1e-8` in phase normalization, `max abs(Delta z_i)`, and `max abs(Delta ln(f_i))` | Preserve the selected neutral two-phase active set while correcting stale beta/compositions after phase cleanup or root selection. Trace-water bypass does not run phase search. Roll back unless the result is feasible; also require no Gibbs increase when the reference material balance was valid. |
| Missing aqueous phase after oil-endpoint cleanup | Explicit multiphase, neutral OIL or GAS+OIL endpoint, water above the existing trace-water screen (no five-mole-percent cutoff), phase shifting allowed, no solid/wax check | A GAS+OIL endpoint first uses the EOS water-fugacity screen and gas-preserving three-phase trial. An undersaturated result exits without falling through to a full-system clone, Gibbs evaluation or OIL+AQUEOUS solve. Eligible oil endpoints and unsuccessful supersaturated trials retain the balanced OIL+AQUEOUS fallback. Rebuild inactive phase indices before adding a phase so the aqueous trial cannot alias the oil object. Adopt only positive normalized phases, component balance and log-fugacity residuals within `1e-8`, and a lower Gibbs energy than a valid incumbent; otherwise retain the original state. This is bounded active-set recovery, not a global stability certificate. |
| Missing aqueous phase in wet gas-condensate (#4451) | Explicit multiphase, neutral GAS+OIL endpoint, water feed `> 1e-6`, phase shifting allowed, no solid/wax check | Before replacing a hydrocarbon phase, test pure liquid-water fugacity using one detached phase for usually undersaturated feeds, or reuse the full candidate clone when condensation is likely. Only water's fugacity coefficient is needed for this screen; Gibbs evaluation and equilibrium-residual scans are deferred. A vapour-pressure predictor selects allocation strategy only: the exact EOS log-fugacity excess above `1e-8` always determines whether to admit a balanced GAS+OIL+AQUEOUS seed. Rebuild its unused storage index, withdraw seed water from the existing phase inventories, and solve phase equilibrium. Adopt only a normalized, positive aqueous equilibrium with component balance and log-fugacity residuals below `1e-8`, and a molar Gibbs decrease exceeding `max(1e-8 J/mol, 1e-10 abs(G/n))` relative to a valid incumbent. The intensive tolerance avoids total-flow dependence; an unsuccessful trial leaves the existing oil/aqueous fallback available. |
| Final neutral gas/oil equilibrium refinement | `1e-8 <= max abs(Delta ln(f_i)) <= 1e-5`; at most 8 SSI updates | Repair only balanced, near-converged vapor-liquid endpoints after post-convergence root handling. Preserve both phase types and roll back unless phase fractions, compositions, material balance, fugacity equality, and Gibbs energy pass the strict acceptance checks. |
| Stalled three-phase active-set fallback | `1e-8` in phase normalization, material balance, and `max abs(Delta ln(f_i))` | For neutral non-reactive fluid phases only, evaluate each two-phase active set after a non-converged three-phase endpoint and accept the lowest-Gibbs feasible equilibrium only when it also lowers Gibbs energy relative to the stalled state. A pending solid check is preserved and runs after fluid recovery; active solid phases are excluded. |
| Water-bearing single-phase-collapse screen | water feed `>= 0.01`, stored water `K < 1e-2`, and a non-water `K > 10` | Run one bounded ordinary-flash retry only after multiphase cleanup returns one phase with strong retained phase-preference evidence; accept only a balanced, distinct two-phase state that lowers extensive Gibbs energy beyond `max(1e-6 J, 1e-8 abs(G))` |

### 1.1 Problem Formulation

Consider a mixture of $N_c$ components with overall mole fractions $z_i$ at temperature $T$ and pressure $P$. The two-phase flash problem seeks the vapor fraction $\beta$ (also called $V$ for vapor) and the mole fractions in each phase ($x_i$ for liquid, $y_i$ for vapor) such that thermodynamic equilibrium is satisfied.

**Equilibrium Conditions:**

At equilibrium, the fugacity of each component must be equal in all phases:

$$f_i^V = f_i^L \quad \text{for } i = 1, 2, \ldots, N_c$$

This can be rewritten using fugacity coefficients $\phi_i$:

$$y_i \phi_i^V P = x_i \phi_i^L P$$

Defining the equilibrium ratio (K-factor):

$$K_i = \frac{y_i}{x_i} = \frac{\phi_i^L}{\phi_i^V}$$

**Material Balance:**

The overall material balance constrains the phase compositions:

$$z_i = \beta y_i + (1 - \beta) x_i$$

Combining with the K-factor definition:

$$y_i = \frac{K_i z_i}{1 + \beta(K_i - 1)}$$

$$x_i = \frac{z_i}{1 + \beta(K_i - 1)}$$

### 1.2 Rachford-Rice Equation

The vapor fraction $\beta$ is found by solving the **Rachford-Rice equation**, derived from the constraint $\sum_i y_i = \sum_i x_i = 1$:

$$g(\beta) = \sum_{i=1}^{N_c} \frac{z_i (K_i - 1)}{1 + \beta(K_i - 1)} = 0$$

**Properties of $g(\beta)$:**
- $g(\beta)$ is monotonically decreasing in $\beta$
- For a valid two-phase solution: $\beta \in (\beta_{\min}, \beta_{\max})$

Where the bounds ensure positive mole fractions:

$$\beta_{\min} = \max_i \left( \frac{K_i z_i - 1}{K_i - 1} \right) \quad \text{for } K_i > 1$$

$$\beta_{\max} = \min_i \left( \frac{1 - z_i}{1 - K_i} \right) \quad \text{for } K_i < 1$$

**Derivative for Newton's Method:**

$$\frac{dg}{d\beta} = -\sum_{i=1}^{N_c} \frac{z_i (K_i - 1)^2}{[1 + \beta(K_i - 1)]^2}$$

#### NeqSim Implementation

NeqSim implements two Rachford-Rice solvers:

1. **Michelsen (2001)**: Newton-Raphson with bisection fallback
2. **Nielsen (2023)** uses a transformed equation to reduce round-off error. This is the default.

The default solver can drop terms with an equilibrium ratio of exactly one because
their contribution to the residual is zero. It uses a direct solution when the two
remaining components have positive mole fractions and their nonionic equilibrium
ratios lie on opposite sides of one.
Writing $\Delta_i = K_i - 1$ and multiplying through by both denominators gives

$$\beta = -\frac{z_1\Delta_1 + z_2\Delta_2}{(z_1+z_2)\Delta_1\Delta_2}.$$

This avoids iteration and preserves small differences when both ratios approach
one. The solver bounds the result by the configured minimum phase fraction.
For both array-based solvers, `getBeta()` returns the vapor and liquid fractions
in that order, including after a single-phase result.

The method can be selected via:
```java
RachfordRice.setMethod("Nielsen2023");  // or "Michelsen2001"
```

See [RachfordRice.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/RachfordRice.java) for implementation details.

### 1.3 Successive Substitution

The standard approach to solve the two-phase flash is **Successive Substitution Iteration (SSI)**, which iteratively updates K-factors until convergence.

**Algorithm:**

1. **Initialize K-factors** using Wilson's correlation:
   $$K_i^{(0)} = \frac{P_{c,i}}{P} \exp\left[ 5.373(1 + \omega_i)\left(1 - \frac{T_{c,i}}{T}\right) \right]$$

2. **Solve Rachford-Rice** to obtain $\beta$

3. **Calculate phase compositions** using material balance:
   $$x_i = \frac{z_i}{1 + \beta(K_i - 1)}, \quad y_i = K_i x_i$$

4. **Update K-factors** from fugacity coefficients:
   $$K_i^{(n+1)} = \frac{\phi_i^L(x, T, P)}{\phi_i^V(y, T, P)}$$

5. **Check convergence:**
   $$\sum_i \left| \ln K_i^{(n+1)} - \ln K_i^{(n)} \right| < \epsilon$$

6. If not converged, return to step 2.

**NeqSim Implementation:**

```java
// From TPflash.java - sucsSubs() method
public void sucsSubs() {
    for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        Kold = system.getPhase(0).getComponent(i).getK();
        system.getPhase(0).getComponent(i).setK(
            system.getPhase(1).getComponent(i).getFugacityCoefficient()
            / system.getPhase(0).getComponent(i).getFugacityCoefficient() * presdiff);
        deviation += Math.abs(Math.log(system.getPhase(0).getComponent(i).getK())
                            - Math.log(Kold));
    }

    RachfordRice rachfordRice = new RachfordRice();
    system.setBeta(rachfordRice.calcBeta(system.getKvector(), system.getzvector()));
    system.calc_x_y();
    system.init(1);
}
```

### 1.4 Accelerated Successive Substitution

Near the critical point or for systems with similar K-factors, standard SSI converges slowly. NeqSim implements the **Dominant Eigenvalue Method (DEM)** for acceleration.

**Theory (Michelsen, 1982):**

The convergence of SSI is limited by the dominant eigenvalue of the iteration matrix. The acceleration factor $\lambda$ is estimated from the last three iterates:

$$\lambda = \frac{\sum_i (\Delta \ln K_i^{(n)}) \cdot (\Delta \ln K_i^{(n-1)})}{\sum_i (\Delta \ln K_i^{(n-1)})^2}$$

Where $\Delta \ln K_i^{(n)} = \ln K_i^{(n)} - \ln K_i^{(n-1)}$.

**Accelerated Update:**

$$\ln K_i^{(n+1)} = \ln K_i^{(n)} + \frac{\lambda}{1 - \lambda} \Delta \ln K_i^{(n)}$$

**NeqSim Implementation:**

```java
// From TPflash.java - accselerateSucsSubs() method
public void accselerateSucsSubs() {
    double prod1 = 0.0, prod2 = 0.0;
    for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        prod1 += oldDeltalnK[i] * oldoldDeltalnK[i];
        prod2 += oldoldDeltalnK[i] * oldoldDeltalnK[i];
    }
    double lambda = prod1 / prod2;

    for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        lnK[i] += lambda / (1.0 - lambda) * deltalnK[i];
        system.getPhase(0).getComponent(i).setK(Math.exp(lnK[i]));
    }
    // ... Rachford-Rice and update
}
```

On an accepted accelerated step, `deviation` sums the absolute changes in log K
relative to the K values in use before extrapolation. A vanishing extrapolation
can result from cancellation, so the solver takes an ordinary substitution step
to confirm convergence.

### 1.5 Second-Order Newton-Raphson Method

For difficult systems or near-critical conditions, NeqSim employs a **second-order Newton-Raphson method** using fugacity derivatives.

**Formulation:**

Define the objective function vector $\mathbf{f}$ with components:

$$f_i = \ln \left( \frac{y_i \phi_i^V}{x_i \phi_i^L} \right) = 0$$

The solution is found by iterating:

$$\mathbf{u}^{(n+1)} = \mathbf{u}^{(n)} - \mathbf{J}^{-1} \mathbf{f}(\mathbf{u}^{(n)})$$

Where $\mathbf{u} = (\beta y_1, \beta y_2, \ldots, \beta y_{N_c})^T$ and the Jacobian $\mathbf{J}$ includes composition derivatives of fugacity coefficients:

$$J_{ij} = \frac{\partial f_i}{\partial u_j} = \frac{1}{\beta}\left(\frac{\delta_{ij}}{x_i} - 1 + \frac{\partial \ln \phi_i^V}{\partial x_j}\right) + \frac{1}{1-\beta}\left(\frac{\delta_{ij}}{y_i} - 1 + \frac{\partial \ln \phi_i^L}{\partial y_j}\right)$$

**NeqSim Implementation:**

See [SysNewtonRhapsonTPflash.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/SysNewtonRhapsonTPflash.java) for the full implementation.

**Trace components.** For neutral `SystemSrkEos` and `SystemPrEos` feeds with a
positive mole fraction at or below 1e-6, the solver adds `1e-8 * max(1, abs(Jii))` to each
diagonal entry independently. This keeps the inverse amount of a trace
component from damping the bulk updates. Trial amounts must leave more than
`1e-15 * z_i` of component i in each phase in units of total feed.
Other feeds retain mean-diagonal damping and the absolute trial margin.

**Checking the returned split.** For a synchronous, neutral `SystemSrkEos`
or `SystemPrEos` fluid, use `new ThermodynamicOperations(fluid).TPflash(1e-12);`
to request a maximum absolute interphase log-fugacity ratio of 1e-12.
The argument must be finite and positive. The ordinary `TPflash()` uses
an update threshold and skips this extra check. The boolean overload controls
solid checking.

A single phase has no interphase residual. For two phases at equal pressure,
the checked overload refreshes the EOS properties and checks every positive
feed component. Only a split outside tolerance triggers up to 20 additional
safeguarded Newton steps. A rejected refinement restores the ordinary split
and reports failure. Treat an `IllegalStateException` as an unconfirmed result.
The check does not establish global stability or support more than two phases,
chemical reactions, ions, solids, hydrates or wax.
Direct calls to `TPflash.refineToFugacityTolerance(double)` enforce the same
exact-model and phase-option restrictions, including for single-phase results.

**Solver reuse.** `TPflash` caches this solver. Later Newton steps call
`setSystem`, which refreshes the feed composition but keeps the unknowns
$\mathbf{u} = \beta \mathbf{y}$. Within one run, $\mathbf{u}$ carries the
accepted Newton step from one call to the next. On a later `run()` of the
same instance it still holds the previous flash's split, possibly at another
pressure, temperature or phase pair. `init()` writes that split onto the
system at the first Newton step. A reused `TPflash` is therefore not
history-independent. An outer flash that needs each inner result to be
independent calls `Flash.discardSecondOrderSolver()` before the run, as
`OptimizedVUflash` does for every trial state.

**Safeguarded Newton steps.** The TP iteration uses a descent line search when a
normalized tangent-plane trial supplies an interior split or a registered
component has zero inventory. Each Armijo trial evaluates the reduced Gibbs
energy with the trial amounts and their own fugacities. If the Hessian is
indefinite, the Newton direction can point uphill. In that case the solver
reverses the direction before backtracking. If all eight trials fail, it
restores the previous iterate and reports the rejection through
`wasLastStepDiscarded()`. `TPflash` takes a successive substitution step
and restarts Newton from that state. When the relative change in phase
amounts falls to $10^{-10}$ or less, the safeguarded step also checks
the maximum absolute log-fugacity ratio using the accepted trial's cached
fugacities. Both measures must meet the stopping tolerance.

For a split initialized by the direct stability trial, the relative
regularization of the active Hessian follows the squared maximum absolute
log-fugacity residual, bounded between `1e-12` and `1e-8`. This allows smaller
corrections to the vapor fraction near the phase boundary. When both the
predicted Armijo decrease and the observed energy change are within eight
units in the last place of the current reduced Gibbs energy, the trial must
decrease the maximum log-fugacity residual.

At 301.48 K and 80 bara, classic SRK gives a vapor mole fraction
of 0.38858652 for a dry feed of 96 mol% CO₂, 1.5 mol% nitrogen, 1.5 mol%
hydrogen and 1 mol% methane. The regression compares fresh and reverse
pressure sweeps from 79.6 to 80.5 bara with an independent numerical solve
of the same equilibrium equations at three pressures.

The same feed has a calculated bubble pressure of 80.953811 bara at 301.48 K.
At 80.94 bara a 1,000 kg/h stream yields about 7.015 kg/h of gas. At 80.96 bara
the remaining liquid leaves through the liquid outlet. At 301.55 and 301.60 K
the gas rates at 80.94 bara are 6.492 and 2.874 kg/h, respectively. The tests
compare against a separate log-K and Rachford–Rice solve with the same EOS.
These checks cover numerical consistency. See [dense SRK roots](../thermo/mathematical_models.md#dense-roots-in-standard-srk)
for the single-phase labelling convention.

**Other Newton steps.** The ordinary iteration retains its fixed-weight trial
comparison and endpoint recovery. When all eight trials fail, it can take
a step of 1/256 unless that step exceeds the feasible interval of a component
or of the phase fraction. The step is also discarded when it crosses a component's amount bound while
the phase fraction stays between zero and one. Clipping that mole fraction
would break the material balance, and the next step could look converged.
This additional guard does not reject a step simply for retaining an existing
bound violation: restoring an already infeasible iterate cannot repair it and
can repeat the same substitution step, as observed in electrolyte CPA. Existing
recovery remains responsible for these iterates. A discarded step triggers
successive substitution.

**Steps that are not finite.** In brines with divalent ions such as Ca²⁺ or
Mg²⁺, the liquid fugacity coefficient of the ion can underflow to zero. Its
logarithm then makes the complete Newton step NaN. The solver discards such a
step, keeps the last finite split and reports it through
`wasLastStepNonFinite()`. `TPflash` ends the two-phase stage there, because the
next Newton step would fail in the same way. With the multiphase check on, the
multiphase stage continues from that split. NaN therefore never reaches the
unknowns that a later `run()` of the same instance starts from, and a PH flash
of such a brine can repeat its TP flash at each trial temperature.

**Fresh-state stability recovery.** A fresh TP flash runs composition-perturbation
tangent-plane trials when all of the following hold: pressure is below 50 bar; at least four active
components are hydrocarbon or inert; methane is at least 0.5 mole fraction;
components with `T_c > T + 80 K` total at least 0.01 mole fraction; the active
critical-temperature span is at least 300 K; and the Wilson vapor and liquid
sums are both above 2.4. This path applies to unconstrained cubic-EOS VLE with
composition derivatives. A converged negative reduced tangent-plane distance
supplies a trial liquid composition. The algorithm withdraws a feasible liquid
fraction from the feed while keeping all component amounts positive. A bounded,
independently initialized Newton solve generates a candidate split. Near
equilibrium the change in Gibbs energy during a line search can be at
floating-point resolution while the fugacity residuals are still measurable.
For Gibbs changes within the line search's roundoff allowance, a feasible
Newton step must reduce the maximum log-fugacity residual. The final candidate must have distinct
normalized phases, material balance and log-fugacity equality within `1e-8`,
and lower Gibbs energy than the better homogeneous root before supplying
K-values to the normal TP iteration.

### 1.6 SAFT flash convergence

`TPflashSAFT` initializes the overall mole fractions before reading them. It
uses a `1e-6` relative K-value stopping criterion, then solves Rachford–Rice
with the accepted K-values to synchronize the returned phase fractions and
compositions. The K-value stopping criterion defines numerical convergence;
check the fugacity residual and model applicability separately for the
intended mixture.

---

## 2. Stability Analysis

### 2.1 Theoretical Foundation

A phase is **thermodynamically stable** if it has the lowest Gibbs energy among all possible phase configurations. The stability analysis determines whether a given phase will spontaneously split into multiple phases.

**Gibbs Energy Criterion:**

For a single-phase mixture with mole numbers $\mathbf{n}$, the mixture is stable if and only if the Gibbs energy $G(\mathbf{n})$ is at its global minimum. This is equivalent to requiring that no other phase can exist with lower chemical potential.

### 2.2 Tangent Plane Distance Function

Michelsen (1982) introduced the **Tangent Plane Distance (TPD)** function for stability analysis. Consider a reference phase with composition $\mathbf{z}$ and a trial phase with composition $\mathbf{w}$.

**TPD Definition:**

$$\text{TPD}(\mathbf{w}) = \sum_{i=1}^{N_c} w_i \left[ \mu_i(\mathbf{w}) - \mu_i(\mathbf{z}) \right]$$

In terms of fugacity coefficients:

$$\text{TPD}(\mathbf{w}) = \sum_{i=1}^{N_c} w_i \left[ \ln w_i + \ln \phi_i(\mathbf{w}) - d_i \right]$$

Where:
$$d_i = \ln z_i + \ln \phi_i(\mathbf{z})$$

### 2.3 Stationary Points and Stability Criterion

**Stationary Point Condition:**

At a stationary point of TPD, the gradient is zero:

$$\frac{\partial \text{TPD}}{\partial w_i} = \ln w_i + \ln \phi_i(\mathbf{w}) - d_i + 1 = 0$$

Using the substitution $W_i = \exp(\ln w_i)$, define:

$$\ln W_i = d_i - \ln \phi_i(\mathbf{w})$$

**Stability Test:**

The reduced TPD at a stationary point is:

$$\text{tm} = 1 - \sum_{i=1}^{N_c} W_i$$

**Criterion:**
- If $\text{tm} \geq 0$ for all stationary points → **Stable** (single phase)
- If $\text{tm} < 0$ for any stationary point → **Unstable** (phase split occurs)

**Direct check near saturation.** A single normalized trial with negative TPD proves
instability even before the trial reaches a stationary point. For eligible dry
gas–oil trials and dry CO₂ feeds, the default flash can retain such a trial
when the model supports direct seeding. Standard SRK qualifies at both the
bubble and dew boundaries. A zero water entry leaves the dry path eligible.
The ordinary screening estimate must be below `-1e-8`. A slow, distinct trial
can stop short of a shallow minimum with a slightly positive estimate.
After more than two acceleration intervals, a square-root-weighted residual
norm $r<10^{-3}$, an estimate below $10r^2$ and an L1 composition distance
from the feed above $10r$ allow two bounded extrapolations of the log
weights. The second step updates the dominant-mode estimate from the
observed response. These are numerical work limits for the additional
search. In all cases the normalized TPD with fresh fugacities must be
below `-1e-8`. The separate amplified-K iteration retains its `-1e-6`
threshold on the reduced estimate.

For a vapor trial, $K_i=\phi_i(\mathbf z)/\phi_i(\mathbf w)$.
A liquid trial uses the reciprocal. Both $\sum_i z_i K_i$ and
$\sum_i z_i/K_i$ must exceed one so that Rachford–Rice has an interior root.
The flash uses these ratios only if the existing supplementary trials do not
find a split. A zero feed fraction contributes nothing to either sum or to
the TPD. Both the primary and supplementary trials use a finite floor
for the logarithm of a zero feed fraction. This adds no material to the feed.

In the two-phase Newton calculation, zero inventory fixes a component's amount
in both phases at zero. The solver constrains its increment to zero and omits
its logarithmic residual and Gibbs term. The remaining components keep the
usual Newton step. For a second-phase fraction below `1e-4`, the Newton solver normalizes its composition
by summing the component amounts $z_i-u_i$ directly. Here $u_i$ is the first
phase inventory per mole of feed. This avoids magnifying rounding error by
subtracting the first-phase fraction from one.

### 2.4 Solution Algorithm

NeqSim implements a hybrid algorithm combining successive substitution with Newton's method:

**Phase 1: Successive Substitution**

1. **Initialize trial phase** with pure component or Wilson K-factor estimate:
   $$W_i^{(0)} = z_i \cdot K_i \quad \text{(vapor-like)} \quad \text{or} \quad W_i^{(0)} = z_i / K_i \quad \text{(liquid-like)}$$

2. **Iterate:**
   $$\ln W_i^{(n+1)} = d_i - \ln \phi_i(\mathbf{w}^{(n)})$$

   Where $w_i = W_i / \sum_j W_j$ (normalized composition)

3. **Accelerate** using DEM (every 7 iterations):
   $$\lambda = \frac{\sum_i \Delta(\ln W_i)^{(n)} \cdot \Delta(\ln W_i)^{(n-1)}}{\sum_i [\Delta(\ln W_i)^{(n-1)}]^2}$$
   $$\ln W_i^{(n+1)} = \ln W_i^{(n)} + \frac{\lambda}{1-\lambda} \Delta(\ln W_i)^{(n)}$$

4. **Continue** until $\sum_i |\ln W_i^{(n+1)} - \ln W_i^{(n)}| < \epsilon$

**Phase 2: Second-Order Newton (if needed)**

For difficult cases (iteration > 150), switch to Newton's method using the variable $\alpha_i = 2\sqrt{W_i}$:

**Objective function:**
$$F_i = \sqrt{W_i} \left[ \ln W_i + \ln \phi_i(\mathbf{w}) - d_i \right]$$

**Jacobian:**
$$\frac{\partial F_i}{\partial \alpha_j} = \delta_{ij} + \sqrt{W_i W_j} \frac{\partial \ln \phi_i}{\partial n_j}$$

**Newton step:**
$$\boldsymbol{\alpha}^{(n+1)} = \boldsymbol{\alpha}^{(n)} - (\mathbf{I} + \mathbf{H})^{-1} \mathbf{F}$$

**NeqSim Implementation:**

```java
// From TPmultiflash.java - stabilityAnalysis() method
// Successive substitution phase
for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
    logWi[i] = d[i] - clonedSystem.getPhase(1).getComponent(i).getLogFugacityCoefficient();
    Wi[j][i] = safeExp(logWi[i]);
}

// Check convergence and compute tm
tm[j] = 1.0;
for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
    tm[j] -= safeExp(logWi[i]);
}

// Phase is unstable if tm < -1e-8
if (tm[j] < -1e-8) {
    system.addPhase();  // Add new phase
    // Set composition from stationary point
}
```

**Trivial Solution Check:**

To avoid converging to trivial solutions (identical to existing phases):

$$\sum_i |w_i - x_i^{\text{existing}}| < \epsilon_{\text{trivial}}$$

If the trial composition is too close to an existing phase, it is rejected.

**Ammonia–water vapor trials**

For a molecular ammonia–water binary in standard PR or SRK, a strongly
attractive interaction can yield a dense feed and an ammonia-rich vapor
trial. Before accepting a single phase, the solver checks the normalized
trial against the feed tangent plane. It retains the fugacity ratios only
when the tangent-plane distance is sufficiently negative and the
Rachford–Rice equation has a root strictly between zero and one. The
ordinary flash still determines the final phase amounts.

For example, at 385 K, 15 bara and 40 mol% ammonia, PR with a specified
classic interaction parameter of $-0.27$ gives liquid and vapor ammonia
mole fractions near 0.3387 and 0.9366. The lever rule gives a vapor
fraction near 0.1025. This is a consistency check for that parameter
choice. It does not calibrate the interaction parameter or change the
database default. See [Michelsen (1982), Part I, Stability](https://doi.org/10.1016/0378-3812(82)85001-2)
for the tangent-plane criterion.

---

## 3. Multi-Phase Flash Algorithm

When `system.setMultiPhaseCheck(true)` is called, NeqSim uses the `TPmultiflash` class which extends the basic two-phase flash with comprehensive stability analysis and support for three or more equilibrium phases.

### 3.0 Complete TPmultiflash Algorithm Flow

```
╔═══════════════════════════════════════════════════════════════════════════════╗
║                       TPmultiflash.run() ALGORITHM FLOW                        ║
╚═══════════════════════════════════════════════════════════════════════════════╝

┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 1: ELECTROLYTE PREPROCESSING                                               │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF system.hasIons() (any ionic components, not just chemical systems):         │
│     • Store ionic component compositions: ionicZ[i] = z[i] for ions             │
│     • Temporarily set ion z = 1e-100 (remove from stability analysis)           │
│     • hasIons = true                                                            │
│     • system.init(1) - Recalculate properties without ions                      │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 2: PRIMARY STABILITY ANALYSIS                                              │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF doStabilityAnalysis == true:                                                │
│     → stabilityAnalysis()  [see detailed flow below]                            │
│     → Sets multiPhaseTest = true if unstable phase found                        │
│     → Adds new phase with composition from stationary point                     │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 3: HEURISTIC PHASE SEEDING                                                 │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF NOT multiPhaseTest AND seedAdditionalPhaseFromFeed():                       │
│     → Add bounded vapor-like gas seed, xᵢ ∝ zᵢKᵢ(Wilson)                       │
│     → multiPhaseTest = true                                                     │
│                                                                                 │
│  IF seedHydrocarbonLiquidFromFeed():                                           │
│     → Add hydrocarbon liquid phase if conditions met                            │
│     → multiPhaseTest = true                                                     │
│     → If this trial empties and the solve stalls, solve the split before it     │
│       again (section 3.5.3)                                                     │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 4: ION RESTORATION (Electrolyte Systems)                                   │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF hasIons:                                                                    │
│     FOR each ionic component:                                                   │
│        • Restore z[i] = ionicZ[i] in all phases                                │
│        • IF phase is AQUEOUS: set x[i] = ionicZ[i]                             │
│        • ELSE: set x[i] = 1e-50 (ions only in aqueous)                         │
│     • Normalize all phases                                                      │
│     • system.init(1)                                                            │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 5: INITIAL CHEMICAL EQUILIBRIUM                                            │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF chemical system AND has aqueous phase:                                      │
│     → solveChemEq(aqueousPhaseNumber, 0)  [stoichiometric]                      │
│     → solveChemEq(aqueousPhaseNumber, 1)  [full Newton]                         │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 6: MULTIPHASE SPLIT CALCULATION                                            │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF multiPhaseTest == true:                                                     │
│     maxerr = 1e-12                                                              │
│                                                                                 │
│     DO (outer loop - chemical equilibrium):                                     │
│     │   iterOut++                                                               │
│     │                                                                           │
│     │   IF chemical system with aqueous phase:                                  │
│     │      → Solve chemical equilibrium                                         │
│     │      → Calculate chemical deviation                                       │
│     │                                                                           │
│     │   setDoubleArrays()  [allocate Q-function arrays]                        │
│     │   iterations = 0                                                          │
│     │                                                                           │
│     │   DO (inner loop - Q-function minimization):                              │
│     │   │   iterations++                                                        │
│     │   │   oldDiff = diff                                                      │
│     │   │   diff = solveBeta()  [Newton step on Q-function]                    │
│     │   │                                                                       │
│     │   │   IF iterations % 50 == 0:                                           │
│     │   │       maxerr *= 100  [relax tolerance]                               │
│     │   │                                                                       │
│     │   WHILE (diff > maxerr AND NOT removePhase                               │
│     │          AND (diff < oldDiff OR iterations < 50)                         │
│     │          AND iterations < 200)                                            │
│     │                                                                           │
│     WHILE (|chemdev| > 1e-10 AND iterOut < 100)                                │
│            OR (iterOut < 3 AND chemical AND aqueous)                           │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 7: AQUEOUS PHASE SEEDING (if water present but no aqueous)                │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF has water component AND NOT aqueousPhaseSeedAttempted                       │
│     AND multiPhaseCheck AND NOT hasAqueousPhase:                                │
│                                                                                 │
│     IF waterZ > 1e-6 AND numberOfPhases < 3:                                   │
│        → Add new phase                                                          │
│        → Set phase type = AQUEOUS                                               │
│        → Initialize with water-rich composition                                 │
│        → Set β = max(1e-5, 10 × βmin)                                          │
│        → multiPhaseTest = true                                                  │
│        → aqueousPhaseSeedAttempted = true                                       │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 8: SINGLE AQUEOUS PHASE ENFORCEMENT (Electrolytes)                         │
├─────────────────────────────────────────────────────────────────────────────────┤
│  IF chemical system:                                                            │
│     → ensureSingleAqueousPhase()                                               │
│     → Reclassify extra "aqueous" phases as OIL                                  │
│     → Move ions to the true aqueous phase                                       │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 9: PHASE CLEANUP                                                           │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Remove negligible phases:                                                      │
│     FOR each phase:                                                             │
│        IF β < 1.1 × βmin:                                                      │
│           → removePhaseKeepTotalComposition()                                   │
│           → hasRemovedPhase = true                                              │
│                                                                                 │
│  Merge trace composition duplicates for any EOS:                                │
│     IF same PhaseType, min(βi, βj) < 10 βmin, and max |xi - xj| < 1e-6:         │
│        → Merge βi + βj, remove the duplicate, and re-check stability             │
│                                                                                 │
│  Detect trivial solutions (phases with same density):                           │
│     FOR each pair of phases (i, j):                                             │
│        IF |ρi - ρj| < 1.1e-5:                                                  │
│           → Remove phase j                                                      │
│           → hasRemovedPhase = true                                              │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 10: POST-FLASH STABILITY CHECK AND RECURSIVE RE-RUN                        │
├─────────────────────────────────────────────────────────────────────────────────┤
│  After flash converges with 2 phases, check for a third phase:                 │
│  IF multiPhaseCheck AND 2 ≤ numPhases < 3 AND NOT postFlashStabilityChecked:   │
│     → postFlashStabilityChecked = true                                          │
│     → stabilityAnalysisEnhanced()  [Wilson K-based additional check]            │
│     → IF new phase found: re-run()  [recursive call]                           │
│                                                                                 │
│  After phase removal (β < βmin or trivial solutions):                          │
│  IF hasRemovedPhase AND NOT secondTime:                                         │
│     → secondTime = true                                                         │
│     → stabilityAnalysis3()  [re-check stability]                               │
│     → run()  [RECURSIVE CALL - restart algorithm]                              │
└─────────────────────────────────────────────────────────────────────────────────┘
```

### 3.0.1 Stability Analysis Detailed Flow

The `stabilityAnalysis()` method tests multiple trial phases to find instabilities. It proceeds in two stages: first **Wilson K-based trial phases** (fast, catch most VLE instabilities), then **pure-component trial phases** (slower, catch LLE and unusual splits).

```
╔═══════════════════════════════════════════════════════════════════════════════╗
║                    stabilityAnalysis() DETAILED FLOW                           ║
╚═══════════════════════════════════════════════════════════════════════════════╝

┌─────────────────────────────────────────────────────────────────────────────────┐
│ INITIALIZATION                                                                  │
├─────────────────────────────────────────────────────────────────────────────────┤
│  • Clone system for trial phase calculations                                    │
│  • Calculate reference chemical potentials:                                     │
│       d[k] = ln(x[k]) + ln(φ[k])   for each component k                        │
│  • Initialize logWi[j] = 0.0 for components with z > 1e-100                    │
│  • Compute Wilson K-values for all valid (non-ionic, non-negligible) components │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STAGE 0: WILSON K EARLY EXIT (O2)                                               │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Calculate Wilson K for each valid component:                                   │
│     K[i] = (Pc[i] / P) × exp[5.373 × (1 + ω[i]) × (1 - Tc[i]/T)]              │
│                                                                                 │
│  Track maxAbsLogK = max |ln(K[i])| across all valid components                 │
│                                                                                 │
│  IF maxAbsLogK < 0.01:                                                          │
│     → All K ≈ 1.0 → system is near or above critical point                     │
│     → Trivially stable, RETURN immediately                                      │
│                                                                                 │
│  This avoids expensive stability analysis for supercritical conditions.         │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STAGE 1: WILSON K-BASED TRIAL PHASES (O3)                                       │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Test two trial phases using Wilson K-values as initialization:                 │
│                                                                                 │
│  Trial 0 — LIQUID-LIKE:    W[i] = z[i] / K[i]                                  │
│     Heavy components (K << 1) are strongly enriched.                            │
│     Detects liquid dropout from gas, water condensation.                        │
│                                                                                 │
│  Trial 1 — VAPOR-LIKE:     W[i] = K[i] × z[i]                                  │
│     Light/volatile components are strongly enriched.                            │
│     Detects vapor formation from liquid.                                        │
│                                                                                 │
│  FOR EACH TRIAL (0 and 1):                                                      │
│  │   Set initial logWi[i] = ln(W[i])                                           │
│  │   SSI loop (up to 50 iterations):                                            │
│  │   │   clonedSystem.init(1,1) — compute fugacity coefficients                │
│  │   │   logWi[i] = d[i] - ln(φ[i])                                            │
│  │   │   Every 7th iteration: Wegstein/DEM acceleration                         │
│  │   │      λ = Σ(ΔlnW^n × ΔlnW^{n-1}) / Σ(ΔlnW^{n-1})²                       │
│  │   │      logWi += λ/(1-λ) × ΔlnW  (only if 0 < λ < 1)                       │
│  │   │   Disable acceleration if error increases                               │
│  │   Calculate tm = 1 - Σ exp(logWi)                                           │
│  │   Trivial solution check: Σ|w - x_existing| < 1e-4                          │
│  │   IF tm < -1e-8 AND NOT trivial AND converged:                               │
│  │      → Add new phase, set composition from trial, RETURN                     │
│  │                                                                              │
│  IF both trials stable → proceed to pure-component trials                      │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STAGE 2: PURE-COMPONENT TRIALS — COMPONENT SELECTION                            │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Find heaviest and lightest hydrocarbon components (by molar mass)             │
│                                                                                 │
│  Components to test (loop j from Nc-1 down to 0):                              │
│     SKIP if:                                                                    │
│        • x[j] < 1e-100  (negligible)                                           │
│        • Component is ionic                                                     │
│        • Hydrocarbon but NOT heaviest AND NOT lightest                         │
│                                                                                 │
│  This typically tests: water, CO2, H2S, heaviest HC, lightest HC, etc.         │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
   ╔═════════════════════════════════════════════════════════════════════════════╗
   ║  FOR EACH SELECTED COMPONENT j:                                             ║
   ╚═════════════════════════════════════════════════════════════════════════════╝
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ TRIAL PHASE INITIALIZATION                                                      │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Initialize trial phase composition (nearly pure component j):                  │
│     w[i] = 1.0      if i == j                                                  │
│     w[i] = 1e-12    if i ≠ j  (trace amounts)                                  │
│     w[i] = 0        if z[i] < 1e-100                                           │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ SSI LOOP (up to 150 iterations)                                                 │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Parameters:                                                                    │
│     • maxsucssubiter = 150  (max SSI iterations)                               │
│     • maxiter = 200  (absolute max with Newton)                                 │
│     • convergence = 1e-9                                                        │
│                                                                                 │
│  iter = 0                                                                       │
│  DO:                                                                            │
│  │   iter++                                                                     │
│  │   errOld = err                                                               │
│  │   err = 0                                                                    │
│  │                                                                              │
│  │   IF iter <= 150 (SSI phase):                                               │
│  │   │                                                                          │
│  │   │   IF iter % 5 == 0 AND iter > 5 AND useaccsubst (DEM acceleration):     │
│  │   │   │   Calculate acceleration factor λ:                                  │
│  │   │   │      λ = Σ(ΔlnW^n × ΔlnW^{n-1}) / Σ(ΔlnW^{n-1})²                   │
│  │   │   │   Apply acceleration (only if 0 < λ < 1):                           │
│  │   │   │      lnW[i] += λ/(1-λ) × ΔlnW[i]                                   │
│  │   │   │                                                                      │
│  │   │   ELSE (standard SSI):                                                  │
│  │   │   │   Store old values for acceleration                                 │
│  │   │   │   Calculate fugacity coefficients: clonedSystem.init(1,1)           │
│  │   │   │   Update:                                                           │
│  │   │   │      lnW[i] = d[i] - ln(φ[i])                                       │
│  │   │   │      W[j][i] = exp(lnW[i])                                          │
│  │   │   │   err += |lnW[i] - lnW_old[i]|                                      │
│  │   │   │                                                                      │
│  │   │   IF err > errOld after 2 iters:                                        │
│  │   │      useaccsubst = false  (disable acceleration)                        │
│  │   │                                                                          │
│  │   ELSE (iter > 150 - Newton phase):                                         │
│  │   │   clonedSystem.init(3,1)  [compute fugacity derivatives]                │
│  │   │   α[i] = 2√(W[j][i])                                                    │
│  │   │                                                                          │
│  │   │   Build objective function F and Jacobian J using raw EJML               │
│  │   │   (DMatrixRMaj, pre-allocated outside loop):                            │
│  │   │      F[i] = √W[i] × (lnW[i] + ln(φ[i]) - d[i])                         │
│  │   │      J[i,k] = δ[i,k] + √(W[i]×W[k]) × ∂ln(φ[i])/∂n[k]                  │
│  │   │                                                                          │
│  │   │   Solve Newton step via CommonOps_DDRM.solve():                         │
│  │   │      Δα = -(I + J)⁻¹ × F                                               │
│  │   │      (with regularization: add 0.1 to diagonal if singular)             │
│  │   │                                                                          │
│  │   │   Update:                                                               │
│  │   │      α_new = α + Δα                                                     │
│  │   │      W[j][i] = (α_new/2)²                                              │
│  │   │      lnW[i] = ln(W[j][i])                                               │
│  │   │                                                                          │
│  │   Normalize and update trial phase composition:                             │
│  │      sumw = Σ exp(lnW[i])                                                   │
│  │      x[i] = exp(lnW[i]) / sumw                                              │
│  │                                                                              │
│  WHILE (|err| > 1e-9 OR err > errOld) AND iter < 200                           │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ CONVERGENCE CHECK AND tm CALCULATION                                            │
├─────────────────────────────────────────────────────────────────────────────────┤
│  Calculate tangent plane distance:                                              │
│     tm[j] = 1 - Σ exp(lnW[i])                                                  │
│                                                                                 │
│  Check for trivial solution:                                                    │
│     trivialCheck0 = Σ |w[i] - x_phase0[i]|                                     │
│     trivialCheck1 = Σ |w[i] - x_phase1[i]|                                     │
│     IF trivialCheck0 < 1e-4 OR trivialCheck1 < 1e-4:                           │
│        tm[j] = 10.0  (mark as stable - trivial solution)                       │
│                                                                                 │
│  IF tm[j] < -1e-8:                                                             │
│     → UNSTABLE! Break loop, proceed to phase addition                          │
└─────────────────────────────────────────────────────────────────────────────────┘
   ║                                                                              ║
   ║  END FOR EACH COMPONENT                                                      ║
   ╚══════════════════════════════════════════════════════════════════════════════╝
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ PHASE ADDITION (if instability found)                                          │
├─────────────────────────────────────────────────────────────────────────────────┤
│  FOR k = Nc-1 down to 0:                                                       │
│     IF tm[k] < -1e-8 AND NOT NaN:                                              │
│        • system.addPhase()                                                      │
│        • Set new phase composition = x[k][i] (from stationary point)           │
│        • Normalize new phase                                                    │
│        • multiPhaseTest = true                                                  │
│        • Set initial β = z[destabilizing_component]                            │
│        • system.init(1)                                                         │
│        • system.normalizeBeta()                                                 │
│        → RETURN (exit stability analysis)                                       │
│                                                                                 │
│  IF no instability found:                                                       │
│     → system.normalizeBeta()                                                    │
│     → RETURN (system is stable)                                                 │
└─────────────────────────────────────────────────────────────────────────────────┘
```

#### Stability Analysis Key Parameters

| Parameter | Value | Description |
|-----------|-------|-------------|
| `maxsucssubiter` | 150 | Maximum SSI iterations before Newton |
| `maxiter` | 200 | Absolute maximum iterations |
| Wilson K trial max iter | 50 | Max iterations for K-based trial phases |
| Wilson K early exit | 0.01 | max\|ln(K)\| threshold for supercritical skip |
| DEM interval (K trials) | 7 | Apply Wegstein acceleration every 7th iter |
| DEM interval (pure-comp) | 5 | Apply DEM acceleration every 5th iter |
| Convergence tolerance | 1e-9 | Error threshold for lnW convergence |
| Instability threshold | -1e-8 | tm value indicating phase split |
| Trivial solution threshold | 1e-4 | Composition difference to detect trivial |

### 3.0.2 Multiphase Stability Analysis Additional Details

The multiphase stability analysis in NeqSim is more sophisticated than the basic two-phase version. It systematically tests multiple trial phase compositions to ensure no additional phases can form.

#### 3.0.2.1 Trial Phase Selection Strategy

The stability analysis proceeds in two stages. First, **Wilson K-based trial phases** are tested (liquid-like $z/K$ and vapor-like $K \cdot z$) — these are fast and catch most VLE instabilities. If both K-based trials are stable, the algorithm falls through to **pure-component trial phases** which test for polarity-driven LLE and other unusual splits.

**Stage 1: Wilson K-based trials** (see Section 3.0.1 flowchart for details):

1. Compute Wilson K-values for all valid components
2. If all $|\ln K_i| < 0.01$ (near-critical), return immediately — system is trivially stable
3. Test liquid-like trial ($W_i = z_i / K_i$): enriches heavy components
4. Test vapor-like trial ($W_i = K_i \cdot z_i$): enriches volatile components
5. If either trial shows instability ($\text{tm} < -10^{-8}$), add phase and return

These Wilson trials are part of ordinary `setMultiPhaseCheck(true)` as well as explicit enhanced
multiphase checking. A negative tangent-plane distance identifies a missing phase composition, but
does not determine that phase's equilibrium amount. Direct GERG-2008 trials therefore start at the
ordinary beta solver's regularization scale (normally `1e-3`, and never larger than the dominant
component's overall fraction). This keeps a new GERG trial incipient when the ordinary flash has
already found a closed vapour/liquid split, so the trial cannot displace that split before the beta
solver establishes a material phase. Other model families retain their qualified composition-based
seed because a global incipient seed changes established UMR-PRU and reservoir-fluid phase
selection. The existing phase-fraction and fugacity-equilibrium solve still grows or removes every
admitted phase.

**Stage 2: Pure-component trials** (fallback for cases K-based trials miss):

1. **Pure component initialization**: For each component $j$, create a trial phase with:
   $$w_i^{(0)} = \begin{cases} 1.0 & \text{if } i = j \\ 10^{-12} & \text{if } i \neq j \end{cases}$$

2. **Hydrocarbon optimization**: To reduce computational cost, only two hydrocarbon components are tested:
   - The **heaviest hydrocarbon** (highest molar mass)
   - The **lightest hydrocarbon** (lowest molar mass)

   This captures both potential liquid-liquid separation (heavy components) and vapor formation (light components).

3. **Non-hydrocarbon components**: All non-hydrocarbon components (water, CO₂, H₂S, etc.) are tested individually.

4. **Ion exclusion**: Components with ionic charge are excluded from stability testing since they cannot exist in separate non-aqueous phases.

```java
// From TPmultiflash.java - component selection logic
for (int j = system.getPhase(0).getNumberOfComponents() - 1; j >= 0; j--) {
    // Skip negligible components
    if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getx() < 1e-100)
        continue;
    // Skip ions
    if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getIonicCharge() != 0)
        continue;
    // For hydrocarbons, only test heaviest and lightest
    if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).isHydrocarbon()
        && j != hydrocarbonTestCompNumb && j != lightTestCompNumb)
        continue;

    // Perform stability test for this component...
}
```

#### 3.0.2.2 Reference Phase Chemical Potential

The reference chemical potential $d_i$ is computed from the current phase (typically the phase with lowest Gibbs energy):

$$d_i = \ln x_i^{\text{ref}} + \ln \phi_i^{\text{ref}}$$

Where superscript "ref" denotes the reference phase. This is computed once before the iteration loop:

```java
for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
    if (system.getPhase(0).getComponent(k).getx() > 1e-100) {
        d[k] = Math.log(system.getPhase(0).getComponent(k).getx())
             + system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
    }
}
```

#### 3.0.2.3 Successive Substitution with Normalization

The multiphase stability analysis maintains both unnormalized ($W_i$) and normalized ($w_i$) compositions:

**Iteration update:**
$$\ln W_i^{(n+1)} = d_i - \ln \phi_i(\mathbf{w}^{(n)})$$

**Normalization for fugacity calculation:**
$$w_i = \frac{W_i}{\sum_j W_j}$$

This is important because fugacity coefficients must be evaluated at normalized compositions, but the TPD criterion uses the unnormalized $W_i$ values.

```java
// Compute sum for normalization
sumw[j] = 0;
for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
    sumw[j] += safeExp(logWi[i]);
}

// Set normalized composition for fugacity calculation
for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
    clonedSystem.get(0).getPhase(1).getComponent(i).setx(safeExp(logWi[i]) / sumw[j]);
}
```

#### 3.0.2.4 Convergence Acceleration (DEM)

Every 5 iterations in pure-component trials (every 7 in Wilson K trials), the Dominant Eigenvalue Method accelerates convergence:

$$\lambda = \frac{\sum_i (\Delta \ln W_i^{(n)}) \cdot (\Delta \ln W_i^{(n-1)})}{\sum_i (\Delta \ln W_i^{(n-1)})^2}$$

$$\ln W_i^{\text{acc}} = \ln W_i^{(n)} + \frac{\lambda}{1 - \lambda} \Delta \ln W_i^{(n)}$$

Acceleration is only applied when $0 < \lambda < 1$ (convergent regime) and $\sum (\Delta \ln W^{(n-1)})^2 > 10^{-20}$. It is disabled entirely if the error increases (indicating divergence):
```java
if (iter > 2 && err > errOld) {
    useaccsubst = false;
}
```

#### 3.0.2.5 Second-Order Newton Method (Optional)

After 150 successive substitution iterations, NeqSim switches to a second-order Newton method using the substitution $\alpha_i = 2\sqrt{W_i}$:

**Objective function:**
$$F_i = \sqrt{W_i} \left[ \ln W_i + \ln \phi_i(\mathbf{w}) - d_i \right]$$

**Jacobian with fugacity derivatives:**
$$\frac{\partial F_i}{\partial \alpha_k} = \delta_{ik} + \sqrt{W_i W_k} \cdot \frac{\partial \ln \phi_i}{\partial n_k}$$

**Newton update:**
$$\boldsymbol{\alpha}^{(n+1)} = \boldsymbol{\alpha}^{(n)} - \mathbf{J}^{-1} \mathbf{F}$$

The implementation uses **raw EJML** (`DMatrixRMaj`) matrices pre-allocated outside the iteration loop to avoid GC pressure. The system is solved via `CommonOps_DDRM.solve()`:

```java
// Pre-allocate Newton matrices outside the iteration loop
DMatrixRMaj newtonF = new DMatrixRMaj(nc, 1);
DMatrixRMaj newtonJ = new DMatrixRMaj(nc, nc);
DMatrixRMaj newtonDx = new DMatrixRMaj(nc, 1);

// Solve J·dx = F
boolean solved = CommonOps_DDRM.solve(newtonJ, newtonF, newtonDx);
if (!solved) {
    // Regularize: add 0.1 to diagonal and retry
    for (int i = 0; i < nc; i++) {
        newtonJ.add(i, i, 0.1);
    }
    solved = CommonOps_DDRM.solve(newtonJ, newtonF, newtonDx);
}
```

#### 3.0.2.6 Trivial Solution Detection

After convergence, the algorithm checks if the solution is trivial (identical to an existing phase):

$$\text{trivialCheck}_k = \sum_i |w_i - x_i^{(k)}|$$

If $\text{trivialCheck}_k < 10^{-4}$ for any existing phase $k$, the stationary point is rejected:

```java
double xTrivialCheck0 = 0.0;
double xTrivialCheck1 = 0.0;

for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
    xTrivialCheck0 += Math.abs(x[j][i] - system.getPhase(0).getComponent(i).getx());
    xTrivialCheck1 += Math.abs(x[j][i] - system.getPhase(1).getComponent(i).getx());
}

if (Math.abs(xTrivialCheck0) < 1e-4 || Math.abs(xTrivialCheck1) < 1e-4) {
    tm[j] = 10.0;  // Mark as stable (trivial solution)
}
```

#### 3.0.2.7 Phase Addition from Unstable Stationary Point

When an unstable stationary point is found ($\text{tm} < -10^{-8}$):

1. **Add new phase** to the system
2. **Set composition** from the converged stationary point
3. **Set initial phase fraction** proportional to the destabilizing component's feed fraction
4. **Normalize** phase fractions

```java
if (tm[k] < -1e-8 && !(Double.isNaN(tm[k]))) {
    system.addPhase();
    unstabcomp = k;

    // Set composition from stationary point
    for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
        system.getPhase(system.getNumberOfPhases() - 1).getComponent(i).setx(x[k][i]);
    }
    system.getPhases()[system.getNumberOfPhases() - 1].normalize();

    // Set initial phase fraction
    multiPhaseTest = true;
    system.setBeta(system.getNumberOfPhases() - 1,
                   system.getPhase(0).getComponent(unstabcomp).getz());
    system.init(1);
    system.normalizeBeta();
    return;  // Exit stability analysis, proceed to phase split
}
```

#### 3.0.2.8 Multiple Stability Analysis Variants

NeqSim implements three stability analysis methods in `TPmultiflash`:

| Method | Description | Use Case |
|--------|-------------|----------|
| `stabilityAnalysis()` | Wilson K trials + pure-component trials, single clone | Primary method — called first |
| `stabilityAnalysisEnhanced()` | Wilson K + LLE polarity trials, tests all phases | After standard fails; also post-flash 3-phase check |
| `stabilityAnalysis3()` | Re-run after phase removal | Post-processing verification |

The main `run()` method orchestrates these:
```java
if (doStabilityAnalysis) {
    stabilityAnalysis();  // Primary: K trials + pure-component trials
    // If enhanced enabled and standard didn't find additional phases
    if (system.doEnhancedMultiPhaseCheck() && !multiPhaseTest
        && system.getNumberOfPhases() < 3) {
        stabilityAnalysisEnhanced();  // Extended: K + LLE polarity trials
    }
}

// ... phase equilibrium calculation ...

// Post-flash: check for third phase (e.g., VLLE)
if (system.doMultiPhaseCheck() && system.getNumberOfPhases() >= 2
    && system.getNumberOfPhases() < 3 && !postFlashStabilityChecked) {
    postFlashStabilityChecked = true;
    stabilityAnalysisEnhanced();
    if (newPhaseFound) run();  // Recursive call
}

// After phase removal: verify stability
if (hasRemovedPhase && !secondTime) {
    secondTime = true;
    stabilityAnalysis3();
    run();  // Recursive call
}
```

### 3.0.3 Enhanced Stability Analysis

When `system.setEnhancedMultiPhaseCheck(true)` is enabled, an additional stability analysis is performed using Wilson K-value based initialization. This is particularly useful for detecting liquid-liquid equilibria in complex mixtures such as sour gas systems (methane/CO₂/H₂S).

#### Motivation

The standard stability analysis may fail to detect additional phases in certain systems because:

1. **Pure component initialization** may not provide good starting points for LLE
2. **Wilson K-values** are vapor-pressure based and work well for VLE but not LLE
3. Some systems require testing both **vapor-like** and **liquid-like** trial phases
4. **Polarity-driven LLE** requires different initialization strategies

#### Enhanced Algorithm

The enhanced stability analysis (`stabilityAnalysisEnhanced()`) addresses these limitations:

```
╔═══════════════════════════════════════════════════════════════════════════════╗
║                stabilityAnalysisEnhanced() ALGORITHM FLOW                      ║
╚═══════════════════════════════════════════════════════════════════════════════╝

┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 1: WILSON K-VALUE CALCULATION                                              │
├─────────────────────────────────────────────────────────────────────────────────┤
│  FOR each valid component i (z > 1e-100, not ionic):                           │
│     K[i] = (Pc[i] / P) × exp[5.373 × (1 + ω[i]) × (1 - Tc[i]/T)]              │
│     log(K[i]) = ln(K[i])                                                        │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 2: PRE-CALCULATE REFERENCE FUGACITIES                                      │
├─────────────────────────────────────────────────────────────────────────────────┤
│  FOR each existing phase p = 0 to numPhases-1:                                 │
│     FOR each component k:                                                       │
│        d_ref[p][k] = ln(x[p][k]) + ln(φ[p][k])                                 │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
   ╔═════════════════════════════════════════════════════════════════════════════╗
   ║  FOR EACH EXISTING PHASE AS REFERENCE (p = 0 to numPhases-1):               ║
   ╠═════════════════════════════════════════════════════════════════════════════╣
   ║  FOR EACH TRIAL TYPE (vapor-like, liquid-like, LLE):                        ║
   ╚═════════════════════════════════════════════════════════════════════════════╝
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 3: TRIAL PHASE INITIALIZATION                                              │
├─────────────────────────────────────────────────────────────────────────────────┤
│  trialType = 1:  VAPOR-LIKE (VLE gas detection)                                │
│     W[i] = exp(ln(K[i]))  → volatile components enriched                       │
│                                                                                 │
│  trialType = -1: LIQUID-LIKE (VLE liquid detection)                            │
│     W[i] = exp(-ln(K[i])) = 1/K[i]  → heavy components enriched               │
│                                                                                 │
│  trialType = 0:  LLE TRIAL (polarity-based perturbation)                       │
│     perturbFactor = 2.0 if ω[i] > 0.15 (polar), else 0.5 (non-polar)          │
│     W[i] = z[i] × perturbFactor                                                │
│                                                                                 │
│  Note: LLE uses acentric factor as polarity proxy since Wilson K-values       │
│  are derived from vapor pressure and don't capture activity coefficient-       │
│  driven liquid-liquid splits.                                                   │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 4: SSI LOOP WITH WEGSTEIN ACCELERATION                                     │
├─────────────────────────────────────────────────────────────────────────────────┤
│  FOR iter = 1 to maxIter (300):                                                │
│     Calculate fugacity coefficients at normalized w[i]                         │
│     Update: ln(W[i]) = d_ref[p] - ln(φ[i])                                     │
│                                                                                 │
│     IF iter % 5 == 0 AND iter > 5 (Wegstein acceleration):                     │
│        λ = Σ(Δln(W)^n × Δln(W)^n-1) / Σ(Δln(W)^n-1)²                          │
│        λ = clamp(λ, -0.5, 0.9)                                                 │
│        ln(W[i]) += λ/(1-λ) × Δln(W[i])                                         │
│                                                                                 │
│     Check convergence: err = Σ|ln(W[i])^n - ln(W[i])^n-1|                      │
│     IF err < 1e-10: BREAK                                                       │
└─────────────────────────────────────────────────────────────────────────────────┘
                                        ↓
┌─────────────────────────────────────────────────────────────────────────────────┐
│ STEP 5: STABILITY CHECK AND PHASE ADDITION                                      │
├─────────────────────────────────────────────────────────────────────────────────┤
│  tm = 1 - Σ W[i]                                                               │
│                                                                                 │
│  Check for trivial solution (composition too close to existing phase)          │
│                                                                                 │
│  IF tm < -1e-8 AND NOT trivial:                                                │
│     → Add new phase with composition w[i] = W[i]/ΣW[j]                         │
│     → multiPhaseTest = true                                                     │
│     → RETURN                                                                    │
└─────────────────────────────────────────────────────────────────────────────────┘
```

#### Key Differences from Standard Stability Analysis

| Feature | Standard Analysis | Enhanced Analysis |
|---------|-------------------|-------------------|
| Stage 1 | Wilson K trials (liquid-like z/K, vapor-like K·z) | Wilson K-values (same) |
| Stage 2 initial guess | Pure component | Vapor-like, Liquid-like, LLE trial types |
| Reference phase | Phase 0 only | All existing phases |
| LLE detection | Component-based (pure comp) | Polarity perturbation (acentric factor) |
| K-trial acceleration | Wegstein every 7 iterations | Wegstein every 5 iterations |
| Pure-comp DEM | Every 5 iterations | N/A (no pure-comp fallback) |
| Hydrocarbon filtering | Yes (only heaviest/lightest) | No (all components tested) |

#### When to Enable Enhanced Stability Analysis

Enable `setEnhancedMultiPhaseCheck(true)` for:

- **Sour gas systems**: Methane/CO₂/H₂S mixtures at low temperatures
- **CO₂ systems**: CO₂ injection, sequestration, EOR applications
- **Near-critical systems**: Where standard analysis may miss phase splits
- **LLE detection**: Systems with polar/non-polar liquid-liquid equilibria

**Example usage:**
```java
SystemInterface fluid = new SystemPrEos(210.0, 55.0);  // Low T, moderate P
fluid.addComponent("methane", 49.88);
fluid.addComponent("CO2", 9.87);
fluid.addComponent("H2S", 40.22);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);
fluid.setEnhancedMultiPhaseCheck(true);  // Enable enhanced detection

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
// May find vapor + CO2-rich liquid + H2S-rich liquid
```

**Note:** Enhanced stability analysis adds computational overhead. For simple VLE systems, the standard analysis is sufficient and more efficient.

### 3.1 Multiphase Equilibrium Formulation

For systems with $N_p$ phases, the equilibrium conditions become:

$$f_i^{(1)} = f_i^{(2)} = \cdots = f_i^{(N_p)} \quad \text{for } i = 1, \ldots, N_c$$

**Material Balance:**

$$z_i = \sum_{k=1}^{N_p} \beta_k x_i^{(k)}$$

With the constraint:

$$\sum_{k=1}^{N_p} \beta_k = 1$$

### 3.2 Q-Function Minimization

Michelsen (1982) introduced the **Q-function** for multiphase flash:

$$Q = \sum_{k=1}^{N_p} \beta_k - \sum_{i=1}^{N_c} z_i \ln E_i$$

Where:
$$E_i = \sum_{k=1}^{N_p} \frac{\beta_k}{\phi_i^{(k)}}$$

**Gradient:**
$$\frac{\partial Q}{\partial \beta_k} = 1 - \sum_{i=1}^{N_c} \frac{z_i}{E_i \phi_i^{(k)}}$$

**Hessian:**
$$\frac{\partial^2 Q}{\partial \beta_k \partial \beta_l} = \sum_{i=1}^{N_c} \frac{z_i}{E_i^2 \phi_i^{(k)} \phi_i^{(l)}}$$

**Newton Update:**

$$\boldsymbol{\beta}^{(n+1)} = \boldsymbol{\beta}^{(n)} - \mathbf{H}^{-1} \nabla Q$$

**Phase Compositions:**

$$x_i^{(k)} = \frac{z_i}{E_i \phi_i^{(k)}}$$

**NeqSim Implementation:**

The `solveBeta()` method uses pre-allocated **EJML** matrices (`DMatrixRMaj`) for efficient Newton steps on the Q-function. The Hessian includes a small diagonal regularization ($10^{-3}$) for numerical stability:

```java
// From TPmultiflash.java - solveBeta()
public double solveBeta() {
    int numPhases = system.getNumberOfPhases();

    // Pre-allocate EJML matrices (reused across iterations)
    DMatrixRMaj gradVec = new DMatrixRMaj(numPhases, 1);
    DMatrixRMaj hessianMat = new DMatrixRMaj(numPhases, numPhases);
    DMatrixRMaj stepVec = new DMatrixRMaj(numPhases, 1);

    double err = 1.0;
    int iter = 1;
    do {
        iter++;
        calcQ();  // Fills dQdbeta and Qmatrix

        // Fill EJML matrices from calcQ results
        for (int k = 0; k < numPhases; k++) {
            gradVec.set(k, 0, dQdbeta[k][0]);
            for (int j = 0; j < numPhases; j++) {
                hessianMat.set(k, j, Qmatrix[k][j]);
            }
        }

        // Solve H·step = grad via raw EJML
        CommonOps_DDRM.solve(hessianMat, gradVec, stepVec);

        double damping = iter / (iter + 3.0);
        for (int k = 0; k < numPhases; k++) {
            double currBeta = betaArr[k] - damping * stepVec.get(k, 0);
            // ... clamp to [βmin, 1-βmin] ...
        }
        system.normalizeBeta();
        calcE();
        setXY();
        system.init(1);
        err = NormOps_DDRM.normF(stepVec);
    } while ((err > 1e-12 && iter < 50) || iter < 3);
    return err;
}
```

### 3.3 Phase Addition and Removal

**Phase Addition:**

When stability analysis indicates an unstable phase (tm < 0):
1. A new phase is added to the system
2. Initial composition is taken from the unstable stationary point
3. Initial phase fraction is set to a small value (~0.001)

**Phase Removal:**

Phases with negligible fractions ($\beta_k < \beta_{\min}$) are removed:

```java
// From TPmultiflash.java - run()
for (int i = 0; i < system.getNumberOfPhases(); i++) {
    if (system.getBeta(i) < 1.1 * phaseFractionMinimumLimit) {
        system.removePhaseKeepTotalComposition(i);
    }
}
```

**Trivial Solution Detection:**

Phases with nearly identical densities are merged:

```java
if (Math.abs(system.getPhase(i).getDensity() - system.getPhase(j).getDensity()) < 1.1e-5) {
    system.removePhaseKeepTotalComposition(j);
}
```

**Fresh-feed duplicate cleanup:**

The final direct-`TPmultiflash` guard is separate from the density and trace-phase cleanup
above. It runs only for a neutral two-slot result whose slots have the same OIL, GAS, or
AQUEOUS phase type. Both molar volumes must be finite and positive and agree within a relative
`1e-12`; every component mole fraction must be finite, match the other slot exactly, and
match its overall feed fraction within `1e-12 * x`. Chemical systems, ionic systems,
solid-check paths, and multiphase-wax paths are excluded. A matching duplicate is collapsed to
one phase, `beta` is restored to `1.0`, and the survivor is reinitialized from the conserved
feed. Because a physical GAS/OIL split has different phase types, this guard retains it.

Public callers should continue through `ThermodynamicOperations.TPflash()` and use
`setMultiPhaseCheck(true)` when extra phases are required. Direct
`new TPmultiflash(system).run()` use assumes initialized active phases and refines that
supplied phase map; its stability analysis does not by itself finalize a public flash result.

### 3.4 Complete Multiphase Flash Workflow

The complete workflow in `TPmultiflash.run()` is:

```
┌─────────────────────────────────────────────────────────────┐
│  1. PREPROCESSING                                           │
│     - For systems with ions (hasIons()): remove ions        │
│     - Store ionic compositions for later restoration        │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  2. STABILITY ANALYSIS                                      │
│     a. stabilityAnalysis() — K trials + pure-comp trials    │
│     b. If enhanced enabled and no phase found:              │
│        stabilityAnalysisEnhanced() — K + LLE trials         │
│     - If tm < -1e-8: add phase, multiPhaseTest=true         │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  3. ADDITIONAL PHASE SEEDING (if stability didn't add)      │
│     - seedAdditionalPhaseFromFeed(): gas phase seeding      │
│     - seedHydrocarbonLiquidFromFeed(): oil phase seeding    │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  4. ION RESTORATION (systems with ions)                     │
│     - Restore ions to aqueous phase(s) only                 │
│     - Set ion x = 1e-50 in non-aqueous phases               │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  5. CHEMICAL EQUILIBRIUM (if applicable)                    │
│     - Solve chemical equilibrium in aqueous phase           │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  6. PHASE SPLIT CALCULATION (if multiPhaseTest = true)      │
│     - Q-function minimization with damped Newton (EJML)     │
│     - fugCoeffCache avoids repeated virtual dispatch        │
│     - Nested iteration with chemical equilibrium            │
│     - Continue until convergence                            │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  6b. POST-FLASH STABILITY CHECK (three-phase detection)     │
│     - IF multiPhaseCheck AND 2 ≤ phases < 3:                │
│       run stabilityAnalysisEnhanced() for third phase       │
│     - If new phase found: recursive run()                   │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  7. AQUEOUS PHASE SEEDING (if water present but no aq)      │
│     - Add aqueous phase seeded with water                   │
│     - Re-run phase split if phase added                     │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  8. PHASE CLEANUP                                           │
│     - Remove phases with β < βmin                           │
│     - Detect and merge trivial solutions (same density)     │
│     - ensureSingleAqueousPhase() for systems with ions      │
└─────────────────────────────────────────────────────────────┘
                              ↓
┌─────────────────────────────────────────────────────────────┐
│  9. POST-REMOVAL STABILITY CHECK                            │
│     - If phase removed: run stabilityAnalysis3()            │
│     - Recursive call to run() if new phase found            │
└─────────────────────────────────────────────────────────────┘
```

### 3.5 Phase Seeding and Restart Strategies

Beyond stability analysis, NeqSim uses heuristic phase seeding and guarded restarts to improve convergence:

An aqueous trial added after the multiphase beta loop undergoes a bounded solve
before phase cleanup. The solve can remove the trial when water remains
undersaturated, so a water-bearing feed does not necessarily have an aqueous
product phase.

#### 3.5.1 Water-rich Hydrocarbon Vapour Appearance

A neutral OIL+AQUEOUS endpoint can still be unstable to a hydrocarbon vapour phase when water dominates the overall
composition. The ordinary stability trials use that overall composition, so dilution can hide the vapour stationary
point even though the water-free hydrocarbon sub-mixture remains between its bubble and dew points.

The fallback first applies a cheap Rachford-Rice bracketing screen to the normalized, ion-free volatile
sub-composition. With Wilson K-values, both

$$\sum_i \hat z_i K_i > 1 + 10^{-3}$$

and

$$\sum_i \frac{\hat z_i}{K_i} > 1 + 10^{-3}$$

must hold. The screen is considered only when multiphase checking is enabled, the converged endpoint has exactly OIL
and AQUEOUS phases but no GAS phase, the system is non-reactive, and at least `1e-6` of the overall feed is represented
by volatile screening components.

Directly appending a gas phase is not used because `SystemInterface.addPhase()` can expose a stale phase slot whose
requested type need not survive initialization. Instead, the algorithm snapshots the converged endpoint, clones it,
resets the clone to a fresh two-phase GAS/liquid estimate, calls `init(0)` and `init(1)`, and runs one nested
`TPmultiflash`. The snapshot retains both logical phase roles and their physical phase-array slots. A thread-local guard
and a per-operation one-shot flag prevent reciprocal recursion.

The recovered vapour can occupy a storage slot that still carries a liquid label. When the trial has gained a phase but
holds no GAS phase, its phases are therefore ordered by density and initialized again before the checks below.

The trial replaces the retained endpoint only if it preserves every original phase role, adds GAS, stays within the
configured phase-count limit, and lowers extensive Gibbs energy. An exception, missing phase, non-improving Gibbs
energy, or rejected trial leaves the snapshot in place; beta, phase compositions, K-values, and initialized properties
are restored on their original physical phase-array slots. If phase shifting is disabled, the restart is skipped because
the trial cannot reliably adopt or restore phase roles. Thus the Wilson screen triggers an equilibrium calculation but
does not itself decide phase stability.

```java
if (oilAndAqueousWithoutGas && neutral && wilsonSubmixtureBracketsTwoPhases) {
    if (!system.allowPhaseShift()) {
        return;
    }
    PhaseSplitSnapshot retained = snapshot(system);
    SystemInterface trial = freshGasLiquidEstimate(system);
    new TPmultiflash(trial, solidCheck).run();

    if (retainsOriginalPhaseRoles(trial)
            && trial.hasPhaseType(PhaseType.GAS)
            && trial.getGibbsEnergy() < retainedGibbs) {
        restorePhaseSplit(snapshot(trial));
    } else {
        restorePhaseSplit(retained);
    }
}
```

#### 3.5.2 Aqueous Phase Seeding

When water is present but no aqueous phase exists:

The fallback aqueous seed is introduced after the main phase-fraction iteration.
Its initial beta of `1e-5` is a numerical guess, not an equilibrium phase amount.
Normalize the seed through its logical phase index and run the existing bounded
multiphase solve before phase cleanup. The per-operation seed guard prevents
repeated insertion if the aqueous phase is unstable and disappears during that
solve. Returning the unsolved seed can produce a finite entropy jump near water
dropout and make a correctly strict PS flash fail.

```java
if (waterZ > 1.0e-6 && !system.hasPhaseType(PhaseType.AQUEOUS)) {
    system.addPhase();
    system.setPhaseType(aquPhaseIndex, PhaseType.AQUEOUS);

    // Initialize with water-concentrated composition
    for (int comp = 0; comp < ncomp; comp++) {
        double x = 1.0e-16;
        if (comp == waterComponentIndex) {
            x = Math.max(waterZ, 1.0e-12);  // Concentrate water
        } else if (!isHydrocarbon(comp) && !isInert(comp)) {
            x = Math.min(z[comp] * 1.0e-2, 1.0e-8);  // Trace aqueous components
        }
        system.getPhase(aquPhaseIndex).getComponent(comp).setx(x);
    }
    system.setBeta(aquPhaseIndex, 1e-5);
}
```

#### 3.5.3 Oil Trial Beside a Small Aqueous Phase

When the stability analysis finds gas and water, and the feed has enough C4 and heavier
hydrocarbons, `seedHydrocarbonLiquidFromFeed()` adds an oil trial as a third phase. This trial is
a guess. Just below the water dew point the aqueous phase holds only some `1e-5` of the fluid. If
no oil exists there, the Newton step for the oil fraction ends below zero and is clipped. The
aqueous step was calculated together with it, so the aqueous fraction is clipped too, or stalls at
a value that does not close the material balance.

`TPmultiflash` therefore keeps the split from before the oil trial. When the solve stalls and the
oil trial is empty, `recoverSplitBeforeOilTrial()` solves the gas and aqueous split alone. It
accepts the result only if material balance and fugacities agree. The later search for a third
phase still runs. Without this step the aqueous phase was lost while the gas was still up to 0.4 %
supersaturated. The enthalpy then had a jump at the dew point, and a PH flash inside the jump
stopped with `PHflash did not converge`.

This applies to fluids without ions and chemical reactions. `TPflashTraceAqueousAtDewPointTest`
covers SRK, PR and CPA.

---

## 4. Electrolytes and Chemical Reactions

### 4.1 Chemical Equilibrium Coupling

For systems with chemical reactions (electrolytes, acid-base equilibria), the flash calculation must be coupled with chemical equilibrium. NeqSim solves this as a nested iteration:

**Outer Loop:** Phase equilibrium (flash)
**Inner Loop:** Chemical equilibrium within each phase

**Chemical Equilibrium Condition:**

For a reaction $\sum_i \nu_i A_i = 0$:

$$\sum_i \nu_i \mu_i = 0$$

Or equivalently:

$$\prod_i a_i^{\nu_i} = K_{eq}(T)$$

Where $a_i$ is the activity and $K_{eq}$ is the equilibrium constant.

**NeqSim Implementation:**

```java
// From TPflash.java - chemical equilibrium integration
if (system.isChemicalSystem()) {
    for (int phaseNum = 0; phaseNum < system.getNumberOfPhases(); phaseNum++) {
        if ("aqueous".equalsIgnoreCase(phaseType)) {
            system.getChemicalReactionOperations().solveChemEq(phaseNum, 0);
            system.getChemicalReactionOperations().solveChemEq(phaseNum, 1);
        }
    }
}
```

The chemical equilibrium solver uses:
- **Level 0:** Stoichiometric balance with linear programming initialization
- **Level 1:** Full Newton-Raphson with activity coefficient derivatives

### 4.2 Ion Handling in Stability Analysis

Ionic species present special challenges for stability analysis because they cannot exist in non-aqueous phases. NeqSim handles this by:

1. **Temporarily removing ions** before stability analysis. Note that `hasIons()` is used instead of `isChemicalSystem()` to catch ions even when no chemical reactions are defined:
   ```java
   boolean hasIons = system.hasIons();
   if (hasIons) {
       ionicZ = new double[system.getPhase(0).getNumberOfComponents()];
       for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
           if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
               || system.getPhase(0).getComponent(i).isIsIon()) {
               ionicZ[i] = system.getPhase(0).getComponent(i).getz();
               // Temporarily set to near-zero in all phases
               for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
                   system.getPhase(phase).getComponent(i).setz(1e-100);
               }
           }
       }
       system.init(1);
   }
   ```

2. **Running stability analysis** on the neutral system

3. **Restoring ions** to aqueous phases after phase configuration is determined:
   ```java
   if (hasIons && ionicZ != null) {
       for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
           if (system.getPhase(0).getComponent(i).getIonicCharge() != 0) {
               // Restore z values, put ions only in aqueous phase
               if (system.getPhase(phase).getType() == PhaseType.AQUEOUS) {
                   system.getPhase(phase).getComponent(i).setx(ionicZ[i]);
               } else {
                   system.getPhase(phase).getComponent(i).setx(1e-50);
               }
           }
       }
   }
   ```

4. **Refining a non-reactive two-phase GAS+AQUEOUS endpoint** after final phase selection. Ionic K-values are fixed to
   zero because ions are excluded from the gas phase. Molecular K-values remain the ratio of aqueous and gas fugacity
   coefficients. A safeguarded Rachford-Rice solve and successive-substitution update restore both component balance and
   molecular fugacity equality. The candidate is rejected and the original endpoint restored unless beta and phase
   compositions are bounded and normalized, component balance is below `1e-10`, molecular log-fugacity residuals are
   below `1e-8`, and Gibbs energy does not increase. Reactive, one-phase, OIL+AQUEOUS, and genuine three-phase endpoints
   retain their existing paths.

### 4.3 Aqueous Phase Management

For electrolyte systems, NeqSim ensures proper aqueous phase handling:

**Single Aqueous Phase Constraint:**

The system ensures only one aqueous phase exists, containing all ionic species:

```java
private void ensureSingleAqueousPhase() {
    if (!system.isChemicalSystem() || system.getNumberOfPhases() < 2) {
        return;
    }

    // Find phase with highest aqueous component content
    int bestAqueousPhase = -1;
    double maxAqueousContent = 0.0;

    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        double aqueousContent = 0.0;
        for (int comp = 0; comp < ncomp; comp++) {
            // Count water, glycols, alcohols, and ions
            if (isAqueousComponent(component)) {
                aqueousContent += component.getx();
            }
        }
        if (aqueousContent > maxAqueousContent) {
            maxAqueousContent = aqueousContent;
            bestAqueousPhase = phase;
        }
    }

    // Reclassify other phases as OIL
}
```

**Aqueous Phase Seeding:**

When water is present but no aqueous phase exists, a seed aqueous phase can be created:

```java
if (waterZ > 1.0e-6 && !system.hasPhaseType(PhaseType.AQUEOUS)) {
    system.addPhase();
    system.setPhaseType(aquPhaseIndex, PhaseType.AQUEOUS);
    // Initialize with water-rich composition
}
```

---

## 5. Performance Optimizations

The TP flash implementation includes several performance optimizations to reduce computational cost, particularly for multi-component systems.

### 5.1 Fugacity Coefficient Cache

The `calcE()` method populates a `fugCoeffCache` 2D array with fugacity coefficients for all phases and components. This avoids repeated virtual method dispatch on `getComponent(i).getFugacityCoefficient()` during the inner loops of `calcQ()` and `setXY()`:

```java
// Cache fugacity coefficients to avoid repeated virtual method dispatch
fugCoeffCache = new double[numPhases][numComp];
for (int k = 0; k < numPhases; k++) {
    for (int i = 0; i < numComp; i++) {
        fugCoeffCache[k][i] = system.getPhase(k).getComponent(i).getFugacityCoefficient();
    }
}
```

The cache is used in `setXY()` for phase composition updates and in `calcQ()` for gradient/Hessian computation.

### 5.2 EJML Matrix Operations

All matrix operations use the **EJML** (Efficient Java Matrix Library) with raw `DMatrixRMaj` types instead of the higher-level `SimpleMatrix` wrapper. Key uses:

| Operation | Method | EJML Call |
|-----------|--------|-----------|
| Q-function Newton step | `solveBeta()` | `CommonOps_DDRM.solve()` |
| Step norm computation | `solveBeta()` | `NormOps_DDRM.normF()` |
| Stability Newton step | `stabilityAnalysis()` | `CommonOps_DDRM.solve()` |

Matrices are pre-allocated outside iteration loops and reused to avoid GC pressure.

### 5.3 Wilson K Early Exit

Before running any trial phase iterations, the stability analysis computes Wilson K-values and checks if $\max|\ln K_i| < 0.01$. If all K-values are near unity, the system is near or above the critical point and the mixture is trivially stable — the expensive iterative analysis is skipped entirely.

### 5.4 Two-Stage Trial Strategy

The Wilson K-based trials (Stage 1) run with only 50 iterations and catch the majority of VLE instabilities. The more expensive pure-component trials (Stage 2, up to 200 iterations with potential Newton fallback) only execute when the K-based trials fail to find instability.

---

### 5.5 Wet-condensate aqueous-recovery cost

The final aqueous-recovery screen for issue #4451 evaluates only water's fugacity coefficient on a
single trial phase. It defers the incumbent Gibbs-energy evaluation, component-equilibrium residual
scan and three-phase solve until the exact EOS water-fugacity test indicates supersaturation.
Clearly undersaturated feeds usually need only one detached phase instead of a full system clone.
When condensation is likely, the screen reuses the eventual candidate clone to avoid an additional
phase copy. A conservative vapour-pressure predictor chooses this allocation strategy only; it
never decides phase stability, and unavailable predictor data retain the detached-phase route.

`TPflashWetCondensateAqueousRecoveryTest` checks that an undersaturated gas/oil endpoint needs no
full-system clone or Gibbs evaluation and retains the original phase split. Normalization, component
balance, fugacity equality and lower-Gibbs acceptance still qualify every recovered aqueous split.

The manual `TPflashWetCondensateRecoveryBenchmark` compares dry and undersaturated screens,
near-saturation and water-rich recovery, and the complete public TP flash. Run the same benchmark
in separate JVMs with the before and after production classes first on the classpath. It reports
median runtime and allocated bytes per operation, excludes fixture setup/restoration, checks the
expected phase count, and accepts warmup, iteration and round counts through the `benchmark.warmup`,
`benchmark.iterations` and `benchmark.rounds` system properties. Timing results are local
measurements, not CI thresholds or guaranteed speedups for other fluids and machines.

## 6. State-of-the-Art Comparison and Recommendations

### 6.1 Current Position

NeqSim uses the same core algorithm family as modern equation-of-state simulators: Michelsen tangent-plane-distance stability analysis, Rachford-Rice phase-fraction solution, successive substitution, accelerated substitution, and Newton refinement. The current implementation is therefore not an ad hoc flash calculation; it is a classical industrial thermodynamics workflow with several modern robustness upgrades.

Commercial process simulators do not publish all implementation details, but published state-of-the-art practice generally adds stronger global phase discovery, more formal fallback handling, continuation methods for phase-boundary tracing, and richer convergence diagnostics around the same theoretical foundation.

| Area | Current NeqSim implementation | State-of-the-art expectation |
|------|-------------------------------|------------------------------|
| Two-phase VLE | Wilson K, Rachford-Rice, SSI, DEM, Newton refinement | Same core sequence, typically with extensive fallback telemetry |
| Rachford-Rice | Nielsen 2023 reformulation with Michelsen 2001 option | Robust transformed formulations with bracketing safeguards |
| Stability analysis | Michelsen TPD, Wilson K trials, amplified K retry, pure-component trials | Systematic multi-start TPD minimization with traceable trial outcomes |
| Multiphase flash | Phase addition plus Q-function minimization and cleanup | Global phase-set search, phase deletion, and final global stability certification |
| Critical-region behavior | Amplified K trials and heuristic gates | Continuation, negative flash, and critical-region classifiers |
| Diagnostics | Mainly logging and final phase result | Structured flash report with iteration counts, seeds, TPD minima, and fallback reasons |

### 6.2 Strengths

- The ordinary VLE flash path follows the accepted Michelsen/Mollerup method and is suitable for normal process-simulation use.
- The `Nielsen2023` Rachford-Rice option improves numerical robustness near difficult beta limits.
- The Newton solver uses fugacity derivatives, matrix preallocation, diagonal regularization, and line-search damping, which are all aligned with mature simulator practice.
- Pure-component fallback trials improve LLE/VLLE detection where Wilson K-based trials can report positive TPD even though a liquid-liquid split exists.
- Explicit multiphase hydrocarbon flashes now retry a local lower-temperature seed before accepting an ambiguous single-phase endpoint, and keep the retry only if it gives a lower-Gibbs multiphase result.
- A cheap post-flash K-envelope gate skips that rescue for clearly single-phase hydrocarbon endpoints, preserving ordinary `setMultiPhaseCheck(true)` speed.
- Water-rich ordinary endpoints are not accepted from an aqueous phase label alone. An existing two-phase aqueous
  endpoint is sent to multiphase refinement when `max abs(Delta ln(f_i)) >= 1e-8` or its phase-recombined component
  balance has `max abs(Delta z_i) >= 1e-8`. A feasible candidate normally must lower Gibbs energy; when the reference
  is non-conservative and its Gibbs energy is therefore not comparable, the candidate must instead independently pass
  phase-fraction, composition-normalization, material-balance, fugacity, and distinct-composition checks. The 0.01
  water-feed gate still protects phase-search cost for valid endpoints. A trace-water GAS+OIL endpoint with a minor
  phase no larger than `0.01` and at least tenfold water enrichment in its hydrocarbon liquid uses the existing aqueous
  TPD trial on a clone. The resulting three-phase beta problem must lose exactly one numerical-floor phase or one
  composition-identical duplicate before the reduced two-phase active set is rebuilt and reconverged. It replaces the
  original only when phase fractions, normalization, material balance, fugacity equality, distinct compositions, and
  lower Gibbs energy all pass. Thus the enrichment and beta values gate cost; they do not decide stability. An
  already-active neutral aqueous split with a
  non-finite material residual or one above `1e-8` may use the bounded existing-phase beta repair below that threshold;
  this does not search for or create a phase. A trace-water GAS+OIL endpoint with a confirmed non-finite or at-least
  `1e-8` log-fugacity residual may run the existing guarded multiphase candidate and is replaced only by a strictly
  feasible lower-Gibbs result. That invalid-endpoint retry is restricted to an incipient secondary phase with
  `min(beta) <= 1e-4`, so established valid gas/oil splits avoid even the component residual scan unless they satisfy
  the separate aqueous-stability screen.
- An ordinary, neutral CPA endpoint containing substantial water can select the aqueous minimum before testing a
  competing hydrocarbon-liquid minimum. A one-phase AQUEOUS result therefore receives one cloned multiphase stability
  calculation only when water feed is at least `0.01`, `f_water / p_water_sat >= 0.8`, and at least `0.01` of the
  feed is hydrocarbon with `T_c > T + 80 K`. These are performance screens, not stability evidence. The candidate
  replaces the endpoint only when it contains exactly two distinct phases, has finite bounded and normalized phase
  fractions and compositions, closes component balance and interphase log-fugacity residuals below `1e-8`, and lowers
  Gibbs energy by more than `max(1e-8 J, 1e-12 abs(G))`. Stable polar aqueous endpoints without condensable
  hydrocarbons stay on the ordinary fast path. Chemical, ionic, solid, wax, and explicit-multiphase calculations are
  excluded.
- The same strict gate is reciprocal for a water-rich multiphase GAS+AQUEOUS endpoint. If its gas phase has a
  lower-Gibbs alternate cubic root, one ordinary candidate is evaluated from the unchanged feed. It replaces the
  multiphase endpoint only when it contains exactly one AQUEOUS and one cubic GAS/OIL/LIQUID phase, is independently
  feasible, and lowers extensive Gibbs energy beyond `max(1e-6 J, 1e-8 abs(G))`. Allowing the cubic phase identity to
  change prevents a stable liquid root from being rejected merely because the reference endpoint called the same
  phase GAS. The accepted ordinary calculation is repeated on the live system to rebuild the cubic/aqueous storage
  mapping; a recursion guard prevents fallback ping-pong. Genuine three-phase endpoints, chemical/electrolyte systems,
  solid/wax calculations, and dry systems do not run the additional flash.
- For a neutral non-CPA water-rich asymmetric feed, ordinary and explicit-multiphase calculations retain the cold
  pre-iteration state instead of relying on a clone of a final endpoint. A post-flash clone can preserve collapsed
  phase-storage and cubic-root history even after beta and compositions are reset, causing it to revisit a rejected
  stationary point while the unchanged cold feed reaches a feasible OIL+AQUEOUS equilibrium. If the explicit
  multiphase calculation collapses to one phase, water-bearing recovery consumes the cold state for one ordinary
  TP flash; the retained K-value clone fallback remains available for other eligible collapses. The cold seed is
  allocated only when water feed is at least `0.01` and the existing critical-temperature/composition screen identifies
  an asymmetric neutral mixture. Dry, CPA, chemical, ionic, solid, wax, and non-asymmetric water-bearing flashes remain
  on their existing initialization paths. Seed provenance does not relax acceptance: exactly two distinct phases,
  bounded and normalized beta/compositions, material balance and log-fugacity residuals below `1e-8`, and lower Gibbs
  energy are still required.
- Multiphase stability cleanup merges two same-type liquid phases when their maximum component-composition difference
  is below `1e-6` and they are either a supported CPA duplicate or the two hydrocarbon roots beside an aqueous phase in
  a neutral cubic-EOS three-phase trial. Their phase fractions are added before the redundant phase is removed, so the
  resulting two-phase endpoint retains material balance. The earlier density check applies the same composition
  criterion to duplicate oil roots beside neutral water, even when no vapour remains. Otherwise it could discard
  the larger oil inventory before the composition check. Compositionally distinct gas/oil/aqueous equilibria remain
  three phase.
- A water-rich ordinary two-phase endpoint that fails the strict equilibrium gate can retain useful phase-composition
  information even when its cold multiphase candidate collapses to one phase. After that cold candidate is rejected,
  the existing split seeds one fully initialized `TPmultiflash` calculation. A water-rich multiphase endpoint that
  collapsed to one hydrocarbon phase likewise tries the cold ordinary path, which can supply the same seed. That
  collapsed-multiphase route accepts only a candidate that restores an AQUEOUS phase, so it cannot turn a normal
  water-bearing liquid stream into a gas/oil split; ordinary gas appearance remains the responsibility of the existing
  stability path. Either route is accepted only as an exactly-two-phase, bounded, normalized, material-balanced,
  fugacity-balanced, distinct, lower-Gibbs result. Trying the cold candidate first preserves its gas/oil cubic-root
  classification when it already reaches the feasible equilibrium. Three-phase, unbalanced, higher-Gibbs, chemical,
  ionic, solid, and wax candidates remain unchanged. This is a correctness fallback for rejected endpoints; it adds
  solver work on the affected path and is not a performance optimization.
- A one-phase ordinary CPA endpoint containing trace water uses a cheap water-fugacity screen before the same aqueous
  TPD trial. The screen compares water fugacity in the current phase with pure-water vapor pressure and triggers at a
  ratio of `0.8`, conservatively below nominal saturation. This avoids a TPD calculation for clearly undersaturated
  states. The ratio is not evidence that a second phase is stable: only the converged TPD candidate may add a phase,
  and it must independently pass phase-fraction, normalization, material-balance, fugacity, distinct-composition, and
  lower-Gibbs checks. For an incipient CPA aqueous split, the Gibbs comparison uses
  `max(1e-8 J, 1e-12 abs(G))` so a valid small phase is not hidden by the broader endpoint-rescue tolerance.
- When the tangent-plane stability path has already accepted a homogeneous state, an unnormalized aqueous trial seed
  cannot replace it. The guard is deliberately structural: each active phase composition must be finite, bounded in
  `[0, 1]`, and normalized within `1e-8`. It does not impose a universal material-balance or fugacity threshold on
  normalized endpoints because specialized fluid and solid-phase models retain their existing convergence and
  refinement paths.
- A neutral, balanced two-phase aqueous state is preserved before multiphase phase-appearance trials. If a trial third
  phase is subsequently removed but its phase fractions leave the same surviving two-phase topology outside `1e-8`
  component material-balance or fugacity tolerances, the pre-trial state is restored. A GAS↔OIL root transition is
  retained for the later endpoint refinement instead of being overwritten by the saved topology. The recovery does not
  run another flash and is not considered for chemical, ionic, solid, wax, genuine three-phase, or already feasible
  endpoints.
- Ordinary neutral aqueous splits now compare both cubic roots of the non-aqueous phase at the converged composition. An alternate root is retained only when it lowers Gibbs energy and already satisfies `max abs(Delta ln(f_i)) < 1e-8`; no extra TPflash or multiphase stability calculation is run.
- Balanced neutral gas/oil endpoints whose terminal fugacity residual is between `1e-8` and `1e-5` receive at most
  eight additional SSI updates. This targets stale, near-converged K-values after root selection without adding work to
  already converged endpoints or attempting to rescue grossly invalid states. The original endpoint is restored unless
  phase identity, normalization, material balance, fugacity equality, and Gibbs energy all pass.
- Near a hydrocarbon critical boundary, the ordinary flash can converge the correct light and heavy compositions but
  retain an inconsistent cubic volume root. Inverted mean-molar-mass order still triggers the paired vapor/light and
  liquid/heavy root comparison. A normally ordered endpoint triggers only when its current
  `max abs(Delta ln(f_i)) >= 1e-8`; both cubic root seeds are then reinitialized on one cloned phase at a time while the
  other phase remains fixed. The lowest-Gibbs candidate is retained only when it restores
  `max abs(Delta ln(f_i)) < 1e-8`, and its root seed is stored separately from the unchanged public GAS/OIL phase label
  so later property initialization does not recreate the stale root. Phase fractions, compositions, and material
  balance remain unchanged. This is a post-convergence root selection, not an additional stability or TPflash solve.
- Converged supplementary near-critical stability trials accept reduced TPD below `-1e-6`, matching the residual and
  step convergence resolution of that SSI solve. This replaces the former `-1e-4` cutoff while rejecting negative
  values below the solver's numerical resolution. The standard stability decision retains its `-1e-8` limit, and the
  supplementary path still requires a non-trivial trial composition.
- Enhanced stability checks are gated to polar, associating, electrolyte, sour, or explicitly requested multiphase systems, limiting unnecessary hydrocarbon phase-map artifacts.

### 6.3 Recommended Improvements

| Priority | Recommendation | Status | Rationale |
|----------|----------------|--------|-----------|
| 1 | Do not treat a failed stability analysis as stable without a conservative fallback | Implemented for failed stability gates; partial TPD failures now keep the supplementary fallback path when usable TPD values exist | A failed TPD solve can hide a real phase split and create missing or isolated phase-map regions |
| 2 | Add structured flash diagnostics | Partially implemented with stability outcome, failure message, and recorded TPD values; a fuller object should add per-trial telemetry | Expose beta, SSI iterations, Newton iterations, trial seeds, TPD minima, fallback path, phase additions, and phase removals for tests and debugging |
| 3 | Add a rigorous phase-map mode | Not implemented | Use continuation or negative-flash style tracing for property maps where topological smoothness matters more than single-call speed |
| 4 | Add final global stability certification after `TPmultiflash` cleanup | Partially implemented for ambiguous hydrocarbon single-phase endpoints through a K-envelope gate, local lower-temperature seed, and lower-Gibbs acceptance check; full global certification is still not implemented | Re-run TPD against the final phase set to verify no additional stable phase remains |
| 5 | Keep pure-component LLE trials in the multiphase path | Implemented in the current multiphase stability path | Wilson-positive TPD trials do not rule out hydrocarbon LLE or polarity-driven liquid splits |
| 6 | Separate fast process flash from authoritative phase-map flash | Not implemented | Process simulation and phase-boundary generation have different robustness and performance needs |
| 7 | Update documentation whenever solver thresholds change | Implemented for the current TPflash thresholds | Algorithm descriptions should match the active values in `TPflash.java` and `TPmultiflash.java` |

### 6.4 Regression and Benchmark Coverage

Recommended regression coverage should include both numerical convergence and phase-map topology:

| Test category | Recommended cases | Acceptance signal |
|---------------|-------------------|-------------------|
| Ordinary TPflash speed | Natural-gas SRK/PR mixtures with and without `setMultiPhaseCheck(true)` | Median runtime does not regress outside a defined tolerance |
| Phase-map topology | Methane/n-heptane PR grid with hydrocarbon LLE region | No failed flash points and no isolated one-cell phase regions |
| Critical-region robustness | Rich gas near cricondenbar and cricondentherm | No false single-phase result when TPD finds instability |
| Polar/VLLE systems | Water, CO2, H2S, methanol, glycols, and CPA/electrolyte examples | Correct aqueous/oil/gas phase count and stable final split |
| CPA aqueous appearance | Ordinary and explicit-multiphase flashes above and below the water-fugacity screen, including aqueous fractions near `1e-6` | Same stable phase set, beta, phase compositions, properties, material balance, fugacity equality, and deterministic repeatability |
| Multiphase cleanup | Cases with small beta phases and duplicate aqueous candidates | Removed phases preserve total composition and final mass balance |
| Aqueous phase recovery | Water-rich feeds near a bubble point and wet gas-condensate feeds at different total rates | Recover a missing stable aqueous phase with component and fugacity closure. Check that phase-locked systems and undersaturated feeds retain their phase identities. |
| Documentation drift | Algorithm doc parameter table versus source constants | Stale thresholds are detected during review |

#### 6.4.1 Hydrogen-Rich Cubic-EOS Qualification

The hydrogen-rich binary regression uses five experimental vapor-liquid tie lines reported by Sagara, Arai, and
Saito [10]. Pressure is absolute and is converted from atmospheres to bar with `1 atm = 1.01325 bar`. No binary
interaction parameters were fitted: both SRK and PR use the classic mixing rule and the database parameters available
to a normal NeqSim calculation.

| System | Temperature (K) | Pressure (atm) | Experimental x(H2) | Experimental y(H2) | SRK x/y(H2) | PR x/y(H2) |
|--------|----------------:|---------------:|-------------------:|-------------------:|-------------:|------------:|
| H2 + methane | 123.15 | 20.0 | 0.01920 | 0.818 | 0.019225 / 0.849073 | 0.022707 / 0.842951 |
| H2 + methane | 143.05 | 40.2 | 0.04770 | 0.721 | 0.049051 / 0.725721 | 0.055217 / 0.717073 |
| H2 + methane | 173.65 | 59.9 | 0.07090 | 0.362 | 0.090427 / 0.349538 | 0.096174 / 0.339973 |
| H2 + ethane | 148.15 | 20.0 | 0.00618 | 0.986 | 0.006841 / 0.994840 | 0.008724 / 0.994161 |
| H2 + ethane | 173.15 | 40.0 | 0.01680 | 0.977 | 0.019465 / 0.981041 | 0.023502 / 0.979088 |

The experimental authors report temperature and pressure accuracies of `0.1 K` and `0.1 atm`, respectively, and
composition uncertainty normally within `0.01` mole fraction. The regression's `0.04` absolute composition envelope
is deliberately a separate model-qualification tolerance. The observed maximum absolute deviation is `0.031073` for
SRK and `0.025274` for PR; these values do not imply parameter fitting or universal hydrogen-mixture accuracy.

For each experimental tie line, the regression verifies the following:

- the overall composition halfway between the liquid and vapor endpoints returns GAS+OIL equilibrium;
- a liquid-side composition at half the experimental liquid endpoint and a vapor-side composition `0.05` above the
  experimental vapor endpoint (capped at `0.999`) return the adjacent one-phase states;
- ordinary and explicit-multiphase calculations agree within `1e-10` for beta and phase composition, `1e-8` for
  compressibility factor, and a relative `1e-8` extensive-Gibbs tolerance;
- phase fractions and compositions are finite, bounded, and normalized within `1e-12`, component material balance
  closes below `1e-10`, and two-phase log-fugacity residuals remain below `1e-8`; and
- poor phase-fraction initialization, an exact repeated flash, and a changed temperature-pressure-composition state
  recover the same equilibrium as a fresh calculation.

This is an evidence-level-1 literature qualification of phase topology and numerical consistency. It does not claim
that classic cubic EOS models reproduce every hydrogen-rich VLE dataset within experimental uncertainty.

For feeds with more than 1 mol% hydrogen, the pressure prefilter permits the
supplementary amplified-K stability trial below 50 bara. The trial still has to
pass the Wilson-sum, K-value spread, convergence, and non-trivial-composition
checks. Nonphysical states are rolled back.

At or above 50 bara, a neutral two-phase feed with more than 1 mol% hydrogen, at
least one hydrocarbon, no other active non-inert components, and a phase fraction
below `0.01` is eligible for one reciprocal ordinary/multiphase refinement.
The candidate must preserve phase topology, pass normalization and material and
fugacity closure, and avoid a Gibbs-energy increase. Rejection restores the
original state.

### 6.5 Hybrid EOS-GE ionic-capacity safeguard

In a fixed-role EOS-gas/GE-aqueous calculation, ions are excluded from every non-aqueous role.
Consequently the aqueous phase fraction must remain strictly greater than the sum of the overall
ionic mole fractions: otherwise the required aqueous ionic mole fractions sum to one or more and no
normalized neutral solvent composition exists.

The unconstrained beta Newton correction can cross that physical boundary during an intermediate
iteration even when the final gas-aqueous equilibrium is feasible. The hybrid solver now projects
only such infeasible iterates back above
`sum(zIon) + 100 * phaseFractionMinimumLimit`. The projection also limits a single correction to
between one half and twice the synchronized pre-Newton aqueous phase fraction. Limiting beta
reduction bounds the corresponding ionic-concentration increase, while limiting beta growth
prevents a gas-forming neutral component from displacing nearly all aqueous solvent in one Newton
step. Both bounds are evaluated before the trial composition is used. Ionic hybrid flashes also
cap the common beta Newton scale at 0.1, damping every phase correction along the same simplex
direction; non-ionic hybrid and ordinary multiphase flashes retain the general iteration-dependent
scale. A valid aqueous neutral-composition proposal remains unchanged. If its reinitialized
material-component fugacity coefficient is non-finite or non-positive, the ionic hybrid solver
backtracks the neutral composition halfway toward the last finite normalized composition until all
material neutral coefficients are finite. This retains the exact ionic inventory and normalization
without perturbing non-ionic or already-valid paths. Together these guards prevent non-finite
coefficients and clipping-driven oscillation while allowing subsequent corrections to approach
equilibrium.
The required fraction is removed proportionally from the adjustable part of the other active roles,
their minimum fractions are preserved, and the phase-split denominator is rebuilt before
compositions are evaluated. Feasible iterates, public tolerances, dataset parameters, and final
acceptance checks are unchanged. If the ionic inventory cannot fit while retaining the active roles
at their numerical minima, the solver still fails with explicit capacity diagnostics. Finalization
also treats non-finite mole fractions or fugacity coefficients in a material phase as a failed
equilibrium gate and records the offending component rather than silently excluding it.

The regression uses the public-domain PHREEQC CO2-Na2SO4 subset documented in
`docs/thermo/pitzer_parameter_provenance.md`. It forces a formerly invalid intermediate beta below
the ionic inventory, then checks projection, ion confinement, normalization, and exact ionic
material balance. A complete 373.15 K gas-aqueous flash at 150 bar is repeated and changed to
140 bar; both states must retain gas and aqueous roles, bounded normalized compositions, component
material balance below `1e-7`, and molecular log-fugacity residual below `1e-5`.

Pitzer neutral activities and the CO2 Henry correlation both use the molality standard state. The
aqueous fugacity coefficient consequently converts `m_i gamma_i H_i` to the common
`x_i phi_i P` representation through `m_i/x_i`; omitting that factor mixes standard states and can
drive the flash toward an unphysical, CO2-rich aqueous iterate.

This is a feasibility safeguard, not a performance optimization. The common feasible hybrid path
adds one allocation-free component scan to each composition update and performs no extra property
initialization. Only a projected iterate rebuilds the already allocated phase-split denominator.
Neutral EOS flashes do not dispatch to this solver.

---


### GERG-2008 phase labels after multiphase discovery

A density solver can reach a vapor root from a liquid trial or a dense root from a gas trial. After a
multiphase TP flash, `SystemGERG2008Eos` checks each gas, liquid or oil label below the pseudo-critical
temperature of that phase composition. It compares the solved molar density with the pseudo-critical
density, preserving the label within a relative distance of $10^{-10}$ of this boundary. If the label disagrees, the opposite root request must reproduce the solved density within a
relative tolerance of $10^{-10}$ before the phase is relabelled and reinitialized. The check leaves
compositions and molar phase fractions in place. It preserves forced types and leaves ambiguous labels
unchanged. The pseudo-critical screen is a classification convention and does not establish global stability.

Look up the phases by type after the flash. The following calculated examples
illustrate that a GERG multiphase flash can return a small gas phase, two liquids,
or gas and a water-rich liquid, depending on the feed and state.

| Feed mole fractions | Temperature (K) | Pressure (bara) | GERG-2008 result with multiphase checking |
| --- | ---: | ---: | --- |
| CO₂ 0.504, isopentane 0.496 | 300 | 32.35 | Gas fraction 0.00209645, gas compressibility factor 0.79296 |
| Methane 0.70, nitrogen 0.25, ethane 0.03, CO₂ 0.02 | 120 | 10 | Two liquids, no gas, majority liquid fraction 0.99862040 |
| H₂S 0.60, CO₂ 0.35, water 0.04, methane 0.01 | 280 | 0.5 | Gas fraction 0.97969296 and a water-rich liquid |

For the sour-water state, the [reported REFPROP 10 comparison](https://github.com/equinor/neqsim/issues/5567)
gives a vapor fraction of 0.97969 in GERG mode. The label check is specific to
GERG and adds no EOS initialization or endpoint snapshot to ordinary or cubic-EOS flashes.

## 7. References

### Primary References

1. **Michelsen, M. L.** (1982). "The isothermal flash problem. Part I. Stability." *Fluid Phase Equilibria*, 9(1), 1-19.
   - Introduces the tangent plane distance criterion for stability analysis.

2. **Michelsen, M. L.** (1982). "The isothermal flash problem. Part II. Phase-split calculation." *Fluid Phase Equilibria*, 9(1), 21-40.
   - Presents the Q-function minimization for multiphase flash.

3. **Michelsen, M. L. & Mollerup, J. M.** (2007). *Thermodynamic Models: Fundamentals and Computational Aspects*, 2nd Ed. Tie-Line Publications.
   - Comprehensive textbook covering all aspects of phase equilibrium calculations.

### Rachford-Rice Equation

4. **Rachford, H. H. & Rice, J. D.** (1952). "Procedure for use of electronic digital computers in calculating flash vaporization hydrocarbon equilibrium." *Journal of Petroleum Technology*, 4(10), 19-3.

5. **Nielsen, R. F. & Lia, A.** (2023). "Avoiding round-off error in the Rachford–Rice equation." *Fluid Phase Equilibria*, 571, 113801.
   - Robust reformulation used in the Nielsen2023 solver.

### Successive Substitution and Acceleration

6. **Mehra, R. K., Heidemann, R. A., & Aziz, K.** (1983). "An accelerated successive substitution algorithm." *The Canadian Journal of Chemical Engineering*, 61(4), 590-596.
   - Dominant eigenvalue method for acceleration.

### Chemical Equilibrium

7. **Smith, W. R. & Missen, R. W.** (1982). *Chemical Reaction Equilibrium Analysis: Theory and Algorithms*. Wiley-Interscience.

8. **Michelsen, M. L.** (1989). "Calculation of multiphase equilibrium in ideal solutions." *Fluid Phase Equilibria*, 53, 73-80.

### Electrolyte Systems

9. **Thomsen, K.** (2005). "Modeling electrolyte solutions with the extended UNIQUAC model." *Pure and Applied Chemistry*, 77(3), 531-542.

### Hydrogen-Rich Vapor-Liquid Equilibrium

10. **Sagara, H., Arai, Y., & Saito, S.** (1972). "Vapor-Liquid Equilibria of Binary and Ternary Systems Containing
    Hydrogen and Light Hydrocarbons." *Journal of Chemical Engineering of Japan*, 5(4), 339-348.
    [doi:10.1252/jcej.5.339](https://doi.org/10.1252/jcej.5.339)

---

## Implementation Files

| File | Description |
|------|-------------|
| [TPflash.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/TPflash.java) | Two-phase flash with SSI and Newton |
| [TPmultiflash.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/TPmultiflash.java) | Multi-phase flash with stability analysis |
| [RachfordRice.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/RachfordRice.java) | Rachford-Rice equation solvers |
| [SysNewtonRhapsonTPflash.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/thermodynamicoperations/flashops/SysNewtonRhapsonTPflash.java) | Second-order Newton solver |
| [ChemicalReactionOperations.java](https://github.com/equinor/neqsim/blob/master/src/main/java/neqsim/chemicalreactions/ChemicalReactionOperations.java) | Chemical equilibrium solver |

---

## Usage Example

The constructor below uses temperature in K and absolute pressure in bara. Component additions are
amounts in mol; these values happen to sum to 1.0 mol. Enabling multiphase checking asks NeqSim to
test for additional fluid phases. It does not select or validate the thermodynamic model and does
not guarantee that a gas phase exists at every state.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public final class TpFlashExample {
  private static final Logger logger = LogManager.getLogger(TpFlashExample.class);

  private TpFlashExample() {}

  public static void main(String[] args) {
    SystemSrkEos system = new SystemSrkEos(298.15, 10.0);
    system.addComponent("methane", 0.7);
    system.addComponent("ethane", 0.2);
    system.addComponent("propane", 0.1);
    system.setMixingRule("classic");
    system.setMultiPhaseCheck(true);

    ThermodynamicOperations operations = new ThermodynamicOperations(system);
    operations.TPflash();

    double vaporFraction = 0.0;
    if (system.hasPhaseType(PhaseType.GAS)) {
      int gasPhaseNumber = system.getPhaseNumberOfPhase(PhaseType.GAS);
      vaporFraction = system.getBeta(gasPhaseNumber);
    }

    logger.info("Number of phases: {}", system.getNumberOfPhases());
    logger.info("Vapor fraction: {}", vaporFraction);
  }
}
```

Resolve the gas phase by `PhaseType.GAS`; active phase zero is not a universal vapor-phase
contract after phase addition, removal, and density ordering. The example is a calculation
workflow, not evidence that the classic SRK parameterization is accurate for a particular fluid or
operating envelope. Check convergence, material balance, phase stability, and an independent
benchmark before engineering use.

Ordinary `TPflash()` equilibrates the component identities already present in the thermodynamic
system. It does **not** discover reaction products or by itself establish electrolyte reaction
equilibrium. For aqueous speciation or simultaneous chemical and phase equilibrium, follow the
[reactive-flash workflow](../thermo/reactive_flash.md), including its explicit reaction-model,
standard-state, charge-balance, and validation boundaries.

### Large-volatility hydrocarbon endpoint refinement

For neutral high-pressure hydrocarbon mixtures with a large volatility contrast, an ordinary
two-phase flash can retain a higher-Gibbs stationary point even though the reciprocal explicit
multiphase path finds a closed equilibrium. A private finalization screen now admits a reciprocal
candidate only when all active components are hydrocarbons or inerts, pressure is at least 50 bar,
at least two components are active, the component critical-temperature span is at least 300 K, and
the least volatile component contributes at least 0.01 of the feed. Public API and tolerances are
unchanged.

The reciprocal candidate is reset to the feed before reflashing. If it retains two liquid-like
cubic roots and fails material closure, the lighter phase is initialized on the gas root and the
heavier phase on the oil root before bounded multiphase beta refinement. Acceptance still requires
neutral fluid phases, normalized and bounded compositions, maximum component material-balance
residual below `1e-10`, maximum log-fugacity residual below `1e-8`, and a lower Gibbs energy within
the existing numerical allowance. Recursion is guarded and a rejected or failed candidate cannot
modify the original state.

Flashes that fail the eligibility screen skip the reciprocal solve.

### Near-cricondenbar rich-gas endpoint refinement

An ordinary SRK or PR flash near a rich natural gas's cricondenbar can retain a local cubic root or
collapse a valid gas/oil split even when the explicit multiphase path finds a conservative,
fugacity-equal, lower-Gibbs equilibrium. The private performance screen is limited to 50--200 bar,
neutral water-free feeds containing at least four active hydrocarbons, at least 0.90 total
hydrocarbon, at least 0.30 methane, at least 0.05 condensable hydrocarbon, no more than 0.05 carbon
dioxide, and a hydrocarbon critical-temperature span of at least 250 K. Other active components
must be inert. These conditions select only whether to run the established reciprocal stability
flash; thermodynamic acceptance remains authoritative.

The reciprocal candidate must contain one or two neutral fluid phases, remain bounded and
normalized, close component material balance below `1e-10`, close maximum log-fugacity residual
below `1e-8`, and lower Gibbs energy beyond the existing allowance. Complete initialized phase
objects preserve the accepted cubic roots during transfer. A final maximum of five bounded beta
updates targets a tighter `1e-10` log-fugacity residual without changing the selected active set;
failure, Gibbs increase, or lost closure restores the complete accepted candidate. Final one-phase
states are normalized to beta one and `x = z`.

Flashes outside the screen perform no additional thermodynamic solve. A
qualifying invalid endpoint performs one reciprocal flash and at most five beta
updates; a qualifying endpoint that already meets the equilibrium criteria
returns after the composition and residual checks.


### UMR-PRU component coverage

For `SystemUMRPRUMCEos` with the `HV` / `UNIFAC_UMRPRU` mixing rule, each
component requires a valid group decomposition in `UNIFACcompUMRPRU.csv`.
Check group coverage when a flash gives non-finite activity coefficients.
Group-table coverage alone does not establish phase-equilibrium accuracy.

### Comparing flashes of combined fluids

Compare the feed inventories and phase compositions by component name, and
match the phases by type. Component and phase array positions can differ
when fluids are combined in another order.

### Translated Peng–Robinson flash

The translated Peng–Robinson system (`SystemPrEosvolcor`) solves the ordinary
PR cubic before applying the volume shift. This preserves mechanically stable
liquid roots whose translated molar volume is below the untranslated
co-volume. Level-zero initialization refreshes the translation properties
used by the flash.

### Existing trace-water aqueous split refinement

An aqueous label alone does not establish a valid equilibrium. For neutral, unconstrained
fluid flashes with a positive water feed fraction below 0.01, an already-present two-phase
aqueous split enters the existing endpoint recovery only when its component material-balance
residual is non-finite or exceeds `1e-8`. Balanced endpoints require no candidate clone or
additional EOS initialization. Chemical, ionic, solid, wax, forced-phase and phase-locked
states are excluded from this new existing-aqueous repair path.

The detached candidate retains its active phases and starts from an interior 50/50 beta seed.
That seed is purely numerical. Up to 20 complete `TPmultiflash.solveBeta()` calls update beta,
compositions and fugacities; each call also has its own bounded inner iteration loop. No
redundant `init(1)` is performed after these calls. Acceptance requires finite bounded beta
and compositions, beta and composition normalization within `1e-12`, component material
balance within `1e-10`, and interphase log-fugacity residual below `1e-8`, together with the
existing distinct-phase and candidate-selection checks. These stricter tolerances apply to
this repair only; ordinary solver tolerances are unchanged.

Two consecutive solves that fail to reduce the larger material/fugacity residual by at
least one part per million stop the repair early. Non-finite residuals also stop it. The
same strict acceptance and final failure checks apply. A qualified trace-water gas/aqueous
candidate is copied directly, just like an oil/aqueous candidate; it is not discarded by
replaying the ordinary flash used for water-rich cross-algorithm recovery.

Repeated beta solves cannot close a feed whose overall mole fractions do not
sum to one. `SystemThermo.setTotalFlowRate` scales the positive component
amounts from normalized ratios, preserving feed composition when the total flow
changes.

If repair was attempted, the public `TPflash.run()` return also checks the final endpoint after
subsequent phase selection and cleanup. This final check permits one, two or three phases;
it does not force the repaired two-phase topology. An unqualified endpoint raises
`IllegalStateException` with temperature, pressure and material residual instead of returning
silently. Iterative PH/PS callers can therefore observe an unrecovered numerical failure.
The check certifies local conservation, normalization and equilibrium closure, not global
thermodynamic stability or experimental accuracy.

`TPflashEndpointRecoveryBenchmark` includes dry gas, ordinary two-phase, CPA, condensate,
trace-water oil/aqueous, undersaturated water and three-phase workloads. Arguments are output
path, flashes per batch, batch count, warmup count, and optional family-name prefix. It records
elapsed and thread CPU time, p95 latency, allocated bytes where supported, and numerical
snapshots for both unchanged and changed states. Compare identical harnesses and JVM settings
against an exact baseline in alternating fresh JVMs. Timing is diagnostic, never a CI assertion;
failed numerical states must remain visible and cannot count as successful faster flashes.


## Enhanced ordinary trial order

When enhanced or automatic-LLE filtering is applicable, ordinary trial phases are
visited in the order selected by the homogeneous reference: vapor then liquid for
a liquid reference, liquid then vapor for a gas reference. This trial order does
not establish global stability.

The linked [source assessment](../../src/test/resources/neqsim/thermo/mixingrule/hv-meg-aqueous/README.md)
separates physical pressure errors from numerical closure. Do not loosen tolerances,
force phases or refit interactions to conceal a failed discovery calculation.
