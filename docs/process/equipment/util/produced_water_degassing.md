---
title: Produced Water Degassing System
description: Three-stage produced-water gas-release screening, supported defaults, and tuning limitations.
---

`neqsim.process.equipment.util.ProducedWaterDegassingSystem` builds an inlet,
three pressure-reduction heaters, and three separators (degasser, CFU, caisson).
It calculates gas release and component emission rates with `EmissionsCalculator`.
Use it for screening with an explicit calculation basis and independent validation.

## Thermodynamic model and limitations

By default the builder uses `SystemSrkCPAstatoil`, mixing rule 10, multiphase checking, and the
current NeqSim database interaction parameters. Water is initially 95 mol%; the
specified gas fractions distribute the remaining 5 mol%. This is an assumed
loading, not a fit to a measured gas-water ratio (GWR). Flow in m3/hr is converted
to mass using an assumed water density of 1000 kg/m3.

The fixed loading can substantially overstate dissolved gas emissions. Both
formatted reports and `getWarnings()` flag the assumed basis. They also flag
positive modeled and handbook methane estimates that differ by more than a
factor of five, with both values in tonnes/year. This is a screening trigger
for checking the inlet and comparison assumptions. After a run,
`getValidationResults()` and `toMap().get("validation")` carry these warnings
even without laboratory data. Fixed-loading results also carry
`assumedGasLoadingMolPercent`. Use an explicit gas-contact ratio when the study
uses the gas/brine equilibrium basis described below.

In this default mode `setSalinity` stores reporting metadata only: it does not add NaCl,
change interaction parameters, or implement salting out. The gas composition,
water flow, temperature, and stage pressures remain separate inputs. This
convenience builder does not accept or modify a caller-owned fluid. For a
separately characterized fluid, assemble `Stream`, `Heater`, and
`ThreePhaseSeparator` equipment directly and validate that model independently.

### Equilibrating produced water with a gas feed

For a dry contact gas with known composition, use
`setEquilibriumGasContact(molGasPerMolWater)`. This selects the
[Søreide–Whitson model](../../../thermo/SoreideWhitsonModel.md) with mixing
rule 11 and the Burgoyne–Nielsen coupled-equilibrium refit
(`BURGOYNE_NIELSEN_2026`). It is a separate two-phase gas/brine calculation.
Use it only where no separate oil phase, solids or reactive speciation are needed.

The ratio describes the **gas supplied to the contact**, in moles per mole
of incoming H₂O. Use the actual gas supply when available. The composition
passed to `setDissolvedGasComposition` now describes that dry gas feed.
It must sum to one. A finite contact can change the gas composition. Neither
the contacting gas nor the liquid is forced to have a fixed gas fraction.

```python
from neqsim import jneqsim

model = jneqsim.process.equipment.util.ProducedWaterDegassingSystem("pw")
model.setWaterFlowRate(250.0, "m3/hr")
model.setWaterTemperature(70.0, "C")
model.setInletPressure(60.0, "bara")
model.setDegasserPressure(4.0, "bara")
model.setCFUPressure(1.5, "bara")
model.setCaissonPressure(1.01325, "bara")
model.setDissolvedGasComposition(["methane", "CO2", "ethane"], [0.87, 0.035, 0.095])
model.setEquilibriumGasContact(1.0)  # illustrative mol gas per mol H2O

for salt in [0.0, 3.5, 10.0, 20.0]:
    model.setSalinity(salt, "wt%")
    model.run()
    print(salt, model.getTotalMethaneEmissionRate("kg/hr"))
```

The example gives about 162, 138, 99 and 52 kg/h methane respectively.
These are model regression values for this composition and contact ratio.
Check representative data and the applicable gas–water parameter ranges
before interpreting a trend for another fluid.

Salinity is NaCl mass percent of initial gas-free brine. For water mass
$m_w$ in kg and salt mass fraction $w$, use $m_w w/(1-w)$ kg of NaCl and
0.05844 kg/mol. The model passes salt as a salinity parameter. It does not
track ions or include a separate salt component in the material balance.
The contact must yield gas and aqueous phases in equilibrium. Only the
aqueous inventory enters the degasser. The model rescales that inventory
and its salt parameter together to deliver the requested H₂O mass rate.
In contrast, the legacy mode applies the nominal rate to the **whole**
feed. Use `useFixedGasLoading()` to restore that mode.

The validation GWR sums the three wet gas outlets in ideal standard m³/h
at 15 °C and 1.01325 bara and divides by the nominal water flow in m³/h
(1000 kg/m³). Previous versions treated mol/s as mol/h and used a 0 °C
molar volume. Compare only lab results on the same basis. The supplied lab
GWR remains independent of the inlet calculation.

### Optional tuning is unsupported

`setTunedInteractionParameters(true)` throws `UnsupportedOperationException`
before changing model state. Previously it silently retained default coefficients.
Omit the call, or explicitly use `false`, to select the unchanged database model.
The same rejection applies at `build()`, both `run()` entry points, and result access to protect
older serialized models that retained a true flag. A rejected setter call leaves
an existing process and its results intact. For an older model, explicitly select
`false` and rebuild before running.

There is no supported optional tuned model or claimed validity range in this
builder. Its legacy `KIJ_WATER_*` constants remain available for source
compatibility, are deprecated, and are not applied to any fluid.

The [Kristiansen et al. workshop paper (2023)](https://nfogm.no/wp-content/uploads/2025/08/05-Virtual-Measurement-of-Emissions-from-Produced-Water-Using-an-Online-Process-Simulator_-Equinor_Olav-Kristiansen.pdf)
is background for a separate field-calibrated model. Appendix A, Eq. (6), defines
$k_{ij}=k_{ij,0}+k_{ij,T}(T-288.15)$ with temperature $T$ in kelvin and
$k_{ij,T}$ in inverse kelvin. Its Table 2 was fitted to water containing about
10–11 wt% NaCl. These coefficients are not default neutral/electrolyte parameters.
Applying them requires reconciliation of the full EOS, association, mixing-rule,
temperature-reference, and salinity conventions, followed by validation against
independent public data. Combining a salt-specific fit with an explicit salt
correction can double-count salinity. See [issue #4483](https://github.com/equinor/neqsim/issues/4483)
and the broader provenance work in [#4234](https://github.com/equinor/neqsim/issues/4234).

The paper's field uncertainty and reporting qualifications do not establish the
accuracy or regulatory suitability of this screening builder. Results require a
case-specific uncertainty assessment and applicable reporting review.

## Executable Java example

This example uses the supported default model, synthetic conditions, and absolute
pressures. `ProducedWaterDegassingDocumentationTest` compiles and executes this
exact code fence against the current source.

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

The lab value above is synthetic and demonstrates comparison reporting; it is not
an independent physical validation. Inspect `getValidationResults()` and
`getMethodComparisonReport()` together with the model basis. Setting lab data
only computes deviations; it never calibrates coefficients or inlet loading.
The legacy `passesRegulatoryCriteria` map key tests a fixed 7.5% GWR threshold,
not regulatory compliance or a complete uncertainty budget.

## API reference

| Method | Supported behavior |
|--------|--------------------|
| `setWaterFlowRate(double, String)` | kg/hr, m3/hr, bbl/day; volume conversion assumes 1000 kg/m3 |
| `setWaterTemperature(double, String)` | C, K, F |
| `setInletPressure(double, String)` | bara, barg, psia, psig |
| `setDegasserPressure(double, String)` | First-stage pressure |
| `setCFUPressure(double, String)` | Second-stage pressure |
| `setCaissonPressure(double, String)` | Third-stage pressure |
| `setDissolvedGasComposition(String[], double[])` | Gas component names and mole fractions |
| `setDissolvedGasComposition(Map<String, Double>)` | Copies the supplied gas composition |
| `setSalinity(double, String)` | NaCl in wt%, ppm or molal. Affects only equilibrium contact |
| `setEquilibriumGasContact(double)` | Select finite gas contact, mol dry gas per mol water |
| `useFixedGasLoading()` | Restore the original fixed gas fraction |
| `setTunedInteractionParameters(boolean)` | `false`: database model; `true`: throws |
| `setLabGWR(double)` | Comparison GWR in Sm3 gas per Sm3 water |
| `setLabGasComposition(Map<String, Double>)` | Copies lab gas mole fractions for comparison |
| `build()` | Builds or explicitly rebuilds the process from current configuration |
| `run()` / `run(UUID)` | Executes the process; builds it if absent |
| `getProcessSystem()` | Exposes the composed process |
| `getDegasserEmissions()` / `getCFUEmissions()` / `getCaissonEmissions()` | Stage calculators |
| `getTotalCO2EmissionRate(String)` / `getTotalMethaneEmissionRate(String)` / `getTotalNMVOCEmissionRate(String)` | Total component mass rates, e.g. kg/hr or tonnes/year |
| `getTotalCO2Equivalents(String)` | CO2 equivalents; built-in factors CH4=28 and nmVOC=2.2 |
| `getEmissionsReport()` / `getMethodComparisonReport()` | Text reports after running |
| `getValidationResults()` / `toMap()` | Comparison metrics / results suitable for JSON serialization |

Changing flow, temperature, pressure, composition, loading mode or salinity
invalidates the train. The next run rebuilds it from the new configuration.
Stage temperatures follow the heater/flash calculations; inlet temperature is
not an independent temperature setpoint for every stage.

## Related documentation

- [Emissions calculator](../measurement_devices.md#emissionscalculator)
- [Offshore emission reporting background](../../../emissions/OFFSHORE_EMISSION_REPORTING.md)
- [Method comparison background](../../../examples/NorwegianEmissionMethods_Comparison.md)
- [H2S distribution guide](../../../thermo/H2S_distribution_guide.md)
