---
title: "Component fate across a process boundary"
description: "Discover external streams and report independent component and phase mass flows, inlet shares and closure errors from a solved ProcessSystem."
---

# Component fate across a process boundary

`ComponentFateReport` captures the amount of one thermodynamic component entering
and leaving a `ProcessSystem`. It discovers the external feeds and products from
the equipment's declared material ports and reads every boundary stream directly.
It also reports the component in every active product phase, so dissolved material
in oil can be distinguished from material in an aqueous phase carried with that
product.

The API is in `neqsim.process.util.report`. It is available to Java and JPype users
and runs only when requested. It does not add work to the process solver.

## Read a solved process

The example below creates a synthetic feed, separates it with water carry-over,
and captures the water balance. The same API accepts `"MEG"`, `"methanol"`, or any
other component already present in the fluid. The molecular model and mixing rule
are example assumptions; the report does not qualify their phase-equilibrium
predictions.

```java
SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
fluid.addComponent("methane", 10.0);
fluid.addComponent("nC10", 5.0);
fluid.addComponent("water", 20.0);
fluid.addComponent("methanol", 0.001);
fluid.setMixingRule(2);
fluid.setMultiPhaseCheck(true);
Stream feed = new Stream("wet feed", fluid);
feed.run();

ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
separator.setEntrainment(0.02, "mass", "product", "aqueous", "oil");
ProcessSystem process = new ProcessSystem();
process.add(separator);
process.run();

ComponentFateReport report = ComponentFateReport.forProcess(process, "water");
double inflow = report.getTotalInletKgPerHour();
double outflow = report.getTotalOutletKgPerHour();
double residual = report.getClosureErrorKgPerHour();
boolean withinTolerance = report.isWithinTolerance(1.0e-8, 1.0e-7);
String json = report.toJson();
```

The example is executed by `ComponentFateReportDocumentationTest`. The phase and
recycle cases are exercised by `ComponentFateReportTest`.

`getFeeds()` and `getProducts()` return immutable rows with these quantities:

| Getter | Meaning |
| --- | --- |
| `getBoundaryId()` | Identity within this report, such as `feed-1` or `product-2`; separate rows can have equal labels. |
| `getStreamName()` | Stream name at the time of capture. |
| `isComponentPresent()` | Whether the stream's component slate contains the requested name, including an explicit zero amount. |
| `getMassFlowKgPerHour()` | Component mass rate read from the stream's overall component inventory. |
| `getPercentOfInlet()` | This row's mass rate divided by the total component inlet rate, multiplied by 100. |
| `getPhases()` | One row for each active phase, with phase index, physical type and independent component rate in kg/h. |
| `getPhaseClosureErrorKgPerHour()` | Overall component rate minus the sum of the independently sampled phase rates. |

Both feed and product percentages use the **total component inlet** as denominator.
They are not a stream's composition or its percentage of total product. A zero
inlet makes the percentage undefined; the getter and JSON value are `null`. A ratio
too large to represent is also `null`. No floor is imposed on a trace flow, and
JSON preserves numerical precision instead of rounding small amounts to zero.

## What defines the boundary

For each non-stream equipment item, the report reads `getInletStreams()` and
`getOutletStreams()`. A consumed stream with no producer inside the process is a
feed. A produced stream with no consumer inside the process is a product. Streams
do not need to be separately registered with `process.add(...)` to be discovered.

Connectivity uses **object identity**, not stream names or fluid equality. Two
different feeds named `"well"` remain two feeds. A `Stream` wrapping another
stream is a view of the same material connection; it is not another material
consumer or another independent feed. A registered terminal wrapper supplies the
product label. Multiple terminal wrappers of the same product still contribute
once; the last registered label is retained. Ordinary recycle inlets and tear
outlets are internal connections and do not enter the external totals.

The report rejects wrapper cycles, null material-port lists, repeated physical
streams in an explicit boundary, multiple producers, multiple material consumers
without a splitter, and equipment that uses one physical stream for both its inlet
and outlet. These cases cannot establish independent material accounting through
the declared stream contracts. Use a splitter for physical flow allocation, and
keep independent inlet and outlet objects for equipment that changes state.

Two coverage observations must be reviewed:

- `getUnitsWithoutDeclaredStreams()` identifies equipment that declares neither
  inlet nor outlet. This includes legitimate signal-only controllers as well as
  custom equipment whose material ports have not been implemented.
- `getUnconnectedStreams()` identifies separately registered streams without a
  material producer or consumer. They are excluded from both totals.

An empty coverage list cannot prove that a custom equipment implementation exposes
all of its real ports. Implement that contract correctly, or select the boundary
explicitly with `ComponentFateReport.forBoundary(feeds, products, componentName)`.
Both lists may be empty for an intentionally selected source-only, sink-only, or
closed boundary. The explicit API never supplies a missing outlet by difference.

## Equations and interpretation

For process streams, the component mole inventory has the numerical basis mol/s.
The independently sampled component rates are

$$\dot m_i=3600\,n_i M_i$$

$$\dot m_{i,p}=3600\,n_{i,p}M_{i,p}$$

where mass flow is in kg/h, molar mass is in kg/mol, and `n_i` and `n_i,p` are the
overall and phase component inventories respectively. The conversion factor is
seconds per hour. The report uses the existing component amount accessors and does
not initialize thermodynamic or transport properties.

The signed process closure error is

$$r_i=\sum_{f\in\mathrm{feeds}}\dot m_{i,f}-\sum_{p\in\mathrm{products}}\dot m_{i,p}$$

A positive residual means less material leaves than enters. The relative residual
is `r / max(totalInlet, totalOutlet)`, or zero when both totals are zero. The
percentage residual is `100 * r / totalInlet`, or `null` when the inlet is zero.
`isWithinTolerance(abs, rel)` accepts the numerical boundary balance when
`abs(r) <= abs + rel * max(totalInlet, totalOutlet)`, with `abs` in kg/h and `rel`
as a fraction. Both tolerances must be finite and nonnegative.

These are conservation identities, not fitted physical correlations. Every product
total and every phase amount is independently read from the current model. An
incorrect model result therefore remains an observable residual. Phase rows retain
their indices even if more than one active phase has the same type name.

## Validity and state ownership

Capture the report after a stationary process has converged and while no other
thread is modifying it. The report does not run equipment, flash fluids, change
initialization levels, set convergence tolerances, or alter calculation IDs. All
returned rows are immutable snapshots and remain unchanged after the model is
rerun. They support Java serialization and JSON export without retaining live
process references.

The rate check rejects negative and non-finite component amounts. It does not hide
such results by clipping them or treating them as absent. Components missing from
a boundary stream contribute exactly zero and have `isComponentPresent() == false`.
If the requested component is missing from every boundary stream, the report's
`isComponentPresent()` is also false; an all-zero balance is not evidence that an
unmodelled species has been transported.

Boundary closure alone does not prove internal recycle convergence. Use the
[selected-component recycle residuals](equipment/util/recycles.md) for slowly
circulating trace species and inspect the measured return-versus-tear residual.
The report also does not include reaction source terms or transient accumulation.
A nonzero boundary residual can be physically appropriate in those cases; the
steady nonreactive closure test must not be used as their full balance equation.

The phase amounts describe the final state of each stream, including any receiving
stream reflash after entrainment. They do not identify where a molecule originated
or reconstruct entrainment history. This API does not introduce a nonvolatile
aqueous salt tracer, a dry-salt transport model, salinity corrections, or a
salt-in-crude PTB calculation. Those require native state, carrier-phase transport,
and recycle-convergence support in the relevant equipment.

The existing `EngineeringDiagramComponentBalanceTable` serves a separate purpose:
it projects explicitly supplied component-flow evidence onto declared engineering
diagram boundaries. `ComponentFateReport` reads a live `ProcessSystem` directly;
it does not change the diagram evidence or its approval state.
