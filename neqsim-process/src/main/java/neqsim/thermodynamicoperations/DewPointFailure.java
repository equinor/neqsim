package neqsim.thermodynamicoperations;

import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;
import neqsim.util.exception.IsNaNException;
import neqsim.util.exception.NoDewPointException;

/**
 * Finds out why a dew point calculation gave no answer.
 *
 * <p>
 * A dew point search fails in the same way when the solver does not converge and when the fluid has no dew point. This
 * class is used only after a failure. It compares the requested temperature with the cricondentherm, or the requested
 * pressure with the cricondenbar:
 * </p>
 * <ol>
 * <li>Above the maximum, TP flashes look for liquid at the requested condition. When they find none, there is no dew
 * point, and the result is a {@link NoDewPointException}. The flashes are needed because the envelope of a lean gas
 * with a small heavy tail can have more than one local maximum.</li>
 * <li>Below the maximum, two phases exist, so the message says that the condition is not the reason.</li>
 * <li>When the maximum is not known, the message names both possible reasons.</li>
 * </ol>
 *
 * <p>
 * All work is done on copies. The fluid of the caller is not changed.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DewPointFailure {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(DewPointFailure.class);

  /** Class name shown in the messages. */
  private static final String SOURCE = "ThermodynamicOperations";
  /**
   * Largest number of components for which a complete envelope is traced when the direct search for the maxima fails. A
   * trace takes about 10 ms for a few components, but several seconds for 80, and a caller can fail at many conditions.
   */
  private static final int MAX_TRACED_COMPONENTS = 10;
  /**
   * Largest number of components for which the maxima are searched at all. With 83 components the direct search took 80
   * to 230 ms and found nothing.
   */
  private static final int MAX_SEARCHED_COMPONENTS = 40;
  /** Number of TP flashes that look for liquid above the envelope maximum. */
  private static final int NUMBER_OF_CHECKS = 10;
  /** Lowest pressure of the TP flashes as a fraction of the pressure at the cricondentherm. */
  private static final double LOWEST_PRESSURE_FRACTION = 0.1;
  /** Highest pressure of the TP flashes as a multiple of the cricondenbar. */
  private static final double HIGHEST_PRESSURE_FACTOR = 1.5;
  /** Lowest temperature of the TP flashes as a fraction of the temperature at the cricondenbar. */
  private static final double LOWEST_TEMPERATURE_FRACTION = 0.9;
  /** Highest temperature of the TP flashes as a multiple of the cricondentherm. */
  private static final double HIGHEST_TEMPERATURE_FACTOR = 1.05;
  /** Start temperature in K for the copies, because a failed search can leave a useless value in the fluid. */
  private static final double NEUTRAL_TEMPERATURE = 298.15;
  /** Start pressure in bara for the copies, because a failed search can leave a useless value in the fluid. */
  private static final double NEUTRAL_PRESSURE = 10.0;

  /** Not used. */
  private DewPointFailure() {
  }

  /**
   * Describe a dew point pressure calculation that gave no answer.
   *
   * @param system fluid after the failed calculation, at the requested temperature
   * @param methodName calculation that failed
   * @return exception that gives the reason as far as it is known
   */
  static IsNaNException forPressure(SystemInterface system, String methodName) {
    double temperature = system.getTemperature();
    String request = String.format(Locale.ROOT, "at %s", kelvinAndCelsius(temperature));
    SystemInterface copy = neutralCopy(system);
    EnvelopeExtrema extrema = findExtrema(copy);
    if (extrema == null) {
      return new IsNaNException(SOURCE, methodName,
          "no dew point pressure was found " + request
              + ". Either the solver did not converge, or the fluid has no dew "
              + "point at this temperature because it is above the cricondentherm. calcPTphaseEnvelope shows which");
    }
    String limit = String.format(Locale.ROOT, "the cricondentherm of %s, which is at %.2f bara",
        kelvinAndCelsius(extrema.cricondentherm()), extrema.pressureAtCricondentherm());
    if (temperature <= extrema.cricondentherm()) {
      return notConverged(methodName,
          "no dew point pressure was found " + request + ". The temperature is below " + limit, "pressures");
    }
    double lowest = LOWEST_PRESSURE_FRACTION * extrema.pressureAtCricondentherm();
    double highest = HIGHEST_PRESSURE_FACTOR * extrema.cricondenbar();
    for (int i = 0; i < NUMBER_OF_CHECKS; i++) {
      double pressure = lowest * Math.pow(highest / lowest, i / (NUMBER_OF_CHECKS - 1.0));
      if (!isSinglePhase(copy, temperature, pressure)) {
        return phasesAboveMaximum(methodName, "no dew point pressure was found " + request, temperature, pressure);
      }
    }
    return new NoDewPointException(SOURCE, methodName,
        "no dew point pressure exists " + request + ", because the temperature is above " + limit
            + ". The fluid has one phase at every pressure there",
        extrema.cricondentherm(), extrema.pressureAtCricondentherm());
  }

  /**
   * Describe a dew point temperature calculation that gave no answer.
   *
   * @param system fluid after the failed calculation, at the requested pressure
   * @param methodName calculation that failed
   * @return exception that gives the reason as far as it is known
   */
  static IsNaNException forTemperature(SystemInterface system, String methodName) {
    double pressure = system.getPressure();
    String request = String.format(Locale.ROOT, "at %.2f bara", pressure);
    SystemInterface copy = neutralCopy(system);
    EnvelopeExtrema extrema = findExtrema(copy);
    if (extrema == null) {
      return new IsNaNException(SOURCE, methodName,
          "no dew point temperature was found " + request + ". Either the solver did not converge, or the fluid has no "
              + "dew point at this pressure because it is above the cricondenbar. calcPTphaseEnvelope shows which");
    }
    String limit = String.format(Locale.ROOT, "the cricondenbar of %.2f bara, which is at %s", extrema.cricondenbar(),
        kelvinAndCelsius(extrema.temperatureAtCricondenbar()));
    if (pressure <= extrema.cricondenbar()) {
      return notConverged(methodName,
          "no dew point temperature was found " + request + ". The pressure is below " + limit, "temperatures");
    }
    double lowest = LOWEST_TEMPERATURE_FRACTION * extrema.temperatureAtCricondenbar();
    double highest = HIGHEST_TEMPERATURE_FACTOR * extrema.cricondentherm();
    for (int i = 0; i < NUMBER_OF_CHECKS; i++) {
      double temperature = lowest + (highest - lowest) * i / (NUMBER_OF_CHECKS - 1.0);
      if (!isSinglePhase(copy, temperature, pressure)) {
        return phasesAboveMaximum(methodName, "no dew point temperature was found " + request, temperature, pressure);
      }
    }
    return new NoDewPointException(SOURCE, methodName,
        "no dew point temperature exists " + request + ", because the pressure is above " + limit
            + ". Cooling the gas at this pressure gives a dense fluid without a dew point",
        extrema.temperatureAtCricondenbar(), extrema.cricondenbar());
  }

  /**
   * Describe a failure at a condition where the fluid can have two phases.
   *
   * @param methodName calculation that failed
   * @param start first part of the message
   * @param variable what varies along the requested line, in plural
   * @return exception that does not blame the requested condition
   */
  private static IsNaNException notConverged(String methodName, String start, String variable) {
    return new IsNaNException(SOURCE, methodName,
        start + ", so gas and liquid exist together at some " + variable + ". Either the solver did not converge, or "
            + "the two-phase region ends in bubble points here. calcPTphaseEnvelope shows which");
  }

  /**
   * Describe a failure where TP flashes contradict the envelope maximum.
   *
   * @param methodName calculation that failed
   * @param start first part of the message
   * @param temperature temperature in K where more than one phase was found
   * @param pressure pressure in bara where more than one phase was found
   * @return exception that names the condition with more than one phase
   */
  private static IsNaNException phasesAboveMaximum(String methodName, String start, double temperature,
      double pressure) {
    return new IsNaNException(SOURCE, methodName,
        String.format(Locale.ROOT,
            "%s, but a TP flash at %s and %.2f bara did not give one phase. The solver did not converge, or this is a "
                + "boundary of another kind. Check the phases with TP flashes around this point",
            start, kelvinAndCelsius(temperature), pressure));
  }

  /**
   * Copy the fluid without the temperature and pressure that the failed search left behind.
   *
   * @param system fluid after the failed calculation
   * @return copy at a neutral temperature and pressure
   */
  private static SystemInterface neutralCopy(SystemInterface system) {
    SystemInterface copy = system.clone();
    copy.setTemperature(NEUTRAL_TEMPERATURE);
    copy.setPressure(NEUTRAL_PRESSURE);
    return copy;
  }

  /**
   * Find the cricondentherm and the cricondenbar when they limit the dew points of the fluid.
   *
   * <p>
   * With ions, chemical reactions, water, alcohols or glycols, liquid can form outside the hydrocarbon envelope. Its
   * maxima are then not a limit, and are not used.
   * </p>
   *
   * @param fluid fluid at a neutral temperature and pressure
   * @return maxima, or null when they are unknown or not a limit
   */
  private static EnvelopeExtrema findExtrema(SystemInterface fluid) {
    if (fluid.isChemicalSystem()) {
      return null;
    }
    int activeComponents = 0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (!(fluid.getComponent(i).getNumberOfmoles() > 0.0)) {
        continue;
      }
      if (fluid.getComponent(i).getIonicCharge() != 0
          || PTPhaseEnvelopeMichelsen.isAqueousComponent(fluid.getComponent(i).getComponentName())) {
        return null;
      }
      activeComponents++;
    }
    if (activeComponents < 2 || activeComponents > MAX_SEARCHED_COMPONENTS) {
      return null;
    }
    try {
      return activeComponents <= MAX_TRACED_COMPONENTS ? EnvelopeExtrema.calculate(fluid)
          : EnvelopeExtrema.calculateWithoutTrace(fluid);
    } catch (RuntimeException failure) {
      // The caller already has a failure to report. An unknown maximum only makes that report less specific.
      logger.debug("The envelope maxima are not known for the failed dew point", failure);
      return null;
    }
  }

  /**
   * Check the number of phases with a TP flash.
   *
   * @param fluid fluid to copy
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return true only if the flash succeeds and gives one phase
   */
  private static boolean isSinglePhase(SystemInterface fluid, double temperature, double pressure) {
    SystemInterface copy = fluid.clone();
    copy.setTemperature(temperature);
    copy.setPressure(pressure);
    try {
      new ThermodynamicOperations(copy).TPflash();
    } catch (RuntimeException failure) {
      logger.debug("TP flash at {} K and {} bara failed", temperature, pressure, failure);
      return false;
    }
    return copy.getNumberOfPhases() == 1;
  }

  /**
   * Write a temperature in both units.
   *
   * @param temperature temperature in K
   * @return text such as "273.15 K (0.00 C)"
   */
  private static String kelvinAndCelsius(double temperature) {
    return String.format(Locale.ROOT, "%.2f K (%.2f C)", temperature, temperature - 273.15);
  }
}
