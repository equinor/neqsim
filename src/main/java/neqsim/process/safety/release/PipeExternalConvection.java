package neqsim.process.safety.release;

import java.io.Serializable;

/**
 * Bounded Churchill--Bernstein forced-convection correlation for a circular cylinder in crossflow.
 *
 * <p>
 * The implementation uses caller-supplied SI properties evaluated at a declared film temperature. It requires
 * {@code Re * Pr} of at least 0.2, {@code Re} no greater than 1e7 and {@code Pr} from 0.2 through 1000. It represents
 * forced crossflow normal to a
 * bare circular cylinder only; natural convection, radiation, insulation, fire, soil, seawater, property variation and
 * axial flow remain outside the model.
 * </p>
 *
 * <p>
 * Reference: S. W. Churchill and M. Bernstein, "A correlating equation for forced convection from gases and liquids to
 * a circular cylinder in crossflow", Journal of Heat Transfer 99(2), 300--306 (1977), DOI 10.1115/1.3450685.
 * </p>
 */
public final class PipeExternalConvection {
  private static final double MIN_REYNOLDS_PRANDTL = 0.2;
  private static final double MAX_REYNOLDS = 1.0e7;
  private static final double MIN_PRANDTL = 0.2;
  private static final double MAX_PRANDTL = 1000.0;

  /** Utility class; no instances. */
  private PipeExternalConvection() {
  }

  /**
   * Calculates a fixed-property ambient crossflow coefficient on the cylinder outer-area basis.
   *
   * @param densityKgPerM3 ambient-fluid density in kg/m3
   * @param velocityMPerS ambient speed normal to the cylinder axis in m/s
   * @param diameterM cylinder outer diameter in m
   * @param dynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
   * @param thermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
   * @param heatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
   * @param propertyEvaluationTemperatureK declared temperature at which properties were evaluated in K
   * @return immutable input, dimensionless-number and coefficient receipt
   */
  public static Result churchillBernsteinCrossflow(double densityKgPerM3, double velocityMPerS, double diameterM,
      double dynamicViscosityPaS, double thermalConductivityWPerMK, double heatCapacityJPerKgK,
      double propertyEvaluationTemperatureK) {
    double density = positive(densityKgPerM3, "densityKgPerM3");
    double velocity = positive(velocityMPerS, "velocityMPerS");
    double diameter = positive(diameterM, "diameterM");
    double viscosity = positive(dynamicViscosityPaS, "dynamicViscosityPaS");
    double conductivity = positive(thermalConductivityWPerMK, "thermalConductivityWPerMK");
    double heatCapacity = positive(heatCapacityJPerKgK, "heatCapacityJPerKgK");
    double propertyTemperature = positive(propertyEvaluationTemperatureK, "propertyEvaluationTemperatureK");
    double reynolds = density * velocity * diameter / viscosity;
    double prandtl = heatCapacity * viscosity / conductivity;
    if (!Double.isFinite(reynolds) || reynolds > MAX_REYNOLDS) {
      throw new UnsupportedOperationException("PIPE_EXTERNAL_CROSSFLOW_REYNOLDS_OUTSIDE_APPLICABILITY: Re=" + reynolds);
    }
    if (!Double.isFinite(prandtl) || prandtl < MIN_PRANDTL || prandtl > MAX_PRANDTL) {
      throw new UnsupportedOperationException("PIPE_EXTERNAL_CROSSFLOW_PRANDTL_OUTSIDE_APPLICABILITY: Pr=" + prandtl);
    }
    if (!Double.isFinite(reynolds * prandtl) || reynolds * prandtl < MIN_REYNOLDS_PRANDTL) {
      throw new UnsupportedOperationException(
          "PIPE_EXTERNAL_CROSSFLOW_REYNOLDS_PRANDTL_OUTSIDE_APPLICABILITY: Re*Pr=" + reynolds * prandtl);
    }
    double firstTerm = 0.62 * Math.sqrt(reynolds) * Math.cbrt(prandtl)
        / Math.pow(1.0 + Math.pow(0.4 / prandtl, 2.0 / 3.0), 0.25);
    double highReynoldsCorrection = Math.pow(1.0 + Math.pow(reynolds / 282000.0, 5.0 / 8.0), 4.0 / 5.0);
    double nusselt = positive(0.3 + firstTerm * highReynoldsCorrection, "Churchill--Bernstein Nusselt number");
    double coefficient = positive(nusselt * conductivity / diameter, "crossflow heat-transfer coefficient");
    return new Result(density, velocity, diameter, viscosity, conductivity, heatCapacity, propertyTemperature, reynolds,
        prandtl, nusselt, coefficient);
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

  /** Immutable correlation inputs and result. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double densityKgPerM3;
    private final double velocityMPerS;
    private final double diameterM;
    private final double dynamicViscosityPaS;
    private final double thermalConductivityWPerMK;
    private final double heatCapacityJPerKgK;
    private final double propertyEvaluationTemperatureK;
    private final double reynoldsNumber;
    private final double prandtlNumber;
    private final double nusseltNumber;
    private final double heatTransferCoefficientWPerM2K;

    /**
     * Creates an immutable result receipt.
     *
     * @param densityKgPerM3 ambient-fluid density in kg/m3
     * @param velocityMPerS ambient crossflow speed in m/s
     * @param diameterM cylinder diameter in m
     * @param dynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
     * @param thermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
     * @param heatCapacityJPerKgK ambient-fluid heat capacity in J/(kg K)
     * @param propertyEvaluationTemperatureK property evaluation temperature in K
     * @param reynoldsNumber Reynolds number
     * @param prandtlNumber Prandtl number
     * @param nusseltNumber Nusselt number
     * @param heatTransferCoefficientWPerM2K outer-area coefficient in W/(m2 K)
     */
    private Result(double densityKgPerM3, double velocityMPerS, double diameterM, double dynamicViscosityPaS,
        double thermalConductivityWPerMK, double heatCapacityJPerKgK, double propertyEvaluationTemperatureK,
        double reynoldsNumber, double prandtlNumber, double nusseltNumber, double heatTransferCoefficientWPerM2K) {
      this.densityKgPerM3 = densityKgPerM3;
      this.velocityMPerS = velocityMPerS;
      this.diameterM = diameterM;
      this.dynamicViscosityPaS = dynamicViscosityPaS;
      this.thermalConductivityWPerMK = thermalConductivityWPerMK;
      this.heatCapacityJPerKgK = heatCapacityJPerKgK;
      this.propertyEvaluationTemperatureK = propertyEvaluationTemperatureK;
      this.reynoldsNumber = reynoldsNumber;
      this.prandtlNumber = prandtlNumber;
      this.nusseltNumber = nusseltNumber;
      this.heatTransferCoefficientWPerM2K = heatTransferCoefficientWPerM2K;
    }

    /** @return ambient-fluid density in kg/m3 */
    public double getDensityKgPerM3() {
      return densityKgPerM3;
    }

    /** @return ambient crossflow speed in m/s */
    public double getVelocityMPerS() {
      return velocityMPerS;
    }

    /** @return cylinder outer diameter in m */
    public double getDiameterM() {
      return diameterM;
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

    /** @return declared property evaluation temperature in K */
    public double getPropertyEvaluationTemperatureK() {
      return propertyEvaluationTemperatureK;
    }

    /** @return Reynolds number */
    public double getReynoldsNumber() {
      return reynoldsNumber;
    }

    /** @return Prandtl number */
    public double getPrandtlNumber() {
      return prandtlNumber;
    }

    /** @return Nusselt number */
    public double getNusseltNumber() {
      return nusseltNumber;
    }

    /** @return cylinder outer-area coefficient in W/(m2 K) */
    public double getHeatTransferCoefficientWPerM2K() {
      return heatTransferCoefficientWPerM2K;
    }
  }
}
