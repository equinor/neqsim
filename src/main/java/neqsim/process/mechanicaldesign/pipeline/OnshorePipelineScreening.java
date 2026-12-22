package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.process.engineering.calculation.AsmeB314PipelineDesignKernel;
import neqsim.process.engineering.calculation.AsmeB318PipelineDesignKernel;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Factor;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorOrigin;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.ProjectFact;

/**
 * Bounded JSON adapters for native onshore engineering calculations through {@code runCapability}.
 *
 * <p>
 * The adapters validate the declared fields and delegate to the same typed Java APIs used by engineering applications.
 * They neither change a process model nor infer factors from an edition label.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshorePipelineScreening {
  /** Immutable serializer for the existing scalar-return MCP execution contract. */
  private static final Gson JSON = new GsonBuilder().serializeNulls().create();

  /** Utility class. */
  private OnshorePipelineScreening() {
  }

  /**
   * Exposes the B31.8 assessment through the existing bounded static MCP route.
   *
   * @param json complete explicit project basis
   * @return JSON text with readiness, checks, inputs and review status
   */
  public static String calculateB318Json(String json) {
    return serializeAssessment(calculateB318(json));
  }

  /**
   * Exposes the B31.4 assessment through the existing bounded static MCP route.
   *
   * @param json complete explicit project basis
   * @return JSON text with readiness, checks, inputs and review status
   */
  public static String calculateB314Json(String json) {
    return serializeAssessment(calculateB314(json));
  }

  /**
   * Serializes computed utilization and referral fields as well as stored assessment inputs.
   *
   * @param result newly allocated engineering result map
   * @return complete result JSON
   */
  private static String serializeAssessment(Map<String, Object> result) {
    Object value = result.get("value");
    if (value instanceof AsmePipelineAssessment) {
      result.put("value", ((AsmePipelineAssessment) value).toMap());
    }
    return JSON.toJson(result);
  }

  /**
   * Exposes the native hydrotest plan through the existing bounded static MCP route.
   *
   * @param json compact route and pipe-segment basis
   * @return JSON text with section summaries and explicit endpoint pagination
   */
  public static String calculateHydrotestJson(String json) {
    return JSON.toJson(calculateHydrotest(json));
  }

  /**
   * Exposes a bounded hydrotest endpoint page through the scalar-return MCP contract.
   *
   * @param json route used for planning
   * @param sectionIndex zero-based section index
   * @param offset zero-based endpoint offset
   * @param limit one through 128 endpoint records
   * @return JSON array retaining both material sides at transitions
   */
  public static String calculateHydrotestEndpointsJson(String json, int sectionIndex, int offset, int limit) {
    return JSON.toJson(getHydrotestEndpoints(json, sectionIndex, offset, limit));
  }

  /**
   * Exposes the single-basis sealed-hold screen through the bounded static MCP route.
   *
   * @param json route used for planning
   * @param sectionIndex selected section
   * @param initialPumpPressureMPa initial hold pressure in MPa
   * @param temperatureChangeK small uniform temperature change in kelvin
   * @param liquidExpansionPerK volumetric liquid expansion per kelvin
   * @param liquidCompressibilityPerPa liquid compressibility per pascal
   * @param youngsModulusPa steel elastic modulus in pascals
   * @param poissonRatio steel Poisson ratio
   * @param steelExpansionPerK linear steel expansion per kelvin
   * @param axiallyRestrained whether axial strain is constrained to zero
   * @param reference property basis and source
   * @return JSON text containing pressure response and test-window assessment
   */
  public static String calculateHydrotestThermalJson(String json, int sectionIndex, double initialPumpPressureMPa,
      double temperatureChangeK, double liquidExpansionPerK, double liquidCompressibilityPerPa, double youngsModulusPa,
      double poissonRatio, double steelExpansionPerK, boolean axiallyRestrained, String reference) {
    return JSON.toJson(calculateHydrotestThermal(json, sectionIndex, initialPumpPressureMPa, temperatureChangeK,
        liquidExpansionPerK, liquidCompressibilityPerPa, youngsModulusPa, poissonRatio, steelExpansionPerK,
        axiallyRestrained, reference));
  }

  /**
   * Evaluates an explicit-factor B31.8 straight-pipe case.
   *
   * @param json input with edition, geometry, material, pressures, temperatures, site, factors and wall catalogue
   * @return engineering result with review state, every implemented check and factor provenance
   */
  public static Map<String, Object> calculateB318(String json) {
    JsonObject object = object(json);
    return new AsmeB318PipelineDesignKernel().calculate(designInput(object, StandardType.ASME_B31_8), context(object))
        .toMap();
  }

  /**
   * Evaluates an explicit-factor B31.4 straight-pipe case.
   *
   * @param json input with edition, geometry, material, pressures, temperatures, site, factors and wall catalogue
   * @return engineering result with review state, every implemented check and factor provenance
   */
  public static Map<String, Object> calculateB314(String json) {
    JsonObject object = object(json);
    return new AsmeB314PipelineDesignKernel().calculate(designInput(object, StandardType.ASME_B31_4), context(object))
        .toMap();
  }

  /**
   * Plans hydrotest sections on a compact route profile with piecewise pipe/test bases.
   *
   * @param json liquidDensityKgM3, chainageM/elevationM arrays and contiguous pipeSegments
   * @return bounded section summaries with review status and minimum section count
   */
  public static Map<String, Object> calculateHydrotest(String json) {
    PipelineHydrotestPlan plan = hydrotestPlan(object(json));
    Map<String, Object> result = plan.toMap();
    List<Map<String, Object>> summaries = new ArrayList<Map<String, Object>>();
    for (PipelineHydrotestPlan.Section section : plan.getSections()) {
      Map<String, Object> summary = section.toMap();
      summary.remove("endpoints");
      summary.put("endpointRecordCount", section.getEndpoints().size());
      summaries.add(summary);
    }
    result.put("sections", summaries);
    result.put("endpointRetrieval", "getHydrotestEndpoints with the same input, section index, offset and limit");
    return result;
  }

  /**
   * Retrieves a bounded page of independently checkable hydrotest endpoint evidence.
   *
   * @param json same route input as calculateHydrotest
   * @param sectionIndex zero-based planned section
   * @param offset zero-based endpoint record offset
   * @param limit number of records, from one to 128
   * @return endpoint records preserving both sides of pipe transitions
   */
  public static List<Map<String, Object>> getHydrotestEndpoints(String json, int sectionIndex, int offset, int limit) {
    PipelineHydrotestPlan plan = hydrotestPlan(object(json));
    if (sectionIndex < 0 || sectionIndex >= plan.getSections().size() || offset < 0 || limit < 1 || limit > 128) {
      throw new IllegalArgumentException("Provide a valid section, nonnegative offset and limit from 1 to 128");
    }
    List<PipelineHydrotestPlan.Endpoint> endpoints = plan.getSections().get(sectionIndex).getEndpoints();
    if (offset > endpoints.size()) {
      throw new IllegalArgumentException("Endpoint offset exceeds section size");
    }
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (int i = offset; i < Math.min(endpoints.size(), offset + limit); i++) {
      rows.add(endpoints.get(i).toMap());
    }
    return rows;
  }

  /**
   * Screens a sealed hold using one explicitly supplied liquid/material basis for the selected section.
   *
   * @param json same compact route input as calculateHydrotest
   * @param sectionIndex selected section
   * @param initialPumpPressureMPa hold pressure in the admissible section window
   * @param temperatureChangeK uniform small temperature change in kelvin
   * @param liquidExpansionPerK liquid volumetric expansion per kelvin
   * @param liquidCompressibilityPerPa liquid isothermal compressibility per pascal
   * @param youngsModulusPa pipe elastic modulus in pascals
   * @param poissonRatio Poisson ratio
   * @param steelExpansionPerK linear steel expansion per kelvin
   * @param axiallyRestrained true for zero axial strain; false for free closed ends
   * @param reference source of this consistent physical-volume property basis
   * @return signed pressure response and post-change test-window result
   */
  public static Map<String, Object> calculateHydrotestThermal(String json, int sectionIndex,
      double initialPumpPressureMPa, double temperatureChangeK, double liquidExpansionPerK,
      double liquidCompressibilityPerPa, double youngsModulusPa, double poissonRatio, double steelExpansionPerK,
      boolean axiallyRestrained, String reference) {
    PipelineHydrotestPlan plan = hydrotestPlan(object(json));
    if (sectionIndex < 0 || sectionIndex >= plan.getSections().size()) {
      throw new IllegalArgumentException("Unknown hydrotest section");
    }
    PipelineHydrotestPlan.Section section = plan.getSections().get(sectionIndex);
    PipelineHydrotestPlan.ThermalBasis basis = new PipelineHydrotestPlan.ThermalBasis(liquidExpansionPerK,
        liquidCompressibilityPerPa, youngsModulusPa, poissonRatio, steelExpansionPerK, axiallyRestrained, reference);
    List<PipelineHydrotestPlan.ThermalBasis> properties = java.util.Collections
        .nCopies(section.getEndSpanExclusive() - section.getFirstSpan(), basis);
    return plan.assessShutIn(sectionIndex, initialPumpPressureMPa, temperatureChangeK, properties).toMap();
  }

  /**
   * Expands compact material intervals onto an explicitly supplied elevation grid.
   *
   * @param o compact route input
   * @return native plan
   */
  private static PipelineHydrotestPlan hydrotestPlan(JsonObject o) {
    fields(o, "liquidDensityKgM3", "chainageM", "elevationM", "pipeSegments");
    double[] chainage = array(o, "chainageM", 2048);
    double[] elevation = array(o, "elevationM", 2048);
    if (chainage.length < 2 || elevation.length != chainage.length) {
      throw new IllegalArgumentException("Provide paired chainage/elevation arrays with at least two stations");
    }
    JsonElement segments = required(o, "pipeSegments");
    if (!segments.isJsonArray() || segments.getAsJsonArray().size() > 256) {
      throw new IllegalArgumentException("pipeSegments must be an array of at most 256 basis intervals");
    }
    List<PipelineHydrotestPlan.Span> spans = new ArrayList<PipelineHydrotestPlan.Span>();
    int cursor = 0;
    for (JsonElement element : segments.getAsJsonArray()) {
      if (!element.isJsonObject()) {
        throw new IllegalArgumentException("Each pipe segment must be an object");
      }
      JsonObject segment = element.getAsJsonObject();
      fields(segment, "firstSpan", "endSpanExclusive", "id", "grade", "outsideDiameterM", "nominalWallM",
          "assessmentWallM", "smysMPa", "minimumPressureMPa", "maximumHoopFraction", "reference");
      int first = integer(segment, "firstSpan"), end = integer(segment, "endSpanExclusive");
      if (first != cursor || end <= first || end >= chainage.length) {
        throw new IllegalArgumentException("Pipe basis intervals must cover the span grid once, in order");
      }
      for (int i = first; i < end; i++) {
        spans.add(new PipelineHydrotestPlan.Span(text(segment, "id") + ":" + i, text(segment, "grade"), chainage[i],
            chainage[i + 1], elevation[i], elevation[i + 1], number(segment, "outsideDiameterM"),
            number(segment, "nominalWallM"), number(segment, "assessmentWallM"), number(segment, "smysMPa"),
            number(segment, "minimumPressureMPa"), number(segment, "maximumHoopFraction"), text(segment, "reference")));
      }
      cursor = end;
    }
    if (cursor != chainage.length - 1) {
      throw new IllegalArgumentException("Pipe basis does not cover the full route");
    }
    return PipelineHydrotestPlan.calculate(spans, number(o, "liquidDensityKgM3"));
  }

  /**
   * Parses a bounded object, rejecting trailing/unknown fields at the typed adapter boundary.
   *
   * @param json complete JSON object
   * @return parsed input
   */
  private static JsonObject object(String json) {
    return PipelineJsonInput.readObject(json);
  }

  /**
   * Converts the JSON contract into validated immutable numerical input.
   *
   * @param o input object
   * @param standard requested kernel family
   * @return typed input snapshot
   */
  static AsmePipelineDesignInput designInput(JsonObject o, StandardType standard) {
    fields(o, "edition", "caseId", "geometry", "material", "pressures", "temperatures", "site", "restraint",
        "stressCriterion", "bendRadiusM", "factors", "standardWallsM", "wallCatalogueReference", "projectFacts");
    JsonObject g = requiredObject(o, "geometry");
    fields(g, "outsideDiameterM", "nominalWallM", "corrosionAllowanceM", "fabricationToleranceFraction", "wallBasis");
    JsonObject m = requiredObject(o, "material");
    fields(m, "grade", "smysMPa", "youngsModulusMPa", "poissonRatio", "thermalExpansionPerK", "steelDensityKgM3");
    JsonObject p = requiredObject(o, "pressures");
    fields(p, "designPressureMPa", "operatingPressureMPa", "testPressureMPa", "testPressureBasis");
    JsonObject t = requiredObject(o, "temperatures");
    fields(t, "installationTemperatureC", "operatingTemperatureC");
    JsonObject s = requiredObject(o, "site");
    fields(s, "locationClass", "classDivision", "facility");
    AsmePipelineDesignInput.Builder builder = AsmePipelineDesignInput.builder()
        .edition(StandardEdition.of(standard, text(o, "edition")))
        .geometry(number(g, "outsideDiameterM"), number(g, "nominalWallM"), number(g, "corrosionAllowanceM"),
            number(g, "fabricationToleranceFraction"), AsmePipelineDesignInput.WallBasis.valueOf(text(g, "wallBasis")))
        .material(text(m, "grade"), number(m, "smysMPa"), number(m, "youngsModulusMPa"), number(m, "poissonRatio"),
            number(m, "thermalExpansionPerK"), number(m, "steelDensityKgM3"))
        .pressures(number(p, "designPressureMPa"), number(p, "operatingPressureMPa"), number(p, "testPressureMPa"),
            AsmePipelineDesignInput.TestPressureBasis.valueOf(text(p, "testPressureBasis")))
        .temperatures(number(t, "installationTemperatureC"), number(t, "operatingTemperatureC"))
        .site(integer(s, "locationClass"), integer(s, "classDivision"),
            AsmePipelineDesignInput.Facility.valueOf(text(s, "facility")))
        .stress(AsmePipelineDesignInput.Restraint.valueOf(text(o, "restraint")),
            AsmePipelineDesignInput.StressCriterion.valueOf(text(o, "stressCriterion")))
        .bendRadiusM(number(o, "bendRadiusM"));
    JsonObject factors = requiredObject(o, "factors");
    for (Map.Entry<String, JsonElement> entry : factors.entrySet()) {
      FactorType type = FactorType.valueOf(entry.getKey());
      if (!entry.getValue().isJsonObject()) {
        throw new IllegalArgumentException("Factor needs value/origin/reference");
      }
      JsonObject f = entry.getValue().getAsJsonObject();
      fields(f, "value", "origin", "reference");
      builder.factor(type,
          new Factor(number(f, "value"), FactorOrigin.valueOf(text(f, "origin")), text(f, "reference")));
    }
    JsonElement walls = required(o, "standardWallsM");
    if (!walls.isJsonArray() || walls.getAsJsonArray().size() > 256) {
      throw new IllegalArgumentException("standardWallsM must be an array with at most 256 entries");
    }
    double[] sizes = new double[walls.getAsJsonArray().size()];
    for (int i = 0; i < sizes.length; i++) {
      sizes[i] = numeric(walls.getAsJsonArray().get(i), "standardWallsM");
    }
    builder.standardWalls(sizes, text(o, "wallCatalogueReference"));
    if (o.has("projectFacts")) {
      JsonObject facts = requiredObject(o, "projectFacts");
      for (Map.Entry<String, JsonElement> entry : facts.entrySet()) {
        if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isBoolean()) {
          throw new IllegalArgumentException("Project facts must be explicit JSON booleans");
        }
        builder.projectFact(ProjectFact.valueOf(entry.getKey()), entry.getValue().getAsBoolean());
      }
    }
    return builder.build();
  }

  /**
   * Builds a calculation case context without inventing evidence.
   *
   * @param object input object
   * @return controlled context
   */
  private static EngineeringCalculationContext context(JsonObject object) {
    return EngineeringCalculationContext.builder().designCaseId(object.has("caseId") ? text(object, "caseId") : "")
        .attribute("factorTableVerification", "EXTERNAL_REVIEW_REQUIRED").build();
  }

  /**
   * Rejects unrecognized fields so misspelled inputs cannot silently disappear.
   *
   * @param object current object
   * @param allowed accepted field names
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
   * Requires a named non-null input field.
   *
   * @param object input object
   * @param key required key
   * @return present non-null JSON value
   */
  private static JsonElement required(JsonObject object, String key) {
    if (!object.has(key) || object.get(key).isJsonNull()) {
      throw new IllegalArgumentException("Missing input " + key);
    }
    return object.get(key);
  }

  /**
   * Reads a required child object.
   *
   * @param object parent object
   * @param key required key
   * @return child object
   */
  private static JsonObject requiredObject(JsonObject object, String key) {
    JsonElement value = required(object, key);
    if (!value.isJsonObject()) {
      throw new IllegalArgumentException(key + " must be an object");
    }
    return value.getAsJsonObject();
  }

  /**
   * Reads a nonblank text input.
   *
   * @param object input object
   * @param key required key
   * @return nonblank JSON string
   */
  private static String text(JsonObject object, String key) {
    JsonElement value = required(object, key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException(key + " must be a string");
    }
    return PipelineScreeningCheck.requireText(value.getAsString(), key);
  }

  /**
   * Reads a required finite numerical input.
   *
   * @param object input object
   * @param key required key
   * @return finite numeric input
   */
  private static double number(JsonObject object, String key) {
    return numeric(required(object, key), key);
  }

  /**
   * Validates a finite JSON numeric primitive.
   *
   * @param value JSON numeric primitive
   * @param key field name
   * @return finite numeric input
   */
  private static double numeric(JsonElement value, String key) {
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(key + " must be a finite JSON number");
    }
    return value.getAsDouble();
  }

  /**
   * Reads a finite exactly integral input.
   *
   * @param object input object
   * @param key required key
   * @return exactly integral finite input
   */
  private static int integer(JsonObject object, String key) {
    double value = number(object, key);
    if (value != Math.rint(value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
      throw new IllegalArgumentException(key + " must be an integer");
    }
    return (int) value;
  }

  /**
   * Reads a bounded numerical array.
   *
   * @param object input object
   * @param key numeric array key
   * @param maximum size bound
   * @return independent array
   */
  private static double[] array(JsonObject object, String key, int maximum) {
    JsonElement value = required(object, key);
    if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) {
      throw new IllegalArgumentException(key + " must be an array with at most " + maximum + " entries");
    }
    double[] values = new double[value.getAsJsonArray().size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = numeric(value.getAsJsonArray().get(i), key);
    }
    return values;
  }
}
