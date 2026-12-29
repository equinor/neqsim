package neqsim.process.safety.depressurization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for {@link NonEquilibriumBlowdownModel}.
 *
 * <p>
 * Validates the two-zone (vapour/liquid) fire-exposed blowdown model: a fire-heated two-phase vessel develops a
 * vapour-minus-liquid temperature bifurcation while depressurizing through the orifice, and the model rejects a
 * single-phase feed that cannot split into the required zones.
 *
 * @author ESOL
 * @version 1.0
 */
public class NonEquilibriumBlowdownModelTest {

  /** Builds a two-phase hydrocarbon fluid (vapour + liquid) at moderate conditions. */
  private static SystemInterface twoPhaseFluid() {
    SystemInterface fluid = new SystemSrkEos(280.0, 50.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("propane", 0.2);
    fluid.addComponent("n-butane", 0.2);
    fluid.setMixingRule("classic");
    return fluid;
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void rejectsMissingWallBeforeFlashing(boolean fireEnabled) {
    SystemInterface fluid = twoPhaseFluid();
    double initialMoles = fluid.getTotalNumberOfMoles();
    NonEquilibriumBlowdownModel model = new NonEquilibriumBlowdownModel(fluid, 10.0, 0.025, 0.85, 1.0e5);
    model.setFireEnabled(fireEnabled).setMaxTime(2.0);

    IllegalStateException error = assertThrows(IllegalStateException.class, model::run);

    assertTrue(error.getMessage().contains("setWall"));
    assertEquals(initialMoles, fluid.getTotalNumberOfMoles());
  }

  @ParameterizedTest
  @CsvSource({"0.0, 480.0", "NaN, 480.0", "12000.0, -1.0", "12000.0, Infinity", "1e308, 480.0"})
  void rejectsInvalidWallHeatCapacity(double mass, double specificHeat) {
    NonEquilibriumBlowdownModel model = new NonEquilibriumBlowdownModel(twoPhaseFluid(), 10.0, 0.025, 0.85, 1.0e5);
    assertThrows(IllegalArgumentException.class, () -> model.setWall(mass, specificHeat));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void realisticCondensateVesselWallDoesNotReachTemperatureLimits(boolean fireEnabled) {
    NonEquilibriumBlowdownModel.NemResult result = condensateVessel(fireEnabled).setWall(12000.0, 480.0).run();

    assertTrue(result.timeS.size() > 1);
    assertTrue(result.pressureBara.get(result.timeS.size() - 1) < result.initialPressureBara);
    assertEquals(0, result.temperatureFloorStepCount);
    assertEquals(0, result.wallUpperLimitStepCount);
    assertTrue(result.gasTemperatureK.stream().allMatch(temperature -> temperature > 100.0));
    assertTrue(result.liquidTemperatureK.stream().allMatch(temperature -> temperature > 100.0));
    assertTrue(result.wallTemperatureK.stream().allMatch(temperature -> temperature > 100.0 && temperature < 1100.0));
  }

  /** The implicit wall solution no longer drives a foil in a fire to the floor, but the flame limit still applies. */
  @Test
  void extremeWallCaseReportsClippedTemperatures() {
    NonEquilibriumBlowdownModel.NemResult result = condensateVessel(true).setWall(1.0, 480.0).run();
    assertTrue(result.wallUpperLimitStepCount > 0, "Wall temperature clipping must be visible");
    assertEquals(0, result.temperatureFloorStepCount);
  }

  /** A cryogenic blowdown leaves the range of the model, which must be reported. */
  @Test
  void cryogenicBlowdownReportsTemperatureFloor() {
    SystemInterface fluid = new SystemSrkEos(115.0, 14.0);
    fluid.addComponent("nitrogen", 0.7);
    fluid.addComponent("methane", 0.3);
    fluid.setMixingRule("classic");
    NonEquilibriumBlowdownModel.NemResult result = new NonEquilibriumBlowdownModel(fluid, 10.0, 0.05, 0.85, 1.013e5)
        .setFireEnabled(false).setWall(4000.0, 480.0).setTimeStep(1.0).setMaxTime(300.0).run();
    assertTrue(result.temperatureFloorStepCount > 0, "Numerical temperature floor must be visible");
  }

  /** The film coefficient follows the vapour state, and the coldest metal is reported with its basis. */
  @Test
  void coldBlowdownCalculatesFilmCoefficientAndColdestMetal() {
    NonEquilibriumBlowdownModel.NemResult result = fullColdBlowdown().run();
    int last = result.timeS.size() - 1;

    assertEquals(5.0, result.pressureBara.get(last), 0.2);
    assertTrue(result.insideGasCoefficientCalculated);
    assertEquals(0, result.filmCoefficientFallbackCount);
    assertEquals(0, result.flashFallbackCount);
    assertEquals(last, result.insideGasCoefficient.size());
    double highest = Collections.max(result.insideGasCoefficient);
    double lastValue = result.insideGasCoefficient.get(last - 1);
    assertTrue(highest > 100.0 && highest < 300.0, "dense vapour: " + highest);
    assertTrue(lastValue > 5.0 && lastValue < 40.0, "vapour at 5 bara: " + lastValue);

    // 12000 kg / (7850 kg/m3 * 4 V^(2/3)) = 28.2 mm
    assertEquals(0.0282, result.wallThicknessM, 1.0e-4);
    double coldestDry = Collections.min(result.dryWallInnerTemperatureK);
    double coldestWetted = Collections.min(result.wettedWallInnerTemperatureK);
    assertEquals(Math.min(coldestDry, coldestWetted), result.minimumMetalTemperatureK, 1.0e-9);
    assertTrue(result.minimumMetalTemperatureK < Collections.min(result.wallTemperatureK));
    // The metal can not be colder than both fluids, and the constant 30 W/(m2 K) gives a warmer dry wall.
    assertTrue(result.minimumMetalTemperatureK > Collections.min(result.gasTemperatureK));
    NonEquilibriumBlowdownModel.NemResult constant = fullColdBlowdown().setInsideGasCoefficient(30.0).run();
    assertFalse(constant.insideGasCoefficientCalculated);
    assertTrue(constant.insideGasCoefficient.stream().allMatch(value -> value == 30.0));
    assertTrue(coldestDry < Collections.min(constant.dryWallInnerTemperatureK) - 3.0);
  }

  /** Evaporation takes its latent heat from the liquid. The liquid stayed almost warm when the flash was isothermal. */
  @Test
  void flashingLiquidCoolsItself() {
    NonEquilibriumBlowdownModel.NemResult result = fullColdBlowdown().run();
    int last = result.timeS.size() - 1;
    double cooling = result.liquidTemperatureK.get(0) - result.liquidTemperatureK.get(last);
    assertTrue(cooling > 20.0 && cooling < 40.0, "liquid cooling in K: " + cooling);
    assertTrue(result.wettedWallInnerTemperatureK.get(last) > result.liquidTemperatureK.get(last));
  }

  /** A thick steel wall with low conductivity has a colder inner surface than its mean. */
  @Test
  void lowConductivityMakesInnerSurfaceColder() {
    double carbonSteel = fullColdBlowdown().setWall(40000.0, 480.0).run().minimumMetalTemperatureK;
    double stainlessSteel = fullColdBlowdown().setWall(40000.0, 480.0).setWallMaterial(15.0, 7850.0)
        .run().minimumMetalTemperatureK;
    assertTrue(stainlessSteel < carbonSteel - 0.5, stainlessSteel + " against " + carbonSteel);
  }

  /** In a fire the metal behind the vapour gets much hotter than the metal that the liquid cools. */
  @Test
  void fireHeatsDryWallMoreThanWettedWall() {
    NonEquilibriumBlowdownModel.NemResult result = condensateVessel(true).setWall(12000.0, 480.0).setTimeStep(2.0)
        .setMaxTime(300.0).run();
    int last = result.timeS.size() - 1;
    assertTrue(result.dryWallInnerTemperatureK.get(last) > result.wettedWallInnerTemperatureK.get(last) + 100.0);
  }

  @ParameterizedTest
  @CsvSource({"0.0, 7850.0", "NaN, 7850.0", "45.0, -1.0", "45.0, Infinity"})
  void rejectsInvalidWallMaterial(double conductivity, double density) {
    NonEquilibriumBlowdownModel model = condensateVessel(false);
    assertThrows(IllegalArgumentException.class, () -> model.setWallMaterial(conductivity, density));
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY})
  void rejectsInvalidInsideGasCoefficient(double coefficient) {
    NonEquilibriumBlowdownModel model = condensateVessel(false);
    assertThrows(IllegalArgumentException.class, () -> model.setInsideGasCoefficient(coefficient));
  }

  private static NonEquilibriumBlowdownModel fullColdBlowdown() {
    return condensateVessel(false).setWall(12000.0, 480.0).setTimeStep(2.0).setMaxTime(900.0);
  }

  private static NonEquilibriumBlowdownModel condensateVessel(boolean fireEnabled) {
    SystemInterface fluid = new SystemSrkEos(293.15, 100.0);
    fluid.addComponent("methane", 0.72);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.07);
    fluid.addComponent("n-butane", 0.05);
    fluid.addComponent("n-heptane", 0.05);
    fluid.addComponent("nC10", 0.03);
    fluid.setMixingRule("classic");
    return new NonEquilibriumBlowdownModel(fluid, 50.0, 0.050, 0.85, 1.013e5).setFireEnabled(fireEnabled)
        .setTimeStep(0.5).setMaxTime(30.0).setStopPressure(5.0e5);
  }

  /**
   * A fire-heated two-phase blowdown must bifurcate the zone temperatures and depressurize.
   *
   * <p>
   * The vapour first cools by expansion (below the liquid) and is then superheated by the fire-heated wall; 300 s
   * covers both stages for this vessel.
   * </p>
   */
  @Test
  public void developsBifurcationAndDepressurizes() {
    NonEquilibriumBlowdownModel model = new NonEquilibriumBlowdownModel(twoPhaseFluid(), 10.0, 0.012, 0.85, 1.0e5);
    model.setFireExposure(0.9, 1200.0, 30.0, 20.0).setWall(4000.0, 470.0).setInsideGasCoefficient(50.0)
        .setInterfacial(80.0, 4.0).setLatentHeat(350000.0).setTimeStep(1.0).setMaxTime(300.0).setStopPressure(3.0e5);

    NonEquilibriumBlowdownModel.NemResult result = model.run();

    assertTrue(result.timeS.size() > 1, "Transient should advance more than one step");
    assertTrue(result.maxTemperatureBifurcationK > 0.0, "Vapour and liquid zones should diverge in temperature");
    double lastPressure = result.pressureBara.get(result.pressureBara.size() - 1);
    assertTrue(lastPressure < result.initialPressureBara, "Vessel should depressurize");
  }

  /** Without fire the vapour cools by expansion, the liquid flashes and the wall receives no external heat. */
  @Test
  public void coldBlowdownCoolsVapourWithoutFire() {
    SystemInterface fluid = twoPhaseFluid();
    NonEquilibriumBlowdownModel model = new NonEquilibriumBlowdownModel(fluid, 10.0, 0.025, 0.85, 1.0e5);
    model.setFireEnabled(false).setWall(4000.0, 470.0).setInsideGasCoefficient(10.0).setInterfacial(80.0, 4.0)
        .setTimeStep(1.0).setMaxTime(300.0).setStopPressure(3.0e5);

    NonEquilibriumBlowdownModel.NemResult result = model.run();

    double t0 = result.gasTemperatureK.get(0);
    double tGasMin = Double.POSITIVE_INFINITY;
    double tWallMax = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < result.timeS.size(); i++) {
      tGasMin = Math.min(tGasMin, result.gasTemperatureK.get(i));
      tWallMax = Math.max(tWallMax, result.wallTemperatureK.get(i));
    }
    assertTrue(tGasMin < t0 - 5.0, "vapour must cool on depressurization: " + t0 + " -> " + tGasMin);
    assertTrue(tWallMax <= t0 + 1.0e-6, "wall must not heat up without fire: " + tWallMax);
    double liquidStart = result.liquidMassKg.get(0);
    double liquidEnd = result.liquidMassKg.get(result.liquidMassKg.size() - 1);
    assertTrue(liquidEnd < 0.99 * liquidStart, "liquid must flash: " + liquidStart + " -> " + liquidEnd);
  }

  /** A single-phase gas feed must be rejected because it cannot form two zones. */
  @Test
  public void rejectsSinglePhaseFeed() {
    SystemInterface gas = new SystemSrkEos(300.0, 50.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    NonEquilibriumBlowdownModel model = new NonEquilibriumBlowdownModel(gas, 10.0, 0.012, 0.85, 1.0e5);
    model.setFireExposure(0.9, 1200.0, 30.0, 20.0).setWall(4000.0, 470.0).setLatentHeat(350000.0).setMaxTime(50.0)
        .setStopPressure(3.0e5);
    assertThrows(IllegalStateException.class, () -> model.run());
  }

  /** A null fluid must be rejected at construction. */
  @Test
  public void rejectsNullFluid() {
    assertThrows(IllegalArgumentException.class, () -> new NonEquilibriumBlowdownModel(null, 10.0, 0.012, 0.85, 1.0e5));
  }
}
