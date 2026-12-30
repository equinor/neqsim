package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One traceable scalar in the evolving engineering design state.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringDesignValue implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Design-state key. */
  private final String key;
  /** Finite scalar value. */
  private final double value;
  /** Unit of the value. */
  private final String unit;
  /** Module supplying the selected proposal. */
  private final String sourceModule;
  /** Governing case identifier, if any. */
  private final String governingCaseId;
  /** Iteration in which the value was selected. */
  private final int iteration;

  /**
   * Creates a traceable design value.
   *
   * @param key design-state key
   * @param value finite scalar value
   * @param unit value unit
   * @param sourceModule module supplying the proposal
   * @param governingCaseId governing case identifier, or null when not case-specific
   * @param iteration selection iteration
   * @throws IllegalArgumentException if required text is blank or the value is not finite
   */
  public EngineeringDesignValue(String key, double value, String unit, String sourceModule, String governingCaseId,
      int iteration) {
    this.key = requireText(key, "key");
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("value must be finite");
    }
    this.value = value;
    this.unit = requireText(unit, "unit");
    this.sourceModule = requireText(sourceModule, "sourceModule");
    this.governingCaseId = governingCaseId == null ? "" : governingCaseId.trim();
    this.iteration = iteration;
  }

  /**
   * Returns the design-state key.
   *
   * @return key
   */
  public String getKey() {
    return key;
  }

  /**
   * Returns the scalar value.
   *
   * @return value
   */
  public double getValue() {
    return value;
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
   * Returns the source module.
   *
   * @return module that supplied the selected governing proposal
   */
  public String getSourceModule() {
    return sourceModule;
  }

  /**
   * Returns the governing case identifier.
   *
   * @return case ID, or an empty string when not case-specific
   */
  public String getGoverningCaseId() {
    return governingCaseId;
  }

  /**
   * Returns the selection iteration.
   *
   * @return design-loop iteration in which this value was selected
   */
  public int getIteration() {
    return iteration;
  }

  /**
   * Creates a map of the value and its provenance.
   *
   * @return value fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("key", key);
    result.put("value", Double.valueOf(value));
    result.put("unit", unit);
    result.put("sourceModule", sourceModule);
    result.put("governingCaseId", governingCaseId);
    result.put("iteration", Integer.valueOf(iteration));
    return result;
  }

  /**
   * Requires and trims a nonblank value.
   *
   * @param value value to validate
   * @param name field name for the error
   * @return trimmed value
   * @throws IllegalArgumentException if the value is blank
   */
  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value.trim();
  }
}
