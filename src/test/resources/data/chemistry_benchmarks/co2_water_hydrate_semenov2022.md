# CO2-water vapor-aqueous-hydrate equilibrium curve

`co2_water_hydrate_semenov2022.csv` transcribes the ten pure-water rows in
Table 2 of Semenov et al. (2022), *Dataset for the dimethyl sulfoxide as a
novel thermodynamic inhibitor of carbon dioxide hydrate formation*, *Data in
Brief* **42**, 108289,
[doi:10.1016/j.dib.2022.108289](https://doi.org/10.1016/j.dib.2022.108289).
The article is open access under CC BY 4.0. Associated raw pressure-temperature
trajectories are archived at Mendeley Data,
[doi:10.17632/5xjdgvjb84.3](https://doi.org/10.17632/5xjdgvjb84.3).

Only the factual temperature, absolute pressure and source-calculated CO2 gas
fugacity columns are retained. The source reports expanded uncertainties
($k=2$) of 0.1 K and 0.02 MPa. Its fugacities were calculated with GERG-2008;
they are retained as source metadata and are not treated as direct measurements.

## Frozen roles

The roles were fixed before evaluating NeqSim:

- points 1-2 are metastable supercooled vapor-aqueous-hydrate challenges;
- point 3 is above the water triple-point temperature but below the current
  274.19 K lower fitted limit of the CO2 Henry reference;
- points 4-9 are in-domain vapor-aqueous-hydrate validation points; and
- point 10 is an upper phase-boundary control. The source notes that traces of
  liquid CO2 could be present at this point, so it is not an ordinary
  vapor-only accuracy point.

The separately measured Melnikov et al. (2023) lower quadruple-point fixture
remains a rejection holdout and is not duplicated here. Dholabhai KCl,
Burgass, Table A.24 and the independent single-salt fixtures also remain
untouched holdouts.

## Model question and stop boundary

`PitzerPureWaterHydrateCurveAssessmentTest` compares the current Pitzer
hydrate temperature at each measured pressure with this pure-water curve. It
records the source fugacity, measured-state Henry qualification, calculated
temperature, water activity, guest fugacity, CO2-rich phase type and terminal
hydrate residual.

The curve constrains the combined aqueous-reference and hydrate-lattice
chemical-potential balance. By itself it cannot identify a low-temperature
Henry law separately from the hydrate lattice, and it contains no information
about a CO2-ion interaction. Therefore this increment changes no production
equation, parameter, tolerance, empirical offset or validity range. A future
formulation change requires independent dissolved-CO2 data on a compatible
standard-state basis and must retain the Q1, KCl and mixed-brine holdouts.
