package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Tests a dilute-anchor-preserving CO2-loading coupling to the existing Furst CO2-ion block.
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2MousaviFurstLoadingCouplingAssessmentTest {
  private static final String OUTPUT = "target/co2-kcl-mousavi-furst-loading-coupling-assessment.csv";
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final double HALF_SCALE = 0.5;

  /**
   * Fits A11 and A13 only, then transfers the local Furst-loading coupling to frozen A12.
   *
   * <p>
   * The diagnostic considers the dimensionless scale {@code lambda(m_CO2) = 1 + C m_CO2} multiplying the existing
   * complete Furst CO2-ion block. It therefore recovers the Onda-anchored production scale at neutral-CO2 infinite
   * dilution. The local response derivative at production scale is estimated from unchanged scale-one and
   * scale-one-half flashes. This test does not implement or activate the candidate Helmholtz equation.
   *
   * @throws Exception if source data, model evaluation, or evidence writing fails
   */
  @Tag("slow")
  @Test
  void outerFamiliesIdentifyFurstLoadingCouplingAgainstFrozenInteriorHoldout() throws Exception {
    List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> references = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
        .loadReferences();
    List<State> states = new ArrayList<State>();

    // The source-family partition is fixed before any model evaluation.
    for (KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference : references) {
      boolean calibration = "A11".equals(reference.sourceTable) || "A13".equals(reference.sourceTable);
      assertTrue(calibration || "A12".equals(reference.sourceTable), reference.pointId + " unexpected source table");
      states.add(evaluate(reference, calibration));
    }

    centerWithinBlocks(states, true);
    centerWithinBlocks(states, false);
    Fit fit = fit(states);

    assertEquals(26, states.size());
    assertEquals(17, count(states, true));
    assertEquals(9, count(states, false));
    assertEquals(6, fit.calibrationBlocks);
    assertEquals(3, blockCount(states, false));
    assertTrue(fit.degreesOfFreedom > 0);
    assertFinite(fit);

    List<String> report = new ArrayList<String>();
    report.add("row_type,point_id,partition,source_table,temperature_K,"
        + "kcl_mass_fraction_percent,total_pressure_MPa," + "source_co2_molality_mol_per_kg_water,"
        + "model_co2_molality_mol_per_kg_water," + "half_scale_model_co2_molality_mol_per_kg_water,"
        + "pure_water_model_co2_molality_mol_per_kg_water," + "model_log_residual,centered_log_residual,"
        + "furst_log_loading_sensitivity_at_scale_one," + "centered_furst_loading_predictor,"
        + "candidate_centered_residual,candidate_effective_furst_scale,"
        + "water_activity,half_scale_water_activity,pure_water_activity,"
        + "co2_fugacity_bara,half_scale_co2_fugacity_bara,"
        + "pure_water_co2_fugacity_bara,model_name,calibration_states,"
        + "calibration_blocks,parameter_count,degrees_of_freedom," + "coupling_coefficient_kg_water_per_mol_co2,"
        + "coupling_standard_error_kg_water_per_mol_co2," + "calibration_baseline_rmse,calibration_candidate_rmse,"
        + "holdout_baseline_rmse,holdout_candidate_rmse," + "holdout_improved_states,baseline_aicc,candidate_aicc,"
        + "minimum_candidate_scale,maximum_candidate_scale," + "states_with_candidate_scale_in_half_to_one,comparison");
    for (State state : states) {
      report.add(stateRow(state, fit));
    }
    report.add(fitRow(fit));
    report.add(comparisonRow(fit));

    assertEquals(29, report.size());
    Files.createDirectories(Paths.get("target"));
    Path output = Paths.get(OUTPUT);
    Files.write(output, report, StandardCharsets.UTF_8);
  }

  /**
   * Evaluates one source state at production and half Furst scale plus matched pure water.
   *
   * @param reference source state
   * @param calibration whether this state belongs to the frozen calibration partition
   * @return evaluated state
   */
  private static State evaluate(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference,
      boolean calibration) {
    KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result model = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
        .calculate(reference, CO2_FEED_MOLES);
    KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result halfScale = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
        .calculateWithFurstCo2IonScale(reference, CO2_FEED_MOLES, HALF_SCALE);
    KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result pureWater = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
        .calculate(reference.withoutSalt(), model.co2FeedMoles);
    double sourceMoleFraction = reference.sourceCo2MolePercent / 100.0;
    double sourceMolality = sourceMoleFraction / (1.0 - sourceMoleFraction) / WATER_MOLAR_MASS_KG_PER_MOL;

    assertTrue(sourceMolality > 0.0, reference.pointId + " positive source loading");
    assertClosed(reference.pointId + " production", model);
    assertClosed(reference.pointId + " half scale", halfScale);
    assertClosed(reference.pointId + " pure water", pureWater);
    return new State(reference, calibration, sourceMolality, model, halfScale, pureWater);
  }

  /**
   * Checks the unchanged numerical closure gates for one calculated state.
   *
   * @param label diagnostic label
   * @param result calculated state
   */
  private static void assertClosed(String label, KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result) {
    assertTrue(result.co2Molality > 0.0, label + " positive model loading");
    assertTrue(result.componentBalanceResidualMol <= 1.0e-10, label + " component closure");
    assertTrue(result.molecularLogFugacityResidual < 1.0e-8, label + " fugacity closure");
  }

  /**
   * Removes one nuisance intercept from each source-table and temperature block.
   *
   * @param states evaluated states
   * @param calibration partition to center
   */
  private static void centerWithinBlocks(List<State> states, boolean calibration) {
    Map<String, List<State>> blocks = new LinkedHashMap<String, List<State>>();
    for (State state : states) {
      if (state.calibration == calibration) {
        if (!blocks.containsKey(state.block)) {
          blocks.put(state.block, new ArrayList<State>());
        }
        blocks.get(state.block).add(state);
      }
    }
    for (List<State> block : blocks.values()) {
      double meanResponse = mean(block, true);
      double meanPredictor = mean(block, false);
      for (State state : block) {
        state.centeredResponse = state.response - meanResponse;
        state.centeredPredictor = state.predictor - meanPredictor;
      }
    }
  }

  /**
   * Returns a block mean.
   *
   * @param states one source-table and temperature block
   * @param response whether to average the response rather than predictor
   * @return arithmetic mean
   */
  private static double mean(List<State> states, boolean response) {
    double sum = 0.0;
    for (State state : states) {
      sum += response ? state.response : state.predictor;
    }
    return sum / states.size();
  }

  /**
   * Fits one loading-coupling coefficient on calibration states only.
   *
   * @param states centered calibration and holdout states
   * @return fitted diagnostic summary
   */
  private static Fit fit(List<State> states) {
    double xx = 0.0;
    double xy = 0.0;
    for (State state : states) {
      if (state.calibration) {
        xx += state.centeredPredictor * state.centeredPredictor;
        xy += state.centeredPredictor * state.centeredResponse;
      }
    }
    assertTrue(xx > 0.0, "Furst-loading predictor must have nonzero calibration span");
    double coefficient = -xy / xx;

    int calibrationStates = count(states, true);
    int calibrationBlocks = blockCount(states, true);
    int degreesOfFreedom = calibrationStates - calibrationBlocks - 1;
    double calibrationSse = 0.0;
    double calibrationBaselineSse = 0.0;
    double holdoutSse = 0.0;
    double holdoutBaselineSse = 0.0;
    int holdoutImproved = 0;
    double minimumScale = Double.POSITIVE_INFINITY;
    double maximumScale = Double.NEGATIVE_INFINITY;
    int boundedScaleStates = 0;
    for (State state : states) {
      double candidate = candidateResidual(state, coefficient);
      double effectiveScale = effectiveScale(state, coefficient);
      minimumScale = Math.min(minimumScale, effectiveScale);
      maximumScale = Math.max(maximumScale, effectiveScale);
      if (effectiveScale >= HALF_SCALE && effectiveScale <= 1.0) {
        boundedScaleStates++;
      }
      if (state.calibration) {
        calibrationSse += candidate * candidate;
        calibrationBaselineSse += state.centeredResponse * state.centeredResponse;
      } else {
        holdoutSse += candidate * candidate;
        holdoutBaselineSse += state.centeredResponse * state.centeredResponse;
        if (Math.abs(candidate) < Math.abs(state.centeredResponse)) {
          holdoutImproved++;
        }
      }
    }
    double variance = calibrationSse / degreesOfFreedom;
    double standardError = Math.sqrt(variance / xx);
    double baselineAicc = aicc(calibrationStates, calibrationBaselineSse, calibrationBlocks);
    double candidateAicc = aicc(calibrationStates, calibrationSse, calibrationBlocks + 1);
    return new Fit(calibrationStates, calibrationBlocks, degreesOfFreedom, coefficient, standardError,
        Math.sqrt(calibrationBaselineSse / calibrationStates), Math.sqrt(calibrationSse / calibrationStates),
        Math.sqrt(holdoutBaselineSse / count(states, false)), Math.sqrt(holdoutSse / count(states, false)),
        holdoutImproved, baselineAicc, candidateAicc, minimumScale, maximumScale, boundedScaleStates);
  }

  /**
   * Returns corrected AIC for one centered calibration fit.
   *
   * @param states number of calibration states
   * @param sse calibration sum of squared errors
   * @param parameters nuisance intercepts plus fitted physical parameters
   * @return corrected Akaike information criterion
   */
  private static double aicc(int states, double sse, int parameters) {
    return states * Math.log(sse / states) + 2.0 * parameters
        + 2.0 * parameters * (parameters + 1.0) / (states - parameters - 1.0);
  }

  /**
   * Returns the local candidate residual.
   *
   * @param state centered state
   * @param coefficient loading-coupling coefficient
   * @return candidate centered log residual
   */
  private static double candidateResidual(State state, double coefficient) {
    return state.centeredResponse + coefficient * state.centeredPredictor;
  }

  /**
   * Returns the candidate scale implied at one production state.
   *
   * @param state evaluated state
   * @param coefficient loading-coupling coefficient
   * @return dimensionless effective Furst scale
   */
  private static double effectiveScale(State state, double coefficient) {
    return 1.0 + coefficient * state.model.co2Molality;
  }

  /**
   * Counts states in one partition.
   *
   * @param states evaluated states
   * @param calibration partition to count
   * @return number of states
   */
  private static int count(List<State> states, boolean calibration) {
    int count = 0;
    for (State state : states) {
      if (state.calibration == calibration) {
        count++;
      }
    }
    return count;
  }

  /**
   * Counts source-table and temperature blocks in one partition.
   *
   * @param states evaluated states
   * @param calibration partition to count
   * @return block count
   */
  private static int blockCount(List<State> states, boolean calibration) {
    Map<String, Boolean> blocks = new LinkedHashMap<String, Boolean>();
    for (State state : states) {
      if (state.calibration == calibration) {
        blocks.put(state.block, Boolean.TRUE);
      }
    }
    return blocks.size();
  }

  /**
   * Checks that every fit diagnostic is finite.
   *
   * @param fit fitted diagnostic
   */
  private static void assertFinite(Fit fit) {
    assertTrue(Double.isFinite(fit.coefficient));
    assertTrue(Double.isFinite(fit.standardError));
    assertTrue(Double.isFinite(fit.calibrationCandidateRmse));
    assertTrue(Double.isFinite(fit.holdoutCandidateRmse));
    assertTrue(Double.isFinite(fit.baselineAicc));
    assertTrue(Double.isFinite(fit.candidateAicc));
    assertTrue(Double.isFinite(fit.minimumScale));
    assertTrue(Double.isFinite(fit.maximumScale));
  }

  /**
   * Formats one state row.
   *
   * @param state evaluated state
   * @param fit fitted diagnostic
   * @return CSV row
   */
  private static String stateRow(State state, Fit fit) {
    Object[] row = emptyRow();
    row[0] = "STATE";
    row[1] = state.reference.pointId;
    row[2] = state.calibration ? "CALIBRATION_A11_A13" : "HOLDOUT_A12";
    row[3] = state.reference.sourceTable;
    row[4] = state.reference.temperatureK;
    row[5] = state.reference.kclMassFractionPercent;
    row[6] = state.reference.totalPressureMpa;
    row[7] = state.sourceMolality;
    row[8] = state.model.co2Molality;
    row[9] = state.halfScale.co2Molality;
    row[10] = state.pureWater.co2Molality;
    row[11] = state.response;
    row[12] = state.centeredResponse;
    row[13] = state.furstLogSensitivity;
    row[14] = state.centeredPredictor;
    row[15] = candidateResidual(state, fit.coefficient);
    row[16] = effectiveScale(state, fit.coefficient);
    row[17] = state.model.waterActivity;
    row[18] = state.halfScale.waterActivity;
    row[19] = state.pureWater.waterActivity;
    row[20] = state.model.co2FugacityBara;
    row[21] = state.halfScale.co2FugacityBara;
    row[22] = state.pureWater.co2FugacityBara;
    return csv(row);
  }

  /**
   * Formats the fit summary.
   *
   * @param fit fitted diagnostic
   * @return CSV row
   */
  private static String fitRow(Fit fit) {
    Object[] row = emptyRow();
    row[0] = "FIT";
    row[2] = "CALIBRATION_A11_A13_HOLDOUT_A12";
    row[23] = "FURST_LOADING_COUPLING";
    row[24] = fit.calibrationStates;
    row[25] = fit.calibrationBlocks;
    row[26] = 1;
    row[27] = fit.degreesOfFreedom;
    row[28] = fit.coefficient;
    row[29] = fit.standardError;
    row[30] = fit.calibrationBaselineRmse;
    row[31] = fit.calibrationCandidateRmse;
    row[32] = fit.holdoutBaselineRmse;
    row[33] = fit.holdoutCandidateRmse;
    row[34] = fit.holdoutImproved;
    row[35] = fit.baselineAicc;
    row[36] = fit.candidateAicc;
    row[37] = fit.minimumScale;
    row[38] = fit.maximumScale;
    row[39] = fit.boundedScaleStates;
    return csv(row);
  }

  /**
   * Formats the predeclared comparison summary.
   *
   * @param fit fitted diagnostic
   * @return CSV row
   */
  private static String comparisonRow(Fit fit) {
    String comparison = String.format(Locale.ROOT,
        "delta_AICc_candidate_minus_baseline=%.12g;" + "holdout_RMSE_baseline=%.12g;holdout_RMSE_candidate=%.12g;"
            + "scientific_disposition_pending_exact_head_artifact",
        fit.candidateAicc - fit.baselineAicc, fit.holdoutBaselineRmse, fit.holdoutCandidateRmse);
    Object[] row = emptyRow();
    row[0] = "COMPARISON";
    row[2] = "FROZEN_A12_HOLDOUT";
    row[40] = comparison;
    return csv(row);
  }

  /**
   * Returns one empty evidence row.
   *
   * @return empty fields
   */
  private static Object[] emptyRow() {
    Object[] row = new Object[41];
    Arrays.fill(row, "");
    return row;
  }

  /**
   * Converts values to one locale-independent CSV row.
   *
   * @param values row values
   * @return CSV row
   */
  private static String csv(Object... values) {
    StringBuilder row = new StringBuilder();
    for (Object value : values) {
      if (row.length() > 0) {
        row.append(',');
      }
      row.append(value == null ? "" : value.toString());
    }
    return row.toString();
  }

  /** Holds one source/model state. */
  private static final class State {
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference;
    private final boolean calibration;
    private final String block;
    private final double sourceMolality;
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result model;
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result halfScale;
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result pureWater;
    private final double response;
    private final double furstLogSensitivity;
    private final double predictor;
    private double centeredResponse;
    private double centeredPredictor;

    /**
     * Creates one state.
     *
     * @param reference source state
     * @param calibration whether this state belongs to calibration
     * @param sourceMolality source CO2 molality
     * @param model production-scale result
     * @param halfScale half-scale result
     * @param pureWater matched pure-water result
     */
    private State(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference, boolean calibration,
        double sourceMolality, KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result model,
        KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result halfScale,
        KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result pureWater) {
      this.reference = reference;
      this.calibration = calibration;
      this.block = reference.sourceTable + "@" + reference.temperatureK;
      this.sourceMolality = sourceMolality;
      this.model = model;
      this.halfScale = halfScale;
      this.pureWater = pureWater;
      this.response = Math.log(model.co2Molality / sourceMolality);
      this.furstLogSensitivity = Math.log(model.co2Molality / halfScale.co2Molality) / (1.0 - HALF_SCALE);
      this.predictor = model.co2Molality * furstLogSensitivity;
    }
  }

  /** Holds the calibration fit and frozen-holdout diagnostics. */
  private static final class Fit {
    private final int calibrationStates;
    private final int calibrationBlocks;
    private final int degreesOfFreedom;
    private final double coefficient;
    private final double standardError;
    private final double calibrationBaselineRmse;
    private final double calibrationCandidateRmse;
    private final double holdoutBaselineRmse;
    private final double holdoutCandidateRmse;
    private final int holdoutImproved;
    private final double baselineAicc;
    private final double candidateAicc;
    private final double minimumScale;
    private final double maximumScale;
    private final int boundedScaleStates;

    /**
     * Creates one fit summary.
     *
     * @param calibrationStates calibration state count
     * @param calibrationBlocks calibration nuisance-block count
     * @param degreesOfFreedom residual degrees of freedom
     * @param coefficient fitted loading-coupling coefficient
     * @param standardError coefficient standard error
     * @param calibrationBaselineRmse calibration baseline RMSE
     * @param calibrationCandidateRmse calibration candidate RMSE
     * @param holdoutBaselineRmse holdout baseline RMSE
     * @param holdoutCandidateRmse holdout candidate RMSE
     * @param holdoutImproved improved holdout state count
     * @param baselineAicc baseline corrected AIC
     * @param candidateAicc candidate corrected AIC
     * @param minimumScale minimum implied candidate scale
     * @param maximumScale maximum implied candidate scale
     * @param boundedScaleStates states inside the evaluated half-to-one scale interval
     */
    private Fit(int calibrationStates, int calibrationBlocks, int degreesOfFreedom, double coefficient,
        double standardError, double calibrationBaselineRmse, double calibrationCandidateRmse,
        double holdoutBaselineRmse, double holdoutCandidateRmse, int holdoutImproved, double baselineAicc,
        double candidateAicc, double minimumScale, double maximumScale, int boundedScaleStates) {
      this.calibrationStates = calibrationStates;
      this.calibrationBlocks = calibrationBlocks;
      this.degreesOfFreedom = degreesOfFreedom;
      this.coefficient = coefficient;
      this.standardError = standardError;
      this.calibrationBaselineRmse = calibrationBaselineRmse;
      this.calibrationCandidateRmse = calibrationCandidateRmse;
      this.holdoutBaselineRmse = holdoutBaselineRmse;
      this.holdoutCandidateRmse = holdoutCandidateRmse;
      this.holdoutImproved = holdoutImproved;
      this.baselineAicc = baselineAicc;
      this.candidateAicc = candidateAicc;
      this.minimumScale = minimumScale;
      this.maximumScale = maximumScale;
      this.boundedScaleStates = boundedScaleStates;
    }
  }
}
