package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression checks for a scrubber whose zero-flow products survive a restart (NeqSim-Colab #603).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SeparatorBypassRecoveryTest {
  /**
   * Make a two-phase feed with nonzero gas and liquid at the scrubber conditions.
   *
   * @param name stream name
   * @param rate mass flow in kg/h
   * @return equilibrated feed
   */
  private static Stream feed(String name, double rate) {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 10.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("n-heptane", 0.05);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(rate, "kg/hr");
    stream.run();
    return stream;
  }

  /** Restoring the exact pre-bypass feed must rebuild both products. */
  @Test
  void restoreFeed() {
    restart(false);
  }

  /** Changing only the bypass threshold must also refresh the products. */
  @Test
  void lowerThreshold() {
    restart(true);
  }

  /**
   * Exercise the active, bypassed and restored states on the same vessel.
   *
   * @param thresholdOnly whether to hold feed constant and vary the bypass threshold
   */
  private static void restart(boolean thresholdOnly) {
    Stream inlet = feed("feed", 1000.0);
    Separator vessel = new Separator("scrubber", inlet);
    vessel.setMinimumFlow(1.0);
    ProcessSystem process = new ProcessSystem();
    process.add(inlet);
    process.add(vessel);
    process.run();
    double gas = vessel.getGasOutStream().getFlowRate("kg/hr");
    double liquid = vessel.getLiquidOutStream().getFlowRate("kg/hr");
    assertTrue(gas > 0 && liquid > 0);
    assertEquals(1000.0, gas + liquid, 1e-6);
    if (thresholdOnly) {
      vessel.setMinimumFlow(1500.0);
    } else {
      inlet.setFlowRate(0.01, "kg/hr");
    }
    process.run();
    assertFalse(vessel.isActive());
    assertEquals(0.0, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-9);
    assertEquals(0.0, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-9);
    if (thresholdOnly) {
      vessel.setMinimumFlow(1.0);
    } else {
      inlet.setFlowRate(1000.0, "kg/hr");
    }
    process.run();
    assertTrue(vessel.isActive());
    assertEquals(gas, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(liquid, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6);
  }

  /** A manual lock takes precedence even when the feed rises above the cutoff. */
  @Test
  void manualLockSurvivesFeedRecovery() {
    Stream inlet = feed("feed", 0.01);
    Separator vessel = new Separator("scrubber", inlet);
    vessel.setMinimumFlow(1.0);
    ProcessSystem process = new ProcessSystem();
    process.add(inlet);
    process.add(vessel);
    process.run();
    vessel.setLockedInactive(true);
    inlet.setFlowRate(1000.0, "kg/hr");
    process.run();
    assertFalse(vessel.isActive());
    assertEquals(0.0, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-9);
    assertEquals(0.0, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-9);
  }

  /** A returning aqueous tracer needs a balance even when its carrier stays below the configured cutoff. */
  @Test
  void tracerReturnsBelowBulkCutoff() {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("water", 5.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream fresh = new Stream("feed", fluid);
    fresh.setFlowRate(1000.0, "kg/hr");
    fresh.run();
    Stream tear = fresh.clone("return");
    tear.setFlowRate(0.01, "kg/hr");
    fresh.setAqueousTracer("salt", 2.0, "kg/hr", "test feed");
    Separator vessel = new Separator("scrubber", tear);
    vessel.setMinimumFlow(1500.0);
    Mixer mixer = new Mixer("mix");
    mixer.addStream(fresh);
    mixer.addStream(vessel.getGasOutStream());
    mixer.addStream(vessel.getLiquidOutStream());
    Splitter split = new Splitter("split", mixer.getOutletStream(), 2);
    split.setSplitFactors(new double[] {0.5, 0.5});
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(split.getSplitStream(0));
    recycle.setAqueousTracerTolerance(1e-9, 1e-12);
    recycle.setOutletStream(tear);
    ProcessSystem process = new ProcessSystem();
    process.add(fresh);
    process.add(tear);
    process.add(vessel);
    process.add(mixer);
    process.add(split);
    process.add(recycle);
    process.run();
    assertTrue(vessel.isActive());
    assertTrue(tear.getFlowRate("kg/hr") < vessel.getMinimumFlow());
    assertTrue(recycle.solved());
    assertEquals(2.0, split.getSplitStream(1).getAqueousTracer("salt", "kg/hr"), 1e-6);
  }

  /** A return that starts dry can feed a scrubber later in the same hybrid solve. */
  @Test
  void hybridRecycle() {
    risingRecycle(true);
  }

  /** The sequential scheduler must also restore the liquid return. */
  @Test
  void sequentialRecycle() {
    risingRecycle(false);
  }

  /**
   * Recycle half the mixed feed through a scrubber and return its two products to the mixer. The only external product
   * must equal the fresh feed, even though the initial tear is below the scrubber threshold.
   *
   * @param optimized whether to use the optimized process dispatcher
   */
  private static void risingRecycle(boolean optimized) {
    Stream fresh = feed("feed", 1000.0);
    Stream tear = feed("return", 0.01);
    Separator vessel = new Separator("scrubber", tear);
    vessel.setMinimumFlow(1.0);
    Mixer mixer = new Mixer("mix");
    mixer.addStream(fresh);
    mixer.addStream(vessel.getGasOutStream());
    Stream condensate = feed("condensate", 0.01);
    Recycle liquidReturn = new Recycle("liquid return");
    liquidReturn.addStream(vessel.getLiquidOutStream());
    liquidReturn.setOutletStream(condensate);
    liquidReturn.setMinimumFlow(1.0);
    liquidReturn.setTolerance(1e-6);
    mixer.addStream(condensate);
    Splitter splitter = new Splitter("split", mixer.getOutletStream(), 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(splitter.getSplitStream(0));
    recycle.setOutletStream(tear);
    recycle.setTolerance(1e-6);
    ProcessSystem process = new ProcessSystem();
    process.setUseOptimizedExecution(optimized);
    process.add(fresh);
    process.add(tear);
    process.add(condensate);
    process.add(vessel);
    process.add(mixer);
    process.add(splitter);
    process.add(recycle);
    process.add(liquidReturn);
    process.run();
    assertTrue(tear.getFlowRate("kg/hr") > 1.0);
    assertTrue(vessel.isActive());
    assertTrue(liquidReturn.isActive());
    assertTrue(liquidReturn.solved());
    assertEquals(vessel.getLiquidOutStream().getFlowRate("kg/hr"), condensate.getFlowRate("kg/hr"), 0.01);
    assertEquals(1000.0, splitter.getSplitStream(1).getFlowRate("kg/hr"), 0.01);
  }
}
