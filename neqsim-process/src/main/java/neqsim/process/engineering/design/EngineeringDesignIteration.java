package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.engineering.designcase.EngineeringCaseRunReport;

/**
 * Immutable evidence for one process/design iteration.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringDesignIteration implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Iteration number. */
  private final int number;
  /** Case-run report. */
  private final EngineeringCaseRunReport caseReport;
  /** Results from the design modules. */
  private final List<EngineeringDesignModuleResult> moduleResults;
  /** Constraint evaluation results. */
  private final List<EngineeringConstraintResult> constraintResults;
  /** Number of applied updates. */
  private final int appliedUpdateCount;
  /** Maximum relative change in the iteration. */
  private final double maximumRelativeChange;
  /** Design-variable snapshot. */
  private final List<EngineeringDesignVariable> designVariables;
  /** Convergence evidence. */
  private final EngineeringConvergenceReport convergenceReport;

  /**
   * Creates iteration evidence and copies its result lists.
   *
   * @param number iteration number
   * @param caseReport case-run report
   * @param moduleResults design-module results
   * @param constraintResults constraint results
   * @param appliedUpdateCount number of applied updates
   * @param maximumRelativeChange maximum relative change
   * @param designVariables design-variable snapshot
   * @param convergenceReport convergence evidence
   */
  EngineeringDesignIteration(int number, EngineeringCaseRunReport caseReport,
      List<EngineeringDesignModuleResult> moduleResults, List<EngineeringConstraintResult> constraintResults,
      int appliedUpdateCount, double maximumRelativeChange, List<EngineeringDesignVariable> designVariables,
      EngineeringConvergenceReport convergenceReport) {
    this.number = number;
    this.caseReport = caseReport;
    this.moduleResults = Collections.unmodifiableList(new ArrayList<EngineeringDesignModuleResult>(moduleResults));
    this.constraintResults = Collections
        .unmodifiableList(new ArrayList<EngineeringConstraintResult>(constraintResults));
    this.appliedUpdateCount = appliedUpdateCount;
    this.maximumRelativeChange = maximumRelativeChange;
    this.designVariables = Collections.unmodifiableList(new ArrayList<EngineeringDesignVariable>(designVariables));
    this.convergenceReport = convergenceReport;
  }

  /**
   * Returns the iteration number.
   *
   * @return iteration number
   */
  public int getNumber() {
    return number;
  }

  /**
   * Returns the case-run report.
   *
   * @return case-run report
   */
  public EngineeringCaseRunReport getCaseReport() {
    return caseReport;
  }

  /**
   * Returns the applied update count.
   *
   * @return number of applied updates
   */
  public int getAppliedUpdateCount() {
    return appliedUpdateCount;
  }

  /**
   * Returns the maximum relative change.
   *
   * @return maximum relative change
   */
  public double getMaximumRelativeChange() {
    return maximumRelativeChange;
  }

  /**
   * Returns the module results.
   *
   * @return unmodifiable module-result list
   */
  public List<EngineeringDesignModuleResult> getModuleResults() {
    return moduleResults;
  }

  /**
   * Returns the constraint results.
   *
   * @return unmodifiable constraint-result list
   */
  public List<EngineeringConstraintResult> getConstraintResults() {
    return constraintResults;
  }

  /**
   * Returns the design-variable snapshot.
   *
   * @return unmodifiable design-variable list
   */
  public List<EngineeringDesignVariable> getDesignVariables() {
    return designVariables;
  }

  /**
   * Returns the convergence evidence.
   *
   * @return convergence report
   */
  public EngineeringConvergenceReport getConvergenceReport() {
    return convergenceReport;
  }

  /**
   * Checks every recorded constraint.
   *
   * @return true if all constraints are satisfied, including when there are none
   */
  public boolean areAllConstraintsSatisfied() {
    for (EngineeringConstraintResult result : constraintResults) {
      if (!result.isSatisfied()) {
        return false;
      }
    }
    return true;
  }

  /**
   * Creates a map of the iteration evidence.
   *
   * @return iteration fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("iteration", Integer.valueOf(number));
    result.put("caseRun", caseReport.toMap());
    List<Map<String, Object>> modules = new ArrayList<Map<String, Object>>();
    for (EngineeringDesignModuleResult module : moduleResults) {
      modules.add(module.toMap());
    }
    result.put("modules", modules);
    List<Map<String, Object>> constraints = new ArrayList<Map<String, Object>>();
    for (EngineeringConstraintResult constraint : constraintResults) {
      constraints.add(constraint.toMap());
    }
    result.put("constraints", constraints);
    result.put("allConstraintsSatisfied", Boolean.valueOf(areAllConstraintsSatisfied()));
    result.put("appliedUpdateCount", Integer.valueOf(appliedUpdateCount));
    result.put("maximumRelativeChange", Double.valueOf(maximumRelativeChange));
    List<Map<String, Object>> variables = new ArrayList<Map<String, Object>>();
    for (EngineeringDesignVariable variable : designVariables) {
      variables.add(variable.toMap());
    }
    result.put("designVariables", variables);
    result.put("convergence", convergenceReport.toMap());
    return result;
  }
}
