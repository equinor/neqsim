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
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentGePitzer;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * No-fit transfer assessment of the Latrach-Jackson-Rabiei (2025) CO2-KCl Pitzer lambda/zeta candidate.
 *
 * <p>
 * The source-overlapping Kamps states are calibration-compatibility evidence only. Mousavi A11-A13, Table A.24 and
 * Dholabhai K10/K15 endpoint states remain frozen independent holdouts. The source-reported CO2-Cl lambda differs by a
 * factor of ten from the pinned public-domain PHREEQC row, so both conventions are retained and neither is activated in
 * production.
 * </p>
 */
class PitzerKClLatrach2025TransferAssessmentTest {
  private static final String KAMPS = "/data/chemistry_benchmarks/co2_kcl_solubility_kamps2007_thermoml.csv";
  private static final String MOUSAVI = "/data/chemistry_benchmarks/co2_kcl_solubility_mousavi_chapoy_burgass2024.csv";
  private static final String TABLE_A24 = "/data/chemistry_benchmarks/co2_mixed_brine_solubility_mousavi_chapoy_burgass2024_table_a24.csv";
  private static final String DHOLABHAI = "/data/chemistry_benchmarks/co2_kcl_hydrate_dholabhai1993.csv";
  private static final String NACL_CONTROL = "/data/chemistry_benchmarks/co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv";
  private static final String CACL2_CONTROL = "/data/chemistry_benchmarks/co2_water_cacl2_mgcl2_solubility_liu2021.csv";
  private static final String OUTPUT = "target/pitzer-kcl-latrach2025-transfer-assessment.csv";
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final double NACL_MOLAR_MASS_KG_PER_MOL = 0.05844277;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final double MAX_CO2_FEED_MOLES = 80.0;
  private static final double AQUEOUS_WATER_MASS_TOLERANCE_KG = 1.0e-8;

  private enum Convention {
    BASELINE(0.051, -0.005, 0.0, "pinned_phreeqc_rows_explicit_zero_zeta"),
    LATRACH_CATALOG_CL(0.06554669, -0.005, -0.00960956, "latrach_k_lambda_zeta_with_pinned_phreeqc_cl"),
    LATRACH_REPORTED_CL(0.06554669, -0.05, -0.00960956, "latrach_k_lambda_zeta_with_source_reported_cl");

    private final double lambdaK;
    private final double lambdaCl;
    private final double zetaK;
    private final String note;

    Convention(double lambdaK, double lambdaCl, double zetaK, String note) {
      this.lambdaK = lambdaK;
      this.lambdaCl = lambdaCl;
      this.zetaK = zetaK;
      this.note = note;
    }
  }

  @Tag("slow")
  @Test
  void sourcedCandidateRetainsConventionDiscriminatorAndFrozenHoldouts() throws Exception {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    points.addAll(loadKamps());
    points.addAll(loadMousavi());
    points.addAll(loadTableA24());
    points.addAll(loadAdjacentSolubilityControls());
    List<HydratePoint> hydratePoints = loadDholabhaiEndpoints();
    hydratePoints.add(new HydratePoint("BURGASS-NACL5-P3243", "BURGASS_NACL_HYDRATE_CONTROL", 5.0, 32.43, 278.9, true));
    assertEquals(22, points.size());
    assertEquals(5, hydratePoints.size());

    List<String> rows = new ArrayList<String>();
    rows.add("row_type,family,point_id,convention,temperature_K,pressure_bara,observable,"
        + "measured,model,residual,water_activity,neutral_co2_log_gamma,guest_fugacity_bara,"
        + "effective_f_over_x_bara,component_balance_residual_mol,"
        + "molecular_log_fugacity_or_hydrate_residual,status,note");
    Map<String, EnumMap<Convention, Summary>> summaries = new LinkedHashMap<String, EnumMap<Convention, Summary>>();
    for (Convention convention : Convention.values()) {
      rows.add(parameterRow(convention));
    }

    for (SolubilityPoint point : points) {
      for (Convention convention : Convention.values()) {
        SolubilityResult result = flashSolubility(point, convention);
        double model = point.molalityObservable ? result.co2Molality : result.saltFreeMoleFraction;
        double residual = Math.log(model / point.measured);
        summary(summaries, point.family, convention).add(Math.abs(residual), true);
        rows.add("POINT," + point.family + "," + point.id + "," + convention + "," + point.temperatureK + ","
            + point.pressureBara + "," + (point.molalityObservable ? "co2_molality" : "salt_free_co2_mole_fraction")
            + "," + point.measured + "," + model + "," + residual + "," + result.waterActivity + ","
            + result.neutralCo2LogGamma + "," + result.guestFugacityBara + "," + result.effectiveFOverXBara + ","
            + result.componentBalanceResidual + "," + result.fugacityResidual + ",CONVERGED," + convention.note
            + "_co2_feed_mol_" + result.co2FeedMoles);
      }
    }

    for (HydratePoint point : hydratePoints) {
      for (Convention convention : Convention.values()) {
        HydrateResult result = solveHydrate(point, convention);
        summary(summaries, point.family, convention).add(
            result.converged ? Math.abs(result.temperatureK - point.measuredTemperatureK) : Double.NaN,
            result.converged);
        rows.add("POINT," + point.family + "," + point.id + "," + convention + ","
            + (result.converged ? result.temperatureK : "NaN") + "," + point.pressureBara + ",hydrate_temperature_K,"
            + point.measuredTemperatureK + "," + (result.converged ? result.temperatureK : "NaN") + ","
            + (result.converged ? result.temperatureK - point.measuredTemperatureK : "NaN") + ","
            + (result.converged ? result.waterActivity : "NaN") + ",NaN,"
            + (result.converged ? result.guestFugacityBara : "NaN") + ",NaN,NaN,"
            + (result.converged ? result.residual : "NaN") + "," + (result.converged ? "CONVERGED" : "NO_BRACKET") + ","
            + convention.note);
      }
    }

    for (String family : new String[] {"KAMPS_SOURCE_OVERLAP", "MOUSAVI_SINGLE_SALT_HOLDOUT", "TABLE_A24_MIXED_HOLDOUT",
        "NACL_SOLUBILITY_CONTROL", "CACL2_SOLUBILITY_CONTROL", "DHOLABHAI_HYDRATE_HOLDOUT",
        "BURGASS_NACL_HYDRATE_CONTROL"}) {
      for (Convention convention : Convention.values()) {
        Summary value = summary(summaries, family, convention);
        rows.add("SUMMARY," + family + ",ALL," + convention + ",NaN,NaN,mean_absolute_log_or_temperature_residual,NaN,"
            + value.mean() + ",NaN,NaN,NaN,NaN,NaN,NaN,NaN," + (value.failed == 0 ? "COMPLETE" : "RETAINED_UNAVAILABLE")
            + ",count_" + value.count + "_unavailable_" + value.failed);
      }
    }

    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
    assertEquals(106, rows.size(), "header plus 105 retained evidence rows");
    assertEquals(14, summary(summaries, "KAMPS_SOURCE_OVERLAP", Convention.BASELINE).count);
    assertEquals(3, summary(summaries, "MOUSAVI_SINGLE_SALT_HOLDOUT", Convention.BASELINE).count);
    assertEquals(3, summary(summaries, "TABLE_A24_MIXED_HOLDOUT", Convention.BASELINE).count);
    assertEquals(1, summary(summaries, "NACL_SOLUBILITY_CONTROL", Convention.BASELINE).count);
    assertEquals(1, summary(summaries, "CACL2_SOLUBILITY_CONTROL", Convention.BASELINE).count);
    assertEquals(4, summary(summaries, "DHOLABHAI_HYDRATE_HOLDOUT", Convention.BASELINE).count
        + summary(summaries, "DHOLABHAI_HYDRATE_HOLDOUT", Convention.BASELINE).failed);
    assertEquals(1, summary(summaries, "BURGASS_NACL_HYDRATE_CONTROL", Convention.BASELINE).count
        + summary(summaries, "BURGASS_NACL_HYDRATE_CONTROL", Convention.BASELINE).failed);
  }

  private static String parameterRow(Convention convention) {
    return "PARAMETER,MODEL,CO2_K_CL," + convention
        + ",298.15,NaN,lambdaK_lambdaCl_zetaK,NaN,NaN,NaN,NaN,NaN,NaN,NaN,NaN,NaN," + "NOT_FOR_PRODUCTION,lambdaK_"
        + convention.lambdaK + "_lambdaCl_" + convention.lambdaCl + "_zetaK_" + convention.zetaK + "_"
        + convention.note;
  }

  private static Summary summary(Map<String, EnumMap<Convention, Summary>> summaries, String family,
      Convention convention) {
    EnumMap<Convention, Summary> byConvention = summaries.get(family);
    if (byConvention == null) {
      byConvention = new EnumMap<Convention, Summary>(Convention.class);
      summaries.put(family, byConvention);
    }
    Summary value = byConvention.get(convention);
    if (value == null) {
      value = new Summary();
      byConvention.put(convention, value);
    }
    return value;
  }

  private static SolubilityResult flashSolubility(SolubilityPoint point, Convention convention) {
    double waterFeedMoles = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL;
    double co2FeedMoles = CO2_FEED_MOLES;
    for (int iteration = 0; iteration < 20; iteration++) {
      SystemPitzer fluid = build(point.temperatureK, point.pressureBara, waterFeedMoles, co2FeedMoles,
          point.sodiumMolality, point.potassiumMolality, point.calciumMolality, point.magnesiumMolality, convention);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      PhasePitzer aqueous = (PhasePitzer) fluid.getPhase("aqueous");
      // The experiment is saturated brine in contact with excess CO2, not a fixed overall CO2 loading.
      // If the initial feed dissolves completely, increase only the guest inventory and repeat at the same T/P.
      if (fluid.getNumberOfPhases() == 1 && fluid.getPhase(0) instanceof PhasePitzer
          && co2FeedMoles < MAX_CO2_FEED_MOLES) {
        co2FeedMoles *= 2.0;
        continue;
      }
      double waterMoles = aqueous.getComponent("water").getNumberOfMolesInPhase();
      double correction = 1.0 / WATER_MOLAR_MASS_KG_PER_MOL - waterMoles;
      if (Math.abs(correction) * WATER_MOLAR_MASS_KG_PER_MOL > AQUEOUS_WATER_MASS_TOLERANCE_KG) {
        waterFeedMoles += correction;
        continue;
      }

      double balance = 0.0;
      double fugacityResidual = 0.0;
      for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
        double total = 0.0;
        for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
          total += fluid.getPhase(phase).getComponent(component).getNumberOfMolesInPhase();
        }
        balance = Math.max(balance, Math.abs(total - fluid.getPhase(0).getComponent(component).getNumberOfmoles()));
      }
      PhaseInterface guest = co2RichPhase(fluid, point.id + " " + convention + " T=" + point.temperatureK + " P="
          + point.pressureBara + " waterFeedMoles=" + waterFeedMoles + " co2FeedMoles=" + co2FeedMoles);
      for (String name : new String[] {"CO2", "water"}) {
        fugacityResidual = Math.max(fugacityResidual,
            Math.abs(Math.log(guest.getFugacity(name) / aqueous.getFugacity(name))));
      }
      assertTrue(balance < 1.0e-8, point.id + " component balance");
      assertTrue(fugacityResidual < 1.0e-6, point.id + " molecular fugacity closure");

      double co2Moles = aqueous.getComponent("CO2").getNumberOfMolesInPhase();
      double saltFreeMoleFraction = co2Moles / (co2Moles + waterMoles);
      double co2Molality = co2Moles / (waterMoles * WATER_MOLAR_MASS_KG_PER_MOL);
      ComponentGePitzer water = (ComponentGePitzer) aqueous.getComponent("water");
      double waterActivity = water.getGamma(aqueous, aqueous.getNumberOfComponents(), aqueous.getTemperature(),
          aqueous.getPressure(), aqueous.getType()) * aqueous.getComponent("water").getx();
      int co2 = aqueous.getComponent("CO2").getComponentNumber();
      double neutralLogGamma = aqueous.getNeutralPitzerLogGammaContribution(co2, point.temperatureK);
      double guestFugacity = guest.getFugacity("CO2");
      assertTrue(waterActivity > 0.0 && waterActivity <= 1.0, point.id + " water activity");
      assertTrue(saltFreeMoleFraction > 0.0 && saltFreeMoleFraction < 1.0, point.id + " dissolved CO2");
      return new SolubilityResult(co2Molality, saltFreeMoleFraction, waterActivity, neutralLogGamma, guestFugacity,
          guestFugacity / saltFreeMoleFraction, balance, fugacityResidual, co2FeedMoles);
    }
    throw new AssertionError(point.id + " aqueous-water iteration did not converge");
  }

  private static HydrateResult solveHydrate(HydratePoint point, Convention convention) {
    double saltToWaterMassRatio = point.saltWeightPercent / (100.0 - point.saltWeightPercent);
    double sodium = point.sodiumChloride ? saltToWaterMassRatio / NACL_MOLAR_MASS_KG_PER_MOL : 0.0;
    double potassium = point.sodiumChloride ? 0.0 : saltToWaterMassRatio / KCL_MOLAR_MASS_KG_PER_MOL;
    SystemPitzer fluid = build(280.0, point.pressureBara, 1.0 / WATER_MOLAR_MASS_KG_PER_MOL, CO2_FEED_MOLES, sodium,
        potassium, 0.0, 0.0, convention);
    PitzerHydrateFlash operation = new PitzerHydrateFlash(fluid, false);
    try {
      operation.run();
    } catch (IllegalStateException unavailable) {
      assertTrue(unavailable.getMessage().contains("No Pitzer hydrate equilibrium bracket"), unavailable.getMessage());
      return HydrateResult.unavailable();
    }
    assertTrue(operation.isConverged(), point.id);
    assertTrue(Math.abs(operation.getResidual()) < 1.0e-8, point.id);
    return new HydrateResult(true, fluid.getTemperature(), operation.getWaterActivity(),
        co2RichPhase(fluid, point.id + " " + convention).getFugacity("CO2"), operation.getResidual());
  }

  private static SystemPitzer build(double temperatureK, double pressureBara, double waterFeedMoles,
      double co2FeedMoles, double sodium, double potassium, double calcium, double magnesium, Convention convention) {
    SystemPitzer fluid = new SystemPitzer(temperatureK, pressureBara);
    fluid.addComponent("CO2", co2FeedMoles);
    fluid.addComponent("water", waterFeedMoles);
    if (sodium > 0.0) {
      fluid.addComponent("Na+", sodium);
    }
    if (potassium > 0.0) {
      fluid.addComponent("K+", potassium);
    }
    if (calcium > 0.0) {
      fluid.addComponent("Ca++", calcium);
    }
    if (magnesium > 0.0) {
      fluid.addComponent("Mg++", magnesium);
    }
    fluid.addComponent("Cl-", sodium + potassium + 2.0 * calcium + 2.0 * magnesium);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Map<String, Double> zeta = new LinkedHashMap<String, Double>();
    if (sodium > 0.0) {
      zeta.put("Na+", 0.0);
    }
    if (potassium > 0.0) {
      zeta.put("K+", convention.zetaK);
    }
    if (calcium > 0.0) {
      zeta.put("Ca++", 0.0);
    }
    if (magnesium > 0.0) {
      zeta.put("Mg++", 0.0);
    }
    if (potassium > 0.0 && magnesium > 0.0) {
      fluid.applyPhreeqcCo2ChlorideParameters(zeta, 0.0);
    } else {
      fluid.applyPhreeqcCo2ChlorideParameters(zeta);
    }

    PhasePitzer aqueous = (PhasePitzer) fluid.getPhases()[1];
    int co2 = aqueous.getComponent("CO2").getComponentNumber();
    int chloride = aqueous.getComponent("Cl-").getComponentNumber();
    assertEquals(0.005, Math.abs(aqueous.getLambda(co2, chloride, 298.15)), 0.0, "pinned PHREEQC CO2-Cl magnitude");
    if (potassium > 0.0) {
      int k = aqueous.getComponent("K+").getComponentNumber();
      assertEquals(0.051, aqueous.getLambda(co2, k, 298.15), 0.0, "pinned PHREEQC CO2-K row");
      aqueous.setLambda(co2, k, convention.lambdaK);
      aqueous.setZeta(co2, k, chloride, convention.zetaK);
    }
    aqueous.setLambda(co2, chloride, convention.lambdaCl);
    return fluid;
  }

  private static PhaseInterface co2RichPhase(SystemPitzer fluid, String context) {
    PhaseInterface selected = null;
    double largest = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      if (candidate.hasComponent("CO2") && !(candidate instanceof PhasePitzer)
          && candidate.getComponent("CO2").getx() > largest) {
        selected = candidate;
        largest = candidate.getComponent("CO2").getx();
      }
    }
    if (selected == null) {
      StringBuilder phases = new StringBuilder();
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        PhaseInterface candidate = fluid.getPhase(phase);
        phases.append(" ").append(candidate.getClass().getSimpleName()).append(":").append(candidate.getType());
        if (candidate.hasComponent("CO2")) {
          phases.append(" xCO2=").append(candidate.getComponent("CO2").getx());
        }
      }
      throw new AssertionError(context + " no CO2-rich gas or liquid phase; active phases:" + phases);
    }
    return selected;
  }

  private static List<SolubilityPoint> loadKamps() throws Exception {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    for (String[] fields : rows(KAMPS)) {
      if ("1".equals(fields[8])) {
        points.add(new SolubilityPoint(fields[0], "KAMPS_SOURCE_OVERLAP", Double.parseDouble(fields[1]),
            Double.parseDouble(fields[4]) / 100.0, 0.0, Double.parseDouble(fields[2]), 0.0, 0.0,
            Double.parseDouble(fields[3]), true));
      }
    }
    assertEquals(14, points.size());
    return points;
  }

  private static List<SolubilityPoint> loadMousavi() throws Exception {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    for (String[] fields : rows(MOUSAVI)) {
      if (!fields[0].equals("MCB-KCL10-373-P259") && !fields[0].equals("MCB-KCL15-373-P281")
          && !fields[0].equals("MCB-KCL22-373-P274")) {
        continue;
      }
      double weightPercent = Double.parseDouble(fields[3]);
      double molality = weightPercent / (100.0 - weightPercent) / KCL_MOLAR_MASS_KG_PER_MOL;
      points.add(new SolubilityPoint(fields[0], "MOUSAVI_SINGLE_SALT_HOLDOUT", Double.parseDouble(fields[5]),
          10.0 * Double.parseDouble(fields[6]), 0.0, molality, 0.0, 0.0, Double.parseDouble(fields[7]) / 100.0, false));
    }
    assertEquals(3, points.size());
    return points;
  }

  private static List<SolubilityPoint> loadTableA24() throws Exception {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    for (String[] fields : rows(TABLE_A24)) {
      if (!fields[0].equals("MCB-MIX-323-P399") && !fields[0].equals("MCB-MIX-373-P313")
          && !fields[0].equals("MCB-MIX-423-P347")) {
        continue;
      }
      points.add(new SolubilityPoint(fields[0], "TABLE_A24_MIXED_HOLDOUT", Double.parseDouble(fields[2]),
          Double.parseDouble(fields[3]), 4.303472167068, 0.045481557865, 0.265697223919, 0.148809209564,
          Double.parseDouble(fields[4]), false));
    }
    assertEquals(3, points.size());
    return points;
  }

  private static List<SolubilityPoint> loadAdjacentSolubilityControls() throws Exception {
    List<SolubilityPoint> points = new ArrayList<SolubilityPoint>();
    for (String[] fields : rows(NACL_CONTROL)) {
      if ("MCB-NACL10-373-P281".equals(fields[0])) {
        double weightPercent = Double.parseDouble(fields[2]);
        double molality = weightPercent / (100.0 - weightPercent) / 0.05844277;
        points.add(new SolubilityPoint(fields[0], "NACL_SOLUBILITY_CONTROL", Double.parseDouble(fields[3]),
            10.0 * Double.parseDouble(fields[4]), molality, 0.0, 0.0, 0.0, Double.parseDouble(fields[5]) / 100.0,
            false));
      }
    }
    for (String[] fields : rows(CACL2_CONTROL)) {
      if ("LIU2021-CaCl2-S10000-T298-P1020".equals(fields[0])) {
        double massFraction = Double.parseDouble(fields[4]) / 100.0;
        double molality = massFraction / (1.0 - massFraction) / 0.110984;
        double co2MolPerKgSolution = Double.parseDouble(fields[8]);
        double waterKgPerKgSolution = 1.0 - massFraction - co2MolPerKgSolution * 0.0440095;
        double saltFreeMoleFraction = co2MolPerKgSolution
            / (co2MolPerKgSolution + waterKgPerKgSolution / WATER_MOLAR_MASS_KG_PER_MOL);
        points.add(new SolubilityPoint(fields[0], "CACL2_SOLUBILITY_CONTROL", Double.parseDouble(fields[5]),
            10.0 * Double.parseDouble(fields[7]), 0.0, 0.0, molality, 0.0, saltFreeMoleFraction, false));
      }
    }
    assertEquals(2, points.size());
    return points;
  }

  private static List<HydratePoint> loadDholabhaiEndpoints() throws Exception {
    List<HydratePoint> points = new ArrayList<HydratePoint>();
    for (String[] fields : rows(DHOLABHAI)) {
      if ("true".equals(fields[5])) {
        points.add(new HydratePoint(fields[0] + "-" + fields[2], "DHOLABHAI_HYDRATE_HOLDOUT",
            Double.parseDouble(fields[1]), 10.0 * Double.parseDouble(fields[2]), Double.parseDouble(fields[3]), false));
      }
    }
    assertEquals(4, points.size());
    return points;
  }

  private static List<String[]> rows(String resource) throws Exception {
    InputStream stream = PitzerKClLatrach2025TransferAssessmentTest.class.getResourceAsStream(resource);
    assertNotNull(stream, resource);
    List<String[]> values = new ArrayList<String[]>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("#") || line.startsWith("point_id") || line.startsWith("recipe") || line.trim().isEmpty()) {
          continue;
        }
        values.add(line.split(","));
      }
    }
    return values;
  }

  private static final class SolubilityPoint {
    private final String id;
    private final String family;
    private final double temperatureK;
    private final double pressureBara;
    private final double sodiumMolality;
    private final double potassiumMolality;
    private final double calciumMolality;
    private final double magnesiumMolality;
    private final double measured;
    private final boolean molalityObservable;

    private SolubilityPoint(String id, String family, double temperatureK, double pressureBara, double sodiumMolality,
        double potassiumMolality, double calciumMolality, double magnesiumMolality, double measured,
        boolean molalityObservable) {
      this.id = id;
      this.family = family;
      this.temperatureK = temperatureK;
      this.pressureBara = pressureBara;
      this.sodiumMolality = sodiumMolality;
      this.potassiumMolality = potassiumMolality;
      this.calciumMolality = calciumMolality;
      this.magnesiumMolality = magnesiumMolality;
      this.measured = measured;
      this.molalityObservable = molalityObservable;
    }
  }

  private static final class HydratePoint {
    private final String id;
    private final String family;
    private final double saltWeightPercent;
    private final boolean sodiumChloride;
    private final double pressureBara;
    private final double measuredTemperatureK;

    private HydratePoint(String id, String family, double saltWeightPercent, double pressureBara,
        double measuredTemperatureK, boolean sodiumChloride) {
      this.id = id;
      this.family = family;
      this.saltWeightPercent = saltWeightPercent;
      this.sodiumChloride = sodiumChloride;
      this.pressureBara = pressureBara;
      this.measuredTemperatureK = measuredTemperatureK;
    }
  }

  private static final class SolubilityResult {
    private final double co2Molality;
    private final double saltFreeMoleFraction;
    private final double waterActivity;
    private final double neutralCo2LogGamma;
    private final double guestFugacityBara;
    private final double effectiveFOverXBara;
    private final double componentBalanceResidual;
    private final double fugacityResidual;
    private final double co2FeedMoles;

    private SolubilityResult(double co2Molality, double saltFreeMoleFraction, double waterActivity,
        double neutralCo2LogGamma, double guestFugacityBara, double effectiveFOverXBara,
        double componentBalanceResidual, double fugacityResidual, double co2FeedMoles) {
      this.co2Molality = co2Molality;
      this.saltFreeMoleFraction = saltFreeMoleFraction;
      this.waterActivity = waterActivity;
      this.neutralCo2LogGamma = neutralCo2LogGamma;
      this.guestFugacityBara = guestFugacityBara;
      this.effectiveFOverXBara = effectiveFOverXBara;
      this.componentBalanceResidual = componentBalanceResidual;
      this.fugacityResidual = fugacityResidual;
      this.co2FeedMoles = co2FeedMoles;
    }
  }

  private static final class HydrateResult {
    private final boolean converged;
    private final double temperatureK;
    private final double waterActivity;
    private final double guestFugacityBara;
    private final double residual;

    private HydrateResult(boolean converged, double temperatureK, double waterActivity, double guestFugacityBara,
        double residual) {
      this.converged = converged;
      this.temperatureK = temperatureK;
      this.waterActivity = waterActivity;
      this.guestFugacityBara = guestFugacityBara;
      this.residual = residual;
    }

    private static HydrateResult unavailable() {
      return new HydrateResult(false, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }
  }

  private static final class Summary {
    private int count;
    private int failed;
    private double sum;

    private void add(double value, boolean available) {
      if (!available || !Double.isFinite(value)) {
        failed++;
        return;
      }
      count++;
      sum += value;
    }

    private double mean() {
      return count == 0 ? Double.NaN : sum / count;
    }
  }
}
