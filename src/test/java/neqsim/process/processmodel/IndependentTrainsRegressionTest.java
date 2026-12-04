package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Behavioral regression coverage for repeated independent-train execution and profiling.
 *
 * @author NeqSim
 * @version 1.0
 */
class IndependentTrainsRegressionTest {
  /**
   * Builds the heavy-fluid fixture formerly used by the timing harnesses.
   *
   * @param optimized whether to use optimized execution
   * @return the independent trains
   */
  private ProcessSystem buildTrains(boolean optimized) {
    ProcessSystem process = new ProcessSystem("independent-trains");
    process.setUseOptimizedExecution(optimized);
    for (int i = 0; i < 4; i++) {
      SystemInterface fluid = new SystemSrkEos(298.0, 80.0);
      fluid.addComponent("nitrogen", 0.01);
      fluid.addComponent("CO2", 0.02);
      fluid.addComponent("methane", 0.65);
      fluid.addComponent("ethane", 0.10);
      fluid.addComponent("propane", 0.06);
      fluid.addComponent("i-butane", 0.02);
      fluid.addComponent("n-butane", 0.03);
      fluid.addComponent("i-pentane", 0.015);
      fluid.addComponent("n-pentane", 0.015);
      fluid.addComponent("n-hexane", 0.01);
      fluid.addComponent("n-heptane", 0.01);
      fluid.addComponent("n-octane", 0.01);
      fluid.addComponent("water", 0.02);
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      Stream feed = new Stream("feed" + i, fluid);
      feed.setFlowRate(20000, "kg/hr");
      process.add(feed);
      ThreePhaseSeparator first = new ThreePhaseSeparator("3ph" + i, feed);
      process.add(first);
      Compressor compressor = new Compressor("comp" + i, first.getGasOutStream());
      compressor.setOutletPressure(150.0);
      process.add(compressor);
      Cooler cooler = new Cooler("cool" + i, compressor.getOutletStream());
      cooler.setOutletTemperature(303.0);
      process.add(cooler);
      Separator second = new Separator("sep2-" + i, cooler.getOutletStream());
      process.add(second);
      Heater heater = new Heater("heat" + i, second.getGasOutStream());
      heater.setOutletTemperature(340.0);
      process.add(heater);
    }
    return process;
  }

  /** Repeated sequential and optimized runs must agree and report valid per-run profiling data. */
  @Test
  void repeatedRunsAgreeWithProfilingEnabled() {
    ProcessSystem sequential = buildTrains(false);
    ProcessSystem optimized = buildTrains(true);
    sequential.setProfilingEnabled(true);
    optimized.setProfilingEnabled(true);
    for (int run = 0; run < 2; run++) {
      sequential.run();
      optimized.run();
      assertTrue(sequential.getRunStatus().isSuccess());
      assertTrue(optimized.getRunStatus().isSuccess());
      for (int i = 0; i < 4; i++) {
        Heater seq = (Heater) sequential.getUnit("heat" + i);
        Heater opt = (Heater) optimized.getUnit("heat" + i);
        assertEquals(340.0, seq.getOutletStream().getTemperature(), 1e-6);
        assertEquals(seq.getOutletStream().getTemperature(), opt.getOutletStream().getTemperature(), 1e-6);
        assertTrue(seq.getOutletStream().getFlowRate("kg/hr") > 0.0);
        assertEquals(seq.getOutletStream().getFlowRate("kg/hr"), opt.getOutletStream().getFlowRate("kg/hr"), 1e-5);
      }
      for (ProcessSystem process : new ProcessSystem[] {sequential, optimized}) {
        Map<String, double[]> profile = process.getExecutionProfile();
        assertTrue(process.getLastRunElapsedMs() > 0.0);
        if (run == 0) {
          assertTrue(profile.containsKey("comp0"), "Missing cold compressor profile");
        }
        for (double[] entry : profile.values()) {
          assertTrue(entry[0] >= 0.0);
          assertTrue(entry[1] >= 1.0);
        }
      }
    }
  }
}
