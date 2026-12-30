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
import neqsim.thermo.util.SaltBalanceCheck;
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
    assertMaterialBalanceAndEqualFugacities(fluid);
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

  /**
   * Live oil with free brine. The flash used to stop with gas and two oils that had not converged. The second one was a
   * mixture of oil and water, all salt was gone, and the phases held up to 11 mol% too much or too little of a
   * component.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param hydrocarbonMoles methane, ethane, propane, n-heptane and n-decane in the feed, mol
   * @param waterMoles water in the feed, mol
   * @param cation cation of the chloride
   * @param saltMoles chloride salt in the feed, mol
   * @param methanolMoles methanol in the feed, mol
   */
  @ParameterizedTest
  @CsvSource({"335.0, 3.4, 574.0, 48.6, Ca++, 1.3, 0.0", "306.1, 58.2, 606.0, 22.9, Mg++, 0.6, 0.0",
      "294.2, 15.3, 1371.0, 44.3, Mg++, 0.9, 0.0", "291.1, 100.9, 673.0, 45.9, Mg++, 1.0, 9.0",
      "277.3, 9.4, 249.0, 38.8, Mg++, 1.1, 8.0", "273.9, 2.0, 319.0, 37.0, Mg++, 0.6, 0.0"})
  void liveOilKeepsItsBrine(double temperature, double pressure, double hydrocarbonMoles, double waterMoles,
      String cation, double saltMoles, double methanolMoles) {
    SystemInterface fluid = flashLiveOil(new SystemElectrolyteCPAMM(temperature, pressure), hydrocarbonMoles,
        waterMoles, cation, saltMoles, methanolMoles);

    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertEquals(saltMoles, fluid.getPhase("aqueous").getComponent(cation).getNumberOfMolesInPhase(), 1.0e-8);
    assertMaterialBalanceAndEqualFugacities(fluid);

    // Salt lowers the water activity, so the brine gives less water to the gas than fresh water does.
    SystemInterface saltFree = flashLiveOil(new SystemSrkCPAstatoil(temperature, pressure), hydrocarbonMoles,
        waterMoles, cation, 0.0, methanolMoles);
    double waterInGas = fluid.getPhase("gas").getComponent("water").getx();
    double waterInGasWithoutSalt = saltFree.getPhase("gas").getComponent("water").getx();
    assertTrue(waterInGas < waterInGasWithoutSalt && waterInGas > 0.5 * waterInGasWithoutSalt,
        waterInGas + " against " + waterInGasWithoutSalt);
  }

  /**
   * All water of this live oil evaporates. The gas and the oil must still hold the feed without the salt, and the phase
   * that never converged must not be returned as a second oil.
   */
  @Test
  void evaporatedWaterLeavesBalancedGasAndOil() {
    SystemInterface fluid = flashLiveOil(new SystemElectrolyteCPAMM(333.1, 1.5), 1488.0, 45.8, "Ca++", 1.3, 0.0);
    SystemInterface saltFree = flashLiveOil(new SystemSrkCPAstatoil(333.1, 1.5), 1488.0, 45.8, "Ca++", 0.0, 0.0);

    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(saltFree.getPhase("gas").getBeta(), fluid.getPhase("gas").getBeta(), 1.0e-6);
    for (String phase : new String[] {"gas", "oil"}) {
      for (String component : new String[] {"methane", "nC10", "water"}) {
        assertEquals(saltFree.getPhase(phase).getComponent(component).getx(),
            fluid.getPhase(phase).getComponent(component).getx(), 1.0e-6, component + " in " + phase);
      }
    }
    assertTrue(SaltBalanceCheck.find(fluid).orElseThrow().describe().startsWith("The salt (Ca++, Cl-"));
  }

  /**
   * Flashes gas, oil, water, a chloride salt and methanol.
   *
   * @param fluid empty fluid at the flash temperature and pressure
   * @param hydrocarbonMoles total amount of hydrocarbons, mol
   * @param waterMoles amount of water, mol
   * @param cation divalent cation of the chloride
   * @param saltMoles amount of salt, mol
   * @param methanolMoles amount of methanol, mol
   * @return the flashed fluid
   */
  private static SystemInterface flashLiveOil(SystemInterface fluid, double hydrocarbonMoles, double waterMoles,
      String cation, double saltMoles, double methanolMoles) {
    fluid.addComponent("methane", 0.70 * hydrocarbonMoles);
    fluid.addComponent("ethane", 0.07 * hydrocarbonMoles);
    fluid.addComponent("propane", 0.05 * hydrocarbonMoles);
    fluid.addComponent("n-heptane", 0.10 * hydrocarbonMoles);
    fluid.addComponent("nC10", 0.08 * hydrocarbonMoles);
    fluid.addComponent("water", waterMoles);
    if (saltMoles > 0.0) {
      fluid.addComponent(cation, saltMoles);
      fluid.addComponent("Cl-", 2.0 * saltMoles);
    }
    if (methanolMoles > 0.0) {
      fluid.addComponent("methanol", methanolMoles);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /**
   * Checks that the phases hold the feed and that the molecular components have the same fugacity in all phases.
   *
   * @param fluid flashed fluid
   */
  private static void assertMaterialBalanceAndEqualFugacities(SystemInterface fluid) {
    PhaseInterface reference = fluid.getPhase(0);
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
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
   * The stability trial gives a methane ratio of about 1e80 or 1e178 here. The phase fraction became NaN, and the flash
   * stopped with a NaN molar volume.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param methaneMoles methane in the feed, mol
   * @param waterMoles water in the feed, mol
   * @param cation cation of the chloride
   * @param saltMoles chloride salt in the feed, mol
   * @param chloridePerCation chloride ions for each cation
   * @param methanolMoles methanol in the feed, mol
   */
  @ParameterizedTest
  @CsvSource({
      "333.748683716288, 2.081001629419, 32.199968145785, 24.04755226919093, Ca++, 1.217668663607497, 2, 13.471061240519628",
      "293.505166714242, 3.141877708793, 265.491274450292, 28.19551968099191, Na+, 2.4065777620875037, 1, 10.966924475742463"})
  void extremeStabilityRatioDoesNotStopTheFlash(double temperature, double pressure, double methaneMoles,
      double waterMoles, String cation, double saltMoles, int chloridePerCation, double methanolMoles) {
    SystemInterface fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    fluid.addComponent("methane", methaneMoles);
    fluid.addComponent("water", waterMoles);
    fluid.addComponent(cation, saltMoles);
    fluid.addComponent("Cl-", chloridePerCation * saltMoles);
    fluid.addComponent("methanol", methanolMoles);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);

    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertEquals(saltMoles, fluid.getPhase("aqueous").getComponent(cation).getNumberOfMolesInPhase(), 1.0e-8);
    assertMaterialBalanceAndEqualFugacities(fluid);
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
