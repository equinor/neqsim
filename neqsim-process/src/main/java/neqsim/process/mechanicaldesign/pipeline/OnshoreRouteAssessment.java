package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.engineering.calculation.EngineeringConstraintResult;

/**
 * Immutable route calculation with explicit-unit quantities, separate checks and source provenance.
 *
 * <p>
 * A passing implemented inequality is not a code-conformity or engineering-approval decision. Nullable sizing
 * quantities have a corresponding named feasibility decision and explanation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreRouteAssessment implements EngineeringConstraintResult, Serializable {
  private static final long serialVersionUID = 1000L;
  private final String method;
  private final Map<String, Double> quantities;
  private final Map<String, Boolean> decisions;
  private final List<PipelineScreeningCheck> checks;
  private final Map<String, String> provenance;
  private final List<String> limitations;

  /**
   * Takes immutable copies and rejects non-finite calculated outputs.
   *
   * @param method calculation family identifier
   * @param quantities numerical quantities whose names include their units
   * @param decisions sizing and model feasibility decisions
   * @param checks implemented inequalities
   * @param provenance equation and project sources
   * @param limitations model limits and review actions
   */
  OnshoreRouteAssessment(String method, Map<String, Double> quantities, Map<String, Boolean> decisions,
      List<PipelineScreeningCheck> checks, Map<String, String> provenance, List<String> limitations) {
    this.method = PipelineScreeningCheck.requireText(method, "method");
    for (Map.Entry<String, Double> entry : quantities.entrySet()) {
      if (entry.getValue() != null && !Double.isFinite(entry.getValue().doubleValue())) {
        throw new IllegalArgumentException("Non-finite calculated quantity: " + entry.getKey());
      }
    }
    for (PipelineScreeningCheck check : checks) {
      if (!Double.isFinite(check.getUtilization())) {
        throw new IllegalArgumentException("Non-finite utilization: " + check.getId());
      }
    }
    this.quantities = Collections.unmodifiableMap(new LinkedHashMap<String, Double>(quantities));
    this.decisions = Collections.unmodifiableMap(new LinkedHashMap<String, Boolean>(decisions));
    this.checks = Collections.unmodifiableList(new ArrayList<PipelineScreeningCheck>(checks));
    this.provenance = Collections.unmodifiableMap(new LinkedHashMap<String, String>(provenance));
    this.limitations = Collections.unmodifiableList(new ArrayList<String>(limitations));
  }

  /** @return stable calculation family identifier */
  public String getMethod() {
    return method;
  }

  /** @return immutable numerical outputs with explicit units in their names */
  public Map<String, Double> getQuantities() {
    return quantities;
  }

  /** @return immutable feasibility decisions */
  public Map<String, Boolean> getDecisions() {
    return decisions;
  }

  /** @return immutable list of independently assessable inequalities */
  public List<PipelineScreeningCheck> getChecks() {
    return checks;
  }

  /** @return immutable equation and project evidence */
  public Map<String, String> getProvenance() {
    return provenance;
  }

  /** @return immutable model limits and engineering review actions */
  public List<String> getLimitations() {
    return limitations;
  }

  /** @return true only when at least one implemented constraint exists and all pass */
  @Override
  public boolean allConstraintsSatisfied() {
    if (checks.isEmpty()) {
      return false;
    }
    for (PipelineScreeningCheck check : checks) {
      if (!check.isPassing()) {
        return false;
      }
    }
    return true;
  }

  /** @return deterministic JSON-compatible assessment without non-finite values */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("method", method);
    map.put("quantities", quantities);
    map.put("decisions", decisions);
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (PipelineScreeningCheck check : checks) {
      rows.add(check.toMap());
    }
    map.put("checks", rows);
    map.put("allImplementedChecksPassing", allConstraintsSatisfied());
    map.put("provenance", provenance);
    map.put("limitations", limitations);
    map.put("engineeringApprovalRequired", Boolean.TRUE);
    return map;
  }
}
