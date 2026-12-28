package neqsim.pvtsimulation.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Water and brine property correlations for reservoir engineering.
 *
 * <p>
 * Provides empirical correlations for water/brine thermodynamic and transport properties commonly needed in reservoir
 * simulation and production engineering. All public methods use Kelvin for temperature and bara for pressure by
 * default.
 *
 * <p>
 * <b>Default units:</b> temperature in Kelvin (K), pressure in bara, salinity in ppm by weight (mg salt per kg brine,
 * so 10,000 ppm is 1 wt%) unless otherwise noted. Correlations are computed internally in their published unit systems
 * (typically Fahrenheit / psia) and converted at the API boundary. Input that is not a finite number, a temperature
 * that is not positive, and a negative pressure or salinity give an {@link IllegalArgumentException}.
 *
 * <p>
 * <b>Correlations included:</b>
 * <ul>
 * <li><b>Water FVF</b> - McCain (1990), with the salt correction of Numbere, Brigham and Standing (1977)</li>
 * <li><b>Water Viscosity</b> - McCain (1990) with pressure correction, and a cold water formula below 100 °F</li>
 * <li><b>Water Compressibility</b> - Meehan (1980), with the salt correction of Numbere, Brigham and Standing</li>
 * <li><b>Brine Density</b> - Batzle and Wang (1992)</li>
 * <li><b>Solution Gas-Water Ratio</b> - Culberson and McKetta (1951), with the salt correction of McCain</li>
 * <li><b>Water-Gas Surface Tension</b> - curves for 74 °F and 280 °F, based on Jennings and Newman (1971)</li>
 * </ul>
 *
 * @author ESOL
 * @version 2.0
 */
public final class WaterPropertyCorrelations {

  /** Conversion: Kelvin to Fahrenheit. */
  private static final double K_TO_F_SCALE = 9.0 / 5.0;
  /** Conversion offset: Kelvin to Fahrenheit. */
  private static final double K_TO_F_OFFSET = -459.67;
  /** Conversion: bara to psia. */
  private static final double BARA_TO_PSIA = 14.5038;
  /** Conversion: bara to MPa. */
  private static final double BARA_TO_MPA = 0.1;
  /** Conversion: 1/psi to 1/bara. */
  private static final double INV_PSI_TO_INV_BARA = 14.5038;

  /** Lowest temperature of the McCain viscosity correlation (Fahrenheit). */
  private static final double MCCAIN_VISCOSITY_MIN_F = 100.0;
  /** Lowest temperature for the viscosity of cold brine (Kelvin). Salt water freezes at about 252 K at the lowest. */
  private static final double BRINE_FREEZING_LIMIT_K = 252.0;

  private WaterPropertyCorrelations() {
    // Utility class
  }

  /**
   * Check the state of the water, so that bad input can not give a wrong number.
   *
   * @param temperatureK Temperature in Kelvin
   * @param pressureBara Pressure in bara
   * @param salinityPpm Salinity in ppm by weight
   * @throws IllegalArgumentException if a value is not finite, the temperature is not positive, the pressure is
   * negative or the salinity is outside 0 to 1,000,000 ppm
   */
  private static void validateState(double temperatureK, double pressureBara, double salinityPpm) {
    if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) {
      throw new IllegalArgumentException("Temperature must be a positive number in Kelvin, got " + temperatureK);
    }
    if (!Double.isFinite(pressureBara) || pressureBara < 0.0) {
      throw new IllegalArgumentException("Pressure must be zero or higher in bara, got " + pressureBara);
    }
    if (!Double.isFinite(salinityPpm) || salinityPpm < 0.0 || salinityPpm > 1.0e6) {
      throw new IllegalArgumentException("Salinity must be from 0 to 1,000,000 ppm by weight, got " + salinityPpm);
    }
  }

  /**
   * Convert salinity from ppm to weight percent.
   *
   * @param salinityPpm Salinity in ppm by weight
   * @return Salinity in weight percent
   */
  private static double toWeightPercent(double salinityPpm) {
    return salinityPpm / 1.0e4;
  }

  /**
   * Convert Kelvin to Fahrenheit.
   *
   * @param tempK Temperature in Kelvin
   * @return Temperature in Fahrenheit
   */
  private static double toF(double tempK) {
    return tempK * K_TO_F_SCALE + K_TO_F_OFFSET;
  }

  /**
   * Convert bara to psia.
   *
   * @param pBara Pressure in bara
   * @return Pressure in psia
   */
  private static double toPsia(double pBara) {
    return pBara * BARA_TO_PSIA;
  }

  // ==================== WATER FORMATION VOLUME FACTOR ====================

  /**
   * McCain (1991) water formation volume factor.
   *
   * <p>
   * Calculates Bw (res bbl/STB) for pure water (no salinity correction). Internally uses Fahrenheit/psia coefficients.
   *
   * $$ B_w = (1 + \Delta V_{wT})(1 + \Delta V_{wP}) $$
   *
   * @param temperatureK Temperature (Kelvin). Valid: 275 - 475 K
   * @param pressureBara Pressure (bara). Valid: 1 - 350 bara
   * @return Water formation volume factor (res bbl/STB), dimensionless
   */
  public static double waterFVFMcCain(double temperatureK, double pressureBara) {
    validateState(temperatureK, pressureBara, 0.0);
    double tf = toF(temperatureK);
    double pp = toPsia(pressureBara);

    double dvwt = -1.0001e-2 + 1.33391e-4 * tf + 5.50654e-7 * tf * tf;
    double dvwp = -1.95301e-9 * pp * tf - 1.72834e-13 * pp * pp * tf - 3.58922e-7 * pp - 2.25341e-10 * pp * pp;
    return (1.0 + dvwt) * (1.0 + dvwp);
  }

  /**
   * Water formation volume factor for brine.
   *
   * <p>
   * The McCain factor for pure water is multiplied by the salt correction of Numbere, Brigham and Standing (1977), with
   * S in wt%, p in psia and T in °F. The method name is historical: this is not the compressibility formula of Osif
   * (1988).
   *
   * $$ B_w = B_{w,pure} \left[1 + S \left(5.1 \times 10^{-8} p + (5.47 \times 10^{-6} - 1.95 \times 10^{-10} p)(T-60) +
   * (-3.23 \times 10^{-8} + 8.5 \times 10^{-13} p)(T-60)^2\right)\right] $$
   *
   * @param temperatureK Temperature (Kelvin). Valid: 275 - 475 K
   * @param pressureBara Pressure (bara). Valid: 1 - 350 bara
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent)
   * @return Water formation volume factor (res bbl/STB), dimensionless
   */
  public static double waterFVFOsif(double temperatureK, double pressureBara, double salinityPpm) {
    validateState(temperatureK, pressureBara, salinityPpm);
    double pp = toPsia(pressureBara);
    double tShift = toF(temperatureK) - 60.0;

    double changePerWeightPercent = 5.1e-8 * pp + (5.47e-6 - 1.95e-10 * pp) * tShift
        + (-3.23e-8 + 8.5e-13 * pp) * tShift * tShift;
    return waterFVFMcCain(temperatureK, pressureBara) * (1.0 + toWeightPercent(salinityPpm) * changePerWeightPercent);
  }

  // ==================== WATER VISCOSITY ====================

  /**
   * McCain dead water viscosity (no dissolved gas).
   *
   * <p>
   * The correlation of McCain (1990) is made for 100 to 400 °F, with T in °F and A and B from the salinity:
   *
   * $$ \mu_{w,dead} = A T^B $$
   *
   * <p>
   * The power law can not be used for cold water, because it goes to infinity at 0 °F. Below 100 °F (311 K) the value
   * at 100 °F is therefore multiplied by the viscosity ratio of pure water between the two temperatures, see
   * {@link #pureWaterViscosity(double)}. The result is continuous at 100 °F and the relative effect of salt is the one
   * at 100 °F. Without salt the values are within 10 % of IAPWS from 1 to 200 °C.
   *
   * @param temperatureK Temperature (Kelvin). Valid: 274 - 475 K
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent). Valid: 0 - 260,000 ppm
   * @return Dead water viscosity (cP)
   * @throws IllegalArgumentException if the temperature is below 252 K, where all salt water is frozen
   */
  public static double deadWaterViscosityMcCain(double temperatureK, double salinityPpm) {
    validateState(temperatureK, 0.0, salinityPpm);
    if (temperatureK < BRINE_FREEZING_LIMIT_K) {
      throw new IllegalArgumentException("Water is frozen below " + BRINE_FREEZING_LIMIT_K + " K, got " + temperatureK);
    }
    double tf = toF(temperatureK);
    double s = toWeightPercent(salinityPpm);
    double a = 109.574 - 8.40564 * s + 0.313314 * s * s + 8.72213e-3 * s * s * s;
    double b = -1.12166 + 2.63951e-2 * s - 6.79461e-4 * s * s - 5.47119e-5 * s * s * s + 1.55586e-6 * s * s * s * s;
    if (tf >= MCCAIN_VISCOSITY_MIN_F) {
      return a * Math.pow(tf, b);
    }
    double limitK = (MCCAIN_VISCOSITY_MIN_F - K_TO_F_OFFSET) / K_TO_F_SCALE;
    double coldWaterRatio = pureWaterViscosity(temperatureK) / pureWaterViscosity(limitK);
    return a * Math.pow(MCCAIN_VISCOSITY_MIN_F, b) * coldWaterRatio;
  }

  /**
   * Viscosity of pure water from a Vogel equation, within 2.5 % from 0 to 370 °C.
   *
   * $$ \mu = 0.02414 \times 10^{247.8 / (T - 140)} $$
   *
   * @param temperatureK Temperature (Kelvin)
   * @return Viscosity of pure water at low pressure (cP)
   */
  private static double pureWaterViscosity(double temperatureK) {
    return 0.02414 * Math.pow(10.0, 247.8 / (temperatureK - 140.0));
  }

  /**
   * McCain water viscosity with dissolved gas correction.
   *
   * <p>
   * Applies the pressure correction of McCain (1990) to the dead water viscosity. It is made for 86 to 167 °F. For
   * water without salt the published correction rises faster with pressure than IAPWS: the result is within 10 % up to
   * 100 bara, but about 20 % too high at 345 bara and 35 % too high at 500 bara.
   *
   * $$ \mu_w = \mu_{w,dead} \times [0.9994 + 4.0295 \times 10^{-5} P + 3.1062 \times 10^{-9} P^2] $$
   *
   * @param temperatureK Temperature (Kelvin)
   * @param pressureBara Pressure (bara)
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent)
   * @return Water viscosity at P and T (cP)
   */
  public static double waterViscosityMcCain(double temperatureK, double pressureBara, double salinityPpm) {
    validateState(temperatureK, pressureBara, salinityPpm);
    double pp = toPsia(pressureBara);
    double muDead = deadWaterViscosityMcCain(temperatureK, salinityPpm);
    double factor = 0.9994 + 4.0295e-5 * pp + 3.1062e-9 * pp * pp;
    return muDead * factor;
  }

  // ==================== WATER COMPRESSIBILITY ====================

  /**
   * Water compressibility without dissolved gas.
   *
   * <p>
   * Pure water follows Meehan (1980), with p in psia, T in °F and the compressibility in 1/psi:
   *
   * $$ 10^6 c_w = (3.8546 - 0.000134 p) + (-0.01052 + 4.77 \times 10^{-7} p) T + (3.9267 \times 10^{-5} - 8.8 \times
   * 10^{-10} p) T^2 $$
   *
   * <p>
   * Salt makes the water stiffer. The factor of Numbere, Brigham and Standing (1977) has S in wt%:
   *
   * $$ f = 1 + S^{0.7} (-0.052 + 0.00027 T - 1.14 \times 10^{-6} T^2 + 1.121 \times 10^{-9} T^3) $$
   *
   * @param temperatureK Temperature (Kelvin). Valid: 275 - 450 K
   * @param pressureBara Pressure (bara). Valid: 7 - 415 bara
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent). Valid: 0 - 250,000 ppm
   * @return Water compressibility (1/bara)
   */
  public static double waterCompressibilityMcCain(double temperatureK, double pressureBara, double salinityPpm) {
    validateState(temperatureK, pressureBara, salinityPpm);
    double tf = toF(temperatureK);
    double pp = toPsia(pressureBara);

    double cwPureInvPsi = 1.0e-6
        * ((3.8546 - 0.000134 * pp) + (-0.01052 + 4.77e-7 * pp) * tf + (3.9267e-5 - 8.8e-10 * pp) * tf * tf);
    double saltFactor = 1.0 + Math.pow(toWeightPercent(salinityPpm), 0.7)
        * (-0.052 + 2.7e-4 * tf - 1.14e-6 * tf * tf + 1.121e-9 * tf * tf * tf);

    // Convert from 1/psi to 1/bara
    return cwPureInvPsi * saltFactor * INV_PSI_TO_INV_BARA;
  }

  // ==================== BRINE DENSITY ====================

  /**
   * Batzle and Wang (1992) brine density correlation.
   *
   * <p>
   * Calculates brine density from temperature and pressure. Uses the Batzle-Wang formulation with temperature in
   * Celsius and pressure in MPa internally.
   *
   * @param temperatureK Temperature (Kelvin). Valid: 275 - 475 K
   * @param pressureBara Pressure (bara). Valid: 1 - 1000 bara
   * @param salinityWtFrac Salinity as weight fraction [0, 0.3]
   * @return Brine density (kg/m3)
   */
  public static double brineDensityBatzleWang(double temperatureK, double pressureBara, double salinityWtFrac) {
    double tc = temperatureK - 273.15;
    double pMPa = pressureBara * BARA_TO_MPA;
    double s = salinityWtFrac;

    double rhoW = 1.0 + 1.0e-6 * (-80.0 * tc - 3.3 * tc * tc + 0.00175 * tc * tc * tc + 489.0 * pMPa - 2.0 * tc * pMPa
        + 0.016 * tc * tc * pMPa - 1.3e-5 * tc * tc * tc * pMPa - 0.333 * pMPa * pMPa - 0.002 * tc * pMPa * pMPa);
    rhoW = rhoW * 1000.0;

    double rhoBrine = rhoW + s
        * (0.668 + 0.44 * s + 1.0e-6
            * (300.0 * pMPa - 2400.0 * pMPa * s + tc * (80.0 + 3.0 * tc - 3300.0 * s - 13.0 * pMPa + 47.0 * pMPa * s)))
        * 1000.0;
    return rhoBrine;
  }

  /**
   * Simple water density using Batzle-Wang with zero salinity.
   *
   * @param temperatureK Temperature (Kelvin)
   * @param pressureBara Pressure (bara)
   * @return Water density (kg/m3)
   */
  public static double waterDensity(double temperatureK, double pressureBara) {
    return brineDensityBatzleWang(temperatureK, pressureBara, 0.0);
  }

  // ==================== SOLUTION GAS-WATER RATIO ====================

  /**
   * Culberson and McKetta (1951) solution gas-water ratio for methane.
   *
   * <p>
   * Estimates the volume of gas dissolved in water at reservoir conditions, with the polynomials and the salt
   * correction of McCain (1990). S is in wt%, T in °F and p in psia:
   *
   * $$ R_{sw} = (A + B p + C p^2) \times 10^{-0.0840655 S T^{-0.285854}} $$
   *
   * <p>
   * A, B and C are polynomials in T. C is negative, so that the water takes up less extra gas at high pressure. The
   * polynomials are fitted from 1,000 to 10,000 psia (69 to 690 bara) and 100 to 340 °F (311 to 444 K). At lower
   * pressure the result is too high, because A is not zero.
   *
   * @param temperatureK Temperature (Kelvin). Valid: 311 - 444 K
   * @param pressureBara Pressure (bara). Valid: 69 - 690 bara
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent)
   * @return Solution gas-water ratio (Sm3/Sm3), never negative
   */
  public static double solutionGasWaterRatioCulberson(double temperatureK, double pressureBara, double salinityPpm) {
    validateState(temperatureK, pressureBara, salinityPpm);
    double tf = toF(temperatureK);
    double pp = toPsia(pressureBara);

    double a = 8.15839 - 6.12265e-2 * tf + 1.91663e-4 * tf * tf - 2.1654e-7 * tf * tf * tf;
    double b = 1.01021e-2 - 7.44241e-5 * tf + 3.05553e-7 * tf * tf - 2.94883e-10 * tf * tf * tf;
    double c = -1.0e-7
        * (9.02505 - 0.130237 * tf + 8.53425e-4 * tf * tf - 2.34122e-6 * tf * tf * tf + 2.37049e-9 * tf * tf * tf * tf);
    double rswPure = a + b * pp + c * pp * pp;

    // The power of T needs a positive temperature, so the salt effect is kept constant below 32 °F
    double saltExponent = -0.0840655 * toWeightPercent(salinityPpm) * Math.pow(Math.max(tf, 32.0), -0.285854);

    // Convert scf/bbl to Sm3/Sm3
    return Math.max(0.0, rswPure * Math.pow(10.0, saltExponent) * 0.178108);
  }

  // ==================== SURFACE TENSION ====================

  /**
   * Water-gas surface tension from two curves based on Jennings and Newman (1971).
   *
   * <p>
   * The tension between water and natural gas falls with pressure. It is given by one curve for 74 °F and one for 280
   * °F, with p in psia, and linear interpolation in temperature between them:
   *
   * $$ \sigma_{74} = 75 - 1.108 p^{0.349}, \quad \sigma_{280} = 53 - 0.1048 p^{0.637} $$
   *
   * <p>
   * Below 74 °F and above 280 °F the nearest curve is used. The result is therefore too high for very hot water: about
   * 8 % at 150 °C and 1 bara. The lowest answer is 1 mN/m. The effect of salt is not included.
   *
   * @param temperatureK Temperature (Kelvin). Valid: 296 - 411 K
   * @param pressureBara Pressure (bara). Valid: 1 - 700 bara
   * @return Surface tension (dyne/cm = mN/m)
   */
  public static double waterGasSurfaceTension(double temperatureK, double pressureBara) {
    validateState(temperatureK, pressureBara, 0.0);
    double pp = toPsia(pressureBara);

    double sigma74 = 75.0 - 1.108 * Math.pow(pp, 0.349);
    double sigma280 = 53.0 - 0.1048 * Math.pow(pp, 0.637);
    double hotFraction = Math.min(1.0, Math.max(0.0, (toF(temperatureK) - 74.0) / (280.0 - 74.0)));
    return Math.max(1.0, sigma74 + hotFraction * (sigma280 - sigma74));
  }

  // ==================== SUMMARY METHOD ====================

  /**
   * Compute a summary of water/brine properties at given conditions.
   *
   * <p>
   * All values are for water with the given salinity, except {@code Bw_McCain_resBblPerSTB} and
   * {@code sigma_wg_dynePerCm}, which have no salt correction.
   *
   * @param temperatureK Temperature (Kelvin)
   * @param pressureBara Pressure (bara)
   * @param salinityPpm Total dissolved solids (ppm NaCl equivalent)
   * @return Map of property name to value (SI units)
   */
  public static Map<String, Double> waterPropertiesSummary(double temperatureK, double pressureBara,
      double salinityPpm) {
    Map<String, Double> props = new LinkedHashMap<String, Double>();
    props.put("temperature_K", temperatureK);
    props.put("pressure_bara", pressureBara);
    props.put("salinity_ppm", salinityPpm);
    props.put("Bw_McCain_resBblPerSTB", waterFVFMcCain(temperatureK, pressureBara));
    props.put("Bw_Osif_resBblPerSTB", waterFVFOsif(temperatureK, pressureBara, salinityPpm));
    props.put("muW_dead_cP", deadWaterViscosityMcCain(temperatureK, salinityPpm));
    props.put("muW_cP", waterViscosityMcCain(temperatureK, pressureBara, salinityPpm));
    props.put("cw_invBara", waterCompressibilityMcCain(temperatureK, pressureBara, salinityPpm));
    props.put("rhoW_kgPerM3", brineDensityBatzleWang(temperatureK, pressureBara, salinityPpm / 1.0e6));
    props.put("Rsw_Sm3PerSm3", solutionGasWaterRatioCulberson(temperatureK, pressureBara, salinityPpm));
    props.put("sigma_wg_dynePerCm", waterGasSurfaceTension(temperatureK, pressureBara));
    return props;
  }
}
