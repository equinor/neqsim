package neqsim.process.engineering.pid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Screens a process model and its P&amp;ID proposal against common design practice.
 *
 * <p>
 * Each result is {@code PASS}, {@code FAIL} or {@code NOT_EVALUATED}. The rules are NeqSim engineering rules. No
 * licensed standard is evaluated, so a pass is not a statement of compliance.
 * </p>
 */
public final class PidDesignRuleCheck {
  /** Basis reported with every result. */
  public static final String SOURCE = "NeqSim engineering rule; no licensed standard evaluated";

  /** Outcome of one check. */
  public enum Result {
    PASS, FAIL, NOT_EVALUATED
  }

  /** Prevents utility construction. */
  private PidDesignRuleCheck() {
  }

  /**
   * Runs all checks.
   *
   * @param process source process
   * @param model P&amp;ID proposal for that process
   * @return one map per result with keys {@code rule}, {@code result}, {@code subject}, {@code message} and
   * {@code source}
   */
  public static List<Map<String, String>> run(ProcessSystem process, PidDesignModel model) {
    if (process == null || model == null) {
      throw new IllegalArgumentException("process and model must not be null");
    }
    List<Map<String, String>> results = new ArrayList<Map<String, String>>();
    uniqueTags(process, model, results);
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Separator || unit instanceof Tank) {
        vessel(process, model, unit, results);
      }
      if (blocking(unit)) {
        blockedIn(process, unit, results);
      }
    }
    valvesAndTrips(model, results);
    pipingItems(process, model, results);
    return Collections.unmodifiableList(results);
  }

  /**
   * Counts the declared piping items and checks that each one is complete.
   *
   * @param process source process
   * @param model proposal
   * @param results target list
   */
  private static void pipingItems(ProcessSystem process, PidDesignModel model, List<Map<String, String>> results) {
    Map<PidElementType, Integer> counts = new java.util.TreeMap<PidElementType, Integer>();
    for (PidElement element : model.getElements()) {
      if (!PidPipingItem.isPipingItem(element)) {
        continue;
      }
      counts.merge(element.getType(), Integer.valueOf(1), Integer::sum);
      String tag = element.getTag();
      ProcessEquipmentInterface owner = process.getUnit(element.getEquipmentTag());
      StreamInterface line = owner == null ? null : line(owner, element.getLineTag());
      add(results, "PID-ITEM-LINE", line == null ? Result.FAIL : Result.PASS, tag,
          line == null ? "The declared line is not connected to " + element.getEquipmentTag() + "."
              : "The item is on a modelled line; it is not simulated.");
      switch (element.getType()) {
      case SPEC_BREAK:
        specBreak(process, element, line, results);
        break;
      case REDUCER:
        stated(results, "PID-REDUCER-SIZE", element, "upstreamNominalSize", "downstreamNominalSize");
        break;
      case INSULATION:
        stated(results, "PID-INSULATION", element, "insulationType", "insulationThicknessMm");
        break;
      case HEAT_TRACING:
        stated(results, "PID-HEAT-TRACING", element, "heatTracingType", "holdTemperatureC");
        break;
      case BLIND_FLANGE:
        break;
      default:
        stated(results, "PID-NORMAL-POSITION", element, PidPipingItem.NORMAL_POSITION);
        break;
      }
    }
    if (!counts.containsKey(PidElementType.SPEC_BREAK)) {
      add(results, "PID-SPEC-BREAK", Result.NOT_EVALUATED, model.getProjectId(),
          "No specification break is declared. Piping classes and design pressures are needed to judge if one is missing.");
    }
    for (Map.Entry<PidElementType, Integer> count : counts.entrySet()) {
      add(results, "PID-ITEM-COUNT", Result.PASS, count.getKey().name(),
          count.getValue() + " declared, not simulated.");
    }
  }

  /**
   * Finds a stream of a unit by name.
   *
   * @param owner unit
   * @param name stream name
   * @return stream, or null
   */
  private static StreamInterface line(ProcessEquipmentInterface owner, String name) {
    List<StreamInterface> streams = new ArrayList<StreamInterface>(owner.getInletStreams());
    streams.addAll(owner.getOutletStreams());
    for (StreamInterface stream : streams) {
      if (stream != null && name.equals(stream.getName())) {
        return stream;
      }
    }
    return null;
  }

  /**
   * Checks that values are given.
   *
   * @param results target list
   * @param rule rule id
   * @param element item
   * @param keys required attributes
   */
  private static void stated(List<Map<String, String>> results, String rule, PidElement element, String... keys) {
    List<String> missing = new ArrayList<String>();
    for (String key : keys) {
      Object value = element.getAttributes().get(key);
      if (value == null || String.valueOf(value).trim().isEmpty()) {
        missing.add(key);
      }
    }
    add(results, rule, missing.isEmpty() ? Result.PASS : Result.NOT_EVALUATED, element.getTag(),
        missing.isEmpty() ? "Required values are given." : "Not decided: " + String.join(", ", missing) + ".");
  }

  /**
   * Checks the pressure protection of the lower-rated side of a specification break.
   *
   * @param process source process
   * @param element specification break
   * @param line line that carries it, or null
   * @param results target list
   */
  private static void specBreak(ProcessSystem process, PidElement element, StreamInterface line,
      List<Map<String, String>> results) {
    Map<String, Object> values = element.getAttributes();
    Object before = values.get("upstreamDesignPressureBarg");
    Object after = values.get("downstreamDesignPressureBarg");
    if (values.get("upstreamPipingClass") == null || values.get("downstreamPipingClass") == null
        || !(before instanceof Number) || !(after instanceof Number) || line == null) {
      add(results, "PID-SPEC-BREAK", Result.NOT_EVALUATED, element.getTag(),
          "Piping class and design pressure are needed on both sides.");
      return;
    }
    ProcessEquipmentInterface owner = process.getUnit(element.getEquipmentTag());
    if (owner instanceof BlowdownValve || relief(owner)) {
      add(results, "PID-SPEC-BREAK", Result.NOT_EVALUATED, element.getTag(),
          "The break is at a relief or blowdown device; the lower rating needs the back pressure of the disposal system.");
      return;
    }
    if (((Number) after).doubleValue() >= ((Number) before).doubleValue()) {
      add(results, "PID-SPEC-BREAK", Result.PASS, element.getTag(),
          "The downstream side is not rated below the upstream side; assess reverse flow separately.");
      return;
    }
    String relief = null;
    List<ProcessEquipmentInterface> units = reachable(process, line);
    for (int index = 0; index < units.size() && relief == null; index++) {
      ProcessEquipmentInterface unit = units.get(index);
      if (relief(unit)) {
        relief = unit.getName();
      } else if (unit instanceof Separator || unit instanceof Tank) {
        for (StreamInterface outlet : unit.getOutletStreams()) {
          for (ProcessEquipmentInterface next : reachable(process, outlet)) {
            relief = relief(next) ? next.getName() : relief;
          }
        }
      }
    }
    add(results, "PID-SPEC-BREAK", relief == null ? Result.FAIL : Result.PASS, element.getTag(),
        relief == null ? "The downstream side has a lower design pressure and no relief device is modelled on it."
            : "Relief device " + relief + " is connected to the lower-rated side; its capacity is not checked here.");
  }

  /**
   * Appends one result.
   *
   * @param results target list
   * @param rule rule id
   * @param result outcome
   * @param subject tag
   * @param message explanation
   */
  private static void add(List<Map<String, String>> results, String rule, Result result, String subject,
      String message) {
    Map<String, String> entry = new LinkedHashMap<String, String>();
    entry.put("rule", rule);
    entry.put("result", result.name());
    entry.put("subject", subject);
    entry.put("message", message);
    entry.put("source", SOURCE);
    results.add(entry);
  }

  /**
   * Checks that tags are unique across the model and the proposal. An item that stands for a modelled valve has the tag
   * of that valve and is not a duplicate.
   *
   * @param process source process
   * @param model proposal
   * @param results target list
   */
  private static void uniqueTags(ProcessSystem process, PidDesignModel model, List<Map<String, String>> results) {
    Set<String> tags = new LinkedHashSet<String>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      tags.add(unit.getName());
    }
    Set<String> represented = new LinkedHashSet<String>();
    boolean unique = true;
    for (PidElement element : model.getElements()) {
      boolean modelled = element.getTag().equals(element.getAttributes().get(ModelledValveMatcher.EXISTING_DEVICE))
          && represented.add(element.getTag());
      if (!modelled && !tags.add(element.getTag())) {
        unique = false;
        add(results, "PID-TAG-UNIQUE", Result.FAIL, element.getTag(), "Tag is used more than once.");
      }
    }
    if (unique) {
      add(results, "PID-TAG-UNIQUE", Result.PASS, model.getProjectId(), "Equipment and proposal tags are unique.");
    }
  }

  /**
   * Checks relief, drain and vent provision of a vessel.
   *
   * @param process source process
   * @param model proposal
   * @param vessel vessel
   * @param results target list
   */
  private static void vessel(ProcessSystem process, PidDesignModel model, ProcessEquipmentInterface vessel,
      List<Map<String, String>> results) {
    String name = vessel.getName();
    String modelled = null;
    for (StreamInterface outlet : vessel.getOutletStreams()) {
      for (ProcessEquipmentInterface unit : reachable(process, outlet)) {
        if (relief(unit)) {
          modelled = unit.getName();
        }
      }
    }
    Set<PidElementType> proposed = new LinkedHashSet<PidElementType>();
    for (PidElement element : model.getElementsForEquipment(name)) {
      proposed.add(element.getType());
    }
    if (modelled != null) {
      add(results, "PID-VESSEL-RELIEF", Result.PASS, name, "Relief device " + modelled + " is connected.");
    } else if (proposed.contains(PidElementType.SAFETY_RELIEF_VALVE)) {
      add(results, "PID-VESSEL-RELIEF", Result.PASS, name, "A relief device is proposed; it is not simulated.");
    } else {
      add(results, "PID-VESSEL-RELIEF", Result.FAIL, name,
          "No relief device is connected or proposed, and no reason is recorded.");
    }
    add(results, "PID-RELIEF-CAPACITY", Result.NOT_EVALUATED, name,
        "Relief capacity needs the governing overpressure scenario.");
    drainOrVent(results, name, "PID-VESSEL-DRAIN", "drain", proposed.contains(PidElementType.DRAIN));
    drainOrVent(results, name, "PID-VESSEL-VENT", "vent", proposed.contains(PidElementType.VENT));
  }

  /**
   * Reports presence of a drain or vent.
   *
   * @param results target list
   * @param name vessel
   * @param rule rule id
   * @param kind drain or vent
   * @param present whether one is proposed
   */
  private static void drainOrVent(List<Map<String, String>> results, String name, String rule, String kind,
      boolean present) {
    add(results, rule, present ? Result.PASS : Result.FAIL, name,
        present ? "A " + kind + " is proposed." : "No " + kind + " is proposed for the vessel.");
  }

  /**
   * Returns the units fed by a stream, passing through tees and mixers.
   *
   * @param process source process
   * @param stream start stream
   * @return downstream units up to the first unit that is not a junction
   */
  private static List<ProcessEquipmentInterface> reachable(ProcessSystem process, StreamInterface stream) {
    List<ProcessEquipmentInterface> found = new ArrayList<ProcessEquipmentInterface>();
    List<StreamInterface> open = new ArrayList<StreamInterface>();
    open.add(stream);
    for (int index = 0; index < open.size(); index++) {
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit instanceof StreamInterface || found.contains(unit) || !consumes(unit, open.get(index))) {
          continue;
        }
        found.add(unit);
        if (unit instanceof Splitter || unit instanceof Mixer) {
          open.addAll(unit.getOutletStreams());
        }
      }
    }
    return found;
  }

  /**
   * Tells whether a unit takes a stream as inlet, by identity.
   *
   * @param unit unit
   * @param stream stream
   * @return true if it does
   */
  private static boolean consumes(ProcessEquipmentInterface unit, StreamInterface stream) {
    for (StreamInterface inlet : unit.getInletStreams()) {
      if (inlet == stream) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells whether a unit is a relief device.
   *
   * @param unit unit
   * @return true for safety valves and rupture disks
   */
  private static boolean relief(ProcessEquipmentInterface unit) {
    return unit instanceof SafetyValve || unit instanceof SafetyReliefValve || unit instanceof RuptureDisk;
  }

  /**
   * Tells whether a unit can shut a line.
   *
   * @param unit unit
   * @return true for valves other than relief and check valves
   */
  private static boolean blocking(ProcessEquipmentInterface unit) {
    return unit instanceof ThrottlingValve && !(unit instanceof CheckValve) && !relief(unit);
  }

  /**
   * Reports segments that two valves can isolate without a relief path.
   *
   * @param process source process
   * @param valve upstream valve
   * @param results target list
   */
  private static void blockedIn(ProcessSystem process, ProcessEquipmentInterface valve,
      List<Map<String, String>> results) {
    for (StreamInterface outlet : valve.getOutletStreams()) {
      List<ProcessEquipmentInterface> downstream = reachable(process, outlet);
      boolean protectedSegment = false;
      for (ProcessEquipmentInterface unit : downstream) {
        protectedSegment = protectedSegment || relief(unit);
      }
      for (ProcessEquipmentInterface unit : downstream) {
        if (blocking(unit) && !protectedSegment) {
          add(results, "PID-BLOCKED-IN", Result.FAIL, valve.getName() + " to " + unit.getName(),
              "The segment can be isolated and no relief path is modelled; assess thermal relief or record a reason.");
        }
      }
    }
  }

  /**
   * Checks fail positions and independence of safety sensors from control.
   *
   * @param model proposal
   * @param results target list
   */
  private static void valvesAndTrips(PidDesignModel model, List<Map<String, String>> results) {
    for (PidElement element : model.getElements()) {
      PidElementType type = element.getType();
      if (type == PidElementType.SHUTDOWN_VALVE || type == PidElementType.BLOWDOWN_VALVE
          || type == PidElementType.CONTROL_VALVE) {
        String position = String.valueOf(element.getAttributes().get("failurePosition"));
        boolean stated = position.startsWith("FAIL_");
        add(results, "PID-FAIL-POSITION", stated ? Result.PASS : Result.NOT_EVALUATED, element.getTag(),
            stated ? "Fail position is " + position + "." : "Fail position is not decided.");
      }
      if (type == PidElementType.TRIP) {
        sensorIndependence(model, element, results);
      }
    }
  }

  /**
   * Checks that the sensor of a trip does not also feed a controller.
   *
   * @param model proposal
   * @param trip trip element
   * @param results target list
   */
  private static void sensorIndependence(PidDesignModel model, PidElement trip, List<Map<String, String>> results) {
    boolean found = false;
    for (PidElement sensor : model.getElementsByType(PidElementType.MEASUREMENT)) {
      if (!sensor.getConnectedElementIds().contains(trip.getId())) {
        continue;
      }
      found = true;
      for (PidElement controller : model.getElementsByType(PidElementType.CONTROLLER)) {
        if (sensor.getConnectedElementIds().contains(controller.getId())) {
          add(results, "PID-SIS-INDEPENDENCE", Result.FAIL, trip.getTag(),
              "Sensor " + sensor.getTag() + " also feeds controller " + controller.getTag() + ".");
          return;
        }
      }
    }
    add(results, "PID-SIS-INDEPENDENCE", found ? Result.PASS : Result.NOT_EVALUATED, trip.getTag(),
        found ? "Trip sensor is separate from the control loops." : "No sensor is linked to the trip.");
  }
}
