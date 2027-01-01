---
title: PVT Laboratory-Test Simulations
description: Current NeqSim APIs, units, and an executable constant-mass-expansion example
---

NeqSim can reproduce common pressure-volume-temperature (PVT) laboratory experiments with
an equation-of-state fluid. Use measured composition and characterized heavy fractions as
the starting point, then compare simulated and measured values at the same temperature and
pressure schedule.

## Units and naming

The simulation classes do not all use the same setter signatures. Apply these conventions
explicitly:

| Quantity | Convention |
| --- | --- |
| EOS constructor temperature | K |
| EOS constructor pressure | bara |
| `addTBPfraction` and `addPlusFraction` molar mass | kg/mol |
| TBP/plus-fraction density | Specific gravity (numerically g/cm³); kg/m³ inputs are auto-detected and converted |
| `BasePVTsimulation.setTemperature(value, unit)` | Use `"C"` or `"K"` explicitly |
| Pressure arrays | bara |
| `SeparatorTest.setSeparatorConditions` temperature array | K |
| `ViscositySim.setTemperaturesAndPressures` temperature array | K |
| `ViscositySim` viscosity outputs | Pa·s; multiply by 1000 for cP |
| `ConstantMassExpansion.getOilDensity()` | Oil-phase density in kg/m³; NaN if no oil phase exists |
| `ConstantMassExpansion.getOilViscosity()` | Oil-phase dynamic viscosity in Pa·s; NaN if no oil phase exists |

For CCE oil-property comparisons, use `getOilDensity()` and `getOilViscosity()`.
Both select the named oil phase above and below the bubble point, preserve the
constant-composition path, and share the pressure-array index. The legacy
`getDensity()` reports phase-zero density, which is normally gas density in a
gas-oil state. The legacy `getViscosity()` reports single-phase viscosity and NaN
in multiphase states. Their existing behavior is preserved. The named oil
accessors reuse the physical-property initialization already performed at each
pressure and require no additional flash calculations. Regression evidence:
[`ConstantMassExpansionOilPropertiesTest`](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/ConstantMassExpansionOilPropertiesTest.java).

`addTBPfraction` and `addPlusFraction` preserve `+` in a pseudo-component label when
they append the internal `_PC` suffix, for example `C20+_PC`. However, the default Pedersen
plus-fraction characterization parses a terminal carbon number from that label. Use a numeric
label such as `C20`, not `C20+`, before calling `characterisePlusFraction()`.

## Supported experiments

| Experiment | Class | Main results |
| --- | --- | --- |
| Constant mass expansion (CCE/CME) | `ConstantMassExpansion` | Relative volume, liquid volume as percent of saturation volume, gas Z-factor, Y-function |
| Constant volume depletion (CVD) | `ConstantVolumeDepletion` | Saturation pressure, relative volume, liquid volume as percent of saturation volume, cumulative mole-percent depletion |
| Differential liberation (DL) | `DifferentialLiberation` | Saturation pressure, Bo, Bg, Rs, oil density, gas Z-factor |
| Legacy separator test | `SeparatorTest` | Per-stage GOR, oil formation-volume factor and gas gravity; stock-tank oil density, API gravity and gas gravity |
| Solution GOR at chosen pressures | `GOR` | Gas dissolved in the oil and oil formation-volume factor at each point, one-step flash to the stock tank |
| Swelling test | `SwellingTest` | Pressure and relative-oil-volume arrays |
| Pressure/temperature viscosity grid | `ViscositySim` | Gas, oil, and aqueous viscosity arrays in Pa·s |

`SwellingTest` does not calculate minimum miscibility pressure (MMP). Determine MMP with a
dedicated slim-tube or multi-contact workflow; do not infer it from the swelling-factor
curve alone.

## Repeated saturation-temperature tuning

`SaturationTemperature` defaults to a descending 30–1200 K search on a 10 K grid.
This selects the uppermost resolved two-phase-to-single-phase crossing, including
retrograde and disconnected phase regions, independently of the initial temperature.
The result is refined to a bracket width of 1e-5 K. Regions narrower than the coarse
grid can be missed; this is not a complete phase-envelope calculation.

For repeated dew-point fitting, explicitly supply bounds that contain the desired
upper boundary throughout the pressure and composition range being fitted:

```java
SaturationTemperature simulation = new SaturationTemperature(fluid);
simulation.setTemperatureSearchBounds(260.0, 320.0); // K; establish these for your fluid
simulation.run();
double saturationTemperatureK = simulation.getSaturationTemperature();
```

This scans the same 10 K grid inside the supplied interval, including both endpoints,
and refines its uppermost crossing with full multiphase TP flashes. It re-evaluates the
current fluid on every call, so composition and pressure changes do not reuse stale
phase classifications. The bounds remain fixed between calls. The 24-component
UMR-PRU regression for issue #3795 covers heavy-component factors from 0.5 to 1.5
at 52.1 bara and limits each bounded call to 30 flashes.

If the upper endpoint is multiphase or the interval has no resolved crossing, the
calculation falls back to the global search. If that search finds no boundary, the
legacy result is 1200 K; it must not be interpreted as a converged saturation point.
The caller's multiphase-check setting is restored even when a flash throws.

**Bounds are a caller-supplied physical constraint, not an automatic global guarantee.**
A local crossing and a single-phase upper endpoint cannot rule out a separate
two-phase region above the bounds. Establish a suitable interval using global scans
or phase-envelope calculations across the tuning range. Use
`clearTemperatureSearchBounds()` to return to the global search when the interval
is no longer justified. Existing callers retain the global behavior; they must opt in
to bounded searching to obtain the reduced flash count.

## Executable constant-mass-expansion example

This complete Java example uses SI molar masses for every characterized fraction. The
pressure schedule and returned arrays share the same index.

<!-- pvt-lab-example: constant-mass-expansion -->
```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class ConstantMassExpansionExample {
  private static final Logger logger =
      LogManager.getLogger(ConstantMassExpansionExample.class);

  private ConstantMassExpansionExample() {}

  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(370.65, 350.0);
    fluid.addComponent("nitrogen", 0.39);
    fluid.addComponent("CO2", 0.30);
    fluid.addComponent("methane", 40.20);
    fluid.addComponent("ethane", 7.61);
    fluid.addComponent("propane", 7.95);
    fluid.addComponent("i-butane", 1.19);
    fluid.addComponent("n-butane", 4.08);
    fluid.addComponent("i-pentane", 1.39);
    fluid.addComponent("n-pentane", 2.15);
    fluid.addComponent("n-hexane", 2.79);
    fluid.addTBPfraction("C7", 4.28, 95.0 / 1000.0, 0.729);
    fluid.addTBPfraction("C8", 4.31, 106.0 / 1000.0, 0.749);
    fluid.addTBPfraction("C9", 3.08, 121.0 / 1000.0, 0.770);
    fluid.addTBPfraction("C10", 2.47, 135.0 / 1000.0, 0.786);
    fluid.addTBPfraction("C11", 1.91, 148.0 / 1000.0, 0.792);
    fluid.addTBPfraction("C12", 1.69, 161.0 / 1000.0, 0.804);
    fluid.addTBPfraction("C13", 1.59, 175.0 / 1000.0, 0.819);
    fluid.addTBPfraction("C14", 1.22, 196.0 / 1000.0, 0.833);
    fluid.addTBPfraction("C15", 1.25, 206.0 / 1000.0, 0.836);
    fluid.addTBPfraction("C16", 1.00, 225.0 / 1000.0, 0.843);
    fluid.addTBPfraction("C17", 0.99, 236.0 / 1000.0, 0.840);
    fluid.addTBPfraction("C18", 0.92, 245.0 / 1000.0, 0.846);
    fluid.addTBPfraction("C19", 0.60, 265.0 / 1000.0, 0.857);
    fluid.addPlusFraction("C20", 6.64, 453.0 / 1000.0, 0.918);
    fluid.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(12);
    fluid.getCharacterization().characterisePlusFraction();
    fluid.setMixingRule("classic");

    double[] pressuresBara = {
      351.4, 323.2, 301.5, 275.9, 250.1, 226.1, 205.9, 197.3,
      189.3, 183.3, 165.0, 131.2, 108.3, 85.3, 55.6
    };

    ConstantMassExpansion cce = new ConstantMassExpansion(fluid);
    cce.setTemperature(97.5, "C");
    cce.setPressures(pressuresBara);
    cce.runCalc();

    double[] relativeVolume = cce.getRelativeVolume();
    double[] liquidRelativeVolume = cce.getLiquidRelativeVolume();
    double[] gasZ = cce.getZgas();
    double[] yFunction = cce.getYfactor();

    if (relativeVolume.length != pressuresBara.length
        || liquidRelativeVolume.length != pressuresBara.length
        || gasZ.length != pressuresBara.length
        || yFunction.length != pressuresBara.length
        || !Double.isFinite(relativeVolume[0])
        || !Double.isFinite(liquidRelativeVolume[12])
        || !Double.isFinite(gasZ[12])
        || !Double.isFinite(yFunction[12])
        || !Double.isFinite(cce.getSaturationPressure())
        || cce.getSaturationPressure() <= 0.0) {
      throw new IllegalStateException("Constant-mass-expansion result is invalid");
    }

    for (int i = 0; i < pressuresBara.length; i++) {
      logger.info("{} bara: Vrel={}, Vliq={} %, Zgas={}, Y={}", pressuresBara[i],
          relativeVolume[i], liquidRelativeVolume[i], gasZ[i], yFunction[i]);
    }
    logger.info("Saturation pressure: {} bara", cce.getSaturationPressure());
  }
}
```

The focused documentation regression compiles and executes this exact marked Java 17
fence, while its retained numerical regression checks representative values and array
lengths. Treat calculated values as model results, not laboratory measurements.

## Current API map

### Constant volume depletion

Configure `ConstantVolumeDepletion` with `setTemperature`, `setPressures`, and `runCalc`.
Read `getSaturationPressure`, `getRelativeVolume`, `getLiquidRelativeVolume`,
`getCummulativeMolePercDepleted`, `getZmix`, and `getZgas`. The spelling
`getCummulativeMolePercDepleted` is the current compatibility API.
`getLiquidRelativeVolume` returns percent of saturation volume, not a unitless fraction.

For a custom depletion loop, keep the material balance on an explicit mole basis. Suppose a
100 mol cell contains 75 mol after gas withdrawal. Passing the remaining component amounts to
`setMolarComposition` sets their proportions and leaves the fluid at 100 mol. Set the total
to 75 mol with `setTotalNumberOfMoles` before the flash. The resulting phase amounts and
volumes already represent the 75 mol cell. If the calculation uses a separate 1 mol sample,
multiply its phase amounts and volumes by 75 once to recover the cell values.

The legacy `setTemperaturesAndPressures(temperaturesK, pressuresBara)` also sets the
pressure schedule used by `runCalc`, replacing any earlier schedule. `runCalc` remains
isothermal: use `setTemperature` for its common temperature; the temperature array
is used by `runTuning`. Regression evidence:
[`ConstantVolumeDepletionTest`](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/ConstantVolumeDepletionTest.java).

`calculateGasDensityQC()` evaluates $\rho_g = P M_g / (Z R T)$ with the gas molar mass recorded at
each depletion step and the test temperature converted to kelvin from the unit passed to
`setTemperature`. Before equinor/neqsim#5209 it used phase 0 of the final cell state for every
step and the raw temperature value, so a temperature set in °C gave densities several times
too high.

### CCE temperature and compressibility

Use `setTemperature(90.0, "C")` and `setPressures(pressuresBara)`, or pass the same
363.15 K once per pressure to `setTemperaturesAndPressures`. Both routes set the cell
temperature before the saturation search and pressure sweep, regardless of the feed
temperature. Run separate expansions for different temperatures. Each needs its own
saturation volume. Empty, mismatched or mixed-temperature arrays are rejected.

For a single phase, `getIsoThermalCompressibility()` and the saturation result use the
same volume basis as relative volume. At fixed temperature and composition the Peneloux
shift is independent of pressure, so the translated compressibility in 1/bar equals
the EOS compressibility times the ratio of EOS to translated volume. A central
difference of log density versus pressure checks this independently. Multiphase rows
return NaN. See [the CCE regressions](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/ConstantMassExpansionTest.java).

After initializing physical properties, use `phase.getCorrectedIsothermalCompressibility()`
for this translated value. The original `phase.getIsothermalCompressibility()` remains
on the EOS basis for thermodynamic derivatives. The two agree with volume translation off.
The conversion assumes a pressure-independent shift and does not differentiate arbitrary
density correlations.

### When there is no saturation point

`SaturationPressure`, `ConstantMassExpansion`, `ConstantVolumeDepletion` and
`DifferentialLiberation` use the same search between 1 and 1000 bara: TP flashes on a 10 bar
grid, extra points between 1 and 11 bara, and bisection to 1e-5 bar. Call
`isSaturationPointFound()` before you use the result. `getSaturationPointType()` returns
`BUBBLE_POINT`, `DEW_POINT`, `OTHER` (for example a boundary with a water phase) or `NOT_FOUND`.

| Class | Result without a saturation point |
| --- | --- |
| `SaturationPressure`, `SaturationTemperature` | The upper search limit, 1000 bara or 1200 K. It keeps parameter fitting defined and is not a saturation point |
| `ConstantMassExpansion` | Saturation pressure, relative volumes and Y-factor are NaN. Density, Z, Bg, viscosity and compressibility are valid |
| `ConstantVolumeDepletion` | Saturation pressure and relative volume are NaN. `runCalc` throws when the fluid splits into phases at a requested pressure |
| `DifferentialLiberation` | Saturation pressure and relative volume are NaN for an oil with a bubble point below 1 bara. A gas is refused |

`DifferentialLiberation.runCalc` also refuses a fluid with a dew point, because Bo and Rs
relative to the condensate have no meaning. Use `ConstantVolumeDepletion` for a gas condensate.

A two-phase region narrower than 10 bar can be missed above 11 bara, mainly close to the
cricondentherm. `SaturationPressure` returns the uppermost boundary. The experiments return the
upper end of the first two-phase region above 1 bara, which needs fewer flashes. The two differ only
for fluids with separate two-phase regions. Regression evidence: `SaturationPointSearchTest`.

### Saturation state in CCE and DL

`ConstantMassExpansion` and `DifferentialLiberation` locate the saturation pressure by
bisection and then evaluate the saturated cell at the single-phase side of the final bracket.
The saturation volume is the volume of the whole cell (`getCorrectedVolume()`, summed over all
phases), never the volume of one phase picked by index. Near the phase boundary the last
bisection midpoint can hold a trace incipient phase (vapour fraction about 1e-8) stored as
phase 0; reading that phase gave a saturation volume of 7e-10 m³ and relative volumes of
order 1e5 before equinor/neqsim#5209. The CCE saturation compressibility is likewise that of
the single-phase saturated fluid. DL reads the oil phase by type and liberates the gas phase
by type. The same rule holds at any temperature, including states where the bracket midpoint
is genuinely two-phase. Regression evidence: `DifferentialLiberationTest`
(`testTracePhaseAtSaturationDoesNotDefineSaturationVolume`) and `ConstantMassExpansionTest`
(`testSaturationStateIsSinglePhase`).

### Volume conventions (volume shift, gas gravity, standard volumes)

When the fluid uses Peneloux volume correction (`useVolumeCorrection(true)`, the default for
EoS phases), every volume reported by `ConstantMassExpansion` and `DifferentialLiberation` is
the corrected volume, as in Pedersen et al. (2015), *Phase Behavior of Petroleum Reservoir
Fluids*, Sec. 3.1:

| Result | Definition |
| --- | --- |
| CCE `getRelativeVolume()`, `getLiquidRelativeVolume()`, `getYfactor()` | From `getCorrectedVolume()` of the cell and of the saturated fluid |
| CCE and DL `getZgas()`, CCE `getZsaturation()` | `getZvolcorr()` = P M / (ρ R T) with the corrected density |
| DL `getBg()` | Corrected reservoir gas volume divided by its standard volume |
| DL `getRelGasGravity()`, `SeparatorTest.getGasGravity()` | M_gas / M_air with M_air = 28.96546 g/mol |
| DL `getGasStandardVolume()`, `getRs()` | Liberated gas at 288.15 K and 1.01325 bara with Z = 1; liquid that would drop out at standard conditions is counted as equivalent gas (Pedersen Eq. 3.7) |

The Z = 1 standard-gas convention is the laboratory default. Call
`setUseIdealGasStandardVolume(false)` on `DifferentialLiberation` to evaluate each liberated
gas as a single gas phase at standard conditions with its real (corrected) Z instead; this
gives smaller standard volumes and Rs, typically by less than 1 %.

In NeqSim 3.29.0 and earlier the gas gravity was divided by 28.0 g/mol (3.4 % high), DL Z and Bg and the
CCE relative volume used the uncorrected EoS volume, and DL Rs mixed the two standard-gas
conventions (equinor/neqsim#5195). Regression evidence:
[`PvtVolumeConventionsTest`](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/PvtVolumeConventionsTest.java).

`RegressionParameter.VOLUME_SHIFT_C7PLUS` multiplies the effective Peneloux shift of every
plus and TBP fraction, whether it comes from the default Rackett correlation, a dimensionless
shift constant or an E300 `SSHIFT`. It changes liquid densities only when the fluid uses
volume correction.

### Differential liberation

Configure `DifferentialLiberation` with `setTemperature`, `setPressures`, and `runCalc`.
Read `getSaturationPressure`, `getBo`, `getBg`, `getRs`, `getOilDensity`, `getZgas`, and
`getRelGasGravity`. Result arrays align with the pressure schedule. Standard-volume and gas
gravity conventions are listed above.

### Separator tests

The legacy `SeparatorTest` accepts all stages in one call:
`setSeparatorConditions(temperaturesK, pressuresBara)`. After `runCalc`, read the per-stage
arrays from `getGOR`, `getBofactor` and `getGasGravity` (NaN for a stage without gas), and
the stock-tank results from `getStockTankOilDensity()` (kg/m³, volume-corrected),
`getStockTankOilAPIGravity()` and `getStockTankGasGravity()` (NaN when no gas is released at
standard conditions). The stock-tank flash equilibrates the liquid carried from the final
separator stage at 288.15 K and 1.01325 bara.

For gas–oil separations, each stage GOR divides that stage's gas volume at 288.15 K,
1.01325 bara and Z = 1 by the final stock-tank oil volume. This matches the stream
`Sm3/sec` convention. `getGOR()` does not include the gas released in the stock tank:
`getStockTankGOR()` returns that gas and `getTotalGOR()` the sum of all stages and the tank. Bo divides the stage oil volume by that same stock-tank oil volume.
A liquid-only stage has zero GOR and still has a Bo. Both oil volumes use mass divided
by density at their own conditions, including the configured volume translation.

**Migration from 3.31.0.** The earlier calculation used raw EOS oil volumes and real-gas
volumes at standard conditions. Recheck fitted GOR and Bo targets, including sequential
MCP `separatorTest` results. Disabling volume correction removes the oil shift while
retaining the standard gas convention. See the [four-stage PR regression](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/SeparatorTestTest.java).

For named stages, reservoir-condition handling,
stock-tank results, and cumulative GOR, prefer `MultiStageSeparatorTest`; see the
[PVT simulation overview](README.md).

Each `MultiStageSeparatorTest` stage row (`getOilDensity()`, `getOilMW()`,
`getOilViscosity()`) describes the liquid flashed at that stage's pressure and temperature:
the properties are read from the flashed, initialised stage phase before it is carried to the
next stage. Before equinor/neqsim#5208 the oil density was read from the carried copy before
its physical properties were re-initialised, so every row reported the previous stage's oil
density (the first row reported the reservoir oil). Regression evidence:
`MultiStageSeparatorTestTest.testStageOilPropertiesMatchIndependentFlash`, which compares
each row with an independent sequential flash.

### Solution GOR at chosen pressures

`GOR` calculates each point on its own. It flashes the fluid at the point, takes the oil phase
alone to 288.15 K and 1.01325 bara in one step, and divides by the stock-tank oil that is left:

- `getGOR()` is the gas given off in that step. Free gas at the point is not included. GOR is
  constant above the bubble point and falls with falling pressure below it.
- `getBofactor()` is the oil volume at the point divided by the same stock-tank oil volume.

Both are NaN for a point without oil, such as a dry gas, and the PVT report then shows `-`.
Gas and oil volumes follow the same conventions as `SeparatorTest`. The fluid is not changed.

```java
GOR simulation = new GOR(oil);
simulation.setTemperaturesAndPressures(new double[] {363.15, 363.15}, new double[] {200.0, 50.0});
simulation.runCalc();
double[] solutionGor = simulation.getGOR(); // Sm3/m3
double[] oilVolumeFactor = simulation.getBofactor(); // m3/m3
```

This is a flash GOR. `DifferentialLiberation` removes the gas at each pressure and gives another
Rs and Bo for the same oil. Use `SeparatorTest` when the oil passes separators before the tank.

**Migration from 3.32.0.** `getGOR()` was the free gas at the point, which is zero above the bubble
point and rises when the pressure falls, and Bo was zero without free gas. Do not compare the
two. Evidence: [`GORTest`](../../neqsim-process/src/test/java/neqsim/pvtsimulation/simulation/GORTest.java).

### Swelling tests

Set the injection fluid with `setInjectionGas`, supply cumulative injected-gas mole
percentages with `setCummulativeMolePercentGasInjected`, and call `runCalc`. Read the
pressure and relative-oil-volume arrays from `getPressures` and `getRelativeOilVolume`.

The percentages are relative to the **original oil moles**: an addition of 20 mol%
means 0.2 mol of injection fluid per initial mole of oil, not 20% of the final
mixture. Supply a nonempty, finite, nonnegative, nondecreasing schedule. Repeated
amounts repeat a stage without adding gas; the first amount may be nonzero.

Set the experiment temperature with `setTemperature(value, "C")` or
`setTemperature(value, "K")`; the one-argument setter always uses K, including after
an earlier Celsius setting. Explicit nonfinite or nonpositive absolute temperatures
are rejected by `runCalc`; an explicit NaN is not treated as an omitted setting.
If no temperature is set, the constructor oil's temperature is used. The unmodified reference oil and
every swollen mixture are evaluated at that same temperature. At zero addition
the swelling factor is exactly one. Previously, the reference could use the
construction temperature while later stages used another temperature, and the
unit supplied to the two-argument setter was ignored.

The ratio uses density-corrected volumes, including configured volume translation.
Previously, the uncorrected cubic-EOS volume was used even when liquid-density
volume shifts were enabled.

Each run starts from the oil snapshot captured by the constructor. To use a
different initial oil or EOS parameter set, construct a new `SwellingTest` after
configuring that fluid. The original oil and injection-gas template remain
unchanged; `getThermoSystem` returns the final swollen mixture. Rerunning the same
experiment does not inject the gas twice.

This API follows **bubble points only**. It does not follow swelling through a
critical transition onto a dew branch, calculate MMP, or generate the full CCE
dropout curve at each addition. Failed bubble-point solves throw
`IllegalStateException` with the failing stage and original cause; result arrays
remain NaN unless every stage succeeds. Do not interpret a failed solve as a
physical swelling factor. Follow the remaining EOR work in
[the qualification matrix](pedersen_method_qualification.md).

`SwellingTestTest` checks temperature units, cumulative component/mass balances,
new injection components under SRK and PR, input preservation, repeat runs and
explicit failures. Its binary SRK numerical benchmark is independently generated
by `devtools/generate_srk_swelling_reference.py`; it is not experimental oil data.

### Viscosity grids

`ViscositySim.setTemperaturesAndPressures(temperaturesK, pressuresBara)` defines paired
states. After `runCalc`, use `getGasViscosity`, `getOilViscosity`, and
`getAqueousViscosity`. These arrays are in Pa·s.

For compatibility, these numerical arrays contain zero where the corresponding
phase is absent. Use `getGasPhaseAvailable`, `getOilPhaseAvailable` and
`getAqueousPhaseAvailable` to distinguish absence from a computed value at each
paired state. The Boolean arrays are captured from the actual flash within
`runCalc`; a viscosity value alone does not establish phase presence. The
[PVT study adapter and report](pvt_fluid_study_report.md) retain these masks in
the canonical dataset and encode absent-phase viscosities as JSON `null`.

### Fit oil viscosity or density to laboratory data

`runTuning()` in `ViscositySim`, `DensitySim` and `ViscosityWaxOilSim` fits one parameter of the
oil to the data and leaves the tuned model in the fluid. Give one row with one value for each
temperature and pressure, in Pa·s or kg/m³:

```java
ViscositySim sim = new ViscositySim(fluid);
sim.setTemperaturesAndPressures(temperaturesK, pressuresBara);
sim.setExperimentalData(new double[][] {measuredOilViscosity});
sim.runTuning();

PvtTuningResult result = sim.getTuningResult();
double before = result.deviationBefore(); // root mean square relative deviation, as a fraction
double after = result.deviationAfter();
```

| Class | Fitted parameter | What else changes |
|---|---|---|
| `ViscositySim`, `ViscosityWaxOilSim` with a PFCT model (the default) | Third CSP correction factor, which scales the exponent of the molar mass ratio | Nothing |
| The same classes with the LBC model | One multiplier for the five LBC coefficients | Nothing |
| `DensitySim` | One volume shift added to all hydrocarbons, as a fraction of their covolume | The gas density a little. The phase equilibrium stays the same |

Check these points before the tuned model is used:

- Read `deviationAfter()`, `isImproved()` and `atBound()`. One parameter moves the level of the
  curve. It cannot correct a wrong trend with pressure or temperature.
- `runTuning()` stops with an exception when the data do not fit the points, when a point has no
  oil phase, or when the viscosity model has no parameter to fit, such as friction theory.
- The default viscosity model uses a fixed heavy-oil formula for heavy or cold oil. Select `PFCT`
  or `LBC` with `setViscosityModel` for such an oil.
- `setMixingRule(...)` and `setViscosityModel(...)` after the tuning reset the viscosity parameter.

Up to NeqSim 3.32.0, `runTuning()` in these classes returned without a message and did not
change the model. Use `PVTRegression` to fit several parameters or several experiments together.

## Calibration workflow

Calibrate a fluid only against traceable measurements and keep a separate validation set.
A practical sequence is:

1. Verify composition, component names, molar-mass units, densities, and test conditions.
2. Characterize the plus fraction and freeze the chosen lumping scheme.
3. Compare untuned saturation pressure and volumetric trends with measurements.
4. Adjust only physically justified characterization or interaction parameters.
5. Re-run every experiment and report residuals, parameter bounds, and validation results.

There is no universal one-call tuning recipe for all PVT experiments. Regression choices
depend on the fluid, available measurements, and intended prediction range.

## See also

- [PVT simulation overview](README.md)
- [Fluid characterization](../thermo/pvt_fluid_characterization.md)
- [Thermodynamic models](../thermo/thermodynamic_models.md)
- [Phase-envelope guide](phase_envelope_guide.md)
