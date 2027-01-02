package neqsim.process.processmodel;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.mechanicaldesign.valve.ControlValveSizingInterface;
import neqsim.process.mechanicaldesign.valve.ControlValveSizing_IEC_60534;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.absorber.WaterStripperColumn;
import neqsim.process.equipment.compressor.AntiSurge;
import neqsim.process.equipment.compressor.BoundaryCurve;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartInterface;
import neqsim.process.equipment.compressor.CompressorDriver;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.filter.Filter;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchanger;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchanger2;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.membrane.MembraneSeparator;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pipeline.PipeLineInterface;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.ComponentSplitter;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.AccelerationMethod;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.StreamTransition;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.component.ComponentEos;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Exports a {@link ProcessSystem} to the JSON schema consumed by {@link JsonProcessBuilder}.
 *
 * <p>
 * The exported JSON is round-trippable: {@code ProcessSystem -> toJson() -> JsonProcessBuilder ->
 * ProcessSystem}. Streams are serialized first, followed by equipment in topological order. Each equipment unit
 * references its inlet stream(s) by name using dot-notation for specific outlet ports (e.g. {@code "HP Sep.gasOut"}).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class JsonProcessExporter {
  private static final Logger logger = LogManager.getLogger(JsonProcessExporter.class);

  /** Map from stream identity to the reference string that reaches it. */
  private final IdentityHashMap<StreamInterface, String> streamRefMap = new IdentityHashMap<StreamInterface, String>();

  /** Map from materialized boundary stream identity to named fluid reference. */
  private final IdentityHashMap<StreamInterface, String> boundaryFluidRefMap = new IdentityHashMap<StreamInterface, String>();

  /** Map from explicit stream unit identity to named fluid reference. */
  private final IdentityHashMap<StreamInterface, String> streamUnitFluidRefMap = new IdentityHashMap<StreamInterface, String>();

  /** Map from equipment name to processed flag. */
  private final Map<String, Boolean> processed = new LinkedHashMap<String, Boolean>();

  /** Connections that could not be written to the JSON during the most recent export. */
  private final List<String> exportWarnings = new ArrayList<String>();

  /**
   * Gets the connections that could not be exported during the most recent export.
   *
   * <p>
   * A unit whose inlet stream has no reference would be rebuilt without that connection (an open recycle or a column
   * without feed), so each such case is reported instead of being dropped silently.
   * </p>
   *
   * @return unmodifiable list of warning messages, empty when every inlet was exported
   */
  public List<String> getExportWarnings() {
    return java.util.Collections.unmodifiableList(exportWarnings);
  }

  /**
   * Exports a ProcessSystem to a JSON string that can be consumed by {@link JsonProcessBuilder#build(String)}.
   *
   * @param process the process system to export
   * @return JSON string in the JsonProcessBuilder schema
   */
  public String toJson(ProcessSystem process) {
    return toJson(process, true);
  }

  /**
   * Exports a ProcessSystem to a JSON string.
   *
   * @param process the process system to export
   * @param prettyPrint whether to format the JSON with indentation
   * @return JSON string in the JsonProcessBuilder schema
   */
  public String toJson(ProcessSystem process, boolean prettyPrint) {
    JsonObject root = toJsonObject(process);
    Gson gson;
    if (prettyPrint) {
      gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    } else {
      gson = new GsonBuilder().serializeSpecialFloatingPointValues().create();
    }
    return gson.toJson(root);
  }

  /**
   * Exports a ProcessSystem to a JsonObject.
   *
   * @param process the process system to export
   * @return JsonObject in the JsonProcessBuilder schema
   */
  public JsonObject toJsonObject(ProcessSystem process) {
    streamRefMap.clear();
    boundaryFluidRefMap.clear();
    streamUnitFluidRefMap.clear();
    processed.clear();
    exportWarnings.clear();

    List<ProcessEquipmentInterface> units = process.getUnitOperations();

    // Phase 1: Build stream reference map (stream identity -> "equipmentName.port")
    buildStreamRefMap(units);

    // Phase 1b: Materialize inlet streams owned by other ProcessSystems.
    List<StreamInterface> boundaryStreams = registerExternalInletStreams(units);
    registerStreamUnitFluids(units);

    // Phase 2: Extract fluid definition from the first feed stream
    SystemInterface fluid = findFeedFluid(units);

    // Phase 3: Build JSON
    JsonObject root = new JsonObject();

    // Fluid section
    if (fluid != null) {
      root.add("fluid", exportFluid(fluid));
    }

    JsonObject namedFluids = exportStreamUnitFluids(units);
    JsonObject boundaryFluids = exportBoundaryFluids(boundaryStreams);
    for (Map.Entry<String, com.google.gson.JsonElement> entry : boundaryFluids.entrySet()) {
      namedFluids.add(entry.getKey(), entry.getValue());
    }

    // Process section — ordered array of units
    JsonArray processArray = new JsonArray();
    for (StreamInterface boundaryStream : boundaryStreams) {
      JsonObject boundaryJson = exportBoundaryStream(boundaryStream);
      if (boundaryJson != null) {
        processArray.add(boundaryJson);
      }
    }
    for (ProcessEquipmentInterface unit : units) {
      JsonObject unitJson = exportUnit(unit);
      if (unitJson != null) {
        if (unit instanceof StreamTransition) {
          StreamTransition transition = (StreamTransition) unit;
          String ref = sanitizeFluidReference(unit.getName()) + "_target";
          while (namedFluids.has(ref)) {
            ref += "_";
          }
          namedFluids.add(ref, exportFluid(transition.getOutletStream().getFluid()));
          unitJson.addProperty("fluidRef", ref);
          if (!transition.isRequireAllComponents()) {
            if (!unitJson.has("properties")) {
              unitJson.add("properties", new JsonObject());
            }
            unitJson.getAsJsonObject("properties").addProperty("requireAllComponents", false);
          }
        }
        processArray.add(unitJson);
      }
    }
    if (namedFluids.size() > 0) {
      root.add("fluids", namedFluids);
    }
    root.add("process", processArray);

    return root;
  }

  /**
   * Builds a mapping from stream object identity to string reference. Feed streams (top-level Stream objects) map to
   * their name. Outlet streams from equipment map to "equipmentName.portName".
   *
   * @param units the ordered list of unit operations
   */
  private void buildStreamRefMap(List<ProcessEquipmentInterface> units) {
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        streamRefMap.put((StreamInterface) unit, unit.getName());
      }
    }
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof Recycle) {
        // The outlet of a recycle is its tear stream; keep the name of that stream when it is a stream unit.
        StreamInterface tearStream = ((Recycle) unit).getOutletStream();
        if (tearStream != null && streamRefMap.containsKey(tearStream)) {
          continue;
        }
      }
      if (!(unit instanceof StreamInterface)) {
        mapOutletStreams(unit);
      }
    }
  }

  /**
   * Registers inlet streams that are not produced by, or explicitly added to, the exported process.
   *
   * <p>
   * Multi-area {@link ProcessModel}s often share stream objects between {@link ProcessSystem} instances. When an area
   * is exported independently, those shared input streams have no local producer and would otherwise become blank or
   * unresolved inlet references in JSON. This method assigns each external stream a synthetic boundary stream name and
   * stores it in {@link #streamRefMap}, allowing downstream equipment to wire to an explicit feed stream after JSON
   * import.
   * </p>
   *
   * @param units process units being exported
   * @return external inlet streams in deterministic export order
   */
  private List<StreamInterface> registerExternalInletStreams(List<ProcessEquipmentInterface> units) {
    List<StreamInterface> boundaryStreams = new ArrayList<StreamInterface>();
    IdentityHashMap<StreamInterface, Boolean> seen = new IdentityHashMap<StreamInterface, Boolean>();
    Map<String, Boolean> usedNames = new LinkedHashMap<String, Boolean>();

    for (ProcessEquipmentInterface unit : units) {
      usedNames.put(unit.getName(), Boolean.TRUE);
    }

    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        continue;
      }
      for (StreamInterface inlet : getInletStreams(unit)) {
        if (inlet == null || streamRefMap.containsKey(inlet) || seen.containsKey(inlet)) {
          continue;
        }
        if (inlet.getFluid() == null) {
          continue;
        }
        String boundaryName = uniqueBoundaryStreamName(inlet, usedNames);
        String fluidRef = boundaryName + "_fluid";
        streamRefMap.put(inlet, boundaryName);
        boundaryFluidRefMap.put(inlet, fluidRef);
        boundaryStreams.add(inlet);
        seen.put(inlet, Boolean.TRUE);
        usedNames.put(boundaryName, Boolean.TRUE);
      }
    }
    return boundaryStreams;
  }

  /**
   * Gets the inlet streams for an equipment unit with a reflection fallback for legacy equipment.
   *
   * @param unit equipment unit to inspect
   * @return list of non-null inlet streams, possibly empty
   */
  private List<StreamInterface> getInletStreams(ProcessEquipmentInterface unit) {
    List<StreamInterface> inlets = new ArrayList<StreamInterface>();
    try {
      List<StreamInterface> listedInlets = unit.getInletStreams();
      if (listedInlets != null) {
        for (StreamInterface inlet : listedInlets) {
          if (inlet != null) {
            inlets.add(inlet);
          }
        }
      }
    } catch (Exception e) {
      // Fall back below for legacy equipment without a robust getInletStreams implementation.
    }
    if (inlets.isEmpty()) {
      try {
        StreamInterface inlet = (StreamInterface) unit.getClass().getMethod("getInletStream").invoke(unit);
        if (inlet != null) {
          inlets.add(inlet);
        }
      } catch (Exception e) {
        // No single inlet accessor available.
      }
    }
    return inlets;
  }

  /**
   * Creates a unique synthetic boundary stream name for an external inlet stream.
   *
   * @param stream external inlet stream
   * @param usedNames names already used in the exported process
   * @return unique boundary stream name safe for dot-notation references
   */
  private String uniqueBoundaryStreamName(StreamInterface stream, Map<String, Boolean> usedNames) {
    String originalName = stream.getName();
    String baseName = originalName == null ? "stream" : originalName.trim();
    if (baseName.isEmpty()) {
      baseName = "stream";
    }
    baseName = "boundary_" + baseName.replaceAll("[^A-Za-z0-9_]+", "_");
    if (baseName.endsWith("_")) {
      baseName = baseName.substring(0, baseName.length() - 1);
    }
    if (baseName.isEmpty()) {
      baseName = "boundary_stream";
    }

    String candidate = baseName;
    int suffix = 2;
    while (usedNames.containsKey(candidate)) {
      candidate = baseName + "_" + suffix;
      suffix++;
    }
    return candidate;
  }

  /**
   * Exports named fluids for all materialized boundary streams.
   *
   * @param boundaryStreams external inlet streams to export
   * @return JSON object containing one named fluid per boundary stream
   */
  private JsonObject exportBoundaryFluids(List<StreamInterface> boundaryStreams) {
    JsonObject fluids = new JsonObject();
    for (StreamInterface boundaryStream : boundaryStreams) {
      String fluidRef = boundaryFluidRefMap.get(boundaryStream);
      if (fluidRef != null && boundaryStream.getFluid() != null) {
        fluids.add(fluidRef, exportFluid(boundaryStream.getFluid()));
      }
    }
    return fluids;
  }

  /**
   * Finds the reference of the equipment outlet that a stream unit is an alias of.
   *
   * @param stream the stream unit
   * @param unitName the name of the stream unit
   * @return the outlet reference such as {@code Heater.outlet}, or null if the stream is not an outlet of another unit
   */
  private String outletAliasReference(StreamInterface stream, String unitName) {
    String reference = streamRefMap.get(stream);
    if (reference != null && reference.contains(".") && !reference.equals(unitName)) {
      return reference;
    }
    return null;
  }

  /**
   * Registers named fluid references for explicit stream units.
   *
   * @param units process units to inspect
   */
  private void registerStreamUnitFluids(List<ProcessEquipmentInterface> units) {
    Map<String, Boolean> usedRefs = new LinkedHashMap<String, Boolean>();
    for (ProcessEquipmentInterface unit : units) {
      if (!(unit instanceof StreamInterface)) {
        continue;
      }
      StreamInterface stream = (StreamInterface) unit;
      if (stream.getFluid() == null || outletAliasReference(stream, unit.getName()) != null) {
        continue;
      }
      String baseRef = sanitizeFluidReference(unit.getName()) + "_fluid";
      String fluidRef = makeUniqueFluidReference(baseRef, usedRefs);
      streamUnitFluidRefMap.put(stream, fluidRef);
    }
  }

  /**
   * Exports named fluids for explicit stream units.
   *
   * @param units process units to inspect
   * @return JSON object containing one named fluid per stream unit
   */
  private JsonObject exportStreamUnitFluids(List<ProcessEquipmentInterface> units) {
    JsonObject fluids = new JsonObject();
    for (ProcessEquipmentInterface unit : units) {
      if (!(unit instanceof StreamInterface)) {
        continue;
      }
      StreamInterface stream = (StreamInterface) unit;
      String fluidRef = streamUnitFluidRefMap.get(stream);
      if (fluidRef != null && stream.getFluid() != null) {
        fluids.add(fluidRef, exportFluid(stream.getFluid()));
      }
    }
    return fluids;
  }

  /**
   * Sanitizes a stream name for use as a named-fluid key.
   *
   * @param name stream name to sanitize
   * @return sanitized fluid-reference base name
   */
  private String sanitizeFluidReference(String name) {
    String sanitized = name == null ? "stream" : name.replaceAll("[^A-Za-z0-9_]+", "_");
    sanitized = sanitized.replaceAll("_+", "_");
    while (sanitized.startsWith("_")) {
      sanitized = sanitized.substring(1);
    }
    while (sanitized.endsWith("_")) {
      sanitized = sanitized.substring(0, sanitized.length() - 1);
    }
    return sanitized.isEmpty() ? "stream" : sanitized;
  }

  /**
   * Makes a unique fluid-reference key.
   *
   * @param baseRef preferred fluid-reference key
   * @param usedRefs map of already-used keys
   * @return unique fluid-reference key
   */
  private String makeUniqueFluidReference(String baseRef, Map<String, Boolean> usedRefs) {
    String candidate = baseRef;
    int suffix = 2;
    while (usedRefs.containsKey(candidate)) {
      candidate = baseRef + "_" + suffix;
      suffix++;
    }
    usedRefs.put(candidate, Boolean.TRUE);
    return candidate;
  }

  /**
   * Exports a materialized boundary stream unit for an external inlet stream.
   *
   * @param boundaryStream external inlet stream to export as a local stream
   * @return stream JSON definition, or null if the stream was not registered
   */
  private JsonObject exportBoundaryStream(StreamInterface boundaryStream) {
    String streamName = streamRefMap.get(boundaryStream);
    if (streamName == null) {
      return null;
    }

    JsonObject json = new JsonObject();
    json.addProperty("type", "Stream");
    json.addProperty("name", streamName);
    String fluidRef = boundaryFluidRefMap.get(boundaryStream);
    if (fluidRef != null) {
      json.addProperty("fluidRef", fluidRef);
    }
    exportStreamProperties(json, boundaryStream, true);
    return json;
  }

  /**
   * Gets the JSON stream reference assigned to a stream during the most recent export.
   *
   * @param stream stream object to look up
   * @return JSON reference such as {@code feed}, {@code HP Sep.gasOut}, or {@code null} when the stream was not part of
   * the most recent export
   */
  public String getStreamReference(StreamInterface stream) {
    return streamRefMap.get(stream);
  }

  /**
   * Indexes material ports using the same reference strings as a process export.
   *
   * @param process live process system
   * @return stream references and their live streams
   */
  public static Map<String, StreamInterface> indexStreams(ProcessSystem process) {
    JsonProcessExporter exporter = new JsonProcessExporter();
    exporter.buildStreamRefMap(process.getUnitOperations());
    exporter.registerExternalInletStreams(process.getUnitOperations());
    return exporter.getReferencedStreams();
  }

  /**
   * Returns the material streams named by the most recent export in reference order.
   *
   * @return stream references and their live streams
   */
  public Map<String, StreamInterface> getReferencedStreams() {
    Map<String, StreamInterface> streams = new java.util.TreeMap<>();
    streamRefMap.forEach((stream, ref) -> streams.put(ref, stream));
    return streams;
  }

  /**
   * Maps outlet streams of an equipment unit to their reference strings.
   *
   * @param unit the equipment unit
   */
  private void mapOutletStreams(ProcessEquipmentInterface unit) {
    String name = unit.getName();

    if (unit instanceof Separator) {
      Separator sep = (Separator) unit;
      StreamInterface gasOut = sep.getGasOutStream();
      StreamInterface liqOut = sep.getLiquidOutStream();
      if (gasOut != null) {
        streamRefMap.put(gasOut, name + ".gasOut");
      }
      if (liqOut != null) {
        streamRefMap.put(liqOut, name + ".liquidOut");
      }
      if (unit instanceof ThreePhaseSeparator) {
        ThreePhaseSeparator sep3 = (ThreePhaseSeparator) unit;
        try {
          StreamInterface waterOut = sep3.getWaterOutStream();
          if (waterOut != null) {
            streamRefMap.put(waterOut, name + ".waterOut");
          }
        } catch (Exception e) {
          // no water outlet
        }
      }
    } else if (unit instanceof ComponentSplitter) {
      ComponentSplitter compSplitter = (ComponentSplitter) unit;
      List<StreamInterface> outlets = compSplitter.getOutletStreams();
      if (outlets != null) {
        for (int i = 0; i < outlets.size(); i++) {
          if (outlets.get(i) != null) {
            streamRefMap.put(outlets.get(i), name + ".split" + i);
          }
        }
      }
    } else if (unit instanceof Splitter) {
      Splitter splitter = (Splitter) unit;
      List<StreamInterface> outlets = splitter.getOutletStreams();
      if (outlets != null) {
        for (int i = 0; i < outlets.size(); i++) {
          if (outlets.get(i) != null) {
            streamRefMap.put(outlets.get(i), name + ".split" + i);
          }
        }
      }
    } else if (unit instanceof Manifold) {
      Manifold manifold = (Manifold) unit;
      List<StreamInterface> outlets = manifold.getOutletStreams();
      if (outlets != null) {
        for (int i = 0; i < outlets.size(); i++) {
          if (outlets.get(i) != null) {
            streamRefMap.put(outlets.get(i), name + ".split" + i);
          }
        }
      }
    } else if (unit instanceof MultiStreamHeatExchangerInterface) {
      List<StreamInterface> sides = unit.getOutletStreams();
      for (int i = 0; i < sides.size(); i++) {
        streamRefMap.put(sides.get(i), name + ".hx" + i);
      }
    } else if (unit instanceof HeatExchanger) {
      HeatExchanger hx = (HeatExchanger) unit;
      try {
        StreamInterface out0 = hx.getOutStream(0);
        StreamInterface out1 = hx.getOutStream(1);
        if (out0 != null) {
          streamRefMap.put(out0, name + ".outlet");
        }
        if (out1 != null) {
          streamRefMap.put(out1, name + ".outlet1");
        }
      } catch (Exception e) {
        // fallback
        List<StreamInterface> outlets = unit.getOutletStreams();
        if (outlets != null) {
          for (int i = 0; i < outlets.size(); i++) {
            if (outlets.get(i) != null) {
              streamRefMap.put(outlets.get(i), name + ".outlet");
            }
          }
        }
      }
    } else if (unit instanceof Mixer) {
      Mixer mixer = (Mixer) unit;
      List<StreamInterface> outlets = mixer.getOutletStreams();
      if (outlets != null && !outlets.isEmpty() && outlets.get(0) != null) {
        streamRefMap.put(outlets.get(0), name + ".outlet");
      }
    } else if (unit instanceof DistillationColumn) {
      DistillationColumn column = (DistillationColumn) unit;
      if (column.getGasOutStream() != null) {
        streamRefMap.put(column.getGasOutStream(), name + ".gasOut");
      }
      if (column.getLiquidOutStream() != null) {
        streamRefMap.put(column.getLiquidOutStream(), name + ".liquidOut");
      }
    } else {
      // Generic two-port equipment (Compressor, Valve, Heater, Cooler, Pump, etc.)
      List<StreamInterface> outlets = unit.getOutletStreams();
      if (outlets != null && !outlets.isEmpty() && outlets.get(0) != null) {
        streamRefMap.put(outlets.get(0), name + ".outlet");
        for (StreamInterface outlet : outlets.subList(1, outlets.size())) {
          String port = outlet == null ? null : JsonStreamConnections.portOf(unit, outlet);
          if (port != null) {
            streamRefMap.putIfAbsent(outlet, name + "." + port);
          }
        }
      }
    }
  }

  /**
   * Finds the first feed stream's fluid for the fluid section.
   *
   * @param units the ordered list of unit operations
   * @return the fluid from the first Stream, or null
   */
  private SystemInterface findFeedFluid(List<ProcessEquipmentInterface> units) {
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        SystemInterface fluid = unit.getFluid();
        if (fluid != null) {
          return fluid;
        }
      }
    }
    return null;
  }

  /**
   * Exports the component that the flashes look for as a solid. The JSON format holds one such component.
   *
   * @param fluid fluid with the solid check on
   * @param fluidJson exported fluid
   */
  private static void exportSelectedSolid(SystemInterface fluid, JsonObject fluidJson) {
    String selected = null;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (fluid.getPhase(0).getComponent(i).doSolidCheck()) {
        if (selected != null) {
          logger.warn("The JSON format holds one solid component. The solid check for several is left out");
          return;
        }
        selected = fluid.getPhase(0).getComponent(i).getComponentName();
      }
    }
    if (selected != null) {
      fluidJson.addProperty("solidPhaseCheck", selected);
    }
  }

  /**
   * Exports a fluid (SystemInterface) to a JSON object matching the JsonProcessBuilder schema.
   *
   * <p>
   * For characterized (TBP/plus) fractions, exports critical properties (Tc, Pc, acentric factor, molar mass, density)
   * so the fluid can be reconstructed without the original E300/PVT source file. Binary interaction parameters (BICs)
   * are exported when any non-zero value is present.
   * </p>
   *
   * @param fluid the fluid to export
   * @return JsonObject with model, temperature, pressure, mixingRule, components, and optionally
   * characterizedComponents and binaryInteractionParameters
   */
  private JsonObject exportFluid(SystemInterface fluid) {
    JsonObject fluidJson = new JsonObject();

    // Map model name to the short form used by JsonProcessBuilder
    fluidJson.addProperty("model", mapModelName(fluid.getModelName()));
    fluidJson.addProperty("temperature", fluid.getTemperature());
    fluidJson.addProperty("pressure", fluid.getPressure());

    // Export the mixing rule as the EosMixingRuleType enum constant name (e.g. "CLASSIC_TX_CPA")
    // so the builder can reconstruct it via setMixingRule(String). The display name returned by
    // getMixingRuleName() (e.g. "classic-CPA") is not parseable by EosMixingRuleType.byName.
    MixingRuleTypeInterface mixingRuleType = fluid.getMixingRule();
    if (mixingRuleType != null) {
      fluidJson.addProperty("mixingRule", EosMixingRuleType.byValue(mixingRuleType.getValue()).name());
    } else {
      fluidJson.addProperty("mixingRule", "classic");
    }

    if (fluid.doMultiPhaseCheck()) {
      fluidJson.addProperty("multiPhaseCheck", true);
    } else if (fluid.hasComponent("water")) {
      // The builder switches the check on for wet fluids when the field is missing, so keep an explicit off.
      fluidJson.addProperty("multiPhaseCheck", false);
    }

    if (fluid.doSolidPhaseCheck()) {
      exportSelectedSolid(fluid, fluidJson);
    }
    if (fluid.getForcedSinglePhaseType() != null) {
      fluidJson.addProperty("forceSinglePhase", fluid.getForcedSinglePhaseType().getDesc());
    }

    if (fluid.getPhase(0) != null) {
      fluidJson.addProperty("useVolumeCorrection", fluid.getPhase(0).useVolumeCorrection());
    }

    // Components: separate database components from characterized fractions
    JsonObject components = new JsonObject();
    JsonArray characterizedComponents = new JsonArray();
    boolean hasCharacterized = false;

    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface comp = fluid.getPhase(0).getComponent(i);
      String compName = comp.getComponentName();
      // Clamp tiny negative mole fractions (numerical noise from a converged flash) to zero so the
      // builder's addComponent does not reject the component with a negative-moles error.
      double moleFraction = Math.max(0.0, comp.getz());

      if (comp.isIsTBPfraction() || comp.isIsPlusFraction()) {
        // Characterized fraction — export full properties for reconstruction
        JsonObject charComp = new JsonObject();
        charComp.addProperty("name", compName);
        charComp.addProperty("moleFraction", moleFraction);
        charComp.addProperty("molarMass", comp.getMolarMass());
        charComp.addProperty("density", comp.getNormalLiquidDensity());
        charComp.addProperty("Tc", comp.getTC());
        charComp.addProperty("Pc", comp.getPC());
        charComp.addProperty("acentricFactor", comp.getAcentricFactor());
        addFiniteProperty(charComp, "normalBoilingPoint", comp.getNormalBoilingPoint());
        addFiniteProperty(charComp, "criticalVolume", comp.getCriticalVolume());
        addFiniteProperty(charComp, "parachor", comp.getParachorParameter());
        addFiniteProperty(charComp, "racketZ", comp.getRacketZ());
        addFiniteProperty(charComp, "volumeCorrection", comp.getVolumeCorrectionConst());
        addFiniteProperty(charComp, "volumeShift", comp.getVolumeCorrectionConst());
        if (comp.isIsPlusFraction()) {
          charComp.addProperty("isPlusFraction", true);
        }
        characterizedComponents.add(charComp);
        hasCharacterized = true;
      } else {
        // Standard database component
        components.addProperty(compName, moleFraction);
      }
    }

    fluidJson.add("components", components);
    if (hasCharacterized) {
      fluidJson.add("characterizedComponents", characterizedComponents);
    }

    fluidJson.add("componentProperties", exportComponentProperties(fluid));

    // Export BICs (binary interaction parameters) if any non-zero values
    exportBinaryInteractionParameters(fluidJson, fluid);

    return fluidJson;
  }

  /**
   * Exports component-level property overrides for all components in a fluid.
   *
   * @param fluid the fluid system to export
   * @return component property definitions for rebuilding E300-like fluids
   */
  private JsonArray exportComponentProperties(SystemInterface fluid) {
    JsonArray componentProperties = new JsonArray();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      componentProperties.add(exportComponentProperties(fluid.getPhase(0).getComponent(i)));
    }
    return componentProperties;
  }

  /**
   * Exports component-level properties that are not preserved by component name and composition alone.
   *
   * @param component the component to export
   * @return a JSON object with component properties
   */
  private JsonObject exportComponentProperties(ComponentInterface component) {
    JsonObject props = new JsonObject();
    props.addProperty("name", component.getComponentName());
    props.addProperty("moleFraction", component.getz());
    addFiniteProperty(props, "molarMass", component.getMolarMass());
    addFiniteProperty(props, "density", component.getNormalLiquidDensity());
    addFiniteProperty(props, "Tc", component.getTC());
    addFiniteProperty(props, "Pc", component.getPC());
    addFiniteProperty(props, "acentricFactor", component.getAcentricFactor());
    addFiniteProperty(props, "normalBoilingPoint", component.getNormalBoilingPoint());
    addFiniteProperty(props, "criticalVolume", component.getCriticalVolume());
    addFiniteProperty(props, "parachor", component.getParachorParameter());
    addFiniteProperty(props, "racketZ", component.getRacketZ());
    addFiniteProperty(props, "volumeCorrection", component.getVolumeCorrectionConst());
    addFiniteProperty(props, "volumeShift", component.getVolumeCorrectionConst());
    if (component instanceof ComponentEos) {
      ComponentEos eosComponent = (ComponentEos) component;
      if (eosComponent.hasOmegaAOverride()) {
        addFiniteProperty(props, "omegaA", eosComponent.getOmegaAOverride());
      }
    }
    if (component.isIsTBPfraction()) {
      props.addProperty("isTBPfraction", true);
    }
    if (component.isIsPlusFraction()) {
      props.addProperty("isPlusFraction", true);
    }
    return props;
  }

  /**
   * Adds a numeric property when the value can be represented in standard JSON.
   *
   * @param json the object to update
   * @param name the property name
   * @param value the property value
   */
  private void addFiniteProperty(JsonObject json, String name, double value) {
    if (!Double.isNaN(value) && !Double.isInfinite(value)) {
      json.addProperty(name, value);
    }
  }

  /**
   * Exports the binary interaction parameters from the fluid's mixing rule.
   *
   * <p>
   * A symmetric pair retains the legacy compact shape with only {@code kij}, plus {@code kijT1} when its shared
   * temperature coefficient is non-zero. Composition-dependent pairs use {@code kij}/{@code kijT1} for the
   * {@code comp1}-rich limit and add {@code kji}/{@code kjiT1} only when the {@code comp2}-rich limit differs. This
   * keeps ordinary process JSON unchanged while preventing directional E300/CPA parameters from being silently
   * symmetrized.
   * </p>
   *
   * @param fluidJson the fluid JSON object to add BICs to
   * @param fluid the fluid system
   */
  private void exportBinaryInteractionParameters(JsonObject fluidJson, SystemInterface fluid) {
    PhaseInterface phase = fluid.getPhase(0);
    if (phase == null) {
      return;
    }

    Object mixRule = phase.getMixingRule();
    if (!(mixRule instanceof EosMixingRulesInterface)) {
      return;
    }

    EosMixingRulesInterface eosMixRule = (EosMixingRulesInterface) mixRule;
    EosMixingRuleType activeRuleType = EosMixingRuleType.byValue(fluid.getMixingRule().getValue());
    int nComp = fluid.getNumberOfComponents();
    JsonArray bicsArray = new JsonArray();
    boolean hasParameters = false;

    for (int i = 0; i < nComp; i++) {
      for (int j = i + 1; j < nComp; j++) {
        hasParameters |= addBinaryInteractionParameter(bicsArray, fluid, eosMixRule, activeRuleType, i, j);
      }
    }

    if (hasParameters) {
      fluidJson.add("binaryInteractionParameters", bicsArray);
    }
  }

  /**
   * Adds one compact binary-interaction entry when the pair has a non-zero or directional parameter.
   *
   * @param entries destination array
   * @param fluid fluid that owns the component names
   * @param rule reference phase mixing rule
   * @param activeRuleType mixing-rule type whose coefficients affect the fluid
   * @param first first component index
   * @param second second component index
   * @return true when an entry was added
   */
  private boolean addBinaryInteractionParameter(JsonArray entries, SystemInterface fluid, EosMixingRulesInterface rule,
      EosMixingRuleType activeRuleType, int first, int second) {
    String firstName = fluid.getPhase(0).getComponent(first).getComponentName();
    String secondName = fluid.getPhase(0).getComponent(second).getComponentName();
    double sharedKij = finiteBinaryInteractionParameter(rule.getBinaryInteractionParameter(first, second), "kij",
        firstName, secondName);
    boolean temperatureDependent = supportsTemperatureDependentBips(activeRuleType);
    double sharedKijT1 = temperatureDependent
        ? finiteBinaryInteractionParameter(rule.getBinaryInteractionParameterT1(first, second), "kijT1", firstName,
            secondName)
        : 0.0;
    boolean directional = activeRuleType == EosMixingRuleType.CLASSIC_TX_CPA;
    double firstRichKij = directional
        ? finiteBinaryInteractionParameter(rule.getBinaryInteractionParameterij(first, second), "kij", firstName,
            secondName)
        : sharedKij;
    double secondRichKij = directional
        ? finiteBinaryInteractionParameter(rule.getBinaryInteractionParameterji(first, second), "kji", firstName,
            secondName)
        : sharedKij;
    double firstRichKijT1 = directional
        ? finiteBinaryInteractionParameter(rule.getBinaryInteractionParameterijT1(first, second), "kijT1", firstName,
            secondName)
        : sharedKijT1;
    double secondRichKijT1 = directional
        ? finiteBinaryInteractionParameter(rule.getBinaryInteractionParameterjiT1(first, second), "kjiT1", firstName,
            secondName)
        : sharedKijT1;
    double kij = directional ? firstRichKij : sharedKij;
    double kijT1 = directional ? firstRichKijT1 : sharedKijT1;
    if (Double.compare(kij, 0.0) == 0 && Double.compare(kijT1, 0.0) == 0 && !directional) {
      return false;
    }

    JsonObject entry = new JsonObject();
    entry.addProperty("comp1", firstName);
    entry.addProperty("comp2", secondName);
    entry.addProperty("kij", kij);
    if (Double.compare(kijT1, 0.0) != 0) {
      entry.addProperty("kijT1", kijT1);
    }
    if (directional && Double.compare(secondRichKij, firstRichKij) != 0) {
      entry.addProperty("kji", secondRichKij);
    }
    if (directional && Double.compare(secondRichKijT1, firstRichKijT1) != 0) {
      entry.addProperty("kjiT1", secondRichKijT1);
    }
    entries.add(entry);
    return true;
  }

  /**
   * Returns whether the selected mixing rule evaluates the shared temperature coefficient.
   *
   * <p>
   * Some mixing-rule implementations retain database coefficients that are inactive for the currently selected rule.
   * Exporting those dormant values would change the JSON contract and make an otherwise portable classic fluid fail
   * closed on import.
   * </p>
   *
   * @param ruleType selected EoS mixing rule
   * @return true when {@code kijT1} contributes to the active mixing rule
   */
  private boolean supportsTemperatureDependentBips(EosMixingRuleType ruleType) {
    return ruleType == EosMixingRuleType.CLASSIC_T || ruleType == EosMixingRuleType.CLASSIC_T_CPA
        || ruleType == EosMixingRuleType.CLASSIC_TX_CPA || ruleType == EosMixingRuleType.CLASSIC_T2;
  }

  /**
   * Rejects a non-finite binary interaction parameter before Gson can create a misleading portable artifact.
   *
   * @param value parameter value
   * @param field JSON field name
   * @param firstName first component name
   * @param secondName second component name
   * @return the finite value
   * @throws IllegalStateException when the parameter is not finite
   */
  private double finiteBinaryInteractionParameter(double value, String field, String firstName, String secondName) {
    if (!Double.isFinite(value)) {
      throw new IllegalStateException("Cannot export nonfinite " + field + " for " + firstName + "/" + secondName);
    }
    return value;
  }

  /**
   * Maps internal NeqSim model names to the short identifiers used by JsonProcessBuilder.
   *
   * @param modelName the internal model name (e.g. "SRK-EOS")
   * @return short identifier (e.g. "SRK")
   */
  private String mapModelName(String modelName) {
    if (modelName == null) {
      return "SRK";
    }
    if (modelName.contains("SRK") && modelName.contains("CPA")) {
      return "CPA";
    }
    if (modelName.contains("SRK") || modelName.contains("ScRK")) {
      return "SRK";
    }
    if (modelName.contains("PR") && modelName.contains("UMR")) {
      return "UMRPRU";
    }
    if (modelName.contains("PR")) {
      return "PR";
    }
    if (modelName.contains("GERG2008") || modelName.contains("GERG-2008")) {
      return "GERG2008";
    }
    if (modelName.contains("PC-SAFT") || modelName.contains("PCSAFT")) {
      return "PCSAFT";
    }
    return "SRK";
  }

  /**
   * Exports a single equipment unit to a JSON object.
   *
   * @param unit the equipment to export
   * @return JsonObject describing the unit, or null if the unit should be skipped
   */
  private JsonObject exportUnit(ProcessEquipmentInterface unit) {
    if (unit instanceof Calculator && ((Calculator) unit).hasCustomCalculationMethod()) {
      exportWarnings.add("Calculator '" + unit.getName()
          + "' runs a custom calculation method that cannot be exported; the exported process keeps the values it"
          + " had calculated");
      return null;
    }
    JsonObject json = new JsonObject();
    String typeName = getTypeName(unit);
    json.addProperty("type", typeName);
    json.addProperty("name", unit.getName());
    if (unit.getTagName() != null && !unit.getTagName().trim().isEmpty()) {
      json.addProperty("tagName", unit.getTagName());
    }

    if (unit instanceof StreamInterface) {
      StreamInterface stream = (StreamInterface) unit;
      String outletRef = outletAliasReference(stream, unit.getName());
      String fluidRef = streamUnitFluidRefMap.get(stream);
      if (outletRef != null) {
        // The stream is the outlet of another unit that was also added to the process under its own name.
        json.addProperty("outletOf", outletRef);
      } else {
        if (fluidRef != null) {
          json.addProperty("fluidRef", fluidRef);
        }
        exportStreamProperties(json, stream);
      }
    } else if (unit instanceof Mixer) {
      exportMixerInlets(json, (Mixer) unit);
    } else if (unit instanceof Manifold) {
      exportManifoldInlets(json, (Manifold) unit);
    } else if (unit instanceof HeatExchanger || unit instanceof MultiStreamHeatExchangerInterface) {
      exportHeatExchangerInlets(json, unit);
    } else {
      // Resolve the inlet references. Units that accept several inlets, such as columns, separators, absorbers and
      // recycles, are exported with all of them.
      List<StreamInterface> inlets = getInletStreams(unit);
      boolean multiInlet = JsonStreamConnections.takesSeveralFeeds(unit) || unit instanceof Ejector;
      JsonArray inletRefs = new JsonArray();
      for (StreamInterface inlet : inlets) {
        String ref = streamRefMap.get(inlet);
        if (ref == null) {
          exportWarnings.add("Inlet stream '" + inlet.getName() + "' of unit '" + unit.getName()
              + "' has no reference in the exported process; the connection is not exported");
          continue;
        }
        if (!inletRefs.contains(new com.google.gson.JsonPrimitive(ref))) {
          inletRefs.add(ref);
        }
        if (!multiInlet) {
          break;
        }
      }
      if (inletRefs.size() == 1) {
        json.addProperty("inlet", inletRefs.get(0).getAsString());
      } else if (inletRefs.size() > 1) {
        json.add("inlets", inletRefs);
      }
      if (unit instanceof Recycle) {
        // The tear stream the recycle writes into; it is a separate stream unit that other units read from.
        StreamInterface tearStream = ((Recycle) unit).getOutletStream();
        if (tearStream != null && streamUnitFluidRefMap.containsKey(tearStream)) {
          json.addProperty("outlet", tearStream.getName());
        }
      }
    }

    // Export equipment-specific properties
    JsonObject props = exportProperties(unit);
    if (props != null && props.size() > 0) {
      json.add("properties", props);
    }

    return json;
  }

  /**
   * Gets the type name string for an equipment unit matching the JsonProcessBuilder type names.
   *
   * @param unit the equipment
   * @return the type name string
   */
  private String getTypeName(ProcessEquipmentInterface unit) {
    if (unit instanceof StreamInterface) {
      return "Stream";
    }
    if (unit instanceof ThreePhaseSeparator) {
      return "ThreePhaseSeparator";
    }
    // Separator subclasses must be checked before the Separator branch so they round-trip
    // as their concrete type instead of being collapsed to a plain Separator.
    if (unit instanceof SimpleTEGAbsorber) {
      return "SimpleTEGAbsorber";
    }
    if (unit instanceof SimpleAmineAbsorber) {
      return "SimpleAmineAbsorber";
    }
    if (unit instanceof WaterStripperColumn) {
      return "WaterStripperColumn";
    }
    if (unit instanceof SimpleAbsorber) {
      return "SimpleAbsorber";
    }
    if (unit instanceof Filter) {
      return "Filter";
    }
    if (unit instanceof Separator) {
      return "Separator";
    }
    if (unit instanceof Expander) {
      return "Expander";
    }
    if (unit instanceof Compressor) {
      return "Compressor";
    }
    if (unit instanceof ThrottlingValve) {
      return neqsim.process.equipment.EquipmentFactory.supportsEquipmentType(unit.getClass().getSimpleName())
          ? unit.getClass().getSimpleName()
          : "ThrottlingValve";
    }
    if (unit instanceof Cooler) {
      return "Cooler";
    }
    if (unit instanceof MultiStreamHeatExchangerInterface) {
      return unit.getClass().getSimpleName();
    }
    if (unit instanceof HeatExchanger) {
      return "HeatExchanger";
    }
    if (unit instanceof Heater) {
      return "Heater";
    }
    if (unit instanceof Mixer) {
      return "Mixer";
    }
    if (unit instanceof Manifold) {
      return "Manifold";
    }
    if (unit instanceof ComponentSplitter) {
      return "ComponentSplitter";
    }
    if (unit instanceof Splitter) {
      return "Splitter";
    }
    if (unit instanceof Pump) {
      return "Pump";
    }
    if (unit instanceof Recycle) {
      return "Recycle";
    }
    if (unit instanceof Adjuster) {
      return "Adjuster";
    }
    if (unit instanceof AdiabaticPipe) {
      return "AdiabaticPipe";
    }
    // Fallback to class simple name
    return unit.getClass().getSimpleName();
  }

  /**
   * Exports Stream-specific properties: flowRate, temperature, pressure.
   *
   * @param json the unit JSON object to populate
   * @param stream the stream to export
   */
  private void exportStreamProperties(JsonObject json, StreamInterface stream) {
    exportStreamProperties(json, stream, false);
  }

  /**
   * Exports Stream-specific properties: flowRate, temperature, pressure.
   *
   * @param json the unit JSON object to populate
   * @param stream the stream to export
   * @param includeZeroValues true to include zero-valued state fields for boundary streams
   */
  private void exportStreamProperties(JsonObject json, StreamInterface stream, boolean includeZeroValues) {
    JsonObject props = new JsonObject();

    double flowRate = stream.getFlowRate("kg/hr");
    if (flowRate > 0 || includeZeroValues) {
      JsonArray flowArr = new JsonArray();
      flowArr.add(flowRate);
      flowArr.add("kg/hr");
      props.add("flowRate", flowArr);
    }

    double temperature = stream.getTemperature("C");
    if (temperature != 0 || includeZeroValues) {
      JsonArray tempArr = new JsonArray();
      tempArr.add(temperature);
      tempArr.add("C");
      props.add("temperature", tempArr);
    }

    double pressure = stream.getPressure("bara");
    if (pressure > 0 || includeZeroValues) {
      JsonArray pressArr = new JsonArray();
      pressArr.add(pressure);
      pressArr.add("bara");
      props.add("pressure", pressArr);
    }

    if (props.size() > 0) {
      json.add("properties", props);
    }
  }

  /**
   * Exports Mixer inlets as an "inlets" array.
   *
   * @param json the unit JSON object
   * @param mixer the mixer
   */
  private void exportMixerInlets(JsonObject json, Mixer mixer) {
    List<StreamInterface> inlets = mixer.getInletStreams();
    if (inlets != null && !inlets.isEmpty()) {
      JsonArray inletsArr = new JsonArray();
      for (StreamInterface inlet : inlets) {
        String ref = streamRefMap.get(inlet);
        if (ref != null) {
          inletsArr.add(ref);
        }
      }
      if (inletsArr.size() > 0) {
        json.add("inlets", inletsArr);
      }
    }
  }

  /**
   * Exports Manifold inlets as an "inlets" array.
   *
   * @param json the unit JSON object
   * @param manifold the manifold
   */
  private void exportManifoldInlets(JsonObject json, Manifold manifold) {
    List<StreamInterface> inlets = manifold.getInletStreams();
    if (inlets != null && !inlets.isEmpty()) {
      JsonArray inletsArr = new JsonArray();
      for (StreamInterface inlet : inlets) {
        String ref = streamRefMap.get(inlet);
        if (ref != null) {
          inletsArr.add(ref);
        }
      }
      if (inletsArr.size() > 0) {
        json.add("inlets", inletsArr);
      }
    }
  }

  /**
   * Exports the settings of a membrane.
   *
   * @param membrane membrane
   * @param props JSON object to add the settings to
   */
  private static void exportMembraneProperties(MembraneSeparator membrane, JsonObject props) {
    props.addProperty("membraneArea", membrane.getMembraneArea());
    props.addProperty("pressureDrop", membrane.getPressureDrop());
    props.addProperty("defaultPermeateFraction", membrane.getDefaultPermeateFraction());
    if (!Double.isNaN(membrane.getPermeatePressure())) {
      JsonArray pressure = new JsonArray();
      pressure.add(membrane.getPermeatePressure());
      pressure.add("bara");
      props.add("permeatePressure", pressure);
    }
    JsonObject fractions = new JsonObject();
    membrane.getPermeateFractions().forEach(fractions::addProperty);
    props.add("permeateFractions", fractions);
    JsonObject permeabilities = new JsonObject();
    membrane.getPermeabilities().forEach(permeabilities::addProperty);
    props.add("permeabilities", permeabilities);
  }

  /**
   * Exports HeatExchanger inlets as an "inlets" array (shell-side + tube-side).
   *
   * @param json the unit JSON object
   * @param hx the heat exchanger
   */
  private void exportHeatExchangerInlets(JsonObject json, ProcessEquipmentInterface hx) {
    List<StreamInterface> inlets = hx.getInletStreams();
    if (inlets != null && !inlets.isEmpty()) {
      JsonArray inletsArr = new JsonArray();
      for (StreamInterface inlet : inlets) {
        String ref = streamRefMap.get(inlet);
        if (ref != null) {
          inletsArr.add(ref);
        }
      }
      if (inletsArr.size() > 0) {
        json.add("inlets", inletsArr);
      }
    }
  }

  /**
   * Exports equipment-specific design properties (outlet pressure, efficiency, split factors etc.).
   *
   * @param unit the equipment
   * @return JsonObject with properties, or null if no properties to export
   */
  private JsonObject exportProperties(ProcessEquipmentInterface unit) {
    JsonObject props = new JsonObject();

    if (unit instanceof RefrigerationSystem) {
      return new com.google.gson.Gson().toJsonTree(((RefrigerationSystem) unit).toInputMap()).getAsJsonObject();
    }
    if (unit instanceof Compressor) {
      Compressor comp = (Compressor) unit;
      double outP = comp.getOutletPressure();
      if (outP > 0) {
        String outPUnit = comp.getOutletPressureUnit();
        if (outPUnit == null || "bara".equals(outPUnit)) {
          props.addProperty("outletPressure", outP);
        } else {
          JsonArray outPArr = new JsonArray();
          outPArr.add(outP);
          outPArr.add(outPUnit);
          props.add("outletPressure", outPArr);
        }
      }
      props.addProperty("speed", comp.getSpeed());
      props.addProperty("minimumSpeed", comp.getMinimumSpeed());
      props.addProperty("maximumSpeed", comp.getMaximumSpeed());
      props.addProperty("solveSpeed", comp.isSolveSpeed());
      if (comp.getCompressorType() != null) {
        props.addProperty("compressorType", comp.getCompressorType());
      }
      props.addProperty("autoSpeedMode", comp.isAutoSpeedMode());
      double targetSpeed = comp.getTargetSpeed();
      if (targetSpeed > 0.0) {
        props.addProperty("targetSpeed", targetSpeed);
      }
      // A solved compressor can report a derived efficiency for the other calculation mode.
      // Export the specified basis explicitly: a lone polytropicEfficiency selects polytropic work on import.
      boolean polytropic = comp.usePolytropicCalc();
      double efficiency = polytropic ? comp.getPolytropicEfficiency() : comp.getIsentropicEfficiency();
      if (efficiency > 0.0 && efficiency <= 1.0) {
        props.addProperty(polytropic ? "polytropicEfficiency" : "isentropicEfficiency", efficiency);
      }
      props.addProperty("usePolytropicCalc", polytropic);
      JsonObject compressorChart = exportCompressorChart(comp);
      if (compressorChart != null && compressorChart.size() > 0) {
        props.add("compressorChart", compressorChart);
      }
      JsonObject driver = exportCompressorDriver(comp.getDriver());
      if (driver != null && driver.size() > 0) {
        props.add("driver", driver);
      }
      if (comp.getTransientCalculationMode() != Compressor.TransientCalculationMode.MAP_FLOW_SOLVER) {
        props.addProperty("transientCalculationMode", comp.getTransientCalculationMode().name());
      }
      if (comp.isSurgeControlMarginSet()) {
        props.addProperty("surgeControlMargin", comp.getSurgeControlMargin());
      }
      JsonObject antiSurge = exportAntiSurge(comp.getAntiSurge());
      if (antiSurge != null && antiSurge.size() > 0) {
        props.add("antiSurge", antiSurge);
      }
    } else if (unit instanceof ThrottlingValve) {
      ThrottlingValve valve = (ThrottlingValve) unit;
      exportProtectionSettings(valve, props);
      double outP = valve.getOutletPressure();
      if (outP > 0) {
        props.addProperty("outletPressure", outP);
      }
      if (valve.isValveKvSet() || valve.isAutoSized()) {
        props.addProperty("cv", valve.getCv());
      }
      props.addProperty("percentValveOpening", valve.getPercentValveOpening());
      ControlValveSizingInterface sizing = valve.getMechanicalDesign().getValveSizingMethod();
      if (sizing != null && sizing.getClass() == ControlValveSizing_IEC_60534.class) {
        JsonObject mechanicalDesign = new JsonObject();
        mechanicalDesign.addProperty("valveSizingStandard", "IEC 60534");
        if (!((ControlValveSizing_IEC_60534) sizing).usesLegacyDefaultXt()) {
          mechanicalDesign.addProperty("xT", sizing.getxT());
        }
        props.add("mechanicalDesign", mechanicalDesign);
      }
    } else if (unit instanceof DistillationColumn) {
      exportDistillationColumnProperties((DistillationColumn) unit, props);
    } else if (unit instanceof SimpleAmineAbsorber || unit instanceof SimpleAmineRegenerator) {
      exportAmineProperties(unit, props);
    } else if (unit instanceof Separator) {
      Separator separator = (Separator) unit;
      if (separator.getInternalDiameter() > 0.0) {
        props.addProperty("internalDiameter", separator.getInternalDiameter());
      }
      if (separator.getSeparatorLength() > 0.0) {
        props.addProperty("separatorLength", separator.getSeparatorLength());
      }
    } else if (unit instanceof MembraneSeparator) {
      exportMembraneProperties((MembraneSeparator) unit, props);
    } else if (unit instanceof Ejector) {
      Ejector ejector = (Ejector) unit;
      props.addProperty("dischargePressure", ejector.getDischargePressure());
      props.addProperty("efficiencyIsentropic", ejector.getEfficiencyIsentropic());
      props.addProperty("suctionNozzleEfficiency", ejector.getSuctionNozzleEfficiency());
      props.addProperty("mixingEfficiency", ejector.getMixingEfficiency());
      props.addProperty("diffuserEfficiency", ejector.getDiffuserEfficiency());
      if (ejector.isFixedGeometryMode()) {
        exportWarnings.add("The fixed geometry of ejector '" + ejector.getName() + "' is not exported");
      }
    } else if (unit instanceof MultiStreamHeatExchanger2) {
      MultiStreamHeatExchanger2 hx = (MultiStreamHeatExchanger2) unit;
      props.addProperty("temperatureApproach", hx.getSpecifiedTemperatureApproach());
      if (hx.getSpecifiedUA() != null) {
        props.addProperty("UAvalue", hx.getSpecifiedUA());
      }
      JsonArray specs = new JsonArray();
      for (int i = 0; i < hx.getInletStreams().size(); i++) {
        JsonObject spec = new JsonObject();
        spec.addProperty("role", hx.getStreamType(i));
        Double target = hx.getSpecifiedOutletTemperatureC(i);
        if (target != null) {
          spec.addProperty("outletTemperatureC", target);
        }
        specs.add(spec);
      }
      props.add("streamSpecs", specs);
    } else if (unit instanceof MultiStreamHeatExchanger) {
      MultiStreamHeatExchanger hx = (MultiStreamHeatExchanger) unit;
      props.addProperty("temperatureApproach", hx.getTemperatureApproach());
      if (hx.hasSpecifiedUA()) {
        props.addProperty("UAvalue", hx.getUAvalue());
      }
    } else if (unit instanceof HeatExchanger) {
      HeatExchanger hx = (HeatExchanger) unit;
      // No finite UA exists when a specified outlet makes the streams touch or cross.
      if (Double.isFinite(hx.getUAvalue())) {
        props.addProperty("UAvalue", hx.getUAvalue());
      }
      JsonArray guessOutTemperature = new JsonArray();
      guessOutTemperature.add(hx.getGuessOutTemperature());
      guessOutTemperature.add(hx.guessOutTemperatureUnit);
      props.add("guessOutTemperature", guessOutTemperature);
    } else if (unit instanceof Heater || unit instanceof Cooler) {
      Heater heater = (Heater) unit;
      double pressureDrop = heater.getPressureDrop();
      if (pressureDrop != 0) {
        props.addProperty("pressureDrop", pressureDrop);
      }
      if (heater.hasOutletPressureSpecification()) {
        JsonArray outPArr = new JsonArray();
        outPArr.add(heater.getSpecifiedOutletPressure());
        outPArr.add(heater.getSpecifiedOutletPressureUnit());
        props.add("outletPressure", outPArr);
      }
      // Export outlet temperature from the outlet stream
      List<StreamInterface> heaterOuts = heater.getOutletStreams();
      if (heaterOuts != null && !heaterOuts.isEmpty() && heaterOuts.get(0) != null) {
        double outT = heaterOuts.get(0).getTemperature("C");
        JsonArray outTArr = new JsonArray();
        outTArr.add(outT);
        outTArr.add("C");
        props.add("outletTemperature", outTArr);
      }
    } else if (unit instanceof Pump) {
      Pump pump = (Pump) unit;
      double outP = pump.getOutletPressure();
      if (outP > 0) {
        props.addProperty("outletPressure", outP);
      }
      double isentropicEfficiency = pump.getIsentropicEfficiency();
      if (isentropicEfficiency > 0.0 && isentropicEfficiency <= 1.0) {
        props.addProperty("isentropicEfficiency", isentropicEfficiency);
      }
    } else if (unit instanceof Splitter) {
      Splitter splitter = (Splitter) unit;
      double[] flowRates = splitter.getFlowRates();
      if (flowRates != null && flowRates.length > 0) {
        JsonArray flowRatesArr = new JsonArray();
        for (double flowRate : flowRates) {
          flowRatesArr.add(flowRate);
        }
        props.add("flowRates", flowRatesArr);
        props.addProperty("flowUnit", splitter.getFlowUnit());
      }
      double[] factors = splitter.getSplitFactors();
      if (factors != null && factors.length > 0) {
        JsonArray factorsArr = new JsonArray();
        for (double f : factors) {
          factorsArr.add(f);
        }
        props.add("splitFactors", factorsArr);
      }
    } else if (unit instanceof ComponentSplitter) {
      ComponentSplitter compSplitter = (ComponentSplitter) unit;
      double[] factors = compSplitter.getSplitFactors();
      if (factors != null && factors.length > 0) {
        JsonArray factorsArr = new JsonArray();
        for (double f : factors) {
          factorsArr.add(f);
        }
        props.add("splitFactors", factorsArr);
        props.addProperty("splitBasis", compSplitter.getSplitBasis());
        StreamInterface splitterInlet = compSplitter.getInletStream();
        if (splitterInlet != null && splitterInlet.getFluid() != null
            && splitterInlet.getFluid().getNumberOfComponents() == factors.length) {
          // Component order is not preserved when a fluid is rebuilt from JSON, so also key the factors by name.
          JsonObject byName = new JsonObject();
          for (int k = 0; k < factors.length; k++) {
            byName.addProperty(splitterInlet.getFluid().getComponent(k).getComponentName(), factors[k]);
          }
          props.add("componentSplitFactors", byName);
        }
      }
    } else if (unit instanceof Manifold) {
      Manifold manifold = (Manifold) unit;
      double[] factors = manifold.getSplitFactors();
      if (factors != null && factors.length > 0) {
        JsonArray factorsArr = new JsonArray();
        for (double f : factors) {
          factorsArr.add(f);
        }
        props.add("splitFactors", factorsArr);
      }
    } else if (unit instanceof Recycle) {
      Recycle recycle = (Recycle) unit;
      props.addProperty("flowTolerance", recycle.getFlowTolerance());
      props.addProperty("compositionTolerance", recycle.getCompositionTolerance());
      props.addProperty("temperatureTolerance", recycle.getTemperatureTolerance());
      props.addProperty("pressureTolerance", recycle.getPressureTolerance());
      props.addProperty("priority", recycle.getPriority());
      props.addProperty("maxIterations", recycle.getMaxIterations());
      AccelerationMethod accelerationMethod = recycle.getAccelerationMethod();
      if (accelerationMethod != null) {
        props.addProperty("accelerationMethod", accelerationMethod.name());
      }
      if (recycle.isFlowAcceleration()) {
        props.addProperty("flowAcceleration", true);
      }
      props.addProperty("wegsteinQMin", recycle.getWegsteinQMin());
      props.addProperty("wegsteinQMax", recycle.getWegsteinQMax());
      props.addProperty("wegsteinDelayIterations", recycle.getWegsteinDelayIterations());
      if (recycle.getDownstreamProperty() != null && !recycle.getDownstreamProperty().isEmpty()) {
        JsonArray downstreamProperties = new JsonArray();
        for (String property : recycle.getDownstreamProperty()) {
          downstreamProperties.add(property);
        }
        props.add("downstreamProperty", downstreamProperties);
      }
    } else if (unit instanceof TwoFluidPipe) {
      TwoFluidPipe pipe = (TwoFluidPipe) unit;
      if (pipe.getLength() > 0.0) {
        props.addProperty("length", pipe.getLength());
      }
      if (pipe.getDiameter() > 0.0) {
        props.addProperty("diameter", pipe.getDiameter());
      }
      if (pipe.getRoughness() > 0.0) {
        props.addProperty("roughness", pipe.getRoughness());
      }
      if (pipe.getNumberOfSections() > 0) {
        props.addProperty("numberOfSections", pipe.getNumberOfSections());
      }
      if (pipe.getSectionLengths() != null) {
        props.add("sectionLengths", toJsonArray(pipe.getSectionLengths()));
      }
      if (pipe.getElevationProfile() != null) {
        props.add("elevationProfile", toJsonArray(pipe.getElevationProfile()));
      }
      if (pipe.getHeatTransferCoefficient() > 0.0) {
        props.addProperty("heatTransferCoefficient", pipe.getHeatTransferCoefficient());
        JsonArray surfaceTemperature = new JsonArray();
        surfaceTemperature.add(pipe.getSurfaceTemperature());
        surfaceTemperature.add("K");
        props.add("surfaceTemperature", surfaceTemperature);
      }
      if (pipe.getHeatTransferProfile() != null) {
        props.add("heatTransferProfile", toJsonArray(pipe.getHeatTransferProfile()));
      }
      if (pipe.getSurfaceTemperatureProfile() != null) {
        props.add("surfaceTemperatureProfile", toJsonArray(pipe.getSurfaceTemperatureProfile()));
      }
      // Without its thresholds a restored pipe would report the hydrate and wax risk as not assessed.
      if (pipe.hasHydrateFormationTemperature()) {
        props.add("hydrateFormationTemperature", temperatureInKelvin(pipe.getHydrateFormationTemperature()));
      }
      if (pipe.hasWaxAppearanceTemperature()) {
        props.add("waxAppearanceTemperature", temperatureInKelvin(pipe.getWaxAppearanceTemperature()));
      }
    } else if (unit instanceof PipeLineInterface) {
      PipeLineInterface pipe = (PipeLineInterface) unit;
      double length = pipe.getLength();
      if (length > 0) {
        props.addProperty("length", length);
      }
      double diameter = pipe.getDiameter();
      if (diameter > 0) {
        props.addProperty("diameter", diameter);
      }
      props.addProperty("elevation", pipe.getElevation());
      double pipeWallRoughness = pipe.getPipeWallRoughness();
      if (pipeWallRoughness > 0) {
        props.addProperty("pipeWallRoughness", pipeWallRoughness);
      }
      int numberOfIncrements = pipe.getNumberOfIncrements();
      if (numberOfIncrements > 0) {
        props.addProperty("numberOfIncrements", numberOfIncrements);
      }
      if (unit instanceof PipeBeggsAndBrills) {
        exportBeggsAndBrillsHeatTransfer((PipeBeggsAndBrills) unit, props);
      }
    } else if (unit instanceof Calculator) {
      JsonObject calculator = exportCalculatorProperties((Calculator) unit);
      for (Map.Entry<String, com.google.gson.JsonElement> entry : calculator.entrySet()) {
        props.add(entry.getKey(), entry.getValue());
      }
    }

    return props.size() > 0 ? props : null;
  }

  /**
   * Exports the settings that decide the result of the amine units. A rebuilt unit would otherwise use the defaults.
   *
   * @param unit amine absorber or regenerator
   * @param props exported properties
   */
  private void exportAmineProperties(ProcessEquipmentInterface unit, JsonObject props) {
    if (unit instanceof SimpleAmineAbsorber) {
      SimpleAmineAbsorber absorber = (SimpleAmineAbsorber) unit;
      props.addProperty("amineType", absorber.getAmineType());
      if (absorber.isUsePitzerEquilibrium()) {
        // Loading, concentration and removal are results in this mode, and may be undefined before the first run.
        props.addProperty("usePitzerEquilibrium", true);
        return;
      }
      props.addProperty("amineConcentrationWtPct", absorber.getAmineConcentrationWtPct());
      props.addProperty("CO2RemovalEfficiency", absorber.getCO2RemovalEfficiency());
      props.addProperty("H2SRemovalEfficiency", absorber.getH2SRemovalEfficiency());
      return;
    }
    SimpleAmineRegenerator regenerator = (SimpleAmineRegenerator) unit;
    props.addProperty("amineType", regenerator.getAmineType());
    if (regenerator.getPitzerPressureBar() > 0.0) {
      JsonObject boundary = new JsonObject();
      boundary.addProperty("pressureBar", regenerator.getPitzerPressureBar());
      boundary.addProperty("co2FugacityBar", regenerator.getPitzerFugacityBar());
      props.add("pitzerEquilibrium", boundary);
    } else {
      props.addProperty("amineConcentrationWtPct", regenerator.getAmineConcentrationWtPct());
      props.addProperty("leanLoadingTarget", regenerator.getLeanLoadingTarget());
      props.addProperty("regenerationEfficiency", regenerator.getRegenerationEfficiency());
    }
    props.addProperty("overheadWaterMolRatio", regenerator.getOverheadWaterMolRatio());
    props.addProperty("reboilerTemperatureC", regenerator.getReboilerTemperatureC());
    props.addProperty("condenserTemperatureC", regenerator.getCondenserTemperatureC());
    props.addProperty("strippingSteamMolRatio", regenerator.getStrippingSteamMolRatio());
  }

  /**
   * Retains the native final-element configuration when a JSON process is replayed.
   *
   * @param valve process valve
   * @param props exported valve properties
   */
  private void exportProtectionSettings(ThrottlingValve valve, JsonObject props) {
    if (valve instanceof ESDValve) {
      ESDValve device = (ESDValve) valve;
      props.addProperty("strokeTime", device.getStrokeTime());
      props.addProperty("failSafePosition", device.getFailSafePosition());
      props.addProperty("actuatorAvailable", device.isActuatorAvailable());
    } else if (valve instanceof BlowdownValve) {
      BlowdownValve device = (BlowdownValve) valve;
      props.addProperty("openingTime", device.getOpeningTime());
    } else if (valve instanceof HIPPSValve) {
      HIPPSValve device = (HIPPSValve) valve;
      props.addProperty("closureTime", device.getClosureTime());
      props.addProperty("votingLogic", device.getVotingLogic().name());
      props.addProperty("actuatorAvailable", device.isActuatorAvailable());
      props.addProperty("proofTestInterval", device.getProofTestInterval());
      props.addProperty("tripEnabled", device.isTripEnabled());
    } else if (valve instanceof PSDValve) {
      PSDValve device = (PSDValve) valve;
      props.addProperty("closureTime", device.getClosureTime());
      props.addProperty("tripEnabled", device.isTripEnabled());
    } else if (valve instanceof RuptureDisk) {
      RuptureDisk device = (RuptureDisk) valve;
      props.addProperty("burstPressure", device.getBurstPressure());
      props.addProperty("fullOpenPressure", device.getFullOpenPressure());
    } else if (valve instanceof SafetyValve) {
      SafetyValve device = (SafetyValve) valve;
      props.addProperty("pressureSpec", device.getPressureSpec());
      props.addProperty("fullOpenPressure", device.getFullOpenPressure());
      props.addProperty("blowdownPressure", device.getBlowdownPressure());
      props.addProperty("closedBelowSetPressure", device.isClosedBelowSetPressure());
      if (device.getReliefSizingBasis() != null && !device.getReliefSizingBasis().getCases().isEmpty()) {
        props.add(JsonSafetyValve.RELIEF_SIZING, JsonSafetyValve.write(device.getReliefSizingBasis()));
      }
    } else if (valve instanceof SafetyReliefValve) {
      SafetyReliefValve device = (SafetyReliefValve) valve;
      props.addProperty("setPressureBar", device.getSetPressureBar());
      props.addProperty("ratedCv", device.getRatedCv());
      props.addProperty("valveType", device.getValveType().name());
      props.addProperty("openingLaw", device.getOpeningLaw().name());
      props.addProperty("overpressureFrac", device.getOverpressureFrac());
      props.addProperty("blowdownFrac", device.getBlowdownFrac());
      props.addProperty("kd", device.getKd());
      props.addProperty("kbMax", device.getKbMax());
      props.addProperty("backpressureSensitivity", device.getBackpressureSensitivity());
      props.addProperty("minStableOpenFrac", device.getMinStableOpenFrac());
      props.addProperty("tauOpenSec", device.getTauOpenSec());
      props.addProperty("tauCloseSec", device.getTauCloseSec());
      props.addProperty("minOpenTimeSec", device.getMinOpenTimeSec());
      props.addProperty("minCloseTimeSec", device.getMinCloseTimeSec());
      props.addProperty("seatToleranceFraction", device.getSeatToleranceFraction());
      props.addProperty("maxLiftRatePerSec", device.getMaxLiftRatePerSec());
      props.addProperty("liftMotionAvailable", device.isLiftMotionAvailable());
    }
  }

  /**
   * Exports compressor chart settings and curve arrays.
   *
   * @param compressor the compressor containing the chart
   * @return chart settings, speed curves, and boundary curves
   */
  private JsonObject exportCompressorChart(Compressor compressor) {
    JsonObject chartJson = new JsonObject();
    CompressorChartInterface chart = compressor.getCompressorChart();
    if (chart == null) {
      return chartJson;
    }
    chartJson.addProperty("chartType", compressor.getCompressorChartType());
    chartJson.addProperty("class", chart.getClass().getSimpleName());
    chartJson.addProperty("useCompressorChart", chart.isUseCompressorChart());
    chartJson.addProperty("headUnit", chart.getHeadUnit());
    chartJson.addProperty("useRealKappa", chart.useRealKappa());
    double[] chartConditions = chart.getChartConditions();
    if (chartConditions != null) {
      chartJson.add("chartConditions", toJsonArray(chartConditions));
    }
    double[] speeds = chart.getSpeeds();
    double[][] flows = chart.getFlows();
    double[][] heads = chart.getHeads();
    double[][] efficiencies = chart.getPolytropicEfficiencies();
    if (speeds != null && flows != null && heads != null && efficiencies != null) {
      chartJson.add("speeds", toJsonArray(speeds));
      chartJson.add("flows", toJsonMatrix(flows));
      chartJson.add("heads", toJsonMatrix(heads));
      chartJson.add("polytropicEfficiencies", toJsonMatrix(efficiencies));
    }
    JsonObject surgeCurve = exportBoundaryCurve(chart.getSurgeCurve());
    if (surgeCurve != null && surgeCurve.size() > 0) {
      chartJson.add("surgeCurve", surgeCurve);
    }
    JsonObject stoneWallCurve = exportBoundaryCurve((BoundaryCurve) chart.getStoneWallCurve());
    if (stoneWallCurve != null && stoneWallCurve.size() > 0) {
      chartJson.add("stoneWallCurve", stoneWallCurve);
    }
    return chartJson;
  }

  /**
   * Exports compressor driver settings and max-power curves.
   *
   * @param driver the compressor driver to export
   * @return JSON object with driver settings, or an empty object when no driver is configured
   */
  private JsonObject exportCompressorDriver(CompressorDriver driver) {
    JsonObject driverJson = new JsonObject();
    if (driver == null) {
      return driverJson;
    }
    driverJson.addProperty("type", driver.getDriverType().name());
    driverJson.addProperty("ratedPower", driver.getRatedPower());
    driverJson.addProperty("maxPower", driver.getMaxPower());
    driverJson.addProperty("minPower", driver.getMinPower());
    driverJson.addProperty("driverEfficiency", driver.getDriverEfficiency());
    driverJson.addProperty("responseTime", driver.getResponseTime());
    driverJson.addProperty("inertia", driver.getInertia());
    driverJson.addProperty("maxAcceleration", driver.getMaxAcceleration());
    driverJson.addProperty("maxDeceleration", driver.getMaxDeceleration());
    driverJson.addProperty("ambientTemperature", driver.getAmbientTemperature());
    driverJson.addProperty("ambientPressure", driver.getAmbientPressure());
    driverJson.addProperty("overloadProtectionEnabled", driver.isOverloadProtectionEnabled());
    driverJson.addProperty("overloadTripDelay", driver.getOverloadTripDelay());
    driverJson.addProperty("minSpeed", driver.getMinSpeed());
    driverJson.addProperty("maxSpeed", driver.getMaxSpeed());
    driverJson.addProperty("ratedSpeed", driver.getRatedSpeed());
    driverJson.addProperty("temperatureDerateFactor", driver.getTemperatureDerateFactor());
    driverJson.add("vfdEfficiencyCoefficients", toJsonArray(driver.getVfdEfficiencyCoefficients()));

    double[] maxPowerCoefficients = driver.getMaxPowerCurveCoefficients();
    if (maxPowerCoefficients != null) {
      driverJson.add("maxPowerCurveCoefficients", toJsonArray(maxPowerCoefficients));
      driverJson.addProperty("maxPowerCurveEnabled", driver.isMaxPowerCurveEnabled());
    }
    if (driver.isMaxPowerCurveTableEnabled()) {
      double[] speeds = driver.getMaxPowerCurveSpeeds();
      double[] powers = driver.getMaxPowerCurvePowers();
      if (speeds != null && powers != null) {
        JsonObject curve = new JsonObject();
        curve.add("speeds", toJsonArray(speeds));
        curve.add("powers", toJsonArray(powers));
        curve.addProperty("powerUnit", "kW");
        driverJson.add("maxPowerSpeedCurve", curve);
      }
    }
    return driverJson;
  }

  /**
   * Exports a compressor boundary curve.
   *
   * @param curve the boundary curve to export
   * @return JSON object with active state, flow values, and head values
   */
  private JsonObject exportBoundaryCurve(BoundaryCurve curve) {
    JsonObject curveJson = new JsonObject();
    if (curve == null) {
      return curveJson;
    }
    curveJson.addProperty("active", curve.isActive());
    double[] flow = curve.getFlow();
    double[] head = curve.getHead();
    if (flow != null && head != null) {
      curveJson.add("flow", toJsonArray(flow));
      curveJson.add("head", toJsonArray(head));
    }
    return curveJson;
  }

  /**
   * Exports anti-surge controller settings.
   *
   * @param antiSurge the anti-surge controller
   * @return JSON object with controller settings
   */
  private JsonObject exportAntiSurge(AntiSurge antiSurge) {
    JsonObject antiSurgeJson = new JsonObject();
    if (antiSurge == null) {
      return antiSurgeJson;
    }
    antiSurgeJson.addProperty("active", antiSurge.isActive());
    antiSurgeJson.addProperty("surge", antiSurge.isSurge());
    antiSurgeJson.addProperty("surgeControlFactor", antiSurge.getSurgeControlFactor());
    antiSurgeJson.addProperty("currentSurgeFraction", antiSurge.getCurrentSurgeFraction());
    antiSurgeJson.addProperty("controlStrategy", antiSurge.getControlStrategy().name());
    antiSurgeJson.addProperty("minimumRecycleFlow", antiSurge.getMinimumRecycleFlow());
    antiSurgeJson.addProperty("maximumRecycleFlow", antiSurge.getMaximumRecycleFlow());
    antiSurgeJson.addProperty("valvePosition", antiSurge.getValvePosition());
    antiSurgeJson.addProperty("valveResponseTime", antiSurge.getValveResponseTime());
    antiSurgeJson.addProperty("valveRateLimit", antiSurge.getValveRateLimit());
    antiSurgeJson.addProperty("targetValvePosition", antiSurge.getTargetValvePosition());
    antiSurgeJson.addProperty("surgeControlLineOffset", antiSurge.getSurgeControlLineOffset());
    antiSurgeJson.addProperty("useHotGasBypass", antiSurge.isUseHotGasBypass());
    antiSurgeJson.addProperty("hotGasBypassFlow", antiSurge.getHotGasBypassFlow());
    antiSurgeJson.addProperty("surgeWarningMargin", antiSurge.getSurgeWarningMargin());
    antiSurgeJson.addProperty("predictiveHorizon", antiSurge.getPredictiveHorizon());
    return antiSurgeJson;
  }

  /**
   * Exports the tray layout, solver, feed trays, pressures and condenser/reboiler specifications of a distillation
   * column.
   *
   * @param column the column to export
   * @param props the property object to add to
   */
  private void exportDistillationColumnProperties(DistillationColumn column, JsonObject props) {
    int localTrays = column.getNumberOfTrays() - (column.hasReboiler() ? 1 : 0) - (column.hasCondenser() ? 1 : 0);
    props.addProperty("numberOfTrays", localTrays);
    props.addProperty("hasReboiler", column.hasReboiler());
    props.addProperty("hasCondenser", column.hasCondenser());
    // The default solver is left out, so definitions that never named a solver stay unchanged.
    if (column.getSolverType() != DistillationColumn.SolverType.DIRECT_SUBSTITUTION) {
      props.addProperty("solverType", column.getSolverType().name());
    }
    if (column.getTopPressure() > 0.0) {
      props.addProperty("topPressure", column.getTopPressure());
    }
    if (column.getBottomPressure() > 0.0) {
      props.addProperty("bottomPressure", column.getBottomPressure());
    }
    JsonArray feedTrays = new JsonArray();
    for (StreamInterface feed : column.getInletStreams()) {
      feedTrays.add(column.getFeedTrayNumber(feed));
    }
    if (feedTrays.size() > 0) {
      props.add("feedTrays", feedTrays);
    }
    if (column.hasCondenser()) {
      neqsim.process.equipment.distillation.Condenser condenser = column.getCondenser();
      if (condenser.isSetOutTemperature()) {
        props.add("condenserTemperature", kelvinArray(condenser.getOutletTemperature()));
      }
      if (condenser.isRefluxSet()) {
        props.addProperty("refluxRatio", condenser.getRefluxRatio());
      }
    }
    if (column.hasReboiler() && column.getReboiler().isSetOutTemperature()) {
      props.add("reboilerTemperature", kelvinArray(column.getReboiler().getOutletTemperature()));
    }
  }

  /**
   * Creates a unit-bearing temperature array in Kelvin.
   *
   * @param kelvin temperature in Kelvin
   * @return JSON array with the value and its unit
   */
  private JsonArray kelvinArray(double kelvin) {
    JsonArray array = new JsonArray();
    array.add(kelvin);
    array.add("K");
    return array;
  }

  /**
   * Exports the heat transfer settings of a Beggs and Brill pipe so that a rebuilt pipe keeps its thermal behaviour.
   *
   * @param pipe the pipe to export
   * @param props the property object to add to
   */
  private void exportBeggsAndBrillsHeatTransfer(PipeBeggsAndBrills pipe, JsonObject props) {
    PipeBeggsAndBrills.HeatTransferMode mode = pipe.getHeatTransferMode();
    if (pipe.isRunConstantSurfaceTemperature()) {
      JsonArray surfaceTemperature = new JsonArray();
      surfaceTemperature.add(pipe.getConstantSurfaceTemperature());
      surfaceTemperature.add("K");
      props.add("constantSurfaceTemperature", surfaceTemperature);
      if (pipe.getHeatTransferCoefficient() > 0.0) {
        props.addProperty("heatTransferCoefficient", pipe.getHeatTransferCoefficient());
      }
    } else if (mode == PipeBeggsAndBrills.HeatTransferMode.ESTIMATED_INNER_H) {
      return;
    }
    double outerCoefficient = pipe.getOuterHeatTransferCoefficient();
    if (!Double.isNaN(outerCoefficient) && outerCoefficient >= 0.0) {
      props.addProperty("outerHeatTransferCoefficient", outerCoefficient);
    }
    props.addProperty("pipeWallThermalConductivity", pipe.getPipeWallThermalConductivity());
    if (pipe.getInsulationThickness() > 0.0) {
      JsonObject insulation = new JsonObject();
      insulation.addProperty("thickness", pipe.getInsulationThickness());
      insulation.addProperty("conductivity", pipe.getInsulationThermalConductivity());
      props.add("insulation", insulation);
    }
    if (pipe.getFormationTemperatureGradient() != 0.0 && !Double.isNaN(pipe.getSurfaceTemperatureAtInlet())) {
      JsonObject formation = new JsonObject();
      formation.addProperty("inletTemperature", pipe.getSurfaceTemperatureAtInlet());
      formation.addProperty("gradient", pipe.getFormationTemperatureGradient());
      props.add("formationTemperature", formation);
    }
    props.addProperty("heatTransferMode", mode.name());
  }

  /**
   * Exports calculator equipment references.
   *
   * @param calculator the calculator to export
   * @return JSON object with input and output equipment names
   */
  private JsonObject exportCalculatorProperties(Calculator calculator) {
    JsonObject calculatorJson = new JsonObject();
    JsonArray inputs = new JsonArray();
    for (ProcessEquipmentInterface input : calculator.getInputVariable()) {
      if (input != null) {
        inputs.add(input.getName());
      }
    }
    if (inputs.size() > 0) {
      calculatorJson.add("calculatorInputs", inputs);
    }
    ProcessEquipmentInterface output = calculator.getOutputVariable();
    if (output != null) {
      calculatorJson.addProperty("calculatorOutput", output.getName());
    }
    if (calculator.getName().toLowerCase().startsWith("anti surge calculator")) {
      calculatorJson.addProperty("calculationType", "antiSurge");
    }
    return calculatorJson;
  }

  /**
   * Writes a temperature as the value and unit that a setter with a unit reads.
   *
   * @param temperature temperature in kelvin
   * @return array with the value and "K"
   */
  private static JsonArray temperatureInKelvin(double temperature) {
    JsonArray valueAndUnit = new JsonArray();
    valueAndUnit.add(temperature);
    valueAndUnit.add("K");
    return valueAndUnit;
  }

  /**
   * Converts a double array to a JSON array.
   *
   * @param values values to convert
   * @return JSON array containing the same values
   */
  private JsonArray toJsonArray(double[] values) {
    JsonArray array = new JsonArray();
    for (double value : values) {
      array.add(value);
    }
    return array;
  }

  /**
   * Converts a double matrix to a JSON array of arrays.
   *
   * @param values matrix values to convert
   * @return JSON matrix containing the same values
   */
  private JsonArray toJsonMatrix(double[][] values) {
    JsonArray matrix = new JsonArray();
    for (double[] row : values) {
      matrix.add(toJsonArray(row));
    }
    return matrix;
  }
}
