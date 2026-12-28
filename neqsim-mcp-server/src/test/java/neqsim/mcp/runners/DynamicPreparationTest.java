package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/**
 * Replays prepared process JSON, control proposals and off-grid operator commands.
 *
 * @author NeqSim
 * @version 1.0
 */
class DynamicPreparationTest {
  private static final String PROCESS = "{'fluid':{'model':'SRK','temperature':300,'pressure':60,"
      + "'components':{'methane':0.9,'nC10':0.1}},'process':[{'type':'Stream','name':'feed',"
      + "'properties':{'flowRate':[1000,'kg/hr']}},{'type':'ESDValve','name':'XV','inlet':'feed',"
      + "'properties':{'strokeTime':2,'outletPressure':50}},{'type':'Separator','name':'V','inlet':'XV.outlet'},"
      + "{'type':'ThrottlingValve','name':'PCV','inlet':'V.gasOut','properties':{'outletPressure':40}}]}";

  /**
   * Runs a short transient and requires a successful envelope.
   *
   * @param request dynamic request
   * @return dynamic data
   */
  private JsonObject run(JsonObject request) {
    JsonObject response = JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response::toString);
    return response.getAsJsonObject("data");
  }

  /** Checks that missing geometry and capacity are reusable and only a gas actuator is available. */
  @Test
  void preparedDefinitionReplays() {
    for (String basis : new String[] {"AUTO", "SIZED"}) {
      JsonObject request = JsonParser
          .parseString("{'duration_seconds':0.5,'dynamicPreparation':"
              + "{'autoSize':true,'proposeControls':true,'levelFraction':0.3,'vesselBasis':'" + basis + "'}}")
          .getAsJsonObject();
      request.add("processJson", JsonParser.parseString(PROCESS));
      JsonObject data = run(request);
      JsonObject review = data.getAsJsonObject("dynamicPreparation");
      JsonObject prepared = review.getAsJsonObject("processJson");
      assertTrue(review.get("warnings").toString().contains("LIC-V"));
      JsonArray loops = prepared.getAsJsonObject("controlPhilosophy").getAsJsonArray("loops");
      assertEquals(1, loops.size());
      assertEquals("PCV", loops.get(0).getAsJsonObject().get("actuator").getAsString());
      JsonArray units = prepared.getAsJsonArray("process");
      assertTrue(
          units.get(2).getAsJsonObject().getAsJsonObject("properties").get("internalDiameter").getAsDouble() > 0);
      assertTrue(units.get(3).getAsJsonObject().getAsJsonObject("properties").get("cv").getAsDouble() > 0);
      request.remove("dynamicPreparation");
      request.add("processJson", prepared);
      assertEquals(data.getAsJsonObject("transmitters").getAsJsonObject("PIC-V-PV").get("values"),
          run(request).getAsJsonObject("transmitters").getAsJsonObject("PIC-V-PV").get("values"));
    }
  }

  /** Verifies native trip stroke, operator ramp, interval splitting and history alignment. */
  @Test
  void manualTripAndRamp() {
    JsonObject request = JsonParser
        .parseString("{'duration_seconds':3,'timeStep_seconds':1,'events':["
            + "{'time_seconds':0.5,'unit':'XV','action':'close'},"
            + "{'time_seconds':1,'unit':'PCV','property':'percentValveOpening','value':0,'rampSeconds':2}]}")
        .getAsJsonObject();
    request.add("processJson", JsonParser.parseString(PROCESS));
    JsonObject data = run(request);
    assertEquals(5, data.getAsJsonArray("time_seconds").size());
    JsonObject trace = data.getAsJsonObject("eventOpening_percent");
    JsonArray esd = trace.getAsJsonArray("XV");
    assertEquals(100, esd.get(1).getAsDouble(), 1e-6);
    assertEquals(75, esd.get(2).getAsDouble(), 1e-6);
    assertEquals(0, esd.get(4).getAsDouble(), 1e-6);
    JsonArray pcv = trace.getAsJsonArray("PCV");
    assertEquals(pcv.get(2).getAsDouble() / 2, pcv.get(3).getAsDouble(), 1e-6);
    assertEquals(0, pcv.get(4).getAsDouble(), 1e-6);
    JsonObject vessel = data.getAsJsonObject("vessels").getAsJsonObject("V");
    assertEquals(5, vessel.getAsJsonArray("inventory_kg").size());
    assertEquals(5, vessel.getAsJsonArray("netInflow_kg_s").size());
    assertTrue(vessel.get("peakPressure_bara").getAsDouble() >= 49.9);
  }

  /** Explicit design data and an intentionally empty control specification remain authoritative. */
  @Test
  void preservesSubmittedDesign() {
    JsonObject request = JsonParser
        .parseString("{'duration_seconds':0.1,'dynamicPreparation':" + "{'autoSize':true,'proposeControls':true}}")
        .getAsJsonObject();
    JsonObject process = JsonParser.parseString(PROCESS).getAsJsonObject();
    process.add("controlPhilosophy", JsonParser.parseString("{'loops':[]}"));
    JsonArray units = process.getAsJsonArray("process");
    units.get(2).getAsJsonObject().add("properties",
        JsonParser.parseString("{'internalDiameter':2.5,'separatorLength':8}"));
    units.get(3).getAsJsonObject().getAsJsonObject("properties").addProperty("cv", 10);
    request.add("processJson", process);
    JsonObject prepared = run(request).getAsJsonObject("dynamicPreparation").getAsJsonObject("processJson");
    assertEquals(process.get("controlPhilosophy"), prepared.get("controlPhilosophy"));
    assertEquals(units.get(2), prepared.getAsJsonArray("process").get(2));
    assertEquals(units.get(3), prepared.getAsJsonArray("process").get(3));
  }

  /** A manual command cannot reset the latching protection element. */
  @Test
  void rejectsReopeningEsd() {
    JsonObject request = JsonParser.parseString("{'duration_seconds':1,'events':["
        + "{'time_seconds':0,'unit':'XV','property':'percentValveOpening','value':90}]}").getAsJsonObject();
    request.add("processJson", JsonParser.parseString(PROCESS));
    assertTrue(DynamicRunner.run(request.toString()).contains("instantaneous ESD trip"));
  }

  /** A chartless machine uses a declared reduced model and an audited screening speed. */
  @Test
  void chartlessMachine() {
    JsonObject request = JsonParser.parseString("{'duration_seconds':1,'dynamicPreparation':{'autoSize':true}}")
        .getAsJsonObject();
    JsonObject process = JsonParser.parseString(PROCESS).getAsJsonObject();
    process.getAsJsonArray("process").set(3,
        JsonParser.parseString("{'type':'Compressor','name':'K','inlet':'V.gasOut',"
            + "'properties':{'outletPressure':85,'polytropicEfficiency':0.8,'usePolytropicCalc':true}}"));
    request.add("processJson", process);
    JsonObject review = run(request).getAsJsonObject("dynamicPreparation");
    assertTrue(review.get("processJson").toString().contains("QUASI_STEADY"));
    assertTrue(review.get("warnings").toString().contains("vendor"));
    assertTrue(review.getAsJsonObject("sizes").getAsJsonObject("K").get("speed").getAsDouble() > 0);
  }
}
