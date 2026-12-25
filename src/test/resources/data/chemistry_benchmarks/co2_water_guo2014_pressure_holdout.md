# Guo et al. pure-water CO2 pressure holdout

## Source and reuse path

`co2_water_solubility_guo2014.csv` freezes the complete 131-point source family
reported by Guo, Chen, Hu, Lu, Ou and Geng (2014), *Fluid Phase Equilibria* 382,
70–79, DOI [10.1016/j.fluid.2014.08.032](https://doi.org/10.1016/j.fluid.2014.08.032).
The measurements span 273.15–573.15 K and 10–120 MPa and report dissolved CO2
molality in pure water against total pressure. The original experiment used
Raman spectroscopy. NIST ThermoML identifies the molality, liquid temperature,
liquid pressure, gas/liquid phases, method and all 131 numerical observations.

The redistributable transcription is from AquaSolDB v2.1, version DOI
[10.5281/zenodo.23470595](https://doi.org/10.5281/zenodo.23470595), CC BY 4.0.
The fixture is pinned to repository commit
`2a2baede2f5bb228d68dfcc796c29907d2b2dd8d`, `csv/solubility.csv` blob
`ad22da8562cd10527f471287a68c46765e226793`, and
`detail/printed_values.csv` blob
`fffdbe18153ddece0985717cb15d47791461ffdf`. AquaSolDB records the printed-value
reference as ThermoML dataset 1. Both the original experiment and the
compilation must be cited. The fixture redistributes no publisher prose,
figure, or PDF.

## Frozen diagnostic design

The entire source family is frozen before evaluation and no row is used to fit
or select a model parameter. The executable matrix is the predeclared 313.15 K
isotherm at 10, 20, 30, 40, 50, 60, 90 and 120 MPa. This gives an isothermal
pressure-shape check while bounding the runtime to eight phase-boundary solves.
The other 123 rows remain frozen source-family context for later independently
reviewed model selection and holdout planning.

For each matrix row, the measured molality is loaded as the dissolved CO2
inventory in one kilogram of water. The current pure-water reactive-CO2 Pitzer
path retains its legacy database molality-scale Henry reference because no
complete neutral-interaction family is active. It predicts the pressure at
which a gas phase appears. The report retains the
measured and calculated pressure, pressure ratio and logarithmic correction,
together with phase-boundary width, phase fraction, material and element
balances, phase normalization, charge, ion confinement, reaction residual and
fugacity closure. It also asserts the live reference-selection diagnostic,
checks the selected-reference identity
$f_{CO_2}^{aq}=m_{CO_2}\gamma_{CO_2}H_m$, and records the IAPWS saturation
Henry reference as a separately labelled counterfactual. The counterfactual
does not change the model or qualify either reference against this holdout.

This is a `MODEL_FORM_DIAGNOSTIC`. It does not fit or activate a Poynting term,
partial molar volume, neutral-ion interaction, database row, empirical offset,
solver tolerance, default or qualification. The independent Bermejo
CO2–Na2SO4 family remains a separate saline holdout. A pressure formulation may
be selected only after calibration and holdout families are frozen by source,
its temperature and pressure derivatives are implemented consistently, and
the existing hydrate, scale, mixed-brine, clone, changed-state, stability and
neutral-EOS controls pass unchanged.

## Fixed-composition pressure decomposition

For each matrix point, the executable diagnostic also retains the converged gas
and aqueous compositions at the model gas-appearance pressure. It then changes
only the pressure to the measured total pressure and reinitializes both phases
without flashing. The report separates

$$
\Delta_g=\ln\frac{f_{CO_2}^{g}(P_{src},\mathbf{x}_g^b)}
{f_{CO_2}^{g}(P_b,\mathbf{x}_g^b)},\qquad
\Delta_{aq}=\ln\frac{f_{CO_2}^{aq}(P_{src},\mathbf{x}_{aq}^b)}
{f_{CO_2}^{aq}(P_b,\mathbf{x}_{aq}^b)},
$$

and records water activity at both pressures. The accounting identity

$$
\ln\frac{f_{CO_2}^{g}}{f_{CO_2}^{aq}}\bigg|_{P_{src}}
=\Delta_g-\Delta_{aq}
$$

holds because the boundary gas and aqueous fugacities are equal within the
phase-boundary tolerance. This identifies the numerical side of the current
pressure response without treating the model gas fugacity coefficient as an
experimental observable. Guo reports total pressure and dissolved molality,
not gas composition or fugacity, so every source-pressure fugacity field is
explicitly a fixed-composition model decomposition.
