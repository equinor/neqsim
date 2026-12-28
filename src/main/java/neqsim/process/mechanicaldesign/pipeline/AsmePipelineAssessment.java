package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable straight-pipe assessment with separate checks and specialist referrals.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AsmePipelineAssessment implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final double pressureRequiredNominalWallM;
  private final double hydrotestRequiredNominalWallM;
  private final Double selectedStandardWallM;
  private final double hoopStressMPa;
  private final double longitudinalStressMPa;
  private final double combinedStressMPa;
  private final double steelWeightKgM;
  private final List<PipelineScreeningCheck> checks;
  private final List<PipelineSpecialistReferral> referrals;

  /**
   * Takes a snapshot of a completed assessment.
   *
   * @param pressureWall required nominal pressure-design wall in metres
   * @param testWall required nominal test-stress wall in metres
   * @param selectedWall smallest available wall passing the implemented wall-dependent checks, or null
   * @param hoop operating hoop stress in MPa
   * @param longitudinal signed longitudinal stress in MPa
   * @param combined equivalent stress in MPa
   * @param weight nominal steel weight in kilograms per metre
   * @param checks separate implemented inequalities
   * @param referrals triggered specialist rules
   */
  AsmePipelineAssessment(double pressureWall, double testWall, Double selectedWall, double hoop, double longitudinal,
      double combined, double weight, List<PipelineScreeningCheck> checks, List<PipelineSpecialistReferral> referrals) {
    pressureRequiredNominalWallM = pressureWall;
    hydrotestRequiredNominalWallM = testWall;
    selectedStandardWallM = selectedWall;
    hoopStressMPa = hoop;
    longitudinalStressMPa = longitudinal;
    combinedStressMPa = combined;
    steelWeightKgM = weight;
    this.checks = Collections.unmodifiableList(new ArrayList<PipelineScreeningCheck>(checks));
    this.referrals = Collections.unmodifiableList(new ArrayList<PipelineSpecialistReferral>(referrals));
  }

  /**
   * Returns nominal pressure-design wall in metres.
   *
   * @return nominal pressure-design wall in metres
   */
  public double getPressureRequiredNominalWallM() {
    return pressureRequiredNominalWallM;
  }

  /**
   * Returns nominal test-stress wall in metres.
   *
   * @return nominal test-stress wall in metres
   */
  public double getHydrotestRequiredNominalWallM() {
    return hydrotestRequiredNominalWallM;
  }

  /**
   * Returns whether hydrotest pressure sets a larger minimum than pressure design.
   *
   * @return whether hydrotest pressure sets a larger minimum than pressure design
   */
  public boolean isHydrotestGoverning() {
    return hydrotestRequiredNominalWallM > pressureRequiredNominalWallM;
  }

  /**
   * Returns selected available nominal wall in metres, or null when none satisfies the wall checks.
   *
   * @return selected available nominal wall in metres, or null when none satisfies the wall checks
   */
  public Double getSelectedStandardWallM() {
    return selectedStandardWallM;
  }

  /**
   * Returns operating hoop stress in MPa.
   *
   * @return operating hoop stress in MPa
   */
  public double getHoopStressMPa() {
    return hoopStressMPa;
  }

  /**
   * Returns longitudinal stress in MPa, tensile positive.
   *
   * @return longitudinal stress in MPa, tensile positive
   */
  public double getLongitudinalStressMPa() {
    return longitudinalStressMPa;
  }

  /**
   * Returns supplied-criterion equivalent stress in MPa.
   *
   * @return supplied-criterion equivalent stress in MPa
   */
  public double getCombinedStressMPa() {
    return combinedStressMPa;
  }

  /**
   * Returns nominal steel mass per metre.
   *
   * @return nominal steel mass per metre
   */
  public double getSteelWeightKgM() {
    return steelWeightKgM;
  }

  /**
   * Returns immutable list of implemented checks.
   *
   * @return immutable list of implemented checks
   */
  public List<PipelineScreeningCheck> getChecks() {
    return checks;
  }

  /**
   * Returns immutable specialist handoffs.
   *
   * @return immutable specialist handoffs
   */
  public List<PipelineSpecialistReferral> getReferrals() {
    return referrals;
  }

  /**
   * Returns whether every implemented check passes; this is not engineering approval.
   *
   * @return whether every implemented check passes; this is not engineering approval
   */
  public boolean areAllChecksPassing() {
    for (PipelineScreeningCheck check : checks) {
      if (!check.isPassing()) {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns deterministic JSON-compatible calculation result.
   *
   * @return deterministic JSON-compatible calculation result
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("pressureRequiredNominalWallM", pressureRequiredNominalWallM);
    result.put("hydrotestRequiredNominalWallM", hydrotestRequiredNominalWallM);
    result.put("hydrotestGoverning", isHydrotestGoverning());
    result.put("selectedStandardWallM", selectedStandardWallM);
    result.put("hoopStressMPa", hoopStressMPa);
    result.put("longitudinalStressMPa", longitudinalStressMPa);
    result.put("combinedStressMPa", combinedStressMPa);
    result.put("steelWeightKgM", steelWeightKgM);
    result.put("allImplementedChecksPassing", areAllChecksPassing());
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (PipelineScreeningCheck check : checks) {
      rows.add(check.toMap());
    }
    result.put("checks", rows);
    List<Map<String, Object>> flags = new ArrayList<Map<String, Object>>();
    for (PipelineSpecialistReferral referral : referrals) {
      flags.add(referral.toMap());
    }
    result.put("referrals", flags);
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    result.put("codeTableVerification", "EXTERNAL_REVIEW_REQUIRED");
    return result;
  }
}
