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
    if (hasWater(fluid)) {
      double share = gasVolumeFraction(fluid, temperature, 0.99 * pressure);
      if (!Double.isFinite(share)) {
        return Double.NaN;
      }
      if (share < FIRST_GAS) {
        return pressureAtGasVolumeFraction(fluid, temperature, pressure, FIRST_GAS);
      }
    }
    return pressure;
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
    return Double.isNaN(dry) ? Double.NaN : pressureAtGasVolumeFraction(fluid, temperature, dry, FIRST_GAS);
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
    if (!(pressure > 0.0) || !Double.isFinite(pressure) || !(temperature > 0.0) || !Double.isFinite(temperature)) {
      return Double.NaN;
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
      if (!copy.hasPhaseType("gas")) {
        return 0.0;
      }
      if (copy.getNumberOfPhases() == 1) {
        return 1.0;
      }
      copy.initPhysicalProperties("density");
      double share = copy.getPhase("gas").getCorrectedVolume() / copy.getCorrectedVolume();
      return share >= 0.0 && share <= 1.0 ? share : Double.NaN;
    } catch (Exception ex) {
      logger.debug("flash failed at {} K and {} bara: {}", temperature, pressure, ex.getMessage());
      return Double.NaN;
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
