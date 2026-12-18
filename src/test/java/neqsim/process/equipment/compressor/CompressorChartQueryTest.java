package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for formerly constant public map queries.
 *
 * @author NeqSim
 * @version 1.0
 */
class CompressorChartQueryTest {
  /**
   * Loads a synthetic digitized map with meaningful flow endpoints.
   *
   * @param chart backend to exercise
   */
  private void load(CompressorChart chart) {
    chart.setCurves(new double[] {300, 5, 10, 18}, new double[] {9000}, new double[][] {{100, 200, 300}},
        new double[][] {{100, 80, 50}}, new double[][] {{70, 80, 70}});
  }

  /** Checks both polynomial and alternative interpolation backends. */
  @Test
  void limitsAndEfficiencyAreEvaluated() {
    for (CompressorChart chart : new CompressorChart[] {new CompressorChart(),
        new CompressorChartAlternativeMapLookup()}) {
      load(chart);
      assertTrue(chart.checkSurge2(99, 9000));
      assertFalse(chart.checkSurge2(100, 9000));
      assertTrue(chart.checkStoneWall(301, 9000));
      assertFalse(chart.checkStoneWall(300, 9000));
      assertEquals(chart.getPolytropicEfficiency(200, 9000), chart.polytropicEfficiency(200, 9000), 1e-8);
      assertTrue(chart.polytropicEfficiency(200, 9000) < 100);
      chart.addSurgeCurve(new double[] {100}, new double[] {100});
      assertTrue(chart.checkSurge1(99, 100));
      assertFalse(chart.checkSurge1(100, 100));
      assertThrows(IllegalArgumentException.class, () -> chart.getFlowRangeStatus(Double.NaN, 9000));
    }
  }

  /** Checks missing map evidence is not silently a negative limit test. */
  @Test
  void unresolvedQueriesFailExplicitly() {
    CompressorChart empty = new CompressorChart();
    assertThrows(IllegalStateException.class, () -> empty.checkSurge1(100, 50));
    assertThrows(IllegalStateException.class, () -> empty.checkSurge2(100, 9000));
    assertThrows(IllegalStateException.class, () -> empty.checkStoneWall(100, 9000));
    assertThrows(IllegalArgumentException.class, () -> empty.checkSurge2(100, Double.NaN));
  }

  /** Checks the lowercase stonewall alias dispatches to the MW interpolated boundary. */
  @Test
  void molecularWeightBoundsUseBothMaps() {
    CompressorChartMWInterpolation chart = new CompressorChartMWInterpolation();
    chart.addMapAtMW(18, new double[] {9000}, new double[][] {{100, 200, 300}}, new double[][] {{100, 80, 50}},
        new double[][] {{70, 80, 70}});
    chart.addMapAtMW(22, new double[] {9000}, new double[][] {{200, 400, 600}}, new double[][] {{100, 80, 50}},
        new double[][] {{70, 80, 70}});
    chart.setOperatingMW(20);
    assertEquals(450, chart.getStonewallFlowAtSpeed(9000), 1e-8);
    assertTrue(chart.checkStoneWall(451, 9000));
    assertFalse(chart.checkStoneWall(450, 9000));
    assertTrue(chart.checkSurge2(149, 9000));
  }

  /** Off-grid speed queries must use the local bracket, independent of curve and point order. */
  @Test
  void speedLimitsInterpolateBetweenDigitizedLines() {
    CompressorChart chart = new CompressorChart();
    assertTrue(Double.isNaN(chart.getSurgeFlowAtSpeed(8500)));
    chart.addCurve(9000, new double[] {9000, 5833, 7000}, new double[] {40.5, 81, 69}, new double[] {65, 72, 75});
    assertEquals(5833, chart.getSurgeFlowAtSpeed(8500), 0.0);
    chart.addCurve(7000, new double[] {4537, 6000, 7000}, new double[] {49, 39, 24.5}, new double[] {72, 75, 65});
    chart.addCurve(10000, new double[] {6600, 9000, 10000}, new double[] {100, 75, 50}, new double[] {72, 75, 65});
    chart.addCurve(8000, new double[] {5185, 6500, 8000}, new double[] {64, 55, 32}, new double[] {72, 75, 65});
    assertEquals(4537, chart.getSurgeFlowAtSpeed(6500), 0.0);
    assertEquals(6600, chart.getSurgeFlowAtSpeed(10500), 0.0);
    assertEquals(5833, chart.getSurgeFlowAtSpeed(9000), 0.0);
    assertEquals(4796.2, chart.getSurgeFlowAtSpeed(7400), 1.0e-9);
    assertEquals(4925.8, chart.getSurgeFlowAtSpeed(7600), 1.0e-9);
    assertEquals(5509, chart.getSurgeFlowAtSpeed(8500), 1.0e-9);
    assertEquals(72.25, chart.getSurgeHeadAtSpeed(8500), 1.0e-9);
    assertEquals(8500, chart.getStonewallFlowAtSpeed(8500), 1.0e-9);
    assertEquals(36.125, chart.getStoneWallHeadAtSpeed(8500), 1.0e-9);
    assertTrue(chart.checkSurge2(5400, 8500));
    assertFalse(chart.checkSurge2(5509, 8500));
    assertEquals("EXTRAPOLATED_LOW_FLOW", chart.getFlowRangeStatus(5400, 8500));
    assertEquals("IN_RANGE", chart.getFlowRangeStatus(8300, 8500));
    assertTrue(chart.checkStoneWall(8501, 8500));
    for (double rpm : new double[] {7500, 8000, 8500, 9000}) {
      assertEquals(chart.getSurgeFlowAtSpeed(rpm - 1.0e-6), chart.getSurgeFlowAtSpeed(rpm + 1.0e-6), 2.0e-6);
    }
  }
}
