package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermodynamicoperations.flashops.saturationops.KClCO2Kamps2007IndependentTransferAssessmentTest.SourcePoint;
import neqsim.thermodynamicoperations.flashops.saturationops.KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference;
import neqsim.thermodynamicoperations.flashops.saturationops.KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result;
import neqsim.thermodynamicoperations.flashops.saturationops.LowSalinityNaClCO2SolubilityLiu2021AssessmentTest.SourceReference;

/**
 * Replays the chloride calibration and its holdouts on the original measurement bases.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
@Tag("slow")
class StatoilChlorideTransferTest {
  private static final String DATA = "neqsim-process/src/test/resources/data/chemistry_benchmarks/co2_divalent_mcb2024.csv";
  private final List<String> rows = new ArrayList<>();

  /**
   * Reproduce all 89 calibration and 109 transfer points. The output retains regressions as well as improvements.
   *
   * @throws Exception if an input fixture or the diagnostic output is unavailable
   */
  @Test
  void compareAllChlorides() throws Exception {
    rows.add("id,table,T_K,P_bara,observed,native,fitted,native_log_fugacity_error,fitted_log_fugacity_error");
    List<Reference> sources = singleSalts();
    sources.addAll(MixedBrineCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.exactReferences());
    assertEquals(148, sources.size());
    for (Reference point : sources) {
      compare(point, point.sourceCo2MolePercent, result -> result.molecularMolePercent);
    }
    for (SourcePoint point : KClCO2Kamps2007IndependentTransferAssessmentTest.loadSource()) {
      if (point.transferHoldout) {
        double salt = point.kclMolality * 0.0745513;
        Reference reference = new Reference(point.pointId, "Kamps", 0, 100 * salt / (1 + salt), 0, 0, 0,
            point.kclMolality, 0, 0, point.temperatureK, point.totalPressureKpa / 1000, 0, 0);
        compare(reference, point.co2Molality, result -> result.co2Molality);
      }
    }
    assertEquals(163, rows.size());
    for (SourceReference point : LowSalinityNaClCO2SolubilityLiu2021AssessmentTest.loadReferences()) {
      if (point.salinityPpm > 0) {
        compare(point.toModelReference(), point.sourceCo2MolPerKgSolution,
            LowSalinityNaClCO2SolubilityLiu2021AssessmentTest::modelMolPerKgSolution);
      }
    }
    assertEquals(199, rows.size());
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get("target/statoil-chloride-transfer.csv"), rows, StandardCharsets.UTF_8);
  }

  /**
   * Check equilibrium separately from the empirical solubility error.
   *
   * @param point source state
   * @param observed source measurement
   * @param basis conversion to the source observable
   */
  private void compare(Reference point, double observed, ToDoubleFunction<Result> basis) {
    Result nativeResult = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.chlorideResult(point, false);
    Result fit = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.chlorideResult(point, true);
    assertTrue(nativeResult.molecularLogFugacityResidual < 1e-8, point.pointId);
    assertTrue(fit.molecularLogFugacityResidual < 1e-8, point.pointId);
    double before = basis.applyAsDouble(nativeResult);
    double after = basis.applyAsDouble(fit);
    if ("A10".equals(point.sourceTable) || "A18".equals(point.sourceTable) || "A24".equals(point.sourceTable)) {
      assertTrue(Math.abs(after - observed) < Math.abs(before - observed), point.pointId);
      assertTrue(Math.abs(after / observed - 1) < 0.25, point.pointId);
    }
    rows.add(point.pointId + "," + point.sourceTable + "," + point.temperatureK + "," + point.totalPressureMpa * 10
        + "," + observed + "," + before + "," + after + "," + nativeResult.molecularLogFugacityResidual + ","
        + fit.molecularLogFugacityResidual);
  }

  /**
   * Read Mousavi et al. Tables A15-A18 and A20-A23 (10.1002/ghg.2298).
   *
   * @return all calcium and magnesium chloride measurements
   * @throws Exception if the fixture cannot be read
   */
  static List<Reference> divalentReferences() throws Exception {
    List<Reference> references = new ArrayList<>();
    for (String line : Files.readAllLines(Paths.get(DATA), StandardCharsets.UTF_8)) {
      if (line.startsWith("table,")) {
        continue;
      }
      String[] fields = line.split(",");
      assertEquals(7, fields.length);
      boolean calcium = "CaCl2".equals(fields[1]);
      assertTrue(calcium || "MgCl2".equals(fields[1]));
      double weight = Double.parseDouble(fields[2]);
      String id = fields[0] + "-" + fields[3] + "-" + fields[4];
      references.add(new Reference(id, fields[0], 0, 0, calcium ? weight : 0, calcium ? 0 : weight,
          Double.parseDouble(fields[3]), Double.parseDouble(fields[4]) / 10, 100 * Double.parseDouble(fields[5]),
          100 * Double.parseDouble(fields[6])));
    }
    assertEquals(78, references.size());
    return references;
  }

  /**
   * Collect measured nonzero salt concentrations.
   *
   * @return single-salt states
   * @throws Exception if a source fixture is missing
   */
  private static List<Reference> singleSalts() throws Exception {
    List<Reference> sources = new ArrayList<>();
    sources.addAll(WaterNaClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.loadReferences());
    sources.removeIf(point -> "A1".equals(point.sourceTable));
    sources.addAll(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.loadReferences());
    sources.addAll(divalentReferences());
    return sources;
  }

  /**
   * Refit the four neutral salt sums from the training tables alone.
   *
   * @throws Exception if the source fixtures cannot be read
   */
  @Test
  void reproduceCalibration() throws Exception {
    List<Reference> points = singleSalts();
    fit(points, 20, -0.23196915, -108.13543, "A8", "A9");
    fit(points, 19, -0.13613495, 85.48115, "A11", "A12");
    fit(points, 32, -0.93657454, -87.02345, "A15", "A16", "A17");
    fit(points, 18, -0.70692203, 1.69729, "A20", "A21");
  }

  /**
   * Solve the two-column least squares problem for the log-solubility response.
   *
   * @param points complete single-salt dataset
   * @param count required number of calibration rows
   * @param intercept frozen fractional change at 298.15 K
   * @param slope frozen inverse temperature coefficient in K
   * @param tables calibration tables
   */
  private static void fit(List<Reference> points, int count, double intercept, double slope, String... tables) {
    double aa = 0;
    double ab = 0;
    double bb = 0;
    double ar = 0;
    double br = 0;
    int used = 0;
    for (Reference point : points) {
      if (!Arrays.asList(tables).contains(point.sourceTable)) {
        continue;
      }
      double y = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.calibrationProbe(point, 1);
      double z = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.calibrationProbe(point, 0.9);
      double a = 10 * Math.log(y / z);
      double b = a * (1 / point.temperatureK - 1 / 298.15);
      double residual = Math.log(point.sourceCo2MolePercent / y);
      aa += a * a;
      ab += a * b;
      bb += b * b;
      ar += a * residual;
      br += b * residual;
      used++;
    }
    assertEquals(count, used);
    double determinant = aa * bb - ab * ab;
    assertTrue(determinant > 0);
    assertEquals(intercept, (ar * bb - br * ab) / determinant, 1e-6);
    assertEquals(slope, (br * aa - ar * ab) / determinant, 0.002);
  }
}
