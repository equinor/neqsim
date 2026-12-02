package neqsim.thermo.component;

/**
 * Equation selected by a liquid-vapour pressure record. The legacy database label alone does not identify the equation
 * because some exponential records carry a DIPPR exponent.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public enum AntoineForm {
  POW10_BAR, POW10_LEGACY_SCALE, EXPONENTIAL, DIPPR_101, WAGNER, MISSING, UNKNOWN_LABEL, COMPONENT_DEFINED;

  /**
   * Decode the raw database fields, including the historical precedence of base-ten labels over E.
   *
   * @param label original case-sensitive type field
   * @param exponent fifth correlation coefficient
   * @return selected form or the reason dispatch is unavailable
   */
  static AntoineForm fromRecord(String label, double exponent) {
    if (label == null || label.trim().isEmpty() || "none".equals(label)) {
      return MISSING;
    }
    if ("pow10".equals(label)) {
      return POW10_BAR;
    }
    if ("pow10KPa".equals(label)) {
      return POW10_LEGACY_SCALE;
    }
    if (Math.abs(exponent) > 1e-12) {
      return DIPPR_101;
    }
    if ("exp".equals(label) || "log".equals(label)) {
      return EXPONENTIAL;
    }
    return "loglog".equals(label) ? WAGNER : UNKNOWN_LABEL;
  }
}
