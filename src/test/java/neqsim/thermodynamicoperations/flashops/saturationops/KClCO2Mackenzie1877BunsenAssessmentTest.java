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
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * No-fit transfer assessment against the independent Mackenzie KCl/CO2 Bunsen coefficients.
 *
 * <p>
 * The IUPAC-NIST Solubilities Database compilation supplies salt molality, relative density, temperature, Bunsen
 * coefficient, replicate dispersion, and explicit quality caveats. The source is retained as a rejection/diagnostic
 * control only. It is not used to fit or activate a parameter.
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2Mackenzie1877BunsenAssessmentTest {
  private static final String RESOURCE = "/data/chemistry_benchmarks/co2_kcl_solubility_mackenzie1877_nist.csv";
  private static final String OUTPUT = "target/co2-kcl-solubility-mackenzie1877-bunsen-assessment.csv";
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double WATER_DENSITY_AT_15C_KG_PER_L = 0.9991;
  private static final double IDEAL_GAS_MOLAR_VOLUME_STP_L_PER_MOL = 22.41397;
  private static final double STANDARD_ATMOSPHERE_BARA = 1.01325;
  private static final double TOTAL_PRESSURE_MPA = 0.101325;
  private static final double CO2_FEED_MOLES = 10.0;

  /**
   * Reports current and Furst-ablated model responses without fitting.
   *
   * @throws Exception if the source fixture or retained evidence cannot be read or written
   */
  @Tag("slow")
  @Test
  void independentBunsenSeriesDiscriminatesDiluteTemperatureAndSaltResponse() throws Exception {
    List<Reference> references = loadReferences();
    List<String> report = new ArrayList<String>();
    report.add("row_type,point_id,temperature_K,kcl_molality_mol_per_kg_water,"
        + "relative_density_d15_15,source_bunsen_coefficient,source_standard_deviation,"
        + "replicates,compiler_selection,density_note,model_bunsen_coefficient,"
        + "model_log_residual,furst_ablated_bunsen_coefficient,furst_ablated_log_residual,"
        + "model_water_activity,furst_ablated_water_activity,model_co2_fugacity_bara,"
        + "furst_ablated_co2_fugacity_bara,model_co2_partial_pressure_bara,"
        + "furst_ablated_co2_partial_pressure_bara,model_phase_types,"
        + "furst_ablated_phase_types,component_balance_residual_mol,"
        + "furst_ablated_component_balance_residual_mol,molecular_log_fugacity_residual,"
        + "furst_ablated_molecular_log_fugacity_residual");

    double baselineSquared = 0.0;
    double baselineSum = 0.0;
    double baselineAbsolute = 0.0;
    double ablatedSquared = 0.0;
    double ablatedSum = 0.0;
    double ablatedAbsolute = 0.0;
    int baselineImproved = 0;
    for (Reference source : references) {
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference state = source.toModelReference();
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result baseline = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
          .calculate(state, CO2_FEED_MOLES);
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result ablated = KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest
          .calculateWithoutFurstCo2IonInteractions(state, CO2_FEED_MOLES);

      double solutionVolumeLitres = source.solutionVolumeLitres();
      double baselineBunsen = bunsenCoefficient(baseline, solutionVolumeLitres);
      double ablatedBunsen = bunsenCoefficient(ablated, solutionVolumeLitres);
      double baselineResidual = Math.log(baselineBunsen / source.bunsenCoefficient);
      double ablatedResidual = Math.log(ablatedBunsen / source.bunsenCoefficient);

      assertTrue(Double.isFinite(baselineResidual));
      assertTrue(Double.isFinite(ablatedResidual));
      assertTrue(baseline.componentBalanceResidualMol <= 1.0e-10);
      assertTrue(ablated.componentBalanceResidualMol <= 1.0e-10);
      assertTrue(baseline.molecularLogFugacityResidual < 1.0e-8);
      assertTrue(ablated.molecularLogFugacityResidual < 1.0e-8);

      baselineSquared += baselineResidual * baselineResidual;
      baselineSum += baselineResidual;
      baselineAbsolute += Math.abs(baselineResidual);
      ablatedSquared += ablatedResidual * ablatedResidual;
      ablatedSum += ablatedResidual;
      ablatedAbsolute += Math.abs(ablatedResidual);
      if (Math.abs(baselineResidual) < Math.abs(ablatedResidual)) {
        baselineImproved++;
      }

      report.add(String.format(Locale.ROOT,
          "STATE,%s,%.2f,%.6f,%.6f,%.8f,%.8f,%d,%s,%s,%.12g,%.12g,%.12g,"
              + "%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%s,%s,%.12g," + "%.12g,%.12g,%.12g",
          source.pointId, source.temperatureK, source.kclMolality, source.relativeDensity, source.bunsenCoefficient,
          source.standardDeviation, source.replicates, source.compilerSelection, source.densityNote, baselineBunsen,
          baselineResidual, ablatedBunsen, ablatedResidual, baseline.waterActivity, ablated.waterActivity,
          baseline.co2FugacityBara, ablated.co2FugacityBara, baseline.co2PartialPressureBara,
          ablated.co2PartialPressureBara, baseline.phaseTypes, ablated.phaseTypes, baseline.componentBalanceResidualMol,
          ablated.componentBalanceResidualMol, baseline.molecularLogFugacityResidual,
          ablated.molecularLogFugacityResidual));
    }

    int count = references.size();
    report.add(String.format(Locale.ROOT,
        "SUMMARY,ALL,,,,,,,,,,%.12g,,%.12g,,,,,,,,,,,,baseline_bias=%.12g;"
            + "baseline_mae=%.12g;ablated_bias=%.12g;ablated_mae=%.12g;" + "baseline_better_states=%d",
        Math.sqrt(baselineSquared / count), Math.sqrt(ablatedSquared / count), baselineSum / count,
        baselineAbsolute / count, ablatedSum / count, ablatedAbsolute / count, baselineImproved));

    assertEquals(12, references.size());
    assertEquals(14, report.size());
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), report, StandardCharsets.UTF_8);
  }

  private static double bunsenCoefficient(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Result result,
      double solutionVolumeLitres) {
    double co2PressureAtmospheres = result.co2PartialPressureBara / STANDARD_ATMOSPHERE_BARA;
    return result.co2Molality * IDEAL_GAS_MOLAR_VOLUME_STP_L_PER_MOL / solutionVolumeLitres / co2PressureAtmospheres;
  }

  private static List<Reference> loadReferences() throws Exception {
    InputStream stream = KClCO2Mackenzie1877BunsenAssessmentTest.class.getResourceAsStream(RESOURCE);
    assertNotNull(stream, RESOURCE);
    List<Reference> references = new ArrayList<Reference>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("point_id") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        references.add(new Reference(fields[0], Double.parseDouble(fields[1]), Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3]), Double.parseDouble(fields[4]), Double.parseDouble(fields[5]),
            Integer.parseInt(fields[6]), fields[7], fields[8]));
      }
    }
    return references;
  }

  private static final class Reference {
    private final String pointId;
    private final double temperatureK;
    private final double kclMolality;
    private final double relativeDensity;
    private final double bunsenCoefficient;
    private final double standardDeviation;
    private final int replicates;
    private final String compilerSelection;
    private final String densityNote;

    private Reference(String pointId, double temperatureK, double kclMolality, double relativeDensity,
        double bunsenCoefficient, double standardDeviation, int replicates, String compilerSelection,
        String densityNote) {
      this.pointId = pointId;
      this.temperatureK = temperatureK;
      this.kclMolality = kclMolality;
      this.relativeDensity = relativeDensity;
      this.bunsenCoefficient = bunsenCoefficient;
      this.standardDeviation = standardDeviation;
      this.replicates = replicates;
      this.compilerSelection = compilerSelection;
      this.densityNote = densityNote;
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
