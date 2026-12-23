package neqsim.process.equipment.pipeline.twophasepipe.slugging;

/**
 * Published screening criteria for severe slugging in a pipeline-riser system.
 *
 * <p>
 * The functions are closed-form results of quasi-steady force balances at the riser base. They cost nothing to evaluate
 * and are meant as a cross-check of a transient simulation with {@link SevereSluggingStudy}, not as a replacement: they
 * assume stratified flow in the pipeline, neglect friction and inertia, and need the gas holdup of the pipeline as
 * input. All arguments and results are in SI units.
 * </p>
 *
 * <p>
 * Common notation: {@code P_p} pipeline pressure, {@code P_s} separator pressure, {@code P_0} reference (atmospheric)
 * pressure, {@code rho_L} liquid density, {@code g} gravity, {@code alpha} gas holdup of the pipeline, {@code alpha'}
 * void fraction of the gas cap that penetrates the riser, {@code Phi} mean liquid holdup of the riser, {@code L}
 * pipeline length, {@code L_buf} gas volume upstream of the pipeline divided by the pipe area, {@code H} riser height,
 * {@code U_LS} and {@code U_GS} liquid and gas superficial velocity.
 * </p>
 *
 * <p>
 * {@link neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic} applies the Taitel (1986)
 * criterion to the sections of a two-fluid pipe model, with status reporting and three-phase bounds. The functions here
 * are the bare formulas for hand checks and flow maps.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SevereSluggingCriteria {
  /** Standard acceleration of gravity in m/s2. */
  public static final double GRAVITY = SlugFlowClosures.GRAVITY;
  /** Standard atmospheric pressure in Pa. */
  public static final double STANDARD_PRESSURE_PA = 101325.0;
  /** Void fraction of the gas cap penetrating the riser, as recommended by Taitel (1986). */
  public static final double DEFAULT_GAS_CAP_VOID_FRACTION = 0.89;
  /** Distribution parameter of fully developed Taylor bubbles used by Taitel et al. (1990) and Jansen et al. (1996). */
  public static final double TAYLOR_BUBBLE_DISTRIBUTION_PARAMETER = 1.2;
  /** Drift coefficient of Taylor bubbles in a vertical pipe, in units of {@code sqrt(g D)}. */
  public static final double TAYLOR_BUBBLE_DRIFT_COEFFICIENT = 0.35;

  /** Utility class. */
  private SevereSluggingCriteria() {
  }

  /**
   * Boe (1981) criterion: liquid superficial velocity above which severe slugging is possible.
   *
   * <p>
   * Severe slugging can occur when the hydrostatic head in the riser grows faster than the gas pressure in the
   * pipeline, which is the case when
   * </p>
   *
   * <pre>
   * U_LS &gt;= P_p U_GS / (rho_L g (alpha L + L_buf))
   * </pre>
   *
   * <p>
   * Form with the upstream gas volume: Taitel, Vierkandt, Shoham and Brill (1990), Int. J. Multiphase Flow 16, 57-68,
   * eq. 16. Without it: Jansen, Shoham and Taitel (1996), Int. J. Multiphase Flow 22, 1055-1072, eq. B1. The product
   * {@code P_p U_GS} equals {@code P_0 U_GS0} for an ideal gas at constant temperature, so the pressure and the gas
   * velocity may both be given at standard conditions instead.
   * </p>
   *
   * @param pipelinePressurePa absolute pressure in the pipeline in Pa
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @param pipelineGasHoldup gas holdup of the pipeline, above zero and at most one
   * @param pipelineLengthM pipeline length in m
   * @param upstreamGasEquivalentLengthM gas volume upstream of the pipeline divided by the pipe area, in m; zero for
   * none
   * @param gasSuperficialVelocityAtPipelineMPerS gas superficial velocity at the pipeline pressure in m/s
   * @return critical liquid superficial velocity in m/s; severe slugging is possible at or above it
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double boeCriticalLiquidSuperficialVelocity(double pipelinePressurePa, double liquidDensityKgM3,
      double pipelineGasHoldup, double pipelineLengthM, double upstreamGasEquivalentLengthM,
      double gasSuperficialVelocityAtPipelineMPerS) {
    requirePositive(pipelinePressurePa, "pipeline pressure");
    requirePositive(liquidDensityKgM3, "liquid density");
    requireVoidFraction(pipelineGasHoldup, "pipeline gas holdup");
    requirePositive(pipelineLengthM, "pipeline length");
    requireNonNegative(upstreamGasEquivalentLengthM, "upstream gas equivalent length");
    requireNonNegative(gasSuperficialVelocityAtPipelineMPerS, "gas superficial velocity");
    return pipelinePressurePa * gasSuperficialVelocityAtPipelineMPerS
        / (liquidDensityKgM3 * GRAVITY * (pipelineGasHoldup * pipelineLengthM + upstreamGasEquivalentLengthM));
  }

  /**
   * Severe-slugging group of Pots, Bromilow and Konijn (1987).
   *
   * <pre>
   * Pi_SS = P_p U_GS / ((alpha L + L_buf) rho_L g U_LS)
   * </pre>
   *
   * <p>
   * The group is the rate of pressure build-up in the pipeline gas divided by the rate of hydrostatic head build-up in
   * the riser. Severe slugging occurs for values below one. It equals the Boe critical liquid velocity divided by the
   * liquid superficial velocity. Form: Malekzadeh (2012), PhD thesis, TU Delft, eq. 10.2, after Pots, Bromilow and
   * Konijn (1987), SPE Production Engineering 2, 319-324; the upstream gas volume is added as in Taitel et al. (1990),
   * eq. 16.
   * </p>
   *
   * @param pipelinePressurePa absolute pressure in the pipeline in Pa
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @param pipelineGasHoldup gas holdup of the pipeline, above zero and at most one
   * @param pipelineLengthM pipeline length in m
   * @param upstreamGasEquivalentLengthM gas volume upstream of the pipeline divided by the pipe area, in m; zero for
   * none
   * @param gasSuperficialVelocityAtPipelineMPerS gas superficial velocity at the pipeline pressure in m/s
   * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
   * @return severe-slugging group; severe slugging below one
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double potsNumber(double pipelinePressurePa, double liquidDensityKgM3, double pipelineGasHoldup,
      double pipelineLengthM, double upstreamGasEquivalentLengthM, double gasSuperficialVelocityAtPipelineMPerS,
      double liquidSuperficialVelocityMPerS) {
    requirePositive(liquidSuperficialVelocityMPerS, "liquid superficial velocity");
    return boeCriticalLiquidSuperficialVelocity(pipelinePressurePa, liquidDensityKgM3, pipelineGasHoldup,
        pipelineLengthM, upstreamGasEquivalentLengthM, gasSuperficialVelocityAtPipelineMPerS)
        / liquidSuperficialVelocityMPerS;
  }

  /**
   * Severe-slugging group of Pots, Bromilow and Konijn (1987) from mass rates.
   *
   * <pre>
   * Pi_SS = (Z R T / M) / (g (alpha L + L_buf)) * W_G / W_L
   * </pre>
   *
   * <p>
   * This is the same group as {@link #potsNumber(double, double, double, double, double, double, double)} written with
   * the gas and liquid mass rates, which does not need the pipeline pressure. Form: Xing (2011), PhD thesis, Cranfield
   * University, eq. 2-9.
   * </p>
   *
   * @param gasMassRateKgPerS gas mass rate in kg/s
   * @param liquidMassRateKgPerS liquid mass rate in kg/s
   * @param compressibilityFactor gas compressibility factor Z
   * @param temperatureK temperature in K
   * @param gasMolarMassKgPerMol gas molar mass in kg/mol
   * @param pipelineGasHoldup gas holdup of the pipeline, above zero and at most one
   * @param pipelineLengthM pipeline length in m
   * @param upstreamGasEquivalentLengthM gas volume upstream of the pipeline divided by the pipe area, in m; zero for
   * none
   * @return severe-slugging group; severe slugging below one
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double potsNumberFromMassRates(double gasMassRateKgPerS, double liquidMassRateKgPerS,
      double compressibilityFactor, double temperatureK, double gasMolarMassKgPerMol, double pipelineGasHoldup,
      double pipelineLengthM, double upstreamGasEquivalentLengthM) {
    requireNonNegative(gasMassRateKgPerS, "gas mass rate");
    requirePositive(liquidMassRateKgPerS, "liquid mass rate");
    requirePositive(compressibilityFactor, "compressibility factor");
    requirePositive(temperatureK, "temperature");
    requirePositive(gasMolarMassKgPerMol, "gas molar mass");
    requireVoidFraction(pipelineGasHoldup, "pipeline gas holdup");
    requirePositive(pipelineLengthM, "pipeline length");
    requireNonNegative(upstreamGasEquivalentLengthM, "upstream gas equivalent length");
    double gasConstant = 8.314462618;
    return compressibilityFactor * gasConstant * temperatureK / gasMolarMassKgPerMol
        / (GRAVITY * (pipelineGasHoldup * pipelineLengthM + upstreamGasEquivalentLengthM)) * gasMassRateKgPerS
        / liquidMassRateKgPerS;
  }

  /**
   * Estimate of the severe-slugging cycle period.
   *
   * <pre>
   * T = H / (U_LS Pi_SS)
   * </pre>
   *
   * <p>
   * Form: Malekzadeh (2012), PhD thesis, TU Delft, eq. 10.1, after Boe (1981) and Pots et al. (1987). The estimate
   * holds for severe slugging of type 1; Malekzadeh reports 122 s against a measured 150 s for one case.
   * </p>
   *
   * @param riserHeightM riser height in m
   * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
   * @param piSs severe-slugging group from {@link #potsNumber(double, double, double, double, double, double, double)}
   * @return cycle period in s
   * @throws IllegalArgumentException if an argument is not positive and finite
   */
  public static double potsCyclePeriodEstimate(double riserHeightM, double liquidSuperficialVelocityMPerS,
      double piSs) {
    requirePositive(riserHeightM, "riser height");
    requirePositive(liquidSuperficialVelocityMPerS, "liquid superficial velocity");
    requirePositive(piSs, "severe-slugging group");
    return riserHeightM / (liquidSuperficialVelocityMPerS * piSs);
  }

  /**
   * Taitel (1986) criterion: smallest separator pressure, relative to the reference pressure, for stable flow.
   *
   * <p>
   * A gas cap that enters a riser lowers the hydrostatic head and lets the pipeline gas expand. The flow is stable when
   * the pipeline pressure falls faster than the head, which requires
   * </p>
   *
   * <pre>
   * P_s / P_0 &gt; Phi rho_L g ((alpha L + L_buf) / alpha' - H) / P_0
   * </pre>
   *
   * <p>
   * With {@code Phi = 1} this is the stability of the liquid-filled riser at the end of slug build-up, so severe
   * slugging cannot blow out: Taitel (1986), Int. J. Multiphase Flow 12, 203-217, eq. 3. With {@code Phi} the mean
   * liquid holdup of the riser in steady flow it is the stability of steady operation, eq. 4, which is easier to
   * satisfy. The upstream gas volume enters as in Taitel, Vierkandt, Shoham and Brill (1990), Int. J. Multiphase Flow
   * 16, 57-68, eq. 17. A riser holdup for steady flow is given by
   * {@link #taitelRiserLiquidHoldup(double, double, double, double, double, double, double)}.
   * </p>
   *
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @param pipelineGasHoldup gas holdup of the pipeline, above zero and at most one
   * @param pipelineLengthM pipeline length in m
   * @param upstreamGasEquivalentLengthM gas volume upstream of the pipeline divided by the pipe area, in m; zero for
   * none
   * @param gasCapVoidFraction void fraction of the gas cap penetrating the riser, above zero and at most one; see
   * {@link #DEFAULT_GAS_CAP_VOID_FRACTION}
   * @param riserHeightM riser height in m
   * @param riserLiquidHoldup mean liquid holdup of the riser, from zero to one; one for the liquid-filled riser
   * @param referencePressurePa reference pressure in Pa, normally {@link #STANDARD_PRESSURE_PA}
   * @return smallest stable separator pressure divided by the reference pressure; a value of zero or less means the
   * flow is stable at any separator pressure
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double taitelStableSeparatorPressureRatio(double liquidDensityKgM3, double pipelineGasHoldup,
      double pipelineLengthM, double upstreamGasEquivalentLengthM, double gasCapVoidFraction, double riserHeightM,
      double riserLiquidHoldup, double referencePressurePa) {
    requirePositive(liquidDensityKgM3, "liquid density");
    requireVoidFraction(pipelineGasHoldup, "pipeline gas holdup");
    requirePositive(pipelineLengthM, "pipeline length");
    requireNonNegative(upstreamGasEquivalentLengthM, "upstream gas equivalent length");
    requireVoidFraction(gasCapVoidFraction, "gas cap void fraction");
    requirePositive(riserHeightM, "riser height");
    requireFraction(riserLiquidHoldup, "riser liquid holdup");
    requirePositive(referencePressurePa, "reference pressure");
    double gasLength = (pipelineGasHoldup * pipelineLengthM + upstreamGasEquivalentLengthM) / gasCapVoidFraction;
    return riserLiquidHoldup * liquidDensityKgM3 * GRAVITY * (gasLength - riserHeightM) / referencePressurePa;
  }

  /**
   * Mean liquid holdup of a riser in steady slug flow, as closed by Taitel et al. (1990).
   *
   * <p>
   * The holdup follows from the Taylor-bubble velocity with the gas expanded to the pressure at mid-height of the
   * riser:
   * </p>
   *
   * <pre>
   * 1 - Phi = U_GS / (1.2 (U_GS + U_LS) + 0.35 sqrt(g D))
   * U_GS = U_GS0 P_0 / (P_s + rho_L Phi g H / 2)
   * </pre>
   *
   * <p>
   * Taitel, Vierkandt, Shoham and Brill (1990), Int. J. Multiphase Flow 16, 57-68, eqs. 18 and 19. The two equations
   * are solved for {@code Phi} by bisection.
   * </p>
   *
   * @param gasSuperficialVelocityStandardMPerS gas superficial velocity at the reference pressure in m/s
   * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
   * @param separatorPressurePa separator pressure in Pa
   * @param referencePressurePa reference pressure of the gas velocity in Pa, normally {@link #STANDARD_PRESSURE_PA}
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @param riserHeightM riser height in m
   * @param diameterM riser internal diameter in m
   * @return mean liquid holdup of the riser, from zero to one
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double taitelRiserLiquidHoldup(double gasSuperficialVelocityStandardMPerS,
      double liquidSuperficialVelocityMPerS, double separatorPressurePa, double referencePressurePa,
      double liquidDensityKgM3, double riserHeightM, double diameterM) {
    requireNonNegative(gasSuperficialVelocityStandardMPerS, "gas superficial velocity");
    requireNonNegative(liquidSuperficialVelocityMPerS, "liquid superficial velocity");
    requirePositive(separatorPressurePa, "separator pressure");
    requirePositive(referencePressurePa, "reference pressure");
    requirePositive(liquidDensityKgM3, "liquid density");
    requirePositive(riserHeightM, "riser height");
    requirePositive(diameterM, "diameter");
    double drift = TAYLOR_BUBBLE_DRIFT_COEFFICIENT * Math.sqrt(GRAVITY * diameterM);
    double low = 0.0;
    double high = 1.0;
    for (int iteration = 0; iteration < 60; iteration++) {
      double holdup = 0.5 * (low + high);
      double gasVelocity = gasSuperficialVelocityStandardMPerS * referencePressurePa
          / (separatorPressurePa + 0.5 * liquidDensityKgM3 * holdup * GRAVITY * riserHeightM);
      double residual = 1.0 - holdup - gasVelocity
          / (TAYLOR_BUBBLE_DISTRIBUTION_PARAMETER * (gasVelocity + liquidSuperficialVelocityMPerS) + drift);
      if (residual > 0.0) {
        low = holdup;
      } else {
        high = holdup;
      }
    }
    return 0.5 * (low + high);
  }

  /**
   * Jansen, Shoham and Taitel (1996) criterion with a choke at the riser top: smallest stable separator pressure,
   * relative to the reference pressure.
   *
   * <p>
   * A choke with the pressure drop {@code C U_LS^2} raises the pressure at the riser top and, because its pressure drop
   * grows when the liquid accelerates, opposes the blowout. With {@code K = 2 C U_LS^2 / H} the flow is stable when
   * </p>
   *
   * <pre>
   * (P_s + C U_LS^2) / P_0 &gt; rho_L g ((alpha L + L_buf) / alpha' (Phi - K / (rho_L g)) - Phi H) / P_0
   * </pre>
   *
   * <p>
   * Jansen, Shoham and Taitel (1996), Int. J. Multiphase Flow 22, 1055-1072: {@code Phi = 1} gives the stability of
   * severe slugging, eq. 5, and the steady-flow riser holdup gives the stability of steady operation, eq. 10. The
   * function returns the right-hand side minus the choke term, which is the smallest {@code P_s / P_0}. Without a choke
   * it reduces to
   * {@link #taitelStableSeparatorPressureRatio(double, double, double, double, double, double, double, double)}. The
   * upstream gas volume is added to the gas length as in Taitel et al. (1990); Jansen et al. write it as part of the
   * pipeline length. With gas lift, use the riser holdup from
   * {@link #jansenGasLiftRiserLiquidHoldup(double, double, double, double)} (their eqs. 11 and 14).
   * </p>
   *
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @param pipelineGasHoldup gas holdup of the pipeline, above zero and at most one
   * @param pipelineLengthM pipeline length in m
   * @param upstreamGasEquivalentLengthM gas volume upstream of the pipeline divided by the pipe area, in m; zero for
   * none
   * @param gasCapVoidFraction void fraction of the gas cap penetrating the riser, above zero and at most one; Jansen et
   * al. found 0.5 to 0.75
   * @param riserHeightM riser height in m
   * @param riserLiquidHoldup mean liquid holdup of the riser, from zero to one; one for the liquid-filled riser
   * @param chokeCoefficientPaS2PerM2 choke coefficient C in Pa s2/m2, with the choke pressure drop {@code C U_LS^2};
   * zero for no choke
   * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
   * @param referencePressurePa reference pressure in Pa, normally {@link #STANDARD_PRESSURE_PA}
   * @return smallest stable separator pressure divided by the reference pressure; a value of zero or less means the
   * flow is stable at any separator pressure
   * @throws IllegalArgumentException if an argument is outside its range
   */
  public static double jansenChokeStableSeparatorPressureRatio(double liquidDensityKgM3, double pipelineGasHoldup,
      double pipelineLengthM, double upstreamGasEquivalentLengthM, double gasCapVoidFraction, double riserHeightM,
      double riserLiquidHoldup, double chokeCoefficientPaS2PerM2, double liquidSuperficialVelocityMPerS,
      double referencePressurePa) {
    requirePositive(liquidDensityKgM3, "liquid density");
    requireVoidFraction(pipelineGasHoldup, "pipeline gas holdup");
    requirePositive(pipelineLengthM, "pipeline length");
    requireNonNegative(upstreamGasEquivalentLengthM, "upstream gas equivalent length");
    requireVoidFraction(gasCapVoidFraction, "gas cap void fraction");
    requirePositive(riserHeightM, "riser height");
    requireFraction(riserLiquidHoldup, "riser liquid holdup");
    requireNonNegative(chokeCoefficientPaS2PerM2, "choke coefficient");
    requireNonNegative(liquidSuperficialVelocityMPerS, "liquid superficial velocity");
    requirePositive(referencePressurePa, "reference pressure");
    double chokePressureDrop = chokeCoefficientPaS2PerM2 * liquidSuperficialVelocityMPerS
        * liquidSuperficialVelocityMPerS;
    double chokeStiffness = 2.0 * chokePressureDrop / riserHeightM;
    double gasLength = (pipelineGasHoldup * pipelineLengthM + upstreamGasEquivalentLengthM) / gasCapVoidFraction;
    double head = liquidDensityKgM3 * GRAVITY
        * (gasLength * (riserLiquidHoldup - chokeStiffness / (liquidDensityKgM3 * GRAVITY))
            - riserLiquidHoldup * riserHeightM);
    return (head - chokePressureDrop) / referencePressurePa;
  }

  /**
   * Mean liquid holdup of a riser with gas lift at its base, as closed by Jansen et al. (1996).
   *
   * <pre>
   * Phi = 1 - (U_GS,GL + U_GS) / U_T,  U_T = 1.2 (U_LS + U_GS,GL + U_GS) + 0.35 sqrt(g D)
   * </pre>
   *
   * <p>
   * Jansen, Shoham and Taitel (1996), Int. J. Multiphase Flow 22, 1055-1072, eqs. 12, 13, 15 and 16. Set the pipeline
   * gas velocity to zero for the case where only lift gas flows in the riser (eq. 12). All velocities are at the riser
   * conditions.
   * </p>
   *
   * @param gasLiftSuperficialVelocityMPerS superficial velocity of the lift gas in the riser in m/s
   * @param pipelineGasSuperficialVelocityMPerS superficial velocity of the pipeline gas in the riser in m/s
   * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
   * @param diameterM riser internal diameter in m
   * @return mean liquid holdup of the riser, from zero to one
   * @throws IllegalArgumentException if a velocity is negative or the diameter is not positive
   */
  public static double jansenGasLiftRiserLiquidHoldup(double gasLiftSuperficialVelocityMPerS,
      double pipelineGasSuperficialVelocityMPerS, double liquidSuperficialVelocityMPerS, double diameterM) {
    requireNonNegative(gasLiftSuperficialVelocityMPerS, "gas-lift superficial velocity");
    requireNonNegative(pipelineGasSuperficialVelocityMPerS, "pipeline gas superficial velocity");
    requireNonNegative(liquidSuperficialVelocityMPerS, "liquid superficial velocity");
    requirePositive(diameterM, "diameter");
    double gas = gasLiftSuperficialVelocityMPerS + pipelineGasSuperficialVelocityMPerS;
    double bubbleVelocity = TAYLOR_BUBBLE_DISTRIBUTION_PARAMETER * (liquidSuperficialVelocityMPerS + gas)
        + TAYLOR_BUBBLE_DRIFT_COEFFICIENT * Math.sqrt(GRAVITY * diameterM);
    return Math.max(0.0, 1.0 - gas / bubbleVelocity);
  }

  /**
   * Reject a value that is not positive and finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(double value, String name) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /**
   * Reject a value that is negative or not finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  private static void requireNonNegative(double value, String name) {
    if (!(value >= 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be non-negative and finite");
    }
  }

  /**
   * Reject a value outside zero to one.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is outside zero to one
   */
  private static void requireFraction(double value, String name) {
    if (!(value >= 0.0 && value <= 1.0)) {
      throw new IllegalArgumentException(name + " must be between zero and one");
    }
  }

  /**
   * Reject a void fraction that is not above zero and at most one.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is not above zero and at most one
   */
  private static void requireVoidFraction(double value, String name) {
    if (!(value > 0.0 && value <= 1.0)) {
      throw new IllegalArgumentException(name + " must be above zero and at most one");
    }
  }
}
