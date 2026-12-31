package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.DenseCo2DensityCheck;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Stateless property table runner for MCP integration.
 *
 * <p>
 * Sweeps temperature or pressure over a range and returns a table of thermodynamic and transport properties at each
 * point. This is the "one-shot engineering answer" tool that external agents need most often — no process flowsheet
 * construction required.
 * </p>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "model": "SRK", "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
 * "mixingRule": "classic", "sweep": "temperature", "sweepFrom": {"value": -40.0, "unit": "C"},
 * "sweepTo": {"value": 80.0, "unit": "C"}, "points": 25, "fixedPressure": {"value": 50.0, "unit":
 * "bara"}, "fixedTemperature": {"value": 25.0, "unit": "C"}, "properties": ["density", "viscosity",
 * "Cp", "Z", "enthalpy", "entropy", "thermalConductivity", "molarMass", "soundSpeed"] } }</pre>
 *
 * @author Even Solbraa @version 1.0
 */
public class PropertyTableRunner {

  /** JSON serializer configured for readable output and special floating-point values. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /** Fluid properties accepted by the property-table runner. */
  private static final List<String> AVAILABLE_PROPERTIES = Collections
      .unmodifiableList(Arrays.asList("density", "viscosity", "Cp", "Cv", "Z", "enthalpy", "entropy",
          "thermalConductivity", "molarMass", "soundSpeed", "jouleThomsonCoefficient", "numberOfPhases"));

  /**
   * Private constructor — all methods are static.
   */
  private PropertyTableRunner() {
  }

  /**
   * Runs a property table calculation from a JSON input string.
   *
   * @param json the JSON property table specification
   * @return a JSON string with the property table or errors
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a JSON property table specification with 'components' and 'sweep'");
    }

    long startTime = System.currentTimeMillis();

    JsonObject input;
    try {
      input = FlatArguments.toRunnerInput(JsonParser.parseString(json).getAsJsonObject());
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    TransportModels transport;
    try {
      transport = TransportModels.parse(input);
    } catch (IllegalArgumentException e) {
      return errorJson("TRANSPORT_MODEL_ERROR", e.getMessage(), "Use a supported transport model or omit the field.");
    }

    // --- Parse model ---
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";

    // --- Parse components ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified",
          "Provide a components map, e.g. {\"methane\": 0.85, \"ethane\": 0.15}");
    }
    JsonObject componentsJson = input.getAsJsonObject("components");
    Map<String, Double> components = new HashMap<String, Double>();
    for (Map.Entry<String, JsonElement> entry : componentsJson.entrySet()) {
      components.put(entry.getKey(), entry.getValue().getAsDouble());
    }

    // --- Parse mixing rule ---
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);

    // --- Parse sweep variable ---
    String sweep = input.has("sweep") ? input.get("sweep").getAsString().toLowerCase() : "temperature";
    if (!"temperature".equals(sweep) && !"pressure".equals(sweep)) {
      return errorJson("INVALID_SWEEP", "Sweep must be 'temperature' or 'pressure'",
          "Specify sweep as 'temperature' (vary T at fixed P) or 'pressure' (vary P at fixed T)");
    }

    // --- Parse sweep range ---
    double sweepFromK;
    double sweepToK;
    double fixedPBara;
    double fixedTK;
    int points = input.has("points") ? input.get("points").getAsInt() : 20;
    if (points < 2) {
      points = 2;
    }
    if (points > 200) {
      points = 200;
    }

    if ("temperature".equals(sweep)) {
      if (!input.has("sweepFrom") || !input.has("sweepTo")) {
        return errorJson("MISSING_RANGE", "Temperature sweep requires 'sweepFrom' and 'sweepTo'",
            "Provide temperature range, e.g. {\"value\": -40, \"unit\": \"C\"}");
      }
      sweepFromK = FlashRunner.parseTemperature(input.get("sweepFrom"));
      sweepToK = FlashRunner.parseTemperature(input.get("sweepTo"));
      if (Double.isNaN(sweepFromK) || Double.isNaN(sweepToK)) {
        return errorJson("TEMPERATURE_ERROR", "Invalid temperature range",
            "Provide {\"value\": 25.0, \"unit\": \"C\"}");
      }
      if (!input.has("fixedPressure")) {
        return errorJson("MISSING_PRESSURE", "Temperature sweep requires 'fixedPressure'",
            "Provide pressure, e.g. {\"value\": 50.0, \"unit\": \"bara\"}");
      }
      fixedPBara = FlashRunner.parsePressure(input.get("fixedPressure"));
      fixedTK = 0; // unused
    } else {
      if (!input.has("sweepFrom") || !input.has("sweepTo")) {
        return errorJson("MISSING_RANGE", "Pressure sweep requires 'sweepFrom' and 'sweepTo'",
            "Provide pressure range, e.g. {\"value\": 10, \"unit\": \"bara\"}");
      }
      double fromP = FlashRunner.parsePressure(input.get("sweepFrom"));
      double toP = FlashRunner.parsePressure(input.get("sweepTo"));
      if (Double.isNaN(fromP) || Double.isNaN(toP)) {
        return errorJson("PRESSURE_ERROR", "Invalid pressure range", "Provide {\"value\": 50.0, \"unit\": \"bara\"}");
      }
      sweepFromK = fromP; // reuse variables (they're actually pressures for P sweep)
      sweepToK = toP;
      if (!input.has("fixedTemperature")) {
        return errorJson("MISSING_TEMPERATURE", "Pressure sweep requires 'fixedTemperature'",
            "Provide temperature, e.g. {\"value\": 25.0, \"unit\": \"C\"}");
      }
      fixedTK = FlashRunner.parseTemperature(input.get("fixedTemperature"));
      fixedPBara = 0; // unused
    }

    // --- Parse requested properties ---
    List<String> requestedProps = new ArrayList<String>();
    if (input.has("properties")) {
      JsonArray propsArray = input.getAsJsonArray("properties");
      for (JsonElement el : propsArray) {
        requestedProps.add(el.getAsString());
      }
    }
    if (requestedProps.isEmpty()) {
      requestedProps.addAll(Arrays.asList("density", "viscosity", "Cp", "Z", "enthalpy"));
    }

    if (transport.conductivity() != null && !requestedProps.contains("thermalConductivity")) {
      requestedProps.add("thermalConductivity");
    }
    if (transport.viscosity() != null && !requestedProps.contains("viscosity")) {
      requestedProps.add("viscosity");
    }

    // --- Build property table ---
    try {
      JsonArray tableRows = new JsonArray();
      int convergedCount = 0;
      String firstFailure = null;
      List<String> modelWarnings = new ArrayList<String>();
      int unsplitCount = 0;
      String unsplitExample = null;
      int densityCount = 0;
      DenseCo2DensityCheck.Comparison worstDensity = null;

      for (int i = 0; i < points; i++) {
        double fraction = (double) i / (double) (points - 1);
        double sweepValue = sweepFromK + fraction * (sweepToK - sweepFromK);

        double tK;
        double pBara;
        if ("temperature".equals(sweep)) {
          tK = sweepValue;
          pBara = fixedPBara;
        } else {
          tK = fixedTK;
          pBara = sweepValue;
        }

        // Create fresh fluid for each point
        SystemInterface fluid = FlashRunner.createMixture(model, tK, pBara, mixingRule, components);
        if (i == 0) {
          modelWarnings.addAll(FlashRunner.modelWarnings(fluid));
        }

        ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
        try {
          ops.TPflash();
          fluid.initProperties();
          transport.apply(fluid);
          convergedCount++;
          String unsplit = FlashRunner.unsplitWaterWarning(fluid);
          if (unsplit != null) {
            unsplitCount++;
            unsplitExample = unsplitExample == null ? unsplit : unsplitExample;
          }
          DenseCo2DensityCheck.Comparison density = DenseCo2DensityCheck.findSignificant(fluid).orElse(null);
          if (density != null) {
            densityCount++;
            worstDensity = worstDensity == null
                || Math.abs(density.getDeviation()) > Math.abs(worstDensity.getDeviation()) ? density : worstDensity;
          }
        } catch (Exception e) {
          // Leave the point out of the table, and tell why in the reply
          if (firstFailure == null) {
            firstFailure = e.getMessage();
          }
          continue;
        }

        JsonObject row = new JsonObject();
        if ("temperature".equals(sweep)) {
          row.addProperty("temperature_C", tK - 273.15);
          row.addProperty("temperature_K", tK);
          row.addProperty("pressure_bara", fixedPBara);
        } else {
          row.addProperty("temperature_C", fixedTK - 273.15);
          row.addProperty("pressure_bara", pBara);
        }

        row.addProperty("numberOfPhases", fluid.getNumberOfPhases());
        row.add("phases", phaseNames(fluid));
        row.add("denseFluid", GSON.toJsonTree(FlashRunner.denseFluidFlags(fluid)));
        row.add("transportModels", transport.describe(fluid, modelWarnings));

        for (String prop : requestedProps) {
          addProperty(row, fluid, prop);
        }

        tableRows.add(row);
      }

      if (convergedCount == 0 && (transport.viscosity() != null || transport.conductivity() != null)) {
        return errorJson("CALCULATION_ERROR", "No property-table point succeeded: " + firstFailure,
            "Check whether the selected transport models apply to the fluid and sweep range.");
      }

      // --- Build response with provenance ---
      ResultProvenance provenance = ResultProvenance.forPropertyTable(model, sweep, convergedCount);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.setMixingRule(mixingRule);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("getPropertyTable"));
      provenance.addValidationPassed("component_names_verified");
      if (convergedCount == points) {
        provenance.addValidationPassed("all_points_converged");
      } else {
        provenance.addLimitation((points - convergedCount) + " of " + points + " points failed to converge");
      }

      JsonArray warnings = new JsonArray();
      if (convergedCount < points) {
        warnings.add((points - convergedCount) + " of " + points + " property-table points failed to converge"
            + (firstFailure == null ? "" : ". First error: " + firstFailure));
      }
      for (String modelWarning : modelWarnings) {
        warnings.add(modelWarning);
        provenance.addApplicabilityWarning(modelWarning);
      }
      String missingAssociation = FlashRunner.missingAssociationWarning(model, components);
      if (missingAssociation != null) {
        warnings.add(missingAssociation);
      }
      if (unsplitCount > 0) {
        warnings.add(unsplitCount + " of " + points + " points: " + unsplitExample);
      }
      if (worstDensity != null) {
        warnings.add(densityCount + " of " + points + " points have a poor density. The largest difference: "
            + worstDensity.describe() + ". " + FlashRunner.DENSE_CO2_ADVICE);
      }

      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("sweep", sweep);
      result.addProperty("pointsRequested", points);
      result.addProperty("pointsConverged", convergedCount);
      result.add("table", tableRows);
      result.add("provenance", GSON.toJsonTree(provenance));

      JsonObject data = new JsonObject();
      data.addProperty("sweep", sweep);
      data.addProperty("pointsRequested", points);
      data.addProperty("pointsConverged", convergedCount);
      data.add("table", tableRows.deepCopy());
      result.add("data", data);
      result.add("warnings", warnings);

      String gateVerdict = warnings.isEmpty() ? "passed" : "warning";
      String gateSummary;
      if (convergedCount < points) {
        gateSummary = "Property table completed with non-converged points";
      } else {
        gateSummary = warnings.isEmpty() ? "All property-table points converged"
            : "Property table completed with applicability warnings";
      }
      ApiEnvelope.applyStandardFields(result, "getPropertyTable", provenance,
          ApiEnvelope.validationStatus(convergedCount > 0, "calculation", gateSummary),
          ApiEnvelope.qualityGate(gateVerdict, gateSummary, true));

      return GSON.toJson(result);
    } catch (Exception e) {
      return errorJson("CALCULATION_ERROR", "Property table calculation failed: " + e.getMessage(),
          "Check component names and operating range");
    }
  }

  /**
   * Returns the list of available properties that can be requested.
   *
   * @return the available property names
   */
  public static List<String> getAvailableProperties() {
    return AVAILABLE_PROPERTIES;
  }

  /**
   * Lists the phases of a flashed fluid, so that a missing or extra phase is visible in each row.
   *
   * @param fluid fluid after the flash
   * @return phase type names in phase order
   */
  private static JsonArray phaseNames(SystemInterface fluid) {
    JsonArray names = new JsonArray();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      names.add(fluid.getPhase(i).getPhaseTypeName());
    }
    return names;
  }

  /**
   * Adds a named property value to a JSON row object.
   *
   * @param row the JSON row to add to
   * @param fluid the fluid system to read from
   * @param property the property name
   */
  private static void addProperty(JsonObject row, SystemInterface fluid, String property) {
    try {
      switch (property) {
      case "density":
        double density = fluid.getDensity("kg/m3");
        row.addProperty("density", density);
        row.addProperty("density_kg_m3", density);
        if (fluid.hasPhaseType("gas")) {
          row.addProperty("gasDensity_kg_m3", fluid.getPhase("gas").getDensity("kg/m3"));
        }
        if (fluid.hasPhaseType("oil") || fluid.hasPhaseType("liquid")) {
          String liqPhase = fluid.hasPhaseType("oil") ? "oil" : "liquid";
          row.addProperty("liquidDensity_kg_m3", fluid.getPhase(liqPhase).getDensity("kg/m3"));
        }
        break;
      case "viscosity":
        if (fluid.hasPhaseType("gas")) {
          row.addProperty("gasViscosity_cP", fluid.getPhase("gas").getViscosity("cP"));
        }
        if (fluid.hasPhaseType("oil") || fluid.hasPhaseType("liquid")) {
          String liqPhase = fluid.hasPhaseType("oil") ? "oil" : "liquid";
          row.addProperty("liquidViscosity_cP", fluid.getPhase(liqPhase).getViscosity("cP"));
        }
        break;
      case "Cp":
        row.addProperty("Cp_J_kgK", fluid.getCp("J/kgK"));
        break;
      case "Cv":
        row.addProperty("Cv_J_kgK", fluid.getCv("J/kgK"));
        break;
      case "Z":
        row.addProperty("compressibilityFactor", fluid.getZ());
        break;
      case "enthalpy":
        row.addProperty("enthalpy_J_kg", fluid.getEnthalpy("J/kg"));
        break;
      case "entropy":
        row.addProperty("entropy_J_kgK", fluid.getEntropy("J/kgK"));
        break;
      case "thermalConductivity":
        if (fluid.hasPhaseType("gas")) {
          row.addProperty("gasThermalConductivity_W_mK", fluid.getPhase("gas").getThermalConductivity("W/mK"));
        }
        if (fluid.hasPhaseType("oil") || fluid.hasPhaseType("liquid")) {
          String liqPhase = fluid.hasPhaseType("oil") ? "oil" : "liquid";
          row.addProperty("liquidThermalConductivity_W_mK", fluid.getPhase(liqPhase).getThermalConductivity("W/mK"));
        }
        break;
      case "molarMass":
        row.addProperty("molarMass_kg_mol", fluid.getMolarMass("kg/mol"));
        break;
      case "soundSpeed":
        if (fluid.hasPhaseType("gas")) {
          row.addProperty("soundSpeed_m_s", fluid.getPhase("gas").getSoundSpeed("m/s"));
        }
        break;
      case "jouleThomsonCoefficient":
        if (fluid.hasPhaseType("gas")) {
          row.addProperty("jouleThomsonCoefficient_K_bar", fluid.getPhase("gas").getJouleThomsonCoefficient("K/bar"));
        }
        break;
      case "numberOfPhases":
        // Already added above
        break;
      default:
        row.addProperty(property + "_note", "unknown property: " + property);
        break;
      }
    } catch (Exception e) {
      row.addProperty(property + "_error", e.getMessage());
    }
  }

  /**
   * Creates a standard error JSON response.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return JSON error string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    error.addProperty("code", code);
    error.addProperty("message", message);
    error.addProperty("remediation", remediation);
    JsonArray errors = new JsonArray();
    JsonObject issue = new JsonObject();
    issue.addProperty("code", code);
    issue.addProperty("message", message);
    issue.addProperty("remediation", remediation);
    errors.add(issue);
    error.add("errors", errors);
    ApiEnvelope.applyStandardFields(error, "getPropertyTable", null,
        ApiEnvelope.validationStatus(false, "input", message), ApiEnvelope.qualityGate("failed", message, true));
    return GSON.toJson(error);
  }
}
