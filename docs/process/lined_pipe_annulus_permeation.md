---
title: "Gas permeation and liner overpressure in lined pipe"
description: "Transient gas permeation through a tight-fit thermoplastic liner, annulus pressure, depressurisation rate limits and liner collapse screening."
---

# Gas permeation and liner overpressure in lined pipe

`LinedPipeAnnulusModel` calculates how gas passes through a thermoplastic liner and fills
the narrow gap between liner and steel. If the bore is depressurised faster than the gas can
diffuse back, the gap pressure exceeds the bore pressure and can push the liner inwards. Use
the model to screen a lined pipeline for gas service or for gas dissolved in a liquid.

The class is in `neqsim.process.mechanicaldesign.pipeline`. It does not change an existing
pipe or fluid.

## Example

The dimensions and polymer data below are synthetic.

```java
SystemInterface gas = new SystemSrkEos(273.15 + 40.0, 150.0);
gas.addComponent("methane", 0.9);
gas.addComponent("ethane", 0.1);
gas.setMixingRule("classic");

LinedPipeAnnulusModel model = new LinedPipeAnnulusModel(gas, 0.25, 0.010, 20.0e-6, 150.0);
model.setPermeability(40.0, 296.15, 40000.0);
model.setSolubility(0.035);

double[] days = new double[401];
double[] bore = new double[401];
for (int i = 0; i <= 400; i++) {
  days[i] = 0.5 * i;
  bore[i] = 150.0;
}
double[] annulus = model.calculateAnnulusPressure(days, bore, 1.0);

double allowable = model.getSupportedCollapsePressure(600.0, 0.45) / 1.33;
double rate = model.getMaximumDepressurizationRate(150.0, 2.0, allowable);
```

`LinedPipeAnnulusModelTest.documentationExample` executes this snippet.

| Input | Unit |
|---|---|
| Liner outer diameter (installed), thickness, annulus gap | m |
| Pressure | bara |
| Permeability | cm³(STP) mm/(m² bar day) |
| Solubility | cm³(STP)/(cm³ bar) |
| Time | days |
| Elastic modulus | MPa |

STP is 273.15 K and 1.01325 bara. The temperature is taken from the fluid, so create one
model per temperature.

## Equations

Dissolved gas is proportional to pressure, $C=Sp$, and $D=P/S$. In the liner wall

$$\frac{\partial p}{\partial t}=D\,\frac{1}{r}\frac{\partial}{\partial r}\left(r\frac{\partial p}{\partial r}\right)$$

At the outer surface the flux enters a closed annulus of constant volume. The gas amount in
the annulus follows the equation of state of the supplied fluid. The solution is implicit in
time and conserves the gas amount.

When the pressure falls slowly at the rate $\dot p$, the overpressure approaches

$$\Delta p=\frac{\dot p}{2\pi P}\left[C_a\ln\frac{r_o}{r_i}+\pi S\left(r_o^2\ln\frac{r_o}{r_i}-\frac{r_o^2-r_i^2}{2}\right)\right]$$

where $C_a$ is the storage capacity of the annulus per metre and bar.
`getQuasiSteadyOverpressure` returns this value. The gas dissolved in the wall is often much
more than the gas in the gap, so a model of the gap alone can overstate the allowed rate.

Two collapse formulas are available. `getSupportedCollapsePressure` uses Glock (1977) for a
ring supported by the steel, $p_{cr}=E/(1-\nu^2)\,(t/D)^{2.2}$. `getUnsupportedCollapsePressure`
uses the free ring formula and gives a lower value. Use a modulus for the actual temperature
and load duration, and apply a safety factor.

## Limits of use

- Permeability and solubility have no defaults. They vary with polymer grade, gas, pressure,
  temperature and ageing, and usually dominate the uncertainty. Run low and high values.
- The gas is one species with linear solubility. Heavier hydrocarbons can soften the polymer
  and increase both permeability and solubility.
- The annulus is sealed. Vents, leakage at end terminations and flow along the gap are not
  included.
- The overpressure is compared with the start of buckling. The model does not calculate the
  shape of a buckled liner, damage from repeated cycles or blistering.
- The result is a screening calculation. It does not qualify a liner for gas service, and it
  has not been compared with a full-scale test.

## Verification

The unit tests compare the model with the exponential solution for a wall without gas
storage, with the closed-form limit above, and with hand calculations of the collapse
formulas.

## Related documentation

- [Decompression and fracture screening](pipeline_decompression_fracture_screening.md)
- [Onshore pipeline design](onshore_pipeline_design.md)
