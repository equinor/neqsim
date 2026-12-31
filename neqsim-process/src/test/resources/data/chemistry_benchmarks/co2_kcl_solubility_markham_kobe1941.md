# CO2 solubility in aqueous KCl: Markham and Kobe (1941)

## Primary source and independent verification

The numeric fixture transcribes the KCl rows and same-temperature distilled-water controls from Markham and Kobe,
*The Solubility of Carbon Dioxide and Nitrous Oxide in Aqueous Salt Solutions*, Journal of the American Chemical
Society 63 (1941), 449-454, DOI 10.1021/ja01847a025. The values were independently checked against IUPAC-NIST
Solubility Data Series volume 62, *Carbon Dioxide in Non-Aqueous Solvents at Pressures Less Than 200 kPa*, which
reproduces the table, experimental method, purity information and uncertainty statement.

The reported Kuenen coefficient is the gas volume in cm3 at 273.15 K and one atmosphere per gram of water per
atmosphere of CO2 partial pressure. The measurements are at 101.325 kPa CO2 partial pressure. Markham and Kobe report
a relative coefficient error of approximately +/-0.002, temperature uncertainty below +/-0.1 K for the 0.2 degree C
series and +/-0.03 K otherwise. The executable benchmark uses only the matched ratio `S(KCl)/S(water)`. It reports a
conservative 0.4% relative ratio uncertainty and does not use that uncertainty as an acceptance-tolerance relaxation.

## Discovery and licensing record

The source family was discovered through AquaSolDB v2.1, DOI 10.5281/zenodo.23470595, released under CC BY 4.0. The
database repository is pinned at commit `2a2baede2f5bb228d68dfcc796c29907d2b2dd8d`; its `csv/solubility.csv` SHA-256
is `4cf49a9344fef9379c013e60b7731db4833b5680fabc57c5585ffe7d143a308b`. AquaSolDB's license covers its compilation,
schema, conversions and provenance metadata. The measured values in this fixture are factual numeric observations and
are cited to the primary paper; no article text, figures or PDF are redistributed.

## Campaign role and model mapping

This is an independent, no-fit KCl source family. It is not part of the Kamps (2007), Liu (2011), Zhao (2015) or
Mousavi-Chapoy-Burgass (2024) fit/assessment families already retained in the campaign. At each temperature the test
solves for the total pressure that gives the source CO2 partial pressure, evaluates the current
`SystemElectrolyteCPAstatoil` formulation, and compares model and source brine-to-pure-water dissolved-CO2 ratios. It
also reports water activity, guest fugacity, effective fugacity-over-aqueous-mole-fraction, phase identity, mass
closure, fugacity closure and pressure-solve iterations.

No parameter is fitted or activated. Mousavi Table A.24 mixed brine, Dholabhai hydrate, Burgass hydrate/solubility,
NaCl/CaCl2/MgCl2 and other campaign controls remain untouched holdouts. A production change still requires a frozen
calibration split, parameter provenance or a bounded identifiable fit, uncertainty/sensitivity, holdout transfer,
convergence, non-regression and timing evidence.
