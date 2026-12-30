package neqsim.process.equipment.heatexchanger;

import java.util.Locale;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.util.steam.Iapws_if97;

/**
 * Heater for process streams using condensing steam as heating medium.
 *
 * <p>
 * The steam flow is the duty divided by the enthalpy that one kg of steam gives off, from the IAPWS-IF97 steam tables.
 * The steam always condenses: it leaves as saturated water at the steam pressure, or colder when an outlet temperature
 * is given.
 * </p>
 *
 * @author esol
 */
public class SteamHeater extends Heater {

  private static final Logger logger = LogManager.getLogger(SteamHeater.class);
  private static final long serialVersionUID = 1000L;

  /** Largest distance in K from the saturation temperature that is read as saturated (one-decimal input). */
  private static final double SATURATION_TOLERANCE = 0.05;

  private double steamInletTemperature = 453.15; // K
  /** Condensate temperature in K. NaN gives saturated water at the steam pressure. */
  private double steamOutletTemperature = Double.NaN;
  private double steamPressure = 1.0; // bara
  private double steamFlowRate = 0.0; // kg/s

  /**
   * Constructor for SteamHeater.
   *
   * @param name a {@link java.lang.String} object
   */
  public SteamHeater(String name) {
    super(name);
  }

  /**
   * Constructor for SteamHeater.
   *
   * @param name a {@link java.lang.String} object
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public SteamHeater(String name, StreamInterface inStream) {
    super(name, inStream);
    setWaterModel();
  }

  /**
   * Set inlet steam temperature.
   *
   * @param temperature the steam inlet temperature
   * @param unit the unit of temperature
   */
  public void setSteamInletTemperature(double temperature, String unit) {
    steamInletTemperature = new neqsim.util.unit.TemperatureUnit(temperature, unit).getValue("K");
  }

  /**
   * Set outlet condensate temperature. It can not be above the saturation temperature at the steam pressure. Without
   * this setting the condensate is saturated water.
   *
   * @param temperature the steam outlet temperature
   * @param unit the unit of temperature
   */
  public void setSteamOutletTemperature(double temperature, String unit) {
    steamOutletTemperature = new neqsim.util.unit.TemperatureUnit(temperature, unit).getValue("K");
  }

  /**
   * Set steam pressure.
   *
   * @param pressure the steam pressure
   * @param unit the unit of pressure
   */
  public void setSteamPressure(double pressure, String unit) {
    steamPressure = new neqsim.util.unit.PressureUnit(pressure, unit).getValue("bara");
  }

  /**
   * Get the steam flow rate.
   *
   * @param unit the unit of flow rate
   * @return the steam flow rate in the specified unit
   */
  public double getSteamFlowRate(String unit) {
    return new neqsim.util.unit.RateUnit(steamFlowRate, "kg/sec", 1.0, 1.0, 0.0).getValue(unit);
  }

  private void setWaterModel() {
    if (inStream != null) {
      inStream.getThermoSystem().setPhysicalPropertyModel(PhysicalPropertyModel.WATER);
    }
    if (outStream != null) {
      outStream.getThermoSystem().setPhysicalPropertyModel(PhysicalPropertyModel.WATER);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface stream) {
    super.setInletStream(stream);
    setWaterModel();
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    super.run(id);
    if (!isActive()) {
      steamFlowRate = 0.0; // nothing is heated, also when the user has given a duty
      return;
    }
    calculateSteamFlowRate();
  }

  /**
   * Calculates the steam flow from the duty and the enthalpy difference between steam and condensate.
   *
   * <p>
   * The enthalpy jumps by the heat of condensation at the saturation temperature. The water branch of the steam tables
   * is therefore chosen for the outlet and the steam branch for the inlet, and temperatures on the wrong side of
   * saturation are refused.
   * </p>
   *
   * @throws IllegalArgumentException if the steam conditions do not describe condensing steam
   */
  private void calculateSteamFlowRate() {
    steamFlowRate = Double.NaN; // no old value is left if the steam conditions are refused
    double pressureMPa = steamPressure / 10.0; // bara -> MPa
    if (!(pressureMPa >= Iapws_if97.TRIPLE_POINT_PRESSURE && pressureMPa < Iapws_if97.PC)) {
      throw new IllegalArgumentException("Steam pressure " + steamPressure + " bara in heater " + getName()
          + " must be from " + Iapws_if97.TRIPLE_POINT_PRESSURE * 10.0 + " to " + Iapws_if97.PC * 10.0
          + " bara, where steam can condense.");
    }
    double saturationTemperature = Iapws_if97.tsat_p(pressureMPa);
    if (!(steamInletTemperature >= saturationTemperature - SATURATION_TOLERANCE
        && steamInletTemperature <= Iapws_if97.MAX_STEAM_TEMPERATURE)) {
      throw new IllegalArgumentException(describeSteam("inlet", steamInletTemperature, saturationTemperature)
          + " The inlet must be steam, from saturation to " + (Iapws_if97.MAX_STEAM_TEMPERATURE - 273.15) + " C.");
    }
    double condensateTemperature = Double.isNaN(steamOutletTemperature) ? saturationTemperature
        : steamOutletTemperature;
    if (!(condensateTemperature >= 273.15 && condensateTemperature <= saturationTemperature + SATURATION_TOLERANCE)) {
      throw new IllegalArgumentException(describeSteam("outlet", condensateTemperature, saturationTemperature)
          + " The outlet must be water, so give a temperature from 0 C to saturation, or no outlet temperature to get "
          + "saturated condensate.");
    }
    double inletEnthalpy = Iapws_if97.h_pt(pressureMPa, Math.max(steamInletTemperature, saturationTemperature), false);
    double condensateEnthalpy = Iapws_if97.h_pt(pressureMPa, Math.min(condensateTemperature, saturationTemperature),
        true);
    logger.debug("Steam heater duty {} W, steam enthalpy {} kJ/kg, condensate enthalpy {} kJ/kg", getEnergyInput(),
        inletEnthalpy, condensateEnthalpy);
    steamFlowRate = getEnergyInput() / ((inletEnthalpy - condensateEnthalpy) * 1000.0);
  }

  /**
   * Describes a refused steam temperature for an error message.
   *
   * @param side inlet or outlet
   * @param temperature refused temperature in K
   * @param saturationTemperature saturation temperature in K
   * @return text with the temperatures in Celsius
   */
  private String describeSteam(String side, double temperature, double saturationTemperature) {
    return String.format(Locale.ROOT,
        "Steam %s temperature %.2f C in heater %s does not fit %.3f bara, where steam condenses at %.2f C.", side,
        temperature - 273.15, getName(), steamPressure, saturationTemperature - 273.15);
  }
}
