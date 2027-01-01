package neqsim.integration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Core framework for validating NeqSim simulations before execution.
 *
 * <p>
 * <b>Purpose:</b> Detect setup errors early (missing mixing rules, invalid parameters, unconverged state) before
 * long-running simulations. Enables AI agents to self-correct and provides developers with clear error messages.
 *
 * <p>
 * <b>Usage:</b>
 *
 * <pre>
 * SystemInterface system = new SystemSrkEos(...);
 * system.addComponent("methane", 0.5);
 * // Missing: system.setMixingRule("classic")
 *
 * ValidationResult result = system.validate();
 * if (!result.isReady()) {
 *   System.err.println(result.getErrorsSummary());
 *   // Output: "Validation failed: Mixing rule not set for SystemSrkEos"
 * }
 * </pre>
 *
 * @author NeqSim
 * @version 1.0
 */
public class ValidationFramework {

  /**
   * Creates a validation framework instance.
   */
  public ValidationFramework() {
  }

  /**
   * Validation error with severity and remediation advice.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class ValidationError {
    /**
     * Severity classification for validation errors.
     *
     * @author NeqSim
     * @version 1.0
     */
    public enum Severity {
      /** Prevents the simulation from running. */
      CRITICAL, // Prevents execution
      /** May lead to incorrect simulation results. */
      MAJOR, // May cause incorrect results
      /** Indicates an unexpected but non-fatal condition. */
      MINOR // Unexpected but not fatal
    }

    /** Severity assigned to the validation error. */
    private final Severity severity;
    /** Validation area associated with the error. */
    private final String category; // "thermo", "equipment", "stream"
    /** Description of the validation failure. */
    private final String message;
    /** Recommended action to resolve the failure. */
    private final String remediation; // How to fix

    /**
     * Creates a validation error with remediation advice.
     *
     * @param severity error severity
     * @param category validation area
     * @param message description of the failure
     * @param remediation recommended corrective action
     */
    public ValidationError(Severity severity, String category, String message, String remediation) {
      this.severity = severity;
      this.category = category;
      this.message = message;
      this.remediation = remediation;
    }

    /**
     * Returns the error severity.
     *
     * @return error severity
     */
    public Severity getSeverity() {
      return severity;
    }

    /**
     * Returns the validation area.
     *
     * @return validation area
     */
    public String getCategory() {
      return category;
    }

    /**
     * Returns the failure description.
     *
     * @return failure description
     */
    public String getMessage() {
      return message;
    }

    /**
     * Returns the recommended corrective action.
     *
     * @return remediation advice
     */
    public String getRemediation() {
      return remediation;
    }

    /**
     * Formats the error and its remediation as text.
     *
     * @return formatted error description
     */
    @Override
    public String toString() {
      return String.format("[%s] %s: %s\nFix: %s", severity, category, message, remediation);
    }
  }

  /**
   * Validation warning for potentially problematic but non-blocking issues.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class ValidationWarning {
    /** Validation area associated with the warning. */
    private final String category;
    /** Description of the condition. */
    private final String message;
    /** Recommended action for the condition. */
    private final String suggestion;

    /**
     * Creates a non-blocking validation warning.
     *
     * @param category validation area
     * @param message warning description
     * @param suggestion recommended action
     */
    public ValidationWarning(String category, String message, String suggestion) {
      this.category = category;
      this.message = message;
      this.suggestion = suggestion;
    }

    /**
     * Returns the validation area.
     *
     * @return validation area
     */
    public String getCategory() {
      return category;
    }

    /**
     * Returns the warning description.
     *
     * @return warning description
     */
    public String getMessage() {
      return message;
    }

    /**
     * Returns the recommended action.
     *
     * @return suggested action
     */
    public String getSuggestion() {
      return suggestion;
    }

    /**
     * Formats the warning and its suggestion as text.
     *
     * @return formatted warning description
     */
    @Override
    public String toString() {
      return String.format("[%s] %s\nSuggestion: %s", category, message, suggestion);
    }
  }

  /**
   * Result of validation, containing errors, warnings, and readiness status.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class ValidationResult {
    /** Blocking and non-blocking validation errors. */
    private final List<ValidationError> errors;
    /** Non-blocking validation warnings. */
    private final List<ValidationWarning> warnings;
    /** Timestamp of this validation result in milliseconds since the epoch. */
    private final long validationTimeMs;
    /** Name or type of the object that was validated. */
    private final String validatedObject; // Object type or name

    /**
     * Creates an empty result for the named object.
     *
     * @param validatedObject object name or type
     */
    public ValidationResult(String validatedObject) {
      this.validatedObject = validatedObject;
      this.errors = new ArrayList<>();
      this.warnings = new ArrayList<>();
      this.validationTimeMs = System.currentTimeMillis();
    }

    /**
     * Adds an error to this result.
     *
     * @param error validation error to add
     */
    public void addError(ValidationError error) {
      errors.add(error);
    }

    /**
     * Adds a warning to this result.
     *
     * @param warning validation warning to add
     */
    public void addWarning(ValidationWarning warning) {
      warnings.add(warning);
    }

    /**
     * Tells whether the result is ready to proceed.
     *
     * @return false only when at least one critical error exists
     */
    public boolean isReady() {
      // Only CRITICAL errors block execution
      return errors.stream().noneMatch(e -> e.getSeverity() == ValidationError.Severity.CRITICAL);
    }

    /**
     * Returns the validation errors.
     *
     * @return unmodifiable list of errors
     */
    public List<ValidationError> getErrors() {
      return Collections.unmodifiableList(errors);
    }

    /**
     * Returns the validation warnings.
     *
     * @return unmodifiable list of warnings
     */
    public List<ValidationWarning> getWarnings() {
      return Collections.unmodifiableList(warnings);
    }

    /**
     * Returns only the critical errors.
     *
     * @return critical errors
     */
    public List<ValidationError> getCriticalErrors() {
      return errors.stream().filter(e -> e.getSeverity() == ValidationError.Severity.CRITICAL)
          .collect(Collectors.toList());
    }

    /**
     * Returns the validation timestamp.
     *
     * @return timestamp in milliseconds since the epoch
     */
    public long getValidationTimeMs() {
      return validationTimeMs;
    }

    /**
     * Builds a text summary of the validation errors.
     *
     * @return error summary
     */
    public String getErrorsSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("Validation failed for: ").append(validatedObject).append("\n");
      if (errors.isEmpty()) {
        sb.append("No critical errors, but warnings exist:\n");
      }
      for (ValidationError error : errors) {
        sb.append("  ").append(error).append("\n");
      }
      return sb.toString();
    }

    /**
     * Builds a text summary of the validation warnings.
     *
     * @return warning summary
     */
    public String getWarningsSummary() {
      if (warnings.isEmpty()) {
        return "No warnings.";
      }
      StringBuilder sb = new StringBuilder();
      for (ValidationWarning warning : warnings) {
        sb.append("  ").append(warning).append("\n");
      }
      return sb.toString();
    }

    /**
     * Formats the readiness and finding counts.
     *
     * @return concise result description
     */
    @Override
    public String toString() {
      return String.format("ValidationResult{object=%s, ready=%s, errors=%d, warnings=%d, time=%dms}", validatedObject,
          isReady(), errors.size(), warnings.size(), validationTimeMs);
    }
  }

  /**
   * Interface for validatable objects (systems, streams, equipment).
   */
  public interface Validatable {
    /**
     * Validate this object's state and configuration.
     *
     * @return ValidationResult with errors, warnings, and readiness status
     */
    ValidationResult validate();

    /**
     * Get a human-readable name for this object (used in error messages).
     *
     * @return the validation name
     */
    String getValidationName();
  }

  /**
   * Context for validation, allowing cross-object checks.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class ValidationContext {
    /** Values shared among validation checks. */
    private final Map<String, Object> context;
    /** Names of objects that have already been checked. */
    private final List<String> checkedObjects;

    /**
     * Creates an empty validation context.
     */
    public ValidationContext() {
      this.context = new HashMap<>();
      this.checkedObjects = new ArrayList<>();
    }

    /**
     * Stores a value in the validation context.
     *
     * @param key context key
     * @param value value associated with the key
     */
    public void put(String key, Object value) {
      context.put(key, value);
    }

    /**
     * Retrieves a value from the validation context.
     *
     * @param key context key
     * @return associated value, or null when the key is absent
     */
    public Object get(String key) {
      return context.get(key);
    }

    /**
     * Records that an object has been checked.
     *
     * @param objectName object name
     */
    public void recordCheck(String objectName) {
      checkedObjects.add(objectName);
    }

    /**
     * Checks whether an object has already been checked.
     *
     * @param objectName object name
     * @return true when the object has been recorded
     */
    public boolean hasBeenChecked(String objectName) {
      return checkedObjects.contains(objectName);
    }

    /**
     * Returns the names of the checked objects.
     *
     * @return unmodifiable list of object names
     */
    public List<String> getCheckedObjects() {
      return Collections.unmodifiableList(checkedObjects);
    }
  }

  /**
   * Standard error messages for common validation failures.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class CommonErrors {
    /** Error shown when a multi-component system has no mixing rule. */
    public static final String MIXING_RULE_NOT_SET = "Mixing rule not set for thermodynamic system";
    /** Suggested action for a missing mixing rule. */
    public static final String REMEDIATION_MIXING_RULE = "Call system.setMixingRule(\"classic\") or system.setMixingRule(int rulenumber)";

    /** Error shown when a thermodynamic system has no components. */
    public static final String NO_COMPONENTS = "No components added to thermodynamic system";
    /** Suggested action for a thermodynamic system with no components. */
    public static final String REMEDIATION_NO_COMPONENTS = "Add at least one component: system.addComponent(\"methane\", 0.5)";

    /** Error shown when the component database has not been created. */
    public static final String DATABASE_NOT_CREATED = "Component database not created";
    /** Suggested action for a missing component database. */
    public static final String REMEDIATION_DATABASE = "Call system.createDatabase(true) after adding components";

    /** Error shown when equipment has no feed stream. */
    public static final String FEED_STREAM_NOT_SET = "No feed stream connected to equipment";
    /** Suggested action for equipment with no feed stream. */
    public static final String REMEDIATION_FEED_STREAM = "Call equipment.addFeedStream(stream) or pass stream to constructor";

    /** Error shown when pressure is nonpositive. */
    public static final String INVALID_PRESSURE = "Pressure value is invalid (negative or zero)";
    /** Suggested action for an invalid pressure. */
    public static final String REMEDIATION_INVALID_PRESSURE = "Set positive pressure: stream.setPressure(value) where value > 0";

    /** Error shown when temperature is below absolute zero. */
    public static final String INVALID_TEMPERATURE = "Temperature value is invalid (below absolute zero)";
    /** Suggested action for an invalid temperature. */
    public static final String REMEDIATION_INVALID_TEMPERATURE = "Set temperature above absolute zero: stream.setTemperature(value) where value > 0 K";

    /** Error shown when component mole fractions do not sum to one. */
    public static final String COMPOSITION_SUM_NOT_UNITY = "Component mole fractions do not sum to ~1.0";
    /** Suggested action for an invalid composition sum. */
    public static final String REMEDIATION_COMPOSITION = "Normalize mole fractions so they sum to 1.0";

    /** Error shown when a thermodynamic system is not initialized. */
    public static final String SYSTEM_NOT_INITIALIZED = "Thermodynamic system not initialized";
    /** Suggested action for an uninitialized thermodynamic system. */
    public static final String REMEDIATION_SYSTEM_INIT = "Call system.init(0) after setting composition";

    /** Error shown when a stream has not been run. */
    public static final String STREAM_NOT_RUN = "Stream has not been executed";
    /** Suggested action for an unrun stream. */
    public static final String REMEDIATION_STREAM_RUN = "Call stream.run() to calculate properties";

    /**
     * Creates the common-error constants holder.
     */
    public CommonErrors() {
    }
  }

  /**
   * Utility for custom validation rules.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class ValidationBuilder {
    /** Result accumulated by this builder. */
    private final ValidationResult result;

    /**
     * Creates a builder for the named object.
     *
     * @param objectName validated object name
     */
    public ValidationBuilder(String objectName) {
      this.result = new ValidationResult(objectName);
    }

    /**
     * Adds an error when the condition is false.
     *
     * @param condition condition that must hold
     * @param errorMsg error description
     * @param remediation recommended corrective action
     * @return this builder
     */
    public ValidationBuilder checkTrue(boolean condition, String errorMsg, String remediation) {
      if (!condition) {
        result.addError(new ValidationError(ValidationError.Severity.CRITICAL, "validation", errorMsg, remediation));
      }
      return this;
    }

    /**
     * Adds an error when the supplied object is null.
     *
     * @param obj object to check
     * @param fieldName field name used in the error description
     * @return this builder
     */
    public ValidationBuilder checkNotNull(Object obj, String fieldName) {
      if (obj == null) {
        result.addError(new ValidationError(ValidationError.Severity.CRITICAL, "validation", fieldName + " is null",
            "Initialize " + fieldName + " before validation"));
      }
      return this;
    }

    /**
     * Adds an error when a value is outside the inclusive range.
     *
     * @param value value to check
     * @param min minimum allowed value
     * @param max maximum allowed value
     * @param fieldName field name used in the error description
     * @return this builder
     */
    public ValidationBuilder checkRange(double value, double min, double max, String fieldName) {
      if (value < min || value > max) {
        result.addError(new ValidationError(ValidationError.Severity.MAJOR, "range",
            fieldName + " is out of range [" + min + ", " + max + "]", "Set " + fieldName + " within valid range"));
      }
      return this;
    }

    /**
     * Adds a non-blocking warning.
     *
     * @param category warning category
     * @param message warning description
     * @param suggestion recommended action
     * @return this builder
     */
    public ValidationBuilder addWarning(String category, String message, String suggestion) {
      result.addWarning(new ValidationWarning(category, message, suggestion));
      return this;
    }

    /**
     * Returns the accumulated validation result.
     *
     * @return built validation result
     */
    public ValidationResult build() {
      return result;
    }
  }

  /**
   * Convenience method for creating a validation builder.
   *
   * @param objectName the name of the object being validated
   * @return a new ValidationBuilder instance
   */
  public static ValidationBuilder validate(String objectName) {
    return new ValidationBuilder(objectName);
  }

  /**
   * Composite validation for multiple validatable objects.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class CompositeValidator {
    /** Objects included in the composite validation. */
    private final List<Validatable> objects;
    /** Identifier used for the composite result. */
    private final String compositeId;

    /**
     * Creates a composite validator for the supplied objects.
     *
     * @param compositeId identifier for the combined result
     * @param objects objects to validate
     */
    public CompositeValidator(String compositeId, Validatable... objects) {
      this.compositeId = compositeId;
      this.objects = Arrays.asList(objects);
    }

    /**
     * Validates every object and combines their findings.
     *
     * @return combined result containing findings from all objects
     */
    public ValidationResult validateAll() {
      ValidationResult composite = new ValidationResult(compositeId);

      for (Validatable obj : objects) {
        ValidationResult result = obj.validate();
        for (ValidationError error : result.getErrors()) {
          composite.addError(error);
        }
        for (ValidationWarning warning : result.getWarnings()) {
          composite.addWarning(warning);
        }
      }

      return composite;
    }

    /**
     * Validates objects until one is ready to proceed.
     *
     * @return result with a critical error only when no object is ready
     */
    public ValidationResult validateAny() {
      // Returns success if ANY object validates successfully
      ValidationResult composite = new ValidationResult(compositeId);

      boolean anySucceeded = false;
      for (Validatable obj : objects) {
        ValidationResult result = obj.validate();
        if (result.isReady()) {
          anySucceeded = true;
          break;
        }
      }

      if (!anySucceeded) {
        composite.addError(new ValidationError(ValidationError.Severity.CRITICAL, "composite",
            "No objects in the composite validation passed", "Fix errors in at least one object"));
      }

      return composite;
    }
  }
}
