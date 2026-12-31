package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests that the distance to stone wall is measured at the running speed, and that the surge and stone wall curves are
 * read in the head unit of the map.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompressorStoneWallDistanceTest {
  /** Speed of the speed line that the map is scaled from. */
  private static final double REFERENCE_SPEED = 10000.0;
  /** Last flow of the reference speed line. */
  private static final double REFERENCE_CHOKE_FLOW = 10400.0;
  private static final double[] SPEEDS = {7000.0, 8000.0, 9000.0, 10000.0, 11000.0};
  private static final double[] FLOW = {5600.0, 6500.0, 7500.0, 8500.0, 9500.0, REFERENCE_CHOKE_FLOW};
  private static final double[] HEAD = {92.0, 90.0, 85.0, 76.5, 64.0, 49.0};
  private static final double[] EFFICIENCY = {72.0, 77.0, 80.0, 79.5, 75.0, 67.0};

  /**
   * Multiply all values by one factor.
   *
   * @param values numbers to scale
   * @param factor factor to use
   * @return new array with the scaled numbers
   */
  private static double[] scaled(double[] values, double factor) {
    double[] result = values.clone();
    for (int i = 0; i < result.length; i++) {
      result[i] *= factor;
    }
    return result;
  }

  /**
   * Chart units for one kJ/kg.
   *
   * @param headUnit "meter" or "kJ/kg"
   * @return conversion factor
   */
  private static double headFactor(String headUnit) {
    return "meter".equals(headUnit) ? 1000.0 / 9.81 : 1.0;
  }

  /**
   * Compressor with a five-speed map that follows the fan laws, and generated surge and stone wall curves.
   *
   * @param chartType map type
   * @param headUnit head unit of the map
   * @param massFlow gas flow in kg/s
   * @return compressor that has not run yet
   */
  private static Compressor compressor(String chartType, String headUnit, double massFlow) {
    SystemInterface gas = new SystemSrkEos(303.15, 40.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    Stream suction = new Stream("suction", gas);
    suction.setFlowRate(massFlow, "kg/sec");
    suction.run();
    Compressor compressor = new Compressor("compressor", suction);
    compressor.setUsePolytropicCalc(true);
    compressor.setCompressorChartType(chartType);
    double[][] flows = new double[SPEEDS.length][];
    double[][] heads = new double[SPEEDS.length][];
    double[][] efficiencies = new double[SPEEDS.length][];
    for (int i = 0; i < SPEEDS.length; i++) {
      double ratio = SPEEDS[i] / REFERENCE_SPEED;
      flows[i] = scaled(FLOW, ratio);
      heads[i] = scaled(HEAD, ratio * ratio * headFactor(headUnit));
      efficiencies[i] = EFFICIENCY.clone();
    }
    CompressorChartInterface chart = compressor.getCompressorChart();
    chart.setHeadUnit(headUnit);
    chart.setCurves(new double[] {30.0, 40.0, 32.1, 18.55}, SPEEDS, flows, heads, flows, efficiencies);
    chart.generateSurgeCurve();
    chart.generateStoneWallCurve();
    chart.setUseCompressorChart(true);
    return compressor;
  }

  /**
   * Run at one speed and return the stone wall flow that the distance corresponds to.
   *
   * @param compressor compressor to run
   * @param speed speed in rpm
   * @return stone wall flow in m3/hr
   */
  private static double runAndGetStoneWallFlow(Compressor compressor, double speed) {
    compressor.setSpeed(speed);
    compressor.run();
    return compressor.getInletStream().getFlowRate("m3/hr") * (1.0 + compressor.getDistanceToStoneWall());
  }

  /** The operating head is above the end of the stone wall curve, as at any normal operating point. */
  @ParameterizedTest
  @CsvSource({"interpolate and extrapolate,kJ/kg", "interpolate and extrapolate,meter", "interpolate,kJ/kg",
      "interpolate,meter", "fan law,kJ/kg", "fan law,meter"})
  void usesTheEndOfTheRunningSpeedLine(String chartType, String headUnit) {
    for (double speed : new double[] {8000.0, 9500.0, 10000.0}) {
      Compressor compressor = compressor(chartType, headUnit, 60.0);
      double expected = REFERENCE_CHOKE_FLOW * speed / REFERENCE_SPEED;
      assertEquals(expected, runAndGetStoneWallFlow(compressor, speed), 1.0e-3 * expected);
      assertFalse(compressor.isStoneWall());
    }
  }

  /** The margin and the stone wall flag must agree on both sides of the limit. */
  @ParameterizedTest
  @ValueSource(strings = {"kJ/kg", "meter"})
  void marginAndFlagAgreeOnBothSidesOfTheLimit(String headUnit) {
    Compressor below = compressor("interpolate and extrapolate", headUnit, 88.0);
    assertEquals(REFERENCE_CHOKE_FLOW, runAndGetStoneWallFlow(below, REFERENCE_SPEED), 10.0);
    assertTrue(below.getDistanceToStoneWall() > 0.0);
    assertFalse(below.isStoneWall());
    assertTrue(below.isSimulationValid(), () -> below.getSimulationValidationErrors().toString());
    assertEquals("none", below.getOperatingPoint().get("limitingConstraint"));

    Compressor beyond = compressor("interpolate and extrapolate", headUnit, 95.0);
    assertEquals(REFERENCE_CHOKE_FLOW, runAndGetStoneWallFlow(beyond, REFERENCE_SPEED), 10.0);
    assertTrue(beyond.getDistanceToStoneWall() < 0.0);
    assertTrue(beyond.isStoneWall());
    assertFalse(beyond.isSimulationValid());
    assertEquals("stonewall", beyond.getOperatingPoint().get("limitingConstraint"));
  }

  /** A vendor curve that is stricter than the end of the speed lines sets the limit where it crosses the speed line. */
  @ParameterizedTest
  @CsvSource({"interpolate and extrapolate,kJ/kg", "interpolate and extrapolate,meter", "interpolate,kJ/kg",
      "fan law,kJ/kg"})
  void followsAStricterVendorCurve(String chartType, String headUnit) {
    double[] vendorFlow = scaled(SPEEDS, 9500.0 / REFERENCE_SPEED);
    double[] vendorHead = new double[SPEEDS.length];
    for (int i = 0; i < SPEEDS.length; i++) {
      vendorHead[i] = 64.0 * Math.pow(SPEEDS[i] / REFERENCE_SPEED, 2.0) * headFactor(headUnit);
    }
    for (double speed : new double[] {9500.0, 10000.0}) {
      Compressor compressor = compressor(chartType, headUnit, 60.0);
      compressor.getCompressorChart().setStoneWallCurve(new SafeSplineStoneWallCurve(vendorFlow, vendorHead));
      double expected = 9500.0 * speed / REFERENCE_SPEED;
      assertEquals(expected, runAndGetStoneWallFlow(compressor, speed), 2.0e-3 * expected);
    }
  }

  /** The end of the nearest speed line follows the fan law when the speed is outside the map. */
  @ParameterizedTest
  @ValueSource(doubles = {6000.0, 12000.0})
  void scalesTheLimitOutsideTheMapSpeeds(double speed) {
    double expected = REFERENCE_CHOKE_FLOW * speed / REFERENCE_SPEED;
    Compressor compressor = compressor("fan law", "kJ/kg", 0.6 * 88.0 * speed / REFERENCE_SPEED);
    assertEquals(expected, runAndGetStoneWallFlow(compressor, speed), 5.0e-3 * expected);
  }

  /** Surge values must not depend on the head unit of the map. */
  @Test
  void surgeMarginDoesNotDependOnTheHeadUnit() {
    Compressor specificWork = compressor("interpolate and extrapolate", "kJ/kg", 66.7);
    Compressor metres = compressor("interpolate and extrapolate", "meter", 66.7);
    runAndGetStoneWallFlow(specificWork, REFERENCE_SPEED);
    runAndGetStoneWallFlow(metres, REFERENCE_SPEED);
    assertEquals(0.462, specificWork.getDistanceToSurge(), 1.0e-3);
    assertEquals(specificWork.getDistanceToSurge(), metres.getDistanceToSurge(), 1.0e-6);
    assertEquals(specificWork.getSurgeFlowRate(), metres.getSurgeFlowRate(), 1.0e-2);
    assertEquals(specificWork.getSurgeFlowRateMargin(), metres.getSurgeFlowRateMargin(), 1.0e-2);
    assertEquals(specificWork.getSurgeFlowRateStd(), metres.getSurgeFlowRateStd(), 1.0);
  }

  /** A surge curve can be used without a map. The head unit of the unused map must then not matter. */
  @Test
  void surgeCurveWithoutAMapIsReadInSpecificWork() {
    Compressor compressor = new Compressor("curve only", compressor("interpolate", "kJ/kg", 60.0).getInletStream());
    compressor.setOutletPressure(70.0, "bara");
    compressor.run();
    double head = compressor.getPolytropicFluidHead();
    compressor.getCompressorChart().getSurgeCurve().setCurve(new double[0], new double[] {3000.0, 4000.0, 5000.0},
        new double[] {head - 20.0, head, head + 20.0});
    assertEquals("meter", compressor.getCompressorChart().getHeadUnit());
    assertEquals(4000.0, compressor.getSurgeFlowRate(), 1.0e-6);
  }

  /** Without speed lines there is no limit to measure against. */
  @Test
  void withoutAMapTheDistanceIsInfinite() {
    Compressor compressor = new Compressor("no map", compressor("interpolate", "kJ/kg", 60.0).getInletStream());
    assertEquals(Double.POSITIVE_INFINITY, compressor.getDistanceToStoneWall());
  }

  /** The Khader map interpolates between its speed lines instead of taking the nearest one. */
  @Test
  void khaderMapInterpolatesTheEndOfTheSpeedLines() {
    SystemInterface gas = new SystemSrkEos(303.15, 40.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    CompressorChartKhader2015 chart = new CompressorChartKhader2015(gas, gas, 0.9);
    double[] speeds = {9000.0, 10000.0, 11000.0};
    double[][] flows = {scaled(FLOW, 0.9), FLOW.clone(), scaled(FLOW, 1.1)};
    double[][] heads = {scaled(HEAD, 0.81), HEAD.clone(), scaled(HEAD, 1.21)};
    double[][] efficiencies = {EFFICIENCY.clone(), EFFICIENCY.clone(), EFFICIENCY.clone()};
    chart.setCurves(new double[] {30.0, 40.0, 32.1, 16.04}, speeds, flows, heads, flows, efficiencies);
    chart.generateRealCurvesForFluid();
    assertEquals(0.94 * REFERENCE_CHOKE_FLOW, chart.getStoneWallFlowAtSpeed(9400.0), 1.0);
    assertEquals(0.94 * FLOW[0], chart.getSurgeFlowAtSpeed(9400.0), 1.0);
    assertEquals(0.94 * 0.94 * 49.0, chart.getStoneWallHeadAtSpeed(9400.0), 0.05);
    assertEquals(0.94 * 0.94 * 92.0, chart.getSurgeHeadAtSpeed(9400.0), 0.05);
  }
}
