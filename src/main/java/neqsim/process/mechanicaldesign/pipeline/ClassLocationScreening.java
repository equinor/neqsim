package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.process.mechanicaldesign.designstandards.StandardType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Facility;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BoundaryPolicy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Building;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BuildingKind;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.DevelopmentComparison;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Rules;

/**
 * Strict bounded JSON facade for native class-location, development and segmented-wall studies.
 *
 * <p>
 * Only explicit survey records, rule values and typed B31.8 case fields are accepted. There is no process-model/file
 * deserialization or implicit factor table. The generic MCP entry point returns String JSON, preserving explicit nulls
 * for unresolved route-design quantities.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ClassLocationScreening {
  /** Utility class. */
  private ClassLocationScreening() {
  }

  /**
   * Runs the same native study with a scalar return type accepted by generic MCP.
   *
   * @param json strict input object, at most 16384 characters and six nesting levels
   * @return JSON text with geometry, optional development/design, provenance and review status
   */
  public static String calculateJson(String json) {
    return new GsonBuilder().serializeNulls().create().toJson(calculate(json));
  }

  /**
   * Reads one explicit study and delegates all geometry and engineering calculations to native APIs.
   *
   * @param json rules, routeLengthM, buildings and optional plannedBuildings/queryStationsM/designCases/facilities
   * @return JSON-compatible result with external review requirements
   */
  public static Map<String, Object> calculate(String json) {
    JsonObject input = PipelineJsonInput.readObject(json);
    fields(input, "routeLengthM", "rules", "buildings", "plannedBuildings", "queryStationsM", "designCases",
        "facilities");
    Rules rules = rules(object(input, "rules"));
    ClassLocationStudy study = ClassLocationStudy.calculate(number(input, "routeLengthM"),
        buildings(array(input, "buildings", 256)), rules);
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("status", "GEOMETRY_SCREENING_REQUIRES_CODE_AND_SURVEY_REVIEW");
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    result.put("codeTableVerification", "EXTERNAL_REVIEW_REQUIRED");
    result.put("study", study.toMap());
    DevelopmentComparison comparison = null;
    if (input.has("plannedBuildings")) {
      comparison = study.withDevelopment(buildings(array(input, "plannedBuildings", 256)));
      Map<String, Object> development = comparison.toMap();
      development.remove("existing");
      result.put("development", development);
    }
    if (input.has("queryStationsM")) {
      List<Map<String, Object>> observations = new ArrayList<Map<String, Object>>();
      for (JsonElement station : array(input, "queryStationsM", 256)) {
        observations.add(study.atChainage(numeric(station, "query station")).toMap());
      }
      result.put("queryObservations", observations);
    }
    if (input.has("designCases")) {
      List<AsmePipelineDesignInput> cases = new ArrayList<AsmePipelineDesignInput>();
      for (JsonElement element : array(input, "designCases", 64)) {
        if (!element.isJsonObject()) {
          throw new IllegalArgumentException("Each design case must be an object");
        }
        cases.add(OnshorePipelineScreening.designInput(element.getAsJsonObject(), StandardType.ASME_B31_8));
      }
      List<ClassLocationRouteDesign.FacilitySection> facilities = input.has("facilities")
          ? facilities(array(input, "facilities", 128))
          : new ArrayList<ClassLocationRouteDesign.FacilitySection>();
      ClassLocationRouteDesign design = ClassLocationRouteDesign.calculate(study, cases, facilities);
      result.put("existingDesign", design.toMap());
      if (comparison != null) {
        ClassLocationRouteDesign future = ClassLocationRouteDesign.calculate(comparison.getFuture(), cases, facilities);
        result.put("futureDesign", future.toMap());
        result.put("steelTonnageChange",
            design.getTotalSteelTonnes() == null || future.getTotalSteelTonnes() == null ? null
                : future.getTotalSteelTonnes() - design.getTotalSteelTonnes());
      }
    } else if (input.has("facilities")) {
      throw new IllegalArgumentException("Facility wall selection requires explicit designCases");
    }
    return result;
  }

  /**
   * Reads all rule values and their project interpretation reference.
   *
   * @param input strict rules object
   * @return native immutable rules
   */
  private static Rules rules(JsonObject input) {
    fields(input, "windowLengthM", "corridorHalfWidthM", "class1MaximumBuildings", "class2MaximumBuildings",
        "class1Division", "boundaryPolicy", "clusterBufferM", "publicAssemblyRadiusM",
        "multistoreyInfluenceHalfLengthM", "source");
    return new Rules(number(input, "windowLengthM"), number(input, "corridorHalfWidthM"),
        integer(input, "class1MaximumBuildings"), integer(input, "class2MaximumBuildings"),
        integer(input, "class1Division"), BoundaryPolicy.valueOf(text(input, "boundaryPolicy")),
        number(input, "clusterBufferM"), number(input, "publicAssemblyRadiusM"),
        number(input, "multistoreyInfluenceHalfLengthM"), text(input, "source"));
  }

  /**
   * Reads unique-source occupancy records; native calculation validates route containment and ID uniqueness.
   *
   * @param array bounded survey array
   * @return immutable-input records
   */
  private static List<Building> buildings(JsonArray array) {
    List<Building> result = new ArrayList<Building>();
    for (JsonElement element : array) {
      if (!element.isJsonObject()) {
        throw new IllegalArgumentException("Each building must be an object");
      }
      JsonObject input = element.getAsJsonObject();
      fields(input, "id", "chainageM", "offsetM", "occupancyUnits", "kind", "source");
      BuildingKind kind = input.has("kind") ? BuildingKind.valueOf(text(input, "kind"))
          : BuildingKind.OCCUPIED_BUILDING;
      result.add(new Building(text(input, "id"), number(input, "chainageM"), number(input, "offsetM"),
          integer(input, "occupancyUnits"), kind, text(input, "source")));
    }
    return result;
  }

  /**
   * Reads explicit facility extent/type inputs without selecting a factor automatically.
   *
   * @param array bounded facility list
   * @return native facility records
   */
  private static List<ClassLocationRouteDesign.FacilitySection> facilities(JsonArray array) {
    List<ClassLocationRouteDesign.FacilitySection> result = new ArrayList<ClassLocationRouteDesign.FacilitySection>();
    for (JsonElement element : array) {
      if (!element.isJsonObject()) {
        throw new IllegalArgumentException("Each facility must be an object");
      }
      JsonObject input = element.getAsJsonObject();
      fields(input, "id", "fromM", "toM", "facility", "source");
      result.add(new ClassLocationRouteDesign.FacilitySection(text(input, "id"), number(input, "fromM"),
          number(input, "toM"), Facility.valueOf(text(input, "facility")), text(input, "source")));
    }
    return result;
  }

  /**
   * Rejects silently ignored input keys.
   *
   * @param object supplied object
   * @param keys permitted names
   */
  private static void fields(JsonObject object, String... keys) {
    Set<String> names = new HashSet<String>(Arrays.asList(keys));
    for (String key : object.keySet()) {
      if (!names.contains(key)) {
        throw new IllegalArgumentException("Unknown class-location input field: " + key);
      }
    }
  }

  /**
   * Reads a required nonnull value.
   *
   * @param input parent object
   * @param key field name
   * @return supplied element
   */
  private static JsonElement required(JsonObject input, String key) {
    if (!input.has(key) || input.get(key).isJsonNull()) {
      throw new IllegalArgumentException("Missing class-location field: " + key);
    }
    return input.get(key);
  }

  /**
   * Reads a required object.
   *
   * @param input parent object
   * @param key field name
   * @return supplied object
   */
  private static JsonObject object(JsonObject input, String key) {
    JsonElement value = required(input, key);
    if (!value.isJsonObject()) {
      throw new IllegalArgumentException(key + " must be an object");
    }
    return value.getAsJsonObject();
  }

  /**
   * Reads a bounded array.
   *
   * @param input parent object
   * @param key field name
   * @param maximum maximum element count
   * @return supplied array
   */
  private static JsonArray array(JsonObject input, String key, int maximum) {
    JsonElement value = required(input, key);
    if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) {
      throw new IllegalArgumentException(key + " must be an array with at most " + maximum + " entries");
    }
    return value.getAsJsonArray();
  }

  /**
   * Reads required nonblank text.
   *
   * @param input parent object
   * @param key field name
   * @return supplied text
   */
  private static String text(JsonObject input, String key) {
    JsonElement value = required(input, key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException(key + " must be text");
    }
    return PipelineScreeningCheck.requireText(value.getAsString(), key);
  }

  /**
   * Reads a finite JSON number.
   *
   * @param input parent object
   * @param key field name
   * @return numeric value
   */
  private static double number(JsonObject input, String key) {
    return numeric(required(input, key), key);
  }

  /**
   * Rejects coerced strings, booleans and non-finite numeric values.
   *
   * @param value supplied element
   * @param key field name
   * @return finite number
   */
  private static double numeric(JsonElement value, String key) {
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(key + " must be a finite JSON number");
    }
    return value.getAsDouble();
  }

  /**
   * Reads an exact integer without truncating a fractional occupancy count.
   *
   * @param input parent object
   * @param key field name
   * @return integer
   */
  private static int integer(JsonObject input, String key) {
    double value = number(input, key);
    if (value != Math.rint(value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
      throw new IllegalArgumentException(key + " must be an exact integer");
    }
    return (int) value;
  }
}
