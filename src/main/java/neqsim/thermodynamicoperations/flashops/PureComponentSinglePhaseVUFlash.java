package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;

/**
 * Finds the pressure and temperature of a pure fluid in one phase at a given volume and internal energy.
 *
 * <p>
 * Newton iteration on pressure and temperature together. The wanted volume tells whether the fluid is dense or
 * gas-like, and all trials use that root of the equation of state, also where it is not the stable one. Volume and
 * energy then vary smoothly, while a flash at every trial would jump between gas and liquid at the saturation line. The
 * derivatives are exact:
 * </p>
 * <ul>
 * <li>{@code (dU/dT)_P = Cp - P (dV/dT)_P}</li>
 * <li>{@code (dU/dP)_T = -T (dV/dT)_P - P (dV/dP)_T}</li>
 * </ul>
 *
 * <p>
 * A step is halved until it brings the state closer to the specification. The final state must survive an ordinary TP
 * flash, which selects the stable phase. This fails when the wanted state is boiling, and the solver then returns
 * {@code false}, so that the caller can look on the saturation line instead.
 * </p>
 */
final class PureComponentSinglePhaseVUFlash {
  private static final Logger logger = LogManager.getLogger(PureComponentSinglePhaseVUFlash.class);
  /** Position of the gas root after the phases have been initialized with {@code init(0)}. */
  private static final int GAS_ROOT = 0;
  /** Position of the liquid root after the phases have been initialized with {@code init(0)}. */
  private static final int LIQUID_ROOT = 1;
  private static final int MAXIMUM_ITERATIONS = 40;
  private static final int MAXIMUM_STEP_HALVINGS = 6;
  /** Residual where the search ends. One last full step follows. */
  private static final double CONVERGED_RESIDUAL = 1.0e-10;
  private static final double MINIMUM_PRESSURE = 1.0e-6; // bara
  private static final double MAXIMUM_PRESSURE = 1.0e4; // bara
  private static final double MINIMUM_TEMPERATURE = 10.0; // K
  private static final double MAXIMUM_TEMPERATURE = 5000.0; // K
  /** Largest relative change of the temperature in one step. */
  private static final double MAXIMUM_TEMPERATURE_CHANGE = 0.2;
  /** Largest factor for a pressure reduction in one step. */
  private static final double MAXIMUM_PRESSURE_FACTOR = 5.0;

  private final SystemInterface system;
  private final PureComponentVUSpecification specification;
  private final int rootIndex;

  /**
   * Create the solver.
   *
   * @param system pure-component system, used as the starting point and changed to the solution
   * @param specification wanted volume and internal energy
   */
  PureComponentSinglePhaseVUFlash(SystemInterface system, PureComponentVUSpecification specification) {
    this.system = system;
    this.specification = specification;
    this.rootIndex = specification.isDense(system) ? LIQUID_ROOT : GAS_ROOT;
  }

  /**
   * Solve from the present pressure and temperature.
   *
   * @return {@code true} when the system holds a one-phase state with the wanted volume and energy. When {@code false},
   * the pressure and temperature of the system are arbitrary.
   */
  boolean solve() {
    try {
      evaluateRoot(system.getPressure(), system.getTemperature());
      double residual = specification.residual(system);
      for (int iteration = 0; iteration < MAXIMUM_ITERATIONS && residual > CONVERGED_RESIDUAL; iteration++) {
        double improvedResidual = takeNewtonStep(residual, MAXIMUM_STEP_HALVINGS);
        if (!(improvedResidual < residual)) {
          break;
        }
        residual = improvedResidual;
      }
      if (residual <= CONVERGED_RESIDUAL) {
        // Close to the solution each step doubles the number of correct digits. One more step reaches the rounding
        // error, which keeps the mass and energy balance of a long transient closed.
        takeNewtonStep(residual, 0);
      }
      return specification.isMetBy(system) && isStable();
    } catch (RuntimeException exception) {
      logger.debug("Single-phase VU iteration of a pure component failed", exception);
      return false;
    }
  }

  /**
   * Take one Newton step, shortened until the residual falls.
   *
   * @param residual residual of the state in the system
   * @param maximumHalvings how many times the step may be halved
   * @return residual of the new state, or the old residual when no step along this direction helps. The system is then
   * back at the old pressure and temperature.
   */
  private double takeNewtonStep(double residual, int maximumHalvings) {
    double pressure = system.getPressure();
    double temperature = system.getTemperature();
    double[] step = newtonStep();
    if (step == null) {
      return residual;
    }
    double scale = Math.min(1.0, MAXIMUM_TEMPERATURE_CHANGE * temperature / Math.abs(step[1]));
    for (int halving = 0; halving <= maximumHalvings; halving++) {
      // The pressure is limited on its own. The volume of a liquid says little about the pressure, so the first
      // pressure steps are often far too long although the temperature step is good.
      double trialPressure = Math.min(MAXIMUM_PRESSURE,
          Math.max(Math.max(MINIMUM_PRESSURE, pressure / MAXIMUM_PRESSURE_FACTOR), pressure + scale * step[0]));
      double trialTemperature = Math.min(MAXIMUM_TEMPERATURE,
          Math.max(MINIMUM_TEMPERATURE, temperature + scale * step[1]));
      evaluateRoot(trialPressure, trialTemperature);
      double trialResidual = specification.residual(system);
      if (trialResidual < residual) {
        return trialResidual;
      }
      scale *= 0.5;
    }
    evaluateRoot(pressure, temperature);
    return residual;
  }

  /**
   * Solve the two linear equations for the change of pressure and temperature.
   *
   * @return change of pressure in bara and temperature in K, or {@code null} when the equations are singular
   */
  private double[] newtonStep() {
    double pressure = system.getPressure();
    double temperature = system.getTemperature();
    double volumeByPressure = system.getdVdPtn();
    double volumeByTemperature = system.getdVdTpn();
    double energyByPressure = -temperature * volumeByTemperature - pressure * volumeByPressure;
    double energyByTemperature = system.getCp() - pressure * volumeByTemperature;
    double volumeGap = specification.getVolume() - system.getVolume();
    double energyGap = specification.getInternalEnergy() - system.getInternalEnergy();
    double determinant = volumeByPressure * energyByTemperature - volumeByTemperature * energyByPressure;
    double pressureStep = (volumeGap * energyByTemperature - volumeByTemperature * energyGap) / determinant;
    double temperatureStep = (volumeByPressure * energyGap - energyByPressure * volumeGap) / determinant;
    if (!Double.isFinite(pressureStep) || !Double.isFinite(temperatureStep)) {
      return null;
    }
    return new double[] {pressureStep, temperatureStep};
  }

  /**
   * Calculate the chosen root at a pressure and temperature, whether it is stable or not.
   *
   * @param pressure pressure in bara
   * @param temperature temperature in K
   */
  private void evaluateRoot(double pressure, double temperature) {
    system.setPressure(pressure);
    system.setTemperature(temperature);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseIndex(0, rootIndex);
    system.init(2);
  }

  /**
   * Flash the solution at its pressure and temperature to see whether the stable phase has the wanted volume and
   * energy.
   *
   * @return {@code true} when the solution is stable. The system then holds the flashed state.
   */
  private boolean isStable() {
    new TPflash(system).run();
    system.init(2);
    return system.getNumberOfPhases() == 1 && specification.isMetBy(system);
  }
}
