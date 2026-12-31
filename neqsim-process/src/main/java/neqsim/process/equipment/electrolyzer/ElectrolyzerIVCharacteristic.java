package neqsim.process.equipment.electrolyzer;

/**
 * Simple I-V (polarisation) characteristic for water electrolyzers.
 *
 * <p>
 * Computes the cell voltage from current density as the sum of three terms:
 * </p>
 *
 * <ul>
 * <li><b>Reversible voltage</b> from the Nernst equation, temperature-corrected from 1.229 V at 25&nbsp;&deg;C using
 * d{@code E_rev}/d{@code T} = -0.85 mV/K (Larminie &amp; Dicks, Fuel Cell Systems Explained, 2nd ed., 2003, Ch. 2).
 * Steam above 100&nbsp;&deg;C has its own line, see {@link #reversibleVoltage(double)}.</li>
 * <li><b>Activation overpotential</b> from a Tafel form {@code A &middot; ln(j / j0)} with technology-specific Tafel
 * slope {@code A} and exchange current density {@code j0}.</li>
 * <li><b>Ohmic + diffusion losses</b> from an effective area-specific resistance {@code R} multiplied by current
 * density.</li>
 * </ul>
 *
 * <p>
 * The model is a coarse engineering correlation. For example, its default alkaline coefficients give 1.7064354 V at
 * 80&nbsp;&deg;C and 0.4&nbsp;A/cm&sup2;, compared with the separate fixed-voltage default of 1.85 V. Technology
 * default voltage/current-efficiency/SEC qualification remains tracked in issue 4682; the coefficients are not a
 * validated equipment polarization curve.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class ElectrolyzerIVCharacteristic implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Reversible voltage at standard state (25 &deg;C, 1 bar). */
  private static final double E_REV_25C = 1.229;

  /** dE_rev/dT (V/K), Larminie &amp; Dicks. */
  private static final double DE_REV_DT = -0.85e-3;

  /** Above this temperature the feed is steam at 1 bar (K). */
  private static final double STEAM_TEMPERATURE_K = 373.15;

  /** Reference temperature of the two lines for steam (K). */
  private static final double STEAM_REFERENCE_K = 400.0;

  /** Reversible voltage of steam at 400 K (V), from a Gibbs energy of formation of -223.90 kJ/mol. */
  private static final double E_REV_STEAM_400K = 1.1603;

  /** Change of the reversible voltage of steam (V/K), from the Gibbs energies of formation at 400 and 1000 K. */
  private static final double DE_REV_STEAM_DT = -2.705e-4;

  /** Thermoneutral voltage of liquid water at 25 &deg;C (V), from an enthalpy of formation of -285.83 kJ/mol. */
  static final double V_THERMONEUTRAL_LIQUID = 1.481;

  /** Thermoneutral voltage of steam at 400 K (V), from an enthalpy of formation of -242.85 kJ/mol. */
  private static final double V_THERMONEUTRAL_STEAM_400K = 1.2585;

  /** Change of the thermoneutral voltage of steam (V/K), from the enthalpies of formation at 400 and 1000 K. */
  private static final double DV_THERMONEUTRAL_STEAM_DT = 4.33e-5;

  private final ElectrolyzerTechnology technology;

  /** Tafel slope (V/decade) used internally as A in V*ln10. */
  private double tafelSlope;

  /** Exchange current density (A/cm2). */
  private double exchangeCurrentDensity;

  /** Area-specific resistance (ohm*cm2). */
  private double areaSpecificResistance;

  /**
   * Create an I-V characteristic with technology-specific defaults.
   *
   * <p>
   * Default coefficients (Tafel slope, exchange current density, area-specific resistance) define a screening curve.
   * They do not necessarily reproduce the separate fixed-voltage values in {@link ElectrolyzerTechnology}.
   * </p>
   *
   * @param technology electrolyzer technology
   */
  public ElectrolyzerIVCharacteristic(ElectrolyzerTechnology technology) {
    if (technology == null) {
      throw new IllegalArgumentException("technology must not be null");
    }
    this.technology = technology;
    switch (technology) {
    case PEM:
      // Tafel slope 0.060 V/decade, j0 = 1e-3 A/cm2, R = 0.18 ohm*cm2.
      tafelSlope = 0.060;
      exchangeCurrentDensity = 1.0e-3;
      areaSpecificResistance = 0.18;
      break;
    case ALKALINE:
      // Lower j0, higher slope and resistance.
      tafelSlope = 0.090;
      exchangeCurrentDensity = 1.0e-4;
      areaSpecificResistance = 0.50;
      break;
    case SOEC:
      // High temperature reduces both the reversible voltage and the kinetic loss.
      tafelSlope = 0.040;
      exchangeCurrentDensity = 1.0e-2;
      areaSpecificResistance = 0.20;
      break;
    case AEM:
    default:
      tafelSlope = 0.075;
      exchangeCurrentDensity = 5.0e-4;
      areaSpecificResistance = 0.40;
      break;
    }
  }

  /**
   * Set Tafel slope used in {@code eta_act = A &middot; log10(j/j0)} (V/decade).
   *
   * @param tafelSlope Tafel slope (V/decade), must be positive
   */
  public void setTafelSlope(double tafelSlope) {
    if (tafelSlope <= 0.0) {
      throw new IllegalArgumentException("tafelSlope must be positive");
    }
    this.tafelSlope = tafelSlope;
  }

  /**
   * Get the Tafel slope.
   *
   * @return Tafel slope (V/decade)
   */
  public double getTafelSlope() {
    return tafelSlope;
  }

  /**
   * Set exchange current density {@code j0} (A/cm2). Must be positive.
   *
   * @param exchangeCurrentDensity exchange current density (A/cm2)
   */
  public void setExchangeCurrentDensity(double exchangeCurrentDensity) {
    if (exchangeCurrentDensity <= 0.0) {
      throw new IllegalArgumentException("exchangeCurrentDensity must be positive");
    }
    this.exchangeCurrentDensity = exchangeCurrentDensity;
  }

  /**
   * Get the exchange current density.
   *
   * @return exchange current density (A/cm2)
   */
  public double getExchangeCurrentDensity() {
    return exchangeCurrentDensity;
  }

  /**
   * Set the area-specific resistance (ohm*cm2). Must be non-negative.
   *
   * @param areaSpecificResistance area-specific resistance (ohm*cm2)
   */
  public void setAreaSpecificResistance(double areaSpecificResistance) {
    if (areaSpecificResistance < 0.0) {
      throw new IllegalArgumentException("areaSpecificResistance must be non-negative");
    }
    this.areaSpecificResistance = areaSpecificResistance;
  }

  /**
   * Get the area-specific resistance.
   *
   * @return area-specific resistance (ohm*cm2)
   */
  public double getAreaSpecificResistance() {
    return areaSpecificResistance;
  }

  /**
   * Get the electrolyzer technology these coefficients were configured for.
   *
   * @return technology
   */
  public ElectrolyzerTechnology getTechnology() {
    return technology;
  }

  /**
   * Get the reversible (Nernst) voltage at the given temperature.
   *
   * @param temperatureK stack temperature (Kelvin), must be positive
   * @return reversible cell voltage (V)
   */
  public double getReversibleVoltage(double temperatureK) {
    return reversibleVoltage(temperatureK);
  }

  /**
   * Lowest voltage that can split water at 1 bar: {@code E = -dG_f / 2F}.
   *
   * <p>
   * Liquid water and steam have different entropy, so there is one line for each. The liquid line would give 0.57 V at
   * 800 &deg;C, where steam needs 0.98 V. The steam line goes through the JANAF Gibbs energies of formation at 400 and
   * 1000 K. The two lines differ by 2 mV at 100 &deg;C. The effect of pressure is not included.
   * </p>
   *
   * @param temperatureK water temperature (K), must be positive
   * @return reversible cell voltage (V)
   * @throws IllegalArgumentException if the temperature is not a positive number
   */
  static double reversibleVoltage(double temperatureK) {
    if (!(temperatureK > 0.0)) {
      throw new IllegalArgumentException("temperatureK must be positive");
    }
    return temperatureK <= STEAM_TEMPERATURE_K ? E_REV_25C + DE_REV_DT * (temperatureK - 298.15)
        : E_REV_STEAM_400K + DE_REV_STEAM_DT * (temperatureK - STEAM_REFERENCE_K);
  }

  /**
   * Voltage where the electrical work covers the whole reaction enthalpy, {@code V = -dH_f / 2F}. A cell below it takes
   * up heat. Steam has a lower value than liquid water, because its heat of evaporation is supplied before the cell.
   *
   * @param temperatureK water temperature (K)
   * @param steam true for a steam feed, false for liquid water
   * @return thermoneutral cell voltage (V)
   */
  static double thermoneutralVoltage(double temperatureK, boolean steam) {
    return steam ? V_THERMONEUTRAL_STEAM_400K + DV_THERMONEUTRAL_STEAM_DT * (temperatureK - STEAM_REFERENCE_K)
        : V_THERMONEUTRAL_LIQUID;
  }

  /**
   * Get the cell voltage at the given current density and temperature.
   *
   * <p>
   * {@code E_cell = E_rev(T) + A &middot; log10(j / j0) + R &middot; j}
   * </p>
   *
   * <p>
   * Returns the reversible voltage if {@code currentDensity} is at or below {@code j0} (the cell is operating below the
   * activation threshold).
   * </p>
   *
   * @param currentDensity current density (A/cm2), must be non-negative
   * @param temperatureK stack temperature (Kelvin), must be positive
   * @return cell voltage (V)
   */
  public double getCellVoltage(double currentDensity, double temperatureK) {
    if (currentDensity < 0.0) {
      throw new IllegalArgumentException("currentDensity must be non-negative");
    }
    double eRev = getReversibleVoltage(temperatureK);
    if (currentDensity <= exchangeCurrentDensity) {
      return eRev;
    }
    double etaAct = tafelSlope * Math.log10(currentDensity / exchangeCurrentDensity);
    double etaOhm = areaSpecificResistance * currentDensity;
    return eRev + etaAct + etaOhm;
  }
}
