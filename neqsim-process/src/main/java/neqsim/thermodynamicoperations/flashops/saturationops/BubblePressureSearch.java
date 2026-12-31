package neqsim.thermodynamicoperations.flashops.saturationops;

import java.util.function.Predicate;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Finds the bubble point pressure of a mixture when successive substitution does not, without needing a start pressure.
 *
 * <p>
 * Close to the critical temperature, gas and liquid roots both exist only in a narrow pressure range. A direct solver
 * that starts outside this range gets two equal phases and stops, although the bubble point exists. This class works
 * from the number of phases instead:
 * </p>
 * <ol>
 * <li>TP flashes on a pressure ladder around the Wilson estimate find a pressure with two phases.</li>
 * <li>The ladder is climbed from there until one phase is left. The upper boundary lies between the last two
 * steps.</li>
 * <li>Bisection narrows this bracket. The gas of the flash next to the boundary is an accurate start for the direct
 * solver, which then gives the pressure with its usual accuracy.</li>
 * </ol>
 *
 * <p>
 * Above the critical temperature the upper boundary is a dew point, where the disappearing phase is the heavy one. That
 * boundary is not returned.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class BubblePressureSearch {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(BubblePressureSearch.class);

  /** Ratio between two pressures on the ladder. */
  private static final double LADDER_RATIO = 1.1;
  /**
   * Ladder steps on each side of the Wilson estimate, a factor of about ten each way. The estimate can be several times
   * too high for a heavy fluid with dissolved nitrogen or methane.
   */
  private static final int LADDER_STEPS = 25;
  /** Highest pressure searched, in bara. Two dense phases at higher pressures are not a gas and a liquid. */
  private static final double MAXIMUM_PRESSURE = 1000.0;
  /** Limit for the search, relative to the highest critical temperature of the components. Mixtures are gases there. */
  private static final double HIGHEST_REDUCED_TEMPERATURE = 1.05;
  /** Density ratio between two single-phase steps that indicates a two-phase region between them. */
  private static final double DENSITY_JUMP = 1.3;
  /** Relative bracket width at which the direct solver is tried for the first time. */
  private static final double FIRST_SOLVE_WIDTH = 0.02;
  /** Reduction of the bracket width between two attempts with the direct solver. */
  private static final double SOLVE_WIDTH_REDUCTION = 0.1;
  /** Relative bracket width at which the search gives up. */
  private static final double PRESSURE_RESOLUTION = 1.0e-5;
  /**
   * Accepted distance above the bracket. Close to the critical point, the TP flash reports one phase already below the
   * bubble point (up to 0.3 per cent below with SRK and 6 per cent with CPA in tests), while the direct solver still
   * converges to equal fugacities.
   */
  private static final double FLASH_BOUNDARY_TOLERANCE = 0.1;
  /** Below this mole fraction, the smaller phase is taken as the one that disappears at the boundary. */
  private static final double DISAPPEARING_FRACTION = 0.1;

  /** Copy of the fluid used for the TP flashes, so that the caller's fluid is not disturbed. */
  private final SystemInterface trial;
  /** Flash operations on the copy. */
  private final ThermodynamicOperations operations;

  /**
   * Create a search at the temperature and composition of a fluid.
   *
   * @param system the fluid, not changed
   */
  BubblePressureSearch(SystemInterface system) {
    this.trial = SaturationTemperatureVerifier.gasLiquidCopy(system);
    this.operations = new ThermodynamicOperations(trial);
    // The feed composition is only known after this initialization.
    trial.init(0);
  }

  /**
   * Find the bubble point.
   *
   * @param directSolver solves the caller's fluid from the pressure and K-values of the given two-phase state, and
   * returns true when it converged to two different phases
   * @param system the caller's fluid; left at the bubble point on success
   * @return true when the fluid is left at the bubble point, false when none was found
   */
  boolean solve(SystemInterface system, Predicate<SystemInterface> directSolver) {
    double twoPhases = findTwoPhasePressure();
    if (!Double.isFinite(twoPhases)) {
      return false;
    }
    double onePhase = climbToOnePhase(twoPhases);
    return Double.isFinite(onePhase) && refine(twoPhases, onePhase, system, directSolver);
  }

  /**
   * Search outwards from the Wilson estimate for a pressure where the fluid splits in gas and liquid.
   *
   * <p>
   * The two-phase region of a nearly pure fluid can be thinner than one step. The density then jumps from gas to liquid
   * between two single-phase steps, and the interval with the jump is searched more closely.
   * </p>
   *
   * @return pressure in bara, or NaN when none was found
   */
  private double findTwoPhasePressure() {
    double estimate = WilsonSaturationEstimate.bubblePressure(trial);
    if (!Double.isFinite(estimate) || estimate <= 0.0 || isFarAboveCritical()) {
      return Double.NaN;
    }
    double upper = Math.min(estimate, MAXIMUM_PRESSURE);
    double lower = upper;
    if (countPhases(upper) == 2) {
      return upper;
    }
    double upperDensity = trialDensity();
    double lowerDensity = upperDensity;
    for (int step = 0; step < LADDER_STEPS; step++) {
      double next = upper * LADDER_RATIO;
      if (next <= MAXIMUM_PRESSURE) {
        if (countPhases(next) == 2) {
          return next;
        }
        double density = trialDensity();
        double found = searchDensityJump(upper, upperDensity, next, density);
        if (Double.isFinite(found)) {
          return found;
        }
        upper = next;
        upperDensity = density;
      }
      next = lower / LADDER_RATIO;
      if (countPhases(next) == 2) {
        return next;
      }
      double density = trialDensity();
      double found = searchDensityJump(next, density, lower, lowerDensity);
      if (Double.isFinite(found)) {
        return found;
      }
      lower = next;
      lowerDensity = density;
    }
    return Double.NaN;
  }

  /**
   * Bisect towards a density jump between two single-phase pressures until two phases are found.
   *
   * <p>
   * In a fluid without a phase change, the density difference shrinks with the interval and the search stops. A real
   * jump remains.
   * </p>
   *
   * @param lowPressure lower pressure in bara
   * @param lowDensity density at the lower pressure
   * @param highPressure higher pressure in bara
   * @param highDensity density at the higher pressure
   * @return pressure with two phases in bara, or NaN when the density changes smoothly
   */
  private double searchDensityJump(double lowPressure, double lowDensity, double highPressure, double highDensity) {
    double low = lowPressure;
    double high = highPressure;
    double gas = lowDensity;
    double liquid = highDensity;
    // The negated comparison also stops for a density that is not a number after a failed flash.
    while (!(liquid <= DENSITY_JUMP * gas) && high - low > PRESSURE_RESOLUTION * high) {
      double middle = 0.5 * (low + high);
      int phases = countPhases(middle);
      if (phases == 2) {
        return middle;
      }
      double density = trialDensity();
      if (phases != 1 || !Double.isFinite(density)) {
        return Double.NaN;
      }
      if (density > Math.sqrt(gas * liquid)) {
        high = middle;
        liquid = density;
      } else {
        low = middle;
        gas = density;
      }
    }
    return Double.NaN;
  }

  /**
   * Raise the pressure from a two-phase state until one phase is left.
   *
   * @param twoPhasePressure pressure with two phases, in bara
   * @return pressure with one phase in bara, or NaN when none was found
   */
  private double climbToOnePhase(double twoPhasePressure) {
    double pressure = twoPhasePressure;
    int phases = 2;
    while (phases == 2 && pressure < MAXIMUM_PRESSURE) {
      pressure *= LADDER_RATIO;
      phases = countPhases(pressure);
    }
    return phases == 1 ? pressure : Double.NaN;
  }

  /**
   * Narrow the bracket around the upper boundary and solve the bubble point from its two-phase side.
   *
   * @param twoPhasePressure pressure with two phases, in bara
   * @param onePhasePressure higher pressure with one phase, in bara
   * @param system the caller's fluid
   * @param directSolver solver for the caller's fluid, see {@link #solve(SystemInterface, Predicate)}
   * @return true when the caller's fluid is left at the bubble point
   */
  private boolean refine(double twoPhasePressure, double onePhasePressure, SystemInterface system,
      Predicate<SystemInterface> directSolver) {
    double twoPhases = twoPhasePressure;
    double onePhase = onePhasePressure;
    double solveWidth = FIRST_SOLVE_WIDTH;
    while (onePhase - twoPhases > PRESSURE_RESOLUTION * onePhase) {
      if (onePhase - twoPhases < solveWidth * onePhase) {
        if (countPhases(twoPhases) != 2 || isDewPointSide()) {
          return false;
        }
        solveWidth *= SOLVE_WIDTH_REDUCTION;
        if (directSolver.test(trial) && isInside(system, twoPhases, onePhase)) {
          return true;
        }
      }
      double middle = 0.5 * (twoPhases + onePhase);
      int phases = countPhases(middle);
      if (phases == 2) {
        twoPhases = middle;
      } else if (phases == 1) {
        onePhase = middle;
      } else {
        return false;
      }
    }
    return false;
  }

  /**
   * Check an answer of the direct solver against the bracket from the TP flashes.
   *
   * @param system fluid with gas as phase 0 and liquid as phase 1
   * @param twoPhases lower end of the bracket in bara
   * @param onePhase upper end of the bracket in bara
   * @return true when the pressure is in the bracket and the new phase is the lighter one
   */
  private static boolean isInside(SystemInterface system, double twoPhases, double onePhase) {
    double pressure = system.getPressure();
    return pressure > twoPhases * (1.0 - PRESSURE_RESOLUTION) && pressure < onePhase * (1.0 + FLASH_BOUNDARY_TOLERANCE)
        && SaturationTemperatureVerifier.massDensity(system.getPhase(0)) < SaturationTemperatureVerifier
            .massDensity(system.getPhase(1));
  }

  /**
   * Tell whether the two-phase state in the trial fluid clearly belongs to a dew point.
   *
   * @return true when the phase that is about to disappear is the heavy one
   */
  private boolean isDewPointSide() {
    int smaller = trial.getBeta(0) < trial.getBeta(1) ? 0 : 1;
    return trial.getBeta(smaller) < DISAPPEARING_FRACTION && SaturationTemperatureVerifier
        .massDensity(trial.getPhase(smaller)) > SaturationTemperatureVerifier.massDensity(trial.getPhase(1 - smaller));
  }

  /**
   * Tell whether the temperature is so high that a search is a waste of time.
   *
   * @return true when every component is clearly above its critical temperature
   */
  private boolean isFarAboveCritical() {
    double highestCritical = 0.0;
    for (int i = 0; i < trial.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface component = trial.getPhase(0).getComponent(i);
      if (component.getz() > 0.0) {
        highestCritical = Math.max(highestCritical, component.getTC());
      }
    }
    return trial.getTemperature() > HIGHEST_REDUCED_TEMPERATURE * highestCritical;
  }

  /**
   * Get the density of the trial fluid when it is one phase.
   *
   * @return density for comparison only, or NaN when the last flash failed
   */
  private double trialDensity() {
    return trial.getNumberOfPhases() == 1 ? SaturationTemperatureVerifier.massDensity(trial.getPhase(0)) : Double.NaN;
  }

  /**
   * Count the phases at a pressure with a TP flash.
   *
   * @param pressure pressure in bara
   * @return number of phases, or -1 when the flash fails
   */
  private int countPhases(double pressure) {
    try {
      trial.setPressure(pressure);
      operations.TPflashForModel();
      return trial.getNumberOfPhases();
    } catch (RuntimeException ex) {
      logger.debug("TP flash failed at {} bara while searching for a bubble point", pressure, ex);
      return -1;
    }
  }
}
