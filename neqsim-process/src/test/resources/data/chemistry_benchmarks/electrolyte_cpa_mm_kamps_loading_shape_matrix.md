# CPA-MM KCl loading-shape identification matrix

## Scope and source

This assessment uses the complete 102-row KCl data set reported by Kamps et al.
(2007), DOI `10.1021/je060430q`, as distributed by the NIST ThermoML Archive.
The exact repository fixture is
`co2_kcl_solubility_kamps2007_thermoml.csv`; its companion source note records
the ThermoML record, checksum, variables, uncertainty, and NIST public-domain
reuse statement. No source value is altered, averaged, digitized, or inferred.

The reported pressure is closed-cell **total equilibrium pressure**. KCl and
molecular CO2 are molalities per kilogram of water. Four zero-CO2 vapor-pressure
records are retained as source controls and excluded from logarithmic fitting.

## Frozen identification and holdout roles

The source defines two independently prepared KCl families at each of seven
nominal temperatures:

- LOW: approximately 1.94-1.99 mol KCl per kilogram of water;
- HIGH: approximately 4.00-4.05 mol KCl per kilogram of water.

All 98 positive-loading records are evaluated with the production
`SystemElectrolyteCPAMM`, mixing rule 10, a finite CO2 reservoir, and an
iterated one-kilogram final aqueous-water basis. The LOW family is fitted and
transferred without refit to HIGH; the reciprocal HIGH-to-LOW transfer is also
reported. Each nominal-temperature/family block is centered before fitting, so
one nuisance offset per block cannot masquerade as a loading response.

Mousavi-Chapoy-Burgass Table A.24 mixed brine and all Dholabhai/Burgass hydrate
families remain outside this assessment as frozen downstream holdouts. The
existing NaCl, CaCl2, MgCl2, Archer water-activity, pure-water, and neutral-fluid
controls remain unchanged.

## Candidate equation and decision rule

The single tested direction is the degree-one extensive excess-Helmholtz term

```text
A_corr^E/(RT) =
  L n_CO2^2 (n_K+ + n_Cl-) / [2 (M_water n_water)^2]

mu_CO2,corr^E/(RT) = 2 L m_CO2 m_KCl
```

It vanishes at neutral-CO2 infinite dilution and uses the electroneutral KCl
salt pair; it does not allocate an unidentifiable single-ion coefficient. The
assessment estimates `L` independently in each source family, reports its
standard error, and applies it unchanged to the reciprocal family.

Advancement requires both reciprocal transfers to lower centered log-RMSE and
the two family coefficients to agree within two combined standard errors. Even
if those diagnostic gates pass, production activation remains blocked pending
complete composition/temperature/volume derivatives, covariance and sensitivity
review, Table A.24 and hydrate holdouts, adjacent salts, convergence,
non-regression, and paired timing. Failure of either diagnostic gate rejects
this direction without compromising a coefficient.

## Retained numerical evidence

Every positive-loading row retains source and model dissolved CO2, matched
pure-water dissolved CO2, water activity, guest CO2 fugacity, effective
aqueous `f/x`, the exact layer identity, component/charge/fugacity closure,
phase topology, and elapsed time. The source residual and candidate fit remain
in the reported molality basis. The `f/x` decomposition is evaluated in its
matching salt-free aqueous CO2 mole-fraction basis, and both the molality and
mole-fraction dissolved-CO2 log ratios are retained. Their conversion follows
`m_CO2 = x_CO2 / [M_water (1 - x_CO2)]`; mixing a molality ratio directly
with an `f/x` ratio is not an exact thermodynamic identity.

The producer assigns no experimental accuracy tolerance and changes no
production equation, parameter, hydrate term, mixing rule, solver tolerance,
or empirical temperature offset.
