package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Reports what a dynamic run does with an antiSurgeSystems block.
 *
 * <p>
 * The block binds equipment names and checks a design in the steady-state solve. It does not move a recycle valve
 * during the transient. A surgeMargin loop in controlPhilosophy does that. This class therefore looks for a compressor
 * that has a block but no such loop, and says that the run has no surge protection for it.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicAntiSurge {
  /** Utility class. */
  private DynamicAntiSurge() {
  }

  /**
   * Copies a block that stands beside processJson into the process definition, where the steady-state solve reads it.
   *
   * @param input dynamic request
   * @param definition process definition, changed in place
   * @return true when the definition was changed
   */
  static boolean moveIntoDefinition(JsonObject input, JsonObject definition) {
    if (definition.has("antiSurgeSystems")) {
      DynamicInput.antiSurgeSystems(definition);
      if (input.has("antiSurgeSystems")) {
        throw new DynamicInput.InvalidField("antiSurgeSystems is given both beside and inside processJson",
            "Give antiSurgeSystems once, inside processJson.");
      }
      return false;
    }
    if (!input.has("antiSurgeSystems") || definition.has("areas")) {
      return false;
    }
    definition.add("antiSurgeSystems", input.get("antiSurgeSystems"));
    return true;
  }

  /**
   * Adds the binding result to the reply, with a warning for each problem.
   *
   * @param definition solved process definition
   * @param steadyState reply of the steady-state solve
   * @param data dynamic result
   * @param warnings receives the problems
   */
  static void addResults(JsonObject definition, JsonObject steadyState, JsonObject data, JsonArray warnings) {
    if (!definition.has("antiSurgeSystems") || definition.getAsJsonArray("antiSurgeSystems").size() == 0) {
      return;
    }
    Set<String> controlled = controlledCompressors(definition);
    Set<String> unprotected = new LinkedHashSet<String>();
    for (JsonElement system : definition.getAsJsonArray("antiSurgeSystems")) {
      for (String compressor : compressors(system)) {
        if (!controlled.contains(compressor)) {
          unprotected.add(compressor);
        }
      }
    }
    if (!unprotected.isEmpty()) {
      warnings.add("antiSurgeSystems does not act in a dynamic run. This run has no surge protection for "
          + String.join(", ", unprotected) + ". "
          + (definition.has("areas") ? "Use a single process area and add" : "Add")
          + " a controlPhilosophy loop with measurement surgeMargin, the compressor as source and the recycle valve as "
          + "actuator.");
    }
    JsonObject result = new JsonObject();
    result.addProperty("appliedInTransient", false);
    if (steadyState.has("antiSurgeSystems") && steadyState.get("antiSurgeSystems").isJsonObject()) {
      JsonObject binding = steadyState.getAsJsonObject("antiSurgeSystems");
      result.add("steadyStateBinding", binding);
      addBindingErrors(binding, warnings);
    }
    data.add("antiSurgeSystems", result);
  }

  /**
   * Finds the compressors with an automatic surge margin loop.
   *
   * @param definition process definition
   * @return compressor names
   */
  private static Set<String> controlledCompressors(JsonObject definition) {
    Set<String> names = new HashSet<String>();
    if (!definition.has("controlPhilosophy") || !definition.getAsJsonObject("controlPhilosophy").has("loops")) {
      return names;
    }
    for (JsonElement element : definition.getAsJsonObject("controlPhilosophy").getAsJsonArray("loops")) {
      JsonObject loop = element.getAsJsonObject();
      boolean manual = loop.has("mode") && "MANUAL".equals(loop.get("mode").getAsString());
      if (!manual && "surgeMargin".equals(loop.get("measurement").getAsString())) {
        names.add(loop.get("source").getAsString());
      }
    }
    return names;
  }

  /**
   * Lists the compressors of one system. A system without a readable stage is listed by its own name.
   *
   * @param element submitted system
   * @return names for the warning
   */
  private static Set<String> compressors(JsonElement element) {
    Set<String> names = new LinkedHashSet<String>();
    JsonObject system = element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
    if (system.has("stages") && system.get("stages").isJsonArray()) {
      for (JsonElement stage : system.getAsJsonArray("stages")) {
        if (stage.isJsonObject() && isText(stage.getAsJsonObject(), "compressor")) {
          names.add(stage.getAsJsonObject().get("compressor").getAsString());
        }
      }
    }
    if (names.isEmpty()) {
      names.add(isText(system, "name") ? system.get("name").getAsString() : "an unnamed system");
    }
    return names;
  }

  /**
   * Tells whether a field holds a single value.
   *
   * @param object object with the field
   * @param key field name
   * @return true for a text or a number
   */
  private static boolean isText(JsonObject object, String key) {
    return object.has(key) && object.get(key).isJsonPrimitive();
  }

  /**
   * Repeats each binding error, for example a valve name that does not exist.
   *
   * @param binding binding report of the steady-state solve
   * @param warnings receives the errors
   */
  private static void addBindingErrors(JsonObject binding, JsonArray warnings) {
    for (JsonElement element : binding.getAsJsonArray("systems")) {
      JsonObject system = element.getAsJsonObject();
      addError(system, warnings);
      if (system.has("stages")) {
        for (JsonElement stage : system.getAsJsonArray("stages")) {
          addError(stage.getAsJsonObject(), warnings);
        }
      }
    }
  }

  /**
   * Adds the error of one system or stage, if it has one.
   *
   * @param report system or stage report
   * @param warnings receives the error
   */
  private static void addError(JsonObject report, JsonArray warnings) {
    if (report.has("error")) {
      warnings.add("antiSurgeSystems, " + report.get("name").getAsString() + ": " + report.get("error").getAsString());
    }
  }
}
