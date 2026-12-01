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
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * No-fit CPA-MM assessment on independent KCl solubility and frozen mixed-brine and hydrate holdouts.
 *
 * <p>
 * Kamps KCl states are independent single-salt evidence. Mousavi-Chapoy-Burgass Table A.24 and Dholabhai K10/K15 are
 * holdouts and are never used to select a coefficient. The calculation records the current production model; it does
 * not apply an empirical temperature offset, alter a model parameter, or assign a physical-accuracy passband.
 * </p>
 *
 * @author OpenAI
 * @version 1.0
 */
class ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest {
  private static final String TABLE_A24 = "/data/chemistry_benchmarks/co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv";
  private static final String DHOLABHAI = "/data/chemistry_benchmarks/co2_kcl_hydrate_dholabhai1993.csv";
  private static final String OUTPUT = "target/electrolyte-cpa-mm-co2-brine-holdout-assessment.csv";
  private static final double WATER_MOLAR_MASS = 0.01801528;
  private static final double NACL_MOLAR_MASS = 0.05844277;
  private static final double KCL_MOLAR_MASS = 0.0745513;
  private static final double CACL2_MOLAR_MASS = 0.110984;
  private static final double MGCL2_MOLAR_MASS = 0.095211;
  private static final double CO2_FEED_MOLES = 10.0;

  /**
   * Retains CPA-MM results on source-separated single-salt, mixed-brine and hydrate evidence.
   *
   * @throws Exception if a fixture or the retained assessment cannot be read or written
   */
  @Tag("slow")
  @Test
  void currentModelRetainsSourceSeparatedHoldoutResults() throws Exception {
    List<String> rows = new ArrayList<String>();
    rows.add("role,family,point_id,temperature_K,pressure_bara,nacl_molality,kcl_molality,cacl2_molality,"
        + "mgcl2_molality,source_value,model_value,signed_residual,matched_pure_water_value,"
        + "log_brine_to_pure_water,water_activity,matched_pure_water_activity,water_activity_delta,"
        + "guest_co2_fugacity_bara,matched_guest_co2_fugacity_bara,log_guest_fugacity_ratio,"
        + "effective_f_over_x_bara,matched_effective_f_over_x_bara,log_effective_f_over_x_ratio,"
        + "decomposition_identity_residual,component_balance_residual_mol,phase_types,disposition");

    Metrics kampsLow = new Metrics();
    Metrics kampsHigh = new Metrics();
    for (SolubilityPoint point : kampsHoldouts()) {
      SolubilityResult model = solveSolubility(point.temperatureK, point.pressureBara, 0.0, point.kclMolality, 0.0,
          0.0);
      SolubilityResult pure = solveSolubility(point.temperatureK, point.pressureBara, 0.0, 0.0, 0.0, 0.0);
      double residual = Math.log(model.co2Molality / point.sourceValue);
      ("LOW".equals(point.family) ? kampsLow : kampsHigh).add(residual);
      rows.add(solubilityRow("IDENTIFICATION", "KAMPS-" + point.family, point, model, pure, residual));
    }

    Metrics mixed = new Metrics();
    PreparedBrine recipe = PreparedBrine.tableA24();
    for (SolubilityPoint point : loadTableA24()) {
      SolubilityResult model = solveSolubility(point.temperatureK, point.pressureBara, recipe.nacl, recipe.kcl,
          recipe.cacl2, recipe.mgcl2);
      SolubilityResult pure = solveSolubility(point.temperatureK, point.pressureBara, 0.0, 0.0, 0.0, 0.0);
      double residual = Math.log(model.molecularMoleFraction / point.sourceValue);
      mixed.add(residual);
      rows.add(solubilityRow("HOLDOUT", "TABLE-A24-MIXED", point, model, pure, residual));
    }

    Metrics k10 = new Metrics();
    Metrics k15 = new Metrics();
    List<String> hydrateFailures = new ArrayList<String>();
    for (HydratePoint point : loadDholabhai()) {
      try {
        HydrateResult result = solveHydrate(point);
        double residual = result.temperatureK - point.temperatureK;
        ("K10".equals(point.recipe) ? k10 : k15).add(residual);
        rows.add(hydrateRow(point, result, residual));
      } catch (IsNaNException ex) {
        hydrateFailures.add(point.recipe + " at " + point.pressureBara + " bara: " + ex.getMessage());
        rows.add(failedHydrateRow(point));
      }
    }

    rows.add(kampsLow.summary("SUMMARY", "KAMPS-LOW", "independent_single_salt_identification"));
    rows.add(kampsHigh.summary("SUMMARY", "KAMPS-HIGH", "independent_single_salt_identification"));
    rows.add(mixed.summary("SUMMARY", "TABLE-A24-MIXED", "frozen_mixed_brine_holdout"));
    rows.add(k10.summary("SUMMARY", "DHOLABHAI-K10", "frozen_hydrate_holdout"));
    rows.add(k15.summary("SUMMARY", "DHOLABHAI-K15", "frozen_hydrate_holdout"));

    int width = rows.get(0).split(",", -1).length;
    for (String row : rows) {
      assertEquals(width, row.split(",", -1).length, "stable evidence schema");
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
    assertTrue(hydrateFailures.isEmpty(), "Hydrate numerical qualification failed: " + hydrateFailures);
    assertEquals(14, kampsLow.count + kampsHigh.count, "all frozen Kamps transfer states");
    assertEquals(18, mixed.count, "all Table A.24 states");
    assertEquals(4, k10.count, "all K10 states");
    assertEquals(4, k15.count, "all K15 states");
  }

  /**
   * Checks summary schema and column placement independently of thermodynamic convergence.
   */
  @Test
  void summaryRowsRetainSchema() {
    Metrics metrics = new Metrics();
    String[] empty = metrics.summary("SUMMARY", "TEST", "holdout").split(",", -1);
    assertEquals(27, empty.length);
    assertEquals("", empty[11]);
    assertEquals("", empty[25]);
    assertEquals("count=0;no_converged_results;holdout", empty[26]);

    metrics.add(2.0);
    String[] populated = metrics.summary("SUMMARY", "TEST", "holdout").split(",", -1);
    assertEquals(27, populated.length);
    assertEquals("2.0", populated[11]);
    assertEquals("", populated[25]);
    assertEquals("count=1;rmse=2.0;max_abs=2.0;holdout", populated[26]);
  }

  /**
   * Solves a source pressure on a one-kilogram final aqueous-water basis.
   *
   * @param temperatureK temperature in K
   * @param pressureBara total pressure in bara
   * @param nacl NaCl formula-unit molality
   * @param kcl KCl formula-unit molality
   * @param cacl2 CaCl2 formula-unit molality
   * @param mgcl2 MgCl2 formula-unit molality
   * @return converged production-model result
   */
  private static SolubilityResult solveSolubility(double temperatureK, double pressureBara, double nacl, double kcl,
      double cacl2, double mgcl2) {
    double waterFeedMoles = 1.0 / WATER_MOLAR_MASS;
    for (int iteration = 0; iteration < 20; iteration++) {
      SystemInterface fluid = new SystemElectrolyteCPAMM(temperatureK, pressureBara);
      fluid.addComponent("CO2", CO2_FEED_MOLES);
      fluid.addComponent("water", waterFeedMoles);
      addSalt(fluid, nacl, kcl, cacl2, mgcl2);
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), "CPA-MM must retain an aqueous phase");
      PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
      double waterMoles = aqueous.getComponent("water").getNumberOfMolesInPhase();
      double waterCorrection = 1.0 / WATER_MOLAR_MASS - waterMoles;
      if (Math.abs(waterCorrection * WATER_MOLAR_MASS) > 1.0e-8) {
        waterFeedMoles += waterCorrection;
        continue;
      }

      PhaseInterface guest = mostCo2RichNonaqueousPhase(fluid);
      double co2Moles = aqueous.getComponent("CO2").getNumberOfMolesInPhase();
      double molecularFraction = co2Moles / (co2Moles + waterMoles);
      double molality = co2Moles / (waterMoles * WATER_MOLAR_MASS);
      int water = aqueous.getComponent("water").getComponentNumber();
      double waterActivity = aqueous.getComponent("water").getx() * aqueous.getActivityCoefficient(water);
      double balance = maximumComponentBalanceResidual(fluid, waterFeedMoles, nacl, kcl, cacl2, mgcl2);
      double guestFugacity = guest.getFugacity("CO2");
      double effectiveFOverX = guestFugacity / molecularFraction;
      assertTrue(balance < 1.0e-8, "CPA-MM component balance");
      assertTrue(Double.isFinite(molality) && molality > 0.0, "finite dissolved CO2");
      assertTrue(Double.isFinite(waterActivity) && waterActivity > 0.0,
          "finite water-activity proxy at " + temperatureK + " K and " + pressureBara + " bara: " + waterActivity);
      assertTrue(Double.isFinite(guestFugacity) && guestFugacity > 0.0, "finite guest fugacity");
      return new SolubilityResult(molecularFraction, molality, waterActivity, guestFugacity, effectiveFOverX, balance,
          phaseTypes(fluid));
    }
    throw new AssertionError("CPA-MM aqueous-water inventory iteration did not converge");
  }

  /**
   * Adds an electroneutral chloride inventory.
   *
   * @param fluid target fluid
   * @param nacl NaCl formula-unit moles
   * @param kcl KCl formula-unit moles
   * @param cacl2 CaCl2 formula-unit moles
   * @param mgcl2 MgCl2 formula-unit moles
   */
  private static void addSalt(SystemInterface fluid, double nacl, double kcl, double cacl2, double mgcl2) {
    if (nacl > 0.0) {
      fluid.addComponent("Na+", nacl);
    }
    if (kcl > 0.0) {
      fluid.addComponent("K+", kcl);
    }
    if (cacl2 > 0.0) {
      fluid.addComponent("Ca++", cacl2);
    }
    if (mgcl2 > 0.0) {
      fluid.addComponent("Mg++", mgcl2);
    }
    double chloride = nacl + kcl + 2.0 * cacl2 + 2.0 * mgcl2;
    if (chloride > 0.0) {
      fluid.addComponent("Cl-", chloride);
    }
  }

  /**
   * Finds the CO2-rich guest phase.
   *
   * @param fluid flashed fluid
   * @return most CO2-rich nonaqueous phase
   */
  private static PhaseInterface mostCo2RichNonaqueousPhase(SystemInterface fluid) {
    PhaseInterface selected = null;
    double maximum = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      if (candidate.getType() != PhaseType.AQUEOUS && candidate.hasComponent("CO2")
          && candidate.getComponent("CO2").getx() > maximum) {
        selected = candidate;
        maximum = candidate.getComponent("CO2").getx();
      }
    }
    assertNotNull(selected, "CPA-MM must retain a nonaqueous CO2 reservoir");
    return selected;
  }

  /**
   * Returns the largest absolute component inventory residual.
   *
   * @param fluid flashed fluid
   * @param water water feed moles
   * @param nacl NaCl formula-unit moles
   * @param kcl KCl formula-unit moles
   * @param cacl2 CaCl2 formula-unit moles
   * @param mgcl2 MgCl2 formula-unit moles
   * @return maximum absolute residual in mol
   */
  private static double maximumComponentBalanceResidual(SystemInterface fluid, double water, double nacl, double kcl,
      double cacl2, double mgcl2) {
    double maximum = 0.0;
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      String name = fluid.getPhase(0).getComponent(component).getComponentName();
      double expected = feedMoles(name, water, nacl, kcl, cacl2, mgcl2);
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getPhase(phase).getComponent(component).getNumberOfMolesInPhase();
      }
      maximum = Math.max(maximum, Math.abs(recovered - expected));
    }
    return maximum;
  }

  /**
   * Returns the known feed amount for one component.
   *
   * @param name component name
   * @param water water feed moles
   * @param nacl NaCl formula-unit moles
   * @param kcl KCl formula-unit moles
   * @param cacl2 CaCl2 formula-unit moles
   * @param mgcl2 MgCl2 formula-unit moles
   * @return feed moles
   */
  private static double feedMoles(String name, double water, double nacl, double kcl, double cacl2, double mgcl2) {
    if ("CO2".equals(name)) {
      return CO2_FEED_MOLES;
    }
    if ("water".equals(name)) {
      return water;
    }
    if ("Na+".equals(name)) {
      return nacl;
    }
    if ("K+".equals(name)) {
      return kcl;
    }
    if ("Ca++".equals(name)) {
      return cacl2;
    }
    if ("Mg++".equals(name)) {
      return mgcl2;
    }
    if ("Cl-".equals(name)) {
      return nacl + kcl + 2.0 * cacl2 + 2.0 * mgcl2;
    }
    return 0.0;
  }

  /**
   * Solves one Dholabhai hydrate endpoint with the unchanged production hydrate model.
   *
   * @param point source endpoint
   * @return calculated hydrate result
   * @throws Exception if the hydrate operation fails
   */
  private static HydrateResult solveHydrate(HydratePoint point) throws Exception {
    double kcl = point.kclWeightPercent / (100.0 - point.kclWeightPercent) / KCL_MOLAR_MASS;
    SystemInterface fluid = new SystemElectrolyteCPAMM(283.15, point.pressureBara);
    fluid.addComponent("CO2", CO2_FEED_MOLES);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS);
    addSalt(fluid, 0.0, kcl, 0.0, 0.0);
    fluid.setMixingRule(10);
    fluid.setHydrateCheck(true);
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.hydrateFormationTemperature();
    HydrateFormationTemperatureFlash flash = (HydrateFormationTemperatureFlash) operations.getOperation();
    assertTrue(flash.getDiagnostics().isSaturatedCO2Boundary(), point.recipe + " stable and balanced CO2/brine split");
    assertTrue(Double.isFinite(fluid.getTemperature()), point.recipe + " finite hydrate temperature");
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), point.recipe + " aqueous phase");
    PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
    int water = aqueous.getComponent("water").getComponentNumber();
    double activity = aqueous.getComponent("water").getx() * aqueous.getActivityCoefficient(water);
    PhaseInterface guest = mostCo2RichNonaqueousPhase(fluid);
    return new HydrateResult(fluid.getTemperature(), activity, guest.getFugacity("CO2"), phaseTypes(fluid));
  }

  /**
   * Returns a stable phase-type string.
   *
   * @param fluid flashed fluid
   * @return plus-separated phase types
   */
  private static String phaseTypes(SystemInterface fluid) {
    List<String> phases = new ArrayList<String>();
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      phases.add(fluid.getPhase(phase).getType().toString());
    }
    return String.join("+", phases);
  }

  /** Returns the fourteen source-frozen Kamps transfer points. */
  private static List<SolubilityPoint> kampsHoldouts() {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    points.add(new SolubilityPoint("KAMPS-011", "HIGH", 313.2, 26.17, 4.05, 0.3666));
    points.add(new SolubilityPoint("KAMPS-014", "LOW", 313.25, 18.33, 1.994, 0.3052));
    points.add(new SolubilityPoint("KAMPS-024", "HIGH", 333.1, 49.27, 4.05, 0.4644));
    points.add(new SolubilityPoint("KAMPS-028", "LOW", 333.15, 37.15, 1.994, 0.4201));
    points.add(new SolubilityPoint("KAMPS-043", "HIGH", 353.1, 54.05, 4.05, 0.3975));
    points.add(new SolubilityPoint("KAMPS-037", "LOW", 353.05, 33.52, 1.942, 0.3111));
    points.add(new SolubilityPoint("KAMPS-052", "HIGH", 373.05, 45.08, 3.998, 0.2879));
    points.add(new SolubilityPoint("KAMPS-057", "LOW", 373.1, 33.85, 1.942, 0.2612));
    points.add(new SolubilityPoint("KAMPS-065", "HIGH", 393.05, 32.95, 3.998, 0.1852));
    points.add(new SolubilityPoint("KAMPS-071", "LOW", 393.1, 43.31, 1.942, 0.2885));
    points.add(new SolubilityPoint("KAMPS-077", "HIGH", 413.0, 39.32, 3.998, 0.1958));
    points.add(new SolubilityPoint("KAMPS-087", "LOW", 413.1, 31.68, 1.942, 0.1872));
    points.add(new SolubilityPoint("KAMPS-098", "HIGH", 433.05, 42.09, 3.998, 0.1866));
    points.add(new SolubilityPoint("KAMPS-095", "LOW", 433.05, 31.37, 1.942, 0.1643));
    return points;
  }

  /**
   * Loads the eighteen Table A.24 mixed-brine holdouts.
   *
   * @return source points
   * @throws Exception if the fixture cannot be read
   */
  private static List<SolubilityPoint> loadTableA24() throws Exception {
    InputStream stream = ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest.class.getResourceAsStream(TABLE_A24);
    assertNotNull(stream, TABLE_A24);
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("point_id") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        points.add(new SolubilityPoint(fields[0], fields[1], Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3]), 0.0, Double.parseDouble(fields[4])));
      }
    }
    return points;
  }

  /**
   * Loads the eight Dholabhai K10/K15 holdouts.
   *
   * @return source points
   * @throws Exception if the fixture cannot be read
   */
  private static List<HydratePoint> loadDholabhai() throws Exception {
    InputStream stream = ElectrolyteCPAMMCO2BrineHoldoutAssessmentTest.class.getResourceAsStream(DHOLABHAI);
    assertNotNull(stream, DHOLABHAI);
    List<HydratePoint> points = new ArrayList<HydratePoint>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("recipe") || line.trim().isEmpty()) {
          continue;
        }
        String[] fields = line.split(",");
        points.add(new HydratePoint(fields[0], Double.parseDouble(fields[1]), 10.0 * Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3])));
      }
    }
    return points;
  }

  /** Formats one solubility evidence row. */
  private static String solubilityRow(String role, String family, SolubilityPoint point, SolubilityResult model,
      SolubilityResult pure, double residual) {
    double modelValue = family.startsWith("KAMPS") ? model.co2Molality : model.molecularMoleFraction;
    double pureValue = family.startsWith("KAMPS") ? pure.co2Molality : pure.molecularMoleFraction;
    double logDissolved = Math.log(model.molecularMoleFraction / pure.molecularMoleFraction);
    double logGuest = Math.log(model.guestFugacityBara / pure.guestFugacityBara);
    double logEffective = Math.log(model.effectiveFOverXBara / pure.effectiveFOverXBara);
    double identity = logDissolved - logGuest + logEffective;
    assertEquals(0.0, identity, 1.0e-12, "molecular-fraction fugacity decomposition");
    PreparedBrine recipe = family.startsWith("KAMPS") ? new PreparedBrine(0.0, point.kclMolality, 0.0, 0.0)
        : PreparedBrine.tableA24();
    return row(role, family, point.pointId, point.temperatureK, point.pressureBara, recipe.nacl, recipe.kcl,
        recipe.cacl2, recipe.mgcl2, point.sourceValue, modelValue, residual, pureValue, logDissolved,
        model.waterActivity, pure.waterActivity, model.waterActivity - pure.waterActivity, model.guestFugacityBara,
        pure.guestFugacityBara, logGuest, model.effectiveFOverXBara, pure.effectiveFOverXBara, logEffective, identity,
        model.componentBalanceResidual, model.phaseTypes, "numerically_accepted_not_physically_qualified");
  }

  /** Formats one hydrate evidence row. */
  private static String hydrateRow(HydratePoint point, HydrateResult result, double residual) {
    double kcl = point.kclWeightPercent / (100.0 - point.kclWeightPercent) / KCL_MOLAR_MASS;
    return row("HOLDOUT", "DHOLABHAI-" + point.recipe, point.recipe + "-" + format(point.pressureBara),
        result.temperatureK, point.pressureBara, 0.0, kcl, 0.0, 0.0, point.temperatureK, result.temperatureK, residual,
        null, null, result.waterActivity, null, null, result.guestFugacityBara, null, null, null, null, null, null,
        null, result.phaseTypes, "numerically_accepted_not_physically_qualified");
  }

  /**
   * Retains the source endpoint when the production hydrate solver reports nonconvergence.
   *
   * @param point source endpoint
   * @return evidence row with no invented model result
   */
  private static String failedHydrateRow(HydratePoint point) {
    double kcl = point.kclWeightPercent / (100.0 - point.kclWeightPercent) / KCL_MOLAR_MASS;
    Object[] fields = new Object[27];
    fields[0] = "HOLDOUT";
    fields[1] = "DHOLABHAI-" + point.recipe;
    fields[2] = point.recipe + "-" + format(point.pressureBara);
    fields[4] = point.pressureBara;
    fields[5] = 0.0;
    fields[6] = kcl;
    fields[7] = 0.0;
    fields[8] = 0.0;
    fields[9] = point.temperatureK;
    fields[26] = "numerical_failure_no_hydrate_temperature";
    return row(fields);
  }

  /** Formats a fixed-width CSV row. */
  private static String row(Object... values) {
    List<String> fields = new ArrayList<String>();
    for (Object value : values) {
      fields.add(value == null ? "" : String.format(Locale.ROOT, "%s", value));
    }
    return String.join(",", fields);
  }

  /** Formats one finite number for an identifier. */
  private static String format(double value) {
    return String.format(Locale.ROOT, "%.5g", value);
  }

  /** One source solubility state. */
  private static final class SolubilityPoint {
    private final String pointId;
    private final String family;
    private final double temperatureK;
    private final double pressureBara;
    private final double kclMolality;
    private final double sourceValue;

    /** Creates a source solubility state. */
    private SolubilityPoint(String pointId, String family, double temperatureK, double pressureBara, double kclMolality,
        double sourceValue) {
      this.pointId = pointId;
      this.family = family;
      this.temperatureK = temperatureK;
      this.pressureBara = pressureBara;
      this.kclMolality = kclMolality;
      this.sourceValue = sourceValue;
    }
  }

  /** One source hydrate state. */
  private static final class HydratePoint {
    private final String recipe;
    private final double kclWeightPercent;
    private final double pressureBara;
    private final double temperatureK;

    /** Creates a source hydrate state. */
    private HydratePoint(String recipe, double kclWeightPercent, double pressureBara, double temperatureK) {
      this.recipe = recipe;
      this.kclWeightPercent = kclWeightPercent;
      this.pressureBara = pressureBara;
      this.temperatureK = temperatureK;
    }
  }

  /** Exact Table A.24 hydrated-reagent preparation on final-water molality basis. */
  private static final class PreparedBrine {
    private final double nacl;
    private final double kcl;
    private final double cacl2;
    private final double mgcl2;

    /** Creates a prepared brine. */
    private PreparedBrine(double nacl, double kcl, double cacl2, double mgcl2) {
      this.nacl = nacl;
      this.kcl = kcl;
      this.cacl2 = cacl2;
      this.mgcl2 = mgcl2;
    }

    /** Returns the source-reconciled Table A.24 preparation. */
    private static PreparedBrine tableA24() {
      double naclMoles = 0.25813 / NACL_MOLAR_MASS;
      double kclMoles = 0.00348 / KCL_MOLAR_MASS;
      double cacl2Moles = 0.04009 / (CACL2_MOLAR_MASS + 2.0 * WATER_MOLAR_MASS);
      double mgcl2Moles = 0.03105 / (MGCL2_MOLAR_MASS + 6.0 * WATER_MOLAR_MASS);
      double finalWater = 1.0 + 2.0 * cacl2Moles * WATER_MOLAR_MASS + 6.0 * mgcl2Moles * WATER_MOLAR_MASS;
      return new PreparedBrine(naclMoles / finalWater, kclMoles / finalWater, cacl2Moles / finalWater,
          mgcl2Moles / finalWater);
    }
  }

  /** One converged solubility calculation. */
  private static final class SolubilityResult {
    private final double molecularMoleFraction;
    private final double co2Molality;
    private final double waterActivity;
    private final double guestFugacityBara;
    private final double effectiveFOverXBara;
    private final double componentBalanceResidual;
    private final String phaseTypes;

    /** Creates a retained solubility result. */
    private SolubilityResult(double molecularMoleFraction, double co2Molality, double waterActivity,
        double guestFugacityBara, double effectiveFOverXBara, double componentBalanceResidual, String phaseTypes) {
      this.molecularMoleFraction = molecularMoleFraction;
      this.co2Molality = co2Molality;
      this.waterActivity = waterActivity;
      this.guestFugacityBara = guestFugacityBara;
      this.effectiveFOverXBara = effectiveFOverXBara;
      this.componentBalanceResidual = componentBalanceResidual;
      this.phaseTypes = phaseTypes;
    }
  }

  /** One converged hydrate calculation. */
  private static final class HydrateResult {
    private final double temperatureK;
    private final double waterActivity;
    private final double guestFugacityBara;
    private final String phaseTypes;

    /** Creates a retained hydrate result. */
    private HydrateResult(double temperatureK, double waterActivity, double guestFugacityBara, String phaseTypes) {
      this.temperatureK = temperatureK;
      this.waterActivity = waterActivity;
      this.guestFugacityBara = guestFugacityBara;
      this.phaseTypes = phaseTypes;
    }
  }

  /** Accumulates source-separated residual statistics. */
  private static final class Metrics {
    private int count;
    private double sum;
    private double squareSum;
    private double maximumAbsolute;

    /** Adds one finite signed residual. */
    private void add(double residual) {
      assertTrue(Double.isFinite(residual), "finite assessment residual");
      count++;
      sum += residual;
      squareSum += residual * residual;
      maximumAbsolute = Math.max(maximumAbsolute, Math.abs(residual));
    }

    /**
     * Returns a stable summary row.
     *
     * @param role evidence role
     * @param family source family
     * @param disposition source role description
     * @return fixed-width summary row
     */
    private String summary(String role, String family, String disposition) {
      Object[] fields = new Object[27];
      fields[0] = role;
      fields[1] = family;
      fields[2] = family;
      if (count == 0) {
        fields[26] = "count=0;no_converged_results;" + disposition;
      } else {
        fields[11] = sum / count;
        fields[26] = "count=" + count + ";rmse=" + Math.sqrt(squareSum / count) + ";max_abs=" + maximumAbsolute + ";"
            + disposition;
      }
      return row(fields);
    }
  }
}
