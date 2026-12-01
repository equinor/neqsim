package neqsim.process.engineering.calculation;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.equipment.separator.entrainment.DropletSettlingCalculator;

/** Immutable snapshot of an API 12J separator performance screening check. */
public final class Api12JSeparatorAssessment implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;

  /** Standard edition used. */
  private final String standardEdition;
  /** Gas-liquid section screening result. */
  private final boolean gasLiquidSectionPasses;
  /** Liquid section screening result. */
  private final boolean liquidSectionPasses;
  /** Overall result for implemented screening criteria. */
  private final boolean allScreeningCriteriaPass;
  /** Gravity cut diameter in micrometres. */
  private final double gravityCutDiameterMicrometre;
  /** Operating K-factor relative to the screening limit. */
  private final double kFactorUtilization;
  /** Gas-liquid section finding. */
  private final String gasLiquidFinding;
  /** Liquid section finding. */
  private final String liquidFinding;

  /**
   * Creates a snapshot of the separator screening result.
   *
   * @param standardEdition standard edition used
   * @param result calculated separator screening result
   */
  Api12JSeparatorAssessment(String standardEdition, DropletSettlingCalculator.ApiComplianceResult result) {
    this.standardEdition = standardEdition;
    gasLiquidSectionPasses = result.gasLiquidSectionCompliant;
    liquidSectionPasses = result.liquidSectionCompliant;
    allScreeningCriteriaPass = result.isFullyCompliant();
    gravityCutDiameterMicrometre = result.gravityCutDiameter_um;
    kFactorUtilization = result.kFactorUtilization;
    gasLiquidFinding = result.gasLiquidComment;
    liquidFinding = result.liquidComment;
  }

  /**
   * Gets the standard edition.
   *
   * @return explicit API 12J edition
   */
  public String getStandardEdition() {
    return standardEdition;
  }

  /**
   * Checks the gas-section screening result.
   *
   * @return whether gas-section screening criteria pass
   */
  public boolean isGasLiquidSectionPassing() {
    return gasLiquidSectionPasses;
  }

  /**
   * Checks the liquid-section screening result.
   *
   * @return whether liquid residence-time screening criteria pass
   */
  public boolean isLiquidSectionPassing() {
    return liquidSectionPasses;
  }

  /**
   * Checks the overall screening result.
   *
   * @return whether every implemented screening criterion passes
   */
  public boolean areAllScreeningCriteriaPassing() {
    return allScreeningCriteriaPass;
  }

  /**
   * Gets the gravity cut diameter.
   *
   * @return gravity cut diameter in micrometres
   */
  public double getGravityCutDiameterMicrometre() {
    return gravityCutDiameterMicrometre;
  }

  /**
   * Gets the K-factor utilization.
   *
   * @return operating K-factor divided by the implemented screening limit
   */
  public double getKFactorUtilization() {
    return kFactorUtilization;
  }

  /**
   * Gets the gas-section finding.
   *
   * @return gas-section finding
   */
  public String getGasLiquidFinding() {
    return gasLiquidFinding;
  }

  /**
   * Gets the liquid-section finding.
   *
   * @return liquid-section finding
   */
  public String getLiquidFinding() {
    return liquidFinding;
  }

  /**
   * Converts the assessment to a map.
   *
   * @return serializable assessment representation
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("standardEdition", standardEdition);
    result.put("gasLiquidSectionPasses", Boolean.valueOf(gasLiquidSectionPasses));
    result.put("liquidSectionPasses", Boolean.valueOf(liquidSectionPasses));
    result.put("allScreeningCriteriaPass", Boolean.valueOf(allScreeningCriteriaPass));
    result.put("gravityCutDiameterMicrometre", Double.valueOf(gravityCutDiameterMicrometre));
    result.put("kFactorUtilization", Double.valueOf(kFactorUtilization));
    result.put("gasLiquidFinding", gasLiquidFinding);
    result.put("liquidFinding", liquidFinding);
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }
}
