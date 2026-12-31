package neqsim.thermodynamicoperations.flashops.saturationops;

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
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Tests of the bubble point pressure close to the critical temperature, where successive substitution can fail.
 *
 * @author NeqSim
 * @version 1.0
 */
class NearCriticalBubblePressureTest {
  /** Start pressures in bara, from far below to far above every bubble point in the tests. */
  private static final double[] START_PRESSURES = {1.0, 30.0, 60.0, 75.0, 120.0, 300.0};

  /** CO2 with the light gases of a typical capture stream. */
  private static final String CAPTURE_STREAM = "CO2:0.96 nitrogen:0.02 oxygen:0.005 argon:0.005 methane:0.007 hydrogen:0.003";

  /**
   * The bubble point must be found from every start pressure, and must be a change between one and two phases.
   *
   * @param equation PR or SRK
   * @param celsius temperature in degrees Celsius
   * @param composition component names and mole fractions
   * @throws IsNaNException if the bubble point is not found
   */
  @ParameterizedTest
  @CsvSource({"PR, 18.0, " + CAPTURE_STREAM, "PR, 20.0, " + CAPTURE_STREAM, "PR, 25.0, " + CAPTURE_STREAM,
      "SRK, 25.0, " + CAPTURE_STREAM, "PR, 22.0, CO2:0.98 nitrogen:0.02", "PR, 25.0, CO2:0.98 nitrogen:0.02",
      "SRK, 25.0, CO2:0.98 nitrogen:0.02", "PR, 15.0, ethane:0.9 methane:0.1", "SRK, 73.0, propane:0.7 ethane:0.3",
      "PR, 219.0, n-heptane:0.494 n-butane:0.355 nitrogen:0.129 ethane:0.022"})
  void bubblePressureIsFoundFromEveryStartPressure(String equation, double celsius, String composition)
      throws IsNaNException {
    double expected = Double.NaN;
    for (double start : START_PRESSURES) {
      for (boolean derivatives : new boolean[] {false, true}) {
        SystemInterface fluid = createFluid(equation, celsius, start, composition);
        new ThermodynamicOperations(fluid).bubblePointPressureFlash(derivatives);
        if (Double.isNaN(expected)) {
          expected = fluid.getPressure();
        }
        assertEquals(expected, fluid.getPressure(), 1.0e-3, "start at " + start + " bara");
        assertGasBubbleInLiquidFeed(fluid);
      }
    }
    assertEquals(2, countPhases(createFluid(equation, celsius, 0.997 * expected, composition)));
    assertEquals(1, countPhases(createFluid(equation, celsius, 1.003 * expected, composition)));
  }

  /**
   * The answers must agree with the values of the fast solver from a lucky start pressure.
   *
   * @throws IsNaNException if the bubble point is not found
   */
  @Test
  void valuesAgreeWithTheFastSolver() throws IsNaNException {
    assertEquals(71.99, bubblePressure(createFluid("PR", 20.0, 30.0, CAPTURE_STREAM)), 0.01);
    assertEquals(76.07, bubblePressure(createFluid("PR", 24.0, 60.0, CAPTURE_STREAM)), 0.01);
    assertEquals(71.32, bubblePressure(createFluid("PR", 25.0, 30.0, "CO2:0.98 nitrogen:0.02")), 0.01);
  }

  /**
   * With CPA, the iteration from 40 bara used to stop at 37.4 bara with almost equal phases and no error.
   *
   * @throws IsNaNException if the bubble point is not found
   */
  @Test
  void nearlyEqualPhasesAreNotAnAnswer() throws IsNaNException {
    for (double start : new double[] {1.0, 40.0, 200.0}) {
      SystemInterface fluid = new SystemSrkCPAstatoil(316.3, start);
      fluid.addComponent("H2S", 0.157);
      fluid.addComponent("n-pentane", 0.27);
      fluid.addComponent("nitrogen", 0.274);
      fluid.addComponent("CO2", 0.299);
      fluid.setMixingRule(10);
      assertEquals(221.9, bubblePressure(fluid), 1.0, "start at " + start + " bara");
      assertGasBubbleInLiquidFeed(fluid);
    }
  }

  /** The upper boundary above the critical temperature is a dew point and must not be returned as a bubble point. */
  @Test
  void retrogradeDewPointIsRefused() {
    // Two phases exist at this temperature, but the last one to disappear on compression is the heavy one.
    String gas = "methane:0.85 propane:0.1 n-heptane:0.05";
    assertEquals(2, countPhases(createFluid("PR", 60.0, 60.0, gas)));
    for (double start : START_PRESSURES) {
      SystemInterface fluid = createFluid("PR", 60.0, start, gas);
      assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(fluid).bubblePointPressureFlash(false));
    }
  }

  /** A fluid without a two-phase region gives an error that explains the possible reasons. */
  @Test
  void missingBubblePointGivesAUsefulMessage() {
    SystemInterface fluid = createFluid("PR", 40.0, 60.0, CAPTURE_STREAM);
    IsNaNException failure = assertThrows(IsNaNException.class,
        () -> new ThermodynamicOperations(fluid).bubblePointPressureFlash(false));
    assertTrue(failure.getMessage().contains("313.15 K"), failure.getMessage());
    assertTrue(failure.getMessage().contains("did not converge"), failure.getMessage());
    assertFalse(failure.getMessage().contains("is NaN"), failure.getMessage());
  }

  /**
   * The two-phase region of a nearly pure fluid is thinner than a ladder step, and is found from the density jump.
   *
   * @throws IsNaNException if the reference is not found
   */
  @Test
  void searchFindsThinTwoPhaseRegion() throws IsNaNException {
    String nearlyPure = "CO2:0.9999 nitrogen:0.0001";
    double expected = bubblePressure(createFluid("PR", 10.0, 40.0, nearlyPure));
    SystemInterface seen = createFluid("PR", 10.0, 1.0, nearlyPure);
    double[] start = new double[1];
    boolean found = new BubblePressureSearch(seen).solve(seen, twoPhases -> {
      start[0] = twoPhases.getPressure();
      seen.setPressure(expected);
      seen.setPhaseType(0, neqsim.thermo.phase.PhaseType.GAS);
      seen.setPhaseType(1, neqsim.thermo.phase.PhaseType.LIQUID);
      seen.init(1);
      return true;
    });
    assertTrue(found);
    assertEquals(expected, start[0], 0.02 * expected);
    assertEquals(2, countPhases(createFluid("PR", 10.0, start[0], nearlyPure)));
  }

  /** A direct solver that never converges must end the search instead of giving an unchecked answer. */
  @Test
  void searchStopsWhenTheSolverFails() {
    SystemInterface fluid = createFluid("PR", 25.0, 30.0, CAPTURE_STREAM);
    int[] attempts = new int[1];
    assertFalse(new BubblePressureSearch(fluid).solve(fluid, twoPhases -> {
      attempts[0]++;
      return false;
    }));
    assertTrue(attempts[0] > 1 && attempts[0] < 10, "attempts " + attempts[0]);
    assertEquals(30.0, fluid.getPressure(), 0.0);
  }

  /**
   * Check that phase 0 is an incipient gas in equilibrium with a liquid of the feed composition.
   *
   * @param fluid fluid at its bubble point
   */
  private static void assertGasBubbleInLiquidFeed(SystemInterface fluid) {
    fluid.init(1);
    assertTrue(fluid.getBeta(1) > 0.999999);
    assertTrue(fluid.getPhase(0).getMolarVolume() > 1.05 * fluid.getPhase(1).getMolarVolume());
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double gas = fluid.getPhase(0).getComponent(i).getx()
          * fluid.getPhase(0).getComponent(i).getFugacityCoefficient();
      double liquid = fluid.getPhase(1).getComponent(i).getx()
          * fluid.getPhase(1).getComponent(i).getFugacityCoefficient();
      assertEquals(0.0, Math.log(gas / liquid), 2.0e-6);
      assertEquals(fluid.getPhase(1).getComponent(i).getz(), fluid.getPhase(1).getComponent(i).getx(), 1.0e-9);
    }
  }

  /**
   * Solve the bubble point by successive substitution.
   *
   * @param fluid fluid to solve
   * @return bubble point pressure in bara
   * @throws IsNaNException if the bubble point is not found
   */
  private static double bubblePressure(SystemInterface fluid) throws IsNaNException {
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    return fluid.getPressure();
  }

  /**
   * Count the phases of a fluid at its temperature and pressure.
   *
   * @param fluid fluid to flash
   * @return number of phases
   */
  private static int countPhases(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    return fluid.getNumberOfPhases();
  }

  /**
   * Create a mixture with the classic mixing rule.
   *
   * @param equation PR or SRK
   * @param celsius temperature in degrees Celsius
   * @param pressure start pressure in bara
   * @param composition names and mole fractions, as "name:fraction name:fraction"
   * @return the fluid
   */
  private static SystemInterface createFluid(String equation, double celsius, double pressure, String composition) {
    double kelvin = 273.15 + celsius;
    SystemInterface fluid = "PR".equals(equation) ? new SystemPrEos(kelvin, pressure)
        : new SystemSrkEos(kelvin, pressure);
    for (String part : composition.trim().split("\\s+")) {
      String[] nameAndFraction = part.split(":");
      fluid.addComponent(nameAndFraction[0], Double.parseDouble(nameAndFraction[1]));
    }
    fluid.setMixingRule("classic");
    return fluid;
  }
}
