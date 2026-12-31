package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Traceable design-variable change evaluated during one engineering iteration.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringDesignVariable implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Design-variable key. */
  private final String key;
  /** Unit of the values. */
  private final String unit;
  /** Previously selected value, or null when no previous value exists. */
  private final Double previousValue;
  /** Required value from the update. */
  private final double requiredValue;
  /** Selected candidate value. */
  private final double selectedValue;
  /** Identifier of the selected candidate. */
  private final String selectedCandidateId;
  /** Identifier of the governing case. */
  private final String governingCaseId;
  /** Relative change from the previous value. */
  private final double relativeChange;
  /** Whether the update was applied. */
  private final boolean applied;

  /**
   * Captures a proposed update and its selection outcome.
   *
   * @param update proposed design update
   * @param previous previous value, or null when absent
   * @param selected selected value
   * @param relativeChange relative change from the previous value
   * @param applied whether the update was applied
   */
  EngineeringDesignVariable(EngineeringDesignUpdate update, EngineeringDesignValue previous, double selected,
      double relativeChange, boolean applied) {
    key = update.getKey();
    unit = update.getUnit();
    previousValue = previous == null ? null : Double.valueOf(previous.getValue());
    requiredValue = update.getRequiredValue();
    selectedValue = selected;
    selectedCandidateId = update.selectedCandidateId();
    governingCaseId = update.getGoverningCaseId();
    this.relativeChange = relativeChange;
    this.applied = applied;
  }

  /**
   * Returns the design-variable key.
   *
   * @return key
   */
  public String getKey() {
    return key;
  }

  /**
   * Returns the value unit.
   *
   * @return unit
   */
  public String getUnit() {
    return unit;
  }

  /**
   * Returns the previous value.
   *
   * @return previous value, or null when absent
   */
  public Double getPreviousValue() {
    return previousValue;
  }

  /**
   * Returns the required value.
   *
   * @return required value
   */
  public double getRequiredValue() {
    return requiredValue;
  }

  /**
   * Returns the selected value.
   *
   * @return selected value
   */
  public double getSelectedValue() {
    return selectedValue;
  }

  /**
   * Returns the selected candidate identifier.
   *
   * @return candidate identifier
   */
  public String getSelectedCandidateId() {
    return selectedCandidateId;
  }

  /**
   * Returns the governing case identifier.
   *
   * @return case identifier
   */
  public String getGoverningCaseId() {
    return governingCaseId;
  }

  /**
   * Returns the relative change.
   *
   * @return relative change from the previous value
   */
  public double getRelativeChange() {
    return relativeChange;
  }

  /**
   * Reports whether the update was applied.
   *
   * @return true when applied
   */
  public boolean isApplied() {
    return applied;
  }

  /**
   * Creates a map of the design-variable change.
   *
   * @return fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("key", key);
    result.put("unit", unit);
    result.put("previousValue", previousValue);
    result.put("requiredValue", Double.valueOf(requiredValue));
    result.put("selectedValue", Double.valueOf(selectedValue));
    result.put("selectedCandidateId", selectedCandidateId);
    result.put("governingCaseId", governingCaseId);
    result.put("relativeChange", Double.valueOf(relativeChange));
    result.put("applied", Boolean.valueOf(applied));
    return result;
  }
}
