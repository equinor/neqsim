package neqsim.mcp.runners;

import java.util.Locale;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.AntiSurgeCalculator;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Compact operating conditions at the final solved state, keyed by process JSON reference.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class OperatingReport {
  private OperatingReport() {
  }

  /**
   * Checks the opt-in reporting flag.
   *
   * @param request process request
   * @return whether to build the report
   */
  static boolean requested(JsonObject request) {
    return request.has("includeOperatingReport") && request.get("includeOperatingReport").getAsBoolean();
  }

  /**
   * Collects port and equipment results without rerunning equipment.
   *
   * @param process solved flowsheet
   * @param exporter exporter used on this final flowsheet
   * @return named stream and equipment results
   */
  static JsonObject build(ProcessSystem process, JsonProcessExporter exporter) {
    JsonObject report = new JsonObject();
    JsonObject streams = new JsonObject();
    for (Map.Entry<String, StreamInterface> entry : exporter.getReferencedStreams().entrySet()) {
      streams.add(entry.getKey(), streamState(entry.getValue()));
    }
    report.add("streams", streams);
    JsonObject equipment = new JsonObject();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      JsonObject state = equipmentState(unit);
      if (state.size() > 0) {
        equipment.add(unit.getName(), state);
      }
    }
    report.add("equipment", equipment);
    return report;
  }

  /**
   * Reads conditions and composition at a material port, retaining full precision for balances.
   *
   * @param stream live port
   * @return stream result
   */
  private static JsonObject streamState(StreamInterface stream) {
    JsonObject row = new JsonObject();
    SystemInterface fluid = stream.getFluid();
    if (fluid == null) {
      row.addProperty("status", "NO_FLUID");
      return row;
    }
    row.addProperty("molarFlow_mol_s", stream.getFlowRate("mol/sec"));
    row.addProperty("massFlow_kg_h", stream.getFlowRate("kg/hr"));
    row.addProperty("temperature_K", stream.getTemperature("K"));
    row.addProperty("pressure_bara", stream.getPressure("bara"));
    JsonObject composition = new JsonObject();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      composition.addProperty(fluid.getComponent(i).getComponentName(), fluid.getComponent(i).getz());
    }
    row.add("moleFractions", composition);
    JsonArray phases = new JsonArray();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      JsonObject phase = new JsonObject();
      phase.addProperty("type", fluid.getPhase(i).getPhaseTypeName());
      phase.addProperty("moleFraction", fluid.getBeta(i));
      phases.add(phase);
    }
    row.add("phases", phases);
    return row;
  }

  /**
   * Reads quantities used to review the separation and recompression train.
   *
   * @param unit equipment in the final flowsheet
   * @return operating quantities supported by the equipment
   */
  private static JsonObject equipmentState(ProcessEquipmentInterface unit) {
    JsonObject row = new JsonObject();
    if (unit instanceof Compressor) {
      Compressor compressor = (Compressor) unit;
      boolean active = compressor.getCompressorChart().isUseCompressorChart();
      row.addProperty("chartActive", active);
      row.addProperty("surgeCycleCount", compressor.getAntiSurge().getSurgeCycleCount());
      if (active && compressor.getCompressorChart().getSurgeCurve() != null
          && compressor.getCompressorChart().getSurgeCurve().isActive()) {
        row.addProperty("chartExtrapolated", compressor.isChartExtrapolated());
        double distance = compressor.getValidatedDistanceToSurge();
        if (Double.isFinite(distance)) {
          row.addProperty("distanceToSurge", distance);
        }
        row.addProperty("controlLineFlow_m3_h", compressor.getControlLineFlow());
      }
    } else if (unit instanceof Calculator) {
      Calculator calculator = (Calculator) unit;
      if (calculator.getOutputVariable() instanceof Splitter && (calculator instanceof AntiSurgeCalculator
          || calculator.getName().toLowerCase(Locale.ROOT).startsWith("anti surge calculator"))) {
        Splitter splitter = (Splitter) calculator.getOutputVariable();
        double[] requested = splitter.getFlowRates();
        if (requested != null && requested.length == 2 && requested[1] >= 0.0) {
          row.addProperty("requestedRecycleFlow", requested[1]);
          row.addProperty("flowUnit", splitter.getFlowUnit());
        }
      }
    } else if (unit instanceof ThrottlingValve) {
      ThrottlingValve valve = (ThrottlingValve) unit;
      row.addProperty("cv", valve.getCv());
      row.addProperty("kv", valve.getKv());
      row.addProperty("opening_percent", valve.getPercentValveOpening());
      if (valve.getMaximumValveOpening() > 0.0) {
        row.addProperty("travelUtilization", valve.getPercentValveOpening() / valve.getMaximumValveOpening());
      }
    } else if (unit instanceof Heater) {
      Heater heater = (Heater) unit;
      row.addProperty("duty_kW", heater.getDuty("kW"));
      row.addProperty("outletTemperature_K", heater.getOutletStream().getTemperature("K"));
    } else if (unit instanceof Separator) {
      Separator separator = (Separator) unit;
      row.addProperty("diameter_m", separator.getInternalDiameter());
      row.addProperty("length_m", separator.getSeparatorLength());
      row.addProperty("levelFraction", separator.getLiquidLevel());
      row.addProperty("liquidHoldup_m3", separator.calcLiquidVolume());
      row.addProperty("wettedArea_m2", separator.getWettedArea());
    }
    return row;
  }
}
