---
title: "PC-SAFT for Asphaltenes, Additives and Polymers"
description: "Reference guide to PCSAFTPseudoComponent and PCSAFTAsphalteneTitration: PC-SAFT segment parameters for saturates, aromatics plus resins, asphaltenes, dispersants and polymers, precipitant titration onset by liquid-liquid equilibrium, and how an additive shifts the onset."
---

# PC-SAFT for Asphaltenes, Additives and Polymers

Asphaltenes, resins, polymers and oligomeric production chemicals have no usable
critical point, so the cubic equation of state route through critical temperature,
critical pressure and acentric factor does not describe them. PC-SAFT describes a
molecule as a chain of $m$ spherical segments of diameter $\sigma$ that attract each
other with the energy $\varepsilon/k$. Three numbers per molecule are enough to place
it in a mixture with ordinary solvents.

Two classes make this usable in NeqSim:

| Class | Package | Role |
|-------|---------|------|
| `PCSAFTPseudoComponent` | `neqsim.thermo.characterization` | Holds $m$, $\sigma$, $\varepsilon/k$, molar mass and source of one large molecule and adds it to a `SystemPCSAFT` fluid |
| `PCSAFTAsphalteneTitration` | `neqsim.pvtsimulation.flowassurance` | Precipitant titration: onset of an asphaltene-rich liquid and precipitated fraction, with an optional additive |

For screening, cubic and CPA asphaltene methods see
[Asphaltene Modeling](asphaltene_modeling.md). For the dose response of a water-phase
flocculant fitted to bottle tests see
[Product-Calibrated Flocculant Response Model](../../chemistry/flocculant_response.md).

## Segment parameters

| Factory | Use | Source of the numbers |
|---------|-----|-----------------------|
| `saturates(name, M)` | Saturates fraction of an oil | Correlation in molar mass |
| `aromaticsResins(name, M, aromaticity)` | Aromatics plus resins fraction | Correlation in molar mass and a fitted aromaticity between 0 and 1 |
| `polymer(name, M, m/M, sigma, epsilon/k, source)` | Polymer; the segment number is proportional to molar mass | Stated by the user |
| `of(name, M, m, sigma, epsilon/k, source)` | Asphaltene, dispersant, inhibitor | Stated by the user, fitted to measured data |

The petroleum-fraction correlations are those of Gonzalez et al. (2007), as tabulated
by Panuganti et al. (2012), with $M$ in g/mol and $\sigma$ in angstrom.

Saturates:

$$
m = 0.0257 M + 0.8444, \qquad \sigma = 4.047 - \frac{4.8013 \ln M}{M}, \qquad
\ln(\varepsilon/k) = 5.5769 - \frac{9.523}{M}
$$

Aromatics plus resins, with aromaticity $\gamma$ interpolating between the benzene
derivatives line ($\gamma = 0$) and the polynuclear aromatics line ($\gamma = 1$):

$$
m = (1-\gamma)(0.0223 M + 0.751) + \gamma (0.0101 M + 1.7296)
$$

$$
\sigma = (1-\gamma)\left(4.1377 - \frac{38.1483}{M}\right) + \gamma \left(4.6169 - \frac{93.98}{M}\right)
$$

$$
\varepsilon/k = (1-\gamma)(0.00436 M + 283.93) + \gamma \left(508 - \frac{234100}{M^{1.5}}\right)
$$

`PCSAFTPseudoComponentTest` checks the correlations against the pure-component PC-SAFT
parameters of n-heptane and toluene in the NeqSim database (within 3 %).

**Asphaltene and additive parameters are specific to the material.** NeqSim ships none.
Fit them to measured onset or cloud-point data of the actual oil and product, and state
the data set in the `source` argument, which is mandatory.

### Placeholder critical properties

NeqSim needs a critical temperature, critical pressure and acentric factor for every
component. PC-SAFT does not use them in the equation of state. `addTo` supplies
estimates from the segment parameters so that flash initialisation works. Phase
equilibrium and density are PC-SAFT results; caloric and transport properties of a
pseudo-component are not qualified.

## Precipitant titration

`PCSAFTAsphalteneTitration` describes the classical stability experiment: an oil or
model oil is diluted with a precipitant such as n-heptane until an asphaltene-rich
liquid separates. Precipitation is treated as liquid-liquid equilibrium.

| Method | Result |
|--------|--------|
| `calcOnsetPrecipitantMassFraction()` | Precipitant mass fraction of the mixture at which the asphaltene-rich phase first appears; `0` if the liquid is unstable without precipitant; `NaN` if nothing separates up to 0.98 |
| `calcPrecipitatedFraction(precipitantMassKg)` | Fraction of the asphaltene in the asphaltene-rich phase |
| `createFluid(precipitantMassKg)` | The `SystemPCSAFT` fluid with segment and interaction parameters set, not flashed |

The calculation first tests the homogeneous liquid against asphaltene-rich trial phases
(tangent plane criterion, Michelsen 1982) and, when it is unstable, minimises the Gibbs
energy of two liquids. Both steps use a damped Newton method in which every step has to
lower the objective. This is needed because the fugacity coefficient of a long chain
changes by many orders of magnitude with composition, which makes successive
substitution diverge. `PCSAFTAsphalteneTitrationTest` checks the result against the
general NeqSim multiphase flash for a case where that flash converges (precipitated
fraction equal within 1e-5).

A vapour phase is not considered: the pressure has to be above the bubble point.

### Complete example

The asphaltene and additive parameters below are **illustrative**. They give a model
oil with an n-heptane onset; they are not fitted to any crude oil or product.

<!-- pcsaft-complex-molecules-example: complete -->
```java
import neqsim.pvtsimulation.flowassurance.PCSAFTAsphalteneTitration;
import neqsim.thermo.characterization.PCSAFTPseudoComponent;

public final class PcSaftAdditiveExample {
    private PcSaftAdditiveExample() {
    }

    private static PCSAFTAsphalteneTitration titration() {
        PCSAFTPseudoComponent asphaltene = PCSAFTPseudoComponent.of("Asph", 1700.0, 33.0, 4.2,
                400.0, "illustrative values, not fitted to data");
        return new PCSAFTAsphalteneTitration(298.15, 1.01325)   // K, bara
                .addSolvent("toluene", 1.0)                      // kg
                .setAsphaltene(asphaltene, 0.002)                // kg
                .setPrecipitant("n-heptane")
                .setOnsetTolerance(2.0e-3);
    }

    public static void main(String[] args) {
        // Reference onset without additive, as n-heptane mass fraction of the mixture.
        PCSAFTAsphalteneTitration reference = titration();
        double onset = reference.calcOnsetPrecipitantMassFraction();
        double precipitated =
                reference.calcPrecipitatedFraction(reference.toPrecipitantMassKg(0.60));

        // An alkyl-type additive, 2 wt% of the toluene, that attracts the asphaltene.
        PCSAFTPseudoComponent additive = PCSAFTPseudoComponent.saturates("AlkylAdditive", 400.0);
        PCSAFTAsphalteneTitration treated = titration()
                .setAdditive(additive, 0.02)
                .setBinaryInteraction("Asph_PC", additive.getComponentName(), -0.03);
        double treatedOnset = treated.calcOnsetPrecipitantMassFraction();

        if (!(onset > 0.30 && onset < 0.42) || !(precipitated > 0.5 && precipitated < 1.0)) {
            throw new IllegalStateException("Unexpected reference: " + onset + ", " + precipitated);
        }
        if (!(treatedOnset > onset)) {
            throw new IllegalStateException("Additive did not delay the onset: " + treatedOnset);
        }
    }
}
```

Component names in `setBinaryInteraction` are the names in the fluid: the database name
for solvents and the precipitant, and `getComponentName()` (the given name plus `_PC`)
for pseudo-components.

## What an additive does in this model

An additive enters through its segment parameters and its binary interaction
parameters $k_{ij}$. That is its bulk solvency effect. The table shows the direction of
the onset shift for the illustrative model oil above (2 g asphaltene per kg toluene,
n-heptane, 25 degC, reference onset 0.356 mass fraction n-heptane), calculated
2026-12-05 with illustrative parameters. It demonstrates model behaviour and is not a
product ranking.

| Additive (2 wt% of toluene) | $k_{ij}$ with asphaltene | Onset | Effect |
|------------------------------|--------------------------|-------|--------|
| None | - | 0.356 | - |
| Alkyl type, `saturates(M=400)` | 0 | 0.346 | Acts as extra precipitant |
| Alkyl type, `saturates(M=400)` | -0.03 | 0.362 | Delays onset (dispersant-like) |
| Alkyl-aromatic, `aromaticsResins(M=400, 0)` | -0.03 | 0.363 | Delays onset |
| Condensed aromatic, `aromaticsResins(M=400, 1)` | -0.03 | 0.202 | Advances onset (flocculant-like) |

An additive that attracts the asphaltene and is itself well solvated carries asphaltene
into solution. One that attracts the asphaltene and is poorly solvated joins it in the
dense phase and makes that phase form earlier. The same framework therefore covers
dispersants and flocculants; which one a product is has to come from fitted parameters.

### Limits of the additive description

- At parts-per-million dose the bulk solvency effect is small. Dispersants that work at
  such doses do so by adsorbing on asphaltene aggregates and stabilising them
  sterically. That is not phase equilibrium of a molecular solution and is not in this
  model, unless it is lumped into a fitted $k_{ij}$.
- Specific asphaltene-additive association (hydrogen bonding, acid-base) is not
  included. `SystemPCSAFTa` has association for database components, not yet for
  pseudo-components.
- Aqueous polyelectrolytes need an electrolyte model and are outside this scope.

## Long chains in NeqSim

For long PC-SAFT chains, the fugacity coefficient can round to zero or overflow.
`ComponentPCSAFT.getLogFugacityCoefficient()` then returns the logarithm from the
last PC-SAFT evaluation. Cloning or serializing the component preserves that value.
An explicit `setFugacityCoefficient` replaces it, so assigning zero gives
negative infinity until the next EOS evaluation.
`PCSAFTAsphalteneTitration` works with logarithms throughout. The general flash routines use ratios of fugacity coefficients and are not
qualified for such components: use the dedicated calculator, or check a general flash
result against it.

## Literature basis and scope

The implementation follows the PC-SAFT liquid-liquid treatment of asphaltene
precipitation. The publications below were named as the direction for this work. None
of their data or fitted parameters are embedded in NeqSim, and their results have not
been reproduced here.

| Publication | Relevance | Status in NeqSim |
|-------------|-----------|------------------|
| PC-SAFT modeling of asphaltene phase behavior in the presence of nonionic dispersants, Fluid Phase Equilibria (2014) | PC-SAFT with asphaltene and a chemical additive | Additive as pseudo-component with $k_{ij}$ available; association not yet |
| Characterization of crude oils and asphaltenes using the PC-SAFT EoS: a systematic review, Fuel (2021) | SARA-based PC-SAFT characterisation | Saturates and aromatics plus resins correlations available; automated live-oil characterisation not yet |
| Aggregation thermodynamics of asphaltenes: prediction of asphaltene precipitation in petroleum fluids with NRTL-SAC, Fluid Phase Equilibria (2020) | Aggregation instead of molecular phase equilibrium | Not implemented |
| Comparison of four different PC-SAFT versions to predict liquid-liquid equilibria of polymer and asphaltene systems at low temperatures, Fluid Phase Equilibria (2020) | Polymer and asphaltene liquid-liquid equilibrium | Polymer convention and long-chain numerics available; only the original PC-SAFT version |
| Prediction of extreme asphaltene onset pressures with PC-SAFT for petroleum reservoir fluids, Fluid Phase Equilibria (2020) | Onset pressure of live oils | Titration onset available; pressure-depletion onset with pseudo-components not yet |
| The hard-core effect on PC-SAFT to model asphaltene precipitation in petroleum reservoir fluids, Fluid Phase Equilibria (2023) | Modified hard-core term | Not implemented |
| Developing a novel colloidal model for predicting asphaltene precipitation from crude oil by alkane dilution, Journal of Molecular Liquids (2020) | Colloidal mechanism of floc formation | Not implemented |

### Next steps

1. Regression of asphaltene and additive parameters to measured titration onsets.
2. Asphaltene-additive cross-association for pseudo-components.
3. Pressure-depletion onset of live oils with gas, liquid and asphaltene-rich liquid.
4. An aggregation or colloidal model that links the thermodynamic onset to floc
   formation, and from there to the kinetic flocculation model of the chemistry package.

## References

1. Gross, J., Sadowski, G. (2001). Perturbed-chain SAFT: an equation of state based on a perturbation theory for chain molecules. Ind. Eng. Chem. Res. 40, 1244-1260.
2. Gross, J., Sadowski, G. (2002). Modeling polymer systems using the perturbed-chain statistical associating fluid theory equation of state. Ind. Eng. Chem. Res. 41, 1084-1093.
3. Gonzalez, D.L., Hirasaki, G.J., Creek, J., Chapman, W.G. (2007). Modeling of asphaltene precipitation due to changes in composition using the perturbed chain statistical associating fluid theory equation of state. Energy Fuels 21, 1231-1242.
4. Panuganti, S.R., Vargas, F.M., Gonzalez, D.L., Kurup, A.S., Chapman, W.G. (2012). PC-SAFT characterization of crude oils and modeling of asphaltene phase behavior. Fuel 93, 658-669.
5. Michelsen, M.L. (1982). The isothermal flash problem. Part I. Stability. Fluid Phase Equilib. 9, 1-19.
