package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of phase envelopes whose bubble line rises to the pressure limit because the fluid splits into two liquids
 * (NeqSim-Colab issue 918).
 */
class PTPhaseEnvelopeOpenBubbleLineTest {

  /**
   * Makes a fluid with a cubic equation of state.
   *
   * @param model SRK or PR
   * @param mixture component names and moles, for example {@code "methane 0.7 nC10 0.3"}
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid
   */
  private static SystemInterface fluid(String model, String mixture, double temperature, double pressure) {
    SystemInterface fluid = "PR".equals(model) ? new SystemPrEos(temperature, pressure)
        : new SystemSrkEos(temperature, pressure);
    String[] parts = mixture.trim().split("\\s+");
    for (int i = 0; i < parts.length; i += 2) {
      fluid.addComponent(parts[i], Double.parseDouble(parts[i + 1]));
    }
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Traces the envelope from the dew side or the bubble side.
   *
   * @param feed fluid
   * @param bubbleFirst true to start on the bubble side
   * @return the finished tracer
   */
  private static PTPhaseEnvelopeMichelsen trace(SystemInterface feed, boolean bubbleFirst) {
    ThermodynamicOperations operations = new ThermodynamicOperations(feed);
    operations.calcPTphaseEnvelope(bubbleFirst);
    return (PTPhaseEnvelopeMichelsen) operations.getOperation();
  }

  /**
   * Counts phases with a flash, which does not use the tracer.
   *
   * @param model SRK or PR
   * @param mixture component names and moles
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return number of phases
   */
  private static int phases(String model, String mixture, double temperature, double pressure) {
    SystemInterface state = fluid(model, mixture, temperature, pressure);
    state.setMultiPhaseCheck(true);
    new ThermodynamicOperations(state).TPflash();
    return state.getNumberOfPhases();
  }

  /**
   * The mixtures of issue 918. The dew line, critical point and cricondentherm are complete, so the envelope is
   * returned. The expected critical points are the direct Heidemann-Khalil solutions given in the issue.
   *
   * @param model equation of state
   * @param mixture component names and moles
   * @param criticalTemperature critical temperature in K
   * @param criticalPressure critical pressure in bara
   * @param highestPressure cricondenbar in bara, or NaN when the pressure rises all the way from the critical point
   */
  @ParameterizedTest
  @CsvSource({"SRK, methane 0.7 nC10 0.3, 548.17, 166.5, 298.6", "SRK, methane 0.3 H2S 0.7, 334.24, 126.7, 130.1",
      "PR, propane 0.7579 n-pentane 0.9471 nitrogen 0.2799, 430.79, 64.9, 91.4",
      "PR, n-butane 1.4971 nitrogen 0.2711, 417.83, 60.9, 105.5",
      "PR, CO2 4.3721 nitrogen 1.8801 propane 0.0759, 276.55, 122.8, NaN"})
  void liquidLiquidSplitOpensTheBubbleLine(String model, String mixture, double criticalTemperature,
      double criticalPressure, double highestPressure) {
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, mixture, 300.0, 50.0), bubbleFirst);
      assertTrue(envelope.isBubbleLineOpen());
      assertFalse(envelope.isEnvelopeClosed());
      assertEquals(1, envelope.getNumberOfCriticalPoints());
      assertEquals(criticalTemperature, envelope.get("criticalPoint1")[0], 0.01);
      assertEquals(criticalPressure, envelope.get("criticalPoint1")[1], 0.05);
      double[] bar = envelope.getCricondenBar();
      assertEquals(highestPressure, bar[1], 0.1);
      if (Double.isFinite(highestPressure)) {
        assertEquals(2, phases(model, mixture, bar[0], bar[1] - 0.5));
        assertEquals(1, phases(model, mixture, bar[0], bar[1] + 0.5));
      }
      assertTrue(
          Arrays.stream(envelope.getBubblePointPressures()).filter(Double::isFinite).max().getAsDouble() > 980.0);

      double[] therm = envelope.getCricondenTherm();
      assertEquals(2, phases(model, mixture, therm[0] - 0.5, therm[1]));
      assertEquals(1, phases(model, mixture, therm[0] + 0.5, therm[1]));
    }
  }

  /** The steep line between two liquids bends back towards higher temperature before it reaches the pressure limit. */
  @Test
  void openBubbleLineCanBendBackToHigherTemperature() {
    String mixture = "CO2 0.4651 nC10 0.6539 nitrogen 0.401 i-pentane 0.437 n-butane 0.0566";
    PTPhaseEnvelopeMichelsen envelope = trace(fluid("PR", mixture, 300.0, 50.0), false);
    assertTrue(envelope.isBubbleLineOpen());
    assertEquals(550.03, envelope.get("criticalPoint1")[0], 0.01);
    double[] therm = envelope.getCricondenTherm();
    assertEquals(2, phases("PR", mixture, therm[0] - 0.5, therm[1]));
    assertEquals(1, phases("PR", mixture, therm[0] + 0.5, therm[1]));
  }

  /** A fold in the line between two liquids has a local pressure maximum with two phases above it: no cricondenbar. */
  @Test
  void foldInTheLiquidLiquidLineIsNoCricondenbar() {
    String mixture = "i-butane 0.7974 ethane 0.0765 n-pentane 0.0893 nC10 0.2846 CO2 0.2784 nitrogen 0.5673";
    PTPhaseEnvelopeMichelsen envelope = trace(fluid("PR", mixture, 300.0, 50.0), false);
    assertTrue(envelope.isBubbleLineOpen());
    assertTrue(Double.isNaN(envelope.getCricondenBar()[1]));
    assertEquals(471.90, envelope.get("criticalPoint1")[0], 0.01);
  }

  /** A pressure limit just above the dew line cannot tell an open line from an ordinary maximum above the limit. */
  @Test
  void lowPressureLimitIsStillAnError() {
    PTPhaseEnvelopeMichelsen envelope = new PTPhaseEnvelopeMichelsen(fluid("SRK", "methane 0.7 nC10 0.3", 300.0, 50.0),
        null, 1.0 - 1.0e-10, 1.0, false);
    envelope.setMaxPressure(300.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class, envelope::run);
    assertTrue(failure.getMessage().contains("bubble trace"));
    assertFalse(envelope.isBubbleLineOpen());
    // The points and the critical point stay available.
    assertEquals(548.17, envelope.get("criticalPoint1")[0], 0.01);
    assertTrue(envelope.getDewPointTemperatures().length > 10);

    envelope.setMaxPressure(1000.0);
    envelope.run();
    assertTrue(envelope.isBubbleLineOpen());
  }

  /**
   * The critical point and the dew line lie above half the pressure limit. The critical pressure is more than twice the
   * pressure at the cricondentherm, which shows that the bubble line beyond it is open. These were an error.
   *
   * @param model equation of state
   * @param mixture component names and moles
   * @param criticalPressure critical pressure in bara
   */
  @ParameterizedTest
  @CsvSource({"SRK, n-butane 0.2551 nitrogen 0.7449, 517", "SRK, CO2 0.9042 nC10 0.0958, 582",
      "PR, H2S 0.1001 n-butane 0.1013 nitrogen 0.6953 propane 0.1033, 564"})
  void bubbleLineOpensFromAHighCriticalPoint(String model, String mixture, double criticalPressure) {
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, mixture, 300.0, 50.0), bubbleFirst);
      assertTrue(envelope.isBubbleLineOpen());
      assertFalse(envelope.isDewLineOpen());
      assertEquals(criticalPressure, envelope.get("criticalPoint1")[1], 1.0);
      double[] therm = envelope.getCricondenTherm();
      assertEquals(2, phases(model, mixture, therm[0] - 0.5, therm[1]));
      assertEquals(1, phases(model, mixture, therm[0] + 0.5, therm[1]));
    }
  }

  /** An ordinary gas is unchanged: a closed envelope with both extrema. */
  @Test
  void ordinaryGasStaysClosed() {
    PTPhaseEnvelopeMichelsen envelope = trace(fluid("PR", "methane 0.8 ethane 0.15 propane 0.05", 250.0, 50.0), false);
    assertTrue(envelope.isEnvelopeClosed());
    assertFalse(envelope.isBubbleLineOpen());
    assertEquals(233.942, envelope.get("criticalPoint1")[0], 0.002);
    assertTrue(envelope.getCricondenBar()[1] >= envelope.get("criticalPoint1")[1]);
  }
}
