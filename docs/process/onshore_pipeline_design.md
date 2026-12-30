---
title: "Typed onshore pipeline design screening"
description: "Explicit project factors, separate B31.4/B31.8 checks, wall selection and native route calculations."
---

# Typed onshore pipeline design screening

`AsmeB314PipelineDesignKernel` and `AsmeB318PipelineDesignKernel` evaluate straight,
elastic pipe using an immutable `AsmePipelineDesignInput`. They return the common
`EngineeringCalculationResult<AsmePipelineAssessment>` contract. A calculated case
has status `CALCULATED_REVIEW_REQUIRED`; a passing inequality does not approve the
pipeline or verify the complete standard.

These kernels register with `EquipmentDesignKernelRegistry`. The equation adapter
accepts explicitly named, unamended 2022 and 2025 editions. Edition support means
the equation-level interface is available; it does not mean that an embedded set
of licensed edition tables has been verified. Code-table verification remains
open. Supply the applicable factors and their sources as project inputs until that
review is complete.

## Inputs and provenance

The builder requires outside diameter, nominal wall, corrosion allowance, wall
convention, material properties, design/operating/test pressures, installation and
operating temperatures, restraint, stress criterion, facility and wall catalogue.
B31.8 additionally requires location class 1–4 and Division 1 or 2 for Class 1.
Other classes use division zero. A class or division does not silently choose a
design factor. Project inputs must identify and justify that choice.

Every numerical factor has a positive finite value, an origin (`CODE`, `COMPANY`
or `PROJECT`) and a nonblank reference. Required factors cover pressure design,
joint efficiency, operating and test temperature reduction, longitudinal and
combined limits, minimum test ratio, maximum test stress, bend radius and handling
D/t. The input snapshot preserves these sources in the result. `CODE` identifies
the caller's claimed source; it is not a verification stamp from NeqSim.

Two explicit wall conventions are supported:

| Convention | Assessment wall |
| --- | --- |
| `NOMINAL_LESS_ALLOWANCE` | Nominal wall minus corrosion allowance |
| `MINIMUM_LESS_ALLOWANCE` | Nominal wall multiplied by one minus the supplied negative tolerance, then minus corrosion allowance |

No automatic 0.875 factor is applied to B31.4/B31.8 pressure design. If the project
requires a minimum-wall basis, select it explicitly and retain its reference. The
material/temperature/factor choices remain independent for the two standards.

## Separate checks

Pressure capacity uses the membrane equation

\[
P_\mathrm{capacity}=\frac{2 S t F E_j T_f}{D}.
\]

Here `S` is SMYS, `t` the declared assessment wall, `F` the design factor, `E_j`
the joint factor and `T_f` the temperature factor. Stresses and pressures use MPa;
geometry uses metres. Operating hoop stress is `P D/(2t)`. Zero axial strain gives

\[
\sigma_L=\nu\sigma_h-E\alpha(T_\mathrm{operating}-T_\mathrm{installation}).
\]

Tension is positive. A second end-cap pressure term must not be added to this
restrained expression. Free closed-end pipe uses `sigma_L = sigma_h/2`. The caller
selects von Mises or Tresca equivalent stress; thermal strain, longitudinal stress
and combined stress remain separately visible.

The assessment contains independent demand, resistance, utilization, passing flag
and source for pressure design, absolute longitudinal stress, combined stress,
test hoop stress, D/t and minimum test pressure. Bend radius is checked when the
supplied radius is positive; zero explicitly declares no bend in this case. The
minimum test pressure uses the selected design-pressure or intended-MOP basis,
independently of the capacity of the installed wall.

## Standard wall selection

Supply the available nominal walls for the actual outside diameter and a controlled
API 5L, ASME B36.10M, vendor or project catalogue reference. The kernel selects the
smallest supplied wall that passes pressure, test stress, longitudinal, combined
and D/t checks. It does not snap the outside diameter or invent a catalogue.

The result separately reports the pressure-required nominal wall, test-required
nominal wall, whether the latter is larger, selected stock wall and steel mass per
metre. A selected wall does not fix a failed minimum test-pressure or bend-radius
input. Those independent checks remain failed. If no supplied wall passes, the
selection is explicitly null and a referral is returned.

## Referrals and engineering boundaries

Computed referrals retain rule, value, threshold, responsible discipline and
explanation. They include combined-stress utilization above 0.9, excessive D/t,
thick-cylinder conditions below D/t 20 and no suitable stock wall. Explicit project
facts cover sour service, hydrogen, CO2, liquid formation on decompression, fault,
landslide, HDD and river crossings, and AC interference. Unanswered facts cause an
incomplete-basis referral rather than being silently treated as false.

These membrane checks do not resolve fitting stress intensification, support and
soil springs, stress cycles, fatigue, ovality, corrosion growth, defects, strain
capacity, fracture control or project approval. Use the companion route tools and
the responsible specialist's structural/materials assessment for those decisions.

## Native route workflow

| Task | Native API | Result to retain |
| --- | --- | --- |
| Location classes and development scenarios | `ClassLocationStudy` | Governing counts, class intervals, facility basis, changed lengths and segmented walls |
| Test sections and sealed hold | `PipelineHydrotestPlan` | Both sides of every material transition, pressure windows, fill volume and thermal response |
| Soil restraint and buried-to-station transition | `BuriedPipeRestraintAnalysis` | Signed force, friction bounds, virtual anchor length, end movement and load cases |
| Isentropic decompression | `PipelineDecompressionCurve` | Pressure, temperature, equilibrium phases, sound/outflow/wave speeds and phase-entry bracket |
| Ductile fracture screening | `DuctileFractureArrestScreening` | Explicit toughness inputs, correction sources and applicability referrals |
| Crossings, buoyancy and overbends | `OnshoreRouteScreeningCalculator` | Separate stress, flotation/restraint and upheaval screening checks |

See [class-location studies](pipeline_class_location_study.md),
[buried-pipe restraint](buried_pipe_restraint_analysis.md),
[hydrotest planning](pipeline_hydrotest_planning.md),
[decompression and fracture screening](pipeline_decompression_fracture_screening.md)
and [onshore route checks](mechanical_design/onshore_route_screening.md).

## Java and generic MCP entry points

The typed Java kernels accept `AsmePipelineDesignInput` and an optional calculation
context. For bounded JSON input, `OnshorePipelineScreening.calculateB318` and
`calculateB314` return maps for Java applications. Their `calculateB318Json` and
`calculateB314Json` counterparts return JSON text compatible with the existing
generic MCP `runCapability` static-method contract. Invoke the exact discovered
class and method and parse the returned JSON text; do not widen MCP reflection
permissions to accept an unsupported return type.

The complete, executable input example is
`neqsim-process/src/test/resources/pipeline/onshore_project_basis.json`. It labels every numerical
factor `PROJECT` and is tested by both the native adapter tests and
`OnshorePipelineCapabilityTest`. Input is limited to 16,384 characters. Unknown,
duplicate, missing or mistyped fields, numeric strings, nonfinite values, trailing
data and excessive nesting are rejected.

The shared example uses D = 0.6096 m, wall = 0.01031 m, 10 MPa operating pressure,
SMYS = 448 MPa and a 45 K temperature rise. Independently calculated reference
values are hoop stress 295.635305528613 MPa, signed longitudinal stress
−20.2949083414161 MPa and von Mises stress 306.287460741984 MPa. The test suite also
checks a cold tensile case, free closed ends, Tresca, explicit tolerance, test-MOP
basis, unsupported editions, impossible stock selection and immutable snapshots.

## Community agents and skills

The community `neqsim-onshore-pipeline-design` skill and
`onshore-pipeline-design-agent` own data collection, case mapping, route scenarios
and the engineering report. They call these native APIs; they do not reproduce
the equations in Python or natural-language calculations. They must discover the
runtime capabilities before use. A source branch, a test reference or a community
catalogue entry does not make these APIs available in an older released JAR.

## References and verification still required

- ASME, [B31.8 Gas Transmission and Distribution Piping Systems](https://www.asme.org/codes-standards/find-codes-standards/b31-8-gas-transmission-distribution-piping-systems): relevant subjects include pressure design in 841.1.1, stress in 833, testing in 841.3 and bends in 841.2.3. Verify the selected licensed edition and all exceptions.
- ASME, [B31.4 Pipeline Transportation Systems for Liquids and Slurries](https://www.asme.org/codes-standards/find-codes-standards/b31-4-pipeline-transportation-systems-liquids-slurries): confirm applicable 402/403 stress and pressure requirements against the project edition.
- Linear isotropic plane-stress elasticity supplies the stated restraint and equivalent-stress equations. The equation tests verify implementation, not regulatory conformity or material qualification.

Keep a review item open for edition-specific factors, class/facility tables,
temperature limits, wall conventions, permitted test media and complete load cases.
Do not close that item merely because the source tests or generic MCP route pass.
