package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.simulation.SaturationPressure;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

class SystemUMRPRUMCEosNewTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(SystemUMRPRUMCEosNewTest.class);

  /** Logger object for class. */

  static neqsim.thermo.system.SystemInterface testSystem = null;
  static neqsim.thermo.ThermodynamicModelTest testModel = null;
  neqsim.thermo.ThermodynamicModelTest fugTest;

  /**
   * setUp.
   */
  @BeforeAll
  public static void setUp() {
    // testSystem = new neqsim.thermo.system.SystemUMRPRUMCEos(298.0, 10.0);
    testSystem = new neqsim.thermo.system.SystemUMRPRUMCEosNew(298.0, 10.0);
    // testSystem = new neqsim.thermo.system.SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("nitrogen", 0.7);
    // testSystem.addComponent("CO2", 0.01);
    // testSystem.addComponent("methane", 0.68);
    testSystem.addComponent("ethane", 0.3);
    // testSystem.addComponent("n-heptane", 0.2);
    // testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    // testSystem.setMixingRule(1);
    testSystem.setMixingRule(1);
    testModel = new neqsim.thermo.ThermodynamicModelTest(testSystem);
    // testModel = new neqsim.thermo.ThermodynamicModelTest(testSystem);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();
    testSystem.init(0);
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
   * testCompressibility.
   */
  @Disabled("No assertions")
  @Test
  @DisplayName("test compressibility of gas phase")
  public void testCompressibility() {
    // testSystem = new neqsim.thermo.system.SystemPr(298.0, 10.0);
    // testSystem = new SystemSrkEos(298.0, 10.0);
    // testSystem = new neqsim.thermo.system.SystemUMRPRUMCEos(298.0, 10.0);
    testSystem = new neqsim.thermo.system.SystemUMRPRUMCEosNew(298, 10);
    testSystem.addComponent("nitrogen", 0.7);
    // testSystem.addComponent("CO2", 0.01);
    // testSystem.addComponent("methane", 0.68);
    testSystem.addComponent("ethane", 0.3);
    // testSystem.addComponent("n-heptane", 0.2);
    // testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    testSystem.setMixingRule(1);
    testSystem.init(0);
    // testSystem.init(1);
    testSystem.init(3);
    logger.info("molar volume gas+oil is " + testSystem.getMolarVolume());
    logger.info("molar volume gas is " + testSystem.getPhase(0).getMolarVolume());
    logger.info("molar volume liquid is " + testSystem.getPhase(1).getMolarVolume());
    // ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    // testOps.TPflash();

    // testSystem.initProperties();
    // assertEquals(0.9711401538454589, testSystem.getPhase(0).getZ(), 0.001);
  }

  /**
   * testTPflash2.
   */
  @Disabled
  @Test
  @DisplayName("test a TPflash2")
  public void testTPflash2() {
    assertEquals(2, testSystem.getNumberOfPhases());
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
  @Test
  @DisplayName("test derivative of fugacity coefficients with respect to composition")
  public void checkFugacityCoefficientsDn() {
    assertTrue(testModel.checkFugacityCoefficientsDn());
  }

  /**
   * checkFugacityCoefficientsDn2.
   */
  @Test
  @DisplayName("test derivative of fugacity coefficients with respect to composition (2nd method)")
  public void checkFugacityCoefficientsDn2() {
    assertTrue(testModel.checkFugacityCoefficientsDn2());
  }

  /**
   * checkPhaseEnvelope.
   *
   * @throws Exception
   */
  @Test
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
      logger.info("Cricondenbar " + (testOps.get("cricondenbar")[0] - 273.15) + " " + testOps.get("cricondenbar")[1]);
    } catch (Exception ex) {
      assertTrue(false);
      throw new Exception(ex);
    }
    assertEquals(testOps.get("cricondenbar")[1], 130.7734122125336, 0.1);
  }

  /**
   * checkPhaseEnvelope2.
   *
   * @throws Exception
   */
  @Test
  @DisplayName("calculate phase envelope using UMR")
  public void checkPhaseEnvelope2() throws Exception {
    testSystem = new neqsim.thermo.system.SystemUMRPRUMCEos(298.0, 10.0);
    testSystem.addComponent("N2", 0.00675317857);
    testSystem.addComponent("CO2", .02833662296);
    testSystem.addComponent("methane", 0.8363194562);
    testSystem.addComponent("ethane", 0.06934307324);
    testSystem.addComponent("propane", 0.03645246567);
    testSystem.addComponent("i-butane", 0.0052133558);
    testSystem.addComponent("n-butane", 0.01013260919);
    testSystem.addComponent("i-pentane", 0.00227310164);
    testSystem.addComponent("n-pentane", 0.00224658464);
    testSystem.addComponent("2-m-C5", 0.00049491);
    testSystem.addComponent("3-m-C5", 0.00025783);
    testSystem.addComponent("n-hexane", 0.00065099);
    testSystem.addComponent("c-hexane", .00061676);
    testSystem.addComponent("n-heptane", 0.00038552);
    testSystem.addComponent("benzene", 0.00016852);
    testSystem.addComponent("n-octane", 0.00007629);
    testSystem.addComponent("c-C7", 0.0002401);
    testSystem.addComponent("toluene", 0.0000993);
    testSystem.addComponent("n-nonane", 0.00001943);
    testSystem.addComponent("c-C8", 0.00001848);
    testSystem.addComponent("m-Xylene", 0.00002216);
    testSystem.addComponent("nC10", 0.00000905);
    testSystem.addComponent("nC11", 0.000000001);
    testSystem.addComponent("nC12", 0.000000001);

    testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    testSystem.setMultiPhaseCheck(true);
    testSystem.init(0);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    try {
      testOps.calcPTphaseEnvelope();
      logger.info("Cricondenbar " + (testOps.get("cricondenbar")[0] - 273.15) + " " + testOps.get("cricondenbar")[1]);
    } catch (Exception ex) {
      assertTrue(false);
      throw new Exception(ex);
    }
    // The cricondenbar moved from -11.0995 C and 104.7533 bara when the naphthenes in this fluid
    // were given the UMR-PRU cyclic groups. Previously c-hexane used cCH2 while c-C7 and c-C8 were
    // assigned plain CH2, so two of the three rings were modelled as linear chains and drew on the
    // wrong row of the interaction matrix. Re-based again for the Equinor UMR-PRU parameter set
    // (n-heptane Mathias-Copeman alpha, ring CH and C interactions).
    // The cricondenbar is now a converged point of the curve instead of the highest traced point, which lay
    // 0.07 bar low and 1.7 K off along the flat maximum; a trace with 0.1 K steps gives 104.811 bara near -13.2 C.
    assertEquals((testOps.get("cricondenbar")[0] - 273.15), -13.206, 0.1);
    assertEquals(testOps.get("cricondenbar")[1], 104.8107, 0.002);

    testSystem.setTemperature(-13.206, "C");
    testSystem.setPressure(10);
    SaturationPressure satPresSim = new SaturationPressure(testSystem);
    satPresSim.run();
    assertEquals(104.8107, satPresSim.getThermoSystem().getPressure(), 0.02);
  }

  /**
   * testPseudoComptest.
   *
   * @throws Exception
   */
  @Test
  @DisplayName("test UMR with pseudo comp")
  public void testPseudoComptest() {
    NeqSimDataBase.setCreateTemporaryTables(true);
    SystemInterface testSystem = new SystemUMRPRUMCEos(273.15 + 15, 10.0);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testSystem.addComponent("methane", 80);
    testSystem.addTBPfraction("C7", .0010, 85.5 / 1000.0, 0.66533);
    testSystem.createDatabase(true);
    testSystem.setMixingRule("HV", "UNIFAC_UMRPRU");
    NeqSimDataBase.setCreateTemporaryTables(false);
    try {
      testOps.TPflash();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    testSystem.initPhysicalProperties("density");
    assertEquals(6.84959007, testSystem.getDensity("kg/m3"), 0.00001);
  }

  /**
   * Regression test pinning the identity (model name and attractive term number) of the three UMR-PRU variants. The
   * attractive term number selects the alpha correlation and, through
   * {@link neqsim.thermo.phase.PhaseGEUnifacUMRPRU#useMcInteractionParameters()}, the group interaction parameter
   * tables (<code>_umr</code> vs <code>_umrmc</code>). Pinning these values guards against accidental re-routing of the
   * validated variants.
   */
  @Test
  @DisplayName("UMR-PRU variant identity (model name and attractive term number)")
  public void checkVariantIdentity() {
    SystemInterface base = new SystemUMRPRUEos(298.0, 10.0);
    assertEquals("UMR-PRU-EoS", base.getModelName());

    SystemInterface mc = new SystemUMRPRUMCEos(298.0, 10.0);
    assertEquals("UMR-PRU-MC-EoS", mc.getModelName());

    SystemInterface mcNew = new SystemUMRPRUMCEosNew(298.0, 10.0);
    assertEquals("UMR-PRU-MC-EoS-New", mcNew.getModelName());

    base.addComponent("methane", 1.0);
    mc.addComponent("methane", 1.0);
    mcNew.addComponent("methane", 1.0);

    assertEquals(1, base.getPhase(0).getComponent(0).getAttractiveTermNumber());
    assertEquals(13, mc.getPhase(0).getComponent(0).getAttractiveTermNumber());
    assertEquals(19, mcNew.getPhase(0).getComponent(0).getAttractiveTermNumber());
  }
}
