package neqsim.process.equipment.pipeline.twophasepipe.slugging;

/**
 * Ideal gas with two weakly compressible liquids of constant viscosity.
 *
 * <p>
 * This is the property model for laboratory air-water and air-oil rigs, where the gas is ideal and the liquid
 * properties are measured. Gas density is {@code p M / (R T)}. Each liquid density is linear in pressure about a
 * reference density at one atmosphere, with a constant bulk modulus.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ConstantSluggingFluid implements SluggingFluidProperties {
  private static final long serialVersionUID = 1L;

  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;
  /** Pressure at which the liquid reference densities apply, in Pa. */
  private static final double REFERENCE_PRESSURE_PA = 101325.0;
  /** Default bulk modulus of a liquid hydrocarbon in Pa. */
  private static final double DEFAULT_OIL_BULK_MODULUS_PA = 1.5e9;
  /** Default bulk modulus of water in Pa. */
  private static final double DEFAULT_WATER_BULK_MODULUS_PA = 2.2e9;

  private final double gasSpecificConstant;
  private final double gasViscosityPaS;
  private final double oilDensityKgM3;
  private final double oilViscosityPaS;
  private final double waterDensityKgM3;
  private final double waterViscosityPaS;

  /**
   * Create the fluid.
   *
   * @param temperatureK temperature in K
   * @param gasMolarMassKgMol gas molar mass in kg/mol
   * @param gasViscosityPaS gas viscosity in Pa s
   * @param oilDensityKgM3 oil density at one atmosphere in kg/m3
   * @param oilViscosityPaS oil viscosity in Pa s
   * @param waterDensityKgM3 water density at one atmosphere in kg/m3
   * @param waterViscosityPaS water viscosity in Pa s
   * @throws IllegalArgumentException if a value is not positive and finite
   */
  public ConstantSluggingFluid(double temperatureK, double gasMolarMassKgMol, double gasViscosityPaS,
      double oilDensityKgM3, double oilViscosityPaS, double waterDensityKgM3, double waterViscosityPaS) {
    requirePositive(temperatureK, "temperature");
    requirePositive(gasMolarMassKgMol, "gas molar mass");
    requirePositive(gasViscosityPaS, "gas viscosity");
    requirePositive(oilDensityKgM3, "oil density");
    requirePositive(oilViscosityPaS, "oil viscosity");
    requirePositive(waterDensityKgM3, "water density");
    requirePositive(waterViscosityPaS, "water viscosity");
    this.gasSpecificConstant = GAS_CONSTANT * temperatureK / gasMolarMassKgMol;
    this.gasViscosityPaS = gasViscosityPaS;
    this.oilDensityKgM3 = oilDensityKgM3;
    this.oilViscosityPaS = oilViscosityPaS;
    this.waterDensityKgM3 = waterDensityKgM3;
    this.waterViscosityPaS = waterViscosityPaS;
  }

  /**
   * Air and one liquid at a given temperature.
   *
   * <p>
   * The liquid is carried as the oil phase. The water phase gets fresh-water properties and is only used if water is
   * fed to the solver.
   * </p>
   *
   * @param temperatureK temperature in K
   * @param liquidDensityKgM3 liquid density at one atmosphere in kg/m3
   * @param liquidViscosityPaS liquid viscosity in Pa s
   * @return the fluid
   * @throws IllegalArgumentException if a value is not positive and finite
   */
  public static ConstantSluggingFluid airAndLiquid(double temperatureK, double liquidDensityKgM3,
      double liquidViscosityPaS) {
    return new ConstantSluggingFluid(temperatureK, 0.028965, 1.8e-5, liquidDensityKgM3, liquidViscosityPaS, 998.0,
        1.0e-3);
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

  /** {@inheritDoc} */
  @Override
  public double gasDensity(double pressurePa) {
    return pressurePa / gasSpecificConstant;
  }

  /** {@inheritDoc} */
  @Override
  public double gasDensityPressureDerivative(double pressurePa) {
    return 1.0 / gasSpecificConstant;
  }

  /** {@inheritDoc} */
  @Override
  public double oilDensity(double pressurePa) {
    return oilDensityKgM3 * (1.0 + (pressurePa - REFERENCE_PRESSURE_PA) / DEFAULT_OIL_BULK_MODULUS_PA);
  }

  /** {@inheritDoc} */
  @Override
  public double oilDensityPressureDerivative(double pressurePa) {
    return oilDensityKgM3 / DEFAULT_OIL_BULK_MODULUS_PA;
  }

  /** {@inheritDoc} */
  @Override
  public double waterDensity(double pressurePa) {
    return waterDensityKgM3 * (1.0 + (pressurePa - REFERENCE_PRESSURE_PA) / DEFAULT_WATER_BULK_MODULUS_PA);
  }

  /** {@inheritDoc} */
  @Override
  public double waterDensityPressureDerivative(double pressurePa) {
    return waterDensityKgM3 / DEFAULT_WATER_BULK_MODULUS_PA;
  }

  /** {@inheritDoc} */
  @Override
  public double gasViscosity(double pressurePa) {
    return gasViscosityPaS;
  }

  /** {@inheritDoc} */
  @Override
  public double oilViscosity(double pressurePa) {
    return oilViscosityPaS;
  }

  /** {@inheritDoc} */
  @Override
  public double waterViscosity(double pressurePa) {
    return waterViscosityPaS;
  }

  /** {@inheritDoc} */
  @Override
  public double pressureAtGasDensity(double gasDensityKgM3) {
    if (!(gasDensityKgM3 > 0.0) || Double.isInfinite(gasDensityKgM3)) {
      throw new IllegalArgumentException("gas density must be positive and finite");
    }
    return gasDensityKgM3 * gasSpecificConstant;
  }
}
