---
title: Onshore crossing, buoyancy and upheaval screening
description: Native bounded route calculations with explicit factors, independent numerical controls, strict JSON adapters and review-required results.
---

# Onshore crossing, buoyancy and upheaval screening

`OnshoreRouteScreeningCalculator` provides three native route calculations. Each consumes an immutable
input snapshot and returns `EngineeringCalculationResult<OnshoreRouteAssessment>`. Its separate
checks expose demand, resistance, utilization, units, equation references and a pass/fail result.
Project sources remain attached to both the inputs and assessment.

| Calculation | Typed input and method | Static JSON adapter |
| --- | --- | --- |
| Uncased highway or railway crossing | `OnshoreCrossingInput`; `assessCrossing` | `OnshoreRouteScreening.calculateCrossing(String)` |
| Fully submerged empty and water-filled pipe | `OnshoreBuoyancyInput`; `assessBuoyancy` | `OnshoreRouteScreening.calculateBuoyancy(String)` |
| Elastic overbend and weight-only cover prism | `OnshoreUpheavalInput`; `assessUpheaval` | `OnshoreRouteScreening.calculateUpheaval(String)` |

All calculated cases retain `CALCULATED_REVIEW_REQUIRED`, including failures of a numerical check.
Missing data, unsupported model identifiers and physical-domain violations return `BLOCKED` through
the typed API. Unrepresentable derived numerics return `FAILED` without a partial assessment.
`allConstraintsSatisfied()` requires at least one check and every implemented check to pass. It is
not an engineering approval or a claim of code conformity.

## Uncased crossing equations and evidence

The implemented equation basis is explicitly identified as
`API-RP-1102-7-2007-ERRATA5-2014`. The [API addenda register](https://www.api.org/products-and-services/standards/addenda-and-errata)
identifies the seventh edition and its fifth errata. Use the controlled standard and the project
crossing basis to select the factors and check applicability. The implementation evaluates earth,
traffic, internal-pressure and principal stresses, then checks Barlow stress, equivalent stress,
girth-weld fatigue and longitudinal-weld fatigue. The API-authored
[Annex B examples](https://studylib.net/doc/28361622/api-1102-2017) provide independent regression
controls: the highway case passes and the initial railway wall fails equivalent stress.

Every chart factor, weld endurance limit and project factor must have a source. The source record
should identify the controlled edition, figure/table, geometry, soil data, selected axle/track
configuration, interpolation and reviewer. Supplied soil moduli, cover and bored diameter are
retained for that review; the helper does not select or digitize charts.

Equation references are retained per check. The pressure contribution to principal hoop stress uses
equation 7; the separate Barlow inequality uses equation 8. Heating contributes compressive
longitudinal stress. Railway peak stresses retain track multiplicity, while fatigue ranges apply
the corresponding track-factor division and explicit girth-weld position reduction. A railway
input must explicitly supply that reduction as one where no position reduction is taken.

The implementation requires positive diameter, wall, cover, bore, soil moduli, footprint area,
live load and chart factors; wall must be less than half the diameter and bore must be at least the
diameter. Pressure and thermal expansion may be zero. Temperature change is signed. Poisson's ratio
must be in `[0, 0.5)`; design, joint, temperature-derating and weld-position reduction factors must
be in `(0, 1]`. These are numerical/physical bounds, not certification of chart applicability.
Pressure, temperature, cyclic service and crossing arrangements outside the reviewed standard
scope require specialist analysis.

## Buoyancy, concrete thickness and discrete restraints

The pipe is fully submerged. The helper forms exact annular cross sections for steel, a single
non-concrete coating layer, and concrete. It calculates two content states independently: empty
and filled with the explicitly supplied water density. External water density is also explicit,
so freshwater is not silently replaced by seawater. Standard gravity is `9.80665 m/s2`; mass in
kg/m and force in N/m remain distinct.

Let $W$ be downward weight per metre and $B$ displaced-water force per metre. The project ratio
$s\ge1$ gives the implemented inequality

$$
sB\le W.
$$

For concrete sizing, let $D_b$, $A_b$ and $m_b$ describe the pipe and coating before concrete,
including contents in $m_b$. Adding concrete annular area $A_c$ gives

$$
m_b+\rho_cA_c\ge s\rho_w(A_b+A_c).
$$

When the no-concrete case fails and $\rho_c>s\rho_w$,

$$
A_{c,required}=\frac{s\rho_wA_b-m_b}{\rho_c-s\rho_w},\qquad
t_{c,required}=\frac{\sqrt{D_b^2+4A_{c,required}/\pi}-D_b}{2}.
$$

The calculation uses a cancellation-resistant form of the final expression. It returns the required
**total radial concrete thickness**, checks the supplied maximum thickness, and also reports the
margin at that maximum. A deficient base pipe with $\rho_c\le s\rho_w$ has no concrete solution
under this ratio: required thickness is `null` and the feasibility decisions explain why. A
fabrication cap is never returned as though it achieved the target. If the base pipe already
passes, zero concrete is the minimum; low-density concrete may make a thicker design worse.

Additional design resistance at the assessed concrete thickness is
$r=\max(0,sB-W)$. An anchor with supplied **design** uplift resistance $R_a$ has maximum spacing
$L_a=R_a/r$. For a fully submerged set-on weight with dry mass $M$ and bulk density $\rho_b$,
its contribution to the same factored balance is

$$
R_b=gM\left(1-\frac{s\rho_w}{\rho_b}\right),\qquad L_b=R_b/r.
$$

The weight's additional displacement therefore remains in the safety-factor balance. Nonpositive
contributions are marked unavailable. No-restraint-needed and no-option-supplied cases use explicit
decisions and `null` spacing, not infinity. Weights and anchors are alternative options; their
capacities are not added automatically. Anchor resistance must already include the project's
geotechnical and structural capacity factors. Installation, spacing practicality, load transfer,
local pipe stresses and loss of cover require review.

Geometry and densities must be finite and physically positive; coating and concrete thickness may
be zero. Current concrete thickness cannot exceed its explicit maximum. A zero coating may use
zero coating density. Zero set-on mass requires zero set-on density; positive mass requires positive
density. A zero anchor resistance explicitly disables the anchor option. Soil restraint, scour,
hydrodynamics, partial submergence and the flooding sequence are outside this calculation.

## Upheaval: declared elastic profile and cover model

The profile identifier must be `ELASTIC_HALF_SINE_FROM_STRAIGHT_PIPE`. This means an initially
straight stress-free pipe constrained onto a half-sine overbend with pinned zero-height ends.
The full half-sine span is $L$, crest height is $h$, and effective compressive force is $P$:

$$
y(x)=h\sin(\pi x/L),\quad k=\pi/L,\quad I=\frac{\pi}{64}(D^4-D_i^4).
$$

At the crest, the linear beam equilibrium $EIy''''+Py''+q=0$ gives

$$
q_{uplift}=\max\left(0,h(Pk^2-EIk^4)\right).
$$

The intrinsic-curvature assumption matters. For a pipe whose half-sine shape is itself stress-free,
this restoring-force term would not describe the same problem. Such an input is blocked instead
of being silently treated as the implemented model. The role of imperfection geometry and beam
equilibrium is discussed by [Karampour et al. (2013)](https://www.sciencedirect.com/science/article/abs/pii/S0141029613001119).
This helper is a local elastic equilibrium screen; it does not solve post-buckling, plasticity,
axial feed-in, soil mobilisation or the route's nonlinear response.

For a reviewed effective soil unit weight $\gamma'$, prism width $b$, crest cover $H$, net downward
pipe weight $w_p$ and mechanical uplift factor $f\ge1$, the implemented cover check is

$$
fq_{uplift}+\max(0,-w_p)\le\gamma'bH+\max(0,w_p),
$$

and the required cover is

$$
H_{required}=\max\left(0,\frac{fq_{uplift}-w_p}{\gamma'b}\right).
$$

The factor applies to the mechanical uplift; the supplied signed pipe weight enters the declared
project load combination directly. A buoyant pipe adds demand. No cohesion, friction, arching or
suction is credited. The water table, soil layering, drainage, cyclic degradation and mobilised
failure prism require a geotechnical basis. Treating a weight prism as available resistance is an
explicit model assumption, not a general lower-bound soil-capacity theorem.

The helper requires positive geometry, modulus, cover, prism width and effective soil unit weight.
Prism width must be at least the steel diameter. Compression and imperfection height may be zero;
net pipe weight is signed. Its small-slope domain is explicitly limited to $\pi h/L\le0.1$.
Elastic bending strain is reported for review. A zero measured height is not proof that an actual
route has no imperfections. Effective compression must come from a reviewed pressure, temperature,
restraint and installation-history calculation; it must not be replaced by wall axial force.

For externally analysed submarine global-buckling response envelopes, retain the separate
[DNV-RP-F110 response-screening kernel](dnv_rp_f110_global_buckling.md). It serves a different
calculation boundary and does not validate the assumptions of this onshore local model.

## Runnable Java example

This synthetic freshwater case is reproduced by
`OnshoreRouteScreeningTest.documentationExampleUsesExplicitInputsAndReportsTheEmptyCase`.
Imports are from `neqsim.process.mechanicaldesign.pipeline` and
`neqsim.process.engineering.calculation`.

```java
OnshoreBuoyancyInput input = OnshoreBuoyancyInput.builder()
    .geometry(0.5, 0.01, 0.003, 0.0, 0.15, "Synthetic geometry")
    .materials(7850.0, 950.0, 3000.0, "Synthetic dry bulk densities")
    .water(1000.0, 1000.0, "Freshwater site and water fill")
    .safetyFactor(1.1, "Illustrative project stability criterion")
    .restraints(5000.0, 2400.0, 20000.0, "Illustrative weight and design anchor capacity")
    .build();
EngineeringCalculationResult<OnshoreRouteAssessment> result =
    OnshoreRouteScreeningCalculator.assessBuoyancy(input);
OnshoreRouteAssessment assessment = result.getValue();
double requiredConcreteM = assessment.getQuantities().get("emptyRequiredTotalConcreteThicknessM");
```

The empty case requires approximately `0.0299622 m` total concrete thickness under the specified
ratio. At the assessed zero concrete thickness, it fails the empty buoyancy check and passes the
water-filled check. Its separate anchor and set-on-weight alternatives give maximum spacings of
approximately `21.2764 m` and `28.2547 m`. These illustrate the equations; they are not approved
construction spacings. The result remains review-required.

## JSON contract and generic capability invocation

The adapters accept at most 16,384 characters and two object levels. The root and each parameter
group must contain only the fields below. `caseId` is optional; every other listed field is required.
Each group includes a nonblank `reference`. Numeric values must be finite JSON numbers, including
explicit zeroes. Duplicate names, numeric strings, arrays, comments, trailing data and unknown
fields are rejected. Syntactically valid inputs outside numerical bounds return a typed `BLOCKED`
result. Returned maps contain readiness, the source-labelled input snapshot, checks, quantities,
feasibility decisions and model limitations.

| Adapter | Root fields and required parameter groups |
| --- | --- |
| `calculateCrossing` | `caseId`, `crossingType` (`HIGHWAY` or `RAILWAY`), `equationBasis`, `geometry`, `material`, `loads`, `soil`, `earthFactors`, `liveLoadFactors`, `configurationFactors`, `limits` |
| `calculateBuoyancy` | `caseId`, `geometry`, `materials`, `water`, `safetyFactor`, `restraints` |
| `calculateUpheaval` | `caseId`, `geometry`, `elasticModel`, `forceAndProfile`, `resistance` |

| Crossing group | Fields in addition to `reference` |
| --- | --- |
| `geometry` | `outsideDiameterM`, `wallThicknessM`, `coverDepthM`, `boredDiameterM` |
| `material` | `smysMPa`, `youngsModulusMPa`, `poissonRatio`, `thermalExpansionPerK` |
| `loads` | `internalPressureMPa`, `temperatureChangeK`, `liveLoadN`, `contactAreaM2` |
| `soil` | `description`, `unitWeightNPerM3`, `reactionModulusMPa`, `resilientModulusMPa` |
| `earthFactors` | `KHe`, `Be`, `Ee` |
| `liveLoadFactors` | `KH`, `GH`, `KL`, `GL`, `impactFactor` |
| `configurationFactors`, highway | `pavementFactor`, `axleFactor` |
| `configurationFactors`, railway | `hoopTrackFactor`, `longitudinalTrackFactor`, `girthWeldReductionFactor` |
| `limits` | `designFactor`, `jointFactor`, `temperatureDeratingFactor`, `girthFatigueLimitMPa`, `longitudinalFatigueLimitMPa` |

| Buoyancy group | Fields in addition to `reference` |
| --- | --- |
| `geometry` | `outsideDiameterM`, `wallThicknessM`, `coatingThicknessM`, `concreteThicknessM`, `maximumConcreteThicknessM` |
| `materials` | `steelDensityKgM3`, `coatingDensityKgM3`, `concreteDensityKgM3` |
| `water` | `externalDensityKgM3`, `fillDensityKgM3` |
| `safetyFactor` | `value` |
| `restraints` | `setOnWeightMassKg`, `setOnWeightDensityKgM3`, `anchorDesignResistanceN` |

| Upheaval group | Fields in addition to `reference` |
| --- | --- |
| `geometry` | `outsideDiameterM`, `wallThicknessM`, `coverDepthM`, `soilPrismWidthM` |
| `elasticModel` | `profileBasis`, `youngsModulusPa` |
| `forceAndProfile` | `effectiveCompressiveForceN`, `imperfectionHeightM`, `imperfectionSpanM` |
| `resistance` | `effectiveSoilUnitWeightNPerM3`, `effectivePipeWeightNPerM`, `loadFactor` |

Concrete request fixtures are available for
[crossing](../../../neqsim-process/src/test/resources/pipeline/onshore_crossing.json),
[buoyancy](../../../neqsim-process/src/test/resources/pipeline/onshore_buoyancy.json) and
[upheaval](../../../neqsim-process/src/test/resources/pipeline/onshore_upheaval.json). The adapter regression tests
read these exact files. Discover and inspect the class/method through the active runtime before
invoking its `static-json` route with `runCapability`. A source checkout or pending pull request
does not establish that a deployed server contains these APIs.

## Verification boundary

`OnshoreRouteScreeningTest` covers the published highway and railway examples, railway track/weld
fatigue separation, thermal sign, independent high-precision volume and beam reference calculations,
continuous concrete sizing, density-infeasible and thickness-capped targets, signed buoyancy,
cover pass/fail boundaries, the zero-profile/force threshold, immutable snapshots, serialization,
strict JSON parsing and the documented Java example. Chart interpretation, field soil resistance,
full route finite-element response and construction qualification require additional project evidence.

These helpers extend the native capabilities requested in
[NeqSim-Colab issue 599](https://github.com/EvenSol/NeqSim-Colab/issues/599). They do not change the
legacy mutable `PipeMechanicalDesignCalculator` seawater defaults or its stepped concrete-sizing API.
