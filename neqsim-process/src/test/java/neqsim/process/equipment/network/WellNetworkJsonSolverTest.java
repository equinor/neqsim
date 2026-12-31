package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for solving a well and flowline network from one JSON definition.
 *
 * <p>
 * The network is synthetic: two wells on one template, a flowline and a riser to a fixed-pressure host. The tests check
 * the JSON contract, agreement with the same network built through the Java builder and the reported well states.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class WellNetworkJsonSolverTest {
  /**
   * Create the JSON definition of the test network.
   *
   * @param secondReservoirPressureBara reservoir pressure of the second well in bara
   * @param secondChokeOpeningPercent choke opening of the second well in percent
   * @return definition as a JSON object
   */
  private JsonObject definition(double secondReservoirPressureBara, double secondChokeOpeningPercent) {
    String json = "{'name':'two well template','fluid':{'model':'SRK','temperature_C':80.0,'pressure_bara':250.0,"
        + "'components':{'methane':0.45,'propane':0.10,'n-heptane':0.20,'nC10':0.25}},"
        + "'settings':{'tolerance_Pa':10.0,'maxIterations':60},'nodes':["
        + "{'name':'W1_res','type':'source','pressure_bara':260.0,'elevation_m':-2850.0},"
        + "{'name':'W1_bh','type':'junction','elevation_m':-2850.0},"
        + "{'name':'W1_wh','type':'junction','elevation_m':-350.0},"
        + "{'name':'W2_res','type':'source','pressure_bara':" + secondReservoirPressureBara + ",'elevation_m':-2850.0},"
        + "{'name':'W2_bh','type':'junction','elevation_m':-2850.0},"
        + "{'name':'W2_wh','type':'junction','elevation_m':-350.0},"
        + "{'name':'template','type':'junction','elevation_m':-350.0},"
        + "{'name':'riser base','type':'junction','elevation_m':-345.0},"
        + "{'name':'host','type':'sink','pressure_bara':30.0,'elevation_m':25.0}],'elements':["
        + "{'name':'W1_ipr','type':'wellIPR','from':'W1_res','to':'W1_bh','productivityIndex_kg_s_bar':1.2},"
        + "{'name':'W1_tubing','type':'tubing','from':'W1_bh','to':'W1_wh','length_m':2800.0,'diameter_m':0.124,"
        + "'inclination_deg':63.0}," + "{'name':'W1_choke','type':'choke','from':'W1_wh','to':'template','kv':120.0},"
        + "{'name':'W2_ipr','type':'wellIPR','from':'W2_res','to':'W2_bh','productivityIndex_kg_s_bar':0.6},"
        + "{'name':'W2_tubing','type':'tubing','from':'W2_bh','to':'W2_wh','length_m':2800.0,'diameter_m':0.124,"
        + "'inclination_deg':63.0},"
        + "{'name':'W2_choke','type':'choke','from':'W2_wh','to':'template','kv':120.0,'opening_percent':"
        + secondChokeOpeningPercent + "},"
        + "{'name':'flowline','type':'pipe','from':'template','to':'riser base','length_m':8000.0,"
        + "'diameter_m':0.2032,'hydraulicModel':'DARCY_WEISBACH'},"
        + "{'name':'riser','type':'pipe','from':'riser base','to':'host','length_m':500.0,'diameter_m':0.2032,"
        + "'hydraulicModel':'DARCY_WEISBACH'}]}";
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /**
   * Find a named entry in a result array.
   *
   * @param array result array of objects with a {@code name}
   * @param name entry name
   * @return matching entry
   */
  private JsonObject named(JsonArray array, String name) {
    for (int i = 0; i < array.size(); i++) {
      JsonObject entry = array.get(i).getAsJsonObject();
      if (name.equals(entry.get("name").getAsString())) {
        return entry;
      }
    }
    throw new AssertionError("No entry named " + name);
  }

  /** The JSON result must match the same network solved through the Java builder. */
  @Test
  void solvesDefinitionAndMatchesJavaBuilder() {
    JsonObject definition = definition(255.0, 100.0);
    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(definition.toString())).getAsJsonObject();

    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertTrue(result.get("converged").getAsBoolean());
    assertEquals(80.0, result.get("fluidTemplateTemperature_C").getAsDouble(), 1e-8);
    assertTrue(result.get("iterations").getAsInt() <= 40);
    assertEquals(0.0, result.get("massBalanceError").getAsDouble(), 1.0e-9);

    LoopedPipeNetwork reference = WellNetworkJsonSolver.build(definition);
    reference.run();
    JsonArray elements = result.getAsJsonArray("elements");
    JsonArray nodes = result.getAsJsonArray("nodes");
    assertEquals(8, elements.size());
    assertEquals(9, nodes.size());
    for (String name : reference.getPipeNames()) {
      assertEquals(reference.getPipe(name).getFlowRate(), named(elements, name).get("flow_kg_s").getAsDouble(), 1.0e-9,
          name);
    }
    double firstRate = named(elements, "W1_ipr").get("flow_kg_s").getAsDouble();
    double secondRate = named(elements, "W2_ipr").get("flow_kg_s").getAsDouble();
    assertEquals("FLOWING", named(elements, "W1_ipr").get("status").getAsString());
    assertEquals(firstRate + secondRate, result.get("totalWellRate_kg_s").getAsDouble(), 1.0e-9);
    assertEquals(firstRate + secondRate, named(elements, "riser").get("flow_kg_s").getAsDouble(), 1.0e-6);
    assertEquals(30.0, named(nodes, "host").get("pressure_bara").getAsDouble(), 1.0e-12);
    assertEquals(260.0 - firstRate / 1.2, named(nodes, "W1_bh").get("pressure_bara").getAsDouble(), 1.0e-3);
  }

  /** Cross-flow and a shut-in well must be reported as such, not as a failed calculation. */
  @Test
  void reportsCrossFlowAndShutInWells() {
    // At 80 C the column in the tubing is light: 190 bara still produces 10 kg/s, and cross-flow starts near 160 bara.
    JsonObject crossFlow = JsonParser.parseString(WellNetworkJsonSolver.solve(definition(150.0, 100.0).toString()))
        .getAsJsonObject();
    assertEquals("success", crossFlow.get("status").getAsString(), crossFlow.toString());
    JsonObject weakWell = named(crossFlow.getAsJsonArray("elements"), "W2_ipr");
    assertEquals("CROSS_FLOW", weakWell.get("status").getAsString());
    assertTrue(weakWell.get("flow_kg_s").getAsDouble() < 0.0);
    assertTrue(crossFlow.getAsJsonArray("warnings").toString().contains("cross-flow"));

    JsonObject shutIn = JsonParser.parseString(WellNetworkJsonSolver.solve(definition(190.0, 0.0).toString()))
        .getAsJsonObject();
    assertEquals("success", shutIn.get("status").getAsString(), shutIn.toString());
    assertEquals("CLOSED", named(shutIn.getAsJsonArray("elements"), "W2_choke").get("status").getAsString());
    assertEquals("NO_FLOW", named(shutIn.getAsJsonArray("elements"), "W2_ipr").get("status").getAsString());
    assertEquals(190.0, named(shutIn.getAsJsonArray("nodes"), "W2_bh").get("pressure_bara").getAsDouble(), 1.0e-3);
    assertFalse(shutIn.getAsJsonArray("warnings").toString().contains("cross-flow"));
  }

  /** A faulty definition must return a readable error instead of throwing. */
  @Test
  void returnsErrorsForFaultyDefinitions() {
    JsonObject notJson = JsonParser.parseString(WellNetworkJsonSolver.solve("not json")).getAsJsonObject();
    assertEquals("error", notJson.get("status").getAsString());
    assertEquals("INVALID_JSON", notJson.get("code").getAsString());

    JsonObject missingFluid = JsonParser.parseString(WellNetworkJsonSolver.solve("{\"nodes\":[],\"elements\":[]}"))
        .getAsJsonObject();
    assertEquals("INVALID_DEFINITION", missingFluid.get("code").getAsString());
    assertTrue(missingFluid.get("message").getAsString().contains("fluid"));

    JsonObject definition = definition(255.0, 100.0);
    definition.getAsJsonArray("elements").get(0).getAsJsonObject().addProperty("type", "pump");
    JsonObject badType = JsonParser.parseString(WellNetworkJsonSolver.solve(definition.toString())).getAsJsonObject();
    assertEquals("INVALID_DEFINITION", badType.get("code").getAsString());
    assertTrue(badType.get("message").getAsString().contains("wellIPR, tubing, choke or pipe"));
  }

  /** Invalid numerical inputs fail before a solve and produce a standard JSON diagnostic. */
  @Test
  void rejectsNonFiniteInputsAndInvalidCounts() {
    for (String settings : new String[] {"{\"tolerance_Pa\":1e309}", "{\"tolerance_Pa\":0}", "{\"maxIterations\":0.9}",
        "{\"maxIterations\":2147483648}"}) {
      JsonObject input = definition(255.0, 100.0);
      JsonObject invalidSettings = JsonParser.parseString(settings).getAsJsonObject();
      input.add("settings", invalidSettings);
      JsonObject response = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
      assertEquals("INVALID_DEFINITION", response.get("code").getAsString());
      assertTrue(response.get("message").getAsString().contains(invalidSettings.keySet().iterator().next()));
    }

    JsonObject input = definition(255.0, 100.0);
    input.getAsJsonArray("nodes").get(0).getAsJsonObject().add("pressure_bara", JsonParser.parseString("1e309"));
    JsonObject response = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
    assertEquals("INVALID_DEFINITION", response.get("code").getAsString());
    assertTrue(response.get("message").getAsString().contains("pressure_bara"));

    input = definition(255.0, 100.0);
    JsonArray elements = input.getAsJsonArray("elements");
    elements.get(elements.size() - 1).getAsJsonObject().addProperty("segments", 1.5);
    response = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
    assertEquals("INVALID_DEFINITION", response.get("code").getAsString());
    assertTrue(response.get("message").getAsString().contains("segments"));
  }

  /** A repeated identifier must fail before one branch replaces another or its production is counted twice. */
  @Test
  void rejectsDuplicateNodeAndElementNames() {
    for (String collection : new String[] {"nodes", "elements"}) {
      JsonObject input = definition(255.0, 100.0);
      JsonArray items = input.getAsJsonArray(collection);
      JsonObject first = items.get(0).getAsJsonObject();
      items.add(first.deepCopy());
      JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
      assertEquals("error", result.get("status").getAsString(), collection);
      assertEquals("INVALID_DEFINITION", result.get("code").getAsString());
      assertTrue(result.get("message").getAsString().contains(first.get("name").getAsString()));
    }
  }

  /** Distinguish preflight, exhausted iteration budgets and cooperative timeouts. */
  @Test
  void reportsThermalCostAndSolverLimits() {
    JsonObject network = definition(250, 100);
    JsonObject settings = network.getAsJsonObject("settings");
    settings.addProperty("maxIterations", 1);
    JsonObject residual = JsonParser.parseString(WellNetworkJsonSolver.solve(network.toString())).getAsJsonObject();
    assertEquals("NETWORK_NOT_CONVERGED", residual.get("code").getAsString());
    assertTrue(residual.has("largestHeadResidualElement"));
    settings.addProperty("thermal", true);
    settings.addProperty("maxIterations", 60);
    settings.addProperty("timeout_ms", 1);
    JsonObject failure = JsonParser.parseString(WellNetworkJsonSolver.solve(network.toString())).getAsJsonObject();
    assertEquals("NETWORK_TIMEOUT", failure.get("code").getAsString());
    settings.addProperty("timeout_ms", 0);
    assertTrue(WellNetworkJsonSolver.solve(network.toString()).contains("INVALID_DEFINITION"));
  }

  /**
   * Create a thermal Beggs-Brill gathering network with one fluid per well.
   *
   * @return definition as a JSON object
   */
  private JsonObject mixedWaterCutDefinition() {
    JsonObject network = definition(255.0, 100.0);
    network.add("fluids", JsonParser.parseString(
        "{'dry':{'temperature_C':80,'pressure_bara':250,'components':{'methane':0.45,'propane':0.10,'n-heptane':0.20,"
            + "'nC10':0.25,'water':0.05}},'wet':{'temperature_C':85,'pressure_bara':250,'components':{'methane':0.35,"
            + "'propane':0.08,'n-heptane':0.16,'nC10':0.20,'water':0.60}}}"));
    network.getAsJsonObject("fluid").getAsJsonObject("components").addProperty("water", 0.05);
    network.getAsJsonArray("nodes").get(0).getAsJsonObject().addProperty("fluid", "dry");
    network.getAsJsonArray("nodes").get(3).getAsJsonObject().addProperty("fluid", "wet");
    for (int i = 6; i <= 7; i++) {
      JsonObject line = network.getAsJsonArray("elements").get(i).getAsJsonObject();
      line.addProperty("hydraulicModel", "BEGGS_BRILL");
      line.addProperty("segments", 5);
      line.addProperty("heatTransferCoefficient_W_m2K", 5.0);
      line.addProperty("ambientTemperature_C", 4.0);
    }
    JsonObject settings = network.getAsJsonObject("settings");
    settings.addProperty("thermal", true);
    settings.addProperty("tolerance_Pa", 200.0);
    return network;
  }

  /** Coupling settings reach the outer loop, and the reply shows which loop stopped the calculation. */
  @Tag("slow")
  @Test
  void couplingSettingsControlAndExplainTheOuterLoop() {
    JsonObject network = mixedWaterCutDefinition();
    JsonObject settings = network.getAsJsonObject("settings");
    settings.addProperty("couplingMaxIterations", 4);
    JsonObject strict = JsonParser.parseString(WellNetworkJsonSolver.solve(network.toString())).getAsJsonObject();
    assertEquals("not_converged", strict.get("status").getAsString(), strict::toString);
    JsonObject coupling = strict.getAsJsonObject("coupling");
    assertEquals(4, coupling.get("outerIterations").getAsInt());
    assertEquals(4, coupling.get("couplingMaxIterations").getAsInt());
    assertEquals(1.0e-6, coupling.get("couplingFlowTolerance_kg_s").getAsDouble(), 0.0);
    assertEquals(10.0, coupling.get("couplingPressureTolerance_Pa").getAsDouble(), 0.0);
    assertTrue(coupling.get("flowResidual_kg_s").getAsDouble() > 1.0e-6);
    assertTrue(coupling.getAsJsonArray("unmetCriteria").toString().contains("couplingFlow"), strict::toString);
    assertFalse(coupling.getAsJsonArray("unmetCriteria").toString().contains("hydraulic"), strict::toString);

    settings.addProperty("couplingMaxIterations", 20);
    settings.addProperty("couplingFlowTolerance_kg_s", 0.02);
    settings.addProperty("couplingPressureTolerance_Pa", 2000.0);
    JsonObject relaxed = JsonParser.parseString(WellNetworkJsonSolver.solve(network.toString())).getAsJsonObject();
    assertEquals("success", relaxed.get("status").getAsString(), relaxed::toString);
    coupling = relaxed.getAsJsonObject("coupling");
    assertEquals(0, coupling.getAsJsonArray("unmetCriteria").size());
    assertTrue(coupling.get("flowResidual_kg_s").getAsDouble() <= 0.02);
    assertTrue(coupling.get("pressureResidual_Pa").getAsDouble() <= 2000.0);
    assertEquals(named(relaxed.getAsJsonArray("elements"), "flowline").get("flow_kg_s").getAsDouble(),
        named(relaxed.getAsJsonArray("elements"), "W1_tubing").get("flow_kg_s").getAsDouble()
            + named(relaxed.getAsJsonArray("elements"), "W2_tubing").get("flow_kg_s").getAsDouble(),
        1.0e-2);
  }

  /** Invalid coupling settings fail before the solve and name the field. */
  @Test
  void rejectsInvalidCouplingSettings() {
    for (String settings : new String[] {"{\"couplingFlowTolerance_kg_s\":0}", "{\"couplingPressureTolerance_Pa\":-1}",
        "{\"couplingPressureTolerance_Pa\":1e309}", "{\"couplingMaxIterations\":0}"}) {
      JsonObject input = definition(255.0, 100.0);
      JsonObject invalid = JsonParser.parseString(settings).getAsJsonObject();
      input.add("settings", invalid);
      JsonObject response = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
      assertEquals("INVALID_DEFINITION", response.get("code").getAsString());
      assertTrue(response.get("message").getAsString().contains(invalid.keySet().iterator().next()));
    }
  }

  /** Reuse one thermal network sink as a topside process feed. */
  @Test
  void exportThermalSink() {
    JsonObject input = JsonParser
        .parseString("{'exportArrivals':true,'fluid':{'components':{'methane':1}},"
            + "'nodes':[{'name':'well','type':'source','pressure_bara':65,'temperature_C':45},"
            + "{'name':'T','type':'template'},{'name':'host','type':'sink','pressure_bara':60}],"
            + "'elements':[{'name':'a','type':'pipe','from':'well','to':'T','length_m':2000,'diameter_m':0.15},"
            + "{'name':'b','type':'pipe','from':'T','to':'host','length_m':2000,'diameter_m':0.15,'hydrate_C':12}]}")
        .getAsJsonObject();
    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    long total = result.get("totalHydraulicIterations").getAsLong();
    assertTrue(total >= result.get("iterations").getAsLong() && total > 0);
    assertEquals(result.get("computationTime_ms").getAsDouble(), total * result.get("msPerIteration").getAsDouble(),
        1e-6);
    JsonObject line = named(result.getAsJsonArray("elements"), "b");
    assertTrue(line.has("hydrateEndpointMargin_C"));
    JsonObject host = named(result.getAsJsonArray("nodes"), "host");
    assertTrue(host.has("arrivalProcess"), result::toString);
    JsonObject process = host.getAsJsonObject("arrivalProcess");
    assertEquals(60, process.getAsJsonObject("fluid").get("pressure").getAsDouble(), 1e-6);
    assertEquals(line.get("flow_kg_s").getAsDouble() * 3600, process.getAsJsonArray("process").get(0).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonArray("flowRate").get(0).getAsDouble(), 1e-4);
  }

  /**
   * Create one oil well on a thermal flowline, with petroleum cuts in the network fluid.
   *
   * @return definition as a JSON object
   */
  private static JsonObject oilWithCuts() {
    return JsonParser
        .parseString("{'exportArrivals':true,'fluid':{'model':'SRK','temperature_C':80,"
            + "'pressure_bara':150,'components':{'methane':0.45,'propane':0.10},'tbpFractions':["
            + "{'name':'C7','moleFraction':0.20,'molarMass_kg_mol':0.100,'density_g_cm3':0.74},"
            + "{'name':'C15+','moleFraction':0.25,'molarMass_kg_mol':0.210,'density_g_cm3':0.83}]},"
            + "'settings':{'tolerance_Pa':50,'thermal':true},"
            + "'nodes':[{'name':'well','type':'source','pressure_bara':65,'temperature_C':80},"
            + "{'name':'T','type':'template'},{'name':'host','type':'sink','pressure_bara':50}],"
            + "'elements':[{'name':'a','type':'pipe','from':'well','to':'T','length_m':2000,'diameter_m':0.15},"
            + "{'name':'b','type':'pipe','from':'T','to':'host','length_m':2000,'diameter_m':0.15}]}")
        .getAsJsonObject();
  }

  /** Cuts reach the solved fluid, and the arrival can be loaded again with the same density (NeqSim-Colab #624). */
  @Test
  void petroleumCutsAreUsedAndExported() {
    JsonObject input = oilWithCuts();
    LoopedPipeNetwork network = WellNetworkJsonSolver.build(input);
    SystemInterface template = network.getFluidTemplate();
    assertEquals(4, template.getNumberOfComponents());
    assertEquals(0.210, template.getComponent("C15_PC").getMolarMass(), 1e-12);
    assertEquals(0.25, template.getComponent("C15_PC").getz(), 1e-12);

    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    JsonObject arrival = named(result.getAsJsonArray("nodes"), "host").getAsJsonObject("arrivalProcess");
    JsonObject fluid = arrival.getAsJsonObject("fluid");
    assertEquals(2, fluid.getAsJsonObject("components").size());
    JsonArray cuts = fluid.getAsJsonArray("tbpFractions");
    assertEquals(2, cuts.size());
    assertEquals("C15", cuts.get(1).getAsJsonObject().get("name").getAsString());

    SimulationResult process = new JsonProcessBuilder().build(arrival.toString());
    assertTrue(process.isSuccess(), process::toString);
    StreamInterface feed = (StreamInterface) process.getProcessSystem().getUnit("Arrival");
    feed.run();
    SystemInterface expected = template.clone();
    expected.setTemperature(feed.getTemperature("K"));
    expected.setPressure(feed.getPressure("bara"));
    new ThermodynamicOperations(expected).TPflash();
    expected.initProperties();
    assertTrue(expected.hasPhaseType("oil"));
    assertEquals(expected.getPhase("oil").getDensity("kg/m3"), feed.getFluid().getPhase("oil").getDensity("kg/m3"),
        1e-3);
  }

  /** Wells with different amounts of the same cuts mix on a component basis. */
  @Test
  void wellsWithDifferentCutAmountsMix() {
    JsonObject input = oilWithCuts();
    JsonObject lean = input.getAsJsonObject("fluid").deepCopy();
    lean.getAsJsonObject("components").addProperty("methane", 0.80);
    lean.getAsJsonArray("tbpFractions").get(0).getAsJsonObject().addProperty("moleFraction", 0.06);
    lean.getAsJsonArray("tbpFractions").get(1).getAsJsonObject().addProperty("moleFraction", 0.04);
    JsonObject fluids = new JsonObject();
    fluids.add("lean", lean);
    input.add("fluids", fluids);
    input.getAsJsonArray("nodes").add(JsonParser
        .parseString("{'name':'well 2','type':'source','pressure_bara':65,'temperature_C':80,'fluid':'lean'}"));
    input.getAsJsonArray("elements").add(JsonParser
        .parseString("{'name':'c','type':'pipe','from':'well 2','to':'T','length_m':2000,'diameter_m':0.15}"));
    LoopedPipeNetwork network = WellNetworkJsonSolver.build(input);
    network.run();
    double mixed = network.getNodeFluid("T").getComponent("C15_PC").getz();
    assertTrue(mixed > 0.05 && mixed < 0.24, "C15 fraction after mixing " + mixed);
  }

  /** Incomplete cuts and petroleum formats that the network cannot read are refused instead of ignored. */
  @Test
  void invalidPetroleumInputIsRefused() {
    JsonObject negative = oilWithCuts();
    negative.getAsJsonObject("fluid").getAsJsonArray("tbpFractions").get(0).getAsJsonObject()
        .addProperty("density_g_cm3", -1.0);
    assertTrue(WellNetworkJsonSolver.solve(negative.toString()).contains("density_g_cm3 of cut"));
    JsonObject duplicate = oilWithCuts();
    duplicate.getAsJsonObject("fluid").getAsJsonArray("tbpFractions").get(0).getAsJsonObject().addProperty("name",
        "C15");
    assertTrue(WellNetworkJsonSolver.solve(duplicate.toString()).contains("Cut names must be unique"));
    for (String key : new String[] {"plusFraction", "characterizedComponents", "e300", "e300FilePath"}) {
      JsonObject other = oilWithCuts();
      other.getAsJsonObject("fluid").add(key, new JsonObject());
      String reply = WellNetworkJsonSolver.solve(other.toString());
      assertTrue(reply.contains("INVALID_DEFINITION") && reply.contains("does not support " + key), reply);
    }
  }

  /**
   * Create two sources that deliver through Beggs-Brill pipes and a junction to a host (NeqSim-Colab #1044).
   *
   * @param temperatureC fluid temperature in Celsius
   * @param components component object of the fluid
   * @return definition as a JSON object
   */
  private static JsonObject beggsBrillLines(double temperatureC, String components) {
    return JsonParser
        .parseString("{'fluid':{'model':'SRK','temperature_C':" + temperatureC + ",'pressure_bara':80,'components':"
            + components + "},'nodes':[{'name':'A','type':'source','pressure_bara':80},"
            + "{'name':'B','type':'source','pressure_bara':80},{'name':'M','type':'junction'},"
            + "{'name':'host','type':'sink','pressure_bara':70}],'elements':["
            + "{'name':'jumperA','type':'pipe','from':'A','to':'M','length_m':1000,'diameter_m':0.2},"
            + "{'name':'jumperB','type':'pipe','from':'B','to':'M','length_m':1000,'diameter_m':0.2},"
            + "{'name':'line','type':'pipe','from':'M','to':'host','length_m':3000,'diameter_m':0.2}]}")
        .getAsJsonObject();
  }

  /**
   * Solve a definition and require convergence.
   *
   * @param definition network definition
   * @return parsed result
   */
  private static JsonObject solved(JsonObject definition) {
    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(definition.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    return result;
  }

  /** The declared fluid temperature is used by the hydraulics, not only by the reported density. */
  @Test
  void fluidTemperatureChangesTheSolvedFlow() {
    double coldFlow = 0.0;
    double coldDensity = 0.0;
    for (double temperatureC : new double[] {5.0, 90.0}) {
      JsonObject result = solved(beggsBrillLines(temperatureC, "{'methane':1.0}"));
      for (int i = 0; i < 4; i++) {
        assertEquals(temperatureC,
            result.getAsJsonArray("nodes").get(i).getAsJsonObject().get("temperature_C").getAsDouble(), 1.0e-9);
      }
      JsonObject jumper = named(result.getAsJsonArray("elements"), "jumperA");
      double flow = jumper.get("flow_kg_s").getAsDouble();
      double density = jumper.get("mixtureDensity_kg_m3").getAsDouble();
      if (coldFlow > 0.0) {
        // At a fixed pressure difference and almost constant friction factor, the mass rate follows the root of the
        // density. Before the fix this ratio was exactly 1.
        assertEquals(Math.sqrt(density / coldDensity), flow / coldFlow, 0.01);
      }
      coldFlow = flow;
      coldDensity = density;
    }
  }

  /** Leaving the node temperatures out gives the same rates as writing the fluid temperature on every node. */
  @Test
  void nodesWithoutTemperatureUseTheFluidTemperature() {
    JsonObject implicit = definition(255.0, 100.0);
    JsonObject explicit = implicit.deepCopy();
    explicit.getAsJsonObject("settings").addProperty("thermal", false);
    for (int i = 0; i < explicit.getAsJsonArray("nodes").size(); i++) {
      explicit.getAsJsonArray("nodes").get(i).getAsJsonObject().addProperty("temperature_C", 80.0);
    }
    JsonArray left = solved(implicit).getAsJsonArray("elements");
    JsonObject explicitResult = solved(explicit);
    JsonArray right = explicitResult.getAsJsonArray("elements");
    for (int i = 0; i < left.size(); i++) {
      assertEquals(right.get(i).getAsJsonObject().get("flow_kg_s").getAsDouble(),
          left.get(i).getAsJsonObject().get("flow_kg_s").getAsDouble(), 1.0e-9);
    }
    assertFalse(explicitResult.get("warnings").toString().contains("another temperature"));
  }

  /** A node that differs from the fluid is reported at its own temperature and named in a warning. */
  @Test
  void deviatingNodeAndMissingFluidTemperatureAreReported() {
    JsonObject input = beggsBrillLines(30.0, "{'methane':1.0}");
    input.getAsJsonArray("nodes").get(2).getAsJsonObject().addProperty("temperature_C", 60.0);
    JsonObject result = solved(input);
    assertEquals(60.0, named(result.getAsJsonArray("nodes"), "M").get("temperature_C").getAsDouble(), 1.0e-9);
    assertTrue(result.get("warnings").toString().contains("Node 'M' has another temperature"), result::toString);
    JsonArray elements = result.getAsJsonArray("elements");
    assertTrue(named(elements, "line").get("mixtureDensity_kg_m3").getAsDouble() < 0.9
        * named(elements, "jumperA").get("mixtureDensity_kg_m3").getAsDouble());

    input = beggsBrillLines(30.0, "{'methane':1.0}");
    input.getAsJsonObject("fluid").remove("temperature_C");
    result = solved(input);
    assertEquals(15.0, result.get("fluidTemplateTemperature_C").getAsDouble(), 1.0e-9);
    assertTrue(result.get("warnings").toString().contains("fluid.temperature_C is missing"), result::toString);
  }

  /** A source with its own fluid and no node temperature starts at the temperature of that fluid. */
  @Test
  void sourceFluidGivesTheNodeTemperature() {
    JsonObject input = beggsBrillLines(30.0, "{'methane':1.0}");
    input.add("fluids",
        JsonParser.parseString("{'hot':{'temperature_C':70,'pressure_bara':80,'components':{'methane':1.0}}}"));
    input.getAsJsonArray("nodes").get(0).getAsJsonObject().addProperty("fluid", "hot");
    LoopedPipeNetwork network = WellNetworkJsonSolver.build(input);
    assertEquals(343.15, network.getNode("A").getTemperature(), 1.0e-9);
    assertEquals(303.15, network.getNode("B").getTemperature(), 1.0e-9);
    JsonArray nodes = solved(input).getAsJsonArray("nodes");
    assertEquals(70.0, named(nodes, "A").get("temperature_C").getAsDouble(), 1.0e-9);
    double mixed = named(nodes, "M").get("temperature_C").getAsDouble();
    assertTrue(mixed > 30.0 && mixed < 70.0, "Mixed temperature " + mixed);
  }

  /** A dry gas in a Beggs-Brill pipe is not labelled multiphase, and a gas with condensate still is. */
  @Test
  void flowRegimeTellsSinglePhaseFromMultiphase() {
    JsonObject dry = solved(beggsBrillLines(30.0, "{'methane':1.0}"));
    JsonObject line = named(dry.getAsJsonArray("elements"), "line");
    assertEquals("BB-SinglePhase", line.get("flowRegime").getAsString());
    assertEquals("BEGGS_BRILL", line.get("status").getAsString());
    JsonObject wet = solved(beggsBrillLines(30.0, "{'methane':0.8,'nC10':0.2}"));
    assertEquals("BB-Multiphase", named(wet.getAsJsonArray("elements"), "line").get("flowRegime").getAsString());
  }
}
