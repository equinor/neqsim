package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Bound handling for scalar adjustments with either sign of the process gain.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AdjusterBoundsTest {
  /** The pressure falls as flow increases. An outward first guess at the cap gives no slope information. */
  @Test
  void findsInteriorFlowForPipelinePressure() {
    for (boolean minimumPressure : new boolean[] {false, true}) {
      SystemSrkEos gas = new SystemSrkEos(288.15, 100.0);
      gas.addComponent("methane", 0.9);
      gas.addComponent("ethane", 0.1);
      gas.setMixingRule("classic");
      Stream feed = new Stream("feed", gas);
      feed.setFlowRate(10.0, "MSm3/day");
      PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed);
      pipe.setLength(80000.0);
      pipe.setDiameter(0.4);
      pipe.setElevation(0.0);
      pipe.setPipeWallRoughness(15e-6);
      Adjuster adjuster = new Adjuster("rate");
      adjuster.setTargetVariable(pipe.getOutletStream(), "pressure", 60.0, "bara");
      adjuster.setAdjustedVariable(feed, "flow", "MSm3/day");
      adjuster.setMinAdjustedValue(0.5);
      adjuster.setMaxAdjustedValue(10.0);
      adjuster.setTolerance(0.01);
      adjuster.setActivateWhenLess(minimumPressure);
      ProcessSystem process = new ProcessSystem();
      process.add(feed);
      process.add(pipe);
      process.add(adjuster);
      process.run();
      assertTrue(adjuster.solved());
      assertEquals(60.0, pipe.getOutletStream().getPressure("bara"), 0.01);
      assertEquals(7.962, feed.getFlowRate("MSm3/day"), 0.01);
      assertEquals(feed.getFlowRate("MSm3/day"), pipe.getOutletStream().getFlowRate("MSm3/day"), 1e-6);
    }
  }

  /**
   * Use a controllable response so that the measured slope and the location of the root are known.
   *
   * @param x mutable input
   * @param gain output change per input change
   * @param target desired output
   * @return bounded adjuster
   */
  private Adjuster linear(double[] x, double gain, double target) {
    Adjuster adjuster = new Adjuster("linear");
    adjuster.setAdjustedValueGetter(() -> x[0]);
    adjuster.setAdjustedValueSetter(value -> x[0] = value);
    adjuster.setTargetValueCalculator(() -> gain * x[0]);
    adjuster.setTargetValue(target);
    adjuster.setMinAdjustedValue(0.0);
    adjuster.setMaxAdjustedValue(10.0);
    return adjuster;
  }

  /** Starting at either limit must permit an interior solve, including a zero input. */
  @Test
  void handlesBothGainSignsAndBothLimits() {
    for (double gain : new double[] {-2.0, 2.0}) {
      for (double start : new double[] {0.0, 10.0}) {
        double[] x = {start};
        Adjuster adjuster = linear(x, gain, 6.0 * gain);
        for (int i = 0; i < 40 && !adjuster.solved(); i++) {
          adjuster.run();
          assertTrue(x[0] >= 0.0 && x[0] <= 10.0);
        }
        assertTrue(adjuster.solved());
        assertEquals(6.0, x[0], 1e-6);
      }
    }
  }

  /** An inactive year cannot supply the slope for a new operating point. */
  @Test
  void reactivatesAtCapWhenPressureDrops() {
    double[] x = {10.0};
    double[] supply = {90.0};
    Adjuster adjuster = linear(x, -2.0, 60.0);
    adjuster.setTargetValueCalculator(() -> supply[0] - 2.0 * x[0]);
    adjuster.setActivateWhenLess(true);
    adjuster.run();
    assertTrue(adjuster.solved());
    assertEquals(10.0, x[0], 0.0);
    supply[0] = 76.0;
    adjuster.run();
    assertFalse(adjuster.solved());
    assertTrue(x[0] < 10.0);
    for (int i = 0; i < 6 && !adjuster.solved(); i++) {
      adjuster.run();
    }
    assertEquals(8.0, x[0], 1e-6);
    assertTrue(adjuster.solved());
  }

  /** A true constrained optimum must retain the actual residual. A flat response cannot establish direction. */
  @Test
  void distinguishesActiveLimitFromStagnation() {
    double[] x = {10.0};
    Adjuster adjuster = linear(x, 2.0, 22.0);
    adjuster.run();
    assertFalse(adjuster.solved());
    for (int i = 0; i < 6 && !adjuster.solved(); i++) {
      adjuster.run();
    }
    assertTrue(adjuster.solved());
    assertEquals(10.0, x[0], 1e-10);
    assertEquals(2.0, adjuster.getError(), 1e-10);
    assertTrue(adjuster.isBoundLimited());
    Adjuster flat = linear(x, 0.0, 2.0);
    for (int i = 0; i < 8; i++) {
      flat.run();
      assertFalse(flat.solved());
      assertEquals(2.0, flat.getError(), 0.0);
    }
  }
}
