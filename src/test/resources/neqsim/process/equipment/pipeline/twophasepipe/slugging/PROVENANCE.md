# Published severe-slugging data used to validate the two-fluid slugging solver

Curated 2026-12-23. Read by `SevereSluggingCycleBenchmark`
(`neqsim.process.equipment.pipeline.twophasepipe.validation`) and used by
`PublishedSevereSluggingValidationTest` and `SevereSluggingCycleBenchmarkTest`.

All files are UTF-8 CSV with one header row, SI units in the column names and no commas or quotes inside a field.
An empty field means the source gives no value.

Status words used below:

- **PRINTED**: copied from a printed table or sentence of the source.
- **DIGITIZED**: read from a figure; the method is stated.
- **DERIVED**: computed from printed or digitized values; the rule is stated.
- **ASSUMED**: not in the source; chosen here and stated as an assumption.

Checks made on 2026-12-23 before the files were written:

- Tengesdal Tables A-2, A-3 and A-4: all 172 rows compared by script with the text layer of the report (0 differences).
- Tengesdal Table 4-3: all 17 rows compared by eye with the text layer.
- Malekzadeh Table 7.1: all 46 rows and 13 columns compared by script with the text layer of the thesis
  (0 differences).
- Taitel Tables 1 to 3: 119 of 122 rows found by script in the OCR text layer; the other 3 rows have OCR damage in
  the text layer and were confirmed on the page image.
- Jansen Tables 1 and 2: all 34 rows compared by eye with the text layer.

## 1. Tengesdal (2002), large-scale facility

**Source.** J. Ø. Tengesdal, "Investigation of self-lifting concept for severe slugging elimination in deep-water
pipeline/riser systems", PhD thesis, The Pennsylvania State University, 2002. Distributed as the final report of the
Tulsa University Severe Slugging Joint Industry Project and as BSEE Technology Assessment Program report 397:
<https://www.bsee.gov/sites/bsee.gov/files/tap-technical-assessment-program/397aa.pdf>. A journal summary is
Tengesdal, Sarica and Thompson, SPE Production and Facilities 18 (2003) 269-279, doi:10.2118/87089-PA.

**Facility (PRINTED unless marked).**

| Quantity | Value | Status |
|---|---|---|
| Flowline length | 19.81 m (65 ft) | PRINTED |
| Riser height | 14.94 m (49 ft, chapter 4) | PRINTED; the abstract prints 14.63 m. 14.94 m is used. |
| Internal diameter | 0.0762 m (3 in.), flowline and riser | PRINTED |
| Flowline inclination | -1, -3 and -5 degrees | PRINTED |
| Liquid | Crystex AF-M mineral oil, specific gravity 0.856 at 77 F | PRINTED (Table 4-1) |
| Liquid density | 856 kg/m3 | DERIVED from the specific gravity |
| Liquid viscosity | 0.020 Pa s | ASSUMED. The report gives only 18.9 cSt at 104 F (40 C). |
| Gas | compressed air | PRINTED |
| Temperature | 25 C | ASSUMED; not reported. |
| Separator pressure | 101325 Pa | ASSUMED; inferred from pressure plateaus of 224 to 227.5 kPa. |
| Gas standard state | 20 C and 1 atm, air density 1.204 kg/m3 | ASSUMED; "standard conditions" are not defined. |
| Upstream gas volume | 0.0784 m3 (17.19 m of 3 in. pipe) | FITTED, see below. |

**Upstream gas volume.** The report says variable-volume tanks could extend the effective flowline length to 280 ft
and shows an 11 ft3 vessel on the gas line, but it does not say which volume was connected in any run. With no
upstream gas volume the solver predicts steady flow where the experiment shows full severe slugging. One value,
0.0784 m3, was fitted once so that the period of Test 3 (Figure 5-6) is matched. It is held for every other
Tengesdal case. The Test 3 period is therefore not an independent check; all other Tengesdal numbers are.

### `tengesdal_2002_cycles.csv` (12 rows) — DIGITIZED

Severe-slugging cycles without bypass: inlet (flowline) pressure against time.

- Tests 1 to 4: experimental series of Figures 5-4, 5-5, 5-6 and 5-7 (PDF pages 109 to 112).
- Figures 4-42 and B-1 to B-7: two repeat runs each ("Fall 2001" and "Spring 2002" or two dated series).

How digitized: the figures are vector graphics. The pages were exported with `pdftocairo -svg` and the plotted
polyline vertices were converted to time and pressure with the axis frame taken from the grid-line coordinates. The
vertices are the anchor points of the plotted curves, about 2 to 3 per second; they are not guaranteed to be raw
samples.

How the columns were computed (the same rule is applied to simulated signals in `SevereSluggingCycleBenchmark`):

- A cycle starts where the pressure rises above the middle of the trace range plus 15 percent of the range, after it
  has been below the middle minus 15 percent of the range.
- `period_s` is the mean interval between successive cycle starts.
- `p_max_pa` and `p_min_pa` are the medians, over the complete cycles, of the cycle maximum and the cycle minimum.
- `n_cycles` is the number of complete cycles; `period_low_s` and `period_high_s` are the shortest and longest value
  (per cycle for Tests 1 to 4, per repeat run for the other figures).
- For Figures 4-42 and B-1 to B-7 the two repeat runs were analysed separately and then averaged
  (`n_repeats` = 2). The values of each repeat are in `digitization_notes`.

Notes:

- Tests 1 and 2 have only 2 and 3 complete cycles in the 300 s trace.
- Figures 4-13 and 4-20 of the report label the severe-slugging period of Test 1 as 79 s and of Test 2 as 66 s. The
  traces of Figures 5-4 and 5-5 give 83.0 s and 63.9 s. The trace values are used.
- Figure B-3 never reaches the full riser head (maximum about 196 kPa).
- Operating points are those printed in the figure captions (`vsl_m_s`, `vsg_std_m_s`).

### `tengesdal_2002_pressure_amplitudes.csv` (17 rows) — PRINTED

Table 4-3, "Pipeline pressure fluctuations for bypass and no bypass options for unstable flow cases". The no-bypass
column `dp_no_bypass_psi` is the one used for validation. `dp_no_bypass_pa` and `dp_bypass_pa` are DERIVED with
1 psi = 6894.757 Pa. The table does not print the inclination; -3 degrees is inferred from the section it belongs
to. The table does not say how maximum and minimum were taken (absolute or cycle average).

### `tengesdal_2002_flow_maps.csv` (172 rows) — PRINTED operating points, DIGITIZED regime

- Operating points and uncertainties: Tables A-2 (-1 degree, 56 rows), A-3 (-3 degrees, 55 rows) and A-4 (-5 degrees,
  61 rows; run numbers 34 and 35 are absent in the source). PRINTED.
- `observed_regime`: read from the symbols of Figures 4-7, 4-8 and 4-9. Each figure symbol (vector marker, exported
  with `pdftocairo -svg`) was matched to the nearest table row in log space. `figure_vsl_m_s` and `figure_vsg_m_s`
  are the symbol coordinates and `symbol_match_distance_log10` the distance in decades. The figures were plotted from
  slightly different rounded values than the tables.
- `UNCLASSIFIED` rows (6) have no symbol at their location in the figure: -3 degrees runs 28, 29 and 35 and
  -5 degrees runs 31, 32 and 33. They are kept in the file and are not scored.
- Counts: -1 degree 24 severe, 23 transition, 9 stable; -3 degrees 26 severe, 12 transition, 14 stable,
  3 unclassified; -5 degrees 30 severe, 7 transition, 21 stable, 3 unclassified.
- Column names follow `SevereSluggingBenchmarkHarness.readCsv`, but that reader rejects `UNCLASSIFIED`; use
  `SevereSluggingCycleBenchmark.readTengesdalFlowMaps`.

**Difference from the older file** `../validation/tengesdal_2002_3deg_flow_map.csv` (not modified). The older file
covers -3 degrees only with an independent digitization (26 severe, 14 transition, 15 stable). Operating points are
identical in all 55 rows. The regime differs in 3 rows: the older file labels runs 28 and 29 `TRANSITION` and run 35
`STABLE`; here they are `UNCLASSIFIED` because no symbol was found at those coordinates in Figure 4-8.

## 2. Taitel, Vierkandt, Shoham and Brill (1990)

**Source.** Y. Taitel, S. Vierkandt, O. Shoham, J. P. Brill, "Severe slugging in a riser system: experiments and
modeling", International Journal of Multiphase Flow 16(1), 57-68, 1990, doi:10.1016/0301-9322(90)90037-J. Copy read:
<https://multifasico.usuarios.rdc.puc-rio.br/MF-Taitel_Severe-Slugging-Risers.pdf> (scan).

**Facility.** Flowline 9.1 m at -5 degrees, riser 3 m, both 0.0254 m internal diameter (PRINTED). Air and tap water.
The gas volume upstream of the flowline is given as an equivalent length `buffer_length_m` of gas-filled pipe of the
same diameter: 1.69, 5.1 and 10 m (PRINTED), so the volume is that length times the pipe area. ASSUMED: separator
pressure 101325 Pa (not printed; Sancho, MSc thesis, IST Lisbon 2015, states 1 bar for this data set), temperature
20 C, water 998 kg/m3 and 1.0e-3 Pa s, gas standard state 20 C and 1 atm.

### `taitel_1990_cycle_times.csv` (122 rows) — PRINTED

Tables 1 (32 rows), 2 (50 rows) and 3 (40 rows). The source is a scan; the numbers came through OCR and every
OCR-ambiguous cell was checked on the page image.

- `observed_type` is the printed flow type; `observed_regime` is DERIVED from it: `CYCLIC` (cyclic with or without
  fallback, 82 rows), `UNSTABLE_OSCILLATION` (6 rows, Table 3) and `STEADY` (34 rows).
- `period_s` is the printed cycle time, to 1 s. It is empty for steady flow.
- `x_max_m` is the printed maximum liquid penetration into the flowline. Empty means "not observed" (Table 1). In
  Tables 2 and 3 a value of 0.00 for a cyclic case means a penetration below about 0.5 m could not be seen.
- `model_type`, `model_x_max_m`, `model_period_s` and `model_period_error_pct` are the printed results of the authors'
  own quasi-equilibrium model. `model_period_s` is empty where the model gives steady flow (printed as 0).
- No pressure amplitude is tabulated.

## 3. Jansen, Shoham and Taitel (1996)

**Source.** F. E. Jansen, O. Shoham, Y. Taitel, "The elimination of severe slugging - experiments and modeling",
International Journal of Multiphase Flow 22(6), 1055-1072, 1996, doi:10.1016/0301-9322(96)00027-4. Copy read:
<https://skoge.folk.ntnu.no/diplom/prosjekt08/tuvnes/Articles/THE%20ELIMINATION%20OF%20SEVERE%20SLUGGING_EXPR_andMODELLING.pdf>.

**Facility.** Same rig as Taitel et al. (1990): flowline 9.1 m, riser 3 m, 0.0254 m. Flowline at -1 degree, gas
buffer equivalent to 10 m of pipe, no separator back-pressure, air and water (PRINTED). Other properties ASSUMED as
for Taitel et al. (1990).

### `jansen_1996_choking.csv` (15 rows) — PRINTED

Table 1: riser-top choke at one setting, C = 120000 Pa s2/m2, where the time-averaged choke pressure drop is
C times the square of the liquid superficial velocity. The solver's outlet loss coefficient is defined by
dp = zeta * rho_m * j^2 / 2, so zeta = 2 C / rho_L = 240.5 for water (DERIVED).

### `jansen_1996_gas_lift.csv` (19 rows) — PRINTED

Table 2: gas injected at the riser base at a constant superficial velocity of 0.091 m/s at standard conditions.

Columns of both files: `observed_type` as printed; `observed_regime` DERIVED as for Taitel; `period_s` the printed
cycle time; `slug_length_max_m` the printed maximum slug length (empty with a note where the paper prints an asterisk
for "below 3.5 m, could not be measured" or "<3"); `model_*` the printed results of the authors' model (empty where
it gives no cycle). No pressure amplitude is tabulated.

## 4. Malekzadeh, Henkes and Mudde (2012)

**Source.** R. Malekzadeh, "Severe slugging in gas-liquid two-phase pipe flow", PhD thesis, Delft University of
Technology, 2012, chapter 7, <https://repository.tudelft.nl/record/uuid:b034c1e8-4226-4355-8fce-6f5ae642a5c0>.
Chapter 7 is R. Malekzadeh, R. A. W. M. Henkes, R. F. Mudde, "Severe slugging in a long pipeline-riser system:
experiments and predictions", International Journal of Multiphase Flow 46 (2012) 9-21,
doi:10.1016/j.ijmultiphaseflow.2012.06.004.

**Facility (PRINTED).** 65 m horizontal flowline followed by 35 m at -2.54 degrees, both 50.8 mm internal diameter;
vertical riser 15.5 m of 45 mm internal diameter; gas buffer 0.250 m3; air and tap water; atmospheric separator; gas
superficial velocities at 1.00 bara and 15.56 C; riser-top choke fully open with a measured single-phase coefficient
C = 24000 Pa s2/m2. The full-riser pressure difference is printed as 1.53 bar.

**How it is modelled.** The solver has one diameter, so 50.8 mm is used for the riser as well (ASSUMED
simplification; the real riser has 78 percent of that area). Choke loss coefficient zeta = 2 C / rho_L = 48.1
(DERIVED; the thesis does not say which velocity C refers to, the flowline superficial velocity is assumed).
Separator pressure 1.0e5 Pa, temperature 15.56 C, water 998 kg/m3 and 1.0e-3 Pa s (ASSUMED).

### `malekzadeh_2012_table_7_1.csv` (46 rows) — PRINTED

Table 7.1. Periods come from a Fourier analysis of the riser pressure difference (riser base minus riser top).

- `observed_type`: SS1, SS2, SS3 (severe slugging of type 1, 2, 3), USO (unstable oscillations), STB (stable).
  `observed_regime` is DERIVED: SS1, SS2 and SS3 are `CYCLIC` (29 rows), USO is `UNSTABLE_OSCILLATION` (9 rows) and
  STB is `STEADY` (8 rows).
- `period_s` is the printed period. Where the table prints two dominant periods ("92&138"), the first is `period_s`
  and the second `period_second_s` (cases 11, 15, 39 and 41).
- `riser_dp_max_pa`, `riser_dp_min_pa` and `riser_dp_amplitude_pa`: printed cycle-averaged maximum, minimum and
  amplitude of the riser pressure difference, converted from bar (DERIVED, 1 bar = 1.0e5 Pa).
- `olga_*`: the OLGA 6.3.0 results printed in the same table, in the same form.
- The stated uncertainty of the amplitude and of the flow rates is below 1 percent.
- Stable cases still have a printed period (11 to 53 s) and an amplitude of 0.23 to 0.41 bar; these are hydrodynamic
  slugs, not a severe-slugging cycle.

## 5. Fabre et al. (1990), via Malekzadeh (2012)

**Source.** J. Fabre, L. L. Peresson, J. Corteville, R. Odello, T. Bourgeois, "Severe slugging in pipeline/riser
systems", SPE Production Engineering 5(3), 299-305, 1990, doi:10.2118/16846-PA. The original was not obtained. The
case definition is Table 6.3 of the Malekzadeh thesis (PRINTED there) and the measurement is Figure 6.3 of that
thesis, which re-plots Fabre's riser-base pressure.

### `fabre_1990_case.csv` (1 row) — PRINTED case, DIGITIZED measurement

- Case (PRINTED): 25 m horizontal flowline, 13.5 m vertical riser, 0.053 m, air and water, outlet 1 bar, gas
  0.001173 kg/s, liquid 0.1412 kg/s, gas density 1.189 kg/m3, liquid density 1000 kg/m3.
- `vsl_m_s` and `vsg_std_m_s` are DERIVED from the mass rates, the tabulated densities and the pipe area.
- `period_s`, `p_max_pa`, `p_min_pa`, `amplitude_pa` are DIGITIZED: the experimental markers of Figure 6.3 (vector
  diamonds, PDF page 75, `pdftocairo -svg`) give pressure minima at 253.8 s and 308.8 s (period 55.0 s), a minimum of
  0.32 barg and a maximum of 0.73 barg. Absolute pressures add 1.0e5 Pa (ASSUMED ambient). Only about 1.8 cycles are
  plotted, so the period is uncertain by a few seconds, and the thesis figure is itself a re-plot.
- `model_period_s` and `model_amplitude_pa` are the printed results of the thesis's own drift-flux model (110 s and
  0.74 bar). The thesis reports that OLGA 5.3.2 predicts steady flow for this case.
- Sarica and Shoham (1991) suspected the flowline of this experiment sloped slightly downward; it is modelled as
  horizontal.
- No gas volume upstream of the flowline is reported; none is modelled.

## Not included

- The small-scale Tengesdal facility (chapter 3), the Malekzadeh horizontal and hilly-terrain tables (8.2, 8.3,
  10.2, 10.3), Montgomery (2002), Xing (2011) and Hyllestad (2010) were extracted but are not part of this
  validation set.
- No open source with numerical three-phase (gas-oil-water) severe-slugging measurements was found.
