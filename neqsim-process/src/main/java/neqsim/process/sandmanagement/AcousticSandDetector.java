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
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Sand-free background signal. */
  private double background = 0.0;
  /** Standard deviation of the sand-free background signal. */
  private double backgroundStd = 0.0;
  /** Reference bulk velocity for the sensitivity calibration, in m/s. */
  private double referenceVelocity = 10.0;
  /** Velocity exponent used to scale the detector response. */
  private double velocityExponent = 2.0;
  /** Calibrated signal sensitivity at the reference velocity, or {@link Double#NaN} if unset. */
  private double sensitivity = Double.NaN;

  /**
   * Creates a detector with default background and velocity-calibration settings.
   */
  public AcousticSandDetector() {
  }

  /**
   * Sets the background statistics. Changing the mean invalidates the current sensitivity.
   *
   * @param mean mean background signal
   * @param standardDeviation standard deviation of the background signal
   */
  public void setBackground(double mean, double standardDeviation) {
    SandInputs.finite(mean, "Background");
    SandInputs.nonnegative(standardDeviation, "Background deviation");
    if (Double.compare(mean, background) != 0) {
      sensitivity = Double.NaN;
    }
    this.background = mean;
    this.backgroundStd = standardDeviation;
  }

  /**
   * Sets the velocity scaling. A change invalidates the current sensitivity.
   *
   * @param referenceVelocityMs reference velocity in m/s at which the sensitivity is defined
   * @param exponent velocity exponent a
   */
  public void setVelocityScaling(double referenceVelocityMs, double exponent) {
    SandInputs.positive(referenceVelocityMs, "Reference velocity");
    SandInputs.nonnegative(exponent, "Velocity exponent");
    if (Double.compare(referenceVelocityMs, referenceVelocity) != 0
        || Double.compare(exponent, velocityExponent) != 0) {
      sensitivity = Double.NaN;
    }
    this.referenceVelocity = referenceVelocityMs;
    this.velocityExponent = exponent;
  }

  /**
   * Sets the sensitivity directly.
   *
   * @param signalPerGramPerSecond sensitivity at the reference velocity in signal units per g/s
   */
  public void setSensitivity(double signalPerGramPerSecond) {
    SandInputs.positive(signalPerGramPerSecond, "Sensitivity");
    this.sensitivity = signalPerGramPerSecond;
  }

  /**
   * Calibrates the sensitivity from sand injection points by least squares through the origin of the
   * background-corrected signal versus velocity-scaled injected sand rate.
   *
   * @param sandRateGPerS injected sand rates in g/s (must be positive)
   * @param signal measured signals
   * @param velocity bulk velocities at the points in m/s
   * @return the fitted sensitivity in signal units per g/s at the reference velocity
   * @throws IllegalArgumentException for invalid injection data or a nonpositive or nonfinite sensitivity
   */
  public double calibrate(double[] sandRateGPerS, double[] signal, double[] velocity) {
    checkSamples(sandRateGPerS, signal, velocity, 1);
    double sxy = 0.0;
    double sxx = 0.0;
    for (int i = 0; i < signal.length; i++) {
      SandInputs.positive(sandRateGPerS[i], "Injected rate");
      SandInputs.finite(signal[i], "Signal");
      double x = velocityFactor(velocity[i]) * sandRateGPerS[i];
      sxy += x * (signal[i] - background);
      sxx += x * x;
    }
    if (sxx <= 0.0) {
      throw new IllegalArgumentException("Calibration needs at least one point with sand injected");
    }
    setSensitivity(sxy / sxx);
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
   * @throws IllegalArgumentException for invalid points, insufficient velocity spread or a nonphysical fit
   */
  public double fitVelocityExponent(double[] sandRateGPerS, double[] signal, double[] velocity) {
    checkSamples(sandRateGPerS, signal, velocity, 1);
    double meanX = 0.0;
    double meanY = 0.0;
    double sxx = 0.0;
    double sxy = 0.0;
    for (int i = 0; i < signal.length; i++) {
      SandInputs.positive(sandRateGPerS[i], "Injected rate");
      SandInputs.positive(velocity[i], "Velocity");
      double corrected = SandInputs.positive(signal[i] - background, "Signal above background");
      double x = Math.log(velocity[i]) - Math.log(referenceVelocity);
      double y = Math.log(corrected) - Math.log(sandRateGPerS[i]);
      double dx = x - meanX;
      meanX += dx / (i + 1);
      meanY += (y - meanY) / (i + 1);
      sxx += dx * (x - meanX);
      sxy += dx * (y - meanY);
    }
    if (sxx * signal.length < 1.0e-12) {
      throw new IllegalArgumentException("Need at least two injection points at distinct velocities");
    }
    double exponent = sxy / sxx;
    SandInputs.nonnegative(exponent, "Fitted exponent");
    setSensitivity(Math.exp(meanY - exponent * meanX));
    velocityExponent = exponent;
    return velocityExponent;
  }

  /**
   * Checks sample alignment before accessing the arrays.
   *
   * @param basis times or injected rates
   * @param signal detector readings
   * @param velocity flow speeds
   * @param minimum smallest supported sample count
   */
  private static void checkSamples(double[] basis, double[] signal, double[] velocity, int minimum) {
    if (basis == null || signal == null || velocity == null || signal.length < minimum || basis.length != signal.length
        || velocity.length != signal.length) {
      throw new IllegalArgumentException("Expected aligned arrays with at least " + minimum + " samples");
    }
  }

  /**
   * Calculates the velocity scaling.
   *
   * @param velocity positive bulk speed in m/s
   * @return scaling relative to reference speed
   */
  private double velocityFactor(double velocity) {
    SandInputs.positive(velocity, "Velocity");
    return SandInputs.positive(Math.pow(velocity / referenceVelocity, velocityExponent), "Velocity factor");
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
    SandInputs.finite(signal, "Signal");
    double scale = SandInputs.positive(sensitivity * velocityFactor(velocity), "Scaled sensitivity");
    return signal <= background ? 0.0 : SandInputs.positive((signal - background) / scale, "Sand rate");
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
    SandInputs.positive(numberOfSigma, "Sigma multiplier");
    double scale = SandInputs.positive(sensitivity * velocityFactor(velocity), "Scaled sensitivity");
    return backgroundStd == 0.0 ? 0.0 : SandInputs.positive(numberOfSigma * backgroundStd / scale, "Detection limit");
  }

  /**
   * Integrates a time series of signals to the accumulated sand mass by the trapezoidal rule.
   *
   * @param timeS at least two finite time stamps in seconds, strictly ascending
   * @param signal measured signals
   * @param velocity bulk velocities in m/s
   * @return accumulated sand mass in kg
   * @throws IllegalStateException if the detector is not calibrated
   */
  public double accumulatedSandKg(double[] timeS, double[] signal, double[] velocity) {
    requireCalibrated();
    checkSamples(timeS, signal, velocity, 2);
    double grams = 0.0;
    double previous = quantifySandRateGPerS(signal[0], velocity[0]);
    for (int i = 1; i < timeS.length; i++) {
      double dt = SandInputs.positive(timeS[i] - timeS[i - 1], "Time step");
      double current = quantifySandRateGPerS(signal[i], velocity[i]);
      grams += (0.5 * previous + 0.5 * current) * dt;
      previous = current;
    }
    SandInputs.nonnegative(grams, "Accumulated mass");
    return grams / 1000.0;
  }

  /** Checks that a usable sensitivity has been established. */
  private void requireCalibrated() {
    if (!Double.isFinite(sensitivity) || sensitivity <= 0.0) {
      throw new IllegalStateException("Acoustic sand detector is not calibrated");
    }
  }
}
