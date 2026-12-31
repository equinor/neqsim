package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Builds an editable single-area process definition from a disposable solved design point.
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicPreparation {
  /** Warnings generated while preparing the dynamic process. */
  private final JsonArray warnings = new JsonArray();
  /** Proposed and configured control loops. */
  private final JsonArray loops = new JsonArray();
  /** Calculated design sizes for process equipment. */
  private final JsonObject sizes = new JsonObject();
  /** Equipment items available for preparation. */
  private final Map<String, EquipmentListItem> register = new HashMap<>();
  /** Factor applied to the design flow basis. */
  private final double factor;
  /** Target valve opening percentage for sizing. */
  private final double opening;
  /** Target residence time for equipment sizing, in seconds. */
  private final double residence;
  /** Target liquid-level fraction for separator sizing. */
  private final double level;
  /** Whether equipment sizes were calculated. */
  private final boolean sized;
  /** Whether automatic sizing was requested. */
  private final boolean auto;
  /** Whether control proposals were requested. */
  private final boolean propose;

  /**
   * Validates design targets.
   *
   * @param options dynamicPreparation object
   */
  DynamicPreparation(JsonObject options) {
    auto = enabled(options, "autoSize");
    propose = enabled(options, "proposeControls");
    factor = positive(options, "designFlowFactor", 1.1);
    opening = positive(options, "valveOpeningPercent", 60);
    residence = positive(options, "residenceTime_seconds", Double.NaN);
    level = positive(options, "levelFraction", Double.NaN);
    String basis = options.has("vesselBasis") ? options.get("vesselBasis").getAsString() : "AUTO";
    sized = "SIZED".equals(basis);
    if (factor < 1 || opening > 100 || level >= 1 || !sized && !"AUTO".equals(basis)
        || sized && Double.isFinite(residence)) {
      throw new IllegalArgumentException("Use designFlowFactor >= 1, opening <= 100, level < 1 and AUTO"
          + " (with optional residenceTime_seconds) or SIZED vesselBasis");
    }
  }

  /**
   * Reads an opt-in switch.
   *
   * @param options preparation settings
   * @param key switch name
   * @return true only for explicit true
   */
  private static boolean enabled(JsonObject options, String key) {
    if (options.has(key) && !options.getAsJsonPrimitive(key).isBoolean()) {
      throw new IllegalArgumentException("Expected boolean " + key);
    }
    return options.has(key) && options.get(key).getAsBoolean();
  }

  /**
   * Reads a positive target when supplied.
   *
   * @param options preparation settings
   * @param key field name
   * @param fallback default value
   * @return selected target
   */
  private static double positive(JsonObject options, String key, double fallback) {
    double value = options.has(key) ? DynamicControlPhilosophy.number(options, key) : fallback;
    if (value <= 0) {
      throw new IllegalArgumentException("Expected positive " + key);
    }
    return value;
  }

  /**
   * Writes missing design properties, preserving submitted values. Rebuild before running a transient.
   *
   * @param process disposable solved process
   * @param definition normalized private JSON copy
   * @return review table, warnings and prepared process
   */
  JsonObject prepare(ProcessSystem process, JsonObject definition) {
    if (auto && (definition.has("equipmentDesign")
        || definition.has("autoSizing") && enabled(definition.getAsJsonObject("autoSizing"), "enabled"))) {
      throw new IllegalArgumentException("Do not combine dynamic autoSize with equipmentDesign or enabled autoSizing");
    }
    if (auto && sized) {
      EquipmentList list = new EquipmentList(process);
      FullProcessReport.applyEquipmentOptions(list,
          definition.has("equipmentListOptions") ? definition.getAsJsonObject("equipmentListOptions")
              : new JsonObject());
      for (EquipmentListItem item : list.setDesignFlowFactor(factor).generate()) {
        register.put(item.getName(), item);
      }
    }
    for (JsonElement element : definition.getAsJsonArray("process")) {
      JsonObject entry = element.getAsJsonObject();
      ProcessEquipmentInterface unit = process.getUnit(entry.get("name").getAsString());
      JsonObject props = entry.has("properties") ? entry.getAsJsonObject("properties") : new JsonObject();
      if (unit instanceof Separator) {
        vessel((Separator) unit, props);
        if (propose && !definition.has("controlPhilosophy")) {
          Separator sep = (Separator) unit;
          loop(process, sep, sep.getGasOutStream(), true, props);
          loop(process, sep, sep.getLiquidOutStream(), false, props);
        }
      } else if (auto && unit instanceof Compressor) {
        compressor((Compressor) unit, props);
      } else if (auto && (unit instanceof ESDValve || unit instanceof ControlValve
          || unit != null && unit.getClass() == ThrottlingValve.class)) {
        ThrottlingValve valve = (ThrottlingValve) unit;
        if (!props.has("cv") && !props.has("Cv") && !props.has("kv") && !props.has("Kv")
            && !props.has("mechanicalDesign")) {
          double target = unit instanceof ESDValve ? 100 : opening;
          valve.autoSize(factor, target);
          props.addProperty("cv", valve.getCv());
          if (!props.has("percentValveOpening")) {
            props.addProperty("percentValveOpening", valve.getPercentValveOpening());
          }
        }
        JsonObject row = new JsonObject();
        row.addProperty("cv", valve.getCv());
        row.addProperty("opening_percent",
            props.has("percentValveOpening") ? props.get("percentValveOpening").getAsDouble()
                : valve.getPercentValveOpening());
        sizes.add(unit.getName(), row);
      }
      if (props.size() > 0) {
        entry.add("properties", props);
      }
    }
    if (propose && !definition.has("controlPhilosophy")) {
      JsonObject controls = new JsonObject();
      controls.add("loops", loops);
      definition.add("controlPhilosophy", controls);
      warnings
          .add("Review proposed direct outlet loops. Trips, interface control and anti-surge require explicit design.");
    }
    JsonObject result = new JsonObject();
    result.add("processJson", definition);
    result.add("sizes", sizes);
    result.add("warnings", warnings);
    return result;
  }

  /**
   * Selects either equipment-list dimensions or native separator sizing at the design point.
   *
   * @param sep vessel
   * @param props submitted properties
   */
  private void vessel(Separator sep, JsonObject props) {
    if (auto && !props.has("mechanicalDesign") && !props.has("diameter")
        && (!props.has("internalDiameter") || !props.has("separatorLength"))) {
      double diameter;
      double length;
      if (sized) {
        EquipmentListItem item = register.get(sep.getName());
        if (item == null) {
          throw new IllegalArgumentException("No equipment-list vessel: " + sep.getName());
        }
        diameter = item.getInnerDiameterMm() / 1000;
        length = item.getLengthMm() / 1000;
      } else {
        if (Double.isFinite(residence)) {
          sep.getMechanicalDesign().setRetentionTime(residence);
        }
        if (Double.isFinite(level)) {
          sep.setDesignLiquidLevelFraction(level);
        }
        sep.autoSize(factor);
        diameter = sep.getInternalDiameter();
        length = sep.getSeparatorLength();
      }
      if (!Double.isFinite(diameter) || !Double.isFinite(length) || diameter <= 0 || length <= 0) {
        throw new IllegalArgumentException("Invalid screening dimensions: " + sep.getName());
      }
      if (!props.has("internalDiameter")) {
        props.addProperty("internalDiameter", diameter);
      }
      if (!props.has("separatorLength")) {
        props.addProperty("separatorLength", length);
      }
    }
    if (auto && Double.isFinite(level) && !props.has("liquidLevel")) {
      props.addProperty("liquidLevel", level);
    }
    JsonObject row = new JsonObject();
    if (register.containsKey(sep.getName())) {
      row.addProperty("designPressure_barg", register.get(sep.getName()).getDesignPressureBarg());
    }
    row.addProperty("internalDiameter", sep.getInternalDiameter());
    row.addProperty("separatorLength", sep.getSeparatorLength());
    for (String key : new String[] {"internalDiameter", "separatorLength", "liquidLevel"}) {
      if (props.has(key)) {
        row.add(key, props.get(key));
      }
    }
    sizes.add(sep.getName(), row);
  }

  /**
   * Screens candidate speeds using the native head, stage, tip speed and flow-coefficient checks.
   *
   * @param machine solved machine
   * @param props submitted properties
   */
  private void compressor(Compressor machine, JsonObject props) {
    JsonObject row = new JsonObject();
    if (!machine.getCompressorChart().isUseCompressorChart() && !props.has("compressorChart")) {
      if (!props.has("transientCalculationMode")) {
        props.addProperty("transientCalculationMode", "QUASI_STEADY");
        warnings.add(machine.getName() + ": no active speed map; selected transientCalculationMode QUASI_STEADY");
      }
      double original = machine.getSpeed();
      CompressorMechanicalDesign design = machine.getMechanicalDesign();
      design.calcDesign();
      if (!props.has("speed") && !props.has("mechanicalDesign")) {
        for (int rpm = 1000; !design.isImpellerSizingFeasible() && rpm <= 30000; rpm += 1000) {
          machine.setSpeed(rpm);
          design.calcDesign();
        }
        if (design.isImpellerSizingFeasible()) {
          props.addProperty("speed", machine.getSpeed());
        } else {
          machine.setSpeed(original);
          design.calcDesign();
          warnings.add(machine.getName() + ": no feasible screened impeller; " + design.getImpellerSizingWarning());
        }
      }
      if (Double.isFinite(design.getFlowCoefficient())) {
        row.addProperty("flowCoefficient", design.getFlowCoefficient());
      }
      if (Double.isFinite(design.getDriverPower())) {
        row.addProperty("driverPower_kW", design.getDriverPower());
      }
      row.addProperty("impellerFeasible", design.isImpellerSizingFeasible());
      warnings.add(machine.getName() + ": verify machine availability, driver and speed with vendor");
    }
    row.addProperty("speed", machine.getSpeed());
    sizes.add(machine.getName(), row);
  }

  /**
   * Proposes a direct-acting loop only for an unambiguous, flowing outlet.
   *
   * @param process design process
   * @param sep vessel
   * @param outlet separator port
   * @param gas true for gas pressure control
   * @param props vessel definition
   */
  private void loop(ProcessSystem process, Separator sep, StreamInterface outlet, boolean gas, JsonObject props) {
    String tag = (gas ? "PIC-" : "LIC-") + sep.getName();
    ThrottlingValve valve = null;
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if ((unit.getClass() == ThrottlingValve.class || unit instanceof ControlValve)
          && ((ThrottlingValve) unit).getInletStream() == outlet) {
        if (valve != null) {
          warnings.add(tag + ": multiple outlet actuators");
          return;
        }
        valve = (ThrottlingValve) unit;
      }
    }
    if (valve == null || outlet.getFlowRate("kg/hr") <= 1e-6 || valve.getController() != null) {
      warnings.add(tag + ": missing free actuator or no flow on outlet");
      return;
    }
    JsonObject loop = new JsonObject();
    loop.addProperty("tag", tag);
    loop.addProperty("source", sep.getName() + (gas ? ".gasOut" : ""));
    loop.addProperty("measurement", gas ? "pressure_bara" : "levelFraction");
    loop.addProperty("actuator", valve.getName());
    loop.addProperty("setpoint", gas ? outlet.getPressure("bara")
        : props.has("liquidLevel") ? props.get("liquidLevel").getAsDouble() : sep.getLiquidLevel());
    loop.addProperty("kp", gas ? 1 : 50);
    loop.addProperty("ti_seconds", gas ? 50 : 300);
    loop.addProperty("reverseActing", false);
    loop.addProperty("minOutput", valve.getMinimumValveOpening());
    loop.addProperty("maxOutput", valve.getMaximumValveOpening());
    loops.add(loop);
  }
}
