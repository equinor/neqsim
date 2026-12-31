package neqsim.mcp.runners;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Sizes the valves of automatic control loops and reports how each loop behaved in a dynamic run.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DynamicLoops {
  /** Valve opening in percent at the steady flow, for a controlled valve without a given opening or size. */
  static final double DESIGN_OPENING = 50.0;
  /** Number of steps in a row with a fully open valve that gives a warning. */
  private static final int SATURATED_STEPS = 5;
  /** Largest accepted end deviation of a controlled pressure, as a fraction of the set point. */
  private static final double PRESSURE_TOLERANCE = 0.01;
  /** Largest accepted end deviation of a controlled level, as a fraction of the vessel. */
  private static final double LEVEL_TOLERANCE = 0.05;

  /** Controllers indexed by tag. */
  private final Map<String, ControllerDeviceInterface> controllers;
  /** Valves bound to controllers, indexed by loop tag. */
  private final Map<String, ThrottlingValve> valves = new LinkedHashMap<>();
  /** Loop specifications indexed by controller tag. */
  private final Map<String, JsonObject> loops = new LinkedHashMap<>();
  /** Consecutive fully open step counts for each loop. */
  private final Map<String, Integer> openSteps = new HashMap<>();
  /** Longest fully open step count observed for each loop. */
  private final Map<String, Integer> longestOpen = new HashMap<>();
  /** Whether loops were inferred rather than explicitly configured. */
  private final boolean inferred;

  /**
   * Connects each controller to its valve, and sizes the valves of automatic loops that have no size.
   *
   * @param process initialized process with controllers
   * @param controllers controllers by tag
   * @param definition process JSON, where a given opening, Cv or Kv is kept
   */
  DynamicLoops(ProcessSystem process, Map<String, ControllerDeviceInterface> controllers, JsonObject definition) {
    this.controllers = controllers;
    this.inferred = !definition.has("controlPhilosophy");
    for (Map.Entry<String, ControllerDeviceInterface> entry : controllers.entrySet()) {
      JsonObject loop = new JsonObject();
      loop.addProperty("tag", entry.getKey());
      loops.put(entry.getKey(), loop);
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit instanceof ThrottlingValve && unit.getController() == entry.getValue()) {
          ThrottlingValve valve = (ThrottlingValve) unit;
          valves.put(entry.getKey(), valve);
          loop.addProperty("valve", valve.getName());
          if (inferred && !hasSize(definition, valve.getName())
              && valve.getInletStream().getFlowRate("kg/hr") > 1.0e-6) {
            valve.setPercentValveOpening(DESIGN_OPENING);
            valve.setValveKvSet(false);
            valve.run(UUID.randomUUID());
            loop.addProperty("sizing",
                String.format(Locale.ROOT,
                    "No opening or Cv was given. The valve is sized for %.0f %% opening at the steady flow.",
                    DESIGN_OPENING));
          }
          loop.addProperty("valveCv", valve.getCv());
        }
      }
    }
  }

  /**
   * Refuses two valves that take gas or liquid from the same stream.
   *
   * <p>
   * In a dynamic run each valve writes its own flow to its inlet stream. With two valves on one stream only the last
   * one counts, and the other flow is lost from the balance.
   * </p>
   *
   * @param process process to check
   */
  static void requireOneValvePerStream(ProcessSystem process) {
    Map<StreamInterface, String> users = new java.util.IdentityHashMap<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ThrottlingValve && ((ThrottlingValve) unit).getInletStream() != null) {
        String other = users.put(((ThrottlingValve) unit).getInletStream(), unit.getName());
        if (other != null) {
          throw new IllegalArgumentException("Valves " + other + " and " + unit.getName()
              + " have the same inlet stream. In a dynamic run only the flow of one of them would count. Add a Splitter, "
              + "and connect each valve to its own outlet of the splitter.");
        }
      }
    }
  }

  /**
   * Looks for an opening or a flow coefficient in the definition of a valve.
   *
   * @param definition process JSON
   * @param name valve name
   * @return true when the user has given the opening or the size
   */
  private static boolean hasSize(JsonObject definition, String name) {
    JsonElement units = definition.get("process");
    if (units == null || !units.isJsonArray()) {
      return true;
    }
    for (JsonElement element : units.getAsJsonArray()) {
      JsonObject unit = element.getAsJsonObject();
      if (unit.has("name") && name.equals(unit.get("name").getAsString())) {
        return namesSize(unit) || (unit.has("properties") && unit.get("properties").isJsonObject()
            && namesSize(unit.getAsJsonObject("properties")));
      }
    }
    return true;
  }

  /**
   * Looks for a size among the fields of one object.
   *
   * @param object unit or its properties
   * @return true when a field gives an opening, Cv or Kv, or a group with valve data
   */
  private static boolean namesSize(JsonObject object) {
    for (String key : object.keySet()) {
      String field = key.toLowerCase(Locale.ROOT);
      if (field.contains("opening") || field.contains("sizing") || field.startsWith("cv") || field.startsWith("kv")
          || field.endsWith("cv") || field.endsWith("kv")) {
        return true;
      }
    }
    return false;
  }

  /** Samples all loops, first for the start and then after each step. */
  void record() {
    for (Map.Entry<String, JsonObject> entry : loops.entrySet()) {
      ControllerDeviceInterface controller = controllers.get(entry.getKey());
      MeasurementDeviceInterface transmitter = controller.getTransmitter();
      if (transmitter != null) {
        track(entry.getValue(), "measured", transmitter.getMeasuredValue());
      }
      ThrottlingValve valve = valves.get(entry.getKey());
      if (valve != null) {
        track(entry.getValue(), "opening_percent", valve.getPercentValveOpening());
        int open = valve.getPercentValveOpening() >= 99.9 ? openSteps.getOrDefault(entry.getKey(), 0) + 1 : 0;
        openSteps.put(entry.getKey(), open);
        longestOpen.merge(entry.getKey(), open, Math::max);
      }
    }
  }

  /**
   * Updates start, end, minimum and maximum of one value.
   *
   * @param loop loop result
   * @param field name of the value
   * @param value new sample
   */
  private static void track(JsonObject loop, String field, double value) {
    if (!Double.isFinite(value)) {
      return;
    }
    JsonObject range = loop.getAsJsonObject(field);
    if (range == null) {
      range = new JsonObject();
      range.addProperty("start", value);
      range.addProperty("minimum", value);
      range.addProperty("maximum", value);
      loop.add(field, range);
    }
    range.addProperty("end", value);
    range.addProperty("minimum", Math.min(value, range.get("minimum").getAsDouble()));
    range.addProperty("maximum", Math.max(value, range.get("maximum").getAsDouble()));
  }

  /**
   * Gives the result of every loop and warns about loops that did not hold their set point.
   *
   * @param warnings warnings of the run
   * @return one object for each controller
   */
  JsonArray results(JsonArray warnings) {
    JsonArray results = new JsonArray();
    for (Map.Entry<String, JsonObject> entry : loops.entrySet()) {
      String tag = entry.getKey();
      JsonObject loop = entry.getValue();
      ControllerDeviceInterface controller = controllers.get(tag);
      double setPoint = controller.getControllerSetPoint();
      loop.addProperty("setPoint", setPoint);
      MeasurementDeviceInterface transmitter = controller.getTransmitter();
      String unit = transmitter == null ? "" : transmitter.getUnit();
      loop.addProperty("unit", unit);
      loop.addProperty("output", controller.getResponse());
      results.add(loop);
      ThrottlingValve valve = valves.get(tag);
      if (!inferred || valve == null) {
        continue;
      }
      double tolerance = tag.startsWith("PC-") ? PRESSURE_TOLERANCE * Math.abs(setPoint) : LEVEL_TOLERANCE;
      double end = loop.has("measured") ? loop.getAsJsonObject("measured").get("end").getAsDouble() : setPoint;
      if (Math.abs(end - setPoint) > tolerance) {
        warnings.add(String.format(Locale.ROOT, "%s: ends at %.4g %s with set point %.4g. Valve %s is %.0f %% open.",
            tag, end, unit, setPoint, valve.getName(), valve.getPercentValveOpening()));
      }
      if (longestOpen.getOrDefault(tag, 0) > SATURATED_STEPS) {
        warnings.add(tag + ": valve " + valve.getName() + " was fully open for " + longestOpen.get(tag)
            + " samples in a row, so the controller could not open it more. Give a larger Cv or a lower "
            + "percentValveOpening at the steady flow.");
      }
    }
    return results;
  }
}
