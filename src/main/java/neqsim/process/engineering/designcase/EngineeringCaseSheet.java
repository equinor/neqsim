package neqsim.process.engineering.designcase;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Immutable, evidence-bearing inputs for a single-area JSON process definition. Resolve before construction to choose
 * named fluids, including embedded E300 definitions, without mutating a live process or the base topology. The result
 * goes directly to the existing process builder or runner. Approval fields record producer assertions and do not confer
 * approval. See the engineering design case guide for the supported fields.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class EngineeringCaseSheet {
  private final JsonObject sheet;

  /**
   * Captures the original input values, units and provenance. Each target and field may occur only once.
   *
   * @param definition caseId and inputs with target, field, value, source, revision, assumed and approval
   * @throws IllegalArgumentException if the input list or evidence is missing or ambiguous
   */
  public EngineeringCaseSheet(JsonObject definition) {
    if (definition == null || definition.size() != 2 || !definition.has("inputs")
        || !definition.get("inputs").isJsonArray() || definition.getAsJsonArray("inputs").size() == 0) {
      throw new IllegalArgumentException("Expected caseId and nonempty inputs");
    }
    sheet = definition.deepCopy();
    text(sheet, "caseId");
    Map<String, Set<String>> seen = new LinkedHashMap<>();
    for (JsonElement item : sheet.getAsJsonArray("inputs")) {
      if (!item.isJsonObject()) {
        throw new IllegalArgumentException("Each case input must be an object");
      }
      JsonObject input = item.getAsJsonObject();
      String target = text(input, "target");
      String field = text(input, "field");
      text(input, "source");
      text(input, "revision");
      text(input, "approval");
      if (input.size() != 7 || !input.has("value") || input.get("value").isJsonNull() || !input.has("assumed")
          || !input.get("assumed").isJsonPrimitive() || !input.getAsJsonPrimitive("assumed").isBoolean()) {
        throw new IllegalArgumentException(target + "." + field + " requires a value, evidence and boolean assumed");
      }
      if (!seen.computeIfAbsent(target, key -> new HashSet<>()).add(field)) {
        throw new IllegalArgumentException("Duplicate specification " + target + "." + field);
      }
    }
  }

  /**
   * Gets the case key used in engineering evidence and case-local runtime mappings.
   *
   * @return explicit case identifier
   */
  public String getCaseId() {
    return text(sheet, "caseId");
  }

  /**
   * Returns a detached copy for evidence retention alongside the resolved model.
   *
   * @return original case and provenance, with units as supplied
   */
  public JsonObject toJsonObject() {
    return sheet.deepCopy();
  }

  /**
   * Resolves only explicitly supported fields on named equipment. A change replaces the same baseline field.
   * Alternative constraints are rejected rather than applied in an arbitrary order.
   *
   * @param topology canonical single-area model with a process array
   * @return independent builder input without case metadata
   * @throws IllegalArgumentException for invalid dimensions, references or conflicting specifications
   */
  public JsonObject resolve(JsonObject topology) {
    if (topology == null || topology.has("areas") || topology.has("interAreaLinks") || !topology.has("process")
        || !topology.get("process").isJsonArray()) {
      throw new IllegalArgumentException("Expected a single-area process array");
    }
    JsonObject model = topology.deepCopy();
    Map<String, JsonObject> units = new LinkedHashMap<>();
    for (JsonElement item : model.getAsJsonArray("process")) {
      if (!item.isJsonObject()) {
        throw new IllegalArgumentException("Expected a process unit");
      }
      JsonObject unit = item.getAsJsonObject();
      String name = text(unit, "name");
      text(unit, "type");
      if (units.put(name, unit) != null) {
        throw new IllegalArgumentException("Duplicate unit " + name);
      }
    }
    for (JsonElement item : sheet.getAsJsonArray("inputs")) {
      JsonObject input = item.getAsJsonObject();
      String name = text(input, "target");
      String field = text(input, "field");
      try {
        JsonObject unit = units.get(name);
        if (unit == null) {
          throw new IllegalArgumentException("Unknown target");
        }
        apply(model, units, unit, field, input);
      } catch (IllegalArgumentException ex) {
        throw new IllegalArgumentException(getCaseId() + ": " + name + "." + field + ": " + ex.getMessage(), ex);
      }
    }
    return model;
  }

  /**
   * Applies one specification without invoking equipment setters or reading external fluid resources.
   *
   * @param model detached canonical definition
   * @param units complete name index including forward references
   * @param unit target unit
   * @param field supported case parameter
   * @param input evidence-bearing input
   */
  private static void apply(JsonObject model, Map<String, JsonObject> units, JsonObject unit, String field,
      JsonObject input) {
    String type = text(unit, "type");
    if (unit.has("properties") && !unit.get("properties").isJsonObject()) {
      throw new IllegalArgumentException("Expected properties object");
    }
    JsonObject properties = unit.has("properties") ? unit.getAsJsonObject("properties") : new JsonObject();
    switch (field) {
    case "fluidRef":
      requireOneOf(type, "Stream");
      reject(unit, "inlet", "inlets");
      String ref = text(input, "value");
      if (!model.has("fluids") || !model.get("fluids").isJsonObject() || !model.getAsJsonObject("fluids").has(ref)
          || !model.getAsJsonObject("fluids").get(ref).isJsonObject()) {
        throw new IllegalArgumentException("Unknown named fluid " + ref);
      }
      reject(unit, "composition");
      reject(properties, "composition");
      unit.addProperty("fluidRef", ref);
      return;
    case "inletPhase":
      requireOneOf(type, "Cooler", "Heater", "ThrottlingValve", "Compressor", "Separator", "ThreePhaseSeparator");
      reject(model, "connections");
      selectPhase(units, unit, text(input, "value"));
      return;
    case "tear":
      requireOneOf(type, "Recycle");
      reject(model, "connections");
      bindTear(units, unit, text(input, "value"));
      return;
    case "flowRate":
    case "pressure":
    case "temperature":
      requireOneOf(type, "Stream");
      reject(unit, "inlet", "inlets");
      break;
    case "outTemperature":
      requireOneOf(type, "Cooler", "Heater");
      reject(properties, "outletTemperature", "duty", "energyInput", "dT");
      break;
    case "outletPressure":
      requireOneOf(type, "ThrottlingValve", "Compressor");
      reject(properties, "deltaPressure", "pressure", "power", "compressionRatio", "isCalcOutPressure");
      break;
    case "deltaPressure":
      requireOneOf(type, "ThrottlingValve");
      reject(properties, "outletPressure", "pressure", "isCalcOutPressure");
      break;
    case "tolerance":
      requireOneOf(type, "Recycle");
      reject(properties, "flowTolerance", "pressureTolerance", "temperatureTolerance", "compositionTolerance");
      break;
    case "maxIterations":
      requireOneOf(type, "Recycle");
      break;
    default:
      throw new IllegalArgumentException("Unsupported case field");
    }
    properties.add(field, quantity(field, input.get("value")));
    unit.add("properties", properties);
  }

  /**
   * Confirms an existing tear, or assigns an unused seed stream when the loop already consumes the recycle outlet. A
   * stream feeding other equipment must never be repurposed as the numerical return.
   *
   * @param units indexed topology
   * @param recycle recycle definition
   * @param tear stream identifier
   */
  private static void bindTear(Map<String, JsonObject> units, JsonObject recycle, String tear) {
    JsonObject stream = units.get(tear);
    if (stream == null || !"Stream".equals(text(stream, "type")) || tear.contains(".")) {
      throw new IllegalArgumentException("Expected a named tear Stream");
    }
    reject(stream, "inlet", "inlets");
    if (recycle.has("outlet")) {
      if (!tear.equals(text(recycle, "outlet"))) {
        throw new IllegalArgumentException("Cannot replace a connected tear");
      }
      return;
    }
    String port = text(recycle, "name") + ".outlet";
    boolean connected = false;
    for (JsonObject unit : units.values()) {
      JsonArray references = new JsonArray();
      if (unit.has("inlet")) {
        references.add(unit.get("inlet"));
      }
      if (unit.has("inlets")) {
        if (!unit.get("inlets").isJsonArray()) {
          throw new IllegalArgumentException("Invalid inlet list");
        }
        references.addAll(unit.getAsJsonArray("inlets"));
      }
      if (unit.has("outlet") && tear.equals(text(unit, "outlet"))) {
        throw new IllegalArgumentException("Tear already assigned");
      }
      for (JsonElement reference : references) {
        if (!reference.isJsonPrimitive() || !reference.getAsJsonPrimitive().isString()) {
          throw new IllegalArgumentException("Expected a stream reference");
        }
        String name = reference.getAsString();
        if (name.equals(tear) || name.startsWith(tear + ".")) {
          throw new IllegalArgumentException("Cannot replace a connected feed with a tear");
        }
        connected |= unit != recycle && name.equals(port);
      }
    }
    if (!connected) {
      throw new IllegalArgumentException("Expected an existing consumer of " + port);
    }
    recycle.addProperty("outlet", tear);
  }

  /**
   * Selects a physical outlet on the existing upstream separator, never a different upstream unit.
   *
   * @param units indexed topology
   * @param unit downstream consumer
   * @param phase gas, liquid, oil or water
   */
  private static void selectPhase(Map<String, JsonObject> units, JsonObject unit, String phase) {
    reject(unit, "inlets");
    String inlet = text(unit, "inlet");
    int dot = inlet.lastIndexOf('.');
    String source = dot < 0 ? inlet : inlet.substring(0, dot);
    if (source.indexOf('.') >= 0 || (dot >= 0 && units.containsKey(inlet))) {
      throw new IllegalArgumentException("Ambiguous separator reference " + inlet);
    }
    JsonObject separator = units.get(source);
    if (separator == null) {
      throw new IllegalArgumentException("Unknown separator " + source);
    }
    String type = text(separator, "type");
    requireOneOf(type, "Separator", "ThreePhaseSeparator");
    if ("Separator".equals(type)) {
      requireOneOf(phase, "gas", "liquid");
    } else {
      requireOneOf(phase, "gas", "oil", "water");
    }
    unit.addProperty("inlet", source + "." + phase + "Out");
  }

  /**
   * Converts quantities using NeqSim's unit conventions. Differential pressure never receives a gauge offset. Recycle
   * tolerance is the existing scalar solver parameter and has no physical unit conversion.
   *
   * @param field canonical property name
   * @param quantity numeric value and unit
   * @return canonical setter input
   */
  private static JsonElement quantity(String field, JsonElement quantity) {
    if (!quantity.isJsonArray() || quantity.getAsJsonArray().size() != 2) {
      throw new IllegalArgumentException("Expected [number, unit]");
    }
    JsonArray pair = quantity.getAsJsonArray();
    if (!pair.get(0).isJsonPrimitive() || !pair.get(0).getAsJsonPrimitive().isNumber() || !pair.get(1).isJsonPrimitive()
        || !pair.get(1).getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException("Expected [number, unit]");
    }
    double value = pair.get(0).getAsDouble();
    String unit = pair.get(1).getAsString();
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Nonfinite value");
    }
    switch (field) {
    case "flowRate":
      requireOneOf(unit, "kg/sec", "kg/hr", "kg/min", "kg/day");
      if (value < 0) {
        throw new IllegalArgumentException("Negative mass flow");
      }
      return pair.deepCopy();
    case "temperature":
    case "outTemperature":
      value = TemperatureUnit.convert(value, unit, "K");
      unit = "K";
      break;
    case "pressure":
    case "outletPressure":
      value = PressureUnit.convert(value, unit, "bara");
      unit = "bara";
      break;
    case "deltaPressure":
      value = PressureUnit.convertDifference(value, unit, "bara");
      unit = "bara";
      break;
    default:
      requireOneOf(unit, "1");
      if (value <= 0) {
        throw new IllegalArgumentException("Nonpositive solver setting");
      }
      if ("maxIterations".equals(field)) {
        if (value != Math.rint(value) || value > Integer.MAX_VALUE) {
          throw new IllegalArgumentException("Expected integer iteration count");
        }
        return new JsonPrimitive((int) value);
      }
      return new JsonPrimitive(value);
    }
    if (!Double.isFinite(value) || value <= 0) {
      throw new IllegalArgumentException("Expected positive absolute state or pressure drop");
    }
    JsonArray result = new JsonArray();
    result.add(value);
    result.add(unit);
    return result;
  }

  /**
   * Checks for a competing constraint.
   *
   * @param object target definition
   * @param keys incompatible keys
   */
  private static void reject(JsonObject object, String... keys) {
    for (String key : keys) {
      if (object.has(key)) {
        throw new IllegalArgumentException("Conflicting specification " + key);
      }
    }
  }

  /**
   * Restricts equipment, port and unit choices to tested names.
   *
   * @param value supplied token
   * @param allowed supported tokens
   */
  private static void requireOneOf(String value, String... allowed) {
    for (String token : allowed) {
      if (token.equals(value)) {
        return;
      }
    }
    throw new IllegalArgumentException("Unsupported selection " + value);
  }

  /**
   * Reads a required identifier without silently normalizing it to another key.
   *
   * @param object containing object
   * @param key required member
   * @return nonblank text
   */
  private static String text(JsonObject object, String key) {
    JsonElement value = object.get(key);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
        || value.getAsString().trim().isEmpty()) {
      throw new IllegalArgumentException("Expected nonblank text for " + key);
    }
    return value.getAsString();
  }
}
