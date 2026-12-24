package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.function.DoublePredicate;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.util.PVTFluidStudy;
import neqsim.pvtsimulation.util.PVTReportGenerator;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that all PVT experiments find the same saturation point, and that a missing one is never reported as a number.
 *
 * <p>
 * All fluids are invented. Expected values come from TP flashes made in the test.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SaturationPointSearchTest {
  private static final Object[] OIL = {"nitrogen", 0.002, "CO2", 0.008, "methane", 0.35, "ethane", 0.06, "propane",
      0.05, "n-butane", 0.04, "n-pentane", 0.03, "n-hexane", 0.04, "n-heptane", 0.08, "n-octane", 0.09, "n-nonane",
      0.10, "nC10", 0.15};
  private static final Object[] LOW_GAS_OIL = {"methane", 0.01, "propane", 0.04, "n-butane", 0.05, "n-pentane", 0.10,
      "n-heptane", 0.30, "nC10", 0.50};
  private static final Object[] DEAD_OIL = {"n-nonane", 0.5, "nC10", 0.5};
  private static final Object[] DRY_GAS = {"methane", 0.95, "ethane", 0.05};
  private static final Object[] CONDENSATE = {"nitrogen", 0.004, "CO2", 0.02, "methane", 0.75, "ethane", 0.08,
      "propane", 0.045, "n-butane", 0.025, "n-pentane", 0.016, "n-heptane", 0.03, "nC10", 0.03};

  /**
   * Creates a Peng-Robinson fluid.
   *
   * @param temperatureC temperature in Celsius
   * @param composition component names, each followed by its moles
   * @return fluid at 100 bara
   */
  private static SystemInterface fluid(double temperatureC, Object... composition) {
    SystemInterface fluid = new SystemPrEos(temperatureC + 273.15, 100.0);
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Flashes an independent copy.
   *
   * @param source fluid with composition and temperature
   * @param pressure pressure in bara
   * @return flashed copy with densities
   */
  private static SystemInterface flashed(SystemInterface source, double pressure) {
    SystemInterface copy = source.clone();
    copy.setPressure(pressure);
    new ThermodynamicOperations(copy).TPflash();
    copy.initPhysicalProperties();
    return copy;
  }

  /**
   * Checks with TP flashes that a pressure is the upper boundary of the two-phase region.
   *
   * @param source fluid with composition and temperature
   * @param pressure proposed boundary in bara
   */
  private static void assertUpperBoundary(SystemInterface source, double pressure) {
    assertEquals(2, flashed(source, pressure - 0.01).getNumberOfPhases());
    assertEquals(1, flashed(source, pressure + 0.01).getNumberOfPhases());
  }

  /** A bubble point below the first 10 bar step was reported as 1001 bara by CME and CVD, and as 11 bara by DL. */
  @Test
  void lowBubblePointIsFoundByEveryExperiment() {
    double[] pressures = {50.0, 20.0, 3.0, 1.01325};
    SystemInterface oil = fluid(60.0, LOW_GAS_OIL);
    SaturationPressure saturation = new SaturationPressure(oil.clone());
    saturation.run();
    double expected = saturation.getSaturationPressure();
    assertEquals(3.54, expected, 0.01);
    assertUpperBoundary(oil, expected);
    assertEquals(SaturationPointType.BUBBLE_POINT, saturation.getSaturationPointType());

    ConstantMassExpansion cme = new ConstantMassExpansion(oil.clone());
    cme.setPressures(pressures);
    cme.runCalc();
    assertEquals(expected, cme.getSaturationPressure(), 1e-4);
    assertEquals(0.98999, cme.getRelativeVolume()[0], 1e-4);
    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(oil.clone());
    cvd.setPressures(pressures);
    cvd.runCalc();
    assertEquals(expected, cvd.getSaturationPressure(), 1e-4);
    assertEquals(1.0, cvd.getRelativeVolume()[2], 1e-6);
    DifferentialLiberation liberation = new DifferentialLiberation(oil.clone());
    liberation.setPressures(pressures);
    liberation.runCalc();
    assertEquals(expected, liberation.getSaturationPressure(), 1e-4);
  }

  /** The bubble point is reported also when no requested pressure is below it. It was reported as zero before. */
  @Test
  void liberationAboveTheBubblePointStillReportsIt() {
    DifferentialLiberation liberation = new DifferentialLiberation(fluid(90.0, OIL));
    liberation.setPressures(new double[] {300.0, 200.0});
    liberation.runCalc();
    assertUpperBoundary(fluid(90.0, OIL), liberation.getSaturationPressure());
    assertEquals(liberation.getRs()[0], liberation.getRs()[1], 1e-12);
    assertTrue(liberation.getRelativeVolume()[0] < liberation.getRelativeVolume()[1]);
    assertTrue(liberation.getRelativeVolume()[1] < 1.0);
  }

  /** A dry gas has no saturation point, so nothing may be normalized with the volume at the end of the search. */
  @Test
  void dryGasHasNoSaturationPoint() {
    ConstantMassExpansion cme = new ConstantMassExpansion(fluid(90.0, DRY_GAS));
    cme.setPressures(new double[] {300.0, 100.0});
    cme.runCalc();
    assertFalse(cme.isSaturationPointFound());
    assertTrue(Double.isNaN(cme.getSaturationPressure()));
    assertTrue(Double.isNaN(cme.getRelativeVolume()[0]));
    assertEquals(flashed(fluid(90.0, DRY_GAS), 100.0).getDensity("kg/m3"), cme.getDensity()[1], 1e-6);

    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(fluid(90.0, DRY_GAS));
    cvd.setPressures(new double[] {300.0, 100.0});
    cvd.runCalc();
    assertEquals(SaturationPointType.NOT_FOUND, cvd.getSaturationPointType());
    assertTrue(Double.isNaN(cvd.getRelativeVolume()[1]));
    assertEquals(0.0, cvd.getCummulativeMolePercDepleted()[1], 1e-12);

    SaturationPressure saturation = new SaturationPressure(fluid(90.0, DRY_GAS));
    saturation.run();
    assertFalse(saturation.isSaturationPointFound());
    assertEquals(1000.0, saturation.getSaturationPressure(), 0.0);
    String report = new PVTReportGenerator(fluid(90.0, DRY_GAS)).addSaturationPressure(saturation)
        .generateMarkdownReport();
    assertTrue(report.contains("none between 1 and 1000"), report);

    SystemInterface studyFluid = fluid(90.0, DRY_GAS);
    studyFluid.init(0);
    String study = PVTFluidStudy.simulate(studyFluid, "CCE", 363.15, new double[] {300.0, 100.0});
    assertTrue(study.contains("NOT_FOUND"), study);
    assertFalse(study.contains("saturationPressureBara"), study);
  }

  /** Liberation of a gas gave Bo 60 and Rs 16,000 without an error. */
  @Test
  void liberationRefusesGases() {
    double[][] schedules = {{400.0, 200.0, 100.0}, {400.0, 300.0}};
    for (Object[] composition : new Object[][] {CONDENSATE, DRY_GAS}) {
      for (double[] schedule : schedules) {
        DifferentialLiberation liberation = new DifferentialLiberation(fluid(110.0, composition));
        liberation.setPressures(schedule);
        IllegalStateException refusal = assertThrows(IllegalStateException.class, liberation::runCalc);
        assertTrue(refusal.getMessage().contains("this fluid is a gas"), refusal.getMessage());
      }
    }
  }

  /** An oil whose bubble point is below 1 bara is still an oil. */
  @Test
  void deadOilCanBeLiberated() {
    DifferentialLiberation liberation = new DifferentialLiberation(fluid(60.0, DEAD_OIL));
    liberation.setPressures(new double[] {100.0, 10.0});
    liberation.runCalc();
    assertFalse(liberation.isSaturationPointFound());
    assertEquals(0.0, liberation.getRs()[0], 1e-12);
    assertTrue(liberation.getBo()[0] > 1.0 && liberation.getBo()[0] < liberation.getBo()[1]);
  }

  /** Depletion needs a cell volume; with water present at all pressures there is no saturation volume to use. */
  @Test
  void depletionWithoutSaturationPointIsRefusedWhenPhasesSplit() {
    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(fluid(60.0, "methane", 0.8, "water", 0.2));
    cvd.setPressures(new double[] {200.0, 100.0});
    assertTrue(assertThrows(IllegalStateException.class, cvd::runCalc).getMessage()
        .contains("CVD needs a saturation pressure"));
  }

  /** Saturation temperature reports its type, and a failed search is visible. */
  @Test
  void saturationTemperatureReportsItsType() {
    SystemInterface gas = fluid(50.0, CONDENSATE);
    gas.setPressure(40.0);
    SaturationTemperature temperature = new SaturationTemperature(gas);
    temperature.run();
    assertEquals(SaturationPointType.DEW_POINT, temperature.getSaturationPointType());
    SystemInterface dense = fluid(50.0, DRY_GAS);
    dense.setPressure(900.0);
    SaturationTemperature none = new SaturationTemperature(dense);
    none.run();
    assertFalse(none.isSaturationPointFound());
  }

  /** CME, CVD and liberation agree with a calculation made flash by flash. */
  @Test
  void experimentsMatchFlashByFlashCalculation() {
    double[] pressures = {300.0, 100.0, 50.0, 20.0};
    for (Object[] composition : new Object[][] {OIL, CONDENSATE}) {
      SystemInterface feed = fluid(110.0, composition);
      ConstantMassExpansion cme = new ConstantMassExpansion(feed.clone());
      cme.setPressures(pressures);
      cme.runCalc();
      assertUpperBoundary(feed, cme.getSaturationPressure());
      double saturationVolume = flashed(feed, cme.getSaturationPressure()).getCorrectedVolume();
      for (int i = 0; i < pressures.length; i++) {
        double expected = flashed(feed, pressures[i]).getCorrectedVolume() / saturationVolume;
        assertEquals(expected, cme.getRelativeVolume()[i], 1e-5 * expected);
      }
      if (composition == CONDENSATE) {
        ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(feed.clone());
        cvd.setPressures(pressures);
        cvd.runCalc();
        double[][] expected = depleteByHand(feed, pressures, saturationVolume, false);
        for (int i = 0; i < pressures.length; i++) {
          assertEquals(expected[i][0], cvd.getLiquidRelativeVolume()[i], 1e-3);
          assertEquals(expected[i][1], cvd.getCummulativeMolePercDepleted()[i], 1e-3);
        }
      } else {
        DifferentialLiberation liberation = new DifferentialLiberation(feed.clone());
        liberation.setPressures(pressures);
        liberation.runCalc();
        double[][] expected = depleteByHand(feed, pressures, saturationVolume, true);
        for (int i = 0; i < pressures.length; i++) {
          double ratio = expected[i][0] / expected[0][0];
          assertEquals(ratio, liberation.getBo()[i] / liberation.getBo()[0], 1e-4 * ratio);
        }
      }
    }
  }

  /**
   * Repeats a depletion with a new fluid at every pressure.
   *
   * @param feed fluid with composition and temperature
   * @param pressures decreasing pressures in bara
   * @param cellVolume saturation volume in m3
   * @param removeAllGas true for differential liberation, false to keep the cell volume constant
   * @return liquid volume in percent of the cell volume, and mole percent removed, for each pressure
   */
  private static double[][] depleteByHand(SystemInterface feed, double[] pressures, double cellVolume,
      boolean removeAllGas) {
    int components = feed.getNumberOfComponents();
    double[] moles = new double[components];
    double feedMoles = 0.0;
    for (int c = 0; c < components; c++) {
      moles[c] = feed.getPhase(0).getComponent(c).getNumberOfmoles();
      feedMoles += moles[c];
    }
    double[][] result = new double[pressures.length][2];
    for (int i = 0; i < pressures.length; i++) {
      Object[] composition = new Object[2 * components];
      for (int c = 0; c < components; c++) {
        composition[2 * c] = feed.getPhase(0).getComponent(c).getComponentName();
        composition[2 * c + 1] = moles[c];
      }
      SystemInterface cell = flashed(fluid(feed.getTemperature() - 273.15, composition), pressures[i]);
      double liquid = cell.getCorrectedVolume();
      if (cell.getNumberOfPhases() > 1) {
        PhaseInterface gas = cell.getPhase("gas");
        liquid -= gas.getCorrectedVolume();
        double removedShare = removeAllGas ? 1.0
            : (cell.getCorrectedVolume() - cellVolume) / gas.getCorrectedVolume();
        for (int c = 0; c < components; c++) {
          moles[c] -= removedShare * gas.getNumberOfMolesInPhase() * gas.getComponent(c).getx();
        }
      } else if (cell.hasPhaseType("gas")) {
        liquid = 0.0;
      }
      double remaining = 0.0;
      for (double amount : moles) {
        remaining += amount;
      }
      result[i][0] = 100.0 * liquid / cellVolume;
      result[i][1] = 100.0 * (1.0 - remaining / feedMoles);
    }
    return result;
  }

  /**
   * Runs a search where a function decides the number of phases.
   *
   * @param isTwoPhase true for pressures in bara with two phases
   * @param uppermost true for the downward scan
   * @return completed search
   */
  private static SaturationPressureSearch search(DoublePredicate isTwoPhase, boolean uppermost) {
    SystemInterface system = fluid(60.0, OIL);
    SaturationPressureSearch search = new SaturationPressureSearch(system,
        () -> system.setNumberOfPhases(isTwoPhase.test(system.getPressure()) ? 2 : 1));
    boolean found = uppermost ? search.findUppermost() : search.findFromBelow();
    assertEquals(found, search.getType() != SaturationPointType.NOT_FOUND);
    assertEquals(found, Double.isFinite(search.getSaturationPressure()));
    return search;
  }

  /** Regions below the first grid step, at the ends of the range, and with a single failed flash. */
  @Test
  void scansHandleTheEdgesOfTheRange() {
    for (boolean uppermost : new boolean[] {true, false}) {
      assertEquals(9.0, search(p -> p > 2.5 && p < 9.0, uppermost).getSaturationPressure(), 1e-4);
      assertEquals(1.7, search(p -> p < 1.7, uppermost).getSaturationPressure(), 1e-4);
      assertEquals(995.0, search(p -> p > 200.0 && p < 995.0, uppermost).getSaturationPressure(), 1e-4);
      assertEquals(SaturationPointType.NOT_FOUND, search(p -> false, uppermost).getType());
      assertEquals(SaturationPointType.NOT_FOUND, search(p -> true, uppermost).getType());
      assertEquals(SaturationPointType.NOT_FOUND, search(p -> p > 300.0, uppermost).getType());
      // A flash that misses the second phase at one grid point must not end the scan.
      assertEquals(404.0, search(p -> p < 404.0 && Math.abs(p - 381.0) > 1.0, uppermost).getSaturationPressure(), 1e-4);
    }
    // Two separate regions: the experiments use the first one, SaturationPressure the uppermost.
    DoublePredicate twoRegions = p -> p < 95.0 || p > 500.0 && p < 640.0;
    assertEquals(95.0, search(twoRegions, false).getSaturationPressure(), 1e-4);
    assertEquals(640.0, search(twoRegions, true).getSaturationPressure(), 1e-4);
  }

  /** Stock-tank gas is part of the total GOR. */
  @Test
  void separatorTestReportsStockTankGas() {
    SeparatorTest test = new SeparatorTest(fluid(90.0, OIL));
    assertTrue(Double.isNaN(test.getTotalGOR()));
    test.setSeparatorConditions(new double[] {333.15, 313.15}, new double[] {40.0, 8.0});
    test.runCalc();
    assertEquals(126.1, test.getTotalGOR(), 0.1);
    assertEquals(test.getTotalGOR(), test.getGOR()[0] + test.getGOR()[1] + test.getStockTankGOR(), 1e-10);
    // The same separation with the tank as an explicit last stage.
    SeparatorTest explicitTank = new SeparatorTest(fluid(90.0, OIL));
    explicitTank.setSeparatorConditions(new double[] {333.15, 313.15, 288.15}, new double[] {40.0, 8.0, 1.01325});
    explicitTank.runCalc();
    assertEquals(explicitTank.getGOR()[2], test.getStockTankGOR(), 0.02);
    assertEquals(0.0, explicitTank.getStockTankGOR(), 0.05);
  }
}
