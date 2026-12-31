package neqsim.process.equipment.pipeline;

import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Transient (water/liquid hammer) unbalanced fluid-force calculator for a pipe segment or bend.
 *
 * <p>
 * NeqSim's {@link WaterHammerPipe} resolves the transient pressure and velocity field with the Method of
 * Characteristics but only exposes pressure envelopes. Mechanical and piping engineers additionally need the
 * <b>unbalanced reaction force</b> on a pipe segment, bend, or support during a fast transient (emergency valve
 * closure, pump trip, check-valve slam). This class converts a segment pressure/velocity time-history into that force
 * history, the peak unbalanced force, and a dynamic load factor (DLF) for support evaluation.
 * </p>
 *
 * <p>
 * <b>Force on a straight leg</b> between two bends, with inlet (1), outlet (2) and equal flow area {@code A}. The fluid
 * pushes the pipe with the thrust {@code p A + rho A v^2} at each end, in opposite directions:
 * </p>
 *
 * <pre>
 *   thrust(t) = (p2 - p1) A + rho A (v2^2 - v1^2)
 *   F(t)      = thrust(t) - thrust(0)
 * </pre>
 *
 * <p>
 * In steady flow the friction on the pipe wall, and the weight of the fluid in a sloping leg, balance the thrust, so
 * the net force is zero. This is why the thrust at the first time point is taken out. The inertia of the fluid is not a
 * separate term: Newton's law for the fluid in the leg is {@code rho A L dv/dt = -F(t)}, so the inertia is the same
 * force seen from the other side, and adding it would count the force twice. The angle of the bends does not matter for
 * the force along the leg. The force on one bend is given by {@link #bendForce(double, double)}.
 * </p>
 *
 * <p>
 * <b>Limits:</b> the first time point must be steady flow. The friction is held at its steady value, so the error is up
 * to the steady friction loss over the leg times the flow area. The pressures must resolve the wave front: with
 * {@link WaterHammerPipe}, use a time step of {@link WaterHammerPipe#getMaxStableTimeStep()}, because shorter steps
 * smear the front and can hide more than half of the force.
 * </p>
 *
 * <p>
 * <b>Standards basis:</b> Energy Institute <i>Guidelines for the avoidance of vibration-induced fatigue failure in
 * process pipework</i> (momentum force and DLF), ASME B31.3 (occasional transient loads), API STD 521 §5.20
 * (depressurization transients), and company flow-induced-vibration (FIV) control guidelines.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class TransientForceCalculator {
  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(TransientForceCalculator.class);

  /** Flow area of the segment [m2]. */
  private final double area;

  /** Bend turning angle [deg] for {@link #bendForce(double, double)}; 90 for a right-angle bend. */
  private double bendAngleDeg = 90.0;

  /** Fluid density [kg/m3]. */
  private double fluidDensity = 1000.0;

  /** Length of the straight leg [m]. */
  private double segmentLength = 1.0;

  /** Pipe node at the start of the leg, or -1 when the leg was not taken from a pipe. */
  private int inletNode = -1;

  /** Pipe node at the end of the leg, or -1 when the leg was not taken from a pipe. */
  private int outletNode = -1;

  /** Support natural period for the DLF estimate [s]; negative means unknown. */
  private double supportNaturalPeriod = -1.0;

  /** Load rise time for the DLF estimate [s]; negative means unknown. */
  private double riseTime = -1.0;

  /** Time grid of the most recent force history [s]. */
  private double[] timeSeries;

  /** Force history corresponding to {@link #timeSeries} [N]. */
  private double[] forceSeries;

  /** Force with the largest absolute value in the most recent history, with its sign [N]. */
  private double peakForce = 0.0;

  /** Time at which the peak unbalanced force occurs [s]. */
  private double timeOfPeak = 0.0;

  /**
   * Create a transient-force calculator from the pipe internal diameter.
   *
   * @param diameter pipe internal diameter [m]; must be positive
   * @param bendAngleDeg bend turning angle [deg] in the range [0, 180]
   * @param fluidDensity fluid density [kg/m3]; must be positive
   * @throws IllegalArgumentException if diameter or density is non-positive
   */
  public TransientForceCalculator(double diameter, double bendAngleDeg, double fluidDensity) {
    if (diameter <= 0.0) {
      throw new IllegalArgumentException("diameter must be positive");
    }
    if (fluidDensity <= 0.0) {
      throw new IllegalArgumentException("fluidDensity must be positive");
    }
    this.area = 0.25 * Math.PI * diameter * diameter;
    this.bendAngleDeg = bendAngleDeg;
    this.fluidDensity = fluidDensity;
  }

  /**
   * Create a calculator for a straight leg that is as long as the whole pipe. Use
   * {@link #fromWaterHammerPipe(WaterHammerPipe, double, double)} for a leg between two bends.
   *
   * @param pipe an initialised water hammer pipe (after {@code run()})
   * @return a calculator with the area, fluid density, length and end nodes of the pipe
   * @throws IllegalArgumentException if the pipe is null
   */
  public static TransientForceCalculator fromWaterHammerPipe(WaterHammerPipe pipe) {
    return fromWaterHammerPipe(pipe, 0.0, pipe == null ? 0.0 : pipe.getLength());
  }

  /**
   * Create a calculator for the straight leg between two bends of a pipe. The bends are moved to the nearest nodes.
   * Read the pressures and velocities for {@link #computeForceHistory} at {@link #getInletNode()} and
   * {@link #getOutletNode()} in the profiles of the pipe.
   *
   * @param pipe an initialised water hammer pipe (after {@code run()})
   * @param legStart distance from the pipe inlet to the first bend [m]
   * @param legEnd distance from the pipe inlet to the second bend [m]; larger than {@code legStart}
   * @return a calculator with the area and fluid density of the pipe, and the length and end nodes of the leg
   * @throws IllegalArgumentException if the pipe is null, or the leg is outside it or too short for the grid
   */
  public static TransientForceCalculator fromWaterHammerPipe(WaterHammerPipe pipe, double legStart, double legEnd) {
    if (pipe == null) {
      throw new IllegalArgumentException("pipe must not be null");
    }
    if (!(legStart >= 0.0 && legStart < legEnd && legEnd <= pipe.getLength())) {
      throw new IllegalArgumentException("The leg must be inside the pipe, 0 <= legStart < legEnd <= "
          + pipe.getLength() + " m, but it is " + legStart + " to " + legEnd + " m");
    }
    double cellLength = pipe.getLength() / (pipe.getNumberOfNodes() - 1);
    int firstNode = (int) Math.round(legStart / cellLength);
    int lastNode = (int) Math.round(legEnd / cellLength);
    if (firstNode == lastNode) {
      throw new IllegalArgumentException("The leg of " + (legEnd - legStart) + " m is shorter than the grid can show ("
          + cellLength + " m between nodes). Use more nodes.");
    }
    double density = 1000.0;
    if (pipe.getInletStream() != null && pipe.getInletStream().getThermoSystem() != null) {
      density = pipe.getInletStream().getThermoSystem().getDensity("kg/m3");
    }
    TransientForceCalculator calc = new TransientForceCalculator(pipe.getDiameter(), 90.0, density);
    calc.setSegmentLength((lastNode - firstNode) * cellLength);
    calc.inletNode = firstNode;
    calc.outletNode = lastNode;
    return calc;
  }

  /**
   * Set the bend turning angle used by {@link #bendForce(double, double)}. It does not change the force along a leg.
   *
   * @param bendAngleDeg bend angle [deg] in the range [0, 180]
   */
  public void setBendAngleDeg(double bendAngleDeg) {
    this.bendAngleDeg = bendAngleDeg;
  }

  /**
   * Set the length of the straight leg. It describes the leg and does not change the force, because the end pressures
   * already hold the effect of the fluid that slows down in the leg.
   *
   * @param segmentLength segment length [m]; must be positive
   * @throws IllegalArgumentException if segmentLength is non-positive
   */
  public void setSegmentLength(double segmentLength) {
    if (segmentLength <= 0.0) {
      throw new IllegalArgumentException("segmentLength must be positive");
    }
    this.segmentLength = segmentLength;
  }

  /**
   * Get the length of the straight leg.
   *
   * @return leg length [m]
   */
  public double getSegmentLength() {
    return segmentLength;
  }

  /**
   * Get the pipe node at the start of the leg, for reading the profiles of the {@link WaterHammerPipe}.
   *
   * @return node index from 0, or -1 when the calculator was not made from a pipe
   */
  public int getInletNode() {
    return inletNode;
  }

  /**
   * Get the pipe node at the end of the leg, for reading the profiles of the {@link WaterHammerPipe}.
   *
   * @return node index from 0, or -1 when the calculator was not made from a pipe
   */
  public int getOutletNode() {
    return outletNode;
  }

  /**
   * Set the support natural period used in the dynamic load factor estimate.
   *
   * @param supportNaturalPeriod support natural period [s]; positive value
   */
  public void setSupportNaturalPeriod(double supportNaturalPeriod) {
    this.supportNaturalPeriod = supportNaturalPeriod;
  }

  /**
   * Set the load rise time used in the dynamic load factor estimate.
   *
   * @param riseTime load rise time [s]; use 0 for an instantaneous (step) load
   */
  public void setRiseTime(double riseTime) {
    this.riseTime = riseTime;
  }

  /**
   * Axial pressure thrust on a capped end or straight segment for a given internal pressure.
   *
   * @param pressurePa internal gauge pressure acting on the area [Pa]
   * @return pressure thrust [N]
   */
  public double pressureThrust(double pressurePa) {
    return pressurePa * area;
  }

  /**
   * Resultant reaction force on a bend for a single (steady) state, combining pressure thrust and momentum, turning
   * through the configured bend angle.
   *
   * @param pressurePa internal gauge pressure [Pa]
   * @param velocity fluid velocity through the bend [m/s]
   * @return resultant bend reaction force magnitude [N]
   */
  public double bendForce(double pressurePa, double velocity) {
    double thetaRad = Math.toRadians(bendAngleDeg);
    double thrust = pressurePa * area + fluidDensity * area * velocity * velocity;
    return 2.0 * thrust * Math.sin(thetaRad / 2.0);
  }

  /**
   * Compute the force history along a straight leg from the pressures and velocities at its two ends. A positive force
   * pulls the pipe in the flow direction. The peak force and its time are stored and accessible via the getters.
   *
   * @param time strictly increasing time grid [s]; length n &ge; 2, starting in steady flow
   * @param inletPressurePa inlet pressure series [Pa]; length n
   * @param outletPressurePa outlet pressure series [Pa]; length n
   * @param inletVelocity inlet velocity series [m/s]; length n
   * @param outletVelocity outlet velocity series [m/s]; length n
   * @return the unbalanced force history [N], zero at the first time point
   * @throws IllegalArgumentException if the series do not match, hold a non-finite value, or time does not increase
   */
  public double[] computeForceHistory(double[] time, double[] inletPressurePa, double[] outletPressurePa,
      double[] inletVelocity, double[] outletVelocity) {
    validateSeries(time, inletPressurePa, outletPressurePa, inletVelocity, outletVelocity);

    int n = time.length;
    double[] force = new double[n];
    double steadyThrust = 0.0;
    double peak = 0.0;
    double peakTime = time[0];
    for (int i = 0; i < n; i++) {
      double pressureThrust = (outletPressurePa[i] - inletPressurePa[i]) * area;
      double momentumThrust = fluidDensity * area
          * (outletVelocity[i] * outletVelocity[i] - inletVelocity[i] * inletVelocity[i]);
      double thrust = pressureThrust + momentumThrust;
      if (i == 0) {
        // Wall friction and fluid weight balance this part, so the supports do not see it.
        steadyThrust = thrust;
      }
      force[i] = thrust - steadyThrust;
      if (Math.abs(force[i]) > Math.abs(peak)) {
        peak = force[i];
        peakTime = time[i];
      }
    }

    this.timeSeries = time.clone();
    this.forceSeries = force;
    this.peakForce = peak;
    this.timeOfPeak = peakTime;
    logger.debug("Peak unbalanced force {} N at t={} s", peakForce, timeOfPeak);
    return force.clone();
  }

  /**
   * Check that the time grid and the end series can be used together.
   *
   * @param time time grid [s]
   * @param series pressure and velocity series that must have the length of the time grid
   * @throws IllegalArgumentException if the series do not match, hold a non-finite value, or time does not increase
   */
  private static void validateSeries(double[] time, double[]... series) {
    if (time == null) {
      throw new IllegalArgumentException("input arrays must not be null");
    }
    if (time.length < 2) {
      throw new IllegalArgumentException("time series must contain at least 2 points");
    }
    requireFinite(time);
    for (int i = 1; i < time.length; i++) {
      if (time[i] <= time[i - 1]) {
        throw new IllegalArgumentException("time must increase, but point " + i + " is not later than the one before");
      }
    }
    for (double[] values : series) {
      if (values == null) {
        throw new IllegalArgumentException("input arrays must not be null");
      }
      if (values.length != time.length) {
        throw new IllegalArgumentException("all input arrays must have the same length");
      }
      requireFinite(values);
    }
  }

  /**
   * Reject a series with a value that is not finite, since it would hide the peak force.
   *
   * @param values series to check
   * @throws IllegalArgumentException if a value is NaN or infinite
   */
  private static void requireFinite(double[] values) {
    for (int i = 0; i < values.length; i++) {
      if (Double.isNaN(values[i]) || Double.isInfinite(values[i])) {
        throw new IllegalArgumentException(
            "input arrays must hold finite numbers, but point " + i + " is " + values[i]);
      }
    }
  }

  /**
   * Dynamic load factor for an undamped single-degree-of-freedom support subject to a ramp-rise load held constant,
   * using the closed-form maximum response. The result approaches 2.0 for an instantaneous (step) load and 1.0 for a
   * slow load relative to the support natural period.
   *
   * @return dynamic load factor in the range [1, 2]
   * @throws IllegalStateException if the support natural period or rise time has not been set
   */
  public double getDynamicLoadFactor() {
    if (supportNaturalPeriod <= 0.0 || riseTime < 0.0) {
      throw new IllegalStateException("set supportNaturalPeriod (>0) and riseTime (>=0) before requesting the DLF");
    }
    if (riseTime == 0.0) {
      return 2.0;
    }
    double omega = 2.0 * Math.PI / supportNaturalPeriod;
    double dlf = 1.0 + (2.0 / (omega * riseTime)) * Math.abs(Math.sin(omega * riseTime / 2.0));
    return Math.min(2.0, dlf);
  }

  /**
   * Get the unbalanced force with the largest absolute value in the most recent history. The sign is kept: positive
   * pulls the pipe in the flow direction.
   *
   * @param unit force unit, one of "N", "kN", or "lbf"
   * @return peak unbalanced force in the requested unit
   */
  public double getPeakUnbalancedForce(String unit) {
    return peakForce * forceConversionFactor(unit);
  }

  /**
   * Get the design force: peak unbalanced force multiplied by the dynamic load factor.
   *
   * @param unit force unit, one of "N", "kN", or "lbf"
   * @return design force in the requested unit
   * @throws IllegalStateException if the DLF inputs have not been set
   */
  public double getDesignForce(String unit) {
    return getPeakUnbalancedForce(unit) * getDynamicLoadFactor();
  }

  /**
   * Get the time at which the peak unbalanced force occurs.
   *
   * @return time of peak force [s]
   */
  public double getTimeOfPeakForce() {
    return timeOfPeak;
  }

  /**
   * Get a defensive copy of the most recent force history.
   *
   * @return force history [N], or an empty array if none has been computed
   */
  public double[] getSegmentForceSeries() {
    return forceSeries == null ? new double[0] : forceSeries.clone();
  }

  /**
   * Get a defensive copy of the time grid of the most recent force history.
   *
   * @return time grid [s], or an empty array if none has been computed
   */
  public double[] getTimeSeries() {
    return timeSeries == null ? new double[0] : timeSeries.clone();
  }

  /**
   * Get the segment flow area.
   *
   * @return flow area [m2]
   */
  public double getArea() {
    return area;
  }

  /**
   * Conversion factor from Newtons to a requested force unit.
   *
   * @param unit force unit, one of "N", "kN", or "lbf" (case-insensitive); null defaults to N
   * @return multiplicative conversion factor from N to the requested unit
   */
  private double forceConversionFactor(String unit) {
    if (unit == null) {
      return 1.0;
    }
    switch (unit.toLowerCase(Locale.ROOT)) {
    case "kn":
      return 1.0e-3;
    case "lbf":
      return 1.0 / 4.4482216152605;
    case "n":
    default:
      return 1.0;
    }
  }
}
