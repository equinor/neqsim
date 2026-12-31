package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for ProducedWaterFluidBuilder.
 *
 * @author Copilot
 */
class ProducedWaterFluidBuilderTest extends neqsim.NeqSimTest {

  /**
   * Test creating a system from TDS.
   */
  @Test
  void testCreateFromTDS() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromTDS(273.15 + 25.0, 1.0, 35000.0, 1.0);
    assertNotNull(system);
    assertTrue(system.getPhase(0).hasComponent("Na+"), "Should have Na+ component");
    assertTrue(system.getPhase(0).hasComponent("Cl-"), "Should have Cl- component");
    assertTrue(system.getPhase(0).hasComponent("water"), "Should have water component");
    // chemicalReactionInit adds H3O+, OH- etc., so component count > 3
    assertTrue(system.getPhase(0).getNumberOfComponents() >= 3,
        "Should have at least 3 components but had " + system.getPhase(0).getNumberOfComponents());
  }

  /**
   * Test creating seawater system.
   */
  @Test
  void testCreateFromTypeSeawater() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromType(273.15 + 25.0, 1.0, "seawater");
    assertNotNull(system);
    assertTrue(system.getPhase(0).hasComponent("Na+"), "Should have Na+");
    assertTrue(system.getPhase(0).hasComponent("Cl-"), "Should have Cl-");
    assertTrue(system.getPhase(0).hasComponent("Mg++"), "Should have Mg++");
    assertTrue(system.getPhase(0).hasComponent("Ca++"), "Should have Ca++");
  }

  /**
   * Test creating condensed water.
   */
  @Test
  void testCreateFromTypeCondensedWater() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromType(273.15 + 25.0, 1.0, "condensed_water");
    assertNotNull(system);
    assertTrue(system.getPhase(0).hasComponent("water"), "Should have water");
    // Even pure water gets H3O+ and OH- from chemicalReactionInit
    assertTrue(system.getPhase(0).getNumberOfComponents() >= 1, "Condensed water should have at least 1 component");
  }

  /**
   * Test creating formation water.
   */
  @Test
  void testCreateFromTypeFormationHigh() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromType(273.15 + 80.0, 150.0, "formation_high");
    assertNotNull(system);
    assertTrue(system.getPhase(0).hasComponent("Na+"));
    assertTrue(system.getPhase(0).hasComponent("Cl-"));
  }

  /**
   * Test that invalid water type throws exception.
   */
  @Test
  void testCreateFromTypeInvalid() {
    assertThrows(IllegalArgumentException.class, () -> {
      ProducedWaterFluidBuilder.createFromType(273.15, 1.0, "invalid_type");
    });
  }

  /**
   * Test creating from explicit ion concentrations.
   */
  @Test
  void testCreateFromIons() {
    Map<String, Double> ions = new LinkedHashMap<String, Double>();
    ions.put("Na+", 10770.0);
    ions.put("Cl-", 19350.0);
    ions.put("Mg++", 1290.0);

    SystemInterface system = ProducedWaterFluidBuilder.createFromIons(273.15 + 25.0, 1.0, ions);
    assertNotNull(system);
    assertTrue(system.getPhase(0).hasComponent("Na+"));
    assertTrue(system.getPhase(0).hasComponent("Cl-"));
    assertTrue(system.getPhase(0).hasComponent("Mg++"));
    assertTrue(system.getPhase(0).hasComponent("water"));
  }

  /**
   * Test adding gas components to a water system.
   */
  @Test
  void testAddGasToWater() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromTDS(273.15 + 25.0, 50.0, 35000.0, 0.9);

    Map<String, Double> gas = new LinkedHashMap<String, Double>();
    gas.put("methane", 0.85);
    gas.put("CO2", 0.10);
    gas.put("H2S", 0.05);

    ProducedWaterFluidBuilder.addGasToWater(system, gas, 0.1);
    assertTrue(system.getPhase(0).hasComponent("methane"), "Should have methane");
    assertTrue(system.getPhase(0).hasComponent("CO2"), "Should have CO2");
    assertTrue(system.getPhase(0).hasComponent("H2S"), "Should have H2S");
    new ThermodynamicOperations(system).TPflash();
    assertFalse(((SystemElectrolyteCPAstatoil) system).supportsStandardBrineInventory());
  }

  /**
   * Check both gas loadings on a fresh flash and after reuse of the equilibrated fluid.
   *
   * @param diluent ethane from the notebook, nitrogen or propane
   */
  @Tag("slow")
  @ParameterizedTest
  @ValueSource(strings = {"ethane", "nitrogen", "propane"})
  void conservesReactiveProducedWaterInventory(String diluent) {
    for (double ratio : new double[] {0.05, 1.0}) {
      SystemElectrolyteCPAstatoil system = gasOverBrine(ratio, diluent);
      double salt = system.getComponent("Na+").getNumberOfmoles();
      double water = system.getComponent("water").getNumberOfmoles();
      assertEquals(salt, system.getComponent("Cl-").getNumberOfmoles(), 1.0e-12);
      assertTrue(salt > 0.0);
      ThermodynamicOperations operations = new ThermodynamicOperations(system);
      operations.TPflash();
      assertBrineBalance(system, ratio, salt, water);
      double ph = system.getPhase("aqueous").getpH();
      operations.TPflash();
      assertBrineBalance(system, ratio, salt, water);
      assertEquals(ph, system.getPhase("aqueous").getpH(), 1.0e-5);
    }
  }

  /** The five-gas NaCl control isolates the propane effect from the divalent ions in the corrosion example. */
  @Test
  void fiveGasBrineKeepsSaltAndGasInventory() {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(333.15, 80.0);
    system.addComponent("nitrogen", 1.0);
    system.addComponent("CO2", 1.1);
    system.addComponent("methane", 88.3);
    system.addComponent("ethane", 5.0);
    system.addComponent("propane", 1.5);
    system.addComponent("water", 1.25, "kg/sec");
    system.addComponent("Na+", 0.025, "mol/sec");
    system.addComponent("Cl-", 0.025, "mol/sec");
    system.chemicalReactionInit();
    system.setMixingRule(10);
    system.setMultiPhaseCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    for (int i = 0; i < 2; i++) {
      ops.TPflash();
      assertEquals(2, system.getNumberOfPhases());
      for (String ion : new String[] {"Na+", "Cl-"}) {
        assertEquals(0.025, system.getPhase("aqueous").getComponent(ion).getNumberOfMolesInPhase(), 1e-9);
        assertEquals(0.0, system.getPhase("gas").getComponent(ion).getNumberOfMolesInPhase(), 1e-12);
      }
      assertEquals(1.0, total(system, "nitrogen"), 1e-8);
      assertEquals(88.3, total(system, "methane"), 1e-8);
      assertEquals(5.0, total(system, "ethane"), 1e-8);
      assertEquals(1.5, total(system, "propane"), 1e-8);
      assertEquals(1.1, total(system, "CO2") + total(system, "HCO3-") + total(system, "CO3--"), 1e-8);
      assertTrue(system.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 2e-6);
    }
  }

  /** A dissolved gas trace must not activate a two-phase inventory solve on duplicate aqueous seeds. */
  @Test
  void retainsSingleLiquidAtTraceGasLoading() {
    SystemElectrolyteCPAstatoil system = gasOverBrine(1.0e-5, "ethane");
    new ThermodynamicOperations(system).TPflash();
    assertFalse(system.supportsStandardBrineInventory());
    assertEquals(1, system.getNumberOfPhases());
  }

  /**
   * Reproduce the produced-water notebook feed using the original reaction basis.
   *
   * @param ratio gas moles per mole of brine
   * @param diluent gas accompanying methane and carbon dioxide
   * @return initialized brine with added gas
   */
  private static SystemElectrolyteCPAstatoil gasOverBrine(double ratio, String diluent) {
    SystemInterface system = ProducedWaterFluidBuilder.createFromTDS(343.15, 60.0, 100000.0, 1.0);
    Map<String, Double> gas = new LinkedHashMap<>();
    gas.put("methane", 0.87);
    gas.put("CO2", 0.035);
    gas.put(diluent, 0.095);
    return (SystemElectrolyteCPAstatoil) ProducedWaterFluidBuilder.addGasToWater(system, gas, ratio);
  }

  /**
   * Check the split against the feed, allowing for the trace amounts seeded by reaction initialization.
   *
   * @param system flashed brine
   * @param ratio gas amount in mol
   * @param salt initial NaCl amount in mol
   * @param water initial water amount in mol
   */
  private static void assertBrineBalance(SystemElectrolyteCPAstatoil system, double ratio, double salt, double water) {
    assertEquals(ChemicalReactionDataSource.STANDARD, system.getChemicalReactionDataSource());
    assertEquals(2, system.getNumberOfPhases());
    assertTrue(system.supportsStandardBrineInventory());
    PhaseInterface aqueous = system.getPhase("aqueous");
    PhaseInterface gas = system.getPhase("gas");
    for (String ion : new String[] {"Na+", "Cl-"}) {
      assertEquals(salt, aqueous.getComponent(ion).getNumberOfMolesInPhase(), 1.0e-10);
      assertEquals(0.0, gas.getComponent(ion).getNumberOfMolesInPhase(), 1.0e-12);
    }
    assertEquals(0.87 * ratio, total(system, "methane"), 1.0e-9);
    String diluent = system.hasComponent("ethane") ? "ethane"
        : (system.hasComponent("propane") ? "propane" : "nitrogen");
    assertEquals(0.095 * ratio, total(system, diluent), 1.0e-9);
    double bicarbonate = total(system, "HCO3-");
    double carbonate = total(system, "CO3--");
    double hydronium = total(system, "H3O+");
    double hydroxide = total(system, "OH-");
    assertEquals(0.035 * ratio, total(system, "CO2") + bicarbonate + carbonate, 1.0e-9);
    assertEquals(2.0 * water, 2.0 * total(system, "water") + bicarbonate + 3.0 * hydronium + hydroxide, 2.0e-9);
    assertEquals(water + 0.070 * ratio,
        total(system, "water") + 2.0 * total(system, "CO2") + 3.0 * (bicarbonate + carbonate) + hydronium + hydroxide,
        2.0e-9);
    assertEquals(0.0, hydronium - hydroxide - bicarbonate - 2.0 * carbonate, 1.0e-9);
    assertTrue(system.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 2.0e-6);
    for (String name : new String[] {"water", "CO2", "methane", diluent}) {
      ComponentInterface liquidComponent = aqueous.getComponent(name);
      ComponentInterface gasComponent = gas.getComponent(name);
      assertEquals(1.0, liquidComponent.getx() * liquidComponent.getFugacityCoefficient()
          / (gasComponent.getx() * gasComponent.getFugacityCoefficient()), 1.0e-5);
    }
  }

  /**
   * Sum a component across both phases.
   *
   * @param system gas and brine system
   * @param name component name
   * @return recovered amount in mol
   */
  private static double total(SystemInterface system, String name) {
    return system.getPhase(0).getComponent(name).getNumberOfMolesInPhase()
        + system.getPhase(1).getComponent(name).getNumberOfMolesInPhase();
  }

  /**
   * Test that the created system can be flashed successfully.
   */
  @Test
  void testFlashCreatedSystem() {
    SystemInterface system = ProducedWaterFluidBuilder.createFromTDS(273.15 + 25.0, 1.0, 35000.0, 1.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    ops.TPflash();
    system.initProperties();

    double density = system.getDensity("kg/m3");
    // Seawater density should be close to 1020-1030 kg/m3 at 25C, 1 bar
    assertTrue(density > 900.0, "Density should be > 900 kg/m3 but was " + density);
    assertTrue(density < 1200.0, "Density should be < 1200 kg/m3 but was " + density);
  }
}
