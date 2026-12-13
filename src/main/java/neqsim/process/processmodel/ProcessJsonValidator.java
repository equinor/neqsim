package neqsim.process.processmodel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Validates JSON process definitions before building/running simulations. */
public final class ProcessJsonValidator {
  private ProcessJsonValidator() {
  }

  public static ValidationReport validate(String json) {
    ValidationReport report = new ValidationReport();
    if (json == null || json.trim().isEmpty()) {
      report.addError("JSON input is null or empty");
      return report;
    }

    JsonObject root;
    try {
      root = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception ex) {
      report.addError("JSON parse error: " + ex.getMessage());
      return report;
    }

    if (root.has("areas") && root.get("areas").isJsonObject()) {
      validateAreas(report, root.getAsJsonObject("areas"));
      return report;
    }

    if (!root.has("process") || !root.get("process").isJsonArray()) {
      report.addError("Missing required 'process' array");
      return report;
    }

    validateProcessObject(report, root, "root");
    return report;
  }

  /**
   * Validates all named areas in a ProcessModel JSON object.
   *
   * @param report validation report to populate
   * @param areas areas object keyed by area name
   */
  private static void validateAreas(ValidationReport report, JsonObject areas) {
    for (Map.Entry<String, JsonElement> entry : areas.entrySet()) {
      if (!entry.getValue().isJsonObject()) {
        report.addError("areas." + entry.getKey() + " must be a JSON object");
        continue;
      }
      JsonObject area = entry.getValue().getAsJsonObject();
      if (!area.has("process") || !area.get("process").isJsonArray()) {
        report.addError("areas." + entry.getKey() + " is missing required 'process' array");
        continue;
      }
      validateProcessObject(report, area, "areas." + entry.getKey());
    }
  }

  /**
   * Validates one ProcessSystem JSON object.
   *
   * @param report validation report to populate
   * @param root process-system JSON object containing a process array
   * @param context context label used in messages
   */
  private static void validateProcessObject(ValidationReport report, JsonObject root, String context) {
    validateFluids(report, root, context);
    JsonArray process = root.getAsJsonArray("process");
    Set<String> names = new HashSet<String>();
    Set<String> validRefs = new HashSet<String>();

    for (int i = 0; i < process.size(); i++) {
      JsonObject unit = process.get(i).getAsJsonObject();
      String type = getString(unit, "type");
      String name = getString(unit, "name");

      if (type == null || type.trim().isEmpty()) {
        report.addError(context + ".process[" + i + "] is missing required field 'type'");
      }
      if (name == null || name.trim().isEmpty()) {
        report.addError(context + ".process[" + i + "] is missing required field 'name'");
        name = "unnamed_" + i;
      }
      if (names.contains(name)) {
        report.addError(context + " has duplicate unit name: '" + name + "'");
      }
      names.add(name);
      validRefs.add(name);
      validRefs.add(name + ".out");
      validRefs.add(name + ".outStream");
      validRefs.add(name + ".outlet");
      validRefs.add(name + ".outlet0");
      validRefs.add(name + ".outlet1");
      validRefs.add(name + ".hx0");
      validRefs.add(name + ".hx1");
      if (("MultiStreamHeatExchanger".equalsIgnoreCase(type) || "MultiStreamHeatExchanger2".equalsIgnoreCase(type)
          || "LNGHeatExchanger".equalsIgnoreCase(type)) && unit.has("inlets") && unit.get("inlets").isJsonArray()) {
        for (int side = 2; side < unit.getAsJsonArray("inlets").size(); side++) {
          validRefs.add(name + ".hx" + side);
          validRefs.add(name + ".outlet" + side);
        }
      }

      validRefs.add(name + ".gas");
      validRefs.add(name + ".gasOut");
      validRefs.add(name + ".liquidOut");
      validRefs.add(name + ".liquid");
      validRefs.add(name + ".oilOut");
      validRefs.add(name + ".oil");
      validRefs.add(name + ".waterOut");
      validRefs.add(name + ".water");
      validRefs.add(name + ".gasOutStream");
      validRefs.add(name + ".liquidOutStream");
      validRefs.add(name + ".split0");
      validRefs.add(name + ".split1");
      validRefs.add(name + ".splitStream_0");
      validRefs.add(name + ".splitStream_1");
    }

    for (int i = 0; i < process.size(); i++) {
      JsonObject unit = process.get(i).getAsJsonObject();
      validateReferenceField(report, validRefs, unit, context, i, "inlet");
      if (unit.has("inlets") && unit.get("inlets").isJsonArray()) {
        JsonArray inlets = unit.getAsJsonArray("inlets");
        for (int j = 0; j < inlets.size(); j++) {
          String ref = inlets.get(j).getAsString();
          if (!validRefs.contains(ref)) {
            report
                .addWarning(context + ".process[" + i + "].inlets[" + j + "] references unknown stream '" + ref + "'");
          }
        }
      }
      if (unit.has("streams") && unit.get("streams").isJsonObject()) {
        JsonObject streams = unit.getAsJsonObject("streams");
        for (Map.Entry<String, JsonElement> e : streams.entrySet()) {
          if (e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isString()) {
            String ref = e.getValue().getAsString();
            if (isLikelyInputKey(e.getKey()) && !validRefs.contains(ref)) {
              report.addWarning(
                  context + ".process[" + i + "].streams." + e.getKey() + " references unknown stream '" + ref + "'");
            }
          }
        }
      }
    }
  }

  /**
   * Checks default and named fluid definitions before building a process. Embedded E300 checks cover source
   * exclusivity, shape, byte limit and checksum. Deck parsing remains the responsibility of the builder.
   *
   * @param root parsed process or area definition
   * @return validation errors for the fluid definitions
   */
  public static ValidationReport validateFluidSources(JsonObject root) {
    ValidationReport report = new ValidationReport();
    if (root == null) {
      report.addError("Missing process definition");
    } else {
      validateFluids(report, root, "root");
    }
    return report;
  }

  /** Validates only the portable E300 envelope, leaving existing fluid fields backward compatible. */
  private static void validateFluids(ValidationReport report, JsonObject root, String context) {
    if (root.has("fluid")) {
      validateFluid(report, root.get("fluid"), context + ".fluid");
    }
    if (root.has("fluids") && root.get("fluids").isJsonObject()) {
      for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("fluids").entrySet()) {
        validateFluid(report, entry.getValue(), context + ".fluids." + entry.getKey());
      }
    }
  }

  /** Checks an embedded deck before the builder allocates a thermodynamic system. */
  private static void validateFluid(ValidationReport report, JsonElement value, String context) {
    if (!value.isJsonObject()) {
      report.addError(context + " must be a JSON object");
      return;
    }
    JsonObject fluid = value.getAsJsonObject();
    if (!fluid.has("e300")) {
      return;
    }
    if (fluid.has("e300FilePath")) {
      report.addError(context + " must choose one E300 source: e300 or e300FilePath");
    }
    JsonElement valueAsset = fluid.get("e300");
    if (!valueAsset.isJsonObject()) {
      report.addError(context + ".e300 must be an object with text and sha256");
      return;
    }
    JsonObject asset = valueAsset.getAsJsonObject();
    if (asset.size() != 2 || !asset.has("text") || !asset.has("sha256") || !asset.get("text").isJsonPrimitive()
        || !asset.get("text").getAsJsonPrimitive().isString() || !asset.get("sha256").isJsonPrimitive()
        || !asset.get("sha256").getAsJsonPrimitive().isString()) {
      report.addError(context + ".e300 requires exactly string fields text and sha256");
      return;
    }
    byte[] bytes = asset.get("text").getAsString().getBytes(StandardCharsets.UTF_8);
    if (bytes.length == 0 || bytes.length > 2 * 1024 * 1024) {
      report.addError(context + ".e300.text must contain 1 to 2097152 UTF-8 bytes");
      return;
    }
    String expected = asset.get("sha256").getAsString();
    if (!expected.matches("[0-9a-f]{64}")) {
      report.addError(context + ".e300.sha256 must be 64 lowercase hexadecimal characters");
      return;
    }
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
      StringBuilder actual = new StringBuilder(64);
      for (byte item : digest) {
        actual.append(Character.forDigit((item >>> 4) & 0x0f, 16));
        actual.append(Character.forDigit(item & 0x0f, 16));
      }
      if (!expected.contentEquals(actual)) {
        report.addError(context + ".e300.sha256 does not match e300.text UTF-8 bytes");
      }
    } catch (NoSuchAlgorithmException ex) {
      report.addError(context + ".e300 SHA-256 is unavailable");
    }
  }

  private static void validateReferenceField(ValidationReport report, Set<String> validRefs, JsonObject unit,
      String context, int idx, String key) {
    if (unit.has(key) && unit.get(key).isJsonPrimitive() && unit.get(key).getAsJsonPrimitive().isString()) {
      String ref = unit.get(key).getAsString();
      if (!validRefs.contains(ref)) {
        report.addWarning(context + ".process[" + idx + "]." + key + " references unknown stream '" + ref + "'");
      }
    }
  }

  private static boolean isLikelyInputKey(String key) {
    String k = key.toLowerCase();
    return k.contains("inlet") || "in".equals(k) || "feed".equals(k);
  }

  private static String getString(JsonObject obj, String key) {
    if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) {
      return null;
    }
    return obj.get(key).getAsString();
  }

  public static final class ValidationReport {
    private final List<String> errors = new ArrayList<String>();
    private final List<String> warnings = new ArrayList<String>();

    public boolean isValid() {
      return errors.isEmpty();
    }

    public List<String> getErrors() {
      return errors;
    }

    public List<String> getWarnings() {
      return warnings;
    }

    public int getErrorCount() {
      return errors.size();
    }

    public int getWarningCount() {
      return warnings.size();
    }

    public void addError(String error) {
      errors.add(error);
    }

    public void addWarning(String warning) {
      warnings.add(warning);
    }
  }
}
