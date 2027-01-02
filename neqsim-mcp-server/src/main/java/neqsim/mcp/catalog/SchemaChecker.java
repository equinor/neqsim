package neqsim.mcp.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Minimal JSON Schema (draft 2020-12 subset) checker for the input contracts in {@link SchemaCatalog}.
 *
 * <p>
 * Supports the keywords the catalog actually uses: {@code type}, {@code required}, {@code properties}, {@code items},
 * {@code enum}, {@code const}, {@code minimum}, {@code maximum}, {@code exclusiveMinimum}, {@code exclusiveMaximum},
 * {@code minItems}, {@code maxItems}, {@code additionalProperties}, {@code allOf}, {@code anyOf}, {@code oneOf},
 * {@code not} and {@code if}/{@code then}. Unknown keywords are ignored, so a schema that uses richer features still
 * yields a best-effort check rather than an exception. The purpose is pre-flight feedback to an agent: every violation
 * is returned as a human-readable message with a JSON-pointer-like path.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SchemaChecker {

  /**
   * Prevents instantiation of this utility class.
   */
  private SchemaChecker() {
  }

  /**
   * Checks an instance against a tool input schema from {@link SchemaCatalog}.
   *
   * @param toolName snake_case tool name, e.g. {@code run_relief}
   * @param instance JSON instance to check
   * @return violation messages; empty when the instance satisfies the schema subset, or when no schema exists
   */
  public static List<String> checkToolInput(String toolName, JsonElement instance) {
    String schemaJson = SchemaCatalog.getSchema(toolName, "input");
    List<String> violations = new ArrayList<String>();
    if (schemaJson == null) {
      return violations;
    }
    check(JsonParser.parseString(schemaJson), instance, "$", violations);
    return violations;
  }

  /**
   * Recursively checks an instance against a schema node.
   *
   * @param schema schema node
   * @param instance instance node
   * @param path JSON-pointer-like path of the instance node, used in messages
   * @param violations mutable list receiving violation messages
   */
  public static void check(JsonElement schema, JsonElement instance, String path, List<String> violations) {
    if (schema == null || !schema.isJsonObject()) {
      return;
    }
    JsonObject s = schema.getAsJsonObject();

    if (s.has("type") && !typeMatches(s.get("type"), instance)) {
      violations.add(path + " must be of type " + s.get("type") + " but was " + describe(instance));
      return;
    }
    if (s.has("const") && !s.get("const").equals(instance)) {
      violations.add(path + " must equal " + s.get("const"));
    }
    if (s.has("enum") && s.get("enum").isJsonArray() && !s.getAsJsonArray("enum").contains(instance)) {
      violations.add(path + " must be one of " + s.get("enum") + " but was " + instance);
    }

    checkNumberLimits(s, instance, path, violations);

    if (instance != null && instance.isJsonObject()) {
      JsonObject obj = instance.getAsJsonObject();
      if (s.has("required")) {
        for (JsonElement req : s.getAsJsonArray("required")) {
          if (!obj.has(req.getAsString())) {
            violations.add(path + " is missing required field '" + req.getAsString() + "'");
          }
        }
      }
      if (s.has("properties")) {
        for (Map.Entry<String, JsonElement> entry : s.getAsJsonObject("properties").entrySet()) {
          if (obj.has(entry.getKey())) {
            check(entry.getValue(), obj.get(entry.getKey()), path + "." + entry.getKey(), violations);
          }
        }
      }
      checkAdditionalProperties(s, obj, path, violations);
    }

    if (instance != null && instance.isJsonArray()) {
      JsonArray arr = instance.getAsJsonArray();
      if (s.has("minItems") && arr.size() < s.get("minItems").getAsInt()) {
        violations.add(path + " must have at least " + s.get("minItems").getAsInt() + " item(s)");
      }
      if (s.has("maxItems") && arr.size() > s.get("maxItems").getAsInt()) {
        violations.add(path + " must have at most " + s.get("maxItems").getAsInt() + " item(s)");
      }
      if (s.has("items")) {
        for (int i = 0; i < arr.size(); i++) {
          check(s.get("items"), arr.get(i), path + "[" + i + "]", violations);
        }
      }
    }

    if (s.has("allOf")) {
      for (JsonElement sub : s.getAsJsonArray("allOf")) {
        check(sub, instance, path, violations);
      }
    }
    if (s.has("if") && s.has("then") && satisfies(s.get("if"), instance)) {
      check(s.get("then"), instance, path, violations);
    }
    // Without this check, an input with an action also matches the alternative that forbids one.
    if (s.has("not") && satisfies(s.get("not"), instance)) {
      violations.add(path + " must not satisfy " + s.get("not"));
    }
    if (s.has("anyOf")) {
      int matches = countMatches(s.getAsJsonArray("anyOf"), instance);
      if (matches == 0) {
        violations.add(path + " must satisfy at least one of: " + summarize(s.getAsJsonArray("anyOf")));
      }
    }
    if (s.has("oneOf")) {
      int matches = countMatches(s.getAsJsonArray("oneOf"), instance);
      if (matches != 1) {
        violations.add(path + " must satisfy exactly one of: " + summarize(s.getAsJsonArray("oneOf")) + " (matched "
            + matches + ")");
      }
    }
  }

  /**
   * Checks a number against {@code minimum}, {@code maximum} and the two exclusive limits. Other values are skipped.
   *
   * @param schema schema node
   * @param instance instance node
   * @param path path of the instance node, used in messages
   * @param violations mutable list receiving violation messages
   */
  private static void checkNumberLimits(JsonObject schema, JsonElement instance, String path, List<String> violations) {
    if (instance == null || !instance.isJsonPrimitive() || !instance.getAsJsonPrimitive().isNumber()) {
      return;
    }
    // The comparisons are written so that NaN, which is above and below nothing, breaks every limit.
    double value = instance.getAsDouble();
    if (schema.has("minimum") && !(value >= schema.get("minimum").getAsDouble())) {
      violations.add(path + " must be at least " + schema.get("minimum") + " but was " + instance);
    }
    if (schema.has("maximum") && !(value <= schema.get("maximum").getAsDouble())) {
      violations.add(path + " must be at most " + schema.get("maximum") + " but was " + instance);
    }
    if (schema.has("exclusiveMinimum") && !(value > schema.get("exclusiveMinimum").getAsDouble())) {
      violations.add(path + " must be above " + schema.get("exclusiveMinimum") + " but was " + instance);
    }
    if (schema.has("exclusiveMaximum") && !(value < schema.get("exclusiveMaximum").getAsDouble())) {
      violations.add(path + " must be below " + schema.get("exclusiveMaximum") + " but was " + instance);
    }
  }

  /**
   * Checks the fields that are not listed in {@code properties}. They are refused when {@code additionalProperties} is
   * false, and checked one by one when it is a schema, for example that every component amount is a number.
   *
   * @param schema schema node
   * @param instance instance object
   * @param path path of the instance node, used in messages
   * @param violations mutable list receiving violation messages
   */
  private static void checkAdditionalProperties(JsonObject schema, JsonObject instance, String path,
      List<String> violations) {
    JsonElement rule = schema.get("additionalProperties");
    if (rule == null) {
      return;
    }
    JsonObject listed = schema.has("properties") ? schema.getAsJsonObject("properties") : new JsonObject();
    boolean refused = rule.isJsonPrimitive() && !rule.getAsBoolean();
    for (Map.Entry<String, JsonElement> entry : instance.entrySet()) {
      if (listed.has(entry.getKey())) {
        continue;
      }
      if (refused) {
        String similar = FieldNames.similar(entry.getKey(), listed.keySet());
        violations.add(path + " has the unknown field '" + entry.getKey() + "'"
            + (similar == null ? "" : ". Did you mean '" + similar + "'?"));
      } else {
        check(rule, entry.getValue(), path + "." + entry.getKey(), violations);
      }
    }
  }

  /**
   * Tests whether an instance satisfies a schema node without recording violations.
   *
   * @param schema schema node
   * @param instance instance node
   * @return true when no violation is produced
   */
  private static boolean satisfies(JsonElement schema, JsonElement instance) {
    List<String> scratch = new ArrayList<String>();
    check(schema, instance, "$", scratch);
    return scratch.isEmpty();
  }

  /**
   * Counts how many alternatives an instance satisfies.
   *
   * @param alternatives schema alternatives
   * @param instance instance node
   * @return number of satisfied alternatives
   */
  private static int countMatches(JsonArray alternatives, JsonElement instance) {
    int matches = 0;
    for (JsonElement alt : alternatives) {
      if (satisfies(alt, instance)) {
        matches++;
      }
    }
    return matches;
  }

  /**
   * Summarizes alternatives as their required-field lists for a compact message.
   *
   * @param alternatives schema alternatives
   * @return human-readable summary
   */
  private static String summarize(JsonArray alternatives) {
    List<String> parts = new ArrayList<String>();
    for (JsonElement alt : alternatives) {
      if (alt.isJsonObject() && alt.getAsJsonObject().has("required")) {
        parts.add(alt.getAsJsonObject().get("required").toString());
      } else {
        parts.add(alt.toString());
      }
    }
    return String.join(" | ", parts);
  }

  /**
   * Checks the JSON Schema {@code type} keyword.
   *
   * @param type schema type (string or array of strings)
   * @param instance instance node
   * @return true when the instance has one of the listed types
   */
  private static boolean typeMatches(JsonElement type, JsonElement instance) {
    if (type.isJsonArray()) {
      for (JsonElement t : type.getAsJsonArray()) {
        if (typeMatches(t, instance)) {
          return true;
        }
      }
      return false;
    }
    String t = type.getAsString();
    if (instance == null || instance.isJsonNull()) {
      return "null".equals(t);
    }
    switch (t) {
    case "null":
      return false; // The null instance case was handled above.
    case "object":
      return instance.isJsonObject();
    case "array":
      return instance.isJsonArray();
    case "string":
      return instance.isJsonPrimitive() && instance.getAsJsonPrimitive().isString();
    case "boolean":
      return instance.isJsonPrimitive() && instance.getAsJsonPrimitive().isBoolean();
    case "number":
      return instance.isJsonPrimitive() && instance.getAsJsonPrimitive().isNumber();
    case "integer":
      return instance.isJsonPrimitive() && instance.getAsJsonPrimitive().isNumber()
          && instance.getAsDouble() == Math.rint(instance.getAsDouble());
    default:
      return true;
    }
  }

  /**
   * Describes the JSON type of an instance for messages.
   *
   * @param instance instance node
   * @return type name
   */
  private static String describe(JsonElement instance) {
    if (instance == null || instance.isJsonNull()) {
      return "null";
    }
    if (instance.isJsonObject()) {
      return "object";
    }
    if (instance.isJsonArray()) {
      return "array";
    }
    if (instance.getAsJsonPrimitive().isString()) {
      return "string";
    }
    if (instance.getAsJsonPrimitive().isBoolean()) {
      return "boolean";
    }
    return "number";
  }
}
