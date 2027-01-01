package neqsim.util.exception;

/**
 * Thrown when a dew point is asked for at a temperature or pressure where the fluid has none.
 *
 * <p>
 * A gas has no dew point pressure above its cricondentherm and no dew point temperature above its cricondenbar. Another
 * start value or a looser tolerance can not help, which separates this case from a solver that did not converge. The
 * class extends {@link IsNaNException}, so code that catches the general failure also catches this one.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class NoDewPointException extends IsNaNException {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Temperature of the exceeded envelope maximum in K. */
  private final double limitTemperature;
  /** Pressure of the exceeded envelope maximum in bara. */
  private final double limitPressure;

  /**
   * Create the exception with the envelope maximum that is exceeded.
   *
   * @param className class that the exception is raised from
   * @param methodName method that the exception is raised from
   * @param msg detailed message
   * @param limitTemperature temperature of the cricondentherm or cricondenbar point in K
   * @param limitPressure pressure of the cricondentherm or cricondenbar point in bara
   */
  public NoDewPointException(String className, String methodName, String msg, double limitTemperature,
      double limitPressure) {
    super(className, methodName, msg);
    this.limitTemperature = limitTemperature;
    this.limitPressure = limitPressure;
  }

  /**
   * Get the temperature of the exceeded maximum: the cricondentherm for a dew point pressure, and the temperature at
   * the cricondenbar for a dew point temperature.
   *
   * @return temperature in K
   */
  public double getLimitTemperature() {
    return limitTemperature;
  }

  /**
   * Get the pressure of the exceeded maximum: the cricondenbar for a dew point temperature, and the pressure at the
   * cricondentherm for a dew point pressure.
   *
   * @return pressure in bara
   */
  public double getLimitPressure() {
    return limitPressure;
  }

  /** {@inheritDoc} */
  @Override
  public String getRemediation() {
    return String.format(java.util.Locale.ROOT,
        "Do not retry with another start value or tolerance: the fluid has no dew point here. Use a temperature below "
            + "the cricondentherm for a dew point pressure, or a pressure below the cricondenbar for a dew point "
            + "temperature. The limit that was exceeded is at %.2f K and %.2f bara. calcEnvelopeExtrema gives both "
            + "limits.",
        limitTemperature, limitPressure);
  }
}
