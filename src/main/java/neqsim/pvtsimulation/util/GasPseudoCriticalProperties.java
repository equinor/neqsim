package neqsim.pvtsimulation.util;

import neqsim.util.annotation.AIExposable;

/**
 * Gas pseudocritical property correlations for natural gas mixtures.
 *
 * <p>
 * Provides correlations to estimate pseudocritical temperature (Kelvin) and pressure (bara) of natural gas mixtures
 * from gas specific gravity. These are essential inputs for corresponding-states correlations (Z-factor, viscosity,
 * compressibility) when detailed composition is unavailable.
 *
 * <p>
 * <b>Default units:</b> All public methods use Kelvin and bara. Internal correlation coefficients use Rankine and psia
 * as published, with conversion at the API boundary.
 *
 * <p>
 * <b>Supported correlations:</b>
 * <ul>
 * <li><b>Standing (1981)</b> - simple correlation from gas specific gravity</li>
 * <li><b>Sutton (1985)</b> - improved accuracy for wider range of gas gravities</li>
 * <li><b>Piper-McCain-Corredor (2012)</b> - uses non-hydrocarbon mole fractions</li>
 * </ul>
 *
 * <p>
 * <b>Acid gas correction:</b>
 * <ul>
 * <li><b>Wichert-Aziz (1972)</b> - correction for H2S and CO2 content</li>
 * </ul>
 *
 * @author ESOL
 * @version 2.0
 */
public final class GasPseudoCriticalProperties {

  /** Conversion factor: Rankine to Kelvin. */
  private static final double R_TO_K = 5.0 / 9.0;
  /** Conversion factor: Kelvin to Rankine. */
  private static final double K_TO_R = 9.0 / 5.0;
  /** Conversion factor: psia per bara. */
  private static final double PSIA_PER_BARA = 14.5038;

  private GasPseudoCriticalProperties() {
    // Utility class
  }

  /**
   * Validate a correlation-specific gas-specific-gravity range.
   *
   * @param gammaG gas specific gravity relative to air
   * @param min inclusive lower correlation bound
   * @param max inclusive upper correlation bound
   * @param correlation correlation name used in diagnostics
   * @throws IllegalArgumentException if the value is non-finite or outside the correlation range
   */
  private static void validateGasSpecificGravity(double gammaG, double min, double max, String correlation) {
    if (!Double.isFinite(gammaG) || gammaG < min || gammaG > max) {
      throw new IllegalArgumentException(
          correlation + " gas specific gravity must be finite and within [" + min + ", " + max + "], got " + gammaG);
    }
  }

  // ==================== STANDING (1981) ====================

  /**
   * Standing correlation for pseudocritical temperature (1981).
   *
   * <p>
   * Internally uses: $$ T_{pc} = 168 + 325 \gamma_g - 12.5 \gamma_g^2 \quad (\text{Rankine}) $$ then converts to
   * Kelvin.
   *
   * @param gammaG Gas specific gravity (air = 1.0). Typical range: 0.55 - 1.8
   * @return Pseudocritical temperature (Kelvin)
   */
  @AIExposable(description = "Calculate Standing pseudocritical temperature", category = "reservoir", safe = true)
  public static double pseudoCriticalTemperatureStanding(double gammaG) {
    validateGasSpecificGravity(gammaG, 0.55, 1.8, "Standing");
    double tpcR = 168.0 + 325.0 * gammaG - 12.5 * gammaG * gammaG;
    return tpcR * R_TO_K;
  }

  /**
   * Standing correlation for pseudocritical pressure (1981).
   *
   * <p>
   * Internally uses: $$ P_{pc} = 677 + 15 \gamma_g - 37.5 \gamma_g^2 \quad (\text{psia}) $$ then converts to bara.
   *
   * @param gammaG Gas specific gravity (air = 1.0). Typical range: 0.55 - 1.8
   * @return Pseudocritical pressure (bara)
   */
  @AIExposable(description = "Calculate Standing pseudocritical pressure", category = "reservoir", safe = true)
  public static double pseudoCriticalPressureStanding(double gammaG) {
    validateGasSpecificGravity(gammaG, 0.55, 1.8, "Standing");
    double ppcPsia = 677.0 + 15.0 * gammaG - 37.5 * gammaG * gammaG;
    return ppcPsia / PSIA_PER_BARA;
  }

  // ==================== SUTTON (1985) ====================

  /**
   * Sutton correlation for pseudocritical temperature (1985).
   *
   * <p>
   * Internally uses: $$ T_{pc} = 169.2 + 349.5 \gamma_g - 74.0 \gamma_g^2 \quad (\text{Rankine}) $$ then converts to
   * Kelvin.
   *
   * @param gammaG Gas specific gravity (air = 1.0). Valid range: 0.57 - 1.68
   * @return Pseudocritical temperature (Kelvin)
   */
  @AIExposable(description = "Calculate Sutton pseudocritical temperature", category = "reservoir", safe = true)
  public static double pseudoCriticalTemperatureSutton(double gammaG) {
    validateGasSpecificGravity(gammaG, 0.57, 1.68, "Sutton");
    double tpcR = 169.2 + 349.5 * gammaG - 74.0 * gammaG * gammaG;
    return tpcR * R_TO_K;
  }

  /**
   * Sutton correlation for pseudocritical pressure (1985).
   *
   * <p>
   * Internally uses: $$ P_{pc} = 756.8 - 131.0 \gamma_g - 3.6 \gamma_g^2 \quad (\text{psia}) $$ then converts to bara.
   *
   * @param gammaG Gas specific gravity (air = 1.0). Valid range: 0.57 - 1.68
   * @return Pseudocritical pressure (bara)
   */
  @AIExposable(description = "Calculate Sutton pseudocritical pressure", category = "reservoir", safe = true)
  public static double pseudoCriticalPressureSutton(double gammaG) {
    validateGasSpecificGravity(gammaG, 0.57, 1.68, "Sutton");
    double ppcPsia = 756.8 - 131.0 * gammaG - 3.6 * gammaG * gammaG;
    return ppcPsia / PSIA_PER_BARA;
  }

  // ==================== PIPER-McCAIN-CORREDOR (2012) ====================

  /**
   * Piper-McCain-Corredor correlation for pseudocritical temperature (2012).
   *
   * @param gammaG Total gas specific gravity (air = 1.0)
   * @param yH2S Mole fraction of H2S [0, 1]
   * @param yCO2 Mole fraction of CO2 [0, 1]
   * @param yN2 Mole fraction of N2 [0, 1]
   * @return Pseudocritical temperature (Kelvin)
   */
  public static double pseudoCriticalTemperaturePiper(double gammaG, double yH2S, double yCO2, double yN2) {
    double[] jk = piperJK(gammaG, yH2S, yCO2, yN2);
    double tpcR = jk[1] * jk[1] / jk[0];
    return tpcR * R_TO_K;
  }

  /**
   * Piper-McCain-Corredor correlation for pseudocritical pressure (2012).
   *
   * @param gammaG Total gas specific gravity (air = 1.0)
   * @param yH2S Mole fraction of H2S [0, 1]
   * @param yCO2 Mole fraction of CO2 [0, 1]
   * @param yN2 Mole fraction of N2 [0, 1]
   * @return Pseudocritical pressure (bara)
   */
  public static double pseudoCriticalPressurePiper(double gammaG, double yH2S, double yCO2, double yN2) {
    double[] jk = piperJK(gammaG, yH2S, yCO2, yN2);
    double tpcR = jk[1] * jk[1] / jk[0];
    double ppcPsia = tpcR / jk[0];
    return ppcPsia / PSIA_PER_BARA;
  }

  // Critical properties of non-hydrocarbon components (Rankine/psia for correlation)
  /** H2S critical temperature (Rankine). */
  private static final double TC_H2S = 672.35;
  /** H2S critical pressure (psia). */
  private static final double PC_H2S = 1306.0;
  /** CO2 critical temperature (Rankine). */
  private static final double TC_CO2 = 547.58;
  /** CO2 critical pressure (psia). */
  private static final double PC_CO2 = 1071.0;
  /** N2 critical temperature (Rankine). */
  private static final double TC_N2 = 227.16;
  /** N2 critical pressure (psia). */
  private static final double PC_N2 = 493.1;
  /** H2S specific gravity, molar mass 34.08 over 28.96 g/mol (air = 1.0). */
  private static final double GRAVITY_H2S = 1.1768;
  /** CO2 specific gravity, molar mass 44.01 over 28.96 g/mol (air = 1.0). */
  private static final double GRAVITY_CO2 = 1.5197;
  /** N2 specific gravity, molar mass 28.01 over 28.96 g/mol (air = 1.0). */
  private static final double GRAVITY_N2 = 0.9672;

  /**
   * Compute J and K Stewart-Burkhardt-Voo parameters using Piper-McCain-Corredor regression coefficients. All internal
   * calculations in Rankine/psia.
   *
   * <p>
   * J stands for Tpc/Ppc and K for Tpc/sqrt(Ppc). Each acid gas and nitrogen adds its mole fraction times its own Tc/Pc
   * (in J) or Tc/sqrt(Pc) (in K). The gravity terms use the gravity of the whole gas, not of the hydrocarbon part.
   *
   * @param gammaG Total gas specific gravity (air = 1.0)
   * @param yH2S Mole fraction of H2S
   * @param yCO2 Mole fraction of CO2
   * @param yN2 Mole fraction of N2
   * @return double array [J, K]
   * @throws IllegalArgumentException if the gravity is not positive or the mole fractions are not possible
   */
  private static double[] piperJK(double gammaG, double yH2S, double yCO2, double yN2) {
    if (!Double.isFinite(gammaG) || gammaG <= 0.0) {
      throw new IllegalArgumentException("Gas specific gravity must be finite and positive, got " + gammaG);
    }
    validateNonHydrocarbonFractions(yH2S, yCO2, yN2);

    double j = 0.11582 - 0.45820 * yH2S * (TC_H2S / PC_H2S) - 0.90348 * yCO2 * (TC_CO2 / PC_CO2)
        - 0.66026 * yN2 * (TC_N2 / PC_N2) + 0.70729 * gammaG - 0.099397 * gammaG * gammaG;
    double k = 3.8216 - 0.06534 * yH2S * (TC_H2S / Math.sqrt(PC_H2S)) - 0.42113 * yCO2 * (TC_CO2 / Math.sqrt(PC_CO2))
        - 0.91249 * yN2 * (TC_N2 / Math.sqrt(PC_N2)) + 17.438 * gammaG - 3.2191 * gammaG * gammaG;

    return new double[] {j, k};
  }

  /**
   * Check that the mole fractions of H2S, CO2 and N2 are possible.
   *
   * @param yH2S Mole fraction of H2S
   * @param yCO2 Mole fraction of CO2
   * @param yN2 Mole fraction of N2
   * @throws IllegalArgumentException if a fraction is negative or not finite, or if the sum is above one
   */
  private static void validateNonHydrocarbonFractions(double yH2S, double yCO2, double yN2) {
    double sum = yH2S + yCO2 + yN2;
    boolean possible = yH2S >= 0.0 && yCO2 >= 0.0 && yN2 >= 0.0 && sum <= 1.0 + 1.0e-9;
    if (!possible) {
      throw new IllegalArgumentException("Mole fractions must be zero or higher with a sum of at most 1, got H2S "
          + yH2S + ", CO2 " + yCO2 + " and N2 " + yN2);
    }
  }

  // ==================== SUTTON WITH NON-HYDROCARBONS ====================

  /**
   * Pseudocritical properties of a sour gas from Sutton, mole fraction mixing and Wichert-Aziz.
   *
   * <p>
   * The Sutton correlation is made for hydrocarbon gas. If it gets the gravity of the whole gas, heavy H2S and CO2 look
   * like heavy hydrocarbons. The steps are therefore:
   * <ol>
   * <li>Find the gravity of the hydrocarbon part: subtract H2S, CO2 and N2 from the gravity of the whole gas.</li>
   * <li>Use Sutton for the hydrocarbon part only.</li>
   * <li>Mix in the critical properties of H2S, CO2 and N2 by mole fraction (Kay).</li>
   * <li>Correct the mixture for H2S and CO2 with Wichert-Aziz.</li>
   * </ol>
   *
   * @param gammaG Specific gravity of the whole gas (air = 1.0)
   * @param yH2S Mole fraction of H2S [0, 1]
   * @param yCO2 Mole fraction of CO2 [0, 1]
   * @param yN2 Mole fraction of N2 [0, 1]
   * @return double array: [corrected Tpc (Kelvin), corrected Ppc (bara)]
   * @throws IllegalArgumentException if the mole fractions are not possible, or if the gravity does not fit them: the
   * hydrocarbon part must be between methane (0.55) and 1.68
   */
  public static double[] pseudoCriticalPropertiesSourGas(double gammaG, double yH2S, double yCO2, double yN2) {
    validateNonHydrocarbonFractions(yH2S, yCO2, yN2);
    double tpcK = (yH2S * TC_H2S + yCO2 * TC_CO2 + yN2 * TC_N2) * R_TO_K;
    double ppcBara = (yH2S * PC_H2S + yCO2 * PC_CO2 + yN2 * PC_N2) / PSIA_PER_BARA;

    double yHydrocarbon = 1.0 - yH2S - yCO2 - yN2;
    if (yHydrocarbon > 1.0e-9) {
      double gammaHydrocarbon = hydrocarbonGravity(gammaG, yH2S, yCO2, yN2, yHydrocarbon);
      tpcK += yHydrocarbon * pseudoCriticalTemperatureSutton(gammaHydrocarbon);
      ppcBara += yHydrocarbon * pseudoCriticalPressureSutton(gammaHydrocarbon);
    }
    return wichertAzizCorrection(tpcK, ppcBara, yH2S, yCO2);
  }

  /**
   * Gravity of the hydrocarbon part of a gas, for use in the Sutton correlation.
   *
   * <p>
   * Pure methane has a gravity of 0.554, just below the lower limit of Sutton (0.57). Values from 0.54, which leaves
   * room for rounded input, up to 0.57 are therefore set to 0.57. This changes Tpc and Ppc by about 2 % at most.
   *
   * @param gammaG Specific gravity of the whole gas
   * @param yH2S Mole fraction of H2S
   * @param yCO2 Mole fraction of CO2
   * @param yN2 Mole fraction of N2
   * @param yHydrocarbon Mole fraction of hydrocarbons, above zero
   * @return Specific gravity of the hydrocarbon part, at least 0.57
   * @throws IllegalArgumentException if the hydrocarbon part would be lighter than methane
   */
  private static double hydrocarbonGravity(double gammaG, double yH2S, double yCO2, double yN2, double yHydrocarbon) {
    double gammaHydrocarbon = (gammaG - GRAVITY_H2S * yH2S - GRAVITY_CO2 * yCO2 - GRAVITY_N2 * yN2) / yHydrocarbon;
    if (!(gammaHydrocarbon >= 0.54)) {
      throw new IllegalArgumentException(
          "Gas specific gravity " + gammaG + " does not fit H2S " + yH2S + ", CO2 " + yCO2 + " and N2 " + yN2
              + ": the hydrocarbon part would have gravity " + gammaHydrocarbon + ", lighter than methane (0.554)");
    }
    return Math.max(gammaHydrocarbon, 0.57);
  }

  // ==================== WICHERT-AZIZ CORRECTION (1972) ====================

  /**
   * Wichert-Aziz correction for acid gas effects on pseudocritical properties.
   *
   * <p>
   * Corrects pseudocritical properties for the presence of H2S and CO2: $$ \varepsilon = 120 (A^{0.9} - A^{1.6}) + 15
   * (B^{0.5} - B^4) $$ where $A = y_{H_2S} + y_{CO_2}$ and $B = y_{H_2S}$.
   *
   * @param tpcKelvin Pseudocritical temperature (Kelvin)
   * @param ppcBara Pseudocritical pressure (bara)
   * @param yH2S Mole fraction of H2S [0, 1]
   * @param yCO2 Mole fraction of CO2 [0, 1]
   * @return double array: [corrected Tpc (Kelvin), corrected Ppc (bara)]
   */
  public static double[] wichertAzizCorrection(double tpcKelvin, double ppcBara, double yH2S, double yCO2) {
    // Convert to Rankine/psia for internal calculation
    double tpcR = tpcKelvin * K_TO_R;
    double ppcPsia = ppcBara * PSIA_PER_BARA;

    double a = yH2S + yCO2;
    double b = yH2S;

    double epsilon = 120.0 * (Math.pow(a, 0.9) - Math.pow(a, 1.6)) + 15.0 * (Math.pow(b, 0.5) - Math.pow(b, 4.0));

    double tpcCorrR = tpcR - epsilon;
    double ppcCorrPsia = ppcPsia * tpcCorrR / (tpcR + b * (1.0 - b) * epsilon);

    return new double[] {tpcCorrR * R_TO_K, ppcCorrPsia / PSIA_PER_BARA};
  }

  // ==================== REDUCED PROPERTY CALCULATORS ====================

  /**
   * Calculate pseudoreduced temperature.
   *
   * @param temperatureK Temperature (Kelvin)
   * @param tpcKelvin Pseudocritical temperature (Kelvin)
   * @return Pseudoreduced temperature (dimensionless)
   */
  public static double pseudoReducedTemperature(double temperatureK, double tpcKelvin) {
    return temperatureK / tpcKelvin;
  }

  /**
   * Calculate pseudoreduced pressure.
   *
   * @param pressureBara Pressure (bara)
   * @param ppcBara Pseudocritical pressure (bara)
   * @return Pseudoreduced pressure (dimensionless)
   */
  public static double pseudoReducedPressure(double pressureBara, double ppcBara) {
    return pressureBara / ppcBara;
  }
}
