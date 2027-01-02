package neqsim.process.util.report;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.electrolyzer.Electrolyzer;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartInterface;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.expander.TurboExpanderCompressor;
import neqsim.process.equipment.energy.UtilityEnergyBus;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.UtilityStreamSpecification;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pump.JetPump;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseGasScrubber;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.separator.TwoPhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ModuleInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.overpressure.SafetyValveReliefSizing;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.DenseCo2DensityCheck;
import neqsim.thermo.util.IdealGasHeatCapacityCheck;
import neqsim.thermo.util.SaltBalanceCheck;
import neqsim.thermo.util.SolidFormationCheck;
import neqsim.thermo.util.SolventDegradationCheck;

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
 * <li>Equipment outside its duty, and compressors outside their map</li>
 * <li>Separators whose products carry another amount of energy than the feed</li>
 * <li>Streams with zero flow</li>
 * <li>Components without ideal gas heat capacity, which give too low duties</li>
 * <li>Dense CO2 where the equation of state has a poor density</li>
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

  /** Code for liquid in the inlet of a compressor. */
  public static final String COMPRESSOR_LIQUID_INLET = "COMPRESSOR_LIQUID_INLET";
  /** Code for a compressor that lowers the pressure. */
  public static final String COMPRESSOR_PRESSURE_DROP = "COMPRESSOR_PRESSURE_DROP";
  /** Code for an expander that raises the pressure. */
  public static final String EXPANDER_PRESSURE_RISE = "EXPANDER_PRESSURE_RISE";
  /** Code for a high discharge temperature. */
  public static final String COMPRESSOR_DISCHARGE_TEMPERATURE = "COMPRESSOR_DISCHARGE_TEMPERATURE";
  /** Code for a compressor outside its map. */
  public static final String COMPRESSOR_OUTSIDE_MAP = "COMPRESSOR_OUTSIDE_MAP";
  /** Code for a compressor with a map and a fixed speed that does not deliver the outlet pressure that was set. */
  public static final String COMPRESSOR_PRESSURE_NOT_MET = "COMPRESSOR_PRESSURE_NOT_MET";
  /** Code for a small distance to surge. */
  public static final String COMPRESSOR_NEAR_SURGE = "COMPRESSOR_NEAR_SURGE";
  /** Code for a cooler that heats. */
  public static final String COOLER_HEATS = "COOLER_HEATS";
  /** Code for a cooler outlet below the assumed utility temperature without a specified cold supply. */
  public static final String COOLER_NEEDS_COLD_UTILITY = "COOLER_NEEDS_COLD_UTILITY";
  /** Code for pure-fluid condensation close to criticality or cooling above critical pressure. */
  public static final String COOLER_CRITICAL_REGION = "COOLER_CRITICAL_REGION";
  /** Screening reference only. No utility or equipment limit is assigned. */
  private static final double DEFAULT_COOLING_SUPPLY_K = 293.15;
  private static final double CRITICAL_MARGIN_K = 5.0;
  /** Code for a basic IEC gas valve using the inherited terminal pressure ratio. */
  public static final String VALVE_XT_DEFAULT = "VALVE_XT_DEFAULT";
  /** Code for a heater that cools. */
  public static final String HEATER_COOLS = "HEATER_COOLS";
  /** Code for gas in the inlet of a pump. */
  public static final String PUMP_GAS_INLET = "PUMP_GAS_INLET";
  /** Code for too little suction head on a pump where the user asked for the check with {@code checkNPSH}. */
  public static final String PUMP_CAVITATION = "PUMP_CAVITATION";
  /** Code for a negative or unknown suction margin on a pump without {@code checkNPSH}. */
  public static final String PUMP_NPSH_MARGIN = "PUMP_NPSH_MARGIN";
  /** Code for a jet pump using the suction-only screening mode with unaccounted motive fluid. */
  public static final String JET_PUMP_MOTIVE_NOT_CONNECTED = "JET_PUMP_MOTIVE_NOT_CONNECTED";
  /** Code for a component without ideal gas heat capacity. */
  public static final String MISSING_HEAT_CAPACITY = "MISSING_HEAT_CAPACITY";
  /** Code for dense CO2 with a density that differs from GERG-2008. */
  public static final String DENSE_CO2_DENSITY = "DENSE_CO2_DENSITY";
  /** Code for a stream where ice or dry ice would form, but the calculation has no solid. */
  public static final String SOLID_EXPECTED = "SOLID_EXPECTED";
  /** Code for a flash result whose phases do not hold all salt, or not the feed of a fluid with salt. */
  public static final String SALT_NOT_IN_PHASES = "SALT_NOT_IN_PHASES";
  /** An amine or TEG is warmer than the highest normal reboiler temperature. */
  public static final String SOLVENT_DEGRADATION = "SOLVENT_DEGRADATION";
  /** An amine solvent cannot hold the acid gas that the absorber is told to remove. */
  public static final String AMINE_LOADING = "AMINE_LOADING";
  /** Code for a safety valve that is open, has no protected flow path or cannot be sized. */
  public static final String SAFETY_VALVE = "SAFETY_VALVE";
  /** Code for an electrolyzer below the thermoneutral voltage, which needs heat that is not calculated. */
  public static final String ELECTROLYZER_NEEDS_HEAT = "ELECTROLYZER_NEEDS_HEAT";
  /** Code for a separator that does not close its energy balance. */
  public static final String SEPARATOR_ENERGY_BALANCE = "SEPARATOR_ENERGY_BALANCE";
  /** Separators that split the feed at its own temperature. Other types have their own energy model. */
  private static final Set<Class<?>> EQUILIBRIUM_SEPARATORS = Set.of(Separator.class, TwoPhaseSeparator.class,
      GasScrubber.class, ThreePhaseSeparator.class, ThreePhaseGasScrubber.class);
  /** Energy imbalance of a separator that gives a warning, as a temperature change of the feed in K. */
  private static final double SEPARATOR_ENERGY_WARNING_K = 1.0;
  /** Energy imbalance of a separator that gives an error, as a temperature change of the feed in K. */
  private static final double SEPARATOR_ENERGY_ERROR_K = 10.0;
  /** Issue code: a feed stream has no flow although other units carry flow. */
  public static final String EMPTY_FEED = "EMPTY_FEED";
  /** Code for an outlet stream with an absolute pressure of zero or less. */
  public static final String NON_POSITIVE_PRESSURE = "NON_POSITIVE_PRESSURE";
  /** Mass fraction of the wrong phase that gives a warning. */
  private static final double SECOND_PHASE_WARNING = 0.001;
  /** Accepted difference between requested and delivered compressor pressure, as a fraction of the requested value. */
  private static final double PRESSURE_REQUEST_TOLERANCE = 0.005;
  /** Mass fraction of liquid at a compressor inlet that gives an error. */
  private static final double LIQUID_ERROR = 0.05;
  /** Temperature difference that is only rounding between units with the same solvent, in K. */
  private static final double SAME_TEMPERATURE_K = 0.01;
  /** Discharge temperature that gives a warning in Celsius. */
  private static final double HIGH_DISCHARGE_TEMPERATURE_C = 180.0;
  /** Distance to surge that gives a note. */
  private static final double SMALL_SURGE_MARGIN = 0.10;

  private final ProcessSystem processSystem;
  private double massBalanceTolerance = 0.01; // 1% relative
  private double minPressure = 0.5; // bara
  private double maxPressure = 1500.0; // bara
  private double minTemperature = 100.0; // K (-173 C)
  private double maxTemperature = 1200.0; // K (927 C)

  private Double coolingSupplyReferenceK;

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
    /** Machine-readable code, empty when the check has none. */
    public final String code;

    /**
     * Creates a validation issue.
     *
     * @param severity issue severity
     * @param location equipment or stream name
     * @param message description
     * @param value triggering value
     */
    public ValidationIssue(Severity severity, String location, String message, double value) {
      this(severity, location, message, value, "");
    }

    /**
     * Creates a validation issue with a code.
     *
     * @param severity issue severity
     * @param location equipment or stream name
     * @param message description
     * @param value triggering value
     * @param code machine-readable code
     */
    public ValidationIssue(Severity severity, String location, String message, double value, String code) {
      this.code = code;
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
   * Sets the screening temperature used only for coolers without a specified utility supply.
   *
   * @param temperatureK assumed cooling medium inlet in kelvin, default 293.15 K
   */
  public void setCoolingSupplyReferenceK(double temperatureK) {
    if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) {
      throw new IllegalArgumentException("Cooling supply reference must be finite and positive in kelvin");
    }
    coolingSupplyReferenceK = temperatureK;
    validated = false;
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
    double referenceK = coolingSupplyReferenceK == null ? DEFAULT_COOLING_SUPPLY_K : coolingSupplyReferenceK;
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      issues.addAll(equipmentDutyIssues(unit, referenceK));
    }
    issues.addAll(pumpSuctionIssues(processSystem));
    issues.addAll(compressorMapIssues(processSystem));
    issues.addAll(heatCapacityIssues(processSystem));
    issues.addAll(denseCo2DensityIssues(processSystem));
    issues.addAll(solidFormationIssues(processSystem));
    issues.addAll(saltBalanceIssues(processSystem));
    issues.addAll(solventDegradationIssues(processSystem));
    issues.addAll(amineLoadingIssues(processSystem));
    issues.addAll(electrolyzerVoltageIssues(processSystem));
    issues.addAll(safetyValveIssues(processSystem));
    int issuesBeforeMassBalance = issues.size();
    checkMassBalance();
    if (issues.size() > issuesBeforeMassBalance) {
      issues.addAll(emptyFeedIssues(processSystem));
    }
    validated = true;
  }

  /**
   * Finds outlet streams with an absolute pressure of zero, below zero or that is not a number.
   *
   * <p>
   * No fluid can have such a pressure, but an equation of state can still return a phase split and a temperature for
   * it, and the mass balance closes. The check reads the solved streams, so it covers every type of unit. The issues
   * follow the order of the units in the flowsheet, so the unit that caused the pressure normally comes before the
   * units that received it.
   * </p>
   *
   * @param process flowsheet after its last run
   * @return one error for each outlet stream with an impossible pressure
   */
  public static List<ValidationIssue> nonPositivePressureIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      List<StreamInterface> outlets = unit instanceof StreamInterface
          ? Collections.singletonList((StreamInterface) unit)
          : unit.getOutletStreams();
      if (outlets == null) {
        continue;
      }
      for (StreamInterface outlet : outlets) {
        if (outlet == null || outlet.getThermoSystem() == null) {
          continue;
        }
        double pressure = outlet.getPressure("bara");
        // The negated comparison also catches NaN.
        if (!(pressure > 0.0)) {
          found.add(new ValidationIssue(
              Severity.ERROR, unit.getName(), "Stream '" + outlet.getName() + "' from '" + unit.getName()
                  + "' has an absolute pressure of " + pressure + " bara, which is not possible",
              pressure, NON_POSITIVE_PRESSURE));
        }
      }
    }
    return found;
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
   * Finds equipment that is used outside its duty: compressors with liquid or with a pressure drop, expanders with a
   * pressure rise, coolers that heat, heaters that cool, and pumps with gas. Pure-fluid condensation can require a
   * saturation calculation on a copy.
   *
   * @param process solved process
   * @return one issue for each finding, with a code
   */
  public static List<ValidationIssue> equipmentDutyIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      found.addAll(equipmentDutyIssues(unit));
    }
    return found;
  }

  /**
   * Checks the duty of one unit.
   *
   * @param unit solved unit
   * @return issues with codes, empty when the unit has no such check
   */
  public static List<ValidationIssue> equipmentDutyIssues(ProcessEquipmentInterface unit) {
    return equipmentDutyIssues(unit, DEFAULT_COOLING_SUPPLY_K);
  }

  /**
   * Finds pumps with too little or unknown suction head.
   *
   * <p>
   * A pump with {@code checkNPSH} is always checked. Other pumps are screened when liquid flows through them. More gas
   * than a trace is left to {@link #PUMP_GAS_INLET}, because the suction head of a mixture has no meaning. Downhole
   * pumps ({@code ESPPump}, {@code JetPump} and {@code SuckerRodPump}) have their own intake models and are not
   * screened. The check needs one bubble point flash on a copy of each inlet.
   * </p>
   *
   * @param process solved process
   * @return one warning for each such pump, with the available and required suction head
   */
  public static List<ValidationIssue> pumpSuctionIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof Pump) || !unit.isActive() || unit.isLockedInactive()
          || ((Pump) unit).getInletStream() == null) {
        continue;
      }
      Pump pump = (Pump) unit;
      boolean requested = pump.isCheckNPSH();
      String problem = null;
      if (requested) {
        problem = pump.getCavitationMessage();
      } else if (pump.getClass() == Pump.class && hasFluid(pump.getInletStream())
          && phaseMassFraction(pump.getInletStream(), true) <= SECOND_PHASE_WARNING) {
        problem = pump.getSuctionMarginMessage();
      }
      if (problem != null) {
        found.add(new ValidationIssue(Severity.WARNING, unit.getName(), problem, Double.NaN,
            requested ? PUMP_CAVITATION : PUMP_NPSH_MARGIN));
      }
    }
    return found;
  }

  /**
   * Checks one solved unit with an assumed cooling supply for unspecified utilities.
   *
   * @param unit solved unit
   * @param referenceK assumed supply temperature in K
   * @return duty findings
   */
  private static List<ValidationIssue> equipmentDutyIssues(ProcessEquipmentInterface unit, double referenceK) {
    List<ValidationIssue> found = new ArrayList<>();
    if (!unit.isActive() || unit.isLockedInactive()) {
      return found;
    }
    if (unit instanceof Compressor && !(unit instanceof Expander)) {
      checkCompressorDuty((Compressor) unit, found);
    } else if (unit instanceof Expander) {
      checkExpanderDuty((Expander) unit, found);
    } else if (unit instanceof Pump) {
      StreamInterface inlet = ((Pump) unit).getInletStream();
      double gas = hasFluid(inlet) ? phaseMassFraction(inlet, true) : 0.0;
      if (gas > SECOND_PHASE_WARNING) {
        found.add(new ValidationIssue(Severity.WARNING, unit.getName(),
            String.format(Locale.ROOT, "Pump %s gets %.2f mass%% gas at the inlet", unit.getName(), 100.0 * gas), gas,
            PUMP_GAS_INLET));
      }
      if (unit instanceof JetPump) {
        JetPump jetPump = (JetPump) unit;
        if (jetPump.getPowerFluidStream() == null) {
          double estimate = jetPump.getEstimatedPowerFluidMassFlow();
          found.add(new ValidationIssue(Severity.WARNING, unit.getName(), String.format(Locale.ROOT,
              "Jet pump %s uses suction-only pressure screening; estimated motive flow %.3f kg/s is not included in the outlet. Connect a power-fluid stream for material and energy accounting.",
              unit.getName(), estimate), estimate, JET_PUMP_MOTIVE_NOT_CONNECTED));
        }
      }
    } else if (unit instanceof ThrottlingValve) {
      Map<String, Object> basis = ((ThrottlingValve) unit).getMechanicalDesign().getCurrentIecGasSizingBasis();
      if (basis.containsKey("xTWarning")) {
        found.add(new ValidationIssue(Severity.WARNING, unit.getName(), unit.getName() + ": " + basis.get("xTWarning"),
            ((Number) basis.get("xT")).doubleValue(), VALVE_XT_DEFAULT));
      }
    } else if (EQUILIBRIUM_SEPARATORS.contains(unit.getClass())) {
      checkSeparatorEnergy((Separator) unit, found);
    } else if (unit instanceof Cooler || unit.getClass() == Heater.class) {
      double duty = ((Heater) unit).getDuty() / 1000.0;
      double change = hasFluid(((Heater) unit).getInletStream())
          ? ((Heater) unit).getOutletStream().getTemperature() - ((Heater) unit).getInletStream().getTemperature()
          : 0.0;
      boolean cooler = unit instanceof Cooler;
      if (cooler && duty > 1.0 && change > 0.1 || !cooler && duty < -1.0 && change < -0.1) {
        found.add(new ValidationIssue(Severity.WARNING, unit.getName(),
            String.format(Locale.ROOT, "%s %s changes the temperature by %+.1f C with a duty of %+.0f kW",
                cooler ? "Cooler" : "Heater", unit.getName(), change, duty),
            duty, cooler ? COOLER_HEATS : HEATER_COOLS));
      } else if (unit.getClass() == Cooler.class && duty < 0.0 && change <= 0.0) {
        checkCoolingService((Cooler) unit, referenceK, found);
      }
    }
    return found;
  }

  /**
   * Compares the energy of the products of a separator with its feed and heat input.
   *
   * <p>
   * A separator only sorts phases, so the energy must be the same. When it is not, a product was changed to another
   * state after the flash, for example a liquid that was sent out as gas. The imbalance is given as the temperature
   * change that it would cause in the feed, because enthalpy itself has an arbitrary zero. A vessel with a pressure
   * drop keeps the feed temperature in this model, and a vessel in a dynamic run stores energy, so these are not
   * checked.
   * </p>
   *
   * <p>
   * A wet feed that was flashed without a multiphase check has its water in the wrong phase. The separator can then be
   * right and the feed wrong, so this gives a warning and not an error.
   * </p>
   *
   * @param separator solved separator
   * @param found list to extend
   */
  private static void checkSeparatorEnergy(Separator separator, List<ValidationIssue> found) {
    boolean heated = separator.isSetHeatInput() && separator.getHeatInput() != 0.0;
    if (!separator.getCalculateSteadyState() || Math.abs(separator.getPressureDrop()) > 1.0e-6 && !heated) {
      return;
    }
    double imbalance = heated ? -separator.getHeatInput() : 0.0;
    double heatCapacity = 0.0;
    boolean waterNotSearched = false;
    for (StreamInterface inlet : separator.getInletStreams()) {
      if (hasFluid(inlet)) {
        SystemInterface fluid = energyState(inlet);
        imbalance -= fluid.getEnthalpy();
        heatCapacity += Math.abs(fluid.getCp());
        waterNotSearched |= fluid.hasComponent("water") && !fluid.doMultiPhaseCheck();
      }
    }
    if (heatCapacity <= 0.0) {
      return;
    }
    for (StreamInterface outlet : separator.getOutletStreams()) {
      if (hasFluid(outlet)) {
        imbalance += energyState(outlet).getEnthalpy();
      }
    }
    double temperatureError = Math.abs(imbalance) / heatCapacity;
    if (temperatureError <= SEPARATOR_ENERGY_WARNING_K) {
      return;
    }
    // Written so that a NaN balance is an error too.
    boolean small = temperatureError <= SEPARATOR_ENERGY_ERROR_K;
    found.add(new ValidationIssue(small || waterNotSearched ? Severity.WARNING : Severity.ERROR, separator.getName(),
        String.format(Locale.ROOT,
            "Separator %s does not close its energy balance: the products have %.4g kW %s energy than the feed. That is "
                + "%.3g C in the feed temperature",
            separator.getName(), Math.abs(imbalance) / 1000.0, imbalance > 0.0 ? "more" : "less", temperatureError),
        imbalance / 1000.0, SEPARATOR_ENERGY_BALANCE));
  }

  /**
   * Copies the fluid of a stream and calculates its enthalpy and heat capacity. The solved stream is not changed.
   *
   * @param stream solved stream with flow
   * @return initialized copy
   */
  private static SystemInterface energyState(StreamInterface stream) {
    SystemInterface fluid = stream.getFluid().clone();
    fluid.init(2);
    return fluid;
  }

  /**
   * Screens a standard single-stream cooler. Dedicated air and water coolers own their utility models.
   *
   * @param cooler solved cooler rejecting heat
   * @param referenceK assumed supply temperature in K
   * @param found list to extend with warnings only
   */
  private static void checkCoolingService(Cooler cooler, double referenceK, List<ValidationIssue> found) {
    StreamInterface inlet = cooler.getInletStream();
    StreamInterface outlet = cooler.getOutletStream();
    if (!hasFluid(inlet) || !hasFluid(outlet)) {
      return;
    }
    double temperature = outlet.getTemperature();
    UtilityStreamSpecification utility = cooler.getUtilitySpecification();
    boolean knownSupply = utility != null && Double.isFinite(utility.getSupplyTemperature())
        && utility.getSupplyTemperature() > 0.0;
    if (cooler.getEnergyPort("heatDuty") != null
        && cooler.getEnergyPort("heatDuty").getEnergyStream() instanceof UtilityEnergyBus) {
      UtilityEnergyBus bus = (UtilityEnergyBus) cooler.getEnergyPort("heatDuty").getEnergyStream();
      knownSupply |= Double.isFinite(bus.getSupplyTemperature()) && bus.getSupplyTemperature() > 0.0;
    }
    boolean dynamicSupply = cooler.isDynamicTemperatureControlEnabled() && !cooler.getCalculateSteadyState();
    if (!knownSupply && !dynamicSupply && temperature < referenceK) {
      found.add(new ValidationIssue(Severity.WARNING, cooler.getName(),
          String.format(Locale.ROOT,
              "Cooler %s outlet %.2f C is below the assumed %.2f C cooling supply. No supply temperature was given. "
                  + "Confirm a colder sink with approach margin or consider cascade refrigeration.",
              cooler.getName(), temperature - 273.15, referenceK - 273.15),
          temperature - 273.15, COOLER_NEEDS_COLD_UTILITY));
    }

    SystemInterface fluid = outlet.getFluid();
    if (fluid.getNumberOfComponents() != 1
        || !(phaseMassFraction(inlet, true) - phaseMassFraction(outlet, true) > SECOND_PHASE_WARNING)) {
      return;
    }
    ComponentInterface component = fluid.getPhase(0).getComponent(0);
    double pressure = outlet.getPressure("bara");
    double criticalPressure = component.getPC();
    double criticalTemperature = component.getTC();
    if (!(criticalTemperature > 0.0 && criticalPressure > 0.0 && pressure > 0.0)) {
      return;
    }
    if (pressure >= criticalPressure) {
      found.add(new ValidationIssue(Severity.WARNING, cooler.getName(),
          String.format(Locale.ROOT,
              "Cooler %s outlet %.2f bara is at or above the critical pressure of %s (%.2f bara). "
                  + "There is no saturation boundary here. Check gas cooling or choose another refrigerant.",
              cooler.getName(), pressure, component.getComponentName(), criticalPressure),
          pressure, COOLER_CRITICAL_REGION));
      return;
    }
    // Subcooling can hide near-critical condensation. Evaluate saturation at outlet pressure without
    // flashing either process stream. Do not infer a mixture critical point from the first component.
    double saturation;
    try {
      SystemInterface copy = fluid.clone();
      new ThermodynamicOperations(copy).bubblePointTemperatureFlash();
      saturation = copy.getTemperature();
    } catch (Exception ex) {
      logger.debug("Could not screen saturation for cooler {}", cooler.getName(), ex);
      return;
    }
    if (Double.isFinite(saturation) && criticalTemperature - saturation <= CRITICAL_MARGIN_K) {
      found.add(new ValidationIssue(Severity.WARNING, cooler.getName(),
          String.format(Locale.ROOT,
              "Cooler %s has a %s saturation temperature of %.2f C at %.2f bara, close to the critical temperature "
                  + "of %.2f C. Consider a cascade or another refrigerant.",
              cooler.getName(), component.getComponentName(), saturation - 273.15, pressure,
              criticalTemperature - 273.15),
          criticalTemperature - saturation, COOLER_CRITICAL_REGION));
    }
  }

  /**
   * Checks that an expander lowers the pressure. The solver follows the entropy path in both directions, so an expander
   * with its outlet above its inlet uses power like a compressor, and less than an ideal compressor needs.
   *
   * @param expander solved expander
   * @param found list to extend
   */
  private static void checkExpanderDuty(Expander expander, List<ValidationIssue> found) {
    // The outlet stream of a turboexpander with compressor is the compressor discharge, so use the expander side.
    boolean combined = expander instanceof TurboExpanderCompressor;
    StreamInterface inlet = combined ? ((TurboExpanderCompressor) expander).getExpanderFeedStream()
        : expander.getInletStream();
    StreamInterface outlet = combined ? ((TurboExpanderCompressor) expander).getExpanderOutletStream()
        : expander.getOutletStream();
    if (!hasFluid(inlet) || !hasFluid(outlet)) {
      return;
    }
    double upstream = inlet.getPressure("bara");
    double downstream = outlet.getPressure("bara");
    if (downstream - upstream > 1.0e-6) {
      found.add(new ValidationIssue(
          Severity.ERROR, expander.getName(), String.format(Locale.ROOT,
              "Expander %s raises the pressure from %.3f to %.3f bara", expander.getName(), upstream, downstream),
          upstream - downstream, EXPANDER_PRESSURE_RISE));
    }
  }

  /**
   * Checks inlet phase, pressure rise, requested pressure and discharge temperature of a compressor.
   *
   * @param compressor solved compressor
   * @param found list to extend
   */
  private static void checkCompressorDuty(Compressor compressor, List<ValidationIssue> found) {
    StreamInterface inlet = compressor.getInletStream();
    StreamInterface outlet = compressor.getOutletStream();
    if (!hasFluid(inlet) || !hasFluid(outlet)) {
      return;
    }
    String name = compressor.getName();
    double liquid = phaseMassFraction(inlet, false);
    if (!compressor.isWetGas() && liquid > SECOND_PHASE_WARNING) {
      found.add(new ValidationIssue(liquid > LIQUID_ERROR ? Severity.ERROR : Severity.WARNING, name,
          String.format(Locale.ROOT, "Compressor %s gets %.2f mass%% liquid at the inlet", name, 100.0 * liquid),
          liquid, COMPRESSOR_LIQUID_INLET));
    }
    double rise = outlet.getPressure("bara") - inlet.getPressure("bara");
    if (rise < -1.0e-6) {
      found.add(new ValidationIssue(Severity.ERROR, name,
          String.format(Locale.ROOT, "Compressor %s lowers the pressure from %.3f to %.3f bara", name,
              inlet.getPressure("bara"), outlet.getPressure("bara")),
          rise, COMPRESSOR_PRESSURE_DROP));
    }
    checkRequestedPressure(compressor, found);
    double temperature = outlet.getTemperature("C");
    if (temperature > HIGH_DISCHARGE_TEMPERATURE_C) {
      found.add(new ValidationIssue(Severity.WARNING, name,
          String.format(Locale.ROOT, "Compressor %s has a discharge temperature of %.1f C, above %.0f C", name,
              temperature, HIGH_DISCHARGE_TEMPERATURE_C),
          temperature, COMPRESSOR_DISCHARGE_TEMPERATURE));
    }
  }

  /**
   * Finds a requested outlet pressure that the compressor did not deliver.
   *
   * <p>
   * Flow and speed fix the head of a compressor with a map, so an outlet pressure that is also set has no effect. The
   * tolerance accepts a speed that was rounded after a speed solve.
   * </p>
   *
   * @param compressor solved compressor
   * @param found list to extend
   */
  private static void checkRequestedPressure(Compressor compressor, List<ValidationIssue> found) {
    if (!compressor.isOutletPressureSetByMap()) {
      return;
    }
    double requested = compressor.getRequestedOutletPressure("bara");
    double delivered = compressor.getOutletStream().getPressure("bara");
    double miss = delivered - requested;
    // The comparison is false for NaN, which means that no pressure was requested.
    if (Math.abs(miss) > PRESSURE_REQUEST_TOLERANCE * Math.abs(requested)) {
      found.add(new ValidationIssue(Severity.WARNING, compressor.getName(),
          String.format(Locale.ROOT,
              "Compressor %s delivers %.3f bara, not the requested %.3f bara. At the fixed speed of %.0f rpm the map "
                  + "sets the pressure",
              compressor.getName(), delivered, requested, compressor.getSpeed()),
          miss, COMPRESSOR_PRESSURE_NOT_MET));
    }
  }

  /**
   * Finds compressors that run outside their map: in surge, past the choke line, or at a speed outside the speed lines.
   * A distance to surge below 10 % is given with severity INFO.
   *
   * @param process solved process
   * @return one issue for each finding, with a code and the distance to the limit as a fraction
   */
  public static List<ValidationIssue> compressorMapIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Compressor && unit.isActive() && !unit.isLockedInactive()
          && ((Compressor) unit).getCompressorChart().isUseCompressorChart()
          && hasFluid(((Compressor) unit).getInletStream())) {
        checkCompressorMap((Compressor) unit, found);
      }
    }
    return found;
  }

  /**
   * Compares the operating point with the map.
   *
   * @param compressor solved compressor with a map
   * @param found list to extend
   */
  private static void checkCompressorMap(Compressor compressor, List<ValidationIssue> found) {
    String point = String.format(Locale.ROOT, "Compressor %s at %.0f m3/h and %.0f rpm", compressor.getName(),
        compressor.getInletStream().getFlowRate("m3/hr"), compressor.getSpeed());
    double toSurge = distance(compressor::getDistanceToSurge);
    double toChoke = distance(compressor::getDistanceToStoneWall);
    if (toSurge < 0.0) {
      found.add(new ValidationIssue(
          Severity.WARNING, compressor.getName(), String.format(Locale.ROOT,
              "%s is %.0f %% below its surge flow. The map does not cover this point", point, -100.0 * toSurge),
          toSurge, COMPRESSOR_OUTSIDE_MAP));
    } else if (toSurge < SMALL_SURGE_MARGIN) {
      found.add(new ValidationIssue(Severity.INFO, compressor.getName(),
          String.format(Locale.ROOT, "%s is only %.1f %% above its surge flow", point, 100.0 * toSurge), toSurge,
          COMPRESSOR_NEAR_SURGE));
    }
    if (toChoke < 0.0) {
      found.add(new ValidationIssue(Severity.WARNING, compressor.getName(),
          point + " is past the choke line of its map", toChoke, COMPRESSOR_OUTSIDE_MAP));
    }
    checkCompressorSpeed(compressor, point, found);
  }

  /**
   * Compares the speed with the speed lines of the map. Head and efficiency at another speed come from the fan laws and
   * not from the data, also when the map has only one line. {@link Compressor#isSpeedExtrapolated()} decides, so that
   * this finding and the flag of the compressor always agree. Its tolerance also covers the rounding of a solved speed.
   *
   * @param compressor solved compressor with a map
   * @param point description of the operating point for the message
   * @param found list to extend
   */
  private static void checkCompressorSpeed(Compressor compressor, String point, List<ValidationIssue> found) {
    CompressorChartInterface map = compressor.getCompressorChart();
    double[] speedLines = map.getSpeeds();
    if (speedLines == null || speedLines.length == 0 || !compressor.isSpeedExtrapolated()) {
      return;
    }
    double lowest = map.getMinSpeedCurve();
    double highest = map.getMaxSpeedCurve();
    String message = lowest < highest
        ? String.format(Locale.ROOT, "%s is outside the speeds of its map, %.0f to %.0f rpm", point, lowest, highest)
        : String.format(Locale.ROOT, "%s runs at %.3f times the only speed of its map, %.0f rpm", point,
            compressor.getSpeed() / highest, highest);
    found.add(new ValidationIssue(Severity.WARNING, compressor.getName(), message, compressor.getSpeed(),
        COMPRESSOR_OUTSIDE_MAP));
  }

  /**
   * Reads a distance to a limit.
   *
   * @param source method to read
   * @return distance as a fraction, infinite when the map has no such limit
   */
  private static double distance(DoubleSupplier source) {
    try {
      double value = source.getAsDouble();
      return Double.isNaN(value) ? Double.POSITIVE_INFINITY : value;
    } catch (RuntimeException ex) {
      logger.debug("compressor map has no such limit", ex);
      return Double.POSITIVE_INFINITY;
    }
  }

  /**
   * Checks that a stream has a solved fluid with flow.
   *
   * @param stream stream to check
   * @return true when it can be used
   */
  private static boolean hasFluid(StreamInterface stream) {
    return stream != null && stream.getFluid() != null && stream.getFlowRate("kg/hr") > 1.0e-6;
  }

  /**
   * Calculates the mass fraction of gas or liquid.
   *
   * @param stream solved stream
   * @param gas true for gas and false for liquid
   * @return mass fraction
   */
  private static double phaseMassFraction(StreamInterface stream, boolean gas) {
    SystemInterface fluid = stream.getFluid();
    double total = 0.0;
    double gasMass = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double mass = fluid.getPhase(i).getNumberOfMolesInPhase() * fluid.getPhase(i).getMolarMass();
      total += mass;
      if (StateOfMatter.isGas(fluid.getPhase(i).getType())) {
        gasMass += mass;
      }
    }
    if (!(total > 0.0)) {
      return 0.0;
    }
    return gas ? gasMass / total : 1.0 - gasMass / total;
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
   * Finds components without ideal gas heat capacity in the streams of a process. All duties with them are too low.
   *
   * @param process solved process
   * @return one warning for each component, at the first stream that contains it
   */
  public static List<ValidationIssue> heatCapacityIssues(ProcessSystem process) {
    Map<String, ValidationIssue> found = new LinkedHashMap<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      SystemInterface fluid = unit instanceof StreamInterface ? ((StreamInterface) unit).getThermoSystem() : null;
      if (fluid == null) {
        continue;
      }
      for (String component : IdealGasHeatCapacityCheck.findMissing(fluid)) {
        found.computeIfAbsent(component, name -> new ValidationIssue(Severity.WARNING, unit.getName(),
            IdealGasHeatCapacityCheck.describe(Collections.singletonList(name)), 0.0, MISSING_HEAT_CAPACITY));
      }
    }
    return new ArrayList<>(found.values());
  }

  /**
   * Finds dense CO2 where the density of the equation of state differs from GERG-2008. The outlets of all units are
   * checked too, because a compressor train, a pipe or a well can make the CO2 dense after its feed.
   *
   * @param process solved process
   * @return one warning for the stream with the largest difference, with the difference in percent as value, or an
   * empty list
   */
  public static List<ValidationIssue> denseCo2DensityIssues(ProcessSystem process) {
    // Several units can hold the same stream object, so each fluid is compared once.
    Set<SystemInterface> checked = Collections.newSetFromMap(new IdentityHashMap<>());
    DenseCo2DensityCheck.Comparison worst = null;
    String location = "";
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      for (StreamInterface stream : streamsOf(unit)) {
        SystemInterface fluid = stream == null ? null : stream.getThermoSystem();
        if (fluid == null || !hasFlow(stream) || !checked.add(fluid)) {
          continue;
        }
        DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck.findSignificant(fluid).orElse(null);
        if (found != null && (worst == null || Math.abs(found.getDeviation()) > Math.abs(worst.getDeviation()))) {
          worst = found;
          location = unit.getName();
        }
      }
    }
    List<ValidationIssue> issues = new ArrayList<>();
    if (worst != null) {
      issues.add(new ValidationIssue(Severity.WARNING, location, location + ": " + worst.describe(),
          100.0 * worst.getDeviation(), DENSE_CO2_DENSITY));
    }
    return issues;
  }

  /**
   * Finds streams where ice or dry ice would form although the calculation has no solid. The outlets of all units are
   * checked too, because the pressure drop in a valve or an expander is the usual cause.
   *
   * @param process solved process
   * @return at most one warning for each of water and CO2, for the stream furthest past its freezing point. The value
   * is the fugacity in the stream divided by the fugacity of the solid, which is above 1.
   */
  public static List<ValidationIssue> solidFormationIssues(ProcessSystem process) {
    // Several units can hold the same stream object, so each fluid is checked once.
    Set<SystemInterface> checked = Collections.newSetFromMap(new IdentityHashMap<>());
    Map<String, SolidFormationCheck.Finding> worst = new LinkedHashMap<>();
    Map<String, String> location = new LinkedHashMap<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      for (StreamInterface stream : streamsOf(unit)) {
        SystemInterface fluid = stream == null ? null : stream.getThermoSystem();
        if (fluid == null || !hasFlow(stream) || !checked.add(fluid)) {
          continue;
        }
        for (SolidFormationCheck.Finding found : SolidFormationCheck.findExpected(fluid)) {
          SolidFormationCheck.Finding previous = worst.get(found.getComponent());
          if (previous == null || found.getSaturationRatio() > previous.getSaturationRatio()) {
            worst.put(found.getComponent(), found);
            location.put(found.getComponent(), unit.getName());
          }
        }
      }
    }
    List<ValidationIssue> issues = new ArrayList<>();
    for (SolidFormationCheck.Finding found : worst.values()) {
      String name = location.get(found.getComponent());
      issues.add(new ValidationIssue(Severity.WARNING, name, name + ": " + found.describe(), found.getSaturationRatio(),
          SOLID_EXPECTED));
    }
    return issues;
  }

  /**
   * Finds streams with salt where the phases do not hold the feed, for example because the water evaporated.
   *
   * @param process solved process
   * @return one warning for each unit with such a stream, or an empty list
   */
  public static List<ValidationIssue> saltBalanceIssues(ProcessSystem process) {
    // Several units can hold the same stream object. Only the first unit with it is named.
    Set<SystemInterface> checked = Collections.newSetFromMap(new IdentityHashMap<>());
    List<ValidationIssue> issues = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      SaltBalanceCheck.Imbalance found = null;
      for (StreamInterface stream : streamsOf(unit)) {
        SystemInterface fluid = stream == null ? null : stream.getThermoSystem();
        if (fluid != null && hasFlow(stream) && checked.add(fluid) && found == null) {
          found = SaltBalanceCheck.find(fluid).orElse(null);
        }
      }
      if (found != null) {
        issues.add(new ValidationIssue(Severity.WARNING, unit.getName(), unit.getName() + ": " + found.describe(),
            found.getMissingSaltMass(), SALT_NOT_IN_PHASES));
      }
    }
    return issues;
  }

  /**
   * Finds water electrolyzers that ran below the thermoneutral voltage.
   *
   * @param process solved process
   * @return a warning for each electrolyzer that needs heat from outside
   */
  public static List<ValidationIssue> electrolyzerVoltageIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Electrolyzer) {
        Electrolyzer stack = (Electrolyzer) unit;
        stack.getVoltageFinding().ifPresent(text -> found.add(new ValidationIssue(Severity.WARNING, unit.getName(),
            unit.getName() + ": " + text, stack.getCellVoltage(), ELECTROLYZER_NEEDS_HEAT)));
      }
    }
    return found;
  }

  /**
   * Finds amine absorbers where the solvent cannot hold the acid gas that the unit removes. The removal is an input in
   * the default mode of {@link SimpleAmineAbsorber}, so the outlet gas looks right also when it is impossible.
   * Absorbers inside modules are checked too.
   *
   * @param process solved process
   * @return one warning for each finding of an absorber, or an empty list
   */
  public static List<ValidationIssue> amineLoadingIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ModuleInterface && ((ModuleInterface) unit).getOperations() != null) {
        found.addAll(amineLoadingIssues(((ModuleInterface) unit).getOperations()));
      }
      if (unit instanceof SimpleAmineAbsorber) {
        SimpleAmineAbsorber absorber = (SimpleAmineAbsorber) unit;
        for (String warning : absorber.getLoadingWarnings()) {
          found.add(new ValidationIssue(Severity.WARNING, unit.getName(), unit.getName() + ": " + warning,
              absorber.getRichAmineLoading(), AMINE_LOADING));
        }
      }
    }
    return found;
  }

  /**
   * Checks safety valves that are closed below their set pressure, and the sizing of their relief cases.
   *
   * @param process solved process
   * @return one warning for each finding, or an empty list
   */
  public static List<ValidationIssue> safetyValveIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ModuleInterface && ((ModuleInterface) unit).getOperations() != null) {
        found.addAll(safetyValveIssues(((ModuleInterface) unit).getOperations()));
      }
      if (!(unit instanceof SafetyValve) || ((SafetyValve) unit).getInletStream() == null) {
        continue;
      }
      SafetyValve valve = (SafetyValve) unit;
      List<String> messages = new ArrayList<>();
      StreamInterface inlet = valve.getInletStream();
      if (valve.isClosedInSteadyState()) {
        if (hasFlow(inlet) && !hasOtherConsumer(process, valve)) {
          messages.add(String.format(Locale.ROOT,
              "the valve is closed and has no flow. Its inlet stream of %.1f kg/h is not connected to other equipment "
                  + "in this process, so it counts as a product",
              inlet.getFlowRate("kg/hr")));
        }
      } else if (valve.isClosedBelowSetPressure() && hasFlow(inlet)) {
        messages.add(String.format(Locale.ROOT,
            "the valve is open, because the inlet pressure %.2f bara is not below the set pressure %.2f bara",
            inlet.getPressure("bara"), valve.getPressureSpec()));
      }
      SafetyValveReliefSizing.calculate(valve).ifPresent(sizing -> messages.addAll(sizing.getWarnings()));
      for (String message : messages) {
        found.add(new ValidationIssue(Severity.WARNING, unit.getName(), unit.getName() + ": " + message,
            valve.getPressureSpec(), SAFETY_VALVE));
      }
    }
    return found;
  }

  /**
   * Tells if the inlet stream of a valve also goes to another unit.
   *
   * @param process process with the valve
   * @param valve valve to check
   * @return true when another unit has the same inlet stream
   */
  private static boolean hasOtherConsumer(ProcessSystem process, SafetyValve valve) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit != valve && !(unit instanceof SafetyValve)) {
        for (StreamInterface stream : unit.getInletStreams()) {
          if (stream == valve.getInletStream()) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /**
   * Finds amine and TEG above the highest normal reboiler temperature. All units are checked, also inside modules,
   * because a regenerator can be a {@link SimpleAmineRegenerator}, a distillation column or a heater with a separator.
   *
   * @param process solved process
   * @return one warning for each solvent, at the first unit with the highest temperature, or an empty list
   */
  public static List<ValidationIssue> solventDegradationIssues(ProcessSystem process) {
    // The hot solvent passes several units after the reboiler. Only the hottest place is worth a message.
    Map<String, ValidationIssue> hottest = new LinkedHashMap<>();
    collectSolventDegradation(process, hottest);
    return new ArrayList<>(hottest.values());
  }

  /**
   * Adds the findings of a process and of the modules in it.
   *
   * @param process solved process
   * @param hottest hottest finding for each solvent, with the temperature in degC as value
   */
  private static void collectSolventDegradation(ProcessSystem process, Map<String, ValidationIssue> hottest) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof ModuleInterface && ((ModuleInterface) unit).getOperations() != null) {
        collectSolventDegradation(((ModuleInterface) unit).getOperations(), hottest);
      }
      for (SolventDegradationCheck.Finding finding : solventFindings(unit)) {
        ValidationIssue previous = hottest.get(finding.getSolvent());
        if (previous == null || finding.getTemperatureC() > previous.value + SAME_TEMPERATURE_K) {
          hottest.put(finding.getSolvent(), new ValidationIssue(Severity.WARNING, unit.getName(),
              unit.getName() + ": " + finding.describe(), finding.getTemperatureC(), SOLVENT_DEGRADATION));
        }
      }
    }
  }

  /**
   * Finds solvent above its limit in one unit.
   *
   * @param unit unit in a solved process
   * @return findings of the unit, or an empty list
   */
  private static List<SolventDegradationCheck.Finding> solventFindings(ProcessEquipmentInterface unit) {
    List<SolventDegradationCheck.Finding> findings = new ArrayList<>();
    if (unit instanceof SimpleAmineRegenerator) {
      // The unit knows its amine type, also when the fluid holds little amine.
      SimpleAmineRegenerator regenerator = (SimpleAmineRegenerator) unit;
      StreamInterface feed = regenerator.getRichAmineInStream();
      if (feed != null && feed.getThermoSystem() != null && hasFlow(feed)) {
        regenerator.getDegradationFinding().ifPresent(findings::add);
      }
      return findings;
    }
    for (StreamInterface stream : streamsOf(unit)) {
      if (stream != null && stream.getThermoSystem() != null && hasFlow(stream)) {
        SolventDegradationCheck.find(stream.getThermoSystem()).ifPresent(findings::add);
      }
    }
    return findings;
  }

  /**
   * Gets the stream itself, or the outlet streams of a unit.
   *
   * @param unit unit in a solved process
   * @return streams with the calculated state
   */
  private static List<StreamInterface> streamsOf(ProcessEquipmentInterface unit) {
    return unit instanceof StreamInterface ? Collections.singletonList((StreamInterface) unit)
        : unit.getOutletStreams();
  }

  /**
   * Finds feed streams without flow in a process where other streams carry flow.
   *
   * <p>
   * A closed feed can be intended, so this is not an error by itself. It is the likely cause when a mass balance is
   * open or a recycle does not converge, because the rest of the process then circulates without its feed. A process
   * where nothing flows is shut in and gives no issue.
   * </p>
   *
   * @param process solved process
   * @return one warning for each feed stream without flow
   */
  public static List<ValidationIssue> emptyFeedIssues(ProcessSystem process) {
    List<ValidationIssue> found = new ArrayList<>();
    for (StreamInterface feed : process.getFeedStreams()) {
      if (feed.getThermoSystem() != null && !hasFlow(feed)) {
        found.add(new ValidationIssue(Severity.WARNING, feed.getName(),
            "Feed stream '" + feed.getName() + "' has no flow, although other units carry flow", 0.0, EMPTY_FEED));
      }
    }
    return !found.isEmpty() && anyUnitHasFlow(process) ? found : new ArrayList<>();
  }

  /**
   * Checks whether any stream of a process carries flow.
   *
   * @param process solved process
   * @return true when at least one inlet or outlet stream has flow
   */
  private static boolean anyUnitHasFlow(ProcessSystem process) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      List<StreamInterface> streams = new ArrayList<>(unit.getInletStreams());
      streams.addAll(unit.getOutletStreams());
      for (StreamInterface stream : streams) {
        if (stream != null && stream.getThermoSystem() != null && hasFlow(stream)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Checks whether a stream carries flow. Recycle guesses use rates near 1e-6 kg/hr as a stand-in for no flow.
   *
   * @param stream stream with a fluid
   * @return true when the mass flow is above the size of such a guess
   */
  private static boolean hasFlow(StreamInterface stream) {
    return stream.getThermoSystem().getFlowRate("kg/hr") > 1.0e-5;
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

      // Only check equipment that should conserve mass (including the two-feed jet pump).
      if (!(equip instanceof Mixer) && !(equip instanceof Separator) && !(equip instanceof Splitter)
          && !(equip instanceof Heater) && !(equip instanceof JetPump)) {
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
