# Staged ordinary PR-HV water-pair fits

These are exploratory calibration results, not qualified bundled parameters.
`INTER.csv`, shared/SRK/CPA tuples, pure-component inputs and defaults are unchanged.
The current delivery continues campaign #4576 after merged #5618.

## Source and frozen split

Chouireb et al. (2018), *Measurement and Modeling of Isobaric Vapor-Liquid
Equilibrium of Water + Glycols*, DOI10.1021/acs.jced.7b00945:

- Primary author-hosted SI: https://path.web.ua.pt/publications/acs.jced.7b00945_SI.pdf
- Primary article: https://path.web.ua.pt/publications/acs.jced.7b00945.pdf
- Compiler cross-reference: https://trc.nist.gov/ThermoML/10.1021/acs.jced.7b00945.html

`calibration.json` retains Table S3's 51 TEG/water points and Table S2's
54 DEG/water points. Composition is liquid **water mole fraction**, temperature
is K and pressure is absolute bara (printed MPa multiplied by10).
The SI states standard u(x)=0.001, u(T)=1K and relative u(P)=0.005. The main
article separately describes a0.05K thermocouple uncertainty; it is not used to
replace the SI table's1K measurement uncertainty. Printed duplicate DEG
coordinates at0.5bara, x_water0.627 and367.64K are retained and have their
printed multiplicity in this exploratory objective. Derived water activity
coefficients are not an independent second set of fitted observations.

The later [16 December primary-image audit](https://github.com/equinor/neqsim/issues/4576#issuecomment-7787168465)
verified original calibration table images and byte provenance. That receipt
supersedes the initial text-only retrieval restriction; it does not qualify
the fitted parameters or the independent partition sources below.
No manuscript or table image is redistributed; only measurement facts are retained.

Before fitting, the following TEG source families were reserved for future
validation, without using their predictions to select coefficients:

- Mostafazadeh et al.2009, DOI10.1021/je800675u:18 binary boiling temperatures
  and18 gas-water mole fractions at85kPa; keep its ternary toluene data separate.
- Aniya et al.2015, DOI10.1016/j.fluid.2015.07.030: independent T-x isobars at
  53.33,66.66,79.99 and95.99kPa.

Their numeric tables, uncertainties and source independence still need admission.
They are reserved source families, not completed or passing holdouts. Independent
DEG validation, pure vapor-pressure reconciliation, freezing/water-activity
controls and inhibitor partition remain pending. Neither a cold liquid model nor
100-400K applicability follows from these near-atmospheric boiling data.

## Model and fit

The model is ordinary `SystemPrEos`'s PR alpha polynomial, with critical inputs
read from current `COMP.csv`, linear covolume and the infinite-pressure,
covolume-weighted modified-NRTL HV expression. It is not ordinary NRTL,
MHV1/MHV2, PRSV, CPA or the source article's soft-SAFT model.
R is absorbed into the independent attraction/covolume calculation.

With glycol=1 and water=2, tau12=D12/T and tau21=D21/T. D has units K.
Both temperature offsets remain zero and nonrandomness alpha is fixed to the
shipped pair. Fit only the two directed D values, each bounded[-8000,8000]K.
The objective is the sum of squared bubble fugacity-closure residuals at measured
T/P/x divided by0.035, a declared temperature-scale surrogate, not a fully
propagated uncertainty likelihood or exact temperature-least-squares objective.
Four initializations are retained. Finite-difference fit-Jacobian singular values
report conditional sensitivity; they are not parameter confidence intervals.

| Input | TEG | DEG | Water |
| --- | ---: | ---: | ---: |
| Tc (K) |769.5|744.6|647.3|
| Pc (bara) |33.13|46.61|220.89|
| Acentric factor |1.2874|1.2011|0.344|

| Staged value | TEG first | DEG first |
| --- | ---: | ---: |
| Fixed alpha |0.1967|0.4739|
| D12 (K), glycol to water |762.0814061432|136.6510350581|
| D21 (K), water to glycol |-1944.2853043344|1087.9742706307|
| DT12, DT21 |0,0|0,0|

These values define complete **candidate** tuples only. Do not copy them to the
bundled `_PR` fields before admission. The TEG starts reached different local
solutions; the retained result has the lowest observed cost, not a claimed global
optimum. DEG's conditional Jacobian is more weakly constrained. No alpha, Tc, Pc
or acentric factor was fitted.

## Reproduction and results

From the repository root, using the repository devtools Python environment:

```sh
uv run --project devtools --locked --group optimization-docs python devtools/assess_pr_hv_water_glycols.py --output target/pr-hv-water-fit
uv run --project devtools --locked --group optimization-docs python -m unittest discover -s devtools/tests/huron_vidal -t devtools -p test_assess_pr_hv_water_glycols.py
```

The script reads the actual table rows and writes only to an explicit output
directory outside this read-only fixture. Both JSON reports retain every measured
coordinate, predicted bubble temperature, signed error, fitted values and all four
start costs, predicted vapor-glycol fraction, component log-fugacity closure and
composition normalization. Every returned root must close fugacity within1e-8. Replaying on a later table revision is a new baseline; preserve the
original outputs and source revision rather than silently replacing them.

| Calibration-only observable | Shipped shared tuple | Staged two-D candidate |
| --- | ---: | ---: |
| TEG,51 boiling temperatures, MAE K |131.9603|0.8564|
| DEG,54 boiling temperatures, MAE K |30.3452|1.0612|

The independent baseline search was widened to280-600K and found distinct-root
solutions for all105 points. A first measured-T +/-30K bracket missed49 TEG and
31 DEG roots; those were bracket limitations, not demonstrated EOS failures.
The wider search and changed thermodynamic roots explain these large baseline
errors. This is not a native-current-master flash result or global stability proof.

The new complex-step attraction derivative was independently compared with the
retained60-digit mole-difference solver for four gas/liquid roots. Both source
basis and arithmetic unit tests pass. `reference-projection.json` separately
retains eight forced-root comparisons on the available NeqSim3.29.0 reference
JAR with four current pure records overlaid. Maximum log-phi difference is
4.27e-14. This checks equations and directed values, **not** current-master
execution, a complete flash, fresh bundled `_PR` loading or native six-check
acceptance. The reference JAR is not redistributed.

## Admission and stop boundary

Before either candidate becomes a general table entry:

1. Verify primary table images/units/uncertainties and admit source-family holdouts.
2. Reconcile pure water/glycol vapor pressures before attributing binary errors.
3. Test independent boiling temperatures and both vapor/liquid compositions;
   add water activity/freezing and separate measured hydrate controls where available.
4. Qualify current ordinary PR with all six ThermodynamicModelTest assertions,
   independently resolved derivatives, Gibbs-Duhem, Hessian symmetry, order/amount/
   trace/history controls and repeated/changed-state flashes.
5. Add the complete qualified `_PR` tuple only after these gates; verify loading
   without setters from fresh fluids in both component orders and shared/SRK/CPA
   isolation. Target balance1e-10, normalization1e-12 and log-fugacity1e-8.
6. Complete current-head formatting/docs/hooks, Java8/adjacent tests and matched
   EOS rule2/rule4 init1/init3/full-flash cost with topology and solver-work evidence.

There is no new timing, allocation, independent hydrate, ice/brine or broad-range
qualification in this staged screen. A low calibration error is not admission.


## Native staged-fit consistency matrix

`HuronVidalStagedWaterGlycolTest` consumes `native-projection.csv`. Its eight
rows are the independent cubic-HV predictions already retained in
`reference-projection.json`, not the older reference engine's output column.
The test uses ordinary `SystemPrEos` and mixing rule4. Four baseline cases load
shared database tuples without setters; four candidate cases install complete
local test coefficients only. Neither case adds a bundled `_PR` entry.

For each row, both component orders cover380K/0.7bara,390K/0.8bara and restoration
to380K/0.7bara. Each state asserts the five existing
`ThermodynamicModelTest` identities at the unchanged default1e-10 accuracy and
`checkNumerically()` at the established HV finite-difference accuracy1e-6.
Serialization bytes must remain unchanged by the numerical checker. Independent
initial log-fugacities are compared within1e-10; repeat and independently
constructed fresh states within1e-12. These tolerances apply to the stated
numerical observables, not experimental errors.

Run the new matrix with:

```sh
./mvnw -pl :neqsim-process -Dtest=HuronVidalStagedWaterGlycolTest -Dsurefire.failIfNoSpecifiedTests=true test
```

These are forced gas/liquid phase roots. They do not establish global phase
stability, complete-flash inventory/fugacity closure, throughput, experimental
accuracy or fresh no-setter loading of a future candidate table entry. The
existing MEG/methanol gas/oil/water qualification remains complementary.

The r82 pure-pressure diagnostic adds a specific TEG adoption restriction:
ordinary PR with current769.5K/33.13bara/1.2874 pure inputs underpredicts the
NIST/Stull correlation by65.8–95.4% over387–550K. This is correlation disagreement,
not experimental AARD. Both the reference's primary measurements and independent
binary partition still need admission. A binary interaction fit cannot repair
the pure-glycol limit. Preserve ordinary PR defaults and the staged tuples while
qualifying any explicit pure-profile/alpha alternative separately. Full equations,
eight pressure values and high-precision refinement are retained in the
[r82 receipt](https://github.com/equinor/neqsim/issues/4576#issuecomment-7496709953).


## Complete staged-TEG coexistence matrix

`HuronVidalStagedTegFlashTest` uses `teg-flash-tielines.csv`, the51 unchanged
candidate rows from `TEG-screen.json`. For each independently predicted T/P/x/y,
the overall TEG feed is `z=(x_TEG_liquid+y_TEG_vapor)/2`, with water by closure.
The temperature is the **predicted** coexistence temperature, not the measured
boiling temperature. This is a synthetic numerical qualification feed, not
independent experimental validation or another calibration dataset.

Ordinary `SystemPrEos`, rule4 and standard multiphase checking recover both
endpoints without forcing a phase. Both insertion orders exercise initial,
repeated, shifted-temperature, restored and fresh fluids. At coexistence, all
six native thermodynamic checks are asserted; the five analytic identities keep
the default1e-10 accuracy and the numerical checker keeps the established1e-6
finite-difference accuracy. Every flash checks component balance1e-10,
phase/composition normalization1e-12 and interphase log-fugacity equality1e-8.
Endpoint mole fractions agree with the independent solution within1e-8 absolute,
a numerical tolerance consistent with the frozen fugacity gate. No physical
accuracy tolerance or native solver setting is changed.

Run both matrices with:

```sh
./mvnw -pl :neqsim-process -Dtest=HuronVidalStagedWaterGlycolTest,HuronVidalStagedTegFlashTest -Dsurefire.failIfNoSpecifiedTests=true test
```

The new test comprises51 parameterized cases and510 full flashes including both
orders and history/fresh controls. Its elapsed JUnit time is not matched throughput
or a speedup claim. Warmed alternating independent-JVM rule2/rule4 init1/init3 and
full-flash timings remain required for future parameter adoption. No candidate
is loaded from bundled `_PR` fields: the staged tuple remains local setters.

`reference-full-flash-screen.csv` and `reference-full-flash-manifest.json`
retain a separate210-row exploratory screen of both TEG and DEG, baseline and
candidate, on the explicitly older reference engine with current COMP/INTER
overlays. Some baselines return one phase or numerically invalid states; three
water-rich DEG candidate feeds return one phase. These are **not demonstrated
current-master defects**, and a one-phase zero interphase residual is vacuous.
NaN endpoints mean unavailable. Do not infer a physical rejection, patch the
current flash solver or relax tolerances from those older-engine results.
Reproduce a discrepancy on exact current source before assigning it to #2937.
Only the51 TEG candidate cases progress into the new native CI matrix here.
The baseline/DEG observations and engine identity remain visible rather than
being silently discarded. No parameter, alpha or default changes follow.


## Retained measured-coordinate partition diagnostic

Run `devtools/assess_pr_hv_water_glycols.py --partition-diagnostic --output target/teg-partition`
with the repository optimization-docs Python environment. This mode never calls
least-squares or updates the fitted tuples. It writes a pointwise JSON report
and `teg-partition-native.csv` for the existing18-row Mostafazadeh2009 binary
transcription in `../cpa-meg-water/`. The original CSV is unchanged; its SHA256
is c05603eccfaad9d921a810506e036056a7bf8b0563497665d3b8e2f1b50253f0.
The primary paper is DOI10.1021/je800675u and the retained compiler receipt is
[documented beside that CSV](../cpa-meg-water/README.md). Original table images,
measurement uncertainties and composition precision still need admission.
This diagnostic is reproduction evidence, not an accepted independent holdout.

Coordinates are371.55–421.25K,85kPa absolute (0.85bara), liquid water mole
fraction0.117–0.915 and vapor water mole fraction0.978–0.9999. Binary TEG
fractions are complements, not independent observations. A small relative water
error can conceal a much larger relative trace-TEG error; missing uncertainty
must not be inferred from the number of printed digits.

At each reported T/P/x/y, compare ordinary PR-HV liquid and vapor coefficients
in the fixed semantic order TEG/water. The signed component discrepancy is
`ln(x_i*phi_i_liquid/(y_i*phi_i_vapor))`. No flash, temperature adjustment or
composition normalization moves the reported state. The shipped model gives
TEG discrepancies−19.4324 to−2.5442; the staged two-D candidate gives−4.6950
to−2.6535. Staged water discrepancies are−1.0376 to+0.04430. The latter
improvement does not cure the inhibitor partition or the pure-glycol limit.
These are dimensionless model/data residuals, not numerical flash residuals,
measurement acceptance tolerances or a reason to activate the tuple.

`HuronVidalTegPartitionDiagnosticTest` consumes36 generated baseline/candidate
rows. It compares native coefficients with the independent ordinary-PR/HV
calculation, in both component orders, with repeated/changed/restored and fresh
states. All six native ThermodynamicModelTest returned checks are asserted at
the existing analytic1e-10/numerical1e-6 diagnostic accuracies. The independent
log-phi and signed discrepancies agree within1e-10; history checks use1e-12.
The test checks equations and reproducibility, not accuracy of the measurements
or a physical pass. Baseline fluids load their existing tuple without setters;
candidate setters affect each local test fluid only. No `_PR`, shared/SRK/CPA,
alpha, critical-property or default update follows.

Run the new slow matrix with the current core module selected:
`./mvnw -pl :neqsim-process test -Dtest=HuronVidalTegPartitionDiagnosticTest -Dsurefire.failIfNoSpecifiedTests=true`.
Independent source admission, pure-pressure reconciliation, activity/freezing,
binary/inhibitor partition, separate hydrate accuracy and matched rule2/rule4
performance remain prerequisites for a bundled water–TEG entry. No ice/brine,
other-pressure or process-wide validity is inferred here.
