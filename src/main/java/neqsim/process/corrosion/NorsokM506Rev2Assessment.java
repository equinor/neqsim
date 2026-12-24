package neqsim.process.corrosion;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CO2 corrosion rate of carbon steel for one service condition, with the model, the inputs and the warnings behind it.
 *
 * <p>
 * The bare-steel rate comes from {@link NorsokM506Rev2}. That correlation is only defined inside a limited range. An
 * input outside the range is moved to the nearest limit, the change is reported in {@link #getWarnings()}, and
 * {@link #getRateModel()} no longer gives the name of the standard alone. The CO2 fugacity is treated differently: the
 * rate at the limit is scaled with the fugacity exponent of the correlation. Trace CO2 then gives a rate that goes to
 * zero, and a high CO2 pressure is not hidden behind the 10 bar limit.
 * </p>
 *
 * <p>
 * The inhibitor and glycol factors are applied to the bare-steel rate afterwards. They are NeqSim screening factors and
 * not part of the correlation. No credit is given for a protective FeCO3 film beyond what the pH functions contain.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class NorsokM506Rev2Assessment implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Model name when every input is inside the range of the standard. */
  public static final String RATE_MODEL = "NORSOK M-506 Rev. 2 section 5.2";

  /** Model name when at least one input is outside the range of the standard. */
  public static final String EXTRAPOLATED_RATE_MODEL = "NeqSim screening outside the range of NORSOK M-506 Rev. 2";

  /** pH basis when the caller supplied the pH. */
  public static final String PH_SUPPLIED = "supplied";

  /** pH basis when the pH was estimated from the CO2 fugacity and the water chemistry. */
  public static final String PH_ESTIMATED = "estimated from CO2, bicarbonate and ionic strength";

  private final List<String> warnings = new ArrayList<String>();
  private final double inSituPH;
  private final String pHBasis;
  private final double wallShearStressPa;
  private final double co2FugacityBar;
  private final double unmitigatedRateMmPerYear;
  private final double inhibitorFactor;
  private final double glycolFactor;
  private final boolean insideStandardRange;

  /**
   * Evaluates the rate for one service condition.
   *
   * @param temperatureC temperature in degrees Celsius
   * @param pressureBara total pressure in bara
   * @param co2MoleFraction CO2 mole fraction in the gas
   * @param inSituPH water pH at operating conditions
   * @param pHSupplied true if the caller supplied the pH, false if it is an estimate
   * @param wallShearStressPa wall shear stress in Pa
   * @param inhibitorFactor rate multiplier for the inhibitor, 1 without inhibitor
   * @param glycolFactor rate multiplier for glycol, 1 without glycol
   * @throws IllegalArgumentException if an input is not finite, or if the temperature, pressure or CO2 fraction is not
   * physically possible
   */
  NorsokM506Rev2Assessment(double temperatureC, double pressureBara, double co2MoleFraction, double inSituPH,
      boolean pHSupplied, double wallShearStressPa, double inhibitorFactor, double glycolFactor) {
    requirePossible(temperatureC > -273.15, temperatureC, "temperature (degrees C)");
    requirePossible(pressureBara > 0.0, pressureBara, "total pressure (bara)");
    requirePossible(co2MoleFraction >= 0.0 && co2MoleFraction <= 1.0, co2MoleFraction, "CO2 mole fraction");
    requirePossible(true, inSituPH, "in-situ pH");
    requirePossible(wallShearStressPa >= 0.0, wallShearStressPa, "wall shear stress (Pa)");
    requirePossible(inhibitorFactor >= 0.0 && inhibitorFactor <= 1.0, inhibitorFactor, "inhibitor factor");
    requirePossible(glycolFactor >= 0.0 && glycolFactor <= 1.0, glycolFactor, "glycol factor");
    this.inSituPH = inSituPH;
    this.pHBasis = pHSupplied ? PH_SUPPLIED : PH_ESTIMATED;
    this.wallShearStressPa = wallShearStressPa;
    this.inhibitorFactor = inhibitorFactor;
    this.glycolFactor = glycolFactor;
    if (co2MoleFraction == 0.0) {
      // Without CO2 there is no CO2 corrosion, and neither the range nor the pH matters.
      this.co2FugacityBar = 0.0;
      this.unmitigatedRateMmPerYear = 0.0;
      this.insideStandardRange = true;
      return;
    }
    double temperature = limitToRange(temperatureC, 5.0, 150.0, "temperature [C]");
    double pressure = limitToRange(pressureBara, 1.0, 1000.0, "total pressure [bara]");
    // The fugacity coefficient is taken at the limited pressure, and the partial pressure at the real one.
    this.co2FugacityBar = NorsokM506Rev2.fugacityBar(temperature, pressure, co2MoleFraction) * pressureBara / pressure;
    double limitedPH = limitToRange(inSituPH, 3.5, 6.5, "in-situ pH");
    double limitedShear = limitToRange(wallShearStressPa, 1.0, 150.0, "wall shear stress [Pa]");
    double limitedFugacity = Math.max(0.1, Math.min(10.0, co2FugacityBar));
    double rate = NorsokM506Rev2.rateMmPerYear(temperature, limitedFugacity, limitedPH, limitedShear);
    if (limitedFugacity != co2FugacityBar) {
      // The correlation uses exponent 0.36 up to 15 degrees C and 0.62 from 20 degrees C. The exponent that gives the
      // higher rate is used in between, and 0.62 always above 10 bar.
      double exponent = co2FugacityBar < limitedFugacity && temperature < 20.0 ? 0.36 : 0.62;
      rate *= Math.pow(co2FugacityBar / limitedFugacity, exponent);
      warnings.add("Outside the NORSOK M-506 Rev. 2 range: CO2 fugacity [bar] is " + rounded(co2FugacityBar)
          + ". The rate at " + limitedFugacity + " was scaled with the fugacity exponent " + exponent + ".");
    }
    this.unmitigatedRateMmPerYear = rate;
    this.insideStandardRange = warnings.isEmpty();
    if (!pHSupplied) {
      warnings.add("No water pH was given. pH " + rounded(inSituPH) + " was " + PH_ESTIMATED
          + ". H2S and organic acids are not included and can make the water more acidic.");
    }
  }

  /**
   * Moves one input to the nearest limit of the standard and records a warning when that changes it.
   *
   * @param value input value
   * @param minimum lower limit
   * @param maximum upper limit
   * @param name input name with unit
   * @return the value, or the nearest limit
   */
  private double limitToRange(double value, double minimum, double maximum, String name) {
    double limited = Math.max(minimum, Math.min(maximum, value));
    if (limited != value) {
      warnings.add("Outside the NORSOK M-506 Rev. 2 range: " + name + " is " + rounded(value)
          + ", and the rate was evaluated at " + limited + ". The actual rate can be higher or lower.");
    }
    return limited;
  }

  /**
   * Refuses a value that is not finite or not physically possible.
   *
   * @param possible result of the physical check
   * @param value input value
   * @param name input name with unit
   */
  private static void requirePossible(boolean possible, double value, String name) {
    if (!possible || !Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " is not possible: " + value);
    }
  }

  /**
   * Rounds a value to four significant digits for messages, so that a small fugacity is not shown as zero.
   *
   * @param value value to round
   * @return rounded value
   */
  private static double rounded(double value) {
    return new BigDecimal(value).round(new MathContext(4)).doubleValue();
  }

  /**
   * Classifies a corrosion rate.
   *
   * @param rateMmPerYear corrosion rate in mm/year
   * @return "Low" below 0.1, "Medium" below 0.3, "High" below 1.0 and "Very High" from 1.0 mm/year
   */
  static String severityOf(double rateMmPerYear) {
    if (rateMmPerYear < 0.1) {
      return "Low";
    }
    if (rateMmPerYear < 0.3) {
      return "Medium";
    }
    return rateMmPerYear < 1.0 ? "High" : "Very High";
  }

  /**
   * Gets the bare-steel rate.
   *
   * @return rate without inhibitor and glycol in mm/year
   */
  public double getUnmitigatedRateMmPerYear() {
    return unmitigatedRateMmPerYear;
  }

  /**
   * Gets the rate with the inhibitor and glycol factors applied.
   *
   * @return corrosion rate in mm/year
   */
  public double getRateMmPerYear() {
    return unmitigatedRateMmPerYear * inhibitorFactor * glycolFactor;
  }

  /**
   * Gets the severity class of the rate from {@link #getRateMmPerYear()}.
   *
   * @return "Low", "Medium", "High" or "Very High"
   */
  public String getSeverity() {
    return severityOf(getRateMmPerYear());
  }

  /**
   * Gets the name of the model behind the rate.
   *
   * @return {@link #RATE_MODEL} or {@link #EXTRAPOLATED_RATE_MODEL}
   */
  public String getRateModel() {
    return insideStandardRange ? RATE_MODEL : EXTRAPOLATED_RATE_MODEL;
  }

  /**
   * Tells whether every input is inside the range of the standard.
   *
   * @return true inside the range
   */
  public boolean isInsideStandardRange() {
    return insideStandardRange;
  }

  /**
   * Gets the pH behind the rate, before it is limited to the range of the standard.
   *
   * @return in-situ pH
   */
  public double getInSituPH() {
    return inSituPH;
  }

  /**
   * Gets the origin of the pH.
   *
   * @return {@link #PH_SUPPLIED} or {@link #PH_ESTIMATED}
   */
  public String getPHBasis() {
    return pHBasis;
  }

  /**
   * Gets the CO2 fugacity.
   *
   * @return CO2 fugacity in bar
   */
  public double getCO2FugacityBar() {
    return co2FugacityBar;
  }

  /**
   * Gets the wall shear stress, before it is limited to the range of the standard.
   *
   * @return wall shear stress in Pa
   */
  public double getWallShearStressPa() {
    return wallShearStressPa;
  }

  /**
   * Gets the inhibitor factor.
   *
   * @return rate multiplier, 1 without inhibitor
   */
  public double getInhibitorFactor() {
    return inhibitorFactor;
  }

  /**
   * Gets the glycol factor.
   *
   * @return rate multiplier, 1 without glycol
   */
  public double getGlycolFactor() {
    return glycolFactor;
  }

  /**
   * Gets the warnings about the range of the standard and an estimated pH.
   *
   * @return copy of the warnings, empty if there are none
   */
  public List<String> getWarnings() {
    return new ArrayList<String>(warnings);
  }

  /**
   * Converts the assessment to a JSON-ready map.
   *
   * @return ordered map with the rate, the model, the factors, the inputs and the warnings
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("rateModel", getRateModel());
    map.put("corrosionRate_mm_per_year", getRateMmPerYear());
    map.put("severity", getSeverity());
    map.put("unmitigatedRate_mm_per_year", unmitigatedRateMmPerYear);
    map.put("inhibitorFactor", inhibitorFactor);
    map.put("glycolFactor", glycolFactor);
    map.put("co2Fugacity_bar", co2FugacityBar);
    map.put("inSituPH", inSituPH);
    map.put("pHBasis", pHBasis);
    map.put("wallShearStress_Pa", wallShearStressPa);
    map.put("warnings", getWarnings());
    return map;
  }
}
