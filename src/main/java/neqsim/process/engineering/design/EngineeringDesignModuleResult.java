package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Proposed values, checks, and evidence produced by one engineering design module.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringDesignModuleResult implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Module identifier. */
  private final String moduleId;
  /** Design method name. */
  private final String method;
  /** Design method version. */
  private final String methodVersion;
  /** Proposed design updates. */
  private final List<EngineeringDesignUpdate> updates;
  /** Proposed design constraints. */
  private final List<EngineeringDesignConstraint> constraints;
  /** Named evidence values. */
  private final Map<String, Object> evidence;
  /** Module warnings. */
  private final List<String> warnings;

  /**
   * Copies the builder's result collections.
   *
   * @param builder source of the result fields
   */
  private EngineeringDesignModuleResult(Builder builder) {
    moduleId = builder.moduleId;
    method = builder.method;
    methodVersion = builder.methodVersion;
    updates = Collections.unmodifiableList(new ArrayList<EngineeringDesignUpdate>(builder.updates));
    constraints = Collections.unmodifiableList(new ArrayList<EngineeringDesignConstraint>(builder.constraints));
    evidence = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(builder.evidence));
    warnings = Collections.unmodifiableList(new ArrayList<String>(builder.warnings));
  }

  /**
   * Creates a result builder.
   *
   * @param moduleId module identifier
   * @param method design method name
   * @param methodVersion design method version
   * @return a new builder
   */
  public static Builder builder(String moduleId, String method, String methodVersion) {
    return new Builder(moduleId, method, methodVersion);
  }

  /**
   * Returns the module identifier.
   *
   * @return module identifier
   */
  public String getModuleId() {
    return moduleId;
  }

  /**
   * Returns the design method.
   *
   * @return method name
   */
  public String getMethod() {
    return method;
  }

  /**
   * Returns the design method version.
   *
   * @return method version
   */
  public String getMethodVersion() {
    return methodVersion;
  }

  /**
   * Returns proposed updates.
   *
   * @return unmodifiable update list
   */
  public List<EngineeringDesignUpdate> getUpdates() {
    return updates;
  }

  /**
   * Returns proposed constraints.
   *
   * @return unmodifiable constraint list
   */
  public List<EngineeringDesignConstraint> getConstraints() {
    return constraints;
  }

  /**
   * Creates a map of evidence, warnings and result counts.
   *
   * @return result fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("moduleId", moduleId);
    result.put("method", method);
    result.put("methodVersion", methodVersion);
    result.put("evidence", new LinkedHashMap<String, Object>(evidence));
    result.put("warnings", new ArrayList<String>(warnings));
    result.put("proposedUpdateCount", Integer.valueOf(updates.size()));
    result.put("constraintCount", Integer.valueOf(constraints.size()));
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }

  /**
   * Builder for a module result.
   *
   * @author NeqSim team
   * @version 1.0
   */
  public static final class Builder {
    /** Module identifier. */
    private final String moduleId;
    /** Design method name. */
    private final String method;
    /** Design method version. */
    private final String methodVersion;
    /** Proposed updates. */
    private final List<EngineeringDesignUpdate> updates = new ArrayList<EngineeringDesignUpdate>();
    /** Proposed constraints. */
    private final List<EngineeringDesignConstraint> constraints = new ArrayList<EngineeringDesignConstraint>();
    /** Named evidence values. */
    private final Map<String, Object> evidence = new LinkedHashMap<String, Object>();
    /** Nonblank warnings. */
    private final List<String> warnings = new ArrayList<String>();

    /**
     * Initializes a builder.
     *
     * @param moduleId module identifier
     * @param method design method name
     * @param methodVersion design method version
     */
    private Builder(String moduleId, String method, String methodVersion) {
      this.moduleId = moduleId;
      this.method = method;
      this.methodVersion = methodVersion;
    }

    /**
     * Adds a proposed update.
     *
     * @param value update to add
     * @return this builder
     */
    public Builder addUpdate(EngineeringDesignUpdate value) {
      updates.add(value);
      return this;
    }

    /**
     * Adds a proposed constraint.
     *
     * @param value constraint to add
     * @return this builder
     */
    public Builder addConstraint(EngineeringDesignConstraint value) {
      constraints.add(value);
      return this;
    }

    /**
     * Adds or replaces a named evidence value.
     *
     * @param name evidence name
     * @param value evidence value
     * @return this builder
     */
    public Builder evidence(String name, Object value) {
      evidence.put(name, value);
      return this;
    }

    /**
     * Adds a nonblank warning after trimming it.
     *
     * @param value warning text; null or blank values are ignored
     * @return this builder
     */
    public Builder warning(String value) {
      if (value != null && !value.trim().isEmpty()) {
        warnings.add(value.trim());
      }
      return this;
    }

    /**
     * Builds a result from the current fields.
     *
     * @return module result
     */
    public EngineeringDesignModuleResult build() {
      return new EngineeringDesignModuleResult(this);
    }
  }
}
