package neqsim.process.equipment.powergeneration;

import neqsim.process.mechanicaldesign.powergeneration.ElectricalSupplyMechanicalDesign;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.ProcessEquipmentBaseClass;

/**
 * Simple solar panel model converting solar irradiance to electrical power.
 *
 * @author esol
 */
public class SolarPanel extends ProcessEquipmentBaseClass {
  /** Persistent mechanical design basis for this unit. */
  private ElectricalSupplyMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public ElectricalSupplyMechanicalDesign getMechanicalDesign() {
    if (mechanicalDesign == null || mechanicalDesign.getProcessEquipment() != this) {
      mechanicalDesign = new ElectricalSupplyMechanicalDesign(this);
    }
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  private static final long serialVersionUID = 1000;
  static Logger logger = LogManager.getLogger(SolarPanel.class);

  private double irradiance; // W/m^2
  private double panelArea; // m^2
  private double efficiency = 0.2; // Fraction
  private double power = 0.0; // W

  /**
   * Default constructor.
   */
  public SolarPanel() {
    this("SolarPanel");
  }

  /**
   * Create a solar panel with a given name.
   *
   * @param name name of equipment
   */
  public SolarPanel(String name) {
    super(name);
    registerEnergyPort("electricalPower", EnergyType.ELECTRICAL, EnergyPortDirection.OUTPUT, EnergyPortMode.CALCULATED);
  }

  /**
   * Create a solar panel with initial parameters.
   *
   * @param name name of equipment
   * @param irradiance solar irradiance [W/m^2]
   * @param panelArea panel area [m^2]
   * @param efficiency electrical efficiency (0-1)
   */
  public SolarPanel(String name, double irradiance, double panelArea, double efficiency) {
    this(name);
    this.irradiance = irradiance;
    this.panelArea = panelArea;
    this.efficiency = efficiency;
  }

  /**
   * Set incoming solar irradiance.
   *
   * @param irradiance solar irradiance [W/m^2]
   */
  public void setIrradiance(double irradiance) {
    this.irradiance = irradiance;
  }

  /**
   * Set panel area.
   *
   * @param panelArea panel area [m^2]
   */
  public void setPanelArea(double panelArea) {
    this.panelArea = panelArea;
  }

  /**
   * Set electrical efficiency of the panel.
   *
   * @param efficiency efficiency (0-1)
   */
  public void setEfficiency(double efficiency) {
    this.efficiency = efficiency;
  }

  /**
   * Get produced electrical power.
   *
   * @return power [W]
   */
  public double getPower() {
    return power;
  }

  /**
   * Returns the active panel area.
   *
   * @return active panel area in square metres
   */
  public double getPanelArea() {
    return panelArea;
  }

  /**
   * Returns the incident irradiance.
   *
   * @return incident irradiance in W/m2
   */
  public double getIrradiance() {
    return irradiance;
  }

  /**
   * Returns the electrical conversion efficiency.
   *
   * @return electrical conversion efficiency in fractional units
   */
  public double getEfficiency() {
    return efficiency;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    power = irradiance * panelArea * efficiency;
    getEnergyPort("electricalPower").setDuty(-power);
    setEnergyStream(true);
    setCalculationIdentifier(id);
  }
}
