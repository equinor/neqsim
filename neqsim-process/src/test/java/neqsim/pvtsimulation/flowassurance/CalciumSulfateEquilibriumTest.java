package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;

/**
 * Checks solid selection, inventories, and independent calcium sulfate solubilities.
 *
 * @author ESOL
 * @version 1.0
 */
class CalciumSulfateEquilibriumTest {
  private static final double HYDRATION = 0.03603056;
  private static final String GYPSUM = "CaSO4.2H2O";
  private static final String ANHYDRITE = "CaSO4";

  /** Reports the exact barite catalog omissions rather than implying coverage from an SI value. */
  @Test
  void reportsSixMissingPitzerRowsForBariteBrine() {
    ScalePredictionCalculator p = water(80.0, 0.0, 0.00293, 1.4106);
    p.setPressureBara(100.0);
    p.setBariumConcentration(0.0018 * 137327.0);
    MultiMineralScaleEquilibrium eq = solve(p, Model.PITZER, 1.0, 1.40834, 0.0, 0.0);
    JsonObject report = JsonParser.parseString(eq.toJson()).getAsJsonObject();
    JsonObject conditions = report.getAsJsonObject("conditions");
    assertTrue(conditions.has("pitzerOmittedSourceRows"), conditions.toString());
    var rows = conditions.getAsJsonArray("pitzerOmittedSourceRows");
    assertEquals(6, rows.size(), rows.toString());
    for (String prefix : new String[] {"B0:", "B1:", "C0:"}) {
      assertTrue(rows.toString().contains(prefix + "[Ba++, SO4--]"), rows.toString());
    }
    JsonObject barite = report.getAsJsonObject("minerals").getAsJsonObject("BaSO4");
    assertEquals("PITZER_PARAMETER_GAPS_UNQUALIFIED", barite.get("pitzerParameterEvidence").getAsString());
    assertTrue(barite.get("precipitated_mgL").getAsDouble() > 0.0);
    assertTrue(report.get("warnings").toString().contains("treated as zero"));
  }

  /** Full produced-water results name omitted rows and distinguish calcium solubility evidence. */
  @Test
  void reportsMixedSulphateOmissionsForBothTraceMinerals() {
    ScalePredictionCalculator p = water(80.0, 0.09106, 0.00293, 1.4106);
    p.setPressureBara(100.0);
    p.setBariumConcentration(0.0018 * 137327.0);
    p.setStrontiumConcentration(0.00451 * 87620.0);
    MultiMineralScaleEquilibrium eq = solve(p, Model.PITZER, 1.0, 1.59948, 0.0, 0.0);
    JsonObject report = JsonParser.parseString(eq.toJson()).getAsJsonObject();
    JsonObject conditions = report.getAsJsonObject("conditions");
    assertTrue(conditions.has("pitzerOmittedSourceRows"), conditions.toString());
    assertEquals(18, conditions.getAsJsonArray("pitzerOmittedSourceRows").size(), conditions.toString());
    assertEquals("OUT_OF_DOMAIN", conditions.get("calciumSulfateEvidence").getAsString());
    JsonObject minerals = report.getAsJsonObject("minerals");
    for (String formula : new String[] {"BaSO4", "SrSO4"}) {
      assertEquals("PITZER_PARAMETER_GAPS_UNQUALIFIED",
          minerals.getAsJsonObject(formula).get("pitzerParameterEvidence").getAsString());
    }
    assertEquals(408.0, minerals.getAsJsonObject("BaSO4").get("precipitated_mgL").getAsDouble(), 1.0);
    // Reusing this solver in a legacy route must not retain full-Pitzer coverage diagnostics.
    eq.setActivityModel(MultiMineralScaleEquilibrium.ActivityModel.DAVIES).solve();
    JsonObject legacy = JsonParser.parseString(eq.toJson()).getAsJsonObject();
    assertFalse(legacy.getAsJsonObject("conditions").has("pitzerOmittedSourceRows"));
    assertFalse(legacy.has("warnings"));
  }

  /**
   * Prepares concentrations on an explicit initial-litre basis.
   *
   * @param temperature temperature in Celsius
   * @param calcium calcium mol/L
   * @param sulfate sulfate mol/L
   * @param sodium sodium mol/L
   * @return configured scale calculator
   */
  private ScalePredictionCalculator water(double temperature, double calcium, double sulfate, double sodium) {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.setTemperatureCelsius(temperature);
    p.setPressureBara(1.01325);
    p.setCalciumConcentration(calcium * 40078.0);
    p.setSulphateConcentration(sulfate * 96060.0);
    p.setSodiumConcentration(sodium * 22989.77);
    p.setBicarbonateConcentration(0.0);
    p.setCO2PartialPressure(0.0);
    return p;
  }

  /**
   * Solves the sulfate assemblage with explicit seed phases.
   *
   * @param p brine analysis
   * @param model electrolyte backend
   * @param waterKg initial kg solvent/L
   * @param chloride initial dissolved chloride mol/L
   * @param gypsum initial gypsum mol/L
   * @param anhydrite initial anhydrite mol/L
   * @return equilibrated assemblage
   */
  private MultiMineralScaleEquilibrium solve(ScalePredictionCalculator p, Model model, double waterKg, double chloride,
      double gypsum, double anhydrite) {
    return new MultiMineralScaleEquilibrium(p).setSulfateBrineModel(model, waterKg, chloride)
        .setInitialCalciumSulfateSolids(gypsum, anhydrite).setSolverControls(150, 1.0, 1e-12).solve();
  }

  /**
   * Compare measured stable-phase solubilities in Power, Fabuss and Satterfield (1966), Tables I and II, mol/kg water.
   * Measurements are independent of the calorimetric phase free-energy difference.
   */
  @Test
  void experimentalSolubilitiesAcrossTemperatureAndSalt() {
    double[][] rows = {{25, 0, .0154}, {25, .25, .0288}, {25, 1, .0451}, {35, 0, .0156}, {35, .25, .0292},
        {35, 1, .0456}, {65, 0, .0103}, {65, .25, .0208}, {65, 1, .0337}, {85, 0, .0072}, {85, .25, .0153},
        {85, 1, .0261}};
    for (Model model : Model.values()) {
      double maximumRelativeError = 0.0;
      for (double[] row : rows) {
        boolean gypsum = row[0] < 40.0;
        MultiMineralScaleEquilibrium result = solve(water(row[0], row[2], row[2], row[1]), model, 1.0, row[1],
            gypsum ? .01 : 0.0, gypsum ? 0.0 : .01);
        String stable = gypsum ? GYPSUM : ANHYDRITE;
        String absent = gypsum ? ANHYDRITE : GYPSUM;
        assertTrue(result.getPrecipitatedMolPerL(stable) > 0);
        assertEquals(0.0, result.getPrecipitatedMolPerL(absent), 0.0);
        assertTrue(result.getResults().get(absent).getFinalSI() < 0);
        assertTrue(result.getMaximumComplementarityViolation() < 1e-7);
        assertTrue(result.getMaximumIonBalanceResidualMolPerL() < 1e-12);
        assertFalse(result.hasReachedIterationLimit());
        double measured = row[2];
        double dissolved = result.getResidualFreeIonMolPerL("Ca++");
        assertEquals(dissolved, result.getResidualFreeIonMolPerL("SO4--"), 1e-12);
        double molality = dissolved / result.getResidualSolventKgPerL();
        double error = Math.abs(molality / measured - 1.0);
        maximumRelativeError = Math.max(maximumRelativeError, error);
        assertEquals(model == Model.PITZER ? "PITZER_SOLUBILITY_GRID_MAX_ERROR_5_PERCENT"
            : "EOS_SOLUBILITY_GRID_MAX_ERROR_34_PERCENT", result.getCalciumSulfateEvidence());
      }
      assertTrue(maximumRelativeError <= (model == Model.PITZER ? .05 : .34), model + " error " + maximumRelativeError);
    }
  }

  /** Compare the original USGS pure-water inventory and replay the actual cooled effluent and solids. */
  @Test
  void phreeqcExampleTwoAndReverseHeatingPath() {
    for (Model model : Model.values()) {
      MultiMineralScaleEquilibrium cold = solve(water(25, 0, 0, 0), model, 1.0, 0, 1, 1);
      double coldCa = cold.getResidualFreeIonMolPerL("Ca++");
      double coldGypsum = cold.getPrecipitatedMolPerL(GYPSUM);
      assertEquals(2.0, coldGypsum + coldCa, 1e-11);
      assertEquals(1.0 + HYDRATION, cold.getResidualSolventKgPerL() + HYDRATION * coldGypsum, 1e-12);
      assertEquals(0.0, cold.getPrecipitatedMolPerL(ANHYDRITE));
      assertEquals(1.985488702, coldGypsum, .004); // IPhreeqc 3.7.3, phreeqc.dat
      assertEquals(.015045552, coldCa / cold.getResidualSolventKgPerL(), model == Model.PITZER ? .001 : .0035);
      assertEquals(coldCa, cold.getResidualFreeIonMolPerL("SO4--"), 1e-12);
      MultiMineralScaleEquilibrium hot = solve(water(75, coldCa, coldCa, 0), model, cold.getResidualSolventKgPerL(), 0,
          coldGypsum, 0);
      assertEquals(0.0, hot.getPrecipitatedMolPerL(GYPSUM));
      double hotCa = hot.getResidualFreeIonMolPerL("Ca++");
      assertEquals(.009881608, hotCa / hot.getResidualSolventKgPerL(), model == Model.PITZER ? .0015 : .004);
      assertEquals(1.989762338, hot.getPrecipitatedMolPerL(ANHYDRITE), .0042);
      MultiMineralScaleEquilibrium rewound = solve(water(25, hotCa, hotCa, 0), model, hot.getResidualSolventKgPerL(), 0,
          0, hot.getPrecipitatedMolPerL(ANHYDRITE));
      assertEquals(coldCa, rewound.getResidualFreeIonMolPerL("Ca++"), 1e-10);
      assertEquals(coldGypsum, rewound.getPrecipitatedMolPerL(GYPSUM), 1e-10);
      assertEquals(cold.getResidualSolventKgPerL(), rewound.getResidualSolventKgPerL(), 1e-10);
    }
  }

  /** A shared sulfate inventory must close across all present phases; controls cannot consume an absent ion. */
  @Test
  void competitionAndOutOfDomainControls() {
    for (Model model : Model.values()) {
      ScalePredictionCalculator p = water(30, .05, .052, .1);
      p.setBariumConcentration(137.327);
      p.setStrontiumConcentration(87.62);
      MultiMineralScaleEquilibrium coupled = solve(p, model, 1.0, .1, 0, 0);
      double solids = coupled.getPrecipitatedMolPerL(GYPSUM) + coupled.getPrecipitatedMolPerL(ANHYDRITE)
          + coupled.getPrecipitatedMolPerL("BaSO4") + coupled.getPrecipitatedMolPerL("SrSO4");
      assertTrue(coupled.getPrecipitatedMolPerL("BaSO4") > 0.0);
      assertTrue(coupled.getPrecipitatedMolPerL(GYPSUM) > 0.0);
      assertEquals(.052, solids + coupled.getResidualFreeIonMolPerL("SO4--"), 1e-11);
      assertTrue(coupled.getMaximumComplementarityViolation() < 1e-6);
      assertEquals("OUT_OF_DOMAIN", coupled.getCalciumSulfateEvidence());
      MultiMineralScaleEquilibrium alone = solve(water(25, .01, 0, 0), model, 1.0, .02, 0, 0);
      assertTrue(alone.getResults().isEmpty());
      assertEquals(0.0, alone.getTotalScaleMassMgPerL());
      assertEquals("NOT_APPLICABLE", alone.getCalciumSulfateEvidence());
      MultiMineralScaleEquilibrium excess = solve(water(25, .10, .001, 0), model, 1.0, .198, 0, 0);
      assertEquals("OUT_OF_DOMAIN", excess.getCalciumSulfateEvidence());
    }
  }

  /** Increasing NaCl lowers water activity and reverses the stable calcium sulfate phase near the crossing. */
  @Test
  void salinityMovesTheTransitionAndReportingVolumeRescalesMass() {
    for (Model model : Model.values()) {
      MultiMineralScaleEquilibrium dilute = solve(water(40, .08, .08, 0), model, 1.0, 0.0, 0.0, 0.0);
      MultiMineralScaleEquilibrium saline = solve(water(40, .08, .08, 1.0), model, 1.0, 1.0, 0.0, 0.0);
      assertTrue(dilute.getPrecipitatedMolPerL(GYPSUM) > 0.0);
      assertEquals(0.0, dilute.getPrecipitatedMolPerL(ANHYDRITE));
      assertTrue(saline.getWaterActivity() < dilute.getWaterActivity());
      assertTrue(saline.getPrecipitatedMolPerL(ANHYDRITE) > 0.0);
      assertEquals(0.0, saline.getPrecipitatedMolPerL(GYPSUM));
      assertEquals("OUT_OF_DOMAIN", saline.getCalciumSulfateEvidence());
      double grams = saline.getResults().get(ANHYDRITE).getPrecipitatedMassGrams();
      saline.setWaterVolume(2.0);
      assertEquals(2.0 * grams, saline.getResults().get(ANHYDRITE).getPrecipitatedMassGrams(), 1e-10);
    }
  }

  /** The calorimetric crossing falls within the evaluated 41-43 C envelope, independently of an ion activity model. */
  @Test
  void calorimetricCrossingAndLegacyCompatibility() {
    ScalePredictionCalculator p = water(41, .05, .05, 0);
    assertTrue(p.getKspGypsum() < p.getKspCalciumSulfateAnhydrite());
    p.setTemperatureCelsius(43);
    assertTrue(p.getKspGypsum() > p.getKspCalciumSulfateAnhydrite());
    MultiMineralScaleEquilibrium legacy = new MultiMineralScaleEquilibrium(p).solve();
    assertTrue(legacy.getResults().containsKey(ANHYDRITE));
    assertFalse(legacy.getResults().containsKey(GYPSUM));
  }
}
