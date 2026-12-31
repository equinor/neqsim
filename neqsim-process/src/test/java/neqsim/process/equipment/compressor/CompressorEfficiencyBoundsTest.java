package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests efficiency bounds on compressor configuration.
 */
class CompressorEfficiencyBoundsTest {
  /**
   * An efficiency that is no fraction is refused, and the compressor keeps the value it had.
   *
   * @param value efficiency that can not be used
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0000001, 1.2, 85.0, 0.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY})
  void testInvalidEfficiencyIsRefused(double value) {
    Compressor compressor = new Compressor("export compressor");
    compressor.setIsentropicEfficiency(0.78);
    compressor.setPolytropicEfficiency(0.81);

    IllegalArgumentException isentropic = assertThrows(IllegalArgumentException.class,
        () -> compressor.setIsentropicEfficiency(value));
    IllegalArgumentException polytropic = assertThrows(IllegalArgumentException.class,
        () -> compressor.setPolytropicEfficiency(value));

    assertTrue(isentropic.getMessage().contains("isentropicEfficiency " + value + " on export compressor"));
    assertTrue(polytropic.getMessage().contains("polytropicEfficiency " + value + " on export compressor"));
    assertEquals(0.78, compressor.getIsentropicEfficiency(), 0.0);
    assertEquals(0.81, compressor.getPolytropicEfficiency(), 0.0);
  }

  /**
   * A percentage gets a message with the fraction to use, and both ends of the valid range are handled.
   */
  @Test
  void testPercentageIsExplainedAndUnityIsAccepted() {
    Compressor compressor = new Compressor("export compressor");
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
        () -> compressor.setIsentropicEfficiency(85.0));
    assertTrue(refused.getMessage().contains("give 0.85"));

    compressor.setIsentropicEfficiency(1.0);
    compressor.setPolytropicEfficiency(1.0e-3);
    assertEquals(1.0, compressor.getIsentropicEfficiency(), 0.0);
    assertEquals(1.0e-3, compressor.getPolytropicEfficiency(), 0.0);
  }

  /**
   * Ensure deserialize-like direct field assignment is sanitized at run start.
   */
  @Test
  void testRunSanitizesDirectlyAssignedEfficiencyFields() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();

    Compressor compressor = new Compressor("deserialize clamp test", feed);
    compressor.setOutletPressure(40.0);

    // Simulate XStream-style direct field restoration that bypasses setters.
    compressor.isentropicEfficiency = 2.4462556625464034;
    compressor.polytropicEfficiency = 2.219867501109995;

    compressor.run();

    assertTrue(compressor.getIsentropicEfficiency() > 0.0 && compressor.getIsentropicEfficiency() <= 1.0);
    assertTrue(compressor.getPolytropicEfficiency() > 0.0 && compressor.getPolytropicEfficiency() <= 1.0);
  }

  private Stream gasFeed() {
    SystemInterface gas = new SystemSrkEos(303.15, 20.0);
    gas.addComponent("nitrogen", 0.02);
    gas.addComponent("CO2", 0.01);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.setMixingRule("classic");
    Stream feed = new Stream("gas", gas);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    return feed;
  }

  @Test
  void isentropicRunReportsEndpointHeadWithoutChangingPolytropicSetting() {
    Stream feed = gasFeed();
    Compressor compressor = new Compressor("gas compressor", feed);
    compressor.setOutletPressure(150.0);
    compressor.setPolytropicEfficiency(0.78);
    double previousHead = Double.POSITIVE_INFINITY;
    for (double efficiency : new double[] {0.70, 0.75, 0.80, 1.0}) {
      compressor.setIsentropicEfficiency(efficiency);
      compressor.run();
      double actualWork = compressor.getPower() / feed.getFlowRate("kg/sec") / 1000.0;
      double head = compressor.getPolytropicHead("kJ/kg");
      assertEquals(327.162, actualWork * efficiency, 0.01);
      assertTrue(head < previousHead);
      assertTrue(compressor.getPolytropicEfficiency() <= 1.0);
      assertEquals(head, compressor.getPolytropicHead(), 1e-9);
      assertEquals(head * 1000.0 / 9.81, compressor.getPolytropicHead("meter"), 1e-8);
      assertEquals(head / actualWork, compressor.getPolytropicEfficiency(), 1e-8);
      assertEquals(efficiency, compressor.getIsentropicEfficiency(), 1e-9);
      if (Math.abs(efficiency - 0.75) < 1e-8) {
        // A separate 40-step discharge-temperature match gives 0.79118 for this gas.
        assertEquals(0.79118, compressor.getPolytropicEfficiency(), 0.004);
        assertEquals(498.1224, compressor.getOutletStream().getTemperature("K"), 0.01);
      }
      previousHead = head;
    }
    assertEquals(327.162, previousHead, 0.01);
    compressor.setUsePolytropicCalc(true);
    assertEquals(0.78, compressor.getPolytropicEfficiency(), 0.0);
  }

  @Test
  void polytropicRunReportsOverallIsentropicWorkRatio() {
    Stream feed = gasFeed();
    SystemInterface ideal = feed.getThermoSystem().clone();
    ideal.init(2);
    double entropy = ideal.getEntropy();
    double inlet = ideal.getEnthalpy();
    ideal.setPressure(150.0);
    new ThermodynamicOperations(ideal).PSflash(entropy);
    ideal.init(2);
    double idealWork = ideal.getEnthalpy() - inlet;
    Compressor compressor = new Compressor("gas compressor", feed);
    compressor.setOutletPressure(150.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    for (String method : new String[] {"detailed", "schultz"}) {
      compressor.setPolytropicMethod(method);
      compressor.run();
      assertTrue(compressor.getPolytropicHead() > 0.0);
      assertEquals(compressor.getPolytropicHead("kJ/kg"), compressor.getPolytropicHead(), 0.0);
      assertEquals(idealWork / compressor.getPower(), compressor.getIsentropicEfficiency(), 1e-6);
      assertEquals(0.78, compressor.getPolytropicEfficiency(), 0.0);
      compressor.setPolytropicEfficiency(1.0);
      compressor.run();
      assertEquals(1.0, compressor.getIsentropicEfficiency(), 1e-7);
      assertTrue(compressor.getIsentropicEfficiency() <= 1.0);
      compressor.setPolytropicEfficiency(0.78);
    }
    compressor.setOutletPressure(20.0);
    compressor.run();
    assertEquals(1.0, compressor.getIsentropicEfficiency(), 0.0);
  }
}
