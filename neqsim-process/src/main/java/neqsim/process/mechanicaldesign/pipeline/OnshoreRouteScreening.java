package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.mechanicaldesign.pipeline.OnshoreCrossingInput.CrossingType;

/**
 * Bounded static JSON adapters for the same typed route assessments used by Java applications.
 *
 * <p>
 * The methods are discoverable as static JSON calculations by generic {@code runCapability}. Each adapter rejects
 * duplicate, unknown and missing fields, non-JSON numbers, numeric strings, excessive nesting and trailing data.
 * Numerical domain failures retain the typed readiness result.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreRouteScreening {
  /** Maximum request length, consistent with the generic MCP string boundary. */
  private static final int MAX_INPUT_CHARACTERS = 16384;
  /** Only a root object and its named parameter groups are supported. */
  private static final int MAX_OBJECT_DEPTH = 2;
  /** Preserve explicit null sizing values in the transport contract. */
  private static final Gson JSON_WRITER = new GsonBuilder().serializeNulls().create();

  /** Utility class. */
  private OnshoreRouteScreening() {
  }

  /**
   * Exposes the crossing assessment as the String output supported by generic MCP execution.
   *
   * @param json complete bounded crossing input
   * @return serialized result from the same validated Map API
   * @throws IllegalArgumentException if the input contract is malformed or incomplete
   */
  public static String calculateCrossingJson(String json) {
    return JSON_WRITER.toJson(calculateCrossing(json));
  }

  /**
   * Exposes the buoyancy assessment as the String output supported by generic MCP execution.
   *
   * @param json complete bounded buoyancy input
   * @return serialized result from the same validated Map API
   * @throws IllegalArgumentException if the input contract is malformed or incomplete
   */
  public static String calculateBuoyancyJson(String json) {
    return JSON_WRITER.toJson(calculateBuoyancy(json));
  }

  /**
   * Exposes the upheaval assessment as the String output supported by generic MCP execution.
   *
   * @param json complete bounded upheaval input
   * @return serialized result from the same validated Map API
   * @throws IllegalArgumentException if the input contract is malformed or incomplete
   */
  public static String calculateUpheavalJson(String json) {
    return JSON_WRITER.toJson(calculateUpheaval(json));
  }

  /**
   * Evaluates an uncased highway or railway crossing using explicit sourced chart factors.
   *
   * @param json one JSON object containing the complete crossing input contract
   * @return JSON-compatible result including readiness, inputs, numerical checks and review status
   * @throws IllegalArgumentException if the JSON contract is malformed or incomplete
   */
  public static Map<String, Object> calculateCrossing(String json) {
    JsonObject root = object(json);
    fields(root, "caseId", "crossingType", "equationBasis", "geometry", "material", "loads", "soil", "earthFactors",
        "liveLoadFactors", "configurationFactors", "limits");
    CrossingType type = CrossingType.valueOf(text(root, "crossingType"));
    JsonObject geometry = group(root, "geometry", "outsideDiameterM", "wallThicknessM", "coverDepthM", "boredDiameterM",
        "reference");
    JsonObject material = group(root, "material", "smysMPa", "youngsModulusMPa", "poissonRatio", "thermalExpansionPerK",
        "reference");
    JsonObject loads = group(root, "loads", "internalPressureMPa", "temperatureChangeK", "liveLoadN", "contactAreaM2",
        "reference");
    JsonObject soil = group(root, "soil", "description", "unitWeightNPerM3", "reactionModulusMPa",
        "resilientModulusMPa", "reference");
    JsonObject earth = group(root, "earthFactors", "KHe", "Be", "Ee", "reference");
    JsonObject live = group(root, "liveLoadFactors", "KH", "GH", "KL", "GL", "impactFactor", "reference");
    JsonObject limits = group(root, "limits", "designFactor", "jointFactor", "temperatureDeratingFactor",
        "girthFatigueLimitMPa", "longitudinalFatigueLimitMPa", "reference");
    OnshoreCrossingInput.Builder builder = OnshoreCrossingInput.builder(type).equationBasis(text(root, "equationBasis"))
        .geometry(number(geometry, "outsideDiameterM"), number(geometry, "wallThicknessM"),
            number(geometry, "coverDepthM"), number(geometry, "boredDiameterM"), text(geometry, "reference"))
        .material(number(material, "smysMPa"), number(material, "youngsModulusMPa"), number(material, "poissonRatio"),
            number(material, "thermalExpansionPerK"), text(material, "reference"))
        .loads(number(loads, "internalPressureMPa"), number(loads, "temperatureChangeK"), number(loads, "liveLoadN"),
            number(loads, "contactAreaM2"), text(loads, "reference"))
        .soil(text(soil, "description"), number(soil, "unitWeightNPerM3"), number(soil, "reactionModulusMPa"),
            number(soil, "resilientModulusMPa"), text(soil, "reference"))
        .earthFactors(number(earth, "KHe"), number(earth, "Be"), number(earth, "Ee"), text(earth, "reference"))
        .liveLoadFactors(number(live, "KH"), number(live, "GH"), number(live, "KL"), number(live, "GL"),
            number(live, "impactFactor"), text(live, "reference"))
        .limits(number(limits, "designFactor"), number(limits, "jointFactor"),
            number(limits, "temperatureDeratingFactor"), number(limits, "girthFatigueLimitMPa"),
            number(limits, "longitudinalFatigueLimitMPa"), text(limits, "reference"));
    if (type == CrossingType.HIGHWAY) {
      JsonObject configuration = group(root, "configurationFactors", "pavementFactor", "axleFactor", "reference");
      builder.highwayFactors(number(configuration, "pavementFactor"), number(configuration, "axleFactor"),
          text(configuration, "reference"));
    } else {
      JsonObject configuration = group(root, "configurationFactors", "hoopTrackFactor", "longitudinalTrackFactor",
          "girthWeldReductionFactor", "reference");
      builder.railwayFactors(number(configuration, "hoopTrackFactor"), number(configuration, "longitudinalTrackFactor"),
          number(configuration, "girthWeldReductionFactor"), text(configuration, "reference"));
    }
    return resultMap(OnshoreRouteScreeningCalculator.assessCrossing(builder.build(), context(root)));
  }

  /**
   * Evaluates fully submerged empty and filled cases and bounded concrete/restraint sizing.
   *
   * @param json one JSON object containing geometry, materials, water, safety factor and restraint options
   * @return JSON-compatible result including feasibility decisions and separately sourced checks
   * @throws IllegalArgumentException if the JSON contract is malformed or incomplete
   */
  public static Map<String, Object> calculateBuoyancy(String json) {
    JsonObject root = object(json);
    fields(root, "caseId", "geometry", "materials", "water", "safetyFactor", "restraints");
    JsonObject geometry = group(root, "geometry", "outsideDiameterM", "wallThicknessM", "coatingThicknessM",
        "concreteThicknessM", "maximumConcreteThicknessM", "reference");
    JsonObject materials = group(root, "materials", "steelDensityKgM3", "coatingDensityKgM3", "concreteDensityKgM3",
        "reference");
    JsonObject water = group(root, "water", "externalDensityKgM3", "fillDensityKgM3", "reference");
    JsonObject factor = group(root, "safetyFactor", "value", "reference");
    JsonObject restraints = group(root, "restraints", "setOnWeightMassKg", "setOnWeightDensityKgM3",
        "anchorDesignResistanceN", "reference");
    OnshoreBuoyancyInput input = OnshoreBuoyancyInput.builder()
        .geometry(number(geometry, "outsideDiameterM"), number(geometry, "wallThicknessM"),
            number(geometry, "coatingThicknessM"), number(geometry, "concreteThicknessM"),
            number(geometry, "maximumConcreteThicknessM"), text(geometry, "reference"))
        .materials(number(materials, "steelDensityKgM3"), number(materials, "coatingDensityKgM3"),
            number(materials, "concreteDensityKgM3"), text(materials, "reference"))
        .water(number(water, "externalDensityKgM3"), number(water, "fillDensityKgM3"), text(water, "reference"))
        .safetyFactor(number(factor, "value"), text(factor, "reference"))
        .restraints(number(restraints, "setOnWeightMassKg"), number(restraints, "setOnWeightDensityKgM3"),
            number(restraints, "anchorDesignResistanceN"), text(restraints, "reference"))
        .build();
    return resultMap(OnshoreRouteScreeningCalculator.assessBuoyancy(input, context(root)));
  }

  /**
   * Evaluates the declared small-slope half-sine overbend against a weight-only cover prism.
   *
   * @param json one JSON object containing geometry, elastic model, force/profile and resistance data
   * @return JSON-compatible crest equilibrium, cover check, provenance and review state
   * @throws IllegalArgumentException if the JSON contract is malformed or incomplete
   */
  public static Map<String, Object> calculateUpheaval(String json) {
    JsonObject root = object(json);
    fields(root, "caseId", "geometry", "elasticModel", "forceAndProfile", "resistance");
    JsonObject geometry = group(root, "geometry", "outsideDiameterM", "wallThicknessM", "coverDepthM",
        "soilPrismWidthM", "reference");
    JsonObject elastic = group(root, "elasticModel", "profileBasis", "youngsModulusPa", "reference");
    JsonObject force = group(root, "forceAndProfile", "effectiveCompressiveForceN", "imperfectionHeightM",
        "imperfectionSpanM", "reference");
    JsonObject resistance = group(root, "resistance", "effectiveSoilUnitWeightNPerM3", "effectivePipeWeightNPerM",
        "loadFactor", "reference");
    OnshoreUpheavalInput input = OnshoreUpheavalInput.builder()
        .geometry(number(geometry, "outsideDiameterM"), number(geometry, "wallThicknessM"),
            number(geometry, "coverDepthM"), number(geometry, "soilPrismWidthM"), text(geometry, "reference"))
        .elasticModel(text(elastic, "profileBasis"), number(elastic, "youngsModulusPa"), text(elastic, "reference"))
        .forceAndProfile(number(force, "effectiveCompressiveForceN"), number(force, "imperfectionHeightM"),
            number(force, "imperfectionSpanM"), text(force, "reference"))
        .resistance(number(resistance, "effectiveSoilUnitWeightNPerM3"), number(resistance, "effectivePipeWeightNPerM"),
            number(resistance, "loadFactor"), text(resistance, "reference"))
        .build();
    return resultMap(OnshoreRouteScreeningCalculator.assessUpheaval(input, context(root)));
  }

  /**
   * Converts the typed value as well as its envelope to plain JSON-compatible maps.
   *
   * @param result typed route calculation
   * @return complete result without reflective value serialization
   */
  private static Map<String, Object> resultMap(EngineeringCalculationResult<OnshoreRouteAssessment> result) {
    Map<String, Object> map = result.toMap();
    map.put("value", result.getValue() == null ? null : result.getValue().toMap());
    return map;
  }

  /**
   * Builds a traceable optional design-case context.
   *
   * @param root complete input object
   * @return context carrying caller case ID and model applicability state
   */
  private static EngineeringCalculationContext context(JsonObject root) {
    return EngineeringCalculationContext.builder().designCaseId(root.has("caseId") ? text(root, "caseId") : "")
        .attribute("routeModelApplicability", "ENGINEERING_REVIEW_REQUIRED").build();
  }

  /**
   * Parses one bounded strict JSON object while checking duplicate names before they can be overwritten.
   *
   * @param json complete input string
   * @return root object
   * @throws IllegalArgumentException if syntax, size, duplicate names or nesting violates the contract
   */
  private static JsonObject object(String json) {
    if (json == null || json.length() > MAX_INPUT_CHARACTERS) {
      throw new IllegalArgumentException("Provide one JSON object of at most " + MAX_INPUT_CHARACTERS + " characters");
    }
    try (JsonReader reader = new JsonReader(new StringReader(json))) {
      reader.setStrictness(Strictness.STRICT);
      JsonElement parsed = readValue(reader, 0);
      if (!parsed.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
        throw new IllegalArgumentException("Input must contain exactly one JSON object");
      }
      return parsed.getAsJsonObject();
    } catch (IOException | IllegalStateException ex) {
      throw new IllegalArgumentException("Invalid route JSON: " + ex.getMessage(), ex);
    }
  }

  /**
   * Reads the limited object/string/number/boolean/null grammar without accepting array payloads.
   *
   * @param reader strict JSON reader
   * @param depth enclosing object count
   * @return parsed JSON value
   * @throws IOException if JSON syntax is invalid or truncated
   * @throws IllegalArgumentException if nesting, duplicate fields, arrays or numbers violate bounds
   */
  private static JsonElement readValue(JsonReader reader, int depth) throws IOException {
    JsonToken token = reader.peek();
    if (token == JsonToken.BEGIN_OBJECT) {
      if (depth >= MAX_OBJECT_DEPTH) {
        throw new IllegalArgumentException("Route input permits only two object levels");
      }
      reader.beginObject();
      JsonObject object = new JsonObject();
      while (reader.hasNext()) {
        String key = reader.nextName();
        if (object.has(key)) {
          throw new IllegalArgumentException("Duplicate input field: " + key);
        }
        object.add(key, readValue(reader, depth + 1));
      }
      reader.endObject();
      return object;
    }
    if (token == JsonToken.STRING) {
      return new JsonPrimitive(reader.nextString());
    }
    if (token == JsonToken.NUMBER) {
      double value = reader.nextDouble();
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException("Route JSON numbers must be finite");
      }
      return new JsonPrimitive(Double.valueOf(value));
    }
    if (token == JsonToken.BOOLEAN) {
      return new JsonPrimitive(Boolean.valueOf(reader.nextBoolean()));
    }
    if (token == JsonToken.NULL) {
      reader.nextNull();
      return JsonNull.INSTANCE;
    }
    throw new IllegalArgumentException("Unsupported route JSON token: " + token);
  }

  /**
   * Rejects every unrecognized field, including irrelevant configuration factors.
   *
   * @param object current parameter object
   * @param allowed recognized field names
   */
  private static void fields(JsonObject object, String... allowed) {
    Set<String> names = new HashSet<String>(Arrays.asList(allowed));
    for (String key : object.keySet()) {
      if (!names.contains(key)) {
        throw new IllegalArgumentException("Unknown input field: " + key);
      }
    }
  }

  /**
   * Requires a parameter group and checks its declared fields.
   *
   * @param parent enclosing object
   * @param key required group name
   * @param allowed accepted fields in that group
   * @return validated child object
   */
  private static JsonObject group(JsonObject parent, String key, String... allowed) {
    JsonElement value = required(parent, key);
    if (!value.isJsonObject()) {
      throw new IllegalArgumentException(key + " must be an object");
    }
    JsonObject result = value.getAsJsonObject();
    fields(result, allowed);
    return result;
  }

  /**
   * @param object current object
   * @param key required field
   * @return present non-null JSON value
   */
  private static JsonElement required(JsonObject object, String key) {
    if (!object.has(key) || object.get(key).isJsonNull()) {
      throw new IllegalArgumentException("Missing input field: " + key);
    }
    return object.get(key);
  }

  /**
   * @param object current object
   * @param key required numeric field
   * @return finite JSON number
   */
  private static double number(JsonObject object, String key) {
    JsonElement value = required(object, key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(key + " must be a finite JSON number");
    }
    return value.getAsDouble();
  }

  /**
   * @param object current object
   * @param key required text field
   * @return nonblank JSON string
   */
  private static String text(JsonObject object, String key) {
    JsonElement value = required(object, key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException(key + " must be a string");
    }
    return PipelineScreeningCheck.requireText(value.getAsString(), key);
  }
}
