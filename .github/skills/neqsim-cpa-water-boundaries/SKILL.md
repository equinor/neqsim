---
name: neqsim-cpa-water-boundaries
last_verified: "2026-12-06"
description: "Calculate and explain CPA water, ice, hydrate, and water-glycol solid boundaries. USE WHEN: water dew point with CPA, vannduggpunkt med CPA, frost/ice formation, MEG-water or TEG-water freezing diagrams, hydrate comparison, inhibitors, or oil/gas/water multiphase fluids."
---

# CPA water and solid boundaries

For a request such as **water dew point with CPA** or **vannduggpunkt med CPA**,
calculate and report all three boundaries by default, unless the user explicitly
requests only one. Explain the phase reference and convergence status of each.

## Water-glycol freezing diagrams

For a binary water-MEG or water-TEG freezing diagram, distinguish the requested
single-composition solid-complex temperature from a composition sweep. Use
`SystemSrkCPAstatoil` with numeric mixing rule 10, state pressure and the glycol
concentration basis, and make each branch an independent equilibrium
calculation. For binary mass concentration, define
`glycol_wt_percent = 100 * m_glycol / (m_glycol + m_water)`.

Calculate the water-ice branch and the glycol-crystal branch only when the
selected solid model and pure-component data support them. For high-pressure
natural-gas feeds containing hydrate formers, also calculate the hydrate
equilibrium line at each composition using the actual gas, water and glycol
inventory; do not remove gas or add free water to simplify the feed. Keep the
hydrate branch distinct from ice and the glycol-water solid complex, and
include it when identifying the first stable solid boundary during cooling.

Calculate the water-glycol solid-complex branch with
`calcSolidComplexTemperatureWithDiagnostics(glycol, "water")`. The current
built-in equilibrium parameters cover MEG-water and TEG-water (and
methanol-water); the operation requires both components in a valid aqueous
phase. Its `SolidComplexTemperatureResult` reports convergence, temperature,
iteration count, dimensionless residual and failure reason. A failed result is
not a usable branch; do not plot a last trial temperature as equilibrium.

The solid-complex operation returns one equilibrium temperature for the
supplied composition; it does not generate a complete diagram. Sweep
composition with independent fluid copies, retain the result diagnostics for
each point, then find and report every intersection between branches. Determine
the stable boundary from all applicable solid phases, including hydrate for
high-pressure natural-gas feeds. An ice/glycol-crystal crossing can be
metastable if the complex or hydrate branch becomes stable first.

TEG-water complex equilibrium is regression-tested, but that does not qualify a
TEG-crystal line or establish experimental accuracy of the built-in parameters.
Do not infer TEG solid data from MEG. Label predictions as model results unless
validated against appropriate experimental freezing data. See the [solid-complex
temperature API guide](../../../docs/thermodynamicoperations/solid_complex_temperature.md).

## Choose the interface

For a new fluid defined by JSON, prefer the connected `run_flow_assurance`
capability with `analysis: "waterPhaseBoundaries"`. Read its current schema and
use `validateInput` before invocation. Supply explicit `pressure_bara`,
`temperature_C` and a wet-basis `components` map. This analysis selects Statoil
CPA and mixing rule 10 by default; the tested example also states `model: "CPA"`
explicitly. Use only schema-defined fields for characterized oil fractions.
See the [executed JSON example](../../../docs/thermodynamicoperations/cpa_water_phase_boundaries.md#agent-facing-mcp-operation).

For an existing configured, tuned or characterized Java fluid, retain that
object's full model basis and use the combined facade operation below. Do not
reconstruct it from a simpler JSON component map that omits its characterization
or tuned parameters.

## Configure the actual fluid

1. Use `SystemSrkCPAstatoil` and numeric `setMixingRule(10)`. For a new fluid,
   add every component before selecting the mixing rule. Use kelvin and absolute
   pressure in bara.
2. Retain the complete component inventory, oil characterization, tuned
   parameters and phase options of an existing configured CPA fluid. Do not
   rebuild characterized oil from component names, strip oil or inhibitors, or
   force its overall composition into a single gas phase.
3. State the moisture basis. For wet-gas ppmv, use `y_water = ppmv * 1e-6` and
   multiply normalized dry-gas fractions by `1 - y_water`. For an oil/gas/water
   fluid, retain its actual water inventory and inhibitor concentrations rather
   than replacing these with gas ppmv.
4. Include MEG, methanol and other supplied inhibitors in the fluid. State their
   concentration and whether it is defined in the aqueous phase or in the whole
   fluid. Enable `setMultiPhaseCheck(true)` when the supplied system can contain
   oil, gas and aqueous liquid. Do not add free water to obtain a hydrate result.
5. Verify finite positive pressure and finite positive water content. The
   Java facade requires an already configured Statoil-CPA/rule-10 fluid; an
   unsupported model is an input problem, not permission for a silent conversion
   that loses characterization or tuning.

## Calculate once and inspect every result

For an existing Java fluid, call
`new ThermodynamicOperations(fluid).cpaWaterPhaseBoundaryTemperatures()`.
It returns `WaterPhaseBoundaryResult` and calculates on independent copies,
preserving the supplied fluid. Inspect `getLiquidWater()`, `getIce()` and
`getHydrate()` separately. For each boundary, retain `getStatus()`,
`isConverged()`, `getTemperatureC()`, `getResidual()`, `getPhaseReference()`,
`getWaterActivity()` and `getDiagnostic()`.

Report failed or inapplicable boundaries explicitly. Do not turn `NaN`, an
unconverged iterate or a `NOT_APPLICABLE` result into a dew-point temperature.
In a multiphase input, the fixed-feed-gas liquid-water dew point may be
inapplicable; retain the reason while reporting the independently calculated
ice and hydrate boundaries.

For the MCP route, inspect top-level `status` first. For `error`, report the
error diagnostic and any retained partial data; do not assume a `data` object
exists. For `success` or `partial`, inspect the `data.liquidWater`, `data.ice`
and `data.hydrate` objects. Each contains
`status`, `converged`, `temperature_C`, `residual`, `waterActivity`,
`phaseReference` and `diagnostic`. Unavailable numerical values are JSON `null`.
A `partial` comparison is not an all-boundaries-converged result; explain every
failed or inapplicable boundary while retaining the usable results.

## Explain the three temperatures

| Boundary | Physical meaning | Interpretation |
| --- | --- | --- |
| Liquid water | Appearance of a water-rich liquid | Below freezing, this is an undercooled, metastable liquid reference |
| Ice | Equilibrium with pure ice Ih | Uses the existing fusion/heat-capacity approximation with an IAPWS-slope pressure correction; it is not the full IAPWS ice EOS |
| Hydrate | Equilibrium with a water/guest-gas clathrate | Uses the water activity and fluid-phase split of the actual inhibited or uninhibited fluid |

Treat these as separate onset calculations. The highest applicable equilibrium
temperature is a candidate first boundary during cooling; after a phase forms,
water and guest inventories change, so the other tabulated temperatures are not
a sequential cooling trajectory. Equilibrium does not predict nucleation delay
or hydrate growth rate.

Report composition, pressure, moisture/inhibitor bases, CPA model, rule 10,
NeqSim version, phase references and per-boundary diagnostics. Compare with
GERG-water only when requested and label its ISO ice/liquid reference separately;
do not replace this CPA calculation with GERG-2008 or ISO 18453.

## CO2-bearing gas above 80 bara

The pure-reference operation `waterDewPointTemperatureFlash()` converges for a
CPA gas holding CO2 from 20 to 200 bara (2 mol% CO2, 50 ppm(mol) water, checked
2026-11-29 by `WaterDewPointConvergenceTest.cpaGasWithCo2ConvergesAtHighPressure`).
A NeqSim build that factorizes the association Hessian with partial pivoting throws
`IllegalStateException` ("did not converge to fugacity equilibrium") for such a
gas from about 80 bara. Report that as a solver limitation of the build and
update NeqSim; do not remove CO2 from the composition or report the last trial
temperature. The numerical background is in the
[CPA section of the models guide](../../../docs/thermo/thermodynamic_models.md#43-association-schemes).

Use the [tested setup and qualification guide](../../../docs/thermodynamicoperations/cpa_water_phase_boundaries.md).
The [gas-quality agent](../../agents/gas-quality.agent.md) and
[thermo-fluid agent](../../agents/thermo-fluid.agent.md) route these requests.
