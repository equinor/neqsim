package neqsim.process.equipment.util;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Adjuster class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Adjuster extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Adjuster.class);

  /** Equipment whose variable is adjusted. */
  ProcessEquipmentInterface adjustedEquipment = null;
  /** Equipment supplying the target value. */
  ProcessEquipmentInterface targetEquipment = null;

  /** Name of the variable being adjusted. */
  String adjustedVariable = "";
  /** Unit of the variable being adjusted. */
  String adjustedVariableUnit = "";
  /** Maximum permitted value of the adjusted variable. */
  double maxAdjustedValue = 1e10;
  /** Minimum permitted value of the adjusted variable. */
  double minAdjustedValue = -1e10;
  /** Name of the target variable. */
  String targetVariable = "";
  /** Phase from which the target variable is read. */
  String targetPhase = "";
  /** Component used when reading a component-specific target variable. */
  String targetComponent = "";

  /** Desired target value. */
  double targetValue = 0.0;
  /** Unit of the desired target value. */
  String targetUnit = "";
  /** Convergence tolerance for the adjustment residual. */
  private double tolerance = 1e-6;
  /** Current input value applied to the adjusted variable. */
  volatile double inputValue = 0.0;
  /** Input value from the previous adjustment iteration. */
  double oldInputValue = 0.0;
  /** Current target residual. */
  private double error = 1e6;
  /** Target residual from the previous adjustment iteration. */
  private double oldError = 1.0e6;
  /** Whether a prior sample is available for progress detection. */
  private volatile boolean hasPreviousSample;
  /** Whether the current input is limited by a configured bound. */
  private volatile boolean boundLimited;
  /** Whether a stalled-adjustment warning has already been logged. */
  private volatile boolean stallReported;
  /** Upper bound on the relative size of an adjustment step. */
  private static final double MAX_RELATIVE_STEP = 0.5;
  /** Whether the adjuster activates when the residual is below its target. */
  private boolean activateWhenLess = false;
  /** Whether the adjuster is currently active. */
  private boolean active = true;
  /** Function that calculates the target value from the target equipment. */
  private transient Function<ProcessEquipmentInterface, Double> targetValueCalculator;
  /** Function that reads the adjusted value from the adjusted equipment. */
  private transient Function<ProcessEquipmentInterface, Double> adjustedValueGetter;
  /** Function that writes the adjusted value to the adjusted equipment. */
  private transient BiConsumer<ProcessEquipmentInterface, Double> adjustedValueSetter;

  /**
   * Constructor for Adjuster.
   *
   * @param name a {@link java.lang.String} object
   */
  public Adjuster(String name) {
    super(name);
  }

  /**
   * Allow round-off from flow unit conversions without treating a nearby interior point as a limit.
   *
   * @param limit lower or upper bound
   * @return whether the current input is on this finite limit
   */
  private boolean atLimit(double limit) {
    return Double.isFinite(limit) && Math.abs(inputValue - limit) <= 8.0 * Math.ulp(limit);
  }

  /**
   * Probe toward the interior to measure the sign of the gain, including for a zero starting value. A larger flow can
   * reduce downstream pressure, so the residual alone cannot give the direction.
   *
   * @return first trial value inside the interval
   */
  private double inwardProbe() {
    double step = Math.min(Math.max(0.01 * Math.abs(inputValue), 1e-3), 0.5 * (maxAdjustedValue - minAdjustedValue));
    return atLimit(maxAdjustedValue) ? inputValue - step : inputValue + step;
  }

  /**
   * Record a stalled adjustment once until progress resumes. Keep the measured residual visible.
   */
  private void reportStall() {
    if (!stallReported) {
      logger.warn("Adjuster {} cannot establish a direction at input {} with target residual {}", getName(), inputValue,
          error);
      stallReported = true;
    }
  }

  /**
   * Helper method to get a StreamInterface from equipment. If the equipment is a StreamInterface, returns it directly.
   * Otherwise, tries to get the outlet stream from TwoPortInterface or MixerInterface.
   *
   * @param equipment the equipment to get stream from
   * @return StreamInterface or null if not available
   */
  private StreamInterface getStreamFromEquipment(ProcessEquipmentInterface equipment) {
    if (equipment instanceof StreamInterface) {
      return (StreamInterface) equipment;
    } else if (equipment instanceof TwoPortInterface) {
      return ((TwoPortInterface) equipment).getOutletStream();
    } else if (equipment instanceof MixerInterface) {
      return ((MixerInterface) equipment).getOutletStream();
    }
    return null;
  }

  /**
   * setAdjustedVariable.
   *
   * @param adjustedEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param adjstedVariable a {@link java.lang.String} object
   * @param unit a string
   */
  public void setAdjustedVariable(ProcessEquipmentInterface adjustedEquipment, String adjstedVariable, String unit) {
    this.adjustedEquipment = adjustedEquipment;
    this.adjustedVariable = adjstedVariable;
    this.adjustedVariableUnit = unit;
  }

  /**
   * setAdjustedVariable.
   *
   * @param adjustedEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param adjstedVariable a {@link java.lang.String} object
   */
  public void setAdjustedVariable(ProcessEquipmentInterface adjustedEquipment, String adjstedVariable) {
    this.adjustedEquipment = adjustedEquipment;
    this.adjustedVariable = adjstedVariable;
  }

  /**
   * setAdjustedVariable.
   *
   * @param adjustedEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public void setAdjustedVariable(ProcessEquipmentInterface adjustedEquipment) {
    this.adjustedEquipment = adjustedEquipment;
  }

  /**
   * Setter for the field <code>targetVariable</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public void setTargetVariable(ProcessEquipmentInterface targetEquipment) {
    this.targetEquipment = targetEquipment;
  }

  /**
   * Setter for the field <code>targetVariable</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param targetVariable a {@link java.lang.String} object
   */
  public void setTargetVariable(ProcessEquipmentInterface targetEquipment, String targetVariable) {
    this.targetEquipment = targetEquipment;
    this.targetVariable = targetVariable;
  }

  /**
   * Setter for the field <code>targetVariable</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param targetVariable a {@link java.lang.String} object
   * @param targetValue a double
   * @param targetUnit a {@link java.lang.String} object
   */
  public void setTargetVariable(ProcessEquipmentInterface targetEquipment, String targetVariable, double targetValue,
      String targetUnit) {
    this.targetEquipment = targetEquipment;
    this.targetVariable = targetVariable;
    this.targetValue = targetValue;
    this.targetUnit = targetUnit;
  }

  /**
   * Setter for the field <code>targetVariable</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param targetVariable a {@link java.lang.String} object
   * @param targetValue a double
   * @param targetUnit a {@link java.lang.String} object
   * @param targetPhase a {@link java.lang.String} object
   */
  public void setTargetVariable(ProcessEquipmentInterface targetEquipment, String targetVariable, double targetValue,
      String targetUnit, String targetPhase) {
    this.targetEquipment = targetEquipment;
    this.targetVariable = targetVariable;
    this.targetValue = targetValue;
    this.targetUnit = targetUnit;
    this.targetPhase = targetPhase;
  }

  /**
   * Setter for the field <code>targetVariable</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   * @param targetVariable a {@link java.lang.String} object
   * @param targetValue a double
   * @param targetUnit a {@link java.lang.String} object
   * @param targetPhase a {@link java.lang.String} object
   * @param targetComponent a {@link java.lang.String} object
   */
  public void setTargetVariable(ProcessEquipmentInterface targetEquipment, String targetVariable, double targetValue,
      String targetUnit, String targetPhase, String targetComponent) {
    this.targetEquipment = targetEquipment;
    this.targetVariable = targetVariable;
    this.targetValue = targetValue;
    this.targetUnit = targetUnit;
    this.targetPhase = targetPhase;
    this.targetComponent = targetComponent;
  }

  /**
   * Setter for the field <code>targetValue</code>.
   *
   * @param targetValue a double
   */
  public void setTargetValue(double targetValue) {
    this.targetValue = targetValue;
  }

  /**
   * Setter for the field <code>adjustedEquipment</code>.
   *
   * @param adjustedEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public void setAdjustedEquipment(ProcessEquipmentInterface adjustedEquipment) {
    this.adjustedEquipment = adjustedEquipment;
  }

  /**
   * Setter for the field <code>targetEquipment</code>.
   *
   * @param targetEquipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public void setTargetEquipment(ProcessEquipmentInterface targetEquipment) {
    this.targetEquipment = targetEquipment;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Skip adjustment if not active
    if (!active) {
      setCalculationIdentifier(id);
      return;
    }

    boolean wasBoundLimited = boundLimited;
    boundLimited = false;
    oldError = error;

    // Get streams from equipment (handles both Stream and other equipment types)
    StreamInterface adjustedStream = getStreamFromEquipment(adjustedEquipment);
    StreamInterface targetStream = getStreamFromEquipment(targetEquipment);

    // Only require adjustedStream when NOT using custom functional interfaces
    if (adjustedStream == null && adjustedValueGetter == null) {
      logger.error("Adjuster: Cannot get stream from adjusted equipment: "
          + (adjustedEquipment != null ? adjustedEquipment.getName() : "null"));
      setCalculationIdentifier(id);
      return;
    }

    if (adjustedValueGetter != null) {
      inputValue = adjustedValueGetter.apply(adjustedEquipment);
    } else if (adjustedVariable.equals("mass flow")) {
      inputValue = adjustedStream.getThermoSystem().getFlowRate("kg/hr");
    } else if (adjustedVariable.equals("flow") && adjustedVariableUnit != null && !adjustedVariableUnit.isEmpty()) {
      inputValue = adjustedStream.getThermoSystem().getFlowRate(adjustedVariableUnit);
    } else if (adjustedVariable.equals("pressure") && adjustedVariableUnit != null && !adjustedVariableUnit.isEmpty()) {
      inputValue = adjustedStream.getPressure(adjustedVariableUnit);
    } else if (adjustedVariable.equals("temperature") && adjustedVariableUnit != null
        && !adjustedVariableUnit.isEmpty()) {
      inputValue = adjustedStream.getTemperature(adjustedVariableUnit);
    } else {
      inputValue = adjustedStream.getThermoSystem().getNumberOfMoles();
    }

    double targetValueCurrent = 0.0;
    if (targetValueCalculator != null) {
      targetValueCurrent = targetValueCalculator.apply(targetEquipment);
    } else if (targetStream == null) {
      logger.error("Adjuster: Cannot get stream from target equipment: "
          + (targetEquipment != null ? targetEquipment.getName() : "null"));
      setCalculationIdentifier(id);
      return;
    } else if (targetVariable.equals("mass fraction") && !targetPhase.equals("") && !targetComponent.equals("")) {
      targetValueCurrent = targetStream.getThermoSystem().getPhase(targetPhase).getWtFrac(targetComponent);
    } else if (targetVariable.equals("gasVolumeFlow")) {
      targetValueCurrent = targetStream.getThermoSystem().getFlowRate(targetUnit);
    } else if (targetVariable.equals("pressure")) {
      targetValueCurrent = targetStream.getThermoSystem().getPressure(targetUnit);
    } else {
      targetValueCurrent = targetStream.getThermoSystem().getVolume(targetUnit);
    }

    double deviation = targetValue - targetValueCurrent;
    error = deviation;
    if (activateWhenLess && deviation < 0.0) {
      error = 0.0;
    }
    if (Math.abs(error) < tolerance) {
      // The stream already corresponds to the measured output. Do not apply an unevaluated last step.
      hasPreviousSample = false;
      stallReported = false;
      setCalculationIdentifier(id);
      return;
    }

    boolean atBound = atLimit(minAdjustedValue) || atLimit(maxAdjustedValue);
    if (wasBoundLimited && atBound && inputValue == oldInputValue && error == oldError) {
      boundLimited = true;
      setCalculationIdentifier(id);
      return;
    }
    if (!Double.isFinite(inputValue) || !Double.isFinite(error) || minAdjustedValue == maxAdjustedValue) {
      hasPreviousSample = false;
      reportStall();
      setCalculationIdentifier(id);
      return;
    }
    if (hasPreviousSample && Math.abs(inputValue - oldInputValue) < 1e-12) {
      // A clamped or ignored step supplies no derivative information.
      if (atBound) {
        reportStall();
      }
      hasPreviousSample = false;
    }

    double newAdjustedValue = inputValue;

    if (!hasPreviousSample) {
      if (atBound) {
        newAdjustedValue = inwardProbe();
      } else if (adjustedValueSetter != null) {
        double perturbation = inputValue * 0.01 * Math.signum(deviation);
        if (Math.abs(perturbation) < 1e-6) {
          perturbation = 1e-3 * Math.signum(deviation);
        }
        newAdjustedValue = inputValue + perturbation;
      } else if (adjustedVariable.equals("mass flow")) {
        newAdjustedValue = inputValue + deviation;
      } else if (adjustedVariable.equals("flow") && adjustedVariableUnit != null && !adjustedVariableUnit.isEmpty()) {
        newAdjustedValue = inputValue + Math.signum(deviation) * inputValue / 100.0;
      } else if (adjustedVariable.equals("pressure") && adjustedVariableUnit != null
          && !adjustedVariableUnit.isEmpty()) {
        newAdjustedValue = inputValue + deviation / 10.0;
      } else if (adjustedVariable.equals("temperature") && adjustedVariableUnit != null
          && !adjustedVariableUnit.isEmpty()) {
        newAdjustedValue = inputValue + deviation / 10.0;
      } else {
        newAdjustedValue = inputValue + deviation;
      }
    } else {
      double slope = (error - oldError) / (inputValue - oldInputValue);
      if (!Double.isFinite(slope) || Math.abs(slope) < 1e-12) {
        reportStall();
        hasPreviousSample = false;
        setCalculationIdentifier(id);
        return;
      }
      // Secant correction for the residual r = target - measured. A constrained solution requires a
      // measured slope from a distinct feasible input and a correction pointing outside the interval.
      double step = -error / slope;
      if (oldInputValue >= minAdjustedValue && oldInputValue <= maxAdjustedValue
          && ((atLimit(maxAdjustedValue) && step > 0.0) || (atLimit(minAdjustedValue) && step < 0.0))) {
        boundLimited = true;
        oldInputValue = inputValue;
        hasPreviousSample = false;
        stallReported = false;
        setCalculationIdentifier(id);
        return;
      }
      double maxStep = Math.max(Math.abs(inputValue) * MAX_RELATIVE_STEP, 1e-6);
      newAdjustedValue = inputValue + Math.max(-maxStep, Math.min(maxStep, step));
      stallReported = false;
    }

    newAdjustedValue = Math.max(minAdjustedValue, Math.min(maxAdjustedValue, newAdjustedValue));

    // Apply the new adjusted value
    if (adjustedValueSetter != null) {
      adjustedValueSetter.accept(adjustedEquipment, newAdjustedValue);
    } else if (adjustedVariable.equals("mass flow")) {
      adjustedStream.getThermoSystem().setTotalFlowRate(newAdjustedValue, "kg/hr");
    } else if (adjustedVariable.equals("flow") && adjustedVariableUnit != null && !adjustedVariableUnit.isEmpty()) {
      adjustedStream.getThermoSystem().setTotalFlowRate(newAdjustedValue, adjustedVariableUnit);
    } else if (adjustedVariable.equals("pressure") && adjustedVariableUnit != null && !adjustedVariableUnit.isEmpty()) {
      adjustedStream.setPressure(newAdjustedValue, adjustedVariableUnit);
    } else if (adjustedVariable.equals("temperature") && adjustedVariableUnit != null
        && !adjustedVariableUnit.isEmpty()) {
      adjustedStream.setTemperature(newAdjustedValue, adjustedVariableUnit);
    } else {
      adjustedStream.getThermoSystem().setTotalFlowRate(newAdjustedValue, "mol/sec");
    }

    oldInputValue = inputValue;
    hasPreviousSample = true;

    setCalculationIdentifier(id);
  }

  /**
   * Checks for a satisfied target, an inactive minimum constraint or a locally bound-limited solution.
   *
   * @return true if no further adjustment is requested
   */
  @Override
  public boolean solved() {
    return Math.abs(error) < tolerance || boundLimited;
  }

  /**
   * Distinguish a constrained solution from a target met within tolerance. The local secant assumes a monotone response
   * and cannot rule out other roots of a non-monotone process.
   *
   * @return true when the last measured correction pointed out of the feasible interval at a bound
   */
  public boolean isBoundLimited() {
    return boundLimited;
  }

  /**
   * Checks if this Adjuster is active.
   *
   * <p>
   * When inactive, the Adjuster will not perform any adjustments during process runs.
   * </p>
   *
   * @return true if the Adjuster is active, false otherwise
   */
  @Override
  public boolean isActive() {
    return active;
  }

  /**
   * Sets the active state of this Adjuster.
   *
   * <p>
   * This can be used to temporarily disable an Adjuster during optimization to prevent it from interfering with the
   * optimization search.
   * </p>
   *
   * @param active true to enable the Adjuster, false to disable
   */
  public void setActive(boolean active) {
    if (this.active != active) {
      hasPreviousSample = false;
      boundLimited = false;
    }
    this.active = active;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
  }

  /**
   * Getter for the field <code>tolerance</code>.
   *
   * @return a double
   */
  public double getTolerance() {
    return tolerance;
  }

  /**
   * Setter for the field <code>tolerance</code>.
   *
   * @param tolerance the tolerance to set
   */
  public void setTolerance(double tolerance) {
    this.tolerance = tolerance;
  }

  /**
   * Getter for the field <code>error</code>.
   *
   * @return the error
   */
  public double getError() {
    return error;
  }

  /**
   * Setter for the field <code>error</code>.
   *
   * @param error the error to set
   */
  public void setError(double error) {
    this.error = error;
    boundLimited = false;
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    // test code for adjuster...
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkEos((273.15 + 25.0), 20.00);
    testSystem.addComponent("methane", 1000.00);
    testSystem.createDatabase(true);
    testSystem.setMixingRule(2);

    Stream stream_1 = new Stream("Stream1", testSystem);
    Adjuster adjuster1 = new Adjuster("adjuster");
    adjuster1.setAdjustedVariable(stream_1, "molarFlow");
    adjuster1.setTargetVariable(stream_1, "gasVolumeFlow", 10.0, "MSm3/day", "");

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(stream_1);
    operations.add(adjuster1);

    operations.run();
  }

  /**
   * isActivateWhenLess.
   *
   * @return a boolean
   */
  public boolean isActivateWhenLess() {
    return activateWhenLess;
  }

  /**
   * Setter for the field <code>activateWhenLess</code>.
   *
   * @param activateWhenLess a boolean
   */
  public void setActivateWhenLess(boolean activateWhenLess) {
    this.activateWhenLess = activateWhenLess;
  }

  /**
   * Setter for the field <code>maxAdjustedValue</code>.
   *
   * @param maxVal a double
   */
  public void setMaxAdjustedValue(double maxVal) {
    maxAdjustedValue = maxVal;
    if (maxAdjustedValue < minAdjustedValue) {
      minAdjustedValue = maxAdjustedValue;
    }
  }

  /**
   * Setter for the field <code>minAdjustedValue</code>.
   *
   * @param minVal a double
   */
  public void setMinAdjustedValue(double minVal) {
    minAdjustedValue = minVal;
    if (minAdjustedValue > maxAdjustedValue) {
      maxAdjustedValue = minAdjustedValue;
    }
  }

  /**
   * Getter for the field <code>maxAdjustedValue</code>.
   *
   * @return a double
   */
  public double getMaxAdjustedValue() {
    return maxAdjustedValue;
  }

  /**
   * Getter for the field <code>minAdjustedValue</code>.
   *
   * @return a double
   */
  public double getMinAdjustedValue() {
    return minAdjustedValue;
  }

  /**
   * Returns the equipment whose variable is adjusted by this adjuster.
   *
   * @return the adjusted equipment, or null if not configured
   */
  public ProcessEquipmentInterface getAdjustedEquipment() {
    return adjustedEquipment;
  }

  /**
   * Returns the name of the adjusted variable, e.g. "pressure" or "temperature".
   *
   * @return the adjusted variable name (may be empty if not configured)
   */
  public String getAdjustedVariable() {
    return adjustedVariable;
  }

  /**
   * Returns the unit of measure used for the adjusted variable.
   *
   * @return the adjusted variable unit (may be empty if not configured)
   */
  public String getAdjustedVariableUnit() {
    return adjustedVariableUnit;
  }

  /**
   * Returns the equipment that holds the target variable this adjuster drives toward.
   *
   * @return the target equipment, or null if not configured
   */
  public ProcessEquipmentInterface getTargetEquipment() {
    return targetEquipment;
  }

  /**
   * Returns the name of the target variable the adjuster drives toward, e.g. "temperature".
   *
   * @return the target variable name (may be empty if not configured)
   */
  public String getTargetVariable() {
    return targetVariable;
  }

  /**
   * Setter for the field <code>targetValueCalculator</code>.
   *
   * @param targetValueCalculator a {@link java.util.function.Function} object
   */
  public void setTargetValueCalculator(Function<ProcessEquipmentInterface, Double> targetValueCalculator) {
    this.targetValueCalculator = targetValueCalculator;
  }

  /**
   * Setter for the field <code>targetValueCalculator</code>.
   *
   * @param targetValueCalculator a {@link java.util.function.Supplier} object
   */
  public void setTargetValueCalculator(Supplier<Double> targetValueCalculator) {
    this.targetValueCalculator = (eq) -> targetValueCalculator.get();
  }

  /**
   * Setter for the field <code>adjustedValueGetter</code>.
   *
   * @param adjustedValueGetter a {@link java.util.function.Function} object
   */
  public void setAdjustedValueGetter(Function<ProcessEquipmentInterface, Double> adjustedValueGetter) {
    this.adjustedValueGetter = adjustedValueGetter;
  }

  /**
   * Setter for the field <code>adjustedValueGetter</code>.
   *
   * @param adjustedValueGetter a {@link java.util.function.Supplier} object
   */
  public void setAdjustedValueGetter(Supplier<Double> adjustedValueGetter) {
    this.adjustedValueGetter = (eq) -> adjustedValueGetter.get();
  }

  /**
   * Setter for the field <code>adjustedValueSetter</code>.
   *
   * @param adjustedValueSetter a {@link java.util.function.BiConsumer} object
   */
  public void setAdjustedValueSetter(BiConsumer<ProcessEquipmentInterface, Double> adjustedValueSetter) {
    this.adjustedValueSetter = adjustedValueSetter;
  }

  /**
   * Setter for the field <code>adjustedValueSetter</code>.
   *
   * @param adjustedValueSetter a {@link java.util.function.Consumer} object
   */
  public void setAdjustedValueSetter(Consumer<Double> adjustedValueSetter) {
    this.adjustedValueSetter = (eq, val) -> adjustedValueSetter.accept(val);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the adjuster setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>Adjusted equipment is set</li>
   * <li>Target equipment or value is set</li>
   * <li>Tolerance is positive</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Adjuster has no name",
          "Set adjuster name in constructor: new Adjuster(\"MyAdjuster\")");
    }

    // Check: Adjusted equipment is set
    if (adjustedEquipment == null) {
      result.addError("adjusted", "No adjusted equipment set",
          "Set adjusted equipment: adjuster.setAdjustedVariable(equipment, \"variableName\")");
    }

    // Check: Target equipment or calculator is set
    if (targetEquipment == null && targetValueCalculator == null) {
      result.addWarning("target", "No target equipment or value calculator set",
          "Set target: adjuster.setTargetVariable(equipment, \"variableName\", targetValue)");
    }

    // Check: Adjusted variable is specified (if not using custom getter/setter)
    if (adjustedEquipment != null && adjustedValueGetter == null
        && (adjustedVariable == null || adjustedVariable.trim().isEmpty())) {
      result.addWarning("adjusted", "Adjusted variable name not specified",
          "Specify variable: adjuster.setAdjustedVariable(equipment, \"variableName\")");
    }

    // Check: Target variable is specified (if not using custom calculator)
    if (targetEquipment != null && targetValueCalculator == null
        && (targetVariable == null || targetVariable.trim().isEmpty())) {
      result.addWarning("target", "Target variable name not specified",
          "Specify variable: adjuster.setTargetVariable(equipment, \"variableName\", value)");
    }

    // Check: Tolerance is positive
    if (tolerance <= 0) {
      result.addError("tolerance", "Tolerance must be positive: " + tolerance,
          "Set positive tolerance: adjuster.setTolerance(1e-6)");
    }

    // Check: Min/max adjusted value bounds are consistent
    if (maxAdjustedValue <= minAdjustedValue) {
      result.addWarning("bounds",
          "Max adjusted value (" + maxAdjustedValue + ") <= min adjusted value (" + minAdjustedValue + ")",
          "Set consistent bounds: adjuster.setMaxAdjustedValue(max); adjuster.setMinAdjustedValue(min)");
    }

    return result;
  }
}
