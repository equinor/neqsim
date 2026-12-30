---
title: "Norwegian Emission Methods Comparison"
description: "Source-backed comparison of NeqSim's conventional factors and produced-water degassing screening model."
---

This page explains the two comparison paths implemented in NeqSim. It is a
screening and software-integration guide, not a regulatory calculation procedure.
This model does not establish field accuracy, regulatory compliance, or an uncertainty budget.
Verify the applicable handbook revision, facility
basis, measurement plan, and reporting requirements with accountable specialists.

## Choose the calculation path

| Path | Current NeqSim behavior | Use it for | Do not infer |
|---|---|---|---|
| Conventional factors | Multiplies annual produced-water volume and pressure drop by the two constants implemented in `EmissionsCalculator` | Reproducing the implemented factor calculation and creating a transparent comparison basis | That the constants are current or applicable for a particular report |
| Thermodynamic screening | Runs the `ProducedWaterDegassingSystem` SRK-CPA convenience model and reports released CO2, methane, and C2+ hydrocarbons by stage | Exploring sensitivity to stated flow, temperature, pressure, and assumed gas composition | Field calibration, salinity correction, certified uncertainty, or regulatory acceptance |

The default convenience model assumes 95 mol% water and distributes the remaining 5 mol%
using the supplied gas fractions. It uses mixing rule 10 and database interaction
parameters. `setSalinity` stores metadata only; it does not add salt or alter the
thermodynamic calculation in this mode. `setEquilibriumGasContact` selects a
separate salinity-dependent gas/brine model with an explicit gas supply. See the
[supported-model guide](../process/equipment/util/produced_water_degassing.md) for
the complete basis and limitations.

## Conventional factor calculation

The current Java source defines `HANDBOOK_F_CH4 = 14.0` and
`HANDBOOK_F_NMVOC = 3.5`, both in g/(m3 water bar). Its static methods return
tonnes for the supplied produced-water volume in m3 and pressure drop in bar:

$$U_{\mathrm{CH_4}}=f_{\mathrm{CH_4}}V_{\mathrm{pw}}\Delta P\times10^{-6}$$

$$U_{\mathrm{nmVOC}}=f_{\mathrm{nmVOC}}V_{\mathrm{pw}}\Delta P\times10^{-6}$$

`calculateConventionalEmissions` also returns `CO2_tonnes = 0.0` and computes
`CO2eq_tonnes` with the source constants `GWP_METHANE = 28.0` and
`GWP_NMVOC = 2.2`. Those are implementation choices, not a promise that the
factors or GWP basis match the reporting basis for a new case.

The source-backed static entry points are:

- `calculateConventionalCH4(double producedWaterVolume_m3, double pressureDrop_bar)`
- `calculateConventionalNMVOC(double producedWaterVolume_m3, double pressureDrop_bar)`
- `calculateConventionalEmissions(double producedWaterVolume_m3, double pressureDrop_bar)`

## Compare on the same operating period

After calculating emissions from a gas stream, use
`compareWithConventionalMethod(volume_m3, pressureDrop_bar)` for an 8,760-hour
year, or `compareWithConventionalMethod(volume_m3, pressureDrop_bar, periodHours)`
for an explicit period. The volume must be the water whose degassing gave the
gas stream of the calculator, over that same period. A volume of other water
gives a percentage that compares two different flows. The thermodynamic tonnes are the calculated constant gas-stream
emission rates times the operating hours, not the water volume divided by an
assumed water rate. The conventional tonnes still depend on water volume and
pressure drop. For changing gas rates, integrate the separate operating
periods rather than treating one stream result as a year-long measured average.

The gas stream does not carry its water rate, so declare it. The volume then
follows from the period, and both methods rest on one number:

```java
calc.setProducedWaterRate(100.0); // m3/hr of the water that released this gas
Map<String, Object> result = calc.compareWithConventionalMethodForPeriod(10.0, 8760.0);
```

Read `warnings` before `differences`. The result also has a `basis` with the
water volume, water rate, period, pressure drop, gas rate and gas per m3 of water.

| Given water volume | Result |
|---|---|
| Within 10 % of the declared rate | No warning about the basis |
| More than 10 % from the declared rate | Warning with both rates; the differences are not valid |
| No declared rate | Warning that the basis is not checked |
| More than 250 kg of gas (without water vapour) per m3 of water | `IllegalArgumentException` |

The limit of 250 kg/m3 is above what water can dissolve. SRK-CPA gives at most
94 kg/m3 of CO2, 231 kg/m3 of H2S and 6 kg/m3 of methane between 5 and 150 °C and
up to 600 bara. It only catches impossible pairs, so a smaller error in the
volume is found only when the rate is declared. `ProducedWaterDegassingSystem`
declares its water rate on the calculators of its stages.

An example with 90 kg/h of invented flash gas (70 mol% methane, 12% ethane, 8%
propane, 5% n-butane, 5% CO2) from 100 m3/h of water and a 10 bar pressure drop:

| Water volume in a year | Conventional CH4 (t) | Gas stream CH4 (t) | Difference | Basis |
|---|---|---|---|---|
| 876,000 m3 (100 m3/h) | 122.64 | 377.19 | -207.6 % | Confirmed |
| 1,752,000 m3 (200 m3/h) | 245.28 | 377.19 | -53.8 % | Warning |
| 438,000 m3 (50 m3/h) | 61.32 | 377.19 | -515.1 % | Warning |
| 1 m3 | - | - | - | Refused |

As an illustrative comparison, a 120 kg/h flash gas (72 mol% methane, 8%
ethane, 5% propane, 2% n-butane, 10% CO2, 3% nitrogen) carries about 538.1
tonnes of methane in 8,760 hours. For 500 m3/h of water and a 10 bar pressure
drop the conventional result is 613.2 tonnes. For a 720-hour period with the
same streams, the corresponding totals are 44.227 and 50.400 tonnes. Agreement
depends on gas composition, gas rate, water throughput and pressure drop; it
does not establish field accuracy or regulatory acceptance.

## Thermodynamic screening calculation

`ProducedWaterDegassingSystem` builds three pressure-reduction stages: degasser,
compact-flotation-unit (CFU), and caisson. After `run()`, use
`getTotalCO2EmissionRate`, `getTotalMethaneEmissionRate`,
`getTotalNMVOCEmissionRate`, and `getTotalCO2Equivalents` for totals. Use
`getMethodComparisonReport()` or `toMap()` to carry the comparison into an
application logger, report, or data store instead of printing directly to the
console.

### Executable Java example

The example is intentionally identical to the one in the supported-model guide.
`ProducedWaterDegassingDocumentationTest#supportedGuideExampleCompilesAndRuns`
extracts that guide's Java fence, compiles it with Java 17 settings, loads it, and
executes `runExample()` against the current source. The synthetic lab GWR only
demonstrates comparison reporting; it does not calibrate the model.

```java
import java.util.Map;
import neqsim.process.equipment.util.ProducedWaterDegassingSystem;

public class ProducedWaterDegassingExample {
  /**
   * Runs a synthetic screening case with the default database model.
   *
   * @return the executed model for inspection or integration
   */
  public static ProducedWaterDegassingSystem runExample() {
    ProducedWaterDegassingSystem system = new ProducedWaterDegassingSystem("Screening PW");
    system.setWaterFlowRate(100.0, "m3/hr");
    system.setWaterTemperature(80.0, "C");
    system.setInletPressure(30.0, "bara");
    system.setDegasserPressure(4.0, "bara");
    system.setCFUPressure(1.2, "bara");
    system.setCaissonPressure(1.01325, "bara");
    system.setDissolvedGasComposition(
        new String[] {"CO2", "methane", "ethane", "propane"},
        new double[] {0.51, 0.44, 0.04, 0.01});
    system.setTunedInteractionParameters(false);
    system.setLabGWR(0.85);
    system.run();
    Map<String, Object> comparison = system.getValidationResults();
    if (comparison == null || !comparison.containsKey("GWR")) {
      throw new IllegalStateException("Missing lab comparison");
    }
    return system;
  }
}
```

For a real case, replace the synthetic inputs with traceable facility data and
retain the input basis alongside the result. Changing configuration after a model
has already been built requires an explicit `build()` before the next `run()`.

## Compare and review

1. Record the produced-water volume, pressure basis (absolute versus gauge),
   temperature, assumed or measured gas composition, operating duration, and
   source revision.
2. Run the conventional factor calculation with the applicable, independently
   verified factor basis.
3. Run the thermodynamic screening case and preserve `toMap()` output, including
   `processConditions`, stage emissions, totals, validation, and the conventional
   comparison.
4. Reconcile differences component by component. The conventional implementation
   does not calculate CO2; the thermodynamic path depends on its fluid and process
   assumptions.
5. Validate against representative pressurized-water sampling, evolved-gas volume
   and composition, and a case-specific uncertainty assessment before operational
   or reporting use.

The legacy `passesRegulatoryCriteria` result only applies a fixed 7.5% deviation
threshold to the supplied lab GWR. It is not a regulatory decision and is not a
complete uncertainty budget.

## Evidence and provenance

The 2023 workshop paper
[Virtual Measurement of Emissions from Produced Water Using an Online Process Simulator](https://nfogm.no/wp-content/uploads/2025/08/05-Virtual-Measurement-of-Emissions-from-Produced-Water-Using-an-Online-Process-Simulator_-Equinor_Olav-Kristiansen.pdf)
describes a separate field-calibrated model. Its reported field results and
uncertainties must not be transferred to this convenience builder. In particular,
the paper's saline-water interaction fit is not enabled by
`setTunedInteractionParameters(false)` and is not implemented by `setSalinity`.

For current implementation evidence, inspect:

- [`EmissionsCalculator`](../../neqsim-process/src/main/java/neqsim/process/equipment/util/EmissionsCalculator.java)
- [`ProducedWaterDegassingSystem`](../../neqsim-process/src/main/java/neqsim/process/equipment/util/ProducedWaterDegassingSystem.java)
- [`EmissionsCalculatorTest`](../../neqsim-process/src/test/java/neqsim/process/equipment/util/EmissionsCalculatorTest.java)
- [`ProducedWaterDegassingDocumentationTest`](../../neqsim-process/src/test/java/neqsim/process/equipment/util/ProducedWaterDegassingDocumentationTest.java)

## Related documentation

- [Produced-water emissions tutorial](ProducedWaterEmissions_Tutorial.md)
- [Examples index](index.md)
- [Reference manual: sustainability and emissions](../REFERENCE_MANUAL_INDEX.md#chapter-43-sustainability--emissions)
