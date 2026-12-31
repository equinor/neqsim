package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.CubicPureSaturation;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemPrEosvolcor;
import neqsim.thermo.system.SystemRKEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemSrkPenelouxEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Checks that pure-component saturation pressures belong to separate vapor and liquid roots for every model type.
 *
 * <p>
 * Reference vapor pressures are from CoolProp 8.1 reference equations of state.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PureSaturationPressureSolverTest {
  /** Saturation routines that a caller can choose between. */
  private enum Route {
    /** Bubble point without arguments. */
    BUBBLE,
    /** Bubble point by successive substitution. */
    BUBBLE_SUBSTITUTION,
    /** Bubble point with pressure derivatives. */
    BUBBLE_DERIVATIVES,
    /** Dew point. */
    DEW
  }

  /**
   * Creates a pure fluid.
   *
   * @param model short model name
   * @param component component name
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return fluid with a mixing rule
   */
  private static SystemInterface fluid(String model, String component, double temperature, double pressure) {
    SystemInterface fluid;
    int mixingRule = 2;
    switch (model) {
    case "CPA":
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
      mixingRule = 10;
      break;
    case "electrolyte-CPA":
      fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
      mixingRule = 10;
      break;
    case "PC-SAFT":
      fluid = new SystemPCSAFT(temperature, pressure);
      break;
    case "SRK-Peneloux":
      fluid = new SystemSrkPenelouxEos(temperature, pressure);
      break;
    case "PR-volcor":
      fluid = new SystemPrEosvolcor(temperature, pressure);
      break;
    case "RK":
      fluid = new SystemRKEos(temperature, pressure);
      break;
    case "GERG-2008":
      fluid = new SystemGERG2008Eos(temperature, pressure);
      break;
    case "PR":
      fluid = new SystemPrEos(temperature, pressure);
      break;
    case "SRK":
      fluid = new SystemSrkEos(temperature, pressure);
      break;
    default:
      throw new IllegalArgumentException(model);
    }
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule(mixingRule);
    return fluid;
  }

  /**
   * Runs one of the public saturation pressure routines.
   *
   * @param fluid fluid to solve
   * @param route routine to use
   * @throws IsNaNException if no saturation pressure is found
   */
  private static void solve(SystemInterface fluid, Route route) throws IsNaNException {
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    switch (route) {
    case BUBBLE:
      operations.bubblePointPressureFlash();
      break;
    case BUBBLE_SUBSTITUTION:
      operations.bubblePointPressureFlash(false);
      break;
    case BUBBLE_DERIVATIVES:
      operations.bubblePointPressureFlash(true);
      break;
    default:
      operations.dewPointPressureFlash();
      break;
    }
  }

  /**
   * Checks separate roots, equal fugacity and the pressure equation at the returned state.
   *
   * @param fluid solved fluid
   */
  private static void assertCoexistence(SystemInterface fluid) {
    double pressure = fluid.getPressure();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.getPhase(0).getMolarVolume() > 1.5 * fluid.getPhase(1).getMolarVolume());
    assertEquals(Math.log(fluid.getPhase(0).getComponent(0).getFugacityCoefficient()),
        Math.log(fluid.getPhase(1).getComponent(0).getFugacityCoefficient()), 1.0e-5);
    for (int phase = 0; phase < 2; phase++) {
      PhaseEosInterface root = (PhaseEosInterface) fluid.getPhase(phase);
      assertEquals(pressure, root.calcPressure(), 1.0e-5 * pressure);
      assertTrue(root.calcPressuredV() < 0.0);
      assertEquals(1.0, fluid.getPhase(phase).getComponent(0).getx(), 1.0e-12);
    }
  }

  /**
   * CPA used to return the starting guess, for example 38.02 bara for propane at 340 K.
   *
   * @param component component name
   * @param temperature temperature in kelvin
   * @param reference reference vapor pressure in bara
   * @throws IsNaNException if no saturation pressure is found
   */
  @ParameterizedTest
  @CsvSource({"propane, 295.9, 8.987", "propane, 332.9, 21.06", "propane, 340.0, 24.31", "ethane, 274.8, 24.83",
      "n-butane, 382.6, 18.27", "n-pentane, 375.8, 6.291", "n-hexane, 457.0, 13.89", "hydrogen, 23.2, 2.144",
      "nitrogen, 119.9, 24.98", "oxygen, 146.9, 37.27", "nC10, 300.0, 0.002071", "water, 373.15, 1.014"})
  void cpaMatchesReferenceVaporPressure(String component, double temperature, double reference) throws IsNaNException {
    for (Route route : Route.values()) {
      SystemInterface fluid = fluid("CPA", component, temperature, 5.0);
      solve(fluid, route);
      assertEquals(reference, fluid.getPressure(), 0.03 * reference, route.toString());
      assertCoexistence(fluid);
      assertEquals(route == Route.DEW ? 1.0 : 0.0, fluid.getBeta(0), 1.0e-9);
    }
  }

  /**
   * Compares models with the value expected from each model. RK differs from the reference value 24.31 bara by itself.
   *
   * @param model short model name
   * @param expected expected vapor pressure in bara
   * @throws IsNaNException if no saturation pressure is found
   */
  @ParameterizedTest
  @CsvSource({"electrolyte-CPA, 23.946", "PC-SAFT, 24.316", "PR-volcor, 24.450", "GERG-2008, 24.301", "RK, 26.038"})
  void everyModelFindsItsOwnVaporPressure(String model, double expected) throws IsNaNException {
    for (Route route : Route.values()) {
      for (double start : new double[] {0.01, 5.0, 60.0}) {
        SystemInterface fluid = fluid(model, "propane", 340.0, start);
        solve(fluid, route);
        assertEquals(expected, fluid.getPressure(), 1.0e-3, route + " from " + start + " bara");
      }
    }
  }

  /**
   * Tests the original propane case from both sides of saturation, including the single-root region.
   *
   * @throws IsNaNException if no saturation pressure is found
   */
  @Test
  void penelouxPressureIsIndependentOfStartingGuess() throws IsNaNException {
    SystemInterface srk = fluid("SRK", "propane", 340.0, 5.0);
    solve(srk, Route.BUBBLE);
    assertEquals(24.31, srk.getPressure(), 0.03 * 24.31);
    for (Route route : Route.values()) {
      for (double start : new double[] {0.01, 5.0, 60.0}) {
        SystemInterface shifted = fluid("SRK-Peneloux", "propane", 340.0, start);
        solve(shifted, route);
        assertEquals(srk.getPressure(), shifted.getPressure(), 1.0e-3, route + " from " + start + " bara");
        assertCoexistence(shifted);
      }
    }
  }

  /**
   * A Peneloux correction only shifts the volume, so the vapor pressure is that of SRK. The liquid density is within 8
   * %.
   *
   * @param component component name
   * @param temperature temperature in kelvin
   * @param density density of the saturated liquid from CoolProp 8.0.0 in kg/m3
   * @throws IsNaNException if no saturation pressure is found
   */
  @ParameterizedTest
  @CsvSource({"propane, 293.15, 500.1", "n-butane, 323.15, 542.3", "CO2, 273.15, 927.4", "n-hexane, 298.15, 654.8"})
  void penelouxCorrectionKeepsTheVaporPressureOfSrk(String component, double temperature, double density)
      throws IsNaNException {
    SystemInterface srk = fluid("SRK", component, temperature, 5.0);
    solve(srk, Route.BUBBLE);
    for (Route route : Route.values()) {
      SystemInterface fluid = fluid("SRK-Peneloux", component, temperature, 5.0);
      solve(fluid, route);
      assertEquals(srk.getPressure(), fluid.getPressure(), 1.0e-5 * srk.getPressure(), route.toString());
      fluid.initProperties();
      assertEquals(density, fluid.getPhase(1).getDensity("kg/m3"), 0.08 * density);
    }
  }

  /**
   * An independent TP flash must change from gas to liquid at the calculated pressure.
   *
   * @param model short model name
   * @throws IsNaNException if no saturation pressure is found
   */
  @ParameterizedTest
  @CsvSource({"CPA", "PC-SAFT", "SRK-Peneloux", "PR-volcor", "RK"})
  void tpFlashChangesPhaseAtTheSaturationPressure(String model) throws IsNaNException {
    SystemInterface saturated = fluid(model, "propane", 340.0, 5.0);
    solve(saturated, Route.BUBBLE);
    double pressure = saturated.getPressure();
    double dividingVolume = Math.sqrt(saturated.getPhase(0).getMolarVolume() * saturated.getPhase(1).getMolarVolume());
    SystemInterface below = fluid(model, "propane", 340.0, 0.99 * pressure);
    new ThermodynamicOperations(below).TPflash();
    assertTrue(below.getPhase(0).getMolarVolume() > dividingVolume);
    SystemInterface above = fluid(model, "propane", 340.0, 1.01 * pressure);
    new ThermodynamicOperations(above).TPflash();
    assertTrue(above.getPhase(0).getMolarVolume() < dividingVolume);
  }

  /**
   * The general solver must agree with the separate exact solution for ordinary cubic equations up to the critical
   * region.
   *
   * @param model short model name
   * @param component component name
   */
  @ParameterizedTest
  @CsvSource({"SRK, methane", "SRK, hydrogen", "SRK, CO2", "SRK, water", "SRK, nC10", "PR, methane", "PR, hydrogen",
      "PR, CO2", "PR, water", "PR, nC10"})
  void generalSolverMatchesExactCubicSolution(String model, String component) {
    for (double reducedTemperature : new double[] {0.5, 0.7, 0.9, 0.99, 0.999}) {
      SystemInterface fluid = fluid(model, component, 300.0, 1.0);
      fluid.setTemperature(reducedTemperature * fluid.getPhase(0).getComponent(0).getTC());
      fluid.init(0);
      fluid.setNumberOfPhases(2);
      assertTrue(new PureSaturationPressureSolver(fluid).solve(), component + " at Tr " + reducedTemperature);
      double exact = CubicPureSaturation.pressure((PhaseEos) fluid.getPhase(0));
      assertEquals(exact, fluid.getPressure(), 1.0e-6 * exact, component + " at Tr " + reducedTemperature);
    }
  }

  /** PC-SAFT has no hydrogen liquid with the stored parameters, so there is no saturation pressure to return. */
  @Test
  void missingLiquidRootIsAnErrorAndKeepsTheCallersPressure() {
    for (Route route : Route.values()) {
      SystemInterface fluid = fluid("PC-SAFT", "hydrogen", 23.2, 5.0);
      assertThrows(IsNaNException.class, () -> solve(fluid, route), route.toString());
      assertEquals(5.0, fluid.getPressure(), 0.0);
    }
    SystemInterface direct = fluid("PC-SAFT", "hydrogen", 23.2, 5.0);
    direct.init(0);
    direct.setNumberOfPhases(2);
    assertFalse(new PureSaturationPressureSolver(direct).solve());
  }

  /** Above the critical temperature the routines must still refuse to give a value. */
  @Test
  void supercriticalTemperatureIsAnError() {
    for (Route route : Route.values()) {
      SystemInterface fluid = fluid("CPA", "propane", 400.0, 5.0);
      assertThrows(Exception.class, () -> solve(fluid, route), route.toString());
    }
  }

  /**
   * A fluid that already holds the result of another flash must give the same answer as a new fluid.
   *
   * @throws IsNaNException if no saturation pressure is found
   */
  @Test
  void resultDoesNotDependOnThePreviousState() throws IsNaNException {
    SystemInterface fluid = fluid("CPA", "propane", 250.0, 60.0);
    new ThermodynamicOperations(fluid).TPflash();
    double[] temperatures = {340.0, 280.0, 340.0};
    for (int i = 0; i < temperatures.length; i++) {
      SystemInterface fresh = fluid("CPA", "propane", temperatures[i], 5.0);
      solve(fresh, Route.BUBBLE);
      fluid.setTemperature(temperatures[i]);
      solve(fluid, i == 1 ? Route.DEW : Route.BUBBLE);
      assertEquals(fresh.getPressure(), fluid.getPressure(), 1.0e-6 * fresh.getPressure());
      assertCoexistence(fluid);
    }
  }
}
