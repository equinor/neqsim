# Hydrogen and methane aqueous qualification references

These numerical observations support `NeutralGasBrineQualificationAssessmentTest`.
The assessment changes no parameter and does not treat a model comparison as an
experiment. A passing test establishes source parsing, concentration mapping,
finite results and equilibrium/inventory closure. Model errors remain visible in
the generated CSV files. It does not establish a 10% accuracy qualification.

## ELEGANCY hydrogen in NaCl brine

File: `h2_nacl_solubility_elegancy2019.csv`.

Primary source: G. Torín-Ollarves and J. P. M. Trusler, *Solubility of H2 in Brine
at Reservoir Conditions*, ELEGANCY deliverable D2.1.6, 2019-06-30, Table 1,
printed page 4 / PDF page 10:

<https://www.sintef.no/globalassets/project/elegancy/deliverables/elegancy_d2.1.6_h2-solubility-in-brine_v2.pdf#page=10>

All nine table rows are transcribed, without digitizing a plot. The temperatures
are 323.15, 373.15 and 423.15 K; NaCl molality is 2.5 mol per kg water throughout.
The source pressure is the **total bubble pressure**, in MPa. The source's
`u(pb)` is a **standard uncertainty of pressure**, not a solubility uncertainty.
No uncertainty in dissolved hydrogen is invented from that column.

The source supplies both salt-free hydrogen mole fraction `x2'` and hydrogen
molality `b2`. The CSV stores the mole fraction after dividing the printed
`10^3 x2'` column by 1000. It retains the independently printed molality rather
than recomputing and replacing it. The identity

```
b2 = x2' / ((1 - x2') * M_water)
```

is checked within rounding precision. `M_water = 0.01801528 kg/mol`; the water
mass denominator excludes both NaCl and dissolved gas. Conversion from MPa to
bara multiplies by ten.

The reported pure-water curves in Figure 2.4 are not transcribed as experimental
rows. A computed pure-water companion at each state is explicitly a **model
control**. The 394.7, 458.1 and 387.3 bara rows are retained as source-range
diagnostics beyond the initially proposed 300 bara engineering window.

The report is marked public by its authors. This fixture transcribes attributed
numerical observations; it does not redistribute the PDF, figures or prose, or
claim an open-content license for the report.

## Morrison and Billett salt effects

File: `h2_ch4_nacl_salt_effect_morrison_billett1952.csv`.

Original measurements: T. J. Morrison and F. Billett, *J. Chem. Soc.* (1952),
3819–3822. Numerical transcriptions were checked against H. L. Clever's
IUPAC Solubility Data Series source sheets:

- Hydrogen: volumes 5/6, printed page 68 / PDF page 85:
  <https://iupac.github.io/SolubilityDataSeries/volumes/SDS-5-6.pdf#page=85>.
  The indexed source sheet exposes three rows at 285.75, 303.15 and 322.55 K;
  only these three hydrogen rows are included. No fourth row is inferred from
  the broader temperature interval printed in the source heading.
- Methane: volumes 27/28, printed page 121 / page 66 of this PDF extract:
  <https://srdata.nist.gov/solubility/IUPAC/SDS-27-28/SDS-27-28-pages_56.pdf#page=66>.
  All four listed methane rows, 285.75–344.85 K, are included.

The measured salt coefficient is `log10(S0/S)/m_NaCl`, where `S` is absorbed
standard gas volume per kg water, and `m_NaCl = 1 mol/kg water`. At the same gas
standard state the gas volume conversion cancels, so the response is a dissolved
gas **molality ratio**. The source separately tabulates compiler-derived
mole-fraction coefficients; those are not the coefficients in this CSV.

The source sheets specify gas plus solvent vapor at 101.325 kPa total pressure.
The assessment therefore reports two distinct coefficients:

1. The raw aqueous-molality ratio at the reported total pressure.
2. The ratio after dividing each aqueous molality by its computed gas fugacity.

The second diagnostic removes the model's difference in gas fugacity between
the pure-water and brine companions. It is not silently substituted for the
source-pressure observable. No published experimental fugacity is claimed.

The methane source sheet gives estimated salt-coefficient error 0.010 kg/mol,
without assigning a modern coverage factor. The hydrogen numerical excerpt
does not establish an uncertainty here; none is assigned. The hydrogen point
at 303.15 K was already used to calibrate the library's effective H2–Na+
coefficient and is marked `existing_default_calibration`. It is **not an
independent holdout**. Other rows are evaluated without fitting in this change;
the undocumented history of legacy methane parameters prevents a claim that
these observations were never used in their original calibration.

## Eucken and Hertzberg methane Ostwald coefficients

File: `ch4_nacl_ostwald_eucken_hertzberg1950.csv`.

Original measurements: A. Eucken and G. Hertzberg, *Z. Phys. Chem.* **195**
(1950), 1–23. Numerical source: H. L. Clever's IUPAC Solubility Data Series,
volumes 27/28, printed page 120 / page 65 of this PDF extract:

<https://srdata.nist.gov/solubility/IUPAC/SDS-27-28/SDS-27-28-pages_56.pdf#page=65>

All seven tabulated Ostwald coefficients are included: two pure-water rows and
five NaCl rows, at 273.15 and 293.15 K, up to 2.77 mol NaCl/kg water. The source
labels `p1 = 101.325 kPa`, the methane partial pressure. The assessment adjusts
the total flash pressure to reproduce that partial pressure. It does not
silently treat it as total pressure.

The coefficient is the ratio of dissolved methane concentration per solution
volume to methane concentration in the gas at the measurement temperature.
It is not a gas molality. The calculation initializes phase mass density and
uses `x_guest * rho_phase / M_phase` for each concentration. Both absolute
Ostwald residuals and salt effects relative to the measured pure-water rows
are retained. The source's estimated relative error is 1%; no coverage factor
is specified. The 273.15 K liquid-water observations are retained with ice and
hydrate checks off, matching this liquid-solubility assessment; they do not
qualify solid-phase stability.

## Pure-water Henry controls

The Java assessment calls the existing `IapwsHenryLaw` implementation of
IAPWS G7-04 at 298.15, 323.15, 373.15, 423.15, 473.15, 523.15 and
573.15 K for each gas. These are **reference-correlation values**, not newly
measured observations:

<https://iapws.org/public/documents/yW0H3/HenGuide.pdf>

The three added temperatures overlap the 464.75--565.45 K McGee holdout
range. They test whether the molecular pure-water standard state already
explains the high-temperature residual before introducing pressure or gas-ion
parameters. The methane correlation is supported by high-temperature
experimental literature including Crovetto, Fernandez-Prini and Japas (1982),
*Solubilities of inert gases and methane in H2O and D2O in the temperature
range of 300 to 600 K*, <https://doi.org/10.1063/1.443074>.

The native CPA quantity is `lim(x_guest -> 0) phi_guest * P` in the forced
aqueous phase. The pressure is IAPWS water saturation pressure from the existing
`HumidAir.saturationPressureWater` equation. Solute inventories of 1e-10 and
1e-12 mol per mole water verify convergence to the dilution limit. Both
Statoil e-CPA and ordinary SRK-CPA are reported, so the zero-salt molecular
reference is examined before attributing all error to salt coefficients.

The IAPWS guideline permits reproduction with attribution. Its Henry constant
is defined at the solvent saturation pressure, not at arbitrary reservoir
pressure. No high-pressure accuracy is inferred from this comparison alone.
Ou et al. (2015), <https://doi.org/10.1016/j.fluid.2015.01.025>, is now a
frozen independent high-pressure pure-water holdout. All 239 Table 2 rows span
273.15--603.15 K and 5--140 MPa, retain the source's total-pressure and
mol-per-kg-water bases, and carry the paper's stated less-than-3-percent
solubility-uncertainty bound. No Ou row enters candidate selection or fitting.

The redistributable transcription comes from AquaSolDB v2.1
(<https://doi.org/10.5281/zenodo.23470595>), CC BY 4.0, repository commit
`2a2baede2f5bb228d68dfcc796c29907d2b2dd8d`. The source table is pinned to
`csv/solubility.csv` blob `ad22da8562cd10527f471287a68c46765e226793`;
printed values and page references are pinned to
`detail/printed_values.csv` blob `fffdbe18153ddece0985717cb15d47791461ffdf`.
Both the original paper and the compilation must be cited.

## Wolff et al. 2026 hydrogen water and NaCl observations

File: `h2_water_nacl_wolff2026.csv`.

Original measurements: Wolff, Singh, Giese, Spangenberg and
Schmidt-Hattenberger (2026), *Experimental investigation of hydrogen
solubility in water and synthetic brines at reservoir conditions*,
Frontiers in Energy Research, DOI
[10.3389/fenrg.2026.1919332](https://doi.org/10.3389/fenrg.2026.1919332),
Table 5. The article and its numerical table are licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). This fixture is a
manual transcription of all 32 Table 5 values, with attribution and no
numerical modification.

The source reports 16 pure-water and 16 NaCl observations at 295.15, 323.15,
348.15 and 373.15 K. Dissolved hydrogen is mol H2 per kg water. Table 5 labels
the pressure column only as `P (bar)`; the methods discuss equilibrium partial
pressure, while the apparatus measures reactor pressure. The table does not
make the wet/partial, total/guest, or absolute/gauge convention explicit.
The pure-water diagnostic therefore evaluates a total-absolute-pressure
**scenario**, retains the actual modeled hydrogen fugacity, and does not
relabel the reported pressure as fugacity. The production baseline covers all
16 water rows. The pressure/salt screen and experimental SRK--Pitzer solver
cover only the 12 rows at or above their declared 298.15 K lower bound; the
four 295.15 K rows are not extrapolated.

The brine is specified as 3 mol/L NaCl (175.3 g/L TDS), not 3 mol/kg water.
A conversion to molality requires the preparation density and temperature or
a gravimetric recipe. The Ketzin field-brine densities in the paper are not a
valid substitute for this synthetic preparation. All 16 brine rows are frozen
as an independent holdout but remain unevaluated; unmatched water and brine
pressures also preclude raw paired salt-response ratios.

The experimental reduction uses NIST hydrogen density. This makes the study
independent of the ELEGANCY and IAPWS fitting sources, but not an independent
gas-density validation of the Leachman reference EOS. Reference-EOS density,
wet-flash fugacity and measured dissolved inventory remain distinct
observables. No uncertainty is assigned from instrument precision alone, and
no fit or qualification claim is made from this fixture.

## Reproducible computation and current limits

Every two-phase calculation compensates water evaporation until the final
aqueous water mass is one kg. The specified NaCl amount then equals the final
aqueous salt molality. The model water mass uses the water component's own
molar mass, consistently with `getMolalityPerKgWater`; the IAPWS molar mass above
is only the source's mole-fraction conversion check and starting-feed estimate.
The assessment checks normalized component balance at
1e-10, molecular log-fugacity residual at 1e-8, aqueous electroneutrality and ion
confinement. Separate controls compare finite gas reservoirs, a cloned fluid,
and a return to the initial temperature and pressure.

The reports contain named observable columns, actual gas fugacity and partial
pressure, actual aqueous water and salt inventories, and residuals. No Na+/Cl-
interaction gauge is fitted and no global mutable parameter is changed.

These fixtures do not yet supply a high-pressure methane/NaCl qualification,
multiple-salt or natural-gas-mixture qualification, hydrogen pure-water
high-pressure experimental holdout, derivative qualification of a new
parameter set, or a full-flash performance comparison. They make those
remaining requirements measurable without declaring them solved.

## Candidate study reproduction

The following additional experiments on 2026-12-12 are explicitly separate
from the no-fit assessment. They do not alter the fixture contents or
the diagnostic source-role fields. They use per-system interaction setters,
never the global mutable Furst parameter array. Their reported numerical
parameters are research candidates, not production recommendations.

### Rejected H2 water-only candidate

Calibration uses **only IAPWS G7-04** at `T_i = 298.15 + 5 i K`, `i = 0..25`.
For each temperature, evaluate the forced-aqueous Henry limit at water
saturation pressure with 1e-10 mol H2 per mole water. Let `H0_i` be the value
with H2–water BIP zero and evaluate

```
r_i = ln(H0_i / H_IAPWS(T_i))
s_i = ln(H(k=0.1, T_i) / H0_i) / 0.1
```

Solve the two-parameter linear least-squares problem
`min sum_i [r_i + s_i (a + b (T_i - 350))]^2`, without fitting any salt data.
The solution is `a = -0.201337678781`,
`b = 0.00607568900613 K^-1`, equivalent to native CPA_T coefficients
`k0 = -2.32782883093` and `kT = 0.00607568900613 K^-1` in `k(T)=k0+kT*T`.
Use mixing rule 9 to retain the native temperature law and its derivatives;
setting only a temperature coefficient on an already selected constant rule
would not activate that law. Apply the symmetric pair to every configured EOS
phase. All gas-ion terms remain unchanged.

Evaluation of `T = 298.15 + 2.5 i K`, `i = 0..50`, gives Henry AARD 2.57642%,
bias -0.05128%, maximum 6.65856%. This is a denser check of the same reference
correlation, not 51 independent measurements. The two fitted temperature
parameters are structurally identifiable over this temperature interval; these
correlation samples cannot provide independent experimental parameter
uncertainties.

Against the untouched ELEGANCY nine-point fixture, at the exact source pressure
and final aqueous-water/salt basis, AARD is 35.17293%, bias -35.17293%, maximum
42.02304%. With no retuning to Morrison–Billett, the normalized salt coefficients
are 0.107349, 0.108082 and 0.109714 kg/mol at the three source temperatures.
The 285.75 K result extrapolates the water-only fit. Every evaluated gas/brine
state passed the same phase, water, balance, charge, ion and fugacity checks
used in the no-fit assessment. The candidate is rejected for gas–brine use:
it fails both the high-pressure brine target and preservation of the original
303.15 K salt calibration.

### Methane effective-sodium candidate with independent concentration series

For this separate candidate study, calibration uses the **four methane rows**
in the Morrison–Billett fixture, and evaluation uses the **seven Eucken rows**.
The latter are not included in the objective. This split is specific to the
candidate experiment and does not retroactively label the diagnostic fixture
or the historical default calibration.

Minimize the unweighted sum of squared errors in the raw published-pressure
salt coefficient `log10(m_water/m_brine)`, with one final aqueous kg water,
one mol NaCl, 0.1 mol methane reservoir, and total pressure 1.01325 bara.
The four observations have the same reported salt-coefficient error estimate.
Keep all molecular parameters and methane–Cl- coefficient `1.05e-4 m3/mol`
unchanged. Set only the system's methane–Na+ pair to

```
W(T) = W0 + W1 * (1/T - 1/298.15)
W0 = 1.61765536595e-5 m3/mol
W1 = -0.0409409943911 K m3/mol
W2 = 0
```

The reproducible local optimization starts at `W0=1.05e-4`, `W1=0` and uses
five Gauss–Newton iterations. At each temperature, evaluate the coefficient
derivative with centered `W0` increments of `1e-6 m3/mol`; the `W1` derivative
is that derivative multiplied by `(1/T-1/298.15)`. Solve the two-column normal
equations and update both coefficients, stopping early if the absolute updates
are below `1e-13 m3/mol` and `1e-10 K m3/mol`, respectively. Initialize the phase
before reading the fixed chloride gauge, then apply `setWijParameter`,
`setWijT1Parameter` and `setWijT2Parameter` to the methane–Na+ pair in every
configured electrolyte phase.

The four fitted salt coefficients give AARD 3.64997%, maximum 4.39760%. The
untouched Eucken absolute Ostwald observations give AARD 4.72658%, bias
-0.03391%, maximum 7.50263%. The evaluation enforces methane partial pressure
1.01325 bara and the actual solution-volume basis, including the two measured
pure-water controls. All numerical closure checks passed. Calibration covers
285.75–344.85 K at one-molal NaCl; evaluation covers 273.15 and 293.15 K up to
2.77 molal NaCl. The colder evaluation is a limited, explicitly checked
temperature extrapolation.

This establishes a feasible **low-pressure** candidate, subject to broader
qualification. It is not a high-pressure methane correction, independent
identification of both ion coefficients, or authorization to activate new
defaults. In particular, existing neutral BIP/density parameter provenance is
not reconstructed by this experiment. Neither candidate is included in the
production model or substituted for the no-fit CSV evidence.

`MethaneNaClCandidateAssessmentTest` preserves the methane experiment as a
separate executable assessment of the frozen coefficients. It does not repeat
the fit or use Eucken data to select parameters. Its four detail/summary outputs
are prefixed `methane-nacl-candidate-` and marked `EXPERIMENTAL_CANDIDATE`.
The calibration-source rows retain their original `source_role` alongside a
separate `candidate_role=FIT_CONTROL`; the Eucken rows have
`candidate_role=EVALUATION_NOT_USED_FOR_FIT`. The assessment reuses the no-fit
source-basis and numerical-closure helpers and checks default-system isolation,
clone behavior, finite gas inventory and state-history repeatability. AARD and
maximum-error regression tolerances of 0.01 percentage point reproduce the
recorded study and do not qualify a wider physical domain.

## Pressure controls for hydrogen and methane

The numerical observations in `gas_water_pressure_controls.csv` retain source units.
These supplementary comparisons were excluded from the Morrison–Billett fit.
They test that specific candidate outside its original pressure range. No
coefficient was fitted to these rows. Prior use in the underlying Henry or
salt correlations cannot be ruled out, so independent qualification remains open.

* WG34 rows use Wiebe and Gaddy (1934), JACS 56, 76–79, compiled by C. L. Young in
  [IUPAC SDS 5/6, printed p. 306](https://srdata.nist.gov/solubility/IUPAC/SDS-5-6/SDS-5-6.pdf#page=323).
  Use the four lowest pressures at each of 298.15, 323.15, 348.15 and 373.15 K.
  Pressure is in bar. Convert liquid mole fraction x to x / ((1 − x) × 0.01801528)
  mol/kg water. The compilation estimates ±0.05 K, ±0.5 bar and ±1% in x.
* SB82 rows use Stoessell and Byrne (1982), Geochimica et Cosmochimica Acta
  46, 1327–1332, [Table 1](https://ronstoessell.org/Publications%20and%20Data/Stoessell_and_Byrne_Salt.pdf#page=2).
  Use all distilled-water and single-salt NaCl rows at 298.15 K.
  Interpret the controlled system pressures as absolute, multiplying psia by
  0.06894757293168 for bar. Both salt and methane concentrations are mol/kg water.
  Reported precision is within 0.0005 mol/kg and pressure accuracy within 1 psi.
  The paper's author-hosted copy is linked for verification. Only numerical facts
  and our own identifiers are included here. No redistribution of either paper
  or blanket license for the source collections is implied.
* The nine ELEGANCY points use the existing fixture and conversions above.

Run `NeutralGasBrineQualificationAssessmentTest#pressureControls` with slow tests
enabled. The detail and summary filenames under target begin with
`neutral-gas-pressure-controls`. On screening rows, phase inventories, closure,
and aqueous_guest_molality describe the driving Statoil e-CPA flash. Only
model_value and its error describe the independent fugacity-based estimate.
There is no second phase split implied by that estimate.

### Experimental SRK/Pitzer comparison

For the pressure-dependent methane terms only, classify the SB82 NaCl
series as calibration overlap. Stoessell and Byrne (1982b) appear in
[Duan and Mao (2006), Table 2](https://doi.org/10.1016/j.gca.2006.03.018).
Do not count these rows as independent validation for that model.
The original evidence roles for the other candidates remain unchanged.
The 40 coupled calculations reuse the same measurements. The numerical
sweep adds no new observations.

## McGee et al. (1981) Table 1 methane holdout

The retained 30-row matrix comes from K. A. McGee, N. J. Susak, A. J. Sutton
and J. L. Haas, Jr., *The solubility of methane in sodium chloride brines*,
U.S. Geological Survey Open-File Report 81-1294 (1981),
[doi:10.3133/ofr811294](https://doi.org/10.3133/ofr811294), Table 1.
The primary report gives temperature in degrees Celsius, total pressure in MPa,
NaCl in mass percent and methane molality in mol/kg water. The report states
pressure accuracy within 1 psi and methane precision within 0.0005 mol/kg.

The fixture is transcribed from the exact GasBrineBench `v1.2.2` Git tag,
file `transcriptions_v1_2/10.3133_ofr811294/table_1.csv`, Git blob
`4bc066e4a43f56ab3ca2924837bfbad316b6bf29`. GasBrineBench data and
documentation are CC-BY-4.0. The fixture retains the published mass-percent
column and adds temperature in kelvin, pressure in bar and NaCl molality using
the compilation's verified conversion. The original USGS source and the
compilation are both attributed.

All 30 rows are frozen evaluation evidence: seven pure-water references and
twenty-three brines. They were not used in the Morrison-Billett candidate fit.
The 464.75--565.45 K range is outside the low-pressure candidate's calibration
domain and above the audited 0--200 degrees Celsius Burgoyne-Nielsen brine
validation range. Results are therefore diagnostic extrapolations, never a
parameter fit, promotion or qualification.



## Bounded methane-water CPA temperature-slope model selection

`MethaneWaterCpaTemperatureAssessmentTest` isolates the molecular interaction
identified by the high-temperature IAPWS diagnostic. The bundled INTER row 6933
uses

```
k_water,methane(T) = -0.827413423 + 0.0026055 T
```

with `T` in kelvin. The study preserves its 298.15 K effective value,
`k_anchor = -0.050583598`, and varies only one shared slope `b`:

```
k_candidate(T) = k_anchor + b (T - 298.15)
0 <= b <= 0.0026055 K^-1
```

The nonnegative lower bound prevents inversion of the existing temperature
trend; the upper bound is the current production coefficient. Both directional
composition limits retain the same base and slope, because the water-rich
infinite-dilution data cannot identify four directional Tx parameters.

Calibration uses only IAPWS G7-04 methane Henry values at 323.15, 373.15,
423.15, 473.15, 523.15 and 573.15 K, evaluated at water saturation pressure.
The objective is the unweighted mean squared logarithmic residual,

```
mean_i [ln(H_model(T_i) / H_IAPWS(T_i))]^2
```

and a deterministic 48-step golden-section search selects the bounded minimum.
The 298.15 K point is reported as an anchor control, not included in the
objective. IAPWS G7-04 and Crovetto, Fernandez-Prini and Japas (1982),
<https://doi.org/10.1063/1.443074>, define this reference basis. The detailed
report also evaluates the objective at slopes one fiftieth of the full bound
below and above the selected value, clipped to the bounds, as a local
sensitivity check.

All 30 McGee et al. (1981) rows remain independent holdouts: seven pure-water
and twenty-three NaCl-brine states at 464.75--565.45 K and 102.4--179.8 bara.
Neither family enters the objective. Baseline and candidate use the same total
pressure, final kg-aqueous-water basis, gas-ion terms, flash tolerances and
closure checks. The reports retain actual methane fugacity, salt molality,
phase topology, material balance, charge and molecular fugacity residuals.

The candidate is applied only through each test system's mixing-rule setters.
Fresh default systems, H2 controls, cloning and a changed-state return verify
isolation. No database coefficient, production default, pressure term, gas-ion
term, solver tolerance or public API changes. The selected value remains a
`MODEL_SELECTION_DIAGNOSTIC`. The Ou matrix is now frozen and evaluated as an
independent source-family holdout; independent scientific review and the
separate single-salt identifiability evidence remain promotion gates.
