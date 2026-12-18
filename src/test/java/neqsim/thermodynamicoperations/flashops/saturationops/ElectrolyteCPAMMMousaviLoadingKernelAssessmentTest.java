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
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;

/**
 * Discriminates two degree-one excess-Helmholtz CO2-loading kernels in the production CPA-MM aqueous formulation with a
 * frozen Mousavi-Chapoy-Burgass concentration-family holdout.
 *
 * <p>
 * The corresponding salt-pair chemical-potential increments are {@code 2 * L * m_CO2 * m_KCl} and
 * {@code 2 * Z * m_CO2 * m_KCl^2}. They are extensive derivatives of a molality-based excess Helmholtz contribution and
 * are assessed only over 10--22 mass percent KCl, 323.15--423.15 K, and the source pressure range. The diagnostic does
 * not establish an infinite-dilution standard state, temperature law, or production parameter.
 *
 * @author OpenAI
 * @version 1.0
 */
class ElectrolyteCPAMMMousaviLoadingKernelAssessmentTest {
  private static final String OUTPUT = "target/electrolyte-cpa-mm-mousavi-loading-kernel-assessment.csv";
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double CO2_FEED_MOLES = 10.0;

  /**
   * Fits A11 and A13 only, then transfers without refit to the frozen A12 family.
   *
   * <p>
   * The response and predictors are centered within source-table/temperature blocks before fitting. This removes one
   * block intercept without treating it as measured loading shape. The two tested chemical-potential increments are 2 L
   * m0 ms and 2 Z m0 ms^2. No coefficient is activated in the production model.
   *
   * @throws Exception if source data, model evaluation, or evidence writing fails
   */
  @Tag("slow")
  @Test
  void a11AndA13CalibrationDiscriminatesA12HoldoutTransfer() throws Exception {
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
    Fit linear = fit(states, false);
    Fit linearPlusQuadratic = fit(states, true);

    assertEquals(26, states.size());
    assertEquals(17, count(states, true));
    assertEquals(9, count(states, false));
    assertEquals(6, linear.calibrationBlocks);
    assertEquals(3, blockCount(states, false));
    assertTrue(linear.degreesOfFreedom > 0);
    assertTrue(linearPlusQuadratic.degreesOfFreedom > 0);
    assertTrue(linearPlusQuadratic.conditionNumber < 1.0e12, "two-kernel calibration design must be full rank");
    assertFinite(linear);
    assertFinite(linearPlusQuadratic);

    List<String> report = new ArrayList<String>();
    report.add("row_type,point_id,partition,source_table,temperature_K,"
        + "kcl_mass_fraction_percent,total_pressure_MPa,source_co2_molality_mol_per_kg_water,"
        + "model_co2_molality_mol_per_kg_water,pure_water_model_co2_molality_mol_per_kg_water,"
        + "model_log_residual,centered_log_residual,centered_linear_predictor,"
        + "centered_quadratic_predictor,linear_candidate_centered_residual,"
        + "linear_plus_quadratic_candidate_centered_residual,water_activity,"
        + "pure_water_activity,co2_fugacity_bara,pure_water_co2_fugacity_bara,"
        + "log_dissolved_co2_ratio,log_guest_fugacity_ratio,log_effective_f_over_x_ratio,"
        + "decomposition_identity_residual,model_name,candidate_name,calibration_states,calibration_blocks,"
        + "parameter_count,degrees_of_freedom,linear_coefficient,linear_standard_error,"
        + "quadratic_coefficient,quadratic_standard_error,parameter_correlation,condition_number,"
        + "calibration_baseline_rmse,calibration_candidate_rmse,holdout_baseline_rmse,"
        + "holdout_candidate_rmse,holdout_improved_states,aicc,comparison");
    for (State state : states) {
      report.add(stateRow(state, linear, linearPlusQuadratic));
    }
    report.add(fitRow(linear));
    report.add(fitRow(linearPlusQuadratic));
    report.add(comparisonRow(linear, linearPlusQuadratic));

    assertEquals(30, report.size());
    Files.createDirectories(Paths.get("target"));
    Path output = Paths.get(OUTPUT);
    Files.write(output, report, StandardCharsets.UTF_8);
  }

  /**
   * Evaluates one source point with production CPA-MM and a matched pure-water state.
   *
   * @param reference source point
   * @param calibration whether the point belongs to the frozen calibration set
   * @return evaluated state and decomposition terms
   */
  private static State evaluate(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference,
      boolean calibration) {
    KClCO2CPAMMDielectricRuleAssessmentTest.Result model = KClCO2CPAMMDielectricRuleAssessmentTest.calculate(reference,
        PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE, CO2_FEED_MOLES);
    KClCO2CPAMMDielectricRuleAssessmentTest.Result pureWater = KClCO2CPAMMDielectricRuleAssessmentTest.calculate(
        reference.withoutSalt(), PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE, model.co2FeedMoles);
    double sourceMoleFraction = reference.sourceCo2MolePercent / 100.0;
    double sourceMolality = sourceMoleFraction / (1.0 - sourceMoleFraction) / WATER_MOLAR_MASS_KG_PER_MOL;
    double kclMolality = reference.kclMassFractionPercent / (100.0 - reference.kclMassFractionPercent)
        / KCL_MOLAR_MASS_KG_PER_MOL;
    assertTrue(sourceMolality > 0.0, reference.pointId + " positive source loading");
    double modelMolality = molalityFromSaltFreeMolePercent(model.co2MolePercent);
    double pureWaterMolality = molalityFromSaltFreeMolePercent(pureWater.co2MolePercent);
    assertTrue(modelMolality > 0.0, reference.pointId + " positive model loading");
    assertTrue(pureWaterMolality > 0.0, reference.pointId + " positive matched pure-water loading");
    assertTrue(model.componentBalanceResidualMol <= 1.0e-10, reference.pointId + " component closure");
    assertTrue(model.molecularLogFugacityResidual < 1.0e-8, reference.pointId + " fugacity closure");
    assertTrue(pureWater.componentBalanceResidualMol <= 1.0e-10, reference.pointId + " pure-water component closure");
    assertTrue(pureWater.molecularLogFugacityResidual < 1.0e-8, reference.pointId + " pure-water fugacity closure");
    assertTrue(Math.abs(model.decompositionResidual(pureWater)) <= 1.0e-12,
        reference.pointId + " dissolved-CO2 layer identity");
    return new State(reference, calibration, sourceMolality, kclMolality, modelMolality, pureWaterMolality, model,
        pureWater);
  }

  /**
   * Converts salt-free aqueous CO2 mole percent to molality per kilogram of water.
   *
   * @param molePercent salt-free aqueous CO2 mole percent
   * @return CO2 molality in mol/kg water
   */
  private static double molalityFromSaltFreeMolePercent(double molePercent) {
    double fraction = molePercent / 100.0;
    return fraction / (1.0 - fraction) / WATER_MOLAR_MASS_KG_PER_MOL;
  }

  /**
   * Centers response and predictors within source-table/temperature blocks.
   *
   * @param states evaluated states
   * @param calibration partition to center
   */
  private static void centerWithinBlocks(List<State> states, boolean calibration) {
    Map<String, List<State>> blocks = new LinkedHashMap<String, List<State>>();
    for (State state : states) {
      if (state.calibration == calibration) {
        blocks.computeIfAbsent(state.block, unused -> new ArrayList<State>()).add(state);
      }
    }
    for (List<State> block : blocks.values()) {
      double meanResponse = mean(block, 0);
      double meanLinear = mean(block, 1);
      double meanQuadratic = mean(block, 2);
      for (State state : block) {
        state.centeredResponse = state.response - meanResponse;
        state.centeredLinear = state.linearPredictor - meanLinear;
        state.centeredQuadratic = state.quadraticPredictor - meanQuadratic;
      }
    }
  }

  /**
   * Returns one block mean.
   *
   * @param states states in one block
   * @param selector zero for response, one for linear predictor, two for quadratic predictor
   * @return arithmetic mean
   */
  private static double mean(List<State> states, int selector) {
    double sum = 0.0;
    for (State state : states) {
      if (selector == 0) {
        sum += state.response;
      } else if (selector == 1) {
        sum += state.linearPredictor;
      } else {
        sum += state.quadraticPredictor;
      }
    }
    return sum / states.size();
  }

  /**
   * Fits the predeclared centered kernel by ordinary least squares.
   *
   * @param states centered calibration and holdout states
   * @param quadratic include the quadratic salt-pair kernel
   * @return fit diagnostics without production activation
   */
  private static Fit fit(List<State> states, boolean quadratic) {
    double xx = 0.0;
    double xz = 0.0;
    double zz = 0.0;
    double xy = 0.0;
    double zy = 0.0;
    for (State state : states) {
      if (state.calibration) {
        xx += state.centeredLinear * state.centeredLinear;
        xz += state.centeredLinear * state.centeredQuadratic;
        zz += state.centeredQuadratic * state.centeredQuadratic;
        xy += state.centeredLinear * state.centeredResponse;
        zy += state.centeredQuadratic * state.centeredResponse;
      }
    }
    double linearCoefficient;
    double quadraticCoefficient = 0.0;
    double inverse00;
    double inverse11 = Double.NaN;
    double inverse01 = Double.NaN;
    double conditionNumber = 1.0;
    if (quadratic) {
      double determinant = xx * zz - xz * xz;
      assertTrue(determinant > 0.0, "two-kernel normal matrix must be positive definite");
      inverse00 = zz / determinant;
      inverse11 = xx / determinant;
      inverse01 = -xz / determinant;
      linearCoefficient = inverse00 * xy + inverse01 * zy;
      quadraticCoefficient = inverse01 * xy + inverse11 * zy;
      double trace = xx + zz;
      double discriminant = Math.sqrt((xx - zz) * (xx - zz) + 4.0 * xz * xz);
      double largest = 0.5 * (trace + discriminant);
      double smallest = 0.5 * (trace - discriminant);
      conditionNumber = Math.sqrt(largest / smallest);
    } else {
      assertTrue(xx > 0.0, "linear-kernel design must have nonzero loading span");
      inverse00 = 1.0 / xx;
      linearCoefficient = xy / xx;
    }

    int calibrationStates = count(states, true);
    int calibrationBlocks = blockCount(states, true);
    int parameterCount = quadratic ? 2 : 1;
    int degreesOfFreedom = calibrationStates - calibrationBlocks - parameterCount;
    double calibrationSse = 0.0;
    double calibrationBaselineSse = 0.0;
    double holdoutSse = 0.0;
    double holdoutBaselineSse = 0.0;
    int holdoutImproved = 0;
    for (State state : states) {
      double candidate = candidateResidual(state, linearCoefficient, quadraticCoefficient);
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
    double linearStandardError = Math.sqrt(variance * inverse00);
    double quadraticStandardError = quadratic ? Math.sqrt(variance * inverse11) : Double.NaN;
    double correlation = quadratic ? inverse01 / Math.sqrt(inverse00 * inverse11) : Double.NaN;
    int aiccParameters = calibrationBlocks + parameterCount;
    double aicc = calibrationStates * Math.log(calibrationSse / calibrationStates) + 2.0 * aiccParameters
        + 2.0 * aiccParameters * (aiccParameters + 1.0) / (calibrationStates - aiccParameters - 1.0);
    return new Fit(quadratic ? "LINEAR_PLUS_QUADRATIC" : "LINEAR_SALT", calibrationStates, calibrationBlocks,
        parameterCount, degreesOfFreedom, linearCoefficient, linearStandardError, quadraticCoefficient,
        quadraticStandardError, correlation, conditionNumber, Math.sqrt(calibrationBaselineSse / calibrationStates),
        Math.sqrt(calibrationSse / calibrationStates), Math.sqrt(holdoutBaselineSse / count(states, false)),
        Math.sqrt(holdoutSse / count(states, false)), holdoutImproved, aicc);
  }

  /**
   * Calculates one centered candidate residual.
   *
   * @param state evaluated state
   * @param linearCoefficient fitted linear coefficient
   * @param quadraticCoefficient fitted quadratic coefficient
   * @return centered residual
   */
  private static double candidateResidual(State state, double linearCoefficient, double quadraticCoefficient) {
    return state.centeredResponse - linearCoefficient * state.centeredLinear
        - quadraticCoefficient * state.centeredQuadratic;
  }

  /**
   * Counts states in one frozen partition.
   *
   * @param states evaluated states
   * @param calibration partition to count
   * @return state count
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
   * Counts source-table/temperature blocks in one frozen partition.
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
   * Requires finite regression diagnostics.
   *
   * @param fit fit to check
   */
  private static void assertFinite(Fit fit) {
    assertTrue(Double.isFinite(fit.linearCoefficient));
    assertTrue(Double.isFinite(fit.linearStandardError));
    assertTrue(Double.isFinite(fit.conditionNumber));
    assertTrue(Double.isFinite(fit.calibrationCandidateRmse));
    assertTrue(Double.isFinite(fit.holdoutCandidateRmse));
    assertTrue(Double.isFinite(fit.aicc));
    if (fit.parameterCount == 2) {
      assertTrue(Double.isFinite(fit.quadraticCoefficient));
      assertTrue(Double.isFinite(fit.quadraticStandardError));
      assertTrue(Double.isFinite(fit.parameterCorrelation));
    }
  }

  /**
   * Serializes one evaluated state.
   *
   * @param state evaluated state
   * @param linear linear-kernel fit
   * @param combined linear-plus-quadratic fit
   * @return CSV row
   */
  private static String stateRow(State state, Fit linear, Fit combined) {
    Object[] row = emptyRow();
    row[0] = "STATE";
    row[1] = state.reference.pointId;
    row[2] = state.calibration ? "CALIBRATION_A11_A13" : "HOLDOUT_A12";
    row[3] = state.reference.sourceTable;
    row[4] = state.reference.temperatureK;
    row[5] = state.reference.kclMassFractionPercent;
    row[6] = state.reference.totalPressureMpa;
    row[7] = state.sourceMolality;
    row[8] = state.modelMolality;
    row[9] = state.pureWaterMolality;
    row[10] = state.response;
    row[11] = state.centeredResponse;
    row[12] = state.centeredLinear;
    row[13] = state.centeredQuadratic;
    row[14] = candidateResidual(state, linear.linearCoefficient, 0.0);
    row[15] = candidateResidual(state, combined.linearCoefficient, combined.quadraticCoefficient);
    row[16] = state.model.waterActivity;
    row[17] = state.pureWater.waterActivity;
    row[18] = state.model.co2FugacityBara;
    row[19] = state.pureWater.co2FugacityBara;
    row[20] = Math.log(state.model.co2MolePercent / state.pureWater.co2MolePercent);
    row[21] = Math.log(state.model.co2FugacityBara / state.pureWater.co2FugacityBara);
    row[22] = Math.log(state.model.effectiveFOverXBara() / state.pureWater.effectiveFOverXBara());
    row[23] = state.model.decompositionResidual(state.pureWater);
    row[24] = "SystemElectrolyteCPAMM_MOLAR_AVERAGE";
    return csv(row);
  }

  /**
   * Serializes one fit summary.
   *
   * @param fit fit diagnostics
   * @return CSV row
   */
  private static String fitRow(Fit fit) {
    Object[] row = emptyRow();
    row[0] = "FIT";
    row[2] = "CALIBRATION_A11_A13_HOLDOUT_A12";
    row[24] = "SystemElectrolyteCPAMM_MOLAR_AVERAGE";
    row[25] = fit.name;
    row[26] = fit.calibrationStates;
    row[27] = fit.calibrationBlocks;
    row[28] = fit.parameterCount;
    row[29] = fit.degreesOfFreedom;
    row[30] = fit.linearCoefficient;
    row[31] = fit.linearStandardError;
    if (fit.parameterCount == 2) {
      row[32] = fit.quadraticCoefficient;
      row[33] = fit.quadraticStandardError;
      row[34] = fit.parameterCorrelation;
    }
    row[35] = fit.conditionNumber;
    row[36] = fit.calibrationBaselineRmse;
    row[37] = fit.calibrationCandidateRmse;
    row[38] = fit.holdoutBaselineRmse;
    row[39] = fit.holdoutCandidateRmse;
    row[40] = fit.holdoutImproved;
    row[41] = fit.aicc;
    return csv(row);
  }

  /**
   * Serializes the frozen-holdout comparison.
   *
   * @param linear linear-kernel fit
   * @param combined linear-plus-quadratic fit
   * @return CSV row
   */
  private static String comparisonRow(Fit linear, Fit combined) {
    String comparison = String.format(Locale.ROOT,
        "delta_AICc_combined_minus_linear=%.12g;holdout_RMSE_linear=%.12g;"
            + "holdout_RMSE_combined=%.12g;scientific_disposition_pending_exact_head_artifact",
        combined.aicc - linear.aicc, linear.holdoutCandidateRmse, combined.holdoutCandidateRmse);
    Object[] row = emptyRow();
    row[0] = "COMPARISON";
    row[2] = "FROZEN_A12_HOLDOUT";
    row[42] = comparison;
    return csv(row);
  }

  /**
   * Allocates one empty report row.
   *
   * @return 43 empty columns
   */
  private static Object[] emptyRow() {
    Object[] row = new Object[43];
    Arrays.fill(row, "");
    return row;
  }

  /**
   * Joins report values without locale-dependent formatting.
   *
   * @param values report values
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

  private static final class State {
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference;
    private final boolean calibration;
    private final String block;
    private final double sourceMolality;
    private final double modelMolality;
    private final double pureWaterMolality;
    private final KClCO2CPAMMDielectricRuleAssessmentTest.Result model;
    private final KClCO2CPAMMDielectricRuleAssessmentTest.Result pureWater;
    private final double response;
    private final double linearPredictor;
    private final double quadraticPredictor;
    private double centeredResponse;
    private double centeredLinear;
    private double centeredQuadratic;

    private State(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference, boolean calibration,
        double sourceMolality, double kclMolality, double modelMolality, double pureWaterMolality,
        KClCO2CPAMMDielectricRuleAssessmentTest.Result model,
        KClCO2CPAMMDielectricRuleAssessmentTest.Result pureWater) {
      this.reference = reference;
      this.calibration = calibration;
      this.block = reference.sourceTable + "@" + reference.temperatureK;
      this.sourceMolality = sourceMolality;
      this.modelMolality = modelMolality;
      this.pureWaterMolality = pureWaterMolality;
      this.model = model;
      this.pureWater = pureWater;
      this.response = Math.log(modelMolality / sourceMolality);
      this.linearPredictor = 2.0 * sourceMolality * kclMolality;
      this.quadraticPredictor = this.linearPredictor * kclMolality;
    }
  }

  private static final class Fit {
    private final String name;
    private final int calibrationStates;
    private final int calibrationBlocks;
    private final int parameterCount;
    private final int degreesOfFreedom;
    private final double linearCoefficient;
    private final double linearStandardError;
    private final double quadraticCoefficient;
    private final double quadraticStandardError;
    private final double parameterCorrelation;
    private final double conditionNumber;
    private final double calibrationBaselineRmse;
    private final double calibrationCandidateRmse;
    private final double holdoutBaselineRmse;
    private final double holdoutCandidateRmse;
    private final int holdoutImproved;
    private final double aicc;

    private Fit(String name, int calibrationStates, int calibrationBlocks, int parameterCount, int degreesOfFreedom,
        double linearCoefficient, double linearStandardError, double quadraticCoefficient,
        double quadraticStandardError, double parameterCorrelation, double conditionNumber,
        double calibrationBaselineRmse, double calibrationCandidateRmse, double holdoutBaselineRmse,
        double holdoutCandidateRmse, int holdoutImproved, double aicc) {
      this.name = name;
      this.calibrationStates = calibrationStates;
      this.calibrationBlocks = calibrationBlocks;
      this.parameterCount = parameterCount;
      this.degreesOfFreedom = degreesOfFreedom;
      this.linearCoefficient = linearCoefficient;
      this.linearStandardError = linearStandardError;
      this.quadraticCoefficient = quadraticCoefficient;
      this.quadraticStandardError = quadraticStandardError;
      this.parameterCorrelation = parameterCorrelation;
      this.conditionNumber = conditionNumber;
      this.calibrationBaselineRmse = calibrationBaselineRmse;
      this.calibrationCandidateRmse = calibrationCandidateRmse;
      this.holdoutBaselineRmse = holdoutBaselineRmse;
      this.holdoutCandidateRmse = holdoutCandidateRmse;
      this.holdoutImproved = holdoutImproved;
      this.aicc = aicc;
    }
  }
}
