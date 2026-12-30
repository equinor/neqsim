package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the speed margin of an auto-sized compressor (EvenSol/NeqSim-Colab#609).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompressorAutoSizeSpeedMarginTest {

  /**
   * Builds and runs a gas compressor from 20 to 60 bara.
   *
   * @return the solved compressor
   */
  private static Compressor runCompressor() {
    SystemInterface gas = new SystemSrkEos(303.15, 20.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(80000.0, "kg/hr");
    feed.run();
    Compressor compressor = new Compressor("compressor", feed);
    compressor.setOutletPressure(60.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setSpeed(9000.0);
    compressor.run();
    return compressor;
  }

  /**
   * Reads the utilization of a capacity constraint.
   *
   * @param compressor the compressor
   * @param name the constraint name
   * @return the utilization as a fraction
   */
  private static double utilization(Compressor compressor, String name) {
    return compressor.getCapacityConstraints().get(name).getUtilization();
  }

  /**
   * Verifies that speed has the same kind of margin as power at the sizing point, and that more flow can use it.
   */
  @Test
  void testSafetyFactorAppliesToSpeed() {
    Compressor compressor = runCompressor();
    compressor.autoSize(1.2);
    compressor.run();

    assertEquals(9000.0 * 1.2, compressor.getMaximumSpeed(), 1.0e-6);
    assertEquals(1.0 / 1.2, utilization(compressor, "speed"), 0.01);
    assertTrue(utilization(compressor, "speed") <= utilization(compressor, "power"));
    assertEquals(60.0, compressor.getOutletStream().getPressure("bara"), 0.01);

    compressor.getInletStream().setFlowRate(88000.0, "kg/hr");
    compressor.getInletStream().run();
    compressor.run();
    assertEquals(60.0, compressor.getOutletStream().getPressure("bara"), 0.01);
    assertTrue(utilization(compressor, "speed") < 1.0);
  }

  /**
   * Verifies that a safety factor of one keeps the top speed line at the sizing speed.
   */
  @Test
  void testNoMarginWithoutSafetyFactor() {
    Compressor compressor = runCompressor();
    compressor.autoSize(1.0);

    assertEquals(9000.0, compressor.getMaximumSpeed(), 1.0e-6);
    assertEquals(compressor.getNumberOfSpeedCurves(), compressor.getCompressorChart().getSpeeds().length);
  }

  /**
   * Verifies that a template chart is generated at the requested speeds and not only with the same number of speeds.
   */
  @Test
  void testTemplateUsesRequestedSpeeds() {
    Compressor compressor = runCompressor();
    double[] speeds = {7000.0, 9000.0, 11000.0};

    CompressorChartInterface chart = new CompressorChartGenerator(compressor)
        .generateFromTemplate("CENTRIFUGAL_STANDARD", speeds);

    assertArrayEquals(speeds, chart.getSpeeds(), 1.0e-9);
    assertEquals(11000.0, chart.getMaxSpeedCurve(), 1.0e-9);
  }
}
