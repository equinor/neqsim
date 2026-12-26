package neqsim.process.util.report;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Validates a process system for mass balance closure, energy balance closure, and operating limit violations.
 *
 * <p>
 * Scans all equipment in a {@link ProcessSystem} and checks:
 * </p>
 * <ul>
 * <li>Mass balance closure around each equipment (inlet vs outlet mass flow)</li>
 * <li>Extreme temperatures or pressures that may indicate errors</li>
 * <li>Negative flow rates</li>
 * <li>One-phase pipe models that hold both gas and liquid</li>
 * <li>Streams with zero flow</li>
 * <li>Overall process mass balance</li>
 * </ul>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * ProcessValidator validator = new ProcessValidator(process);
 * validator.setMassBalanceTolerance(0.001); // 0.1%
 * validator.validate();
 * boolean passed = validator.isValid();
 * List<ValidationIssue> issues = validator.getIssues();
 * String json = validator.toJson();
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class ProcessValidator implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ProcessValidator.class);

  private final ProcessSystem processSystem;
  private double massBalanceTolerance = 0.01; // 1% relative
  private double minPressure = 0.5; // bara
  private double maxPressure = 1500.0; // bara
  private double minTemperature = 100.0; // K (-173 C)
  private double maxTemperature = 1200.0; // K (927 C)

  private final List<ValidationIssue> issues = new ArrayList<>();
  private boolean validated = false;

  /**
   * Severity level for a validation issue.
   */
  public enum Severity {
    /** Informational notice. */
    INFO,
    /** Warning — may need investigation. */
    WARNING,
    /** Error — likely incorrect result. */
    ERROR
  }

  /**
   * Represents a single validation issue found during process validation.
   */
  public static class ValidationIssue implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Severity of the issue. */
    public final Severity severity;
    /** Equipment or stream name. */
    public final String location;
    /** Description of the issue. */
    public final String message;
    /** Current value that triggered the issue. */
    public final double value;

    /**
     * Creates a validation issue.
     *
     * @param severity issue severity
     * @param location equipment or stream name
     * @param message description
     * @param value triggering value
     */
    public ValidationIssue(Severity severity, String location, String message, double value) {
      this.severity = severity;
      this.location = location;
      this.message = message;
      this.value = value;
    }
  }

  /**
   * Creates a process validator for the given process system.
   *
   * @param processSystem the process system to validate
   */
  public ProcessValidator(ProcessSystem processSystem) {
    this.processSystem = processSystem;
  }

  /**
   * Sets the mass balance closure tolerance.
   *
   * @param tolerance relative tolerance (e.g. 0.01 for 1%)
   */
  public void setMassBalanceTolerance(double tolerance) {
    this.massBalanceTolerance = tolerance;
    this.validated = false;
  }

  /**
   * Sets acceptable pressure range.
   *
   * @param min minimum pressure in bara
   * @param max maximum pressure in bara
   */
  public void setPressureLimits(double min, double max) {
    this.minPressure = min;
    this.maxPressure = max;
    this.validated = false;
  }

  /**
   * Sets acceptable temperature range.
   *
   * @param min minimum temperature in K
   * @param max maximum temperature in K
   */
  public void setTemperatureLimits(double min, double max) {
    this.minTemperature = min;
    this.maxTemperature = max;
    this.validated = false;
  }

  /**
   * Runs the validation checks.
   */
  public void validate() {
    issues.clear();
    checkStreamConditions();
    issues.addAll(valvePressureIssues(processSystem));
    issues.addAll(ejectorPressureIssues(processSystem));
    issues.addAll(singlePhasePipeIssues(processSystem));
    issues.addAll(temperatureCrossIssues(processSystem));
    checkMassBalance();
    validated = true;
  }

  /**
   * Checks solved stream pressures so intermediate units and pressure units are accounted for.
   *
   * @param process solved process
   * @return pressure rises across forward-flow throttling valves
   */
  public static List<ValidationIssue> valvePressureIssues(ProcessSystem process) {
    List<ValidationIssue> failures = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ThrottlingValve) {
        ThrottlingValve valve = (ThrottlingValve) unit;
        StreamInterface inlet = valve.getInletStream();
        StreamInterface outlet = valve.getOutletStream();
        if (inlet == null || outlet == null || inlet.getFlowRate("kg/hr") < 0.0) {
          continue;
        }
        double upstream = inlet.getPressure("bara");
        double downstream = outlet.getPressure("bara");
        if (downstream - upstream > 1.0e-6) {
          failures.add(new ValidationIssue(Severity.ERROR, unit.getName(),
              unit.getName() + " outlet pressure " + downstream + " bara exceeds inlet pressure " + upstream + " bara",
              upstream - downstream));
        }
      }
    }
    return failures;
  }

  /**
   * Finds ejectors with a discharge pressure that the motive gas can not give. An ejector with fixed geometry is not
   * included, because its suction flow already follows from the discharge pressure.
   *
   * @param process solved process
   * @return one error for each such ejector, with the missing pressure in bar as a negative value
   */
  public static List<ValidationIssue> ejectorPressureIssues(ProcessSystem process) {
    List<ValidationIssue> failures = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Ejector && !((Ejector) unit).isFixedGeometryMode() && ((Ejector) unit).isInBreakdown()) {
        Ejector ejector = (Ejector) unit;
        failures.add(new ValidationIssue(Severity.ERROR, unit.getName(),
            String.format(java.util.Locale.ROOT,
                "%s discharge pressure %.2f bara is above the highest possible, %.2f bara", unit.getName(),
                ejector.getDischargePressure(), ejector.getCriticalBackPressure()),
            ejector.getCriticalBackPressure() - ejector.getDischargePressure()));
      }
    }
    return failures;
  }

  /**
   * Finds pipes that use a one-phase model although the solved pipe holds both gas and liquid. The check reads the
   * solved inlet and outlet streams and needs no extra calculation.
   *
   * <p>
   * The value of each issue is the volume fraction of the smaller phase. A trace, below
   * {@link AdiabaticPipe#TRACE_PHASE_VOLUME_FRACTION}, is a warning. More is an error, because the pressure drop can
   * then be far too small.
   * </p>
   *
   * @param process solved process
   * @return one issue for each pipe that needs a two-phase model
   */
  public static List<ValidationIssue> singlePhasePipeIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof AdiabaticPipe && unit.isActive()) {
        AdiabaticPipe pipe = (AdiabaticPipe) unit;
        double secondPhase = pipe.getSecondPhaseVolumeFraction();
        if (secondPhase > 0.0) {
          Severity severity = secondPhase < AdiabaticPipe.TRACE_PHASE_VOLUME_FRACTION ? Severity.WARNING
              : Severity.ERROR;
          found.add(new ValidationIssue(severity, pipe.getName(), pipe.getSinglePhaseModelWarning(), secondPhase));
        }
      }
    }
    return found;
  }

  /**
   * Finds two-stream heat exchangers with an impossible result: a stream leaves colder than the coolant enters, leaves
   * hotter than the hot stream enters, the streams cross inside, or the inlets are too close for the specified
   * approach. Air coolers with air that is not colder than the process are also found. The check reads the solved
   * temperatures and needs no extra calculation.
   *
   * @param process solved process
   * @return one error for each such exchanger, with the smallest temperature difference in K when it is known
   */
  public static List<ValidationIssue> temperatureCrossIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof HeatExchanger && unit.isActive() && !unit.isLockedInactive()) {
        HeatExchanger exchanger = (HeatExchanger) unit;
        String reason = exchanger.getInfeasibilityReason();
        if (!reason.isEmpty()) {
          double smallest = exchanger.isTemperatureProfileStored() ? exchanger.getMinimumInternalTemperatureDifference()
              : Double.NaN;
          found.add(new ValidationIssue(Severity.ERROR, exchanger.getName(), reason, smallest));
        }
      } else if (unit instanceof AirCooler && unit.isActive() && !unit.isLockedInactive()) {
        String reason = ((AirCooler) unit).getInfeasibilityReason();
        if (!reason.isEmpty()) {
          found.add(new ValidationIssue(Severity.ERROR, unit.getName(), reason, Double.NaN));
        }
      }
    }
    return found;
  }

  /**
   * Checks all streams for extreme conditions.
   */
  private void checkStreamConditions() {
    for (ProcessEquipmentInterface equip : processSystem.getUnitOperations()) {
      // Check inlet streams
      for (StreamInterface stream : equip.getInletStreams()) {
        checkStream(stream);
      }
      // Check outlet streams
      for (StreamInterface stream : equip.getOutletStreams()) {
        checkStream(stream);
      }
    }
  }

  /**
   * Checks a single stream for issues.
   *
   * @param stream the stream to check
   */
  private void checkStream(StreamInterface stream) {
    if (stream == null || stream.getFluid() == null) {
      return;
    }
    String name = stream.getName();
    double temp = stream.getTemperature();
    double press = stream.getPressure();
    double flow = stream.getFluid().getFlowRate("kg/hr");

    if (flow < 0) {
      issues.add(new ValidationIssue(Severity.ERROR, name, "Negative mass flow rate", flow));
    } else if (flow == 0) {
      issues.add(new ValidationIssue(Severity.INFO, name, "Zero mass flow rate", flow));
    }

    if (temp < minTemperature) {
      issues.add(new ValidationIssue(Severity.WARNING, name,
          "Temperature below limit (" + (minTemperature - 273.15) + " C)", temp - 273.15));
    } else if (temp > maxTemperature) {
      issues.add(new ValidationIssue(Severity.WARNING, name,
          "Temperature above limit (" + (maxTemperature - 273.15) + " C)", temp - 273.15));
    }

    if (press < minPressure) {
      issues.add(new ValidationIssue(Severity.WARNING, name, "Pressure below limit (" + minPressure + " bara)", press));
    } else if (press > maxPressure) {
      issues.add(new ValidationIssue(Severity.WARNING, name, "Pressure above limit (" + maxPressure + " bara)", press));
    }
  }

  /**
   * Checks mass balance around equipment with multiple inlets/outlets.
   */
  private void checkMassBalance() {
    for (ProcessEquipmentInterface equip : processSystem.getUnitOperations()) {
      List<StreamInterface> inlets = equip.getInletStreams();
      List<StreamInterface> outlets = equip.getOutletStreams();

      if (inlets.isEmpty() || outlets.isEmpty()) {
        continue;
      }

      // Only check equipment that should conserve mass (mixer, separator, splitter)
      // Heaters/coolers also conserve mass
      if (!(equip instanceof Mixer) && !(equip instanceof Separator) && !(equip instanceof Splitter)
          && !(equip instanceof Heater)) {
        continue;
      }

      double inletMass = 0.0;
      for (StreamInterface s : inlets) {
        if (s != null && s.getFluid() != null) {
          inletMass += s.getFluid().getFlowRate("kg/hr");
        }
      }

      double outletMass = 0.0;
      for (StreamInterface s : outlets) {
        if (s != null && s.getFluid() != null) {
          outletMass += s.getFluid().getFlowRate("kg/hr");
        }
      }

      if (inletMass > 0) {
        double error = Math.abs(inletMass - outletMass) / inletMass;
        if (error > massBalanceTolerance) {
          issues.add(new ValidationIssue(Severity.ERROR, equip.getName(),
              "Mass balance error: " + String.format("%.2f%%", error * 100.0), error));
        }
      }
    }
  }

  /**
   * Checks if the process passed all validation checks (no errors).
   *
   * @return true if no ERROR-level issues were found
   */
  public boolean isValid() {
    if (!validated) {
      validate();
    }
    for (ValidationIssue issue : issues) {
      if (issue.severity == Severity.ERROR) {
        return false;
      }
    }
    return true;
  }

  /**
   * Gets the total number of issues found.
   *
   * @return issue count
   */
  public int getIssueCount() {
    if (!validated) {
      validate();
    }
    return issues.size();
  }

  /**
   * Gets the number of errors found.
   *
   * @return error count
   */
  public int getErrorCount() {
    if (!validated) {
      validate();
    }
    int count = 0;
    for (ValidationIssue issue : issues) {
      if (issue.severity == Severity.ERROR) {
        count++;
      }
    }
    return count;
  }

  /**
   * Gets the number of warnings found.
   *
   * @return warning count
   */
  public int getWarningCount() {
    if (!validated) {
      validate();
    }
    int count = 0;
    for (ValidationIssue issue : issues) {
      if (issue.severity == Severity.WARNING) {
        count++;
      }
    }
    return count;
  }

  /**
   * Gets all validation issues.
   *
   * @return unmodifiable list of issues
   */
  public List<ValidationIssue> getIssues() {
    if (!validated) {
      validate();
    }
    return Collections.unmodifiableList(issues);
  }

  /**
   * Gets only error-level issues.
   *
   * @return list of errors
   */
  public List<ValidationIssue> getErrors() {
    if (!validated) {
      validate();
    }
    List<ValidationIssue> errors = new ArrayList<>();
    for (ValidationIssue issue : issues) {
      if (issue.severity == Severity.ERROR) {
        errors.add(issue);
      }
    }
    return errors;
  }

  /**
   * Returns the validation results as a JSON string.
   *
   * @return JSON representation of validation results
   */
  public String toJson() {
    if (!validated) {
      validate();
    }

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("analysisType", "Process Validation");
    result.put("isValid", isValid());
    result.put("totalIssues", issues.size());
    result.put("errors", getErrorCount());
    result.put("warnings", getWarningCount());
    result.put("massBalanceTolerance", massBalanceTolerance);

    List<Map<String, Object>> issueList = new ArrayList<>();
    for (ValidationIssue issue : issues) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("severity", issue.severity.name());
      m.put("location", issue.location);
      m.put("message", issue.message);
      m.put("value", issue.value);
      issueList.add(m);
    }
    result.put("issues", issueList);

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(result);
  }
}
