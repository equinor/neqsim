# CPA-MM Mousavi KCl loading-kernel evidence matrix

## Source and reuse

- Ramin Mousavi, Antonin Chapoy and Rod Burgass (2024), “CO2 solubility in
  aqueous solution of salts: Experimental study and thermodynamic modelling,”
  *Greenhouse Gases: Science and Technology* 14, 791--828,
  DOI `10.1002/ghg.2298`, Tables A11--A13.
- The canonical transcription and license record is
  `co2_kcl_solubility_mousavi_chapoy_burgass2024.md`. The article is
  distributed under CC BY, and the existing repository fixture retains only
  the factual state values and source identifiers.
- The diagnostic does not alter those values or derive an empirical hydrate
  temperature correction.

## Frozen roles

| Source family | KCl mass fraction | Role |
|---|---:|---|
| Table A11 | 10% | calibration discriminator |
| Table A13 | 22% | calibration discriminator |
| Table A12 | 15% | independent concentration-family holdout |

All source points in each family are retained. Roles are assigned before model
evaluation. Table A.24 mixed brine, Dholabhai/Burgass hydrate data, NaCl,
CaCl2/MgCl2, Archer water activity, He--Morse and Yasunishi--Yoshida remain
untouched holdouts or adjacent controls.

## Model semantics and candidate equations

The baseline is production `SystemElectrolyteCPAMM` with the existing
molar-average dielectric rule. Each brine state is paired with a pure-water
state at the same temperature, pressure and CO2 feed inventory. No production
coefficient, database row, association rule, cubic interaction, solver
tolerance or hydrate equation changes.

The centered response is

`y = ln(m_CO2,model / m_CO2,source)`.

Within each source-table/temperature block the diagnostic tests the
degree-one excess-Helmholtz chemical-potential increments

`2 L m_CO2 m_KCl`

and

`2 L m_CO2 m_KCl + 2 Z m_CO2 m_KCl^2`.

Block centering removes a source/temperature intercept; it does not turn that
intercept into measured loading shape. The linear and quadratic coefficients
are fit on A11+A13 only and transferred unchanged to A12. The applicable
diagnostic range is 10--22 mass% KCl, 323.15--423.15 K and the source pressure
range. It does not establish an infinite-dilution standard state or a
temperature law.

## Acceptance and disposition

The retained CSV must contain all 26 source states, two fit rows and one
comparison row. Every state must retain positive dissolved CO2, component
closure at `1e-10 mol`, molecular log-fugacity closure at `1e-8`, and the exact
matched-water dissolved-CO2 decomposition identity at `1e-12`.

A production candidate is not selected by this diagnostic. Any later proposal
must have identifiable sourced parameters, improve the frozen A12 transfer
without degrading independent single-salt families, and then pass the untouched
mixed-brine, hydrate, divalent, water-activity and Burgass controls with
uncertainty, convergence, non-regression and timing evidence.
