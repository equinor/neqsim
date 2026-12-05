package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Convergence evidence covering both physical design variables and simulated process values.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringConvergenceReport implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Maximum relative change among design variables. */
  private final double maximumDesignVariableRelativeChange;
  /** Maximum relative change among process values. */
  private final double maximumProcessValueRelativeChange;
  /** Relative-change tolerance for process values. */
  private final double processValueTolerance;
  /** Number of satisfied constraints. */
  private final int satisfiedConstraintCount;
  /** Total number of constraints. */
  private final int constraintCount;
  /** Whether design variables meet the stability criterion. */
  private final boolean designVariablesStable;
  /** Whether process values meet the stability criterion. */
  private final boolean processValuesStable;
  /** Whether the case runs succeeded. */
  private final boolean caseRunsSuccessful;

  /**
   * Creates the convergence evidence for one iteration.
   *
   * @param maximumDesignVariableRelativeChange maximum relative design-variable change
   * @param maximumProcessValueRelativeChange maximum relative process-value change
   * @param processValueTolerance process-value relative-change tolerance
   * @param satisfiedConstraintCount number of satisfied constraints
   * @param constraintCount total constraint count
   * @param designVariablesStable whether design variables are stable
   * @param processValuesStable whether process values are stable
   * @param caseRunsSuccessful whether case runs succeeded
   */
  EngineeringConvergenceReport(double maximumDesignVariableRelativeChange, double maximumProcessValueRelativeChange,
      double processValueTolerance, int satisfiedConstraintCount, int constraintCount, boolean designVariablesStable,
      boolean processValuesStable, boolean caseRunsSuccessful) {
    this.maximumDesignVariableRelativeChange = maximumDesignVariableRelativeChange;
    this.maximumProcessValueRelativeChange = maximumProcessValueRelativeChange;
    this.processValueTolerance = processValueTolerance;
    this.satisfiedConstraintCount = satisfiedConstraintCount;
    this.constraintCount = constraintCount;
    this.designVariablesStable = designVariablesStable;
    this.processValuesStable = processValuesStable;
    this.caseRunsSuccessful = caseRunsSuccessful;
  }

  /**
   * Returns the maximum process-value relative change.
   *
   * @return maximum relative change
   */
  public double getMaximumProcessValueRelativeChange() {
    return maximumProcessValueRelativeChange;
  }

  /**
   * Returns the maximum design-variable relative change.
   *
   * @return maximum relative change
   */
  public double getMaximumDesignVariableRelativeChange() {
    return maximumDesignVariableRelativeChange;
  }

  /**
   * Returns the process-value tolerance.
   *
   * @return relative-change tolerance
   */
  public double getProcessValueTolerance() {
    return processValueTolerance;
  }

  /**
   * Returns the number of satisfied constraints.
   *
   * @return satisfied constraint count
   */
  public int getSatisfiedConstraintCount() {
    return satisfiedConstraintCount;
  }

  /**
   * Returns the total constraint count.
   *
   * @return constraint count
   */
  public int getConstraintCount() {
    return constraintCount;
  }

  /**
   * Reports design-variable stability.
   *
   * @return true when design variables are stable
   */
  public boolean areDesignVariablesStable() {
    return designVariablesStable;
  }

  /**
   * Reports process-value stability.
   *
   * @return true when process values are stable
   */
  public boolean areProcessValuesStable() {
    return processValuesStable;
  }

  /**
   * Reports case-run success.
   *
   * @return true when case runs succeeded
   */
  public boolean areCaseRunsSuccessful() {
    return caseRunsSuccessful;
  }

  /**
   * Checks stability, case success and constraint satisfaction.
   *
   * @return true when all convergence criteria are satisfied
   */
  public boolean isConverged() {
    return designVariablesStable && processValuesStable && caseRunsSuccessful
        && satisfiedConstraintCount == constraintCount;
  }

  /**
   * Creates a map of convergence evidence.
   *
   * @return report fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("maximumDesignVariableRelativeChange", Double.valueOf(maximumDesignVariableRelativeChange));
    result.put("maximumProcessValueRelativeChange", Double.valueOf(maximumProcessValueRelativeChange));
    result.put("processValueTolerance", Double.valueOf(processValueTolerance));
    result.put("satisfiedConstraintCount", Integer.valueOf(satisfiedConstraintCount));
    result.put("constraintCount", Integer.valueOf(constraintCount));
    result.put("designVariablesStable", Boolean.valueOf(designVariablesStable));
    result.put("processValuesStable", Boolean.valueOf(processValuesStable));
    result.put("caseRunsSuccessful", Boolean.valueOf(caseRunsSuccessful));
    result.put("converged", Boolean.valueOf(isConverged()));
    return result;
  }
}
