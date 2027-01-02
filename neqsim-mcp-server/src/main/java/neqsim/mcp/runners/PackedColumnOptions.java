package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.costestimation.equipmentlist.PackedColumnSpecification;

/**
 * Parses the explicit physical boundaries and hydraulic inputs for packed columns in a process register.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PackedColumnOptions {
  /** Required keys in each packed-column specification. */
  private static final Set<String> FIELDS = new HashSet<String>(Arrays.asList("name", "tag", "stages", "packingPreset",
      "hetpM", "designFloodFraction", "endAllowanceM", "designFlowFactor"));

  /**
   * Prevents instantiation of this utility class.
   */
  private PackedColumnOptions() {
  }

  /**
   * Reads the configured groups and checks their references against all process areas before the simulation.
   *
   * @param request normalized process request
   * @return validated engineering specifications
   */
  static List<PackedColumnSpecification> read(JsonObject request) {
    JsonObject opts = request.getAsJsonObject("equipmentListOptions");
    JsonElement selected = opts.get("packedColumns");
    if (!selected.isJsonArray()) {
      throw new IllegalArgumentException("packedColumns must be a JSON array");
    }
    Set<String> usedStages = new HashSet<String>();
    Set<String> usedNames = new HashSet<String>();
    Set<String> usedTags = new HashSet<String>();
    for (String field : Arrays.asList("tags", "excludeUnits")) {
      if (opts.has(field) && opts.get(field).isJsonObject()) {
        for (Map.Entry<String, JsonElement> row : opts.getAsJsonObject(field).entrySet()) {
          usedStages.add(row.getKey());
          if ("tags".equals(field) && row.getValue().isJsonPrimitive()) {
            usedTags.add(row.getValue().getAsString());
          }
        }
      }
    }
    List<JsonArray> areas = new ArrayList<JsonArray>();
    addArea(request, areas);
    if (request.has("areas") && request.get("areas").isJsonObject()) {
      for (Map.Entry<String, JsonElement> area : request.getAsJsonObject("areas").entrySet()) {
        if (area.getValue().isJsonObject()) {
          addArea(area.getValue().getAsJsonObject(), areas);
        }
      }
    }
    for (JsonArray area : areas) {
      for (JsonElement unit : area) {
        if (unit.isJsonObject() && unit.getAsJsonObject().has("name")
            && unit.getAsJsonObject().get("name").isJsonPrimitive()) {
          usedNames.add(unit.getAsJsonObject().get("name").getAsString());
        }
      }
    }
    List<PackedColumnSpecification> specs = new ArrayList<PackedColumnSpecification>();
    for (JsonElement element : selected.getAsJsonArray()) {
      if (!element.isJsonObject() || !element.getAsJsonObject().keySet().equals(FIELDS)) {
        throw new IllegalArgumentException("Supply exactly these packed column fields: " + FIELDS);
      }
      JsonObject col = element.getAsJsonObject();
      String name = string(col.get("name"));
      String tag = string(col.get("tag"));
      if (!usedNames.add(name) || !usedTags.add(tag) || !col.get("stages").isJsonArray()) {
        throw new IllegalArgumentException("Packed column names and tags must be unique, and stages must be an array");
      }
      List<String> stages = new ArrayList<String>();
      int areaIndex = -1;
      for (JsonElement entry : col.getAsJsonArray("stages")) {
        String stage = string(entry);
        int index = stageArea(stage, areas);
        if ((areaIndex >= 0 && index != areaIndex) || !usedStages.add(stage)) {
          throw new IllegalArgumentException(
              "Stage must belong to one column in the same area and be untagged and unexcluded: " + stage);
        }
        areaIndex = index;
        stages.add(stage);
      }
      specs.add(new PackedColumnSpecification(name, tag, stages, string(col.get("packingPreset")), number(col, "hetpM"),
          number(col, "designFloodFraction"), number(col, "endAllowanceM"), number(col, "designFlowFactor")));
    }
    return specs;
  }

  /**
   * Adds the unit definitions of a process area.
   *
   * @param area process area object
   * @param areas destination
   */
  private static void addArea(JsonObject area, List<JsonArray> areas) {
    if (area.has("process") && area.get("process").isJsonArray()) {
      areas.add(area.getAsJsonArray("process"));
    }
  }

  /**
   * Finds an unambiguous equilibrium stage in the process definition.
   *
   * @param stage model equipment name
   * @param areas areas in definition order
   * @return area index of the named stage
   */
  private static int stageArea(String stage, List<JsonArray> areas) {
    int found = -1;
    for (int i = 0; i < areas.size(); i++) {
      for (JsonElement item : areas.get(i)) {
        if (!item.isJsonObject()) {
          continue;
        }
        JsonObject unit = item.getAsJsonObject();
        if (unit.has("name") && unit.get("name").isJsonPrimitive() && stage.equals(unit.get("name").getAsString())) {
          if (found >= 0 || !unit.has("type") || !unit.get("type").isJsonPrimitive()
              || !"Separator".equalsIgnoreCase(unit.get("type").getAsString())) {
            throw new IllegalArgumentException("Packed column stage must identify one two-phase Separator: " + stage);
          }
          found = i;
        }
      }
    }
    if (found < 0) {
      throw new IllegalArgumentException("Unknown packed column stage: " + stage);
    }
    return found;
  }

  /**
   * Reads a nonempty literal string.
   *
   * @param field input value
   * @return literal text
   */
  private static String string(JsonElement field) {
    if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString() || field.getAsString().trim().isEmpty()) {
      throw new IllegalArgumentException(
          "Packed column names, tags, stages and packing presets must be nonempty strings");
    }
    return field.getAsString();
  }

  /**
   * Reads one explicit numeric design basis.
   *
   * @param column packed column object
   * @param key basis parameter
   * @return parameter value
   */
  private static double number(JsonObject column, String key) {
    JsonElement value = column.get(key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new IllegalArgumentException(key + " must be numeric");
    }
    return value.getAsDouble();
  }
}
