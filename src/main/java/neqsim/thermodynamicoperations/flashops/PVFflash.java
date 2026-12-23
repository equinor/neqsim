package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;

/**
 * Pressure-Vapor Fraction (PVF) flash calculation.
 *
 * <p>
 * Given a specified pressure and molar vapor fraction (quality), this flash determines the temperature at which the
 * system achieves the specified vapor fraction. A bracketed search on temperature adjusts until the computed vapor
 * fraction matches the target.
 * </p>
 *
 * <p>
 * The vapor fraction (beta) is defined as the ratio of moles in the vapor phase to total moles. Beta = 0.0 corresponds
 * to the bubble point and beta = 1.0 corresponds to the dew point.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class PVFflash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PVFflash.class);

  /** Target molar vapor fraction (0.0 to 1.0). */
  private double vaporFractionSpec;

  /** Internal TP flash for intermediate calculations. */
  private Flash tpFlash;

  /** Maximum number of iterations for the temperature search. */
  private int maxIterations = 200;

  /** Convergence tolerance for vapor fraction. */
  private double tolerance = 1.0e-8;

  /** Bracket width in Kelvin below which the temperature is resolved. */
  private static final double TEMPERATURE_RESOLUTION = 1.0e-10;

  /** Largest vapor fraction residual accepted for the final state. */
  private static final double ACCEPTED_RESIDUAL = 1.0e-6;

  /** Whether trial flashes may start from the K-values of the previous trial. */
  private boolean warmStartTrials;

  /** Lowest temperature searched in Kelvin. */
  private static final double MIN_TEMPERATURE = 50.0;

  /** Highest temperature searched in Kelvin. */
  private static final double MAX_TEMPERATURE = 2000.0;

  /** First step away from the start temperature, as a fraction of it. The step doubles until it brackets. */
  private static final double FIRST_BRACKET_STEP = 0.02;

  /** Number of TP flashes spent on trial temperatures in the last run. */
  private int temperatureTrials;

  /**
   * Constructor for PVFflash.
   *
   * @param system the thermodynamic system (pressure must be set)
   * @param vaporFractionSpec target molar vapor fraction (0.0 = bubble point, 1.0 = dew point)
   * @throws IllegalArgumentException if vaporFractionSpec is not in [0, 1]
   */
  public PVFflash(SystemInterface system, double vaporFractionSpec) {
    if (vaporFractionSpec < 0.0 || vaporFractionSpec > 1.0) {
      throw new IllegalArgumentException("Vapor fraction must be between 0.0 and 1.0, got: " + vaporFractionSpec);
    }
    this.system = system;
    this.vaporFractionSpec = vaporFractionSpec;
    this.tpFlash = new TPflash(system);
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    temperatureTrials = 0;
    // First TPflash runs COLD (Wilson K) to avoid bias from stale K-values
    // left by a previous unrelated flash. Warm-start is enabled only for the
    // subsequent inner TPflash iterations within the outer vapor-fraction
    // search (runs dozens of TPflashes at nearby T values).
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      runInternal();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /**
   * Internal implementation of the PVF flash. The public {@link #run()} wraps this method to enable K-value warm-start
   * for the inner TPflash loop.
   */
  private void runInternal() {
    // Handle pure liquid (bubble point) and pure vapor (dew point) as special cases
    if (vaporFractionSpec <= 0.0) {
      runBubblePoint();
      return;
    }
    if (vaporFractionSpec >= 1.0) {
      runDewPoint();
      return;
    }

    // General case: iterate on temperature to match the specified vapor fraction
    // (first TPflash cold, subsequent internal calls warm)
    double start = system.getTemperature();
    warmStartTrials = neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(system);
    double residual = searchTemperature(start);
    if (warmStartTrials && !(Math.abs(residual) < ACCEPTED_RESIDUAL)) {
      // A warm-started trial can miss a phase. Repeat the search with independent flashes.
      warmStartTrials = false;
      residual = searchTemperature(start);
    }
    if (!(Math.abs(residual) < ACCEPTED_RESIDUAL)) {
      logger.warn("PVF flash ended at vapor fraction {} for specification {} at {} K and {} bara",
          residual + vaporFractionSpec, vaporFractionSpec, system.getTemperature(), system.getPressure());
    }
    system.init(2);
  }

  /**
   * Brackets the specified vapor fraction from a start temperature, solves it and leaves the system flashed there.
   *
   * <p>
   * The flash at the start temperature gives one end of the bracket. Flashes far into the single-phase regions cost
   * several times a two-phase flash, so the other end is searched outwards from the start temperature.
   * </p>
   *
   * @param start start temperature in Kelvin
   * @return vapor fraction residual of the final state
   */
  private double searchTemperature(double start) {
    neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
    system.setTemperature(start);
    tpFlash.run();
    double startResidual = currentVaporFraction() - vaporFractionSpec;
    if (Math.abs(startResidual) < tolerance) {
      return startResidual;
    }
    double direction = startResidual > 0.0 ? -1.0 : 1.0;
    double nearT = start;
    double nearF = startResidual;
    double farT = start;
    double farF = startResidual;
    double span = FIRST_BRACKET_STEP * start;
    while (Math.signum(farF) == Math.signum(startResidual) && farT > MIN_TEMPERATURE && farT < MAX_TEMPERATURE) {
      nearT = farT;
      nearF = farF;
      farT = Math.max(MIN_TEMPERATURE, Math.min(MAX_TEMPERATURE, farT + direction * span));
      farF = computeBeta(farT) - vaporFractionSpec;
      span *= 2.0;
    }
    return computeBeta(solveTemperature(nearT, nearF, farT, farF)) - vaporFractionSpec;
  }

  /**
   * Finds the temperature of the specified vapor fraction with Chandrupatla's bracketed method.
   *
   * <p>
   * The vapor fraction is flat outside the two-phase region and steep inside it. Inverse quadratic interpolation is
   * used only where the last three points support it; bisection covers the flat parts and any jump in the vapor
   * fraction. The bracket always shrinks from both sides, so few of the expensive TP flashes are spent.
   * </p>
   *
   * @param tempNear temperature at one end of the bracket in Kelvin
   * @param residualNear vapor fraction residual at {@code tempNear}
   * @param tempFar temperature at the other end of the bracket in Kelvin
   * @param residualFar vapor fraction residual at {@code tempFar}
   * @return temperature in Kelvin with the smallest residual at the end of the search
   */
  private double solveTemperature(double tempNear, double residualNear, double tempFar, double residualFar) {
    double newT = tempFar;
    double newF = residualFar;
    double oppositeT = tempNear;
    double oppositeF = residualNear;
    double step = 0.5;
    for (int iter = 0; iter < maxIterations; iter++) {
      boolean newIsBest = Math.abs(newF) < Math.abs(oppositeF);
      double bestT = newIsBest ? newT : oppositeT;
      double width = Math.abs(oppositeT - newT);
      if (Math.min(Math.abs(newF), Math.abs(oppositeF)) < tolerance || width < TEMPERATURE_RESOLUTION) {
        return bestT;
      }
      // Keep the trial a resolvable distance away from both ends of the bracket.
      double margin = Math.min(0.5, 0.5 * TEMPERATURE_RESOLUTION / width);
      step = Math.max(margin, Math.min(1.0 - margin, step));

      double trialT = newT + step * (oppositeT - newT);
      double trialF = computeBeta(trialT) - vaporFractionSpec;
      double previousT;
      double previousF;
      if (Math.signum(trialF) == Math.signum(newF)) {
        previousT = newT;
        previousF = newF;
      } else {
        previousT = oppositeT;
        previousF = oppositeF;
        oppositeT = newT;
        oppositeF = newF;
      }
      newT = trialT;
      newF = trialF;

      double xi = (newT - oppositeT) / (previousT - oppositeT);
      double phi = (newF - oppositeF) / (previousF - oppositeF);
      if (phi * phi < xi && (1.0 - phi) * (1.0 - phi) < 1.0 - xi) {
        step = newF / (oppositeF - newF) * previousF / (oppositeF - previousF)
            + (previousT - newT) / (oppositeT - newT) * newF / (previousF - newF) * oppositeF / (previousF - oppositeF);
      } else {
        step = 0.5;
      }
    }
    return Math.abs(newF) < Math.abs(oppositeF) ? newT : oppositeT;
  }

  /**
   * Number of trial temperatures flashed in the last run, the start temperature excluded.
   *
   * @return number of TP flashes at trial temperatures, zero for the bubble and dew point limits
   */
  int getTemperatureTrials() {
    return temperatureTrials;
  }

  /**
   * Compute the vapor fraction (beta) at the given temperature.
   *
   * @param temperature temperature in Kelvin
   * @return molar vapor fraction
   */
  private double computeBeta(double temperature) {
    temperatureTrials++;
    // A single-phase state leaves no usable K-values, and starting from them hides the second phase.
    neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(warmStartTrials && system.getNumberOfPhases() > 1);
    system.setTemperature(temperature);
    tpFlash.run();
    return currentVaporFraction();
  }

  /**
   * Vapor fraction of the last flashed state.
   *
   * @return molar vapor fraction, one for a single gas phase and zero for any other single phase
   */
  private double currentVaporFraction() {
    if (system.getNumberOfPhases() == 1) {
      if (system.getPhase(0).getType() == neqsim.thermo.phase.PhaseType.GAS) {
        return 1.0;
      } else {
        return 0.0;
      }
    }

    // getBeta() returns the vapor phase fraction
    return system.getBeta();
  }

  /**
   * Run bubble point temperature flash (vapor fraction = 0).
   */
  private void runBubblePoint() {
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          system);
      ops.bubblePointTemperatureFlash();
    } catch (Exception ex) {
      logger.error("Bubble point flash failed", ex);
    }
  }

  /**
   * Run dew point temperature flash (vapor fraction = 1).
   */
  private void runDewPoint() {
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          system);
      ops.dewPointTemperatureFlash();
    } catch (Exception ex) {
      logger.error("Dew point flash failed", ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}
