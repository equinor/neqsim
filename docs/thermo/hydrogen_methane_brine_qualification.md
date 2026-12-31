---
title: Hydrogen and methane gas–brine qualification
description: Source-based diagnostics that distinguish pure-water Henry limits, absolute dissolved-gas inventory and NaCl salt effects.
---

`NeutralGasBrineQualificationAssessmentTest` provides a reproducible baseline
for issues #5830 and #5831. It reports errors in `SystemElectrolyteCPAstatoil`
without modifying the model's interaction parameters. Successful test execution
means the source conversions, phase equilibrium and inventories passed their
checks. It does not by itself establish accurate gas solubility.

## Recorded baseline results

The 2026-12-12 source-checkout run passed all five assessment tests with the
production thermodynamic parameters unchanged from master
`3f71d6880dc0a3cd9fc57f73220758efae2e99a2`. The detailed and summary reports gave:

| Reference and observable | Model | Points | Bias (%) | AARD (%) | Maximum absolute relative error (%) |
|---|---|---:|---:|---:|---:|
| H2, ELEGANCY absolute brine molality | Statoil e-CPA | 9 | -42.60 | 42.60 | 59.97 |
| H2, Morrison–Billett molality salt coefficient | Statoil e-CPA | 3 | +1.83 | 10.45 | 18.42 |
| CH4, Morrison–Billett molality salt coefficient | Statoil e-CPA | 4 | -78.26 | 78.26 | 81.34 |
| CH4, Eucken–Hertzberg absolute Ostwald coefficient | Statoil e-CPA | 7 | +46.79 | 47.86 | 124.64 |
| H2, IAPWS Henry constant | Statoil e-CPA | 4 | +52.75 | 60.34 | 152.67 |
| H2, IAPWS Henry constant | SRK-CPA | 4 | +52.75 | 60.34 | 152.67 |
| CH4, IAPWS Henry constant | Statoil e-CPA | 4 | +9.37 | 13.11 | 34.61 |
| CH4, IAPWS Henry constant | SRK-CPA | 4 | +9.37 | 13.11 | 34.61 |

Each error is relative to the observable named in that row. In particular,
Henry-constant errors are not dissolved-inventory errors: a larger Henry
constant means less dissolved gas at fixed fugacity. Salt-coefficient AARD is
also distinct from solubility AARD. The Morrison–Billett summaries use the
published-pressure observable; the fugacity-normalized coefficients are
retained in the detailed report.

At the motivating H2 state, 323.15 K, 120.1 bara and 2.5 molal NaCl, the model
gives **0.0263553 mol/kg water**, against **0.0611 measured** (-56.87%). Its
computed pure-water companion is only 0.0476278 mol/kg water. The model's
salt-free inventory is already below the measured brine inventory. Together
with the 68.77% excessive pure-water Henry constant at 323.15 K, this identifies
a molecular gas/water baseline error that cannot be assigned solely to the
NaCl coefficients. The zero-salt Henry results of e-CPA and ordinary SRK-CPA
coincide to the displayed precision.

For methane, the atmospheric-pressure salt response is much too weak. At
303.15 K the measured coefficient is 0.127 kg/mol, compared with a calculated
raw coefficient of 0.0271658 and a fugacity-normalized coefficient of 0.0277888.
The Eucken pure-water Ostwald rows have errors of -3.75% and +6.75%; their
concentrated-brine companions reach +124.64% and +104.07%. This isolates a large
salt-response defect even where the measured pure-water control is reasonably
reproduced. At higher temperature, the independent Henry comparison also
shows a molecular baseline limitation for methane.

Across the two-phase detail reports, the largest normalized component-balance
residual was 7.61e-15 and the largest molecular log-fugacity residual was
9.16e-13. No ions appeared in the gas and the charge residual was zero. Final
aqueous-water mass differed from one kg by at most 6.28e-11 kg. These small
numerical residuals establish that the much larger measurement deviations are
not a flash-convergence or concentration-denominator artifact.

## What the assessment measures

| Evidence | States | Observable |
|---|---|---|
| ELEGANCY D2.1.6, Table 1 | Nine H2/2.5 molal NaCl points; 323.15–423.15 K; 116.4–458.1 bara | Absolute mol H2 per kg aqueous water |
| Morrison and Billett (1952) | Three H2 and four CH4 points; one molal NaCl; 101.325 kPa total pressure | Base-10 salt coefficient on the dissolved-gas molality basis |
| Eucken and Hertzberg (1950) | Seven CH4 points including two pure-water controls; 273.15 and 293.15 K; 0–2.77 molal NaCl | Absolute Ostwald concentration ratio and volume-based salt effect |
| IAPWS G7-04 | H2 and CH4 at 298.15, 323.15, 373.15 and 423.15 K, in e-CPA and SRK-CPA | Infinite-dilution Henry constant at the solvent saturation pressure |

The [source and conversion record](../../neqsim-process/src/test/resources/data/chemistry_benchmarks/neutral_gas_brine_qualification.md)
links each source, states its pressure and concentration convention, and
identifies known calibration overlap. In particular, the H2 salt coefficient
at 303.15 K is already a default-parameter calibration point.

## Wolff 2026 independent hydrogen holdout

The Wolff et al. 2026 Table 5 fixture adds 16 pure-water and 16 synthetic
NaCl observations at 295.15--373.15 K and approximately 43--199 bar. It is
independent of the earlier ELEGANCY brine and IAPWS reference-correlation
evidence. All rows are retained before evaluating model accuracy.

Only the pure-water rows are currently executed. The unchanged Statoil e-CPA
baseline covers all 16 points. The pressure/salt diagnostic and experimental
SRK--Pitzer calculation cover the 12 points at or above their declared
298.15 K lower bound; the four 295.15 K rows are not extrapolated. They retain the reported pressure and
actual modeled hydrogen fugacity separately. The source labels pressure only
as `P (bar)`, so this is a total-absolute-pressure scenario and not a claim
that reported pressure equals hydrogen fugacity.

The 3 mol/L NaCl rows are not converted to molality or used to form salt
ratios. That requires the preparation density or a gravimetric recipe plus a
resolved gas-pressure convention. The paper's NIST density reduction is also
not treated as independent validation of the same hydrogen reference EOS.
This increment is diagnostic only: it does not fit parameters, modify a
production model or qualify hydrate behavior.

## Running the diagnostic

Run the tagged assessment explicitly from a configured source checkout:

```sh
./mvnw -Dtest=NeutralGasBrineQualificationAssessmentTest -DexcludedTestGroups= test
```

It writes four CSV reports beneath `target/`:

- `neutral-gas-h2-elegancy2019.csv`
- `neutral-gas-nacl-morrison-billett1952.csv`
- `neutral-gas-ch4-eucken-hertzberg1950.csv`
- `neutral-gas-pure-water-iapws-henry.csv`

Each also has a `-summary.csv` companion with bias, AARD and maximum absolute
relative error, grouped separately by source, model, gas and observable.

Each report keeps the source value, calculated value and relative residual in
named columns. The gas–brine reports also record final aqueous water mass, NaCl
molality, gas fugacity, actual partial pressure, component-balance residual and
molecular fugacity residual. All rows have `qualification_status=DIAGNOSTIC_ONLY`.

## Reading the results

Three different questions must be answered independently:

1. **Does the water model dissolve the right amount of gas?** The forced
   aqueous dilution limit is compared at the IAPWS reference pressure. A wrong
   zero-salt Henry limit cannot be repaired solely by a gas–salt coefficient.
2. **Does the model reproduce the absolute brine inventory?** ELEGANCY supplies
   measured hydrogen molality at reservoir pressure. The pure-water companion
   in this report is a computed control, not a measured pure-water holdout.
3. **Does it reproduce the salt response on the right basis?** The Morrison
   response uses gas molality; Eucken's Ostwald response uses concentration per
   solution volume. Their coefficients cannot be compared by substituting a
   mole-fraction ratio.

For each brine flash, the calculation adjusts the water feed until **one kg of
water remains in the aqueous phase**. This prevents water evaporation from
quietly changing the salt concentration. Source partial-pressure constraints
are also enforced where specified. Gas molality is obtained with
`getMolalityPerKgWater(phase)`.

The reports retain both the response at the published pressure and a separate
response normalized by computed gas fugacity. The normalization is an explicit
diagnostic; it does not overwrite the original observable or supply missing
experimental fugacities.

The flash checks require GAS+AQUEOUS, component-balance residual no larger than
1e-10, molecular log-fugacity residual no larger than 1e-8, ion confinement and
aqueous electroneutrality. Repeatability controls cover gas-reservoir size,
cloning and a return from a nearby state. These are numerical checks, separate
from comparisons to measured accuracy.

## Retained McGee high-temperature holdout

The frozen McGee et al. (1981) Table 1 matrix adds seven pure-water and
twenty-three NaCl-brine methane observations at 464.75--565.45 K and
102.4--179.8 bara. The assessment reports current Statoil e-CPA and the
unchanged low-pressure methane--Na+ candidate on total-pressure and final
kg-aqueous-water bases. It records calculated methane fugacity, final salt
molality, phase topology, inventory and molecular fugacity residuals.

This matrix is independent of the Morrison-Billett fit and Eucken-Hertzberg
evaluation. Its temperatures lie outside the candidate's calibration range,
so both model series are retained as `DIAGNOSTIC_ONLY`; no row is used for
fitting or promotion. Run the slow assessment and retain
`methane-nacl-mcgee1981-holdout.csv` plus its summary. The same evidence
bundle now also retains `neutral-gas-pressure-controls.csv` and
`pitzer-gas-pressure-controls.csv` with their summaries, closing the earlier
artifact-packaging gap without changing a thermodynamic parameter.

## Remaining qualification

A production parameter update still requires source-traceable calibration,
independent high-pressure water and brine holdouts, derivative checks and
performance checks. The present data do not establish methane/NaCl accuracy
across 1–300 bar, mixed-salt or natural-gas accuracy, or hydrogen accuracy over
all the requested salinities. Frozen evidence and reported residuals support
that next step; no default coefficient is activated by this assessment.

The smallest evidence-supported correction studies are separate: qualify an
H2–water temperature law against the pure-water reference before altering
H2–NaCl response; and qualify a methane–Na+ temperature law with the methane–Cl-
coefficient held fixed, retaining the Eucken observations as an independently
published concentration-series check. A single NaCl series cannot identify
separate cation and anion contributions. These candidate studies must preserve
the frozen source roles and cannot establish the missing high-pressure methane
or mixed-salt coverage by fitting the existing diagnostic rows.

## Bounded candidate studies, not activated

Two separate studies used the same source checkout and native system-scoped
interaction setters. They leave the production defaults, the three frozen
fixtures and the diagnostic test's source roles unchanged. The
[provenance record](../../neqsim-process/src/test/resources/data/chemistry_benchmarks/neutral_gas_brine_qualification.md#candidate-study-reproduction)
specifies their fitting grids, objectives and evaluation split.

**H2–water alone was rejected as a gas–brine correction.** A two-parameter
native `classic-CPA_T` interaction fitted only to the IAPWS pure-water reference
at 26 temperatures, 298.15–423.15 K, gave

$$
k_{\mathrm{H2,water}}(T)=-2.32782883093+0.00607568900613\,T,
$$

with `T` in kelvin. Over a 51-point reference-correlation grid, the Henry AARD
was 2.58% and the maximum error 6.66%. This grid measures the approximation of
the reference correlation; it is not an independent experimental holdout.
The untouched nine ELEGANCY brine observations still had **35.17% AARD and
42.02% maximum error**, all underpredictions. The normalized one-molal salt
coefficients became 0.10735, 0.10808 and 0.10971 kg/mol at 285.75, 303.15 and
322.55 K, against 0.097, 0.092 and 0.082. The first temperature also extrapolates
below the pure-water fit interval. Thus a good dilute-water fit does not
preserve the existing salt calibration or qualify high-pressure brine.

**A methane–Na+ candidate reproduced the limited low-pressure evidence.**
Holding methane–Cl- at 1.05e-4 m3/mol and retaining all molecular BIPs, a
two-parameter fit to the four Morrison–Billett methane coefficients gave

$$
W_{\mathrm{CH4,Na+}}(T)=1.61765536595\times10^{-5}
-0.0409409943911\left(\frac{1}{T}-\frac{1}{298.15}\right)
\quad \mathrm{m^3/mol}.
$$

The native `WijT2` coefficient was zero. The fitted salt-coefficient AARD was
3.65% (maximum 4.40%). Against all seven Eucken Ostwald observations, which
were not used in this fit, AARD was **4.73%, bias -0.03% and maximum error
7.50%**. This includes two unchanged pure-water controls. The evidence covers
the atmospheric-pressure temperature and concentration series described above;
the 273.15 K holdout also checks limited extrapolation below the 285.75 K
calibration boundary.

The methane result supports a narrowly scoped candidate for further study.
It does not qualify reservoir pressure, other salts, gas mixtures, caloric
derivatives, hydrate coupling or global default activation. Only the effective
Na contribution is identifiable with the chloride coefficient fixed; the
single-salt data do not determine both ion contributions independently. Neither
candidate is exposed as a production parameter option by this change.

### Reproducing the methane candidate

`MethaneNaClCandidateAssessmentTest` evaluates the frozen methane coefficients
above with local system overrides. It shares the no-fit assessment's flash,
water-basis, pressure-basis and closure helpers; no optimizer runs in the test.
Its three cases reproduce the four fitting-source observations, evaluate all
seven untouched Eucken observations, and check local-override isolation,
cloning, finite gas inventory and return to the original state.

```sh
./mvnw -Dtest=MethaneNaClCandidateAssessmentTest -DexcludedTestGroups= test
```

The separate outputs are `methane-nacl-candidate-morrison-billett1952.csv` and
`methane-nacl-candidate-eucken-hertzberg1950.csv`, with a `-summary.csv` for
each. Every detail and summary row has
`qualification_status=EXPERIMENTAL_CANDIDATE`. The original Morrison fixture's
`source_role` is retained, while a separate `candidate_role` records
`FIT_CONTROL` or `EVALUATION_NOT_USED_FOR_FIT`. This explicit experimental split
does not rewrite the source's role in the baseline assessment.

The regression checks reproduce the recorded AARD and maximum error to 0.01
percentage point. That tolerance checks the frozen calculation; it does not
define a new physical-accuracy acceptance criterion. The evidence collector
retains all four outputs and both fixture digests with the shared provenance,
and its manifest continues to report `qualification=not_assessed`.

### Bounded high-temperature methane-water slope assessment

The high-temperature extension separates the molecular reference from salt
response before another gas-ion parameter is considered. The current shared
water-methane CPA interaction is

$k(T)=-0.827413423+0.0026055T,$

with `T` in kelvin. Its effective value rises from -0.050583598 at 298.15 K
to 0.665928902 at 573.15 K. The bounded study preserves the 298.15 K value and
selects only one nonnegative shared slope no larger than the current one:

$k_{candidate}(T)=k(298.15)+b(T-298.15),\quad 0\le b\le0.0026055\ \mathrm{K^{-1}}.$

`MethaneWaterCpaTemperatureAssessmentTest` minimizes mean squared log Henry
error against the IAPWS/Crovetto saturation series at 323.15--573.15 K. It then
freezes that slope and reports baseline-versus-candidate results for all seven
McGee pure-water and twenty-three McGee brine states. The McGee matrix is an
independent high-pressure holdout and never enters the objective. H2, the
298.15 K anchor, fresh default systems, cloning and a changed-state return are
adjacent controls.

Run the diagnostic with:

```sh
./mvnw -Dtest=MethaneWaterCpaTemperatureAssessmentTest -DexcludedTestGroups= test
```

It writes `methane-water-cpa-temperature-calibration.csv`,
`methane-water-cpa-temperature-mcgee1981-holdout.csv` and
`methane-water-cpa-temperature-ou2015-holdout.csv`, plus summary files.
Rows include the base, slope, effective interaction, local objective
sensitivity, stated validity interval, total-pressure/fugacity basis and
closure residuals. Every row is `MODEL_SELECTION_DIAGNOSTIC`; the study
does not activate a database parameter, pressure term or gas-ion correction.
All 239 Ou et al. (2015) pure-water rows are a frozen independent
high-pressure holdout, never calibration data. They preserve the published
273.15--603.15 K, 5--140 MPa, total-pressure and mol-per-kg-water conventions,
with the source's less-than-3-percent uncertainty bound. Independent review and
separate single-salt identifiability evidence remain promotion gates.

Related guides: [Statoil electrolyte CPA](ElectrolyteCPAModel.md),
[Henry-law reference](henry_law_reference.md), and
[CPA-MM](electrolyte_cpa_mm.md).

## Pressure and salt screening at specified gas fugacity

The independent calculation below uses gas fugacity in bar from an equilibrated
phase, total pressure in bara, temperature in K and NaCl in mol/kg water.
It leaves the Pitzer flash, reference selection and ionic parameters unchanged.
Use only for a single molecular gas in water or NaCl solution.

```java
double screen = PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("hydrogen", 323.15, 120.1, 125.0, 2.5);
```

From Python with a running NeqSim JVM, the equivalent call is

```python
from jpype import JClass

diagnostic = JClass("neqsim.thermo.phase.PitzerGasSolubilityDiagnostic")
screen = diagnostic.estimateGasMolalityInNaCl("hydrogen", 323.15, 120.1, 125.0, 2.5)
```

The illustrative fugacity of 125 bar is an input. Use the actual gas fugacity
from the flash for measured-state comparisons. For each gas, divide fugacity by
the IAPWS saturation Henry constant on the molality scale. Multiply by
`exp(-0.1 V (P - Psat)/(RT) - k m)`, where V is in cm³/mol, P in bar, and k
is a natural-log slope. The pressure integral assumes a pressure-independent
apparent volume along each isotherm. This is a first-order sensitivity study.
The diagnostic windows cap extrapolation and do not establish accuracy.

* H2 uses the volume and salt polynomials from
  [Frontiers in Energy Research (2024), Eqs. 4, 9 and 10 and Table 3](https://doi.org/10.3389/fenrg.2024.1356491).
  We retain IAPWS for the Henry term and use the flashed gas fugacity.
  The screening window spans 298.15–423.15 K, up to 460 bara and 2.5 mol/kg NaCl.
* Methane uses the experimental 37.3 cm³/mol value at 298.15 K in
  [Wilhelm et al., Table XI](https://doi.org/10.1021/cr60306a003).
  Linear interpolation of the 285.75 and 303.15 K Morrison–Billett decimal
  slopes gives the 298.15 K estimate after multiplication by ln(10).
  Only 298.15 K, up to 52 bara and 4 mol/kg NaCl are admitted.
* Both require pressure at or above pure water saturation. These effective
  NaCl slopes cannot identify separate ion interactions or a complete Pitzer
  excess Gibbs energy. Do not apply them again to an already salted activity.

The pressure-control assessment compares 40 observations. Errors are absolute
relative deviations in dissolved gas molality, in percent.

| Gas and solvent | Points | Statoil e-CPA mean | Screen mean | Screen maximum |
| --- | ---: | ---: | ---: | ---: |
| H2 in water | 16 | 28.19 | 9.24 | 13.86 |
| H2 in NaCl | 9 | 42.60 | 5.82 | 11.42 |
| CH4 in water | 3 | 3.44 | 1.30 | 2.18 |
| CH4 in NaCl | 12 | 48.75 | 11.22 | 27.81 |

The frozen low-pressure methane CPA candidate gave 10.56% mean and 28.77%
maximum error on these twelve saline states. Both methane brine alternatives
miss the provisional 10% mean target. Keep them experimental. Gas mixtures,
reservoir-pressure methane, derivatives for caloric properties, reactive pH,
water activity and hydrates need independent evaluation.

## Experimental coupled SRK/Pitzer gas solubility

Use this opt-in calculation when total pressure is known and gas fugacity
must be solved along with water partitioning. The default SystemPitzer
configuration and its qualification status are unchanged.

```java
import neqsim.thermo.phase.PitzerGasBrineFlash;

PitzerGasBrineFlash result = PitzerGasBrineFlash.solve("methane", 298.15, 37.921165112424, 4.0);
double dissolved = result.getMolality(); // about 0.01611 mol/kg water
double fugacity = result.getFugacityBar(); // about 35.58 bar
```

Each call creates a fresh SystemPitzer with 10 mol of a single gas and equal
moles of sodium and chloride. A bounded secant update adjusts the water feed
to leave one kilogram of liquid water. Thus salt input is final molality.
The solver rejects missing phases, ion leakage, charge or inventory errors,
and excessive molecular log fugacity differences. It returns scalar results
for this temperature and pressure only.

The numerical window is 298.15–423.15 K above water saturation pressure.
Methane is limited to 300 bara and 4 mol/kg NaCl, hydrogen to 460 bara and
2.5 mol/kg. Convergence near saturation is not guaranteed. This window
limits extrapolation and does not establish experimental accuracy.

Both gases use the IAPWS Henry reference at water saturation and omit
neutral self interactions. Hydrogen uses the pressure integral and NaCl
slope above, divided equally between the two ion contributions with
zero ternary curvature. Methane uses the pressure difference of the reduced
standard chemical potential and the methane–NaCl terms in
[Duan and Mao (2006), equations 7–9 and Table 3](https://doi.org/10.1016/j.gca.2006.03.018).
For salt molality m, ln gamma is 2 lambda(Na) m + zeta m² with lambda(Cl)
set to zero by convention. These choices apply only to NaCl. The SRK vapor
and IAPWS intercept differ from the full published correlation.

The slow pressureControls test writes pitzer-gas-pressure-controls.csv
and a summary under target. Local absolute relative errors in percent were

| Gas and solvent | Points | Mean | Maximum |
| --- | ---: | ---: | ---: |
| Hydrogen in water | 16 | 9.26 | 13.86 |
| Hydrogen in NaCl | 9 | 5.72 | 11.35 |
| Methane in water | 3 | 1.45 | 2.38 |
| Methane in NaCl | 12 | 5.70 | 14.61 |

The methane brine series overlaps the interaction fit. Underprediction
at 4 mol/kg remains 13–15%. The 80-state methanePressureSweep checks
numerical closure and salting out, without adding measured points.
Independent high-pressure brine measurements are required before changing
defaults. Mixed gases, other salts, caloric derivatives, pH, water activity
accuracy and hydrate equilibria remain outside this validation.
