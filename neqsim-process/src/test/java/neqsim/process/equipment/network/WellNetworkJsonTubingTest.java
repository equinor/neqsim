package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.network.LoopedPipeNetwork.TubingModel;
import neqsim.process.equipment.pipeline.VfpTable;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Gas lift and VFP lift tables in JSON well networks (NeqSim-Colab issue 624, item 3).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class WellNetworkJsonTubingTest {
  /** Linear table: BHP = THP + 14 + 20 per million Sm3/day, with a small THP slope. */
  private static final String TABLE = "VFPPROD\n1 0 'GAS' 'WGR' 'OGR' 'THP' '' 'METRIC' 'BHP' /\n"
      + "500000 1000000 /\n20 80 /\n0 /\n0 /\n0 /\n1 1 1 1 44 54 /\n2 1 1 1 116 126 /\n";

  /**
   * Creates one oil well with a fixed tubing-head pressure.
   *
   * @param tubing extra tubing fields, starting with a comma, or empty text
   * @return definition as a JSON object
   */
  private static JsonObject oilWell(String tubing) {
    return JsonParser.parseString("{'fluid':{'temperature_C':80,'pressure_bara':100,'components':{'methane':0.05,"
        + "'ethane':0.04,'propane':0.04,'n-hexane':0.12,'n-heptane':0.25,'nC10':0.35}},"
        + "'liftGas':{'temperature_C':80,'pressure_bara':100,'components':{'methane':0.9,'ethane':0.1}},"
        + "'settings':{'maxIterations':200},'nodes':[{'name':'reservoir','type':'source','pressure_bara':220},"
        + "{'name':'BH','type':'junction'},{'name':'WH','type':'sink','pressure_bara':20}],'elements':["
        + "{'name':'ipr','type':'wellIPR','from':'reservoir','to':'BH','productivityIndex_kg_s_bar':0.2},"
        + "{'name':'tubing','type':'tubing','from':'BH','to':'WH','length_m':2500,'diameter_m':0.1" + tubing + "}]}")
        .getAsJsonObject();
  }

  /**
   * Creates one dry-gas well with a VFP table.
   *
   * @param tubing tubing fields, starting with a comma, or empty text
   * @return definition as a JSON object
   */
  private static JsonObject gasWell(String tubing) {
    return JsonParser.parseString("{'fluid':{'temperature_C':80,'pressure_bara':100,'components':{'methane':1.0}},"
        + "'settings':{'maxIterations':200},'nodes':[{'name':'reservoir','type':'source','pressure_bara':90},"
        + "{'name':'BH','type':'junction'},{'name':'WH','type':'sink','pressure_bara':40}],'elements':["
        + "{'name':'ipr','type':'wellIPR','from':'reservoir','to':'BH','productivityIndex_kg_s_bar2':0.001},"
        + "{'name':'tubing','type':'tubing','from':'BH','to':'WH'" + tubing + "}]}").getAsJsonObject();
  }

  /**
   * Solves a definition that must converge.
   *
   * @param definition network definition
   * @return parsed result
   */
  private static JsonObject solve(JsonObject definition) {
    JsonObject result = JsonParser.parseString(WellNetworkJsonSolver.solve(definition.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result::toString);
    return result;
  }

  /**
   * Finds an element result.
   *
   * @param result solver result
   * @param name element name
   * @return element result
   */
  private static JsonObject element(JsonObject result, String name) {
    JsonArray elements = result.getAsJsonArray("elements");
    for (int i = 0; i < elements.size(); i++) {
      if (name.equals(elements.get(i).getAsJsonObject().get("name").getAsString())) {
        return elements.get(i).getAsJsonObject();
      }
    }
    throw new AssertionError(name);
  }

  /** Gas lift from JSON gives the operating point of the Java builder and more oil than natural flow. */
  @Test
  void gasLiftMatchesJavaBuilder() {
    JsonObject natural = solve(oilWell(",'model':'BEGGS_BRILL'"));
    JsonObject lifted = solve(oilWell(",'model':'BEGGS_BRILL','gasLiftRate_kg_hr':3600,'gasLiftDepth_m':2000"));
    double rate = element(lifted, "ipr").get("flow_kg_s").getAsDouble();
    assertTrue(rate > 1.05 * element(natural, "ipr").get("flow_kg_s").getAsDouble());

    LoopedPipeNetwork network = WellNetworkJsonSolver.build(oilWell(",'model':'BEGGS_BRILL'"));
    network.setGasLift("tubing", 3600.0);
    network.getPipe("tubing").setGasLiftInjectionDepth(2000.0);
    network.run();
    assertEquals(network.getPipeFlowRate("ipr") / 3600.0, rate, 1e-6 * rate);

    JsonObject tubing = element(lifted, "tubing");
    assertEquals("TUBING_BEGGS_BRILL_GASLIFT", tubing.get("status").getAsString());
    assertEquals(3600.0, tubing.get("gasLiftRate_kg_hr").getAsDouble(), 1e-9);
    assertTrue(lifted.getAsJsonArray("warnings").toString().contains("acts in the tubing only"));
  }

  /** A standard volume rate is converted with the lift-gas density at 15 C and 1.01325 bara. */
  @Test
  void standardGasLiftRateIsConverted() {
    LoopedPipeNetwork network = WellNetworkJsonSolver
        .build(oilWell(",'model':'HAGEDORN_BROWN','gasLiftRate_Sm3_day':50000"));
    // Molar mass 17.45 g/mol and 23.6 to 23.7 m3/kmol for this gas.
    assertEquals(50000.0 / 24.0 * 17.445 / 23.6, network.getPipe("tubing").getGasLiftRate() * 3600.0, 5.0);
  }

  /** A VFP table from JSON gives the operating point of the Java builder and of the table itself. */
  @Test
  void vfpTableMatchesJavaBuilder() {
    JsonObject definition = gasWell(",'model':'VFP_TABLE'");
    definition.getAsJsonArray("elements").get(1).getAsJsonObject().addProperty("vfpTable", TABLE);
    JsonObject result = solve(definition);
    double rate = element(result, "ipr").get("flow_kg_s").getAsDouble();

    SystemInterface gas = new SystemSrkEos(353.15, 100.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    LoopedPipeNetwork network = new LoopedPipeNetwork("java");
    network.setFluidTemplate(gas);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setMaxIterations(200);
    network.setTolerance(100.0);
    network.addSourceNode("reservoir", 90.0, 0.0);
    network.addJunctionNode("BH");
    network.addFixedPressureSinkNode("WH", 40.0);
    network.addWellIPR("reservoir", "BH", "ipr", 0.001 / 1.0e10, true);
    network.addTubingVfp("BH", "WH", "tubing", VfpTable.fromString(TABLE));
    network.run();
    assertTrue(network.isConverged());
    assertEquals(network.getPipeFlowRate("ipr") / 3600.0, rate, 1e-4 * rate);
    assertEquals(TubingModel.VFP_TABLE, WellNetworkJsonSolver.build(definition).getPipe("tubing").getTubingModel());

    assertTrue(!element(result, "tubing").has("velocity_m_s"));
    double standardRate = rate * 86400.0 / 0.6785;
    double expected = 40.0 * 1.2 + 10.0 + 20.0 * standardRate / 1.0e6;
    assertEquals(expected, network.getNodePressure("BH"), 0.1);
  }

  /** Combinations that cannot be calculated are refused with the reason. */
  @Test
  void invalidTubingInputIsRefused() {
    String[][] cases = {{",'gasLiftRate_kg_hr':100", "needs a correlation model"},
        {",'model':'GRAY','gasLiftDepth_m':100", "no gas-lift rate"},
        {",'model':'GRAY','gasLiftRate_kg_hr':-1", "must not be negative"},
        {",'model':'GRAY','gasLiftRate_kg_hr':1,'gasLiftRate_Sm3_day':1", "not both"},
        {",'model':'GRAY','gasLiftRate_kg_hr':1,'gasLiftDepth_m':3000", "not above length_m"},
        {",'model':'VFP_TABLE'", "needs both model VFP_TABLE and vfpTable"},
        {",'model':'GRAY','vfpTable':'VFPPROD'", "needs both model VFP_TABLE and vfpTable"},
        {",'model':'VFP_TABLE','vfpTable':'VFPPROD','gasLiftRate_kg_hr':1", "one fixed lift quantity"}};
    for (String[] item : cases) {
      String reply = WellNetworkJsonSolver.solve(oilWell(item[0]).toString());
      assertTrue(reply.contains("INVALID_DEFINITION") && reply.contains(item[1]), item[0] + " gives " + reply);
    }
    JsonObject noLiftGas = oilWell(",'model':'GRAY','gasLiftRate_Sm3_day':1000");
    noLiftGas.remove("liftGas");
    assertTrue(WellNetworkJsonSolver.solve(noLiftGas.toString()).contains("needs a top-level liftGas"));
  }

  /**
   * NeqSim-Colab issue 676: gas well with tubing and a line. The hand values are a stepwise calculation with CoolProp
   * density and viscosity and the Haaland friction factor.
   */
  @Test
  void gasWellRateFollowsTheSinkPressure() {
    double[][] cases = {{60.0, 19.55}, {30.0, 20.20}, {20.0, 20.32}, {15.0, 20.36}, {10.0, 20.39}, {5.0, 20.41}};
    for (String model : new String[] {"SIMPLIFIED", "BEGGS_BRILL"}) {
      double last = 0.0;
      for (double[] row : cases) {
        JsonObject result = solve(JsonParser
            .parseString("{'fluid':{'temperature_C':60,'pressure_bara':200," + "'components':{'methane':1.0}},'nodes':["
                + "{'name':'R','type':'source','pressure_bara':250,'temperature_C':60},"
                + "{'name':'BH','type':'junction','elevation_m':-2500,'temperature_C':60},"
                + "{'name':'WH','type':'junction','elevation_m':0,'temperature_C':60},"
                + "{'name':'S','type':'sink','temperature_C':60,'pressure_bara':" + row[0] + "}],'elements':["
                + "{'name':'ipr','type':'wellIPR','from':'R','to':'BH','productivityIndex_kg_s_bar':1},"
                + "{'name':'tub','type':'tubing','from':'BH','to':'WH','length_m':2500,'diameter_m':0.1,'model':'"
                + model + "'},{'name':'line','type':'pipe','from':'WH','to':'S','length_m':3000,'diameter_m':0.2}]}")
            .getAsJsonObject());
        double rate = element(result, "ipr").get("flow_kg_s").getAsDouble();
        assertEquals(row[1], rate, 0.05 * row[1], model + " at " + row[0] + " bara");
        assertTrue(rate > last, model + " at " + row[0] + " bara");
        assertEquals("TUBING_" + model, element(result, "tub").get("status").getAsString());
        assertEquals("BEGGS_BRILL", element(result, "line").get("status").getAsString());
        last = rate;
      }
    }
  }

  /** The default tubing model warns when it has gas and liquid together, and not for dry gas. */
  @Test
  void simplifiedTubingWarnsAboutSlip() {
    // Gas comes out of this oil in the tubing.
    JsonObject oil = oilWell("");
    oil.getAsJsonObject("fluid").getAsJsonObject("components").addProperty("methane", 0.3);
    JsonObject wet = solve(oil);
    assertTrue(wet.getAsJsonArray("warnings").toString().contains("no slip between them"), wet.toString());
    JsonObject dry = solve(gasWell(",'length_m':2500,'diameter_m':0.1"));
    assertTrue(!dry.getAsJsonArray("warnings").toString().contains("no slip"), dry.toString());
  }
}
