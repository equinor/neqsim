package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Wires and records the native coupled pipe, topside choke and receiver in a dynamic process.
 *
 * <p>
 * The initial JSON contract is a bounded six-unit, single-feed train. The restriction makes the plant boundary
 * unambiguous; arbitrary branching and recycle topologies need separate conservation qualification. No hydraulic
 * equations are implemented here.
 * </p>
 */
final class DynamicRiserCoupling {
  private static final String REMEDIATION = "Use one ordered Stream, TwoFluidPipe, ThrottlingValve, Separator,"
      + " gas and liquid outlet valves, with direct material connections and explicit pipe geometry.";
  private final ProcessSystem process;
  private final Stream feed;
  private final TwoFluidPipe pipe;
  private final ThrottlingValve choke;
  private final Separator receiver;
  private final ThrottlingValve gasValve;
  private final ThrottlingValve liquidValve;
  private final double gasVolume;
  private final double startMass;
  private final double startSpaceMass;
  private final JsonObject history = new JsonObject();
  private double feedMass;
  private double pipeInletMass;
  private double pipeResidual;
  private double exportedMass;
  private double lastReturn;
  private double previousExportRate;
  private boolean independentBalanceAvailable = true;

  /**
   * Reject unsupported dynamic model contexts before they can execute a different flow path.
   *
   * @param request runDynamic input
   * @param definition normalized process definition
   */
  static void checkDefinition(JsonObject request, JsonObject definition) {
    if (definition.has("areas") && definition.get("areas").isJsonObject()) {
      for (JsonElement area : definition.getAsJsonObject("areas").asMap().values()) {
        if (area.isJsonObject() && hasSeverePipe(area.getAsJsonObject())) {
          throw invalid("Coupled severe-slugging pipe must be in a single ProcessSystem");
        }
      }
    }
    if (!hasSeverePipe(definition)) {
      return;
    }
    JsonArray units = definition.getAsJsonArray("process");
    if (units.size() != 6 || request.has("dynamicPreparation") || request.has("boundarySchedule")) {
      throw invalid(
          "Coupled severe slugging currently supports the six-unit train and constant feed, without auto-sizing");
    }
    JsonObject pipeDefinition = units.get(1).getAsJsonObject();
    JsonObject valve = units.get(2).getAsJsonObject();
    if (!"TwoFluidPipe".equalsIgnoreCase(pipeDefinition.get("type").getAsString()) || !pipeDefinition.has("properties")
        || !pipeDefinition.getAsJsonObject("properties").has("severeSlugging") || !valve.has("properties")
        || !valve.get("properties").isJsonObject()) {
      throw invalid("Put the configured pipe second and the explicitly sized choke third");
    }
    JsonObject settings = valve.getAsJsonObject("properties");
    double kv = finiteSetting(settings, "kv");
    double opening = finiteSetting(settings, "percentValveOpening");
    if (!(kv > 0.0) || opening < 0.0 || opening > 100.0) {
      throw invalid("Choke kv must be positive and percentValveOpening must be in [0, 100]");
    }

  }

  private static double finiteSetting(JsonObject settings, String name) {
    JsonElement value = settings.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(value.getAsDouble())) {
      throw invalid("Choke requires finite numeric " + name);
    }
    return value.getAsDouble();
  }

  private static boolean hasSeverePipe(JsonObject definition) {
    if (!definition.has("process") || !definition.get("process").isJsonArray()) {
      return false;
    }
    for (JsonElement element : definition.getAsJsonArray("process")) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject unit = element.getAsJsonObject();
      if (unit.has("properties") && unit.get("properties").isJsonObject()
          && unit.getAsJsonObject("properties").has("severeSlugging")) {
        if (!unit.has("type") || !"TwoFluidPipe".equalsIgnoreCase(unit.get("type").getAsString())) {
          throw invalid("severeSlugging is only supported on a TwoFluidPipe unit");
        }
        return true;
      }
    }
    return false;
  }

  /**
   * Bind the native closure using the actual wired stream identities, not a guessed unit name.
   *
   * @param process initialized steady process now in dynamic mode
   * @param definition normalized process JSON
   * @return coupled rig recorder, or null for an ordinary process
   */
  static DynamicRiserCoupling connect(ProcessSystem process, JsonObject definition) {
    if (!hasSeverePipe(definition)) {
      return null;
    }
    List<ProcessEquipmentInterface> units = process.getUnitOperations();
    if (units.size() != 6 || !(units.get(0) instanceof Stream) || !(units.get(1) instanceof TwoFluidPipe)
        || !(units.get(2) instanceof ThrottlingValve) || units.get(3).getClass() != Separator.class
        || !(units.get(4) instanceof ThrottlingValve) || !(units.get(5) instanceof ThrottlingValve)) {
      throw invalid("Expected the six coupled units in process execution order");
    }
    Stream feed = (Stream) units.get(0);
    TwoFluidPipe pipe = (TwoFluidPipe) units.get(1);
    ThrottlingValve choke = (ThrottlingValve) units.get(2);
    Separator receiver = (Separator) units.get(3);
    ThrottlingValve first = (ThrottlingValve) units.get(4);
    ThrottlingValve second = (ThrottlingValve) units.get(5);
    ThrottlingValve gasValve = first.getInletStream() == receiver.getGasOutStream() ? first : second;
    ThrottlingValve liquidValve = gasValve == first ? second : first;
    if (!pipe.isSevereSluggingConfigured() || pipe.getInletStream() != feed || receiver.getInletStreams().size() != 1
        || gasValve.getInletStream() != receiver.getGasOutStream()
        || liquidValve.getInletStream() != receiver.getLiquidOutStream()) {
      throw invalid(
          "Expected a configured pipe with a direct feed, receiver inlet and separate gas/liquid outlet valves");
    }
    if (!feed.getFluid().hasPhaseType("gas")
        || (!feed.getFluid().hasPhaseType("oil") && !feed.getFluid().hasPhaseType("aqueous"))
        || !(feed.getFlowRate("kg/sec") > 0.0)) {
      throw invalid("The severe-slugging feed must have gas and liquid and positive flow");
    }
    try {
      receiver.initializeTransientCalculation();
      pipe.connectReceivingSeparator(choke, receiver);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      throw invalid(ex.getMessage());
    }
    double volume = definition.getAsJsonArray("process").get(1).getAsJsonObject().getAsJsonObject("properties")
        .getAsJsonObject("severeSlugging").get("upstreamGasVolume_m3").getAsDouble();
    return new DynamicRiserCoupling(process, feed, pipe, choke, receiver, gasValve, liquidValve, volume);
  }

  private DynamicRiserCoupling(ProcessSystem process, Stream feed, TwoFluidPipe pipe, ThrottlingValve choke,
      Separator receiver, ThrottlingValve gasValve, ThrottlingValve liquidValve, double gasVolume) {
    this.process = process;
    this.feed = feed;
    this.pipe = pipe;
    this.choke = choke;
    this.receiver = receiver;
    this.gasValve = gasValve;
    this.liquidValve = liquidValve;
    this.gasVolume = gasVolume;
    startSpaceMass = spaceMass();
    startMass = inventory();
    append("signedGasOut_kg_s", null);
    append("liquidOut_kg_s", null);
    append("returnedGas_kg", null);
    append("pipeStepResidual_kg", null);
    append("plantInventory_kg", startMass);
  }

  /** Capture the separator boundary rates before its next step. */
  void beforeStep() {
    previousExportRate = receiver.getGasOutStream().getFlowRate("kg/sec")
        + receiver.getLiquidOutStream().getFlowRate("kg/sec");
  }

  /**
   * Record the entire accepted process step, including any native subdivision.
   *
   * @param elapsed requested outer step, already accepted by the ProcessSystem
   */
  void afterStep(double elapsed) {
    TwoFluidMassBalanceReport report = pipe.getProcessStepMassBalanceReport();
    if (report == null || Math.abs(report.getElapsedTimeSeconds() - elapsed) > 1.0e-8 * elapsed
        || !pipe.isSimulationValid()) {
      throw new IllegalStateException("Accepted pipe history does not cover the process step: " + pipe.getName());
    }
    feedMass += feed.getFlowRate("kg/sec") * elapsed;
    pipeInletMass += report.getInletMassKg(Phase.TOTAL);
    pipeResidual += report.getResidualKg(Phase.TOTAL);
    if (process.getLastTransientSubstepCount() == 1 && independentBalanceAvailable) {
      exportedMass += previousExportRate * elapsed;
    } else {
      independentBalanceAvailable = false;
    }
    double returned = receiver.getReturnGasLedger() == null ? 0.0 : receiver.getReturnGasLedger().getMassKg();
    append("returnedGas_kg", returned - lastReturn);
    lastReturn = returned;
    append("signedGasOut_kg_s", report.getOutletMassKg(Phase.GAS) / elapsed);
    append("liquidOut_kg_s", report.getOutletMassKg(Phase.LIQUID) / elapsed);
    append("pipeStepResidual_kg", report.getResidualKg(Phase.TOTAL));
    append("plantInventory_kg", inventory());
  }

  private double spaceMass() {
    return gasVolume == 0.0 ? 0.0 : gasVolume * pipe.getSectionSnapshots()[0].getGasDensity();
  }

  private double inventory() {
    return pipe.getTotalMassInventory() + spaceMass()
        + receiver.getThermoSystem().getTotalNumberOfMoles() * receiver.getThermoSystem().getMolarMass();
  }

  /** Record state at a returned time point, after the requested boundary commands. */
  void sampleState() {
    append("inletPressure_bara", pipe.getInletPressure());
    append("preChokePressure_bara", pipe.getOutletPressure());
    append("separatorPressure_bara", receiver.getPressure());
    append("separatorLevel_fraction", receiver.getLiquidLevel());
    append("chokeOpening_percent", choke.getPercentValveOpening());
    append("gasValveOpening_percent", gasValve.getPercentValveOpening());
    append("liquidValveOpening_percent", liquidValve.getPercentValveOpening());
  }

  private void append(String key, Double value) {
    if (!history.has(key)) {
      history.add(key, new JsonArray());
    }
    if (value == null) {
      history.getAsJsonArray(key).add(JsonNull.INSTANCE);
    } else if (!Double.isFinite(value)) {
      throw new IllegalStateException("Non-finite coupled riser result: " + key);
    } else {
      history.getAsJsonArray(key).add(value);
    }
  }

  /**
   * Add the history and conservation evidence for the qualified topology.
   *
   * @param result dynamic response data
   * @param warnings quality-gate warnings
   */
  void addResults(JsonObject result, JsonArray warnings) {
    JsonObject balance = new JsonObject();
    double feedResidual = pipeInletMass + spaceMass() - startSpaceMass - feedMass;
    double vesselResidual = receiver.getTransientMassBalanceError();
    balance.addProperty("pipeResidual_kg", pipeResidual);
    balance.addProperty("upstreamGasSpaceResidual_kg", feedResidual);
    balance.addProperty("receiverResidual_kg", vesselResidual);
    balance.addProperty("combinedLocalResidual_kg", pipeResidual + feedResidual + vesselResidual);
    balance.addProperty("initialInventory_kg", startMass);
    balance.addProperty("finalInventory_kg", inventory());
    balance.addProperty("feedMass_kg", feedMass);
    balance.addProperty("returnedGas_kg", lastReturn);
    balance.addProperty("independentBoundaryBalanceAvailable", independentBalanceAvailable);
    double limit = 1.0e-3 * Math.max(startMass + feedMass, 1.0e-12);
    if (Math.abs(pipeResidual) + Math.abs(feedResidual) + Math.abs(vesselResidual) > limit) {
      warnings.add(pipe.getName() + ": coupled local mass ledgers need review");
    }
    if (independentBalanceAvailable) {
      double residual = inventory() + exportedMass - startMass - feedMass;
      balance.addProperty("exportedMass_kg", exportedMass);
      balance.addProperty("independentBoundaryResidual_kg", residual);
      if (Math.abs(residual) > limit) {
        warnings.add(pipe.getName() + ": coupled plant mass balance needs review");
      }
    } else {
      balance.add("independentBoundaryResidual_kg", JsonNull.INSTANCE);
      warnings.add(pipe.getName() + ": process subdivision occurred; only the local mass ledgers are available, "
          + "not the independently integrated whole-plant export balance");
    }
    JsonObject data = new JsonObject();
    data.addProperty("pipe", pipe.getName());
    data.addProperty("choke", choke.getName());
    data.addProperty("receiver", receiver.getName());
    data.add("history", history);
    data.add("massBalance", balance);
    data.addProperty("qualification", "Frozen phase transport; total mass only, not component or energy conservation");
    result.add("coupledRiser", data);
  }

  private static DynamicInput.InvalidField invalid(String reason) {
    return new DynamicInput.InvalidField(reason, REMEDIATION);
  }
}
