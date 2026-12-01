package neqsim.process.engineering.calculation;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable snapshot of an API 526 standard-orifice screening selection. */
public final class Api526OrificeSelectionAssessment implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;

  /** Standard edition used. */
  private final String standardEdition;
  /** Required effective area in square metres. */
  private final double requiredAreaM2;
  /** Required effective area in square inches. */
  private final double requiredAreaIn2;
  /** Selected orifice designation. */
  private final String selectedOrifice;
  /** Selected area in square metres. */
  private final double selectedAreaM2;
  /** Selected area in square inches. */
  private final double selectedAreaIn2;
  /** Selected-area margin relative to required area. */
  private final double areaMarginFraction;
  /** Whether the selected area meets the required area. */
  private final boolean adequate;

  /**
   * Creates an orifice selection snapshot.
   *
   * @param standardEdition standard edition used
   * @param requiredAreaM2 required area in square metres
   * @param requiredAreaIn2 required area in square inches
   * @param selectedOrifice selected orifice designation
   * @param selectedAreaM2 selected area in square metres
   * @param selectedAreaIn2 selected area in square inches
   * @param adequate whether the selected area meets the requirement
   */
  Api526OrificeSelectionAssessment(String standardEdition, double requiredAreaM2, double requiredAreaIn2,
      String selectedOrifice, double selectedAreaM2, double selectedAreaIn2, boolean adequate) {
    this.standardEdition = standardEdition;
    this.requiredAreaM2 = requiredAreaM2;
    this.requiredAreaIn2 = requiredAreaIn2;
    this.selectedOrifice = selectedOrifice;
    this.selectedAreaM2 = selectedAreaM2;
    this.selectedAreaIn2 = selectedAreaIn2;
    this.areaMarginFraction = selectedAreaIn2 / requiredAreaIn2 - 1.0;
    this.adequate = adequate;
  }

  /**
   * Gets the standard edition.
   *
   * @return explicit edition used for selection
   */
  public String getStandardEdition() {
    return standardEdition;
  }

  /**
   * Gets the required area in SI units.
   *
   * @return required effective area in square metres
   */
  public double getRequiredAreaM2() {
    return requiredAreaM2;
  }

  /**
   * Gets the required area in square inches.
   *
   * @return required effective area in square inches
   */
  public double getRequiredAreaIn2() {
    return requiredAreaIn2;
  }

  /**
   * Gets the selected orifice designation.
   *
   * @return selected standard orifice letter
   */
  public String getSelectedOrifice() {
    return selectedOrifice;
  }

  /**
   * Gets the selected area in SI units.
   *
   * @return selected standard area in square metres
   */
  public double getSelectedAreaM2() {
    return selectedAreaM2;
  }

  /**
   * Gets the selected area in square inches.
   *
   * @return selected standard area in square inches
   */
  public double getSelectedAreaIn2() {
    return selectedAreaIn2;
  }

  /**
   * Gets the relative area margin.
   *
   * @return selected-area margin divided by required area; negative when inadequate
   */
  public double getAreaMarginFraction() {
    return areaMarginFraction;
  }

  /**
   * Checks the selected area against the requirement.
   *
   * @return whether the selected standard orifice meets the required area
   */
  public boolean isAdequate() {
    return adequate;
  }

  /**
   * Converts the assessment to a map.
   *
   * @return serializable assessment representation
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("standardEdition", standardEdition);
    result.put("requiredAreaM2", Double.valueOf(requiredAreaM2));
    result.put("requiredAreaIn2", Double.valueOf(requiredAreaIn2));
    result.put("selectedOrifice", selectedOrifice);
    result.put("selectedAreaM2", Double.valueOf(selectedAreaM2));
    result.put("selectedAreaIn2", Double.valueOf(selectedAreaIn2));
    result.put("areaMarginFraction", Double.valueOf(areaMarginFraction));
    result.put("adequate", Boolean.valueOf(adequate));
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }
}
