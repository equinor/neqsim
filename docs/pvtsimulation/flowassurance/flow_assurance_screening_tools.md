---
title: "Flow Assurance Screening Tools"
description: "Current API, unit, result, and engineering boundaries for NeqSim cooldown, corrosion, scale, and wax screening utilities."
---

NeqSim provides focused utilities for early flow-assurance screening. They are useful for
comparing cases and exposing margins, but they do not replace a qualified transient model,
water-analysis workflow, corrosion/materials assessment, laboratory programme, or operating
procedure.

## Select the correct tool

| Question | Class | Primary result | Required interpretation |
| --- | --- | --- | --- |
| How quickly can a stagnant line cool? | `PipelineCooldownCalculator` | Temperature profile, threshold time, and lumped time constant | A one-dimensional lumped screen; no axial gradients, multiphase redistribution, or restart hydraulics |
| What is the simplified internal CO2-corrosion rate? | `DeWaardMilliamsCorrosion` | Baseline/corrected rate and screening diagnostics | Not a complete NORSOK M-506 calculation, material qualification, inhibitor-dose design, or remaining-life assessment |
| What are the pH and the CO2-corrosion rate for a CO2, water and salt composition? | `CO2CorrosionAnalyzer` | Aqueous pH from electrolyte CPA and the `DeWaardMilliamsCorrosion` rate | Water, CO2 and NaCl chemistry only; H2S dissociation is not included in the pH; no mass-transfer limit |
| Is a specified water analysis supersaturated? | `ScalePredictionCalculator` | Mineral saturation indices and positive-SI flags | Supersaturation is not precipitation rate, deposited mass, adhesion, or inhibitor dose |
| What wax curve does a characterized fluid produce? | `WaxCurveCalculator` | WAT, raw/enforced wax fractions, and flash diagnostics | Requires a suitable wax-enabled fluid model and calibration; curve correction is not a deposition or restart model |

All five classes are in `neqsim.pvtsimulation.flowassurance`.

## Units and state contract

| Input or result | Unit/meaning |
| --- | --- |
| Cooldown temperatures | Kelvin |
| Cooldown time step / horizon | minutes / hours |
| Pipeline dimensions | metres |
| Overall heat-transfer coefficient | W/(m2 K), referenced to outside diameter |
| Fluid density / heat capacity | kg/m3 / J/(kg K) |
| Corrosion temperature | degrees Celsius |
| CO2 and H2S partial pressure | bar |
| Corrosion rate / linear allowance screen | mm/year / mm |
| Water-ion and total-dissolved-solids inputs | mg/L |
| Scale pressure | bara |
| Wax pressure / temperature range | bara / degrees Celsius |
| Wax fraction | mass fraction of the total flashed system |

Set all inputs before calling `calculate()`. These mutable calculators retain their configured
state and results. Create separate instances for independent cases, or reset every case-defining
input explicitly.

## MCP pipeline cooldown input

Use `runFlowAssurance` with `analysis: pipelineCooldown`. Choose how to supply the fluid properties:

- **Flash a composition.** Supply top-level `components` and absolute pressure
  (`pressure_bara` or unit-bearing `pressure`). Select the EOS with the optional
  top-level `model`. The runner flashes the fluid at the initial temperature and
  uses its density and heat capacity unless you override either property.
- **Use known fluid properties.** Supply both `fluidDensity_kg_m3` (kg/m³) and
  `fluidSpecificHeat_J_kgK` (J/(kg·K)), as finite positive numbers. This route
  does not flash and does not require a composition or pressure. Supplying just
  one override still requires the composition route for the missing property.

Both routes need an initial temperature. The thermal field `initialFluidTemperature_C`
takes precedence over the top-level `temperature_C` or unit-bearing `temperature`.
The example below takes the composition route and supplies all inputs at the top level:

```json
{
  "analysis": "pipelineCooldown",
  "model": "CPA",
  "components": {"methane": 0.82, "ethane": 0.06, "propane": 0.03, "nC10": 0.04, "water": 0.05},
  "temperature_C": 45.0,
  "pressure_bara": 110.0,
  "internalDiameter_m": 0.254,
  "wallThickness_m": 0.0127,
  "insulationThickness_m": 0.05,
  "overallUValue_W_m2K": 20.0,
  "ambientTemperature_C": 4.0,
  "targetTemperature_C": 20.0
}
```

The optional `analysisConfig` object accepts the same thermal fields, but not fluid fields.
Do not repeat a thermal input at both levels or under two aliases. The response names
`overallUValue_Wm2K`, `wallThickness_mm`, and `insulationThickness_mm` are also accepted as
input aliases (millimetres are converted to metres). Unknown fields and physically invalid
thermal numbers are rejected instead of silently substituted with defaults.

An explicit positive overall U is referenced to the outer diameter and bypasses the layer
resistance calculation; thickness still affects outer area and thermal mass. To derive U
from layers, specify insulation thickness and optionally its conductivity, without an
explicit U. The runner lists assumed geometry/ambient values. A supplied
`targetTemperature_C` gives the time to that user-selected temperature if reached; it is
not an automatically calculated hydrate threshold. The five-minute time grid is bounded
to at most 8760 hours and refuses cases whose time constant is shorter than the step.
This is a constant-property lumped screening model, not a qualified no-touch time or
shutdown/restart procedure.

Inspect `data.fluidProperties` for the density and heat capacity actually used. A source
of `input` means both values were supplied; the flashed-fluid source label means at least
one value came from a flash, even if the other was supplied. The
[runner tests](../../../neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowAssuranceRunnerTest.java)
cover composition-derived properties, supplied properties without a flash, and invalid
or duplicate thermal inputs.

## Executable Java 17 screening example

The following program executes cooldown, simplified corrosion, and mineral-scale screens. The
focused regression in
`neqsim-process/src/test/java/neqsim/pvtsimulation/flowassurance/FlowAssuranceDocumentationTest.java`
exercises the same APIs and result bounds.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.pvtsimulation.flowassurance.DeWaardMilliamsCorrosion;
import neqsim.pvtsimulation.flowassurance.PipelineCooldownCalculator;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;

public final class FlowAssuranceScreeningQuickStart {
  private static final Logger logger =
      LogManager.getLogger(FlowAssuranceScreeningQuickStart.class);

  private FlowAssuranceScreeningQuickStart() {}

  public static void main(String[] args) {
    PipelineCooldownCalculator cooldown = new PipelineCooldownCalculator();
    cooldown.setInternalDiameter(0.254);
    cooldown.setWallThickness(0.0127);
    cooldown.setInsulationThickness(0.050);
    cooldown.setInitialFluidTemperature(273.15 + 80.0);
    cooldown.setAmbientTemperature(273.15 + 4.0);
    cooldown.setFluidDensity(750.0);
    cooldown.setFluidSpecificHeat(2200.0);
    cooldown.setOverallUValue(3.0);
    cooldown.setTimeStepMinutes(5.0);
    cooldown.setTotalTimeHours(48.0);
    cooldown.calculate();

    double timeConstantHours = cooldown.getTimeConstantHours();
    double temperatureAt12HoursK = cooldown.getTemperatureAtTime(12.0);
    double timeTo20CHours = cooldown.getTimeToReachTemperature(273.15 + 20.0);

    DeWaardMilliamsCorrosion corrosion = new DeWaardMilliamsCorrosion();
    corrosion.setTemperatureCelsius(60.0);
    corrosion.setCO2PartialPressure(2.0);
    corrosion.setPH(4.5);
    corrosion.setFlowVelocity(2.0);
    corrosion.setInhibitorEfficiency(0.80);
    double corrosionRateMmPerYear = corrosion.calculateCorrosionRate();

    ScalePredictionCalculator scale = new ScalePredictionCalculator();
    scale.setTemperatureCelsius(80.0);
    scale.setPressureBara(100.0);
    scale.setCalciumConcentration(1000.0);
    scale.setBicarbonateConcentration(500.0);
    scale.setBariumConcentration(50.0);
    scale.setSulphateConcentration(200.0);
    scale.setTotalDissolvedSolids(50000.0);
    scale.setCO2PartialPressure(2.0);
    scale.enableAutoPH();
    scale.calculate();

    double calciteSI = scale.getCaCO3SaturationIndex();
    double bariteSI = scale.getBaSO4SaturationIndex();
    if (!Double.isFinite(timeConstantHours)
        || temperatureAt12HoursK >= 273.15 + 80.0
        || temperatureAt12HoursK <= 273.15 + 4.0
        || !Double.isFinite(corrosionRateMmPerYear)
        || corrosionRateMmPerYear < 0.0
        || !Double.isFinite(calciteSI)
        || !Double.isFinite(bariteSI)) {
      throw new IllegalStateException("Flow-assurance screening result is invalid");
    }

    logger.info(
        "Cooldown tau {} h, time to 20 C {} h, corrosion {} mm/year, calcite SI {}, barite SI {}",
        timeConstantHours,
        timeTo20CHours,
        corrosionRateMmPerYear,
        calciteSI,
        bariteSI);
    logger.debug("Cooldown result: {}", cooldown.toJson());
    logger.debug("Scale result: {}", scale.toJson());
  }
}
```

`getTimeToReachTemperature(...)` returns `-1.0` if the threshold is not reached within the
configured horizon. Treat that as “not reached in this simulation,” not as infinite no-touch
time. The time-step result comes from explicit Euler integration; repeat important cases with a
smaller step and check that the decision-relevant threshold time is stable.

## Pipeline cooldown

The model treats the fluid, steel wall, and insulation as a combined thermal mass per unit
length. With an outside-diameter-referenced overall coefficient, its governing screen is:

$$\frac{dT}{dt}=-\frac{U A_o(T-T_a)}{\sum_i m_i C_{p,i}}$$

and the corresponding lumped time constant is:

$$\tau=\frac{\sum_i m_i C_{p,i}}{U A_o}$$

Use either `setOverallUValue(...)` or `useLayerCalculation()`. The layer route uses the configured
steel, insulation, coating, and external-convection properties. It does not resolve axial thermal
gradients, phase redistribution, soil/seabed transients, natural convection, or changing fluid
properties during cooldown.

Preserve the time and temperature arrays from `getTimeHours()` and `getFluidTemperature()` when a
downstream study needs the profile. `toJson()` is a serializable result handoff, but the calculator
itself does not own asset identity, input provenance, or approval state; store those alongside the
JSON in the study record.

## Simplified CO2-corrosion screen

The implemented baseline is:

$$\log_{10}(V_{cor})=5.8-\frac{1710}{T+273.15}+0.67\log_{10}(p_{CO_2})$$

where `T` is in degrees Celsius, `pCO2` is in bar, and `Vcor` is returned in mm/year. The corrected
screen multiplies empirical pH, scale, glycol, flow, and inhibitor-efficiency factors and can add
an elemental-sulfur contribution.

The scale factor stands for the protective iron carbonate film in hot water (de Waard, Lotz and
Milliams 1991):

$$\log_{10}(F_{scale})=\frac{2400}{T+273.15}-0.6\log_{10}(p_{CO_2})-6.7,\qquad F_{scale}\le 1$$

It is 1 up to the scaling temperature, 76 °C at 2 bar CO2. Above it the film slows the corrosion down,
so the corrected rate has its maximum there. Releases up to 3.32.0 have no film factor below pH 5, and
their rate keeps rising with temperature.

Range of use, compared with NORSOK M-506 Rev. 2 at 2 bar CO2 and 3 m/s (22 Pa wall shear stress):

| Temperature | pH 4: this class | pH 4: M-506 | pH 5: this class | pH 5: M-506 |
| --- | --- | --- | --- | --- |
| 40 °C | 6.3 mm/yr | 16.1 mm/yr | 3.0 mm/yr | 11.0 mm/yr |
| 60 °C | 13.7 | 18.6 | 6.5 | 11.3 |
| 80 °C | 22.4 | 19.1 | 10.7 | 9.4 |
| 100 °C | 17.9 | 12.5 | 8.6 | 3.3 |
| 120 °C | 14.7 | 12.7 | 7.0 | 2.3 |
| 140 °C | 12.3 | 8.0 | 5.9 | 1.0 |

The class agrees with M-506 within a factor of two from 60 °C at pH 4. It is too low in cold water, and
high at pH 5 above 80 °C. Use `NorsokM506Rev2` or `NorsokM506CorrosionRate.assessRev2()` above 80 °C and
below 60 °C.

Important ownership boundaries:

- `setTotalPressure(...)` and `setPipeDiameter(...)` are retained in the object and JSON report,
  but the current corrosion-rate calculation does not use them. Supply CO2 partial pressure
  directly and use `setFlowVelocity(...)` for the implemented flow factor.
- `setInhibitorEfficiency(...)` supplies an assumed fractional efficiency. The class does not
  calculate inhibitor dose, availability, partitioning, compatibility, or persistence.
- `estimateCorrosionAllowance(years)` is only rate times duration. It is not a remaining-life or
  corrosion-allowance design procedure.
- The class has no iron carbonate saturation index, because that needs the dissolved iron in the water.
  `getFeCO3SaturationIndex()` is deprecated and returns NaN. Use `ScalePredictionCalculator` with the
  iron concentration.
- `isSourService()` is a simple H2S-partial-pressure flag. Apply the controlled project edition of
  the applicable materials standard and its complete environmental limits separately.

Use the fuller [NORSOK M-506 calculation guide](../../process/corrosion/norsok_m506_corrosion_rate.md)
and [NORSOK M-001 material-selection guide](../../process/corrosion/norsok_m001_material_selection.md)
when those workflows apply. Neither guide removes the need for accountable materials and
integrity review.

### Corrosion rate with a calculated pH

`CO2CorrosionAnalyzer` calculates the phase split and the pH with electrolyte CPA and gives them to
`DeWaardMilliamsCorrosion`. The pH is $-\log_{10}$ of the H3O+ activity on the molality scale.

- At 25 C and 100 bara with 2 mol% CO2 and 20 mol% water in methane, the pH is 3.85 and the corrected
  rate 2.96 mm/yr. Before the molality scale was used, the same case gave 4.73 and 1.55 mm/yr.
- Each result is checked: the aqueous phase must be electrically neutral, and CO2 and water must have
  the same fugacity in all phases. If no consistent state is found, `getAqueousPH()` is NaN and the rate
  uses the CO2-water correlation pH = 3.71 + 0.00417 T - 0.5 log10(pCO2), with T in Celsius and pCO2 in bar.
- `getNorsokM506CorrosionRate()` gives the NORSOK M-506 Rev. 2 rate for the same pH, CO2 pressure, inhibitor
  and glycol, and the JSON report has it in `norsokM506`. The wall shear stress is that of water that fills
  the pipe at the flow velocity. The PVT analyzer and process assessment share the same correlation and range checks.
  Use `getNorsokM506Assessment()` for the PVT `M506Evaluation` before applying glycol and inhibitor factors.
  `norsokM506.warnings` lists inputs outside the range of the standard.
- Read `getWarnings()`. It reports the correlation fallback, H2S in the feed, hot gas in which only a
  concentrated brine could exist, and a difference of more than a factor of two between the two rates.

## Mineral-scale saturation screen

The calculator reports:

$$SI=\log_{10}\left(\frac{IAP}{K_{sp}}\right)$$

A positive SI is a supersaturation flag in this calculator. `getScaleRisks()` and
`hasScalingRisk()` use the same `SI > 0` boundary; the JSON labels values above `0.5` as high and
positive values up to `0.5` as moderate. These labels are screen presentation, not a kinetic or
operability acceptance criterion.

Record the original water-analysis units and sampling conditions. With positive bicarbonate and
CO₂ partial pressure, `enableAutoPH()` uses the [Plummer and Busenberg (1982)](https://doi.org/10.1016/0016-7037(82)90056-4)
CO₂ solubility and first dissociation constants. Supply CO₂ partial pressure in bar. The screen
converts it to atmospheres and approximates bicarbonate mol/L as mol/kg of water. For example,
at 60 °C, 1 bar CO₂ and 1000 mg/L bicarbonate, the estimate is pH 6.295.
`WaterCompatibilityScreener` uses this estimate at each mixing ratio.

This dilute-water approximation omits salting out and gas fugacity corrections. Use `setPH()`
on the scale calculator for a measured or independently calculated aqueous-phase pH. For high salinity, mixed waters, coupled precipitation, or chemical
treatment, continue with [mineral-scale formation](../mineral_scale_formation.md),
[scale-prediction API details](../scale_prediction_api.md), and
[chemical-treatment validation](../mineral_scale_chemical_treatment_validation.md).

## Wax curve API

`WaxCurveCalculator` accepts one `SystemInterface`; pressure is configured separately. Temperature
range inputs and WAT results are in degrees Celsius, not Kelvin:

```java
WaxCurveCalculator waxCurve = new WaxCurveCalculator(waxFluid);
waxCurve.setPressure(50.0);
waxCurve.setTemperatureRange(-10.0, 60.0, 1.0);
waxCurve.calculate();

double watC = waxCurve.getWaxAppearanceTemperatureC();
double[] temperaturesC = waxCurve.getTemperaturesC();
double[] rawWaxFractions = waxCurve.getRawWaxFractions();
double[] enforcedWaxFractions = waxCurve.getWaxWeightFractions();
int corrections = waxCurve.getMonotonicityCorrections();
int failedFlashes = waxCurve.getFailCount();
```

This fragment assumes that `waxFluid` is already characterized with a suitable wax model. The
calculator scans from high to low temperature. When monotonicity enforcement is enabled, it
replaces decreases in wax mass fraction with the preceding maximum and reports the number of
corrections. A failed flash remains a missing point. Inspect `getSuccessCount()`, `getFailCount()`,
raw values, and corrected values before accepting a curve. `getOnsetStatus()` distinguishes a
bracketed onset, wax at the warm boundary, no wax on the sampled grid, and a failed onset search.
The grid WAT is unavailable in the last three cases. `calculateWAT()` runs the separate built-in WAT
operation and returns degrees Celsius.

See [wax characterization](../../thermo/characterization/wax_characterization.md) for fluid setup,
calibration, and interpretation. Neither the WAT nor wax-fraction curve predicts deposition rate,
gel strength, restart pressure, pigging interval, or chemical performance.

## Related documentation

- [Flow-assurance landing page](README.md)
- [Integrated flow-assurance overview](../flow_assurance_overview.md)
- [De Boer asphaltene screening](asphaltene_deboer_screening.md)
- [Erosion prediction](erosion_prediction.md)
- [Emulsion viscosity](emulsion_viscosity_calculator.md)
- [Hydrate models](../../thermo/hydrate_models.md)

