package neqsim.process.mechanicaldesign.heatexchanger;

import java.util.Locale;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Counter-current temperature driving force between one process stream and a utility.
 *
 * <p>
 * The usual logarithmic mean of the two end differences is only right when both streams change temperature linearly
 * with the transferred heat. A condenser does not: most of the heat leaves at the condensing temperature, which can be
 * close to the coolant even when both ends look comfortable. The process side is therefore divided into steps of equal
 * heat. Each step boundary is flashed at its enthalpy and pressure, which gives the real cooling or heating curve.
 * Every step is short enough to be treated as linear, so it gets its own logarithmic mean. The steps carry the same
 * heat q, and the areas of the steps add up:
 * </p>
 *
 * <p>
 * UA = sum(q / LMTD_i), and the mean temperature difference is Q / UA.
 * </p>
 *
 * <p>
 * The utility temperature is taken as linear between supply and return, which is exact for a constant heat capacity and
 * for a boiling or condensing utility with equal supply and return temperatures.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class UtilityDrivingForce {
  /** Number of equal-heat steps. With 20 steps a propane condenser is within 1 % of the result with 400 steps. */
  static final int DEFAULT_STEPS = 20;

  /** Mean temperature difference in K, weighted with the transferred heat. */
  private final double meanTemperatureDifference;
  /** Smallest temperature difference along the exchanger in K. */
  private final double minimumTemperatureDifference;
  /** True when the process curve was calculated, false when only the end temperatures were used. */
  private final boolean curveResolved;

  /**
   * Stores one calculated driving force.
   *
   * @param meanTemperatureDifference mean difference in K
   * @param minimumTemperatureDifference smallest difference in K
   * @param curveResolved whether the process curve was calculated
   */
  private UtilityDrivingForce(double meanTemperatureDifference, double minimumTemperatureDifference,
      boolean curveResolved) {
    this.meanTemperatureDifference = meanTemperatureDifference;
    this.minimumTemperatureDifference = minimumTemperatureDifference;
    this.curveResolved = curveResolved;
  }

  /**
   * Calculates the driving force of a solved single-stream heater or cooler.
   *
   * @param name equipment name for messages
   * @param inlet process inlet stream
   * @param outlet process outlet stream
   * @param utilitySupply utility supply temperature in K
   * @param utilityReturn utility return temperature in K
   * @param heating true when the process stream is heated
   * @param steps number of equal-heat steps, at least 1
   * @return driving force with a positive temperature difference everywhere
   * @throws IllegalStateException if the utility temperatures cannot transfer the heat
   */
  static UtilityDrivingForce calculate(String name, StreamInterface inlet, StreamInterface outlet, double utilitySupply,
      double utilityReturn, boolean heating, int steps) {
    double processIn = inlet.getTemperature();
    double processOut = outlet.getTemperature();
    if (heating ? utilityReturn > utilitySupply : utilityReturn < utilitySupply) {
      throw new IllegalStateException(
          String.format(Locale.ROOT, "%s: a utility that %s the process cannot go from %.2f C supply to %.2f C return.",
              name, heating ? "heats" : "cools", utilitySupply - 273.15, utilityReturn - 273.15));
    }
    // The ends are checked before the curve, so an impossible utility is reported without any flash.
    requirePositive(name, difference(processIn, utilityReturn, heating), processIn, utilityReturn);
    requirePositive(name, difference(processOut, utilitySupply, heating), processOut, utilitySupply);

    double[] processTemperatures = processCurve(inlet, outlet, Math.max(steps, 1));
    boolean resolved = processTemperatures != null;
    if (!resolved) {
      processTemperatures = new double[] {processIn, processOut};
    }

    int intervals = processTemperatures.length - 1;
    double smallest = Double.POSITIVE_INFINITY;
    double inverseMeanSum = 0.0;
    double previous = Double.NaN;
    for (int i = 0; i <= intervals; i++) {
      // Counter-current: the process inlet meets the utility return.
      double utility = utilityReturn + (utilitySupply - utilityReturn) * i / intervals;
      double current = difference(processTemperatures[i], utility, heating);
      requirePositive(name, current, processTemperatures[i], utility);
      smallest = Math.min(smallest, current);
      if (i > 0) {
        inverseMeanSum += 1.0 / logarithmicMean(previous, current);
      }
      previous = current;
    }
    return new UtilityDrivingForce(intervals / inverseMeanSum, smallest, resolved);
  }

  /**
   * Calculates the process temperatures at equal enthalpy steps from inlet to outlet.
   *
   * <p>
   * The pressure is taken as linear with the transferred heat. The end points keep the temperatures of the solved
   * streams.
   * </p>
   *
   * @param inlet process inlet stream
   * @param outlet process outlet stream
   * @param steps number of steps
   * @return steps + 1 temperatures in K, or null when a flash does not give a usable temperature
   */
  private static double[] processCurve(StreamInterface inlet, StreamInterface outlet, int steps) {
    double[] temperatures = new double[steps + 1];
    temperatures[0] = inlet.getTemperature();
    temperatures[steps] = outlet.getTemperature();
    try {
      // Clones keep the solved streams untouched.
      SystemInterface state = inlet.getFluid().clone();
      SystemInterface end = outlet.getFluid().clone();
      state.init(3);
      end.init(3);
      double inletEnthalpy = state.getEnthalpy();
      double enthalpyChange = end.getEnthalpy() - inletEnthalpy;
      double inletPressure = state.getPressure();
      double pressureChange = end.getPressure() - inletPressure;
      ThermodynamicOperations operations = new ThermodynamicOperations(state);
      for (int i = 1; i < steps; i++) {
        double fraction = (double) i / steps;
        state.setPressure(inletPressure + fraction * pressureChange);
        operations.PHflash(inletEnthalpy + fraction * enthalpyChange);
        temperatures[i] = state.getTemperature();
        if (!Double.isFinite(temperatures[i]) || temperatures[i] <= 0.0) {
          return null;
        }
      }
      return temperatures;
    } catch (RuntimeException failedFlash) {
      return null; // The caller reports that only the end temperatures were used.
    }
  }

  /**
   * Returns the signed driving force at one position.
   *
   * @param process process temperature in K
   * @param utility utility temperature in K
   * @param heating true when the utility must be the hotter side
   * @return positive difference in K when heat flows the right way
   */
  private static double difference(double process, double utility, boolean heating) {
    return heating ? utility - process : process - utility;
  }

  /**
   * Stops when heat would have to flow from cold to hot.
   *
   * @param name equipment name
   * @param difference signed driving force in K
   * @param process process temperature in K
   * @param utility utility temperature in K
   */
  private static void requirePositive(String name, double difference, double process, double utility) {
    if (!(difference > 0.0)) {
      throw new IllegalStateException(String.format(Locale.ROOT,
          "%s: temperature cross. The process is at %.2f C where the utility is at %.2f C. "
              + "Change the utility supply or return temperature, or the process outlet temperature.",
          name, process - 273.15, utility - 273.15));
    }
  }

  /**
   * Returns the logarithmic mean of two positive differences.
   *
   * @param first first difference in K
   * @param second second difference in K
   * @return logarithmic mean in K
   */
  private static double logarithmicMean(double first, double second) {
    double ratio = first / second;
    // Near a ratio of one the logarithmic form is 0/0, while the arithmetic mean is exact to second order.
    return Math.abs(ratio - 1.0) < 1.0e-5 ? 0.5 * (first + second) : (first - second) / Math.log(ratio);
  }

  /**
   * Returns the mean temperature difference weighted with the transferred heat.
   *
   * @return mean temperature difference in K
   */
  double getMeanTemperatureDifference() {
    return meanTemperatureDifference;
  }

  /**
   * Returns the smallest temperature difference along the exchanger.
   *
   * @return smallest difference in K
   */
  double getMinimumTemperatureDifference() {
    return minimumTemperatureDifference;
  }

  /**
   * Reports whether the cooling or heating curve was calculated.
   *
   * @return false when only the end temperatures were used
   */
  boolean isCurveResolved() {
    return curveResolved;
  }
}
