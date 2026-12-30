package neqsim.process.equipment.splitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the design-flow capacity limit of {@link Splitter}.
 *
 * @author neqsim
 * @version 1.0
 */
class SplitterCapacityTest {

  /**
   * Builds a run two-way splitter on a gas feed.
   *
   * @return the splitter
   */
  private static Splitter runSplitter() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    Splitter splitter = new Splitter("splitter", feed, 2);
    splitter.setSplitFactors(new double[] {0.6, 0.4});
    splitter.run();
    return splitter;
  }

  /** A splitter without any limit stays unconstrained. */
  @Test
  void noLimitMeansNoConstraint() {
    Splitter splitter = runSplitter();
    assertTrue(splitter.getCapacityConstraints().isEmpty());
    assertFalse(splitter.isCapacityAnalysisEnabled());
  }

  /** A user design flow gives a utilization that follows the load. */
  @Test
  void designFlowUtilizationFollowsLoad() {
    Splitter splitter = runSplitter();
    splitter.setMaxDesignVolumeFlow(splitter.getInletStream().getFlowRate("m3/hr") * 2.0);
    assertTrue(splitter.isCapacityAnalysisEnabled());
    assertEquals(0.5, splitter.getMaxUtilization(), 1e-6);

    splitter.getInletStream().setFlowRate(150000.0, "kg/hr");
    splitter.getInletStream().run();
    splitter.run();
    assertEquals(1.5, splitter.getMaxUtilization(), 1e-3);
    assertTrue(splitter.isCapacityExceeded());

    splitter.setMaxDesignVolumeFlow(0.0);
    assertTrue(splitter.getCapacityConstraints().isEmpty());
  }

  /** Auto-sizing sets the design flow and makes the splitter visible to the bottleneck search. */
  @Test
  void autoSizeSetsDesignFlow() {
    Splitter splitter = runSplitter();
    ProcessSystem process = new ProcessSystem();
    process.add(splitter.getInletStream());
    process.add(splitter);
    process.run();
    assertEquals(1, process.autoSizeEquipment(1.25));
    assertEquals(0.8, splitter.getMaxUtilization(), 1e-6);
    assertEquals("volumeFlow", process.findBottleneck().getConstraint().getName());
  }

  /** The design-flow limit survives a transient checkpoint. */
  @Test
  void designFlowSurvivesTransientCheckpoint() {
    Splitter splitter = runSplitter();
    splitter.setMaxDesignVolumeFlow(splitter.getInletStream().getFlowRate("m3/hr") * 2.0);
    Splitter.TransientState state = splitter.captureTransientState();
    splitter.restoreTransientState(state);
    assertEquals(0.5, splitter.getMaxUtilization(), 1e-6);
  }
}
