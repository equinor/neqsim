# CO2-KCl Pitzer parameter-transfer assessment

This assessment is a no-fit, test-only screen for NeqSim campaign #3144 and issue #4234. It does not modify a production parameter dataset.

## Candidate source

Latrach, Jackson and Rabiei (2025), *Enhanced Prediction of CO2 Solubility under Geological Conditions for CCUS via Improved Pitzer Parameters and Physics-Informed Machine Learning*, arXiv:2508.13323, CC BY 4.0.

The paper reports the constant PHREEQC-form coefficients
`lambda(CO2,K+) = 0.06554669` and
`zeta(CO2,K+,Cl-) = -0.00960956`.
Its listed KCl fitting corpus includes Kamps (2007), Zhao et al. (2015) and Liu et al. (2011), so the retained Kamps states are source-overlap compatibility checks rather than validation.

## Convention discriminator

NeqSim's pinned public-domain PHREEQC catalog uses
`lambda(CO2,K+) = 0.051` and `lambda(CO2,Cl-) = -0.005`.
The Latrach paper describes the retained PHREEQC chloride value as `-0.05`.
Because that factor-of-ten discrepancy can materially change every chloride brine, the assessment retains both interpretations:

1. candidate K lambda/zeta with the pinned catalog chloride row;
2. candidate K lambda/zeta with the paper-reported chloride value.

No convention is silently preferred. Divergent transfer behavior blocks activation pending source/version clarification.

## Frozen evidence roles

- Kamps (2007) ThermoML: source-overlap compatibility, 14 pre-existing frozen transfer states.
- Mousavi, Chapoy and Burgass (2024), Tables A11-A13: independent single-KCl holdout, one mid-pressure 373.15 K point per concentration family.
- The same source, Table A24: independent mixed-brine holdout, one point at each temperature.
- Dholabhai et al. (1993), Table III K10/K15: independent hydrate holdout, low/high pressure endpoints.
- Mousavi et al. (2024), Table A8 NaCl, and Liu et al. (2021) CaCl2: adjacent chloride solubility controls.
- Burgass et al. (2023), Table 4, 5 wt% NaCl: adjacent hydrate control.

The Table A24 topology also lacks sourced CO2-Na/Ca/Mg-Cl zeta values and a K-Mg theta value in the pinned catalog. Those rows remain explicit zero screening assumptions. Therefore Table A24 can reject a candidate but cannot qualify it. No coefficient is fitted to any retained row.

## Acceptance boundary

A production change would require a clarified chloride convention, independently redistributable loading-resolved KCl evidence outside the candidate fitting corpus, improvement on the independent single-salt holdout, no mixed-brine or hydrate regression, complete parameter provenance, uncertainty/sensitivity bounds, physical closure and an applicable timing result. This diagnostic alone satisfies none of those activation gates.
