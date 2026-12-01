package neqsim.process.safety.overpressure;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.google.gson.GsonBuilder;
import neqsim.process.util.fire.ReliefValveSizing;

/**
 * Result of an {@link OverpressureProtectionStudy} evaluation for one protected item.
 *
 * <p>
 * The result records the governing relief scenario (largest required area), the full set of documented scenarios, the
 * pressure relief device sizing for the governing case, whether the selected standard orifice has adequate capacity,
 * and the accumulated-pressure acceptance check.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class OverpressureStudyResult implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1L;

  /** Protected equipment item. */
  private final ProtectedItem item;
  /** Scenario governing the required area. */
  private final ReliefScenario governingScenario;
  /** Documented relief scenarios. */
  private final List<ReliefScenario> scenarios;
  /** Individual scenario sizing results. */
  private final List<OverpressureStudyResult> scenarioResults;
  /** Required orifice area in square metres. */
  private final double requiredAreaM2;
  /** Required orifice area in square inches. */
  private final double requiredAreaIn2;
  /** Recommended standard orifice letter. */
  private final String recommendedOrifice;
  /** Selected orifice area in square inches. */
  private final double selectedAreaIn2;
  /** Selected orifice capacity in kg/s. */
  private final double selectedOrificeCapacityKgPerS;
  /** Whether selected capacity meets the governing demand. */
  private final boolean capacityAdequate;
  /** Accumulated-pressure acceptance result. */
  private final AcceptanceResult acceptance;
  /** Findings from the evaluation. */
  private final List<String> warnings;
  /** Detailed PSV sizing result, omitted from serialization. */
  private final transient ReliefValveSizing.PSVSizingResult sizingResult;

  /**
   * Creates an immutable overpressure study result.
   *
   * @param item the protected item; not null
   * @param governingScenario the governing relief scenario; may be null when no credible scenario exists
   * @param scenarios the full list of documented scenarios; not null
   * @param requiredAreaM2 the required relief orifice area in m^2, or NaN when not sized
   * @param requiredAreaIn2 the required relief orifice area in in^2, or NaN when not sized
   * @param recommendedOrifice the recommended standard orifice letter, or null when not sized
   * @param selectedAreaIn2 the selected standard orifice area in in^2, or NaN when not sized
   * @param selectedOrificeCapacityKgPerS the selected orifice mass-flow capacity in kg/s, or NaN
   * @param capacityAdequate true if the selected orifice capacity meets the governing relief rate
   * @param acceptance the accumulated-pressure acceptance result; may be null when not checked
   * @param warnings the list of warnings raised during evaluation; not null
   * @param sizingResult the full PSV sizing result (transient), or null when not sized
   */
  public OverpressureStudyResult(ProtectedItem item, ReliefScenario governingScenario, List<ReliefScenario> scenarios,
      double requiredAreaM2, double requiredAreaIn2, String recommendedOrifice, double selectedAreaIn2,
      double selectedOrificeCapacityKgPerS, boolean capacityAdequate, AcceptanceResult acceptance,
      List<String> warnings, ReliefValveSizing.PSVSizingResult sizingResult) {
    this.scenarioResults = Collections.emptyList();
    this.item = item;
    this.governingScenario = governingScenario;
    this.scenarios = Collections.unmodifiableList(new ArrayList<ReliefScenario>(scenarios));
    this.requiredAreaM2 = requiredAreaM2;
    this.requiredAreaIn2 = requiredAreaIn2;
    this.recommendedOrifice = recommendedOrifice;
    this.selectedAreaIn2 = selectedAreaIn2;
    this.selectedOrificeCapacityKgPerS = selectedOrificeCapacityKgPerS;
    this.capacityAdequate = capacityAdequate;
    this.acceptance = acceptance;
    this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
    this.sizingResult = sizingResult;
  }

  /**
   * Creates the aggregate with a complete governing size only when every credible demand could be sized.
   * 
   * @param item protected equipment
   * @param scenarios documented cases, including exclusions
   * @param cases individual sizing results in declaration order
   * @param governing largest area result, or null for an incomplete study
   * @param warnings scenario-labelled findings
   */
  OverpressureStudyResult(ProtectedItem item, List<ReliefScenario> scenarios, List<OverpressureStudyResult> cases,
      OverpressureStudyResult governing, List<String> warnings) {
    this.item = item;
    this.scenarios = Collections.unmodifiableList(new ArrayList<ReliefScenario>(scenarios));
    this.scenarioResults = Collections.unmodifiableList(new ArrayList<OverpressureStudyResult>(cases));
    this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
    governingScenario = governing == null ? null : governing.governingScenario;
    requiredAreaM2 = governing == null ? Double.NaN : governing.requiredAreaM2;
    requiredAreaIn2 = governing == null ? Double.NaN : governing.requiredAreaIn2;
    recommendedOrifice = governing == null ? null : governing.recommendedOrifice;
    selectedAreaIn2 = governing == null ? Double.NaN : governing.selectedAreaIn2;
    selectedOrificeCapacityKgPerS = governing == null ? Double.NaN : governing.selectedOrificeCapacityKgPerS;
    capacityAdequate = governing != null && governing.capacityAdequate;
    acceptance = governing == null ? null : governing.acceptance;
    sizingResult = governing == null ? null : governing.sizingResult;
  }

  /**
   * Gets individual scenario sizing attempts.
   *
   * @return individual sizing attempts, empty for a historical result or a single-case detail
   */
  public List<OverpressureStudyResult> getScenarioResults() {
    return scenarioResults == null ? Collections.<OverpressureStudyResult>emptyList() : scenarioResults;
  }

  /**
   * Gets the scenario with the largest credible mass load.
   *
   * @return credible positive scenario with the largest mass load for disposal screening, or null
   */
  public ReliefScenario getMaximumLoadScenario() {
    return maximumLoad(scenarios);
  }

  /**
   * Finds the credible scenario with the largest positive mass load.
   *
   * @param candidates documented scenarios
   * @return first credible scenario at maximum positive mass rate, or null for unknown or absent load
   */
  static ReliefScenario maximumLoad(List<ReliefScenario> candidates) {
    ReliefScenario largest = null;
    for (ReliefScenario candidate : candidates) {
      if (candidate.isCredible()) {
        double rate = candidate.getReliefRateKgPerS();
        if (!Double.isFinite(rate) || rate < 0.0) {
          return null;
        }
        if (rate > 0.0 && (largest == null || rate > largest.getReliefRateKgPerS())) {
          largest = candidate;
        }
      }
    }
    return largest;
  }

  /**
   * Gets the protected item.
   *
   * @return the protected item
   */
  public ProtectedItem getItem() {
    return item;
  }

  /**
   * Gets the governing (worst-case) relief scenario.
   *
   * @return the governing scenario, or null when there is no complete study-wide size
   */
  public ReliefScenario getGoverningScenario() {
    return governingScenario;
  }

  /**
   * Gets the full list of documented relief scenarios.
   *
   * @return an unmodifiable list of scenarios
   */
  public List<ReliefScenario> getScenarios() {
    return scenarios;
  }

  /**
   * Gets the required relief orifice area for the governing case.
   *
   * @return the required area in m^2, or NaN when not sized
   */
  public double getRequiredAreaM2() {
    return requiredAreaM2;
  }

  /**
   * Gets the required relief orifice area for the governing case.
   *
   * @return the required area in in^2, or NaN when not sized
   */
  public double getRequiredAreaIn2() {
    return requiredAreaIn2;
  }

  /**
   * Gets the recommended standard orifice letter for the governing case.
   *
   * @return the recommended orifice letter, or null when not sized
   */
  public String getRecommendedOrifice() {
    return recommendedOrifice;
  }

  /**
   * Gets the selected standard orifice area.
   *
   * @return the selected area in in^2, or NaN when not sized
   */
  public double getSelectedAreaIn2() {
    return selectedAreaIn2;
  }

  /**
   * Gets the mass-flow capacity of the selected standard orifice at the relieving conditions.
   *
   * @return the selected orifice capacity in kg/s, or NaN when not sized
   */
  public double getSelectedOrificeCapacityKgPerS() {
    return selectedOrificeCapacityKgPerS;
  }

  /**
   * Indicates whether the selected standard orifice has adequate capacity for the governing case.
   *
   * @return true if the selected orifice capacity meets the governing relief rate
   */
  public boolean isCapacityAdequate() {
    return capacityAdequate;
  }

  /**
   * Gets the accumulated-pressure acceptance result.
   *
   * @return the acceptance result, or null when not checked
   */
  public AcceptanceResult getAcceptance() {
    return acceptance;
  }

  /**
   * Gets the warnings raised during the study evaluation.
   *
   * @return an unmodifiable list of warning strings
   */
  public List<String> getWarnings() {
    return warnings;
  }

  /**
   * Gets the full pressure relief device sizing result for the governing case.
   *
   * @return the PSV sizing result, or null when not sized or after deserialization
   */
  public ReliefValveSizing.PSVSizingResult getSizingResult() {
    return sizingResult;
  }

  /**
   * Serializes this overpressure study result to a human-readable JSON string. The transient PSV sizing result is
   * omitted; NaN fields (when a quantity is not sized) are written as {@code NaN}.
   *
   * @return JSON representation of this result
   */
  public String toJson() {
    com.google.gson.Gson gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    com.google.gson.JsonObject record = gson.toJsonTree(this).getAsJsonObject();
    ReliefScenario load = getMaximumLoadScenario();
    if (load != null) {
      record.addProperty("maximumLoadScenarioName", load.getName());
      record.addProperty("maximumLoadKgPerS", load.getReliefRateKgPerS());
    }
    return gson.toJson(record);
  }
}
