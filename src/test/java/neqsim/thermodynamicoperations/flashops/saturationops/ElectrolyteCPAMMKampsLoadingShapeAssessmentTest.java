package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests whether a physically extensive linear-salt loading response transfers across the complete
 * independent Kamps KCl families in the current CPA-MM formulation.
 *
 * @author OpenAI
 * @version 1.0
 */
class ElectrolyteCPAMMKampsLoadingShapeAssessmentTest {
  private static final String OUTPUT =
      "target/electrolyte-cpa-mm-kamps-loading-shape-assessment.csv";
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final int COLUMNS = 50;

  /**
   * Fits either Kamps salt family and transfers without refit to the reciprocal family.
   *
   * <p>The candidate equation is
   * {@code A_corr^E/(RT)=L*n_CO2^2*(n_K+n_Cl)/(2*(M_w*n_water)^2)}. It is
   * degree-one homogeneous and gives
   * {@code mu_CO2,corr^E/(RT)=2*L*m_CO2*m_KCl}; the correction vanishes at
   * neutral-solute infinite dilution. This assessment estimates only the source-state response.
   * It does not implement or activate the equation or a coefficient.</p>
   *
   * @throws Exception if a source fixture, model calculation, or report operation fails
   */
  @Tag("slow")
  @Test
  void reciprocalSaltFamiliesDiscriminateLinearSaltLoadingResponse() throws Exception {
    List<KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint> source =
        KClCO2Kamps2007IndependentTransferAssessmentTest.loadSource();
    List<State> states = new ArrayList<State>();
    List<KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint> controls =
        new ArrayList<KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint>();

    for (KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint point : source) {
      if (point.co2Molality == 0.0) {
        controls.add(point);
      } else {
        states.add(evaluate(point));
      }
    }
    centerWithinSourceBlocks(states);
    Fit low = fit(states, "LOW");
    Fit high = fit(states, "HIGH");
    double coefficientDifferenceZ =
        Math.abs(low.coefficient - high.coefficient)
            / Math.sqrt(low.standardError * low.standardError
                + high.standardError * high.standardError);
    boolean reciprocalTransfer =
        low.holdoutCandidateRmse < low.holdoutBaselineRmse
            && high.holdoutCandidateRmse < high.holdoutBaselineRmse;
    boolean compatibleCoefficients = coefficientDifferenceZ <= 2.0;
    String disposition =
        reciprocalTransfer && compatibleCoefficients
            ? "candidate_transfers_and_coefficients_are_compatible_pending_complete_derivatives_and_frozen_holdouts"
            : "candidate_rejected_no_production_formulation_or_parameter_change";

    List<String> rows = new ArrayList<String>();
    rows.add(header());
    for (State state : states) {
      rows.add(stateRow(state, low, high));
    }
    for (KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint control : controls) {
      rows.add(controlRow(control));
    }
    rows.add(fitRow(low));
    rows.add(fitRow(high));
    rows.add(comparisonRow(coefficientDifferenceZ, disposition));

    assertEquals(102, source.size(), "complete ThermoML source");
    assertEquals(98, states.size(), "all positive-loading Kamps states");
    assertEquals(4, controls.size(), "zero-CO2 vapor-pressure controls");
    assertEquals(14, blockCount(states), "seven temperatures and two KCl families");
    assertEquals(105, rows.size() - 1, "stable assessment row count");
    assertTrue(Double.isFinite(coefficientDifferenceZ), "finite reciprocal coefficient comparison");
    for (String row : rows) {
      assertEquals(COLUMNS, row.split(",", -1).length, "stable evidence schema");
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
  }

  /** Evaluates one source state and its matched pure-water control. */
  private static State evaluate(
      KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint point) {
    Result brine = solve(point.temperatureK, point.totalPressureKpa / 100.0, point.kclMolality);
    Result pure = solve(point.temperatureK, point.totalPressureKpa / 100.0, 0.0);
    double residual = Math.log(brine.co2Molality / point.co2Molality);
    double logDissolved = Math.log(brine.co2Molality / pure.co2Molality);
    double logGuest = Math.log(brine.guestFugacityBara / pure.guestFugacityBara);
    double logEffective = Math.log(brine.effectiveFOverXBara / pure.effectiveFOverXBara);
    double identity = logDissolved - (logGuest - logEffective);
    assertTrue(Math.abs(identity) < 1.0e-12, point.pointId + " layer identity");
    return new State(
        point,
        brine,
        pure,
        residual,
        2.0 * point.co2Molality * point.kclMolality,
        logDissolved,
        logGuest,
        logEffective,
        identity);
  }

  /** Solves one CPA-MM CO2-water-KCl state on a one-kilogram aqueous-water basis. */
  private static Result solve(double temperatureK, double pressureBara, double kclMolality) {
    long start = System.nanoTime();
    double waterFeedMoles = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL;
    for (int iteration = 0; iteration < 20; iteration++) {
      SystemInterface fluid = new SystemElectrolyteCPAMM(temperatureK, pressureBara);
      fluid.addComponent("CO2", CO2_FEED_MOLES);
      fluid.addComponent("water", waterFeedMoles);
      if (kclMolality > 0.0) {
        fluid.addComponent("K+", kclMolality);
        fluid.addComponent("Cl-", kclMolality);
      }
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), "CPA-MM aqueous phase");
      PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
      double waterMoles = aqueous.getComponent("water").getNumberOfMolesInPhase();
      double waterCorrection = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL - waterMoles;
      if (Math.abs(waterCorrection * WATER_MOLAR_MASS_KG_PER_MOL) > 1.0e-8) {
        waterFeedMoles += waterCorrection;
        continue;
      }

      PhaseInterface guest = mostCo2RichNonaqueousPhase(fluid);
      double co2Moles = aqueous.getComponent("CO2").getNumberOfMolesInPhase();
      double co2Molality = co2Moles / (waterMoles * WATER_MOLAR_MASS_KG_PER_MOL);
      double molecularFraction = co2Moles / (co2Moles + waterMoles);
      int water = aqueous.getComponent("water").getComponentNumber();
      double waterActivity =
          aqueous.getComponent("water").getx() * aqueous.getActivityCoefficient(water);
      double guestFugacity = guest.getFugacity("CO2");
      double effectiveFOverX = guestFugacity / molecularFraction;
      double componentResidual =
          maximumComponentBalanceResidual(fluid, waterFeedMoles, kclMolality);
      double chargeResidual = 0.0;
      if (kclMolality > 0.0) {
        chargeResidual =
            Math.abs(
                aqueous.getComponent("K+").getNumberOfMolesInPhase()
                    - aqueous.getComponent("Cl-").getNumberOfMolesInPhase());
      }
      double logFugacityResidual =
          Math.abs(Math.log(aqueous.getFugacity("CO2") / guestFugacity));
      assertTrue(componentResidual < 1.0e-8, "CPA-MM component closure");
      assertTrue(chargeResidual < 1.0e-10, "CPA-MM charge closure");
      assertTrue(logFugacityResidual < 1.0e-8, "CPA-MM molecular fugacity closure");
      assertTrue(Double.isFinite(co2Molality) && co2Molality > 0.0, "finite dissolved CO2");
      assertTrue(Double.isFinite(waterActivity) && waterActivity > 0.0, "finite water activity");
      return new Result(
          co2Molality,
          waterActivity,
          guestFugacity,
          effectiveFOverX,
          componentResidual,
          chargeResidual,
          logFugacityResidual,
          phaseTypes(fluid),
          (System.nanoTime() - start) / 1.0e6);
    }
    throw new AssertionError("CPA-MM aqueous-water inventory iteration did not converge");
  }

  /** Selects the most CO2-rich nonaqueous reservoir. */
  private static PhaseInterface mostCo2RichNonaqueousPhase(SystemInterface fluid) {
    PhaseInterface selected = null;
    double maximum = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      if (candidate.getType() != PhaseType.AQUEOUS
          && candidate.hasComponent("CO2")
          && candidate.getComponent("CO2").getx() > maximum) {
        selected = candidate;
        maximum = candidate.getComponent("CO2").getx();
      }
    }
    assertNotNull(selected, "CPA-MM nonaqueous CO2 reservoir");
    return selected;
  }

  /** Returns the maximum feed-versus-phase component inventory residual. */
  private static double maximumComponentBalanceResidual(
      SystemInterface fluid, double waterMoles, double kclMolality) {
    double maximum = 0.0;
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      String name = fluid.getPhase(0).getComponent(component).getComponentName();
      double expected;
      if ("CO2".equals(name)) {
        expected = CO2_FEED_MOLES;
      } else if ("water".equals(name)) {
        expected = waterMoles;
      } else if ("K+".equals(name) || "Cl-".equals(name)) {
        expected = kclMolality;
      } else {
        expected = 0.0;
      }
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getPhase(phase).getComponent(component).getNumberOfMolesInPhase();
      }
      maximum = Math.max(maximum, Math.abs(recovered - expected));
    }
    return maximum;
  }

  /** Returns a stable phase-type inventory. */
  private static String phaseTypes(SystemInterface fluid) {
    StringBuilder result = new StringBuilder();
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      if (result.length() > 0) {
        result.append('+');
      }
      result.append(fluid.getPhase(phase).getType());
    }
    return result.toString();
  }

  /** Centers the response and equation predictor within each temperature and salt-family block. */
  private static void centerWithinSourceBlocks(List<State> states) {
    Map<String, List<State>> blocks = new LinkedHashMap<String, List<State>>();
    for (State state : states) {
      List<State> block = blocks.get(state.block);
      if (block == null) {
        block = new ArrayList<State>();
        blocks.put(state.block, block);
      }
      block.add(state);
    }
    for (List<State> block : blocks.values()) {
      double meanResponse = 0.0;
      double meanPredictor = 0.0;
      for (State state : block) {
        meanResponse += state.response;
        meanPredictor += state.predictor;
      }
      meanResponse /= block.size();
      meanPredictor /= block.size();
      for (State state : block) {
        state.centeredResponse = state.response - meanResponse;
        state.centeredPredictor = state.predictor - meanPredictor;
      }
    }
  }

  /** Fits one constant Helmholtz coefficient on one source family. */
  private static Fit fit(List<State> states, String calibrationFamily) {
    String holdoutFamily = "LOW".equals(calibrationFamily) ? "HIGH" : "LOW";
    double xx = 0.0;
    double xy = 0.0;
    int calibrationCount = 0;
    int holdoutCount = 0;
    for (State state : states) {
      if (calibrationFamily.equals(state.point.kclLevel)) {
        xx += state.centeredPredictor * state.centeredPredictor;
        xy += state.centeredPredictor * state.centeredResponse;
        calibrationCount++;
      } else {
        holdoutCount++;
      }
    }
    assertTrue(xx > 0.0, calibrationFamily + " nonzero candidate response");
    double coefficient = xy / xx;
    double calibrationBaselineSquares = 0.0;
    double calibrationCandidateSquares = 0.0;
    double holdoutBaselineSquares = 0.0;
    double holdoutCandidateSquares = 0.0;
    int holdoutImproved = 0;
    for (State state : states) {
      double candidate = state.centeredResponse - coefficient * state.centeredPredictor;
      if (calibrationFamily.equals(state.point.kclLevel)) {
        calibrationBaselineSquares += state.centeredResponse * state.centeredResponse;
        calibrationCandidateSquares += candidate * candidate;
      } else {
        holdoutBaselineSquares += state.centeredResponse * state.centeredResponse;
        holdoutCandidateSquares += candidate * candidate;
        if (Math.abs(candidate) < Math.abs(state.centeredResponse)) {
          holdoutImproved++;
        }
      }
    }
    int calibrationBlocks = familyBlockCount(states, calibrationFamily);
    int degreesOfFreedom = calibrationCount - calibrationBlocks - 1;
    assertTrue(degreesOfFreedom > 0, calibrationFamily + " positive fit degrees of freedom");
    double standardError =
        Math.sqrt((calibrationCandidateSquares / degreesOfFreedom) / xx);
    return new Fit(
        calibrationFamily,
        holdoutFamily,
        coefficient,
        standardError,
        calibrationCount,
        holdoutCount,
        Math.sqrt(calibrationBaselineSquares / calibrationCount),
        Math.sqrt(calibrationCandidateSquares / calibrationCount),
        Math.sqrt(holdoutBaselineSquares / holdoutCount),
        Math.sqrt(holdoutCandidateSquares / holdoutCount),
        holdoutImproved,
        correctedAkaike(calibrationCount, calibrationBlocks, calibrationBaselineSquares),
        correctedAkaike(calibrationCount, calibrationBlocks + 1, calibrationCandidateSquares));
  }

  /** Counts distinct source blocks. */
  private static int blockCount(List<State> states) {
    Map<String, Boolean> blocks = new LinkedHashMap<String, Boolean>();
    for (State state : states) {
      blocks.put(state.block, Boolean.TRUE);
    }
    return blocks.size();
  }

  /** Counts distinct blocks in one salt family. */
  private static int familyBlockCount(List<State> states, String family) {
    Map<String, Boolean> blocks = new LinkedHashMap<String, Boolean>();
    for (State state : states) {
      if (family.equals(state.point.kclLevel)) {
        blocks.put(state.block, Boolean.TRUE);
      }
    }
    return blocks.size();
  }

  /** Returns corrected Akaike information criterion up to the common Gaussian constant. */
  private static double correctedAkaike(int observations, int parameters, double sumSquares) {
    double aic = observations * Math.log(sumSquares / observations) + 2.0 * parameters;
    return aic
        + 2.0 * parameters * (parameters + 1.0)
            / (observations - parameters - 1.0);
  }

  /** Returns the stable evidence header. */
  private static String header() {
    return "record_type,point_id,partition,nominal_temperature_K,temperature_K,kcl_level,"
        + "kcl_molality_mol_per_kg_water,source_co2_molality_mol_per_kg_water,total_pressure_kPa,"
        + "model_co2_molality_mol_per_kg_water,matched_pure_water_co2_molality_mol_per_kg_water,"
        + "baseline_log_residual,centered_log_residual,linear_salt_predictor,centered_linear_salt_predictor,"
        + "candidate_residual_low_family_fit,candidate_residual_high_family_fit,water_activity,"
        + "matched_pure_water_activity,water_activity_delta,guest_co2_fugacity_bara,"
        + "matched_guest_co2_fugacity_bara,log_guest_fugacity_ratio,effective_f_over_x_bara,"
        + "matched_effective_f_over_x_bara,log_effective_f_over_x_ratio,log_dissolved_co2_ratio,"
        + "decomposition_identity_residual,component_balance_residual_mol,charge_balance_residual_mol,"
        + "molecular_log_fugacity_residual,phase_types,elapsed_milliseconds,calibration_family,"
        + "holdout_family,coefficient,coefficient_standard_error,calibration_count,holdout_count,"
        + "calibration_baseline_rmse,calibration_candidate_rmse,holdout_baseline_rmse,"
        + "holdout_candidate_rmse,holdout_improved_count,baseline_aicc,candidate_aicc,"
        + "coefficient_difference_z,disposition,candidate_equation,source_role";
  }

  /** Formats one source/model state. */
  private static String stateRow(State state, Fit low, Fit high) {
    Object[] row = emptyRow();
    row[0] = "STATE";
    row[1] = state.point.pointId;
    row[2] = state.point.kclLevel + "_SOURCE_FAMILY";
    row[3] = state.point.nominalTemperatureK;
    row[4] = state.point.temperatureK;
    row[5] = state.point.kclLevel;
    row[6] = state.point.kclMolality;
    row[7] = state.point.co2Molality;
    row[8] = state.point.totalPressureKpa;
    row[9] = state.brine.co2Molality;
    row[10] = state.pure.co2Molality;
    row[11] = state.response;
    row[12] = state.centeredResponse;
    row[13] = state.predictor;
    row[14] = state.centeredPredictor;
    row[15] = state.centeredResponse - low.coefficient * state.centeredPredictor;
    row[16] = state.centeredResponse - high.coefficient * state.centeredPredictor;
    row[17] = state.brine.waterActivity;
    row[18] = state.pure.waterActivity;
    row[19] = state.brine.waterActivity - state.pure.waterActivity;
    row[20] = state.brine.guestFugacityBara;
    row[21] = state.pure.guestFugacityBara;
    row[22] = state.logGuest;
    row[23] = state.brine.effectiveFOverXBara;
    row[24] = state.pure.effectiveFOverXBara;
    row[25] = state.logEffective;
    row[26] = state.logDissolved;
    row[27] = state.identityResidual;
    row[28] = state.brine.componentResidual;
    row[29] = state.brine.chargeResidual;
    row[30] = state.brine.logFugacityResidual;
    row[31] = state.brine.phaseTypes;
    row[32] = state.brine.elapsedMilliseconds + state.pure.elapsedMilliseconds;
    row[49] = "independent_kamps2007_single_salt_loading_state";
    return csv(row);
  }

  /** Formats one zero-loading source control. */
  private static String controlRow(
      KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint point) {
    Object[] row = emptyRow();
    row[0] = "SOURCE_CONTROL";
    row[1] = point.pointId;
    row[2] = "ZERO_CO2_CONTROL";
    row[3] = point.nominalTemperatureK;
    row[4] = point.temperatureK;
    row[5] = point.kclLevel;
    row[6] = point.kclMolality;
    row[7] = point.co2Molality;
    row[8] = point.totalPressureKpa;
    row[47] = "zero_co2_vapor_pressure_control_excluded_from_log_fit";
    row[49] = "independent_kamps2007_source_control";
    return csv(row);
  }

  /** Formats one reciprocal fit summary. */
  private static String fitRow(Fit fit) {
    Object[] row = emptyRow();
    row[0] = "FIT";
    row[2] = "RECIPROCAL_FAMILY_IDENTIFICATION";
    row[33] = fit.calibrationFamily;
    row[34] = fit.holdoutFamily;
    row[35] = fit.coefficient;
    row[36] = fit.standardError;
    row[37] = fit.calibrationCount;
    row[38] = fit.holdoutCount;
    row[39] = fit.calibrationBaselineRmse;
    row[40] = fit.calibrationCandidateRmse;
    row[41] = fit.holdoutBaselineRmse;
    row[42] = fit.holdoutCandidateRmse;
    row[43] = fit.holdoutImproved;
    row[44] = fit.baselineAicc;
    row[45] = fit.candidateAicc;
    row[48] =
        "A_corr_over_RT=L*nCO2^2*(nK+nCl)/(2*(Mw*nWater)^2);"
            + "muCO2_corr_over_RT=2*L*mCO2*mKCl";
    row[49] = "calibration_one_kamps_family_holdout_reciprocal_family";
    return csv(row);
  }

  /** Formats the predeclared transfer and compatibility decision. */
  private static String comparisonRow(double coefficientDifferenceZ, String disposition) {
    Object[] row = emptyRow();
    row[0] = "COMPARISON";
    row[2] = "RECIPROCAL_TRANSFER_AND_COEFFICIENT_COMPATIBILITY";
    row[46] = coefficientDifferenceZ;
    row[47] = disposition;
    row[48] =
        "A_corr_over_RT=L*nCO2^2*(nK+nCl)/(2*(Mw*nWater)^2);"
            + "muCO2_corr_over_RT=2*L*mCO2*mKCl";
    row[49] = "predeclared_scientific_disposition";
    return csv(row);
  }

  /** Returns one empty evidence row. */
  private static Object[] emptyRow() {
    Object[] row = new Object[COLUMNS];
    for (int index = 0; index < row.length; index++) {
      row[index] = "";
    }
    return row;
  }

  /** Converts values to a locale-independent CSV row. */
  private static String csv(Object... values) {
    List<String> fields = new ArrayList<String>();
    for (Object value : values) {
      fields.add(value == null ? "" : String.format(Locale.ROOT, "%s", value));
    }
    return String.join(",", fields);
  }

  /** One converged model result. */
  private static final class Result {
    private final double co2Molality;
    private final double waterActivity;
    private final double guestFugacityBara;
    private final double effectiveFOverXBara;
    private final double componentResidual;
    private final double chargeResidual;
    private final double logFugacityResidual;
    private final String phaseTypes;
    private final double elapsedMilliseconds;

    private Result(
        double co2Molality,
        double waterActivity,
        double guestFugacityBara,
        double effectiveFOverXBara,
        double componentResidual,
        double chargeResidual,
        double logFugacityResidual,
        String phaseTypes,
        double elapsedMilliseconds) {
      this.co2Molality = co2Molality;
      this.waterActivity = waterActivity;
      this.guestFugacityBara = guestFugacityBara;
      this.effectiveFOverXBara = effectiveFOverXBara;
      this.componentResidual = componentResidual;
      this.chargeResidual = chargeResidual;
      this.logFugacityResidual = logFugacityResidual;
      this.phaseTypes = phaseTypes;
      this.elapsedMilliseconds = elapsedMilliseconds;
    }
  }

  /** One source state with block-centered response variables. */
  private static final class State {
    private final KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint point;
    private final String block;
    private final Result brine;
    private final Result pure;
    private final double response;
    private final double predictor;
    private final double logDissolved;
    private final double logGuest;
    private final double logEffective;
    private final double identityResidual;
    private double centeredResponse;
    private double centeredPredictor;

    private State(
        KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint point,
        Result brine,
        Result pure,
        double response,
        double predictor,
        double logDissolved,
        double logGuest,
        double logEffective,
        double identityResidual) {
      this.point = point;
      this.block =
          String.format(Locale.ROOT, "%.2f-%s", point.nominalTemperatureK, point.kclLevel);
      this.brine = brine;
      this.pure = pure;
      this.response = response;
      this.predictor = predictor;
      this.logDissolved = logDissolved;
      this.logGuest = logGuest;
      this.logEffective = logEffective;
      this.identityResidual = identityResidual;
    }
  }

  /** One reciprocal-family coefficient and transfer summary. */
  private static final class Fit {
    private final String calibrationFamily;
    private final String holdoutFamily;
    private final double coefficient;
    private final double standardError;
    private final int calibrationCount;
    private final int holdoutCount;
    private final double calibrationBaselineRmse;
    private final double calibrationCandidateRmse;
    private final double holdoutBaselineRmse;
    private final double holdoutCandidateRmse;
    private final int holdoutImproved;
    private final double baselineAicc;
    private final double candidateAicc;

    private Fit(
        String calibrationFamily,
        String holdoutFamily,
        double coefficient,
        double standardError,
        int calibrationCount,
        int holdoutCount,
        double calibrationBaselineRmse,
        double calibrationCandidateRmse,
        double holdoutBaselineRmse,
        double holdoutCandidateRmse,
        int holdoutImproved,
        double baselineAicc,
        double candidateAicc) {
      this.calibrationFamily = calibrationFamily;
      this.holdoutFamily = holdoutFamily;
      this.coefficient = coefficient;
      this.standardError = standardError;
      this.calibrationCount = calibrationCount;
      this.holdoutCount = holdoutCount;
      this.calibrationBaselineRmse = calibrationBaselineRmse;
      this.calibrationCandidateRmse = calibrationCandidateRmse;
      this.holdoutBaselineRmse = holdoutBaselineRmse;
      this.holdoutCandidateRmse = holdoutCandidateRmse;
      this.holdoutImproved = holdoutImproved;
      this.baselineAicc = baselineAicc;
      this.candidateAicc = candidateAicc;
    }
  }
}
