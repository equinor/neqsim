package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reactor.digestion.ModelFidelity;
import neqsim.thermo.characterization.BioFeedstock;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests for {@link AnaerobicDigester}.
 */
class AnaerobicDigesterTest {

  @Test
  void testFoodWasteDigestion() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-1");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(10000.0, 0.25); // 10 t/hr at 25% TS
    digester.setVesselVolume(5000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    assertTrue(digester.getBiogasFlowRateNm3PerDay() > 0.0, "Biogas flow should be positive");
    assertTrue(digester.getMethaneProductionNm3PerDay() > 0.0, "Methane production should be positive");
    assertEquals(60.0, digester.getMethaneContentPercent(), 1e-6, "Default methane content should be 60%");
  }

  @Test
  void testSewageSludge() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-2");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.SEWAGE_SLUDGE);
    digester.setFeedRate(5000.0, 0.05); // 5 t/hr at 5% TS
    digester.setVesselVolume(3000.0);
    digester.setDigesterTemperature(35.0, "C");
    digester.run();

    assertTrue(digester.getBiogasFlowRateNm3PerDay() > 0.0);
    assertTrue(digester.getOrganicLoadingRate() > 0.0, "OLR should be positive");
    assertTrue(digester.getHydraulicRetentionTimeDays() > 0.0, "HRT should be positive");
  }

  @Test
  void testManureDigestion() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-3");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.MANURE);
    digester.setFeedRate(8000.0, 0.08);
    digester.setVesselVolume(4000.0);
    digester.setDigesterTemperature(38.0, "C");
    digester.run();

    // Manure has lower methane yield than food waste
    double manureCH4 = digester.getMethaneProductionNm3PerDay();

    AnaerobicDigester foodDigester = new AnaerobicDigester("AD-food");
    foodDigester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    foodDigester.setFeedRate(8000.0, 0.08);
    foodDigester.setVesselVolume(4000.0);
    foodDigester.setDigesterTemperature(38.0, "C");
    foodDigester.run();

    double foodCH4 = foodDigester.getMethaneProductionNm3PerDay();
    assertTrue(foodCH4 > manureCH4, "Food waste should produce more methane per unit feed than manure");
  }

  @Test
  void testThermophilicRegime() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-thermo");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(5000.0, 0.20);
    digester.setVesselVolume(2000.0);
    digester.setDigesterTemperature(55.0, "C");
    digester.run();

    assertEquals(AnaerobicDigester.TemperatureRegime.THERMOPHILIC, digester.getTemperatureRegime(),
        "55 C should be thermophilic");
    assertTrue(digester.getBiogasFlowRateNm3PerDay() > 0.0);
  }

  @Test
  void testMesophilicRegime() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-meso");
    digester.setDigesterTemperature(37.0, "C");
    assertEquals(AnaerobicDigester.TemperatureRegime.MESOPHILIC, digester.getTemperatureRegime(),
        "37 C should be mesophilic");
  }

  @Test
  void testCustomParameters() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-custom");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.CUSTOM);
    digester.setFeedRate(5000.0, 0.10);
    digester.setVesselVolume(3000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.setSpecificMethaneYield(0.40);
    digester.setVSDestruction(0.70);
    digester.setMethaneFraction(0.65);
    digester.run();

    assertEquals(65.0, digester.getMethaneContentPercent(), 1e-6);
    assertEquals(0.70, digester.getActualVsDestruction(), 1e-6);
    assertTrue(digester.getMethaneProductionNm3PerDay() > 0.0);
  }

  @Test
  void testBiogasAndDigestateStreams() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-streams");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.ENERGY_CROP);
    digester.setFeedRate(3000.0, 0.30);
    digester.setVesselVolume(2000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    assertNotNull(digester.getBiogasOutStream(), "Biogas stream should exist");
    assertNotNull(digester.getDigestateOutStream(), "Digestate stream should exist");

    // Biogas should contain methane and CO2
    assertTrue(digester.getBiogasOutStream().getThermoSystem().hasComponent("methane"));
    assertTrue(digester.getBiogasOutStream().getThermoSystem().hasComponent("CO2"));

    // Digestate should contain water
    assertTrue(digester.getDigestateOutStream().getThermoSystem().hasComponent("water"));
  }

  @Test
  void testOutletStreams() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-outlets");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(1000.0, 0.15);
    digester.setVesselVolume(500.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    assertEquals(2, digester.getOutletStreams().size(), "Should have 2 outlet streams");
  }

  @Test
  void testGetResults() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-results");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.CROP_RESIDUE);
    digester.setFeedRate(5000.0, 0.15);
    digester.setVesselVolume(3000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    Map<String, Object> results = digester.getResults();
    assertNotNull(results);
    assertTrue(results.containsKey("biogasFlowRate_Nm3PerDay"));
    assertTrue(results.containsKey("methaneProduction_Nm3PerDay"));
    assertTrue(results.containsKey("organicLoadingRate_kgVSperM3Day"));
    assertTrue(results.containsKey("hydraulicRetentionTime_days"));
    assertTrue(results.containsKey("vsDestruction"));
  }

  @Test
  void testToJson() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-json");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(2000.0, 0.20);
    digester.setVesselVolume(1000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    String json = digester.toJson();
    assertNotNull(json);
    assertTrue(json.contains("biogasFlowRate_Nm3PerDay"));
    assertTrue(json.contains("methaneProduction_Nm3PerDay"));
  }

  @Test
  void testToStringBeforeAndAfterRun() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-str");

    String beforeRun = digester.toString();
    assertTrue(beforeRun.contains("not yet run"));

    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(2000.0, 0.20);
    digester.setVesselVolume(1000.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.run();

    String afterRun = digester.toString();
    assertTrue(afterRun.contains("Biogas"));
    assertTrue(afterRun.contains("CH4"));
  }

  @Test
  void testAllSubstrateTypes() {
    AnaerobicDigester.SubstrateType[] types = AnaerobicDigester.SubstrateType.values();
    for (AnaerobicDigester.SubstrateType type : types) {
      AnaerobicDigester digester = new AnaerobicDigester("AD-" + type.name());
      digester.setSubstrateType(type);
      digester.setFeedRate(1000.0, 0.10);
      digester.setVesselVolume(500.0);
      digester.setDigesterTemperature(37.0, "C");
      digester.run();

      assertTrue(digester.getBiogasFlowRateNm3PerDay() > 0.0, "Biogas flow should be positive for " + type.name());
      assertTrue(digester.getMethaneProductionNm3PerDay() > 0.0,
          "CH4 production should be positive for " + type.name());
    }
  }

  @Test
  void testCharacterizedFeedstockAndFirstOrderModelExposeQualificationAndClosure() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-characterized");
    digester.setFeedstock(BioFeedstock.library("crop_residue"));
    digester.setFeedRate(1000.0, 0.50);
    digester.setVesselVolume(600.0);
    digester.setDigesterTemperature(37.0, "C");
    digester.setSaturateBiogasWithWater(false);
    digester.useFirstOrderHydrolysisModel();
    digester.run();

    assertNotNull(digester.getDigestionResult());
    assertEquals(ModelFidelity.ENGINEERING, digester.getDigestionResult().getFidelity());
    assertEquals(1.0, digester.getDigestionResult().getMassClosureFraction(), 1.0e-12);
    assertEquals(1.0, digester.getDigestionResult().getCarbonClosureFraction(), 1.0e-12);
    assertEquals(0.50, digester.getTotalSolidsFraction(), 1.0e-12);
    assertTrue(digester.getResults().containsKey("calculationWarnings"));
  }

  /** Biogas, digestate water and digestate solids add up to the wet feed, with dry and with wet biogas. */
  @Test
  void productsAddUpToFeed() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-balance");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.MANURE);
    digester.setFeedRate(5000.0, 0.08);
    digester.setVesselVolume(2500.0);
    digester.setDigesterTemperature(38.0, "C");
    for (boolean saturated : new boolean[] {true, false}) {
      digester.setSaturateBiogasWithWater(saturated);
      digester.run();
      double solids = digester.getDigestionResult().getDigestateSolidsKgPerDay() / 24.0;
      double water = digester.getDigestateOutStream().getFlowRate("kg/hr");
      double biogas = digester.getBiogasOutStream().getFlowRate("kg/hr");
      assertEquals(5000.0, biogas + water + solids, 5.0);
      assertTrue(water > 4600.0 && water < 4744.0);
    }
  }

  /** Check atmospheric water loading independently of the EOS and preserve dry-gas production. */
  @Test
  void saturatesBiogasAtDigesterTemperature() {
    AnaerobicDigester digester = new AnaerobicDigester("wet gas");
    digester.setSubstrateType(AnaerobicDigester.SubstrateType.FOOD_WASTE);
    digester.setFeedRate(5000.0, 0.20);
    digester.setVesselVolume(5000.0);
    // Water saturation pressures in Pa at 25, 37 and 55 C (CoolProp 8.1.0, IF97::Water, Region 4).
    for (double[] point : new double[][] {{25, 3169.7}, {37, 6281.8}, {55, 15761.4}}) {
      digester.setDigesterTemperature(point[0], "C");
      digester.setSaturateBiogasWithWater(false);
      digester.run();
      SystemInterface dry = digester.getBiogasOutStream().getFluid();
      assertFalse(dry.hasComponent("water"));
      digester.setSaturateBiogasWithWater(true);
      digester.run();
      SystemInterface wet = digester.getBiogasOutStream().getFluid();
      assertEquals(1, wet.getNumberOfPhases());
      assertTrue(wet.hasPhaseType("gas"));
      // Raoult's law is an ideal-gas check. Allow 3% relative for fugacity corrections at 1 atm.
      double expected = point[1] / 101325.0;
      assertEquals(expected, wet.getPhase("gas").getComponent("water").getx(), 0.03 * expected);
      for (String gas : new String[] {"methane", "CO2", "H2S"}) {
        assertEquals(dry.getComponent(gas).getNumberOfmoles(), wet.getComponent(gas).getNumberOfmoles(), 1e-9);
      }
    }
  }

  /**
   * Runs sewage sludge at 10 t/hr and 8 % solids, the case of the reported errors.
   *
   * @param temperatureC digester temperature in C
   * @param volumeM3 vessel volume in m3, or NaN for the default volume
   * @param firstOrder true for the first-order hydrolysis model
   * @return solved digester
   */
  private static AnaerobicDigester runSludge(double temperatureC, double volumeM3, boolean firstOrder) {
    AnaerobicDigester digester = new AnaerobicDigester("AD-sludge");
    digester.setFeedRate(10000.0, 0.08);
    digester.setDigesterTemperature(temperatureC, "C");
    if (!Double.isNaN(volumeM3)) {
      digester.setVesselVolume(volumeM3);
    }
    if (firstOrder) {
      digester.useFirstOrderHydrolysisModel();
    }
    digester.run();
    return digester;
  }

  /** A percentage, a negative value, zero, pure solids and NaN are refused, and the previous feed is kept. */
  @Test
  void refusesSolidsThatAreNotAFraction() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-solids");
    digester.setFeedRate(10000.0, 0.08);
    for (double solids : new double[] {8.0, 25.0, 1.0, 0.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> digester.setFeedRate(5000.0, solids));
    }
    assertEquals(0.08, digester.getTotalSolidsFraction());
    assertEquals(10000.0, digester.getFeedRateKgPerHr());
    String message = assertThrows(IllegalArgumentException.class, () -> digester.setFeedRate(5000.0, 8.0)).getMessage();
    assertTrue(message.contains("For 8.0 % give 0.08"), message);
  }

  /** The other fractions have the same check, because 55 for 55 % was changed to 1 without a message. */
  @Test
  void refusesPercentagesForOtherFractions() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-fractions");
    for (double value : new double[] {55.0, -0.1, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> digester.setVSDestruction(value));
      assertThrows(IllegalArgumentException.class, () -> digester.setVSTSRatio(value));
      assertThrows(IllegalArgumentException.class, () -> digester.setMethaneFraction(value));
    }
    digester.setVSDestruction(1.0);
    digester.setVSTSRatio(1.0);
    digester.setFeedRate(1000.0, 0.10);
    digester.run();
    assertEquals(1.0, digester.getActualVsDestruction(), 1.0e-12);
  }

  /** A feedstock without water is refused in the run, also when setFeedRate has not set the solids. */
  @Test
  void refusesFeedstockWithoutWater() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-dry");
    digester.setFeedRate(1000.0, 0.10);
    BioFeedstock dry = BioFeedstock.library("crop_residue");
    dry.setSolidsAnalysis(1.0, 0.85, 0.62, 0.06);
    digester.setFeedstock(dry);
    assertThrows(IllegalArgumentException.class, digester::run);
  }

  /** Temperatures without liquid water and unknown units are refused. Kelvin, Celsius and Fahrenheit agree. */
  @Test
  void refusesImpossibleTemperaturesAndUnknownUnits() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-temperature");
    for (double temperature : new double[] {-5.0, 0.0, 100.0, 311.15, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> digester.setDigesterTemperature(temperature, "C"));
    }
    assertThrows(IllegalArgumentException.class, () -> digester.setDigesterTemperature(38.0));
    assertThrows(IllegalArgumentException.class, () -> digester.setDigesterTemperature(38.0, "Celsius"));
    assertThrows(IllegalArgumentException.class, () -> digester.setDigesterTemperature(311.15, null));
    assertEquals(310.15, digester.getDigesterTemperature(), 1.0e-9);
    digester.setDigesterTemperature(100.4, "F");
    assertEquals(311.15, digester.getDigesterTemperature(), 1.0e-9);
    digester.setDigesterTemperature(311.15, "K");
    assertEquals(311.15, digester.getDigesterTemperature(), 1.0e-9);
  }

  /** The default model keeps its yield, says that temperature has no effect, and warns outside the heated range. */
  @Test
  void defaultModelReportsThatTemperatureHasNoEffect() {
    double expected = runSludge(38.0, Double.NaN, false).getBiogasFlowRateNm3PerDay();
    assertEquals(3716.1317, expected, 1.0e-3);
    for (double[] point : new double[][] {{5, 1}, {20, 1}, {30, 0}, {38, 0}, {55, 0}, {60, 0}, {65, 1}, {95, 1}}) {
      AnaerobicDigester digester = runSludge(point[0], Double.NaN, false);
      assertEquals(expected, digester.getBiogasFlowRateNm3PerDay(), 1.0e-9);
      assertTrue(digester.getCalculationWarnings().stream().anyMatch(w -> w.contains("do not change with")));
      assertEquals((int) point[1], digester.getOperatingWarnings().size(), "at " + point[0] + " C");
    }
    assertTrue(runSludge(95.0, Double.NaN, false).getOperatingWarnings().get(0).contains("not valid"));
    List<?> reported = (List<?>) runSludge(20.0, Double.NaN, false).getResults().get("calculationWarnings");
    assertTrue(reported.toString().contains("not corrected to 20.0 C"), reported.toString());
  }

  /** Measured conversion and yield are valid at the temperature where they were measured. */
  @Test
  void measuredYieldNeedsNoTemperatureCorrection() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-measured");
    digester.setFeedRate(10000.0, 0.08);
    digester.setDigesterTemperature(20.0, "C");
    digester.setVSDestruction(0.40);
    digester.run();
    assertEquals(1, digester.getOperatingWarnings().size());
    digester.setSpecificMethaneYield(0.30);
    digester.run();
    assertTrue(digester.getOperatingWarnings().isEmpty());
  }

  /** The first-order model responds to temperature, and says where its temperature factor is limited. */
  @Test
  void firstOrderModelRespondsToTemperature() {
    double cold = runSludge(20.0, 5000.0, true).getBiogasFlowRateNm3PerDay();
    AnaerobicDigester warm = runSludge(35.0, 5000.0, true);
    assertTrue(cold < 0.5 * warm.getBiogasFlowRateNm3PerDay());
    assertTrue(warm.getOperatingWarnings().isEmpty());
    assertFalse(warm.getCalculationWarnings().toString().contains("is limited to"));
    for (double limited : new double[] {10.0, 55.0}) {
      assertTrue(runSludge(limited, 5000.0, true).getCalculationWarnings().toString().contains("is limited to"));
    }
    assertEquals(1, runSludge(95.0, 5000.0, true).getOperatingWarnings().size());
  }

  /** The thirty-fold gap between the models comes from the default vessel of 10 m3, and the result says so. */
  @Test
  void shortRetentionTimeExplainsGapBetweenModels() {
    double prescribed = runSludge(38.0, Double.NaN, false).getBiogasFlowRateNm3PerDay();
    AnaerobicDigester defaultVolume = runSludge(38.0, Double.NaN, true);
    assertTrue(defaultVolume.getBiogasFlowRateNm3PerDay() < 0.02 * prescribed);
    assertTrue(defaultVolume.getOperatingWarnings().toString().contains("default vessel volume of 10.0 m3"));
    // With 21 days in 5000 m3, both models reach the maximum conversion of the substrate.
    assertEquals(prescribed, runSludge(38.0, 5000.0, true).getBiogasFlowRateNm3PerDay(), 1.0e-6 * prescribed);
    // A specified volume that is too small is a design error for both models.
    assertTrue(
        runSludge(38.0, 10.0, false).getOperatingWarnings().toString().contains("specified vessel volume of 10.0 m3"));
  }

  /** Dry digestion up to 40 % solids gives no warning. Drier feed gives one. */
  @Test
  void warnsAboutFeedWithTooLittleWater() {
    AnaerobicDigester digester = new AnaerobicDigester("AD-dry-digestion");
    assertTrue(digester.getCalculationWarnings().isEmpty());
    digester.setFeedRate(1000.0, 0.40);
    digester.run();
    assertTrue(digester.getOperatingWarnings().isEmpty());
    digester.setFeedRate(1000.0, 0.85);
    digester.run();
    assertTrue(digester.getOperatingWarnings().toString().contains("Total solids of 85 %"));
  }
}
