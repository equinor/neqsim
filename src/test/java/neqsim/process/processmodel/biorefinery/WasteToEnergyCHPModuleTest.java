package neqsim.process.processmodel.biorefinery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reactor.AnaerobicDigester;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link WasteToEnergyCHPModule}.
 */
class WasteToEnergyCHPModuleTest {
  /** Lower heating value of methane in kWh/Nm3. */
  private static final double METHANE_LHV = 9.97;

  /**
   * Create a feed of wet organic waste. The digester only reads its mass flow, so water is enough.
   *
   * @param kgPerHour wet feed in kg/hr
   * @return solved feed stream
   */
  private static Stream createWetWaste(double kgPerHour) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.01325);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("wet waste", fluid);
    feed.setFlowRate(kgPerHour, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Run the module with food waste and default settings.
   *
   * @param kgPerHour wet feed in kg/hr
   * @return solved module
   */
  private static WasteToEnergyCHPModule runFoodWaste(double kgPerHour) {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP");
    module.setFeedStream(createWetWaste(kgPerHour));
    module.run();
    return module;
  }

  /** Power and gas flow follow from the methane that the digester itself reports per day. */
  @Test
  void powerAgreesWithMethaneFromDigester() {
    AnaerobicDigester digester = new AnaerobicDigester("digester", createWetWaste(10000.0));
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setDigesterTemperature(37.0, "C");
    digester.setFeedRate(10000.0, 0.25);
    digester.run();
    double methaneNm3PerHour = digester.getMethaneProductionNm3PerDay() / 24.0;

    WasteToEnergyCHPModule module = runFoodWaste(10000.0);
    Map<String, Object> results = module.getResults();
    assertEquals(methaneNm3PerHour, (Double) results.get("methaneFlow_Nm3_per_hr"), 1.0e-3 * methaneNm3PerHour);
    double fuel = methaneNm3PerHour * METHANE_LHV;
    assertEquals(fuel, module.getFuelInputKW(), 1.0e-3 * fuel);
    assertEquals(0.38 * fuel, module.getElectricalPowerKW(), 1.0e-3 * fuel);
    assertEquals(0.45 * fuel, module.getHeatOutputKW(), 1.0e-3 * fuel);
    assertEquals(3137.0, module.getElectricalPowerKW(), 5.0);
    assertEquals(8000.0 * 3.137, module.getAnnualElectricityMWh(), 40.0);
  }

  /** The reported CO2 is the CO2 in the exhaust stream, and carbon in the biogas is conserved. */
  @Test
  void reportedCO2AgreesWithExhaustStream() {
    WasteToEnergyCHPModule module = runFoodWaste(10000.0);
    StreamInterface exhaust = module.getExhaustGasStream();
    double exhaustCO2 = exhaust.getFlowRate("mole/hr") * exhaust.getFluid().getComponent("CO2").getz() * 44.01e-3;
    assertEquals(exhaustCO2, module.getCO2EmissionsKgPerHr(), 1.0e-3 * exhaustCO2);
    double biogasNm3PerHour = (Double) module.getResults().get("biogasFlow_Nm3_per_hr");
    assertEquals(biogasNm3PerHour / 22.414 * 44.01, module.getCO2EmissionsKgPerHr(), 1.0e-3 * exhaustCO2);
    assertEquals("biogenic", module.getResults().get("CO2emissionsOrigin"));
  }

  /** All outputs are proportional to the feed. */
  @Test
  void doubleFeedGivesDoubleOutput() {
    WasteToEnergyCHPModule single = runFoodWaste(1000.0);
    WasteToEnergyCHPModule twice = runFoodWaste(2000.0);
    assertEquals(2.0 * single.getElectricalPowerKW(), twice.getElectricalPowerKW(),
        1.0e-3 * twice.getElectricalPowerKW());
    assertEquals(2.0 * single.getCO2EmissionsKgPerHr(), twice.getCO2EmissionsKgPerHr(),
        1.0e-3 * twice.getCO2EmissionsKgPerHr());
  }

  /** A module without a feed stream gives an error. */
  @Test
  void missingFeedGivesError() {
    assertThrows(RuntimeException.class, () -> new WasteToEnergyCHPModule("CHP").run());
  }

  private Stream createWasteFeed() {
    SystemSrkEos fluid = new SystemSrkEos(273.15 + 35.0, 1.01325);
    fluid.addComponent("water", 80.0);
    fluid.addComponent("methane", 0.01);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("wasteFeed", fluid);
    feed.setFlowRate(8000.0, "kg/hr");
    feed.run();
    return feed;
  }

  @Test
  void testFoodWasteCHP() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-1");
    module.setFeedStream(createWasteFeed());
    module.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    module.setElectricalEfficiency(0.38);
    module.setThermalEfficiency(0.45);
    module.setDigesterTemperatureC(37.0);
    module.run();

    assertTrue(module.getElectricalPowerKW() >= 0.0, "Electrical power should be non-negative");
    assertTrue(module.getHeatOutputKW() >= 0.0, "Heat output should be non-negative");
    assertTrue(module.getTotalCHPefficiency() <= 1.0, "CHP efficiency should not exceed 1");
    assertNotNull(module.getExhaustGasStream(), "Exhaust stream should exist");
    assertNotNull(module.getDigestateStream(), "Digestate stream should exist");
  }

  @Test
  void testSewageSludgeCHP() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-2");
    module.setFeedStream(createWasteFeed());
    module.setSubstrateType(AnaerobicDigester.SubstrateType.SEWAGE_SLUDGE);
    module.setElectricalEfficiency(0.35);
    module.setThermalEfficiency(0.50);
    module.run();

    assertTrue(module.getTotalCHPefficiency() == 0.85, "Total efficiency should be 0.85");
    assertTrue(module.getCO2EmissionsKgPerHr() >= 0.0, "CO2 emissions should be non-negative");
  }

  @Test
  void testAnnualProduction() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-3");
    module.setFeedStream(createWasteFeed());
    module.setOperatingHoursPerYear(8000.0);
    module.run();

    assertTrue(module.getAnnualElectricityMWh() >= 0.0);
    assertTrue(module.getAnnualHeatMWh() >= 0.0);
    // Annual = power_kW * hours / 1000
    if (module.getElectricalPowerKW() > 0) {
      double expected = module.getElectricalPowerKW() * 8000.0 / 1000.0;
      assertTrue(Math.abs(module.getAnnualElectricityMWh() - expected) < 0.1);
    }
  }

  @Test
  void testResultsMap() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-4");
    module.setFeedStream(createWasteFeed());
    module.run();

    Map<String, Object> results = module.getResults();
    assertTrue(results.containsKey("electricalPower_kW"));
    assertTrue(results.containsKey("heatOutput_kW"));
    assertTrue(results.containsKey("CO2emissions_kg_per_hr"));
    assertTrue(results.containsKey("annualElectricity_MWh"));
    assertTrue(results.containsKey("annualHeat_MWh"));
    assertTrue(results.containsKey("totalCHPefficiency"));
  }

  @Test
  void testToJson() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-5");
    module.setFeedStream(createWasteFeed());
    module.run();

    String json = module.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Waste-to-Energy CHP"));
    assertTrue(json.contains("electricalPower_kW"));
  }

  @Test
  void testCustomRetentionTime() {
    WasteToEnergyCHPModule module = new WasteToEnergyCHPModule("CHP-6");
    module.setFeedStream(createWasteFeed());
    module.setHydraulicRetentionTimeDays(35.0);
    module.setSubstrateType(AnaerobicDigester.SubstrateType.MANURE);
    module.run();

    Map<String, Object> results = module.getResults();
    assertTrue(((Boolean) results.get("hasRun")));
    assertTrue(results.get("substrateType").equals("MANURE"));
  }
}
