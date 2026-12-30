---
title: "Empirical Solid Fugacity References"
description: "Select a liquid or sublimation-pressure reference for ComponentSolid, with explicit density units, domain checks, and solid-selection behavior."
---

`ComponentSolid.fugcoef(PhaseInterface)` uses the existing liquid-reference
fusion model by default. An enabled component can explicitly select the
sublimation-pressure route with `setUseSolidVaporPressure(true)`.
The choice is per component; it does not enable solid checking by itself.
Methane retains its empirical-phase exclusion in the phase entry point.
The option is supported only by `ComponentSolid` itself. Specialized solid
components, including all wax models, reject enabling this incompatible reference.

```java
SystemSrkEos fluid = new SystemSrkEos(190.0, 2.0);
fluid.addComponent("CO2", 1.0);
fluid.setMixingRule(2);
fluid.setSolidPhaseCheck(true);
PhaseInterface solid = fluid.getPhases()[3];
solid.setTemperature(190.0);
solid.setPressure(2.0);
ComponentSolid carbonDioxide = (ComponentSolid) solid.getComponent("CO2");
carbonDioxide.setUseSolidVaporPressure(true);
double coefficient = carbonDioxide.fugcoef(solid);
```

Imports are `neqsim.thermo.system.SystemSrkEos`,
`neqsim.thermo.phase.PhaseInterface`, and
`neqsim.thermo.component.ComponentSolid`. The example's API path is executed by
`ComponentSolidFugacityTest`.

## Sublimation reference and units

For positive heat of sublimation and triple-point pressure, the route uses
Clausius–Clapeyron. Otherwise it uses the available solid Antoine correlation.
Missing or invalid data raises an exception; a coefficient from a previous
evaluation is never reused as substitute data.

The coefficient is evaluated from

$$\phi_s=\frac{P_{sub}}{P}\phi_v(T,P_{sub})\exp\left[\frac{v_s(P-P_{sub})10^5}{RT}\right]$$

where `P` and `Psub` are in bara, `vs = molarMass / density` is in m3/mol,
`R` is in J/(mol K), and `T` is in K. The pure fluid reference is evaluated
on its gas branch at the sublimation pressure.

The density polynomial returned by `getPureComponentSolidDensity` is in
**kg/m3**, as is the liquid-density polynomial. Valid tabulated solid density
is retained. Only an entirely absent density polynomial uses the legacy
**1000 kg/m3 screening assumption**; a present polynomial returning a
nonpositive or nonfinite density fails. This fallback is an assumption,
not substance-specific density validation.

The sublimation route accepts finite positive pressure and temperature no
higher than the component's triple point. It rejects higher temperatures
instead of silently substituting the triple-point temperature. The published
temperature derivative is a numerical derivative of `ln(phi)` at fixed pressure;
the pressure derivative includes the bar-to-Pa factor in the Poynting term.
The pure reference coefficient has zero composition derivatives. The public
derivative entry points use this selected reference during higher-level initialization.

## Enthalpy, entropy, heat capacity and density

The solid phase takes its caloric properties from the selected fugacity
coefficient. For a component in the solid, relative to the ideal gas:

$$H^{res}=-RT^2\left(\frac{\partial\ln\phi_s}{\partial T}\right)_P,\qquad
S^{res}=\frac{H^{res}-RT\ln\phi_s}{T},\qquad
C_p^{res}=\left(\frac{\partial H^{res}}{\partial T}\right)_P$$

With the liquid reference this is the enthalpy of the pure **liquid** minus the
heat of fusion. The solid and the fluid have the same Gibbs energy where the
solid forms, so the heat balance and the freezing line always agree. The wax
models use the same relation.

| Pure component, SRK | Phase change | Heat given off, kJ/kg | Table value |
|---|---|---|---|
| Water, 1.013 bara | liquid to ice | 334 | 334 |
| CO2, 1.013 bara | gas to dry ice | 589 | 571 |
| CO2, 20 bara | liquid to dry ice | 205 | 205 |
| Benzene, 1.013 bara | liquid to solid | 126 | 126 |

For benzene, the standard component table supplies the heat of fusion measured by
[Oliver, Eaton et al. (1948)](https://webbook.nist.gov/cgi/cbook.cgi?ID=C71432&Mask=4#Thermo-Phase)
at 278.69 K. The measured 9.8663 kJ/mol corresponds to 126.3 kJ/kg at
78.114 g/mol. The triple-point temperature and density inputs are unchanged.

`ComponentSolid.getSolidDensity(T)` returns the tabulated solid density in kg/m3.
Many database rows have no solid density or a placeholder. Then the normal liquid
density is used as an estimate, a warning is logged once, and
`hasSolidDensityData(T)` returns `false`.

`PHsolidFlash(H)` finds temperature and phases for a given total enthalpy. For a
pure component between two phases it returns the phase-change temperature and
the amount of each phase from the heat balance:

```java
SystemInterface co2 = new SystemSrkEos(283.15, 100.0);
co2.addComponent("CO2", 1.0);
co2.setMixingRule("classic");
co2.setSolidPhaseCheck("CO2");
ThermodynamicOperations operations = new ThermodynamicOperations(co2);
operations.TPflash();
co2.init(3);
double enthalpy = co2.getEnthalpy();
co2.setPressure(1.5);
operations.PHsolidFlash(enthalpy); // -73.3 C, gas with 36 % dry ice
```

`PHsolidFlashTest` runs this example. The flash throws `IllegalStateException` when no state has the specified enthalpy.

**Limits.** The heat capacity of the solid is that of the liquid from the equation
of state, corrected only for components with solid and liquid heat capacities in
the database. The heat of forming a solid complex is not included. Hydrate phases
have their own model.

## Compatibility and boundaries

- The default phase entry point retains the liquid-reference model. Explicitly
  selecting the vapor reference changes that component's equilibrium model;
  check its parameter provenance and validity range before use.
- A component with `doSolidCheck() == false` now publishes the finite exclusion
  coefficient `1e30`. Disabled checks no longer execute a solid correlation.
- The direct two-argument `fugcoef(T, P)` evaluates the sublimation correlation;
  like direct `fugcoef2(phase)`, it does not apply component-selection flags.
- Direct vapor-reference results change where the old implementation discarded
  density. Invalid inputs or missing data now fail explicitly.
- The liquid-reference coefficient is independent of the trial phase mole
  fraction, including a zero trial fraction. This removes a spurious `0/0`.
- Tests verify routing, density units, pressure correction, derivatives,
  parameter changes, and existing CO2 freezing/fluid-equilibrium regressions.
  They do not establish experimental accuracy for every component or solid phase.

See also [experimental solid Helmholtz models](solid_helmholtz_models.md) and
[thermodynamic models](thermodynamic_models.md).
