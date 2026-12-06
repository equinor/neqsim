package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;

/**
 * Independent synthetic brine mixing experiments of Ziegenheim et al., DOI 10.1007/s11144-020-01838-0. Figure 2 reports
 * total dissolved calcium and Figure 3 identifies gypsum by XRD.
 */
class GypsumBrineMixingExperimentTest {
  /**
   * Compares the calculated endpoint to late-time calcium measurements in equal-volume CaCl2/Na2SO4 mixtures at 25 C.
   * The bounds on equilibrium-minus-observation are regression guardrails; instrument errors were not reported. See
   * docs/chemistry/gypsum_brine_mixing_experiment.md for the last direct ICP-OES sample versus the later in-situ
   * estimates in panel b.
   *
   * @param model activity model used for aqueous equilibria and mineral SI
   * @param mixedSaltMolL concentration of each added salt after mixing
   * @param lastIcpMolL last filtered ICP-OES sample
   * @param symbolHalfHeightMolL vertical half-height of the corresponding ICP marker, rounded up
   * @param lateCalciumMolL latest observed dissolved Ca, rounded to 0.1 mmol/L
   * @param maxDeviationMolL upper bound on the difference from that observation for this backend
   */
  @ParameterizedTest
  @CsvSource({"PITZER,0.060,0.0240,0.0007,0.0240,0.003", "PITZER,0.100,0.0324,0.0014,0.0296,0.003",
      "ELECTROLYTE_CPA,0.060,0.0240,0.0007,0.0240,0.007", "ELECTROLYTE_CPA,0.100,0.0324,0.0014,0.0296,0.007"})
  void predictsGypsumAndTracksDissolvedCalcium(Model model, double mixedSaltMolL, double lastIcpMolL,
      double symbolHalfHeightMolL, double lateCalciumMolL, double maxDeviationMolL) {
    ScalePredictionCalculator predictor = new ScalePredictionCalculator();
    predictor.setTemperatureCelsius(25.0);
    predictor.setPressureBara(1.01325);
    predictor.setPH(7.0);
    predictor.setSodiumConcentration(2.0 * mixedSaltMolL * 22990.0);
    predictor.setCalciumConcentration(mixedSaltMolL * 40078.0);
    predictor.setSulphateConcentration(mixedSaltMolL * 96060.0);
    MultiMineralScaleEquilibrium equilibrium = new MultiMineralScaleEquilibrium(predictor)
        .setReactiveBrineModel(model, 1.0, 2.0 * mixedSaltMolL, 0.0).solve();
    double gypsum = equilibrium.getPrecipitatedMolPerL("CaSO4.2H2O");
    assertTrue(gypsum > 0.0);
    assertEquals(0.0, equilibrium.getPrecipitatedMolPerL("CaSO4"), 1e-12);
    assertEquals(0.0, equilibrium.getPrecipitatedMolPerL("CaCO3"), 1e-12);
    assertTrue(equilibrium.getMaximumIonBalanceResidualMolPerL() < 1e-9);
    assertTrue(equilibrium.getMaximumComplementarityViolation() < 1e-6);

    // Analytical dissolved Ca on the original solution volume, including calcium in any aqueous complexes.
    double dissolvedCalcium = mixedSaltMolL - gypsum;
    assertTrue(dissolvedCalcium <= lastIcpMolL + symbolHalfHeightMolL,
        "Calculated equilibrium Ca exceeds the last ICP-OES value on the descending concentration curve");
    assertEquals(lateCalciumMolL, dissolvedCalcium, maxDeviationMolL,
        "Difference from reported late-time calcium exceeds this backend's regression envelope");
  }
}
