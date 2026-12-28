package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Applies a bounded set of operating-point changes to a private copy of a process definition. No simulation, fluid
 * import, filesystem access or reflective setters are involved.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ModelPropertyPatch {
  /** Private candidate, never published while changes are being checked. */
  private final JsonObject definition;
  /** One name index per addressed area. */
  private final Map<String, Map<String, JsonObject>> areas = new HashMap<>();
  /** Already changed properties, by area and unit. */
  private final Set<String> targets = new HashSet<>();
  /** Small reviewable receipt, without fluid data. */
  private final JsonArray changes = new JsonArray();

  /**
   * Parses a private working copy.
   *
   * @param source registered process definition
   */
  ModelPropertyPatch(String source) {
    definition = JsonParser.parseString(source).getAsJsonObject();
  }

  /**
   * Checks the complete batch before returning any candidate.
   *
   * @param request patch command
   * @return normalized before and after values
   */
  JsonArray apply(JsonObject request) {
    fields(request, "action", "modelId", "baseRevision", "preview", "changes");
    if (!request.has("changes") || !request.get("changes").isJsonArray()) {
      throw new IllegalArgumentException("Provide a changes array");
    }
    JsonArray batch = request.getAsJsonArray("changes");
    if (batch.size() == 0 || batch.size() > 100) {
      throw new IllegalArgumentException("Provide 1 to 100 changes");
    }
    for (int i = 0; i < batch.size(); i++) {
      try {
        if (!batch.get(i).isJsonObject()) {
          throw new IllegalArgumentException("Expected a change object");
        }
        edit(batch.get(i).getAsJsonObject());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("changes[" + i + "]: " + e.getMessage(), e);
      }
    }
    return changes;
  }

  /**
   * Serializes the candidate without dropping explicit JSON nulls.
   *
   * @return complete revised definition
   */
  String serialize() {
    return definition.toString();
  }

  /**
   * Rejects misspelled options instead of silently ignoring them.
   *
   * @param object command or change
   * @param allowed supported field names
   */
  private static void fields(JsonObject object, String... allowed) {
    for (String key : object.keySet()) {
      if (!Arrays.asList(allowed).contains(key)) {
        throw new IllegalArgumentException("Unexpected field " + key);
      }
    }
  }

  /**
   * Reads a literal name, preventing ambiguous targets.
   *
   * @param object input object
   * @param key required field
   * @return nonempty text
   */
  private static String name(JsonObject object, String key) {
    JsonElement value = object.get(key);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
        || value.getAsString().trim().isEmpty() || value.getAsString().indexOf(0) >= 0) {
      throw new IllegalArgumentException("Expected nonempty " + key);
    }
    return value.getAsString();
  }

  /**
   * Indexes the selected area only once per request.
   *
   * @param area area key or empty for a single process
   * @return unit name index
   */
  private Map<String, JsonObject> index(String area) {
    JsonObject source = definition;
    if (!area.isEmpty()) {
      JsonElement all = definition.get("areas");
      if (!all.isJsonObject() || !all.getAsJsonObject().has(area) || !all.getAsJsonObject().get(area).isJsonObject()) {
        throw new IllegalArgumentException("Unknown area");
      }
      source = all.getAsJsonObject().getAsJsonObject(area);
    }
    JsonElement units = source.get("process");
    if (units != null && units.isJsonObject()) {
      units = units.getAsJsonObject().get("equipment");
    }
    if (units == null || !units.isJsonArray()) {
      throw new IllegalArgumentException("Expected process array or process.equipment");
    }
    Map<String, JsonObject> result = new HashMap<>();
    for (JsonElement unit : units.getAsJsonArray()) {
      if (!unit.isJsonObject() || result.put(name(unit.getAsJsonObject(), "name"), unit.getAsJsonObject()) != null) {
        throw new IllegalArgumentException("Expected uniquely named equipment");
      }
    }
    return result;
  }

  /**
   * Replaces an existing typed setting in the candidate.
   *
   * @param change one equipment property replacement
   */
  private void edit(JsonObject change) {
    fields(change, "area", "unit", "property", "value");
    if (definition.has("areas") != change.has("area")) {
      throw new IllegalArgumentException("Specify area only for multi-area models, where it is mandatory");
    }
    String area = change.has("area") ? name(change, "area") : "";
    String unit = name(change, "unit");
    String property = name(change, "property");
    JsonObject equipment = areas.computeIfAbsent(area, this::index).get(unit);
    if (equipment == null || !equipment.has("properties") || !equipment.get("properties").isJsonObject()
        || equipment.has(property)) {
      throw new IllegalArgumentException("Expected one named unit with an unambiguous properties block");
    }
    if (!targets.add(area + '\0' + unit + '\0' + property)) {
      throw new IllegalArgumentException("Duplicate change target");
    }
    JsonObject properties = equipment.getAsJsonObject("properties");
    JsonElement before = properties.get(property);
    JsonElement after = change.get("value");
    if (before == null || after == null) {
      throw new IllegalArgumentException("Provide value for an existing property");
    }
    String type = name(equipment, "type");
    String oldUnit = validate(type, property, before);
    if (!oldUnit.equals(validate(type, property, after))) {
      throw new IllegalArgumentException("Keep the existing unit of measure");
    }
    JsonObject receipt = change.deepCopy();
    receipt.remove("value");
    receipt.add("before", before);
    receipt.add("after", after);
    changes.add(receipt);
    properties.add(property, after);
  }

  /**
   * Checks supported canonical numeric settings and their engineering units.
   *
   * @param type equipment type
   * @param property property key
   * @param value existing or replacement value
   * @return unit of measure, or empty for a fraction
   */
  private static String validate(String type, String property, JsonElement value) {
    if ("Compressor".equals(type) && "isentropicEfficiency".equals(property)) {
      double efficiency = number(value);
      if (efficiency > 0 && efficiency <= 1) {
        return "";
      }
      throw new IllegalArgumentException("Efficiency must be in (0, 1]");
    }
    if (!value.isJsonArray() || value.getAsJsonArray().size() != 2) {
      throw new IllegalArgumentException("Expected [number, unit]");
    }
    JsonArray pair = value.getAsJsonArray();
    double amount = number(pair.get(0));
    if (!pair.get(1).isJsonPrimitive() || !pair.get(1).getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException("Expected a unit string");
    }
    String unit = pair.get(1).getAsString();
    boolean stream = "Stream".equals(type);
    if (stream && "flowRate".equals(property) && "kg/hr".equals(unit) && amount >= 0) {
      return unit;
    }
    boolean pressure = stream && "pressure".equals(property)
        || ("ThrottlingValve".equals(type) || "Compressor".equals(type)) && "outletPressure".equals(property);
    if (pressure && "bara".equals(unit) && amount > 0) {
      return unit;
    }
    boolean temperature = stream && "temperature".equals(property)
        || ("Heater".equals(type) || "Cooler".equals(type)) && "outletTemperature".equals(property);
    if (temperature && ("K".equals(unit) && amount > 0 || "C".equals(unit) && amount > -273.15)) {
      return unit;
    }
    throw new IllegalArgumentException("Unsupported property, unit or value for " + type + "." + property);
  }

  /**
   * Reads a finite JSON number without string coercion.
   *
   * @param value JSON scalar
   * @return finite value
   */
  private static double number(JsonElement value) {
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException("Expected a finite number");
    }
    return value.getAsDouble();
  }
}
