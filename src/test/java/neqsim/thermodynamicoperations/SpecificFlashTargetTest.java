package neqsim.thermodynamicoperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests flash targets per mole, per kg and per 1000 kg on fluids that have never been initialised.
 *
 * <p>
 * The mole fractions of a new fluid are zero until the first {@code init(0)}. The mass was once taken from them, so
 * every target per kg became zero (EvenSol/NeqSim-Colab#830).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SpecificFlashTargetTest {
  /** Temperature of the reference state in K. It gives gas and liquid at the reference pressure. */
  private static final double TEMPERATURE = 243.15;

  /** Pressure of the reference state in bara. */
  private static final double PRESSURE = 20.0;

  /**
   * Creates the gas of the issue without initialising it. The amount is not one mole, so that a total can not be
   * mistaken for a value per mole.
   *
   * @param model SRK, PR or CPA
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return new fluid
   */
  private static SystemInterface newGas(String model, double temperature, double pressure) {
    SystemInterface fluid = "PR".equals(model) ? new SystemPrEos(temperature, pressure)
        : "CPA".equals(model) ? new SystemSrkCPAstatoil(temperature, pressure)
            : new SystemSrkEos(temperature, pressure);
    fluid.addComponent("methane", 7.5);
    fluid.addComponent("ethane", 1.0);
    fluid.addComponent("propane", 0.8);
    fluid.addComponent("n-butane", 0.7);
    fluid.setMixingRule("CPA".equals(model) ? 10 : 2);
    return fluid;
  }

  /**
   * Solves a fluid at the reference temperature and pressure.
   *
   * @param fluid new fluid
   * @return the same fluid, solved and with all properties
   */
  private static SystemInterface solved(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /**
   * Checks that a flash returned to the reference state.
   *
   * @param fluid flashed fluid
   */
  private static void assertReferenceState(SystemInterface fluid) {
    fluid.init(3);
    assertEquals(TEMPERATURE, fluid.getTemperature(), 1.0e-2);
    assertEquals(PRESSURE, fluid.getPressure(), 1.0e-2);
  }

  /**
   * PH and PS flashes of a new fluid reach the target for every unit and three equations of state.
   *
   * @param model SRK, PR or CPA
   * @param enthalpyUnit unit of the enthalpy target
   * @param entropyUnit unit of the entropy target
   */
  @ParameterizedTest
  @CsvSource({"SRK,J,J/K", "SRK,J/mol,J/molK", "SRK,J/kg,J/kgK", "SRK,kJ/kg,kJ/kgK", "PR,J/kg,J/kgK", "PR,kJ/kg,kJ/kgK",
      "CPA,J/kg,J/kgK", "CPA,kJ/kg,kJ/kgK"})
  void pressureFlashesOfNewFluidReachTarget(String model, String enthalpyUnit, String entropyUnit) {
    SystemInterface reference = solved(newGas(model, TEMPERATURE, PRESSURE));
    assertEquals(2, reference.getNumberOfPhases());

    SystemInterface fluid = newGas(model, 283.15, PRESSURE);
    new ThermodynamicOperations(fluid).PHflash(reference.getEnthalpy(enthalpyUnit), enthalpyUnit);
    assertReferenceState(fluid);

    fluid = newGas(model, 283.15, PRESSURE);
    new ThermodynamicOperations(fluid).PSflash(reference.getEntropy(entropyUnit), entropyUnit);
    assertReferenceState(fluid);
  }

  /**
   * The targets in the issue give the temperatures in the issue.
   */
  @Test
  void issueCasesGiveRightTemperature() {
    SystemInterface fluid = newGas("SRK", 283.15, PRESSURE);
    new ThermodynamicOperations(fluid).PHflash(-203243.8, "J/kg");
    assertEquals(-30.0, fluid.getTemperature("C"), 0.01);

    fluid = newGas("SRK", 283.15, PRESSURE);
    new ThermodynamicOperations(fluid).PHflash(19.784, "kJ/kg");
    assertEquals(25.0, fluid.getTemperature("C"), 0.01);

    fluid = newGas("SRK", 283.15, PRESSURE);
    new ThermodynamicOperations(fluid).PSflash(-1767.1, "J/kgK");
    assertEquals(-43.94, fluid.getTemperature("C"), 0.01);
  }

  /**
   * The other flashes with an energy or entropy target reach it from a new fluid.
   *
   * @param perKilo false for J/kg, true for kJ/kg
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void otherFlashesOfNewFluidReachTarget(boolean perKilo) {
    String energy = perKilo ? "kJ/kg" : "J/kg";
    String entropy = perKilo ? "kJ/kgK" : "J/kgK";
    SystemInterface reference = solved(newGas("SRK", TEMPERATURE, PRESSURE));
    double volume = reference.getVolume("m3");

    SystemInterface fluid = newGas("SRK", 263.15, PRESSURE);
    new ThermodynamicOperations(fluid).PUflash(reference.getInternalEnergy(energy), energy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", TEMPERATURE, 15.0);
    new ThermodynamicOperations(fluid).THflash(reference.getEnthalpy(energy), energy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", TEMPERATURE, 15.0);
    new ThermodynamicOperations(fluid).TUflash(reference.getInternalEnergy(energy), energy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", TEMPERATURE, 15.0);
    new ThermodynamicOperations(fluid).TSflash(reference.getEntropy(entropy), entropy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", 263.15, 15.0);
    new ThermodynamicOperations(fluid).VUflash(volume, reference.getInternalEnergy(energy), "m3", energy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", 263.15, 15.0);
    new ThermodynamicOperations(fluid).VHflash(volume, reference.getEnthalpy(energy), "m3", energy);
    assertReferenceState(fluid);

    fluid = newGas("SRK", 263.15, 15.0);
    new ThermodynamicOperations(fluid).VSflash(volume, reference.getEntropy(entropy), "m3", entropy);
    assertReferenceState(fluid);
  }

  /**
   * A component that is added to a solved fluid counts in the mass, although the mole fractions are still the old ones.
   */
  @Test
  void addedComponentCountsInMass() {
    SystemInterface reference = newGas("SRK", TEMPERATURE, PRESSURE);
    reference.addComponent("n-butane", 5.0);
    solved(reference);

    SystemInterface fluid = solved(newGas("SRK", 283.15, PRESSURE));
    fluid.addComponent("n-butane", 5.0);
    new ThermodynamicOperations(fluid).PHflash(reference.getEnthalpy("J/kg"), "J/kg");
    assertReferenceState(fluid);
    assertEquals(reference.getEnthalpy("J/kg"), fluid.getEnthalpy("J/kg"), 1.0);
  }

  /**
   * A unit that is not known is refused. It was read as a total in J or J/K.
   */
  @Test
  void unknownUnitIsRefused() {
    ThermodynamicOperations operations = new ThermodynamicOperations(newGas("SRK", TEMPERATURE, PRESSURE));
    IllegalArgumentException energy = assertThrows(IllegalArgumentException.class,
        () -> operations.PHflash(-4.6, "kJ/mol"));
    assertTrue(energy.getMessage().contains("kJ/mol"));
    assertThrows(IllegalArgumentException.class, () -> operations.PSflash(-0.04, "kJ/molK"));
    assertThrows(IllegalArgumentException.class, () -> operations.VUflash(1.0, 1.0, "m3", "BTU/lb"));
  }

  /**
   * A target per mole or per kg has no meaning for an empty fluid.
   *
   * @param unit unit of the target
   */
  @ParameterizedTest
  @ValueSource(strings = {"J/mol", "J/kg", "kJ/kg"})
  void emptyFluidIsRefused(String unit) {
    SystemInterface empty = solved(newGas("SRK", TEMPERATURE, PRESSURE));
    empty.setEmptyFluid();
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        () -> new ThermodynamicOperations(empty).PHflash(1000.0, unit));
    assertTrue(failure.getMessage().contains("not empty"));
  }
}
