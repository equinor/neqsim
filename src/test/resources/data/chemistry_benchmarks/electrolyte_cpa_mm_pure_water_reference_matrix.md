# CPA-MM pure-water reference matrix

This no-fit assessment closes the salt-free reference-execution gap identified by
issues #3144, #4234 and #5082. It replays independent measured pure-water CO2
solubility and hydrate states with `SystemElectrolyteCPAMM` and the documented
ion-free reference model `SystemSrkCPAstatoil`.

| Role | Source | Frozen subset | Observable |
|---|---|---:|---|
| Measured dense-CO2 pure-water reference | Mousavi, Chapoy and Burgass (2024), Table A1 | all 8 pure-water states | salt-free liquid CO2 mole fraction |
| Independent measured pure-water reference | Liu et al. (2021), distilled-water rows | all 12 states | dissolved CO2 mol/kg solution |
| Measured salt-free hydrate reference | Dholabhai, Kalogerakis and Bishnoi (1993), Table III | all 4 pure-water states | hydrate equilibrium temperature |

The exact factual rows and detailed licence/provenance records remain in:

- `co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv` and its Markdown note;
- `co2_water_nacl_solubility_liu2021.csv` and its Markdown note;
- `co2_brine_hydrate_dholabhai1993_full.csv` and the campaign provenance note.

The Carroll/IUPAC-NIST series remains an adjacent low-pressure diagnostic. It is
not part of this measured-data gate because its retained values are evaluated model
values rather than raw measurements.

## Model convention and equations

Both calculations use the unchanged CO2/water feed, mixing rule 10, source
temperature and source total pressure. No ions are added. The assessment tests the
documented zero-ionic-strength limit

$$
\lim_{I\to 0} y_{\mathrm{CPA-MM}} = y_{\mathrm{SRK-CPA}},
$$

where $y$ is the source-matched liquid observable or hydrate temperature. For
solubility rows it reports

$$
r_i^{(m)}=\ln\!\left(y_{i,\mathrm{model}}^{(m)}/y_{i,\mathrm{source}}\right),
\qquad
p_i=\ln\!\left(y_{i,\mathrm{CPA-MM}}/y_{i,\mathrm{SRK-CPA}}\right).
$$

For hydrate rows the signed experimental residual and parity residual are reported
in kelvin. Component closure, molecular fugacity equality, phase topology and paired
wall-clock measurements are retained separately.

## Acceptance and holdout boundary

- Numerical acceptance requires finite positive solubility, component closure at
  `1e-10` or better, molecular log-fugacity closure at `1e-8` or better, and finite
  converged hydrate states with aqueous and CO2-rich phases, component closure at
  `1e-9`, charge closure at `1e-10` and molecular fugacity closure at `1e-8`.
  The ion-free hydrate calculation deliberately requires a NaN CO2 trial distance:
  that stability metric is only produced by the electrolyte-specific CO2/brine
  flash. Requiring `isSaturatedCO2Boundary()` here would therefore reject a
  converged pure-water state for the absence of an inapplicable brine diagnostic.
- Ion-free CPA-MM/SRK-CPA parity uses the same `1e-8` numerical criterion. This is a
  model-semantics gate, not an experimental accuracy tolerance.
- There is no empirical physical-accuracy passband and no parameter selection.
- The Kamps KCl families, Mousavi Table A12, Table A.24 mixed brine, Dholabhai KCl
  rows, Burgass and NaCl/CaCl2/MgCl2 controls remain unread during this assessment.
- A dielectric-rule or CO2-electrolyte formulation candidate may be screened only
  after this salt-free convention gate passes. It must then transfer across
  independent low/high-KCl families before any frozen mixed-brine or hydrate holdout
  is opened.
