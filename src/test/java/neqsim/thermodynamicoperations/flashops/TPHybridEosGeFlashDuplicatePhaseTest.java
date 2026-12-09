package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * A gas with ethane and propane keeps the oil role of the hybrid EOS-GE flash active although no hydrocarbon liquid
 * exists. The oil object then converges to the gas root. The flash must merge the two identical phases instead of
 * iterating on their undetermined split.
 */
public class TPHybridEosGeFlashDuplicatePhaseTest extends neqsim.NeqSimTest {
  /**
   * These three temperatures left a solver residual of 5.6e-7 to 5.5e-6 and a water balance error of 1.1e-7 to 5.0e-7,
   * and the flash threw.
   */
  @Test
  @DisplayName("gas and brine without oil: flash converges with one hydrocarbon phase")
  public void gasBrineFlashMergesIdenticalGasAndOil() {
    for (double temperature : new double[] {289.0, 293.0, 294.0}) {
      SystemInterface fluid = gasAndBrine(temperature, 200.0, 0.0, 10.0, false);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(2, fluid.getNumberOfPhases(), "phases at " + temperature + " K");
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
      assertEquals(0.5631, fluid.getPhase(PhaseType.AQUEOUS).getBeta(), 2.0e-4);
      double water = 0.0;
      for (int phase = 0; phase < 2; phase++) {
        water += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent("water").getx();
      }
      assertEquals(fluid.getPhase(0).getComponent("water").getz(), water, 1.0e-9, "water balance");
    }
  }

  /**
   * Hydrate temperatures that threw before the merge, with the values of the electrolyte CPA models for comparison
   * (15.46, 19.83 and 9.62 °C with {@code SystemElectrolyteCPAstatoil}).
   *
   * @throws Exception if a hydrate calculation fails
   */
  @Test
  @DisplayName("hydrate temperature of natural gas over NaCl and MEG brine")
  public void hydrateTemperatureOfGasOverBrine() throws Exception {
    assertEquals(15.23, hydrateTemperature(50.0, 0.0, 3.5), 0.3);
    assertEquals(19.81, hydrateTemperature(200.0, 0.0, 10.0), 0.3);
    assertEquals(16.44, hydrateTemperature(200.0, 0.0, 15.0), 0.3);
    assertEquals(9.17, hydrateTemperature(100.0, 30.0, 3.0), 0.3);
    assertEquals(19.67, hydrateTemperature(100.0, 0.0, 3.5), 0.1, "state that converged before the change");
  }

  /**
   * A feed with heavy hydrocarbons must keep its oil phase.
   */
  @Test
  @DisplayName("gas, oil and brine keep three phases")
  public void distinctOilPhaseIsNotMerged() {
    SystemInterface fluid = gasAndBrine(278.15, 100.0, 0.0, 3.5, true);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.getPhase(PhaseType.OIL).getBeta() > 0.05);
    assertFalse(Math.abs(fluid.getPhase(PhaseType.OIL).getMolarVolume()
        - fluid.getPhase(PhaseType.GAS).getMolarVolume()) < 1.0e-3 * fluid.getPhase(PhaseType.GAS).getMolarVolume());
  }

  /**
   * Hydrate temperature of the gas over a brine.
   *
   * @param pressure pressure in bara
   * @param megWeightPercent MEG as weight percent of water and MEG
   * @param saltWeightPercent NaCl as weight percent of water and NaCl
   * @return hydrate temperature in degrees Celsius
   * @throws Exception if the hydrate calculation fails
   */
  private static double hydrateTemperature(double pressure, double megWeightPercent, double saltWeightPercent)
      throws Exception {
    SystemInterface fluid = gasAndBrine(283.15, pressure, megWeightPercent, saltWeightPercent, false);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    return fluid.getTemperature("C");
  }

  /**
   * Methane, ethane and propane (40, 4 and 2 mol) with 1 kg water, optional MEG, NaCl and oil.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param megWeightPercent MEG as weight percent of water and MEG
   * @param saltWeightPercent NaCl as weight percent of water and NaCl
   * @param withOil whether to add 4 mol n-heptane and 4 mol nC10
   * @return the configured fluid
   */
  private static SystemInterface gasAndBrine(double temperature, double pressure, double megWeightPercent,
      double saltWeightPercent, boolean withOil) {
    SystemInterface fluid = new SystemPitzer(temperature, pressure);
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 2.0);
    if (withOil) {
      fluid.addComponent("n-heptane", 4.0);
      fluid.addComponent("nC10", 4.0);
    }
    fluid.addComponent("water", 1.0 / 0.01801528);
    if (megWeightPercent > 0.0) {
      fluid.addComponent("MEG", megWeightPercent / (100.0 - megWeightPercent) / 0.06207);
    }
    double salt = saltWeightPercent / (100.0 - saltWeightPercent) / 0.05844;
    fluid.addComponent("Na+", salt);
    fluid.addComponent("Cl-", salt);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }
}
