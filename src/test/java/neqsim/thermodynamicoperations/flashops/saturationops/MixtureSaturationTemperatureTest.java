package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Bubble and dew temperatures of mixtures must be real phase boundaries, or the call must fail. The expected values
 * were found separately with TP flashes, as the temperature where the number of phases changes.
 *
 * @author NeqSim
 * @version 1.0
 */
class MixtureSaturationTemperatureTest {
  /** Start temperatures in kelvin: 0, 20 and 60 °C. The answer must not depend on them. */
  private static final double[] START_TEMPERATURES = {273.15, 293.15, 333.15};

  /**
   * Create one of the test fluids. All compositions are invented.
   *
   * @param name fluid name
   * @param equationOfState SRK or PR
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return fluid with mixing rule
   */
  private static SystemInterface createFluid(String name, String equationOfState, double temperature, double pressure) {
    SystemInterface fluid = "PR".equals(equationOfState) ? new SystemPrEos(temperature, pressure)
        : new SystemSrkEos(temperature, pressure);
    String[] components;
    double[] fractions;
    switch (name) {
    case "condensate":
      components = new String[] {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane", "n-hexane", "n-heptane",
          "nC10"};
      fractions = new double[] {0.01, 0.02, 0.72, 0.08, 0.05, 0.03, 0.03, 0.03, 0.03};
      break;
    case "rich":
      components = new String[] {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane", "n-pentane"};
      fractions = new double[] {0.01, 0.02, 0.80, 0.09, 0.05, 0.02, 0.01};
      break;
    case "lean":
      components = new String[] {"nitrogen", "CO2", "methane", "ethane", "propane"};
      fractions = new double[] {0.01, 0.01, 0.95, 0.025, 0.005};
      break;
    case "heavyTail":
      components = new String[] {"methane", "ethane", "propane", "n-heptane", "nC10"};
      fractions = new double[] {0.92, 0.05, 0.02, 0.007, 0.003};
      break;
    case "oil":
      components = new String[] {"methane", "ethane", "propane", "n-butane", "n-hexane", "n-heptane", "nC10"};
      fractions = new double[] {0.35, 0.07, 0.07, 0.06, 0.10, 0.15, 0.20};
      break;
    case "CO2":
      components = new String[] {"CO2", "nitrogen", "methane"};
      fractions = new double[] {0.95, 0.02, 0.03};
      break;
    default:
      throw new IllegalArgumentException("Unknown test fluid " + name);
    }
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Count phases with a separate TP flash of a new fluid.
   *
   * @param name fluid name
   * @param equationOfState SRK or PR
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return number of phases
   */
  private static int countPhases(String name, String equationOfState, double temperature, double pressure) {
    SystemInterface fluid = createFluid(name, equationOfState, temperature, pressure);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid.getNumberOfPhases();
  }

  /**
   * Run one of the two temperature calls.
   *
   * @param fluid fluid to solve
   * @param bubble true for the bubble point
   * @throws IsNaNException if there is no such point
   */
  private static void solve(SystemInterface fluid, boolean bubble) throws IsNaNException {
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    if (bubble) {
      operations.bubblePointTemperatureFlash();
    } else {
      operations.dewPointTemperatureFlash();
    }
  }

  /**
   * Check temperature, phase change and equal fugacities from three start temperatures.
   *
   * @param name fluid name
   * @param equationOfState SRK or PR
   * @param pressure pressure in bara
   * @param bubble true for the bubble point
   * @param expected temperature in kelvin where a TP flash scan changes its number of phases
   * @throws IsNaNException if the point is not found
   */
  @ParameterizedTest
  @CsvSource({"condensate,SRK,100,false,449.65", "condensate,PR,100,false,443.97", "condensate,SRK,150,false,436.36",
      "condensate,SRK,50,false,445.75", "rich,SRK,100,false,268.58", "heavyTail,SRK,100,false,357.43",
      "heavyTail,PR,150,false,318.64", "condensate,SRK,20,true,167.36", "condensate,PR,50,true,198.10",
      "rich,SRK,50,true,202.61", "lean,SRK,50,true,196.42", "heavyTail,PR,20,true,168.30", "oil,SRK,50,true,235.22",
      "CO2,SRK,50,true,270.71"})
  void findsTheSameRealBoundaryFromEveryStart(String name, String equationOfState, double pressure, boolean bubble,
      double expected) throws IsNaNException {
    assertNotEquals(countPhases(name, equationOfState, expected - 0.1, pressure),
        countPhases(name, equationOfState, expected + 0.1, pressure));
    for (double start : START_TEMPERATURES) {
      SystemInterface fluid = createFluid(name, equationOfState, start, pressure);
      solve(fluid, bubble);
      assertEquals(expected, fluid.getTemperature(), 0.03);
      assertEquals(pressure, fluid.getPressure(), 1.0e-9);
      assertEquals(2, fluid.getNumberOfPhases());
      fluid.init(1);
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        ComponentInterface gas = fluid.getPhase(0).getComponent(i);
        ComponentInterface liquid = fluid.getPhase(1).getComponent(i);
        double logRatio = Math.log(gas.getx() * gas.getFugacityCoefficient())
            - Math.log(liquid.getx() * liquid.getFugacityCoefficient());
        assertEquals(0.0, logRatio, 2.0e-3, gas.getName());
        assertEquals(gas.getz(), (bubble ? liquid : gas).getx(), 1.0e-6);
      }
    }
  }

  /**
   * Points that do not exist must fail and leave the temperature as it was.
   *
   * @param name fluid name
   * @param equationOfState SRK or PR
   * @param pressure pressure in bara
   * @param bubble true for the bubble point
   */
  @ParameterizedTest
  @CsvSource({"CO2,SRK,150,true", "CO2,SRK,150,false", "lean,SRK,150,true", "lean,PR,150,false", "rich,SRK,150,true",
      "oil,SRK,150,true", "oil,SRK,150,false"})
  void failsAboveTheCricondenbar(String name, String equationOfState, double pressure, boolean bubble) {
    for (double start : START_TEMPERATURES) {
      SystemInterface fluid = createFluid(name, equationOfState, start, pressure);
      assertThrows(IsNaNException.class, () -> solve(fluid, bubble));
      assertEquals(start, fluid.getTemperature(), 1.0e-12);
    }
  }

  /**
   * Interrupts a trial TP flash in a narrow interval around the rich gas dew point.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class InterruptedFlashFluid extends SystemSrkEos {
    private static final long serialVersionUID = 1000L;

    /** {@inheritDoc} */
    @Override
    public void setTemperature(double temperature) {
      if (temperature > 268.5 && temperature < 268.65) {
        throw new IllegalStateException("No TP solution in this interval");
      }
      super.setTemperature(temperature);
    }
  }

  /** A failed trial during refinement cannot stand in for an observed single phase. */
  @Test
  void failedTrialDoesNotDefineABoundary() {
    SystemInterface reference = createFluid("rich", "SRK", 293.15, 100.0);
    reference.init(0);
    SystemInterface interrupted = new InterruptedFlashFluid();
    interrupted.setPressure(100.0);
    interrupted.setTemperature(293.15);
    for (int i = 0; i < reference.getNumberOfComponents(); i++) {
      ComponentInterface component = reference.getComponent(i);
      interrupted.addComponent(component.getComponentName(), component.getz());
    }
    interrupted.setMixingRule("classic");
    interrupted.init(0);
    assertTrue(new SaturationTemperatureVerifier(reference, false).solve(reference, () -> false));
    assertFalse(new SaturationTemperatureVerifier(interrupted, false).solve(interrupted, () -> false));
    assertEquals(293.15, interrupted.getTemperature(), 1.0e-12);
  }

  /** Between the critical pressure and the cricondenbar the cold boundary of a gas is a dew point. */
  @Test
  void doesNotCallARetrogradeDewPointABubblePoint() {
    assertEquals(1, countPhases("rich", "SRK", 254.0, 100.0));
    assertEquals(2, countPhases("rich", "SRK", 255.0, 100.0));
    SystemInterface fluid = createFluid("rich", "SRK", 253.15, 100.0);
    assertThrows(IsNaNException.class, () -> solve(fluid, true));
  }

  /**
   * The false solution with two copies of the feed must also be refused in a fluid with water, which has no flash
   * check.
   */
  @Test
  void refusesTheTrivialSolutionWithWater() {
    for (double start : START_TEMPERATURES) {
      SystemInterface fluid = createFluid("rich", "SRK", start, 150.0);
      fluid.addComponent("water", 0.002);
      fluid.setMixingRule("classic");
      assertThrows(IsNaNException.class, () -> solve(fluid, true));
    }
  }

  /**
   * A nearly pure fluid boils within a much smaller interval than the flash check resolves. It must still be solved.
   *
   * @throws IsNaNException if a point is not found
   */
  @Test
  void solvesANearlyPureFluid() throws IsNaNException {
    SystemInterface pure = new SystemSrkEos(300.0, 10.0);
    pure.addComponent("propane", 1.0);
    pure.setMixingRule("classic");
    solve(pure, true);
    for (boolean bubble : new boolean[] {true, false}) {
      SystemInterface fluid = new SystemSrkEos(280.0, 10.0);
      fluid.addComponent("propane", 1.0);
      fluid.addComponent("n-butane", 1.0e-7);
      fluid.setMixingRule("classic");
      solve(fluid, bubble);
      assertEquals(pure.getTemperature(), fluid.getTemperature(), 0.01);
    }
  }

  /**
   * The settings of the caller's fluid must survive the check, which works on a copy.
   *
   * @throws IsNaNException if the dew point is not found
   */
  @Test
  void keepsTheMultiPhaseSetting() throws IsNaNException {
    SystemInterface fluid = createFluid("condensate", "SRK", 293.15, 100.0);
    fluid.setMultiPhaseCheck(true);
    solve(fluid, false);
    assertTrue(fluid.doMultiPhaseCheck());
    assertEquals(449.65, fluid.getTemperature(), 0.03);
  }
}
