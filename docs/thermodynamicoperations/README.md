---
title: "Thermodynamic Operations Package"
description: "Verified NeqSim Java examples for TP, PH, PS, reactive, saturation, solid-aware, and phase-envelope thermodynamic operations."
---

`ThermodynamicOperations` is the public facade for equilibrium calculations on a
NeqSim `SystemInterface`. It changes the attached fluid in place: set the known
state variables on the fluid, call an operation, and then read the solved state
from that same fluid.

## Units and initialization

- Constructors use kelvin for temperature and bara for pressure.
- Prefer unit-qualified setters such as `setPressure(30.0, "bara")`.
- Add all components and set the mixing rule before constructing the operations
  facade.
- Call `initProperties()` after an equilibrium calculation before reading
  transport properties such as viscosity or thermal conductivity.
- Extensive properties such as enthalpy and entropy depend on the amount of
  fluid in the system. Preserve the same system amount when using them as PH or
  PS flash targets.

## Verified state-flash example

The following Java 17 program exercises TP, PH, and PS flashes. The residual
checks demonstrate the constraints imposed by the PH and PS operations.

```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public final class StateFlashExample {
  private StateFlashExample() {}

  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.initProperties();

    double initialEnthalpy = fluid.getEnthalpy();
    fluid.setPressure(30.0, "bara");
    operations.PHflash(initialEnthalpy);
    if (Math.abs(fluid.getEnthalpy() - initialEnthalpy) > 1.0e-3) {
      throw new IllegalStateException("PH flash did not preserve enthalpy");
    }

    double initialEntropy = fluid.getEntropy();
    fluid.setPressure(70.0, "bara");
    operations.PSflash(initialEntropy);
    if (Math.abs(fluid.getEntropy() - initialEntropy) > 1.0e-6) {
      throw new IllegalStateException("PS flash did not preserve entropy");
    }
  }
}
```

## Common flash specifications

Common state flashes exposed by the facade include:

| Method | Fixed variables | Typical use |
| --- | --- | --- |
| `TPflash()` | Temperature, pressure | Equilibrium state at specified conditions |
| `TPflashSAFT()` | Temperature, pressure | Dedicated SAFT-VR Mie equilibrium |
| `TPflashSoreideWhitson()` | Temperature, pressure | Søreide–Whitson equilibrium with aqueous salinity iteration |
| `TPflashForModel()` | Temperature, pressure | Equilibrium for a fluid model supplied by the caller at runtime |
| `PHflash(H)` | Pressure, total enthalpy | Throttling and heat-duty calculations |
| `PSflash(S)` | Pressure, total entropy | Isentropic compression or expansion |
| `PUflash(U)` | Pressure, total internal energy | Pressure-constrained energy balance |
| `TVflash(V)` | Temperature, volume | Rigid-volume state calculation |
| `VUflash(V, U)` | Volume, total internal energy | Closed-vessel dynamic update |

`TVfractionFlash(fraction)` constrains the volume fraction of the first,
lightest phase. It is not a general molar vapour-fraction specification; inspect
the resulting phase types before interpreting the fraction.

## SAFT-VR Mie heat capacities

For associating fluids, the temperature derivatives use the full reduced
association Helmholtz energy with the site fractions solved at each perturbed
temperature and fixed volume. The phase reuses the two trial states for the
mixed derivative. The pressure and volume terms use SI volume internally.

Check single-phase heat capacities against the constant-pressure enthalpy
slope. At 300 K and 10 bara, the packaged water parameters give about
66 J/(mol K), compared with about 75 J/(mol K) from IF97. Use the water
reference formulation when accurate pure-water utility duties are required.
Agreement with the model's enthalpy slope does not establish experimental
accuracy for other associating fluids or mixtures.

## SAFT-VR Mie fugacities and composition derivatives

The derivatives with respect to density and composition are exact. Each term is
calculated as a truncated Taylor series in the packing fraction, so the value and
its derivatives come from one evaluation of the published formula. Only the
temperature derivatives and the second derivatives of the association term are
numerical differences.

In a mixture, the chain term of a component contains its own contact value, and a
component without association sites also changes the density of the association
integral. NeqSim versions without these two terms gave wrong fugacities for
mixtures with more than one chain molecule and for mixtures with water.

Limits for mixtures: the hard-sphere term is that of Carnahan and Starling for one
mean fluid, where Lafitte et al. (2013) use the mixture equation of Boublik and
Mansoori, and the perturbation terms use the mean of the pure diameters. The
Helmholtz energy of a mixture with segments of different size therefore differs
from the published model. There are no binary interaction parameters. Compare
phase equilibrium with measurements before use.

## PS flash convergence

`PSflash(S)`, the unit-qualified `PSflash(S, unit)` overload and `PSflash2(S)`
return only when the total entropy residual satisfies
`abs(Sactual - Sspecified) <= max(1e-7 * n, 1e-9 * abs(Sspecified))` J/K,
where `n` is the system amount in moles. Unit-qualified targets are converted to
total J/K before applying this criterion. The amount-scaled absolute tolerance
also applies when the target entropy is zero or negative. Pressure is preserved;
temperature and pressure must be finite and positive, and phase fractions must
be finite, bounded by zero and one, and normalized.

The temperature solver uses bounded Newton steps and a sign-changing bracket
across mixture phase boundaries. If progress stalls, it rebuilds the bracket with
cold TP flashes before checking the endpoint with a final cold TP flash. The
bracket trials each use a fresh TP-flash operation: disabling K-value warm starts
alone does not discard the operation's convergence history. Reusing that history
can make entropy evaluations with a trace liquid depend on earlier trials and
collapse the bracket away from the smooth equilibrium root. Each sign-changing
bracket uses secant interpolation for smooth roots and bisects at least every
third trial to guarantee progress. Rounded or out-of-bracket interpolants fall
back to bisection. Before the first sign change the warm solver uses bounded Newton
steps. Entropy acceptance is unchanged. The independent
endpoint check can reject a metastable homogeneous root even when
its entropy residual is small. Recovery then uses a fresh inner TP flash so
that its previous iteration history cannot reselect the rejected root. The
iteration first seeks the tighter `max(1e-8 * n, 1e-10 * abs(Sspecified))`
J/K residual. Only when a cold sign-changing bracket narrows to four floating-point
temperature spacings may the solver accept the best endpoint within the stated
postcondition (ten times the iteration tolerance). This handles inner TP-flash
resolution without stopping ordinary Newton iterations prematurely or accepting
a larger unresolved entropy discontinuity.
Pure-component two-phase states retain the tighter iteration tolerance and use
saturation temperature and an
entropy-based phase fraction, since temperature alone cannot span latent entropy
at a fixed pressure. This covers dense CO2 and CO2-rich mixtures crossing into
the two-phase region; it does not add solid CO2 equilibrium.

Non-finite entropy targets or invalid initial temperature, pressure or fluid
amount raise `IllegalArgumentException`. Failure to converge raises
`IllegalStateException`, including the entropy residual and state when available,
instead of returning the last iterate as a solution. The fluid is modified in
place: after an exception, restore a saved inlet or reinitialize before retrying.
These semantics concern the standard EOS PS methods above; specialized GERG2008,
Leachman and Vega PS methods have their own implementations.

## Fixed-temperature entropy and fixed-pressure enthalpy

The standard `TSflash(S)` takes total entropy in J/K. The unit-qualified
overload also accepts molar entropy in J/molK. For a pure fluid between its
triple and critical temperatures, a detached bubble-pressure calculation
checks for distinct liquid and vapor roots with matching fugacities. Within
the latent entropy interval the vapor mole fraction is
`(S/n - sLiquid)/(sVapor - sLiquid)`. Saturated endpoints have one active
phase. This path requires phase changes to be enabled and excludes reactive,
solid and hydrate calculations.

Other targets use bounded pressure steps (0.01 to 1000 bara) with a secant
slope and a sign-changing bracket when available. The accepted total entropy
error is at most `1e-8 * n + 8 * ulp(S)` J/K. Invalid initial conditions
raise `IllegalArgumentException`. The pressure iteration raises
`IllegalStateException` if it cannot close entropy. Restore a saved fluid
before retrying a failed in-place flash.

For mixtures, the standard `PHflash(H)` saves temperatures where the equilibrium
enthalpy falls below and above the target. Once both bounds are available,
an unresolved step that reaches or crosses either bound uses Illinois
interpolation inside the bracket. This avoids repeating the same two
temperatures when liquid flashes across a throttling valve. Interior Newton
and secant steps continue until the delayed bracket takeover after 20 iterations.
The solver checks convergence against the measured enthalpy residual and
keeps the final confirmation step. For large heat inputs
(e.g. compressor work), a heating step that would take the inverse absolute
temperature to zero or below is limited to a 10 K rise before the next
equilibrium calculation. The existing stall tolerance and the optional
single-residual criterion still apply. A non-finite residual or exhaustion
of the iteration budget outside the accepted tolerance raises
`PHflash.ConvergenceException` (an `IllegalStateException`). A failed
iteration can modify the fluid. Restore the inlet before a fresh calculation.

Near a critical point, a trial flash can miss the second phase or stop before the
phases are in equilibrium. Its wrong enthalpy can then move a temperature bound past
the solution. For neutral SRK and PR mixtures without solids, `PHflash(H)` checks that
the accepted state has equal fugacities in both phases. A state that fails this check,
and an iteration that does not converge, are solved again with trial flashes that do
not depend on each other. The more stable result is kept at each temperature. If this
also fails, `PHflash.ConvergenceException` is raised.

The simple TEG absorber can retry a rejected two-phase PH calculation from
its saved mixing state with the three-phase check enabled. The Beggs and Brill
pipe retains its analytical temperature estimate when PH rejects an increment.
Inspect `getAnalyticalTemperatureFallbackCount()` after a forward run. A
positive count means the profile includes approximate temperatures and the
specified enthalpy balance is unverified at those increments. This can occur
at pure-fluid phase transitions and with CPA mixtures. The standard exchanger
uses the inlet heat capacity at zero temperature span and passes through both
streams with zero duty when either stream is empty.

## Saturation and phase-aware operations

The same facade provides the following public operations:

| Purpose | Method or setup |
| --- | --- |
| Bubble pressure at current temperature | `bubblePointPressureFlash(false)` |
| Bubble temperature at current pressure | `bubblePointTemperatureFlash()` |
| Dew pressure at current temperature | `dewPointPressureFlash()` |
| Dew temperature at current pressure | `dewPointTemperatureFlash()` |
| Water dew temperature | `waterDewPointTemperatureFlash()` |
| Water-rich liquid dew temperature including dissolved gas | `waterDewPointTemperatureFlash(true)` |
| CPA liquid-water, ice and hydrate boundaries together | `cpaWaterPhaseBoundaryTemperatures()`; see the [setup and phase-reference guide](cpa_water_phase_boundaries) |
| Water-glycol solid-complex equilibrium temperature | `calcSolidComplexTemperatureWithDiagnostics(glycol, "water")`; see the [solid-complex temperature guide](solid_complex_temperature) |
| Hydrate formation temperature | `hydrateFormationTemperature()` |
| Hydrate formation pressure | `hydrateFormationPressure()` |
| Multiliquid equilibrium | Enable `setMultiPhaseCheck(true)`, then call `TPflash()` |
| Wax or other configured solid | Call `setSolidPhaseCheck(name)`, then `TPflash()` |

The mixed-liquid water-dew-point operation holds the feed gas composition fixed
and solves fugacity equilibrium for all components in an incipient water-rich
liquid. It requires more than 50 mol% water in that liquid and excludes
reactions, other liquids, solids and hydrates. Its subzero reference is
metastable liquid water. The `CPA` water-dew-point analyser uses this operation;
failed measurements return `NaN`. Use the full multiphase operation for
hydrocarbon liquids or glycol-rich condensates. See the
[dew-point guide](../standards/dew_point_standards#trace-water-process-analyser)
for the distinction from GERG-water's ISO ice reference and validity range.

The direct water/MEG dew-point and Pitzer hydrate temperature/pressure searches
reuse bracket-endpoint fugacity residuals for secant interpolation, with
bisection at least every second refinement trial. Non-finite, rounded or
out-of-bracket predictions use bisection. The logarithmic fugacity tolerances
remain `1e-9` for water/MEG dew points and `1e-8` for Pitzer hydrate onset.
Pitzer pressure searches retain the first crossing located by the low-pressure
scan. `BracketedSaturationPerformanceTest` checks the previous equilibrium
roots, strict residuals, physical state and bounded refinement work.

Solid selection preserves the fluid multiphase-check setting. Request additional
liquid phases explicitly with `setMultiPhaseCheck(true)`. The empirical solid model
excludes methane and is not a methane-freezing model; see the
[solid phase flash limitations](../thermo/flash_calculations_guide#solid-phase-flash).

Solid checking is a fluid configuration used by `TPflash()`; there is no public
`TPsolidflash()` method on `ThermodynamicOperations`. Hydrate calculations also
require a fluid model and components suitable for hydrate equilibrium. See the
[thermodynamic model guide](../thermo/thermodynamic_models) before selecting an
equation of state.

For a water-MEG or water-TEG freezing diagram, the solid-complex operation
calculates one composition point and provides explicit convergence diagnostics.
Calculate ice and any supported glycol-crystal boundary separately, sweep
composition with independent fluid copies, and identify the stable branch from
all applicable solids. See the [solid-complex temperature guide](solid_complex_temperature)
for the model limitations and TEG-water regression example.

## PT phase envelope

`calcPTphaseEnvelope()` calculates the pressure-temperature phase boundary. Use
the facade's named result accessor for the extrema; the internal operation
interface does not expose `getCricondenbar()` or `getCricondentherm()` methods.

<!-- thermodynamic-operations-example: pt-phase-envelope -->
```java
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public final class PhaseEnvelopeExample {
  private PhaseEnvelopeExample() {}

  public static double[] run() {
    SystemInterface fluid = new SystemSrkEos(280.0, 10.0);
    fluid.addComponent("methane", 0.75);
    fluid.addComponent("ethane", 0.12);
    fluid.addComponent("propane", 0.08);
    fluid.addComponent("n-butane", 0.05);
    fluid.setMixingRule("classic");

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.calcPTphaseEnvelope();

    double[] cricondenbar = operations.get("cricondenbar");
    double[] cricondentherm = operations.get("cricondentherm");
    double[] extrema = {
      cricondenbar[0], cricondenbar[1], cricondentherm[0], cricondentherm[1]
    };
    for (double value : extrema) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalStateException("Phase-envelope extremum is not finite and positive");
      }
    }
    return extrema;
  }

  public static void main(String[] args) {
    run();
  }
}
```

Each named extremum is returned as `[temperature K, pressure bara]`. Phase
envelopes are iterative and may be sensitive near critical conditions. Validate
the returned curve and extrema rather than relying only on successful method
completion. The facade does not currently expose a public PH-envelope method.

## Reactive TP flash

Use `reactiveTPflash()` for a system containing components registered in
NeqSim's chemical-reaction data. The example below uses a single vapour phase for
the water-gas-shift system.

```java
SystemInterface reactive = new SystemSrkEos(600.0, 1.0);
reactive.addComponent("CO", 0.25);
reactive.addComponent("water", 0.25);
reactive.addComponent("CO2", 0.25);
reactive.addComponent("hydrogen", 0.25);
reactive.setMixingRule("classic");
reactive.setMaxNumberOfPhases(1);
reactive.setNumberOfPhases(1);
reactive.init(0);
reactive.init(1);

ThermodynamicOperations operations = new ThermodynamicOperations(reactive);
operations.reactiveTPflash();

double compositionSum = 0.0;
for (int i = 0; i < reactive.getPhase(0).getNumberOfComponents(); i++) {
  compositionSum += reactive.getPhase(0).getComponent(i).getx();
}
if (Math.abs(compositionSum - 1.0) > 1.0e-10) {
  throw new IllegalStateException("Reactive composition does not close");
}
```

There are no `setChemicalReactions(true)` or `calcChemicalEquilibrium()` methods
on these public interfaces. For reaction selection, phase constraints, and
reactive PH/PS operations, see the [reactive flash guide](../thermo/reactive_flash).

## Convergence and result checks

`ThermodynamicOperations` does not provide generic `setMaxIterations(...)` or
`setTolerance(...)` methods. Solver controls are operation-specific and are not
interchangeable across all flash types. Prefer physical validation of each
result:

1. Check that temperature, pressure, phase count, and phase types are plausible.
2. Check that phase compositions and phase fractions close to one.
3. For PH, PS, PU, or VU flashes, compare the solved extensive-property residual
   with a tolerance appropriate to the system amount and application.
4. Test nearby states to detect branch switching or critical-region sensitivity.
5. Treat non-convergence as a model, initialization, or state-specification issue;
   do not silently accept the last iterate.

The legacy `OLGApropertyTableGenerator` is not a portable general-purpose export
API: it does not expose filename or water-cut setters and its current writer has
platform-specific behavior. Do not build new workflows around the obsolete
example previously shown on this page.

## Related documentation

- [OpenFOAM fluid property tables](../integration/openfoam_property_tables)
- [Dilute-water recovery benchmark](dilute_water_recovery_benchmark)
- [Thermodynamics overview](../thermo/README)
- [Reading fluid properties](../thermo/reading_fluid_properties)
- [Thermodynamic model selection](../thermo/thermodynamic_models)
- [Reactive flash calculations](../thermo/reactive_flash)
- [Thermodynamics cookbook recipes](../cookbook/thermodynamics-recipes)
