---
title: "Structure-H hydrate data and parameter qualification"
description: "Reproduce preliminary fits to experimental structure-H dissociation data and distinguish system correlations from component Langmuir or Kihara parameters."
keywords: "structure H, sH, hydrate, experimental data, parameter fitting, Langmuir, Kihara, COMP, dissociation pressure, qualification"
---

## Methane with a hydrocarbon promoter

The ordinary hydrate temperature and pressure operations compare sH with sI and sII for
water, methane and one of the three promoters below. The feed accepts `methylcyclohexane`, `neohexane` (also `2,2-dimethylbutane`) and `isopentane`, or the database names below.
The regression feed has excess liquid water and hydrocarbon promoter, with a gas phase.
Use a multiphase fluid flash so that the calculation can resolve all three fluid phases.

| Promoter | NeqSim name | ln C at 280 K | B (K) | Fit pressure AARD (4 each) | Independent pressure AARD |
| --- | --- | ---: | ---: | ---: | ---: |
| Methylcyclohexane | `M-cy-C6` | 9.306725 | 10167.53 | 0.61% | 11.63%, 4 points at 284.82–291.04 K |
| Neohexane (2,2-dimethylbutane) | `22-dim-C4` | 7.784383 | 5153.41 | 0.79% | 0.95%, 5 points at 274.30–280.30 K |
| Isopentane | `i-pentane` | 4.802019 | 3978.29 | 0.23% | No independent series used |

AARD is the mean absolute relative deviation in pressure in the offline parameter fit.
It uses pure-liquid water activity and dry binary Peng–Robinson fluid fugacities with
zero binary interaction coefficient. The Java flash evaluates the actual fluid-phase
water and guest fugacities. The promoter parameters are effective Langmuir constants
conditional on the host reference and methane parameters. No EOS interaction parameters
were adjusted. The original numerical tables are identified per row in the
[measurement data](../../neqsim-process/src/test/resources/data/chemistry_benchmarks/structure_h_methane_promoters.csv).
[Fit data](https://doi.org/10.1021/je00012a027) ·
[Neohexane validation data](https://doi.org/10.1021/je034086y) ·
[Methylcyclohexane validation and methane cage data](https://doi.org/10.1021/je500675q).

The end-to-end NeqSim PR-EOS pressure errors below include the gas, hydrocarbon liquid
and aqueous flash. The automated test runs the 21 temperatures through
`hydrateFormationPressureWithDiagnostics()` and checks the selected lattice and residual.
The [Java 8](https://github.com/equinor/neqsim/actions/runs/47559480216/job/145797530600)
and [Java 21](https://github.com/equinor/neqsim/actions/runs/47559480216/job/145797530562)
model checks passed 26 structure-H cases. A [separate run](https://github.com/equinor/neqsim/actions/runs/47559480323/job/145797176836)
passed 146 hydrate cases spanning sH, ice, inhibitors, Pitzer and finite hydrate amounts.
At 277.65 K the methylcyclohexane system gives **21.1925 bara**, compared with **21.37 bara** measured.

| Promoter | Java AARD on fit series | Java AARD on independent series | Largest independent error |
| --- | ---: | ---: | ---: |
| `M-cy-C6` | 0.78% | 12.05% | 14.13% |
| `22-dim-C4` | 0.90% | 0.91% | 1.12% |
| `i-pentane` | 0.41% | — | — |

Each 34-water unit cell has three small, two medium and one large cavity. Methane fills
the small and medium cages. The promoter fills the large cage. Each pair follows
`C(T) = exp(ln C280 + B * (1/T - 1/280))` in inverse bar. Methane uses
(−1.575999699, 3036.949159 K) and (−1.140163897, 2923.388810 K) for the small and medium
cages. These are regressions of the spherical Kihara cell integral over 265–301 K.
The [Mehta–Sloan empty host](https://doi.org/10.1002/aic.690400210) at 273.15 K and zero pressure uses 914.38 J/mol for the chemical-potential
difference, 846.57 J/mol for the ice enthalpy difference and 3.85 cm³/mol for the ice
volume difference. Conversion to the liquid reference subtracts 6009.5 J/mol and adds
1.601 cm³/mol. Heat-capacity curvature is neglected over this temperature interval.
Reproduce the parameters and the table from the repository root with
`python3 devtools/fit_structure_h_langmuir.py`.

```java
SystemInterface fluid = new SystemPrEos(277.65, 21.37); // K, bara
fluid.addComponent("methane", 5.0);
fluid.addComponent("water", 8.0);
fluid.addComponent("methylcyclohexane", 1.0);
fluid.setMixingRule("classic");
fluid.setMultiPhaseCheck(true);
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
HydrateEquilibriumDiagnostics onset = ops.hydrateFormationPressureWithDiagnostics();
String lattice = onset.getHydrateStructureName(); // sH
boolean comparedSH = onset.wasStructureHEvaluated();
double pressureBara = onset.getPressure();
double residual = onset.getHydrateResidual();
```

At fixed pressure use `hydrateFormationTemperatureWithDiagnostics()`. The legacy
`hydrateFormationTemperature()` and `hydrateFormationPressure()` populate the same result
through `getHydrateEquilibriumDiagnostics()`. Force sH in a temperature comparison with
`hydrateFormationTemperature(3)`. At fixed T and P use `hydrateTPflash()` for finite amounts.
The zero-based sH cage indices for `getCavityOccupancy(component, 3, cage)` are small (0),
medium (1) and large (2). The stable structure code is 3.

The evidence covers ternaries with one promoter and liquid water. The published boundary
guard allows 273.15–292 K and 14–150 bara for methylcyclohexane, 273.15–283 K and 12–37 bara
for neohexane, and 273.15–280 K and 24–45 bara for isopentane. These are numerical
limits around the data, not rectangular regions of uniform accuracy. In particular,
methylcyclohexane pressure predictions above the fitted temperature range are biased high.
Mixed natural gases, mixtures of promoters, inhibited water, other helper gases and Pitzer
sH calculations have no calibrated sH path here.

## Earlier halogenated-promoter study

Experimental data are available for a bounded first step in
[issue #4730](https://github.com/equinor/neqsim/issues/4730). The repository
contains 24 experimental markers extracted from a primary supporting-material
figure, provenance, an offline fitting tool, and numerical checks. The resulting
coefficients describe complete methane–water–promoter systems. They do not
qualify component parameters for COMP or enable sH in a hydrate flash.

These 24 measurements concern different large guests from the three hydrocarbon promoters above.

## Primary source and data basis

The source is *Enlargement of Structure-H Clathrate Hydrates by New Large
Molecular Guest Substances and Lattice Size Limitation*, Journal of Chemical &
Engineering Data (2023), [DOI 10.1021/acs.jced.3c00252](https://doi.org/10.1021/acs.jced.3c00252).
The measurements appear as colored markers in Figure S3, page 4 of the
[supporting material](https://acs.figshare.com/articles/journal_contribution/23557761).

The figure has vector markers. Their centers and axis coordinates were
extracted directly: the horizontal coordinate is linear in reciprocal kelvin,
and the vertical coordinate is logarithmic in reported MPa. Curve segments
and legend circles were excluded. These are reconstructed observations from
a published figure, rather than author-supplied numerical table entries.

The frozen files are
`neqsim-process/src/test/resources/data/chemistry_benchmarks/structure_h_jin2023_digitized.csv`
and its adjacent `.json` provenance record. They retain source DOI, figure/page,
source-PDF and derived-CSV SHA-256 checksums, marker coordinates, calibration,
chemical names, counts, and unresolved qualification details. Decimal digits in
the extracted coordinates aid reproduction; they do not establish experimental
precision. The original PDF is not redistributed. Its Figshare record labels
the source artifact CC BY-NC 4.0; the extracted factual coordinates are attributed.

The retrieved supplement identifies four sH systems, but does not establish a
complete fluid-phase/composition basis, the absolute/gauge pressure convention,
or the measurement-uncertainty budget. Pressures therefore retain the label
**reported MPa**. No bara conversion, uncertainty weights, or inhibitor/multiphase
qualification is inferred.

## Reproducible preliminary fit

Run from the repository root with Python 3.11 or later:

```bash
python3 devtools/fit_structure_h_dissociation.py --output /tmp/structure-h-fit.json
```

This command is offline and uses the Python standard library. The output
reports `source_pdf_audit: "NOT_RUN"` because a default run verifies the frozen
dataset and its checksum, without claiming to re-read the PDF.

For a byte-identical copy of the source PDF, the optional audit re-extracts
the axes and markers and compares every observation with the frozen CSV:

```bash
python3 devtools/fit_structure_h_dissociation.py --source-pdf /path/to/je3c00252_si_001.pdf --output /tmp/structure-h-fit.json
```

The audit requires PyMuPDF, already included in the devtools environment. The
[source download](https://ndownloader.figshare.com/files/41329983) must match
the checksum in the provenance record. No download occurs during fitting or CI.

The fitted equation is

$$\ln(P_{\mathrm{reported}}/\mathrm{MPa})=A-B/T$$

Here $T$ is temperature in K, $A$ is dimensionless, and $B$ is in K. Least squares
uses log pressure and a centered reciprocal-temperature coordinate to reduce
cancellation. The coefficients apply only to each complete source system and
the extracted temperature interval; extrapolation is unqualified.

| Large guest | Points | Temperature range (K) | A | B (K) | All-point pressure AARD (%) | Leave-one-out pressure AARD (%) |
|---|---:|---:|---:|---:|---:|---:|
| Iodocyclopentane (ICP) | 7 | 275.93–286.26 | 35.24082 | 9515.04 | 0.933 | 1.448 |
| Chlorocycloheptane (ClCHP) | 6 | 275.97–288.98 | 37.12752 | 10097.06 | 1.634 | 2.756 |
| Bromocycloheptane (BrCHP) | 5 | 277.78–287.96 | 35.71212 | 9650.02 | 0.882 | 1.724 |
| trans-1,4-Dichlorocyclohexane (t14DClCH) | 6 | 276.28–287.48 | 34.25062 | 9264.66 | 1.212 | 1.982 |

AARD is average absolute relative pressure deviation against extracted markers.
The largest individual leave-one-out error is 5.19%. The fixed internal holdout
uses the second and penultimate temperature in each system; the remaining
observations are used for fitting. Leave-one-out fitting excludes and refits
for every prediction target. Both are internal checks from the same publication,
not independent-study validation or experimental-accuracy claims.

The standard-library fitter reproduces a separately computed NumPy
least-squares result. Tests also cover a prescribed analytical curve, narrowly
spaced temperatures, invalid and rank-deficient inputs, corrupted data,
coordinate calibration, a deliberately perturbed marker, and reversed
pressure-temperature trends. The documented CLI runs in the test suite.

## Why these coefficients cannot be inserted into COMP

COMP hydrate fields describe guest–cage interactions. Equilibrium pressure of
a methane–water–promoter system is not a component/cavity Langmuir constant.
The JSON always reports `coefficient_type: "METHANE_WATER_PROMOTER_SYSTEM_CORRELATION"`
and `accepted_for_COMP: false`. It reports the physical component fit as blocked,
even when the preliminary pressure curve has small residuals.

For a vdWP sH model, the hydrate-water reference involves all three cavity types:

$$\ln f_w^H=\ln f_w^\beta-\sum_c\nu_c\ln\left(1+\sum_j C_{jc}f_j\right)$$

Here $f_w^H$ is hydrate-water fugacity, $f_w^\beta$ is empty-host water fugacity,
$f_j$ is fluid guest fugacity, $C_{jc}$ is the guest/cavity Langmuir constant,
and the cavity counts per water molecule are $\nu_c=3/34,2/34,1/34$ for
small, medium, and large sH cavities. Fugacity and inverse-fugacity units must
match. This equation states a model requirement; an executable sH equilibrium
model is not supplied by this fitting tool.

An unknown host reference, helper-gas occupancy, and large-guest occupancy can
compensate for each other in a pressure-curve fit. In the high-occupancy limit,
the logarithmic terms mainly constrain combinations of host and guest
parameters. A low curve residual therefore cannot establish unique physical
component coefficients.

Extending the model to these halogenated guests requires the following steps.

1. Fix a source-qualified sH host reference, cage geometry, and helper-gas
   parameterization, with consistent units and thermodynamic reference states.
2. Establish measured compositions, phase basis, pressure reference, and
   uncertainty; obtain independent holdouts. Prefer numerical tables when available.
3. Calculate water and guest fugacities using the intended NeqSim EOS/mixing
   rule and all relevant gas/oil/aqueous phases.
4. Fit identifiable guest Langmuir or Kihara parameters. Check parameter
   sensitivity and correlation, occupancy bounds, fugacity residuals,
   derivatives, and independent predictions.
5. Populate COMP only for supported components and integrate three-cavity
   structure selection and conserved amount calculations together. Preserve
   sI/sII numerical results and measured performance.

Missing data remain missing. Existing sI/sII values, copied extended-component
placeholders, and the system-correlation A/B values are not promoted to sH
component defaults. Issue #4730 tracks the broader physical qualification.

## Related documentation

- [Hydrate models](./hydrate_models.md)
- [COMP database and provenance](./component_database_guide.md)
- [Hydrate flash operations](../thermodynamicoperations/hydrate_flash_operations.md)
