package neqsim.process.equipment.pipeline.drying;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Drying of a wall film of water and MEG by nitrogen, with CPA. */
class PipelineDryingStudyTest {
  private static final String[] LIQUID = {"water", "MEG"};

  /** Saturation water content of nitrogen over water against the vapour pressure of water. */
  @Test
  void saturationWaterContentFollowsTheVapourPressure() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 5);
    double atFive = study.waterMoleFractionAtDewPoint(278.15, 10.0e5);
    // 872 Pa at 5 C; the Poynting and gas non-ideality corrections at 10 bar are a few percent.
    assertEquals(872.0 / 10.0e5, atFive, 0.1 * 872.0 / 10.0e5);
    assertEquals(0.5 * atFive, study.waterMoleFractionAtDewPoint(278.15, 20.0e5), 0.05 * atFive);
    assertTrue(study.waterMoleFractionAtDewPoint(253.15, 10.0e5) < 0.2 * atFive);
  }

  /**
   * A water film without drainage dries from the inlet. The gas leaves saturated until the front arrives, so the drying
   * time is the water on the wall over the water the gas can carry.
   */
  @Test
  void waterFilmDriesAtTheCarryingCapacityOfTheGas() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 20);
    study.setInitialFilm(1.0e-5, new double[] {1.0, 0.0}, 1000.0);
    study.setGasMassFlow(0.05);
    study.setDrainage(false);
    double saturated = study.waterMoleFractionAtDewPoint(278.15, 10.0e5);
    double water = Math.PI * 0.1 * 500.0 * 1.0e-5 * 1000.0;
    double capacity = 0.05 / 0.028014 * (saturated - 1.0e-6) * 0.018015;
    double expected = water / capacity;
    PipelineDryingStudy.Result result = study.run(1.5 * expected, expected / 200.0);
    assertEquals(water, result.getInitialKg(0), 1.0e-9 * water);
    assertEquals(saturated, result.getOutletMoleFractions(0)[1], 0.02 * saturated);
    assertEquals(expected, result.getDryingTimeSeconds(0.05 * saturated), 0.05 * expected);
    assertEquals(0.0, result.getMassBalanceError(0), 1.0e-9);
    double[] left = result.getRemainingKg(0);
    assertTrue(left[left.length - 1] < 1.0e-3 * water, "water left " + left[left.length - 1] + " kg");
    assertTrue(result.getReynoldsNumber() > 1.0e4 && result.getSherwoodNumber(0) > 30.0);
    // Diffusion coefficient of water in nitrogen: about 2.2e-5 m2/s at 1 atm and 278 K.
    assertEquals(2.2e-6, result.getGasDiffusionCoefficient(0), 0.5e-6);
  }

  /** Twice the gas flow dries in about half the time. */
  @Tag("slow")
  @Test
  void dryingTimeFollowsTheGasFlow() {
    double[] time = new double[2];
    for (int run = 0; run < 2; run++) {
      PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 10);
      study.setInitialFilm(5.0e-6, new double[] {1.0, 0.0}, 1000.0);
      study.setGasMassFlow(run == 0 ? 0.05 : 0.1);
      study.setDrainage(false);
      time[run] = study.run(4.0e4, 200.0).getDryingTimeSeconds(1.0e-4);
    }
    assertEquals(0.5, time[1] / time[0], 0.05);
  }

  /** MEG in the film lowers the water content of the gas, and the gas takes a little MEG with it. */
  @Test
  void megFilmLowersTheWaterContentOfTheGas() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 10);
    study.setInitialFilm(5.0e-5, new double[] {0.1, 0.9}, 1100.0);
    study.setGasMassFlow(0.05);
    PipelineDryingStudy.Result result = study.run(3600.0, 600.0);
    double saturated = study.waterMoleFractionAtDewPoint(278.15, 10.0e5);
    double water = result.getOutletMoleFractions(0)[1];
    assertTrue(water > 0.15 * saturated && water < 0.4 * saturated,
        "water over 90 wt% MEG " + water + ", over water " + saturated);
    double meg = result.getOutletMoleFractions(1)[1];
    assertTrue(meg > 1.0e-7 && meg < 1.0e-5, "MEG in the gas " + meg);
    double dewPoint = result.getOutletWaterDewPointsKelvin()[1];
    assertTrue(dewPoint < 268.15 && dewPoint > 253.15, "outlet dew point " + dewPoint + " K");
    assertEquals(0.0, result.getMassBalanceError(0), 1.0e-9);
    assertEquals(0.0, result.getMassBalanceError(1), 1.0e-9);
  }

  /** A dry MEG film downstream of a water film takes water up from the gas. */
  @Test
  void dryMegTakesWaterUpFromWetGas() {
    int cells = 10;
    double[][] film = new double[cells][2];
    double perMetre = Math.PI * 0.1 * 5.0e-5;
    for (int cell = 0; cell < cells; cell++) {
      film[cell][0] = cell < 5 ? perMetre * 1000.0 : 0.0;
      film[cell][1] = cell < 5 ? 0.0 : perMetre * 1115.0;
    }
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, cells);
    study.setInitialFilm(film);
    study.setGasMassFlow(0.05);
    study.setDrainage(false);
    PipelineDryingStudy.Result result = study.run(1800.0, 600.0);
    int last = result.getRowCount() - 1;
    double[] water = result.getFilmProfileKgPerMetre(last, 0);
    assertTrue(water[7] > 0.0, "water taken up by the MEG film " + water[7] + " kg/m");
    assertTrue(water[0] < film[0][0], "water left at the inlet " + water[0] + " kg/m");
    assertEquals(0.0, result.getMassBalanceError(0), 1.0e-9);
  }

  /** The film drains to the bottom of the pipe, where it has less surface: drying takes longer. */
  @Test
  void drainedLiquidDriesMoreSlowly() {
    assertEquals(2.0 / 3.0 * Math.sqrt(1.5e-3 * (Math.PI * 0.1 / 2.0) / (1000.0 * 9.80665 * 2.0 / Math.PI * 600.0)),
        PipelineDryingStudy.drainedFilmThickness(1.0e-3, 600.0, 1000.0, 1.5e-3, 0.1, 0.0), 1.0e-7);
    assertEquals(2.0e-5, PipelineDryingStudy.drainedFilmThickness(1.0e-3, 600.0, 1000.0, 1.5e-3, 0.1, 2.0e-5), 0.0);
    double[] left = new double[2];
    double[] pool = new double[2];
    for (int run = 0; run < 2; run++) {
      // A short pipe, so that the gas does not saturate and the surface of the liquid decides the rate.
      PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 20.0, 0.1, 4);
      study.setInitialFilm(2.0e-4, new double[] {1.0, 0.0}, 1000.0);
      study.setGasMassFlow(0.2);
      study.setDrainage(run == 1);
      study.setRetainedFilmThickness(0.0);
      PipelineDryingStudy.Result result = study.run(7200.0, 1800.0);
      int last = result.getRowCount() - 1;
      left[run] = result.getRemainingKg(0)[last];
      pool[run] = result.getPoolProfileKgPerMetre(last, 0)[2];
    }
    assertEquals(0.0, pool[0], 0.0);
    assertTrue(pool[1] > 0.0, "liquid at the bottom of the pipe " + pool[1] + " kg/m");
    assertTrue(left[1] > 1.5 * left[0], "left with drainage " + left[1] + " kg, without " + left[0] + " kg");
  }

  /** With a heat balance the evaporating film is colder than the surroundings, and it dries more slowly. */
  @Test
  void evaporationCoolsTheFilm() {
    double[] left = new double[2];
    double coldest = 0.0;
    for (int run = 0; run < 2; run++) {
      PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(293.15, 1.5), LIQUID, 20.0, 0.1, 4);
      study.setInitialFilm(1.0e-4, new double[] {1.0, 0.0}, 1000.0);
      study.setGasMassFlow(0.05);
      study.setDrainage(false);
      if (run == 1) {
        study.setAmbientHeatTransferCoefficient(5.0);
      }
      PipelineDryingStudy.Result result = study.run(1800.0, 600.0);
      left[run] = result.getRemainingKg(0)[result.getRowCount() - 1];
      coldest = result.getColdestLiquidTemperaturesKelvin()[result.getRowCount() - 1];
    }
    assertTrue(coldest < 291.15 && coldest > 268.15, "coldest film " + coldest + " K");
    assertTrue(left[1] > left[0], "left with cooling " + left[1] + " kg, isothermal " + left[0] + " kg");
  }

  /** A run without a post-arrival outlet measurement cannot establish the time to dry gas. */
  @Test
  void dryingTimeNeedsAnOutletMeasurement() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 10);
    study.setInitialFilm(5.0e-5, new double[] {0.1, 0.9}, 1100.0);
    study.setGasMassFlow(0.05);
    study.setPigVelocity(0.5);
    study.setDryWaterMoleFraction(1.0e-5);
    PipelineDryingStudy.Result result = study.run(50.0, 25.0);
    assertEquals(1000.0, result.getPigArrivalSeconds());
    for (double water : result.getOutletMoleFractions(0)) {
      assertTrue(Double.isNaN(water));
    }
    assertTrue(Double.isNaN(result.getDryingTimeSeconds()));
  }

  /** Finite nonnegative film weights must describe a composition even when the thickness is zero. */
  @Test
  void uniformFilmRejectsInvalidCompositionAndGeometry() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 1);
    assertThrows(IllegalArgumentException.class, () -> study.setInitialFilm(0.0, new double[] {0.0, 0.0}, 1100.0));
    assertThrows(IllegalArgumentException.class, () -> study.setInitialFilm(0.01, new double[] {-1.0, 2.0}, 1100.0));
    assertThrows(IllegalArgumentException.class, () -> study.setInitialFilm(0.01, new double[] {Double.NaN, 1}, 1100));
    assertThrows(IllegalArgumentException.class, () -> study.setInitialFilm(Double.NaN, new double[] {0, 1}, 1100));
    assertThrows(IllegalArgumentException.class,
        () -> study.setInitialFilm(0.01, new double[] {0, 1}, Double.POSITIVE_INFINITY));
    study.setInitialFilm(0.0, new double[] {1.0, 0.0}, 1100.0);
  }

  /** A common scaling of mass weights preserves the initial kilograms even at the floating-point limits. */
  @Test
  void uniformFilmNormalizesLargeWeightsAndRejectsUnrepresentableInventory() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 5.0, 0.1, 1);
    study.setGasMassFlow(0.05);
    double expectedKg = Math.PI * 0.1 * 0.01 * 1100.0 * 5.0;
    for (double[] weights : new double[][] {{1.0e308, 0.0}, {Double.MAX_VALUE, Double.MAX_VALUE}}) {
      study.setInitialFilm(0.01, weights, 1100.0);
      PipelineDryingStudy.Result result = study.run(0.1, 0.1);
      double water = weights[1] == 0.0 ? expectedKg : expectedKg * 0.5;
      assertEquals(water, result.getInitialKg(0), 1e-12);
      assertEquals(expectedKg - water, result.getInitialKg(1), 1e-12);
    }
    assertThrows(IllegalArgumentException.class,
        () -> study.setInitialFilm(1.0, new double[] {1.0, 0.0}, Double.MAX_VALUE));
    study.setInitialFilm(0.0, new double[] {Double.MAX_VALUE, Double.MAX_VALUE}, Double.MAX_VALUE);
    PipelineDryingStudy.Result empty = study.run(0.1, 0.1);
    assertEquals(0.0, empty.getInitialKg(0) + empty.getInitialKg(1));
  }

  /** Behind a pig the gas reaches the outlet only when the pig does. */
  @Test
  void dryingStartsBehindThePig() {
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 10);
    study.setInitialFilm(5.0e-5, new double[] {0.1, 0.9}, 1100.0);
    study.setGasMassFlow(0.05);
    study.setPigVelocity(0.5);
    PipelineDryingStudy.Result result = study.run(2000.0, 250.0);
    assertEquals(1000.0, result.getPigArrivalSeconds(), 1.0e-9);
    double[] outlet = result.getOutletMoleFractions(0);
    assertTrue(Double.isNaN(outlet[2]), "no gas at the outlet at 500 s");
    assertTrue(outlet[5] > 0.0, "gas at the outlet at 1250 s");
    assertTrue(Double.isNaN(result.getGasMoleFractionProfile(2, 0)[9]));
    assertTrue(result.getGasMoleFractionProfile(2, 0)[1] > 0.0);
  }

  /** On a slope the liquid at the bottom of the pipe runs to the low point, and every component is conserved. */
  @Test
  void liquidCollectsInTheLowPoint() {
    int cells = 9;
    double[] elevation = new double[cells];
    double[][] pool = new double[cells][2];
    for (int cell = 0; cell < cells; cell++) {
      elevation[cell] = 0.5 * Math.abs(cell - 4);
      pool[cell][0] = 0.02;
      pool[cell][1] = 0.18;
    }
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 450.0, 0.1, cells);
    study.setInitialPool(pool);
    study.setElevationProfile(elevation);
    study.setGasMassFlow(0.05);
    PipelineDryingStudy.Result result = study.run(7200.0, 1800.0);
    int last = result.getRowCount() - 1;
    double[] meg = result.getPoolProfileKgPerMetre(last, 1);
    assertTrue(meg[4] > 3.0 * 0.18, "MEG in the low point " + meg[4] + " kg/m");
    assertTrue(meg[0] < 0.5 * 0.18 && meg[8] < 0.5 * 0.18, "MEG at the high ends " + meg[0] + ", " + meg[8]);
    assertEquals(0.0, result.getMassBalanceError(0), 1.0e-9);
    assertEquals(0.0, result.getMassBalanceError(1), 1.0e-9);
    assertThrows(IllegalArgumentException.class, () -> study.setElevationProfile(new double[3]));
  }

  /** Exposure times of a train with constant speed give the same run as the pig velocity. */
  @Test
  void exposureTimesReplaceThePigVelocity() {
    double[] outlet = new double[2];
    for (int run = 0; run < 2; run++) {
      PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 10);
      study.setInitialFilm(5.0e-5, new double[] {0.1, 0.9}, 1100.0);
      study.setGasMassFlow(0.05);
      if (run == 0) {
        study.setPigVelocity(0.5);
      } else {
        double[] exposure = new double[10];
        for (int cell = 0; cell < 10; cell++) {
          exposure[cell] = (cell + 1) * 50.0 / 0.5;
        }
        study.setExposureTimes(exposure);
      }
      PipelineDryingStudy.Result result = study.run(2000.0, 250.0);
      assertEquals(1000.0, result.getPigArrivalSeconds(), 1.0e-9);
      outlet[run] = result.getOutletMoleFractions(0)[6];
    }
    assertEquals(outlet[0], outlet[1], 1.0e-12);
    PipelineDryingStudy study = new PipelineDryingStudy(dryNitrogen(278.15, 10.0), LIQUID, 500.0, 0.1, 3);
    assertThrows(IllegalArgumentException.class, () -> study.setExposureTimes(new double[] {3.0, 2.0, 5.0}));
  }

  /** Invalid input is rejected. */
  @Test
  void invalidInputIsRejected() {
    SystemInterface gas = dryNitrogen(278.15, 10.0);
    assertThrows(IllegalArgumentException.class,
        () -> new PipelineDryingStudy(gas, new String[] {"water", "TEG"}, 500.0, 0.1, 5));
    assertThrows(IllegalArgumentException.class, () -> new PipelineDryingStudy(gas, LIQUID, 0.0, 0.1, 5));
    PipelineDryingStudy study = new PipelineDryingStudy(gas, LIQUID, 500.0, 0.1, 5);
    assertThrows(IllegalStateException.class, () -> study.run(100.0, 10.0));
    study.setGasMassFlow(0.05);
    assertThrows(IllegalStateException.class, () -> study.run(100.0, 10.0));
    assertThrows(IllegalArgumentException.class, () -> study.setInitialFilm(new double[4][2]));
    assertThrows(IllegalArgumentException.class, () -> study.setGasMassFlow(0.0));
    assertThrows(IllegalArgumentException.class, () -> study.setPigVelocity(0.0));
    assertThrows(IllegalArgumentException.class, () -> study.setStepControl(10.0, 0.9));
  }

  private static SystemInterface dryNitrogen(double temperatureK, double pressureBara) {
    SystemInterface gas = new SystemSrkCPAstatoil(temperatureK, pressureBara);
    gas.addComponent("nitrogen", 1.0);
    gas.addComponent("water", 1.0e-6);
    gas.addComponent("MEG", 1.0e-9);
    gas.setMixingRule(10);
    gas.setMultiPhaseCheck(true);
    return gas;
  }
}
