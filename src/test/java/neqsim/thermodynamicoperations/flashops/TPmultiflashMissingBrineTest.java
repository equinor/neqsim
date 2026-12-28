package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that gas, oil and brine at low pressure keep the aqueous phase and the salt.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TPmultiflashMissingBrineTest extends NeqSimTest {
  /** Salt in the feed, mol of Na+ and of Cl-. */
  private static final double SALT_MOLES = 0.47;

  /**
   * Flashes methane, CO2, n-decane, water and NaCl.
   *
   * @param fluid empty fluid at the flash temperature and pressure
   * @param waterMoles water in the feed, mol
   * @param saltMoles NaCl in the feed, mol
   * @return the flashed fluid
   */
  private static SystemInterface flash(SystemInterface fluid, double waterMoles, double saltMoles) {
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("nC10", 50.0);
    fluid.addComponent("CO2", 0.3);
    fluid.addComponent("water", waterMoles);
    if (saltMoles > 0.0) {
      fluid.addComponent("Na+", saltMoles);
      fluid.addComponent("Cl-", saltMoles);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /**
   * Creates an empty electrolyte fluid.
   *
   * @param model "MM" or "Statoil"
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @return empty fluid
   */
  private static SystemInterface electrolyteFluid(String model, double temperatureC, double pressure) {
    return "MM".equals(model) ? new SystemElectrolyteCPAMM(temperatureC + 273.15, pressure)
        : new SystemElectrolyteCPAstatoil(temperatureC + 273.15, pressure);
  }

  /**
   * Checks ion placement, the material balance and equal fugacities of the molecular components.
   *
   * @param fluid flashed fluid
   */
  private static void assertBrineEquilibrium(SystemInterface fluid) {
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    assertEquals(SALT_MOLES, fluid.getComponent("Na+").getNumberOfmoles(), 1.0e-9);
    assertEquals(SALT_MOLES, fluid.getPhase("aqueous").getComponent("Na+").getNumberOfMolesInPhase(), 1.0e-8);
    assertEquals(SALT_MOLES, fluid.getPhase("aqueous").getComponent("Cl-").getNumberOfMolesInPhase(), 1.0e-8);

    PhaseInterface reference = fluid.getPhase(0);
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        double fraction = fluid.getPhase(phase).getComponent(component).getx();
        recovered += fluid.getBeta(phase) * fraction;
        if (reference.getComponent(component).getIonicCharge() == 0) {
          assertEquals(1.0, fraction * fluid.getPhase(phase).getComponent(component).getFugacityCoefficient()
              / (reference.getComponent(component).getx() * reference.getComponent(component).getFugacityCoefficient()),
              1.0e-7, reference.getComponent(component).getComponentName() + " fugacity");
        }
      }
      assertEquals(reference.getComponent(component).getz(), recovered, 1.0e-9);
    }
  }

  /**
   * The salt stays in a brine that is in equilibrium with gas and oil, with much and little water.
   *
   * @param model electrolyte model
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param waterMoles water in the feed, mol
   */
  @ParameterizedTest
  @CsvSource({"MM, 83.5, 1.8, 30", "Statoil, 83.5, 1.8, 30", "MM, 25.0, 1.01325, 5", "Statoil, 25.0, 1.01325, 5",
      "MM, 65.0, 1.8, 5", "Statoil, 65.0, 1.8, 5", "MM, 83.5, 1.2, 5", "MM, 83.5, 4.0, 5", "Statoil, 83.5, 4.0, 5"})
  void lowPressureBrineKeepsItsSalt(String model, double temperatureC, double pressure, double waterMoles) {
    assertBrineEquilibrium(flash(electrolyteFluid(model, temperatureC, pressure), waterMoles, SALT_MOLES));
  }

  /** The water content of the gas is that of the salt-free fluid times the water fraction of the brine. */
  @Test
  void saltLowersWaterInGasByTheWaterActivity() {
    SystemInterface saltFree = flash(new SystemSrkCPAstatoil(356.65, 1.8), 30.0, 0.0);
    SystemInterface brine = flash(new SystemElectrolyteCPAMM(356.65, 1.8), 30.0, SALT_MOLES);

    double waterActivity = brine.getPhase("gas").getComponent("water").getx()
        / saltFree.getPhase("gas").getComponent("water").getx();
    assertEquals(brine.getPhase("aqueous").getComponent("water").getx(), waterActivity, 5.0e-3);
  }

  /** A second flash of the same fluid gives the same result. */
  @Test
  void repeatedFlashGivesTheSameBrine() {
    SystemInterface fluid = flash(new SystemElectrolyteCPAMM(356.65, 1.8), 30.0, SALT_MOLES);
    double aqueousFraction = fluid.getPhase("aqueous").getBeta();

    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);

    assertBrineEquilibrium(fluid);
    assertEquals(aqueousFraction, fluid.getPhase("aqueous").getBeta(), 1.0e-8);
  }

  /** Hot and dry gas evaporates all the water. No brine may be reported, since the model has no solid salt. */
  @Test
  void dryGasDoesNotGetAnArtificialBrine() {
    SystemInterface fluid = new SystemElectrolyteCPAMM(380.45, 1.79);
    fluid.addComponent("methane", 37.7);
    fluid.addComponent("CO2", 1.1);
    fluid.addComponent("nC10", 2.6);
    fluid.addComponent("water", 4.5);
    fluid.addComponent("Na+", 0.06);
    fluid.addComponent("Cl-", 0.06);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    new ThermodynamicOperations(fluid).TPflash();

    assertFalse(fluid.hasPhaseType(PhaseType.AQUEOUS));
    assertEquals(0.06, fluid.getComponent("Na+").getNumberOfmoles(), 1.0e-9);
  }
}
