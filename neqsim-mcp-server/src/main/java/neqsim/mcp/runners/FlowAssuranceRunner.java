package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.watertreatment.ChemicalDoseLagModel;
import neqsim.process.equipment.watertreatment.DemulsifierDoseResponseModel;
import neqsim.process.equipment.watertreatment.OilInWaterAnalyzerDriftModel;
import neqsim.process.equipment.watertreatment.OilInWaterDoseOptimizer;
import neqsim.process.equipment.watertreatment.OilInWaterMonthlyComplianceMonitor;
import neqsim.pvtsimulation.flowassurance.AsphalteneStabilityAnalyzer;
import neqsim.pvtsimulation.flowassurance.DeBoerAsphalteneScreening;
import neqsim.pvtsimulation.flowassurance.EmulsionViscosityCalculator;
import neqsim.pvtsimulation.flowassurance.HydrateRiskMapper;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.WaterPhaseBoundaryResult;
import neqsim.thermodynamicoperations.WaterPhaseBoundaryResult.BoundaryResult;

/**
 * Stateless flow assurance runner for MCP integration.
 *
 * <p>
 * Supports hydrate risk mapping, wax appearance temperature, asphaltene stability screening, CO2/H2S corrosion
 * prediction, scale prediction, erosion analysis, pipeline cooldown, and emulsion viscosity calculations.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlowAssuranceRunner {

  /** JSON serializer used for flow-assurance responses. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
  /** Strict JSON for boundary results: unavailable numerical fields remain explicit nulls. */
  private static final Gson BOUNDARY_GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

  /** Fields consumed by hydrate-profile mapping, not the union of all flow-assurance options. */
  private static final List<String> HYDRATE_MAP_FIELDS = Collections.unmodifiableList(Arrays.asList("analysis",
      "analysisConfig", "model", "mixingRule", "components", "pressure_bara", "temperature_C", "profilePoints"));

  /** Fields consumed by each hydrate-profile station. */
  private static final List<String> HYDRATE_STATION_FIELDS = Collections
      .unmodifiableList(Arrays.asList("km", "pressure_bara", "temperature_C"));

  /** Thermal input names for the lumped pipeline cooldown study, including output-unit aliases. */
  private static final List<String> COOLDOWN_FIELDS = Arrays.asList("initialFluidTemperature_C", "ambientTemperature_C",
      "targetTemperature_C", "totalTimeHours", "internalDiameter_m", "wallThickness_m", "wallThickness_mm",
      "insulationThickness_m", "insulationThickness_mm", "insulationConductivity_W_mK", "overallUValue_W_m2K",
      "overallUValue_Wm2K", "fluidDensity_kg_m3", "fluidSpecificHeat_J_kgK");
  /** Non-thermal fields consumed by fluid construction and the shared request. */
  private static final List<String> COOLDOWN_FLUID_FIELDS = Arrays.asList("analysis", "model", "mixingRule",
      "components", "temperature_C", "temperature", "pressure_bara", "pressure");
  /** Longest admitted lumped cooldown screening duration (one year), bounding the five-minute time grid. */
  private static final double COOLDOWN_MAX_HOURS = 8760.0;

  /** Liquid water per mole of gas in the corrosion model. */
  private static final double CORROSION_LIQUID_WATER = 0.05;

  /** Largest total dose that hydrateDose accepts, in kg pure inhibitor per kg total feed water. */
  private static final double MAX_TOTAL_DOSE = 2.0;

  /** Input that has a default value in the models. */
  private static final Map<String, String[][]> ASSUMED_INPUT = createAssumedInput();

  /** Supported analyses. */
  private static final List<String> SUPPORTED_ANALYSES = Collections.unmodifiableList(Arrays.asList("hydrateRiskMap",
      "hydrateDose", "waxAppearance", "asphalteneStability", "CO2Corrosion", "scalePrediction", "erosion",
      "pipelineCooldown", "shutInRestart", "emulsionViscosity", "demulsifierDoseOptimization", "waterPhaseBoundaries"));

  /** Fields of the fluid and its state, which every analysis accepts, also when it does not read them. */
  private static final List<String> FLUID_FIELDS = Collections
      .unmodifiableList(Arrays.asList("temperature_C", "pressure_bara", "model", "mixingRule", "components"));

  /**
   * Private constructor — all methods are static.
   */
  private FlowAssuranceRunner() {
  }

  /**
   * Lists the input that has a default value in the models.
   *
   * @return pairs of field name and assumed value by analysis
   */
  private static Map<String, String[][]> createAssumedInput() {
    Map<String, String[][]> assumed = new java.util.HashMap<>();
    assumed.put("CO2Corrosion", new String[][] {{"pipeDiameter_m", "0.254 m"}});
    assumed.put("pipelineCooldown", new String[][] {{"internalDiameter_m", "0.254 m"}, {"wallThickness_m", "0.0127 m"},
        {"ambientTemperature_C", "4 C"}, {"insulationThickness_m", "0.05 m"}});
    assumed.put("scalePrediction",
        new String[][] {{"temperature_C", "80 C"}, {"pressure_bara", "100 bara"}, {"calcium_mgL", "1000 mg/L"},
            {"barium_mgL", "0 mg/L"}, {"strontium_mgL", "0 mg/L"}, {"iron_mgL", "0 mg/L"},
            {"bicarbonate_mgL", "500 mg/L"}, {"sulphate_mgL", "100 mg/L"}, {"TDS_mgL", "50000 mg/L"},
            {"CO2PartialPressure_bara", "2 bara"}, {"pH", "6.5"}});
    assumed.put("emulsionViscosity",
        new String[][] {{"oilViscosity_cP", "10 cP"}, {"waterViscosity_cP", "0.5 cP"}, {"waterCut", "0.30"}});
    return assumed;
  }

  /**
   * Adds a warning for each input that is not given and has a default value.
   *
   * @param analysis analysis name
   * @param input the JSON input
   * @param warnings list to extend
   */
  private static void addAssumedInput(String analysis, JsonObject input, List<String> warnings) {
    for (String[] field : ASSUMED_INPUT.getOrDefault(analysis, new String[0][])) {
      if (!input.has(field[0])) {
        warnings.add(field[0] + " is not given, " + field[1] + " is assumed");
      }
    }
  }

  /**
   * Returns the list of supported flow assurance analysis types.
   *
   * @return unmodifiable list of analysis type names
   */
  public static List<String> getSupportedAnalyses() {
    return SUPPORTED_ANALYSES;
  }

  /**
   * Runs a flow assurance analysis from a JSON input string.
   *
   * @param json the JSON analysis specification
   * @return a JSON string with status and analysis results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON flow assurance specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    long startTime = System.currentTimeMillis();

    if (!input.has("analysis")) {
      return errorJson("MISSING_ANALYSIS", "No 'analysis' field specified",
          "Provide 'analysis': one of " + SUPPORTED_ANALYSES);
    }
    String analysis = input.get("analysis").getAsString();
    if (!SUPPORTED_ANALYSES.contains(analysis)) {
      return errorJson("UNKNOWN_ANALYSIS", "Unknown analysis type: " + analysis, "Use one of: " + SUPPORTED_ANALYSES);
    }

    JsonObject saraBasis = null;
    if ("asphalteneStability".equals(analysis) && input.has("SARA")) {
      try {
        saraBasis = saraBasis(input.get("SARA"));
      } catch (IllegalArgumentException e) {
        return errorJson("INPUT_ERROR", e.getMessage(),
            "Provide four nonnegative SARA mass fractions summing to 1 or weight percentages summing to 100");
      }
    }

    try {
      if (input.has("model") && "ECPA".equalsIgnoreCase(input.get("model").getAsString())
          && !"hydrateRiskMap".equals(analysis)) {
        throw new IllegalArgumentException("ECPA is supported only for hydrateRiskMap in flow assurance");
      }
      if ("scalePrediction".equals(analysis)) {
        input = WaterAnalysisInput.forFlowAssurance(input);
      } else if ("pipelineCooldown".equals(analysis)) {
        input = normalizeCooldownInput(input);
      }
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("analysis", analysis);

      List<String> warnings = new java.util.ArrayList<>();
      addAssumedInput(analysis, input, warnings);
      JsonObject data;
      switch (analysis) {
      case "hydrateDose":
        data = hydrateDose(input, warnings);
        break;
      case "hydrateRiskMap":
        data = runHydrateRiskMap(input, warnings);
        break;
      case "waxAppearance":
        data = input.has("waxCalibration") ? calibrateWax(input, warnings) : runWaxAppearance(input, warnings);
        if (data.has("waxOnsetStatus") && ("WAX_AT_WARM_BOUNDARY".equals(data.get("waxOnsetStatus").getAsString())
            || "NO_WAX_IN_RANGE".equals(data.get("waxOnsetStatus").getAsString()))) {
          result.addProperty("status", "partial");
          warnings.add(data.get("waxOnsetMessage").getAsString());
        }
        break;
      case "asphalteneStability":
        data = runAsphalteneStability(input, warnings, saraBasis);
        break;
      case "CO2Corrosion":
        data = runCO2Corrosion(input, warnings);
        break;
      case "scalePrediction":
        data = runScalePrediction(input, warnings);
        break;
      case "erosion":
        data = runErosion(input, warnings);
        break;
      case "shutInRestart":
        data = PipeShutdownStudy.run(input, createFluidFromInput(input, warnings));
        break;
      case "pipelineCooldown":
        data = runPipelineCooldown(input, warnings);
        break;
      case "emulsionViscosity":
        data = runEmulsionViscosity(input);
        break;
      case "demulsifierDoseOptimization":
        data = runDemulsifierDoseOptimization(input);
        break;
      case "waterPhaseBoundaries":
        data = runWaterPhaseBoundaries(input, warnings);
        if (!data.get("complete").getAsBoolean()) {
          result.addProperty("status", "partial");
        }
        break;
      default:
        return errorJson("UNKNOWN_ANALYSIS", "Not implemented: " + analysis, "");
      }

      result.add("data", data);

      List<String> unresolved = collectUnresolvedResults(analysis, data);
      if (!unresolved.isEmpty()) {
        return errorJson("RESULT_NOT_AVAILABLE",
            analysis + " produced no usable result: " + String.join("; ", unresolved),
            "emulsionViscosity".equals(analysis)
                ? "Check inversionWaterCut and waterCut, or use an emulsionModel without a packing limit, such as woelflin."
                : "waxAppearance".equals(analysis)
                    ? "Check the wax model and the reported grid and flash outcomes before widening temperatureRange."
                    : "For hydrateRiskMap the fluid must contain 'water' (use model 'CPA' for polar systems); check that "
                        + "pressure_bara/temperature_C or profilePoints are inside the hydrate-forming range. "
                        + "An unavailable value is reported as an error rather than as LOW risk.",
            data);
      }

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("flow assurance: " + analysis);
      boolean converged = !"waterPhaseBoundaries".equals(analysis) || data.get("complete").getAsBoolean();
      if ("waxAppearance".equals(analysis) && data.has("failedFlashCount")) {
        converged = data.get("failedFlashCount").getAsInt() == 0;
      }
      provenance.setConverged(converged);
      if ("waterPhaseBoundaries".equals(analysis) || "hydrateRiskMap".equals(analysis)) {
        provenance.setThermodynamicModel(data.get("model").getAsString());
        provenance.setMixingRule(data.get("mixingRule").getAsString());
      }
      if ("waterPhaseBoundaries".equals(analysis)) {
        provenance.addLimitation(data.get("explanation").getAsString());
      }
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      if (data.has("failureReasons")) {
        for (JsonElement reason : data.getAsJsonArray("failureReasons")) {
          provenance.addLimitation(reason.getAsString());
        }
      }
      if (!warnings.isEmpty()) {
        for (String warning : warnings) {
          provenance.addApplicabilityWarning(warning);
        }
        result.add("warnings", GSON.toJsonTree(warnings));
        result.add("qualityGate",
            ApiEnvelope.qualityGate("warning", "Some input is assumed or outside the model, see warnings", true));
      }
      result.add("provenance", GSON.toJsonTree(provenance));

      return "waterPhaseBoundaries".equals(analysis) || "waxAppearance".equals(analysis) ? BOUNDARY_GSON.toJson(result)
          : GSON.toJson(result);
    } catch (DoseLimitException e) {
      return errorJson("DOSE_LIMIT_TOO_LOW", e.getMessage(), e.remediation, e.shortfall);
    } catch (Exception e) {
      return errorJson("FLOW_ASSURANCE_ERROR", "Analysis failed: " + e.getMessage(),
          "Check input parameters for " + analysis);
    }
  }

  /**
   * Calculates the three CPA boundaries while retaining inhibitors and characterized oil components.
   *
   * @param input CPA fluid specification with explicit absolute pressure
   * @param warnings list to extend with model limitations
   * @return independent liquid-water, ice and hydrate outcomes, including partial failures
   */
  private static JsonObject runWaterPhaseBoundaries(JsonObject input, List<String> warnings) {
    if (!input.has("pressure_bara")) {
      throw new IllegalArgumentException("waterPhaseBoundaries requires explicit pressure_bara");
    }
    JsonObject configured = input.deepCopy();
    if (!configured.has("model")) {
      configured.addProperty("model", "CPA");
    }
    if (!"CPA".equalsIgnoreCase(configured.get("model").getAsString())) {
      throw new IllegalArgumentException("waterPhaseBoundaries requires Statoil CPA with mixing rule 10");
    }
    SystemInterface fluid = createFluidFromInput(configured, warnings);
    if (input.has("pressure_bara")) {
      fluid.setPressure(input.get("pressure_bara").getAsDouble());
    }
    if (input.has("temperature_C")) {
      fluid.setTemperature(input.get("temperature_C").getAsDouble() + 273.15);
    }
    if (fluid.getMixingRule().getValue() != 10) {
      throw new IllegalArgumentException("waterPhaseBoundaries requires CPA mixing rule 10");
    }
    if (input.has("tbpFractions")) {
      for (JsonElement fraction : input.getAsJsonArray("tbpFractions")) {
        addWaterBoundaryFraction(fluid, fraction.getAsJsonObject(), false);
      }
    }
    if (input.has("plusFraction")) {
      addWaterBoundaryFraction(fluid, input.getAsJsonObject("plusFraction"), true);
    }
    // New JSON-defined fractions require the same CPA rule after all components have been added.
    fluid.setMixingRule(10);
    WaterPhaseBoundaryResult comparison = new ThermodynamicOperations(fluid).cpaWaterPhaseBoundaryTemperatures();
    JsonObject data = new JsonObject();
    data.addProperty("model", comparison.getModel());
    data.addProperty("mixingRule", comparison.getMixingRule());
    data.addProperty("pressure_bara", comparison.getPressureBara());
    data.addProperty("waterMoleFraction", comparison.getWaterMoleFraction());
    data.add("moleFractions", GSON.toJsonTree(comparison.getMoleFractions()));
    data.addProperty("complete", comparison.isComplete());
    data.addProperty("explanation", comparison.getExplanation());
    data.add("liquidWater", waterBoundaryJson(comparison.getLiquidWater()));
    data.add("ice", waterBoundaryJson(comparison.getIce()));
    data.add("hydrate", waterBoundaryJson(comparison.getHydrate()));
    JsonArray reasons = new JsonArray();
    for (BoundaryResult boundary : new BoundaryResult[] {comparison.getLiquidWater(), comparison.getIce(),
        comparison.getHydrate()}) {
      if (!boundary.isConverged()) {
        reasons.add(boundary.getStatus().name() + ": " + boundary.getDiagnostic());
      }
    }
    data.add("failureReasons", reasons);
    return data;
  }

  /**
   * Adds an explicitly characterized oil fraction without extracting a gas-only feed.
   *
   * @param fluid receiving CPA fluid
   * @param fraction named fraction with mole fraction, kg/mol molar mass and g/cm3 density
   * @param plus true to add a plus fraction, false to add a TBP fraction
   */
  private static void addWaterBoundaryFraction(SystemInterface fluid, JsonObject fraction, boolean plus) {
    String name = fraction.get("name").getAsString();
    double amount = fraction.get("moleFraction").getAsDouble();
    double molarMass = fraction.get("molarMass_kg_mol").getAsDouble();
    double density = fraction.get("density_g_cm3").getAsDouble();
    if (!Double.isFinite(amount) || amount < 0.0 || !Double.isFinite(molarMass) || molarMass <= 0.0
        || !Double.isFinite(density) || density <= 0.0) {
      throw new IllegalArgumentException(
          "Oil fractions require finite nonnegative moleFraction and positive " + "molarMass_kg_mol and density_g_cm3");
    }
    if (plus) {
      fluid.addPlusFraction(name, amount, molarMass, density);
    } else {
      fluid.addTBPfraction(name, amount, molarMass, density);
    }
  }

  /**
   * Serializes one boundary without publishing non-finite numbers as usable temperatures.
   *
   * @param boundary boundary-specific calculation outcome
   * @return JSON with status, reference and nullable numerical fields
   */
  private static JsonObject waterBoundaryJson(BoundaryResult boundary) {
    JsonObject result = new JsonObject();
    result.addProperty("status", boundary.getStatus().name());
    result.addProperty("converged", boundary.isConverged());
    result.addProperty("phaseReference", boundary.getPhaseReference());
    result.addProperty("diagnostic", boundary.getDiagnostic());
    addFiniteProperty(result, "temperature_C", boundary.getTemperatureC());
    addFiniteProperty(result, "residual", boundary.getResidual());
    addFiniteProperty(result, "waterActivity", boundary.getWaterActivity());
    return result;
  }

  /**
   * Adds a finite numeric property or JSON null for an unavailable value.
   *
   * @param object receiving JSON object
   * @param name property name
   * @param value finite value or a non-finite unavailable marker
   */
  private static void addFiniteProperty(JsonObject object, String name, double value) {
    if (Double.isFinite(value)) {
      object.addProperty(name, value);
    } else {
      object.add(name, JsonNull.INSTANCE);
    }
  }

  /**
   * Runs hydrate risk mapping along a pipeline profile.
   *
   * @param input the JSON input with fluid and profile data
   * @param warnings list to extend with model limitations
   * @return JSON object with hydrate risk results
   */
  private static JsonObject runHydrateRiskMap(JsonObject input, List<String> warnings) {
    if (input.has("analysisConfig")
        && (!input.get("analysisConfig").isJsonObject() || input.getAsJsonObject("analysisConfig").size() != 0)) {
      throw new IllegalArgumentException("hydrateRiskMap does not apply analysisConfig. Include inhibitors in "
          + "components on the same mole basis as the wet feed.");
    }
    for (String field : input.keySet()) {
      if (!HYDRATE_MAP_FIELDS.contains(field)) {
        throw new IllegalArgumentException("Unsupported hydrateRiskMap field '" + field
            + "'. Include inhibitors in components on the same mole basis as the wet feed.");
      }
    }
    SystemInterface fluid = createFluidFromInput(input, warnings);
    HydrateRiskMapper mapper = new HydrateRiskMapper(fluid);
    addHydrateStations(mapper, input);
    HydrateRiskMapper.RiskProfile riskProfile = mapper.calculate();
    JsonObject data = JsonParser.parseString(riskProfile.toJson()).getAsJsonObject();
    // The mapper flashes clones. Record its actual base system, including canonical names and trace inhibitors.
    data.addProperty("model", fluid.getModelName());
    data.addProperty("mixingRule", fluid.getMixingRule().getValue());
    data.addProperty("mixingRuleName", fluid.getMixingRule().toString());
    JsonObject fractions = new JsonObject();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      fractions.addProperty(fluid.getComponent(i).getName(),
          fluid.getComponent(i).getNumberOfmoles() / fluid.getTotalNumberOfMoles());
    }
    JsonObject feed = new JsonObject();
    feed.addProperty("basis", "mole_fraction");
    feed.add("components", fractions);
    data.add("feed", feed);
    return data;
  }

  /**
   * Checks all requested locations before any hydrate flash. Silently preferring a profile over a supplied operating
   * point can change the sign of the minimum margin. Preserve input order, including repeated distances.
   *
   * @param mapper destination for the operating points
   * @param input single station or profile request
   */
  private static void addHydrateStations(HydrateRiskMapper mapper, JsonObject input) {
    if (!input.has("profilePoints")) {
      addHydrateStation(mapper, input, 0.0);
      return;
    }
    if (input.has("pressure_bara") || input.has("temperature_C")) {
      throw new IllegalArgumentException("Use either profilePoints or a single pressure_bara and temperature_C pair.");
    }
    JsonElement points = input.get("profilePoints");
    if (!points.isJsonArray() || points.getAsJsonArray().size() == 0) {
      throw new IllegalArgumentException("Expected a nonempty profilePoints array.");
    }
    for (JsonElement element : points.getAsJsonArray()) {
      if (!element.isJsonObject() || !element.getAsJsonObject().keySet().containsAll(HYDRATE_STATION_FIELDS)
          || element.getAsJsonObject().size() != HYDRATE_STATION_FIELDS.size()) {
        throw new IllegalArgumentException(
            "Each profilePoints entry must contain only km, pressure_bara and temperature_C.");
      }
      JsonObject station = element.getAsJsonObject();
      addHydrateStation(mapper, station, stationNumber(station, "km"));
    }
  }

  /**
   * Adds one physical operating point using absolute pressure and Celsius temperature.
   *
   * @param mapper destination for the station
   * @param station object containing the operating conditions
   * @param distanceKm position along the profile in kilometres
   */
  private static void addHydrateStation(HydrateRiskMapper mapper, JsonObject station, double distanceKm) {
    double pressure = stationNumber(station, "pressure_bara");
    double temperature = stationNumber(station, "temperature_C");
    if (pressure <= 0.0 || temperature <= -273.15) {
      throw new IllegalArgumentException("Expected positive pressure_bara and temperature_C above absolute zero.");
    }
    mapper.addProfilePoint(distanceKm, pressure, temperature);
  }

  /**
   * Reads a finite station coordinate without coercing text or a one-element array to a number.
   *
   * @param station station or single-point request
   * @param field required coordinate including its unit
   * @return coordinate in the declared unit
   */
  private static double stationNumber(JsonObject station, String field) {
    JsonElement value = station.get(field);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException("Expected a finite number for " + field + ".");
    }
    return value.getAsDouble();
  }

  /**
   * Runs wax appearance temperature calculation.
   *
   * @param input the JSON input with fluid definition
   * @param warnings list to extend with model limitations
   * @return JSON object with WAT results
   */
  private static JsonObject runWaxAppearance(JsonObject input, List<String> warnings) {
    SystemInterface fluid = createFluidFromInput(input, warnings);
    if (input.has("tbpFractions"))
      for (JsonElement cut : input.getAsJsonArray("tbpFractions"))
        addWaterBoundaryFraction(fluid, cut.getAsJsonObject(), false);
    if (input.has("plusFraction"))
      addWaterBoundaryFraction(fluid, input.getAsJsonObject("plusFraction"), true);
    String rule = FluidDefaults.resolveMixingRule(input,
        input.has("model") ? input.get("model").getAsString().toUpperCase(java.util.Locale.ROOT) : "SRK");
    if (fluid.hasPlusFraction())
      fluid.getCharacterization().characterisePlusFraction();
    fluid.setMixingRule(rule);
    String basis = input.has("waxBasis") ? input.get("waxBasis").getAsString() : "live";
    if ("stockOil".equals(basis)) {
      fluid.setTemperature(288.15);
      fluid.setPressure(1.01325);
      new ThermodynamicOperations(fluid).TPflash();
      if (!fluid.hasPhaseType("oil"))
        throw new IllegalArgumentException("No stock oil");
      fluid = fluid.phaseToSystem("oil");
    } else if (!"live".equals(basis))
      throw new IllegalArgumentException("Specify live or stockOil");
    String model = input.has("waxModel") ? input.get("waxModel").getAsString() : "Pedersen";
    if (input.has("waxParameters")) {
      JsonObject params = input.getAsJsonObject("waxParameters");
      double fusion = getDouble(params, "fusionFactor", 1);
      double triple = getDouble(params, "tripleFactor", 1);
      double paraffin = getDouble(params, "paraffinA", 1.074);
      if (!(fusion > 0 && triple > 0 && paraffin > 0 && Double.isFinite(fusion + triple + paraffin)))
        throw new IllegalArgumentException("Invalid wax parameters");
      fluid.getWaxModel().setParameterWaxHeatOfFusion(0, fusion);
      fluid.getWaxModel().setParameterWaxTriplePointTemperature(0, triple);
      fluid.getWaxModel().setWaxParameter(0, paraffin);
    }
    fluid.enableWaxModel(model);
    neqsim.pvtsimulation.flowassurance.WaxCurveCalculator wax = new neqsim.pvtsimulation.flowassurance.WaxCurveCalculator(
        fluid);
    if (input.has("pressure_bara")) {
      wax.setPressure(input.get("pressure_bara").getAsDouble());
    }
    if (input.has("temperatureRange")) {
      JsonElement requestedRange = input.get("temperatureRange");
      if (!requestedRange.isJsonObject()) {
        throw new IllegalArgumentException("temperatureRange must be an object with startC, endC and optional stepC");
      }
      JsonObject range = requestedRange.getAsJsonObject();
      if (!range.has("startC") || !range.has("endC")) {
        throw new IllegalArgumentException("temperatureRange requires startC and endC");
      }
      double start = range.get("startC").getAsDouble();
      double end = range.get("endC").getAsDouble();
      double step = getDouble(range, "stepC", 5.0);
      wax.setTemperatureRange(start, end, step);
      if (Math.ceil((end - start) / Math.max(0.1, step)) > 500) {
        throw new IllegalArgumentException("Maximum 501 wax grid points");
      }
    }
    wax.calculate();
    JsonObject data = new JsonObject();
    data.addProperty("waxBasis", basis);
    data.addProperty("waxModel", model);
    data.addProperty("warning",
        "Wax former inventory inferred from characterization. Screening only without measured WAT and wax fraction data.");
    addFiniteProperty(data, "waxAppearanceTemperature_C", wax.getWaxAppearanceTemperatureC());
    double[] temperatures = wax.getTemperaturesC();
    double[] rawFractions = wax.getRawWaxFractions();
    data.add("rawWaxWeightFractions", toJsonArray(rawFractions));
    data.add("warmBoundary", waxBoundary(temperatures[0], rawFractions[0]));
    int last = temperatures.length - 1;
    data.add("coldBoundary", waxBoundary(temperatures[last], rawFractions[last]));
    data.addProperty("successfulFlashCount", wax.getSuccessCount());
    data.addProperty("failedFlashCount", wax.getFailCount());
    String onsetStatus = wax.getOnsetStatus().name();
    if ("NO_WAX_IN_RANGE".equals(onsetStatus)) {
      boolean hasWaxFormers = false;
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        if (fluid.getComponent(i).isWaxFormer() && fluid.getComponent(i).getNumberOfmoles() > 0) {
          hasWaxFormers = true;
          break;
        }
      }
      if (!hasWaxFormers) {
        onsetStatus = "NO_WAX_FORMERS";
      }
    }
    data.addProperty("waxOnsetStatus", onsetStatus);
    switch (onsetStatus) {
    case "WAX_AT_WARM_BOUNDARY":
      data.addProperty("waxOnsetMessage",
          "Wax is already present at the warm boundary. Raise endC to bracket the onset.");
      break;
    case "NO_WAX_IN_RANGE":
      data.addProperty("waxOnsetMessage",
          "No wax was detected on the sampled temperature grid. Lower startC to look for onset.");
      break;
    case "NO_WAX_FORMERS":
      data.addProperty("waxOnsetMessage", "The configured fluid has no positive wax-former inventory.");
      break;
    case "FLASH_FAILED":
      data.addProperty("waxOnsetMessage",
          "A wax flash or onset refinement failed before an onset could be established.");
      JsonArray failures = new JsonArray();
      for (String failure : wax.getFailureMessages()) {
        if (failure != null) {
          failures.add(failure);
        }
      }
      data.add("failureReasons", failures);
      break;
    default:
      break;
    }
    if (input.has("profilePoints")) {
      JsonArray points = input.getAsJsonArray("profilePoints");
      if (points.size() > 100)
        throw new IllegalArgumentException("Maximum 100 stations");
      JsonArray rows = new JsonArray();
      java.util.Map<Double, Double> onset = new java.util.HashMap<Double, Double>();
      onset.put(wax.getPressureBara(), wax.getWaxAppearanceTemperatureC());
      for (JsonElement point : points) {
        JsonObject row = point.getAsJsonObject().deepCopy();
        double pressure = row.get("pressure_bara").getAsDouble();
        double temperature = row.get("temperature_C").getAsDouble();
        if (!onset.containsKey(pressure)) {
          neqsim.pvtsimulation.flowassurance.WaxCurveCalculator local = new neqsim.pvtsimulation.flowassurance.WaxCurveCalculator(
              fluid);
          local.setPressure(pressure);
          if (input.has("temperatureRange")) {
            JsonObject range = input.getAsJsonObject("temperatureRange");
            local.setTemperatureRange(range.get("startC").getAsDouble(), range.get("endC").getAsDouble(),
                getDouble(range, "stepC", 5));
          }
          local.calculate();
          onset.put(pressure, local.getWaxAppearanceTemperatureC());
        }
        double wat = onset.get(pressure);
        if (!Double.isFinite(wat))
          throw new IllegalArgumentException("Unresolved WAT at " + pressure + " bara");
        row.addProperty("wat_C", wat);
        row.addProperty("waxMargin_C", temperature - wat);
        row.addProperty("waxMassFraction", wax.fractionAt(temperature, pressure));
        if (input.has("hydrateFluid")) {
          JsonObject h = input.getAsJsonObject("hydrateFluid").deepCopy();
          h.remove("profilePoints");
          h.addProperty("pressure_bara", pressure);
          h.addProperty("temperature_C", temperature);
          SystemInterface water = createFluidFromInput(h, warnings);
          double ht = new HydrateRiskMapper(water).addProfilePoint(0, pressure, temperature).calculate().getPoints()
              .get(0).hydrateTemperatureC;
          if (!Double.isFinite(ht))
            throw new IllegalArgumentException("Unresolved hydrate boundary");
          row.addProperty("hydrate_C", ht);
          row.addProperty("hydrateMargin_C", temperature - ht);
        }
        rows.add(row);
      }
      data.add("profile", rows);
    }
    data.addProperty("pressure_bara", wax.getPressureBara());
    if (input.has("sensitivityFraction")) {
      if (!input.has("plusFraction") || input.has("waxCalibration"))
        throw new IllegalArgumentException("Sensitivity requires a plus fraction");
      double span = input.get("sensitivityFraction").getAsDouble();
      if (!(span > 0 && span < 1))
        throw new IllegalArgumentException("Specify relative sensitivity between zero and one");
      JsonArray sensitivity = new JsonArray();
      for (double factor : new double[] {1 - span, 1 + span}) {
        JsonObject trial = input.deepCopy();
        trial.remove("sensitivityFraction");
        trial.remove("profilePoints");
        JsonObject plus = trial.getAsJsonObject("plusFraction");
        double mass = plus.get("molarMass_kg_mol").getAsDouble() * factor;
        plus.addProperty("molarMass_kg_mol", mass);
        JsonObject trialResult = runWaxAppearance(trial, warnings);
        JsonObject row = new JsonObject();
        row.addProperty("molarMass_kg_mol", mass);
        row.add("wat_C", trialResult.get("waxAppearanceTemperature_C"));
        sensitivity.add(row);
      }
      data.add("sensitivityFixedKij", sensitivity);
    }
    data.add("temperatures_C", toJsonArray(temperatures));
    data.add("waxWeightFractions", toJsonArray(wax.getWaxWeightFractions()));
    return data;
  }

  /**
   * Reports a sampled boundary using the raw fraction, preserving an unavailable flash result.
   *
   * @param temperature sampled temperature in degrees Celsius
   * @param fraction mass fraction of wax in the feed
   * @return boundary measurement
   */
  private static JsonObject waxBoundary(double temperature, double fraction) {
    JsonObject boundary = new JsonObject();
    boundary.addProperty("temperature_C", temperature);
    addFiniteProperty(boundary, "waxWeightFraction", fraction);
    return boundary;
  }

  /**
   * Runs asphaltene stability assessment. Only the screenings that have their input are made.
   *
   * @param input the JSON input with a fluid or oil data at reservoir conditions, SARA fractions, or both
   * @param warnings list to extend with the screening that is left out
   * @param saraBasis validated SARA input basis and mass fractions, or null when omitted
   * @return JSON object with asphaltene stability results and the oil data that is used
   */
  private static JsonObject runAsphalteneStability(JsonObject input, List<String> warnings, JsonObject saraBasis) {
    AsphalteneStabilityAnalyzer analyzer = new AsphalteneStabilityAnalyzer();
    JsonObject data = new JsonObject();
    try {
      addDeBoerScreening(input, analyzer, data, warnings);
    } catch (IllegalArgumentException e) {
      if (!input.has("SARA")) {
        throw new IllegalArgumentException("asphalteneStability needs SARA (saturates, aromatics, resins, asphaltenes) "
            + "or the oil at reservoir conditions. " + e.getMessage(), e);
      }
      warnings.add("De Boer screening is not made. " + e.getMessage());
    }
    if (saraBasis != null) {
      JsonObject sara = saraBasis.getAsJsonObject("massFractions");
      analyzer.setSARAFractions(sara.get("saturates").getAsDouble(), sara.get("aromatics").getAsDouble(),
          sara.get("resins").getAsDouble(), sara.get("asphaltenes").getAsDouble());
      data.addProperty("colloidalInstabilityIndex", analyzer.getColloidalInstabilityIndex());
      data.addProperty("resinToAsphalteneRatio", analyzer.getResinToAsphalteneRatio());
      data.addProperty("saraStability", analyzer.evaluateSARAStability().name());
      data.add("saraBasis", saraBasis);
    } else {
      warnings.add("SARA screening is not made. It needs SARA with saturates, aromatics, resins and asphaltenes");
    }
    return data;
  }

  /**
   * Resolve the documented MCP SARA weight-percent input or the legacy mass-fraction input. Keep the native analyzer's
   * one-percent relative total tolerance, without silently renormalizing an off-total assay.
   *
   * @param value SARA object
   * @return input unit, original total and mass fractions supplied to the analyzer
   */
  private static JsonObject saraBasis(JsonElement value) {
    String guidance = "SARA must contain finite nonnegative saturates, aromatics, resins and asphaltenes "
        + "as mass fractions summing to 1.0 or wt% summing to 100 (1% total tolerance)";
    if (value == null || !value.isJsonObject()) {
      throw new IllegalArgumentException(guidance);
    }
    JsonObject input = value.getAsJsonObject();
    String[] names = {"saturates", "aromatics", "resins", "asphaltenes"};
    double[] values = new double[names.length];
    double sum = 0.0;
    for (int i = 0; i < names.length; i++) {
      JsonElement part = input.get(names[i]);
      if (part == null || !part.isJsonPrimitive() || !part.getAsJsonPrimitive().isNumber()) {
        throw new IllegalArgumentException("SARA." + names[i] + " is missing or not numeric. " + guidance);
      }
      values[i] = part.getAsDouble();
      if (!Double.isFinite(values[i]) || values[i] < 0.0) {
        throw new IllegalArgumentException("SARA." + names[i] + " is invalid. " + guidance);
      }
      sum += values[i];
    }
    double scale;
    if (Math.abs(sum - 1.0) <= 0.01) {
      scale = 1.0;
    } else if (Math.abs(sum / 100.0 - 1.0) <= 0.01) {
      scale = 100.0;
    } else {
      throw new IllegalArgumentException(guidance + "; got total " + sum);
    }
    JsonObject fractions = new JsonObject();
    for (int i = 0; i < names.length; i++) {
      if (values[i] > scale) {
        throw new IllegalArgumentException("SARA." + names[i] + " exceeds the selected mass basis. " + guidance);
      }
      fractions.addProperty(names[i], values[i] / scale);
    }
    JsonObject basis = new JsonObject();
    basis.addProperty("inputUnit", scale == 100.0 ? "wt%" : "massFraction");
    basis.addProperty("inputSum", sum);
    basis.add("massFractions", fractions);
    return basis;
  }

  /**
   * Adds the De Boer screening and the three numbers it is based on.
   *
   * <p>
   * Numbers given by the user are used as they are. The saturation pressure and the density that are not given are
   * calculated from the supplied fluid at the reservoir pressure and temperature.
   * </p>
   *
   * @param input the JSON input
   * @param analyzer analyzer that makes the classification
   * @param data result object to extend
   * @param warnings list to extend with model limitations and a reservoir below the saturation pressure
   * @throws IllegalArgumentException if a number is not given and can not be calculated
   */
  private static void addDeBoerScreening(JsonObject input, AsphalteneStabilityAnalyzer analyzer, JsonObject data,
      List<String> warnings) {
    double reservoirPressure = requirePositive("reservoirPressure_bara", reservoirPressure(input));
    boolean saturationGiven = input.has("saturationPressure_bara");
    boolean densityGiven = input.has("density_kg_m3");
    DeBoerAsphalteneScreening oil = saturationGiven && densityGiven ? null
        : createReservoirOil(input, reservoirPressure, warnings);
    double saturationPressure = requirePositive("saturationPressure_bara",
        saturationGiven ? input.get("saturationPressure_bara").getAsDouble() : oil.calculateSaturationPressure());
    double density = requirePositive("density_kg_m3",
        densityGiven ? input.get("density_kg_m3").getAsDouble() : oil.calculateInSituDensity());

    JsonObject basis = new JsonObject();
    basis.addProperty("reservoirPressure_bara", reservoirPressure);
    basis.addProperty("saturationPressure_bara", saturationPressure);
    basis.addProperty("saturationPressureSource", saturationGiven ? "given" : "calculated from components");
    basis.addProperty("undersaturation_bar", reservoirPressure - saturationPressure);
    basis.addProperty("density_kg_m3", density);
    basis.addProperty("densitySource", densityGiven ? "given" : "calculated from components");
    data.addProperty("deBoerRisk", analyzer.deBoerScreening(reservoirPressure, saturationPressure, density).name());
    data.add("deBoerBasis", basis);
    if (reservoirPressure < saturationPressure) {
      warnings.add("The reservoir pressure is below the saturation pressure. The De Boer method is made for "
          + "undersaturated oil, so deBoerRisk is only an indication");
    }
  }

  /**
   * Creates the screening object that calculates oil properties at reservoir conditions.
   *
   * @param input the JSON input with components and temperature
   * @param reservoirPressure reservoir pressure (bara)
   * @param warnings list to extend with model limitations
   * @return screening object with the supplied fluid
   * @throws IllegalArgumentException if the fluid or the temperature is not given
   */
  private static DeBoerAsphalteneScreening createReservoirOil(JsonObject input, double reservoirPressure,
      List<String> warnings) {
    if (!input.has("components") || input.getAsJsonObject("components").size() == 0) {
      throw new IllegalArgumentException(
          "Give saturationPressure_bara and density_kg_m3, or components and temperature_C to calculate them");
    }
    double temperature = requirePositive("The absolute temperature", suppliedTemperature(input) + 273.15);
    return new DeBoerAsphalteneScreening(createFluidFromInput(input, warnings), reservoirPressure, temperature);
  }

  /**
   * Reads the reservoir pressure. The pressure of the fluid is used when the reservoir pressure is not given.
   *
   * @param input the JSON input
   * @return reservoir pressure (bara)
   * @throws IllegalArgumentException if no pressure is given
   */
  private static double reservoirPressure(JsonObject input) {
    if (input.has("reservoirPressure_bara")) {
      return input.get("reservoirPressure_bara").getAsDouble();
    }
    return suppliedPressure(input);
  }

  /**
   * Refuses a value that is not a positive number.
   *
   * @param name name of the value in the message
   * @param value value to check
   * @return the same value
   * @throws IllegalArgumentException if the value is NaN, infinite, zero or negative
   */
  private static double requirePositive(String name, double value) {
    if (Double.isNaN(value)) {
      throw new IllegalArgumentException(
          name + " could not be calculated for this fluid, which may be a gas. " + "Give it in the input");
    }
    if (Double.isInfinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be a positive number, but is " + value);
    }
    return value;
  }

  /**
   * Flashes the supplied composition at the supplied conditions.
   *
   * @param input the JSON input
   * @param temperatureC temperature in Celsius
   * @param warnings list to extend with model limitations
   * @return flashed fluid with physical properties, or null when no composition is given
   */
  private static SystemInterface flashSuppliedFluid(JsonObject input, double temperatureC, List<String> warnings) {
    if (!input.has("components") || input.getAsJsonObject("components").size() == 0) {
      return null;
    }
    JsonObject molecular = input.deepCopy();
    for (String name : input.getAsJsonObject("components").keySet()) {
      if (name.endsWith("+") || name.endsWith("-")) {
        molecular.getAsJsonObject("components").remove(name);
      }
    }
    SystemInterface fluid = createFluidFromInput(molecular, warnings);
    fluid.setTemperature(temperatureC + 273.15);
    fluid.setPressure(suppliedPressure(input));
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Reads the temperature.
   *
   * @param input the JSON input
   * @return temperature in Celsius
   */
  private static double suppliedTemperature(JsonObject input) {
    if (input.has("temperature_C")) {
      return input.get("temperature_C").getAsDouble();
    }
    if (input.has("temperature")) {
      return parseTemperature(input.get("temperature")) - 273.15;
    }
    throw new IllegalArgumentException("temperature_C is needed");
  }

  /**
   * Reads the pressure.
   *
   * @param input the JSON input
   * @return pressure in bara
   */
  private static double suppliedPressure(JsonObject input) {
    if (input.has("pressure_bara")) {
      return input.get("pressure_bara").getAsDouble();
    }
    if (input.has("pressure")) {
      return parsePressure(input.get("pressure"));
    }
    throw new IllegalArgumentException("pressure_bara is needed");
  }

  /**
   * Runs CO2 corrosion rate prediction. The gas is the gas phase of the supplied fluid. {@code CO2MoleFraction} and
   * {@code H2SMoleFraction} replace its values.
   *
   * @param input the JSON input with operating conditions
   * @param warnings list to extend with assumptions and model warnings
   * @return JSON object with corrosion rate results and the gas composition that is used
   */
  private static JsonObject runCO2Corrosion(JsonObject input, List<String> warnings) {
    if (!input.has("flowVelocity_m_s")) {
      throw new IllegalArgumentException("CO2Corrosion needs flowVelocity_m_s");
    }
    double temperatureC = suppliedTemperature(input);
    neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer analyzer = new neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer();
    analyzer.setTemperatureCelsius(temperatureC);
    analyzer.setPressureBara(suppliedPressure(input));
    analyzer.setFlowVelocity(input.get("flowVelocity_m_s").getAsDouble());
    if (input.has("pipeDiameter_m")) {
      analyzer.setPipeDiameter(input.get("pipeDiameter_m").getAsDouble());
    }
    if (input.has("inhibitorEfficiency")) {
      analyzer.setInhibitorEfficiency(input.get("inhibitorEfficiency").getAsDouble());
    }

    SystemInterface fluid = flashSuppliedFluid(input, temperatureC, warnings);
    PhaseInterface gas = fluid == null ? null : findCorrosiveGas(fluid);
    if (gas == null && !input.has("CO2MoleFraction")) {
      throw new IllegalArgumentException(fluid == null ? "CO2Corrosion needs components or CO2MoleFraction"
          : "The fluid has no gas at these conditions. Give CO2MoleFraction of the gas in equilibrium with the liquid, "
              + "for example at the bubble point pressure");
    }
    double carbonDioxide = moleFraction(gas, "CO2");
    double hydrogenSulfide = moleFraction(gas, "H2S");
    if (input.has("CO2MoleFraction")) {
      carbonDioxide = input.get("CO2MoleFraction").getAsDouble();
      if (gas != null) {
        warnings.add("CO2MoleFraction " + carbonDioxide + " replaces " + moleFraction(gas, "CO2")
            + " of the gas phase of the supplied fluid");
      }
    }
    if (input.has("H2SMoleFraction")) {
      hydrogenSulfide = input.get("H2SMoleFraction").getAsDouble();
    }
    double nitrogen = moleFraction(gas, "nitrogen");
    double vapor = moleFraction(gas, "water");
    double balance = 1.0 - carbonDioxide - hydrogenSulfide - nitrogen - vapor;
    if (carbonDioxide < 0.0 || hydrogenSulfide < 0.0 || balance < -1.0e-6) {
      throw new IllegalArgumentException("The mole fractions of CO2 and H2S must be 0 to 1 and not above 1 together");
    }

    // The phases are in equilibrium, so a small amount of the liquid water is enough and does not change the gas.
    double liquidWater = CORROSION_LIQUID_WATER;
    if (fluid != null && fluid.hasComponent("water") && !fluid.hasPhaseType(PhaseType.AQUEOUS)) {
      liquidWater = 0.0;
      warnings
          .add("The supplied fluid has no liquid water at these conditions. The rate is for a wet surface, and does "
              + "not apply where the pipe is dry");
    } else if (fluid == null || !fluid.hasComponent("water")) {
      warnings.add("No water is given. Liquid water is assumed");
    }
    analyzer.setCO2MoleFractionInGas(carbonDioxide);
    analyzer.setH2SMoleFractionInGas(hydrogenSulfide);
    analyzer.setN2MoleFractionInGas(nitrogen);
    analyzer.setMethaneMoleFractionInGas(Math.max(0.0, balance));
    analyzer.setWaterMoleFractionInGas(vapor + liquidWater);
    if (liquidWater > 0.0 && fluid != null && fluid.hasPhaseType(PhaseType.AQUEOUS)) {
      setAqueousPhase(analyzer, fluid, input.getAsJsonObject("components"), liquidWater);
    }
    analyzer.run();

    JsonObject data = JsonParser.parseString(analyzer.toJson()).getAsJsonObject();
    JsonObject used = new JsonObject();
    used.addProperty("source",
        gas == null ? "CO2MoleFraction with methane as balance"
            : input.has("CO2MoleFraction") ? "CO2MoleFraction and the gas phase of the supplied fluid"
                : "gas phase of the supplied fluid");
    used.addProperty("CO2", carbonDioxide);
    used.addProperty("H2S", hydrogenSulfide);
    used.addProperty("nitrogen", nitrogen);
    used.addProperty("water", vapor);
    used.addProperty("methaneAndOtherComponents", Math.max(0.0, balance));
    data.add("gasComposition", used);
    warnings.addAll(analyzer.getWarnings());
    return data;
  }

  /**
   * Finds the phase that gives the CO2 partial pressure.
   *
   * @param fluid flashed fluid
   * @return the gas, or a dense phase with mostly CO2, or null
   */
  private static PhaseInterface findCorrosiveGas(SystemInterface fluid) {
    if (fluid.hasPhaseType(PhaseType.GAS)) {
      return fluid.getPhase(PhaseType.GAS);
    }
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (moleFraction(fluid.getPhase(i), "CO2") > 0.5) {
        return fluid.getPhase(i);
      }
    }
    return null;
  }

  /**
   * Reads a mole fraction.
   *
   * @param phase phase, can be null
   * @param component component name
   * @return mole fraction, zero when the phase or the component is missing
   */
  private static double moleFraction(PhaseInterface phase, String component) {
    return phase != null && phase.hasComponent(component) ? phase.getComponent(component).getx() : 0.0;
  }

  /**
   * Gives the salt and the glycol of the liquid water to the corrosion model.
   *
   * @param analyzer corrosion model
   * @param fluid flashed fluid with an aqueous phase
   * @param components supplied amounts
   * @param liquidWater amount of liquid water in the model
   */
  private static void setAqueousPhase(neqsim.pvtsimulation.flowassurance.CO2CorrosionAnalyzer analyzer,
      SystemInterface fluid, JsonObject components, double liquidWater) {
    PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
    double scale = liquidWater / aqueous.getComponent("water").getNumberOfMolesInPhase();
    if (components.has("Na+")) {
      analyzer.setSodiumMoleFraction(components.get("Na+").getAsDouble() * scale);
    }
    if (components.has("Cl-")) {
      analyzer.setChlorideMoleFraction(components.get("Cl-").getAsDouble() * scale);
    }
    double glycol = 0.0;
    for (String name : new String[] {"MEG", "DEG", "TEG"}) {
      if (aqueous.hasComponent(name)) {
        glycol += aqueous.getComponent(name).getx() * aqueous.getComponent(name).getMolarMass();
      }
    }
    analyzer.setGlycolFraction(glycol / aqueous.getMolarMass());
  }

  /**
   * Runs scale prediction calculation.
   *
   * @param input the JSON input with water chemistry
   * @param warnings warnings collected during the flow-assurance calculation
   * @return JSON object with scale saturation indices
   */
  private static JsonObject runScalePrediction(JsonObject input, List<String> warnings) {
    neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator calc = new neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator();
    if (input.has("temperature_C")) {
      calc.setTemperatureCelsius(input.get("temperature_C").getAsDouble());
    }
    if (input.has("pressure_bara")) {
      calc.setPressureBara(input.get("pressure_bara").getAsDouble());
    }
    if (input.has("calcium_mgL")) {
      calc.setCalciumConcentration(input.get("calcium_mgL").getAsDouble());
    }
    if (input.has("barium_mgL")) {
      calc.setBariumConcentration(input.get("barium_mgL").getAsDouble());
    }
    if (input.has("strontium_mgL")) {
      calc.setStrontiumConcentration(input.get("strontium_mgL").getAsDouble());
    }
    if (input.has("iron_mgL")) {
      calc.setIronConcentration(input.get("iron_mgL").getAsDouble());
    }
    if (input.has("magnesium_mgL")) {
      calc.setMagnesiumConcentration(input.get("magnesium_mgL").getAsDouble());
    }
    if (input.has("sodium_mgL")) {
      calc.setSodiumConcentration(input.get("sodium_mgL").getAsDouble());
    }
    if (input.has("bicarbonate_mgL")) {
      calc.setBicarbonateConcentration(input.get("bicarbonate_mgL").getAsDouble());
    }
    if (input.has("sulphate_mgL")) {
      calc.setSulphateConcentration(input.get("sulphate_mgL").getAsDouble());
    }
    if (input.has("TDS_mgL")) {
      calc.setTotalDissolvedSolids(input.get("TDS_mgL").getAsDouble());
    }
    if (input.has("CO2PartialPressure_bara")) {
      calc.setCO2PartialPressure(input.get("CO2PartialPressure_bara").getAsDouble());
    }
    if (input.has("pH")) {
      calc.setPH(input.get("pH").getAsDouble());
    }
    calc.calculate();
    warnings.addAll(calc.getActivityWarnings());
    return JsonParser.parseString(calc.toJson()).getAsJsonObject();
  }

  /**
   * Runs erosion prediction calculation.
   *
   * @param input the JSON input with flow conditions
   * @param warnings list to extend with assumptions
   * @return JSON object with erosion results
   */
  private static JsonObject runErosion(JsonObject input, List<String> warnings) {
    if (!input.has("mixtureVelocity_m_s")) {
      throw new IllegalArgumentException("erosion needs mixtureVelocity_m_s");
    }
    neqsim.pvtsimulation.flowassurance.ErosionPredictionCalculator calc = new neqsim.pvtsimulation.flowassurance.ErosionPredictionCalculator();
    String densitySource = "mixtureDensity_kg_m3";
    if (input.has("mixtureDensity_kg_m3")) {
      calc.setMixtureDensity(input.get("mixtureDensity_kg_m3").getAsDouble());
    } else {
      SystemInterface fluid = flashSuppliedFluid(input, suppliedTemperature(input), warnings);
      if (fluid == null) {
        throw new IllegalArgumentException("erosion needs components or mixtureDensity_kg_m3");
      }
      calc.setMixtureDensity(fluid.getDensity("kg/m3"));
      calc.setMixtureViscosity(fluid.getViscosity("kg/msec"));
      densitySource = "supplied fluid, same velocity in all phases";
    }
    if (!input.has("sandRate_kg_day")) {
      warnings.add("sandRate_kg_day is not given, so sand erosion is not calculated");
    } else {
      for (String[] field : new String[][] {{"pipeDiameter_m", "0.1524 m"}, {"geometry", "elbow"}}) {
        if (!input.has(field[0])) {
          warnings.add(field[0] + " is not given, " + field[1] + " is assumed");
        }
      }
    }
    if (!input.has("wallThickness_mm")) {
      warnings.add("wallThickness_mm is not given, 10 mm is assumed");
    }
    if (input.has("gasDensity_kg_m3")) {
      calc.setGasDensity(input.get("gasDensity_kg_m3").getAsDouble());
    }
    if (input.has("liquidDensity_kg_m3")) {
      calc.setLiquidDensity(input.get("liquidDensity_kg_m3").getAsDouble());
    }
    if (input.has("mixtureVelocity_m_s")) {
      calc.setMixtureVelocity(input.get("mixtureVelocity_m_s").getAsDouble());
    }
    if (input.has("pipeDiameter_m")) {
      calc.setPipeDiameter(input.get("pipeDiameter_m").getAsDouble());
    }
    if (input.has("wallThickness_mm")) {
      calc.setWallThickness(input.get("wallThickness_mm").getAsDouble());
    }
    if (input.has("sandRate_kg_day")) {
      calc.setSandRate(input.get("sandRate_kg_day").getAsDouble());
    }
    if (input.has("geometry")) {
      calc.setGeometry(input.get("geometry").getAsString());
    }
    calc.calculate();
    JsonObject data = JsonParser.parseString(calc.toJson()).getAsJsonObject();
    data.addProperty("mixtureDensitySource", densitySource);
    return data;
  }

  /**
   * Normalizes the existing top-level cooldown contract and the optional thermal-only analysisConfig object. Unknown or
   * duplicate fields are rejected before any flash rather than silently replaced by defaults.
   *
   * @param input the supplied request
   * @return canonical flat input using metres and W/(m2 K)
   */
  private static JsonObject normalizeCooldownInput(JsonObject input) {
    JsonObject normalized = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : input.entrySet()) {
      String field = entry.getKey();
      if (COOLDOWN_FLUID_FIELDS.contains(field)) {
        normalized.add(field, entry.getValue());
      } else if (!"analysisConfig".equals(field)) {
        addCooldownField(normalized, field, entry.getValue());
      }
    }
    if (input.has("analysisConfig")) {
      if (!input.get("analysisConfig").isJsonObject()) {
        throw new IllegalArgumentException("pipelineCooldown analysisConfig must be a thermal-parameter object");
      }
      for (Map.Entry<String, JsonElement> entry : input.getAsJsonObject("analysisConfig").entrySet()) {
        addCooldownField(normalized, entry.getKey(), entry.getValue());
      }
    }
    if (normalized.has("insulationConductivity_W_mK")
        && (normalized.has("overallUValue_W_m2K") || !normalized.has("insulationThickness_m"))) {
      throw new IllegalArgumentException(
          "insulationConductivity_W_mK requires insulationThickness_m and no explicit overallUValue_W_m2K");
    }
    return normalized;
  }

  /**
   * Validates and inserts one thermal input, converting the documented output-unit aliases.
   *
   * @param normalized destination using canonical names
   * @param field supplied field name
   * @param value supplied JSON number
   */
  private static void addCooldownField(JsonObject normalized, String field, JsonElement value) {
    if (!COOLDOWN_FIELDS.contains(field)) {
      throw new IllegalArgumentException("Unknown pipelineCooldown field '" + field
          + "'. Supply thermal parameters at the top level or in analysisConfig (not pipe or cooldown)");
    }
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(field + " must be a finite number");
    }
    String canonical = field;
    double number = value.getAsDouble();
    if ("overallUValue_Wm2K".equals(field)) {
      canonical = "overallUValue_W_m2K";
    } else if ("wallThickness_mm".equals(field) || "insulationThickness_mm".equals(field)) {
      canonical = field.replace("_mm", "_m");
      number *= 0.001;
    }
    if (normalized.has(canonical)) {
      throw new IllegalArgumentException("Duplicate pipelineCooldown field '" + canonical + "' (including aliases)");
    }
    if (canonical.endsWith("Temperature_C")) {
      if (number <= -273.15) {
        throw new IllegalArgumentException(field + " must be above absolute zero");
      }
    } else if ("insulationThickness_m".equals(canonical)) {
      if (number < 0.0) {
        throw new IllegalArgumentException(field + " must be nonnegative");
      }
    } else if (number <= 0.0) {
      throw new IllegalArgumentException(field + " must be positive");
    }
    if ("totalTimeHours".equals(canonical) && number > COOLDOWN_MAX_HOURS) {
      throw new IllegalArgumentException(field + " must not exceed " + COOLDOWN_MAX_HOURS);
    }
    normalized.addProperty(canonical, number);
  }

  /**
   * Runs pipeline cooldown calculation.
   *
   * @param input the JSON input with pipeline thermal parameters
   * @param warnings list to extend with assumptions
   * @return JSON object with cooldown results
   */
  private static JsonObject runPipelineCooldown(JsonObject input, List<String> warnings) {
    double startTemperatureC = input.has("initialFluidTemperature_C")
        ? input.get("initialFluidTemperature_C").getAsDouble()
        : suppliedTemperature(input);
    if (!Double.isFinite(startTemperatureC) || startTemperatureC <= -273.15) {
      throw new IllegalArgumentException("Initial fluid temperature must be finite and above absolute zero");
    }
    neqsim.pvtsimulation.flowassurance.PipelineCooldownCalculator calc = new neqsim.pvtsimulation.flowassurance.PipelineCooldownCalculator();
    if (input.has("internalDiameter_m")) {
      calc.setInternalDiameter(input.get("internalDiameter_m").getAsDouble());
    }
    if (input.has("wallThickness_m")) {
      calc.setWallThickness(input.get("wallThickness_m").getAsDouble());
    }
    if (input.has("insulationThickness_m")) {
      calc.setInsulationThickness(input.get("insulationThickness_m").getAsDouble());
    }
    if (input.has("insulationConductivity_W_mK")) {
      calc.setInsulationConductivity(input.get("insulationConductivity_W_mK").getAsDouble());
    }
    if (input.has("overallUValue_W_m2K")) {
      calc.setOverallUValue(input.get("overallUValue_W_m2K").getAsDouble());
    } else if (input.has("insulationThickness_m")) {
      calc.useLayerCalculation();
      if (!input.has("insulationConductivity_W_mK")) {
        warnings.add("insulationConductivity_W_mK is not given, 0.17 W/mK is assumed");
      }
    } else {
      warnings.add("overallUValue_W_m2K and insulationThickness_m are not given, 3 W/m2K is assumed");
    }
    calc.setInitialFluidTemperature(startTemperatureC + 273.15);
    if (input.has("ambientTemperature_C")) {
      calc.setAmbientTemperature(input.get("ambientTemperature_C").getAsDouble() + 273.15);
    }
    SystemInterface fluid = null;
    if (!input.has("fluidDensity_kg_m3") || !input.has("fluidSpecificHeat_J_kgK")) {
      fluid = flashSuppliedFluid(input, startTemperatureC, warnings);
      if (fluid == null) {
        throw new IllegalArgumentException(
            "pipelineCooldown needs components with pressure_bara, or fluidDensity_kg_m3 and fluidSpecificHeat_J_kgK");
      }
    }
    double density = input.has("fluidDensity_kg_m3") ? input.get("fluidDensity_kg_m3").getAsDouble()
        : fluid.getDensity("kg/m3");
    double specificHeat = input.has("fluidSpecificHeat_J_kgK") ? input.get("fluidSpecificHeat_J_kgK").getAsDouble()
        : fluid.getCp("J/kgK");
    if (!Double.isFinite(density) || density <= 0.0 || !Double.isFinite(specificHeat) || specificHeat <= 0.0) {
      throw new IllegalArgumentException("pipelineCooldown needs finite positive fluid density and specific heat");
    }
    calc.setFluidDensity(density);
    calc.setFluidSpecificHeat(specificHeat);
    if (input.has("totalTimeHours")) {
      calc.setTotalTimeHours(input.get("totalTimeHours").getAsDouble());
    }
    double tau = calc.getTimeConstantHours();
    if (!Double.isFinite(tau) || tau < 5.0 / 60.0) {
      throw new IllegalArgumentException("pipelineCooldown time constant is below the five-minute screening step "
          + "or not finite; use a resolved transient thermal model for this geometry");
    }
    calc.calculate();
    JsonObject data = JsonParser.parseString(calc.toJson()).getAsJsonObject();
    JsonObject used = new JsonObject();
    used.addProperty("source", fluid == null ? "input" : "supplied fluid at the start temperature");
    used.addProperty("density_kg_m3", density);
    used.addProperty("specificHeat_J_kgK", specificHeat);
    data.add("fluidProperties", used);
    if (input.has("targetTemperature_C")) {
      double hours = calc.getTimeToReachTemperature(input.get("targetTemperature_C").getAsDouble() + 273.15);
      if (hours < 0.0) {
        warnings.add("targetTemperature_C is not reached within the calculated time");
      } else {
        data.addProperty("timeToTargetTemperature_hours", hours);
      }
    }
    return data;
  }

  /**
   * Runs emulsion viscosity calculation.
   *
   * <p>
   * {@code emulsionModel} selects the viscosity equation. {@code model} is the thermodynamic model in this tool. It is
   * read as the viscosity equation only when it has the name of one, as in earlier versions.
   * </p>
   *
   * <p>
   * {@code inputs} in the reply has the request names and only values that the result depends on. What the request
   * gives without effect, such as the pressure, is repeated in {@code unusedInputs}.
   * </p>
   *
   * @param input the JSON input with emulsion parameters
   * @return JSON object with emulsion viscosity results
   */
  private static JsonObject runEmulsionViscosity(JsonObject input) {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    if (input.has("oilViscosity_cP")) {
      calc.setOilViscosity(input.get("oilViscosity_cP").getAsDouble());
    }
    if (input.has("waterViscosity_cP")) {
      calc.setWaterViscosity(input.get("waterViscosity_cP").getAsDouble());
    }
    if (input.has("waterCut")) {
      calc.setWaterCut(input.get("waterCut").getAsDouble());
    }
    if (input.has("inversionWaterCut")) {
      calc.setMeasuredInversionWaterCut(input.get("inversionWaterCut").getAsDouble());
    }
    boolean modelIsViscosityEquation = false;
    if (input.has("emulsionModel")) {
      calc.setModel(input.get("emulsionModel").getAsString());
    } else if (input.has("model") && EmulsionViscosityCalculator.getModels()
        .contains(input.get("model").getAsString().toLowerCase(Locale.ROOT))) {
      calc.setModel(input.get("model").getAsString());
      modelIsViscosityEquation = true;
    }
    calc.calculate();
    JsonObject data = emulsionBasis(calc, input, modelIsViscosityEquation);
    data.add("results", JsonParser.parseString(calc.toJson()).getAsJsonObject().get("results"));
    JsonArray curve = new JsonArray();
    for (double[] point : calc.calculateViscosityCurve(0.0, 1.0, 21)) {
      JsonObject row = new JsonObject();
      row.addProperty("waterCut", point[0]);
      row.addProperty("viscosity_cP", Double.isNaN(point[1]) ? null : point[1]);
      curve.add(row);
    }
    data.add("viscosityCurve", curve);
    JsonArray notes = new JsonArray();
    notes.add("The temperature, the pressure, the densities and the fluid composition are not used. Give the oil and "
        + "water viscosity at the operating temperature and pressure.");
    notes.add(
        "The viscosity is highest just below the inversion water cut. A measured value (inversionWaterCut) is better "
            + "than the correlation, because crude oils often invert at a higher water cut.");
    data.add("notes", notes);
    return data;
  }

  /**
   * Describes what an emulsion viscosity was calculated from. The names are those of the request, so a reader can
   * compare the two. The fixed settings of the equations stand apart, because a request can not change them.
   *
   * @param calc calculator with the values that were used
   * @param input the JSON input
   * @param modelIsViscosityEquation true when {@code model} selected the viscosity equation
   * @return object with {@code inputs}, {@code modelSettings} and, when the request has such fields,
   * {@code unusedInputs}
   */
  private static JsonObject emulsionBasis(EmulsionViscosityCalculator calc, JsonObject input,
      boolean modelIsViscosityEquation) {
    JsonObject inputs = new JsonObject();
    inputs.addProperty("oilViscosity_cP", calc.getOilViscosity());
    inputs.addProperty("waterViscosity_cP", calc.getWaterViscosity());
    inputs.addProperty("waterCut", calc.getWaterCut());
    if (input.has("inversionWaterCut")) {
      inputs.add("inversionWaterCut", input.get("inversionWaterCut"));
    }
    inputs.addProperty("emulsionModel", calc.getModel());

    JsonObject settings = new JsonObject();
    settings.addProperty("tightnessFactor", calc.getTightnessFactor());
    settings.addProperty("maxPackingFraction", calc.getMaxPackingFraction());

    // Every analysis accepts the fluid and its state, so the input check does not report them here.
    JsonObject unused = new JsonObject();
    for (String field : FLUID_FIELDS) {
      boolean used = "model".equals(field) && modelIsViscosityEquation;
      if (input.has(field) && !used) {
        unused.add(field, input.get(field).deepCopy());
      }
    }

    JsonObject basis = new JsonObject();
    basis.add("inputs", inputs);
    basis.add("modelSettings", settings);
    if (unused.size() > 0) {
      basis.add("unusedInputs", unused);
    }
    return basis;
  }

  /**
   * Runs demulsifier dose optimization and monthly OIW warning calculation.
   *
   * @param input the JSON input with dose-response, lag, analyzer, and monthly budget data
   * @return JSON object with dose recommendation and optimizer state
   */
  private static JsonObject runDemulsifierDoseOptimization(JsonObject input) {
    OilInWaterDoseOptimizer optimizer = new OilInWaterDoseOptimizer();
    configureDoseResponseModel(optimizer.getDoseResponseModel(), input);
    configureLagModel(optimizer.getChemicalLagModel(), input);
    configureAnalyzerModel(optimizer.getAnalyzerDriftModel(), input);
    configureMonthlyMonitor(optimizer.getMonthlyMonitor(), input);

    if (input.has("minimumDosePpm") || input.has("maximumDosePpm") || input.has("doseStepPpm")) {
      optimizer.setDoseRange(getDouble(input, "minimumDosePpm", 0.0), getDouble(input, "maximumDosePpm", 120.0),
          getDouble(input, "doseStepPpm", 1.0));
    }
    optimizer.setSafetyMarginMgL(getDouble(input, "safetyMarginMgL", 3.0));
    optimizer.setOptimizationHorizonHours(getDouble(input, "optimizationHorizonHours", 1.0));
    optimizer.setAnalyzerConfidenceMultiplier(getDouble(input, "analyzerConfidenceMultiplier", 0.0));

    double untreatedOilInWaterMgL = getDouble(input, "untreatedOIW_mgL", 100.0);
    double waterRateM3h = getDouble(input, "waterRate_m3_h", 100.0);
    double daysSinceCalibration = getDouble(input, "daysSinceAnalyzerCalibration", 0.0);
    int dayOfMonth = input.has("dayOfMonth") ? input.get("dayOfMonth").getAsInt() : 1;
    optimizer.recommendDose(untreatedOilInWaterMgL, waterRateM3h, daysSinceCalibration, dayOfMonth);
    return JsonParser.parseString(optimizer.toJson()).getAsJsonObject();
  }

  /**
   * Configures a dose-response model from JSON.
   *
   * @param model dose-response model to configure
   * @param input JSON input
   */
  private static void configureDoseResponseModel(DemulsifierDoseResponseModel model, JsonObject input) {
    if (input.has("maxRemovalFraction")) {
      model.setMaxRemovalFraction(input.get("maxRemovalFraction").getAsDouble());
    }
    if (input.has("halfEffectDosePpm")) {
      model.setHalfEffectDosePpm(input.get("halfEffectDosePpm").getAsDouble());
    }
    if (input.has("hillCoefficient")) {
      model.setHillCoefficient(input.get("hillCoefficient").getAsDouble());
    }
    if (input.has("optimumDosePpm")) {
      model.setOptimumDosePpm(input.get("optimumDosePpm").getAsDouble());
    }
    if (input.has("overdoseSensitivity")) {
      model.setOverdoseSensitivity(input.get("overdoseSensitivity").getAsDouble());
    }
    if (input.has("minimumOIW_mgL")) {
      model.setMinimumOilInWaterMgL(input.get("minimumOIW_mgL").getAsDouble());
    }
  }

  /**
   * Configures a chemical lag model from JSON.
   *
   * @param model chemical lag model to configure
   * @param input JSON input
   */
  private static void configureLagModel(ChemicalDoseLagModel model, JsonObject input) {
    if (input.has("holdUpVolume_m3")) {
      model.setHoldUpVolumeM3(input.get("holdUpVolume_m3").getAsDouble());
    }
    if (input.has("waterDensity_kg_m3")) {
      model.setWaterDensityKgm3(input.get("waterDensity_kg_m3").getAsDouble());
    }
    if (input.has("decayHalfLife_h")) {
      model.setDecayHalfLifeHours(input.get("decayHalfLife_h").getAsDouble());
    }
    if (input.has("currentEffectiveDosePpm")) {
      model.resetToSteadyState(input.get("currentEffectiveDosePpm").getAsDouble(),
          getDouble(input, "waterRate_m3_h", 100.0));
    }
  }

  /**
   * Configures an analyzer drift model from JSON.
   *
   * @param model analyzer model to configure
   * @param input JSON input
   */
  private static void configureAnalyzerModel(OilInWaterAnalyzerDriftModel model, JsonObject input) {
    if (input.has("analyzerZeroOffset_mgL")) {
      model.setZeroOffsetMgL(input.get("analyzerZeroOffset_mgL").getAsDouble());
    }
    if (input.has("analyzerSpanFactor")) {
      model.setSpanFactor(input.get("analyzerSpanFactor").getAsDouble());
    }
    if (input.has("zeroDrift_mgL_per_day")) {
      model.setZeroDriftMgLPerDay(input.get("zeroDrift_mgL_per_day").getAsDouble());
    }
    if (input.has("spanDrift_fraction_per_day")) {
      model.setSpanDriftFractionPerDay(input.get("spanDrift_fraction_per_day").getAsDouble());
    }
    if (input.has("analyzerNoiseStd_mgL")) {
      model.setNoiseStandardDeviationMgL(input.get("analyzerNoiseStd_mgL").getAsDouble());
    }
  }

  /**
   * Configures a monthly monitor from JSON.
   *
   * @param monitor monthly compliance monitor to configure
   * @param input JSON input
   */
  private static void configureMonthlyMonitor(OilInWaterMonthlyComplianceMonitor monitor, JsonObject input) {
    if (input.has("monthlyLimit_mgL")) {
      monitor.setMonthlyLimitMgL(input.get("monthlyLimit_mgL").getAsDouble());
    }
    if (input.has("daysInMonth")) {
      monitor.setDaysInMonth(input.get("daysInMonth").getAsInt());
    }
    if (input.has("projectedDailyWater_m3")) {
      monitor.setProjectedDailyWaterVolumeM3(input.get("projectedDailyWater_m3").getAsDouble());
    }
    if (input.has("monthlySamples")) {
      JsonArray samples = input.getAsJsonArray("monthlySamples");
      for (int index = 0; index < samples.size(); index++) {
        JsonObject sample = samples.get(index).getAsJsonObject();
        monitor.addSample(getDouble(sample, "oiw_mgL", 0.0), getDouble(sample, "waterVolume_m3", 0.0));
      }
    }
  }

  /**
   * Reads a double JSON field with a default.
   *
   * @param input JSON object
   * @param fieldName field name
   * @param defaultValue default value returned if the field is absent
   * @return field value or default
   */
  private static double getDouble(JsonObject input, String fieldName, double defaultValue) {
    return input.has(fieldName) ? input.get(fieldName).getAsDouble() : defaultValue;
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Utility methods
  // ═══════════════════════════════════════════════════════════════════════════

  /**
   * Creates a fluid system from the JSON input.
   *
   * @param input the JSON object containing components, model, temperature, pressure
   * @param warnings list to extend with model limitations
   * @return the configured fluid system
   */
  private static SystemInterface createFluidFromInput(JsonObject input, List<String> warnings) {
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase(java.util.Locale.ROOT) : "SRK";
    double tempK = 288.15;
    if (input.has("temperature")) {
      tempK = parseTemperature(input.get("temperature"));
    }
    double pBara = 50.0;
    if (input.has("pressure")) {
      pBara = parsePressure(input.get("pressure"));
    }
    boolean hydrateMap = input.has("analysis") && "hydrateRiskMap".equals(input.get("analysis").getAsString());
    if (hydrateMap && "ECPA".equals(model)) {
      Map<String, Double> feed = new LinkedHashMap<>();
      if (input.has("components")) {
        for (Map.Entry<String, JsonElement> entry : input.getAsJsonObject("components").entrySet()) {
          feed.put(entry.getKey(), entry.getValue().getAsDouble());
        }
      }
      return ElectrolyteFlash.create(tempK, pBara, "hydrateTP", FluidDefaults.resolveMixingRule(input, model), feed);
    }
    SystemInterface fluid = createFluid(model, tempK, pBara);
    if (input.has("components")) {
      JsonObject comps = input.getAsJsonObject("components");
      for (Map.Entry<String, JsonElement> entry : comps.entrySet()) {
        double amount = entry.getValue().getAsDouble();
        if (hydrateMap && (!Double.isFinite(amount) || amount < 0.0)) {
          throw new IllegalArgumentException("hydrateRiskMap requires finite, nonnegative component amounts.");
        }
        fluid.addComponent(entry.getKey(), amount);
      }
    }
    if (hydrateMap && (!Double.isFinite(fluid.getTotalNumberOfMoles()) || fluid.getTotalNumberOfMoles() <= 0.0)) {
      throw new IllegalArgumentException("hydrateRiskMap requires a finite, positive total number of moles.");
    }
    for (String warning : FlashRunner.modelWarnings(fluid)) {
      if (!warnings.contains(warning)) {
        warnings.add(warning);
      }
    }
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Creates a fluid system for the given EOS model.
   *
   * @param model EOS model name
   * @param tempK temperature in Kelvin
   * @param pBara pressure in bara
   * @return the fluid system
   */
  private static SystemInterface createFluid(String model, double tempK, double pBara) {
    switch (model) {
    case "PR":
      return new SystemPrEos(tempK, pBara);
    case "CPA":
      return new SystemSrkCPAstatoil(tempK, pBara);
    case "GERG2008":
      return new SystemGERG2008Eos(tempK, pBara);
    case "PCSAFT":
      return new SystemPCSAFT(tempK, pBara);
    case "UMRPRU":
      return new SystemUMRPRUMCEos(tempK, pBara);
    case "SRK":
      return new SystemSrkEos(tempK, pBara);
    default:
      throw new IllegalArgumentException("Unsupported model '" + model
          + "'. Use SRK, PR, CPA, GERG2008, PCSAFT or UMRPRU, or ECPA for hydrateRiskMap.");
    }
  }

  /**
   * Parses a temperature specification from JSON.
   *
   * @param element the JSON element
   * @return temperature in Kelvin
   */
  private static double parseTemperature(JsonElement element) {
    // Use the same condition conversions as runFlash and runPipeline.
    double temperatureK = FlashRunner.parseTemperature(element);
    if (!Double.isFinite(temperatureK)) {
      throw new IllegalArgumentException(
          "Invalid temperature value or unit in " + element + ". Use a finite value in K, C, F or R");
    }
    return temperatureK;
  }

  /**
   * Parses a pressure specification from JSON.
   *
   * @param element the JSON element
   * @return pressure in bara
   */
  private static double parsePressure(JsonElement element) {
    // psi and psia both denote absolute pressure, converted to bara by the shared parser.
    double pressureBara = FlashRunner.parsePressure(element);
    if (!Double.isFinite(pressureBara)) {
      throw new IllegalArgumentException("Invalid pressure value or unit in " + element
          + ". Use a finite value in bara, barg, Pa, kPa, MPa, psi, psia or atm");
    }
    return pressureBara;
  }

  /**
   * Converts a double array to a JSON array.
   *
   * @param arr the double array
   * @return the JSON array
   */
  private static JsonArray toJsonArray(double[] arr) {
    JsonArray ja = new JsonArray();
    if (arr != null) {
      for (double v : arr) {
        ja.add(Double.isFinite(v) ? new com.google.gson.JsonPrimitive(v) : JsonNull.INSTANCE);
      }
    }
    return ja;
  }

  /**
   * Detects analyses whose headline result is unavailable (NaN, UNKNOWN) so the tool fails loudly.
   *
   * @param analysis analysis name
   * @param data analysis data block
   * @return reasons the result is unusable; empty when the headline result is valid
   */
  private static List<String> collectUnresolvedResults(String analysis, JsonObject data) {
    List<String> reasons = new java.util.ArrayList<String>();
    if ("hydrateRiskMap".equals(analysis)) {
      boolean allUnknown = data.has("unknownPointCount") && data.has("totalPoints")
          && data.get("unknownPointCount").getAsInt() >= data.get("totalPoints").getAsInt();
      if (allUnknown) {
        if (data.has("failureReasons")) {
          for (JsonElement reason : data.getAsJsonArray("failureReasons")) {
            reasons.add(reason.getAsString());
          }
        } else {
          reasons.add("no hydrate temperature could be computed at any profile point");
        }
      }
    } else if ("waxAppearance".equals(analysis)) {
      if (isNaN(data, "waxAppearanceTemperature_C") && data.has("waxOnsetStatus")) {
        String status = data.get("waxOnsetStatus").getAsString();
        if ("NO_WAX_FORMERS".equals(status) || "FLASH_FAILED".equals(status)) {
          reasons.add(data.get("waxOnsetMessage").getAsString());
        }
      }
    } else if ("emulsionViscosity".equals(analysis)) {
      JsonObject results = data.getAsJsonObject("results");
      if (!results.get("valid").getAsBoolean()) {
        reasons.add(results.get("invalidReason").getAsString());
      }
    }
    return reasons;
  }

  /**
   * Checks whether a numeric JSON field is missing, NaN or serialized as the string "NaN".
   *
   * @param data JSON object
   * @param field field name
   * @return true when the field is absent or not a finite number
   */
  private static boolean isNaN(JsonObject data, String field) {
    if (!data.has(field) || data.get(field).isJsonNull()) {
      return true;
    }
    try {
      return !Double.isFinite(data.get(field).getAsDouble());
    } catch (RuntimeException e) {
      return true;
    }
  }

  /**
   * Creates a standard error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    return errorJson(code, message, remediation, null);
  }

  /**
   * Creates a standard error JSON string, optionally carrying the partial data that led to the error.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @param partialData partial analysis data to include for diagnosis, or null
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation, JsonObject partialData) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    if (partialData != null) {
      error.add("partialData", partialData);
    }
    return GSON.toJson(error);
  }

  /**
   * Searches on added inhibitor mass per unit of feed water. The partition is evaluated at operating conditions.
   *
   * @param input wet feed at one minimum-temperature station
   * @param warnings list to extend with model limitations
   * @return bounded dose and phase partition
   * @throws DoseLimitException if the largest allowed dose does not give the required margin
   */
  private static JsonObject hydrateDose(JsonObject input, List<String> warnings) {
    String inhibitor = doseString(input, "inhibitor");
    if (!Arrays.asList("MEG", "methanol", "ethanol").contains(inhibitor))
      throw new IllegalArgumentException("inhibitor must be MEG, methanol or ethanol");
    if (!"freeWater".equals(doseString(input, "waterBasis")))
      throw new IllegalArgumentException("Supply explicit feed water and waterBasis=freeWater");
    double pressure = doseNumber(input, "pressure_bara");
    if (pressure <= 0)
      throw new IllegalArgumentException("pressure_bara must be positive");
    double temperature = doseNumber(input, "temperature_C");
    if (temperature <= -273.15)
      throw new IllegalArgumentException("temperature_C must be above -273.15");
    double margin = doseNumber(input, "requiredMargin_C");
    double target = temperature - margin;
    if (margin < 0 || target <= -273.15)
      throw new IllegalArgumentException("requiredMargin_C must be nonnegative and leave a target above -273.15 C");
    double flow = doseNumber(input, "waterKgPerHour");
    if (flow <= 0)
      throw new IllegalArgumentException("waterKgPerHour must be positive");
    double totalCap = doseNumber(input, "maxKgPerKgWater");
    if (totalCap <= 0 || totalCap > MAX_TOTAL_DOSE)
      throw new IllegalArgumentException(
          "maxKgPerKgWater must be greater than 0 and at most 2 kg per kg total feed water");
    if (!Double.isFinite(totalCap * flow))
      throw new IllegalArgumentException("waterKgPerHour and maxKgPerKgWater produce an unrepresentable mass rate");
    JsonObject config = input.deepCopy();
    if (!config.has("model"))
      config.addProperty("model", "CPA");
    JsonElement components = config.get("components");
    if (components == null || !components.isJsonObject())
      throw new IllegalArgumentException("components must contain the wet feed mole amounts");
    for (String component : components.getAsJsonObject().keySet()) {
      if (doseNumber(components.getAsJsonObject(), component) < 0)
        throw new IllegalArgumentException("components must contain nonnegative mole amounts: " + component);
    }
    SystemInterface feed = createFluidFromInput(config, warnings);
    if (!"CPA".equalsIgnoreCase(config.get("model").getAsString()) || feed.getMixingRule().getValue() != 10
        || !feed.hasComponent("water"))
      throw new IllegalArgumentException("Use wet CPA feed with mixing rule 10");
    for (String other : Arrays.asList("MEG", "methanol", "ethanol")) {
      if (!other.equals(inhibitor) && feed.hasComponent(other) && feed.getComponent(other).getNumberOfmoles() > 0)
        throw new IllegalArgumentException("hydrateDose supports only one inhibitor; feed also contains " + other);
    }
    double waterMass = feed.getComponent("water").getNumberOfmoles() * feed.getComponent("water").getMolarMass();
    if (!(waterMass > 0 && Double.isFinite(waterMass)))
      throw new IllegalArgumentException("Positive finite water inventory required");
    double initial = feed.hasComponent(inhibitor)
        ? feed.getComponent(inhibitor).getNumberOfmoles() * feed.getComponent(inhibitor).getMolarMass() / waterMass
        : 0;
    if (!(initial >= 0 && initial <= totalCap))
      throw new IllegalArgumentException("Initial inhibitor exceeds maxKgPerKgWater total dose bound");
    double lower = 0;
    double upper = totalCap - initial;
    double zero = hydrateAt(feed, pressure, temperature);
    double achieved = zero;
    if (zero <= target)
      upper = 0;
    else {
      achieved = hydrateAt(dosed(feed, inhibitor, upper * waterMass), pressure, temperature);
      if (achieved > target)
        throw doseLimitTooLow(inhibitor, temperature, margin, zero, achieved, initial, totalCap);
      for (int step = 0; step < 16; step++) {
        double mid = (lower + upper) * 0.5;
        double t = hydrateAt(dosed(feed, inhibitor, mid * waterMass), pressure, temperature);
        if (t <= target) {
          upper = mid;
          achieved = t;
        } else
          lower = mid;
      }
    }
    SystemInterface finalFluid = upper == 0 ? feed.clone() : dosed(feed, inhibitor, upper * waterMass);
    finalFluid.setTemperature(temperature + 273.15);
    finalFluid.setPressure(pressure);
    new ThermodynamicOperations(finalFluid).TPflash();
    if (!finalFluid.hasPhaseType("aqueous"))
      throw new IllegalArgumentException("No aqueous phase at operating point");
    neqsim.thermo.phase.PhaseInterface aqueous = finalFluid.getPhase("aqueous");
    double total = initial + upper;
    double wt = total == 0 ? 0 : aqueous.getWtFrac(inhibitor);
    double retained = total == 0 ? 0
        : aqueous.getComponent(inhibitor).getNumberOfMolesInPhase() * aqueous.getComponent(inhibitor).getMolarMass()
            / waterMass;
    if (!(wt >= 0 && wt <= 1 && retained >= 0 && retained <= total + 1e-7))
      throw new IllegalStateException("Unresolved inhibitor partition");
    JsonObject result = new JsonObject();
    result.addProperty("inhibitor", inhibitor);
    result.addProperty("basis",
        "Pure inhibitor per total feed water, CPA rule 10. Free water required. Dose and injection are additional; "
            + "partition and cap are total inhibitor (initial plus added). Screening only, no measured validation or ice check.");
    result.addProperty("initialHydrateTemperature_C", zero);
    if (initial == 0)
      result.addProperty("uninhibited_C", zero);
    result.addProperty("inhibited_C", achieved);
    result.addProperty("margin_C", temperature - achieved);
    result.addProperty("kgPerKgWater", upper);
    result.addProperty("injectionKgPerHour", upper * flow);
    result.addProperty("initialKgPerKgWater", initial);
    result.addProperty("totalKgPerKgWater", total);
    result.addProperty("totalInhibitorKgPerHour", total * flow);
    result.addProperty("aqueousWtPct", 100 * wt);
    result.addProperty("aqueousInhibitorKgPerHour", retained * flow);
    result.addProperty("nonAqueousKgPerHour", Math.max(0, total - retained) * flow);
    return result;
  }

  /**
   * Describes how far the largest allowed dose is from the required margin.
   *
   * <p>
   * The search for a dose starts with the largest allowed dose, because more inhibitor gives a lower hydrate
   * temperature. When that dose is not enough there is no dose to report, but the temperatures show whether the limit
   * is a little too low or far too low. The names differ from those of a calculated dose, so that the limit cannot be
   * read as a dose that meets the margin.
   * </p>
   *
   * @param inhibitor inhibitor name
   * @param temperature local temperature in Celsius
   * @param margin required margin in Celsius
   * @param initialTemperature hydrate temperature of the feed as given, in Celsius
   * @param temperatureAtLimit hydrate temperature at the largest allowed dose, in Celsius
   * @param initial inhibitor already in the feed, in kg per kg total feed water
   * @param limit largest allowed total dose, in kg per kg total feed water
   * @return exception with the numbers in the message and, for a study of many stations, as data
   */
  private static DoseLimitException doseLimitTooLow(String inhibitor, double temperature, double margin,
      double initialTemperature, double temperatureAtLimit, double initial, double limit) {
    double target = temperature - margin;
    double missing = temperatureAtLimit - target;
    JsonObject shortfall = new JsonObject();
    shortfall.addProperty("marginMet", false);
    shortfall.addProperty("inhibitor", inhibitor);
    shortfall.addProperty("requiredMargin_C", margin);
    shortfall.addProperty("marginAtMaxDose_C", temperature - temperatureAtLimit);
    shortfall.addProperty("targetHydrateTemperature_C", target);
    shortfall.addProperty("hydrateTemperatureAtMaxDose_C", temperatureAtLimit);
    shortfall.addProperty("shortfall_C", missing);
    shortfall.addProperty("initialHydrateTemperature_C", initialTemperature);
    shortfall.addProperty("maxKgPerKgWater", limit);
    shortfall.addProperty("initialKgPerKgWater", initial);
    shortfall.addProperty("maxAddedKgPerKgWater", limit - initial);
    String message = String.format(Locale.ROOT,
        "The required margin is not bracketed by the dose limit: at the maximum total dose of %.4g kg %s per kg water "
            + "the hydrate temperature is %.2f C, %.3g C above the target of %.2f C. "
            + "The total dose is %.4g kg/kg already in the feed plus %.4g kg/kg added.",
        limit, inhibitor, temperatureAtLimit, missing, target, initial, limit - initial);
    String remediation = limit < MAX_TOTAL_DOSE
        ? "Raise maxKgPerKgWater (total dose, at most 2 kg/kg) if the shortfall is small. Otherwise reduce the margin, "
            + "the pressure or the cooling, or use another inhibitor."
        : "maxKgPerKgWater is already at its upper limit of 2 kg/kg. Reduce the margin, the pressure or the cooling, "
            + "or use another inhibitor.";
    return new DoseLimitException(message, remediation, shortfall);
  }

  /** Reports that the largest allowed inhibitor dose does not give the required hydrate margin. */
  private static final class DoseLimitException extends IllegalArgumentException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;
    /** Advice for the caller. */
    private final String remediation;
    /** The limit, the temperatures and the missing temperature difference. */
    private final transient JsonObject shortfall;

    /**
     * Creates the exception.
     *
     * @param message what was reached and what is needed
     * @param remediation advice for the caller
     * @param shortfall the same numbers as data
     */
    DoseLimitException(String message, String remediation, JsonObject shortfall) {
      super(message);
      this.remediation = remediation;
      this.shortfall = shortfall;
    }
  }

  /**
   * Reads a required hydrate dose string without coercing JSON numbers or nulls.
   *
   * @param input dose specification
   * @param field required field name
   * @return string value
   */
  private static String doseString(JsonObject input, String field) {
    JsonElement value = input.get(field);
    if (value == null || value.isJsonNull())
      throw new IllegalArgumentException(field + " is required");
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
      throw new IllegalArgumentException(field + " must be a string");
    return value.getAsString();
  }

  /**
   * Reads a required finite hydrate dose number.
   *
   * @param input dose specification
   * @param field required field name
   * @return finite numeric value
   */
  private static double doseNumber(JsonObject input, String field) {
    JsonElement value = input.get(field);
    if (value == null || value.isJsonNull())
      throw new IllegalArgumentException(field + " is required");
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble()))
      throw new IllegalArgumentException(field + " must be a finite number");
    return value.getAsDouble();
  }

  /**
   * Adds a pure inhibitor to an independent feed copy.
   *
   * @param feed wet gas
   * @param name component name
   * @param kg inhibitor mass on the feed molar basis
   * @return treated copy
   */
  private static SystemInterface dosed(SystemInterface feed, String name, double kg) {
    SystemInterface copy = feed.clone();
    if (!copy.hasComponent(name))
      copy.addComponent(name, 0.0);
    copy.addComponent(name, kg / copy.getComponent(name).getMolarMass());
    copy.setMixingRule(10);
    copy.init(0);
    return copy;
  }

  /**
   * Calculates one verified finite hydrate boundary.
   *
   * @param fluid wet gas
   * @param pressure absolute pressure in bar
   * @param temperature local temperature in Celsius
   * @return formation temperature in Celsius
   */
  private static double hydrateAt(SystemInterface fluid, double pressure, double temperature) {
    double t = new HydrateRiskMapper(fluid).addProfilePoint(0, pressure, temperature).calculate().getPoints()
        .get(0).hydrateTemperatureC;
    if (!Double.isFinite(t))
      throw new IllegalArgumentException("Hydrate boundary unavailable");
    return t;
  }

  /**
   * Scores caller-selected wax parameter sets against measured WAT and DSC mass fractions.
   *
   * @param input wax specification and calibration grid
   * @param warnings list to extend with model limitations
   * @return selected raw curve with baseline and candidate diagnostics
   */
  private static JsonObject calibrateWax(JsonObject input, List<String> warnings) {
    JsonObject lab = input.getAsJsonObject("waxCalibration");
    JsonArray candidates = lab.getAsJsonArray("candidates");
    if (candidates.size() == 0 || candidates.size() > 24 || input.has("profilePoints"))
      throw new IllegalArgumentException("Use 1 to 24 calibration sets before a separate profile run");
    JsonArray history = new JsonArray();
    JsonObject best = null;
    double lowest = Double.POSITIVE_INFINITY;
    for (int i = -1; i < candidates.size(); i++) {
      JsonObject spec = input.deepCopy();
      spec.remove("waxCalibration");
      if (i >= 0)
        spec.add("waxParameters", candidates.get(i));
      JsonObject curve = runWaxAppearance(spec, warnings);
      if (isNaN(curve, "waxAppearanceTemperature_C")) {
        throw new IllegalArgumentException(
            "Unbracketed WAT during calibration: " + curve.get("waxOnsetStatus").getAsString());
      }
      double prediction = curve.get("waxAppearanceTemperature_C").getAsDouble();
      JsonObject row = new JsonObject();
      row.addProperty("index", i);
      row.addProperty("wat_C", prediction);
      if (spec.has("waxParameters"))
        row.add("waxParameters", spec.get("waxParameters"));
      double score = 0;
      int terms = 0;
      if (lab.has("wat_C")) {
        double sigma = lab.get("watSigma_C").getAsDouble();
        if (!(sigma > 0 && Double.isFinite(sigma)))
          throw new IllegalArgumentException("Invalid WAT uncertainty");
        score += Math.pow((prediction - lab.get("wat_C").getAsDouble()) / sigma, 2);
        terms++;
      }
      if (lab.has("fractions")) {
        for (JsonElement point : lab.getAsJsonArray("fractions")) {
          JsonObject obs = point.getAsJsonObject();
          double sigma = obs.get("sigma").getAsDouble();
          double measured = obs.get("massFraction").getAsDouble();
          if (!(sigma > 0 && Double.isFinite(sigma) && measured >= 0 && measured <= 1))
            throw new IllegalArgumentException("Invalid wax mass fraction or uncertainty");
          JsonArray temperatures = curve.getAsJsonArray("temperatures_C");
          int matched = -1;
          for (int k = 0; k < temperatures.size(); k++) {
            if (Math.abs(temperatures.get(k).getAsDouble() - obs.get("temperature_C").getAsDouble()) < 1e-7)
              matched = k;
          }
          if (matched < 0)
            throw new IllegalArgumentException("Use DSC temperatures on the curve grid");
          score += Math
              .pow((curve.getAsJsonArray("rawWaxWeightFractions").get(matched).getAsDouble() - measured) / sigma, 2);
          terms++;
        }
      }
      if (terms == 0 || !Double.isFinite(score))
        throw new IllegalArgumentException("Supply valid WAT or DSC observations");
      row.addProperty("weightedSquaredError", score);
      history.add(row);
      if (score < lowest) {
        best = curve;
        lowest = score;
        best.add("selected", row);
      }
    }
    best.add("calibrationHistory", history);
    return best;
  }

}
