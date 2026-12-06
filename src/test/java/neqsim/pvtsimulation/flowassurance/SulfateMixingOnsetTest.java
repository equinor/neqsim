package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;
import neqsim.pvtsimulation.flowassurance.SulfateMixingOnset.Mineral;

class SulfateMixingOnsetTest {
  private Map<String, Double> endMember(String ion, double m, String counterIon, double counterM) {
    Map<String, Double> ions = new LinkedHashMap<>();
    ions.put(ion, m);
    ions.put(counterIon, counterM);
    return ions;
  }

  @Test
  void samplesInteriorBariteWindowInBothModelsAndDirections() {
    Map<String, Double> ba = endMember("Ba++", 0.001, "Cl-", 0.002);
    Map<String, Double> sulfate = endMember("SO4--", 0.001, "Na+", 0.002);
    for (Model model : Model.values()) {
      for (boolean forward : new boolean[] {true, false}) {
        Map<String, Double> a = forward ? ba : sulfate;
        Map<String, Double> b = forward ? sulfate : ba;
        assertFalse(SulfateMixingOnset.findFirstSampledCrossing(model, Mineral.BARITE, 298.15, 1.01325, a, b, 1, 1e-6)
            .isPresent());
        SulfateMixingOnset reference = SulfateMixingOnset.locate(model, Mineral.BARITE, 298.15, 1.01325, a, b, 0, .5,
            1e-6);
        SulfateMixingOnset onset = SulfateMixingOnset
            .findFirstSampledCrossing(model, Mineral.BARITE, 298.15, 1.01325, a, b, 10, 1e-6).get();
        assertTrue(onset.getLowerSI() <= 0 && onset.getUpperSI() > 0);
        assertTrue(onset.getUpperFraction() - onset.getLowerFraction() <= 1e-6);
        assertEquals(reference.getUpperFraction(), onset.getUpperFraction(), 1e-6);
      }
    }
  }

  @Test
  void celestiteScanDistinguishesAbsenceFromInvalidOrSupersaturatedStart() {
    Map<String, Double> sr = endMember("Sr++", .01, "Cl-", .02);
    Map<String, Double> sulfate = endMember("SO4--", .01, "Na+", .02);
    Map<String, Double> both = endMember("Sr++", .01, "SO4--", .01);
    for (Model model : Model.values()) {
      SulfateMixingOnset result = SulfateMixingOnset
          .findFirstSampledCrossing(model, Mineral.CELESTITE, 298.15, 50, sr, sulfate, 8, 1e-6).get();
      double f = result.getUpperFraction();
      Map<String, Double> mixed = endMember("Sr++", .01 * (1 - f), "Cl-", .02 * (1 - f));
      mixed.put("SO4--", .01 * f);
      mixed.put("Na+", .02 * f);
      ScaleBrineActivities activities = ScaleBrineActivities.evaluate(model, 298.15, 50, mixed);
      ScalePredictionCalculator constants = new ScalePredictionCalculator();
      constants.setTemperatureCelsius(25);
      constants.setPressureBara(50);
      double srRatio = activities.getActivity("Sr++") * activities.getActivity("SO4--") / constants.getKspCelestite();
      assertEquals(Math.log10(srRatio), result.getUpperSI(), 1e-10);
      assertTrue(result.getLowerSI() <= 0 && srRatio > 1);
      assertFalse(SulfateMixingOnset.findFirstSampledCrossing(model, Mineral.CELESTITE, 298.15, 50, sr, sr, 8, 1e-6)
          .isPresent());
      assertThrows(IllegalArgumentException.class,
          () -> SulfateMixingOnset.findFirstSampledCrossing(model, Mineral.CELESTITE, 298.15, 50, both, sr, 8, 1e-6));
      assertThrows(IllegalArgumentException.class, () -> SulfateMixingOnset.findFirstSampledCrossing(model,
          Mineral.CELESTITE, 298.15, 50, sr, sulfate, 0, 1e-6));
      assertThrows(IllegalArgumentException.class, () -> SulfateMixingOnset.findFirstSampledCrossing(model,
          Mineral.CELESTITE, 298.15, 50, sr, endMember("SO4--", .01, "Na+", .01), 8, 1e-6));
    }
  }

  @Test
  void locatesInteriorBariteOnsetWithoutAssumingPureEndMembersBracketIt() {
    Map<String, Double> a = endMember("Ba++", 0.001, "Cl-", 0.002);
    Map<String, Double> b = endMember("SO4--", 0.001, "Na+", 0.002);
    assertThrows(IllegalArgumentException.class,
        () -> SulfateMixingOnset.locate(Model.ELECTROLYTE_CPA, Mineral.BARITE, 298.15, 1.01325, a, b, 0, 1, 1e-6));
    SulfateMixingOnset onset = SulfateMixingOnset.locate(Model.ELECTROLYTE_CPA, Mineral.BARITE, 298.15, 1.01325, a, b,
        0, 0.5, 1e-6);
    assertTrue(onset.getLowerFraction() > 0 && onset.getUpperFraction() < 0.5);
    assertTrue(onset.getUpperFraction() - onset.getLowerFraction() <= 1e-6);
    assertTrue(onset.getLowerSI() <= 0 && onset.getUpperSI() > 0);
    assertTrue(onset.getUpperSI() - onset.getLowerSI() < 0.01);
  }

  @Test
  void checksHydratedAndAnhydrousCrossingsAgainstTheirDissolutionReactions() {
    Map<String, Double> a = endMember("Ca++", 0.2, "Cl-", 0.4);
    Map<String, Double> b = endMember("SO4--", 0.2, "Na+", 0.4);
    ScalePredictionCalculator constants = new ScalePredictionCalculator();
    constants.setTemperatureCelsius(25.0);
    constants.setPressureBara(1.01325);
    for (Mineral mineral : new Mineral[] {Mineral.GYPSUM, Mineral.ANHYDRITE}) {
      SulfateMixingOnset onset = SulfateMixingOnset.locate(Model.ELECTROLYTE_CPA, mineral, 298.15, 1.01325, a, b, 0,
          0.5, 1e-6);
      double f = onset.getUpperFraction();
      Map<String, Double> blend = endMember("Ca++", 0.2 * (1 - f), "Cl-", 0.4 * (1 - f));
      blend.put("SO4--", 0.2 * f);
      blend.put("Na+", 0.4 * f);
      ScaleBrineActivities state = ScaleBrineActivities.evaluate(Model.ELECTROLYTE_CPA, 298.15, 1.01325, blend);
      double iap = state.getActivity("Ca++") * state.getActivity("SO4--");
      double ratio = mineral == Mineral.GYPSUM ? iap * Math.pow(state.getWaterActivity(), 2) / constants.getKspGypsum()
          : iap / constants.getKspCalciumSulfateAnhydrite();
      assertEquals(Math.log10(ratio), onset.getUpperSI(), 1e-10);
      assertTrue(onset.getLowerSI() <= 0 && ratio > 1);
    }
  }
}
