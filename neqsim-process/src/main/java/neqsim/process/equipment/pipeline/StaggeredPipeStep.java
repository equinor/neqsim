package neqsim.process.equipment.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator;
import neqsim.process.equipment.pipeline.twophasepipe.closure.WallFriction;

/**
 * Staggered isothermal finite-volume step for {@link TwoFluidPipe}. The pipe sections own cell state. Only face
 * velocities and the smooth transition between flow regimes need history. All other arrays are reusable work space.
 * There is no independent mesh, fluid model, clock or outlet stream.
 *
 * <p>
 * Adapted from the face elimination in NeqSim PR 6320. Solve the two momentum equations at each face for velocity as an
 * affine function of the pressure jump. Sum the phase balances divided by density to obtain one tridiagonal pressure
 * system. Reuse the signed flux on both sides of each face. After transport, recover the pressure from the masses so a
 * linearization error cannot accumulate as a volume defect. Oil and water share a velocity but retain separate
 * conservative masses.
 * </p>
 *
 * <p>
 * Stratified geometry and shear follow Taitel and Dukler (1976), doi:10.1002/aic.690220105. The slug drag uses the
 * long-bubble speed of Bendiksen (1984), doi:10.1016/0301-9322(84)90057-0. The blend widths, relaxation and
 * regularization below are numerical choices inherited from PR 6320, not fitted flow-map boundaries. The outlet is a
 * gas space at prescribed pressure, or a choke valve between the pipe and such a space.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class StaggeredPipeStep implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(StaggeredPipeStep.class);
  private static final double G = 9.80665;
  /** Largest number of values in the load history, which is 400 MB. */
  private static final long MAXIMUM_LOAD_VALUES = 50_000_000L;
  /** Values stored for each cell and time step in the load history: four of the cell and three of a face. */
  private static final int LOAD_VALUES_PER_CELL = 7;
  /** Keeps a sample that misses the requested interval by a rounding error. */
  private static final double LOAD_INTERVAL_TOLERANCE = 1.0e-9;
  /** Volume fraction below which a phase is treated as absent from a cell. */
  private static final double ABSENT_FRACTION = 1.0e-6;
  /** Volume fraction floor that keeps the momentum equation of a vanishing phase regular. */
  private static final double FRACTION_FLOOR = 1.0e-7;
  /** Liquid fraction range used for the stratified geometry, which is singular for an empty or full pipe. */
  private static final double GEOMETRY_FRACTION_FLOOR = 1.0e-4;
  /** Smallest speed used when a quadratic friction law is linearised, in m/s. */
  private static final double VELOCITY_FLOOR = 1.0e-3;
  /** Lowest pressure accepted in a cell, in Pa. */
  private static final double MINIMUM_PRESSURE_PA = 1000.0;
  /** Largest outflow Courant number accepted for a step. */
  private static final double MAXIMUM_COURANT = 0.9;
  /** Largest number of donor-direction iterations of the pressure equation in one step. */
  private static final int MAXIMUM_DONOR_ITERATIONS = 4;
  /** First distance from the downstream pressure in the search for the pressure before a choke, as a fraction. */
  private static final double CHOKE_SEARCH_START = 1.0e-3;
  /** Number of times the distance is doubled before the search is given up. */
  private static final int CHOKE_SEARCH_DOUBLINGS = 40;
  /** Accuracy of the pressure before a choke, relative to the downstream pressure. */
  private static final double CHOKE_PRESSURE_TOLERANCE = 1.0e-10;
  /** Largest number of iterations for the pressure before a choke. */
  private static final int CHOKE_ITERATIONS = 200;
  /** Accepted change of the pressure drop over the inlet choke between two iterations, over its inlet pressure. */
  private static final double INLET_CHOKE_TOLERANCE = 1.0e-9;
  /** Most iterations for the inlet choke. Newton steps need two or three, and bisection needs about 30. */
  private static final int INLET_CHOKE_ITERATIONS = 60;
  /** Largest growth of the time step from one step to the next. */
  private static final double STEP_GROWTH = 1.2;
  /** Reference speed that sets the default largest time step from the shortest cell, in m/s. */
  private static final double DEFAULT_STEP_REFERENCE_SPEED = 10.0;
  /** Attempts allowed for each step of the largest duration before a call is stopped as too slow. */
  private static final double ATTEMPTS_PER_LARGEST_STEP = 20.0;
  /** Upper bound of the default attempt limit, which also bounds the memory of the accepted-step history. */
  private static final int MAXIMUM_DEFAULT_ATTEMPTS = 10_000_000;
  /** Relative change of a feed rate or the outlet pressure above which a boundary counts as changed. */
  private static final double BOUNDARY_CHANGE_TOLERANCE = 1.0e-6;
  /** Time scale in seconds used to blend the regime indicators. */
  private static final double RELAXATION_TIME = 0.5;
  /** Inclination from horizontal below which stratified flow is fully allowed, in rad. */
  private static final double STRATIFIED_ANGLE_LOW = Math.toRadians(10.0);
  /** Inclination from horizontal above which stratified flow is excluded, in rad. */
  private static final double STRATIFIED_ANGLE_HIGH = Math.toRadians(30.0);
  /** Liquid holdup at which a stratified layer starts to be treated as a liquid-filled pipe. */
  private static final double FULL_PIPE_HOLDUP_LOW = 0.985;
  /** Liquid holdup at which a stratified layer is fully treated as a liquid-filled pipe. */
  private static final double FULL_PIPE_HOLDUP_HIGH = 0.999;
  /** Void fraction at which slug flow starts to give way to annular flow in a steep pipe. */
  private static final double ANNULAR_VOID_LOW = 0.75;
  /** Void fraction at which a steep pipe is fully annular. */
  private static final double ANNULAR_VOID_HIGH = 0.92;
  /** Smallest sine of inclination used in the drift-flux drag, which keeps it finite in a horizontal pipe. */
  private static final double MINIMUM_DRIFT_SINE = 0.05;
  /** Sine of the inclination above which the horizontal bubble drift points fully up-slope (one degree). */
  private static final double DRIFT_DIRECTION_SINE = 0.0175;
  /** Mixture velocity that sets the direction of the horizontal bubble drift in a level pipe, in m/s. */
  private static final double DRIFT_DIRECTION_SPEED = 0.1;
  /** Vertical Taylor-bubble drift coefficient of Bendiksen (1984). */
  private static final double VERTICAL_DRIFT_COEFFICIENT = 0.35;
  /** Horizontal Taylor-bubble drift coefficient of Bendiksen (1984). */
  private static final double HORIZONTAL_DRIFT_COEFFICIENT = 0.54;
  /** Interfacial Fanning friction factor of a wavy stratified interface (Shoham and Taitel, 1984). */
  private static final double WAVY_INTERFACIAL_FRICTION = 0.0142;

  private final GeometryCalculator geometry = new GeometryCalculator();
  private final WallFriction friction = new WallFriction();
  private final double[] state = new double[7];
  private final double[] nextWeight;
  private final double extraVolume;
  private final double[] liquidModulus;
  private final double[] gasSlopeDensity;
  private final double[] newPressure;
  private boolean initialized;
  private double nextStep = 0.001;
  private double lastInletGasRate;
  private double inletGasRate;
  private double inletOilRate;
  private double inletWaterRate;
  private double outletPressure;
  /** Choke at the outlet in this step, or null when the pipe ends in a gas space with known pressure. */
  private OutletChoke outletChoke;
  /** Pressure before the choke after the last accepted step in Pa, or NaN before the first step with a choke. */
  private double lastChokeInletPressure = Double.NaN;
  /** Integral of the outlet face pressure over the present interval in Pa s, and the time it covers in s. */
  private double outletPressureIntegral;
  private double outletPressureDuration;
  /** Coefficient of the outlet face pressure in the volume balance of the last cell in 1/Pa. */
  private double outletCoefficient;
  /** Choke at the inlet in this step, or null when the feed rate is given. */
  private InletChoke inletChoke;
  /** Pressure drop over the inlet choke in the last solution in Pa, where the next search starts. */
  private double inletChokeDrop = Double.NaN;
  /** Decrease of the feed rate with the pressure of the first cell in kg/s per Pa, zero for a given feed rate. */
  private double feedResponse;
  /** Feed mass of the accepted steps in the present interval in kg. */
  private double intervalFeedMass;
  private final double maximumTimeStep;
  private final int n;
  private final double diameter;
  private final double area;
  private final double roughness;
  private final double[] dx;
  private final double[] sine;
  private final double[] cosine;

  // Cell averages copied from the current sections, plus the staggered velocities.
  private final double[] gasMass;
  private final double[] oilMass;
  private final double[] waterMass;
  private final double[] pressure;
  private final double[] gasVelocity;
  private final double[] liquidVelocity;

  // cell properties of the current state
  private final double[] gasDensity;
  private final double[] oilDensity;
  private final double[] waterDensity;
  private final double[] liquidDensity;
  private final double[] liquidViscosity;
  private final double[] gasViscosity;
  private final double[] liquidHoldup;
  private final double[] voidFraction;
  private final double[] compressibility;
  private final double[] liquidHeight;
  private final double[] halfAngle;
  private final double[] stratifiedWeight;
  private final double[] annularWeight;

  // face coefficients: velocity = offset - slope * (pressure right - pressure left)
  private final double[] gasOffset;
  private final double[] gasSlope;
  private final double[] liquidOffset;
  private final double[] liquidSlope;

  // scratch arrays of one step
  private final double[] newGasVelocity;
  private final double[] newLiquidVelocity;
  private final double[] pressureChange;
  private final double[] lower;
  private final double[] diagonal;
  private final double[] upper;
  private final double[] rightHandSide;
  private final double[] gasFlux;
  private final double[] oilFlux;
  private final double[] waterFlux;
  // mass per volume carried through each face by a forward (toward the outlet) and a backward flow
  private final double[] gasForward;
  private final double[] gasBackward;
  private final double[] oilForward;
  private final double[] oilBackward;
  private final double[] waterForward;
  private final double[] waterBackward;
  private final double[] newGasMass;
  private final double[] newOilMass;
  private final double[] newWaterMass;

  // The most recent outer interval, or all intervals since the history started when the pipe accumulates them.
  private int samples;
  /** Time already covered by the history when the current outer interval started, in s. */
  private double historyOffset;
  /** Feed rates in kg/s, pressure after the pipe in Pa and choke conductance in m4 at the start of the history. */
  private double[] historyBoundaries;
  /** Time in the history of the first boundary change in s, or NaN while the boundaries are fixed. */
  private double boundaryChangeTime = Double.NaN;
  private double[] times = new double[32];
  private double[] inletPressures = new double[32];
  private double[] liquidRates = new double[32];

  // Momentum of gas and liquid per pipe length in kg/s, and its rate of change in N/m, at the last accepted step.
  private final double[] cellMomentum;
  private final double[] momentumRate;
  private final TwoFluidPipeLoads.Geometry loadGeometry;
  private double lastStep;
  /** Stored loads. Like the samples above, they cover the last interval or all intervals since the history started. */
  private final List<TwoFluidPipeLoads> loadHistory = new ArrayList<>();
  private boolean loadHistoryComplete = true;

  /**
   * Start the history of a new external interval, or continue the existing history.
   *
   * <p>
   * A continued history places the new samples after the last accepted one, so several short calls give the same time
   * axis as one long call. Cycle statistics compare the outlet with one liquid feed rate. The boundaries are therefore
   * compared with those at the start of the history, and not with the previous call, so a slow ramp is found too.
   * </p>
   *
   * @param accumulate true to append to the existing history
   * @param feed gas, oil and water rates in kg/s
   * @param separatorPressure pressure after the pipe, and after its choke if there is one, in Pa
   * @param chokeConductance conductance of the outlet choke in m4, zero without a choke
   */
  void beginInterval(boolean accumulate, double[] feed, double separatorPressure, double chokeConductance) {
    outletPressureIntegral = 0.0;
    outletPressureDuration = 0.0;
    intervalFeedMass = 0.0;
    if (!accumulate) {
      clearHistory();
    }
    if (samples == 0) {
      historyBoundaries = new double[] {feed[0], feed[1], feed[2], separatorPressure, chokeConductance};
      return;
    }
    historyOffset = times[samples - 1];
    double totalFeed = historyBoundaries[0] + historyBoundaries[1] + historyBoundaries[2];
    boolean changed = Math.abs(separatorPressure - historyBoundaries[3]) > BOUNDARY_CHANGE_TOLERANCE
        * historyBoundaries[3]
        || Math.abs(chokeConductance - historyBoundaries[4]) > BOUNDARY_CHANGE_TOLERANCE * historyBoundaries[4];
    for (int phase = 0; phase < feed.length; phase++) {
      changed |= Math.abs(feed[phase] - historyBoundaries[phase]) > BOUNDARY_CHANGE_TOLERANCE * totalFeed;
    }
    if (changed && Double.isNaN(boundaryChangeTime)) {
      boundaryChangeTime = historyOffset;
    }
  }

  /** Discard all samples, so that the next accepted step starts a history at time zero. */
  void clearHistory() {
    samples = 0;
    historyOffset = 0.0;
    boundaryChangeTime = Double.NaN;
    clearLoadHistory();
  }

  /** Discard the stored loads only. */
  void clearLoadHistory() {
    loadHistory.clear();
    loadHistoryComplete = true;
  }

  /**
   * Collect the loads on the pipe at the last accepted step. Call this before the next attempt, which overwrites the
   * face values.
   *
   * @param time simulation time at the end of the step in s
   * @return loads of all cells and faces
   */
  TwoFluidPipeLoads loads(double time) {
    double[] mass = new double[n];
    double[] gasMomentum = new double[n];
    double[] liquidMomentum = new double[n];
    for (int i = 0; i < n; i++) {
      mass[i] = (newGasMass[i] + newOilMass[i] + newWaterMass[i]) * area;
      gasMomentum[i] = gasCellMomentum(newGasMass[i], i);
      liquidMomentum[i] = liquidCellMomentum(newOilMass[i] + newWaterMass[i], i);
    }
    double[] gasThrust = new double[n + 1];
    double[] liquidThrust = new double[n + 1];
    // The gas rate at the pipe inlet differs from the feed while the connected gas space fills or empties.
    gasThrust[0] = lastInletGasRate * gasVelocity[0];
    liquidThrust[0] = (inletOilRate + inletWaterRate) * liquidVelocity[0];
    for (int j = 1; j <= n; j++) {
      gasThrust[j] = gasFlux[j] * area * gasVelocity[j];
      liquidThrust[j] = (oilFlux[j] + waterFlux[j]) * area * liquidVelocity[j];
    }
    return new TwoFluidPipeLoads(loadGeometry, time, lastStep,
        new double[][] {mass, gasMomentum, liquidMomentum, momentumRate.clone()},
        new double[][] {gasThrust, liquidThrust, facePressures()});
  }

  /**
   * Calculate the pressure at the faces from the cell pressures of the last accepted step.
   *
   * <p>
   * The hydrostatic head from the cell centre to the face is added with the density and slope of each cell. What then
   * remains between the two sides is friction and acceleration, and is divided by distance. A plain interpolation would
   * give a wrong pressure at a bend, where the head changes on one side only. The inlet value continues the gradient of
   * the first cell, and the outlet value is the boundary condition.
   * </p>
   *
   * @return absolute pressure at each face in Pa
   */
  private double[] facePressures() {
    double[] result = new double[n + 1];
    for (int j = 1; j < n; j++) {
      int left = j - 1;
      double fromLeft = newPressure[left] - halfCellHead(left);
      double fromRight = newPressure[j] + halfCellHead(j);
      result[j] = (fromLeft * dx[j] + fromRight * dx[left]) / (dx[left] + dx[j]);
    }
    result[n] = outletPressure;
    result[0] = 2.0 * newPressure[0] - result[1];
    return result;
  }

  /**
   * Calculate the hydrostatic head over half of a cell.
   *
   * @param i cell index
   * @return pressure difference in Pa, positive when the cell rises towards the outlet
   */
  private double halfCellHead(int i) {
    return 0.5 * dx[i] * sine[i] * G * (newGasMass[i] + newOilMass[i] + newWaterMass[i]);
  }

  /**
   * Calculate the gas momentum of a cell with the mean velocity of its faces.
   *
   * @param mass gas mass per pipe volume in kg/m3
   * @param i cell index
   * @return momentum per pipe length in kg/s
   */
  private double gasCellMomentum(double mass, int i) {
    return mass * area * 0.5 * (gasVelocity[i] + gasVelocity[i + 1]);
  }

  /**
   * Calculate the liquid momentum of a cell with the mean velocity of its faces.
   *
   * @param mass oil and water mass per pipe volume in kg/m3
   * @param i cell index
   * @return momentum per pipe length in kg/s
   */
  private double liquidCellMomentum(double mass, int i) {
    return mass * area * 0.5 * (liquidVelocity[i] + liquidVelocity[i + 1]);
  }

  /**
   * Store the loads of the last accepted step, unless the previous sample is too recent or the history is full.
   *
   * @param time simulation time at the end of the step in s
   * @param minimumInterval shortest time between two samples in s, zero for all steps
   */
  void storeLoads(double time, double minimumInterval) {
    if (!loadHistoryComplete) {
      return;
    }
    int stored = loadHistory.size();
    if (stored > 0
        && time - loadHistory.get(stored - 1).getTimeSeconds() < minimumInterval * (1.0 - LOAD_INTERVAL_TOLERANCE)) {
      return;
    }
    if ((stored + 1L) * LOAD_VALUES_PER_CELL * n > MAXIMUM_LOAD_VALUES) {
      loadHistoryComplete = false;
      logger.warn("The flow load history is full after {} samples and stops at {} s. Use a longer sampling interval or "
          + "shorter calls.", stored, loadHistory.get(stored - 1).getTimeSeconds());
      return;
    }
    loadHistory.add(loads(time));
  }

  /**
   * Get the stored loads.
   *
   * @return copy of the history
   */
  TwoFluidPipeLoadHistory getLoadHistory() {
    return new TwoFluidPipeLoadHistory(loadHistory, loadHistoryComplete);
  }

  /**
   * Default limit on attempted steps for one call. The limit stops a calculation that only crawls forward. It must not
   * stop a long calculation with normal steps, so it follows the number of steps of the largest duration in the
   * interval. The factor of 20 leaves room for the short steps during a liquid blowout and for rejected trials.
   *
   * @param interval requested duration in s
   * @param minimum limit for short intervals
   * @return number of attempts
   */
  int defaultAttemptLimit(double interval, int minimum) {
    double scaled = Math.ceil(ATTEMPTS_PER_LARGEST_STEP * interval / maximumTimeStep);
    return (int) Math.max(minimum, Math.min(MAXIMUM_DEFAULT_ATTEMPTS, scaled));
  }

  /**
   * Record only accepted values, including the actual transported liquid flux rather than an estimate from cell-centred
   * velocities.
   *
   * @param elapsed accepted time since the start of the outer interval in seconds
   */
  void observe(double elapsed) {
    if (samples == times.length) {
      times = Arrays.copyOf(times, 2 * samples);
      inletPressures = Arrays.copyOf(inletPressures, 2 * samples);
      liquidRates = Arrays.copyOf(liquidRates, 2 * samples);
    }
    times[samples] = historyOffset + elapsed;
    inletPressures[samples] = newPressure[0];
    liquidRates[samples] = (oilFlux[n] + waterFlux[n]) * area;
    samples++;
  }

  /**
   * Estimate pressure cycles and the liquid surge above the incoming liquid mass rate. Interpolate pressure onto a
   * uniform time grid so short CFL steps during blowout do not receive more weight than equally long periods of
   * filling. Use the actual substep durations for liquid mass integration.
   *
   * @param warmUpSeconds initial time to discard in seconds
   * @return cycle statistics and liquid extremes
   * @throws IllegalStateException if the history is empty or covers a change of feed rate or outlet pressure
   * @throws IllegalArgumentException if the warm-up is invalid or leaves fewer than three samples
   */
  TwoFluidPipe.SluggingCycleReport analyze(double warmUpSeconds) {
    int start = firstSampleAfter(warmUpSeconds);
    int count = samples - start;
    double[] seconds = new double[count];
    double[] signal = new double[count];
    int right = start + 1;
    double minimum = Double.POSITIVE_INFINITY;
    double maximum = 0.0;
    double surge = 0.0;
    double peak = 0.0;
    double liquidFeed = inletOilRate + inletWaterRate;
    boolean filling = false;
    int blowouts = 0;
    for (int i = 0; i < count; i++) {
      double time = times[start] + (times[samples - 1] - times[start]) * ((double) i / (count - 1));
      while (right < samples - 1 && times[right] < time) {
        right++;
      }
      double fraction = (time - times[right - 1]) / (times[right] - times[right - 1]);
      seconds[i] = time;
      signal[i] = inletPressures[right - 1] + fraction * (inletPressures[right] - inletPressures[right - 1]);
      int k = start + i;
      double rate = liquidRates[k];
      minimum = Math.min(minimum, rate);
      maximum = Math.max(maximum, rate);
      // Same feed-relative hysteresis as SevereSluggingExperimentalBenchmarkTest. The
      // pressure period is measured separately so outlet chatter cannot set the period.
      if (liquidFeed > 0.0 && rate <= 0.75 * liquidFeed) {
        filling = true;
      } else if (filling && rate >= 1.25 * liquidFeed) {
        blowouts++;
        filling = false;
      }
      double duration = times[k] - (i == 0 ? warmUpSeconds : times[k - 1]);
      // A receiver draining at mean feed cannot accumulate a negative inventory.
      surge = Math.max(0.0, surge + (rate - inletOilRate - inletWaterRate) * duration);
      peak = Math.max(peak, surge);
    }
    return new TwoFluidPipe.SluggingCycleReport(TwoFluidBenchmarkMetrics.analyzeLimitCycle(seconds, signal, 0.0),
        minimum, maximum, peak, blowouts);
  }

  /**
   * Check that the history describes one operating point and find where the warm-up ends.
   *
   * @param warmUpSeconds initial time to discard in seconds
   * @return index of the first accepted sample at or after the end of the warm-up
   * @throws IllegalStateException if the history is empty or covers a change of feed rate or outlet pressure
   * @throws IllegalArgumentException if the warm-up is invalid or leaves fewer than three samples
   */
  private int firstSampleAfter(double warmUpSeconds) {
    if (samples == 0) {
      throw new IllegalStateException("The severe-slugging history is empty; run a transient interval first");
    }
    if (!Double.isNaN(boundaryChangeTime)) {
      throw new IllegalStateException("The feed rate or outlet pressure changed " + boundaryChangeTime
          + " s after the start of the accumulated severe-slugging history. Cycle statistics need fixed boundaries; "
          + "call clearSevereSluggingHistory() after a boundary change");
    }
    if (!Double.isFinite(warmUpSeconds) || warmUpSeconds < 0.0 || samples < 3 || warmUpSeconds > times[samples - 3]) {
      throw new IllegalArgumentException("Provide a nonnegative warm-up leaving at least three accepted samples");
    }
    int start = 0;
    while (times[start] < warmUpSeconds) {
      start++;
    }
    return start;
  }

  /**
   * Find the highest average liquid rate through the outlet over any period of a given length.
   *
   * <p>
   * The outlet rate is constant within an accepted step, so the mass M(t) that has left the pipe is a line between the
   * step ends. The mass M(t + w) - M(t) of a window w is then also piecewise linear in t, and its maximum lies where
   * the window starts or ends at a step end. Only those windows are checked. The windows move forward in time, so two
   * pointers find all masses in one pass over the history, and the result is exact for steps of unequal length.
   * </p>
   *
   * @param warmUpSeconds initial time to discard in seconds
   * @param windowSeconds averaging time in seconds
   * @return highest window average in kg/s, negative if liquid flows back in every window
   * @throws IllegalStateException if the history is empty or covers a change of feed rate or outlet pressure
   * @throws IllegalArgumentException if the warm-up is invalid, or if the window is not positive or is longer than the
   * history after the warm-up
   */
  double peakLiquidRate(double warmUpSeconds, double windowSeconds) {
    int start = firstSampleAfter(warmUpSeconds);
    double available = times[samples - 1] - warmUpSeconds;
    if (!(windowSeconds > 0.0) || windowSeconds > available) {
      throw new IllegalArgumentException("The averaging window must be positive and at most the " + available
          + " s of history after the warm-up, but was " + windowSeconds + " s");
    }
    // Node 0 is the end of the warm-up, and node i is the end of accepted step start + i - 1.
    int nodes = samples - start + 1;
    double[] nodeTimes = new double[nodes];
    double[] mass = new double[nodes];
    nodeTimes[0] = warmUpSeconds;
    for (int i = 1; i < nodes; i++) {
      nodeTimes[i] = times[start + i - 1];
      mass[i] = mass[i - 1] + liquidRates[start + i - 1] * (nodeTimes[i] - nodeTimes[i - 1]);
    }
    double largest = Double.NEGATIVE_INFINITY;
    int windowEnd = 1;
    int windowStart = 1;
    for (int i = 0; i < nodes; i++) {
      double end = nodeTimes[i] + windowSeconds;
      if (end <= nodeTimes[nodes - 1]) {
        while (nodeTimes[windowEnd] < end) {
          windowEnd++;
        }
        largest = Math.max(largest, massAt(end, windowEnd, nodeTimes, mass) - mass[i]);
      }
      double begin = nodeTimes[i] - windowSeconds;
      if (begin >= warmUpSeconds) {
        while (nodeTimes[windowStart] < begin) {
          windowStart++;
        }
        largest = Math.max(largest, mass[i] - massAt(begin, windowStart, nodeTimes, mass));
      }
    }
    // Rounding can leave a window of exactly the whole history without a candidate. Its average is known.
    return (largest == Double.NEGATIVE_INFINITY ? mass[nodes - 1] : largest) / windowSeconds;
  }

  /**
   * Interpolate the accumulated outlet liquid mass within one accepted step.
   *
   * @param time time in s, between node right - 1 and node right
   * @param right index of the node that ends the step
   * @param nodeTimes step ends in s
   * @param mass accumulated liquid at the step ends in kg
   * @return accumulated liquid in kg
   */
  private static double massAt(double time, int right, double[] nodeTimes, double[] mass) {
    double length = nodeTimes[right] - nodeTimes[right - 1];
    double fraction = length > 0.0 ? (time - nodeTimes[right - 1]) / length : 1.0;
    return mass[right - 1] + fraction * (mass[right] - mass[right - 1]);
  }

  /**
   * Allocate one workspace at steady initialization. A directly connected gas space shares the inlet cell pressure, so
   * its storage relative to the first cell volume is dimensionless.
   *
   * @param cells accepted pipe sections
   * @param gasVolume additional gas space in m3
   */
  StaggeredPipeStep(TwoFluidSection[] cells, double gasVolume) {
    n = cells.length;
    diameter = cells[0].getDiameter();
    area = cells[0].getArea();
    roughness = cells[0].getRoughness();
    dx = new double[n];
    sine = new double[n];
    cosine = new double[n];
    gasSlopeDensity = new double[n];
    liquidModulus = new double[n];
    newPressure = new double[n];
    nextWeight = new double[n];
    // Resolve the fastest explicit closure even on a coarse mesh.
    double stepLimit = RELAXATION_TIME / 10.0;
    for (int i = 0; i < n; i++) {
      TwoFluidSection cell = cells[i];
      if (cell.getArea() != area || !(cell.getLength() > 0.0)) {
        throw new IllegalStateException("Staggered transport requires positive lengths and constant bore");
      }
      dx[i] = cell.getLength();
      sine[i] = Math.sin(cell.getInclination());
      cosine[i] = Math.cos(cell.getInclination());
      gasSlopeDensity[i] = cell.getGasDensity() / cell.getPressure();
      double sound = cell.getLiquidSoundSpeed();
      liquidModulus[i] = cell.getLiquidDensity() * sound * sound;
      if (!(gasSlopeDensity[i] > 0.0 && liquidModulus[i] > cell.getPressure() && cell.getLiquidViscosity() > 0.0
          && cell.getGasViscosity() > 0.0)) {
        throw new IllegalStateException("Invalid frozen phase properties in section " + i);
      }
      stepLimit = Math.min(stepLimit, dx[i] / DEFAULT_STEP_REFERENCE_SPEED);
    }
    maximumTimeStep = stepLimit;
    loadGeometry = new TwoFluidPipeLoads.Geometry(area, dx, sine, cosine);
    cellMomentum = new double[n];
    momentumRate = new double[n];
    extraVolume = gasVolume / (area * dx[0]);
    gasMass = new double[n];
    oilMass = new double[n];
    waterMass = new double[n];
    pressure = new double[n];
    gasVelocity = new double[n + 1];
    liquidVelocity = new double[n + 1];
    gasDensity = new double[n];
    oilDensity = new double[n];
    waterDensity = new double[n];
    liquidDensity = new double[n];
    liquidViscosity = new double[n];
    gasViscosity = new double[n];
    liquidHoldup = new double[n];
    voidFraction = new double[n];
    compressibility = new double[n];
    liquidHeight = new double[n];
    halfAngle = new double[n];
    stratifiedWeight = new double[n];
    annularWeight = new double[n];
    gasOffset = new double[n + 1];
    gasSlope = new double[n + 1];
    liquidOffset = new double[n + 1];
    liquidSlope = new double[n + 1];
    newGasVelocity = new double[n + 1];
    newLiquidVelocity = new double[n + 1];
    pressureChange = new double[n];
    lower = new double[n];
    diagonal = new double[n];
    upper = new double[n];
    rightHandSide = new double[n];
    gasFlux = new double[n + 1];
    oilFlux = new double[n + 1];
    waterFlux = new double[n + 1];
    gasForward = new double[n + 1];
    gasBackward = new double[n + 1];
    oilForward = new double[n + 1];
    oilBackward = new double[n + 1];
    waterForward = new double[n + 1];
    waterBackward = new double[n + 1];
    newGasMass = new double[n];
    newOilMass = new double[n];
    newWaterMass = new double[n];
  }

  /**
   * Choose the convective step from both phase speeds, including countercurrent flow.
   *
   * @param courantNumber requested CFL number
   * @return maximum step in seconds
   */
  double stableStep(double courantNumber) {
    double limit = Math.min(maximumTimeStep, nextStep);
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      int right = Math.min(j, n - 1);
      double length = Math.min(dx[left], dx[right]);
      double speed = 0.0;
      if (Math.max(voidFraction[left], voidFraction[right]) > 1.0e-4) {
        speed = Math.abs(gasVelocity[j]);
      }
      if (Math.max(liquidHoldup[left], liquidHoldup[right]) > 1.0e-4) {
        speed = Math.max(speed, Math.abs(liquidVelocity[j]));
      }
      if (speed > 0.0) {
        limit = Math.min(limit, courantNumber * length / speed);
      }
    }
    return limit;
  }

  /**
   * Get the time average of the outlet face pressure over the accepted steps of the present interval.
   *
   * @return absolute pressure in Pa
   */
  double meanOutletPressure() {
    return outletPressureIntegral / outletPressureDuration;
  }

  /**
   * Get the time average of the feed rate over the accepted steps of the present interval.
   *
   * @return total rate in kg/s
   */
  double meanFeedRate() {
    return intervalFeedMass / outletPressureDuration;
  }

  /**
   * Attempt one substep. Trial values are committed together only after all cells pass.
   *
   * @param cells accepted finite volumes
   * @param feed gas, oil and water rates in kg/s, not used with an inlet choke
   * @param feedChoke choke at the inlet that decides the feed rate, or null for none
   * @param separatorPressure outlet face pressure in Pa, not used with a choke
   * @param choke choke at the outlet, or null for none
   * @param maximumPressure adaptive cell pressure ceiling in Pa
   * @param dt proposed duration in seconds
   * @param inlet integrated pipe inlet masses in kg
   * @param outlet integrated outlet masses in kg
   * @return true on acceptance, false to retry at a shorter duration
   */
  boolean advance(TwoFluidSection[] cells, double[] feed, InletChoke feedChoke, double separatorPressure,
      OutletChoke choke, double maximumPressure, double dt, double[] inlet, double[] outlet) {
    inletChoke = feedChoke;
    feedResponse = 0.0;
    if (feedChoke == null) {
      inletGasRate = feed[0];
      inletOilRate = feed[1];
      inletWaterRate = feed[2];
    } else {
      // First estimate. The solution for the pressures replaces it.
      setChokedFeedRate(feedChoke.massRate(feedChoke.upstreamPressure() - cells[0].getPressure()));
    }
    outletChoke = choke;
    if (choke == null) {
      outletPressure = separatorPressure;
    } else {
      outletPressure = Double.isNaN(lastChokeInletPressure) ? choke.downstreamPressure() : lastChokeInletPressure;
    }
    for (int i = 0; i < n; i++) {
      TwoFluidSection cell = cells[i];
      pressure[i] = cell.getPressure();
      gasDensity[i] = cell.getGasDensity();
      oilDensity[i] = cell.getOilDensity();
      waterDensity[i] = cell.getWaterDensity();
      gasMass[i] = cell.getGasMassPerLength() / area;
      oilMass[i] = cell.getOilMassPerLength() / area;
      waterMass[i] = cell.getWaterMassPerLength() / area;
      liquidDensity[i] = cell.getLiquidDensity();
      liquidViscosity[i] = cell.getLiquidViscosity();
      gasViscosity[i] = cell.getGasViscosity();
      liquidHoldup[i] = cell.getLiquidHoldup();
      voidFraction[i] = cell.getGasHoldup();
      compressibility[i] = (voidFraction[i] + (i == 0 ? extraVolume : 0.0)) / pressure[i]
          + liquidHoldup[i] / (liquidModulus[i] + pressure[i]);
      if (cosine[i] > Math.cos(STRATIFIED_ANGLE_HIGH)) {
        halfAngle[i] = geometry.calculateFromHoldup(liquidHoldup[i], diameter).liquidAngle;
        liquidHeight[i] = 0.5 * diameter * (1.0 - Math.cos(halfAngle[i]));
      }
      if (!initialized) {
        TwoFluidSection right = cells[Math.min(i + 1, n - 1)];
        gasVelocity[i + 1] = 0.5 * (cell.getGasVelocity() + right.getGasVelocity());
        liquidVelocity[i + 1] = 0.5 * (cell.getLiquidVelocity() + right.getLiquidVelocity());
      }
    }
    setInletFaceVelocities(initialized && extraVolume > 0.0 ? lastInletGasRate : inletGasRate);
    if (!initialized) {
      for (int i = 0; i < n; i++) {
        cellMomentum[i] = gasCellMomentum(gasMass[i], i) + liquidCellMomentum(oilMass[i] + waterMass[i], i);
      }
    }
    updateRegimeWeights(dt);
    assembleFaceCoefficients(dt);
    if (choke != null && choke.isClosed()) {
      blockGasAtOutlet();
      blockLiquidAtOutlet();
    }
    predictVelocities();
    reconstructFaceMasses(gasSlopeDensity[n - 1] * outletPressure);
    double previousBound = nextStep;
    nextStep = dt * 0.5;
    for (int iteration = 0; iteration < MAXIMUM_DONOR_ITERATIONS; iteration++) {
      if (!(inletChoke == null ? solvePressureChange(dt) : solveWithInletChoke(dt))) {
        return false;
      }
      boolean reversed = updateVelocitiesAndDetectReversal();
      if (!reversed && !blockOpposingPhaseInChoke()) {
        break;
      }
      if (iteration + 1 == MAXIMUM_DONOR_ITERATIONS) {
        return false;
      }
    }
    double courant = 0.0;
    for (int i = 0; i < n; i++) {
      double trial = pressure[i] + pressureChange[i];
      if (!Double.isFinite(trial) || trial < MINIMUM_PRESSURE_PA || trial > maximumPressure
          || !(Math.abs(newGasVelocity[i + 1]) <= 300.0 && Math.abs(newLiquidVelocity[i + 1]) <= 300.0)) {
        return false;
      }
      double gasOut = voidFraction[i] < 1.0e-4 ? 0.0
          : Math.max(newGasVelocity[i + 1], 0.0) + Math.max(-newGasVelocity[i], 0.0);
      double liquidOut = liquidHoldup[i] < 1.0e-4 ? 0.0
          : Math.max(newLiquidVelocity[i + 1], 0.0) + Math.max(-newLiquidVelocity[i], 0.0);
      courant = Math.max(courant, Math.max(gasOut, liquidOut) * dt / dx[i]);
    }
    if (courant > MAXIMUM_COURANT) {
      return false;
    }

    if (!transportMasses(dt, maximumPressure)) {
      return false;
    }
    if (choke != null) {
      if (choke.isClosed()) {
        outletPressure = newPressure[n - 1] - halfCellHead(n - 1);
      }
      lastChokeInletPressure = outletPressure;
    }
    outletPressureIntegral += outletPressure * dt;
    outletPressureDuration += dt;
    intervalFeedMass += (inletGasRate + inletOilRate + inletWaterRate) * dt;
    if (inletChoke != null) {
      noteFeedRateChange();
    }
    // The pipe ledger ends at its physical inlet. Deduct the change in gas-space mass only once.
    double inletGas = dt * inletGasRate
        - extraVolume * area * dx[0] * gasSlopeDensity[0] * (newPressure[0] - pressure[0]);
    inlet[0] += inletGas;
    lastInletGasRate = inletGas / dt;
    setInletFaceVelocities(lastInletGasRate);
    inlet[1] += dt * inletOilRate;
    inlet[2] += dt * inletWaterRate;
    outlet[0] += dt * gasFlux[n] * area;
    outlet[1] += dt * oilFlux[n] * area;
    outlet[2] += dt * waterFlux[n] * area;
    System.arraycopy(newGasVelocity, 1, gasVelocity, 1, n);
    System.arraycopy(newLiquidVelocity, 1, liquidVelocity, 1, n);
    System.arraycopy(nextWeight, 0, stratifiedWeight, 0, n);
    for (int i = 0; i < n; i++) {
      double momentum = gasCellMomentum(newGasMass[i], i) + liquidCellMomentum(newOilMass[i] + newWaterMass[i], i);
      momentumRate[i] = (momentum - cellMomentum[i]) / dt;
      cellMomentum[i] = momentum;
    }
    lastStep = dt;
    for (int i = 0; i < n; i++) {
      TwoFluidSection cell = cells[i];
      double ratio = (liquidModulus[i] + newPressure[i]) / (liquidModulus[i] + pressure[i]);
      cell.setPressure(newPressure[i]);
      cell.setGasDensity(gasSlopeDensity[i] * newPressure[i]);
      cell.setOilDensity(oilDensity[i] * ratio);
      cell.setWaterDensity(waterDensity[i] * ratio);
      state[0] = newGasMass[i] * area;
      state[1] = newOilMass[i] * area;
      state[2] = newWaterMass[i] * area;
      state[3] = state[0] * 0.5 * (gasVelocity[i] + gasVelocity[i + 1]);
      double liquid = 0.5 * (liquidVelocity[i] + liquidVelocity[i + 1]);
      state[4] = state[1] * liquid;
      state[5] = state[2] * liquid;
      double gas = 0.5 * (gasVelocity[i] + gasVelocity[i + 1]);
      // Derived isothermal energy, using the same frozen enthalpies and kinetic terms as TwoFluidSection.
      state[6] = state[0] * (cell.getGasEnthalpy() + 0.5 * gas * gas) + state[1] * cell.getOilEnthalpy()
          + state[2] * cell.getWaterEnthalpy() + 0.5 * (state[1] + state[2]) * liquid * liquid - newPressure[i] * area;
      cell.setConservativeEndpoint(state, 1.0e-8);
      cell.setFlowRegime(regime(cell, i));
    }
    initialized = true;
    // A shortened final substep must not collapse the next interval's CFL proposal.
    nextStep = Math.max(previousBound, Math.min(STEP_GROWTH * dt, maximumTimeStep));
    return true;
  }

  /**
   * Publish the dominant closure, preserving single-phase endpoints.
   *
   * @param cell accepted section
   * @param i mesh index
   * @return prevailing regime
   */
  private FlowRegime regime(TwoFluidSection cell, int i) {
    if (cell.getGasHoldup() < ABSENT_FRACTION) {
      return FlowRegime.SINGLE_PHASE_LIQUID;
    }
    if (cell.getLiquidHoldup() < ABSENT_FRACTION) {
      return FlowRegime.SINGLE_PHASE_GAS;
    }
    if (stratifiedWeight[i] >= 0.5) {
      return FlowRegime.STRATIFIED_SMOOTH;
    }
    return annularWeight[i] >= 0.5 ? FlowRegime.ANNULAR : FlowRegime.SLUG;
  }

  /**
   * Smooth transition between closure limits.
   *
   * @param x normalized blend coordinate
   * @return cubic interpolation weight
   */
  private static double smoothStep(double x) {
    double bounded = Math.min(1.0, Math.max(0.0, x));
    return bounded * bounded * (3.0 - 2.0 * bounded);
  }

  /**
   * Relax regime changes over 0.5 seconds to avoid switching chatter at a moving front.
   *
   * @param dt trial duration in seconds
   */
  private void updateRegimeWeights(double dt) {
    for (int i = 0; i < n; i++) {
      double angle = Math.abs(Math.asin(sine[i]));
      double angleWeight = 1.0
          - smoothStep((angle - STRATIFIED_ANGLE_LOW) / (STRATIFIED_ANGLE_HIGH - STRATIFIED_ANGLE_LOW));
      double fullWeight = 1.0
          - smoothStep((liquidHoldup[i] - FULL_PIPE_HOLDUP_LOW) / (FULL_PIPE_HOLDUP_HIGH - FULL_PIPE_HOLDUP_LOW));
      double stableWeight = 1.0;
      if (angleWeight > 0 && liquidHoldup[i] > 1.0e-4 && voidFraction[i] > 1.0e-4) {
        double gas = 0.5 * (gasVelocity[i] + gasVelocity[i + 1]);
        double liquid = 0.5 * (liquidVelocity[i] + liquidVelocity[i + 1]);
        double interfaceWidth = Math.max(diameter * Math.sin(halfAngle[i]), 1.0e-9);
        double critical = (1.0 - liquidHeight[i] / diameter) * Math.sqrt(Math.max(liquidDensity[i] - gasDensity[i], 0.0)
            * G * Math.max(cosine[i], 0.05) * voidFraction[i] * area / (gasDensity[i] * interfaceWidth));
        double ratio = Math.abs(gas - liquid) / Math.max(critical, 1.0e-6);
        stableWeight = 1.0 - smoothStep((ratio - 0.9) / 0.3);
      }
      double target = angleWeight * fullWeight * stableWeight;
      if (initialized) {
        nextWeight[i] = stratifiedWeight[i] + Math.min(1.0, dt / RELAXATION_TIME) * (target - stratifiedWeight[i]);
      } else {
        nextWeight[i] = target;
      }
      double annular = smoothStep((voidFraction[i] - ANNULAR_VOID_LOW) / (ANNULAR_VOID_HIGH - ANNULAR_VOID_LOW));
      annularWeight[i] = (1.0 - nextWeight[i]) * annular;
    }
  }

  /**
   * Set the phase velocities of the inlet face, which carry the momentum of the feed into the first cell.
   *
   * @param gasRate signed gas flow crossing the pipe inlet in kg/s
   */
  private void setInletFaceVelocities(double gasRate) {
    double gasVolumeRate = gasRate / gasDensity[0];
    double liquidVolumeRate = inletOilRate / oilDensity[0] + inletWaterRate / waterDensity[0];
    double total = Math.abs(gasVolumeRate) + liquidVolumeRate;
    double noSlipLiquid = total > 0.0 ? liquidVolumeRate / total : 0.0;
    double liquidFraction = Math.max(liquidHoldup[0], Math.max(0.5 * noSlipLiquid, 1.0e-3));
    double gasFraction = Math.max(voidFraction[0], Math.max(0.5 * (1.0 - noSlipLiquid), 1.0e-3));
    liquidVelocity[0] = liquidVolumeRate / (area * liquidFraction);
    gasVelocity[0] = gasVolumeRate / (area * gasFraction);
  }

  /**
   * Solve the two momentum equations of every face for the new velocities as linear functions of the new pressure
   * difference across the face.
   *
   * @param dt time step in s
   */
  private void assembleFaceCoefficients(double dt) {
    double taylorDrift = VERTICAL_DRIFT_COEFFICIENT * Math.sqrt(G * diameter);
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      boolean outlet = j == n;
      int right = outlet ? left : j;
      double faceDistance = outlet ? 0.5 * dx[left] : 0.5 * (dx[left] + dx[right]);
      double rise = 0.5 * (dx[left] * sine[left] + (outlet ? 0.0 : dx[right] * sine[right]));
      double gasFraction = 0.5 * (voidFraction[left] + voidFraction[right]);
      double liquidFraction = 0.5 * (liquidHoldup[left] + liquidHoldup[right]);
      double rhoGas = 0.5 * (gasDensity[left] + gasDensity[right]);
      double rhoLiquid = 0.5 * (liquidDensity[left] + liquidDensity[right]);
      double muLiquid = 0.5 * (liquidViscosity[left] + liquidViscosity[right]);
      double muGas = 0.5 * (gasViscosity[left] + gasViscosity[right]);
      double weightStratified = Math.min(nextWeight[left], nextWeight[right]);
      double weightAnnular = Math.min(0.5 * (annularWeight[left] + annularWeight[right]), 1.0 - weightStratified);
      double weightSlug = Math.max(0.0, 1.0 - weightStratified - weightAnnular);
      double faceSine = Math.max(-1.0, Math.min(1.0, rise / faceDistance));
      double faceCosine = Math.sqrt(1.0 - faceSine * faceSine);
      double gasInertia = Math.max(gasFraction, FRACTION_FLOOR);
      double liquidInertia = Math.max(liquidFraction, FRACTION_FLOOR);
      double gasOld = gasVelocity[j];
      double liquidOld = liquidVelocity[j];

      // stratified closure: Taitel-Dukler geometry, wall shear of each layer and interfacial shear
      double geometryHoldup = Math.max(GEOMETRY_FRACTION_FLOOR,
          Math.min(1.0 - GEOMETRY_FRACTION_FLOOR, liquidFraction));
      double delta = weightStratified > 0.0 ? geometry.calculateFromHoldup(geometryHoldup, diameter).liquidAngle
          : Math.PI / 2.0;
      double liquidPerimeter = diameter * delta;
      double gasPerimeter = diameter * (Math.PI - delta);
      double interfaceWidth = diameter * Math.sin(delta);
      double liquidHydraulic = Math.max(4.0 * geometryHoldup * area / liquidPerimeter, 1.0e-6);
      double gasHydraulic = Math.max(4.0 * (1.0 - geometryHoldup) * area / (gasPerimeter + interfaceWidth), 1.0e-6);
      double gasFrictionStratified = friction.calcFanningFrictionFactor(
          Math.max(1.0, rhoGas * Math.abs(gasOld) * gasHydraulic / muGas), roughness, gasHydraulic);
      double liquidFrictionStratified = friction.calcFanningFrictionFactor(
          Math.max(1.0, rhoLiquid * Math.abs(liquidOld) * liquidHydraulic / muLiquid), roughness, liquidHydraulic);
      double interfaceFriction = Math.max(gasFrictionStratified, WAVY_INTERFACIAL_FRICTION);
      double gasWallStratified = 0.5 * gasFrictionStratified * rhoGas * gasPerimeter / area;
      double liquidWallStratified = 0.5 * liquidFrictionStratified * rhoLiquid * liquidPerimeter / area;
      double interfaceStratified = 0.5 * interfaceFriction * rhoGas * interfaceWidth / area;

      // slug and bubble closure: mixture wall friction and drift-flux-consistent interfacial drag
      double mixtureVelocity = gasFraction * gasOld + liquidFraction * liquidOld;
      double mixtureDensity = gasFraction * rhoGas + liquidFraction * rhoLiquid;
      double mixtureFriction = friction.calcFanningFrictionFactor(
          Math.max(1.0, mixtureDensity * Math.abs(mixtureVelocity) * diameter / muLiquid), roughness, diameter);
      double gasWallSlug = 2.0 * mixtureFriction / diameter * gasInertia * rhoGas;
      double liquidWallSlug = 2.0 * mixtureFriction / diameter * liquidInertia * rhoLiquid;
      double froude = Math.abs(mixtureVelocity) / Math.sqrt(G * diameter);
      // PR 6320 uses the mixture Froude number and tapers C0 as the liquid disappears.
      double distribution = froude < 3.5 ? 1.05 + 0.15 * faceSine * faceSine : 1.2;
      distribution = 1.0 + (distribution - 1.0) * Math.min(1.0, liquidFraction / 0.3);
      double gasWeightDrift = 1.0 - distribution * gasFraction;
      double liquidWeightDrift = distribution * liquidFraction;
      // The desired vertical slip in the bubble frame is 0.35 sqrt(gD) sin(theta).
      // Balance differential buoyancy alphaG alphaL (rhoL-rhoG) g sin(theta) against
      // quadratic drag at this slip. The horizontal drift enters as an offset below.
      double driftDrag = gasInertia * liquidInertia * Math.max(rhoLiquid - rhoGas, 1.0) * G
          / (taylorDrift * taylorDrift * Math.max(Math.abs(faceSine), MINIMUM_DRIFT_SINE));
      double direction = Math.max(-1.0, Math.min(1.0, faceSine / DRIFT_DIRECTION_SINE));
      direction += (1.0 - Math.abs(direction)) * Math.tanh(mixtureVelocity / DRIFT_DIRECTION_SPEED);
      double horizontalDrift = froude < 3.5
          ? HORIZONTAL_DRIFT_COEFFICIENT * Math.sqrt(G * diameter) * faceCosine * direction
          : 0.0;
      double driftSlip = gasWeightDrift * gasOld - liquidWeightDrift * liquidOld - horizontalDrift;

      // Wallis film drag and the wavy coefficient above are summarized by Ouyang (1995),
      // Stanford report MS/Ouyang95, Appendix C.2.8 Eq. C.26b and section 3.1 respectively.
      // The dry-wall blend and the floor on interfacial friction follow PR 6320.
      double filmFriction = friction.calcFanningFrictionFactor(
          Math.max(1.0, rhoLiquid * Math.abs(liquidOld) * Math.max(diameter * liquidFraction, 1.0e-6) / muLiquid),
          roughness, diameter);
      double liquidWallAnnular = 2.0 * filmFriction / diameter * rhoLiquid
          * Math.min(1.0, liquidInertia / GEOMETRY_FRACTION_FLOOR);
      double wallis = 0.005 * (1.0 + 75.0 * liquidFraction);
      double filmCover = Math.min(1.0, liquidInertia / GEOMETRY_FRACTION_FLOOR);
      double interfaceAnnular = 2.0 * wallis / diameter * rhoGas
          * Math.sqrt(Math.max(gasFraction, GEOMETRY_FRACTION_FLOOR)) * filmCover;
      // where the film vanishes the gas rubs on the dry wall
      double gasFrictionDry = friction.calcFanningFrictionFactor(rhoGas * Math.abs(gasOld) * diameter / muGas,
          roughness, diameter);
      double gasWallAnnular = 2.0 * gasFrictionDry / diameter * rhoGas * (1.0 - filmCover);

      // blend the closures
      double gasWall = weightStratified * gasWallStratified + weightSlug * gasWallSlug + weightAnnular * gasWallAnnular;
      double liquidWall = weightStratified * liquidWallStratified + weightSlug * liquidWallSlug
          + weightAnnular * liquidWallAnnular;
      double slipDrag = weightStratified * interfaceStratified + weightAnnular * interfaceAnnular;
      double slugDrag = weightSlug * driftDrag;

      // Newton linearisation of the quadratic terms about the old velocities
      double gasSpeed = Math.max(Math.abs(gasOld), VELOCITY_FLOOR);
      double liquidSpeed = Math.max(Math.abs(liquidOld), VELOCITY_FLOOR);
      double slip = gasOld - liquidOld;
      double slipSpeed = Math.max(Math.abs(slip), VELOCITY_FLOOR);
      double driftSpeed = Math.max(Math.abs(driftSlip), VELOCITY_FLOOR);
      double gasWallImplicit = 2.0 * gasWall * gasSpeed;
      double liquidWallImplicit = 2.0 * liquidWall * liquidSpeed;
      double slipImplicit = 2.0 * slipDrag * slipSpeed;
      double driftImplicit = 2.0 * slugDrag * driftSpeed;
      double interfacialSource = slipDrag * slipSpeed * slip + slugDrag * driftSpeed * driftSlip
          + driftImplicit * horizontalDrift;
      double gasSource = gasWall * gasSpeed * gasOld + interfacialSource;
      double liquidSource = liquidWall * liquidSpeed * liquidOld - interfacialSource;

      // explicit upwind convection of each phase velocity
      double gasConvection = 0.0;
      if (gasFraction >= ABSENT_FRACTION) {
        if (gasOld >= 0.0) {
          gasConvection = gasOld * (gasOld - gasVelocity[j - 1]) / dx[left];
        } else if (!outlet) {
          gasConvection = gasOld * (gasVelocity[j + 1] - gasOld) / dx[right];
        }
      }
      double liquidConvection = 0.0;
      if (liquidFraction >= ABSENT_FRACTION) {
        if (liquidOld >= 0.0) {
          liquidConvection = liquidOld * (liquidOld - liquidVelocity[j - 1]) / dx[left];
        } else if (!outlet) {
          liquidConvection = liquidOld * (liquidVelocity[j + 1] - liquidOld) / dx[right];
        }
      }
      double levelForce = 0.0;
      if (!outlet && weightStratified > 0.0) {
        levelForce = weightStratified * (rhoLiquid - rhoGas) * G * faceCosine
            * (liquidHeight[right] - liquidHeight[left]) / faceDistance;
      }

      double gasRight = gasInertia * rhoGas * (gasOld / dt - gasConvection - G * faceSine) + gasSource;
      double liquidRight = liquidInertia * rhoLiquid * (liquidOld / dt - liquidConvection - G * faceSine)
          - liquidInertia * levelForce + liquidSource;
      double a11 = gasInertia * rhoGas / dt + gasWallImplicit + slipImplicit + driftImplicit * gasWeightDrift;
      double a12 = -(slipImplicit + driftImplicit * liquidWeightDrift);
      double a21 = -(slipImplicit + driftImplicit * gasWeightDrift);
      double a22 = liquidInertia * rhoLiquid / dt + liquidWallImplicit + slipImplicit
          + driftImplicit * liquidWeightDrift;
      double determinant = a11 * a22 - a12 * a21;
      double gasPressureWeight = gasInertia / faceDistance;
      double liquidPressureWeight = liquidInertia / faceDistance;
      gasOffset[j] = (a22 * gasRight - a12 * liquidRight) / determinant;
      liquidOffset[j] = (a11 * liquidRight - a21 * gasRight) / determinant;
      gasSlope[j] = (a22 * gasPressureWeight - a12 * liquidPressureWeight) / determinant;
      liquidSlope[j] = (a11 * liquidPressureWeight - a21 * gasPressureWeight) / determinant;
    }
    gasOffset[0] = 0.0;
    gasSlope[0] = 0.0;
    liquidOffset[0] = 0.0;
    liquidSlope[0] = 0.0;
  }

  /**
   * Evaluate the face velocities with the old pressures, to choose the first donor cells.
   */
  private void predictVelocities() {
    newGasVelocity[0] = 0.0;
    newLiquidVelocity[0] = 0.0;
    for (int j = 1; j <= n; j++) {
      double difference = (j == n ? outletPressure : pressure[j]) - pressure[j - 1];
      newGasVelocity[j] = gasOffset[j] - gasSlope[j] * difference;
      newLiquidVelocity[j] = liquidOffset[j] - liquidSlope[j] * difference;
    }
  }

  /**
   * Reconstruct the mass per pipe volume that each phase carries through every face, for both flow directions.
   *
   * <p>
   * A backward flow through the outlet face carries gas at the separator density and no liquid.
   * </p>
   *
   * @param separatorGasDensity gas density at the outlet pressure in kg/m3
   */
  private void reconstructFaceMasses(double separatorGasDensity) {
    reconstruct(gasMass, gasForward, gasBackward);
    reconstruct(oilMass, oilForward, oilBackward);
    reconstruct(waterMass, waterForward, waterBackward);
    gasBackward[n] = separatorGasDensity;
    oilBackward[n] = 0.0;
    waterBackward[n] = 0.0;
  }

  /**
   * Reconstruct one cell quantity at the faces.
   *
   * <p>
   * The value at a face is the upwind cell average plus half a cell of the limited slope of that cell. The slope is the
   * harmonic mean of the two one-sided slopes when they have the same sign and zero otherwise (van Leer, 1974), so the
   * face value lies between the two cell averages it separates. The first and last cell have no slope.
   * </p>
   *
   * @param cell cell averages
   * @param forward value carried through each face by a flow toward the outlet; index zero is unused
   * @param backward value carried through each face by a flow toward the inlet; index zero is unused
   */
  private void reconstruct(double[] cell, double[] forward, double[] backward) {
    for (int j = 1; j <= n; j++) {
      forward[j] = cell[j - 1];
      backward[j] = j < n ? cell[j] : 0.0;
    }
    for (int i = 1; i < n - 1; i++) {
      double before = (cell[i] - cell[i - 1]) / (0.5 * (dx[i] + dx[i - 1]));
      double after = (cell[i + 1] - cell[i]) / (0.5 * (dx[i + 1] + dx[i]));
      if (before * after <= 0.0) {
        continue;
      }
      double halfStep = before * after / (before + after) * dx[i];
      double bound = Math.min(Math.abs(cell[i + 1] - cell[i]), Math.abs(cell[i] - cell[i - 1]));
      halfStep = Math.max(-bound, Math.min(bound, halfStep));
      forward[i + 1] = cell[i] + halfStep;
      backward[i] = cell[i] - halfStep;
    }
  }

  /**
   * Gas mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity gas velocity at the face in m/s
   * @return donor gas mass per volume in kg/m3
   */
  private double gasDonor(int face, double velocity) {
    return velocity >= 0.0 ? gasForward[face] : gasBackward[face];
  }

  /**
   * Oil mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity liquid velocity at the face in m/s
   * @return donor oil mass per volume in kg/m3
   */
  private double oilDonor(int face, double velocity) {
    return velocity >= 0.0 ? oilForward[face] : oilBackward[face];
  }

  /**
   * Water mass per pipe volume carried through a face.
   *
   * @param face face index, from one to the number of cells
   * @param velocity liquid velocity at the face in m/s
   * @return donor water mass per volume in kg/m3
   */
  private double waterDonor(int face, double velocity) {
    return velocity >= 0.0 ? waterForward[face] : waterBackward[face];
  }

  /**
   * Assemble and solve the tridiagonal volume balance for the pressure change of every cell. With a choke, the pressure
   * of the outlet face is found in the same solution.
   *
   * @param dt time step in s
   * @return false when no pressure before the choke fits the flow
   */
  private boolean solvePressureChange(double dt) {
    for (int i = 0; i < n; i++) {
      double storage = compressibility[i];
      double source = i == 0
          ? dt * (inletOilRate / oilDensity[i] + inletWaterRate / waterDensity[i] + inletGasRate / gasDensity[i])
              / (area * dx[i])
          : 0.0;
      double factor = dt / dx[i];
      double leftCoefficient = 0.0;
      double leftFlow = 0.0;
      if (i > 0) {
        double gasVolume = gasDonor(i, newGasVelocity[i]) / gasDensity[i];
        double liquidVolume = oilDonor(i, newLiquidVelocity[i]) / oilDensity[i]
            + waterDonor(i, newLiquidVelocity[i]) / waterDensity[i];
        double difference = pressure[i] - pressure[i - 1];
        leftCoefficient = factor * (gasVolume * gasSlope[i] + liquidVolume * liquidSlope[i]);
        leftFlow = factor * (gasVolume * (gasOffset[i] - gasSlope[i] * difference)
            + liquidVolume * (liquidOffset[i] - liquidSlope[i] * difference));
      }
      int face = i + 1;
      double gasVolume = gasDonor(face, newGasVelocity[face]) / gasDensity[i];
      double liquidVolume = oilDonor(face, newLiquidVelocity[face]) / oilDensity[i]
          + waterDonor(face, newLiquidVelocity[face]) / waterDensity[i];
      double difference = (face == n ? outletPressure : pressure[face]) - pressure[i];
      double rightCoefficient = factor * (gasVolume * gasSlope[face] + liquidVolume * liquidSlope[face]);
      double rightFlow = factor * (gasVolume * (gasOffset[face] - gasSlope[face] * difference)
          + liquidVolume * (liquidOffset[face] - liquidSlope[face] * difference));
      // A higher pressure in the first cell lowers the flow through an inlet choke.
      double feedCoefficient = i == 0 ? feedResponse * feedVolumePerMass() * dt / (area * dx[0]) : 0.0;
      diagonal[i] = storage + leftCoefficient + rightCoefficient + feedCoefficient;
      lower[i] = -leftCoefficient;
      upper[i] = i < n - 1 ? -rightCoefficient : 0.0;
      rightHandSide[i] = source - rightFlow + leftFlow;
      outletCoefficient = rightCoefficient;
    }
    for (int i = 1; i < n; i++) {
      double multiplier = lower[i] / diagonal[i - 1];
      diagonal[i] -= multiplier * upper[i - 1];
      rightHandSide[i] -= multiplier * rightHandSide[i - 1];
    }
    if (outletChoke != null && !outletChoke.isClosed() && !solveChokeInletPressure()) {
      return false;
    }
    pressureChange[n - 1] = rightHandSide[n - 1] / diagonal[n - 1];
    for (int i = n - 2; i >= 0; i--) {
      pressureChange[i] = (rightHandSide[i] - upper[i] * pressureChange[i + 1]) / diagonal[i];
    }
    return true;
  }

  /**
   * Solve the pressures of all cells together with the flow through the inlet choke.
   *
   * <p>
   * The choke gives a flow that falls when the pressure of the first cell rises, and more flow raises that pressure.
   * There is therefore one pressure drop where both agree. Each iteration replaces the curve of the choke by its
   * tangent at the trial drop. The tangent is linear in the pressure of the first cell, so it fits in the same
   * tridiagonal system (Newton's method). The pressure drop that comes out is the next trial. The position of the new
   * drop also tells on which side of the trial the solution lies, and this closes an interval. A trial outside the
   * interval is replaced by its midpoint, so the search cannot run away where the curve is steep, near zero drop.
   * </p>
   *
   * <p>
   * When the tangent gives no forward drop, the step is first solved without feed. If the first cell then still has a
   * higher pressure than the fluid before the choke, no flow is the solution, because the choke does not pass flow
   * back.
   * </p>
   *
   * @param dt time step in s
   * @return false when no solution is found, so that the step is tried again with a shorter duration
   */
  private boolean solveWithInletChoke(double dt) {
    double upstream = inletChoke.upstreamPressure();
    double low = 0.0;
    double high = upstream;
    boolean flowIsPossible = false;
    double drop = Double.isNaN(inletChokeDrop) ? upstream - pressure[0] : inletChokeDrop;
    for (int iteration = 0; iteration < INLET_CHOKE_ITERATIONS; iteration++) {
      if (!flowIsPossible && (inletChoke.isClosed() || !(drop > 0.0))) {
        feedResponse = 0.0;
        setChokedFeedRate(0.0);
        if (!solvePressureChange(dt)) {
          return false;
        }
        double available = upstream - pressure[0] - pressureChange[0];
        if (inletChoke.isClosed() || !(available > 0.0)) {
          inletChokeDrop = 0.0;
          return true;
        }
        // Any feed raises the pressure of the first cell, so the drop without feed is the largest possible.
        flowIsPossible = true;
        high = Math.min(high, available);
        drop = 0.5 * (low + high);
      }
      double rate = inletChoke.massRate(drop);
      feedResponse = inletChoke.massRateSlope(drop);
      // Tangent of the choke curve, written as a constant minus the response times the pressure change of the cell.
      setChokedFeedRate(rate + feedResponse * (upstream - pressure[0] - drop));
      if (!solvePressureChange(dt)) {
        return false;
      }
      double newDrop = upstream - pressure[0] - pressureChange[0];
      if (!Double.isFinite(newDrop)) {
        return false;
      }
      if (Math.abs(newDrop - drop) <= INLET_CHOKE_TOLERANCE * upstream) {
        setChokedFeedRate(Math.max(0.0, rate + feedResponse * (newDrop - drop)));
        inletChokeDrop = newDrop;
        return true;
      }
      if (newDrop < drop) {
        high = Math.min(high, drop);
      } else {
        low = Math.max(low, drop);
      }
      boolean testNoFlow = !flowIsPossible && newDrop <= 0.0;
      drop = testNoFlow || newDrop > low && newDrop < high ? newDrop : 0.5 * (low + high);
    }
    return false;
  }

  /**
   * Distribute the flow through the inlet choke over the frozen phases of the feed.
   *
   * @param rate total rate in kg/s
   */
  private void setChokedFeedRate(double rate) {
    inletGasRate = rate * inletChoke.gasFraction();
    inletOilRate = rate * inletChoke.oilFraction();
    inletWaterRate = rate * inletChoke.waterFraction();
  }

  /** @return volume of one kilogram of choked feed at the densities of the first cell in m3/kg, zero without a choke */
  private double feedVolumePerMass() {
    return inletChoke == null ? 0.0
        : inletChoke.gasFraction() / gasDensity[0] + inletChoke.oilFraction() / oilDensity[0]
            + inletChoke.waterFraction() / waterDensity[0];
  }

  /** Mark the history when the choked feed rate leaves its first value, since cycle statistics need one feed rate. */
  private void noteFeedRateChange() {
    double first = historyBoundaries[0] + historyBoundaries[1] + historyBoundaries[2];
    double rate = inletGasRate + inletOilRate + inletWaterRate;
    if (Double.isNaN(boundaryChangeTime) && Math.abs(rate - first) > BOUNDARY_CHANGE_TOLERANCE * first) {
      boundaryChangeTime = samples == 0 ? 0.0 : times[samples - 1];
    }
  }

  /**
   * Find the pressure between pipe and choke, so that the flow out of the last cell is the flow that the choke passes.
   *
   * <p>
   * After the forward elimination, the pressure of the last cell is a straight line in the face pressure, and so are
   * both face velocities. One scalar equation is then left: the drop over the choke must fit these velocities. A higher
   * face pressure gives less flow and a larger available drop, so the search starts at the downstream pressure and
   * moves in the direction of the flow until the sign changes. Regula falsi with the Illinois weighting closes the
   * interval, and a bisection is made when it does not halve the interval fast enough. The result goes into the
   * right-hand side, so the pressures of all cells follow the choke in the same step. An exchange of pressure between
   * separate steps of pipe and choke would oscillate when a liquid slug arrives.
   * </p>
   *
   * @return false when no pressure fits
   */
  private boolean solveChokeInletPressure() {
    double assembledPressure = outletPressure;
    double cellPressure = pressure[n - 1] + rightHandSide[n - 1] / diagonal[n - 1];
    double response = outletCoefficient / diagonal[n - 1];
    // Pressure of the last cell = cellAtZero + response * face pressure.
    double cellAtZero = cellPressure - response * assembledPressure;
    double near = outletChoke.downstreamPressure();
    double nearValue = chokeImbalance(near, cellAtZero, response);
    double face = near;
    if (nearValue != 0.0) {
      double direction = nearValue < 0.0 ? 1.0 : -1.0;
      double distance = CHOKE_SEARCH_START * near;
      double far = near;
      double farValue = nearValue;
      for (int i = 0; i < CHOKE_SEARCH_DOUBLINGS && farValue * nearValue > 0.0; i++) {
        near = far;
        nearValue = farValue;
        far = Math.max(MINIMUM_PRESSURE_PA, near + direction * distance);
        farValue = chokeImbalance(far, cellAtZero, response);
        distance *= 2.0;
      }
      if (!(farValue * nearValue <= 0.0)) {
        return false;
      }
      face = closeChokeInterval(near, nearValue, far, farValue, cellAtZero, response);
    }
    rightHandSide[n - 1] += outletCoefficient * (face - assembledPressure);
    outletPressure = face;
    return true;
  }

  /**
   * Close an interval that holds the pressure before the choke.
   *
   * @param start one end of the interval in Pa
   * @param startValue imbalance at the start
   * @param end other end of the interval in Pa
   * @param endValue imbalance at the end, with the opposite sign or zero
   * @param cellAtZero constant of the last cell pressure in Pa
   * @param response change of the last cell pressure with the face pressure
   * @return pressure in Pa
   */
  private double closeChokeInterval(double start, double startValue, double end, double endValue, double cellAtZero,
      double response) {
    double a = start;
    double b = end;
    double valueA = startValue;
    double valueB = endValue;
    double tolerance = CHOKE_PRESSURE_TOLERANCE * outletChoke.downstreamPressure();
    for (int i = 0; i < CHOKE_ITERATIONS && valueB != 0.0 && Math.abs(b - a) > tolerance; i++) {
      // Every third iteration halves the interval, which bounds the number of iterations.
      double trial = i % 3 == 2 ? 0.5 * (a + b) : b - valueB * (b - a) / (valueB - valueA);
      double value = chokeImbalance(trial, cellAtZero, response);
      if (value * valueB < 0.0) {
        a = b;
        valueA = valueB;
      } else {
        valueA *= 0.5;
      }
      b = trial;
      valueB = value;
    }
    return b;
  }

  /**
   * Compare the pressure drop over the choke with the flow out of the last cell.
   *
   * @param face trial pressure between pipe and choke in Pa
   * @param cellAtZero constant of the last cell pressure in Pa
   * @param response change of the last cell pressure with the face pressure
   * @return imbalance, zero at the solution
   */
  private double chokeImbalance(double face, double cellAtZero, double response) {
    double difference = face - (cellAtZero + response * face);
    double gas = gasOffset[n] - gasSlope[n] * difference;
    double liquid = liquidOffset[n] - liquidSlope[n] * difference;
    if (liquidHoldup[n - 1] < ABSENT_FRACTION) {
      liquid = gas;
    }
    double gasRate = gasDonor(n, gas) * gas * area;
    double oilRate = oilDonor(n, liquid) * liquid * area;
    double waterRate = waterDonor(n, liquid) * liquid * area;
    double gasInletDensity = gasSlopeDensity[n - 1] * Math.max(face, outletChoke.downstreamPressure());
    return outletChoke.imbalance(face, Math.abs(gasRate) + Math.abs(oilRate + waterRate), gasRate / gasInletDensity,
        oilRate / oilDensity[n - 1] + waterRate / waterDensity[n - 1]);
  }

  /**
   * Stop the smaller volume flow when gas and liquid go in opposite directions through the choke. Gas can rise past
   * falling liquid in an open pipe end, but not in the narrow opening of a valve.
   *
   * @return true if a phase was stopped, so that the step must be solved again
   */
  private boolean blockOpposingPhaseInChoke() {
    if (outletChoke == null) {
      return false;
    }
    double gas = gasDonor(n, newGasVelocity[n]) * newGasVelocity[n] / gasDensity[n - 1];
    double liquid = oilDonor(n, newLiquidVelocity[n]) * newLiquidVelocity[n] / oilDensity[n - 1]
        + waterDonor(n, newLiquidVelocity[n]) * newLiquidVelocity[n] / waterDensity[n - 1];
    if (!(gas * liquid < 0.0)) {
      return false;
    }
    if (Math.abs(gas) < Math.abs(liquid)) {
      blockGasAtOutlet();
    } else {
      blockLiquidAtOutlet();
    }
    return true;
  }

  /** Keep the gas at the outlet face at rest in this step. */
  private void blockGasAtOutlet() {
    gasOffset[n] = 0.0;
    gasSlope[n] = 0.0;
  }

  /** Keep the liquid at the outlet face at rest in this step. */
  private void blockLiquidAtOutlet() {
    liquidOffset[n] = 0.0;
    liquidSlope[n] = 0.0;
  }

  /**
   * Evaluate the face velocities with the new pressures.
   *
   * <p>
   * A phase that is absent on both sides of a face takes the velocity of the other phase, so a ghost velocity can
   * neither grow without bound nor limit the time step.
   * </p>
   *
   * @return true if any velocity changed sign, which changes its donor cell
   */
  private boolean updateVelocitiesAndDetectReversal() {
    boolean reversed = false;
    for (int j = 1; j <= n; j++) {
      int left = j - 1;
      int right = Math.min(j, n - 1);
      double difference = (j == n ? outletPressure : pressure[j] + pressureChange[j])
          - (pressure[left] + pressureChange[left]);
      double gas = gasOffset[j] - gasSlope[j] * difference;
      double liquid = liquidOffset[j] - liquidSlope[j] * difference;
      if (j < n && Math.max(voidFraction[left], voidFraction[right]) < ABSENT_FRACTION) {
        gas = liquid;
      }
      if (Math.max(liquidHoldup[left], liquidHoldup[right]) < ABSENT_FRACTION) {
        liquid = gas;
      }
      if ((gas >= 0.0) != (newGasVelocity[j] >= 0.0) || (liquid >= 0.0) != (newLiquidVelocity[j] >= 0.0)) {
        reversed = true;
      }
      newGasVelocity[j] = gas;
      newLiquidVelocity[j] = liquid;
    }
    return reversed;
  }

  /**
   * Transport the same limited phase masses at shared faces. Reject any overdraw instead of clipping the mass. For each
   * cell solve the volume equation exactly with frozen gas Z/T and a common linear liquid density multiplier
   * (B+p)/(B+pOld), where B is the liquid bulk modulus in Pa. With capacity C=1+Vextra/Vcell, gas G in Pa and liquid L
   * dimensionless, G/p + L(B+pOld)/(B+p) = C. Use the conjugate quadratic root to avoid cancellation.
   *
   * @param dt duration in seconds
   * @param maximumPressure adaptive cell pressure ceiling in Pa
   * @return true if every trial has positive pressure and nonnegative inventories
   */
  private boolean transportMasses(double dt, double maximumPressure) {
    gasFlux[0] = inletGasRate / area;
    oilFlux[0] = inletOilRate / area;
    waterFlux[0] = inletWaterRate / area;
    for (int j = 1; j <= n; j++) {
      gasFlux[j] = gasDonor(j, newGasVelocity[j]) * newGasVelocity[j];
      oilFlux[j] = oilDonor(j, newLiquidVelocity[j]) * newLiquidVelocity[j];
      waterFlux[j] = waterDonor(j, newLiquidVelocity[j]) * newLiquidVelocity[j];
    }
    for (int i = 0; i < n; i++) {
      double factor = dt / dx[i];
      double extra = i == 0 ? extraVolume : 0.0;
      double gas = gasMass[i] + extra * gasDensity[i] + factor * (gasFlux[i] - gasFlux[i + 1]);
      double oil = oilMass[i] + factor * (oilFlux[i] - oilFlux[i + 1]);
      double water = waterMass[i] + factor * (waterFlux[i] - waterFlux[i + 1]);
      double gasPressure = gas / gasSlopeDensity[i];
      double liquid = oil / oilDensity[i] + water / waterDensity[i];
      double bulk = liquidModulus[i];
      double capacity = 1.0 + extra;
      double b = (capacity - liquid) * bulk - gasPressure - liquid * pressure[i];
      double root = Math.sqrt(b * b + 4.0 * capacity * bulk * gasPressure);
      double p = b > 0.0 ? 2.0 * bulk * gasPressure / (b + root) : (root - b) / (2.0 * capacity);
      gas -= extra * gasSlopeDensity[i] * p;
      if (!(gas >= 0.0 && oil >= 0.0 && water >= 0.0 && p >= MINIMUM_PRESSURE_PA && p <= maximumPressure
          && Double.isFinite(p))) {
        return false;
      }
      newPressure[i] = p;
      newGasMass[i] = gas;
      newOilMass[i] = oil;
      newWaterMass[i] = water;
    }
    return true;
  }
}
