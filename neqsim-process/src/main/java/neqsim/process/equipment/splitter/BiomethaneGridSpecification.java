package neqsim.process.equipment.splitter;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Limits a biomethane must meet before it can be sent to the gas grid.
 *
 * <p>
 * Grid codes differ between countries and operators. The default values are typical European limits for screening:
 * </p>
 *
 * <table>
 * <caption>Default limits</caption>
 * <tr>
 * <th>Property</th>
 * <th>Limit</th>
 * </tr>
 * <tr>
 * <td>Methane</td>
 * <td>at least 95 vol%</td>
 * </tr>
 * <tr>
 * <td>CO2</td>
 * <td>at most 2.5 vol%</td>
 * </tr>
 * <tr>
 * <td>Superior Wobbe index</td>
 * <td>48.0 to 56.5 MJ/Nm3</td>
 * </tr>
 * <tr>
 * <td>H2S</td>
 * <td>at most 5 mg/Nm3</td>
 * </tr>
 * <tr>
 * <td>Water</td>
 * <td>at most 50 mg/Nm3</td>
 * </tr>
 * <tr>
 * <td>Oxygen</td>
 * <td>at most 1.0 vol%</td>
 * </tr>
 * </table>
 *
 * <p>
 * Replace them with the limits of the actual grid code. Limits that are not listed here, such as COS, mercaptans,
 * ammonia, siloxanes, hydrogen, hydrocarbon dew point and particles, are not checked.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class BiomethaneGridSpecification implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Creates a specification with typical European screening limits.
   */
  public BiomethaneGridSpecification() {
  }

  /** Lowest methane content in vol%. */
  private double minimumMethanePercent = 95.0;
  /** Highest CO2 content in vol%. */
  private double maximumCO2Percent = 2.5;
  /** Lowest superior Wobbe index in MJ/Nm3. */
  private double minimumWobbeIndex = 48.0;
  /** Highest superior Wobbe index in MJ/Nm3. */
  private double maximumWobbeIndex = 56.5;
  /** Highest H2S content in mg/Nm3. */
  private double maximumH2S = 5.0;
  /** Highest water content in mg/Nm3. */
  private double maximumWater = 50.0;
  /** Highest oxygen content in vol%. */
  private double maximumOxygenPercent = 1.0;

  /**
   * Compares a gas with all limits.
   *
   * <p>
   * A value that is not a number fails its limit, so an unknown quality is never reported as accepted.
   * </p>
   *
   * @param methanePercent methane content in vol%
   * @param co2Percent CO2 content in vol%
   * @param wobbeIndex superior Wobbe index in MJ/Nm3
   * @param h2s H2S content in mg/Nm3
   * @param water water content in mg/Nm3
   * @param oxygenPercent oxygen content in vol%
   * @return one sentence for each limit that is not met, empty when the gas meets all of them
   */
  public List<String> findFailures(double methanePercent, double co2Percent, double wobbeIndex, double h2s,
      double water, double oxygenPercent) {
    List<String> failures = new ArrayList<>();
    checkMinimum(failures, "methane", methanePercent, minimumMethanePercent, "vol%");
    checkMaximum(failures, "CO2", co2Percent, maximumCO2Percent, "vol%");
    checkMinimum(failures, "Wobbe index", wobbeIndex, minimumWobbeIndex, "MJ/Nm3");
    // A Wobbe index that is not a number has already failed the lower limit; do not report it twice.
    if (!Double.isNaN(wobbeIndex)) {
      checkMaximum(failures, "Wobbe index", wobbeIndex, maximumWobbeIndex, "MJ/Nm3");
    }
    checkMaximum(failures, "H2S", h2s, maximumH2S, "mg/Nm3");
    checkMaximum(failures, "water", water, maximumWater, "mg/Nm3");
    checkMaximum(failures, "oxygen", oxygenPercent, maximumOxygenPercent, "vol%");
    return failures;
  }

  /**
   * Adds a failure when a value is below its lower limit or not a number.
   *
   * @param failures list to add to
   * @param property name of the property
   * @param value calculated value
   * @param limit lower limit
   * @param unit unit of the value and the limit
   */
  private static void checkMinimum(List<String> failures, String property, double value, double limit, String unit) {
    if (!(value >= limit)) {
      failures.add(
          String.format(Locale.ROOT, "%s %.4g %s is below the minimum %.4g %s", property, value, unit, limit, unit));
    }
  }

  /**
   * Adds a failure when a value is above its upper limit or not a number.
   *
   * @param failures list to add to
   * @param property name of the property
   * @param value calculated value
   * @param limit upper limit
   * @param unit unit of the value and the limit
   */
  private static void checkMaximum(List<String> failures, String property, double value, double limit, String unit) {
    if (!(value <= limit)) {
      failures.add(
          String.format(Locale.ROOT, "%s %.4g %s is above the maximum %.4g %s", property, value, unit, limit, unit));
    }
  }

  /**
   * Returns the limits with units in the key names.
   *
   * @return map of limit name to value
   */
  public Map<String, Object> toMap() {
    Map<String, Object> limits = new LinkedHashMap<>();
    limits.put("minimumMethane_volPercent", minimumMethanePercent);
    limits.put("maximumCO2_volPercent", maximumCO2Percent);
    limits.put("minimumWobbeIndex_MJperNm3", minimumWobbeIndex);
    limits.put("maximumWobbeIndex_MJperNm3", maximumWobbeIndex);
    limits.put("maximumH2S_mgPerNm3", maximumH2S);
    limits.put("maximumWater_mgPerNm3", maximumWater);
    limits.put("maximumOxygen_volPercent", maximumOxygenPercent);
    return limits;
  }

  /**
   * Sets the lowest accepted methane content.
   *
   * @param percent methane content in vol%, from 0 to 100
   */
  public void setMinimumMethanePercent(double percent) {
    minimumMethanePercent = requirePercent(percent, "Minimum methane content");
  }

  /**
   * Sets the highest accepted CO2 content.
   *
   * @param percent CO2 content in vol%, from 0 to 100
   */
  public void setMaximumCO2Percent(double percent) {
    maximumCO2Percent = requirePercent(percent, "Maximum CO2 content");
  }

  /**
   * Sets the accepted band of the superior Wobbe index, at 25 degC combustion and 0 degC metering.
   *
   * @param minimum lowest value in MJ/Nm3
   * @param maximum highest value in MJ/Nm3
   * @throws IllegalArgumentException if a value is negative or not finite, or the minimum is above the maximum
   */
  public void setWobbeIndexRange(double minimum, double maximum) {
    requireNotNegative(minimum, "Minimum Wobbe index");
    requireNotNegative(maximum, "Maximum Wobbe index");
    if (minimum > maximum) {
      throw new IllegalArgumentException(
          "Minimum Wobbe index " + minimum + " is above the maximum " + maximum + " MJ/Nm3");
    }
    minimumWobbeIndex = minimum;
    maximumWobbeIndex = maximum;
  }

  /**
   * Sets the highest accepted H2S content.
   *
   * @param milligramPerNm3 H2S content in mg/Nm3
   */
  public void setMaximumH2S(double milligramPerNm3) {
    maximumH2S = requireNotNegative(milligramPerNm3, "Maximum H2S content");
  }

  /**
   * Sets the highest accepted water content.
   *
   * @param milligramPerNm3 water content in mg/Nm3
   */
  public void setMaximumWater(double milligramPerNm3) {
    maximumWater = requireNotNegative(milligramPerNm3, "Maximum water content");
  }

  /**
   * Sets the highest accepted oxygen content.
   *
   * @param percent oxygen content in vol%, from 0 to 100
   */
  public void setMaximumOxygenPercent(double percent) {
    maximumOxygenPercent = requirePercent(percent, "Maximum oxygen content");
  }

  /**
   * Refuses a percentage outside 0 to 100.
   *
   * @param value value to check
   * @param name name of the limit for the message
   * @return the value
   * @throws IllegalArgumentException if the value is outside the range or not a number
   */
  private static double requirePercent(double value, String name) {
    if (!(value >= 0.0 && value <= 100.0)) {
      throw new IllegalArgumentException(name + " must be from 0 to 100 vol%, got " + value);
    }
    return value;
  }

  /**
   * Refuses a negative or non-finite limit.
   *
   * @param value value to check
   * @param name name of the limit for the message
   * @return the value
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  private static double requireNotNegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be zero or a positive number, got " + value);
    }
    return value;
  }
}
