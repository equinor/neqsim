---
title: "Gas Pseudopressure and Pseudocritical Properties"
description: "Source-verified NeqSim gas pseudopressure and pseudocritical-property screening in Kelvin, bara, and bara squared per centipoise."
keywords: "gas pseudopressure, pseudocritical temperature, pseudocritical pressure, Wichert-Aziz, Sutton, Standing, sour gas, reservoir engineering"
---

NeqSim provides two related reservoir-engineering utilities:

- `GasPseudoPressure` integrates real-gas pseudopressure from an equation of state or bounded
  Standing/Hall-Yarborough/Lee correlations.
- `GasPseudoCriticalProperties` evaluates Standing, Sutton, Piper-McCain-Corredor, and
  Wichert-Aziz screening correlations.

These utilities support reproducible screening. They do not qualify a well deliverability model,
sour-gas correction, correlation range, laboratory data set, or reservoir decision.

## Public SI contract

The current public API converts published internal correlation units at its boundary. Do not pass
Rankine or psia values to the public methods below.

| API | Input | Result |
| --- | --- | --- |
| `pseudoCriticalTemperatureStanding(...)` | gas specific gravity | K |
| `pseudoCriticalPressureStanding(...)` | gas specific gravity | bara |
| `pseudoCriticalTemperatureSutton(...)` | gas specific gravity | K |
| `pseudoCriticalPressureSutton(...)` | gas specific gravity | bara |
| `pseudoCriticalTemperaturePiper(...)` | gas gravity and non-hydrocarbon mole fractions | K |
| `pseudoCriticalPressurePiper(...)` | gas gravity and non-hydrocarbon mole fractions | bara |
| `wichertAzizCorrection(...)` | K, bara, H2S/CO2 mole fractions | K, bara |
| `pseudoReducedTemperature(...)` | K, K | dimensionless |
| `pseudoReducedPressure(...)` | bara, bara | dimensionless |
| `calculateFromCorrelation(...)` | bara, bara, K, gas gravity, g/mol | bara²/cP |
| `deltaPseudoPressure(...)` | bara, bara, K, gas gravity, g/mol | bara²/cP |

The Standing gas-gravity range is 0.55–1.80 and the Sutton range is 0.57–1.68. The correlation
pseudopressure path additionally requires finite positive pressures and molecular weight,
pseudo-reduced temperature above 1.0, and maximum pseudo-reduced pressure below 25.

## Complete Java 17 sour-gas screen

<!-- gas-pseudopressure-example: si-sour-gas -->
The repository regression
[GasPseudoPressureDocumentationTest.java](../../src/test/java/neqsim/documentation/GasPseudoPressureDocumentationTest.java)
extracts this exact fence, compiles it with Java 17 source/target, enables assertions, and invokes
`main`. Run it with:

`./mvnw -Dtest=GasPseudoPressureDocumentationTest test`

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.pvtsimulation.util.GasPseudoCriticalProperties;
import neqsim.pvtsimulation.util.GasPseudoPressure;

public final class GasPseudopressureSiExample {
  private static final Logger logger =
      LogManager.getLogger(GasPseudopressureSiExample.class);

  private GasPseudopressureSiExample() {}

  public static void main(String[] args) {
    double gasSpecificGravity = 0.80;
    double h2sMoleFraction = 0.10;
    double co2MoleFraction = 0.05;

    double suttonTemperatureK =
        GasPseudoCriticalProperties.pseudoCriticalTemperatureSutton(gasSpecificGravity);
    double suttonPressureBara =
        GasPseudoCriticalProperties.pseudoCriticalPressureSutton(gasSpecificGravity);
    double[] corrected =
        GasPseudoCriticalProperties.wichertAzizCorrection(
            suttonTemperatureK,
            suttonPressureBara,
            h2sMoleFraction,
            co2MoleFraction);

    double reservoirTemperatureK = 366.48;
    double reservoirPressureBara = 137.9;
    double reducedTemperature =
        GasPseudoCriticalProperties.pseudoReducedTemperature(
            reservoirTemperatureK, corrected[0]);
    double reducedPressure =
        GasPseudoCriticalProperties.pseudoReducedPressure(
            reservoirPressureBara, corrected[1]);

    double signedIncrease =
        GasPseudoPressure.calculateFromCorrelation(
            206.84, 68.95, reservoirTemperatureK, 0.65, 16.04);
    double signedDecrease =
        GasPseudoPressure.calculateFromCorrelation(
            68.95, 206.84, reservoirTemperatureK, 0.65, 16.04);
    double absoluteDifference =
        GasPseudoPressure.deltaPseudoPressure(
            206.84, 68.95, reservoirTemperatureK, 0.65, 16.04);

    assert Math.abs(suttonTemperatureK - 223.02222222222224) < 1.0e-10;
    assert Math.abs(suttonPressureBara - 44.79488134144155) < 1.0e-10;
    assert corrected[0] < suttonTemperatureK;
    assert corrected[1] < suttonPressureBara;
    assert Math.abs(reducedTemperature - 1.732745214899612) < 1.0e-10;
    assert Math.abs(reducedPressure - 3.2612394522145656) < 1.0e-10;
    assert signedIncrease > 0.0;
    assert signedDecrease < 0.0;
    assert Math.abs(signedIncrease + signedDecrease) < 1.0e-6;
    assert Math.abs(absoluteDifference - signedIncrease) < 1.0e-6;

    logger.info(
        "Sutton Tpc={} K, Ppc={} bara; corrected Tpc={} K, Ppc={} bara",
        suttonTemperatureK,
        suttonPressureBara,
        corrected[0],
        corrected[1]);
    logger.info(
        "Tpr={}, Ppr={}, signed/absolute pseudopressure={}/{} bara^2/cP",
        reducedTemperature,
        reducedPressure,
        signedIncrease,
        absoluteDifference);
  }
}
```

The reference assertions protect the current implementation and its unit boundary. They are not
experimental validation or acceptance limits.

## Pseudopressure definition and sign

The real-gas pseudopressure difference is

$$m(P)-m(P_{ref})=2int_{P_{ref}}^{P}rac{P'}{mu(P')Z(P')},dP'$$

where pressure is absolute, viscosity is in cP, and the default result is bara²/cP.
`calculateFromCorrelation(high, low, ...)` is positive; reversing the pressure order produces
the negative of that value. `deltaPseudoPressure(...)` returns the absolute difference.

The correlation path uses Standing pseudocritical properties, Hall-Yarborough Z factor, and
Lee-Gonzalez-Eakin viscosity. It is suitable only when its inputs and reduced-property limits are
satisfied. It does not add sour-gas corrections.

For a known composition, construct `GasPseudoPressure` with a configured
`SystemInterface`. The constructor clones the fluid. The EOS path flashes that clone and
initializes viscosity at every integration pressure. `setNumberOfSteps(...)` requires at least
10 steps; repeat important calculations with increasing even step counts and check convergence.

## Pseudocritical correlations

Standing and Sutton are gas-gravity screens. Their published internal forms include:

$$T_{pc,R}=168+325gamma_g-12.5gamma_g^2$$

$$P_{pc,psia}=677+15gamma_g-37.5gamma_g^2$$

and

$$T_{pc,R}=169.2+349.5gamma_g-74.0gamma_g^2$$

$$P_{pc,psia}=756.8-131.0gamma_g-3.6gamma_g^2$$

The public methods return K and bara after evaluating these equations. The internal published
units explain the coefficients; they are not the public API units.

Piper-McCain-Corredor accepts total gas gravity plus H2S, CO2, and N2 mole fractions and also
returns K/bara. The implementation bounds hydrocarbon gas gravity internally but does not
fail closed on every non-hydrocarbon combination. Validate finite fractions, require each fraction
from 0 to 1, and require their sum below 1 before calling it.

## Wichert-Aziz correction

For acid-gas fractions (A=y_{H_2S}+y_{CO_2}) and (B=y_{H_2S}), the internal correction is

$$arepsilon=120(A^{0.9}-A^{1.6})+15(B^{0.5}-B^4)$$

The implementation converts the public K/bara inputs to the correlation's internal units,
applies the correction, and converts its outputs back to K/bara. Pass those outputs directly to
the SI reduced-property methods:

$$T_{pr}=rac{T_K}{T_{pc,K}}$$

$$P_{pr}=rac{P_{bara}}{P_{pc,bara}}$$

Do not combine the Wichert-Aziz correction with the Piper correlation without a documented
methodology; both address non-hydrocarbon effects.

## Engineering handoff

Record with every result:

1. NeqSim version and source revision;
2. gas gravity or full composition and its basis;
3. temperature in K and absolute pressure in bara;
4. selected correlation or EOS and integration step count;
5. pseudocritical and reduced properties with units;
6. convergence/refinement evidence and range checks;
7. comparison with traceable project data or an independently qualified implementation;
8. the accountable reservoir/flow-assurance review and intended decision boundary.

These utilities do not calculate inflow performance, skin, non-Darcy coefficients, wellbore
pressure loss, reservoir depletion, uncertainty, or operating limits.

## Related documentation

- [PVT simulation overview](README.md)
- [PVT workflow](pvt_workflow.md)
- [Integrated flow-assurance overview](flow_assurance_overview.md)
- [Gas quality standards](../standards/README.md)
- [Thermodynamic model selection](../thermo/thermodynamic_models.md)
