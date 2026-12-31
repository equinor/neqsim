package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pipeline.TubingPerformance.CorrelationType;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Water makes a well column heavier, and one phase gives the same pressure in all correlations. */
class WellWaterCutTest {
  private static final double DIAMETER = 0.1;

  /**
   * Creates an oil with gas and water.
   *
   * @param water moles of water per mole of oil and gas
   * @param methane moles of methane
   * @param pressure pressure in bara
   * @return solved stream of 40 t/h at 70 °C
   */
  private static Stream wellStream(double water, double methane, double pressure) {
    SystemInterface fluid = new SystemSrkEos(343.15, pressure);
    fluid.addComponent("methane", methane);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-heptane", 0.20);
    fluid.addComponent("nC10", 0.35);
    fluid.addComponent("water", water);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return solve(fluid, 40000.0);
  }

  private static Stream solve(SystemInterface fluid, double flow) {
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Weight of a column where gas and liquid move together, the lightest one possible.
   *
   * @param feed stream
   * @param height height in m
   * @return pressure in bar
   */
  private static double columnWithoutSlip(Stream feed, double height) {
    double volumeFlow = 0.0;
    SystemInterface fluid = feed.getFluid();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      volumeFlow += fluid.getPhase(i).getFlowRate("m3/sec");
    }
    return feed.getFlowRate("kg/sec") / volumeFlow * 9.80665 * height / 1.0e5;
  }

  private static double pipePressureDrop(Pipeline pipe) {
    double inlet = pipe.getInletStream().getPressure("bara");
    pipe.setLength(50.0);
    pipe.setElevation(50.0);
    pipe.setAngle(90.0);
    pipe.setDiameter(DIAMETER);
    pipe.run();
    return inlet - pipe.getOutletStream().getPressure("bara");
  }

  private static double tubingPressureDrop(Stream feed, CorrelationType correlation, double height) {
    TubingPerformance tubing = new TubingPerformance("tubing", feed);
    tubing.setLength(height);
    tubing.setDiameter(DIAMETER);
    tubing.setInclination(90.0);
    tubing.setNumberOfSegments(20);
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
    tubing.setCorrelationType(correlation);
    tubing.run();
    return feed.getPressure("bara") - tubing.getOutletStream().getPressure("bara");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void pipePressureDropRisesWithWater(boolean gray) {
    double previous = 0.0;
    for (double water : new double[] {1.0e-6, 1.0, 3.0, 6.0, 20.0}) {
      Stream feed = wellStream(water, 0.35, 60.0);
      double drop = pipePressureDrop(gray ? new PipeGray("pipe", feed) : new PipeHagedornBrown("pipe", feed));
      assertTrue(drop > previous, drop + " bar with " + water + " water, " + previous + " with less");
      assertTrue(drop > columnWithoutSlip(feed, 50.0));
      previous = drop;
    }
  }

  @ParameterizedTest
  @EnumSource(CorrelationType.class)
  void tubingPressureDropRisesWithWater(CorrelationType correlation) {
    double previous = 0.0;
    for (double water : new double[] {1.0e-6, 1.0, 3.0, 6.0, 20.0}) {
      Stream feed = wellStream(water, 0.35, 60.0);
      double drop = tubingPressureDrop(feed, correlation, 50.0);
      assertTrue(drop > previous, drop + " bar with " + water + " water, " + previous + " with less");
      assertTrue(drop > 0.99 * columnWithoutSlip(feed, 50.0), drop + " bar is lighter than the lightest column");
      previous = drop;
    }
  }

  /** The shared single-phase flow slot does not mean the fluid is gas. */
  @Test
  void liquidOnlyFlowDoesNotTriggerLeanGasWarning() {
    SystemInterface liquid = new SystemSrkEos(298.15, 10.0);
    liquid.addComponent("nC10", 1.0);
    liquid.setMixingRule("classic");
    Stream oil = solve(liquid, 1000.0);
    assertTrue(oil.getFluid().hasPhaseType("oil"));
    assertFalse(TubingPerformance.isLeanGas(oil.getFluid(), 1.0, 1.0));
  }

  @ParameterizedTest
  @EnumSource(CorrelationType.class)
  void onePhaseIsCalculatedTheSameWayInAllCorrelations(CorrelationType correlation) {
    SystemInterface gas = new SystemSrkEos(343.15, 180.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    SystemInterface water = new SystemSrkEos(343.15, 180.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    for (Stream feed : new Stream[] {solve(gas, 70000.0), solve(water, 60000.0), wellStream(1.0e-9, 0.0, 200.0),
        wellStream(3.0, 0.0, 200.0)}) {
      double reference = tubingPressureDrop(feed, CorrelationType.BEGGS_BRILL_FLOW_MAP, 1000.0);
      assertEquals(reference, tubingPressureDrop(feed, correlation, 1000.0), 0.01 * reference);
      assertTrue(reference > 0.95 * columnWithoutSlip(feed, 1000.0));
    }
  }

  @Test
  void hagedornBrownHoldupFollowsTheCharts() {
    // 1 m/s liquid and 5 m/s gas in a 0.1 m tubing. The value is a separate calculation in field units.
    double holdup = HagedornBrownHoldup.calculate(1.0, 5.0, 800.0, 1.0e-3, 0.02, 0.1, 100.0);
    assertEquals(0.2347, holdup, 1e-3);
    // In bubble flow the bubbles rise 0.8 ft/s faster than the liquid (Griffith).
    for (double gasVelocity : new double[] {0.02, 0.05, 0.10}) {
      double bubbleFlow = HagedornBrownHoldup.calculate(0.1, gasVelocity, 800.0, 1.0e-3, 0.02, 0.1, 100.0);
      assertEquals(0.244, gasVelocity / (1.0 - bubbleFlow) - 0.1 / bubbleFlow, 1e-9);
    }
  }
}
