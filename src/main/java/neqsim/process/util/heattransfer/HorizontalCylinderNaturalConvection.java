package neqsim.process.util.heattransfer;

import java.io.Serializable;

/**
 * Fixed-property Churchill--Chu natural convection from a horizontal circular cylinder.
 *
 * <p>
 * All fluid properties are explicit SI inputs evaluated at a caller-declared temperature. The correlation is accepted
 * only for {@code 0.2 <= Pr <= 1000} and {@code Ra_D <= 1e12}; requests outside that conservative envelope fail
 * closed. The surface-to-ambient temperature difference is evaluated when {@link Inputs#evaluate(double, double)} is
 * called, so an immutable property basis can be reused against a changing wall temperature.
 * </p>
 *
 * <p>
 * Reference: S. W. Churchill and H. H. S. Chu, "Correlating equations for laminar and turbulent free convection from
 * a horizontal cylinder", International Journal of Heat and Mass Transfer 18, 1049--1053 (1975).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class HorizontalCylinderNaturalConvection {
  private static final double GRAVITY_M_PER_S2 = 9.80665;
  private static final double MIN_PRANDTL = 0.2;
  private static final double MAX_PRANDTL = 1000.0;
  private static final double MAX_RAYLEIGH = 1.0e12;

  /** Utility class; no instances. */
  private HorizontalCylinderNaturalConvection() {
  }

  /**
   * Creates an immutable fixed-property correlation basis.
   *
   * @param densityKgPerM3 ambient-fluid density in kg/m3
   * @param dynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
   * @param thermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
   * @param heatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
   * @param thermalExpansionCoefficientPerK ambient-fluid volumetric thermal expansion coefficient in 1/K
   * @param diameterM cylinder outer diameter in m
   * @param propertyEvaluationTemperatureK declared temperature at which properties were evaluated in K
   * @return immutable, validated property basis
   */
  public static Inputs fixedProperties(double densityKgPerM3, double dynamicViscosityPaS,
      double thermalConductivityWPerMK, double heatCapacityJPerKgK, double thermalExpansionCoefficientPerK,
      double diameterM, double propertyEvaluationTemperatureK) {
    return new Inputs(positive(densityKgPerM3, "densityKgPerM3"),
        positive(dynamicViscosityPaS, "dynamicViscosityPaS"),
        positive(thermalConductivityWPerMK, "thermalConductivityWPerMK"),
        positive(heatCapacityJPerKgK, "heatCapacityJPerKgK"),
        positive(thermalExpansionCoefficientPerK, "thermalExpansionCoefficientPerK"),
        positive(diameterM, "diameterM"),
        positive(propertyEvaluationTemperatureK, "propertyEvaluationTemperatureK"));
  }

  /**
   * Validates that a scalar input is finite and positive.
   *
   * @param value candidate value
   * @param name input name for the exception message
   * @return validated value
   */
  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }

  /** Immutable fixed-property input basis. */
  public static final class Inputs implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double densityKgPerM3;
    private final double dynamicViscosityPaS;
    private final double thermalConductivityWPerMK;
    private final double heatCapacityJPerKgK;
    private final double thermalExpansionCoefficientPerK;
    private final double diameterM;
    private final double propertyEvaluationTemperatureK;
    private final double prandtlNumber;

    /**
     * Creates a validated fixed-property basis.
     *
     * @param densityKgPerM3 ambient-fluid density in kg/m3
     * @param dynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
     * @param thermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
     * @param heatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
     * @param thermalExpansionCoefficientPerK volumetric thermal expansion coefficient in 1/K
     * @param diameterM cylinder diameter in m
     * @param propertyEvaluationTemperatureK property evaluation temperature in K
     */
    private Inputs(double densityKgPerM3, double dynamicViscosityPaS, double thermalConductivityWPerMK,
        double heatCapacityJPerKgK, double thermalExpansionCoefficientPerK, double diameterM,
        double propertyEvaluationTemperatureK) {
      this.densityKgPerM3 = densityKgPerM3;
      this.dynamicViscosityPaS = dynamicViscosityPaS;
      this.thermalConductivityWPerMK = thermalConductivityWPerMK;
      this.heatCapacityJPerKgK = heatCapacityJPerKgK;
      this.thermalExpansionCoefficientPerK = thermalExpansionCoefficientPerK;
      this.diameterM = diameterM;
      this.propertyEvaluationTemperatureK = propertyEvaluationTemperatureK;
      prandtlNumber = heatCapacityJPerKgK * dynamicViscosityPaS / thermalConductivityWPerMK;
      if (!Double.isFinite(prandtlNumber) || prandtlNumber < MIN_PRANDTL || prandtlNumber > MAX_PRANDTL) {
        throw new UnsupportedOperationException(
            "HORIZONTAL_CYLINDER_NATURAL_CONVECTION_PRANDTL_OUTSIDE_APPLICABILITY: Pr=" + prandtlNumber);
      }
    }

    /**
     * Evaluates the coefficient at the supplied live surface and ambient temperatures.
     *
     * @param surfaceTemperatureK cylinder surface temperature in K
     * @param ambientTemperatureK bulk ambient-fluid temperature in K
     * @return immutable dimensionless-number and coefficient receipt
     */
    public Result evaluate(double surfaceTemperatureK, double ambientTemperatureK) {
      double surface = positive(surfaceTemperatureK, "surfaceTemperatureK");
      double ambient = positive(ambientTemperatureK, "ambientTemperatureK");
      double kinematicViscosity = dynamicViscosityPaS / densityKgPerM3;
      double thermalDiffusivity = thermalConductivityWPerMK / (densityKgPerM3 * heatCapacityJPerKgK);
      double rayleigh = GRAVITY_M_PER_S2 * thermalExpansionCoefficientPerK * Math.abs(surface - ambient)
          * diameterM * diameterM * diameterM / (kinematicViscosity * thermalDiffusivity);
      if (!Double.isFinite(rayleigh) || rayleigh > MAX_RAYLEIGH) {
        throw new UnsupportedOperationException(
            "HORIZONTAL_CYLINDER_NATURAL_CONVECTION_RAYLEIGH_OUTSIDE_APPLICABILITY: Ra_D=" + rayleigh);
      }
      double nusselt = Math.pow(0.60 + 0.387 * Math.pow(rayleigh, 1.0 / 6.0)
          / Math.pow(1.0 + Math.pow(0.559 / prandtlNumber, 9.0 / 16.0), 8.0 / 27.0), 2.0);
      double coefficient = positive(nusselt * thermalConductivityWPerMK / diameterM,
          "natural-convection heat-transfer coefficient");
      return new Result(surface, ambient, rayleigh, prandtlNumber, nusselt, coefficient);
    }

    /** @return ambient-fluid density in kg/m3 */
    public double getDensityKgPerM3() {
      return densityKgPerM3;
    }

    /** @return ambient-fluid dynamic viscosity in Pa s */
    public double getDynamicViscosityPaS() {
      return dynamicViscosityPaS;
    }

    /** @return ambient-fluid thermal conductivity in W/(m K) */
    public double getThermalConductivityWPerMK() {
      return thermalConductivityWPerMK;
    }

    /** @return ambient-fluid heat capacity in J/(kg K) */
    public double getHeatCapacityJPerKgK() {
      return heatCapacityJPerKgK;
    }

    /** @return ambient-fluid volumetric thermal expansion coefficient in 1/K */
    public double getThermalExpansionCoefficientPerK() {
      return thermalExpansionCoefficientPerK;
    }

    /** @return cylinder outer diameter in m */
    public double getDiameterM() {
      return diameterM;
    }

    /** @return declared property evaluation temperature in K */
    public double getPropertyEvaluationTemperatureK() {
      return propertyEvaluationTemperatureK;
    }

    /** @return fixed-property Prandtl number */
    public double getPrandtlNumber() {
      return prandtlNumber;
    }
  }

  /** Immutable correlation result at one surface temperature. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double surfaceTemperatureK;
    private final double ambientTemperatureK;
    private final double rayleighNumber;
    private final double prandtlNumber;
    private final double nusseltNumber;
    private final double heatTransferCoefficientWPerM2K;

    /**
     * Creates an immutable result receipt.
     *
     * @param surfaceTemperatureK cylinder surface temperature in K
     * @param ambientTemperatureK bulk ambient temperature in K
     * @param rayleighNumber diameter-based Rayleigh number
     * @param prandtlNumber Prandtl number
     * @param nusseltNumber diameter-based Nusselt number
     * @param heatTransferCoefficientWPerM2K outer-area coefficient in W/(m2 K)
     */
    private Result(double surfaceTemperatureK, double ambientTemperatureK, double rayleighNumber,
        double prandtlNumber, double nusseltNumber, double heatTransferCoefficientWPerM2K) {
      this.surfaceTemperatureK = surfaceTemperatureK;
      this.ambientTemperatureK = ambientTemperatureK;
      this.rayleighNumber = rayleighNumber;
      this.prandtlNumber = prandtlNumber;
      this.nusseltNumber = nusseltNumber;
      this.heatTransferCoefficientWPerM2K = heatTransferCoefficientWPerM2K;
    }

    /** @return cylinder surface temperature in K */
    public double getSurfaceTemperatureK() {
      return surfaceTemperatureK;
    }

    /** @return bulk ambient temperature in K */
    public double getAmbientTemperatureK() {
      return ambientTemperatureK;
    }

    /** @return diameter-based Rayleigh number */
    public double getRayleighNumber() {
      return rayleighNumber;
    }

    /** @return Prandtl number */
    public double getPrandtlNumber() {
      return prandtlNumber;
    }

    /** @return diameter-based Nusselt number */
    public double getNusseltNumber() {
      return nusseltNumber;
    }

    /** @return cylinder outer-area coefficient in W/(m2 K) */
    public double getHeatTransferCoefficientWPerM2K() {
      return heatTransferCoefficientWPerM2K;
    }
  }
}
