package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.exception.IsNaNException;

/**
 * Finds the state of a boiling pure fluid at given temperature and volume.
 *
 * <p>
 * A pure fluid that boils has the same pressure for every gas fraction. A search in pressure can therefore not find the
 * state: the volume jumps from liquid to gas at the vapour pressure. The order is turned around here. The vapour
 * pressure follows from the temperature alone, and gives the volumes of saturated liquid and saturated gas. When the
 * wanted volume is between them, the gas fraction follows directly from the volume:
 * </p>
 *
 * <pre>
 * gas fraction = (volume - liquid volume) / (gas volume - liquid volume)
 * </pre>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
final class PureComponentBoilingTVFlash {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PureComponentBoilingTVFlash.class);
  /** Phase slot of the gas. */
  private static final int GAS = 0;
  /** Phase slot of the liquid. */
  private static final int LIQUID = 1;
  /** Largest number of trial pressures in the search for the vapour pressure. */
  private static final int MAXIMUM_ITERATIONS = 100;
  /** Difference between the logarithms of the two fugacity coefficients that ends the search. */
  private static final double CONVERGED_FUGACITY_GAP = 1.0e-13;
  /** Largest such difference in an accepted result. Rounding can stop the search above the wanted value. */
  private static final double ACCEPTED_FUGACITY_GAP = 1.0e-9;
  /** Largest change of the logarithm of the pressure in one step. */
  private static final double MAXIMUM_LOG_PRESSURE_STEP = 1.0;
  /** Relative volume difference below which the two phases are the same root of the equation of state. */
  private static final double SAME_ROOT_TOLERANCE = 1.0e-7;
  /** Highest temperature to try, relative to the critical temperature. Some models boil a little above the real one. */
  private static final double MAXIMUM_REDUCED_TEMPERATURE = 1.1;
  /** Typical critical compressibility. It only separates gas-like from liquid-like volumes. */
  private static final double TYPICAL_CRITICAL_COMPRESSIBILITY = 0.3;

  /** System to solve. */
  private final SystemInterface system;
  /** Wanted total volume in internal units (1e-5 m3). */
  private final double targetVolume;

  /**
   * Creates the solver.
   *
   * @param system fluid at the wanted temperature
   * @param targetVolume wanted total volume in internal units (1e-5 m3)
   */
  PureComponentBoilingTVFlash(SystemInterface system, double targetVolume) {
    this.system = system;
    this.targetVolume = targetVolume;
  }

  /**
   * Solves and applies the boiling state.
   *
   * @return {@code true} when the system now holds gas and liquid with the wanted volume, {@code false} when the fluid
   * is not pure, does not boil at this volume, or has no vapour pressure. The system is then unchanged.
   */
  boolean solve() {
    int component = findOnlyComponent();
    if (component < 0
        || system.getTemperature() > MAXIMUM_REDUCED_TEMPERATURE * system.getPhase(0).getComponent(component).getTC()) {
      return false;
    }
    try {
      SystemInterface trial = system.clone();
      prepareTwoPhases(trial);
      // Some reference EOS expose both saturated roots only at their own
      // direct saturation relation, not on either side of that pressure.
      // Use the same model contract as a bubble-point flash before attempting
      // the model-independent fugacity iteration.
      boolean direct = false;
      try {
        direct = trial.tryDirectBubblePoint(true);
      } catch (IsNaNException ex) {
        // Do not transfer a partially initialized state from a failed direct solve.
        trial = system.clone();
        prepareTwoPhases(trial);
      }
      if (direct && trial.getNumberOfPhases() != 2) {
        // Not all direct bubble-point hooks publish both roots (e.g. saturated-liquid-only methods).
        direct = false;
        trial = system.clone();
        prepareTwoPhases(trial);
      }
      if (!direct && !findVapourPressure(trial, component)) {
        return false;
      }
      double molarVolume = targetVolume / system.getTotalNumberOfMoles();
      double gasVolume = trial.getPhase(GAS).getMolarVolume();
      double liquidVolume = trial.getPhase(LIQUID).getMolarVolume();
      if (!(Double.isFinite(gasVolume) && Double.isFinite(liquidVolume) && liquidVolume > 0.0
          && gasVolume - liquidVolume > SAME_ROOT_TOLERANCE * gasVolume && molarVolume > liquidVolume
          && molarVolume < gasVolume)) {
        return false;
      }
      apply(trial.getPressure(), (molarVolume - liquidVolume) / (gasVolume - liquidVolume));
      return true;
    } catch (RuntimeException ex) {
      // Models without a saturation line for this fluid use the general search in TVflash.
      logger.debug("No boiling state from the vapour pressure: {}", ex.getMessage());
      return false;
    }
  }

  /**
   * Finds the component when the fluid holds only one, also when others are listed with zero amount.
   *
   * @return component number, or -1 for a mixture and for fluids where solids or reactions can change the phases
   */
  private int findOnlyComponent() {
    if (system.isChemicalSystem() || system.doSolidPhaseCheck() || system.getHydrateCheck()
        || system.isForcePhaseTypes() || system.getMaxNumberOfPhases() < 2) {
      return -1;
    }
    int only = -1;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (system.getPhase(0).getComponent(i).getNumberOfmoles() > 0.0) {
        if (only >= 0) {
          return -1;
        }
        only = i;
      }
    }
    return only;
  }

  /**
   * Gives a system one gas and one liquid phase with the composition of the feed.
   *
   * @param fluid system to change
   */
  private static void prepareTwoPhases(SystemInterface fluid) {
    fluid.init(0);
    fluid.setNumberOfPhases(2);
    fluid.setBeta(GAS, 0.5);
    fluid.setBeta(LIQUID, 0.5);
    for (int phase = 0; phase < 2; phase++) {
      for (int i = 0; i < fluid.getPhase(phase).getNumberOfComponents(); i++) {
        ComponentInterface component = fluid.getPhase(phase).getComponent(i);
        component.setx(component.getz());
      }
    }
  }

  /**
   * Calculates both phases at one pressure.
   *
   * @param fluid system with two phases
   * @param pressure pressure in bara
   */
  private static void initializeRoots(SystemInterface fluid, double pressure) {
    fluid.setPressure(pressure);
    fluid.setPhaseType(GAS, PhaseType.GAS);
    fluid.setPhaseType(LIQUID, PhaseType.LIQUID);
    fluid.init(1);
  }

  /**
   * Finds the pressure where gas and liquid have the same fugacity.
   *
   * <p>
   * The difference between the logarithms of the fugacity coefficients changes with the logarithm of the pressure by
   * the difference in compressibility factor, which gives a Newton step. Below the vapour pressure the gas has the
   * lowest fugacity, above it the liquid. Every trial therefore also tells on which side the solution is, and a step
   * outside the known limits is replaced by their mean. Where only one root exists, its volume tells the side.
   * </p>
   *
   * @param trial two-phase system, which holds the saturated phases afterwards
   * @param component number of the only component
   * @return {@code true} when the vapour pressure was found
   */
  private static boolean findVapourPressure(SystemInterface trial, int component) {
    ComponentInterface properties = trial.getPhase(0).getComponent(component);
    double temperature = trial.getTemperature();
    double criticalVolume = TYPICAL_CRITICAL_COMPRESSIBILITY * ThermodynamicConstantsInterface.R * properties.getTC()
        / properties.getPC();
    // Vapour pressure from the definition of the acentric factor, which is a good start for all fluids.
    double logPressure = Math.log(properties.getPC()) + Math.log(10.0) * 7.0 / 3.0
        * (1.0 + properties.getAcentricFactor()) * (1.0 - properties.getTC() / temperature);
    double low = Double.NEGATIVE_INFINITY;
    double high = Double.POSITIVE_INFINITY;

    for (int iteration = 0; iteration < MAXIMUM_ITERATIONS; iteration++) {
      double pressure = Math.exp(logPressure);
      initializeRoots(trial, pressure);
      PhaseInterface gas = trial.getPhase(GAS);
      PhaseInterface liquid = trial.getPhase(LIQUID);
      double gasVolume = gas.getMolarVolume();
      double liquidVolume = liquid.getMolarVolume();
      double step;
      boolean belowVapourPressure;
      boolean twoRoots = gasVolume - liquidVolume > SAME_ROOT_TOLERANCE * gasVolume;
      double gap = Double.NaN;
      if (twoRoots) {
        gap = Math.log(gas.getComponent(component).getFugacityCoefficient()
            / liquid.getComponent(component).getFugacityCoefficient());
        if (!Double.isFinite(gap)) {
          return false;
        }
        if (Math.abs(gap) <= CONVERGED_FUGACITY_GAP) {
          return true;
        }
        belowVapourPressure = gap < 0.0;
        double compressibilityDifference = pressure * (gasVolume - liquidVolume)
            / (ThermodynamicConstantsInterface.R * temperature);
        step = -gap / compressibilityDifference;
      } else {
        belowVapourPressure = gasVolume > criticalVolume;
        step = belowVapourPressure ? 0.1 : -0.1;
      }
      if (belowVapourPressure) {
        low = logPressure;
      } else {
        high = logPressure;
      }
      double next = logPressure + Math.max(-MAXIMUM_LOG_PRESSURE_STEP, Math.min(MAXIMUM_LOG_PRESSURE_STEP, step));
      if (next <= low || next >= high) {
        next = 0.5 * (low + high);
      }
      // Rounding ends the search when the pressure no longer changes.
      if (Math.abs(next - logPressure) < 1.0e-15 * Math.max(1.0, Math.abs(logPressure))) {
        return twoRoots && Math.abs(gap) <= ACCEPTED_FUGACITY_GAP;
      }
      logPressure = next;
    }
    return false;
  }

  /**
   * Puts the boiling state into the system.
   *
   * @param pressure vapour pressure in bara
   * @param gasFraction mole fraction of gas, from 0 to 1
   */
  private void apply(double pressure, double gasFraction) {
    prepareTwoPhases(system);
    initializeRoots(system, pressure);
    system.setBeta(GAS, gasFraction);
    system.setBeta(LIQUID, 1.0 - gasFraction);
    system.init(3);
  }
}
