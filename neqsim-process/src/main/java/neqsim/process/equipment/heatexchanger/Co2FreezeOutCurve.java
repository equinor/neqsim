package neqsim.process.equipment.heatexchanger;

/**
 * Closeness of an exchanger stream to solid CO2 against its temperature.
 *
 * <p>
 * Each point holds the fugacity of CO2 in the stream divided by the fugacity of solid CO2. Solid forms where the ratio
 * is 1 or more. The logarithm of the ratio is nearly linear in temperature between two states with the same phases, and
 * the exchanger adds states at the phase boundaries, so values between the points are interpolated in that way.
 * </p>
 *
 * <p>
 * The ratio does not always rise when the stream gets colder. Liquid that condenses can dissolve CO2 which would have
 * frozen from the gas. A range of temperatures is therefore searched for its largest value, not only at its cold end.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class Co2FreezeOutCurve {
  /** Temperatures in degrees Celsius from the cold end, never decreasing. */
  private final double[] temperatureC;

  /** Fugacity of CO2 divided by that of solid CO2 at each temperature, or NaN when the model gave no value. */
  private final double[] ratio;

  /** Temperature above which no solid CO2 exists, in degrees Celsius. */
  private final double warmestSolidC;

  /**
   * Create the curve of one stream.
   *
   * @param temperatureC temperatures in degrees Celsius from the cold end, never decreasing
   * @param ratio fugacity of CO2 divided by that of solid CO2 at each temperature, or NaN
   * @param warmestSolidC temperature above which no solid CO2 exists, in degrees Celsius
   */
  Co2FreezeOutCurve(double[] temperatureC, double[] ratio, double warmestSolidC) {
    this.temperatureC = temperatureC.clone();
    this.ratio = ratio.clone();
    this.warmestSolidC = warmestSolidC;
  }

  /**
   * Tell whether the model gave a value wherever solid CO2 can exist.
   *
   * @return true when no part below the warmest solid temperature is unknown
   */
  boolean isComplete() {
    return !Double.isNaN(largestRatio(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY));
  }

  /**
   * Find the largest ratio in a range of temperatures.
   *
   * @param coldC cold end of the range in degrees Celsius
   * @param warmC warm end of the range in degrees Celsius
   * @return largest ratio where the stream is inside the range and solid CO2 can exist, zero when there is no such
   * place, or NaN when a value is missing
   */
  double largestRatio(double coldC, double warmC) {
    int last = temperatureC.length - 1;
    double from = Math.max(coldC, temperatureC[0]);
    double to = Math.min(Math.min(warmC, temperatureC[last]), warmestSolidC);
    if (!(from <= to)) {
      return 0.0;
    }
    double largest = Math.max(ratioAt(from), ratioAt(to));
    for (int point = 0; point <= last; point++) {
      if (temperatureC[point] >= from && temperatureC[point] <= to) {
        // Math.max returns NaN when one value is NaN.
        largest = Math.max(largest, ratio[point]);
      }
    }
    return largest;
  }

  /**
   * Find the temperature at which solid CO2 starts to form on the way from the warm end to the cold end.
   *
   * @return warmest temperature with a ratio of at least 1 in degrees Celsius, or NaN when there is none or a value is
   * missing
   */
  double getFreezeOutTemperatureC() {
    if (!isComplete()) {
      return Double.NaN;
    }
    int last = temperatureC.length - 1;
    double warmC = Math.min(temperatureC[last], warmestSolidC);
    if (warmC < temperatureC[0]) {
      return Double.NaN;
    }
    double warmRatio = ratioAt(warmC);
    if (warmRatio >= 1.0) {
      return warmC;
    }
    for (int point = last; point >= 0; point--) {
      if (temperatureC[point] > warmC) {
        continue;
      }
      if (ratio[point] >= 1.0) {
        double share = -Math.log(warmRatio) / Math.log(ratio[point] / warmRatio);
        return warmC + share * (temperatureC[point] - warmC);
      }
      warmC = temperatureC[point];
      warmRatio = ratio[point];
    }
    return Double.NaN;
  }

  /**
   * Interpolate the ratio at one temperature inside the curve.
   *
   * @param temperature temperature in degrees Celsius
   * @return ratio, or NaN when a neighbouring value is missing
   */
  private double ratioAt(double temperature) {
    int upper = 0;
    while (upper < temperatureC.length - 1 && temperatureC[upper] < temperature) {
      upper++;
    }
    if (upper == 0 || temperatureC[upper] <= temperature) {
      return ratio[upper];
    }
    double share = (temperature - temperatureC[upper - 1]) / (temperatureC[upper] - temperatureC[upper - 1]);
    return Math.exp((1.0 - share) * Math.log(ratio[upper - 1]) + share * Math.log(ratio[upper]));
  }
}
