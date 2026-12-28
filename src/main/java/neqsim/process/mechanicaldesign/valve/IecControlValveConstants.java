package neqsim.process.mechanicaldesign.valve;

/**
 * Numerical constants of the gas sizing equations in IEC 60534-2-1, for the metric flow coefficient Kv.
 *
 * <p>
 * The standard gives every constant twice, once for Kv and once for Cv. The two differ by the factor 1.156, so a
 * constant for Cv in an equation for Kv makes the valve 16 % too large. All NeqSim gas valve calculations read the
 * constants from here and work in Kv. Convert to Cv only at the end.
 * </p>
 *
 * <p>
 * {@link #N6} and {@link #N9} describe the same physics. The ideal molar volume 22.414 m3/kmol and the density &rho;1 =
 * p1 M / (Z R T1) turn the volume flow equation into the mass flow equation, and 24.6 then gives 31.6.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class IecControlValveConstants {
  /**
   * Mass flow constant for Kv: W = N6 Fp Kv Y sqrt(x p1 &rho;1), with W in kg/h, p1 in bar absolute and &rho;1 in
   * kg/m3. The value for Cv is 27.3.
   */
  public static final double N6 = 31.6;

  /**
   * Volume flow constant for Kv: Q = N9 Fp Kv p1 Y sqrt(x / (M T1 Z)), with Q in m3/h at 273.15 K and 101.325 kPa, p1
   * in kPa absolute, M in g/mol and T1 in K.
   */
  public static final double N9 = 24.6;

  /**
   * Private constructor, because this class only holds constants.
   */
  private IecControlValveConstants() {
  }
}
