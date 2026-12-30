package neqsim.process.engineering.pid;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Replaces proposed valves by valves that the simulation model already has.
 *
 * <p>
 * A proposal is replaced only when exactly one modelled valve of the same kind is the nearest one on the same line,
 * with no other equipment than tees, mixers and valves in between. A valve between two units can serve both as outlet
 * isolation of the first and inlet isolation of the second. When there are several equally near candidates, the
 * proposal is kept.
 * </p>
 */
final class ModelledValveMatcher {
  /** Attribute that names the modelled device behind a P&amp;ID item. */
  static final String EXISTING_DEVICE = "existingModelledDevice";

  private final Map<StreamInterface, ProcessEquipmentInterface> producers = new IdentityHashMap<StreamInterface, ProcessEquipmentInterface>();
  private final Map<StreamInterface, List<ProcessEquipmentInterface>> consumers = new IdentityHashMap<StreamInterface, List<ProcessEquipmentInterface>>();
  private final ProcessSystem process;

  /**
   * Indexes the lines of a process.
   *
   * @param process process with modelled valves
   */
  private ModelledValveMatcher(ProcessSystem process) {
    this.process = process;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      for (StreamInterface inlet : unit.getInletStreams()) {
        if (inlet != unit) {
          consumers.computeIfAbsent(inlet, key -> new ArrayList<ProcessEquipmentInterface>()).add(unit);
        }
      }
      if (!(unit instanceof StreamInterface)) {
        for (StreamInterface outlet : unit.getOutletStreams()) {
          producers.put(outlet, unit);
        }
      }
    }
  }

  /**
   * Replaces proposals that duplicate a modelled valve.
   *
   * @param model proposals of all rules
   * @param process process with modelled valves
   * @return model with the tags of the modelled valves; the same model when nothing matches
   */
  static PidDesignModel reuse(PidDesignModel model, ProcessSystem process) {
    ModelledValveMatcher matcher = new ModelledValveMatcher(process);
    Map<String, PidElementType> used = new LinkedHashMap<String, PidElementType>();
    for (PidElement element : model.getElements()) {
      if (element.getAttributes().containsKey(EXISTING_DEVICE)) {
        used.put(String.valueOf(element.getAttributes().get(EXISTING_DEVICE)), element.getType());
      }
    }
    Map<String, ThrottlingValve> matches = new LinkedHashMap<String, ThrottlingValve>();
    Map<String, String> ids = new LinkedHashMap<String, String>();
    for (PidElement element : model.getElements()) {
      ThrottlingValve valve = element.getAttributes().containsKey(EXISTING_DEVICE) ? null
          : matcher.match(element, used);
      if (valve != null) {
        used.put(valve.getName(), element.getType());
        matches.put(element.getId(), valve);
        ids.put(element.getId(), "pid:modelled:" + valve.getName());
      }
    }
    if (matches.isEmpty()) {
      return model;
    }
    PidDesignModel result = new PidDesignModel(model.getProjectId(), model.getProfileId());
    Map<String, PidElement> shared = new LinkedHashMap<String, PidElement>();
    for (PidElement element : model.getElements()) {
      ThrottlingValve valve = matches.get(element.getId());
      if (valve == null) {
        result.add(element.copy(element.getId(), element.getTag(), ids));
        continue;
      }
      PidElement first = shared.get(valve.getName());
      if (first != null) {
        first.attribute("alsoServes",
            first.getAttributes().containsKey("alsoServes")
                ? first.getAttributes().get("alsoServes") + ", " + served(element)
                : served(element));
        for (String requirement : element.getRequirementIds()) {
          first.requirement(requirement);
        }
        for (String connected : element.getConnectedElementIds()) {
          first.connect(ids.containsKey(connected) ? ids.get(connected) : connected);
        }
        continue;
      }
      PidElement reused = element.copy(ids.get(element.getId()), valve.getName(), ids)
          .attribute(EXISTING_DEVICE, valve.getName()).attribute("replacedProposalTag", element.getTag());
      ProcessEquipmentInterface owner = process.getUnit(element.getEquipmentTag());
      reused.line(matcher.sharedLine(owner, valve).getName());
      shared.put(valve.getName(), reused);
      result.add(reused);
    }
    return result;
  }

  /**
   * Describes the function of a proposal.
   *
   * @param element proposal
   * @return equipment and purpose
   */
  private static String served(PidElement element) {
    return element.getEquipmentTag() + " " + element.getAttributes().get("proposalPurpose");
  }

  /**
   * Selects the line that a modelled valve shares with its owner, or else its inlet line.
   *
   * @param owner protected or controlled unit
   * @param valve modelled valve
   * @return line of the valve
   */
  private StreamInterface sharedLine(ProcessEquipmentInterface owner, ThrottlingValve valve) {
    if (owner != null) {
      for (StreamInterface outlet : valve.getOutletStreams()) {
        if (owner.getInletStreams().contains(outlet)) {
          return outlet;
        }
      }
    }
    return valve.getInletStreams().get(0);
  }

  /**
   * Finds the modelled valve for one proposal.
   *
   * @param element proposal
   * @param used modelled valves already in the P&amp;ID model, with their function
   * @return valve, or null
   */
  private ThrottlingValve match(PidElement element, Map<String, PidElementType> used) {
    ProcessEquipmentInterface owner = process.getUnit(element.getEquipmentTag());
    String purpose = String.valueOf(element.getAttributes().get("proposalPurpose"));
    if (owner == null || kind(element.getType()) == null || purpose.startsWith("UTILITY")) {
      return null;
    }
    List<StreamInterface> start = new ArrayList<StreamInterface>();
    boolean upstream = purpose.equals("INLET-ISOLATION") || purpose.equals("SUCTION-ISOLATION");
    boolean recycle = purpose.equals("ANTISURGE-VALVE") || purpose.equals("MINIMUM-FLOW-VALVE");
    for (StreamInterface stream : upstream ? owner.getInletStreams() : owner.getOutletStreams()) {
      boolean protection = kind(element.getType()) == Kind.RELIEF || kind(element.getType()) == Kind.BLOWDOWN;
      if (element.getLineTag().isEmpty() ? (!protection || !liquidOnly(owner, stream))
          : element.getLineTag().equals(stream.getName())) {
        start.add(stream);
      }
    }
    List<ThrottlingValve> found = recycle ? recycleValves(owner, start)
        : nearest(start, upstream, kind(element.getType()));
    List<ThrottlingValve> free = new ArrayList<ThrottlingValve>();
    for (ThrottlingValve valve : found) {
      if (!used.containsKey(valve.getName())
          || used.get(valve.getName()) == element.getType() && element.getType() == PidElementType.SHUTDOWN_VALVE) {
        free.add(valve);
      }
    }
    boolean clear = found.size() == 1 || kind(element.getType()) == Kind.RELIEF && parallelSet(found);
    return clear && free.size() == found.size() && !free.isEmpty() ? free.get(0) : null;
  }

  /**
   * Tells whether valves are installed spares of each other, such as PSV-101A and PSV-101B.
   *
   * @param valves valves at the same distance
   * @return true when the tags differ only in the last letter
   */
  private static boolean parallelSet(List<ThrottlingValve> valves) {
    String stem = null;
    for (ThrottlingValve valve : valves) {
      String tag = valve.getName();
      if (!tag.matches(".*[0-9][A-Z]") || stem != null && !stem.equals(tag.substring(0, tag.length() - 1))) {
        return false;
      }
      stem = tag.substring(0, tag.length() - 1);
    }
    return stem != null;
  }

  /**
   * Tells whether an outlet is a separator liquid outlet.
   *
   * @param owner unit
   * @param stream outlet
   * @return true for a liquid outlet
   */
  private static boolean liquidOnly(ProcessEquipmentInterface owner, StreamInterface stream) {
    return owner instanceof neqsim.process.equipment.separator.Separator
        && stream != ((neqsim.process.equipment.separator.Separator) owner).getGasOutStream();
  }

  /** Valve functions that can replace each other. */
  private enum Kind {
    CONTROL, SHUTDOWN, BLOWDOWN, CHECK, RELIEF
  }

  /**
   * Maps a P&amp;ID type to a valve function.
   *
   * @param type P&amp;ID type
   * @return function, or null for other items
   */
  private static Kind kind(PidElementType type) {
    return type == PidElementType.CONTROL_VALVE ? Kind.CONTROL
        : type == PidElementType.SHUTDOWN_VALVE ? Kind.SHUTDOWN
            : type == PidElementType.BLOWDOWN_VALVE ? Kind.BLOWDOWN
                : type == PidElementType.CHECK_VALVE ? Kind.CHECK
                    : type == PidElementType.SAFETY_RELIEF_VALVE ? Kind.RELIEF : null;
  }

  /**
   * Maps a modelled valve to its function.
   *
   * @param unit process unit
   * @return function, or null when the unit is no single-function valve
   */
  private static Kind kind(ProcessEquipmentInterface unit) {
    if (unit instanceof ESDValve || unit instanceof PSDValve) {
      return Kind.SHUTDOWN;
    }
    if (unit instanceof BlowdownValve) {
      return Kind.BLOWDOWN;
    }
    if (unit instanceof CheckValve) {
      return Kind.CHECK;
    }
    if (unit instanceof SafetyValve || unit instanceof SafetyReliefValve) {
      return Kind.RELIEF;
    }
    return unit instanceof ThrottlingValve && !(unit instanceof HIPPSValve) && !(unit instanceof RuptureDisk)
        ? Kind.CONTROL
        : null;
  }

  /**
   * Walks line by line from the start and returns the first valves of a kind.
   *
   * @param start first lines
   * @param upstream true to walk against the flow
   * @param kind wanted function
   * @return all valves found at the nearest distance
   */
  private List<ThrottlingValve> nearest(List<StreamInterface> start, boolean upstream, Kind kind) {
    List<StreamInterface> level = new ArrayList<StreamInterface>(start);
    Map<ProcessEquipmentInterface, Boolean> seen = new IdentityHashMap<ProcessEquipmentInterface, Boolean>();
    while (!level.isEmpty()) {
      List<ThrottlingValve> found = new ArrayList<ThrottlingValve>();
      List<StreamInterface> next = new ArrayList<StreamInterface>();
      for (StreamInterface stream : level) {
        for (ProcessEquipmentInterface unit : neighbours(stream, upstream)) {
          if (seen.put(unit, Boolean.TRUE) != null) {
            continue;
          }
          Kind actual = kind(unit);
          if (actual == kind) {
            found.add((ThrottlingValve) unit);
          } else if (unit instanceof StreamInterface || unit instanceof Splitter || unit instanceof Mixer
              || unit instanceof Recycle || actual != null && passes(actual, kind)) {
            next.addAll(upstream ? unit.getInletStreams() : unit.getOutletStreams());
          }
        }
      }
      if (!found.isEmpty()) {
        return found;
      }
      level = next;
    }
    return new ArrayList<ThrottlingValve>();
  }

  /**
   * Tells whether the search may continue through a valve of another function.
   *
   * @param passed function of the valve on the way
   * @param wanted wanted function
   * @return false for relief and blowdown, which must see the protected volume without a closing valve in between; a
   * check valve lets blowdown gas out
   */
  private static boolean passes(Kind passed, Kind wanted) {
    if (wanted == Kind.BLOWDOWN && passed == Kind.CHECK) {
      return true;
    }
    return wanted != Kind.RELIEF && wanted != Kind.BLOWDOWN && passed != Kind.RELIEF && passed != Kind.BLOWDOWN;
  }

  /**
   * Lists the units at the far end of a line.
   *
   * @param stream line
   * @param upstream true for the producer
   * @return neighbouring units
   */
  private List<ProcessEquipmentInterface> neighbours(StreamInterface stream, boolean upstream) {
    List<ProcessEquipmentInterface> result = new ArrayList<ProcessEquipmentInterface>();
    if (!upstream && consumers.containsKey(stream)) {
      result.addAll(consumers.get(stream));
    } else if (upstream && producers.containsKey(stream)) {
      result.add(producers.get(stream));
    }
    return result;
  }

  /**
   * Finds control valves that return discharge flow to the inlet of the same machine.
   *
   * <p>
   * The return may pass a cooler or a suction vessel. The search ends where the return joins another flow, so a control
   * valve in the common suction line is not taken for the recycle valve.
   * </p>
   *
   * @param machine compressor or pump
   * @param discharge discharge lines
   * @return recycle valves
   */
  private List<ThrottlingValve> recycleValves(ProcessEquipmentInterface machine, List<StreamInterface> discharge) {
    List<ThrottlingValve> result = new ArrayList<ThrottlingValve>();
    for (ProcessEquipmentInterface unit : downstream(discharge, machine, true)) {
      if (kind(unit) == Kind.CONTROL && downstream(unit.getOutletStreams(), null, false).contains(machine)
          && !onlyThroughOthers(unit, machine)) {
        result.add((ThrottlingValve) unit);
      }
    }
    return result;
  }

  /**
   * Tells whether another control valve lies between a valve and the machine inlet.
   *
   * @param valve candidate
   * @param machine machine
   * @return true when the candidate only throttles upstream of the real recycle valve
   */
  private boolean onlyThroughOthers(ProcessEquipmentInterface valve, ProcessEquipmentInterface machine) {
    List<ProcessEquipmentInterface> after = downstream(valve.getOutletStreams(), machine, true);
    for (ProcessEquipmentInterface unit : after) {
      if (unit != valve && kind(unit) == Kind.CONTROL
          && downstream(unit.getOutletStreams(), null, false).contains(machine)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Collects everything downstream, without passing another rotating machine.
   *
   * @param start first lines
   * @param stop unit that ends the walk, or null
   * @param endAtJoin true to end the walk at units with more than one inlet
   * @return units in flow order
   */
  private List<ProcessEquipmentInterface> downstream(List<StreamInterface> start, ProcessEquipmentInterface stop,
      boolean endAtJoin) {
    List<ProcessEquipmentInterface> result = new ArrayList<ProcessEquipmentInterface>();
    Map<ProcessEquipmentInterface, Boolean> seen = new IdentityHashMap<ProcessEquipmentInterface, Boolean>();
    List<StreamInterface> open = new ArrayList<StreamInterface>(start);
    while (!open.isEmpty()) {
      for (ProcessEquipmentInterface unit : neighbours(open.remove(0), false)) {
        if (seen.put(unit, Boolean.TRUE) == null) {
          result.add(unit);
          if (unit != stop && !(unit instanceof Compressor) && !(unit instanceof Pump)
              && !(endAtJoin && unit.getInletStreams().size() > 1)) {
            open.addAll(unit.getOutletStreams());
          }
        }
      }
    }
    return result;
  }
}
