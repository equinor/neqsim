package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.EnvelopeExtrema;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of phase envelopes of gases with water, methanol or glycol (NeqSim-Colab issue 937). The aqueous liquid has a
 * dew line of its own that does not lead to the critical point of the gas.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PTPhaseEnvelopeAqueousDewLineTest {
  /** Lean gas of the issue. */
  private static final String LEAN = "methane 0.90 ethane 0.06 propane 0.03 nitrogen 0.01 ";
  /** Gas with a hydrocarbon dew line that is warmer than the water dew line at low pressure. */
  private static final String RICH = "methane 0.80 ethane 0.08 propane 0.05 n-butane 0.03 n-pentane 0.02 "
      + "n-hexane 0.01 nitrogen 0.01 ";
  /** Carbon dioxide for storage. */
  private static final String CO2 = "CO2 0.98 nitrogen 0.02 ";

  /**
   * Makes a fluid.
   *
   * @param model SRK, PR or CPA
   * @param mixture component names and moles
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid
   */
  private static SystemInterface fluid(String model, String mixture, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else {
      fluid = "PR".equals(model) ? new SystemPrEos(temperature, pressure) : new SystemSrkEos(temperature, pressure);
    }
    String[] parts = mixture.trim().split("\\s+");
    for (int i = 0; i < parts.length; i += 2) {
      fluid.addComponent(parts[i], Double.parseDouble(parts[i + 1]));
    }
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    return fluid;
  }

  /**
   * Gets a gas by its short name.
   *
   * @param name LEAN, RICH or CO2
   * @return component names and moles
   */
  private static String gas(String name) {
    return "LEAN".equals(name) ? LEAN : "RICH".equals(name) ? RICH : CO2;
  }

  /**
   * Traces the envelope.
   *
   * @param feed fluid
   * @param bubbleFirst true to start on the bubble side
   * @return finished tracer
   */
  private static PTPhaseEnvelopeMichelsen trace(SystemInterface feed, boolean bubbleFirst) {
    ThermodynamicOperations operations = new ThermodynamicOperations(feed);
    operations.calcPTphaseEnvelope(bubbleFirst);
    return (PTPhaseEnvelopeMichelsen) operations.getOperation();
  }

  /**
   * Looks for a phase with a multiphase flash, which does not use the tracer.
   *
   * @param model equation of state
   * @param mixture component names and moles
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param type phase to look for
   * @return true if the phase is present
   */
  private static boolean hasPhase(String model, String mixture, double temperature, double pressure, PhaseType type) {
    SystemInterface state = fluid(model, mixture, temperature, pressure);
    state.setMultiPhaseCheck(true);
    new ThermodynamicOperations(state).TPflash();
    return state.hasPhaseType(type);
  }

  /**
   * Interpolates the temperature of a line at a pressure, where the line first passes it.
   *
   * @param temperatures temperatures in K
   * @param pressures pressures in bara
   * @param pressure pressure in bara
   * @return temperature in K
   */
  private static double temperatureAt(double[] temperatures, double[] pressures, double pressure) {
    for (int i = 1; i < pressures.length; i++) {
      if ((pressures[i] - pressure) * (pressures[i - 1] - pressure) <= 0.0) {
        return temperatures[i - 1] + (temperatures[i] - temperatures[i - 1]) * (pressure - pressures[i - 1])
            / (pressures[i] - pressures[i - 1]);
      }
    }
    throw new AssertionError("The line does not pass " + pressure + " bara");
  }

  /**
   * The envelope and its extrema are those of the gas without the added component, from both starting sides. These
   * fluids all gave an error before.
   *
   * @param model equation of state
   * @param gas gas without the component
   * @param added added component and its mole fraction
   */
  @ParameterizedTest
  @CsvSource({"SRK, LEAN, MEG 1e-5", "SRK, LEAN, methanol 5e-3", "SRK, LEAN, water 0.3", "SRK, LEAN, TEG 1e-6",
      "SRK, LEAN, water 1e-3 MEG 1e-4", "SRK, RICH, MEG 1e-3", "SRK, CO2, water 1e-2", "CPA, LEAN, methanol 5e-3",
      "CPA, LEAN, water 1e-2", "CPA, RICH, water 0.3", "PR, RICH, water 0.3", "PR, CO2, MEG 1e-3"})
  void envelopeIsThatOfTheGasWithoutTheAqueousComponents(String model, String gas, String added) {
    PTPhaseEnvelopeMichelsen dry = trace(fluid(model, gas(gas), 288.15, 1.01325), false);
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      SystemInterface feed = fluid(model, gas(gas) + added, 288.15, 1.01325);
      int components = feed.getNumberOfComponents();
      PTPhaseEnvelopeMichelsen wet = trace(feed, bubbleFirst);
      assertTrue(wet.isAqueousDewLineSeparated());
      assertTrue(wet.isEnvelopeClosed());
      assertEquals(1, wet.getNumberOfCriticalPoints());
      assertEquals(dry.getCricondenTherm()[0], wet.getCricondenTherm()[0], 0.02);
      assertEquals(dry.getCricondenBar()[1], wet.getCricondenBar()[1], 0.02);
      assertEquals(dry.getCriticalTemperature(), wet.getCriticalTemperature(), 0.02);

      double[] pressures = wet.getAqueousDewLinePressures();
      assertEquals(pressures.length, wet.getAqueousDewLineTemperatures().length);
      assertTrue(pressures[pressures.length - 1] > 980.0);
      for (int i = 1; i < pressures.length; i++) {
        assertTrue(pressures[i] > pressures[i - 1]);
      }

      // The fluid of the caller keeps its components, gets the critical point, and numbers the compositions.
      assertEquals(components, feed.getNumberOfComponents());
      assertEquals(wet.getCriticalTemperature(), feed.getTC(), 1e-9);
      double[] composition = wet.get("cricondenthermX");
      assertEquals(components, composition.length);
      assertEquals(1.0, Arrays.stream(composition).sum(), 1e-6);
      for (String name : wet.getSeparatedComponents()) {
        assertEquals(0.0, composition[feed.getComponent(name).getComponentNumber()]);
      }
    }
  }

  /**
   * Flashes of the whole fluid find aqueous liquid on the cold side of the aqueous dew line only.
   *
   * @param model equation of state
   * @param gas gas without the component
   * @param added added component and its mole fraction
   */
  @ParameterizedTest
  @CsvSource({"SRK, LEAN, MEG 1e-5", "SRK, LEAN, water 1e-2", "PR, LEAN, water 1e-3", "CPA, LEAN, water 1e-2",
      "CPA, LEAN, methanol 5e-3", "CPA, RICH, water 1e-2", "SRK, RICH, MEG 1e-3"})
  void flashesConfirmTheAqueousDewLine(String model, String gas, String added) {
    String mixture = gas(gas) + added;
    PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, mixture, 288.15, 1.01325), false);
    for (double pressure : new double[] {5.0, 40.0, 150.0, 500.0, 950.0}) {
      double dewPoint = temperatureAt(envelope.getAqueousDewLineTemperatures(), envelope.getAqueousDewLinePressures(),
          pressure);
      String point = pressure + " bara and " + dewPoint + " K";
      assertTrue(hasPhase(model, mixture, dewPoint - 1.5, pressure, PhaseType.AQUEOUS), point);
      assertFalse(hasPhase(model, mixture, dewPoint + 1.5, pressure, PhaseType.AQUEOUS), point);
    }
  }

  /**
   * Flashes of the whole fluid find hydrocarbon liquid beside the gas and the aqueous liquid on the cold side of the
   * envelope only, although the envelope is traced without the aqueous component.
   *
   * @param model equation of state
   * @param gas gas without the component
   * @param added added component and its mole fraction
   */
  @ParameterizedTest
  @CsvSource({"SRK, LEAN, MEG 1e-5", "SRK, LEAN, water 1e-2", "PR, LEAN, water 1e-3", "CPA, LEAN, water 1e-2",
      "SRK, RICH, water 1e-2", "CPA, RICH, water 1e-2"})
  void flashesOfTheWholeFluidConfirmTheHydrocarbonDewLine(String model, String gas, String added) {
    String mixture = gas(gas) + added;
    PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, mixture, 288.15, 1.01325), false);
    for (double pressure : new double[] {25.0, 40.0}) {
      double dewPoint = temperatureAt(envelope.getDewPointTemperatures(), envelope.getDewPointPressures(), pressure);
      assertTrue(hasPhase(model, mixture, dewPoint - 1.5, pressure, PhaseType.OIL));
      assertFalse(hasPhase(model, mixture, dewPoint + 1.5, pressure, PhaseType.OIL));
    }
  }

  /**
   * These fluids gave a result without a warning before, with extrema that were not those of any envelope: -37.6 °C and
   * 27.8 bara for the first one. The aqueous line ends where the CO2 condenses.
   *
   * @param model equation of state
   * @param gas gas without the component
   * @param added added component and its mole fraction
   * @param cricondentherm expected cricondentherm in degrees Celsius
   * @param cricondenbar expected cricondenbar in bara
   */
  @ParameterizedTest
  @CsvSource({"SRK, CO2, water 1e-5, 29.7, 76.6", "SRK, CO2, water 1e-3, 29.7, 76.6", "PR, CO2, TEG 1e-6, 29.7, 76.6",
      "CPA, CO2, water 1e-3, 29.7, 76.7", "CPA, CO2, MEG 1e-5, 29.7, 76.7", "CPA, LEAN, MEG 1e-3, -44.3, 67.0",
      "CPA, LEAN, MEG 1e-5, -44.3, 67.0"})
  void falseExtremaAreReplaced(String model, String gas, String added, double cricondentherm, double cricondenbar) {
    PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, gas(gas) + added, 288.15, 1.01325), false);
    assertTrue(envelope.isAqueousDewLineSeparated());
    assertEquals(cricondentherm, envelope.getCricondenTherm()[0] - 273.15, 0.1);
    assertEquals(cricondenbar, envelope.getCricondenBar()[1], 0.1);
    double[] pressures = envelope.getAqueousDewLinePressures();
    for (int i = 1; i < pressures.length; i++) {
      assertTrue(pressures[i] > pressures[i - 1]);
    }
  }

  /**
   * An envelope that is complete for the whole fluid is not changed.
   *
   * @param model equation of state
   * @param gas gas without the component
   * @param added added component and its mole fraction
   * @param cricondentherm cricondentherm of the whole fluid in degrees Celsius
   */
  @ParameterizedTest
  @CsvSource({"SRK, CO2, methanol 5e-3, 32.8", "CPA, CO2, methanol 5e-3, 31.0", "SRK, RICH, methanol 5e-3, 51.0",
      "SRK, RICH, MEG 1e-6, 50.8"})
  void completeEnvelopeOfTheWholeFluidIsKept(String model, String gas, String added, double cricondentherm) {
    PTPhaseEnvelopeMichelsen envelope = trace(fluid(model, gas(gas) + added, 288.15, 1.01325), false);
    assertFalse(envelope.isAqueousDewLineSeparated());
    assertEquals(Collections.emptyList(), envelope.getSeparatedComponents());
    assertEquals(0, envelope.getAqueousDewLineTemperatures().length);
    assertEquals(0, envelope.getAqueousDewLinePressures().length);
    assertTrue(envelope.isEnvelopeClosed());
    assertEquals(cricondentherm, envelope.getCricondenTherm()[0] - 273.15, 0.1);
  }

  /** A second run of the same tracer starts from the whole fluid again. */
  @Test
  void repeatedRunGivesTheSameResult() {
    PTPhaseEnvelopeMichelsen envelope = trace(fluid("SRK", LEAN + "water 0.001", 288.15, 1.01325), false);
    double[] temperatures = envelope.getAqueousDewLineTemperatures();
    double cricondentherm = envelope.getCricondenTherm()[0];
    envelope.run();
    assertEquals(Collections.singletonList("water"), envelope.getSeparatedComponents());
    assertArrayEquals(temperatures, envelope.getAqueousDewLineTemperatures(), 1e-6);
    assertArrayEquals(temperatures, envelope.get("aqueousDewT"), 1e-6);
    assertArrayEquals(envelope.getAqueousDewLinePressures(), envelope.get("aqueousDewP"), 0.0);
    assertEquals(cricondentherm, envelope.getCricondenTherm()[0], 1e-6);
  }

  /** When the trace of the gas itself fails, the error stays and the aqueous line is kept. */
  @Test
  void aqueousLineIsKeptWhenTheGasHasNoEnvelope() {
    String gas = "H2S 0.5254 methane 0.4746 water 0.01";
    PTPhaseEnvelopeMichelsen envelope = new PTPhaseEnvelopeMichelsen(fluid("PR", gas, 288.15, 1.01325), null,
        1.0 - 1.0e-10, 1.0, false);
    assertThrows(PTPhaseEnvelopeMichelsen.TraceLimitException.class, envelope::run);
    assertTrue(Double.isNaN(envelope.getCricondenTherm()[0]));
    assertTrue(envelope.getAqueousDewLinePressures().length > 50);
  }

  /** The dew line of the dry gas can rise to the limit beside the aqueous dew line. Both are then returned. */
  @Test
  void openDewLineOfTheDryGasIsReturnedBesideTheAqueousLine() {
    String gas = "nitrogen 0.50 methane 0.43 ethane 0.04 propane 0.02 n-hexane 0.01";
    PTPhaseEnvelopeMichelsen dry = trace(fluid("SRK", gas, 288.15, 1.01325), false);
    PTPhaseEnvelopeMichelsen wet = trace(fluid("SRK", gas + " water 0.01", 288.15, 1.01325), false);
    assertTrue(dry.isDewLineOpen());
    assertTrue(wet.isDewLineOpen());
    assertTrue(wet.isAqueousDewLineSeparated());
    assertEquals(dry.getCricondenTherm()[0], wet.getCricondenTherm()[0], 0.01);
    assertTrue(wet.getAqueousDewLinePressures().length > 50);
  }

  /** With one other component there is no envelope to trace apart from the aqueous line, so it stays an error. */
  @Test
  void singleGasWithWaterIsStillAnError() {
    PTPhaseEnvelopeMichelsen envelope = new PTPhaseEnvelopeMichelsen(
        fluid("SRK", "methane 0.99 water 0.01", 288.15, 1.01325), null, 1.0 - 1.0e-10, 1.0, false);
    assertThrows(IllegalStateException.class, envelope::run);
    assertFalse(envelope.isAqueousDewLineSeparated());
  }

  /** The stability analysis along the envelope counts the phases of the whole fluid, with the aqueous liquid. */
  @Test
  void stabilityAnalysisUsesTheWholeFluid() {
    PTPhaseEnvelopeMichelsen envelope = trace(fluid("SRK", LEAN + "water 0.01", 288.15, 1.01325), false);
    double dewPoint = temperatureAt(envelope.getDewPointTemperatures(), envelope.getDewPointPressures(), 40.0);
    assertEquals(3, envelope.checkPhaseCount(dewPoint - 1.5, 40.0));
    assertEquals(2, envelope.checkPhaseCount(dewPoint + 1.5, 40.0));
  }

  /** Streams and the direct calculations of the extrema work for gas with glycol. */
  @Test
  void callersGetTheExtremaOfTheGas() {
    PTPhaseEnvelopeMichelsen dry = trace(fluid("SRK", LEAN, 288.15, 1.01325), false);
    Stream stream = new Stream("inhibited gas", fluid("SRK", LEAN + "MEG 1e-5", 288.15, 50.0));
    stream.setFlowRate(100.0, "kg/hr");
    stream.run();
    assertEquals(dry.getCricondenTherm()[0] - 273.15, stream.CCT("C"), 0.05);
    assertEquals(dry.getCricondenBar()[1], stream.CCB("bara"), 0.05);

    SystemInterface feed = fluid("SRK", LEAN + "MEG 1e-5", 288.15, 50.0);
    assertEquals(dry.getCricondenBar()[1], new ThermodynamicOperations(feed).calcCricondenBar(), 0.05);
    assertEquals(dry.getCricondenBar()[0], feed.getTemperature(), 0.1);
    EnvelopeExtrema extrema = new ThermodynamicOperations(fluid("SRK", LEAN + "MEG 1e-5", 288.15, 50.0))
        .calcEnvelopeExtrema();
    assertEquals(dry.getCricondenBar()[1], extrema.cricondenbar(), 0.05);
    assertEquals(dry.getCricondenTherm()[0], extrema.cricondentherm(), 0.05);
  }
}
