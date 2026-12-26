package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that the inhibitor search changes only the inhibitor, and that its dose gives the asked hydrate temperature.
 *
 * @author NeqSim
 * @version 1.0
 */
class HydrateInhibitorConcentrationFlashTest extends NeqSimTest {
  /** Water in the test gas in mol. */
  private static final double WATER_MOLES = 0.111;
  /** Methane in the test gas in mol. */
  private static final double METHANE_MOLES = 0.86;

  /**
   * Creates an invented wet gas with an inhibitor.
   *
   * @param inhibitor inhibitor name
   * @param dose amount of inhibitor in mol
   * @param pressure pressure in bara
   * @return fluid ready for hydrate calculations
   */
  private static SystemInterface wetGas(String inhibitor, double dose, double pressure) {
    SystemInterface fluid = new SystemSrkCPAstatoil(277.15, pressure);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("methane", METHANE_MOLES);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("i-butane", 0.01);
    fluid.addComponent("n-butane", 0.01);
    fluid.addComponent(inhibitor, dose);
    fluid.addComponent("water", WATER_MOLES);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    fluid.init(0);
    return fluid;
  }

  /**
   * Reads the overall amount of a component.
   *
   * @param fluid fluid to read
   * @param component component name
   * @return amount in mol
   */
  private static double moles(SystemInterface fluid, String component) {
    return fluid.getPhase(0).getComponent(component).getNumberOfmoles();
  }

  /**
   * The dose read from the fluid must give the target temperature in a new fluid, and the feed must be unchanged.
   *
   * @param inhibitor inhibitor name
   * @param targetCelsius asked hydrate temperature in degrees Celsius
   * @param pressure pressure in bara
   * @throws Exception if the independent hydrate calculation fails
   */
  @ParameterizedTest
  @CsvSource({"MEG, -10.0, 200.0", "methanol, 1.0, 200.0", "methanol, 1.0, 60.0", "methanol, -20.0, 100.0"})
  void doseGivesTargetTemperatureInNewFluid(String inhibitor, double targetCelsius, double pressure) throws Exception {
    SystemInterface fluid = wetGas(inhibitor, 0.0111, pressure);
    new ThermodynamicOperations(fluid).hydrateInhibitorConcentration(inhibitor, 273.15 + targetCelsius);

    assertEquals(METHANE_MOLES, moles(fluid, "methane"), 1e-8);
    assertEquals(WATER_MOLES, moles(fluid, "water"), 1e-8);

    SystemInterface newFluid = wetGas(inhibitor, moles(fluid, inhibitor), pressure);
    new ThermodynamicOperations(newFluid).hydrateFormationTemperature();
    assertEquals(targetCelsius, newFluid.getTemperature("C"), 0.05);
  }

  /** A target above the hydrate temperature of the uninhibited gas needs no inhibitor. */
  @Test
  void targetAboveUninhibitedTemperatureNeedsNoInhibitor() {
    SystemInterface fluid = wetGas("MEG", 0.0111, 60.0);
    new ThermodynamicOperations(fluid).hydrateInhibitorConcentration("MEG", 273.15 + 40.0);

    assertEquals(0.0, moles(fluid, "MEG"), 1e-12);
    assertEquals(METHANE_MOLES, moles(fluid, "methane"), 1e-8);
    assertTrue(Double.isFinite(fluid.getTemperature()));
    assertTrue(fluid.getTemperature("C") < 40.0);
  }

  /** The answer must not depend on the first guess or on the size of the feed. */
  @Test
  void doseDoesNotDependOnStartAmount() {
    double[] startAmounts = {0.0, 1.0e-6, 0.0111, 0.2};
    for (double startAmount : startAmounts) {
      SystemInterface fluid = wetGas("MEG", startAmount, 100.0);
      new ThermodynamicOperations(fluid).hydrateInhibitorConcentration("MEG", 273.15);
      assertEquals(0.03227, moles(fluid, "MEG"), 2.0e-5, "start amount " + startAmount);
      assertEquals(METHANE_MOLES, moles(fluid, "methane"), 1e-8);
    }
  }

  /** A target that no dose can reach must stop with an error and leave the fluid as it was. */
  @Test
  void unreachableTargetIsAnErrorAndKeepsTheFluid() {
    SystemInterface fluid = wetGas("MEG", 0.0111, 200.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);

    assertThrows(IllegalStateException.class, () -> operations.hydrateInhibitorConcentration("MEG", 100.0));

    assertEquals(0.0111, moles(fluid, "MEG"), 1e-10);
    assertEquals(METHANE_MOLES, moles(fluid, "methane"), 1e-8);
    assertEquals(277.15, fluid.getTemperature(), 1e-10);
  }

  /** Input that has no answer is refused before the fluid is changed. */
  @Test
  void invalidInputIsRefused() {
    ThermodynamicOperations operations = new ThermodynamicOperations(wetGas("MEG", 0.0111, 200.0));
    assertThrows(IllegalArgumentException.class, () -> operations.hydrateInhibitorConcentration("methanol", 270.0));
    assertThrows(IllegalArgumentException.class, () -> operations.hydrateInhibitorConcentration("MEG", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> operations.hydrateInhibitorConcentration("MEG", -10.0));

    SystemInterface dryGas = new SystemSrkCPAstatoil(277.15, 100.0);
    dryGas.addComponent("methane", 1.0);
    dryGas.addComponent("MEG", 0.01);
    dryGas.setMixingRule(10);
    assertThrows(IllegalArgumentException.class,
        () -> new ThermodynamicOperations(dryGas).hydrateInhibitorConcentration("MEG", 270.0));
  }

  /** Runs the example in docs/thermodynamicoperations/hydrate_flash_operations.md. */
  @Test
  void documentationExampleGivesConcentrationAndDose() {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 5.0, 100.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("water", 0.10);
    fluid.addComponent("MEG", 0.05);
    fluid.setMixingRule(10);
    fluid.setHydrateCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateInhibitorConcentration("MEG", 273.15 + 5.0);

    double weightFraction = fluid.getPhase("aqueous").getWtFrac("MEG");
    double kgMeg = fluid.getComponent("MEG").getNumberOfmoles() * fluid.getComponent("MEG").getMolarMass();
    double kgWater = fluid.getComponent("water").getNumberOfmoles() * fluid.getComponent("water").getMolarMass();

    assertEquals(273.15 + 5.0, fluid.getTemperature(), 2.0e-3);
    assertEquals(0.10, moles(fluid, "water"), 1e-9);
    // Nearly all MEG and water are in the water phase, so the two ways to express the amount must agree.
    assertEquals(weightFraction / (1.0 - weightFraction), kgMeg / kgWater, 0.02 * kgMeg / kgWater);
  }
}
