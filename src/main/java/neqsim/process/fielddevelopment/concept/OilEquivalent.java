package neqsim.process.fielddevelopment.concept;

/**
 * Conversion of gas and oil volumes to barrels of oil equivalent (boe).
 *
 * <p>
 * The volume-based convention of the Norwegian Offshore Directorate is used: 1000 Sm3 of gas has about the same heating
 * value as 1 Sm3 of oil and counts as 1 Sm3 of oil equivalent. One Sm3 is 6.2898 barrels, so one barrel of oil
 * equivalent is 0.159 Sm3 of oil or 159 Sm3 of gas. The number 6000 that is often quoted for gas is standard cubic
 * <b>feet</b> per barrel, not standard cubic metres.
 * </p>
 *
 * <p>
 * Emission intensity, unit cost and unit operating cost all divide by a production in boe. Use these methods wherever
 * such a value is calculated, so that the same energy gives the same result whether it is produced as gas or as oil.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class OilEquivalent {
  /** Volume of one oil barrel in Sm3. */
  public static final double SM3_PER_BARREL = 0.158987294928;

  /** Volume of gas in Sm3 that counts as one Sm3 of oil equivalent. */
  public static final double SM3_GAS_PER_SM3_OIL_EQUIVALENT = 1000.0;

  /**
   * Utility class, not to be instantiated.
   */
  private OilEquivalent() {
  }

  /**
   * Converts a gas volume, or a gas rate per unit of time, to barrels of oil equivalent.
   *
   * @param gasSm3 gas volume in Sm3
   * @return barrels of oil equivalent
   */
  public static double gasSm3ToBoe(double gasSm3) {
    return oilSm3ToBarrels(gasSm3 / SM3_GAS_PER_SM3_OIL_EQUIVALENT);
  }

  /**
   * Converts an oil volume, or an oil rate per unit of time, to barrels. One barrel of oil is one boe.
   *
   * @param oilSm3 oil volume in Sm3
   * @return barrels of oil
   */
  public static double oilSm3ToBarrels(double oilSm3) {
    return oilSm3 / SM3_PER_BARREL;
  }

  /**
   * Converts an oil volume in barrels, or an oil rate per unit of time, to Sm3.
   *
   * @param barrels oil volume in barrels
   * @return oil volume in Sm3
   */
  public static double barrelsToOilSm3(double barrels) {
    return barrels * SM3_PER_BARREL;
  }
}
