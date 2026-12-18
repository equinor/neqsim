package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Liquid volume transfer and direct checks of the experimental gas calibration.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class StatoilChlorideCalibrationTest {
  /** Rogers and Pitzer (1982), DOI 10.1063/1.555660, Table A-4, pp. 44-46. */
  @Test
  void sodiumChlorideVolumeTransfer() {
    // Specific volume in cm3/g at 1, 3 and 5 mol/kg. Use the four-decimal series throughout.
    double[][] volumes = {{0.9672, 0.9084, 0.8622}, {0.9953, 0.9335, 0.8852}, {1.0341, 0.9655, 0.9131},
        {0.9600, 0.9026, 0.8574}, {0.9872, 0.9269, 0.8796}, {1.0238, 0.9572, 0.9064}, {0.9532, 0.8970, 0.8527},
        {0.9795, 0.9207, 0.8744}, {1.0145, 0.9497, 0.9001}};
    double error = 0;
    for (int row = 0; row < volumes.length; row++) {
      double temperature = 323.15 + 50 * (row % 3);
      double pressure = 200 + 200 * (row / 3);
      for (int col = 0; col < volumes[row].length; col++) {
        double molality = 1 + 2 * col;
        double target = 1000 / volumes[row][col];
        double baseline = density(temperature, pressure, molality, StatoilElectrolyteProfile.LEGACY);
        double fitted = density(temperature, pressure, molality, null);
        assertTrue(Math.abs(fitted - target) < Math.abs(baseline - target));
        error += Math.pow(fitted - target, 2);
      }
    }
    assertTrue(Math.sqrt(error / 27) < 21);
  }

  /**
   * Evaluate the untranslated liquid EOS density.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param molality NaCl molality
   * @param profile explicit profile or null for automatic selection
   * @return density in kg/m3
   */
  private double density(double temperature, double pressure, double molality, StatoilElectrolyteProfile profile) {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(temperature, pressure, profile);
    fluid.addComponent("water", 1 / 0.01801528);
    fluid.addComponent("Na+", molality);
    fluid.addComponent("Cl-", molality);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    fluid.init(1);
    return fluid.getPhase(0).getDensity();
  }

  /** The public flash uses the same pair for either order and retains the native temperature derivatives. */
  @Test
  void directFlashAndTemperatureDerivative() {
    SystemElectrolyteCPAstatoil fluid = SystemElectrolyteCPAstatoil.forCO2ChlorideBrine(323.15, 217.24);
    fluid.addComponent("water", 1 / 0.01801528);
    fluid.addComponent("Cl-", 0.22 / (0.78 * 0.05844277));
    fluid.addComponent("Na+", 0.22 / (0.78 * 0.05844277));
    fluid.addComponent("CO2", 5);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    assertEquals(2, fluid.getNumberOfPhases());
    PhaseInterface liquid = fluid.getPhase("aqueous");
    double co2 = liquid.getComponent("CO2").getx();
    assertEquals(0.0105, co2 / (co2 + liquid.getComponent("water").getx()), 0.0015);
    ElectrolyteMixingRulesInterface rule = ((PhaseElectrolyteCPAstatoil) liquid).getElectrolyteMixingRule();
    double value = rule.getWij(2, 3, 323.15);
    assertEquals(value, rule.getWij(3, 2, 323.15), 1e-14);
    assertEquals((rule.getWij(2, 3, 323.16) - rule.getWij(2, 3, 323.14)) / 0.02, rule.getWijT(2, 3, 323.15), 1e-14);
    fluid.setMixingRule(10);
    fluid.init(0);
    PhaseElectrolyteCPAstatoil reset = (PhaseElectrolyteCPAstatoil) fluid.getPhase(0);
    assertEquals(value, reset.getElectrolyteMixingRule().getWij(2, 3, 323.15), 1e-14);
  }

  /** Reject other solvents before assigning the fitted interactions. */
  @Test
  void rejectsUnsupportedSolvent() {
    SystemElectrolyteCPAstatoil fluid = SystemElectrolyteCPAstatoil.forCO2ChlorideBrine(373.15, 200);
    fluid.addComponent("CO2", 5);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("K+", 1);
    fluid.addComponent("Cl-", 1);
    fluid.addComponent("MEG", 1);
    assertThrows(IllegalArgumentException.class, () -> fluid.setMixingRule(10));
  }
}
