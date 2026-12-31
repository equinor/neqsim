package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;
import neqsim.util.exception.IsNaNException;

/**
 * Tests the solubility of salts in water with the CPA-MM electrolyte model.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ElectrolyteCPAMMSaltSaturationTest extends NeqSimTest {
  /** Moles in one kilogram of water. */
  private static final double WATER_MOLES = 55.508;

  /**
   * Creates a brine of one 1:1 salt in one kilogram of water.
   *
   * @param fluid empty fluid at the temperature and pressure of the brine
   * @param cation cation name
   * @param molality salt in mol/kg water
   * @return brine with the mixing rule set, not flashed
   */
  private static SystemInterface chlorideBrine(SystemInterface fluid, String cation, double molality) {
    fluid.addComponent("water", WATER_MOLES);
    fluid.addComponent(cation, molality);
    fluid.addComponent("Cl-", molality);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Dissolves a chloride in pure water until it is saturated.
   *
   * @param salt "NaCl" or "KCl"
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @return solubility in mol/kg water
   * @throws IsNaNException if the solubility is not a number
   */
  private static double solubility(String salt, double temperatureC, double pressure) throws IsNaNException {
    String cation = "NaCl".equals(salt) ? "Na+" : "K+";
    SystemInterface fluid = chlorideBrine(new SystemElectrolyteCPAMM(temperatureC + 273.15, pressure), cation, 1.0e-9);
    SaltSaturationResult result = new ThermodynamicOperations(fluid).calcSaltSaturationWithDiagnostics(salt);
    assertTrue(result.isConverged());
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    PhaseInterface brine = fluid.getPhase("aqueous");
    ComponentInterface water = brine.getComponent("water");
    return brine.getComponent(cation).getx() / (water.getx() * water.getMolarMass());
  }

  /**
   * The solubility agrees with measurements. Without the scale conversion the first three are 9 to 16 % too low.
   *
   * @param salt salt name
   * @param temperatureC temperature in Celsius
   * @param measured measured solubility in mol/kg water
   * @throws IsNaNException if the solubility is not a number
   */
  @ParameterizedTest
  @CsvSource({"NaCl, 25.0, 6.153", "NaCl, 60.0, 6.338", "KCl, 20.0, 4.593", "KCl, 40.0, 5.406"})
  void chlorideSolubilityAgreesWithMeasurements(String salt, double temperatureC, double measured)
      throws IsNaNException {
    assertEquals(measured, solubility(salt, temperatureC, 1.01325), 0.05 * measured);
  }

  /**
   * The solubility is continuous up to and above 100 Celsius, where the salt keeps the water liquid at 1 atm.
   *
   * @param salt salt name
   * @param temperatureC temperature in Celsius
   * @throws IsNaNException if the solubility is not a number
   */
  @ParameterizedTest
  @CsvSource({"NaCl, 80.0", "NaCl, 90.0", "NaCl, 95.0", "NaCl, 102.0", "KCl, 80.0", "KCl, 95.0"})
  void solubilityNearBoilingEqualsThatAtHigherPressure(String salt, double temperatureC) throws IsNaNException {
    double pressurized = solubility(salt, temperatureC, 10.0);
    assertEquals(pressurized, solubility(salt, temperatureC, 1.01325), 0.005 * pressurized);
  }

  /** Without a liquid the calculation stops, instead of giving a solubility from gas-phase coefficients. */
  @Test
  void evaporatedWaterGivesAnErrorInsteadOfASolubility() {
    assertThrows(IllegalStateException.class, () -> solubility("NaCl", 200.0, 1.01325));
  }

  /**
   * A concentrated brine below its boiling point is liquid, also without the multiphase check and when it is repeated.
   *
   * @param model "MM" or "Statoil"
   * @param temperatureC temperature in Celsius
   */
  @ParameterizedTest
  @CsvSource({"MM, 90.0", "MM, 100.0", "Statoil, 90.0", "Statoil, 95.0"})
  void concentratedBrineIsNotReturnedAsGas(String model, double temperatureC) {
    double temperature = temperatureC + 273.15;
    SystemInterface fluid = chlorideBrine("MM".equals(model) ? new SystemElectrolyteCPAMM(temperature, 1.01325)
        : new SystemElectrolyteCPAstatoil(temperature, 1.01325), "Na+", 6.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    for (int repeat = 0; repeat < 2; repeat++) {
      operations.TPflash();
      assertEquals(1, fluid.getNumberOfPhases());
      assertEquals(PhaseType.AQUEOUS, fluid.getPhase(0).getType());
      assertEquals(6.0, fluid.getPhase(0).getComponent("Na+").getNumberOfMolesInPhase(), 1.0e-8);
      assertEquals(WATER_MOLES, fluid.getPhase(0).getComponent("water").getNumberOfMolesInPhase(), 1.0e-7);
      assertTrue(fluid.getPhase(0).getDensity() > 1000.0);
    }
  }

  /** Far above the boiling point the brine is not reported as a stable liquid. */
  @Test
  void superheatedBrineIsNotForcedToLiquid() {
    SystemInterface fluid = chlorideBrine(new SystemElectrolyteCPAMM(473.15, 1.01325), "Na+", 1.0);
    new ThermodynamicOperations(fluid).TPflash();
    assertFalse(fluid.getNumberOfPhases() == 1 && fluid.hasPhaseType(PhaseType.AQUEOUS));
  }

  /**
   * The activity product of each mineral follows from the fugacities, with molal ions and pure water as references.
   *
   * @throws SQLException if the salt table cannot be read
   */
  @Test
  void activityProductsUseMolalIonsAndPureWater() throws SQLException {
    SystemInterface fluid = new SystemElectrolyteCPAMM(298.15, 10.0);
    fluid.addComponent("water", WATER_MOLES);
    fluid.addComponent("Na+", 2.0);
    fluid.addComponent("Cl-", 1.99);
    fluid.addComponent("Ca++", 0.01);
    fluid.addComponent("SO4--", 0.01);
    fluid.addComponent("Mg++", 0.015);
    fluid.addComponent("CO3--", 0.01);
    fluid.addComponent("OH-", 0.02);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1, 1);
    PhaseInterface phase = fluid.getPhase(1);

    double sulfate = ionActivity(phase, "SO4--");
    checkProduct(phase, "NaCl", ionActivity(phase, "Na+") * ionActivity(phase, "Cl-"));
    checkProduct(phase, "Na2SO4", Math.pow(ionActivity(phase, "Na+"), 2) * sulfate);
    checkProduct(phase, "CaSO4_G", ionActivity(phase, "Ca++") * sulfate * Math.pow(waterActivity(phase), 2));
    checkProduct(phase, "hydromagnesite (3MgCO3-Mg(OH)2-3H2O)",
        Math.pow(ionActivity(phase, "Mg++"), 4) * Math.pow(ionActivity(phase, "CO3--"), 3)
            * Math.pow(ionActivity(phase, "OH-"), 2) * Math.pow(waterActivity(phase), 3));
  }

  /**
   * Calculates an ion activity on the molality scale directly from fugacity coefficients.
   *
   * @param phase aqueous phase
   * @param name ion name
   * @return activity relative to an ideal solution of 1 mol/kg
   */
  private static double ionActivity(PhaseInterface phase, String name) {
    ComponentInterface ion = phase.getComponent(name);
    ComponentInterface water = phase.getComponent("water");
    double logReference = phase.getLogInfiniteDiluteFugacity(ion.getComponentNumber(), water.getComponentNumber());
    return ion.getx() * Math.exp(ion.getLogFugacityCoefficient() - logReference) / water.getMolarMass();
  }

  /**
   * Calculates the water activity directly from fugacity coefficients.
   *
   * @param phase aqueous phase
   * @return activity relative to pure liquid water
   */
  private static double waterActivity(PhaseInterface phase) {
    ComponentInterface water = phase.getComponent("water");
    return water.getx()
        * Math.exp(water.getLogFugacityCoefficient() - phase.getLogPureComponentFugacity(water.getComponentNumber()));
  }

  /**
   * Compares the saturation ratio of a mineral with an independent activity product.
   *
   * @param phase aqueous phase
   * @param name mineral name in COMPSALT
   * @param product expected ion activity product
   * @throws SQLException if the salt table cannot be read
   */
  private static void checkProduct(PhaseInterface phase, String name, double product) throws SQLException {
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database.getResultSet("SELECT * FROM COMPSALT WHERE SaltName='" + name + "'")) {
      assertTrue(row.next(), name);
      ScaleSaltEquilibrium salt = new ScaleSaltEquilibrium(row);
      double solubilityProduct = salt.solubilityProduct(phase);
      assertEquals(Math.log(product / solubilityProduct), Math.log(salt.saturationRatio(phase, solubilityProduct)),
          1.0e-10, name);
    }
  }
}
