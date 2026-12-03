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

## Retained exact-code-head result

The Java 21 artifact produced at code head `d4a7f1259a6951e8c3a58870ebb9b9ea4692bfe7`
contains all 105 expected rows and a passing producer test. The subsequent
`620cfcfc7c0ef22512a25a1c4091b6127f467a00` commit changes only the generated
engineering-coverage inventory. Exact-head CI remains required after this result is recorded.

The independent Carroll pure-water reference underpredicts dissolved CO2 by 14.59-27.30%
over 273.15-363.15 K at 1.01325 bara CO2 (17.99% mean absolute relative error), while
repeatability is below `1.9e-19` and molecular log-fugacity closure is below `1.9e-9`.
Absolute salt residuals therefore cannot uniquely identify CO2-electrolyte interactions until
the aqueous pure-water reference bias is separated from the salt effect.

With the pinned catalog chloride row, the transferred K lambda/zeta changes the independent
single-KCl log-MAE from 0.5260 to 0.5213 (two of three states improve), but it worsens the
Kamps source-overlap log-MAE from 0.1055 to 0.1150, the Table A24 mixed-brine log-MAE from
0.5088 to 0.5098 (zero of three states improve), and the available Dholabhai endpoint MAE
from 0.02994 K to 0.06025 K. The K10 and K15 low-pressure hydrate endpoints retain no
bracket under every convention. NaCl, CaCl2 and Burgass controls are unchanged by this
K-specific convention.

The independent single-KCl water-activity shift is only +0.00077 to +0.00296 and the CO2-rich
guest-fugacity shift stays below `7.7e-5` relative. The candidate response is therefore dominated
by the aqueous neutral-CO2 activity/effective `f/x` term, not by the guest-fugacity calculation.

Using the paper-reported chloride value worsens every decisive family: Kamps source overlap
to 0.3965, independent single KCl to 0.8241, Table A24 to 1.0646, NaCl control to 0.7928
from 0.5736, and CaCl2 control to 0.1193 from 0.1027. The Burgass hydrate error also increases
to 0.2995 K from 0.2857 K. This global chloride interpretation is rejected for NeqSim's current
model semantics.

## Disposition

Do not activate either transferred parameter convention. The small single-KCl improvement with
the pinned chloride row is not robust across concentration, source-overlap, mixed-brine and
hydrate evidence. Retain the dense-supercritical CO2 EOS-role admission as the smallest supported
numerical improvement; it restores the physically required CO2-rich phase candidate without
tuning a thermodynamic parameter.

The next model-identification step requires independently redistributable, loading-resolved KCl
data outside the candidate fitting corpus, a pure-water formulation check at matching temperature
and pressure, and a low-pressure hydrate bracket/root diagnostic. Any bounded fit must freeze the
Mousavi single-salt families, Table A24 and Dholabhai/Burgass data before calibration.

## Acceptance boundary

A production change would require a clarified chloride convention, independently redistributable loading-resolved KCl evidence outside the candidate fitting corpus, improvement on the independent single-salt holdout, no mixed-brine or hydrate regression, complete parameter provenance, uncertainty/sensitivity bounds, physical closure and an applicable timing result. This diagnostic alone satisfies none of those activation gates.
