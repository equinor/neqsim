package neqsim.mcp.runners;

import java.util.Map;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Two forms of the input for runFlash, runBatch, getPropertyTable and getPhaseEnvelope.
 *
 * <p>
 * The MCP tools take flat arguments, such as {@code "temperature": 25, "temperatureUnit": "C", "eos": "SRK"}. The
 * runners use {@code "temperature": {"value": 25, "unit": "C"}, "model": "SRK"}. The runners accept both forms, so that
 * a number is never read in another unit than the one that was given.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class FlatArguments {

  /**
   * Utility class.
   */
  private FlatArguments() {
  }

  /**
   * Converts the input of a runner to the arguments of its MCP tool, which has no argument for the mixing rule or the
   * properties to show.
   *
   * @param runnerInput input of the runner
   * @return arguments of the tool
   */
  public static JsonObject fromRunnerInput(String runnerInput) {
    JsonObject arguments = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : JsonParser.parseString(runnerInput).getAsJsonObject().entrySet()) {
      String name = entry.getKey();
      JsonElement value = entry.getValue();
      if ("mixingRule".equals(name) || "properties".equals(name)) {
        continue;
      }
      if ("model".equals(name)) {
        arguments.add("eos", value);
      } else if (value.isJsonObject() && value.getAsJsonObject().has("value")) {
        boolean fixed = name.startsWith("fixed");
        arguments.add(fixed ? "fixedValue" : name, value.getAsJsonObject().get("value"));
        arguments.add(fixed ? "fixedUnit" : name + "Unit", value.getAsJsonObject().get("unit"));
      } else {
        arguments.add(name, value);
      }
    }
    return arguments;
  }

  /**
   * Converts flat arguments to the input of a runner. Input that is already in this form stays the same.
   *
   * @param input input in one of the two forms
   * @return input of the runner
   */
  public static JsonObject toRunnerInput(JsonObject input) {
    if (!input.has("components")) {
      return input;
    }
    JsonObject result = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : input.entrySet()) {
      String name = entry.getKey();
      JsonElement value = entry.getValue();
      String unit = "fixedValue".equals(name) ? "fixedUnit" : name + "Unit";
      if ("eos".equals(name) && !input.has("model")) {
        result.add("model", value);
      } else if (input.has(unit) && value.isJsonPrimitive()) {
        JsonObject quantity = new JsonObject();
        quantity.add("value", value);
        quantity.add("unit", input.get(unit));
        result.add("fixedValue".equals(name) ? fixedName(input) : name, quantity);
      } else {
        result.add(name, value);
      }
    }
    return result;
  }

  /**
   * Names the condition that a property table keeps constant.
   *
   * @param input flat arguments of getPropertyTable
   * @return field name of the runner
   */
  private static String fixedName(JsonObject input) {
    boolean temperatureSweep = input.has("sweep") && "temperature".equalsIgnoreCase(input.get("sweep").getAsString());
    return temperatureSweep ? "fixedPressure" : "fixedTemperature";
  }
}
