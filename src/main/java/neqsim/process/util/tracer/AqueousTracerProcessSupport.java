package neqsim.process.util.tracer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.mixer.StaticMixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Read-only preflight for the explicitly qualified native steady aqueous-tracer equipment set.
 *
 * <p>
 * Run this before a tracer flowsheet. Merely inheriting from a qualified class cannot establish that an override
 * transports passive state: an equipment model may reconstruct only EOS species. This conservative check inspects every
 * registered unit, even one currently carrying no tracer, and rejects arbitrary custom/subclass ports and dynamic
 * vessel calculations. It never supplies transport, computes a missing outlet amount or modifies process scheduling.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AqueousTracerProcessSupport {
  /** Utility class; no instances. */
  private AqueousTracerProcessSupport() {
  }

  /**
   * Lists every registered unit outside the qualified algebraic transport contract.
   *
   * @param process process whose entire registered material workflow is to be qualified
   * @return immutable explanatory issues, empty only for the supported equipment set
   */
  public static List<String> coverageIssues(ProcessSystem process) {
    if (process == null) {
      throw new IllegalArgumentException("Process is required");
    }
    List<String> issues = new ArrayList<String>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      Class<?> type = unit.getClass();
      if (type != Stream.class && type != Mixer.class && type != StaticMixer.class && type != Separator.class
          && type != ThreePhaseSeparator.class && type != Splitter.class && type != Recycle.class) {
        issues.add(unit.getName() + ": native aqueous-tracer transport is not qualified for " + type.getName());
      } else if (type == Recycle.class && unit.isLockedInactive()) {
        issues.add(unit.getName() + ": locked recycle tracer transport must be unlocked and solved explicitly");
      } else if ((type == Separator.class || type == ThreePhaseSeparator.class) && !unit.getCalculateSteadyState()) {
        issues.add(unit.getName() + ": dynamic vessel tracer inventory and residence time are not implemented");
      }
    }
    return Collections.unmodifiableList(issues);
  }

  /**
   * Requires complete registered-equipment coverage before a steady tracer process run.
   *
   * @param process process to check without executing or mutating it
   * @throws UnsupportedOperationException if any registered unit is outside the qualified contract
   */
  public static void requireSupported(ProcessSystem process) {
    List<String> issues = coverageIssues(process);
    if (!issues.isEmpty()) {
      throw new UnsupportedOperationException("Aqueous tracer process coverage: " + issues);
    }
  }
}
