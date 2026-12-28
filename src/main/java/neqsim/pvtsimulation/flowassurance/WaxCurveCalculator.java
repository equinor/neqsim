package neqsim.pvtsimulation.flowassurance;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Calculator for wax fraction curves with monotonicity enforcement.
 *
 * <p>
 * This class calculates the wax weight fraction as a function of temperature at a given pressure, using NeqSim's
 * thermodynamic wax models. The resulting curve is post-processed to enforce physical monotonicity as an optional
 * presentation convention. Raw results and missing points remain available; smoothing is not thermodynamic validation,
 * especially near condensate phase transitions.
 * </p>
 *
 * <p>
 * Key features:
 * </p>
 * <ul>
 * <li>Wax Appearance Temperature (WAT) determination</li>
 * <li>Full wax fraction vs temperature curve</li>
 * <li>Monotonicity enforcement to remove numerical artifacts</li>
 * <li>Multiple pressure evaluation for pipeline conditions</li>
 * </ul>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * SystemInterface fluid = new SystemSrkEos(273.15 + 80, 100.0);
 * // ... add components including wax-forming n-paraffins ...
 * fluid.setMixingRule("classic");
 *
 * WaxCurveCalculator calc = new WaxCurveCalculator(fluid);
 * calc.setPressure(100.0); // bara
 * calc.setTemperatureRange(-10.0, 80.0, 1.0); // C
 * calc.calculate();
 *
 * double wat = calc.getWaxAppearanceTemperatureC();
 * double[] temps = calc.getTemperaturesC();
 * double[] fractions = calc.getWaxWeightFractions();
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class WaxCurveCalculator {

  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(WaxCurveCalculator.class);

  /** The fluid system to evaluate. */
  private SystemInterface fluid;

  /** Pressure for wax calculations [bara]. */
  private double pressureBara = 100.0;

  /** Temperature range start [C]. */
  private double tempStartC = -10.0;

  /** Temperature range end [C]. */
  private double tempEndC = 80.0;

  /** Temperature step size [C]. */
  private double tempStepC = 1.0;

  /** Calculated temperatures [C]. */
  private double[] temperaturesC;

  /** Raw wax weight fractions (before monotonicity enforcement). */
  private double[] rawWaxFractions;

  /** Per-point failure messages, null for successful points. */
  private String[] failureMessages;

  /** Monotonicity-enforced wax weight fractions. */
  private double[] waxFractions;
  private double refinementToleranceC = 0.05;

  /**
   * Sets maximum raw onset bracket width. Zero selects the legacy interpolation.
   *
   * @param toleranceC nonnegative degrees Celsius
   */
  public void setOnsetToleranceC(double toleranceC) {
    if (!Double.isFinite(toleranceC) || toleranceC < 0)
      throw new IllegalArgumentException("Invalid onset tolerance");
    refinementToleranceC = toleranceC;
  }

  /**
   * Evaluate conserved mass fraction at a profile point without changing the fluid or stored grid.
   *
   * @param temperatureC local temperature
   * @param pressureBara local pressure
   * @return wax mass per total mass
   */
  public double fractionAt(double temperatureC, double pressureBara) {
    validatePressure(pressureBara);
    if (!Double.isFinite(temperatureC) || temperatureC <= -273.15)
      throw new IllegalArgumentException("Invalid profile temperature");
    return evaluateWaxFraction(temperatureC, pressureBara);
  }

  /** Calculated WAT [C]. */
  private double watC = Double.NaN;

  /**
   * Outcome of locating the onset on the raw temperature grid.
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  public enum OnsetStatus {
    /** The temperature grid has not been evaluated. */
    NOT_CALCULATED,
    /** Successful samples bracketed an onset. */
    ONSET_FOUND,
    /** Wax is already present at the warm boundary. */
    WAX_AT_WARM_BOUNDARY,
    /** All samples succeeded and none contained wax above the onset threshold. */
    NO_WAX_IN_RANGE,
    /** A failed flash or refinement left the onset undetermined. */
    FLASH_FAILED
  }

  /** Result of the most recent onset search. */
  private OnsetStatus onsetStatus = OnsetStatus.NOT_CALCULATED;

  /** Number of successful calculations. */
  private int successCount = 0;

  /** Number of failed calculations. */
  private int failCount = 0;

  /** Number of monotonicity corrections applied. */
  private int monotonicityCorrections = 0;

  /** Whether to enforce monotonicity. */
  private boolean enforceMonotonicity = true;

  /**
   * Creates a new WaxCurveCalculator.
   *
   * @param fluid the thermodynamic system (must have wax-forming components)
   */
  public WaxCurveCalculator(SystemInterface fluid) {
    if (fluid == null) {
      throw new IllegalArgumentException("A fluid is required");
    }
    this.fluid = fluid;
  }

  /**
   * Sets the pressure for wax calculations.
   *
   * @param pressureBara finite positive absolute pressure in bara
   */
  public void setPressure(double pressureBara) {
    validatePressure(pressureBara);
    this.pressureBara = pressureBara;
  }

  /**
   * Sets the temperature range for the wax curve.
   *
   * @param startC lower temperature [C]
   * @param endC upper temperature [C]
   * @param stepC positive finite temperature step [C], clamped to at least 0.1 C
   */
  public void setTemperatureRange(double startC, double endC, double stepC) {
    validateTemperature(startC);
    validateTemperature(endC);
    if (endC <= startC || !Double.isFinite(stepC) || stepC <= 0.0
        || Math.ceil((endC - startC) / Math.max(0.1, stepC)) > 10000) {
      throw new IllegalArgumentException("Require start < end, positive finite step and at most 10001 points");
    }
    this.tempStartC = startC;
    this.tempEndC = endC;
    this.tempStepC = Math.abs(stepC);
    if (this.tempStepC < 0.1) {
      this.tempStepC = 0.1;
    }
  }

  /**
   * Sets whether to enforce monotonicity on the wax fraction curve.
   *
   * @param enforce true to enforce monotonicity (default)
   */
  public void setEnforceMonotonicity(boolean enforce) {
    this.enforceMonotonicity = enforce;
  }

  /**
   * Calculates the wax fraction curve.
   *
   * <p>
   * Evaluates wax weight fraction at each temperature point from high to low temperature. The curve is then optionally
   * post-processed to enforce monotonicity.
   * </p>
   */
  public void calculate() {
    int nPoints = (int) Math.ceil((tempEndC - tempStartC) / tempStepC) + 1;
    nPoints = Math.max(nPoints, 2);

    temperaturesC = new double[nPoints];
    rawWaxFractions = new double[nPoints];
    waxFractions = new double[nPoints];
    failureMessages = new String[nPoints];
    monotonicityCorrections = 0;

    successCount = 0;
    failCount = 0;

    // Calculate from high T to low T
    for (int i = 0; i < nPoints; i++) {
      double tempC = tempEndC - i * tempStepC;
      if (tempC < tempStartC) {
        tempC = tempStartC;
      }
      temperaturesC[i] = tempC;

      try {
        rawWaxFractions[i] = evaluateWaxFraction(tempC, pressureBara);
        successCount++;
      } catch (Exception e) {
        logger.debug("Wax flash failed at T={}C, P={}bara: {}", tempC, pressureBara, e.getMessage());
        rawWaxFractions[i] = Double.NaN;
        failureMessages[i] = "T=" + tempC + " C, P=" + pressureBara + " bara: " + e.getMessage();
        failCount++;
      }
    }

    // Apply monotonicity enforcement
    System.arraycopy(rawWaxFractions, 0, waxFractions, 0, nPoints);
    if (enforceMonotonicity) {
      enforceMonotonicity(waxFractions);
    }

    // Use only adjacent successful raw samples, never smoothed or failed values.
    watC = Double.NaN;
    onsetStatus = OnsetStatus.NO_WAX_IN_RANGE;
    for (int i = 0; i < nPoints; i++) {
      if (!Double.isFinite(rawWaxFractions[i])) {
        // A failed warm point can hide an earlier onset: no reliable curve WAT.
        onsetStatus = OnsetStatus.FLASH_FAILED;
        break;
      }
      if (rawWaxFractions[i] > 1e-8) {
        if (i > 0 && rawWaxFractions[i - 1] <= 1e-8) {
          if (refinementToleranceC > 0) {
            double cold = temperaturesC[i], warm = temperaturesC[i - 1];
            try {
              for (int step = 0; step < 40 && warm - cold > refinementToleranceC; step++) {
                double mid = (cold + warm) * 0.5;
                double x = evaluateWaxFraction(mid, pressureBara);
                if (!Double.isFinite(x))
                  throw new IllegalStateException("Non-finite onset flash");
                if (x > 1e-8)
                  cold = mid;
                else
                  warm = mid;
              }
              if (warm - cold <= refinementToleranceC)
                watC = (cold + warm) * 0.5;
            } catch (RuntimeException ex) {
              failureMessages[i] = "Onset refinement failed: " + ex.getMessage();
            }
            onsetStatus = Double.isFinite(watC) ? OnsetStatus.ONSET_FOUND : OnsetStatus.FLASH_FAILED;
            break;
          }
          double f1 = rawWaxFractions[i - 1];
          double f2 = rawWaxFractions[i];
          watC = temperaturesC[i - 1] + (temperaturesC[i] - temperaturesC[i - 1]) * (1e-8 - f1) / (f2 - f1);
          onsetStatus = OnsetStatus.ONSET_FOUND;
        } else {
          onsetStatus = OnsetStatus.WAX_AT_WARM_BOUNDARY;
        }
        break;
      }
    }
  }

  /**
   * Evaluates one independent wax flash and checks finite, conserved phase inventories.
   *
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @return wax mass divided by total feed mass
   */
  double evaluateWaxFraction(double temperatureC, double pressure) {
    SystemInterface trial = fluid.clone();
    if (!trial.isMultiphaseWaxCheck()) {
      throw new IllegalStateException("Configure a wax phase and setMultiphaseWaxCheck(true) before calculation");
    }
    if (trial.getPhases().length <= 5 || trial.getPhases()[5] == null
        || trial.getPhases()[5].getType() != PhaseType.WAX) {
      throw new IllegalStateException("Configure addSolidComplexPhase(\"wax\") before calculation");
    }
    trial.setTemperature(temperatureC + 273.15);
    trial.setPressure(pressure);
    trial.setMultiPhaseCheck(true);
    trial.init(0);
    double totalMoles = trial.getTotalNumberOfMoles();
    if (!Double.isFinite(totalMoles) || totalMoles <= 0.0) {
      throw new IllegalStateException("Wax flash requires positive finite feed moles");
    }
    double[] feed = new double[trial.getNumberOfComponents()];
    for (int i = 0; i < feed.length; i++) {
      feed[i] = trial.getPhase(0).getComponent(i).getNumberOfmoles();
    }
    new ThermodynamicOperations(trial).TPflash();
    double totalMass = 0.0;
    double waxMass = 0.0;
    double[] recovered = new double[feed.length];
    for (int p = 0; p < trial.getNumberOfPhases(); p++) {
      double phaseMoles = trial.getPhase(p).getNumberOfMolesInPhase();
      double mass = phaseMoles * trial.getPhase(p).getMolarMass();
      if (!Double.isFinite(mass) || mass < 0.0) {
        throw new IllegalStateException("Invalid phase mass");
      }
      totalMass += mass;
      if ("wax".equalsIgnoreCase(trial.getPhase(p).getPhaseTypeName())) {
        waxMass += mass;
      }
      double sum = 0.0;
      for (int i = 0; i < feed.length; i++) {
        double fraction = trial.getPhase(p).getComponent(i).getx();
        if (!Double.isFinite(fraction) || fraction < 0.0 || fraction > 1.0) {
          throw new IllegalStateException("Invalid phase composition");
        }
        sum += fraction;
        recovered[i] += phaseMoles * fraction;
      }
      if (Math.abs(sum - 1.0) > 1e-6) {
        throw new IllegalStateException("Unnormalized phase composition");
      }
    }
    for (int i = 0; i < feed.length; i++) {
      if (!Double.isFinite(feed[i]) || Math.abs(recovered[i] - feed[i]) / totalMoles > 1e-6) {
        throw new IllegalStateException("Component balance failed for component " + i);
      }
    }
    if (!Double.isFinite(totalMass) || totalMass <= 0.0) {
      throw new IllegalStateException("Invalid total phase mass");
    }
    return waxMass / totalMass;
  }

  /**
   * Checks an absolute pressure.
   *
   * @param pressure pressure in bara
   */
  private static void validatePressure(double pressure) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      throw new IllegalArgumentException("Pressure must be finite and positive in bara");
    }
  }

  /**
   * Checks an absolute temperature supplied in Celsius.
   *
   * @param temperature temperature in Celsius
   */
  private static void validateTemperature(double temperature) {
    if (!Double.isFinite(temperature) || temperature <= -273.15) {
      throw new IllegalArgumentException("Temperature must be finite and above absolute zero");
    }
  }

  /**
   * Enforces monotonicity on the wax fraction array.
   *
   * <p>
   * Since temperatures are stored from high to low, wax fractions should be non-decreasing (index 0 = highest T =
   * lowest wax). This method corrects any violations by replacing decreasing values with the previous maximum.
   * </p>
   *
   * @param fractions the wax fraction array to enforce monotonicity on (modified in place)
   */
  private void enforceMonotonicity(double[] fractions) {
    monotonicityCorrections = 0;
    double maxSoFar = 0.0;

    for (int i = 0; i < fractions.length; i++) {
      if (!Double.isFinite(fractions[i])) {
        // Never smooth across a missing point.
        maxSoFar = 0.0;
        continue;
      }
      if (fractions[i] < maxSoFar) {
        fractions[i] = maxSoFar;
        monotonicityCorrections++;
      } else {
        maxSoFar = fractions[i];
      }
    }

    if (monotonicityCorrections > 0) {
      logger.info("Applied {} monotonicity corrections to wax curve", monotonicityCorrections);
    }
  }

  /**
   * Calculates WAT using NeqSim's built-in calcWAT method.
   *
   * @return WAT in Celsius, or NaN if calculation fails
   */
  public double calculateWAT() {
    try {
      SystemInterface tempFluid = fluid.clone();
      tempFluid.setPressure(pressureBara);
      ThermodynamicOperations ops = new ThermodynamicOperations(tempFluid);
      ops.calcWAT();
      double watK = tempFluid.getTemperature();
      return watK - 273.15;
    } catch (Exception e) {
      logger.warn("WAT calculation failed: {}", e.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Calculates wax fraction at multiple pressures for a pipeline profile.
   *
   * @param pressuresBara array of pressures [bara]
   * @param temperatureC temperature [C]
   * @return map of pressure to wax weight fraction
   */
  public Map<Double, Double> calculateAtMultiplePressures(double[] pressuresBara, double temperatureC) {
    validateTemperature(temperatureC);
    if (pressuresBara == null) {
      throw new IllegalArgumentException("Pressures are required");
    }
    for (double pressure : pressuresBara) {
      validatePressure(pressure);
    }
    Map<Double, Double> results = new LinkedHashMap<Double, Double>();
    for (double pressure : pressuresBara) {
      try {
        results.put(pressure, evaluateWaxFraction(temperatureC, pressure));
      } catch (Exception e) {
        logger.debug("Wax flash failed at T={}C, P={}bara: {}", temperatureC, pressure, e.getMessage());
        results.put(pressure, Double.NaN);
      }
    }

    return results;
  }

  // ============================================================================
  // Static Monotonicity Utility Methods
  // ============================================================================

  /**
   * Enforces monotonically non-decreasing values on an array.
   *
   * <p>
   * Each element is replaced with the running maximum. Use this for wax fractions that should increase with decreasing
   * temperature when temperatures are sorted descending.
   * </p>
   *
   * @param values array of values to enforce (modified in place)
   * @return number of corrections made
   */
  public static int enforceNonDecreasing(double[] values) {
    int corrections = 0;
    double maxSoFar = values.length > 0 ? values[0] : 0.0;

    for (int i = 1; i < values.length; i++) {
      if (values[i] < maxSoFar) {
        values[i] = maxSoFar;
        corrections++;
      } else {
        maxSoFar = values[i];
      }
    }
    return corrections;
  }

  /**
   * Enforces monotonically non-increasing values on an array.
   *
   * <p>
   * Each element is replaced with the running minimum. Use this for properties that should decrease with a monotonic
   * independent variable.
   * </p>
   *
   * @param values array of values to enforce (modified in place)
   * @return number of corrections made
   */
  public static int enforceNonIncreasing(double[] values) {
    int corrections = 0;
    double minSoFar = values.length > 0 ? values[0] : 0.0;

    for (int i = 1; i < values.length; i++) {
      if (values[i] > minSoFar) {
        values[i] = minSoFar;
        corrections++;
      } else {
        minSoFar = values[i];
      }
    }
    return corrections;
  }

  /**
   * Counts the number of monotonicity violations in an array.
   *
   * @param values the array to check
   * @param nonDecreasing true to check for non-decreasing, false for non-increasing
   * @return number of violations
   */
  public static int countMonotonicityViolations(double[] values, boolean nonDecreasing) {
    int violations = 0;
    for (int i = 1; i < values.length; i++) {
      if (nonDecreasing && values[i] < values[i - 1]) {
        violations++;
      } else if (!nonDecreasing && values[i] > values[i - 1]) {
        violations++;
      }
    }
    return violations;
  }

  // ============================================================================
  // Getters
  // ============================================================================

  /**
   * Gets the calculated temperatures in Celsius.
   *
   * @return temperature array [C]
   */
  public double[] getTemperaturesC() {
    return temperaturesC != null ? Arrays.copyOf(temperaturesC, temperaturesC.length) : null;
  }

  /**
   * Gets the raw (unprocessed) wax weight fractions.
   *
   * @return raw wax fraction array
   */
  public double[] getRawWaxFractions() {
    return rawWaxFractions != null ? Arrays.copyOf(rawWaxFractions, rawWaxFractions.length) : null;
  }

  /**
   * Gets per-point flash failures; successful points have null entries.
   *
   * @return a defensive copy of failure messages, or null before calculation
   */
  public String[] getFailureMessages() {
    return failureMessages == null ? null : Arrays.copyOf(failureMessages, failureMessages.length);
  }

  /**
   * Gets the monotonicity-enforced wax weight fractions.
   *
   * @return enforced wax fraction array
   */
  public double[] getWaxWeightFractions() {
    return waxFractions != null ? Arrays.copyOf(waxFractions, waxFractions.length) : null;
  }

  /**
   * Gets the calculated Wax Appearance Temperature.
   *
   * @return interpolated grid onset in Celsius, or NaN if failed warm trials or the grid prevent bracketing
   */
  public double getWaxAppearanceTemperatureC() {
    return watC;
  }

  /**
   * Returns why the most recent onset search did or did not produce a temperature.
   *
   * @return onset search outcome based on successful raw samples
   */
  public OnsetStatus getOnsetStatus() {
    return onsetStatus;
  }

  /**
   * Gets the number of successful flash calculations.
   *
   * @return success count
   */
  public int getSuccessCount() {
    return successCount;
  }

  /**
   * Gets the number of failed flash calculations.
   *
   * @return fail count
   */
  public int getFailCount() {
    return failCount;
  }

  /**
   * Gets the number of monotonicity corrections applied.
   *
   * @return correction count
   */
  public int getMonotonicityCorrections() {
    return monotonicityCorrections;
  }

  /**
   * Gets the pressure used for calculations.
   *
   * @return pressure [bara]
   */
  public double getPressureBara() {
    return pressureBara;
  }
}
