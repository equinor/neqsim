package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of phase envelopes of gases with much hydrogen, helium or neon (NeqSim-Colab issue 839). The dew line rises to
 * the pressure limit, or the critical point lies at several hundred bara and the bubble line rises from there.
 */
class PTPhaseEnvelopeOpenDewLineTest {
  /** Refinery gas of the issue. */
  private static final String REFINERY_GAS = "hydrogen 0.60 methane 0.20 ethane 0.10 propane 0.07 n-butane 0.03";

  /**
   * Makes a fluid with a cubic equation of state.
   *
   * @param model SRK or PR
   * @param mixture component names and moles, for example {@code "hydrogen 0.6 methane 0.4"}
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
   * Blends hydrogen into the natural gas of the issue.
   *
   * @param hydrogen mole fraction of hydrogen
   * @return component names and moles
   */
  private static String blend(double hydrogen) {
    double gas = 1.0 - hydrogen;
    return (hydrogen > 0.0 ? "hydrogen " + hydrogen + " " : "") + "methane " + 0.86 * gas + " ethane " + 0.06 * gas
        + " propane " + 0.025 * gas + " i-butane " + 0.007 * gas + " n-butane " + 0.007 * gas + " n-pentane "
        + 0.004 * gas + " n-hexane " + 0.002 * gas + " nitrogen " + 0.02 * gas + " CO2 " + 0.015 * gas;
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
   * Checks the cricondentherm with flashes on both sides of it.
   *
   * @param model SRK or PR
   * @param mixture component names and moles
   * @param envelope finished tracer
   */
  private static void assertCricondentherm(String model, String mixture, PTPhaseEnvelopeMichelsen envelope) {
    double[] therm = envelope.getCricondenTherm();
    assertEquals(2, phases(model, mixture, therm[0] - 0.5, therm[1]));
    assertEquals(1, phases(model, mixture, therm[0] + 0.5, therm[1]));
  }

  /**
   * The dew line has no critical point below 1000 bara. The line and the cricondentherm are returned from both starting
   * sides, and no cricondenbar is claimed.
   *
   * @param model equation of state
   * @param mixture component names and moles, or the hydrogen fraction in the natural gas of the issue
   * @param cricondentherm expected cricondentherm in degrees Celsius
   */
  @ParameterizedTest
  @CsvSource({"SRK, 0.45, -1.0", "SRK, 0.60, -5.1", "SRK, 0.95, -37.8", "PR, 0.45, -4.1", "PR, 0.95, -42.6",
      "SRK, " + REFINERY_GAS + ", 29.4", "PR, " + REFINERY_GAS + ", 25.0",
      "SRK, hydrogen 0.55 methane 0.25 CO 0.08 nitrogen 0.05 ethylene 0.04 CO2 0.03, -77.7"})
  void dewLineRisesToThePressureLimit(String model, String mixture, double cricondentherm) {
    String gas = mixture.contains(" ") ? mixture : blend(Double.parseDouble(mixture));
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, gas, 288.15, 1.01325), bubbleFirst);
      assertTrue(envelope.isDewLineOpen());
      assertFalse(envelope.isBubbleLineOpen());
      assertFalse(envelope.isEnvelopeClosed());
      assertEquals(0, envelope.getNumberOfCriticalPoints());
      assertTrue(Double.isNaN(envelope.getCricondenBar()[1]));
      assertEquals(cricondentherm, envelope.getCricondenTherm()[0] - 273.15, 0.1);
      assertCricondentherm(model, gas, envelope);

      double[] pressures = envelope.getDewPointPressures();
      assertTrue(Arrays.stream(pressures).filter(Double::isFinite).max().getAsDouble() > 980.0);
      // The line really goes on at the cut: two phases on its cold side and one phase on its warm side.
      double cut = envelope.getOpenDewLineTemperature();
      assertEquals(2, phases(model, gas, cut - 3.0, 990.0));
      assertEquals(1, phases(model, gas, cut + 3.0, 990.0));
    }
  }

  /**
   * The critical point lies between 350 and 950 bara, where the envelope is steep. The passage used to be abandoned
   * there, and the critical pressure was returned as cricondenbar although there are two phases above it.
   *
   * @param model equation of state
   * @param mixture component names and moles, or the hydrogen fraction in the natural gas of the issue
   * @param criticalPressure critical pressure in bara
   */
  @ParameterizedTest
  @CsvSource({"SRK, 0.40, 577", "SRK, 0.42, 788", "PR, 0.42, 685", "SRK, hydrogen 0.6 methane 0.4, 434",
      "PR, hydrogen 0.7 propane 0.3, 560", "SRK, hydrogen 0.5 CO2 0.5, 585",
      "SRK, neon 0.6 methane 0.3 propane 0.1, 929", "SRK, helium 0.5 methane 0.4 ethane 0.06 propane 0.04, 564"})
  void bubbleLineRisesFromAHighCriticalPoint(String model, String mixture, double criticalPressure) {
    String gas = mixture.contains(" ") ? mixture : blend(Double.parseDouble(mixture));
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, gas, 288.15, 1.01325), bubbleFirst);
      assertTrue(envelope.isBubbleLineOpen());
      assertFalse(envelope.isDewLineOpen());
      assertEquals(1, envelope.getNumberOfCriticalPoints());
      double[] critical = envelope.get("criticalPoint1");
      assertEquals(criticalPressure, critical[1], 1.0);
      assertTrue(Double.isNaN(envelope.getCricondenBar()[1]));
      // Above the critical pressure and a little colder there are still two phases, so it is no cricondenbar.
      assertEquals(2, phases(model, gas, critical[0] - 10.0, 1.03 * critical[1]));
      assertCricondentherm(model, gas, envelope);

      // The critical point is the last dew point and the first bubble point, without a break beside it.
      double[] dew = envelope.getDewPointPressures();
      double[] bubble = envelope.getBubblePointPressures();
      int end = lastFinite(dew);
      assertEquals(critical[1], dew[end], 1e-9);
      assertTrue(Double.isFinite(dew[end - 1]));
      int start = firstFinite(bubble);
      assertEquals(critical[1], bubble[start], 1e-9);
      assertTrue(Double.isFinite(bubble[start + 1]));
    }
  }

  /**
   * Finds the last finite value.
   *
   * @param values values with NaN as separator
   * @return index
   */
  private static int lastFinite(double[] values) {
    int index = values.length - 1;
    while (!Double.isFinite(values[index])) {
      index--;
    }
    return index;
  }

  /**
   * Finds the first finite value.
   *
   * @param values values with NaN as separator
   * @return index
   */
  private static int firstFinite(double[] values) {
    int index = 0;
    while (!Double.isFinite(values[index])) {
      index++;
    }
    return index;
  }

  /** The cricondentherm falls smoothly from the natural gas to nearly pure hydrogen, without a gap. */
  @Test
  void cricondenthermChangesSmoothlyWithHydrogen() {
    double previous = Double.NaN;
    double previousStep = Double.NaN;
    for (int percent = 0; percent <= 95; percent += 5) {
      double therm = trace(fluid("SRK", blend(percent / 100.0), 288.15, 1.01325), false).getCricondenTherm()[0];
      double step = previous - therm;
      if (percent >= 5) {
        assertTrue(step > 0.0 && step < 15.0, percent + " % hydrogen: step " + step + " K");
      }
      if (percent >= 10) {
        assertTrue(Math.abs(step - previousStep) < 8.0, percent + " % hydrogen: step " + step + " K");
      }
      previous = therm;
      previousStep = step;
    }
  }

  /** The cricondentherm of a stream is available, and the missing cricondenbar is NaN. */
  @Test
  void streamGivesTheCricondentherm() {
    Stream stream = new Stream("refinery gas", fluid("SRK", REFINERY_GAS, 288.15, 50.0));
    stream.setFlowRate(100.0, "kg/hr");
    stream.run();
    assertEquals(29.42, stream.CCT("C"), 0.05);
    assertTrue(Double.isNaN(stream.CCB("bara")));
  }

  /**
   * A pressure limit near the cricondentherm cannot tell a rising line from an ordinary one, so it stays an error.
   *
   * @param limit pressure limit in bara
   */
  @ParameterizedTest
  @ValueSource(doubles = {120.0, 300.0})
  void lowPressureLimitIsStillAnError(double limit) {
    PTPhaseEnvelopeMichelsen envelope = new PTPhaseEnvelopeMichelsen(fluid("SRK", REFINERY_GAS, 288.15, 1.01325), null,
        1.0 - 1.0e-10, 1.0, false);
    envelope.setMaxPressure(limit);
    assertThrows(IllegalStateException.class, envelope::run);
    assertFalse(envelope.isDewLineOpen());
    assertTrue(Double.isNaN(envelope.getOpenDewLineTemperature()));

    // The state of the failed run does not leak into the next one, and the other way round.
    envelope.setMaxPressure(1000.0);
    envelope.run();
    assertTrue(envelope.isDewLineOpen());
    envelope.setMaxPressure(limit);
    assertThrows(IllegalStateException.class, envelope::run);
    assertFalse(envelope.isDewLineOpen());
  }

  /** The water dew line of wet hydrogen is kept apart, and the envelope is that of the dry gas. */
  @Test
  void wetHydrogenGivesTheEnvelopeOfTheDryGas() {
    PTPhaseEnvelopeMichelsen dry = trace(fluid("SRK", "hydrogen 0.7 methane 0.29", 288.15, 1.01325), false);
    PTPhaseEnvelopeMichelsen wet = trace(fluid("SRK", "hydrogen 0.7 methane 0.29 water 0.01", 288.15, 1.01325), false);
    assertTrue(wet.isAqueousDewLineSeparated());
    assertEquals(dry.isDewLineOpen(), wet.isDewLineOpen());
    assertEquals(dry.isBubbleLineOpen(), wet.isBubbleLineOpen());
    assertEquals(dry.getCricondenTherm()[0], wet.getCricondenTherm()[0], 0.01);
    double[] pressures = wet.getAqueousDewLinePressures();
    assertTrue(pressures[pressures.length - 1] > 980.0);
  }

  /**
   * Fluids without hydrogen, helium or neon where the line does not close below 1000 bara (NeqSim-Colab issue 918).
   * These were an error. The cricondentherm is complete, and flashes confirm it and the line at the limit.
   *
   * @param model equation of state
   * @param mixture component names and moles
   * @param cricondentherm expected cricondentherm in K
   * @param criticalPoints number of critical points below the limit
   */
  @ParameterizedTest
  @CsvSource({"SRK, nitrogen 0.50 methane 0.43 ethane 0.04 propane 0.02 n-hexane 0.01, 303.485, 0",
      "SRK, nitrogen 0.685 CO2 0.1622, 224.389, 0", "PR, nitrogen 0.9 nC10 0.1, 534.300, 0",
      "SRK, methane 0.95 nC10 0.05, 470.490, 0", "PR, H2S 0.2387 methane 0.7613, 270.695, 0",
      "SRK, H2S 0.2443 ethane 0.1063 i-pentane 0.0455 methane 0.2021 nitrogen 0.3595 propane 0.0423, 325.320, 2"})
  void dewLineAlsoRisesWithoutALightGas(String model, String mixture, double cricondentherm, int criticalPoints) {
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, mixture, 300.0, 50.0), bubbleFirst);
      assertTrue(envelope.isDewLineOpen());
      assertFalse(envelope.isEnvelopeClosed());
      assertFalse(envelope.isTopMissing());
      assertEquals(criticalPoints, envelope.getNumberOfCriticalPoints());
      assertTrue(Double.isNaN(envelope.getCricondenBar()[1]));
      assertEquals(cricondentherm, envelope.getCricondenTherm()[0], 0.05);
      assertCricondentherm(model, mixture, envelope);
      double cut = envelope.getOpenDewLineTemperature();
      assertEquals(2, phases(model, mixture, cut - 3.0, 990.0));
      assertEquals(1, phases(model, mixture, cut + 3.0, 990.0));
      // The bubble line of the cold liquid is given from both starting sides.
      assertTrue(Arrays.stream(envelope.getBubblePointPressures()).filter(Double::isFinite).count() > 10);
    }
  }

  /**
   * The jump across a steep critical point covers more than 100 bar and ends above the limit. The critical point lies
   * below the limit, so it is reported, and the line beyond it is the open one.
   */
  @Test
  void criticalPointJustBelowTheLimitIsFound() {
    String mixture = "methane 0.3315 n-hexane 0.1227 nitrogen 0.5457";
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      PTPhaseEnvelopeMichelsen envelope = trace(fluid("PR", mixture, 300.0, 50.0), bubbleFirst);
      assertEquals(1, envelope.getNumberOfCriticalPoints());
      double[] critical = envelope.get("criticalPoint1");
      assertEquals(923.0, critical[1], 2.0);
      assertTrue(envelope.isBubbleLineOpen());
      assertFalse(envelope.isDewLineOpen());
      assertEquals(critical[0], envelope.getOpenBubbleLineTemperature(), 1e-9);
      assertTrue(Double.isNaN(envelope.getCricondenBar()[1]));
      assertCricondentherm("PR", mixture, envelope);
    }
  }

  /** A limit near the cricondentherm cannot tell a rising line from an ordinary one, with nitrogen as with hydrogen. */
  @Test
  void lowPressureLimitWithNitrogenIsStillAnError() {
    PTPhaseEnvelopeMichelsen envelope = new PTPhaseEnvelopeMichelsen(fluid("PR", "nitrogen 0.9 nC10 0.1", 300.0, 50.0),
        null, 1.0 - 1.0e-10, 1.0, false);
    envelope.setMaxPressure(400.0);
    assertThrows(PTPhaseEnvelopeMichelsen.TraceLimitException.class, envelope::run);
    assertFalse(envelope.isDewLineOpen());
    assertTrue(Double.isNaN(envelope.getCricondenTherm()[0]));
  }
}
