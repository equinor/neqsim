package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Find the temperature and the phases, including one pure solid, at a given pressure and total enthalpy or entropy.
 *
 * <p>
 * At constant pressure the enthalpy and the entropy of the stable state never decrease with temperature. The search
 * therefore first goes in the direction of the error until the specified value is enclosed, and then narrows the
 * interval. Subclasses name the property and give its value, its slope and its scale.
 * </p>
 *
 * <p>
 * Both properties of a pure component make a jump on its freezing, sublimation and boiling lines, and most
 * specifications between gas and solid end in that jump. No temperature step can hit such a value. When the interval
 * has closed around a jump, the temperature is that of the phase change and the lever rule on the two values gives the
 * amount of each phase.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
abstract class SolidSpecificationFlash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static final Logger logger = LogManager.getLogger(SolidSpecificationFlash.class);

  /** Smallest step, relative to the scale, that is treated as a phase change and not as numerical noise. */
  private static final double MINIMUM_JUMP = 1.0e-3;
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

  private final Flash tpFlash;
  /** Specified total value in the unit of the property. */
  final double specification;
  /** Accepted error relative to the scale. */
  private final double relativeTolerance;

  /**
   * Create a flash for one specified value.
   *
   * @param system fluid with the solid check on
   * @param specification specified total value in the unit of the property
   * @param relativeTolerance accepted error divided by {@link #scale(double)}
   */
  SolidSpecificationFlash(SystemInterface system, double specification, double relativeTolerance) {
    this.system = system;
    this.tpFlash = new TPflash(this.system, true);
    this.specification = specification;
    this.relativeTolerance = relativeTolerance;
  }

  /**
   * Name the specified property for messages.
   *
   * @return property name, for example enthalpy
   */
  abstract String propertyName();

  /**
   * Name the unit of the specified property for messages.
   *
   * @return unit of the total value
   */
  abstract String unit();

  /**
   * Read the specified property of the fluid.
   *
   * @return total value for the current, initialized state
   */
  abstract double propertyValue();

  /**
   * Estimate how fast the property changes with temperature while the phases stay the same.
   *
   * @return slope per K for the current, initialized state
   */
  abstract double temperatureSlope();

  /**
   * Give the size that errors and jumps are compared with.
   *
   * @param temperature start temperature in K
   * @return n R T for an enthalpy and n R for an entropy
   */
  abstract double scale(double temperature);

  /**
   * Solve the specification with the ordinary flash, while the solid check is off.
   *
   * @param operations operations on the fluid of this flash
   */
  abstract void runFluidFlash(ThermodynamicOperations operations);

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the specified value is not finite
   * @throws IllegalStateException if no state with the specified value is found
   */
  @Override
  public void run() {
    if (!Double.isFinite(specification)) {
      throw new IllegalArgumentException(
          getClass().getSimpleName() + " needs a finite " + propertyName() + ", got " + specification);
    }
    // First TPflash runs COLD (Wilson K) to avoid bias from stale K-values;
    // warm-start enabled only for subsequent inner iterations (outer loop
    // converges on T via the residual of the property).
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      solve();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /**
   * Enclose the specified value between two temperatures and close the interval.
   *
   * @throws IllegalStateException if the specified value cannot be enclosed or reached
   */
  private void solve() {
    double start = Math.min(Math.max(system.getTemperature(), MINIMUM_TEMPERATURE), MAXIMUM_TEMPERATURE);
    double startError = errorAt(start);
    neqsim.thermo.ThermodynamicModelSettings
        .setUseWarmStartKValues(neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(system));
    double scale = scale(start);
    double tolerance = relativeTolerance * scale;
    if (Math.abs(startError) <= tolerance) {
      system.init(3);
      return;
    }

    // A value that is too high means that the temperature must go down. The slope gives the first step.
    double direction = startError > 0.0 ? -1.0 : 1.0;
    double slope = temperatureSlope();
    double step = slope > 0.0 ? 1.1 * Math.abs(startError) / slope : MAXIMUM_FIRST_STEP;
    step = Math.min(Math.max(step, MINIMUM_FIRST_STEP), MAXIMUM_FIRST_STEP);
    double inner = start;
    double innerError = startError;
    double outer = start;
    double outerError = startError;
    while (outerError * startError > 0.0) {
      if (outer <= MINIMUM_TEMPERATURE && direction < 0.0 || outer >= MAXIMUM_TEMPERATURE && direction > 0.0) {
        throw new IllegalStateException(
            getClass().getSimpleName() + " found no temperature between " + MINIMUM_TEMPERATURE + " and "
                + MAXIMUM_TEMPERATURE + " K with " + propertyName() + " " + specification + " " + unit());
      }
      inner = outer;
      innerError = outerError;
      outer = Math.min(Math.max(outer + direction * step, MINIMUM_TEMPERATURE), MAXIMUM_TEMPERATURE);
      outerError = errorAt(outer);
      step *= 2.0;
    }
    if (direction > 0.0) {
      closeInterval(inner, innerError, outer, outerError, tolerance, scale);
    } else {
      closeInterval(outer, outerError, inner, innerError, tolerance, scale);
    }
  }

  /**
   * Close an interval that encloses the specified value.
   *
   * <p>
   * Linear interpolation is used where it works. Every third step is a bisection, which bounds the number of steps when
   * the property is far from linear. A pure component with different phases at the two ends has a jump inside the
   * interval, where interpolation has no meaning, so only bisection is used.
   * </p>
   *
   * @param lowTemperature temperature in K where the value is too low
   * @param lowError error at the low temperature, not positive
   * @param highTemperature temperature in K where the value is too high
   * @param highError error at the high temperature, not negative
   * @param tolerance accepted error
   * @param scale size that a jump is compared with
   * @throws IllegalStateException if the property has a jump that is not the phase change of a pure component
   */
  private void closeInterval(double lowTemperature, double lowError, double highTemperature, double highError,
      double tolerance, double scale) {
    boolean pure = system.getNumberOfComponents() == 1;
    double low = lowTemperature;
    double high = highTemperature;
    for (int iteration = 0; iteration < MAXIMUM_ITERATIONS && high - low > TEMPERATURE_TOLERANCE * high; iteration++) {
      double trial = 0.5 * (low + high);
      boolean jumpExpected = pure && highError - lowError > scale * 0.5 && high - low < 1.0;
      if (!jumpExpected && iteration % 3 != 2) {
        double interpolated = low - lowError * (high - low) / (highError - lowError);
        if (interpolated > low && interpolated < high) {
          trial = interpolated;
        }
      }
      if (trial <= low || trial >= high) {
        break;
      }
      double error = errorAt(trial);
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
    if (highError - lowError <= MINIMUM_JUMP * scale) {
      errorAt(-lowError < highError ? low : high);
      system.init(3);
      return;
    }
    if (!pure) {
      throw new IllegalStateException(getClass().getSimpleName() + ": the " + propertyName()
          + " of the mixture jumps from " + (specification + lowError) + " to " + (specification + highError) + " "
          + unit() + " at " + low + " K and does not reach the specified " + specification + " " + unit()
          + ". A missing third fluid phase can give such a jump. "
          + "Use setMultiPhaseCheck(true) for a mixture that can form two liquids");
    }
    splitPureComponent(low, lowError, high, highError);
  }

  /**
   * Set the two phases of a pure component on its phase-change line.
   *
   * <p>
   * With V_low and V_high the values of the two phases, the fraction of the low-temperature phase is (V_high - V) /
   * (V_high - V_low).
   * </p>
   *
   * @param low temperature in K just below the phase change
   * @param lowError error of the phase below
   * @param high temperature in K just above the phase change
   * @param highError error of the phase above
   * @throws IllegalStateException if the two phases do not give the specified value
   */
  private void splitPureComponent(double low, double lowError, double high, double highError) {
    errorAt(low);
    if (system.getPhase(0).getType() != PhaseType.SOLID) {
      // The jump is on the boiling line, where no solid is present.
      solveFluidsOnly();
      return;
    }
    // Leaves the fluid in phase 0. The solid keeps its own storage in slot 3.
    errorAt(high);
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
    double error = Math.abs(propertyValue() - specification);
    if (!(error <= 1.0e-5 * (highError - lowError))) {
      throw new IllegalStateException(getClass().getSimpleName() + ": the fluid and solid at " + system.getTemperature()
          + " K miss the specified " + propertyName() + " by " + error + " " + unit());
    }
  }

  /**
   * Solve the specification with the ordinary flash, which has no solid, and keep the selection of possible solids.
   */
  final void solveFluidsOnly() {
    int components = system.getNumberOfComponents();
    boolean[] selected = new boolean[components];
    for (int i = 0; i < components; i++) {
      selected[i] = system.getPhase(0).getComponent(i).doSolidCheck();
    }
    system.setSolidPhaseCheck(false);
    try {
      runFluidFlash(new ThermodynamicOperations(system));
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
   * Flash at a trial temperature and compare the property with the specification.
   *
   * @param temperature trial temperature in K
   * @return value minus specified value
   * @throws IllegalStateException if the value is not finite
   */
  private double errorAt(double temperature) {
    system.setTemperature(temperature);
    tpFlash.run();
    system.init(2);
    double value = propertyValue();
    if (!Double.isFinite(value)) {
      throw new IllegalStateException(
          getClass().getSimpleName() + " got no valid " + propertyName() + " at " + temperature + " K");
    }
    logger.debug("{} error {} {} at {} K", propertyName(), value - specification, unit(), temperature);
    return value - specification;
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}
