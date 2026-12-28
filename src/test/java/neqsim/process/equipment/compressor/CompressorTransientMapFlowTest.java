package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Synthetic transient map inversions from NeqSim-Colab issue 900.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CompressorTransientMapFlowTest {
  /**
   * Generate the map before changing suction pressure, keeping the outlet state fixed.
   *
   * @param suction new suction pressure in bara
   * @return initialized compressor ready for a transient step
   */
  private static Compressor example(double suction) {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 49.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.02);
    fluid.setMixingRule(2);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(3.0, "MSm3/day");
    feed.setTemperature(30.0, "C");
    feed.setPressure(49.0, "bara");
    feed.run();
    Compressor compressor = new Compressor("K", feed);
    compressor.setOutletPressure(101.5);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.77);
    compressor.setSpeed(11000.0);
    compressor.run();
    compressor.generateCompressorChart("normal curves", 5);
    compressor.getCompressorChart().setUseCompressorChart(true);
    compressor.setSolveSpeed(false);
    compressor.setSpeed(11000.0);
    compressor.run();
    compressor.setTransientCalculationMode(Compressor.TransientCalculationMode.MAP_FLOW_SOLVER);
    compressor.setCalculateSteadyState(false);
    feed.setPressure(suction, "bara");
    feed.run();
    return compressor;
  }

  /** An extrapolated root can have a zero specific work residual on either side of the digitized curve. */
  @Test
  void rejectsOffMapFlowBeforeWritingStreamsOrAdvancingTime() {
    for (double pressure : new double[] {100.0, 20.0}) {
      Compressor compressor = example(pressure);
      double inlet = compressor.getInletStream().getFlowRate("kg/hr");
      double outlet = compressor.getOutletStream().getFlowRate("kg/hr");
      double power = compressor.getPower();
      IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
      String expected = pressure == 100.0 ? "EXTRAPOLATED_LOW_FLOW" : "EXTRAPOLATED_HIGH_FLOW";
      assertTrue(error.getMessage().contains(expected), error.getMessage());
      assertEquals(inlet, compressor.getInletStream().getFlowRate("kg/hr"), 1.0e-7);
      assertEquals(outlet, compressor.getOutletStream().getFlowRate("kg/hr"), 1.0e-7);
      assertEquals(power, compressor.getPower(), 1.0e-5);
      assertEquals(0.0, compressor.getTime(), 0.0);
      compressor.getInletStream().setPressure(49.0, "bara");
      compressor.getInletStream().run();
      compressor.runTransient(0.5);
      assertEquals(2387.5, compressor.getInletStream().getFlowRate("m3/hr"), 1.0);
      assertEquals(0.5, compressor.getTime(), 0.0);
    }
  }

  /** In-range disturbances must retain the solution of head divided by fractional efficiency. */
  @Test
  void acceptsInRangeRootsAndUpdatesAllHeadUnits() {
    for (double pressure : new double[] {40.0, 49.0, 60.0}) {
      Compressor compressor = example(pressure);
      CompressorChartInterface chart = compressor.getCompressorChart();
      double work = compressor.getOutletStream().getThermoSystem().getEnthalpy("kJ/kg")
          - compressor.getInletStream().getThermoSystem().getEnthalpy("kJ/kg");
      compressor.runTransient(0.5);
      double flow = compressor.getInletStream().getFlowRate("m3/hr");
      double head = chart.getPolytropicHead(flow, compressor.getSpeed());
      assertEquals("IN_RANGE", compressor.getChartFlowStatus());
      assertEquals(work, head / compressor.getPolytropicEfficiency(), 1.0e-6);
      assertEquals(head, compressor.getPolytropicFluidHead(), 1.0e-6);
      assertEquals(head, compressor.getPolytropicHead(), 1.0e-6);
      assertEquals(head * 1000.0 / 9.81, compressor.getPolytropicHeadMeter(), 1.0e-3);
      assertTrue(compressor.getPower() > 0.0);
      if (pressure == 49.0) {
        assertEquals(93.04, head, 0.1);
        assertEquals(3.50, compressor.getPower() / 1.0e6, 0.02);
      }
    }
  }

  /** Re-express the design map in metres, preserving the underlying specific work. */
  @Test
  void supportsHeadInMeters() {
    Compressor compressor = example(49.0);
    CompressorChartInterface original = compressor.getCompressorChart();
    double[][] heads = original.getHeads();
    for (double[] curve : heads) {
      for (int i = 0; i < curve.length; i++) {
        curve[i] *= 1000.0 / 9.81;
      }
    }
    CompressorChart meters = new CompressorChart();
    meters.setHeadUnit("meter");
    meters.setCurves(new double[] {0.3, 1.0, 1.0, 1.0}, original.getSpeeds(), original.getFlows(), heads,
        original.getPolytropicEfficiencies());
    meters.setUseCompressorChart(true);
    compressor.setCompressorChart(meters);
    compressor.runTransient(0.5);
    assertEquals(2387.5, compressor.getInletStream().getFlowRate("m3/hr"), 1.0);
    assertEquals(93.04, compressor.getPolytropicFluidHead(), 0.1);
    assertEquals(compressor.getPolytropicHeadMeter(), compressor.getPolytropicHead(), 1.0e-6);
  }

  /** A matched work ratio cannot justify two negative map values, even at a digitized flow. */
  @Test
  void rejectsNegativeHeadAndEfficiencyWithMatchingWork() {
    Compressor compressor = example(49.0);
    CompressorChartInterface original = compressor.getCompressorChart();
    double[][] heads = original.getHeads();
    double[][] efficiencies = original.getPolytropicEfficiencies();
    for (double[][] values : new double[][][] {heads, efficiencies}) {
      for (double[] curve : values) {
        for (int i = 0; i < curve.length; i++) {
          curve[i] *= -1.0;
        }
      }
    }
    CompressorChart invalid = new CompressorChart();
    invalid.setHeadUnit("kJ/kg");
    invalid.setCurves(new double[] {0.3, 1.0, 1.0, 1.0}, original.getSpeeds(), original.getFlows(), heads,
        efficiencies);
    invalid.setUseCompressorChart(true);
    compressor.setCompressorChart(invalid);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
    assertTrue(error.getMessage().contains("invalid map head"), error.getMessage());
  }

  /** A plausible in-range trial returned by a stalled inverter still needs a residual check. */
  @Test
  void rejectsUnconvergedAndInvalidTrials() {
    for (double trial : new double[] {2500.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      Compressor compressor = example(49.0);
      CompressorChartInterface original = compressor.getCompressorChart();
      CompressorChart stalled = new CompressorChart() {
        private static final long serialVersionUID = 1L;

        /** {@inheritDoc} */
        @Override
        public double getFlow(double head, double speed, double guessFlow) {
          return trial;
        }
      };
      stalled.setHeadUnit("kJ/kg");
      stalled.setCurves(new double[] {0.3, 1.0, 1.0, 1.0}, original.getSpeeds(), original.getFlows(),
          original.getHeads(), original.getPolytropicEfficiencies());
      stalled.setUseCompressorChart(true);
      compressor.setCompressorChart(stalled);
      IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
      assertTrue(error.getMessage().contains(trial == 2500.0 ? "residual" : "positive finite flow"),
          error.getMessage());
      assertEquals(0.0, compressor.getTime(), 0.0);
    }
  }
}
