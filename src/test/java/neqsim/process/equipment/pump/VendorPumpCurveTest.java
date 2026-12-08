package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Fixed-impeller vendor curves, tested against analytical affinity laws and the pump energy balance.
 *
 * @author NeqSim
 * @version 1.0
 */
class VendorPumpCurveTest {
  /** Fourth-degree reference head from the reported case. */
  private final double[] coefficients = {200, -0.010, 2e-5, -3e-8, 5e-12};

  /**
   * Independently evaluate the specified head polynomial.
   *
   * @param q flow at 1500 rpm in m3/h
   * @return head at 1500 rpm in metres
   */
  private double head(double q) {
    return 200 - 0.010 * q + 2e-5 * q * q - 3e-8 * Math.pow(q, 3) + 5e-12 * Math.pow(q, 4);
  }

  /** Direct entry preserves arbitrary-degree head and NPSHr at multiple speeds, including endpoint clipping. */
  @Test
  void exactPolynomialAndDomain() {
    PumpChartInterface chart = new PumpChart();
    double[] npsh = {3, 0, 0, 2e-9};
    chart.setReferenceCurve(
        PumpReferenceCurve.polynomial(1500, 50, 2000, coefficients, new double[] {80}, null, 0, npsh));
    coefficients[0] = -100;
    for (double ratio : new double[] {0.8, 1, 1.1}) {
      for (int q = 100; q < 2000; q += 100) {
        assertEquals(ratio * ratio * head(q), chart.getHead(q * ratio, 1500 * ratio), 1e-10);
        assertEquals(ratio * ratio * (3 + 2e-9 * Math.pow(q, 3)), chart.getNPSHRequired(q * ratio, 1500 * ratio),
            1e-10);
        assertEquals(80, chart.getEfficiency(q * ratio, 1500 * ratio), 0);
      }
    }
    assertEquals(head(50), chart.getHead(0, 1500), 1e-12);
    assertEquals(0.64 * head(2000), chart.getHead(2000, 1200), 1e-10);
    assertTrue(Double.isNaN(chart.getShutoffHead(1200)));
    assertThrows(IllegalArgumentException.class, () -> chart.getHead(1000, 0));
  }

  /** The single reference table reproduces every knot and interpolates in the equivalent reference flow. */
  @Test
  void referenceTableAndReconfiguration() {
    PumpChartInterface chart = new PumpChart();
    double[] q = {0, 500, 1000, 1500, 1800, 2100};
    double[] required = {2.5, 3, 5, 8, 11, 16};
    chart.setReferenceCurve(PumpReferenceCurve.table(1500, q, new double[] {180, 175, 160, 145, 135, 120},
        new double[] {0, 50, 75, 80, 70, 60}, null, 0, required));
    for (int i = 0; i < q.length; i++) {
      assertEquals(required[i] * 0.64, chart.getNPSHRequired(0.8 * q[i], 1200), 1e-12);
    }
    assertEquals(167.5 * 0.64, chart.getHead(600, 1200), 1e-12);
    assertEquals(180 * 0.64, chart.getShutoffHead(1200), 1e-12);
    assertThrows(IllegalArgumentException.class, () -> PumpReferenceCurve.table(1500, new double[] {0, 2, 2},
        new double[] {1, 2, 3}, new double[] {60, 70, 80}, null, 0, null));
  }

  /** An explicitly selected fourth-degree fit reproduces the table and rejects insufficient independent samples. */
  @Test
  void selectableDegreeAndReplacement() {
    PumpChartInterface chart = new PumpChart();
    double[] q = {500, 1000, 1500, 1800, 2100};
    double[][] heads = {{head(q[0]), head(q[1]), head(q[2]), head(q[3]), head(q[4])}};
    double[][] efficiency = {{50, 75, 80, 70, 60}};
    double[][] required = {{3, 5, 8, 11, 16}};
    chart.setCurves(null, new double[] {1500}, new double[][] {q}, heads, efficiency, 4);
    chart.setNPSHCurve(required);
    for (int i = 0; i < q.length; i++) {
      assertEquals(required[0][i] * 0.64, chart.getNPSHRequired(0.8 * q[i], 1200), 1e-9);
    }
    assertEquals(head(1333) * 0.64, chart.getHead(1333 * 0.8, 1200), 1e-9);
    assertThrows(IllegalArgumentException.class,
        () -> chart.setCurves(null, new double[] {1500}, new double[][] {q}, heads, efficiency, 5));
    assertEquals(head(1333), chart.getHead(1333, 1500), 1e-9);
    chart.setCurves(null, new double[] {1000}, new double[][] {{0, 50, 100}}, new double[][] {{20, 15, 10}},
        new double[][] {{50, 60, 70}});
    assertEquals(15, chart.getHead(50, 1000), 1e-9);
    assertFalse(chart.hasNPSHCurve());
  }

  /** The stored test conditions and reference density are independent of subsequent caller edits. */
  @Test
  void chartOwnsItsReferenceConditions() {
    PumpChart chart = new PumpChart();
    double[] conditions = {18, 293.15, 1, 1, 998};
    chart.setCurves(conditions, new double[] {1500}, new double[][] {{10, 20, 30}}, new double[][] {{18, 17, 16}},
        new double[][] {{60, 70, 65}});
    conditions[4] = 500;
    assertEquals(998.0, chart.chartConditions[4], 0.0);
    assertEquals(998.0, chart.getReferenceDensity(), 0.0);
  }

  /** The continuous low-flow fit gives the same shutoff for a closed check and for vanishing forward flow. */
  @Test
  void estimatedHeadIsContinuousBelowFirstPoint() {
    PumpChart chart = new PumpChart();
    chart.setCurves(null, new double[] {1500}, new double[][] {{100, 1000, 2000}}, new double[][] {{179.8, 160, 100}},
        new double[][] {{50, 80, 60}});
    for (double ratio : new double[] {0.6, 1.0}) {
      double speed = 1500 * ratio;
      assertEquals(180 * ratio * ratio, chart.getShutoffHead(speed), 1e-9);
      double flow = Math.sqrt(0.1 / 2e-5);
      assertEquals(179.9 * ratio * ratio, chart.getHead(flow * ratio, speed), 1e-9);
      assertEquals(chart.getShutoffHead(speed), chart.getHead(1e-9, speed), 1e-9);
      assertEquals(179.8 * ratio * ratio, chart.getHead(100 * ratio - 1e-9, speed), 1e-9);
    }
  }

  /** A positive-flow run rejects zero or negative efficiency before sending nonfinite enthalpy to the flash. */
  @Test
  void physicalDataRequiredAtOperatingPoint() {
    SystemInterface liquid = new SystemSrkEos(293.15, 5);
    liquid.addComponent("nC10", 1);
    liquid.setMixingRule("classic");
    Stream feed = new Stream("feed", liquid);
    feed.setFlowRate(100000, "kg/hr");
    feed.run();
    Pump pump = new Pump("vendor pump", feed);
    pump.setSpeed(1500);
    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.polynomial(1500, 0, 500, new double[] {30},
        new double[] {10, -1}, null, 0, new double[] {-1}));
    assertThrows(IllegalArgumentException.class, pump::run);
    assertThrows(IllegalArgumentException.class, () -> pump.getPumpChart().getNPSHRequired(100, 1500));
  }

  /** The normal pump run recovers vendor shaft power under density and speed scaling. */
  @Test
  void powerCurveDrivesTheEquipment() {
    SystemInterface liquid = new SystemSrkEos(293.15, 5);
    liquid.addComponent("nC10", 1);
    liquid.setMixingRule("classic");
    Stream feed = new Stream("feed", liquid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    Pump pump = new Pump("vendor pump", feed);
    pump.setSpeed(1200);
    PumpReferenceCurve curve = PumpReferenceCurve.polynomial(1500, 0, 500, new double[] {35, -0.02}, null,
        new double[] {8000, 180}, 998, null);
    pump.getPumpChart().setReferenceCurve(curve);
    pump.run();
    double q = feed.getFlowRate("m3/hr");
    double rho = feed.getFluid().getDensity("kg/m3");
    double expected = (8000 + 180 * q / 0.8) * 0.512 * rho / 998;
    assertEquals(expected, curve.getShaftPower(q, 1200, rho), 1e-7);
    assertEquals(expected, pump.getPower("W"), 0.2);
    assertEquals((35 - 0.02 * q / 0.8) * 0.64 * rho * 9.80665 / 1e5,
        pump.getOutletStream().getPressure("bara") - feed.getPressure("bara"), 1e-8);
    assertFalse(pump.needRecalculation());
    pump.getPumpChart().setReferenceCurve(
        PumpReferenceCurve.polynomial(1500, 0, 500, new double[] {30}, new double[] {75}, null, 0, null));
    assertTrue(pump.needRecalculation());
    pump.run();
    assertFalse(pump.needRecalculation());
    pump.getPumpChart().setHeadUnit("kJ/kg");
    assertTrue(pump.needRecalculation());
  }
}
