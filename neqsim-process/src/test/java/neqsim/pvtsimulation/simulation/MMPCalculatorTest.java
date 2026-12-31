package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.pvtsimulation.simulation.MMPCalculator.CalculationMethod;
import neqsim.pvtsimulation.simulation.MMPCalculator.MiscibilityMechanism;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for {@link MMPCalculator} with the oil of NeqSim-Colab issue 763: 20 % methane, 30 % n-butane and 50 % n-decane
 * at 71 °C with Peng-Robinson.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class MMPCalculatorTest {
  /**
   * MMP of methane and this oil. For three components and a gas that takes up components from the oil, it is the
   * pressure where the tie line through the oil disappears. That tie line was found with a separate calculation (a
   * fixed-point search with TP flashes): 0.4312 at 200, 0.2700 at 250, 0.1428 at 280, 0.0891 at 288 and 0.0442 at 292
   * bara. The square of the length is zero at 293.3 bara.
   */
  private static final double METHANE_MMP = 293.3;

  /**
   * Makes a fluid.
   *
   * @param components names and mole fractions in turn
   * @return fluid
   */
  private static SystemInterface fluid(Object... components) {
    SystemInterface fluid = new SystemPrEos(344.15, 100.0);
    for (int i = 0; i < components.length; i += 2) {
      fluid.addComponent((String) components[i], (Double) components[i + 1]);
    }
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Runs the calculation.
   *
   * @param gas injected gas
   * @param low lowest pressure of the search in bara
   * @param high highest pressure of the search in bara
   * @return solved calculator
   */
  private static MMPCalculator run(SystemInterface gas, double low, double high) {
    MMPCalculator calculator = new MMPCalculator(fluid("methane", 0.2, "n-butane", 0.3, "nC10", 0.5), gas);
    calculator.setTemperature(71.0);
    calculator.setPressureRange(low, high);
    calculator.setMaximumContacts(80);
    calculator.run();
    return calculator;
  }

  /**
   * The answer must not depend on the search range.
   *
   * @param low lowest pressure in bara
   * @param high highest pressure in bara
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"20, 400", "60, 500", "150, 350"})
  void methaneFollowsTheTieLineOfTheOil(double low, double high) {
    MMPCalculator calculator = run(fluid("methane", 1.0), low, high);
    assertEquals(METHANE_MMP, calculator.getMMP(), 0.02 * METHANE_MMP);
    assertEquals(MiscibilityMechanism.VAPORIZING, calculator.getMiscibilityMechanism());
    assertFalse(calculator.isUpperEstimate());
  }

  /** The cells must find the same tie lines as the separate calculation. */
  @Tag("slow")
  @Test
  void tieLinesAreExact() {
    MMPCalculator calculator = new MMPCalculator(fluid("methane", 0.2, "n-butane", 0.3, "nC10", 0.5),
        fluid("methane", 1.0));
    calculator.setTemperature(71.0);
    calculator.setPressureRange(200.0, 400.0);
    calculator.setNumberOfPressurePoints(5);
    calculator.run();
    assertEquals(200.0, calculator.getPressures()[0], 1.0e-9);
    assertEquals(0.4312, calculator.getTieLineLengths()[0], 0.002);
    assertEquals(250.0, calculator.getPressures()[1], 1.0e-9);
    assertEquals(0.2700, calculator.getTieLineLengths()[1], 0.003);
  }

  /** CO2 needs the lowest pressure, and nitrogen is not miscible below 500 bara. */
  @Tag("slow")
  @Test
  void gasesHaveTheRightOrder() {
    double co2 = run(fluid("CO2", 1.0), 60.0, 300.0).getMMP();
    assertEquals(122.0, co2, 4.0);
    assertTrue(co2 < 0.5 * METHANE_MMP);

    MMPCalculator nitrogen = run(fluid("nitrogen", 1.0), 100.0, 500.0);
    assertTrue(Double.isNaN(nitrogen.getMMP()));
    assertEquals(MiscibilityMechanism.IMMISCIBLE, nitrogen.getMiscibilityMechanism());
    assertTrue(nitrogen.generateReport().contains("not reached below 500.0 bara"));
  }

  /** A gas component that is not in the oil must count as much as one that is there with a trace. */
  @Tag("slow")
  @Test
  void componentsThatTheOilDoesNotHaveAreIncluded() {
    MMPCalculator trace = new MMPCalculator(fluid("methane", 0.2, "n-butane", 0.3, "nC10", 0.4999, "CO2", 0.0001),
        fluid("CO2", 1.0));
    trace.setTemperature(71.0);
    trace.setPressureRange(60.0, 300.0);
    trace.setMaximumContacts(80);
    trace.run();
    assertEquals(trace.getMMP(), run(fluid("CO2", 1.0), 60.0, 300.0).getMMP(), 0.02 * trace.getMMP());
  }

  /** With two components, the MMP is the highest pressure where any mixture of them has two phases. */
  @Test
  void binaryMixtureGivesItsCriticalPressure() {
    double critical = 0.0;
    for (double pressure = 380.0; pressure < 420.0; pressure += 1.0) {
      for (double methane = 0.60; methane < 0.95; methane += 0.005) {
        SystemInterface mixture = fluid("methane", methane, "nC10", 1.0 - methane);
        mixture.setPressure(pressure);
        new ThermodynamicOperations(mixture).TPflash();
        if (mixture.getNumberOfPhases() > 1) {
          critical = pressure;
        }
      }
    }
    MMPCalculator calculator = new MMPCalculator(fluid("methane", 0.05, "nC10", 0.95), fluid("methane", 1.0));
    calculator.setTemperature(71.0);
    calculator.setPressureRange(50.0, 600.0);
    calculator.run();
    assertTrue(critical > 380.0 && critical < 419.0, "critical pressure " + critical);
    assertEquals(critical, calculator.getMMP(), 0.02 * critical);
    assertEquals(MiscibilityMechanism.FIRST_CONTACT, calculator.getMiscibilityMechanism());
  }

  /** The two methods that always returned the lowest pressure must stop. */
  @Test
  void methodsWithoutACalculationStop() {
    MMPCalculator calculator = new MMPCalculator(fluid("nC10", 1.0), fluid("methane", 1.0));
    assertThrows(UnsupportedOperationException.class, () -> calculator.setMethod(CalculationMethod.SLIM_TUBE));
    assertThrows(UnsupportedOperationException.class, () -> calculator.setMethod(CalculationMethod.RISING_BUBBLE));
    assertThrows(IllegalArgumentException.class, () -> calculator.setPressureRange(200.0, 100.0));
  }

  /** A search above the phase boundary must not report its lower limit as a measured MMP. */
  @Test
  void noTieLinesInRange() {
    MMPCalculator calculator = run(fluid("methane", 1.0), 600.0, 800.0);
    assertTrue(Double.isNaN(calculator.getMMP()));
    assertEquals(MiscibilityMechanism.UNKNOWN, calculator.getMiscibilityMechanism());
    assertTrue(calculator.generateReport().contains("insufficient tie lines"));
    for (double pressure : calculator.getPressures()) {
      assertTrue(pressure >= 600.0);
    }
  }
}
