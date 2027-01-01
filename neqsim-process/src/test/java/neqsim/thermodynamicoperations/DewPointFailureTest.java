package neqsim.thermodynamicoperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.exception.IsNaNException;
import neqsim.util.exception.NoDewPointException;

/**
 * Tests that a failed dew point calculation tells a missing dew point from a solver that did not converge.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DewPointFailureTest {
  /** Sweet gas of EvenSol/NeqSim-Colab#1113. */
  private static final String SWEET = "methane=0.9 ethane=0.06 propane=0.04";

  /**
   * Create a fluid.
   *
   * @param model SRK, PR or CPA
   * @param composition names and moles, such as "methane=0.9 ethane=0.1"
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid with a mixing rule
   */
  private static SystemInterface fluid(String model, String composition, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    for (String entry : composition.split(" ")) {
      String[] parts = entry.split("=");
      fluid.addComponent(parts[0], Double.parseDouble(parts[1]));
    }
    fluid.setMixingRule("CPA".equals(model) ? 10 : 2);
    return fluid;
  }

  /**
   * The three gases of the issue, and others with a narrow or wide envelope and other models. Just above the
   * cricondentherm there is no dew point pressure, whatever the start pressure. Below it the dew point is still found.
   *
   * @param model equation of state
   * @param composition fluid
   * @param cricondentherm expected cricondentherm in degrees Celsius
   * @param dewPressure expected dew point pressure 8 K below the cricondentherm in bara
   * @throws IsNaNException if the dew point below the cricondentherm is not found
   */
  @ParameterizedTest
  @CsvSource({"SRK, methane=0.9 ethane=0.06 propane=0.04, -37.463, 24.854",
      "SRK, methane=0.6 ethane=0.06 propane=0.04 CO2=0.3, -17.656, 40.247",
      "SRK, methane=0.6 ethane=0.06 propane=0.04 CO2=0.2 H2S=0.1, -9.519, 42.789",
      "PR, methane=0.9 ethane=0.06 propane=0.04, -38.38, 24.278",
      "CPA, methane=0.9 ethane=0.06 propane=0.04, -38.05, 25.145", "SRK, CO2=0.98 nitrogen=0.02, 29.74, 62.478",
      "SRK, methane=0.9 nC10=0.1, 235.16, 63.377"})
  void noDewPointPressureAboveCricondentherm(String model, String composition, double cricondentherm,
      double dewPressure) throws IsNaNException {
    double limit = cricondentherm + 273.15;
    for (double excess : new double[] {2.0, 20.0, 100.0}) {
      for (double startPressure : new double[] {1.0, 10.0, 200.0}) {
        SystemInterface gas = fluid(model, composition, limit + excess, startPressure);
        NoDewPointException failure = assertThrows(NoDewPointException.class,
            () -> new ThermodynamicOperations(gas).dewPointPressureFlash());
        assertEquals(limit, failure.getLimitTemperature(), 0.02);
        assertTrue(failure.getMessage().contains("no dew point pressure exists"), failure.getMessage());
        assertTrue(failure.getMessage().contains("above the cricondentherm"), failure.getMessage());
        assertEquals(limit + excess, gas.getTemperature(), 1e-10);
      }
    }
    SystemInterface colder = fluid(model, composition, limit - 8.0, 10.0);
    new ThermodynamicOperations(colder).dewPointPressureFlash();
    assertEquals(dewPressure, colder.getPressure(), 0.02);
  }

  /** The hydrocarbon version gives the same reason, and restores the start pressure. */
  @Test
  void hydrocarbonDewPointPressureGivesTheSameReason() {
    SystemInterface gas = fluid("SRK", SWEET, 255.0, 17.0);
    NoDewPointException failure = assertThrows(NoDewPointException.class,
        () -> new ThermodynamicOperations(gas).dewPointPressureFlashHC());
    assertTrue(failure.getMessage().contains("dewPointPressureFlashHC"), failure.getMessage());
    assertEquals(17.0, gas.getPressure(), 1e-10);
  }

  /**
   * All dew point temperature calls name the cricondenbar when the pressure is above it.
   *
   * @throws IsNaNException if the dew point below the cricondenbar is not found
   */
  @Test
  void noDewPointTemperatureAboveCricondenbar() throws IsNaNException {
    EnvelopeExtrema extrema = new ThermodynamicOperations(fluid("SRK", SWEET, 250.0, 10.0)).calcEnvelopeExtrema();
    for (double factor : new double[] {1.03, 1.5}) {
      SystemInterface gas = fluid("SRK", SWEET, 250.0, factor * extrema.cricondenbar());
      for (int call = 0; call < 3; call++) {
        ThermodynamicOperations operations = new ThermodynamicOperations(gas.clone());
        int selected = call;
        NoDewPointException failure = assertThrows(NoDewPointException.class, () -> {
          if (selected == 0) {
            operations.dewPointTemperatureFlash();
          } else {
            operations.dewPointTemperatureFlash(selected == 2);
          }
        });
        assertEquals(extrema.cricondenbar(), failure.getLimitPressure(), 1e-4);
        assertEquals(extrema.temperatureAtCricondenbar(), failure.getLimitTemperature(), 1e-2);
        assertTrue(failure.getMessage().contains("above the cricondenbar"), failure.getMessage());
      }
    }
    SystemInterface below = fluid("SRK", SWEET, 250.0, 0.7 * extrema.cricondenbar());
    new ThermodynamicOperations(below).dewPointTemperatureFlash();
    assertEquals(235.56, below.getTemperature(), 0.05);
  }

  /**
   * Above the cricondenbar the cold dense gas of EvenSol/NeqSim-Colab#1113 splits into two liquids near 165 K. That is
   * not a dew point. The derivative solver also returned a copy of the feed at 374 and 397 K as an answer.
   */
  @Test
  void liquidLiquidBoundaryAboveCricondenbarIsNotADewPoint() {
    for (double pressure : new double[] {80.019887, 98.019887, 150.0}) {
      for (double start : new double[] {165.0, 180.0, 200.0, 250.0, 298.15, 400.0}) {
        for (boolean derivatives : new boolean[] {false, true}) {
          SystemInterface gas = fluid("SRK", "methane=0.6 ethane=0.06 propane=0.04 CO2=0.3", start, pressure);
          NoDewPointException failure = assertThrows(NoDewPointException.class,
              () -> new ThermodynamicOperations(gas).dewPointTemperatureFlash(derivatives));
          assertEquals(78.0199, failure.getLimitPressure(), 1e-3);
        }
      }
    }
  }

  /**
   * Below the cricondenbar the dew point is the gas boundary, also when the two-phase region is narrow or when the
   * fluid splits into two liquids at a lower temperature. One phase exists just above the answer and two just below it,
   * and the feed is a gas or a warm dense fluid.
   *
   * @param model equation of state
   * @param composition fluid
   * @param pressure pressure in bara
   * @param dewTemperature expected dew point temperature in K
   * @throws IsNaNException if the dew point is not found
   */
  @ParameterizedTest
  @CsvSource({"SRK, methane=0.6 ethane=0.06 propane=0.04 CO2=0.3, 76.019887, 253.748",
      "SRK, methane=0.97 CO2=0.03, 46.0, 193.148", "PR, methane=0.6 CO2=0.4, 57.0, 247.406",
      "PR, methane=0.6 CO2=0.4, 73.0, 250.101", "SRK, methane=0.998 n-butane=0.002, 47.3, 192.827",
      "SRK, CO2=0.95 methane=0.05, 60.0, 291.364", "SRK, methane=0.88 n-pentane=0.017 nC10=0.103, 376.0, 380.309"})
  void dewPointIsTheGasBoundaryFromEveryStartTemperature(String model, String composition, double pressure,
      double dewTemperature) throws IsNaNException {
    for (double start : new double[] {120.0, 170.0, 200.0, 280.0, 350.0}) {
      SystemInterface gas = fluid(model, composition, start, pressure);
      new ThermodynamicOperations(gas).dewPointTemperatureFlash();
      assertEquals(dewTemperature, gas.getTemperature(), 0.01);
    }
    for (double distance : new double[] {-0.1, 0.1}) {
      SystemInterface check = fluid(model, composition, dewTemperature + distance, pressure);
      new ThermodynamicOperations(check).TPflash();
      assertEquals(distance < 0.0 ? 2 : 1, check.getNumberOfPhases());
    }
  }

  /**
   * A glycol liquid that separates from liquid CO2 is still found, because the liquid feed is no reason to refuse it.
   *
   * @throws IsNaNException if the boundary is not found
   */
  @Test
  void glycolLiquidFromLiquidCarbonDioxideIsStillFound() throws IsNaNException {
    SystemInterface carbonDioxide = fluid("SRK", "CO2=0.9999 MEG=0.0001", 280.0, 100.0);
    new ThermodynamicOperations(carbonDioxide).dewPointTemperatureFlash();
    assertEquals(251.284, carbonDioxide.getTemperature(), 0.01);
    assertTrue(carbonDioxide.getPhase(1).getComponent("MEG").getx() > 0.5);
  }

  /** A pure fluid keeps its own message above the critical pressure, with and without derivatives. */
  @Test
  void pureFluidKeepsItsOwnMessage() {
    for (boolean derivatives : new boolean[] {false, true}) {
      SystemInterface methane = fluid("SRK", "methane=1.0", 180.0, 60.0);
      IllegalStateException failure = assertThrows(IllegalStateException.class,
          () -> new ThermodynamicOperations(methane).dewPointTemperatureFlash(derivatives));
      assertEquals("System is supercritical", failure.getMessage());
    }
  }

  /** Inside the envelope the solver or the kind of boundary is the reason, never a missing two-phase region. */
  @Test
  void failureInsideTheEnvelopeIsNotCalledAMissingDewPoint() {
    IsNaNException pressure = DewPointFailure.forPressure(fluid("SRK", SWEET, 230.0, 10.0), "test");
    assertEquals(IsNaNException.class, pressure.getClass());
    assertTrue(pressure.getMessage().contains("below the cricondentherm of 235.69 K"), pressure.getMessage());
    IsNaNException temperature = DewPointFailure.forTemperature(fluid("SRK", SWEET, 230.0, 50.0), "test");
    assertEquals(IsNaNException.class, temperature.getClass());
    assertTrue(temperature.getMessage().contains("below the cricondenbar of 70.40 bara"), temperature.getMessage());
  }

  /** A useless temperature or pressure left by the search does not disturb the explanation. */
  @Test
  void explanationDoesNotDependOnTheStateLeftByTheSolver() {
    SystemInterface gas = fluid("SRK", SWEET, 255.0, 10.0);
    gas.setPressure(Double.NaN);
    assertTrue(DewPointFailure.forPressure(gas, "test") instanceof NoDewPointException);
    assertEquals(255.0, gas.getTemperature(), 1e-10);
    SystemInterface dense = fluid("SRK", SWEET, 255.0, 100.0);
    dense.setTemperature(Double.NaN);
    assertTrue(DewPointFailure.forTemperature(dense, "test") instanceof NoDewPointException);
    assertEquals(100.0, dense.getPressure(), 1e-10);
  }

  /**
   * The hydrocarbon maxima are no limit for water, alcohols and glycols, and a pure fluid has no maxima. The message
   * then names both reasons.
   *
   * @param composition fluid
   */
  @ParameterizedTest
  @CsvSource({"methane=0.9 ethane=0.06 propane=0.04 water=0.001", "methane=0.9 ethane=0.06 propane=0.04 MEG=0.00001",
      "methane=1.0 ethane=0.0"})
  void unknownReasonNamesBothPossibilities(String composition) {
    for (IsNaNException failure : new IsNaNException[] {
        DewPointFailure.forPressure(fluid("SRK", composition, 400.0, 10.0), "test"),
        DewPointFailure.forTemperature(fluid("SRK", composition, 250.0, 200.0), "test")}) {
      assertEquals(IsNaNException.class, failure.getClass());
      assertTrue(failure.getMessage().contains("Either the solver did not converge, or the fluid has no dew point"),
          failure.getMessage());
      assertFalse(failure.getMessage().contains("is NaN"), failure.getMessage());
    }
  }

  /**
   * A characterized gas gets the reason from the direct search. With a component for each carbon number the maxima are
   * not searched, because that takes seconds.
   */
  @Test
  void characterizedGasIsExplainedWithoutAnEnvelopeTrace() {
    assertTrue(DewPointFailure.forPressure(characterizedGas(true), "test") instanceof NoDewPointException);
    IsNaNException detailed = DewPointFailure.forPressure(characterizedGas(false), "test");
    assertEquals(IsNaNException.class, detailed.getClass());
    assertTrue(detailed.getMessage().contains("calcPTphaseEnvelope shows which"), detailed.getMessage());
  }

  /**
   * Create a gas with a C10+ fraction at a temperature above its cricondentherm.
   *
   * @param lumped true for 8 pseudo-components, false for one for each carbon number
   * @return gas at 700 K
   */
  private static SystemInterface characterizedGas(boolean lumped) {
    SystemInterface gas = new SystemSrkEos(700.0, 10.0);
    gas.addComponent("nitrogen", 0.5);
    gas.addComponent("CO2", 2.0);
    gas.addComponent("methane", 88.0);
    gas.addComponent("ethane", 5.0);
    gas.addComponent("propane", 2.0);
    gas.addComponent("n-butane", 1.0);
    gas.addComponent("n-pentane", 0.5);
    gas.addComponent("n-hexane", 0.3);
    gas.addTBPfraction("C7", 0.08, 0.091, 0.74);
    gas.addTBPfraction("C8", 0.06, 0.104, 0.76);
    gas.addTBPfraction("C9", 0.04, 0.119, 0.78);
    gas.addPlusFraction("C10", 0.06, 0.2, 0.84);
    if (lumped) {
      gas.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(8);
    } else {
      gas.getCharacterization().setLumpingModel("no lumping");
    }
    gas.getCharacterization().characterisePlusFraction();
    gas.setMixingRule(2);
    return gas;
  }

  /** The advice tells the caller not to retry, and gives the limit. */
  @Test
  void remediationGivesTheLimit() {
    IsNaNException failure = DewPointFailure.forPressure(fluid("SRK", SWEET, 255.0, 10.0), "test");
    assertTrue(failure.getRemediation().contains("Do not retry"), failure.getRemediation());
    assertTrue(failure.getRemediation().contains("235.69 K and 52.76 bara"), failure.getRemediation());
  }
}
