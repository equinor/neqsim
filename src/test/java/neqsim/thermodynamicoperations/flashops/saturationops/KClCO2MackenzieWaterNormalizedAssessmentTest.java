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
 * Separates the pure-water reference from the Mackenzie KCl salt response without fitting.
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2MackenzieWaterNormalizedAssessmentTest {
  private static final String KCL_RESOURCE = "/data/chemistry_benchmarks/co2_kcl_solubility_mackenzie1877_nist.csv";
  private static final String WATER_RESOURCE = "/data/chemistry_benchmarks/co2_water_bunsen_reference_nist.csv";
  private static final String OUTPUT = "target/co2-kcl-mackenzie-water-normalized-assessment.csv";
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double WATER_DENSITY_AT_15C_KG_PER_L = 0.9991;
  private static final double IDEAL_GAS_MOLAR_VOLUME_STP_L_PER_MOL = 22.41397;
  private static final double STANDARD_ATMOSPHERE_BARA = 1.01325;
  private static final double TOTAL_PRESSURE_MPA = 0.101325;
  private static final double CO2_FEED_MOLES = 10.0;

  /**
   * Reports absolute pure-water and water-normalized KCl residuals.
   *
   * @throws Exception if a source fixture or retained output cannot be read or written
   */
  @Tag("slow")
  @Test
  void independentWaterControlsSeparateReferenceAndSaltResponse() throws Exception {
    Map<Double, WaterReference> waterReferences = loadWaterReferences();
    List<SaltReference> saltReferences = loadSaltReferences();
    Map<Double, ModelPair> modelPairs = new LinkedHashMap<Double, ModelPair>();
    List<String> report = new ArrayList<String>();
    report.add("row_type,point_id,paired_temperature_K,source_temperature_K,"
        + "kcl_molality_mol_per_kg_water,source_water_bunsen,source_salt_bunsen,"
        + "source_salt_effect_ratio,model_water_bunsen,model_salt_bunsen,"
        + "model_salt_effect_ratio,model_log_salt_effect_residual,"
        + "furst_ablated_salt_bunsen,furst_ablated_salt_effect_ratio,"
        + "furst_ablated_log_salt_effect_residual,model_water_log_residual,"
        + "model_water_activity,furst_ablated_water_activity,"
        + "model_co2_fugacity_bara,furst_ablated_co2_fugacity_bara,"
        + "component_balance_residual_mol,furst_ablated_component_balance_residual_mol,"
        + "molecular_log_fugacity_residual,furst_ablated_molecular_log_fugacity_residual,"
        + "phase_types,furst_ablated_phase_types,water_reference_id");

    for (WaterReference source : waterReferences.values()) {
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference state = new KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference(
          source.referenceId, source.sourceSystem, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, source.pairedTemperatureK,
          TOTAL_PRESSURE_MPA, 0.0, 0.0);
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result model = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
          .calculate(state, CO2_FEED_MOLES);
      double modelBunsen = bunsenCoefficient(model, 1.0 / WATER_DENSITY_AT_15C_KG_PER_L);
      double logResidual = Math.log(modelBunsen / source.bunsenCoefficient);
      checkResult(model);
      modelPairs.put(source.pairedTemperatureK, new ModelPair(source, modelBunsen));
      report.add(String.format(Locale.ROOT,
          "PURE_WATER,%s,%.2f,%.2f,,%.12g,,,%.12g,,,,,,,%.12g,%.12g,,%.12g,,%.12g,,%.12g,,%s,,%s", source.referenceId,
          source.pairedTemperatureK, source.sourceTemperatureK, source.bunsenCoefficient, modelBunsen, logResidual,
          model.waterActivity, model.co2FugacityBara, model.componentBalanceResidualMol,
          model.molecularLogFugacityResidual, model.phaseTypes, source.referenceId));
      checkPureWaterReportRow(report.get(0), report.get(report.size() - 1), source, modelBunsen, logResidual);
    }

    double baselineSquared = 0.0;
    double baselineSum = 0.0;
    double ablatedSquared = 0.0;
    double ablatedSum = 0.0;
    int baselineImproved = 0;
    for (SaltReference source : saltReferences) {
      ModelPair water = modelPairs.get(source.temperatureK);
      assertNotNull(water, "No pure-water pair for " + source.temperatureK);
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference state = source.toModelReference();
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result baseline = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
          .calculate(state, CO2_FEED_MOLES);
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result ablated = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
          .calculateWithoutFurstCo2IonInteractions(state, CO2_FEED_MOLES);
      double volume = source.solutionVolumeLitres();
      double baselineBunsen = bunsenCoefficient(baseline, volume);
      double ablatedBunsen = bunsenCoefficient(ablated, volume);
      double sourceRatio = source.bunsenCoefficient / water.source.bunsenCoefficient;
      double baselineRatio = baselineBunsen / water.modelBunsenCoefficient;
      double ablatedRatio = ablatedBunsen / water.modelBunsenCoefficient;
      double baselineResidual = Math.log(baselineRatio / sourceRatio);
      double ablatedResidual = Math.log(ablatedRatio / sourceRatio);

      checkResult(baseline);
      checkResult(ablated);
      assertTrue(Double.isFinite(baselineResidual));
      assertTrue(Double.isFinite(ablatedResidual));
      baselineSquared += baselineResidual * baselineResidual;
      baselineSum += baselineResidual;
      ablatedSquared += ablatedResidual * ablatedResidual;
      ablatedSum += ablatedResidual;
      if (Math.abs(baselineResidual) < Math.abs(ablatedResidual)) {
        baselineImproved++;
      }

      report.add(String.format(Locale.ROOT,
          "SALT_STATE,%s,%.2f,%.2f,%.6f,%.12g,%.12g,%.12g,%.12g,%.12g,"
              + "%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g," + "%.12g,%.12g,%.12g,%.12g,%.12g,%s,%s,%s",
          source.pointId, source.temperatureK, water.source.sourceTemperatureK, source.kclMolality,
          water.source.bunsenCoefficient, source.bunsenCoefficient, sourceRatio, water.modelBunsenCoefficient,
          baselineBunsen, baselineRatio, baselineResidual, ablatedBunsen, ablatedRatio, ablatedResidual,
          Math.log(water.modelBunsenCoefficient / water.source.bunsenCoefficient), baseline.waterActivity,
          ablated.waterActivity, baseline.co2FugacityBara, ablated.co2FugacityBara,
          baseline.componentBalanceResidualMol, ablated.componentBalanceResidualMol,
          baseline.molecularLogFugacityResidual, ablated.molecularLogFugacityResidual, baseline.phaseTypes,
          ablated.phaseTypes, water.source.referenceId));
    }

    int count = saltReferences.size();
    report.add(String.format(Locale.ROOT,
        "SUMMARY,ALL,,,,,,,,,,,%.12g,,,%.12g,,,,,,,,,,,baseline_bias=%.12g;"
            + "ablated_bias=%.12g;baseline_better_states=%d",
        Math.sqrt(baselineSquared / count), Math.sqrt(ablatedSquared / count), baselineSum / count, ablatedSum / count,
        baselineImproved));
    assertEquals(3, waterReferences.size());
    assertEquals(12, saltReferences.size());
    assertEquals(17, report.size());
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), report, StandardCharsets.UTF_8);
  }

  /**
   * Checks that serialized pure-water values retain their named observable columns.
   *
   * @param header CSV column names
   * @param row serialized pure-water row
   * @param source independent pure-water reference
   * @param modelBunsen calculated pure-water Bunsen coefficient
   * @param logResidual calculated pure-water log residual
   */
  private static void checkPureWaterReportRow(String header, String row, WaterReference source, double modelBunsen,
      double logResidual) {
    String[] columns = header.split(",", -1);
    String[] fields = row.split(",", -1);
    assertEquals(columns.length, fields.length);
    Map<String, String> values = new LinkedHashMap<String, String>();
    for (int column = 0; column < columns.length; column++) {
      values.put(columns[column], fields[column]);
    }
    assertEquals("PURE_WATER", values.get("row_type"));
    assertEquals(source.referenceId, values.get("water_reference_id"));
    assertEquals(source.bunsenCoefficient, Double.parseDouble(values.get("source_water_bunsen")),
        Math.abs(source.bunsenCoefficient) * 1.0e-11);
    assertEquals(modelBunsen, Double.parseDouble(values.get("model_water_bunsen")), Math.abs(modelBunsen) * 1.0e-11);
    assertEquals(logResidual, Double.parseDouble(values.get("model_water_log_residual")), 1.0e-11);
    assertEquals("", values.get("source_salt_bunsen"));
    assertEquals("", values.get("model_salt_bunsen"));
    assertEquals("", values.get("source_salt_effect_ratio"));
    assertEquals("", values.get("model_salt_effect_ratio"));
    assertEquals("", values.get("model_log_salt_effect_residual"));
  }

  private static void checkResult(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result) {
    assertTrue(result.componentBalanceResidualMol <= 1.0e-10);
    assertTrue(result.molecularLogFugacityResidual < 1.0e-8);
    assertEquals("GAS+AQUEOUS", result.phaseTypes);
  }

  private static double bunsenCoefficient(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result,
      double solutionVolumeLitres) {
    double co2PressureAtmospheres = result.co2PartialPressureBara / STANDARD_ATMOSPHERE_BARA;
    return result.co2Molality * IDEAL_GAS_MOLAR_VOLUME_STP_L_PER_MOL / solutionVolumeLitres / co2PressureAtmospheres;
  }

  private static Map<Double, WaterReference> loadWaterReferences() throws Exception {
    InputStream stream = KClCO2MackenzieWaterNormalizedAssessmentTest.class.getResourceAsStream(WATER_RESOURCE);
    assertNotNull(stream, WATER_RESOURCE);
    Map<Double, WaterReference> references = new LinkedHashMap<Double, WaterReference>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("water_reference_id") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        WaterReference reference = new WaterReference(fields[0], Double.parseDouble(fields[1]),
            Double.parseDouble(fields[2]), Double.parseDouble(fields[3]), fields[6]);
        references.put(reference.pairedTemperatureK, reference);
      }
    }
    return references;
  }

  private static List<SaltReference> loadSaltReferences() throws Exception {
    InputStream stream = KClCO2MackenzieWaterNormalizedAssessmentTest.class.getResourceAsStream(KCL_RESOURCE);
    assertNotNull(stream, KCL_RESOURCE);
    List<SaltReference> references = new ArrayList<SaltReference>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("point_id") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        references.add(new SaltReference(fields[0], Double.parseDouble(fields[1]), Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3]), Double.parseDouble(fields[4])));
      }
    }
    return references;
  }

  private static final class WaterReference {
    private final String referenceId;
    private final double pairedTemperatureK;
    private final double sourceTemperatureK;
    private final double bunsenCoefficient;
    private final String sourceSystem;

    private WaterReference(String referenceId, double pairedTemperatureK, double sourceTemperatureK,
        double bunsenCoefficient, String sourceSystem) {
      this.referenceId = referenceId;
      this.pairedTemperatureK = pairedTemperatureK;
      this.sourceTemperatureK = sourceTemperatureK;
      this.bunsenCoefficient = bunsenCoefficient;
      this.sourceSystem = sourceSystem;
    }
  }

  private static final class ModelPair {
    private final WaterReference source;
    private final double modelBunsenCoefficient;

    private ModelPair(WaterReference source, double modelBunsenCoefficient) {
      this.source = source;
      this.modelBunsenCoefficient = modelBunsenCoefficient;
    }
  }

  private static final class SaltReference {
    private final String pointId;
    private final double temperatureK;
    private final double kclMolality;
    private final double relativeDensity;
    private final double bunsenCoefficient;

    private SaltReference(String pointId, double temperatureK, double kclMolality, double relativeDensity,
        double bunsenCoefficient) {
      this.pointId = pointId;
      this.temperatureK = temperatureK;
      this.kclMolality = kclMolality;
      this.relativeDensity = relativeDensity;
      this.bunsenCoefficient = bunsenCoefficient;
    }

    private KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference toModelReference() {
      double kclMassPercent = 100.0 * kclMolality * KCL_MOLAR_MASS_KG_PER_MOL
          / (1.0 + kclMolality * KCL_MOLAR_MASS_KG_PER_MOL);
      return new KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference(pointId, "NIST-SRD106-62_261", 0.0,
          kclMassPercent, 0.0, 0.0, 0.0, kclMolality, 0.0, 0.0, temperatureK, TOTAL_PRESSURE_MPA, 0.0, 0.0);
    }

    private double solutionVolumeLitres() {
      double solutionMassKg = 1.0 + kclMolality * KCL_MOLAR_MASS_KG_PER_MOL;
      double densityKgPerL = relativeDensity * WATER_DENSITY_AT_15C_KG_PER_L;
      return solutionMassKg / densityKgPerL;
    }
  }
}
