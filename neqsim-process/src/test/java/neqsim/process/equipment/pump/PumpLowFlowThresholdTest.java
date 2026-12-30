package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verifies that {@link Pump} interprets its low-flow bypass threshold in kg/hr, consistent with every other equipment
 * type and with {@code ProcessSystem.setSectionLowFlowThreshold(double)}.
 *
 * <p>
 * The threshold used to be compared against kg/sec inside {@code Pump.run(UUID)}, which meant a plant-wide threshold of
 * e.g. 50 kg/hr silently became 50 kg/sec (180 000 kg/hr) for pumps and bypassed them at any normal flow.
 * </p>
 *
 * @author NeqSim
 * @version $Id: $Id
 */
public class PumpLowFlowThresholdTest extends neqsim.NeqSimTest {

  /**
   * Builds a water stream at the requested mass flow.
   *
   * @param flowKgHr total mass flow in kg/hr
   * @return a ready-to-use thermodynamic system
   */
  private static SystemInterface makeLiquid(double flowKgHr) {
    SystemInterface fluid = new SystemSrkEos(298.15, 5.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate(flowKgHr, "kg/hr");
    return fluid;
  }

  /**
   * Builds and runs a single-pump process.
   *
   * @param feedKgHr pump feed mass flow in kg/hr
   * @param thresholdKgHr low-flow bypass threshold in kg/hr
   * @return the pump after the process has run
   */
  private static Pump runPump(double feedKgHr, double thresholdKgHr) {
    Stream feed = new Stream("feed", makeLiquid(feedKgHr));
    feed.setPressure(5.0, "bara");
    feed.setTemperature(25.0, "C");

    Pump pump = new Pump("pump", feed);
    pump.setOutletPressure(20.0, "bara");
    pump.setMinimumFlow(thresholdKgHr);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.run();
    return pump;
  }

  @Test
  public void thresholdIsInterpretedInKgPerHour() {
    // 1000 kg/hr feed with a 50 kg/hr threshold must NOT bypass. Under the old
    // kg/sec comparison this pump was bypassed (1000 kg/hr = 0.278 kg/sec < 50).
    Pump pump = runPump(1000.0, 50.0);

    assertTrue(pump.isActive());
    assertTrue(pump.getPower("kW") > 0.0);
    assertEquals(20.0, pump.getOutletStream().getPressure("bara"), 1e-6);
  }

  @Test
  public void flowBelowThresholdBypassesThePump() {
    Pump pump = runPump(10.0, 50.0);

    assertFalse(pump.isActive());
    assertEquals(0.0, pump.getPower("kW"), 1e-9);
    assertEquals(20.0, pump.getOutletStream().getPressure("bara"), 1e-6);
  }

  /** Water from a returning liquid loop must reach the pump on the same hybrid solve (NeqSim-Colab #603). */
  @Test
  void hybridRestoresProducedWater() {
    checkReturningWater(true);
  }

  /** The sequential dispatcher must also revisit a pump that started below its cutoff. */
  @Test
  void sequentialRestoresProducedWater() {
    checkReturningWater(false);
  }

  /**
   * Return half the mixed water through a pump. A stale bypass loses half the fresh feed even though the recycle
   * reports convergence. Test the external product independently of the recycle's convergence flag.
   *
   * @param optimized use the optimized dispatcher
   */
  private static void checkReturningWater(boolean optimized) {
    Stream feed = new Stream("fresh water", makeLiquid(1000.0));
    Stream tear = new Stream("return", makeLiquid(0.01));
    Pump pump = new Pump("produced water pump", tear);
    pump.setOutletPressure(20.0, "bara");
    pump.setMinimumFlow(50.0);
    Mixer mixer = new Mixer("water header");
    mixer.addStream(feed);
    mixer.addStream(pump.getOutletStream());
    Splitter split = new Splitter("split", mixer.getOutletStream(), 2);
    split.setSplitFactors(new double[] {0.5, 0.5});
    Recycle recycle = new Recycle("water recycle");
    recycle.addStream(split.getSplitStream(0));
    recycle.setOutletStream(tear);
    recycle.setTolerance(1e-6);
    ProcessSystem process = new ProcessSystem();
    process.setUseOptimizedExecution(optimized);
    process.add(feed);
    process.add(tear);
    process.add(pump);
    process.add(mixer);
    process.add(split);
    process.add(recycle);
    process.run();

    assertTrue(recycle.solved());
    assertEquals(1000.0, split.getSplitStream(1).getFlowRate("kg/hr"), 0.01);
    assertTrue(pump.isActive());
    assertEquals(tear.getFlowRate("kg/hr"), pump.getOutletStream().getFlowRate("kg/hr"), 0.01);
    assertTrue(pump.getPower("kW") > 0.0);
  }

  /** An explicit lock takes precedence over a restored feed. */
  @Test
  void restoredFlowHonoursManualLock() {
    Stream feed = new Stream("water", makeLiquid(0.01));
    Pump pump = new Pump("locked pump", feed);
    pump.setOutletPressure(20.0, "bara");
    pump.setMinimumFlow(50.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.run();
    assertFalse(pump.isActive());
    pump.setLockedInactive(true);
    feed.setFlowRate(1000.0, "kg/hr");
    process.run();
    assertFalse(pump.isActive());
    assertEquals(0.0, pump.getPower("kW"), 1e-9);
  }
}
