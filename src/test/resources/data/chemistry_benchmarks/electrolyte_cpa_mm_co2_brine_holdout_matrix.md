# CPA-MM CO2/brine holdout matrix

This assessment applies the unchanged production `SystemElectrolyteCPAMM` formulation to three
source-separated roles. It does not fit a parameter or select a model candidate.

| Role | Source | Frozen subset | Observable |
|---|---|---:|---|
| Independent single-salt identification | Kamps et al. (2007), NIST ThermoML dataset 1 | 14 preselected transfer states: one positive-loading state per temperature and KCl family | CO2 molality |
| Mixed-brine holdout | Mousavi, Chapoy and Burgass (2024), Table A.24 | all 18 states; exact hydrated Table 5 preparation | salt-free-basis aqueous molecular CO2 fraction |
| Hydrate holdout | Dholabhai, Kalogerakis and Bishnoi (1993), Table III | all four K10 and four K15 states | three-phase hydrate temperature |

The licensed source files and detailed provenance remain in:

- `co2_kcl_solubility_kamps2007_thermoml.csv` and its provenance note;
- `co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv` and its provenance note;
- `co2_kcl_hydrate_dholabhai1993.csv` and its provenance note.

## Reported decomposition

For each solubility state the assessment also solves a matched pure-water state at the same
temperature, total pressure and finite CO2 reservoir. It reports

$$
\ln\!\left(\frac{x_{CO_2,b}}{x_{CO_2,w}}\right),\qquad
\ln\!\left(\frac{f_{CO_2,b}}{f_{CO_2,w}}\right),\qquad
\ln\!\left(\frac{(f/x)_{b}}{(f/x)_{w}}\right),
$$

and checks the identity

$$
\ln(x_b/x_w)-\ln(f_b/f_w)+\ln[(f/x)_b/(f/x)_w]=0.
$$

Water activity is retained separately. This separates dissolved-CO2 response, guest fugacity and
aqueous effective fugacity while keeping the hydrate-temperature result as a downstream holdout.

## Assumptions and acceptance boundary

- Salt inventories are electroneutral and expressed per kilogram of final aqueous water.
- The Table A.24 CaCl2 and MgCl2 reagents use the documented dihydrate and hexahydrate preparation.
- Kamps pressure is total pressure; Dholabhai pressure is converted from MPa to bara by a factor of 10.
- The production mixing rule, ion-solvent model selection, hydrate model and numerical tolerances are unchanged.
- Numerical acceptance requires finite states, an aqueous and CO2-rich reservoir phase, component
  closure below `1e-8 mol`, and the complete retained row count.
- There is deliberately no empirical accuracy passband. The output is
  `numerically_accepted_not_physically_qualified` until source-family residuals, uncertainty,
  parameter identifiability and adjacent controls support a formulation or parameter update.

At the K15 endpoint (14.97 wt% KCl, 35.75 bara), the generic fluid flash switched CO2
branches near 276.075 K. The two adjacent temperatures gave hydrate residuals of opposite
sign, each above the numerical tolerance. Comparing CO2 vapor and liquid roots restores a
continuous equilibrium branch and gives 275.855 K against the measured 276.01 K. The
source composition, pressure and temperature are held fixed.

The smallest defensible follow-up is chosen only after the generated calibration-family and
holdout summaries are inspected. A parameter update requires bounded identifiable coefficients,
source-separated calibration and holdout results, covariance or sensitivity, a declared validity
range, physical consistency, convergence, non-regression and paired timing evidence.
