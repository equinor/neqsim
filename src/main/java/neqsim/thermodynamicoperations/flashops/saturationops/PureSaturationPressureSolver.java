package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseCSPsrkEos;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Finds the saturation pressure of a pure component for any equation of state.
 *
 * <p>
 * At saturation the equation of state has a vapor and a liquid density root with the same fugacity. Outside a limited
 * pressure range it has only one root, and then both phases are identical. Their fugacities are equal there too, so
 * equal fugacity alone does not prove saturation. The solver therefore keeps a pressure bracket and uses each trial
 * pressure in one of two ways:
 * </p>
 * <ul>
 * <li>Two roots: the phase with the lowest fugacity tells on which side of saturation the trial is. The slope of
 * ln(phiL/phiV) against ln(P) is ZL - ZV, which gives a Newton step.</li>
 * <li>One root: a dilute root means that the pressure is too low for a liquid, a dense root that it is too high for a
 * vapor. The bracket is tightened, but the trial is never accepted as a solution.</li>
 * </ul>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class PureSaturationPressureSolver {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PureSaturationPressureSolver.class);
  /** Largest number of trial pressures per attempt. Bisection alone needs about 50. */
  private static final int MAX_TRIALS = 100;
  /** Relative volume difference below which two roots are treated as the same root. */
  private static final double DISTINCT_ROOT_TOLERANCE = 1.0e-4;
  /** Difference in log fugacity at which the iteration stops. It equals the relative error in pressure. */
  private static final double FUGACITY_TARGET = 1.0e-10;
  /**
   * Largest accepted difference in log fugacity. SAFT models solve the vapor density to between 1e-7 and 3e-6 only, so
   * the target above is not always within reach.
   */
  private static final double FUGACITY_LIMIT = 1.0e-5;
  /** Number of further trials spent on reaching the target after the limit is satisfied. */
  private static final int POLISHING_TRIALS = 4;
  /** Largest accepted relative volume error of a root in the pressure equation. */
  private static final double VOLUME_ERROR_LIMIT = 1.0e-3;
  /**
   * Critical compressibility factors used to call a single root dilute or dense, one for each attempt. The first works
   * except close to the critical point, where the dividing volume must be near that of the equation of state itself:
   * 0.333 for SRK, 0.307 for PR, 0.23 to 0.29 for reference equations.
   */
  private static final double[] CRITICAL_COMPRESSIBILITIES = {0.3, 0.335, 0.27, 0.235};
  /**
   * First trial pressure relative to the Wilson estimate, one for each attempt. Density solvers that start from their
   * previous volume can miss a root, and another path then normally finds it.
   */
  private static final double[] START_FACTORS = {1.0, 1.05, 0.8, 0.95};

  /** Pure fluid with the vapor in phase 0 and the liquid in phase 1. */
  private final SystemInterface system;
  /** Compressibility factor of the vapor root at the last trial. */
  private double vaporCompressibility;
  /** Compressibility factor of the liquid root at the last trial. */
  private double liquidCompressibility;
  /** Log of liquid over vapor fugacity coefficient at the last trial. */
  private double fugacityDifference;
  /** Whether the last trial gave a separate vapor and liquid root. */
  private boolean distinctRoots;
  /** Molar volume of the only root at the last trial, in the units of getMolarVolume(). */
  private double singleRootVolume;

  /**
   * Creates a solver for one pure fluid.
   *
   * @param system pure fluid with two initialized phases at the temperature of interest
   */
  PureSaturationPressureSolver(SystemInterface system) {
    this.system = system;
  }

  /**
   * Solves for equal fugacity of two distinct density roots.
   *
   * <p>
   * On success the fluid is initialized at the saturation pressure. On failure it has its original pressure, so that a
   * trial value cannot be mistaken for a result.
   * </p>
   *
   * @return true when the fluid is at its saturation pressure, false when no such pressure was found
   */
  boolean solve() {
    double originalPressure = system.getPressure();
    double estimate = WilsonSaturationEstimate.bubblePressure(system);
    ComponentInterface component = system.getPhase(0).getComponent(0);
    // R T / P has units J/(mol bar) = 1e-5 m3/mol, which is the unit used by getMolarVolume().
    double idealCriticalVolume = ThermodynamicConstantsInterface.R * component.getTC() / component.getPC();
    if (Double.isFinite(estimate) && estimate > 0.0) {
      for (int attempt = 0; attempt < START_FACTORS.length; attempt++) {
        try {
          if (solve(START_FACTORS[attempt] * estimate, CRITICAL_COMPRESSIBILITIES[attempt] * idealCriticalVolume)) {
            return true;
          }
        } catch (RuntimeException ex) {
          // A density solver that gives up at one trial pressure does not rule out a solution by another path.
          logger.debug("saturation attempt {} stopped in the density solver", attempt, ex);
        }
      }
    }
    system.setPressure(originalPressure);
    return false;
  }

  /**
   * Runs the bracketed Newton iteration once.
   *
   * @param firstPressure first trial pressure in bara
   * @param dividingVolume molar volume that separates dilute from dense single roots, in the units of getMolarVolume()
   * @return true when the last trial is a saturation pressure
   */
  private boolean solve(double firstPressure, double dividingVolume) {
    double pressure = firstPressure;
    double low = 0.0;
    double high = Double.POSITIVE_INFINITY;
    int trialsWithinLimit = 0;
    for (int trial = 0; trial < MAX_TRIALS; trial++) {
      evaluate(pressure);
      if (isSaturated()) {
        trialsWithinLimit++;
        if (Math.abs(fugacityDifference) <= FUGACITY_TARGET || trialsWithinLimit > POLISHING_TRIALS) {
          return true;
        }
      }
      boolean belowSaturation = distinctRoots ? fugacityDifference > 0.0 : singleRootVolume > dividingVolume;
      if (belowSaturation) {
        low = pressure;
      } else {
        high = pressure;
      }
      if (Double.isFinite(high) && high - low <= 1.0e-14 * high) {
        break;
      }
      double next = middle(low, high);
      if (distinctRoots) {
        double newton = pressure * Math.exp(fugacityDifference / (vaporCompressibility - liquidCompressibility));
        next = newton > low && newton < high ? newton : next;
      }
      pressure = next;
    }
    return isSaturated();
  }

  /**
   * Splits the bracket on a logarithmic scale, or moves away from the only known end.
   *
   * @param low highest pressure known to be below saturation, or zero
   * @param high lowest pressure known to be above saturation, or infinity
   * @return next trial pressure in bara
   */
  private static double middle(double low, double high) {
    if (low == 0.0) {
      return 0.5 * high;
    }
    return Double.isInfinite(high) ? 2.0 * low : Math.sqrt(low) * Math.sqrt(high);
  }

  /**
   * Calculates the density roots of both phases and compares their fugacities.
   *
   * @param pressure trial pressure in bara
   */
  private void evaluate(double pressure) {
    system.setPressure(pressure);
    system.init(1);
    PhaseInterface vapor = system.getPhase(0);
    PhaseInterface liquid = system.getPhase(1);
    double scale = pressure / (ThermodynamicConstantsInterface.R * system.getTemperature());
    vaporCompressibility = scale * vapor.getMolarVolume();
    liquidCompressibility = scale * liquid.getMolarVolume();
    fugacityDifference = liquid.getComponent(0).getLogFugacityCoefficient()
        - vapor.getComponent(0).getLogFugacityCoefficient();
    boolean vaporIsRoot = isStableRoot(vapor);
    distinctRoots = vaporIsRoot && isStableRoot(liquid) && liquidCompressibility > 0.0
        && Double.isFinite(vaporCompressibility) && Double.isFinite(fugacityDifference)
        && vaporCompressibility > liquidCompressibility * (1.0 + DISTINCT_ROOT_TOLERANCE);
    // When a phase does not exist, some density solvers return a volume that is not a root. Use the other phase then.
    singleRootVolume = vaporIsRoot ? vapor.getMolarVolume() : liquid.getMolarVolume();
  }

  /**
   * Tells whether the last trial was a saturation pressure.
   *
   * @return true for separate roots with equal fugacity
   */
  private boolean isSaturated() {
    return distinctRoots && Math.abs(fugacityDifference) <= FUGACITY_LIMIT;
  }

  /**
   * Checks that the density of a phase satisfies the pressure equation and is mechanically stable.
   *
   * <p>
   * The pressure residual is divided by the slope of the isotherm, because a liquid is so stiff that round-off in its
   * volume alone gives a large residual relative to a low vapor pressure. The corresponding-states model takes its
   * volume from a reference fluid, so its own cubic pressure equation is no check of that volume.
   * </p>
   *
   * @param phase phase to check
   * @return true for a stable root, and for models where the check does not apply
   */
  private static boolean isStableRoot(PhaseInterface phase) {
    if (!(phase instanceof PhaseEosInterface) || phase instanceof PhaseCSPsrkEos) {
      return true;
    }
    PhaseEosInterface equation = (PhaseEosInterface) phase;
    double slope = equation.calcPressuredV();
    double volumeError = (equation.calcPressure() - phase.getPressure()) / (slope * phase.getVolume());
    return slope < 0.0 && Math.abs(volumeError) <= VOLUME_ERROR_LIMIT;
  }
}
