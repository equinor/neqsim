package neqsim.standards.oilquality;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Finds the vapor pressure of a liquid for a given gas volume, also for narrow boiling liquids and for oil with free
 * water.
 *
 * <p>
 * The share of gas always falls when the pressure rises at constant temperature. The pressure can therefore be found by
 * halving an interval with separate TP flashes, which works also where a Newton method does not converge.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class VaporPressureSolver {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(VaporPressureSolver.class);

  /** Relative width of the pressure interval at the end of the search. */
  private static final double PRESSURE_TOLERANCE = 1.0e-8;

  /**
   * Relative distance above and below a bubble point pressure where the gas is checked. It limits the error of an
   * accepted bubble point, and is wide enough for the TP flash to see the gas that forms below it.
   */
  private static final double BUBBLE_POINT_CHECK = 1.0e-4;

  /**
   * Density of a gas divided by the density of the liquid that replaces it, above which the two are the same dense
   * phase with another name. A real gas is far lighter than the liquid at a bubble point.
   */
  private static final double SAME_PHASE_DENSITY_RATIO = 0.95;

  /** Smallest gas volume fraction that counts as gas. */
  private static final double FIRST_GAS = 1.0e-9;

  /**
   * Highest bubble point pressure that is accepted in bara. It is far above any real oil. With much free water the
   * bubble point flash, which sees one liquid, can end at a pressure such as 1e12 bara.
   */
  private static final double MAX_BUBBLE_PRESSURE = 1.0e4;

  /** Not in use. */
  private VaporPressureSolver() {
  }

  /**
   * Calculates the true vapor pressure, the highest pressure with gas. With free water it is the pressure where gas
   * forms beside oil and water.
   *
   * @param fluid fluid, which is not changed
   * @param temperature temperature in Kelvin
   * @return pressure in bara, NaN when the fluid has no bubble point at this temperature
   */
  public static double bubblePressure(SystemInterface fluid, double temperature) {
    SystemInterface copy = fluid.clone();
    copy.setTemperature(temperature);
    copy.setPressure(ThermodynamicConstantsInterface.referencePressure);
    try {
      new ThermodynamicOperations(copy).bubblePointPressureFlash(false);
    } catch (Exception ex) {
      logger.debug("no bubble point at {} K: {}", temperature, ex.getMessage());
      return hasWater(fluid) ? bubblePressureBesideWater(fluid, temperature) : Double.NaN;
    }
    double pressure = copy.getPressure();
    if (!isPossibleBubblePressure(pressure)) {
      logger.debug("impossible bubble point pressure {} bara at {} K", pressure, temperature);
      return hasWater(fluid) ? bubblePressureBesideWater(fluid, temperature) : Double.NaN;
    }
    // The bubble point flash sees one liquid. Free water must not be counted as dissolved in the oil.
    if (hasWater(fluid) && !isGasLimit(fluid, temperature, pressure)) {
      return firstGasPressure(fluid, temperature, pressure);
    }
    return pressure;
  }

  /**
   * Checks that a pressure is the highest pressure with gas, when free water is a phase of its own.
   *
   * <p>
   * Water that is counted as dissolved in the oil can move the bubble point both ways. A little water in a live oil
   * makes it too low: there is gas below it, but also above it. Therefore both sides are flashed. Near the critical
   * point the single dense phase above the bubble point can be named gas. That is no second phase, and it is accepted
   * when the fluid splits below.
   * </p>
   *
   * @param fluid fluid with water, which is not changed
   * @param temperature temperature in Kelvin
   * @param pressure bubble point pressure with one liquid in bara
   * @return true if gas forms just below the pressure and no gas is left beside a liquid just above it; false also when
   * a flash fails
   */
  private static boolean isGasLimit(SystemInterface fluid, double temperature, double pressure) {
    double below = gasVolumeFraction(fluid, temperature, (1.0 - BUBBLE_POINT_CHECK) * pressure);
    if (!(below >= FIRST_GAS)) {
      return false;
    }
    double above = gasVolumeFraction(fluid, temperature, (1.0 + BUBBLE_POINT_CHECK) * pressure);
    boolean singleDensePhase = above == 1.0 && below < 1.0;
    return above < FIRST_GAS || singleDensePhase;
  }

  /**
   * Finds the true vapor pressure of oil with so much free water that there is no bubble point with one liquid. The oil
   * without water gives the start of the search.
   *
   * @param fluid fluid with water, which is not changed
   * @param temperature temperature in Kelvin
   * @return pressure in bara, NaN when it is not found
   */
  private static double bubblePressureBesideWater(SystemInterface fluid, double temperature) {
    double dry = bubblePressure(Standard_ASTM_D6377.createWaterFreeFluid(fluid), temperature);
    return Double.isNaN(dry) ? Double.NaN : firstGasPressure(fluid, temperature, dry);
  }

  /**
   * Finds the highest pressure with gas of a fluid with free water.
   *
   * @param fluid fluid with water, which is not changed
   * @param temperature temperature in Kelvin
   * @param estimate pressure in bara where the search starts
   * @return pressure in bara, NaN when it is not found
   */
  private static double firstGasPressure(SystemInterface fluid, double temperature, double estimate) {
    double pressure = pressureAtGasVolumeFraction(fluid, temperature, estimate, FIRST_GAS);
    if (Double.isNaN(pressure) || !isOnlyRenamed(fluid, temperature, pressure)) {
      return pressure;
    }
    logger.debug("dense phase changes name from gas to oil at {} bara and {} K", pressure, temperature);
    return firstGasBesideOil(fluid, temperature);
  }

  /**
   * Checks if the gas below a pressure and the oil above it are one dense phase that only changes name.
   *
   * <p>
   * Beside free water a dense phase, such as liquid CO2, can be named gas far above its bubble point. The name then
   * changes at some higher pressure without a phase change. The density tells the difference: it jumps at a bubble
   * point and is continuous when only the name changes.
   * </p>
   *
   * @param fluid fluid, which is not changed
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara where the gas ends
   * @return true if there is no phase change at the pressure
   */
  private static boolean isOnlyRenamed(SystemInterface fluid, double temperature, double pressure) {
    SystemInterface below = flash(fluid, temperature, (1.0 - BUBBLE_POINT_CHECK) * pressure);
    SystemInterface above = flash(fluid, temperature, (1.0 + BUBBLE_POINT_CHECK) * pressure);
    if (below == null || above == null || !below.hasPhaseType("gas") || below.hasPhaseType("oil")
        || !above.hasPhaseType("oil")) {
      return false;
    }
    return density(below, "gas") > SAME_PHASE_DENSITY_RATIO * density(above, "oil");
  }

  /**
   * Finds the bubble point as the pressure where gas beside oil disappears. It does not depend on the name of a single
   * dense phase. The search starts just below the bubble point of the fluid without water, where gas and oil are found
   * together.
   *
   * @param fluid fluid with water, which is not changed
   * @param temperature temperature in Kelvin
   * @return pressure in bara, NaN when the fluid has no bubble point
   */
  private static double firstGasBesideOil(SystemInterface fluid, double temperature) {
    double dry = bubblePressure(Standard_ASTM_D6377.createWaterFreeFluid(fluid), temperature);
    double lower = Double.NaN;
    for (double part : new double[] {0.99, 0.97, 0.95}) {
      if (hasGasAndOil(flash(fluid, temperature, part * dry))) {
        lower = part * dry;
        break;
      }
    }
    if (Double.isNaN(lower)) {
      return Double.NaN;
    }
    double upper = 1.02 * lower;
    for (int i = 0; hasGasAndOil(flash(fluid, temperature, upper)); i++) {
      if (i == 20) {
        return Double.NaN;
      }
      lower = upper;
      upper *= 1.02;
    }
    while (upper - lower > PRESSURE_TOLERANCE * upper) {
      double middle = 0.5 * (lower + upper);
      if (hasGasAndOil(flash(fluid, temperature, middle))) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    // At a dew point it is the oil that disappears. Such a fluid has no bubble point at this temperature.
    SystemInterface last = flash(fluid, temperature, lower);
    if (last == null || last.getPhase("gas").getCorrectedVolume() >= last.getPhase("oil").getCorrectedVolume()) {
      return Double.NaN;
    }
    return 0.5 * (lower + upper);
  }

  /**
   * Checks for gas and a hydrocarbon or CO2 liquid at the same time.
   *
   * @param flashed flashed fluid, or null when the flash failed
   * @return true if both phases are there
   */
  private static boolean hasGasAndOil(SystemInterface flashed) {
    return flashed != null && flashed.hasPhaseType("gas") && flashed.hasPhaseType("oil");
  }

  /**
   * Calculates the density of a phase with the same volume correction as the gas volume fraction.
   *
   * @param flashed flashed fluid with corrected volumes
   * @param phase name of a phase in the fluid
   * @return mass divided by corrected volume, in a unit that is the same for all phases
   */
  private static double density(SystemInterface flashed, String phase) {
    return flashed.getPhase(phase).getMass() / flashed.getPhase(phase).getCorrectedVolume();
  }

  /**
   * Checks that a bubble point pressure is a number that a real fluid can have.
   *
   * @param pressure pressure in bara
   * @return true if the pressure is above zero and at most 10000 bara
   */
  static boolean isPossibleBubblePressure(double pressure) {
    return pressure > 0.0 && pressure <= MAX_BUBBLE_PRESSURE;
  }

  /**
   * Finds the pressure where the gas has a given share of the volume.
   *
   * @param fluid fluid, which is not changed
   * @param temperature temperature in Kelvin
   * @param bubblePressure bubble point pressure or an estimate of it in bara
   * @param target gas volume divided by total volume, strictly between zero and one
   * @return pressure in bara, NaN when it is not found
   */
  public static double pressureAtGasVolumeFraction(SystemInterface fluid, double temperature, double bubblePressure,
      double target) {
    if (!(bubblePressure > 0.0) || !Double.isFinite(bubblePressure) || !(target > 0.0 && target < 1.0)) {
      return Double.NaN;
    }
    // A failed flash cannot establish either side of the bracket.
    double upper = 1.01 * bubblePressure;
    for (int i = 0;; i++) {
      double share = gasVolumeFraction(fluid, temperature, upper);
      if (!Double.isFinite(share)) {
        return Double.NaN;
      }
      if (share < target) {
        break;
      }
      if (i == 10) {
        return Double.NaN;
      }
      upper *= 1.2;
    }
    double lower = 0.95 * bubblePressure;
    for (int i = 0;; i++) {
      double share = gasVolumeFraction(fluid, temperature, lower);
      if (!Double.isFinite(share)) {
        return Double.NaN;
      }
      if (share >= target) {
        break;
      }
      if (i == 40) {
        return Double.NaN;
      }
      upper = lower;
      lower *= 0.7;
    }
    while (upper - lower > PRESSURE_TOLERANCE * upper) {
      double middle = 0.5 * (lower + upper);
      double share = gasVolumeFraction(fluid, temperature, middle);
      if (Double.isNaN(share)) {
        return Double.NaN;
      }
      if (share >= target) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    return 0.5 * (lower + upper);
  }

  /**
   * Calculates the share of the volume that is gas.
   *
   * @param fluid fluid, which is not changed
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return gas volume divided by total volume, NaN when the flash fails
   */
  public static double gasVolumeFraction(SystemInterface fluid, double temperature, double pressure) {
    SystemInterface flashed = flash(fluid, temperature, pressure);
    if (flashed == null) {
      return Double.NaN;
    }
    if (!flashed.hasPhaseType("gas")) {
      return 0.0;
    }
    if (flashed.getNumberOfPhases() == 1) {
      return 1.0;
    }
    double share = flashed.getPhase("gas").getCorrectedVolume() / flashed.getCorrectedVolume();
    return share >= 0.0 && share <= 1.0 ? share : Double.NaN;
  }

  /**
   * Flashes a copy of a fluid. Free water is a phase of its own. The corrected volumes of all phases are ready.
   *
   * @param fluid fluid, which is not changed
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return flashed copy, null when the input is not valid or the flash fails
   */
  private static SystemInterface flash(SystemInterface fluid, double temperature, double pressure) {
    if (!(pressure > 0.0) || !Double.isFinite(pressure) || !(temperature > 0.0) || !Double.isFinite(temperature)) {
      return null;
    }
    try {
      SystemInterface copy = fluid.clone();
      copy.setTemperature(temperature);
      copy.setPressure(pressure);
      if (hasWater(fluid)) {
        copy.setMultiPhaseCheck(true);
      }
      copy.init(0);
      new ThermodynamicOperations(copy).TPflash();
      copy.initPhysicalProperties("density");
      return copy;
    } catch (Exception ex) {
      logger.debug("flash failed at {} K and {} bara: {}", temperature, pressure, ex.getMessage());
      return null;
    }
  }

  /**
   * Checks for water.
   *
   * @param fluid fluid to check
   * @return true when the fluid has water that can form a phase
   */
  private static boolean hasWater(SystemInterface fluid) {
    return fluid.hasComponent("water")
        && fluid.getComponent("water").getNumberOfmoles() > 1.0e-10 * fluid.getTotalNumberOfMoles();
  }
}
