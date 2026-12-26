package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.Serializable;
import java.util.Arrays;

/**
 * Cycle statistics and flow-type classification of a slugging time series.
 *
 * <p>
 * The analysis looks at the part of a {@link SluggingTimeSeries} after a settling time. It finds the cycles of the
 * riser-base pressure, measures their period and amplitude, and derives the numbers a facility design needs: the peak
 * liquid and gas rates into the separator, the liquid surge volume a slug catcher must absorb, and the longest time
 * without liquid production. The cycle is then classified as a {@link SluggingType}.
 * </p>
 *
 * <p>
 * Cycles are found with a hysteresis (Schmitt) trigger on the riser-base pressure. With {@code mid} the middle of the
 * pressure range and {@code range} its width, a cycle starts each time the pressure has been below
 * {@code mid - 0.15 range} and then rises above {@code mid + 0.15 range}; the start time is that of the last upward
 * crossing of {@code mid} in between. Fluctuations smaller than 30 % of the range therefore never start a cycle. The
 * period is the mean spacing of the cycle starts and is reported only when two or more cycles were completed.
 * </p>
 *
 * <p>
 * Classification, with the thresholds as named constants of this class:
 * </p>
 * <ol>
 * <li>{@link SluggingType#STABLE} when the pressure amplitude is below 5 % of the liquid head of the riser, over the
 * whole settled window or over its second half. The second test keeps a start-up transient that is still dying out from
 * being reported as a cycle.</li>
 * <li>Otherwise, when the gas rate into the riser base is below 1 % of the inlet gas rate for more than 2 % of the time
 * and the amplitude is at least 25 % of the liquid head, the riser base is blocked:
 * {@link SluggingType#SEVERE_SLUGGING_1} when the mean liquid holdup of the riser reaches 0.97, so the liquid slug
 * fills the riser, else {@link SluggingType#SEVERE_SLUGGING_2}.</li>
 * <li>Otherwise {@link SluggingType#SEVERE_SLUGGING_3} when the amplitude is at least 40 % of the liquid head of the
 * riser, else {@link SluggingType#OSCILLATION}.</li>
 * <li>A type other than stable that rests on fewer than two completed cycles is replaced by
 * {@link SluggingType#NOT_SETTLED}: the window shows a drift or a cycle longer than the window.</li>
 * </ol>
 *
 * <p>
 * Stable flow has no cycle, so its period is NaN and its number of completed cycles is zero. The reported amplitude,
 * blockage and holdup are taken over the whole settled window, so choose a settling time after the start-up transient,
 * and check {@link Result#isCycleConfirmed()} and {@link Result#getLateToEarlyAmplitudeRatio()} before relying on a
 * type other than stable: a type that rests on fewer than two completed cycles is not confirmed.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SluggingCycleAnalysis {
  /** Pressure amplitude, as a fraction of the riser liquid head, below which the flow is called stable. */
  public static final double STABLE_RELATIVE_AMPLITUDE = 0.05;
  /** Pressure amplitude, as a fraction of the riser liquid head, from which an unblocked cycle is severe. */
  public static final double SEVERE_RELATIVE_AMPLITUDE = 0.40;
  /**
   * Smallest pressure amplitude, as a fraction of the riser liquid head, of severe slugging of type 1 or 2. A blocked
   * riser base with a smaller swing, as with strong gas lift, counts as an oscillation.
   */
  public static final double BLOCKED_SEVERE_RELATIVE_AMPLITUDE = 0.25;
  /** Gas rate into the riser, as a fraction of the mean inlet gas rate, below which the riser base is blocked. */
  public static final double BLOCKED_GAS_RATE_FRACTION = 0.01;
  /** Fraction of the settled time the riser base must be blocked for the cycle to count as blocked. */
  public static final double BLOCKED_TIME_FRACTION = 0.02;
  /** Mean liquid holdup of the riser from which the liquid slug is taken to fill the riser. */
  public static final double FULL_RISER_HOLDUP = 0.97;
  /** Half width of the hysteresis band of the cycle detector, as a fraction of the pressure range. */
  public static final double HYSTERESIS_FRACTION = 0.15;
  /** Outlet liquid rate, as a fraction of its mean, below which the pipe is taken not to produce liquid. */
  public static final double NO_PRODUCTION_RATE_FRACTION = 0.05;
  /** Number of completed cycles needed to report a period. */
  public static final int MINIMUM_CYCLES = 2;

  /** Smallest number of samples in the settled window. */
  private static final int MINIMUM_SAMPLES = 3;
  /** Pressure range, relative to the mean pressure, below which the signal is treated as flat. */
  private static final double FLAT_SIGNAL_RANGE = 1.0e-9;

  /** Utility class. */
  private SluggingCycleAnalysis() {
  }

  /**
   * Analyse the settled part of a time series.
   *
   * @param series time series of a simulation or a measurement
   * @param settledStartSeconds time in s from which the samples are used
   * @param riserLiquidHeadPa pressure difference of a riser full of liquid in Pa, which scales the amplitude
   * @param meanInletGasRateKgPerS gas mass rate fed at the inlet in kg/s, which scales the blockage test; zero switches
   * the blockage test off
   * @param liquidDensityKgM3 liquid density in kg/m3 that converts the liquid surge from mass to volume
   * @return cycle statistics and flow type
   * @throws IllegalArgumentException if the series is null, an argument is not finite, the head or the density is not
   * positive, the gas rate is negative, the settled window holds fewer than three samples or has no duration, or a
   * riser-base pressure in it is not finite
   */
  public static Result analyze(SluggingTimeSeries series, double settledStartSeconds, double riserLiquidHeadPa,
      double meanInletGasRateKgPerS, double liquidDensityKgM3) {
    if (series == null) {
      throw new IllegalArgumentException("time series is required");
    }
    if (Double.isNaN(settledStartSeconds) || Double.isInfinite(settledStartSeconds)) {
      throw new IllegalArgumentException("settled start time must be finite");
    }
    if (!(riserLiquidHeadPa > 0.0) || Double.isInfinite(riserLiquidHeadPa)) {
      throw new IllegalArgumentException("riser liquid head must be positive and finite");
    }
    if (!(meanInletGasRateKgPerS >= 0.0) || Double.isInfinite(meanInletGasRateKgPerS)) {
      throw new IllegalArgumentException("mean inlet gas rate must be non-negative and finite");
    }
    if (!(liquidDensityKgM3 > 0.0) || Double.isInfinite(liquidDensityKgM3)) {
      throw new IllegalArgumentException("liquid density must be positive and finite");
    }
    double[] time = series.getTimeSeconds();
    int first = 0;
    while (first < time.length && time[first] < settledStartSeconds) {
      first++;
    }
    int samples = time.length - first;
    if (samples < MINIMUM_SAMPLES) {
      throw new IllegalArgumentException("the settled window from " + settledStartSeconds + " s holds " + samples
          + " samples; at least " + MINIMUM_SAMPLES + " are needed");
    }
    double[] t = Arrays.copyOfRange(time, first, time.length);
    double duration = t[samples - 1] - t[0];
    if (!(duration > 0.0)) {
      throw new IllegalArgumentException("the settled window has no duration");
    }
    double[] basePressure = Arrays.copyOfRange(series.getRiserBasePressurePa(), first, time.length);
    for (double value : basePressure) {
      if (Double.isNaN(value) || Double.isInfinite(value)) {
        throw new IllegalArgumentException("riser-base pressures in the settled window must be finite");
      }
    }
    double[] inletPressure = Arrays.copyOfRange(series.getInletPressurePa(), first, time.length);
    double[] liquidRate = Arrays.copyOfRange(series.getOutletLiquidMassRateKgPerS(), first, time.length);
    double[] gasRate = Arrays.copyOfRange(series.getOutletGasMassRateKgPerS(), first, time.length);
    double[] riserGasRate = Arrays.copyOfRange(series.getRiserGasMassRateKgPerS(), first, time.length);
    double[] riserHoldup = Arrays.copyOfRange(series.getRiserLiquidHoldup(), first, time.length);
    double[] penetration = Arrays.copyOfRange(series.getLiquidPenetrationLengthM(), first, time.length);

    Result result = new Result();
    result.settledStartSeconds = t[0];
    result.settledDurationSeconds = duration;
    result.riserLiquidHeadPa = riserLiquidHeadPa;
    result.riserBasePressureMinimumPa = minimum(basePressure);
    result.riserBasePressureMaximumPa = maximum(basePressure);
    result.riserBasePressureMeanPa = trapezoidMean(t, basePressure);
    result.inletPressureMinimumPa = minimum(inletPressure);
    result.inletPressureMaximumPa = maximum(inletPressure);
    result.pressureAmplitudePa = result.riserBasePressureMaximumPa - result.riserBasePressureMinimumPa;
    result.relativeAmplitude = result.pressureAmplitudePa / riserLiquidHeadPa;
    double[] halfAmplitudes = halfWindowAmplitudes(t, basePressure);
    result.latePressureAmplitudePa = halfAmplitudes[1];
    result.lateToEarlyAmplitudeRatio = halfAmplitudes[0] > 0.0 ? halfAmplitudes[1] / halfAmplitudes[0] : Double.NaN;
    result.blockedTimeFraction = meanInletGasRateKgPerS > 0.0
        ? timeFractionBelow(t, riserGasRate, BLOCKED_GAS_RATE_FRACTION * meanInletGasRateKgPerS)
        : 0.0;
    result.maximumRiserHoldup = maximum(riserHoldup);
    // a flat second half with a blocked riser base is the plateau or the slow build-up of a cycle, not steady flow
    boolean blockedLate = meanInletGasRateKgPerS > 0.0 && lateTimeFractionBelow(t, riserGasRate,
        BLOCKED_GAS_RATE_FRACTION * meanInletGasRateKgPerS) > BLOCKED_TIME_FRACTION;
    result.type = classify(result.relativeAmplitude,
        blockedLate ? Double.NaN : result.latePressureAmplitudePa / riserLiquidHeadPa, result.blockedTimeFraction,
        result.maximumRiserHoldup);
    boolean blockedButFlat = blockedLate && result.type == SluggingType.STABLE;

    double[] starts = result.type == SluggingType.STABLE && !blockedButFlat ? new double[0]
        : cycleStarts(t, basePressure, result.riserBasePressureMinimumPa, result.riserBasePressureMaximumPa,
            result.riserBasePressureMeanPa);
    result.completedCycles = Math.max(0, starts.length - 1);
    result.periodSeconds = Double.NaN;
    result.periodStandardDeviationSeconds = Double.NaN;
    if (result.completedCycles >= MINIMUM_CYCLES) {
      double period = (starts[starts.length - 1] - starts[0]) / result.completedCycles;
      double squares = 0.0;
      for (int k = 1; k < starts.length; k++) {
        double deviation = starts[k] - starts[k - 1] - period;
        squares += deviation * deviation;
      }
      result.periodSeconds = period;
      result.periodStandardDeviationSeconds = Math.sqrt(squares / result.completedCycles);
    }

    if ((result.type != SluggingType.STABLE || blockedButFlat) && result.completedCycles < MINIMUM_CYCLES) {
      result.type = SluggingType.NOT_SETTLED;
    }

    result.maximumLiquidPenetrationM = maximum(penetration);
    result.peakOutletLiquidRateKgPerS = maximum(liquidRate);
    result.peakOutletGasRateKgPerS = maximum(gasRate);
    result.meanOutletLiquidRateKgPerS = intervalMean(t, liquidRate);
    double mean = result.meanOutletLiquidRateKgPerS;
    if (Double.isNaN(mean)) {
      result.liquidSurgeVolumeM3 = Double.NaN;
      result.longestNoProductionSeconds = Double.NaN;
    } else {
      double surgeKg = 0.0;
      if (result.completedCycles >= 1) {
        // the mean over whole cycles; the window mean is biased by the incomplete cycles at its ends
        double cycleMean = meanBetween(t, liquidRate, starts[0], starts[starts.length - 1]);
        for (int k = 1; k < starts.length; k++) {
          surgeKg = Math.max(surgeKg, excessMass(t, liquidRate, cycleMean, starts[k - 1], starts[k]));
        }
      } else {
        surgeKg = largestContiguousExcessMass(t, liquidRate, mean);
      }
      result.liquidSurgeVolumeM3 = surgeKg / liquidDensityKgM3;
      result.longestNoProductionSeconds = mean > 0.0
          ? longestTimeBelow(t, liquidRate, NO_PRODUCTION_RATE_FRACTION * mean)
          : 0.0;
    }
    return result;
  }

  /**
   * Assign a flow type from the numbers the classification rests on.
   *
   * @param relativeAmplitude riser-base pressure amplitude over the settled window divided by the riser liquid head
   * @param lateRelativeAmplitude the same for the second half of the settled window; NaN skips the test for a decaying
   * transient
   * @param blockedTimeFraction fraction of the time in which no gas enters the riser; NaN counts as not blocked
   * @param maximumRiserHoldup largest mean liquid holdup of the riser; NaN counts as not full
   * @return flow type
   */
  public static SluggingType classify(double relativeAmplitude, double lateRelativeAmplitude,
      double blockedTimeFraction, double maximumRiserHoldup) {
    if (!(relativeAmplitude >= STABLE_RELATIVE_AMPLITUDE) || lateRelativeAmplitude < STABLE_RELATIVE_AMPLITUDE) {
      return SluggingType.STABLE;
    }
    if (blockedTimeFraction > BLOCKED_TIME_FRACTION && relativeAmplitude >= BLOCKED_SEVERE_RELATIVE_AMPLITUDE) {
      return maximumRiserHoldup >= FULL_RISER_HOLDUP ? SluggingType.SEVERE_SLUGGING_1 : SluggingType.SEVERE_SLUGGING_2;
    }
    return relativeAmplitude >= SEVERE_RELATIVE_AMPLITUDE ? SluggingType.SEVERE_SLUGGING_3 : SluggingType.OSCILLATION;
  }

  /**
   * Find the start time of every cycle with a hysteresis trigger.
   *
   * @param t sample times in s
   * @param signal riser-base pressure in Pa
   * @param low smallest signal value
   * @param high largest signal value
   * @param mean mean signal value, which sets the size below which the range counts as zero
   * @return start times in s; one more than the number of completed cycles, or empty for a flat signal
   */
  private static double[] cycleStarts(double[] t, double[] signal, double low, double high, double mean) {
    double range = high - low;
    if (!(range > FLAT_SIGNAL_RANGE * Math.max(Math.abs(mean), 1.0))) {
      return new double[0];
    }
    double middle = 0.5 * (high + low);
    double lowerLevel = middle - HYSTERESIS_FRACTION * range;
    double upperLevel = middle + HYSTERESIS_FRACTION * range;
    double[] starts = new double[t.length];
    int count = 0;
    boolean armed = false;
    double lastMiddleCrossing = Double.NaN;
    for (int i = 0; i < t.length; i++) {
      double value = signal[i];
      if (i > 0 && signal[i - 1] < middle && value >= middle) {
        double fraction = (middle - signal[i - 1]) / (value - signal[i - 1]);
        lastMiddleCrossing = t[i - 1] + fraction * (t[i] - t[i - 1]);
      }
      if (value <= lowerLevel) {
        armed = true;
        lastMiddleCrossing = Double.NaN;
      } else if (value >= upperLevel && armed) {
        starts[count++] = Double.isNaN(lastMiddleCrossing) ? t[i] : lastMiddleCrossing;
        armed = false;
      }
    }
    return Arrays.copyOf(starts, count);
  }

  /**
   * Amplitude of the signal in the first and in the second half of the window.
   *
   * @param t sample times in s
   * @param signal riser-base pressure in Pa
   * @return amplitude of the first half and of the second half; both NaN when a half holds fewer than two samples
   */
  private static double[] halfWindowAmplitudes(double[] t, double[] signal) {
    double middle = 0.5 * (t[0] + t[t.length - 1]);
    int split = 0;
    while (split < t.length && t[split] < middle) {
      split++;
    }
    if (split < 2 || t.length - split < 2) {
      return new double[] {Double.NaN, Double.NaN};
    }
    double[] early = Arrays.copyOfRange(signal, 0, split);
    double[] late = Arrays.copyOfRange(signal, split, t.length);
    return new double[] {maximum(early) - minimum(early), maximum(late) - minimum(late)};
  }

  /**
   * Smallest value that is not NaN.
   *
   * @param values values
   * @return minimum, or NaN when every value is NaN
   */
  private static double minimum(double[] values) {
    double result = Double.NaN;
    for (double value : values) {
      if (!Double.isNaN(value) && (Double.isNaN(result) || value < result)) {
        result = value;
      }
    }
    return result;
  }

  /**
   * Largest value that is not NaN.
   *
   * @param values values
   * @return maximum, or NaN when every value is NaN
   */
  private static double maximum(double[] values) {
    double result = Double.NaN;
    for (double value : values) {
      if (!Double.isNaN(value) && (Double.isNaN(result) || value > result)) {
        result = value;
      }
    }
    return result;
  }

  /**
   * Time mean of a state variable by the trapezoidal rule.
   *
   * @param t sample times in s
   * @param values samples
   * @return time mean
   */
  private static double trapezoidMean(double[] t, double[] values) {
    double integral = 0.0;
    for (int i = 1; i < t.length; i++) {
      integral += 0.5 * (values[i] + values[i - 1]) * (t[i] - t[i - 1]);
    }
    return integral / (t[t.length - 1] - t[0]);
  }

  /**
   * Time mean of a rate whose samples each stand for the interval that ends at the sample.
   *
   * @param t sample times in s
   * @param values samples
   * @return time mean; NaN if a sample is NaN
   */
  private static double intervalMean(double[] t, double[] values) {
    double integral = 0.0;
    for (int i = 1; i < t.length; i++) {
      integral += values[i] * (t[i] - t[i - 1]);
    }
    return integral / (t[t.length - 1] - t[0]);
  }

  /**
   * Fraction of the time in which a rate is below a limit.
   *
   * @param t sample times in s
   * @param values samples, each standing for the interval that ends at the sample
   * @param limit limit
   * @return fraction from zero to one; NaN if a sample is NaN
   */
  private static double timeFractionBelow(double[] t, double[] values, double limit) {
    double below = 0.0;
    for (int i = 1; i < t.length; i++) {
      if (Double.isNaN(values[i])) {
        return Double.NaN;
      }
      if (values[i] < limit) {
        below += t[i] - t[i - 1];
      }
    }
    return below / (t[t.length - 1] - t[0]);
  }

  /**
   * Fraction of the second half of the window in which a rate is below a limit.
   *
   * @param t sample times in s
   * @param values samples, each standing for the interval that ends at the sample
   * @param limit limit
   * @return fraction from zero to one; zero if a sample is NaN or the second half has no duration
   */
  private static double lateTimeFractionBelow(double[] t, double[] values, double limit) {
    double middle = 0.5 * (t[0] + t[t.length - 1]);
    double below = 0.0;
    double total = 0.0;
    for (int i = 1; i < t.length; i++) {
      if (t[i - 1] < middle) {
        continue;
      }
      if (Double.isNaN(values[i])) {
        return 0.0;
      }
      total += t[i] - t[i - 1];
      if (values[i] < limit) {
        below += t[i] - t[i - 1];
      }
    }
    return total > 0.0 ? below / total : 0.0;
  }

  /**
   * Longest unbroken time in which a rate is below a limit.
   *
   * @param t sample times in s
   * @param values samples, each standing for the interval that ends at the sample
   * @param limit limit
   * @return longest time in s
   */
  private static double longestTimeBelow(double[] t, double[] values, double limit) {
    double longest = 0.0;
    double current = 0.0;
    for (int i = 1; i < t.length; i++) {
      if (values[i] < limit) {
        current += t[i] - t[i - 1];
        longest = Math.max(longest, current);
      } else {
        current = 0.0;
      }
    }
    return longest;
  }

  /**
   * Mass delivered above a mean rate between two times.
   *
   * @param t sample times in s
   * @param values rate samples in kg/s, each standing for the interval that ends at the sample
   * @param mean mean rate in kg/s
   * @param from start time in s
   * @param to end time in s
   * @return time integral of the positive part of the rate minus the mean, in kg
   */
  private static double excessMass(double[] t, double[] values, double mean, double from, double to) {
    double mass = 0.0;
    for (int i = 1; i < t.length; i++) {
      double overlap = Math.min(t[i], to) - Math.max(t[i - 1], from);
      if (overlap > 0.0 && values[i] > mean) {
        mass += (values[i] - mean) * overlap;
      }
    }
    return mass;
  }

  /**
   * Time mean of a rate between two times.
   *
   * @param t sample times in s
   * @param values rate samples, each standing for the interval that ends at the sample
   * @param from start time in s
   * @param to end time in s, after the start time
   * @return time mean of the rate
   */
  private static double meanBetween(double[] t, double[] values, double from, double to) {
    double integral = 0.0;
    for (int i = 1; i < t.length; i++) {
      double overlap = Math.min(t[i], to) - Math.max(t[i - 1], from);
      if (overlap > 0.0) {
        integral += values[i] * overlap;
      }
    }
    return integral / (to - from);
  }

  /**
   * Largest mass delivered above a mean rate in one unbroken run of samples above the mean.
   *
   * @param t sample times in s
   * @param values rate samples in kg/s, each standing for the interval that ends at the sample
   * @param mean mean rate in kg/s
   * @return mass in kg
   */
  private static double largestContiguousExcessMass(double[] t, double[] values, double mean) {
    double largest = 0.0;
    double current = 0.0;
    for (int i = 1; i < t.length; i++) {
      if (values[i] > mean) {
        current += (values[i] - mean) * (t[i] - t[i - 1]);
        largest = Math.max(largest, current);
      } else {
        current = 0.0;
      }
    }
    return largest;
  }

  /**
   * Cycle statistics and flow type of one time series.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;

    private SluggingType type;
    private double periodSeconds;
    private double periodStandardDeviationSeconds;
    private int completedCycles;
    private double riserBasePressureMinimumPa;
    private double riserBasePressureMaximumPa;
    private double riserBasePressureMeanPa;
    private double inletPressureMinimumPa;
    private double inletPressureMaximumPa;
    private double pressureAmplitudePa;
    private double relativeAmplitude;
    private double riserLiquidHeadPa;
    private double blockedTimeFraction;
    private double maximumRiserHoldup;
    private double maximumLiquidPenetrationM;
    private double peakOutletLiquidRateKgPerS;
    private double meanOutletLiquidRateKgPerS;
    private double peakOutletGasRateKgPerS;
    private double liquidSurgeVolumeM3;
    private double longestNoProductionSeconds;
    private double settledStartSeconds;
    private double settledDurationSeconds;
    private double latePressureAmplitudePa;
    private double lateToEarlyAmplitudeRatio;

    /** Create an empty result that {@link SluggingCycleAnalysis} fills in. */
    private Result() {
    }

    /** @return flow type */
    public SluggingType getType() {
      return type;
    }

    /** @return mean cycle period in s; NaN for stable flow and when fewer than two cycles were completed */
    public double getPeriodSeconds() {
      return periodSeconds;
    }

    /** @return standard deviation of the cycle periods in s; NaN when fewer than two cycles were completed */
    public double getPeriodStandardDeviationSeconds() {
      return periodStandardDeviationSeconds;
    }

    /** @return number of completed cycles in the settled window; zero for stable flow */
    public int getCompletedCycles() {
      return completedCycles;
    }

    /** @return true when at least two cycles were completed, so the cycle is sustained and has a period */
    public boolean isCycleConfirmed() {
      return completedCycles >= MINIMUM_CYCLES;
    }

    /** @return smallest riser-base pressure in Pa */
    public double getRiserBasePressureMinimumPa() {
      return riserBasePressureMinimumPa;
    }

    /** @return largest riser-base pressure in Pa */
    public double getRiserBasePressureMaximumPa() {
      return riserBasePressureMaximumPa;
    }

    /** @return time-mean riser-base pressure in Pa */
    public double getRiserBasePressureMeanPa() {
      return riserBasePressureMeanPa;
    }

    /** @return smallest inlet pressure in Pa */
    public double getInletPressureMinimumPa() {
      return inletPressureMinimumPa;
    }

    /** @return largest inlet pressure in Pa */
    public double getInletPressureMaximumPa() {
      return inletPressureMaximumPa;
    }

    /** @return largest minus smallest riser-base pressure in Pa */
    public double getPressureAmplitudePa() {
      return pressureAmplitudePa;
    }

    /** @return pressure amplitude divided by the liquid head of the riser */
    public double getRelativeAmplitude() {
      return relativeAmplitude;
    }

    /** @return liquid head of the riser in Pa that the amplitude was divided by */
    public double getRiserLiquidHeadPa() {
      return riserLiquidHeadPa;
    }

    /**
     * Fraction of the settled time in which the riser base is blocked.
     *
     * @return fraction of the time with a gas rate into the riser below 1 % of the inlet gas rate; zero when no inlet
     * gas rate was given, NaN when the gas rate into the riser was not recorded
     */
    public double getBlockedTimeFraction() {
      return blockedTimeFraction;
    }

    /** @return largest mean liquid holdup of the riser */
    public double getMaximumRiserHoldup() {
      return maximumRiserHoldup;
    }

    /** @return largest length of liquid-filled pipe upstream of the riser base in m */
    public double getMaximumLiquidPenetrationM() {
      return maximumLiquidPenetrationM;
    }

    /** @return largest liquid mass rate leaving the outlet in kg/s */
    public double getPeakOutletLiquidRateKgPerS() {
      return peakOutletLiquidRateKgPerS;
    }

    /** @return time-mean liquid mass rate leaving the outlet in kg/s */
    public double getMeanOutletLiquidRateKgPerS() {
      return meanOutletLiquidRateKgPerS;
    }

    /** @return largest gas mass rate leaving the outlet in kg/s */
    public double getPeakOutletGasRateKgPerS() {
      return peakOutletGasRateKgPerS;
    }

    /**
     * Liquid volume a slug catcher must absorb.
     *
     * @return largest volume of liquid delivered above the mean liquid rate within one cycle, in m3; without a
     * completed cycle, the largest volume delivered above the mean rate in one unbroken surge
     */
    public double getLiquidSurgeVolumeM3() {
      return liquidSurgeVolumeM3;
    }

    /** @return longest unbroken time in s with an outlet liquid rate below 5 % of its mean */
    public double getLongestNoProductionSeconds() {
      return longestNoProductionSeconds;
    }

    /** @return time of the first sample that was used, in s */
    public double getSettledStartSeconds() {
      return settledStartSeconds;
    }

    /** @return length of the settled window in s */
    public double getSettledDurationSeconds() {
      return settledDurationSeconds;
    }

    /** @return largest minus smallest riser-base pressure in the second half of the settled window, in Pa */
    public double getLatePressureAmplitudePa() {
      return latePressureAmplitudePa;
    }

    /**
     * Whether the oscillation grows or decays within the settled window.
     *
     * @return pressure amplitude of the second half of the window divided by that of the first half; about one for a
     * sustained cycle, well below one for a decaying transient, NaN when the first half is flat
     */
    public double getLateToEarlyAmplitudeRatio() {
      return lateToEarlyAmplitudeRatio;
    }

    /**
     * Build the JSON object of this result.
     *
     * @return JSON object with one member per statistic; values that are not finite are null
     */
    JsonObject toJsonObject() {
      JsonObject json = new JsonObject();
      json.addProperty("type", type.name());
      json.addProperty("typeDescription", type.getDescription());
      addNumber(json, "periodSeconds", periodSeconds);
      addNumber(json, "periodStandardDeviationSeconds", periodStandardDeviationSeconds);
      json.addProperty("completedCycles", completedCycles);
      json.addProperty("cycleConfirmed", isCycleConfirmed());
      addNumber(json, "riserBasePressureMinimumPa", riserBasePressureMinimumPa);
      addNumber(json, "riserBasePressureMaximumPa", riserBasePressureMaximumPa);
      addNumber(json, "riserBasePressureMeanPa", riserBasePressureMeanPa);
      addNumber(json, "inletPressureMinimumPa", inletPressureMinimumPa);
      addNumber(json, "inletPressureMaximumPa", inletPressureMaximumPa);
      addNumber(json, "pressureAmplitudePa", pressureAmplitudePa);
      addNumber(json, "relativeAmplitude", relativeAmplitude);
      addNumber(json, "riserLiquidHeadPa", riserLiquidHeadPa);
      addNumber(json, "blockedTimeFraction", blockedTimeFraction);
      addNumber(json, "maximumRiserHoldup", maximumRiserHoldup);
      addNumber(json, "maximumLiquidPenetrationM", maximumLiquidPenetrationM);
      addNumber(json, "peakOutletLiquidRateKgPerS", peakOutletLiquidRateKgPerS);
      addNumber(json, "meanOutletLiquidRateKgPerS", meanOutletLiquidRateKgPerS);
      addNumber(json, "peakOutletGasRateKgPerS", peakOutletGasRateKgPerS);
      addNumber(json, "liquidSurgeVolumeM3", liquidSurgeVolumeM3);
      addNumber(json, "longestNoProductionSeconds", longestNoProductionSeconds);
      addNumber(json, "settledStartSeconds", settledStartSeconds);
      addNumber(json, "settledDurationSeconds", settledDurationSeconds);
      addNumber(json, "latePressureAmplitudePa", latePressureAmplitudePa);
      addNumber(json, "lateToEarlyAmplitudeRatio", lateToEarlyAmplitudeRatio);
      return json;
    }

    /**
     * Write this result as JSON.
     *
     * @return pretty-printed JSON; values that are not finite are null
     */
    public String toJson() {
      return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(toJsonObject());
    }
  }

  /**
   * Add a number to a JSON object, or null when it is not finite.
   *
   * @param json object to add to
   * @param name member name
   * @param value value
   */
  static void addNumber(JsonObject json, String name, double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      json.add(name, JsonNull.INSTANCE);
    } else {
      json.addProperty(name, value);
    }
  }
}
