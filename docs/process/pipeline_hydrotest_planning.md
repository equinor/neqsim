---
title: "Native hydrotest section planning"
description: "Both-sided material constraints, minimum test-head-grid partition and sealed-liquid thermal response."
---

# Native hydrotest section planning

`PipelineHydrotestPlan` divides an ordered route into the minimum number of feasible
contiguous test sections on an explicitly supplied grid of candidate test heads.
Each `Span` carries its own geometry, grade, assessment wall, local minimum pressure,
maximum hoop-stress fraction and source. A material change contributes two distinct
stress constraints at the shared physical joint.

## Pressure windows and the minimum-section proof

For a constant liquid density, hydrostatic pressure is

\[
p(z)=p_0-\rho g z.
\]

A linear-elevation span with a local minimum pressure `p_min` and maximum pressure
`p_max` admits the reference-elevation interval

\[
p_0\in[p_\min+\rho g z_\max,\ p_\max+\rho g z_\min].
\]

The maximum local pressure is `2 t_assessment SMYS f_max / D`. The supplied
`f_max` must include the applicable test-temperature reduction. The supplied local
minimum must already incorporate the reviewed test factor and intended MOP/design
basis. The planner retains the source; it does not read an unverified code table.

Intersect the intervals while advancing along the route. When the intersection
becomes empty, end the section at the preceding boundary and start the next one.
This longest-feasible-prefix partition is optimal on the supplied grid: every
subset of a feasible section remains feasible. Any alternative first section ends
no later than the greedy section; removing that extra prefix from the alternative
remainder cannot increase its required section count. Apply this argument
successively to the remaining route.

The production algorithm is linear in the number of spans. Regression tests also
solve an independent shortest-path/dynamic-programming partition over every
feasible boundary pair. This supplies an independent minimum-count oracle rather
than merely replaying the greedy algorithm.

## Corrected 60 km example

The frozen demonstration route has 600 spans of 100 m. Its elevations at 0, 5, 10,
15, 20, 25, 30, 35, 40, 45, 50, 55 and 60 km are 50, 120, 310, 420, 260, 90, 40,
180, 350, 520, 400, 230 and 150 m, with linear interpolation between those points.

The pipe outside diameter is 0.6096 m and SMYS is 448 MPa. Class 2 wall is 11.91 mm,
Class 3 wall is 14.27 mm, and only Class 1 wall changes between the alternatives.
The minimum local pressure is 12.5 MPa in Classes 1/2 and 15 MPa in Class 3. The
maximum hoop fraction is 0.95 and the demonstration density is 1000 kg/m³.
These are explicit illustrative project inputs.

| Class 1 wall | Independently verified minimum sections |
| --- | --- |
| 9.53 mm | **17** |
| 10.31 mm | **7** |
| 11.13 mm | **5** |
| 11.91 mm | **3** |

The earlier count of 16 omitted the incoming pipe's constraints at two changes in
wall/class basis. Each span now contributes both ends; neither the incoming nor
outgoing material limit is discarded. `PipelineHydrotestPlanTest` freezes the
class intervals, proves all four counts independently and checks every endpoint,
pressure/stress bound, total coverage and nominal fill volume. The same test adds
a deliberately varying-grade transition so a grade change cannot reuse its
neighbour's SMYS.

Use `AsmePipelineAssessment` to compare pressure-required and test-required walls,
then run the same route with each stock-wall alternative to compare section count,
steel quantity (`getSteelMassKg` with explicit steel density) and construction burden. The frozen four-wall comparison is a
regression scenario, not a universal wall recommendation.

## Section results

Every section records its from/to chainage, first/exclusive-last span index,
elevation range, minimum and maximum admissible pump pressure at the first endpoint,
pressure margin, fill volume and peak local fraction of SMYS. Endpoint records
retain grade, source, chainage, elevation, pressure and both local pressure bounds.
The native section map also records the high- and low-point pressure summaries.

Nominal physical bore controls fill volume. The separately selected assessment wall
controls hoop stress. Chainage denotes installed pipe length. Supply intermediate
elevation extrema and every material, pressure-basis and test-factor change as
boundaries. A single span with no feasible window is rejected with an actionable
message; revise the wall/basis or provide additional feasible test-head locations.

## Sealed-hold temperature response

For small, uniform temperature change in a completely liquid-filled sealed section,
volume compatibility gives

\[
\frac{dP}{dT}=\frac{\sum_i V_i(\beta_{L,i}-\beta_{p,i})}
{\sum_i V_i(\kappa_{L,i}+c_{p,i})}.
\]

`ThermalBasis` explicitly supplies liquid volumetric expansion `beta_L`, liquid
compressibility `kappa_L`, steel elastic modulus, Poisson ratio, linear thermal
expansion, axial restraint and a property reference. Different spans may use
different liquid/material bases. `ThermalBasis.fromLiquid` obtains central log-density
derivatives from private NeqSim fluid copies at the local absolute P/T, using one
physical-property density model throughout. It rejects gas, solids and multiphase
derivative states, and leaves the supplied fluid unchanged. Derivatives must refer to one consistent physical
volume basis; an EOS derivative must not silently be normalized by an independently
translated liquid volume.

Adding two hoop strains and one axial strain gives free closed-end pipe compliance
`(1.25 − nu) D/(E t)` and thermal volume expansion `3 alpha`. For zero axial strain,
the corresponding terms are `(1 − nu²) D/(E t)` and `2(1 + nu) alpha`. Here `t` is
the nominal physical wall used for elastic compliance, not a tolerance-reduced
stress wall. Using a reduced wall for compliance would overstate flexibility and
understate the predicted pressure rise.

The result reports signed MPa/K, final pump pressure and whether it remains inside
the section's original test window. Heating and cooling are both evaluated. The
reference case D = 0.6 m, t = 0.012 m, E = 200 GPa, nu = 0.3,
alpha = 12e−6/K, beta_L = 210e−6/K and kappa_L = 4.5e−10/Pa gives
**0.263911439114391 MPa/K** when restrained and **0.253090909090909 MPa/K** with
free closed ends. The test suite independently verifies these values and both
overpressure and under-test-pressure outcomes.

This first-order screen holds the initial hydrostatic gradient fixed. Gas pockets,
phase changes, relief-system response, leakage, nonlinear steel response and large
thermal changes require a more complete transient model and a reviewed test
procedure. A pressure window is not permission to operate a test outside that
procedure.

## Bounded JSON and MCP execution

`OnshorePipelineScreening.calculateHydrotestJson` accepts `liquidDensityKgM3`, paired
`chainageM`/`elevationM` arrays and contiguous `pipeSegments`. Each material interval
names its first and exclusive-last span and the complete `Span` pressure/material
basis. The input is limited to 16,384 characters, 2048 stations and 256 basis
intervals. Every span must be covered exactly once and in order.

The summary excludes the potentially large endpoint list and reports the number of
endpoint records. `calculateHydrotestEndpointsJson` returns a page of at most 128
records from the same input/section. `calculateHydrotestThermalJson` evaluates one
uniform property basis for a selected section; the native Java API permits a
different basis for each span. All three return JSON text through the unchanged
generic MCP static execution policy.

The executable compact example is `neqsim-process/src/test/resources/pipeline/hydrotest_hold.json`.
Native adapter tests verify summary, pagination and thermal response. Generic MCP
tests invoke the real static route. These tests establish numerical and interface
behavior; licensed-table verification and accountable test-procedure approval
remain separate open reviews.

## References

- ASME B31.8, selected project edition, pressure testing and location-dependent requirements: use licensed text and the controlled project design basis for the minimum test factors and allowable test stress.
- ASME B31.4, selected project edition, applicable liquid-pipeline testing requirements.
- Hydrostatic equilibrium and linear isotropic elasticity provide the equations above. The greedy partition proof applies to the supplied piecewise-linear geometry and constant-density pressure intervals; it does not optimize arbitrary off-grid head sites.
