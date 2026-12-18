package neqsim.process.diagnostics;

import java.io.Serializable;

/**
 * Screening assessment of the capacity reserve of a liquid control valve from operating data.
 *
 * <p>
 * A level or flow controller whose output sits at its upper clamp while the controlled variable keeps moving the wrong
 * way shows that the valve cannot pass the required flow. This class turns such an observation into numbers: the flow
 * coefficient the valve is delivering at full command (implied Cv), its fraction of the rated maximum Cv, and the
 * capacity reserve factor between the saturated state and the normal operating point compared with the factor expected
 * from the inherent characteristic. A reserve factor near 1.0 where the characteristic predicts 1.7 or more means the
 * valve gives no extra capacity above its normal opening, which points to limited travel, a restricted or fouled trim,
 * or a positioner or actuator problem rather than a process change.
 * </p>
 *
 * <p>
 * The liquid equation follows IEC 60534-2-1 for non-choked, non-flashing flow: {@code Q = N1 * Cv *
 * sqrt(dP / SG)} with {@code N1 = 0.865} for {@code Q} in m3/h and {@code dP} in bar. Flashing, cavitation, viscosity
 * and installation (reducer) effects are not included; a homogeneous two-phase capacity factor is offered for screening
 * of gas or vapour in the liquid.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ValveCapacityReserveAssessment {

  /** IEC 60534-2-1 numerical constant for Q in m3/h, pressure in bar, density relative to water. */
  public static final double N1_M3H_BAR = 0.865;

  /** Inherent flow characteristic used to predict the Cv at a given opening. */
  public enum Characteristic {
    /** Cv proportional to opening. */
    LINEAR,
    /** Cv = Cvmax * R^(x - 1) with rangeability R. */
    EQUAL_PERCENTAGE
  }

  /** Verdict on the capacity reserve. */
  public enum Verdict {
    /** Observed reserve below 1.25 although the characteristic predicts clearly more. */
    NO_RESERVE,
    /** Observed reserve clearly lower than predicted but above 1.25. */
    REDUCED_RESERVE,
    /** Observed reserve within 25 percent of the predicted reserve. */
    ADEQUATE_RESERVE
  }

  private ValveCapacityReserveAssessment() {
  }

  /**
   * Liquid flow through a valve (IEC 60534-2-1, non-choked).
   *
   * @param cv flow coefficient (US units, gpm per sqrt(psi))
   * @param dpBar pressure drop across the valve in bar
   * @param specificGravity liquid density relative to water at flowing conditions
   * @return volumetric flow in m3/h
   */
  public static double liquidFlowM3h(double cv, double dpBar, double specificGravity) {
    if (!Double.isFinite(cv) || !Double.isFinite(dpBar) || !Double.isFinite(specificGravity) || cv < 0.0 || dpBar < 0.0
        || specificGravity <= 0.0) {
      throw new IllegalArgumentException("cv and dp must be >= 0 and specificGravity > 0");
    }
    return N1_M3H_BAR * cv * Math.sqrt(dpBar / specificGravity);
  }

  /**
   * Flow coefficient implied by a measured flow and pressure drop.
   *
   * @param flowM3h volumetric flow in m3/h
   * @param dpBar pressure drop across the valve in bar (must be &gt; 0)
   * @param specificGravity liquid density relative to water at flowing conditions
   * @return implied Cv
   */
  public static double impliedCv(double flowM3h, double dpBar, double specificGravity) {
    if (!Double.isFinite(flowM3h) || !Double.isFinite(dpBar) || !Double.isFinite(specificGravity) || flowM3h < 0.0
        || dpBar <= 0.0 || specificGravity <= 0.0) {
      throw new IllegalArgumentException("flow must be nonnegative and dpBar and specificGravity must be positive");
    }
    return flowM3h / (N1_M3H_BAR * Math.sqrt(dpBar / specificGravity));
  }

  /**
   * Cv at a relative opening from the inherent characteristic.
   *
   * @param cvMax rated maximum Cv at full opening
   * @param openingFraction opening between 0 and 1
   * @param characteristic inherent characteristic
   * @param rangeability rangeability R for the equal-percentage characteristic (typically 50)
   * @return predicted Cv
   */
  public static double characteristicCv(double cvMax, double openingFraction, Characteristic characteristic,
      double rangeability) {
    if (!Double.isFinite(cvMax) || cvMax <= 0.0 || !Double.isFinite(openingFraction) || openingFraction < 0.0
        || openingFraction > 1.0 || characteristic == null) {
      throw new IllegalArgumentException("positive rated Cv, opening in [0, 1] and a characteristic are required");
    }
    if (characteristic == Characteristic.EQUAL_PERCENTAGE && (!Double.isFinite(rangeability) || rangeability <= 1.0)) {
      throw new IllegalArgumentException("equal-percentage rangeability must be finite and greater than one");
    }
    double x = openingFraction;
    if (characteristic == Characteristic.LINEAR) {
      return cvMax * x;
    }
    return cvMax * Math.pow(rangeability, x - 1.0);
  }

  /**
   * Mass-flow capacity of a valve passing a homogeneous gas-liquid mixture relative to the same valve passing liquid
   * only at the same pressure drop and Cv.
   *
   * @param voidFraction gas volume fraction at the valve inlet (0 to 1)
   * @param rhoLiquid liquid density in kg/m3
   * @param rhoGas gas density in kg/m3
   * @return capacity factor between 0 and 1 (sqrt of mixture to liquid density ratio)
   */
  public static double twoPhaseMassCapacityFactor(double voidFraction, double rhoLiquid, double rhoGas) {
    if (!Double.isFinite(voidFraction) || voidFraction < 0.0 || voidFraction > 1.0 || !Double.isFinite(rhoLiquid)
        || !Double.isFinite(rhoGas) || rhoLiquid <= 0.0 || rhoGas <= 0.0 || rhoGas > rhoLiquid) {
      throw new IllegalArgumentException(
          "void fraction in [0, 1] and positive densities with gas density no greater than liquid are required");
    }
    double a = voidFraction;
    double rhoMix = a * rhoGas + (1.0 - a) * rhoLiquid;
    return Math.sqrt(rhoMix / rhoLiquid);
  }

  /**
   * Assess the capacity reserve from a normal and a saturated operating state.
   *
   * <p>
   * The pressure drop across the valve is estimated as the total head available minus the drop in the upstream train,
   * which is scaled with the square of the flow from a reference point.
   * </p>
   *
   * @param cvMax rated maximum Cv
   * @param normalOpeningPercent controller output at normal operation (greater than 0, up to 100)
   * @param normalFlowM3h positive flow at normal operation in m3/h
   * @param saturatedFlowM3h flow through the valve while the output is saturated at 100 percent
   * @param totalHeadBar total head available over the valve and the upstream train in bar
   * @param upstreamDropBar upstream train pressure drop at the reference flow in bar
   * @param upstreamReferenceFlowM3h positive reference flow for the upstream drop in m3/h
   * @param specificGravity liquid density relative to water
   * @param characteristic inherent characteristic
   * @param rangeability rangeability R of the equal-percentage characteristic
   * @return assessment result
   */
  public static Result assess(double cvMax, double normalOpeningPercent, double normalFlowM3h, double saturatedFlowM3h,
      double totalHeadBar, double upstreamDropBar, double upstreamReferenceFlowM3h, double specificGravity,
      Characteristic characteristic, double rangeability) {
    if (!Double.isFinite(normalOpeningPercent) || normalOpeningPercent <= 0.0 || normalOpeningPercent > 100.0
        || !Double.isFinite(normalFlowM3h) || normalFlowM3h <= 0.0 || !Double.isFinite(saturatedFlowM3h)
        || saturatedFlowM3h < 0.0 || !Double.isFinite(totalHeadBar) || totalHeadBar <= 0.0
        || !Double.isFinite(upstreamDropBar) || upstreamDropBar < 0.0 || !Double.isFinite(upstreamReferenceFlowM3h)
        || upstreamReferenceFlowM3h <= 0.0) {
      throw new IllegalArgumentException("finite positive normal flow, head, reference flow and opening are required");
    }
    double kUp = upstreamDropBar / (upstreamReferenceFlowM3h * upstreamReferenceFlowM3h);
    double dpNormal = totalHeadBar - kUp * normalFlowM3h * normalFlowM3h;
    double dpSat = totalHeadBar - kUp * saturatedFlowM3h * saturatedFlowM3h;
    if (!Double.isFinite(dpNormal) || !Double.isFinite(dpSat) || dpNormal <= 0.0 || dpSat <= 0.0) {
      throw new IllegalArgumentException("total head does not cover the upstream drop");
    }
    double cvNormal = impliedCv(normalFlowM3h, dpNormal, specificGravity);
    double cvSat = impliedCv(saturatedFlowM3h, dpSat, specificGravity);
    double observed = cvSat / cvNormal;
    double expected = characteristicCv(cvMax, 1.0, characteristic, rangeability)
        / characteristicCv(cvMax, normalOpeningPercent / 100.0, characteristic, rangeability);
    double fractionOfCvMax = cvSat / cvMax;
    if (!Double.isFinite(cvNormal) || cvNormal <= 0.0 || !Double.isFinite(cvSat) || !Double.isFinite(observed)
        || !Double.isFinite(expected) || !Double.isFinite(fractionOfCvMax)) {
      throw new IllegalArgumentException("capacity reserve cannot be evaluated from the supplied operating states");
    }
    Verdict verdict;
    if (observed < 1.25 && expected > 1.25) {
      verdict = Verdict.NO_RESERVE;
    } else if (observed < 0.75 * expected) {
      verdict = Verdict.REDUCED_RESERVE;
    } else {
      verdict = Verdict.ADEQUATE_RESERVE;
    }
    return new Result(cvNormal, cvSat, fractionOfCvMax, observed, expected, dpNormal, dpSat, verdict);
  }

  /** Immutable result of {@link #assess}. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double impliedCvNormal;
    private final double impliedCvSaturated;
    private final double fractionOfCvMax;
    private final double observedReserveFactor;
    private final double expectedReserveFactor;
    private final double dpNormalBar;
    private final double dpSaturatedBar;
    private final Verdict verdict;

    Result(double impliedCvNormal, double impliedCvSaturated, double fractionOfCvMax, double observedReserveFactor,
        double expectedReserveFactor, double dpNormalBar, double dpSaturatedBar, Verdict verdict) {
      this.impliedCvNormal = impliedCvNormal;
      this.impliedCvSaturated = impliedCvSaturated;
      this.fractionOfCvMax = fractionOfCvMax;
      this.observedReserveFactor = observedReserveFactor;
      this.expectedReserveFactor = expectedReserveFactor;
      this.dpNormalBar = dpNormalBar;
      this.dpSaturatedBar = dpSaturatedBar;
      this.verdict = verdict;
    }

    /**
     * Implied Cv at the normal operating point.
     *
     * @return Cv
     */
    public double getImpliedCvNormal() {
      return impliedCvNormal;
    }

    /**
     * Implied Cv while the controller output is saturated.
     *
     * @return Cv
     */
    public double getImpliedCvSaturated() {
      return impliedCvSaturated;
    }

    /**
     * Saturated implied Cv as a fraction of the rated maximum Cv.
     *
     * @return fraction between 0 and about 1
     */
    public double getFractionOfCvMax() {
      return fractionOfCvMax;
    }

    /**
     * Observed ratio of saturated to normal implied Cv.
     *
     * @return reserve factor
     */
    public double getObservedReserveFactor() {
      return observedReserveFactor;
    }

    /**
     * Reserve factor expected from the inherent characteristic.
     *
     * @return reserve factor
     */
    public double getExpectedReserveFactor() {
      return expectedReserveFactor;
    }

    /**
     * Estimated valve pressure drop at the normal operating point.
     *
     * @return pressure drop in bar
     */
    public double getDpNormalBar() {
      return dpNormalBar;
    }

    /**
     * Estimated valve pressure drop in the saturated state.
     *
     * @return pressure drop in bar
     */
    public double getDpSaturatedBar() {
      return dpSaturatedBar;
    }

    /**
     * Verdict on the capacity reserve.
     *
     * @return verdict
     */
    public Verdict getVerdict() {
      return verdict;
    }
  }
}
