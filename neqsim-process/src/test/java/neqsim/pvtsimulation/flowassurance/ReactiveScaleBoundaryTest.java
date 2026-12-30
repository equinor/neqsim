package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Verifies exact component absence and trace mass action in a fixed-pH batch.
 *
 * @author ESOL
 * @version 1.0
 */
class ReactiveScaleBoundaryTest {
  /**
   * Checks that zero pools stay absent and trace inventories satisfy mass action without a concentration floor.
   *
   * @param model native aqueous backend
   */
  @ParameterizedTest
  @EnumSource(ScaleBrineActivities.Model.class)
  void handlesAbsentAndTraceInventories(ScaleBrineActivities.Model model) {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.setTemperatureCelsius(25.0);
    p.setPressureBara(1.01325);
    p.setCalciumConcentration(0.0);
    p.setSulphateConcentration(0.0);
    ReactiveScaleEquilibrium blank = ReactiveScaleEquilibrium.solve(model, p, 7.0, 1.0, 0.0, 0.0);
    assertEquals(0.0, blank.getActivities().get("Ca++"));
    assertEquals(0.0, blank.getActivities().get("CO3--"));
    assertEquals(0.0, blank.getActivities().get("SO4--"));
    assertTrue(blank.getFinalSaturationIndices().values().stream().allMatch(x -> x == Double.NEGATIVE_INFINITY));
    assertThrows(UnsupportedOperationException.class, () -> blank.getSpeciesMolalities().clear());
    assertTrue(blank.getMaximumMassActionResidual() < 1e-7);

    double trace = 1e-13;
    p.setMagnesiumConcentration(trace * 24305.0);
    p.setSulphateConcentration(trace * 96060.0);
    ReactiveScaleEquilibrium result = ReactiveScaleEquilibrium.solve(model, p, 10.0, 1.0, 0.0, trace);
    assertTrue(result.getSpeciesMolalities().get("HSO4-") > 0.0);
    assertTrue(result.getMaximumMassActionResidual() < 1e-7);
    assertTrue(result.getMaximumElementBalanceResidualMolPerL() < 1e-25);
    assertEquals(0.0, result.getMaximumComplementarityViolation());
    assertTrue(result.getLimitations().stream().anyMatch(note -> note.contains("Outside the temperature")));
    if (model == ScaleBrineActivities.Model.ELECTROLYTE_CPA) {
      assertTrue(result.getLimitations().stream().anyMatch(note -> note.startsWith("OUT_OF_DOMAIN")));
    }
    p.setBariumConcentration(1.0);
    assertThrows(IllegalArgumentException.class, () -> ReactiveScaleEquilibrium.solve(model, p, 7.0, 1.0, 0.0, trace));
  }
}
