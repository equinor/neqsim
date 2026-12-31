package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import neqsim.process.alarm.AlarmConfig;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.CompressorSurgeMarginMeasurement;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.OilLevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.TemperatureTransmitter;
import neqsim.process.measurementdevice.VolumeFlowTransmitter;
import neqsim.process.measurementdevice.WaterLevelTransmitter;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.DynamicProcessHelper;

/**
 * Binds explicitly declared process controllers and pressure protection to native equipment.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DynamicControlPhilosophy {
  /** JSON serializer for control configuration and history. */
  private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();
  /** Process system to which control equipment is bound. */
  private final ProcessSystem process;
  /** Dynamic helper that registers measurement and controller devices. */
  private final DynamicProcessHelper helper;
  /** Stream ports addressable by control definitions. */
  private final Map<String, StreamInterface> ports;
  /** Recorded controlled-equipment histories. */
  private final Map<ProcessEquipmentInterface, JsonArray> histories = new LinkedHashMap<>();
  /** Serialized controller state history. */
  private final JsonObject controlHistory = new JsonObject();
  /** Recycle valves used to protect compressors from surge. */
  private final Map<String, ThrottlingValve> surgeValves = new LinkedHashMap<>();
  /** Reasons branches could not be controlled. */
  private final Map<String, String> blockedBranches = new LinkedHashMap<>();
  /** Checked control and protection specification. */
  private final JsonObject specification;
  /** Bound alarms and trips. */
  private final DynamicAlarmsAndTrips protection;

  /**
   * Resolves all tags before stepping the process.
   *
   * @param process initialized process
   * @param helper instrument registry
   * @param definition process JSON
   */
  DynamicControlPhilosophy(ProcessSystem process, DynamicProcessHelper helper, JsonObject definition) {
    this.process = process;
    this.helper = helper;
    specification = definition.getAsJsonObject("controlPhilosophy");
    ports = specification == null ? Collections.emptyMap() : JsonProcessExporter.indexStreams(process);
    protection = new DynamicAlarmsAndTrips(process, specification, this::protectionTransmitter);
    if (specification != null) {
      for (JsonElement loop : entries("loops")) {
        bindLoop(loop.getAsJsonObject());
      }
      for (JsonElement system : entries("pressureProtection")) {
        bindProtection(system.getAsJsonObject());
      }
      for (JsonElement name : entries("recordEquipment")) {
        if ("*".equals(name.getAsString())) {
          for (ProcessEquipmentInterface equipment : process.getUnitOperations()) {
            histories.put(equipment, new JsonArray());
          }
        } else {
          histories.put(unit(name.getAsString()), new JsonArray());
        }
      }
    }
  }

  /**
   * Checks the shape of the control philosophy before the steady-state solve.
   *
   * @param definition process definition
   */
  static void checkShape(JsonObject definition) {
    if (!definition.has("controlPhilosophy")) {
      return;
    }
    String shape = "Give an object with the optional lists loops, alarms, trips, pressureProtection and "
        + "recordEquipment, for example "
        + "{\"loops\": [{\"tag\": \"PC-1\", \"measurement\": \"pressure_bara\", \"source\": \"V.gasOut\", "
        + "\"actuator\": \"PV\", \"setpoint\": 60, \"kp\": 1, \"ti_seconds\": 50, \"reverseActing\": false}]}.";
    JsonObject philosophy = DynamicInput.object(definition, "controlPhilosophy", "controlPhilosophy", shape);
    for (JsonObject loop : objects(philosophy, "loops", "controlPhilosophy.loops", shape)) {
      requireTexts(loop, "controlPhilosophy.loops", shape, "tag", "measurement", "source", "actuator");
      if (loop.has("coolerDesign")) {
        DynamicInput.object(loop, "coolerDesign", "controlPhilosophy.loops.coolerDesign",
            "Give an object with massFlow_kg_h, inlet_K, outlet_K and coolant_K.");
      }
    }
    String protection = "Give valve and a list of sensors, for example {\"valve\": \"PSD-1\", \"sensors\": "
        + "[{\"tag\": \"PT-A\", \"stream\": \"feed\", \"highHigh_bara\": 63}]}. A HIPPSValve also needs voting.";
    for (JsonObject system : objects(philosophy, "pressureProtection", "controlPhilosophy.pressureProtection",
        protection)) {
      requireTexts(system, "controlPhilosophy.pressureProtection", protection, "valve");
      String sensors = "controlPhilosophy.pressureProtection.sensors";
      DynamicInput.array(system, "sensors", sensors, protection);
      for (JsonObject sensor : objects(system, "sensors", sensors, protection)) {
        requireTexts(sensor, sensors, protection, "tag", "stream");
      }
    }
    DynamicAlarmsAndTrips.checkShape(philosophy);
    if (philosophy.has("recordEquipment")) {
      String names = "Give a list of equipment names, or [\"*\"] for every unit.";
      for (JsonElement name : DynamicInput.array(philosophy, "recordEquipment", "controlPhilosophy.recordEquipment",
          names)) {
        if (!name.isJsonPrimitive()) {
          throw new DynamicInput.InvalidField("controlPhilosophy.recordEquipment must hold names", names);
        }
      }
    }
  }

  /**
   * Reads an optional list in which every entry is an object.
   *
   * @param parent object with the list
   * @param key field name
   * @param label field name for the message, with its path
   * @param shape the right shape
   * @return entries, or an empty list when the field is missing
   */
  private static List<JsonObject> objects(JsonObject parent, String key, String label, String shape) {
    List<JsonObject> entries = new ArrayList<JsonObject>();
    if (parent.has(key)) {
      for (JsonElement entry : DynamicInput.array(parent, key, label, shape)) {
        entries.add(DynamicInput.requireObject(entry, label + " entry", shape));
      }
    }
    return entries;
  }

  /**
   * Checks that an entry has each of the named texts.
   *
   * @param entry entry to check
   * @param label path of the entry
   * @param shape the right shape
   * @param keys field names
   */
  private static void requireTexts(JsonObject entry, String label, String shape, String... keys) {
    for (String key : keys) {
      DynamicInput.string(entry, key, label + "." + key, shape);
    }
  }

  /**
   * Reads an optional list of configuration entries.
   *
   * @param key field name
   * @return list or empty array
   */
  private JsonArray entries(String key) {
    return specification.has(key) ? specification.getAsJsonArray(key) : new JsonArray();
  }

  /**
   * Resolves an exact equipment name.
   *
   * @param name equipment name
   * @return live unit
   */
  private ProcessEquipmentInterface unit(String name) {
    ProcessEquipmentInterface result = process.getUnit(name);
    if (result == null) {
      throw new IllegalArgumentException("Unknown control philosophy equipment: " + name);
    }
    return result;
  }

  /**
   * Resolves a canonical port without falling back to an arbitrary outlet.
   *
   * @param name port reference
   * @return live stream
   */
  private StreamInterface port(String name) {
    StreamInterface result = ports.get(name);
    if (result == null) {
      throw new IllegalArgumentException("Unknown control philosophy stream: " + name);
    }
    return result;
  }

  /**
   * Reads a required finite engineering value.
   *
   * @param object configuration entry
   * @param key field name
   * @return finite number
   */
  static double number(JsonObject object, String key) {
    if (!object.has(key) || !object.get(key).isJsonPrimitive() || !object.getAsJsonPrimitive(key).isNumber()
        || !Double.isFinite(object.get(key).getAsDouble())) {
      throw new IllegalArgumentException("Expected a finite numeric " + key);
    }
    return object.get(key).getAsDouble();
  }

  /**
   * Binds the native controller using engineering-unit gains and an explicit direction.
   *
   * @param loop JSON loop definition
   */
  private void bindLoop(JsonObject loop) {
    String tag = loop.get("tag").getAsString();
    ProcessEquipmentInterface actuator = unit(loop.get("actuator").getAsString());
    if (!(actuator.getClass() == ThrottlingValve.class || actuator instanceof ControlValve
        || actuator instanceof Compressor || actuator instanceof Cooler) || actuator.getController() != null
        || helper.getControllers().containsKey(tag)) {
      throw new IllegalArgumentException(
          "PID requires a unique tag and an available valve, compressor or cooler actuator: " + tag);
    }
    if (actuator instanceof Compressor && !((Compressor) actuator).getCompressorChart().isUseCompressorChart()) {
      throw new IllegalArgumentException("Compressor speed control requires an active map: " + tag);
    }
    if (actuator instanceof Cooler) {
      configureCooler((Cooler) actuator, loop.getAsJsonObject("coolerDesign"));
    }
    MeasurementDeviceInterface pv = measurement(tag + "-PV", tag, loop.get("measurement").getAsString(),
        loop.get("source").getAsString());
    if (pv instanceof CompressorSurgeMarginMeasurement && actuator instanceof ThrottlingValve) {
      checkRecycleBranch(tag, (ThrottlingValve) actuator);
    }
    double kp = number(loop, "kp");
    double ti = number(loop, "ti_seconds");
    double td = loop.has("td_seconds") ? number(loop, "td_seconds") : 0.0;
    if (kp < 0 || ti < 0 || td < 0 || !loop.has("reverseActing")
        || !loop.getAsJsonPrimitive("reverseActing").isBoolean()) {
      throw new IllegalArgumentException(
          "PID requires nonnegative tuning and an explicit boolean reverseActing: " + tag);
    }
    register(pv);
    ControllerDeviceBaseClass pid = new ControllerDeviceBaseClass(tag);
    pid.setTransmitter(pv);
    pid.setControllerSetPoint(number(loop, "setpoint"), pv.getUnit());
    pid.setControllerParameters(kp, ti, td);
    pid.setReverseActing(loop.get("reverseActing").getAsBoolean());
    if (loop.has("minOutput") || loop.has("maxOutput")) {
      double low = number(loop, "minOutput");
      double high = number(loop, "maxOutput");
      if (low >= high) {
        throw new IllegalArgumentException("PID output bounds must increase: " + tag);
      }
      pid.setOutputLimits(low, high);
    }
    if (loop.has("mode")) {
      String mode = loop.get("mode").getAsString();
      if ("MANUAL".equals(mode)) {
        pid.setMode(ControllerDeviceInterface.ControllerMode.MANUAL);
        pid.setManualOutput(number(loop, "manualOutput"));
      } else if (!"AUTO".equals(mode)) {
        throw new IllegalArgumentException("Use AUTO or MANUAL for controller mode: " + tag);
      }
    }
    actuator.setController(pid);
    helper.getControllers().put(tag, pid);
    controlHistory.add(tag, new JsonArray());
  }

  /**
   * Applies the thermal design for a utility-valve temperature loop.
   *
   * @param cooler manipulated unit
   * @param design thermal design data
   */
  private static void configureCooler(Cooler cooler, JsonObject design) {
    if (design != null) {
      cooler.configureDynamicTemperatureControl(number(design, "massFlow_kg_h"), number(design, "inlet_K"),
          number(design, "outlet_K"), number(design, "coolant_K"), "K");
      if (design.has("actuatorTime_seconds") || design.has("thermalTime_seconds")) {
        cooler.setDynamicTimeConstants(number(design, "actuatorTime_seconds"), number(design, "thermalTime_seconds"));
      }
    }
    if (!cooler.isDynamicTemperatureControlEnabled()) {
      throw new IllegalArgumentException("Cooler controller requires coolerDesign");
    }
  }

  /**
   * Creates and registers the own transmitter of an alarm or a trip.
   *
   * @param entry definition with tag, measurement and source
   * @return transmitter with the tag as its name
   */
  private MeasurementDeviceInterface protectionTransmitter(JsonObject entry) {
    String tag = entry.get("tag").getAsString();
    MeasurementDeviceInterface sensor = measurement(tag, tag, entry.get("measurement").getAsString(),
        entry.get("source").getAsString());
    register(sensor);
    return sensor;
  }

  /**
   * Creates a native engineering measurement for a process loop, an alarm or a trip.
   *
   * @param name name of the transmitter
   * @param tag tag of the loop, alarm or trip
   * @param kind signal type
   * @param source canonical stream reference or equipment name
   * @return typed transmitter
   */
  private MeasurementDeviceInterface measurement(String name, String tag, String kind, String source) {
    MeasurementDeviceInterface sensor;
    switch (kind) {
    case "pressure_bara":
      sensor = new PressureTransmitter(name, port(source));
      sensor.setUnit("bara");
      break;
    case "temperature_K":
      sensor = new TemperatureTransmitter(name, port(source));
      sensor.setUnit("K");
      break;
    case "massFlow_kg_h":
      sensor = new VolumeFlowTransmitter(name, port(source));
      sensor.setUnit("kg/hr");
      break;
    case "levelFraction":
      if (!(unit(source) instanceof Separator)) {
        throw new IllegalArgumentException(tag + ": levelFraction needs a separator as source, but got " + source);
      }
      sensor = new LevelTransmitter(name, (Separator) unit(source));
      sensor.setUnit("fraction");
      break;
    case "oilLevel_m":
    case "oilLevelFraction":
    case "interfaceLevel_m":
    case "interfaceLevelFraction":
      sensor = phaseLevel(name, tag, kind, source);
      break;
    case "surgeMargin":
      Compressor compressor = (Compressor) unit(source);
      VolumeFlowTransmitter ft = new VolumeFlowTransmitter(tag + "-FT", compressor.getInletStream());
      CompressorSurgeMarginMeasurement margin = new CompressorSurgeMarginMeasurement(name, compressor, ft);
      margin.getReferenceSurgeFlowM3PerHour();
      register(ft);
      sensor = margin;
      break;
    default:
      throw new IllegalArgumentException("Unknown controlled measurement: " + kind);
    }
    return sensor;
  }

  /**
   * Creates a transmitter for the oil surface or the oil/water interface.
   *
   * @param name name of the transmitter
   * @param tag tag of the loop, alarm or trip
   * @param kind signal type, in metres from the vessel bottom or as part of the maximum liquid height
   * @param source name of a three-phase separator
   * @return level transmitter
   */
  private MeasurementDeviceInterface phaseLevel(String name, String tag, String kind, String source) {
    if (!(unit(source) instanceof ThreePhaseSeparator)) {
      throw new IllegalArgumentException(tag + ": " + kind + " needs a ThreePhaseSeparator as source, but got " + source
          + ". Use levelFraction for a two-phase separator.");
    }
    ThreePhaseSeparator separator = (ThreePhaseSeparator) unit(source);
    MeasurementDeviceInterface sensor = kind.startsWith("oil") ? new OilLevelTransmitter(name, separator)
        : new WaterLevelTransmitter(name, separator);
    if (kind.endsWith("Fraction")) {
      sensor.setUnit("fraction");
      sensor.setMaximumValue(1.0);
    }
    return sensor;
  }

  /**
   * Registers the same device on the process and in the time-series registry.
   *
   * @param sensor transmitter
   */
  private void register(MeasurementDeviceInterface sensor) {
    if (helper.getTransmitters().containsKey(sensor.getName())) {
      throw new IllegalArgumentException("Duplicate measurement tag: " + sensor.getName());
    }
    helper.getTransmitters().put(sensor.getName(), sensor);
    process.add(sensor);
  }

  /**
   * Connects individual HIHI sensors to the native PSD or HIPPS voting logic.
   *
   * @param definition protection configuration
   */
  private void bindProtection(JsonObject definition) {
    ProcessEquipmentInterface target = unit(definition.get("valve").getAsString());
    if (histories.containsKey(target)) {
      throw new IllegalArgumentException("Duplicate pressure protection binding: " + target.getName());
    }
    JsonArray sensors = definition.getAsJsonArray("sensors");
    if (target instanceof HIPPSValve) {
      HIPPSValve.VotingLogic voting = HIPPSValve.VotingLogic.valueOf(definition.get("voting").getAsString());
      int required = Integer.parseInt(voting.getNotation().split("oo")[1]);
      if (sensors.size() != required) {
        throw new IllegalArgumentException("Sensor count must match " + voting.getNotation());
      }
      ((HIPPSValve) target).setVotingLogic(voting);
    } else if (!(target instanceof PSDValve) || sensors.size() != 1 || definition.has("voting")) {
      throw new IllegalArgumentException(
          "pressureProtection requires a HIPPSValve with voting or PSDValve with one sensor");
    }
    for (JsonElement entry : sensors) {
      JsonObject config = entry.getAsJsonObject();
      PressureTransmitter pt = new PressureTransmitter(config.get("tag").getAsString(),
          port(config.get("stream").getAsString()));
      pt.setUnit("bara");
      double limit = number(config, "highHigh_bara");
      if (limit <= 0) {
        throw new IllegalArgumentException("High-high pressure must be positive");
      }
      pt.setAlarmConfig(AlarmConfig.builder().highHighLimit(limit).unit("bara").build());
      register(pt);
      if (target instanceof HIPPSValve) {
        ((HIPPSValve) target).addPressureTransmitter(pt);
      } else {
        ((PSDValve) target).linkToPressureTransmitter(pt);
      }
    }
    histories.put(target, new JsonArray());
  }

  /**
   * Identify directly connected splitter branches without inferring topology from equipment names.
   *
   * @param tag surge controller tag
   * @param valve controlled recycle valve
   */
  private void checkRecycleBranch(String tag, ThrottlingValve valve) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof Splitter)) {
        continue;
      }
      Splitter splitter = (Splitter) unit;
      for (int i = 0; i < splitter.getSplitNumber(); i++) {
        if (splitter.getSplitStream(i) == valve.getInletStream()) {
          if (splitter.getTransientSplitMode() == Splitter.TransientSplitMode.PRESCRIBED_SPLIT) {
            blockedBranches.put(tag, tag + ": " + splitter.getName() + " prescribes the split; " + valve.getName()
                + " cannot independently set recycle flow.");
          } else {
            surgeValves.put(tag, valve);
          }
          return;
        }
      }
    }
  }

  /**
   * Return one diagnostic per constrained recycle loop.
   *
   * @return warnings for the dynamic response envelope
   */
  JsonArray recycleWarnings() {
    JsonArray warnings = new JsonArray();
    blockedBranches.values().forEach(warnings::add);
    return warnings;
  }

  /**
   * Gets the alarms and trips of this philosophy.
   *
   * @return alarms and trips, without entries when none are declared
   */
  DynamicAlarmsAndTrips protection() {
    return protection;
  }

  /** Samples equipment and controller histories on the common time grid. */
  void record() {
    protection.record();
    for (Map.Entry<String, ThrottlingValve> entry : surgeValves.entrySet()) {
      ThrottlingValve valve = entry.getValue();
      String tag = entry.getKey();
      if (controlHistory.getAsJsonArray(tag).size() > 0 && valve.getPercentValveOpening() > 0
          && valve.getOutletStream().getFlowRate("kg/hr") <= 1e-9) {
        blockedBranches.putIfAbsent(tag,
            tag + ": " + valve.getName()
                + " was open with no forward recycle flow on a splitter branch. Check initial split, Cv, pressure drop "
                + "and downstream demand; valve travel does not demonstrate surge protection.");
      }
    }
    for (Map.Entry<ProcessEquipmentInterface, JsonArray> entry : histories.entrySet()) {
      ProcessEquipmentInterface equipment = entry.getKey();
      JsonObject state = GSON.toJsonTree(equipment.getEquipmentState("K", "bara", "kg/hr")).getAsJsonObject();
      if (equipment instanceof HIPPSValve) {
        state.addProperty("tripped", ((HIPPSValve) equipment).hasTripped());
      } else if (equipment instanceof PSDValve) {
        state.addProperty("tripped", ((PSDValve) equipment).hasTripped());
      }
      if (equipment instanceof SafetyReliefValve) {
        SafetyReliefValve relief = (SafetyReliefValve) equipment;
        state.addProperty("liftFraction", relief.getOpenFraction());
        state.addProperty("pressureDemandActive", relief.isPressureDemandActive());
      }
      entry.getValue().add(state);
    }
    for (Map.Entry<String, JsonElement> entry : controlHistory.entrySet()) {
      ControllerDeviceInterface controller = helper.getController(entry.getKey());
      JsonArray samples = entry.getValue().getAsJsonArray();
      if (samples.size() == 0) {
        samples.add(JsonNull.INSTANCE);
      } else {
        samples.add(controller.getResponse());
      }
    }
  }

  /**
   * Attaches the declared philosophy and its sampled evidence.
   *
   * @param data dynamic result data
   */
  void addResults(JsonObject data) {
    if (specification != null) {
      data.add("controlPhilosophy", specification.deepCopy());
      data.add("controllerOutput", controlHistory);
      JsonObject equipment = new JsonObject();
      histories.forEach((unit, samples) -> equipment.add(unit.getName(), samples));
      data.add("equipmentHistory", equipment);
      protection.addResults(data);
    }
  }
}
