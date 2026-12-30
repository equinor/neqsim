package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.PolytropicPerformance.PropertyModel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests measured endpoints, map units, uncertainty and rejection of unsupported map points.
 * 
 * @author NeqSim contributors
 * @version 1.0
 */
class CompressorFieldPerformanceTest {
  private static final double SPEED = 10000.0;
  private static final double FLOW = 2000.0;
  private static final String METHOD = "huntington";
  private static final CompressorFieldPerformance.Uncertainty EXACT = new CompressorFieldPerformance.Uncertainty(0, 0,
      0, 0, 0, 0, 0, 0);

  /**
   * Creates an equilibrium methane endpoint.
   * 
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @return fluid
   */
  private SystemInterface gas(double temperature, double pressure) {
    SystemInterface g = new SystemSrkEos(temperature, pressure);
    g.addComponent("methane", 1.0);
    g.setMixingRule("classic");
    new ThermodynamicOperations(g).TPflash();
    g.init(3);
    return g;
  }

  /**
   * Builds a single-speed curve, with linear head and efficiency across three points.
   * 
   * @param unit head unit
   * @return chart
   */
  private CompressorChart chart(String unit) {
    CompressorChart c = new CompressorChart();
    c.setHeadUnit(unit);
    double factor = "meter".equals(unit) ? 1000.0 / 9.81 : 1.0;
    c.setCurves(new double[] {16.0, 300.0, 10.0, 1.0}, new double[] {SPEED}, new double[][] {{1000, 2000, 3000}},
        new double[][] {{240 * factor, 220 * factor, 200 * factor}}, new double[][] {{85, 80, 75}});
    return c;
  }

  /** Compares actual measured performance with the published curve units without mutating either endpoint. */
  @Test
  void reportsSignedDeviationsAndUnits() {
    SystemInterface inlet = gas(300, 10);
    SystemInterface outlet = gas(400, 30);
    PolytropicPerformance.Result measured = PolytropicPerformance.evaluate(inlet, outlet, METHOD,
        PropertyModel.GERG2008, 10, 1e-5);
    for (String units : new String[] {"meter", "kJ/kg"}) {
      CompressorFieldPerformance.Result r = CompressorFieldPerformance.evaluate(inlet, outlet, chart(units), FLOW,
          SPEED, METHOD, PropertyModel.GERG2008, EXACT);
      assertEquals(measured.getHeadJPerKg(), r.measuredHeadJPerKg(), 1e-8);
      assertEquals(measured.getEfficiency(), r.measuredEfficiency(), 1e-12);
      assertEquals(220000.0, r.mapHeadJPerKg(), 1e-6);
      assertEquals(0.8, r.mapEfficiency(), 1e-12);
      assertEquals(measured.getHeadJPerKg() - 220000.0, r.headDeviationJPerKg(), 1e-6);
      assertEquals(100.0 * (measured.getEfficiency() - 0.8), r.efficiencyDeviationPercentagePoints(), 1e-10);
      assertEquals(0, r.headDeviationStandardUncertaintyJPerKg(), 0);
    }
    assertEquals(300.0, inlet.getTemperature(), 0);
    assertEquals(10.0, inlet.getPressure(), 0);
    assertEquals(400.0, outlet.getTemperature(), 0);
    assertEquals(30.0, outlet.getPressure(), 0);
  }

  /** Independent map and endpoint contributions combine in quadrature, including flow sensitivity. */
  @Test
  void propagatesIndependentEndpointFlowAndMapUncertainty() {
    SystemInterface inlet = gas(300, 10);
    SystemInterface outlet = gas(400, 30);
    CompressorFieldPerformance.Uncertainty u = new CompressorFieldPerformance.Uncertainty(0, 0, 0, 0.5, 100, 0, 500,
        0.01);
    CompressorFieldPerformance.Result r = CompressorFieldPerformance.evaluate(inlet, outlet, chart("kJ/kg"), FLOW,
        SPEED, METHOD, PropertyModel.EOS, u);
    PolytropicPerformance.Result plus = PolytropicPerformance.evaluate(inlet, gas(400.5, 30), METHOD);
    PolytropicPerformance.Result minus = PolytropicPerformance.evaluate(inlet, gas(399.5, 30), METHOD);
    double h = (plus.getHeadJPerKg() - minus.getHeadJPerKg()) / 2;
    double eff = (plus.getEfficiency() - minus.getEfficiency()) / 2;
    // Chart slope is -20 J/kg per m3/h and -0.00005 fraction per m3/h.
    assertEquals(Math.sqrt(h * h + 2000.0 * 2000.0 + 500.0 * 500.0), r.headDeviationStandardUncertaintyJPerKg(), 1e-6);
    assertEquals(100.0 * Math.sqrt(eff * eff + 0.005 * 0.005 + 0.01 * 0.01),
        r.efficiencyDeviationStandardUncertaintyPercentagePoints(), 1e-8);
  }

  /** Rejects out-of-range nominal and perturbed points instead of claiming a measured loss. */
  @Test
  void rejectsUnqualifiedMapAndUncertainty() {
    SystemInterface inlet = gas(300, 10);
    SystemInterface outlet = gas(400, 30);
    CompressorChart chart = chart("kJ/kg");
    assertThrows(IllegalArgumentException.class,
        () -> CompressorFieldPerformance.evaluate(inlet, outlet, chart, 3500, SPEED, METHOD, PropertyModel.EOS, EXACT));
    assertThrows(IllegalArgumentException.class,
        () -> CompressorFieldPerformance.evaluate(inlet, outlet, chart, FLOW, 11000, METHOD, PropertyModel.EOS, EXACT));
    CompressorFieldPerformance.Uncertainty flow = new CompressorFieldPerformance.Uncertainty(0, 0, 0, 0, 1100, 0, 0, 0);
    assertThrows(IllegalArgumentException.class,
        () -> CompressorFieldPerformance.evaluate(inlet, outlet, chart, FLOW, SPEED, METHOD, PropertyModel.EOS, flow));
    assertThrows(IllegalArgumentException.class,
        () -> new CompressorFieldPerformance.Uncertainty(0, 0, 0, Double.NaN, 0, 0, 0, 0));
    assertThrows(IllegalArgumentException.class,
        () -> new CompressorFieldPerformance.Uncertainty(-1, 0, 0, 0, 0, 0, 0, 0));
  }

  /** Tests all four endpoint measurements and speed uncertainty using independent reference perturbations. */
  @Test
  void propagatesAllEndpointAndSpeedMeasurements() {
    double[] inputs = {10, 300, 30, 400};
    double[] sigma = {0.05, 0.25, 0.1, 0.5};
    CompressorChart map = new CompressorChart();
    map.setHeadUnit("kJ/kg");
    map.setCurves(new double[] {16, 300, 10, 1}, new double[] {9000, 11000},
        new double[][] {{900, 1800, 2700}, {1100, 2200, 3300}},
        new double[][] {{240 * 0.81, 220 * 0.81, 200 * 0.81}, {240 * 1.21, 220 * 1.21, 200 * 1.21}},
        new double[][] {{85, 80, 75}, {85, 80, 75}});
    CompressorFieldPerformance.Uncertainty u = new CompressorFieldPerformance.Uncertainty(sigma[0], sigma[1], sigma[2],
        sigma[3], 0, 100, 0, 0);
    CompressorFieldPerformance.Result r = CompressorFieldPerformance.evaluate(gas(300, 10), gas(400, 30), map, FLOW,
        SPEED, METHOD, PropertyModel.EOS, u);
    double hVariance = 0.0;
    double eVariance = 0.0;
    for (int i = 0; i < inputs.length; i++) {
      double[] low = inputs.clone();
      double[] high = inputs.clone();
      low[i] -= sigma[i];
      high[i] += sigma[i];
      PolytropicPerformance.Result a = PolytropicPerformance.evaluate(gas(low[1], low[0]), gas(low[3], low[2]), METHOD);
      PolytropicPerformance.Result b = PolytropicPerformance.evaluate(gas(high[1], high[0]), gas(high[3], high[2]),
          METHOD);
      hVariance += Math.pow((b.getHeadJPerKg() - a.getHeadJPerKg()) / 2, 2);
      eVariance += Math.pow((b.getEfficiency() - a.getEfficiency()) / 2, 2);
    }
    // Reference H(N,Q)=1000*(260-20*Q*10000/(1000*N))*(N/10000)^2; eta=0.9-0.05*Q*10000/(1000*N).
    double highHead = 1000 * (260 - 20 * FLOW * 10 / 10100) * Math.pow(1.01, 2);
    double lowHead = 1000 * (260 - 20 * FLOW * 10 / 9900) * Math.pow(0.99, 2);
    double highEff = 0.9 - 0.05 * FLOW * 10 / 10100;
    double lowEff = 0.9 - 0.05 * FLOW * 10 / 9900;
    hVariance += Math.pow((highHead - lowHead) / 2, 2);
    eVariance += Math.pow((highEff - lowEff) / 2, 2);
    assertEquals(Math.sqrt(hVariance), r.headDeviationStandardUncertaintyJPerKg(), 1e-6);
    assertEquals(100 * Math.sqrt(eVariance), r.efficiencyDeviationStandardUncertaintyPercentagePoints(), 1e-8);
  }

  /** A perturbation crossing zero pressure or the compression pressure ratio is unresolved. */
  @Test
  void rejectsInvalidEndpointPerturbation() {
    SystemInterface inlet = gas(300, 10);
    SystemInterface outlet = gas(400, 30);
    CompressorFieldPerformance.Uncertainty pressure = new CompressorFieldPerformance.Uncertainty(0, 0, 21, 0, 0, 0, 0,
        0);
    assertThrows(IllegalArgumentException.class, () -> CompressorFieldPerformance.evaluate(inlet, outlet,
        chart("kJ/kg"), FLOW, SPEED, METHOD, PropertyModel.EOS, pressure));
    assertEquals(10, inlet.getPressure(), 0);
    assertEquals(30, outlet.getPressure(), 0);
  }

  /** Head range alone is insufficient when the efficiency measurements have a narrower flow grid. */
  @Test
  void rejectsEfficiencyExtrapolationAndUninitializedCharts() {
    CompressorChart map = new CompressorChart();
    map.setHeadUnit("kJ/kg");
    map.setCurves(new double[] {16, 300, 10, 1}, new double[] {SPEED}, new double[][] {{1000, 2000, 3000}},
        new double[][] {{240, 220, 200}}, new double[][] {{1500, 2000, 2500}}, new double[][] {{85, 80, 75}});
    assertTrue("IN_RANGE".equals(map.getFlowRangeStatus(2800, SPEED)));
    assertThrows(IllegalArgumentException.class, () -> CompressorFieldPerformance.evaluate(gas(300, 10), gas(400, 30),
        map, 2800, SPEED, METHOD, PropertyModel.EOS, EXACT));
    CompressorChart uninitialized = new CompressorChart();
    uninitialized.addCurve(SPEED, new double[] {1000, 2000, 3000}, new double[] {240, 220, 200},
        new double[] {85, 80, 75});
    uninitialized.setUseCompressorChart(true);
    assertThrows(IllegalArgumentException.class, () -> CompressorFieldPerformance.evaluate(gas(300, 10), gas(400, 30),
        uninitialized, FLOW, SPEED, METHOD, PropertyModel.EOS, EXACT));
  }

  /** Apparent efficiency above one is retained as a plausibility flag, not silently called healthy. */
  @Test
  void flagsApparentNonAdiabaticEfficiency() {
    SystemInterface inlet = gas(300, 10);
    SystemInterface outlet = gas(340, 30);
    CompressorFieldPerformance.Result r = CompressorFieldPerformance.evaluate(inlet, outlet, chart("kJ/kg"), FLOW,
        SPEED, METHOD, PropertyModel.EOS, EXACT);
    assertTrue(r.measuredEfficiency() > 1.0);
    assertFalse(r.isAdiabaticEfficiencyPlausible());
  }
}
