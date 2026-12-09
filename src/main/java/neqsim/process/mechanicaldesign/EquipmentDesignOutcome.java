package neqsim.process.mechanicaldesign;

import java.io.Serializable;

/**
 * Immutable outcome for one equipment item in a system mechanical design calculation.
 *
 * <p>
 * Failure details deliberately contain only the exception type and message. Stack traces remain in the application log
 * and are not copied into serialized engineering results.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class EquipmentDesignOutcome implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Status of an equipment design attempt. */
  public enum Status {
    /** The equipment design calculation completed and was included in system totals. */
    CALCULATED,

    /** The equipment design calculation failed and was excluded from system totals. */
    FAILED,

    /** The equipment was not attempted because fail-fast execution had stopped. */
    SKIPPED,
    /** The model object has no standalone physical equipment to size. */
    NOT_APPLICABLE,
    /** The equipment has no calculation through its native mechanical design entry point. */
    UNSUPPORTED,
    /** A useful component or process rating exists; complete equipment mass and footprint are outside scope. */
    PARTIAL
  }

  /** Name of the equipment item. */
  private final String equipmentName;
  /** Java type of the equipment, or an empty string when unavailable. */
  private final String equipmentType;
  /** Status of the design attempt. */
  private final Status status;
  /** Exception class name for a failure, otherwise null. */
  private final String errorType;
  /** Failure or skip message, otherwise null. */
  private final String message;

  /**
   * Creates an equipment outcome.
   *
   * @param equipmentName name of the equipment
   * @param equipmentType equipment Java type, or an empty string
   * @param status status of the design attempt
   * @param errorType exception class name for a failure, otherwise null
   * @param message failure or skip message, otherwise null
   */
  private EquipmentDesignOutcome(String equipmentName, String equipmentType, Status status, String errorType,
      String message) {
    this.equipmentName = equipmentName;
    this.equipmentType = equipmentType;
    this.status = status;
    this.errorType = errorType;
    this.message = message;
  }

  /**
   * Create a successful outcome.
   *
   * @param equipmentName equipment name
   * @param equipmentType equipment Java type
   * @return calculated outcome
   */
  public static EquipmentDesignOutcome calculated(String equipmentName, String equipmentType) {
    return new EquipmentDesignOutcome(equipmentName, equipmentType, Status.CALCULATED, null, null);
  }

  /**
   * Create a failed outcome.
   *
   * @param equipmentName equipment name
   * @param equipmentType equipment Java type, or an empty string when the equipment could not be resolved
   * @param exception calculation exception
   * @return failed outcome
   */
  public static EquipmentDesignOutcome failed(String equipmentName, String equipmentType, Exception exception) {
    String failureMessage = exception.getMessage();
    if (failureMessage == null || failureMessage.trim().isEmpty()) {
      failureMessage = "No error message was provided";
    }
    return new EquipmentDesignOutcome(equipmentName, equipmentType, Status.FAILED, exception.getClass().getName(),
        failureMessage);
  }

  /**
   * Records a confirmed computational object or an equipment type requiring another design method.
   *
   * @param equipmentName process name
   * @param equipmentType fully qualified runtime class
   * @param physical whether the object requires mechanical sizing
   * @return classification excluded from the mechanical aggregates
   */
  static EquipmentDesignOutcome withoutSizing(String equipmentName, String equipmentType, boolean physical) {
    return new EquipmentDesignOutcome(equipmentName, equipmentType,
        physical ? Status.UNSUPPORTED : Status.NOT_APPLICABLE, null,
        physical ? "No equipment-specific calculation through getMechanicalDesign(); check the equipment design basis"
            : "This process model object has no standalone mechanical equipment");
  }

  /**
   * Records an explicit partial equipment boundary supplied by its calculation.
   *
   * @param equipmentName model identifier
   * @param equipmentType fully qualified class name
   * @param design calculator with a documented scope
   * @return partial result with the engineering quantity and its scope
   */
  static EquipmentDesignOutcome partial(String equipmentName, String equipmentType, PartialEquipmentDesign design) {
    return new EquipmentDesignOutcome(equipmentName, equipmentType, Status.PARTIAL, null,
        design.getSizeDescription() + " | " + design.getScopeDescription());
  }

  /**
   * Create a skipped outcome.
   *
   * @param equipmentName equipment name
   * @return skipped outcome
   */
  public static EquipmentDesignOutcome skipped(String equipmentName) {
    return new EquipmentDesignOutcome(equipmentName, "", Status.SKIPPED, null,
        "Not attempted because fail-fast execution stopped after an earlier failure");
  }

  /**
   * Returns the equipment name.
   *
   * @return equipment name
   */
  public String getEquipmentName() {
    return equipmentName;
  }

  /**
   * Returns the equipment type.
   *
   * @return equipment Java type, or an empty string when unavailable
   */
  public String getEquipmentType() {
    return equipmentType;
  }

  /**
   * Returns the outcome status.
   *
   * @return outcome status
   */
  public Status getStatus() {
    return status;
  }

  /**
   * Returns the failure exception type.
   *
   * @return exception class name for a failed outcome, otherwise {@code null}
   */
  public String getErrorType() {
    return errorType;
  }

  /**
   * Returns the outcome message.
   *
   * @return failure or skip message, otherwise {@code null}
   */
  public String getMessage() {
    return message;
  }

  /**
   * Checks whether the equipment was calculated successfully.
   *
   * @return {@code true} only when the calculation completed successfully
   */
  public boolean isCalculated() {
    return status == Status.CALCULATED;
  }
}
