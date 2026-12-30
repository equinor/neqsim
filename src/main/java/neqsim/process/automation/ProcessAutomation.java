package neqsim.process.automation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.util.report.ProcessValidator;
import neqsim.process.automation.SimulationVariable.VariableType;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorTrain;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.network.FieldWellNetworkProcessUnit;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.process.equipment.pipeline.Pipeline;
import neqsim.process.equipment.pipeline.WaterHammerPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.reactor.GibbsReactor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.ComponentSplitter;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Provides a stable, string-addressable automation API for interacting with a running NeqSim {@link ProcessSystem} or
 * {@link ProcessModel}. Variables in the simulation are reachable through stable dot-notation paths such as
 * {@code "separator-1.gasOutStream.temperature"}, removing the need to navigate Java objects directly.
 *
 * <p>
 * When backed by a {@link ProcessModel} (multi-area plant), addresses use area-qualified syntax:
 * {@code "AreaName::UnitName.property"} or {@code "AreaName::UnitName.port.property"}.
 * </p>
 *
 * <p>
 * The core operations are:
 * </p>
 * <ul>
 * <li>{@link #getUnitList()} &mdash; list all unit operation names</li>
 * <li>{@link #getAreaList()} &mdash; list all process area names (ProcessModel only)</li>
 * <li>{@link #getUnitList(String)} &mdash; list units in a specific area</li>
 * <li>{@link #getVariableList(String)} &mdash; list all variables for a unit</li>
 * <li>{@link #getVariableValue(String, String)} &mdash; read a variable by address</li>
 * <li>{@link #setVariableValue(String, double, String)} &mdash; write an input variable</li>
 * </ul>
 *
 * <p>
 * <strong>Address format:</strong> {@code unitName.property} or {@code unitName.streamPort.property}
 * </p>
 *
 * <p>
 * <strong>Example usage:</strong>
 * </p>
 *
 * <pre>
 * // Single ProcessSystem
 * ProcessAutomation auto = new ProcessAutomation(process);
 *
 * // List all units
 * List&lt;String&gt; units = auto.getUnitList();
 *
 * // List variables for a separator
 * List&lt;SimulationVariable&gt; vars = auto.getVariableList("HP Sep");
 *
 * // Read a value
 * double temp = auto.getVariableValue("HP Sep.gasOutStream.temperature", "C");
 *
 * // Set an input
 * auto.setVariableValue("Compressor.outletPressure", 120.0, "bara");
 *
 * // Multi-area ProcessModel
 * ProcessAutomation plantAuto = new ProcessAutomation(plantModel);
 * List&lt;String&gt; areas = plantAuto.getAreaList();
 * List&lt;String&gt; areaUnits = plantAuto.getUnitList("Separation");
 * double p = plantAuto.getVariableValue("Separation::HP Sep.pressure", "bara");
 * </pre>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class ProcessAutomation {

  private static final Logger logger = LogManager.getLogger(ProcessAutomation.class);

  /** Separator between area name and unit address in multi-area mode. */
  public static final String AREA_SEPARATOR = "::";

  /**
   * Stable schema version for JSON responses produced by this facade. Increment the minor for additive changes, the
   * major for breaking changes. Agents and MCP clients should branch on this value when parsing responses.
   */
  public static final String SCHEMA_VERSION = "1.0";

  private final ProcessSystem processSystem;
  private final ProcessModel processModel;
  private final AutomationDiagnostics diagnostics;
  /**
   * Registry of typed write validators consulted by {@link #setVariableValueValidated(String, double, String)} and
   * {@link #setValuesTransactional(Map, String)}. Defaults to {@link WriteValidatorRegistry#createDefault()}.
   */
  private WriteValidatorRegistry validatorRegistry = WriteValidatorRegistry.createDefault();
  /**
   * Dirty flag: true when one or more inputs have been changed via {@link #setVariableValue} since the last successful
   * run. Used by {@link #isDirty()}, {@link #runIfDirty()}, and the {@code stale} warning emitted by
   * {@link #getVariableValueSafe}.
   */
  private boolean dirty = false;

  /**
   * Creates an automation facade for a single process system.
   *
   * @param processSystem the process system to automate
   */
  public ProcessAutomation(ProcessSystem processSystem) {
    if (processSystem == null) {
      throw new IllegalArgumentException("processSystem must not be null");
    }
    this.processSystem = processSystem;
    this.processModel = null;
    this.diagnostics = new AutomationDiagnostics();
  }

  /**
   * Creates an automation facade for a multi-area process model.
   *
   * <p>
   * In this mode, addresses use area-qualified syntax: {@code "AreaName::UnitName.property"}.
   * </p>
   *
   * @param processModel the process model to automate
   */
  public ProcessAutomation(ProcessModel processModel) {
    if (processModel == null) {
      throw new IllegalArgumentException("processModel must not be null");
    }
    this.processModel = processModel;
    this.processSystem = null;
    this.diagnostics = new AutomationDiagnostics();
  }

  /**
   * Returns whether this automation facade is backed by a {@link ProcessModel} (multi-area).
   *
   * @return true if backed by a ProcessModel, false if backed by a single ProcessSystem
   */
  public boolean isMultiArea() {
    return processModel != null;
  }

  /**
   * Returns the diagnostics instance for this automation facade. The diagnostics provide fuzzy name matching,
   * auto-correction, physical value validation, and operation history tracking.
   *
   * @return the automation diagnostics
   */
  public AutomationDiagnostics getDiagnostics() {
    return diagnostics;
  }

  /**
   * Reads a variable value with self-healing: a property name with a spelling error is corrected when only one property
   * fits, and the response then has status {@code auto_corrected} with both addresses. Unit names are never replaced by
   * similar ones. Returns a JSON string with the value on success, or a diagnostic result with suggestions on failure.
   *
   * @param address the dot-notation address, e.g. "separator-1.gasOutStream.temperature"
   * @param unitOfMeasure the desired unit
   * @return JSON result string with either value or diagnostic information
   */
  public String getVariableValueSafe(String address, String unitOfMeasure) {
    try {
      Reading reading = read(address, unitOfMeasure);
      double value = reading.in(unitOfMeasure);
      diagnostics.recordSuccess("get", address);
      return buildSuccessJson(address, value, reading.unitOf(unitOfMeasure));
    } catch (IllegalArgumentException e) {
      AutomationDiagnostics.DiagnosticResult diag = diagnoseAndAttemptRecovery(address, e);
      if (diag.hasAutoCorrection()) {
        try {
          Reading reading = read(diag.getAutoCorrection(), unitOfMeasure);
          double value = reading.in(unitOfMeasure);
          diagnostics.recordFailure("get", address, diag.getCategory(), diag.getAutoCorrection());
          return buildAutoCorrectedJson(address, diag.getAutoCorrection(), value, reading.unitOf(unitOfMeasure), diag);
        } catch (Exception retryEx) {
          // Auto-correction also failed
        }
      }
      diagnostics.recordFailure("get", address, diag.getCategory(), null);
      return diag.toJson();
    }
  }

  /**
   * Sets a variable value and explains a failure. Only differences in upper and lower case and in spaces are corrected
   * in the address. For a name that is only similar, no value is set and the response has suggestions. Also validates
   * the value against physical bounds before setting.
   *
   * @param address the dot-notation address
   * @param value the value to set
   * @param unitOfMeasure the unit of the value
   * @return JSON result string with either success or diagnostic information
   */
  public String setVariableValueSafe(String address, double value, String unitOfMeasure) {
    // Pre-validate physical bounds
    String propertyName = extractPropertyName(address);
    AutomationDiagnostics.DiagnosticResult boundsCheck = diagnostics.validatePhysicalBounds(propertyName, value,
        unitOfMeasure);
    if (boundsCheck != null && boundsCheck.getCategory() == AutomationDiagnostics.ErrorCategory.VALUE_OUT_OF_BOUNDS
        && boundsCheck.getContext().containsKey("severity")
        && !"WARNING".equals(boundsCheck.getContext().get("severity"))) {
      diagnostics.recordFailure("set", address, AutomationDiagnostics.ErrorCategory.VALUE_OUT_OF_BOUNDS, null);
      return boundsCheck.toJson();
    }

    try {
      setVariableValue(address, value, unitOfMeasure);
      diagnostics.recordSuccess("set", address);
      String warningJson = boundsCheck != null ? boundsCheck.toJson() : null;
      return buildSetSuccessJson(address, value, unitOfMeasure, warningJson);
    } catch (IllegalArgumentException e) {
      AutomationDiagnostics.DiagnosticResult diag = diagnoseAndAttemptRecovery(address, e);
      if (diag.hasAutoCorrection() && !AutomationDiagnostics.isSameName(address, diag.getAutoCorrection())) {
        diag = withoutCorrection(diag);
      }
      if (diag.hasAutoCorrection()) {
        try {
          setVariableValue(diag.getAutoCorrection(), value, unitOfMeasure);
          diagnostics.recordFailure("set", address, diag.getCategory(), diag.getAutoCorrection());
          return buildAutoCorrectedSetJson(address, diag.getAutoCorrection(), value, unitOfMeasure, diag);
        } catch (Exception retryEx) {
          // Auto-correction also failed
        }
      }
      diagnostics.recordFailure("set", address, diag.getCategory(), null);
      return diag.toJson();
    }
  }

  /**
   * Turns a proposed correction into a suggestion.
   *
   * @param diagnosis diagnosis with a proposed correction
   * @return the diagnosis without the correction
   */
  private static AutomationDiagnostics.DiagnosticResult withoutCorrection(
      AutomationDiagnostics.DiagnosticResult diagnosis) {
    return new AutomationDiagnostics.DiagnosticResult(diagnosis.getCategory(), diagnosis.getOriginalInput(),
        diagnosis.getErrorMessage(), diagnosis.getSuggestions(), null,
        "No value was set. Did you mean '" + diagnosis.getAutoCorrection() + "'?", diagnosis.getContext());
  }

  /**
   * Returns the names of all process areas. Only available when backed by a {@link ProcessModel}.
   *
   * @return unmodifiable list of area names in insertion order
   * @throws IllegalStateException if backed by a single ProcessSystem
   */
  public List<String> getAreaList() {
    if (processModel == null) {
      throw new IllegalStateException("getAreaList() is only available when backed by a ProcessModel");
    }
    return Collections.unmodifiableList(processModel.getProcessSystemNames());
  }

  /**
   * Returns the names of all unit operations. When backed by a {@link ProcessModel}, returns area-qualified names in
   * the format {@code "AreaName::UnitName"}.
   *
   * @return unmodifiable list of unit operation names
   */
  public List<String> getUnitList() {
    if (processModel != null) {
      List<String> names = new ArrayList<String>();
      for (String areaName : processModel.getProcessSystemNames()) {
        ProcessSystem area = processModel.get(areaName);
        for (ProcessEquipmentInterface unit : area.getUnitOperations()) {
          names.add(areaName + AREA_SEPARATOR + unit.getName());
        }
      }
      return Collections.unmodifiableList(names);
    }

    List<ProcessEquipmentInterface> units = processSystem.getUnitOperations();
    List<String> names = new ArrayList<String>(units.size());
    for (ProcessEquipmentInterface unit : units) {
      names.add(unit.getName());
    }
    return Collections.unmodifiableList(names);
  }

  /**
   * Returns the names of unit operations in a specific process area. Only available when backed by a
   * {@link ProcessModel}.
   *
   * @param areaName the name of the process area
   * @return unmodifiable list of unit operation names (without area prefix)
   * @throws IllegalStateException if backed by a single ProcessSystem
   * @throws IllegalArgumentException if the area is not found
   */
  public List<String> getUnitList(String areaName) {
    if (processModel == null) {
      throw new IllegalStateException("getUnitList(areaName) is only available when backed by a ProcessModel");
    }
    ProcessSystem area = processModel.get(areaName);
    if (area == null) {
      throw new IllegalArgumentException("Area not found: " + areaName);
    }
    List<ProcessEquipmentInterface> units = area.getUnitOperations();
    List<String> names = new ArrayList<String>(units.size());
    for (ProcessEquipmentInterface unit : units) {
      names.add(unit.getName());
    }
    return Collections.unmodifiableList(names);
  }

  /**
   * Returns all available variables for the named unit operation.
   *
   * @param unitName the name of the unit operation
   * @return list of variable descriptors
   * @throws IllegalArgumentException if the unit is not found
   */
  public List<SimulationVariable> getVariableList(String unitName) {
    return getVariableList(unitName, null);
  }

  /**
   * Returns variables for the named unit, filtered by type.
   *
   * <p>
   * When backed by a {@link ProcessModel}, the {@code unitName} may be area-qualified: {@code "AreaName::UnitName"}.
   * </p>
   *
   * @param unitName the name of the unit operation, optionally area-qualified
   * @param type the variable type filter, or null for all variables
   * @return list of variable descriptors matching the filter
   * @throws IllegalArgumentException if the unit is not found
   */
  public List<SimulationVariable> getVariableList(String unitName, VariableType type) {
    ResolvedUnit resolved = resolveUnit(unitName);

    List<SimulationVariable> all = buildVariableList(resolved.addressPrefix, resolved.unit);
    if (type == null) {
      return Collections.unmodifiableList(all);
    }

    List<SimulationVariable> filtered = new ArrayList<SimulationVariable>();
    for (SimulationVariable v : all) {
      if (v.getType() == type) {
        filtered.add(v);
      }
    }
    return Collections.unmodifiableList(filtered);
  }

  /**
   * Convenience: returns only the settable {@link VariableType#INPUT INPUT} variables for a unit. These are the
   * addresses that can be driven with {@link #setVariableValue(String, double, String)} (e.g. a cooler set-point is
   * {@code "<Cooler>.outletTemperature"}, an INPUT — not {@code "<Cooler>.outletStream.temperature"}, a computed
   * OUTPUT).
   *
   * @param unitName the unit name, optionally area-qualified
   * @return the INPUT-type variables for the unit
   * @throws IllegalArgumentException if the unit is not found
   */
  public List<SimulationVariable> getInputVariables(String unitName) {
    return getVariableList(unitName, VariableType.INPUT);
  }

  /**
   * Convenience: returns only the read-only {@link VariableType#OUTPUT OUTPUT} variables for a unit. Useful as
   * benchmark / read-back addresses for model-vs-plant comparison.
   *
   * @param unitName the unit name, optionally area-qualified
   * @return the OUTPUT-type variables for the unit
   * @throws IllegalArgumentException if the unit is not found
   */
  public List<SimulationVariable> getOutputVariables(String unitName) {
    return getVariableList(unitName, VariableType.OUTPUT);
  }

  /**
   * Pre-flight check (never throws) for whether an address is a settable {@link VariableType#INPUT INPUT} variable.
   * Writing to a computed OUTPUT address (for example {@code "<Cooler>.outletStream.temperature"}) is silently
   * overwritten by the next {@code run()}; use this to catch that before it happens.
   *
   * @param address the dot-notation address, optionally area-qualified
   * @return true when the address resolves to a known INPUT variable, false otherwise (unknown or OUTPUT)
   */
  public boolean isWritableAddress(String address) {
    return isAddressType(address, VariableType.INPUT);
  }

  /**
   * Checks whether an exact address is declared with the requested variable type.
   *
   * @param address the dot-notation address, optionally area-qualified
   * @param type the declared variable type to match
   * @return true when the exact address is present with {@code type}
   */
  private boolean isAddressType(String address, VariableType type) {
    if (address == null || address.trim().isEmpty()) {
      return false;
    }
    String unitName = address;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    String prefix = "";
    String local = address;
    if (areaSepIdx >= 0) {
      prefix = address.substring(0, areaSepIdx + AREA_SEPARATOR.length());
      local = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    int dotIdx = local.indexOf('.');
    if (dotIdx < 0) {
      return false;
    }
    unitName = prefix + local.substring(0, dotIdx);
    try {
      for (SimulationVariable v : getVariableList(unitName, type)) {
        if (address.equals(v.getAddress())) {
          return true;
        }
      }
    } catch (RuntimeException ex) {
      return false;
    }
    return false;
  }

  // ------------------------- Adjustable parameters -------------------------

  /**
   * Sentinel threshold above which an adjuster bound is treated as unbounded. Adjusters default to +/-1e10, so any
   * magnitude at or beyond 1e9 is reported as {@code null} (no bound).
   */
  private static final double UNBOUNDED_THRESHOLD = 1.0e9;

  /**
   * Returns the registry of adjustable parameters (degrees of freedom) for the underlying process.
   *
   * <p>
   * The registry combines two sources:
   * </p>
   * <ul>
   * <li><strong>Writable INPUT variables</strong> &mdash; every {@link SimulationVariable} of type
   * {@link VariableType#INPUT} that is writable, with its existing bounds and default unit.</li>
   * <li><strong>Adjuster unit operations</strong> &mdash; each {@link neqsim.process.equipment.util.Adjuster} is
   * reported with the unit operation and property it actually drives ({@link AdjustableParameter#getTargetUnitName()}
   * and {@link AdjustableParameter#getTargetProperty()}). This removes the ambiguity that arises when an adjuster's
   * name does not match the variable it controls.</li>
   * </ul>
   *
   * @return an unmodifiable list of adjustable parameter descriptors
   */
  public List<AdjustableParameter> getAdjustableParameters() {
    List<AdjustableParameter> params = new ArrayList<AdjustableParameter>();
    for (String unitName : getUnitList()) {
      ProcessEquipmentInterface unit;
      try {
        unit = resolveUnit(unitName).unit;
      } catch (RuntimeException e) {
        continue;
      }
      if (unit instanceof Adjuster) {
        Adjuster adj = (Adjuster) unit;
        ProcessEquipmentInterface adjusted = adj.getAdjustedEquipment();
        String targetUnitName = adjusted == null ? null : adjusted.getName();
        String adjustedVar = emptyToNull(adj.getAdjustedVariable());
        String unitStr = adj.getAdjustedVariableUnit();
        Double lo = sanitizeBound(adj.getMinAdjustedValue());
        Double hi = sanitizeBound(adj.getMaxAdjustedValue());
        String address;
        if (targetUnitName != null && adjustedVar != null) {
          address = targetUnitName + "." + adjustedVar;
        } else {
          address = unitName;
        }
        params.add(new AdjustableParameter(unitName, address, unitStr, lo, hi, targetUnitName, adjustedVar,
            AdjustableParameter.Source.ADJUSTER));
      } else {
        List<SimulationVariable> inputs;
        try {
          inputs = getVariableList(unitName, VariableType.INPUT);
        } catch (RuntimeException e) {
          continue;
        }
        for (SimulationVariable v : inputs) {
          if (!v.isWritable()) {
            continue;
          }
          params.add(new AdjustableParameter(v.getName(), v.getAddress(), v.getDefaultUnit(), v.getMinimumValue(),
              v.getMaximumValue(), unitName, v.getName(), AdjustableParameter.Source.INPUT_VARIABLE));
        }
      }
    }
    return Collections.unmodifiableList(params);
  }

  /**
   * Returns the registry of adjustable parameters as a JSON string.
   *
   * @return JSON string {@code {schemaVersion, count, parameters:[{name, address, unit, lowerBound, upperBound,
   * targetUnitName, targetProperty, source}]}}
   */
  public String getAdjustableParametersJson() {
    List<AdjustableParameter> params = getAdjustableParameters();
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("count", params.size());
    com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
    for (AdjustableParameter p : params) {
      arr.add(p.toJsonObject());
    }
    root.add("parameters", arr);
    return root.toString();
  }

  /**
   * Creates a new {@link AgenticProcessOptimizer} bound to this automation facade. This is the recommended entry point
   * for closed-loop, ML- and agent-driven optimization over the underlying process: the optimizer drives
   * {@link #evaluate(Map, String, java.util.List)} for every trial, speaks schema-versioned JSON, and never throws.
   *
   * @return a fresh optimizer wrapping this facade
   */
  public AgenticProcessOptimizer newOptimizer() {
    return new AgenticProcessOptimizer(this);
  }

  /**
   * Converts an adjuster bound to a nullable {@link Double}, mapping sentinel "unbounded" values (magnitude at or
   * beyond {@link #UNBOUNDED_THRESHOLD}) and non-finite values to {@code null}.
   *
   * @param value the raw bound value
   * @return the bound, or {@code null} if effectively unbounded
   */
  private static Double sanitizeBound(double value) {
    if (Double.isNaN(value) || Double.isInfinite(value) || Math.abs(value) >= UNBOUNDED_THRESHOLD) {
      return null;
    }
    return Double.valueOf(value);
  }

  /**
   * Returns {@code null} for a null or empty string, otherwise the original string.
   *
   * @param s the string to check
   * @return {@code null} if empty, otherwise {@code s}
   */
  private static String emptyToNull(String s) {
    if (s == null || s.trim().isEmpty()) {
      return null;
    }
    return s;
  }

  /**
   * Returns the simple class name (equipment type) of a unit operation. Useful for discovering what kind of equipment a
   * unit is, e.g. "Compressor", "Separator", "PipeBeggsAndBrills".
   *
   * @param unitName the name of the unit operation, optionally area-qualified
   * @return the simple class name of the equipment
   * @throws IllegalArgumentException if the unit is not found
   */
  public String getEquipmentType(String unitName) {
    ResolvedUnit resolved = resolveUnit(unitName);
    return resolved.unit.getClass().getSimpleName();
  }

  /**
   * Reads the current value of a simulation variable.
   *
   * <p>
   * When backed by a {@link ProcessModel}, the address must be area-qualified: {@code "AreaName::unitName.property"} or
   * {@code "AreaName::unitName.streamPort.property"}.
   * </p>
   *
   * @param address the dot-notation address, e.g. "separator-1.gasOutStream.temperature" or
   * "Separation::separator-1.gasOutStream.temperature"
   * @param unitOfMeasure the desired unit, e.g. "C", "bara", "kg/hr". Pass null or empty for default units, which
   * {@link #getUnitWhenNoneGiven(String)} names
   * @return the variable value in the requested unit
   * @throws UnsupportedUnitException if the unit does not belong to the quantity, for example a power in bar
   * @throws IllegalArgumentException if the address cannot be resolved
   */
  public double getVariableValue(String address, String unitOfMeasure) {
    return read(address, unitOfMeasure).in(unitOfMeasure);
  }

  /**
   * Tells which unit {@link #getVariableValue(String, String)} uses when no unit is given.
   *
   * <p>
   * It can differ from {@link SimulationVariable#getDefaultUnit()}, which is the unit that is suggested for display.
   * The power of a compressor is listed in kW, but it is read in W when no unit is given.
   * </p>
   *
   * @param address the dot-notation address
   * @return the unit, or "-" for a number without unit
   * @throws IllegalArgumentException if the address cannot be read
   */
  public String getUnitWhenNoneGiven(String address) {
    return read(address, null).unitOf(null);
  }

  /**
   * A value as the equipment gives it, with the unit it is in.
   *
   * <p>
   * All reads pass through this class. The equipment is asked for one known unit, and the conversion to the requested
   * unit is done in one place, so a unit that does not fit is refused and never ignored.
   * </p>
   *
   * @param value value in {@code unit}
   * @param quantity quantity to convert with, or null when the value already is in the requested unit
   * @param unit unit of the value
   */
  private record Reading(double value, VariableQuantity quantity, String unit) {
    /**
     * Converts the value.
     *
     * @param requestedUnit requested unit, or null or empty to keep the unit
     * @return the value in the requested unit
     * @throws UnsupportedUnitException if the unit does not belong to the quantity
     */
    double in(String requestedUnit) {
      if (quantity == null || VariableQuantity.isBlank(requestedUnit)) {
        return value;
      }
      return quantity.convert(value, unit, requestedUnit);
    }

    /**
     * Names the unit that {@link #in(String)} gives.
     *
     * @param requestedUnit requested unit, or null or empty
     * @return the unit, or "-" for a number without unit
     */
    String unitOf(String requestedUnit) {
      if (!VariableQuantity.isBlank(requestedUnit)) {
        return requestedUnit;
      }
      return VariableQuantity.isBlank(unit) ? "-" : unit;
    }
  }

  /**
   * Reads a variable.
   *
   * @param address the dot-notation address
   * @param unitOfMeasure requested unit, or null or empty. Only used for a flow rate, a mole fraction and equipment
   * that converts its own values
   * @return the value with its unit
   */
  private Reading read(String address, String unitOfMeasure) {
    if (address == null || address.trim().isEmpty()) {
      throw new IllegalArgumentException("Address must not be null or empty");
    }

    // Separate area prefix if present
    String localAddress = address;
    String areaName = null;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      areaName = address.substring(0, areaSepIdx);
      localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }

    String[] parts = localAddress.split("\\.", 3);
    String unitName = parts[0];

    ProcessEquipmentInterface unit = findUnit(areaName, unitName);

    if (unit instanceof AutomationAddressable && parts.length >= 2) {
      return readAddressable((AutomationAddressable) unit, localAddress.substring(unitName.length() + 1),
          unitOfMeasure);
    }
    if (unit instanceof FieldWellNetworkProcessUnit && parts.length == 3 && "route".equals(parts[1])) {
      return new Reading(getFieldRouteProperty((FieldWellNetworkProcessUnit) unit, parts[2], unitOfMeasure), null, "-");
    }
    if (unit instanceof FieldWellNetworkProcessUnit && parts.length == 3 && "configuration".equals(parts[1])) {
      return new Reading(getFieldConfigurationProperty((FieldWellNetworkProcessUnit) unit, parts[2], unitOfMeasure),
          null, "-");
    }
    LoopedPipeNetwork addressableNetwork = getAddressableNetwork(unit);
    if (addressableNetwork != null && parts.length == 3) {
      return getNetworkProperty(addressableNetwork, parts[1], parts[2]);
    }

    if (parts.length == 2) {
      return getEquipmentProperty(unit, parts[1], unitOfMeasure);
    } else if (parts.length == 3) {
      StreamInterface stream = resolveStreamPort(unit, parts[1]);
      if (stream == null) {
        throw new IllegalArgumentException("Stream port not found: " + parts[1] + " on unit " + unitName);
      }
      return getStreamProperty(stream, parts[2], unitOfMeasure);
    } else {
      throw new IllegalArgumentException(
          "Invalid address format: " + address + ". Expected 'unitName.property' or 'unitName.port.property'");
    }
  }

  /**
   * Sets the value of a simulation input variable. Only variables with {@link VariableType#INPUT INPUT} type can be
   * set.
   *
   * <p>
   * When backed by a {@link ProcessModel}, the address must be area-qualified:
   * {@code "AreaName::Compressor.outletPressure"}.
   * </p>
   *
   * @param address the dot-notation address, e.g. "Compressor.outletPressure" or
   * "Compression::Compressor.outletPressure"
   * @param value the value to set
   * @param unitOfMeasure the unit of the provided value, e.g. "bara", "C". Pass null or empty for default units
   * @throws UnsupportedUnitException if the unit does not belong to the quantity, for example a pipe length in bar
   * @throws IllegalArgumentException if the address cannot be resolved or the variable is read-only
   */
  public void setVariableValue(String address, double value, String unitOfMeasure) {
    if (address == null || address.trim().isEmpty()) {
      throw new IllegalArgumentException("Address must not be null or empty");
    }
    if (!isWritableAddress(address) && isAddressType(address, VariableType.OUTPUT)) {
      throw new IllegalArgumentException("Variable is read-only: " + address);
    }

    // Separate area prefix if present
    String localAddress = address;
    String areaName = null;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      areaName = address.substring(0, areaSepIdx);
      localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }

    String[] parts = localAddress.split("\\.", 3);
    String unitName = parts[0];

    ProcessEquipmentInterface unit = findUnit(areaName, unitName);

    if (unit instanceof AutomationAddressable && parts.length >= 2) {
      writeAddressable((AutomationAddressable) unit, localAddress.substring(unitName.length() + 1), value,
          unitOfMeasure);
      this.dirty = true;
      return;
    }
    if (unit instanceof FieldWellNetworkProcessUnit && parts.length == 3 && "route".equals(parts[1])) {
      setFieldRouteProperty((FieldWellNetworkProcessUnit) unit, parts[2], value, unitOfMeasure);
      this.dirty = true;
      return;
    }
    if (unit instanceof FieldWellNetworkProcessUnit && parts.length == 3 && "configuration".equals(parts[1])) {
      setFieldConfigurationProperty((FieldWellNetworkProcessUnit) unit, parts[2], value, unitOfMeasure);
      this.dirty = true;
      return;
    }
    LoopedPipeNetwork addressableNetwork = getAddressableNetwork(unit);
    if (addressableNetwork != null && parts.length == 3) {
      setNetworkProperty(addressableNetwork, parts[1], parts[2], value, unitOfMeasure);
      this.dirty = true;
      return;
    }

    if (parts.length == 2) {
      setEquipmentProperty(unit, parts[1], value, unitOfMeasure);
    } else if (parts.length == 3) {
      StreamInterface stream = resolveStreamPort(unit, parts[1]);
      if (stream == null) {
        throw new IllegalArgumentException("Stream port not found: " + parts[1] + " on unit " + unitName);
      }
      setStreamProperty(stream, parts[2], value, unitOfMeasure);
    } else {
      throw new IllegalArgumentException(
          "Invalid address format: " + address + ". Expected 'unitName.property' or 'unitName.port.property'");
    }
    this.dirty = true;
  }

  // ========================== Private helpers ==========================

  /**
   * Reads a variable of a unit that publishes its own addresses. Such a unit can ignore the requested unit, so the
   * value is read in the unit of its variable list and converted here.
   *
   * @param unit the unit
   * @param property property part of the address
   * @param unitOfMeasure requested unit, or null or empty
   * @return the value with its unit
   */
  private Reading readAddressable(AutomationAddressable unit, String property, String unitOfMeasure) {
    String listedUnit = getListedUnit(unit, property);
    VariableQuantity quantity = listedQuantity(property, listedUnit);
    if (VariableQuantity.isBlank(unitOfMeasure) || quantity == null) {
      // Without a request the unit answers in its listed unit
      return new Reading(unit.getAutomationValue(property, unitOfMeasure), quantity, listedUnit);
    }
    return new Reading(unit.getAutomationValue(property, listedUnit), quantity, listedUnit);
  }

  /**
   * Writes a variable of a unit that publishes its own addresses, in the unit of its variable list.
   *
   * @param unit the unit
   * @param property property part of the address
   * @param value value to set
   * @param unitOfMeasure unit of the value, or null or empty
   */
  private void writeAddressable(AutomationAddressable unit, String property, double value, String unitOfMeasure) {
    String listedUnit = getListedUnit(unit, property);
    VariableQuantity quantity = listedQuantity(property, listedUnit);
    if (VariableQuantity.isBlank(unitOfMeasure) || quantity == null) {
      unit.setAutomationValue(property, value, unitOfMeasure);
    } else {
      unit.setAutomationValue(property, quantity.convert(value, unitOfMeasure, listedUnit), listedUnit);
    }
  }

  /**
   * Finds the quantity of a variable from its listed unit. A pressure margin is a difference, so it has no gauge
   * offset.
   *
   * @param property property part of the address
   * @param listedUnit unit from the variable list, may be null
   * @return the quantity, or null when it is not known
   */
  private static VariableQuantity listedQuantity(String property, String listedUnit) {
    VariableQuantity quantity = VariableQuantity.ofUnit(listedUnit);
    boolean difference = quantity == VariableQuantity.PRESSURE && property.endsWith("Margin");
    return difference ? VariableQuantity.PRESSURE_DROP : quantity;
  }

  /**
   * Finds the unit in the variable list of a unit that publishes its own addresses.
   *
   * @param unit the unit
   * @param property property part of the address
   * @return the listed unit, or null when the property is not listed
   */
  private String getListedUnit(AutomationAddressable unit, String property) {
    for (SimulationVariable variable : unit.getAutomationVariables("unit")) {
      if (variable.getAddress().equals("unit." + property)) {
        return variable.getDefaultUnit();
      }
    }
    return null;
  }

  /**
   * Converts a value that is about to be set to the unit that the equipment takes.
   *
   * @param value value to set
   * @param uom unit of the value, or null or empty when it already is in {@code equipmentUnit}
   * @param quantity quantity of the variable
   * @param equipmentUnit unit that the equipment takes
   * @return the value in {@code equipmentUnit}
   * @throws UnsupportedUnitException if the unit does not belong to the quantity
   */
  private static double toEquipmentUnit(double value, String uom, VariableQuantity quantity, String equipmentUnit) {
    return VariableQuantity.isBlank(uom) ? value : quantity.convert(value, uom, equipmentUnit);
  }

  /**
   * Reads a flow rate. The fluid converts it, because volume and molar units need its density and molar mass.
   *
   * @param stream the stream
   * @param uom requested unit, or null or empty for kg/hr
   * @return the flow rate in the requested unit
   * @throws UnsupportedUnitException if the unit is not a flow unit
   */
  private static Reading readFlowRate(StreamInterface stream, String uom) {
    String unit = VariableQuantity.isBlank(uom) ? "kg/hr" : uom.trim();
    try {
      return new Reading(stream.getFlowRate(unit), null, unit);
    } catch (RuntimeException failure) {
      throw explainFlowUnit(failure, unit);
    }
  }

  /**
   * Sets a flow rate.
   *
   * @param stream the stream
   * @param value flow rate
   * @param uom unit of the value, or null or empty for kg/hr
   * @throws UnsupportedUnitException if the unit is not a flow unit
   */
  private static void writeFlowRate(Stream stream, double value, String uom) {
    String unit = VariableQuantity.isBlank(uom) ? "kg/hr" : uom.trim();
    try {
      stream.setFlowRate(value, unit);
    } catch (RuntimeException failure) {
      throw explainFlowUnit(failure, unit);
    }
  }

  /**
   * Gives a refused flow unit the same error type as other refused units. Other errors are passed on.
   *
   * @param failure error from the fluid
   * @param unit requested unit
   * @return the error to throw
   */
  private static RuntimeException explainFlowUnit(RuntimeException failure, String unit) {
    String reason = String.valueOf(failure.getMessage());
    if (!reason.contains("not supported")) {
      return failure;
    }
    int list = reason.indexOf("Supported units: ");
    return new UnsupportedUnitException("Unit '" + unit + "' is not a flow unit. Use "
        + (list < 0 ? "for example kg/hr, MSm3/day or m3/hr" : reason.substring(list + "Supported units: ".length())),
        failure);
  }

  /**
   * Holds a resolved unit and its address prefix for variable naming.
   */
  private static class ResolvedUnit {
    final ProcessEquipmentInterface unit;
    final String addressPrefix;

    ResolvedUnit(ProcessEquipmentInterface unit, String addressPrefix) {
      this.unit = unit;
      this.addressPrefix = addressPrefix;
    }
  }

  /**
   * Resolves a unit name (optionally area-qualified) to the equipment and its address prefix.
   *
   * @param unitName the unit name, optionally with area prefix "AreaName::UnitName"
   * @return the resolved unit and address prefix
   * @throws IllegalArgumentException if the unit is not found
   */
  private ResolvedUnit resolveUnit(String unitName) {
    int areaSepIdx = unitName.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      String areaName = unitName.substring(0, areaSepIdx);
      String localName = unitName.substring(areaSepIdx + AREA_SEPARATOR.length());
      ProcessEquipmentInterface unit = findUnit(areaName, localName);
      return new ResolvedUnit(unit, areaName + AREA_SEPARATOR + localName);
    }

    ProcessEquipmentInterface unit = findUnit(null, unitName);
    return new ResolvedUnit(unit, unitName);
  }

  /**
   * Finds a unit by name, optionally scoped to a specific area.
   *
   * @param areaName the area name, or null to search the single ProcessSystem (or all areas)
   * @param unitName the unit name
   * @return the equipment
   * @throws IllegalArgumentException if the unit is not found
   */
  private ProcessEquipmentInterface findUnit(String areaName, String unitName) {
    // Check if the address is an IEC 81346 reference designation (starts with = or -)
    if (unitName != null && (unitName.startsWith("=") || unitName.startsWith("-"))) {
      ProcessEquipmentInterface found = findByReferenceDesignation(areaName, unitName);
      if (found != null) {
        return found;
      }
    }

    if (processModel != null) {
      if (areaName != null) {
        ProcessSystem area = processModel.get(areaName);
        if (area == null) {
          // Accept other case and spacing
          List<String> areaNames = processModel.getProcessSystemNames();
          String corrected = diagnostics.autoCorrectName(areaName, areaNames);
          if (corrected != null) {
            area = processModel.get(corrected);
          }
          if (area == null) {
            List<String> suggestions = diagnostics.findClosestNames(areaName, areaNames, 3);
            throw new IllegalArgumentException(
                "Area not found: " + areaName + (suggestions.isEmpty() ? "" : ". Did you mean: " + suggestions + "?"));
          }
        }
        ProcessEquipmentInterface unit = area.getUnit(unitName);
        if (unit == null) {
          // Accept other case and spacing
          List<String> unitNames = getPlainUnitNames(area);
          String corrected = diagnostics.autoCorrectName(unitName, unitNames);
          if (corrected != null) {
            unit = area.getUnit(corrected);
          }
          if (unit == null) {
            List<String> suggestions = diagnostics.findClosestNames(unitName, unitNames, 3);
            throw new IllegalArgumentException("Unit not found: " + unitName + " in area " + areaName
                + (suggestions.isEmpty() ? "" : ". Did you mean: " + suggestions + "?"));
          }
        }
        return unit;
      }
      // Search all areas
      for (String name : processModel.getProcessSystemNames()) {
        ProcessSystem area = processModel.get(name);
        ProcessEquipmentInterface unit = area.getUnit(unitName);
        if (unit != null) {
          return unit;
        }
      }
      // Accept other case and spacing
      List<String> allNames = new ArrayList<String>();
      for (String name : processModel.getProcessSystemNames()) {
        allNames.addAll(getPlainUnitNames(processModel.get(name)));
      }
      String corrected = diagnostics.autoCorrectName(unitName, allNames);
      if (corrected != null) {
        for (String name : processModel.getProcessSystemNames()) {
          ProcessEquipmentInterface u = processModel.get(name).getUnit(corrected);
          if (u != null) {
            return u;
          }
        }
      }
      List<String> suggestions = diagnostics.findClosestNames(unitName, allNames, 3);
      throw new IllegalArgumentException("Unit not found in any area: " + unitName
          + (suggestions.isEmpty() ? "" : ". Did you mean: " + suggestions + "?"));
    }

    // Single ProcessSystem mode
    ProcessEquipmentInterface unit = processSystem.getUnit(unitName);
    if (unit == null) {
      // Accept other case and spacing
      List<String> unitNames = getPlainUnitNames(processSystem);
      String corrected = diagnostics.autoCorrectName(unitName, unitNames);
      if (corrected != null) {
        unit = processSystem.getUnit(corrected);
      }
      if (unit == null) {
        List<String> suggestions = diagnostics.findClosestNames(unitName, unitNames, 3);
        throw new IllegalArgumentException(
            "Unit not found: " + unitName + (suggestions.isEmpty() ? "" : ". Did you mean: " + suggestions + "?"));
      }
    }
    return unit;
  }

  /**
   * Gets plain (non-area-qualified) unit names from a ProcessSystem.
   *
   * @param ps the process system
   * @return list of unit names
   */
  private List<String> getPlainUnitNames(ProcessSystem ps) {
    List<ProcessEquipmentInterface> units = ps.getUnitOperations();
    List<String> names = new ArrayList<String>(units.size());
    for (ProcessEquipmentInterface u : units) {
      names.add(u.getName());
    }
    return names;
  }

  /**
   * Finds a unit by its IEC 81346 reference designation string.
   *
   * <p>
   * Searches all equipment in the relevant process system(s) for a matching reference designation. This enables
   * addressing equipment by their IEC 81346 codes, e.g. "=A1-B1" or "-K2".
   * </p>
   *
   * @param areaName the area name to search within (null to search all)
   * @param refDesString the reference designation string to match
   * @return the matching equipment, or null if not found
   */
  private ProcessEquipmentInterface findByReferenceDesignation(String areaName, String refDesString) {
    if (processModel != null) {
      if (areaName != null) {
        ProcessSystem area = processModel.get(areaName);
        if (area != null) {
          return searchByRefDes(area, refDesString);
        }
      }
      for (String name : processModel.getProcessSystemNames()) {
        ProcessEquipmentInterface found = searchByRefDes(processModel.get(name), refDesString);
        if (found != null) {
          return found;
        }
      }
      return null;
    }
    return searchByRefDes(processSystem, refDesString);
  }

  /**
   * Searches a process system for equipment matching a reference designation string.
   *
   * @param ps the process system to search
   * @param refDesString the reference designation to match
   * @return the matching equipment, or null if not found
   */
  private ProcessEquipmentInterface searchByRefDes(ProcessSystem ps, String refDesString) {
    for (ProcessEquipmentInterface unit : ps.getUnitOperations()) {
      String unitRefDes = unit.getReferenceDesignationString();
      if (unitRefDes != null && !unitRefDes.isEmpty() && unitRefDes.equals(refDesString)) {
        return unit;
      }
    }
    return null;
  }

  /**
   * Builds the list of variables exposed by a unit operation.
   *
   * @param unitName the unit name (used as address prefix)
   * @param unit the unit operation
   * @return list of variables
   */
  private List<SimulationVariable> buildVariableList(String unitName, ProcessEquipmentInterface unit) {
    List<SimulationVariable> vars = new ArrayList<SimulationVariable>();
    boolean handledOutlets = false;

    if (unit instanceof AutomationAddressable) {
      return enrichVariableMetadata(((AutomationAddressable) unit).getAutomationVariables(unitName));
    }

    LoopedPipeNetwork addressableNetwork = getAddressableNetwork(unit);
    if (addressableNetwork != null) {
      List<SimulationVariable> networkVariables = buildNetworkVariableList(unitName, addressableNetwork);
      if (unit instanceof FieldWellNetworkProcessUnit) {
        FieldWellNetworkProcessUnit fieldUnit = (FieldWellNetworkProcessUnit) unit;
        for (String selectorName : fieldUnit.getExclusiveRouteSelectorNames()) {
          networkVariables.add(new SimulationVariable(unitName + ".route." + selectorName + ".selection",
              "route." + selectorName + ".selection", VariableType.INPUT, "-",
              "Exclusive route index; provenance: " + fieldUnit.getExclusiveRouteProvenance(selectorName)).withBounds(
                  Double.valueOf(0.0), Double.valueOf(fieldUnit.getExclusiveRouteEdges(selectorName).size() - 1.0)));
        }
        for (String selectorName : fieldUnit.getRouteConfigurationSelectorNames()) {
          networkVariables.add(new SimulationVariable(unitName + ".configuration." + selectorName + ".selection",
              "configuration." + selectorName + ".selection", VariableType.INPUT, "-",
              "Route configuration index; options: " + fieldUnit.getRouteConfigurationNames(selectorName)
                  + "; provenance: " + fieldUnit.getRouteConfigurationProvenance(selectorName))
              .withBounds(Double.valueOf(0.0),
                  Double.valueOf(fieldUnit.getRouteConfigurationNames(selectorName).size() - 1.0)));
        }
      }
      return enrichVariableMetadata(networkVariables);
    }

    // Universal equipment-level outputs
    vars.add(new SimulationVariable(unitName + ".temperature", "temperature", VariableType.OUTPUT, "K",
        "Equipment temperature"));
    vars.add(
        new SimulationVariable(unitName + ".pressure", "pressure", VariableType.OUTPUT, "bara", "Equipment pressure"));

    // Stream-specific variables
    if (unit instanceof StreamInterface) {
      addStreamVariables(vars, unitName, (StreamInterface) unit, true);
      handledOutlets = true;
    }

    // Separator family (ThreePhaseSeparator before Separator since it extends Separator)
    if (unit instanceof ThreePhaseSeparator) {
      addStreamOutputVariables(vars, unitName + ".gasOutStream", ((ThreePhaseSeparator) unit).getGasOutStream());
      addStreamOutputVariables(vars, unitName + ".oilOutStream", ((ThreePhaseSeparator) unit).getOilOutStream());
      addStreamOutputVariables(vars, unitName + ".waterOutStream", ((ThreePhaseSeparator) unit).getWaterOutStream());
      handledOutlets = true;
    } else if (unit instanceof Separator) {
      addStreamOutputVariables(vars, unitName + ".gasOutStream", ((Separator) unit).getGasOutStream());
      addStreamOutputVariables(vars, unitName + ".liquidOutStream", ((Separator) unit).getLiquidOutStream());
      handledOutlets = true;
    }

    // Tank (gas/liquid outlets like separator)
    if (unit instanceof Tank) {
      vars.add(new SimulationVariable(unitName + ".liquidLevel", "liquidLevel", VariableType.OUTPUT, "",
          "Tank liquid level"));
      vars.add(new SimulationVariable(unitName + ".volume", "volume", VariableType.INPUT, "m3", "Tank volume"));
      try {
        addStreamOutputVariables(vars, unitName + ".gasOutStream",
            (StreamInterface) unit.getClass().getMethod("getGasOutStream").invoke(unit));
        addStreamOutputVariables(vars, unitName + ".liquidOutStream",
            (StreamInterface) unit.getClass().getMethod("getLiquidOutStream").invoke(unit));
        handledOutlets = true;
      } catch (Exception e) {
        // Tank may not have gas/liquid split
      }
    }

    // Expander (extends Compressor, check before Compressor)
    if (unit instanceof Expander) {
      vars.add(new SimulationVariable(unitName + ".outletPressure", "outletPressure", VariableType.INPUT, "bara",
          "Expander outlet pressure"));
      vars.add(new SimulationVariable(unitName + ".isentropicEfficiency", "isentropicEfficiency", VariableType.INPUT,
          "", "Isentropic efficiency (fraction)"));
      vars.add(new SimulationVariable(unitName + ".polytropicEfficiency", "polytropicEfficiency", VariableType.INPUT,
          "", "Polytropic efficiency (fraction)"));
      vars.add(
          new SimulationVariable(unitName + ".power", "power", VariableType.OUTPUT, "kW", "Expander power output"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // CompressorTrain (check before Compressor since it doesn't extend Compressor)
    if (unit instanceof CompressorTrain) {
      vars.add(new SimulationVariable(unitName + ".power", "power", VariableType.OUTPUT, "kW",
          "Compressor train total power"));
      vars.add(new SimulationVariable(unitName + ".polytropicEfficiency", "polytropicEfficiency", VariableType.OUTPUT,
          "", "Overall polytropic efficiency"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Compressor (not Expander)
    if (unit instanceof Compressor && !(unit instanceof Expander)) {
      vars.add(new SimulationVariable(unitName + ".outletPressure", "outletPressure", VariableType.INPUT, "bara",
          "Compressor outlet pressure"));
      vars.add(new SimulationVariable(unitName + ".polytropicEfficiency", "polytropicEfficiency", VariableType.INPUT,
          "", "Polytropic efficiency (fraction)"));
      vars.add(new SimulationVariable(unitName + ".isentropicEfficiency", "isentropicEfficiency", VariableType.INPUT,
          "", "Isentropic efficiency (fraction)"));
      vars.add(new SimulationVariable(unitName + ".power", "power", VariableType.OUTPUT, "kW",
          "Compressor power consumption"));
      vars.add(new SimulationVariable(unitName + ".speed", "speed", VariableType.INPUT, "rpm", "Compressor speed"));
      vars.add(new SimulationVariable(unitName + ".polytropicHead", "polytropicHead", VariableType.OUTPUT, "kJ/kg",
          "Polytropic head"));
      vars.add(new SimulationVariable(unitName + ".compressionRatio", "compressionRatio", VariableType.OUTPUT, "",
          "Compression ratio"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Pump
    if (unit instanceof Pump) {
      vars.add(new SimulationVariable(unitName + ".outletPressure", "outletPressure", VariableType.INPUT, "bara",
          "Pump outlet pressure"));
      vars.add(
          new SimulationVariable(unitName + ".power", "power", VariableType.OUTPUT, "kW", "Pump power consumption"));
      vars.add(new SimulationVariable(unitName + ".isentropicEfficiency", "isentropicEfficiency", VariableType.INPUT,
          "", "Isentropic efficiency (fraction)"));
      vars.add(new SimulationVariable(unitName + ".speed", "speed", VariableType.INPUT, "rpm", "Pump speed"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Heat exchanger (HeatExchanger extends Heater, so check BEFORE Heater)
    if (unit instanceof HeatExchanger && !(unit instanceof Cooler)) {
      vars.add(new SimulationVariable(unitName + ".UAvalue", "UAvalue", VariableType.INPUT, "W/K",
          "Overall heat transfer coefficient times area"));
      vars.add(new SimulationVariable(unitName + ".duty", "duty", VariableType.OUTPUT, "W", "Heat exchanger duty"));
      vars.add(new SimulationVariable(unitName + ".thermalEffectiveness", "thermalEffectiveness", VariableType.OUTPUT,
          "", "Thermal effectiveness"));
      handledOutlets = true;
    }

    // Cooler
    if (unit instanceof Cooler) {
      vars.add(new SimulationVariable(unitName + ".outletTemperature", "outletTemperature", VariableType.INPUT, "C",
          "Cooler outlet temperature"));
      vars.add(new SimulationVariable(unitName + ".duty", "duty", VariableType.OUTPUT, "W", "Cooler duty"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Heater (not Cooler and not HeatExchanger)
    if (unit instanceof Heater && !(unit instanceof Cooler) && !(unit instanceof HeatExchanger)) {
      vars.add(new SimulationVariable(unitName + ".outletTemperature", "outletTemperature", VariableType.INPUT, "C",
          "Heater outlet temperature"));
      vars.add(new SimulationVariable(unitName + ".duty", "duty", VariableType.OUTPUT, "W", "Heater duty"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Valve
    if (unit instanceof ThrottlingValve) {
      vars.add(new SimulationVariable(unitName + ".outletPressure", "outletPressure", VariableType.INPUT, "bara",
          "Valve outlet pressure"));
      vars.add(new SimulationVariable(unitName + ".Cv", "Cv", VariableType.INPUT, "", "Valve flow coefficient"));
      vars.add(new SimulationVariable(unitName + ".percentValveOpening", "percentValveOpening", VariableType.INPUT, "%",
          "Valve opening percentage"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Pipeline (AdiabaticPipe, PipeBeggsAndBrills, etc.)
    if (unit instanceof Pipeline) {
      vars.add(new SimulationVariable(unitName + ".length", "length", VariableType.INPUT, "m", "Pipe length"));
      vars.add(
          new SimulationVariable(unitName + ".diameter", "diameter", VariableType.INPUT, "m", "Pipe inner diameter"));
      vars.add(new SimulationVariable(unitName + ".pipeWallRoughness", "pipeWallRoughness", VariableType.INPUT, "m",
          "Pipe wall roughness"));
      vars.add(new SimulationVariable(unitName + ".wallThickness", "wallThickness", VariableType.INPUT, "m",
          "Pipe wall thickness"));
      vars.add(new SimulationVariable(unitName + ".elevation", "elevation", VariableType.INPUT, "m",
          "Pipe elevation change from inlet to outlet"));
      vars.add(new SimulationVariable(unitName + ".pressureDrop", "pressureDrop", VariableType.OUTPUT, "bara",
          "Pressure drop across pipe"));
      if (unit instanceof WaterHammerPipe) {
        vars.add(new SimulationVariable(unitName + ".valveOpening", "valveOpening", VariableType.INPUT, "",
            "Water-hammer valve opening fraction"));
        vars.add(new SimulationVariable(unitName + ".valveOpeningPercent", "valveOpeningPercent", VariableType.INPUT,
            "%", "Water-hammer valve opening percentage"));
        vars.add(new SimulationVariable(unitName + ".waveSpeed", "waveSpeed", VariableType.INPUT, "m/s",
            "Acoustic wave speed override or calculated value"));
        vars.add(new SimulationVariable(unitName + ".numberOfNodes", "numberOfNodes", VariableType.INPUT, "",
            "Water-hammer computational node count"));
        vars.add(new SimulationVariable(unitName + ".courantNumber", "courantNumber", VariableType.INPUT, "",
            "Courant number for stable transient time steps"));
        vars.add(new SimulationVariable(unitName + ".maxStableTimeStep", "maxStableTimeStep", VariableType.OUTPUT, "s",
            "Maximum stable time step from the Courant limit"));
        vars.add(new SimulationVariable(unitName + ".waveRoundTripTime", "waveRoundTripTime", VariableType.OUTPUT, "s",
            "Pipe acoustic wave round-trip time"));
        vars.add(new SimulationVariable(unitName + ".maxPressure", "maxPressure", VariableType.OUTPUT, "bara",
            "Maximum pressure envelope during transient"));
        vars.add(new SimulationVariable(unitName + ".minPressure", "minPressure", VariableType.OUTPUT, "bara",
            "Minimum pressure envelope during transient"));
      }
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Ejector
    if (unit instanceof Ejector) {
      vars.add(new SimulationVariable(unitName + ".dischargePressure", "dischargePressure", VariableType.INPUT, "bara",
          "Ejector discharge pressure"));
      vars.add(new SimulationVariable(unitName + ".entrainmentRatio", "entrainmentRatio", VariableType.OUTPUT, "",
          "Ejector entrainment ratio"));
      vars.add(new SimulationVariable(unitName + ".efficiencyIsentropic", "efficiencyIsentropic", VariableType.INPUT,
          "", "Isentropic efficiency"));
      handledOutlets = true;
    }

    // Gibbs reactor (and other TwoPortEquipment reactors)
    if (unit instanceof GibbsReactor) {
      vars.add(new SimulationVariable(unitName + ".power", "power", VariableType.OUTPUT, "kW",
          "Reactor power (heat of reaction)"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Distillation column
    if (unit instanceof DistillationColumn) {
      vars.add(new SimulationVariable(unitName + ".condenserRefluxRatio", "condenserRefluxRatio", VariableType.INPUT,
          "", "Condenser reflux ratio"));
      DistillationColumn column = (DistillationColumn) unit;
      if (column.hasReboiler()) {
        vars.add(new SimulationVariable(unitName + ".reboilerTemperature", "reboilerTemperature", VariableType.INPUT,
            "K", "Reboiler temperature"));
        vars.add(new SimulationVariable(unitName + ".reboilerDuty", "reboilerDuty", VariableType.OUTPUT, "W",
            "Heat added in the reboiler"));
      }
      if (column.hasCondenser()) {
        vars.add(new SimulationVariable(unitName + ".condenserTemperature", "condenserTemperature", VariableType.INPUT,
            "K", "Condenser temperature, only without a reflux ratio"));
        vars.add(new SimulationVariable(unitName + ".condenserDuty", "condenserDuty", VariableType.OUTPUT, "W",
            "Heat added in the condenser, negative for cooling"));
      }
      handledOutlets = true;
    }

    // Recycle
    if (unit instanceof Recycle) {
      vars.add(new SimulationVariable(unitName + ".errorTemperature", "errorTemperature", VariableType.OUTPUT, "",
          "Temperature convergence error"));
      vars.add(new SimulationVariable(unitName + ".errorFlow", "errorFlow", VariableType.OUTPUT, "",
          "Flow rate convergence error"));
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Component splitter
    if (unit instanceof ComponentSplitter) {
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Mixer — output only
    if (unit instanceof Mixer) {
      addOutletStreamVariables(vars, unitName, unit);
      handledOutlets = true;
    }

    // Splitter — routing split factors are settable INPUTs (bounded 0-1); outlet streams
    // are outputs. The split factors are the routing decision variables an optimizer can
    // adjust to redistribute flow between branches.
    if (unit instanceof Splitter && !(unit instanceof ComponentSplitter)) {
      List<StreamInterface> splitStreams = unit.getOutletStreams();
      for (int i = 0; i < splitStreams.size(); i++) {
        vars.add(new SimulationVariable(unitName + ".splitFactor_" + i, "splitFactor_" + i, VariableType.INPUT, "",
            "Fraction of feed routed to outlet " + i + " (0-1, renormalised across outlets)")
            .withBounds(Double.valueOf(0.0), Double.valueOf(1.0)));
        addStreamOutputVariables(vars, unitName + ".splitStream_" + i, splitStreams.get(i));
      }
      handledOutlets = true;
    }

    // Generic fallback for any TwoPortEquipment not yet handled
    if (!handledOutlets && unit instanceof TwoPortEquipment) {
      addOutletStreamVariables(vars, unitName, unit);
    }

    return enrichVariableMetadata(vars);
  }

  /**
   * Build stable internal-node and edge variables for a looped network.
   *
   * @param unitName address prefix
   * @param network network
   * @return variables
   */
  private List<SimulationVariable> buildNetworkVariableList(String unitName, LoopedPipeNetwork network) {
    List<SimulationVariable> vars = new ArrayList<SimulationVariable>();
    for (String nodeName : network.getNodeNames()) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(nodeName);
      vars.add(new SimulationVariable(unitName + ".node." + nodeName + ".pressure", "node." + nodeName + ".pressure",
          VariableType.OUTPUT, "bara", "Solved network node pressure"));
      vars.add(new SimulationVariable(unitName + ".node." + nodeName + ".temperature",
          "node." + nodeName + ".temperature", VariableType.OUTPUT, "K", "Solved network node temperature"));
      if (node.getType() == LoopedPipeNetwork.NodeType.SOURCE) {
        vars.add(new SimulationVariable(unitName + ".source." + nodeName + ".rate", "source." + nodeName + ".rate",
            VariableType.INPUT, "kg/hr", "Source mass-rate decision").withBounds(Double.valueOf(0.0), null));
        vars.add(
            new SimulationVariable(unitName + ".source." + nodeName + ".pressure", "source." + nodeName + ".pressure",
                VariableType.INPUT, "bara", "Source pressure decision").withBounds(Double.valueOf(0.01), null));
      } else if (node.getType() == LoopedPipeNetwork.NodeType.SINK) {
        vars.add(
            new SimulationVariable(unitName + ".sink." + nodeName + ".nomination", "sink." + nodeName + ".nomination",
                VariableType.INPUT, "kg/hr", "Sink mass nomination").withBounds(Double.valueOf(0.0), null));
        if (node.isPressureFixed()) {
          vars.add(new SimulationVariable(unitName + ".sink." + nodeName + ".pressure",
              "sink." + nodeName + ".pressure", VariableType.INPUT, "bara", "Fixed sink delivery-pressure decision")
              .withBounds(Double.valueOf(0.01), null));
        }
      }
    }

    for (String edgeName : network.getPipeNames()) {
      LoopedPipeNetwork.NetworkPipe edge = network.getPipe(edgeName);
      vars.add(new SimulationVariable(unitName + ".edge." + edgeName + ".flowRate", "edge." + edgeName + ".flowRate",
          VariableType.OUTPUT, "kg/hr", "Solved edge mass flow"));
      vars.add(new SimulationVariable(unitName + ".edge." + edgeName + ".pressureDrop",
          "edge." + edgeName + ".pressureDrop", VariableType.OUTPUT, "bar", "Signed edge pressure loss"));
      vars.add(new SimulationVariable(unitName + ".edge." + edgeName + ".availability",
          "edge." + edgeName + ".availability", VariableType.INPUT, "-", "Edge availability or derating fraction")
          .withBounds(Double.valueOf(0.0), Double.valueOf(1.0)));

      if (edge.getElementType() == LoopedPipeNetwork.NetworkElementType.CHOKE) {
        vars.add(new SimulationVariable(unitName + ".choke." + edgeName + ".opening", "choke." + edgeName + ".opening",
            VariableType.INPUT, "%", "Choke opening").withBounds(Double.valueOf(0.0), Double.valueOf(100.0)));
      } else if (edge.getElementType() == LoopedPipeNetwork.NetworkElementType.REGULATOR) {
        vars.add(new SimulationVariable(unitName + ".regulator." + edgeName + ".setPoint",
            "regulator." + edgeName + ".setPoint", VariableType.INPUT, "bara", "Regulator absolute-pressure set point")
            .withBounds(Double.valueOf(0.01), null));
      } else if (edge.getElementType() == LoopedPipeNetwork.NetworkElementType.COMPRESSOR) {
        vars.add(
            new SimulationVariable(unitName + ".compressor." + edgeName + ".speed", "compressor." + edgeName + ".speed",
                VariableType.INPUT, "rpm", "Compressor speed").withBounds(Double.valueOf(0.0), null));
        vars.add(new SimulationVariable(unitName + ".compressor." + edgeName + ".power",
            "compressor." + edgeName + ".power", VariableType.OUTPUT, "kW", "Calculated compressor power"));
      } else if (edge.getElementType() == LoopedPipeNetwork.NetworkElementType.PUMP) {
        vars.add(new SimulationVariable(unitName + ".pump." + edgeName + ".speed", "pump." + edgeName + ".speed",
            VariableType.INPUT, "rpm", "Pump speed").withBounds(Double.valueOf(0.0), null));
        vars.add(new SimulationVariable(unitName + ".pump." + edgeName + ".power", "pump." + edgeName + ".power",
            VariableType.OUTPUT, "kW", "Calculated pump shaft power"));
      }
    }
    return vars;
  }

  /**
   * Resolve an equipment item whose public automation surface is a looped network.
   *
   * @param unit process equipment candidate
   * @return directly owned or field-coupler-wrapped network, otherwise {@code null}
   */
  private LoopedPipeNetwork getAddressableNetwork(ProcessEquipmentInterface unit) {
    if (unit instanceof LoopedPipeNetwork) {
      return (LoopedPipeNetwork) unit;
    }
    if (unit instanceof FieldWellNetworkProcessUnit) {
      return ((FieldWellNetworkProcessUnit) unit).getHydraulicNetwork();
    }
    return null;
  }

  /**
   * Read one field-unit exclusive route selection.
   *
   * @param unit field well/network process unit
   * @param targetAndProperty selector name and selection property
   * @param unitOfMeasure requested dimensionless unit
   * @return zero-based selected route index
   */
  private double getFieldRouteProperty(FieldWellNetworkProcessUnit unit, String targetAndProperty,
      String unitOfMeasure) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    requireDimensionlessUnit(unitOfMeasure);
    if (!"selection".equals(targetProperty[1])) {
      throw new IllegalArgumentException("Unknown field route property: " + targetProperty[1]);
    }
    return unit.getExclusiveRouteSelection(targetProperty[0]);
  }

  /**
   * Write one field-unit exclusive route selection.
   *
   * @param unit field well/network process unit
   * @param targetAndProperty selector name and selection property
   * @param value zero-based selected route index
   * @param unitOfMeasure requested dimensionless unit
   */
  private void setFieldRouteProperty(FieldWellNetworkProcessUnit unit, String targetAndProperty, double value,
      String unitOfMeasure) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    requireDimensionlessUnit(unitOfMeasure);
    if (!"selection".equals(targetProperty[1])) {
      throw new IllegalArgumentException("Unknown field route property: " + targetProperty[1]);
    }
    unit.setExclusiveRouteSelection(targetProperty[0], value);
  }

  /**
   * Read one field-unit multi-edge route configuration.
   *
   * @param unit field well/network process unit
   * @param targetAndProperty selector name and selection property
   * @param unitOfMeasure requested dimensionless unit
   * @return zero-based selected configuration index
   */
  private double getFieldConfigurationProperty(FieldWellNetworkProcessUnit unit, String targetAndProperty,
      String unitOfMeasure) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    requireDimensionlessUnit(unitOfMeasure);
    if (!"selection".equals(targetProperty[1])) {
      throw new IllegalArgumentException("Unknown field route-configuration property: " + targetProperty[1]);
    }
    return unit.getRouteConfigurationSelection(targetProperty[0]);
  }

  /**
   * Write one field-unit multi-edge route configuration.
   *
   * @param unit field well/network process unit
   * @param targetAndProperty selector name and selection property
   * @param value zero-based selected configuration index
   * @param unitOfMeasure requested dimensionless unit
   */
  private void setFieldConfigurationProperty(FieldWellNetworkProcessUnit unit, String targetAndProperty, double value,
      String unitOfMeasure) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    requireDimensionlessUnit(unitOfMeasure);
    if (!"selection".equals(targetProperty[1])) {
      throw new IllegalArgumentException("Unknown field route-configuration property: " + targetProperty[1]);
    }
    unit.setRouteConfigurationSelection(targetProperty[0], value);
  }

  /**
   * Require a dimensionless route-selector unit.
   *
   * @param unitOfMeasure requested unit
   */
  private void requireDimensionlessUnit(String unitOfMeasure) {
    if (unitOfMeasure != null && !unitOfMeasure.trim().isEmpty() && !"-".equals(unitOfMeasure)) {
      throw new UnsupportedUnitException("Exclusive route selection uses the dimensionless '-' unit");
    }
  }

  /**
   * Read an internal looped-network address.
   *
   * @param network network
   * @param group node/source/sink/edge/compressor/choke/regulator
   * @param targetAndProperty target name followed by property
   * @return value with its unit
   */
  private Reading getNetworkProperty(LoopedPipeNetwork network, String group, String targetAndProperty) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    String target = targetProperty[0];
    String property = targetProperty[1];
    if ("node".equals(group)) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(target);
      if ("pressure".equals(property)) {
        return networkPressure(node.getPressure());
      }
      if ("temperature".equals(property)) {
        return new Reading(node.getTemperature(), VariableQuantity.TEMPERATURE, "K");
      }
    } else if ("source".equals(group)) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(target);
      if ("rate".equals(property)) {
        return new Reading(-node.getDemand() * 3600.0, VariableQuantity.MASS_FLOW, "kg/hr");
      }
      if ("pressure".equals(property)) {
        return networkPressure(node.getPressure());
      }
    } else if ("sink".equals(group)) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(target);
      if (node.getType() != LoopedPipeNetwork.NodeType.SINK) {
        throw new IllegalArgumentException("Network node is not a sink: " + target);
      }
      if ("nomination".equals(property)) {
        return new Reading(node.getDemand() * 3600.0, VariableQuantity.MASS_FLOW, "kg/hr");
      }
      if ("pressure".equals(property) && node.isPressureFixed()) {
        return networkPressure(node.getPressure());
      }
    } else {
      LoopedPipeNetwork.NetworkPipe edge = network.getPipe(target);
      if ("edge".equals(group)) {
        if ("flowRate".equals(property)) {
          return new Reading(edge.getFlowRate() * 3600.0, VariableQuantity.MASS_FLOW, "kg/hr");
        }
        if ("pressureDrop".equals(property)) {
          return new Reading(edge.getHeadLoss() / 1.0e5, VariableQuantity.PRESSURE_DROP, "bar");
        }
        if ("availability".equals(property)) {
          return new Reading(edge.getAvailability(), VariableQuantity.FRACTION, "-");
        }
      } else if ("compressor".equals(group)) {
        if ("speed".equals(property)) {
          return new Reading(edge.getCompressorSpeed(), VariableQuantity.ROTATIONAL_SPEED, "rpm");
        }
        if ("power".equals(property)) {
          return new Reading(edge.getCompressorPower(), VariableQuantity.POWER, "kW");
        }
      } else if ("pump".equals(group)) {
        if ("speed".equals(property)) {
          return new Reading(edge.getPumpSpeed(), VariableQuantity.ROTATIONAL_SPEED, "rpm");
        }
        if ("power".equals(property)) {
          return new Reading(edge.getPumpPowerKW(), VariableQuantity.POWER, "kW");
        }
      } else if ("choke".equals(group) && "opening".equals(property)) {
        return new Reading(edge.getChokeOpening(), VariableQuantity.FRACTION, "%");
      } else if ("regulator".equals(group) && "setPoint".equals(property)) {
        return networkPressure(edge.getRegulatorSetPoint());
      }
    }
    throw new IllegalArgumentException("Unknown network address group/property: " + group + "." + targetAndProperty);
  }

  /**
   * Gives a network pressure in the default unit of the variable list.
   *
   * @param pascals pressure in Pa
   * @return the pressure in bara
   */
  private static Reading networkPressure(double pascals) {
    return new Reading(pascals / 1.0e5, VariableQuantity.PRESSURE, "bara");
  }

  /**
   * Write an internal looped-network input.
   *
   * @param network network
   * @param group address group
   * @param targetAndProperty target and property
   * @param value value
   * @param unit unit
   */
  private void setNetworkProperty(LoopedPipeNetwork network, String group, String targetAndProperty, double value,
      String unit) {
    String[] targetProperty = splitNetworkTargetProperty(targetAndProperty);
    String target = targetProperty[0];
    String property = targetProperty[1];
    if ("source".equals(group)) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(target);
      if ("rate".equals(property)) {
        node.setDemand(-toEquipmentUnit(value, unit, VariableQuantity.MASS_FLOW, "kg/hr") / 3600.0);
        return;
      }
      if ("pressure".equals(property)) {
        node.setPressure(toEquipmentUnit(value, unit, VariableQuantity.PRESSURE, "bara") * 1.0e5);
        return;
      }
    } else if ("sink".equals(group)) {
      LoopedPipeNetwork.NetworkNode node = network.getNode(target);
      if (node.getType() != LoopedPipeNetwork.NodeType.SINK) {
        throw new IllegalArgumentException("Network node is not a sink: " + target);
      }
      if ("nomination".equals(property)) {
        node.setDemand(toEquipmentUnit(value, unit, VariableQuantity.MASS_FLOW, "kg/hr") / 3600.0);
        return;
      }
      if ("pressure".equals(property) && node.isPressureFixed()) {
        node.setPressure(toEquipmentUnit(value, unit, VariableQuantity.PRESSURE, "bara") * 1.0e5);
        return;
      }
    } else {
      LoopedPipeNetwork.NetworkPipe edge = network.getPipe(target);
      if ("edge".equals(group) && "availability".equals(property)) {
        edge.setAvailability(toEquipmentUnit(value, unit, VariableQuantity.FRACTION, "-"));
        return;
      }
      if ("compressor".equals(group) && "speed".equals(property)) {
        edge.setCompressorSpeed(toEquipmentUnit(value, unit, VariableQuantity.ROTATIONAL_SPEED, "rpm"));
        return;
      }
      if ("pump".equals(group) && "speed".equals(property)) {
        edge.setPumpSpeed(toEquipmentUnit(value, unit, VariableQuantity.ROTATIONAL_SPEED, "rpm"));
        return;
      }
      if ("choke".equals(group) && "opening".equals(property)) {
        edge.setChokeOpening(toEquipmentUnit(value, unit, VariableQuantity.FRACTION, "%"));
        return;
      }
      if ("regulator".equals(group) && "setPoint".equals(property)) {
        edge.setRegulatorSetPoint(toEquipmentUnit(value, unit, VariableQuantity.PRESSURE, "bara") * 1.0e5);
        return;
      }
    }
    throw new IllegalArgumentException("Read-only or unknown network address: " + group + "." + targetAndProperty);
  }

  private String[] splitNetworkTargetProperty(String targetAndProperty) {
    int separator = targetAndProperty.lastIndexOf('.');
    if (separator <= 0 || separator >= targetAndProperty.length() - 1) {
      throw new IllegalArgumentException("Network address must include target and property");
    }
    return new String[] {targetAndProperty.substring(0, separator), targetAndProperty.substring(separator + 1)};
  }

  /**
   * Enriches sparse variable descriptors with metadata useful to agents.
   *
   * @param variables raw variables discovered from equipment
   * @return enriched variable descriptors
   */
  private List<SimulationVariable> enrichVariableMetadata(List<SimulationVariable> variables) {
    List<SimulationVariable> enrichedVariables = new ArrayList<SimulationVariable>();
    for (SimulationVariable variable : variables) {
      enrichedVariables.add(enrichVariableMetadata(variable));
    }
    return enrichedVariables;
  }

  /**
   * Enriches a single variable descriptor.
   *
   * @param variable raw variable descriptor
   * @return enriched variable descriptor
   */
  private SimulationVariable enrichVariableMetadata(SimulationVariable variable) {
    SimulationVariable enriched = variable.withCategory(inferVariableCategory(variable))
        .withWritableSafety(variable.getType() == VariableType.INPUT, variable.getType() == VariableType.INPUT)
        .withApplicability(inferApplicability(variable));
    String name = variable.getName();

    if ("temperature".equals(name) || "outletTemperature".equals(name)) {
      return enriched.withBounds(Double.valueOf(1.0), Double.valueOf(2000.0)).withUnitFamily("temperature");
    }
    if ("pressure".equals(name) || "outletPressure".equals(name) || "dischargePressure".equals(name)) {
      return enriched.withBounds(Double.valueOf(1.0e-6), Double.valueOf(10000.0)).withUnitFamily("pressure");
    }
    if ("flowRate".equals(name)) {
      return enriched.withBounds(Double.valueOf(0.0), null).withUnitFamily("flow");
    }
    if (name.toLowerCase().contains("efficiency")) {
      return enriched.withBounds(Double.valueOf(0.0), Double.valueOf(1.0)).withUnitFamily("fraction");
    }
    if ("percentValveOpening".equals(name)) {
      return enriched.withBounds(Double.valueOf(0.0), Double.valueOf(100.0)).withUnitFamily("fraction");
    }
    if ("Cv".equals(name) || "UAvalue".equals(name) || "speed".equals(name) || "length".equals(name)
        || "diameter".equals(name) || "pipeWallRoughness".equals(name) || "volume".equals(name)
        || "condenserRefluxRatio".equals(name)) {
      return enriched.withBounds(Double.valueOf(0.0), null);
    }
    return enriched;
  }

  /**
   * Infers a variable category from its address and property name.
   *
   * @param variable variable descriptor
   * @return category string
   */
  private String inferVariableCategory(SimulationVariable variable) {
    String address = variable.getAddress();
    String name = variable.getName();
    if (address.contains("Stream")) {
      return "stream";
    }
    if (name.toLowerCase().contains("efficiency") || "power".equals(name) || "duty".equals(name)) {
      return "performance";
    }
    if ("length".equals(name) || "diameter".equals(name) || "volume".equals(name) || "pipeWallRoughness".equals(name)) {
      return "geometry";
    }
    return variable.getType() == VariableType.INPUT ? "equipment_input" : "equipment_output";
  }

  /**
   * Infers an applicability note for a variable.
   *
   * @param variable variable descriptor
   * @return applicability note
   */
  private String inferApplicability(SimulationVariable variable) {
    if (variable.getAddress().contains("gasOutStream")) {
      return "Available for equipment with a gas outlet stream";
    }
    if (variable.getAddress().contains("liquidOutStream")) {
      return "Available for equipment with a liquid outlet stream";
    }
    if (variable.getAddress().contains("outletStream")) {
      return "Available for equipment with a single outlet stream";
    }
    if (variable.getType() == VariableType.INPUT) {
      return "Writable input; rerun the process after changing this value";
    }
    return "Read-only output from the latest process run";
  }

  /**
   * Adds stream variables (temperature, pressure, flowRate) with appropriate INPUT/OUTPUT type.
   *
   * @param vars the list to add to
   * @param prefix the address prefix
   * @param stream the stream
   * @param isInput whether the stream properties are settable
   */
  private void addStreamVariables(List<SimulationVariable> vars, String prefix, StreamInterface stream,
      boolean isInput) {
    VariableType inputType = isInput ? VariableType.INPUT : VariableType.OUTPUT;
    vars.add(new SimulationVariable(prefix + ".temperature", "temperature", inputType, "K", "Stream temperature"));
    vars.add(new SimulationVariable(prefix + ".pressure", "pressure", inputType, "bara", "Stream pressure"));
    vars.add(new SimulationVariable(prefix + ".flowRate", "flowRate", inputType, "kg/hr", "Stream mass flow rate"));
    vars.add(new SimulationVariable(prefix + ".density", "density", VariableType.OUTPUT, "kg/m3", "Stream density"));
    vars.add(
        new SimulationVariable(prefix + ".molarMass", "molarMass", VariableType.OUTPUT, "kg/mol", "Stream molar mass"));
  }

  /**
   * Adds read-only stream variables for an output stream.
   *
   * @param vars the list to add to
   * @param prefix the address prefix including port name
   * @param stream the stream
   */
  private void addStreamOutputVariables(List<SimulationVariable> vars, String prefix, StreamInterface stream) {
    if (stream == null) {
      return;
    }
    addStreamVariables(vars, prefix, stream, false);
  }

  /**
   * Adds outlet stream variables for single-outlet equipment.
   *
   * @param vars the list to add to
   * @param unitName the unit name
   * @param unit the equipment
   */
  private void addOutletStreamVariables(List<SimulationVariable> vars, String unitName,
      ProcessEquipmentInterface unit) {
    List<StreamInterface> outlets = unit.getOutletStreams();
    if (!outlets.isEmpty()) {
      addStreamOutputVariables(vars, unitName + ".outletStream", outlets.get(0));
    }
  }

  /**
   * Gets a property value directly from an equipment object.
   *
   * @param unit the equipment
   * @param property the property name
   * @param uom the desired unit of measure
   * @return the property value with its unit
   */
  private Reading getEquipmentProperty(ProcessEquipmentInterface unit, String property, String uom) {
    boolean hasUnit = uom != null && !uom.trim().isEmpty();

    if (property.startsWith("splitFactor_") && unit instanceof Splitter) {
      int idx = parseIndexSuffix(property, "splitFactor_");
      double[] sf = ((Splitter) unit).getSplitFactors();
      if (idx >= 0 && idx < sf.length) {
        return new Reading(sf[idx], VariableQuantity.FRACTION, "-");
      }
      throw new IllegalArgumentException("Split factor index out of range for " + unit.getName() + ": " + property);
    }

    switch (property) {
    case "temperature":
      if (unit.getFluid() == null) {
        return new Reading(Double.NaN, VariableQuantity.TEMPERATURE, "K");
      }
      return new Reading(hasUnit ? unit.getTemperature("K") : unit.getTemperature(), VariableQuantity.TEMPERATURE, "K");
    case "pressure":
      if (unit.getFluid() == null) {
        return new Reading(Double.NaN, VariableQuantity.PRESSURE, "bara");
      }
      return new Reading(hasUnit ? unit.getPressure("bara") : unit.getPressure(), VariableQuantity.PRESSURE, "bara");
    case "outletPressure":
      if (unit instanceof Compressor) {
        Compressor compressor = (Compressor) unit;
        // The compressor keeps its set point in the unit it was given in
        return new Reading(VariableQuantity.PRESSURE.convert(compressor.getOutletPressure(),
            compressor.getOutletPressureUnit(), "bara"), VariableQuantity.PRESSURE, "bara");
      }
      if (unit instanceof Pump) {
        // Unlike a compressor, a pump gives the pressure of its outlet stream, which is in bara
        return new Reading(((Pump) unit).getOutletPressure(), VariableQuantity.PRESSURE, "bara");
      }
      if (unit instanceof ThrottlingValve) {
        return new Reading(((ThrottlingValve) unit).getOutletPressure(), VariableQuantity.PRESSURE, "bara");
      }
      break;
    case "power":
      if (unit instanceof Compressor) {
        return new Reading(((Compressor) unit).getPower(), VariableQuantity.POWER, "W");
      }
      if (unit instanceof Pump) {
        return new Reading(((Pump) unit).getPower(), VariableQuantity.POWER, "W");
      }
      if (unit instanceof CompressorTrain) {
        return new Reading(((CompressorTrain) unit).getPower(), VariableQuantity.POWER, "W");
      }
      if (unit instanceof GibbsReactor) {
        return new Reading(((GibbsReactor) unit).getPower(), VariableQuantity.POWER, "W");
      }
      break;
    case "duty":
      // Heater is a superclass of HeatExchanger, so check HeatExchanger first
      if (unit instanceof HeatExchanger) {
        return new Reading(((HeatExchanger) unit).getDuty(), VariableQuantity.POWER, "W");
      }
      if (unit instanceof Heater) {
        return new Reading(((Heater) unit).getDuty(), VariableQuantity.POWER, "W");
      }
      break;
    case "polytropicEfficiency":
      if (unit instanceof Compressor) {
        return new Reading(((Compressor) unit).getPolytropicEfficiency(), VariableQuantity.FRACTION, "-");
      }
      if (unit instanceof CompressorTrain) {
        return new Reading(((CompressorTrain) unit).getPolytropicEfficiency(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "isentropicEfficiency":
      if (unit instanceof Compressor) {
        return new Reading(((Compressor) unit).getIsentropicEfficiency(), VariableQuantity.FRACTION, "-");
      }
      if (unit instanceof Pump) {
        return new Reading(((Pump) unit).getIsentropicEfficiency(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "Cv":
      if (unit instanceof ThrottlingValve) {
        return new Reading(((ThrottlingValve) unit).getCv("US"), VariableQuantity.VALVE_COEFFICIENT, "US");
      }
      break;
    case "percentValveOpening":
      if (unit instanceof ThrottlingValve) {
        return new Reading(((ThrottlingValve) unit).getPercentValveOpening(), VariableQuantity.FRACTION, "%");
      }
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getValveOpeningPercent(), VariableQuantity.FRACTION, "%");
      }
      break;
    case "valveOpening":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getValveOpening(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "valveOpeningPercent":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getValveOpeningPercent(), VariableQuantity.FRACTION, "%");
      }
      break;
    case "UAvalue":
      if (unit instanceof HeatExchanger) {
        return new Reading(((HeatExchanger) unit).getUAvalue(), VariableQuantity.HEAT_CONDUCTANCE, "W/K");
      }
      break;
    case "thermalEffectiveness":
      if (unit instanceof HeatExchanger) {
        return new Reading(((HeatExchanger) unit).getThermalEffectiveness(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "outletTemperature":
      return new Reading(unit.getOutletTemperature("K"), VariableQuantity.TEMPERATURE, "K");
    case "flowRate":
      if (unit instanceof StreamInterface) {
        return readFlowRate((StreamInterface) unit, uom);
      }
      break;
    case "density":
      if (unit instanceof StreamInterface) {
        return readDensity((StreamInterface) unit);
      }
      break;
    case "molarMass":
      if (unit instanceof StreamInterface) {
        return readMolarMass((StreamInterface) unit);
      }
      break;
    case "speed":
      if (unit instanceof Compressor) {
        return new Reading(((Compressor) unit).getSpeed(), VariableQuantity.ROTATIONAL_SPEED, "rpm");
      }
      if (unit instanceof Pump) {
        return new Reading(((Pump) unit).getSpeed(), VariableQuantity.ROTATIONAL_SPEED, "rpm");
      }
      break;
    case "polytropicHead":
      if (unit instanceof Compressor) {
        return readPolytropicHead((Compressor) unit, uom);
      }
      break;
    case "compressionRatio":
      if (unit instanceof Compressor) {
        return new Reading(((Compressor) unit).getCompressionRatio(), VariableQuantity.NUMBER, "-");
      }
      break;

    case "condenserRefluxRatio":
      if (unit instanceof DistillationColumn) {
        return new Reading(((DistillationColumn) unit).getCondenser().getRefluxRatio(), VariableQuantity.NUMBER, "-");
      }
      break;
    case "reboilerDuty":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasReboiler()) {
        return new Reading(((DistillationColumn) unit).getReboiler().getDuty("W"), VariableQuantity.POWER, "W");
      }
      break;
    case "condenserDuty":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasCondenser()) {
        return new Reading(((DistillationColumn) unit).getCondenser().getDuty("W"), VariableQuantity.POWER, "W");
      }
      break;
    case "reboilerTemperature":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasReboiler()) {
        return new Reading(((DistillationColumn) unit).getReboiler().getTemperature(), VariableQuantity.TEMPERATURE,
            "K");
      }
      break;
    case "condenserTemperature":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasCondenser()) {
        return new Reading(((DistillationColumn) unit).getCondenser().getTemperature(), VariableQuantity.TEMPERATURE,
            "K");
      }
      break;
    case "length":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getLength(), VariableQuantity.LENGTH, "m");
      }
      break;
    case "diameter":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getDiameter(), VariableQuantity.LENGTH, "m");
      }
      break;
    case "pipeWallRoughness":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getPipeWallRoughness(), VariableQuantity.LENGTH, "m");
      }
      break;
    case "wallThickness":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getWallThickness(), VariableQuantity.LENGTH, "m");
      }
      break;
    case "elevation":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getElevation(), VariableQuantity.LENGTH, "m");
      }
      break;
    case "pressureDrop":
      if (unit instanceof Pipeline) {
        return new Reading(((Pipeline) unit).getPressureDrop(), VariableQuantity.PRESSURE_DROP, "bar");
      }
      break;
    case "numberOfNodes":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getNumberOfNodes(), VariableQuantity.NUMBER, "-");
      }
      break;
    case "courantNumber":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getCourantNumber(), VariableQuantity.NUMBER, "-");
      }
      break;
    case "waveSpeed":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getWaveSpeed(), VariableQuantity.VELOCITY, "m/s");
      }
      break;
    case "maxStableTimeStep":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getMaxStableTimeStep(), VariableQuantity.TIME, "s");
      }
      break;
    case "waveRoundTripTime":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getWaveRoundTripTime(), VariableQuantity.TIME, "s");
      }
      break;
    case "maxPressure":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getMaxPressure("bar"), VariableQuantity.PRESSURE, "bara");
      }
      break;
    case "minPressure":
      if (unit instanceof WaterHammerPipe) {
        return new Reading(((WaterHammerPipe) unit).getMinPressure("bar"), VariableQuantity.PRESSURE, "bara");
      }
      break;
    case "dischargePressure":
      if (unit instanceof Ejector) {
        return new Reading(((Ejector) unit).getOutStream().getPressure(), VariableQuantity.PRESSURE, "bara");
      }
      break;
    case "entrainmentRatio":
      if (unit instanceof Ejector) {
        return new Reading(((Ejector) unit).getEntrainmentRatio(), VariableQuantity.NUMBER, "-");
      }
      break;
    case "efficiencyIsentropic":
      if (unit instanceof Ejector) {
        return new Reading(((Ejector) unit).getEfficiencyIsentropic(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "liquidLevel":
      if (unit instanceof Tank) {
        return new Reading(((Tank) unit).getLiquidLevel(), VariableQuantity.FRACTION, "-");
      }
      break;
    case "volume":
      if (unit instanceof Tank) {
        return new Reading(((Tank) unit).getVolume(), VariableQuantity.VOLUME, "m3");
      }
      break;
    case "errorTemperature":
      if (unit instanceof Recycle) {
        return new Reading(((Recycle) unit).getErrorTemperature(), VariableQuantity.FRACTION, "%");
      }
      break;
    case "errorFlow":
      if (unit instanceof Recycle) {
        return new Reading(((Recycle) unit).getErrorFlow(), VariableQuantity.NUMBER, "-");
      }
      break;
    default:
      break;
    }
    throw new IllegalArgumentException("Unknown property '" + property + "' for unit " + unit.getName() + " ("
        + unit.getClass().getSimpleName() + ")");
  }

  /**
   * Reads the density of a stream.
   *
   * @param stream the stream
   * @return the density, NaN without a fluid
   */
  private static Reading readDensity(StreamInterface stream) {
    double density = stream.getFluid() != null ? stream.getFluid().getDensity("kg/m3") : Double.NaN;
    return new Reading(density, VariableQuantity.DENSITY, "kg/m3");
  }

  /**
   * Reads the molar mass of a stream.
   *
   * @param stream the stream
   * @return the molar mass, NaN without a fluid
   */
  private static Reading readMolarMass(StreamInterface stream) {
    double molarMass = stream.getFluid() != null ? stream.getFluid().getMolarMass("kg/mol") : Double.NaN;
    return new Reading(molarMass, VariableQuantity.MOLAR_MASS, "kg/mol");
  }

  /**
   * Reads the polytropic head. The compressor keeps it both as energy and as a column height. Without a unit, the head
   * unit of the compressor map in use decides.
   *
   * @param compressor the compressor
   * @param uom requested unit, or null or empty
   * @return the head with its unit
   */
  private static Reading readPolytropicHead(Compressor compressor, String uom) {
    boolean mapInMeter = compressor.getCompressorChart() != null
        && compressor.getCompressorChart().isUseCompressorChart()
        && "meter".equals(compressor.getCompressorChart().getHeadUnit());
    if (VariableQuantity.isBlank(uom)) {
      return new Reading(compressor.getPolytropicHead(), VariableQuantity.HEAD, mapInMeter ? "meter" : "kJ/kg");
    }
    if (List.of("m", "meter").contains(VariableQuantity.HEAD.checked(uom))) {
      // Use the height that the compressor has calculated, also in its reports, so that the two agree
      return new Reading(compressor.getPolytropicHead("meter"), VariableQuantity.HEAD, "meter");
    }
    return new Reading(compressor.getPolytropicHead("kJ/kg"), VariableQuantity.HEAD, "kJ/kg");
  }

  /**
   * Sets a property value directly on an equipment object.
   *
   * @param unit the equipment
   * @param property the property name
   * @param value the value to set
   * @param uom the unit of measure for the value
   */
  private void setEquipmentProperty(ProcessEquipmentInterface unit, String property, double value, String uom) {
    boolean hasUnit = uom != null && !uom.trim().isEmpty();

    if (property.startsWith("splitFactor_") && unit instanceof Splitter) {
      Splitter sp = (Splitter) unit;
      int idx = parseIndexSuffix(property, "splitFactor_");
      double[] sf = sp.getSplitFactors();
      if (idx < 0 || idx >= sf.length) {
        throw new IllegalArgumentException("Split factor index out of range for " + unit.getName() + ": " + property);
      }
      double factor = toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-");
      if (!Double.isFinite(factor) || factor < 0.0 || factor > 1.0) {
        throw new IllegalArgumentException("Split factor must be finite and between 0 and 1");
      }
      double[] updated = sf.clone();
      if (updated.length == 1) {
        updated[0] = 1.0;
      } else {
        double otherSum = 0.0;
        for (int i = 0; i < updated.length; i++) {
          if (i != idx) {
            otherSum += updated[i];
          }
        }
        double remaining = 1.0 - factor;
        updated[idx] = factor;
        for (int i = 0; i < updated.length; i++) {
          if (i != idx) {
            updated[i] = otherSum > 0.0 ? updated[i] * remaining / otherSum : remaining / (updated.length - 1);
          }
        }
      }
      // Preserve the requested factor exactly while proportionally rescaling the other
      // outlets before Splitter performs its defensive normalisation.
      sp.setSplitFactors(updated);
      return;
    }

    switch (property) {
    case "outletPressure":
      if (unit instanceof Compressor) {
        ((Compressor) unit).setOutletPressure(value, hasUnit ? VariableQuantity.PRESSURE.checked(uom) : "bara");
        return;
      }
      if (unit instanceof Pump) {
        ((Pump) unit).setOutletPressure(value, hasUnit ? VariableQuantity.PRESSURE.checked(uom) : "bara");
        return;
      }
      if (unit instanceof ThrottlingValve) {
        ((ThrottlingValve) unit).setOutletPressure(value, hasUnit ? VariableQuantity.PRESSURE.checked(uom) : "bara");
        return;
      }
      break;
    case "outletTemperature":
      if (unit instanceof Heater) {
        if (hasUnit) {
          ((Heater) unit).setOutletTemperature(value, VariableQuantity.TEMPERATURE.checked(uom));
        } else {
          ((Heater) unit).setOutletTemperature(value);
        }
        return;
      }
      break;
    case "polytropicEfficiency":
      if (unit instanceof Compressor) {
        ((Compressor) unit).setPolytropicEfficiency(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-"));
        return;
      }
      break;
    case "isentropicEfficiency":
      if (unit instanceof Compressor) {
        ((Compressor) unit).setIsentropicEfficiency(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-"));
        return;
      }
      if (unit instanceof Pump) {
        ((Pump) unit).setIsentropicEfficiency(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-"));
        return;
      }
      break;
    case "speed":
      if (unit instanceof Compressor) {
        ((Compressor) unit).setSpeed(toEquipmentUnit(value, uom, VariableQuantity.ROTATIONAL_SPEED, "rpm"));
        return;
      }
      if (unit instanceof Pump) {
        ((Pump) unit).setSpeed(toEquipmentUnit(value, uom, VariableQuantity.ROTATIONAL_SPEED, "rpm"));
        return;
      }
      break;
    case "Cv":
      if (unit instanceof ThrottlingValve) {
        ((ThrottlingValve) unit).setCv(toEquipmentUnit(value, uom, VariableQuantity.VALVE_COEFFICIENT, "US"), "US");
        return;
      }
      break;
    case "percentValveOpening":
      if (unit instanceof ThrottlingValve) {
        ((ThrottlingValve) unit).setPercentValveOpening(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "%"));
        return;
      }
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit).setValveOpeningPercent(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "%"));
        return;
      }
      break;
    case "UAvalue":
      if (unit instanceof HeatExchanger) {
        ((HeatExchanger) unit).setUAvalue(toEquipmentUnit(value, uom, VariableQuantity.HEAT_CONDUCTANCE, "W/K"));
        return;
      }
      break;
    case "temperature":
      if (unit instanceof StreamInterface) {
        if (hasUnit) {
          ((Stream) unit).setTemperature(value, VariableQuantity.TEMPERATURE.checked(uom));
        } else {
          unit.setTemperature(value);
        }
        return;
      }
      break;
    case "pressure":
      if (unit instanceof StreamInterface) {
        if (hasUnit) {
          ((Stream) unit).setPressure(value, VariableQuantity.PRESSURE.checked(uom));
        } else {
          unit.setPressure(value);
        }
        return;
      }
      break;
    case "flowRate":
      if (unit instanceof StreamInterface) {
        writeFlowRate((Stream) unit, value, uom);
        return;
      }
      break;
    case "length":
      if (unit instanceof Pipeline) {
        ((Pipeline) unit).setLength(toEquipmentUnit(value, uom, VariableQuantity.LENGTH, "m"));
        return;
      }
      break;
    case "diameter":
      if (unit instanceof Pipeline) {
        ((Pipeline) unit).setDiameter(toEquipmentUnit(value, uom, VariableQuantity.LENGTH, "m"));
        return;
      }
      break;
    case "pipeWallRoughness":
      if (unit instanceof Pipeline) {
        ((Pipeline) unit).setPipeWallRoughness(toEquipmentUnit(value, uom, VariableQuantity.LENGTH, "m"));
        return;
      }
      break;
    case "wallThickness":
      if (unit instanceof Pipeline) {
        ((Pipeline) unit).setWallThickness(toEquipmentUnit(value, uom, VariableQuantity.LENGTH, "m"));
        return;
      }
      break;
    case "elevation":
      if (unit instanceof Pipeline) {
        ((Pipeline) unit).setElevation(toEquipmentUnit(value, uom, VariableQuantity.LENGTH, "m"));
        return;
      }
      break;
    case "valveOpening":
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit).setValveOpening(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-"));
        return;
      }
      break;
    case "valveOpeningPercent":
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit).setValveOpeningPercent(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "%"));
        return;
      }
      break;
    case "numberOfNodes":
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit)
            .setNumberOfNodes((int) Math.round(toEquipmentUnit(value, uom, VariableQuantity.NUMBER, "-")));
        return;
      }
      break;
    case "courantNumber":
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit).setCourantNumber(toEquipmentUnit(value, uom, VariableQuantity.NUMBER, "-"));
        return;
      }
      break;
    case "waveSpeed":
      if (unit instanceof WaterHammerPipe) {
        ((WaterHammerPipe) unit).setWaveSpeed(toEquipmentUnit(value, uom, VariableQuantity.VELOCITY, "m/s"));
        return;
      }
      break;
    case "dischargePressure":
      if (unit instanceof Ejector) {
        ((Ejector) unit).setDischargePressure(toEquipmentUnit(value, uom, VariableQuantity.PRESSURE, "bara"));
        return;
      }
      break;
    case "efficiencyIsentropic":
      if (unit instanceof Ejector) {
        ((Ejector) unit).setEfficiencyIsentropic(toEquipmentUnit(value, uom, VariableQuantity.FRACTION, "-"));
        return;
      }
      break;
    case "volume":
      if (unit instanceof Tank) {
        ((Tank) unit).setVolume(toEquipmentUnit(value, uom, VariableQuantity.VOLUME, "m3"));
        return;
      }
      break;
    case "condenserRefluxRatio":
      if (unit instanceof DistillationColumn) {
        ((DistillationColumn) unit).setCondenserRefluxRatio(toEquipmentUnit(value, uom, VariableQuantity.NUMBER, "-"));
        return;
      }
      break;
    case "reboilerTemperature":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasReboiler()) {
        ((DistillationColumn) unit).setReboilerTemperature(value,
            hasUnit ? VariableQuantity.TEMPERATURE.checked(uom) : "K");
        return;
      }
      break;
    case "condenserTemperature":
      if (unit instanceof DistillationColumn && ((DistillationColumn) unit).hasCondenser()) {
        if (((DistillationColumn) unit).getCondenser().isRefluxSet()) {
          throw new IllegalArgumentException("condenserTemperature of " + unit.getName()
              + " is not used, because the column has a reflux ratio. Change condenserRefluxRatio instead");
        }
        ((DistillationColumn) unit).setCondenserTemperature(value,
            hasUnit ? VariableQuantity.TEMPERATURE.checked(uom) : "K");
        return;
      }
      break;
    default:
      break;
    }
    throw new IllegalArgumentException("Cannot set property '" + property + "' on unit " + unit.getName() + " ("
        + unit.getClass().getSimpleName() + ")");
  }

  /**
   * Resolves a stream port name to the actual stream object.
   *
   * @param unit the equipment
   * @param portName the port name, e.g. "gasOutStream", "liquidOutStream", "outletStream"
   * @return the resolved stream, or null if not found
   */
  private StreamInterface resolveStreamPort(ProcessEquipmentInterface unit, String portName) {
    String normalizedPort = portName.toLowerCase();

    try {
      switch (normalizedPort) {
      case "gasoutstream":
      case "gasout":
        return (StreamInterface) unit.getClass().getMethod("getGasOutStream").invoke(unit);
      case "liquidoutstream":
      case "liquidout":
        return (StreamInterface) unit.getClass().getMethod("getLiquidOutStream").invoke(unit);
      case "oiloutstream":
      case "oilout":
        return (StreamInterface) unit.getClass().getMethod("getOilOutStream").invoke(unit);
      case "wateroutstream":
      case "waterout":
        return (StreamInterface) unit.getClass().getMethod("getWaterOutStream").invoke(unit);
      case "outletstream":
      case "outlet":
        return (StreamInterface) unit.getClass().getMethod("getOutletStream").invoke(unit);
      case "inletstream":
      case "inlet":
        List<StreamInterface> inlets = unit.getInletStreams();
        return inlets.isEmpty() ? null : inlets.get(0);
      default:
        break;
      }
    } catch (NoSuchMethodException e) {
      // Try fallback: some equipment uses getOutStream (e.g., Ejector) instead of getOutletStream
      if (normalizedPort.equals("outletstream") || normalizedPort.equals("outlet")) {
        try {
          return (StreamInterface) unit.getClass().getMethod("getOutStream").invoke(unit);
        } catch (Exception ex) {
          // Fall through to getOutletStreams fallback
        }
        List<StreamInterface> outlets = unit.getOutletStreams();
        return outlets.isEmpty() ? null : outlets.get(0);
      }
    } catch (Exception e) {
      // reflection failure
    }

    // Try indexed port: "outletStream0", "outletStream1", etc.
    if (normalizedPort.startsWith("outletstream") && normalizedPort.length() > 12) {
      try {
        int idx = Integer.parseInt(normalizedPort.substring(12));
        List<StreamInterface> outlets = unit.getOutletStreams();
        if (idx >= 0 && idx < outlets.size()) {
          return outlets.get(idx);
        }
      } catch (NumberFormatException e) {
        // ignore
      }
    }

    return null;
  }

  /**
   * Gets a property value from a stream.
   *
   * @param stream the stream
   * @param property the property name
   * @param uom the desired unit of measure
   * @return the property value with its unit
   */
  private Reading getStreamProperty(StreamInterface stream, String property, String uom) {
    boolean hasUnit = uom != null && !uom.trim().isEmpty();

    switch (property) {
    case "temperature":
      return new Reading(hasUnit ? stream.getTemperature("K") : stream.getTemperature(), VariableQuantity.TEMPERATURE,
          "K");
    case "pressure":
      return new Reading(hasUnit ? stream.getPressure("bara") : stream.getPressure(), VariableQuantity.PRESSURE,
          "bara");
    case "flowRate":
      return readFlowRate(stream, uom);
    case "density":
      return readDensity(stream);
    case "molarMass":
      return readMolarMass(stream);
    default:
      break;
    }
    if (property.startsWith(MOLE_FRACTION_PREFIX) && property.length() > MOLE_FRACTION_PREFIX.length()) {
      return new Reading(getStreamMoleFraction(stream, property.substring(MOLE_FRACTION_PREFIX.length()), uom), null,
          VariableQuantity.isBlank(uom) ? "-" : uom.trim());
    }
    throw new IllegalArgumentException("Unknown stream property: " + property);
  }

  /** Prefix of the read-only stream property giving the overall mole fraction of one component. */
  private static final String MOLE_FRACTION_PREFIX = "moleFraction_";

  /**
   * Returns the overall mole fraction of one component of a stream, for example the water content of a dried gas
   * ({@code "contactor.gasOutStream.moleFraction_water"} with unit {@code "ppm"}).
   *
   * @param stream the stream
   * @param componentName component name as used in the fluid, for example "water"
   * @param uom "" or "fraction" for a mole fraction, "mol%" for percent, "ppm" or "ppmv" for parts per million
   * @return the mole fraction in the requested unit
   * @throws IllegalArgumentException if the stream has no fluid, the component is missing or the unit is unknown
   */
  private double getStreamMoleFraction(StreamInterface stream, String componentName, String uom) {
    if (stream.getFluid() == null) {
      throw new IllegalArgumentException("Stream has no fluid: " + stream.getName());
    }
    if (!stream.getFluid().hasComponent(componentName)) {
      throw new IllegalArgumentException("Component not in stream " + stream.getName() + ": " + componentName);
    }
    double fraction = stream.getFluid().getComponent(componentName).getz();
    String unit = uom == null ? "" : uom.trim();
    if (unit.isEmpty() || "fraction".equalsIgnoreCase(unit) || "-".equals(unit)) {
      return fraction;
    }
    if ("mol%".equalsIgnoreCase(unit) || "%".equals(unit)) {
      return fraction * 100.0;
    }
    if ("ppm".equalsIgnoreCase(unit) || "ppmv".equalsIgnoreCase(unit) || "ppmmol".equalsIgnoreCase(unit)) {
      return fraction * 1.0e6;
    }
    throw new UnsupportedUnitException("Unknown unit for a mole fraction: " + uom + " (use fraction, mol% or ppm)");
  }

  /**
   * Sets a property value on a stream.
   *
   * @param stream the stream
   * @param property the property name
   * @param value the value to set
   * @param uom the unit of measure
   */
  private void setStreamProperty(StreamInterface stream, String property, double value, String uom) {
    boolean hasUnit = uom != null && !uom.trim().isEmpty();

    if (!(stream instanceof Stream)) {
      throw new IllegalArgumentException(
          "Cannot set properties on non-Stream type: " + stream.getClass().getSimpleName());
    }
    Stream s = (Stream) stream;

    switch (property) {
    case "temperature":
      if (hasUnit) {
        s.setTemperature(value, VariableQuantity.TEMPERATURE.checked(uom));
      } else {
        s.setTemperature(value);
      }
      return;
    case "pressure":
      if (hasUnit) {
        s.setPressure(value, VariableQuantity.PRESSURE.checked(uom));
      } else {
        s.setPressure(value);
      }
      return;
    case "flowRate":
      writeFlowRate(s, value, uom);
      return;
    default:
      break;
    }
    throw new IllegalArgumentException("Cannot set stream property: " + property);
  }

  // ========================== Self-Healing Helpers ==========================

  /**
   * Diagnoses an address resolution failure and attempts recovery via fuzzy matching.
   *
   * @param address the failed address
   * @param error the caught exception
   * @return a diagnostic result with suggestions and possible auto-correction
   */
  private AutomationDiagnostics.DiagnosticResult diagnoseAndAttemptRecovery(String address,
      IllegalArgumentException error) {
    String msg = error.getMessage();
    if (msg == null) {
      msg = "";
    }
    if (error instanceof UnsupportedUnitException) {
      return diagnoseUnsupportedUnit(address, msg);
    }

    // Parse address to extract components
    String localAddress = address;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    String[] parts = localAddress.split("\\.", 3);
    String unitName = parts.length > 0 ? parts[0] : "";

    // Unit not found
    if (msg.contains("Unit not found") || msg.contains("Area not found")) {
      List<String> validUnits = getUnitList();
      return diagnostics.diagnoseUnitNotFound(unitName, validUnits);
    }

    // Stream port not found
    if (msg.contains("Stream port not found") || msg.contains("port")) {
      List<String> validPorts = java.util.Arrays.asList("gasOutStream", "liquidOutStream", "oilOutStream",
          "waterOutStream", "outletStream", "inletStream");
      String portName = parts.length > 1 ? parts[1] : "";
      return diagnostics.diagnosePortNotFound(address, unitName, portName, validPorts);
    }

    // Property not found (Unknown property, Unknown stream property)
    if (msg.contains("Unknown property") || msg.contains("Unknown stream property")) {
      try {
        String areaPrefix = address.substring(0, address.length() - localAddress.length());
        List<SimulationVariable> vars = getVariableList(areaPrefix + unitName);
        String propertyName = parts.length > 1 ? parts[parts.length - 1] : "";
        return diagnostics.diagnosePropertyNotFound(address, unitName, propertyName, vars);
      } catch (Exception e) {
        // Can't get variable list - fall through
      }
    }

    // Read-only variable (set attempted on an OUTPUT-type property)
    if (msg.contains("Cannot set property") || msg.contains("Cannot set stream")
        || msg.toLowerCase(java.util.Locale.ROOT).contains("read-only")
        || msg.toLowerCase(java.util.Locale.ROOT).contains("read only")) {
      // Setting a property that does not exist gives the same message as setting a computed one; reading tells them
      // apart
      try {
        getVariableValue(address, null);
      } catch (IllegalArgumentException unreadable) {
        if (String.valueOf(unreadable.getMessage()).startsWith("Unknown ")) {
          return diagnoseAndAttemptRecovery(address, unreadable);
        }
      } catch (RuntimeException notCalculated) {
        logger.debug("Could not read {}", address, notCalculated);
      }
      java.util.Map<String, Object> ctx = new java.util.LinkedHashMap<String, Object>();
      ctx.put("errorMessage", msg);
      return new AutomationDiagnostics.DiagnosticResult(AutomationDiagnostics.ErrorCategory.READ_ONLY_VARIABLE, address,
          msg, new ArrayList<String>(), null,
          "This variable is an OUTPUT (computed by the simulation) and cannot be set. "
              + "Use getVariableList() to discover INPUT-type variables that can be modified.",
          ctx);
    }

    // Unknown unit-of-measure
    if (msg.toLowerCase(java.util.Locale.ROOT).contains("unknown unit")
        || msg.toLowerCase(java.util.Locale.ROOT).contains("unit not supported")
        || msg.toLowerCase(java.util.Locale.ROOT).contains("invalid unit")) {
      return diagnoseUnsupportedUnit(address, msg);
    }

    // Convergence failure during write+run
    String lower = msg.toLowerCase(java.util.Locale.ROOT);
    if (lower.contains("not converge") || lower.contains("did not converge") || lower.contains("convergence")
        || lower.contains("solver failed")) {
      java.util.Map<String, Object> ctx = new java.util.LinkedHashMap<String, Object>();
      ctx.put("errorMessage", msg);
      return new AutomationDiagnostics.DiagnosticResult(AutomationDiagnostics.ErrorCategory.CONVERGENCE_FAILURE,
          address, msg, new ArrayList<String>(), null,
          "Solver did not converge after the change. Try a smaller step, relax recycle "
              + "tolerance, or revert the change. Inspect the diagnostics log for residuals.",
          ctx);
    }

    // Invalid address format or generic error
    java.util.Map<String, Object> context = new java.util.LinkedHashMap<String, Object>();
    context.put("errorMessage", msg);
    context.put("addressFormat", "unitName.property or unitName.port.property");
    return new AutomationDiagnostics.DiagnosticResult(AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT,
        address, msg, new java.util.ArrayList<String>(), null,
        "Check address format. Expected: 'unitName.property' or 'unitName.port.property'. "
            + "Use getUnitList() and getVariableList(unitName) to discover valid addresses.",
        context);
  }

  /**
   * Describes a unit that does not belong to the variable.
   *
   * @param address the address
   * @param message what is wrong
   * @return the diagnosis
   */
  private static AutomationDiagnostics.DiagnosticResult diagnoseUnsupportedUnit(String address, String message) {
    Map<String, Object> context = new LinkedHashMap<String, Object>();
    context.put("errorMessage", message);
    return new AutomationDiagnostics.DiagnosticResult(AutomationDiagnostics.ErrorCategory.UNKNOWN_UNIT, address,
        message, new ArrayList<String>(), null, "Unsupported unit of measure. Call getAllowedUnits(address) for a list "
            + "of valid UOM strings, or pass null to use the variable's default unit.",
        context);
  }

  /**
   * Extracts the property name from an address (the last dot-separated segment).
   *
   * @param address the dot-notation address
   * @return the property name
   */
  private String extractPropertyName(String address) {
    if (address == null) {
      return "";
    }
    String localAddress = address;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    int lastDot = localAddress.lastIndexOf('.');
    return lastDot >= 0 ? localAddress.substring(lastDot + 1) : localAddress;
  }

  /**
   * Builds a success JSON response for a get operation.
   *
   * @param address the address
   * @param value the value
   * @param unit the unit of measure
   * @return JSON string
   */
  private String buildSuccessJson(String address, double value, String unit) {
    com.google.gson.JsonObject result = new com.google.gson.JsonObject();
    result.addProperty("status", "success");
    result.addProperty("address", address);
    result.addProperty("value", value);
    if (unit != null) {
      result.addProperty("unit", unit);
    }
    return result.toString();
  }

  /**
   * Builds a JSON response for a successful auto-corrected get operation.
   *
   * @param originalAddress the original address that failed
   * @param correctedAddress the corrected address that succeeded
   * @param value the value read
   * @param unit the unit of measure
   * @param diag the diagnostic result
   * @return JSON string
   */
  private String buildAutoCorrectedJson(String originalAddress, String correctedAddress, double value, String unit,
      AutomationDiagnostics.DiagnosticResult diag) {
    com.google.gson.JsonObject result = new com.google.gson.JsonObject();
    result.addProperty("status", "auto_corrected");
    result.addProperty("originalAddress", originalAddress);
    result.addProperty("correctedAddress", correctedAddress);
    result.addProperty("value", value);
    if (unit != null) {
      result.addProperty("unit", unit);
    }
    result.addProperty("remediation", "Address was auto-corrected from '" + originalAddress + "' to '"
        + correctedAddress + "'. Use the corrected address in future calls.");
    return result.toString();
  }

  /**
   * Builds a success JSON response for a set operation.
   *
   * @param address the address
   * @param value the value set
   * @param unit the unit of measure
   * @param warningJson JSON warning from bounds validation, or null
   * @return JSON string
   */
  private String buildSetSuccessJson(String address, double value, String unit, String warningJson) {
    com.google.gson.JsonObject result = new com.google.gson.JsonObject();
    result.addProperty("status", "success");
    result.addProperty("address", address);
    result.addProperty("value", value);
    if (unit != null) {
      result.addProperty("unit", unit);
    }
    if (warningJson != null) {
      result.add("warning", com.google.gson.JsonParser.parseString(warningJson).getAsJsonObject());
    }
    return result.toString();
  }

  /**
   * Builds a JSON response for a successful auto-corrected set operation.
   *
   * @param originalAddress the original address that failed
   * @param correctedAddress the corrected address that succeeded
   * @param value the value set
   * @param unit the unit of measure
   * @param diag the diagnostic result
   * @return JSON string
   */
  private String buildAutoCorrectedSetJson(String originalAddress, String correctedAddress, double value, String unit,
      AutomationDiagnostics.DiagnosticResult diag) {
    com.google.gson.JsonObject result = new com.google.gson.JsonObject();
    result.addProperty("status", "auto_corrected");
    result.addProperty("originalAddress", originalAddress);
    result.addProperty("correctedAddress", correctedAddress);
    result.addProperty("value", value);
    if (unit != null) {
      result.addProperty("unit", unit);
    }
    result.addProperty("remediation", "Address was auto-corrected from '" + originalAddress + "' to '"
        + correctedAddress + "'. Use the corrected address in future calls.");
    return result.toString();
  }

  // ===================================================================================
  // Agentic API extensions (P0–P2). All methods below are additive and non-breaking.
  // ===================================================================================

  /**
   * Returns the stable schema version of JSON responses produced by this facade. Agents and MCP clients can branch on
   * this value when parsing responses (see {@link #SCHEMA_VERSION}).
   *
   * @return the schema version string, e.g. "1.0"
   */
  public String getSchemaVersion() {
    return SCHEMA_VERSION;
  }

  // ----------------------------- Dirty / run-policy tracking ------------------------------

  /**
   * Returns whether any input has been set via {@link #setVariableValue} since the last successful {@link #run()} or
   * {@link #runIfDirty()}. When {@code true}, outputs returned by {@link #getVariableValue} may be stale and should be
   * refreshed by calling {@link #run()}.
   *
   * @return {@code true} if the underlying process needs to be re-run, {@code false} otherwise
   */
  public boolean isDirty() {
    return dirty;
  }

  /**
   * Manually marks this facade as dirty, e.g. after modifying the underlying process system directly through other Java
   * APIs.
   */
  public void markDirty() {
    this.dirty = true;
  }

  /**
   * Runs the underlying {@link ProcessSystem} or {@link ProcessModel} and clears the dirty flag on success.
   *
   * @throws RuntimeException if the underlying solver fails
   */
  public void run() {
    if (processModel != null) {
      processModel.run();
    } else {
      processSystem.run();
    }
    this.dirty = false;
  }

  /**
   * Runs the underlying process only if {@link #isDirty()} is true. Returns whether a run was actually performed.
   *
   * @return {@code true} if a run was triggered, {@code false} if the process was already clean
   */
  public boolean runIfDirty() {
    if (dirty) {
      run();
      return true;
    }
    return false;
  }

  /**
   * Sets an input variable then immediately runs the process. Equivalent to
   * {@link #setVariableValue(String, double, String)} followed by {@link #run()} but provided as a single atomic call
   * for agents that want the result of one specific change.
   *
   * @param address the dot-notation address
   * @param value the value to set
   * @param unitOfMeasure the unit of the provided value, or null for default units
   * @throws IllegalArgumentException if the address cannot be resolved
   * @throws RuntimeException if the subsequent run fails
   */
  public void setVariableValueAndRun(String address, double value, String unitOfMeasure) {
    setVariableValue(address, value, unitOfMeasure);
    run();
  }

  // ----------------------------- Agentic run gating & evaluation ------------------------------

  /**
   * Returns the structured outcome of the most recent run as a JSON string. Lets agents inspect whether the last run
   * succeeded and, if not, which unit failed, without catching and parsing a {@link RuntimeException}.
   *
   * @return schema-versioned JSON describing the last run outcome (see
   * {@link neqsim.process.processmodel.RunStatus#toJson()})
   */
  public String getRunStatusJson() {
    if (processModel != null) {
      return processModel.getRunStatusJson();
    }
    return processSystem.getRunStatusJson();
  }

  /**
   * Runs the underlying process and returns the structured {@link neqsim.process.processmodel.RunStatus RunStatus} as
   * JSON, <strong>never throwing</strong> on a solver failure. This is the run primitive recommended for agentic loops:
   * a diverging or failing trial is reported as {@code "success": false} with the offending unit named, instead of
   * crashing the agent's control loop with an exception.
   *
   * <p>
   * The dirty flag is cleared whether or not the run succeeded, so a subsequent {@link #runIfDirty()} will not re-run a
   * known-failing configuration.
   * </p>
   *
   * @return schema-versioned run-status JSON, with {@code success}, {@code failedUnitName} and {@code failedUnitError}
   * fields
   */
  public String runJson() {
    try {
      run();
    } catch (RuntimeException e) {
      // The run status is still recorded by the process; the dirty flag is cleared below so the
      // agent does not silently re-run a known-failing setpoint.
      this.dirty = false;
    }
    return getRunStatusJson();
  }

  /**
   * Runs the process until convergence (or an iteration limit) and returns a unified JSON report suitable for per-trial
   * feasibility gating in agentic optimization. Never throws on a solver failure.
   *
   * <p>
   * For a multi-area {@link ProcessModel}, this delegates to {@link ProcessModel#runUntilConverged(int, double)} and
   * merges {@link ProcessModel#getConvergenceReportJson()} with the run status. For a single {@link ProcessSystem}, a
   * normal {@link ProcessSystem#run()} already iterates internal recycles; the {@code converged} flag then reflects
   * whether the run completed without a failed unit (the {@link neqsim.process.processmodel.RunStatus RunStatus}
   * success flag).
   * </p>
   *
   * <p>
   * Top-level fields: {@code schemaVersion}, {@code converged}, {@code runSucceeded}, {@code failedUnitName},
   * {@code failedUnitError}, {@code iterations}, {@code maxIterations}, {@code maxError}, and (multi-area only) the
   * nested {@code convergence} report and {@code areas} array.
   * </p>
   *
   * @param maxIterations maximum outer iterations (multi-area only); must be at least 1
   * @param tolerance relative convergence tolerance (multi-area only); must be finite and positive
   * @return schema-versioned convergence/run JSON
   * @throws IllegalArgumentException if {@code maxIterations < 1} or {@code tolerance} is not a finite positive number
   */
  public String runUntilConvergedJson(int maxIterations, double tolerance) {
    if (maxIterations < 1) {
      throw new IllegalArgumentException("maxIterations must be at least 1, was " + maxIterations);
    }
    if (Double.isNaN(tolerance) || Double.isInfinite(tolerance) || tolerance <= 0.0) {
      throw new IllegalArgumentException("tolerance must be a finite positive number, was " + tolerance);
    }

    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("maxIterations", maxIterations);

    boolean runSucceeded = true;
    boolean converged;
    if (processModel != null) {
      try {
        converged = processModel.runUntilConverged(maxIterations, tolerance);
      } catch (RuntimeException e) {
        runSucceeded = false;
        converged = false;
      }
      root.addProperty("converged", converged);
      root.addProperty("iterations", processModel.getLastIterationCount());
      root.addProperty("maxError", processModel.getError());
      // Embed the full structured convergence report for area-level diagnostics.
      try {
        com.google.gson.JsonElement report = com.google.gson.JsonParser
            .parseString(processModel.getConvergenceReportJson());
        root.add("convergence", report);
        if (report.isJsonObject() && report.getAsJsonObject().has("areas")) {
          root.add("areas", report.getAsJsonObject().get("areas"));
        }
      } catch (RuntimeException e) {
        // convergence report unavailable; primary fields above are sufficient
      }
    } else {
      try {
        processSystem.run();
      } catch (RuntimeException e) {
        runSucceeded = false;
      }
      converged = runSucceeded && processSystem.getRunStatus().isSuccess();
      root.addProperty("converged", converged);
    }
    this.dirty = false;

    root.addProperty("runSucceeded", runSucceeded);
    mergeRunStatus(root);
    return root.toString();
  }

  /**
   * Atomic <em>evaluate</em> step for closed-loop agentic optimization: applies a batch of decision variables, runs the
   * process until convergence, gates the result on the run status, and reads back the requested objective / constraint
   * variables &mdash; all returned as a single JSON document. This method <strong>never throws</strong>; an infeasible
   * trial (rejected setpoint, diverged solver, or failed unit) is reported as {@code "feasible": false} so the
   * optimizer can penalise it instead of crashing.
   *
   * <p>
   * This is the recommended one-call primitive for SQP / particle-swarm / grid sweeps over a flowsheet. It removes the
   * boilerplate of set &rarr; run &rarr; try/catch &rarr; read and avoids the common jpype pitfall of mixing
   * {@code java.lang.String} JSON with Python parsing, because the entire trial outcome is returned as one
   * ready-to-parse string.
   * </p>
   *
   * <p>
   * Returned fields:
   * </p>
   * <ul>
   * <li>{@code schemaVersion} &mdash; stable schema version</li>
   * <li>{@code feasible} &mdash; {@code true} only when every setpoint was applied, the run did not fail, the model
   * converged, and no compressor is outside its map</li>
   * <li>{@code withinEquipmentLimits}, {@code limitsExceeded} &mdash; compressors in surge, past choke or outside the
   * speeds of their map, in plain words</li>
   * <li>{@code converged}, {@code runSucceeded}, {@code failedUnitName}, {@code failedUnitError}, {@code iterations},
   * {@code maxError}</li>
   * <li>{@code setpointsApplied} &mdash; map of address &rarr; value that were set</li>
   * <li>{@code setpointsRejected} &mdash; map of address &rarr; rejection reason</li>
   * <li>{@code readbacks} &mdash; map of address &rarr; value for successfully read outputs, empty after a failed
   * run</li>
   * <li>{@code readbackErrors} &mdash; map of address &rarr; reason for unreadable outputs</li>
   * </ul>
   *
   * @param setpoints ordered map of decision-variable address &rarr; value to apply; may be null or empty to evaluate
   * the current configuration
   * @param setpointUnit unit applied to every setpoint, or null for default units
   * @param readbacks objective / constraint addresses to read after the run; may be null or empty
   * @param readbackUnit unit applied to every read-back, or null for default units
   * @param maxIterations maximum outer iterations for the convergence run; must be at least 1
   * @param tolerance relative convergence tolerance; must be finite and positive
   * @return schema-versioned JSON describing the trial outcome
   * @throws IllegalArgumentException if {@code maxIterations < 1} or {@code tolerance} is not a finite positive number
   */
  public String evaluate(Map<String, Double> setpoints, String setpointUnit, List<String> readbacks,
      String readbackUnit, int maxIterations, double tolerance) {
    if (maxIterations < 1) {
      throw new IllegalArgumentException("maxIterations must be at least 1, was " + maxIterations);
    }
    if (Double.isNaN(tolerance) || Double.isInfinite(tolerance) || tolerance <= 0.0) {
      throw new IllegalArgumentException("tolerance must be a finite positive number, was " + tolerance);
    }

    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);

    // 1) Apply decision variables, capturing per-address rejections.
    com.google.gson.JsonObject applied = new com.google.gson.JsonObject();
    com.google.gson.JsonObject rejected = new com.google.gson.JsonObject();
    if (setpoints != null) {
      for (Map.Entry<String, Double> e : setpoints.entrySet()) {
        try {
          setVariableValue(e.getKey(), e.getValue(), setpointUnit);
          applied.addProperty(e.getKey(), e.getValue());
        } catch (RuntimeException ex) {
          rejected.addProperty(e.getKey(), ex.getMessage());
          diagnostics.recordFailure("set", e.getKey(), AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT,
              null);
        }
      }
    }
    root.add("setpointsApplied", applied);
    root.add("setpointsRejected", rejected);

    // 2) Run until converged (never throws here).
    boolean runSucceeded = true;
    boolean converged;
    if (processModel != null) {
      try {
        converged = processModel.runUntilConverged(maxIterations, tolerance);
      } catch (RuntimeException ex) {
        runSucceeded = false;
        converged = false;
      }
      root.addProperty("iterations", processModel.getLastIterationCount());
      root.addProperty("maxError", processModel.getError());
    } else {
      try {
        processSystem.run();
      } catch (RuntimeException ex) {
        runSucceeded = false;
      }
      converged = runSucceeded && processSystem.getRunStatus().isSuccess();
    }
    this.dirty = false;
    root.addProperty("runSucceeded", runSucceeded);
    root.addProperty("converged", converged);
    mergeRunStatus(root);

    boolean runFailed = root.has("failedUnitName") && !root.get("failedUnitName").isJsonNull();
    boolean usable = runSucceeded && !runFailed;
    com.google.gson.JsonArray exceeded = new com.google.gson.JsonArray();
    if (usable) {
      for (ProcessSystem area : processModel != null ? processModel.getAllProcesses()
          : java.util.Collections.singletonList(processSystem)) {
        for (ProcessValidator.ValidationIssue issue : ProcessValidator.compressorMapIssues(area)) {
          if (issue.severity != ProcessValidator.Severity.INFO) {
            exceeded.add(issue.message);
          }
        }
      }
    }
    root.addProperty("withinEquipmentLimits", usable && exceeded.size() == 0);
    root.add("limitsExceeded", exceeded);
    boolean feasible = usable && converged && rejected.size() == 0 && exceeded.size() == 0;
    root.addProperty("feasible", feasible);
    if (exceeded.size() > 0) {
      root.add("infeasibleReason", exceeded.get(0));
    }

    // 3) Read back objectives / constraints, capturing per-address failures.
    com.google.gson.JsonObject reads = new com.google.gson.JsonObject();
    com.google.gson.JsonObject readErrors = new com.google.gson.JsonObject();
    if (readbacks != null) {
      for (String addr : readbacks) {
        if (!usable) {
          readErrors.addProperty(addr, "not available, because the run failed");
          continue;
        }
        try {
          reads.addProperty(addr, getVariableValue(addr, readbackUnit));
        } catch (RuntimeException ex) {
          readErrors.addProperty(addr, ex.getMessage());
        }
      }
    }
    root.add("readbacks", reads);
    root.add("readbackErrors", readErrors);

    return root.toString();
  }

  /**
   * Convenience overload of {@link #evaluate(Map, String, List, String, int, double)} that uses the same unit for
   * setpoints and read-backs and sensible default convergence settings (30 iterations, relative tolerance 5e-3, which
   * is robust for plants with near-zero-flow anti-surge recycles).
   *
   * @param setpoints decision-variable address &rarr; value map; may be null or empty
   * @param unitOfMeasure unit applied to setpoints and read-backs, or null for default units
   * @param readbacks objective / constraint addresses to read after the run; may be null or empty
   * @return schema-versioned JSON describing the trial outcome
   */
  public String evaluate(Map<String, Double> setpoints, String unitOfMeasure, List<String> readbacks) {
    return evaluate(setpoints, unitOfMeasure, readbacks, unitOfMeasure, 30, 5.0e-3);
  }

  /**
   * Evaluates a batch of candidate setpoint sets and returns one schema-versioned JSON object per candidate. This is
   * the parallel, ML/DoE-oriented counterpart of {@link #evaluate(Map, String, java.util.List)}: an external optimizer
   * (SciPy, BoTorch, a genetic algorithm, an agent) can score many candidates in one call.
   *
   * <p>
   * For a {@link ProcessSystem} with {@code maxParallel &gt; 1} and more than one candidate, each candidate is applied
   * to an independent {@link ProcessSystem#copy() copy} evaluated on its own thread, so the batch is genuinely parallel
   * and the live model is <b>left untouched</b>. For a multi-area {@link ProcessModel} (which has no {@code copy()}),
   * or when {@code maxParallel == 1}, candidates are evaluated sequentially on the live facade (the last candidate
   * remains applied). Each per-candidate result carries the full {@link #evaluate} payload &mdash; including the
   * {@code converged}, {@code iterations}, {@code maxError}, {@code failedUnitName} and {@code failedUnitError}
   * convergence-failure detail &mdash; plus its {@code index}.
   * </p>
   *
   * @param candidates the list of decision-variable maps to evaluate; must not be null
   * @param setpointUnit unit applied to all setpoints, or null for each variable's default unit
   * @param readbacks objective / constraint addresses read after each run; may be null or empty
   * @param readbackUnit unit applied to all read-backs, or null for default units
   * @param maxParallel maximum worker threads (only used for a {@link ProcessSystem}); values &lt; 1 are treated as 1
   * @param maxIterations convergence iteration cap per candidate; must be at least 1
   * @param tolerance convergence tolerance per candidate; must be finite and positive
   * @return JSON {@code {schemaVersion, count, parallel, feasibleCount, firstFeasibleIndex, results:[{index, ...}]}}
   */
  public String evaluateBatchJson(List<Map<String, Double>> candidates, String setpointUnit, List<String> readbacks,
      String readbackUnit, int maxParallel, int maxIterations, double tolerance) {
    if (candidates == null) {
      throw new IllegalArgumentException("candidates must not be null");
    }
    if (maxIterations < 1) {
      throw new IllegalArgumentException("maxIterations must be at least 1, was " + maxIterations);
    }
    if (Double.isNaN(tolerance) || Double.isInfinite(tolerance) || tolerance <= 0.0) {
      throw new IllegalArgumentException("tolerance must be a finite positive number, was " + tolerance);
    }

    int n = candidates.size();
    com.google.gson.JsonObject[] out = new com.google.gson.JsonObject[n];
    boolean parallel = processSystem != null && maxParallel > 1 && n > 1;

    if (parallel) {
      int threads = Math.min(maxParallel, n);
      java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
      try {
        List<java.util.concurrent.Future<com.google.gson.JsonObject>> futures = new ArrayList<java.util.concurrent.Future<com.google.gson.JsonObject>>();
        for (int i = 0; i < n; i++) {
          final int index = i;
          final Map<String, Double> candidate = candidates.get(i);
          futures.add(pool.submit(new java.util.concurrent.Callable<com.google.gson.JsonObject>() {
            @Override
            public com.google.gson.JsonObject call() {
              ProcessSystem copy = processSystem.copy();
              ProcessAutomation copyAuto = new ProcessAutomation(copy);
              String json = copyAuto.evaluate(candidate, setpointUnit, readbacks, readbackUnit, maxIterations,
                  tolerance);
              com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
              obj.addProperty("index", index);
              return obj;
            }
          }));
        }
        for (int i = 0; i < n; i++) {
          try {
            out[i] = futures.get(i).get();
          } catch (Exception ex) {
            com.google.gson.JsonObject err = new com.google.gson.JsonObject();
            err.addProperty("schemaVersion", SCHEMA_VERSION);
            err.addProperty("index", i);
            err.addProperty("feasible", false);
            err.addProperty("evaluationError", ex.getMessage() == null ? ex.toString() : ex.getMessage());
            out[i] = err;
          }
        }
      } finally {
        pool.shutdownNow();
      }
    } else {
      for (int i = 0; i < n; i++) {
        String json = evaluate(candidates.get(i), setpointUnit, readbacks, readbackUnit, maxIterations, tolerance);
        com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        obj.addProperty("index", i);
        out[i] = obj;
      }
    }

    com.google.gson.JsonArray results = new com.google.gson.JsonArray();
    int feasibleCount = 0;
    int firstFeasibleIndex = -1;
    for (int i = 0; i < n; i++) {
      results.add(out[i]);
      if (out[i].has("feasible") && out[i].get("feasible").getAsBoolean()) {
        feasibleCount++;
        if (firstFeasibleIndex < 0) {
          firstFeasibleIndex = i;
        }
      }
    }

    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("count", n);
    root.addProperty("parallel", parallel);
    root.addProperty("feasibleCount", feasibleCount);
    root.addProperty("firstFeasibleIndex", firstFeasibleIndex);
    root.add("results", results);
    return root.toString();
  }

  /**
   * Convenience overload of {@link #evaluateBatchJson(List, String, List, String, int, int, double)} using default
   * convergence settings (30 iterations, tolerance 5e-3) and the same unit for setpoints and read-backs.
   *
   * @param candidates the list of decision-variable maps to evaluate; must not be null
   * @param unitOfMeasure unit applied to setpoints and read-backs, or null for default units
   * @param readbacks objective / constraint addresses read after each run; may be null or empty
   * @param maxParallel maximum worker threads (only used for a {@link ProcessSystem})
   * @return schema-versioned JSON batch result
   */
  public String evaluateBatchJson(List<Map<String, Double>> candidates, String unitOfMeasure, List<String> readbacks,
      int maxParallel) {
    return evaluateBatchJson(candidates, unitOfMeasure, readbacks, unitOfMeasure, maxParallel, 30, 5.0e-3);
  }

  /**
   * Parses the trailing integer index of an indexed property such as {@code splitFactor_2}.
   *
   * @param property the full property name
   * @param prefix the prefix preceding the index
   * @return the parsed index, or -1 if it cannot be parsed
   */
  private static int parseIndexSuffix(String property, String prefix) {
    try {
      return Integer.parseInt(property.substring(prefix.length()));
    } catch (NumberFormatException | IndexOutOfBoundsException ex) {
      return -1;
    }
  }

  /**
   * Merges the most recent {@link neqsim.process.processmodel.RunStatus RunStatus} fields ({@code success},
   * {@code failedUnitName}, {@code failedUnitError}) into the supplied JSON object. Used by
   * {@link #runUntilConvergedJson(int, double)} and {@link #evaluate(Map, String, List, String, int, double)}.
   *
   * @param root the JSON object to enrich with run-status fields
   */
  private void mergeRunStatus(com.google.gson.JsonObject root) {
    neqsim.process.processmodel.RunStatus status = processModel != null ? processModel.getRunStatus()
        : processSystem.getRunStatus();
    if (status == null) {
      return;
    }
    if (status.getFailedUnitName() != null) {
      root.addProperty("failedUnitName", status.getFailedUnitName());
    } else {
      root.add("failedUnitName", com.google.gson.JsonNull.INSTANCE);
    }
    if (status.getFailedUnitError() != null) {
      root.addProperty("failedUnitError", status.getFailedUnitError());
    } else {
      root.add("failedUnitError", com.google.gson.JsonNull.INSTANCE);
    }
  }

  // ----------------------------- Batch get / set ------------------------------

  /**
   * Reads many variables in a single call. Reduces round-trip latency for MCP/HTTP agents that otherwise issue one call
   * per variable.
   *
   * <p>
   * Each value is read in the requested unit if {@code unitOfMeasure} is non-null, otherwise in the variable's default
   * unit. Addresses that fail to resolve are skipped and recorded in the diagnostics; the returned map only contains
   * successfully read entries. To detect failures, compare {@code addresses.size()} to the returned map size and
   * consult {@link #getDiagnostics()}.
   * </p>
   *
   * @param addresses dot-notation addresses to read
   * @param unitOfMeasure unit applied to every address, or null for defaults
   * @return ordered map from address to value (Linked) with only successfully read entries
   * @throws IllegalArgumentException if {@code addresses} is null
   */
  public Map<String, Double> getValues(List<String> addresses, String unitOfMeasure) {
    if (addresses == null) {
      throw new IllegalArgumentException("addresses must not be null");
    }
    Map<String, Double> out = new LinkedHashMap<String, Double>();
    for (String addr : addresses) {
      try {
        out.put(addr, getVariableValue(addr, unitOfMeasure));
      } catch (Exception e) {
        diagnostics.recordFailure("get", addr, AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT, null);
      }
    }
    return out;
  }

  /**
   * Sets many input variables in a single call.
   *
   * @param updates ordered map from address to value
   * @param unitOfMeasure unit applied to every update, or null for defaults
   * @param runAfter when {@code true}, calls {@link #run()} once after all writes succeed; when {@code false}, leaves
   * the facade dirty
   * @return number of variables that were successfully set
   * @throws IllegalArgumentException if {@code updates} is null
   */
  public int setValues(Map<String, Double> updates, String unitOfMeasure, boolean runAfter) {
    if (updates == null) {
      throw new IllegalArgumentException("updates must not be null");
    }
    int ok = 0;
    for (Map.Entry<String, Double> e : updates.entrySet()) {
      try {
        setVariableValue(e.getKey(), e.getValue(), unitOfMeasure);
        ok++;
      } catch (Exception ex) {
        diagnostics.recordFailure("set", e.getKey(), AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT, null);
      }
    }
    if (runAfter && ok > 0) {
      run();
    }
    return ok;
  }

  // ----------------------------- Typed validation ------------------------------

  /**
   * Returns the registry of typed {@link WriteValidator write validators} consulted by
   * {@link #setVariableValueValidated(String, double, String)} and {@link #setValuesTransactional(Map, String)}.
   * Defaults to {@link WriteValidatorRegistry#createDefault()}; replace it via
   * {@link #setWriteValidatorRegistry(WriteValidatorRegistry)} to disable validation or to add project-specific checks.
   *
   * @return the current registry; never null
   */
  public WriteValidatorRegistry getWriteValidatorRegistry() {
    return validatorRegistry;
  }

  /**
   * Replaces the registry of typed {@link WriteValidator write validators}.
   *
   * @param registry the new registry; must not be null
   */
  public void setWriteValidatorRegistry(WriteValidatorRegistry registry) {
    if (registry == null) {
      throw new IllegalArgumentException("registry must not be null");
    }
    this.validatorRegistry = registry;
  }

  /**
   * Resolves the {@link ProcessEquipmentInterface} addressed by an automation address (handling the optional area
   * prefix and stripping any port/property suffix). Returns {@code null} when the address cannot be resolved; never
   * throws.
   *
   * @param address the dot-notation address
   * @return the equipment, or null when unresolvable
   */
  private ProcessEquipmentInterface tryResolveEquipment(String address) {
    if (address == null || address.trim().isEmpty()) {
      return null;
    }
    String local = address;
    String areaName = null;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      areaName = address.substring(0, areaSepIdx);
      local = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    String[] parts = local.split("\\.", 3);
    try {
      return findUnit(areaName, parts[0]);
    } catch (Exception ex) {
      return null;
    }
  }

  /**
   * Returns the property path that the typed validators see (the portion of the address after the unit name). For a
   * two-part address {@code "Compressor.outletPressure"} this is {@code "outletPressure"}; for a three-part address
   * {@code "Sep1.gasOut.pressure"} this is {@code "gasOut.pressure"}.
   *
   * @param address the dot-notation address
   * @return the property path, or null when the address has no property part
   */
  private String extractPropertyPath(String address) {
    if (address == null) {
      return null;
    }
    String local = address;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      local = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    int dot = local.indexOf('.');
    if (dot < 0) {
      return null;
    }
    return local.substring(dot + 1);
  }

  /**
   * Reads the current value of an address without throwing. Returns {@code null} when the value is unreadable for any
   * reason (typically because the variable is INPUT-only and has not yet been set, or because the equipment has not
   * been run).
   *
   * @param address the dot-notation address
   * @param unitOfMeasure the unit of measure, or null for the default
   * @return the current value, or null when unreadable
   */
  private Double tryReadValue(String address, String unitOfMeasure) {
    try {
      return getVariableValue(address, unitOfMeasure);
    } catch (Exception ex) {
      return null;
    }
  }

  /**
   * Like {@link #setVariableValue(String, double, String)} but first runs the {@link WriteValidatorRegistry} against
   * the proposed write. When validation returns {@link WriteValidationResult.Severity#ERROR ERROR} the write is
   * rejected with an {@link IllegalArgumentException} and the simulation is left unchanged.
   *
   * @param address the dot-notation address
   * @param value the value to set
   * @param unitOfMeasure the unit of measure, or null for the default
   * @return the validation result (always non-null; {@link WriteValidationResult.Severity#OK OK} or
   * {@link WriteValidationResult.Severity#WARNING WARNING})
   * @throws IllegalArgumentException if validation fails or the address cannot be resolved
   */
  public WriteValidationResult setVariableValueValidated(String address, double value, String unitOfMeasure) {
    ProcessEquipmentInterface eq = tryResolveEquipment(address);
    WriteValidationResult vr = WriteValidationResult.ok();
    if (eq != null) {
      String propertyPath = extractPropertyPath(address);
      vr = validatorRegistry.validate(eq, propertyPath, value, unitOfMeasure);
      if (!vr.isAllowed()) {
        throw new IllegalArgumentException("Write rejected by validator [" + vr.getCode() + "]: " + vr.getMessage());
      }
    }
    setVariableValue(address, value, unitOfMeasure);
    return vr;
  }

  /**
   * Applies many input writes atomically: validates every write up-front, snapshots the current values, applies the
   * writes, runs the simulation, and rolls back to the snapshot when any phase fails.
   *
   * <p>
   * Rollback semantics:
   * </p>
   * <ul>
   * <li><strong>Validation failure</strong> — if any validator returns {@link WriteValidationResult.Severity#ERROR
   * ERROR}, the batch is rejected without touching the simulation and
   * {@link TransactionalBatchResult#getRollbackCategory()} returns
   * {@link TransactionalBatchResult.RollbackCategory#VALIDATION_FAILED VALIDATION_FAILED}.</li>
   * <li><strong>Apply failure</strong> — if a write throws when applied, the snapshot is restored and the simulation is
   * re-run to coherence; {@link TransactionalBatchResult.RollbackCategory#APPLY_FAILED APPLY_FAILED} is returned.</li>
   * <li><strong>Run failure</strong> — if the writes apply cleanly but {@link #run()} throws, the snapshot is restored
   * and re-run; {@link TransactionalBatchResult.RollbackCategory#RUN_FAILED RUN_FAILED} is returned.</li>
   * </ul>
   *
   * <p>
   * Previous values that cannot be read (typically because the variable is INPUT-only and was not previously set) are
   * recorded as {@code null} in the per-write outcome and skipped during rollback. For best results, ensure inputs have
   * been set at least once before relying on transactional rollback.
   * </p>
   *
   * @param updates ordered map from address to value
   * @param unitOfMeasure unit applied to every update, or null for defaults
   * @return the {@link TransactionalBatchResult}; never null
   * @throws IllegalArgumentException if {@code updates} is null
   */
  public TransactionalBatchResult setValuesTransactional(Map<String, Double> updates, String unitOfMeasure) {
    if (updates == null) {
      throw new IllegalArgumentException("updates must not be null");
    }

    // Phase 0 — snapshot + validate
    List<TransactionalBatchResult.WriteOutcome> outcomes = new ArrayList<TransactionalBatchResult.WriteOutcome>(
        updates.size());
    boolean anyValidationError = false;
    String firstValidationFailure = null;
    for (Map.Entry<String, Double> e : updates.entrySet()) {
      String address = e.getKey();
      double value = e.getValue();
      Double previous = tryReadValue(address, unitOfMeasure);
      ProcessEquipmentInterface eq = tryResolveEquipment(address);
      WriteValidationResult vr = WriteValidationResult.ok();
      if (eq != null) {
        vr = validatorRegistry.validate(eq, extractPropertyPath(address), value, unitOfMeasure);
      }
      outcomes.add(new TransactionalBatchResult.WriteOutcome(address, value, unitOfMeasure, previous, vr, false, null));
      if (!vr.isAllowed() && !anyValidationError) {
        anyValidationError = true;
        firstValidationFailure = address + " — " + vr.getCode() + ": " + vr.getMessage();
      }
    }
    if (anyValidationError) {
      return TransactionalBatchResult.rolledBack(TransactionalBatchResult.RollbackCategory.VALIDATION_FAILED,
          "Validation failed: " + firstValidationFailure, outcomes);
    }

    // Phase 1 — apply
    List<TransactionalBatchResult.WriteOutcome> applied = new ArrayList<TransactionalBatchResult.WriteOutcome>(
        outcomes.size());
    int idx = 0;
    String applyError = null;
    String applyErrorAddress = null;
    for (Map.Entry<String, Double> e : updates.entrySet()) {
      String address = e.getKey();
      double value = e.getValue();
      TransactionalBatchResult.WriteOutcome existing = outcomes.get(idx++);
      try {
        setVariableValue(address, value, unitOfMeasure);
        applied.add(new TransactionalBatchResult.WriteOutcome(address, value, unitOfMeasure,
            existing.getPreviousValue(), existing.getValidation(), true, null));
      } catch (Exception ex) {
        applyError = ex.getMessage();
        applyErrorAddress = address;
        applied.add(new TransactionalBatchResult.WriteOutcome(address, value, unitOfMeasure,
            existing.getPreviousValue(), existing.getValidation(), false, ex.getMessage()));
        break;
      }
    }
    // Carry over any not-yet-attempted outcomes so the result lists every requested write
    while (applied.size() < outcomes.size()) {
      applied.add(outcomes.get(applied.size()));
    }

    if (applyError != null) {
      rollbackSnapshot(applied, unitOfMeasure);
      return TransactionalBatchResult.rolledBack(TransactionalBatchResult.RollbackCategory.APPLY_FAILED,
          "Apply failed at " + applyErrorAddress + ": " + applyError, applied);
    }

    // Phase 2 — run
    try {
      run();
    } catch (Exception ex) {
      String runError = ex.getMessage();
      rollbackSnapshot(applied, unitOfMeasure);
      return TransactionalBatchResult.rolledBack(TransactionalBatchResult.RollbackCategory.RUN_FAILED,
          "Run failed after applying writes: " + runError, applied);
    }

    return TransactionalBatchResult.committed(applied);
  }

  /**
   * Restores values from a snapshot stored in {@link TransactionalBatchResult.WriteOutcome} entries and re-runs the
   * simulation to leave it in a coherent state. Values whose snapshot is {@code null} are skipped. Restore-time errors
   * are logged through the diagnostics but never thrown.
   *
   * @param snapshot the snapshot entries from the failed batch
   * @param unitOfMeasure the unit of measure used for the original writes
   */
  private void rollbackSnapshot(List<TransactionalBatchResult.WriteOutcome> snapshot, String unitOfMeasure) {
    for (TransactionalBatchResult.WriteOutcome wo : snapshot) {
      if (!wo.isApplied()) {
        continue;
      }
      Double prev = wo.getPreviousValue();
      if (prev == null) {
        continue;
      }
      try {
        setVariableValue(wo.getAddress(), prev.doubleValue(), unitOfMeasure);
      } catch (Exception ex) {
        diagnostics.recordFailure("rollback", wo.getAddress(),
            AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT, null);
      }
    }
    try {
      run();
    } catch (Exception ex) {
      diagnostics.recordFailure("rollback-run", "*", AutomationDiagnostics.ErrorCategory.CONVERGENCE_FAILURE, null);
    }
  }

  // ----------------------------- Snapshot ------------------------------

  /**
   * Returns a JSON snapshot of all variables for a unit, an area, or the entire process. Useful for agent observation
   * and for building model-vs-plant comparisons.
   *
   * @param scope unit name (e.g. {@code "HP Sep"}), area-qualified unit name (e.g. {@code "Separation::HP Sep"}), area
   * name (e.g. {@code "Separation"}), or {@code "*"} / {@code null} for the whole process
   * @return JSON string {@code {schemaVersion, scope, units:[{name, area, type, variables:{...}}]}}
   */
  public String snapshot(String scope) {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("scope", scope == null ? "*" : scope);
    root.addProperty("dirty", dirty);
    com.google.gson.JsonArray unitsArr = new com.google.gson.JsonArray();

    List<String> targetUnits = resolveScope(scope);
    for (String unitAddr : targetUnits) {
      com.google.gson.JsonObject u = new com.google.gson.JsonObject();
      u.addProperty("name", unitAddr);
      try {
        u.addProperty("type", getEquipmentType(unitAddr));
      } catch (Exception e) {
        // skip type if unresolvable
      }
      com.google.gson.JsonObject vars = new com.google.gson.JsonObject();
      try {
        List<SimulationVariable> vlist = getVariableList(unitAddr);
        for (SimulationVariable v : vlist) {
          try {
            double val = getVariableValue(v.getAddress(), v.getDefaultUnit());
            com.google.gson.JsonObject vobj = new com.google.gson.JsonObject();
            vobj.addProperty("value", val);
            if (v.getDefaultUnit() != null) {
              vobj.addProperty("unit", v.getDefaultUnit());
            }
            vobj.addProperty("type", v.getType().name());
            vars.add(stripUnitPrefix(v.getAddress(), unitAddr), vobj);
          } catch (Exception e) {
            // skip individual variable read failures
          }
        }
      } catch (Exception e) {
        // skip unit
      }
      u.add("variables", vars);
      unitsArr.add(u);
    }
    root.add("units", unitsArr);
    return root.toString();
  }

  /**
   * Returns a stable, side-effect-free JSON utilization snapshot of every unit in the flowsheet.
   *
   * <p>
   * This is the recommended observation endpoint for machine-learning / reinforcement-learning optimization loops.
   * Whereas {@link #snapshot(String)} reports raw process variables, this method reports capacity <i>utilization</i>
   * &mdash; for every unit the maximum constraint utilization, the limiting constraint, a per-constraint breakdown,
   * feasibility, and (for compressors and pumps) shaft power, plus the plant-wide {@code bottleneck} and
   * {@code anyOverloaded} flags. Pair it with
   * {@link #evaluate(java.util.Map, String, java.util.List, String, int, double) evaluate(...)} (action + reward) to
   * close an optimization loop: {@code evaluate} applies setpoints and runs the model; {@code getUtilizationSnapshot}
   * reads back the resulting capacity observation.
   * </p>
   *
   * <p>
   * The method does <b>not</b> run the model; call {@link #evaluate} or {@link #run()} first so the reported
   * utilization reflects the latest setpoints. For a multi-area model each unit entry carries an {@code "area"}
   * property.
   * </p>
   *
   * @return JSON string {@code {schemaVersion, units:[...], bottleneck:{...}, anyOverloaded, anyHardLimitExceeded}}
   */
  public String getUtilizationSnapshot() {
    if (processModel != null) {
      return processModel.getUtilizationSnapshotJson();
    }
    return processSystem.getUtilizationSnapshotJson();
  }

  // ---------------- Agentic optimization: prepare / validate / rank / quality ----------------

  /**
   * Enables the gas-load capacity constraint on every separator (these are disabled by default for backward
   * compatibility) so that {@link #getUtilizationSnapshot()} reports separator gas-load utilisation. Works for both a
   * {@link ProcessSystem} and a multi-area {@link ProcessModel}.
   *
   * @return the number of separators whose gas-load capacity constraint was enabled
   */
  public int enableCapacityConstraints() {
    return enableCapacityConstraints(false);
  }

  /**
   * Prepares screening constraints while retaining explicitly enabled separator checks.
   *
   * @param preferDesignFlow avoid switching on extra gas-load checks when design gas flow is enabled
   * @return number of separators configured
   */
  public int enableCapacityConstraints(boolean preferDesignFlow) {
    int separators = 0;
    for (String addr : getUnitList()) {
      ProcessEquipmentInterface u;
      try {
        u = resolveUnit(addr).unit;
      } catch (RuntimeException ex) {
        continue;
      }
      try {
        if (u instanceof Separator) {
          // Creates + enables the Souders-Brown gas-load constraint, which is not part of
          // the generic default constraint set.
          Separator separator = (Separator) u;
          neqsim.process.equipment.capacity.CapacityConstraint flow = separator.getCapacityConstraints()
              .get("design gas volume flow");
          if (!preferDesignFlow || flow == null || !flow.isEnabled() || !(flow.getDesignValue() > 0)
              || !Double.isFinite(flow.getDesignValue())) {
            separator.useGasCapacityConstraints();
          } else {
            separator.setCapacityAnalysisEnabled(true);
          }
          separators++;
        } else if (u instanceof Compressor) {
          // Recreate constraints so surge/speed constraints stay DISABLED for chartless
          // compressors (they would otherwise pin utilisation at a degenerate 100 %), while
          // the power constraint stays enabled when a driver / design power is set.
          ((Compressor) u).reinitializeCapacityConstraints();
          ((CapacityConstrainedEquipment) u).setCapacityAnalysisEnabled(true);
        } else if (u instanceof CapacityConstrainedEquipment) {
          // Pumps, valves, pipelines, heaters/coolers, heat exchangers, manifolds, ... have
          // their constraints disabled by default for backward compatibility. Enable them so
          // every equipment type can bind in a capacity / optimization study.
          CapacityConstrainedEquipment eq = (CapacityConstrainedEquipment) u;
          eq.setCapacityAnalysisEnabled(true);
          eq.enableAllConstraints();
        }
      } catch (RuntimeException ex) {
        // skip units that cannot be configured
      }
    }
    return separators;
  }

  /**
   * Enables capacity constraints and returns a readiness report for a capacity / optimization study. Works for both a
   * {@link ProcessSystem} and a {@link ProcessModel}.
   *
   * @return JSON {@code {schemaVersion, separatorsEnabled, ready, issueCount, issues:[{unit,type,issue,severity,
   * remedy}]}}
   */
  public String prepareForCapacityStudyJson() {
    int enabled = enableCapacityConstraints();
    com.google.gson.JsonArray issues = collectOptimizationIssues();
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("separatorsEnabled", enabled);
    root.addProperty("issueCount", issues.size());
    root.addProperty("ready", issues.size() == 0);
    root.add("issues", issues);
    return root.toString();
  }

  /**
   * Validates the model for an agentic optimization loop <b>without changing it</b>. Flags conditions that make an
   * optimizer misbehave: separators without geometry (capacity cannot be evaluated), compressors without a performance
   * chart (surge / power constraints undefined), and adjustable parameters with unbounded limits. Works for both a
   * {@link ProcessSystem} and a {@link ProcessModel}.
   *
   * @return JSON {@code {schemaVersion, ok, issueCount, issues:[{unit,type,issue,severity,remedy}]}}
   */
  public String validateForOptimizationJson() {
    com.google.gson.JsonArray issues = collectOptimizationIssues();
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("issueCount", issues.size());
    root.addProperty("ok", issues.size() == 0);
    root.add("issues", issues);
    return root.toString();
  }

  /**
   * Collects optimization-readiness issues across all units (both process types).
   *
   * @return a JSON array of issue objects
   */
  private com.google.gson.JsonArray collectOptimizationIssues() {
    com.google.gson.JsonArray issues = new com.google.gson.JsonArray();
    for (String addr : getUnitList()) {
      ProcessEquipmentInterface u;
      try {
        u = resolveUnit(addr).unit;
      } catch (RuntimeException ex) {
        continue;
      }
      if (u instanceof Separator) {
        boolean hasGeom;
        try {
          hasGeom = ((Separator) u).hasGeometry();
        } catch (RuntimeException ex) {
          hasGeom = true;
        }
        if (!hasGeom) {
          addIssue(issues, addr, "Separator", "No internal diameter set; gas-load capacity cannot be evaluated.",
              "warning", "Call setInternalDiameter(...) (and setOrientation for scrubbers).");
        }
      } else if (u instanceof Compressor) {
        boolean hasChart;
        try {
          hasChart = ((Compressor) u).getCompressorChart() != null
              && ((Compressor) u).getCompressorChart().isUseCompressorChart();
        } catch (RuntimeException ex) {
          hasChart = false;
        }
        if (!hasChart) {
          addIssue(issues, addr, "Compressor", "No performance chart in use; surge / speed constraints are undefined.",
              "info", "Attach a chart or set getMechanicalDesign().setMaxDesignPower(kW) for a power constraint.");
        }
      }
    }
    // Unbounded adjustable parameters.
    for (AdjustableParameter p : getAdjustableParameters()) {
      Double lo = p.getLowerBound();
      Double hi = p.getUpperBound();
      boolean unbounded = lo == null || hi == null || Math.abs(lo) >= UNBOUNDED_THRESHOLD
          || Math.abs(hi) >= UNBOUNDED_THRESHOLD;
      if (unbounded) {
        addIssue(issues, p.getName(), "AdjustableParameter",
            "Decision variable has unbounded limits; supply physically meaningful bounds before optimizing.", "warning",
            "Set a finite [lower, upper] for " + p.getAddress() + ".");
      }
    }
    return issues;
  }

  /**
   * Appends an issue object to the issues array.
   *
   * @param issues the array to append to
   * @param unit the unit or parameter name/address
   * @param type the equipment or parameter type
   * @param issue the human-readable issue description
   * @param severity {@code "warning"} or {@code "info"}
   * @param remedy the suggested remedy
   */
  private void addIssue(com.google.gson.JsonArray issues, String unit, String type, String issue, String severity,
      String remedy) {
    com.google.gson.JsonObject o = new com.google.gson.JsonObject();
    o.addProperty("unit", unit);
    o.addProperty("type", type);
    o.addProperty("issue", issue);
    o.addProperty("severity", severity);
    o.addProperty("remedy", remedy);
    issues.add(o);
  }

  /**
   * Returns the top-{@code n} units ranked by capacity utilisation, i.e. a debottlenecking order, parsed from
   * {@link #getUtilizationSnapshot()}. Works for both a {@link ProcessSystem} and a {@link ProcessModel}.
   *
   * @param topN the maximum number of units to return (values &lt; 1 default to 1)
   * @return JSON {@code {schemaVersion, count, ranking:[{rank,name,area,type,utilizationPercent,limitingConstraint,
   * feasible}]}}
   */
  public String getBottleneckRankingJson(int topN) {
    int limit = topN < 1 ? 1 : topN;
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    com.google.gson.JsonArray ranking = new com.google.gson.JsonArray();
    try {
      com.google.gson.JsonObject snap = com.google.gson.JsonParser.parseString(getUtilizationSnapshot())
          .getAsJsonObject();
      List<com.google.gson.JsonObject> units = new ArrayList<com.google.gson.JsonObject>();
      if (snap.has("units") && snap.get("units").isJsonArray()) {
        for (com.google.gson.JsonElement el : snap.getAsJsonArray("units")) {
          if (el.isJsonObject() && el.getAsJsonObject().has("maxUtilizationPercent")) {
            com.google.gson.JsonObject unit = el.getAsJsonObject();
            if (!unit.has("capacityAssessmentAvailable") || unit.get("capacityAssessmentAvailable").getAsBoolean()) {
              units.add(unit);
            }
          }
        }
      }
      units.sort(
          (a, b) -> Double.compare(readDouble(b, "maxUtilizationPercent"), readDouble(a, "maxUtilizationPercent")));
      int rank = 1;
      for (com.google.gson.JsonObject uo : units) {
        if (rank > limit) {
          break;
        }
        com.google.gson.JsonObject r = new com.google.gson.JsonObject();
        r.addProperty("rank", rank);
        r.addProperty("name", uo.has("name") ? uo.get("name").getAsString() : "");
        if (uo.has("area")) {
          r.addProperty("area", uo.get("area").getAsString());
        }
        if (uo.has("type")) {
          r.addProperty("type", uo.get("type").getAsString());
        }
        r.addProperty("utilizationPercent", readDouble(uo, "maxUtilizationPercent"));
        if (uo.has("limitingConstraint") && !uo.get("limitingConstraint").isJsonNull()) {
          r.addProperty("limitingConstraint", uo.get("limitingConstraint").getAsString());
        }
        if (uo.has("feasible")) {
          r.addProperty("feasible", uo.get("feasible").getAsBoolean());
        }
        ranking.add(r);
        rank++;
      }
    } catch (RuntimeException ex) {
      root.addProperty("error", ex.getMessage());
    }
    root.addProperty("count", ranking.size());
    root.add("ranking", ranking);
    return root.toString();
  }

  /**
   * Reads a numeric property from a JSON object, returning 0.0 when absent or non-numeric.
   *
   * @param obj JSON object
   * @param key property key
   * @return the value, or 0.0
   */
  private static double readDouble(com.google.gson.JsonObject obj, String key) {
    try {
      return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsDouble() : 0.0;
    } catch (RuntimeException ex) {
      return 0.0;
    }
  }

  /**
   * Resolves a stream from an address: a stream unit name, an area-qualified stream name, or a {@code unit.port}
   * reference; a bare unit name falls back to that unit's first outlet stream.
   *
   * @param address the stream or unit address
   * @return the resolved stream
   * @throws IllegalArgumentException if the address cannot be resolved to a stream
   */
  private StreamInterface resolveStreamFromAddress(String address) {
    if (address == null || address.trim().isEmpty()) {
      throw new IllegalArgumentException("address must not be null or empty");
    }
    String areaPrefix = "";
    String local = address;
    int areaIdx = address.indexOf(AREA_SEPARATOR);
    if (areaIdx >= 0) {
      areaPrefix = address.substring(0, areaIdx + AREA_SEPARATOR.length());
      local = address.substring(areaIdx + AREA_SEPARATOR.length());
    }
    int dot = local.indexOf('.');
    if (dot < 0) {
      ProcessEquipmentInterface u = resolveUnit(address).unit;
      if (u instanceof StreamInterface) {
        return (StreamInterface) u;
      }
      List<StreamInterface> outs = u.getOutletStreams();
      if (outs != null && !outs.isEmpty()) {
        return outs.get(0);
      }
      throw new IllegalArgumentException("No outlet stream available for unit: " + address);
    }
    ProcessEquipmentInterface u = resolveUnit(areaPrefix + local.substring(0, dot)).unit;
    StreamInterface s = resolveStreamPort(u, local.substring(dot + 1));
    if (s == null) {
      throw new IllegalArgumentException("Stream port not found: " + local.substring(dot + 1));
    }
    return s;
  }

  /**
   * Computes product-quality specs for the fluid at a stream address, at the default ASTM reference temperature of 37.8
   * degC. See {@link #getProductQualityJson(String, double)}.
   *
   * @param address a stream address (stream unit name, area-qualified name, or {@code unit.port})
   * @return JSON with RVP, TVP, cricondenbar and cricondentherm
   */
  public String getProductQualityJson(String address) {
    return getProductQualityJson(address, 37.8);
  }

  /**
   * Computes string-addressable product-quality observables for the fluid at a stream address: Reid vapour pressure
   * (ASTM D6377), true vapour pressure, and the phase-envelope cricondenbar / cricondentherm. Failures in any one
   * metric are reported as an {@code *Error} field rather than throwing, so an agent can use the result as a constraint
   * read. Works for both a {@link ProcessSystem} and a {@link ProcessModel}.
   *
   * @param address a stream address (stream unit name, area-qualified name, or {@code unit.port})
   * @param referenceTemperatureC the ASTM reference temperature in degrees Celsius (typically 37.8)
   * @return JSON {@code {schemaVersion, address, rvp_bara, tvp_bara, referenceTemperatureC, cricondenbar_bara,
   * cricondentherm_K}}
   */
  public String getProductQualityJson(String address, double referenceTemperatureC) {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("address", address);
    neqsim.thermo.system.SystemInterface fluid;
    try {
      fluid = resolveStreamFromAddress(address).getThermoSystem();
    } catch (RuntimeException ex) {
      root.addProperty("error", ex.getMessage());
      return root.toString();
    }
    // RVP + TVP (ASTM D6377). calculate() mutates the system, so clone first.
    try {
      neqsim.thermo.system.SystemInterface f1 = fluid.clone();
      neqsim.standards.oilquality.Standard_ASTM_D6377 std = new neqsim.standards.oilquality.Standard_ASTM_D6377(f1);
      std.setReferenceTemperature(referenceTemperatureC, "C");
      std.setMethodRVP("RVP_ASTM_D6377");
      std.calculate();
      if (Double.isFinite(std.getValue("RVP"))) {
        root.addProperty("rvp_bara", std.getValue("RVP", "bara"));
        root.addProperty("tvp_bara", std.getValue("TVP", "bara"));
      } else {
        root.addProperty("rvpError", "The fluid has no bubble point at " + referenceTemperatureC + " C");
      }
      root.addProperty("referenceTemperatureC", referenceTemperatureC);
    } catch (Exception ex) {
      root.addProperty("rvpError", ex.getMessage());
    }
    // Cricondenbar / cricondentherm from the PT phase envelope (water removed).
    try {
      neqsim.thermo.system.SystemInterface g = fluid.clone();
      if (g.hasComponent("water")) {
        g.removeComponent("water");
      }
      g.setMixingRule("classic");
      g.setMultiPhaseCheck(false);
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          g);
      ops.calcPTphaseEnvelope();
      double[] ccb = ops.getOperation().get("cricondenbar");
      double[] cct = ops.getOperation().get("cricondentherm");
      if (ccb != null && ccb.length > 1 && Double.isFinite(ccb[1])) {
        root.addProperty("cricondenbar_bara", ccb[1]);
      }
      if (cct != null && cct.length > 0) {
        root.addProperty("cricondentherm_K", cct[0]);
      }
    } catch (Exception ex) {
      root.addProperty("envelopeError", ex.getMessage());
    }
    return root.toString();
  }

  /**
   * Finds the maximum total feed throughput at which no unit exceeds its capacity limit, by scaling the named feed
   * streams proportionally to their base rates and reading the capacity {@link #getUtilizationSnapshot() snapshot}.
   * This is the native, both-process-type form of a max-throughput debottlenecking study. Capacity constraints are
   * enabled first via {@link #enableCapacityConstraints()}. The search is a bisection assuming utilisation rises with
   * throughput. Works for both a {@link ProcessSystem} and a {@link ProcessModel}.
   *
   * @param feedAddresses feed stream addresses (stream unit names or area-qualified names) to scale together
   * @param minRate lower bound of the TOTAL feed rate search, in {@code rateUnit}
   * @param maxRate upper bound of the TOTAL feed rate search, in {@code rateUnit}
   * @param rateUnit the flow-rate unit (e.g. {@code "kg/hr"}); null or empty defaults to {@code "kg/hr"}
   * @param utilizationLimit the maximum allowed unit utilisation as a fraction (e.g. 1.0 for 100 %); values &le; 0
   * default to 1.0
   * @return JSON {@code {schemaVersion, maxRate, rateUnit, feasibleAtMin, bindingUnit, bindingConstraint,
   * bindingUtilizationPercent}}; the model is left scaled to the returned maxRate
   */
  public String findMaxThroughputJson(List<String> feedAddresses, double minRate, double maxRate, String rateUnit,
      double utilizationLimit) {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    if (feedAddresses == null || feedAddresses.isEmpty()) {
      throw new IllegalArgumentException("At least one feed address is required");
    }
    if (maxRate <= minRate) {
      throw new IllegalArgumentException("maxRate must be greater than minRate");
    }
    final String unit = rateUnit == null || rateUnit.trim().isEmpty() ? "kg/hr" : rateUnit;
    final double limit = utilizationLimit <= 0.0 ? 1.0 : utilizationLimit;

    final List<StreamInterface> feeds = new ArrayList<StreamInterface>();
    for (String a : feedAddresses) {
      ProcessEquipmentInterface u = resolveUnit(a).unit;
      if (!(u instanceof StreamInterface)) {
        throw new IllegalArgumentException("Not a feed stream: " + a);
      }
      feeds.add((StreamInterface) u);
    }
    final double[] baseRates = new double[feeds.size()];
    double baseTotalTmp = 0.0;
    for (int i = 0; i < feeds.size(); i++) {
      baseRates[i] = feeds.get(i).getFlowRate(unit);
      baseTotalTmp += baseRates[i];
    }
    final double baseTotal = baseTotalTmp;
    if (baseTotal <= 0.0) {
      throw new IllegalArgumentException("Total base feed rate must be positive to scale feeds proportionally");
    }

    enableCapacityConstraints();

    // Bisection: find the highest total rate with max utilisation <= limit.
    double lo = minRate;
    double hi = maxRate;
    boolean feasibleAtMin = evaluateThroughputFeasible(feeds, baseRates, baseTotal, unit, minRate, limit);
    if (!feasibleAtMin) {
      // Already over capacity even at the minimum rate.
      applyTotalRate(feeds, baseRates, baseTotal, unit, minRate);
      run();
      com.google.gson.JsonObject b = bottleneckFromSnapshot();
      root.addProperty("maxRate", minRate);
      root.addProperty("rateUnit", unit);
      root.addProperty("feasibleAtMin", false);
      mergeBottleneck(root, b);
      return root.toString();
    }
    if (evaluateThroughputFeasible(feeds, baseRates, baseTotal, unit, maxRate, limit)) {
      lo = maxRate; // whole range feasible
    } else {
      for (int iter = 0; iter < 20 && (hi - lo) / Math.max(baseTotal, 1.0) > 1.0e-3; iter++) {
        double mid = 0.5 * (lo + hi);
        if (evaluateThroughputFeasible(feeds, baseRates, baseTotal, unit, mid, limit)) {
          lo = mid;
        } else {
          hi = mid;
        }
      }
    }
    // Leave the model scaled to the feasible maximum and report the binding unit there.
    applyTotalRate(feeds, baseRates, baseTotal, unit, lo);
    run();
    com.google.gson.JsonObject b = bottleneckFromSnapshot();
    root.addProperty("maxRate", lo);
    root.addProperty("rateUnit", unit);
    root.addProperty("feasibleAtMin", true);
    mergeBottleneck(root, b);
    return root.toString();
  }

  /**
   * Scales all feeds to a target total rate and returns whether the converged model stays within the utilisation limit.
   *
   * @param feeds the feed streams
   * @param baseRates each feed's base rate
   * @param baseTotal the base total rate
   * @param unit the flow-rate unit
   * @param targetTotal the target total rate
   * @param limit the utilisation limit (fraction)
   * @return true when the run converged and the maximum unit utilisation is within the limit
   */
  private boolean evaluateThroughputFeasible(List<StreamInterface> feeds, double[] baseRates, double baseTotal,
      String unit, double targetTotal, double limit) {
    applyTotalRate(feeds, baseRates, baseTotal, unit, targetTotal);
    try {
      run();
    } catch (RuntimeException ex) {
      return false;
    }
    try {
      com.google.gson.JsonObject snap = com.google.gson.JsonParser.parseString(getUtilizationSnapshot())
          .getAsJsonObject();
      double maxUtil = 0.0;
      if (snap.has("units") && snap.get("units").isJsonArray()) {
        for (com.google.gson.JsonElement el : snap.getAsJsonArray("units")) {
          if (el.isJsonObject()) {
            double u = readDouble(el.getAsJsonObject(), "maxUtilization");
            if (u > maxUtil) {
              maxUtil = u;
            }
          }
        }
      }
      return maxUtil <= limit;
    } catch (RuntimeException ex) {
      return false;
    }
  }

  /**
   * Sets each feed to its base rate scaled by {@code targetTotal / baseTotal}.
   *
   * @param feeds the feed streams
   * @param baseRates each feed's base rate
   * @param baseTotal the base total rate
   * @param unit the flow-rate unit
   * @param targetTotal the target total rate
   */
  private void applyTotalRate(List<StreamInterface> feeds, double[] baseRates, double baseTotal, String unit,
      double targetTotal) {
    double factor = targetTotal / baseTotal;
    for (int i = 0; i < feeds.size(); i++) {
      feeds.get(i).setFlowRate(baseRates[i] * factor, unit);
    }
  }

  /**
   * Extracts the bottleneck unit object from the current utilisation snapshot.
   *
   * @return the bottleneck JSON object, or null when none
   */
  private com.google.gson.JsonObject bottleneckFromSnapshot() {
    try {
      com.google.gson.JsonObject snap = com.google.gson.JsonParser.parseString(getUtilizationSnapshot())
          .getAsJsonObject();
      if (snap.has("bottleneck") && snap.get("bottleneck").isJsonObject()) {
        return snap.getAsJsonObject("bottleneck");
      }
    } catch (RuntimeException ex) {
      // ignore
    }
    return null;
  }

  /**
   * Copies bottleneck name / constraint / utilisation from a bottleneck object into the result root.
   *
   * @param root the result object to populate
   * @param bottleneck the bottleneck object, or null
   */
  private void mergeBottleneck(com.google.gson.JsonObject root, com.google.gson.JsonObject bottleneck) {
    if (bottleneck == null) {
      return;
    }
    if (bottleneck.has("name")) {
      root.addProperty("bindingUnit", bottleneck.get("name").getAsString());
    }
    if (bottleneck.has("limitingConstraint") && !bottleneck.get("limitingConstraint").isJsonNull()) {
      root.addProperty("bindingConstraint", bottleneck.get("limitingConstraint").getAsString());
    }
    if (bottleneck.has("utilizationPercent")) {
      root.addProperty("bindingUtilizationPercent", readDouble(bottleneck, "utilizationPercent"));
    }
  }

  /**
   * Resolves a snapshot scope string to a list of (possibly area-qualified) unit names.
   *
   * @param scope unit, area, area::unit, "*", or null
   * @return list of unit addresses to include
   */
  private List<String> resolveScope(String scope) {
    if (scope == null || "*".equals(scope) || scope.trim().isEmpty()) {
      return getUnitList();
    }
    // Try as area name (multi-area only)
    if (processModel != null && !scope.contains(AREA_SEPARATOR) && !scope.contains(".")) {
      List<String> areas = processModel.getProcessSystemNames();
      if (areas.contains(scope)) {
        return getUnitList(scope);
      }
    }
    // Treat as a single unit address
    List<String> single = new ArrayList<String>(1);
    single.add(scope);
    return single;
  }

  /**
   * Removes a unit-name prefix from a variable address, leaving the property path.
   *
   * @param address full variable address
   * @param unitAddr unit prefix (possibly area-qualified)
   * @return the property portion of the address
   */
  private String stripUnitPrefix(String address, String unitAddr) {
    String localAddr = address;
    if (localAddr.startsWith(unitAddr + ".")) {
      return localAddr.substring(unitAddr.length() + 1);
    }
    return localAddr;
  }

  // ----------------------------- Describe / discovery ------------------------------

  /**
   * Returns a single JSON manifest describing the entire flowsheet schema: areas (if any), units with type and
   * variables, and stable schema version. This is the recommended single-tool-call discovery endpoint for LLM agents.
   *
   * @return JSON string with schema, areas, units, and variable descriptors
   */
  public String describe() {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("multiArea", isMultiArea());
    root.addProperty("dirty", dirty);

    if (isMultiArea()) {
      com.google.gson.JsonArray areasArr = new com.google.gson.JsonArray();
      for (String a : getAreaList()) {
        areasArr.add(a);
      }
      root.add("areas", areasArr);
    }

    com.google.gson.JsonArray unitsArr = new com.google.gson.JsonArray();
    for (String unitAddr : getUnitList()) {
      com.google.gson.JsonObject u = new com.google.gson.JsonObject();
      u.addProperty("name", unitAddr);
      try {
        u.addProperty("type", getEquipmentType(unitAddr));
      } catch (Exception e) {
        // ignore
      }
      com.google.gson.JsonArray varsArr = new com.google.gson.JsonArray();
      try {
        for (SimulationVariable v : getVariableList(unitAddr)) {
          com.google.gson.JsonObject vo = new com.google.gson.JsonObject();
          vo.addProperty("address", v.getAddress());
          vo.addProperty("name", v.getName());
          vo.addProperty("type", v.getType().name());
          if (v.getDefaultUnit() != null) {
            vo.addProperty("unit", v.getDefaultUnit());
          }
          if (v.getDescription() != null) {
            vo.addProperty("description", v.getDescription());
          }
          if (v.getUnitFamily() != null) {
            vo.addProperty("unitFamily", v.getUnitFamily());
          }
          if (v.getCategory() != null) {
            vo.addProperty("category", v.getCategory());
          }
          varsArr.add(vo);
        }
      } catch (Exception e) {
        // ignore unit
      }
      u.add("variables", varsArr);
      unitsArr.add(u);
    }
    root.add("units", unitsArr);
    return root.toString();
  }

  // ----------------------------- Topology / connections ------------------------------

  /**
   * Returns a JSON description of the flowsheet topology: equipment with their declared inlet and outlet streams, and
   * explicit {@link neqsim.process.processmodel.ProcessConnection ProcessConnection} edges when available.
   *
   * @return JSON string {@code {schemaVersion, equipment:[{name, type, inlets, outlets}], connections:[{source, target,
   * type, label}]}}
   */
  public String getTopology() {
    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    com.google.gson.JsonArray equipArr = new com.google.gson.JsonArray();

    List<ProcessSystem> systems = new ArrayList<ProcessSystem>();
    if (processModel != null) {
      for (String a : processModel.getProcessSystemNames()) {
        systems.add(processModel.get(a));
      }
    } else {
      systems.add(processSystem);
    }

    for (ProcessSystem sys : systems) {
      for (ProcessEquipmentInterface unit : sys.getUnitOperations()) {
        com.google.gson.JsonObject u = new com.google.gson.JsonObject();
        u.addProperty("name", unit.getName());
        u.addProperty("type", unit.getClass().getSimpleName());
        com.google.gson.JsonArray inlets = new com.google.gson.JsonArray();
        com.google.gson.JsonArray outlets = new com.google.gson.JsonArray();
        try {
          for (StreamInterface s : unit.getInletStreams()) {
            if (s != null) {
              inlets.add(s.getName());
            }
          }
        } catch (Exception e) {
          // ignore - not all equipment exposes inlets
        }
        try {
          for (StreamInterface s : unit.getOutletStreams()) {
            if (s != null) {
              outlets.add(s.getName());
            }
          }
        } catch (Exception e) {
          // ignore
        }
        u.add("inlets", inlets);
        u.add("outlets", outlets);
        equipArr.add(u);
      }
    }
    root.add("equipment", equipArr);

    com.google.gson.JsonArray connsArr = new com.google.gson.JsonArray();
    try {
      List<neqsim.process.processmodel.ProcessConnection> conns = (processSystem != null)
          ? processSystem.getConnections()
          : null;
      if (conns != null) {
        for (neqsim.process.processmodel.ProcessConnection c : conns) {
          com.google.gson.JsonObject co = new com.google.gson.JsonObject();
          co.addProperty("source", c.getSourceEquipment());
          co.addProperty("target", c.getTargetEquipment());
          if (c.getType() != null) {
            co.addProperty("type", c.getType().name());
          }
          if (c.getSourcePort() != null) {
            co.addProperty("sourcePort", c.getSourcePort());
          }
          if (c.getTargetPort() != null) {
            co.addProperty("targetPort", c.getTargetPort());
          }
          connsArr.add(co);
        }
      }
    } catch (Exception e) {
      // ignore - connections are optional metadata
    }
    root.add("connections", connsArr);

    return root.toString();
  }

  /**
   * Returns the upstream and downstream neighbors of a unit, derived from its inlet and outlet streams. Useful for
   * multi-hop agent reasoning ("what feeds the HP separator?").
   *
   * @param unitName unit name (or area-qualified unit name in multi-area mode)
   * @return JSON string {@code {unit, upstream:[...], downstream:[...]}}
   * @throws IllegalArgumentException if the unit cannot be resolved
   */
  public String getNeighbors(String unitName) {
    String areaName = null;
    String localName = unitName;
    int areaSepIdx = unitName.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      areaName = unitName.substring(0, areaSepIdx);
      localName = unitName.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    ProcessEquipmentInterface target = findUnit(areaName, localName);

    java.util.Set<String> inletStreamNames = new java.util.LinkedHashSet<String>();
    java.util.Set<String> outletStreamNames = new java.util.LinkedHashSet<String>();
    try {
      for (StreamInterface s : target.getInletStreams()) {
        if (s != null) {
          inletStreamNames.add(s.getName());
        }
      }
    } catch (Exception e) {
      // ignore
    }
    try {
      for (StreamInterface s : target.getOutletStreams()) {
        if (s != null) {
          outletStreamNames.add(s.getName());
        }
      }
    } catch (Exception e) {
      // ignore
    }

    com.google.gson.JsonObject root = new com.google.gson.JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("unit", unitName);
    com.google.gson.JsonArray up = new com.google.gson.JsonArray();
    com.google.gson.JsonArray down = new com.google.gson.JsonArray();

    List<ProcessSystem> systems = new ArrayList<ProcessSystem>();
    if (processModel != null) {
      for (String a : processModel.getProcessSystemNames()) {
        systems.add(processModel.get(a));
      }
    } else {
      systems.add(processSystem);
    }

    for (ProcessSystem sys : systems) {
      for (ProcessEquipmentInterface other : sys.getUnitOperations()) {
        if (other == target) {
          continue;
        }
        try {
          for (StreamInterface s : other.getOutletStreams()) {
            if (s != null && inletStreamNames.contains(s.getName())) {
              up.add(other.getName());
              break;
            }
          }
        } catch (Exception e) {
          // ignore
        }
        try {
          for (StreamInterface s : other.getInletStreams()) {
            if (s != null && outletStreamNames.contains(s.getName())) {
              down.add(other.getName());
              break;
            }
          }
        } catch (Exception e) {
          // ignore
        }
      }
    }
    root.add("upstream", up);
    root.add("downstream", down);
    return root.toString();
  }

  // ----------------------------- Structured / composition / vector access ------------------------

  /**
   * Returns a structured JSON element for a variable address. Unlike {@link #getVariableValue(String, String)} which is
   * scalar-only, this method supports vector and object-valued variables such as stream compositions, per-phase
   * properties, and K-values.
   *
   * <p>
   * <strong>Supported address suffixes</strong> (case-insensitive):
   * </p>
   * <ul>
   * <li>{@code <unit>.<stream>.composition} → object {component: moleFraction}</li>
   * <li>{@code <unit>.<stream>.molarComposition} → same as composition</li>
   * <li>{@code <unit>.<stream>.massComposition} → object {component: massFraction}</li>
   * <li>{@code <unit>.<stream>.components} → array of component names</li>
   * <li>{@code <unit>.<stream>.phaseFractions} → object {gas, oil, aqueous} mole fractions</li>
   * <li>{@code <unit>.<stream>.kvalues} → object {component: K}</li>
   * </ul>
   *
   * <p>
   * Any address not matching one of these patterns is delegated to {@link #getVariableValue(String, String)} and
   * wrapped as a JSON number.
   * </p>
   *
   * @param address the dot-notation address
   * @return Gson {@code JsonElement} (object, array, or primitive number)
   * @throws IllegalArgumentException if the address cannot be resolved
   */
  public com.google.gson.JsonElement getStructured(String address) {
    if (address == null || address.trim().isEmpty()) {
      throw new IllegalArgumentException("Address must not be null or empty");
    }
    String localAddress = address;
    String areaName = null;
    int areaSepIdx = address.indexOf(AREA_SEPARATOR);
    if (areaSepIdx >= 0) {
      areaName = address.substring(0, areaSepIdx);
      localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
    }
    String[] parts = localAddress.split("\\.", 3);
    if (parts.length == 3) {
      String last = parts[2].toLowerCase(java.util.Locale.ROOT);
      ProcessEquipmentInterface unit = findUnit(areaName, parts[0]);
      StreamInterface stream = resolveStreamPort(unit, parts[1]);
      if (stream == null) {
        throw new IllegalArgumentException("Stream port not found: " + parts[1] + " on unit " + parts[0]);
      }
      neqsim.thermo.system.SystemInterface fluid = stream.getFluid();
      if ("composition".equals(last) || "molarcomposition".equals(last)) {
        return compositionJson(fluid, false);
      }
      if ("masscomposition".equals(last)) {
        return compositionJson(fluid, true);
      }
      if ("components".equals(last)) {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
          arr.add(fluid.getComponent(i).getComponentName());
        }
        return arr;
      }
      if ("phasefractions".equals(last)) {
        com.google.gson.JsonObject obj = new com.google.gson.JsonObject();
        for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
          obj.addProperty(fluid.getPhase(i).getPhaseTypeName(), fluid.getBeta(i));
        }
        return obj;
      }
      if ("kvalues".equals(last)) {
        com.google.gson.JsonObject obj = new com.google.gson.JsonObject();
        if (fluid.getNumberOfPhases() >= 2) {
          for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
            double yi = fluid.getPhase(0).getComponent(i).getx();
            double xi = fluid.getPhase(1).getComponent(i).getx();
            obj.addProperty(fluid.getComponent(i).getComponentName(), xi > 0.0 ? yi / xi : Double.NaN);
          }
        }
        return obj;
      }
    }
    // Fallback to scalar
    double v = getVariableValue(address, null);
    return new com.google.gson.JsonPrimitive(v);
  }

  /**
   * Builds a {component → fraction} JSON object for a fluid.
   *
   * @param fluid the thermo system
   * @param mass if {@code true} returns mass fractions, otherwise mole fractions (overall)
   * @return JSON object
   */
  private com.google.gson.JsonObject compositionJson(neqsim.thermo.system.SystemInterface fluid, boolean mass) {
    com.google.gson.JsonObject obj = new com.google.gson.JsonObject();
    double totalMoles = fluid.getTotalNumberOfMoles();
    double totalMass = 0.0;
    if (mass) {
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        totalMass += fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
      }
    }
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double frac;
      if (mass) {
        double m = fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
        frac = totalMass > 0.0 ? m / totalMass : 0.0;
      } else {
        frac = totalMoles > 0.0 ? fluid.getComponent(i).getNumberOfmoles() / totalMoles : 0.0;
      }
      obj.addProperty(fluid.getComponent(i).getComponentName(), frac);
    }
    return obj;
  }

  // ----------------------------- Address validation ------------------------------

  /**
   * Validates an address without throwing. Returns {@code null} if the address resolves, or a diagnostic describing why
   * it does not.
   *
   * @param address the dot-notation address
   * @return diagnostic on failure, {@code null} on success
   */
  public AutomationDiagnostics.DiagnosticResult validateAddress(String address) {
    if (address == null || address.trim().isEmpty()) {
      return new AutomationDiagnostics.DiagnosticResult(AutomationDiagnostics.ErrorCategory.INVALID_ADDRESS_FORMAT,
          address == null ? "" : address, "Address must not be null or empty", new ArrayList<String>(), null,
          "Pass a non-empty address of the form 'unit.property' or 'unit.port.property'.",
          new LinkedHashMap<String, Object>());
    }
    try {
      // Resolve unit (and stream port if present) without touching property
      String localAddress = address;
      String areaName = null;
      int areaSepIdx = address.indexOf(AREA_SEPARATOR);
      if (areaSepIdx >= 0) {
        areaName = address.substring(0, areaSepIdx);
        localAddress = address.substring(areaSepIdx + AREA_SEPARATOR.length());
      }
      String[] parts = localAddress.split("\\.", 3);
      ProcessEquipmentInterface unit = findUnit(areaName, parts[0]);
      if (parts.length == 3) {
        StreamInterface s = resolveStreamPort(unit, parts[1]);
        if (s == null) {
          return diagnoseAndAttemptRecovery(address,
              new IllegalArgumentException("Stream port not found: " + parts[1]));
        }
      }
      return null;
    } catch (IllegalArgumentException e) {
      return diagnoseAndAttemptRecovery(address, e);
    }
  }

  /**
   * Returns the units that {@link #getVariableValue(String, String)} accepts for an address. An agent can also pass
   * {@code null} to use the default unit.
   *
   * @param address dot-notation address
   * @return the accepted units, empty when the address cannot be read or the units are not listed here
   */
  public List<String> getAllowedUnits(String address) {
    try {
      Reading reading = read(address, null);
      if (reading.quantity() != null) {
        return reading.quantity().unitNames();
      }
      if (address.contains("." + MOLE_FRACTION_PREFIX)) {
        return new ArrayList<String>(java.util.Arrays.asList("fraction", "mol%", "ppm"));
      }
      if (address.endsWith(".flowRate")) {
        return new ArrayList<String>(FLOW_UNITS);
      }
    } catch (RuntimeException unreadable) {
      logger.debug("No units for {}", address, unreadable);
    }
    return new ArrayList<String>();
  }

  /** Flow units that every fluid converts. */
  private static final List<String> FLOW_UNITS = java.util.Collections.unmodifiableList(
      java.util.Arrays.asList("kg/hr", "kg/sec", "kg/min", "kg/day", "m3/hr", "m3/sec", "m3/min", "m3/day", "Sm3/hr",
          "Sm3/sec", "Sm3/min", "Sm3/day", "MSm3/day", "MSm3/hr", "idSm3/hr", "mole/sec", "kmole/hr", "lb/hr"));
}
