package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the density character of phases near and above the critical temperature (NeqSim-Colab issue 1031).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DensePhaseClassifierTest {
  /**
   * Adds components and flashes a fluid.
   *
   * @param fluid empty fluid at the wanted temperature and pressure
   * @param mixingRule number of the mixing rule
   * @param composition component names and amounts in turn
   * @return flashed fluid
   */
  private static SystemInterface flash(SystemInterface fluid, int mixingRule, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(composition.length > 2);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  @ParameterizedTest
  @CsvSource({"-20.0, 100.0, true", "25.0, 100.0, true", "31.5, 100.0, true", "40.0, 100.0, true", "50.0, 150.0, true",
      "100.0, 100.0, false", "25.0, 60.0, false", "25.0, 40.0, false"})
  void pureCo2FollowsTheDensityAndNotTheName(double temperatureC, double pressure, boolean dense) {
    double temperature = 273.15 + temperatureC;
    SystemInterface gerg = flash(new SystemGERG2008Eos(temperature, pressure), 2, "CO2", 1.0);
    SystemInterface srk = flash(new SystemSrkEos(temperature, pressure), 2, "CO2", 1.0);
    assertEquals(dense, DensePhaseClassifier.isDense(gerg.getPhase(0)), "GERG-2008");
    assertEquals(dense, DensePhaseClassifier.isDense(srk.getPhase(0)), "SRK");
  }

  @Test
  void theNameChangesAtTheCriticalTemperatureButTheCharacterDoesNot() {
    SystemInterface below = flash(new SystemGERG2008Eos(298.15, 100.0), 2, "CO2", 1.0);
    SystemInterface above = flash(new SystemGERG2008Eos(304.65, 100.0), 2, "CO2", 1.0);

    assertEquals(PhaseType.LIQUID, below.getPhase(0).getType());
    assertEquals(PhaseType.GAS, above.getPhase(0).getType());
    assertFalse(DensePhaseClassifier.hasDenseGas(below));
    assertTrue(DensePhaseClassifier.hasDenseGas(above));
    // Span and Wagner: 817.6 and 755.6 kg/m3 with a critical density of 467.6 kg/m3
    assertEquals(817.6 / 467.6, DensePhaseClassifier.getReducedDensity(below.getPhase(0)), 0.04);
    assertEquals(755.6 / 467.6, DensePhaseClassifier.getReducedDensity(above.getPhase(0)), 0.04);
  }

  @Test
  void lightHydrocarbonGasKeepsItsNameAndIsNotDense() {
    SystemInterface methane = flash(new SystemSrkEos(298.15, 100.0), 2, "methane", 1.0);
    assertEquals(PhaseType.GAS, methane.getPhase(0).getType());
    assertFalse(DensePhaseClassifier.hasDenseGas(methane));
  }

  @Test
  void liquidsAreDenseAndTheGasAboveThemIsNot() {
    SystemInterface fluid = flash(new SystemSrkCPAstatoil(298.15, 20.0), 10, "methane", 0.5, "n-heptane", 0.3, "water",
        0.2);
    assertEquals(3, fluid.getNumberOfPhases());
    for (int i = 0; i < 3; i++) {
      boolean gas = fluid.getPhase(i).getType() == PhaseType.GAS;
      assertEquals(!gas, DensePhaseClassifier.isDense(fluid.getPhase(i)), fluid.getPhase(i).getPhaseTypeName());
    }
    assertFalse(DensePhaseClassifier.hasDenseGas(fluid));
  }

  @Test
  void aComponentThatIsAbsentFromThePhaseDoesNotMatter() {
    SystemInterface pure = flash(new SystemSrkEos(313.15, 100.0), 2, "CO2", 1.0);
    SystemInterface withEmptySlot = flash(new SystemSrkEos(313.15, 100.0), 2, "CO2", 1.0, "nitrogen", 0.0);
    assertEquals(DensePhaseClassifier.getReducedDensity(pure.getPhase(0)),
        DensePhaseClassifier.getReducedDensity(withEmptySlot.getPhase(0)), 1.0e-6);
  }

  @Test
  void aSolidOrMissingCriticalDataHasNoReducedDensity() {
    SystemInterface fluid = flash(new SystemSrkEos(313.15, 100.0), 2, "CO2", 1.0);
    fluid.getPhase(0).setType(PhaseType.SOLID);
    assertTrue(Double.isNaN(DensePhaseClassifier.getReducedDensity(fluid.getPhase(0))));
    assertFalse(DensePhaseClassifier.isDense(fluid.getPhase(0)));

    fluid.getPhase(0).setType(PhaseType.GAS);
    fluid.getPhase(0).getComponent(0).setTC(0.0);
    assertTrue(Double.isNaN(DensePhaseClassifier.getReducedDensity(fluid.getPhase(0))));
    assertFalse(DensePhaseClassifier.isDense(fluid.getPhase(0)));
  }

  /** Runs the example in docs/thermo/thermodynamic_models.md. */
  @Test
  void documentationExample() {
    SystemInterface co2 = new SystemGERG2008Eos(313.15, 100.0);
    co2.addComponent("CO2", 1.0);
    new ThermodynamicOperations(co2).TPflash();
    assertEquals("gas", co2.getPhase(0).getPhaseTypeName());
    assertTrue(DensePhaseClassifier.isDense(co2.getPhase(0)));
    assertEquals(1.33, DensePhaseClassifier.getReducedDensity(co2.getPhase(0)), 0.01);
    assertEquals(629.0, co2.getPhase(0).getMolarMass() / co2.getPhase(0).getMolarVolume() * 1.0e5, 0.5);
  }
}
