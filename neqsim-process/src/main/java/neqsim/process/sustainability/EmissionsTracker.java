package neqsim.process.sustainability;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.diffpressure.Orifice;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.filter.Filter;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.pipeline.PipeLineInterface;
import neqsim.process.equipment.powergeneration.CombinedCycleSystem;
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.powergeneration.gasturbine.PlatformPowerSystem;
import neqsim.process.equipment.powergeneration.gasturbine.PlatformPowerSystemUnit;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.reactor.FurnaceBurner;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.reservoir.WellFlow;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.ComponentSplitter;
import neqsim.process.equipment.splitter.SplitterInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.subsea.SimpleFlowLine;
import neqsim.process.equipment.subsea.SubseaWell;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.MultiVariableAdjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.SetPoint;
import neqsim.process.equipment.valve.ValveInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Tracks CO2 equivalent emissions and energy consumption for a ProcessSystem.
 *
 * <p>
 * This class provides comprehensive sustainability metrics for process systems:
 * <ul>
 * <li><b>CO2e Emissions:</b> Per equipment and system-wide accounting</li>
 * <li><b>Energy Consumption:</b> Power breakdown by equipment type</li>
 * <li><b>Flaring Emissions:</b> Direct and cumulative CO2 from flaring</li>
 * <li><b>Regulatory Reporting:</b> Export formats for EU ETS, EPA, etc.</li>
 * </ul>
 *
 * <p>
 * The CO2 of a unit is either <b>direct</b> (carbon burned in a flare, turbine, furnace or fired heater) or
 * <b>indirect</b> (electric power times the grid emission factor). When gas turbines on site supply the power, the CO2
 * is already in the turbine fuel. Select {@link PowerSource#ON_SITE} for that case, so the same power is not counted
 * twice. Compressors that are connected to a turbine as driven loads are always taken as supplied on site.
 * </p>
 *
 * <p>
 * Units that may use energy or emit CO2, but that this class has no calculation for, get zero and are listed in
 * {@link EmissionsReport#notEvaluated}. Check that list before a total is used.
 * </p>
 *
 * <h2>Usage Example:</h2>
 *
 * <pre>
 * ProcessSystem process = new ProcessSystem();
 * // ... configure process ...
 * process.run();
 *
 * EmissionsTracker tracker = new EmissionsTracker(process);
 * EmissionsReport report = tracker.calculateEmissions();
 *
 * System.out.println("Total CO2e: " + report.getTotalCO2e("kg/hr") + " kg/hr");
 * System.out.println("Flaring: " + report.getFlaringCO2e("kg/hr") + " kg/hr");
 * System.out.println("Power consumption: " + report.getTotalPower("MW") + " MW");
 *
 * // Export for regulatory compliance
 * report.exportToCSV("emissions_report.csv");
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class EmissionsTracker implements Serializable {
  private static final long serialVersionUID = 1000L;

  private final ProcessSystem processSystem;
  private double gridEmissionFactor = 0.4; // kg CO2/kWh default (varies by region)
  private double naturalGasEmissionFactor = 2.75; // kg CO2 per kg natural gas burned
  private boolean includeIndirectEmissions = true;
  private Instant trackingStartTime;
  private List<EmissionsSnapshot> history = new ArrayList<>();

  /** Fan power of a cooler as a fraction of the heat removed (rough approximation for air coolers). */
  private static final double FAN_POWER_FRACTION = 0.02;
  /** Lower heating value of the natural gas burned in fired heaters in kJ/kg, same default as {@link FiredHeater}. */
  private static final double NATURAL_GAS_LHV_KJ_PER_KG = 48000.0;
  /** Seconds in one hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;

  /**
   * Unit types that use no energy of their own and emit nothing. All other types without a calculation are reported.
   */
  private static final List<Class<?>> PASSIVE_TYPES = Collections.unmodifiableList(Arrays.<Class<?>>asList(
      StreamInterface.class, ValveInterface.class, MixerInterface.class, SplitterInterface.class,
      ComponentSplitter.class, Separator.class, PipeLineInterface.class, Manifold.class, Tank.class, Filter.class,
      Orifice.class, SimpleReservoir.class, WellFlow.class, SubseaWell.class, SimpleFlowLine.class, Recycle.class,
      Adjuster.class, MultiVariableAdjuster.class, SetPoint.class, Calculator.class));

  /** Where the electric power of the process comes from. */
  private PowerSource powerSource = PowerSource.GRID;
  /** Energy used by heaters that do not have a fuel model of their own. */
  private HeaterEnergySource heaterEnergySource = HeaterEnergySource.ELECTRIC;
  /** Heat to the process divided by fuel energy (LHV) when heaters are fired. */
  private double firedHeaterEfficiency = 0.85;

  /**
   * Creates an emissions tracker for a process system.
   *
   * @param processSystem the process system to track
   */
  public EmissionsTracker(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    this.trackingStartTime = Instant.now();
  }

  /**
   * Calculates current emissions from the process system.
   *
   * @return an EmissionsReport with detailed breakdown
   */
  public EmissionsReport calculateEmissions() {
    EmissionsReport report = new EmissionsReport();
    report.timestamp = Instant.now();
    report.processName = processSystem.getName();
    report.powerSource = powerSource;

    Set<Compressor> turbineDriven = findTurbineDrivenCompressors();
    for (ProcessEquipmentInterface equipment : processSystem.getUnitOperations()) {
      EquipmentEmissions eqEmissions = calculateEquipmentEmissions(equipment, turbineDriven);
      report.equipmentEmissions.put(equipment.getName(), eqEmissions);
      report.totalCO2eKgPerHr += eqEmissions.directCO2eKgPerHr + eqEmissions.indirectCO2eKgPerHr;
      report.totalPowerKW += eqEmissions.powerConsumptionKW;
      report.totalHeatDutyKW += eqEmissions.heatDutyKW;
      if (eqEmissions.category == EmissionCategory.HEAT_RECOVERY) {
        report.totalRecoveredHeatKW += eqEmissions.heatDutyKW;
      }
      if (!eqEmissions.evaluated) {
        report.notEvaluated.add(eqEmissions.equipmentName + " (" + eqEmissions.equipmentType + ")");
      }
    }
    addPowerSupplyNotes(report);

    return report;
  }

  /**
   * Finds the compressors that a gas turbine in the process drives directly.
   *
   * <p>
   * The fuel of the turbine already holds the CO2 of these machines, so they must not get grid emissions as well.
   * </p>
   *
   * @return compressors connected to a gas turbine as shaft loads, compared by identity
   */
  private Set<Compressor> findTurbineDrivenCompressors() {
    Set<Compressor> driven = Collections.newSetFromMap(new IdentityHashMap<>());
    for (ProcessEquipmentInterface equipment : processSystem.getUnitOperations()) {
      if (equipment instanceof GasTurbine) {
        driven.addAll(((GasTurbine) equipment).getDrivenLoads());
      } else if (equipment instanceof GasTurbineUnit) {
        driven.addAll(((GasTurbineUnit) equipment).getDrivenCompressors());
      }
    }
    return driven;
  }

  /**
   * Adds a note when the selected power source does not fit the units in the process.
   *
   * <p>
   * Two cases give a wrong total: a turbine that can supply the power while the power is also counted with the grid
   * factor (double counting), and power said to be made on site without any fuel in the model (missing CO2).
   * </p>
   *
   * @param report report with all units evaluated
   */
  private void addPowerSupplyNotes(EmissionsReport report) {
    boolean hasGenerator = false;
    boolean hasFreeGenerator = false;
    for (ProcessEquipmentInterface equipment : processSystem.getUnitOperations()) {
      hasGenerator |= isFuelledGenerator(equipment);
      hasFreeGenerator |= isFuelledGenerator(equipment) && !hasDrivenCompressors(equipment);
    }
    double gridCO2 = 0.0;
    double onSitePowerKW = 0.0;
    for (EquipmentEmissions emissions : report.equipmentEmissions.values()) {
      gridCO2 += emissions.indirectCO2eKgPerHr;
      if (emissions.suppliedOnSite) {
        // Electric heaters report their electricity as heat duty
        onSitePowerKW += emissions.category == EmissionCategory.HEATING ? emissions.heatDutyKW
            : emissions.powerConsumptionKW;
      }
    }
    if (powerSource == PowerSource.GRID && hasFreeGenerator && gridCO2 > 0.0) {
      report.notes.add(String.format(Locale.US,
          "The process has a gas turbine, and %.1f kg/hr CO2 is also counted for power from the grid. If the turbine"
              + " supplies this power, use setPowerSource(ON_SITE) to avoid counting it twice.",
          gridCO2));
    }
    if (powerSource == PowerSource.ON_SITE && !hasGenerator && onSitePowerKW > 0.0) {
      report.notes.add(String.format(Locale.US,
          "%.1f kW is supplied on site, but the process has no gas turbine. The CO2 of this power is not in the"
              + " total.",
          onSitePowerKW));
    }
  }

  /**
   * Checks if a unit makes power from fuel and has its CO2 calculated by this class.
   *
   * @param equipment unit to check
   * @return true for gas turbines, combined cycles and platform power systems
   */
  private static boolean isFuelledGenerator(ProcessEquipmentInterface equipment) {
    return equipment instanceof GasTurbine || equipment instanceof GasTurbineUnit
        || equipment instanceof CombinedCycleSystem || equipment instanceof PlatformPowerSystemUnit;
  }

  /**
   * Checks if a gas turbine is connected to compressors, so that its power is already accounted for.
   *
   * @param equipment unit to check
   * @return true when the unit is a turbine with driven compressors
   */
  private static boolean hasDrivenCompressors(ProcessEquipmentInterface equipment) {
    if (equipment instanceof GasTurbine) {
      return !((GasTurbine) equipment).getDrivenLoads().isEmpty();
    }
    return equipment instanceof GasTurbineUnit && !((GasTurbineUnit) equipment).getDrivenCompressors().isEmpty();
  }

  /**
   * Records a snapshot of emissions for time-series tracking.
   */
  public void recordSnapshot() {
    EmissionsReport report = calculateEmissions();
    EmissionsSnapshot snapshot = new EmissionsSnapshot();
    snapshot.timestamp = Instant.now();
    snapshot.totalCO2eKgPerHr = report.totalCO2eKgPerHr;
    snapshot.totalPowerKW = report.totalPowerKW;
    history.add(snapshot);
  }

  /**
   * Gets cumulative emissions over the tracking period.
   *
   * @return cumulative CO2e in kg
   */
  public double getCumulativeCO2e() {
    if (history.size() < 2) {
      return 0.0;
    }

    double cumulative = 0.0;
    for (int i = 1; i < history.size(); i++) {
      EmissionsSnapshot prev = history.get(i - 1);
      EmissionsSnapshot curr = history.get(i);
      Duration dt = Duration.between(prev.timestamp, curr.timestamp);
      double hours = dt.toMillis() / 3600000.0;
      double avgRate = (prev.totalCO2eKgPerHr + curr.totalCO2eKgPerHr) / 2.0;
      cumulative += avgRate * hours;
    }

    return cumulative;
  }

  /**
   * Calculates the emissions of one unit.
   *
   * <p>
   * Subclasses are tested before their parent: an expander is also a compressor, and coolers, heat exchangers and fired
   * heaters are also heaters.
   * </p>
   *
   * @param equipment unit to evaluate
   * @param turbineDriven compressors that a gas turbine in the process drives
   * @return emissions, power and heat duty of the unit
   */
  private EquipmentEmissions calculateEquipmentEmissions(ProcessEquipmentInterface equipment,
      Set<Compressor> turbineDriven) {
    EquipmentEmissions emissions = new EquipmentEmissions();
    emissions.equipmentName = equipment.getName();
    emissions.equipmentType = equipment.getClass().getSimpleName();

    if (equipment instanceof Expander) {
      // Generated power is reported as negative consumption. It gives no CO2 credit.
      emissions.powerConsumptionKW = -Math.abs(((Expander) equipment).getPower("kW"));
      emissions.category = EmissionCategory.EXPANSION;
    } else if (equipment instanceof Compressor) {
      emissions.category = EmissionCategory.COMPRESSION;
      setElectricPower(emissions, ((Compressor) equipment).getPower("kW"), turbineDriven.contains(equipment));
    } else if (equipment instanceof Pump) {
      emissions.category = EmissionCategory.PUMPING;
      setElectricPower(emissions, ((Pump) equipment).getPower("kW"), false);
    } else if (equipment instanceof Heater) {
      calculateHeatTransfer((Heater) equipment, emissions);
    } else if (!calculateCombustion(equipment, emissions)) {
      emissions.evaluated = PASSIVE_TYPES.stream().anyMatch(type -> type.isInstance(equipment));
    }
    return emissions;
  }

  /**
   * Calculates the CO2 of units that burn fuel or flare gas.
   *
   * @param equipment unit to evaluate
   * @param emissions result to fill in
   * @return false when the unit is not of a type that is handled here
   */
  private static boolean calculateCombustion(ProcessEquipmentInterface equipment, EquipmentEmissions emissions) {
    emissions.category = EmissionCategory.COMBUSTION;
    if (equipment instanceof Flare) {
      emissions.category = EmissionCategory.FLARING;
      emissions.directCO2eKgPerHr = ((Flare) equipment).getCO2Emission() * SECONDS_PER_HOUR;
    } else if (equipment instanceof FurnaceBurner) {
      // The table is empty before the burner has run
      Double rate = ((FurnaceBurner) equipment).getEmissionRatesKgPerHr().get("CO2");
      emissions.evaluated = rate != null;
      emissions.directCO2eKgPerHr = rate == null ? 0.0 : rate;
    } else if (equipment instanceof GasTurbine) {
      emissions.directCO2eKgPerHr = ((GasTurbine) equipment).getCO2Emission("kg/hr");
    } else if (equipment instanceof GasTurbineUnit) {
      emissions.directCO2eKgPerHr = ((GasTurbineUnit) equipment).getCO2EmissionKgPerHr();
    } else if (equipment instanceof CombinedCycleSystem) {
      emissions.directCO2eKgPerHr = ((CombinedCycleSystem) equipment).getCO2Emission("kg/hr");
    } else if (equipment instanceof PlatformPowerSystemUnit) {
      PlatformPowerSystem.Result result = ((PlatformPowerSystemUnit) equipment).getLastResult();
      emissions.evaluated = result != null;
      emissions.directCO2eKgPerHr = result == null ? 0.0 : result.getCo2KgPerHr();
    } else {
      emissions.category = EmissionCategory.OTHER;
      return false;
    }
    return true;
  }

  /**
   * Calculates energy use and CO2 of heaters, coolers and heat exchangers.
   *
   * <p>
   * Heat moved between two process streams is recovered heat. It needs no fuel or power and gives no CO2. A heater with
   * negative duty removes heat, and is treated as a cooler.
   * </p>
   *
   * @param heater unit to evaluate
   * @param emissions result to fill in
   */
  private void calculateHeatTransfer(Heater heater, EquipmentEmissions emissions) {
    emissions.heatDutyKW = Math.abs(heater.getDuty() / 1000.0); // W to kW
    if (isHeatRecovery(heater)) {
      emissions.category = EmissionCategory.HEAT_RECOVERY;
    } else if (heater instanceof FiredHeater) {
      emissions.category = EmissionCategory.COMBUSTION;
      emissions.directCO2eKgPerHr = ((FiredHeater) heater).getCO2Emissions("kg/hr");
    } else if (heater instanceof Cooler || heater.getDuty() < 0.0) {
      emissions.category = EmissionCategory.COOLING;
      setElectricPower(emissions, emissions.heatDutyKW * FAN_POWER_FRACTION, false);
    } else if (heaterEnergySource == HeaterEnergySource.FIRED) {
      emissions.category = EmissionCategory.HEATING;
      double fuelKgPerHr = emissions.heatDutyKW * SECONDS_PER_HOUR / firedHeaterEfficiency / NATURAL_GAS_LHV_KJ_PER_KG;
      emissions.directCO2eKgPerHr = fuelKgPerHr * naturalGasEmissionFactor;
    } else {
      emissions.category = EmissionCategory.HEATING;
      // The electricity is reported as heat duty, not as machine power
      emissions.suppliedOnSite = powerSource == PowerSource.ON_SITE;
      emissions.indirectCO2eKgPerHr = calculateGridCO2(emissions.heatDutyKW, false);
    }
  }

  /**
   * Checks if a unit moves heat between at least two different process streams.
   *
   * <p>
   * A heat exchanger made with only one stream holds the same stream on both sides, so the streams are compared.
   * </p>
   *
   * @param heater unit to check
   * @return true when heat is recovered inside the process
   */
  private static boolean isHeatRecovery(Heater heater) {
    if (!(heater instanceof HeatExchanger || heater instanceof MultiStreamHeatExchangerInterface)) {
      return false;
    }
    Set<StreamInterface> streams = Collections.newSetFromMap(new IdentityHashMap<>());
    streams.addAll(heater.getInletStreams());
    return streams.size() >= 2;
  }

  /**
   * Stores the power of a unit and the CO2 of that power.
   *
   * @param emissions result to fill in
   * @param powerKW power used by the unit in kW
   * @param turbineDriven true when a gas turbine in the process drives the unit
   */
  private void setElectricPower(EquipmentEmissions emissions, double powerKW, boolean turbineDriven) {
    emissions.powerConsumptionKW = powerKW;
    emissions.suppliedOnSite = turbineDriven || powerSource == PowerSource.ON_SITE;
    emissions.indirectCO2eKgPerHr = calculateGridCO2(powerKW, turbineDriven);
  }

  /**
   * Calculates the CO2 of power bought from the grid.
   *
   * @param powerKW power in kW
   * @param turbineDriven true when a gas turbine in the process supplies the power
   * @return CO2 in kg/hr, zero when the power is made on site or indirect emissions are left out
   */
  private double calculateGridCO2(double powerKW, boolean turbineDriven) {
    boolean fromGrid = powerSource == PowerSource.GRID && !turbineDriven;
    return includeIndirectEmissions && fromGrid ? powerKW * gridEmissionFactor : 0.0;
  }

  // Getters and setters

  public double getGridEmissionFactor() {
    return gridEmissionFactor;
  }

  /**
   * Sets the grid emission factor for indirect emissions calculation.
   *
   * @param factor kg CO2 per kWh of electricity
   */
  public void setGridEmissionFactor(double factor) {
    this.gridEmissionFactor = factor;
  }

  /**
   * Gets the emission factor of the natural gas burned in fired heaters.
   *
   * @return factor in kg CO2 per kg natural gas
   */
  public double getNaturalGasEmissionFactor() {
    return naturalGasEmissionFactor;
  }

  /**
   * Sets the emission factor of the natural gas burned in heaters, used with {@link HeaterEnergySource#FIRED}.
   *
   * <p>
   * The factor is per kg gas, not per Sm3. Pure methane gives 2.74 kg CO2 per kg, which is about 1.9 kg per Sm3.
   * Turbines and flares do not use it, because their CO2 follows from the carbon in the gas they burn.
   * </p>
   *
   * @param factor kg CO2 per kg natural gas
   */
  public void setNaturalGasEmissionFactor(double factor) {
    this.naturalGasEmissionFactor = factor;
  }

  /**
   * Gets where the electric power of the process comes from.
   *
   * @return power source, {@link PowerSource#GRID} by default
   */
  public PowerSource getPowerSource() {
    return powerSource;
  }

  /**
   * Sets where the electric power of the process comes from.
   *
   * @param powerSource {@link PowerSource#GRID} to use the grid emission factor, or {@link PowerSource#ON_SITE} when
   * gas turbines in the process supply the power, so that the CO2 is counted from their fuel only
   * @throws IllegalArgumentException if the source is null
   */
  public void setPowerSource(PowerSource powerSource) {
    if (powerSource == null) {
      throw new IllegalArgumentException("Power source must be GRID or ON_SITE");
    }
    this.powerSource = powerSource;
  }

  /**
   * Gets the energy used by heaters that have no fuel model of their own.
   *
   * @return heater energy source, {@link HeaterEnergySource#ELECTRIC} by default
   */
  public HeaterEnergySource getHeaterEnergySource() {
    return heaterEnergySource;
  }

  /**
   * Sets the energy used by heaters that have no fuel model of their own. A {@link FiredHeater} always uses its own
   * fuel data.
   *
   * @param heaterEnergySource electric heating or burning of natural gas
   * @throws IllegalArgumentException if the source is null
   */
  public void setHeaterEnergySource(HeaterEnergySource heaterEnergySource) {
    if (heaterEnergySource == null) {
      throw new IllegalArgumentException("Heater energy source must be ELECTRIC or FIRED");
    }
    this.heaterEnergySource = heaterEnergySource;
  }

  /**
   * Gets the efficiency used for heaters with {@link HeaterEnergySource#FIRED}.
   *
   * @return heat to the process divided by fuel energy (LHV)
   */
  public double getFiredHeaterEfficiency() {
    return firedHeaterEfficiency;
  }

  /**
   * Sets the efficiency used for heaters with {@link HeaterEnergySource#FIRED}.
   *
   * @param efficiency heat to the process divided by fuel energy (LHV), above 0 and up to 1
   * @throws IllegalArgumentException if the efficiency is outside this range
   */
  public void setFiredHeaterEfficiency(double efficiency) {
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Fired heater efficiency must be above 0 and up to 1, but was " + efficiency);
    }
    this.firedHeaterEfficiency = efficiency;
  }

  public boolean isIncludeIndirectEmissions() {
    return includeIndirectEmissions;
  }

  public void setIncludeIndirectEmissions(boolean include) {
    this.includeIndirectEmissions = include;
  }

  public List<EmissionsSnapshot> getHistory() {
    return history;
  }

  /**
   * Categories of emissions sources.
   */
  public enum EmissionCategory {
    FLARING, COMBUSTION, COMPRESSION, EXPANSION, PUMPING, HEATING, COOLING, VENTING, OTHER, HEAT_RECOVERY
  }

  /**
   * Where the electric power of the process comes from.
   */
  public enum PowerSource {
    /** Power is bought, and gives CO2 with the grid emission factor. */
    GRID,
    /** Gas turbines in the process make the power, and their fuel holds the CO2. */
    ON_SITE
  }

  /**
   * Energy used by heaters that have no fuel model of their own.
   */
  public enum HeaterEnergySource {
    /** Heat from electricity. */
    ELECTRIC,
    /** Heat from burning natural gas. */
    FIRED
  }

  /**
   * Emissions from a single piece of equipment.
   */
  public static class EquipmentEmissions implements Serializable {
    private static final long serialVersionUID = 1000L;

    public String equipmentName;
    public String equipmentType;
    public EmissionCategory category = EmissionCategory.OTHER;
    public double directCO2eKgPerHr = 0.0;
    public double indirectCO2eKgPerHr = 0.0;
    public double powerConsumptionKW = 0.0;
    public double heatDutyKW = 0.0;
    /** True when the power is made on site, so that no grid emissions are counted for it. */
    public boolean suppliedOnSite = false;
    /** False when the unit may use energy or emit CO2, but its emissions could not be calculated. */
    public boolean evaluated = true;

    public double getTotalCO2e() {
      return directCO2eKgPerHr + indirectCO2eKgPerHr;
    }
  }

  /**
   * Complete emissions report for a process system.
   */
  public static class EmissionsReport implements Serializable {
    private static final long serialVersionUID = 1000L;

    public Instant timestamp;
    public String processName;
    public double totalCO2eKgPerHr = 0.0;
    public double totalPowerKW = 0.0;
    public double totalHeatDutyKW = 0.0;
    /** Heat moved between process streams in kW. It is part of the total heat duty and gives no CO2. */
    public double totalRecoveredHeatKW = 0.0;
    /** Power source used in the calculation. */
    public PowerSource powerSource = PowerSource.GRID;
    public Map<String, EquipmentEmissions> equipmentEmissions = new HashMap<>();
    /** Units with unknown emissions, as "name (type)". They count as zero in the totals. */
    public List<String> notEvaluated = new ArrayList<>();
    /** Messages about power that may be counted twice or is missing in the total. */
    public List<String> notes = new ArrayList<>();

    /**
     * Gets total CO2e in specified units.
     *
     * @param unit "kg/hr", "ton/hr", "ton/day" or "ton/yr", also with "tonne"
     * @return emissions in specified unit
     * @throws IllegalArgumentException if the unit is unknown
     */
    public double getTotalCO2e(String unit) {
      return convertCO2Rate(totalCO2eKgPerHr, unit);
    }

    /**
     * Converts a CO2 rate from kg/hr. A year is 365 days of continuous operation, and a ton is 1000 kg.
     *
     * @param kgPerHr rate in kg/hr
     * @param unit output unit
     * @return rate in the output unit
     * @throws IllegalArgumentException if the unit is unknown
     */
    private static double convertCO2Rate(double kgPerHr, String unit) {
      switch (String.valueOf(unit).toLowerCase(Locale.ROOT)) {
      case "kg/hr":
        return kgPerHr;
      case "ton/hr":
      case "tonne/hr":
        return kgPerHr / 1000.0;
      case "ton/day":
      case "tonne/day":
        return kgPerHr * 24.0 / 1000.0;
      case "ton/yr":
      case "tonne/yr":
        return kgPerHr * 24.0 * 365.0 / 1000.0;
      default:
        throw new IllegalArgumentException(
            "Unknown emission unit '" + unit + "'. Use kg/hr, ton/hr, ton/day or ton/yr.");
      }
    }

    /**
     * Gets total power consumption in specified units.
     *
     * @param unit "kW", "MW", "hp"
     * @return power in specified unit
     */
    public double getTotalPower(String unit) {
      switch (unit.toLowerCase()) {
      case "kw":
        return totalPowerKW;
      case "mw":
        return totalPowerKW / 1000.0;
      case "hp":
        return totalPowerKW * 1.341;
      default:
        return totalPowerKW;
      }
    }

    /**
     * Gets CO2e from flaring only.
     *
     * @param unit output unit, the same as in {@link #getTotalCO2e(String)}
     * @return flaring emissions
     * @throws IllegalArgumentException if the unit is unknown
     */
    public double getFlaringCO2e(String unit) {
      double flaringKgPerHr = equipmentEmissions.values().stream().filter(e -> e.category == EmissionCategory.FLARING)
          .mapToDouble(e -> e.directCO2eKgPerHr).sum();
      return convertCO2Rate(flaringKgPerHr, unit);
    }

    /**
     * Gets emissions breakdown by category.
     *
     * @return map of category to total emissions (kg/hr)
     */
    public Map<EmissionCategory, Double> getEmissionsByCategory() {
      Map<EmissionCategory, Double> byCategory = new HashMap<>();
      for (EquipmentEmissions eq : equipmentEmissions.values()) {
        byCategory.merge(eq.category, eq.getTotalCO2e(), Double::sum);
      }
      return byCategory;
    }

    /**
     * Exports the report to CSV format.
     *
     * @param filePath output file path
     * @throws java.io.IOException if file cannot be written
     */
    public void exportToCSV(String filePath) throws java.io.IOException {
      StringBuilder sb = new StringBuilder();
      sb.append("Equipment,Type,Category,DirectCO2e_kg_hr,IndirectCO2e_kg_hr,TotalCO2e_kg_hr,Power_kW,HeatDuty_kW\n");

      for (EquipmentEmissions eq : equipmentEmissions.values()) {
        sb.append(String.format(Locale.US, "%s,%s,%s,%.4f,%.4f,%.4f,%.4f,%.4f\n", eq.equipmentName, eq.equipmentType,
            eq.category, eq.directCO2eKgPerHr, eq.indirectCO2eKgPerHr, eq.getTotalCO2e(), eq.powerConsumptionKW,
            eq.heatDutyKW));
      }

      sb.append(String.format(Locale.US, "\nTOTAL,,,%s,%s,%.4f,%.4f,%.4f\n", "", "", totalCO2eKgPerHr, totalPowerKW,
          totalHeatDutyKW));
      for (String unit : notEvaluated) {
        sb.append("# Not evaluated and counted as zero: ").append(unit).append("\n");
      }
      for (String note : notes) {
        sb.append("# ").append(note).append("\n");
      }

      try (java.io.FileWriter writer = new java.io.FileWriter(filePath)) {
        writer.write(sb.toString());
      }
    }

    /**
     * Exports the report to JSON format.
     *
     * @param filePath output file path
     * @throws java.io.IOException if file cannot be written
     */
    public void exportToJSON(String filePath) throws java.io.IOException {
      com.google.gson.Gson gson = new com.google.gson.GsonBuilder().setPrettyPrinting()
          .serializeSpecialFloatingPointValues().create();
      try (java.io.FileWriter writer = new java.io.FileWriter(filePath)) {
        gson.toJson(this, writer);
      }
    }

    /**
     * Converts the report to a JSON string.
     *
     * @return JSON representation
     */
    public String toJson() {
      com.google.gson.Gson gson = new com.google.gson.GsonBuilder().setPrettyPrinting()
          .serializeSpecialFloatingPointValues().create();
      return gson.toJson(this);
    }

    /**
     * Returns a summary string of the emissions report.
     *
     * @return formatted summary
     */
    public String getSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("=== Emissions Report: ").append(processName).append(" ===\n");
      sb.append("Timestamp: ").append(timestamp).append("\n\n");
      sb.append(String.format(Locale.US, "Total CO2e: %.2f kg/hr (%.2f tonne/yr)\n", totalCO2eKgPerHr,
          getTotalCO2e("ton/yr")));
      sb.append(String.format(Locale.US, "Total Power: %.2f kW (%.2f MW)\n", totalPowerKW, getTotalPower("MW")));
      sb.append(String.format(Locale.US, "Total Heat Duty: %.2f kW\n", totalHeatDutyKW));
      sb.append("\nBreakdown by Category:\n");
      for (Map.Entry<EmissionCategory, Double> entry : getEmissionsByCategory().entrySet()) {
        sb.append(String.format(Locale.US, "  %s: %.2f kg/hr\n", entry.getKey(), entry.getValue()));
      }
      sb.append("Power source: ").append(powerSource).append("\n");
      if (!notEvaluated.isEmpty()) {
        sb.append("Not evaluated, counted as zero: ").append(String.join(", ", notEvaluated)).append("\n");
      }
      for (String note : notes) {
        sb.append("Note: ").append(note).append("\n");
      }
      return sb.toString();
    }
  }

  /**
   * Time-series snapshot of emissions.
   */
  public static class EmissionsSnapshot implements Serializable {
    private static final long serialVersionUID = 1000L;

    public Instant timestamp;
    public double totalCO2eKgPerHr;
    public double totalPowerKW;
  }
}
