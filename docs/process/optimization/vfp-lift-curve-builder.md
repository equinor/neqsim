---
title: VFP lift curve builder
description: "Building deliverable VFPPROD and VFPINJ lift curve tables for Eclipse and OPM Flow with VfpTableBuilder, a tubing survey lift model and sanity enforcement."
---

# VFP lift curve builder

`VfpTableBuilder` (package `neqsim.process.fielddevelopment.reservoir`) builds a `VFPPROD` or `VFPINJ`
table from a pluggable lift model. It owns the axes, the evaluation of the model at every coordinate, rate caps,
repair of infeasible points, physical sanity enforcement, diagnostics and the deck text with a provenance header.
Deck formatting and unit conversion are delegated to `EclipseVFPExporter`
(see the [export contract](vfp-export-contract)). The method guide for engineers and agents is the skill
`neqsim-vfp-lift-curves`.

## Building blocks

| Class | Role |
|---|---|
| `VlpProvider` | Single-method interface: flowing pressure at datum for rate, outlet pressure, water ratio, gas ratio and ALQ |
| `TubingVlpProvider` | Deviated tubing survey (`TubingPerformance.setSurvey`) with an inlet-pressure solve for the wellhead pressure |
| `InjectionVlpProvider` | Final water/gas injection implementation with surveyed tubing, flashed fluid properties, hydrostatic head and Darcy-Weisbach friction |
| `ForwardVlpProvider` | Turns any forward model (outlet pressure from inlet pressure: pipes, valves, a process) into a provider by inverse solve. For a flow-regime jump, returns the midpoint when two finite outlet evaluations straddle the target within the configured inlet-pressure bracket tolerance (default 0.001 bar). `getDiscontinuousRoots()` counts these roots |
| `FlowlineVlpProvider` | A chain of `PipeBeggsAndBrills` segments (flowline, riser) with a recombined fluid, as a provider: inlet pressure for rate, outlet pressure, water ratio and gas ratio |
| `VfpTableLookup` (package `neqsim.process.fielddevelopment.hybrid`) | An existing `VFPPROD` table used as a provider: reads the include file, interpolates as the simulators do, converts between OIL, LIQ and GAS rate basis |
| `RecombinationFluidFactory` | Recombines surface gas, stock-tank liquid and water to the well stream for each coordinate |
| `VfpTableBuilder` | Axes, evaluation, rate cap, sanity enforcement, deck text |
| `VfpDeckReader` (`neqsim.process.equipment.pipeline`) | Parses a `VFPPROD`/`VFPINJ` keyword back to numbers, for round-trip checks; returned header definitions, axes and pressure arrays are independent snapshots |
| `VfpDeckReader` (`neqsim.process.fielddevelopment.reservoir`) | Legacy API delegating to the pipeline reader; its returned definitions and arrays remain mutable for compatibility |

On oil-well tables `GOR` is gas per stock-tank oil volume and `GLR` is gas per liquid volume, for both the `OIL` and the
`LIQ` rate basis. The same stream therefore gives the same fluid in all four notations.

When a low-inlet-pressure profile fails with `NaN`, `setCollapsedProfileDrop` lets the search move
to a higher inlet pressure. The synthetic outlet can guide the search only. For example, if the
first feasible inlet is 16.5 bara and the valid pressure drop is 12 bar, a 5 bara outlet target
has a 17 bara inlet solution. A 4 bara target is below every feasible outlet and returns `NaN`.

`InjectionVlpProvider` validates its survey in both constructors and owns a cloned working fluid.
It is not thread safe; use one provider per concurrent calculation. Implement `VlpProvider` for a
custom injection model instead of subclassing this implementation.

Pair `InjectionVlpProvider` with `VfpTableBuilder.injector(...)` and
`TubingVlpProvider` with a production builder. The builder rejects the opposite
pairings before evaluating any table coordinate. Custom callables can still
implement `VlpProvider` and must supply pressures using the intended direction.

For injection, the pressure march follows the fluid downward: bottom-hole pressure equals
wellhead pressure plus hydrostatic head **minus** friction loss. A horizontal interval therefore
delivers less pressure than its wellhead, and increasing the injection rate reduces bottom-hole
pressure at fixed wellhead pressure. Profiles leaving the positive absolute-pressure domain return
`NaN`. This is a hydrostatic/Darcy-Weisbach model; acceleration is neglected.
The pressure-gradient basis is described in
[Whitson's well pressure calculations](https://wiki.whitson.com/pipeflow/well_pressure_calculations/).

## Gas well example

```java
RecombinationFluidFactory wellStream = new RecombinationFluidFactory(template, surfaceGas, condensate)
    .setRateBasis("GAS").setWaterRatioType("WGR").setGasRatioType("OGR");
TubingVlpProvider vlp = new TubingVlpProvider(wellStream, new double[] {0.0, 1500.0, 3200.0},
    new double[] {0.0, 1450.0, 2500.0}, new double[] {0.15, 0.15}).setTemperatures(95.0, 40.0)
    .setNumberOfSegments(6).setCorrelation(TubingPerformance.CorrelationType.GRAY);
VfpTableBuilder.Result result = VfpTableBuilder.gasWell(1).setDatumDepth(2500.0)
    .setRates(VfpTableBuilder.rateAxis(0.2e6, 1.0e6, 5, 1.2))
    .setOutletPressures(VfpTableBuilder.pressureAxis(40.0, 80.0, 4, 0.1, 0.1))
    .setWaterRatios(new double[] {1.0e-6, 1.0e-4}).setGasRatios(new double[] {1.0e-5, 1.0e-4})
    .setRateMonotoneMode(VfpTableBuilder.RateMonotoneMode.FULL).setRateCap(1.1e6, 200.0)
    .addProvenance("Gray tubing survey, synthetic well").build(vlp);
result.writeDeck(java.nio.file.Paths.get("vfp1.inc"));
```

The fluid temperature falls linearly with true vertical depth from the bottomhole to the wellhead temperature and is
updated in every segment for all tubing correlations.

This example is exercised by `VfpTableBuilderTest.documentedGasWellExampleRuns`; the round trip, off-grid accuracy,
rate cap, failure policy and monotonicity behaviour are covered by the other tests in the same class.

## Sanity rules

The builder applies these rules in order and reports every repair in `Result.getWarnings()`:

1. For production tables, the flowing pressure is not below the outlet pressure: $p_{wf} \ge p_{thp}$. This rule is
   skipped after `setBoostedBranch(true)`.
2. The flowing pressure increases with the outlet pressure with slope at least $m_{min}$ (default 0.5 bar/bar, or
   0.01 bar/bar for a boosted branch).
3. Production rate dependence: `ABOVE_MINIMUM` (default) keeps the liquid-loading side of a J-shaped gas curve and makes the rest
   non-decreasing. OPM Flow needs a curve that is non-decreasing over the whole rate axis to avoid flipping between
   rate and THP control. `HOLD_MINIMUM` does this by lowering the unstable low-rate branch to the curve minimum and
   leaves the stable branch as computed. `FULL` does it by raising every later point to the highest pressure at a lower
   rate, which moves the stable branch of a U-shaped oil-well curve.

`HOLD_MINIMUM` understates the pressure needed at low rates. Report the minimum stable rate from the unconditioned
curve (`OFF`).

### Branches with compression or pumping

A topside, booster or subsea compressor can have an inlet pressure below its outlet pressure. Call
`setBoostedBranch(true)` on a production builder for such a table. The tabulated pressure is then the branch inlet
pressure, must be positive, and is described that way in the deck comment. When you use `EclipseVFPExporter` directly,
set the comment with `setPressureDescription(...)`.

Injection tables preserve the provider's rate dependence and sub-wellhead pressures; the
production pressure floor and rate conditioning do not apply, including when `FULL` is selected.
Nonpositive or nonfinite injection pressures are rejected, including values produced by rate
extrapolation. The production rate-cap penalty is rejected for injection; trim the injection
rate axis to the supported envelope.

A production rate cap $Q_c$ replaces the pressure above the cap by a penalty slope:

$$p_{wf}(Q) = p_{wf}(Q_c) + \lambda \left(\frac{Q}{Q_c} - 1\right), \quad Q > Q_c$$

where $\lambda$ is the penalty in bar per 100 percent above the cap.

## Correlation for oil wells

`TubingPerformance.CorrelationType.BEGGS_BRILL` is a simplified form: it uses the segregated-flow holdup constants in
every flow regime, a fixed liquid velocity number and no two-phase friction multiplier. `BEGGS_BRILL_FLOW_MAP` has the
published flow-regime map (Beggs and Brill, 1973) and gives the same pressure drop as `PipeBeggsAndBrills`. In a
synthetic 2000 m vertical live-oil well at 6 kg/s, `PipeBeggsAndBrills` and `BEGGS_BRILL_FLOW_MAP` both give 80.0 bar and
`BEGGS_BRILL` gives 100.4 bar. Validate any choice against well tests.

## Water-injection roughness in MCP

For `runReservoir` with `action: "vfp"` and `wellType: "waterInjector"`, `roughness_m`
specifies nonnegative absolute tubing roughness in metres. The vertical, METRIC injection
path defaults to `4.5e-5` m (0.045 mm). Its existing failure policy rejects infeasible
rate and tubing-head pressure pairs instead of returning a partial deck.

## Interpolation check

`Result.interpolate(...)` reproduces the multilinear interpolation of the simulator, so off-grid accuracy can be
checked against a direct provider solve before the deck is used.

## Python

`examples/neqsim/process/vfp_gas_well_lift_curve.py` runs the same synthetic gas well through jpype with the workspace
classes (`neqsim_init`) and writes the include file. A custom lift model in Python implements `VlpProvider` with
`jpype.JImplements`; see the skill `neqsim-vfp-lift-curves`.

## Related

- [VFP export contract](vfp-export-contract) for the deck keyword, units and what the exporter refuses to do.
- [Hybrid reservoir, well and network model](../../fielddevelopment/HYBRID_RESERVOIR_NETWORK_MODEL) for using lift
  tables and live pipe models together in a production profile, with the measured effect of monotonicity repairs.
- `TubingPerformance.setSurvey` and `calculateInletPressureForOutlet` for deviated wells.
- MCP `runReservoir` with `action: "vfp"` for the JSON interface.
