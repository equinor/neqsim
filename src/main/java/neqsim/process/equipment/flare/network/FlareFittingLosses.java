package neqsim.process.equipment.flare.network;

/**
 * Pressure-change correlations for gas flow in flare network pipes, size changes and tees.
 *
 * <p>
 * All loss coefficients refer to the dynamic pressure &rho;v<sup>2</sup>/2 stated for each method. Total pressure is
 * static pressure plus &rho;v<sup>2</sup>/2.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareFittingLosses {
  /**
   * Utility class, not instantiated.
   */
  private FlareFittingLosses() {
  }

  /**
   * Darcy friction factor from the explicit Chen (1979) equation for turbulent flow, the Hagen-Poiseuille value for
   * laminar flow and a linear blend between Reynolds numbers 2100 and 4000.
   *
   * @param reynolds Reynolds number
   * @param relativeRoughness absolute roughness divided by inside diameter
   * @return Darcy (Moody) friction factor
   * @throws IllegalArgumentException if the Reynolds number is not positive or the roughness is negative
   */
  public static double frictionFactor(double reynolds, double relativeRoughness) {
    if (reynolds <= 0.0 || relativeRoughness < 0.0) {
      throw new IllegalArgumentException("reynolds must be positive and relativeRoughness non-negative");
    }
    if (reynolds < 2100.0) {
      return 64.0 / reynolds;
    }
    if (reynolds < 4000.0) {
      double laminar = 64.0 / 2100.0;
      double turbulent = chen(4000.0, relativeRoughness);
      return laminar + (turbulent - laminar) * (reynolds - 2100.0) / 1900.0;
    }
    return chen(reynolds, relativeRoughness);
  }

  /**
   * Chen explicit friction factor.
   *
   * @param reynolds Reynolds number
   * @param relativeRoughness absolute roughness divided by inside diameter
   * @return Darcy friction factor
   */
  private static double chen(double reynolds, double relativeRoughness) {
    double inner = Math.pow(relativeRoughness, 1.1098) / 2.8257 + Math.pow(7.149 / reynolds, 0.8981);
    double arg = relativeRoughness / 3.7065 - 5.0452 / reynolds * Math.log10(inner);
    double fanningRoot = -4.0 * Math.log10(arg);
    return 4.0 / (fanningRoot * fanningRoot);
  }

  /**
   * Darcy friction factor for fully rough turbulent flow, used to convert fitting counts to a loss coefficient (K = A +
   * B f<sub>T</sub>).
   *
   * @param relativeRoughness absolute roughness divided by inside diameter (positive)
   * @return fully turbulent Darcy friction factor
   * @throws IllegalArgumentException if the roughness is not positive
   */
  public static double fullyTurbulentFrictionFactor(double relativeRoughness) {
    if (relativeRoughness <= 0.0) {
      throw new IllegalArgumentException("relativeRoughness must be positive");
    }
    double root = -2.0 * Math.log10(relativeRoughness / 3.7);
    return 1.0 / (root * root);
  }

  /**
   * Gardel loss coefficient of the branch in a combining tee (branch 1 and run 2 into common leg 3).
   *
   * @param flowRatio branch volume flow divided by the volume flow in the common leg, 0 to 1
   * @param areaRatio branch flow area divided by the flow area of the common leg
   * @param angleRad angle between the branch and the run, radians (pi/2 for a 90 degree tee)
   * @param filletRatio fillet radius of the branch divided by the branch pipe radius (0 for a sharp edge)
   * @return K13, total pressure loss from branch to common leg divided by the dynamic pressure in the common leg
   */
  public static double gardelCombiningBranch(double flowRatio, double areaRatio, double angleRad, double filletRatio) {
    checkTee(flowRatio, areaRatio);
    double q = flowRatio;
    double c = Math.cos(angleRad) / areaRatio;
    double bracket = (1.2 - Math.sqrt(filletRatio)) * (c - 1.0) + 0.8 * (1.0 - 1.0 / (areaRatio * areaRatio))
        - (1.0 - areaRatio) * c;
    return -0.92 * (1.0 - q) * (1.0 - q) - bracket * q * q + (2.0 - areaRatio) * q * (1.0 - q);
  }

  /**
   * Gardel loss coefficient of the run in a combining tee (branch 1 and run 2 into common leg 3).
   *
   * @param flowRatio branch volume flow divided by the volume flow in the common leg, 0 to 1
   * @param areaRatio branch flow area divided by the flow area of the common leg
   * @param angleRad angle between the branch and the run, radians
   * @param filletRatio fillet radius of the branch divided by the branch pipe radius (0 for a sharp edge)
   * @return K23, total pressure loss from run to common leg divided by the dynamic pressure in the common leg
   */
  public static double gardelCombiningRun(double flowRatio, double areaRatio, double angleRad, double filletRatio) {
    checkTee(flowRatio, areaRatio);
    double q = flowRatio;
    double c = Math.cos(angleRad) / areaRatio;
    double bracket = 1.0 + (1.62 - Math.sqrt(filletRatio)) * (c - 1.0) - 0.38 * (1.0 - areaRatio);
    return 0.03 * (1.0 - q) * (1.0 - q) - bracket * q * q + (2.0 - areaRatio) * q * (1.0 - q);
  }

  /**
   * Gardel loss coefficient of the branch in a dividing tee (common leg 3 into branch 1 and run 2).
   *
   * @param flowRatio branch volume flow divided by the volume flow in the common leg, 0 to 1
   * @param areaRatio branch flow area divided by the flow area of the common leg
   * @param angleRad angle between the branch and the run, radians
   * @param filletRatio fillet radius of the branch divided by the branch pipe radius (0 for a sharp edge)
   * @return K31, total pressure loss from common leg to branch divided by the dynamic pressure in the common leg
   */
  public static double gardelDividingBranch(double flowRatio, double areaRatio, double angleRad, double filletRatio) {
    checkTee(flowRatio, areaRatio);
    double q = flowRatio;
    double t = Math.tan(0.5 * angleRad);
    double bracket = (1.3 * t - 0.3 + (0.4 - 0.1 * areaRatio) / (areaRatio * areaRatio))
        * (1.0 - 0.9 * Math.sqrt(filletRatio / areaRatio));
    return 0.95 * (1.0 - q) * (1.0 - q) + bracket * q * q + 0.4 * (1.0 + 1.0 / areaRatio) * t * q * (1.0 - q);
  }

  /**
   * Gardel loss coefficient of the run in a dividing tee (common leg 3 into branch 1 and run 2).
   *
   * @param flowRatio branch volume flow divided by the volume flow in the common leg, 0 to 1
   * @return K32, total pressure loss from common leg to run divided by the dynamic pressure in the common leg
   */
  public static double gardelDividingRun(double flowRatio) {
    checkTee(flowRatio, 1.0);
    double q = flowRatio;
    return 0.03 * (1.0 - q) * (1.0 - q) + 0.35 * q * q - 0.2 * q * (1.0 - q);
  }

  /**
   * Constant static-pressure loss coefficient of a tee leg (API RP 521 values), referred to the dynamic pressure in the
   * common leg.
   *
   * @param branchLeg true for the branch leg, false for the run leg
   * @param rightAngle true for a 90 degree tee
   * @return loss coefficient: 1.37 (branch, 90 degrees), 0.38 (run, 90 degrees), 0.76 (branch, other angles) or 0.50
   * (run, other angles)
   */
  public static double simpleTeeCoefficient(boolean branchLeg, boolean rightAngle) {
    if (rightAngle) {
      return branchLeg ? 1.37 : 0.38;
    }
    return branchLeg ? 0.76 : 0.50;
  }

  /**
   * Loss coefficient of a sudden contraction (HTFS correlation), referred to the dynamic pressure in the smaller pipe.
   *
   * @param areaRatio smaller flow area divided by larger flow area, 0 to 1
   * @return loss coefficient
   * @throws IllegalArgumentException if the area ratio is outside 0 to 1
   */
  public static double contractionLossCoefficient(double areaRatio) {
    checkAreaRatio(areaRatio);
    double s = areaRatio;
    double k = -19.2211 * s * s + 8.54038 * Math.pow(s, 2.5) + 14.24265 * Math.pow(s, 1.5) - 4.5385 * s
        + 0.39543 * Math.sqrt(s) + 0.57806;
    return Math.max(k, 0.0);
  }

  /**
   * Contraction coefficient of the vena contracta behind an abrupt contraction.
   *
   * @param areaRatio smaller flow area divided by larger flow area, 0 to 1
   * @return vena contracta area divided by the smaller pipe area
   * @throws IllegalArgumentException if the area ratio is outside 0 to 1
   */
  public static double contractionCoefficient(double areaRatio) {
    checkAreaRatio(areaRatio);
    return 1.0 / (1.0 + Math.sqrt(0.41 * (1.0 - areaRatio)));
  }

  /**
   * Loss coefficient of a sudden enlargement (Crane), referred to the dynamic pressure in the smaller pipe.
   *
   * @param areaRatio smaller flow area divided by larger flow area, 0 to 1
   * @return loss coefficient (1 - areaRatio)^2
   * @throws IllegalArgumentException if the area ratio is outside 0 to 1
   */
  public static double enlargementLossCoefficient(double areaRatio) {
    checkAreaRatio(areaRatio);
    return (1.0 - areaRatio) * (1.0 - areaRatio);
  }

  /**
   * Validates an area ratio.
   *
   * @param areaRatio smaller flow area divided by larger flow area
   * @throws IllegalArgumentException if the area ratio is outside 0 to 1
   */
  private static void checkAreaRatio(double areaRatio) {
    if (areaRatio < 0.0 || areaRatio > 1.0 + 1.0e-12) {
      throw new IllegalArgumentException("areaRatio must be between 0 and 1");
    }
  }

  /**
   * Validates the tee ratios.
   *
   * @param flowRatio branch volume flow divided by the volume flow in the common leg
   * @param areaRatio branch flow area divided by the flow area of the common leg
   * @throws IllegalArgumentException if the flow ratio is outside 0 to 1 or the area ratio is not positive
   */
  private static void checkTee(double flowRatio, double areaRatio) {
    if (flowRatio < -1.0e-9 || flowRatio > 1.0 + 1.0e-9 || areaRatio <= 0.0) {
      throw new IllegalArgumentException("flowRatio must be between 0 and 1 and areaRatio positive");
    }
  }
}
