package neqsim.standards.gasquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for Standard_EN16726 - European H-gas quality corridor.
 *
 * @author ESOL
 */
class Standard_EN16726Test extends neqsim.NeqSimTest {
  static SystemInterface testSystem = null;
  static SystemInterface offSpecSystem = null;

  /**
   * Set up the test systems.
   *
   * @throws java.lang.Exception if setup fails
   */
  @BeforeAll
  static void setUpBeforeClass() {
    // On-spec natural gas
    testSystem = new SystemSrkEos(273.15 + 15.0, 1.01325);
    testSystem.addComponent("methane", 0.90);
    testSystem.addComponent("ethane", 0.05);
    testSystem.addComponent("propane", 0.02);
    testSystem.addComponent("nitrogen", 0.02);
    testSystem.addComponent("CO2", 0.01);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testOps.TPflash();

    // Off-spec gas with high CO2
    offSpecSystem = new SystemSrkEos(273.15 + 15.0, 1.01325);
    offSpecSystem.addComponent("methane", 0.80);
    offSpecSystem.addComponent("ethane", 0.02);
    offSpecSystem.addComponent("CO2", 0.15);
    offSpecSystem.addComponent("nitrogen", 0.03);
    offSpecSystem.setMixingRule("classic");
    testOps = new ThermodynamicOperations(offSpecSystem);
    testOps.TPflash();
  }

  /**
   * Test Wobbe index calculation for on-spec gas.
   */
  @Test
  void testCalculateOnSpec() {
    Standard_EN16726 standard = new Standard_EN16726(testSystem);
    standard.calculate();
    double wobbe = standard.getValue("SuperiorWobbeIndex");
    // Typical H-gas Wobbe: 46.44-54.72 MJ/m3
    assertTrue(wobbe > 40.0, "Wobbe should be > 40 MJ/m3 but was " + wobbe);
  }

  /**
   * Test isOnSpec for on-spec gas (transmission).
   */
  @Test
  void testIsOnSpec() {
    Standard_EN16726 standard = new Standard_EN16726(testSystem);
    standard.setNetworkType("transmission");
    standard.calculate();
    assertTrue(standard.isOnSpec(), "On-spec gas should pass EN 16726");
  }

  /**
   * Test isOnSpec for off-spec gas (high CO2).
   */
  @Test
  void testOffSpecHighCO2() {
    Standard_EN16726 standard = new Standard_EN16726(offSpecSystem);
    standard.calculate();
    assertFalse(standard.isOnSpec(), "High CO2 gas should fail EN 16726");
  }

  /**
   * Test units.
   */
  @Test
  void testUnits() {
    Standard_EN16726 standard = new Standard_EN16726(testSystem);
    assertEquals("MJ/m3", standard.getUnit("SuperiorWobbeIndex"));
  }

  /** Exercise named components and ISO aliases with nonzero oxygen and carbonyl sulfide. */
  @Test
  void resolvesAliasesAndComponentUnits() {
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addComponent("methane", 0.997999);
    gas.addComponent("oxygen", 0.002);
    gas.addComponent("COS", 0.000001);
    gas.setMixingRule("classic");
    new ThermodynamicOperations(gas).TPflash();
    Standard_EN16726 standard = new Standard_EN16726(gas);
    standard.calculate();
    assertEquals(standard.getValue("WI"), standard.getValue("SuperiorWobbeIndex"));
    assertEquals(standard.getValue("GCV"), standard.getValue("SuperiorCalorificValue"));
    assertEquals("MJ/m3", standard.getUnit("SuperiorCalorificValue"));
    assertEquals(standard.getValue("relativeDensity"), standard.getValue("RelativeDensity"));
    assertEquals("-", standard.getUnit("RelativeDensity"));
    assertEquals(0.2, standard.getValue("oxygen"), 1e-10);
    assertEquals("mol%", standard.getUnit("oxygen"));
    assertEquals(60.07 / 22.414, standard.getValue("COS"), 1e-10);
    assertEquals("mg/m3", standard.getUnit("COS"));
    assertEquals(standard.getValue("COS"), standard.getValue("totalSulfur"), 1e-10);
  }

  /** Typos must never produce a plausible Wobbe index or unit. */
  @Test
  void rejectsUnknownKeys() {
    Standard_EN16726 standard = new Standard_EN16726(testSystem);
    standard.calculate();
    assertThrows(IllegalArgumentException.class, () -> standard.getValue("WobbeIndx"));
    assertThrows(IllegalArgumentException.class, () -> standard.getValue("unknown", "MJ/m3"));
    assertThrows(IllegalArgumentException.class, () -> standard.getUnit("unknown"));
    assertThrows(IllegalArgumentException.class, () -> standard.getValue(null));
  }
}
