package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for the operating point of the reservoir-package {@link TubingPerformance}.
 *
 * <p>
 * The reference well has a reservoir of 250 bara and 90 C and 2,500 m of vertical 120 mm tubing at constant
 * temperature.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class TubingPerformanceOperatingPointTest {
  /** Reservoir pressure of the reference well in bara. */
  private static final double RESERVOIR_PRESSURE = 250.0;

  /** Productivity index of the reference well in MSm3/day/bar2. */
  private static final double PRODUCTIVITY_INDEX = 5.0e-5;

  /**
   * Creates the gas of the reference well.
   *
   * @param pressure pressure in bara
   * @return stream at 90 C and 1 MSm3/day, already run
   */
  private static Stream gas(double pressure) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 90.0, pressure);
    fluid.addComponent("methane", 0.93);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.02);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("gas", fluid);
    stream.setFlowRate(1.0, "MSm3/day");
    stream.run();
    return stream;
  }

  /**
   * Creates the tubing of the reference well.
   *
   * @param inlet stream at the bottom of the tubing
   * @return tubing that is not run yet
   */
  private static TubingPerformance tubing(Stream inlet) {
    TubingPerformance tubing = new TubingPerformance("tubing", inlet);
    tubing.setTubingLength(2500.0, "m");
    tubing.setTubingDiameter(0.12, "m");
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
    return tubing;
  }

  /**
   * Creates an inflow model without parameters.
   *
   * @return well inflow from the reference reservoir
   */
  private static WellFlow inflow() {
    WellFlow inflow = new WellFlow("inflow");
    inflow.setInletStream(gas(RESERVOIR_PRESSURE));
    return inflow;
  }

  /**
   * Checks that an operating point fulfils both the inflow and the lift calculation.
   *
   * @param point rate in Sm3/day and bottom-hole pressure in bara
   * @param inflow inflow model
   * @param wellheadPressure requested wellhead pressure in bara
   */
  private static void assertOnBothCurves(double[] point, WellFlow inflow, double wellheadPressure) {
    assertTrue(point[0] > 0.0, "The well flows");
    assertEquals(inflow.calculateInflowRate(point[1], "bara"), point[0], 1.0e-6 * point[0]);
    Stream bottom = gas(point[1]);
    bottom.setFlowRate(point[0], "Sm3/day");
    bottom.run();
    TubingPerformance forward = tubing(bottom);
    forward.run();
    assertEquals(wellheadPressure, forward.getWellheadPressure("bara"), 0.05);
  }

  @Test
  void gasWellAgreesWithWellSystem() {
    WellFlow inflow = inflow();
    inflow.setWellProductionIndex(PRODUCTIVITY_INDEX);
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    double[][] expected = {{50.0, 2.203e6, 135.8}, {120.0, 1.700e6, 168.8}, {200.0, 0.406e6, 233.2}};
    for (double[] row : expected) {
      double[] point = tubing.findOperatingPoint(inflow, row[0], "bara");
      assertEquals(row[1], point[0], 0.002 * row[1]);
      assertEquals(row[2], point[1], 0.1);
      assertOnBothCurves(point, inflow, row[0]);

      WellSystem well = new WellSystem("well", gas(RESERVOIR_PRESSURE));
      well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
      well.setProductionIndex(PRODUCTIVITY_INDEX * 1.0e6, "Sm3/day/bar2");
      well.setTubingLength(2500.0, "m");
      well.setTubingDiameter(0.12, "m");
      well.setTubingRoughness(2.5e-5);
      well.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
      well.setBottomHoleTemperature(90.0, "C");
      well.setVLPSolverMode(WellSystem.VLPSolverMode.BEGGS_BRILL);
      well.setWellheadPressure(row[0], "bara");
      well.run();
      assertTrue(well.isOperatingPointConverged());
      assertEquals(well.getOperatingFlowRate("Sm3/day"), point[0], 0.002 * point[0]);
      assertEquals(well.getBottomHolePressure("bara"), point[1], 0.05);
    }
  }

  /** Example in the class documentation and in docs/simulation/well_simulation_guide.md. */
  @Test
  void documentationExample() {
    WellFlow inflow = new WellFlow("inflow");
    inflow.setInletStream(gas(RESERVOIR_PRESSURE));
    inflow.setVogelParameters(1.5, 180.0, 250.0);

    TubingPerformance tubing = new TubingPerformance("tubing", inflow.getOutletStream());
    tubing.setTubingLength(2500.0, "m");
    tubing.setTubingDiameter(0.12, "m");
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);

    double[] point = tubing.findOperatingPoint(inflow, 120.0, "bara");
    assertEquals(1.70e6, point[0], 0.005e6);
    assertEquals(168.8, point[1], 0.05);
  }

  @Test
  void otherPressureUnitsGiveTheSameAnswer() {
    WellFlow inflow = inflow();
    inflow.setWellProductionIndex(PRODUCTIVITY_INDEX);
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    double[] bara = tubing.findOperatingPoint(inflow, 120.0, "bara");
    double[] barg = tubing.findOperatingPoint(inflow, 120.0 - 1.01325, "barg");
    assertEquals(bara[0], barg[0], 1.0e-4 * bara[0]);
    assertEquals(bara[1], barg[1], 0.01);
  }

  @Test
  void zeroRateMeansThatTheWellCanNotFlow() {
    WellFlow inflow = inflow();
    inflow.setWellProductionIndex(PRODUCTIVITY_INDEX);
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    for (double wellheadPressure : new double[] {245.0, 250.0, 300.0}) {
      double[] point = tubing.findOperatingPoint(inflow, wellheadPressure, "bara");
      assertEquals(0.0, point[0], 0.0);
      assertEquals(RESERVOIR_PRESSURE, point[1], 1.0e-9);
    }
  }

  @Test
  void rateFallsToZeroWhenWellheadPressureReachesTheShutInPressure() {
    WellFlow inflow = inflow();
    inflow.setWellProductionIndex(PRODUCTIVITY_INDEX);
    Stream closed = gas(RESERVOIR_PRESSURE);
    closed.setFlowRate(1.0e-3, "Sm3/day");
    closed.run();
    TubingPerformance column = tubing(closed);
    column.run();
    double shutIn = column.getWellheadPressure("bara");
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    double[] justBelow = tubing.findOperatingPoint(inflow, shutIn - 0.5, "bara");
    assertTrue(justBelow[0] > 0.0 && justBelow[0] < 0.1e6, "rate " + justBelow[0]);
    assertEquals(0.0, tubing.findOperatingPoint(inflow, shutIn + 0.5, "bara")[0], 0.0);
  }

  @Test
  void allGasInflowModelsGiveAnOperatingPoint() {
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));

    WellFlow vogel = inflow();
    vogel.setVogelParameters(1.5, 180.0, RESERVOIR_PRESSURE);
    double[] vogelPoint = tubing.findOperatingPoint(vogel, 120.0, "bara");
    assertEquals(1.70e6, vogelPoint[0], 0.01e6);
    assertOnBothCurves(vogelPoint, vogel, 120.0);

    // These three have the same inflow curve as the productivity index
    WellFlow fetkovich = inflow();
    fetkovich.setFetkovichParameters(PRODUCTIVITY_INDEX, 1.0, RESERVOIR_PRESSURE);
    WellFlow backPressure = inflow();
    backPressure.setBackpressureParameters(1.0 / PRODUCTIVITY_INDEX, 0.0, RESERVOIR_PRESSURE);
    WellFlow layers = new WellFlow("layers");
    layers.addLayer("upper", gas(RESERVOIR_PRESSURE), RESERVOIR_PRESSURE, 0.4 * PRODUCTIVITY_INDEX);
    layers.addLayer("lower", gas(RESERVOIR_PRESSURE), RESERVOIR_PRESSURE, 0.6 * PRODUCTIVITY_INDEX);
    for (WellFlow inflow : new WellFlow[] {fetkovich, backPressure, layers}) {
      assertEquals(1.700e6, tubing.findOperatingPoint(inflow, 120.0, "bara")[0], 0.003e6);
    }

    WellFlow table = inflow();
    table.setTableInflow(new double[] {100.0, 180.0, 250.0}, new double[] {2.6, 1.5, 0.0});
    assertOnBothCurves(tubing.findOperatingPoint(table, 120.0, "bara"), table, 120.0);
  }

  /**
   * Calculates the wellhead pressure of a gas condensate well by running stream and tubing.
   *
   * @param bottomHole bottom-hole pressure in bara
   * @param rate rate in Sm3/day
   * @return wellhead pressure in bara
   */
  private static double condensateWellheadPressure(double bottomHole, double rate) {
    TubingPerformance tubing = condensateTubing(bottomHole, rate);
    tubing.run();
    return tubing.getWellheadPressure("bara");
  }

  /**
   * Creates the tubing of a gas condensate well, with a correlation where the column is heaviest at low rate.
   *
   * @param pressure pressure at the bottom in bara
   * @param rate rate in Sm3/day
   * @return tubing that is not run yet
   */
  private static TubingPerformance condensateTubing(double pressure, double rate) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 90.0, pressure);
    fluid.addComponent("methane", 0.98);
    fluid.addComponent("nC10", 0.02);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("condensate", fluid);
    stream.setFlowRate(rate, "Sm3/day");
    stream.run();
    TubingPerformance tubing = tubing(stream);
    tubing.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.HAGEDORN_BROWN);
    return tubing;
  }

  @Test
  void wellThatIsBlockedAtRestStillHasAStableOperatingPoint() {
    TubingPerformance tubing = condensateTubing(120.0, 1.0e5);
    WellFlow inflow = new WellFlow("inflow");
    inflow.setInletStream(tubing.getInletStream());
    inflow.setWellProductionIndex(1.0e-5);
    assertTrue(condensateWellheadPressure(120.0, 1.0e-3) < 50.0, "At rest the column is too heavy for 50 bara");

    double[] point = tubing.findOperatingPoint(inflow, 50.0, "bara");
    assertTrue(point[0] > 0.0);
    assertEquals(50.0, condensateWellheadPressure(point[1], point[0]), 0.05);
    // Stable: at a higher rate the well gives less than the requested pressure, and at a lower rate more
    double lower = point[1] - 1.0;
    double higher = point[1] + 1.0;
    assertTrue(condensateWellheadPressure(lower, inflow.calculateInflowRate(lower, "bara")) < 50.0);
    assertTrue(condensateWellheadPressure(higher, inflow.calculateInflowRate(higher, "bara")) > 50.0);

    // The well guide says that WellSystem does not converge here
    WellSystem well = new WellSystem("well", (Stream) tubing.getInletStream());
    well.setProductionIndex(10.0, "Sm3/day/bar2");
    well.setTubingLength(2500.0, "m");
    well.setTubingDiameter(0.12, "m");
    well.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
    well.setBottomHoleTemperature(90.0, "C");
    well.setVLPSolverMode(WellSystem.VLPSolverMode.HAGEDORN_BROWN);
    well.setWellheadPressure(50.0, "bara");
    well.run();
    assertFalse(well.isOperatingPointConverged());

    // The highest wellhead pressure is found also when it lies between the search points
    double highest = 0.0;
    for (int i = 1; i < 120; i++) {
      double bottomHole = 120.0 - 0.25 * i;
      highest = Math.max(highest,
          condensateWellheadPressure(bottomHole, inflow.calculateInflowRate(bottomHole, "bara")));
    }
    assertTrue(tubing.findOperatingPoint(inflow, highest - 0.05, "bara")[0] > 0.0);
    assertEquals(0.0, tubing.findOperatingPoint(inflow, highest + 1.0, "bara")[0], 0.0);
  }

  @Test
  void liquidInflowNeedsTheMassOfTheWellStream() {
    WellFlow inflow = inflow();
    inflow.setInflowPerformance(InflowPerformance.linear(10.0, RESERVOIR_PRESSURE));
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> tubing.findOperatingPoint(inflow, 120.0, "bara"));
    assertTrue(error.getMessage().contains("setProducedMassPerStockTankVolume"));

    inflow.setProducedMassPerStockTankVolume(1500.0);
    assertOnBothCurves(tubing.findOperatingPoint(inflow, 120.0, "bara"), inflow, 120.0);
  }

  @Test
  void inflowRateAgreesWithTheRateOfARunWell() {
    WellFlow vogel = inflow();
    vogel.setVogelParameters(1.5, 180.0, RESERVOIR_PRESSURE);
    WellFlow fetkovich = inflow();
    fetkovich.setFetkovichParameters(1.0e-4, 0.9, RESERVOIR_PRESSURE);
    WellFlow backPressure = inflow();
    backPressure.setBackpressureParameters(1.0e4, 2.0e3, RESERVOIR_PRESSURE);
    WellFlow liquid = inflow();
    liquid.setInflowPerformance(InflowPerformance.linear(10.0, RESERVOIR_PRESSURE));
    liquid.setProducedMassPerStockTankVolume(1500.0);
    for (WellFlow well : new WellFlow[] {vogel, fetkovich, backPressure, liquid}) {
      well.setFlowingBottomHolePressure(170.0, "bara");
      double rate = well.calculateInflowRate(170.0, "bara");
      well.run();
      assertEquals(well.getOutletStream().getFlowRate("Sm3/day"), rate, 1.0e-3 * rate);
      assertEquals(0.0, well.calculateInflowRate(RESERVOIR_PRESSURE, "bara"), 0.0);
      assertEquals(0.0, well.calculateInflowRate(300.0, "bara"), 0.0);
    }
  }

  @Test
  void wrongInputIsRefused() {
    TubingPerformance tubing = tubing(gas(RESERVOIR_PRESSURE));
    WellFlow inflow = inflow();
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> tubing.findOperatingPoint(inflow, 120.0, "bara"));
    assertTrue(error.getMessage().contains("no inflow model"));
    inflow.setWellProductionIndex(PRODUCTIVITY_INDEX);
    assertThrows(IllegalArgumentException.class, () -> tubing.findOperatingPoint(null, 120.0, "bara"));
    assertThrows(IllegalArgumentException.class, () -> tubing.findOperatingPoint(inflow, 0.5, "bara"));
    assertThrows(IllegalArgumentException.class, () -> tubing.findOperatingPoint(inflow, Double.NaN, "bara"));
    inflow.setFlowMode(WellFlow.FlowMode.INJECTION);
    assertThrows(IllegalStateException.class, () -> tubing.findOperatingPoint(inflow, 120.0, "bara"));
  }

  @Test
  void tubingStartsAtTheTemperatureOfTheInletStream() {
    TubingPerformance tubing = tubing(gas(180.0));
    tubing.run();
    assertEquals(273.15 + 90.0, tubing.getTemperatureProfile()[0], 1.0e-6);
    tubing.setBottomHoleTemperature(100.0, "C");
    tubing.run();
    assertEquals(273.15 + 100.0, tubing.getTemperatureProfile()[0], 1.0e-6);
  }
}
