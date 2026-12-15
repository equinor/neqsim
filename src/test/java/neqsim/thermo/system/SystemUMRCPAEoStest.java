package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class SystemUMRCPAEoStest extends neqsim.NeqSimTest {
  static neqsim.thermo.system.SystemInterface testSystem = null;
  static neqsim.thermo.ThermodynamicModelTest testModel = null;
  neqsim.thermo.ThermodynamicModelTest fugTest;

  /**
   * setUp.
   */
  @BeforeAll
  public static void setUp() {
    // testSystem = new neqsim.thermo.system.SystemUMRPRUMCEos(298.0, 10.0);
    // testSystem = new neqsim.thermo.system.SystemSrkCPA(400.0, 500.0);
    // testSystem = new neqsim.thermo.system.SystemSrkCPA(400.0, 500.0);
    testSystem = new neqsim.thermo.system.SystemUMRCPAEoS(800, 110);
    // testSystem = new neqsim.thermo.system.SystemSrkEos(298.0, 10.0);
    // testSystem.addComponent("nitrogen", 1);
    testSystem.addComponent("water", 1);
    // testSystem.addComponent("CO2", 0.01);
    // testSystem.addComponent("methane", 0.68);
    // testSystem.addComponent("ethane", 0.1);
    // testSystem.addComponent("n-heptane", 0.2);
    // testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    // testSystem.setMixingRule(1);
    testModel = new neqsim.thermo.ThermodynamicModelTest(testSystem);
    // testModel = new neqsim.thermo.ThermodynamicModelTest(testSystem);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testSystem.init(0);
    testOps.TPflash();
    testSystem.init(3);
    // testSystem.initProperties();
    // testSystem.i
  }

  /**
   * testFugasities.
   */
  // @Test
  public void testFugasities() {
    testSystem.init(0);
    testSystem.init(1);
    fugTest = new neqsim.thermo.ThermodynamicModelTest(testSystem);
    assertTrue(fugTest.checkFugacityCoefficients());

    double fucoef = testSystem.getComponent(0).getLogFugacityCoefficient();

    assertEquals(-0.002884922, fucoef, 1e-6);

    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();
    testSystem.initProperties();
    double molvol = testSystem.getMolarVolume();

    assertEquals(247.09909107115, molvol, 1e-2);
  }

  /**
   * testTPflash.
   */
  @Disabled
  @Test
  @DisplayName("test a TPflash of the fluid (should return two phases)")
  public void testTPflash() {
    assertEquals(2, testSystem.getNumberOfPhases());
  }

  /**
   * testFugacityCoefficients.
   */
  @Test
  @DisplayName("test the fugacity coefficients calculated")
  public void testFugacityCoefficients() {
    assertTrue(testModel.checkFugacityCoefficients());

    // logger.info("molar volume liquid is " + testSystem.((PhasePrEosvolcor)
    // phase).getFC());
  }

  /**
   * checkFugacityCoefficientsDP.
   */
  @Test
  @DisplayName("test derivative of fugacity coefficients with respect to pressure")
  public void checkFugacityCoefficientsDP() {
    // testSystem.init(0);
    // testSystem.init(3);
    assertTrue(testModel.checkFugacityCoefficientsDP());
  }

  /**
   * checkFugacityCoefficientsDT.
   */

  @Test
  @DisplayName("test derivative of fugacity coefficients with respect to temperature")
  public void checkFugacityCoefficientsDT() {
    assertTrue(testModel.checkFugacityCoefficientsDT());
  }

  /**
   * checkFugacityCoefficientsDn.
   */
  // @Test
  @DisplayName("test derivative of fugacity coefficients with respect to composition")
  public void checkFugacityCoefficientsDn() {
    assertTrue(testModel.checkFugacityCoefficientsDn());
  }

  /**
   * checkFugacityCoefficientsDn2.
   */
  // @Test
  @DisplayName("test derivative of fugacity coefficients with respect to composition (2nd method)")
  public void checkFugacityCoefficientsDn2() {
    assertTrue(testModel.checkFugacityCoefficientsDn2());
  }

  /**
   * checkPhaseEnvelope.
   *
   * @throws Exception
   */
  // @Test
  @DisplayName("calculate phase envelope using UMR")
  public void checkPhaseEnvelope() throws Exception {
    testSystem = new neqsim.thermo.system.SystemUMRPRUMCEos(298.0, 10.0);
    testSystem.addComponent("methane", 0.9);
    testSystem.addComponent("ethane", 0.1);
    testSystem.addComponent("propane", 0.1);
    testSystem.addComponent("i-butane", 0.1);
    testSystem.addComponent("n-butane", 0.1);
    testSystem.addComponent("n-pentane", 0.1);
    testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    testSystem.init(0);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    try {
      testOps.calcPTphaseEnvelope();
      // logger.info("Cricondenbar " + (testOps.get("cricondenbar")[0] - 273.15) + " "
      // + testOps.get("cricondenbar")[1]);
    } catch (Exception ex) {
      assertTrue(false);
      throw new Exception(ex);
    }
    assertEquals(testOps.get("cricondenbar")[1], 130.686140727503, 0.02);
  }
}
