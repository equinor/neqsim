---
title: "Methane hydrate in equilibrium with ice and vapor"
description: "Calculate the dissociation temperature or pressure of methane hydrate on the ice branch and compare it with measured phase boundaries."
---

## When to use the ice boundary

Use this calculation when ice Ih, structure I methane hydrate and methane-rich vapor coexist in the binary methane–water system. At 9.71 bar absolute the measured dissociation temperature is 244.20 K. The liquid-water calculation gives 263.48 K because it continues the supercooled liquid branch. The ice calculation gives **244.41 K**.

The two `ThermodynamicOperations` queries return a scalar and leave the feed, phase options and last operation unchanged. Read the return value directly. No initial guess, hydrate flag or TP flash is needed.

```java
SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 9.71);
fluid.addComponent("water", 55.5);
fluid.addComponent("methane", 5.0);
ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
double boundaryK = ops.calcIceHydrateFormationTemperature(); // 244.4137 K
fluid.setTemperature(boundaryK);
double boundaryBar = ops.calcIceHydrateFormationPressure(); // 9.7100 bar absolute
```

For a curve without a feed, call `MethaneIceHydrateEquilibrium.temperature(pressureBar)` or `.pressure(temperatureK)` in `neqsim.thermodynamicoperations.flashops.saturationops`. Both interfaces use the same dedicated SRK methane fugacity and GF hydrate cage constants, independent of the EOS of the feed.

**Domain.** The solver covers 240.00–272.85 K, corresponding to about 8.2087–25.5 bar absolute. The lower bound is a numerical domain choice. The lowest temperature checked against a measurement is 243.15 K. Inputs without a root in the domain throw `IllegalArgumentException`. The feed overloads require positive inventories of both species and reject other components, including MEG and salts. The boundary is independent of the amounts *assuming coexistence*. The calculation does not decide whether the feed forms ice, estimate solid amounts or model nucleation. Use the existing [hydrate formation operations](../thermodynamicoperations/hydrate_flash_operations.md) for liquid water and inhibitor solutions. The integer argument 0 to `hydrateFormationTemperature` still invokes the legacy freezing-point calculation.

## Comparison at measured pressures

![Measured methane hydrate dissociation temperatures from 9.71 to 25.43 bar. The ice calculation follows the 19 observations while the supercooled liquid calculation is increasingly warm at lower pressure.](images/methane_ice_hydrate.png)

Lines connect predictions at the measured pressures. AADT is the point-weighted mean of the absolute temperature errors. Bias is calculated minus measured. All errors below are in K.

| Data | Points | Liquid reference AADT | Ice reference AADT | Ice bias | Largest absolute ice error | MultiFlash 7.0 AADT | CSMGem AADT |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Yasuda & Ohmura, 2008 (B) | 17 | 6.882 | 0.220 | −0.104 | 0.452 | 0.717 | 0.388 |
| Hachikubo et al., 2002 (C) | 2 | 2.652 | 1.374 | +1.374 | 1.470 | 0.863 | 1.721 |
| **All I-H-V** | **19** | **6.437** | **0.342** | **+0.051** | **1.470** | **0.732** | **0.528** |

The 17 B points are from Tables 1 and 5 of [Yasuda & Ohmura](https://doi.org/10.1021/je800396v). The two C points come from NIST SRD 156, dataset 56, and await comparison with the original conference paper. Both are retained. The largest error is at 23.24 bar, where the model gives 269.870 K against 268.400 K. Commercial results come from Table S9 of [Zhu et al.](https://doi.org/10.1039/D3CP01465G) as transcribed in the benchmark index. The combined values weight the published dataset averages by 17 and 2. No commercial software was rerun. These comparisons apply to these two datasets.

**Pressure validation.** Inverting the model at the measured temperatures gives 1.131% mean absolute relative pressure error for 18 points. ID 436 at 272.90 K is 0.05 K above the adopted quadruple temperature and is outside the pressure query. Its measured pressure of 25.43 bar is in range, so it contributes to the 19-point temperature comparison. Numerical inversion at all 19 *calculated* temperatures recovers the input pressures within 10⁻⁷ bar.

**Additional measurements.** Two of the six points in [Makogon & Sloan, 1994, Table 1](https://doi.org/10.1021/je00014a035) fall in the temperature domain. At 9.550 bar the prediction is 243.971 K against 243.150 K, and at 17.980 bar it is 261.918 K against 262.400 K. Their AADT is 0.651 K. They are separate from the 19-point comparison.

## Thermodynamic model

The water chemical potential in the occupied lattice equals that of ice at dissociation. The van der Waals–Platteeuw contribution from cage filling is $S=\sum_j \nu_j \ln(1+C_j f)$ with small and large cage counts per host water $\nu_j=(1/23,3/23)$. The existing GF methane constants give $C_j=(A_j/T)\exp(B_j/T)$ in inverse bar. The SRK fugacity $f$ in bar treats the vapor as pure methane, neglecting trace water.

[Circone, Kirby & Stern, 2005](https://doi.org/10.1021/ef0500437) constrain the quadruple point to $T_q=272.85\pm0.03$ K and $P_q=25.5\pm0.2$ bar. At that point the dimensionless empty-lattice to ice difference equals $S_q$. [Handa, 1986](https://doi.org/10.1016/0021-9614(86)90149-7) reports $H_d=18.13\pm0.27$ kJ per mole of methane for dissociation of methane hydrate to ice and gas at 273.15 K and $P_0=1.01325$ bar. We approximate this as the heat per occupied cage at the reference, neglecting the change in hydration number and gas enthalpy departure at one atmosphere. For $\theta_j=C_j f/(1+C_j f)$, the fixed-fugacity derivative of $S$ with respect to $1/T$ is $\sum_j\nu_j\theta_j(B_j+T)$. Subtracting the dissociation heat per host water gives an effective empty-lattice enthalpy relative to ice at $P_0$.

$$h_0=\sum_j\nu_j\theta_{j,q}\,[R(B_j+T_q)-H_d]$$

The solver integrates this reference with a constant enthalpy at $P_0$ and a constant volume difference $\Delta v=v_{\rm lattice}-v_{\rm ice}$ evaluated from NeqSim's volume correlations at $T_q$ (about 2.70 cm³ per mole of water). This neglects empty-lattice/ice heat capacity differences, thermal expansion and compressibility. The GF cage filling varies with both temperature and pressure. With pressures in Pa in the volume term, the residual is

$$\frac{\mu_{w,H}-\mu_{w,I}}{RT}=S_q-S(T,P)+\frac{h_0}{R}\left(\frac{1}{T}-\frac{1}{T_q}\right)+\frac{\Delta v}{R}\left(\frac{P-P_0}{T}-\frac{P_q-P_0}{T_q}\right).$$

A bracketed Brent solve rechecks dimensionless closure to $10^{-11}$. The endpoint agrees with the experimental quadruple point by construction. The liquid model is independently parameterized, so the two curves need not join exactly. Neither the 19 measurements nor the two additional measurements set any new fitted coefficient. The uncertainty of the reference measurements has not been propagated to a prediction interval.

## Reproduce the comparison

The [source data and index](https://github.com/HaidarAlg/neqsim-parameterfitting/tree/99a8244e9219edeb16b6fdde75c429e08516ecd1/data/thermodynamics/hydrate) from [parameterfitting PR 20](https://github.com/equinor/neqsim-parameterfitting/pull/20) provide the 19 rows of `methane-water.csv` labelled `I-H-V` (IDs 119, 120 and 420–436). A compact offline test fixture retains the IDs, temperatures, pressures, references and quality flags. Run `./mvnw -Dtest=MethaneIceHydrateEquilibriumTest test` for the accuracy bounds, inverse checks, endpoint, domain exclusions and example.

For the complete [510-point benchmark](https://github.com/equinor/neqsim/pull/5606), use `calcIceHydrateFormationTemperature()` for rows labelled `I-H-V`. For all other rows use `hydrateFormationTemperature()` and read the resulting fluid temperature. Selecting by experimental phase label avoids misclassifying inhibited liquid below 273.15 K. In a repeat on base `bc34214f` and the implementation, the 430 liquid-water results (AADT 0.207 K) and 61 MEG results (0.719 K) were identical point by point. The default liquid calculation keeps its original behavior throughout.
