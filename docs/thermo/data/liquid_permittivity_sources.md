---
title: "Liquid relative permittivity sources"
description: "Temperature ranges, experimental observations, screening rules and provenance for static dielectric parameters in NeqSim's component tables."
---

# Sources for liquid relative permittivity

The [inventory](liquid_permittivity_references.csv) identifies the rows updated
after the initial six-liquid audit. It covers both shipped tables before the
extended database loader overlays standard rows. Relative permittivity is
dimensionless and temperatures are in kelvin.

## Reading the inventory

| Basis | Meaning |
|-------|---------|
| CRC curve | The source uses ε = A + BT + CT² + DT³ over the stated interval. NeqSim stores these as A, 0, B, C, D in its five dielectric fields. |
| CRC point | A static liquid measurement at the stated temperature. The constant term is the measured value. |
| NBS curve | NBS Circular 514 gives a reference value and a slope over a stated interval. The slope is expressed per kelvin. |
| NBS local slope | NBS gives both a value and a slope at 20 °C. Only that temperature is qualified. |
| NAS point | The NAS–NRC digest of static dielectric data reports 106 for pure sulfuric acid at 293.15 K and 10 MHz. |
| Honeywell point | The instrument reference table reports 50 ± 10 for pure nitric acid at 287.15 K. |
| optical estimate | For saturated, nonpolar hydrocarbons, the square of a measured sodium-D refractive index estimates static permittivity at the optical measurement temperature. The inventory gives the measured index in `n_D`. |
| canonical | The named standard NeqSim component supplies the coefficients. Both temperature derivatives follow that existing correlation. |

For CRC entries, the reference observation can lie outside the source's fit
interval. Consult both temperatures before comparing a calculation with an
observation. For 2-chloroethanol and 5-methyl-3-heptanol the ambient observation
and the distant fitted interval give extrapolations differing by more than 10%.
Their records use the measured point. Pure-acid entries refer to the neat liquid.
Aqueous acid solutions have a composition-dependent permittivity.

The CRC values come from the 2014 *CRC Handbook of Chemistry and Physics* as
distributed in the pinned version of *chemicals*. The NBS linear form is
ε(T) = ε(T₀) − a(T − T₀), with the printed coefficient in the table equal
to 100a. Circular 514 lists 3-methylhexane and 2,2,3-trimethylbutane on p. 25,
2,7-dimethyloctane on p. 34 and diphenyl ether on p. 35.
[CRC data](https://github.com/CalebBell/chemicals/blob/e79047588b30cfabc564c79fb26d760c746877d7/chemicals/Electrolytes/Permittivity%20(Dielectric%20Constant)%20of%20Liquids.tsv) ·
[NBS Circular 514](https://nvlpubs.nist.gov/nistpubs/Legacy/circ/nbscircular514.pdf) ·
[NAS–NRC digest, p. 37](https://ntrs.nasa.gov/api/citations/19660006895/downloads/19660006895.pdf) ·
[Honeywell dielectric constant table](https://prod-edam.honeywell.com/content/dam/honeywell-edam/pmt/hps/products/pmc/field-instruments/smartline-level-transmitters/smartline-guided-wave-level-transmitters/pmt-hps-dielectric-constant-table.pdf)

## Selection and checks

The audit compared neutral molecular records with documented pure-liquid
references. It checked the CAS number, name or structure identifier, and molar
mass. Shared names in the standard and extended tables were checked together.
Candidates included exact copies of the water curve, repeated constants of 2
or 8.16976, and expressions returning below 1 or above 1,000 at 298.15 K.
A difference above 20% at the source observation or a curve endpoint triggered
correction of that chemical and its affected aliases. Existing species-specific
curves supplied the values for equivalent names where available.

The liquid reference convention excludes substances gaseous at 298.15 K and
one atmosphere. An observation below melting or above normal boiling requires
separate phase evidence. The names `cis-3-hexene` and `cis-4-octene` conflict
with the trans CAS identities in the database. Water, ice, ions, unresolved
isomers and pseudocomponents require their own property treatment. The
structure audit also flags the published single-point observations for
tetramethyl orthosilicate, 4-ethylstyrene and 2-methyl-2-hexene as questionable.
[CRAFT-ε paper and supplementary data](https://arxiv.org/abs/2610.28850)

For hydrocarbons with a copied correlation and no species-specific static
reference in the adopted sources, the optical approximation requires a
saturated carbon–hydrogen structure, a measured index within 10 K of 298.15 K
and a reported melting and normal boiling point bracketing the optical
measurement. Permanent-dipole orientation makes this approximation unsuitable
for polar liquids. It supplies a single-temperature estimate for the accepted
alkanes and cycloalkanes. The [36 experimental controls](liquid_permittivity_optical_controls.csv)
have both an optical observation and a static observation within 2 K of each
other. Without fitting an offset, the mean absolute relative difference for
$n_D^2$ was 0.42% and the maximum was 1.68%. These are observed sample errors.
[CRC refractive indices](https://github.com/CalebBell/chemicals/blob/e79047588b30cfabc564c79fb26d760c746877d7/chemicals/Misc/CRC%20Handbook%20Organic%20RI.csv)

At 298.15 K, CRAFT-ε 1.0.0 with xTB 6.7.1 gives 2.401 for benzene, 2.505 for
toluene, 2.070 for cyclohexane and 27.84 for propylene glycol. The corresponding
database values are 2.271, 2.374, 2.016 and 28.38. The raw-table regression
also compares against independent NPL static values for cyclohexane, butan-1-ol
and dimethyl sulfoxide, and NBS values for n-octane and hydrogen peroxide.
Agreement with a pure-liquid reference qualifies that property at the stated
conditions. Pressure-dependent gas and brine-solubility predictions require
additional measurements. [NPL Report MAT 23, section 6](https://eprintspublications.npl.co.uk/4347/1/MAT23.pdf) ·
[CRAFT-ε implementation](https://github.com/simonmb/craft-epsilon) ·
[NeqSim issue #4334](https://github.com/equinor/neqsim/issues/4334)

Three extended records are accessible by their database ID but have existing
name-lookup limitations in `ComponentSrk`. ID 3820 is cis-4-octene (CAS
7642-15-1). A case-insensitive name lookup can resolve to the conflicting
standard row. IDs 8033 and 24635 contain apostrophes in their names. Direct
database reads by ID return the corrected coefficients for all three.

## Attribution for the chemicals data

MIT License

Copyright (C) 2016, 2017, 2018, 2019, 2020, 2021 Caleb Bell <Caleb.Andrew.Bell@gmail.com>

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
