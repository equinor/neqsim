package neqsim.process.processmodel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.refrigeration.RefrigerationLevel;
import neqsim.process.equipment.refrigeration.RefrigerationLoad;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;

/**
 * Strict adapter between process JSON and the native single-refrigerant refrigeration system. A cascade consists of
 * ordered, linked native systems, not a second cycle solver.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class JsonRefrigerationSystem {
  /** Utility class. */
  private JsonRefrigerationSystem() {
  }

  /**
   * Checks the configuration in process order without running equipment or creating material streams. Only native
   * circuits and heat-load source placeholders are constructed.
   *
   * @param units process unit definitions
   * @return input errors from the native configuration adapter
   */
  public static List<SimulationResult.ErrorDetail> validateDefinitions(JsonArray units) {
    if (!containsRefrigeration(units)) {
      return List.of();
    }
    List<SimulationResult.ErrorDetail> errors = new ArrayList<>();
    Map<String, String> types = new LinkedHashMap<>();
    Map<String, ProcessEquipmentInterface> sources = new LinkedHashMap<>();
    for (int index = 0; index < units.size(); index++) {
      JsonElement element = units.get(index);
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject unit = element.getAsJsonObject();
      if (!unit.has("type") || !unit.get("type").isJsonPrimitive()) {
        continue;
      }
      String type = unit.get("type").getAsString();
      String name = unit.has("name") ? unit.get("name").getAsString() : type + "_" + (index + 1);
      if (isRefrigerationType(type)) {
        try {
          if (types.containsKey(name)) {
            throw new IllegalArgumentException("Duplicate refrigeration system name: " + name);
          }
          addCoolerPlaceholders(unit, sources, types);
          sources.put(name, create(name, unit, sources));
        } catch (RuntimeException ex) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_REFRIGERATION_CONFIGURATION",
              "Refrigeration system '" + name + "': " + ex.getMessage(), name,
              "Use the refrigeration properties in getSchema(run_process,input) and put heat-load sources first"));
        }
      }
      types.put(name, type);
    }
    return errors;
  }

  /**
   * Detects whether the special pre-flight check is needed.
   *
   * @param units process unit definitions
   * @return true only if a native refrigeration system occurs
   */
  private static boolean containsRefrigeration(JsonArray units) {
    for (JsonElement unit : units) {
      if (unit.isJsonObject() && unit.getAsJsonObject().has("type")
          && unit.getAsJsonObject().get("type").isJsonPrimitive()
          && isRefrigerationType(unit.getAsJsonObject().get("type").getAsString())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks the standard factory type spelling, including its separator-insensitive aliases.
   *
   * @param type unit type
   * @return whether it designates a native refrigeration system
   */
  public static boolean isRefrigerationType(String type) {
    return "RefrigerationSystem".equalsIgnoreCase(type) || type.length() > "RefrigerationSystem".length()
        && "RefrigerationSystem".equalsIgnoreCase(type.replaceAll("[\\s_-]", ""));
  }

  /**
   * Constructs only the earlier named cooler objects needed for validating live load references.
   *
   * @param unit refrigeration definition
   * @param sources previous native circuits and referenced cooler objects
   * @param types previous equipment names and types
   */
  private static void addCoolerPlaceholders(JsonObject unit, Map<String, ProcessEquipmentInterface> sources,
      Map<String, String> types) {
    JsonObject properties = unit.getAsJsonObject("properties");
    if (properties == null || !properties.has("levels")) {
      return;
    }
    for (JsonElement level : properties.getAsJsonArray("levels")) {
      JsonArray loads = level.getAsJsonObject().getAsJsonArray("loads");
      if (loads == null) {
        continue;
      }
      for (JsonElement load : loads) {
        JsonObject definition = load.getAsJsonObject();
        if (definition.has("cooler")) {
          String name = string(definition, "cooler");
          if (!sources.containsKey(name) && types.containsKey(name) && !isRefrigerationType(types.get(name))) {
            sources.put(name, EquipmentFactory.createEquipment(name, types.get(name)));
          }
        }
      }
    }
  }

  /**
   * Configures a native circuit. Sources must precede it in the process array; this also excludes dependency cycles.
   *
   * @param name unit name
   * @param definition complete unit definition
   * @param preceding previously created equipment by name
   * @return configured native circuit
   */
  static RefrigerationSystem create(String name, JsonObject definition,
      Map<String, ProcessEquipmentInterface> preceding) {
    if (definition.has("inlet") || definition.has("inlets") || definition.has("outletOf")) {
      throw new IllegalArgumentException("RefrigerationSystem takes heat loads, not material inlets");
    }
    if (preceding.containsKey(name)) {
      throw new IllegalArgumentException("Duplicate refrigeration system name: " + name);
    }
    JsonObject p = definition.getAsJsonObject("properties");
    if (p == null) {
      throw new IllegalArgumentException("RefrigerationSystem requires properties");
    }
    checkKeys(p,
        Set.of("refrigerant", "thermodynamicModel", "condensingTemperature_C", "condenserCoolingMedium", "subcooling_K",
            "condenserPressureDrop_bar", "isentropicEfficiency", "driverEfficiency", "economizerType",
            "interstageCooling", "minimumApproach_K", "levels"));
    RefrigerationSystem system = new RefrigerationSystem(name);
    system.setRefrigerant(string(p, "refrigerant"));
    if (p.has("thermodynamicModel")
        && !system.getRefrigerant().getModelName().equals(string(p, "thermodynamicModel"))) {
      throw new IllegalArgumentException(
          "Process JSON uses the native recommended refrigerant EOS; custom EOS not supported");
    }
    configureCondenser(system, p);
    system.setSubcooling(number(p, "subcooling_K", 0.0));
    system.setCondenserPressureDrop(number(p, "condenserPressureDrop_bar", 0.0));
    system.setIsentropicEfficiency(number(p, "isentropicEfficiency", 0.75));
    system.setDriverEfficiency(number(p, "driverEfficiency", 0.95));
    system.setMinimumApproach(number(p, "minimumApproach_K", 2.0));
    if (p.has("economizerType")) {
      system.setEconomizerType(RefrigerationSystem.EconomizerType.valueOf(string(p, "economizerType")));
    }
    if (p.has("interstageCooling")) {
      system.setInterstageCooling(RefrigerationSystem.InterstageCooling.valueOf(string(p, "interstageCooling")));
    }
    JsonArray levels = p.getAsJsonArray("levels");
    if (levels == null || levels.isEmpty()) {
      throw new IllegalArgumentException("At least one refrigeration level is required");
    }
    Set<ProcessEquipmentInterface> used = previouslyBoundSources(preceding);
    for (JsonElement item : levels) {
      addLevel(system, item.getAsJsonObject(), preceding, used);
    }
    neqsim.util.validation.ValidationResult validation = system.validateSetup();
    if (!validation.isValid()) {
      throw new IllegalArgumentException(validation.toString());
    }
    return system;
  }

  /**
   * Configures the condenser with exactly one temperature basis.
   *
   * @param system native system
   * @param props configuration
   */
  private static void configureCondenser(RefrigerationSystem system, JsonObject props) {
    if (props.has("condensingTemperature_C") == props.has("condenserCoolingMedium")) {
      throw new IllegalArgumentException("Specify exactly one of condensingTemperature_C and condenserCoolingMedium");
    }
    if (props.has("condensingTemperature_C")) {
      system.setCondensingTemperature(celsius(props, "condensingTemperature_C"), "C");
    } else {
      JsonObject medium = props.getAsJsonObject("condenserCoolingMedium");
      checkKeys(medium, Set.of("supplyTemperature_C", "returnTemperature_C", "approach_K", "heatCapacity_J_per_kg_K"));
      system.setCondenserCoolingMedium(celsius(medium, "supplyTemperature_C"), celsius(medium, "returnTemperature_C"),
          number(medium, "approach_K"), "C");
      system.setCoolingMediumHeatCapacity(number(medium, "heatCapacity_J_per_kg_K", 4186.0));
    }
  }

  /**
   * Creates a level and attaches every declared load.
   *
   * @param system native system
   * @param item level configuration
   * @param preceding previously created units
   * @param used source units whose full duties are already allocated
   */
  private static void addLevel(RefrigerationSystem system, JsonObject item,
      Map<String, ProcessEquipmentInterface> preceding, Set<ProcessEquipmentInterface> used) {
    checkKeys(item, Set.of("name", "evaporatingTemperature_C", "superheat_K", "suctionPressureDrop_bar",
        "isentropicEfficiency", "approachToProcess_K", "loads"));
    RefrigerationLevel level = system.addLevel(string(item, "name"), celsius(item, "evaporatingTemperature_C"), "C");
    level.setSuperheat(number(item, "superheat_K", 0.0));
    level.setSuctionPressureDrop(number(item, "suctionPressureDrop_bar", 0.0));
    if (item.has("isentropicEfficiency")) {
      level.setIsentropicEfficiency(number(item, "isentropicEfficiency"));
    }
    if (item.has("approachToProcess_K")) {
      level.setTemperatureFromLoads(number(item, "approachToProcess_K"));
    }
    JsonArray loads = item.getAsJsonArray("loads");
    if (loads == null) {
      throw new IllegalArgumentException(
          "Level " + level.getName() + " requires a loads array (empty for an economizer)");
    }
    for (JsonElement load : loads) {
      level.addLoad(readLoad(load.getAsJsonObject(), preceding, used));
    }
  }

  /**
   * Reads one fixed or live heat load. Each live source's entire duty may be used only once.
   *
   * @param item load definition
   * @param preceding previously created units
   * @param used allocated sources
   * @return native heat load
   */
  private static RefrigerationLoad readLoad(JsonObject item, Map<String, ProcessEquipmentInterface> preceding,
      Set<ProcessEquipmentInterface> used) {
    if (item.has("cascadeCondenserOf") || item.has("cooler")) {
      String key = item.has("cascadeCondenserOf") ? "cascadeCondenserOf" : "cooler";
      checkKeys(item, Set.of(key));
      String name = string(item, key);
      ProcessEquipmentInterface source = preceding.get(name);
      if ("cascadeCondenserOf".equals(key) ? !(source instanceof RefrigerationSystem) : !(source instanceof Heater)) {
        throw new IllegalArgumentException(key + " must reference a preceding unit of the correct type: " + name);
      }
      if (!used.add(source)) {
        throw new IllegalArgumentException("Heat source " + name + " is already assigned to a refrigeration level");
      }
      return source instanceof RefrigerationSystem ? RefrigerationLoad.cascadeCondenser((RefrigerationSystem) source)
          : RefrigerationLoad.of((Heater) source);
    }
    checkKeys(item, Set.of("name", "duty_kW", "processOutletTemperature_C"));
    double temperature = item.has("processOutletTemperature_C") ? celsius(item, "processOutletTemperature_C") + 273.15
        : Double.NaN;
    double dutyW = number(item, "duty_kW") * 1000.0;
    if (!Double.isFinite(dutyW) || dutyW < 0.0) {
      throw new IllegalArgumentException("duty_kW must be finite and non-negative");
    }
    return RefrigerationLoad.fixed(string(item, "name"), dutyW, temperature);
  }

  /**
   * Finds live loads already used by earlier native circuits.
   *
   * @param preceding previously created units
   * @return previously allocated heat sources
   */
  private static Set<ProcessEquipmentInterface> previouslyBoundSources(
      Map<String, ProcessEquipmentInterface> preceding) {
    Set<ProcessEquipmentInterface> used = Collections.newSetFromMap(new IdentityHashMap<>());
    for (ProcessEquipmentInterface unit : preceding.values()) {
      if (unit instanceof RefrigerationSystem) {
        used.addAll(((RefrigerationSystem) unit).getSignalSources());
      }
    }
    return used;
  }

  /**
   * Rejects unrecognised fields rather than silently calculating on defaults.
   *
   * @param object configuration
   * @param keys accepted fields
   */
  private static void checkKeys(JsonObject object, Set<String> keys) {
    for (String key : object.keySet()) {
      if (!keys.contains(key)) {
        throw new IllegalArgumentException("Unknown refrigeration property: " + key);
      }
    }
  }

  /**
   * Reads a non-empty string.
   *
   * @param object configuration
   * @param key field name
   * @return string value
   */
  private static String string(JsonObject object, String key) {
    JsonElement value = object.get(key);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
        || value.getAsString().trim().isEmpty()) {
      throw new IllegalArgumentException(key + " must be a non-empty string");
    }
    return value.getAsString();
  }

  /**
   * Reads a required, finite JSON number.
   *
   * @param object configuration
   * @param key field name
   * @return finite value
   */
  private static double number(JsonObject object, String key) {
    JsonElement value = object.get(key);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw new IllegalArgumentException(key + " must be a finite number");
    }
    return value.getAsDouble();
  }

  /**
   * Reads an optional number, rejecting invalid supplied values.
   *
   * @param object configuration
   * @param key field name
   * @param fallback default when absent
   * @return finite value
   */
  private static double number(JsonObject object, String key, double fallback) {
    return object.has(key) ? number(object, key) : fallback;
  }

  /**
   * Reads a finite Celsius temperature strictly above absolute zero.
   *
   * @param object configuration
   * @param key field name
   * @return temperature in Celsius
   */
  private static double celsius(JsonObject object, String key) {
    double value = number(object, key);
    if (value <= -273.15) {
      throw new IllegalArgumentException(key + " must exceed absolute zero");
    }
    return value;
  }
}
