---
title: Maxwell-Stefan pair diffusion and fluxes
description: "Phase-specific pair diffusivities, Maxwell-Stefan fluxes, dilute ions and porous transport."
---

Use the phase's initialized PhysicalProperties object. Choose one assignment below.
Each factory calculates the matrix immediately. After state changes, initialize
the EOS and recalculate transport. Rebuild the model if component order changes.

```java
import neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity.MaxwellStefanDiffusivity;
```

```java
var props = phase.getPhysicalProperties();
props.diffusivityCalc = MaxwellStefanDiffusivity.denseGas(props);
// Alternatively, for a ternary liquid with measured mixture self diffusion
// props.diffusivityCalc = MaxwellStefanDiffusivity.darken(props, 1e-9, 2e-9, 4e-9);
// For a binary solid with illustrative exchange data
// props.diffusivityCalc = MaxwellStefanDiffusivity.solid(props,
//     new double[][] { {0, 1e-6}, {1e-6, 0}}, new double[][] { {0, 40000}, {40000, 0}});
double dij = props.getDiffusionCoefficient(0, 1);
```

All pairs have units m²/s. The zero diagonal is unused. The Krishna film
model reads this accessor for binary Schmidt numbers. Apply the chemical
potential driving force once in the flux calculation. The scalar Fick accessor
is disabled for these models. Effective diffusivities are mixture averages,
zero for a component without partners. They cannot replace a coupled flux solve.

## Selecting a closure

* Gas. Existing Chapman-Enskog, Wilke-Lee and Fuller are dilute estimates.
  The experimental denseGas extension scales the textbook LJ Chapman-Enskog
  result by Z/gij. Z replaces ideal number density by EOS number density.
  The BMCSL contact value is (1 + 1.5 y + 0.5 y²)/(1 - eta), with
  y = xi2 sigma_i sigma_j / [sigma_ij (1 - eta)], xi_k = pi rho_N
  sum(x_i sigma_i^k)/6, eta = xi3. See Boublik, JCP 53 (1970), 471.
  Using fixed LJ diameters as hard spheres is an approximation. The packing
  cutoff 0.49 is a guard only. Validate against dense mixture measurements
  before using this for high-pressure export gas or near-critical CO2.
* Liquid. Keep existing Vignes mixing when only infinite-dilution data are
  available. With mixture self diffusivities use the multicomponent Darken
  approximation Dij = Di Dj sum(xk/Dk), neglecting velocity cross correlations.
  See [Liu, chapter 4](https://thijsvlugt.github.io/website/thesis-xin-liu.pdf).
  Replace the supplied self data at each new state. Strong association and
  electrolytes can require explicit cross correlations.
* Solid. The legacy solid class leaves pair entries zero. Supply symmetric
  exchange prefactors in m²/s and activation energies in J/mol for each pair.
  The model evaluates D0 exp(-Q/RT). Include a matrix or vacancy explicitly
  if the site model requires one and impose its flux constraint separately.
  Tracer data alone do not establish pair exchange or adsorption friction.
  See the separate flux closures below for wall and site constraints.

The tests check analytical limits and synthetic inputs. No material-specific
calibration or end-to-end film validation is implied.

## From pairs to molar flux

Initialize the system at level 3, bind the selected model to phase properties and recalculate transport at
the same state. For a binary mixture use the following example with gradients in inverse metres.

```java
double[] gradient = {0.1, -0.1};
double[] flux = MaxwellStefanFlux.fluid(phase, gradient, true);
```

The solver evaluates the reduced EOS thermodynamic factor with the last species dependent.
It solves sum_j (x_j J_i - x_i J_j)/Dij = -c (Gamma grad x)_i at fixed T and pressure.
The last row enforces sum M_i J_i = 0 for true or sum J_i = 0 for false. Both outputs are in mol/(m² s).
Calculate a separate vector for each spatial direction. This opt-in solver leaves existing film integrations unchanged.

* For predictiveDarken, supply the full directional table D[i][j] for tracer i in solvent j, including pure
  self diffusion on the diagonal. Each composition update evaluates 1/Di = sum_j xj/D[i][j] before Darken
  mixing. See Liu, equations 4.12–4.14. Supply new data for new temperature or pressure.
* WaterDiffusionData.at298K("methane") returns the directional tracer coefficient in pure water.
  The catalog covers CO2, hydrogen, methane, nitrogen and oxygen from
  [Cussler, Table 3.7A](https://wwwdisc.chimica.unipd.it/diego.frezzato/pubblica/STAm/Cap6.pdf#page=38)
  and the four ions below. It does not supply the reverse solvent direction.
* DiluteIonTransport.flux uses aqueous limiting diffusivities from
  [Table VI](https://pmc.ncbi.nlm.nih.gov/articles/PMC4654740/) for Na+, K+, Cl- and Br- at 298.15 K.
  The ideal dilute solvent-frame approximation eliminates the migration field by requiring zero net current.
  Concentrated brines require additional ion friction and activity data.
* MaxwellStefanFlux.lattice includes a vacancy component and conserves total sites.
  For surface, use fractions normalized over adsorbates, chemical potential gradients weighted by these
  fractions and loading-dependent exchange and matrix diffusivities on this basis. The caller supplies
  the adsorption isotherm or chemical potentials. See [Krishna (1990)](https://www.sciencedirect.com/science/article/pii/000925099087055W).
* porousGas adds Knudsen wall friction D_K = (2r/3) sqrt(8RT/(pi M)) to ideal gas pair friction at constant
  pressure, then scales flux by porosity/tortuosity. Do not pre-scale the pair matrix. Pressure-driven
  viscous flow, pore-size distributions and simultaneous surface transport require separate treatment.

## Binary entropy scaling and high-pressure screening

The experimental entropyScaled method is a two-parameter modified Rosenfeld fit.
For s = -Sres(T,V)/(nR) = ln Z - Sres(T,P)/(nR), it evaluates
D = exp(a + b s) sqrt(RT/M) / (rho_N s²)^(1/3), using molecular number density and the harmonic mean
molar mass. Use an initialized EOS with consistent residual entropy and strictly positive s.
This simplified fit is distinct from the [full mixture entropy scaling framework](https://arxiv.org/abs/2409.17615).

Screening case from [CH4 in CO2, Table 1](https://doi.org/10.1038/s41598-019-44687-1).
Use SystemSrkEos with classic mixing, one mole CO2 and 1e-8 mol methane, init(0) then init(3), phase 0.
Fit ln(D_measured / D_scale) against s by ordinary least squares at 125 bar using temperatures
317.85, 323.25, 328.25, 333.15, 338.15 and 343.15 K. Here D_scale is the above expression with a=b=0.
The fitted a=-2.48613 and b=0.524175 are illustrative only. The measurements are Taylor dispersion Fick
values from a finite injection. Using them as tracer proxies introduces uncertainty near the Widom line.
The comparison uses the local NeqSim 3.29.0 EOS runtime with current transport code.

| Held-out 90 bar, K | Measured Fick | Dense gas | Entropy fit |
|---:|---:|---:|---:|
| 313.45 | 2.40 | 4.67 | 2.59 |
| 317.85 | 2.19 | 6.75 | 2.87 |
| 323.25 | 2.02 | 8.60 | 3.15 |

All entries are in 1e-8 m²/s. Both methods miss the decreasing trend. The final two states fall below
the fitted entropy range. Neither correlation is qualified for design in this region.
