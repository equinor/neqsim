/*
 * ProcessModuleBaseClass.java
 *
 * Created on 1. november 2006, 22:07
 */

package neqsim.process.processmodel;

import java.util.UUID;
import neqsim.process.SimulationBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.util.report.Report;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Abstract ProcessModuleBaseClass class.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public abstract class ProcessModuleBaseClass extends SimulationBaseClass implements ModuleInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  protected String preferedThermodynamicModel = "";
  protected boolean isInitializedModule = false;
  protected boolean isInitializedStreams = false;

  private boolean isCalcDesign = false;
  private neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();

  /**
   * Constructor for ProcessModuleBaseClass.
   *
   * @param name a {@link java.lang.String} object
   */
  public ProcessModuleBaseClass(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public String getPreferedThermodynamicModel() {
    return preferedThermodynamicModel;
  }

  /** {@inheritDoc} */
  @Override
  public void setPreferedThermodynamicModel(String preferedThermodynamicModel) {
    this.preferedThermodynamicModel = preferedThermodynamicModel;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    getOperations().displayResult();
  }

  /** {@inheritDoc} */
  @Override
  public void setRegulatorOutSignal(double signal) {
  }

  /** {@inheritDoc} */
  @Override
  public void setController(ControllerDeviceInterface controller) {
  }

  /** {@inheritDoc} */
  @Override
  public ControllerDeviceInterface getController() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public MechanicalDesign getMechanicalDesign() {
    return null;
  }

  /**
   * calcDesign.
   */
  public abstract void calcDesign();

  /**
   * setDesign.
   */
  public abstract void setDesign();

  /** {@inheritDoc} */
  @Override
  public String[][] reportResults() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCalcDesign() {
    return isCalcDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void setIsCalcDesign(boolean isCalcDesign) {
    this.isCalcDesign = isCalcDesign;
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.processmodel.ProcessSystem getOperations() {
    return operations;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    getOperations().runTransient(dt, id);
  }

  // TODO: Check if all the equipment is solved correctly
  /** {@inheritDoc} */
  @Override
  public boolean solved() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String getSpecification() {
    return null;
  }

  /**
   * Sets a module setting in its default unit. A module with settings overrides this method.
   *
   * @param specificationName name of the setting
   * @param value value in the default unit of the setting
   * @throws IllegalArgumentException if the module has no settings, because the value would have no effect
   */
  public void setSpecification(String specificationName, double value) {
    throw new IllegalArgumentException(
        getClass().getSimpleName() + " '" + getName() + "' has no setting '" + specificationName + "'");
  }

  /** {@inheritDoc} */
  @Override
  public void setSpecification(String specification) {
  }

  /** {@inheritDoc} */
  @Override
  public Object getUnit(String name) {
    return operations.getUnit("name");
  }

  /** {@inheritDoc} */
  @Override
  public void setProperty(String propertyName, double value) {
    setSpecification(propertyName, value);
  }

  /**
   * Sets a module setting with a unit. A module that converts units overrides this method.
   *
   * @param propertyName name of the setting
   * @param value value of the setting
   * @param unit unit of the value, or null or empty for the default unit of the setting
   * @throws IllegalArgumentException if a unit is given and the module cannot convert it
   */
  public void setProperty(String propertyName, double value, String unit) {
    if (unit != null && !unit.isEmpty()) {
      throw new IllegalArgumentException(getClass().getSimpleName() + " '" + getName() + "' cannot convert the unit '"
          + unit + "' of '" + propertyName + "'. Use setProperty(name, value) with the default unit");
    }
    setSpecification(propertyName, value);
  }

  /** {@inheritDoc} */
  @Override
  public double getPressure() {
    return 1.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getPressure(String unit) {
    return 1.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pressure) {
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    return getOperations().getEntropyProduction(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    return getOperations().getExergyChange(unit, surroundingTemperature);
  }

  /**
   * Exergy destruction rate aggregated over all unit operations contained in this module.
   *
   * @param unit energy / power unit of the returned value
   * @param surroundingTemperature dead-state temperature in K
   * @return total exergy destruction in the requested unit
   */
  @Override
  public double getExergyDestruction(String unit, double surroundingTemperature) {
    return getOperations().getExergyDestruction(unit, surroundingTemperature);
  }

  /** {@inheritDoc} */
  @Override
  public void runConditionAnalysis(ProcessEquipmentInterface refExchanger) {
  }

  /** {@inheritDoc} */
  @Override
  public String getConditionAnalysisMessage() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance() {
    return getMassBalance("kg/sec");
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String getReport_json() {
    return new Report(this).generateJsonReport();
  }

  /** {@inheritDoc} */
  @Override
  public void run_step(UUID id) {
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature() {
    return getFluid().getTemperature();
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature(String unit) {
    return getFluid().getTemperature(unit);
  }

  /** {@inheritDoc} */
  @Override
  public void setTemperature(double temperature) {
    getFluid().setTemperature(temperature);
  }

  /**
   * Disables all capacity constraints on all equipment in this module.
   *
   * <p>
   * Use this for what-if scenarios where you want to ignore capacity limits. Delegates to the internal
   * {@link ProcessSystem#disableAllConstraints()}.
   * </p>
   *
   * @return the total number of constraints that were disabled
   */
  public int disableAllConstraints() {
    return getOperations().disableAllConstraints();
  }

  /**
   * Enables all capacity constraints on all equipment in this module.
   *
   * <p>
   * Re-enables all constraints that were previously disabled. Delegates to the internal
   * {@link ProcessSystem#enableAllConstraints()}.
   * </p>
   *
   * @return the total number of constraints that were enabled
   */
  public int enableAllConstraints() {
    return getOperations().enableAllConstraints();
  }
}
