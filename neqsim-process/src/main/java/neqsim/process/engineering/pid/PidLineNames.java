package neqsim.process.engineering.pid;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Gives streams that share a name, such as the default {@code gasOutStream}, a name of their own.
 *
 * <p>
 * Line sizing, piping items and imported line data address a line by its stream name, so a shared name cannot be used
 * for them. Nothing calls this class automatically, because it changes stream names in the process.
 * </p>
 */
public final class PidLineNames {
  /** Prevents utility construction. */
  private PidLineNames() {
  }

  /**
   * Renames every stream that shares its name with another stream to {@code <producer> <name>}.
   *
   * <p>
   * Unique names and process units that are streams keep their name. A number is added when the new name is also taken.
   * </p>
   *
   * @param process process to change
   * @return new name to old name, in process order
   */
  public static Map<String, String> assignUniqueNames(ProcessSystem process) {
    if (process == null) {
      throw new IllegalArgumentException("process must not be null");
    }
    Map<String, Set<StreamInterface>> byName = new LinkedHashMap<String, Set<StreamInterface>>();
    Set<StreamInterface> units = identitySet();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof StreamInterface) {
        units.add((StreamInterface) unit);
        collect(byName, (StreamInterface) unit);
      }
      for (StreamInterface stream : unit.getInletStreams()) {
        collect(byName, stream);
      }
      for (StreamInterface stream : unit.getOutletStreams()) {
        collect(byName, stream);
      }
    }
    Set<String> taken = new LinkedHashSet<String>(byName.keySet());
    Map<String, String> changed = new LinkedHashMap<String, String>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof StreamInterface) {
        continue;
      }
      for (StreamInterface stream : unit.getOutletStreams()) {
        if (stream == null || units.contains(stream) || changed.containsKey(stream.getName())) {
          continue;
        }
        String old = stream.getName();
        Set<StreamInterface> sharing = byName.get(old);
        if (sharing == null || sharing.size() < 2) {
          continue;
        }
        String base = unit.getName() + " " + old;
        String name = base;
        for (int number = 2; !taken.add(name); number++) {
          name = base + " " + number;
        }
        stream.setName(name);
        changed.put(name, old);
      }
    }
    return Collections.unmodifiableMap(changed);
  }

  /**
   * Registers one stream by identity.
   *
   * @param byName streams by name
   * @param stream stream, or null
   */
  private static void collect(Map<String, Set<StreamInterface>> byName, StreamInterface stream) {
    if (stream != null) {
      byName.computeIfAbsent(stream.getName(), key -> identitySet()).add(stream);
    }
  }

  /** @return empty set that compares streams by identity */
  private static Set<StreamInterface> identitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
  }
}
