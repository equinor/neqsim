package neqsim.process.mechanicaldesign.heatexchanger;

/**
 * Flow-induced vibration analysis for shell and tube heat exchangers.
 *
 * <p>
 * Screens three vibration mechanisms using the existing TEMA RCB-4.6 and industry-practice correlations:
 * </p>
 * <ul>
 * <li><b>Vortex shedding</b> - Von Karman vortices at specific Strouhal frequencies</li>
 * <li><b>Fluid-elastic instability</b> - Connors criterion for critical velocity</li>
 * <li><b>Acoustic resonance</b> - Standing waves in shell cavity</li>
 * </ul>
 *
 * <p>
 * This screening does not assess turbulent buffeting and is not a complete vibration design qualification. A critical
 * or unassessed mechanism requires engineering review.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class VibrationAnalysis {

  /** Strouhal number for tube banks (typical range 0.2-0.5). */
  private static final double STROUHAL_DEFAULT = 0.22;

  /** Connors instability constant for various pitch patterns. */
  private static final double CONNORS_TRIANGULAR = 3.3;
  private static final double CONNORS_SQUARE = 3.4;

  /** Safety margin for fluid-elastic instability (TEMA recommendation). */
  private static final double FLUIDELASTIC_SAFETY_FACTOR = 0.5;

  /**
   * Private constructor to prevent instantiation.
   */
  private VibrationAnalysis() {
  }

  /**
   * Calculates the natural frequency of a straight tube span using beam vibration theory.
   *
   * <p>
   * f_n = C_n / (2 * pi) * sqrt(E * I / (rho_eff * A * L^4))
   * </p>
   * <ul>
   * <li>Simply supported (pinned-pinned): C_n = pi^2 = 9.87</li>
   * <li>Fixed-fixed: C_n = 22.37</li>
   * <li>Clamped-simply supported: C_n = 15.42</li>
   * </ul>
   *
   * @param tubeOD tube outer diameter (m)
   * @param tubeID tube inner diameter (m)
   * @param unsupportedSpan distance between supports (m)
   * @param tubeMaterialE Young's modulus of tube material (Pa)
   * @param tubeDensity tube material density (kg/m3)
   * @param fluidDensityTube density of fluid inside tube (kg/m3)
   * @param fluidDensityShell density of fluid on shell side (kg/m3)
   * @param endCondition boundary condition: "pinned", "fixed", or "clamped-pinned"
   * @return natural frequency (Hz)
   */
  public static double calcNaturalFrequency(double tubeOD, double tubeID, double unsupportedSpan, double tubeMaterialE,
      double tubeDensity, double fluidDensityTube, double fluidDensityShell, String endCondition) {
    if (tubeOD <= 0 || tubeID >= tubeOD || unsupportedSpan <= 0 || tubeMaterialE <= 0) {
      return 0.0;
    }

    // Second moment of area (tube cross-section)
    double I = Math.PI / 64.0 * (Math.pow(tubeOD, 4) - Math.pow(tubeID, 4));

    // Cross-sectional area
    double aTube = Math.PI / 4.0 * (tubeOD * tubeOD - tubeID * tubeID);
    double aCore = Math.PI / 4.0 * tubeID * tubeID;

    // Effective mass per unit length (tube metal + internal fluid + hydrodynamic mass)
    double mMetal = tubeDensity * aTube;
    double mInternal = fluidDensityTube * aCore;
    double mHydro = fluidDensityShell * Math.PI / 4.0 * tubeOD * tubeOD;
    // Hydrodynamic mass coefficient ~ 1.0 for tube banks
    double mEff = mMetal + mInternal + 1.0 * mHydro;

    if (mEff <= 0) {
      return 0.0;
    }

    // Eigenvalue constant
    double Cn;
    if ("fixed".equalsIgnoreCase(endCondition)) {
      Cn = 22.37;
    } else if ("clamped-pinned".equalsIgnoreCase(endCondition)) {
      Cn = 15.42;
    } else {
      // Default: pinned-pinned (simply supported)
      Cn = 9.87;
    }

    double fn = Cn / (2.0 * Math.PI) * Math.sqrt(tubeMaterialE * I / (mEff * Math.pow(unsupportedSpan, 4)));
    return fn;
  }

  /**
   * Calculates the vortex shedding frequency for crossflow over a tube bank.
   *
   * <p>
   * f_vs = St * V_crossflow / d_o
   * </p>
   *
   * @param crossflowVelocity shell-side crossflow velocity (m/s)
   * @param tubeOD tube outer diameter (m)
   * @param tubePitch tube pitch (m)
   * @return vortex shedding frequency (Hz)
   */
  public static double calcVortexSheddingFrequency(double crossflowVelocity, double tubeOD, double tubePitch) {
    if (tubeOD <= 0 || crossflowVelocity <= 0) {
      return 0.0;
    }

    // Effective Strouhal number adjusted for pitch ratio
    double pitchRatio = tubePitch / tubeOD;
    double St = STROUHAL_DEFAULT;
    if (pitchRatio > 1.0 && pitchRatio < 3.0) {
      // Fitzhugh's correlation for tube banks
      St = 0.22 * (1.0 + 0.2 / (pitchRatio - 0.8));
    }

    return St * crossflowVelocity / tubeOD;
  }

  /**
   * Calculates the critical velocity for fluid-elastic instability using Connors' criterion.
   *
   * <p>
   * V_crit = K * f_n * d_o * sqrt(2 * pi * zeta * m_eff / (rho * d_o^2))
   * </p>
   *
   * <p>
   * where K is Connors' constant (typically 3.3 for triangular, 3.4 for square pitch).
   * </p>
   *
   * @param naturalFrequency tube natural frequency (Hz)
   * @param tubeOD tube outer diameter (m)
   * @param dampingRatio logarithmic decrement of damping (typical 0.01-0.05)
   * @param effectiveMassPerLength effective tube mass per unit length (kg/m)
   * @param shellFluidDensity shell-side fluid density (kg/m3)
   * @param triangularPitch true for triangular layout, false for square
   * @return critical velocity for instability (m/s)
   */
  public static double calcCriticalVelocityConnors(double naturalFrequency, double tubeOD, double dampingRatio,
      double effectiveMassPerLength, double shellFluidDensity, boolean triangularPitch) {
    if (naturalFrequency <= 0 || tubeOD <= 0 || shellFluidDensity <= 0) {
      return Double.MAX_VALUE;
    }

    double K = triangularPitch ? CONNORS_TRIANGULAR : CONNORS_SQUARE;
    double massRatio = effectiveMassPerLength / (shellFluidDensity * tubeOD * tubeOD);

    return K * naturalFrequency * tubeOD * Math.sqrt(2.0 * Math.PI * dampingRatio * massRatio);
  }

  /**
   * Calculates the acoustic resonance frequency of the shell cavity.
   *
   * <p>
   * f_ac = n * c / (2 * W_eff) for standing waves across the shell
   * </p>
   *
   * @param shellID shell inside diameter (m)
   * @param sonicVelocity speed of sound in shell-side fluid (m/s)
   * @param mode acoustic mode number (1, 2, 3, ...)
   * @return acoustic resonance frequency (Hz)
   */
  public static double calcAcousticFrequency(double shellID, double sonicVelocity, int mode) {
    if (shellID <= 0 || sonicVelocity <= 0 || mode < 1) {
      return 0.0;
    }

    // Effective width considering tube presence (Blevins correction)
    // Typically c_eff = c * sqrt(1 - sigma) where sigma is area fraction
    // Simplified: use shell ID directly
    return mode * sonicVelocity / (2.0 * shellID);
  }

  /**
   * Estimates the speed of sound in the shell-side fluid considering the presence of tubes (effective acoustic
   * velocity).
   *
   * <p>
   * c_eff = c_fluid / sqrt(1 + sigma * rho_fluid / rho_tube)
   * </p>
   *
   * <p>
   * where sigma is the tube volume fraction in the shell.
   * </p>
   *
   * @param fluidSonicVelocity speed of sound in the shell-side fluid (m/s)
   * @param tubeVolumeFraction fraction of shell volume occupied by tubes
   * @return effective acoustic velocity in the bundle (m/s)
   */
  public static double calcEffectiveAcousticVelocity(double fluidSonicVelocity, double tubeVolumeFraction) {
    if (fluidSonicVelocity <= 0) {
      return 0.0;
    }

    // Parker correction for tube banks
    double correction = Math.sqrt(1.0 / (1.0 - tubeVolumeFraction));
    if (correction > 3.0) {
      correction = 3.0;
    }

    return fluidSonicVelocity / correction;
  }

  /**
   * Performs a three-criterion vibration screening for a shell and tube exchanger.
   *
   * <p>
   * Returns a result with individual mechanism assessments. All dimensions are in metres; properties use SI units. Zero
   * shell density, sonic velocity or damping represents unavailable assessment data; a true zero crossflow with
   * otherwise valid properties is a valid no-excitation condition. Invalid geometry and non-finite inputs are rejected.
   * </p>
   *
   * @param tubeOD tube outer diameter (m)
   * @param tubeID tube inner diameter (m)
   * @param unsupportedSpan longest unsupported tube span (m)
   * @param tubePitch tube pitch (m)
   * @param tubeMaterialE tube material Young's modulus (Pa)
   * @param tubeDensity tube material density (kg/m3)
   * @param crossflowVelocity shell-side crossflow velocity (m/s)
   * @param shellFluidDensity shell-side fluid density (kg/m3)
   * @param tubeFluidDensity tube-side fluid density (kg/m3)
   * @param shellID shell inside diameter (m)
   * @param sonicVelocity speed of sound in shell fluid (m/s)
   * @param dampingRatio tube damping ratio (typical 0.03 in liquid, 0.01 in gas)
   * @param triangularPitch true for triangular layout
   * @return vibration screening result
   * @throws IllegalArgumentException if an input is non-finite or physically invalid
   */
  public static VibrationResult performScreening(double tubeOD, double tubeID, double unsupportedSpan, double tubePitch,
      double tubeMaterialE, double tubeDensity, double crossflowVelocity, double shellFluidDensity,
      double tubeFluidDensity, double shellID, double sonicVelocity, double dampingRatio, boolean triangularPitch) {

    requirePositive("tubeOD (m)", tubeOD);
    requirePositive("tubeID (m)", tubeID);
    if (tubeID >= tubeOD) {
      throw new IllegalArgumentException("tubeID (m)=" + tubeID + " must be less than tubeOD (m)=" + tubeOD);
    }
    requirePositive("unsupportedSpan (m)", unsupportedSpan);
    requirePositive("tubePitch (m)", tubePitch);
    if (tubePitch <= tubeOD) {
      throw new IllegalArgumentException("tubePitch (m)=" + tubePitch + " must exceed tubeOD (m)=" + tubeOD);
    }
    requirePositive("tubeMaterialE (Pa)", tubeMaterialE);
    requirePositive("tubeDensity (kg/m3)", tubeDensity);
    requireNonnegative("crossflowVelocity (m/s)", crossflowVelocity);
    requireNonnegative("shellFluidDensity (kg/m3)", shellFluidDensity);
    requireNonnegative("tubeFluidDensity (kg/m3)", tubeFluidDensity);
    requirePositive("shellID (m)", shellID);
    if (shellID <= tubeOD) {
      throw new IllegalArgumentException("shellID (m)=" + shellID + " must exceed tubeOD (m)=" + tubeOD);
    }
    requireNonnegative("sonicVelocity (m/s)", sonicVelocity);
    requireNonnegative("dampingRatio", dampingRatio);

    VibrationResult result = new VibrationResult();
    result.zeroCrossflow = crossflowVelocity == 0.0;

    // 1. Natural frequency
    double fn = calcNaturalFrequency(tubeOD, tubeID, unsupportedSpan, tubeMaterialE, tubeDensity, tubeFluidDensity,
        shellFluidDensity, "pinned");
    result.naturalFrequencyHz = fn;

    // 2. Vortex shedding
    double fvs = calcVortexSheddingFrequency(crossflowVelocity, tubeOD, tubePitch);
    result.vortexSheddingFrequencyHz = fvs;
    result.vortexSheddingRatio = shellFluidDensity > 0 ? assessedRatio(fvs, fn) : Double.NaN;
    result.vortexSheddingNotAssessed = !Double.isFinite(result.vortexSheddingRatio);
    result.vortexSheddingCritical = (result.vortexSheddingRatio > 0.8 && result.vortexSheddingRatio < 1.2);

    // 3. Fluid-elastic instability
    double aTube = Math.PI / 4.0 * (tubeOD * tubeOD - tubeID * tubeID);
    double aCore = Math.PI / 4.0 * tubeID * tubeID;
    double mEff = tubeDensity * aTube + tubeFluidDensity * aCore + shellFluidDensity * Math.PI / 4.0 * tubeOD * tubeOD;
    double vCrit = calcCriticalVelocityConnors(fn, tubeOD, dampingRatio, mEff, shellFluidDensity, triangularPitch);
    result.criticalVelocityMs = shellFluidDensity > 0 && dampingRatio > 0 && fn > 0 && Double.isFinite(fn) && vCrit > 0
        && vCrit < Double.MAX_VALUE ? vCrit : Double.NaN;
    result.velocityRatio = assessedRatio(crossflowVelocity, result.criticalVelocityMs * FLUIDELASTIC_SAFETY_FACTOR);
    result.fluidElasticNotAssessed = !Double.isFinite(result.velocityRatio);
    result.fluidElasticCritical = result.velocityRatio > 1.0;

    // 4. Acoustic resonance
    double fac1 = calcAcousticFrequency(shellID, sonicVelocity, 1);
    result.acousticFrequencyHz = fac1;
    result.acousticRatio = shellFluidDensity > 0 ? assessedRatio(fvs, fac1) : Double.NaN;
    result.acousticNotAssessed = !Double.isFinite(result.acousticRatio);
    result.acousticCritical = (result.acousticRatio > 0.8 && result.acousticRatio < 1.2);

    // Overall assessment
    result.passed = !result.vortexSheddingCritical && !result.fluidElasticCritical && !result.acousticCritical
        && !result.vortexSheddingNotAssessed && !result.fluidElasticNotAssessed && !result.acousticNotAssessed;

    return result;
  }

  /**
   * Requires a finite, strictly positive screening parameter.
   *
   * @param name parameter name and unit
   * @param value parameter value
   */
  private static void requirePositive(String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + "=" + value + " must be finite and positive");
    }
  }

  /**
   * Requires a finite, nonnegative screening parameter.
   *
   * @param name parameter name and unit
   * @param value parameter value
   */
  private static void requireNonnegative(String name, double value) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + "=" + value + " must be finite and nonnegative");
    }
  }

  /**
   * Returns a physically interpretable ratio, or NaN if the calculation cannot be assessed.
   *
   * @param numerator nonnegative excitation
   * @param denominator positive reference
   * @return finite nonnegative ratio or NaN
   */
  private static double assessedRatio(double numerator, double denominator) {
    if (!Double.isFinite(numerator) || numerator < 0.0 || !Double.isFinite(denominator) || denominator <= 0.0) {
      return Double.NaN;
    }
    double ratio = numerator / denominator;
    return Double.isFinite(ratio) ? ratio : Double.NaN;
  }

  /**
   * Results of vibration screening analysis.
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  public static class VibrationResult {
    /** Tube natural frequency (Hz). */
    public double naturalFrequencyHz;

    /** Vortex shedding frequency (Hz). */
    public double vortexSheddingFrequencyHz;

    /** Ratio of vortex shedding to natural frequency. */
    public double vortexSheddingRatio;

    /** True if vortex shedding is near resonance (0.8-1.2). */
    public boolean vortexSheddingCritical;

    /** Critical crossflow velocity for fluid-elastic instability (m/s). */
    public double criticalVelocityMs;

    /** Ratio of actual crossflow velocity to reduced critical velocity. */
    public double velocityRatio;

    /** True if fluid-elastic instability threshold exceeded. */
    public boolean fluidElasticCritical;

    /** First-mode acoustic resonance frequency (Hz). */
    public double acousticFrequencyHz;

    /** Ratio of vortex shedding to acoustic resonance frequency. */
    public double acousticRatio;

    /** True if acoustic resonance near vortex shedding. */
    public boolean acousticCritical;

    /** True for a specified zero crossflow velocity, not for an unavailable ratio. */
    public boolean zeroCrossflow;

    /** True if the vortex shedding criterion could not be assessed. */
    public boolean vortexSheddingNotAssessed = true;

    /** True if the fluid-elastic criterion could not be assessed. */
    public boolean fluidElasticNotAssessed = true;

    /** True if the acoustic criterion could not be assessed. */
    public boolean acousticNotAssessed = true;

    /** True only if all three screened criteria were assessed and none is critical. */
    public boolean passed;

    /**
     * Default constructor for VibrationResult.
     */
    public VibrationResult() {
    }

    /**
     * Returns the overall status; known critical criteria take precedence over unavailable criteria.
     *
     * @return PASS, FAIL or NOT ASSESSED
     */
    public String getStatus() {
      if (vortexSheddingCritical || fluidElasticCritical || acousticCritical) {
        return "FAIL";
      }
      return passed ? "PASS" : "NOT ASSESSED";
    }

    /**
     * Returns the individual criterion status.
     *
     * @param critical whether the criterion is critical
     * @param notAssessed whether the criterion was unavailable
     * @return criterion status
     */
    private String criterionStatus(boolean critical, boolean notAssessed) {
      return notAssessed ? "NOT ASSESSED" : critical ? "CRITICAL" : "OK";
    }

    /**
     * Returns a summary message indicating the vibration screening status.
     *
     * @return summary status string
     */
    public String getSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("Vibration Screening: ").append(getStatus()).append("\n");
      if (zeroCrossflow) {
        sb.append("  Zero crossflow: no crossflow excitation; unavailable criteria remain NOT ASSESSED.\n");
      }
      sb.append(String.format("  Natural frequency: %.1f Hz%n", naturalFrequencyHz));
      sb.append(String.format("  Vortex shedding: %.1f Hz (ratio=%.2f) %s%n", vortexSheddingFrequencyHz,
          vortexSheddingRatio, criterionStatus(vortexSheddingCritical, vortexSheddingNotAssessed)));
      sb.append(String.format("  Fluid-elastic: V_crit=%.2f m/s (ratio=%.2f) %s%n", criticalVelocityMs, velocityRatio,
          criterionStatus(fluidElasticCritical, fluidElasticNotAssessed)));
      sb.append(String.format("  Acoustic: %.1f Hz (ratio=%.2f) %s%n", acousticFrequencyHz, acousticRatio,
          criterionStatus(acousticCritical, acousticNotAssessed)));
      return sb.toString();
    }
  }
}
