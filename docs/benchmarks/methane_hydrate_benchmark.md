---
title: "Methane hydrate benchmark against measured data"
description: "NeqSim hydrate formation temperatures for methane + water and methane + water + MEG compared with 510 measured points from 66 published data sets, and with the MultiFlash 7.0 and CSMGem errors reported by Zhu et al. (2023) on the same data sets."
---

# Methane hydrate benchmark against measured data

**Evidence class:** published-data comparison. **NeqSim:** 3.30.0. **Notebook:**
[`examples/notebooks/methane_hydrate_benchmark.ipynb`](https://github.com/equinor/neqsim/blob/master/examples/notebooks/methane_hydrate_benchmark.ipynb).
**Data:** [neqsim-parameterfitting `data/thermodynamics/hydrate/`](https://github.com/equinor/neqsim-parameterfitting).
**Regression test:** `MethaneHydrateMeasuredDataTest`.
**Contributed by:** [@HaidarAlg](https://github.com/HaidarAlg).

## What was compared

Zhu et al. (2023), *PCCP* 25, 16807 ([doi:10.1039/D3CP01465G](https://doi.org/10.1039/D3CP01465G)) index
76 published methane and methane + MEG hydrate data sets (SI tables S9 and S32) and report, per data set,
the AADT of MultiFlash 7.0 (CPA-hydrates) and CSMGem (Ballard and Sloan). The individual points were
collected from the original papers (39 data sets) or NIST SRD 156 (27, of which 15 were checked against the paper): 66 data sets and 510 points. The
other 10 data sets are excluded with reasons (two are model output, not measurements). Every point was run in
NeqSim; all 1020 calculations converged.

| Setting | Fluid | Hydrate model |
|---|---|---|
| **cpa** (recommended) | `SystemSrkCPAstatoil`, mixing rule 10, multiphase check | CPA (`ComponentHydrateGF`) |
| srk | `SystemSrkEos`, classic mixing rule | PVTsim (`ComponentHydratePVTsim`) |

Feed: 5 mol methane per kg aqueous solution at the measured MEG mass fraction; the result is the same for
1-20 mol/kg. `hydrateFormationTemperature()` at the measured pressure. AADT = mean \|T<sub>calc</sub> − T<sub>exp</sub>\|.

## NeqSim 3.30.0 results

"Matched" uses only the data sets whose points are exactly the points Zhu et al. used (64 of 66), weighted
by point count, so the three tools are compared on identical data.

| System | Points | NeqSim CPA AADT (K) | Bias (K) | Matched points | NeqSim CPA | MultiFlash 7.0 | CSMGem |
|---|---:|---:|---:|---:|---:|---:|---:|
| Methane + water (Lw-H-V), 2.5-150 MPa | 430 | 0.207 | −0.124 | 419 | **0.206** | 0.235 | 0.166 |
| Methane + MEG, all (6.9-65 wt%) | 61 | 0.719 | −0.612 | 61 | **0.719** | 0.419 | 0.940 |
| &nbsp;&nbsp;10 wt% | 12 | 0.285 | −0.285 | 12 | 0.285 | 0.273 | 0.159 |
| &nbsp;&nbsp;20 wt% | 7 | 0.883 | −0.883 | 7 | 0.883 | 0.619 | 0.375 |
| &nbsp;&nbsp;30 wt% | 8 | 0.945 | −0.945 | 8 | 0.945 | 0.481 | 0.187 |
| &nbsp;&nbsp;35-40 wt% | 8 | 1.216 | −1.216 | 8 | 1.216 | 0.612 | 0.508 |
| &nbsp;&nbsp;50 wt% | 10 | 1.068 | −1.068 | 10 | 1.068 | 0.246 | 2.033 |
| Methane + ice (I-H-V), 244-273 K | 19 | 6.437 | +6.437 | 19 | 6.437 | 0.732 | 0.528 |

With the SRK-CPA water–MEG pair fitted to binary water + MEG data (see the
[hydrate guide](../thermo/hydrate_models.md#srk-cpa-watermeg-pair-fitted-to-binary-water--meg-data)), the MEG rows
become (measured 5 December 2026; no hydrate data in the fit):

| Methane + MEG | Points | NeqSim CPA AADT (K) | Bias (K) | MultiFlash 7.0 | CSMGem |
|---|---:|---:|---:|---:|---:|
| All (6.9-65 wt%) | 61 | **0.442** | −0.206 | 0.419 | 0.940 |
| &nbsp;&nbsp;10 wt% | 12 | 0.231 | −0.231 | 0.273 | 0.159 |
| &nbsp;&nbsp;20 wt% | 7 | 0.676 | −0.676 | 0.619 | 0.375 |
| &nbsp;&nbsp;30 wt% | 8 | 0.504 | −0.504 | 0.481 | 0.187 |
| &nbsp;&nbsp;35-40 wt% | 8 | 0.564 | −0.564 | 0.612 | 0.508 |
| &nbsp;&nbsp;50 wt% | 10 | 0.193 | −0.077 | 0.246 | 2.033 |
| &nbsp;&nbsp;65 wt% | 3 | 1.489 | +1.489 | 0.750 | 7.517 |

The classic SRK + PVTsim setting gives 0.361 K for methane + water but 0.7-32 K with MEG: use CPA for
inhibited systems. Per data set values: [methane_hydrate_dataset_comparison.csv](data/methane_hydrate_dataset_comparison.csv).

![Per data set AADT, NeqSim against the commercial tools](images/methane_hydrate_dataset_aadt_vs_commercial.png)

![Error against pressure, liquid-water region](images/methane_hydrate_error_vs_pressure.png)

## Findings

1. **Methane + water: as good as the commercial tools.** On 419 identical points NeqSim CPA (0.206 K) is
   better than MultiFlash 7.0 (0.235 K); CSMGem is better still (0.166 K). There is a small cold bias that
   grows with pressure: −0.02 K below 5 MPa, −0.14 to −0.24 K from 5 to 100 MPa, −0.57 K above 100 MPa.
2. **MEG: the cold bias came mostly from the aqueous phase.** With NeqSim 3.30.0, across all five MEG papers
   in scope (Robinson and Ng 1986; Haghighi et al. 2009; Mohammadi and Richon 2010, 2011; Eichholz et al.
   2004), NeqSim was about −0.3 K at 10 wt% and −0.9 to −1.3 K at 20-50 wt%, and −0.94 K against Semenov
   et al. (2023). The same model put the water + MEG freezing point 0.4-2.4 K too low, so the water activity
   was too low. The SRK-CPA water–MEG pair fitted to binary freezing, vapour-pressure and boiling data brings
   the 61 points to 0.442 K (MultiFlash 0.419 K) and Semenov to 0.492 K. A bias of −0.5 to −0.7 K remains at
   20-40 wt%; the three 65 wt% points are 1.5 K warm.
3. **Methane in equilibrium with ice.** NeqSim 3.30.0 followed the supercooled liquid-water branch
   at these points. With automatic water-reference selection the same 19 ice measurements give
   a mean absolute error of 0.345 K. The standard temperature call at 9.71 bara gives 244.41 K
   against 244.2 K measured, with ice Ih and sI. The [automatic boundary benchmark](automatic_hydrate_boundary.md)
   gives the current results for all 510 points and the pressure round trips.
4. **Data quality matters.** Three sources in the Zhu et al. index are not equilibrium measurements and are
   excluded here: Xiao et al. (2019) tabulates CSMHYD output; Clarke and Bishnoi (2001) and Ohmura et al.
   (2002) report kinetic or formation-experiment conditions (all tools are about 1-1.6 K off on them). One
   point of Dyadin and Aladko (1996), at 8 MPa, is 3 K off while the rest of that set is within 0.5 K.

## Coverage and limits

- All 76 data sets are entered (66) or excluded with a reason (10); two entered sets are incomplete
  (Thakore and Holder 1987, 6 of 7; Verma 1974, 5 of 7).
- 65 of the 510 points come from NIST SRD 156 sources that could not be checked against the original paper
  (quality flag C); 136 further NIST points were checked against the papers.
