package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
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

/**
 * Tests the existing CO2-ion Furst block against the independent Markham-Kobe KCl family.
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2MarkhamKobeFurstScaleAssessmentTest {
  private static final String RESOURCE = "/data/chemistry_benchmarks/co2_kcl_solubility_markham_kobe1941.csv";
  private static final String OUTPUT = "target/co2-kcl-markham-kobe1941-furst-scale-assessment.csv";
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double SOURCE_CO2_PARTIAL_PRESSURE_BARA = 1.01325;
  private static final double PARTIAL_PRESSURE_TOLERANCE_BARA = 1.0e-7;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final double[] FURST_SCALES = {0.0, 0.5, 1.0};
  private static final int MAX_PRESSURE_ITERATIONS = 10;

  /**
   * Evaluates zero, half and production Furst scales without fitting or activating a parameter.
   *
   * @throws Exception if the source fixture, model calculation or report operation fails
   */
  @Tag("slow")
  @Test
  void independentLowPressureFamilyDiscriminatesExistingFurstBlockWithoutFitting() throws Exception {
    List<SourcePoint> points = loadPoints();
    Map<Double, MatchedState> pureWaterByTemperature = new LinkedHashMap<Double, MatchedState>();
    Map<Double, Summary> summaries = new LinkedHashMap<Double, Summary>();
    List<EvaluatedPoint> evaluated = new ArrayList<EvaluatedPoint>();
    for (double scale : FURST_SCALES) {
      summaries.put(scale, new Summary(scale));
    }

    for (SourcePoint point : points) {
      MatchedState pureWater = pureWaterByTemperature.get(point.temperatureK);
      if (pureWater == null) {
        pureWater = solveAtSourcePartialPressure(point.pointId + "-PURE", point.temperatureK, 0.0, 1.0);
        pureWaterByTemperature.put(point.temperatureK, pureWater);
      }
      double sourceRatio = point.kuenenCoefficient / point.pureWaterKuenenCoefficient;
      for (double scale : FURST_SCALES) {
        MatchedState brine = solveAtSourcePartialPressure(point.pointId, point.temperatureK, point.kclMolality, scale);
        double modelRatio = brine.result.co2Molality / pureWater.result.co2Molality;
        double logResidual = Math.log(modelRatio / sourceRatio);
        assertTrue(Math.abs(brine.result.decompositionIdentityResidual(pureWater.result)) < 1.0e-12,
            point.pointId + " dissolved-CO2 decomposition identity");
        evaluated.add(new EvaluatedPoint(point, scale, sourceRatio, modelRatio, logResidual, brine, pureWater));
        summaries.get(scale).add(point, sourceRatio, modelRatio, logResidual);
      }
    }

    Summary production = summaries.get(1.0);
    for (EvaluatedPoint point : evaluated) {
      point.productionAbsoluteResidual = production.absoluteResidualByPoint.get(point.point.pointId);
      point.improvesProduction = Math.abs(point.logResidual) < point.productionAbsoluteResidual;
    }
    for (Summary summary : summaries.values()) {
      summary.finish(points.size());
      for (SourcePoint point : points) {
        if (summary.absoluteResidualByPoint.get(point.pointId) < production.absoluteResidualByPoint
            .get(point.pointId)) {
          summary.improvedVsProduction++;
        }
      }
    }

    double bestScale = 1.0;
    for (Summary summary : summaries.values()) {
      if (summary.logRmse < summaries.get(bestScale).logRmse) {
        bestScale = summary.scale;
      }
    }
    String disposition = bestScale == 1.0 ? "production_furst_scale_retained_no_parameter_or_equation_change"
        : "sensitivity_scale_has_lower_rmse_but_breaks_onda_anchor_no_parameter_or_equation_change";

    List<String> report = new ArrayList<String>();
    report.add(header());
    for (EvaluatedPoint point : evaluated) {
      report.add(pointRow(point));
    }
    for (Summary summary : summaries.values()) {
      report.add(summaryRow(summary));
    }
    report.add(comparisonRow(bestScale, disposition));

    assertEquals(16, points.size(), "complete independent Markham-Kobe family");
    assertEquals(3, pureWaterByTemperature.size(), "matched pure-water temperatures");
    assertEquals(48, evaluated.size(), "three predeclared Furst scales for every source point");
    assertEquals(52, report.size() - 1, "stable evidence row count");
    assertEquals(0, production.monotonicViolations, "production Furst scale salting-out monotonicity");
    int columns = report.get(0).split(",", -1).length;
    for (String row : report) {
      assertEquals(columns, row.split(",", -1).length, "stable evidence schema");
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), report, StandardCharsets.UTF_8);
  }

  /** Solves one brine state at the source CO2 partial pressure and selected Furst scale. */
  private static MatchedState solveAtSourcePartialPressure(String pointId, double temperatureK, double kclMolality,
      double scale) {
    double saltMassKg = kclMolality * KCL_MOLAR_MASS_KG_PER_MOL;
    double kclMassPercent = 100.0 * saltMassKg / (1.0 + saltMassKg);
    double totalPressureBara = SOURCE_CO2_PARTIAL_PRESSURE_BARA + 0.10;
    KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result = null;
    for (int iteration = 1; iteration <= MAX_PRESSURE_ITERATIONS; iteration++) {
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference = new KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference(
          pointId, "MarkhamKobe1941", 0.0, kclMassPercent, 0.0, 0.0, 0.0, kclMolality, 0.0, 0.0, temperatureK,
          totalPressureBara / 10.0, 0.0, 0.0);
      result = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.calculateWithFurstCo2IonScale(reference,
          CO2_FEED_MOLES, scale);
      double residual = SOURCE_CO2_PARTIAL_PRESSURE_BARA - result.co2PartialPressureBara;
      if (Math.abs(residual) <= PARTIAL_PRESSURE_TOLERANCE_BARA) {
        assertTrue(result.componentBalanceResidualMol <= 1.0e-10, pointId + " component balance");
        assertTrue(result.molecularLogFugacityResidual < 1.0e-8, pointId + " molecular fugacity closure");
        return new MatchedState(totalPressureBara, iteration, result);
      }
      totalPressureBara += residual;
      assertTrue(totalPressureBara >= SOURCE_CO2_PARTIAL_PRESSURE_BARA && totalPressureBara <= 2.0,
          pointId + " bounded total-pressure solve");
    }
    assertNotNull(result);
    throw new AssertionError(pointId + " partial-pressure solve did not converge: " + result.co2PartialPressureBara);
  }

  /** Loads the source-pinned Markham-Kobe states. */
  private static List<SourcePoint> loadPoints() throws Exception {
    InputStream stream = KClCO2MarkhamKobeFurstScaleAssessmentTest.class.getResourceAsStream(RESOURCE);
    assertNotNull(stream, RESOURCE);
    List<SourcePoint> points = new ArrayList<SourcePoint>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("point_id") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        points.add(new SourcePoint(fields[0], Double.parseDouble(fields[1]), Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3]), Double.parseDouble(fields[4])));
      }
    }
    return points;
  }

  /** Returns the stable evidence header. */
  private static String header() {
    return "record_type,point_id,temperature_K,kcl_molality_mol_per_kg_water,furst_scale,"
        + "source_brine_to_water_ratio,model_brine_to_water_ratio,log_ratio_residual,"
        + "absolute_log_residual,production_absolute_log_residual,improves_production,"
        + "total_pressure_bara,co2_partial_pressure_bara,pressure_iterations,co2_molality_mol_per_kg_water,"
        + "pure_water_co2_molality_mol_per_kg_water,water_activity,co2_fugacity_bara,effective_f_over_x_bara,"
        + "phase_types,component_balance_residual_mol,molecular_log_fugacity_residual,"
        + "points,log_rmse,mean_log_residual,mean_absolute_relative_ratio_error,monotonicity_violations,"
        + "improved_vs_production,best_scale,disposition,source_role";
  }

  /** Formats one source/model sensitivity state. */
  private static String pointRow(EvaluatedPoint point) {
    Object[] row = emptyRow();
    row[0] = "SENSITIVITY_STATE";
    row[1] = point.point.pointId;
    row[2] = point.point.temperatureK;
    row[3] = point.point.kclMolality;
    row[4] = point.scale;
    row[5] = point.sourceRatio;
    row[6] = point.modelRatio;
    row[7] = point.logResidual;
    row[8] = Math.abs(point.logResidual);
    row[9] = point.productionAbsoluteResidual;
    row[10] = point.improvesProduction;
    row[11] = point.brine.totalPressureBara;
    row[12] = point.brine.result.co2PartialPressureBara;
    row[13] = point.brine.iterations;
    row[14] = point.brine.result.co2Molality;
    row[15] = point.pureWater.result.co2Molality;
    row[16] = point.brine.result.waterActivity;
    row[17] = point.brine.result.co2FugacityBara;
    row[18] = point.brine.result.effectiveFOverXBara();
    row[19] = point.brine.result.phaseTypes;
    row[20] = point.brine.result.componentBalanceResidualMol;
    row[21] = point.brine.result.molecularLogFugacityResidual;
    row[30] = "independent_markham_kobe1941_no_fit_holdout";
    return csv(row);
  }

  /** Formats one aggregate scale summary. */
  private static String summaryRow(Summary summary) {
    Object[] row = emptyRow();
    row[0] = "SCALE_SUMMARY";
    row[4] = summary.scale;
    row[22] = summary.points;
    row[23] = summary.logRmse;
    row[24] = summary.meanLogResidual;
    row[25] = summary.meanAbsoluteRelativeError;
    row[26] = summary.monotonicViolations;
    row[27] = summary.improvedVsProduction;
    row[29] = summary.scale == 1.0 ? "onda_anchored_production_default" : "form_sensitivity_only_breaks_onda_anchor";
    row[30] = "independent_markham_kobe1941_scale_summary";
    return csv(row);
  }

  /** Formats the no-fit scientific disposition. */
  private static String comparisonRow(double bestScale, String disposition) {
    Object[] row = emptyRow();
    row[0] = "COMPARISON";
    row[28] = bestScale;
    row[29] = disposition;
    row[30] = "no_parameter_selected_or_activated";
    return csv(row);
  }

  /** Returns one empty evidence row. */
  private static Object[] emptyRow() {
    Object[] row = new Object[31];
    for (int index = 0; index < row.length; index++) {
      row[index] = "";
    }
    return row;
  }

  /** Converts values to one locale-independent CSV row. */
  private static String csv(Object... values) {
    List<String> fields = new ArrayList<String>();
    for (Object value : values) {
      fields.add(value == null ? "" : String.format(Locale.ROOT, "%s", value));
    }
    return String.join(",", fields);
  }

  /** One immutable source state. */
  private static final class SourcePoint {
    private final String pointId;
    private final double temperatureK;
    private final double kclMolality;
    private final double kuenenCoefficient;
    private final double pureWaterKuenenCoefficient;

    /**
     * Creates one source state.
     *
     * @param pointId stable source identifier
     * @param temperatureK temperature in K
     * @param kclMolality KCl molality in mol/kg water
     * @param kuenenCoefficient source brine Kuenen coefficient
     * @param pureWaterKuenenCoefficient matched source pure-water coefficient
     */
    private SourcePoint(String pointId, double temperatureK, double kclMolality, double kuenenCoefficient,
        double pureWaterKuenenCoefficient) {
      this.pointId = pointId;
      this.temperatureK = temperatureK;
      this.kclMolality = kclMolality;
      this.kuenenCoefficient = kuenenCoefficient;
      this.pureWaterKuenenCoefficient = pureWaterKuenenCoefficient;
    }
  }

  /** One converged model state and pressure-solve disposition. */
  private static final class MatchedState {
    private final double totalPressureBara;
    private final int iterations;
    private final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result;

    /**
     * Creates one matched model state.
     *
     * @param totalPressureBara converged total pressure in bara
     * @param iterations pressure-solve iteration count
     * @param result converged thermodynamic result
     */
    private MatchedState(double totalPressureBara, int iterations,
        KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result) {
      this.totalPressureBara = totalPressureBara;
      this.iterations = iterations;
      this.result = result;
    }
  }

  /** One evaluated source/model state. */
  private static final class EvaluatedPoint {
    private final SourcePoint point;
    private final double scale;
    private final double sourceRatio;
    private final double modelRatio;
    private final double logResidual;
    private final MatchedState brine;
    private final MatchedState pureWater;
    private double productionAbsoluteResidual;
    private boolean improvesProduction;

    /**
     * Creates one evaluated source/model state.
     *
     * @param point source state
     * @param scale selected Furst scale
     * @param sourceRatio source brine-to-water ratio
     * @param modelRatio model brine-to-water ratio
     * @param logResidual logarithmic ratio residual
     * @param brine matched brine state
     * @param pureWater matched pure-water state
     */
    private EvaluatedPoint(SourcePoint point, double scale, double sourceRatio, double modelRatio, double logResidual,
        MatchedState brine, MatchedState pureWater) {
      this.point = point;
      this.scale = scale;
      this.sourceRatio = sourceRatio;
      this.modelRatio = modelRatio;
      this.logResidual = logResidual;
      this.brine = brine;
      this.pureWater = pureWater;
    }
  }

  /** Aggregate diagnostics for one predeclared scale. */
  private static final class Summary {
    private final double scale;
    private final Map<String, Double> absoluteResidualByPoint = new LinkedHashMap<String, Double>();
    private final Map<Double, Double> previousModelRatio = new LinkedHashMap<Double, Double>();
    private int points;
    private int monotonicViolations;
    private int improvedVsProduction;
    private double residualSquares;
    private double residualSum;
    private double absoluteRelativeErrorSum;
    private double logRmse;
    private double meanLogResidual;
    private double meanAbsoluteRelativeError;

    /**
     * Creates one scale-level accumulator.
     *
     * @param scale selected Furst scale
     */
    private Summary(double scale) {
      this.scale = scale;
    }

    /**
     * Adds one source/model state.
     *
     * @param point source state
     * @param sourceRatio source brine-to-water ratio
     * @param modelRatio model brine-to-water ratio
     * @param logResidual logarithmic ratio residual
     */
    private void add(SourcePoint point, double sourceRatio, double modelRatio, double logResidual) {
      points++;
      residualSquares += logResidual * logResidual;
      residualSum += logResidual;
      absoluteRelativeErrorSum += Math.abs(modelRatio / sourceRatio - 1.0);
      absoluteResidualByPoint.put(point.pointId, Math.abs(logResidual));
      Double previous = previousModelRatio.put(point.temperatureK, modelRatio);
      if (previous != null && modelRatio > previous) {
        monotonicViolations++;
      }
    }

    /**
     * Finalizes aggregate statistics.
     *
     * @param expectedPoints expected complete source-family count
     */
    private void finish(int expectedPoints) {
      assertEquals(expectedPoints, points, "complete source family at scale " + scale);
      logRmse = Math.sqrt(residualSquares / points);
      meanLogResidual = residualSum / points;
      meanAbsoluteRelativeError = absoluteRelativeErrorSum / points;
    }
  }
}
