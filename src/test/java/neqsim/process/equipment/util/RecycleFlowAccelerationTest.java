package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Acceleration of the return flow in a condensate loop with a gain close to one, EvenSol/NeqSim-Colab#608.
 *
 * @author NeqSim
 * @version 1.0
 */
class RecycleFlowAccelerationTest extends neqsim.NeqSimTest {
  /** Feed rates of the successive solves in kg/hr. */
  private static final double[] FEED_RATES = {1.0e5, 1.1e5, 0.8e5};

  /** Return flow after each solve in kg/hr. */
  private final double[] returnFlows = new double[FEED_RATES.length];

  /**
   * Solves a hot low-pressure separator whose recompressed and cooled gas returns its condensate.
   *
   * @param method acceleration method
   * @param flowAcceleration true to accelerate component flows
   * @return total number of recycle passes over all feed rates
   */
  private int solve(AccelerationMethod method, boolean flowAcceleration) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 100.0, 2.0);
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane", "n-heptane", "n-octane",
        "nC10"};
    double[] fractions = {0.03, 0.03, 0.08, 0.12, 0.14, 0.14, 0.14, 0.12, 0.20};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(FEED_RATES[0], "kg/hr");
    Stream tear = new Stream("tear", fluid.clone());
    tear.setFlowRate(100.0, "kg/hr");
    tear.setTemperature(303.15);

    Separator separator = new Separator("separator", feed);
    separator.addStream(tear);
    Compressor compressor = new Compressor("compressor", separator.getGasOutStream());
    compressor.setOutletPressure(12.0);
    compressor.setIsentropicEfficiency(0.75);
    Cooler cooler = new Cooler("cooler", compressor.getOutletStream());
    cooler.setOutTemperature(303.15);
    Separator scrubber = new Separator("scrubber", cooler.getOutletStream());
    ThrottlingValve valve = new ThrottlingValve("valve", scrubber.getLiquidOutStream());
    valve.setOutletPressure(2.0);
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(valve.getOutletStream());
    recycle.setOutletStream(tear);
    recycle.setTolerance(1.0e-3);
    recycle.setAccelerationMethod(method);
    recycle.setFlowAcceleration(flowAcceleration);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(tear);
    process.add(separator);
    process.add(compressor);
    process.add(cooler);
    process.add(scrubber);
    process.add(valve);
    process.add(recycle);

    int passes = 0;
    for (int i = 0; i < FEED_RATES.length; i++) {
      feed.setFlowRate(FEED_RATES[i], "kg/hr");
      process.run();
      assertTrue(recycle.solved(), method + " must converge");
      double products = separator.getLiquidOutStream().getFlowRate("kg/hr")
          + scrubber.getGasOutStream().getFlowRate("kg/hr");
      assertEquals(FEED_RATES[i], products, 1.0e-4 * FEED_RATES[i]);
      returnFlows[i] = tear.getFlowRate("kg/hr");
      passes += recycle.getIterations();
    }
    return passes;
  }

  /** Flow acceleration halves the passes of direct substitution and reaches the same return flow. */
  @Test
  void componentFlowsConvergeInHalfThePasses() {
    int direct = solve(AccelerationMethod.DIRECT_SUBSTITUTION, false);
    double[] reference = returnFlows.clone();
    int composition = solve(AccelerationMethod.WEGSTEIN, false);
    int flow = solve(AccelerationMethod.WEGSTEIN, true);
    for (int i = 0; i < reference.length; i++) {
      assertEquals(reference[i], returnFlows[i], 1.0e-3 * reference[i]);
    }
    assertTrue(2 * flow < direct, "Passes: flow " + flow + ", direct " + direct);
    assertTrue(flow < composition, "Passes: flow " + flow + ", composition " + composition);
  }

  /** The setting has no effect on direct substitution, and Broyden reaches the same solution. */
  @Test
  void otherMethodsKeepTheirSolution() {
    int direct = solve(AccelerationMethod.DIRECT_SUBSTITUTION, false);
    double[] reference = returnFlows.clone();
    assertEquals(direct, solve(AccelerationMethod.DIRECT_SUBSTITUTION, true));
    solve(AccelerationMethod.BROYDEN, true);
    for (int i = 0; i < reference.length; i++) {
      assertEquals(reference[i], returnFlows[i], 1.0e-3 * reference[i]);
    }
  }
}
