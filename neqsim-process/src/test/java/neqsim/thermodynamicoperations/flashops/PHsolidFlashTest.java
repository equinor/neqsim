package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Pressure-enthalpy flash with a solid: phase-change lines of pure components, mixtures and refused input.
 *
 * @author Even Solbraa
 * @version 1.0.0
 */
class PHsolidFlashTest extends neqsim.NeqSimTest {
  /**
   * Create one mole of a pure component at its start state.
   *
   * @param name component name
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @return flashed and initialized fluid
   */
  private static SystemInterface pure(String name, double temperatureC, double pressure) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule("classic");
    fluid.setSolidPhaseCheck(name);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /** Dense CO2 let down to 1.5 bara gives dry ice and gas on the sublimation line, as a heat balance by hand does. */
  @Test
  void letDownOfDenseCo2GivesDryIceAndGas() {
    SystemInterface fluid = pure("CO2", 10.0, 100.0);
    double enthalpy = fluid.getEnthalpy();
    fluid.setPressure(1.5);
    new ThermodynamicOperations(fluid).PHsolidFlash(enthalpy);

    assertEquals(-73.6, fluid.getTemperature("C"), 1.0);
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    // For a pure component the mole fraction and the mass fraction of the solid are the same.
    assertEquals(0.36, fluid.getPhase(PhaseType.SOLID).getBeta(), 0.03);
    assertEquals(enthalpy, fluid.getEnthalpy(), 1.0e-3);
    assertEquals(1.0, fluid.getPhase(PhaseType.GAS).getNumberOfMolesInPhase()
        + fluid.getPhase(PhaseType.SOLID).getNumberOfMolesInPhase(), 1.0e-9);
    fluid.initProperties();
    assertEquals(1560.0, fluid.getPhase(PhaseType.SOLID).getDensity("kg/m3"), 50.0);
  }

  /**
   * Every heat removal ends in the right phases with a closed heat balance.
   *
   * @param name component name
   * @param startC start temperature in Celsius
   * @param startPressure start pressure in bara
   * @param pressure final pressure in bara
   * @param heat heat added in J/mol
   * @param phases expected phase types, separated by a plus sign
   * @param temperatureC expected temperature in Celsius
   */
  @ParameterizedTest
  @CsvSource({"water, 20, 1.01325, 1.01325, -4000, AQUEOUS+SOLID, 0.0",
      "water, 20, 1.01325, 1.01325, -9000, SOLID, -24.8", "benzene, 20, 1.01325, 1.01325, -9000, OIL+SOLID, 5.4",
      "CO2, 10, 100, 20, 0, GAS+OIL, -19.5", "CO2, 10, 100, 20, -9000, OIL+SOLID, -56.6",
      "CO2, 10, 100, 20, -16000, SOLID, -66.8", "CO2, 10, 100, 1.5, 9000, GAS+SOLID, -73.3",
      "CO2, 10, 100, 1.5, 11000, GAS, -18.7"})
  void pureComponentClosesTheHeatBalance(String name, double startC, double startPressure, double pressure, double heat,
      String phases, double temperatureC) {
    SystemInterface fluid = pure(name, startC, startPressure);
    double enthalpy = fluid.getEnthalpy() + heat;
    fluid.setPressure(pressure);
    new ThermodynamicOperations(fluid).PHsolidFlash(enthalpy);

    StringBuilder found = new StringBuilder();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      found.append(i == 0 ? "" : "+").append(fluid.getPhase(i).getType());
    }
    assertEquals(phases, found.toString());
    assertEquals(temperatureC, fluid.getTemperature("C"), Math.max(0.5, 0.02 * Math.abs(temperatureC)));
    assertEquals(enthalpy, fluid.getEnthalpy(), 2.0e-3);
    assertTrue(fluid.doSolidPhaseCheck());
  }

  /** The flash returns the state that a temperature flash started from, from guesses on both sides. */
  @Test
  void mixtureReturnsToTheTemperatureFlashState() {
    for (double temperature : new double[] {160.0, 185.0, 200.0, 230.0}) {
      for (double guess : new double[] {150.0, 210.0, 280.0}) {
        SystemInterface fluid = new SystemSrkEos(temperature, 5.0);
        fluid.addComponent("methane", 0.7);
        fluid.addComponent("CO2", 0.3);
        fluid.setMixingRule("classic");
        fluid.setSolidPhaseCheck("CO2");
        ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
        operations.TPSolidflash();
        fluid.init(3);
        double enthalpy = fluid.getEnthalpy();
        boolean solid = fluid.hasPhaseType(PhaseType.SOLID);
        fluid.setTemperature(guess);
        operations.PHsolidFlash(enthalpy);
        assertEquals(temperature, fluid.getTemperature(), 1.0e-3);
        assertEquals(solid, fluid.hasPhaseType(PhaseType.SOLID));
      }
    }
  }

  /** The solid selection survives a specification on the boiling line, where the solid check is off for a moment. */
  @Test
  void solidSelectionIsKept() {
    SystemInterface fluid = pure("CO2", 10.0, 100.0);
    double enthalpy = fluid.getEnthalpy();
    fluid.setPressure(20.0);
    new ThermodynamicOperations(fluid).PHsolidFlash(enthalpy);
    assertFalse(fluid.hasPhaseType(PhaseType.SOLID));
    assertTrue(fluid.getPhase(0).getComponent(0).doSolidCheck());
    fluid.setPressure(1.5);
    new ThermodynamicOperations(fluid).PHsolidFlash(enthalpy);
    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
  }

  /** Impossible specifications are refused and do not return the last trial state. */
  @Test
  void impossibleEnthalpyIsRefused() {
    SystemInterface fluid = pure("CO2", 10.0, 100.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalArgumentException.class, () -> operations.PHsolidFlash(Double.NaN));
    assertThrows(IllegalStateException.class, () -> operations.PHsolidFlash(-1.0e9));
  }
}
