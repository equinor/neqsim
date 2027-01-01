package neqsim.process.equipment.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.DenseCo2DensityCheck;
import neqsim.thermo.util.gerg.GERG2008Type;
import neqsim.thermo.util.gerg.ReferenceFluidMapping;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * High-level safety analysis module for CO2 injection wells. Combines steady-state wellbore flow simulation, phase
 * boundary analysis, impurity enrichment mapping, shutdown assessment, choke JT analysis, and depressurization timeline
 * into a single analysis tool.
 *
 * <p>
 * This analyzer integrates multiple NeqSim capabilities:
 * <ul>
 * <li>{@link PipeBeggsAndBrills} for steady-state wellbore pressure and temperature profiles</li>
 * <li>{@link CO2FlowCorrections} for CO2-specific flow corrections</li>
 * <li>TP flash calculations for phase boundary and impurity enrichment mapping</li>
 * <li>{@link neqsim.process.equipment.valve.ThrottlingValve} for choke JT analysis</li>
 * <li>{@link TransientWellbore} for shutdown cooling simulation</li>
 * </ul>
 *
 * <p>
 * Usage example:
 *
 * <pre>
 * CO2InjectionWellAnalyzer analyzer = new CO2InjectionWellAnalyzer("SmeaheiaWell");
 * analyzer.setFluid(co2Fluid);
 * analyzer.setWellGeometry(1300.0, 0.1571, 4.5e-5);
 * analyzer.setOperatingConditions(90.0, 25.0, 150000.0);
 * analyzer.setFormationTemperature(4.0, 43.0);
 * analyzer.runFullAnalysis();
 * Map&lt;String, Object&gt; results = analyzer.getResults();
 * boolean safe = analyzer.isSafeToOperate();
 * </pre>
 *
 * @author neqsim
 * @version 1.0
 */
public class CO2InjectionWellAnalyzer {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CO2InjectionWellAnalyzer.class);

  /** Default heat transfer coefficient in W/m2K for tubing, annulus, cement and rock together. */
  private static final double DEFAULT_HEAT_TRANSFER_COEFFICIENT = 20.0;

  /** Number of depth steps in the well with injection. */
  private static final int INJECTION_STEPS = 50;

  /** Number of depth steps in the shut-in well. */
  private static final int DEPTH_STEPS = 20;

  /** Highest pressure in bara in the search for the boiling limit. */
  private static final double HIGHEST_SEARCH_PRESSURE = 150.0;

  /** Lowest pressure in bara in the search for the boiling limit. */
  private static final double LOWEST_SEARCH_PRESSURE = 5.0;

  /** Well name/tag. */
  private final String name;

  /** The injection fluid (will be cloned for each analysis). */
  private SystemInterface fluid;

  /** Well depth in meters. */
  private double wellDepth = 1300.0;

  /** Tubing inner diameter in meters. */
  private double tubingID = 0.1571;

  /** Pipe roughness in meters. */
  private double roughness = 4.5e-5;

  /** Wellhead pressure in bara. */
  private double wellheadPressure = 90.0;

  /** Wellhead temperature in Celsius. */
  private double wellheadTemperatureC = 25.0;

  /** Design mass flow rate in kg/hr. */
  private double designFlowRate = 150000.0;

  /** Formation temperature at wellhead in Celsius. */
  private double formationTempTopC = 4.0;

  /** Formation temperature at bottom-hole in Celsius. */
  private double formationTempBottomC = 43.0;

  /** Overall heat transfer coefficient between the CO2 and the undisturbed rock in W/m2K. */
  private double overallHeatTransferCoefficient = DEFAULT_HEAT_TRANSFER_COEFFICIENT;

  /** Components to track for impurity enrichment. */
  private final List<String> trackedComponents = new ArrayList<>();

  /** Alarm thresholds for tracked components (mole fraction in gas phase). */
  private final Map<String, Double> alarmThresholds = new LinkedHashMap<>();

  /** Results from the full analysis. */
  private final Map<String, Object> results = new LinkedHashMap<>();

  /** Whether the analysis has been run. */
  private boolean analysisComplete = false;

  /**
   * Constructor for CO2InjectionWellAnalyzer.
   *
   * @param name the analyzer name/tag
   */
  public CO2InjectionWellAnalyzer(String name) {
    this.name = name;
  }

  /**
   * Sets the injection fluid.
   *
   * @param fluid the thermodynamic system representing the injection fluid
   */
  public void setFluid(SystemInterface fluid) {
    this.fluid = fluid;
    analysisComplete = false;
  }

  /**
   * Sets the well geometry parameters.
   *
   * @param depthMeters the well measured depth in meters
   * @param tubingIDMeters the tubing inner diameter in meters
   * @param roughnessMeters the pipe roughness in meters
   */
  public void setWellGeometry(double depthMeters, double tubingIDMeters, double roughnessMeters) {
    this.wellDepth = depthMeters;
    this.tubingID = tubingIDMeters;
    this.roughness = roughnessMeters;
    analysisComplete = false;
  }

  /**
   * Sets the operating conditions at the wellhead.
   *
   * @param pressureBara wellhead pressure in bara
   * @param temperatureC wellhead temperature in Celsius
   * @param flowRateKgPerHr design mass flow rate in kg/hr
   */
  public void setOperatingConditions(double pressureBara, double temperatureC, double flowRateKgPerHr) {
    this.wellheadPressure = pressureBara;
    this.wellheadTemperatureC = temperatureC;
    this.designFlowRate = flowRateKgPerHr;
    analysisComplete = false;
  }

  /**
   * Sets the formation (geothermal) temperature at the wellhead and bottom-hole.
   *
   * @param topTempC formation temperature at wellhead in Celsius
   * @param bottomTempC formation temperature at bottom-hole in Celsius
   */
  public void setFormationTemperature(double topTempC, double bottomTempC) {
    this.formationTempTopC = topTempC;
    this.formationTempBottomC = bottomTempC;
    analysisComplete = false;
  }

  /**
   * Sets the overall heat transfer coefficient between the CO2 and the undisturbed rock. It is for the resistance of
   * tubing, annulus, cement and rock together, with the inside of the tubing as area. A typical range is 15 to 30
   * W/m2K; it is highest in the first days of injection.
   *
   * @param coefficient heat transfer coefficient in W/m2K, default 20; zero gives no heat transfer
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  public void setOverallHeatTransferCoefficient(double coefficient) {
    if (!(coefficient >= 0.0) || Double.isInfinite(coefficient)) {
      throw new IllegalArgumentException("Heat transfer coefficient must be zero or higher, was " + coefficient);
    }
    this.overallHeatTransferCoefficient = coefficient;
    analysisComplete = false;
  }

  /**
   * Adds a component to track for impurity enrichment analysis.
   *
   * @param componentName the component name (e.g., "hydrogen")
   * @param alarmMolFrac the gas phase mole fraction alarm threshold (e.g., 0.04 for 4%)
   */
  public void addTrackedComponent(String componentName, double alarmMolFrac) {
    trackedComponents.add(componentName);
    alarmThresholds.put(componentName, alarmMolFrac);
    analysisComplete = false;
  }

  /**
   * Runs the full analysis: steady-state, phase boundary scan, enrichment map, and shutdown assessment.
   */
  public void runFullAnalysis() {
    analysisComplete = false;
    results.clear();
    results.put("name", name);

    // 1. Steady-state design case
    Map<String, Object> designCase = runDesignCase();
    results.put("design_case", designCase);

    // 2. Phase boundary scan
    Map<String, Object> phaseScan = runPhaseBoundaryScan();
    results.put("phase_boundary_scan", phaseScan);

    // 3. Impurity enrichment map
    Map<String, Object> enrichmentMap = runEnrichmentMap();
    results.put("enrichment_map", enrichmentMap);

    // 4. Shutdown assessment
    Map<String, Object> shutdownAssessment = runShutdownAssessment();
    results.put("shutdown_assessment", shutdownAssessment);

    // 5. Safe operating envelope summary
    Map<String, Object> safeEnvelope = determineSafeEnvelope();
    results.put("safe_operating_envelope", safeEnvelope);

    analysisComplete = true;
  }

  /**
   * Runs the design case with the given heat transfer coefficient, and the two limits without heat transfer and with
   * the tubing wall at rock temperature. The phase and impurity checks are for the whole well.
   *
   * @return map of design case results
   */
  private Map<String, Object> runDesignCase() {
    Map<String, Object> result = new LinkedHashMap<>();
    PipeBeggsAndBrills pipe = runWell(overallHeatTransferCoefficient);
    StreamInterface outlet = pipe.getOutletStream();
    result.put("BHP_bara", outlet.getPressure());
    result.put("BHT_C", outlet.getTemperature() - 273.15);
    result.put("n_phases", outlet.getThermoSystem().getNumberOfPhases());
    result.put("flow_regime", pipe.getFlowRegime().toString());

    result.put("overall_heat_transfer_coefficient_W_m2K", overallHeatTransferCoefficient);
    StreamInterface cold = runWell(0.0).getOutletStream();
    result.put("BHP_no_heat_transfer_bara", cold.getPressure());
    result.put("BHT_no_heat_transfer_C", cold.getTemperature() - 273.15);
    StreamInterface warm = runWell(Double.POSITIVE_INFINITY).getOutletStream();
    result.put("BHP_wall_at_formation_temperature_bara", warm.getPressure());
    result.put("BHT_wall_at_formation_temperature_C", warm.getTemperature() - 273.15);
    double[] pressures = pipe.getPressureProfile();
    double[] temperatures = pipe.getTemperatureProfile();
    WellCheck check = new WellCheck();
    DenseCo2DensityCheck.Comparison worstDensity = null;
    for (int i = 0; i < pressures.length; i++) {
      SystemInterface point = flash(temperatures[i] - 273.15, pressures[i]);
      check.add(i * wellDepth / (pressures.length - 1), point);
      worstDensity = findLargerDensityError(worstDensity, point);
    }
    reportDensityError(result, worstDensity);
    result.put("single_phase_along_well", check.isSinglePhase());
    result.put("gas_at_wellhead", check.gasAtTop);
    result.put("max_gas_mole_fraction", check.maxGasFraction);
    result.put("max_gas_depth_m", check.gasDepth);

    Map<String, Object> alarms = new LinkedHashMap<>();
    boolean anyAlarmExceeded = false;
    boolean alarmsEvaluable = check.flashed;
    for (Map.Entry<String, Double> entry : alarmThresholds.entrySet()) {
      Map<String, Object> alarm = new LinkedHashMap<>();
      String status = check.compare(entry.getKey(), entry.getValue());
      alarm.put("threshold_mol_frac", entry.getValue());
      alarm.put("gas_mol_frac", check.gasComposition.get(entry.getKey()));
      alarm.put("alarm_exceeded", "exceeded".equals(status));
      alarm.put("status", status);
      alarms.put(entry.getKey(), alarm);
      anyAlarmExceeded |= "exceeded".equals(status);
      alarmsEvaluable &= !"component_missing".equals(status) && !"unavailable".equals(status);
    }
    result.put("alarm_results", alarms);
    result.put("any_alarm_exceeded", anyAlarmExceeded);
    result.put("alarms_evaluable", alarmsEvaluable);
    return result;
  }

  /**
   * Compares the density at one point of the well with GERG-2008.
   *
   * @param worst largest difference so far, or null
   * @param point flashed fluid, or null when the flash failed
   * @return the larger of the two differences, or null when none is large enough to report
   */
  private static DenseCo2DensityCheck.Comparison findLargerDensityError(DenseCo2DensityCheck.Comparison worst,
      SystemInterface point) {
    if (point == null) {
      return worst;
    }
    point.initPhysicalProperties("density");
    DenseCo2DensityCheck.Comparison found = DenseCo2DensityCheck.findSignificant(point).orElse(null);
    return found == null || worst != null && Math.abs(worst.getDeviation()) >= Math.abs(found.getDeviation()) ? worst
        : found;
  }

  /**
   * Reports a poor density, and the bottom-hole pressure of the same well with GERG-2008. The well is calculated again,
   * because an error in density also changes the temperature and the density further down.
   *
   * @param result map of design case results
   * @param worst largest difference in density along the well, or null when the density is good
   */
  private void reportDensityError(Map<String, Object> result, DenseCo2DensityCheck.Comparison worst) {
    if (worst == null) {
      return;
    }
    result.put("density_note", worst.describe() + ". This is the largest difference along the well. Use "
        + "BHP_with_GERG2008_bara, or run the analysis with SystemGERG2008Eos");
    result.put("max_density_deviation_percent", 100.0 * worst.getDeviation());
    try {
      result.put("BHP_with_GERG2008_bara",
          runWell(createGergFluid(), overallHeatTransferCoefficient).getOutletStream().getPressure());
    } catch (RuntimeException e) {
      logger.warn("The well could not be calculated with GERG-2008", e);
      result.put("BHP_with_GERG2008_bara", null);
    }
  }

  /**
   * Creates a GERG-2008 fluid with the composition of the injection fluid.
   *
   * @return fluid without a flash
   * @throws IllegalArgumentException when GERG-2008 does not cover the composition
   */
  private SystemInterface createGergFluid() {
    SystemInterface gerg = new SystemGERG2008Eos(fluid.getTemperature(), fluid.getPressure());
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      gerg.addComponent(fluid.getComponent(i).getComponentName(), fluid.getComponent(i).getNumberOfmoles());
    }
    gerg.setMixingRule("classic");
    ReferenceFluidMapping.checkGergCoverage(gerg, GERG2008Type.STANDARD);
    return gerg;
  }

  /**
   * Calculates the well with injection.
   *
   * @param coefficient heat transfer coefficient in W/m2K; infinite gives the tubing wall the temperature of the rock
   * @return pipe that has been run
   */
  private PipeBeggsAndBrills runWell(double coefficient) {
    return runWell(fluid, coefficient);
  }

  /**
   * Calculates the well with injection of a given fluid.
   *
   * @param injected fluid to inject; it is cloned
   * @param coefficient heat transfer coefficient in W/m2K; infinite gives the tubing wall the temperature of the rock
   * @return pipe that has been run
   */
  private PipeBeggsAndBrills runWell(SystemInterface injected, double coefficient) {
    SystemInterface wellFluid = injected.clone();
    wellFluid.setTemperature(273.15 + wellheadTemperatureC);
    wellFluid.setPressure(wellheadPressure);
    Stream feed = new Stream("design-feed", wellFluid);
    feed.setFlowRate(designFlowRate, "kg/hr");
    feed.run();

    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("design-well", feed);
    pipe.setPipeWallRoughness(roughness);
    pipe.setLength(wellDepth);
    pipe.setElevation(-wellDepth); // downward injection
    pipe.setDiameter(tubingID);
    pipe.setNumberOfIncrements(INJECTION_STEPS);
    double geothermalGrad = (formationTempBottomC - formationTempTopC) / wellDepth;
    pipe.setFormationTemperatureGradient(formationTempTopC, -geothermalGrad, "C");
    if (Double.isInfinite(coefficient)) {
      pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ESTIMATED_INNER_H);
    } else if (coefficient > 0.0) {
      pipe.setHeatTransferCoefficient(coefficient);
    } else {
      pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ADIABATIC);
    }
    pipe.run();
    return pipe;
  }

  /**
   * Flashes the fluid at one point.
   *
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @return flashed fluid, or null when the flash fails
   */
  private SystemInterface flash(double temperatureC, double pressure) {
    SystemInterface point = fluid.clone();
    point.setTemperature(273.15 + temperatureC);
    point.setPressure(pressure);
    try {
      new ThermodynamicOperations(point).TPflash();
      return point;
    } catch (RuntimeException e) {
      logger.warn("Flash failed at {} C and {} bara", temperatureC, pressure, e);
      return null;
    }
  }

  /**
   * Finds the gas phase. A pure component has one phase in a flash on both sides of the boiling point, so a single
   * phase is gas when it is below the critical pressure and its molar volume is above the critical one, R Tc / (3 Pc).
   *
   * @param point flashed fluid
   * @return gas phase, or null for liquid and dense phase
   */
  private static PhaseInterface findGas(SystemInterface point) {
    if (point.getNumberOfPhases() > 1) {
      return point.hasPhaseType("gas") ? point.getPhase("gas") : null;
    }
    return point.getPressure() < estimateCriticalPoint(point)[1] && reducedVolume(point) > 1.0 ? point.getPhase(0)
        : null;
  }

  /**
   * Calculates the molar volume of the first phase, divided by the critical molar volume of a cubic equation of state.
   *
   * @param point flashed fluid
   * @return reduced volume, above one for a gas-like fluid
   */
  private static double reducedVolume(SystemInterface point) {
    double[] critical = estimateCriticalPoint(point);
    return 3.0 * point.getPhase(0).getZ() * point.getTemperature() / critical[0] * critical[1] / point.getPressure();
  }

  /**
   * Estimates the critical point of the first phase as the average of the components (Kay).
   *
   * @param point flashed fluid
   * @return temperature in K and pressure in bara
   */
  private static double[] estimateCriticalPoint(SystemInterface point) {
    PhaseInterface phase = point.getPhase(0);
    double[] critical = new double[2];
    for (int i = 0; i < point.getNumberOfComponents(); i++) {
      critical[0] += phase.getComponent(i).getx() * phase.getComponent(i).getTC();
      critical[1] += phase.getComponent(i).getx() * phase.getComponent(i).getPC();
    }
    return critical;
  }

  /**
   * Tells whether the fluid has boiled. Above the critical temperature a single phase has not.
   *
   * @param point flashed fluid
   * @return true when the fluid has gas and is below the critical temperature or has several phases
   */
  private static boolean hasBoiled(SystemInterface point) {
    return findGas(point) != null
        && (point.getNumberOfPhases() > 1 || point.getTemperature() < estimateCriticalPoint(point)[0]);
  }

  /** Collects the gas in the well, from the top and down. */
  static final class WellCheck {
    /**
     * Creates an empty well-check result.
     */
    WellCheck() {
    }

    /** False when a flash failed. */
    private boolean flashed = true;
    /** True when a point has multiple phases, including two liquids without gas. */
    private boolean twoPhase = false;
    /** True when a point has gas, also without liquid. */
    private boolean gas = false;
    /** True when the wellhead has gas. */
    private boolean gasAtTop = false;
    /** True when the well goes between gas and liquid without a point that has both. */
    private boolean phaseChange = false;
    /** Highest mole fraction of gas. */
    private double maxGasFraction = 0.0;
    /** Largest depth with gas in m. */
    private double gasDepth = 0.0;
    /** Highest content of each component in the gas. */
    private final Map<String, Double> gasComposition = new LinkedHashMap<>();
    /** Components in the fluid. */
    private final Set<String> components = new HashSet<>();
    /** State of the point above: gas, liquid or dense. */
    private String previous = "";

    /**
     * Adds a point.
     *
     * @param depth depth in m
     * @param point flashed fluid, or null when the flash failed
     */
    void add(double depth, SystemInterface point) {
      if (point == null) {
        flashed = false;
        return;
      }
      components.addAll(Arrays.asList(point.getComponentNames()));
      boolean severalPhases = point.getNumberOfPhases() > 1;
      twoPhase |= severalPhases;
      PhaseInterface gasPhase = findGas(point);
      String state = gasPhase != null ? "gas" : reducedVolume(point) < 1.0 ? "liquid" : "dense";
      phaseChange |= "gas".equals(state) && "liquid".equals(previous)
          || "liquid".equals(state) && "gas".equals(previous);
      previous = state;
      if (gasPhase == null) {
        return;
      }
      gas = true;
      gasAtTop |= depth == 0.0;
      gasDepth = depth;
      maxGasFraction = Math.max(maxGasFraction, severalPhases ? gasPhase.getBeta() : 1.0);
      for (int i = 0; i < gasPhase.getNumberOfComponents(); i++) {
        gasComposition.merge(gasPhase.getComponent(i).getComponentName(), gasPhase.getComponent(i).getx(), Math::max);
      }
    }

    /**
     * Checks the phase count and the transitions between sampled states.
     *
     * @return true when all samples succeeded with one phase and no phase transition
     */
    boolean isSinglePhase() {
      return flashed && !twoPhase && !phaseChange;
    }

    /**
     * Compares the highest content in the gas with a limit.
     *
     * @param component component name
     * @param limit highest accepted mole fraction, zero or lower for no limit
     * @return status of the limit
     */
    private String compare(String component, double limit) {
      if (!components.contains(component)) {
        return components.isEmpty() ? "unavailable" : "component_missing";
      }
      if (limit <= 0.0) {
        return "disabled";
      }
      if (!gas) {
        return "no_gas_phase";
      }
      double content = gasComposition.get(component);
      if (!Double.isFinite(content) || !Double.isFinite(limit)) {
        return "unavailable";
      }
      return content > limit ? "exceeded" : "within_limit";
    }
  }

  /**
   * Scans the P-T space to identify two-phase conditions.
   *
   * @return map with two-phase boundary information
   */
  private Map<String, Object> runPhaseBoundaryScan() {
    Map<String, Object> result = new LinkedHashMap<>();
    int twoPhaseCount = 0;
    double minTwoPhaseP = Double.MAX_VALUE;
    double maxTwoPhaseP = 0;
    double minTwoPhaseT = Double.MAX_VALUE;
    double maxTwoPhaseT = -Double.MAX_VALUE;

    for (double tempC = -30; tempC <= 30; tempC += 2) {
      for (double pBara = 10; pBara <= 100; pBara += 2) {
        SystemInterface testFluid = fluid.clone();
        testFluid.setTemperature(273.15 + tempC);
        testFluid.setPressure(pBara);
        ThermodynamicOperations ops = new ThermodynamicOperations(testFluid);
        try {
          ops.TPflash();
          if (testFluid.getNumberOfPhases() > 1) {
            twoPhaseCount++;
            minTwoPhaseP = Math.min(minTwoPhaseP, pBara);
            maxTwoPhaseP = Math.max(maxTwoPhaseP, pBara);
            minTwoPhaseT = Math.min(minTwoPhaseT, tempC);
            maxTwoPhaseT = Math.max(maxTwoPhaseT, tempC);
          }
        } catch (Exception e) {
          // skip failed flash
        }
      }
    }

    result.put("two_phase_points_found", twoPhaseCount);
    if (twoPhaseCount == 0) {
      result.put("note", "No point in the scan has two phases. A pure or nearly pure fluid boils at one pressure, so "
          + "this does not show that the well has no gas. See min_safe_WHP_cold_bara");
    }
    if (twoPhaseCount > 0) {
      result.put("P_range_bara_min", minTwoPhaseP);
      result.put("P_range_bara_max", maxTwoPhaseP);
      result.put("T_range_C_min", minTwoPhaseT);
      result.put("T_range_C_max", maxTwoPhaseT);
    }
    return result;
  }

  /**
   * Maps impurity enrichment across the two-phase region for all tracked components.
   *
   * @return map of enrichment data
   */
  private Map<String, Object> runEnrichmentMap() {
    Map<String, Object> result = new LinkedHashMap<>();

    double[] tempsScan = {0, 4, 8, 12, 25};
    for (double tempC : tempsScan) {
      Map<String, Object> tempResult = new LinkedHashMap<>();
      double maxH2 = 0;
      double maxEnrich = 0;
      double twoPhaseMinP = Double.MAX_VALUE;
      double twoPhaseMaxP = 0;

      for (double pBara = 10; pBara <= 100; pBara += 1) {
        SystemInterface testFluid = fluid.clone();
        testFluid.setTemperature(273.15 + tempC);
        testFluid.setPressure(pBara);
        ThermodynamicOperations ops = new ThermodynamicOperations(testFluid);
        try {
          ops.TPflash();
          if (testFluid.getNumberOfPhases() > 1 && testFluid.hasPhaseType("gas")) {
            twoPhaseMinP = Math.min(twoPhaseMinP, pBara);
            twoPhaseMaxP = Math.max(twoPhaseMaxP, pBara);

            for (String comp : trackedComponents) {
              try {
                double yi = testFluid.getPhase("gas").getComponent(comp).getx();
                double zi = testFluid.getComponent(comp).getz();
                if (yi > maxH2) {
                  maxH2 = yi;
                }
                double enrichment = zi > 0 ? yi / zi : 0;
                if (enrichment > maxEnrich) {
                  maxEnrich = enrichment;
                }
              } catch (Exception e) {
                // component not found
              }
            }
          }
        } catch (Exception e) {
          // skip failed flash
        }
      }

      if (twoPhaseMinP < Double.MAX_VALUE) {
        tempResult.put("two_phase_bara", twoPhaseMinP + "-" + twoPhaseMaxP);
        tempResult.put("max_impurity_mol_frac", maxH2);
        tempResult.put("max_enrichment_factor", maxEnrich);
      } else {
        tempResult.put("two_phase_bara", "none");
        tempResult.put("max_impurity_mol_frac", 0.0);
        tempResult.put("max_enrichment_factor", 0.0);
      }
      result.put(String.valueOf((int) tempC) + "C", tempResult);
    }
    return result;
  }

  /**
   * Checks a shut-in well at rock temperature for a set of wellhead pressures. The pressure down the well follows from
   * the density of the fluid.
   *
   * @return map of shutdown assessment results
   */
  private Map<String, Object> runShutdownAssessment() {
    Map<String, Object> result = new LinkedHashMap<>();
    double[] testWHPs = {90, 80, 70, 60, 55, 50, 45};
    for (double whp : testWHPs) {
      WellCheck check = new WellCheck();
      double pressure = whp;
      SystemInterface point = flash(formationTempTopC, pressure);
      check.add(0.0, point);
      double step = wellDepth / DEPTH_STEPS;
      for (int i = 1; i <= DEPTH_STEPS && point != null; i++) {
        double temperature = formationTempTopC + (formationTempBottomC - formationTempTopC) * i / DEPTH_STEPS;
        double weightAbove = weight(point, step);
        point = flash(temperature, pressure + weightAbove);
        if (point != null) {
          pressure += 0.5 * (weightAbove + weight(point, step));
          point = flash(temperature, pressure);
        }
        check.add(i * step, point);
      }

      double maxImpurity = 0.0;
      for (String component : trackedComponents) {
        maxImpurity = Math.max(maxImpurity, check.gasComposition.getOrDefault(component, 0.0));
      }
      String reason = findShutInProblem(check);
      Map<String, Object> whpResult = new LinkedHashMap<>();
      whpResult.put("has_two_phase", check.twoPhase || check.phaseChange);
      whpResult.put("has_gas", check.gas);
      whpResult.put("max_impurity_mol_frac", maxImpurity);
      whpResult.put("two_phase_max_depth_m", check.gasDepth);
      whpResult.put("bottom_pressure_bara", check.flashed ? pressure : null);
      whpResult.put("safe", reason.isEmpty());
      whpResult.put("reason", !reason.isEmpty() ? reason
          : check.gas ? "The well has gas, and each registered component is within its limit" : "The well has no gas");
      result.put("WHP_" + (int) whp + "_bara", whpResult);
    }
    return result;
  }

  /**
   * Calculates the pressure from the weight of a fluid column.
   *
   * @param point flashed fluid
   * @param height height in m
   * @return pressure in bar
   */
  private static double weight(SystemInterface point, double height) {
    point.initPhysicalProperties("density");
    return point.getDensity("kg/m3") * ThermodynamicConstantsInterface.gravity * height / 1.0e5;
  }

  /**
   * Finds the reason why a shut-in well is not safe.
   *
   * @param check gas in the well
   * @return reason, empty when the well is safe
   */
  private String findShutInProblem(WellCheck check) {
    if (!check.flashed) {
      return "Not evaluated, a flash failed";
    }
    if (!check.gas) {
      return "";
    }
    boolean hasLimit = false;
    for (Map.Entry<String, Double> entry : alarmThresholds.entrySet()) {
      String status = check.compare(entry.getKey(), entry.getValue());
      if ("exceeded".equals(status)) {
        return "The gas has " + entry.getKey() + " above the limit";
      }
      if ("component_missing".equals(status) || "unavailable".equals(status)) {
        return "Not evaluated, " + entry.getKey() + " is not in the fluid";
      }
      hasLimit |= "within_limit".equals(status);
    }
    return hasLimit ? "" : "The well has gas, and no limit for the gas is registered";
  }

  /**
   * Finds the lowest wellhead pressure without gas at the temperature of the rock at the top.
   *
   * @return map with safe envelope parameters
   */
  private Map<String, Object> determineSafeEnvelope() {
    Map<String, Object> result = new LinkedHashMap<>();
    double limit = findBoilingPressure(formationTempTopC);
    result.put("min_safe_WHP_cold_bara", Double.isFinite(limit) ? limit : null);
    if (Double.isInfinite(limit)) {
      result.put("min_safe_WHP_reason",
          "The fluid has gas at all pressures up to " + HIGHEST_SEARCH_PRESSURE + " bara");
    } else if (Double.isNaN(limit)) {
      result.put("min_safe_WHP_reason",
          "The fluid does not boil down to " + LOWEST_SEARCH_PRESSURE + " bara, or a flash failed on the way");
    }
    result.put("seabed_temp_C", formationTempTopC);
    result.put("co2_dominated", CO2FlowCorrections.isCO2DominatedFluid(fluid));

    // The first gas has the highest content of light components.
    boolean anyAlarmExceeded = false;
    Map<String, Object> alarmResults = new LinkedHashMap<>();
    SystemInterface firstGas = Double.isFinite(limit) ? flash(formationTempTopC, limit - 0.1) : null;
    WellCheck check = new WellCheck();
    check.add(0.0, firstGas);
    for (Map.Entry<String, Double> entry : alarmThresholds.entrySet()) {
      Double content = check.gasComposition.get(entry.getKey());
      if (content != null) {
        boolean exceeded = "exceeded".equals(check.compare(entry.getKey(), entry.getValue()));
        alarmResults.put(entry.getKey() + "_max_gas_frac", content);
        alarmResults.put(entry.getKey() + "_alarm_exceeded", exceeded);
        anyAlarmExceeded |= exceeded;
      }
    }
    result.put("alarm_results", alarmResults);
    result.put("any_alarm_exceeded", anyAlarmExceeded);
    return result;
  }

  /**
   * Finds the pressure where the first gas comes when the pressure falls.
   *
   * @param temperatureC temperature in Celsius
   * @return pressure in bara, infinite when gas is present at all pressures, NaN on no boiling or flash failure
   */
  private double findBoilingPressure(double temperatureC) {
    double high = HIGHEST_SEARCH_PRESSURE;
    double low = high;
    SystemInterface point = flash(temperatureC, low);
    while (point != null && !hasBoiled(point)) {
      high = low;
      low -= 1.0;
      point = low < LOWEST_SEARCH_PRESSURE ? null : flash(temperatureC, low);
    }
    if (point == null) {
      return Double.NaN;
    }
    if (low == high) {
      return Double.POSITIVE_INFINITY;
    }
    while (high - low > 0.005) {
      double middle = 0.5 * (low + high);
      point = flash(temperatureC, middle);
      if (point == null) {
        return Double.NaN;
      }
      if (hasBoiled(point)) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return high;
  }

  /**
   * Whether the whole well, wellhead included, has one phase in the design case, and all registered gas-phase impurity
   * alarms are evaluable and within their thresholds. A missing component or unavailable reading fails the screening
   * verdict closed. This does not qualify a shut-in well, casing, cement, or other well integrity.
   *
   * @return true if the well has one phase in the design case with no registered alarm exceeded
   */
  @SuppressWarnings("unchecked")
  public boolean isSafeToOperate() {
    if (!analysisComplete) {
      return false;
    }
    Map<String, Object> designCase = (Map<String, Object>) results.get("design_case");
    if (designCase == null) {
      return false;
    }
    return Boolean.TRUE.equals(designCase.get("single_phase_along_well"))
        && Boolean.TRUE.equals(designCase.get("alarms_evaluable"))
        && !Boolean.TRUE.equals(designCase.get("any_alarm_exceeded"));
  }

  /**
   * Gets all analysis results.
   *
   * @return a map of result category to result data
   */
  public Map<String, Object> getResults() {
    return results;
  }

  /**
   * Gets the analyzer name.
   *
   * @return the analyzer name
   */
  public String getName() {
    return name;
  }

  /**
   * Whether the analysis has been completed.
   *
   * @return true if runFullAnalysis() has been called
   */
  public boolean isAnalysisComplete() {
    return analysisComplete;
  }
}
