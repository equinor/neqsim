package neqsim.process.equipment.heatexchanger;

import java.io.Serializable;
import java.util.function.Predicate;

/**
 * Temperatures of the hot and the cold stream along a two-stream heat exchanger, as a function of transferred heat.
 *
 * <p>
 * Position zero is the end where the hot stream enters. In counter-current flow the cold stream leaves at that end, in
 * co-current flow it enters there. The points are the zone boundaries of the UA calculation: between two points both
 * temperatures are straight lines in heat, so the log-mean temperature difference is exact for each zone. UA is the sum
 * of zone heat divided by zone log-mean temperature difference.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class HeatExchangerTemperatureProfile implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Halvings of the heat interval in the UA solution; gives about 1e-15 of the heat span. */
  private static final int MAX_BISECTIONS = 50;

  /** Heat transferred between the hot inlet end and each point [W]. */
  private final double[] heat;
  /** Hot-stream temperature at each point [K]. */
  private final double[] hotTemperature;
  /** Cold-stream temperature at each point [K]. */
  private final double[] coldTemperature;

  /**
   * Creates a profile from its points.
   *
   * @param heat heat from the hot inlet end [W]
   * @param hotTemperature hot-stream temperature [K]
   * @param coldTemperature cold-stream temperature [K]
   */
  private HeatExchangerTemperatureProfile(double[] heat, double[] hotTemperature, double[] coldTemperature) {
    this.heat = heat;
    this.hotTemperature = hotTemperature;
    this.coldTemperature = coldTemperature;
  }

  /**
   * Places two stream curves against each other for a given duty.
   *
   * <p>
   * Every point of both curves becomes a zone boundary. The cold curve starts at the cold inlet, so in counter-current
   * flow it is read backwards.
   * </p>
   *
   * @param hot curve of the stream that gives off heat
   * @param cold curve of the stream that takes up heat
   * @param duty total transferred heat [W], within both curves
   * @param counterCurrent true for counter-current flow, false for co-current flow
   * @return temperature profile
   */
  static HeatExchangerTemperatureProfile of(StreamHeatCurve hot, StreamHeatCurve cold, double duty,
      boolean counterCurrent) {
    double[] boundaries = new double[hot.size() + cold.size() + 2];
    int count = 0;
    boundaries[count++] = 0.0;
    int hotIndex = 0;
    int coldIndex = counterCurrent ? cold.size() - 1 : 0;
    int coldStep = counterCurrent ? -1 : 1;
    // Merge the two sorted lists of points into one sorted list without duplicates.
    while (hotIndex < hot.size() || coldIndex >= 0 && coldIndex < cold.size()) {
      double nextHot = hotIndex < hot.size() ? hot.heatAt(hotIndex) : Double.POSITIVE_INFINITY;
      double nextCold = Double.POSITIVE_INFINITY;
      if (coldIndex >= 0 && coldIndex < cold.size()) {
        nextCold = counterCurrent ? duty - cold.heatAt(coldIndex) : cold.heatAt(coldIndex);
      }
      double next = Math.min(nextHot, nextCold);
      if (nextHot <= nextCold) {
        hotIndex++;
      } else {
        coldIndex += coldStep;
      }
      if (next > boundaries[count - 1] && next < duty) {
        boundaries[count++] = next;
      }
    }
    boundaries[count++] = duty;

    double[] heat = java.util.Arrays.copyOf(boundaries, count);
    double[] hotTemperature = new double[count];
    double[] coldTemperature = new double[count];
    for (int i = 0; i < count; i++) {
      hotTemperature[i] = hot.temperatureAt(heat[i]);
      coldTemperature[i] = cold.temperatureAt(counterCurrent ? duty - heat[i] : heat[i]);
    }
    return new HeatExchangerTemperatureProfile(heat, hotTemperature, coldTemperature);
  }

  /**
   * Finds the duty of an exchanger with a given UA.
   *
   * <p>
   * The UA that is needed for a duty rises steadily with the duty, and becomes infinite when the two temperature curves
   * touch. The duty is therefore bracketed between zero and the smallest heat span, and the interval is halved. A trial
   * duty where the curves touch or cross needs infinite UA and moves the upper limit down, so the solution can never
   * cross. The stream curves are calculated beforehand, so no flash is needed here.
   * </p>
   *
   * @param hot curve of the stream that gives off heat
   * @param cold curve of the stream that takes up heat
   * @param conductance UA [W/K], positive and finite
   * @param counterCurrent true for counter-current flow, false for co-current flow
   * @return profile at the calculated duty
   */
  static HeatExchangerTemperatureProfile solve(StreamHeatCurve hot, StreamHeatCurve cold, double conductance,
      boolean counterCurrent) {
    return largestDuty(hot, cold, Math.min(hot.heatSpan(), cold.heatSpan()), counterCurrent,
        profile -> profile.getUA() < conductance);
  }

  /**
   * Finds the duty where the smallest temperature difference in the exchanger has a given value.
   *
   * <p>
   * More heat brings the two temperature curves closer to each other at every place, so the smallest difference falls
   * steadily with the duty and the same bracketing as for UA works.
   * </p>
   *
   * @param hot curve of the stream that gives off heat
   * @param cold curve of the stream that takes up heat
   * @param maximumDuty upper limit of the duty [W], within both curves
   * @param approach smallest temperature difference [K], not above the difference between the inlets
   * @param counterCurrent true for counter-current flow, false for co-current flow
   * @return profile at the calculated duty
   */
  static HeatExchangerTemperatureProfile solveApproach(StreamHeatCurve hot, StreamHeatCurve cold, double maximumDuty,
      double approach, boolean counterCurrent) {
    return largestDuty(hot, cold, maximumDuty, counterCurrent,
        profile -> profile.getMinimumTemperatureDifference() > approach);
  }

  /**
   * Finds the largest duty that an exchanger can reach, by halving the interval between zero and the maximum.
   *
   * @param hot curve of the stream that gives off heat
   * @param cold curve of the stream that takes up heat
   * @param maximumDuty upper limit of the duty [W]
   * @param counterCurrent true for counter-current flow, false for co-current flow
   * @param isReachable tells whether the exchanger can reach the duty of a profile; true below one duty, false above it
   * @return profile at the largest duty
   */
  private static HeatExchangerTemperatureProfile largestDuty(StreamHeatCurve hot, StreamHeatCurve cold,
      double maximumDuty, boolean counterCurrent, Predicate<HeatExchangerTemperatureProfile> isReachable) {
    double low = 0.0;
    double high = maximumDuty;
    for (int i = 0; i < MAX_BISECTIONS; i++) {
      double middle = 0.5 * (low + high);
      if (isReachable.test(of(hot, cold, middle, counterCurrent))) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return of(hot, cold, low, counterCurrent);
  }

  /**
   * Calculates the UA that belongs to this profile.
   *
   * @return sum of heat divided by log-mean temperature difference over all zones [W/K], or positive infinity when the
   * streams touch or cross
   */
  public double getUA() {
    double sum = 0.0;
    for (int i = 1; i < heat.length; i++) {
      double first = hotTemperature[i - 1] - coldTemperature[i - 1];
      double second = hotTemperature[i] - coldTemperature[i];
      if (!(first > 0.0) || !(second > 0.0)) {
        return Double.POSITIVE_INFINITY;
      }
      sum += (heat[i] - heat[i - 1]) / logMean(first, second);
    }
    return sum;
  }

  /**
   * Calculates the log-mean of two positive temperature differences.
   *
   * @param first temperature difference at one end [K]
   * @param second temperature difference at the other end [K]
   * @return log-mean temperature difference [K]
   */
  private static double logMean(double first, double second) {
    // The formula is 0/0 for equal ends. The arithmetic mean differs by less than 1e-9 here.
    if (Math.abs(first - second) < 1.0e-4 * first) {
      return 0.5 * (first + second);
    }
    return (first - second) / Math.log(first / second);
  }

  /**
   * Gets the transferred heat of the whole exchanger.
   *
   * @return duty [W]
   */
  public double getDuty() {
    return heat[heat.length - 1];
  }

  /**
   * Gets the smallest temperature difference between the streams, inside the exchanger or at an end.
   *
   * @return hot minus cold temperature [K]; negative when the streams cross
   */
  public double getMinimumTemperatureDifference() {
    int index = pinchIndex();
    return hotTemperature[index] - coldTemperature[index];
  }

  /**
   * Gets the place of the smallest temperature difference.
   *
   * @return part of the duty that is transferred between the hot inlet end and this place, from 0 to 1
   */
  public double getMinimumTemperatureDifferencePosition() {
    double duty = getDuty();
    return duty > 0.0 ? heat[pinchIndex()] / duty : 0.0;
  }

  /**
   * Finds the point with the smallest temperature difference.
   *
   * @return point index
   */
  private int pinchIndex() {
    int best = 0;
    for (int i = 1; i < heat.length; i++) {
      if (hotTemperature[i] - coldTemperature[i] < hotTemperature[best] - coldTemperature[best]) {
        best = i;
      }
    }
    return best;
  }

  /**
   * Gets the temperature of the hot stream where it leaves.
   *
   * @return hot outlet temperature [K]
   */
  double getHotOutletTemperature() {
    return hotTemperature[hotTemperature.length - 1];
  }

  /**
   * Gets the temperature of the cold stream where it leaves.
   *
   * @param counterCurrent true for counter-current flow, false for co-current flow
   * @return cold outlet temperature [K]
   */
  double getColdOutletTemperature(boolean counterCurrent) {
    return coldTemperature[counterCurrent ? 0 : coldTemperature.length - 1];
  }

  /**
   * Gets the heat transferred between the hot inlet end and each point.
   *
   * @return copy of the heat values [W], from zero to the duty
   */
  public double[] getHeat() {
    return heat.clone();
  }

  /**
   * Gets the hot-stream temperature at each point.
   *
   * @return copy of the temperatures [K]
   */
  public double[] getHotTemperature() {
    return hotTemperature.clone();
  }

  /**
   * Gets the cold-stream temperature at each point.
   *
   * @return copy of the temperatures [K]
   */
  public double[] getColdTemperature() {
    return coldTemperature.clone();
  }
}
