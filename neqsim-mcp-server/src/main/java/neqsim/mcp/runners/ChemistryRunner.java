package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.chemistry.corrosion.LangmuirInhibitorIsotherm;
import neqsim.process.chemistry.corrosion.MechanisticCorrosionModel;
import neqsim.process.chemistry.scale.ElectrolyteScaleCalculator;
import neqsim.process.chemistry.scavenger.PackedBedScavengerReactor;
import neqsim.pvtsimulation.flowassurance.ClosedScaleEquilibrium;
import neqsim.pvtsimulation.flowassurance.MultiMineralScaleEquilibrium;
import neqsim.pvtsimulation.flowassurance.ReactiveScaleEquilibrium;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerNeutralParameterCoverage;
import neqsim.thermo.phase.PitzerParameterCoverage;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermo.phase.PitzerParameterQualification;
import neqsim.thermo.phase.PitzerParameterQualification.ValidationTarget;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.CalciumSulfatePhaseBoundaryQualification;
import neqsim.thermodynamicoperations.flashops.saturationops.MultiSaltPrecipitationResult;
import neqsim.thermodynamicoperations.flashops.saturationops.SaltPrecipitationResult;

/**
 * Stateless chemistry-and-integrity runner for MCP integration.
 *
 * <p>
 * Exposes the open standards-traceable chemistry stack — electrolyte scale prediction, mechanistic corrosion (NORSOK
 * M-506 + Nesic mass transfer + Langmuir inhibitor), Langmuir inhibitor isotherm dosing, packed-bed H2S scavenger
 * breakthrough, activity-consistent electrolyte scale equilibrium, and fail-closed Pitzer dataset qualification, and
 * CO2 equilibrium over amine solvents — as JSON-driven analyses usable by AI agents over the Model Context Protocol.
 *
 * <p>
 * All analyses follow the same pattern: agents pass an {@code analysis} field naming the routine and a flat object with
 * the required parameters; the runner returns {@code {status, analysis, data, provenance}} on success or a structured
 * error object with a remediation hint on failure.
 *
 * @author ESOL
 * @version 1.0
 */
public class ChemistryRunner {

  /** JSON serializer configured for chemistry results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls()
      .serializeSpecialFloatingPointValues().create();

  /** Names of chemistry analyses accepted by this runner. */
  private static final List<String> SUPPORTED_ANALYSES = Collections.unmodifiableList(Arrays.asList("electrolyteScale",
      "multiMineralScale", "mechanisticCorrosion", "langmuirInhibitor", "packedBedScavenger",
      "electrolyteScaleEquilibrium", "electrolyteMultiScaleEquilibrium", "pitzerQualification", "amineCO2Solubility"));

  /** Pitzer parameter sets for the scale equilibrium analyses. */
  public static final List<String> SCALE_DATASETS = Collections
      .unmodifiableList(Arrays.asList("phreeqc-catalog", "phreeqc-ca-mg-cl-so4", "phreeqc-scale-sulfate"));

  /** Pitzer parameter selectors for the independent qualification analysis. */
  public static final List<String> PITZER_QUALIFICATION_DATASETS = Collections
      .unmodifiableList(Arrays.asList("auto", "legacy", "phreeqc-na-k-cl", "phreeqc-co2-na2so4", "phreeqc-catalog"));

  /** Activity models for the scale equilibrium analyses. */
  public static final List<String> SCALE_MODELS = Collections
      .unmodifiableList(Arrays.asList("pitzer", "electrolyte-cpa"));

  /** Other accepted names of the water fields, such as {@code calcium_mgL}, with the name in this tool. */
  public static final Map<String, String> WATER_FIELD_ALIASES = Collections
      .unmodifiableMap(WaterAnalysisInput.otherNames());

  /** Highest ionic strength in mol/kg where electrolyte CPA is used without a warning. */
  private static final double CPA_HIGHEST_IONIC_STRENGTH = 4.0;

  /** COMPSALT names of the minerals in {@link ClosedScaleEquilibrium}, with the names there. */
  private static final Map<String, String> CLOSED_SCALE_MINERALS = Map.of("CaCO3", "CaCO3", "CaSO4_A", "CaSO4",
      "CaSO4_G", "CaSO4.2H2O");

  /** Molar mass in g/mol of the minerals in {@link ClosedScaleEquilibrium}. */
  private static final Map<String, Double> CLOSED_SCALE_GRAM_PER_MOL = Map.of("CaCO3", 100.087, "CaSO4_A", 136.14,
      "CaSO4_G", 172.17);

  /**
   * Private constructor — static utility class.
   */
  private ChemistryRunner() {
  }

  /**
   * Returns the list of supported chemistry analyses.
   *
   * @return unmodifiable list of analysis names
   */
  public static List<String> getSupportedAnalyses() {
    return SUPPORTED_ANALYSES;
  }

  /**
   * Runs a chemistry analysis from a JSON input string.
   *
   * @param json the JSON analysis specification
   * @return JSON string with status, analysis name, data and provenance
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty", "Provide a valid JSON chemistry specification");
    }
    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }
    if (!input.has("analysis")) {
      return errorJson("MISSING_ANALYSIS", "No 'analysis' field specified",
          "Provide 'analysis': one of " + SUPPORTED_ANALYSES);
    }
    String analysis = input.get("analysis").getAsString();
    if (!SUPPORTED_ANALYSES.contains(analysis)) {
      return errorJson("UNKNOWN_ANALYSIS", "Unknown analysis type: " + analysis, "Use one of: " + SUPPORTED_ANALYSES);
    }
    long start = System.currentTimeMillis();
    try {
      input = WaterAnalysisInput.forChemistry(input);
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("analysis", analysis);
      JsonObject data;
      switch (analysis) {
      case "electrolyteScale":
        data = runElectrolyteScale(input);
        break;
      case "multiMineralScale":
        data = input.has("profilePoints") ? scaleProfile(input) : runMultiMineralScale(input);
        break;
      case "mechanisticCorrosion":
        data = runMechanisticCorrosion(input);
        break;
      case "langmuirInhibitor":
        data = runLangmuirInhibitor(input);
        break;
      case "packedBedScavenger":
        data = runPackedBedScavenger(input);
        break;
      case "electrolyteScaleEquilibrium":
        data = runElectrolyteScaleEquilibrium(new ScaleEquilibriumRequest(input, false));
        break;
      case "electrolyteMultiScaleEquilibrium":
        data = runElectrolyteMultiScaleEquilibrium(new ScaleEquilibriumRequest(input, true));
        break;
      case "pitzerQualification":
        data = runPitzerQualification(input);
        break;
      case "amineCO2Solubility":
        data = AmineCo2Solubility.run(input);
        break;
      default:
        return errorJson("UNKNOWN_ANALYSIS", "Not implemented: " + analysis, "");
      }
      result.add("data", data);
      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("chemistry: " + analysis);
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - start);
      if (data.has("warnings") && data.get("warnings").isJsonArray()) {
        publishModelWarnings(result, data.getAsJsonArray("warnings"), provenance);
      }
      result.add("provenance", GSON.toJsonTree(provenance));
      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("CHEMISTRY_ERROR", "Analysis failed: " + e.getMessage(),
          "Check input parameters for " + analysis);
    }
  }

  // ─── Analyses ──────────────────────────────────────────

  /**
   * Runs the screening-level electrolyte scale analysis.
   *
   * @param input validated analysis input
   * @return scale screening results
   */
  private static JsonObject runElectrolyteScale(JsonObject input) {
    ElectrolyteScaleCalculator calc = new ElectrolyteScaleCalculator()
        .setTemperatureCelsius(d(input, "temperature_C", 60.0)).setPressureBara(d(input, "pressure_bara", 50.0))
        .setPH(d(input, "pH", 6.5)).setCO2PartialPressureBar(d(input, "pCO2_bar", 1.0))
        .setCations(d(input, "ca_mgL", 0.0), d(input, "ba_mgL", 0.0), d(input, "sr_mgL", 0.0), d(input, "mg_mgL", 0.0),
            d(input, "na_mgL", 0.0), d(input, "k_mgL", 0.0), d(input, "fe_mgL", 0.0))
        .setAnions(d(input, "cl_mgL", 0.0), d(input, "so4_mgL", 0.0), d(input, "hco3_mgL", 0.0),
            d(input, "co3_mgL", 0.0))
        .calculate();
    return JsonParser.parseString(calc.toJson()).getAsJsonObject();
  }

  /**
   * Runs the coupled multi-mineral scale equilibrium: precipitates barite, celestite, anhydrite, calcite and siderite
   * simultaneously with shared-ion competition, returning per-mineral precipitated amounts and (optionally) a kg/day
   * scaling rate when a produced-water flow is supplied.
   *
   * @param input JSON input object
   * @return JSON result object
   */
  private static JsonObject runMultiMineralScale(JsonObject input) {
    ScalePredictionCalculator p = new ScalePredictionCalculator();
    p.setTemperatureCelsius(d(input, "temperature_C", 60.0));
    p.setPressureBara(d(input, "pressure_bara", 50.0));
    p.setCalciumConcentration(d(input, "ca_mgL", 0.0));
    p.setBariumConcentration(d(input, "ba_mgL", 0.0));
    p.setStrontiumConcentration(d(input, "sr_mgL", 0.0));
    p.setIronConcentration(d(input, "fe_mgL", 0.0));
    p.setMagnesiumConcentration(d(input, "mg_mgL", 0.0));
    p.setSodiumConcentration(d(input, "na_mgL", 0.0));
    p.setBicarbonateConcentration(d(input, "hco3_mgL", 0.0));
    p.setSulphateConcentration(d(input, "so4_mgL", 0.0));
    double tds = d(input, "tds_mgL", 0.0);
    if (tds > 0.0) {
      p.setTotalDissolvedSolids(tds);
    }
    p.setCO2PartialPressure(d(input, "pCO2_bar", 0.0));
    if (input.has("pH")) {
      p.setPH(d(input, "pH", 6.5));
    } else {
      p.enableAutoPH();
    }
    if (bool(input, "secondOrderPressure", false)) {
      p.setSecondOrderPressureCorrection(true);
    }

    MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(p);
    String model = input.has("activityModel") ? input.get("activityModel").getAsString() : "DAVIES";
    if ("BDOT".equalsIgnoreCase(model)) {
      eq.setActivityModel(MultiMineralScaleEquilibrium.ActivityModel.BDOT);
    }
    if (input.has("sulfateBrineModel")) {
      eq.setSulfateBrineModel(
          neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model
              .valueOf(input.get("sulfateBrineModel").getAsString()),
          d(input, "solventKgPerL", Double.NaN), d(input, "chlorideMolPerL", Double.NaN));
    }
    eq.solve();
    if (!eq.isSolved() || eq.hasReachedIterationLimit())
      throw new IllegalStateException("Multi-mineral equilibrium unresolved");

    JsonObject data = JsonParser.parseString(eq.toJson()).getAsJsonObject();
    if (!input.has("sulfateBrineModel")) {
      data.add("screening", JsonParser.parseString(p.toJson()));
      data.add("warnings", GSON.toJsonTree(p.getActivityWarnings()));
    }
    if (input.has("inhibitorDose_mgL")) {
      double dose = d(input, "inhibitorDose_mgL", -1);
      if (!Double.isFinite(dose) || dose < 0)
        throw new IllegalArgumentException("Invalid inhibitor dose");
      JsonObject screens = new JsonObject();
      for (Map.Entry<String, MultiMineralScaleEquilibrium.MineralResult> entry : eq.getResults().entrySet()) {
        double si = entry.getValue().getInitialSI();
        if (!Double.isFinite(si) || si <= 0)
          continue;
        String formula = entry.getKey().toUpperCase(java.util.Locale.ROOT);
        if (formula.startsWith("CASO4"))
          formula = "CASO4";
        neqsim.process.chemistry.scale.ScaleInhibitorPerformance perf = new neqsim.process.chemistry.scale.ScaleInhibitorPerformance();
        perf.setScaleType(neqsim.process.chemistry.scale.ScaleInhibitorPerformance.ScaleType.valueOf(formula));
        perf.setSaturationRatio(Math.pow(10, si));
        perf.setTemperatureCelsius(d(input, "temperature_C", 60));
        perf.setCalciumMgL(d(input, "ca_mgL", 0));
        perf.setTdsMgL(p.getTotalDissolvedSolidsMgPerL());
        perf.setAvailableDoseMgL(dose);
        perf.evaluate();
        screens.add(entry.getKey(), GSON.toJsonTree(perf.toMap()));
      }
      data.add("phosphonateScreen", screens);
      data.addProperty("doseBasis",
          "Screen only. Equilibrium mass is untreated. No squeeze lifetime or field calibration.");
    }

    double waterFlow = d(input, "waterFlow_LPerDay", 0.0);
    if (waterFlow > 0.0) {
      JsonObject rates = new JsonObject();
      for (Map.Entry<String, MultiMineralScaleEquilibrium.MineralResult> e : eq.getResults().entrySet()) {
        rates.addProperty(e.getKey(), e.getValue().getPrecipitatedMassMgPerL() * waterFlow / 1.0e6);
      }
      rates.addProperty("total", eq.getTotalScaleMassMgPerL() * waterFlow / 1.0e6);
      data.addProperty("waterFlow_LPerDay", waterFlow);
      data.add("scaleRates_kgPerDay", rates);
    }
    return data;
  }

  /**
   * Copies the warnings of a model to the reply level and lowers the quality gate, so that a client that reads only the
   * envelope sees them. A reply without warnings is left unchanged.
   *
   * @param result reply to extend
   * @param modelWarnings warnings reported by the model
   * @param provenance provenance block of the reply
   */
  private static void publishModelWarnings(JsonObject result, JsonArray modelWarnings, ResultProvenance provenance) {
    if (modelWarnings.isEmpty()) {
      return;
    }
    for (JsonElement warning : modelWarnings) {
      provenance.addApplicabilityWarning(warning.getAsString());
    }
    result.add("warnings", modelWarnings.deepCopy());
    result.add("qualityGate",
        ApiEnvelope.qualityGate("warning", "Calculation completed with model applicability warnings", true));
  }

  /**
   * Runs the corrosion screening model with an optional Langmuir inhibitor.
   *
   * @param input analysis input
   * @return model result, including the rate model used and its warnings
   */
  private static JsonObject runMechanisticCorrosion(JsonObject input) {
    LangmuirInhibitorIsotherm iso = new LangmuirInhibitorIsotherm();
    if (input.has("kAdsRef")) {
      iso = new LangmuirInhibitorIsotherm(d(input, "kAdsRef", 5000.0), d(input, "dHads_kJmol", -35.0),
          d(input, "thetaMax", 0.95), d(input, "molarMass_gmol", 350.0));
    }
    MechanisticCorrosionModel model = new MechanisticCorrosionModel()
        .setTemperatureCelsius(d(input, "temperature_C", 60.0)).setTotalPressureBara(d(input, "pressure_bara", 80.0))
        .setGasComposition(d(input, "co2_mol", 0.05), d(input, "h2s_mol", 0.0))
        .setWaterChemistry(d(input, "pH", 5.5), d(input, "bicarb_mgL", 100.0), d(input, "ionicStrength_molL", 0.5))
        .setFlow(d(input, "velocity_ms", 2.0), d(input, "diameter_m", 0.15), d(input, "density_kgm3", 1000.0),
            d(input, "viscosity_pas", 1.0e-3))
        .setInhibitor(iso, d(input, "dose_mgL", 0.0)).evaluate();
    return JsonParser.parseString(model.toJson()).getAsJsonObject();
  }

  /**
   * Runs the Langmuir adsorption inhibitor analysis.
   *
   * @param input analysis input
   * @return inhibitor adsorption results
   */
  private static JsonObject runLangmuirInhibitor(JsonObject input) {
    LangmuirInhibitorIsotherm iso;
    if (input.has("kAdsRef")) {
      iso = new LangmuirInhibitorIsotherm(d(input, "kAdsRef", 5000.0), d(input, "dHads_kJmol", -35.0),
          d(input, "thetaMax", 0.95), d(input, "molarMass_gmol", 350.0));
    } else {
      iso = new LangmuirInhibitorIsotherm();
    }
    double tC = d(input, "temperature_C", 60.0);
    double dose = d(input, "dose_mgL", 50.0);
    JsonObject data = new JsonObject();
    data.add("isotherm", JsonParser.parseString(iso.toJson()).getAsJsonObject());
    data.addProperty("kAds_Lmol_atTemp", iso.getKAds(tC));
    data.addProperty("coverage", iso.getCoverage(dose, tC));
    data.addProperty("efficiency", iso.getEfficiency(dose, tC));
    if (input.has("targetEfficiency")) {
      double target = d(input, "targetEfficiency", 0.8);
      data.addProperty("doseForTargetEfficiency_mgL", iso.getDoseForEfficiency(target, tC));
      data.addProperty("targetEfficiency", target);
    }
    return data;
  }

  /**
   * Calculates the breakthrough of a solid H2S scavenger bed. Input that is not physically possible throws an
   * exception, which {@link #run(String)} returns as an error.
   *
   * @param input analysis input
   * @return bed capacity, breakthrough, H2S removed, utilisation and warnings
   */
  private static JsonObject runPackedBedScavenger(JsonObject input) {
    PackedBedScavengerReactor bed = new PackedBedScavengerReactor()
        .setGeometry(d(input, "diameter_m", 0.5), d(input, "height_m", 2.0), d(input, "voidage", 0.4))
        .setMedia(d(input, "loading_mol_kg", 5.0), d(input, "bulkDensity_kgm3", 1100.0),
            d(input, "stoichiometricRatio", 1.0))
        .setRateConstant(d(input, "k_per_s", 5.0)).setFeed(d(input, "cInlet_molm3", 1.0), d(input, "flow_m3s", 0.005))
        .setDiscretisation(i(input, "nCells", 30), i(input, "nTimeSteps", 100))
        .setSimulationTime(d(input, "simTime_s", 3600.0 * 24.0 * 30.0), d(input, "breakthroughFraction", 0.05))
        .evaluate();
    return JsonParser.parseString(bed.toJson()).getAsJsonObject();
  }

  /**
   * Evaluates each station independently at the specified injection-water volume fractions.
   *
   * @param input water analyses in mg/L and local conditions
   * @return independent saturation and equilibrium screens
   */
  private static JsonObject scaleProfile(JsonObject input) {
    JsonArray points = input.getAsJsonArray("profilePoints");
    JsonArray fractions = input.has("mixingFractions") ? input.getAsJsonArray("mixingFractions") : new JsonArray();
    if (!input.has("mixingFractions"))
      fractions.add(0);
    if (points.size() == 0 || fractions.size() == 0 || (long) points.size() * fractions.size() > 256)
      throw new IllegalArgumentException("Supply 1 to 256 station/fraction combinations");
    JsonObject formation = input.getAsJsonObject("formationWater");
    JsonObject injection = input.getAsJsonObject("injectionWater");
    JsonArray rows = new JsonArray();
    for (com.google.gson.JsonElement entry : fractions) {
      double fraction = entry.getAsDouble();
      if (!(fraction >= 0 && fraction <= 1) || (fraction > 0 && injection == null))
        throw new IllegalArgumentException("Mixing requires an injection analysis and a fraction in [0,1]");
      JsonObject mix = input.deepCopy();
      mix.remove("profilePoints");
      for (String key : new String[] {"ca_mgL", "ba_mgL", "sr_mgL", "fe_mgL", "mg_mgL", "na_mgL", "hco3_mgL", "so4_mgL",
          "tds_mgL"}) {
        double a = d(formation, key, Double.NaN);
        double b = fraction > 0 ? d(injection, key, Double.NaN) : a;
        if (!Double.isFinite(a) || !Double.isFinite(b) || a < 0 || b < 0
            || ("tds_mgL".equals(key) && (a == 0 || b == 0)))
          throw new IllegalArgumentException("Missing or invalid water analysis field " + key);
        mix.addProperty(key, a * (1 - fraction) + b * fraction);
      }
      if (input.has("sulfateBrineModel")) {
        for (String key : new String[] {"solventKgPerL", "chlorideMolPerL"}) {
          double a = d(formation, key, Double.NaN);
          double b = fraction > 0 ? d(injection, key, Double.NaN) : a;
          mix.addProperty(key, a * (1 - fraction) + b * fraction);
        }
      }
      for (com.google.gson.JsonElement point : points) {
        JsonObject station = point.getAsJsonObject();
        JsonObject sample = mix.deepCopy();
        for (String key : new String[] {"temperature_C", "pressure_bara", "pCO2_bar", "pH", "waterFlow_LPerDay"}) {
          if (station.has(key))
            sample.add(key, station.get(key));
        }
        if (!Double.isFinite(d(sample, "temperature_C", Double.NaN)) || !(d(sample, "pressure_bara", 0) > 0)
            || (!sample.has("pH") && !(d(sample, "pCO2_bar", 0) > 0 && d(sample, "hco3_mgL", 0) > 0)))
          throw new IllegalArgumentException(
              "Each station needs temperature, pressure and pH or CO2 pressure with alkalinity");
        if (d(sample, "pCO2_bar", 0) > d(sample, "pressure_bara", 0) || d(sample, "pCO2_bar", 0) < 0
            || d(sample, "waterFlow_LPerDay", 0) < 0)
          throw new IllegalArgumentException("Invalid CO2 pressure or flow");
        JsonObject row = runMultiMineralScale(sample);
        row.add("station", station);
        row.addProperty("injectionVolumeFraction", fraction);
        rows.add(row);
      }
    }
    JsonObject report = new JsonObject();
    report.add("points", rows);
    report.addProperty("basis",
        "Independent equilibrium potentials in mg/L. No carry-over, deposition kinetics or squeeze lifetime. Do not sum stations.");
    return report;
  }

  /**
   * Runs the authoritative single-pure-mineral electrolyte equilibrium operation and reports its scientific gates.
   *
   * <p>
   * The adapter adds no thermodynamic equation or parameter. Pitzer GE and electrolyte CPA retain distinct parameter
   * semantics while sharing the public {@link ThermodynamicOperations#precipitateScale(String)} operation.
   * </p>
   *
   * @param request water, conditions and mineral
   * @return precipitation ledger, aqueous-state diagnostics, and qualification boundary
   */
  private static JsonObject runElectrolyteScaleEquilibrium(ScaleEquilibriumRequest request) {
    JsonObject input = request.getInput();
    double temperature = request.getTemperatureK();
    double pressure = request.getPressureBara();
    Map<String, Double> components = request.getComponents();
    String mineral = request.getMinerals().get(0);
    ScaleWaterInput water = new ScaleWaterInput(input, components, Collections.singletonList(mineral));
    components = water.getComponents();
    String model = input.has("model") ? input.get("model").getAsString().trim().toLowerCase() : "pitzer";
    String datasetSelector = input.has("dataset") ? input.get("dataset").getAsString().trim().toLowerCase()
        : "pitzer".equals(model) ? defaultScaleDataset(components) : "not-applicable";
    if (usesClosedCarbonateRoute(components, Collections.singletonList(mineral), model)) {
      return closedCarbonateScale(request, water, temperature, pressure, model, Collections.singletonList(mineral),
          true);
    }
    water.requireSolvable(Collections.singletonList(mineral), CLOSED_SCALE_MINERALS.keySet(), model, datasetSelector);
    SystemInterface system;
    PitzerParameterQualification pitzerQualification = null;

    if ("pitzer".equals(model)) {
      SystemPitzer pitzer = new SystemPitzer(temperature, pressure);
      addComponents(pitzer, components);
      if ("phreeqc-ca-mg-cl-so4".equals(datasetSelector)) {
        addMissingIons(pitzer);
      }
      requireElectroneutralInput(pitzer.getPhase(1), components);
      pitzer.init(0);
      applyScalePitzerDataset(pitzer, datasetSelector);
      pitzer.setMixingRule("classic");
      pitzer.setMultiPhaseCheck(true);
      pitzerQualification = pitzer.getPitzerParameterQualification();
      system = pitzer;
    } else if ("electrolyte-cpa".equals(model)) {
      if (input.has("dataset") && !"not-applicable".equals(datasetSelector)) {
        throw new IllegalArgumentException("Pitzer dataset selectors do not apply to electrolyte-CPA parameters");
      }
      SystemElectrolyteCPAstatoil electrolyteCpa = new SystemElectrolyteCPAstatoil(temperature, pressure);
      addComponents(electrolyteCpa, components);
      requireElectroneutralInput(electrolyteCpa.getPhase(1), components);
      electrolyteCpa.chemicalReactionInit();
      electrolyteCpa.createDatabase(true);
      electrolyteCpa.setMixingRule(10);
      electrolyteCpa.setMultiPhaseCheck(true);
      system = electrolyteCpa;
    } else {
      throw new IllegalArgumentException("Unknown electrolyte model '" + model + "'; use pitzer or electrolyte-cpa");
    }

    SaltPrecipitationResult solid = new ThermodynamicOperations(system).precipitateScale(mineral);
    JsonObject phaseState = validateAqueousPhaseState(system);
    boolean numericalGatesPass = Double.isFinite(solid.getInitialSaturationRatio())
        && Double.isFinite(solid.getFinalSaturationRatio()) && solid.getFinalSaturationRatio() > 0.0
        && Double.isFinite(solid.getPrecipitatedMoles()) && solid.getPrecipitatedMoles() >= 0.0
        && Double.isFinite(solid.getPrecipitatedMassGrams()) && solid.getPrecipitatedMassGrams() >= 0.0
        && solid.getComplementarityViolation() <= 1.0e-6 && solid.getMaximumIonBalanceResidualMoles() <= 1.0e-10
        && phaseState.get("normalizedNonNegative").getAsBoolean()
        && Math.abs(phaseState.get("chargeResidual_molPerKgWater").getAsDouble()) <= 1.0e-10;
    if (!numericalGatesPass) {
      throw new IllegalStateException(
          "Electrolyte scale equilibrium failed complementarity, balance, or phase-state gates");
    }

    JsonObject data = new JsonObject();
    data.addProperty("model", model);
    data.addProperty("authoritativeJavaOperation", "ThermodynamicOperations.precipitateScale");
    data.addProperty("temperature_K", temperature);
    data.addProperty("pressure_bara", pressure);
    data.addProperty("compositionBasis", "component amount in mol; aqueous molality derived from water mass");
    data.addProperty("mineral", solid.getSaltName());
    data.addProperty("datasetSelector", datasetSelector);
    data.addProperty("datasetId",
        pitzerQualification == null ? "not-applicable: electrolyte-EOS parameters are not Pitzer parameters"
            : pitzerQualification.getDatasetId());
    data.addProperty("precipitatedSolid", solid.hasPrecipitatedSolid());
    data.addProperty("precipitatedMoles_mol", solid.getPrecipitatedMoles());
    data.addProperty("precipitatedMass_g", solid.getPrecipitatedMassGrams());
    data.addProperty("initialSaturationRatio", solid.getInitialSaturationRatio());
    data.addProperty("finalSaturationRatio", solid.getFinalSaturationRatio());
    data.addProperty("complementarityViolation_log10SR", solid.getComplementarityViolation());
    data.addProperty("maximumIonBalanceResidual_mol", solid.getMaximumIonBalanceResidualMoles());
    data.add("aqueousPhaseState", phaseState);
    data.addProperty("engineeringGatesPass", true);
    if (pitzerQualification == null) {
      data.add("pitzerQualificationLevel", null);
      data.add("mineralTargetQualified", null);
    } else {
      data.addProperty("pitzerQualificationLevel", pitzerQualification.getLevel().name());
      data.addProperty("mineralTargetQualified",
          pitzerQualification.isValidatedFor(ValidationTarget.MINERAL_SATURATION_AND_PRECIPITATION));
      data.add("qualificationLimitations", GSON.toJsonTree(pitzerQualification.getLimitations()));
      water.reportFixedBicarbonate(data, datasetSelector);
    }
    water.report(data);
    request.report(data);
    addSaltyCpaWarning(data, components, model);
    data.addProperty("publicationReady", false);
    data.addProperty("publicationLimitation",
        "Numerical engineering gates pass, but no exact mixed-brine mineral evidence envelope is registered for this "
            + "state");
    return data;
  }

  /**
   * Runs simultaneous competing pure-mineral equilibrium against the selected electrolyte model.
   *
   * <p>
   * This is a thin JSON/MCP view over {@link ThermodynamicOperations#precipitateScales(String...)}. It is distinct from
   * the concentration-based {@code multiMineralScale} screening analysis and adds no thermodynamic equation, Ksp, or
   * interaction parameter.
   * </p>
   *
   * @param request water, conditions and minerals
   * @return deterministic solid ledger, complementarity, aqueous-state, and qualification evidence
   */
  private static JsonObject runElectrolyteMultiScaleEquilibrium(ScaleEquilibriumRequest request) {
    JsonObject input = request.getInput();
    double temperature = request.getTemperatureK();
    double pressure = request.getPressureBara();
    Map<String, Double> components = request.getComponents();
    String[] mineralNames = request.getMinerals().toArray(new String[0]);
    ScaleWaterInput water = new ScaleWaterInput(input, components, Arrays.asList(mineralNames));
    components = water.getComponents();

    String model = input.has("model") ? input.get("model").getAsString().trim().toLowerCase() : "pitzer";
    String datasetSelector = input.has("dataset") ? input.get("dataset").getAsString().trim().toLowerCase()
        : "pitzer".equals(model) ? defaultScaleDataset(components) : "not-applicable";
    if (usesClosedCarbonateRoute(components, Arrays.asList(mineralNames), model)) {
      return closedCarbonateScale(request, water, temperature, pressure, model, Arrays.asList(mineralNames), false);
    }
    water.requireSolvable(Arrays.asList(mineralNames), CLOSED_SCALE_MINERALS.keySet(), model, datasetSelector);
    SystemInterface system;
    PitzerParameterQualification pitzerQualification = null;

    if ("pitzer".equals(model)) {
      SystemPitzer pitzer = new SystemPitzer(temperature, pressure);
      addComponents(pitzer, components);
      if ("phreeqc-ca-mg-cl-so4".equals(datasetSelector)) {
        addMissingIons(pitzer);
      }
      requireElectroneutralInput(pitzer.getPhase(1), components);
      pitzer.init(0);
      applyScalePitzerDataset(pitzer, datasetSelector);
      pitzer.setMixingRule("classic");
      pitzer.setMultiPhaseCheck(true);
      pitzerQualification = pitzer.getPitzerParameterQualification();
      system = pitzer;
    } else if ("electrolyte-cpa".equals(model)) {
      if (input.has("dataset") && !"not-applicable".equals(datasetSelector)) {
        throw new IllegalArgumentException("Pitzer dataset selectors do not apply to electrolyte-CPA parameters");
      }
      SystemElectrolyteCPAstatoil electrolyteCpa = new SystemElectrolyteCPAstatoil(temperature, pressure);
      addComponents(electrolyteCpa, components);
      requireElectroneutralInput(electrolyteCpa.getPhase(1), components);
      electrolyteCpa.chemicalReactionInit();
      electrolyteCpa.createDatabase(true);
      electrolyteCpa.setMixingRule(10);
      electrolyteCpa.setMultiPhaseCheck(true);
      system = electrolyteCpa;
    } else {
      throw new IllegalArgumentException("Unknown electrolyte model '" + model + "'; use pitzer or electrolyte-cpa");
    }

    MultiSaltPrecipitationResult equilibrium = new ThermodynamicOperations(system).precipitateScales(mineralNames);
    JsonObject phaseState = validateAqueousPhaseState(system);
    JsonObject mineralResults = new JsonObject();
    boolean mineralValuesFinite = true;
    int presentSolidCount = 0;
    for (Map.Entry<String, SaltPrecipitationResult> entry : equilibrium.getMineralResults().entrySet()) {
      SaltPrecipitationResult solid = entry.getValue();
      mineralValuesFinite &= Double.isFinite(solid.getInitialSaturationRatio())
          && Double.isFinite(solid.getFinalSaturationRatio()) && solid.getFinalSaturationRatio() > 0.0
          && Double.isFinite(solid.getPrecipitatedMoles()) && solid.getPrecipitatedMoles() >= 0.0
          && Double.isFinite(solid.getPrecipitatedMassGrams()) && solid.getPrecipitatedMassGrams() >= 0.0;
      if (solid.hasPrecipitatedSolid()) {
        presentSolidCount++;
      }
      JsonObject mineral = new JsonObject();
      mineral.addProperty("precipitatedSolid", solid.hasPrecipitatedSolid());
      mineral.addProperty("precipitatedMoles_mol", solid.getPrecipitatedMoles());
      mineral.addProperty("precipitatedMass_g", solid.getPrecipitatedMassGrams());
      mineral.addProperty("initialSaturationRatio", solid.getInitialSaturationRatio());
      mineral.addProperty("finalSaturationRatio", solid.getFinalSaturationRatio());
      mineral.addProperty("complementarityViolation_log10SR", solid.getComplementarityViolation());
      mineralResults.add(entry.getKey(), mineral);
    }

    boolean numericalGatesPass = mineralValuesFinite
        && Double.isFinite(equilibrium.getMaximumComplementarityViolation())
        && equilibrium.getMaximumComplementarityViolation() <= 1.0e-6
        && Double.isFinite(equilibrium.getMaximumComponentBalanceResidualMoles())
        && Double.isFinite(equilibrium.getMaximumNormalizedBalanceResidual())
        && equilibrium.getMaximumNormalizedBalanceResidual() <= 1.0
        && Double.isFinite(equilibrium.getTotalPrecipitatedMassGrams())
        && equilibrium.getTotalPrecipitatedMassGrams() >= 0.0 && phaseState.get("normalizedNonNegative").getAsBoolean()
        && Math.abs(phaseState.get("chargeResidual_molPerKgWater").getAsDouble()) <= 1.0e-10;
    if (!numericalGatesPass) {
      throw new IllegalStateException(
          "Electrolyte multi-scale equilibrium failed complementarity, balance, or phase-state gates");
    }

    JsonObject data = new JsonObject();
    data.addProperty("model", model);
    data.addProperty("authoritativeJavaOperation", "ThermodynamicOperations.precipitateScales");
    data.addProperty("temperature_K", temperature);
    data.addProperty("pressure_bara", pressure);
    data.addProperty("compositionBasis", "component amount in mol; aqueous molality derived from water mass");
    data.addProperty("solidLedgerBasis",
        "pure COMPSALT formula amounts; encoded crystallization water is included, solid solutions are not represented");
    data.addProperty("datasetSelector", datasetSelector);
    data.addProperty("datasetId",
        pitzerQualification == null ? "not-applicable: electrolyte-EOS parameters are not Pitzer parameters"
            : pitzerQualification.getDatasetId());
    data.addProperty("requestedMineralCount", equilibrium.getMineralResults().size());
    data.addProperty("presentSolidCount", presentSolidCount);
    data.addProperty("equilibriumUpdates", equilibrium.getEquilibriumUpdates());
    data.addProperty("maximumComplementarityViolation_log10SR", equilibrium.getMaximumComplementarityViolation());
    data.addProperty("maximumComponentBalanceResidual_mol", equilibrium.getMaximumComponentBalanceResidualMoles());
    data.addProperty("maximumNormalizedBalanceResidual", equilibrium.getMaximumNormalizedBalanceResidual());
    data.addProperty("totalPrecipitatedMass_g", equilibrium.getTotalPrecipitatedMassGrams());
    data.add("mineralResults", mineralResults);
    data.add("aqueousPhaseState", phaseState);
    data.addProperty("engineeringGatesPass", true);
    if (pitzerQualification == null) {
      data.add("pitzerQualificationLevel", null);
      data.add("mineralTargetQualified", null);
    } else {
      data.addProperty("pitzerQualificationLevel", pitzerQualification.getLevel().name());
      data.addProperty("mineralTargetQualified",
          pitzerQualification.isValidatedFor(ValidationTarget.MINERAL_SATURATION_AND_PRECIPITATION));
      data.add("qualificationLimitations", GSON.toJsonTree(pitzerQualification.getLimitations()));
      water.reportFixedBicarbonate(data, datasetSelector);
    }
    if (containsCalciumSulfatePolymorphPair(equilibrium.getMineralResults().keySet())) {
      CalciumSulfatePhaseBoundaryQualification qualification = new ThermodynamicOperations(system)
          .qualifyCalciumSulfatePhaseBoundary();
      data.add("calciumSulfatePhaseBoundaryQualification", calciumSulfateBoundaryEvidence(qualification));
    }
    water.report(data);
    request.report(data);
    addSaltyCpaWarning(data, components, model);
    data.addProperty("publicationReady", false);
    data.addProperty("publicationLimitation",
        "Numerical engineering gates pass, but competitive mixed-brine absolute-solubility and high-pressure "
            + "mineral evidence remain unqualified");
    return data;
  }

  /**
   * Checks whether both calcium-sulfate polymorphs occur in the mineral set.
   *
   * @param mineralNames mineral identifiers to inspect
   * @return {@code true} when both anhydrite and gypsum are present
   */
  private static boolean containsCalciumSulfatePolymorphPair(Set<String> mineralNames) {
    return mineralNames.contains("CaSO4_A") && mineralNames.contains("CaSO4_G");
  }

  /**
   * Serializes qualification evidence for the calcium-sulfate phase boundary.
   *
   * @param qualification phase-boundary qualification result
   * @return JSON object containing qualification evidence
   */
  private static JsonObject calciumSulfateBoundaryEvidence(CalciumSulfatePhaseBoundaryQualification qualification) {
    JsonObject data = new JsonObject();
    data.addProperty("authoritativeJavaOperation", "ThermodynamicOperations.qualifyCalciumSulfatePhaseBoundary");
    data.addProperty("evidenceDoi", qualification.getEvidenceDoi());
    data.addProperty("primaryLineageDoi", qualification.getPrimaryLineageDoi());
    data.addProperty("evidenceLicense", qualification.getEvidenceLicense());
    data.addProperty("referencePressure_bara", CalciumSulfatePhaseBoundaryQualification.REFERENCE_PRESSURE_BARA);
    data.addProperty("evaluatedPressure_bara", qualification.getEvaluatedPressureBara());
    data.addProperty("referencePressureEnvelopePass", qualification.isReferencePressureEnvelopePass());

    JsonObject pureWater = new JsonObject();
    pureWater.addProperty("predictedTransition_C", qualification.getPredictedPureWaterTransitionCelsius());
    pureWater.addProperty("evidenceMinimum_C", qualification.getPureWaterEvidenceMinimumCelsius());
    pureWater.addProperty("evidenceMaximum_C", qualification.getPureWaterEvidenceMaximumCelsius());
    pureWater.addProperty("envelopePass", qualification.isPureWaterEnvelopePass());
    data.add("pureWater", pureWater);

    JsonObject sodiumChloride25C = new JsonObject();
    sodiumChloride25C.addProperty("requiredWaterActivity", qualification.getRequiredWaterActivityAt25Celsius());
    sodiumChloride25C.addProperty("evidenceMinimumWaterActivity",
        qualification.getSodiumChloride25CWaterActivityMinimum());
    sodiumChloride25C.addProperty("evidenceMaximumWaterActivity",
        qualification.getSodiumChloride25CWaterActivityMaximum());
    sodiumChloride25C.addProperty("envelopePass", qualification.isSodiumChloride25CEnvelopePass());
    data.add("sodiumChloride25C", sodiumChloride25C);

    JsonObject sodiumChloride40C = new JsonObject();
    sodiumChloride40C.addProperty("requiredWaterActivity", qualification.getRequiredWaterActivityAt40Celsius());
    sodiumChloride40C.addProperty("evidenceMinimumWaterActivity",
        qualification.getSodiumChloride40CWaterActivityMinimum());
    sodiumChloride40C.addProperty("evidenceMaximumWaterActivity",
        qualification.getSodiumChloride40CWaterActivityMaximum());
    sodiumChloride40C.addProperty("envelopePass", qualification.isSodiumChloride40CEnvelopePass());
    data.add("sodiumChloride40C", sodiumChloride40C);

    data.addProperty("decision", qualification.getDecision());
    data.addProperty("publicationReady", qualification.isPublicationReady());
    data.addProperty("diagnostic", qualification.formatDiagnostic());
    data.add("limitations", GSON.toJsonTree(qualification.getLimitations()));
    return data;
  }

  /**
   * Adds component amounts to a thermodynamic system.
   *
   * @param system system receiving the components
   * @param components component names and amounts in moles
   */
  private static void addComponents(SystemInterface system, Map<String, Double> components) {
    for (Map.Entry<String, Double> component : components.entrySet()) {
      system.addComponent(component.getKey(), component.getValue());
    }
  }

  /**
   * Requires the supplied component amounts to satisfy the electroneutrality check.
   *
   * @param phase aqueous phase used to resolve component charges
   * @param components component names and amounts in moles
   */
  private static void requireElectroneutralInput(PhaseInterface phase, Map<String, Double> components) {
    JsonObject validation = validateElectroneutrality(phase, components);
    if (!validation.get("valid").getAsBoolean()) {
      throw new IllegalArgumentException(
          "Electrolyte input is not electroneutral: residual " + validation.get("chargeResidual_mol").getAsDouble()
              + " mol exceeds tolerance " + validation.get("chargeTolerance_mol").getAsDouble()
              + " mol. Set 'chargeBalanceIon', for example to Cl-, to change one ion until the charge is zero");
    }
  }

  /**
   * Selects the Pitzer parameters for a scale calculation.
   *
   * @param components amounts in mol
   * @return the sulfate set for a water with barium or strontium, otherwise the catalog
   */
  private static String defaultScaleDataset(Map<String, Double> components) {
    return components.getOrDefault("Ba++", 0.0) + components.getOrDefault("Sr++", 0.0) > 0.0 ? "phreeqc-scale-sulfate"
        : "phreeqc-catalog";
  }

  /**
   * Adds the ions that the calcium-magnesium-chloride-sulfate set needs, with no amount.
   *
   * @param system fluid with the components of the user
   */
  private static void addMissingIons(SystemPitzer system) {
    for (String ion : new String[] {"Na+", "Ca++", "Mg++", "Cl-", "SO4--"}) {
      if (!system.hasComponent(ion)) {
        system.addComponent(ion, 0.0);
      }
    }
  }

  /**
   * Tells whether the water has carbonate and the minerals can be calculated with the pH from the charge balance.
   *
   * @param components amounts in mol
   * @param minerals names of the minerals
   * @param model activity model
   * @return true for calcite, gypsum and anhydrite in a water with HCO3-, CO3-- or CO2
   */
  private static boolean usesClosedCarbonateRoute(Map<String, Double> components, List<String> minerals, String model) {
    boolean knownModel = "pitzer".equals(model) || "electrolyte-cpa".equals(model);
    return knownModel && ScaleWaterInput.hasCarbonate(components)
        && CLOSED_SCALE_MINERALS.keySet().containsAll(minerals) && ClosedScaleEquilibrium.supports(components.keySet());
  }

  /**
   * Calculates scale from a water with carbonate.
   *
   * @param request input of the user
   * @param water water to calculate with
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param model activity model
   * @param minerals minerals that the user asked for
   * @param single true for the reply with one mineral
   * @return data of the reply, with the same fields as for other minerals
   */
  private static JsonObject closedCarbonateScale(ScaleEquilibriumRequest request, ScaleWaterInput water,
      double temperature, double pressure, String model, List<String> minerals, boolean single) {
    Map<String, Double> components = water.getComponents();
    double waterKg = components.get("water") * 0.01801528;
    Map<String, Double> molalities = new TreeMap<>();
    components.forEach((name, amount) -> molalities.put(name, amount / waterKg));
    molalities.remove("water");
    ClosedScaleEquilibrium closed = ClosedScaleEquilibrium.solve(
        "pitzer".equals(model) ? ScaleBrineActivities.Model.PITZER : ScaleBrineActivities.Model.ELECTROLYTE_CPA,
        temperature, pressure, molalities);
    ReactiveScaleEquilibrium end = closed.getEquilibrium();

    JsonObject data = new JsonObject();
    data.addProperty("model", model);
    data.addProperty("authoritativeJavaOperation", "ClosedScaleEquilibrium.solve");
    data.addProperty("temperature_K", temperature);
    data.addProperty("pressure_bara", pressure);
    data.addProperty("compositionBasis", "component amount in mol; aqueous molality derived from water mass");
    data.addProperty("datasetId", end.getDatasetId());
    data.addProperty("initialPH", closed.getFeedPH());
    data.addProperty("finalPH", closed.getFinalPH());
    JsonObject results = new JsonObject();
    JsonArray warnings = new JsonArray();
    double totalMass = 0.0;
    int solids = 0;
    for (Map.Entry<String, String> entry : CLOSED_SCALE_MINERALS.entrySet()) {
      double moles = waterKg * end.getSolidsMolPerL().get(entry.getValue());
      double mass = moles * CLOSED_SCALE_GRAM_PER_MOL.get(entry.getKey());
      if (minerals.contains(entry.getKey())) {
        JsonObject mineral = new JsonObject();
        mineral.addProperty("precipitatedSolid", moles > 0.0);
        mineral.addProperty("precipitatedMoles_mol", moles);
        mineral.addProperty("precipitatedMass_g", mass);
        mineral.addProperty("initialSaturationRatio",
            Math.pow(10.0, closed.getFeedSaturationIndices().get(entry.getValue())));
        mineral.addProperty("finalSaturationRatio",
            Math.pow(10.0, end.getFinalSaturationIndices().get(entry.getValue())));
        mineral.addProperty("complementarityViolation_log10SR", end.getMaximumComplementarityViolation());
        results.add(entry.getKey(), mineral);
        totalMass += mass;
        solids += moles > 0.0 ? 1 : 0;
      } else if (moles > 0.0) {
        warnings.add(String.format(java.util.Locale.ROOT,
            "%s also forms, %.3g g. The amounts are for all the solids together", entry.getKey(), mass));
      }
    }
    if (single) {
      data.addProperty("mineral", minerals.get(0));
      results.getAsJsonObject(minerals.get(0)).entrySet().forEach(field -> data.add(field.getKey(), field.getValue()));
      data.addProperty("maximumIonBalanceResidual_mol", waterKg * end.getMaximumElementBalanceResidualMolPerL());
    } else {
      data.addProperty("requestedMineralCount", minerals.size());
      data.addProperty("presentSolidCount", solids);
      data.addProperty("maximumComplementarityViolation_log10SR", end.getMaximumComplementarityViolation());
      data.addProperty("maximumComponentBalanceResidual_mol", waterKg * end.getMaximumElementBalanceResidualMolPerL());
      data.addProperty("totalPrecipitatedMass_g", totalMass);
      data.add("mineralResults", results);
    }
    JsonObject phase = new JsonObject();
    phase.addProperty("chargeResidual_molPerKgWater", end.getChargeResidualEqPerL() / end.getResidualSolventKgPerL());
    phase.addProperty("waterActivity", end.getWaterActivity());
    phase.add("speciesMolality_molPerKgWater", GSON.toJsonTree(end.getSpeciesMolalities()));
    data.add("aqueousPhaseState", phase);
    data.addProperty("engineeringGatesPass", true);
    data.add("qualificationLimitations", GSON.toJsonTree(closed.getLimitations()));
    data.add("warnings", warnings);
    water.report(data);
    request.report(data);
    addSaltyCpaWarning(data, components, model);
    data.addProperty("publicationReady", false);
    data.addProperty("publicationLimitation", "Compared with PHREEQC for four waters. Not compared with field data");
    return data;
  }

  /**
   * Warns when electrolyte CPA is used for a water with much salt.
   *
   * @param data data of the reply
   * @param components amounts in mol
   * @param model activity model
   */
  private static void addSaltyCpaWarning(JsonObject data, Map<String, Double> components, String model) {
    if (!"electrolyte-cpa".equals(model)) {
      return;
    }
    double strength = 0.0;
    for (Map.Entry<String, Double> entry : components.entrySet()) {
      int charge = ScaleWaterInput.charge(entry.getKey());
      strength += 0.5 * charge * charge * entry.getValue();
    }
    strength /= components.get("water") * 0.01801528;
    if (strength > CPA_HIGHEST_IONIC_STRENGTH) {
      if (!data.has("warnings")) {
        data.add("warnings", new JsonArray());
      }
      data.getAsJsonArray("warnings")
          .add(String.format(java.util.Locale.ROOT,
              "The ionic strength is %.1f mol/kg. Above %.0f mol/kg electrolyte CPA gives too high activity, so it can "
                  + "show salt that does not form. Use model pitzer",
              strength, CPA_HIGHEST_IONIC_STRENGTH));
    }
  }

  /**
   * Applies the selected Pitzer parameter dataset for scale calculations.
   *
   * @param system electrolyte system receiving the parameters
   * @param selector scale-dataset identifier
   */
  private static void applyScalePitzerDataset(SystemPitzer system, String selector) {
    if ("phreeqc-ca-mg-cl-so4".equals(selector) || "phreeqc-catalog".equals(selector)) {
      try {
        if ("phreeqc-catalog".equals(selector)) {
          system.applyCompletePhreeqcPitzerCatalogParameters();
        } else {
          system.applyPhreeqcCalciumMagnesiumChlorideSulfateParameters();
        }
      } catch (IllegalArgumentException exception) {
        String covered = String.join(", ", PitzerParameterDatasets.getScaleSulfateIons());
        throw new IllegalArgumentException(exception.getMessage() + ". For sulfate scale in a water with only "
            + covered + ", use dataset phreeqc-scale-sulfate. Leave out other ions with 'ignoreIons', or use model "
            + "electrolyte-cpa", exception);
      }
    } else if ("phreeqc-scale-sulfate".equals(selector)) {
      PitzerParameterDatasets.applyPhreeqcScaleSulfate((PhasePitzer) system.getPhase(1));
    } else {
      throw new IllegalArgumentException(
          "Unknown scale Pitzer dataset selector '" + selector + "'; use one of " + SCALE_DATASETS);
    }
  }

  /**
   * Checks the aqueous phase for finite, non-negative, normalized mole fractions.
   *
   * @param system flashed thermodynamic system
   * @return phase-state validation results
   */
  private static JsonObject validateAqueousPhaseState(SystemInterface system) {
    int aqueousPhaseNumber = system.getPhaseNumberOfPhase("aqueous");
    PhaseInterface aqueous = system.getPhase(aqueousPhaseNumber >= 0 ? aqueousPhaseNumber : 1);
    double moleFractionSum = 0.0;
    boolean finiteNonNegative = true;
    for (int componentIndex = 0; componentIndex < aqueous.getNumberOfComponents(); componentIndex++) {
      ComponentInterface component = aqueous.getComponent(componentIndex);
      double moleFraction = component.getx();
      finiteNonNegative &= Double.isFinite(moleFraction) && moleFraction >= 0.0;
      moleFractionSum += moleFraction;
    }
    JsonObject state = new JsonObject();
    state.addProperty("normalizedNonNegative", finiteNonNegative && Math.abs(moleFractionSum - 1.0) <= 1.0e-12);
    state.addProperty("moleFractionSum", moleFractionSum);
    state.addProperty("normalizationTolerance", 1.0e-12);
    state.addProperty("chargeResidual_molPerKgWater", aqueous.getChargeResidualPerKgWater());
    state.addProperty("ionicStrength_molPerKgWater", aqueous.getIonicStrengthPerKgWater());
    state.addProperty("chargeTolerance_molPerKgWater", 1.0e-10);
    return state;
  }

  /**
   * Reports active-topology coverage and scientific qualification from the authoritative {@link SystemPitzer} APIs.
   *
   * <p>
   * This setup/publication view performs no flash and adopts no parameter. Component amounts are system moles;
   * temperature is K and pressure is bara. The explicit dataset selector prevents a caller from confusing source
   * availability with observable-specific qualification.
   * </p>
   *
   * @param input chemistry analysis input
   * @return deterministic qualification decision and evidence, apart from envelope timing/provenance
   */
  private static JsonObject runPitzerQualification(JsonObject input) {
    double temperature = WaterAnalysisInput.temperatureK(input);
    double pressure = ScaleEquilibriumRequest.requiredFinitePositive(input, "pressure_bara");
    if (!input.has("components") || !input.get("components").isJsonObject()) {
      throw new IllegalArgumentException("'components' must be a JSON object of component moles");
    }

    Map<String, Double> components = new TreeMap<String, Double>();
    for (Map.Entry<String, com.google.gson.JsonElement> entry : input.getAsJsonObject("components").entrySet()) {
      String name = entry.getKey() == null ? "" : entry.getKey().trim();
      if (name.isEmpty() || entry.getValue() == null || entry.getValue().isJsonNull()) {
        throw new IllegalArgumentException("Pitzer component names and amounts must not be empty");
      }
      double amount = entry.getValue().getAsDouble();
      if (!Double.isFinite(amount) || amount < 0.0) {
        throw new IllegalArgumentException("Component '" + name + "' amount must be finite and non-negative mol");
      }
      if (amount > 0.0) {
        components.put(name, amount);
      }
    }
    if (!hasPositiveWater(components)) {
      throw new IllegalArgumentException("Pitzer qualification requires a positive water amount in mol");
    }

    String selector = input.has("dataset") ? input.get("dataset").getAsString().trim().toLowerCase() : "auto";
    SystemPitzer system = new SystemPitzer(temperature, pressure);
    for (Map.Entry<String, Double> component : components.entrySet()) {
      system.addComponent(component.getKey(), component.getValue());
    }
    if ("legacy".equals(selector)) {
      system.useLegacyPitzerParameters();
    }

    PhasePitzer aqueous = (PhasePitzer) system.getPhase(1);
    JsonObject inputValidation = validateElectroneutrality(aqueous, components);
    if (!inputValidation.get("valid").getAsBoolean()) {
      JsonObject rejected = basePitzerQualificationResult(temperature, pressure, selector, inputValidation);
      rejected.addProperty("decision", "REJECTED");
      rejected.addProperty("publicationReady", false);
      rejected.addProperty("diagnostic", "Input ionic composition is not electroneutral");
      return rejected;
    }

    system.init(0);
    applyPitzerDatasetSelection(system, selector);
    PitzerParameterQualification qualification = system.getPitzerParameterQualification();
    PitzerParameterCoverage ionicCoverage = aqueous.getPitzerParameterCoverage();
    PitzerNeutralParameterCoverage neutralCoverage = aqueous.auditNeutralPitzerParameterCoverage();
    JsonObject phaseState = validateNormalizedNonNegativePhase(aqueous);

    ValidationTarget target = parseValidationTarget(input);
    boolean targetQualified = target != null && qualification.isValidatedFor(target);
    JsonObject stateRange = stateRangeEvidence(temperature, aqueous, qualification.getDatasetId());
    boolean insideRange = stateRange.get("checked").getAsBoolean() && stateRange.get("withinRange").getAsBoolean();
    boolean completeTopology = ionicCoverage.isComplete() && neutralCoverage.isComplete();
    boolean publicationReady = completeTopology && targetQualified && insideRange
        && phaseState.get("normalizedNonNegative").getAsBoolean();

    JsonObject data = basePitzerQualificationResult(temperature, pressure, selector, inputValidation);
    data.addProperty("datasetId", qualification.getDatasetId());
    data.addProperty("qualificationLevel", qualification.getLevel().name());
    data.add("validatedSystems", GSON.toJsonTree(qualification.getValidatedSystems()));
    data.add("validatedTargets", validationTargetArray(qualification.getValidatedTargets()));
    data.add("limitations", GSON.toJsonTree(qualification.getLimitations()));
    data.addProperty("qualificationDiagnostic", qualification.formatDiagnostic());
    data.add("ionicCoverage", GSON.toJsonTree(ionicCoverage));
    data.add("neutralCoverage", GSON.toJsonTree(neutralCoverage));
    data.addProperty("completeTopology", completeTopology);
    data.add("aqueousPhaseState", phaseState);
    if (target == null) {
      data.add("requestedValidationTarget", null);
      data.add("targetQualified", null);
    } else {
      data.addProperty("requestedValidationTarget", target.name());
      data.addProperty("targetQualified", targetQualified);
    }
    data.add("stateRange", stateRange);
    data.addProperty("decision", publicationReady ? "ACCEPTED" : "REJECTED");
    data.addProperty("publicationReady", publicationReady);
    data.addProperty("diagnostic", publicationDiagnostic(target, completeTopology, targetQualified, stateRange,
        phaseState.get("normalizedNonNegative").getAsBoolean()));
    return data;
  }

  /**
   * Creates the common result fields for a Pitzer qualification.
   *
   * @param temperature system temperature in kelvin
   * @param pressure system pressure in bara
   * @param selector selected Pitzer parameter dataset
   * @param inputValidation input-validation results
   * @return initial qualification result object
   */
  private static JsonObject basePitzerQualificationResult(double temperature, double pressure, String selector,
      JsonObject inputValidation) {
    JsonObject data = new JsonObject();
    data.addProperty("model", "SystemPitzer / PhasePitzer aqueous GE with SRK gas-oil roles");
    data.addProperty("temperature_K", temperature);
    data.addProperty("pressure_bara", pressure);
    data.addProperty("compositionBasis", "component amount in mol; aqueous molality derived from water mass");
    data.addProperty("datasetSelector", selector);
    data.add("inputValidation", inputValidation);
    return data;
  }

  /**
   * Checks whether a component map contains a positive water amount.
   *
   * @param components component names and amounts
   * @return {@code true} when water is present in a positive amount
   */
  private static boolean hasPositiveWater(Map<String, Double> components) {
    for (Map.Entry<String, Double> component : components.entrySet()) {
      if ("water".equalsIgnoreCase(component.getKey()) && component.getValue() > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Evaluates the ionic charge balance and a scale-aware charge tolerance.
   *
   * @param phase aqueous phase used to resolve ionic charges
   * @param components component names and amounts in moles
   * @return charge-balance validation results
   */
  private static JsonObject validateElectroneutrality(PhaseInterface phase, Map<String, Double> components) {
    double chargeMoles = 0.0;
    double absoluteChargeMoles = 0.0;
    for (Map.Entry<String, Double> component : components.entrySet()) {
      if (!phase.hasComponent(component.getKey())) {
        throw new IllegalArgumentException("Unknown electrolyte component '" + component.getKey() + "'");
      }
      double chargedMoles = phase.getComponent(component.getKey()).getIonicCharge() * component.getValue();
      chargeMoles += chargedMoles;
      absoluteChargeMoles += Math.abs(chargedMoles);
    }
    double tolerance = 1.0e-12 * Math.max(1.0, absoluteChargeMoles);
    JsonObject validation = new JsonObject();
    validation.addProperty("valid", Math.abs(chargeMoles) <= tolerance);
    validation.addProperty("chargeResidual_mol", chargeMoles);
    validation.addProperty("chargeTolerance_mol", tolerance);
    return validation;
  }

  /**
   * Checks that phase mole fractions are finite, non-negative, and normalized.
   *
   * @param phase aqueous Pitzer phase to inspect
   * @return phase-composition validation results
   */
  private static JsonObject validateNormalizedNonNegativePhase(PhasePitzer phase) {
    double moleFractionSum = 0.0;
    boolean finiteNonNegative = true;
    for (int index = 0; index < phase.getNumberOfComponents(); index++) {
      double moleFraction = phase.getComponent(index).getx();
      finiteNonNegative &= Double.isFinite(moleFraction) && moleFraction >= 0.0;
      moleFractionSum += moleFraction;
    }
    JsonObject validation = new JsonObject();
    validation.addProperty("normalizedNonNegative", finiteNonNegative && Math.abs(moleFractionSum - 1.0) <= 1.0e-12);
    validation.addProperty("moleFractionSum", moleFractionSum);
    validation.addProperty("normalizationTolerance", 1.0e-12);
    return validation;
  }

  /**
   * Applies a recognized Pitzer parameter dataset to the aqueous phase.
   *
   * @param system electrolyte system receiving the parameters
   * @param selector dataset selector
   */
  private static void applyPitzerDatasetSelection(SystemPitzer system, String selector) {
    switch (selector) {
    case "auto":
    case "legacy":
      return;
    case "phreeqc-na-k-cl":
      system.applyPhreeqcSodiumPotassiumChlorideParameters();
      return;
    case "phreeqc-co2-na2so4":
      system.applyPhreeqcCo2SodiumSulfateParameters();
      return;
    case "phreeqc-catalog":
      system.applyCompletePhreeqcPitzerCatalogParameters();
      return;
    default:
      throw new IllegalArgumentException(
          "Unknown Pitzer dataset selector '" + selector + "'; use one of " + PITZER_QUALIFICATION_DATASETS);
    }
  }

  /**
   * Reads and parses the optional independent-evidence validation target.
   *
   * @param input Pitzer qualification request
   * @return selected validation target, or {@code null} when none was supplied
   * @throws IllegalArgumentException if the target name is not recognized
   */
  private static ValidationTarget parseValidationTarget(JsonObject input) {
    if (!input.has("validationTarget") || input.get("validationTarget").isJsonNull()
        || input.get("validationTarget").getAsString().trim().isEmpty()) {
      return null;
    }
    String name = input.get("validationTarget").getAsString().trim().toUpperCase();
    try {
      return ValidationTarget.valueOf(name);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(
          "Unknown Pitzer validationTarget '" + name + "'; use " + Arrays.toString(ValidationTarget.values()));
    }
  }

  /**
   * Builds a JSON array of the selected validation targets in enum order.
   *
   * @param targets selected validation targets
   * @return JSON array of target names
   */
  private static JsonArray validationTargetArray(Set<ValidationTarget> targets) {
    JsonArray array = new JsonArray();
    for (ValidationTarget target : ValidationTarget.values()) {
      if (targets.contains(target)) {
        array.add(target.name());
      }
    }
    return array;
  }

  /**
   * Evaluates whether a state falls inside a dataset's declared validation envelope.
   *
   * @param temperature aqueous-phase temperature in kelvin
   * @param phase aqueous Pitzer phase
   * @param datasetId selected parameter dataset identifier
   * @return state-range evidence
   */
  private static JsonObject stateRangeEvidence(double temperature, PhasePitzer phase, String datasetId) {
    JsonObject evidence = new JsonObject();
    evidence.addProperty("checked", false);
    evidence.addProperty("withinRange", false);
    evidence.addProperty("pressureChecked", false);
    evidence.addProperty("reason", "No exact declared-envelope helper is registered for this dataset identity");
    if (PitzerParameterDatasets.PHREEQC_NA_K_CL_ID.equals(datasetId)) {
      double sodium = molality(phase, "Na+");
      double potassium = molality(phase, "K+");
      double chloride = molality(phase, "Cl-");
      evidence.addProperty("checked", true);
      evidence.addProperty("withinRange", PitzerParameterDatasets
          .isWithinSodiumPotassiumChlorideValidationRange(temperature, sodium, potassium, chloride));
      evidence.addProperty("reason", "298.15-423.15 K and 0.1-3 mol/kg total chloride Na-K-Cl envelope");
      evidence.addProperty("sodiumMolality_molPerKgWater", sodium);
      evidence.addProperty("potassiumMolality_molPerKgWater", potassium);
      evidence.addProperty("chlorideMolality_molPerKgWater", chloride);
    } else if (PitzerParameterDatasets.PHREEQC_CO2_NA2SO4_ID.equals(datasetId)) {
      double sulfate = molality(phase, "SO4--");
      evidence.addProperty("checked", true);
      evidence.addProperty("withinRange",
          PitzerParameterDatasets.isWithinCo2SodiumSulfateValidationRange(temperature, sulfate));
      evidence.addProperty("reason", "303.15-423.15 K and 1-2 mol/kg Na2SO4 activity/water-property envelope");
      evidence.addProperty("sodiumSulfateMolality_molPerKgWater", sulfate);
    }
    return evidence;
  }

  /**
   * Returns the aqueous molality of a component, or zero when it is absent.
   *
   * @param phase aqueous Pitzer phase
   * @param componentName component identifier
   * @return component molality in mol/kg water
   */
  private static double molality(PhasePitzer phase, String componentName) {
    if (!phase.hasComponent(componentName)) {
      return 0.0;
    }
    return phase.getComponent(componentName).getMolality(phase);
  }

  /**
   * Explains the first failed criterion in a Pitzer publication qualification.
   *
   * @param target requested observable-specific validation target
   * @param completeTopology whether the active ionic topology is complete
   * @param targetQualified whether the dataset is independently qualified for the target
   * @param stateRange evidence for the declared state envelope
   * @param normalizedNonNegative whether the aqueous phase is valid and normalized
   * @return acceptance or rejection diagnostic
   */
  private static String publicationDiagnostic(ValidationTarget target, boolean completeTopology,
      boolean targetQualified, JsonObject stateRange, boolean normalizedNonNegative) {
    if (!completeTopology) {
      return "Rejected: active ionic or neutral Pitzer topology is incomplete";
    }
    if (target == null) {
      return "Rejected: validationTarget is required for an observable-specific publication decision";
    }
    if (!targetQualified) {
      return "Rejected: selected dataset is not independently qualified for " + target;
    }
    if (!stateRange.get("checked").getAsBoolean()) {
      return "Rejected: no exact state-range helper is registered for the selected dataset";
    }
    if (!stateRange.get("withinRange").getAsBoolean()) {
      return "Rejected: current state is outside the declared independent-evidence envelope";
    }
    if (!normalizedNonNegative) {
      return "Rejected: aqueous phase is not finite, non-negative, and normalized";
    }
    return "Accepted: complete topology, observable qualification, and declared state envelope all pass";
  }

  // ─── Helpers ───────────────────────────────────────────

  /**
   * Reads an optional numeric field as a double.
   *
   * @param o input JSON object
   * @param key field name
   * @param def value returned when the field is absent or null
   * @return field value or default
   */
  private static double d(JsonObject o, String key, double def) {
    return (o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsDouble() : def;
  }

  /**
   * Reads an optional numeric field as an integer.
   *
   * @param o input JSON object
   * @param key field name
   * @param def value returned when the field is absent or null
   * @return field value or default
   */
  private static int i(JsonObject o, String key, int def) {
    return (o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsInt() : def;
  }

  /**
   * Reads an optional boolean field.
   *
   * @param o input JSON object
   * @param key field name
   * @param def value returned when the field is absent or null
   * @return field value or default
   */
  private static boolean bool(JsonObject o, String key, boolean def) {
    return (o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsBoolean() : def;
  }

  /**
   * Encodes a chemistry failure and its remediation guidance as JSON.
   *
   * @param code stable error code
   * @param message error detail
   * @param remediation suggested corrective action
   * @return JSON error response
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    return GSON.toJson(error);
  }
}
