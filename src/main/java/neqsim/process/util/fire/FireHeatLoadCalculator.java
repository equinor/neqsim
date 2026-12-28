package neqsim.process.util.fire;

/**
 * Utility methods for estimating fire heat loads for blowdown and relief calculations.
 *
 * <p>
 * The calculator supports the legacy API 521 pool fire correlation as well as a generalized Stefan-Boltzmann
 * formulation that can account for configuration factors. The values are expressed in SI units to make them easy to
 * integrate with the rest of the NeqSim process equipment model.
 */
public final class FireHeatLoadCalculator {

  private FireHeatLoadCalculator() {
  }

  /** Stefan-Boltzmann constant in W/(m^2*K^4). */
  public static final double STEFAN_BOLTZMANN = 5.670374419e-8;

  /**
   * Coefficient of the API 521 pool-fire correlation with adequate drainage and firefighting, in W/m^1.64. It is the SI
   * form of 21,000 Btu/(h·ft^1.64): 21,000 · 0.29307107 W per Btu/h · 10.7639104^0.82 ≈ 43,200.
   */
  public static final double API_521_POOL_FIRE_COEFFICIENT = 43200.0;

  /**
   * Calculates total heat input from a pool fire using the API 521 correlation.
   *
   * <p>
   * API Standard 521, 7th ed. (2020), Eq. (7), gives the heat absorbed through the wetted surface with adequate
   * drainage and firefighting as
   *
   * <p>
   * Q = 43,200 · F · A^0.82 [W]
   *
   * <p>
   * where F is the environmental factor and A is the wetted surface area [m2]. This is the SI form of 21,000 · F ·
   * A^0.82 [Btu/h] with A in ft2. For facilities without adequate drainage and firefighting use
   * {@link ReliefValveSizing#calculateAPI521FireHeatInput(double, boolean, boolean)}, which has the higher coefficient,
   * and multiply by F.
   *
   * @param wettedArea Wetted surface area exposed to fire [m2]
   * @param environmentalFactor API 521 environmental factor, unitless (e.g., insulation quality)
   * @return Heat input from pool fire in Watts
   */
  public static double api521PoolFireHeatLoad(double wettedArea, double environmentalFactor) {
    if (wettedArea <= 0.0) {
      throw new IllegalArgumentException("Wetted area must be positive");
    }
    if (environmentalFactor <= 0.0) {
      throw new IllegalArgumentException("Environmental factor must be positive");
    }
    return API_521_POOL_FIRE_COEFFICIENT * environmentalFactor * Math.pow(wettedArea, 0.82);
  }

  /**
   * Calculates radiative heat flux using a generalized Stefan-Boltzmann approach.
   *
   * <p>
   * This method supports modern fire heat load calculations that use configuration/view factors instead of a pure
   * point-source assumption.
   *
   * @param emissivity Effective flame emissivity (0-1)
   * @param viewFactor Geometric view/configuration factor between flame and surface (0-1)
   * @param flameTemperatureK Flame or source temperature [K]
   * @param surfaceTemperatureK Current surface temperature [K]
   * @return Radiative heat flux toward the surface in W/m2
   */
  public static double generalizedStefanBoltzmannHeatFlux(double emissivity, double viewFactor,
      double flameTemperatureK, double surfaceTemperatureK) {
    if (emissivity < 0.0 || emissivity > 1.0) {
      throw new IllegalArgumentException("Emissivity must be between 0 and 1");
    }
    if (viewFactor < 0.0 || viewFactor > 1.0) {
      throw new IllegalArgumentException("View factor must be between 0 and 1");
    }
    if (flameTemperatureK <= 0.0 || surfaceTemperatureK <= 0.0) {
      throw new IllegalArgumentException("Temperatures must be positive Kelvin values");
    }

    return emissivity * viewFactor * STEFAN_BOLTZMANN
        * (Math.pow(flameTemperatureK, 4) - Math.pow(surfaceTemperatureK, 4));
  }
}
