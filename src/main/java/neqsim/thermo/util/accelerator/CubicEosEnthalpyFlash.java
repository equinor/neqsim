package neqsim.thermo.util.accelerator;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Pressure-enthalpy flash of an SRK or PR fluid on the flat-array kernels of {@link CubicEosBatchFlash}.
 *
 * <p>
 * The temperature at which the equilibrium mixture has a given specific enthalpy is found by a secant iteration that is
 * kept inside a bracket once one state on each side of the specification is known. Each iteration is one
 * temperature-pressure flash with phase properties of a single point. No fluid object is cloned or initialised.
 * </p>
 *
 * <p>
 * The solver returns a temperature, not a fluid. A caller that needs the fluid at the result flashes it at that
 * temperature with the ordinary NeqSim flash and compares its enthalpy with the specification, see
 * {@code ThrottlingValve.setFastEnthalpyFlashEnabled}. The model limits are those of {@link CubicEosBatchFlash}:
 * vapour-liquid equilibrium, classic mixing rule, no aqueous or second liquid phase.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class CubicEosEnthalpyFlash {
  /** Lowest temperature the iteration may visit [K]. */
  private static final double MIN_TEMPERATURE = 50.0;

  /** Highest temperature the iteration may visit [K]. */
  private static final double MAX_TEMPERATURE = 2000.0;

  /** Largest temperature change of one iteration [K]. */
  private static final double MAX_STEP = 30.0;

  /** Temperature accuracy at which the iteration stops [K]. */
  private static final double TEMPERATURE_TOLERANCE = 1.0e-9;

  /** Maximum number of flashes of one solve. */
  private static final int MAX_FLASHES = 60;

  /** The batch flash that evaluates one point per iteration on the calling thread. */
  private final CubicEosBatchFlash batch;

  /** Number of components of the fluid model. */
  private final int numberOfComponents;

  /** Work array holding the temperature of the single point [K]. */
  private final double[] temperatureWork = new double[1];

  /** Work array holding the pressure of the single point [bara]. */
  private final double[] pressureWork = new double[1];

  /** Temperature of the latest successful solve [K]. */
  private double temperature = Double.NaN;

  /** Slope of the equilibrium specific enthalpy with temperature at the latest result [J/(kg K)]. */
  private double enthalpySlope = Double.NaN;

  /** Vapour mole fraction at the latest result. */
  private double vapourFraction = Double.NaN;

  /** Enthalpy slope of the latest successful solve, used for the first step of the next one [J/(kg K)]. */
  private double previousSlope = Double.NaN;

  /** Number of flashes used by the latest solve. */
  private int flashes;

  /** Why the latest solve failed, or null when it succeeded. */
  private String failureReason;

  /** Specific enthalpy of the point evaluated last [J/kg]. */
  private double lastEnthalpy;

  /** Vapour mole fraction of the point evaluated last. */
  private double lastVapourFraction;

  /**
   * Create a pressure-enthalpy flash for a fluid model.
   *
   * @param system an SRK or PR fluid with the classic mixing rule set; it is copied, not modified
   * @throws UnsupportedOperationException if the fluid uses a model the kernels do not implement, or its ideal-gas
   * enthalpy is not the standard polynomial
   */
  public CubicEosEnthalpyFlash(SystemInterface system) {
    String reason = unsupportedReason(system);
    if (reason != null) {
      throw new UnsupportedOperationException(reason);
    }
    batch = new CubicEosBatchFlash(system, new JavaBatchFlashBackend(Integer.MAX_VALUE));
    batch.setRigorousFallback(false);
    numberOfComponents = batch.getModel().getNumberOfComponents();
  }

  /**
   * Explain why the kernel pressure-enthalpy flash cannot be used for a fluid.
   *
   * @param system the fluid to check
   * @return null when the fluid is supported, otherwise the reason it is not
   */
  public static String unsupportedReason(SystemInterface system) {
    String reason = CubicEosBatchModel.unsupportedReason(system);
    if (reason != null) {
      return reason;
    }
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      if (!component.isHydrocarbon() && !component.isInert()) {
        return "component " + component.getComponentName() + " can form an aqueous or polar liquid phase";
      }
    }
    try {
      CubicEosBatchModel model = CubicEosBatchModel.fromSystem(system);
      if (!model.supportsProperties()) {
        return model.getPropertiesUnsupportedReason();
      }
    } catch (RuntimeException ex) {
      return ex.toString();
    }
    return null;
  }

  /**
   * Get the number of components of the fluid model.
   *
   * @return the number of components
   */
  public int getNumberOfComponents() {
    return numberOfComponents;
  }

  /**
   * Returns the last successful secant slope used to warm-start subsequent solves.
   *
   * @return slope in J/(kg K), or NaN before a successful solve
   */
  public double getWarmStartSlope() {
    return previousSlope;
  }

  /**
   * Restores the warm-start slope when reconstructing a kernel after a rejected transient trial.
   *
   * @param slope last successful slope in J/(kg K), or NaN for a cold start
   */
  public void restoreWarmStartSlope(double slope) {
    previousSlope = Double.isFinite(slope) && slope > 0.0 ? slope : Double.NaN;
  }

  /**
   * Find the temperature at which the equilibrium mixture has the given specific enthalpy.
   *
   * @param pressureBara the pressure [bara]
   * @param specificEnthalpy the specific enthalpy of the mixture [J/kg], on the enthalpy basis of the NeqSim phases
   * @param temperatureGuess the temperature the iteration starts from [K]
   * @param moleFractions the overall mole fractions of all components; they are normalised
   * @return true when a temperature was found; false when the caller must use the ordinary flash, see
   * {@link #getFailureReason()}
   */
  public boolean solve(double pressureBara, double specificEnthalpy, double temperatureGuess, double[] moleFractions) {
    temperature = Double.NaN;
    enthalpySlope = Double.NaN;
    vapourFraction = Double.NaN;
    flashes = 0;
    failureReason = null;
    if (moleFractions == null || moleFractions.length != numberOfComponents) {
      failureReason = "the composition does not have " + numberOfComponents + " components";
      return false;
    }
    if (!(pressureBara > 0.0) || Double.isNaN(specificEnthalpy) || Double.isInfinite(specificEnthalpy)
        || Double.isNaN(temperatureGuess)) {
      failureReason = "pressure, enthalpy or start temperature is not a valid number";
      return false;
    }
    pressureWork[0] = pressureBara;

    double lowT = Double.NaN;
    double lowF = Double.NaN;
    double highT = Double.NaN;
    double highF = Double.NaN;
    int lastSide = 0;

    double t0 = Math.min(MAX_TEMPERATURE, Math.max(MIN_TEMPERATURE, temperatureGuess));
    if (!evaluate(t0, moleFractions)) {
      return false;
    }
    double f0 = lastEnthalpy - specificEnthalpy;
    double beta0 = lastVapourFraction;
    if (f0 < 0.0) {
      lowT = t0;
      lowF = f0;
    } else {
      highT = t0;
      highF = f0;
    }
    double t1 = t0 + (f0 > 0.0 ? -1.0 : 1.0);
    if (previousSlope > 0.0 && f0 != 0.0) {
      // The slope of the previous solve is close when consecutive calls are neighbouring states of a transient.
      double step = -f0 / previousSlope;
      if (Math.abs(step) < 1.0e-7) {
        step = Math.signum(step) * 1.0e-7;
      }
      t1 = t0 + Math.max(-MAX_STEP, Math.min(MAX_STEP, step));
    }

    while (flashes < MAX_FLASHES) {
      t1 = Math.min(MAX_TEMPERATURE, Math.max(MIN_TEMPERATURE, t1));
      if (t1 == t0) {
        failureReason = "the specified enthalpy is outside the temperature range of the solver";
        return false;
      }
      if (!evaluate(t1, moleFractions)) {
        return false;
      }
      double f1 = lastEnthalpy - specificEnthalpy;
      double beta1 = lastVapourFraction;
      double slope = (f1 - f0) / (t1 - t0);
      if (f1 < 0.0) {
        if (lastSide < 0 && !Double.isNaN(highF)) {
          highF *= 0.5;
        }
        lowT = t1;
        lowF = f1;
        lastSide = -1;
      } else {
        if (lastSide > 0 && !Double.isNaN(lowF)) {
          lowF *= 0.5;
        }
        highT = t1;
        highF = f1;
        lastSide = 1;
      }
      boolean slopeUsable = slope > 0.0 && !Double.isInfinite(slope);
      if (slopeUsable && Math.abs(f1 / slope) <= TEMPERATURE_TOLERANCE) {
        temperature = t1;
        enthalpySlope = slope;
        previousSlope = slope;
        vapourFraction = beta1;
        return true;
      }
      boolean bracketed = !Double.isNaN(lowT) && !Double.isNaN(highT);
      if (bracketed && highT - lowT <= TEMPERATURE_TOLERANCE) {
        // A jump of the enthalpy inside the bracket (different volume root or phase count on its two sides) is not
        // a solution of the specification.
        failureReason = "the enthalpy is discontinuous at " + t1 + " K";
        return false;
      }
      double t2;
      if (slopeUsable) {
        t2 = t1 - f1 / slope;
        if (Math.abs(t2 - t1) > MAX_STEP) {
          t2 = t1 + Math.signum(t2 - t1) * MAX_STEP;
        }
      } else {
        t2 = t1 + (f1 > 0.0 ? -MAX_STEP : MAX_STEP);
      }
      if (bracketed && !(t2 > lowT && t2 < highT)) {
        // Illinois regula falsi: the stale end was halved above, which keeps the bracket contracting.
        t2 = (lowT * highF - highT * lowF) / (highF - lowF);
        if (!(t2 > lowT && t2 < highT)) {
          t2 = 0.5 * (lowT + highT);
        }
      }
      t0 = t1;
      f0 = f1;
      beta0 = beta1;
      t1 = t2;
    }
    failureReason = "no convergence in " + MAX_FLASHES + " flashes (last vapour fraction " + beta0 + ")";
    return false;
  }

  /**
   * Flash the single point at a temperature and store its mixture enthalpy.
   *
   * @param temperatureK the temperature [K]
   * @param moleFractions the overall mole fractions
   * @return true when the point converged
   */
  private boolean evaluate(double temperatureK, double[] moleFractions) {
    temperatureWork[0] = temperatureK;
    flashes++;
    BatchFlashResult result;
    try {
      result = batch.flashWithProperties(temperatureWork, pressureWork, moleFractions);
    } catch (RuntimeException ex) {
      failureReason = ex.toString();
      return false;
    }
    int status = result.getStatus(0);
    if (status != CubicEosKernels.STATUS_SINGLE_PHASE && status != CubicEosKernels.STATUS_TWO_PHASE) {
      failureReason = "the kernel flash did not converge at " + temperatureK + " K";
      return false;
    }
    double beta = result.getVapourFraction(0);
    double enthalpy;
    if (status == CubicEosKernels.STATUS_TWO_PHASE) {
      double vapourMass = beta * result.getVapourProperty(0, CubicEosKernels.PROP_MOLAR_MASS);
      double liquidMass = (1.0 - beta) * result.getLiquidProperty(0, CubicEosKernels.PROP_MOLAR_MASS);
      enthalpy = (vapourMass * result.getVapourProperty(0, CubicEosKernels.PROP_ENTHALPY)
          + liquidMass * result.getLiquidProperty(0, CubicEosKernels.PROP_ENTHALPY)) / (vapourMass + liquidMass);
    } else if (beta > 0.5) {
      enthalpy = result.getVapourProperty(0, CubicEosKernels.PROP_ENTHALPY);
    } else {
      enthalpy = result.getLiquidProperty(0, CubicEosKernels.PROP_ENTHALPY);
    }
    if (Double.isNaN(enthalpy) || Double.isInfinite(enthalpy)) {
      failureReason = "the kernel enthalpy is not a number at " + temperatureK + " K";
      return false;
    }
    lastEnthalpy = enthalpy;
    lastVapourFraction = beta;
    return true;
  }

  /**
   * Get the temperature found by the latest solve.
   *
   * @return the temperature [K], NaN when the latest solve failed
   */
  public double getTemperature() {
    return temperature;
  }

  /**
   * Get the slope of the equilibrium specific enthalpy with temperature at the latest result. It includes the change of
   * phase amounts and compositions, unlike the heat capacity of a fixed-composition phase.
   *
   * @return the slope [J/(kg K)], NaN when the latest solve failed
   */
  public double getEnthalpySlope() {
    return enthalpySlope;
  }

  /**
   * Get the vapour mole fraction at the latest result.
   *
   * @return the vapour mole fraction, NaN when the latest solve failed
   */
  public double getVapourFraction() {
    return vapourFraction;
  }

  /**
   * Get the number of temperature-pressure flashes used by the latest solve.
   *
   * @return the number of flashes
   */
  public int getNumberOfFlashes() {
    return flashes;
  }

  /**
   * Get the reason the latest solve failed.
   *
   * @return null when the latest solve succeeded, otherwise the reason
   */
  public String getFailureReason() {
    return failureReason;
  }
}
