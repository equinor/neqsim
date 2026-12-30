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
   * Generate the map before changing suction pressure, keeping the discharge pressure fixed.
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
    for (double pressure : new double[] {60.0, 20.0}) {
      Compressor compressor = example(pressure);
      double inlet = compressor.getInletStream().getFlowRate("kg/hr");
      double outlet = compressor.getOutletStream().getFlowRate("kg/hr");
      double power = compressor.getPower();
      IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
      // A low pressure ratio needs little head, so the machine runs out; a high ratio pushes it below minimum flow.
      String expected = pressure == 60.0 ? "EXTRAPOLATED_HIGH_FLOW" : "EXTRAPOLATED_LOW_FLOW";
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
    for (double pressure : new double[] {47.0, 49.0, 53.0}) {
      Compressor compressor = example(pressure);
      CompressorChartInterface chart = compressor.getCompressorChart();
      compressor.runTransient(0.5);
      double work = compressor.getOutletStream().getThermoSystem().getEnthalpy("kJ/kg")
          - compressor.getInletStream().getThermoSystem().getEnthalpy("kJ/kg");
      double flow = compressor.getInletStream().getFlowRate("m3/hr");
      double head = chart.getPolytropicHead(flow, compressor.getSpeed());
      assertEquals("IN_RANGE", compressor.getChartFlowStatus());
      assertEquals(work, head / compressor.getPolytropicEfficiency(), 1.0e-4);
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
    assertTrue(error.getMessage().contains("no stable flow"), error.getMessage());
  }

  /** A map that is flat, rising or not finite has no stable flow at the required head and must not return one. */
  @Test
  void rejectsMapsWithoutStableFlow() {
    for (String shape : new String[] {"flat", "rising", "not finite"}) {
      Compressor compressor = example(49.0);
      CompressorChartInterface original = compressor.getCompressorChart();
      CompressorChart broken = new CompressorChart() {
        private static final long serialVersionUID = 1L;

        /** {@inheritDoc} */
        @Override
        public double getPolytropicHead(double flow, double speed) {
          return "flat".equals(shape) ? 50.0 : "rising".equals(shape) ? 10.0 + 1.0e-3 * flow : Double.NaN;
        }
      };
      broken.setHeadUnit("kJ/kg");
      broken.setCurves(new double[] {0.3, 1.0, 1.0, 1.0}, original.getSpeeds(), original.getFlows(),
          original.getHeads(), original.getPolytropicEfficiencies());
      broken.setUseCompressorChart(true);
      compressor.setCompressorChart(broken);
      double inlet = compressor.getInletStream().getFlowRate("kg/hr");
      IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
      assertTrue(error.getMessage().contains("not finite".equals(shape) ? "invalid map head" : "no stable flow"),
          error.getMessage());
      assertEquals(inlet, compressor.getInletStream().getFlowRate("kg/hr"), 1.0e-7);
      assertEquals(0.0, compressor.getTime(), 0.0);
    }
  }

  /** Efficiency falls steeply towards choke, where a search on head divided by efficiency overshoots the map. */
  @Test
  void findsInRangeFlowCloseToTheEndOfTheCurve() {
    double previousFlow = 0.0;
    for (double suction : new double[] {54.0, 55.0, 56.0, 57.0}) {
      Compressor compressor = example(suction);
      compressor.runTransient(0.5);
      double flow = compressor.getInletStream().getFlowRate("m3/hr");
      assertEquals("IN_RANGE", compressor.getChartFlowStatus());
      assertTrue(flow > previousFlow, "a lower pressure ratio must give more flow");
      previousFlow = flow;
      assertMatchesSteadyState(compressor);
    }
  }

  /**
   * Compare a transient step with a steady-state run at the flow that the step found.
   *
   * @param compressor compressor after one transient step
   */
  private static void assertMatchesSteadyState(Compressor compressor) {
    double temperature = compressor.getOutletStream().getTemperature("K");
    double pressure = compressor.getOutletStream().getPressure("bara");
    double power = compressor.getPower();
    double head = compressor.getPolytropicHead();
    double margin = compressor.getDistanceToSurge();
    compressor.setCalculateSteadyState(true);
    compressor.run();
    assertEquals(compressor.getOutletStream().getPressure("bara"), pressure, 1.0e-3);
    assertEquals(compressor.getOutletStream().getTemperature("K"), temperature, 1.0e-3);
    assertEquals(compressor.getPower(), power, 1.0e-6 * power);
    assertEquals(compressor.getPolytropicHead(), head, 1.0e-6 * head);
    if (compressor.usePolytropicCalc()) {
      // Without the polytropic option run() reports a fluid head on isentropic efficiency, which moves the surge line.
      assertEquals(compressor.getDistanceToSurge(), margin, 1.0e-6);
    }
  }

  /** NeqSim-Colab issue 980: the outlet must follow suction pressure, suction temperature, speed and discharge. */
  @Test
  void outletStateFollowsOperatingPointLikeSteadyState() {
    // suction pressure [bara], suction temperature [C], discharge pressure [bara], speed [rpm]
    double[][] points = {{49.0, 30.0, 101.5, 11000.0}, {49.0, 15.0, 101.5, 11000.0}, {52.0, 30.0, 101.5, 11000.0},
        {49.0, 30.0, 97.0, 11000.0}, {49.0, 30.0, 101.5, 11200.0}};
    double previousTemperature = Double.NaN;
    for (double[] point : points) {
      Compressor compressor = example(point[0]);
      compressor.getInletStream().setTemperature(point[1], "C");
      compressor.getInletStream().run();
      compressor.getOutletStream().setPressure(point[2], "bara");
      compressor.setSpeed(point[3]);
      compressor.runTransient(0.5);
      double temperature = compressor.getOutletStream().getTemperature("K");
      assertTrue(Double.isNaN(previousTemperature) || Math.abs(temperature - previousTemperature) > 0.1,
          "the outlet temperature must move with the operating point");
      previousTemperature = temperature;
      assertEquals(point[2], compressor.getOutletStream().getPressure("bara"), 1.0e-9);
      assertMatchesSteadyState(compressor);
    }
  }

  /** The old outlet temperature is only a flash guess. */
  @Test
  void staleOutletTemperatureDoesNotChangeResult() {
    double[] flows = new double[3];
    double[] temperatures = new double[3];
    double[] powers = new double[3];
    double[] staleTemperatures = {300.0, 370.0, 430.0};
    for (int i = 0; i < staleTemperatures.length; i++) {
      Compressor compressor = example(49.0);
      compressor.getOutletStream().setTemperature(staleTemperatures[i], "K");
      compressor.getOutletStream().run();
      compressor.runTransient(0.5);
      flows[i] = compressor.getInletStream().getFlowRate("m3/hr");
      temperatures[i] = compressor.getOutletStream().getTemperature("K");
      powers[i] = compressor.getPower();
      assertEquals(flows[0], flows[i], 1.0e-3);
      assertEquals(temperatures[0], temperatures[i], 1.0e-3);
      assertEquals(powers[0], powers[i], 10.0);
    }
  }

  /** Every head relation and the reference equation must agree with its own steady-state calculation. */
  @Test
  void selectedHeadAndPropertyModelsMatchSteadyState() {
    for (String method : new String[] {"isentropic", "ideal_inlet_properties", "detailed", "schultz", "GERG-2008"}) {
      Compressor compressor = example(49.0);
      compressor.setUsePolytropicCalc(!"isentropic".equals(method));
      compressor.setUseGERG2008("GERG-2008".equals(method));
      compressor.setPolytropicMethod("isentropic".equals(method) || "GERG-2008".equals(method) ? "schultz" : method);
      compressor.runTransient(0.5);
      assertMatchesSteadyState(compressor);
    }
  }

  /** Outlet composition and mass flow must follow the suction gas. */
  @Test
  void outletTakesSuctionCompositionAndFlow() {
    Compressor compressor = example(49.0);
    compressor.getInletStream().getFluid().setMolarComposition(new double[] {0.87, 0.07, 0.045, 0.015});
    compressor.getInletStream().run();
    compressor.runTransient(0.5);
    assertEquals(0.87, compressor.getOutletStream().getFluid().getComponent("methane").getz(), 1.0e-10);
    assertEquals(compressor.getInletStream().getFlowRate("kg/hr"), compressor.getOutletStream().getFlowRate("kg/hr"),
        1.0e-6);
  }

  /** A discharge pressure at or below suction needs no head, so the map cannot define a flow. */
  @Test
  void rejectsDischargePressureBelowSuctionWithoutChangingState() {
    Compressor compressor = example(49.0);
    compressor.getOutletStream().setPressure(45.0, "bara");
    double power = compressor.getPower();
    double inlet = compressor.getInletStream().getFlowRate("kg/hr");
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> compressor.runTransient(0.5));
    assertTrue(error.getMessage().contains("positive finite specific work"), error.getMessage());
    assertEquals(power, compressor.getPower(), 1.0e-5);
    assertEquals(inlet, compressor.getInletStream().getFlowRate("kg/hr"), 1.0e-7);
    assertEquals(0.0, compressor.getTime(), 0.0);
  }
}
