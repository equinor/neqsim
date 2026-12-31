---
title: "Solid-complex equilibrium temperature"
description: "Bracketed CPA calculation of water-glycol solid-complex equilibrium temperatures with convergence diagnostics."
---

The solid-complex temperature operation solves the equilibrium relation between
the aqueous activities of two components and the configured complex parameters.
The standard water-glycol pairs are MEG-water and TEG-water. The built-in MEG, TEG and methanol complexes with water accept either component order.
The result retains the supplied component order. The calculation
uses the aqueous phase of the supplied fluid and changes its temperature to the
verified equilibrium value only after a bracketed solve succeeds.

## Java API

Configure the fluid before constructing `ThermodynamicOperations`. This
TEG-water example uses an 80 wt% TEG binary aqueous mixture:

```java
SystemInterface fluid = new SystemSrkCPAstatoil(250.0, 1.01325);
fluid.addComponent("water", 0.20 / 0.01801528);
fluid.addComponent("TEG", 0.80 / 0.15017);
fluid.createDatabase(true);
fluid.setMixingRule(10);
fluid.init(0);

SolidComplexTemperatureResult result =
    new ThermodynamicOperations(fluid).calcSolidComplexTemperatureWithDiagnostics("TEG", "water");
if (!result.isConverged()) {
  throw new IllegalStateException(result.getFailureReason());
}
double equilibriumTemperatureC = result.getTemperature("C");
```

This example is exercised for both MEG-water and TEG-water in
[`SolidComplexTemperatureCalcTest`](../../neqsim-process/src/test/java/neqsim/thermodynamicoperations/SolidComplexTemperatureCalcTest.java).
The result reports convergence, temperature, number of TP-flash evaluations,
dimensionless logarithmic equilibrium residual, component names, and a failure
reason. An unavailable temperature is never returned as a successful result.
The legacy `calcSolidComlexTemperature(comp1, comp2)` method remains available
and now throws `IllegalStateException` when the solve does not converge.

## Numerical method and model basis

Each residual evaluation TP-flashes a clone of the input fluid and reads both
activity coefficients and mole fractions from its aqueous phase. The
dimensionless residual is

$$
r = \ln(\gamma_1 x_1) + \ln(\gamma_2 x_2) - \ln(K_{\mathrm{complex}})
 - \frac{H_{\mathrm{ref}}}{R}\left(\frac{1}{T_{\mathrm{ref}}}-\frac{1}{T}\right).
$$

The operation expands a temperature bracket around the input temperature and
refines a sign change by bisection. If an individual trial flash fails because of
a nonfinite molar volume or an iteration limit, the search continues from a fresh
fluid clone. If no valid bracket is found, the diagnostics give a failure reason
and the input fluid keeps its initial temperature. Trial flashes use a clone with solid
precipitation disabled, so the aqueous complex equilibrium is solved separately
from the ice or glycol-crystal branches. It verifies the final residual on the
trial fluid and updates the caller's temperature only after success. A failed
bracket or failed verification returns
`isConverged() == false` through the diagnostic API. The older void facade
surfaces that failure by throwing rather than leaving a trial temperature as a
valid-looking answer. The caller's temperature is updated on success; run a
fresh TP flash before reading properties from the new state.

The built-in MEG-water and TEG-water parameters are model inputs, not evidence
of experimental validation. This operation calculates only the solid-complex
equilibrium temperature at one composition. A full freezing diagram requires
separate ice and glycol-crystal calculations where their solid models are
available, a composition sweep using independent fluid copies, and comparison
of all applicable branches. Report the composition basis and pressure, list
every intersection, and do not call a direct ice/glycol-crystal crossing the
stable eutectic if the complex branch is stable first. Regression of the TEG
complex solver does not establish a TEG-crystal line or physical accuracy of
the TEG parameters.

For high-pressure natural-gas feeds, calculate a hydrate boundary from the
actual gas, water and glycol inventory at every composition. Do not compare a
hydrate line against solid branches at another pressure as if they shared one
pressure basis. The workspace example calculates ice, MEG crystals, the
MEG-water complex and hydrate at 100 bara on the same feed basis: dry gas at
90/8/2 mol% CH4/C2H6/C3H8 and an overall feed of 85 mol% gas plus 15 mol%
water/MEG. It plots every branch, all detected crossings and the stable
upper-temperature envelope.
