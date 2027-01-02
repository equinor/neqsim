package neqsim.mcp.runners;

import com.google.gson.Gson;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.electrolyzer.Electrolyzer;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.util.monitor.SeparatorResponse;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.AntiSurgeCalculator;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.overpressure.SafetyValveReliefSizing;
import neqsim.thermo.system.SystemInterface;

/**
 * Compact operating conditions at the final solved state, keyed by process JSON reference.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class OperatingReport {
  /** Logger for operating-report diagnostics. */
  private static final Logger logger = LogManager.getLogger(OperatingReport.class);

  /**
   * Prevents instantiation of this utility class.
   */
  private OperatingReport() {
  }

  /**
   * Checks the opt-in reporting flag.
   *
   * @param request process request
   * @return whether to build the report
   */
  static boolean requested(JsonObject request) {
    return enabled(request, "includeOperatingReport") || enabled(request, "includeStreamSummary");
  }

  /**
   * Read a boolean without coercing strings or throwing on an invalid request.
   *
   * @param request process options
   * @param key option name
   * @return true for an explicit JSON true
   */
  static boolean enabled(JsonObject request, String key) {
    return request.has(key) && request.get(key).isJsonPrimitive() && request.getAsJsonPrimitive(key).isBoolean()
        && request.get(key).getAsBoolean();
  }

  /**
   * Select the inline fields only after validation and any requested archive have used the complete result. Preserve
   * diagnostics for failed runs. Existing requests still include the design report by default.
   *
   * @param response standard runProcess envelope
   */
  static void selectInlineFields(JsonObject response) {
    if (!response.has("processDefinition") || !response.get("processDefinition").isJsonObject()
        || !new com.google.gson.JsonPrimitive("success").equals(response.get("status"))) {
      return;
    }
    if (response.has("qualityGate") && response.get("qualityGate").isJsonObject()
        && new com.google.gson.JsonPrimitive("failed").equals(response.getAsJsonObject("qualityGate").get("verdict"))) {
      return;
    }
    JsonObject request = response.getAsJsonObject("processDefinition");
    boolean compact = enabled(request, "includeStreamSummary") && response.has("operatingReport");
    boolean design = request.has("includeDesignReport") ? enabled(request, "includeDesignReport") : !compact;
    if (compact) {
      removeInlineField(response, "report");
      removeInlineField(response, "processDefinition");
      removeInlineField(response, "pythonScript");
    }
    if (!design) {
      removeInlineField(response, "designReport");
    }
  }

  /**
   * Remove a field from the legacy and canonical views together.
   *
   * @param response process envelope
   * @param field payload key to remove
   */
  private static void removeInlineField(JsonObject response, String field) {
    response.remove(field);
    if (response.has("data") && response.get("data").isJsonObject()) {
      response.getAsJsonObject("data").remove(field);
    }
  }

  /**
   * Collects port and equipment results without rerunning equipment.
   *
   * @param request original report options
   * @param process solved flowsheet
   * @param exporter exporter used on this final flowsheet
   * @return named stream and equipment results
   */
  static JsonObject build(ProcessSystem process, JsonProcessExporter exporter, JsonObject request) {
    JsonObject report = new JsonObject();
    boolean compact = enabled(request, "includeStreamSummary");
    JsonObject streams = new JsonObject();
    double limit = request.has("maxDischargeTemperature_C") ? request.get("maxDischargeTemperature_C").getAsDouble()
        : 150.0;
    Map<StreamInterface, JsonObject> ports = new java.util.IdentityHashMap<>();
    JsonArray warnings = new JsonArray();
    report.add("warnings", warnings);
    for (Map.Entry<String, StreamInterface> entry : exporter.getReferencedStreams().entrySet()) {
      JsonObject row = streamState(entry.getValue(), compact);
      streams.add(entry.getKey(), row);
      ports.put(entry.getValue(), row);
    }
    report.add("streams", streams);
    JsonObject equipment = new JsonObject();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      JsonObject state = equipmentState(unit);
      if (compact && (unit instanceof Compressor || unit instanceof Pump)) {
        double power = unit instanceof Compressor ? ((Compressor) unit).getPower("kW") : ((Pump) unit).getPower("kW");
        if (Double.isFinite(power)) {
          state.addProperty("power_kW", power);
        }
      }
      if (unit instanceof ThreePhaseSeparator) {
        ThreePhaseSeparator sep = (ThreePhaseSeparator) unit;
        SeparatorResponse.LiquidQuality quality = new SeparatorResponse.LiquidQuality(sep);
        JsonObject liquid = new JsonObject();
        liquid.addProperty("basis", quality.getBasis());
        liquid.addProperty("oilInWaterPpmMass", quality.getOilInWaterPpmMass());
        liquid.addProperty("waterInOilPpmMass", quality.getWaterInOilPpmMass());
        liquid.addProperty("outletWaterCut", quality.getOutletWaterCut());
        retention(liquid, "oil", sep.calcOilRetentionTime(), Separator.DEFAULT_MIN_OIL_RETENTION_TIME);
        retention(liquid, "water", sep.calcWaterRetentionTime(), Separator.DEFAULT_MIN_WATER_RETENTION_TIME);
        state.add("liquidQuality", liquid);
        attach(ports, sep.getOilOutStream(), "separatorQuality", liquid);
        attach(ports, sep.getWaterOutStream(), "separatorQuality", liquid);
      } else if (unit instanceof Compressor) {
        StreamInterface outlet = ((Compressor) unit).getOutletStream();
        double temperature = outlet.getTemperature("C");
        JsonObject check = new JsonObject();
        check.addProperty("temperature_C", Double.isFinite(temperature) ? temperature : null);
        check.addProperty("limit_C", limit);
        if (!Double.isFinite(temperature) || temperature > limit) {
          String reason = Double.isFinite(temperature) ? "High discharge temperature"
              : "Discharge temperature unavailable";
          check.addProperty("warning", reason);
          warnings.add(unit.getName() + ": " + reason);
        }
        state.add("dischargeCheck", check);
        attach(ports, outlet, "dischargeCheck", check);
      } else if (unit instanceof Pump) {
        Pump pump = (Pump) unit;
        double available = pump.getNPSHAvailable();
        double required = pump.getNPSHRequired();
        double margin = available - pump.getNPSHMargin() * required;
        boolean known = Double.isFinite(margin) && required > 0 && pump.getNPSHMargin() > 0;
        JsonObject check = new JsonObject();
        check.addProperty("available_m", Double.isFinite(available) ? available : null);
        check.addProperty("required_m", Double.isFinite(required) ? required : null);
        check.addProperty("factor", Double.isFinite(pump.getNPSHMargin()) ? pump.getNPSHMargin() : null);
        check.addProperty("margin_m", known ? margin : null);
        check.addProperty("basis", "Screening. Required NPSH may be estimated without a usable curve.");
        if (!known || margin <= 0) {
          String reason = known ? "Insufficient suction margin" : "Suction margin unavailable";
          check.addProperty("warning", reason);
          warnings.add(unit.getName() + ": " + reason);
        }
        state.add("suctionCheck", check);
        attach(ports, pump.getInletStream(), "suctionCheck_" + unit.getName(), check);
      }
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
   * @param compact omit component lists and reduce phase data to the gas mole fraction
   * @return stream result
   */
  private static JsonObject streamState(StreamInterface stream, boolean compact) {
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
    if (fluid.getNumberOfPhases() > 0 && fluid.getTotalNumberOfMoles() > 0.0) {
      row.addProperty("fluidModel", fluid.getModelName());
      row.addProperty("includesFormationEnthalpy", fluid.isUsingIdealGasEnthalpyOfFormation());
      addStreamProperty(row, "specificEnthalpy_kJ_kg", () -> fluid.getEnthalpy("kJ/kg"));
      addStreamProperty(row, "specificEntropy_kJ_kg_K", () -> fluid.getEntropy("kJ/kgK"));
      addStreamProperty(row, "density_kg_m3", () -> fluid.getDensity("kg/m3"));
    }
    if (compact) {
      // A liquid-only stream also has a first phase. Sum the molar phase fractions by type.
      double vapor = 0.0;
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        if (fluid.getPhase(i).getType() == neqsim.thermo.phase.PhaseType.GAS) {
          vapor += fluid.getBeta(i);
        }
      }
      if (fluid.getNumberOfPhases() > 0 && fluid.getTotalNumberOfMoles() > 0.0 && Double.isFinite(vapor)) {
        row.addProperty("vaporMoleFraction", vapor);
      }
      return row;
    }
    JsonObject composition = new JsonObject();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      composition.addProperty(fluid.getComponent(i).getComponentName(), fluid.getComponent(i).getz());
    }
    row.add("moleFractions", composition);
    JsonArray phases = new JsonArray();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      JsonObject phase = new JsonObject();
      phase.addProperty("type", fluid.getPhase(i).getPhaseTypeName());
      phase.addProperty("denseFluid", neqsim.thermo.util.DensePhaseClassifier.isDense(fluid.getPhase(i)));
      phase.addProperty("moleFraction", fluid.getBeta(i));
      phases.add(phase);
    }
    row.add("phases", phases);
    return row;
  }

  /**
   * Adds an available finite property without invalidating the solved process if the fluid model lacks it.
   *
   * @param row stream result
   * @param field field name including units
   * @param property property getter on the solved state
   */
  private static void addStreamProperty(JsonObject row, String field, DoubleSupplier property) {
    try {
      double value = property.getAsDouble();
      if (Double.isFinite(value)) {
        row.addProperty(field, value);
      }
    } catch (RuntimeException ex) {
      logger.debug("Could not report stream property {}", field, ex);
    }
  }

  /**
   * Tells whether the operating point is outside the data of the map. The flow and the speed have their own flag,
   * because a speed far outside the map still has a flow inside the curves that the fan laws give for that speed. Both
   * are independent of a surge curve. A flag that can not be decided is left out instead of reported as false.
   *
   * @param row result of the compressor
   * @param compressor solved compressor with an active map
   */
  private static void addMapRangeFlags(JsonObject row, Compressor compressor) {
    row.addProperty("speedExtrapolated", compressor.isSpeedExtrapolated());
    try {
      String flowStatus = compressor.getChartFlowStatus();
      if (!"NO_CHART".equals(flowStatus)) {
        row.addProperty("chartExtrapolated", flowStatus.startsWith("EXTRAPOLATED"));
      }
    } catch (RuntimeException ex) {
      logger.debug("Could not compare the flow of {} with its map", compressor.getName(), ex);
    }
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
      if (active) {
        addMapRangeFlags(row, compressor);
      }
      if (active && compressor.getCompressorChart().getSurgeCurve() != null
          && compressor.getCompressorChart().getSurgeCurve().isActive()) {
        double distance = compressor.getValidatedDistanceToSurge();
        if (Double.isFinite(distance)) {
          row.addProperty("distanceToSurge", distance);
        }
        row.addProperty("controlLineFlow_m3_h", compressor.getControlLineFlow());
      }
    } else if (unit instanceof Electrolyzer) {
      Electrolyzer stack = (Electrolyzer) unit;
      addFinite(row, "stackPower_kW", stack.getStackPower() / 1000.0);
      addFinite(row, "cellVoltage_V", stack.getCellVoltage());
      if (!stack.getOutletStreams().isEmpty()) {
        addFinite(row, "hydrogenFlow_kg_h", stack.getHydrogenOutStream().getFlowRate("kg/hr"));
        addFinite(row, "oxygenFlow_kg_h", stack.getOxygenOutStream().getFlowRate("kg/hr"));
        if (stack.getHydrogenOutStream().getFlowRate("kg/hr") > 0.0) {
          addFinite(row, "specificEnergy_kWh_per_kg_H2", stack.getSpecificEnergyConsumption_kWh_per_kg_H2());
          addFinite(row, "stackEfficiencyHHV_percent", 100.0 * stack.getStackEfficiencyHHV());
        }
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
      // A closed safety valve without a given coefficient has no flow to calculate one from.
      if (!(valve instanceof SafetyValve) || valve.isValveKvSet()) {
        addFinite(row, "cv", valve.getCv());
        addFinite(row, "kv", valve.getKv());
      }
      row.addProperty("opening_percent", valve.getPercentValveOpening());
      if (valve.getMaximumValveOpening() > 0.0) {
        row.addProperty("travelUtilization", valve.getPercentValveOpening() / valve.getMaximumValveOpening());
      }
      if (valve instanceof SafetyValve) {
        safetyValveState(row, (SafetyValve) valve);
      }
    } else if (unit instanceof Heater) {
      Heater heater = (Heater) unit;
      row.addProperty("duty_kW", heater.getDuty("kW"));
      row.addProperty("outletTemperature_K", heater.getOutletStream().getTemperature("K"));
    } else if (unit instanceof DistillationColumn) {
      columnState(row, (DistillationColumn) unit);
    } else if (unit instanceof SimpleAmineAbsorber) {
      amineAbsorberState(row, (SimpleAmineAbsorber) unit);
    } else if (unit instanceof SimpleAmineRegenerator) {
      amineRegeneratorState(row, (SimpleAmineRegenerator) unit);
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

  /**
   * Adds set pressure, position and the sizing of the relief cases of a safety valve.
   *
   * @param row result row
   * @param valve safety valve
   */
  private static void safetyValveState(JsonObject row, SafetyValve valve) {
    row.addProperty("setPressure_bara", valve.getPressureSpec());
    row.addProperty("closedAtOperatingPressure", valve.isClosedInSteadyState());
    addReliefSizing(row, valve);
  }

  /**
   * Adds the orifice for the relief cases of a safety valve, if it has any.
   *
   * @param row result row
   * @param valve safety valve in a solved process
   */
  static void addReliefSizing(JsonObject row, SafetyValve valve) {
    SafetyValveReliefSizing.calculate(valve)
        .ifPresent(sizing -> row.add("reliefSizing", new Gson().toJsonTree(sizing.toMap())));
  }

  /**
   * Adds the removal, the loadings and the heat of an amine absorber. The size of this shortcut unit is not reported,
   * because it is not calculated.
   *
   * @param row equipment result to extend
   * @param absorber absorber after the final run
   */
  private static void amineAbsorberState(JsonObject row, SimpleAmineAbsorber absorber) {
    row.addProperty("amineType", absorber.getAmineType());
    row.addProperty("co2RemovalBasis",
        absorber.isUsePitzerEquilibrium() ? "calculated from the CO2 equilibrium" : "specified by the user");
    addFinite(row, "co2RemovalEfficiency", absorber.getCO2RemovalEfficiency());
    StreamInterface lean = absorber.getLeanAmineInStream();
    if (lean == null) {
      return;
    }
    addFinite(row, "leanLoading_molPerMol", solventLoading(absorber.getAmineType(), lean));
    addFinite(row, "richLoading_molPerMol", absorber.getRichAmineLoading());
    addFinite(row, "heatOfAbsorption_kW", absorber.getHeatOfAbsorptionKW());
    JsonArray loadingWarnings = new JsonArray();
    absorber.getLoadingWarnings().forEach(loadingWarnings::add);
    row.add("loadingWarnings", loadingWarnings);
  }

  /**
   * Calculates the acid gas loading of a solvent stream. The lean loading in the absorber is a design input in the
   * default mode, and can differ from the stream that is really connected.
   *
   * @param amineType amine name of the absorber
   * @param solvent solvent stream
   * @return CO2 and H2S in mol per mol amine, or NaN when the stream has no such amine
   */
  private static double solventLoading(String amineType, StreamInterface solvent) {
    SystemInterface fluid = solvent.getFluid();
    String[] amines = "AMDEA".equalsIgnoreCase(amineType) ? new String[] {"MDEA", "Piperazine"}
        : new String[] {amineType.toUpperCase(Locale.ROOT)};
    return componentMoles(fluid, "CO2", "H2S") / positiveOrNaN(componentMoles(fluid, amines));
  }

  /**
   * Sums the amounts of some components in all phases.
   *
   * @param fluid solved fluid
   * @param names component names. Names that the fluid does not have count as zero
   * @return amount in mol
   */
  private static double componentMoles(SystemInterface fluid, String... names) {
    double moles = 0.0;
    for (String name : names) {
      if (fluid.hasComponent(name)) {
        moles += fluid.getComponent(name).getNumberOfmoles();
      }
    }
    return moles;
  }

  /**
   * Protects a divisor.
   *
   * @param value divisor
   * @return the value, or NaN when it is not above zero
   */
  private static double positiveOrNaN(double value) {
    return value > 0.0 ? value : Double.NaN;
  }

  /**
   * Adds the loadings and the reboiler duty of an amine regenerator. The specific duty is left out when no CO2 is
   * stripped.
   *
   * @param row equipment result to extend
   * @param regenerator regenerator after the final run
   */
  private static void amineRegeneratorState(JsonObject row, SimpleAmineRegenerator regenerator) {
    row.addProperty("amineType", regenerator.getAmineType());
    addFinite(row, "reboilerTemperature_C", regenerator.getReboilerTemperatureC());
    if (regenerator.getRichAmineInStream() == null) {
      return;
    }
    addFinite(row, "richLoading_molPerMol", regenerator.getRichLoading());
    addFinite(row, "leanLoading_molPerMol", regenerator.getLeanLoading());
    addFinite(row, "reboilerDuty_kW", regenerator.getReboilerDutyKW());
    addFinite(row, "desorptionDuty_kW", regenerator.getDesorptionDutyKW());
    addFinite(row, "sensibleDuty_kW", regenerator.getSensibleDutyKW());
    addFinite(row, "strippingDuty_kW", regenerator.getStrippingDutyKW());
    addFinite(row, "specificReboilerDuty_MJPerKgCO2", regenerator.getSpecificReboilerDutyMJperKgCO2());
  }

  /**
   * Adds the solve status and end duties of a column. The status comes first, because the duties and products are only
   * an estimate when the column fell back to a flash of the mixed feed.
   *
   * @param row equipment result to extend
   * @param column column after the final run
   */
  private static void columnState(JsonObject row, DistillationColumn column) {
    row.addProperty("solved", column.solved());
    row.addProperty("solveStatus", column.getLastSolveStatus().name());
    row.addProperty("solveStatusReason", column.getLastSolveStatusReason());
    if (column.hasReboiler()) {
      addFinite(row, "reboilerDuty_kW", column.getReboiler().getDuty() / 1000.0);
    }
    if (column.hasCondenser()) {
      addFinite(row, "condenserDuty_kW", column.getCondenser().getDuty() / 1000.0);
    }
  }

  /**
   * Adds a number that JSON can hold. NaN and infinity are left out.
   *
   * @param row result to extend
   * @param key field name
   * @param value number to add
   */
  private static void addFinite(JsonObject row, String key, double value) {
    if (Double.isFinite(value)) {
      row.addProperty(key, value);
    }
  }

  /**
   * Link equipment checks to their reported port.
   *
   * @param ports stream table
   * @param stream material port
   * @param key check identifier
   * @param check compact operating result
   */
  private static void attach(Map<StreamInterface, JsonObject> ports, StreamInterface stream, String key,
      JsonObject check) {
    if (ports.containsKey(stream)) {
      ports.get(stream).add(key, check);
    }
  }

  /**
   * Report minutes and compare only finite positive-flow results.
   *
   * @param result quality record
   * @param phase oil or water
   * @param actual calculated minutes
   * @param minimum reference minutes
   */
  private static void retention(JsonObject result, String phase, double actual, double minimum) {
    result.addProperty(phase + "Minimum_min", minimum);
    if (Double.isFinite(actual) && actual >= 0) {
      result.addProperty(phase + "Retention_min", actual);
      result.addProperty(phase + "MeetsMinimum", actual >= minimum);
    }
  }
}
