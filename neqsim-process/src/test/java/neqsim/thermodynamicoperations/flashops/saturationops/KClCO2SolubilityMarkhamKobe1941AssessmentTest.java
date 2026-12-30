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
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * No-fit CO2-in-KCl assessment against the independent Markham-Kobe low-pressure series.
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2SolubilityMarkhamKobe1941AssessmentTest {
  private static final Logger logger = LogManager.getLogger(KClCO2SolubilityMarkhamKobe1941AssessmentTest.class);
  private static final String RESOURCE = "/data/chemistry_benchmarks/co2_kcl_solubility_markham_kobe1941.csv";
  private static final String OUTPUT = "target/co2-kcl-solubility-markham-kobe1941-assessment.csv";
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double SOURCE_CO2_PARTIAL_PRESSURE_BARA = 1.01325;
  private static final double PARTIAL_PRESSURE_TOLERANCE_BARA = 1.0e-7;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final int MAX_PRESSURE_ITERATIONS = 10;

  /**
   * Reports current-model salting-out ratios and layer diagnostics without selecting or fitting a parameter.
   *
   * @throws Exception if the source fixture or generated report cannot be read or written
   */
  @Tag("slow")
  @Test
  void matchedPureWaterRatiosReportWithoutFitting() throws Exception {
    List<SourcePoint> points = loadPoints();
    Map<Double, MatchedState> pureWaterByTemperature = new LinkedHashMap<Double, MatchedState>();
    Map<Double, Double> previousSourceRatio = new LinkedHashMap<Double, Double>();
    Map<Double, Double> previousModelRatio = new LinkedHashMap<Double, Double>();
    List<String> report = new ArrayList<String>();
    report.add("point_id,temperature_K,kcl_molality_mol_per_kg_water,source_kuenen_coefficient,"
        + "source_pure_water_kuenen_coefficient,source_brine_to_water_ratio,model_brine_to_water_ratio,"
        + "log_ratio_residual,model_ratio_monotonic,total_pressure_bara,co2_partial_pressure_bara,"
        + "pressure_iterations,co2_molality_mol_per_kg_water,pure_water_co2_molality_mol_per_kg_water,"
        + "water_activity,co2_fugacity_bara,effective_f_over_x_bara,phase_types,"
        + "component_balance_residual_mol,molecular_log_fugacity_residual");

    double absoluteRelativeErrorSum = 0.0;
    double logResidualSquareSum = 0.0;
    double logResidualSum = 0.0;
    int modelMonotonicViolations = 0;
    for (SourcePoint point : points) {
      MatchedState pureWater = pureWaterByTemperature.get(point.temperatureK);
      if (pureWater == null) {
        pureWater = solveAtSourcePartialPressure(point.pointId + "-PURE", point.temperatureK, 0.0);
        pureWaterByTemperature.put(point.temperatureK, pureWater);
      }
      MatchedState brine = solveAtSourcePartialPressure(point.pointId, point.temperatureK, point.kclMolality);
      double sourceRatio = point.kuenenCoefficient / point.pureWaterKuenenCoefficient;
      double modelRatio = brine.result.co2Molality / pureWater.result.co2Molality;
      double logResidual = Math.log(modelRatio / sourceRatio);
      Double oldSourceRatio = previousSourceRatio.put(point.temperatureK, sourceRatio);
      Double oldModelRatio = previousModelRatio.put(point.temperatureK, modelRatio);
      if (oldSourceRatio != null) {
        assertTrue(sourceRatio < oldSourceRatio, point.pointId + " source salting-out monotonicity");
      }
      boolean modelMonotonic = oldModelRatio == null || modelRatio <= oldModelRatio;
      if (!modelMonotonic) {
        modelMonotonicViolations++;
      }

      assertEquals(SOURCE_CO2_PARTIAL_PRESSURE_BARA, brine.result.co2PartialPressureBara,
          PARTIAL_PRESSURE_TOLERANCE_BARA, point.pointId + " CO2 partial pressure mapping");
      assertEquals(SOURCE_CO2_PARTIAL_PRESSURE_BARA, pureWater.result.co2PartialPressureBara,
          PARTIAL_PRESSURE_TOLERANCE_BARA, point.pointId + " pure-water CO2 partial pressure mapping");
      assertTrue(brine.result.componentBalanceResidualMol <= 1.0e-10, point.pointId + " component balance");
      assertTrue(brine.result.molecularLogFugacityResidual < 1.0e-8, point.pointId + " fugacity closure");
      assertTrue(Math.abs(brine.result.decompositionIdentityResidual(pureWater.result)) < 1.0e-12,
          point.pointId + " dissolved-CO2 decomposition identity");

      absoluteRelativeErrorSum += Math.abs(modelRatio / sourceRatio - 1.0);
      logResidualSquareSum += logResidual * logResidual;
      logResidualSum += logResidual;
      report.add(point.pointId + "," + point.temperatureK + "," + point.kclMolality + "," + point.kuenenCoefficient
          + "," + point.pureWaterKuenenCoefficient + "," + sourceRatio + "," + modelRatio + "," + logResidual + ","
          + modelMonotonic + "," + brine.totalPressureBara + "," + brine.result.co2PartialPressureBara + ","
          + brine.iterations + "," + brine.result.co2Molality + "," + pureWater.result.co2Molality + ","
          + brine.result.waterActivity + "," + brine.result.co2FugacityBara + "," + brine.result.effectiveFOverXBara()
          + "," + brine.result.phaseTypes + "," + brine.result.componentBalanceResidualMol + ","
          + brine.result.molecularLogFugacityResidual);
    }

    assertEquals(16, points.size());
    assertEquals(3, pureWaterByTemperature.size());
    Files.createDirectories(Paths.get("target"));
    report.add("SUMMARY,,,,,," + (absoluteRelativeErrorSum / points.size()) + "," + (logResidualSum / points.size())
        + "," + modelMonotonicViolations + ",,,,,,,,,,," + Math.sqrt(logResidualSquareSum / points.size()));
    Files.write(Paths.get(OUTPUT), report, StandardCharsets.UTF_8);
    for (String row : report) {
      logger.info("CO2_KCL_MARKHAM_KOBE_DIAGNOSTIC,{}", row);
    }
  }

  /**
   * Solves total pressure so the calculated gas CO2 partial pressure matches the source convention.
   *
   * @param pointId stable point identifier
   * @param temperatureK temperature in K
   * @param kclMolality KCl formula-unit molality in mol/kg water
   * @return converged model state and pressure-solve metadata
   */
  private static MatchedState solveAtSourcePartialPressure(String pointId, double temperatureK, double kclMolality) {
    double kclMassPercent = 100.0 * kclMolality * KCL_MOLAR_MASS_KG_PER_MOL
        / (1.0 + kclMolality * KCL_MOLAR_MASS_KG_PER_MOL);
    double totalPressureBara = SOURCE_CO2_PARTIAL_PRESSURE_BARA + 0.10;
    KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result = null;
    for (int iteration = 1; iteration <= MAX_PRESSURE_ITERATIONS; iteration++) {
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference = new KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference(
          pointId, "MarkhamKobe1941", 0.0, kclMassPercent, 0.0, 0.0, 0.0, kclMolality, 0.0, 0.0, temperatureK,
          totalPressureBara / 10.0, 0.0, 0.0);
      result = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.calculate(reference, CO2_FEED_MOLES);
      double residual = SOURCE_CO2_PARTIAL_PRESSURE_BARA - result.co2PartialPressureBara;
      if (Math.abs(residual) <= PARTIAL_PRESSURE_TOLERANCE_BARA) {
        return new MatchedState(totalPressureBara, iteration, result);
      }
      totalPressureBara += residual;
      assertTrue(totalPressureBara >= SOURCE_CO2_PARTIAL_PRESSURE_BARA && totalPressureBara <= 2.0,
          pointId + " bounded total-pressure solve");
    }
    assertNotNull(result);
    throw new AssertionError(pointId + " partial-pressure solve did not converge: " + result.co2PartialPressureBara);
  }

  /**
   * Loads the sixteen source-pinned KCl states.
   *
   * @return source states in temperature and concentration order
   * @throws Exception if the fixture cannot be read or parsed
   */
  private static List<SourcePoint> loadPoints() throws Exception {
    InputStream stream = KClCO2SolubilityMarkhamKobe1941AssessmentTest.class.getResourceAsStream(RESOURCE);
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
    assertEquals(16, points.size());
    return points;
  }

  /** Source observation and matched pure-water control. */
  private static final class SourcePoint {
    final String pointId;
    final double temperatureK;
    final double kclMolality;
    final double kuenenCoefficient;
    final double pureWaterKuenenCoefficient;

    /**
     * Creates one source point.
     *
     * @param pointId stable point identifier
     * @param temperatureK temperature in K
     * @param kclMolality KCl molality in mol/kg water
     * @param kuenenCoefficient source Kuenen coefficient
     * @param pureWaterKuenenCoefficient matched pure-water Kuenen coefficient
     */
    SourcePoint(String pointId, double temperatureK, double kclMolality, double kuenenCoefficient,
        double pureWaterKuenenCoefficient) {
      this.pointId = pointId;
      this.temperatureK = temperatureK;
      this.kclMolality = kclMolality;
      this.kuenenCoefficient = kuenenCoefficient;
      this.pureWaterKuenenCoefficient = pureWaterKuenenCoefficient;
    }
  }

  /** Model state at the source CO2 partial pressure. */
  private static final class MatchedState {
    final double totalPressureBara;
    final int iterations;
    final KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result;

    /**
     * Creates one pressure-matched model state.
     *
     * @param totalPressureBara converged total pressure in bara
     * @param iterations fixed-point iterations
     * @param result calculated thermodynamic diagnostics
     */
    MatchedState(double totalPressureBara, int iterations,
        KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result) {
      this.totalPressureBara = totalPressureBara;
      this.iterations = iterations;
      this.result = result;
    }
  }
}
