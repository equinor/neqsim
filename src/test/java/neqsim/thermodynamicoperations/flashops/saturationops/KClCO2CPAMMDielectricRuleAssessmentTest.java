package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * No-fit CPA-MM dielectric-rule discriminator on independent KCl/CO2 measurements.
 *
 * <p>
 * Tables A11 and A13 are the low/high-KCl identification families. Table A12 is selected before model execution as
 * the interior concentration-family transfer check. Within each table and temperature block only the lowest and
 * highest pressure observations are executed. No source value is fitted. Oster is excluded because its fixed
 * water-alcohol interaction is not physically applicable to the CO2-water-KCl solvent pair.
 * </p>
 *
 * @author OpenAI
 * @version 1.0
 */
class KClCO2CPAMMDielectricRuleAssessmentTest {
  private static final String OUTPUT = "target/co2-kcl-cpa-mm-dielectric-rule-assessment.csv";
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final double WATER_BASIS_TOLERANCE_KG = 1.0e-10;
  private static final int MAX_WATER_ITERATIONS = 20;
  private static final int MAX_RESERVOIR_RETRIES = 5;
  private static final double RESERVOIR_RETRY_FACTOR = 1.1;
  private static final PhaseElectrolyteCPAMM.DielectricMixingRule[] RULES = {
      PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE,
      PhaseElectrolyteCPAMM.DielectricMixingRule.VOLUME_AVERAGE,
      PhaseElectrolyteCPAMM.DielectricMixingRule.LOOYENGA,
      PhaseElectrolyteCPAMM.DielectricMixingRule.LICHTENECKER};

  /**
   * Executes the predeclared identification/transfer design and retains every physical layer.
   *
   * @throws Exception if the source fixture or retained evidence cannot be read or written
   */
  @Tag("slow")
  @Test
  void derivativeCompleteRulesAreDiscriminatedWithoutFitting() throws Exception {
    List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> selected = selectEndpoints();
    assertEquals(18, selected.size(), "three concentration families, three temperatures and two pressure endpoints");
    List<String> rows = new ArrayList<String>();
    rows.add(header());
    Map<PhaseElectrolyteCPAMM.DielectricMixingRule, Statistics> statistics =
        new EnumMap<PhaseElectrolyteCPAMM.DielectricMixingRule, Statistics>(
            PhaseElectrolyteCPAMM.DielectricMixingRule.class);
    for (PhaseElectrolyteCPAMM.DielectricMixingRule rule : RULES) {
      statistics.put(rule, new Statistics());
    }

    for (KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference : selected) {
      String role = "A12".equals(reference.sourceTable) ? "TRANSFER" : "IDENTIFICATION";
      for (PhaseElectrolyteCPAMM.DielectricMixingRule rule : RULES) {
        Result brine = calculate(reference, rule, CO2_FEED_MOLES);
        Result pure = calculate(reference.withoutSalt(), rule, brine.co2FeedMoles);
        assertEquals(brine.co2FeedMoles, pure.co2FeedMoles, 0.0, reference.pointId + " matched CO2 reservoir");
        assertTrue(Math.abs(brine.decompositionResidual(pure)) <= 1.0e-12,
            reference.pointId + " dissolved-CO2 layer identity");
        assertTrue(brine.componentBalanceResidualMol <= 1.0e-9, reference.pointId + " brine component closure");
        assertTrue(pure.componentBalanceResidualMol <= 1.0e-9, reference.pointId + " pure-water component closure");
        assertTrue(brine.molecularLogFugacityResidual <= 1.0e-8,
            reference.pointId + " brine molecular fugacity closure");
        assertTrue(pure.molecularLogFugacityResidual <= 1.0e-8,
            reference.pointId + " pure-water molecular fugacity closure");
        double logResidual = Math.log(brine.co2MolePercent / reference.sourceCo2MolePercent);
        statistics.get(rule).add(role, logResidual);
        rows.add(dataRow(role, reference, rule, brine, pure, logResidual));
      }
    }

    PhaseElectrolyteCPAMM.DielectricMixingRule selectedRule = null;
    double selectedIdentificationRmse = Double.POSITIVE_INFINITY;
    for (PhaseElectrolyteCPAMM.DielectricMixingRule rule : RULES) {
      Statistics item = statistics.get(rule);
      assertEquals(12, item.identificationCount, rule + " identification rows");
      assertEquals(6, item.transferCount, rule + " transfer rows");
      rows.add(summaryRow(rule, item));
      if (item.identificationRmse() < selectedIdentificationRmse) {
        selectedRule = rule;
        selectedIdentificationRmse = item.identificationRmse();
      }
    }
    assertNotNull(selectedRule);
    Statistics selectedStatistics = statistics.get(selectedRule);
    rows.add(selectionRow(selectedRule, selectedStatistics));
    assertEquals(78, rows.size(), "header plus 72 state rows, four rule summaries and one selection summary");
    int columns = rows.get(0).split(",", -1).length;
    for (String row : rows) {
      assertEquals(columns, row.split(",", -1).length, "stable evidence schema");
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
  }

  /**
   * Selects low/high-pressure endpoints before any model evaluation.
   *
   * @return predeclared source-only state selection
   * @throws Exception if the source fixture cannot be read
   */
  private static List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> selectEndpoints()
      throws Exception {
    List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> all =
        KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.loadReferences();
    Map<String, List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>> blocks =
        new HashMap<String, List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>>();
    for (KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference : all) {
      String key = reference.sourceTable + "-" + reference.temperatureK;
      if (!blocks.containsKey(key)) {
        blocks.put(key, new ArrayList<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>());
      }
      blocks.get(key).add(reference);
    }
    List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> selected =
        new ArrayList<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>();
    for (List<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference> block : blocks.values()) {
      Collections.sort(block,
          new Comparator<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>() {
            @Override
            public int compare(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference first,
                KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference second) {
              return Double.compare(first.totalPressureMpa, second.totalPressureMpa);
            }
          });
      selected.add(block.get(0));
      selected.add(block.get(block.size() - 1));
    }
    Collections.sort(selected,
        new Comparator<KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference>() {
          @Override
          public int compare(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference first,
              KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference second) {
            int table = first.sourceTable.compareTo(second.sourceTable);
            if (table != 0) {
              return table;
            }
            int temperature = Double.compare(first.temperatureK, second.temperatureK);
            return temperature != 0 ? temperature : Double.compare(first.totalPressureMpa, second.totalPressureMpa);
          }
        });
    return selected;
  }

  /**
   * Executes one CPA-MM rule at one source state on a final-aqueous-water basis.
   *
   * @param reference source state
   * @param rule dielectric mixing rule
   * @param initialCo2FeedMoles initial finite CO2 reservoir in mol
   * @return converged diagnostics
   */
  private static Result calculate(
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference,
      PhaseElectrolyteCPAMM.DielectricMixingRule rule, double initialCo2FeedMoles) {
    long startNanos = System.nanoTime();
    double saltFreeMassPercent = 100.0 - reference.kclMassFractionPercent;
    double kclMoles = reference.kclMassFractionPercent == 0.0 ? 0.0
        : reference.kclMassFractionPercent / saltFreeMassPercent / KCL_MOLAR_MASS_KG_PER_MOL;
    double waterFeedMoles = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL;
    double co2FeedMoles = initialCo2FeedMoles;
    for (int iteration = 0; iteration < MAX_WATER_ITERATIONS; iteration++) {
      SystemElectrolyteCPAMM fluid = null;
      for (int attempt = 0; attempt <= MAX_RESERVOIR_RETRIES; attempt++) {
        fluid = flash(reference.temperatureK, 10.0 * reference.totalPressureMpa, co2FeedMoles, waterFeedMoles,
            kclMoles, rule);
        if (fluid.getNumberOfPhases() >= 2) {
          break;
        }
        co2FeedMoles *= RESERVOIR_RETRY_FACTOR;
      }
      assertNotNull(fluid);
      assertTrue(fluid.getNumberOfPhases() >= 2, reference.pointId + " requires aqueous and CO2-rich phases");
      PhaseInterface aqueous = findAqueousPhase(fluid);
      PhaseInterface co2Rich = findCo2RichPhase(fluid, aqueous);
      double aqueousWaterMoles = aqueous.getComponent("water").getNumberOfMolesInPhase();
      double waterCorrectionMoles = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL - aqueousWaterMoles;
      if (Math.abs(waterCorrectionMoles) * WATER_MOLAR_MASS_KG_PER_MOL <= WATER_BASIS_TOLERANCE_KG) {
        return result(reference, rule, fluid, aqueous, co2Rich, waterFeedMoles, co2FeedMoles, kclMoles,
            (System.nanoTime() - startNanos) / 1.0e6);
      }
      waterFeedMoles += waterCorrectionMoles;
    }
    throw new AssertionError(reference.pointId + " aqueous-water basis did not converge for " + rule);
  }

  /**
   * Builds and flashes one CPA-MM state.
   *
   * @param temperatureK temperature in K
   * @param pressureBara pressure in bara
   * @param co2Moles CO2 reservoir in mol
   * @param waterMoles water feed in mol
   * @param kclMoles KCl formula-unit inventory in mol
   * @param rule dielectric mixing rule
   * @return flashed CPA-MM system
   */
  private static SystemElectrolyteCPAMM flash(double temperatureK, double pressureBara, double co2Moles,
      double waterMoles, double kclMoles, PhaseElectrolyteCPAMM.DielectricMixingRule rule) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperatureK, pressureBara);
    fluid.addComponent("CO2", co2Moles);
    fluid.addComponent("water", waterMoles);
    if (kclMoles > 0.0) {
      fluid.addComponent("K+", kclMoles);
      fluid.addComponent("Cl-", kclMoles);
    }
    fluid.setMixingRule(10);
    fluid.setDielectricMixingRule(rule);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /**
   * Maps the converged state into observable and closure diagnostics.
   *
   * @param reference source state
   * @param rule dielectric mixing rule
   * @param fluid flashed system
   * @param aqueous ion-rich or water-rich phase
   * @param co2Rich most CO2-rich nonaqueous phase
   * @param waterFeedMoles water feed in mol
   * @param co2FeedMoles CO2 feed in mol
   * @param kclMoles KCl formula-unit inventory in mol
   * @param elapsedMilliseconds calculation wall time in ms
   * @return mapped diagnostics
   */
  private static Result result(KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference,
      PhaseElectrolyteCPAMM.DielectricMixingRule rule, SystemElectrolyteCPAMM fluid, PhaseInterface aqueous,
      PhaseInterface co2Rich, double waterFeedMoles, double co2FeedMoles, double kclMoles,
      double elapsedMilliseconds) {
    double waterMoles = aqueous.getComponent("water").getNumberOfMolesInPhase();
    double waterMassKg = waterMoles * WATER_MOLAR_MASS_KG_PER_MOL;
    double aqueousCo2Moles = aqueous.getComponent("CO2").getNumberOfMolesInPhase();
    double aqueousKclMoles = kclMoles == 0.0 ? 0.0 : aqueous.getComponent("K+").getNumberOfMolesInPhase();
    assertEquals(1.0, waterMassKg, WATER_BASIS_TOLERANCE_KG, reference.pointId + " aqueous-water basis");
    assertEquals(kclMoles, aqueousKclMoles, 1.0e-12, reference.pointId + " potassium inventory");
    if (kclMoles > 0.0) {
      assertEquals(kclMoles, aqueous.getComponent("Cl-").getNumberOfMolesInPhase(), 1.0e-12,
          reference.pointId + " chloride inventory");
      double actualKclMassPercent = 100.0 * kclMoles * KCL_MOLAR_MASS_KG_PER_MOL
          / (waterMassKg + kclMoles * KCL_MOLAR_MASS_KG_PER_MOL);
      assertEquals(reference.kclMassFractionPercent, actualKclMassPercent, 2.0e-9,
          reference.pointId + " KCl mass fraction");
    }
    double componentResidual = 0.0;
    double fugacityResidual = 0.0;
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      String name = aqueous.getComponent(component).getComponentName();
      double feed = "CO2".equals(name) ? co2FeedMoles
          : "water".equals(name) ? waterFeedMoles : kclMoles;
      double total = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        PhaseInterface item = fluid.getPhase(phase);
        total += item.getComponent(component).getNumberOfMolesInPhase();
        if (item != aqueous && item.getComponent(component).getIonicCharge() == 0) {
          fugacityResidual = Math.max(fugacityResidual,
              Math.abs(Math.log(item.getFugacity(component) / aqueous.getFugacity(component))));
        }
      }
      componentResidual = Math.max(componentResidual, Math.abs(total - feed));
    }
    int waterIndex = aqueous.getComponent("water").getComponentNumber();
    double waterActivity = aqueous.getComponent("water").getx() * aqueous.getActivityCoefficient(waterIndex);
    double co2MolePercent = 100.0 * aqueousCo2Moles / (aqueousCo2Moles + waterMoles);
    double co2FugacityBara = co2Rich.getFugacity("CO2");
    PhaseElectrolyteCPAMM aqueousMm = (PhaseElectrolyteCPAMM) aqueous;
    for (double value : new double[] {waterActivity, co2MolePercent, co2FugacityBara,
        aqueousMm.getSolventPermittivity(), aqueousMm.getMixturePermittivity()}) {
      assertTrue(Double.isFinite(value) && value > 0.0, reference.pointId + " finite positive " + rule);
    }
    double chargeResidualMol = kclMoles == 0.0 ? 0.0
        : Math.abs(aqueous.getComponent("K+").getNumberOfMolesInPhase()
            - aqueous.getComponent("Cl-").getNumberOfMolesInPhase());
    assertTrue(chargeResidualMol <= 1.0e-10, reference.pointId + " charge closure");
    return new Result(co2MolePercent, waterActivity, co2FugacityBara, aqueousMm.getSolventPermittivity(),
        aqueousMm.getMixturePermittivity(), componentResidual, chargeResidualMol, fugacityResidual, co2FeedMoles,
        elapsedMilliseconds);
  }

  /**
   * Finds the ion-rich phase, or the water-rich phase for the matched pure-water state.
   *
   * @param fluid flashed system
   * @return aqueous phase
   */
  private static PhaseInterface findAqueousPhase(SystemElectrolyteCPAMM fluid) {
    PhaseInterface selected = null;
    double largestScore = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      double score = candidate.hasComponent("K+")
          ? candidate.getComponent("K+").getNumberOfMolesInPhase()
          : candidate.getComponent("water").getNumberOfMolesInPhase();
      if (score > largestScore) {
        largestScore = score;
        selected = candidate;
      }
    }
    assertNotNull(selected);
    return selected;
  }

  /**
   * Finds the most CO2-rich phase other than the aqueous phase.
   *
   * @param fluid flashed system
   * @param aqueous aqueous phase to exclude
   * @return most CO2-rich nonaqueous phase
   */
  private static PhaseInterface findCo2RichPhase(SystemElectrolyteCPAMM fluid, PhaseInterface aqueous) {
    PhaseInterface selected = null;
    double largestCo2Fraction = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      if (candidate != aqueous && candidate.getComponent("CO2").getx() > largestCo2Fraction) {
        largestCo2Fraction = candidate.getComponent("CO2").getx();
        selected = candidate;
      }
    }
    assertNotNull(selected);
    return selected;
  }

  /**
   * Returns the retained evidence schema.
   *
   * @return CSV header
   */
  private static String header() {
    return "record_type,role,point_id,source_table,dielectric_rule,temperature_K,total_pressure_MPa,"
        + "kcl_mass_fraction_percent,source_co2_mole_percent_salt_free,model_co2_mole_percent_salt_free,"
        + "log_residual,water_activity,matched_pure_water_activity,brine_minus_pure_water_activity,"
        + "co2_fugacity_bara,matched_pure_water_co2_fugacity_bara,log_guest_fugacity_ratio,"
        + "effective_f_over_x_bara,matched_pure_water_effective_f_over_x_bara,log_effective_f_over_x_ratio,"
        + "log_dissolved_co2_ratio,decomposition_identity_residual,solvent_permittivity,mixture_permittivity,"
        + "component_balance_residual_mol,charge_balance_residual_mol,molecular_log_fugacity_residual,"
        + "brine_elapsed_milliseconds,matched_pure_water_elapsed_milliseconds,identification_count,transfer_count,"
        + "identification_log_rmse,identification_log_bias,transfer_log_rmse,transfer_log_bias,selected_rule,disposition";
  }

  /**
   * Formats one measured state and matched pure-water decomposition.
   *
   * @param role identification or transfer role
   * @param reference source state
   * @param rule dielectric mixing rule
   * @param brine brine result
   * @param pure matched pure-water result
   * @param logResidual model/source log residual
   * @return CSV row
   */
  private static String dataRow(String role,
      KClCO2SolubilityMousaviChapoyBurgass2024AssessmentTest.Reference reference,
      PhaseElectrolyteCPAMM.DielectricMixingRule rule, Result brine, Result pure, double logResidual) {
    return row("STATE", role, reference.pointId, reference.sourceTable, rule, reference.temperatureK,
        reference.totalPressureMpa, reference.kclMassFractionPercent, reference.sourceCo2MolePercent,
        brine.co2MolePercent, logResidual, brine.waterActivity, pure.waterActivity,
        brine.waterActivity - pure.waterActivity, brine.co2FugacityBara, pure.co2FugacityBara,
        Math.log(brine.co2FugacityBara / pure.co2FugacityBara), brine.effectiveFOverXBara(),
        pure.effectiveFOverXBara(), Math.log(brine.effectiveFOverXBara() / pure.effectiveFOverXBara()),
        Math.log(brine.co2MolePercent / pure.co2MolePercent), brine.decompositionResidual(pure),
        brine.solventPermittivity, brine.mixturePermittivity, brine.componentBalanceResidualMol,
        brine.chargeBalanceResidualMol, brine.molecularLogFugacityResidual, brine.elapsedMilliseconds,
        pure.elapsedMilliseconds, null, null, null, null, null, null, null,
        "diagnostic_only_no_fit_no_activation");
  }

  /**
   * Formats one rule summary.
   *
   * @param rule dielectric mixing rule
   * @param statistics source-separated residual statistics
   * @return CSV row
   */
  private static String summaryRow(PhaseElectrolyteCPAMM.DielectricMixingRule rule, Statistics statistics) {
    return row("RULE_SUMMARY", null, null, null, rule, null, null, null, null, null, null, null, null, null,
        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
        statistics.identificationCount, statistics.transferCount, statistics.identificationRmse(),
        statistics.identificationBias(), statistics.transferRmse(), statistics.transferBias(), null,
        "ranked_on_identification_only");
  }

  /**
   * Formats the predeclared identification selection and untouched transfer result.
   *
   * @param rule rule selected only on identification RMSE
   * @param statistics selected rule statistics
   * @return CSV row
   */
  private static String selectionRow(PhaseElectrolyteCPAMM.DielectricMixingRule rule, Statistics statistics) {
    return row("SELECTION_SUMMARY", null, null, null, rule, null, null, null, null, null, null, null, null,
        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
        statistics.identificationCount, statistics.transferCount, statistics.identificationRmse(),
        statistics.identificationBias(), statistics.transferRmse(), statistics.transferBias(), rule,
        "no_fit_transfer_diagnostic_not_production_qualification");
  }

  /**
   * Formats a locale-independent CSV row.
   *
   * @param values ordered field values
   * @return CSV row
   */
  private static String row(Object... values) {
    List<String> fields = new ArrayList<String>();
    for (Object value : values) {
      fields.add(value == null ? "" : String.format(Locale.ROOT, "%s", value));
    }
    return String.join(",", fields);
  }

  /**
   * Accumulates source-separated identification and transfer residuals.
   *
   * @author OpenAI
   * @version 1.0
   */
  private static final class Statistics {
    private int identificationCount;
    private int transferCount;
    private double identificationSum;
    private double identificationSumSquares;
    private double transferSum;
    private double transferSumSquares;

    /**
     * Adds one residual without changing the predeclared family role.
     *
     * @param role identification or transfer role
     * @param residual log model/source residual
     */
    private void add(String role, double residual) {
      if ("IDENTIFICATION".equals(role)) {
        identificationCount++;
        identificationSum += residual;
        identificationSumSquares += residual * residual;
      } else {
        transferCount++;
        transferSum += residual;
        transferSumSquares += residual * residual;
      }
    }

    /**
     * Returns identification RMSE.
     *
     * @return identification log-RMSE
     */
    private double identificationRmse() {
      return Math.sqrt(identificationSumSquares / identificationCount);
    }

    /**
     * Returns identification bias.
     *
     * @return mean identification log residual
     */
    private double identificationBias() {
      return identificationSum / identificationCount;
    }

    /**
     * Returns transfer RMSE.
     *
     * @return transfer log-RMSE
     */
    private double transferRmse() {
      return Math.sqrt(transferSumSquares / transferCount);
    }

    /**
     * Returns transfer bias.
     *
     * @return mean transfer log residual
     */
    private double transferBias() {
      return transferSum / transferCount;
    }
  }

  /**
   * Calculated state diagnostics.
   *
   * @author OpenAI
   * @version 1.0
   */
  private static final class Result {
    private final double co2MolePercent;
    private final double waterActivity;
    private final double co2FugacityBara;
    private final double solventPermittivity;
    private final double mixturePermittivity;
    private final double componentBalanceResidualMol;
    private final double chargeBalanceResidualMol;
    private final double molecularLogFugacityResidual;
    private final double co2FeedMoles;
    private final double elapsedMilliseconds;

    /**
     * Creates one immutable diagnostic result.
     *
     * @param co2MolePercent salt-free dissolved CO2 mole percent
     * @param waterActivity water activity
     * @param co2FugacityBara CO2-rich-phase fugacity in bara
     * @param solventPermittivity solvent permittivity
     * @param mixturePermittivity ion-corrected mixture permittivity
     * @param componentBalanceResidualMol maximum component residual in mol
     * @param chargeBalanceResidualMol aqueous charge residual in mol of elementary charge
     * @param molecularLogFugacityResidual maximum molecular log-fugacity residual
     * @param co2FeedMoles CO2 reservoir in mol
     * @param elapsedMilliseconds calculation wall time in ms
     */
    private Result(double co2MolePercent, double waterActivity, double co2FugacityBara,
        double solventPermittivity, double mixturePermittivity, double componentBalanceResidualMol,
        double chargeBalanceResidualMol, double molecularLogFugacityResidual, double co2FeedMoles,
        double elapsedMilliseconds) {
      this.co2MolePercent = co2MolePercent;
      this.waterActivity = waterActivity;
      this.co2FugacityBara = co2FugacityBara;
      this.solventPermittivity = solventPermittivity;
      this.mixturePermittivity = mixturePermittivity;
      this.componentBalanceResidualMol = componentBalanceResidualMol;
      this.chargeBalanceResidualMol = chargeBalanceResidualMol;
      this.molecularLogFugacityResidual = molecularLogFugacityResidual;
      this.co2FeedMoles = co2FeedMoles;
      this.elapsedMilliseconds = elapsedMilliseconds;
    }

    /**
     * Returns effective gas fugacity divided by salt-free aqueous CO2 fraction.
     *
     * @return effective fugacity over salt-free CO2 mole fraction in bara
     */
    private double effectiveFOverXBara() {
      return co2FugacityBara / (co2MolePercent / 100.0);
    }

    /**
     * Returns the exact dissolved/fugacity/effective-response log identity residual.
     *
     * @param pure matched pure-water result
     * @return log identity residual
     */
    private double decompositionResidual(Result pure) {
      return Math.log(co2MolePercent / pure.co2MolePercent)
          - Math.log(co2FugacityBara / pure.co2FugacityBara)
          + Math.log(effectiveFOverXBara() / pure.effectiveFOverXBara());
    }
  }
}
