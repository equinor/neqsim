package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Exercises the public predictor and coupled-mineral interface for the fixed-pH route.
 *
 * @author ESOL
 * @version 1.0
 */
class ReactiveBrineRoutingTest {
  /**
   * Checks projection to the original litre, fixed pH, independence of the legacy NaCl override, and switching back.
   *
   * @param model native electrolyte model
   */
  @ParameterizedTest
  @EnumSource(ScaleBrineActivities.Model.class)
  void switchesSpeciationAndPreservesReportingBasis(ScaleBrineActivities.Model model) {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.setTemperatureCelsius(25.0);
    p.setPressureBara(1.01325);
    p.setPH(7.0);
    p.setCalciumConcentration(400.78);
    p.setSodiumConcentration(2298.977);
    p.setSulphateConcentration(96.06);
    MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(p).setWaterVolume(3.0)
        .setReactiveBrineModel(model, 0.98, 0.116, 0.002);
    ReactiveScaleEquilibrium state = eq.solve().getReactiveBrineResult();
    double freeCa = state.getSpeciesMolalities().get("Ca++") * state.getResidualSolventKgPerL();
    assertEquals(freeCa, eq.getResidualFreeIonMolPerL("Ca++"), 1e-12);
    assertEquals(state.getFinalSaturationIndices().get("CaCO3"), eq.getResults().get("CaCO3").getFinalSI(), 0.0);
    assertEquals(3.0 * eq.getPrecipitatedMassMgPerL("CaCO3") / 1000.0,
        eq.getResults().get("CaCO3").getPrecipitatedMassGrams(), 1e-12);
    assertEquals(freeCa, eq.setPitzerIonicStrengthMolal(4.0).solve().getResidualFreeIonMolPerL("Ca++"), 1e-12);
    assertTrue(eq.toJson().contains("finalAqueousSpecies_molKgWater"));
    eq.setActivityModel(MultiMineralScaleEquilibrium.ActivityModel.PITZER_BINARY).solve();
    assertThrows(IllegalStateException.class, eq::getReactiveBrineResult);
    assertFalse(eq.toJson().contains("finalAqueousSpecies_molKgWater"));
    assertTrue(eq.toJson().contains("associationApplicability"));
  }

  /** The fixed-activity route requires explicit pH and an initially dissolved analytical inventory. */
  @Test
  void rejectsIncompatibleInitialConditions() {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.enableAutoPH();
    MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(p);
    assertThrows(IllegalArgumentException.class,
        () -> eq.setReactiveBrineModel(ScaleBrineActivities.Model.PITZER, 1.0, 0.1, -1.0));
    eq.setReactiveBrineModel(ScaleBrineActivities.Model.PITZER, 1.0, 0.1, 0.01);
    assertThrows(IllegalStateException.class, eq::solve);
    p.setPH(7.0);
    eq.setInitialCalciumSulfateSolids(0.001, 0.0);
    assertThrows(IllegalStateException.class, eq::solve);
  }

  /**
   * Checks report fields with zero ion products and an undefined calcium coefficient.
   *
   * @param model native electrolyte model
   */
  @ParameterizedTest
  @EnumSource(ScaleBrineActivities.Model.class)
  void reportsAbsentSpeciesInJson(ScaleBrineActivities.Model model) {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.setTemperatureCelsius(25.0);
    p.setPressureBara(1.01325);
    p.setCalciumConcentration(0.0);
    p.setSulphateConcentration(0.0);
    p.setPH(7.0);
    MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(p).setReactiveBrineModel(model, 1.0, 0.0, 0.0)
        .solve();
    assertEquals(Double.NEGATIVE_INFINITY, eq.getResults().get("CaCO3").getInitialSI());
    JsonObject report = JsonParser.parseString(eq.toJson()).getAsJsonObject();
    assertTrue(report.getAsJsonObject("conditions").get("divalentActivityCoefficient").isJsonNull());
    JsonObject calcite = report.getAsJsonObject("minerals").getAsJsonObject("CaCO3");
    assertTrue(calcite.get("initialSI").isJsonNull());
    assertTrue(calcite.get("activityCoefficientProduct").isJsonNull());
    assertEquals(0.0, calcite.get("precipitated_molL").getAsDouble());
  }
}
