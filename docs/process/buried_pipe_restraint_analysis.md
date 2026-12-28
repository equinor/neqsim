---
title: Buried pipe restraint and transition screening
description: Explicit-factor axial stress, anchor force, soil-friction envelope and free-end movement at buried-to-flexible pipeline transitions.
---

# Buried Pipe Restraint and Transition Screening

`neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis` provides a stateless,
typed calculation for straight buried pipe approaching flexible station piping. It evaluates a
fully restrained stress reference, the force difference at the transition, and both bounds of
a supplied constant-friction soil model. It records quantitative specialist referrals when
stress, anchor force, movement or available buried length requires further analysis.

The implemented scope is an elastic straight-pipe screen. It does not qualify a code edition,
derive soil resistance from a geotechnical standard, solve a buried bend, or certify the
station piping. Every stress factor, soil coefficient and referral threshold is a supplied
project input. Reports retain `codeConformityStatus=NOT_VERIFIED` and
`engineeringApprovalRequired=true`, even when all supplied inequalities pass.

## Equations, Units and Sign

Use differential pressure $p$ in MPa, outside diameter $D$ and selected analysis wall $t$ in m,
Young's modulus $E$ in MPa, and temperature change $\Delta T=T_{case}-T_{installation}$ in K.
The explicitly selected load-bearing wall supplies both the pressure stress and the steel/bore
areas. No extra mill-tolerance or corrosion factor is inserted by this API.

$$A_s=\pi t(D-t),\qquad A_i=\frac{\pi}{4}(D-2t)^2.$$

For a thin wall in plane stress, zero axial strain gives

$$\sigma_h=\frac{pD}{2t},\qquad
\sigma_L=\nu\sigma_h-E\alpha\Delta T.$$

The pressure end-cap force belongs to the free side of the transition. Force equilibrium gives

$$F=pA_i-A_s\sigma_L
  =pA_i+A_s(E\alpha\Delta T-\nu\sigma_h).$$

The implementation converts MPa to Pa when calculating force in N. Positive force tends to
move the pipe out of the buried zone toward the station; negative force denotes contraction.
The reference stress is the fully restrained state, rather than the varying stress throughout
the transition.

Both equivalent-stress measures are reported:

$$\sigma_{VM}=\sqrt{\sigma_h^2+\sigma_L^2-\sigma_h\sigma_L},$$

$$\sigma_{Tresca}=\max(|\sigma_h-\sigma_L|,|\sigma_h|,|\sigma_L|).$$

Including the zero radial principal stress in Tresca matters when the two in-plane stresses
have the same sign. `StressLimits` selects which measure is checked. The two utilisations are
$|\sigma_L|/(k_LSMYS\,T_f)$ and $\sigma_{selected}/(k_CSMYS\,T_f)$, with explicitly supplied
longitudinal/combined factors and a case-specific temperature strength factor. A code or edition
label does not cause a table lookup.

## Explicit Soil Envelope

The screening model uses

$$N'=c_N\gamma HD+(\rho_sA_s+\rho_cA_i)g,\qquad
f=\mu k_{coat}N'.$$

Here $H$ is depth to the **pipe centreline**, not crown cover. Soil unit weight $\gamma$ is in
N/m3, already including gravity. $c_N$ is an explicit normal-load multiplier; $k_{coat}$ is an
explicit coating/interface factor; $\rho_c$ belongs to the individual load case. The API
requires nonnegative crown cover and records the soil reference. Groundwater buoyancy and
site-specific effective stress are not derived; select a suitable basis or use a geotechnical
soil-spring model when this simplification is insufficient.

`Soil` accepts lower and upper friction coefficients. `Soil.fromFrictionAngles` converts reviewed
interface angles using $\mu=\tan\phi$ while retaining the coating factor and model provenance.
The API does not infer a friction coefficient from a soil description.

For a semi-infinite straight transition with constant fully mobilized friction:

$$L_{va}=\frac{|F|}{f},\qquad
\delta_{end}=\frac{F|F|}{2EA_sf}.$$

The displacement follows by integrating the triangular axial-strain distribution from the free
end to the virtual anchor. Its sign is retained for cooling/contraction. Lower friction produces
larger movement and longer transition length; it does not change the fully restrained reference
stress when a sufficiently long restrained region exists.

At nonzero force and zero friction there is no finite virtual anchor. The result uses null length
and movement with `UNBOUNDED_ZERO_FRICTION`, plus a specialist referral. It never emits JSON
Infinity or substitutes zero displacement. At zero force the corresponding length and movement
are zero, including the zero-friction limit.

`availableBuriedLengthM` is optional. A shorter length than $L_{va}$ produces
`INSUFFICIENT_BURIED_LENGTH` and a referral to a finite-length analysis. The reported
`semiInfiniteEndMovementM` remains a hypothetical semi-infinite reference in that case, not the
actual movement of the short segment. If length is unknown, the result states
`BURIED_LENGTH_NOT_VERIFIED`; no restrained-zone feasibility is implied.

## Typed Java Example

The following is a synthetic project case, with an explicitly selected nominal 10.31 mm wall,
80 kg/m3 contents and a simple soil normal-load model. Its factors are not licensed table evidence.

```java
import java.util.Collections;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis;
import neqsim.process.mechanicaldesign.pipeline.BuriedPipeRestraintAnalysis.*;

PipeSection pipe = new PipeSection(0.6096, 0.01031, 448.0, 207000.0,
    0.3, 11.7e-6, 7850.0, "Synthetic X65 example, nominal analysis wall");
Soil soil = new Soil(1.2, 18000.0, 2.0, 0.3, 0.6, 1.0,
    "Synthetic project soil envelope; geotechnical verification remains open");
StressLimits limits = new StressLimits("ASME_B31_8", "project-screening",
    0.9, 0.9, CombinedCriterion.TRESCA, "Explicit project operating-case factors");
LoadCase operation = new LoadCase("operation", 10.0, 50.0, 5.0, 80.0, 1.0,
    "Synthetic load case and explicit temperature factor");
Input input = new Input(pipe, soil, limits, Collections.singletonList(operation),
    2.0e6, 0.1, 1000.0);
Result result = BuriedPipeRestraintAnalysis.analyze(input);
System.out.println(result.toMap());
```

For this case, hoop stress is 295.635 MPa, axial stress is -20.295 MPa, von Mises stress is
306.287 MPa and Tresca intensity is 315.930 MPa. The transition force is 3.118468 MN. With
the explicit 0.9 factor, the Tresca utilisation is approximately 0.784; the von Mises alternative
is approximately 0.760. These are different criteria, so their utilisations must not be mixed.

| Friction coefficient | Axial friction (kN/m) | Virtual anchor length (m) | Semi-infinite movement (mm) |
|---:|---:|---:|---:|
| 0.3 | 8.41283 | 370.680 | 143.845 |
| 0.4 | 11.21710 | 278.010 | 107.884 |
| 0.6 | 16.82566 | 185.340 | 71.923 |

The 0.4 row is a separate evaluation between the two envelope bounds. The 2 MN anchor threshold
and 100 mm movement threshold in the example generate referrals to pipeline/station stress and
civil engineering. A passed straight-pipe stress screen does not clear those transition demands.

## Load Cases and Process Temperatures

Supply separate named operation, hydrotest, shut-in and minimum-temperature cases. Each case
retains its own pressure, operating/tie-in temperatures, contents density and temperature factor.
Water density in a hydrotest case affects normal load and friction; it must not silently reuse
the operating gas density. Cooling preserves negative transition force and displacement.

`fromPipeOutlet(id, model, externalPressureMPa, installationTemperatureC,
strengthTemperatureFactor, reference)` reads an existing calculated `PipeBeggsAndBrills` outlet.
It uses the current outlet temperature/density and subtracts supplied external absolute pressure
from the model's absolute pressure. It does not run, flash or mutate the model.

`fromTemperatureProfile(prefix, temperaturesK, pressureMPa, installationTemperatureC,
densityKgM3, strengthTemperatureFactor, reference)` creates independent uniform-temperature
sensitivity cases from a pipe profile. It does **not** integrate spatially varying axial restraint;
that needs the appropriate structural model. Up to 64 distinct cases are supported per assessment.

## JSON and Generic Capability Use

`BuriedPipeRestraintAnalysis.calculateJson(String)` returns a JSON **String**, compatible with the
existing scalar-return generic capability runner. It delegates to the same typed calculations.
The shared `PipelineJsonInput` reader rejects duplicate fields, trailing data, excessive nesting
and inputs longer than 16,384 characters. Engineering schema checks reject unknown fields,
missing sources, nonnumeric numbers and invalid geometry/factors; no defaults supply a missing basis.

The input schema has these top-level fields:

| Field | Required contents |
|---|---|
| `pipe` | `outsideDiameterM`, `wallThicknessM`, `smysMPa`, `youngsModulusMPa`, `poissonRatio`, `thermalExpansionPerK`, `steelDensityKgM3`, `reference` |
| `soil` | `centrelineDepthM`, `unitWeightNPerM3`, `overburdenMultiplier`, `lowerFrictionCoefficient`, `upperFrictionCoefficient`, `coatingFactor`, `reference` |
| `limits` | `code` (`ASME_B31_4` or `ASME_B31_8`), `edition`, `longitudinalFactor`, `combinedFactor`, `combinedCriterion` (`VON_MISES` or `TRESCA`), `reference` |
| `cases` | Array of `id`, `pressureMPa`, `operatingTemperatureC`, `installationTemperatureC`, `contentsDensityKgM3`, `strengthTemperatureFactor`, `reference` |
| Thresholds | Positive `anchorForceThresholdN` and `endMovementThresholdM` |
| `availableBuriedLengthM` | Optional positive length, or null if not established |

The `input` map in a result is directly reusable as this schema. Result cases include each
inequality's demand, resistance, unit, utilisation, pass state and source, plus both friction
responses. Referrals include the observed value, threshold, responsible discipline and reason.

## Verification and Limits

`BuriedPipeRestraintAnalysisTest` independently checks force equilibrium and numerically integrates
the axial-strain distribution. It covers the 24-inch friction envelope, signed contraction,
hydrotest/shut-in load separation, true plane-stress Tresca, interface-angle conversion, zero
friction, inadequate available length, immutable inputs/results, strict JSON and an actual
NeqSim pipe outlet/profile. These tests qualify the implemented formulas and state contracts;
licensed B31.4/B31.8 table selection and project engineering approval remain open.

Related mechanics and compatibility behavior are documented in
[Pipeline Mechanical Design](pipeline_mechanical_design) and
[Pipeline Mechanical Design Mathematical Models](pipeline_mechanical_design_math).
The feature scope originated in [NeqSim-Colab issue 596](https://github.com/EvenSol/NeqSim-Colab/issues/596).
