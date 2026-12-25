package neqsim.process.equipment.heatexchanger;

import java.util.Arrays;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Temperature of one exchanger stream as a function of the heat it has given off or taken up.
 *
 * <p>
 * The curve is a list of points joined by straight lines. The points come from temperature-pressure flashes at the
 * inlet pressure between the inlet temperature and an end temperature, so condensation, evaporation and a varying heat
 * capacity are included. Points are added only where a straight line misses the calculated temperature: a dew point or
 * a bubble point gets many points, a region with constant heat capacity gets few.
 * </p>
 *
 * <p>
 * Sampling in temperature also handles a pure component, where the heat jumps at the boiling temperature. The step that
 * holds the jump is halved until its ends are {@link #TEMPERATURE_TOLERANCE} apart, which leaves an almost horizontal
 * line for the latent heat.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class StreamHeatCurve {
  /** Number of equal temperature steps before refinement. */
  private static final int INITIAL_INTERVALS = 8;
  /** Largest number of times one initial step can be halved. */
  private static final int MAX_HALVINGS = 16;
  /** Accepted temperature error of a straight line at the middle of a step [K]. */
  private static final double TEMPERATURE_TOLERANCE = 0.02;

  /** Transferred heat at each point [W], increasing from zero at the inlet. */
  private final double[] heat;
  /** Temperature at each point [K]. */
  private final double[] temperature;

  /**
   * Creates a curve from its points.
   *
   * @param heat transferred heat [W], strictly increasing from zero
   * @param temperature temperature at each heat [K]
   */
  StreamHeatCurve(double[] heat, double[] temperature) {
    this.heat = heat;
    this.temperature = temperature;
  }

  /**
   * Creates the straight curve of a stream with constant heat capacity. An infinite heat capacity rate gives constant
   * temperature.
   *
   * @param inletTemperature inlet temperature [K]
   * @param signedCapacityRate heat capacity rate [W/K], negative for a stream that is cooled
   * @param heatSpan largest transferred heat [W]
   * @return curve with two points
   */
  static StreamHeatCurve linear(double inletTemperature, double signedCapacityRate, double heatSpan) {
    return new StreamHeatCurve(new double[] {0.0, heatSpan},
        new double[] {inletTemperature, inletTemperature + heatSpan / signedCapacityRate});
  }

  /**
   * Calculates the curve of a stream with flashes at constant pressure.
   *
   * @param inlet calculated inlet fluid; it is not changed
   * @param endTemperature temperature where the curve ends [K], different from the inlet temperature
   * @param heatSpan largest heat that is needed [W], positive; the curve is not refined after it
   * @return curve that starts at the inlet
   * @throws IllegalStateException if a flash fails, or if the heat does not increase towards the end temperature
   */
  static StreamHeatCurve fromFlashes(SystemInterface inlet, double endTemperature, double heatSpan) {
    double inletTemperature = inlet.getTemperature();
    FlashSampler sampler = new FlashSampler(inlet, endTemperature > inletTemperature ? 1.0 : -1.0);
    PointList points = new PointList();
    points.add(0.0, inletTemperature);
    double leftHeat = 0.0;
    double leftTemperature = inletTemperature;
    for (int i = 1; i <= INITIAL_INTERVALS && leftHeat < heatSpan; i++) {
      double rightTemperature = inletTemperature + (endTemperature - inletTemperature) * i / INITIAL_INTERVALS;
      double rightHeat = sampler.heat(rightTemperature);
      refine(sampler, points, leftHeat, leftTemperature, rightHeat, rightTemperature, heatSpan, MAX_HALVINGS);
      points.add(rightHeat, rightTemperature);
      leftHeat = rightHeat;
      leftTemperature = rightTemperature;
    }
    return new StreamHeatCurve(points.heats(), points.temperatures());
  }

  /**
   * Halves a step until the straight line between its ends agrees with a flash in the middle.
   *
   * @param sampler flash calculation
   * @param points list that receives the points inside the step, in order
   * @param leftHeat heat at the start of the step [W]
   * @param leftTemperature temperature at the start of the step [K]
   * @param rightHeat heat at the end of the step [W]
   * @param rightTemperature temperature at the end of the step [K]
   * @param heatSpan largest heat that is needed [W]
   * @param halvingsLeft number of further halvings allowed
   */
  private static void refine(FlashSampler sampler, PointList points, double leftHeat, double leftTemperature,
      double rightHeat, double rightTemperature, double heatSpan, int halvingsLeft) {
    if (leftHeat >= heatSpan || Math.abs(rightTemperature - leftTemperature) <= TEMPERATURE_TOLERANCE) {
      return;
    }
    double middleTemperature = 0.5 * (leftTemperature + rightTemperature);
    double middleHeat = sampler.heat(middleTemperature);
    double lineTemperature = leftTemperature
        + (rightTemperature - leftTemperature) * (middleHeat - leftHeat) / (rightHeat - leftHeat);
    // The negated comparison also divides a step without any heat, where the line is undefined.
    boolean divide = halvingsLeft > 0 && !(Math.abs(lineTemperature - middleTemperature) <= TEMPERATURE_TOLERANCE);
    if (divide) {
      refine(sampler, points, leftHeat, leftTemperature, middleHeat, middleTemperature, heatSpan, halvingsLeft - 1);
    }
    points.add(middleHeat, middleTemperature);
    if (divide) {
      refine(sampler, points, middleHeat, middleTemperature, rightHeat, rightTemperature, heatSpan, halvingsLeft - 1);
    }
  }

  /**
   * Gets the number of points.
   *
   * @return number of points, at least two
   */
  int size() {
    return heat.length;
  }

  /**
   * Gets the transferred heat at a point.
   *
   * @param index point index, zero at the inlet
   * @return transferred heat [W]
   */
  double heatAt(int index) {
    return heat[index];
  }

  /**
   * Gets the last heat of the curve.
   *
   * @return largest transferred heat [W]
   */
  double heatSpan() {
    return heat[heat.length - 1];
  }

  /**
   * Interpolates the temperature. Values outside the curve get the temperature of the nearest end.
   *
   * @param transferredHeat transferred heat [W]
   * @return temperature [K]
   */
  double temperatureAt(double transferredHeat) {
    int found = Arrays.binarySearch(heat, transferredHeat);
    if (found >= 0) {
      return temperature[found];
    }
    int right = -found - 1;
    if (right == 0) {
      return temperature[0];
    }
    if (right == heat.length) {
      return temperature[heat.length - 1];
    }
    double fraction = (transferredHeat - heat[right - 1]) / (heat[right] - heat[right - 1]);
    return temperature[right - 1] + fraction * (temperature[right] - temperature[right - 1]);
  }

  /** Calculates the heat that brings one fluid from the inlet to a given temperature. */
  private static final class FlashSampler {
    /** Working fluid, flashed again for each point. */
    private final SystemInterface fluid;
    /** Flash operations on the working fluid. */
    private final ThermodynamicOperations operations;
    /** Enthalpy at the inlet [J/s]. */
    private final double inletEnthalpy;
    /** Sign of the enthalpy change. */
    private final double direction;

    /**
     * Creates the sampler.
     *
     * @param inlet calculated inlet fluid
     * @param direction 1.0 for heating, -1.0 for cooling
     */
    FlashSampler(SystemInterface inlet, double direction) {
      this.inletEnthalpy = inlet.getEnthalpy();
      this.fluid = inlet.clone();
      this.operations = new ThermodynamicOperations(fluid);
      this.direction = direction;
    }

    /**
     * Flashes the fluid at a temperature.
     *
     * @param temperature temperature [K]
     * @return heat transferred since the inlet [W]
     * @throws IllegalStateException if the flash fails
     */
    double heat(double temperature) {
      try {
        fluid.setTemperature(temperature);
        operations.TPflashForModel();
        fluid.init(2);
      } catch (RuntimeException ex) {
        throw new IllegalStateException("TP flash failed at " + temperature + " K", ex);
      }
      return direction * (fluid.getEnthalpy() - inletEnthalpy);
    }
  }

  /** Growing list of curve points. */
  private static final class PointList {
    /** Heat values [W]. */
    private double[] heat = new double[64];
    /** Temperature values [K]. */
    private double[] temperature = new double[64];
    /** Number of used values. */
    private int size;

    /**
     * Adds a point after the present ones. At constant pressure a stable state always takes up heat when it gets warmer
     * and gives off heat when it gets colder. A point that breaks this rule comes from a flash that found a wrong
     * state.
     *
     * @param pointHeat transferred heat [W]
     * @param pointTemperature temperature [K]
     * @throws IllegalStateException if the heat is not above the previous heat
     */
    void add(double pointHeat, double pointTemperature) {
      if (size > 0 && !(pointHeat > heat[size - 1])) {
        throw new IllegalStateException("The heat does not increase between " + temperature[size - 1] + " K and "
            + pointTemperature + " K, so a TP flash found a wrong state");
      }
      if (size == heat.length) {
        heat = Arrays.copyOf(heat, 2 * size);
        temperature = Arrays.copyOf(temperature, 2 * size);
      }
      heat[size] = pointHeat;
      temperature[size] = pointTemperature;
      size++;
    }

    /**
     * Gets the heat values.
     *
     * @return copy with the used length [W]
     */
    double[] heats() {
      return Arrays.copyOf(heat, size);
    }

    /**
     * Gets the temperature values.
     *
     * @return copy with the used length [K]
     */
    double[] temperatures() {
      return Arrays.copyOf(temperature, size);
    }
  }
}
