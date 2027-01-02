package neqsim.process.engineering.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.pid.PidDesignModel;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.engineering.pid.PidSimulationBindings;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Detached input evidence for one separator, one measured loop and its shutdown and relief tags. Capture while each
 * revision is current. The comparison complements graph and case review. It cannot establish the process connections,
 * transient response or adequacy of a protection function.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class SeparatorStudyInputs {
  /** Cumulative input requirements for a separator study. */
  public enum Study {
    /** Registered separator and retained case. */
    STEADY,
    /** Also require explicit inventory dimensions and an active measured loop. */
    DYNAMIC,
    /** Also require shutdown and relief bindings. */
    SAFETY
  }

  private final String projectId;
  private final String revision;
  private final Evidence steady = new Evidence();
  private final Evidence dynamic = new Evidence();
  private final Evidence safety = new Evidence();

  /**
   * Stores the revision key without retaining the process.
   *
   * @param project source project
   */
  private SeparatorStudyInputs(EngineeringProject project) {
    projectId = project.getProjectId();
    revision = project.getRevision();
  }

  /**
   * Reads the current bindings and configuration without running the process. Missing tags are findings for the
   * affected study. Stale bindings invalidate the entire capture.
   *
   * @param project source revision
   * @param pid drawing for this revision
   * @param bindings explicit drawing to runtime mappings
   * @param separatorName exact equipment name
   * @param measurementTag transmitter tag
   * @param controllerTag controller tag
   * @param shutdownTag shutdown valve tag
   * @param reliefTag safety relief valve tag
   * @return detached study inputs
   * @throws IllegalStateException if bindings are stale or for a different project
   */
  public static SeparatorStudyInputs capture(EngineeringProject project, PidDesignModel pid,
      PidSimulationBindings bindings, String separatorName, String measurementTag, String controllerTag,
      String shutdownTag, String reliefTag) {
    bindings.assertCurrent(project, pid);
    ProcessSystem process = project.getEngineeringProcessSystem();
    SeparatorStudyInputs inputs = new SeparatorStudyInputs(project);
    inputs.readVessel(process, separatorName);
    inputs.readLoop(process, pid, bindings, measurementTag, controllerTag);
    if (inputs.safety.bind(pid, bindings, shutdownTag, PidElementType.SHUTDOWN_VALVE)) {
      inputs.safety.values.put("shutdown class", bindings.resolveEquipment(shutdownTag, process).getClass().getName());
    }
    if (inputs.safety.bind(pid, bindings, reliefTag, PidElementType.SAFETY_RELIEF_VALVE)) {
      inputs.safety.values.put("relief class", bindings.resolveEquipment(reliefTag, process).getClass().getName());
    }
    return inputs;
  }

  /**
   * Requires supplied dimensions even when automatic sizing produced positive numbers.
   *
   * @param process executable process
   * @param name exact name
   */
  private void readVessel(ProcessSystem process, String name) {
    Separator vessel = null;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit.getName().equals(name)) {
        if (vessel != null || !(unit instanceof Separator)) {
          steady.issues.add("Ambiguous or wrong separator type for " + name);
          return;
        }
        vessel = (Separator) unit;
      }
    }
    if (vessel == null) {
      steady.issues.add("Missing separator " + name);
      return;
    }
    steady.targets.put("separator", name);
    steady.values.put("separator class", vessel.getClass().getName());
    dynamic.dimension("internal diameter (m)", vessel.isInternalDiameterSpecified(), vessel.getInternalDiameter());
    dynamic.dimension("length (m)", vessel.isSeparatorLengthSpecified(), vessel.getSeparatorLength());
    dynamic.values.put("orientation", vessel.getOrientation());
  }

  /**
   * Checks the actual transmitter object and reads setpoint configuration, never the measured value.
   *
   * @param process executable process
   * @param pid current drawing
   * @param bindings current bindings
   * @param sensorTag measurement tag
   * @param controlTag controller tag
   */
  private void readLoop(ProcessSystem process, PidDesignModel pid, PidSimulationBindings bindings, String sensorTag,
      String controlTag) {
    boolean measured = dynamic.bind(pid, bindings, sensorTag, PidElementType.MEASUREMENT);
    if (!dynamic.bind(pid, bindings, controlTag, PidElementType.CONTROLLER)) {
      return;
    }
    ControllerDeviceInterface controller = bindings.resolveController(controlTag, process);
    dynamic.values.put("controller class", controller.getClass().getName());
    if (measured) {
      MeasurementDeviceInterface sensor = bindings.resolveMeasurement(sensorTag, process);
      dynamic.values.put("measurement class", sensor.getClass().getName());
      if (controller.getTransmitter() != sensor) {
        dynamic.issues.add(controlTag + " does not use " + sensorTag);
      }
    }
    if (!controller.isActive()) {
      dynamic.issues.add("Inactive controller " + controlTag);
    }
    double setPoint = controller.getControllerSetPoint();
    String unit = controller.getUnit();
    if (!Double.isFinite(setPoint) || unit == null || unit.isBlank() || "[?]".equals(unit)) {
      dynamic.issues.add("Missing finite setpoint or unit for " + controlTag);
    } else {
      dynamic.values.put("setpoint", Double.toString(setPoint));
      dynamic.values.put("setpoint unit", unit);
    }
  }

  /**
   * Reports why a retained result needs review for this study. An empty list only establishes agreement of the checked
   * inputs. No result, approval or scenario is changed.
   *
   * @param review graph and case comparison in chronological order
   * @param caseId registered design case
   * @param proposed inputs from the proposed revision
   * @param study requested input scope
   * @return immutable findings, including old and new values for changes
   */
  public List<String> blockersFor(EngineeringCaseReview review, String caseId, SeparatorStudyInputs proposed,
      Study study) {
    Objects.requireNonNull(study, "study");
    EngineeringGraphDiff diff = review.getGraphDiff();
    if (!diff.getProjectId().equals(projectId) || !projectId.equals(proposed.projectId)
        || !diff.getFromRevision().equals(revision) || !diff.getToRevision().equals(proposed.revision)) {
      return List.of("Project or revision mismatch");
    }
    if (!review.getRetainedCaseIds().contains(caseId)) {
      return List.of("Case is not retained " + caseId);
    }
    List<String> reasons = new ArrayList<>();
    steady.compare(proposed.steady, review, caseId, reasons);
    if (study == Study.DYNAMIC || study == Study.SAFETY) {
      dynamic.compare(proposed.dynamic, review, caseId, reasons);
    }
    if (study == Study.SAFETY) {
      safety.compare(proposed.safety, review, caseId, reasons);
    }
    return List.copyOf(reasons);
  }

  /** Values and runtime identities required by one additional level of review. */
  private static final class Evidence {
    private final Map<String, String> values = new LinkedHashMap<>();
    private final Map<String, String> targets = new LinkedHashMap<>();
    private final List<String> issues = new ArrayList<>();

    /**
     * Records a drawing tag only in the required role.
     *
     * @param pid current drawing
     * @param bindings validated bindings
     * @param tag drawing tag
     * @param type required drawing role
     * @return whether the tag was bound
     */
    private boolean bind(PidDesignModel pid, PidSimulationBindings bindings, String tag, PidElementType type) {
      if (tag == null || tag.isBlank()
          || pid.getElements().stream().noneMatch(e -> tag.equals(e.getTag()) && type == e.getType())) {
        issues.add("Missing or wrong " + type + " tag " + tag);
        return false;
      }
      try {
        targets.put(type.name(), bindings.getSimulationName(tag));
      } catch (IllegalArgumentException unbound) {
        issues.add("Unbound " + type + " tag " + tag);
        return false;
      }
      values.put(type.name(), tag);
      return true;
    }

    /**
     * Records a physical inventory dimension.
     *
     * @param key quantity with unit
     * @param specified whether the dimension was supplied
     * @param value dimension in metres
     */
    private void dimension(String key, boolean specified, double value) {
      if (!specified || !Double.isFinite(value) || value <= 0.0) {
        issues.add("Missing explicit positive " + key);
      } else {
        values.put(key, Double.toString(value));
      }
    }

    /**
     * Checks both snapshots. A missing field is already reported by the corresponding capture.
     *
     * @param next proposed inputs
     * @param review case identity evidence
     * @param caseId design case
     * @param reasons accumulated blockers
     */
    private void compare(Evidence next, EngineeringCaseReview review, String caseId, List<String> reasons) {
      issues.forEach(issue -> reasons.add("Previous / " + issue));
      next.issues.forEach(issue -> reasons.add("Proposed / " + issue));
      values.forEach((key, value) -> {
        if (next.values.containsKey(key) && !Objects.equals(value, next.values.get(key))) {
          reasons.add("Changed " + key + " from " + value + " to " + next.values.get(key));
        }
      });
      targets.forEach((key, name) -> {
        String target = next.targets.get(key);
        if (target != null && !name.equals(target)) {
          reasons.add("Changed " + key + " target from " + name + " to " + target);
        } else if (target != null && !review.bindsBoth(caseId, name)) {
          reasons.add("Unregistered " + key + " target " + name + " for " + caseId);
        }
      });
    }
  }
}
