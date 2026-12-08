package neqsim.thermodynamicoperations.flashops.saturationops;

import java.io.Serializable;
import neqsim.util.unit.TemperatureUnit;

/**
 * Immutable outcome of a solid-complex equilibrium temperature calculation.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SolidComplexTemperatureResult implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  private final boolean converged;
  private final double temperatureK;
  private final int iterations;
  private final double residual;
  private final String component1;
  private final String component2;
  private final String failureReason;

  /**
   * Creates a solid-complex temperature result.
   *
   * @param converged whether the equilibrium solve converged
   * @param temperatureK equilibrium temperature in kelvin, or {@link Double#NaN} on failure
   * @param iterations number of TP-flash evaluations
   * @param residual dimensionless logarithmic equilibrium residual
   * @param component1 first component in the complex
   * @param component2 second component in the complex
   * @param failureReason explanation of failure, or an empty string on success
   */
  private SolidComplexTemperatureResult(boolean converged, double temperatureK, int iterations, double residual,
      String component1, String component2, String failureReason) {
    this.converged = converged;
    this.temperatureK = temperatureK;
    this.iterations = iterations;
    this.residual = residual;
    this.component1 = component1;
    this.component2 = component2;
    this.failureReason = failureReason;
  }

  /**
   * Creates a converged solid-complex temperature result.
   *
   * @param temperatureK equilibrium temperature in kelvin
   * @param iterations number of TP-flash evaluations
   * @param residual dimensionless logarithmic equilibrium residual
   * @param component1 first component in the complex
   * @param component2 second component in the complex
   * @return converged result
   */
  public static SolidComplexTemperatureResult converged(double temperatureK, int iterations, double residual,
      String component1, String component2) {
    if (!Double.isFinite(temperatureK) || !Double.isFinite(residual)) {
      throw new IllegalArgumentException("A converged result requires finite temperature and residual.");
    }
    return new SolidComplexTemperatureResult(true, temperatureK, iterations, residual, component1, component2, "");
  }

  /**
   * Creates a failed solid-complex temperature result.
   *
   * @param iterations number of TP-flash evaluations
   * @param residual final residual, or {@link Double#NaN} when unavailable
   * @param component1 first component in the complex, if available
   * @param component2 second component in the complex, if available
   * @param failureReason explanation of failure
   * @return failed result
   */
  public static SolidComplexTemperatureResult failed(int iterations, double residual, String component1,
      String component2, String failureReason) {
    return new SolidComplexTemperatureResult(false, Double.NaN, iterations, residual, component1, component2,
        failureReason);
  }

  /**
   * Returns whether the equilibrium solve converged.
   *
   * @return true only when a finite equilibrium temperature was found and verified
   */
  public boolean isConverged() {
    return converged;
  }

  /**
   * Returns the converged equilibrium temperature.
   *
   * @param unit requested temperature unit, for example {@code K} or {@code C}
   * @return equilibrium temperature in the requested unit
   * @throws IllegalStateException if the calculation did not converge
   */
  public double getTemperature(String unit) {
    if (!converged) {
      throw new IllegalStateException("Solid-complex temperature is unavailable: " + failureReason);
    }
    return new TemperatureUnit(temperatureK, "K").getValue(unit);
  }

  /**
   * Returns the converged temperature in kelvin.
   *
   * @return equilibrium temperature in kelvin
   * @throws IllegalStateException if the calculation did not converge
   */
  public double getTemperatureK() {
    return getTemperature("K");
  }

  /**
   * Returns the number of TP-flash evaluations used by the solve and final verification.
   *
   * @return number of evaluations
   */
  public int getIterations() {
    return iterations;
  }

  /**
   * Returns the dimensionless logarithmic equilibrium residual.
   *
   * @return residual, or NaN when unavailable
   */
  public double getResidual() {
    return residual;
  }

  /**
   * Returns the first component in the modeled complex.
   *
   * @return first component name
   */
  public String getComponent1() {
    return component1;
  }

  /**
   * Returns the second component in the modeled complex.
   *
   * @return second component name
   */
  public String getComponent2() {
    return component2;
  }

  /**
   * Returns the reason the solve did not converge.
   *
   * @return failure reason, or an empty string on success
   */
  public String getFailureReason() {
    return failureReason;
  }
}
