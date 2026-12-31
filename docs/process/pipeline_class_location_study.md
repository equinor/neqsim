---
title: "Class-location studies and segmented pipe walls"
description: "Exact sliding-window occupancy counts, explicit boundary policies, development scenarios and source-labelled route wall selection."
---

# Class-location studies and segmented pipe walls

`ClassLocationStudy` calculates occupancy counts and location-class intervals from a
supplied route inventory. It evaluates every potentially governing sliding window,
preserves exact boundary observations, and compares an existing survey with planned
development. `ClassLocationRouteDesign` then evaluates explicit B31.8 design cases
for each class, Class 1 division and facility, using the typed pipeline kernel.

The result is a numerical screening record. Rules, survey qualifications, design
factors and their references are caller inputs. Every result retains
`engineeringApprovalRequired=true` and
`codeTableVerification=EXTERNAL_REVIEW_REQUIRED`. The implementation does not
establish regulatory acceptance or independently verify a licensed ASME table.

## Survey and rule basis

Each immutable `Building` has a unique survey identifier, projected route chainage,
signed perpendicular offset, occupancy-unit count, qualification kind and source.
Distinct records at the same coordinates remain distinct. Multiple dwelling units
can be represented by an integer occupancy count. Negative counts, repeated IDs,
nonfinite coordinates and chainages outside the declared route are rejected.

Supply every `Rules` value explicitly:

| Input | Meaning |
| --- | --- |
| `windowLengthM` | Length of the moving route window in the selected unit convention |
| `corridorHalfWidthM` | Perpendicular extent on each side of the centreline |
| `class1MaximumBuildings`, `class2MaximumBuildings` | Occupancy thresholds for count-based classes |
| `class1Division` | Declared Division 1 or 2; no qualification or design factor is inferred |
| `boundaryPolicy` | Maximum-window influence or explicit cluster-buffer interpretation |
| `clusterBufferM` | Longitudinal extension from qualifying cluster extrema |
| `publicAssemblyRadiusM` | Influence radius for a source-qualified assembly location |
| `multistoreyInfluenceHalfLengthM` | Extent over which the source confirms qualifying prevalence |
| `source` | Controlled rule, edition, unit and interpretation reference |

The public [49 CFR 192.5 text](https://www.ecfr.gov/current/title-49/section-192.5)
distinguishes occupancy counts, assembly conditions, multistorey prevalence and
class-boundary adjustment. It provides a public reference for these concepts;
its values do not establish equivalence with a selected ASME B31.8 edition.
In particular, 1600 m and the exact conversion of one international mile,
1609.344 m, are different inputs. Choose and record the applicable convention.

The corridor and window are closed: a supplied point exactly on an edge counts.
Survey coordinates represent caller-reviewed building locations or extent points.
The API does not determine whether a building footprint partly intersects the
corridor, project a GIS polygon onto a curved alignment, or infer inventory beyond
either route end. Those operations belong in the survey preparation. Windows stay
within the declared route; when the route is shorter than the requested window,
the whole supplied route is used and `shorterThanWindow` is reported.

## Exact sliding-window calculation

For a route of length `R` and an effective window length `L`, the window start lies
between zero and `R-L`. The maximum count can change at a building chainage or at
that chainage minus `L`. The calculation sorts the inventory, evaluates those
critical starts together with the route limits, and sweeps their start/end events.
Weighted counts use integer prefix sums. The work is proportional to `n log n` for
`n` inventory entries; it does not depend on an arbitrary station spacing.

For a group whose first and last buildings are `b_first` and `b_last`, a containing
window can affect stations from `b_last-L` to `b_first+L`, clipped to the route.
This is a geometric consequence of window containment, rather than a regulatory
boundary rule. The test suite independently enumerates station-constrained
critical starts and counts unsorted survey records directly. A separate example
has a qualifying start range only one metre wide that a 50 m start grid misses.

Segment values apply to their open interiors. `getBoundaryObservations()` and
`atChainage(x)` retain the closed-edge result at a transition, including a
zero-length tangency to an assembly influence area. This avoids assigning a
boundary point to an arbitrary neighbouring interval. Calculations use the
supplied floating-point coordinates without an added distance tolerance.

Each observation records the selected class/division, count-only sliding-window
class, governing occupancy count, count headroom and a governing window. A count
of ten with a Class 1 maximum of ten has zero headroom; one further unit crosses
that threshold. Headroom is undefined above the final count threshold and is
serialized as null. Special-location constraints can increase the selected class
independently of the count-only result.

## Boundary policies and qualified locations

`CONSERVATIVE_WINDOW` assigns the maximum count class over all windows containing
the station, combined with qualified special-location constraints.

`CLUSTER_BUFFER` assigns the class supported by each qualifying cluster, extending
its first and last projected building positions by the supplied buffer. The report
still retains the independent maximum-window count and count-only class. This
policy implements a declared longitudinal interpretation; it does not automatically
identify the legally applicable boundary rule. With spread-out groups, buffered
extents are not necessarily a subset of the maximum-window influence extents.

[PHMSA interpretation PI-95-0100](https://www.phmsa.dot.gov/regulations/title49/interp/pi-95-0100)
contains both January and April 1995 responses. The April response accepts both
arc and perpendicular/parallel approaches after reconsideration. This API's
cluster buffer is the longitudinal perpendicular/parallel construction. It does
not implement an arc-based cluster boundary. Preserve the selected project
interpretation instead of treating either construction as a universal rule.

`QUALIFIED_PUBLIC_ASSEMBLY` means that the source has already established the
applicable occupancy and frequency conditions. The local straight-route influence
half-length is `sqrt(radius²-offset²)`; a point exactly at the radius affects its
projected chainage only. A qualified outdoor area can have zero counted building
units. `CONFIRMED_MULTISTOREY_PREVALENCE` similarly confirms prevalence over the
declared influence extent. An ordinary building's name or individual height does
not establish prevalence. Special records retain their qualification source.

## Native Java example

The following synthetic metric example is executed by
`ClassLocationScreeningTest.executesDocumentedNativeStudy`. The rule source is
deliberately a project interpretation with an open edition review.

```java
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BoundaryPolicy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Building;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BuildingKind;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.DevelopmentComparison;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Rules;

Rules rules = new Rules(1600.0, 200.0, 10, 45, 2,
    BoundaryPolicy.CONSERVATIVE_WINDOW, 200.0, 91.0, 200.0,
    "Synthetic metric project interpretation; separate ASME edition review required");
List<Building> existing = Arrays.asList(
    new Building("housing-a", 1100.0, 20.0, 5, BuildingKind.OCCUPIED_BUILDING,
        "Synthetic existing survey"),
    new Building("housing-b", 1200.0, 200.0, 5, BuildingKind.OCCUPIED_BUILDING,
        "Synthetic existing survey"));
ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, existing, rules);
DevelopmentComparison development = study.withDevelopment(Collections.singletonList(
    new Building("planned-unit", 1250.0, -10.0, 1, BuildingKind.OCCUPIED_BUILDING,
        "Synthetic planned dwelling scenario")));

long existingCount = study.atChainage(1200.0).getGoverningBuildingCount(); // 10
long headroom = study.atChainage(1200.0).getCountHeadroomBeforeNextClass(); // 0
int futureClass = development.getFuture().atChainage(1200.0).getLocationClass(); // 2
double upgradedLengthM = development.getChangedLengthM(); // 2700.0
```

The existing snapshot is unchanged. Positive-length upgrades and exact boundary
changes are reported separately. Adding inventory must not reduce a count or
class. A development result identifies where review is needed; it does not decide
MAOP, approve a class change or automatically prescribe replacement pipe.

## Segmented wall selection and tonnage

Pass a study, explicit `AsmePipelineDesignInput` cases, and any nonoverlapping
`ClassLocationRouteDesign.FacilitySection` records to
`ClassLocationRouteDesign.calculate`. Each case key consists of location class,
Class 1 division (zero for other classes), and facility type. A crossing case is
distinct from ordinary line pipe even at the same class. Overlapping facilities
require one reviewed combined interpretation; the API rejects ambiguous spans.

The design uses the union of class and facility boundaries. For each interior it
calls `AsmeB318PipelineDesignKernel`, selects a supplied catalogue wall, then
recalculates the complete case at that wall. Only a passing numerical reassessment
produces a selected thickness and steel mass. In particular, an available wall
does not repair a failed minimum test-pressure or bend-radius condition.

Steel tonnes use the selected wall's annulus area, material density and actual
segment length. The initial trial wall is preserved in its input object and is
not used as a substitute for the selected wall's mass. Per-class totals and the
whole-route total are null if a required case or acceptable wall is missing. A
missing segment never contributes a fabricated zero mass. Exact class-boundary
points still require joint and transition-detail review; this interior mass
calculation does not size fittings or transition pieces.

The synthetic regression with D = 0.6096 m, 7850 kg/m³ steel, 10 MPa design
pressure, 448 MPa SMYS and explicit project factors 0.72 and 0.60 selects catalogue
walls of 9.53 and 11.91 mm respectively. The planned unit in the example changes
2700 m to the latter wall. These values are executable fixtures, not a normative
factor or wall catalogue. See [typed onshore pipeline design](onshore_pipeline_design.md)
for all required factors, wall conventions and engineering limits.

## Strict JSON and generic MCP

`ClassLocationScreening.calculate(String)` returns a map for native callers.
`ClassLocationScreening.calculateJson(String)` returns JSON text accepted by the
existing generic MCP `runCapability` static-method contract. Callers can use the
same Java APIs from Python through the JVM bridge.

The complete small fixture is
`neqsim-process/src/test/resources/pipeline/class-location-static.json`. Required root fields are
`routeLengthM`, `rules` and `buildings`. Optional fields are `plannedBuildings`,
`queryStationsM`, `designCases` and `facilities`. A design case uses the complete
schema in `neqsim-process/src/test/resources/pipeline/onshore_project_basis.json`, including
source-labelled factors. Facilities require design cases. With both development
and design inputs, the facade returns existing and future wall receipts and a
tonnage change, or null when either total is unresolved.

The strict reader permits at most 16,384 characters and six nesting levels. The
facade also bounds existing/planned inventory and queries to 256 entries each,
design cases to 64, and facilities to 128. Unknown or duplicate keys, numeric
strings, fractional occupancy counts, trailing content and nonfinite values are
rejected. It reads explicit static input only; it does not load files, deserialize
an arbitrary process model, select a factor table or run a thermodynamic process.
The existing generic MCP route also enforces its five-second timeout and 262,144-byte
result limit. A large segmented wall receipt can exceed that output limit even
when its input fits; use the native Java/Python API to retain such a complete
study instead of reducing the survey to make a result fit.

## Verification and remaining review

Regression coverage includes an independent randomized weighted-count oracle,
duplicate positions, exact corridor/window edges, narrow critical start ranges,
short and empty routes, assembly tangency, multistorey qualification, both boundary
policies, immutable serialization, development monotonicity, Class 1 divisions,
facility factors, unavailable wall cases, and independent annulus-mass totals.
The native example and JSON fixture run in the focused suite.

The engineer remains responsible for complete survey coverage and building
extents, route projection, special-location qualification, the selected boundary
interpretation, edition-specific factors, MAOP/class-change obligations and all
loads outside the straight-pipe kernel. These are retained as review boundaries,
not inferred from a passing count or stress inequality.
