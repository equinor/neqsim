package neqsim.thermodynamicoperations.flashops;

import java.util.function.DoubleSupplier;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePrEos;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.system.EosGeFlashModel;
import neqsim.thermo.system.SystemInterface;

/**
 * Second attempt for a PH flash whose ordinary temperature iteration failed or stopped on a state that is not an
 * equilibrium.
 *
 * <p>
 * The ordinary iteration starts each TP flash from the K-values of the previous trial. Near a critical point the two
 * phases are almost equal, and such a start can end in one metastable phase or in a split whose fugacities differ. The
 * enthalpy of that trial is wrong, so it can move a temperature bound past the solution. All later trials are then
 * confined to an interval without a solution.
 * </p>
 *
 * <p>
 * This class forgets the old bounds and locates the temperature again. Three rules keep one bad trial from spoiling the
 * search:
 * </p>
 * <ol>
 * <li>Every trial starts from K-values that do not depend on the previous trial.</li>
 * <li>A trial that gives one phase, or a split with unequal fugacities, is repeated from the K-values of the latest
 * confirmed split. The equilibrated result with the lowest Gibbs energy is kept. Without such a split, an unfinished
 * trial is continued from where it stopped.</li>
 * <li>Only an equilibrated state can be accepted as the solution.</li>
 * </ol>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PHflashRecovery {
  /** Largest difference in log fugacity between two phases that are accepted as being in equilibrium. */
  static final double LOG_FUGACITY_TOLERANCE = 1.0e-6;
  /** Phase fraction below which a phase is regarded as absent. TP flashes clip a vanishing phase to about 1e-12. */
  private static final double ABSENT_PHASE_FRACTION = 1.0e-11;
  /**
   * Phase fraction below which unequal fugacities are accepted after the split has been continued without success. Such
   * a trace at a dew or bubble point has no effect on the enthalpy at the accepted tolerance.
   */
  private static final double TRACE_PHASE_FRACTION = 1.0e-9;
  /** Largest difference in mole fraction between two phases that are regarded as the same phase. */
  private static final double EQUAL_COMPOSITION_TOLERANCE = 1.0e-6;
  /** Largest relative enthalpy residual of an accepted solution, as in the ordinary iteration. */
  private static final double ENTHALPY_TOLERANCE = 1.0e-8;
  /** First temperature step in the search for a bound on the other side of the solution [K]. */
  private static final double FIRST_SEARCH_STEP = 1.0;
  /** Largest temperature step in the search for a bound [K]. */
  private static final double MAXIMUM_SEARCH_STEP = 20.0;
  /** Largest number of steps in the search for a bound. */
  private static final int MAXIMUM_SEARCH_STEPS = 20;
  /** Largest number of times that an unfinished split is continued at the same temperature. */
  private static final int MAXIMUM_CONTINUATIONS = 5;
  /** Largest number of trials between the two bounds. */
  private static final int MAXIMUM_REFINEMENT_STEPS = 80;
  /** Distance from unity below which a K-value is replaced by a default estimate when a flash starts. */
  private static final double UNIT_K_EXCLUSION = 1.1e-3;

  private final SystemInterface system;
  private final DoubleSupplier enthalpyResidual;
  /** K-values of the latest confirmed two-phase split, or null before the first one. */
  private double[] confirmedK;
  /** Whether the latest trial ended in an equilibrated state. */
  private boolean trialEquilibrated;

  /**
   * Prepare a recovery on the caller's fluid.
   *
   * @param system fluid to solve in place
   * @param enthalpyResidual relative difference between the present and the specified enthalpy, positive when the fluid
   * is too warm
   */
  PHflashRecovery(SystemInterface system, DoubleSupplier enthalpyResidual) {
    this.system = system;
    this.enthalpyResidual = enthalpyResidual;
  }

  /**
   * Tell whether the equilibrium test and the repeated flashes apply to a fluid. They need neutral mixtures with an SRK
   * or PR type of equation and only fluid phases. Association models do not reuse K-values between trials. EOS-GE
   * systems own their phase equilibrium acceptance, even when their active vapour phase uses a cubic EOS.
   *
   * @param system fluid to inspect
   * @return true for a supported fluid
   */
  static boolean supports(SystemInterface system) {
    if (system instanceof EosGeFlashModel) {
      return false;
    }
    PhaseInterface phase = system.getPhase(0);
    boolean cubic = (phase instanceof PhaseSrkEos || phase instanceof PhasePrEos)
        && !(phase instanceof PhaseCPAInterface);
    return cubic && system.getNumberOfComponents() > 1 && system.getMaxNumberOfPhases() > 1 && !system.hasIons()
        && !system.isChemicalSystem() && !system.doSolidPhaseCheck() && !system.getHydrateCheck()
        && !system.isMultiphaseWaxCheck() && !system.isForcePhaseTypes();
  }

  /**
   * Tell whether the components have the same fugacity in both phases. One phase has nothing to compare, also when a
   * trace of a vanishing phase is left. Three phases come from the multiphase flash, which has its own acceptance
   * tests.
   *
   * @param system fluid after an {@code init(1)} or higher
   * @return false for a two-phase state that is not an equilibrium
   */
  static boolean isEquilibrated(SystemInterface system) {
    if (system.getNumberOfPhases() != 2 || smallestFraction(system) < ABSENT_PHASE_FRACTION) {
      return true;
    }
    PhaseInterface first = system.getPhase(0);
    PhaseInterface second = system.getPhase(1);
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      if (first.getComponent(i).getz() <= 1.0e-50) {
        continue;
      }
      double firstActivity = first.getComponent(i).getx() * first.getComponent(i).getFugacityCoefficient();
      double secondActivity = second.getComponent(i).getx() * second.getComponent(i).getFugacityCoefficient();
      double difference = Math.abs(Math.log(firstActivity / secondActivity));
      // Written so that NaN also fails.
      if (!(difference <= LOG_FUGACITY_TOLERANCE)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Get the fraction of the smaller of two phases.
   *
   * @param system fluid with two phases
   * @return smaller mole fraction
   */
  private static double smallestFraction(SystemInterface system) {
    return Math.min(system.getBeta(0), system.getBeta(1));
  }

  /**
   * Tell whether a state has only one distinct phase. Besides one phase, this is a split into two equal phases, which
   * satisfies the fugacity condition for any phase fraction but says nothing about a real second phase, and a split
   * with only a trace of a vanishing phase.
   *
   * @param system fluid after an {@code init(1)} or higher
   * @return true when no second phase with another composition is present
   */
  static boolean hasOneDistinctPhase(SystemInterface system) {
    if (system.getNumberOfPhases() != 2) {
      return system.getNumberOfPhases() == 1;
    }
    if (smallestFraction(system) < ABSENT_PHASE_FRACTION) {
      return true;
    }
    PhaseInterface first = system.getPhase(0);
    PhaseInterface second = system.getPhase(1);
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      double difference = Math.abs(first.getComponent(i).getx() - second.getComponent(i).getx());
      if (!(difference <= EQUAL_COMPOSITION_TOLERANCE)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Find the temperature again with independent trials. The fluid is left at the last trial.
   *
   * @return true when the fluid is an equilibrated state with the specified enthalpy
   */
  boolean solve() {
    boolean warmStart = ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      rememberSplit();
      return locateTemperature();
    } catch (RuntimeException ex) {
      TPflash.logger.debug("PH flash recovery stopped: {}", ex.getMessage());
      return false;
    } finally {
      ThermodynamicModelSettings.setUseWarmStartKValues(warmStart);
    }
  }

  /**
   * Step away from the present temperature until the residual changes sign, and then refine between the two bounds.
   *
   * @return true when the solution is found
   */
  private boolean locateTemperature() {
    double temperature = system.getTemperature();
    double residual = evaluate(temperature);
    double step = FIRST_SEARCH_STEP;
    for (int i = 0; i < MAXIMUM_SEARCH_STEPS; i++) {
      if (isSolution(residual)) {
        return true;
      }
      if (!Double.isFinite(residual)) {
        return false;
      }
      // Enthalpy increases with temperature at constant pressure, so the sign tells the direction.
      double nextTemperature = temperature - Math.signum(residual) * step;
      if (nextTemperature <= 1.0) {
        return false;
      }
      double nextResidual = evaluate(nextTemperature);
      if (residual * nextResidual < 0.0) {
        return residual < 0.0 ? refine(temperature, residual, nextTemperature, nextResidual)
            : refine(nextTemperature, nextResidual, temperature, residual);
      }
      temperature = nextTemperature;
      residual = nextResidual;
      step = Math.min(2.0 * step, MAXIMUM_SEARCH_STEP);
    }
    return isSolution(residual);
  }

  /**
   * Close the interval with the Illinois form of regula falsi. The interval is halved instead when three trials did not
   * make it at least two times smaller, so a kink at a phase boundary cannot make the search slow.
   *
   * @param low temperature below the solution [K]
   * @param lowResidual negative residual at the low temperature
   * @param high temperature above the solution [K]
   * @param highResidual positive residual at the high temperature
   * @return true when the solution is found
   */
  private boolean refine(double low, double lowResidual, double high, double highResidual) {
    int lastSide = 0;
    int trialsSinceCheck = 0;
    double checkedWidth = high - low;
    boolean bisect = false;
    for (int i = 0; i < MAXIMUM_REFINEMENT_STEPS; i++) {
      double width = high - low;
      double temperature = low - lowResidual * width / (highResidual - lowResidual);
      if (bisect || !(temperature > low && temperature < high)) {
        temperature = low + 0.5 * width;
      }
      if (!(temperature > low && temperature < high)) {
        // The bounds are neighbouring numbers: the enthalpy jumps here and has no solution.
        return false;
      }
      double residual = evaluate(temperature);
      if (isSolution(residual)) {
        return true;
      }
      if (!Double.isFinite(residual)) {
        return false;
      }
      int side = residual < 0.0 ? -1 : 1;
      if (side < 0) {
        low = temperature;
        lowResidual = residual;
        highResidual = side == lastSide ? 0.5 * highResidual : highResidual;
      } else {
        high = temperature;
        highResidual = residual;
        lowResidual = side == lastSide ? 0.5 * lowResidual : lowResidual;
      }
      lastSide = side;
      bisect = false;
      if (++trialsSinceCheck == 3) {
        bisect = high - low > 0.5 * checkedWidth;
        checkedWidth = high - low;
        trialsSinceCheck = 0;
      }
    }
    return false;
  }

  /**
   * Accept a trial only when it has the specified enthalpy and is an equilibrium.
   *
   * @param residual relative enthalpy residual of the latest trial
   * @return true for a solution
   */
  private boolean isSolution(double residual) {
    return trialEquilibrated && Math.abs(residual) <= ENTHALPY_TOLERANCE;
  }

  /**
   * Flash at one temperature and keep the equilibrated result with the lowest Gibbs energy.
   *
   * @param temperature trial temperature [K]
   * @return relative enthalpy residual
   */
  private double evaluate(double temperature) {
    system.setTemperature(temperature);
    flash(false);
    trialEquilibrated = isEquilibrated(system);
    boolean doubtful = !trialEquilibrated || hasOneDistinctPhase(system);
    if (doubtful && confirmedK != null) {
      double gibbsEnergy = trialEquilibrated ? system.getGibbsEnergy() : Double.POSITIVE_INFINITY;
      flashFromConfirmedSplit();
      if (!hasOneDistinctPhase(system) && isEquilibrated(system) && system.getGibbsEnergy() < gibbsEnergy) {
        trialEquilibrated = true;
      } else {
        flash(false);
      }
    }
    for (int i = 0; i < MAXIMUM_CONTINUATIONS && !trialEquilibrated; i++) {
      flash(true);
      trialEquilibrated = isEquilibrated(system);
    }
    if (!trialEquilibrated && smallestFraction(system) < TRACE_PHASE_FRACTION) {
      trialEquilibrated = true;
    }
    if (trialEquilibrated) {
      rememberSplit();
    }
    return enthalpyResidual.getAsDouble();
  }

  /** Start one TP flash from the K-values of the latest confirmed split. */
  private void flashFromConfirmedSplit() {
    for (int i = 0; i < confirmedK.length; i++) {
      double k = confirmedK[i];
      if (Math.abs(k - 1.0) < UNIT_K_EXCLUSION) {
        k = k < 1.0 ? 1.0 - UNIT_K_EXCLUSION : 1.0 + UNIT_K_EXCLUSION;
      }
      system.getPhases()[0].getComponent(i).setK(k);
      system.getPhases()[1].getComponent(i).setK(k);
    }
    flash(true);
  }

  /**
   * Run one TP flash and calculate the enthalpy.
   *
   * @param useStoredK whether the flash starts from the K-values stored on the components
   */
  private void flash(boolean useStoredK) {
    ThermodynamicModelSettings.setUseWarmStartKValues(useStoredK);
    // A new operation, because a used one also keeps its iteration history.
    new TPflash(system).run();
    system.init(2);
  }

  /** Store the K-values of the present state if it is an equilibrated two-phase split. */
  private void rememberSplit() {
    if (system.getNumberOfPhases() != 2 || hasOneDistinctPhase(system) || !isEquilibrated(system)) {
      return;
    }
    int components = system.getPhase(0).getNumberOfComponents();
    double[] ratios = new double[components];
    for (int i = 0; i < components; i++) {
      // At equilibrium x1 phi1 = x2 phi2, so the ratio is also defined for a component with zero feed.
      ratios[i] = system.getPhase(1).getComponent(i).getFugacityCoefficient()
          / system.getPhase(0).getComponent(i).getFugacityCoefficient();
    }
    confirmedK = ratios;
  }
}
