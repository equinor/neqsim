package neqsim.process.equipment.compressor.driver;

/**
 * Gas turbine driver model with ambient derating.
 *
 * <p>
 * Models gas turbine performance including:
 * </p>
 * <ul>
 * <li>Ambient temperature derating (typically ~0.7% per °C above ISO)</li>
 * <li>Altitude derating (due to reduced air density)</li>
 * <li>Part-load efficiency characteristics</li>
 * <li>Fuel gas consumption</li>
 * </ul>
 *
 * <p>
 * <strong>Temperature Derating</strong>
 * </p>
 * <p>
 * Gas turbines experience reduced power output at higher ambient temperatures due to reduced air density and compressor
 * work increase. The typical derating is approximately 0.7% per °C above the ISO reference temperature of 15°C.
 * </p>
 *
 * <p>
 * <strong>Altitude Derating</strong>
 * </p>
 * <p>
 * At higher altitudes, reduced air density decreases mass flow through the turbine, reducing power output. Typical
 * derating is about 3.5% per 305m (1000 ft) of elevation.
 * </p>
 *
 * <p>
 * <strong>Part Load</strong>
 * </p>
 * <p>
 * The fuel of a gas turbine is close to a straight line in load: about 20% of the full load fuel when idling, and the
 * rest follows the load. The efficiency is therefore the design efficiency divided by (0.8 + 0.2 / load). The heat rate
 * is 1.07, 1.20 and 1.47 times the full load value at 75, 50 and 30% load. Use {@link #setEfficiencyCurve} for a vendor
 * curve. For fuel and CO2 studies with ambient temperature, use
 * {@code neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit}.
 * </p>
 *
 * <p>
 * <strong>Example Usage</strong>
 * </p>
 *
 * <pre>
 * GasTurbineDriver driver = new GasTurbineDriver(10000, 7500, 0.35);
 * driver.setAmbientTemperature(35.0); // 35°C ambient
 * driver.setAltitude(500); // 500m elevation
 *
 * double availablePower = driver.getAvailablePower(7500); // ~8200 kW after derating
 * double fuelRate = driver.getFuelConsumption(8000, 7500); // kg/hr
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class GasTurbineDriver extends DriverCurveBase {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;

  /** ISO reference temperature in Celsius. */
  private static final double ISO_REFERENCE_TEMP = 15.0;

  /** Sea level reference altitude in meters. */
  private static final double SEA_LEVEL_ALTITUDE = 0.0;

  /** Temperature derating factor (fraction per °C above ISO). */
  private double temperatureDeratingFactor = 0.007; // 0.7% per °C

  /** Altitude derating factor (fraction per 305m / 1000ft). */
  private double altitudeDeratingFactor = 0.035; // 3.5% per 305m

  /** Heat rate at rated conditions in kJ/kWh. */
  private double ratedHeatRate = 10000.0; // Typical aeroderivative

  /** Fuel gas lower heating value in kJ/kg. */
  private double fuelLHV = 50000.0; // Typical natural gas

  /** Speed turndown capability (minimum speed as fraction of rated). */
  private double speedTurndown = 0.7;

  /** Fuel at no load, as a fraction of the fuel at full load. */
  private static final double IDLE_FUEL_FRACTION = 0.2;

  /** Highest load the model accepts, as a fraction of the available power. */
  private static final double MAX_LOAD_FRACTION = 1.2;

  /** Coefficients of a part-load curve from the user, a + b*x + c*x^2. Null when the straight fuel line is used. */
  private double[] efficiencyCoeffs = null;

  /**
   * Default constructor.
   */
  public GasTurbineDriver() {
    setDriverType();
  }

  /**
   * Constructor with rated power and efficiency.
   *
   * @param ratedPowerKW rated power in kW at ISO conditions
   * @param designEfficiency design efficiency at rated conditions (0-1)
   */
  public GasTurbineDriver(double ratedPowerKW, double designEfficiency) {
    super(ratedPowerKW, 7500.0, designEfficiency); // Typical GT speed
    setDriverType();
    this.minSpeed = ratedSpeed * speedTurndown;
  }

  /**
   * Constructor with full parameters.
   *
   * @param ratedPowerKW rated power in kW at ISO conditions
   * @param ratedSpeedRPM rated speed in RPM
   * @param designEfficiency design efficiency at rated conditions (0-1)
   */
  public GasTurbineDriver(double ratedPowerKW, double ratedSpeedRPM, double designEfficiency) {
    super(ratedPowerKW, ratedSpeedRPM, designEfficiency);
    setDriverType();
    this.minSpeed = ratedSpeed * speedTurndown;
  }

  private void setDriverType() {
  }

  /** {@inheritDoc} */
  @Override
  public String getDriverType() {
    return "GasTurbine";
  }

  /** {@inheritDoc} */
  @Override
  public double getAvailablePower(double speed) {
    if (speed < minSpeed || speed > maxSpeed) {
      return 0.0;
    }

    // Apply ambient derating
    double deratedPower = ratedPower * getAmbientDeratingFactor();

    // Gas turbines have roughly constant power over speed range
    // with some variation near minimum speed
    double speedRatio = speed / ratedSpeed;
    double speedFactor = 1.0;
    if (speedRatio < 0.9) {
      // Slight power reduction at lower speeds
      speedFactor = 0.9 + 0.1 * (speedRatio - speedTurndown) / (0.9 - speedTurndown);
    }

    return deratedPower * speedFactor;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Gives zero for a machine that does not run: speed outside the range, no load, or load above 120% of the available
   * power.
   * </p>
   */
  @Override
  public double getEfficiency(double speed, double loadFraction) {
    if (speed < minSpeed || speed > maxSpeed) {
      return 0.0;
    }
    if (loadFraction <= 0 || loadFraction > MAX_LOAD_FRACTION) {
      return 0.0;
    }
    return designEfficiency * Math.min(1.0, partLoadFactor(loadFraction));
  }

  /**
   * Calculates the efficiency relative to full load.
   *
   * @param load load as fraction of available power, above zero
   * @return efficiency divided by the design efficiency
   */
  private double partLoadFactor(double load) {
    if (efficiencyCoeffs != null) {
      return efficiencyCoeffs[0] + efficiencyCoeffs[1] * load + efficiencyCoeffs[2] * load * load;
    }
    // Relative fuel is idle + (1 - idle) * load. Relative efficiency is load divided by relative fuel.
    return load / (IDLE_FUEL_FRACTION + (1.0 - IDLE_FUEL_FRACTION) * load);
  }

  /** {@inheritDoc} */
  @Override
  public double getAmbientDeratingFactor() {
    // Temperature derating
    double tempDerate = 1.0;
    if (ambientTemperature > ISO_REFERENCE_TEMP) {
      tempDerate = 1.0 - temperatureDeratingFactor * (ambientTemperature - ISO_REFERENCE_TEMP);
    } else if (ambientTemperature < ISO_REFERENCE_TEMP) {
      // Cold temperature can increase power (limited)
      double bonus = temperatureDeratingFactor * (ISO_REFERENCE_TEMP - ambientTemperature) * 0.5;
      tempDerate = Math.min(1.1, 1.0 + bonus);
    }

    // Altitude derating
    double altDerate = 1.0;
    if (altitude > SEA_LEVEL_ALTITUDE) {
      altDerate = 1.0 - altitudeDeratingFactor * (altitude / 305.0);
    }

    return Math.max(0.1, tempDerate * altDerate);
  }

  /**
   * Gets the fuel gas consumption.
   *
   * @param powerOutput power output in kW
   * @param speed operating speed in RPM
   * @return fuel in kg/hr, zero when the power or the speed is zero
   * @throws IllegalArgumentException if the turbine can not give the power at this speed, which is above 120% of the
   * available power or outside the speed range
   * @throws IllegalStateException if the part-load curve gives no efficiency at this load
   */
  @Override
  public double getFuelConsumption(double powerOutput, double speed) {
    if (powerOutput <= 0.0 || speed == 0.0) {
      return 0.0;
    }

    // Zero fuel would look like a stopped machine, so a point the turbine can not reach is an error.
    double availablePower = getAvailablePower(speed);
    double loadFraction = powerOutput / availablePower;
    if (!(loadFraction <= MAX_LOAD_FRACTION)) {
      throw new IllegalArgumentException("Gas turbine can not give " + powerOutput + " kW at " + speed
          + " RPM. Available power is " + availablePower + " kW, the load limit is " + MAX_LOAD_FRACTION
          + " times that, and the speed range is " + minSpeed + " to " + maxSpeed + " RPM.");
    }
    double efficiency = getEfficiency(speed, loadFraction);
    if (!(efficiency > 0.0)) {
      throw new IllegalStateException("Gas turbine efficiency is " + efficiency + " at load " + loadFraction
          + ". Check the design efficiency and the coefficients in setEfficiencyCurve.");
    }

    // Power input = Power output / efficiency
    double powerInput = powerOutput / efficiency;

    // Fuel consumption (kg/hr) = Power input (kW) * 3600 (s/hr) / LHV (kJ/kg)
    return powerInput * 3600.0 / fuelLHV;
  }

  /**
   * Gets the heat rate at the specified operating point.
   *
   * @param speed operating speed in RPM
   * @param loadFraction load as fraction of available power
   * @return heat rate in kJ/kWh
   */
  public double getHeatRate(double speed, double loadFraction) {
    double efficiency = getEfficiency(speed, loadFraction);
    if (efficiency <= 0) {
      return Double.MAX_VALUE;
    }
    return 3600.0 / efficiency; // kJ/kWh
  }

  /**
   * Gets the exhaust gas temperature.
   *
   * <p>
   * Exhaust temperature typically increases at part load due to reduced turbine work extraction.
   * </p>
   *
   * @param loadFraction load as fraction of available power
   * @return exhaust temperature in Celsius
   */
  public double getExhaustTemperature(double loadFraction) {
    // Base exhaust temp (typical for aeroderivative GT)
    double baseExhaustTemp = 500.0;

    // Exhaust temp rises at part load
    double loadFactor = 1.0 + 0.15 * (1.0 - loadFraction);

    return baseExhaustTemp * loadFactor;
  }

  /**
   * Gets the exhaust mass flow rate.
   *
   * @param speed operating speed in RPM
   * @return exhaust mass flow in kg/s
   */
  public double getExhaustMassFlow(double speed) {
    // Approximate: mass flow proportional to power
    double baseMassFlow = ratedPower / 500.0; // Rough estimate: 500 kW per kg/s
    double speedRatio = speed / ratedSpeed;
    return baseMassFlow * speedRatio * getAmbientDeratingFactor();
  }

  // Getters and setters for configuration

  /**
   * Gets the temperature derating factor.
   *
   * @return temperature derating factor (fraction per °C)
   */
  public double getTemperatureDeratingFactor() {
    return temperatureDeratingFactor;
  }

  /**
   * Sets the temperature derating factor.
   *
   * @param factor derating factor (fraction per °C above ISO)
   */
  public void setTemperatureDeratingFactor(double factor) {
    this.temperatureDeratingFactor = factor;
  }

  /**
   * Gets the altitude derating factor.
   *
   * @return altitude derating factor (fraction per 305m)
   */
  public double getAltitudeDeratingFactor() {
    return altitudeDeratingFactor;
  }

  /**
   * Sets the altitude derating factor.
   *
   * @param factor derating factor (fraction per 305m)
   */
  public void setAltitudeDeratingFactor(double factor) {
    this.altitudeDeratingFactor = factor;
  }

  /**
   * Gets the fuel lower heating value.
   *
   * @return LHV in kJ/kg
   */
  public double getFuelLHV() {
    return fuelLHV;
  }

  /**
   * Sets the fuel lower heating value.
   *
   * @param lhv LHV in kJ/kg
   */
  public void setFuelLHV(double lhv) {
    this.fuelLHV = lhv;
  }

  /**
   * Gets the speed turndown capability.
   *
   * @return minimum speed as fraction of rated speed
   */
  public double getSpeedTurndown() {
    return speedTurndown;
  }

  /**
   * Sets the speed turndown capability.
   *
   * @param turndown minimum speed as fraction of rated speed
   */
  public void setSpeedTurndown(double turndown) {
    this.speedTurndown = turndown;
    this.minSpeed = ratedSpeed * turndown;
  }

  /**
   * Sets the coefficients of a part-load efficiency curve. It replaces the straight fuel line.
   *
   * <p>
   * The efficiency at part load is calculated as: design_eff * (a + b*load + c*load^2) where load is the load fraction
   * (0-1). Efficiency above the design efficiency is not used.
   * </p>
   *
   * @param a constant term
   * @param b linear term
   * @param c quadratic term
   */
  public void setEfficiencyCurve(double a, double b, double c) {
    this.efficiencyCoeffs = new double[] {a, b, c};
  }
}
