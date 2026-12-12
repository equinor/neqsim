package neqsim.thermodynamicoperations.flashops.saturationops;

import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.diagnostics;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.flash;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.load;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.molality;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.normalizedRatio;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.observation;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.observedWaterOstwald;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.record;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.writeReport;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface;
import neqsim.thermo.phase.PhaseModifiedFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.SourceRow;
import neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.State;

/**
 * Reproduces a frozen, low-pressure methane/NaCl research candidate with system-local overrides. The four methane
 * Morrison/Billett rows supplied its fit; the seven Eucken/Hertzberg rows were excluded from that objective. Source
 * fixture roles and all production defaults remain unchanged. Regression tolerances reproduce this bounded study,
 * rather than qualifying pressure, other salts, mixtures, caloric properties or hydrates.
 *
 * @author OpenAI
 * @version 1.0
 */
@Tag("slow")
class MethaneNaClCandidateAssessmentTest {
  /** Explicit status retained in every detail and summary row. */
  private static final String STATUS = "EXPERIMENTAL_CANDIDATE";
  /** Identifies the frozen fit and its limited source domain. */
  private static final String CANDIDATE_ID = "CH4_NACL_LOW_PRESSURE_MB1952";
  /** Effective methane/sodium coefficient at 298.15 K, in cubic metres per mole. */
  private static final double SODIUM_W0 = 1.61765536595e-5;
  /** Reciprocal-temperature coefficient, in kelvin cubic metres per mole. */
  private static final double SODIUM_W1 = -0.0409409943911;
  /** Fixed methane/chloride gauge, in cubic metres per mole. */
  private static final double CHLORIDE_W0 = 1.05e-4;

  /**
   * Reproduces the four calibration-source observations without refitting or changing their fixture roles.
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void frozenCandidateReproducesTheMethaneCalibrationSource() throws Exception {
    List<SourceRow> references = load("h2_ch4_nacl_salt_effect_morrison_billett1952.csv");
    assertEquals(7, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      if (!"methane".equals(reference.value("gas"))) {
        continue;
      }
      double temperature = reference.number("temperature_K");
      double pressure = reference.number("total_pressure_kPa") / 100.0;
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      State water = flash("methane", temperature, pressure, false, 0.0, 0.1);
      State baseline = flash("methane", temperature, pressure, false, salt, 0.1);
      State candidate = candidate(temperature, pressure, false, salt, 0.1);
      double coefficient = Math.log10(water.molality("methane") / candidate.molality("methane")) / salt;
      Map<String, Object> row = candidateRecord(reference, "Morrison-Billett-1952", "FIT_CONTROL");
      row.put("observable", "base10_molality_salt_coefficient_kg_per_mol");
      row.put("source_role", reference.value("source_role"));
      row.put("source_pressure_basis", "total");
      row.put("source_pressure_bara", pressure);
      row.put("source_nacl_molality", salt);
      observation(row, reference.number("base10_molality_salt_coefficient_kg_per_mol"), coefficient);
      row.put("baseline_value", Math.log10(water.molality("methane") / baseline.molality("methane")) / salt);
      row.put("model_fugacity_normalized_salt_coefficient",
          -Math.log10(normalizedRatio(water, candidate, "methane", false)) / salt);
      row.put("model_water_control_molality", water.molality("methane"));
      row.put("model_water_control_gas_fugacity_bara", water.fugacity("methane"));
      candidateDiagnostics(row, candidate);
      report.add(row);
    }
    assertEquals(4, report.size());
    writeReport("methane-nacl-candidate-morrison-billett1952", report, STATUS);
    assertStudySummary(report, 3.64997115, 4.39759634);
  }

  /**
   * Evaluates all original Ostwald observations, including pure-water controls, without using them in the fit.
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void frozenCandidatePredictsTheUntouchedConcentrationSeries() throws Exception {
    List<SourceRow> references = load("ch4_nacl_ostwald_eucken_hertzberg1950.csv");
    assertEquals(7, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      double temperature = reference.number("temperature_K");
      double pressure = reference.number("methane_partial_pressure_kPa") / 100.0;
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      State water = flash("methane", temperature, pressure, true, 0.0, 0.1);
      State baseline = salt == 0.0 ? water : flash("methane", temperature, pressure, true, salt, 0.1);
      State candidate = candidate(temperature, pressure, true, salt, 0.1);
      if (salt == 0.0) {
        assertEquals(water.ostwald("methane"), candidate.ostwald("methane"), 1.0e-12,
            "effective ion coefficient leaves the pure-water control unchanged");
      }
      Map<String, Object> row = candidateRecord(reference, "Eucken-Hertzberg-1950", "EVALUATION_NOT_USED_FOR_FIT");
      row.put("observable", "ostwald_liquid_to_gas_concentration_ratio");
      row.put("source_pressure_basis", "methane_partial");
      row.put("source_pressure_bara", pressure);
      row.put("source_nacl_molality", salt);
      observation(row, reference.number("ostwald_coefficient"), candidate.ostwald("methane"));
      row.put("source_relative_estimated_error", reference.number("relative_estimated_error"));
      row.put("baseline_value", baseline.ostwald("methane"));
      row.put("source_water_ostwald", observedWaterOstwald(references, temperature));
      row.put("model_water_ostwald", water.ostwald("methane"));
      row.put("model_fugacity_normalized_volume_salt_coefficient",
          salt == 0.0 ? "" : -Math.log10(normalizedRatio(water, candidate, "methane", true)) / salt);
      candidateDiagnostics(row, candidate);
      report.add(row);
    }
    writeReport("methane-nacl-candidate-eucken-hertzberg1950", report, STATUS);
    assertStudySummary(report, 4.72657688, 7.50262569);
  }

  /** Checks that the candidate is system-local and survives cloning, finite inventory and a return to state. */
  @Test
  void candidateOverridesRemainLocalAndRepeatable() {
    State original = flash("methane", 293.15, 1.01325, true, 2.63, 0.1);
    State candidate = candidate(293.15, 1.01325, true, 2.63, 0.1);
    State freshDefault = flash("methane", 293.15, 1.01325, true, 2.63, 0.1);
    assertEquals(original.molality("methane"), freshDefault.molality("methane"), 1.0e-12,
        "new default systems retain their original parameters");
    assertTrue(candidate.molality("methane") < original.molality("methane"), "candidate strengthens salt response");
    State smallerReservoir = candidate(293.15, 1.01325, true, 2.63, 0.05);
    assertEquals(candidate.molality("methane"), smallerReservoir.molality("methane"), 1.0e-10,
        "candidate gas inventory independence");
    SystemInterface copy = candidate.fluid.clone();
    new ThermodynamicOperations(copy).TPflash();
    assertEquals(candidate.molality("methane"), molality(copy, "methane"), 1.0e-10, "cloned candidate equilibrium");
    copy.setTemperature(298.15);
    copy.setPressure(candidate.fluid.getPressure() * 1.01);
    new ThermodynamicOperations(copy).TPflash();
    copy.setTemperature(293.15);
    copy.setPressure(candidate.fluid.getPressure());
    new ThermodynamicOperations(copy).TPflash();
    assertEquals(candidate.molality("methane"), molality(copy, "methane"), 1.0e-10, "return to candidate state");
    assertEquals(original.molality("methane"), molality(original.fluid, "methane"), 0.0,
        "candidate does not mutate the existing default system");
  }

  /**
   * Uses the same source-pressure, water-inventory and closure checks as the unmodified-model assessment.
   *
   * @param temperature source temperature in kelvin
   * @param pressure source pressure in bar
   * @param partialPressure whether pressure is methane partial pressure
   * @param salt final NaCl molality in mol per kg aqueous water
   * @param methaneInventory finite methane reservoir in mol
   * @return closure-checked state with the frozen candidate applied locally
   */
  private static State candidate(double temperature, double pressure, boolean partialPressure, double salt,
      double methaneInventory) {
    return flash("methane", temperature, pressure, partialPressure, salt, methaneInventory,
        MethaneNaClCandidateAssessmentTest::applyCandidate);
  }

  /**
   * Applies the frozen effective-sodium law only to this initialized system's configured electrolyte phases.
   *
   * @param fluid initialized system whose chloride and molecular coefficients must remain unchanged
   */
  private static void applyCandidate(SystemInterface fluid) {
    if (!fluid.getPhase(0).hasComponent("Na+")) {
      return;
    }
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase) instanceof PhaseModifiedFurstElectrolyteEos) {
        PhaseModifiedFurstElectrolyteEos electrolyte = (PhaseModifiedFurstElectrolyteEos) fluid.getPhase(phase);
        ElectrolyteMixingRulesInterface mixingRule = electrolyte.getElectrolyteMixingRule();
        int methane = electrolyte.getComponent("methane").getComponentNumber();
        int sodium = electrolyte.getComponent("Na+").getComponentNumber();
        int chloride = electrolyte.getComponent("Cl-").getComponentNumber();
        assertEquals(CHLORIDE_W0, mixingRule.getWijParameter(methane, chloride), 1.0e-15, "fixed chloride gauge");
        mixingRule.setWijParameter(methane, sodium, SODIUM_W0);
        mixingRule.setWijT1Parameter(methane, sodium, SODIUM_W1);
        mixingRule.setWijT2Parameter(methane, sodium, 0.0);
      }
    }
  }

  /**
   * Records the candidate split separately from the existing source-fixture role.
   *
   * @param reference unmodified numerical observation
   * @param source bibliographic source identifier
   * @param candidateRole role in this particular experiment
   * @return common metadata with the frozen coefficients and explicit experimental status
   */
  private static Map<String, Object> candidateRecord(SourceRow reference, String source, String candidateRole) {
    Map<String, Object> row = record(reference.id(), source, "methane", reference.number("temperature_K"));
    row.put("model", "STATOIL_ECPA_CH4_NACL_CANDIDATE");
    row.put("candidate_id", CANDIDATE_ID);
    row.put("candidate_role", candidateRole);
    row.put("candidate_sodium_w0_m3_per_mol", SODIUM_W0);
    row.put("candidate_sodium_w1_K_m3_per_mol", SODIUM_W1);
    row.put("fixed_chloride_w0_m3_per_mol", CHLORIDE_W0);
    return row;
  }

  /**
   * Shares the standard closure columns while retaining the separate experimental classification.
   *
   * @param row named-column candidate record
   * @param candidate closure-checked candidate state
   */
  private static void candidateDiagnostics(Map<String, Object> row, State candidate) {
    diagnostics(row, candidate, "methane");
    row.put("qualification_status", STATUS);
  }

  /**
   * Reproduces recorded study metrics to 0.01 percentage point without making a broader qualification claim.
   *
   * @param rows candidate observations with their original relative residuals
   * @param expectedAard recorded mean absolute relative error in percent
   * @param expectedMaximum recorded maximum absolute relative error in percent
   */
  private static void assertStudySummary(List<Map<String, Object>> rows, double expectedAard, double expectedMaximum) {
    double absoluteSum = 0.0;
    double maximum = 0.0;
    for (Map<String, Object> row : rows) {
      double absolute = Math.abs(((Number) row.get("relative_error_percent")).doubleValue());
      absoluteSum += absolute;
      maximum = Math.max(maximum, absolute);
    }
    assertEquals(expectedAard, absoluteSum / rows.size(), 0.01, "frozen candidate AARD reproduction");
    assertEquals(expectedMaximum, maximum, 0.01, "frozen candidate maximum-error reproduction");
  }
}
