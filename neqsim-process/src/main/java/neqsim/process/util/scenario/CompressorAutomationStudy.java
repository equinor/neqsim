package neqsim.process.util.scenario;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.controllerdevice.AntiSurgeController;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChart;
import neqsim.process.equipment.compressor.CompressorState;
import neqsim.process.equipment.compressor.SafeSplineSurgeCurve;
import neqsim.process.equipment.compressor.ShutdownProfile;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.valve.ValveTravelModel;
import neqsim.process.logic.LogicState;
import neqsim.process.logic.ProcessLogic;
import neqsim.process.logic.action.ParallelActionGroup;
import neqsim.process.logic.action.TripCompressorAction;
import neqsim.process.logic.action.TripValveAction;
import neqsim.process.logic.esd.ESDLogic;
import neqsim.process.measurementdevice.CompressorSurgeMarginMeasurement;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.MeasurementDeviceBaseClass;
import neqsim.process.measurementdevice.SensorFaultType;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.PushButton;
import neqsim.process.measurementdevice.TemperatureTransmitter;
import neqsim.process.measurementdevice.TransientMeasurementDevice;
import neqsim.process.measurementdevice.VolumeFlowTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.scenario.DynamicSafetyScenario;
import neqsim.process.safety.scenario.DynamicSafetyScenarioRunner;
import neqsim.process.safety.scenario.DynamicSafetyScenarioResult;
import neqsim.process.safety.scenario.DynamicSafetyScenarioEvidenceProvider;
import neqsim.process.safety.scenario.DynamicScenarioCriterion;
import neqsim.process.safety.sif.ClosedLoopSafetyFunction;
import neqsim.process.safety.sif.SafetyFunctionChannel;
import neqsim.process.logic.voting.VotingPattern;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Reusable synthetic compressor automation train with actual equipment, sampled instruments and native trip actions.
 *
 * <p>
 * The two finite separators own process inventory. The compressor is a quasi-steady synthetic map element. The cooler
 * uses native effectiveness, cooling-utility actuation and thermal lag; that lag is not a separate metal or coolant
 * energy inventory. Valve demands use native choked gas-Cv hydraulics. The explicitly ordered fixed-step runner solves
 * compressor flow against current discharge inventory pressure before either vessel consumes its boundary. It is not a
 * distributed surge, acoustic, rotor-inertia or certified protection model.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class CompressorAutomationStudy {
  /** Upper speed of the synthetic map and pressure-capacity controller. */
  static final double MAXIMUM_SPEED_RPM = 11000.0;
  /** Modeled response of one channel or logic-solver stage. */
  private static final double TRIP_STAGE_DELAY_SECONDS = 0.05;
  /** Nominal combined channel and logic-solver response allowance. */
  static final double TRIP_SIGNAL_DELAY_SECONDS = 2.0 * TRIP_STAGE_DELAY_SECONDS;

  /** Prevents instantiation of the factory. */
  private CompressorAutomationStudy() {
  }

  /**
   * Builds and initializes a composable native process from explicit synthetic design data.
   *
   * @param design design assumptions, copied before use
   * @return initialized train exposing the actual native objects
   */
  public static Train create(Design design) {
    return new Train(design);
  }

  /**
   * Native scenario profiles with explicit physical or signal-fault initiating mechanisms.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum Profile {
    NORMAL, LOAD_REJECTION, SLOW_RECYCLE, STUCK_RECYCLE, FT_BIASED_HIGH, FT_FROZEN, COOLING_LOSS, MANUAL_ESD,
    DRIVER_TRIP_FAILED, ISOLATION_FAILED, ASV_TRIP_FAILED, LEVEL_SIGNAL_HIGH, DISCHARGE_LEVEL_SIGNAL_HIGH,
    PRESSURE_SIGNAL_HIGH, BLOCKED_OUTLET, CONTROL_AIR_LOSS
  }

  /**
   * Returns the stable synthetic acceptance-requirement identity for a public profile.
   *
   * @param profile public compressor scenario profile
   * @return stable requirement identifier
   */
  public static String requirementId(Profile profile) {
    if (profile == null) {
      throw new IllegalArgumentException("A compressor profile is required");
    }
    return "REQ-COMPRESSOR-" + profile.name();
  }

  /**
   * Immutable fixed-step acceptance case definition; fault overrides are separate from healthy design settings.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class CaseDefinition implements Serializable {
    private static final long serialVersionUID = 1L;
    private final Profile profile;
    private final double timeStepSeconds;
    private final double durationSeconds;
    private final double eventSeconds;
    private final List<String> evidenceReferences = new ArrayList<String>();

    /**
     * Creates a 20-second case with its initiating event at two seconds.
     *
     * @param profile exact profile enum name
     * @param timeStepSeconds physical timestep in seconds
     */
    public CaseDefinition(String profile, double timeStepSeconds) {
      this(Profile.valueOf(profile), timeStepSeconds, 20.0, 2.0);
    }

    /**
     * Creates an explicit physical timing contract.
     *
     * @param profile physical or signal-fault profile
     * @param timeStepSeconds physical timestep in seconds
     * @param durationSeconds total simulation duration in seconds
     * @param eventSeconds initiating event time in seconds
     * @throws IllegalArgumentException when timing is invalid
     */
    public CaseDefinition(Profile profile, double timeStepSeconds, double durationSeconds, double eventSeconds) {
      if (profile == null || !Double.isFinite(timeStepSeconds) || timeStepSeconds <= 0.0
          || !Double.isFinite(durationSeconds) || !Double.isFinite(eventSeconds) || eventSeconds < 0.0
          || durationSeconds <= eventSeconds + 5.0) {
        throw new IllegalArgumentException(
            "A profile, positive dt and at least five seconds after the event are required");
      }
      this.profile = profile;
      this.timeStepSeconds = timeStepSeconds;
      this.durationSeconds = durationSeconds;
      this.eventSeconds = eventSeconds;
    }

    /** @return declared profile */
    public Profile getProfile() {
      return profile;
    }

    /** @return physical timestep in seconds */
    public double getTimeStepSeconds() {
      return timeStepSeconds;
    }

    /** @return total duration in seconds */
    public double getDurationSeconds() {
      return durationSeconds;
    }

    /** @return initiating event time in seconds */
    public double getEventSeconds() {
      return eventSeconds;
    }

    /**
     * Returns a revised definition carrying an explicit governed configuration evidence reference.
     *
     * @param reference nonblank frozen evidence reference
     * @return new definition preserving timing and existing references
     */
    public CaseDefinition withEvidenceReference(String reference) {
      if (reference == null || reference.trim().isEmpty()) {
        throw new IllegalArgumentException("Evidence reference is required");
      }
      CaseDefinition revised = new CaseDefinition(profile, timeStepSeconds, durationSeconds, eventSeconds);
      revised.evidenceReferences.addAll(evidenceReferences);
      revised.evidenceReferences.add(reference);
      return revised;
    }

    /** @return explicit governed configuration references */
    public List<String> getEvidenceReferences() {
      return Collections.unmodifiableList(evidenceReferences);
    }

    /** @return explicit fault overrides, never substituted into healthy source configuration */
    public Map<String, Object> getFaultOverrides() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("profile", profile.name());
      if (profile == Profile.SLOW_RECYCLE) {
        result.put("asvOpeningTravelSeconds", 5.0);
      }
      if (profile == Profile.STUCK_RECYCLE || profile == Profile.ASV_TRIP_FAILED) {
        result.put("asvActuatorAvailable", Boolean.FALSE);
      }
      if (profile == Profile.ISOLATION_FAILED) {
        result.put("inletActuatorAvailable", Boolean.FALSE);
      }
      if (profile == Profile.DRIVER_TRIP_FAILED) {
        result.put("driverCommandAvailable", Boolean.FALSE);
      }
      if (profile == Profile.BLOCKED_OUTLET) {
        result.put("exportOutletBlocked", Boolean.TRUE);
      }
      if (profile == Profile.CONTROL_AIR_LOSS) {
        result.put("controlAirAvailable", Boolean.FALSE);
      }
      return Collections.unmodifiableMap(result);
    }
  }

  /** Actual configured-copy observation hook, called before initiating events or transient stepping. */
  public interface ConfigurationObserver extends Serializable {
    /**
     * Inspects the exact configured train that the native runner will execute.
     *
     * @param train actual isolated configured train
     * @param definition declared timing and fault profile
     */
    void inspect(Train train, CaseDefinition definition);
  }

  /**
   * Runtime case bundle retaining the exact native scenario, copy and result rather than rebuilding a second graph.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class CaseBundle {
    private final Train source;
    private final CaseDefinition definition;
    private final ConfigurationObserver observer;
    private final CompressorAutomationAcceptancePolicy acceptancePolicy;
    private final DynamicSafetyScenario scenario;
    private Train configured;
    private DynamicSafetyScenarioResult nativeResult;

    /**
     * Creates the native scenario definition without executing a physical step.
     *
     * @param source actual pristine canonical source train
     * @param definition explicit case definition
     * @param observer optional configured-copy inspection hook
     * @param acceptancePolicy complete immutable acceptance policy
     */
    private CaseBundle(Train source, CaseDefinition definition, ConfigurationObserver observer,
        CompressorAutomationAcceptancePolicy acceptancePolicy) {
      this.source = source;
      this.definition = definition;
      this.observer = observer;
      this.acceptancePolicy = acceptancePolicy;
      Map<String, CompressorAutomationAcceptancePolicy.CriterionPolicy> acceptance = acceptanceFor(acceptancePolicy,
          definition);
      String id = "COMPRESSOR-" + definition.profile + "-DT-" + definition.timeStepSeconds;
      DynamicSafetyScenario.Builder builder = DynamicSafetyScenario.builder(id, id)
          .durationSeconds(definition.durationSeconds).timeStepSeconds(definition.timeStepSeconds)
          .triggerTimeSeconds(definition.eventSeconds).eventExactTiming(true)
          .configureCase("CompressorAutomationStudy.configure.v1." + definition.profile, process -> {
            Train train = fromProcess(process);
            train.process.setMeasurementHistoryRecordingEnabled(true);
            train.applyFaultOverrides(definition);
          })
          .initiatingEvent("CompressorAutomationStudy.event.v1." + definition.profile,
              process -> fromProcess(process).initiate(definition))
          .addLogic("CompressorAutomationStudy.collector.v1", process -> {
            configured = fromProcess(process);
            configured.initializeDynamics();
            if (observer != null) {
              observer.inspect(configured, definition);
            }
            return new EvidenceCollector(configured, definition);
          });
      boolean controlCase = controlCase(definition.profile);
      builder.addCriterion(applyAcceptance(acceptance.get("DISCHARGE_ENVELOPE"), definition,
          DynamicScenarioCriterion.builder("DISCHARGE_ENVELOPE", "Sampled receiver pressure", "bara",
              "CompressorAutomationStudy.discharge-pressure.v1",
              process -> fromProcess(process).dischargeScrubber.getPressure())));
      if (controlCase) {
        builder.addCriterion(
            applyAcceptance(acceptance.get("SURGE_MARGIN"), definition, DynamicScenarioCriterion.builder("SURGE_MARGIN",
                "Actual in-envelope map margin", "fraction", "CompressorAutomationStudy.map-margin.v2", process -> {
                  Train train = fromProcess(process);
                  return train.physicalMarginQualified() ? train.compressor.getDistanceToSurge() : Double.NaN;
                }).allowUnavailableSamples()));
        builder.addCriterion(applyAcceptance(acceptance.get("NO_UNWANTED_TRIP"), definition,
            DynamicScenarioCriterion.builder("NO_UNWANTED_TRIP", "No control-case shutdown", "boolean",
                "CompressorAutomationStudy.no-trip.v1",
                process -> fromProcess(process).inletValve.isEnergized() ? 1.0 : 0.0)));
        if (definition.profile != Profile.NORMAL) {
          builder.addCriterion(applyAcceptance(acceptance.get("RECYCLE_FLOW"), definition,
              DynamicScenarioCriterion.builder("RECYCLE_FLOW", "Actual positive recycle demand response", "kg/sec",
                  "CompressorAutomationStudy.recycle-flow.v1",
                  process -> fromProcess(process).antiSurgeValve.getOutletStream().getFlowRate("kg/sec"))));
        }
      } else {
        double holdAfterSeconds = Math.max(
            Math.max(acceptance.get("SHAFT_STOP").resolveDeadline(definition),
                acceptance.get("RECYCLE_FAIL_OPEN").resolveDeadline(definition)),
            Math.max(acceptance.get("INLET_ISOLATED").resolveDeadline(definition),
                acceptance.get("EXPORT_ISOLATED").resolveDeadline(definition)));
        builder.addCriterion(applyAcceptance(acceptance.get("SHAFT_STOP"), definition,
            DynamicScenarioCriterion.builder("SHAFT_STOP", "Actual native shaft stop", "rpm",
                "CompressorAutomationStudy.shaft-speed.v1", process -> fromProcess(process).compressor.getSpeed())));
        builder.addCriterion(applyAcceptance(acceptance.get("INLET_ISOLATED"), definition,
            DynamicScenarioCriterion.builder("INLET_ISOLATED", "Actual feed isolation", "percent",
                "CompressorAutomationStudy.inlet-position.v1",
                process -> fromProcess(process).inletValve.getPercentValveOpening())));
        builder.addCriterion(applyAcceptance(acceptance.get("EXPORT_ISOLATED"), definition,
            DynamicScenarioCriterion.builder("EXPORT_ISOLATED", "Actual export isolation", "percent",
                "CompressorAutomationStudy.export-position.v1",
                process -> fromProcess(process).exportValve.getPercentValveOpening())));
        builder.addCriterion(applyAcceptance(acceptance.get("RECYCLE_FAIL_OPEN"), definition,
            DynamicScenarioCriterion.builder("RECYCLE_FAIL_OPEN", "Actual fail-open recycle", "percent",
                "CompressorAutomationStudy.asv-trip-position.v1",
                process -> fromProcess(process).antiSurgeValve.getPercentValveOpening())));
        builder.addCriterion(applyAcceptance(acceptance.get("HOLD_FINAL_ELEMENTS"), definition,
            DynamicScenarioCriterion.builder("HOLD_FINAL_ELEMENTS", "Hold actual shutdown state after the deadlines",
                "boolean", "CompressorAutomationStudy.post-deadline-hold.v1", process -> {
                  Train train = fromProcess(process);
                  if (process.getTime() < definition.eventSeconds + holdAfterSeconds - 1.0e-9) {
                    return 1.0;
                  }
                  return train.compressor.getSpeed() <= 1.0 && train.inletValve.getPercentValveOpening() <= 0.1
                      && train.exportValve.getPercentValveOpening() <= 0.1
                      && train.antiSurgeValve.getPercentValveOpening() >= 99.9 ? 1.0 : 0.0;
                })));
      }
      builder.addCriterion(applyAcceptance(acceptance.get("GAS_CV_APPLICABILITY"), definition,
          DynamicScenarioCriterion.builder("GAS_CV_APPLICABILITY", "Actual gas-valve inlet phase applicability",
              "boolean", "CompressorAutomationStudy.gas-phase.v1",
              process -> fromProcess(process).gasCvApplicable() ? 1.0 : 0.0)));
      builder.addCriterion(applyAcceptance(acceptance.get("SUCTION_ENERGY"), definition,
          DynamicScenarioCriterion.builder("SUCTION_ENERGY", "Separate native suction cumulative energy", "boolean",
              "CompressorAutomationStudy.suction-energy.v1",
              process -> fromProcess(process).suctionScrubber.assessTransientEnergyBalance(1.0e-5).name().equals("PASS")
                  ? 1.0
                  : 0.0)));
      builder.addCriterion(applyAcceptance(acceptance.get("DISCHARGE_ENERGY"), definition,
          DynamicScenarioCriterion.builder("DISCHARGE_ENERGY", "Separate native discharge cumulative energy", "boolean",
              "CompressorAutomationStudy.discharge-energy.v1", process -> fromProcess(process).dischargeScrubber
                  .assessTransientEnergyBalance(1.0e-5).name().equals("PASS") ? 1.0 : 0.0)));
      for (String reference : definition.evidenceReferences) {
        builder.addEvidenceReference(reference);
      }
      builder.addRequirementId(requirementId(definition.profile));
      builder.addEvidenceReference("ACCEPTANCE-POLICY-SHA256:" + acceptancePolicy.getFingerprint());
      for (ProcessEquipmentInterface unit : source.process.getUnitOperations()) {
        builder.addEquipmentTag(unit.getName());
      }
      scenario = builder.build();
    }

    /** @return exact native scenario definition */
    public DynamicSafetyScenario getScenario() {
      return scenario;
    }

    /** @return actual isolated configured copy, available after the runner creates it */
    public Train getConfiguredTrain() {
      return configured;
    }

    /** @return actual native result, available after execution */
    public DynamicSafetyScenarioResult getNativeResult() {
      return nativeResult;
    }

    /**
     * Accepts the exact native result from a coordinated EngineeringSimulationRunner without rerunning physics.
     *
     * @param result actual completed native scenario result
     * @return typed study result with the same actual configured-copy samples
     */
    public Result complete(DynamicSafetyScenarioResult result) {
      if (result == null || !scenario.getId().equals(result.getScenarioId()) || configured == null) {
        throw new IllegalArgumentException(
            "The matching executed native scenario and actual configured copy are required");
      }
      nativeResult = result;
      return new Result(this);
    }

    /**
     * Executes the existing strict native scenario runner against the actual source process.
     *
     * @return typed native result and actual physical samples
     */
    public Result run() {
      nativeResult = DynamicSafetyScenarioRunner.runStrict(source.process, scenario);
      return new Result(this);
    }
  }

  /**
   * Actual native scenario response and source-backed physical samples; no expected outcome is substituted.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Result {
    private final CaseBundle bundle;

    /**
     * Retains the actual executed native case.
     *
     * @param bundle executed native case
     */
    private Result(CaseBundle bundle) {
      this.bundle = bundle;
    }

    /** @return native response, with errors and intentional physical failures retained */
    public DynamicSafetyScenarioResult getNativeResult() {
      return bundle.nativeResult;
    }

    /** @return immutable physical sample list */
    public List<Map<String, Object>> getSamples() {
      return bundle.configured == null ? Collections.<Map<String, Object>>emptyList()
          : Collections.unmodifiableList(bundle.configured.samples);
    }

    /** @return actual isolated executed train */
    public Train getConfiguredTrain() {
      return bundle.configured;
    }

    /** @return serialization-safe raw study evidence */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("schemaVersion", "neqsim_compressor_automation_study.v1");
      result.put("profile", bundle.definition.profile.name());
      result.put("timeStepSeconds", bundle.definition.timeStepSeconds);
      result.put("durationSeconds", bundle.definition.durationSeconds);
      result.put("eventSeconds", bundle.definition.eventSeconds);
      result.put("faultOverrides", bundle.definition.getFaultOverrides());
      result.put("acceptancePolicyFingerprint", bundle.acceptancePolicy.getFingerprint());
      result.put("nativeResult", bundle.nativeResult.toMap());
      result.put("samples", getSamples());
      result.put("quantitativeMetrics", performanceMetrics(getSamples(), bundle.configured, bundle.definition,
          bundle.acceptancePolicy.getCriterion(bundle.definition.profile, "DISCHARGE_ENVELOPE")));
      result.put("qualification", "SYNTHETIC_MAP_AND_DRIVER_PROFILE; CONTROLLED_STANDARDS_VENDOR_SIL_APPROVAL_HOLD");
      return jsonSafe(result);
    }
  }

  /**
   * Indexes and resolves the complete acceptance policy for one concrete case before any output or physical step.
   *
   * @param policy complete immutable policy
   * @param definition concrete scenario timing and profile
   * @return stable ordered criterion policies keyed by identity
   */
  private static Map<String, CompressorAutomationAcceptancePolicy.CriterionPolicy> acceptanceFor(
      CompressorAutomationAcceptancePolicy policy, CaseDefinition definition) {
    Map<String, CompressorAutomationAcceptancePolicy.CriterionPolicy> result = new LinkedHashMap<String, CompressorAutomationAcceptancePolicy.CriterionPolicy>();
    for (CompressorAutomationAcceptancePolicy.CriterionPolicy criterion : policy
        .getProfilePolicy(definition.getProfile()).getCriteria()) {
      criterion.resolveDeadline(definition);
      result.put(criterion.getId(), criterion);
    }
    return result;
  }

  /**
   * Applies public acceptance settings to an observation whose identity, unit and extractor remain owned by the model.
   *
   * @param policy acceptance-only settings for the observation
   * @param definition concrete case timing
   * @param builder native observation builder with fixed identity, unit and extractor
   * @return validated native criterion
   */
  private static DynamicScenarioCriterion applyAcceptance(CompressorAutomationAcceptancePolicy.CriterionPolicy policy,
      CaseDefinition definition, DynamicScenarioCriterion.Builder builder) {
    if (policy == null || builder == null) {
      throw new IllegalArgumentException("Complete acceptance settings and a native observation are required");
    }
    return builder.acceptanceRange(policy.getLowerLimit(), policy.getUpperLimit())
        .deadlineSeconds(policy.resolveDeadline(definition)).required(policy.isRequired())
        .evaluationMode(policy.getEvaluationMode()).build();
  }

  /**
   * Creates a native case without rebuilding or discarding the canonical-configured source train.
   *
   * @param source actual canonical-configured source train
   * @param definition declared case timing and faults
   * @param observer optional exact configured-copy inspection
   * @return native case bundle
   */
  public static CaseBundle createCase(Train source, CaseDefinition definition, ConfigurationObserver observer) {
    if (source == null) {
      throw new IllegalArgumentException("A source compressor train is required");
    }
    return createCase(source, definition, observer, CompressorAutomationAcceptancePolicy.defaultPolicy(source.design));
  }

  /**
   * Creates a native case using an explicit complete acceptance policy without changing physical model execution.
   *
   * @param source actual canonical-configured source train
   * @param definition declared case timing and faults
   * @param observer optional exact configured-copy inspection
   * @param acceptancePolicy complete immutable acceptance policy
   * @return native case bundle
   */
  public static CaseBundle createCase(Train source, CaseDefinition definition, ConfigurationObserver observer,
      CompressorAutomationAcceptancePolicy acceptancePolicy) {
    if (source == null || definition == null || acceptancePolicy == null) {
      throw new IllegalArgumentException("Source, definition and acceptance policy are required");
    }
    return new CaseBundle(source, definition, observer, acceptancePolicy);
  }

  /**
   * Runs one case using the existing strict native scenario runner.
   *
   * @param source actual canonical-configured source train
   * @param definition declared case timing and faults
   * @return actual native result and physical samples
   */
  public static Result run(Train source, CaseDefinition definition) {
    return createCase(source, definition, null).run();
  }

  /**
   * Runs one physical case using an explicit complete acceptance policy.
   *
   * @param source actual canonical-configured source train
   * @param definition declared case timing and faults
   * @param acceptancePolicy complete immutable acceptance policy
   * @return actual native result and unchanged physical samples
   */
  public static Result run(Train source, CaseDefinition definition,
      CompressorAutomationAcceptancePolicy acceptancePolicy) {
    return createCase(source, definition, null, acceptancePolicy).run();
  }

  /** @return all declared profiles, without inferring that fault cases pass protection checks */
  public static List<CaseDefinition> defaultCases() {
    List<CaseDefinition> result = new ArrayList<CaseDefinition>();
    for (Profile profile : Profile.values()) {
      result.add(new CaseDefinition(profile.name(), 0.1));
    }
    return Collections.unmodifiableList(result);
  }

  /**
   * Finds the actual train from the owned native process type, rejecting a name-based replacement.
   *
   * @param process actual native process
   * @return owned train
   */
  public static Train fromProcess(ProcessSystem process) {
    if (!(process instanceof TrainProcess)) {
      throw new IllegalArgumentException("Actual compressor train process is required");
    }
    return ((TrainProcess) process).owner;
  }

  /**
   * Identifies cases testing BPCS anti-surge response rather than a commanded complete shutdown.
   *
   * @param profile declared test profile
   * @return true for actual running-control cases
   */
  private static boolean controlCase(Profile profile) {
    return profile == Profile.NORMAL || profile == Profile.LOAD_REJECTION || profile == Profile.SLOW_RECYCLE
        || profile == Profile.STUCK_RECYCLE || profile == Profile.FT_BIASED_HIGH || profile == Profile.FT_FROZEN
        || profile == Profile.BLOCKED_OUTLET;
  }

  /**
   * Evidence-only native runner logic: physical stepping owns SIF scans, so this collector never executes them twice.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class EvidenceCollector implements ProcessLogic, DynamicSafetyScenarioEvidenceProvider {
    private static final long serialVersionUID = 1L;
    private final Train train;
    private final CaseDefinition definition;
    private boolean active;

    /**
     * Retains actual execution objects for evidence collection only.
     *
     * @param train actual executed train
     * @param definition actual timing and faults
     */
    private EvidenceCollector(Train train, CaseDefinition definition) {
      this.train = train;
      this.definition = definition;
    }

    /** {@inheritDoc} */
    @Override
    public String getName() {
      return "30-COMPRESSOR-EVIDENCE";
    }

    /** {@inheritDoc} */
    @Override
    public LogicState getState() {
      return active ? LogicState.RUNNING : LogicState.IDLE;
    }

    /** {@inheritDoc} */
    @Override
    public void activate() {
      active = true;
    }

    /** {@inheritDoc} */
    @Override
    public void deactivate() {
      active = false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean reset() {
      active = false;
      return true;
    }

    /** {@inheritDoc} */
    @Override
    public void execute(double dt) {
      /* Evidence only; the train owns the physical and logic scans. */ }

    /** {@inheritDoc} */
    @Override
    public boolean isActive() {
      return active;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isComplete() {
      return false;
    }

    /** {@inheritDoc} */
    @Override
    public List<ProcessEquipmentInterface> getTargetEquipment() {
      return train.process.getUnitOperations();
    }

    /** {@inheritDoc} */
    @Override
    public String getStatusDescription() {
      return "Native source-backed compressor evidence collector";
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Object> getDynamicSafetyScenarioEvidence() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      List<Map<String, Object>> functions = new ArrayList<Map<String, Object>>();
      for (ClosedLoopSafetyFunction function : train.safetyFunctions) {
        functions.add(function.getDynamicSafetyScenarioEvidence());
      }
      result.put("nativeFunctions", functions);
      result.put("profile", definition.profile.name());
      result.put("faultOverrides", definition.getFaultOverrides());
      result.put("samples", train.samples);
      return jsonSafe(result);
    }
  }

  /**
   * Frozen physical assumptions for the standard synthetic train, using absolute pressure and SI flow.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Design implements Serializable {
    private static final long serialVersionUID = 1L;
    private final Map<String, Double> composition = new LinkedHashMap<String, Double>();
    private double suctionDiameterM = 1.5;
    private double suctionLengthM = 4.0;
    private double dischargeDiameterM = 1.5;
    private double dischargeLengthM = 4.0;
    private double suctionInitialLevelFraction = 0.0;
    private double dischargeInitialLevelFraction = 0.25;
    private double feedFlowKgPerSecond = 20000.0 / 3600.0;
    private double feedPressureBara = 32.0;
    private double suctionPressureBara = 30.0;
    private double dischargePressureBara = 60.0;
    private double exportPressureBara = 50.0;
    private double feedTemperatureK = 333.15;
    private double coolerTemperatureK = 303.15;
    private double coolingMediumTemperatureK = 293.15;
    private double coolerActuatorTimeConstantSeconds = 0.5;
    private double coolerThermalTimeConstantSeconds = 1.0;
    private double antiSurgeCv = 100.0;
    private double antiSurgeOpeningSeconds = 0.3;
    private double antiSurgeClosingSeconds = 2.0;
    private double isolationStrokeSeconds = 0.5;
    private double surgeMarginSetPoint = 0.20;
    private double antiSurgeProportionalGain = 400.0;
    private double antiSurgeIntegralTimeSeconds = 2.0;
    private double capacityPressureGainRpmPerBar = 100.0;
    private double capacityPressureIntegralTimeSeconds = 5.0;
    private double driverRampRpmPerSecond = 5000.0;
    private double pressureTripBara = 65.0;
    private double temperatureTripK = 350.0;
    private double levelTripFraction = 0.80;
    private double levelSetPointFraction = 0.25;
    private double metricPressureToleranceBar = 0.50;
    private double metricTemperatureToleranceK = 1.0;
    private double metricLevelToleranceFraction = 0.01;
    private double metricSettlingHoldSeconds = 2.0;

    /** Creates the declared standard synthetic design. */
    public Design() {
      composition.put("methane", 0.82);
      composition.put("ethane", 0.08);
      composition.put("propane", 0.05);
      composition.put("n-butane", 0.025);
      composition.put("n-pentane", 0.01);
      composition.put("n-hexane", 0.01);
      composition.put("n-heptane", 0.005);
    }

    /**
     * Validates all governed scalar assumptions before building native equipment.
     *
     * @throws IllegalArgumentException when physical assumptions are invalid
     */
    private void validate() {
      if (composition.isEmpty()) {
        throw new IllegalArgumentException("A nonempty mole-fraction composition is required");
      }
      double sum = 0.0;
      for (Map.Entry<String, Double> item : composition.entrySet()) {
        if (item.getKey() == null || item.getKey().trim().isEmpty() || item.getValue() == null
            || !Double.isFinite(item.getValue()) || item.getValue() < 0.0) {
          throw new IllegalArgumentException("Component names and nonnegative finite mole fractions are required");
        }
        sum += item.getValue();
      }
      if (!Double.isFinite(sum) || sum <= 0.0) {
        throw new IllegalArgumentException("Composition sum must be positive and finite");
      }
      for (double value : new double[] {suctionDiameterM, suctionLengthM, dischargeDiameterM, dischargeLengthM,
          feedFlowKgPerSecond, feedPressureBara, suctionPressureBara, dischargePressureBara, exportPressureBara,
          feedTemperatureK, coolerTemperatureK, coolingMediumTemperatureK, coolerActuatorTimeConstantSeconds,
          coolerThermalTimeConstantSeconds, antiSurgeCv, antiSurgeOpeningSeconds, antiSurgeClosingSeconds,
          isolationStrokeSeconds, driverRampRpmPerSecond, pressureTripBara, temperatureTripK, surgeMarginSetPoint,
          levelSetPointFraction, metricPressureToleranceBar, metricTemperatureToleranceK, metricLevelToleranceFraction,
          metricSettlingHoldSeconds}) {
        if (!Double.isFinite(value) || value <= 0.0) {
          throw new IllegalArgumentException("Design values must be finite and positive");
        }
      }
      if (!(feedPressureBara > suctionPressureBara && dischargePressureBara > exportPressureBara
          && exportPressureBara > suctionPressureBara && pressureTripBara > dischargePressureBara)) {
        throw new IllegalArgumentException("Design pressure ordering or trip envelope is invalid");
      }
      if (!Double.isFinite(suctionInitialLevelFraction) || suctionInitialLevelFraction < 0.0
          || suctionInitialLevelFraction >= 1.0 || !Double.isFinite(dischargeInitialLevelFraction)
          || dischargeInitialLevelFraction < 0.0 || dischargeInitialLevelFraction >= 1.0) {
        throw new IllegalArgumentException("Initial liquid fractions must be finite in [0,1)");
      }
      if (!Double.isFinite(levelTripFraction) || levelTripFraction <= 0.0 || levelTripFraction >= 1.0) {
        throw new IllegalArgumentException("Level trip fraction must lie strictly between zero and one");
      }
      if (dischargePressureBara + metricPressureToleranceBar >= pressureTripBara
          || coolerTemperatureK + metricTemperatureToleranceK >= temperatureTripK
          || levelSetPointFraction + metricLevelToleranceFraction >= levelTripFraction) {
        throw new IllegalArgumentException("Metric settling bands must remain inside the declared trip envelopes");
      }
    }

    /**
     * Returns caller mole-fraction inputs before explicit normalization.
     *
     * @return defensive composition copy
     */
    public Map<String, Double> getComposition() {
      return Collections.unmodifiableMap(new LinkedHashMap<String, Double>(composition));
    }

    /**
     * Supplies mole-fraction inputs; the factory validates and normalizes their positive sum.
     *
     * @param values nonempty component-to-mole-fraction inputs
     */
    public void setComposition(Map<String, Double> values) {
      if (values == null) {
        throw new IllegalArgumentException("Composition is required");
      }
      composition.clear();
      composition.putAll(values);
    }

    /** Returns suction vessel internal diameter in m. @return suction vessel internal diameter in m */
    public double getSuctionDiameterM() {
      return suctionDiameterM;
    }

    /** Sets suction vessel internal diameter in m. @param value suction vessel internal diameter in m */
    public void setSuctionDiameterM(double value) {
      suctionDiameterM = value;
    }

    /** Returns suction vessel length in m. @return suction vessel length in m */
    public double getSuctionLengthM() {
      return suctionLengthM;
    }

    /** Sets suction vessel length in m. @param value suction vessel length in m */
    public void setSuctionLengthM(double value) {
      suctionLengthM = value;
    }

    /** Returns discharge vessel internal diameter in m. @return discharge vessel internal diameter in m */
    public double getDischargeDiameterM() {
      return dischargeDiameterM;
    }

    /** Sets discharge vessel internal diameter in m. @param value discharge vessel internal diameter in m */
    public void setDischargeDiameterM(double value) {
      dischargeDiameterM = value;
    }

    /** Returns discharge vessel length in m. @return discharge vessel length in m */
    public double getDischargeLengthM() {
      return dischargeLengthM;
    }

    /** Sets discharge vessel length in m. @param value discharge vessel length in m */
    public void setDischargeLengthM(double value) {
      dischargeLengthM = value;
    }

    /** Returns initial suction liquid fraction. @return initial suction liquid fraction */
    public double getSuctionInitialLevelFraction() {
      return suctionInitialLevelFraction;
    }

    /** Sets initial suction liquid fraction. @param value initial suction liquid fraction */
    public void setSuctionInitialLevelFraction(double value) {
      suctionInitialLevelFraction = value;
    }

    /** Returns initial discharge liquid fraction. @return initial discharge liquid fraction */
    public double getDischargeInitialLevelFraction() {
      return dischargeInitialLevelFraction;
    }

    /** Sets initial discharge liquid fraction. @param value initial discharge liquid fraction */
    public void setDischargeInitialLevelFraction(double value) {
      dischargeInitialLevelFraction = value;
    }

    /** @return feed mass rate in kg/s */
    public double getFeedFlowKgPerSecond() {
      return feedFlowKgPerSecond;
    }

    /** @param value feed mass rate in kg/s */
    public void setFeedFlowKgPerSecond(double value) {
      feedFlowKgPerSecond = value;
    }

    /** @return source pressure in bara */
    public double getFeedPressureBara() {
      return feedPressureBara;
    }

    /** @param value source pressure in bara */
    public void setFeedPressureBara(double value) {
      feedPressureBara = value;
    }

    /** @return suction design pressure in bara */
    public double getSuctionPressureBara() {
      return suctionPressureBara;
    }

    /** @param value suction design pressure in bara */
    public void setSuctionPressureBara(double value) {
      suctionPressureBara = value;
    }

    /** @return discharge design pressure in bara */
    public double getDischargePressureBara() {
      return dischargePressureBara;
    }

    /** @param value discharge design pressure in bara */
    public void setDischargePressureBara(double value) {
      dischargePressureBara = value;
    }

    /** @return imposed export pressure in bara */
    public double getExportPressureBara() {
      return exportPressureBara;
    }

    /** @param value imposed export pressure in bara */
    public void setExportPressureBara(double value) {
      exportPressureBara = value;
    }

    /** @return source temperature in K */
    public double getFeedTemperatureK() {
      return feedTemperatureK;
    }

    /** @param value source temperature in K */
    public void setFeedTemperatureK(double value) {
      feedTemperatureK = value;
    }

    /** @return cooler outlet specification in K */
    public double getCoolerTemperatureK() {
      return coolerTemperatureK;
    }

    /** @param value cooler outlet specification in K */
    public void setCoolerTemperatureK(double value) {
      coolerTemperatureK = value;
    }

    /** Returns the cooling-medium supply temperature in K. @return configured value */
    public double getCoolingMediumTemperatureK() {
      return coolingMediumTemperatureK;
    }

    /** Sets the cooling-medium supply temperature in K. @param value configured value */
    public void setCoolingMediumTemperatureK(double value) {
      coolingMediumTemperatureK = value;
    }

    /** Returns the lumped cooling-valve time constant in seconds. @return configured value */
    public double getCoolerActuatorTimeConstantSeconds() {
      return coolerActuatorTimeConstantSeconds;
    }

    /** Sets the lumped cooling-valve time constant in seconds. @param value configured value */
    public void setCoolerActuatorTimeConstantSeconds(double value) {
      coolerActuatorTimeConstantSeconds = value;
    }

    /** Returns the lumped process thermal time constant in seconds. @return configured value */
    public double getCoolerThermalTimeConstantSeconds() {
      return coolerThermalTimeConstantSeconds;
    }

    /** Sets the lumped process thermal time constant in seconds. @param value configured value */
    public void setCoolerThermalTimeConstantSeconds(double value) {
      coolerThermalTimeConstantSeconds = value;
    }

    /** @return synthetic full-open US Cv */
    public double getAntiSurgeCv() {
      return antiSurgeCv;
    }

    /** @param value synthetic full-open US Cv */
    public void setAntiSurgeCv(double value) {
      antiSurgeCv = value;
    }

    /** @return normal opening full-stroke time in seconds */
    public double getAntiSurgeOpeningSeconds() {
      return antiSurgeOpeningSeconds;
    }

    /** @param value normal opening full-stroke time in seconds */
    public void setAntiSurgeOpeningSeconds(double value) {
      antiSurgeOpeningSeconds = value;
    }

    /** @return normal closing full-stroke time in seconds */
    public double getAntiSurgeClosingSeconds() {
      return antiSurgeClosingSeconds;
    }

    /** @param value normal closing full-stroke time in seconds */
    public void setAntiSurgeClosingSeconds(double value) {
      antiSurgeClosingSeconds = value;
    }

    /** @return isolation full stroke in seconds */
    public double getIsolationStrokeSeconds() {
      return isolationStrokeSeconds;
    }

    /** @param value isolation full stroke in seconds */
    public void setIsolationStrokeSeconds(double value) {
      isolationStrokeSeconds = value;
    }

    /** @return Qactual/Qsurge minus one set point */
    public double getSurgeMarginSetPoint() {
      return surgeMarginSetPoint;
    }

    /** @param value Qactual/Qsurge minus one set point */
    public void setSurgeMarginSetPoint(double value) {
      surgeMarginSetPoint = value;
    }

    /**
     * Returns the anti-surge proportional gain in percent per margin fraction.
     *
     * @return proportional gain
     */
    public double getAntiSurgeProportionalGain() {
      return antiSurgeProportionalGain;
    }

    /**
     * Sets the anti-surge proportional gain.
     *
     * @param value percent per margin fraction
     */
    public void setAntiSurgeProportionalGain(double value) {
      antiSurgeProportionalGain = value;
    }

    /**
     * Returns the native discharge-pressure proportional gain in rpm/bar.
     *
     * @return configured policy value
     */
    public double getCapacityPressureGainRpmPerBar() {
      return capacityPressureGainRpmPerBar;
    }

    /**
     * Sets the native discharge-pressure proportional gain in rpm/bar.
     *
     * @param value configured policy value
     */
    public void setCapacityPressureGainRpmPerBar(double value) {
      capacityPressureGainRpmPerBar = value;
    }

    /**
     * Returns the native discharge-pressure integral time in seconds.
     *
     * @return configured policy value
     */
    public double getCapacityPressureIntegralTimeSeconds() {
      return capacityPressureIntegralTimeSeconds;
    }

    /**
     * Sets the native discharge-pressure integral time in seconds.
     *
     * @param value configured policy value
     */
    public void setCapacityPressureIntegralTimeSeconds(double value) {
      capacityPressureIntegralTimeSeconds = value;
    }

    /**
     * Returns the native anti-surge integral time.
     *
     * @return integral time in seconds
     */
    public double getAntiSurgeIntegralTimeSeconds() {
      return antiSurgeIntegralTimeSeconds;
    }

    /**
     * Sets the native anti-surge integral time.
     *
     * @param value integral time in seconds
     */
    public void setAntiSurgeIntegralTimeSeconds(double value) {
      antiSurgeIntegralTimeSeconds = value;
    }

    /** @return explicitly programmed rundown rate in rpm/s */
    public double getDriverRampRpmPerSecond() {
      return driverRampRpmPerSecond;
    }

    /** @param value explicitly programmed rundown rate in rpm/s */
    public void setDriverRampRpmPerSecond(double value) {
      driverRampRpmPerSecond = value;
    }

    /** @return discharge pressure trip setting in bara */
    public double getPressureTripBara() {
      return pressureTripBara;
    }

    /** @param value discharge pressure trip setting in bara */
    public void setPressureTripBara(double value) {
      pressureTripBara = value;
    }

    /** @return cooled discharge temperature trip setting in K */
    public double getTemperatureTripK() {
      return temperatureTripK;
    }

    /** @param value cooled discharge temperature trip setting in K */
    public void setTemperatureTripK(double value) {
      temperatureTripK = value;
    }

    /** @return suction high-high level setting as a fraction */
    public double getLevelTripFraction() {
      return levelTripFraction;
    }

    /** @param value suction high-high level setting as a fraction */
    public void setLevelTripFraction(double value) {
      levelTripFraction = value;
    }

    /** @return liquid-level control set point as a fraction */
    public double getLevelSetPointFraction() {
      return levelSetPointFraction;
    }

    /** @param value liquid-level control set point as a fraction */
    public void setLevelSetPointFraction(double value) {
      levelSetPointFraction = value;
    }

    /** @return declared pressure settling band in bar */
    public double getMetricPressureToleranceBar() {
      return metricPressureToleranceBar;
    }

    /** @param value declared pressure settling band in bar */
    public void setMetricPressureToleranceBar(double value) {
      metricPressureToleranceBar = value;
    }

    /** @return declared temperature settling band in K */
    public double getMetricTemperatureToleranceK() {
      return metricTemperatureToleranceK;
    }

    /** @param value declared temperature settling band in K */
    public void setMetricTemperatureToleranceK(double value) {
      metricTemperatureToleranceK = value;
    }

    /** @return declared level settling band as a fraction */
    public double getMetricLevelToleranceFraction() {
      return metricLevelToleranceFraction;
    }

    /** @param value declared level settling band as a fraction */
    public void setMetricLevelToleranceFraction(double value) {
      metricLevelToleranceFraction = value;
    }

    /** @return minimum sustained settling evidence window in seconds */
    public double getMetricSettlingHoldSeconds() {
      return metricSettlingHoldSeconds;
    }

    /** @param value minimum sustained settling evidence window in seconds */
    public void setMetricSettlingHoldSeconds(double value) {
      metricSettlingHoldSeconds = value;
    }
  }

  /**
   * Actual coupled objects and explicit physical-step execution contract for one train.
   *
   * <p>
   * Equipment accessors return the live native identity graph so configuration, faults, control bindings and execution
   * observe the same objects. Use {@link #copy()} for an isolated train; coordinate updates and execution on one
   * thread.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Train implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final double FLOW_CLOSURE_TOLERANCE_KG_S = 1.0e-8;
    private static final int MAX_SECANT_ITERATIONS = 10;
    private static final int MAX_NEWTON_ITERATIONS = 24;
    private static final int MAX_BRACKET_ITERATIONS = MAX_NEWTON_ITERATIONS + 48;

    private final Design design;
    private final TrainProcess process;
    private final Stream feed;
    private final ESDValve inletValve;
    private final Mixer suctionMixer;
    private final Separator suctionScrubber;
    private final Compressor compressor;
    private final Cooler aftercooler;
    private final CheckValve dischargeCheckValve;
    private final Separator dischargeScrubber;
    private final Splitter dischargeTee;
    private final ESDValve exportValve;
    private final ESDValve antiSurgeValve;
    private final ThrottlingValve suctionDrain;
    private final ThrottlingValve dischargeDrain;
    private final AntiSurgeController antiSurgeController;
    private final ControllerDeviceBaseClass capacityPressureController;
    private final ControllerDeviceBaseClass coolerTemperatureController;
    private final CompressorSurgeMarginMeasurement surgeMeasurement;
    private final List<ClosedLoopSafetyFunction> safetyFunctions = new ArrayList<ClosedLoopSafetyFunction>();
    private final List<Map<String, Object>> samples = new ArrayList<Map<String, Object>>();
    private final List<TripCompressorAction> driverActions = new ArrayList<TripCompressorAction>();
    private final double referenceFlowM3PerHour;
    private final double referenceHeadKjPerKg;
    private double compressorFlowResidualKgPerSecond;
    private double lastCompressorMassFlow;
    private double lastFlowResidualSlope;
    private int lastRootIterations;
    private boolean forwardCompressorFlow;
    private boolean dynamicsInitialized;
    private UUID lastStepId;
    private Map<String, Object> lastBoundary = Collections.emptyMap();

    /**
     * Creates actual physical objects, then instruments the same objects.
     *
     * @param assumptions copied design assumptions
     */
    private Train(Design assumptions) {
      design = copyDesign(assumptions);
      design.validate();
      process = new TrainProcess(this);
      process.setName("Synthetic natural-gas compressor automation train");
      SystemInterface gas = new SystemSrkEos(design.feedTemperatureK, design.feedPressureBara);
      double compositionSum = 0.0;
      for (double fraction : design.composition.values()) {
        compositionSum += fraction;
      }
      for (Map.Entry<String, Double> item : design.composition.entrySet()) {
        if (item.getValue() > 0.0) {
          gas.addComponent(item.getKey(), item.getValue() / compositionSum);
        }
      }
      gas.setMixingRule("classic");
      gas.setMultiPhaseCheck(true);
      feed = new Stream("30-FEED-001", gas);
      feed.setFlowRate(design.feedFlowKgPerSecond, "kg/sec");
      feed.run();
      inletValve = isolation("30-ESDV-100", feed, design.suctionPressureBara, 70.0, 0.0);
      inletValve.run();
      Stream seed = new Stream("30-RECYCLE-BOOTSTRAP", inletValve.getOutletStream().getFluid().clone());
      seed.getFluid().setTotalNumberOfMoles(0.0);
      suctionMixer = new Mixer("30-MIX-100");
      suctionMixer.addStream(inletValve.getOutletStream());
      suctionMixer.addStream(seed);
      suctionMixer.run();
      suctionScrubber = vessel("30-V-100", suctionMixer.getOutletStream());
      suctionScrubber.run();
      compressor = new Compressor("30-K-100", suctionScrubber.getGasOutStream());
      compressor.setUsePolytropicCalc(true);
      compressor.setPolytropicEfficiency(0.80);
      compressor.setOutletPressure(design.dischargePressureBara + 0.2, "bara");
      compressor.setSpeed(10000.0);
      compressor.run();
      referenceFlowM3PerHour = compressor.getInletStream().getFlowRate("m3/hr");
      referenceHeadKjPerKg = compressor.getPolytropicFluidHead();
      installSyntheticMap();
      compressor.getAntiSurge().setActive(false);
      compressor.setOperatingState(CompressorState.RUNNING);
      compressor.setMaxDecelerationRate(design.driverRampRpmPerSecond);
      ShutdownProfile profile = new ShutdownProfile(ShutdownProfile.ShutdownType.EMERGENCY, compressor.getSpeed());
      profile.setEmergencyRampRate(design.driverRampRpmPerSecond);
      profile.setOpenAntisurgeOnShutdown(false);
      profile.setShutdownType(ShutdownProfile.ShutdownType.EMERGENCY, compressor.getSpeed());
      compressor.setShutdownProfile(profile);
      compressor.run();
      dischargeCheckValve = new CheckValve("30-NRV-100", compressor.getOutletStream());
      dischargeCheckValve.setCrackingPressure(0.0);
      dischargeCheckValve.setOutletPressure(design.dischargePressureBara, "bara");
      dischargeCheckValve.setCv(10000.0);
      dischargeCheckValve.setAllowChoked(true);
      dischargeCheckValve.run();
      dischargeCheckValve.autoSize(1.0, 100.0);
      aftercooler = new Cooler("30-E-100", dischargeCheckValve.getOutletStream());
      aftercooler.setOutTemperature(design.coolerTemperatureK);
      aftercooler.run();
      dischargeScrubber = vessel("30-V-101", aftercooler.getOutletStream());
      dischargeScrubber.run();
      dischargeTee = new Splitter("30-TEE-101", dischargeScrubber.getGasOutStream(), 2);
      dischargeTee.setSplitFactors(new double[] {1.0, 0.0});
      dischargeTee.run();
      exportValve = isolation("30-PCV-101", dischargeTee.getSplitStream(0), design.exportPressureBara, 70.0, 0.0);
      antiSurgeValve = isolation("30-ASV-100", dischargeTee.getSplitStream(1), design.suctionPressureBara, 0.0, 100.0);
      antiSurgeValve.setCv(design.antiSurgeCv);
      antiSurgeValve.setTravelModel(ValveTravelModel.LINEAR_RATE_LIMIT);
      antiSurgeValve.setOpeningTravelTime(design.antiSurgeOpeningSeconds);
      antiSurgeValve.setClosingTravelTime(design.antiSurgeClosingSeconds);
      antiSurgeValve.setStrokeTime(design.antiSurgeOpeningSeconds);
      suctionDrain = drain("30-LCV-100", suctionScrubber.getLiquidOutStream());
      dischargeDrain = drain("30-LCV-101", dischargeScrubber.getLiquidOutStream());
      exportValve.run();
      antiSurgeValve.run();
      suctionDrain.run();
      dischargeDrain.run();
      suctionMixer.replaceStream(1, antiSurgeValve.getOutletStream());
      inletValve.getOutletStream().setName("30-SUCT-FEED");
      suctionMixer.getOutletStream().setName("30-SUCT-MIXED");
      suctionScrubber.getGasOutStream().setName("30-COMP-SUCTION");
      suctionScrubber.getLiquidOutStream().setName("30-SUCT-CONDENSATE");
      compressor.getOutletStream().setName("30-COMP-DISCHARGE");
      dischargeCheckValve.getOutletStream().setName("30-DISCHARGE-CHECKED");
      aftercooler.getOutletStream().setName("30-COOLED-DISCHARGE");
      dischargeScrubber.getGasOutStream().setName("30-DISCHARGE-GAS");
      dischargeScrubber.getLiquidOutStream().setName("30-DISCH-CONDENSATE");
      dischargeTee.getSplitStream(0).setName("30-EXPORT-FEED");
      dischargeTee.getSplitStream(1).setName("30-RECYCLE-FEED");
      exportValve.getOutletStream().setName("30-GAS-EXPORT");
      antiSurgeValve.getOutletStream().setName("30-COLD-RECYCLE");
      suctionDrain.getOutletStream().setName("30-SUCT-LIQ-EXPORT");
      dischargeDrain.getOutletStream().setName("30-DISCH-LIQ-EXPORT");
      for (ThrottlingValve valve : Arrays.asList(inletValve, exportValve, suctionDrain, dischargeDrain)) {
        valve.autoSize(1.0, valve == suctionDrain || valve == dischargeDrain ? 50.0 : 70.0);
      }
      for (ProcessEquipmentInterface unit : Arrays.<ProcessEquipmentInterface>asList(feed, inletValve, suctionMixer,
          suctionScrubber, compressor, aftercooler, dischargeCheckValve, dischargeScrubber, dischargeTee, exportValve,
          antiSurgeValve, suctionDrain, dischargeDrain)) {
        process.add(unit);
      }
      pressure("30-PT-100", suctionScrubber.getGasOutStream());
      pressure("30-PT-101", dischargeScrubber.getGasOutStream());
      pressure("30-PT-102", dischargeScrubber.getGasOutStream());
      temperature("30-TT-100", compressor.getInletStream());
      temperature("30-TT-101", compressor.getOutletStream());
      temperature("30-TT-102", aftercooler.getOutletStream());
      temperature("30-TT-103", aftercooler.getOutletStream());
      VolumeFlowTransmitter actualFlow = flow("30-FT-100", compressor.getInletStream(), "m^3/hr");
      flow("30-FT-101", antiSurgeValve.getOutletStream(), "kg/hr");
      flow("30-FT-102", exportValve.getOutletStream(), "kg/hr");
      LevelTransmitter suctionLevel = level("30-LT-100", suctionScrubber);
      LevelTransmitter dischargeLevel = level("30-LT-101", dischargeScrubber);
      level("30-LT-102", suctionScrubber);
      level("30-LT-103", dischargeScrubber);
      levelController("30-LIC-100", suctionDrain, suctionLevel);
      levelController("30-LIC-101", dischargeDrain, dischargeLevel);
      surgeMeasurement = new CompressorSurgeMarginMeasurement("30-XY-100", compressor, actualFlow);
      surgeMeasurement.setTransientSamplingEnabled(true);
      process.add(surgeMeasurement);
      antiSurgeController = new AntiSurgeController("30-ASC-100", compressor, antiSurgeValve);
      antiSurgeController.setSurgeMarginMeasurement(surgeMeasurement);
      antiSurgeController.setSurgeMarginSetPoint(design.surgeMarginSetPoint);
      antiSurgeController.setProportionalGain(design.antiSurgeProportionalGain);
      antiSurgeController.setIntegralTime(design.antiSurgeIntegralTimeSeconds);
      antiSurgeController.setActuatorDynamics(Double.POSITIVE_INFINITY, 0.0);
      antiSurgeController.setEmergencyAction(0.0, 100.0);
      antiSurgeValve.setController(antiSurgeController);
      process.add(antiSurgeController);
      capacityPressureController = new ControllerDeviceBaseClass("30-PIC-101");
      capacityPressureController.setTransmitter(process.getMeasurementDevice("30-PT-101"));
      capacityPressureController.setControllerSetPoint(design.dischargePressureBara, "bara");
      capacityPressureController.setReverseActing(true);
      capacityPressureController.setControllerParameters(design.capacityPressureGainRpmPerBar,
          design.capacityPressureIntegralTimeSeconds, 0.0);
      capacityPressureController.setOutputLimits(7000.0, MAXIMUM_SPEED_RPM);
      compressor.setMinimumSpeed(7000.0);
      compressor.setMaximumSpeed(MAXIMUM_SPEED_RPM);
      compressor.setMaxAccelerationRate(500.0);
      compressor.setControllerSpeedRateLimitEnabled(true);
      compressor.setController(capacityPressureController);
      process.add(capacityPressureController);
      aftercooler.configureDynamicTemperatureControl(aftercooler.getInletStream().getFlowRate("kg/hr"),
          aftercooler.getInletStream().getTemperature("K"), design.coolerTemperatureK, design.coolingMediumTemperatureK,
          "K");
      aftercooler.setDynamicTimeConstants(design.coolerActuatorTimeConstantSeconds,
          design.coolerThermalTimeConstantSeconds);
      coolerTemperatureController = new ControllerDeviceBaseClass("30-TIC-102");
      coolerTemperatureController.setTransmitter(process.getMeasurementDevice("30-TT-102"));
      coolerTemperatureController.setControllerSetPoint(design.coolerTemperatureK, "K");
      coolerTemperatureController.setControllerParameters(3.0, 2.0, 0.0);
      coolerTemperatureController.setReverseActing(false);
      coolerTemperatureController.setOutputLimits(0.0, 100.0);
      aftercooler.setController(coolerTemperatureController);
      process.add(coolerTemperatureController);
      process.add(new PushButton("30-HS-100"));
      installSafetyFunctions();
      steady(UUID.randomUUID());
      forwardCompressorFlow = true;
      lastCompressorMassFlow = compressor.getInletStream().getFlowRate("kg/sec");
    }

    /**
     * Constructs a native valve with declared pressure, fail position and choking policy.
     *
     * @param name actual valve tag
     * @param inlet actual inlet stream
     * @param pressureBara downstream pressure in bara
     * @param opening initial opening percentage
     * @param failPosition fail opening percentage
     * @return actual native valve
     */
    private ESDValve isolation(String name, StreamInterface inlet, double pressureBara, double opening,
        double failPosition) {
      ESDValve valve = new ESDValve(name, inlet);
      valve.setOutletPressure(pressureBara, "bara");
      valve.setPercentValveOpening(opening);
      valve.setFailSafePosition(failPosition);
      valve.setStrokeTime(design.isolationStrokeSeconds);
      valve.setAllowChoked(true);
      valve.setPhysicalStepIdempotencyEnabled(true);
      return valve;
    }

    /**
     * Creates a finite vertical vessel with explicit geometric assumptions.
     *
     * @param name actual vessel tag
     * @param inlet actual incoming stream
     * @return native separator
     */
    private Separator vessel(String name, StreamInterface inlet) {
      Separator vessel = new Separator(name, inlet);
      vessel.setOrientation("vertical");
      boolean suction = "30-V-100".equals(name);
      vessel.getMechanicalDesign().setInnerDiameter(suction ? design.suctionDiameterM : design.dischargeDiameterM);
      vessel.getMechanicalDesign().setTantanLength(suction ? design.suctionLengthM : design.dischargeLengthM);
      vessel.getMechanicalDesign().setDesign();
      return vessel;
    }

    /**
     * Creates a liquid drain to an explicit 10 bara battery limit.
     *
     * @param name actual valve tag
     * @param inlet vessel liquid outlet
     * @return native valve
     */
    private ThrottlingValve drain(String name, StreamInterface inlet) {
      ThrottlingValve valve = new ThrottlingValve(name, inlet);
      valve.setOutletPressure(10.0, "bara");
      valve.setPercentValveOpening(50.0);
      valve.setPhysicalStepIdempotencyEnabled(true);
      valve.setAllowChoked(true);
      return valve;
    }

    /** Installs a declared synthetic fan-law map with below-surge points inside its geometric lookup domain. */
    private void installSyntheticMap() {
      double[] speeds = {100.0, 1000.0, 3000.0, 5000.0, 7000.0, 8500.0, 10000.0, MAXIMUM_SPEED_RPM};
      double[] flowFactors = {0.01, 0.20, 0.38, 0.60, 0.80, 1.0, 1.20, 1.42};
      double[] headFactors = {1.19998, 1.192, 1.17112, 1.128, 1.072, 1.0, 0.912, 0.79672};
      double[][] flows = new double[speeds.length][flowFactors.length];
      double[][] heads = new double[speeds.length][flowFactors.length];
      double[][] efficiencies = new double[speeds.length][flowFactors.length];
      double[] surgeFlows = new double[speeds.length];
      double[] surgeHeads = new double[speeds.length];
      for (int i = 0; i < speeds.length; i++) {
        double ratio = speeds[i] / 10000.0;
        for (int j = 0; j < flowFactors.length; j++) {
          flows[i][j] = referenceFlowM3PerHour * ratio * flowFactors[j];
          heads[i][j] = referenceHeadKjPerKg * ratio * ratio * headFactors[j];
          efficiencies[i][j] = 80.0;
        }
        surgeFlows[i] = referenceFlowM3PerHour * ratio * 0.70;
        surgeHeads[i] = referenceHeadKjPerKg * ratio * ratio * 1.102;
      }
      CompressorChart chart = new CompressorChart();
      chart.setCurves(new double[] {compressor.getInletStream().getFluid().getMolarMass()}, speeds, flows, heads,
          efficiencies);
      chart.setHeadUnit("kJ/kg");
      chart.setUseCompressorChart(true);
      chart.setSurgeCurve(new SafeSplineSurgeCurve(surgeFlows, surgeHeads));
      compressor.setCompressorChart(chart);
    }

    /**
     * Registers an actual held absolute-pressure instrument.
     *
     * @param name actual tag
     * @param stream actual source
     */
    private void pressure(String name, StreamInterface stream) {
      PressureTransmitter measurement = new PressureTransmitter(name, stream);
      measurement.setUnit("bara");
      measurement.setTransientSamplingEnabled(true);
      process.add(measurement);
    }

    /**
     * Registers an actual held temperature instrument.
     *
     * @param name actual tag
     * @param stream actual source
     */
    private void temperature(String name, StreamInterface stream) {
      TemperatureTransmitter measurement = new TemperatureTransmitter(name, stream);
      measurement.setUnit("K");
      measurement.setTransientSamplingEnabled(true);
      process.add(measurement);
    }

    /**
     * Registers an actual held flow instrument.
     *
     * @param name actual tag
     * @param stream actual source
     * @param unit explicit actual-volume or mass unit
     * @return registered instrument
     */
    private VolumeFlowTransmitter flow(String name, StreamInterface stream, String unit) {
      VolumeFlowTransmitter measurement = new VolumeFlowTransmitter(name, stream);
      measurement.setUnit(unit);
      measurement.setTransientSamplingEnabled(true);
      process.add(measurement);
      return measurement;
    }

    /**
     * Registers an actual held level instrument.
     *
     * @param name actual tag
     * @param vessel actual source
     * @return registered instrument
     */
    private LevelTransmitter level(String name, Separator vessel) {
      LevelTransmitter measurement = new LevelTransmitter(name, vessel);
      measurement.setTransientSamplingEnabled(true);
      process.add(measurement);
      return measurement;
    }

    /**
     * Attaches a native level PI loop to the actual drain valve.
     *
     * @param name controller tag
     * @param valve drain final element
     * @param measurement actual held input
     */
    private void levelController(String name, ThrottlingValve valve, LevelTransmitter measurement) {
      ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass(name);
      controller.setTransmitter(measurement);
      controller.setControllerSetPoint(design.levelSetPointFraction, "fraction");
      controller.setControllerParameters(1.0, 10.0, 0.0);
      controller.setReverseActing(false);
      controller.setOutputLimits(0.0, 100.0);
      valve.setController(controller);
      process.add(controller);
    }

    /** Installs actual high-pressure, hot-export, high-level and manual native protection functions. */
    private void installSafetyFunctions() {
      for (String type : Arrays.asList("PRESSURE", "TEMPERATURE", "LEVEL", "DISCHARGE_LEVEL", "MANUAL")) {
        ESDLogic finalElements = new ESDLogic("30-ESD-" + type);
        ParallelActionGroup group = new ParallelActionGroup(
            "Trip actual compressor, isolate feed and export, open ASV");
        group.addAction(new TripValveAction(inletValve));
        group.addAction(new TripValveAction(exportValve));
        group.addAction(new TripValveAction(antiSurgeValve));
        TripCompressorAction driverAction = new TripCompressorAction(compressor);
        driverActions.add(driverAction);
        group.addAction(driverAction);
        finalElements.addAction(group, 0.0);
        String sif = "30-SIF-" + type;
        ClosedLoopSafetyFunction.Builder builder = ClosedLoopSafetyFunction
            .builder(sif, sif, process, VotingPattern.ONE_OUT_OF_ONE, finalElements)
            .logicSolverDelaySeconds(TRIP_STAGE_DELAY_SECONDS);
        if ("PRESSURE".equals(type)) {
          builder.addChannel(SafetyFunctionChannel
              .highTripFromMeasurement(process.getMeasurementDevice("30-PT-102"), "bara", design.pressureTripBara)
              .responseDelaySeconds(TRIP_STAGE_DELAY_SECONDS).build());
        } else if ("TEMPERATURE".equals(type)) {
          builder.addChannel(SafetyFunctionChannel
              .highTripFromMeasurement(process.getMeasurementDevice("30-TT-103"), "K", design.temperatureTripK)
              .responseDelaySeconds(TRIP_STAGE_DELAY_SECONDS).build());
        } else if (type.contains("LEVEL")) {
          builder.addChannel(SafetyFunctionChannel
              .highTripFromMeasurement(process.getMeasurementDevice("LEVEL".equals(type) ? "30-LT-102" : "30-LT-103"),
                  "fraction", design.levelTripFraction)
              .responseDelaySeconds(TRIP_STAGE_DELAY_SECONDS).build());
        } else {
          builder.addChannel(SafetyFunctionChannel
              .manualTripFromPushButton((PushButton) process.getMeasurementDevice("30-HS-100")).build());
        }
        ClosedLoopSafetyFunction function = builder.build();
        function.activate();
        safetyFunctions.add(function);
      }
    }

    /**
     * Applies explicit case mechanical failures before frozen configured-copy inspection.
     *
     * @param definition declared physical test profile
     */
    public void applyFaultOverrides(CaseDefinition definition) {
      if (definition.profile == Profile.SLOW_RECYCLE) {
        antiSurgeValve.setOpeningTravelTime(5.0);
      }
      if (definition.profile == Profile.STUCK_RECYCLE || definition.profile == Profile.ASV_TRIP_FAILED) {
        antiSurgeValve.setActuatorAvailable(false);
      }
      if (definition.profile == Profile.ISOLATION_FAILED) {
        inletValve.setActuatorAvailable(false);
      }
      if (definition.profile == Profile.DRIVER_TRIP_FAILED) {
        for (TripCompressorAction action : driverActions) {
          action.setCommandAvailable(false);
        }
      }
    }

    /**
     * Applies the actual physical boundary change or a separately labeled field-signal test.
     *
     * @param definition declared case
     */
    private void initiate(CaseDefinition definition) {
      if (controlCase(definition.profile) && definition.profile != Profile.NORMAL) {
        double normalExportHeadBar = design.dischargePressureBara - design.exportPressureBara;
        exportValve.setOutletPressure(design.exportPressureBara + 2.0 * normalExportHeadBar, "bara");
      }
      if (definition.profile == Profile.FT_BIASED_HIGH) {
        ((MeasurementDeviceBaseClass) process.getMeasurementDevice("30-FT-100")).setFault(SensorFaultType.BIAS,
            referenceFlowM3PerHour);
      } else if (definition.profile == Profile.FT_FROZEN) {
        ((MeasurementDeviceBaseClass) process.getMeasurementDevice("30-FT-100"))
            .setFault(SensorFaultType.STUCK_AT_VALUE, referenceFlowM3PerHour);
      } else if (definition.profile == Profile.COOLING_LOSS) {
        aftercooler.setDynamicCoolingUtilityAvailable(false);
      } else if (definition.profile == Profile.PRESSURE_SIGNAL_HIGH) {
        ((MeasurementDeviceBaseClass) process.getMeasurementDevice("30-PT-102"))
            .setFault(SensorFaultType.STUCK_AT_VALUE, design.pressureTripBara + 2.0);
      } else if (definition.profile == Profile.DISCHARGE_LEVEL_SIGNAL_HIGH) {
        ((MeasurementDeviceBaseClass) process.getMeasurementDevice("30-LT-103"))
            .setFault(SensorFaultType.STUCK_AT_VALUE, 0.9);
      } else if (definition.profile == Profile.LEVEL_SIGNAL_HIGH) {
        ((MeasurementDeviceBaseClass) process.getMeasurementDevice("30-LT-102"))
            .setFault(SensorFaultType.STUCK_AT_VALUE, 0.9);
      } else if (definition.profile == Profile.BLOCKED_OUTLET) {
        exportValve.deEnergize();
      } else if (definition.profile == Profile.CONTROL_AIR_LOSS) {
        inletValve.deEnergize();
        exportValve.deEnergize();
        antiSurgeValve.deEnergize();
      } else if (!controlCase(definition.profile)) {
        ((PushButton) process.getMeasurementDevice("30-HS-100")).push();
      }
    }

    /**
     * Checks actual current inputs and stopped shaft before rearming bookkeeping; it issues no restart command.
     *
     * @return true only when pressure, cooled temperature, levels and manual demand are clear and shaft is stopped
     */
    public boolean resetPermitted() {
      return !((PushButton) process.getMeasurementDevice("30-HS-100")).isPushed()
          && process.getMeasurementDevice("30-PT-102").getMeasuredValue("bara") < design.pressureTripBara
          && process.getMeasurementDevice("30-TT-103").getMeasuredValue("K") < design.temperatureTripK
          && process.getMeasurementDevice("30-LT-102").getMeasuredValue("fraction") < design.levelTripFraction
          && process.getMeasurementDevice("30-LT-103").getMeasuredValue("fraction") < design.levelTripFraction
          && Double.isFinite(compressor.getSpeed()) && compressor.getSpeed() <= 1.0;
    }

    /**
     * Rearms native logic only after actual clear-input permissives; valve position and shaft speed are preserved.
     *
     * @return false while a demand persists, true after successful bookkeeping reset
     */
    public boolean resetProtection() {
      if (!resetPermitted()) {
        return false;
      }
      for (ClosedLoopSafetyFunction function : safetyFunctions) {
        function.reset();
        function.activate();
      }
      return true;
    }

    /**
     * Evaluates the declared steady design flow using the same actual equipment objects.
     *
     * @param id calculation identity
     */
    private void steady(UUID id) {
      if (dynamicsInitialized) {
        throw new IllegalStateException("Create or copy a pristine train for a new steady initialization");
      }
      for (int i = 0; i < 3; i++) {
        feed.run(id);
        inletValve.run(id);
        suctionMixer.run(id);
        suctionScrubber.run(id);
        compressor.run(id);
        dischargeCheckValve.run();
        aftercooler.run(id);
        dischargeScrubber.run(id);
        dischargeTee.run(id);
        exportValve.run(id);
        antiSurgeValve.run(id);
        suctionDrain.run(id);
        dischargeDrain.run(id);
      }
    }

    /** Initializes both finite inventories without reinitializing them on later calls. */
    public void initializeDynamics() {
      if (dynamicsInitialized) {
        return;
      }
      for (Separator vessel : Arrays.asList(suctionScrubber, dischargeScrubber)) {
        vessel.setLiquidLevel(
            vessel == suctionScrubber ? design.suctionInitialLevelFraction : design.dischargeInitialLevelFraction);
        vessel.setCalculateSteadyState(false);
        vessel.initializeTransientCalculation();
        vessel.setConservativeTransientEnergyIntegrationEnabled(true);
        vessel.setTransientEnergyBalanceTrackingEnabled(true);
      }
      for (ThrottlingValve valve : Arrays.asList(inletValve, exportValve, antiSurgeValve, suctionDrain, dischargeDrain,
          dischargeCheckValve)) {
        valve.setCalculateSteadyState(false);
        valve.setPhysicalStepIdempotencyEnabled(true);
      }
      aftercooler.setCalculateSteadyState(false);
      dynamicsInitialized = true;
    }

    /**
     * Solves actual compressor map pressure against the current finite discharge boundary.
     *
     * @param id physical-step identity shared by algebraic evaluations
     */
    private void solveCompressor(UUID id) {
      SystemInterface gas = suctionScrubber.getGasOutStream().getFluid();
      // A previous seated NRV may leave zero extensive throughput. Recover its valid intensive
      // composition before density/map queries; the converged root publishes the actual withdrawal.
      gas.setTotalNumberOfMoles(1.0);
      gas.initProperties();
      double ratio = compressor.getSpeed() / 10000.0;
      double density = gas.getDensity("kg/m3");
      double low = referenceFlowM3PerHour * ratio * 0.01 / 3600.0 * density;
      double high = referenceFlowM3PerHour * ratio * 1.42 / 3600.0 * density;
      if (compressor.getSpeed() < 100.0
          || (!tryPreviousCompressorFlow(low, high, id) && !solveBracketedCompressorFlow(low, high, id))) {
        publishNoForwardFlow(id);
        return;
      }
      forwardCompressorFlow = true;
      dischargeCheckValve.runTransient(0.0, id);
      aftercooler.run(id);
    }

    /**
     * Brackets the flow on the full synthetic map after startup or a failed local prediction. Bisection retains the
     * native mass-closure requirement if Newton steps stop making progress near the valve seat.
     *
     * @param low minimum map flow in kg/s
     * @param high maximum map flow in kg/s
     * @param id physical-step identifier
     * @return false when the compressor cannot sustain the minimum forward map flow
     */
    private boolean solveBracketedCompressorFlow(double low, double high, UUID id) {
      // Keep the native endpoint evaluation order: a seated valve retains the compressor's last
      // diagnostic power, separately from the zero work applied to the fluid.
      double lowResidual = compressorDemandResidual(low, id);
      double highResidual = compressorDemandResidual(high, id);
      if (lowResidual < 0.0) {
        return false;
      }
      if (highResidual > 0.0) {
        throw new IllegalStateException("Compressor flow lies above the declared synthetic map domain");
      }
      double trial = lastCompressorMassFlow;
      if (!(trial > low && trial < high)) {
        trial = (low + high) * 0.5;
      }
      double residual = Double.NaN;
      double slope = Double.NaN;
      for (int iteration = 1; iteration <= MAX_BRACKET_ITERATIONS; iteration++) {
        residual = compressorDemandResidual(trial, id);
        if (Math.abs(residual) <= FLOW_CLOSURE_TOLERANCE_KG_S) {
          recordCompressorFlow(trial, residual, slope, iteration);
          return true;
        }
        if (residual > 0.0) {
          low = trial;
        } else {
          high = trial;
        }
        double next = Double.NaN;
        if (iteration <= MAX_NEWTON_ITERATIONS) {
          double increment = Math.max(1.0e-7, Math.abs(trial) * 1.0e-5);
          double nearby = residual > 0.0 ? Math.min(high, trial + increment) : Math.max(low, trial - increment);
          if (Double.compare(nearby, trial) != 0) {
            slope = (compressorDemandResidual(nearby, id) - residual) / (nearby - trial);
            next = trial - residual / slope;
          }
        }
        if (!(next > low && next < high)) {
          next = (low + high) * 0.5;
        }
        if (Double.compare(next, trial) == 0 || !Double.isFinite(residual)) {
          break;
        }
        trial = next;
      }
      throw new IllegalStateException("Native compressor/NRV root failed at t=" + process.getTime() + " s: residual="
          + residual + " kg/s, receiver=" + dischargeScrubber.getPressure() + " bara, speed=" + compressor.getSpeed()
          + " rpm");
    }

    /**
     * Tries the previous local flow slope on the current map and receiver state. Each trial uses the connected
     * equipment. A failed prediction falls back to the full bracket before any inventory advances.
     *
     * @param low minimum map flow in kg/s
     * @param high maximum map flow in kg/s
     * @param id physical-step identifier
     * @return true if the current native capacity closes at the published trial
     */
    private boolean tryPreviousCompressorFlow(double low, double high, UUID id) {
      double trial = lastCompressorMassFlow;
      double slope = lastFlowResidualSlope;
      if (!(trial > low && trial < high && slope < 0.0 && Double.isFinite(slope))) {
        return false;
      }
      double previousTrial = trial;
      double previousResidual = Double.POSITIVE_INFINITY;
      for (int iteration = 1; iteration <= MAX_SECANT_ITERATIONS; iteration++) {
        double residual = compressorDemandResidual(trial, id);
        if (!dischargeCheckValve.isOpen() || !(Math.abs(residual) < Math.abs(previousResidual))) {
          return false;
        }
        if (iteration > 1) {
          slope = (residual - previousResidual) / (trial - previousTrial);
        }
        if (Math.abs(residual) <= FLOW_CLOSURE_TOLERANCE_KG_S) {
          recordCompressorFlow(trial, residual, slope, iteration);
          return true;
        }
        double next = trial - residual / slope;
        if (!(next > low && next < high) || Double.compare(next, trial) == 0) {
          return false;
        }
        previousTrial = trial;
        previousResidual = residual;
        trial = next;
      }
      return false;
    }

    /**
     * Records the current native operating point and a slope hint for the next solve.
     *
     * @param flow accepted mass flow in kg/s
     * @param residual valve capacity minus mass flow in kg/s
     * @param slope local residual derivative with respect to mass flow
     * @param iterations iterations in the successful search
     */
    private void recordCompressorFlow(double flow, double residual, double slope, int iterations) {
      lastCompressorMassFlow = flow;
      compressorFlowResidualKgPerSecond = residual;
      lastFlowResidualSlope = slope;
      lastRootIterations = iterations;
    }

    /**
     * Performs one actual native chart evaluation at an intensive-state-preserving flow scale.
     *
     * @param massFlowKgPerSecond candidate actual compressor mass flow
     * @param id physical-step identity
     * @return native NRV mass capacity minus candidate flow in kg/s
     */
    private double compressorDemandResidual(double massFlowKgPerSecond, UUID id) {
      scaleMolar(compressor.getInletStream(), massFlowKgPerSecond);
      compressor.run(id);
      dischargeCheckValve.setOutletPressure(dischargeScrubber.getPressure(), "bara");
      compressor.getOutletStream().getFluid().initProperties();
      return dischargeCheckValve.calculateMolarFlow() * compressor.getOutletStream().getFluid().getMolarMass()
          - massFlowKgPerSecond;
    }

    /**
     * Publishes a physical no-forward-flow boundary when the native map cannot overcome receiver pressure.
     *
     * @param id physical-step identity
     */
    private void publishNoForwardFlow(UUID id) {
      forwardCompressorFlow = false;
      lastRootIterations = 0;
      lastFlowResidualSlope = 0.0;
      lastCompressorMassFlow = 0.0;
      compressorFlowResidualKgPerSecond = Double.NaN;
      scaleMolar(compressor.getInletStream(), 0.0);
      compressor.run(id);
      dischargeCheckValve.setOutletPressure(dischargeScrubber.getPressure(), "bara");
      dischargeCheckValve.runTransient(0.0, id);
      aftercooler.run(id);
    }

    /**
     * Limits the pressure-driven drain to the beginning-of-step liquid inventory. A dry vessel can retain a liquid-port
     * composition for restart. That intensive state cannot supply a liquid withdrawal.
     *
     * @param vessel finite source inventory
     * @param drain level-controlled outlet
     * @param dt physical step in seconds
     * @param id physical-step identifier
     */
    private void advanceDrain(Separator vessel, ThrottlingValve drain, double dt, UUID id) {
      SystemInterface inventory = vessel.getThermoSystem();
      double liquidMoles = 0.0;
      if (inventory.hasPhaseType("oil")) {
        liquidMoles += inventory.getPhase("oil").getNumberOfMolesInPhase();
      }
      if (inventory.hasPhaseType("aqueous")) {
        liquidMoles += inventory.getPhase("aqueous").getNumberOfMolesInPhase();
      }
      StreamInterface port = vessel.getLiquidOutStream();
      if (liquidMoles > 0.0 && port.getMolarRate() == 0.0) {
        port.setThermoSystemFromPhase(inventory, "liquid");
      }
      drain.runTransient(dt, id);
      double acceptedMolesPerSecond = Math.min(drain.getOutletStream().getMolarRate(), liquidMoles / dt);
      port.getFluid().setTotalNumberOfMoles(acceptedMolesPerSecond);
      drain.getOutletStream().getFluid().setTotalNumberOfMoles(acceptedMolesPerSecond);
    }

    /**
     * Advances one explicitly ordered native fixed step and retains the consumed boundary before inventory changes.
     *
     * @param dt physical timestep in seconds
     * @param id unique physical-step identity
     */
    private void advance(double dt, UUID id) {
      if (!Double.isFinite(dt) || dt <= 0.0 || id == null) {
        throw new IllegalArgumentException("A finite positive dt and physical UUID are required");
      }
      if (id.equals(lastStepId)) {
        return;
      }
      initializeDynamics();
      process.setTimeStep(dt);
      process.increaseTime(dt);
      if (process.getEventScheduler() != null) {
        process.getEventScheduler().fireDueEvents(process.getTime());
      }
      for (MeasurementDeviceInterface measurement : process.getMeasurementDevices()) {
        if (measurement instanceof CompressorSurgeMarginMeasurement) {
          ((CompressorSurgeMarginMeasurement) measurement).sampleTransient(dt, id, forwardCompressorFlow);
        } else if (measurement instanceof TransientMeasurementDevice) {
          ((TransientMeasurementDevice) measurement).sampleTransient(dt, id);
        }
      }
      for (ClosedLoopSafetyFunction function : safetyFunctions) {
        function.execute(dt);
      }
      if (compressor.getOperatingState() == CompressorState.SHUTDOWN) {
        compressor.updateDynamicState(dt);
      } else if (compressor.getOperatingState() == CompressorState.RUNNING && inletValve.isEnergized()) {
        compressor.runController(dt, id);
      }
      feed.run(id);
      inletValve.getOutletStream().setPressure(suctionScrubber.getPressure(), "bara");
      inletValve.runTransient(dt, id);
      antiSurgeValve.runTransient(dt, id);
      exportValve.runTransient(dt, id);
      advanceDrain(suctionScrubber, suctionDrain, dt, id);
      advanceDrain(dischargeScrubber, dischargeDrain, dt, id);
      dischargeTee.getInletStream().getFluid().initProperties();
      for (int i = 0; i < 2; i++) {
        StreamInterface branch = dischargeTee.getSplitStream(i);
        branch.setFluid(dischargeScrubber.getGasOutStream().getFluid().clone());
        branch.getFluid().setTotalNumberOfMoles(1.0);
      }
      antiSurgeValve.getOutletStream().setPressure(suctionScrubber.getPressure(), "bara");
      antiSurgeValve.runTransient(0.0, id);
      exportValve.runTransient(0.0, id);
      double outletMoles = exportValve.getOutletStream().getFluid().getTotalNumberOfMoles()
          + antiSurgeValve.getOutletStream().getFluid().getTotalNumberOfMoles();
      dischargeScrubber.getGasOutStream().getFluid().setTotalNumberOfMoles(outletMoles);
      solveCompressor(id);
      aftercooler.runTransient(dt, id);
      suctionMixer.run(id);
      Map<String, Object> boundary = new LinkedHashMap<String, Object>();
      boolean fluidWorkApplicable = forwardCompressorFlow && lastCompressorMassFlow > 0.0;
      boundary.put("compressorNativePowerDiagnosticW", compressor.getPower());
      boundary.put("compressorNativeInletEnthalpyReferenceW", compressor.inletEnthalpy);
      boundary.put("compressorNativeDutyReferenceW", compressor.dH);
      boundary.put("compressorPowerConsumedW", fluidWorkApplicable ? compressor.getPower() : 0.0);
      boundary.put("compressorFluidWorkApplicable", fluidWorkApplicable);
      boundary.put("compressorFluidWorkReason", fluidWorkApplicable ? "NATIVE_FORWARD_GAS_ENTHALPY_RISE"
          : "ZERO_FORWARD_MASS_NO_FLUID_WORK_MODEL; ROTOR_CHURNING_AND_REVERSE_FLOW_UNMODELLED");
      boundary.put("compressorInlet", stream(compressor.getInletStream()));
      boundary.put("compressorOutlet", stream(compressor.getOutletStream()));
      boundary.put("coolerOutlet", stream(aftercooler.getOutletStream()));
      boundary.put("suctionBefore", inventory(suctionScrubber));
      boundary.put("dischargeBefore", inventory(dischargeScrubber));
      boundary.put("suctionInlet", stream(suctionMixer.getOutletStream()));
      boundary.put("suctionGasOutlet", stream(suctionScrubber.getGasOutStream()));
      boundary.put("suctionLiquidOutlet", stream(suctionDrain.getOutletStream()));
      boundary.put("dischargeInlet", stream(aftercooler.getOutletStream()));
      boundary.put("dischargeGasOutlet", stream(dischargeScrubber.getGasOutStream()));
      boundary.put("dischargeLiquidOutlet", stream(dischargeDrain.getOutletStream()));
      boundary.put("feed", stream(inletValve.getOutletStream()));
      boundary.put("recycle", stream(antiSurgeValve.getOutletStream()));
      boundary.put("export", stream(exportValve.getOutletStream()));
      suctionScrubber.runTransient(dt, id);
      dischargeScrubber.runTransient(dt, id);
      consumedLedger(boundary, "suction", suctionScrubber.getLastTransientEnergyBalanceReport());
      consumedLedger(boundary, "discharge", dischargeScrubber.getLastTransientEnergyBalanceReport());
      boundary.put("suctionAfter", inventory(suctionScrubber));
      boundary.put("dischargeAfter", inventory(dischargeScrubber));
      lastBoundary = boundary;
      solveCompressor(id);
      lastStepId = id;
      process.setCalculationIdentifier(id);
      if (process.isMeasurementHistoryRecordingEnabled()) {
        samples.add(Collections.unmodifiableMap(snapshot()));
      }
    }

    /**
     * Returns a detached copy of the governed design assumptions.
     *
     * @return copied design
     */
    public Design getDesign() {
      return copyDesign(design);
    }

    /** @return actual native process, preserving the equipment and instrumentation identity graph */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ProcessSystem getProcess() {
      return process;
    }

    /** @return actual source stream */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Stream getFeed() {
      return feed;
    }

    /** @return actual feed isolation valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ESDValve getInletValve() {
      return inletValve;
    }

    /** @return actual suction mixer with actual cold-recycle inlet */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Mixer getSuctionMixer() {
      return suctionMixer;
    }

    /** @return finite suction scrubber */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Separator getSuctionScrubber() {
      return suctionScrubber;
    }

    /** @return actual chart compressor */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Compressor getCompressor() {
      return compressor;
    }

    /** @return actual algebraic aftercooler */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Cooler getAftercooler() {
      return aftercooler;
    }

    /** @return actual native non-return valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public CheckValve getDischargeCheckValve() {
      return dischargeCheckValve;
    }

    /** @return finite discharge separator and gas receiver */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Separator getDischargeScrubber() {
      return dischargeScrubber;
    }

    /** @return actual native two-outlet tee */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public Splitter getDischargeTee() {
      return dischargeTee;
    }

    /** @return actual export valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ESDValve getExportValve() {
      return exportValve;
    }

    /** @return actual fail-open recycle valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ESDValve getAntiSurgeValve() {
      return antiSurgeValve;
    }

    /** @return actual suction drain valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ThrottlingValve getSuctionDrain() {
      return suctionDrain;
    }

    /** @return actual discharge drain valve */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ThrottlingValve getDischargeDrain() {
      return dischargeDrain;
    }

    /** @return actual anti-surge controller */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public AntiSurgeController getAntiSurgeController() {
      return antiSurgeController;
    }

    /**
     * Returns the actual BPCS temperature controller manipulating the embedded native cooling utility opening.
     *
     * @return actual native controller
     */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ControllerDeviceBaseClass getCoolerTemperatureController() {
      return coolerTemperatureController;
    }

    /**
     * Returns the actual BPCS discharge-pressure controller manipulating native compressor speed.
     *
     * @return actual native controller
     */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public ControllerDeviceBaseClass getCapacityPressureController() {
      return capacityPressureController;
    }

    /** @return actual held calculated-margin channel consuming the actual inlet FT */
    @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Native train accessors preserve live equipment, instrument and control identities for configuration and execution")
    public CompressorSurgeMarginMeasurement getSurgeMeasurement() {
      return surgeMeasurement;
    }

    /** @return actual registered measurement objects */
    public List<MeasurementDeviceInterface> getMeasurements() {
      return process.getMeasurementDevices();
    }

    /** @return actual registered controller objects */
    public List<ControllerDeviceInterface> getControllers() {
      return process.getControllerDevices();
    }

    /** @return actual native protection functions */
    public List<ClosedLoopSafetyFunction> getSafetyFunctions() {
      return Collections.unmodifiableList(safetyFunctions);
    }

    /** @return actual native compressor shutdown actions */
    public List<TripCompressorAction> getDriverActions() {
      return Collections.unmodifiableList(driverActions);
    }

    /** @return consumed flux and inventory evidence for the last physical step */
    public Map<String, Object> getLastBoundary() {
      return Collections.unmodifiableMap(lastBoundary);
    }

    /**
     * Checks physical-flow, main-map and surge-reference domains before protection-margin credit.
     *
     * @return true only inside both declared synthetic domains with positive forward flow
     */
    private boolean gasCvApplicable() {
      for (ThrottlingValve valve : Arrays.asList(inletValve, dischargeCheckValve, antiSurgeValve, exportValve)) {
        if (!singleGas(valve.getInletStream().getFluid())) {
          return false;
        }
      }
      return true;
    }

    /**
     * Checks physical-flow, main-map and surge-reference domains before protection-margin credit.
     *
     * @return true only inside both declared synthetic domains with positive forward flow
     */
    private boolean physicalMarginQualified() {
      if (!forwardCompressorFlow || !surgeMeasurement.hasTransientSample(lastStepId)
          || !surgeMeasurement.isLastReferenceWithinMap() || compressor.isChartExtrapolated()
          || !compressor.getCompressorChart().getSurgeCurve().isActive()) {
        return false;
      }
      double[] heads = ((SafeSplineSurgeCurve) compressor.getCompressorChart().getSurgeCurve()).getSortedHead();
      double actual = compressor.getPolytropicFluidHead();
      return heads.length >= 2 && Double.isFinite(actual) && actual >= heads[0] && actual <= heads[heads.length - 1];
    }

    /**
     * Creates an identity-preserving native deep copy, including all source/controller references.
     *
     * @return independently mutable train
     */
    public Train copy() {
      return ((TrainProcess) process.copy()).owner;
    }

    /**
     * Captures actual current values without advancing any equipment or controller.
     *
     * @return scalar and source-backed configuration evidence
     */
    public Map<String, Object> snapshot() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("timeSeconds", process.getTime());
      result.put("physicalStepId", lastStepId == null ? null : lastStepId.toString());
      result.put("suctionPressureBara", suctionScrubber.getPressure());
      result.put("dischargePressureBara", dischargeScrubber.getPressure());
      result.put("suctionLevelFraction", suctionScrubber.getLiquidLevel());
      result.put("dischargeLevelFraction", dischargeScrubber.getLiquidLevel());
      result.put("coolerOutletTemperatureK", aftercooler.getOutletStream().getTemperature("K"));
      result.put("coolerUtilityOpeningPercent", aftercooler.getCoolingValveOpening());
      result.put("coolerUtilityAvailable", aftercooler.isDynamicCoolingUtilityAvailable());
      result.put("speedRpm", compressor.getSpeed());
      result.put("capacitySpeedCommandRpm", capacityPressureController.getResponse());
      result.put("compressorState", compressor.getOperatingState().name());
      result.put("forwardCompressorFlow", forwardCompressorFlow);
      result.put("marginApplicable",
          forwardCompressorFlow && compressor.getOperatingState() == CompressorState.RUNNING);
      result.put("rootIterations", lastRootIterations);
      result.put("compressorMassFlowKgS", lastCompressorMassFlow);
      result.put("compressorFlowM3Hr", forwardCompressorFlow ? compressor.getInletStream().getFlowRate("m3/hr") : 0.0);
      result.put("compressorHeadKjKg", compressor.getPolytropicFluidHead());
      result.put("compressorNativePowerW", compressor.getPower());
      result.put("compressorFlowClosureResidualKgS",
          Double.isFinite(compressorFlowResidualKgPerSecond) ? compressorFlowResidualKgPerSecond : null);
      Double rawMargin = forwardCompressorFlow ? compressor.getDistanceToSurge() : null;
      result.put("rawMargin", rawMargin);
      boolean qualified = physicalMarginQualified();
      result.put("validatedMargin", qualified ? rawMargin : null);
      String marginReason = qualified ? "INSIDE_DECLARED_SYNTHETIC_DOMAINS"
          : "NO_FORWARD_FLOW_OR_OUTSIDE_DECLARED_MAP_DOMAIN";
      if (forwardCompressorFlow && !surgeMeasurement.hasTransientSample(lastStepId)) {
        marginReason = surgeMeasurement.hasNoForwardFlowScan(lastStepId) ? "NO_FORWARD_FLOW_AT_CONTROL_SCAN"
            : "NO_CURRENT_MARGIN_SAMPLE";
      }
      result.put("marginValidityReason", marginReason);
      result.put("chartExtrapolated", forwardCompressorFlow ? compressor.isChartExtrapolated() : null);
      result.put("inletValveOpeningPercent", inletValve.getPercentValveOpening());
      result.put("exportValveOpeningPercent", exportValve.getPercentValveOpening());
      result.put("suctionDrainOpeningPercent", suctionDrain.getPercentValveOpening());
      result.put("dischargeDrainOpeningPercent", dischargeDrain.getPercentValveOpening());
      result.put("asvOpeningPercent", antiSurgeValve.getPercentValveOpening());
      result.put("asvCommandPercent", antiSurgeValve.getTargetPercentValveOpening());
      result.put("asvCvUs", antiSurgeValve.getCv());
      result.put("recycleMassFlowKgS", antiSurgeValve.getOutletStream().getFlowRate("kg/sec"));
      result.put("exportMassFlowKgS", exportValve.getOutletStream().getFlowRate("kg/sec"));
      result.put("checkValveOpen", dischargeCheckValve.isOpen());
      result.put("boundary", lastBoundary);
      result.put("gasCvApplicable", gasCvApplicable());
      result.put("gasCvApplicabilityReason",
          gasCvApplicable() ? "SINGLE_GAS_NATIVE_INLETS" : "HOLD_MIXED_PHASE_GAS_CV");
      Map<String, Object> valveInlets = new LinkedHashMap<String, Object>();
      for (ThrottlingValve valve : Arrays.asList(inletValve, dischargeCheckValve, antiSurgeValve, exportValve,
          suctionDrain, dischargeDrain)) {
        valveInlets.put(valve.getName(), stream(valve.getInletStream()));
      }
      result.put("valveInlets", valveInlets);
      result.put("surgeReferenceAtSample", surgeMeasurement.getLastReferenceEvidence());
      Map<String, Object> measurements = new LinkedHashMap<String, Object>();
      for (MeasurementDeviceInterface measurement : process.getMeasurementDevices()) {
        if (measurement instanceof TransientMeasurementDevice && lastStepId != null
            && ((TransientMeasurementDevice) measurement).hasTransientSample(lastStepId)) {
          measurements.put(measurement.getName(),
              ((TransientMeasurementDevice) measurement).getTransientSample(measurement.getUnit()));
        } else if (measurement instanceof CompressorSurgeMarginMeasurement) {
          measurements.put(measurement.getName(), null);
        } else {
          measurements.put(measurement.getName(), measurement.getMeasuredValue());
        }
      }
      result.put("measurements", measurements);
      Map<String, Object> functions = new LinkedHashMap<String, Object>();
      for (ClosedLoopSafetyFunction function : safetyFunctions) {
        functions.put(function.getName(), function.getState().name());
      }
      result.put("safetyFunctions", functions);
      return jsonSafe(result);
    }
  }

  /**
   * Native process subtype with a deliberately fixed execution order for this cyclic finite-volume template.
   *
   * <p>
   * All actual physical units remain registered for ordinary engineering lookup and P&amp;ID projection. Generic
   * adaptive/parallel execution and addition of unrelated equipment are outside this template contract.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class TrainProcess extends ProcessSystem {
    private static final long serialVersionUID = 1L;
    private final Train owner;

    /**
     * Binds this process to its actual owned train graph.
     *
     * @param owner owned physical train
     */
    private TrainProcess(Train owner) {
      this.owner = owner;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void run(UUID id) {
      owner.steady(id);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void runTransient(double dt, UUID id) {
      owner.advance(dt, id);
    }
  }

  /**
   * Copies design scalars so external setter calls cannot silently modify an existing train.
   *
   * @param source input design
   * @return copied design
   */
  private static Design copyDesign(Design source) {
    if (source == null) {
      throw new IllegalArgumentException("Design is required");
    }
    Design result = new Design();
    result.composition.clear();
    result.composition.putAll(source.composition);
    result.suctionDiameterM = source.suctionDiameterM;
    result.suctionLengthM = source.suctionLengthM;
    result.dischargeDiameterM = source.dischargeDiameterM;
    result.dischargeLengthM = source.dischargeLengthM;
    result.suctionInitialLevelFraction = source.suctionInitialLevelFraction;
    result.dischargeInitialLevelFraction = source.dischargeInitialLevelFraction;
    result.feedFlowKgPerSecond = source.feedFlowKgPerSecond;
    result.feedPressureBara = source.feedPressureBara;
    result.suctionPressureBara = source.suctionPressureBara;
    result.dischargePressureBara = source.dischargePressureBara;
    result.exportPressureBara = source.exportPressureBara;
    result.feedTemperatureK = source.feedTemperatureK;
    result.coolerTemperatureK = source.coolerTemperatureK;
    result.coolingMediumTemperatureK = source.coolingMediumTemperatureK;
    result.coolerActuatorTimeConstantSeconds = source.coolerActuatorTimeConstantSeconds;
    result.coolerThermalTimeConstantSeconds = source.coolerThermalTimeConstantSeconds;
    result.antiSurgeCv = source.antiSurgeCv;
    result.antiSurgeOpeningSeconds = source.antiSurgeOpeningSeconds;
    result.antiSurgeClosingSeconds = source.antiSurgeClosingSeconds;
    result.isolationStrokeSeconds = source.isolationStrokeSeconds;
    result.surgeMarginSetPoint = source.surgeMarginSetPoint;
    result.antiSurgeProportionalGain = source.antiSurgeProportionalGain;
    result.antiSurgeIntegralTimeSeconds = source.antiSurgeIntegralTimeSeconds;
    result.capacityPressureGainRpmPerBar = source.capacityPressureGainRpmPerBar;
    result.capacityPressureIntegralTimeSeconds = source.capacityPressureIntegralTimeSeconds;
    result.driverRampRpmPerSecond = source.driverRampRpmPerSecond;
    result.pressureTripBara = source.pressureTripBara;
    result.temperatureTripK = source.temperatureTripK;
    result.levelTripFraction = source.levelTripFraction;
    result.levelSetPointFraction = source.levelSetPointFraction;
    result.metricPressureToleranceBar = source.metricPressureToleranceBar;
    result.metricTemperatureToleranceK = source.metricTemperatureToleranceK;
    result.metricLevelToleranceFraction = source.metricLevelToleranceFraction;
    result.metricSettlingHoldSeconds = source.metricSettlingHoldSeconds;
    return result;
  }

  /**
   * Calculates declared control and safeguarding metrics from the actual accepted-step samples.
   *
   * <p>
   * The result deliberately distinguishes routed export and recycle mass from relief or disposal load. The synthetic
   * train has no connected PSV, blowdown valve or flare model, so those quantities remain not evaluated rather than
   * being reported as zero.
   * </p>
   *
   * @param samples actual accepted-step samples
   * @param train actual configured train retaining governed policy and native SIF timings
   * @param definition initiating-event timing
   * @param pressureEnvelope declared discharge limits used by the native acceptance criterion
   * @return strict structured metric evidence
   */
  private static Map<String, Object> performanceMetrics(List<Map<String, Object>> samples, Train train,
      CaseDefinition definition, CompressorAutomationAcceptancePolicy.CriterionPolicy pressureEnvelope) {
    Design design = train.design;
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    Map<String, Object> policy = new LinkedHashMap<String, Object>();
    policy.put("pressureSetPointBara", design.dischargePressureBara);
    policy.put("pressureToleranceBar", design.metricPressureToleranceBar);
    Double lowerPressureBara = pressureEnvelope.getLowerLimit();
    Double upperPressureBara = pressureEnvelope.getUpperLimit();
    policy.put("minimumDischargePressureBara", lowerPressureBara);
    policy.put("maximumDischargePressureBara", upperPressureBara);
    policy.put("temperatureSetPointK", design.coolerTemperatureK);
    policy.put("temperatureToleranceK", design.metricTemperatureToleranceK);
    policy.put("levelSetPointFraction", design.levelSetPointFraction);
    policy.put("levelToleranceFraction", design.metricLevelToleranceFraction);
    policy.put("minimumSettlingHoldSeconds", design.metricSettlingHoldSeconds);
    policy.put("eventSeconds", definition.eventSeconds);
    result.put("policy", policy);
    result.put("dischargePressure", controlMetric(samples, "dischargePressureBara", design.dischargePressureBara,
        design.metricPressureToleranceBar, definition.eventSeconds, design.metricSettlingHoldSeconds, "bar", "bar_s"));
    result.put("coolerOutletTemperature", controlMetric(samples, "coolerOutletTemperatureK", design.coolerTemperatureK,
        design.metricTemperatureToleranceK, definition.eventSeconds, design.metricSettlingHoldSeconds, "K", "K_s"));
    result.put("suctionLevel",
        controlMetric(samples, "suctionLevelFraction", design.levelSetPointFraction,
            design.metricLevelToleranceFraction, definition.eventSeconds, design.metricSettlingHoldSeconds, "fraction",
            "fraction_s"));
    result.put("dischargeLevel",
        controlMetric(samples, "dischargeLevelFraction", design.levelSetPointFraction,
            design.metricLevelToleranceFraction, definition.eventSeconds, design.metricSettlingHoldSeconds, "fraction",
            "fraction_s"));

    double peakPressure = Double.NEGATIVE_INFINITY;
    double minimumTemperature = Double.POSITIVE_INFINITY;
    double peakSuctionLevel = Double.NEGATIVE_INFINITY;
    double peakDischargeLevel = Double.NEGATIVE_INFINITY;
    int sampledConstraintViolations = 0;
    for (Map<String, Object> sample : samples) {
      double time = number(sample, "timeSeconds");
      if (time + 1.0e-12 < definition.eventSeconds) {
        continue;
      }
      double pressure = number(sample, "dischargePressureBara");
      double temperature = number(sample, "coolerOutletTemperatureK");
      double suctionLevel = number(sample, "suctionLevelFraction");
      double dischargeLevel = number(sample, "dischargeLevelFraction");
      peakPressure = Math.max(peakPressure, pressure);
      minimumTemperature = Math.min(minimumTemperature, temperature);
      peakSuctionLevel = Math.max(peakSuctionLevel, suctionLevel);
      peakDischargeLevel = Math.max(peakDischargeLevel, dischargeLevel);
      boolean violated = (lowerPressureBara != null && pressure < lowerPressureBara)
          || (upperPressureBara != null && pressure > upperPressureBara) || temperature > design.temperatureTripK
          || suctionLevel > design.levelTripFraction || dischargeLevel > design.levelTripFraction;
      Object applicable = sample.get("marginApplicable");
      Object margin = sample.get("validatedMargin");
      if (Boolean.TRUE.equals(applicable) && margin instanceof Number && ((Number) margin).doubleValue() < 0.0) {
        violated = true;
      }
      if (violated) {
        sampledConstraintViolations++;
      }
    }
    Map<String, Object> safeguarding = new LinkedHashMap<String, Object>();
    safeguarding.put("peakDischargePressureBara", finiteOrNull(peakPressure));
    safeguarding.put("minimumCoolerOutletTemperatureK", finiteOrNull(minimumTemperature));
    safeguarding.put("peakSuctionLevelFraction", finiteOrNull(peakSuctionLevel));
    safeguarding.put("peakDischargeLevelFraction", finiteOrNull(peakDischargeLevel));
    safeguarding.put("sampledConstraintViolationCount", Integer.valueOf(sampledConstraintViolations));
    Double firstVote = null;
    Double firstActuation = null;
    for (ClosedLoopSafetyFunction function : train.safetyFunctions) {
      Map<String, Object> evidence = function.getDynamicSafetyScenarioEvidence();
      Object vote = evidence.get("firstVoteSeconds");
      Object actuation = evidence.get("finalElementActuationSeconds");
      if (vote instanceof Number) {
        double value = ((Number) vote).doubleValue();
        if (Double.isFinite(value) && (firstVote == null || value < firstVote.doubleValue())) {
          firstVote = Double.valueOf(value);
        }
      }
      if (actuation instanceof Number) {
        double value = ((Number) actuation).doubleValue();
        if (Double.isFinite(value) && (firstActuation == null || value < firstActuation.doubleValue())) {
          firstActuation = Double.valueOf(value);
        }
      }
    }
    safeguarding.put("firstVoteSeconds", firstVote);
    safeguarding.put("firstFinalElementActuationSeconds", firstActuation);
    safeguarding.put("detectionAfterEventSeconds", firstVote == null ? null
        : Double.valueOf(nonnegativeTiming(firstVote.doubleValue() - definition.eventSeconds)));
    safeguarding.put("detectionToActionSeconds", firstVote == null || firstActuation == null ? null
        : Double.valueOf(firstActuation.doubleValue() - firstVote.doubleValue()));
    safeguarding.put("sustainedSafeStateAfterEventSeconds",
        sustainedSafeState(samples, definition.eventSeconds, design.metricSettlingHoldSeconds));
    result.put("safeguarding", safeguarding);

    Map<String, Object> routing = new LinkedHashMap<String, Object>();
    routing.put("exportedMassAfterEventKg", integrate(samples, "exportMassFlowKgS", definition.eventSeconds));
    routing.put("recycledMassAfterEventKg", integrate(samples, "recycleMassFlowKgS", definition.eventSeconds));
    Map<String, Object> relief = new LinkedHashMap<String, Object>();
    relief.put("status", "NOT_EVALUATED");
    relief.put("connectedModel", Boolean.FALSE);
    relief.put("releasedMassKg", null);
    relief.put("disposalLoadKgPerSecond", null);
    relief.put("notEvaluatedQuantities", Arrays.asList("releasedMassKg", "disposalLoadKgPerSecond"));
    relief.put("reason", "NO_CONNECTED_PSV_BLOWDOWN_OR_FLARE_MODEL_IN_SYNTHETIC_TRAIN");
    routing.put("reliefAndDisposal", relief);
    result.put("routing", routing);
    return result;
  }

  /**
   * Calculates one scalar response metric without selecting undeclared tolerances.
   *
   * @param samples accepted-step samples
   * @param key scalar sample key
   * @param setPoint declared target
   * @param tolerance declared absolute settling band
   * @param eventSeconds initiating-event time
   * @param holdSeconds minimum evidence remaining after a settling candidate
   * @param valueUnit value and error unit
   * @param integralUnit absolute-error integral unit
   * @return metric map
   */
  private static Map<String, Object> controlMetric(List<Map<String, Object>> samples, String key, double setPoint,
      double tolerance, double eventSeconds, double holdSeconds, String valueUnit, String integralUnit) {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    double peak = Double.NEGATIVE_INFINITY;
    double minimum = Double.POSITIVE_INFINITY;
    double overshoot = 0.0;
    double undershoot = 0.0;
    double iae = 0.0;
    Double previousTime = null;
    Double previousError = null;
    for (Map<String, Object> sample : samples) {
      double time = number(sample, "timeSeconds");
      if (time + 1.0e-12 < eventSeconds) {
        continue;
      }
      double value = number(sample, key);
      double error = value - setPoint;
      peak = Math.max(peak, value);
      minimum = Math.min(minimum, value);
      overshoot = Math.max(overshoot, error);
      undershoot = Math.max(undershoot, -error);
      if (previousTime != null) {
        iae += (time - previousTime.doubleValue()) * (Math.abs(error) + Math.abs(previousError.doubleValue())) * 0.5;
      }
      previousTime = Double.valueOf(time);
      previousError = Double.valueOf(error);
    }
    result.put("setPoint", Double.valueOf(setPoint));
    result.put("tolerance", Double.valueOf(tolerance));
    result.put("valueUnit", valueUnit);
    result.put("integralAbsoluteErrorUnit", integralUnit);
    result.put("peak", finiteOrNull(peak));
    result.put("minimum", finiteOrNull(minimum));
    result.put("overshoot", Double.valueOf(overshoot));
    result.put("undershoot", Double.valueOf(undershoot));
    result.put("integralAbsoluteError", Double.valueOf(iae));
    Double settling = settlingTime(samples, key, setPoint, tolerance, eventSeconds, holdSeconds);
    result.put("settled", Boolean.valueOf(settling != null));
    result.put("settlingTimeAfterEventSeconds", settling);
    return result;
  }

  /**
   * Finds the first sampled point after which the response remains inside the declared band.
   *
   * @param samples accepted-step samples
   * @param key scalar sample key
   * @param setPoint declared target
   * @param tolerance declared absolute settling band
   * @param eventSeconds initiating-event time
   * @param holdSeconds minimum remaining evidence window
   * @return seconds after the event, or null when the response does not settle
   */
  private static Double settlingTime(List<Map<String, Object>> samples, String key, double setPoint, double tolerance,
      double eventSeconds, double holdSeconds) {
    if (samples.isEmpty()) {
      return null;
    }
    double finalTime = number(samples.get(samples.size() - 1), "timeSeconds");
    for (int i = 0; i < samples.size(); i++) {
      double candidateTime = number(samples.get(i), "timeSeconds");
      if (candidateTime + 1.0e-12 < eventSeconds || finalTime - candidateTime + 1.0e-12 < holdSeconds) {
        continue;
      }
      boolean settled = true;
      for (int j = i; j < samples.size(); j++) {
        if (Math.abs(number(samples.get(j), key) - setPoint) > tolerance) {
          settled = false;
          break;
        }
      }
      if (settled) {
        return Double.valueOf(nonnegativeTiming(candidateTime - eventSeconds));
      }
    }
    return null;
  }

  /**
   * Finds the first sustained sampled native shutdown state.
   *
   * @param samples accepted-step samples
   * @param eventSeconds initiating-event time
   * @param holdSeconds minimum remaining evidence window
   * @return seconds after the event, or null when the state is not achieved and held
   */
  private static Double sustainedSafeState(List<Map<String, Object>> samples, double eventSeconds, double holdSeconds) {
    if (samples.isEmpty()) {
      return null;
    }
    double finalTime = number(samples.get(samples.size() - 1), "timeSeconds");
    for (int i = 0; i < samples.size(); i++) {
      double candidateTime = number(samples.get(i), "timeSeconds");
      if (candidateTime + 1.0e-12 < eventSeconds || finalTime - candidateTime + 1.0e-12 < holdSeconds) {
        continue;
      }
      boolean held = true;
      for (int j = i; j < samples.size(); j++) {
        Map<String, Object> sample = samples.get(j);
        if (number(sample, "speedRpm") > 1.0 || number(sample, "inletValveOpeningPercent") > 0.1
            || number(sample, "exportValveOpeningPercent") > 0.1 || number(sample, "asvOpeningPercent") < 99.9) {
          held = false;
          break;
        }
      }
      if (held) {
        return Double.valueOf(nonnegativeTiming(candidateTime - eventSeconds));
      }
    }
    return null;
  }

  /**
   * Integrates one nonnegative routed mass-flow signal with the trapezoidal rule after the initiating event.
   *
   * @param samples accepted-step samples
   * @param key mass-flow sample key in kg/s
   * @param eventSeconds initiating-event time
   * @return routed mass in kg
   */
  private static double integrate(List<Map<String, Object>> samples, String key, double eventSeconds) {
    double total = 0.0;
    Double previousTime = null;
    Double previousValue = null;
    for (Map<String, Object> sample : samples) {
      double time = number(sample, "timeSeconds");
      if (time + 1.0e-12 < eventSeconds) {
        continue;
      }
      double value = number(sample, key);
      if (previousTime != null) {
        total += (time - previousTime.doubleValue()) * (value + previousValue.doubleValue()) * 0.5;
      }
      previousTime = Double.valueOf(time);
      previousValue = Double.valueOf(value);
    }
    return total;
  }

  /**
   * Reads a required finite scalar sample.
   *
   * @param sample source sample
   * @param key required key
   * @return finite numeric value
   */
  private static double number(Map<String, Object> sample, String key) {
    Object value = sample.get(key);
    if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
      throw new IllegalStateException("Finite quantitative sample '" + key + "' is required");
    }
    return ((Number) value).doubleValue();
  }

  /**
   * Retains a finite result or an explicit null when no applicable sample exists.
   *
   * @param value candidate value
   * @return boxed finite value or null
   */
  private static Double finiteOrNull(double value) {
    return Double.isFinite(value) ? Double.valueOf(value) : null;
  }

  /**
   * Removes only floating-point roundoff around an exact scheduled event boundary.
   *
   * @param value measured timing difference in seconds
   * @return zero within one picosecond of the exact boundary, otherwise the original value
   */
  private static double nonnegativeTiming(double value) {
    return value < 0.0 && value > -1.0e-12 ? 0.0 : value;
  }

  /**
   * Changes throughput while preserving a valid flashed intensive phase state.
   *
   * @param stream actual stream
   * @param massKgPerSecond actual physical mass rate in kg/s
   */
  private static void scaleMolar(StreamInterface stream, double massKgPerSecond) {
    stream.getFluid().setTotalNumberOfMoles(massKgPerSecond / stream.getFluid().getMolarMass());
  }

  /**
   * Captures a native consumed stream boundary in consistent SI units.
   *
   * @param source actual consumed source stream
   * @return raw boundary values
   */
  private static Map<String, Object> stream(StreamInterface source) {
    SystemInterface fluid = source.getFluid();
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("name", source.getName());
    result.put("pressureBara", source.getPressure("bara"));
    result.put("temperatureK", source.getTemperature("K"));
    result.put("massKgS", source.getFlowRate("kg/sec"));
    result.put("molesPerSecond", fluid.getTotalNumberOfMoles());
    result.put("rawCachedEnthalpyW", fluid.getEnthalpy());
    double initializedEnthalpy = 0.0;
    if (fluid.getTotalNumberOfMoles() > 0.0) {
      // Flow rescaling preserves intensive composition but does not refresh cached extensive H.
      // Match the native compressor initialization on a detached workspace, without changing
      // any consumed port, inventory, UUID, controller state or phase-equilibrium specification.
      SystemInterface initialized = fluid.clone();
      initialized.init(2);
      initializedEnthalpy = initialized.getEnthalpy();
    }
    result.put("enthalpyW", initializedEnthalpy);
    result.put("enthalpySource", "DETACHED_NATIVE_PROPERTY_INIT2; ZERO_MASS_HAS_ZERO_ENTHALPY_FLUX");
    result.put("phaseCount", fluid.getNumberOfPhases());
    List<Map<String, Object>> phases = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      Map<String, Object> phase = new LinkedHashMap<String, Object>();
      phase.put("type", fluid.getPhase(i).getType().name());
      phase.put("moleFraction", fluid.getPhase(i).getBeta());
      phases.add(phase);
    }
    result.put("phases", phases);
    result.put("singleGas", singleGas(fluid));
    Map<String, Double> components = new LinkedHashMap<String, Double>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      components.put(fluid.getComponent(i).getComponentName(), fluid.getComponent(i).getNumberOfmoles());
    }
    result.put("componentMolesPerSecond", components);
    return result;
  }

  /**
   * Checks the native phase applicability of positive-flow gas capacity calculations.
   *
   * @param fluid native inlet fluid
   * @return true for zero withdrawal or one actual gas phase
   */
  private static boolean singleGas(SystemInterface fluid) {
    return fluid.getTotalNumberOfMoles() <= 0.0
        || fluid.getNumberOfPhases() == 1 && "GAS".equals(fluid.getPhase(0).getType().name());
  }

  /**
   * Reconciles boundary enthalpy with the exact initialized rates consumed by the finite native update.
   *
   * @param boundary captured pre-consumption stream metadata
   * @param prefix vessel boundary prefix
   * @param report native accepted-step energy ledger
   */
  @SuppressWarnings("unchecked")
  private static void consumedLedger(Map<String, Object> boundary, String prefix,
      SeparatorTransientEnergyBalanceReport report) {
    String[] suffix = {"Inlet", "GasOutlet", "LiquidOutlet"};
    double[] enthalpy = {report.getInletEnthalpyRateW(), report.getGasOutletEnthalpyRateW(),
        report.getLiquidOutletEnthalpyRateW()};
    double[] moles = {report.getInletMolarRateMolPerSecond(), report.getGasOutletMolarRateMolPerSecond(),
        report.getLiquidOutletMolarRateMolPerSecond()};
    for (int i = 0; i < suffix.length; i++) {
      Map<String, Object> flux = (Map<String, Object>) boundary.get(prefix + suffix[i]);
      flux.put("initializedBoundaryEnthalpyW", flux.get("enthalpyW"));
      flux.put("enthalpyW", enthalpy[i]);
      flux.put("consumedMolesPerSecond", moles[i]);
      flux.put("enthalpySource", "NATIVE_SEPARATOR_CONSUMED_LEDGER");
    }
    Map<String, Object> ledger = new LinkedHashMap<String, Object>();
    ledger.put("timeStepSeconds", report.getTimeStepSeconds());
    ledger.put("acceptedStepCount", report.getAcceptedStepCount());
    ledger.put("attemptedStepCount", report.getAttemptedStepCount());
    ledger.put("complete", report.isComplete());
    ledger.put("coverageIssue", report.getCoverageIssue().name());
    ledger.put("liquidOutletTermApplied", report.isLiquidOutletTermApplied());
    ledger.put("componentRemovalLimited", report.isComponentRemovalLimited());
    ledger.put("heatInputW", report.getHeatInputRateW());
    ledger.put("initialEnergyJ", report.getInitialEnergyJ());
    ledger.put("netIntegratedEnergyJ", report.getNetIntegratedEnergyJ());
    ledger.put("cumulativeDebtJ", report.getCumulativeDebtJ());
    ledger.put("localVuDefectJ", report.getLocalVuDefectJ());
    ledger.put("nonVuEnergyDifferenceJ", report.getNonVuEnergyDifferenceJ());
    ledger.put("relativeCumulativeResidual", report.getRelativeCumulativeResidual());
    boundary.put(prefix + "EnergyLedger", ledger);
  }

  /**
   * Copies an evidence map into strict JSON values while retaining every non-finite numeric path explicitly.
   *
   * @param input native evidence map
   * @return safe detached values with diagnostic paths; no invalid value is replaced by zero
   */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> jsonSafe(Map<String, Object> input) {
    List<Map<String, String>> invalid = new ArrayList<Map<String, String>>();
    Map<String, Object> result = (Map<String, Object>) jsonValue(input, "$", invalid);
    if (!invalid.isEmpty()) {
      result.put("nonFiniteValues", invalid);
    }
    return result;
  }

  /**
   * Recursively retains JSON structure and explicit invalid-number provenance.
   *
   * @param value native value
   * @param path evidence path
   * @param invalid accumulated invalid values
   * @return JSON-safe value
   */
  private static Object jsonValue(Object value, String path, List<Map<String, String>> invalid) {
    if (value instanceof Number && !Double.isFinite(((Number) value).doubleValue())) {
      Map<String, String> entry = new LinkedHashMap<String, String>();
      entry.put("path", path);
      entry.put("value", value.toString());
      invalid.add(entry);
      return null;
    }
    if (value instanceof Map<?, ?>) {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        String key = String.valueOf(entry.getKey());
        result.put(key, jsonValue(entry.getValue(), path + "." + key, invalid));
      }
      return result;
    }
    if (value instanceof Iterable<?>) {
      List<Object> result = new ArrayList<Object>();
      int index = 0;
      for (Object element : (Iterable<?>) value) {
        result.add(jsonValue(element, path + "[" + index++ + "]", invalid));
      }
      return result;
    }
    return value;
  }

  /**
   * Captures a finite native separator inventory without treating flow as holdup.
   *
   * @param vessel actual separator
   * @return inventory and energy values
   */
  private static Map<String, Object> inventory(Separator vessel) {
    SystemInterface fluid = vessel.getThermoSystem();
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("massKg", fluid.getTotalNumberOfMoles() * fluid.getMolarMass());
    result.put("internalEnergyJ", fluid.getInternalEnergy());
    result.put("pressureBara", fluid.getPressure());
    result.put("temperatureK", fluid.getTemperature());
    result.put("levelFraction", vessel.getLiquidLevel());
    Map<String, Double> components = new LinkedHashMap<String, Double>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      components.put(fluid.getComponent(i).getComponentName(), fluid.getComponent(i).getNumberOfmoles());
    }
    result.put("componentMoles", components);
    return result;
  }
}
