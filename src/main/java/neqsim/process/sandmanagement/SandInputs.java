package neqsim.process.sandmanagement;

/**
 * Numeric input checks shared by the sand screening models.
 *
 * @author NeqSim
 * @version 1.0
 */
final class SandInputs {
  /** Prevents instantiation. */
  private SandInputs() {
  }

  /**
   * Checks a signed measurement.
   *
   * @param value measurement
   * @param name quantity name
   */
  static void finite(double value, String name) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " must be finite");
    }
  }

  /**
   * Checks a magnitude that can be zero.
   *
   * @param value magnitude
   * @param name quantity name
   */
  static void nonnegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be finite and nonnegative");
    }
  }

  /**
   * Checks a strictly positive magnitude.
   *
   * @param value magnitude
   * @param name quantity name
   * @return checked value
   */
  static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }
}
