---
title: "Mechanistic CO2 Corrosion (NORSOK + Nesic + Langmuir)"
description: "Reference guide to MechanisticCorrosionModel and LangmuirInhibitorIsotherm — CO2 corrosion screening of carbon steel with the NORSOK M-506 Rev. 2 rate, a CO2 diffusion limit from a Sherwood correlation, and a temperature-dependent Langmuir inhibitor isotherm."
---

# Mechanistic CO2 Corrosion

`neqsim.process.chemistry.corrosion.MechanisticCorrosionModel` screens the
in-situ corrosion rate of carbon steel in water with dissolved CO2. It combines:

1. **Baseline rate** — the bare-steel correlation of NORSOK M-506 Rev. 2 (2005),
   section 5.2, when the pH is supplied.
2. **Mass-transfer limit** — CO2 diffusion to the wall with
   $\mathrm{Sh} = 0.0165\,\mathrm{Re}^{0.86}\mathrm{Sc}^{0.33}$.
3. **Mixed control** — harmonic combination
   $1/r = 1/r_{kin} + 1/r_{mt}$.
4. **Inhibitor effect** — Langmuir surface coverage from
   `LangmuirInhibitorIsotherm`.

Read `getRateModel()` and `getWarnings()` with every result. They tell which
correlation gave the baseline and whether an input was outside its range.

## API

```java
LangmuirInhibitorIsotherm inhibitor =
    new LangmuirInhibitorIsotherm();   // imidazoline defaults

MechanisticCorrosionModel model = new MechanisticCorrosionModel()
    .setTemperatureCelsius(60.0)
    .setTotalPressureBara(80.0)
    .setGasComposition(0.05, 0.0)             // mole fraction CO2, H2S
    .setWaterChemistry(5.5, 250.0, 1.4)       // pH, HCO3 mg/L, ionic strength mol/L
    .setFlow(2.0, 0.15, 1000.0, 1.0e-3)       // v m/s, d m, rho kg/m3, mu Pa.s
    .setInhibitor(inhibitor, 50.0)            // dose mg/L
    .evaluate();

double rKin   = model.getKineticRateMmYr();
double rMt    = model.getMassTransferLimitedRateMmYr();
double rMix   = model.getMixedControlRateMmYr();
double rInhib = model.getInhibitedRateMmYr();
double sh     = model.getSherwoodNumber();
double re     = model.getReynoldsNumber();
double theta  = model.getInhibitorCoverage();
String source = model.getRateModel();          // correlation behind rKin
List<String> warnings = model.getWarnings();   // empty when all inputs are in range
```

## Theory

### Baseline rate

With a supplied pH, the baseline is NORSOK M-506 Rev. 2, section 5.2, at 20 °C
and above:

$$
r_{kin} = K_t\, f_{CO_2}^{0.62} \left(\frac{S}{19}\right)^{0.146 + 0.0324 \log_{10} f_{CO_2}} f(pH)_t
$$

where $K_t$ is the tabulated temperature constant, $f_{CO_2}$ the CO2 fugacity in
bar, $S$ the wall shear stress in Pa and $f(pH)_t$ the tabulated pH factor.
Bicarbonate acts only through the pH, so it does not change the rate when the pH
is supplied.

The correlation is valid for 5–150 °C, 0.1–10 bar CO2 fugacity, pH 3.5–6.5 and
1–150 Pa wall shear stress. An input outside this range is set to the nearest
limit and a warning is added. Above 10 bar CO2 fugacity the actual rate can be
higher than the reported one.

Without a pH (`pH = -1`), the baseline is the legacy NeqSim de Waard-Milliams
screening rate, with a warning. It is not the NORSOK M-506 correlation and can
differ from it by an order of magnitude.

### Mass-transfer limit

The mass-transfer coefficient is $k_m = \mathrm{Sh}\,D/d$, with

$$
\mathrm{Sh} = 0.0165\,\mathrm{Re}^{0.86}\mathrm{Sc}^{0.33}
$$

for $\mathrm{Re} > 4000$ and $\mathrm{Sh} = 3.66$ below. The CO2 flux
$k_m c_{CO_2}$ in mol/(m² s) becomes wall loss with one mole of iron per mole of
CO2 (Fe + CO2 + H2O → FeCO3 + H2):

$$
r_{mt} = k_m\, c_{CO_2}\, \frac{M_{Fe}}{\rho_{Fe}}
$$

One mol/(m² s) corresponds to about 223 800 mm/yr. In turbulent flow this limit is
normally hundreds of mm/yr or more, so it changes the result by about 1 % or
less. It governs in stagnant or very slow water. The dissolved CO2 concentration
uses a constant Henry coefficient of 29.4 bar L/mol (25 °C).

NORSOK M-506 is fitted to flow-loop data, so it already contains the normal effect
of flow and of slow CO2 hydration. A separate hydration limit is not added,
because it would count the same resistance twice.

### Mixed control

The two resistances act in series:

$$
\frac{1}{r_{mix}} = \frac{1}{r_{kin}} + \frac{1}{r_{mt}}
$$

This avoids the discontinuity that "min(r_kin, r_mt)" produces.

### Langmuir inhibitor

The fractional surface coverage by inhibitor at temperature $T$ is

$$
\theta(C,T) = \frac{K_{ads}(T)\,C}{1 + K_{ads}(T)\,C}
$$

with van 't Hoff temperature correction

$$
K_{ads}(T) = K_{ads}^{ref} \exp\!\left[-\frac{\Delta H_{ads}}{R}\!\left(\frac{1}{T}-\frac{1}{T_{ref}}\right)\right].
$$

Efficiency is capped at $\eta_{max}$ (typically 0.95 for high-performing
imidazoline blends). The inhibited rate is

$$
r_{inh} = r_{mix}\,(1-\eta_{max}\theta).
$$

Because $\Delta H_{ads}$ is negative (physisorption), efficiency drops with
increasing temperature — captured automatically.

## Standards traceability

| Aspect | Standard |
|--------|----------|
| Base CO2 corrosion rate | NORSOK M-506 Rev. 2 (2005), when the pH is supplied and all inputs are in range |
| Mass-transfer correlation | Nesic 2007, Corrosion Science 49(9–10), 4308–4338 |
| Inhibitor selection criteria | NACE SP0775 |
| Sour service (H2S) screening | NACE MR0175 / ISO 15156 |
| Fitness-for-service & wall loss | API 579-1/ASME FFS-1 |

## Worked example — gas export line

A 6-inch (0.15 m) wet-gas export line carries 80 bara gas at 60 °C with 5%
CO2, 250 mg/L HCO3, pH 5.5, velocity 2 m/s. Compare bare-steel and inhibited
rates:

```java
MechanisticCorrosionModel m = new MechanisticCorrosionModel()
    .setTemperatureCelsius(60.0)
    .setTotalPressureBara(80.0)
    .setGasComposition(0.05, 0.0)
    .setWaterChemistry(5.5, 250.0, 1.4)
    .setFlow(2.0, 0.15, 1000.0, 1.0e-3)
    .setInhibitor(new LangmuirInhibitorIsotherm(), 50.0)
    .evaluate();

System.out.printf("Re = %.2e  Sh = %.0f%n",
    m.getReynoldsNumber(), m.getSherwoodNumber());
System.out.printf("r_kin = %.2f mm/yr%n", m.getKineticRateMmYr());
System.out.printf("r_mt  = %.2f mm/yr%n", m.getMassTransferLimitedRateMmYr());
System.out.printf("r_mix = %.2f mm/yr%n", m.getMixedControlRateMmYr());
System.out.printf("theta = %.2f  r_inh = %.3f mm/yr%n",
    m.getInhibitorCoverage(), m.getInhibitedRateMmYr());
```

Output:

```
Re = 3.00e+05  Sh = 6273
r_kin = 7.23 mm/yr
r_mt  = 2948.36 mm/yr
r_mix = 7.21 mm/yr
theta = 0.14  r_inh = 6.257 mm/yr
```

Conclusion: bare steel at 7 mm/yr is unacceptable. With the default isotherm,
50 mg/L of inhibitor gives an efficiency of only 13 %. Use an isotherm fitted to
tests of the actual product, or revisit the material selection (13Cr).

## Inhibitor dose optimization

`LangmuirInhibitorIsotherm.getDoseForEfficiency(target, T)` returns the
analytical inverse of the Langmuir isotherm:

$$
C^* = \frac{1}{K_{ads}(T)} \cdot \frac{\eta^*/\eta_{max}}{1-\eta^*/\eta_{max}}
$$

Useful for residence-budget calculations:

```java
double doseFor90 = inhibitor.getDoseForEfficiency(0.90, 80.0);
```

## Validation

[`MechanisticCorrosionModelTest`](../../neqsim-process/src/test/java/neqsim/process/chemistry/corrosion/MechanisticCorrosionModelTest.java)
checks the baseline against a hand calculation of NORSOK M-506 Rev. 2 (60 °C,
80 bara, 2 mol% CO2, pH 5.0, 3 m/s, 0.25 m pipe: 8.08 mm/yr), the unit conversion
of the diffusion limit, the behaviour outside the correlation range, invalid
inputs, and the worked example above. Inhibitor parameters default to a generic
imidazoline (K_ads_ref = 5000 L/mol, ΔH_ads = -35 kJ/mol, θ_max = 0.95) and are
not validated against a commercial product.

## Related

- [Electrolyte scale prediction](electrolyte_scale.md)
- [Closed-loop deposition coupling](closed_loop_deposition.md)
- [Compatibility & RCA guide](chemical_compatibility_guide.md)
- [MCP `mechanisticCorrosion` schema](mcp.md#mechanisticcorrosion)
- [Flow assurance corrosion patterns](../process/index.md)
