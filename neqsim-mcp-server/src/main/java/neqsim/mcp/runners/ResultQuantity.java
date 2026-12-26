package neqsim.mcp.runners;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Reads temperatures, pressures and other numbers from tool results.
 *
 * <p>
 * The tools write the same quantity in different ways: {@code "outletPressure": 50.0}, {@code "pressureDrop_bara": 2.1}
 * and {@code "outlet pressure": {"value": "50.0", "unit": "bara"}}. Names are compared without case, spaces and
 * underscores. Temperatures are returned in degrees Celsius and pressures in bara.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ResultQuantity {

  /** Parts of a response that are not results: input, provenance, and curves of a phase diagram. */
  private static final Set<String> NOT_RESULTS = Set.of("processDefinition", "pythonScript", "provenance", "drawio",
      "autoValidation", "validation", "envelope", "phaseEnvelope", "points", "dewPoints", "bubblePoints");

  /** Units that can end a field name. */
  private static final Set<String> UNIT_SUFFIXES = Set.of("bara", "barg", "bar", "kpa", "mpa", "pa", "psia", "c", "k",
      "f");

  /** Private constructor for utility class. */
  private ResultQuantity() {
  }

  /**
   * Kinds of quantities, with the unit that a plain number is taken to have.
   */
  enum Kind {
    /** Temperature in degrees Celsius. */
    TEMPERATURE("C"),
    /** Pressure in bara, or a pressure difference in bar. */
    PRESSURE("bara"),
    /** Any other number, without conversion. */
    NUMBER("");

    /** Unit of a number without a unit. */
    private final String defaultUnit;

    /**
     * Creates a kind.
     *
     * @param defaultUnit unit of a number without a unit
     */
    Kind(String defaultUnit) {
      this.defaultUnit = defaultUnit;
    }
  }

  /**
   * Removes the parts that are not results, and the copy of the results that the response envelope adds.
   *
   * @param response tool response
   * @return the parts to check
   */
  static JsonObject resultsOf(JsonObject response) {
    boolean dataIsCopy = false;
    if (response.has("data") && response.get("data").isJsonObject()) {
      dataIsCopy = response.getAsJsonObject("data").entrySet().stream()
          .allMatch(entry -> entry.getValue().equals(response.get(entry.getKey())));
    }
    JsonObject results = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : response.entrySet()) {
      if (!NOT_RESULTS.contains(entry.getKey()) && !(dataIsCopy && "data".equals(entry.getKey()))) {
        results.add(entry.getKey(), entry.getValue());
      }
    }
    return results;
  }

  /**
   * Finds the first value of a quantity.
   *
   * @param section part of a result
   * @param kind kind of quantity
   * @param names accepted names in order of preference, without a unit
   * @return the value in the unit of the kind, or null when it is not there
   */
  static Double find(JsonObject section, Kind kind, String... names) {
    Map<String, Double> values = findAll(section, kind, names);
    return values.isEmpty() ? null : values.values().iterator().next();
  }

  /**
   * Finds all values of a quantity.
   *
   * @param section part of a result
   * @param kind kind of quantity
   * @param names accepted names in order of preference, without a unit
   * @return values in the unit of the kind, by their place in the result
   */
  static Map<String, Double> findAll(JsonObject section, Kind kind, String... names) {
    Map<String, Double> values = new LinkedHashMap<>();
    for (String name : names) {
      collect(section, "", kind, name.toLowerCase(Locale.ROOT), values);
    }
    return values;
  }

  /**
   * Searches an element and everything in it.
   *
   * @param element element to search
   * @param path place of the element in the result
   * @param kind kind of quantity
   * @param name accepted name in lower case
   * @param values receives the values
   */
  private static void collect(JsonElement element, String path, Kind kind, String name, Map<String, Double> values) {
    if (element.isJsonArray()) {
      JsonArray array = element.getAsJsonArray();
      for (int i = 0; i < array.size(); i++) {
        collect(array.get(i), path + "[" + i + "]", kind, name, values);
      }
    } else if (element.isJsonObject()) {
      for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
        if (NOT_RESULTS.contains(entry.getKey())) {
          continue;
        }
        String place = path.isEmpty() ? entry.getKey() : path + "." + entry.getKey();
        Double value = read(entry.getKey(), entry.getValue(), kind, name);
        if (value != null) {
          values.put(place, value);
        } else {
          collect(entry.getValue(), place, kind, name, values);
        }
      }
    }
  }

  /**
   * Reads a field when it has the accepted name.
   *
   * @param key field name in the result
   * @param element field value
   * @param kind kind of quantity
   * @param name accepted name in lower case
   * @return value in the unit of the kind, or null
   */
  private static Double read(String key, JsonElement element, Kind kind, String name) {
    String plain = key.toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "");
    String unit;
    if (plain.equals(name)) {
      unit = kind.defaultUnit;
    } else if (kind != Kind.NUMBER && plain.startsWith(name)
        && UNIT_SUFFIXES.contains(plain.substring(name.length()))) {
      unit = plain.substring(name.length());
    } else {
      return null;
    }
    JsonElement number = element;
    if (element.isJsonObject()) {
      JsonObject quantity = element.getAsJsonObject();
      number = quantity.get("value");
      if (quantity.has("unit") && quantity.get("unit").isJsonPrimitive()) {
        unit = quantity.get("unit").getAsString();
      }
    }
    Double value = number(number);
    return value == null || kind == Kind.NUMBER ? value : convert(value, unit, kind, name.contains("drop"));
  }

  /**
   * Reads a number that may be written as text.
   *
   * @param element JSON element, or null
   * @return the finite number, or null when it is not one
   */
  static Double number(JsonElement element) {
    if (element == null || !element.isJsonPrimitive() || element.getAsJsonPrimitive().isBoolean()) {
      return null;
    }
    try {
      double number = Double.parseDouble(element.getAsString());
      return Double.isFinite(number) ? Double.valueOf(number) : null;
    } catch (NumberFormatException ex) {
      return null;
    }
  }

  /**
   * Converts a temperature to degrees Celsius or a pressure to bara.
   *
   * @param value number
   * @param unit unit of the number
   * @param kind kind of quantity
   * @param difference true for a pressure difference, where gauge and absolute are the same
   * @return converted value, or null for an unknown unit
   */
  private static Double convert(double value, String unit, Kind kind, boolean difference) {
    String key = unit.toLowerCase(Locale.ROOT);
    if (kind == Kind.TEMPERATURE) {
      switch (key) {
      case "c":
        return value;
      case "k":
        return value - 273.15;
      case "f":
        return (value - 32.0) / 1.8;
      default:
        return null;
      }
    }
    switch (key) {
    case "bara":
    case "bar":
      return value;
    case "barg":
      return difference ? value : value + 1.01325;
    case "pa":
      return value * 1.0e-5;
    case "kpa":
      return value * 1.0e-2;
    case "mpa":
      return value * 10.0;
    case "psia":
      return value * 0.0689476;
    default:
      return null;
    }
  }
}
