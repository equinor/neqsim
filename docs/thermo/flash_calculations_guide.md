---
title: "Flash Calculations Guide"
description: "Guide to equilibrium flash calculations available through ThermodynamicOperations, including constraints, phase behavior, units, and validation boundaries."
keywords: "flash, TPflash, PHflash, PSflash, TVflash, dew point, bubble point, phase envelope, cricondenbar, cricondentherm, VLE, phase equilibrium, ThermodynamicOperations"
---

This guide provides comprehensive documentation of flash calculations available in NeqSim via the `ThermodynamicOperations` class. Flash calculations determine the equilibrium state of a thermodynamic system by solving phase equilibrium equations under specified constraints.

## Table of Contents
- [Overview](#overview)
- [Basic Usage](#basic-usage)
- [Flash Types](#flash-types)
  - [TP Flash (Temperature-Pressure)](#tp-flash-temperature-pressure)
- [Phase Equilibrium Modes (VLE, LLE, VLLE)](#phase-equilibrium-modes-vle-lle-vlle)
  - [VLE — Vapor-Liquid Equilibrium (Default)](#vle--vapor-liquid-equilibrium-default)
  - [LLE — Liquid-Liquid Equilibrium](#lle--liquid-liquid-equilibrium)
  - [VLLE — Vapor-Liquid-Liquid Equilibrium](#vlle--vapor-liquid-liquid-equilibrium)
  - [Automatic LLE Detection](#automatic-lle-detection)
  - [Quick Reference Table](#quick-reference-table)
- [Other Flash Types](#other-flash-types)
  - [PH Flash (Pressure-Enthalpy)](#ph-flash-pressure-enthalpy)
  - [PS Flash (Pressure-Entropy)](#ps-flash-pressure-entropy)
  - [PU Flash (Pressure-Internal Energy)](#pu-flash-pressure-internal-energy)
  - [TV Flash (Temperature-Volume)](#tv-flash-temperature-volume)
  - [TS Flash (Temperature-Entropy)](#ts-flash-temperature-entropy)
  - [TH Flash (Temperature-Enthalpy)](#th-flash-temperature-enthalpy)
  - [TU Flash (Temperature-Internal Energy)](#tu-flash-temperature-internal-energy)
  - [PV Flash (Pressure-Volume)](#pv-flash-pressure-volume)
  - [VH Flash (Volume-Enthalpy)](#vh-flash-volume-enthalpy)
  - [VU Flash (Volume-Internal Energy)](#vu-flash-volume-internal-energy)
  - [VS Flash (Volume-Entropy)](#vs-flash-volume-entropy)
- [Q-Function Flash Methodology](#q-function-flash-methodology)
- [Saturation Calculations](#saturation-calculations)
  - [Bubble Point](#bubble-point)
  - [Dew Point](#dew-point)
  - [Water Dew Point](#water-dew-point)
  - [Hydrocarbon Dew Point](#hydrocarbon-dew-point)
- [Special Flash Types](#special-flash-types)
  - [Solid Phase Flash](#solid-phase-flash)
  - [Critical Point Flash](#critical-point-flash)
  - [Gradient Flash](#gradient-flash)
  - [Phase Fraction Flash](#phase-fraction-flash)
- [Reference EoS Flash Methods](#reference-eos-flash-methods)
  - [GERG-2008 Flashes](#gerg-2008-flashes)
  - [Leachman (Hydrogen) Flashes](#leachman-hydrogen-flashes)
  - [Vega (CO₂) Flashes](#vega-co-flashes)
- [Hydrate Calculations](#hydrate-calculations)
- [Unit Handling](#unit-handling)
- [Error Handling](#error-handling)
- [Best Practices](#best-practices)
- [API Reference Table](#api-reference-table)

---

## Overview

Flash calculations solve phase equilibrium problems by finding:
- The number and types of phases present
- The composition of each phase
- The phase fractions (vapor/liquid/solid split)
- Temperature or pressure (for non-TP flashes)

The mathematical basis is the equality of chemical potentials (or fugacities) for all components across all phases:

$$f_i^{vapor} = f_i^{liquid} = f_i^{solid}$$

where $f_i$ is the fugacity of component $i$.

---

## Basic Usage

All flash calculations use the `ThermodynamicOperations` class:

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

// 1. Create a fluid system
SystemInterface fluid = new SystemSrkEos(298.15, 50.0);  // T in K, P in bara
fluid.addComponent("methane", 0.8);
fluid.addComponent("ethane", 0.15);
fluid.addComponent("propane", 0.05);
fluid.setMixingRule("classic");

// 2. Create operations object
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

// 3. Run the flash calculation
ops.TPflash();

// 4. Access results
System.out.println("Vapor fraction: " + fluid.getBeta());
System.out.println("Number of phases: " + fluid.getNumberOfPhases());
System.out.println("Temperature: " + fluid.getTemperature("C") + " °C");
System.out.println("Pressure: " + fluid.getPressure("bara") + " bara");
```

---

## Flash Types

### TP Flash (Temperature-Pressure)

The most common flash type. Given temperature and pressure, find phase split and compositions. NeqSim implements the classical Michelsen flash algorithm with stability analysis.

With `SystemElectrolyteCPAstatoil`, keep the default TP-flash stability check enabled.
For non-reactive brines with multiphase checking enabled, if the initial iteration
has an aqueous split and the ordinary tangent-plane trials find no instability,
the solver carries that estimate into the ion-aware multiphase analysis. This
avoids seeding a trial phase from a single ion and allows the multiphase solver
to assess additional phases. Phase discovery first uses a normalized molecular
feed. The solver then restores the complete ionic inventory to the aqueous phase
and re-equilibrates molecular partitioning under the resulting salt activity,
with ions excluded from gas and oil. Refinement uses larger steps when a
two-phase split has room for the correction after reserving the aqueous ion
inventory. Large corrections and three-phase splits use damped steps. Hydrate
checks use the conservative ion-restored fluid split during temperature
iterations. An ordinary TP flash also retains that split if the bounded
refinement and the recovery below both fail to converge.

If the molecular calculation ends without an aqueous phase, or the refinement
fails, the solver starts again from a brine that holds the salt and half of the
water from the gas and oil. It keeps the result only when phase equilibrium and
the material balance converge. When all the water evaporates, no brine is
returned: these models have no solid salt, and the log says
`Cannot restore ionic inventory because the flash has no aqueous phase`. Check
`hasPhaseType("aqueous")` before you use ion results at low pressure and high
temperature.

For an already-equilibrated neutral two-phase endpoint containing at least 1 mol% water,
TP flash can remove roundoff in the phase amounts by recovering the unique lever-rule
fractions from the converged compositions and original feed. The correction is limited
to $10^{-10}$ in either phase fraction, retains the phase set and compositions, and must
improve component closure to $10^{-13}$ while preserving fugacity equality. This avoids
amplifying small amount differences into discrepancies in extensive caloric properties.
It adds no equilibrium iterations and does not change dry-fluid or trace-water flash paths.

**Method signatures:**
```java
void TPflash()
void TPflash(boolean checkForSolids)
```

**Example:**
```java
SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("n-heptane", 0.1);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();  // Required before reading physical properties

// Results
double vaporFraction = fluid.getBeta();  // Molar vapor fraction
double liquidDensity = fluid.getPhase("oil").getDensity("kg/m3");
```

A fluid-only TP flash logs a warning for a pure component when the requested temperature is
below its stored triple-point temperature and the pressure is at or above its stored triple
pressure. The warning identifies the limits of the calculation. Use `TPSolidflash()` to evaluate
solid formation at those conditions.

**With solid phase checking:**
```java
fluid.setSolidPhaseCheck(true);
ops.TPflash(true);  // Includes solid equilibrium
```

Both `setSolidPhaseCheck(true)` and `setSolidPhaseCheck(name)` preserve the caller's
`doMultiPhaseCheck()` setting. Enable `setMultiPhaseCheck(true)` separately when
additional liquid phases are required. Solid storage allocation does not select a
different fluid equilibrium mode. Code that previously relied on the solid setter
implicitly enabling the fluid multiphase search must now enable it explicitly.

Call `fluid.setSolidPhaseCheck(false)` to disable solid checking for all components,
including those in cached phases. This is safe before any solid phase has been
allocated and can be called repeatedly. Disabling preserves the existing phase
count, phase fractions and component inventories; it does not run a flash or
remove an existing solid phase.

---

## Phase Equilibrium Modes (VLE, LLE, VLLE)

NeqSim supports three phase equilibrium modes with increasing computational cost. The mode is controlled by two flags on the fluid (`SystemInterface`) **before** running any flash calculation.

| Mode | Method Calls | Phases Detected | Cost |
|------|-------------|-----------------|------|
| **VLE** (default) | *(none — default)* | Gas + one liquid | Low |
| **LLE / VLLE** | `setMultiPhaseCheck(true)` | Gas + multiple liquids | Medium |
| **Enhanced VLLE** | `setEnhancedMultiPhaseCheck(true)` | Robust multi-phase detection | Higher |

### VLE — Vapor-Liquid Equilibrium (Default)

The default mode solves a two-phase (vapor-liquid) flash using the Michelsen algorithm with Wilson K-value initialization, successive substitution, and second-order Newton refinement.

```java
// VLE is the default — no extra flags needed
SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("n-heptane", 0.1);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();

System.out.println("Phases: " + fluid.getNumberOfPhases());      // 1 or 2
System.out.println("Vapor fraction: " + fluid.getBeta());         // Molar vapor fraction
System.out.println("Phase types: " + fluid.getPhaseTypeName(0));  // "gas" or "oil"
```

```python
# Python equivalent
from neqsim import jneqsim

fluid = jneqsim.thermo.system.SystemSrkEos(300.0, 50.0)
fluid.addComponent("methane", 0.9)
fluid.addComponent("n-heptane", 0.1)
fluid.setMixingRule("classic")

ops = jneqsim.thermodynamicoperations.ThermodynamicOperations(fluid)
ops.TPflash()
fluid.initProperties()

print(f"Phases: {fluid.getNumberOfPhases()}")
print(f"Vapor fraction: {fluid.getBeta():.4f}")
```

**When to use:** Simple hydrocarbon systems (gas processing, compression, pipelines) where at most one liquid phase forms.

### LLE — Liquid-Liquid Equilibrium

For systems that can form two immiscible liquid phases (e.g., oil + water, glycol + hydrocarbon), enable multi-phase checking. This runs `TPmultiflash` after the initial two-phase flash to detect additional liquid phases.

```java
SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 50.0);
fluid.addComponent("methane", 0.7);
fluid.addComponent("n-heptane", 0.2);
fluid.addComponent("water", 0.1);
fluid.setMixingRule(10);  // CPA mixing rule for water association
fluid.setMultiPhaseCheck(true);  // Enable LLE / VLLE detection

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();

System.out.println("Phases: " + fluid.getNumberOfPhases());  // Typically 3 (gas + oil + aqueous)

// Access individual phases
if (fluid.hasPhaseType("gas")) {
    System.out.println("Gas density: " + fluid.getPhase("gas").getDensity("kg/m3"));
}
if (fluid.hasPhaseType("oil")) {
    System.out.println("Oil density: " + fluid.getPhase("oil").getDensity("kg/m3"));
}
if (fluid.hasPhaseType("aqueous")) {
    System.out.println("Water density: " + fluid.getPhase("aqueous").getDensity("kg/m3"));
}
```

```python
# Python equivalent
fluid = jneqsim.thermo.system.SystemSrkCPAstatoil(303.15, 50.0)
fluid.addComponent("methane", 0.7)
fluid.addComponent("n-heptane", 0.2)
fluid.addComponent("water", 0.1)
fluid.setMixingRule(10)
fluid.setMultiPhaseCheck(True)  # Enable LLE / VLLE detection

ops = jneqsim.thermodynamicoperations.ThermodynamicOperations(fluid)
ops.TPflash()
fluid.initProperties()

print(f"Phases: {fluid.getNumberOfPhases()}")
for i in range(fluid.getNumberOfPhases()):
    phase = fluid.getPhase(i)
    print(f"  Phase {i}: {fluid.getPhaseTypeName(i)}, "
          f"density = {phase.getDensity('kg/m3'):.1f} kg/m3")
```

**How it works internally:**
1. `TPflash` first solves the standard two-phase problem
2. If `doMultiPhaseCheck()` is true, `TPmultiflash` is invoked
3. `TPmultiflash` performs additional stability analysis against existing phases and adds/removes phases to seek a lower-Gibbs equilibrium

For application code, keep the public `ThermodynamicOperations.TPflash()` call and enable
`setMultiPhaseCheck(true)` when liquid-liquid or vapor-liquid-liquid equilibrium is required.
Calling `new TPmultiflash(system).run()` directly is an expert/internal path: it expects
initialized active phases and refines the supplied phase map. Stability analysis alone does not
finalize that phase map.

A direct neutral flash can otherwise finish with two fresh slots that describe the same
homogeneous root. The final duplicate cleanup is deliberately narrower than ordinary
trace-phase or density cleanup: it considers only two OIL, GAS, or AQUEOUS slots of the same
type, requires finite positive molar volumes to match within a relative `1e-12`, and requires
each phase composition to match exactly and reproduce the overall feed within `1e-12`.
Chemical, ionic, solid-check, and wax-check systems are excluded. When all guards pass, the
second slot is removed, the survivor receives `beta = 1.0`, and the full feed inventory is
reinitialized. A genuine GAS/OIL split has different phase types and is retained.

For an ordinary SRK or PR flash of a dry hydrocarbon/inert mixture with
normalized, nonnegative overall mole fractions, a final single-phase result with
component-balance error greater than `1e-10` is rechecked on a clone using a cold
multiphase stability calculation. The recovered state must conserve the feed
within `1e-10`, satisfy phase normalization and log-fugacity equality within `1e-8`, and have no higher
Gibbs energy than the better homogeneous root at the conserved feed. A recovered
two-phase split must strictly lower that Gibbs energy. A failed recovery throws
an `IllegalStateException`; assigning the feed composition alone is not accepted
as a stability repair. The user's multiphase setting is preserved. Balanced,
phase-constrained, aqueous, reactive, ionic, solid, wax and specialized-model
calculations retain their existing paths. These numerical checks do not establish
experimental accuracy or prove global stability against every possible phase set.

The recovery check is gated by actual removal of a negligible phase during that
flash. Results without final phase removal skip all recovery component scans,
cloning and extra EOS initialization; the added normal-path work is a reset and
check of one boolean. Dry-hydrocarbon cleanup preserves the full feed inventory when the two-phase
endpoint already fails the `1e-10` component-balance gate, preventing inventory
drift across repeated recovery. Balanced endpoints retain the established trace-phase
removal path, avoiding unnecessary numerical changes to ordinary calculations. Cleanup history is reset when the same flash operation is
reused. The additional stability flash runs only when a collapsed endpoint fails
the component-balance check. `TPflashEndpointRecoveryBenchmark` records warmed
complete-flash elapsed and thread CPU timings, recovery counts and numerical
snapshots for fresh recovery, unchanged and alternating nearby conditions; it retains invalid master results explicitly
and makes no wall-clock assertions in CI.

For an invalid collapsed endpoint, the first trial runs the multiphase stability
and beta solver directly from the conserved homogeneous feed, avoiding another
ordinary TP-flash iteration. A full cold TP flash remains the fallback if the
direct trial fails the same conservation, normalization, fugacity and Gibbs
acceptance gates. The direct result is ordered by density before final
initialization to retain consistent gas/oil identity. Both trials run on a clone; timing improvements never relax
the numerical tolerances.

The legacy `calcCricondenBar()` iteration refreshes temperature derivatives with
`init(2)` after each TP flash, because the flash may replace the phase state.
It checks its temperature residual before
forming a temperature correction, so an exactly zero residual cannot produce a
`0/0` update and corrupt the temperature. This numerical guard does not change the
legacy pressure-search algorithm or establish its accuracy as a phase-envelope maximum.

For neutral, water-rich feeds with multiphase checking enabled, a final gas/oil
split or single OIL endpoint is compared with a seeded oil/aqueous equilibrium
when the overall water mole fraction is at least 5%. This also runs on the
single-phase stability-return path: phase cleanup near a bubble point can remove
an aqueous phase even after the stability analysis detected it. The trial runs
on a clone and must conserve every component and satisfy phase normalization and
log-fugacity equality within `1e-8`. It must lower Gibbs energy relative to a valid
incumbent by more than `max(1e-6 J, 1e-8 abs(G))`. Phase-role locks, chemical,
ionic, solid-check, and wax-check systems retain their existing paths. Dry feeds,
already-aqueous endpoints, and genuine three-phase states do not run this trial.
The bounded recovery does not prove global stability against every possible
phase set.

When cross-checking isentropic pump work against $Q\Delta P$, use the EOS
volumetric flow for consistency with the enthalpy and entropy calculation.
A flow based on separately volume-corrected physical density gives a different
hydraulic estimate.

When restarting a process from a saved fluid, run a TP flash before taking
its inlet entropy if the saved phase split may have been computed with an older
version; the pump's isentropic outlet depends on that inlet entropy.

**When to use:** Any system containing water + hydrocarbons, glycol systems, methanol injection, or other mixtures where two liquid phases can coexist.

### VLLE — Vapor-Liquid-Liquid Equilibrium

For robust three-phase detection in complex systems (sour gas, CO₂-rich streams, near-critical conditions), use enhanced multi-phase checking. This activates additional supplementary stability trials:

- **Amplified K-value trials** — catch near-critical VLE instability near the cricondenbar where standard Wilson K-values converge to trivial solutions
- **Pure-component stability trials** — catch LLE instability at temperatures well below the lightest component's critical temperature, where Wilson K-values are ineffective
- **Cosine-similarity trivial-solution filtering** — rejects spurious two-phase results where both phases have nearly identical composition

For dry vapor–liquid flashes, standard SRK can retain a small phase using a
[direct tangent-plane test](../thermodynamicoperations/TPflash_algorithm.md#23-stationary-points-and-stability-criterion).
For example, 67.321748 mol% methane in propane at 188.98 K and 29.533 bara
with classic mixing yields about 0.265 kg/h of vapor per 1000 kg/h of feed.
Above the bubble pressure the vapor disappears. The SRK and Peng-Robinson models identify
[compressed liquid roots](mathematical_models.md#dense-roots-in-standard-srk)
even if the gas and liquid trials reach the same volume. The stability tolerance
sets the resolution of phase appearance. There is no universal vapor mass cutoff.

For an already balanced dry SRK or Peng–Robinson split with an expanded liquid,
the final refinement can try one Newton step on the component amounts.
This uses the existing residual line search and is limited to ten components
to bound the size of the dense Jacobian. Larger mixtures keep the phase-fraction
iteration. Both routes use the same density ordering, component balance,
log-fugacity tolerance, phase identity and Gibbs energy checks. A rejected
Newton step restores the previous split before the phase-fraction iteration.

Wilson stability trials reject failed EOS initializations and nonfinite log-fugacity coefficients instead of interpreting skipped updates as convergence. Rejected trials leave the current phase set intact so the remaining stability trials can still test phase appearance.

```java
// Sour gas system with potential three-phase split
SystemInterface fluid = new SystemPrEos(210.0, 55.0);  // -63°C, 55 bara
fluid.addComponent("methane", 49.88);
fluid.addComponent("CO2", 9.87);
fluid.addComponent("H2S", 40.22);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);
fluid.setEnhancedMultiPhaseCheck(true);  // Enhanced stability trials

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();

System.out.println("Phases: " + fluid.getNumberOfPhases());
// May find: vapor + CO2-rich liquid + H2S-rich liquid
for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
    System.out.println("Phase " + i + ": " + fluid.getPhaseTypeName(i)
        + ", beta=" + fluid.getBeta(i));
}
```

```python
# Python equivalent
fluid = jneqsim.thermo.system.SystemPrEos(210.0, 55.0)
fluid.addComponent("methane", 49.88)
fluid.addComponent("CO2", 9.87)
fluid.addComponent("H2S", 40.22)
fluid.setMixingRule("classic")
fluid.setMultiPhaseCheck(True)
fluid.setEnhancedMultiPhaseCheck(True)

ops = jneqsim.thermodynamicoperations.ThermodynamicOperations(fluid)
ops.TPflash()
fluid.initProperties()

print(f"Phases: {fluid.getNumberOfPhases()}")
for i in range(fluid.getNumberOfPhases()):
    print(f"  Phase {i}: {fluid.getPhaseTypeName(i)}, beta={fluid.getBeta(i):.4f}")
```

**Note:** `setEnhancedMultiPhaseCheck(true)` implicitly calls `setMultiPhaseCheck(true)`, so you do not need to set both.

**When to use:**
- Sour gas (methane/CO₂/H₂S) at low temperatures
- CO₂ injection and sequestration systems
- Near-critical conditions where phase detection is difficult
- Any system where the standard flash misses expected phases

### Automatic LLE Detection

For certain equation-of-state models, NeqSim automatically enables supplementary LLE stability checks even without `setEnhancedMultiPhaseCheck(true)`, provided `setMultiPhaseCheck(true)` is set:

| Model Type | Auto LLE | Condition |
|------------|----------|----------|
| **CPA** (e.g., `SystemSrkCPAstatoil`) | Yes | Always, when `setMultiPhaseCheck(true)` |
| **Electrolyte** models | Yes | Always, when `setMultiPhaseCheck(true)` |
| **Water-containing** (any EoS) | Only with enhanced | `setEnhancedMultiPhaseCheck(true)` |
| **Chemical reaction** systems | Only with enhanced | `setEnhancedMultiPhaseCheck(true)` |
| **Standard cubic** (SRK, PR) | No | Use `setMultiPhaseCheck(true)` for `TPmultiflash` |

This means CPA models (commonly used for water + hydrocarbon systems) automatically get robust LLE detection when multi-phase check is enabled — no need for `setEnhancedMultiPhaseCheck(true)`.

```java
// CPA model: automatic LLE detection with just setMultiPhaseCheck
SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 50.0);
fluid.addComponent("methane", 0.7);
fluid.addComponent("MEG", 0.3);
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);  // Sufficient for CPA — auto LLE kicks in

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initProperties();
// LLE between MEG-rich and hydrocarbon-rich phases detected automatically
```

### Quick Reference Table

| Scenario | `setMultiPhaseCheck` | `setEnhancedMultiPhaseCheck` | EoS |
|----------|---------------------|------------------------------|-----|
| Dry gas compression | — | — | SRK/PR |
| Gas + condensate | — | — | SRK/PR |
| Gas + water (simple) | `true` | — | CPA |
| Oil + water separation | `true` | — | CPA |
| TEG dehydration | `true` | — | CPA |
| Sour gas (CO₂/H₂S) | `true` | `true` | PR |
| CO₂ injection/CCS | `true` | `true` | CPA or PR |
| Near-critical fluids | `true` | `true` | SRK/PR |
| Methanol injection | `true` | — | CPA |
| Electrolyte systems | `true` | — | Electrolyte CPA |

**Performance tip:** Only enable multi-phase checking when needed. Each additional stability trial adds computational cost — roughly 2-3x for `setMultiPhaseCheck(true)` and 3-5x for `setEnhancedMultiPhaseCheck(true)` compared to the default VLE flash.

---

## Other Flash Types

### PH Flash (Pressure-Enthalpy)

When the maximum phase count is one, pure-fluid PH and PS flashes solve for temperature
in the permitted phase. The saturation calculation requires gas and liquid endpoints
and applies when at least two phases are allowed.

An initial temperature above the critical temperature can still lead to a two-phase
target at subcritical pressure. If the standard PH iteration fails to converge, it
rechecks whether a pure fluid can reach the specified enthalpy between its saturated
liquid and vapor endpoints at that pressure. A recovered split must close the
enthalpy balance to within 1e-8 times the larger of 1 J and the absolute target.
Mixture convergence failures continue to propagate.

**Produced-water letdown.** Entrained oil and dissolved gas can separate from
water as pressure falls. For a gas, oil and water feed, enable
`fluid.setMultiPhaseCheck(true)` before the inlet TP flash, calculate the inlet
enthalpy on that basis, then set the outlet pressure and run the PH flash.

After a two-phase convergence failure with multiphase checking off, the
standard solver can check a copy at the last trial temperature and pressure.
If the TP flash finds gas, oil and aqueous phases, the exception includes
the setting above. The original residual and phase policy are preserved.
This diagnostic does not establish a converged PH result. Successful PH
flashes incur no extra equilibrium calculation.

Given pressure and total enthalpy, find temperature and phase split. Essential for:
- Valve/throttling calculations (isenthalpic expansion)
- Heat exchanger design
- Process streams after heating/cooling

An empty stream with zero total enthalpy has no caloric temperature constraint.
The standard PH flash preserves its temperature, pressure and zero inventory,
so a zero-flow column connection retains a usable temperature template when
flow resumes. Nonzero total enthalpy on an empty stream is rejected. A flowing
stream can have a zero enthalpy target; its residual uses a finite normalization.
Small nonzero inventories continue through the caloric solve.

The standard caloric solve reuses the enthalpy residuals from two completed
TP flashes to estimate the equilibrium caloric slope. When the residual is
improving and that slope has a finite, physical sign and a bounded magnitude,
a secant temperature correction avoids unnecessary full equilibrium evaluations.
Other states retain the damped heat-capacity Newton correction. Both paths keep
the existing 10 K trial-step bound, TP-failure backoff, iteration limit and
nominal enthalpy residual tolerance; the acceleration adds no trial TP flash.

The nominal stop criterion limits the combined magnitude of two consecutive
relative enthalpy residuals to $10^{-8}$. To avoid repeated TP flashes on a
numerical-noise plateau, the solver may stop after 15 iterations without improving
the best residual, provided the **current** relative residual is finite and its
magnitude is below $10^{-6}$. This relaxed check applies to the returned state.

**Method signatures:**
```java
void PHflash(double Hspec)                    // H in J
void PHflash(double Hspec, String unit)       // Supported: J, J/mol, J/kg, kJ/kg
void PHflash(double Hspec, int type)          // type 0 = standard
```

**Example - Joule-Thomson expansion:**

<!-- flash-guide-example: ph-joule-thomson -->
```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Runs an isenthalpic methane expansion with the public PH-flash API.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class FlashCalculationsGuidePHExample {
  private static final Logger logger =
      LogManager.getLogger(FlashCalculationsGuidePHExample.class);

  /** Prevent utility-class construction. */
  private FlashCalculationsGuidePHExample() {}

  /**
   * Calculates the inlet and outlet state.
   *
   * @return inlet temperature, outlet temperature, inlet enthalpy, outlet enthalpy,
   *     and outlet pressure
   */
  public static double[] run() {
    SystemInterface fluid = new SystemSrkEos(350.0, 100.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.init(3);

    double inletTemperature = fluid.getTemperature("K");
    double inletEnthalpy = fluid.getEnthalpy("J");

    fluid.setPressure(10.0, "bara");
    operations.PHflash(inletEnthalpy);
    fluid.init(3);

    double outletTemperature = fluid.getTemperature("K");
    double outletEnthalpy = fluid.getEnthalpy("J");
    logger.info(
        "Isenthalpic expansion: {} K at 100 bara to {} K at {} bara",
        inletTemperature,
        outletTemperature,
        fluid.getPressure("bara"));

    return new double[] {
      inletTemperature,
      outletTemperature,
      inletEnthalpy,
      outletEnthalpy,
      fluid.getPressure("bara")
    };
  }

  /**
   * Runs the example.
   *
   * @param args command-line arguments; not used
   */
  public static void main(String[] args) {
    run();
  }
}
```

The exact published class is compiled and executed by the documentation contract. It verifies
finite positive temperatures, a 10 bara outlet, isenthalpic closure, and cooling for this stated
methane case. The result is an equation-of-state example, not experimental validation.

**With unit specification:**
```java
// Enthalpy specified in kJ/kg
ops.PHflash(-150.0, "kJ/kg");
```

The fluid can be new: no `init` or flash is needed before a target per mole or per kg. An unknown unit gives an
`IllegalArgumentException`, and a target per mole or per kg for an empty fluid gives an `IllegalStateException`. The same
is true for the PS, PU, TS, TH, TU, VH, VS and VU flashes. In NeqSim 3.32.0 and 4.0.0-alpha.1, call `fluid.init(0)` before a
flash with a target per kg. Without it the target is read as zero, without a message.

---

### PS Flash (Pressure-Entropy)

Given pressure and total entropy, find temperature and phase split. Used for:
- Isentropic compression/expansion
- Turbine/compressor calculations
- Ideal work calculations

**Method signatures:**
```java
void PSflash(double Sspec)                    // S in J/K
void PSflash(double Sspec, String unit)       // Supported: J/K, J/molK, J/kgK, kJ/kgK
```

**Example - Isentropic compression:**
```java
SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
fluid.addComponent("methane", 1.0);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();
fluid.initPhysicalProperties();

// Inlet conditions
double T1 = fluid.getTemperature("K");
double S_inlet = fluid.getEntropy("J/K");

// Compress to higher pressure (isentropic)
fluid.setPressure(50.0, "bara");
ops.PSflash(S_inlet);

double T2 = fluid.getTemperature("K");
System.out.println("Isentropic outlet T: " + (T2 - 273.15) + " °C");

// Compare to actual with polytropic efficiency
double eta_poly = 0.85;
double T2_actual = T1 + (T2 - T1) / eta_poly;
```

---

### PU Flash (Pressure-Internal Energy)

Given pressure and internal energy, find temperature and phase split.

**Method signatures:**
```java
void PUflash(double Uspec)                    // U in J
void PUflash(double Uspec, String unit)       // Supported: J, J/mol, J/kg, kJ/kg
void PUflash(double Pspec, double Uspec, String unitP, String unitU)
```

**Example:**
```java
ops.PUflash(100.0, -500.0, "bara", "kJ/kg");
```

---

### TV Flash (Temperature-Volume)

Given temperature and total volume, find pressure and phase split. Used for:
- Fixed-volume vessel calculations
- Constant volume processes

Pressure trials retain the supplied component inventories when a negligible phase disappears.
Removing a trial phase changes the active phase set without discarding matter from the closed
vessel. Repeated TV flashes therefore do not accumulate trace-phase inventory losses.

**Method signatures:**
```java
void TVflash(double Vspec)                    // internal total volume, 1e5 per m3
void TVflash(double Vspec, String unit)       // m3, L, cm3 (total) or m3/mol
void TVflashCorrectedVolume(double volume, String unit)  // the same units, real volume
```

**Which volume to use.** A cubic equation of state gives liquid volumes that are some percent
wrong, so NeqSim corrects the reported density. The two methods use different volumes:

| Method | Volume | Use it for |
|--------|--------|------------|
| `TVflash` | `getVolume("m3")`, without volume correction | states that come from `getVolume` |
| `TVflashCorrectedVolume` | mass divided by `getDensity("kg/m3")` | measured volumes and densities |

For a gas the difference is small. For a liquid it is large: propane at 25 °C and 50 bara has
496.5 kg/m³ with SRK. `TVflashCorrectedVolume` with this volume gives 50.0 bara back, and
`TVflash` gives 135.7 bara. The MCP tool `runFlash` with `flashType` `TV` uses the corrected volume.

**Boiling pure fluids.** A pure fluid that boils has the same pressure for every gas fraction, so
the pressure does not decide the state. The flash then finds the vapour pressure $P^{sat}(T)$ first,
and the gas fraction from the volumes of saturated liquid and gas:

$$\beta = \frac{v - v^{liq}}{v^{gas} - v^{liq}}$$

For a pure fluid with a model-provided saturation relation, the TV flash first uses that
relation to obtain both density roots. In particular, Span–Wagner pure CO2 uses the same
vapor-pressure ancillary as its phase selector, not a separate equal-fugacity calculation.
This allows the volume to determine the phase fraction even when the model selects a single
root immediately above or below saturation.

**The volume is always checked.** The flash returns a state only when its volume is within a relative
error of $10^{-6}$. Otherwise it throws `IllegalStateException`. This happens when more than 5000 bara is
needed, and it can happen for a boiling fluid that is almost pure, with an impurity of about
$10^{-7}$ mole fraction or less. Leave such a trace out.

**Example - Fixed volume vessel:**
```java
SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
fluid.addComponent("nitrogen", 1.0);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Vessel volume = 1 m³
double vesselVolume = 1.0;  // m³

// Heat the vessel (isochoric process)
fluid.setTemperature(400.0, "K");
ops.TVflash(vesselVolume, "m3");

System.out.println("New pressure: " + fluid.getPressure("bara") + " bara");
```

**Example - Boiling propane, and the volume from a density:**
```java
SystemInterface propane = new SystemSrkEos(298.15, 10.0);
propane.addComponent("propane", 1.0);
propane.setMixingRule("classic");
propane.setTotalFlowRate(5000.0, "kg/sec");  // here only a way to set the amount, 5000 kg

ThermodynamicOperations propaneOps = new ThermodynamicOperations(propane);
propaneOps.TPflash();
propaneOps.TVflash(50.0, "m3");
double vesselPressure = propane.getPressure("bara");              // 9.62 bara
double gasFraction = propane.getPhaseFraction("gas", "mole");     // 0.168

propaneOps.TVflashCorrectedVolume(5000.0 / 496.5, "m3");          // liquid with 496.5 kg/m3
double liquidPressure = propane.getPressure("bara");              // about 50 bara
```

A volume residual alone does not qualify the phase split. The quadratic-covolume UMR-PRU
50-addition regression at 293.15 K and 0.998 m³ now selects gas plus oil. Independent
fixed-$T,V,n$ Helmholtz evaluation lowers energy by 25.868 kJ relative to the former
single-gas state and gives residual enthalpy $H^{res}=-534369.1023$ J. The regression
checks that reference after subtracting the current ideal-gas enthalpy, so changes in
ideal heat-capacity data do not alter the EOS reference. Pressure closure in every
phase, component conservation, equal fugacity and nearby-temperature caloric differences
are qualified in `CubicTvHelmholtzQualificationTest`. This is an equation-based check
of this fixture, not experimental validation or a global stability proof.
The addition history checks the actual initial inventory plus every supplied feed against
the overall component amounts after each addition and the final phase amounts, retaining
the original $10^{-10}$ mol absolute conservation gate. Pressure and residual-energy
references and their acceptance tolerances are unchanged.

---

### TS Flash (Temperature-Entropy)

Given temperature and entropy, find pressure and phase split. Uses the Q-function methodology based on Michelsen (1999).

**Method signatures:**
```java
void TSflash(double Sspec)                    // S in J/K
void TSflash(double Sspec, String unit)       // Supported: J/K, J/molK, J/kgK, kJ/kgK
```

**Thermodynamic derivative:**
$$\left(\frac{\partial S}{\partial P}\right)_T = -\left(\frac{\partial V}{\partial T}\right)_P$$

---

### TH Flash (Temperature-Enthalpy)

Given temperature and enthalpy, find pressure and phase split. Uses the Q-function methodology with Newton iteration.

**Applications:**
- Heat exchanger design at fixed temperature
- Isenthalpic processes with temperature constraint
- Process simulation where T and H are specified independently

**Method signatures:**
```java
void THflash(double Hspec)                    // H in J
void THflash(double Hspec, String unit)       // Supported: J, J/mol, J/kg, kJ/kg
```

**Example:**
```java
SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("ethane", 0.1);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Store enthalpy at initial pressure
double H_target = fluid.getEnthalpy("J");

// Change temperature (enthalpy will change)
fluid.setTemperature(280.0, "K");

// Find pressure that gives same enthalpy at new temperature
ops.THflash(H_target);
System.out.println("Pressure for same H at new T: " + fluid.getPressure("bara") + " bara");
```

**Thermodynamic derivative:**
$$\left(\frac{\partial H}{\partial P}\right)_T = V - T\left(\frac{\partial V}{\partial T}\right)_P$$

---

### TU Flash (Temperature-Internal Energy)

Given temperature and internal energy, find pressure and phase split. Uses the Q-function methodology with Newton iteration.

**Applications:**
- Isochoric (constant volume) combustion processes
- Fixed temperature, constant internal energy processes
- Closed system thermodynamic analysis

**Method signatures:**
```java
void TUflash(double Uspec)                    // U in J
void TUflash(double Uspec, String unit)       // Supported: J, J/mol, J/kg, kJ/kg
```

**Example:**
```java
SystemInterface fluid = new SystemSrkEos(350.0, 20.0);
fluid.addComponent("methane", 1.0);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Store internal energy
double U_target = fluid.getInternalEnergy("J");

// Change temperature
fluid.setTemperature(300.0, "K");

// Find pressure that maintains same internal energy
ops.TUflash(U_target);
System.out.println("Pressure for same U at new T: " + fluid.getPressure("bara") + " bara");
```

**Thermodynamic derivative:**
$$\left(\frac{\partial U}{\partial P}\right)_T = -T\left(\frac{\partial V}{\partial T}\right)_P - P\left(\frac{\partial V}{\partial P}\right)_T$$

---

### PV Flash (Pressure-Volume)

Given pressure and volume, find temperature and phase split. Uses the Q-function methodology with Newton iteration.

**Applications:**
- Fixed volume vessels at constant pressure
- Density specifications (since V = m/ρ for known mass)
- Process simulation where P and V are specified independently

**Method signatures:**
```java
void PVflash(double Vspec)                    // internal total volume, 1e5 per m3
void PVflash(double Vspec, String unit)       // m3, L, cm3 (total) or m3/mol
```

**Example:**
```java
SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
fluid.addComponent("nitrogen", 1.0);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Store volume at initial conditions
double V_target = fluid.getVolume("m3");

// Change pressure
fluid.setPressure(100.0, "bara");

// Find temperature that gives same volume at new pressure
ops.PVflash(V_target, "m3");
System.out.println("Temperature for same V at new P: " + fluid.getTemperature("C") + " °C");
```

**Thermodynamic derivative:**
$$\left(\frac{\partial V}{\partial T}\right)_P$$

---

### VH Flash (Volume-Enthalpy)

Given volume and enthalpy, find temperature, pressure, and phase split. Used for:
- Dynamic simulations
- Closed system energy balances

**Method signatures:**
```java
void VHflash(double Vspec, double Hspec)
void VHflash(double V, double H, String unitV, String unitH)
```

The solver accepts an equilibrium state when both the scaled volume and enthalpy errors are
at most $10^{-8}$. Volume is scaled by the specified total volume. The enthalpy scale is the
larger of the absolute target enthalpy and 1 J per mole of feed. Failure to close both
specifications raises `IllegalStateException`.

For nonreacting PR and SRK fluids, a single-phase predictor uses EOS derivatives and a full
TP flash verifies the solution. In a vapor–liquid split, the solver differentiates the
equilibrium phase amounts and compositions with respect to temperature and pressure to calculate
volume and enthalpy slopes. Zero-mole components retain their slots and transfer zero moles.
If these derivatives are unavailable or the step fails to reduce the residual, the
multiphase solver computes the slopes from independent TP flashes.

**Example:**
```java
ops.VHflash(0.5, -50000.0, "m3", "J");
```

---

### VU Flash (Volume-Internal Energy)

Given volume and internal energy, find temperature, pressure, and phase split. Critical for:
- Dynamic vessel simulations
- Depressurization calculations
- Blowdown modeling

**Method signatures:**
```java
void VUflash(double Vspec, double Uspec)
void VUflash(double V, double U, String unitV, String unitU)
void VUflash(double V, double U, String unitV, String unitU,
             boolean warmStartInitialization, double solutionEnergyTolerance)
```

The six-argument overload is an opt-in multicomponent contract. Its finite positive relative
internal-energy tolerance decides whether the ordinary optimized VU iterate is accepted or the
detached recovery and constant-volume polish continue. It uses the same phase-summed
`SystemInterface.getInternalEnergy()` value that equipment validates and never changes the
specified volume or energy. The pure EOS-CG solver rejects a non-default explicit tolerance with
an unsupported-operation diagnostic. The solver for other pure components always closes both
specifications to 1e-7 and rejects only a tighter tolerance.

**Pure components.** A pure fluid is either in one phase, with independent pressure and
temperature, or boiling, where the pressure follows from the temperature. `VUflashSingleComp`
solves the first case with a Newton iteration on pressure and temperature, and the second along
the saturation line. There the energy gives the vapour fraction at each pressure, and the volume
decides the pressure. A state is returned only when it is stable and has the specified volume and
energy. Otherwise the flash throws an `IllegalStateException` and resets pressure and temperature.
There is no solid phase in this flash: an energy that needs dry ice or ice gives the exception.
The reference-EOS saturation recovery uses the direct fixed-pressure saturation solution when
one is available. For pure CO2 with Span–Wagner, this inverts the same vapor-pressure ancillary
as the TV flash; volume and energy still have to satisfy their original acceptance tolerances.

**Example - Dynamic depressurization:**
```java
SystemInterface fluid = new SystemSrkCPAstatoil(300.0, 100.0);
fluid.addComponent("methane", 0.9);
fluid.addComponent("CO2", 0.1);
fluid.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.TPflash();

// Initial state
fluid.init(2);  // Initialize caloric derivatives before reading internal energy
double V0 = fluid.getVolume("m3");
double U0 = fluid.getInternalEnergy("J");

// Simulate adiabatic expansion (U constant, V increases)
double V_new = V0 * 2.0;  // Volume doubles
ops.VUflash(V_new, U0, "m3", "J");

org.apache.logging.log4j.LogManager.getLogger("VU example").info("New T: {} C, new P: {} bara",
    fluid.getTemperature("C"), fluid.getPressure("bara"));
```

This example is executed by
`VUCaloricStateQualificationTest.documentedExpansionUsesInitializedInternalEnergy`.

`OptimizedVUflash` initializes caloric properties at level two after each TP
flash and reuses that state in the next iteration. Volume, Cp and temperature/pressure
derivatives require level two; the VU update does not consume composition-derivative
matrices. Returned enthalpy and internal energy therefore refer to the final
TP state, rather than caloric caches retained from a preceding iterate.

The main solve keeps its update equations, damping, bounds and stopping
criteria. If it has not found a new best volume/energy residual for 25
iterations it stops, and it always returns its best iterate rather than its
last one. If that iterate does not meet the acceptance criterion, the
fallback stages run cheapest first:

1. **Detached equilibrium recovery**: a two-variable Newton step on pressure
   and temperature from the incoming state. Its slopes come from independent
   cold TP equilibria, so they include changes in phase fractions and
   composition. The system is left untouched unless the recovered state meets
   the acceptance criterion. It iterates towards the polish tolerances, but if
   it stalls at the TP-flash noise floor or reaches its iteration limit, the
   best state is still accepted when it meets the criterion.
2. **Constant-volume polish**: a bracketing pressure search for the volume,
   nested in a secant search on temperature for the energy. It is the most
   robust stage and the most expensive one (128 and 190 TP flashes in the
   two failed three-phase separator solves measured below).

Inner TP flashes retain the specified component inventory when a trace phase
is removed. `wasEquilibriumRecoveryUsed()`, `getEquilibriumRecoveryFlashCount()`
and `wasEquilibriumPolishUsed()` report which stage closed a solve. A zero
count means the ordinary Newton solve closed it.

`OptimizedVUflash` reuses one inner TP operation for every trial state. It
discards that operation's cached second-order Newton solver before each trial
(`Flash.discardSecondOrderSolver()`), so each inner result is independent of
the previous trial. Without this, the first Newton step of a trial re-applied
the previous trial's phase split. In a three-phase separator state this merged
gas and oil into a higher-Gibbs-energy state, the VU iteration cycled between
two- and three-phase states for all 100 iterations, and the fallbacks did the
work the ordinary solve should have done (equinor/neqsim#5036).

Solver reset and phase-stability recovery are separate concerns. A fresh inner
TP flash must not depend on the preceding trial, while its stability analysis
must still find the lowest-Gibbs phase topology. For methane-rich hydrocarbon
feeds in an unconstrained cubic-EOS flash below 50 bar, strongly separated
Wilson sums can trigger up to five supplementary tangent-plane trials. A
non-trivial trial with negative reduced TPD supplies a liquid composition.
The solver withdraws a feasible liquid amount from the feed and relaxes the
material-balanced split with a fresh Gibbs-energy Newton solve. Near numerical
resolution, the line search uses a decrease in the fugacity residual to
distinguish steps with indistinguishable Gibbs energies. Only a
distinct, normalized split with closed component balances, equal fugacities,
and lower Gibbs energy supplies K-values to the ordinary TP iteration. This
recovers the UMR-PRU methane/ethane/n-pentane/nC16 TV endpoint in a newly
constructed TP flash.

**Measurement behind the stage order (2026-11-16).** The cases were:

- 118 TP-flash targets started 25–40 bar or 30–40 K away: a three-phase
  hydrocarbon–water fluid, a gas condensate, an SRK-CPA water system and a
  near-bubble-point oil;
- a 300-step three-phase vessel trajectory with random inventory and energy
  changes.

Each configuration converged on every case, with the same accuracy. In the
final configuration no fallback was needed:

| Configuration | 118 offset cases | 300-step vessel run | Fallback stage runs |
| --- | --- | --- | --- |
| Before: polish first, no stagnation exit, stale inner Newton state | 9.8 s, worst 3.0 s | 6.3 s, worst 1.4 s | 18 |
| After: inner solver discarded, stagnation exit, recovery first | 2.5 s, worst 0.16 s | 3.4 s, worst 0.13 s | 0 |

With the stale inner state forced back in, running recovery before polish
alone cut the 118 offset cases from 12.5 s to 7.6 s (worst 3.9 s to 0.94 s),
and the polish was never needed.

Applications requiring stricter volume/energy closure must check both residuals
and refine explicitly, as in the [coupled release inventory](../process/safety/coupled-release-inventory).
`VUCaloricStateQualificationTest` checks independently configured SRK/PR,
classical/HV gas, hydrocarbon-liquid and methanol/water cases, two finite-difference
steps, inventory scaling and fresh/repeated/changed/returned targets. Its extensive
native identities use the default $10^{-10}$ bound per mole, explicitly scaled
with inventory; independent volume/energy derivative differences use a declared
$10^{-5}$ mixed scale. These are numerical model checks, not experimental parameter
qualification or a guarantee of strict VU convergence.

---

### VS Flash (Volume-Entropy)

Given volume and entropy, find temperature, pressure, and phase split.

**Method signatures:**
```java
void VSflash(double Vspec, double Sspec)
void VSflash(double V, double S, String unitV, String unitS)
```

Without units, the volume is in NeqSim internal units (1e-5 m3, as `getVolume()` returns it) and the entropy in J/K,
both for the whole system.

The returned state always has the volume and entropy that you asked for, within a relative error of $10^{-6}$. If no such
state is found, the flash throws `IllegalStateException` and the fluid keeps its temperature and pressure. A volume that is
not positive, or a value that is not finite, gives `IllegalArgumentException`.

A mixture is first solved with Newton steps in temperature and pressure. If they stop, for example where the first gas
bubble appears, the internal energy is searched instead: at constant volume $(\partial S/\partial U)_V = 1/T$, so the
entropy always rises with the energy and the answer can be bracketed. A pure component always uses this search, because
its pressure follows from the temperature while it boils. There is no solid phase, so pure CO2 that expands
to below its triple point (5.2 bara) gives an error.

---

## Q-Function Flash Methodology

Several flash types in NeqSim use the Q-function methodology described by Michelsen (1999). This approach is particularly effective for state function specifications (entropy, enthalpy, internal energy, volume) where the flash must solve for temperature and/or pressure.

### Theory

The Q-function method uses a nested iteration approach:
1. **Outer loop**: Newton iteration on the state function residual (e.g., $S - S_{spec}$)
2. **Inner loop**: TP flash to determine phase equilibrium at each T,P guess

The key advantage is that the inner TP flash handles all the phase equilibrium complexity, while the outer loop only needs to adjust T or P based on the state function derivative.

### Thermodynamic Derivatives

The Q-function flashes use analytical thermodynamic derivatives computed via `init(3)`:

| Flash | Specification | Solved | Derivative Used |
|-------|--------------|--------|-----------------|
| TSflash | T, S | P | $\left(\frac{\partial S}{\partial P}\right)_T = -\left(\frac{\partial V}{\partial T}\right)_P$ |
| THflash | T, H | P | $\left(\frac{\partial H}{\partial P}\right)_T = V - T\left(\frac{\partial V}{\partial T}\right)_P$ |
| TUflash | T, U | P | $\left(\frac{\partial U}{\partial P}\right)_T = -T\left(\frac{\partial V}{\partial T}\right)_P - P\left(\frac{\partial V}{\partial P}\right)_T$ |
| TVflash | T, V | P | $\left(\frac{\partial V}{\partial P}\right)_T$ |
| PVflash | P, V | T | $\left(\frac{\partial V}{\partial T}\right)_P$ |
| VUflash | V, U | T, P | Damped T/P updates using a diagonal approximation; coupled-step and phase-transition qualification is tracked in [#4579](https://github.com/equinor/neqsim/issues/4579) and [#4583](https://github.com/equinor/neqsim/issues/4583) |
| VHflash | V, H | T, P | 2D Newton with $\frac{\partial H}{\partial T}$, $\frac{\partial H}{\partial P}$, $\frac{\partial V}{\partial T}$, $\frac{\partial V}{\partial P}$ |
| VSflash | V, S | T, P | 2D Newton with equilibrium slopes of $V$ and $S$; falls back to $\left(\frac{\partial S}{\partial U}\right)_V = \frac{1}{T}$ |

### Implementation Pattern

All Q-function flashes follow a similar pattern:

```java
// Example: TH flash pseudocode
public double solveQ() {
    do {
        system.init(3);  // Calculate derivatives

        double residual = system.getEnthalpy() - Hspec;

        // Analytical derivative: (dH/dP)_T = V - T*(dV/dT)_P
        double V = system.getVolume();
        double T = system.getTemperature();
        double dVdT = -system.getdVdTpn();  // Note sign convention
        double dHdP = (V - T * dVdT) * 1e5;  // Convert to J/bar

        // Newton step with damping
        double deltaP = -factor * residual / dHdP;

        nyPres = oldPres + deltaP;
        system.setPressure(nyPres);
        tpFlash.run();

    } while (error > tolerance && iterations < maxIter);
}
```

### NeqSim Sign Conventions

Note the sign conventions used in NeqSim for thermodynamic derivatives:
- `getdVdTpn()` returns $-\left(\frac{\partial V}{\partial T}\right)_P$
- `getdVdPtn()` returns $\left(\frac{\partial V}{\partial P}\right)_T$

### References

1. Michelsen, M.L. (1999). "State function based flash specifications." *Fluid Phase Equilibria*, 158-160, 617-626.
2. Michelsen, M.L. and Mollerup, J.M. (2007). *Thermodynamic Models: Fundamentals & Computational Aspects*, 2nd Edition. Tie-Line Publications.

---

## Saturation Calculations

### Bubble Point

Calculate the bubble point (onset of vaporization) at a given temperature or pressure.

Saturation calculations throw `IsNaNException` when no valid finite, positive solution is
obtained or the solver reports a supercritical outcome. Pure-component domain checks can
instead throw `IllegalStateException` before iteration: pressure saturation requires
temperature below the component's critical temperature, and temperature saturation requires
pressure below its critical pressure. Equality is rejected because a critical point is not
a distinct vapor/liquid saturation pair. The derivative bubble-pressure, hydrocarbon
dew-pressure and non-derivative bubble-temperature operations perform these checks before
changing the fluid. The boolean bubble-pressure facade wraps the cause in `IsNaNException`;
the hydrocarbon dew-pressure and bubble-temperature facades propagate `IllegalStateException`.
Facade initialization can still change phase bookkeeping before a direct-operation check.
These checks do not impose a pure-component threshold on mixtures. The three operations
retain the existing bubble-pressure solver's SAFT exemption because database critical
constants can differ from the selected SAFT model's critical point; this exemption is not
a qualification of SAFT saturation or iterative supercritical-result handling.

For a non-SAFT pure fluid, hydrocarbon dew pressure uses the same saturation-pressure
solve as ordinary dew pressure and bubble pressure, then restores the dew-point phase
fractions. This avoids a separate pure-fluid HC iteration returning an unconverged result.

The domain checks do not qualify the iterative result below the critical limit. A current-master
methane probe starting at 150 K and 99% of its critical pressure returned identical vapor and
liquid volume roots; equal fugacity coefficients from that identical root do not establish
saturation. Near-critical root recovery and post-iteration acceptance remain tracked in
[#4076](https://github.com/equinor/neqsim/issues/4076). An exception leaves an unsolved in-place
fluid, which must not be consumed as a valid result.

A warm starting state can make
the bubble-temperature iteration collapse to equal vapor and liquid compositions. For a
nonreactive mixture with valid critical properties, the solver then tries one bounded
restart from a Wilson bubble-temperature estimate. Wilson values only initialize the
iteration; the selected EOS still determines the final equilibrium. A failed restart
remains an error, so callers such as total condensers cannot silently use the trivial root.
The non-derivative bubble-pressure solver similarly retries a trivial mixture root from
half the Wilson pressure estimate. For nonreactive SRK and PR mixtures close to
critical conditions this can fall outside the two-root region. If that retry
fails, the solver tries the full Wilson pressure once. A trivial dew-pressure
root can likewise trigger one retry from the reciprocal Wilson sum. Both
operations still require EOS convergence.

For nonreactive mixtures without water and ions, `bubblePointTemperatureFlash()` and
`dewPointTemperatureFlash()` check every answer with a TP flash on each side. The number of
phases must change there, and the new phase must be a gas at a bubble point and a liquid at a
dew point. If the direct solver fails this check from the present temperature and from the
Wilson estimate, the boundary is searched with TP flashes from the hot side. The answer does
not depend on the start temperature:

- The dew point is the hot end of the two-phase region. A dense gas can have a second, colder
  dew point at the same pressure. It is not returned.
- A liquid has no dew point. When a cold liquid splits into two liquids, for example methane with
  CO2 or H2S below about 200 K, that temperature is not returned. A gas of 97 % methane and 3 % CO2
  at 46 bara (SRK) has its dew point at 193.15 K, and the split is at 115.96 K. This rule is not used
  with alcohols or glycols in the fluid, because their liquid can also separate from liquid CO2.
- The bubble point is the cold end of the same region.
- When the point does not exist, for example above the cricondenbar, the call throws
  `IsNaNException` and the fluid keeps its start temperature. See
  [When there is no dew point](#when-there-is-no-dew-point).
- Very close to the critical pressure the region can be narrower than the search step of 3 % in
  temperature. A dew point is then searched where the gas becomes a liquid. The call can still throw
  although a point exists. It never returns an unchecked one.

Other mixtures are solved without this check. With water in the fluid, the dew temperature call
returns the water dew point, also when hydrocarbon liquid forms at a higher temperature.
The derivative solver `dewPointTemperatureFlash(true)` refuses a liquid feed and a copy of the feed
as new phase, but has no check with TP flashes. It can return a colder boundary.

**Temperature flash (find T at given P):**
```java
void bubblePointTemperatureFlash()
```

For a pure fluid, equal compositions and a K value of one cannot distinguish saturation
from two copies of a single phase. The bubble and dew temperature calls check that the
vapor molar volume exceeds the liquid molar volume and that both fugacities agree at
the final temperature. If this check fails, the solver retries once from the Wilson
estimate. An unresolved root is reported as a failed flash. For example, pure SRK
propane at 30.63 bara gives about 351.34 K. A separate `bubblePointPressureFlash(false)`
at that temperature should recover 30.63 bara.

**Pressure flash (find P at given T):**
```java
void bubblePointPressureFlash()
void bubblePointPressureFlash(boolean derivatives)
```

The derivative pressure solver retries with successive substitution if its pressure step is
invalid or its final composition fails the bubble-point closure check.

Close to the critical temperature, gas and liquid roots exist together only in a narrow
pressure range, and successive substitution from outside that range ends with two equal
phases. For nonreactive mixtures without water and ions, the pressure calls then search with
TP flashes from the Wilson estimate and solve the bubble point from the two-phase state next
to the boundary. The start pressure is not used. For example, `SystemPrEos` with 98 mol% CO2
and 2 mol% nitrogen gives 71.32 bara at 25 °C from start pressures of 1 to 300 bara.

- The call throws `IsNaNException` when no bubble point is found. This is correct above the
  critical temperature of the mixture, where the upper boundary is a dew point.
- Within about 1 K of the critical temperature the call can also throw although a bubble
  point exists. `calcPTphaseEnvelope()` traces the curve through that range.
- The search ends at 1000 bara. It costs from a few milliseconds to some tenths of a second,
  and only runs when the fast solver has failed.
- An answer of the fast solver is not checked with a TP flash. At low temperature, where two
  liquids can form, check the number of phases on both sides.

All three pressure calls (no argument, false or true) first ask the model for a direct solution.
For a pure component in standard GERG-2008, the Wilson estimate initializes a pressure
iteration. Equality of the liquid and vapor fugacities determines saturation. Both density
roots must be distinct and mechanically stable. The pressure iteration uses
$d\ln(\phi_l/\phi_v)/d\ln P=Z_l-Z_v$ at fixed temperature. If both density requests
reach the same root, its confirmed type guides bisection.

For pure CO2 in `SystemSpanWagnerEos`, the pressure comes from the Span–Wagner
vapor-pressure ancillary used by the phase selector. Its range is 216.592 K up to,
but excluding, 304.1282 K. The reported pressure follows the correlation, so the
two EOS fugacities agree to the accuracy of that correlation. At saturation both
roots are retained, with an incipient gas mole fraction of 1e-10. Very near the
critical point, a reference model can raise `IsNaNException` when it cannot resolve
separate roots. The Span–Wagner fixed-pressure temperature flash inverts this same ancillary
within the liquid-vapor range; other temperature flashes and mixture pressure flashes retain
their existing routes.

For pure CO2 in `SystemEOSCGEos`, the same ancillary supplies the initial pressure.
The solver then corrects the pressure with EOS-CG fugacities using the log-pressure
derivative above. It requires distinct, mechanically stable vapor and liquid roots.
For example, at 28 °C the result is about 68.908 bara. A single liquid root returned
for both phase requests cannot establish coexistence. Other EOS-CG components and
mixtures use the general pressure solver.

For a pure component in SRK and PR, `CubicPureSaturation` solves the two roots exactly.
Every other model (CPA, electrolyte CPA, PC-SAFT, SAFT-VR Mie, volume-corrected cubics,
EOS-CG and so on) uses a bracketed search on $\ln P$ that starts from the Wilson estimate.
A trial pressure with two density roots gives a Newton step from the fugacity difference.
A trial with one root only moves the bracket: a dilute root means that the pressure is too
low, a dense root that it is too high. The pressure is returned only when the two roots are
separate, mechanically stable, satisfy the pressure equation and have equal fugacity. If the
model has no such pressure, the call throws `IsNaNException` and restores the pressure the
fluid had before the call. This happens for example when a model has no parameters for the
component, or close to the critical point when the critical temperature of the model is
below the database value. The dew-pressure call uses the same search for a pure component.

The result is the vapor pressure of the selected model. For propane at 340 K, where the
reference value is 24.31 bara, CPA gives 23.95 bara, PC-SAFT 24.32 bara and
`SystemRKEos` 26.04 bara. `SystemSrkPenelouxEos` gives the same vapor pressure as
`SystemSrkEos`, 24.65 bara, because its correction only shifts the volume.

**Example:**
```java
SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
fluid.addComponent("propane", 0.5);
fluid.addComponent("n-butane", 0.5);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

// Find bubble point pressure at 25°C
fluid.setTemperature(298.15, "K");
ops.bubblePointPressureFlash();
System.out.println("Bubble point pressure: " + fluid.getPressure("bara") + " bara");

// Find bubble point temperature at 5 bar
fluid.setPressure(5.0, "bara");
ops.bubblePointTemperatureFlash();
System.out.println("Bubble point temperature: " + fluid.getTemperature("C") + " °C");
```

---

### Dew Point

Calculate the dew point (onset of condensation) at a given temperature or pressure.

**Temperature flash:**
```java
void dewPointTemperatureFlash()
void dewPointTemperatureFlash(boolean derivatives)
```

**Pressure flash:**
```java
void dewPointPressureFlash()
```

#### When there is no dew point

A mixture has a dew point pressure only up to the cricondentherm, and a dew point temperature only up
to the cricondenbar. Above that limit the calls throw `NoDewPointException`. Another start value or
tolerance does not help. The exception extends `IsNaNException` and gives the limit:

<!-- flash-guide-no-dew-java:start -->
```java
SystemInterface gas = new SystemSrkEos(255.0, 10.0);
gas.addComponent("methane", 0.90);
gas.addComponent("ethane", 0.06);
gas.addComponent("propane", 0.04);
gas.setMixingRule("classic");
double cricondentherm = Double.NaN;
try {
  new ThermodynamicOperations(gas).dewPointPressureFlash();
} catch (NoDewPointException noDewPoint) {
  cricondentherm = noDewPoint.getLimitTemperature(); // 235.69 K
}
```
<!-- flash-guide-no-dew-java:end -->

All other failures are a plain `IsNaNException`, and the message says what is known:

| Message contains | Meaning |
|---|---|
| "is below the cricondentherm" or "is below the cricondenbar" | Two phases exist. The solver failed, or the region ends in bubble points |
| "a TP flash at ... did not give one phase" | The condition is above the calculated limit, but more than one phase was found |
| "Either the solver did not converge, or the fluid has no dew point" | The limit is not known |

The limit is not searched with water, methanol, ethanol, glycols, ions or reactions in the fluid,
because liquid can then form outside the hydrocarbon envelope. It is not searched above 40 components
either. `calcEnvelopeExtrema()` gives both limits before a series of dew point calculations.

#### Selecting the upper dew pressure of a dry gas condensate

An isotherm can cross the dew curve twice. During depletion from high pressure,
the first liquid appears at the **upper** crossing. The initial pressure passed
to `dewPointPressureFlash()` does not select the nearest crossing. For the
[80 °C SRK example](https://github.com/EvenSol/NeqSim-Colab/issues/417), a start
at 119 bara returns the lower crossing near 25.004 bara. On NeqSim 3.31.0 a
start at 140 bara raises an exception even though two crossings exist.

For the upper crossing, set the temperature on the fluid itself and use the
checked saturation search below. It works on a clone and requires no depletion
schedule or gas withdrawal. The pressure is in bara and the temperature in K.

<!-- flash-guide-upper-dew-python:start -->
```python
from neqsim import jneqsim

gas = jneqsim.thermo.system.SystemSrkEos(353.15, 140.0)
fractions = {
    "nitrogen": 0.010, "CO2": 0.020, "methane": 0.760, "ethane": 0.080,
    "propane": 0.050, "i-butane": 0.015, "n-butane": 0.020, "i-pentane": 0.010,
    "n-pentane": 0.010, "n-hexane": 0.010, "n-heptane": 0.008, "n-octane": 0.007,
}
for name, fraction in fractions.items():
    gas.addComponent(name, fraction)
gas.setMixingRule("classic")
gas.init(0)

cell = jneqsim.pvtsimulation.simulation.ConstantVolumeDepletion(gas.clone())
cell.setRefineSaturationConditions(True)
cell.calcSaturationConditions()
upper_bara = cell.getSaturationPressure()
assert abs(upper_bara - 120.292) < 0.01

# Independent phase checks for this mixture, just inside and outside the envelope.
for pressure, expected in [(120.29, {"gas", "oil"}), (120.30, {"gas"})]:
    sample = gas.clone()
    sample.setPressure(pressure, "bara")
    jneqsim.thermodynamicoperations.ThermodynamicOperations(sample).TPflash()
    phases = {str(sample.getPhase(i).getType()).lower()
              for i in range(sample.getNumberOfPhases())}
    assert phases == expected
```
<!-- flash-guide-upper-dew-python:end -->

The [CVD refinement](../pvtsimulation/depletion_pvt_generation.md) checks a
gas/oil-to-gas bracket and the incipient phase equilibrium. Its 10 bar scan can
miss a narrow two-phase interval. Use only for dry mixtures with a distinct
upper gas boundary below 1000 bara. If refinement fails, inspect the phase
envelope and phase identities before assigning a dew pressure. A failed scan
alone cannot rule out a dew point.


**Example:**

<!-- flash-guide-direct-dew-java:start -->
```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

public final class HydrocarbonDewPointExample {
  private HydrocarbonDewPointExample() {}

  public static void main(String[] args) throws IsNaNException {
    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("n-pentane", 0.01);
    gas.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(gas);
    operations.dewPointTemperatureFlash();
    double dewPointCelsius = gas.getTemperature("C");
    if (!Double.isFinite(dewPointCelsius)) {
      throw new IllegalStateException("Hydrocarbon dew-point flash did not converge");
    }
  }
}
```
<!-- flash-guide-direct-dew-java:end -->

The example propagates `IsNaNException` and rejects a non-finite temperature. The same API calls and the
upper-dew pressure checks are exercised by
`DocExamplesCompilationTest.testFlashCalculationsGuideDewPointExamples()`.

---

### Water Dew Point

Calculate the water dew point (onset of water condensation).

The direct operation holds the feed gas composition fixed and solves water
fugacity equilibrium with a pure incipient condensed phase. It requires positive
water (or legacy MEG) content and positive finite absolute pressure, and throws
if no finite equilibrium can be bracketed or converged. Use the multiphase
operation for mixed aqueous phases. The GERG-water/ISO path uses an ice-based
correlation below freezing; distinguish this from liquid-water and hydrate
boundaries. See the [dew-point standards guide](../standards/dew_point_standards.md)
for validated and extended ranges, failure handling, and the trace-water
convergence correction.

With Statoil CPA, every component other than water sits at a mole fraction of
$10^{-30}$ in the pure condensed reference phase. CO2 carries two solvation
sites, so its rows in the association Hessian of that phase are thirty orders of
magnitude smaller than the water rows. The Hessian is factorized without
pivoting, which is insensitive to the row scale and keeps the water phase on its
liquid volume root at every trial temperature. A gas with 2 mol% CO2 and 50 ppm(mol) water converges from 20
to 200 bara (`WaterDewPointConvergenceTest.cpaGasWithCo2ConvergesAtHighPressure`,
2026-11-29). NeqSim builds without this correction throw `IllegalStateException`
for the same gas from about 80 bara; their results at lower pressure are
unchanged.


**Methods:**
```java
void waterDewPointTemperatureFlash()
void waterDewPointTemperatureMultiphaseFlash()  // For complex systems
```

**Example:**
```java
SystemInterface wetGas = new SystemSrkCPAstatoil(298.15, 80.0);
wetGas.addComponent("methane", 0.95);
wetGas.addComponent("water", 0.05);
wetGas.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(wetGas);
ops.waterDewPointTemperatureFlash();

System.out.println("Water dew point: " + wetGas.getTemperature("C") + " °C");
```

**Brines in the multiphase flash.** With `setMultiPhaseCheck(true)` the flash finds the phases of the ion-free
fluid, returns the ions to the aqueous phase and then re-equilibrates the molecular components. Two cases skipped
that last step before 2026-11-29 and returned phases with unequal fugacities:

| Case | Before | Now |
|---|---|---|
| Brine with Ca2+ or Mg2+ (any electrolyte equation of state). CO2 10 mol, water 48.9 mol, Na+ 1.49, Ca2+ 0.23 mol and chloride at 275 K and 200 bara, CPA-MM | CO2 fugacity 40.5 bara in the CO2 phase and 70.5 bara in the brine | 40.5 bara in both |
| Same case, `SystemElectrolyteCPAstatoil` | 40.5 and 41.1 bara | 40.5 bara in both |
| `setHydrateCheck(true)` with ions and a liquid CO2 or oil phase. CO2 and 15 wt% NaCl at 272 K and 100 bara, CPA-MM | 30.7 and 59.9 bara | 30.7 bara in both |

The aqueous fugacity coefficient of a divalent ion is 1e-200 to 1e-305 and its reciprocal squared overflows in the
phase-fraction equations. The solver now divides the coefficients of each confined ion by the smallest aqueous
value, which leaves the equations unchanged. Recalculate gas solubility in CaCl2 or MgCl2 brines and hydrate
temperatures of brines with a liquid CO2 phase from earlier builds: for CPA-MM the hydrate temperature of CO2 in
15 wt% NaCl at 195 bara rose by 2.4 K.

Three further cases returned a wrong phase set before 2026-11-29. Feed for the first two: methane 40, ethane 4,
propane 2 mol per kg water, with n-heptane 4 and nC10 4 mol where oil is mentioned.

| Case | Before | Now |
|---|---|---|
| `SystemElectrolyteCPAstatoil`, gas, oil and brine. 3.5 wt% NaCl at 40 °C and 50 bara (7 of 20 states tested, most with MEG or low salt) | gas and aqueous phase; the "gas" of 123 kg/m3 held the oil | gas (38 kg/m3), oil (643 kg/m3, phase fraction 0.103) and aqueous phase |
| `SystemElectrolyteCPAstatoil`, oil and brine without gas. n-heptane 10 mol, water 55.5 mol, 15 wt% NaCl at 300 K and 100 bara | oil, brine and a salt-free water phase (fraction 0.0014); water fugacity 0.0379 bara in the oil against 0.0338 bara in the brine | oil and brine, 0.0338 bara in both |
| `SystemPitzer`, gas and brine without oil. 10 wt% NaCl at 200 bara and 289, 293 or 294 K | `IllegalStateException: Hybrid EOS-GE TPflash did not produce an acceptable state` | gas and aqueous phase |

In the first case the stability analysis tries pure-component trials in a fixed order and stops at the first unstable
one. Water comes before the heavy hydrocarbon; its trial duplicated the aqueous phase and was rejected, and the
hydrocarbon trial was never evaluated. For non-reactive brine with light and heavy hydrocarbons, the solver now skips a
duplicate aqueous trial before adding it and continues to the next candidate. In the second case a
vapour trial converged to a copy of the ion-free aqueous phase and only one copy received the ions; identical aqueous
phases are now merged before the ions are returned. In the third case ethane and propane keep the oil role of the
hybrid flash active although no hydrocarbon liquid exists. The oil object converged to the gas root, the split between
two identical phases is undetermined and the solver residual stayed at 5e-7 to 5e-6; identical gas and oil phases
are now merged, so a dry gas over brine reports one hydrocarbon phase.

`SystemPitzer`, `SystemDesmukhMather` and `SystemKentEisenberg` use a cubic equation for gas and oil and an activity
model for the aqueous phase. In builds before 2026-12-29 (3.32.0 and earlier included) liquid water could end in the
cubic equation. The cases below are for `SystemPitzer` with 1 mol/kg salt at 25 °C.

| Case | Before | Now |
|---|---|---|
| KCl brine without gas, 1 to 100 bara, no multiphase check | one phase from the cubic equation, labelled gas or aqueous, with ion activity coefficients 0.98 to 1.00 | the Pitzer phase, 0.604 |
| NaCl brine with 0.01 mol CO2 at 50 bara, with the multiphase check | 79 % of the feed as a "gas" of pure liquid water | one aqueous phase |
| NaCl brine with 30 mol H2S at 100 bara, with the multiphase check | one aqueous phase with 34 mol% H2S | liquid H2S and brine with 3.2 mol% H2S |

Without the multiphase check, a boiling or oversaturated brine now also gets its second phase. A brine that boils dry,
such as 1 mol/kg NaCl at 150 °C and 1 atm, has no solution without solid salt: the multiphase check throws, and the
ordinary flash logs a warning. Fluids with reactions, solids or forced phase types keep the earlier path.
Recalculate electrolyte CPA results for gas, oil and brine that report two phases.

Basis of these changes:

| Change | Basis |
|---|---|
| Fugacity coefficients of a confined ion divided by their smallest aqueous value | The phase-fraction objective $Q = \sum_k \beta_k - \sum_i z_i \ln \sum_k \beta_k/\varphi_{ik}$ changes by a constant when all $\varphi_{ik}$ of one component are multiplied by the same factor; gradient, Hessian and compositions are unchanged |
| Molecular components re-equilibrated after the ions are returned, also with the hydrate check | Phase equilibrium requires equal fugacity of every component present in several phases |
| Duplicate aqueous trials skipped during pure-component stability analysis | A trial that converges to an existing phase gives no information about hydrocarbon liquid candidates |
| Identical phases merged (aqueous duplicates, gas and oil of the hybrid flash) | Two phases with the same composition and molar volume are one phase; the Hessian of $Q$ is singular along their exchange |

The restored ionic split uses the bounded phase-fraction step and refreshes fugacity coefficients before updating the
compositions. The CO₂–KCl reference tests cover gas-phase retention and confinement of K⁺ and Cl⁻ to the aqueous phase.

The 2026-11-30 Newton-step refinement candidate permits a full step for restored ionic two- and three-phase splits
when every phase stays comfortably inside its bounds. Phase initialization after updating the system phase fractions
must be retained: the phase objects and their mole inventories are consumed by the subsequent equilibrium update.
An earlier candidate that omitted this initialization failed the KAMPS-008 concentrated CO₂–KCl ion-confinement
regression. Requalification of the corrected candidate, including the existing KCl assessments, gas/oil/brine
fugacity equality and fresh timings, is required before claiming a performance improvement.

---

### Hydrocarbon Dew Point

At the specified temperature, solve for the pressure where a hydrocarbon liquid first appears
from the vapor. For a nonreactive mixture, an unsuccessful trial can be retried from a Wilson
dew-pressure estimate. The dispatcher raises an exception if it cannot establish a dew point.

```java
void dewPointPressureFlashHC()
```

Above the cricondentherm it throws `NoDewPointException`, as described in
[When there is no dew point](#when-there-is-no-dew-point).

---

## Special Flash Types

### Solid Phase Flash

For systems with potential pure-component solid precipitation, such as sulfur or ice.

```java
void TPSolidflash()
void PHsolidFlash(double Hspec)
void freezingPointTemperatureFlash()
```

`TPSolidflash()` retains the components selected with `setSolidPhaseCheck(String)`.
Without an enabled solid selection it checks all components. Its `SolidFlash1`
solver supports one pure solid alongside the fluid phases and rejects multiple
precipitating candidates with `UnsupportedOperationException` before adding a solid
phase. `PHsolidFlash` returns fluid and solid together
for a pure component on its freezing or sublimation line, see
[solid enthalpy and density](empirical_solid_fugacity.md#enthalpy-entropy-heat-capacity-and-density).
With `setSolidPhaseCheck("CO2")` or `setSolidPhaseCheck("water")` on the fluid, `TPflash`, `PHflash` and `PSflash`
look for that solid too, for pure components and for mixtures. Process equipment uses these flashes, so the dry ice
after a CO2 let-down is found in a process as well. Pure CO2 through a valve from 15 °C and 100 bara to 1.5 bara gives
-73.3 °C and 33 % dry ice, where a calculation without the check gives liquid CO2 at -81.2 °C, which cannot exist.

- Select one component. `setSolidPhaseCheck(true)` selects all, and more than one possible solid is not supported.
- Use `setMultiPhaseCheck(true)` for a mixture that can form two liquids, for example gas with water and oil.
- The isentropic step of an expander or compressor has the solid as well. Freezing releases heat,
  and an expander gives more power with it. For 1 kg/s of CO2 from 15 °C and 100 bara to 1.5 bara at 85 % isentropic
  efficiency, SRK gives 48.6 kW with dry ice and 40.3 kW without.
- The special entropy flashes of GERG-2008, Leachman and Vega have no solid.
- A separator does not separate a solid. It is left out of both outlets, and the mass balance of the separator is open.

`SolidFormationCheck.findExpected(fluid)` tells when ice or dry ice is missing in a result without the check. It compares
the fugacity of water and CO2 in the fluid with the fugacity of the pure solid. `ProcessValidator` reports the same as
`SOLID_EXPECTED`. PC-SAFT is not covered, and hydrate is not checked.

See the [sulfur precipitation guide](../chemicalreactions/sulfur_deposition_analysis.md#2-tpsolidflash--sulfur-solubility-and-precipitation)
for a selected-S8 example and component-balance checks.

For trace CO2 in LNG, explicitly select `setSolidPhaseCheck("CO2")`. Check
the solid fraction against the feed inventory and compare fluid and solid CO2
fugacities below the freezing onset. At ppm concentrations, even a small
absolute error in composition can leave a large relative fugacity error.
The scalar solve requires log-fugacity closure and continues bisecting while
the bracket has a representable interior point, subject to the iteration limit.

When precipitation leaves one fluid carrier phase, `SolidFlash1` solves the selected
component fugacity equality with a bracketed scalar solve and obtains the fluid fraction
from the non-solid component inventory. This path preserves every non-solid component and
gives the same conservative result when the calculation starts from a warm initialized
source clone. Gas and liquid cubic-EOS roots are bracketed separately, with the selected
root pinned during each fugacity trial. This prevents an initialization-dependent gas-to-liquid
root jump from appearing as a false solid-equilibrium crossing; the methane/CO2 regression at
180 K and 2 bara and nearby pressure/temperature cases retain the gas carrier, close component
inventory and close the CO2 gas/solid fugacity equality. It remains a one-pure-solid equilibrium model; the calculation does not
represent simultaneous solids, particle transport or precipitation kinetics.

The answer for a mixture is checked with one flash of the fluid that is left. When the feed is not closed, the fugacities
differ, or a liquid phase is lost, the amount of solid is searched again with a full fluid flash for each trial. The
fugacity of a component in a stable fluid falls when more of it is taken out, so only one amount fits.

At the original single-fluid saturation boundary, an incipient solid below the existing
phase-fraction resolution is omitted only when the selected-component fugacity also
closes within the existing solver tolerance. This preserves the fluid inventory after
complete removal of precipitated solid. If neither pinned cubic root supplies a continuous
fugacity bracket, the flash throws instead of returning a component-deficient or
fugacity-unclosed state.

The empirical `ComponentSolid` model excludes methane using a large fugacity
coefficient (`1e30`). The returned coefficient and stored coefficient are identical,
so selecting methane cannot introduce an artificial zero-fugacity solid or destroy
the fluid split. This exclusion is a model limitation, not a methane melting-curve
prediction; do not use this model to assess cryogenic methane freezing.

As a regression example, SRK with mixing rule 2 for 0.30 mol methane and 0.70 mol
n-heptane at 333.15 K and 60 bara gives a gas fraction of approximately 0.09223165
and an oil fraction of 0.90776835. Selecting methane for the solid check retains
that gas/oil equilibrium with either fluid multiphase setting and conserves both
component inventories. `SolidCheckFluidEquilibriumTest` exercises this case,
nearby temperatures, repeated flashes and the separate `TPSolidflash()` route.

**Example - Wax precipitation:**
```java
SystemInterface oil = new SystemSrkEos(320.0, 10.0);
oil.addComponent("n-C20", 0.1);
oil.addComponent("n-C10", 0.9);
oil.setSolidPhaseCheck("n-C20");
oil.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(oil);
ops.freezingPointTemperatureFlash();
System.out.println("Wax appearance temperature: " + oil.getTemperature("C") + " °C");
```

---

### Critical Point Flash

Find the critical point of a mixture.

```java
void criticalPointFlash()
```

**Example:**
```java
SystemInterface mix = new SystemSrkEos(300.0, 50.0);
mix.addComponent("methane", 0.7);
mix.addComponent("ethane", 0.3);
mix.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(mix);
ops.criticalPointFlash();

System.out.println("Critical T: " + mix.getTemperature("K") + " K");
System.out.println("Critical P: " + mix.getPressure("bara") + " bara");
```

The fluid is set to one phase at the critical point; its amount is not changed. An
`IllegalStateException` is thrown if the composition has no critical point, and the
fluid is then left as it was.

**All critical points.** A mixture can have more than one critical point, or none:

```java
SystemInterface sourGas = new SystemSrkEos(300.0, 50.0);
sourGas.addComponent("methane", 0.5);
sourGas.addComponent("H2S", 0.5);
sourGas.setMixingRule("classic");

for (CriticalPointFlash.CriticalPoint point : new CriticalPointFlash(sourGas).findCriticalPoints()) {
  double temperature = point.getTemperature(); // K
  double pressure = point.getPressure(); // bara
  double volume = point.getMolarVolume(); // m3/mol, equation of state volume
  boolean stable = point.isStable(); // false if the fluid splits into other phases there
}
```

`criticalPointFlash()` uses the first stable critical point found from a reduced density
$B/v$ of 0.25. If all are unstable it uses the first one and logs a warning.

**Method.** Temperature and volume are the independent variables. With one mole of feed
$z$, the scaled Hessian of the Helmholtz energy is

$$B_{ij} = \delta_{ij} + \sqrt{z_i z_j}\, \left(\frac{\partial^2 F}{\partial n_i \partial n_j}\right)_{T,V}$$

where $F$ is the residual Helmholtz energy divided by $RT$. A critical point satisfies

1. **Limit of stability:** the smallest eigenvalue $b$ of $B$ is zero.
2. **Cubic form:** $c$, the third derivative of the Helmholtz energy along
   $\Delta n_i = u_i \sqrt{z_i}$, is zero. $u$ is the eigenvector of $b$.

The solver follows the spinodal $b(T, v) = 0$ in reduced density, from 0.03 to 0.95, and
finds the sign changes of $c$. For a cubic equation of state with van der Waals mixing
rules, $b$ is a concave function of $a/T$ and not negative at infinite temperature, so each
volume has one spinodal temperature and a secant search in $1/T$ finds it from any starting
point. A tangent plane test decides whether a critical point is stable.

**Models.** The cubic equations, CPA, UMR-PRU, UMR-CPA and PC-SAFT are supported. PC-SAFT is
slower because its composition derivatives are numerical. Models that cannot be evaluated at
given temperature and volume (GERG-2008, EOS-CG, Span-Wagner, Leachman, Vega, Ammonia), or
whose second derivatives do not satisfy Euler's theorem (SAFT-VR Mie), give an
`UnsupportedOperationException`.

> **References:** Heidemann, R. A. and Khalil, A. M. (1980). "The calculation of
> critical points." *AIChE Journal*, 26(5), 769&ndash;779. Michelsen, M. L. (1984).
> "Calculation of critical points and phase boundaries in the critical region."
> *Fluid Phase Equilibria*, 16, 57&ndash;76.

---

### Gradient Flash

Calculate composition variation with depth (gravitational segregation).

```java
SystemInterface TPgradientFlash(double height, double temperature)
```

**Parameters:**
- `height`: Depth in meters
- `temperature`: Temperature at depth in Kelvin

The solver advances through 20 finite height/temperature increments. Each increment
matches component log fugacities with the gravitational chemical-potential change
and enforces composition normalization. Its Jacobian uses derivatives of **log**
fugacity coefficients directly; the derivatives must not be divided by the
fugacity coefficient again. Newton steps preserve positive compositions and
pressure, with a 50-iteration cap and explicit rejection of an unconverged or
nonfinite result. Returned properties correspond to the final accepted state.

The SRK and PR five-component reference in
`TPgradientFlashTest.reservoirGasGradientMatchesIndependentReference` is reproduced
independently with standard-library Python Decimal arithmetic at 60 and 80 digits
in `neqsim-process/src/test/resources/neqsim/thermodynamicoperations/flashops/gradient-cubic-reference/`.
It qualifies the implemented 20-step discretization; it is not a continuous-depth
integration or a thermal-diffusion (Soret) model.

---

### Phase Fraction Flash

Find conditions for a specified phase fraction.

```java
void constantPhaseFractionPressureFlash(double fraction)      // Find P at given vapor fraction
void constantPhaseFractionTemperatureFlash(double fraction)   // Find T at given vapor fraction
void TVfractionFlash(double Vfraction)                        // Volume fraction based
```

---

## Reference EoS Flash Methods

For high-accuracy calculations, NeqSim provides flash methods using reference equations of state.

### GERG-2008 Flashes

For natural gas systems with GERG-2008 accuracy:

```java
void PHflashGERG2008(double Hspec)
void PSflashGERG2008(double Sspec)
```

**Example:**
```java
SystemInterface gas = new SystemGERG2008Eos(280.0, 100.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.06);
gas.addComponent("CO2", 0.04);

ThermodynamicOperations ops = new ThermodynamicOperations(gas);
ops.TPflash();
double H = gas.getEnthalpy("J");

gas.setPressure(50.0);
ops.PHflashGERG2008(H);  // High-accuracy isenthalpic flash
```

### Leachman (Hydrogen) Flashes

For pure hydrogen systems:

```java
void PHflashLeachman(double Hspec)
void PSflashLeachman(double Sspec)
```

### Vega (CO₂) Flashes

For pure CO₂ systems:

```java
void PHflashVega(double Hspec)
void PSflashVega(double Sspec)
```

---

## Hydrate Calculations

NeqSim provides comprehensive calculations for gas hydrate formation, including multi-phase equilibrium with hydrate, inhibitor effects, and cavity occupancy calculations.

> **📚 Detailed Documentation:**
> - [Hydrate Models](hydrate_models) - Thermodynamic models (vdWP, CPA, PVTsim)
> - [Hydrate Flash Operations](../thermodynamicoperations/hydrate_flash_operations) - Complete flash API

### Hydrate TPflash

Calculate phase equilibrium including hydrate at given T and P:

```java
SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 5.0, 100.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.08);
fluid.addComponent("propane", 0.04);
fluid.addComponent("water", 0.03);
fluid.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.hydrateTPflash();

// Check phases: GAS, AQUEOUS, HYDRATE
fluid.prettyPrint();
```

### Gas-Hydrate Equilibrium (No Aqueous)

For systems with trace water where all water can be consumed by hydrate:

```java
SystemInterface fluid = new SystemSrkCPAstatoil(273.15 - 15.0, 250.0);
fluid.addComponent("methane", 0.9998);
fluid.addComponent("water", 0.0002);  // 200 ppm water
fluid.setMixingRule(10);

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.gasHydrateTPflash();  // Targets gas-hydrate equilibrium

// Result: GAS + HYDRATE phases (no AQUEOUS)
```

### Formation Temperature

```java
void hydrateFormationTemperature()
void hydrateFormationTemperature(double initialGuess)
void hydrateFormationTemperature(int structure)  // 0=ice, 1=sI, 2=sII
```

### Formation Pressure

```java
void hydrateFormationPressure()
void hydrateFormationPressure(int structure)
```

### Inhibitor Calculations

```java
void hydrateInhibitorConcentration(String inhibitor, double targetT)
void hydrateInhibitorConcentrationSet(String inhibitor, double wtFrac)
```

**Supported inhibitors:** MEG, TEG, methanol, ethanol

### Complete Example

```java
SystemInterface gas = new SystemSrkCPAstatoil(280.0, 100.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.05);
gas.addComponent("CO2", 0.02);
gas.addComponent("water", 0.03);
gas.setMixingRule(10);
gas.setHydrateCheck(true);

ThermodynamicOperations ops = new ThermodynamicOperations(gas);

// Calculate hydrate formation temperature
ops.hydrateFormationTemperature();
System.out.println("Hydrate formation T: " + gas.getTemperature("C") + " °C");

// Check if hydrate forms at 5°C
gas.setTemperature(273.15 + 5.0);
ops.hydrateTPflash();
if (gas.hasHydratePhase()) {
    System.out.println("Hydrate fraction: " + gas.getBeta(PhaseType.HYDRATE));
}
```

### Four-Phase Equilibrium (Gas-Oil-Aqueous-Hydrate)

```java
SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 4.0, 100.0);
fluid.addComponent("methane", 0.70);
fluid.addComponent("ethane", 0.08);
fluid.addComponent("propane", 0.05);
fluid.addComponent("n-hexane", 0.02);
fluid.addComponent("n-heptane", 0.05);
fluid.addComponent("water", 0.10);
fluid.setMixingRule(10);

ops.hydrateTPflash();
// Phases: GAS, OIL, AQUEOUS, HYDRATE
```

---

## Unit Handling

Most flash methods accept unit specifications for flexibility:

### Enthalpy Units (PH Flash)

| Unit | Description |
|------|-------------|
| `J` | Joules (total) |
| `J/mol` | Joules per mole |
| `J/kg` | Joules per kilogram |
| `kJ/kg` | Kilojoules per kilogram |

### Entropy Units (PS Flash)

| Unit | Description |
|------|-------------|
| `J/K` | Joules per Kelvin (total) |
| `J/molK` | Joules per mole-Kelvin |
| `J/kgK` | Joules per kg-Kelvin |
| `kJ/kgK` | Kilojoules per kg-Kelvin |

### Volume Units

| Unit | Description |
|------|-------------|
| `m3` | Cubic meters |
| (default) | cm³ for internal methods |

---

## Error Handling

Flash calculations can fail if:
- Conditions are outside valid range
- No solution exists (e.g., above critical point for saturation)
- Convergence not achieved

**Best practice:**
```java
try {
    ops.dewPointTemperatureFlash();
} catch (IsNaNException e) {
    System.err.println("No dew point found: " + e.getMessage());
}

// Check for valid result
if (Double.isNaN(fluid.getTemperature())) {
    System.err.println("Flash calculation did not converge");
}
```

---

## Best Practices

1. **Always initialize before flashing:**
   ```java
   fluid.init(0);  // Basic initialization
   ops.TPflash();
   fluid.init(3);  // Full thermodynamic initialization after flash
   ```

2. **Reuse ThermodynamicOperations:**
   ```java
   // Good - single instance
   ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
   for (double T : temperatures) {
       fluid.setTemperature(T, "K");
       ops.TPflash();
   }
   ```

3. **Clone fluids for independent calculations:**
   ```java
   SystemInterface fluid2 = fluid.clone();
   ThermodynamicOperations ops2 = new ThermodynamicOperations(fluid2);
   ```

4. **Check phase existence before accessing:**
   ```java
   if (fluid.hasPhaseType("gas")) {
       double gasRho = fluid.getPhase("gas").getDensity("kg/m3");
   }
   ```

5. **Use appropriate EoS for the application:**
   - Hydrocarbons: SRK or PR
   - Polar/associating: CPA
   - Natural gas (high accuracy): GERG-2008
   - CO₂ systems: CPA or Vega

---

## API Reference Table

| Method | Input Specs | Output | Use Case |
|--------|-------------|--------|----------|
| `TPflash()` | T, P | phases, compositions | General equilibrium |
| `PHflash(H)` | P, H | T, phases | Valves, heat exchangers |
| `PSflash(S)` | P, S | T, phases | Compressors, turbines |
| `PUflash(U)` | P, U | T, phases | Energy balance |
| `TVflash(V)` | T, V | P, phases | Fixed-volume systems |
| `TSflash(S)` | T, S | P, phases | Process analysis |
| `VHflash(V,H)` | V, H | T, P, phases | Dynamic simulation |
| `VUflash(V,U)` | V, U | T, P, phases | Blowdown, depressurization |
| `VSflash(V,S)` | V, S | T, P, phases | Isentropic vessel |
| `bubblePointTemperatureFlash()` | P | T_bubble | Evaporator design |
| `bubblePointPressureFlash()` | T | P_bubble | Vapor pressure |
| `dewPointTemperatureFlash()` | P | T_dew | Condenser design |
| `dewPointPressureFlash()` | T | P_dew | Dew point control |
| `waterDewPointTemperatureFlash()` | P | T_wdp | Gas dehydration |
| `hydrateFormationTemperature()` | P | T_hydrate | Hydrate prevention |
| `criticalPointFlash()` | - | T_c, P_c | Mixture critical |

---

## See Also

- [Fluid Creation Guide](fluid_creation_guide) - Creating thermodynamic systems
- [Mixing Rules Guide](mixing_rules_guide) - Configuring phase equilibrium models
- [Component Database Guide](component_database_guide) - Pure component parameters
- [Thermodynamic Operations](thermodynamic_operations) - Overview of operations

---

## References

1. Michelsen, M.L. & Mollerup, J.M. (2007). Thermodynamic Models: Fundamentals & Computational Aspects.
2. Rachford, H.H. & Rice, J.D. (1952). Procedure for Use of Electronic Digital Computers in Calculating Flash Vaporization.
3. Kunz, O. & Wagner, W. (2012). The GERG-2008 Wide-Range Equation of State for Natural Gases.
