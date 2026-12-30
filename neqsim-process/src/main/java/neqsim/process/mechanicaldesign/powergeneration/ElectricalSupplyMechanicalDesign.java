package neqsim.process.mechanicaldesign.powergeneration;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.battery.BatteryStorage;
import neqsim.process.equipment.electrolyzer.CO2Electrolyzer;
import neqsim.process.equipment.powergeneration.FuelCell;
import neqsim.process.equipment.powergeneration.SolarPanel;
import neqsim.process.equipment.powergeneration.WindFarm;
import neqsim.process.equipment.powergeneration.WindTurbine;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.MechanicalDesignResponse;

/**
 * Preliminary functional dimensions of electrical supply, storage and electrochemical equipment at a design point. The
 * model supplies operating conditions; callers can specify a design power instead of using the current duty. Active
 * area is the installed collector, swept rotor or summed electrode area, not a plot or foundation area.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class ElectricalSupplyMechanicalDesign extends EquipmentBoundMechanicalDesign {
  private static final long serialVersionUID = 1000L;
  private double requestedPowerKW;
  private double dischargeHours;
  private double usableFraction;
  private double electrodeCurrentDensity;
  private double fuelCellVoltage;
  private double activeAreaM2 = Double.NaN;
  private double storedEnergyWh = Double.NaN;
  private double rotorDiameterM = Double.NaN;
  private int turbineCount;

  /**
   * Binds the design to a renewable generator, battery or electrochemical device.
   *
   * @param equipment equipment whose design conditions are evaluated
   */
  public ElectricalSupplyMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
  }

  /** {@inheritDoc} */
  @Override
  public void setMaxDesignPower(double powerKW) {
    if (!Double.isFinite(powerKW) || powerKW < 0.0) {
      throw new IllegalArgumentException("Design power must be finite and non-negative in kW");
    }
    requestedPowerKW = powerKW;
    super.setMaxDesignPower(powerKW);
  }

  /**
   * Defines the battery's delivered-power service and usable fraction of nameplate stored energy.
   *
   * @param hours discharge duration in hours
   * @param usableEnergyFraction operating state-of-charge window as a fraction of nameplate energy
   */
  public void setDischargeService(double hours, double usableEnergyFraction) {
    positive(hours, "Discharge duration in hours");
    positive(usableEnergyFraction, "Usable energy fraction");
    if (usableEnergyFraction > 1.0) {
      throw new IllegalArgumentException("Usable energy fraction must be at most one");
    }
    dischargeHours = hours;
    usableFraction = usableEnergyFraction;
  }

  /**
   * Supplies a manufacturer's loaded design current density for a fuel cell or CO2 electrolyzer.
   *
   * @param ampsPerSquareMetre design current divided by active electrode area in A/m2
   */
  public void setElectrodeCurrentDensity(double ampsPerSquareMetre) {
    electrodeCurrentDensity = positive(ampsPerSquareMetre, "Electrode current density in A/m2");
  }

  /**
   * Supplies the manufacturer's loaded per-cell voltage for a fuel cell at the specified current density.
   *
   * @param volts loaded DC voltage per cell in V
   */
  public void setFuelCellVoltage(double volts) {
    fuelCellVoltage = positive(volts, "Loaded fuel-cell voltage in V");
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    activeAreaM2 = Double.NaN;
    rotorDiameterM = Double.NaN;
    storedEnergyWh = Double.NaN;
    turbineCount = 0;
    super.setMaxDesignPower(0.0);
    ProcessEquipmentInterface unit = getProcessEquipment();
    double target;
    if (unit instanceof SolarPanel) {
      SolarPanel panel = (SolarPanel) unit;
      double efficiency = positive(panel.getEfficiency(), "Solar conversion efficiency");
      if (efficiency > 1.0) {
        throw new IllegalArgumentException("Solar conversion efficiency exceeds one");
      }
      double intensity = positive(panel.getIrradiance(), "Design irradiance in W/m2") * efficiency;
      target = designWatts(intensity * panel.getPanelArea());
      activeAreaM2 = positive(target / intensity, "Required panel active area");
    } else if (unit instanceof WindTurbine) {
      WindTurbine turbine = (WindTurbine) unit;
      double cp = positive(turbine.getPowerCoefficient(), "Power coefficient");
      if (cp > 16.0 / 27.0) {
        throw new IllegalArgumentException("Power coefficient exceeds the ideal actuator-disk limit 16/27");
      }
      double intensity = 0.5 * positive(turbine.getAirDensity(), "Air density in kg/m3")
          * Math.pow(positive(turbine.getWindSpeed(), "Design wind speed in m/s"), 3.0) * cp;
      target = designWatts(intensity * turbine.getRotorArea());
      activeAreaM2 = positive(target / intensity, "Required rotor swept area");
      rotorDiameterM = Math.sqrt(4.0 * activeAreaM2 / Math.PI);
    } else if (unit instanceof WindFarm) {
      WindFarm farm = (WindFarm) unit;
      double turbineW = positive(farm.getRatedPowerPerTurbine(), "Turbine rated power in W");
      double count = Math.ceil(designWatts(farm.getTotalRatedPower()) / turbineW);
      if (count > Integer.MAX_VALUE) {
        throw new IllegalArgumentException("Turbine count exceeds the supported range");
      }
      turbineCount = (int) count;
      target = turbineCount * turbineW;
    } else if (unit instanceof BatteryStorage) {
      BatteryStorage battery = (BatteryStorage) unit;
      target = designWatts(battery.getMaximumDischargePower());
      if (Double.isFinite(battery.getMaximumDischargePower()) && target > battery.getMaximumDischargePower()) {
        throw new IllegalArgumentException(
            "Required delivered power exceeds the configured battery discharge-power limit");
      }
      storedEnergyWh = positive(
          target * positive(dischargeHours, "Discharge service duration")
              / (positive(usableFraction, "Usable energy fraction") * battery.getDischargeEfficiency()),
          "Required installed battery energy in Wh");
    } else if (unit instanceof FuelCell || unit instanceof CO2Electrolyzer) {
      double voltage = unit instanceof FuelCell ? fuelCellVoltage : ((CO2Electrolyzer) unit).getCellVoltage();
      double operatingPower = unit instanceof FuelCell ? ((FuelCell) unit).getPower()
          : ((CO2Electrolyzer) unit).getEnergyPort("electricalPower").getDuty();
      target = designWatts(operatingPower);
      activeAreaM2 = positive(
          target / (positive(voltage, "Loaded cell voltage in V")
              * positive(electrodeCurrentDensity, "Electrode design current density in A/m2")),
          "Required electrode area");
    } else {
      throw new IllegalArgumentException("No electrical supply design method for " + unit.getClass().getName());
    }
    super.setMaxDesignPower(positive(target, "Installed design power") / 1000.0);
  }

  /** {@inheritDoc} */
  @Override
  public MechanicalDesignResponse getResponse() {
    MechanicalDesignResponse response = super.getResponse();
    response.addSpecificParameter("designPower_kW", getPower());
    response.addSpecificParameter("packageBasis", "Vendor envelope, structural mass and purchased price required");
    if (Double.isFinite(activeAreaM2)) {
      response.addSpecificParameter("activeArea_m2", activeAreaM2);
    }
    if (Double.isFinite(rotorDiameterM)) {
      response.addSpecificParameter("rotorDiameter_m", rotorDiameterM);
    }
    if (Double.isFinite(storedEnergyWh)) {
      response.addSpecificParameter("nameplateStoredEnergy_Wh", storedEnergyWh);
    }
    if (turbineCount > 0) {
      response.addSpecificParameter("turbineCount", turbineCount);
    }
    return response;
  }

  /**
   * Applies calculated panel area, turbine geometry, turbine count or battery energy capacity to the model. For
   * electrochemical units, electrode area is a design result only. Recalculates from the latest basis first.
   */
  @Override
  public void setDesign() {
    calcDesign();
    ProcessEquipmentInterface unit = getProcessEquipment();
    if (unit instanceof SolarPanel) {
      ((SolarPanel) unit).setPanelArea(activeAreaM2);
    } else if (unit instanceof WindTurbine) {
      ((WindTurbine) unit).setRotorArea(activeAreaM2);
    } else if (unit instanceof WindFarm) {
      ((WindFarm) unit).setNumberOfTurbines(turbineCount);
    } else if (unit instanceof BatteryStorage) {
      ((BatteryStorage) unit).setCapacity(storedEnergyWh);
    }
  }

  /**
   * Resolves the specified design duty or the current operating duty.
   *
   * @param operatingWatts current calculated duty or installed rating in W
   * @return finite positive design duty in W
   */
  private double designWatts(double operatingWatts) {
    return positive(requestedPowerKW > 0.0 ? 1000.0 * requestedPowerKW : operatingWatts,
        "Design power (setMaxDesignPower in kW, or provide a positive operating duty)");
  }

  /**
   * Validates a strictly positive finite physical input.
   *
   * @param value physical value
   * @param name reported quantity
   * @return valid physical value
   */
  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }

  /**
   * Returns the active panel, rotor or electrode area.
   *
   * @return active area in m2, NaN when inapplicable or unavailable
   */
  public double getActiveAreaM2() {
    return activeAreaM2;
  }

  /**
   * Returns the wind turbine's rotor diameter.
   *
   * @return swept diameter in metres, NaN when inapplicable or unavailable
   */
  public double getRotorDiameterM() {
    return rotorDiameterM;
  }

  /**
   * Returns the installed battery energy capacity.
   *
   * @return battery nameplate energy in Wh, NaN when inapplicable or unavailable
   */
  public double getStoredEnergyWh() {
    return storedEnergyWh;
  }

  /**
   * Returns the number of turbines in the wind farm.
   *
   * @return integer number of turbines, zero when inapplicable or unavailable
   */
  public int getTurbineCount() {
    return turbineCount;
  }
}
