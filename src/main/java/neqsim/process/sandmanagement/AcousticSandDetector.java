package neqsim.process.sandmanagement;

import java.io.Serializable;

/**
 * Calibration and quantification of an acoustic (clamp-on or intrusive) sand detector.
 *
 * <p>
 * An acoustic sand detector responds to particle impacts on the pipe wall. The model used here is the common field
 * approach, a background-corrected signal proportional to the sand rate and a power-law velocity dependence:
 * </p>
 *
 * <pre>
 * {@code
 * S = S0 + k_ref * (V / V_ref) ^ a * m_p
 * }
 * </pre>
 *
 * <p>
 * where {@code S0} is the sand-free background signal, {@code k_ref} the sensitivity at the reference velocity in
 * signal units per g/s, {@code a} the velocity exponent (about 2 for impact energy) and {@code m_p} the sand rate in
 * g/s. The sensitivity is established by in-situ sand injection or sand-free background versus a known sand rate
 * (DNV-RP-O501 App. A.6). The signal is reduced by higher fluid density and viscosity, lower velocity and smaller
 * particles, so a calibration is only valid for the conditions it was made under. Vendor procedures take precedence
 * over this generic model.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class AcousticSandDetector implements Serializable {
  private static final long serialVersionUID = 1000L;

  private double background = 0.0;
  private double backgroundStd = 0.0;
  private double referenceVelocity = 10.0;
  private double velocityExponent = 2.0;
  private double sensitivity = Double.NaN;

  /**
   * Sets the sand-free background signal statistics.
   *
   * @param mean mean background signal
   * @param standardDeviation standard deviation of the background signal
   */
  public void setBackground(double mean, double standardDeviation) {
    this.background = mean;
    this.backgroundStd = standardDeviation;
  }

  /**
   * Sets the velocity scaling.
   *
   * @param referenceVelocityMs reference velocity in m/s at which the sensitivity is defined
   * @param exponent velocity exponent a
   */
  public void setVelocityScaling(double referenceVelocityMs, double exponent) {
    this.referenceVelocity = referenceVelocityMs;
    this.velocityExponent = exponent;
  }

  /**
   * Sets the sensitivity directly.
   *
   * @param signalPerGramPerSecond sensitivity at the reference velocity in signal units per g/s
   */
  public void setSensitivity(double signalPerGramPerSecond) {
    this.sensitivity = signalPerGramPerSecond;
  }

  /**
   * Calibrates the sensitivity from sand injection points by least squares through the origin of the
   * background-corrected, velocity-normalised signal versus injected sand rate.
   *
   * @param sandRateGPerS injected sand rates in g/s (must be positive)
   * @param signal measured signals
   * @param velocity bulk velocities at the points in m/s
   * @return the fitted sensitivity in signal units per g/s at the reference velocity
   * @throws IllegalArgumentException if arrays differ in length or no valid point exists
   */
  public double calibrate(double[] sandRateGPerS, double[] signal, double[] velocity) {
    if (sandRateGPerS.length != signal.length || signal.length != velocity.length) {
      throw new IllegalArgumentException("Calibration arrays must have equal length");
    }
    double sxy = 0.0;
    double sxx = 0.0;
    for (int i = 0; i < signal.length; i++) {
      if (sandRateGPerS[i] <= 0.0) {
        continue;
      }
      double x = velocityFactor(velocity[i]) * sandRateGPerS[i];
      sxy += x * (signal[i] - background);
      sxx += x * x;
    }
    if (sxx <= 0.0) {
      throw new IllegalArgumentException("Calibration needs at least one point with sand injected");
    }
    sensitivity = sxy / sxx;
    return sensitivity;
  }

  /**
   * Fits the velocity exponent and the sensitivity from injection points at different velocities by linear regression
   * of {@code ln[(S - S0)/m_p]} on {@code ln(V/V_ref)}.
   *
   * @param sandRateGPerS injected sand rates in g/s
   * @param signal measured signals
   * @param velocity bulk velocities in m/s
   * @return the fitted velocity exponent
   * @throws IllegalArgumentException if fewer than two valid points at different velocities exist
   */
  public double fitVelocityExponent(double[] sandRateGPerS, double[] signal, double[] velocity) {
    if (sandRateGPerS.length != signal.length || signal.length != velocity.length) {
      throw new IllegalArgumentException("Calibration arrays must have equal length");
    }
    int n = 0;
    double sx = 0.0;
    double sy = 0.0;
    double sxx = 0.0;
    double sxy = 0.0;
    for (int i = 0; i < signal.length; i++) {
      double k = (signal[i] - background) / sandRateGPerS[i];
      if (sandRateGPerS[i] <= 0.0 || k <= 0.0 || velocity[i] <= 0.0) {
        continue;
      }
      double x = Math.log(velocity[i] / referenceVelocity);
      double y = Math.log(k);
      sx += x;
      sy += y;
      sxx += x * x;
      sxy += x * y;
      n++;
    }
    double den = n * sxx - sx * sx;
    if (n < 2 || Math.abs(den) < 1.0e-12) {
      throw new IllegalArgumentException("Need at least two valid points at different velocities");
    }
    velocityExponent = (n * sxy - sx * sy) / den;
    sensitivity = Math.exp((sy - velocityExponent * sx) / n);
    return velocityExponent;
  }

  private double velocityFactor(double velocity) {
    return Math.pow(Math.max(velocity, 1.0e-9) / referenceVelocity, velocityExponent);
  }

  /**
   * Gets the calibrated sensitivity.
   *
   * @return sensitivity in signal units per g/s at the reference velocity
   */
  public double getSensitivity() {
    return sensitivity;
  }

  /**
   * Gets the velocity exponent.
   *
   * @return the exponent a
   */
  public double getVelocityExponent() {
    return velocityExponent;
  }

  /**
   * Converts a measured signal to a sand rate.
   *
   * @param signal measured signal
   * @param velocity bulk velocity in m/s
   * @return sand rate in g/s (zero when the signal is at or below the background)
   * @throws IllegalStateException if the detector is not calibrated
   */
  public double quantifySandRateGPerS(double signal, double velocity) {
    requireCalibrated();
    double corrected = signal - background;
    return corrected <= 0.0 ? 0.0 : corrected / (sensitivity * velocityFactor(velocity));
  }

  /**
   * Calculates the detection limit at a velocity.
   *
   * @param velocity bulk velocity in m/s
   * @param numberOfSigma number of background standard deviations required (typically 3)
   * @return smallest detectable sand rate in g/s
   * @throws IllegalStateException if the detector is not calibrated
   */
  public double detectionLimitGPerS(double velocity, double numberOfSigma) {
    requireCalibrated();
    return numberOfSigma * backgroundStd / (sensitivity * velocityFactor(velocity));
  }

  /**
   * Integrates a time series of signals to the accumulated sand mass by the trapezoidal rule.
   *
   * @param timeS time stamps in seconds, ascending
   * @param signal measured signals
   * @param velocity bulk velocities in m/s
   * @return accumulated sand mass in kg
   * @throws IllegalStateException if the detector is not calibrated
   */
  public double accumulatedSandKg(double[] timeS, double[] signal, double[] velocity) {
    requireCalibrated();
    double grams = 0.0;
    for (int i = 1; i < timeS.length; i++) {
      double r0 = quantifySandRateGPerS(signal[i - 1], velocity[i - 1]);
      double r1 = quantifySandRateGPerS(signal[i], velocity[i]);
      grams += 0.5 * (r0 + r1) * (timeS[i] - timeS[i - 1]);
    }
    return grams / 1000.0;
  }

  private void requireCalibrated() {
    if (Double.isNaN(sensitivity) || sensitivity <= 0.0) {
      throw new IllegalStateException("Acoustic sand detector is not calibrated");
    }
  }
}
