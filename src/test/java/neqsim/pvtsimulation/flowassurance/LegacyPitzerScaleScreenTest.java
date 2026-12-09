package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.pvtsimulation.flowassurance.MultiMineralScaleEquilibrium.ActivityModel;
import neqsim.pvtsimulation.flowassurance.MultiMineralScaleEquilibrium.MineralResult;

/** Reproduces the legacy binary activity override on the two reported Zhetybai waters (issue #5359). */
class LegacyPitzerScaleScreenTest {
  /**
   * Trukhin et al. (2025), Table 1, DOI 10.31857/S0869769825030146, report the analytical water compositions. The
   * saturation indices are regression values at the assumed screening state of 60 C, 50 bara and pH 7. The paper does
   * not report them. Concentrations mix on an additive-volume basis. We represent the reported Na + K as Na and use 1
   * kg solvent/L for the analytical estimate of the override ionic strength.
   */
  @ParameterizedTest(name = "formation fraction {0}")
  @CsvSource({"1.0, -4.43283446, -5.35719937, -9.87208590, -11.05701797, -9.59644579, -10.67931103",
      "0.5, -1.18507177, -0.42998023, -3.91602878, -3.32733974, -3.59006000, -2.94724201",
      "0.0, -0.15975862, -0.14897691, -0.33856286, -0.38381431, -0.09189602, -0.11579868"})
  void binaryOverrideChangesOnlyActivityProducts(double formationFraction, double predictorCalcite,
      double predictorAnhydrite, double calcite, double anhydrite, double halfStrengthCalcite,
      double halfStrengthAnhydrite) {
    double na = mix(53000, 3600, formationFraction);
    double ca = mix(11500, 350, formationFraction);
    double mg = mix(4500, 750, formationFraction);
    double cl = mix(115400, 6000, formationFraction);
    double so4 = mix(5, 3100, formationFraction);
    double hco3 = mix(20, 220, formationFraction);
    double tds = mix(184000, 14000, formationFraction);
    double ionicStrength = 0.5
        * (na / 22989.77 + 4 * ca / 40078 + 4 * mg / 24305 + cl / 35453 + 4 * so4 / 96060 + hco3 / 61017);
    ScalePredictionCalculator predictor = new ScalePredictionCalculator();
    predictor.setPH(7.0);
    predictor.setCO2PartialPressure(0.0);
    predictor.setTemperatureCelsius(60.0);
    predictor.setPressureBara(50.0);
    predictor.setSodiumConcentration(na);
    predictor.setCalciumConcentration(ca);
    predictor.setMagnesiumConcentration(mg);
    predictor.setSulphateConcentration(so4);
    predictor.setBicarbonateConcentration(hco3);
    predictor.setTotalDissolvedSolids(tds);
    predictor.calculate();
    assertEquals(predictorCalcite, predictor.getCaCO3SaturationIndex(), 1e-7);
    assertEquals(predictorAnhydrite, predictor.getCaSO4SaturationIndex(), 1e-7);
    double freeCa = predictor.getFreeCalciumMolPerL();
    double freeSo4 = predictor.getFreeSulphateMolPerL();
    double freeCo3 = predictor.getFreeCarbonateMolPerL();

    MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(predictor)
        .setActivityModel(ActivityModel.PITZER_BINARY);
    eq.setPitzerIonicStrengthMolal(ionicStrength).solve();
    assertMineral(eq, "CaCO3", calcite, freeCa * freeCo3, predictor.getKspCalcite());
    assertMineral(eq, "CaSO4", anhydrite, freeCa * freeSo4, predictor.getKspAnhydrite());
    eq.setPitzerIonicStrengthMolal(ionicStrength / 2).solve();
    assertMineral(eq, "CaCO3", halfStrengthCalcite, freeCa * freeCo3, predictor.getKspCalcite());
    assertMineral(eq, "CaSO4", halfStrengthAnhydrite, freeCa * freeSo4, predictor.getKspAnhydrite());
    assertEquals(freeCa, eq.getResidualFreeIonMolPerL("Ca++"), freeCa * 1e-12);
    assertEquals(freeSo4, eq.getResidualFreeIonMolPerL("SO4--"), freeSo4 * 1e-12);
    assertEquals(freeCo3, eq.getResidualFreeIonMolPerL("CO3--"), freeCo3 * 1e-12);
    assertEquals(0.0, eq.getMaximumIonBalanceResidualMolPerL(), 1e-14);
    assertEquals(0.0, eq.getMaximumComplementarityViolation(), 1e-12);
    JsonObject conditions = JsonParser.parseString(eq.toJson()).getAsJsonObject().getAsJsonObject("conditions");
    assertEquals("PITZER_BINARY", conditions.get("activityModel").getAsString());
    assertEquals("LEGACY_FROZEN_ION_PAIRS", conditions.get("aqueousSpeciation").getAsString());
    assertEquals("PITZER_BINARY", conditions.get("mineralActivityConvention").getAsString());
    assertTrue(conditions.get("concentrationBasis").getAsString().contains("mol/L"));
    assertTrue(conditions.get("standardState").getAsString().contains("mol/L"));
    assertEquals(formationFraction == 0.0 ? "DILUTE_SCREEN" : "OUTSIDE_DAVIES_RANGE",
        conditions.get("associationApplicability").getAsString());
    assertEquals(ionicStrength / 2, conditions.get("pitzerIonicStrength_molKg").getAsDouble(), 1e-12);
  }

  private static double mix(double formation, double injection, double formationFraction) {
    return formation * formationFraction + injection * (1.0 - formationFraction);
  }

  private static void assertMineral(MultiMineralScaleEquilibrium eq, String mineral, double expectedSi,
      double freeConcentrationProduct, double ksp) {
    MineralResult result = eq.getResults().get(mineral);
    assertTrue(result.getInitialSI() < 0.0);
    assertEquals(expectedSi, result.getInitialSI(), 1e-7);
    assertEquals(Math.log10(result.getActivityCoefficientProduct() * freeConcentrationProduct / ksp),
        result.getInitialSI(), 1e-10);
    assertEquals(result.getInitialSI(), result.getFinalSI(), 1e-12);
    assertEquals(0.0, result.getPrecipitatedMolPerL(), 1e-16);
  }
}
