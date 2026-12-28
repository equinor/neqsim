package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A triggered, quantitative handoff from screening to the responsible discipline.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PipelineSpecialistReferral implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final String rule;
  private final double value;
  private final double threshold;
  private final String discipline;
  private final String explanation;

  /**
   * Records a triggered rule; Boolean facts use values one and zero.
   *
   * @param rule stable rule identifier
   * @param value observed finite value
   * @param threshold finite referral threshold
   * @param discipline responsible engineering discipline
   * @param explanation reason and required follow-up
   */
  public PipelineSpecialistReferral(String rule, double value, double threshold, String discipline,
      String explanation) {
    if (!Double.isFinite(value) || !Double.isFinite(threshold)) {
      throw new IllegalArgumentException("Referral values must be finite");
    }
    this.rule = PipelineScreeningCheck.requireText(rule, "rule");
    this.value = value;
    this.threshold = threshold;
    this.discipline = PipelineScreeningCheck.requireText(discipline, "discipline");
    this.explanation = PipelineScreeningCheck.requireText(explanation, "explanation");
  }

  /**
   * Returns stable referral rule.
   *
   * @return stable referral rule
   */
  public String getRule() {
    return rule;
  }

  /**
   * Returns observed value.
   *
   * @return observed value
   */
  public double getValue() {
    return value;
  }

  /**
   * Returns rule threshold.
   *
   * @return rule threshold
   */
  public double getThreshold() {
    return threshold;
  }

  /**
   * Returns responsible discipline.
   *
   * @return responsible discipline
   */
  public String getDiscipline() {
    return discipline;
  }

  /**
   * Returns required follow-up.
   *
   * @return required follow-up
   */
  public String getExplanation() {
    return explanation;
  }

  /**
   * Returns deterministic report row.
   *
   * @return deterministic report row
   */
  public Map<String, Object> toMap() {
    Map<String, Object> row = new LinkedHashMap<String, Object>();
    row.put("rule", rule);
    row.put("value", value);
    row.put("threshold", threshold);
    row.put("discipline", discipline);
    row.put("explanation", explanation);
    return row;
  }
}
