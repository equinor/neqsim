package neqsim.standards.oilquality;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.unit.TemperatureUnit;

/**
 * Estimated Cold Filter Plugging Point (CFPP) - EN 116 (screening correlation).
 *
 * <p>
 * The CFPP is the highest temperature at which a given volume of fuel fails to pass through a standardised filtration
 * device within a specified time when cooled. It characterises the low-temperature operability of diesel and heating
 * oils and is widely used in European specifications.
 * </p>
 *
 * <p>
 * <b>This class returns an estimate, not a laboratory measurement.</b> For untreated middle distillates the CFPP
 * closely tracks the cloud point (wax appearance temperature), which is obtained internally from
 * {@link Standard_ASTM_D2500}:
 * </p>
 *
 * <pre>
 * {@code
 * CFPP[C] = cloudPoint[C] + offset
 * }
 * </pre>
 *
 * <p>
 * The default offset is {@code 0.0 C} (CFPP equal to cloud point). For untreated fuels the CFPP is commonly within a
 * few degrees of the cloud point; cold-flow additives can depress the CFPP well below the cloud point, in which case
 * the offset should be set from response testing. The offset is configurable. For rigorous work, calibrate against EN
 * 116 laboratory data.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * Standard_EN116 cfpp = new Standard_EN116(dieselFluid);
 * cfpp.setOffset(-2.0);
 * cfpp.calculate();
 * double cfppC = cfpp.getValue("CFPP", "C");
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class Standard_EN116 extends neqsim.standards.Standard {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(Standard_EN116.class);

  /** Cold filter plugging point in Celsius. */
  private double cfppC = Double.NaN;

  /** Cloud point in Celsius used as the basis. */
  private double cloudPointC = Double.NaN;

  /** Offset added to the cloud point to obtain CFPP, in Celsius. */
  private double offsetC = 0.0;

  /** Optional maximum CFPP specification limit in Celsius (NaN = no limit). */
  private double maxCfppSpecC = Double.NaN;

  /**
   * Constructor for Standard_EN116.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object representing the fuel
   */
  public Standard_EN116(SystemInterface thermoSystem) {
    super("Standard_EN116", "EN 116 - Estimated Cold Filter Plugging Point", thermoSystem);
  }

  private String calculationMessage = "Not calculated";

  /**
   * Describes unavailable results from the latest calculation.
   *
   * @return diagnostic text, or an empty string when the calculation succeeded
   */
  public String getCalculationMessage() {
    return calculationMessage;
  }

  /** {@inheritDoc} */
  @Override
  public void calculate() {
    calculationMessage = "";
    cfppC = Double.NaN;
    cloudPointC = Double.NaN;
    try {
      Standard_ASTM_D2500 d2500 = new Standard_ASTM_D2500(thermoSystem);
      d2500.calculate();
      cloudPointC = d2500.getValue("cloudPoint", "C");

      if (!Double.isFinite(cloudPointC)) {
        calculationMessage = "CFPP requires a cloud point. " + d2500.getCalculationMessage();
        return;
      }

      double estimate = cloudPointC + offsetC;
      if (Double.isFinite(estimate)) {
        cfppC = estimate;
      } else {
        calculationMessage = "CFPP is not finite. Check the cloud point offset.";
        logger.warn("{}", calculationMessage);
      }
    } catch (Exception ex) {
      calculationMessage = "CFPP calculation failed: " + ex.getMessage();
      logger.warn("{}", calculationMessage);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter, String returnUnit) {
    if ("CFPP".equalsIgnoreCase(returnParameter) || "cloudPoint".equalsIgnoreCase(returnParameter)
        || "CP".equalsIgnoreCase(returnParameter)) {
      return TemperatureUnit.convert(getValue(returnParameter), "C", returnUnit);
    }
    return getValue(returnParameter);
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter) {
    if ("CFPP".equalsIgnoreCase(returnParameter)) {
      return cfppC;
    } else if ("cloudPoint".equalsIgnoreCase(returnParameter) || "CP".equalsIgnoreCase(returnParameter)) {
      return cloudPointC;
    } else {
      logger.error("returnParameter not supported: {}", returnParameter);
      return Double.NaN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getUnit(String returnParameter) {
    return "C";
  }

  /** {@inheritDoc} */
  @Override
  public boolean isOnSpec() {
    if (Double.isNaN(cfppC)) {
      return false;
    }
    if (Double.isNaN(maxCfppSpecC)) {
      return true;
    }
    return cfppC <= maxCfppSpecC;
  }

  /**
   * Sets the offset (in Celsius) added to the cloud point to estimate the CFPP.
   *
   * @param offset offset in Celsius (default 0.0)
   */
  public void setOffset(double offset) {
    this.offsetC = offset;
  }

  /**
   * Gets the offset (in Celsius) currently applied to the cloud point.
   *
   * @return the offset in Celsius
   */
  public double getOffset() {
    return offsetC;
  }

  /**
   * Sets an optional maximum CFPP specification limit used by {@link #isOnSpec()}.
   *
   * @param maxCfpp maximum allowed CFPP
   * @param maxCfppUnit temperature unit, one of {@code "C"}, {@code "K"}, {@code "F"}, {@code "R"}
   */
  public void setMaxCfppSpec(double maxCfpp, String maxCfppUnit) {
    this.maxCfppSpecC = TemperatureUnit.convert(maxCfpp, maxCfppUnit, "C");
  }

  /**
   * Clears any previously configured maximum CFPP specification limit.
   */
  public void clearMaxCfppSpec() {
    this.maxCfppSpecC = Double.NaN;
  }

}
