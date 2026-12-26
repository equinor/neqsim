package neqsim.process.safety.scenario;

import java.io.Serializable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.valve.ValveInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.ProcessSafetyScenario;

/**
 * Automatically generates safety scenarios from equipment failure modes.
 *
 * <p>
 * This class creates comprehensive what-if scenarios by:
 * <ul>
 * <li><b>Failure Mode Analysis:</b> Identify equipment-specific failure modes</li>
 * <li><b>Combination Generation:</b> Create multi-failure scenarios</li>
 * <li><b>HAZOP Integration:</b> Map to standard HAZOP deviations</li>
 * <li><b>Prioritization:</b> Rank scenarios by severity and likelihood</li>
 * </ul>
 *
 * <h2>Usage Example:</h2>
 *
 * <pre>
 * ProcessSystem process = new ProcessSystem();
 * // ... configure process ...
 *
 * AutomaticScenarioGenerator generator = new AutomaticScenarioGenerator(process);
 *
 * // Generate all single-failure scenarios
 * List&lt;ProcessSafetyScenario&gt; scenarios = generator.addFailureModes(FailureMode.COOLING_LOSS, FailureMode.VALVE_STUCK)
 *     .generateSingleFailures();
 *
 * // Generate combination scenarios (up to 2 simultaneous failures)
 * List&lt;ProcessSafetyScenario&gt; combinations = generator.generateCombinations(2);
 *
 * // Run all scenarios
 * for (ProcessSafetyScenario scenario : scenarios) {
 *   scenario.applyTo(process.copy());
 *   process.run();
 *   // Analyze results
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class AutomaticScenarioGenerator implements Serializable {
  private static final long serialVersionUID = 1000L;
  /** Relative difference below which a scenario is the same as normal operation. */
  private static final double SAME_RESULT_TOLERANCE = 1.0e-4;
  /** Headings of the summary. */
  private static final Map<ScenarioStatus, String> HEADINGS = Map.of(ScenarioStatus.SIMULATED, "Simulated",
      ScenarioStatus.NO_EFFECT, "No Effect", ScenarioStatus.NOT_SIMULATED, "Not Simulated", ScenarioStatus.FAILED,
      "Failed");

  private final ProcessSystem processSystem;
  private final Set<FailureMode> enabledFailureModes;
  private final List<EquipmentFailure> identifiedFailures;
  private final Map<String, List<String>> equipmentToDeviations;

  /**
   * Standard equipment failure modes.
   */
  public enum FailureMode {
    /** Complete loss of cooling (air coolers, cooling water). */
    COOLING_LOSS("Loss of Cooling", "High temperature", HazopDeviation.HIGH_TEMPERATURE),

    /** Complete loss of heating. */
    HEATING_LOSS("Loss of Heating", "Low temperature", HazopDeviation.LOW_TEMPERATURE),

    /** Valve stuck in closed position. */
    VALVE_STUCK_CLOSED("Valve Stuck Closed", "No flow", HazopDeviation.NO_FLOW),

    /** Valve stuck in open position. */
    VALVE_STUCK_OPEN("Valve Stuck Open", "More flow", HazopDeviation.MORE_FLOW),

    /** Valve fails to control position. */
    VALVE_CONTROL_FAILURE("Control Valve Failure", "Other", HazopDeviation.OTHER),

    /** Compressor trip. */
    COMPRESSOR_TRIP("Compressor Trip", "No flow", HazopDeviation.NO_FLOW),

    /** Pump trip. */
    PUMP_TRIP("Pump Trip", "No flow", HazopDeviation.NO_FLOW),

    /** Blocked outlet. */
    BLOCKED_OUTLET("Blocked Outlet", "No flow", HazopDeviation.NO_FLOW),

    /** Power failure. */
    POWER_FAILURE("Power Failure", "Other", HazopDeviation.OTHER),

    /** Instrument failure. */
    INSTRUMENT_FAILURE("Instrument Failure", "Other", HazopDeviation.OTHER),

    /** External fire. */
    EXTERNAL_FIRE("External Fire", "High temperature", HazopDeviation.HIGH_TEMPERATURE),

    /** Loss of containment. */
    LOSS_OF_CONTAINMENT("Loss of Containment", "Less pressure", HazopDeviation.LESS_PRESSURE);

    private final String description;
    private final String category;
    private final HazopDeviation hazopDeviation;

    FailureMode(String description, String category, HazopDeviation deviation) {
      this.description = description;
      this.category = category;
      this.hazopDeviation = deviation;
    }

    public String getDescription() {
      return description;
    }

    public String getCategory() {
      return category;
    }

    public HazopDeviation getHazopDeviation() {
      return hazopDeviation;
    }
  }

  /**
   * Standard HAZOP deviation types.
   */
  public enum HazopDeviation {
    NO_FLOW, LESS_FLOW, MORE_FLOW, REVERSE_FLOW, HIGH_PRESSURE, LOW_PRESSURE, LESS_PRESSURE, HIGH_TEMPERATURE,
    LOW_TEMPERATURE, HIGH_LEVEL, LOW_LEVEL, CONTAMINATION, CORROSION, OTHER
  }

  /**
   * Creates a scenario generator for a process system.
   *
   * @param processSystem the process system to analyze
   */
  public AutomaticScenarioGenerator(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    this.enabledFailureModes = EnumSet.noneOf(FailureMode.class);
    this.identifiedFailures = new ArrayList<>();
    this.equipmentToDeviations = new HashMap<>();
    identifyEquipmentFailureModes();
  }

  /**
   * Adds failure modes to consider.
   *
   * @param modes failure modes to enable
   * @return this generator for chaining
   */
  public AutomaticScenarioGenerator addFailureModes(FailureMode... modes) {
    for (FailureMode mode : modes) {
      enabledFailureModes.add(mode);
    }
    return this;
  }

  /**
   * Enables all failure modes.
   *
   * @return this generator for chaining
   */
  public AutomaticScenarioGenerator enableAllFailureModes() {
    enabledFailureModes.addAll(EnumSet.allOf(FailureMode.class));
    return this;
  }

  /**
   * Generates single-failure scenarios for all enabled failure modes.
   *
   * @return list of scenarios
   */
  public List<ProcessSafetyScenario> generateSingleFailures() {
    List<ProcessSafetyScenario> scenarios = new ArrayList<>();

    for (EquipmentFailure failure : identifiedFailures) {
      if (enabledFailureModes.contains(failure.mode)) {
        ProcessSafetyScenario scenario = createScenario(failure);
        if (scenario != null) {
          scenarios.add(scenario);
        }
      }
    }

    return scenarios;
  }

  /**
   * Generates combination scenarios (multiple simultaneous failures).
   *
   * @param maxCombinationSize maximum number of simultaneous failures
   * @return list of combination scenarios
   */
  public List<ProcessSafetyScenario> generateCombinations(int maxCombinationSize) {
    List<ProcessSafetyScenario> scenarios = new ArrayList<>();

    // Start with single failures
    scenarios.addAll(generateSingleFailures());

    // Add combinations
    List<EquipmentFailure> enabledFailures = identifiedFailures.stream()
        .filter(f -> enabledFailureModes.contains(f.mode)).collect(Collectors.toList());

    // Generate 2-failure combinations
    if (maxCombinationSize >= 2) {
      for (int i = 0; i < enabledFailures.size(); i++) {
        for (int j = i + 1; j < enabledFailures.size(); j++) {
          ProcessSafetyScenario combo = createCombinationScenario(enabledFailures.get(i), enabledFailures.get(j));
          if (combo != null) {
            scenarios.add(combo);
          }
        }
      }
    }

    // Generate 3-failure combinations if requested
    if (maxCombinationSize >= 3) {
      for (int i = 0; i < enabledFailures.size(); i++) {
        for (int j = i + 1; j < enabledFailures.size(); j++) {
          for (int k = j + 1; k < enabledFailures.size(); k++) {
            ProcessSafetyScenario combo = createCombinationScenario(enabledFailures.get(i), enabledFailures.get(j),
                enabledFailures.get(k));
            if (combo != null) {
              scenarios.add(combo);
            }
          }
        }
      }
    }

    return scenarios;
  }

  /**
   * Gets all identified equipment failures.
   *
   * @return list of potential failures
   */
  public List<EquipmentFailure> getIdentifiedFailures() {
    return new ArrayList<>(identifiedFailures);
  }

  /**
   * Gets a summary of identified failure modes by equipment type.
   *
   * @return formatted summary string
   */
  public String getFailureModeSummary() {
    Map<String, Integer> countByType = new HashMap<>();

    for (EquipmentFailure f : identifiedFailures) {
      countByType.merge(f.equipmentType, 1, Integer::sum);
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Failure Mode Analysis Summary\n");
    sb.append("=============================\n");
    sb.append("Total potential failures: ").append(identifiedFailures.size()).append("\n\n");

    sb.append("By Equipment Type:\n");
    for (Map.Entry<String, Integer> entry : countByType.entrySet()) {
      sb.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append(" failure modes\n");
    }

    return sb.toString();
  }

  private void identifyEquipmentFailureModes() {
    for (ProcessEquipmentInterface equipment : processSystem.getUnitOperations()) {
      identifyFailuresForEquipment(equipment);
    }
  }

  private void identifyFailuresForEquipment(ProcessEquipmentInterface equipment) {
    String name = equipment.getName();
    String type = equipment.getClass().getSimpleName();

    // Valves
    if (equipment instanceof ValveInterface || equipment instanceof ThrottlingValve) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.VALVE_STUCK_CLOSED));
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.VALVE_STUCK_OPEN));
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.VALVE_CONTROL_FAILURE));
    }

    // Compressors
    if (equipment instanceof Compressor) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.COMPRESSOR_TRIP));
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.POWER_FAILURE));
    }

    // Pumps
    if (equipment instanceof Pump) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.PUMP_TRIP));
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.POWER_FAILURE));
    }

    // Coolers
    if (equipment instanceof Cooler) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.COOLING_LOSS));
    }

    // Heaters. A Cooler is also a Heater in the class hierarchy.
    if (equipment instanceof Heater && !(equipment instanceof Cooler)) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.HEATING_LOSS));
    }

    // Separators
    if (equipment instanceof Separator) {
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.BLOCKED_OUTLET));
      identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.INSTRUMENT_FAILURE));
    }

    // All equipment can have external fire
    identifiedFailures.add(new EquipmentFailure(name, type, FailureMode.EXTERNAL_FIRE));
  }

  private ProcessSafetyScenario createScenario(EquipmentFailure failure) {
    ProcessSafetyScenario.Builder builder = ProcessSafetyScenario.builder(failure.getScenarioName());

    // Only failures that a steady model can show get a manipulator. The others are reported as not simulated.
    switch (failure.mode) {
    case VALVE_STUCK_CLOSED:
      builder.customManipulator(failure.equipmentName, eq -> {
        if (eq instanceof ValveInterface) {
          ((ValveInterface) eq).setPercentValveOpening(0.0);
        }
      });
      break;

    case VALVE_STUCK_OPEN:
      builder.customManipulator(failure.equipmentName, eq -> {
        if (eq instanceof ValveInterface) {
          ((ValveInterface) eq).setPercentValveOpening(100.0);
        }
      });
      break;

    case COOLING_LOSS:
      builder.customManipulator(failure.equipmentName, eq -> {
        if (eq instanceof Cooler) {
          ((Cooler) eq).setDuty(0.0);
        }
      });
      break;

    case HEATING_LOSS:
      builder.customManipulator(failure.equipmentName, eq -> {
        if (eq instanceof Heater) {
          ((Heater) eq).setDuty(0.0);
        }
      });
      break;

    default:
      break;
    }

    return builder.build();
  }

  private ProcessSafetyScenario createCombinationScenario(EquipmentFailure... failures) {
    StringBuilder nameBuilder = new StringBuilder("Combination: ");
    for (int i = 0; i < failures.length; i++) {
      if (i > 0) {
        nameBuilder.append(" + ");
      }
      nameBuilder.append(failures[i].equipmentName).append(" ").append(failures[i].mode.getDescription());
    }

    ProcessSafetyScenario.Builder builder = ProcessSafetyScenario.builder(nameBuilder.toString());

    for (EquipmentFailure failure : failures) {
      // Use utilityLoss for equipment failures instead of addTargetUnit
      builder.utilityLoss(failure.equipmentName);
    }

    return builder.build();
  }

  /**
   * Represents a potential equipment failure.
   */
  public static class EquipmentFailure implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final String equipmentName;
    private final String equipmentType;
    private final FailureMode mode;

    public EquipmentFailure(String equipmentName, String equipmentType, FailureMode mode) {
      this.equipmentName = equipmentName;
      this.equipmentType = equipmentType;
      this.mode = mode;
    }

    public String getEquipmentName() {
      return equipmentName;
    }

    public String getEquipmentType() {
      return equipmentType;
    }

    public FailureMode getMode() {
      return mode;
    }

    /**
     * Gets the name of the scenario for this single failure.
     *
     * @return scenario name
     */
    public String getScenarioName() {
      return mode.getDescription() + " - " + equipmentName;
    }

    @Override
    public String toString() {
      return equipmentName + ": " + mode.getDescription();
    }
  }

  /**
   * What a scenario run can tell.
   */
  public enum ScenarioStatus {
    /** The failure was calculated, and the result differs from normal operation. */
    SIMULATED,
    /** The failure was calculated, but the steady model gives the same result as normal operation. */
    NO_EFFECT,
    /** The steady model can not show the failure, so nothing was calculated. */
    NOT_SIMULATED,
    /** The calculation failed. */
    FAILED
  }

  /**
   * Result of running a single safety scenario.
   */
  public static class ScenarioRunResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final ProcessSafetyScenario scenario;
    private final ScenarioStatus status;
    private final String errorMessage;
    private final Map<String, Double> resultValues;
    private final Map<String, Double> normalValues;
    private final long executionTimeMs;

    /**
     * Creates a successful result.
     *
     * @param scenario the executed scenario
     * @param resultValues key result values captured
     * @param executionTimeMs execution time in milliseconds
     */
    public ScenarioRunResult(ProcessSafetyScenario scenario, Map<String, Double> resultValues, long executionTimeMs) {
      this(scenario, ScenarioStatus.SIMULATED, null, resultValues, new HashMap<>(), executionTimeMs);
    }

    /**
     * Creates a result with a status.
     *
     * @param scenario the scenario
     * @param status what the run can tell
     * @param message reason or error, or {@code null} for a simulated scenario
     * @param resultValues values with the failure
     * @param normalValues values in normal operation
     * @param executionTimeMs execution time in milliseconds
     */
    private ScenarioRunResult(ProcessSafetyScenario scenario, ScenarioStatus status, String message,
        Map<String, Double> resultValues, Map<String, Double> normalValues, long executionTimeMs) {
      this.scenario = scenario;
      this.status = status;
      this.errorMessage = message;
      this.resultValues = resultValues;
      this.normalValues = normalValues;
      this.executionTimeMs = executionTimeMs;
    }

    /**
     * Creates a failed result.
     *
     * @param scenario the executed scenario
     * @param errorMessage the error that occurred
     * @param executionTimeMs execution time in milliseconds
     */
    public ScenarioRunResult(ProcessSafetyScenario scenario, String errorMessage, long executionTimeMs) {
      this(scenario, ScenarioStatus.FAILED, errorMessage, new HashMap<>(), new HashMap<>(), executionTimeMs);
    }

    public ProcessSafetyScenario getScenario() {
      return scenario;
    }

    /**
     * Tells if the failure was calculated and changed the result.
     *
     * @return true when the values describe the failure
     */
    public boolean isSuccessful() {
      return status == ScenarioStatus.SIMULATED;
    }

    /**
     * Gets what the run can tell.
     *
     * @return status
     */
    public ScenarioStatus getStatus() {
      return status;
    }

    /**
     * Gets the error, or the reason why the failure was not calculated or had no effect.
     *
     * @return message, or {@code null} for a simulated scenario
     */
    public String getErrorMessage() {
      return errorMessage;
    }

    /**
     * Gets the values in normal operation, with the same names as {@link #getResultValues()}.
     *
     * @return values by name, empty when they are not known
     */
    public Map<String, Double> getNormalValues() {
      return normalValues;
    }

    /**
     * Describes the largest changes from normal operation.
     *
     * @param maximum highest number of changes
     * @return text such as {@code "Compressor 2 outlet temperature rises from 109 to 197 °C"}
     */
    public String describeChanges(int maximum) {
      List<String> names = resultValues.keySet().stream().filter(normalValues::containsKey)
          .filter(name -> differs(normalValues.get(name), resultValues.get(name)))
          .sorted(Comparator
              .comparingDouble((String name) -> -relativeChange(normalValues.get(name), resultValues.get(name)))
              .thenComparing(Comparator.naturalOrder()))
          .limit(maximum).collect(Collectors.toList());
      List<String> texts = new ArrayList<>();
      for (String name : names) {
        double normal = normalValues.get(name);
        double value = resultValues.get(name);
        int dot = name.lastIndexOf('.');
        String quantity = name.substring(dot + 1);
        String text = quantity.replaceAll("([A-Z])", " $1").toLowerCase(Locale.ROOT);
        double shift = text.endsWith("temperature") ? -273.15 : 0.0;
        String unit = text.endsWith("temperature") ? "°C"
            : text.endsWith("pressure") ? "bara" : text.endsWith("power") ? "kW" : "kg/hr";
        texts.add(String.format(Locale.ROOT, "%s %s %s from %.4g to %.4g %s", name.substring(0, dot), text,
            value > normal ? "rises" : "falls", normal + shift, value + shift, unit));
      }
      return String.join("; ", texts);
    }

    public Map<String, Double> getResultValues() {
      return resultValues;
    }

    public long getExecutionTimeMs() {
      return executionTimeMs;
    }
  }

  /**
   * Runs all generated scenarios and collects results.
   *
   * <p>
   * This method runs each scenario on a copy of the process system, captures key result values, and compares them with
   * normal operation. A failure that a steady model can not show is not run, and gets the status
   * {@link ScenarioStatus#NOT_SIMULATED} with a reason. Scenarios that fail to converge are recorded with their error
   * messages.
   *
   * @param scenarios list of scenarios to run
   * @return list of results for each scenario
   */
  public List<ScenarioRunResult> runScenarios(List<ProcessSafetyScenario> scenarios) {
    List<ScenarioRunResult> results = new ArrayList<>();
    if (scenarios.isEmpty()) {
      return results;
    }
    ProcessSystem normal = processSystem.copy();
    normal.run();
    if (!normal.solved()) {
      for (ProcessSafetyScenario scenario : scenarios) {
        results
            .add(new ScenarioRunResult(scenario, "Normal operation did not converge. No comparison is possible.", 0L));
      }
      return results;
    }
    Map<String, Double> normalValues = captureKeyResults(normal);

    for (ProcessSafetyScenario scenario : scenarios) {
      long startTime = System.currentTimeMillis();
      if (scenario.getTargetUnits().isEmpty()) {
        results.add(new ScenarioRunResult(scenario, ScenarioStatus.NOT_SIMULATED, explain(scenario, normal),
            new HashMap<>(), normalValues, 0L));
        continue;
      }

      try {
        // Clone the process system
        ProcessSystem copy = processSystem.copy();

        // Apply and run scenario
        scenario.applyTo(copy);
        copy.run();
        if (!copy.solved()) {
          results.add(
              new ScenarioRunResult(scenario, "Scenario did not converge.", System.currentTimeMillis() - startTime));
          continue;
        }

        // Capture key results
        Map<String, Double> resultValues = captureKeyResults(copy);
        long elapsed = System.currentTimeMillis() - startTime;
        boolean changed = resultValues.keySet().stream().anyMatch(
            name -> normalValues.containsKey(name) && differs(normalValues.get(name), resultValues.get(name)));
        results.add(new ScenarioRunResult(scenario, changed ? ScenarioStatus.SIMULATED : ScenarioStatus.NO_EFFECT,
            changed ? null : "No effect in the steady model. " + explain(scenario, normal), resultValues, normalValues,
            elapsed));

      } catch (Exception e) {
        long elapsed = System.currentTimeMillis() - startTime;
        results.add(new ScenarioRunResult(scenario, e.getMessage(), elapsed));
      }
    }

    return results;
  }

  /**
   * Runs all single-failure scenarios for enabled failure modes.
   *
   * @return list of results
   */
  public List<ScenarioRunResult> runAllSingleFailures() {
    return runScenarios(generateSingleFailures());
  }

  /**
   * Compares two values.
   *
   * @param normal value in normal operation
   * @param value value with the failure
   * @return true when the difference is larger than the noise of the solver
   */
  private static boolean differs(double normal, double value) {
    return relativeChange(normal, value) > SAME_RESULT_TOLERANCE;
  }

  /**
   * Calculates the relative size of a change.
   *
   * @param normal value in normal operation
   * @param value value with the failure
   * @return absolute change divided by the largest of the two values
   */
  private static double relativeChange(double normal, double value) {
    double scale = Math.max(Math.abs(normal), Math.abs(value));
    return scale < 1.0e-12 ? 0.0 : Math.abs(value - normal) / scale;
  }

  /**
   * Explains why the steady model does not show a failure, and what it can tell about it.
   *
   * @param scenario scenario
   * @param normal solved process in normal operation
   * @return explanation
   */
  private String explain(ProcessSafetyScenario scenario, ProcessSystem normal) {
    for (EquipmentFailure failure : identifiedFailures) {
      if (failure.getScenarioName().equals(scenario.getName())) {
        return explain(failure.mode, normal.getUnit(failure.equipmentName), normal);
      }
    }
    return "The model change does not affect a steady calculation. A dynamic study is needed.";
  }

  /**
   * Explains why the steady model does not show a failure mode.
   *
   * @param mode failure mode
   * @param unit failed unit
   * @param normal solved process in normal operation
   * @return explanation
   */
  private static String explain(FailureMode mode, ProcessEquipmentInterface unit, ProcessSystem normal) {
    switch (mode) {
    case COMPRESSOR_TRIP:
    case PUMP_TRIP:
      return "The flow stops, which a steady model with a fixed feed can not show. " + upstreamPressure(unit, normal)
          + " A dynamic study is needed for the pressures after the trip.";
    case BLOCKED_OUTLET:
    case VALVE_STUCK_CLOSED:
      return "The flow stops, which a steady model with a fixed feed or a fixed valve outlet pressure can not show. "
          + upstreamPressure(unit, normal) + " Compare it with the design pressure.";
    case VALVE_STUCK_OPEN:
      return "The valve has a fixed outlet pressure in the model, so the opening has no effect. "
          + (unit.getInletStreams().isEmpty() ? ""
              : String.format(Locale.ROOT,
                  "The pressure downstream can rise towards the valve inlet pressure, %.4g bara.",
                  unit.getInletStreams().get(0).getPressure("bara")));
    case POWER_FAILURE:
      return "All units with electric drive stop at the same time, and the flow stops. A steady model can not show it. "
          + "A dynamic study is needed.";
    case EXTERNAL_FIRE:
      return "Heating of trapped fluid is not a steady calculation. Use a fire case for the relief valve or a "
          + "depressurization calculation.";
    case LOSS_OF_CONTAINMENT:
      return "A leak needs a source term calculation with hole size and pressure.";
    case INSTRUMENT_FAILURE:
    case VALVE_CONTROL_FAILURE:
      return "The effect depends on which measurement or controller fails, and in which direction. Define the deviation "
          + "and calculate it separately.";
    default:
      return "The model change does not affect the result. Check that the unit has a duty in normal operation.";
    }
  }

  /**
   * Finds the highest pressure upstream of a unit in normal operation.
   *
   * @param unit unit where the flow stops
   * @param process solved process
   * @return sentence with the pressure
   */
  private static String upstreamPressure(ProcessEquipmentInterface unit, ProcessSystem process) {
    double highest = 0.0;
    boolean pressureRise = false;
    Set<ProcessEquipmentInterface> visited = new HashSet<>();
    Deque<ProcessEquipmentInterface> queue = new ArrayDeque<>();
    queue.add(unit);
    while (!queue.isEmpty()) {
      ProcessEquipmentInterface current = queue.remove();
      if (!visited.add(current)) {
        continue;
      }
      pressureRise |= current != unit && (current instanceof Compressor || current instanceof Pump);
      for (StreamInterface inlet : current.getInletStreams()) {
        highest = Math.max(highest, inlet.getPressure("bara"));
        for (ProcessEquipmentInterface source : process.getUnitOperations()) {
          if (source == inlet || source.getOutletStreams().contains(inlet)) {
            queue.add(source);
          }
        }
      }
    }
    if (highest == 0.0) {
      return "";
    }
    return String.format(Locale.ROOT,
        "The pressure upstream can rise to %s%.4g bara, the highest pressure upstream in " + "normal operation%s.",
        pressureRise ? "at least " : "", highest,
        pressureRise ? ", and higher because a compressor or pump upstream gives more pressure at low flow" : "");
  }

  /**
   * Captures key result values from a process system after running a scenario.
   *
   * @param process the process system after scenario execution
   * @return map of result name to value
   */
  private Map<String, Double> captureKeyResults(ProcessSystem process) {
    Map<String, Double> results = new HashMap<>();

    for (ProcessEquipmentInterface equipment : process.getUnitOperations()) {
      String name = equipment.getName();

      // Capture pressure and temperature for key equipment
      if (equipment instanceof Separator) {
        Separator sep = (Separator) equipment;
        results.put(name + ".pressure", sep.getPressure());
        results.put(name + ".temperature", sep.getTemperature());
      } else {
        List<StreamInterface> outlets = equipment.getOutletStreams();
        for (int i = 0; i < outlets.size(); i++) {
          String prefix = outlets.size() == 1 ? ".outlet" : ".outlet" + (i + 1);
          results.put(name + prefix + "Pressure", outlets.get(i).getPressure("bara"));
          results.put(name + prefix + "Temperature", outlets.get(i).getTemperature("K"));
          results.put(name + prefix + "Flow", outlets.get(i).getFlowRate("kg/hr"));
        }
      }

      if (equipment instanceof Compressor) {
        Compressor comp = (Compressor) equipment;
        results.put(name + ".outletPressure", comp.getOutletPressure());
        results.put(name + ".power", comp.getPower("kW"));
      }
    }
    results.values().removeIf(value -> !Double.isFinite(value));

    return results;
  }

  /**
   * Generates a summary of scenario run results.
   *
   * @param results list of scenario results
   * @return formatted summary string
   */
  public static String summarizeResults(List<ScenarioRunResult> results) {
    StringBuilder sb = new StringBuilder();
    sb.append("Scenario Execution Summary\n");
    sb.append("==========================\n\n");

    sb.append("Total scenarios: ").append(results.size()).append("\n");
    for (ScenarioStatus status : ScenarioStatus.values()) {
      sb.append(HEADINGS.get(status)).append(": ")
          .append(results.stream().filter(result -> result.getStatus() == status).count()).append("\n");
    }
    for (ScenarioStatus status : ScenarioStatus.values()) {
      List<ScenarioRunResult> group = results.stream().filter(result -> result.getStatus() == status)
          .collect(Collectors.toList());
      if (group.isEmpty()) {
        continue;
      }
      sb.append("\n").append(HEADINGS.get(status)).append(" Scenarios:\n");
      for (ScenarioRunResult result : group) {
        sb.append("  - ").append(result.getScenario().getName()).append(": ")
            .append(result.isSuccessful() ? result.describeChanges(3) : result.getErrorMessage()).append("\n");
      }
    }

    return sb.toString();
  }
}
