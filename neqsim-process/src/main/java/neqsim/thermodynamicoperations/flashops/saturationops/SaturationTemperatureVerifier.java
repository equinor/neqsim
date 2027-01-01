package neqsim.thermodynamicoperations.flashops.saturationops;

import java.util.function.BooleanSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks mixture saturation temperatures with TP flashes, and finds them when the direct solvers do not.
 *
 * <p>
 * The direct solvers look for a temperature where the K-values sum to one. Two kinds of false answers satisfy that sum:
 * a trivial one, where both "phases" are the feed itself and all K-values are one, and a point inside the two-phase
 * region, where the feed is not stable. A real saturation temperature separates one phase from two phases. This class
 * tests exactly that with a TP flash on each side of the answer.
 * </p>
 *
 * <p>
 * One pressure can have several boundaries. The class always looks for the same one, so that the answer does not depend
 * on the start temperature:
 * </p>
 * <ul>
 * <li>dew point: the hot end of the two-phase region, where the first liquid forms on cooling;</li>
 * <li>bubble point: the cold end of the same region, where the first gas forms on heating.</li>
 * </ul>
 *
 * <p>
 * A liquid feed that splits into two liquids on cooling is not at a dew point. Such a boundary is refused, see
 * {@link ConstantDutyTemperatureFlash#isLiquid}.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class SaturationTemperatureVerifier {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(SaturationTemperatureVerifier.class);

  /** Distances from a candidate at which the number of phases is tested, in kelvin. */
  private static final double[] TEST_DISTANCES = {0.05, 0.5};
  /**
   * Candidates below this fraction of the Wilson estimate are not accepted directly. A cold liquid-liquid region has
   * boundaries that look like saturation points, and the search from the hot side tells them apart.
   */
  private static final double LOWEST_FRACTION_OF_ESTIMATE = 0.6;
  /** Relative temperature step of the search. */
  private static final double SEARCH_STEP = 0.03;
  /** Search start, relative to the Wilson dew temperature. */
  private static final double SEARCH_TOP_FACTOR = 1.3;
  /** Search end, relative to the Wilson bubble temperature. */
  private static final double SEARCH_BOTTOM_FACTOR = 0.6;
  /** Highest temperature searched, in kelvin. */
  private static final double MAXIMUM_TEMPERATURE = 1500.0;
  /** Width at which the boundary is resolved, in kelvin. */
  private static final double TEMPERATURE_RESOLUTION = 1.0e-3;
  /** Bracket width at which the search tells a bubble point from a dew point, in kelvin. */
  private static final double KIND_TEST_WIDTH = 0.2;
  /** Least ratio of liquid to gas density for the test of a nearly pure fluid. */
  private static final double LEAST_DENSITY_RATIO = 1.1;
  /** Volume at the critical point as a multiple of the covolume: 3.85 for SRK and 3.95 for Peng-Robinson. */
  private static final double CRITICAL_VOLUME_RATIO = 3.9;
  /** Width in kelvin at which the search for a narrow two-phase region stops. */
  private static final double NARROWEST_REGION = 0.02;

  /** Copy of the fluid used for the TP flashes, so that the caller's fluid is not disturbed. */
  private final SystemInterface trial;
  /** Flash operations on the copy. */
  private final ThermodynamicOperations operations;
  /** True for the bubble point, false for the dew point. */
  private final boolean bubble;
  /** Wilson estimate of the wanted temperature in kelvin, or NaN. */
  private final double estimate;
  /** True when a liquid feed rules out the wanted point. */
  private final boolean feedMustBeGas;

  /**
   * Create a verifier for one pressure and composition.
   *
   * @param system the fluid at the wanted pressure, not changed
   * @param bubble true for the bubble point, false for the dew point
   */
  SaturationTemperatureVerifier(SystemInterface system, boolean bubble) {
    this.trial = gasLiquidCopy(system);
    this.operations = new ThermodynamicOperations(trial);
    this.bubble = bubble;
    this.estimate = WilsonSaturationEstimate.temperature(system, bubble);
    this.feedMustBeGas = !bubble && !ConstantDutyTemperatureFlash.canFormAqueousLiquid(system);
  }

  /**
   * Copy a fluid for TP flashes that only look for gas and one liquid.
   *
   * @param system the fluid, not changed
   * @return copy without checks for more phases
   */
  static SystemInterface gasLiquidCopy(SystemInterface system) {
    SystemInterface trial = system.clone();
    // Only the gas-liquid boundary is wanted. These extra checks cost time and count other phases.
    if (trial.doMultiPhaseCheck()) {
      trial.setMultiPhaseCheck(false);
    }
    if (trial.getHydrateCheck()) {
      trial.setHydrateCheck(false);
    }
    if (trial.doSolidPhaseCheck()) {
      trial.setSolidPhaseCheck(false);
    }
    return trial;
  }

  /**
   * Tell whether the TP flash can judge the saturation points of a fluid.
   *
   * <p>
   * Fluids with water, ions or reactions are left out. They can form a second liquid, and the direct solvers then
   * return the aqueous dew point, which is not a change between one and two phases when hydrocarbon liquid is present.
   * </p>
   *
   * @param system fluid to inspect; a mixture gets its feed composition initialized
   * @return true for non-reactive mixtures without water and ions
   */
  static boolean appliesTo(SystemInterface system) {
    if (system.getPhase(0).getNumberOfComponents() == 1 || system.isChemicalSystem() || system.hasIons()) {
      return false;
    }
    // The feed composition, and with it the water content, is only known after this initialization.
    system.init(0);
    return !ConstantDutyTemperatureFlash.hasSignificantWater(system);
  }

  /**
   * Find the saturation temperature with a direct solver, and with a search when that solver fails.
   *
   * <p>
   * The direct solver is fast and is tried first, from the present temperature and from the Wilson estimate. Each
   * answer is checked. The search with TP flashes costs more, but needs no start value. When there is no saturation
   * point of the wanted kind, the fluid gets its start temperature back.
   * </p>
   *
   * @param system fluid to solve
   * @param directSolver solves the fluid from its present temperature and returns true when it converged
   * @return true when the fluid is left at the saturation point, false when none was found
   */
  boolean solve(SystemInterface system, BooleanSupplier directSolver) {
    double startTemperature = system.getTemperature();
    if (solveFrom(startTemperature, system, directSolver) || solveFrom(estimate, system, directSolver)) {
      return true;
    }
    if (search()) {
      copyResultTo(system);
      return true;
    }
    system.setTemperature(startTemperature);
    return false;
  }

  /**
   * Run the direct solver once and check its answer.
   *
   * @param temperature start temperature in kelvin; a value that is not finite is skipped
   * @param system fluid to solve
   * @param directSolver solver for the fluid
   * @return true when the fluid is left at the wanted saturation point
   */
  private boolean solveFrom(double temperature, SystemInterface system, BooleanSupplier directSolver) {
    if (!Double.isFinite(temperature)) {
      return false;
    }
    try {
      system.setTemperature(temperature);
      return directSolver.getAsBoolean() && accepts(system);
    } catch (RuntimeException ex) {
      // An iteration that runs away can reach a state without a volume solution. The next attempt starts afresh.
      logger.debug("Direct saturation temperature solution from {} K failed", temperature, ex);
      return false;
    }
  }

  /**
   * Test the present state of a fluid as saturation point.
   *
   * @param system fluid with gas as phase 0 and liquid as phase 1, both initialized at the candidate temperature
   * @return true when gas and liquid differ, and the number of phases changes at this temperature
   */
  private boolean accepts(SystemInterface system) {
    double temperature = system.getTemperature();
    if (!Double.isFinite(temperature) || temperature <= 0.0 || temperature < LOWEST_FRACTION_OF_ESTIMATE * estimate) {
      return false;
    }
    if (!(massDensity(system.getPhase(0)) < massDensity(system.getPhase(1)))) {
      return false;
    }
    if (feedMustBeGas && ConstantDutyTemperatureFlash.isLiquid(system.getPhase(0), temperature)) {
      return false;
    }
    double towardsTwoPhases = bubble ? 1.0 : -1.0;
    for (double distance : TEST_DISTANCES) {
      if (countPhases(temperature + towardsTwoPhases * distance) == 2
          && countPhases(temperature - towardsTwoPhases * distance) == 1) {
        return true;
      }
    }
    return changesFromLiquidToGas(system);
  }

  /**
   * Test for a fluid that boils within less than the test distance, such as a nearly pure component.
   *
   * <p>
   * No flash then finds two phases, but the fluid is a liquid just below the saturation temperature and a gas just
   * above it. The geometric mean of the two saturated densities separates the two.
   * </p>
   *
   * @param system fluid with initialized gas and liquid at the candidate temperature
   * @return true when the density of the single phase jumps at the candidate temperature
   */
  private boolean changesFromLiquidToGas(SystemInterface system) {
    double gasDensity = massDensity(system.getPhase(0));
    double liquidDensity = massDensity(system.getPhase(1));
    if (!(liquidDensity > LEAST_DENSITY_RATIO * gasDensity)) {
      return false;
    }
    double middleDensity = Math.sqrt(gasDensity * liquidDensity);
    double temperature = system.getTemperature();
    return countPhases(temperature - TEST_DISTANCES[0]) == 1 && massDensity(trial.getPhase(0)) > middleDensity
        && countPhases(temperature + TEST_DISTANCES[0]) == 1 && massDensity(trial.getPhase(0)) < middleDensity;
  }

  /**
   * Search for the saturation temperature with TP flashes, from the hot side.
   *
   * <p>
   * The fluid is one phase at the start. The first change to two phases on the way down is the dew point side of the
   * two-phase region, and the next change back to one phase is the bubble point side. Bisection then narrows the wanted
   * change. The phase that is about to disappear must be a gas for a bubble point and a liquid for a dew point;
   * otherwise the pressure is above the critical one and the wanted point does not exist.
   * </p>
   *
   * <p>
   * A dew point search ends when the fluid has become a liquid, because every boundary below that temperature is
   * between two liquids. A narrow two-phase region can then lie inside the last step, and is looked for there.
   * </p>
   *
   * @return true when the point is found; read it with {@link #copyResultTo(SystemInterface)}
   */
  private boolean search() {
    double dewEstimate = bubble ? WilsonSaturationEstimate.temperature(trial, false) : estimate;
    double bubbleEstimate = bubble ? estimate : WilsonSaturationEstimate.temperature(trial, true);
    if (!Double.isFinite(dewEstimate) || !Double.isFinite(bubbleEstimate)) {
      return false;
    }
    double bottom = SEARCH_BOTTOM_FACTOR * bubbleEstimate;
    double warmer = Math.min(MAXIMUM_TEMPERATURE, SEARCH_TOP_FACTOR * dewEstimate);
    if (countPhases(warmer) != 1) {
      return false;
    }
    boolean insideRegion = false;
    while (warmer > bottom) {
      double colder = warmer * (1.0 - SEARCH_STEP);
      int phases = countPhases(colder);
      if (phases < 1) {
        return false;
      }
      if (!insideRegion && phases == 2) {
        if (!bubble) {
          return refine(colder, warmer);
        }
        insideRegion = true;
      } else if (insideRegion && phases == 1) {
        return refine(warmer, colder);
      } else if (feedMustBeGas && phases == 1 && ConstantDutyTemperatureFlash.isLiquid(trial.getPhase(0), colder)) {
        return searchBetweenGasAndLiquid(warmer, colder);
      }
      warmer = colder;
    }
    return false;
  }

  /**
   * Search for a two-phase region that is narrower than one step of the search.
   *
   * <p>
   * The fluid is a gas on the warm side and a liquid on the cold side. Below the critical pressure the volume jumps
   * past the critical volume inside the two-phase region, so bisection on the volume leads into that region. Above the
   * critical pressure the volume changes smoothly, and the bisection ends without a second phase.
   * </p>
   *
   * @param gasTemperature temperature in kelvin where the fluid is one phase and not a liquid
   * @param liquidTemperature lower temperature in kelvin where the fluid is a liquid
   * @return true when the dew point is found
   */
  private boolean searchBetweenGasAndLiquid(double gasTemperature, double liquidTemperature) {
    double gas = gasTemperature;
    double liquid = liquidTemperature;
    while (gas - liquid > NARROWEST_REGION) {
      double middle = 0.5 * (gas + liquid);
      int phases = countPhases(middle);
      if (phases == 2) {
        return refine(middle, gas);
      }
      if (phases != 1) {
        return false;
      }
      if (ConstantDutyTemperatureFlash.volumeToCovolumeRatio(trial.getPhase(0)) < CRITICAL_VOLUME_RATIO) {
        liquid = middle;
      } else {
        gas = middle;
      }
    }
    return false;
  }

  /**
   * Narrow a phase change and leave the two-phase state next to it in the trial fluid.
   *
   * <p>
   * The fraction of the disappearing phase falls to zero at the boundary. A straight line through the last two
   * two-phase states therefore predicts the boundary, and one flash on each side of the prediction confirms it. Every
   * third step is a bisection, so that the bracket also shrinks where the line is a poor guide. This matters close to
   * the critical point, where one flash can take hundreds of milliseconds.
   * </p>
   *
   * @param twoPhaseTemperature temperature with two phases, in kelvin
   * @param onePhaseTemperature temperature with one phase, in kelvin
   * @return true when the disappearing phase is the wanted one
   */
  private boolean refine(double twoPhaseTemperature, double onePhaseTemperature) {
    double twoPhases = twoPhaseTemperature;
    double onePhase = onePhaseTemperature;
    if (countPhases(twoPhases) != 2) {
      return false;
    }
    double fraction = smallestPhaseFraction();
    double olderTemperature = Double.NaN;
    double olderFraction = Double.NaN;
    boolean kindIsKnown = false;
    for (int step = 0; Math.abs(twoPhases - onePhase) > TEMPERATURE_RESOLUTION; step++) {
      if (!kindIsKnown && Math.abs(twoPhases - onePhase) < KIND_TEST_WIDTH) {
        // Flashes close to a boundary are slow. Stop early when it is of the other kind.
        if (countPhases(twoPhases) != 2 || !isWantedKind()) {
          return false;
        }
        kindIsKnown = true;
      }
      double next = 0.5 * (twoPhases + onePhase);
      if (step % 3 != 2) {
        double predicted = twoPhases - fraction * (olderTemperature - twoPhases) / (olderFraction - fraction);
        double towardsOnePhase = Math.signum(onePhase - twoPhases);
        predicted += (step % 3 == 0 ? -0.4 : 0.4) * TEMPERATURE_RESOLUTION * towardsOnePhase;
        // Not true when there is no older point yet, or when the line leaves the bracket.
        if ((predicted - twoPhases) * (onePhase - predicted) > 0.0) {
          next = predicted;
        }
      }
      int phases = countPhases(next);
      if (phases == 2) {
        olderTemperature = twoPhases;
        olderFraction = fraction;
        twoPhases = next;
        fraction = smallestPhaseFraction();
      } else if (phases == 1) {
        onePhase = next;
      } else {
        return false;
      }
    }
    return countPhases(twoPhases) == 2 && isWantedKind();
  }

  /**
   * Get the fraction of the smallest phase in the trial fluid.
   *
   * @return mole fraction of the phase that disappears at the boundary
   */
  private double smallestPhaseFraction() {
    return Math.min(trial.getBeta(0), trial.getBeta(1));
  }

  /**
   * Tell from the two-phase state in the trial fluid whether the disappearing phase is a gas or a liquid.
   *
   * @return true for a gas at a bubble point, and for a liquid that forms from a gas at a dew point
   */
  private boolean isWantedKind() {
    int disappearing = trial.getBeta(0) < trial.getBeta(1) ? 0 : 1;
    double disappearingDensity = massDensity(trial.getPhase(disappearing));
    PhaseInterface feed = trial.getPhase(1 - disappearing);
    double feedDensity = massDensity(feed);
    if (feedMustBeGas && ConstantDutyTemperatureFlash.isLiquid(feed, trial.getTemperature())) {
      return false;
    }
    return bubble ? disappearingDensity < feedDensity : disappearingDensity > feedDensity;
  }

  /**
   * Write the point found by {@link #search()} to a fluid, with gas as phase 0 and liquid as phase 1.
   *
   * @param system fluid that receives temperature, compositions and K-values
   */
  private void copyResultTo(SystemInterface system) {
    int disappearing = trial.getBeta(0) < trial.getBeta(1) ? 0 : 1;
    int newPhase = bubble ? 0 : 1;
    system.setNumberOfPhases(2);
    // The new phase exists, but has practically no mass.
    system.setBeta(newPhase, 1.0e-10);
    system.setBeta(1 - newPhase, 1.0 - 1.0e-10);
    system.setTemperature(trial.getTemperature());
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface gas = system.getPhase(0).getComponent(i);
      ComponentInterface liquid = system.getPhase(1).getComponent(i);
      double feedFraction = gas.getz();
      double newFraction = trial.getPhase(disappearing).getComponent(i).getx();
      system.getPhase(newPhase).getComponent(i).setx(newFraction);
      system.getPhase(1 - newPhase).getComponent(i).setx(feedFraction);
      double k = feedFraction > 0.0 && newFraction > 0.0 ? gas.getx() / liquid.getx() : 1.0;
      gas.setK(k);
      liquid.setK(k);
    }
    system.init(1);
  }

  /**
   * Count the phases at a temperature with a TP flash.
   *
   * @param temperature temperature in kelvin
   * @return number of phases, or -1 when the flash fails
   */
  private int countPhases(double temperature) {
    if (temperature <= 0.0) {
      return -1;
    }
    try {
      trial.setTemperature(temperature);
      operations.TPflashForModel();
      return trial.getNumberOfPhases();
    } catch (RuntimeException ex) {
      logger.debug("TP flash failed at {} K while checking a saturation temperature", temperature, ex);
      return -1;
    }
  }

  /**
   * Calculate the density of an initialized phase from its equation of state volume.
   *
   * @param phase phase to inspect
   * @return molar mass divided by molar volume; only meant for comparing two phases
   */
  static double massDensity(PhaseInterface phase) {
    return phase.getMolarMass() / phase.getMolarVolume();
  }
}
