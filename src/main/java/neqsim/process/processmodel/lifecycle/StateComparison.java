package neqsim.process.processmodel.lifecycle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Finds the differences between two saved states of a process.
 *
 * @author ESOL
 * @version 1.0
 */
final class StateComparison {

  /** Largest relative difference that is seen as solver noise. */
  private static final double RELATIVE_TOLERANCE = 1.0e-6;

  /** Largest difference that is seen as zero, such as the fraction of a component that is not there. */
  private static final double ABSOLUTE_TOLERANCE = 1.0e-9;

  /** Private constructor for utility class. */
  private StateComparison() {
  }

  /**
   * Compares two states and adds the differences to a result.
   *
   * @param oldState baseline state
   * @param newState updated state
   * @param prefix text before each unit name, such as the area name, or an empty text
   * @param diff receives the differences
   */
  static void compare(ProcessSystemState oldState, ProcessSystemState newState, String prefix,
      ProcessModelState.ModelDiff diff) {
    Map<String, ProcessSystemState.EquipmentState> oldUnits = unitsByName(oldState);
    Map<String, ProcessSystemState.EquipmentState> newUnits = unitsByName(newState);
    for (String name : newUnits.keySet()) {
      if (!oldUnits.containsKey(name)) {
        diff.getAddedEquipment().add(prefix + name);
      }
    }
    for (Map.Entry<String, ProcessSystemState.EquipmentState> entry : oldUnits.entrySet()) {
      ProcessSystemState.EquipmentState newUnit = newUnits.get(entry.getKey());
      if (newUnit == null) {
        diff.getRemovedEquipment().add(prefix + entry.getKey());
      } else {
        compareUnits(entry.getValue(), newUnit, prefix + entry.getKey(), diff);
      }
    }
    compareConnections(oldState, newState, oldUnits.keySet(), newUnits.keySet(), prefix, diff);
  }

  /**
   * Lists the units of a state by name.
   *
   * @param state saved state
   * @return units in the order of the process; a repeated name gets a number
   */
  private static Map<String, ProcessSystemState.EquipmentState> unitsByName(ProcessSystemState state) {
    Map<String, ProcessSystemState.EquipmentState> units = new LinkedHashMap<>();
    if (state.getEquipmentStates() != null) {
      for (ProcessSystemState.EquipmentState unit : state.getEquipmentStates()) {
        String name = String.valueOf(unit.getName());
        int number = 2;
        while (units.containsKey(name)) {
          name = unit.getName() + "#" + number++;
        }
        units.put(name, unit);
      }
    }
    return units;
  }

  /**
   * Compares the saved properties and the fluid of a unit.
   *
   * @param oldUnit baseline unit
   * @param newUnit updated unit
   * @param name name of the unit in the result
   * @param diff receives the differences
   */
  private static void compareUnits(ProcessSystemState.EquipmentState oldUnit, ProcessSystemState.EquipmentState newUnit,
      String name, ProcessModelState.ModelDiff diff) {
    addIfChanged(diff, name, "type", oldUnit.getType(), newUnit.getType());
    Map<String, Double> oldValues = orEmpty(oldUnit.getNumericProperties());
    Map<String, Double> newValues = orEmpty(newUnit.getNumericProperties());
    for (String property : union(oldValues, newValues)) {
      // The remaining error of a recycle differs between two runs of the same case.
      if (!property.startsWith("error")) {
        addIfChanged(diff, name, property, oldValues.get(property), newValues.get(property));
      }
    }
    Map<String, String> oldTexts = orEmpty(oldUnit.getStringProperties());
    Map<String, String> newTexts = orEmpty(newUnit.getStringProperties());
    for (String property : union(oldTexts, newTexts)) {
      addIfChanged(diff, name, property, oldTexts.get(property), newTexts.get(property));
    }

    ProcessSystemState.FluidState oldFluid = oldUnit.getFluidState();
    ProcessSystemState.FluidState newFluid = newUnit.getFluidState();
    if (oldFluid == null || newFluid == null) {
      addIfChanged(diff, name, "fluid", oldFluid == null ? null : "present", newFluid == null ? null : "present");
      return;
    }
    addIfChanged(diff, name, "fluid.thermoModelClass", oldFluid.getThermoModelClass(), newFluid.getThermoModelClass());
    addIfChanged(diff, name, "fluid.numberOfPhases", Integer.valueOf(oldFluid.getNumberOfPhases()),
        Integer.valueOf(newFluid.getNumberOfPhases()));
    if (!newValues.containsKey("temperature")) {
      addIfChanged(diff, name, "fluid.temperature", oldFluid.getTemperature(), newFluid.getTemperature());
    }
    if (!newValues.containsKey("pressure")) {
      addIfChanged(diff, name, "fluid.pressure", oldFluid.getPressure(), newFluid.getPressure());
    }
    Map<String, Double> oldComposition = orEmpty(oldFluid.getComposition());
    Map<String, Double> newComposition = orEmpty(newFluid.getComposition());
    for (String component : union(oldComposition, newComposition)) {
      addIfChanged(diff, name, "fluid.composition." + component, oldComposition.get(component),
          newComposition.get(component));
    }
  }

  /**
   * Compares the outlets of the units that are in both states.
   *
   * @param oldState baseline state
   * @param newState updated state
   * @param oldNames unit names in the baseline
   * @param newNames unit names in the updated state
   * @param prefix text before each unit name
   * @param diff receives the differences
   */
  private static void compareConnections(ProcessSystemState oldState, ProcessSystemState newState, Set<String> oldNames,
      Set<String> newNames, String prefix, ProcessModelState.ModelDiff diff) {
    Map<String, String[]> targets = new TreeMap<>();
    collectTargets(oldState, targets, 0);
    collectTargets(newState, targets, 1);
    for (Map.Entry<String, String[]> entry : targets.entrySet()) {
      int separator = entry.getKey().lastIndexOf('.');
      String unit = entry.getKey().substring(0, separator);
      if (oldNames.contains(unit) && newNames.contains(unit)) {
        addIfChanged(diff, prefix + unit, "connection." + entry.getKey().substring(separator + 1), entry.getValue()[0],
            entry.getValue()[1]);
      }
    }
  }

  /**
   * Collects the target of each outlet.
   *
   * @param state saved state
   * @param targets receives the targets by unit and port
   * @param index position in the pair, 0 for the baseline and 1 for the updated state
   */
  private static void collectTargets(ProcessSystemState state, Map<String, String[]> targets, int index) {
    if (state.getConnectionStates() == null) {
      return;
    }
    for (ProcessSystemState.ConnectionState connection : state.getConnectionStates()) {
      String key = connection.getSourceEquipmentName() + "." + connection.getSourcePortName();
      targets.computeIfAbsent(key, unused -> new String[2])[index] = connection.getTargetEquipmentName();
    }
  }

  /**
   * Adds a change when two values differ by more than solver noise.
   *
   * @param diff receives the change
   * @param unit name of the unit
   * @param property name of the property
   * @param oldValue value in the baseline, or null
   * @param newValue value in the updated state, or null
   */
  private static void addIfChanged(ProcessModelState.ModelDiff diff, String unit, String property, Object oldValue,
      Object newValue) {
    if (!isSame(oldValue, newValue)) {
      diff.addChange(new ProcessModelState.ValueChange(unit, property, oldValue, newValue, unitOf(property)));
    }
  }

  /**
   * Tells whether two values are the same within the tolerance.
   *
   * @param first first value, or null
   * @param second second value, or null
   * @return true for the same value
   */
  private static boolean isSame(Object first, Object second) {
    if (first instanceof Double && second instanceof Double) {
      double a = (Double) first;
      double b = (Double) second;
      return Double.compare(a, b) == 0
          || Math.abs(a - b) <= Math.max(ABSOLUTE_TOLERANCE, RELATIVE_TOLERANCE * Math.max(Math.abs(a), Math.abs(b)));
    }
    return first == null ? second == null : first.equals(second);
  }

  /**
   * Finds the measurement unit of a saved property.
   *
   * @param property property name
   * @return unit, or an empty text when it has none or follows the unit that the user gave
   */
  private static String unitOf(String property) {
    switch (property) {
    case "temperature":
    case "fluid.temperature":
    case "outletTemperature":
    case "hotOutTemperature":
    case "coldOutTemperature":
      return "K";
    case "pressure":
    case "fluid.pressure":
      return "bara";
    case "power":
    case "duty":
      return "W";
    case "flowRate":
      return "kg/hr";
    case "molarFlowRate":
      return "mole/sec";
    case "speed":
      return "rpm";
    case "percentValveOpening":
      return "%";
    default:
      return property.startsWith("fluid.composition.") ? "mole fraction" : "";
    }
  }

  /**
   * Replaces a missing map by an empty one.
   *
   * @param <T> type of the values
   * @param values map, or null
   * @return the map, or an empty map
   */
  private static <T> Map<String, T> orEmpty(Map<String, T> values) {
    return values == null ? new LinkedHashMap<>() : values;
  }

  /**
   * Lists the keys of two maps.
   *
   * @param first first map
   * @param second second map
   * @return sorted keys that are in at least one map
   */
  private static List<String> union(Map<String, ?> first, Map<String, ?> second) {
    Set<String> keys = new LinkedHashSet<>(first.keySet());
    keys.addAll(second.keySet());
    List<String> sorted = new ArrayList<>(keys);
    sorted.sort(null);
    return sorted;
  }
}
