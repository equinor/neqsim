package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Operation outside the measured speed or flow range of a compressor chart must be visible to the caller.
 *
 * @author neqsim
 * @version 1.0
 */
class CompressorChartRangeIndicationTest extends NeqSimTest {
  /**
   * Build a compressor with a single-speed chart (9000 rpm, 3000 to 5000 m3/hr) and no stone wall curve.
   *
   * @param flowM3hr actual suction flow in m3/hr
   * @return configured compressor
   */
  private Compressor singleSpeedCompressor(double flowM3hr) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 30.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flowM3hr, "Am3/hr");
    feed.run();
    Compressor compressor = new Compressor("compressor", feed);
    compressor.setUsePolytropicCalc(true);
    double[][] flow = {{3000.0, 4000.0, 5000.0}};
    double[][] head = {{100.0, 90.0, 75.0}};
    double[][] efficiency = {{75.0, 78.0, 74.0}};
    compressor.getCompressorChart().setCurves(new double[] {18.0, 298.15, 30.0, 0.9}, new double[] {9000.0}, flow, head,
        flow, efficiency);
    compressor.getCompressorChart().setHeadUnit("kJ/kg");
    compressor.setSpeed(9000.0);
    return compressor;
  }

  /** A design-point run is inside both the speed and the flow range. */
  @Test
  void designPointIsInsideChart() {
    Compressor compressor = singleSpeedCompressor(4000.0);
    compressor.run();

    assertFalse(compressor.isSpeedExtrapolated());
    assertEquals("IN_RANGE", compressor.getOperatingPoint().get("chartFlowStatus"));
    assertEquals(Boolean.FALSE, compressor.getOperatingPoint().get("speedExtrapolated"));
  }

  /** A speed solve on a single-speed chart returns a fan-law speed, which must be flagged. */
  @Test
  void speedSolveOnSingleSpeedChartFlagsExtrapolatedSpeed() {
    Compressor reference = singleSpeedCompressor(4000.0);
    reference.run();
    double chartPressure = reference.getOutletStream().getPressure("bara");

    Compressor compressor = singleSpeedCompressor(4000.0);
    compressor.setOutletPressure(chartPressure * 1.1, "bara");
    compressor.setSolveSpeed(true);
    compressor.run();

    assertTrue(compressor.getSpeed() > 9100.0, "speed " + compressor.getSpeed());
    assertTrue(compressor.isSpeedExtrapolated());
    assertEquals(Boolean.TRUE, compressor.getOperatingPoint().get("speedExtrapolated"));
    compressor.reinitializeCapacityConstraints();
    assertTrue(compressor.getCapacityConstraints().get("speed").getUtilization() > 1.0);
  }

  /** Flow past the last chart point is reported even though no stone wall curve exists. */
  @Test
  void flowBeyondLastChartPointIsReportedWithoutStoneWallCurve() {
    Compressor compressor = singleSpeedCompressor(5500.0);
    compressor.run();

    assertFalse(compressor.isStoneWall());
    assertTrue(compressor.isChartExtrapolated());
    assertEquals("EXTRAPOLATED_HIGH_FLOW", compressor.getOperatingPoint().get("chartFlowStatus"));
  }
}
