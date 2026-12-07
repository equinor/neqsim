package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression checks for cold, unchanged, and changed steady-state processing.
 *
 * @author ESOL
 * @version 1.0
 */
class LargeProcessSteadyStateRegressionTest extends neqsim.NeqSimTest {
  private static final double RELATIVE_TOLERANCE = 1.0e-7;

  /**
   * A compact version of the serial benchmark's heating, cooling and separation chain.
   *
   * @author ESOL
   * @version 1.0
   */
  private static final class Fixture {
    final ProcessSystem process = new ProcessSystem("serial regression");
    final Stream feed;
    final Heater heater;
    final Cooler cooler;
    final Separator separator;

    /**
     * Create the chain with a specified feed.
     *
     * @param rate feed mass rate in kg/h
     * @param temperature feed temperature in K
     */
    Fixture(double rate, double temperature) {
      SystemInterface fluid = new SystemSrkEos(313.15, 80.0);
      String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane",
          "n-pentane", "n-hexane", "n-heptane", "n-octane"};
      double[] fractions = {0.01, 0.02, 0.65, 0.10, 0.06, 0.02, 0.03, 0.015, 0.015, 0.03, 0.03, 0.02};
      for (int i = 0; i < names.length; i++) {
        fluid.addComponent(names[i], fractions[i]);
      }
      fluid.setMixingRule(2);
      fluid.setMultiPhaseCheck(true);
      feed = new Stream("feed", fluid);
      feed.setFlowRate(rate, "kg/hr");
      feed.setTemperature(temperature, "K");
      heater = new Heater("heater", feed);
      heater.setOutletTemperature(328.15);
      cooler = new Cooler("cooler", heater.getOutletStream());
      cooler.setOutletTemperature(298.15);
      ThrottlingValve valve = new ThrottlingValve("valve", cooler.getOutletStream());
      valve.setOutletPressure(70.0, "bara");
      separator = new Separator("separator", valve.getOutletStream());
      process.add(feed);
      process.add(heater);
      process.add(cooler);
      process.add(valve);
      process.add(separator);
      process.setUseOptimizedExecution(false);
    }

    /** Run and check the same conservation thresholds as the benchmark. */
    void runAndCheck() {
      process.run();
      assertTrue(process.solved());
      StreamInterface gas = separator.getGasOutStream();
      StreamInterface liquid = separator.getLiquidOutStream();
      assertEquals(feed.getFlowRate("kg/hr"), gas.getFlowRate("kg/hr") + liquid.getFlowRate("kg/hr"),
          2.0e-6 * feed.getFlowRate("kg/hr"));
      double[] in = feed.getThermoSystem().getMolarRate();
      double[] gasMoles = gas.getThermoSystem().getMolarRate();
      double[] liquidMoles = liquid.getThermoSystem().getMolarRate();
      for (int i = 0; i < in.length; i++) {
        assertEquals(in[i], gasMoles[i] + liquidMoles[i], 2.0e-6 * Math.max(1.0e-12, Math.abs(in[i])));
      }
      double inlet = feed.getThermoSystem().getEnthalpy();
      double outlet = gas.getThermoSystem().getEnthalpy() + liquid.getThermoSystem().getEnthalpy();
      double duty = heater.getDuty() + cooler.getDuty();
      double scale = Math.max(1.0 + Math.abs(heater.getDuty()) + Math.abs(cooler.getDuty()),
          Math.max(Math.abs(inlet), Math.abs(outlet)));
      assertEquals(outlet - inlet, duty, 1.0e-5 * scale);
    }
  }

  /** Compare full outlet states across an unchanged rerun and a changed fresh fixture. */
  @Test
  void coldUnchangedAndChangedStatesAgreeWithFreshSolves() {
    Fixture warm = new Fixture(12000.0, 313.15);
    Fixture cold = new Fixture(12000.0, 313.15);
    warm.runAndCheck();
    cold.runAndCheck();
    warm.runAndCheck();
    assertProductsEqual(cold, warm);
    warm.feed.setFlowRate(12120.0, "kg/hr");
    warm.feed.setTemperature(313.65, "K");
    warm.runAndCheck();
    Fixture changed = new Fixture(12120.0, 313.65);
    changed.runAndCheck();
    assertProductsEqual(changed, warm);
  }

  /**
   * Compare both product streams and their phase properties.
   *
   * @param expected reference fixture
   * @param actual fixture under test
   */
  private static void assertProductsEqual(Fixture expected, Fixture actual) {
    assertStreamEqual(expected.separator.getGasOutStream(), actual.separator.getGasOutStream());
    assertStreamEqual(expected.separator.getLiquidOutStream(), actual.separator.getLiquidOutStream());
  }

  /**
   * Compare conditions, component rates, and phase states.
   *
   * @param expected reference stream
   * @param actual stream under test
   */
  private static void assertStreamEqual(StreamInterface expected, StreamInterface actual) {
    assertClose(expected.getFlowRate("kg/hr"), actual.getFlowRate("kg/hr"));
    assertClose(expected.getTemperature("K"), actual.getTemperature("K"));
    assertClose(expected.getPressure("bara"), actual.getPressure("bara"));
    SystemInterface left = expected.getThermoSystem();
    SystemInterface right = actual.getThermoSystem();
    assertClose(left.getEnthalpy(), right.getEnthalpy());
    assertEquals(left.getNumberOfPhases(), right.getNumberOfPhases());
    double[] leftMoles = left.getMolarRate();
    double[] rightMoles = right.getMolarRate();
    assertEquals(leftMoles.length, rightMoles.length);
    for (int i = 0; i < leftMoles.length; i++) {
      assertClose(leftMoles[i], rightMoles[i]);
    }
    for (int phase = 0; phase < left.getNumberOfPhases(); phase++) {
      assertEquals(left.getPhase(phase).getType(), right.getPhase(phase).getType());
      assertClose(left.getBeta(phase), right.getBeta(phase));
      assertClose(left.getPhase(phase).getZ(), right.getPhase(phase).getZ());
      for (int component = 0; component < left.getNumberOfComponents(); component++) {
        assertClose(left.getPhase(phase).getComponent(component).getx(),
            right.getPhase(phase).getComponent(component).getx());
      }
    }
  }

  /**
   * Compare numerical state fields using the benchmark's comparison tolerance.
   *
   * @param expected reference value
   * @param actual actual value
   */
  private static void assertClose(double expected, double actual) {
    assertEquals(expected, actual, Math.max(1.0e-10, RELATIVE_TOLERANCE * Math.abs(expected)));
  }
}
