package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.engineering.designcase.SteadyStateIntake;
import neqsim.process.engineering.model.EngineeringAssetIdentity;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode.Kind;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;

/**
 * Checks strict intake against the public separator models, including failures that can still build partial models.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SteadyStateIntakeTest {
  /**
   * Reads a synthetic producer model.
   *
   * @param name example stem
   * @return detached input
   */
  private JsonObject fixture(String name) {
    try (InputStream input = getClass().getResourceAsStream("/engineering-intake/" + name + ".json");
        Scanner scanner = new Scanner(input, "UTF-8")) {
      return JsonParser.parseString(scanner.useDelimiter("\\A").next()).getAsJsonObject();
    } catch (java.io.IOException ex) {
      throw new IllegalStateException(ex);
    }
  }

  /**
   * Checks a failed release without leaving a process that could be run accidentally.
   *
   * @param result intake result
   * @param message expected diagnostic fragment
   */
  private static void blocked(SimulationResult result, String message) {
    assertFalse(result.isSuccess());
    assertNull(result.getProcessSystem());
    assertTrue(result.getErrors().toString().contains(message), result::toString);
  }

  /**
   * Checks the fixture after a run. The flow floor separates empty phase placeholders from the synthetic product rates.
   * The relative tolerance is the same as the independent product sum.
   *
   * @param prepared original intake result
   * @return verified snapshot
   */
  private static SimulationResult verified(SimulationResult prepared) {
    SimulationResult result = SteadyStateIntake.verifyMaterialBalance(prepared, 1e-8, 1e-6);
    assertTrue(result.isSuccess(), result::toString);
    assertSame(prepared.getProcessSystem(), result.getProcessSystem());
    assertFalse(prepared.getMetadata().has("engineeringMaterialBalance"));
    return result;
  }

  /** Preparation cannot certify a material balance. Verification never runs the model itself. */
  @Test
  void requiresCompletedRunAndValidStudyLimits() {
    SimulationResult result = SteadyStateIntake.prepare(fixture("recycle"));
    blocked(SteadyStateIntake.verifyMaterialBalance(result, 0, 1e-6), "completed, converged");
    assertFalse(result.getProcessSystem().getRunStatus().isCompleted());
    for (double bad : new double[] {-1, Double.NaN, Double.POSITIVE_INFINITY}) {
      blocked(SteadyStateIntake.verifyMaterialBalance(result, bad, 1e-6), "flow floor");
      blocked(SteadyStateIntake.verifyMaterialBalance(result, 0, bad), "mass tolerance");
    }
    blocked(SteadyStateIntake.verifyMaterialBalance(result, 0, 1), "mass tolerance");
    blocked(SteadyStateIntake.verifyMaterialBalance(null, 0, 1e-6), "successful steady intake");
  }

  /** A lone feed may run as a stream calculation but supplies no material train. */
  @Test
  void cannotUseAnIsolatedFeedAsItsOwnProduct() {
    JsonObject model = fixture("three-phase");
    model.getAsJsonArray("process").remove(1);
    SimulationResult result = SteadyStateIntake.prepare(model);
    assertTrue(result.isSuccess(), result::toString);
    result.getProcessSystem().run();
    blocked(SteadyStateIntake.verifyMaterialBalance(result, 1e-8, 1e-6), "feed: fresh feed has no consumer");
  }

  /** Two feeds entering one mixer share a single boundary. The active flow limit is strict. */
  @Test
  void countsBothFeedsOnceAndRejectsStaleStatus() {
    JsonObject model = fixture("three-phase");
    JsonArray units = model.getAsJsonArray("process");
    JsonObject other = units.get(0).getAsJsonObject().deepCopy();
    other.addProperty("name", "second");
    units.add(other);
    units.add(JsonParser.parseString("""
        {"name":"mix","type":"Mixer","inlets":["feed","second"]}
        """));
    units.get(1).getAsJsonObject().addProperty("inlet", "mix.outlet");
    SimulationResult result = SteadyStateIntake.prepare(model);
    ProcessSystem process = result.getProcessSystem();
    process.run();
    JsonArray trains = verified(result).getMetadata().getAsJsonObject("engineeringMaterialBalance")
        .getAsJsonArray("trains");
    assertEquals(1, trains.size());
    JsonObject feeds = trains.get(0).getAsJsonObject().getAsJsonObject("feedsKgPerHour");
    assertEquals(Set.of("feed", "second"), feeds.keySet());
    blocked(SteadyStateIntake.verifyMaterialBalance(result, feeds.get("feed").getAsDouble(), 1e-6),
        "feed: connected flow");
    process.getRunStatus().recordFailure("mix", "Mixer", "synthetic failure");
    blocked(SteadyStateIntake.verifyMaterialBalance(result, 1e-8, 1e-6), "completed, converged");
  }

  /** A converged dry train can leave an unused phase empty but cannot supply a water cooler. */
  @Test
  void distinguishesAbsentWaterFromActiveWaterRoute() {
    JsonObject model = fixture("three-phase");
    JsonObject components = model.getAsJsonObject("fluid").getAsJsonObject("components");
    components.remove("water");
    components.addProperty("methane", 0.8);
    SimulationResult dry = SteadyStateIntake.prepare(model);
    dry.getProcessSystem().run();
    verified(dry);
    model.getAsJsonArray("process").add(JsonParser.parseString("""
        {"name":"waterLine","type":"Cooler","inlet":"V101.waterOut","properties":{"outTemperature":290}}
        """));
    SimulationResult connected = SteadyStateIntake.prepare(model);
    connected.getProcessSystem().run();
    assertTrue(connected.getProcessSystem().getRunStatus().isConverged());
    blocked(SteadyStateIntake.verifyMaterialBalance(connected, 1e-8, 1e-6), "V101.waterOut: connected flow");
  }

  /** Equal and opposite product errors cannot cancel across independent material boundaries. */
  @Test
  void checksIndependentTrainsAndPreservesPreviousSnapshot() {
    JsonObject model = fixture("three-phase");
    JsonArray units = model.getAsJsonArray("process");
    JsonObject other = units.get(0).getAsJsonObject().deepCopy();
    other.addProperty("name", "second");
    units.add(other);
    units.add(JsonParser.parseString("""
        {"name":"V102","type":"ThreePhaseSeparator","inlet":"second"}
        """));
    SimulationResult result = SteadyStateIntake.prepare(model);
    ProcessSystem process = result.getProcessSystem();
    process.run();
    SimulationResult snapshot = verified(result);
    JsonArray trains = snapshot.getMetadata().getAsJsonObject("engineeringMaterialBalance").getAsJsonArray("trains");
    assertEquals(2, trains.size());
    ThreePhaseSeparator first = (ThreePhaseSeparator) process.getUnit("V101");
    ThreePhaseSeparator second = (ThreePhaseSeparator) process.getUnit("V102");
    double rate = first.getGasOutStream().getFlowRate("kg/hr");
    first.getGasOutStream().setFlowRate(rate + 10, "kg/hr");
    second.getGasOutStream().setFlowRate(rate - 10, "kg/hr");
    blocked(SteadyStateIntake.verifyMaterialBalance(result, 1e-8, 1e-6), "external mass residual");
    assertEquals(rate, snapshot.getMetadata().getAsJsonObject("engineeringMaterialBalance").getAsJsonArray("trains")
        .get(0).getAsJsonObject().getAsJsonObject("productsKgPerHour").get("V101.gasOut").getAsDouble(), 1e-9);
  }

  /** The automatic run flag on a producer model must not start a simulation during intake. */
  @Test
  void buildsBeforeRunningAndClosesRecycle() {
    JsonObject model = fixture("recycle");
    SimulationResult result = SteadyStateIntake.prepare(model);
    assertTrue(result.isSuccess(), result::toString);
    assertNull(result.getReportJson());
    assertEquals(fixture("recycle"), model);
    ProcessSystem process = result.getProcessSystem();
    Recycle recycle = (Recycle) process.getUnit("returnGas");
    assertSame(recycle.getOutletStream(), process.getUnit("mix").getInletStreams().get(1));
    process.run();
    assertTrue(recycle.solved());
  }

  /** Perturbs the fresh boundary by one percent, excluding recirculated gas from the external product sum. */
  @Test
  void closesExternalMassAcrossFeedRates() {
    for (String example : new String[] {"three-phase", "recycle"}) {
      JsonObject model = fixture(example);
      JsonArray rate = model.getAsJsonArray("process").get(0).getAsJsonObject().getAsJsonObject("properties")
          .getAsJsonArray("flowRate");
      for (double feed : new double[] {9900, 10000, 10100}) {
        rate.set(0, new JsonPrimitive(feed));
        SimulationResult result = SteadyStateIntake.prepare(model);
        assertTrue(result.isSuccess(), result::toString);
        ProcessSystem process = result.getProcessSystem();
        process.run();
        double products;
        if ("three-phase".equals(example)) {
          ThreePhaseSeparator vessel = (ThreePhaseSeparator) process.getUnit("V101");
          products = vessel.getGasOutStream().getFlowRate("kg/hr") + vessel.getOilOutStream().getFlowRate("kg/hr")
              + vessel.getWaterOutStream().getFlowRate("kg/hr");
        } else {
          assertTrue(((Recycle) process.getUnit("returnGas")).solved());
          products = ((Separator) process.getUnit("HP")).getGasOutStream().getFlowRate("kg/hr")
              + ((Separator) process.getUnit("LP")).getLiquidOutStream().getFlowRate("kg/hr");
        }
        assertEquals(feed, products, feed * 1e-6, example + " at " + feed + " kg/hr");
        JsonObject balance = verified(result).getMetadata().getAsJsonObject("engineeringMaterialBalance");
        assertEquals(1, balance.getAsJsonArray("trains").size());
        JsonObject train = balance.getAsJsonArray("trains").get(0).getAsJsonObject();
        JsonObject inputs = train.getAsJsonObject("feedsKgPerHour");
        assertEquals(1, inputs.size());
        assertEquals(feed, inputs.get("feed").getAsDouble(), 1e-8);
        JsonObject outputs = train.getAsJsonObject("productsKgPerHour");
        if ("three-phase".equals(example)) {
          assertEquals(Set.of("V101.gasOut", "V101.oilOut", "V101.waterOut"), outputs.keySet());
        } else {
          assertEquals(Set.of("HP.gasOut", "LP.liquidOut"), outputs.keySet());
        }
        assertEquals(feed - products, train.get("residualKgPerHour").getAsDouble(), 1e-8);
        assertTrue(train.get("relativeError").getAsDouble() <= 1e-6);
      }
    }
  }

  /** Checks the exact stream consumed at each port. Three-phase oil cannot be silently replaced by gas. */
  @Test
  void requiresExplicitPhaseAndChecksPhysicalIdentity() {
    JsonObject model = fixture("three-phase");
    JsonArray units = model.getAsJsonArray("process");
    for (String port : new String[] {"gasOut", "oilOut", "waterOut"}) {
      JsonObject heater = JsonParser.parseString("{\"type\":\"Heater\",\"properties\":{\"outTemperature\":315}}")
          .getAsJsonObject();
      heater.addProperty("name", port);
      heater.addProperty("inlet", "V101." + port);
      units.add(heater);
    }
    SimulationResult result = SteadyStateIntake.prepare(model);
    assertTrue(result.isSuccess(), result::toString);
    ProcessSystem process = result.getProcessSystem();
    ThreePhaseSeparator vessel = (ThreePhaseSeparator) process.getUnit("V101");
    assertSame(vessel.getGasOutStream(), process.getUnit("gasOut").getInletStreams().get(0));
    assertSame(vessel.getOilOutStream(), process.getUnit("oilOut").getInletStreams().get(0));
    assertSame(vessel.getWaterOutStream(), process.getUnit("waterOut").getInletStreams().get(0));
    process.run();
    JsonObject balance = verified(result).getMetadata().getAsJsonObject("engineeringMaterialBalance");
    JsonObject train = balance.getAsJsonArray("trains").get(0).getAsJsonObject();
    assertEquals(Set.of("gasOut.outlet", "oilOut.outlet", "waterOut.outlet"),
        train.getAsJsonObject("productsKgPerHour").keySet());
    for (String bad : new String[] {"V101", "V101.liquidOut", "V101.typo", "V101.gasOut"}) {
      units.get(3).getAsJsonObject().addProperty("inlet", bad);
      blocked(SteadyStateIntake.prepare(model), bad);
    }
  }

  /** A positive absolute setpoint can still demand the wrong direction of work. */
  @Test
  void rejectsPressureGainAcrossValveAndLossAcrossCompressor() {
    JsonObject model = fixture("recycle");
    JsonArray train = model.getAsJsonArray("process");
    JsonObject valve = train.get(3).getAsJsonObject().getAsJsonObject("properties");
    valve.add("outletPressure", JsonParser.parseString("[4.01,\"MPa\"]"));
    blocked(SteadyStateIntake.prepare(model), "letdown: valve");
    valve.addProperty("outletPressure", 10);
    JsonObject compressor = train.get(5).getAsJsonObject().getAsJsonObject("properties");
    compressor.add("outletPressure", JsonParser.parseString("[999,\"kPa\"]"));
    SimulationResult conflict = SteadyStateIntake.prepare(model);
    blocked(conflict, "boost: compressor");
    blocked(conflict, "letdown: valve");
  }

  /** Equal mixed-unit setpoints are allowed at zero head. A real reversal must still be detected. */
  @Test
  void distinguishesRoundOffFromReversedHead() {
    JsonObject model = fixture("recycle");
    JsonArray train = model.getAsJsonArray("process");
    JsonObject valve = train.get(3).getAsJsonObject().getAsJsonObject("properties");
    valve.add("outletPressure", JsonParser.parseString("[4000,\"kPa\"]"));
    SimulationResult equal = SteadyStateIntake.prepare(model);
    assertTrue(equal.isSuccess(), equal::toString);
    valve.addProperty("outletPressure", 40.000001);
    blocked(SteadyStateIntake.prepare(model), "letdown: valve");
  }

  /** A differential specification consumes the available absolute pressure. The outlet must remain positive. */
  @Test
  void checksDifferentialPressureAndRunsValidCase() {
    JsonObject model = fixture("recycle");
    JsonObject valve = model.getAsJsonArray("process").get(3).getAsJsonObject().getAsJsonObject("properties");
    valve.remove("outletPressure");
    for (String drop : new String[] {"[4,\"MPa\"]", "[4100,\"kPa\"]"}) {
      valve.add("deltaPressure", JsonParser.parseString(drop));
      blocked(SteadyStateIntake.prepare(model), "letdown: nonpositive outlet");
    }
    valve.add("deltaPressure", JsonParser.parseString("[3000,\"kPa\"]"));
    JsonObject original = model.deepCopy();
    SimulationResult result = SteadyStateIntake.prepare(model);
    assertTrue(result.isSuccess(), result::toString);
    assertNull(result.getReportJson());
    assertEquals(original, model);
    ProcessSystem process = result.getProcessSystem();
    process.run();
    assertTrue(((Recycle) process.getUnit("returnGas")).solved());
    // Both active inlets are at 40 bara. The 3000 kPa drop leaves 10 bara at the LP separator.
    assertEquals(10.0, process.getUnit("LP").getInletStreams().get(0).getPressure("bara"), 1e-9);
  }

  /** Propagate the specified return through the cooler and mixer independently of the tear seed. */
  @Test
  void usesReturnPressureAndLowestActiveMixerInlet() {
    JsonObject model = fixture("recycle");
    JsonArray train = model.getAsJsonArray("process");
    JsonObject tear = train.get(8).getAsJsonObject().getAsJsonObject("properties");
    tear.addProperty("pressure", 2);
    SimulationResult prepared = SteadyStateIntake.prepare(model);
    assertTrue(prepared.isSuccess(), prepared::toString);
    tear.addProperty("pressure", 50);
    train.get(5).getAsJsonObject().getAsJsonObject("properties").addProperty("outletPressure", 30);
    JsonObject valve = train.get(3).getAsJsonObject().getAsJsonObject("properties");
    valve.addProperty("outletPressure", 35);
    blocked(SteadyStateIntake.prepare(model), "letdown: valve");
    valve.addProperty("outletPressure", 25);
    prepared = SteadyStateIntake.prepare(model);
    assertTrue(prepared.isSuccess(), prepared::toString);
  }

  /** A tear guess cannot fix the pressure in a loop of passive operations and a specified loss. */
  @Test
  void requiresAnIndependentPressureInTheRecycle() {
    JsonObject model = fixture("recycle");
    JsonArray train = model.getAsJsonArray("process");
    JsonObject valve = train.get(3).getAsJsonObject().getAsJsonObject("properties");
    valve.remove("outletPressure");
    valve.add("deltaPressure", JsonParser.parseString("[30,\"bar\"]"));
    JsonObject heater = train.get(5).getAsJsonObject();
    heater.addProperty("type", "Heater");
    heater.add("properties", JsonParser.parseString("{\"outTemperature\":320}"));
    blocked(SteadyStateIntake.prepare(model), "unresolved pressure");
  }

  /** A lower second feed bounds the mixed pressure even when listed after the high-pressure feed. */
  @Test
  void followsNamedFluidsAndStreamOverrides() {
    JsonObject model = fixture("recycle");
    JsonArray train = model.getAsJsonArray("process");
    JsonObject low = train.get(0).getAsJsonObject().deepCopy();
    low.addProperty("name", "low");
    low.addProperty("fluidRef", "lowFluid");
    JsonObject named = new JsonObject();
    JsonObject fluid = model.getAsJsonObject("fluid").deepCopy();
    fluid.add("pressure", JsonParser.parseString("[0.9,\"MPa\"]"));
    named.add("lowFluid", fluid);
    model.add("fluids", named);
    train.add(low);
    train.get(1).getAsJsonObject().getAsJsonArray("inlets").add("low");
    blocked(SteadyStateIntake.prepare(model), "letdown: valve");
    low.getAsJsonObject("properties").add("pressure", JsonParser.parseString("[1100,\"kPa\"]"));
    SimulationResult prepared = SteadyStateIntake.prepare(model);
    assertTrue(prepared.isSuccess(), prepared::toString);
  }

  /** Exercises dropped inlet, disconnected tear, competing pressure targets and an uncut cycle. */
  @Test
  void rejectsPartialAndUnderspecifiedTrains() {
    JsonObject model = fixture("recycle");
    JsonArray units = model.getAsJsonArray("process");
    JsonArray mix = units.get(1).getAsJsonObject().getAsJsonArray("inlets");
    mix.add("missing");
    blocked(SteadyStateIntake.prepare(model), "missing");
    mix.remove(2);
    units.get(3).getAsJsonObject().getAsJsonObject("properties").addProperty("deltaPressure", 2);
    blocked(SteadyStateIntake.prepare(model), "letdown");
    units.get(3).getAsJsonObject().getAsJsonObject("properties").remove("deltaPressure");
    mix.remove(1);
    mix.add("HP.gasOut");
    blocked(SteadyStateIntake.prepare(model), "Uncut material cycle");
    model = fixture("recycle");
    model.getAsJsonArray("process").get(5).getAsJsonObject().getAsJsonObject("properties").remove("outletPressure");
    blocked(SteadyStateIntake.prepare(model), "boost.outletPressure");
  }

  /** Requires complete, portable boundary data rather than relying on builder defaults. */
  @Test
  void rejectsMissingFeedConditionsAndUnportableSources() {
    for (String key : new String[] {"temperature", "pressure", "components", "mixingRule"}) {
      JsonObject model = fixture("three-phase");
      model.getAsJsonObject("fluid").remove(key);
      blocked(SteadyStateIntake.prepare(model), key.equals("components") ? "composition" : key);
    }
    JsonObject model = fixture("three-phase");
    model.add("fluids", JsonParser.parseString("{\"unused\":{\"e300FilePath\":\"unused.e300\"}}"));
    blocked(SteadyStateIntake.prepare(model), "unused");
    model = fixture("three-phase");
    model.getAsJsonArray("process").get(0).getAsJsonObject().remove("properties");
    blocked(SteadyStateIntake.prepare(model), "flowRate");
  }

  /** Prevents silent defaults and ignored fluid properties in the restricted feed profile. */
  @Test
  void rejectsImplicitFluidDefaults() {
    JsonObject model = fixture("three-phase");
    JsonObject fluid = model.getAsJsonObject("fluid");
    fluid.addProperty("mixingRule", " ");
    blocked(SteadyStateIntake.prepare(model), "mixingRule");
    fluid.addProperty("mixingRule", "classic");
    fluid.addProperty("multiPhaseCheck", "yes");
    blocked(SteadyStateIntake.prepare(model), "multiPhaseCheck");
    fluid.addProperty("multiPhaseCheck", true);
    fluid.add("characterizedComponents", new JsonArray());
    blocked(SteadyStateIntake.prepare(model), "characterizedComponents");
  }

  /**
   * Routes the entire mixer discharge back to its own tear. Keep an absolute compressor target so that the loop is
   * fully specified in pressure even though the material balance has no solution.
   *
   * @return synthetic total return with positive fresh feed
   */
  private JsonObject totalReturn() {
    JsonObject model = fixture("recycle");
    JsonArray units = model.getAsJsonArray("process");
    units.remove(4); // LP
    units.remove(3); // letdown
    units.remove(2); // HP
    JsonObject compressor = units.get(2).getAsJsonObject();
    compressor.addProperty("inlet", "mix.outlet");
    compressor.getAsJsonObject("properties").addProperty("outletPressure", 45);
    return model;
  }

  /** The tear flow is an initial guess, never a product that balances the fresh feed. */
  @Test
  void rejectsTotalReturnWithPressureTarget() {
    JsonObject model = totalReturn();
    blocked(SteadyStateIntake.prepare(model), "returnGas: no path to a material outlet");
    assertEquals(totalReturn(), model);
  }

  /** A valid product on another feed cannot drain a separate loop. */
  @Test
  void rejectsTotalReturnBesideIndependentTrain() {
    JsonObject model = totalReturn();
    JsonArray units = model.getAsJsonArray("process");
    JsonObject other = units.get(0).getAsJsonObject().deepCopy();
    other.addProperty("name", "other");
    units.add(other);
    units.add(JsonParser.parseString("""
        {"name":"product","type":"Separator","inlet":"other"}
        """));
    blocked(SteadyStateIntake.prepare(model), "returnGas: no path to a material outlet");
  }

  /** The fresh separator can export gas while its liquid feeds a trapped return downstream. */
  @Test
  void rejectsTrappedBranchAfterUpstreamProduct() {
    JsonObject model = totalReturn();
    JsonArray units = model.getAsJsonArray("process");
    units.get(1).getAsJsonObject().getAsJsonArray("inlets").set(0, new JsonPrimitive("split.liquidOut"));
    units.add(JsonParser.parseString("""
        {"name":"split","type":"Separator","inlet":"feed"}
        """));
    blocked(SteadyStateIntake.prepare(model), "returnGas: no path to a material outlet");
  }

  /** A separator only provides an external product if at least one phase actually leaves the loop. */
  @Test
  void distinguishesFreePhaseFromRecombinedProducts() {
    for (String type : new String[] {"Separator", "ThreePhaseSeparator"}) {
      JsonObject model = totalReturn();
      JsonArray units = model.getAsJsonArray("process");
      JsonObject split = JsonParser.parseString("""
          {"name":"split","type":"Separator","inlet":"mix.outlet"}
          """).getAsJsonObject();
      split.addProperty("type", type);
      units.add(split);
      JsonObject boost = units.get(2).getAsJsonObject();
      boost.addProperty("inlet", "split.gasOut");
      SimulationResult open = SteadyStateIntake.prepare(model);
      assertTrue(open.isSuccess(), open::toString);

      JsonObject combine = JsonParser.parseString("""
          {"name":"combine","type":"Mixer","inlets":["split.gasOut","split.liquidOut"]}
          """).getAsJsonObject();
      if ("ThreePhaseSeparator".equals(type)) {
        combine.getAsJsonArray("inlets").set(1, new JsonPrimitive("split.oilOut"));
        combine.getAsJsonArray("inlets").add("split.waterOut");
      }
      units.add(combine);
      boost.addProperty("inlet", "combine.outlet");
      blocked(SteadyStateIntake.prepare(model), "returnGas: no path to a material outlet");
    }
  }

  /** Rejects a recycle with a disconnected seed and a second consumer of the same material stream. */
  @Test
  void rejectsOpenReturnsAndDuplicatedMaterial() {
    JsonObject model = fixture("recycle");
    JsonArray units = model.getAsJsonArray("process");
    units.get(1).getAsJsonObject().add("inlets", JsonParser.parseString("[\"feed\",\"spare\"]"));
    JsonObject spare = units.get(0).getAsJsonObject().deepCopy();
    spare.addProperty("name", "spare");
    units.add(spare);
    blocked(SteadyStateIntake.prepare(model), "open return");
    units.remove(units.size() - 1);
    units.get(1).getAsJsonObject().add("inlets", JsonParser.parseString("[\"feed\",\"feed\"]"));
    blocked(SteadyStateIntake.prepare(model), "multiple consumers");
    units.get(1).getAsJsonObject().add("inlets", JsonParser.parseString("[\"feed\",\"tear\",\"returnGas.outlet\"]"));
    blocked(SteadyStateIntake.prepare(model), "already consumed");
  }

  /** Rejects malformed solver settings, competing thermal targets and objects outside the qualified scope. */
  @Test
  void rejectsUnverifiedSpecifications() {
    JsonObject model = fixture("recycle");
    JsonArray units = model.getAsJsonArray("process");
    JsonObject solver = units.get(7).getAsJsonObject().getAsJsonObject("properties");
    solver.addProperty("maxIterations", 1.5);
    blocked(SteadyStateIntake.prepare(model), "iteration limit");
    solver.remove("maxIterations");
    units.get(6).getAsJsonObject().getAsJsonObject("properties").addProperty("duty", 1200);
    blocked(SteadyStateIntake.prepare(model), "duty");
    model = fixture("three-phase");
    model.addProperty("unrecognizedOption", true);
    blocked(SteadyStateIntake.prepare(model), "unrecognizedOption");
    model.remove("unrecognizedOption");
    model.getAsJsonArray("process").get(1).getAsJsonObject().addProperty("type", "UnknownEquipment");
    blocked(SteadyStateIntake.prepare(model), "UnknownEquipment");
  }

  /** An instrument without a register identity must not disappear or inherit a same-named runtime binding. */
  @Test
  void blocksUnregisteredInstrumentsAndUnusedFeeds() {
    JsonObject model = fixture("recycle");
    EngineeringCaseSheet sheet = new EngineeringCaseSheet(fixture("turndown.sheet"));
    EngineeringGraph graph = new EngineeringGraph("demo", "01");
    graph.addNode(new neqsim.process.engineering.model.EngineeringNode("HP", Kind.INSTRUMENT, "HP", "Gauge"));
    blocked(SteadyStateIntake.prepare(model, sheet, graph, Collections.emptyMap()), "missing register identity");
    JsonObject orphan = model.getAsJsonArray("process").get(0).getAsJsonObject().deepCopy();
    orphan.addProperty("name", "orphan");
    model.getAsJsonArray("process").add(orphan);
    blocked(SteadyStateIntake.prepare(model), "unused fresh feed");
  }

  /** Resolves explicit cross-sheet mappings and retains instruments omitted from steady material flow. */
  @Test
  void verifiesMergedRegisterLinksAndDocumentsExclusions() {
    EngineeringCaseSheet sheet = new EngineeringCaseSheet(fixture("turndown.sheet"));
    JsonObject model = fixture("recycle");
    EngineeringAssetIdentity vessel = new EngineeringAssetIdentity("demo", "1").addOccurrence("A", "01", "v1")
        .addOccurrence("B", "03", "v2").bind(sheet.getCaseId(), "HP");
    EngineeringAssetIdentity valve = new EngineeringAssetIdentity("demo", "2").addOccurrence("B", "03", "v3")
        .bind(sheet.getCaseId(), "letdown");
    EngineeringAssetIdentity indicator = new EngineeringAssetIdentity("demo", "3").addOccurrence("B", "03", "p1");
    EngineeringGraph graph = new EngineeringGraph("demo", "03").addNode(vessel.toNode(Kind.EQUIPMENT, "V-1", "Vessel"))
        .addNode(valve.toNode(Kind.EQUIPMENT, "PV-1", "Valve"))
        .addNode(indicator.toNode(Kind.INSTRUMENT, "PI-1", "Indicator")).addEdge(new EngineeringEdge("line",
            vessel.getNodeId(), valve.getNodeId(), EngineeringEdge.Kind.CONNECTS_TO, "MATERIAL:liquidOut:inlet"));
    blocked(SteadyStateIntake.prepare(model, sheet, graph, Collections.emptyMap()), "omission");
    String reason = "Indicator only, no steady flow";
    Map<String, String> exclusions = Collections.singletonMap(indicator.getNodeId(), reason);
    SimulationResult result = SteadyStateIntake.prepare(model, sheet, graph, exclusions);
    assertTrue(result.isSuccess(), result::toString);
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    assertEquals(reason, evidence.getAsJsonObject("omissions").get(indicator.getNodeId()).getAsString());
    assertEquals(2, evidence.getAsJsonObject("bindings").size());
    assertEquals(sheet.toJsonObject(), evidence.get("sheet"));
    result.getProcessSystem().run();
    assertEquals(evidence, verified(result).getMetadata().get("engineeringIntake"));
    graph.addEdge(new EngineeringEdge("mismatch", vessel.getNodeId(), valve.getNodeId(),
        EngineeringEdge.Kind.CONNECTS_TO, "MATERIAL:gasOut:inlet"));
    blocked(SteadyStateIntake.prepare(model, sheet, graph, exclusions), "mismatch");
    assertEquals(fixture("recycle"), model);
  }
}
