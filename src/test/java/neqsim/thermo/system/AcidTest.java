package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentSrkCPA;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class AcidTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(AcidTest.class);

  /** Logger object for class. */

  /**
   * testAcid.
   */
  @Test
  @DisplayName("test equilibrium of formic acid")
  public void testAcid() {
    neqsim.thermo.system.SystemSrkCPAstatoil testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil(298.0, 10.0);
    testSystem.addComponent("methane", 1.0, "kg/sec");
    testSystem.addComponent("formic acid", 25.0, "kg/sec");
    testSystem.addComponent("water", 100.0, "kg/sec");
    testSystem.setMixingRule(10);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();
  }

  /**
   * The vapour pressure of formic acid follows a DIPPR correlation. The acid has no usable CPA set in the database, so
   * SRK-CPA uses the SRK parameters without association sites.
   *
   * @throws Exception if the bubble point calculation fails
   */
  @Test
  @DisplayName("test bublepoint of formic acid")
  public void testtestBubpAcid() throws Exception {
    double t = 373.0;
    double vapp = Math.exp(50.323 + -5378.2 / t + -4.2030 * Math.log(t) + 3.4697e-6 * Math.pow(t, 2)) / 1e5;
    assertEquals(0.9857520491, vapp, 0.001);
    assertAcidFollowsSrk("formic acid", t, vapp);
  }

  /**
   * Acetic acid boils at 391.05 K and 1.01325 bara.
   *
   * @throws Exception if the bubble point calculation fails
   */
  @Test
  @DisplayName("test bublepoint of acetic acid")
  public void testtestBubpaceticacid() throws Exception {
    assertAcidFollowsSrk("acetic acid", 391.05, 1.01325);
  }

  /**
   * Checks the vapour pressure of a pure acid, and that no parameters of an association fit are used without its sites.
   *
   * @param name component name
   * @param temperature temperature in K
   * @param reference reference vapour pressure in bara
   * @throws Exception if the bubble point calculation fails
   */
  private static void assertAcidFollowsSrk(String name, double temperature, double reference) throws Exception {
    SystemInterface testSystem = new SystemSrkCPAstatoil(temperature, 1.3501325);
    testSystem.addComponent(name, 25.0, "kg/sec");
    testSystem.setMixingRule(10);
    new ThermodynamicOperations(testSystem).bubblePointPressureFlash(false);
    assertEquals(reference, testSystem.getPressure(), 0.08 * reference);

    ComponentSrkCPA acid = (ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(name);
    assertEquals(0, acid.getNumberOfAssociationSites());
    assertEquals(0.0, acid.getAssociationEnergy());
    assertEquals(0.0, acid.getAssociationVolume());
  }

  /**
   * testtestBubpAcid.
   */
  @Test
  @DisplayName("test bublepoint of water")
  public void testtestWater() {
    neqsim.thermo.system.SystemSrkCPAstatoil testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil(398.0, 1.01325);
    testSystem.addComponent("water", 25.0, "kg/sec");
    testSystem.setMixingRule(10);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    try {
      testOps.bubblePointTemperatureFlash();
    } catch (Exception e) {
      logger.error(e.getMessage());
    }

    String scheme = testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0).getAssociationScheme();
    double aCPA = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).geta();
    double bCPA = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getb();
    double boundvol = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getAssociationVolume();
    double assenergy = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0))
        .getAssociationEnergy();
    double m = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getAttractiveTerm().getm();
    assertEquals("4C", scheme);
    assertEquals(12277.0, aCPA);
    assertEquals(1.4515, bCPA);
    assertEquals(0.0692, boundvol);
    assertEquals(16655.0, assenergy);
    assertEquals(.6735900000000007, m, 0.00001);
  }

  /**
   * testtestBubpAcid.
   */
  @Test
  @DisplayName("test bublepoint of MEG")
  public void testtestMEG() {
    neqsim.thermo.system.SystemSrkCPAstatoil testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil(398.0, 1.01325);
    testSystem.addComponent("MEG", 25.0, "kg/sec");
    testSystem.setMixingRule(10);
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    try {
      testOps.bubblePointTemperatureFlash();
    } catch (Exception e) {
      logger.error(e.getMessage());
    }

    String scheme = testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0).getAssociationScheme();
    double aCPA = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).geta();
    double bCPA = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getb();
    double boundvol = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getAssociationVolume();
    double assenergy = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0))
        .getAssociationEnergy();
    double m = ((ComponentSrkCPA) testSystem.getPhase(PhaseType.AQUEOUS).getComponent(0)).getAttractiveTerm().getm();
    assertEquals("4C", scheme);
    assertEquals(108190.0, aCPA);
    assertEquals(5.14, bCPA);
    assertEquals(0.0141, boundvol);
    assertEquals(19752.0, assenergy);
    assertEquals(0.6744, m, 1.0e-12);
  }
}
