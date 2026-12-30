/*
 * PHsolidFlash.java
 *
 * Created on 8. mars 2001, 10:56
 */

package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Find the temperature and the phases, including one pure solid, at a given pressure and total enthalpy.
 *
 * <p>
 * The equilibrium enthalpy never decreases with temperature at constant pressure. The flash therefore first searches in
 * the direction of the enthalpy error until the specified value is enclosed, and then narrows the interval.
 * </p>
 *
 * <p>
 * The enthalpy of a pure component makes a jump on its freezing, sublimation and boiling lines, and most specifications
 * between gas and solid end in that jump. No temperature step can hit such a value. When the interval has closed around
 * a jump, the temperature is that of the phase change and the lever rule on the two enthalpies gives the amount of each
 * phase.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class PHsolidFlash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PHsolidFlash.class);

  /** Accepted enthalpy error, relative to n R T of the start state. About 0.0002 J/mol. */
  private static final double ENTHALPY_TOLERANCE = 1.0e-7;
  /** Smallest enthalpy step, relative to n R T, that is treated as a phase change and not as numerical noise. */
  private static final double MINIMUM_ENTHALPY_JUMP = 1.0e-3;
  /** Relative temperature interval at which the search has reached a jump. */
  private static final double TEMPERATURE_TOLERANCE = 1.0e-10;
  /** Lowest and highest temperature of the search in K. */
  private static final double MINIMUM_TEMPERATURE = 10.0;
  private static final double MAXIMUM_TEMPERATURE = 3000.0;
  /** Smallest and largest first temperature step in K. */
  private static final double MINIMUM_FIRST_STEP = 0.01;
  private static final double MAXIMUM_FIRST_STEP = 10.0;
  /** Upper limit for the iterations of one search. */
  private static final int MAXIMUM_ITERATIONS = 200;

  Flash tpFlash;
  double enthalpyspec = 0.5;

  /**
   * Constructor for PHsolidFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param ent specified total enthalpy in J
   */
  public PHsolidFlash(SystemInterface system, double ent) {
    this.system = system;
    this.tpFlash = new TPflash(this.system, true);
    this.enthalpyspec = ent;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the specified enthalpy is not finite
   * @throws IllegalStateException if no state with the specified enthalpy is found
   */
  @Override
  public void run() {
    if (!Double.isFinite(enthalpyspec)) {
      throw new IllegalArgumentException("PHsolidFlash needs a finite enthalpy, got " + enthalpyspec);
    }
    // First TPflash runs COLD (Wilson K) to avoid bias from stale K-values;
    // warm-start enabled only for subsequent inner iterations (outer loop
    // converges on T via enthalpy residual).
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      solve();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /**
   * Enclose the specified enthalpy between two temperatures and close the interval.
   *
   * @throws IllegalStateException if the specified enthalpy cannot be enclosed or reached
   */
  private void solve() {
    double start = Math.min(Math.max(system.getTemperature(), MINIMUM_TEMPERATURE), MAXIMUM_TEMPERATURE);
    double startError = enthalpyError(start);
    neqsim.thermo.ThermodynamicModelSettings
        .setUseWarmStartKValues(neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(system));
    double energyScale = system.getTotalNumberOfMoles() * neqsim.thermo.ThermodynamicConstantsInterface.R * start;
    double tolerance = ENTHALPY_TOLERANCE * energyScale;
    if (Math.abs(startError) <= tolerance) {
      system.init(3);
      return;
    }

    // Too much enthalpy means that the temperature must go down. The first step follows from the heat capacity.
    double direction = startError > 0.0 ? -1.0 : 1.0;
    double heatCapacity = system.getCp();
    double step = heatCapacity > 0.0 ? 1.1 * Math.abs(startError) / heatCapacity : MAXIMUM_FIRST_STEP;
    step = Math.min(Math.max(step, MINIMUM_FIRST_STEP), MAXIMUM_FIRST_STEP);
    double inner = start;
    double innerError = startError;
    double outer = start;
    double outerError = startError;
    while (outerError * startError > 0.0) {
      if (outer <= MINIMUM_TEMPERATURE && direction < 0.0 || outer >= MAXIMUM_TEMPERATURE && direction > 0.0) {
        throw new IllegalStateException("PHsolidFlash found no temperature between " + MINIMUM_TEMPERATURE + " and "
            + MAXIMUM_TEMPERATURE + " K with enthalpy " + enthalpyspec + " J");
      }
      inner = outer;
      innerError = outerError;
      outer = Math.min(Math.max(outer + direction * step, MINIMUM_TEMPERATURE), MAXIMUM_TEMPERATURE);
      outerError = enthalpyError(outer);
      step *= 2.0;
    }
    if (direction > 0.0) {
      closeInterval(inner, innerError, outer, outerError, tolerance, energyScale);
    } else {
      closeInterval(outer, outerError, inner, innerError, tolerance, energyScale);
    }
  }

  /**
   * Close an interval that encloses the specified enthalpy.
   *
   * <p>
   * Linear interpolation is used where it works. Every third step is a bisection, which bounds the number of steps when
   * the enthalpy is far from linear. A pure component with different phases at the two ends has a jump inside the
   * interval, where interpolation has no meaning, so only bisection is used.
   * </p>
   *
   * @param lowTemperature temperature in K where the enthalpy is too low
   * @param lowError enthalpy error in J at the low temperature, not positive
   * @param highTemperature temperature in K where the enthalpy is too high
   * @param highError enthalpy error in J at the high temperature, not negative
   * @param tolerance accepted enthalpy error in J
   * @param energyScale n R T in J, the scale for the size of a jump
   * @throws IllegalStateException if the enthalpy has a jump that is not the phase change of a pure component
   */
  private void closeInterval(double lowTemperature, double lowError, double highTemperature, double highError,
      double tolerance, double energyScale) {
    boolean pure = system.getNumberOfComponents() == 1;
    double low = lowTemperature;
    double high = highTemperature;
    for (int iteration = 0; iteration < MAXIMUM_ITERATIONS && high - low > TEMPERATURE_TOLERANCE * high; iteration++) {
      double trial = 0.5 * (low + high);
      boolean jumpExpected = pure && highError - lowError > energyScale * 0.5 && high - low < 1.0;
      if (!jumpExpected && iteration % 3 != 2) {
        double interpolated = low - lowError * (high - low) / (highError - lowError);
        if (interpolated > low && interpolated < high) {
          trial = interpolated;
        }
      }
      if (trial <= low || trial >= high) {
        break;
      }
      double error = enthalpyError(trial);
      if (Math.abs(error) <= tolerance) {
        system.init(3);
        return;
      }
      if (error < 0.0) {
        low = trial;
        lowError = error;
      } else {
        high = trial;
        highError = error;
      }
    }
    if (highError - lowError <= MINIMUM_ENTHALPY_JUMP * energyScale) {
      enthalpyError(-lowError < highError ? low : high);
      system.init(3);
      return;
    }
    if (!pure) {
      throw new IllegalStateException(
          "PHsolidFlash: the enthalpy of the mixture jumps from " + (enthalpyspec + lowError) + " to "
              + (enthalpyspec + highError) + " J at " + low + " K and does not reach the specified " + enthalpyspec
              + " J. A missing third fluid phase can give such a jump. "
              + "Use setMultiPhaseCheck(true) for a mixture that can form two liquids");
    }
    splitPureComponent(low, lowError, high, highError);
  }

  /**
   * Set the two phases of a pure component on its phase-change line.
   *
   * <p>
   * With H_low and H_high the enthalpies of the two phases, the fraction of the low-temperature phase is (H_high - H) /
   * (H_high - H_low).
   * </p>
   *
   * @param low temperature in K just below the phase change
   * @param lowError enthalpy error in J of the phase below
   * @param high temperature in K just above the phase change
   * @param highError enthalpy error in J of the phase above
   * @throws IllegalStateException if the two phases do not give the specified enthalpy
   */
  private void splitPureComponent(double low, double lowError, double high, double highError) {
    enthalpyError(low);
    if (system.getPhase(0).getType() != PhaseType.SOLID) {
      solveFluidsOnly();
      return;
    }
    // Leaves the fluid in phase 0. The solid keeps its own storage in slot 3.
    enthalpyError(high);
    double solidFraction = highError / (highError - lowError);
    PhaseInterface solid = system.getPhases()[3];
    solid.getComponent(0).setz(1.0);
    solid.getComponent(0).setx(1.0);
    system.setNumberOfPhases(2);
    system.setPhaseIndex(1, 3);
    system.setPhaseType(1, PhaseType.SOLID);
    system.setBeta(0, 1.0 - solidFraction);
    system.setBeta(1, solidFraction);
    system.init(1);
    system.init(3);
    double error = Math.abs(system.getEnthalpy() - enthalpyspec);
    if (!(error <= 1.0e-5 * (highError - lowError))) {
      throw new IllegalStateException("PHsolidFlash: the fluid and solid at " + system.getTemperature()
          + " K miss the specified enthalpy by " + error + " J");
    }
  }

  /**
   * Solve a specification on the boiling line, where no solid is present, with the ordinary enthalpy flash.
   */
  private void solveFluidsOnly() {
    int components = system.getNumberOfComponents();
    boolean[] selected = new boolean[components];
    for (int i = 0; i < components; i++) {
      selected[i] = system.getPhase(0).getComponent(i).doSolidCheck();
    }
    system.setSolidPhaseCheck(false);
    try {
      new ThermodynamicOperations(system).PHflash(enthalpyspec);
    } finally {
      system.setSolidPhaseCheck(true);
      for (PhaseInterface phase : system.getPhases()) {
        for (int i = 0; phase != null && i < components; i++) {
          phase.getComponent(i).setSolidCheck(selected[i]);
        }
      }
    }
  }

  /**
   * Flash at a trial temperature and compare the enthalpy with the specification.
   *
   * @param temperature trial temperature in K
   * @return enthalpy minus specified enthalpy in J
   * @throws IllegalStateException if the enthalpy is not finite
   */
  private double enthalpyError(double temperature) {
    system.setTemperature(temperature);
    tpFlash.run();
    system.init(2);
    double enthalpy = system.getEnthalpy();
    if (!Double.isFinite(enthalpy)) {
      throw new IllegalStateException("PHsolidFlash got no valid enthalpy at " + temperature + " K");
    }
    logger.debug("PHsolidFlash at {} K: enthalpy error {} J", temperature, enthalpy - enthalpyspec);
    return enthalpy - enthalpyspec;
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}
