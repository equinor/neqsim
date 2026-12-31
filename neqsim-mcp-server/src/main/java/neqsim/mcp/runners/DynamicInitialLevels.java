package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Fills three-phase separators before the first sample of a dynamic run, from given levels or from the steady state.
 *
 * <p>
 * The steady state has no oil or interface level. Without this step the first sample of both levels is zero, and an
 * automatic interface controller takes zero as its set point.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DynamicInitialLevels {
  /** JSON property containing initial separator levels. */
  private static final String FIELD = "initialLevels";
  /** Input-shape guidance for initial separator levels. */
  private static final String SHAPE = "Give one entry for each three-phase separator, for example "
      + "[{\"separator\": \"V-101\", \"oilLevel_m\": 1.2, \"interfaceLevel_m\": 0.6}]. Both heights are measured from "
      + "the vessel bottom.";
  /** Properties accepted in each initial-level entry. */
  private static final List<String> KNOWN = Arrays.asList("separator", "oilLevel_m", "interfaceLevel_m");

  /** Explicit initial levels indexed by separator. */
  private final Map<ThreePhaseSeparator, JsonObject> given = new LinkedHashMap<>();

  /**
   * Applies the given levels and fills every three-phase separator.
   *
   * @param input dynamic request, already checked by {@link #checkShape(JsonObject)}
   * @param process solved process that has not been stepped
   */
  DynamicInitialLevels(JsonObject input, ProcessSystem process) {
    if (input.has(FIELD)) {
      for (JsonElement element : input.getAsJsonArray(FIELD)) {
        select(element.getAsJsonObject(), process);
      }
    }
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ThreePhaseSeparator && !unit.getInletStreams().isEmpty()) {
        fill((ThreePhaseSeparator) unit);
      }
    }
  }

  /**
   * Checks names and numbers before the steady-state solve.
   *
   * @param input dynamic request with the field
   */
  static void checkShape(JsonObject input) {
    for (JsonElement element : DynamicInput.array(input, FIELD, FIELD, SHAPE)) {
      JsonObject entry = DynamicInput.requireObject(element, FIELD + " entry", SHAPE);
      DynamicInput.requireKnownFields(entry, FIELD, KNOWN, SHAPE);
      DynamicInput.string(entry, "separator", FIELD + ".separator", SHAPE);
      double interfaceLevel = DynamicInput.number(entry, "interfaceLevel_m", FIELD + ".interfaceLevel_m", SHAPE);
      double oilLevel = DynamicInput.number(entry, "oilLevel_m", FIELD + ".oilLevel_m", SHAPE);
      if (interfaceLevel < 0.0 || oilLevel < interfaceLevel) {
        throw new DynamicInput.InvalidField(
            FIELD + " needs 0 <= interfaceLevel_m <= oilLevel_m for " + entry.get("separator").getAsString(), SHAPE);
      }
    }
  }

  /**
   * Selects the levels of one separator.
   *
   * @param entry checked entry
   * @param process solved process
   */
  private void select(JsonObject entry, ProcessSystem process) {
    String name = entry.get("separator").getAsString();
    ProcessEquipmentInterface unit = process.getUnit(name);
    if (!(unit instanceof ThreePhaseSeparator)) {
      throw new DynamicInput.InvalidField(FIELD + ".separator must name a ThreePhaseSeparator, but got " + name,
          SHAPE + " For a two-phase separator give the property liquidLevel.");
    }
    if (given.put((ThreePhaseSeparator) unit, entry) != null) {
      throw new DynamicInput.InvalidField(FIELD + " has two entries for " + name, SHAPE);
    }
    try {
      ((ThreePhaseSeparator) unit).setInitialLiquidLevels(entry.get("oilLevel_m").getAsDouble(),
          entry.get("interfaceLevel_m").getAsDouble());
    } catch (IllegalArgumentException e) {
      throw new DynamicInput.InvalidField(name + ": " + e.getMessage(), SHAPE);
    }
  }

  /**
   * Fills one separator, so that its levels can be read before the first step.
   *
   * @param separator solved separator
   */
  private void fill(ThreePhaseSeparator separator) {
    try {
      separator.initializeTransientCalculation();
    } catch (IllegalStateException e) {
      if (!given.containsKey(separator)) {
        throw e;
      }
      throw new DynamicInput.InvalidField("The " + FIELD + " of " + separator.getName() + " cannot be used: "
          + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()), SHAPE);
    }
  }

  /**
   * Gives the levels that the run starts with. The start is an equilibrium state, so they can differ slightly from the
   * given ones.
   *
   * @return one entry for each separator with given levels
   */
  JsonArray startLevels() {
    JsonArray levels = new JsonArray();
    for (ThreePhaseSeparator separator : given.keySet()) {
      JsonObject level = new JsonObject();
      level.addProperty("separator", separator.getName());
      level.addProperty("oilLevel_m", separator.getOilLevel());
      level.addProperty("interfaceLevel_m", separator.getWaterLevel());
      levels.add(level);
    }
    return levels;
  }
}
