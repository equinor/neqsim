package neqsim.process.mechanicaldesign.pipeline;

import java.util.List;
import java.util.Map;

/**
 * Shared physical-domain validation for the route screening input snapshots.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class OnshoreRouteInputValidation {
  /** Utility class. */
  private OnshoreRouteInputValidation() {
  }

  /**
   * Requires a finite, strictly positive value.
   *
   * @param errors accumulated findings
   * @param name field name with its unit
   * @param value supplied value
   */
  static void positive(List<String> errors, String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      errors.add(name + " must be finite and greater than zero");
    }
  }

  /**
   * Requires a finite, nonnegative value.
   *
   * @param errors accumulated findings
   * @param name field name with its unit
   * @param value supplied value
   */
  static void nonnegative(List<String> errors, String name, double value) {
    if (!Double.isFinite(value) || value < 0.0) {
      errors.add(name + " must be finite and nonnegative");
    }
  }

  /**
   * Requires a finite value of either sign.
   *
   * @param errors accumulated findings
   * @param name field name with its unit
   * @param value supplied value
   */
  static void finite(List<String> errors, String name, double value) {
    if (!Double.isFinite(value)) {
      errors.add(name + " must be finite");
    }
  }

  /**
   * Requires a factor in the interval greater than zero through one.
   *
   * @param errors accumulated findings
   * @param name factor name
   * @param value supplied factor
   */
  static void fraction(List<String> errors, String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0 || value > 1.0) {
      errors.add(name + " must be in (0, 1]");
    }
  }

  /**
   * Requires a finite safety factor of at least one.
   *
   * @param errors accumulated findings
   * @param name factor name
   * @param value supplied factor
   */
  static void safetyFactor(List<String> errors, String name, double value) {
    if (!Double.isFinite(value) || value < 1.0) {
      errors.add(name + " must be finite and at least one");
    }
  }

  /**
   * Requires a traceable nonblank description or source.
   *
   * @param errors accumulated findings
   * @param name field name
   * @param value supplied text
   */
  static void text(List<String> errors, String name, String value) {
    if (value == null || value.trim().isEmpty()) {
      errors.add(name + " must not be blank");
    }
  }

  /**
   * Checks a hollow circular steel section without assigning corrosion or fabrication allowances.
   *
   * @param errors accumulated findings
   * @param diameter outside diameter in metres
   * @param wall assessed steel wall in metres
   */
  static void section(List<String> errors, double diameter, double wall) {
    positive(errors, "outsideDiameterM", diameter);
    positive(errors, "wallThicknessM", wall);
    if (Double.isFinite(diameter) && Double.isFinite(wall) && wall >= diameter / 2.0) {
      errors.add("wallThicknessM must be less than half outsideDiameterM");
    }
  }

  /**
   * Keeps incomplete input snapshots JSON compatible; readiness retains the reason for each missing value.
   *
   * @param map newly constructed flat numerical snapshot
   * @return the supplied map with non-finite numeric values represented as null
   */
  static Map<String, Object> finiteSnapshot(Map<String, Object> map) {
    for (Map.Entry<String, Object> entry : map.entrySet()) {
      if (entry.getValue() instanceof Double && !Double.isFinite(((Double) entry.getValue()).doubleValue())) {
        entry.setValue(null);
      }
    }
    return map;
  }
}
