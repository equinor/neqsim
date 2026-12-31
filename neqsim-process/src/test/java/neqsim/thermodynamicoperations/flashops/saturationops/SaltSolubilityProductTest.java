package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.NeqSimTest;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Tests the solubility products of KCl, Na2SO4 and Na2SO4-10H2O in COMPSALT.
 *
 * <p>
 * The products come from PHREEQC's pitzer.dat. The measured solubilities were not used to make them, so they are an
 * independent check of the products together with the activity model.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SaltSolubilityProductTest extends NeqSimTest {
  /** Moles in one kilogram of water. */
  private static final double WATER_MOLES = 55.508;
  /** Pressure of the solubility calculations in bara, high enough to keep the brine liquid at 100 Celsius. */
  private static final double PRESSURE = 10.0;

  /**
   * Returns the cation of a tested salt.
   *
   * @param salt COMPSALT name
   * @return ion name
   */
  private static String cation(String salt) {
    return "KCl".equals(salt) ? "K+" : "Na+";
  }

  /**
   * Returns the anion of a tested salt.
   *
   * @param salt COMPSALT name
   * @return ion name
   */
  private static String anion(String salt) {
    return "KCl".equals(salt) ? "Cl-" : "SO4--";
  }

  /**
   * Adds water and one dissolved salt to an empty fluid.
   *
   * @param fluid empty CPA-MM or Pitzer fluid
   * @param salt COMPSALT name
   * @param molality dissolved salt in mol/kg water
   * @return the same fluid with its mixing rule set
   */
  private static SystemInterface brine(SystemInterface fluid, String salt, double molality) {
    fluid.addComponent("water", WATER_MOLES);
    fluid.addComponent(cation(salt), ("KCl".equals(salt) ? 1.0 : 2.0) * molality);
    fluid.addComponent(anion(salt), molality);
    if (fluid instanceof SystemPitzer) {
      fluid.setMixingRule("classic");
    } else {
      fluid.setMixingRule(10);
    }
    return fluid;
  }

  /**
   * Returns the dissolved salt in the brine.
   *
   * @param fluid flashed fluid
   * @param salt COMPSALT name
   * @return anhydrous salt in mol/kg water
   */
  private static double dissolved(SystemInterface fluid, String salt) {
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    return aqueous.getComponent(anion(salt)).getx()
        / (aqueous.getComponent("water").getx() * aqueous.getComponent("water").getMolarMass());
  }

  /**
   * Dissolves a salt in pure water until it is saturated.
   *
   * @param empty empty fluid at the temperature and pressure of the brine
   * @param salt COMPSALT name
   * @return solubility in mol anhydrous salt per kg water
   * @throws IsNaNException if the solubility is not a number
   */
  private static double solubility(SystemInterface empty, String salt) throws IsNaNException {
    SystemInterface fluid = brine(empty, salt, 1.0e-6);
    assertTrue(new ThermodynamicOperations(fluid).calcSaltSaturationWithDiagnostics(salt).isConverged());
    return dissolved(fluid, salt);
  }

  /**
   * The correlation follows the PHREEQC expression log10 K = A1 + A2 T + A3/T + A4 log10 T + A5/T2 + A6 T2 up to 200
   * Celsius. COMPSALT has no T2 term, so its coefficients are refitted and not copied.
   *
   * @param temperatureC temperature in Celsius
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 10.0, 25.0, 60.0, 100.0, 150.0, 200.0})
  void solubilityProductsFollowThePhreeqcExpressions(double temperatureC) {
    double t = temperatureC + 273.15;
    double logTen = Math.log(10.0);
    double sylvite = logTen * (-50.571 + 9.8815e-2 * t + 1.3135e4 / t - 1.3754e6 / (t * t) - 7.393e-5 * t * t);
    double thenardite = logTen * (57.185 + 8.6024e-2 * t - 30.8341 * Math.log10(t) - 7.6905e-5 * t * t);
    double mirabilite = logTen * (-301.9326 - 0.16232 * t + 141.078 * Math.log10(t));
    assertEquals(sylvite, logSolubilityProduct("KCl", t), 2.0e-3);
    assertEquals(thenardite, logSolubilityProduct("Na2SO4", t), 2.0e-3);
    assertEquals(mirabilite, logSolubilityProduct("Na2SO4-10H2O", t), 1.0e-6);
  }

  /**
   * Reads a solubility product at 1 atm.
   *
   * @param salt COMPSALT name
   * @param temperature temperature in Kelvin
   * @return natural logarithm of the solubility product
   */
  private static double logSolubilityProduct(String salt, double temperature) {
    return Math.log(new CalcSaltSatauration(new SystemPitzer(temperature, 1.01325), salt)
        .getSolubilityProduct(temperature, CalcSaltSatauration.PRESSURE_CORRECTION_REFERENCE_BARA));
  }

  /**
   * With Pitzer activities the solubility is right from 0 to 100 Celsius.
   *
   * @param salt COMPSALT name
   * @param temperatureC temperature in Celsius
   * @param measured measured solubility in mol anhydrous salt per kg water
   * @throws IsNaNException if the solubility is not a number
   */
  @ParameterizedTest
  @CsvSource({"KCl, 0.0, 3.776", "KCl, 20.0, 4.593", "KCl, 40.0, 5.406", "KCl, 60.0, 6.117", "KCl, 80.0, 6.841",
      "KCl, 100.0, 7.538", "Na2SO4, 40.0, 3.386", "Na2SO4, 60.0, 3.186", "Na2SO4, 80.0, 3.034", "Na2SO4, 100.0, 2.978",
      "Na2SO4-10H2O, 0.0, 0.321", "Na2SO4-10H2O, 20.0, 1.351"})
  void pitzerSolubilityAgreesWithMeasurements(String salt, double temperatureC, double measured) throws IsNaNException {
    double tolerance = "Na2SO4-10H2O".equals(salt) ? 0.07 : 0.05;
    assertEquals(measured, solubility(new SystemPitzer(temperatureC + 273.15, PRESSURE), salt), tolerance * measured);
  }

  /**
   * CPA-MM is less accurate, but no longer several times too high.
   *
   * @param salt COMPSALT name
   * @param temperatureC temperature in Celsius
   * @param measured measured solubility in mol anhydrous salt per kg water
   * @param tolerance accepted relative deviation
   * @throws IsNaNException if the solubility is not a number
   */
  @ParameterizedTest
  @CsvSource({"KCl, 0.0, 3.776, 0.05", "KCl, 60.0, 6.117, 0.05", "KCl, 80.0, 6.841, 0.08", "Na2SO4, 40.0, 3.386, 0.16",
      "Na2SO4, 60.0, 3.186, 0.05", "Na2SO4, 80.0, 3.034, 0.15", "Na2SO4-10H2O, 20.0, 1.351, 0.13"})
  void cpaMmSolubilityIsNearMeasurements(String salt, double temperatureC, double measured, double tolerance)
      throws IsNaNException {
    assertEquals(measured, solubility(new SystemElectrolyteCPAMM(temperatureC + 273.15, PRESSURE), salt),
        tolerance * measured);
  }

  /**
   * The solid with the lowest solubility is the stable one: decahydrate below 32.4 Celsius and thenardite above.
   *
   * @throws IsNaNException if a solubility is not a number
   */
  @Test
  void stableSodiumSulfateChangesNearTheMeasuredTransition() throws IsNaNException {
    assertTrue(solubility(new SystemPitzer(303.15, PRESSURE),
        "Na2SO4-10H2O") < solubility(new SystemPitzer(303.15, PRESSURE), "Na2SO4"));
    assertTrue(solubility(new SystemPitzer(308.15, PRESSURE),
        "Na2SO4-10H2O") > solubility(new SystemPitzer(308.15, PRESSURE), "Na2SO4"));
  }

  /** Decahydrate from a supersaturated brine takes ten water molecules with it and leaves the measured solubility. */
  @Test
  void decahydratePrecipitationRemovesItsWater() {
    SystemInterface fluid = brine(new SystemPitzer(293.15, PRESSURE), "Na2SO4-10H2O", 2.5);
    SaltPrecipitationResult solid = new ThermodynamicOperations(fluid).precipitateScale("Na2SO4-10H2O");
    double formed = solid.getPrecipitatedMoles();
    assertTrue(formed > 0.5);
    assertEquals(2.5 - formed, fluid.getComponent("SO4--").getNumberOfmoles(), 1.0e-9);
    assertEquals(5.0 - 2.0 * formed, fluid.getComponent("Na+").getNumberOfmoles(), 1.0e-9);
    assertEquals(WATER_MOLES - 10.0 * formed, fluid.getComponent("water").getNumberOfmoles(), 1.0e-8);
    assertEquals(1.351, dissolved(fluid, "Na2SO4-10H2O"), 0.07 * 1.351);
  }
}
