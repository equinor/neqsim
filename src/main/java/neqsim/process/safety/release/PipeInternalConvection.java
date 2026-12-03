package neqsim.process.safety.release;

import java.io.Serializable;

/**
 * Bounded fully developed internal forced-convection correlation for a smooth circular tube.
 *
 * <p>
 * Laminar flow uses the constant-wall-temperature limit Nu=3.66. Reynolds numbers from 2300 to
 * 3000 blend continuously to the Gnielinski equation, and turbulent flow uses the 1976
 * Gnielinski smooth-tube equation with the Filonenko friction factor. The implementation is
 * restricted to Re&lt;=5e6 and 0.5&lt;=Pr&lt;=2000. It predicts a gas-side coefficient only; entrance
 * effects, roughness, natural convection, external ambient/fire/soil/seawater transfer and
 * multiphase flow remain outside the model.
 * </p>
 *
 * <p>
 * Reference: V. Gnielinski, "New equations for heat and mass transfer in turbulent pipe and
 * channel flow", International Chemical Engineering 16(2), 359--368 (1976).
 * </p>
 */
public final class PipeInternalConvection {
  private static final double LAMINAR_LIMIT = 2300.0;
  private static final double TURBULENT_LIMIT = 3000.0;
  private static final double MAX_REYNOLDS = 5.0e6;
  private static final double MIN_PRANDTL = 0.5;
  private static final double MAX_PRANDTL = 2000.0;
  private static final double LAMINAR_NUSSELT = 3.66;

  private PipeInternalConvection() {}

  /**
   * Calculates the local smooth-tube coefficient from SI transport properties.
   *
   * @param densityKgPerM3 bulk density in kg/m3
   * @param velocityMPerS signed mean axial velocity in m/s
   * @param diameterM internal diameter in m
   * @param dynamicViscosityPaS dynamic viscosity in Pa s
   * @param thermalConductivityWPerMK thermal conductivity in W/(m K)
   * @param heatCapacityJPerKgK constant-pressure heat capacity in J/(kg K)
   * @return immutable dimensionless numbers, regime and coefficient
   */
  public static Result smoothCircularTube(double densityKgPerM3, double velocityMPerS, double diameterM,
      double dynamicViscosityPaS, double thermalConductivityWPerMK, double heatCapacityJPerKgK) {
    double density = positive(densityKgPerM3, "densityKgPerM3");
    if (!Double.isFinite(velocityMPerS)) {
      throw new IllegalArgumentException("velocityMPerS must be finite");
    }
    double diameter = positive(diameterM, "diameterM");
    double viscosity = positive(dynamicViscosityPaS, "dynamicViscosityPaS");
    double conductivity = positive(thermalConductivityWPerMK, "thermalConductivityWPerMK");
    double heatCapacity = positive(heatCapacityJPerKgK, "heatCapacityJPerKgK");
    double reynolds = density * Math.abs(velocityMPerS) * diameter / viscosity;
    double prandtl = heatCapacity * viscosity / conductivity;
    if (!Double.isFinite(reynolds) || reynolds > MAX_REYNOLDS) {
      throw new UnsupportedOperationException(
          "PIPE_INTERNAL_CONVECTION_REYNOLDS_OUTSIDE_APPLICABILITY: Re=" + reynolds);
    }
    if (!Double.isFinite(prandtl) || prandtl < MIN_PRANDTL || prandtl > MAX_PRANDTL) {
      throw new UnsupportedOperationException(
          "PIPE_INTERNAL_CONVECTION_PRANDTL_OUTSIDE_APPLICABILITY: Pr=" + prandtl);
    }
    Regime regime;
    double nusselt;
    if (reynolds <= LAMINAR_LIMIT) {
      regime = Regime.LAMINAR;
      nusselt = LAMINAR_NUSSELT;
    } else if (reynolds < TURBULENT_LIMIT) {
      regime = Regime.TRANSITIONAL;
      double fraction = (reynolds - LAMINAR_LIMIT) / (TURBULENT_LIMIT - LAMINAR_LIMIT);
      nusselt = LAMINAR_NUSSELT
          + fraction * (gnielinskiNusselt(TURBULENT_LIMIT, prandtl) - LAMINAR_NUSSELT);
    } else {
      regime = Regime.TURBULENT;
      nusselt = gnielinskiNusselt(reynolds, prandtl);
    }
    double coefficient = nusselt * conductivity / diameter;
    return new Result(reynolds, prandtl, nusselt, coefficient, regime);
  }

  private static double gnielinskiNusselt(double reynolds, double prandtl) {
    double frictionFactor = Math.pow(0.79 * Math.log(reynolds) - 1.64, -2.0);
    double numerator = frictionFactor / 8.0 * (reynolds - 1000.0) * prandtl;
    double denominator =
        1.0 + 12.7 * Math.sqrt(frictionFactor / 8.0) * (Math.pow(prandtl, 2.0 / 3.0) - 1.0);
    return positive(numerator / denominator, "Gnielinski Nusselt number");
  }

  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }

  /** Correlation branch used for the returned Nusselt number. */
  public enum Regime {
    LAMINAR,
    TRANSITIONAL,
    TURBULENT
  }

  /** Immutable correlation result. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double reynoldsNumber;
    private final double prandtlNumber;
    private final double nusseltNumber;
    private final double heatTransferCoefficientWPerM2K;
    private final Regime regime;

    private Result(double reynoldsNumber, double prandtlNumber, double nusseltNumber,
        double heatTransferCoefficientWPerM2K, Regime regime) {
      this.reynoldsNumber = reynoldsNumber;
      this.prandtlNumber = prandtlNumber;
      this.nusseltNumber = nusseltNumber;
      this.heatTransferCoefficientWPerM2K = heatTransferCoefficientWPerM2K;
      this.regime = regime;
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

    /** @return inner-area heat-transfer coefficient in W/(m2 K) */
    public double getHeatTransferCoefficientWPerM2K() {
      return heatTransferCoefficientWPerM2K;
    }

    /** @return selected correlation regime */
    public Regime getRegime() {
      return regime;
    }
  }
}
