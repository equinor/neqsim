package neqsim.thermo.characterization;

import java.io.Serializable;
import java.util.Arrays;

/**
 * Immutable mass-basis kinematic-viscosity screening result for a refinery blend.
 *
 * <p>
 * The empirical Refutas relation transforms each source kinematic viscosity to a viscosity blending number, mixes those
 * numbers by normalized mass fraction, and applies the analytical inverse. Every contributing viscosity must be
 * resolved at the same caller-supplied temperature. This class does not mutate an assay or thermodynamic system.
 * Roundoff at a source bound is clamped to that bound, preserving blends of equal-viscosity sources.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class RefineryViscosityBlend implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;
  /** Exclusive lower bound for kinematic viscosity in cSt. */
  private static final double MINIMUM_KINEMATIC_VISCOSITY_CST = 0.2;
  /** Scale factor in the Refutas transform. */
  private static final double REFUTAS_SCALE = 14.534;
  /** Offset in the Refutas blending number. */
  private static final double REFUTAS_OFFSET = 10.975;
  /** Viscosity offset in the Refutas transform, in cSt. */
  private static final double REFUTAS_VISCOSITY_OFFSET_CST = 0.8;

  /** Normalized source mass fractions. */
  private final double[] massFractions;
  /** Source blending numbers in source order. */
  private final double[] sourceViscosityBlendingNumbers;
  /** Common source-viscosity temperature in degrees Celsius. */
  private final double temperatureCelsius;
  /** Mass-weighted viscosity blending number. */
  private final double viscosityBlendingNumber;
  /** Estimated blend kinematic viscosity in cSt. */
  private final double kinematicViscosityCSt;

  /**
   * Calculates an empirical blend at a common temperature.
   *
   * @param sourceMasses non-negative source masses in a common unit
   * @param sourceKinematicViscositiesCSt source viscosities in cSt
   * @param temperatureCelsius common temperature in degrees Celsius
   */
  private RefineryViscosityBlend(double[] sourceMasses, double[] sourceKinematicViscositiesCSt,
      double temperatureCelsius) {
    validateInputs(sourceMasses, sourceKinematicViscositiesCSt, temperatureCelsius);

    double totalMass = 0.0;
    for (double sourceMass : sourceMasses) {
      if (!Double.isFinite(sourceMass) || sourceMass < 0.0) {
        throw new IllegalArgumentException("Source masses must be finite and non-negative");
      }
      totalMass += sourceMass;
      if (!Double.isFinite(totalMass)) {
        throw new IllegalArgumentException("Total source mass must be finite");
      }
    }
    if (!(totalMass > 0.0)) {
      throw new IllegalArgumentException("Blend must contain positive source mass");
    }

    double[] resolvedMassFractions = new double[sourceMasses.length];
    double[] resolvedSourceBlendingNumbers = new double[sourceMasses.length];
    Arrays.fill(resolvedSourceBlendingNumbers, Double.NaN);
    double resolvedBlendNumber = 0.0;
    double minimumSourceBlendNumber = Double.POSITIVE_INFINITY;
    double maximumSourceBlendNumber = Double.NEGATIVE_INFINITY;

    for (int i = 0; i < sourceMasses.length; i++) {
      double massFraction = sourceMasses[i] / totalMass;
      resolvedMassFractions[i] = massFraction;
      if (!(massFraction > 0.0)) {
        continue;
      }

      double sourceBlendNumber = calculateViscosityBlendingNumber(sourceKinematicViscositiesCSt[i]);
      resolvedSourceBlendingNumbers[i] = sourceBlendNumber;
      resolvedBlendNumber += massFraction * sourceBlendNumber;
      minimumSourceBlendNumber = Math.min(minimumSourceBlendNumber, sourceBlendNumber);
      maximumSourceBlendNumber = Math.max(maximumSourceBlendNumber, sourceBlendNumber);
    }

    if (!Double.isFinite(resolvedBlendNumber)) {
      throw new IllegalArgumentException("Blend viscosity number must be finite and bounded");
    }
    // Validated non-negative masses make this a convex combination. Summation roundoff
    // can cross a source bound, especially when all source viscosities are equal.
    resolvedBlendNumber = Math.max(minimumSourceBlendNumber, Math.min(maximumSourceBlendNumber, resolvedBlendNumber));

    double resolvedKinematicViscosity = calculateKinematicViscosityCSt(resolvedBlendNumber);
    massFractions = resolvedMassFractions;
    sourceViscosityBlendingNumbers = resolvedSourceBlendingNumbers;
    this.temperatureCelsius = temperatureCelsius;
    viscosityBlendingNumber = resolvedBlendNumber;
    kinematicViscosityCSt = resolvedKinematicViscosity;
  }

  /**
   * Create an empirical mass-basis viscosity blend at one explicit common temperature.
   *
   * @param sourceMasses non-negative source masses in any common mass unit
   * @param sourceKinematicViscositiesCSt source kinematic viscosities in cSt at the common temperature
   * @param temperatureCelsius common source-viscosity temperature in degrees Celsius
   * @return immutable viscosity blend result
   * @throws IllegalArgumentException for invalid arrays, masses, temperature, or contributing viscosities
   */
  public static RefineryViscosityBlend fromMassBasis(double[] sourceMasses, double[] sourceKinematicViscositiesCSt,
      double temperatureCelsius) {
    return new RefineryViscosityBlend(sourceMasses, sourceKinematicViscositiesCSt, temperatureCelsius);
  }

  /**
   * Plan the unique mass-basis binary blend that reaches a target kinematic viscosity.
   *
   * <p>
   * The two source viscosities and target must be resolved at the supplied common temperature. The target must lie
   * inside the closed interval formed by the source viscosities. Equal-viscosity sources are rejected because their
   * mass ratio is not uniquely determined.
   * </p>
   *
   * @param firstSourceKinematicViscosityCSt first source kinematic viscosity in cSt
   * @param secondSourceKinematicViscosityCSt second source kinematic viscosity in cSt
   * @param targetKinematicViscosityCSt target blend kinematic viscosity in cSt
   * @param temperatureCelsius common source and target viscosity temperature in degrees Celsius
   * @return immutable binary blend result with source-order mass fractions
   * @throws IllegalArgumentException for invalid viscosities, temperature, target interval, or non-unique sources
   */
  public static RefineryViscosityBlend fromBinaryTargetKinematicViscosity(double firstSourceKinematicViscosityCSt,
      double secondSourceKinematicViscosityCSt, double targetKinematicViscosityCSt, double temperatureCelsius) {
    if (!Double.isFinite(temperatureCelsius)) {
      throw new IllegalArgumentException("Common viscosity temperature must be finite");
    }

    double firstBlendNumber = calculateViscosityBlendingNumber(firstSourceKinematicViscosityCSt);
    double secondBlendNumber = calculateViscosityBlendingNumber(secondSourceKinematicViscosityCSt);
    double targetBlendNumber = calculateViscosityBlendingNumber(targetKinematicViscosityCSt);
    if (firstBlendNumber == secondBlendNumber) {
      throw new IllegalArgumentException("Distinct source viscosities are required for a unique binary blend ratio");
    }

    double minimumSourceBlendNumber = Math.min(firstBlendNumber, secondBlendNumber);
    double maximumSourceBlendNumber = Math.max(firstBlendNumber, secondBlendNumber);
    if (targetBlendNumber < minimumSourceBlendNumber || targetBlendNumber > maximumSourceBlendNumber) {
      throw new IllegalArgumentException("Target viscosity must be bounded by the two source viscosities");
    }

    double firstMassFraction = (targetBlendNumber - secondBlendNumber) / (firstBlendNumber - secondBlendNumber);
    if (!Double.isFinite(firstMassFraction) || firstMassFraction < 0.0 || firstMassFraction > 1.0) {
      throw new IllegalArgumentException("Calculated binary blend mass fraction must be finite and bounded");
    }
    firstMassFraction = Math.max(0.0, Math.min(1.0, firstMassFraction));
    double secondMassFraction = 1.0 - firstMassFraction;

    return fromMassBasis(new double[] {firstMassFraction, secondMassFraction},
        new double[] {firstSourceKinematicViscosityCSt, secondSourceKinematicViscosityCSt}, temperatureCelsius);
  }

  /**
   * Transform kinematic viscosity to the published Refutas viscosity blending number.
   *
   * @param kinematicViscosityCSt finite kinematic viscosity greater than 0.2 cSt
   * @return dimensionless viscosity blending number
   * @throws IllegalArgumentException if the viscosity is outside the mathematical domain
   */
  public static double calculateViscosityBlendingNumber(double kinematicViscosityCSt) {
    if (!Double.isFinite(kinematicViscosityCSt) || !(kinematicViscosityCSt > MINIMUM_KINEMATIC_VISCOSITY_CST)) {
      throw new IllegalArgumentException("Kinematic viscosity must be finite and greater than 0.2 cSt");
    }
    double blendingNumber = REFUTAS_SCALE * Math.log(Math.log(kinematicViscosityCSt + REFUTAS_VISCOSITY_OFFSET_CST))
        + REFUTAS_OFFSET;
    if (!Double.isFinite(blendingNumber)) {
      throw new IllegalArgumentException("Viscosity blending number must be finite");
    }
    return blendingNumber;
  }

  /**
   * Apply the analytical inverse Refutas relation.
   *
   * @param viscosityBlendingNumber finite dimensionless viscosity blending number
   * @return kinematic viscosity in cSt
   * @throws IllegalArgumentException if the input or calculated viscosity is non-finite
   */
  public static double calculateKinematicViscosityCSt(double viscosityBlendingNumber) {
    if (!Double.isFinite(viscosityBlendingNumber)) {
      throw new IllegalArgumentException("Viscosity blending number must be finite");
    }
    double kinematicViscosity = Math.exp(Math.exp((viscosityBlendingNumber - REFUTAS_OFFSET) / REFUTAS_SCALE))
        - REFUTAS_VISCOSITY_OFFSET_CST;
    if (!Double.isFinite(kinematicViscosity) || !(kinematicViscosity > MINIMUM_KINEMATIC_VISCOSITY_CST)) {
      throw new IllegalArgumentException("Calculated kinematic viscosity must be finite and greater than 0.2 cSt");
    }
    return kinematicViscosity;
  }

  /**
   * Returns the source mass fractions.
   *
   * @return defensive copy of normalized source mass fractions
   */
  public double[] getMassFractions() {
    return Arrays.copyOf(massFractions, massFractions.length);
  }

  /**
   * Return source viscosity blending numbers in source order.
   *
   * <p>
   * A zero-mass source is represented by {@link Double#NaN} because its viscosity is deliberately not resolved.
   * </p>
   *
   * @return defensive copy of source viscosity blending numbers
   */
  public double[] getSourceViscosityBlendingNumbers() {
    return Arrays.copyOf(sourceViscosityBlendingNumbers, sourceViscosityBlendingNumbers.length);
  }

  /**
   * Returns the common source-viscosity temperature.
   *
   * @return common source-viscosity temperature in degrees Celsius
   */
  public double getTemperatureCelsius() {
    return temperatureCelsius;
  }

  /**
   * Returns the blend viscosity blending number.
   *
   * @return mass-weighted dimensionless viscosity blending number
   */
  public double getViscosityBlendingNumber() {
    return viscosityBlendingNumber;
  }

  /**
   * Returns the estimated blend viscosity.
   *
   * @return estimated blend kinematic viscosity in cSt at the common temperature
   */
  public double getKinematicViscosityCSt() {
    return kinematicViscosityCSt;
  }

  /**
   * Checks the source array shapes and common temperature.
   *
   * @param sourceMasses source masses
   * @param sourceKinematicViscositiesCSt source viscosities in cSt
   * @param temperatureCelsius common temperature in degrees Celsius
   * @throws IllegalArgumentException if the arrays or temperature are invalid
   */
  private static void validateInputs(double[] sourceMasses, double[] sourceKinematicViscositiesCSt,
      double temperatureCelsius) {
    if (sourceMasses == null || sourceKinematicViscositiesCSt == null || sourceMasses.length == 0
        || sourceMasses.length != sourceKinematicViscositiesCSt.length) {
      throw new IllegalArgumentException(
          "Source mass and kinematic-viscosity arrays must be non-empty and equal length");
    }
    if (!Double.isFinite(temperatureCelsius)) {
      throw new IllegalArgumentException("Common viscosity temperature must be finite");
    }
  }
}
