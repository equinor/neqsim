# Maxwell-Stefan pair transport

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
//     new double[][] {{0, 1e-6}, {1e-6, 0}}, new double[][] {{0, 40000}, {40000, 0}});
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
  This does not implement pore-wall Knudsen transport or lattice site balances.

The tests check analytical limits and synthetic inputs. No material-specific
calibration or end-to-end film validation is implied.
