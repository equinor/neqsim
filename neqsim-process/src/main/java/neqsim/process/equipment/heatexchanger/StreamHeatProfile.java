package neqsim.process.equipment.heatexchanger;

/**
 * Heat and entropy of one exchanger stream against its temperature, counted from the cold end of that stream.
 *
 * <p>
 * The heat is the amount the stream has to receive to go from its coldest state to the temperature in question. It is
 * therefore positive for hot and cold streams alike, and profiles of several streams can be added at equal temperature.
 * Two consecutive points may have the same temperature. That describes a pure fluid which boils or condenses.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class StreamHeatProfile {
  /** Temperatures in degrees Celsius, never decreasing. */
  private final double[] temperatureC;

  /** Heat from the cold end in kW, never decreasing and starting at zero. */
  private final double[] heatKW;

  /** Entropy flow from the cold end in kW/K. */
  private final double[] entropyKWPerK;

  /** Largest change that was needed to make the heat non-decreasing, in kW. */
  private final double largestHeatCorrectionKW;

  /**
   * Create a profile from states ordered from the cold end to the warm end.
   *
   * <p>
   * The heat of a real stream never falls when its temperature rises. A flash that stops at a wrong phase, or a
   * pressure drop imposed on a boiling stream, can break that rule at single points. Such points are moved to the
   * nearest value that keeps the profile non-decreasing, because a curve that turns back has no unique temperature at a
   * given heat. The end points are never changed. {@link #getLargestHeatCorrectionKW()} tells how far a point was
   * moved.
   * </p>
   *
   * @param temperatureC temperatures in degrees Celsius, never decreasing
   * @param heatKW heat from the cold end in kW, with zero as first value and a non-negative last value
   * @param entropyKWPerK entropy flow from the cold end in kW/K
   * @throws IllegalArgumentException if the arrays differ in length, are too short, hold non-finite values or are not
   * ordered from the cold end to the warm end
   */
  StreamHeatProfile(double[] temperatureC, double[] heatKW, double[] entropyKWPerK) {
    int points = temperatureC.length;
    if (points < 2 || heatKW.length != points || entropyKWPerK.length != points) {
      throw new IllegalArgumentException("A heat profile needs at least two points and arrays of equal length");
    }
    this.temperatureC = temperatureC.clone();
    this.heatKW = heatKW.clone();
    this.entropyKWPerK = entropyKWPerK.clone();
    double total = heatKW[points - 1];
    double largestCorrection = 0.0;
    for (int point = 0; point < points; point++) {
      boolean finite = Double.isFinite(temperatureC[point]) && Double.isFinite(heatKW[point])
          && Double.isFinite(entropyKWPerK[point]);
      boolean ordered = point == 0 || temperatureC[point] >= temperatureC[point - 1];
      if (!finite || !ordered || total < 0.0) {
        throw new IllegalArgumentException("A heat profile must be finite and run from the cold end to the warm end");
      }
      double lowest = point == 0 ? 0.0 : this.heatKW[point - 1];
      this.heatKW[point] = Math.min(total, Math.max(lowest, heatKW[point]));
      largestCorrection = Math.max(largestCorrection, Math.abs(this.heatKW[point] - heatKW[point]));
    }
    this.largestHeatCorrectionKW = largestCorrection;
  }

  /**
   * Get the number of points.
   *
   * @return number of points, at least two
   */
  int size() {
    return temperatureC.length;
  }

  /**
   * Get the temperature of a point.
   *
   * @param point point index from the cold end
   * @return temperature in degrees Celsius
   */
  double getTemperatureC(int point) {
    return temperatureC[point];
  }

  /**
   * Get the coldest temperature.
   *
   * @return temperature at the cold end in degrees Celsius
   */
  double getColdEndTemperatureC() {
    return temperatureC[0];
  }

  /**
   * Get the warmest temperature.
   *
   * @return temperature at the warm end in degrees Celsius
   */
  double getWarmEndTemperatureC() {
    return temperatureC[temperatureC.length - 1];
  }

  /**
   * Get the heat of the complete stream.
   *
   * @return heat between the cold end and the warm end in kW
   */
  double getTotalHeatKW() {
    return heatKW[heatKW.length - 1];
  }

  /**
   * Get the largest change that was needed to make the heat non-decreasing.
   *
   * @return largest change of one point in kW, zero for a regular profile
   */
  double getLargestHeatCorrectionKW() {
    return largestHeatCorrectionKW;
  }

  /**
   * Add the heat and entropy of this stream at one temperature to a running sum.
   *
   * <p>
   * At a temperature where a pure fluid changes phase the stream has a range of heat values. {@code afterPhaseChange}
   * selects the upper end of that range. Below the cold end the stream adds nothing, and above the warm end it adds its
   * total.
   * </p>
   *
   * @param temperature temperature in degrees Celsius
   * @param afterPhaseChange true for the upper end of the range at this temperature, false for the lower end
   * @param sum running sum, with heat in kW first and entropy flow in kW/K second
   */
  void addAt(double temperature, boolean afterPhaseChange, double[] sum) {
    int last = temperatureC.length - 1;
    // The first point that is warmer than the temperature, or for the lower end of a range at least as warm.
    int above = 0;
    while (above <= last
        && (afterPhaseChange ? temperatureC[above] <= temperature : temperatureC[above] < temperature)) {
      above++;
    }
    if (above == 0) {
      return;
    }
    if (above > last) {
      sum[0] += heatKW[last];
      sum[1] += entropyKWPerK[last];
      return;
    }
    double share = (temperature - temperatureC[above - 1]) / (temperatureC[above] - temperatureC[above - 1]);
    sum[0] += heatKW[above - 1] + share * (heatKW[above] - heatKW[above - 1]);
    sum[1] += entropyKWPerK[above - 1] + share * (entropyKWPerK[above] - entropyKWPerK[above - 1]);
  }
}
