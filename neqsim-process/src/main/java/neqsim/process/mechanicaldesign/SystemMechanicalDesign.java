package neqsim.process.mechanicaldesign;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Provides whole-process mechanical design aggregation and reporting.
 *
 * <p>
 * This class aggregates mechanical design data from all equipment in a {@link ProcessSystem}, providing:
 * </p>
 * <ul>
 * <li>Total weight, volume, and plot space for the entire process</li>
 * <li>Weight breakdown by equipment type (separators, compressors, heat exchangers, etc.)</li>
 * <li>Weight breakdown by discipline (mechanical, piping, E&amp;I, structural)</li>
 * <li>Utility requirements summary (power, heating duty, cooling duty)</li>
 * <li>Equipment list with key design parameters</li>
 * <li>Summary reports in various formats</li>
 * </ul>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * ProcessSystem process = new ProcessSystem();
 * // ... add equipment to process ...
 * process.run();
 *
 * SystemMechanicalDesign mecDesign = new SystemMechanicalDesign(process);
 * mecDesign.runDesignCalculation();
 *
 * // Get summaries
 * System.out.println("Total weight: " + mecDesign.getTotalWeight() + " kg");
 * System.out.println("Compressor weight: " + mecDesign.getWeightByEquipmentType().get("Compressor") + " kg");
 * System.out.println("Total power: " + mecDesign.getTotalPowerRequired() + " kW");
 *
 * // Print full report
 * System.out.println(mecDesign.generateSummaryReport());
 * }
 * </pre>
 *
 * @author esol
 * @version 2.0
 */
public class SystemMechanicalDesign implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SystemMechanicalDesign.class);

  ProcessSystem processSystem = null;
  double totalPlotSpace = 0.0;
  double totalVolume = 0.0;
  double totalWeight = 0.0;
  int numberOfModules = 0;

  // ============================================================================
  // Enhanced Breakdown Data
  // ============================================================================

  /** Weight breakdown by equipment type (e.g., "Separator", "Compressor", "Valve"). */
  private Map<String, Double> weightByEquipmentType = new LinkedHashMap<String, Double>();

  /** Weight breakdown by discipline (Mechanical, Piping, E and I, Structural). */
  private Map<String, Double> weightByDiscipline = new LinkedHashMap<String, Double>();

  /** Equipment count by type. */
  private Map<String, Integer> equipmentCountByType = new LinkedHashMap<String, Integer>();

  /** Equipment list with design data. */
  private List<EquipmentDesignSummary> equipmentList = new ArrayList<EquipmentDesignSummary>();

  // ============================================================================
  // Utility Requirements
  // ============================================================================

  /** Total power required (compressors, pumps) [kW]. */
  private double totalPowerRequired = 0.0;

  /** Total power recovered (expanders) [kW]. */
  private double totalPowerRecovered = 0.0;

  /** Total heating duty (heaters) [kW]. */
  private double totalHeatingDuty = 0.0;

  /** Total cooling duty (coolers) [kW]. */
  private double totalCoolingDuty = 0.0;

  // ============================================================================
  // Plot/Module Dimensions
  // ============================================================================

  /** Total footprint length [m]. */
  private double totalFootprintLength = 0.0;

  /** Total footprint width [m]. */
  private double totalFootprintWidth = 0.0;

  /** Maximum equipment height [m]. */
  private double maxEquipmentHeight = 0.0;

  /** Whether at least one complete system design calculation has been run. */
  private boolean designCalculationRun = false;

  /** Monotonic revision number incremented after every system design calculation attempt. */
  private long designCalculationRevision = 0L;

  /** Structured outcome from the most recent calculation attempt. */
  private SystemMechanicalDesignResult lastCalculationResult;

  // ============================================================================
  // Equipment Design Summary Inner Class
  // ============================================================================

  /**
   * Summary of key design data for a single equipment item.
   */
  public static class EquipmentDesignSummary implements java.io.Serializable {
    private static final long serialVersionUID = 1000L;

    private String name;
    private String type;
    private double weight;
    private String sizingWarning;
    private double designPressure;
    private double designTemperature;
    private double power;
    private double duty;
    private String dimensions;
    private double length;
    private double width;
    private double height;

    /**
     * Constructor for EquipmentDesignSummary.
     *
     * @param name equipment name
     * @param type equipment type
     */
    public EquipmentDesignSummary(String name, String type) {
      this.name = name;
      this.type = type;
    }

    /**
     * Copy constructor used when exposing a defensive result snapshot.
     *
     * @param source summary to copy
     */
    private EquipmentDesignSummary(EquipmentDesignSummary source) {
      this.name = source.name;
      this.type = source.type;
      this.weight = source.weight;
      this.sizingWarning = source.sizingWarning;
      this.designPressure = source.designPressure;
      this.designTemperature = source.designTemperature;
      this.power = source.power;
      this.duty = source.duty;
      this.dimensions = source.dimensions;
      this.length = source.length;
      this.width = source.width;
      this.height = source.height;
    }

    /**
     * Get equipment name.
     *
     * @return name
     */
    public String getName() {
      return name;
    }

    /**
     * Get equipment type.
     *
     * @return type
     */
    public String getType() {
      return type;
    }

    /**
     * Get equipment weight in kg.
     *
     * @return weight in kg
     */
    public double getWeight() {
      return weight;
    }

    /**
     * Set equipment weight.
     *
     * @param weight weight in kg
     */
    public void setWeight(double weight) {
      this.weight = weight;
    }

    /**
     * Get design pressure in bara.
     *
     * @return design pressure in bara
     */
    public double getDesignPressure() {
      return designPressure;
    }

    /**
     * Set design pressure.
     *
     * @param designPressure pressure in bara
     */
    public void setDesignPressure(double designPressure) {
      this.designPressure = designPressure;
    }

    /**
     * Get design temperature in °C.
     *
     * @return design temperature in °C
     */
    public double getDesignTemperature() {
      return designTemperature;
    }

    /**
     * Set design temperature.
     *
     * @param designTemperature temperature in °C
     */
    public void setDesignTemperature(double designTemperature) {
      this.designTemperature = designTemperature;
    }

    /**
     * Get power in kW.
     *
     * @return power in kW
     */
    public double getPower() {
      return power;
    }

    /**
     * Set power.
     *
     * @param power power in kW
     */
    public void setPower(double power) {
      this.power = power;
    }

    /**
     * Get duty in kW.
     *
     * @return duty in kW
     */
    public double getDuty() {
      return duty;
    }

    /**
     * Set duty.
     *
     * @param duty duty in kW
     */
    public void setDuty(double duty) {
      this.duty = duty;
    }

    /**
     * Get dimensions string.
     *
     * @return dimensions description
     */
    public String getDimensions() {
      return dimensions;
    }

    /**
     * Set dimensions string.
     *
     * @param dimensions dimensions description
     */
    public void setDimensions(String dimensions) {
      this.dimensions = dimensions;
    }

    /**
     * Get length in meters.
     *
     * @return length in meters
     */
    public double getLength() {
      return length;
    }

    /**
     * Set length.
     *
     * @param length length in meters
     */
    public void setLength(double length) {
      this.length = length;
    }

    /**
     * Get width in meters.
     *
     * @return width in meters
     */
    public double getWidth() {
      return width;
    }

    /**
     * Set width.
     *
     * @param width width in meters
     */
    public void setWidth(double width) {
      this.width = width;
    }

    /**
     * Get height in meters.
     *
     * @return height in meters
     */
    public double getHeight() {
      return height;
    }

    /**
     * Set height.
     *
     * @param height height in meters
     */
    public void setHeight(double height) {
      this.height = height;
    }

    @Override
    public String toString() {
      return String.format("%-20s %-15s %10.0f kg", name, type, weight);
    }
  }

  /**
   * Constructor for SystemMechanicalDesign.
   *
   * @param processSystem a {@link neqsim.process.processmodel.ProcessSystem} object
   */
  public SystemMechanicalDesign(ProcessSystem processSystem) {
    this.processSystem = processSystem;
  }

  /**
   * getProcess.
   *
   * @return a {@link neqsim.process.processmodel.ProcessSystem} object
   */
  public ProcessSystem getProcess() {
    return processSystem;
  }

  /**
   * setCompanySpecificDesignStandards.
   *
   * @param name a {@link java.lang.String} object
   */
  public void setCompanySpecificDesignStandards(String name) {
    for (int i = 0; i < this.processSystem.getUnitOperations().size(); i++) {
      MechanicalDesign mechanicalDesign = getOrInitializeMechanicalDesign(this.getProcess().getUnitOperations().get(i));
      if (mechanicalDesign != null) {
        mechanicalDesign.setCompanySpecificDesignStandards(name);
      }
    }
  }

  /**
   * Run design calculations for all equipment in the process system.
   *
   * <p>
   * This method iterates through all unit operations, initializes missing mechanical designs, runs calculations, and
   * aggregates the results. Existing mechanical design objects are retained so caller-supplied standards, limits, and
   * sizing inputs are not discarded. After calling this method, all getters will return updated values.
   * </p>
   */
  public synchronized void runDesignCalculation() {
    calculate(SystemDesignExecutionMode.BEST_EFFORT);
  }

  /**
   * Run system mechanical design with explicit failure handling.
   *
   * <p>
   * In {@link SystemDesignExecutionMode#BEST_EFFORT} mode, independent equipment continues after a failure and the
   * returned result identifies partial aggregates. In {@link SystemDesignExecutionMode#FAIL_FAST} mode, the first
   * failure throws {@link SystemMechanicalDesignException}; its partial result identifies the failed item and every
   * item not attempted. Aggregate fields contain only successfully calculated equipment in either mode.
   * </p>
   *
   * @param executionMode failure handling mode
   * @return structured calculation result
   * @throws NullPointerException if executionMode is null
   * @throws SystemMechanicalDesignException on the first failure in fail-fast mode
   */
  public synchronized SystemMechanicalDesignResult calculate(SystemDesignExecutionMode executionMode) {
    Objects.requireNonNull(executionMode, "executionMode");
    // Reset all accumulators
    resetAccumulators();

    ArrayList<String> names = this.processSystem.getAllUnitNames();
    List<EquipmentDesignOutcome> outcomes = new ArrayList<EquipmentDesignOutcome>();
    for (int i = 0; i < names.size(); i++) {
      ProcessEquipmentInterface equipment = null;
      EquipmentDesignOutcome withoutSizing = null;
      try {
        equipment = this.processSystem.getUnit(names.get(i));
        if (equipment == null) {
          throw new IllegalStateException("Process equipment could not be resolved");
        }

        MechanicalDesign mecDesign = getOrInitializeMechanicalDesign(equipment);
        if (mecDesign == null) {
          throw new IllegalStateException("Mechanical design is not available for " + equipment.getName());
        }
        if (mecDesign.getClass() == MechanicalDesign.class) {
          boolean physical = !MechanicalDesignScope.isModelObject(equipment);
          withoutSizing = EquipmentDesignOutcome.withoutSizing(equipment.getName(), equipment.getClass().getName(),
              physical);
          if (physical && executionMode == SystemDesignExecutionMode.FAIL_FAST) {
            throw new UnsupportedOperationException("No native mechanical sizing method for " + equipment.getName());
          }
          outcomes.add(withoutSizing);
          continue;
        }
        mecDesign.calcDesign();
        if (mecDesign instanceof PartialEquipmentDesign) {
          outcomes.add(EquipmentDesignOutcome.partial(equipment.getName(), equipment.getClass().getName(),
              (PartialEquipmentDesign) mecDesign));
          continue;
        }

        // Accumulate totals
        double plotSpace = mecDesign.getModuleWidth() * mecDesign.getModuleLength();
        totalPlotSpace += plotSpace;
        totalVolume += mecDesign.getVolumeTotal();
        totalWeight += mecDesign.getWeightTotal();
        numberOfModules++;

        // Track dimensions
        totalFootprintLength += mecDesign.getModuleLength();
        totalFootprintWidth = Math.max(totalFootprintWidth, mecDesign.getModuleWidth());
        maxEquipmentHeight = Math.max(maxEquipmentHeight, mecDesign.getModuleHeight());

        // Classify equipment and accumulate by type
        String equipmentType = classifyEquipment(equipment);
        accumulateByType(equipmentType, mecDesign.getWeightTotal());

        // Accumulate by discipline
        accumulateByDiscipline(mecDesign);

        // Accumulate utility requirements
        accumulateUtilities(equipment);

        // Create equipment summary
        EquipmentDesignSummary summary = createEquipmentSummary(equipment, mecDesign);
        equipmentList.add(summary);

        outcomes.add(EquipmentDesignOutcome.calculated(equipment.getName(), equipment.getClass().getName()));

      } catch (Exception ex) {
        String equipmentType = equipment == null ? "" : equipment.getClass().getName();
        outcomes.add(
            withoutSizing == null ? EquipmentDesignOutcome.failed(names.get(i), equipmentType, ex) : withoutSizing);
        logger.error("Mechanical design failed for equipment " + names.get(i) + ": " + ex.getMessage(), ex);
        if (executionMode == SystemDesignExecutionMode.FAIL_FAST) {
          for (int j = i + 1; j < names.size(); j++) {
            outcomes.add(EquipmentDesignOutcome.skipped(names.get(j)));
          }
          designCalculationRevision++;
          designCalculationRun = false;
          lastCalculationResult = new SystemMechanicalDesignResult(designCalculationRevision, executionMode, outcomes);
          throw new SystemMechanicalDesignException("Mechanical design failed for equipment " + names.get(i), ex,
              lastCalculationResult);
        }
      }
    }

    designCalculationRevision++;
    lastCalculationResult = new SystemMechanicalDesignResult(designCalculationRevision, executionMode, outcomes);
    designCalculationRun = lastCalculationResult.isComplete();
    return lastCalculationResult;
  }

  /**
   * Return the current mechanical design, initializing it only when the equipment has no design yet.
   *
   * @param equipment process equipment
   * @return persistent mechanical design, or {@code null} when the equipment provides none
   */
  private MechanicalDesign getOrInitializeMechanicalDesign(ProcessEquipmentInterface equipment) {
    if (equipment == null) {
      return null;
    }
    MechanicalDesign mechanicalDesign = equipment.getMechanicalDesign();
    if (mechanicalDesign == null) {
      equipment.initMechanicalDesign();
      mechanicalDesign = equipment.getMechanicalDesign();
    }
    return mechanicalDesign;
  }

  /**
   * Reset all accumulators before running calculations.
   */
  private void resetAccumulators() {
    totalPlotSpace = 0.0;
    totalVolume = 0.0;
    totalWeight = 0.0;
    numberOfModules = 0;
    totalFootprintLength = 0.0;
    totalFootprintWidth = 0.0;
    maxEquipmentHeight = 0.0;
    totalPowerRequired = 0.0;
    totalPowerRecovered = 0.0;
    totalHeatingDuty = 0.0;
    totalCoolingDuty = 0.0;
    weightByEquipmentType.clear();
    weightByDiscipline.clear();
    equipmentCountByType.clear();
    equipmentList.clear();

    // Initialize discipline categories
    weightByDiscipline.put("Mechanical Equipment", 0.0);
    weightByDiscipline.put("Piping", 0.0);
    weightByDiscipline.put("Electrical & Instrumentation", 0.0);
    weightByDiscipline.put("Structural Steel", 0.0);
  }

  /**
   * Classify equipment into a type category.
   *
   * @param equipment the equipment to classify
   * @return the equipment type name
   */
  private String classifyEquipment(ProcessEquipmentInterface equipment) {
    String className = equipment.getClass().getSimpleName();

    // Map specific classes to broader categories
    if (className.contains("Separator") || className.contains("Scrubber")) {
      return "Separator";
    } else if (className.contains("Compressor")) {
      return "Compressor";
    } else if (className.contains("Pump")) {
      return "Pump";
    } else if (className.contains("Expander")) {
      return "Expander";
    } else if (className.contains("HeatExchanger") || className.contains("Cooler") || className.contains("Heater")) {
      return "Heat Exchanger";
    } else if (className.contains("Valve")) {
      return "Valve";
    } else if (className.contains("Tank")) {
      return "Tank";
    } else if (className.contains("Column") || className.contains("Distillation") || className.contains("Absorber")) {
      return "Column";
    } else if (className.contains("Mixer") || className.contains("Splitter")) {
      return "Mixer/Splitter";
    } else if (className.contains("Stream")) {
      return "Stream";
    } else if (className.contains("Pipeline") || className.contains("Pipe")) {
      return "Pipeline";
    } else if (className.contains("Well")) {
      return "Well";
    } else if (className.contains("Reservoir")) {
      return "Reservoir";
    } else {
      return "Other";
    }
  }

  /**
   * Accumulate weight by equipment type.
   *
   * @param type equipment type
   * @param weight weight to add
   */
  private void accumulateByType(String type, double weight) {
    Double current = weightByEquipmentType.get(type);
    if (current == null) {
      current = 0.0;
    }
    weightByEquipmentType.put(type, current + weight);

    Integer count = equipmentCountByType.get(type);
    if (count == null) {
      count = 0;
    }
    equipmentCountByType.put(type, count + 1);
  }

  /**
   * Accumulate weight by discipline.
   *
   * @param mecDesign mechanical design object
   */
  private void accumulateByDiscipline(MechanicalDesign mecDesign) {
    // Mechanical equipment (vessels, rotating equipment)
    double mechWeight = mecDesign.getWeightTotal() - mecDesign.getWeightPiping()
        - mecDesign.getWeightElectroInstrument() - mecDesign.getWeightStructualSteel();
    weightByDiscipline.put("Mechanical Equipment",
        weightByDiscipline.get("Mechanical Equipment") + Math.max(0, mechWeight));

    // Piping
    weightByDiscipline.put("Piping", weightByDiscipline.get("Piping") + mecDesign.getWeightPiping());

    // E&I
    weightByDiscipline.put("Electrical & Instrumentation",
        weightByDiscipline.get("Electrical & Instrumentation") + mecDesign.getWeightElectroInstrument());

    // Structural
    weightByDiscipline.put("Structural Steel",
        weightByDiscipline.get("Structural Steel") + mecDesign.getWeightStructualSteel());
  }

  /**
   * Accumulate utility requirements from equipment.
   *
   * @param equipment the equipment to check
   */
  private void accumulateUtilities(ProcessEquipmentInterface equipment) {
    try {
      if (equipment instanceof Compressor) {
        Compressor comp = (Compressor) equipment;
        totalPowerRequired += comp.getPower("kW");
      } else if (equipment instanceof Pump) {
        Pump pump = (Pump) equipment;
        totalPowerRequired += pump.getPower("kW");
      } else if (equipment instanceof Expander) {
        Expander exp = (Expander) equipment;
        totalPowerRecovered += Math.abs(exp.getPower("kW"));
      } else if (equipment instanceof Heater) {
        Heater heater = (Heater) equipment;
        double duty = heater.getDuty();
        if (duty > 0) {
          totalHeatingDuty += duty / 1000.0; // Convert to kW
        } else {
          totalCoolingDuty += Math.abs(duty) / 1000.0;
        }
      }
    } catch (Exception e) {
      // Ignore if equipment doesn't have power/duty
    }
  }

  /**
   * Create an equipment design summary.
   *
   * @param equipment the equipment
   * @param mecDesign the mechanical design
   * @return equipment design summary
   */
  private EquipmentDesignSummary createEquipmentSummary(ProcessEquipmentInterface equipment,
      MechanicalDesign mecDesign) {
    String type = classifyEquipment(equipment);
    EquipmentDesignSummary summary = new EquipmentDesignSummary(equipment.getName(), type);
    summary.setWeight(mecDesign.getWeightTotal());
    if (mecDesign instanceof CompressorMechanicalDesign) {
      summary.sizingWarning = ((CompressorMechanicalDesign) mecDesign).getImpellerSizingWarning();
    }
    summary.setDesignPressure(mecDesign.getMaxDesignPressure());
    summary.setDesignTemperature(mecDesign.getMaxOperationTemperature("C") + 30.0);

    // Set power/duty based on equipment type
    try {
      if (equipment instanceof Compressor) {
        summary.setPower(((Compressor) equipment).getPower("kW"));
      } else if (equipment instanceof Pump) {
        summary.setPower(((Pump) equipment).getPower("kW"));
      } else if (equipment instanceof Expander) {
        summary.setPower(-Math.abs(((Expander) equipment).getPower("kW")));
      } else if (equipment instanceof Heater) {
        summary.setDuty(((Heater) equipment).getDuty() / 1000.0);
      }
    } catch (Exception e) {
      // Ignore
    }

    // Set dimensions
    String dims = String.format("%.1fm x %.1fm x %.1fm", mecDesign.getModuleLength(), mecDesign.getModuleWidth(),
        mecDesign.getModuleHeight());
    summary.setDimensions(dims);
    summary.setLength(mecDesign.getModuleLength());
    summary.setWidth(mecDesign.getModuleWidth());
    summary.setHeight(mecDesign.getModuleHeight());

    return summary;
  }

  /**
   * setDesign.
   */
  public void setDesign() {
    for (int i = 0; i < this.processSystem.getUnitOperations().size(); i++) {
      MechanicalDesign mechanicalDesign = getOrInitializeMechanicalDesign(
          this.processSystem.getUnitOperations().get(i));
      if (mechanicalDesign != null) {
        mechanicalDesign.setDesign();
      }
    }
  }

  /**
   * Getter for the field <code>totalPlotSpace</code>.
   *
   * @return a double
   */
  public double getTotalPlotSpace() {
    return totalPlotSpace;
  }

  /**
   * Getter for the field <code>totalVolume</code>.
   *
   * @return a double
   */
  public double getTotalVolume() {
    return totalVolume;
  }

  /**
   * Return the sizing warnings captured alongside the equipment weights in the latest system calculation.
   *
   * @return independent list of warnings, including failed compressor impeller limits
   */
  public List<String> getSizingWarnings() {
    List<String> warnings = new ArrayList<String>();
    for (EquipmentDesignSummary item : equipmentList) {
      if (item.sizingWarning != null && !item.sizingWarning.isEmpty()) {
        warnings.add(item.sizingWarning);
      }
    }
    return warnings;
  }

  /**
   * Getter for the field <code>totalWeight</code>.
   *
   * @return a double
   */
  public double getTotalWeight() {
    return totalWeight;
  }

  /**
   * Get the total number of modules.
   *
   * @return number of modules
   */
  public int getTotalNumberOfModules() {
    return numberOfModules;
  }

  // ============================================================================
  // New Getters for Enhanced Breakdowns
  // ============================================================================

  /**
   * Get weight breakdown by equipment type.
   *
   * @return map of equipment type to total weight in kg
   */
  public Map<String, Double> getWeightByEquipmentType() {
    return new LinkedHashMap<String, Double>(weightByEquipmentType);
  }

  /**
   * Get weight breakdown by discipline.
   *
   * @return map of discipline to total weight in kg
   */
  public Map<String, Double> getWeightByDiscipline() {
    return new LinkedHashMap<String, Double>(weightByDiscipline);
  }

  /**
   * Get equipment count by type.
   *
   * @return map of equipment type to count
   */
  public Map<String, Integer> getEquipmentCountByType() {
    return new LinkedHashMap<String, Integer>(equipmentCountByType);
  }

  /**
   * Get list of all equipment with design summaries.
   *
   * @return list of equipment design summaries
   */
  public List<EquipmentDesignSummary> getEquipmentList() {
    List<EquipmentDesignSummary> result = new ArrayList<EquipmentDesignSummary>();
    for (EquipmentDesignSummary summary : equipmentList) {
      result.add(new EquipmentDesignSummary(summary));
    }
    return result;
  }

  /**
   * Check whether this object contains a completed aggregate calculation.
   *
   * @return {@code true} after {@link #runDesignCalculation()} completes
   */
  public boolean hasRunDesignCalculation() {
    return designCalculationRun;
  }

  /**
   * Get the persistent calculation revision.
   *
   * @return number of completed calculation attempts, including structured partial results
   */
  public long getDesignCalculationRevision() {
    return designCalculationRevision;
  }

  /**
   * Get the structured outcome from the most recent system design attempt.
   *
   * @return immutable result, or an empty optional before the first attempt
   */
  public synchronized Optional<SystemMechanicalDesignResult> getLastCalculationResult() {
    return Optional.ofNullable(lastCalculationResult);
  }

  /**
   * Get total power required (compressors + pumps).
   *
   * @return total power in kW
   */
  public double getTotalPowerRequired() {
    return totalPowerRequired;
  }

  /**
   * Get total power recovered (expanders).
   *
   * @return total recovered power in kW
   */
  public double getTotalPowerRecovered() {
    return totalPowerRecovered;
  }

  /**
   * Get net power requirement.
   *
   * @return net power (required - recovered) in kW
   */
  public double getNetPowerRequirement() {
    return totalPowerRequired - totalPowerRecovered;
  }

  /**
   * Get total heating duty.
   *
   * @return total heating duty in kW
   */
  public double getTotalHeatingDuty() {
    return totalHeatingDuty;
  }

  /**
   * Get total cooling duty.
   *
   * @return total cooling duty in kW
   */
  public double getTotalCoolingDuty() {
    return totalCoolingDuty;
  }

  /**
   * Get total footprint length.
   *
   * @return total length in meters
   */
  public double getTotalFootprintLength() {
    return totalFootprintLength;
  }

  /**
   * Get total footprint width.
   *
   * @return maximum width in meters
   */
  public double getTotalFootprintWidth() {
    return totalFootprintWidth;
  }

  /**
   * Get maximum equipment height.
   *
   * @return maximum height in meters
   */
  public double getMaxEquipmentHeight() {
    return maxEquipmentHeight;
  }

  // ============================================================================
  // Summary Report Generation
  // ============================================================================

  /**
   * Generate a comprehensive summary report.
   *
   * @return formatted summary report string
   */
  public String generateSummaryReport() {
    StringBuilder sb = new StringBuilder();
    String separator = repeat("=", 70);
    String subSeparator = repeat("-", 70);

    sb.append(separator).append("\n");
    sb.append("PROCESS MECHANICAL DESIGN SUMMARY\n");
    sb.append("Process: ").append(processSystem.getName()).append("\n");
    sb.append(separator).append("\n\n");

    // Overall Summary
    sb.append("OVERALL SUMMARY\n");
    sb.append(subSeparator).append("\n");
    sb.append(String.format("Total Equipment Count:     %d\n", numberOfModules));
    sb.append(String.format("Total Weight:              %.0f kg (%.1f tonnes)\n", totalWeight, totalWeight / 1000.0));
    sb.append(String.format("Total Volume:              %.1f m³\n", totalVolume));
    sb.append(String.format("Total Plot Space:          %.1f m²\n", totalPlotSpace));
    sb.append(String.format("Footprint (L x W):         %.1f x %.1f m\n", totalFootprintLength, totalFootprintWidth));
    sb.append(String.format("Max Equipment Height:      %.1f m\n", maxEquipmentHeight));
    sb.append("\n");

    // Utility Requirements
    sb.append("UTILITY REQUIREMENTS\n");
    sb.append(subSeparator).append("\n");
    sb.append(String.format("Power Required:            %.0f kW\n", totalPowerRequired));
    sb.append(String.format("Power Recovered:           %.0f kW\n", totalPowerRecovered));
    sb.append(String.format("Net Power:                 %.0f kW\n", getNetPowerRequirement()));
    sb.append(String.format("Heating Duty:              %.0f kW\n", totalHeatingDuty));
    sb.append(String.format("Cooling Duty:              %.0f kW\n", totalCoolingDuty));
    sb.append("\n");

    for (String warning : getSizingWarnings()) {
      sb.append("WARNING: ").append(warning).append("\n");
    }

    // Weight by Equipment Type
    sb.append("WEIGHT BY EQUIPMENT TYPE\n");
    sb.append(subSeparator).append("\n");
    sb.append(String.format("%-25s %10s %10s %10s\n", "Equipment Type", "Count", "Weight (kg)", "% of Total"));
    for (Map.Entry<String, Double> entry : weightByEquipmentType.entrySet()) {
      int count = equipmentCountByType.getOrDefault(entry.getKey(), 0);
      double percentage = (totalWeight > 0) ? (entry.getValue() / totalWeight * 100.0) : 0.0;
      sb.append(String.format("%-25s %10d %10.0f %10.1f%%\n", entry.getKey(), count, entry.getValue(), percentage));
    }
    sb.append("\n");

    // Weight by Discipline
    sb.append("WEIGHT BY DISCIPLINE\n");
    sb.append(subSeparator).append("\n");
    sb.append(String.format("%-30s %15s %10s\n", "Discipline", "Weight (kg)", "% of Total"));
    for (Map.Entry<String, Double> entry : weightByDiscipline.entrySet()) {
      double percentage = (totalWeight > 0) ? (entry.getValue() / totalWeight * 100.0) : 0.0;
      sb.append(String.format("%-30s %15.0f %10.1f%%\n", entry.getKey(), entry.getValue(), percentage));
    }
    sb.append("\n");

    // Equipment List
    sb.append("EQUIPMENT LIST\n");
    sb.append(subSeparator).append("\n");
    sb.append(String.format("%-20s %-15s %12s %12s %12s\n", "Name", "Type", "Weight (kg)", "Power (kW)", "Duty (kW)"));
    for (EquipmentDesignSummary item : equipmentList) {
      String powerStr = (item.getPower() != 0) ? String.format("%.0f", item.getPower()) : "-";
      String dutyStr = (item.getDuty() != 0) ? String.format("%.0f", item.getDuty()) : "-";
      sb.append(String.format("%-20s %-15s %12.0f %12s %12s\n", truncate(item.getName(), 20),
          truncate(item.getType(), 15), item.getWeight(), powerStr, dutyStr));
    }
    sb.append("\n");

    sb.append(separator).append("\n");
    sb.append("END OF REPORT\n");

    return sb.toString();
  }

  /**
   * Generate a JSON-format summary (legacy method).
   *
   * @return JSON string
   * @deprecated Use {@link #toJson()} instead for proper Gson serialization
   */
  @Deprecated
  public String generateJsonSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("{\n");
    sb.append(String.format(Locale.ROOT, "  \"processName\": \"%s\",\n", processSystem.getName()));
    sb.append(String.format(Locale.ROOT, "  \"totalWeight\": %.1f,\n", totalWeight));
    sb.append(String.format(Locale.ROOT, "  \"totalVolume\": %.1f,\n", totalVolume));
    sb.append(String.format(Locale.ROOT, "  \"totalPlotSpace\": %.1f,\n", totalPlotSpace));
    sb.append(String.format(Locale.ROOT, "  \"equipmentCount\": %d,\n", numberOfModules));
    sb.append(String.format(Locale.ROOT, "  \"powerRequired\": %.1f,\n", totalPowerRequired));
    sb.append(String.format(Locale.ROOT, "  \"powerRecovered\": %.1f,\n", totalPowerRecovered));
    sb.append(String.format(Locale.ROOT, "  \"heatingDuty\": %.1f,\n", totalHeatingDuty));
    sb.append(String.format(Locale.ROOT, "  \"coolingDuty\": %.1f,\n", totalCoolingDuty));

    sb.append("  \"weightByType\": {\n");
    int i = 0;
    for (Map.Entry<String, Double> entry : weightByEquipmentType.entrySet()) {
      sb.append(String.format(Locale.ROOT, "    \"%s\": %.1f", entry.getKey(), entry.getValue()));
      sb.append((++i < weightByEquipmentType.size()) ? ",\n" : "\n");
    }
    sb.append("  },\n");

    sb.append("  \"weightByDiscipline\": {\n");
    i = 0;
    for (Map.Entry<String, Double> entry : weightByDiscipline.entrySet()) {
      sb.append(String.format(Locale.ROOT, "    \"%s\": %.1f", entry.getKey(), entry.getValue()));
      sb.append((++i < weightByDiscipline.size()) ? ",\n" : "\n");
    }
    sb.append("  }\n");

    sb.append("}\n");
    return sb.toString();
  }

  /**
   * Export mechanical design data to JSON format.
   *
   * <p>
   * This method creates a {@link MechanicalDesignResponse} object and serializes it to JSON using Gson. The JSON
   * includes system-level totals, weight breakdowns by type and discipline, utility requirements, and an equipment list
   * with key design parameters.
   * </p>
   *
   * <p>
   * Usage example:
   * </p>
   *
   * <pre>
   * {@code
   * SystemMechanicalDesign mecDesign = new SystemMechanicalDesign(process);
   * mecDesign.runDesignCalculation();
   * String json = mecDesign.toJson();
   * // json contains properly formatted JSON with all design data
   * }
   * </pre>
   *
   * @return JSON string representation of the mechanical design
   */
  public String toJson() {
    MechanicalDesignResponse response = new MechanicalDesignResponse(this);
    return response.toJson();
  }

  /**
   * Export mechanical design data to compact JSON format (no pretty printing).
   *
   * @return compact JSON string
   */
  public String toCompactJson() {
    MechanicalDesignResponse response = new MechanicalDesignResponse(this);
    return response.toCompactJson();
  }

  /**
   * Get the mechanical design response object.
   *
   * <p>
   * This method returns a {@link MechanicalDesignResponse} object that can be further customized or combined with other
   * data before serialization.
   * </p>
   *
   * @return MechanicalDesignResponse object
   */
  public MechanicalDesignResponse getResponse() {
    return new MechanicalDesignResponse(this);
  }

  /**
   * Truncate a string to a maximum length.
   *
   * @param str the string
   * @param maxLen maximum length
   * @return truncated string
   */
  private String truncate(String str, int maxLen) {
    if (str == null) {
      return "";
    }
    return (str.length() <= maxLen) ? str : str.substring(0, maxLen - 2) + "..";
  }

  /**
   * Repeat a string n times (Java 8 compatible).
   *
   * @param str string to repeat
   * @param count number of times
   * @return repeated string
   */
  private static String repeat(String str, int count) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < count; i++) {
      sb.append(str);
    }
    return sb.toString();
  }

  /**
   * getMechanicalWeight.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getMechanicalWeight(String unit) {
    double weight = 0.0;
    for (int i = 0; i < processSystem.getUnitOperations().size(); i++) {
      ProcessEquipmentInterface equipment = processSystem.getUnitOperations().get(i);
      MechanicalDesign mechanicalDesign = getOrInitializeMechanicalDesign(equipment);
      if (mechanicalDesign == null) {
        continue;
      }
      mechanicalDesign.calcDesign();
      logger.debug("Equipment {} mechanical weight {} kg", equipment.getName(), mechanicalDesign.getWeightTotal());
      weight += mechanicalDesign.getWeightTotal();
    }
    return weight;
  }

  // ============================================================================
  // Cost Estimation Integration
  // ============================================================================

  /**
   * Get the process cost estimate for this system.
   *
   * <p>
   * This method provides direct access to cost estimation from the mechanical design context. It creates a
   * ProcessCostEstimate and calculates all costs based on the equipment in the process.
   * </p>
   *
   * <p>
   * Example:
   * </p>
   *
   * <pre>
   * {@code
   * SystemMechanicalDesign mecDesign = new SystemMechanicalDesign(process);
   * mecDesign.runDesignCalculation();
   * ProcessCostEstimate costEst = mecDesign.getCostEstimate();
   * System.out.println("PEC: $" + costEst.getTotalPurchasedEquipmentCost());
   * }
   * </pre>
   *
   * @return the process cost estimate
   */
  public neqsim.process.costestimation.ProcessCostEstimate getCostEstimate() {
    neqsim.process.costestimation.ProcessCostEstimate costEstimate = new neqsim.process.costestimation.ProcessCostEstimate(
        processSystem, this);
    costEstimate.calculateAllCosts();
    return costEstimate;
  }

  /**
   * Get combined mechanical design and cost estimation JSON.
   *
   * <p>
   * This convenience method returns a comprehensive JSON report including both mechanical design data and cost
   * estimates.
   * </p>
   *
   * @return JSON string with combined data
   */
  public String toJsonWithCosts() {
    neqsim.process.costestimation.ProcessCostEstimate costEst = getCostEstimate();

    Map<String, Object> combined = new LinkedHashMap<String, Object>();
    combined.put("processName", (processSystem != null) ? processSystem.getName() : "Unknown");
    combined.put("reportType", "SystemMechanicalDesignWithCosts");
    combined.put("generatedAt", java.time.Instant.now().toString());

    // Mechanical design summary
    Map<String, Object> mecSummary = new LinkedHashMap<String, Object>();
    mecSummary.put("totalWeight_kg", totalWeight);
    mecSummary.put("sizingWarnings", getSizingWarnings());
    mecSummary.put("totalVolume_m3", totalVolume);
    mecSummary.put("totalPlotSpace_m2", totalPlotSpace);
    mecSummary.put("equipmentCount", equipmentList.size());
    combined.put("mechanicalDesignSummary", mecSummary);

    // Utility requirements
    Map<String, Object> utilities = new LinkedHashMap<String, Object>();
    utilities.put("totalPowerRequired_kW", totalPowerRequired);
    utilities.put("totalPowerRecovered_kW", totalPowerRecovered);
    utilities.put("netPowerRequired_kW", totalPowerRequired - totalPowerRecovered);
    utilities.put("totalHeatingDuty_kW", totalHeatingDuty);
    utilities.put("totalCoolingDuty_kW", totalCoolingDuty);
    combined.put("utilityRequirements", utilities);

    // Cost summary
    Map<String, Object> costSummary = new LinkedHashMap<String, Object>();
    costSummary.put("purchasedEquipmentCost_USD", costEst.getTotalPurchasedEquipmentCost());
    costSummary.put("bareModuleCost_USD", costEst.getTotalBareModuleCost());
    costSummary.put("totalModuleCost_USD", costEst.getTotalModuleCost());
    costSummary.put("grassRootsCost_USD", costEst.getTotalGrassRootsCost());
    costSummary.put("installationManHours", costEst.getTotalInstallationManHours());
    combined.put("costSummary", costSummary);

    // Estimate basis and project cost stack
    combined.put("estimateBasis", costEst.getEstimateBasis().toMap());
    combined.put("projectCostBreakdown_USD", costEst.getProjectCostBreakdown());
    combined.put("detailedEstimateResult", costEst.getDetailedEstimateResult().toMap());

    // Breakdowns
    combined.put("weightByEquipmentType_kg", weightByEquipmentType);
    combined.put("weightByDiscipline_kg", weightByDiscipline);
    combined.put("costByEquipmentType_USD", costEst.getCostByEquipmentType());

    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(combined);
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return Objects.hash(numberOfModules, processSystem, totalPlotSpace, totalVolume, totalWeight, totalPowerRequired,
        totalPowerRecovered, totalHeatingDuty, totalCoolingDuty, designCalculationRun, designCalculationRevision);
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null) {
      return false;
    }
    if (getClass() != obj.getClass()) {
      return false;
    }
    SystemMechanicalDesign other = (SystemMechanicalDesign) obj;
    return numberOfModules == other.numberOfModules && Objects.equals(processSystem, other.processSystem)
        && Double.doubleToLongBits(totalPlotSpace) == Double.doubleToLongBits(other.totalPlotSpace)
        && Double.doubleToLongBits(totalVolume) == Double.doubleToLongBits(other.totalVolume)
        && Double.doubleToLongBits(totalWeight) == Double.doubleToLongBits(other.totalWeight)
        && Double.doubleToLongBits(totalPowerRequired) == Double.doubleToLongBits(other.totalPowerRequired)
        && Double.doubleToLongBits(totalPowerRecovered) == Double.doubleToLongBits(other.totalPowerRecovered)
        && Double.doubleToLongBits(totalHeatingDuty) == Double.doubleToLongBits(other.totalHeatingDuty)
        && Double.doubleToLongBits(totalCoolingDuty) == Double.doubleToLongBits(other.totalCoolingDuty)
        && designCalculationRun == other.designCalculationRun
        && designCalculationRevision == other.designCalculationRevision;
  }
}
