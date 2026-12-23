package neqsim.process.equipment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.ProcessElementInterface;
import neqsim.process.SimulationInterface;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.electricaldesign.ElectricalDesign;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.iec81346.ReferenceDesignation;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.instrumentdesign.InstrumentDesign;
import neqsim.process.mechanicaldesign.DesignConditions;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;

/**
 * ProcessEquipmentInterface interface.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public interface ProcessEquipmentInterface extends ProcessElementInterface, SimulationInterface {
  /** Preserves the 3.30.0 serialization descriptor for this interface's class token. */
  long serialVersionUID = 4153993411762897944L;

  /**
   * reportResults.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] reportResults();

  /**
   * Returns the largest transient time step, in seconds, that this unit can integrate stably with its explicit scheme
   * in the current state. {@link neqsim.process.processmodel.ProcessSystem#runTransient(double, java.util.UUID)} splits
   * a requested step into equal sub-steps no longer than the smallest value reported by its units when automatic
   * transient sub-stepping is enabled. The default is positive infinity (no limit).
   *
   * @return largest stable transient step in seconds, or {@link Double#POSITIVE_INFINITY} when unconstrained
   */
  default double getMaxStableTransientTimeStep() {
    return Double.POSITIVE_INFINITY;
  }

  /**
   * Initialize a <code>initMechanicalDesign</code> for the equipment.
   */
  default void initMechanicalDesign() {
  }

  /**
   * Get a <code>mechanicalDesign</code> for the equipment.
   *
   * @return a {@link neqsim.process.mechanicaldesign.MechanicalDesign} object
   */
  public MechanicalDesign getMechanicalDesign();

  /**
   * Get the declared nameplate design conditions (design pressure, design temperatures, relief set pressure,
   * construction material, fail-safe action) for the equipment, or null if none have been declared.
   *
   * <p>
   * Unlike {@link #getMechanicalDesign()}, this holder carries declared engineering-data-sheet values that are
   * available without running a sizing calculation. The default implementation returns null; equipment backed by
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass} stores and returns a persistent holder.
   * </p>
   *
   * @return the design conditions, or null if not available
   */
  default neqsim.process.mechanicaldesign.DesignConditions getDesignConditions() {
    return null;
  }

  /**
   * Checks whether any nameplate design condition has been declared. Unlike {@link #getDesignConditions()}, this check
   * never creates the holder, so it can be used where reading must leave the equipment state unchanged.
   *
   * @return {@code true} when at least one design condition is set
   */
  default boolean hasDesignConditions() {
    DesignConditions conditions = getDesignConditions();
    return conditions != null && !conditions.isEmpty();
  }

  /**
   * Set the declared nameplate design conditions for the equipment. The default implementation is a no-op; equipment
   * backed by {@link neqsim.process.equipment.ProcessEquipmentBaseClass} stores the holder.
   *
   * @param designConditions the design conditions to store; may be null to clear
   */
  default void setDesignConditions(DesignConditions designConditions) {
  }

  /**
   * Initialize an <code>electricalDesign</code> for the equipment.
   */
  default void initElectricalDesign() {
  }

  /**
   * Get an <code>electricalDesign</code> for the equipment.
   *
   * @return a {@link neqsim.process.electricaldesign.ElectricalDesign} object
   */
  default ElectricalDesign getElectricalDesign() {
    return new ElectricalDesign(this);
  }

  /**
   * Initialize an <code>instrumentDesign</code> for the equipment.
   */
  default void initInstrumentDesign() {
  }

  /**
   * Get an <code>instrumentDesign</code> for the equipment.
   *
   * @return a {@link neqsim.process.instrumentdesign.InstrumentDesign} object
   */
  default InstrumentDesign getInstrumentDesign() {
    return new InstrumentDesign(this);
  }

  /**
   * Check if process equipment needs recalculating.
   *
   * @return true or false
   */
  public default boolean needRecalculation() {
    return true;
  }

  /**
   * getSpecification.
   *
   * @return a {@link java.lang.String} object
   */
  public String getSpecification();

  /**
   * setSpecification.
   *
   * @param specification a {@link java.lang.String} object
   */
  public void setSpecification(String specification);

  /**
   * displayResult.
   */
  public void displayResult();

  /**
   * setRegulatorOutSignal.
   *
   * @param signal a double
   */
  public void setRegulatorOutSignal(double signal);

  /**
   * setController.
   *
   * @param controller a {@link neqsim.process.controllerdevice.ControllerDeviceInterface} object
   */
  public void setController(ControllerDeviceInterface controller);

  /**
   * getController.
   *
   * @return a {@link neqsim.process.controllerdevice.ControllerDeviceInterface} object
   */
  public ControllerDeviceInterface getController();

  /**
   * Adds a controller to this equipment with the given tag name.
   *
   * @param tag a unique tag identifying the controller (e.g. "PC-101", "LC-101")
   * @param controller a {@link neqsim.process.controllerdevice.ControllerDeviceInterface} object
   */
  public default void addController(String tag, ControllerDeviceInterface controller) {
    setController(controller);
  }

  /**
   * Gets a controller by tag name.
   *
   * @param tag the controller tag name
   * @return the controller, or null if not found
   */
  public default ControllerDeviceInterface getController(String tag) {
    return getController();
  }

  /**
   * Gets all controllers attached to this equipment.
   *
   * @return unmodifiable collection of controllers
   */
  public default Collection<ControllerDeviceInterface> getControllers() {
    ControllerDeviceInterface ctrl = getController();
    if (ctrl != null) {
      return Collections.singletonList(ctrl);
    }
    return Collections.emptyList();
  }

  /**
   * Returns all inlet streams connected to this equipment. Subclasses override to report their specific inlets. Used by
   * graph builders, DEXPI export, and auto-instrumentation to discover topology without {@code instanceof} checks.
   *
   * @return unmodifiable list of inlet streams (empty by default)
   */
  public default List<StreamInterface> getInletStreams() {
    return Collections.emptyList();
  }

  /**
   * Returns all outlet streams produced by this equipment. Subclasses override to report their specific outlets. Used
   * by graph builders, DEXPI export, and auto-instrumentation to discover topology without {@code instanceof} checks.
   *
   * @return unmodifiable list of outlet streams (empty by default)
   */
  public default List<StreamInterface> getOutletStreams() {
    return Collections.emptyList();
  }

  /**
   * Returns the equipment whose results this unit reads outside the stream and energy topology.
   *
   * <p>
   * A unit that reads another unit's result directly, for example a refrigeration system reading the duty of the
   * coolers it serves, overrides this so that graph-based execution solves the sources first. The returned equipment
   * must be part of the same process system to take effect.
   * </p>
   *
   * @return list of source equipment (empty by default)
   */
  public default List<ProcessEquipmentInterface> getSignalSources() {
    return Collections.emptyList();
  }

  /**
   * Returns the named energy ports exposed by this equipment.
   *
   * <p>
   * The default is empty so existing equipment remains source and binary compatible. Equipment backed by
   * {@link ProcessEquipmentBaseClass} can register typed ports for graph discovery and validation.
   *
   * @return unmodifiable map keyed by port name
   */
  public default Map<String, EnergyPort> getEnergyPorts() {
    return Collections.emptyMap();
  }

  /**
   * getFluid.
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public default SystemInterface getFluid() {
    return getThermoSystem();
  }

  /**
   * getThermoSystem.
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface getThermoSystem();

  /**
   * getMassBalance in kg/sec.
   *
   * @return The mass balance of the process equipment in kg/sec.
   */
  public double getMassBalance();

  /**
   * Getter for the field <code>pressure</code>.
   *
   * @return Pressure in bara
   */
  public double getPressure();

  /**
   * Getter for the field <code>pressure</code> converted to specified unit.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getPressure(String unit);

  /**
   * Getter for the field <code>temperature</code> converted to specified unit.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getTemperature(String unit);

  /**
   * Getter for the field <code>temperature</code>.
   *
   * @return a double
   */
  public double getTemperature();

  /**
   * Setter for the field <code>pressure</code>.
   *
   * @param pressure a double
   */
  public void setPressure(double pressure);

  /**
   * Setter for the field <code>temperature</code>.
   *
   * @param temperature Temperature in Kelvin
   */
  public void setTemperature(double temperature);

  /**
   * runConditionAnalysis.
   *
   * @param refExchanger a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public void runConditionAnalysis(ProcessEquipmentInterface refExchanger);

  /**
   * getConditionAnalysisMessage.
   *
   * @return a {@link java.lang.String} object
   */
  public String getConditionAnalysisMessage();

  /**
   * Get exergy change production of the process equipment.
   *
   * @param unit Supported units are J and kJ
   * @param surroundingTemperature The surrounding temperature in Kelvin
   * @return change in exergy in specified unit
   */
  public double getExergyChange(String unit, double surroundingTemperature);

  /**
   * getResultTable.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] getResultTable();

  /**
   * Serializes the Process Equipment along with its state to a JSON string.
   *
   * @return json string.
   */
  public String toJson();

  /**
   * Serializes the Process Equipment with configurable level of detail.
   *
   * @param cfg report configuration
   * @return json string
   */
  public default String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    return toJson();
  }

  /** {@inheritDoc} */
  @Override
  public String getReport_json();

  /**
   * getEntropyProduction.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public default double getEntropyProduction(String unit) {
    return 0.0;
  }

  /**
   * getMassBalance.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public default double getMassBalance(String unit) {
    return 0.0;
  }

  /**
   * getExergyChange.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public default double getExergyChange(String unit) {
    return getExergyChange(unit, 288.15);
  }

  /**
   * Exergy destruction rate of the unit operation, based on the universal relation {@code E_destroyed = T0 * S_gen}
   * where {@code S_gen} is the entropy generation across the unit and {@code T0} is the surrounding ("dead state")
   * temperature. The returned value is always non-negative.
   *
   * <p>
   * The default implementation uses {@link #getEntropyProduction(String)} expressed in J/K. For adiabatic equipment
   * (valves, separators, mixers, compressors, pumps) this gives the exact exergy destruction. For units with heat
   * crossing the boundary at a known source temperature (heaters, coolers), override this method to include the
   * Carnot-weighted heat exergy.
   * </p>
   *
   * @param unit target unit, one of J, kJ, MJ, W, kW, MW
   * @param surroundingTemperature surrounding (dead-state) temperature in K
   * @return non-negative exergy destruction rate in the requested unit
   */
  public default double getExergyDestruction(String unit, double surroundingTemperature) {
    double sGenJperK = getEntropyProduction("J/K");
    double destructionJ = Math.max(0.0, surroundingTemperature * sGenJperK);
    if (unit == null || "J".equals(unit) || "W".equals(unit)) {
      return destructionJ;
    }
    if ("kJ".equals(unit) || "kW".equals(unit)) {
      return destructionJ / 1.0e3;
    }
    if ("MJ".equals(unit) || "MW".equals(unit)) {
      return destructionJ / 1.0e6;
    }
    return destructionJ;
  }

  /**
   * Exergy destruction rate with a default surrounding temperature of 288.15 K (15 degC). See
   * {@link #getExergyDestruction(String, double)} for details.
   *
   * @param unit target unit
   * @return exergy destruction in the requested unit
   */
  public default double getExergyDestruction(String unit) {
    return getExergyDestruction(unit, 288.15);
  }

  /**
   * getCapacityDuty.
   *
   * @return a double
   */
  public default double getCapacityDuty() {
    return 0.0;
  }

  /**
   * getCapacityMax.
   *
   * @return a double
   */
  public default double getCapacityMax() {
    return 0.0;
  }

  /**
   * getRestCapacity.
   *
   * @return a double
   */
  public default double getRestCapacity() {
    return getCapacityMax() - getCapacityDuty();
  }

  /**
   * Validate the process equipment before execution.
   *
   * <p>
   * Checks for common setup errors:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>Input streams connected</li>
   * <li>Operating parameters in valid ranges</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  public default neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().isEmpty()) {
      result.addError("equipment", "Equipment has no name", "Set equipment name in constructor");
    }

    return result;
  }

  /**
   * Checks if the current simulation result is physically valid.
   *
   * <p>
   * Returns false if calculated values are outside physically possible ranges. This method should be overridden by
   * specific equipment types to perform equipment-specific validation. For example:
   * <ul>
   * <li>Compressor: power must be positive, head must be positive</li>
   * <li>Heat exchanger: duty direction must match temperature change</li>
   * <li>Separator: phase fractions must sum to 1.0</li>
   * </ul>
   *
   * @return true if simulation results are physically valid, false otherwise
   */
  public default boolean isSimulationValid() {
    // Default implementation - check if equipment has valid thermodynamic system
    // Equipment with no thermodynamic system (e.g., some utilities) are considered valid
    // Subclasses should override for equipment-specific validation
    SystemInterface thermo = getThermoSystem();
    if (thermo == null) {
      // No local thermo - assume equipment is valid unless it overrides this method
      // This handles heat exchangers, valves, etc. that may not store thermo locally
      return true;
    }
    // Check for NaN in basic properties
    if (Double.isNaN(thermo.getTemperature()) || Double.isNaN(thermo.getPressure())) {
      return false;
    }
    return true;
  }

  /**
   * Gets validation errors for the current simulation state.
   *
   * <p>
   * Returns a list of human-readable error messages describing why the simulation result is invalid. Returns an empty
   * list if the simulation is valid.
   * </p>
   *
   * @return list of validation error messages, empty if valid
   */
  public default List<String> getSimulationValidationErrors() {
    List<String> errors = new ArrayList<String>();
    SystemInterface thermo = getThermoSystem();

    if (thermo == null) {
      // No local thermo - not an error for default case
      // Equipment should override if it requires thermo validation
      return errors;
    }

    if (Double.isNaN(thermo.getTemperature())) {
      errors.add(getName() + ": Temperature is NaN");
    }
    if (Double.isNaN(thermo.getPressure())) {
      errors.add(getName() + ": Pressure is NaN");
    }

    return errors;
  }

  /**
   * Checks if the equipment is operating within its valid operating envelope.
   *
   * <p>
   * This is different from capacity utilization - it checks whether the equipment can physically operate at the current
   * conditions, not whether it's operating efficiently. For example:
   * <ul>
   * <li>Compressor: checks if between surge and stonewall</li>
   * <li>Pump: checks if above minimum flow (no cavitation)</li>
   * <li>Heat exchanger: checks if approach temperature is positive</li>
   * </ul>
   *
   * @return true if operating within valid envelope
   */
  public default boolean isWithinOperatingEnvelope() {
    return isSimulationValid();
  }

  /**
   * Gets the reason why equipment is outside its operating envelope.
   *
   * @return description of envelope violation, or null if within envelope
   */
  public default String getOperatingEnvelopeViolation() {
    if (isWithinOperatingEnvelope()) {
      return null;
    }
    List<String> errors = getSimulationValidationErrors();
    if (!errors.isEmpty()) {
      return errors.get(0);
    }
    return "Unknown operating envelope violation";
  }

  // ============================================================
  // Unified outlet property access
  // ============================================================

  /**
   * Returns the temperature of the primary outlet stream in the specified unit.
   *
   * <p>
   * Works uniformly across all equipment types by using {@link #getOutletStreams()}. For equipment with multiple
   * outlets (e.g., separators), returns the first outlet's temperature.
   * </p>
   *
   * @param unit temperature unit, e.g. "C", "K"
   * @return outlet temperature in specified unit, or {@link Double#NaN} if no outlet streams
   */
  public default double getOutletTemperature(String unit) {
    List<StreamInterface> outlets = getOutletStreams();
    if (outlets.isEmpty()) {
      return Double.NaN;
    }
    return outlets.get(0).getTemperature(unit);
  }

  /**
   * Returns the pressure of the primary outlet stream in the specified unit.
   *
   * <p>
   * Works uniformly across all equipment types by using {@link #getOutletStreams()}. For equipment with multiple
   * outlets, returns the first outlet's pressure.
   * </p>
   *
   * @param unit pressure unit, e.g. "bara", "barg", "Pa"
   * @return outlet pressure in specified unit, or {@link Double#NaN} if no outlet streams
   */
  public default double getOutletPressure(String unit) {
    List<StreamInterface> outlets = getOutletStreams();
    if (outlets.isEmpty()) {
      return Double.NaN;
    }
    return outlets.get(0).getPressure(unit);
  }

  /**
   * Returns the total flow rate across all outlet streams in the specified unit.
   *
   * <p>
   * For single-outlet equipment (compressor, heater, valve), returns the outlet flow rate. For multi-outlet equipment
   * (separator), returns the sum of all outlet flow rates.
   * </p>
   *
   * @param unit flow unit, e.g. "kg/hr", "Sm3/hr", "m3/hr"
   * @return total outlet flow rate in specified unit, or {@link Double#NaN} if no outlet streams
   */
  public default double getOutletFlowRate(String unit) {
    List<StreamInterface> outlets = getOutletStreams();
    if (outlets.isEmpty()) {
      return Double.NaN;
    }
    double total = 0.0;
    for (StreamInterface s : outlets) {
      total += s.getFlowRate(unit);
    }
    return total;
  }

  // ============================================================
  // Equipment state as Map (for Python/JSON integration)
  // ============================================================

  /**
   * Returns a map of key equipment properties with values and units.
   *
   * <p>
   * Provides a unified way to access equipment state without knowing the specific equipment type. Each entry in the
   * outer map has a property name (e.g. "temperature", "pressure"). Each inner map contains "value" (Double) and "unit"
   * (String).
   * </p>
   *
   * <p>
   * The default implementation uses {@link #getOutletStreams()} to report outlet conditions. Subclasses override this
   * to add equipment-specific properties (e.g., valve opening, compressor power, separator liquid levels).
   * </p>
   *
   * @param temperatureUnit temperature unit (e.g. "C")
   * @param pressureUnit pressure unit (e.g. "bara")
   * @param flowUnit flow unit (e.g. "kg/hr")
   * @return map of property name to value/unit maps
   */
  public default Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    List<StreamInterface> outlets = getOutletStreams();
    if (!outlets.isEmpty()) {
      StreamInterface primary = outlets.get(0);
      state.put("temperature", createStateEntry(primary.getTemperature(temperatureUnit), temperatureUnit));
      state.put("pressure", createStateEntry(primary.getPressure(pressureUnit), pressureUnit));
      state.put("flow", createStateEntry(primary.getFlowRate(flowUnit), flowUnit));
    }
    return state;
  }

  /**
   * Helper to create a state entry map with value and unit.
   *
   * @param value the numeric value
   * @param unit the unit string
   * @return map with "value" and "unit" keys
   */
  static Map<String, Object> createStateEntry(double value, String unit) {
    Map<String, Object> entry = new LinkedHashMap<String, Object>();
    entry.put("value", value);
    entry.put("unit", unit);
    return entry;
  }

  // ============================================================
  // IEC 81346 Reference Designation Support
  // ============================================================

  /**
   * Returns the IEC 81346 reference designation for this equipment.
   *
   * <p>
   * The reference designation encodes three aspects per IEC 81346: function (what the system does), product (what the
   * equipment is), and location (where it is installed).
   * </p>
   *
   * @return the reference designation object, never null
   */
  public default ReferenceDesignation getReferenceDesignation() {
    return new ReferenceDesignation();
  }

  /**
   * Sets the IEC 81346 reference designation for this equipment.
   *
   * @param referenceDesignation the reference designation to set
   */
  public default void setReferenceDesignation(ReferenceDesignation referenceDesignation) {
    // Default no-op; overridden in ProcessEquipmentBaseClass
  }

  /**
   * Returns the full IEC 81346 reference designation string.
   *
   * <p>
   * Convenience method equivalent to {@code getReferenceDesignation().toReferenceDesignationString()}.
   * </p>
   *
   * @return the formatted reference designation string, e.g. "=A1.K1-B1+P1.M1"
   */
  public default String getReferenceDesignationString() {
    return getReferenceDesignation().toReferenceDesignationString();
  }

  // ============================================================
  // Capacity Constraint Support (universal for all equipment)
  // ============================================================

  /**
   * Gets all capacity constraints defined for this equipment.
   *
   * <p>
   * Returns an unmodifiable map of constraint name to constraint object. Constraints are used by the optimization
   * framework to detect bottlenecks, enforce limits, and guide production allocation. Equipment subclasses populate
   * this map via {@link #addCapacityConstraint(CapacityConstraint)}.
   * </p>
   *
   * @return unmodifiable map of constraint name to constraint, empty if none defined
   */
  public default Map<String, CapacityConstraint> getCapacityConstraints() {
    return Collections.emptyMap();
  }

  /**
   * Adds a capacity constraint to this equipment.
   *
   * <p>
   * Constraints can be added at any time. If a constraint with the same name already exists, it is replaced. Use the
   * fluent builder API on {@link CapacityConstraint} to configure the constraint before adding.
   * </p>
   *
   * @param constraint the capacity constraint to add (ignored if null)
   */
  public default void addCapacityConstraint(CapacityConstraint constraint) {
    // No-op default; overridden in ProcessEquipmentBaseClass
  }

  /**
   * Derives capacity constraints from this equipment's mechanical-design limits and registers them for
   * capacity/utilization analysis.
   *
   * <p>
   * This is the opt-in bridge that makes the limits configured on the equipment's {@link MechanicalDesign} (for example
   * {@code getMechanicalDesign().setMaxDesignPower(kW)} or {@code setMaxDesignVolumeFlow(...)}) surface in
   * {@link #getMaxUtilization()}, {@link #getBottleneckConstraint()} and the utilization snapshot. Call it after the
   * design limits have been set and after the process has run, since the derived metrics depend on live stream
   * conditions. The constraints use stable names, so the method is idempotent.
   * </p>
   *
   * <p>
   * The default implementation reads {@link MechanicalDesign#getDesignCapacityConstraints()} and registers each derived
   * constraint through {@link #addCapacityConstraint(CapacityConstraint)}. It never throws &mdash; failures to read the
   * mechanical design are treated as "no derived constraints".
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass} overrides this with the same behaviour plus logging.
   * </p>
   *
   * @return the number of mechanical-design-derived constraints that were registered
   */
  public default int applyMechanicalDesignCapacityConstraints() {
    int added = 0;
    try {
      MechanicalDesign design = getMechanicalDesign();
      if (design != null) {
        List<CapacityConstraint> derived = design.getDesignCapacityConstraints();
        if (derived != null) {
          for (CapacityConstraint constraint : derived) {
            if (constraint != null) {
              addCapacityConstraint(constraint);
              added++;
            }
          }
        }
      }
    } catch (RuntimeException ex) {
      // Treated as "no derived constraints" — never throws.
    }
    return added;
  }

  /**
   * Gets the bottleneck (most limiting) constraint for this equipment.
   *
   * <p>
   * Returns the enabled constraint with the highest utilization ratio. If no constraints are defined or enabled,
   * returns null.
   * </p>
   *
   * @return the most limiting constraint, or null if none
   */
  public default CapacityConstraint getBottleneckConstraint() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    if (constraints == null || constraints.isEmpty()) {
      return null;
    }
    CapacityConstraint bottleneck = null;
    double maxUtil = -1.0;
    for (CapacityConstraint c : constraints.values()) {
      if (c.isEnabled()) {
        double util = c.getUtilization();
        if (util > maxUtil) {
          maxUtil = util;
          bottleneck = c;
        }
      }
    }
    return bottleneck;
  }

  /**
   * Checks if any capacity constraint is violated (exceeds 100% utilization).
   *
   * <p>
   * A violated constraint means the equipment is operating beyond its design capacity. For HARD constraints, this may
   * indicate equipment trip or failure. For SOFT constraints, this indicates reduced efficiency or accelerated wear.
   * </p>
   *
   * @return true if any enabled constraint utilization exceeds 1.0 (100%)
   */
  public default boolean isCapacityExceeded() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    if (constraints == null) {
      return false;
    }
    for (CapacityConstraint c : constraints.values()) {
      if (c.isEnabled() && c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks if any HARD constraint limit is exceeded.
   *
   * <p>
   * HARD limits represent absolute equipment limits (e.g., maximum speed) that cannot be exceeded without equipment
   * trip or damage. This is more severe than general capacity exceedance.
   * </p>
   *
   * @return true if any enabled HARD constraint's max value is exceeded
   */
  public default boolean isHardLimitExceeded() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    if (constraints == null) {
      return false;
    }
    for (CapacityConstraint c : constraints.values()) {
      if (c.isEnabled() && c.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gets the maximum utilization across all enabled constraints.
   *
   * <p>
   * Returns the highest utilization ratio across all enabled constraints. Values above 1.0 indicate the equipment is
   * over capacity. Returns 0.0 if no constraints are defined or enabled.
   * </p>
   *
   * @return maximum utilization as fraction (1.0 = 100% of design capacity)
   */
  public default double getMaxUtilization() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    if (constraints == null || constraints.isEmpty()) {
      return 0.0;
    }
    double maxUtil = 0.0;
    for (CapacityConstraint c : constraints.values()) {
      if (c.isEnabled()) {
        double util = c.getUtilization();
        if (util > maxUtil) {
          maxUtil = util;
        }
      }
    }
    return maxUtil;
  }

  /**
   * Gets the maximum utilization as a percentage.
   *
   * @return maximum utilization as percentage (100.0 = 100% of design capacity)
   */
  public default double getMaxUtilizationPercent() {
    return getMaxUtilization() * 100.0;
  }

  /**
   * Gets the available margin (headroom) on the most limiting constraint.
   *
   * <p>
   * Returns the remaining capacity before the bottleneck constraint reaches 100%. Negative values indicate the
   * equipment is already over capacity.
   * </p>
   *
   * @return available margin as fraction (0.2 = 20% headroom remaining)
   */
  public default double getAvailableMargin() {
    return 1.0 - getMaxUtilization();
  }

  /**
   * Gets the available margin as a percentage.
   *
   * @return available margin as percentage
   */
  public default double getAvailableMarginPercent() {
    return getAvailableMargin() * 100.0;
  }

  /**
   * Checks if any enabled constraint is near its limit (above warning threshold).
   *
   * <p>
   * The warning threshold is typically set at 90% of design capacity to provide early warning before constraints are
   * violated.
   * </p>
   *
   * @return true if any enabled constraint is above its warning threshold
   */
  public default boolean isNearCapacityLimit() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    if (constraints == null) {
      return false;
    }
    for (CapacityConstraint c : constraints.values()) {
      if (c.isEnabled() && c.isNearLimit()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gets a summary of all enabled constraint utilizations.
   *
   * <p>
   * Returns a map of constraint names to their current utilization percentages. Useful for reporting and visualization.
   * </p>
   *
   * @return map of constraint name to utilization percentage
   */
  public default Map<String, Double> getUtilizationSummary() {
    Map<String, CapacityConstraint> constraints = getCapacityConstraints();
    Map<String, Double> summary = new LinkedHashMap<String, Double>();
    if (constraints == null) {
      return summary;
    }
    for (Map.Entry<String, CapacityConstraint> entry : constraints.entrySet()) {
      CapacityConstraint c = entry.getValue();
      if (c.isEnabled()) {
        summary.put(entry.getKey(), c.getUtilization() * 100.0);
      }
    }
    return summary;
  }

  /**
   * Returns whether this equipment is currently active (will run on the next solver pass).
   *
   * <p>
   * Equipment that has been auto-bypassed via
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#checkAndHandleLowFlow} or manually locked inactive via
   * {@link #setLockedInactive(boolean)} returns {@code false}.
   * </p>
   *
   * @return true if the equipment will be run by the scheduler
   */
  public default boolean isActive() {
    return true;
  }

  /**
   * Sets the transient active flag. The flag is reset to {@code true} by
   * {@link neqsim.process.processmodel.ProcessSystem} at the start of each run for equipment that is not locked
   * inactive.
   *
   * <p>
   * Implementation note: the default implementation is a no-op. Equipment classes that participate in the low-flow
   * bypass mechanism must override this method together with {@link #isActive()} (see
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass}).
   *
   * @param active true to mark active, false to skip on the next solver pass
   */
  public default void isActive(boolean active) {
    // default no-op; ProcessEquipmentBaseClass overrides
  }

  /**
   * Returns whether this equipment has been manually locked in the inactive (bypassed) state.
   *
   * @return true if the equipment is locked inactive
   */
  public default boolean isLockedInactive() {
    return false;
  }

  /**
   * Manually lock or unlock this equipment in the inactive state.
   *
   * <p>
   * Implementation note: the default implementation is a no-op. Equipment classes that participate in the low-flow
   * bypass mechanism must override this method together with {@link #isLockedInactive()} to persist the locked state
   * across runs.
   *
   * @param lockedInactive true to bypass this equipment indefinitely; false to allow normal execution
   */
  public default void setLockedInactive(boolean lockedInactive) {
    // default no-op; ProcessEquipmentBaseClass overrides
  }

  /**
   * Returns the low-flow bypass threshold (kg/hr). Equipment whose primary inlet flow is below this value auto-bypasses
   * via {@link neqsim.process.equipment.ProcessEquipmentBaseClass#checkAndHandleLowFlow}.
   *
   * @return low-flow cutoff in kg/hr
   */
  public default double getMinimumFlow() {
    return 1e-20;
  }

  /**
   * Sets the low-flow bypass threshold (kg/hr) for this equipment.
   *
   * <p>
   * Implementation note: the default implementation is a no-op. Equipment classes that participate in the low-flow
   * bypass mechanism must override this method together with {@link #getMinimumFlow()} to persist the configured
   * threshold.
   *
   * @param minimumFlow low-flow cutoff in kg/hr (must be &gt;= 0)
   */
  public default void setMinimumFlow(double minimumFlow) {
    // default no-op; ProcessEquipmentBaseClass overrides
  }
}
