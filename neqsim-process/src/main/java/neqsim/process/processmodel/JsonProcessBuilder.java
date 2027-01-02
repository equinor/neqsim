package neqsim.process.processmodel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.EquipmentDesignData;
import neqsim.process.equipment.compressor.AntiSurge;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartGenerator;
import neqsim.process.equipment.compressor.CompressorChartInterface;
import neqsim.process.equipment.compressor.CompressorCurveTemplate;
import neqsim.process.equipment.compressor.CompressorDriver;
import neqsim.process.equipment.compressor.DriverType;
import neqsim.process.equipment.compressor.SafeSplineStoneWallCurve;
import neqsim.process.equipment.compressor.SafeSplineSurgeCurve;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchanger2;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.subsea.PLEM;
import neqsim.process.equipment.subsea.SubseaManifold;
import neqsim.process.equipment.membrane.MembraneSeparator;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineCatalog;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.pump.ESPPump;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.ComponentSplitter;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.AccelerationMethod;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.AntiSurgeCalculator;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.StreamTransition;
import neqsim.process.equipment.util.SetPoint;
import neqsim.process.equipment.util.UnisimCalculator;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.component.ComponentEos;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemPrLeeKeslerEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermo.util.mercury.MercuryFluidConverter;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;

/**
 * Builds a {@link ProcessSystem} from a JSON definition string.
 *
 * <p>
 * Supports declarative definition of fluids, streams, and equipment with automatic stream wiring by name reference.
 * Designed for web API integration where clients submit JSON process definitions and receive simulation results.
 * </p>
 *
 * <h2>JSON Format:</h2>
 *
 * <pre>{@code { "fluid": { "model": "SRK", "temperature": 298.15, "pressure": 50.0, "mixingRule":
 * "classic", "components": { "methane": 0.85, "ethane": 0.10, "propane": 0.05 } }, "process": [ {
 * "type": "Stream", "name": "feed", "properties": { "flowRate": [50000.0, "kg/hr"] } }, { "type":
 * "Separator", "name": "HP Sep", "inlet": "feed" }, { "type": "Compressor", "name": "Comp",
 * "inlet": "HP Sep.gasOut", "properties": { "outletPressure": [80.0, "bara"] } } ] } }</pre>
 *
 * @author Even Solbraa @version 1.0
 */
public class JsonProcessBuilder {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(JsonProcessBuilder.class);

  /**
   * Maximum number of outer {@code process.run()} passes performed when a JSON-built flowsheet with recycles is
   * auto-run. Nested / forward-referenced recycle loops seeded at near-zero flow need a few outer passes to propagate
   * real flow and converge; the loop stops early as soon as {@code solved()}.
   */
  private static final int MAX_AUTORUN_PASSES = 15;

  /** Phases that a fluid can be held in with forceSinglePhase. */
  private static final List<String> FORCED_PHASE_NAMES = List.of("gas", "liquid", "oil", "aqueous");

  /** Lowest critical temperature in K of a component that can be a liquid next to liquid water. */
  private static final double MIN_CONDENSABLE_TC = 300.0;

  /** Port that selects an outlet by number, for example split1, hx0 or outlet1. */
  private static final java.util.regex.Pattern NUMBERED_PORT = java.util.regex.Pattern
      .compile("(split|splitstream_|hx|outlet)([0-9]+)");

  /** Root field that lets the connected part of an incomplete flowsheet run, with warnings instead of errors. */
  private static final String ALLOW_UNRESOLVED_INLETS = "allowUnresolvedInlets";

  /** Registry of named fluids created during build. */
  private final List<StreamTransition> transitions = new ArrayList<>();
  private final Map<String, SystemInterface> namedFluids = new LinkedHashMap<>();

  /** Registry of named equipment created during build. */
  private final Map<String, ProcessEquipmentInterface> namedEquipment = new LinkedHashMap<>();

  /**
   * Inlet references that were dropped when a Mixer/Manifold was partial-wired to break a build-time cycle. Keyed by
   * unit name; the value lists the still-unresolved inlet references. A completion pass at the end of the build
   * re-attaches any of these that resolve once every unit exists, so a forward material stream (carrying
   * mass/components) is never silently lost.
   */
  private final Map<String, List<String>> partialMixerDroppedInlets = new LinkedHashMap<>();

  /**
   * One error for every inlet reference that is still unresolved when the build ends. They fail a run, because a unit
   * without its feed is removed and a mixer without one of its feeds runs with too little flow. A build without a run
   * gives them as warnings only, so an incomplete flowsheet can be inspected and completed in Java.
   */
  private final List<SimulationResult.ErrorDetail> unresolvedInlets = new ArrayList<>();

  /**
   * Feed-tray number per DistillationColumn name, captured from the column JSON so the feed can be wired onto the
   * correct stage (UniSim feed stage) instead of the column's default middle tray.
   */
  private final Map<String, Integer> columnFeedTrays = new LinkedHashMap<>();
  /** Feed tray per inlet (in inlet order) for columns exported with several feeds. */
  private final Map<String, List<Integer>> columnFeedTrayLists = new LinkedHashMap<>();
  /** Number of feeds already wired per column. */
  private final Map<String, Integer> columnFeedCounters = new LinkedHashMap<>();
  /** The process that is currently being built. */
  private ProcessSystem buildingProcess;

  /** Errors accumulated during build. */
  private final List<SimulationResult.ErrorDetail> errors = new ArrayList<>();

  /** Warnings accumulated during build. */
  private final List<String> warnings = new ArrayList<>();
  private final Map<String, JsonObject> pendingCharts = new LinkedHashMap<>();
  private boolean autoRun;
  /** True when the definition being built holds a three-phase separator. */
  private boolean hasThreePhaseSeparator;

  /**
   * Constructs a new JsonProcessBuilder.
   */
  public JsonProcessBuilder() {
  }

  /**
   * Builds a ProcessSystem from a JSON string.
   *
   * @param json the JSON process definition
   * @return a SimulationResult containing the built ProcessSystem or errors
   */
  public SimulationResult build(String json) {
    if (json == null || json.trim().isEmpty()) {
      return SimulationResult.error("JSON_PARSE_ERROR", "JSON input is null or empty",
          "Provide a valid JSON process definition");
    }
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      return buildFromJsonObject(root);
    } catch (Exception e) {
      return SimulationResult.error("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(),
          "Ensure the JSON is well-formed");
    }
  }

  /**
   * Builds a ProcessSystem from a parsed JsonObject.
   *
   * @param root the root JSON object
   * @return a SimulationResult containing the built ProcessSystem or errors
   */
  public SimulationResult buildFromJsonObject(JsonObject root) {
    return buildFromJsonObject(root, null);
  }

  /**
   * Builds a ProcessSystem from a parsed JsonObject, optionally with a pre-built fluid.
   *
   * <p>
   * When {@code preBuiltFluid} is non-null, it is used as the default fluid for all streams instead of parsing the
   * 'fluid' section from JSON. This is the recommended path when importing fluids from external sources (e.g., Eclipse
   * E300 files) that preserve all component critical properties and BIPs.
   *
   * @param root the root JSON object
   * @param preBuiltFluid optional pre-built fluid system (null to use JSON fluid section)
   * @return a SimulationResult containing the built ProcessSystem or errors
   */
  public SimulationResult buildFromJsonObject(JsonObject root, SystemInterface preBuiltFluid) {
    errors.clear();
    warnings.clear();
    pendingCharts.clear();
    autoRun = root.has("autoRun") && root.get("autoRun").getAsBoolean();
    hasThreePhaseSeparator = containsThreePhaseSeparator(root);
    transitions.clear();
    namedFluids.clear();
    namedEquipment.clear();
    partialMixerDroppedInlets.clear();
    unresolvedInlets.clear();

    ProcessSystem process = new ProcessSystem("json-process");
    buildingProcess = process;

    // Step 1: Build fluid(s)
    SystemInterface defaultFluid = null;
    if (preBuiltFluid != null) {
      // Use the externally provided fluid (e.g., from E300 file import)
      defaultFluid = preBuiltFluid;
      if (needsMultiPhaseCheck(defaultFluid)) {
        warnings.add(multiPhaseCheckWarning("The supplied fluid"));
      }
      namedFluids.put("default", defaultFluid);
    } else if (root.has("fluid")) {
      defaultFluid = buildFluid(root.getAsJsonObject("fluid"));
      if (defaultFluid != null) {
        namedFluids.put("default", defaultFluid);
      }
    }

    // Step 1b: Named fluids map
    if (root.has("fluids")) {
      JsonObject fluidsObj = root.getAsJsonObject("fluids");
      for (Map.Entry<String, JsonElement> entry : fluidsObj.entrySet()) {
        SystemInterface fluid = buildFluid(entry.getValue().getAsJsonObject());
        if (fluid != null) {
          namedFluids.put(entry.getKey(), fluid);
        }
      }
    }

    // Step 2: Build process units (two-pass for recycle loops)
    if (!root.has("process")) {
      errors.add(new SimulationResult.ErrorDetail("MISSING_PROCESS", "JSON must contain a 'process' array", null,
          "Add a 'process' array with unit definitions"));
      return SimulationResult.failure(errors, warnings);
    }

    JsonArray processArray = root.getAsJsonArray("process");

    // Pass 1: Create all equipment objects (no wiring yet)
    List<JsonObject> unitDefs = new ArrayList<>();
    for (int i = 0; i < processArray.size(); i++) {
      JsonObject unitDef = processArray.get(i).getAsJsonObject();
      unitDefs.add(unitDef);
      createUnit(process, unitDef, defaultFluid, i);
    }
    errors.addAll(JsonStreamConnections.check(unitDefs, namedEquipment));

    // Pass 2: Wire inlet connections iteratively (handles forward references).
    // Some references resolve only after upstream units are wired, so iterate
    // until all are resolved or no progress is made.
    java.util.Set<String> unwired = new java.util.LinkedHashSet<>();
    Map<String, JsonObject> unitDefMap = new LinkedHashMap<>();
    for (int i = 0; i < unitDefs.size(); i++) {
      JsonObject unitDef = unitDefs.get(i);
      String type = unitDef.has("type") ? unitDef.get("type").getAsString() : "";
      String name = unitDef.has("name") ? unitDef.get("name").getAsString() : type + "_" + (i + 1);
      unitDefMap.put(name, unitDef);
      if (needsWiring(unitDef)) {
        unwired.add(name);
      } else if (!"Stream".equalsIgnoreCase(type) && unitDef.has("properties")) {
        // Non-stream units without inlet/inlets still need properties applied
        // (e.g. Adjuster which references other equipment, not streams).
        ProcessEquipmentInterface eq = namedEquipment.get(name);
        if (eq != null && !(eq instanceof RefrigerationSystem)) {
          JsonObject props = unitDef.getAsJsonObject("properties");
          if (eq instanceof Adjuster && (props.has("adjustedEquipment") || props.has("targetEquipment"))) {
            wireAdjuster((Adjuster) eq, props);
          }
          if (eq instanceof SetPoint && (props.has("sourceEquipment") || props.has("targetEquipment"))) {
            wireSetPoint((SetPoint) eq, props);
          }
          if (eq instanceof Calculator && (props.has("calculatorInputs") || props.has("calculatorOutput"))) {
            wireCalculator((Calculator) eq, props);
          }
          applyProperties(eq, props);
        }
      }
    }

    // Iterative wiring with cycle-breaking. First try to wire every unit
    // strictly (all inlets must resolve) so forward-referenced inlets get a
    // chance to resolve on later iterations. When strict wiring stalls with
    // units still unwired, partial-wire ONE stalled Mixer/Manifold (wiring
    // whatever inlets are available). That creates its outlet stream, which
    // typically unblocks the downstream chain; then resume strict iteration.
    // This breaks the large recycle/cross-connected loops emitted by flowsheet
    // exporters while dropping as few inlets as possible.
    boolean outerProgress = true;
    while (!unwired.isEmpty() && outerProgress) {
      outerProgress = false;

      // Inner strict pass: repeat until no more units can be fully wired.
      boolean strictProgress = true;
      while (strictProgress && !unwired.isEmpty()) {
        strictProgress = false;
        java.util.Set<String> wiredThisRound = new java.util.LinkedHashSet<>();
        for (String name : unwired) {
          JsonObject unitDef = unitDefMap.get(name);
          if (unitDef != null && tryWireUnit(name, unitDef, false)) {
            wiredThisRound.add(name);
          }
        }
        if (!wiredThisRound.isEmpty()) {
          unwired.removeAll(wiredThisRound);
          strictProgress = true;
          outerProgress = true;
        }
      }

      // Unblock: partial-wire the first stalled Mixer/Manifold, then re-iterate.
      if (!unwired.isEmpty()) {
        for (String name : unwired) {
          JsonObject unitDef = unitDefMap.get(name);
          ProcessEquipmentInterface eq = namedEquipment.get(name);
          if (unitDef != null && (eq instanceof Mixer || eq instanceof Manifold) && tryWireUnit(name, unitDef, true)) {
            unwired.remove(name);
            outerProgress = true;
            break; // Re-run strict iteration now that a new outlet exists
          }
        }
      }
    }

    // Report any remaining unwired units as warnings (not hard errors).
    // Missing references are common in complex models with sub-flowsheets
    // or skipped operation types — allow partial success.
    // Also remove completely unwired non-Stream units from the process
    // to prevent NPEs during simulation (e.g. Mixer with zero inlets).
    for (String name : unwired) {
      JsonObject unitDef = unitDefMap.get(name);
      if (unitDef != null) {
        // Final fallback: wire whatever inlets resolve (partial) so a Mixer with
        // a genuinely missing inlet is kept and can still run, rather than being
        // dropped from the flowsheet. If nothing resolves, report and remove.
        if (tryWireUnit(name, unitDef, true)) {
          continue;
        }
        reportUnwiredUnit(name, unitDef);
        // Remove the unit from the process so it doesn't crash during run()
        process.removeUnit(name);
        namedEquipment.remove(name);
      }
    }

    // Completion pass: re-attach inlets that were dropped when a Mixer/Manifold
    // was partial-wired to break a build-time cycle. By now every unit exists,
    // so a forward material inlet (e.g. a valve outlet that was not yet wired
    // when the mixer was unblocked) now resolves. Re-attaching it prevents the
    // silent loss of that stream's mass and components (which would otherwise
    // over-stabilize downstream oil / distort compositions). Any inlet still
    // unresolved is a genuine gap and is reported as a warning.
    for (Map.Entry<String, List<String>> entry : partialMixerDroppedInlets.entrySet()) {
      ProcessEquipmentInterface eq = namedEquipment.get(entry.getKey());
      if (eq == null) {
        continue;
      }
      Iterator<String> it = entry.getValue().iterator();
      while (it.hasNext()) {
        String ref = it.next();
        StreamInterface stream = resolveStreamReference(ref);
        if (stream != null) {
          wireInletStream(eq, stream);
          it.remove();
        }
      }
    }
    for (Map.Entry<String, List<String>> entry : partialMixerDroppedInlets.entrySet()) {
      if (!entry.getValue().isEmpty()) {
        warnings.add("Mixer/manifold '" + entry.getKey() + "' missing " + entry.getValue().size()
            + " inlet(s) not found: " + entry.getValue());
        for (String inletRef : entry.getValue()) {
          addUnresolvedInletError(inletRef, entry.getKey());
        }
      }
    }

    for (ProcessEquipmentInterface unit : namedEquipment.values()) {
      if (unit instanceof AntiSurgeCalculator) {
        validateRecycleCalculator((Calculator) unit);
      }
    }
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof RefrigerationSystem) {
        for (ProcessEquipmentInterface source : ((RefrigerationSystem) unit).getSignalSources()) {
          if (namedEquipment.get(source.getName()) != source) {
            errors.add(new SimulationResult.ErrorDetail("INVALID_REFRIGERATION_CONFIGURATION",
                "Heat load source '" + source.getName() + "' is missing or was replaced during process wiring",
                unit.getName(), "Check the load reference and its material inlet connections"));
          }
        }
      }
    }
    // Only fail on critical errors (MISSING_PROCESS, MISSING_TYPE,
    // JSON_PARSE_ERROR).
    // Wiring and unit-creation issues are downgraded to warnings for partial
    // success.
    List<SimulationResult.ErrorDetail> criticalErrors = new ArrayList<>();
    for (SimulationResult.ErrorDetail err : errors) {
      String code = err.getCode();
      if ("STREAM_NOT_FOUND".equals(code) || "UNIT_ERROR".equals(code)) {
        warnings.add("[" + code + "] " + err.getMessage());
      } else {
        criticalErrors.add(err);
      }
    }
    errors.clear();
    errors.addAll(criticalErrors);

    if (!errors.isEmpty()) {
      return SimulationResult.failure(process, errors, warnings);
    }

    // Step 3: Pre-run safety — remove equipment that would NPE during simulation.
    // Mixers whose mixedStream was not initialised (e.g. because the first inlet
    // stream had no ThermoSystem at wiring time) will crash in mixStream().
    List<String> toRemove = new ArrayList<>();
    for (ProcessEquipmentInterface eq : process.getUnitOperations()) {
      if (eq instanceof Mixer && ((Mixer) eq).getOutletStream() == null) {
        toRemove.add(eq.getName());
      }
    }
    for (String removeName : toRemove) {
      warnings.add("Removed Mixer '" + removeName + "' — outlet stream was null (inlet stream not initialised)");
      process.removeUnit(removeName);
      namedEquipment.remove(removeName);
    }

    JsonObject metadata = createBuildMetadata(root);
    JsonObject designApplicationReport = applyRootDesignData(process, root);
    if (designApplicationReport.size() > 0) {
      metadata.add("designDataApplied", designApplicationReport);
    }

    // Step 2b: Optional explicit topology metadata connections
    if (root.has("connections") && root.get("connections").isJsonArray()) {
      JsonArray connectionsArray = root.getAsJsonArray("connections");
      for (int i = 0; i < connectionsArray.size(); i++) {
        try {
          JsonObject conn = connectionsArray.get(i).getAsJsonObject();
          String from = conn.has("from") ? conn.get("from").getAsString() : null;
          String to = conn.has("to") ? conn.get("to").getAsString() : null;
          if (from == null || to == null || from.trim().isEmpty() || to.trim().isEmpty()) {
            warnings.add("Skipping connections[" + i + "] - requires non-empty 'from' and 'to'");
            continue;
          }
          String sourcePort = conn.has("sourcePort") ? conn.get("sourcePort").getAsString() : "outlet";
          String targetPort = conn.has("targetPort") ? conn.get("targetPort").getAsString() : "inlet";
          ProcessConnection.ConnectionType type = ProcessConnection.ConnectionType.MATERIAL;
          if (conn.has("type")) {
            try {
              type = ProcessConnection.ConnectionType.valueOf(conn.get("type").getAsString().toUpperCase());
            } catch (Exception ex) {
              warnings.add("connections[" + i + "] has unknown type '" + conn.get("type").getAsString()
                  + "' - defaulting to MATERIAL");
            }
          }
          process.connect(from, sourcePort, to, targetPort, type);
        } catch (Exception ex) {
          warnings.add("Failed to parse connections[" + i + "]: " + ex.getMessage());
        }
      }
    }

    // Step 4: Optionally run
    if (autoRun) {
      // The results of a flowsheet with missing connections look normal but belong to another flowsheet, so such a run
      // is refused before any time is spent on it. Importers of incomplete models can ask for the connected part.
      if (!unresolvedInlets.isEmpty() && !allowsUnresolvedInlets(root)) {
        errors.addAll(unresolvedInlets);
        return SimulationResult.failure(process, errors, warnings);
      }
      Map<Recycle, Double> returnFlows = recycleReturnFlows(process);
      boolean ran = runProcessPasses(process);
      if (!pendingCharts.isEmpty()) {
        generateScreeningCharts(process, root, ran);
      }
      if (ran) {
        warnAboutDrainedRecycles(returnFlows);
        warnAboutGasInPumps(process);
        warnAboutPumpSuction(process);
      }
      for (StreamTransition transition : transitions) {
        String problem = transition.getMappingError();
        if (problem != null) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_TRANSITION_MAPPING", problem, transition.getName(),
              "Include every flowing inlet component in the receiving fluid"));
        }
      }
      if (!errors.isEmpty()) {
        return SimulationResult.failure(process, errors, warnings);
      }
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit instanceof RefrigerationSystem) {
          RefrigerationSystem refrigeration = (RefrigerationSystem) unit;
          if (!refrigeration.solved()) {
            errors.add(new SimulationResult.ErrorDetail("REFRIGERATION_NOT_SOLVED",
                "Native refrigeration system '" + unit.getName() + "' did not solve", unit.getName(),
                "Review temperatures, duties and the process run warnings"));
          } else {
            for (String warning : refrigeration.getWarnings()) {
              warnings.add(unit.getName() + ": " + warning);
            }
          }
        }
      }
      if (!errors.isEmpty()) {
        return SimulationResult.failure(process, errors, warnings);
      }
      // Report generation can also fail if some units have corrupted state
      String report = null;
      try {
        report = process.getReport_json();
      } catch (Exception e) {
        warnings.add("Report generation failed: " + e.getMessage());
      }
      return SimulationResult.success(process, report, warnings, metadata);
    }

    return SimulationResult.success(process, null, warnings, metadata);
  }

  /**
   * Read the flow of every recycle return stream.
   *
   * @param process configured process
   * @return recycle to return flow in kg/h
   */
  private static Map<Recycle, Double> recycleReturnFlows(ProcessSystem process) {
    Map<Recycle, Double> flows = new java.util.IdentityHashMap<Recycle, Double>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Recycle && ((Recycle) unit).getOutletStream() != null
          && ((Recycle) unit).getOutletStream().getThermoSystem() != null) {
        flows.put((Recycle) unit, ((Recycle) unit).getOutletStream().getFlowRate("kg/hr"));
      }
    }
    return flows;
  }

  /**
   * Warn when a return stream that was defined with flow is empty after the run. A closed loop that loses a little
   * material in every pass and has no makeup has only this steady state, so it converges without an error.
   *
   * @param returnFlows recycle to return flow in kg/h before the run
   */
  private void warnAboutDrainedRecycles(Map<Recycle, Double> returnFlows) {
    for (Map.Entry<Recycle, Double> entry : returnFlows.entrySet()) {
      Recycle recycle = entry.getKey();
      double initialFlow = entry.getValue();
      double finalFlow = recycle.getOutletStream().getFlowRate("kg/hr");
      if (initialFlow > recycle.getMinimumFlow() && initialFlow > 0.0 && finalFlow <= 1.0e-6 * initialFlow) {
        warnings.add("Recycle '" + recycle.getName() + "' converged without flow. Its return stream '"
            + recycle.getOutletStream().getName() + "' was defined with "
            + String.format(java.util.Locale.ROOT, "%.4g", initialFlow)
            + " kg/hr. A loop that loses material in every pass and has no makeup drains to this state. "
            + "Add a makeup stream, or ignore this warning if the return is expected to be dry.");
      }
    }
  }

  /**
   * Warn when a pump has gas at the inlet. The pump still gives a power, but a real pump loses head or fails. An
   * {@link ESPPump} has its own model for gas and is left out.
   *
   * @param process process after a run
   */
  private void warnAboutGasInPumps(ProcessSystem process) {
    // Traces of gas are normal for a liquid at its bubble point.
    final double toleratedGasFraction = 0.01;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof Pump) || unit instanceof ESPPump || ((Pump) unit).getInletStream() == null
          || !((Pump) unit).isActive()) {
        continue;
      }
      double gasFraction = ((Pump) unit).getInletGasVolumeFraction();
      if (gasFraction > toleratedGasFraction) {
        warnings.add("Pump '" + unit.getName() + "' has " + String.format(Locale.ROOT, "%.0f", 100.0 * gasFraction)
            + " vol% gas at the inlet. The pump model is for liquid. Separate the gas first, or use a Compressor.");
      }
    }
  }

  /**
   * Warn about pumps with too little or unknown suction head. The same check decides the quality gate of the MCP tools.
   *
   * @param process solved process
   */
  private void warnAboutPumpSuction(ProcessSystem process) {
    for (ProcessValidator.ValidationIssue issue : ProcessValidator.pumpSuctionIssues(process)) {
      warnings.add(issue.message);
    }
  }

  /**
   * Check that an efficiency is a fraction. A percentage makes a pump use almost no power, and a compressor or expander
   * silently runs as an ideal machine. An {@link ESPPump} takes percent and is not checked.
   *
   * @param equipment equipment receiving the property
   * @param propName property name
   * @param value property value
   * @return true if the value can be applied, false if an error was recorded
   */
  private boolean isValidEfficiency(ProcessEquipmentInterface equipment, String propName, JsonElement value) {
    boolean efficiency = "isentropicEfficiency".equals(propName) || "polytropicEfficiency".equals(propName);
    boolean machine = equipment instanceof Compressor || equipment instanceof Pump && !(equipment instanceof ESPPump);
    if (!efficiency || !machine || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      return true;
    }
    double fraction = value.getAsDouble();
    if (fraction > 0.0 && fraction <= 1.0) {
      return true;
    }
    errors.add(new SimulationResult.ErrorDetail("INVALID_EFFICIENCY",
        propName + " " + fraction + " on " + equipment.getName() + " must be above 0 and at most 1.",
        equipment.getName(), "Efficiency is a fraction, use 0.75 for 75 %."));
    return false;
  }

  /**
   * Check that a stream does not get a negative flow rate. The equipment models treat it as no flow, so a compressor
   * would report 0 kW without a message. Zero is a valid rate, for example for a closed line.
   *
   * @param equipment equipment receiving the property
   * @param propName property name
   * @param value a number, {@code [value, unit]} or {@code {"value": value, "unit": unit}}
   * @return true if the value can be applied, false if an error was recorded
   */
  private boolean isValidFlowRate(ProcessEquipmentInterface equipment, String propName, JsonElement value) {
    if (!"flowRate".equals(propName) || !(equipment instanceof StreamInterface)) {
      return true;
    }
    JsonElement number = value;
    if (value.isJsonArray() && value.getAsJsonArray().size() > 0) {
      number = value.getAsJsonArray().get(0);
    } else if (value.isJsonObject()) {
      number = value.getAsJsonObject().get("value");
    }
    if (number == null || !number.isJsonPrimitive() || !number.getAsJsonPrimitive().isNumber()
        || !(number.getAsDouble() < 0.0)) {
      return true;
    }
    errors.add(new SimulationResult.ErrorDetail("NEGATIVE_FLOW_RATE",
        "flowRate " + number.getAsDouble() + " on " + equipment.getName() + " must be 0 or higher.",
        equipment.getName(), "Give the rate as a positive number, and connect the units in the flow direction."));
    return false;
  }

  /**
   * Run the bounded recycle loop for either the design duty or the mapped process. Forward references can start near
   * zero. A later pass can recover once downstream units supply their recycle streams.
   *
   * @param process configured process
   * @return true when the final pass returned without throwing
   */
  private boolean runProcessPasses(ProcessSystem process) {
    if (!process.hasRecycles()) {
      try {
        process.run();
        return true;
      } catch (Exception e) {
        warnings.add("process.run() threw: " + describeRunFailure(e) + " — partial results may still be available");
        return false;
      }
    }
    String lastRunError = null;
    for (int pass = 0; pass < MAX_AUTORUN_PASSES; pass++) {
      try {
        process.run();
        lastRunError = null;
      } catch (Exception e) {
        lastRunError = describeRunFailure(e);
      }
      if (process.solved()) {
        break;
      }
    }
    if (lastRunError != null) {
      warnings
          .add("process.run() threw on the final pass: " + lastRunError + " — partial results may still be available");
    }
    return lastRunError == null;
  }

  /**
   * Describes a failed run. The process names only the unit that failed, and the reason is in the cause, so both are
   * given.
   *
   * @param failure exception from the run
   * @return message with the reason, or the class name when the exception has no message
   */
  private static String describeRunFailure(Exception failure) {
    String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    String reason = failure.getCause() == null ? null : failure.getCause().getMessage();
    return reason == null || message.contains(reason) ? message : message + ": " + reason;
  }

  /**
   * The chart generator scales its reference curves using actual inlet volume and polytropic head. Obtain these from a
   * solved duty before changing any map. All requested machines share one design run, including compressors downstream
   * of other machines or recycle joins.
   *
   * @param process initialized equipment and connections
   * @param root request containing execution options
   * @param ran whether the final design pass returned without throwing
   */
  private void generateScreeningCharts(ProcessSystem process, JsonObject root, boolean ran) {
    String unit = null;
    try {
      if (root.has("autoSizing") && root.get("autoSizing").isJsonObject()
          && root.getAsJsonObject("autoSizing").has("enabled")
          && root.getAsJsonObject("autoSizing").get("enabled").getAsBoolean()) {
        throw new IllegalArgumentException("Disable global autoSizing when generating individual charts.");
      }
      if (!ran || !completedDuty(process)) {
        throw new IllegalArgumentException("The design run did not converge.");
      }
      for (Map.Entry<String, JsonObject> request : pendingCharts.entrySet()) {
        unit = request.getKey();
        Compressor compressor = (Compressor) process.getUnit(unit);
        generateScreeningChart(compressor, request.getValue());
        warnings.add("Generated a screening compressor chart for " + unit + " from the operating point. "
            + "Check map coverage and replace it with measured curves for equipment qualification.");
      }
      unit = null;
      if (!runProcessPasses(process) || !completedDuty(process)) {
        throw new IllegalArgumentException("The process did not converge with the generated compressor charts.");
      }
      for (String name : pendingCharts.keySet()) {
        Compressor mapped = (Compressor) process.getUnit(name);
        if (!mapped.isSpeedWithinRange()) {
          warnings.add("Compressor " + name + " operates outside the generated speed lines. Check extrapolation.");
        }
      }
    } catch (RuntimeException ex) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_COMPRESSOR_CHART",
          "Cannot generate compressor chart" + (unit == null ? "" : " on " + unit) + ": " + ex.getMessage(), unit,
          "Check the design duty, speed range and chart specification, or supply measured curves."));
    }
  }

  /**
   * Check both equipment convergence and the execution status before trusting a design point.
   *
   * @param process process after a run
   * @return true only for a successful, completed and solved process
   */
  private boolean completedDuty(ProcessSystem process) {
    return process.solved() && process.getRunStatus().isCompleted() && process.getRunStatus().isSuccess();
  }

  /**
   * Anchor the map at the actual operating duty. Keep a separate requested shaft speed for off-design runs.
   *
   * @param compressor solved compressor before map attachment
   * @param properties compressor properties including the generation request
   */
  private void generateScreeningChart(Compressor compressor, JsonObject properties) {
    JsonObject chart = properties.getAsJsonObject("compressorChart");
    double flow = compressor.getInletStream().getFlowRate("m3/hr");
    double head = compressor.getPolytropicFluidHead();
    double speed = compressor.getSpeed();
    int count = 5;
    String option = "normal curves";
    String template = null;
    if (chart.size() != 1) {
      throw new IllegalArgumentException("Supply generate, template or explicit curves separately.");
    }
    if (chart.has("template")) {
      if (!chart.get("template").isJsonPrimitive() || !chart.getAsJsonPrimitive("template").isString()) {
        throw new IllegalArgumentException("The template must be a name.");
      }
      template = chart.get("template").getAsString().toUpperCase(java.util.Locale.ROOT);
      if (!java.util.Arrays.asList(CompressorCurveTemplate.getAvailableTemplates()).contains(template)) {
        throw new IllegalArgumentException("Unknown compressor chart template " + template);
      }
    } else {
      if (!chart.get("generate").isJsonObject()) {
        throw new IllegalArgumentException("Expected compressorChart.generate to be an object.");
      }
      JsonObject spec = chart.getAsJsonObject("generate");
      for (String key : spec.keySet()) {
        if (!spec.get(key).isJsonPrimitive()
            || !java.util.Arrays.asList("designPoint", "ratedSpeed", "numberOfSpeeds", "option").contains(key)) {
          throw new IllegalArgumentException("Unsupported key or value for compressorChart.generate." + key);
        }
      }
      if (spec.has("designPoint") && !"operating".equals(spec.get("designPoint").getAsString())) {
        throw new IllegalArgumentException("Only the operating designPoint is supported.");
      }
      if (spec.has("ratedSpeed")) {
        if (!spec.getAsJsonPrimitive("ratedSpeed").isNumber()) {
          throw new IllegalArgumentException("ratedSpeed must be numeric.");
        }
        speed = spec.get("ratedSpeed").getAsDouble();
      }
      if (spec.has("numberOfSpeeds")) {
        if (!spec.getAsJsonPrimitive("numberOfSpeeds").isNumber()) {
          throw new IllegalArgumentException("numberOfSpeeds must be an integer.");
        }
        try {
          count = spec.get("numberOfSpeeds").getAsBigDecimal().intValueExact();
        } catch (ArithmeticException invalidCount) {
          throw new IllegalArgumentException("numberOfSpeeds must be an integer from 1 to 100.", invalidCount);
        }
      }
      if (spec.has("option")) {
        option = spec.get("option").getAsString();
      }
      if (!"normal curves".equals(option) && !"mid range".equals(option)) {
        throw new IllegalArgumentException("Use normal curves or mid range.");
      }
    }
    // Bound synthetic map allocation independently of the length of the JSON number.
    if (count < 1 || count > 100 || !(speed > 0.0) || !Double.isFinite(speed)) {
      throw new IllegalArgumentException("Provide positive ratedSpeed in rpm and 1 to 100 speed lines.");
    }
    if (speed < compressor.getMinimumSpeed() || speed > compressor.getMaximumSpeed()) {
      throw new IllegalArgumentException("Rated speed is outside the configured compressor speed limits.");
    }
    if (!(flow > 0.0) || !Double.isFinite(flow) || !(head > 0.0) || !Double.isFinite(head)) {
      throw new IllegalArgumentException("A positive inlet flow and polytropic head are required.");
    }
    CompressorChartGenerator generator = new CompressorChartGenerator(compressor)
        .setChartType("interpolate and extrapolate");
    if (template != null) {
      compressor.setCompressorChart(generator.generateFromTemplate(template, count));
    } else {
      // The explicit design-point generator inserts the rated line even when uniform spacing
      // would miss it. This avoids interpolation bias at the known duty.
      compressor.setCompressorChart(generator.generateChartFromDesignPoint(speed, flow, head,
          compressor.getPolytropicEfficiency(), option, count));
      if (!properties.has("speed")) {
        compressor.setSpeed(speed);
      }
    }
  }

  /**
   * Captures optional non-equipment root sections from the input JSON.
   *
   * @param root the root JSON object
   * @return metadata object containing copied advisory sections
   */
  private JsonObject createBuildMetadata(JsonObject root) {
    JsonObject metadata = new JsonObject();
    copyRootSection(root, metadata, "metadata");
    copyRootSection(root, metadata, "equipmentDesign");
    copyRootSection(root, metadata, "dataConnections");
    copyRootSection(root, metadata, "designCapacities");
    return metadata;
  }

  /**
   * Copies a root JSON section if present.
   *
   * @param root the source root object
   * @param metadata target metadata object
   * @param sectionName section name to copy
   */
  private void copyRootSection(JsonObject root, JsonObject metadata, String sectionName) {
    if (root.has(sectionName) && !root.get(sectionName).isJsonNull()) {
      metadata.add(sectionName, JsonParser.parseString(root.get(sectionName).toString()));
    }
  }

  /**
   * Applies optional root-level design data to matching process units.
   *
   * @param process the process system being built
   * @param root the root JSON object
   * @return JSON report describing design data that was applied
   */
  private JsonObject applyRootDesignData(ProcessSystem process, JsonObject root) {
    JsonObject report = new JsonObject();
    if (root.has("designCapacities") && root.get("designCapacities").isJsonObject()) {
      report.add("designCapacities", applyDesignCapacities(process, root.getAsJsonObject("designCapacities")));
    }
    if (root.has("equipmentDesign") && root.get("equipmentDesign").isJsonObject()) {
      report.add("equipmentDesign", applyEquipmentDesignSection(process, root.getAsJsonObject("equipmentDesign")));
    }
    return report;
  }

  /**
   * Applies normalized design capacity data using the shared capacity utility.
   *
   * @param process the process system containing equipment
   * @param designCapacities design capacity object keyed by unit name
   * @return JSON report keyed by unit name
   */
  private JsonObject applyDesignCapacities(ProcessSystem process, JsonObject designCapacities) {
    JsonObject report = new JsonObject();
    Map<String, EquipmentDesignData.ApplyResult> results = process.applyDesignCapacitiesJson(designCapacities);
    for (Map.Entry<String, EquipmentDesignData.ApplyResult> entry : results.entrySet()) {
      report.add(entry.getKey(), entry.getValue().toJson());
    }
    return report;
  }

  /**
   * Applies the advisory {@code equipmentDesign} section used by large extracted process models.
   *
   * @param process the process system containing equipment
   * @param equipmentDesign the root equipmentDesign JSON section
   * @return JSON report describing applied groups and generated capacity data
   */
  private JsonObject applyEquipmentDesignSection(ProcessSystem process, JsonObject equipmentDesign) {
    JsonObject report = new JsonObject();
    JsonObject generatedDesignCapacities = new JsonObject();

    if (equipmentDesign.has("valveSizingGroups") && equipmentDesign.get("valveSizingGroups").isJsonArray()) {
      report.add("valveSizingGroups", applyValveSizingGroups(equipmentDesign.getAsJsonArray("valveSizingGroups")));
    }
    if (equipmentDesign.has("separatorSizing") && equipmentDesign.get("separatorSizing").isJsonArray()) {
      report.add("separatorSizing",
          applySeparatorSizing(equipmentDesign.getAsJsonArray("separatorSizing"), generatedDesignCapacities));
    }
    if (equipmentDesign.has("compressorSizing") && equipmentDesign.get("compressorSizing").isJsonArray()) {
      report.add("compressorSizing",
          applyCompressorSizing(equipmentDesign.getAsJsonArray("compressorSizing"), generatedDesignCapacities));
    }
    if (equipmentDesign.has("coolerSizing") && equipmentDesign.get("coolerSizing").isJsonArray()) {
      report.add("coolerSizing",
          applyCoolerSizing(equipmentDesign.getAsJsonArray("coolerSizing"), generatedDesignCapacities));
    }
    if (generatedDesignCapacities.size() > 0) {
      report.add("generatedDesignCapacities", applyDesignCapacities(process, generatedDesignCapacities));
    }
    return report;
  }

  /**
   * Applies valve sizing groups to named valve units.
   *
   * @param groups valveSizingGroups array
   * @return JSON array with one report object per group
   */
  private JsonArray applyValveSizingGroups(JsonArray groups) {
    JsonArray report = new JsonArray();
    for (JsonElement groupElement : groups) {
      if (!groupElement.isJsonObject()) {
        continue;
      }
      JsonObject group = groupElement.getAsJsonObject();
      JsonObject props = new JsonObject();
      addMappedNumber(props, "Cv", group, "installedCv");
      addMappedNumber(props, "percentValveOpening", group, "normalOpeningPercent");
      addMappedNumber(props, "minimumValveOpening", group, "minimumValveOpeningPercent");
      addMappedNumber(props, "maximumValveOpening", group, "maximumValveOpeningPercent");
      report.add(applyGroupedUnitProperties(group, props));
    }
    return report;
  }

  /**
   * Applies separator sizing groups and records capacity data.
   *
   * @param groups separatorSizing array
   * @param generatedDesignCapacities normalized design capacity object to populate
   * @return JSON array with one report object per group
   */
  private JsonArray applySeparatorSizing(JsonArray groups, JsonObject generatedDesignCapacities) {
    JsonArray report = new JsonArray();
    for (JsonElement groupElement : groups) {
      if (!groupElement.isJsonObject()) {
        continue;
      }
      JsonObject group = groupElement.getAsJsonObject();
      JsonObject props = new JsonObject();
      JsonObject capacityProps = new JsonObject();
      addMappedNumber(props, "internalDiameter", group, "innerDiameterM");
      addMappedNumber(props, "separatorLength", group, "tanTanLengthM");
      addMappedNumber(capacityProps, "internalDiameter", group, "innerDiameterM");
      addMappedNumber(capacityProps, "separatorLength", group, "tanTanLengthM");
      if (group.has("designPressureBara")) {
        JsonObject mechanicalDesign = new JsonObject();
        mechanicalDesign.addProperty("maxOperationPressure", group.get("designPressureBara").getAsDouble());
        props.add("mechanicalDesign", mechanicalDesign);
      }
      addCapacityDataForUnitNames(generatedDesignCapacities, group, capacityProps);
      report.add(applyGroupedUnitProperties(group, props));
    }
    return report;
  }

  /**
   * Applies compressor sizing records and records capacity data.
   *
   * @param groups compressorSizing array
   * @param generatedDesignCapacities normalized design capacity object to populate
   * @return JSON array with one report object per compressor record
   */
  private JsonArray applyCompressorSizing(JsonArray groups, JsonObject generatedDesignCapacities) {
    JsonArray report = new JsonArray();
    for (JsonElement groupElement : groups) {
      if (!groupElement.isJsonObject()) {
        continue;
      }
      JsonObject group = groupElement.getAsJsonObject();
      JsonObject props = new JsonObject();
      JsonObject capacityProps = new JsonObject();
      JsonObject driverProps = createCompressorDriverProperties(group);
      addMappedNumber(props, "outletPressure", group, "designDischargePressureBara");
      addMappedNumber(props, "isentropicEfficiency", group, "normalIsentropicEfficiency");
      if (group.has("ratedShaftPowerMW")) {
        driverProps.addProperty("ratedPower", group.get("ratedShaftPowerMW").getAsDouble() * 1000.0);
        capacityProps.addProperty("ratedPower", group.get("ratedShaftPowerMW").getAsDouble() * 1000.0);
      }
      if (driverProps.size() > 0) {
        props.add("driver", driverProps);
      }
      addCapacityDataForUnitName(generatedDesignCapacities, group, capacityProps);
      report.add(applySingleUnitProperties(group, props));
    }
    return report;
  }

  /**
   * Creates compressor driver properties from equipmentDesign compressor sizing data.
   *
   * @param group compressor sizing group
   * @return driver properties object
   */
  private JsonObject createCompressorDriverProperties(JsonObject group) {
    JsonObject driverProps = new JsonObject();
    if (group.has("driverType")) {
      driverProps.addProperty("type", group.get("driverType").getAsString());
    }
    if (group.has("maxShaftPowerMW")) {
      driverProps.addProperty("maxPower", group.get("maxShaftPowerMW").getAsDouble() * 1000.0);
    }
    addMappedNumber(driverProps, "ratedSpeed", group, "ratedSpeedRPM");
    addMappedNumber(driverProps, "minSpeed", group, "minSpeedRPM");
    addMappedNumber(driverProps, "maxSpeed", group, "maxSpeedRPM");
    addMappedNumber(driverProps, "driverEfficiency", group, "driverEfficiency");
    addMappedNumber(driverProps, "temperatureDerateFactor", group, "temperatureDerateFactor");
    if (group.has("maxPowerCurveCoefficients") && group.get("maxPowerCurveCoefficients").isJsonArray()) {
      driverProps.add("maxPowerCurveCoefficients", group.get("maxPowerCurveCoefficients").deepCopy());
    }
    if (group.has("maxPowerSpeedCurve") && group.get("maxPowerSpeedCurve").isJsonObject()) {
      driverProps.add("maxPowerSpeedCurve", group.get("maxPowerSpeedCurve").deepCopy());
    }
    return driverProps;
  }

  /**
   * Applies cooler sizing groups and records capacity data.
   *
   * @param groups coolerSizing array
   * @param generatedDesignCapacities normalized design capacity object to populate
   * @return JSON array with one report object per group
   */
  private JsonArray applyCoolerSizing(JsonArray groups, JsonObject generatedDesignCapacities) {
    JsonArray report = new JsonArray();
    for (JsonElement groupElement : groups) {
      if (!groupElement.isJsonObject()) {
        continue;
      }
      JsonObject group = groupElement.getAsJsonObject();
      JsonObject props = new JsonObject();
      JsonObject capacityProps = new JsonObject();
      if (group.has("normalOutletTemperatureDegC")) {
        JsonArray outletTemperature = new JsonArray();
        outletTemperature.add(group.get("normalOutletTemperatureDegC").getAsDouble());
        outletTemperature.add("C");
        props.add("outletTemperature", outletTemperature);
      }
      if (group.has("maxDesignDutyMWEach")) {
        JsonArray maxDesignDuty = new JsonArray();
        maxDesignDuty.add(group.get("maxDesignDutyMWEach").getAsDouble());
        maxDesignDuty.add("MW");
        props.add("maxDesignDuty", maxDesignDuty);
        capacityProps.addProperty("maxDesignDutyMW", group.get("maxDesignDutyMWEach").getAsDouble());
      }
      addCapacityDataForUnitNames(generatedDesignCapacities, group, capacityProps);
      report.add(applyGroupedUnitProperties(group, props));
    }
    return report;
  }

  /**
   * Adds a mapped numeric property when the source key exists.
   *
   * @param target target property object
   * @param targetKey target property name
   * @param source source object
   * @param sourceKey source property name
   */
  private void addMappedNumber(JsonObject target, String targetKey, JsonObject source, String sourceKey) {
    if (source.has(sourceKey) && source.get(sourceKey).isJsonPrimitive()
        && source.get(sourceKey).getAsJsonPrimitive().isNumber()) {
      target.addProperty(targetKey, source.get(sourceKey).getAsDouble());
    }
  }

  /**
   * Applies one property object to all unit names in a group.
   *
   * @param group sizing group containing unitNames
   * @param props properties to apply
   * @return JSON report for the group
   */
  private JsonObject applyGroupedUnitProperties(JsonObject group, JsonObject props) {
    JsonObject groupReport = createGroupReport(group, props);
    JsonArray unitReports = new JsonArray();
    if (group.has("unitNames") && group.get("unitNames").isJsonArray()) {
      JsonArray names = group.getAsJsonArray("unitNames");
      for (JsonElement nameElement : names) {
        unitReports.add(applyUnitProperties(nameElement.getAsString(), props));
      }
    } else if (group.has("unitName")) {
      unitReports.add(applyUnitProperties(group.get("unitName").getAsString(), props));
    }
    groupReport.add("units", unitReports);
    return groupReport;
  }

  /**
   * Applies one property object to the single unitName in a record.
   *
   * @param group sizing record containing unitName
   * @param props properties to apply
   * @return JSON report for the record
   */
  private JsonObject applySingleUnitProperties(JsonObject group, JsonObject props) {
    JsonObject groupReport = createGroupReport(group, props);
    JsonArray unitReports = new JsonArray();
    if (group.has("unitName")) {
      unitReports.add(applyUnitProperties(group.get("unitName").getAsString(), props));
    } else if (group.has("unitNames") && group.get("unitNames").isJsonArray()) {
      JsonArray names = group.getAsJsonArray("unitNames");
      for (JsonElement nameElement : names) {
        unitReports.add(applyUnitProperties(nameElement.getAsString(), props));
      }
    }
    groupReport.add("units", unitReports);
    return groupReport;
  }

  /**
   * Creates the common report header for a design group.
   *
   * @param group source design group
   * @param props properties selected for application
   * @return JSON report object
   */
  private JsonObject createGroupReport(JsonObject group, JsonObject props) {
    JsonObject groupReport = new JsonObject();
    if (group.has("groupName")) {
      groupReport.addProperty("groupName", group.get("groupName").getAsString());
    }
    if (group.has("unitName")) {
      groupReport.addProperty("unitName", group.get("unitName").getAsString());
    }
    groupReport.add("appliedProperties", JsonParser.parseString(props.toString()));
    return groupReport;
  }

  /**
   * Applies properties to one named equipment item.
   *
   * @param unitName equipment name
   * @param props properties to apply
   * @return JSON report for the unit
   */
  private JsonObject applyUnitProperties(String unitName, JsonObject props) {
    JsonObject unitReport = new JsonObject();
    unitReport.addProperty("unitName", unitName);
    ProcessEquipmentInterface equipment = namedEquipment.get(unitName);
    if (equipment == null) {
      unitReport.addProperty("status", "not_found");
      warnings.add("equipmentDesign references unknown unit '" + unitName + "'");
      return unitReport;
    }
    if (props.size() > 0) {
      applyProperties(equipment, props);
    }
    unitReport.addProperty("status", props.size() > 0 ? "applied" : "metadata_only");
    return unitReport;
  }

  /**
   * Adds capacity data for all unit names in a group.
   *
   * @param designCapacities target designCapacities object
   * @param group source group containing unitNames
   * @param capacityProps capacity properties to add
   */
  private void addCapacityDataForUnitNames(JsonObject designCapacities, JsonObject group, JsonObject capacityProps) {
    if (capacityProps.size() == 0) {
      return;
    }
    if (group.has("unitNames") && group.get("unitNames").isJsonArray()) {
      JsonArray names = group.getAsJsonArray("unitNames");
      for (JsonElement nameElement : names) {
        designCapacities.add(nameElement.getAsString(), JsonParser.parseString(capacityProps.toString()));
      }
    } else {
      addCapacityDataForUnitName(designCapacities, group, capacityProps);
    }
  }

  /**
   * Adds capacity data for a single unitName in a record.
   *
   * @param designCapacities target designCapacities object
   * @param group source group containing unitName
   * @param capacityProps capacity properties to add
   */
  private void addCapacityDataForUnitName(JsonObject designCapacities, JsonObject group, JsonObject capacityProps) {
    if (capacityProps.size() == 0 || !group.has("unitName")) {
      return;
    }
    designCapacities.add(group.get("unitName").getAsString(), JsonParser.parseString(capacityProps.toString()));
  }

  /**
   * Read a fluid temperature given as a plain number in kelvin or as {@code [value, "unit"]}.
   *
   * @param value JSON number in K, or a two-element array of value and unit such as {@code [60.0, "C"]}
   * @return temperature in K
   */
  private static double fluidTemperatureK(JsonElement value) {
    if (value.isJsonArray() && value.getAsJsonArray().size() == 2) {
      JsonArray pair = value.getAsJsonArray();
      return neqsim.util.unit.TemperatureUnit.convert(pair.get(0).getAsDouble(), pair.get(1).getAsString(), "K");
    }
    return value.getAsDouble();
  }

  /**
   * Read a fluid pressure given as a plain number in bara or as {@code [value, "unit"]}.
   *
   * @param value JSON number in bara, or a two-element array of value and unit such as {@code [82.0, "barg"]}
   * @return pressure in bara
   */
  private static double fluidPressureBara(JsonElement value) {
    if (value.isJsonArray() && value.getAsJsonArray().size() == 2) {
      JsonArray pair = value.getAsJsonArray();
      return neqsim.util.unit.PressureUnit.convert(pair.get(0).getAsDouble(), pair.get(1).getAsString(), "bara");
    }
    return value.getAsDouble();
  }

  /**
   * Builds a fluid (SystemInterface) from a JSON definition.
   *
   * <p>
   * With {@code "e300FilePath"} or an embedded {@code "e300": {"text": ..., "sha256": ...}} and a {@code "model"}
   * containing {@code UMR} the imported fluid is converted to UMR-PRU-MC for mercury studies; an optional
   * {@code "mercuryContent": [value, "unit"]} gives the mercury content of the whole fluid, see
   * {@link MercuryFluidConverter}.
   * </p>
   *
   * @param fluidDef the JSON object defining the fluid
   * @return the created fluid, or null if creation failed
   */
  private SystemInterface buildFluid(JsonObject fluidDef) {
    try {
      double temperature = fluidDef.has("temperature") ? fluidTemperatureK(fluidDef.get("temperature")) : 288.15;
      double pressure = fluidDef.has("pressure") ? fluidPressureBara(fluidDef.get("pressure")) : 1.01325;

      String model = fluidDef.has("model") ? fluidDef.get("model").getAsString().toUpperCase() : "SRK";

      boolean embeddedE300 = fluidDef.has("e300");
      boolean pathE300 = fluidDef.has("e300FilePath");
      if (embeddedE300 && pathE300) {
        throw new IllegalArgumentException("Choose one E300 source: e300 or e300FilePath");
      }
      boolean e300Source = embeddedE300 || pathE300;
      boolean inlineCuts = fluidDef.has("tbpFractions") || fluidDef.has("plusFraction");
      if (inlineCuts && (e300Source || fluidDef.has("characterizedComponents"))) {
        throw new IllegalArgumentException("Choose one petroleum basis: E300, characterizedComponents or inline cuts");
      }
      SystemInterface fluid;
      if (embeddedE300) {
        fluid = readEmbeddedE300(fluidDef.get("e300"));
      } else if (pathE300) {
        fluid = EclipseFluidReadWrite.readForProcess(fluidDef.get("e300FilePath").getAsString());
      } else {
        fluid = createFluidByModel(model, temperature, pressure);
        if (fluid == null) {
          errors.add(new SimulationResult.ErrorDetail("UNKNOWN_MODEL", "Unknown thermodynamic model: " + model, null,
              "Use one of: SRK, PR, PR_LK, CPA, GERG2008, PCSAFT, UMRPRU"));
          return null;
        }
      }

      if (e300Source) {
        fluid.setTemperature(temperature, "K");
        fluid.setPressure(pressure, "bara");
        if (fluidDef.has("model") && model.contains("UMR")) {
          if (fluidDef.has("mercuryContent")) {
            JsonArray content = fluidDef.getAsJsonArray("mercuryContent");
            fluid = MercuryFluidConverter.toUmrPruMc(fluid, content.get(0).getAsDouble(), content.get(1).getAsString());
          } else {
            fluid = MercuryFluidConverter.toUmrPruMc(fluid);
          }
        }
      }

      // Add standard database components
      if (!e300Source && fluidDef.has("components")) {
        JsonObject components = fluidDef.getAsJsonObject("components");
        for (Map.Entry<String, JsonElement> comp : components.entrySet()) {
          // Clamp tiny negative mole fractions (numerical noise) to zero so addComponent does not
          // reject the component with a negative-moles error.
          double amount = comp.getValue().getAsDouble();
          if (inlineCuts && (!Double.isFinite(amount) || amount < 0.0)) {
            throw new IllegalArgumentException("Invalid mole fraction for " + comp.getKey());
          }
          fluid.addComponent(comp.getKey(), Math.max(0.0, amount));
        }
      }

      if (inlineCuts) {
        addPetroleumCuts(fluid, fluidDef, model);
      }

      // Add characterized (TBP/plus) components with full properties
      if (!e300Source && fluidDef.has("characterizedComponents")) {
        JsonArray charComps = fluidDef.getAsJsonArray("characterizedComponents");
        for (int i = 0; i < charComps.size(); i++) {
          JsonObject cc = charComps.get(i).getAsJsonObject();
          String compName = cc.get("name").getAsString();
          double moleFraction = cc.get("moleFraction").getAsDouble();
          double molarMass = cc.get("molarMass").getAsDouble();
          double density = cc.get("density").getAsDouble();
          double tc = cc.get("Tc").getAsDouble();
          double pc = cc.get("Pc").getAsDouble();
          double omega = cc.get("acentricFactor").getAsDouble();
          boolean isPlusFraction = cc.has("isPlusFraction") && cc.get("isPlusFraction").getAsBoolean();
          int compIdx;
          if (isPlusFraction) {
            fluid.addPlusFraction(compName, moleFraction, molarMass, density);
            compIdx = fluid.getPhase(0).getNumberOfComponents() - 1;
            applyComponentPropertiesToIndex(fluid, compIdx, cc);
          } else {
            fluid.addTBPfraction(compName, moleFraction, molarMass, density);
            compIdx = fluid.getPhase(0).getNumberOfComponents() - 1;
            applyComponentPropertiesToIndex(fluid, compIdx, cc);
          }
          fluid.getPhase(0).getComponent(compIdx).setTC(tc);
          fluid.getPhase(0).getComponent(compIdx).setPC(pc);
          fluid.getPhase(0).getComponent(compIdx).setAcentricFactor(omega);
        }
      }

      if (fluid instanceof neqsim.thermo.system.SystemGERG2008Eos) {
        warnings.addAll(neqsim.thermo.util.gerg.ReferenceFluidMapping.checkGergCoverage(fluid,
            ((neqsim.thermo.system.SystemGERG2008Eos) fluid).getGergModelType()));
      }

      if (!e300Source && fluidDef.has("componentProperties")) {
        applyComponentProperties(fluid, fluidDef.getAsJsonArray("componentProperties"));
      }

      // Set mixing rule
      if (!e300Source) {
        String mixingRule = fluidDef.has("mixingRule") ? fluidDef.get("mixingRule").getAsString()
            : neqsim.thermo.mixingrule.EosMixingRuleType.defaultForModel(model).name();
        applyMixingRule(fluid, mixingRule);
      }

      if (fluidDef.has("useVolumeCorrection")) {
        fluid.useVolumeCorrection(fluidDef.get("useVolumeCorrection").getAsBoolean());
      }

      // Apply binary interaction parameters (BICs)
      if (!e300Source && fluidDef.has("binaryInteractionParameters")) {
        // Build a mapping from exported names to actual system names
        // addTBPfraction appends "_PC" to component names
        Map<String, String> nameMap = createComponentNameMap(fluid);

        JsonArray bics = fluidDef.getAsJsonArray("binaryInteractionParameters");
        for (int i = 0; i < bics.size(); i++) {
          JsonObject bic = bics.get(i).getAsJsonObject();
          String comp1 = bic.get("comp1").getAsString();
          String comp2 = bic.get("comp2").getAsString();
          String mapped1 = nameMap.get(comp1);
          String mapped2 = nameMap.get(comp2);
          if (mapped1 == null || mapped2 == null) {
            if (inlineCuts) {
              throw new IllegalArgumentException("Unknown BIC pair after lumping: " + comp1 + "/" + comp2);
            }
            continue; // Preserve compatibility with older exported pseudo-components.
          }
          try {
            applyBinaryInteractionParameter(fluid, bic, mapped1, mapped2);
          } catch (IllegalArgumentException ex) {
            throw ex;
          } catch (Exception ex) {
            if (inlineCuts) {
              throw new IllegalArgumentException("Could not set BIC for " + mapped1 + "/" + mapped2, ex);
            }
            warnings.add("Could not set BIC for " + mapped1 + "/" + mapped2 + ": " + ex.getMessage());
          }
        }
      }

      // Multi-phase check
      if (fluidDef.has("multiPhaseCheck")) {
        fluid.setMultiPhaseCheck(fluidDef.get("multiPhaseCheck").getAsBoolean());
        if (needsMultiPhaseCheck(fluid)) {
          warnings.add(multiPhaseCheckWarning("A fluid"));
        }
      } else if (needsMultiPhaseCheck(fluid)) {
        fluid.setMultiPhaseCheck(true);
      }

      if (fluidDef.has("solidPhaseCheck")) {
        selectSolid(fluid, fluidDef.get("solidPhaseCheck"));
      }

      if (fluidDef.has("forceSinglePhase")) {
        forceSinglePhase(fluid, fluidDef.get("forceSinglePhase"));
      }

      fluid.init(0);
      return fluid;
    } catch (Exception e) {
      errors.add(new SimulationResult.ErrorDetail("FLUID_ERROR", "Failed to create fluid: " + e.getMessage(), null,
          "Check component names and fluid parameters"));
      return null;
    }
  }

  /**
   * Lets the flashes of a fluid look for one component as a pure solid, for example ice or dry ice.
   *
   * @param fluid fluid with all components
   * @param value component name, or false or null for no solid
   * @throws IllegalArgumentException if the value is not the name of one component of the fluid, or for PC-SAFT
   */
  private static void selectSolid(SystemInterface fluid, JsonElement value) {
    boolean primitive = value.isJsonPrimitive();
    if (value.isJsonNull() || primitive && "false".equals(value.getAsString())) {
      return;
    }
    String component = primitive ? ComponentInterface.getComponentNameFromAlias(value.getAsString()) : "";
    if (!fluid.hasComponent(component)) {
      throw new IllegalArgumentException("solidPhaseCheck must be the name of one component of the fluid, for example "
          + "\"CO2\" for dry ice or \"water\" for ice, but is " + value);
    }
    if (fluid instanceof SystemPCSAFT) {
      throw new IllegalArgumentException("solidPhaseCheck can not be used with PC-SAFT, which gives no solid here");
    }
    fluid.setSolidPhaseCheck(component);
  }

  /**
   * Holds a fluid as one phase of a given type through all units, for example an amine solvent as liquid.
   *
   * @param fluid fluid with all components and its mixing rule
   * @param value gas, liquid, oil or aqueous, or false or null to let the fluid split
   * @throws IllegalArgumentException if the value is not one of these, or together with a solid check
   */
  private static void forceSinglePhase(SystemInterface fluid, JsonElement value) {
    boolean primitive = value.isJsonPrimitive();
    if (value.isJsonNull() || primitive && "false".equals(value.getAsString())) {
      return;
    }
    String name = primitive ? value.getAsString().trim().toLowerCase(Locale.ROOT) : "";
    if (!FORCED_PHASE_NAMES.contains(name)) {
      throw new IllegalArgumentException("forceSinglePhase must be one of " + FORCED_PHASE_NAMES + ", but is " + value);
    }
    if (fluid.doSolidPhaseCheck()) {
      throw new IllegalArgumentException(
          "forceSinglePhase can not be used together with solidPhaseCheck, because a solid is a second phase");
    }
    fluid.setForceSinglePhase(PhaseType.byDesc(name));
  }

  /**
   * Checks whether a process definition holds a three-phase separator or scrubber.
   *
   * @param root the root JSON object
   * @return true when at least one unit in the process array separates three phases
   */
  private static boolean containsThreePhaseSeparator(JsonObject root) {
    if (!root.has("process") || !root.get("process").isJsonArray()) {
      return false;
    }
    for (JsonElement element : root.getAsJsonArray("process")) {
      if (element.isJsonObject() && element.getAsJsonObject().has("type")
          && element.getAsJsonObject().get("type").isJsonPrimitive()) {
        String type = element.getAsJsonObject().get("type").getAsString().toLowerCase(Locale.ROOT);
        if (type.contains("threephase") || type.contains("3phase")) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Checks whether a fluid can lose its aqueous phase because the multiphase check is off.
   *
   * <p>
   * A flash without the check stops at two phases. A fluid with gas, oil and water then reports one liquid with the
   * water dissolved in the oil, and the gas from a separator holds several times too much water. This needs water and a
   * component that can form a second liquid. {@link ThreePhaseSeparator} always looks for a third phase, so with that
   * unit in the flowsheet the streams have to look for it as well, or the enthalpy does not close over the separator.
   * </p>
   *
   * @param fluid the fluid used by the flowsheet
   * @return true when the multiphase check is off and the fluid can form an aqueous phase next to another liquid
   */
  private boolean needsMultiPhaseCheck(SystemInterface fluid) {
    if (fluid.doMultiPhaseCheck() || !fluid.hasComponent("water")) {
      return false;
    }
    return hasThreePhaseSeparator || hasWaterAndCondensable(fluid);
  }

  /**
   * Checks whether a fluid holds water and a component that can form its own liquid next to it.
   *
   * <p>
   * A component counts as condensable when its critical temperature is above {@value #MIN_CONDENSABLE_TC} K. That
   * covers ethane and heavier hydrocarbons, CO2 and H2S. It leaves out methane, nitrogen, hydrogen and other gases that
   * stay gaseous wherever water is liquid, so that a methane and water case keeps the faster flash. Water, alcohols and
   * glycols are not counted, because they mix with the water.
   * </p>
   *
   * @param fluid the fluid used by the flowsheet
   * @return true when both kinds of component are present in a positive amount
   */
  private static boolean hasWaterAndCondensable(SystemInterface fluid) {
    boolean water = false;
    boolean condensable = false;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getPhase(0).getComponent(i);
      if (component.getNumberOfmoles() <= 0.0) {
        continue;
      }
      String name = component.getComponentName();
      if ("water".equalsIgnoreCase(name)) {
        water = true;
      } else if (component.getTC() > MIN_CONDENSABLE_TC
          && (component.isHydrocarbon() || "CO2".equalsIgnoreCase(name) || "H2S".equalsIgnoreCase(name))) {
        condensable = true;
      }
    }
    return water && condensable;
  }

  /**
   * Describes what a fluid with the multiphase check off can miss.
   *
   * @param subject the start of the sentence naming the fluid
   * @return the warning text
   */
  private String multiPhaseCheckWarning(String subject) {
    String consequence = hasThreePhaseSeparator
        ? " with water has multiPhaseCheck off in a flowsheet with a three-phase separator. "
            + "Streams may miss the aqueous phase that the separator finds, "
            + "so enthalpy may not close over the separator. "
        : " with water has multiPhaseCheck off. Streams with gas, oil and water may miss the aqueous phase, "
            + "so the gas can hold several times too much water. ";
    return subject + consequence + "Set multiPhaseCheck to true.";
  }

  /**
   * Applies a compact symmetric or directional binary-interaction entry to every EoS phase.
   *
   * <p>
   * The legacy shape containing only {@code kij} remains symmetric. Optional {@code kijT1} is a shared temperature
   * coefficient unless either {@code kji} or {@code kjiT1} is present. A directional entry uses
   * {@code kij}/{@code kijT1} for the first-component-rich limit and defaults an omitted second-component-rich value to
   * the corresponding first limit.
   * </p>
   *
   * @param fluid fluid being reconstructed
   * @param entry binary-interaction JSON object
   * @param firstName mapped first component name
   * @param secondName mapped second component name
   */
  private static void applyBinaryInteractionParameter(SystemInterface fluid, JsonObject entry, String firstName,
      String secondName) {
    String pair = firstName + "/" + secondName;
    double kij = finiteBinaryInteractionParameter(entry, "kij", true, 0.0, pair);
    boolean directional = entry.has("kji") || entry.has("kjiT1");
    double kijT1 = finiteBinaryInteractionParameter(entry, "kijT1", false, 0.0, pair);
    double kji = finiteBinaryInteractionParameter(entry, "kji", false, kij, pair);
    double kjiT1 = finiteBinaryInteractionParameter(entry, "kjiT1", false, kijT1, pair);
    EosMixingRuleType ruleType = EosMixingRuleType.byValue(fluid.getMixingRule().getValue());

    if (directional && ruleType != EosMixingRuleType.CLASSIC_TX_CPA) {
      throw new IllegalArgumentException(
          "Directional BIPs require mixingRule CLASSIC_TX_CPA for " + pair + ", not " + ruleType.name());
    }
    if ((entry.has("kijT1") || entry.has("kjiT1")) && !supportsTemperatureDependentBips(ruleType)) {
      throw new IllegalArgumentException(
          "Temperature-dependent BIPs are not active for mixingRule " + ruleType.name() + " at " + pair);
    }

    int first = fluid.getComponent(firstName).getComponentNumber();
    int second = fluid.getComponent(secondName).getComponentNumber();
    for (PhaseInterface phase : fluid.getPhases()) {
      if (phase == null || !(phase.getMixingRule() instanceof EosMixingRulesInterface)) {
        continue;
      }
      EosMixingRulesInterface eosRule = (EosMixingRulesInterface) phase.getMixingRule();
      if (directional) {
        eosRule.setBinaryInteractionParameterij(first, second, kij);
        eosRule.setBinaryInteractionParameterji(first, second, kji);
        eosRule.setBinaryInteractionParameterijT1(first, second, kijT1);
        eosRule.setBinaryInteractionParameterjiT1(first, second, kjiT1);
        phase.resetMixingRule(EosMixingRuleType.CLASSIC_TX_CPA);
      } else {
        eosRule.setBinaryInteractionParameter(first, second, kij);
        if (entry.has("kijT1")) {
          eosRule.setBinaryInteractionParameterT1(first, second, kijT1);
        }
        if (ruleType == EosMixingRuleType.CLASSIC_TX_CPA) {
          // A compact scalar entry is symmetric even for the composition-dependent CPA rule. Keep the
          // legacy shared matrix for API compatibility and override both active composition limits so
          // the requested value affects thermodynamics rather than only surviving as dormant metadata.
          eosRule.setBinaryInteractionParameterij(first, second, kij);
          eosRule.setBinaryInteractionParameterji(first, second, kij);
          if (entry.has("kijT1")) {
            eosRule.setBinaryInteractionParameterijT1(first, second, kijT1);
            eosRule.setBinaryInteractionParameterjiT1(first, second, kijT1);
          }
          phase.resetMixingRule(EosMixingRuleType.CLASSIC_TX_CPA);
        }
      }
    }
  }

  /**
   * Reads a finite binary interaction value from an entry.
   *
   * @param entry binary-interaction JSON object
   * @param field field to read
   * @param required whether the field is required
   * @param defaultValue value used when an optional field is absent
   * @param pair component-pair description for diagnostics
   * @return finite field or default value
   * @throws IllegalArgumentException when a required field is absent or a supplied value is not finite
   */
  private static double finiteBinaryInteractionParameter(JsonObject entry, String field, boolean required,
      double defaultValue, String pair) {
    if (!entry.has(field)) {
      if (required) {
        throw new IllegalArgumentException("Missing " + field + " for " + pair);
      }
      return defaultValue;
    }
    double value = entry.get(field).getAsDouble();
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Nonfinite " + field + " for " + pair);
    }
    return value;
  }

  /**
   * Returns whether a mixing rule evaluates the shared temperature coefficient.
   *
   * @param ruleType selected EoS mixing rule
   * @return true for the temperature-dependent classic rules
   */
  private static boolean supportsTemperatureDependentBips(EosMixingRuleType ruleType) {
    return ruleType == EosMixingRuleType.CLASSIC_T || ruleType == EosMixingRuleType.CLASSIC_T_CPA
        || ruleType == EosMixingRuleType.CLASSIC_TX_CPA || ruleType == EosMixingRuleType.CLASSIC_T2;
  }

  /**
   * Add measured petroleum cuts before mixing rules and post-lumping binary overrides.
   *
   * @param fluid fluid containing the light components
   * @param definition process fluid block on one mole-fraction basis
   * @param model selected equation of state
   */
  private static void addPetroleumCuts(SystemInterface fluid, JsonObject definition, String model) {
    if (!"SRK".equals(model) && !"PR".equals(model) && !"CPA".equals(model)) {
      throw new IllegalArgumentException("Inline petroleum cuts require SRK, PR or CPA");
    }
    fluid.getCharacterization().setTBPModel("PR".equals(model) ? "PedersenPR" : "PedersenSRK");
    if (definition.has("tbpFractions")) {
      for (JsonElement item : definition.getAsJsonArray("tbpFractions")) {
        addCut(fluid, item.getAsJsonObject(), false);
      }
    }
    if (definition.has("plusFraction")) {
      JsonObject plus = definition.getAsJsonObject("plusFraction");
      int count = fluid.getNumberOfComponents();
      if (!plus.has("groups")) {
        throw new IllegalArgumentException("Specify plusFraction.groups for PVT lumping");
      }
      int groups = plus.get("groups").getAsInt();
      if (groups < 1 || groups > 60 || groups != plus.get("groups").getAsDouble()) {
        throw new IllegalArgumentException("plusFraction.groups must be an integer from 1 to 60");
      }
      addCut(fluid, plus, true);
      double total = fluid.getTotalNumberOfMoles();
      fluid.getCharacterization().setPlusFractionModel("Pedersen");
      fluid.getCharacterization().configureLumping().model("PVTlumpingModel").exactPlusFractionGroups(groups).build();
      fluid.getCharacterization().characterisePlusFraction();
      if (fluid.getNumberOfComponents() != count + groups || Math.abs(fluid.getTotalNumberOfMoles() - total) > 1.0e-7) {
        throw new IllegalArgumentException("Pedersen split did not preserve group count and total moles");
      }
    }
    if (!Double.isFinite(fluid.getTotalNumberOfMoles()) || Math.abs(fluid.getTotalNumberOfMoles() - 1.0) > 1.0e-5) {
      throw new IllegalArgumentException("Light components including water and petroleum cuts must sum to one");
    }
  }

  /**
   * Add one TBP or plus fraction in the same units as the wax study API.
   *
   * @param fluid destination fluid
   * @param cut input cut
   * @param plus whether to add a plus fraction
   */
  private static void addCut(SystemInterface fluid, JsonObject cut, boolean plus) {
    String name = cut.get("name").getAsString().replaceFirst("[+]$", "");
    double fraction = cut.get("moleFraction").getAsDouble();
    double mass = cut.get("molarMass_kg_mol").getAsDouble();
    double density = cut.get("density_g_cm3").getAsDouble();
    if (name.isEmpty() || fluid.hasComponent(name + "_PC") || !Double.isFinite(fraction + mass + density)
        || fraction <= 0 || mass <= 0 || density <= 0) {
      throw new IllegalArgumentException("Check name, moleFraction, molarMass_kg_mol and density_g_cm3 for " + name);
    }
    if (plus) {
      fluid.addPlusFraction(name, fraction, mass, density);
    } else {
      fluid.addTBPfraction(name, fraction, mass, density);
    }
  }

  /**
   * Verifies and reads one self-contained E300 deck without opening a host path.
   *
   * @param value exact object containing UTF-8 text and its lowercase SHA-256
   * @return imported process fluid
   * @throws NoSuchAlgorithmException if SHA-256 is unavailable
   */
  private static SystemInterface readEmbeddedE300(JsonElement value) throws NoSuchAlgorithmException {
    if (!value.isJsonObject()) {
      throw new IllegalArgumentException("e300 must be an object with text and sha256");
    }
    JsonObject asset = value.getAsJsonObject();
    if (asset.size() != 2 || !asset.has("text") || !asset.has("sha256") || !asset.get("text").isJsonPrimitive()
        || !asset.get("text").getAsJsonPrimitive().isString() || !asset.get("sha256").isJsonPrimitive()
        || !asset.get("sha256").getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException("e300 requires exactly string fields text and sha256");
    }
    byte[] bytes = asset.get("text").getAsString().getBytes(StandardCharsets.UTF_8);
    if (bytes.length == 0 || bytes.length > 2 * 1024 * 1024) {
      throw new IllegalArgumentException("e300.text must contain 1 to 2097152 UTF-8 bytes");
    }
    String expected = asset.get("sha256").getAsString();
    if (!expected.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("e300.sha256 must be 64 lowercase hexadecimal characters");
    }
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
    StringBuilder actual = new StringBuilder(64);
    for (byte item : digest) {
      actual.append(Character.forDigit((item >>> 4) & 0x0f, 16));
      actual.append(Character.forDigit(item & 0x0f, 16));
    }
    if (!expected.contentEquals(actual)) {
      throw new IllegalArgumentException("e300.sha256 does not match e300.text UTF-8 bytes");
    }
    return EclipseFluidReadWrite.readForProcess(bytes);
  }

  /**
   * Applies the mixing rule to a fluid, tolerating several encodings.
   *
   * <p>
   * Accepts an {@link neqsim.thermo.mixingrule.EosMixingRuleType} enum constant name (e.g. {@code "CLASSIC_TX_CPA"}), a
   * numeric mixing-rule value (e.g. {@code "10"}), or a plain name such as {@code "classic"}. If the value cannot be
   * resolved, a warning is recorded and the fluid falls back to the {@code "classic"} mixing rule so reconstruction can
   * continue.
   * </p>
   *
   * @param fluid the fluid to configure
   * @param mixingRule the mixing-rule token from the JSON definition
   */
  private void applyMixingRule(SystemInterface fluid, String mixingRule) {
    if (mixingRule == null || mixingRule.trim().isEmpty()) {
      fluid.setMixingRule("classic");
      return;
    }
    String token = mixingRule.trim();
    try {
      fluid.setMixingRule(Integer.parseInt(token));
      return;
    } catch (NumberFormatException nfe) {
      // Not a numeric value — fall through to name-based resolution.
    }
    try {
      fluid.setMixingRule(token);
    } catch (RuntimeException ex) {
      warnings.add("Unknown mixing rule '" + token + "', defaulting to classic: " + ex.getMessage());
      fluid.setMixingRule("classic");
    }
  }

  /**
   * Applies component property overrides to all matching components in a fluid.
   *
   * @param fluid the fluid to update
   * @param componentProperties component property definitions from JSON
   */
  private void applyComponentProperties(SystemInterface fluid, JsonArray componentProperties) {
    Map<String, String> nameMap = createComponentNameMap(fluid);
    for (int i = 0; i < componentProperties.size(); i++) {
      JsonObject props = componentProperties.get(i).getAsJsonObject();
      if (!props.has("name")) {
        continue;
      }
      String mappedName = nameMap.get(props.get("name").getAsString());
      if (mappedName != null) {
        applyComponentPropertiesToName(fluid, mappedName, props);
      }
    }
  }

  /**
   * Creates a map from exported component names to actual names used in the rebuilt fluid.
   *
   * @param fluid the rebuilt fluid
   * @return a component-name lookup map
   */
  private Map<String, String> createComponentNameMap(SystemInterface fluid) {
    Map<String, String> nameMap = new HashMap<String, String>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      String sysName = fluid.getPhase(0).getComponent(i).getComponentName();
      nameMap.put(sysName, sysName);
      if (sysName.endsWith("_PC")) {
        nameMap.put(sysName.substring(0, sysName.length() - 3), sysName);
      }
    }
    return nameMap;
  }

  /**
   * Applies component property overrides to a component selected by component index.
   *
   * @param fluid the fluid to update
   * @param componentIndex the component index in each phase
   * @param props the property definitions to apply
   */
  private void applyComponentPropertiesToIndex(SystemInterface fluid, int componentIndex, JsonObject props) {
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      try {
        applyComponentProperties(fluid.getPhase(phase).getComponent(componentIndex), props);
      } catch (Exception ex) {
        logger.debug("Could not apply component properties to phase {} component index {}", phase, componentIndex, ex);
      }
    }
  }

  /**
   * Applies component property overrides to a component selected by component name.
   *
   * @param fluid the fluid to update
   * @param componentName the component name used in the rebuilt fluid
   * @param props the property definitions to apply
   */
  private void applyComponentPropertiesToName(SystemInterface fluid, String componentName, JsonObject props) {
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      try {
        applyComponentProperties(fluid.getPhase(phase).getComponent(componentName), props);
      } catch (Exception ex) {
        logger.debug("Could not apply component properties to phase {} component {}", phase, componentName, ex);
      }
    }
  }

  /**
   * Applies scalar component property overrides to a component.
   *
   * @param component the component to update
   * @param props the property definitions to apply
   */
  private void applyComponentProperties(ComponentInterface component, JsonObject props) {
    if (props.has("molarMass")) {
      component.setMolarMass(props.get("molarMass").getAsDouble());
    }
    if (props.has("density")) {
      component.setNormalLiquidDensity(props.get("density").getAsDouble());
    } else if (props.has("normalLiquidDensity")) {
      component.setNormalLiquidDensity(props.get("normalLiquidDensity").getAsDouble());
    }
    if (props.has("Tc")) {
      component.setTC(props.get("Tc").getAsDouble());
    } else if (props.has("criticalTemperature")) {
      component.setTC(props.get("criticalTemperature").getAsDouble());
    }
    if (props.has("Pc")) {
      component.setPC(props.get("Pc").getAsDouble());
    } else if (props.has("criticalPressure")) {
      component.setPC(props.get("criticalPressure").getAsDouble());
    }
    if (props.has("acentricFactor")) {
      component.setAcentricFactor(props.get("acentricFactor").getAsDouble());
    }
    if (props.has("normalBoilingPoint")) {
      component.setNormalBoilingPoint(props.get("normalBoilingPoint").getAsDouble());
    }
    if (props.has("criticalVolume")) {
      component.setCriticalVolume(props.get("criticalVolume").getAsDouble());
    }
    if (props.has("parachor")) {
      component.setParachorParameter(props.get("parachor").getAsDouble());
    } else if (props.has("parachorParameter")) {
      component.setParachorParameter(props.get("parachorParameter").getAsDouble());
    }
    if (props.has("racketZ")) {
      component.setRacketZ(props.get("racketZ").getAsDouble());
    }
    if (props.has("volumeCorrection")) {
      component.setVolumeCorrectionConst(props.get("volumeCorrection").getAsDouble());
    } else if (props.has("volumeShift")) {
      component.setVolumeCorrectionConst(props.get("volumeShift").getAsDouble());
    }
    if (props.has("omegaA") && component instanceof ComponentEos) {
      ((ComponentEos) component).setOmegaA(props.get("omegaA").getAsDouble());
    }
  }

  /**
   * Creates a SystemInterface based on the model type string.
   *
   * @param model the model name (e.g., "SRK", "PR", "CPA")
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return the created fluid system, or null if unknown model
   */
  private SystemInterface createFluidByModel(String model, double temperature, double pressure) {
    switch (model) {
    case "SRK":
      return new SystemSrkEos(temperature, pressure);
    case "PR":
      return new SystemPrEos(temperature, pressure);
    case "PR_LK":
    case "PR-LK":
    case "PRLK":
      return new SystemPrLeeKeslerEos(temperature, pressure);
    case "CPA":
      return new SystemSrkCPAstatoil(temperature, pressure);
    case "GERG2008":
      return new SystemGERG2008Eos(temperature, pressure);
    case "PCSAFT":
      return new SystemPCSAFT(temperature, pressure);
    case "UMRPRU":
      return new SystemUMRPRUMCEos(temperature, pressure);
    default:
      return null;
    }
  }

  /**
   * Pass 1: Creates a unit (no wiring) and registers it.
   *
   * @param process the process system
   * @param unitDef the JSON definition
   * @param defaultFluid the default fluid
   * @param index the unit index
   */
  private void createUnit(ProcessSystem process, JsonObject unitDef, SystemInterface defaultFluid, int index) {
    if (!unitDef.has("type")) {
      errors.add(new SimulationResult.ErrorDetail("MISSING_TYPE", "Unit at index " + index + " has no 'type' field",
          null, "Add a 'type' field (e.g., 'Stream', 'Separator', 'Compressor')"));
      return;
    }

    String type = unitDef.get("type").getAsString();
    String name = unitDef.has("name") ? unitDef.get("name").getAsString() : type + "_" + (index + 1);

    if ("Stream".equalsIgnoreCase(type) && unitDef.has("outletOf")) {
      // The stream is an outlet of another unit; it is attached once that unit exists (see wireOutletAlias).
      return;
    }

    try {
      ProcessEquipmentInterface equipment;

      if ("Stream".equalsIgnoreCase(type)) {
        equipment = createStream(name, unitDef, defaultFluid);
      } else if (JsonRefrigerationSystem.isRefrigerationType(type)) {
        equipment = JsonRefrigerationSystem.create(name, unitDef, namedEquipment);
      } else if ("StreamTransition".equalsIgnoreCase(type)) {
        String ref = unitDef.has("fluidRef") ? unitDef.get("fluidRef").getAsString() : "";
        SystemInterface destination = namedFluids.get(ref);
        if (destination == null) {
          errors.add(new SimulationResult.ErrorDetail("UNKNOWN_TRANSITION_FLUID",
              "No destination fluid '" + ref + "' for transition '" + name + "'", name,
              "Define the receiving model in fluids and reference it with fluidRef"));
          return;
        }
        StreamTransition transition = new StreamTransition(name);
        transition.setOutletStream(new Stream(name + " out", destination.clone()));
        transitions.add(transition);
        equipment = transition;
      } else if ("GasTurbineUnit".equalsIgnoreCase(type)
          && (unitDef.has("catalogModel") || unitDef.has("compressors") || unitDef.has("shaft"))) {
        GasTurbineUnit turbine = new GasTurbineUnit(name);
        if (!unitDef.has("catalogModel")) {
          throw new IllegalArgumentException("A configured turbine requires catalogModel");
        }
        turbine.setSpec(GasTurbineCatalog.get(unitDef.get("catalogModel").getAsString()));
        java.util.Set<String> loads = new java.util.HashSet<>();
        JsonArray compressors = unitDef.has("compressors") ? unitDef.getAsJsonArray("compressors") : new JsonArray();
        for (JsonElement element : compressors) {
          String load = element.getAsString();
          if (!loads.add(load) || !(namedEquipment.get(load) instanceof Compressor)) {
            throw new IllegalArgumentException("Expected a unique preceding compressor: " + load);
          }
          turbine.addPowerConsumer((Compressor) namedEquipment.get(load));
        }
        if (unitDef.has("shaft")) {
          JsonObject shaft = unitDef.getAsJsonObject("shaft");
          if (loads.isEmpty()) {
            throw new IllegalArgumentException("A dynamic shaft requires at least one compressor");
          }
          turbine.configureShaft(shaft.get("ratedRpm").getAsDouble(), shaft.get("minRpm").getAsDouble(),
              shaft.get("maxRpm").getAsDouble(), shaft.get("inertiaKgM2").getAsDouble(),
              shaft.get("droop").getAsDouble(), shaft.get("strokeRatePerS").getAsDouble());
          turbine.setCalculateSteadyState(false);
        }
        equipment = turbine;
      } else if ("Calculator".equalsIgnoreCase(type) && unitDef.has("properties")
          && unitDef.getAsJsonObject("properties").has("calculationType")
          && "antiSurge".equalsIgnoreCase(unitDef.getAsJsonObject("properties").get("calculationType").getAsString())) {
        equipment = new AntiSurgeCalculator(name);
      } else if ("DistillationColumn".equalsIgnoreCase(type) || "Column".equalsIgnoreCase(type)) {
        equipment = createDistillationColumn(name, unitDef);
      } else {
        equipment = EquipmentFactory.createEquipment(name, type);
        if (equipment instanceof PLEM && unitDef.has("properties")
            && unitDef.getAsJsonObject("properties").has("numberOfSlots")) {
          ((PLEM) equipment).setNumberOfSlots(unitDef.getAsJsonObject("properties").get("numberOfSlots").getAsInt());
        }
        if (equipment instanceof SubseaManifold && unitDef.has("properties")) {
          JsonObject properties = unitDef.getAsJsonObject("properties");
          SubseaManifold manifold = (SubseaManifold) equipment;
          if (properties.has("numberOfSlots")) {
            manifold.setNumberOfSlots(properties.get("numberOfSlots").getAsInt());
          }
          if (properties.has("hasTestHeader")) {
            manifold.setHasTestHeader(properties.get("hasTestHeader").getAsBoolean());
          }
        }
      }

      if (equipment != null) {
        if (unitDef.has("tagName")) {
          equipment.setTagName(unitDef.get("tagName").getAsString());
        }
        // Special handling for Splitter: set split number before wiring
        // so that setInletStream creates the right number of split streams
        if (equipment instanceof Splitter && unitDef.has("properties")) {
          JsonObject props = unitDef.getAsJsonObject("properties");
          if (props.has("flowRates")) {
            int nSplits = props.getAsJsonArray("flowRates").size();
            ((Splitter) equipment).setSplitNumber(nSplits);
          } else if (props.has("splitFactors")) {
            int nSplits = props.getAsJsonArray("splitFactors").size();
            ((Splitter) equipment).setSplitNumber(nSplits);
          }
        }

        // Special handling for Recycle: create a guess stream so downstream
        // units can reference RCY.outlet before the Recycle is wired. Seed it at
        // a near-zero flow so recycle loops build up from ~0 and converge on the
        // outer auto-run passes instead of starting at the full default-fluid
        // flow, which can make cross-connected loops diverge (runaway flow).
        // With an explicit outlet, wait for the named stream. A consumer wired to a temporary
        // guess would retain that object even after the recycle starts updating the real stream.
        if (equipment instanceof Recycle && defaultFluid != null && !unitDef.has("outlet")) {
          SystemInterface guessFluid = defaultFluid.clone();
          StreamInterface guessStream = new Stream(name + "_guess", guessFluid);
          try {
            guessStream.setFlowRate(1.0e-6, "kg/hr");
          } catch (Exception ignore) {
            // If flow cannot be set (e.g. empty fluid), leave the clone as-is.
          }
          ((Recycle) equipment).setOutletStream(guessStream);
        }

        // Apply properties only for Streams (they don't need wiring).
        // Non-stream properties (e.g. outletPressure) are applied after wiring
        // because they may reference the outlet stream which needs an inlet first.
        if ("Stream".equalsIgnoreCase(type) && unitDef.has("properties")) {
          applyProperties(equipment, unitDef.getAsJsonObject("properties"));
        }

        process.add(equipment);
        namedEquipment.put(name, equipment);
      }
    } catch (Exception e) {
      errors.add(new SimulationResult.ErrorDetail(
          JsonRefrigerationSystem.isRefrigerationType(type) ? "INVALID_REFRIGERATION_CONFIGURATION" : "UNIT_ERROR",
          "Failed to create unit '" + name + "' (type: " + type + "): " + e.getMessage(), name,
          "Check the unit definition and ensure all required fields are present"));
    }
  }

  /**
   * Creates a DistillationColumn from its JSON definition, extracting tray count and condenser/reboiler flags from
   * properties.
   *
   * @param name the column name
   * @param unitDef the JSON definition
   * @return the created DistillationColumn
   */
  private ProcessEquipmentInterface createDistillationColumn(String name, JsonObject unitDef) {
    int numberOfTrays = 5;
    boolean hasReboiler = true;
    boolean hasCondenser = true;

    JsonObject props = unitDef.has("properties") ? unitDef.getAsJsonObject("properties") : null;
    if (props != null) {
      if (props.has("numberOfTrays")) {
        numberOfTrays = props.get("numberOfTrays").getAsInt();
      }
      if (props.has("hasReboiler")) {
        hasReboiler = props.get("hasReboiler").getAsBoolean();
      }
      if (props.has("hasCondenser")) {
        hasCondenser = props.get("hasCondenser").getAsBoolean();
      }
    }

    DistillationColumn column = new DistillationColumn(name, numberOfTrays, hasReboiler, hasCondenser);
    if (props != null) {
      configureDistillationColumn(column, name, props, hasCondenser, hasReboiler);
    }
    return column;
  }

  /**
   * Applies column-specific specifications (feed tray, operating pressures, and condenser/reboiler reflux or duty) from
   * the column JSON. These specs cannot be set by the generic reflection-based {@link #applyProperties} because the
   * reflux ratio and duties live on the nested condenser/reboiler trays; they are therefore handled explicitly here and
   * skipped in {@link #applyProperties}.
   *
   * @param column the distillation column to configure
   * @param name the column name (used to store the feed-tray for later wiring)
   * @param props the column properties JSON object
   * @param hasCondenser whether the column has a condenser
   * @param hasReboiler whether the column has a reboiler
   */
  private void configureDistillationColumn(DistillationColumn column, String name, JsonObject props,
      boolean hasCondenser, boolean hasReboiler) {
    if (props.has("feedTray")) {
      columnFeedTrays.put(name, props.get("feedTray").getAsInt());
    }
    if (props.has("feedTrays") && props.get("feedTrays").isJsonArray()) {
      List<Integer> feedTrays = new ArrayList<>();
      for (JsonElement tray : props.getAsJsonArray("feedTrays")) {
        feedTrays.add(tray.getAsInt());
      }
      columnFeedTrayLists.put(name, feedTrays);
    }
    try {
      if (hasCondenser && props.has("condenserTemperature")) {
        column.getCondenser().setOutletTemperature(fluidTemperatureK(props.get("condenserTemperature")));
      }
      if (hasReboiler && props.has("reboilerTemperature")) {
        column.getReboiler().setOutletTemperature(fluidTemperatureK(props.get("reboilerTemperature")));
      }
    } catch (RuntimeException ex) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_COLUMN_TEMPERATURE",
          "Could not set condenser or reboiler temperature on column " + name + ": " + ex.getMessage(), name,
          "Specify a temperature in kelvin or a [value, unit] pair"));
    }
    for (String key : new String[] {"topPressure", "bottomPressure"}) {
      if (!props.has(key)) {
        continue;
      }
      JsonElement value = props.get(key);
      try {
        if (value.isJsonArray() && value.getAsJsonArray().size() != 2) {
          throw new IllegalArgumentException("Expected a [value, unit] pair");
        }
        double pressure = fluidPressureBara(value);
        if (!Double.isFinite(pressure) || pressure <= 0) {
          throw new IllegalArgumentException("Absolute pressure must be finite and positive");
        }
        if ("topPressure".equals(key)) {
          column.setTopPressure(pressure);
        } else {
          column.setBottomPressure(pressure);
        }
      } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException ex) {
        errors.add(new SimulationResult.ErrorDetail("INVALID_COLUMN_PRESSURE",
            "Could not set " + key + " on column " + name + ": " + ex.getMessage(), name,
            "Specify pressure in bara or a [value, unit] pair"));
      }
    }
    if (hasCondenser && props.has("refluxRatio")) {
      if (props.has("condenserTemperature")) {
        warnings.add("Column '" + name + "': condenserTemperature is not used, because refluxRatio is given. "
            + "The condenser temperature is then a result, see condenserTemperature_C in the report.");
      }
      try {
        column.getCondenser().setRefluxRatio(props.get("refluxRatio").getAsDouble());
      } catch (RuntimeException ex) {
        warnings.add("Could not set reflux ratio on column " + name + ": " + ex.getMessage());
      }
    }
    if (hasCondenser && props.has("condenserDuty")) {
      try {
        column.getCondenser().setHeatInput(props.get("condenserDuty").getAsDouble());
      } catch (RuntimeException ex) {
        warnings.add("Could not set condenser duty on column " + name + ": " + ex.getMessage());
      }
    }
    if (hasReboiler && props.has("reboilerDuty")) {
      try {
        column.getReboiler().setHeatInput(props.get("reboilerDuty").getAsDouble());
      } catch (RuntimeException ex) {
        warnings.add("Could not set reboiler duty on column " + name + ": " + ex.getMessage());
      }
    }
  }

  /**
   * Reports an unwired unit as a warning (not a hard error). Extracts reference details so the user knows which
   * connections could not be resolved.
   *
   * @param name the unit name
   * @param unitDef the JSON definition
   */
  private void reportUnwiredUnit(String name, JsonObject unitDef) {
    ProcessEquipmentInterface unit = namedEquipment.get(name);
    if (unit instanceof Recycle && unitDef.has("outlet") && ((Recycle) unit).getOutletStream() == null) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_RECYCLE_OUTLET",
          "Cannot resolve recycle outlet '" + unitDef.get("outlet").getAsString() + "' for '" + name + "'", name,
          "Name an existing tear stream or omit outlet to use the default fluid guess"));
    }
    if (unitDef.has("inlets")) {
      for (JsonElement inletElem : unitDef.getAsJsonArray("inlets")) {
        reportIfUnresolved(inletElem.getAsString(), name);
      }
    } else if (unitDef.has("inlet")) {
      reportIfUnresolved(unitDef.get("inlet").getAsString(), name);
    } else if (unitDef.has("outletOf")) {
      reportIfUnresolved(unitDef.get("outletOf").getAsString(), name);
    }
  }

  /**
   * Records a warning and a run error when a stream reference of an unwired unit cannot be resolved.
   *
   * @param inletRef stream reference from the JSON definition
   * @param unitName name of the unit that needs the stream
   */
  private void reportIfUnresolved(String inletRef, String unitName) {
    if (resolveStreamReference(inletRef) != null) {
      return;
    }
    warnings.add("Unresolved inlet '" + inletRef + "' for unit '" + unitName
        + "' (source may be in sub-flowsheet or skipped operation)");
    addUnresolvedInletError(inletRef, unitName);
  }

  /**
   * Stores the error that a run returns for one unresolved inlet reference.
   *
   * @param inletRef stream reference from the JSON definition
   * @param unitName name of the unit that needs the stream
   */
  private void addUnresolvedInletError(String inletRef, String unitName) {
    unresolvedInlets.add(new SimulationResult.ErrorDetail("UNRESOLVED_INLET",
        "Unit '" + unitName + "' has no stream for its inlet '" + inletRef + "', so the process was not run", unitName,
        "Use the name of a unit in 'process', or unit.port for one of several outlets"));
  }

  /**
   * Reads whether the definition accepts a run of the connected part of an incomplete flowsheet.
   *
   * @param root root JSON object
   * @return true only when the field is present and true
   */
  private static boolean allowsUnresolvedInlets(JsonObject root) {
    JsonElement value = root.get(ALLOW_UNRESOLVED_INLETS);
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
  }

  /**
   * Checks whether a unit definition needs inlet wiring.
   *
   * @param unitDef the JSON definition
   * @return true if the unit has inlet references that need to be resolved
   */
  private boolean needsWiring(JsonObject unitDef) {
    return unitDef.has("inlet") || unitDef.has("inlets") || unitDef.has("outletOf");
  }

  /**
   * Attaches a stream that is an outlet of another unit to the process under its own name.
   *
   * @param name the name the stream unit shall have
   * @param unitDef the JSON definition holding the {@code outletOf} reference
   * @return true if the outlet was resolved and added; false if it cannot be resolved yet
   */
  private boolean wireOutletAlias(String name, JsonObject unitDef) {
    StreamInterface stream = resolveStreamReference(unitDef.get("outletOf").getAsString());
    if (stream == null || buildingProcess == null) {
      return false;
    }
    stream.setName(name);
    buildingProcess.add(stream);
    namedEquipment.put(name, stream);
    return true;
  }

  /**
   * Attempts to wire inlet references so downstream units can use this unit's outlets. The caller reports any units
   * that remain unwired after the final attempt.
   *
   * <p>
   * During the iterative wiring pass {@code allowPartial} is {@code false}, so a Mixer/Manifold with a not-yet-resolved
   * inlet (a forward reference to a unit that has not been wired) returns {@code false} and is retried on the next
   * iteration. This is essential for recycle loops and forward-referenced inlets. Only after the iterative pass has
   * exhausted progress is a final call made with {@code allowPartial=true}, which wires whatever inlets are available
   * (emitting a warning) so a Mixer with a genuinely missing inlet is kept rather than dropped.
   * </p>
   *
   * @param name the unit name
   * @param unitDef the JSON definition
   * @param allowPartial when true, a Mixer/Manifold is wired with whatever inlets resolve even if some are missing
   * @return true if the unit was wired (fully, or partially when {@code allowPartial} is true)
   */
  private boolean tryWireUnit(String name, JsonObject unitDef, boolean allowPartial) {
    if (unitDef.has("outletOf") && "Stream".equalsIgnoreCase(unitDef.get("type").getAsString())) {
      return wireOutletAlias(name, unitDef);
    }
    ProcessEquipmentInterface equipment = namedEquipment.get(name);
    if (equipment == null) {
      return false;
    }

    // Resolve the tear before the inlet. The inlet may depend on a mixer that needs this very
    // outlet to close the loop. Do not reattach inlets or reset the tear on later wiring passes.
    if (equipment instanceof Recycle && unitDef.has("outlet") && ((Recycle) equipment).getOutletStream() == null) {
      StreamInterface tearStream = resolveStreamReference(unitDef.get("outlet").getAsString());
      if (tearStream == null) {
        return false;
      }
      ((Recycle) equipment).setOutletStream(tearStream);
    }

    if (unitDef.has("inlets")) {
      JsonArray inletsArr = unitDef.getAsJsonArray("inlets");
      List<StreamInterface> resolved = new ArrayList<>();
      boolean allResolved = true;
      for (JsonElement inletElem : inletsArr) {
        StreamInterface stream = resolveStreamReference(inletElem.getAsString());
        if (stream == null) {
          allResolved = false;
        } else {
          resolved.add(stream);
        }
      }
      // For Mixer/Manifold: require ALL inlets to resolve during the iterative
      // pass (allowPartial=false) so forward-referenced / recycle inlets are
      // retried on later iterations. Only wire a partial set as a final
      // fallback (allowPartial=true) to keep the unit rather than drop it.
      // For HeatExchanger: need both sides.
      if (JsonStreamConnections.needsGasAndSolvent(equipment)) {
        if (!allResolved || resolved.size() != 2) {
          return false; // A wrong number of inlets is already reported by JsonStreamConnections.
        }
        wireAbsorber(equipment, resolved.get(0), resolved.get(1));
      } else if (equipment instanceof Ejector) {
        if (!allResolved || resolved.size() != 2) {
          return false; // A wrong number of inlets is already reported by JsonStreamConnections.
        }
        ((Ejector) equipment).setMotiveStream(resolved.get(0));
        ((Ejector) equipment).setSuctionStream(resolved.get(1));
      } else if (equipment instanceof Mixer || equipment instanceof Manifold) {
        if (allResolved) {
          for (StreamInterface stream : resolved) {
            wireInletStream(equipment, stream);
          }
        } else if (allowPartial && !resolved.isEmpty()) {
          List<String> dropped = new ArrayList<>();
          for (JsonElement inletElem : inletsArr) {
            String ref = inletElem.getAsString();
            StreamInterface stream = resolveStreamReference(ref);
            if (stream != null) {
              wireInletStream(equipment, stream);
            } else {
              dropped.add(ref);
            }
          }
          // Record the dropped references; a completion pass re-attaches any
          // that resolve once every unit has been created (a dropped forward
          // material stream would otherwise silently remove its mass and
          // components from the flowsheet).
          partialMixerDroppedInlets.put(name, dropped);
        } else {
          return false; // Retry on next iteration (forward/recycle reference)
        }
      } else if (equipment instanceof HeatExchanger || equipment instanceof MultiStreamHeatExchangerInterface) {
        if (!allResolved) {
          if (allowPartial) {
            errors.add(new SimulationResult.ErrorDetail("UNRESOLVED_EXCHANGER_SIDE",
                "Missing inlet on exchanger '" + name + "'", name, "Resolve all side inlet references"));
          }
          return false;
        }
        if (resolved.size() < 2 || (equipment instanceof HeatExchanger && resolved.size() != 2)) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_EXCHANGER_INLETS",
              "Invalid number of sides for exchanger '" + name + "': " + resolved.size(), name,
              "Use two ordered inlets for HeatExchanger and at least two for a multistream unit"));
          return true;
        }
        if (equipment instanceof HeatExchanger) {
          ((HeatExchanger) equipment).setFeedStream(0, resolved.get(0));
          ((HeatExchanger) equipment).setFeedStream(1, resolved.get(1));
        } else {
          wireMultiStreamExchanger((MultiStreamHeatExchangerInterface) equipment, resolved, unitDef);
        }
      } else if (allResolved) {
        for (StreamInterface stream : resolved) {
          wireInletStream(equipment, stream);
        }
      } else {
        return false; // Not all resolved yet
      }
    } else if (unitDef.has("inlet")) {
      StreamInterface stream = resolveStreamReference(unitDef.get("inlet").getAsString());
      if (stream == null) {
        return false;
      }
      wireInletStream(equipment, stream);
    }

    if (equipment instanceof SubseaManifold && unitDef.has("properties")
        && unitDef.getAsJsonObject("properties").has("wellRouting")) {
      SubseaManifold manifold = (SubseaManifold) equipment;
      for (Map.Entry<String, JsonElement> route : unitDef.getAsJsonObject("properties").getAsJsonObject("wellRouting")
          .entrySet()) {
        String well = route.getKey();
        String header = route.getValue().getAsString();
        if (manifold.getInletStreams().stream().noneMatch(stream -> stream.getName().equals(well))) {
          throw new IllegalArgumentException("Unknown inlet " + well + " on " + name);
        }
        if ("test".equals(header)) {
          manifold.routeToTest(well);
        } else if ("shut".equals(header)) {
          manifold.shutInWell(well);
        } else if (!"production".equals(header)) {
          throw new IllegalArgumentException("Expected production, test or shut for " + well);
        }
      }
    }

    // Apply all properties AFTER wiring (outlet stream now exists)
    if (unitDef.has("properties")) {
      JsonObject props = unitDef.getAsJsonObject("properties");
      // Handle split factors specially (Splitter needs inlet stream first)
      if (equipment instanceof Splitter && props.has("flowRates")) {
        JsonArray flowRates = props.getAsJsonArray("flowRates");
        double[] splitFlowRates = new double[flowRates.size()];
        for (int i = 0; i < flowRates.size(); i++) {
          splitFlowRates[i] = flowRates.get(i).getAsDouble();
        }
        String flowUnit = props.has("flowUnit") ? props.get("flowUnit").getAsString() : "mole/sec";
        ((Splitter) equipment).setFlowRates(splitFlowRates, flowUnit);
      } else if (equipment instanceof Splitter && props.has("splitFactors")) {
        JsonArray factors = props.getAsJsonArray("splitFactors");
        double[] splitFact = new double[factors.size()];
        for (int i = 0; i < factors.size(); i++) {
          splitFact[i] = factors.get(i).getAsDouble();
        }
        ((Splitter) equipment).setSplitFactors(splitFact);
      }
      if (equipment instanceof Splitter && props.has("splitNumber")) {
        checkSplitNumber((Splitter) equipment, props);
      }
      if (equipment instanceof ComponentSplitter && props.has("splitFactors")) {
        JsonArray factors = props.getAsJsonArray("splitFactors");
        double[] splitFact = new double[factors.size()];
        for (int i = 0; i < factors.size(); i++) {
          splitFact[i] = factors.get(i).getAsDouble();
        }
        if (props.has("splitBasis")) {
          ((ComponentSplitter) equipment).setSplitFactors(splitFact, props.get("splitBasis").getAsString());
        } else {
          ((ComponentSplitter) equipment).setSplitFactors(splitFact);
        }
      }
      if (equipment instanceof ComponentSplitter && props.has("componentSplitFactors")
          && props.get("componentSplitFactors").isJsonObject()
          && ((ComponentSplitter) equipment).getInletStream() != null) {
        // Factors keyed by component name take precedence: the component order of a rebuilt fluid can differ.
        ComponentSplitter componentSplitter = (ComponentSplitter) equipment;
        JsonObject byName = props.getAsJsonObject("componentSplitFactors");
        SystemInterface inletFluid = componentSplitter.getInletStream().getFluid();
        double[] byNameFactors = new double[inletFluid.getNumberOfComponents()];
        java.util.Arrays.fill(byNameFactors, 1.0);
        for (int k = 0; k < byNameFactors.length; k++) {
          String componentName = inletFluid.getComponent(k).getComponentName();
          if (byName.has(componentName)) {
            byNameFactors[k] = byName.get(componentName).getAsDouble();
          }
        }
        componentSplitter.setSplitFactors(byNameFactors);
      }
      if (equipment instanceof Manifold && props.has("splitFactors")) {
        JsonArray factors = props.getAsJsonArray("splitFactors");
        double[] splitFact = new double[factors.size()];
        for (int i = 0; i < factors.size(); i++) {
          splitFact[i] = factors.get(i).getAsDouble();
        }
        ((Manifold) equipment).setSplitFactors(splitFact);
      }
      // Handle Adjuster: wire adjusted/target variables by equipment reference
      if (equipment instanceof Adjuster && (props.has("adjustedEquipment") || props.has("targetEquipment"))) {
        wireAdjuster((Adjuster) equipment, props);
      }
      // Handle SetPoint: wire source/target variables by equipment reference
      if (equipment instanceof SetPoint && (props.has("sourceEquipment") || props.has("targetEquipment"))) {
        wireSetPoint((SetPoint) equipment, props);
      }
      if (equipment instanceof Calculator && (props.has("calculatorInputs") || props.has("calculatorOutput"))) {
        wireCalculator((Calculator) equipment, props);
      }
      if (equipment instanceof SubseaManifold) {
        props = props.deepCopy();
        props.remove("numberOfSlots");
        props.remove("hasTestHeader");
        props.remove("wellRouting");
      }
      applyProperties(equipment, props);
    }

    return true;
  }

  /**
   * Reports a splitNumber that contradicts the number of split factors or outlet flow rates. Applying it would discard
   * the split that the user gave.
   *
   * @param splitter splitter with its factors or flow rates already applied
   * @param props properties of the splitter, with a splitNumber
   */
  private void checkSplitNumber(Splitter splitter, JsonObject props) {
    String splitField = props.has("flowRates") ? "flowRates" : "splitFactors";
    if (!props.has(splitField) || !props.get("splitNumber").isJsonPrimitive()
        || !props.getAsJsonPrimitive("splitNumber").isNumber()) {
      return;
    }
    int outlets = props.getAsJsonArray(splitField).size();
    if (props.get("splitNumber").getAsDouble() != outlets) {
      errors.add(new SimulationResult.ErrorDetail("SPLIT_NUMBER_MISMATCH",
          "Splitter '" + splitter.getName() + "' has splitNumber " + props.get("splitNumber").getAsString() + " but "
              + outlets + " values in " + splitField,
          splitter.getName(), "Give one value per outlet in " + splitField + ", or leave out splitNumber"));
    }
  }

  /**
   * Connects the feeds of an absorber. These units do not use the inlet of the separator class they extend.
   *
   * @param absorber TEG or amine absorber
   * @param gas gas feed
   * @param solvent lean solvent feed
   */
  private void wireAbsorber(ProcessEquipmentInterface absorber, StreamInterface gas, StreamInterface solvent) {
    if (absorber instanceof SimpleAmineAbsorber) {
      ((SimpleAmineAbsorber) absorber).setSourGasInStream(gas);
      ((SimpleAmineAbsorber) absorber).setLeanAmineInStream(solvent);
    } else {
      ((SimpleTEGAbsorber) absorber).addGasInStream(gas);
      ((SimpleTEGAbsorber) absorber).addSolventInStream(solvent);
    }
  }

  /**
   * Creates a Stream from its JSON definition.
   *
   * @param name the stream name
   * @param unitDef the JSON definition
   * @param defaultFluid the default fluid
   * @return the created stream
   */
  private ProcessEquipmentInterface createStream(String name, JsonObject unitDef, SystemInterface defaultFluid) {
    // Determine which fluid to use
    SystemInterface fluid = defaultFluid;
    if (unitDef.has("fluidRef")) {
      String fluidRef = unitDef.get("fluidRef").getAsString();
      fluid = namedFluids.get(fluidRef);
      if (fluid == null) {
        errors.add(new SimulationResult.ErrorDetail("FLUID_NOT_FOUND",
            "Fluid reference '" + fluidRef + "' not found for stream '" + name + "'", name,
            "Define the fluid in the 'fluids' section first"));
        return null;
      }
    }

    if (fluid == null) {
      errors.add(new SimulationResult.ErrorDetail("NO_FLUID", "No fluid defined for stream '" + name + "'", name,
          "Define a 'fluid' section or set 'fluidRef' on the stream"));
      return null;
    }

    // Clone fluid so each stream gets its own instance
    SystemInterface streamFluid = fluid.clone();

    // Apply a per-stream molar composition when provided so each feed can carry
    // its own composition instead of sharing the default fluid's composition.
    // Accepts either a top-level "composition" object or one nested under
    // "properties", e.g. { "composition": { "methane": 0.8, "ethane": 0.2 } }.
    JsonObject compositionObj = null;
    if (unitDef.has("composition") && unitDef.get("composition").isJsonObject()) {
      compositionObj = unitDef.getAsJsonObject("composition");
    } else if (unitDef.has("properties") && unitDef.get("properties").isJsonObject()) {
      JsonObject props = unitDef.getAsJsonObject("properties");
      if (props.has("composition") && props.get("composition").isJsonObject()) {
        compositionObj = props.getAsJsonObject("composition");
      }
    }
    if (compositionObj != null) {
      applyStreamComposition(streamFluid, compositionObj, name);
    }

    Stream stream = new Stream(name, streamFluid);

    return stream;
  }

  /**
   * Applies a per-stream molar composition to a stream fluid.
   *
   * <p>
   * Component names in the JSON composition object are matched to the fluid's components tolerantly. Matching is tried
   * in order: (1) exact case-insensitive, then (2) a normalised form that removes a trailing {@code "_PC"} suffix
   * (appended by {@link neqsim.thermo.system.SystemInterface#addTBPfraction}) and any {@code '*'} characters. This lets
   * a stream composition that names a pseudo-component {@code "WC6*"} match the fluid component {@code "WC6_PC"} that
   * {@code addTBPfraction("WC6", ...)} produced, and {@code "22-Mpropane"} match {@code "22-Mpropane_PC"}. Normalised
   * matching is only used when the normalised fluid name is unambiguous (no two fluid components share it). Unmatched
   * names and non-positive values are ignored (a warning is recorded). The resulting mole-fraction vector is applied
   * with {@link neqsim.thermo.system.SystemInterface#setMolarComposition(double[])}, which normalises internally, so
   * the values need not sum to 1.
   * </p>
   *
   * @param streamFluid the cloned stream fluid to update (not null)
   * @param compositionObj the JSON object mapping component name to mole fraction (not null)
   * @param streamName the stream name, used only for warning messages
   */
  private void applyStreamComposition(SystemInterface streamFluid, JsonObject compositionObj, String streamName) {
    int n = streamFluid.getNumberOfComponents();
    Map<String, Integer> index = new HashMap<>();
    // Normalised index: pseudo-component tolerant lookup (strip "_PC"/"*"). A normalised key that maps to more than
    // one component is marked ambiguous (-1) so it is never used, to avoid silently mixing distinct pseudo-components.
    Map<String, Integer> normIndex = new HashMap<>();
    for (int i = 0; i < n; i++) {
      String rawName = streamFluid.getComponent(i).getName();
      String lower = rawName.toLowerCase(java.util.Locale.ROOT);
      index.put(lower, i);
      // Water alias: NeqSim's E300 reader (EclipseFluidReadWrite) maps the CNAMES entry
      // "H2O"/"WATER" to the canonical component name "water". Exporters (e.g. UniSim) name
      // water "H2O" in stream compositions, so register the reciprocal alias here to keep a
      // "H2O" composition entry matching the fluid's "water" component (and vice versa).
      // Without it the dominant water fraction is silently dropped, collapsing a water stream
      // to trace light ends (wrong MW/density) and destabilising downstream convergence.
      if ("water".equals(lower)) {
        index.put("h2o", i);
      } else if ("h2o".equals(lower)) {
        index.put("water", i);
      }
      String norm = normalizeComponentName(rawName);
      if (normIndex.containsKey(norm)) {
        normIndex.put(norm, -1);
      } else {
        normIndex.put(norm, i);
      }
    }
    double[] z = new double[n];
    double total = 0.0;
    List<String> unmatched = new ArrayList<>();
    for (Map.Entry<String, JsonElement> entry : compositionObj.entrySet()) {
      String key = entry.getKey();
      double val;
      try {
        val = entry.getValue().getAsDouble();
      } catch (RuntimeException ex) {
        continue;
      }
      if (val <= 0.0) {
        continue;
      }
      Integer idx = index.get(key.toLowerCase(java.util.Locale.ROOT));
      if (idx == null) {
        Integer normIdx = normIndex.get(normalizeComponentName(key));
        if (normIdx != null && normIdx.intValue() >= 0) {
          idx = normIdx;
        }
      }
      if (idx == null) {
        unmatched.add(key);
        continue;
      }
      z[idx] += val;
      total += val;
    }
    if (total <= 0.0) {
      warnings.add("Stream '" + streamName + "' composition ignored — no components matched the fluid");
      return;
    }
    streamFluid.setMolarComposition(z);
    if (!unmatched.isEmpty()) {
      warnings.add("Stream '" + streamName + "' composition: unmatched components ignored: " + unmatched);
    }
  }

  /**
   * Normalises a component name for tolerant pseudo-component matching.
   *
   * <p>
   * Lower-cases the name (root locale), removes a trailing {@code "_pc"} suffix (appended by
   * {@link neqsim.thermo.system.SystemInterface#addTBPfraction}), and removes any {@code '*'} characters (used by some
   * exporters to mark hypothetical/pseudo components). Hyphens and other characters are preserved so distinct lumps
   * such as {@code "WC11-C12"} and {@code "WC13-C14"} remain distinguishable.
   * </p>
   *
   * @param name the raw component name (not null)
   * @return the normalised name used for tolerant matching
   */
  private static String normalizeComponentName(String name) {
    String s = name.toLowerCase(java.util.Locale.ROOT).replace("*", "");
    if (s.endsWith("_pc")) {
      s = s.substring(0, s.length() - 3);
    }
    return s;
  }

  /**
   * Connects all sides in one pass after resolving every inlet.
   *
   * @param exchanger multistream exchanger
   * @param feeds ordered inlet streams
   * @param unitDef equipment definition with optional explicit stream roles and outlet specifications
   */
  private void wireMultiStreamExchanger(MultiStreamHeatExchangerInterface exchanger, List<StreamInterface> feeds,
      JsonObject unitDef) {
    JsonObject props = unitDef.getAsJsonObject("properties");
    if (props == null || !props.has("streamSpecs")) {
      for (StreamInterface feed : feeds) {
        exchanger.addInStream(feed);
      }
      return;
    }
    if (!(exchanger instanceof MultiStreamHeatExchanger2) || !props.get("streamSpecs").isJsonArray()
        || props.getAsJsonArray("streamSpecs").size() != feeds.size()) {
      errors.add(
          new SimulationResult.ErrorDetail("INVALID_EXCHANGER_SPECS", "Invalid streamSpecs for " + exchanger.getName(),
              exchanger.getName(), "Provide one spec per MultiStreamHeatExchanger2 inlet"));
      return;
    }
    JsonArray specs = props.getAsJsonArray("streamSpecs");
    for (int i = 0; i < feeds.size(); i++) {
      JsonObject spec = specs.get(i).isJsonObject() ? specs.get(i).getAsJsonObject() : new JsonObject();
      String role = spec.has("role") && spec.get("role").isJsonPrimitive() ? spec.get("role").getAsString() : "";
      JsonElement temp = spec.get("outletTemperatureC");
      if (!("hot".equals(role) || "cold".equals(role)) || (temp != null && !(temp.isJsonPrimitive()
          && temp.getAsJsonPrimitive().isNumber() && Double.isFinite(temp.getAsDouble())))) {
        errors.add(new SimulationResult.ErrorDetail("INVALID_EXCHANGER_SPECS", "Invalid streamSpecs entry at side " + i,
            exchanger.getName(), "Specify role hot or cold and an optional numeric outletTemperatureC"));
        return;
      }
      ((MultiStreamHeatExchanger2) exchanger).addInStreamMSHE(feeds.get(i), role,
          temp == null ? null : temp.getAsDouble());
    }
  }

  /**
   * Resolve splitter outlets without the generic first-outlet fallback. Forward references can be retried until the
   * splitter has been wired and its outlet count is known.
   *
   * @param unit splitter or component splitter
   * @param port lower-case outlet alias
   * @param ref original reference for diagnostics
   * @return the requested branch, or null if unavailable
   */
  private StreamInterface splitterOutlet(ProcessEquipmentInterface unit, String port, String ref) {
    List<StreamInterface> outlets = unit.getOutletStreams();
    if (unit.getInletStreams().isEmpty() || outlets.isEmpty()) {
      return null;
    }
    if ("out".equals(port) || "outlet".equals(port) || "outstream".equals(port)) {
      return outlets.get(0);
    }
    String prefix = port.startsWith("splitstream_") ? "splitstream_" : "split";
    if (port.startsWith(prefix)) {
      String suffix = port.substring(prefix.length());
      if (suffix.matches("[0-9]+")) {
        try {
          int index = Integer.parseInt(suffix);
          if (index < outlets.size()) {
            return outlets.get(index);
          }
        } catch (NumberFormatException overflow) {
          // An index outside the integer range is also an invalid port.
        }
      }
    }
    String message = "Invalid splitter port '" + ref + "' on " + unit.getName();
    if (errors.stream().noneMatch(error -> message.equals(error.getMessage()))) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_SPLITTER_PORT", message, unit.getName(),
          "Use " + unit.getName() + ".splitN with a zero-based index from 0 to " + (outlets.size() - 1)));
    }
    return null;
  }

  /**
   * Resolves a stream reference string to an actual StreamInterface.
   *
   * <p>
   * Supports the following reference formats:
   * <ul>
   * <li>"unitName" — resolves to the default outlet stream</li>
   * <li>"unitName.gasOut" — resolves to gas outlet of a separator</li>
   * <li>"unitName.liquidOut" — resolves to liquid outlet of a separator</li>
   * <li>"unitName.outlet" — resolves to the outlet stream</li>
   * <li>"unitName.outlet1", "unitName.split1", "unitName.hx1" — resolves to the outlet with this number</li>
   * <li>"unitName.permeate" — resolves to the outlet with the getter {@code getPermeateStream}</li>
   * </ul>
   *
   * @param ref the stream reference string
   * @return the resolved stream, or null if not found
   */
  private StreamInterface resolveStreamReference(String ref) {
    String unitName;
    String port = "outlet"; // default
    String normalizedRef = ref == null ? "" : ref.trim();

    if (normalizedRef.contains(".")) {
      String[] parts = normalizedRef.split("\\.", 2);
      unitName = parts[0].trim();
      port = parts[1].trim().toLowerCase();
    } else {
      unitName = normalizedRef;
    }

    ProcessEquipmentInterface unit = namedEquipment.get(unitName);
    if (unit == null) {
      return null;
    }

    if (unit instanceof Splitter || unit instanceof ComponentSplitter) {
      return splitterOutlet(unit, port, normalizedRef);
    }
    if (unit instanceof SubseaManifold) {
      if ("test".equals(port) || "production".equals(port) || "outlet".equals(port) || "out".equals(port)) {
        return ((SubseaManifold) unit).bindHeader("test".equals(port));
      }
      return null;
    }
    boolean mainOutlet = JsonStreamConnections.isMainOutlet(port);
    if (unit instanceof StreamInterface) {
      return mainOutlet ? (StreamInterface) unit : null;
    }
    if (mainOutlet) {
      return mainOutlet(unit);
    }
    // A numbered or named port must exist on the unit. Never fall back to another outlet: the flowsheet would run
    // with the wrong product. JsonStreamConnections reports a port that the equipment type does not have.
    java.util.regex.Matcher numbered = NUMBERED_PORT.matcher(port);
    if (!numbered.matches()) {
      return JsonStreamConnections.namedOutlet(unit, port);
    }
    try {
      return numberedOutlet(unit, numbered.group(1), Integer.parseInt(numbered.group(2)));
    } catch (NumberFormatException overflow) {
      return null; // The number is outside the integer range, so there is no such outlet.
    }
  }

  /**
   * Gets an outlet by its number.
   *
   * @param unit equipment that owns the outlet
   * @param kind lower-case port name in front of the number
   * @param index zero-based outlet number
   * @return the stream, or null if the unit has no such outlet or has not created it yet
   */
  private StreamInterface numberedOutlet(ProcessEquipmentInterface unit, String kind, int index) {
    try {
      if (kind.startsWith("split")) {
        return (StreamInterface) unit.getClass().getMethod("getSplitStream", int.class).invoke(unit, index);
      }
      if (unit instanceof HeatExchanger) {
        return ((HeatExchanger) unit).getOutStream(index);
      }
      if (unit instanceof MultiStreamHeatExchangerInterface) {
        return ((MultiStreamHeatExchangerInterface) unit).getOutStream(index);
      }
      return "outlet".equals(kind) ? unit.getOutletStreams().get(index) : null;
    } catch (ReflectiveOperationException | RuntimeException notAvailable) {
      return null;
    }
  }

  /**
   * Gets the outlet for a reference without a port, or with the port out, outlet or outStream. This is the first outlet
   * of a unit that has several.
   *
   * @param unit equipment that owns the outlet
   * @return the stream, or null if the unit has not created it yet
   */
  private StreamInterface mainOutlet(ProcessEquipmentInterface unit) {
    try {
      if (unit instanceof MultiStreamHeatExchangerInterface) {
        List<StreamInterface> sides = unit.getOutletStreams();
        return sides.isEmpty() ? null : sides.get(0);
      }
      // HeatExchanger uses getOutStream(int) instead of getOutletStream()
      if (unit instanceof HeatExchanger) {
        return ((HeatExchanger) unit).getOutStream(0);
      }
      return (StreamInterface) unit.getClass().getMethod("getOutletStream").invoke(unit);
    } catch (NoSuchMethodException e) {
      // Fallback chain: getOutStream(int) -> getOutletStreams().get(0) ->
      // getOutStream()
      try {
        return (StreamInterface) unit.getClass().getMethod("getOutStream", int.class).invoke(unit, 0);
      } catch (Exception ex2) {
        try {
          List<StreamInterface> outlets = unit.getOutletStreams();
          if (outlets != null && !outlets.isEmpty()) {
            return outlets.get(0);
          }
        } catch (Exception ex3) {
          // ignore
        }
        try {
          return (StreamInterface) unit.getClass().getMethod("getOutStream").invoke(unit);
        } catch (Exception ex4) {
          return null;
        }
      }
    } catch (Exception e) {
      return null;
    }
  }

  /**
   * Wires an inlet stream to an equipment unit via reflection.
   *
   * @param equipment the equipment to wire
   * @param stream the inlet stream
   */
  private void wireInletStream(ProcessEquipmentInterface equipment, StreamInterface stream) {
    if (equipment instanceof SubseaManifold) {
      ((SubseaManifold) equipment).addWellStream(stream);
      return;
    }
    if (equipment instanceof PLEM) {
      ((PLEM) equipment).addInletStream(stream);
      return;
    }
    if (equipment instanceof UnisimCalculator) {
      // Its setInletStream clears the feeds that are already connected.
      ((UnisimCalculator) equipment).addStream(stream);
      return;
    }
    if (equipment instanceof SimpleAmineRegenerator) {
      ((SimpleAmineRegenerator) equipment).setRichAmineInStream(stream);
      return;
    }
    // Special handling for DistillationColumn — uses addFeedStream, not
    // setInletStream. Wire the feed onto the captured feed tray when known so
    // the feed enters the correct stage (UniSim feed stage); otherwise the
    // column places it on its default middle tray.
    if (equipment instanceof DistillationColumn) {
      DistillationColumn column = (DistillationColumn) equipment;
      List<Integer> feedTrays = columnFeedTrayLists.get(column.getName());
      if (feedTrays != null) {
        int feedIndex = columnFeedCounters.merge(column.getName(), 1, Integer::sum) - 1;
        if (feedIndex < feedTrays.size()) {
          column.addFeedStream(stream, feedTrays.get(feedIndex));
          return;
        }
      }
      Integer feedTray = columnFeedTrays.get(column.getName());
      if (feedTray != null) {
        column.addFeedStream(stream, feedTray);
      } else {
        column.addFeedStream(stream);
      }
      return;
    }

    try {
      java.lang.reflect.Method setInlet = equipment.getClass().getMethod("setInletStream", StreamInterface.class);
      setInlet.invoke(equipment, stream);
    } catch (NoSuchMethodException e) {
      // Try addStream for Mixer
      try {
        java.lang.reflect.Method addStream = equipment.getClass().getMethod("addStream", StreamInterface.class);
        addStream.invoke(equipment, stream);
      } catch (Exception ex) {
        // Try addFeedStream for column-like equipment
        try {
          java.lang.reflect.Method addFeed = equipment.getClass().getMethod("addFeedStream", StreamInterface.class);
          addFeed.invoke(equipment, stream);
        } catch (Exception ex2) {
          warnings.add("Cannot set inlet stream on " + equipment.getName()
              + ": no setInletStream, addStream, or addFeedStream method");
        }
      }
    } catch (Exception e) {
      warnings.add("Error wiring inlet to " + equipment.getName() + ": " + e.getMessage());
    }
  }

  /**
   * Applies property settings from JSON to an equipment unit via reflection.
   *
   * @param equipment the equipment to configure
   * @param properties the properties JSON object
   */
  private void applyProperties(ProcessEquipmentInterface equipment, JsonObject properties) {
    if (equipment instanceof neqsim.process.equipment.pipeline.TwoFluidPipe && properties.has("severeSlugging")) {
      try {
        JsonSevereSluggingPipe.configure((neqsim.process.equipment.pipeline.TwoFluidPipe) equipment, properties);
      } catch (RuntimeException ex) {
        errors.add(new SimulationResult.ErrorDetail("INVALID_SEVERE_SLUGGING_CONFIGURATION",
            "Invalid severe-slugging pipe '" + equipment.getName() + "': " + ex.getMessage(), equipment.getName(),
            "Supply explicit pipe diameter, initial outlet pressure, section lengths, face elevations and gas volume."));
      }
      return;
    }
    // Properties that are handled by dedicated logic (not generic reflection)
    java.util.Set<String> handledProps = new java.util.HashSet<>(
        java.util.Arrays.asList("splitFactors", "flowRates", "flowUnit", "adjustedEquipment", "adjustedVariable",
            "targetEquipment", "targetVariable", "targetValue", "stepSize", "compressorChart", "antiSurge", "driver",
            "calculatorInputs", "calculatorOutput", "calculationType", "accelerationMethod", "downstreamProperty",
            // SetPoint links are applied by wireSetPoint (source/target equipment references).
            "sourceEquipment", "sourceVariable", "multiplier", "offset", "targetUnit",
            // DistillationColumn specs are applied by configureDistillationColumn
            // at construction (nested condenser/reboiler setters), not by generic
            // reflection.
            "numberOfTrays", "hasReboiler", "hasCondenser", "feedTray", "refluxRatio", "condenserDuty", "reboilerDuty",
            "topPressure", "bottomPressure",
            // Beggs and Brill pipe heat transfer settings are applied by applyBeggsAndBrillsHeatTransfer
            "insulation", "formationTemperature", "heatTransferMode", "componentSplitFactors", "feedTrays",
            "condenserTemperature", "reboilerTemperature", "streamSpecs"));
    if (equipment instanceof MembraneSeparator) {
      applyMembraneProperties((MembraneSeparator) equipment, properties);
      handledProps.addAll(java.util.Arrays.asList("permeateFractions", "permeabilities"));
    }
    if (equipment instanceof Recycle) {
      applyRecycleProperties((Recycle) equipment, properties);
    }
    if (properties.has("compressorChart")) {
      if (equipment instanceof Compressor && properties.get("compressorChart").isJsonObject()) {
        JsonObject chart = properties.getAsJsonObject("compressorChart");
        if (autoRun && (chart.has("generate") || chart.has("template"))) {
          pendingCharts.put(equipment.getName(), properties);
        } else {
          applyCompressorChart((Compressor) equipment, chart);
        }
      } else {
        warnings
            .add("Property 'compressorChart' on " + equipment.getName() + " requires a Compressor and a chart object.");
      }
    }
    if (equipment instanceof Compressor && properties.has("antiSurge") && properties.get("antiSurge").isJsonObject()) {
      applyAntiSurge((Compressor) equipment, properties.getAsJsonObject("antiSurge"));
    }
    if (equipment instanceof Compressor && properties.has("driver") && properties.get("driver").isJsonObject()) {
      applyCompressorDriver((Compressor) equipment, properties.getAsJsonObject("driver"));
    }
    if (equipment instanceof Compressor && properties.has("polytropicEfficiency")
        && !properties.has("usePolytropicCalc")) {
      // Mirrors Compressor.Builder#polytropicEfficiency: specifying a polytropic
      // efficiency implies polytropic calculation mode. Without this, the
      // compressor silently keeps using its default 100% isentropic efficiency
      // and the requested value has no effect on the run (see issue: JSON
      // 'polytropicEfficiency' ignored unless 'usePolytropicCalc' is also set).
      ((Compressor) equipment).setUsePolytropicCalc(true);
    }
    if (equipment instanceof SafetyValve) {
      handledProps.add(JsonSafetyValve.RELIEF_SIZING);
      try {
        JsonSafetyValve.configure((SafetyValve) equipment, properties, namedEquipment);
      } catch (RuntimeException ex) {
        errors.add(new SimulationResult.ErrorDetail("INVALID_RELIEF_SIZING",
            "Safety valve " + equipment.getName() + ": " + ex.getMessage(), equipment.getName(),
            "See reliefSizing in getSchema(run_process,input)"));
      }
    }
    for (Map.Entry<String, JsonElement> entry : properties.entrySet()) {
      String propName = entry.getKey();
      if ("usePitzerEquilibrium".equals(propName) && equipment instanceof SimpleAmineAbsorber
          && (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isBoolean())) {
        errors.add(new SimulationResult.ErrorDetail("INVALID_PITZER_EQUILIBRIUM",
            "Invalid usePitzerEquilibrium on " + equipment.getName(), equipment.getName(),
            "Use true for a Pitzer contact or false for fixed removal."));
        continue;
      }
      if ("pitzerEquilibrium".equals(propName) && equipment instanceof SimpleAmineRegenerator regenerator) {
        // Apply both settings atomically. An invalid equilibrium boundary must not select fixed removal by default.
        try {
          JsonObject boundary = entry.getValue().getAsJsonObject();
          if (!boundary.has("pressureBar") || !boundary.has("co2FugacityBar")
              || !boundary.getAsJsonPrimitive("pressureBar").isNumber()
              || !boundary.getAsJsonPrimitive("co2FugacityBar").isNumber()) {
            throw new IllegalArgumentException("Expected numeric pressureBar and co2FugacityBar");
          }
          regenerator.setPitzerEquilibrium(boundary.get("pressureBar").getAsDouble(),
              boundary.get("co2FugacityBar").getAsDouble());
        } catch (RuntimeException ex) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_PITZER_EQUILIBRIUM",
              "Invalid pitzerEquilibrium on " + equipment.getName(), equipment.getName(),
              "Supply pressureBar and co2FugacityBar as numbers in bar and set overheadWaterMolRatio to zero."));
        }
        continue;
      }
      if ("transientCalculationMode".equals(propName) && equipment instanceof Compressor) {
        try {
          ((Compressor) equipment)
              .setTransientCalculationMode(Compressor.TransientCalculationMode.valueOf(entry.getValue().getAsString()));
        } catch (RuntimeException ex) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_COMPRESSOR_MODE",
              "Unknown transientCalculationMode on " + equipment.getName(), equipment.getName(),
              "Use QUASI_STEADY or MAP_FLOW_SOLVER."));
        }
        continue;
      }
      if ("compressorType".equals(propName) && equipment instanceof Compressor) {
        try {
          ((Compressor) equipment).setCompressorType(entry.getValue().getAsString());
        } catch (RuntimeException ex) {
          errors.add(new SimulationResult.ErrorDetail("INVALID_COMPRESSOR_TYPE",
              "Unknown compressorType on " + equipment.getName(), equipment.getName(),
              "Use auto, centrifugal, screw or reciprocating."));
        }
        continue;
      }
      if (handledProps.contains(propName)) {
        continue;
      }
      if (equipment instanceof neqsim.process.equipment.pipeline.PipeBeggsAndBrills
          && ("outTemperature".equals(propName) || "outletTemperature".equals(propName))) {
        warnings.add("Property '" + propName + "' on " + equipment.getName()
            + " was not applied. PipeBeggsAndBrills calculates outlet temperature. Set ambientTemperature and "
            + "heatTransferCoefficient to specify heat loss.");
        continue;
      }
      // entrainment is handled specially for separators (multi-param setter)
      if ("entrainment".equals(propName) && equipment instanceof Separator) {
        applyEntrainment((Separator) equipment, entry.getValue());
        continue;
      }
      if ("mechanicalDesign".equals(propName) && entry.getValue().isJsonObject()) {
        applyMechanicalDesignProperties(equipment, entry.getValue().getAsJsonObject());
        continue;
      }
      JsonElement value = entry.getValue();
      if (isValidEfficiency(equipment, propName, value) && isValidFlowRate(equipment, propName, value)) {
        applyProperty(equipment, propName, value);
      }
    }
    if (equipment instanceof neqsim.process.equipment.pipeline.PipeBeggsAndBrills) {
      applyBeggsAndBrillsHeatTransfer((neqsim.process.equipment.pipeline.PipeBeggsAndBrills) equipment, properties);
    }
  }

  /**
   * Applies the multi-argument heat transfer settings of a Beggs and Brill pipe; the mode is applied last so that it is
   * not overridden by the individual setters.
   *
   * @param pipe the pipe to configure
   * @param props the pipe property definitions
   */
  private void applyBeggsAndBrillsHeatTransfer(neqsim.process.equipment.pipeline.PipeBeggsAndBrills pipe,
      JsonObject props) {
    try {
      if (props.has("insulation") && props.get("insulation").isJsonObject()) {
        JsonObject insulation = props.getAsJsonObject("insulation");
        pipe.setInsulation(insulation.get("thickness").getAsDouble(), insulation.get("conductivity").getAsDouble());
      }
      if (props.has("formationTemperature") && props.get("formationTemperature").isJsonObject()) {
        JsonObject formation = props.getAsJsonObject("formationTemperature");
        pipe.setFormationTemperatureGradient(formation.get("inletTemperature").getAsDouble(),
            formation.get("gradient").getAsDouble(), "K");
      }
      if (props.has("heatTransferMode")) {
        pipe.setHeatTransferMode(neqsim.process.equipment.pipeline.PipeBeggsAndBrills.HeatTransferMode
            .valueOf(props.get("heatTransferMode").getAsString()));
      }
    } catch (RuntimeException exception) {
      warnings.add("Error applying heat transfer settings on " + pipe.getName() + ": " + exception.getMessage());
    }
  }

  /**
   * Applies the values for single components of a membrane.
   *
   * @param membrane membrane to configure
   * @param props property definitions, where permeateFractions and permeabilities are objects by component name
   */
  private void applyMembraneProperties(MembraneSeparator membrane, JsonObject props) {
    try {
      if (props.has("permeateFractions")) {
        membrane.setPermeateFractions(readNumbers(props.getAsJsonObject("permeateFractions")));
      }
      if (props.has("permeabilities")) {
        membrane.setPermeabilities(readNumbers(props.getAsJsonObject("permeabilities")));
      }
    } catch (IllegalArgumentException | ClassCastException | IllegalStateException exception) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_MEMBRANE_VALUE", exception.getMessage(), membrane.getName(),
          "Give an object with component names, with fractions from 0 to 1 or permeabilities in mol/(m2*s*Pa)"));
    }
  }

  /**
   * Reads an object with numbers.
   *
   * @param object JSON object
   * @return numbers by name
   */
  private static Map<String, Double> readNumbers(JsonObject object) {
    Map<String, Double> values = new HashMap<>();
    for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
      values.put(entry.getKey(), entry.getValue().getAsDouble());
    }
    return values;
  }

  /**
   * Applies recycle-specific convergence settings from JSON.
   *
   * @param recycle the recycle to configure
   * @param props recycle property definitions
   */
  private void applyRecycleProperties(Recycle recycle, JsonObject props) {
    if (props.has("accelerationMethod")) {
      try {
        recycle.setAccelerationMethod(AccelerationMethod.valueOf(props.get("accelerationMethod").getAsString()));
      } catch (IllegalArgumentException exception) {
        warnings.add("Unknown recycle accelerationMethod on " + recycle.getName() + ": "
            + props.get("accelerationMethod").getAsString());
      }
    }
    if (props.has("downstreamProperty") && props.get("downstreamProperty").isJsonArray()) {
      JsonArray downstreamProperties = props.getAsJsonArray("downstreamProperty");
      for (int i = 0; i < downstreamProperties.size(); i++) {
        recycle.setDownstreamProperty(downstreamProperties.get(i).getAsString());
      }
    }
  }

  /**
   * Applies compressor chart data from JSON to a compressor.
   *
   * @param compressor the compressor to configure
   * @param chartJson chart JSON object
   */
  private void applyCompressorChart(Compressor compressor, JsonObject chartJson) {
    try {
      List<String> chartKeys = java.util.Arrays.asList("chartType", "class", "headUnit", "useRealKappa",
          "chartConditions", "speeds", "flows", "heads", "polytropicEfficiencies", "surgeCurve", "stoneWallCurve",
          "useCompressorChart");
      for (String key : chartJson.keySet()) {
        if (!chartKeys.contains(key)) {
          warnings.add("Unsupported property 'compressorChart." + key + "' on " + compressor.getName()
              + " was ignored. Supply speeds, flows, heads and polytropicEfficiencies for a measured map.");
        }
      }
      if (chartJson.has("chartType")) {
        compressor.setCompressorChartType(chartJson.get("chartType").getAsString());
      }
      CompressorChartInterface chart = compressor.getCompressorChart();
      if (chartJson.has("headUnit")) {
        chart.setHeadUnit(chartJson.get("headUnit").getAsString());
      }
      if (chartJson.has("useRealKappa")) {
        chart.setUseRealKappa(chartJson.get("useRealKappa").getAsBoolean());
      }
      if (chartJson.has("speeds") || chartJson.has("flows") || chartJson.has("heads")
          || chartJson.has("polytropicEfficiencies")) {
        if (!chartJson.has("speeds") || !chartJson.has("flows") || !chartJson.has("heads")
            || !chartJson.has("polytropicEfficiencies")) {
          throw new IllegalArgumentException(
              "Each speed line requires speeds, flows, heads and polytropicEfficiencies.");
        }
        double[] chartConditions = chartJson.has("chartConditions")
            ? readDoubleArray(chartJson.getAsJsonArray("chartConditions"))
            : new double[0];
        double[] speeds = readDoubleArray(chartJson.getAsJsonArray("speeds"));
        double[][] flows = readDoubleMatrix(chartJson.getAsJsonArray("flows"));
        double[][] heads = readDoubleMatrix(chartJson.getAsJsonArray("heads"));
        double[][] efficiencies = readDoubleMatrix(chartJson.getAsJsonArray("polytropicEfficiencies"));
        if (speeds.length != flows.length || speeds.length != heads.length || speeds.length != efficiencies.length) {
          throw new IllegalArgumentException("Compressor chart must have one row per speed in each matrix.");
        }
        for (int i = 0; i < speeds.length; i++) {
          if (flows[i].length == 0 || flows[i].length != heads[i].length || flows[i].length != efficiencies[i].length) {
            throw new IllegalArgumentException(
                "Compressor chart flow, head and efficiency point counts differ at speed " + speeds[i]);
          }
        }
        if (speeds.length > 0) {
          chart.setCurves(chartConditions, speeds, flows, heads, efficiencies);
        }
      }
      if (chartJson.has("surgeCurve") && chartJson.get("surgeCurve").isJsonObject()) {
        applySurgeCurve(chart, chartJson.getAsJsonObject("surgeCurve"));
      }
      if (chartJson.has("stoneWallCurve") && chartJson.get("stoneWallCurve").isJsonObject()) {
        applyStoneWallCurve(chart, chartJson.getAsJsonObject("stoneWallCurve"));
      }
      if (chartJson.has("useCompressorChart")) {
        chart.setUseCompressorChart(chartJson.get("useCompressorChart").getAsBoolean());
      }
    } catch (Exception exception) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_COMPRESSOR_CHART",
          "Error applying compressorChart on " + compressor.getName() + ": " + exception.getMessage(),
          compressor.getName(), "Supply matching speed, flow, head and efficiency curves."));
    }
  }

  /**
   * Applies compressor driver data from JSON to a compressor.
   *
   * @param compressor the compressor to configure
   * @param driverJson driver JSON object
   */
  private void applyCompressorDriver(Compressor compressor, JsonObject driverJson) {
    try {
      DriverType driverType = readDriverType(driverJson);
      double ratedPower = readPowerValue(driverJson, "ratedPower", new CompressorDriver(driverType).getRatedPower());
      CompressorDriver driver = new CompressorDriver(driverType, ratedPower);

      applyDriverScalarProperties(driver, driverJson);
      applyDriverCurveProperties(driver, driverJson);
      compressor.setDriver(driver);
    } catch (Exception exception) {
      warnings.add("Error applying driver on " + compressor.getName() + ": " + exception.getMessage());
    }
  }

  /**
   * Reads a compressor driver type from JSON.
   *
   * @param driverJson driver JSON object
   * @return parsed driver type, or electric motor when not supplied
   */
  private DriverType readDriverType(JsonObject driverJson) {
    if (driverJson.has("type")) {
      return DriverType.fromName(driverJson.get("type").getAsString());
    }
    if (driverJson.has("driverType")) {
      return DriverType.fromName(driverJson.get("driverType").getAsString());
    }
    return DriverType.ELECTRIC_MOTOR;
  }

  /**
   * Reads a power value in kW from JSON with optional unit-specific key variants.
   *
   * @param source source JSON object
   * @param baseKey base key, for example {@code ratedPower}
   * @param defaultValue value returned when no matching key exists
   * @return power value in kW
   */
  private double readPowerValue(JsonObject source, String baseKey, double defaultValue) {
    if (source.has(baseKey)) {
      return source.get(baseKey).getAsDouble();
    }
    if (source.has(baseKey + "KW")) {
      return source.get(baseKey + "KW").getAsDouble();
    }
    if (source.has(baseKey + "MW")) {
      return source.get(baseKey + "MW").getAsDouble() * 1000.0;
    }
    if (source.has(baseKey + "W")) {
      return source.get(baseKey + "W").getAsDouble() * 0.001;
    }
    return defaultValue;
  }

  /**
   * Applies scalar compressor driver properties.
   *
   * @param driver the driver to configure
   * @param driverJson driver JSON object
   */
  private void applyDriverScalarProperties(CompressorDriver driver, JsonObject driverJson) {
    double maxPower = readPowerValue(driverJson, "maxPower", Double.NaN);
    if (!Double.isNaN(maxPower)) {
      driver.setMaxPower(maxPower);
    }
    double minPower = readPowerValue(driverJson, "minPower", Double.NaN);
    if (!Double.isNaN(minPower)) {
      driver.setMinPower(minPower);
    }
    if (driverJson.has("driverEfficiency")) {
      driver.setDriverEfficiency(driverJson.get("driverEfficiency").getAsDouble());
    }
    if (driverJson.has("responseTime")) {
      driver.setResponseTime(driverJson.get("responseTime").getAsDouble());
    }
    if (driverJson.has("inertia")) {
      driver.setInertia(driverJson.get("inertia").getAsDouble());
    }
    if (driverJson.has("maxAcceleration")) {
      driver.setMaxAcceleration(driverJson.get("maxAcceleration").getAsDouble());
    }
    if (driverJson.has("maxDeceleration")) {
      driver.setMaxDeceleration(driverJson.get("maxDeceleration").getAsDouble());
    }
    if (driverJson.has("ambientTemperature")) {
      driver.setAmbientTemperature(driverJson.get("ambientTemperature").getAsDouble());
    }
    if (driverJson.has("ambientPressure")) {
      driver.setAmbientPressure(driverJson.get("ambientPressure").getAsDouble());
    }
    if (driverJson.has("overloadProtectionEnabled")) {
      driver.setOverloadProtectionEnabled(driverJson.get("overloadProtectionEnabled").getAsBoolean());
    }
    if (driverJson.has("overloadTripDelay")) {
      driver.setOverloadTripDelay(driverJson.get("overloadTripDelay").getAsDouble());
    }
    if (driverJson.has("minSpeed")) {
      driver.setMinSpeed(driverJson.get("minSpeed").getAsDouble());
    }
    if (driverJson.has("maxSpeed")) {
      driver.setMaxSpeed(driverJson.get("maxSpeed").getAsDouble());
    }
    if (driverJson.has("ratedSpeed")) {
      driver.setRatedSpeed(driverJson.get("ratedSpeed").getAsDouble());
    }
    if (driverJson.has("temperatureDerateFactor")) {
      driver.setTemperatureDerateFactor(driverJson.get("temperatureDerateFactor").getAsDouble());
    }
  }

  /**
   * Applies compressor driver curve properties.
   *
   * @param driver the driver to configure
   * @param driverJson driver JSON object
   */
  private void applyDriverCurveProperties(CompressorDriver driver, JsonObject driverJson) {
    if (driverJson.has("vfdEfficiencyCoefficients") && driverJson.get("vfdEfficiencyCoefficients").isJsonArray()) {
      double[] coeffs = readDoubleArray(driverJson.getAsJsonArray("vfdEfficiencyCoefficients"));
      if (coeffs.length >= 3) {
        driver.setVfdEfficiencyCoefficients(coeffs[0], coeffs[1], coeffs[2]);
      }
    }
    if (driverJson.has("maxPowerCurveCoefficients") && driverJson.get("maxPowerCurveCoefficients").isJsonArray()) {
      double[] coeffs = readDoubleArray(driverJson.getAsJsonArray("maxPowerCurveCoefficients"));
      if (coeffs.length >= 3) {
        driver.setMaxPowerCurveCoefficients(coeffs[0], coeffs[1], coeffs[2]);
      }
    }
    if (driverJson.has("maxPowerCurveEnabled") && !driverJson.get("maxPowerCurveEnabled").getAsBoolean()) {
      driver.disableMaxPowerCurve();
    }
    applyDriverMaxPowerSpeedCurve(driver, driverJson);
  }

  /**
   * Applies a tabular max-power speed curve to a compressor driver.
   *
   * @param driver the driver to configure
   * @param driverJson driver JSON object
   */
  private void applyDriverMaxPowerSpeedCurve(CompressorDriver driver, JsonObject driverJson) {
    if (driverJson.has("maxPowerSpeedCurve") && driverJson.get("maxPowerSpeedCurve").isJsonObject()) {
      JsonObject curve = driverJson.getAsJsonObject("maxPowerSpeedCurve");
      if (curve.has("speeds") && curve.has("powers")) {
        String powerUnit = curve.has("powerUnit") ? curve.get("powerUnit").getAsString() : "kW";
        driver.setMaxPowerSpeedCurve(readDoubleArray(curve.getAsJsonArray("speeds")),
            readDoubleArray(curve.getAsJsonArray("powers")), powerUnit);
      }
      return;
    }
    if (driverJson.has("maxPowerCurveSpeeds") && driverJson.has("maxPowerCurvePowers")) {
      String powerUnit = driverJson.has("maxPowerCurvePowerUnit")
          ? driverJson.get("maxPowerCurvePowerUnit").getAsString()
          : "kW";
      driver.setMaxPowerSpeedCurve(readDoubleArray(driverJson.getAsJsonArray("maxPowerCurveSpeeds")),
          readDoubleArray(driverJson.getAsJsonArray("maxPowerCurvePowers")), powerUnit);
    }
  }

  /**
   * Applies an anti-surge controller configuration from JSON.
   *
   * @param compressor compressor owning the controller
   * @param antiSurgeJson anti-surge JSON object
   */
  private void applyAntiSurge(Compressor compressor, JsonObject antiSurgeJson) {
    AntiSurge antiSurge = compressor.getAntiSurge();
    if (antiSurgeJson.has("active")) {
      antiSurge.setActive(antiSurgeJson.get("active").getAsBoolean());
    }
    if (antiSurgeJson.has("surge")) {
      antiSurge.setSurge(antiSurgeJson.get("surge").getAsBoolean());
    }
    if (antiSurgeJson.has("surgeControlFactor")) {
      antiSurge.setSurgeControlFactor(antiSurgeJson.get("surgeControlFactor").getAsDouble());
    }
    if (antiSurgeJson.has("currentSurgeFraction")) {
      antiSurge.setCurrentSurgeFraction(antiSurgeJson.get("currentSurgeFraction").getAsDouble());
    }
    if (antiSurgeJson.has("controlStrategy")) {
      try {
        antiSurge
            .setControlStrategy(AntiSurge.ControlStrategy.valueOf(antiSurgeJson.get("controlStrategy").getAsString()));
      } catch (IllegalArgumentException exception) {
        warnings.add("Unknown antiSurge controlStrategy on " + compressor.getName() + ": "
            + antiSurgeJson.get("controlStrategy").getAsString());
      }
    }
    if (antiSurgeJson.has("minimumRecycleFlow")) {
      antiSurge.setMinimumRecycleFlow(antiSurgeJson.get("minimumRecycleFlow").getAsDouble());
    }
    if (antiSurgeJson.has("maximumRecycleFlow")) {
      antiSurge.setMaximumRecycleFlow(antiSurgeJson.get("maximumRecycleFlow").getAsDouble());
    }
    if (antiSurgeJson.has("valvePosition")) {
      antiSurge.setValvePosition(antiSurgeJson.get("valvePosition").getAsDouble());
    }
    if (antiSurgeJson.has("valveResponseTime")) {
      antiSurge.setValveResponseTime(antiSurgeJson.get("valveResponseTime").getAsDouble());
    }
    if (antiSurgeJson.has("valveRateLimit")) {
      antiSurge.setValveRateLimit(antiSurgeJson.get("valveRateLimit").getAsDouble());
    }
    if (antiSurgeJson.has("targetValvePosition")) {
      antiSurge.setTargetValvePosition(antiSurgeJson.get("targetValvePosition").getAsDouble());
    }
    if (antiSurgeJson.has("surgeControlLineOffset")) {
      antiSurge.setSurgeControlLineOffset(antiSurgeJson.get("surgeControlLineOffset").getAsDouble());
    }
    if (antiSurgeJson.has("useHotGasBypass")) {
      antiSurge.setUseHotGasBypass(antiSurgeJson.get("useHotGasBypass").getAsBoolean());
    }
    if (antiSurgeJson.has("hotGasBypassFlow")) {
      antiSurge.setHotGasBypassFlow(antiSurgeJson.get("hotGasBypassFlow").getAsDouble());
    }
    if (antiSurgeJson.has("surgeWarningMargin")) {
      antiSurge.setSurgeWarningMargin(antiSurgeJson.get("surgeWarningMargin").getAsDouble());
    }
    if (antiSurgeJson.has("predictiveHorizon")) {
      antiSurge.setPredictiveHorizon(antiSurgeJson.get("predictiveHorizon").getAsDouble());
    }
  }

  /**
   * Applies a surge curve to a compressor chart.
   *
   * @param chart compressor chart to update
   * @param curveJson JSON curve definition
   */
  private void applySurgeCurve(CompressorChartInterface chart, JsonObject curveJson) {
    boolean active = curveJson.has("active") && curveJson.get("active").getAsBoolean();
    if (curveJson.has("flow") && curveJson.has("head")) {
      SafeSplineSurgeCurve surgeCurve = new SafeSplineSurgeCurve(
          ensureSplineBoundaryPointCount(readDoubleArray(curveJson.getAsJsonArray("flow"))),
          ensureSplineBoundaryPointCount(readDoubleArray(curveJson.getAsJsonArray("head"))));
      surgeCurve.setActive(active);
      chart.setSurgeCurve(surgeCurve);
    } else {
      chart.getSurgeCurve().setActive(active);
    }
  }

  /**
   * Applies a stone wall curve to a compressor chart.
   *
   * @param chart compressor chart to update
   * @param curveJson JSON curve definition
   */
  private void applyStoneWallCurve(CompressorChartInterface chart, JsonObject curveJson) {
    boolean active = curveJson.has("active") && curveJson.get("active").getAsBoolean();
    if (curveJson.has("flow") && curveJson.has("head")) {
      SafeSplineStoneWallCurve stoneWallCurve = new SafeSplineStoneWallCurve(
          ensureSplineBoundaryPointCount(readDoubleArray(curveJson.getAsJsonArray("flow"))),
          ensureSplineBoundaryPointCount(readDoubleArray(curveJson.getAsJsonArray("head"))));
      stoneWallCurve.setActive(active);
      chart.setStoneWallCurve(stoneWallCurve);
    } else {
      chart.getStoneWallCurve().setActive(active);
    }
  }

  /**
   * Wires calculator input and output equipment references from JSON.
   *
   * @param calculator the calculator to configure
   * @param props calculator properties
   */
  private void wireCalculator(Calculator calculator, JsonObject props) {
    if (props.has("calculatorInputs") && calculator.getInputVariable().isEmpty()) {
      JsonArray inputs = props.getAsJsonArray("calculatorInputs");
      for (JsonElement inputElement : inputs) {
        ProcessEquipmentInterface input = namedEquipment.get(inputElement.getAsString());
        if (input != null) {
          calculator.addInputVariable(input);
        } else {
          warnings.add("Calculator '" + calculator.getName() + "' input equipment '" + inputElement.getAsString()
              + "' not found");
        }
      }
    }
    if (props.has("calculatorOutput") && calculator.getOutputVariable() == null) {
      String outputName = props.get("calculatorOutput").getAsString();
      ProcessEquipmentInterface output = namedEquipment.get(outputName);
      if (output != null) {
        calculator.setOutputVariable(output);
      } else {
        warnings.add("Calculator '" + calculator.getName() + "' output equipment '" + outputName + "' not found");
      }
    }
  }

  /**
   * Checks the two physical connections expected by the typed splitter controller.
   *
   * @param calculator wired anti-surge calculator
   */
  private void validateRecycleCalculator(Calculator calculator) {
    if (calculator.getInputVariable().size() != 1 || !(calculator.getInputVariable().get(0) instanceof Compressor)
        || !(calculator.getOutputVariable() instanceof Splitter)
        || ((Splitter) calculator.getOutputVariable()).getSplitNumber() != 2) {
      errors.add(new SimulationResult.ErrorDetail("INVALID_ANTI_SURGE_BINDING",
          "Invalid recycle controller binding for '" + calculator.getName() + "'", calculator.getName(),
          "Supply one compressor in calculatorInputs and a two-outlet splitter in calculatorOutput."));
    }
  }

  /**
   * Reads a JSON array of numbers into a double array.
   *
   * @param array JSON array to read
   * @return double array with the same numeric values
   */
  private double[] readDoubleArray(JsonArray array) {
    double[] values = new double[array.size()];
    for (int i = 0; i < array.size(); i++) {
      values[i] = array.get(i).getAsDouble();
    }
    return values;
  }

  /**
   * Ensures a boundary curve has a point count supported by safe spline curves.
   *
   * @param values original boundary curve values
   * @return original values, or a three-point array with a midpoint inserted for two-point curves
   */
  private double[] ensureSplineBoundaryPointCount(double[] values) {
    if (values.length != 2) {
      return values;
    }
    return new double[] {values[0], 0.5 * (values[0] + values[1]), values[1]};
  }

  /**
   * Reads a JSON matrix of numbers into a double matrix.
   *
   * @param matrix JSON array of numeric arrays
   * @return double matrix with the same numeric values
   */
  private double[][] readDoubleMatrix(JsonArray matrix) {
    double[][] values = new double[matrix.size()][];
    for (int i = 0; i < matrix.size(); i++) {
      values[i] = readDoubleArray(matrix.get(i).getAsJsonArray());
    }
    return values;
  }

  private void applyMechanicalDesignProperties(ProcessEquipmentInterface equipment, JsonObject mdProps) {
    try {
      equipment.initMechanicalDesign();
      Object design = equipment.getMechanicalDesign();
      if (design == null) {
        warnings.add("Mechanical design not available for " + equipment.getName());
        return;
      }
      // Selecting a valve sizing method creates a new method instance. Apply this selector before any
      // of its parameters, independent of the JSON member order.
      if (design instanceof ValveMechanicalDesign && mdProps.has("valveSizingStandard")) {
        applyPropertyObject(design, equipment.getName(), "valveSizingStandard", mdProps.get("valveSizingStandard"));
      }
      for (Map.Entry<String, JsonElement> entry : mdProps.entrySet()) {
        String key = entry.getKey();
        if ("calcDesign".equalsIgnoreCase(key) || "readDesignSpecifications".equalsIgnoreCase(key)) {
          continue;
        }
        if (design instanceof ValveMechanicalDesign) {
          if ("valveSizingStandard".equals(key)) {
            continue;
          }
          if ("xT".equals(key)) {
            // The longstanding Java setter is setxT, not the reflected setXT.
            try {
              JsonElement value = entry.getValue();
              if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException("xT must be a dimensionless number");
              }
              ((ValveMechanicalDesign) design).setxT(value.getAsDouble());
            } catch (IllegalArgumentException e) {
              warnings.add("Error setting 'xT' on " + equipment.getName() + ": " + e.getMessage());
            }
            continue;
          }
        }
        applyPropertyObject(design, equipment.getName(), key, entry.getValue());
      }
      if (mdProps.has("readDesignSpecifications") && mdProps.get("readDesignSpecifications").getAsBoolean()) {
        invokeNoArg(design, equipment.getName(), "readDesignSpecifications");
      }
      if (mdProps.has("calcDesign") && mdProps.get("calcDesign").getAsBoolean()) {
        invokeNoArg(design, equipment.getName(), "calcDesign");
      }
    } catch (Exception e) {
      warnings.add("Error applying mechanicalDesign on " + equipment.getName() + ": " + e.getMessage());
    }
  }

  /**
   * Wires an Adjuster's adjusted and target variables from JSON properties.
   *
   * <p>
   * The Adjuster modifies one equipment property (adjusted variable) to achieve a target value on another equipment
   * property (target variable). JSON format:
   * </p>
   *
   * <pre>
   * "properties": {
   *   "adjustedEquipment": "Valve-1",
   *   "adjustedVariable": "pressure",
   *   "targetEquipment": "Stream-Out",
   *   "targetVariable": "temperature",
   *   "targetValue": 298.15,
   *   "tolerance": 0.01,
   *   "stepSize": 0.5
   * }
   * </pre>
   *
   * @param adjuster the adjuster to configure
   * @param props the properties JSON object
   */
  private void wireAdjuster(Adjuster adjuster, JsonObject props) {
    // Wire adjusted variable (the variable being changed)
    if (props.has("adjustedEquipment")) {
      String adjEquipName = props.get("adjustedEquipment").getAsString();
      ProcessEquipmentInterface adjEquip = namedEquipment.get(adjEquipName);
      if (adjEquip != null) {
        if (props.has("adjustedVariable")) {
          adjuster.setAdjustedVariable(adjEquip, props.get("adjustedVariable").getAsString());
        } else {
          adjuster.setAdjustedVariable(adjEquip);
        }
      } else {
        warnings.add("Adjuster '" + adjuster.getName() + "' — adjusted equipment '" + adjEquipName + "' not found");
      }
    }

    // Wire target variable (the specification to meet)
    if (props.has("targetEquipment")) {
      String tgtEquipName = props.get("targetEquipment").getAsString();
      ProcessEquipmentInterface tgtEquip = namedEquipment.get(tgtEquipName);
      if (tgtEquip != null) {
        String tgtVar = props.has("targetVariable") ? props.get("targetVariable").getAsString() : "";
        double tgtVal = props.has("targetValue") ? props.get("targetValue").getAsDouble() : 0.0;
        String tgtUnit = props.has("targetUnit") ? props.get("targetUnit").getAsString() : "";
        if (!tgtVar.isEmpty() && props.has("targetValue")) {
          adjuster.setTargetVariable(tgtEquip, tgtVar, tgtVal, tgtUnit);
        } else if (!tgtVar.isEmpty()) {
          adjuster.setTargetVariable(tgtEquip, tgtVar);
        } else {
          adjuster.setTargetVariable(tgtEquip);
        }
      } else {
        warnings.add("Adjuster '" + adjuster.getName() + "' — target equipment '" + tgtEquipName + "' not found");
      }
    }
  }

  /**
   * Wires a SetPoint's source and target variables from JSON properties.
   *
   * <p>
   * A SetPoint copies a variable from one unit (source) onto another unit (target), mirroring the UniSim SET relation
   * {@code target = multiplier * source + offset}. JSON format:
   * </p>
   *
   * <pre>
   * "properties": {
   *   "sourceEquipment": "Stream-A",
   *   "sourceVariable": "temperature",
   *   "targetEquipment": "Stream-B",
   *   "targetVariable": "temperature",
   *   "multiplier": 1.0,
   *   "offset": 0.0,
   *   "targetUnit": "C"
   * }
   * </pre>
   *
   * @param setPoint the set point to configure
   * @param props the properties JSON object
   */
  private void wireSetPoint(SetPoint setPoint, JsonObject props) {
    // Wire source variable (the variable being read)
    if (props.has("sourceEquipment")) {
      String srcEquipName = props.get("sourceEquipment").getAsString();
      ProcessEquipmentInterface srcEquip = namedEquipment.get(srcEquipName);
      if (srcEquip != null) {
        if (props.has("sourceVariable")) {
          setPoint.setSourceVariable(srcEquip, props.get("sourceVariable").getAsString());
        } else {
          setPoint.setSourceVariable(srcEquip);
        }
      } else {
        warnings.add("SetPoint '" + setPoint.getName() + "' — source equipment '" + srcEquipName + "' not found");
      }
    }

    // Wire target variable (the variable being written)
    if (props.has("targetEquipment")) {
      String tgtEquipName = props.get("targetEquipment").getAsString();
      ProcessEquipmentInterface tgtEquip = namedEquipment.get(tgtEquipName);
      if (tgtEquip != null) {
        String tgtVar = props.has("targetVariable") ? props.get("targetVariable").getAsString() : "";
        double tgtVal = props.has("targetValue") ? props.get("targetValue").getAsDouble() : 0.0;
        String tgtUnit = props.has("targetUnit") ? props.get("targetUnit").getAsString() : "";
        if (!tgtVar.isEmpty()) {
          setPoint.setTargetVariable(tgtEquip, tgtVar, tgtVal, tgtUnit);
        } else {
          setPoint.setTargetVariable(tgtEquip);
        }
      } else {
        warnings.add("SetPoint '" + setPoint.getName() + "' — target equipment '" + tgtEquipName + "' not found");
      }
    }

    // Apply the UniSim SET relation target = multiplier * source + offset
    if (props.has("multiplier")) {
      setPoint.setMultiplier(props.get("multiplier").getAsDouble());
    }
    if (props.has("offset")) {
      setPoint.setOffset(props.get("offset").getAsDouble());
    }
  }

  /**
   * Applies entrainment specifications to a separator from a JSON array.
   *
   * <p>
   * Each array element is an object with keys: value, specType, specifiedStream, phaseFrom, phaseTo. These map directly
   * to {@link Separator#setEntrainment(double, String, String, String, String)}.
   * </p>
   *
   * @param separator the separator to configure
   * @param entrainmentElement the JSON element (expected to be a JsonArray)
   */
  private void applyEntrainment(Separator separator, JsonElement entrainmentElement) {
    String problem = "Property 'entrainment' on " + separator.getName() + " was not applied: ";
    if (!entrainmentElement.isJsonArray()) {
      warnings.add(problem + "expected an array of transfer objects");
      return;
    }
    JsonArray specs = entrainmentElement.getAsJsonArray();
    String reference = null;
    for (JsonElement specElem : specs) {
      if (!specElem.isJsonObject()) {
        warnings.add(problem + "expected objects with value, specType, specifiedStream, phaseFrom and phaseTo");
        return;
      }
      JsonObject spec = specElem.getAsJsonObject();
      if (!spec.has("value") || !spec.has("phaseFrom") || !spec.has("phaseTo")) {
        warnings.add(problem + "value, phaseFrom and phaseTo are required");
        return;
      }
      try {
        double value = spec.get("value").getAsDouble();
        String specType = spec.has("specType") ? spec.get("specType").getAsString() : "volume";
        String specifiedStream = spec.has("specifiedStream") ? spec.get("specifiedStream").getAsString() : "product";
        String phaseFrom = spec.get("phaseFrom").getAsString();
        String phaseTo = spec.get("phaseTo").getAsString();
        boolean validPair = separator instanceof ThreePhaseSeparator
            ? isSeparatorPhase(phaseFrom) && isSeparatorPhase(phaseTo) && !phaseFrom.equals(phaseTo)
            : ("gas".equals(phaseTo) && ("oil".equals(phaseFrom) || "aqueous".equals(phaseFrom)))
                || ("gas".equals(phaseFrom) && "liquid".equals(phaseTo));
        if (!validPair || !Double.isFinite(value) || value < 0 || value > 1
            || !("volume".equals(specType) || "mass".equals(specType) || "mole".equals(specType))
            || !("feed".equals(specifiedStream) || "product".equals(specifiedStream))
            || (reference != null && !reference.equals(specifiedStream))) {
          warnings.add(problem
              + "use a supported phase pair, fraction in [0,1], mole/mass/volume basis and one shared feed/product reference");
          return;
        }
        reference = specifiedStream;
        separator.setEntrainment(value, specType, specifiedStream, phaseFrom, phaseTo);
      } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException e) {
        warnings.add(problem + e.getMessage());
        return;
      }
    }
  }

  /**
   * Checks the phase names accepted by the three-phase entrainment setter.
   *
   * @param phase phase name from JSON
   * @return whether the setter recognizes the phase
   */
  private static boolean isSeparatorPhase(String phase) {
    return "gas".equals(phase) || "oil".equals(phase) || "aqueous".equals(phase);
  }

  /**
   * Applies a single property to an equipment unit.
   *
   * @param equipment the equipment
   * @param propName the property name
   * @param value the property value
   */
  private void applyProperty(ProcessEquipmentInterface equipment, String propName, JsonElement value) {
    applyPropertyObject(equipment, equipment.getName(), propName, value);
  }

  /**
   * Apply a {@code [value, "unit"]} property to a target whose setter only takes a plain number.
   *
   * <p>
   * Pipe geometry setters take metres. A length unit is converted to metres for those setters, so the unit-bearing form
   * described by the process schema also works for pipe length, diameter, elevation, roughness and wall thickness. For
   * every other plain-number setter the base unit is not known here, so the value is not applied and a warning names
   * the reason. A silently ignored pipe length would give a zero pressure drop.
   * </p>
   *
   * @param target object receiving the property
   * @param targetName name used in warnings
   * @param propName property name from the JSON definition
   * @param setterName derived setter name
   * @param value numeric value in the given unit
   * @param unit unit text from the JSON definition
   * @throws Exception if the plain-number setter itself fails
   */
  private void applyUnitValueWithoutUnitSetter(Object target, String targetName, String propName, String setterName,
      double value, String unit) throws Exception {
    java.lang.reflect.Method plainSetter;
    try {
      plainSetter = target.getClass().getMethod(setterName, double.class);
    } catch (NoSuchMethodException noSetter) {
      warnings.add("Property '" + propName + "' not found on " + targetName + " (tried " + setterName + ")");
      return;
    }
    double metresPerUnit = metresPerLengthUnit(unit);
    boolean pipeGeometry = target instanceof neqsim.process.equipment.pipeline.Pipeline
        && isPipeGeometrySetter(setterName);
    boolean vesselGeometry = target instanceof Separator
        && ("setSeparatorLength".equals(setterName) || "setInternalDiameter".equals(setterName));
    if ((pipeGeometry || vesselGeometry) && Double.isFinite(metresPerUnit)) {
      plainSetter.invoke(target, value * metresPerUnit);
      return;
    }
    warnings.add("Property '" + propName + "' on " + targetName + " was not applied: " + setterName
        + " takes a plain number and has no unit-aware form for '" + unit + "'. Give the number in the unit the "
        + "setter documents.");
  }

  /**
   * Check whether a setter is one of the pipe geometry setters that take metres.
   *
   * @param setterName setter name
   * @return true for length, diameter, elevation, roughness and wall-thickness setters
   */
  private static boolean isPipeGeometrySetter(String setterName) {
    return "setLength".equals(setterName) || "setDiameter".equals(setterName) || "setElevation".equals(setterName)
        || "setInletElevation".equals(setterName) || "setOutletElevation".equals(setterName)
        || "setPipeWallRoughness".equals(setterName) || "setWallThickness".equals(setterName);
  }

  /**
   * Get the conversion factor from a length unit to metres.
   *
   * @param unit unit text, for example m, km, mm, cm, inch or ft
   * @return metres per unit, or NaN if the text is not a supported length unit
   */
  private static double metresPerLengthUnit(String unit) {
    String key = unit == null ? "" : unit.trim().toLowerCase(java.util.Locale.ROOT);
    if ("m".equals(key) || "meter".equals(key) || "metre".equals(key)) {
      return 1.0;
    } else if ("km".equals(key)) {
      return 1000.0;
    } else if ("cm".equals(key)) {
      return 0.01;
    } else if ("mm".equals(key)) {
      return 0.001;
    } else if ("in".equals(key) || "inch".equals(key) || "inches".equals(key)) {
      return 0.0254;
    } else if ("ft".equals(key) || "feet".equals(key)) {
      return 0.3048;
    }
    return Double.NaN;
  }

  /**
   * Applies a single property to a target object by reflection.
   *
   * @param target object receiving the property
   * @param targetName name used in warnings
   * @param propName property name from the JSON definition
   * @param value property value
   */
  private void applyPropertyObject(Object target, String targetName, String propName, JsonElement value) {
    String setterName = "set" + Character.toUpperCase(propName.charAt(0)) + propName.substring(1);

    try {
      if (value.isJsonArray()) {
        JsonArray arr = value.getAsJsonArray();
        if (isNumericArray(arr)) {
          double[] values = new double[arr.size()];
          for (int i = 0; i < arr.size(); i++) {
            values[i] = arr.get(i).getAsDouble();
          }
          java.lang.reflect.Method method = target.getClass().getMethod(setterName, double[].class);
          method.invoke(target, new Object[] {values});
        } else if (arr.size() == 2 && arr.get(1).isJsonPrimitive() && arr.get(1).getAsJsonPrimitive().isString()) {
          // Unit-bearing array format: [value, "unit"] — e.g., [50000, "kg/hr"]
          double numValue = arr.get(0).getAsDouble();
          String unit = arr.get(1).getAsString();
          java.lang.reflect.Method method;
          try {
            method = target.getClass().getMethod(setterName, double.class, String.class);
          } catch (NoSuchMethodException noUnitSetter) {
            applyUnitValueWithoutUnitSetter(target, targetName, propName, setterName, numValue, unit);
            return;
          }
          method.invoke(target, numValue, unit);
        } else {
          throw new IllegalArgumentException("Expected a numeric array or [value, unit]");
        }
      } else if (value.isJsonPrimitive()) {
        if (value.getAsJsonPrimitive().isNumber()) {
          // Try double setter first
          try {
            java.lang.reflect.Method method = target.getClass().getMethod(setterName, double.class);
            method.invoke(target, value.getAsDouble());
          } catch (NoSuchMethodException e) {
            // Try int setter
            java.lang.reflect.Method method = target.getClass().getMethod(setterName, int.class);
            method.invoke(target, value.getAsInt());
          }
        } else if (value.getAsJsonPrimitive().isBoolean()) {
          java.lang.reflect.Method method = target.getClass().getMethod(setterName, boolean.class);
          method.invoke(target, value.getAsBoolean());
        } else if (value.getAsJsonPrimitive().isString()) {
          try {
            target.getClass().getMethod(setterName, String.class).invoke(target, value.getAsString());
          } catch (NoSuchMethodException noStringSetter) {
            for (java.lang.reflect.Method candidate : target.getClass().getMethods()) {
              if (candidate.getName().equals(setterName) && candidate.getParameterCount() == 1
                  && candidate.getParameterTypes()[0].isEnum()) {
                for (Object option : candidate.getParameterTypes()[0].getEnumConstants()) {
                  if (((Enum<?>) option).name().equals(value.getAsString())) {
                    candidate.invoke(target, option);
                    return;
                  }
                }
                throw new IllegalArgumentException("Unknown " + propName + " option " + value.getAsString());
              }
            }
            throw noStringSetter;
          }
        }
      } else {
        throw new IllegalArgumentException("Expected a scalar, a numeric array or [value, unit]");
      }
    } catch (NoSuchMethodException e) {
      warnings.add("Property '" + propName + "' not found on " + targetName + " (tried " + setterName + ")");
    } catch (Exception e) {
      Throwable cause = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause()
          : e;
      warnings.add("Error setting '" + propName + "' on " + targetName + ": " + cause);
    }
  }

  /**
   * Reports whether every element in a JSON array is numeric.
   *
   * @param array array to inspect
   * @return {@code true} when the array is non-empty and contains only numeric primitives
   */
  private boolean isNumericArray(JsonArray array) {
    if (array.size() == 0) {
      return false;
    }
    for (JsonElement element : array) {
      if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
        return false;
      }
    }
    return true;
  }

  private void invokeNoArg(Object target, String targetName, String methodName) {
    try {
      java.lang.reflect.Method method = target.getClass().getMethod(methodName);
      method.invoke(target);
    } catch (Exception e) {
      warnings.add("Error invoking '" + methodName + "' on " + targetName + ": " + e.getMessage());
    }
  }

  /**
   * Convenience method to build and run a process from JSON.
   *
   * @param json the JSON process definition
   * @return the simulation result with report
   */
  public static SimulationResult buildAndRun(String json) {
    JsonProcessBuilder builder = new JsonProcessBuilder();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    if (!root.has("autoRun")) {
      root.addProperty("autoRun", true);
    }
    return builder.buildFromJsonObject(root);
  }

  /**
   * Convenience method to build and run a process from JSON with a pre-built fluid.
   *
   * <p>
   * This overload is used when the fluid has been loaded from an external source (e.g., an Eclipse E300 file via
   * {@link neqsim.thermo.util.readwrite.EclipseFluidReadWrite}) and should be used instead of the fluid definition in
   * the JSON. The pre-built fluid preserves all critical properties (Tc, Pc, acentric factor, MW, BIPs) for both
   * standard and hypothetical/pseudo components.
   *
   * @param json the JSON process definition (the 'fluid' section is ignored)
   * @param fluid the pre-built thermodynamic system to use
   * @return the simulation result with report
   */
  public static SimulationResult buildAndRun(String json, SystemInterface fluid) {
    JsonProcessBuilder builder = new JsonProcessBuilder();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    if (!root.has("autoRun")) {
      root.addProperty("autoRun", true);
    }
    return builder.buildFromJsonObject(root, fluid);
  }

  /**
   * Convenience method to build (without running) a process from JSON.
   *
   * @param json the JSON process definition
   * @return the simulation result with the ProcessSystem
   */
  public static SimulationResult buildOnly(String json) {
    JsonProcessBuilder builder = new JsonProcessBuilder();
    return builder.build(json);
  }

  /**
   * Generates ordinary compressor, intercooler and knockout drum definitions for a process array. Intermediate
   * discharge pressure accounts for cooler loss before the next stage. Each drum exposes liquidOut for a separate
   * condensate destination.
   *
   * @param name train prefix
   * @param inlet upstream stream reference
   * @param suctionBara first suction pressure in bara
   * @param dischargeBara final discharge pressure in bara
   * @param stages stage count from one to twenty
   * @param coolerC interstage cooler outlet in degrees Celsius
   * @param lossBar pressure loss per intercooler in bar
   * @return ordered process entries with equal compressor pressure ratios
   */
  public static JsonArray compressionTrain(String name, String inlet, double suctionBara, double dischargeBara,
      int stages, double coolerC, double lossBar) {
    if (name == null || name.trim().isEmpty() || inlet == null || inlet.trim().isEmpty() || stages < 1 || stages > 20
        || !(suctionBara > 0 && dischargeBara > suctionBara && Double.isFinite(dischargeBara))
        || !(lossBar >= 0 && Double.isFinite(lossBar)) || !(coolerC > -273.15 && Double.isFinite(coolerC))) {
      throw new IllegalArgumentException("Invalid compression train settings");
    }
    double low = 1.0;
    double high = (dischargeBara + lossBar) / suctionBara;
    for (int iteration = 0; iteration < 64; iteration++) {
      double ratio = low + (high - low) / 2;
      double pressure = suctionBara;
      for (int i = 1; i <= stages; i++) {
        pressure = pressure * ratio - (i == stages ? 0 : lossBar);
      }
      if (pressure < dischargeBara)
        low = ratio;
      else
        high = ratio;
    }
    com.google.gson.Gson encoder = new com.google.gson.Gson();
    JsonArray train = new JsonArray();
    double suction = suctionBara;
    String upstream = inlet;
    for (int i = 1; i <= stages; i++) {
      String compressor = name + "-K" + i;
      double discharge = i == stages ? dischargeBara : suction * high;
      if (!(discharge > suction && Double.isFinite(discharge)))
        throw new IllegalArgumentException("Excessive interstage loss");
      JsonObject stage = trainUnit("Compressor", compressor, upstream);
      stage.getAsJsonObject("properties").add("outletPressure", encoder.toJsonTree(new Object[] {discharge, "bara"}));
      train.add(stage);
      if (i < stages) {
        suction = discharge - lossBar;
        if (!(suction > 0))
          throw new IllegalArgumentException("Nonpositive interstage pressure");
        String cooler = name + "-E" + i;
        String drum = name + "-V" + i;
        JsonObject exchanger = trainUnit("Cooler", cooler, compressor + ".out");
        exchanger.getAsJsonObject("properties").add("outletTemperature",
            encoder.toJsonTree(new Object[] {coolerC, "C"}));
        exchanger.getAsJsonObject("properties").add("outletPressure",
            encoder.toJsonTree(new Object[] {suction, "bara"}));
        train.add(exchanger);
        train.add(trainUnit("Separator", drum, cooler + ".out"));
        upstream = drum + ".gasOut";
      }
    }
    return train;
  }

  /**
   * Creates a train entry with an empty property block.
   *
   * @param type equipment type
   * @param name generated tag
   * @param inlet upstream port
   * @return equipment definition
   */
  private static JsonObject trainUnit(String type, String name, String inlet) {
    JsonObject unit = new JsonObject();
    unit.addProperty("type", type);
    unit.addProperty("name", name);
    unit.addProperty("inlet", inlet);
    unit.add("properties", new JsonObject());
    return unit;
  }
}
