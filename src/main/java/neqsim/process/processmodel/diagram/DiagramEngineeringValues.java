package neqsim.process.processmodel.diagram;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.DoubleSupplier;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pipeline.Pipeline;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Reads the values that a diagram revision comparison must notice.
 *
 * <p>
 * Names starting with {@code design.} are inputs: sizes, set points and fail positions. Names starting with
 * {@code operating.} are results of the last simulation run. Every name ends with its unit.
 * </p>
 */
final class DiagramEngineeringValues {
  /** Utility class. */
  private DiagramEngineeringValues() {
  }

  /**
   * Attaches current values to the process units of a document set.
   *
   * @param documents document set built from the same processes
   * @param areas process systems by area name; a single system is used whatever its name
   * @return document set with values
   */
  static EngineeringDiagramDocumentSet attach(EngineeringDiagramDocumentSet documents,
      Map<String, ProcessSystem> areas) {
    Map<String, Map<String, Double>> values = new TreeMap<String, Map<String, Double>>();
    for (EngineeringDiagramDocumentSet.SemanticObject object : documents.getSemanticObjects()) {
      Object name = object.getProperties().get("equipmentName");
      ProcessSystem area = areas.size() == 1 ? areas.values().iterator().next()
          : areas.get(String.valueOf(object.getProperties().get("areaName")));
      ProcessEquipmentInterface unit = name == null || area == null ? null : area.getUnit(String.valueOf(name));
      Map<String, Double> read = unit == null ? new LinkedHashMap<String, Double>() : read(unit);
      if (!read.isEmpty()) {
        values.put(object.getId(), read);
      }
    }
    return documents.withEngineeringValues(values);
  }

  /**
   * Reads one unit.
   *
   * @param unit process unit or stream
   * @return finite values by name
   */
  static Map<String, Double> read(ProcessEquipmentInterface unit) {
    Map<String, Double> values = new TreeMap<String, Double>();
    if (unit instanceof StreamInterface) {
      stream(values, "operating.", (StreamInterface) unit);
      return values;
    }
    if (unit instanceof Separator) {
      Separator vessel = (Separator) unit;
      put(values, "design.internalDiameter_m", vessel::getInternalDiameter);
      put(values, "design.length_m", vessel::getSeparatorLength);
      mechanical(values, vessel.getMechanicalDesign());
    } else if (unit instanceof HeatExchanger) {
      HeatExchanger exchanger = (HeatExchanger) unit;
      put(values, "design.UA_W_K", exchanger::getUAvalue);
      put(values, "operating.duty_W", exchanger::getDuty);
    } else if (unit instanceof Heater) {
      Heater heater = (Heater) unit;
      if (heater.hasOutletTemperatureSpecification()) {
        put(values, "design.outletTemperature_K",
            () -> new neqsim.util.unit.TemperatureUnit(heater.getSpecifiedOutletTemperature(),
                heater.getSpecifiedOutletTemperatureUnit()).getValue("K"));
      }
      put(values, "design.outletPressure_bara", heater::getSpecifiedOutletPressure);
      put(values, "operating.duty_W", heater::getDuty);
    } else if (unit instanceof Compressor) {
      Compressor compressor = (Compressor) unit;
      put(values, "design.outletPressure_bara", compressor::getOutletPressure);
      put(values, "design.maximumSpeed_rpm", compressor::getMaximumSpeed);
      put(values, "operating.speed_rpm", compressor::getSpeed);
      put(values, "operating.power_W", compressor::getPower);
    } else if (unit instanceof Pump) {
      put(values, "operating.power_W", ((Pump) unit)::getPower);
    } else if (unit instanceof Pipeline) {
      Pipeline pipe = (Pipeline) unit;
      put(values, "design.length_m", pipe::getLength);
      put(values, "design.internalDiameter_m", pipe::getDiameter);
      put(values, "design.wallThickness_m", pipe::getWallThickness);
    } else if (unit instanceof RuptureDisk) {
      put(values, "design.burstPressure_bara", ((RuptureDisk) unit)::getBurstPressure);
    } else if (unit instanceof SafetyValve) {
      put(values, "design.setPressure_bara", ((SafetyValve) unit)::getPressureSpec);
      put(values, "design.fullOpenPressure_bara", ((SafetyValve) unit)::getFullOpenPressure);
    } else if (unit instanceof ThrottlingValve) {
      ThrottlingValve valve = (ThrottlingValve) unit;
      put(values, "design.outletPressure_bara", valve::getOutletPressure);
      put(values, "operating.opening_percent", valve::getPercentValveOpening);
      if (unit instanceof ESDValve) {
        put(values, "design.failPosition_percent", ((ESDValve) unit)::getFailSafePosition);
      }
    }
    List<StreamInterface> outlets = unit.getOutletStreams();
    for (int index = 0; outlets != null && index < outlets.size(); index++) {
      stream(values, "operating.outlet" + (index + 1) + ".", outlets.get(index));
    }
    return values;
  }

  /**
   * Reads vessel mechanical design values that have been set.
   *
   * @param values destination
   * @param design mechanical design, or null
   */
  private static void mechanical(Map<String, Double> values, MechanicalDesign design) {
    if (design != null) {
      put(values, "design.wallThickness_mm", design::getWallThickness);
    }
  }

  /**
   * Reads the state of one line.
   *
   * @param values destination
   * @param prefix name prefix
   * @param stream line
   */
  private static void stream(Map<String, Double> values, String prefix, StreamInterface stream) {
    if (stream != null && stream.getThermoSystem() != null) {
      put(values, prefix + "flow_kg_hr", () -> stream.getThermoSystem().getFlowRate("kg/hr"));
      put(values, prefix + "temperature_C", () -> stream.getThermoSystem().getTemperature("C"));
      put(values, prefix + "pressure_bara", () -> stream.getThermoSystem().getPressure());
    }
  }

  /**
   * Keeps a value when it can be read and is finite; units that have not been run have no operating values.
   *
   * @param values destination
   * @param name name with unit
   * @param source reader
   */
  private static void put(Map<String, Double> values, String name, DoubleSupplier source) {
    try {
      double value = source.getAsDouble();
      if (Double.isFinite(value)) {
        values.put(name, Double.valueOf(value));
      }
    } catch (RuntimeException exception) {
      values.remove(name);
    }
  }
}
