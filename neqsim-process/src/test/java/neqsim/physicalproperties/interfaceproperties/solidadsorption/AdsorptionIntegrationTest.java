package neqsim.physicalproperties.interfaceproperties.solidadsorption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Integration tests for adsorption and capillary condensation models.
 *
 * <p>
 * Tests realistic scenarios combining adsorption isotherms with capillary condensation for mesoporous materials.
 * </p>
 *
 * @author ESOL
 */
public class AdsorptionIntegrationTest {
  private static final Logger logger = LogManager.getLogger(AdsorptionIntegrationTest.class);

  /** Matching the fallback constants in a manual fit does not imply a database lookup. */
  @Test
  void manualFitHasNoLookupInformation() {
    SystemInterface gas = new SystemSrkEos(293.15, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    new ThermodynamicOperations(gas).TPflash();
    LangmuirAdsorption model = new LangmuirAdsorption(gas);
    model.setQmax(0, 5.0);
    model.setKLangmuir(0, 0.1);
    model.setHeatOfAdsorption(0, -20000.0);
    model.calcExtendedLangmuir(0);
    assertThrows(IllegalStateException.class, () -> model.usedGenericParameters(0));
  }

  /** Check each lookup rather than guessing provenance from numerical parameter values. */
  @Test
  void flagsMissingPairsAndResetsOnMaterialChange() {
    SystemInterface gas = new SystemSrkEos(293.15, 10.0);
    gas.addComponent("CO2", 0.01);
    gas.addComponent("methane", 0.95);
    gas.addComponent("ethane", 0.04);
    gas.setMixingRule("classic");
    new ThermodynamicOperations(gas).TPflash();
    gas.initPhysicalProperties();
    LangmuirAdsorption langmuir = new LangmuirAdsorption(gas);
    for (AdsorptionInterface model : new AdsorptionInterface[] {langmuir, new SipsAdsorption(gas),
        new FreundlichAdsorption(gas), new BETAdsorption(gas), new PotentialTheoryAdsorption(gas)}) {
      model.setSolidMaterial("Zeolite 4A");
      assertThrows(IllegalStateException.class, () -> model.usedGenericParameters(0));
      model.calcAdsorption(0);
      assertFalse(model.usedGenericParameters(0));
      assertFalse(model.usedGenericParameters(1));
      assertTrue(model.usedGenericParameters(2));
      assertThrows(IndexOutOfBoundsException.class, () -> model.usedGenericParameters(3));
      model.setSolidMaterial("Zeolite 13X");
      assertThrows(IllegalStateException.class, () -> model.usedGenericParameters(2));
      model.calcAdsorption(0);
      assertFalse(model.usedGenericParameters(2));
    }
    langmuir.setSolidMaterial("nonexistent material");
    langmuir.calcExtendedLangmuir(0);
    for (int i = 0; i < 3; i++) {
      assertTrue(langmuir.usedGenericParameters(i));
      assertEquals(5.0, langmuir.getQmax(i), 1e-12);
      assertEquals(0.1, langmuir.getKLangmuir(i), 1e-12);
      assertEquals(-20000.0, langmuir.getHeatOfAdsorption(i), 1e-12);
    }
    langmuir.setSolidMaterial("Zeolite 13X");
    langmuir.calcExtendedLangmuir(0);
    assertFalse(langmuir.usedGenericParameters(2));
  }

  /**
   * Test CO2 capture on activated carbon scenario.
   */
  @Test
  public void testCO2CaptureOnActivatedCarbon() {
    // Flue gas-like conditions: 50°C, 1.5 bar, 15% CO2, balance N2
    SystemInterface flueGas = new SystemSrkEos(323.15, 1.5);
    flueGas.addComponent("CO2", 0.15);
    flueGas.addComponent("nitrogen", 0.85);
    flueGas.setMixingRule("classic");
    flueGas.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(flueGas);
    try {
      ops.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    // Test with Langmuir model
    LangmuirAdsorption langmuir = new LangmuirAdsorption(flueGas);
    langmuir.setSolidMaterial("AC");

    // Set typical AC parameters for CO2 and N2
    langmuir.setQmax(0, 8.0); // CO2 - higher capacity
    langmuir.setKLangmuir(0, 2.5);
    langmuir.setQmax(1, 4.0); // N2 - lower capacity
    langmuir.setKLangmuir(1, 0.3);

    langmuir.calcExtendedLangmuir(0);

    double co2Loading = langmuir.getSurfaceExcess("CO2");
    double n2Loading = langmuir.getSurfaceExcess("nitrogen");
    double selectivity = langmuir.getSelectivity(0, 1, 0);

    logger.info("CO2 Capture on Activated Carbon:");
    logger.info("  CO2 loading: " + co2Loading + " mol/kg");
    logger.info("  N2 loading: " + n2Loading + " mol/kg");
    logger.info("  CO2/N2 selectivity: " + selectivity);

    assertTrue(co2Loading > n2Loading, "CO2 should adsorb more than N2");
    assertTrue(selectivity > 5.0, "CO2/N2 selectivity should be > 5 for AC");
  }

  /**
   * Test natural gas dehydration with silica gel.
   */
  @Test
  public void testNaturalGasDehydration() {
    // Natural gas at 30°C, 50 bar with water vapor
    SystemInterface natGas = new SystemSrkEos(303.15, 50.0);
    natGas.addComponent("methane", 0.95);
    natGas.addComponent("water", 0.0001); // Traces of water
    natGas.setMixingRule("classic");
    natGas.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(natGas);
    try {
      ops.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    // BET model for multilayer water adsorption on silica gel
    BETAdsorption bet = new BETAdsorption(natGas);
    bet.setSolidMaterial("Silica Gel");
    bet.setBetSurfaceArea(650.0);

    // Set BET parameters
    bet.setMonolayerCapacity(0, 0.1); // methane - low adsorption
    bet.setBETConstant(0, 50.0);
    bet.setMonolayerCapacity(1, 8.0); // water - high adsorption
    bet.setBETConstant(1, 200.0);

    bet.calcAdsorption(0);

    double waterLoading = bet.getSurfaceExcess(1);
    double nLayers = bet.getNumberOfLayers(1);

    logger.info("Natural Gas Dehydration on Silica Gel:");
    logger.info("  Water loading: " + waterLoading + " mol/kg");
    logger.info("  Number of water layers: " + nLayers);

    assertTrue(waterLoading > 0, "Water should adsorb on silica gel");
  }

  /**
   * Test nitrogen porosimetry at 77K.
   */
  @Test
  public void testNitrogenPorosimetry() {
    // N2 adsorption at boiling point for pore analysis
    SystemInterface n2System = new SystemSrkEos(77.0, 0.5);
    n2System.addComponent("nitrogen", 1.0);
    n2System.setMixingRule("classic");
    n2System.init(0);

    // BET adsorption component
    BETAdsorption bet = new BETAdsorption(n2System);
    bet.setMonolayerCapacity(0, 10.0);
    bet.setBETConstant(0, 100.0);
    bet.setSaturationPressure(0, 1.0); // N2 saturation at 77K ~ 1 bar
    bet.calcAdsorption(0);

    // Capillary condensation component
    CapillaryCondensationModel capillary = new CapillaryCondensationModel(n2System);
    capillary.setMeanPoreRadius(5.0);
    capillary.setPoreRadiusStdDev(2.0);
    capillary.setMinPoreRadius(1.0);
    capillary.setMaxPoreRadius(25.0);
    capillary.setTotalPoreVolume(0.5);
    capillary.calcCapillaryCondensation(0);

    double betAdsorption = bet.getSurfaceExcess(0);
    double condensate = capillary.getCondensateAmount(0);
    double kelvinRadius = capillary.getKelvinRadius(0);
    double totalUptake = betAdsorption + condensate;

    logger.info("N2 Porosimetry at 77K (P/P0 ~ 0.5):");
    logger.info("  BET adsorption: " + betAdsorption + " mol/kg");
    logger.info("  Capillary condensate: " + condensate + " mol/kg");
    logger.info("  Total uptake: " + totalUptake + " mol/kg");
    logger.info("  Kelvin radius: " + kelvinRadius + " nm");

    assertTrue(betAdsorption > 0, "BET adsorption should be positive");
    assertTrue(kelvinRadius > 0, "Kelvin radius should be positive");
  }

  /**
   * Test isotherm type conversion utility.
   */
  @Test
  public void testIsothermTypeConversion() {
    assertEquals(IsothermType.LANGMUIR, IsothermType.fromString("LANGMUIR"));
    assertEquals(IsothermType.BET, IsothermType.fromString("Brunauer-Emmett-Teller"));
    assertEquals(IsothermType.DRA, IsothermType.fromString("invalid")); // Default

    assertTrue(IsothermType.DRA.supportsMultiComponent());
    assertTrue(IsothermType.EXTENDED_LANGMUIR.supportsMultiComponent());
    assertTrue(!IsothermType.LANGMUIR.supportsMultiComponent());
    assertTrue(!IsothermType.BET.supportsMultiComponent());
  }

  /**
   * Test pressure swing adsorption cycle simulation.
   */
  @Test
  public void testPressureSwingCycle() {
    // High pressure adsorption step
    SystemInterface highP = new SystemSrkEos(298.15, 10.0);
    highP.addComponent("CO2", 0.5);
    highP.addComponent("methane", 0.5);
    highP.setMixingRule("classic");
    highP.init(0);

    ThermodynamicOperations ops1 = new ThermodynamicOperations(highP);
    try {
      ops1.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    LangmuirAdsorption highPAds = new LangmuirAdsorption(highP);
    highPAds.setQmax(0, 8.0);
    highPAds.setKLangmuir(0, 1.0);
    highPAds.setQmax(1, 4.0);
    highPAds.setKLangmuir(1, 0.2);
    highPAds.calcExtendedLangmuir(0);

    double highPCO2 = highPAds.getSurfaceExcess("CO2");
    double highPCH4 = highPAds.getSurfaceExcess("methane");

    // Low pressure desorption step
    SystemInterface lowP = new SystemSrkEos(298.15, 1.0);
    lowP.addComponent("CO2", 0.5);
    lowP.addComponent("methane", 0.5);
    lowP.setMixingRule("classic");
    lowP.init(0);

    ThermodynamicOperations ops2 = new ThermodynamicOperations(lowP);
    try {
      ops2.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    LangmuirAdsorption lowPAds = new LangmuirAdsorption(lowP);
    lowPAds.setQmax(0, 8.0);
    lowPAds.setKLangmuir(0, 1.0);
    lowPAds.setQmax(1, 4.0);
    lowPAds.setKLangmuir(1, 0.2);
    lowPAds.calcExtendedLangmuir(0);

    double lowPCO2 = lowPAds.getSurfaceExcess("CO2");
    double lowPCH4 = lowPAds.getSurfaceExcess("methane");

    double co2WorkingCapacity = highPCO2 - lowPCO2;
    double ch4WorkingCapacity = highPCH4 - lowPCH4;

    logger.info("PSA Cycle Simulation:");
    logger.info("  CO2 at 10 bar: " + highPCO2 + " mol/kg");
    logger.info("  CO2 at 1 bar: " + lowPCO2 + " mol/kg");
    logger.info("  CO2 working capacity: " + co2WorkingCapacity + " mol/kg");
    logger.info("  CH4 working capacity: " + ch4WorkingCapacity + " mol/kg");

    assertTrue(co2WorkingCapacity > 0, "CO2 working capacity should be positive");
    // Both should have positive working capacity demonstrating PSA principle
    assertTrue(ch4WorkingCapacity >= 0, "CH4 working capacity should be non-negative");
  }

  /**
   * Test comparison of different isotherm models.
   */
  @Test
  public void testIsothermModelComparison() {
    SystemInterface gas = new SystemSrkEos(298.15, 5.0);
    gas.addComponent("CO2", 1.0);
    gas.setMixingRule("classic");
    gas.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    try {
      ops.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    // Langmuir model
    LangmuirAdsorption langmuir = new LangmuirAdsorption(gas);
    langmuir.setQmax(0, 8.0);
    langmuir.setKLangmuir(0, 0.5);
    langmuir.calcAdsorption(0);
    double langmuirLoading = langmuir.getSurfaceExcess(0);

    // BET model
    BETAdsorption bet = new BETAdsorption(gas);
    bet.setMonolayerCapacity(0, 3.0);
    bet.setBETConstant(0, 50.0);
    bet.setSaturationPressure(0, 64.0); // CO2 saturation pressure at 298K
    bet.calcAdsorption(0);
    double betLoading = bet.getSurfaceExcess(0);

    logger.info("Isotherm Model Comparison at 5 bar CO2:");
    logger.info("  Langmuir: " + langmuirLoading + " mol/kg");
    logger.info("  BET: " + betLoading + " mol/kg");

    assertTrue(langmuirLoading > 0, "Langmuir loading should be positive");
    assertTrue(betLoading > 0, "BET loading should be positive");
  }

  /**
   * Test mesoporous silica (MCM-41) with capillary condensation.
   */
  @Test
  public void testMesoporousSilicaAdsorption() {
    // Toluene vapor at room temperature
    SystemInterface toluene = new SystemSrkEos(298.15, 0.02); // Low pressure
    toluene.addComponent("toluene", 1.0);
    toluene.setMixingRule("classic");
    toluene.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(toluene);
    try {
      ops.TPflash();
    } catch (Exception e) {
      // Handle exception
    }

    // BET for surface adsorption
    BETAdsorption bet = new BETAdsorption(toluene);
    bet.setMonolayerCapacity(0, 2.0);
    bet.setBETConstant(0, 100.0);
    bet.setSaturationPressure(0, 0.038); // Toluene Psat at 298K
    bet.calcAdsorption(0);

    // Capillary condensation in MCM-41 mesopores
    CapillaryCondensationModel capillary = new CapillaryCondensationModel(toluene);
    capillary.setMeanPoreRadius(2.5); // MCM-41 typical pore size
    capillary.setPoreRadiusStdDev(0.5);
    capillary.setMinPoreRadius(1.5);
    capillary.setMaxPoreRadius(4.0);
    capillary.setTotalPoreVolume(0.8);
    capillary.setPoreType(CapillaryCondensationModel.PoreType.CYLINDRICAL);
    capillary.calcCapillaryCondensation(0);

    double surfaceAdsorption = bet.getSurfaceExcess(0);
    double condensate = capillary.getCondensateAmount(0);
    double kelvinR = capillary.getKelvinRadius(0);

    logger.info("Toluene on MCM-41:");
    logger.info("  Surface adsorption: " + surfaceAdsorption + " mol/kg");
    logger.info("  Capillary condensate: " + condensate + " mol/kg");
    logger.info("  Kelvin radius: " + kelvinR + " nm");
    logger.info("  P/P0: " + (0.02 / 0.038));

    assertTrue(surfaceAdsorption >= 0, "Surface adsorption should be non-negative");
    assertTrue(kelvinR > 0, "Kelvin radius should be positive");
  }
}
