package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pipeline.TubingPerformance.CorrelationType;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Liquid holdup and pressure of the well flow models with much gas, and with water next to oil. */
class WellHoldupTest {
  private static final double DIAMETER = 0.1;
  private static final double ROUGHNESS = 2.5e-5;
  private static final int SEGMENTS = 50;
  private static final String[] COMPONENTS = {"methane", "ethane", "propane", "n-heptane", "nC10", "water"};
  /** Invented gas and oil. */
  private static final double[] GAS_AND_OIL = {0.70, 0.07, 0.05, 0.06, 0.12, 0.0};
  /** Invented gas and oil with 55 mol% water. */
  private static final double[] WITH_WATER = {0.20, 0.03, 0.03, 0.05, 0.14, 0.55};
  /** Invented gas with water and no oil. */
  private static final double[] GAS_AND_WATER = {0.60, 0.0, 0.0, 0.0, 0.0, 0.40};

  private static Stream well(double[] composition, double celsius, double pressure, double flow) {
    SystemInterface fluid = new SystemSrkEos(273.15 + celsius, pressure);
    for (int i = 0; i < COMPONENTS.length; i++) {
      if (composition[i] > 0.0) {
        fluid.addComponent(COMPONENTS[i], composition[i]);
      }
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    return feed;
  }

  private static double topPressure(Pipeline pipe, double depth) {
    pipe.setLength(depth);
    pipe.setElevation(depth);
    pipe.setDiameter(DIAMETER);
    pipe.setPipeWallRoughness(ROUGHNESS);
    pipe.setNumberOfIncrements(SEGMENTS);
    pipe.run();
    return pipe.getOutletStream().getPressure("bara");
  }

  /**
   * Pressure at the top when gas and liquid move together and there is no friction. No upward flow can give more.
   *
   * @param feed stream at the bottom
   * @param depth height of the well in m
   * @return pressure in bara
   */
  private static double highestPossibleTopPressure(Stream feed, double depth) {
    SystemInterface fluid = feed.getFluid().clone();
    double massFlow = feed.getFlowRate("kg/sec");
    double pressure = fluid.getPressure("bara");
    for (int segment = 0; segment < SEGMENTS; segment++) {
      fluid.setPressure(pressure);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initProperties();
      double volumeFlow = 0.0;
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        volumeFlow += fluid.getPhase(i).getFlowRate("m3/sec");
      }
      pressure -= massFlow / volumeFlow * 9.80665 * depth / SEGMENTS / 1.0e5;
    }
    return pressure;
  }

  /** The expected values are a separate calculation with the published polynomials, see EvenSol/NeqSim-Colab#814. */
  @ParameterizedTest
  @CsvSource({"4000, 76.3, 0.159", "8000, 75.1, 0.174", "15000, 72.4, 0.189", "30000, 65.9, 0.204"})
  void hagedornBrownFollowsTheChartsInWellsWithMuchGas(double flow, double expectedTop, double expectedHoldup) {
    PipeHagedornBrown tubing = new PipeHagedornBrown("tubing", well(GAS_AND_OIL, 70.0, 100.0, flow));
    assertEquals(expectedTop, topPressure(tubing, 1500.0), 1.0);
    assertEquals(expectedHoldup, tubing.getLiquidHoldup(), 0.01);
  }

  @ParameterizedTest
  @ValueSource(doubles = {4000.0, 15000.0})
  void hagedornBrownIsTheSameInBothTubingClasses(double flow) {
    Stream feed = well(GAS_AND_OIL, 70.0, 100.0, flow);
    TubingPerformance tubing = new TubingPerformance("tubing", feed);
    tubing.setLength(1500.0);
    tubing.setDiameter(DIAMETER);
    tubing.setInclination(90.0);
    tubing.setRoughness(ROUGHNESS);
    tubing.setNumberOfSegments(SEGMENTS);
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
    tubing.setCorrelationType(CorrelationType.HAGEDORN_BROWN);
    tubing.run();
    double drop = 100.0 - tubing.getOutletStream().getPressure("bara");
    assertEquals(drop, 100.0 - topPressure(new PipeHagedornBrown("pipe", feed), 1500.0), 0.01 * drop);
  }

  @ParameterizedTest
  @ValueSource(doubles = {20000.0, 60000.0})
  void mukherjeeBrillCountsTheWater(double flow) {
    Stream feed = well(WITH_WATER, 80.0, 150.0, flow);
    assertEquals(3, feed.getFluid().getNumberOfPhases());
    double top = topPressure(new PipeMukherjeeAndBrill("tubing", feed), 1000.0);
    assertTrue(top < highestPossibleTopPressure(feed, 1000.0), top + " bara is lighter than the lightest column");
    // The liquid share is high, so the slip matters little and the models are close.
    assertEquals(topPressure(new PipeHagedornBrown("reference", feed), 1000.0), top, 0.5);
  }

  /** Values from before oil and water were combined. With one liquid the result must not change. */
  @Test
  void mukherjeeBrillIsUnchangedWithOneLiquid() {
    PipeMukherjeeAndBrill oil = new PipeMukherjeeAndBrill("oil", well(GAS_AND_OIL, 70.0, 100.0, 15000.0));
    assertEquals(62.15, topPressure(oil, 1500.0), 0.05);
    PipeMukherjeeAndBrill water = new PipeMukherjeeAndBrill("water", well(GAS_AND_WATER, 80.0, 150.0, 20000.0));
    assertEquals(120.98, topPressure(water, 1000.0), 0.05);
  }

  @Test
  void holdupOfOnePhaseIsZeroOrOne() {
    PipeHagedornBrown gas = new PipeHagedornBrown("gas",
        well(new double[] {1.0, 0.0, 0.0, 0.0, 0.0, 0.0}, 60.0, 100.0, 5000.0));
    topPressure(gas, 500.0);
    assertEquals(0.0, gas.getLiquidHoldup());
    assertTrue(gas.getMixtureDensity() > 0.0);
    PipeHagedornBrown water = new PipeHagedornBrown("water",
        well(new double[] {0.0, 0.0, 0.0, 0.0, 0.0, 1.0}, 60.0, 100.0, 20000.0));
    topPressure(water, 500.0);
    assertEquals(1.0, water.getLiquidHoldup());
    assertEquals(water.getOutletStream().getFluid().getDensity("kg/m3"), water.getMixtureDensity(), 1.0);
  }
}
