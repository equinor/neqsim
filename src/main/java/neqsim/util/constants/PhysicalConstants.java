package neqsim.util.constants;

/**
 * Shared physical constants and reference states without a dependency on thermodynamic models.
 *
 * <p>
 * Values and legacy spellings are retained from ThermodynamicConstantsInterface for numerical compatibility. This
 * extraction does not update the constants to a newer reference dataset.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PhysicalConstants {
  /** Universal gas constant in J/(mol K). */
  public static final double R = 8.3144621;
  /** Legacy approximation of pi. */
  public static final double pi = 3.14159265;
  /** Standard gravitational acceleration in m/s^2. */
  public static final double gravity = 9.80665;
  /** Avogadro constant in 1/mol; legacy spelling retained. */
  public static final double avagadroNumber = 6.023e23;
  /** Reference temperature in K. */
  public static final double referenceTemperature = 273.15;
  /** Reference pressure in bar. */
  public static final double referencePressure = 1.01325;
  /** Standard atmosphere in Pa. */
  public static final double atm = 101325;
  /** Boltzmann constant in J/K. */
  public static final double boltzmannConstant = 1.38066e-23;
  /** Elementary charge in C. */
  public static final double electronCharge = 1.6021917e-19;
  /** Planck constant in J s. */
  public static final double planckConstant = 6.626196e-34;
  /** Vacuum permittivity in F/m; legacy spelling retained. */
  public static final double vacumPermittivity = 8.85419e-12;
  /** Faraday constant in C/mol. */
  public static final double faradayConstant = 96486.70;
  /** Standard-state temperature in K. */
  public static final double standardStateTemperature = 288.15;
  /** Normal-state temperature in K. */
  public static final double normalStateTemperature = 273.15;
  /** Molar mass of air in g/mol. */
  public static final double molarMassAir = 28.96546;

  /** Prevent instantiation. */
  private PhysicalConstants() {
  }
}
