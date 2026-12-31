package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import neqsim.thermo.system.FluidBuilder;
import neqsim.thermo.system.SystemInterface;

/**
 * Bounded static JSON access to native decompression and fracture screening.
 *
 * <p>
 * This adapter accepts named FluidBuilder components and a declared EOS/mixing rule. It does not deserialize process
 * models, read files, characterize petroleum fractions, or accept arbitrary classes. Native Java/Python callers can
 * instead pass their own SystemInterface to {@link PipelineDecompressionCurve}. The generic MCP route has a five-second
 * timeout; this adapter checks a four-second budget between flash calls. A single flash cannot be forcibly interrupted
 * by that cooperative check, so the generic route's outer timeout remains relevant.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class PipelineFractureScreening {
  private static final int MAX_INTERVALS = 96;
  private static final long BUDGET_NANOS = 4000000000L;

  /** Utility class. */
  private PipelineFractureScreening() {
  }

  /**
   * Calculates one explicitly supplied static fluid state through the bounded FluidBuilder route.
   *
   * @param json object containing fluid, minimumPressurePa, intervals and optional derivativeRelativeStep
   * @return curve and model scope, or a budget diagnostic without partial accepted results
   */
  public static Map<String, Object> calculateDecompression(String json) {
    return calculate(json, false);
  }

  /**
   * Calculates one decompression curve and applies the bounded Battelle material assessment.
   *
   * @param json decompression input plus the complete explicit parameters object
   * @return decompression and fracture results, or a computation-budget diagnostic
   */
  public static Map<String, Object> calculateFractureArrest(String json) {
    return calculate(json, true);
  }

  /**
   * Provides the scalar String return contract accepted by the generic MCP capability runner.
   *
   * @param json bounded static decompression input
   * @return JSON text with explicit nulls and the same scope/status as the native map API
   */
  public static String calculateDecompressionJson(String json) {
    return new GsonBuilder().serializeNulls().create().toJson(calculateDecompression(json));
  }

  /**
   * Provides the scalar String return contract for generic MCP fracture screening.
   *
   * @param json bounded static decompression and material input
   * @return JSON text, retaining null unsupported-toughness outputs
   */
  public static String calculateFractureArrestJson(String json) {
    return new GsonBuilder().serializeNulls().create().toJson(calculateFractureArrest(json));
  }

  /**
   * Validates the complete request before invoking either numerical model.
   *
   * @param json bounded input object
   * @param withFracture whether material inputs are required
   * @return complete result or explicit timeout diagnostic
   */
  private static Map<String, Object> calculate(String json, boolean withFracture) {
    long deadline = System.nanoTime() + BUDGET_NANOS;
    JsonObject input = parse(json);
    if (withFracture) {
      fields(input, "fluid", "minimumPressurePa", "intervals", "derivativeRelativeStep", "parameters");
    } else {
      fields(input, "fluid", "minimumPressurePa", "intervals", "derivativeRelativeStep");
    }
    int intervals = integer(input, "intervals");
    if (intervals < 8 || intervals > MAX_INTERVALS) {
      throw new IllegalArgumentException("Static JSON route requires 8-96 intervals; use native APIs for larger grids");
    }
    double minimumPressure = number(input, "minimumPressurePa");
    double step = input.has("derivativeRelativeStep") ? number(input, "derivativeRelativeStep") : 1.0e-4;
    DuctileFractureArrestScreening.Parameters parameters = withFracture ? parameters(object(input, "parameters"))
        : null;
    SystemInterface fluid = fluid(object(input, "fluid"));
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("routeScope", "NAMED_COMPONENT_FLUIDBUILDER_STATIC_STATE");
    result.put("genericMcpTimeoutSeconds", 5);
    result.put("cooperativeBudgetSeconds", 4);
    result.put("initialStateSelection", "SUPPLIED_SINGLE_STATE_ONLY");
    try {
      PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculateBounded(fluid, minimumPressure, intervals,
          step, deadline);
      result.put("status", "CALCULATED");
      result.put("decompression", curve.toMap());
      if (withFracture) {
        DuctileFractureArrestScreening assessment = DuctileFractureArrestScreening.assess(curve, parameters);
        result.put("fractureArrest", assessment.toMap());
        result.put("status", assessment.isReferralRequired() ? "REFERRAL_REQUIRED" : "NUMERICAL_SCREENING_ONLY");
      }
    } catch (CancellationException budget) {
      result.put("status", "COMPUTATION_BUDGET_EXCEEDED");
      result.put("diagnostic", budget.getMessage());
      result.put("nextStep",
          "Run the SystemInterface-native API and assess grid convergence; no partial curve was accepted");
    } catch (UnsupportedOperationException | IllegalStateException modelFailure) {
      result.clear();
      result.put("status", "INVALID_MODEL_OR_STATE");
      result.put("routeScope", "NAMED_COMPONENT_FLUIDBUILDER_STATIC_STATE");
      result.put("diagnostic", modelFailure.getMessage());
      result.put("nextStep",
          "Review EOS, phase-model scope and the isentropic calculation; no partial result was accepted");
    }
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }

  /**
   * Builds a private explicitly configured named-component fluid.
   *
   * @param input strict fluid object
   * @return unshared FluidBuilder system with the requested EOS and mixing rule
   */
  private static SystemInterface fluid(JsonObject input) {
    fields(input, "eos", "temperatureK", "pressurePa", "mixingRuleName", "mixingRuleNumber", "components");
    double temperature = number(input, "temperatureK");
    double pressure = number(input, "pressurePa");
    if (temperature <= 0.0 || pressure <= 0.0 || input.has("mixingRuleName") == input.has("mixingRuleNumber")) {
      throw new IllegalArgumentException(
          "Fluid needs positive temperature/absolute pressure and exactly one mixing rule");
    }
    FluidBuilder builder = FluidBuilder.create(temperature, pressure / 1.0e5)
        .withEOS(FluidBuilder.EOSType.valueOf(text(input, "eos"))).withMultiPhaseCheck();
    if (input.has("mixingRuleName")) {
      builder.withMixingRule(text(input, "mixingRuleName"));
    } else {
      builder.withMixingRule(integer(input, "mixingRuleNumber"));
    }
    JsonObject components = object(input, "components");
    if (components.size() == 0 || components.size() > 32) {
      throw new IllegalArgumentException("Provide 1-32 named component mole fractions");
    }
    double sum = 0.0;
    for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
      String name = PipelineScreeningCheck.requireText(entry.getKey(), "component name");
      double fraction = numeric(entry.getValue(), name);
      if (fraction < 0.0 || fraction > 1.0) {
        throw new IllegalArgumentException("Component mole fractions must be between zero and one");
      }
      builder.addComponent(name, fraction);
      sum += fraction;
    }
    if (Math.abs(sum - 1.0) > 1.0e-9) {
      throw new IllegalArgumentException("Declared component mole fractions must sum to one");
    }
    return builder.build();
  }

  /**
   * Reads the full material and geometry contract without filling empirical defaults.
   *
   * @param input explicit parameters object
   * @return validated native parameters
   */
  private static DuctileFractureArrestScreening.Parameters parameters(JsonObject input) {
    fields(input, "outsideDiameterM", "wallThicknessM", "yieldStrengthPa", "flowStressPa", "youngsModulusPa",
        "charpyEnergyJ", "specimenLigamentAreaM2", "backfillCoefficientM2PerSqrtKg", "correctionFactor",
        "externalPressurePa", "service", "parameterSource", "correctionSource");
    return new DuctileFractureArrestScreening.Parameters(number(input, "outsideDiameterM"),
        number(input, "wallThicknessM"), number(input, "yieldStrengthPa"), number(input, "flowStressPa"),
        number(input, "youngsModulusPa"), number(input, "charpyEnergyJ"), number(input, "specimenLigamentAreaM2"),
        number(input, "backfillCoefficientM2PerSqrtKg"), number(input, "correctionFactor"),
        number(input, "externalPressurePa"), DuctileFractureArrestScreening.Service.valueOf(text(input, "service")),
        text(input, "parameterSource"), text(input, "correctionSource"));
  }

  /**
   * Parses one bounded JSON object.
   *
   * @param json supplied input
   * @return parsed object
   */
  private static JsonObject parse(String json) {
    return PipelineJsonInput.readObject(json);
  }

  /**
   * Rejects unknown fields so a misspelled engineering input is never silently ignored.
   *
   * @param input supplied object
   * @param names permitted keys
   */
  private static void fields(JsonObject input, String... names) {
    Set<String> permitted = new HashSet<String>(Arrays.asList(names));
    for (String name : input.keySet()) {
      if (!permitted.contains(name)) {
        throw new IllegalArgumentException("Unknown input field: " + name);
      }
    }
  }

  /**
   * Reads a required object.
   *
   * @param input parent object
   * @param name key
   * @return child object
   */
  private static JsonObject object(JsonObject input, String name) {
    JsonElement value = required(input, name);
    if (!value.isJsonObject()) {
      throw new IllegalArgumentException(name + " must be an object");
    }
    return value.getAsJsonObject();
  }

  /**
   * Reads required nonblank text.
   *
   * @param input parent object
   * @param name key
   * @return supplied text
   */
  private static String text(JsonObject input, String name) {
    JsonElement value = required(input, name);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException(name + " must be a string");
    }
    return PipelineScreeningCheck.requireText(value.getAsString(), name);
  }

  /**
   * Reads a finite JSON number, rejecting strings and booleans.
   *
   * @param input parent object
   * @param name key
   * @return numeric value
   */
  private static double number(JsonObject input, String name) {
    return numeric(required(input, name), name);
  }

  /**
   * Validates one numeric JSON value.
   *
   * @param value supplied element
   * @param name field description
   * @return finite number
   */
  private static double numeric(JsonElement value, String name) {
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(name + " must be a finite JSON number");
    }
    return value.getAsDouble();
  }

  /**
   * Reads an exact integer in Java's supported range.
   *
   * @param input parent object
   * @param name key
   * @return integer value
   */
  private static int integer(JsonObject input, String name) {
    double value = number(input, name);
    if (value != Math.rint(value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
      throw new IllegalArgumentException(name + " must be an exact integer");
    }
    return (int) value;
  }

  /**
   * Reads a nonnull required field.
   *
   * @param input parent object
   * @param name key
   * @return supplied element
   */
  private static JsonElement required(JsonObject input, String name) {
    if (!input.has(name) || input.get(name).isJsonNull()) {
      throw new IllegalArgumentException("Missing required field: " + name);
    }
    return input.get(name);
  }
}
