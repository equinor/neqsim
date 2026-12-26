package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import neqsim.util.unit.PowerUnit;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Checks how a {@link FlowsheetStudy} request is written, before the first trial is calculated.
 *
 * <p>
 * A limit that the study does not understand must stop the study. If it was ignored, a product that breaks its
 * specification would be reported as feasible. The check therefore refuses every field name it does not know, every
 * limit that is not a number and every unit that can not be converted. The message names the entry and the allowed
 * fields.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class FlowsheetStudyRequest {
  /** Marks a constraint that is only read and has no limit. */
  static final String READ_ONLY = "readOnly";

  /** Field names used by the study and its records. The input schema in the catalog lists the same names. */
  private static final List<String> STUDY_FIELDS = Arrays.asList("model", "algorithm", "variables", "constraints",
      "objective", "utilities", "specification", "name", "description");
  private static final List<String> VARIABLE_FIELDS = Arrays.asList("path", "min", "max", "points", "unit", "name",
      "description");
  private static final List<String> CONSTRAINT_FIELDS = Arrays.asList("path", "method", "outletIndex", "pressureBara",
      "unit", "min", "max", READ_ONLY, "name", "description");
  private static final List<String> OBJECTIVE_FIELDS = Arrays.asList("path", "method", "outletIndex", "pressureBara",
      "unit", "weight", "priceKey", "name", "description");

  /** Unit of the value that each measurement method returns. A ratio has an empty unit. */
  private static final Map<String, String> METHOD_UNITS = methodUnits();

  /** Largest number of typing errors in a field name for which another name is suggested. */
  private static final int MAX_TYPING_ERRORS = 2;

  /** Utility class. */
  private FlowsheetStudyRequest() {
  }

  /**
   * Lists the measurement methods with their units.
   *
   * @return unit for each method name
   */
  private static Map<String, String> methodUnits() {
    Map<String, String> units = new LinkedHashMap<String, String>();
    units.put("shaftKW", "kW");
    units.put("pressureRatio", "");
    units.put("dischargeC", "C");
    units.put("dutyKW", "kW");
    units.put("reboilerKW", "kW");
    units.put("TVP37_8Bara", "bara");
    units.put("VPCR4_37_8Bara", "bara");
    units.put("CCT_C", "C");
    units.put("CCB_bara", "bara");
    units.put("ISO6976_WI_MJ_m3_0_15", "MJ/m3");
    units.put("CO2_molPct", "mol%");
    units.put("flowKgHr", "kg/hr");
    units.put("HCdew_C", "C");
    units.put("waterDew_C", "C");
    return Collections.unmodifiableMap(units);
  }

  /**
   * Checks field names, limits and units of a complete request.
   *
   * @param study study definition
   * @throws IllegalArgumentException if a part of the request would be ignored or can not be used
   */
  static void validate(JsonObject study) {
    checkFields("study", study, STUDY_FIELDS);
    for (Entry entry : entries(study, "variables")) {
      checkFields(entry.label, entry.spec, VARIABLE_FIELDS);
    }
    for (Entry entry : entries(study, "constraints")) {
      checkFields(entry.label, entry.spec, CONSTRAINT_FIELDS);
      checkMeasurement(entry);
      checkLimits(entry);
    }
    for (Entry entry : entries(study, "objective")) {
      checkFields(entry.label, entry.spec, OBJECTIVE_FIELDS);
      checkMeasurement(entry);
      checkObjectiveScale(entry);
    }
  }

  /**
   * Tells whether at least one constraint has a limit.
   *
   * @param study validated study definition
   * @return false if feasibility says nothing about the products
   */
  static boolean hasLimit(JsonObject study) {
    for (Entry entry : entries(study, "constraints")) {
      if (entry.spec.has("min") || entry.spec.has("max")) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gives the unit in which a measurement, its limits and its slack are reported.
   *
   * @param spec validated constraint or objective term
   * @return requested unit, else the unit of the method. Empty for a ratio
   */
  static String reportedUnit(JsonObject spec) {
    return spec.has("unit") ? spec.get("unit").getAsString() : METHOD_UNITS.get(spec.get("method").getAsString());
  }

  /**
   * Converts a value from the fixed unit of its method to the requested unit.
   *
   * @param spec constraint or objective term with a method
   * @param value value in the unit of the method
   * @return value in the requested unit, unchanged if no unit is given
   * @throws IllegalArgumentException if the unit does not fit the method
   */
  static double toReportedUnit(JsonObject spec, double value) {
    String method = spec.get("method").getAsString();
    String from = METHOD_UNITS.get(method);
    String to = reportedUnit(spec);
    if (to.equals(from)) {
      return value;
    }
    try {
      switch (from) {
      case "bara":
        return PressureUnit.convert(value, from, to);
      case "C":
        return TemperatureUnit.convert(value, from, to);
      case "kW":
        return PowerUnit.convert(value, from, to);
      default:
        throw new IllegalArgumentException("No conversion");
      }
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("Unit '" + to + "' can not be used with method " + method + ", which gives "
          + (from.isEmpty() ? "a ratio without unit" : from), ex);
    }
  }

  /**
   * Refuses unknown field names, so that a misspelled limit is not lost.
   *
   * @param label name of the record in messages
   * @param spec record to check
   * @param allowed field names that the study uses
   */
  private static void checkFields(String label, JsonObject spec, List<String> allowed) {
    for (String field : spec.keySet()) {
      if (!allowed.contains(field)) {
        String similar = similarField(field, allowed);
        throw new IllegalArgumentException("Unknown field '" + field + "' in " + label
            + (similar == null ? ". " : ". Did you mean '" + similar + "'? ") + "Allowed fields: "
            + String.join(", ", allowed));
      }
    }
  }

  /**
   * Finds the allowed field that was probably meant.
   *
   * <p>
   * First choice is the same name in other letter case, then a name where one starts with the other, such as
   * {@code maximum} and {@code max}, then a name with at most two typing errors.
   * </p>
   *
   * @param field unknown field name
   * @param allowed field names that the study uses
   * @return similar allowed name, or null
   */
  private static String similarField(String field, List<String> allowed) {
    String written = field.toLowerCase(Locale.ROOT);
    for (String candidate : allowed) {
      if (candidate.equalsIgnoreCase(field)) {
        return candidate;
      }
    }
    for (String candidate : allowed) {
      String name = candidate.toLowerCase(Locale.ROOT);
      if (written.length() > MAX_TYPING_ERRORS && (written.startsWith(name) || name.startsWith(written))) {
        return candidate;
      }
    }
    String closest = null;
    // A short name such as "min" is two typing errors from many other words. Require that most letters agree.
    int fewestErrors = Math.min(MAX_TYPING_ERRORS, (written.length() - 1) / 2) + 1;
    for (String candidate : allowed) {
      int errors = typingErrors(written, candidate.toLowerCase(Locale.ROOT));
      if (errors < fewestErrors) {
        fewestErrors = errors;
        closest = candidate;
      }
    }
    return closest;
  }

  /**
   * Counts the inserted, deleted and replaced letters between two words (Levenshtein distance).
   *
   * @param first first word
   * @param second second word
   * @return number of single-letter changes
   */
  private static int typingErrors(String first, String second) {
    int[] previous = new int[second.length() + 1];
    for (int j = 0; j <= second.length(); j++) {
      previous[j] = j;
    }
    for (int i = 1; i <= first.length(); i++) {
      int[] current = new int[second.length() + 1];
      current[0] = i;
      for (int j = 1; j <= second.length(); j++) {
        int replaced = previous[j - 1] + (first.charAt(i - 1) == second.charAt(j - 1) ? 0 : 1);
        current[j] = Math.min(replaced, 1 + Math.min(previous[j], current[j - 1]));
      }
      previous = current;
    }
    return previous[second.length()];
  }

  /**
   * Checks that a constraint or objective term says what to read and in which unit.
   *
   * @param entry constraint or objective term
   */
  private static void checkMeasurement(Entry entry) {
    JsonObject spec = entry.spec;
    requireText(entry, "path");
    if (spec.has("unit")) {
      requireText(entry, "unit");
    }
    if (!spec.has("method")) {
      if (!spec.has("unit")) {
        throw new IllegalArgumentException("Give a method, or a variable path with a unit, in " + entry.label);
      }
      return;
    }
    requireText(entry, "method");
    String method = spec.get("method").getAsString();
    if (!METHOD_UNITS.containsKey(method)) {
      throw new IllegalArgumentException("Unknown method '" + method + "' in " + entry.label + ". Allowed methods: "
          + String.join(", ", METHOD_UNITS.keySet()));
    }
    checkSamplingPoint(entry, method);
    try {
      toReportedUnit(spec, 1.0);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(ex.getMessage() + ", in " + entry.label, ex);
    }
  }

  /**
   * Checks the outlet number and the pressure at which a dew point is read.
   *
   * @param entry constraint or objective term
   * @param method measurement method
   */
  private static void checkSamplingPoint(Entry entry, String method) {
    if (entry.spec.has("outletIndex")) {
      requireNumber(entry, "outletIndex");
      double index = entry.spec.get("outletIndex").getAsDouble();
      if (index < 0 || index != Math.rint(index)) {
        throw new IllegalArgumentException("outletIndex must be 0, 1, 2 ... in " + entry.label);
      }
    }
    boolean isDewPoint = "HCdew_C".equals(method) || "waterDew_C".equals(method);
    if (isDewPoint) {
      requireNumber(entry, "pressureBara");
      if (entry.spec.get("pressureBara").getAsDouble() <= 0) {
        throw new IllegalArgumentException("pressureBara must be positive in " + entry.label);
      }
    } else if (entry.spec.has("pressureBara")) {
      throw new IllegalArgumentException("pressureBara has no effect on method " + method + " in " + entry.label);
    }
  }

  /**
   * Checks that a constraint has a usable limit, or is marked as a readback.
   *
   * @param entry constraint
   */
  private static void checkLimits(Entry entry) {
    JsonObject spec = entry.spec;
    boolean hasMinimum = spec.has("min");
    boolean hasMaximum = spec.has("max");
    boolean readOnly = isReadOnly(entry);
    if (readOnly && (hasMinimum || hasMaximum)) {
      throw new IllegalArgumentException("Use either " + READ_ONLY + " or a limit in " + entry.label);
    }
    if (!readOnly && !hasMinimum && !hasMaximum) {
      throw new IllegalArgumentException("Give min or max as a number in " + entry.label + ", or \"" + READ_ONLY
          + "\": true to read the value without a limit");
    }
    if (hasMinimum) {
      requireNumber(entry, "min");
    }
    if (hasMaximum) {
      requireNumber(entry, "max");
    }
    if (hasMinimum && hasMaximum && spec.get("min").getAsDouble() > spec.get("max").getAsDouble()) {
      throw new IllegalArgumentException("No value can meet the limits, min " + spec.get("min") + " is above max "
          + spec.get("max") + " in " + entry.label);
    }
  }

  /**
   * Reads the marker for a value without a limit.
   *
   * @param entry constraint
   * @return true if the value is only read
   */
  private static boolean isReadOnly(Entry entry) {
    JsonElement marker = entry.spec.get(READ_ONLY);
    if (marker == null) {
      return false;
    }
    if (!marker.isJsonPrimitive() || !marker.getAsJsonPrimitive().isBoolean()) {
      throw new IllegalArgumentException(READ_ONLY + " must be true or false in " + entry.label);
    }
    return marker.getAsBoolean();
  }

  /**
   * Checks that the scale of an objective term is clear.
   *
   * <p>
   * Weights and prices apply to the unit of the method, for example a price per kWh. Another unit is refused, because
   * it is not clear whether the weight belongs to it.
   * </p>
   *
   * @param entry objective term
   */
  private static void checkObjectiveScale(Entry entry) {
    JsonObject spec = entry.spec;
    if (spec.has("weight") == spec.has("priceKey")) {
      throw new IllegalArgumentException("Give either weight or priceKey in " + entry.label);
    }
    if (spec.has("weight")) {
      requireNumber(entry, "weight");
    } else {
      requireText(entry, "priceKey");
    }
    if (spec.has("method")) {
      String unit = METHOD_UNITS.get(spec.get("method").getAsString());
      if (!unit.equals(reportedUnit(spec))) {
        throw new IllegalArgumentException(
            "The weight or price applies to the unit of the method. Use " + unit + " in " + entry.label);
      }
    }
  }

  /**
   * Requires a field with text.
   *
   * @param entry record to check
   * @param field field name
   */
  private static void requireText(Entry entry, String field) {
    JsonElement value = entry.spec.get(field);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
        || value.getAsString().trim().isEmpty()) {
      throw new IllegalArgumentException(field + " must be a text in " + entry.label);
    }
  }

  /**
   * Requires a field with a finite number. A number written as text is refused.
   *
   * @param entry record to check
   * @param field field name
   */
  private static void requireNumber(Entry entry, String field) {
    JsonElement value = entry.spec.get(field);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(field + " must be a finite number in " + entry.label + ", got " + value);
    }
  }

  /**
   * Lists the records of an optional collection with a label for messages.
   *
   * @param study study definition
   * @param collection field name of the collection
   * @return records, empty if the collection is missing
   */
  private static List<Entry> entries(JsonObject study, String collection) {
    if (!study.has(collection)) {
      return Collections.emptyList();
    }
    if (!study.get(collection).isJsonArray()) {
      throw new IllegalArgumentException(collection + " must be a list of objects");
    }
    JsonArray specs = study.getAsJsonArray(collection);
    List<Entry> entries = new ArrayList<Entry>();
    for (int i = 0; i < specs.size(); i++) {
      if (!specs.get(i).isJsonObject()) {
        throw new IllegalArgumentException(collection + "[" + i + "] must be an object");
      }
      entries.add(new Entry(collection + "[" + i + "]", specs.get(i).getAsJsonObject()));
    }
    return entries;
  }

  /** One record of the request with its position. */
  private static final class Entry {
    private final String label;
    private final JsonObject spec;

    /**
     * Stores a record and names it by position and path.
     *
     * @param position position in the request, for example {@code constraints[0]}
     * @param spec record
     */
    private Entry(String position, JsonObject spec) {
      JsonElement path = spec.get("path");
      this.label = path == null || !path.isJsonPrimitive() ? position : position + " (" + path.getAsString() + ")";
      this.spec = spec;
    }
  }
}
