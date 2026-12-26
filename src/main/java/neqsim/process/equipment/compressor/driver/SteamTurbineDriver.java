package neqsim.process.equipment.compressor.driver;

import neqsim.thermo.util.steam.Iapws_if97;

/**
 * Steam turbine driver model.
 *
 * <p>
 * Models steam turbine performance including:
 * </p>
 * <ul>
 * <li>Inlet steam conditions (pressure, temperature)</li>
 * <li>Exhaust pressure (condensing or back-pressure)</li>
 * <li>Extraction steam for process use</li>
 * <li>Willans line efficiency characteristics</li>
 * </ul>
 *
 * <p>
 * <strong>Steam consumption</strong>
 * </p>
 * <p>
 * The theoretical steam rate comes from the isentropic enthalpy drop between inlet and exhaust in the IAPWS-IF97 steam
 * tables, also when the exhaust is wet. The full-load steam rate is the theoretical rate divided by the design
 * efficiency. A straight Willans line gives part load, with 10% of the full-load steam at no load. Lines from the
 * supplier can be given with {@link #setWillansLineParameters(double, double)}.
 * </p>
 *
 * <p>
 * <strong>Steam Turbine Types</strong>
 * </p>
 * <ul>
 * <li><strong>Back-pressure:</strong> Exhaust at process steam pressure</li>
 * <li><strong>Condensing:</strong> Exhaust to condenser at vacuum</li>
 * <li><strong>Extraction:</strong> Steam taken from intermediate stage</li>
 * </ul>
 *
 * <p>
 * <strong>Example Usage</strong>
 * </p>
 *
 * <pre>
 * SteamTurbineDriver turbine = new SteamTurbineDriver(5000, 6000, 0.75);
 * turbine.setInletPressure(42.0); // 42 bara inlet
 * turbine.setInletTemperature(400.0); // 400°C inlet
 * turbine.setExhaustPressure(0.1); // 0.1 bara condensing
 *
 * double power = turbine.getAvailablePower(6000);
 * double steamRate = turbine.getSteamConsumption(4000, 6000); // kg/hr
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class SteamTurbineDriver extends DriverCurveBase {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1003L;

  /** Turbine type enumeration. */
  public enum TurbineType {
    BACK_PRESSURE, CONDENSING, EXTRACTION
  }

  /** Turbine type. */
  private TurbineType turbineType = TurbineType.CONDENSING;

  /** Inlet steam pressure in bara. */
  private double inletPressure = 42.0;

  /** Inlet steam temperature in Celsius. */
  private double inletTemperature = 400.0;

  /** Exhaust pressure in bara. */
  private double exhaustPressure = 0.1;

  /** Extraction pressure in bara (for extraction turbines). */
  private double extractionPressure = 5.0;

  /** Extraction flow rate in kg/s. */
  private double extractionFlow = 0.0;

  /** Default steam flow at no load as a fraction of the steam flow at rated power. */
  private static final double NO_LOAD_STEAM_FRACTION = 0.1;

  /** Largest distance in K from the saturation temperature that is read as saturated steam (one-decimal input). */
  private static final double SATURATION_TOLERANCE = 0.05;

  /** Steam rate at no-load in kg per kWh of rated power from the supplier. NaN when it is calculated. */
  private double noLoadSteamRate = Double.NaN;

  /** Incremental steam rate in kg/kWh from the supplier. NaN when it is calculated. */
  private double incrementalSteamRate = Double.NaN;

  /** Speed turndown capability. */
  private double speedTurndown = 0.6;

  /**
   * Default constructor.
   */
  public SteamTurbineDriver() {
  }

  /**
   * Constructor with rated power and efficiency.
   *
   * @param ratedPowerKW rated power in kW
   * @param designEfficiency design efficiency at rated conditions (0-1)
   */
  public SteamTurbineDriver(double ratedPowerKW, double designEfficiency) {
    super(ratedPowerKW, 6000.0, designEfficiency); // Typical ST speed
    this.minSpeed = ratedSpeed * speedTurndown;
  }

  /**
   * Constructor with full parameters.
   *
   * @param ratedPowerKW rated power in kW
   * @param ratedSpeedRPM rated speed in RPM
   * @param designEfficiency design efficiency at rated conditions (0-1)
   */
  public SteamTurbineDriver(double ratedPowerKW, double ratedSpeedRPM, double designEfficiency) {
    super(ratedPowerKW, ratedSpeedRPM, designEfficiency);
    this.minSpeed = ratedSpeed * speedTurndown;
  }

  /** {@inheritDoc} */
  @Override
  public String getDriverType() {
    return "SteamTurbine_" + turbineType.name();
  }

  /** {@inheritDoc} */
  @Override
  public double getAvailablePower(double speed) {
    if (speed < minSpeed || speed > maxSpeed) {
      return 0.0;
    }

    // Steam turbines have relatively flat power curve with speed
    double speedRatio = speed / ratedSpeed;
    double speedFactor = 0.9 + 0.1 * speedRatio;

    // Account for extraction steam if applicable
    double extractionDerating = 1.0;
    if (turbineType == TurbineType.EXTRACTION && extractionFlow > 0) {
      // Rough estimate: extraction reduces available power
      extractionDerating = 0.95; // Simplified
    }

    return ratedPower * speedFactor * extractionDerating;
  }

  /** {@inheritDoc} */
  @Override
  public double getEfficiency(double speed, double loadFraction) {
    if (speed < minSpeed || speed > maxSpeed) {
      return 0.0;
    }
    if (loadFraction <= 0 || loadFraction > 1.1) {
      return 0.0;
    }

    // Steam turbine efficiency follows Willans line
    // Part-load efficiency drops due to fixed losses
    double loadFactor = 0.7 + 0.3 * loadFraction;

    // Speed effect (small)
    double speedRatio = speed / ratedSpeed;
    double speedFactor = 0.95 + 0.05 * speedRatio;

    return designEfficiency * loadFactor * speedFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getAmbientDeratingFactor() {
    // Steam turbine derating based on cooling water temperature (for condensing)
    if (turbineType == TurbineType.CONDENSING) {
      // Higher cooling water temp = higher exhaust pressure = less power
      double coolingWaterTemp = ambientTemperature + 10.0; // Assume 10°C approach
      double baseTemp = 25.0;
      if (coolingWaterTemp > baseTemp) {
        double tempRise = coolingWaterTemp - baseTemp;
        return Math.max(0.8, 1.0 - 0.01 * tempRise);
      }
    }
    return 1.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getFuelConsumption(double powerOutput, double speed) {
    // Returns steam consumption in kg/hr
    return getSteamConsumption(powerOutput, speed);
  }

  /**
   * Gets the steam flow at the turbine inlet for a given power output.
   *
   * <p>
   * Uses the Willans line: steam = noLoadRate * ratedPower + incrementalRate * powerOutput. Without supplier data the
   * line goes through the calculated full-load steam flow at rated power, with 10% of that flow at no load.
   * </p>
   *
   * <p>
   * An extraction turbine needs more inlet steam, because the extracted steam does not expand to the exhaust pressure.
   * The addition is the extraction flow times the part of the enthalpy drop that is lost.
   * </p>
   *
   * @param powerOutput power output in kW
   * @param speed operating speed in RPM
   * @return steam consumption in kg/hr, zero without load or outside the speed range
   * @throws IllegalArgumentException if the steam conditions, the design efficiency or the extraction can not be used
   */
  public double getSteamConsumption(double powerOutput, double speed) {
    if (powerOutput <= 0 || speed < minSpeed || speed > maxSpeed) {
      return 0.0;
    }

    double noLoadRate = noLoadSteamRate;
    double incrementalRate = incrementalSteamRate;
    if (Double.isNaN(incrementalRate)) {
      double fullLoadRate = calculateFullLoadSteamRate();
      noLoadRate = NO_LOAD_STEAM_FRACTION * fullLoadRate;
      incrementalRate = (1.0 - NO_LOAD_STEAM_FRACTION) * fullLoadRate;
    }
    return addExtractionSteam(noLoadRate * ratedPower + incrementalRate * powerOutput);
  }

  /**
   * Gets the theoretical steam rate, which is the steam a turbine without losses needs.
   *
   * @return theoretical steam rate in kg/kWh
   * @throws IllegalArgumentException if the steam conditions can not be used
   */
  public double getTheoreticalSteamRate() {
    return 3600.0 / calculateEnthalpyDrop(exhaustPressure, "Exhaust"); // kJ/kWh divided by kJ/kg
  }

  /**
   * Calculates the steam rate at rated power from the theoretical rate and the design efficiency.
   *
   * @return steam rate in kg/kWh
   * @throws IllegalArgumentException if the design efficiency is not above 0 and up to 1
   */
  private double calculateFullLoadSteamRate() {
    if (!(designEfficiency > 0.0 && designEfficiency <= 1.0)) {
      throw new IllegalArgumentException(
          "Design efficiency of the steam turbine must be above 0 and up to 1, but is " + designEfficiency + ".");
    }
    return getTheoreticalSteamRate() / designEfficiency;
  }

  /**
   * Adds the inlet steam that replaces the work lost by extraction.
   *
   * @param steamWithoutExtraction steam flow for the same power without extraction, in kg/hr
   * @return inlet steam flow in kg/hr, unchanged for a turbine without extraction
   * @throws IllegalArgumentException if the extraction can not be supplied at this power or pressure
   */
  private double addExtractionSteam(double steamWithoutExtraction) {
    if (turbineType != TurbineType.EXTRACTION || extractionFlow <= 0.0) {
      return steamWithoutExtraction;
    }
    if (!(extractionPressure > exhaustPressure)) {
      throw new IllegalArgumentException("Extraction pressure " + extractionPressure
          + " bara must be above the exhaust pressure " + exhaustPressure + " bara.");
    }
    double extracted = extractionFlow * 3600.0; // kg/s to kg/hr
    double usedPart = calculateEnthalpyDrop(extractionPressure, "Extraction")
        / calculateEnthalpyDrop(exhaustPressure, "Exhaust");
    double inletSteam = steamWithoutExtraction + extracted * (1.0 - usedPart);
    if (!(inletSteam >= extracted)) {
      throw new IllegalArgumentException("Extraction of " + extracted + " kg/hr is more than the inlet steam of "
          + inletSteam + " kg/hr at this power.");
    }
    return inletSteam;
  }

  /**
   * Calculates the isentropic enthalpy drop from the inlet to a lower pressure with the IAPWS-IF97 steam tables.
   *
   * @param outletPressure outlet pressure in bara
   * @param outletName name of the outlet for messages
   * @return enthalpy drop in kJ/kg, above zero
   * @throws IllegalArgumentException if the inlet is not steam or the outlet pressure is not below the inlet pressure
   */
  private double calculateEnthalpyDrop(double outletPressure, String outletName) {
    double inletMPa = inletPressure / 10.0;
    double inletKelvin = inletTemperature + 273.15;
    double outletMPa = outletPressure / 10.0;
    if (!(outletMPa < inletMPa)) {
      throw new IllegalArgumentException(outletName + " pressure " + outletPressure
          + " bara must be below the inlet pressure " + inletPressure + " bara.");
    }
    if (!(outletMPa >= Iapws_if97.TRIPLE_POINT_PRESSURE && outletMPa < Iapws_if97.PC
        && inletMPa <= Iapws_if97.MAX_PRESSURE)) {
      throw new IllegalArgumentException("Steam tables do not cover an expansion from " + inletPressure + " to "
          + outletPressure + " bara. The outlet must be from " + Iapws_if97.TRIPLE_POINT_PRESSURE * 10.0 + " to "
          + Iapws_if97.PC * 10.0 + " bara, and the inlet not above " + Iapws_if97.MAX_PRESSURE * 10.0 + " bara.");
    }
    double lowestKelvin = Iapws_if97.branchTemperature(inletMPa);
    if (!(inletKelvin >= lowestKelvin - SATURATION_TOLERANCE && inletKelvin <= Iapws_if97.MAX_STEAM_TEMPERATURE)) {
      throw new IllegalArgumentException("Inlet temperature " + inletTemperature + " C at " + inletPressure
          + " bara is not steam in the range of the steam tables, " + (lowestKelvin - 273.15) + " to "
          + (Iapws_if97.MAX_STEAM_TEMPERATURE - 273.15) + " C. Give the temperature in Celsius.");
    }
    inletKelvin = Math.max(inletKelvin, lowestKelvin);
    double inletEntropy = Iapws_if97.s_pt(inletMPa, inletKelvin, false);
    return Iapws_if97.h_pt(inletMPa, inletKelvin, false) - Iapws_if97.h_ps(outletMPa, inletEntropy);
  }

  // Steam condition setters

  /**
   * Gets the turbine type.
   *
   * @return turbine type
   */
  public TurbineType getTurbineType() {
    return turbineType;
  }

  /**
   * Sets the turbine type.
   *
   * @param turbineType turbine type
   */
  public void setTurbineType(TurbineType turbineType) {
    this.turbineType = turbineType;
  }

  /**
   * Gets the inlet pressure.
   *
   * @return inlet pressure in bara
   */
  public double getInletPressure() {
    return inletPressure;
  }

  /**
   * Sets the inlet pressure.
   *
   * @param pressureBara inlet pressure in bara
   */
  public void setInletPressure(double pressureBara) {
    this.inletPressure = pressureBara;
  }

  /**
   * Gets the inlet temperature.
   *
   * @return inlet temperature in Celsius
   */
  public double getInletTemperature() {
    return inletTemperature;
  }

  /**
   * Sets the inlet temperature.
   *
   * @param temperatureCelsius inlet temperature in Celsius
   */
  public void setInletTemperature(double temperatureCelsius) {
    this.inletTemperature = temperatureCelsius;
  }

  /**
   * Gets the exhaust pressure.
   *
   * @return exhaust pressure in bara
   */
  public double getExhaustPressure() {
    return exhaustPressure;
  }

  /**
   * Sets the exhaust pressure.
   *
   * @param pressureBara exhaust pressure in bara
   */
  public void setExhaustPressure(double pressureBara) {
    this.exhaustPressure = pressureBara;
  }

  /**
   * Gets the extraction pressure.
   *
   * @return extraction pressure in bara
   */
  public double getExtractionPressure() {
    return extractionPressure;
  }

  /**
   * Sets the extraction pressure.
   *
   * @param pressureBara extraction pressure in bara
   */
  public void setExtractionPressure(double pressureBara) {
    this.extractionPressure = pressureBara;
  }

  /**
   * Gets the extraction flow rate.
   *
   * @return extraction flow in kg/s
   */
  public double getExtractionFlow() {
    return extractionFlow;
  }

  /**
   * Sets the extraction flow rate.
   *
   * @param flowKgPerSec extraction flow in kg/s
   */
  public void setExtractionFlow(double flowKgPerSec) {
    this.extractionFlow = flowKgPerSec;
  }

  /**
   * Sets the Willans line from supplier data. It replaces the line that is calculated from the steam conditions and the
   * design efficiency, so later changes of these do not change the steam consumption.
   *
   * @param noLoadRate no-load steam flow divided by rated power, in kg/kWh
   * @param incrementalRate incremental steam rate in kg/kWh
   * @throws IllegalArgumentException if the no-load rate is negative or the incremental rate is not above zero
   */
  public void setWillansLineParameters(double noLoadRate, double incrementalRate) {
    if (!(noLoadRate >= 0.0 && incrementalRate > 0.0 && Double.isFinite(noLoadRate + incrementalRate))) {
      throw new IllegalArgumentException("Willans line needs a no-load rate of zero or more and an incremental rate "
          + "above zero, but got " + noLoadRate + " and " + incrementalRate + " kg/kWh.");
    }
    this.noLoadSteamRate = noLoadRate;
    this.incrementalSteamRate = incrementalRate;
  }
}
