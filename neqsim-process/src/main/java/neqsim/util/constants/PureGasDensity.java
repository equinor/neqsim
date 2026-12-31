package neqsim.util.constants;

/**
 * Densities of pure CO2 and methane at the reference states of gas volumes, for conversion of Sm3 and Nm3 to mass.
 *
 * <p>
 * One Sm3 is a volume at 15 &deg;C and one Nm3 is a volume at 0 &deg;C, both at 1 atm. The same cubic metre therefore
 * holds about 5.5 % less gas as Sm3 than as Nm3, so a density must always be used with the volume that it belongs to.
 * </p>
 *
 * <p>
 * The densities follow from the real-gas law, density = p M / (Z R T). Pressure, temperatures and gas constant come
 * from {@link PhysicalConstants}, so the densities cannot differ from the definition of Sm3 in the rest of NeqSim. The
 * molar masses M and the compression factors Z are those of ISO 6976:2016, the same as in the table that
 * <code>Standard_ISO6976_2016</code> reads. All fields are compile-time constants, so there is no flash calculation and
 * no cost in use.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class PureGasDensity {
  /** Molar mass of CO2 in kg/mol. */
  private static final double CO2_MOLAR_MASS = 0.0440095;

  /** Molar mass of methane in kg/mol. */
  private static final double METHANE_MOLAR_MASS = 0.01604246;

  /** Compression factor of CO2 at 15 &deg;C and 1 atm. */
  private static final double CO2_COMPRESSION_FACTOR_15C = 0.99434;

  /** Compression factor of methane at 15 &deg;C and 1 atm. */
  private static final double METHANE_COMPRESSION_FACTOR_15C = 0.99802;

  /** Compression factor of methane at 0 &deg;C and 1 atm. */
  private static final double METHANE_COMPRESSION_FACTOR_0C = 0.99762;

  /** Density of CO2 in kg/Sm3, at 15 &deg;C and 1 atm: 1.8719. */
  public static final double CO2_KG_PER_SM3 = PhysicalConstants.atm * CO2_MOLAR_MASS
      / (CO2_COMPRESSION_FACTOR_15C * PhysicalConstants.R * PhysicalConstants.standardStateTemperature);

  /** Density of methane in kg/Sm3, at 15 &deg;C and 1 atm: 0.67982. */
  public static final double METHANE_KG_PER_SM3 = PhysicalConstants.atm * METHANE_MOLAR_MASS
      / (METHANE_COMPRESSION_FACTOR_15C * PhysicalConstants.R * PhysicalConstants.standardStateTemperature);

  /** Density of methane in kg/Nm3, at 0 &deg;C and 1 atm: 0.71744. */
  public static final double METHANE_KG_PER_NM3 = PhysicalConstants.atm * METHANE_MOLAR_MASS
      / (METHANE_COMPRESSION_FACTOR_0C * PhysicalConstants.R * PhysicalConstants.normalStateTemperature);

  /** Prevent instantiation. */
  private PureGasDensity() {
  }
}
