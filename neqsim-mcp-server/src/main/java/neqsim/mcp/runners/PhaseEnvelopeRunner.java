package neqsim.mcp.runners;

import java.util.HashMap;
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
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;

/**
 * Stateless phase envelope runner for MCP integration.
 *
 * <p>
 * Calculates the PT phase envelope (bubble point and dew point curves) for a fluid mixture and returns the data as a
 * JSON array of points. This is one of the most commonly requested single-purpose engineering calculations for agents.
 * </p>
 *
 * <h2>Input JSON Format:</h2>
 *
 * <pre>{@code { "model": "SRK", "components": {"methane": 0.85, "ethane": 0.10, "propane": 0.05},
 * "mixingRule": "classic" } }</pre>
 *
 * @author Even Solbraa @version 1.0
 */
public class PhaseEnvelopeRunner {

  /** Shared Gson mapper used for runner JSON conversion. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private PhaseEnvelopeRunner() {
  }

  /**
   * Calculates the phase envelope for a fluid from a JSON specification.
   *
   * @param json the JSON fluid specification
   * @return a JSON string with the phase envelope data or errors
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a JSON specification with 'components' and optionally 'model'");
    }

    long startTime = System.currentTimeMillis();

    JsonObject input;
    try {
      input = FlatArguments.toRunnerInput(JsonParser.parseString(json).getAsJsonObject());
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    // --- Parse model ---
    String model = input.has("model") ? input.get("model").getAsString().toUpperCase() : "SRK";

    // --- Parse components ---
    if (!input.has("components")) {
      return errorJson("MISSING_COMPONENTS", "No 'components' specified",
          "Provide a components map, e.g. {\"methane\": 0.85, \"ethane\": 0.15}");
    }
    if (!input.get("components").isJsonObject()) {
      return errorJson("INVALID_COMPOSITION", "Expected an object of component amounts",
          "Provide a component-to-amount map");
    }
    double total = 0.0;
    JsonObject componentsJson = input.getAsJsonObject("components");
    Map<String, Double> components = new HashMap<String, Double>();
    for (Map.Entry<String, JsonElement> entry : componentsJson.entrySet()) {
      JsonElement value = entry.getValue();
      if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())
          || value.getAsDouble() < 0) {
        return errorJson("INVALID_COMPOSITION", "Invalid amount for " + entry.getKey(),
            "Use a finite nonnegative molar amount");
      }
      total += value.getAsDouble();
      components.put(entry.getKey(), value.getAsDouble());
    }
    if (!Double.isFinite(total) || total <= 0) {
      return errorJson("INVALID_COMPOSITION", "Total molar amount must be finite and positive",
          "Supply at least one positive amount");
    }

    // --- Parse mixing rule ---
    String mixingRule = FluidDefaults.resolveMixingRule(input, model);

    try {
      // Create fluid at a reference condition
      SystemInterface fluid = FlashRunner.createFluid(model, 288.15, 1.01325);
      for (Map.Entry<String, Double> comp : components.entrySet()) {
        fluid.addComponent(comp.getKey(), comp.getValue() / total);
      }
      fluid.setMixingRule(mixingRule);
      JsonObject fractions = new JsonObject();
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        fractions.addProperty(fluid.getComponent(i).getName(),
            fluid.getComponent(i).getNumberOfmoles() / fluid.getTotalNumberOfMoles());
      }
      JsonObject feed = new JsonObject();
      feed.addProperty("basis", "mole_fraction");
      feed.add("components", fractions);

      // Calculate phase envelope
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      try {
        ops.calcPTphaseEnvelope();
      } catch (PTPhaseEnvelopeMichelsen.TraceLimitException e) {
        return traceLimitError(ops, feed, model, e.getMessage());
      }

      // getPoints(0) is {dewT, dewP, bubT, bubP}; use the named arrays so the
      // columns cannot be mistaken for {P, T}. NaN entries are branch separators.
      JsonArray envelopePoints = new JsonArray();
      addBranch(envelopePoints, "dew", ops.get("dewT"), ops.get("dewP"));
      addBranch(envelopePoints, "bubble", ops.get("bubT"), ops.get("bubP"));

      // Extrema arrays are [T(K), P(bara)]
      JsonObject criticalPoints = new JsonObject();
      addExtremum(criticalPoints, "cricondenbar", ops.get("cricondenbar"));
      addExtremum(criticalPoints, "cricondentherm", ops.get("cricondentherm"));
      addExtremum(criticalPoints, "criticalPoint", ops.get("criticalPoint1"));

      PTPhaseEnvelopeMichelsen tracer = (PTPhaseEnvelopeMichelsen) ops.getOperation();
      JsonArray warnings = new JsonArray();
      if (tracer.isAqueousDewLineSeparated()) {
        warnings.add(describeAqueousDewLine(tracer, model));
      }
      if (tracer.isDewLineOpen()) {
        warnings.add(describeOpenDewLine(tracer));
      } else if (tracer.isBubbleLineOpen()) {
        warnings.add(describeOpenLine(tracer, criticalPoints.has("cricondenbar")));
      } else if (tracer.isTopMissing()) {
        warnings
            .add("No critical point was found, so the top of the envelope is missing. The points are valid, but the "
                + "cricondentherm and cricondenbar are only the highest values of the traced part, and the real ones can be "
                + "much higher. Check them with another model or with dew point flashes.");
      }

      // Build provenance
      ResultProvenance provenance = ResultProvenance.forPhaseEnvelope(model);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      provenance.setMixingRule(mixingRule);
      provenance.setBenchmarkTrustLevel(BenchmarkTrust.getMaturityLevel("getPhaseEnvelope"));
      provenance.addValidationPassed("phase_envelope_converged");
      provenance.addValidationPassed("component_names_verified");

      // Build response
      JsonObject result = new JsonObject();
      result.addProperty("status", "success");
      result.addProperty("model", model);
      result.addProperty("numberOfPoints", envelopePoints.size());
      result.add("envelope", envelopePoints);
      if (criticalPoints.size() > 0) {
        result.add("criticalPoints", criticalPoints);
      }
      result.add("provenance", GSON.toJsonTree(provenance));

      JsonObject data = new JsonObject();
      data.addProperty("model", model);
      data.add("feed", feed);
      data.addProperty("numberOfPoints", envelopePoints.size());
      data.add("envelope", envelopePoints.deepCopy());
      if (criticalPoints.size() > 0) {
        data.add("criticalPoints", criticalPoints.deepCopy());
      }
      data.addProperty("bubbleLineOpen", tracer.isBubbleLineOpen());
      data.addProperty("dewLineOpen", tracer.isDewLineOpen());
      addAqueousDewLine(data, tracer);
      result.add("data", data);
      if (!warnings.isEmpty()) {
        result.add("warnings", warnings);
        warnings.forEach(warning -> provenance.addLimitation(warning.getAsString()));
        result.add("provenance", GSON.toJsonTree(provenance));
      }

      String gateVerdict = envelopePoints.size() > 0 && warnings.isEmpty() ? "passed" : "warning";
      String gateSummary = !warnings.isEmpty() ? warnings.get(0).getAsString()
          : envelopePoints.size() > 0 ? "Phase envelope calculation completed"
              : "Phase envelope calculation returned no data points";
      ApiEnvelope.applyStandardFields(result, "getPhaseEnvelope", provenance,
          ApiEnvelope.validationStatus(true, "calculation", gateSummary),
          ApiEnvelope.qualityGate(gateVerdict, gateSummary, true));

      return GSON.toJson(result);
    } catch (IllegalStateException e) {
      return errorJson("CALCULATION_ERROR", "Phase envelope calculation failed: " + e.getMessage(),
          "The fluid may have no closed envelope below 1000 bara. For a dew point at one pressure, use "
              + "getHydrocarbonDewPoint or runFlash with flashType dewPointT.");
    } catch (Exception e) {
      return errorJson("CALCULATION_ERROR", "Phase envelope calculation failed: " + e.getMessage(),
          "Check component names. Ensure the mixture has at least 2 components "
              + "or a single component with vapor-liquid equilibrium.");
    }
  }

  /**
   * Returns diagnostic points from a truncated trace with the failed status and no envelope extrema.
   *
   * @param ops operations retaining the converged data
   * @param feed normalized feed in mole fractions
   * @param model selected equation of state
   * @param message trace limit failure
   * @return JSON error with the retained data
   */
  private static String traceLimitError(ThermodynamicOperations ops, JsonObject feed, String model, String message) {
    JsonArray points = new JsonArray();
    addBranch(points, "dew", ops.get("dewT"), ops.get("dewP"));
    int dewPoints = points.size();
    addBranch(points, "bubble", ops.get("bubT"), ops.get("bubP"));
    int bubblePoints = points.size() - dewPoints;

    String summary = model + ": " + message + "; retained " + dewPoints + " dew and " + bubblePoints + " bubble points";
    JsonObject error = errorResponse("CALCULATION_ERROR", "Phase envelope calculation failed: " + summary,
        "Retained samples are diagnostic only. For a dew point at one pressure, use getHydrocarbonDewPoint or "
            + "runFlash with flashType dewPointT. Wet or inhibited fluids may require separate phase-boundary tracing.");
    error.add("validation", ApiEnvelope.validationStatus(false, "calculation", summary));
    JsonObject data = new JsonObject();
    data.addProperty("model", model);
    data.add("feed", feed);
    data.addProperty("traceComplete", false);
    data.addProperty("numberOfDewPoints", dewPoints);
    data.addProperty("numberOfBubblePoints", bubblePoints);
    data.addProperty("numberOfPoints", points.size());
    data.add("envelope", points);
    addAqueousDewLine(data, (PTPhaseEnvelopeMichelsen) ops.getOperation());
    error.add("data", data);
    return GSON.toJson(error);
  }

  /**
   * Adds the components that were left out of the envelope, and the dew line of the aqueous liquid they form. Nothing
   * is added when the envelope is for the whole feed.
   *
   * @param data result data to extend
   * @param tracer finished envelope
   */
  private static void addAqueousDewLine(JsonObject data, PTPhaseEnvelopeMichelsen tracer) {
    if (!tracer.isAqueousDewLineSeparated()) {
      return;
    }
    data.add("separatedComponents", GSON.toJsonTree(tracer.getSeparatedComponents()));
    JsonArray points = new JsonArray();
    addBranch(points, "aqueousDew", tracer.getAqueousDewLineTemperatures(), tracer.getAqueousDewLinePressures());
    data.add("aqueousDewLine", points);
  }

  /**
   * Explains to the caller that the envelope is for the feed without the components that form an aqueous liquid.
   *
   * @param tracer finished envelope
   * @param model selected equation of state
   * @return warning text
   */
  private static String describeAqueousDewLine(PTPhaseEnvelopeMichelsen tracer, String model) {
    String components = String.join(", ", tracer.getSeparatedComponents());
    double[] pressures = tracer.getAqueousDewLinePressures();
    String line = pressures.length == 0 ? "The dew line of that liquid could not be calculated; use dewPointT flashes."
        : String.format(java.util.Locale.ROOT, "Its dew line is in data.aqueousDewLine, from %.1f to %.1f bara.",
            pressures[0], pressures[pressures.length - 1]);
    String advice = model.contains("CPA") ? "" : " CPA is the recommended model with these components.";
    return "The envelope, critical point, cricondenbar and cricondentherm are for the feed without " + components
        + ", which forms an aqueous liquid of its own. Liquid can form outside this envelope. " + line + advice;
  }

  /**
   * Explains an open bubble line to the caller.
   *
   * @param tracer solved envelope
   * @param hasBar true when there is a highest pressure before the line rises
   * @return warning text
   */
  private static String describeOpenLine(PTPhaseEnvelopeMichelsen tracer, boolean hasBar) {
    return String.format(java.util.Locale.ROOT,
        "The bubble line rises at low temperature, so the envelope does not close. This happens with hydrogen, helium "
            + "or neon, and when the fluid splits into two liquids. The line was cut at %.1f °C. %s",
        tracer.getOpenBubbleLineTemperature() - 273.15,
        hasBar ? "The cricondenbar is the highest pressure before the line rises again."
            : "The pressure rises all the way from the critical point, so there is no cricondenbar.");
  }

  /**
   * Explains an open dew line to the caller.
   *
   * @param tracer solved envelope
   * @return warning text
   */
  private static String describeOpenDewLine(PTPhaseEnvelopeMichelsen tracer) {
    return String.format(java.util.Locale.ROOT,
        "The dew line rises to the pressure limit of the calculation, so the envelope does not close. This happens with "
            + "much hydrogen, helium, neon or nitrogen, and with a little heavy oil or much H2S in methane. The line was "
            + "cut at the limit, at %.1f °C. The cricondentherm is on the calculated part, but there is no cricondenbar "
            + "below the limit, because the two-phase region goes on above it.",
        tracer.getOpenDewLineTemperature() - 273.15);
  }

  /**
   * Appends the finite points of one envelope branch as {@code {branch, pressure_bara, temperature_K, temperature_C}}
   * objects, skipping NaN separators and non-positive values.
   *
   * @param target array to append to
   * @param branch branch label, {@code "dew"} or {@code "bubble"}
   * @param temperaturesK branch temperatures in K (may be null)
   * @param pressuresBara branch pressures in bara (may be null)
   */
  private static void addBranch(JsonArray target, String branch, double[] temperaturesK, double[] pressuresBara) {
    if (temperaturesK == null || pressuresBara == null) {
      return;
    }
    int n = Math.min(temperaturesK.length, pressuresBara.length);
    for (int i = 0; i < n; i++) {
      double t = temperaturesK[i];
      double p = pressuresBara[i];
      if (!Double.isFinite(t) || !Double.isFinite(p) || t <= 0.0 || p <= 0.0) {
        continue;
      }
      JsonObject point = new JsonObject();
      point.addProperty("branch", branch);
      point.addProperty("pressure_bara", p);
      point.addProperty("temperature_K", t);
      point.addProperty("temperature_C", t - 273.15);
      target.add(point);
    }
  }

  /**
   * Adds an envelope extremum ({@code [T(K), P(bara)]}) when it is finite and physical.
   *
   * @param target object to add the point to
   * @param name key name, e.g. {@code cricondenbar}
   * @param tp {@code [temperature K, pressure bara]} or null
   */
  private static void addExtremum(JsonObject target, String name, double[] tp) {
    if (tp == null || tp.length < 2 || Double.isNaN(tp[0]) || Double.isNaN(tp[1]) || tp[0] <= 0.0 || tp[1] <= 0.0) {
      return;
    }
    JsonObject point = new JsonObject();
    point.addProperty("pressure_bara", tp[1]);
    point.addProperty("temperature_K", tp[0]);
    point.addProperty("temperature_C", tp[0] - 273.15);
    target.add(name, point);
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
    return GSON.toJson(errorResponse(code, message, remediation));
  }

  /**
   * Builds the standard error envelope for use by plain and diagnostic failures.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return error envelope
   */
  private static JsonObject errorResponse(String code, String message, String remediation) {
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
    ApiEnvelope.applyStandardFields(error, "getPhaseEnvelope", null,
        ApiEnvelope.validationStatus(false, "input", message), ApiEnvelope.qualityGate("failed", message, true));
    return error;
  }
}
