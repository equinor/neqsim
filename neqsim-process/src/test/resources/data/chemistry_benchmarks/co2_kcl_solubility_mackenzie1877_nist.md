# Mackenzie (1877) KCl/CO2 Bunsen-coefficient control

## Source and redistribution

The twelve retained rows are the preferred values compiled by the IUPAC-NIST
Solubility Data Series for J. Mackenzie, *On the absorption of carbonic acid by
solutions of the chlorides*, **1877**, system 62-261:

- https://srdata.nist.gov/solubility/sol_detail.aspx?sysID=62_261

The original 1877 observations are public-domain. This repository transcribes
only row-level numeric facts exposed by the public NIST record, compact compiler
flags, and the citation needed to reproduce the assessment. It does not copy the
IUPAC-NIST compilation's narrative or claim a redistribution right over that
narrative.

## Retained observable and compiler qualifications

The source observable is the Bunsen coefficient, reported as cubic centimetres
of CO2 at STP absorbed per cubic centimetre of solution per atmosphere of CO2.
The fixture retains temperature, KCl molality, relative density d15/15, the
preferred mean coefficient, replicate standard deviation and replicate count.

The compiler describes the data as marginal for quantitative evaluation. Some
replicate dispersions approach ten percent, the historical Bunsen convention
can introduce a systematic ambiguity of about 7.5%, and there is no matched
pure-water row in the source family. Rows marked `outlier_removed` use the
compiler's preferred mean after rejecting the indicated observation. For the
22.506 mass-percent solutions, the fixture uses the compiler-corrected relative
density 1.149 rather than the printed 1.1499/1.499 ambiguity.

## Model mapping

For a one-kilogram water basis, solution volume is calculated from the retained
relative density:

```
V_solution = (1 + m_KCl M_KCl) / (d15/15 rho_water,15C)
```

with `M_KCl = 0.0745513 kg/mol` and `rho_water,15C = 0.9991 kg/L`. The NeqSim
prediction is converted without fitting as

```
alpha_model = m_CO2 V_m,STP / (V_solution p_CO2/1 atm)
```

using `V_m,STP = 22.41397 L/mol`, `1 atm = 1.01325 bara`, and the calculated CO2
partial pressure rather than total pressure. Both the production Furst block
and a complete CO2-ion Furst ablation are evaluated at the same state.

## Scientific role

This family is an independent, absolute-solubility rejection/diagnostic control.
It is not calibration data and cannot activate an equation or parameter. The
Mousavi A11+A13 calibration/identifiability split, A12 holdout, Markham-Kobe
salt-effect holdout, Table A.24 mixed-brine series, and independent hydrate and
adjacent-salt controls remain frozen. A production change requires a modern,
license-compatible absolute KCl/CO2 family with a matched pure-water reference,
reported equilibrium CO2 partial pressure, row-level uncertainty, and an
unambiguous observable definition.
