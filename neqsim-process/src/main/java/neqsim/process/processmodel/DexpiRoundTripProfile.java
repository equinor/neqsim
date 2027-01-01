package neqsim.process.processmodel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Describes validation profiles for round-tripping DEXPI data through NeqSim.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class DexpiRoundTripProfile {
  /** Name identifying this validation profile. */
  private final String name;

  /**
   * Creates a validation profile with the supplied name.
   *
   * @param name profile name
   */
  private DexpiRoundTripProfile(String name) {
    this.name = name;
  }

  /**
   * Returns a minimal profile guaranteeing that imported data can be executed and exported.
   *
   * @return profile enforcing stream metadata and equipment tagging
   */
  public static DexpiRoundTripProfile minimalRunnableProfile() {
    return Holder.MINIMAL_RUNNABLE;
  }

  /**
   * Validates the supplied process system against the profile.
   *
   * @param processSystem process system produced from DEXPI data
   * @return validation result indicating success and listing violations
   */
  public ValidationResult validate(ProcessSystem processSystem) {
    Objects.requireNonNull(processSystem, "processSystem");
    List<String> violations = new ArrayList<>();

    long streamCount = processSystem.getUnitOperations().stream().filter(DexpiStream.class::isInstance).count();
    if (streamCount == 0) {
      violations.add("Process must contain at least one DexpiStream");
    }

    List<DexpiStream> streams = processSystem.getUnitOperations().stream().filter(DexpiStream.class::isInstance)
        .map(DexpiStream.class::cast).collect(Collectors.toList());
    for (DexpiStream stream : streams) {
      if (isBlank(stream.getName())) {
        violations.add("DexpiStream is missing a name");
      }
      if (isBlank(stream.getLineNumber()) && isBlank(stream.getFluidCode())) {
        violations
            .add("DexpiStream " + stream.getName() + " requires a line number or fluid code to preserve connectivity");
      }
      if (Double.isNaN(stream.getPressure(DexpiMetadata.DEFAULT_PRESSURE_UNIT))) {
        violations.add("DexpiStream " + stream.getName() + " is missing operating pressure metadata");
      }
      if (Double.isNaN(stream.getTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT))) {
        violations.add("DexpiStream " + stream.getName() + " is missing operating temperature metadata");
      }
      if (Double.isNaN(stream.getFlowRate(DexpiMetadata.DEFAULT_FLOW_UNIT))) {
        violations.add("DexpiStream " + stream.getName() + " is missing operating flow metadata");
      }
      if (!stream.isActive()) {
        violations.add("DexpiStream " + stream.getName() + " must be active after simulation");
      }
    }

    List<DexpiProcessUnit> units = processSystem.getUnitOperations().stream().filter(DexpiProcessUnit.class::isInstance)
        .map(DexpiProcessUnit.class::cast).collect(Collectors.toList());
    for (DexpiProcessUnit unit : units) {
      if (isBlank(unit.getName())) {
        violations.add("DexpiProcessUnit is missing a tag");
      }
      if (unit.getMappedEquipment() == null) {
        violations.add("DexpiProcessUnit " + unit.getName() + " lacks a mapped equipment enum");
      }
      if (isBlank(unit.getDexpiClass())) {
        violations.add("DexpiProcessUnit " + unit.getName() + " does not expose its original DEXPI class");
      }
    }

    boolean hasEquipment = processSystem.getUnitOperations().stream()
        .anyMatch(unit -> unit instanceof DexpiProcessUnit);
    if (!hasEquipment) {
      violations.add("Process must contain at least one DexpiProcessUnit");
    }

    return new ValidationResult(violations.isEmpty(), Collections.unmodifiableList(violations));
  }

  /**
   * Result of validating a process system against a DEXPI round-trip profile.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class ValidationResult {
    /** Whether the process system satisfies the profile. */
    private final boolean successful;

    /** Validation messages describing profile violations. */
    private final List<String> violations;

    /**
     * Creates a validation result.
     *
     * @param successful whether validation succeeded
     * @param violations validation messages
     */
    private ValidationResult(boolean successful, List<String> violations) {
      this.successful = successful;
      this.violations = violations;
    }

    /**
     * Indicates whether validation succeeded.
     *
     * @return true if validation passed, false otherwise
     */
    public boolean isSuccessful() {
      return successful;
    }

    /**
     * Detailed violations preventing the process from satisfying the profile.
     *
     * @return list of violation messages
     */
    public List<String> getViolations() {
      return violations;
    }
  }

  /**
   * Checks whether a value is null or contains only whitespace.
   *
   * @param value string to check
   * @return true if the value is null, empty, or whitespace-only
   */
  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  /**
   * Lazily holds the shared minimal runnable profile.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Holder {
    /** Shared minimal runnable profile instance. */
    private static final DexpiRoundTripProfile MINIMAL_RUNNABLE = new DexpiRoundTripProfile("minimalRunnable");

    /** Prevents instantiation of this holder class. */
    private Holder() {
    }
  }
}
