package neqsim.thermodynamicoperations.flashops.saturationops;

import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.diagnostics;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.flash;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.load;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.molality;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.observation;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.record;
import static neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.writeReport;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.humidair.HumidAir;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.SourceRow;
import neqsim.thermodynamicoperations.flashops.saturationops.NeutralGasBrineQualificationAssessmentTest.State;

/**
 * Selects one bounded, shared methane-water CPA temperature slope against the IAPWS saturation Henry reference, then
 * evaluates it without refitting against the McGee et al. methane/water/NaCl matrix and the Ou et al. pure-water
 * high-pressure matrix.
 *
 * <p>
 * The IAPWS G7-04 reference and Crovetto, Fernandez-Prini and Japas (1982), https://doi.org/10.1063/1.443074, define
 * the calibration basis. McGee et al. (1981) is retained as an independent high-pressure fluid-family holdout. The
 * 298.15 K effective interaction is anchored to the bundled parameter, so only one temperature coefficient is selected.
 * All overrides are system-local; this diagnostic changes no production parameter or default.
 *
 * @author OpenAI
 * @version 1.0
 */
@Tag("slow")
class MethaneWaterCpaTemperatureAssessmentTest {
  /** Explicit classification retained in every generated row. */
  private static final String STATUS = "MODEL_SELECTION_DIAGNOSTIC";
  /** Bundled water-methane CPA base coefficient from INTER row 6933. */
  private static final double BASELINE_BASE = -0.827413423;
  /** Bundled water-methane CPA linear temperature coefficient, in reciprocal kelvin. */
  private static final double BASELINE_SLOPE = 0.0026055;
  /** Anchor temperature that preserves the existing low-temperature interaction exactly. */
  private static final double ANCHOR_TEMPERATURE = 298.15;
  /** Existing effective water-methane interaction at the anchor temperature. */
  private static final double ANCHOR_KIJ = BASELINE_BASE + BASELINE_SLOPE * ANCHOR_TEMPERATURE;
  /** Lower bound prevents inversion of the current positive temperature trend. */
  private static final double LOWER_SLOPE = 0.0;
  /** Upper bound is the existing production coefficient. */
  private static final double UPPER_SLOPE = BASELINE_SLOPE;
  /** Existing baseline reservoir inventory that retains its gas-aqueous topology. */
  private static final double BASELINE_GAS_FEED_MOLES = 10.0;
  /** Bounded reservoir inventories used only to locate the candidate gas-aqueous topology. */
  private static final double[] CANDIDATE_GAS_FEED_MOLES = {1.0, 0.5, 2.0, 0.25, 4.0, 0.125, 8.0};
  /** Temperatures used in the one-parameter calibration objective. */
  private static final double[] CALIBRATION_TEMPERATURES = {323.15, 373.15, 423.15, 473.15, 523.15, 573.15};
  /** Temperatures retained in the detailed calibration report, including the fixed anchor. */
  private static final double[] REPORT_TEMPERATURES = {298.15, 323.15, 373.15, 423.15, 473.15, 523.15, 573.15};
  /** Cached deterministic one-dimensional fit result. */
  private static Double selectedSlope;

  /**
   * Fits only the shared temperature slope and records baseline-versus-candidate calibration evidence.
   *
   * @throws Exception if the retained report cannot be written
   */
  @Test
  void boundedSharedSlopeUsesOnlyTheIapwsCalibrationSeries() throws Exception {
    double slope = selectedSlope();
    double baselineObjective = objective(BASELINE_SLOPE);
    double candidateObjective = objective(slope);
    assertTrue(slope >= LOWER_SLOPE && slope <= UPPER_SLOPE, "bounded shared slope");
    assertTrue(candidateObjective <= baselineObjective, "bounded fit must not worsen its calibration objective");

    double sensitivityStep = 0.02 * (UPPER_SLOPE - LOWER_SLOPE);
    double lowerSensitivitySlope = Math.max(LOWER_SLOPE, slope - sensitivityStep);
    double upperSensitivitySlope = Math.min(UPPER_SLOPE, slope + sensitivityStep);
    double lowerSensitivityObjective = objective(lowerSensitivitySlope);
    double upperSensitivityObjective = objective(upperSensitivitySlope);

    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (double temperature : REPORT_TEMPERATURES) {
      double pressure = HumidAir.saturationPressureWater(temperature) / 1.0e5;
      double reference = IapwsHenryLaw.getHenryCoefficientBar("methane", temperature);
      addCalibrationRow(report, "STATOIL_ECPA_BASELINE", temperature, pressure, reference, BASELINE_BASE,
          BASELINE_SLOPE, baselineObjective, slope, lowerSensitivitySlope, lowerSensitivityObjective,
          upperSensitivitySlope, upperSensitivityObjective);
      addCalibrationRow(report, "STATOIL_ECPA_SHARED_SLOPE_CANDIDATE", temperature, pressure, reference,
          baseForSlope(slope), slope, candidateObjective, slope, lowerSensitivitySlope, lowerSensitivityObjective,
          upperSensitivitySlope, upperSensitivityObjective);
    }
    assertEquals(14, report.size());
    writeReport("methane-water-cpa-temperature-calibration", report, STATUS);
  }

  /**
   * Evaluates the selected molecular slope on all frozen McGee pure-water and NaCl-brine states.
   *
   * @throws Exception if the source fixture or retained report cannot be read or written
   */
  @Test
  void selectedSlopePredictsTheIndependentMcGeeMatrixWithoutRefitting() throws Exception {
    double slope = selectedSlope();
    List<SourceRow> references = load("ch4_nacl_solubility_mcgee1981.csv");
    assertEquals(30, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    int pureWaterRows = 0;
    int brineRows = 0;
    for (SourceRow reference : references) {
      double temperature = reference.number("temperature_K");
      double pressure = reference.number("total_pressure_bara");
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      double observed = reference.number("methane_molality_mol_per_kg_water");
      State baseline = flash("methane", temperature, pressure, false, salt, BASELINE_GAS_FEED_MOLES);
      CandidateState candidate = candidateFlash(temperature, pressure, salt, slope);
      String family = salt == 0.0 ? "PURE_WATER_HOLDOUT" : "BRINE_HOLDOUT";
      if (salt == 0.0) {
        pureWaterRows++;
      } else {
        brineRows++;
      }
      addHoldoutRow(report, reference, family, "STATOIL_ECPA_BASELINE", observed, baseline, BASELINE_BASE,
          BASELINE_SLOPE, slope, BASELINE_GAS_FEED_MOLES);
      addHoldoutRow(report, reference, family, "STATOIL_ECPA_SHARED_SLOPE_CANDIDATE", observed, candidate.state,
          baseForSlope(slope), slope, slope, candidate.gasFeedMoles);
    }
    assertEquals(7, pureWaterRows);
    assertEquals(23, brineRows);
    assertEquals(60, report.size());
    writeReport("methane-water-cpa-temperature-mcgee1981-holdout", report, STATUS);
  }

  /**
   * Evaluates the selected molecular slope on all frozen Ou et al. pure-water states without refitting.
   *
   * @throws Exception if the source fixture or retained report cannot be read or written
   */
  @Test
  void selectedSlopePredictsTheIndependentOuHighPressurePureWaterMatrixWithoutRefitting() throws Exception {
    double slope = selectedSlope();
    List<SourceRow> references = load("ch4_water_solubility_ou2015.csv");
    assertEquals(239, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      addOuHoldoutRow(report, reference, "STATOIL_ECPA_BASELINE", BASELINE_BASE, BASELINE_SLOPE, slope);
      addOuHoldoutRow(report, reference, "STATOIL_ECPA_SHARED_SLOPE_CANDIDATE", baseForSlope(slope), slope, slope);
    }
    assertEquals(478, report.size());
    writeReport("methane-water-cpa-temperature-ou2015-holdout", report, STATUS);
  }

  /**
   * Checks anchor identity, adjacent H2 isolation, cloning and changed-state repeatability.
   */
  @Test
  void selectedSlopeRemainsLocalAndPreservesAdjacentControls() {
    double slope = selectedSlope();
    double pressure = HumidAir.saturationPressureWater(ANCHOR_TEMPERATURE) / 1.0e5;
    double baselineAnchor = diluteHenry("methane", ANCHOR_TEMPERATURE, pressure, false, slope);
    double candidateAnchor = diluteHenry("methane", ANCHOR_TEMPERATURE, pressure, true, slope);
    assertEquals(baselineAnchor, candidateAnchor, 1.0e-10 * baselineAnchor,
        "anchored methane interaction preserves the 298.15 K control");

    for (double temperature : new double[] {323.15, 573.15}) {
      pressure = HumidAir.saturationPressureWater(temperature) / 1.0e5;
      double baselineHydrogen = diluteHenry("hydrogen", temperature, pressure, false, slope);
      double candidateHydrogen = diluteHenry("hydrogen", temperature, pressure, true, slope);
      assertEquals(baselineHydrogen, candidateHydrogen, 0.0, "methane-water override leaves H2 unchanged");
    }

    State baseline = flash("methane", 545.75, 118.0, false, 0.0, BASELINE_GAS_FEED_MOLES);
    CandidateState candidate = candidateFlash(545.75, 118.0, 0.0, slope);
    State freshBaseline = flash("methane", 545.75, 118.0, false, 0.0, BASELINE_GAS_FEED_MOLES);
    assertEquals(baseline.molality("methane"), freshBaseline.molality("methane"), 1.0e-12,
        "candidate does not mutate new default systems");

    SystemInterface copy = candidate.state.fluid.clone();
    new ThermodynamicOperations(copy).TPflash();
    assertEquals(candidate.state.molality("methane"), molality(copy, "methane"), 1.0e-10, "candidate survives cloning");
    copy.setTemperature(546.75);
    copy.setPressure(119.0);
    new ThermodynamicOperations(copy).TPflash();
    copy.setTemperature(545.75);
    copy.setPressure(118.0);
    new ThermodynamicOperations(copy).TPflash();
    assertEquals(candidate.state.molality("methane"), molality(copy, "methane"), 1.0e-9,
        "candidate survives a changed state and return");
  }

  /**
   * Adds one calibration row with the bounded fit and local sensitivity coordinates.
   */
  private static void addCalibrationRow(List<Map<String, Object>> report, String model, double temperature,
      double pressure, double reference, double base, double slope, double objective, double selected,
      double lowerSensitivitySlope, double lowerSensitivityObjective, double upperSensitivitySlope,
      double upperSensitivityObjective) {
    Map<String, Object> row = record("CH4-" + temperature + "-" + model, IapwsHenryLaw.DATASET_ID, "methane",
        temperature);
    row.put("model", model);
    row.put("observable", "henry_f_over_x_bar");
    row.put("candidate_role", "CALIBRATION_REFERENCE");
    row.put("reference_pressure_bara", pressure);
    row.put("anchor_temperature_K", ANCHOR_TEMPERATURE);
    row.put("anchor_effective_kij", ANCHOR_KIJ);
    row.put("base_kij", base);
    row.put("slope_per_K", slope);
    row.put("effective_kij", base + slope * temperature);
    row.put("selected_slope_per_K", selected);
    row.put("objective_mean_square_log_error", objective);
    row.put("lower_sensitivity_slope_per_K", lowerSensitivitySlope);
    row.put("lower_sensitivity_objective", lowerSensitivityObjective);
    row.put("upper_sensitivity_slope_per_K", upperSensitivitySlope);
    row.put("upper_sensitivity_objective", upperSensitivityObjective);
    row.put("validity_temperature_min_K", ANCHOR_TEMPERATURE);
    row.put("validity_temperature_max_K", REPORT_TEMPERATURES[REPORT_TEMPERATURES.length - 1]);
    observation(row, reference,
        diluteHenry("methane", temperature, pressure, "STATOIL_ECPA_SHARED_SLOPE_CANDIDATE".equals(model), slope));
    row.put("qualification_status", STATUS);
    report.add(row);
  }

  /**
   * Adds one independent holdout row with total-pressure, fugacity and closure information.
   */
  private static void addHoldoutRow(List<Map<String, Object>> report, SourceRow reference, String family, String model,
      double observed, State state, double base, double slope, double selected, double gasFeedMoles) {
    Map<String, Object> row = record(reference.id(), "McGee-1981-" + family, "methane",
        reference.number("temperature_K"));
    row.put("model", model);
    row.put("observable", "mol_per_kg_water");
    row.put("candidate_role", "INDEPENDENT_HOLDOUT_NOT_USED_FOR_FIT");
    row.put("source_pressure_basis", "total");
    row.put("source_pressure_bara", reference.number("total_pressure_bara"));
    row.put("source_nacl_molality", reference.number("nacl_molality_mol_per_kg_water"));
    row.put("gas_feed_moles", gasFeedMoles);
    row.put("anchor_temperature_K", ANCHOR_TEMPERATURE);
    row.put("anchor_effective_kij", ANCHOR_KIJ);
    row.put("base_kij", base);
    row.put("slope_per_K", slope);
    row.put("effective_kij", base + slope * reference.number("temperature_K"));
    row.put("selected_slope_per_K", selected);
    row.put("validity_temperature_min_K", ANCHOR_TEMPERATURE);
    row.put("validity_temperature_max_K", REPORT_TEMPERATURES[REPORT_TEMPERATURES.length - 1]);
    observation(row, observed, state.molality("methane"));
    diagnostics(row, state, "methane");
    row.put("qualification_status", STATUS);
    report.add(row);
  }

  /**
   * Adds one independent Ou et al. pure-water row with total-pressure, uncertainty and closure information.
   */
  private static void addOuHoldoutRow(List<Map<String, Object>> report, SourceRow reference, String model, double base,
      double slope, double selected) {
    double temperature = reference.number("temperature_K");
    Map<String, Object> row = record(reference.id(), "Ou-Geng-Lu-Guo-Qu-Mao-2015-Table2", "methane", temperature);
    row.put("model", model);
    row.put("observable", "mol_per_kg_water");
    row.put("candidate_role", "INDEPENDENT_HOLDOUT_NOT_USED_FOR_FIT");
    row.put("source_role", reference.value("source_role"));
    row.put("source_pressure_basis", "total");
    row.put("source_pressure_MPa", reference.number("total_pressure_MPa"));
    row.put("source_page", reference.number("source_page"));
    row.put("source_relative_uncertainty_percent_upper_bound", 3.0);
    row.put("source_phase_note", "BINARY_EQUILIBRIUM_WITH_REPORTED_LOW_T_HIGH_P_METASTABILITY");
    row.put("candidate_temperature_role",
        temperature < ANCHOR_TEMPERATURE || temperature > REPORT_TEMPERATURES[REPORT_TEMPERATURES.length - 1]
            ? "OUTSIDE_CANDIDATE_RANGE_EXTRAPOLATION"
            : "IN_RANGE_INDEPENDENT_HOLDOUT");
    row.put("anchor_temperature_K", ANCHOR_TEMPERATURE);
    row.put("anchor_effective_kij", ANCHOR_KIJ);
    row.put("base_kij", base);
    row.put("slope_per_K", slope);
    row.put("effective_kij", base + slope * temperature);
    row.put("selected_slope_per_K", selected);
    row.put("validity_temperature_min_K", ANCHOR_TEMPERATURE);
    row.put("validity_temperature_max_K", REPORT_TEMPERATURES[REPORT_TEMPERATURES.length - 1]);
    double pressure = 10.0 * reference.number("total_pressure_MPa");
    double observed = reference.number("methane_molality_mol_per_kg_water");
    boolean candidate = "STATOIL_ECPA_SHARED_SLOPE_CANDIDATE".equals(model);
    observation(row, observed, evaluateOuState(row, temperature, pressure, candidate, slope));
    row.put("qualification_status", STATUS);
    report.add(row);
  }

  /**
   * Evaluates a binary tie line at fixed temperature and pressure. Only a single phase triggers a feed retry. The
   * actual liquid water mass gives the molality basis without a brine inventory iteration.
   *
   * @param row diagnostic record receiving the equilibrium state
   * @param temperature temperature in kelvin
   * @param pressure total pressure in bara
   * @param candidate whether to apply the frozen candidate
   * @param slope anchored temperature coefficient in reciprocal kelvin
   * @return methane molality in mol per kg liquid water
   */
  private static double evaluateOuState(Map<String, Object> row, double temperature, double pressure, boolean candidate,
      double slope) {
    double waterFeed = 1.0 / IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL;
    String context = row.get("point_id") + " " + row.get("model");
    for (double methaneFeed : new double[] {BASELINE_GAS_FEED_MOLES, 5.0, 2.0, 1.0, 0.5, 0.25, 0.125}) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
      fluid.addComponent("methane", methaneFeed);
      fluid.addComponent("water", waterFeed);
      fluid.setMixingRule(10);
      if (candidate) {
        fluid.init(0);
        applyCandidate(fluid, slope);
      }
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      if (fluid.getNumberOfPhases() == 1) {
        continue;
      }
      assertEquals(2, fluid.getNumberOfPhases(), context);
      // At high pressure the methane-rich phase can be dense, and hot water can be labelled OIL.
      // Identify the binary tie-line ends by composition and retain both native phase labels.
      PhaseInterface first = fluid.getPhase(0);
      PhaseInterface second = fluid.getPhase(1);
      boolean waterFirst = first.getComponent("water").getx() > second.getComponent("water").getx();
      PhaseInterface liquid = waterFirst ? first : second;
      PhaseInterface gas = waterFirst ? second : first;
      double waterFraction = liquid.getComponent("water").getx();
      assertTrue(waterFraction > 0.5 && waterFraction > gas.getComponent("water").getx()
          && liquid.getMolarVolume() < gas.getMolarVolume(), context);
      double balance = 0.0;
      double residual = 0.0;
      double[] feed = {methaneFeed, waterFeed};
      assertEquals(feed.length, fluid.getNumberOfComponents(), context);
      for (int k = 0; k < feed.length; k++) {
        assertEquals(0, liquid.getComponent(k).getIonicCharge(), context);
        double total = gas.getComponent(k).getNumberOfMolesInPhase() + liquid.getComponent(k).getNumberOfMolesInPhase();
        balance = Math.max(balance, Math.abs(total - feed[k]) / Math.max(1.0, feed[k]));
        residual = Math.max(residual, Math.abs(Math.log(gas.getFugacity(k) / liquid.getFugacity(k))));
      }
      assertTrue(balance <= 1.0e-10, context + " component balance " + balance);
      assertTrue(residual <= 1.0e-8, context + " molecular log-fugacity residual " + residual);
      double waterMass = liquid.getComponent("water").getNumberOfMolesInPhase()
          * liquid.getComponent("water").getMolarMass();
      double molality = liquid.getComponent("methane").getNumberOfMolesInPhase() / waterMass;
      assertTrue(waterMass > 0.0 && molality > 0.0 && gas.getComponent("methane").getNumberOfMolesInPhase() > 0.0,
          context);
      row.put("water_rich_phase_water_x", waterFraction);
      row.put("methane_rich_phase_water_x", gas.getComponent("water").getx());
      row.put("gas_feed_moles", methaneFeed);
      row.put("actual_total_pressure_bara", fluid.getPressure());
      row.put("actual_guest_partial_pressure_bara", gas.getComponent("methane").getx() * fluid.getPressure());
      row.put("actual_guest_fugacity_bara", gas.getFugacity(gas.getComponent("methane").getComponentNumber()));
      row.put("actual_nacl_molality", 0.0);
      row.put("aqueous_water_mass_kg", waterMass);
      row.put("aqueous_guest_molality", molality);
      row.put("normalized_component_balance_residual", balance);
      row.put("aqueous_charge_residual_mol", 0.0);
      row.put("molecular_log_fugacity_residual", residual);
      row.put("ion_moles_outside_aqueous", 0.0);
      row.put("phase_types", gas.getType().name() + "+" + liquid.getType().name());
      return molality;
    }
    throw new AssertionError(context + " no two-phase split on the methane inventory grid");
  }

  /**
   * Returns the deterministic golden-section minimum of the one-parameter log-Henry objective.
   */
  private static synchronized double selectedSlope() {
    if (selectedSlope != null) {
      return selectedSlope.doubleValue();
    }
    double left = LOWER_SLOPE;
    double right = UPPER_SLOPE;
    double ratio = (Math.sqrt(5.0) - 1.0) / 2.0;
    double first = right - ratio * (right - left);
    double second = left + ratio * (right - left);
    double firstObjective = objective(first);
    double secondObjective = objective(second);
    for (int iteration = 0; iteration < 48; iteration++) {
      if (firstObjective <= secondObjective) {
        right = second;
        second = first;
        secondObjective = firstObjective;
        first = right - ratio * (right - left);
        firstObjective = objective(first);
      } else {
        left = first;
        first = second;
        firstObjective = secondObjective;
        second = left + ratio * (right - left);
        secondObjective = objective(second);
      }
    }
    selectedSlope = Double.valueOf((left + right) / 2.0);
    return selectedSlope.doubleValue();
  }

  /**
   * Calculates mean squared log Henry error over calibration temperatures only.
   */
  private static double objective(double slope) {
    double sum = 0.0;
    for (double temperature : CALIBRATION_TEMPERATURES) {
      double pressure = HumidAir.saturationPressureWater(temperature) / 1.0e5;
      double reference = IapwsHenryLaw.getHenryCoefficientBar("methane", temperature);
      double residual = Math.log(diluteHenry("methane", temperature, pressure, true, slope) / reference);
      sum += residual * residual;
    }
    return sum / CALIBRATION_TEMPERATURES.length;
  }

  /**
   * Evaluates a forced-aqueous infinite-dilution Henry coefficient with an optional local candidate.
   */
  private static double diluteHenry(String guest, double temperature, double pressure, boolean candidate,
      double slope) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    fluid.addComponent("water", 1.0);
    fluid.addComponent(guest, 1.0e-10);
    fluid.setMixingRule(10);
    if (candidate) {
      fluid.init(0);
      applyCandidate(fluid, slope);
    }
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.setBeta(1.0);
    fluid.init(1);
    double result = fluid.getPhase(0).getComponent(guest).getFugacityCoefficient() * pressure;
    assertTrue(Double.isFinite(result) && result > 0.0, "finite infinite-dilution Henry coefficient");
    return result;
  }

  /**
   * Locates a gas-aqueous candidate state over a bounded reservoir grid without fitting a parameter.
   */
  private static CandidateState candidateFlash(double temperature, double pressure, double salt, double slope) {
    for (double methaneInventory : CANDIDATE_GAS_FEED_MOLES) {
      try {
        State state = flash("methane", temperature, pressure, false, salt, methaneInventory,
            fluid -> applyCandidate(fluid, slope));
        return new CandidateState(state, methaneInventory);
      } catch (AssertionError error) {
        if (error.getMessage() == null || !error.getMessage().contains("gas and aqueous only")) {
          throw error;
        }
      }
    }
    throw new AssertionError("no gas-aqueous candidate topology at T=" + temperature + " K, P=" + pressure
        + " bara and NaCl=" + salt + " mol/kg");
  }

  /**
   * Applies the anchored shared methane-water coefficient to every configured EOS phase.
   */
  private static void applyCandidate(SystemInterface fluid, double slope) {
    double base = baseForSlope(slope);
    for (int phaseIndex = 0; phaseIndex < fluid.getMaxNumberOfPhases(); phaseIndex++) {
      PhaseInterface phase = fluid.getPhase(phaseIndex);
      if (!(phase instanceof PhaseEosInterface) || !phase.hasComponent("water") || !phase.hasComponent("methane")) {
        continue;
      }
      int water = phase.getComponent("water").getComponentNumber();
      int methane = phase.getComponent("methane").getComponentNumber();
      EosMixingRulesInterface mixingRule = ((PhaseEosInterface) phase).getEosMixingRule();
      mixingRule.setBinaryInteractionParameter(water, methane, base);
      mixingRule.setBinaryInteractionParameter(methane, water, base);
      mixingRule.setBinaryInteractionParameterT1(water, methane, slope);
    }
  }

  /**
   * Converts the anchored slope into the native base-plus-slope-times-temperature form.
   */
  private static double baseForSlope(double slope) {
    return ANCHOR_KIJ - slope * ANCHOR_TEMPERATURE;
  }

  /** Candidate state together with the non-fitted reservoir inventory that preserves two phases. */
  private static final class CandidateState {
    private final State state;
    private final double gasFeedMoles;

    private CandidateState(State state, double gasFeedMoles) {
      this.state = state;
      this.gasFeedMoles = gasFeedMoles;
    }
  }
}
