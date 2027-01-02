package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** End-to-end JSON tests of the existing native riser/receiver coupling. */
class DynamicRiserCouplingTest {
  private static final String REQUEST = """
      {
        "duration_seconds": 2, "timeStep_seconds": 0.25,
        "processJson": {
          "fluid": {"model": "SRK", "temperature": 303.15, "pressure": 15,
                    "mixingRule": "classic", "components": {"methane": 0.47, "nC10": 0.53}},
          "process": [
            {"type": "Stream", "name": "feed", "properties": {"flowRate": [17000, "kg/hr"]}},
            {"type": "TwoFluidPipe", "name": "riser", "inlet": "feed", "properties": {
              "diameter_m": 0.2, "roughness_m": 0.0000015, "outletPressure_bara": 10.05,
              "sectionLengths_m": [500,500,500,500,15,15,15,15,15,15,15,15,15,20],
              "cellFaceElevationProfile_m": [0,-8.75,-17.5,-26.25,-35,-20,-5,10,25,10,25,40,55,70,70],
              "severeSlugging": {"upstreamGasVolume_m3": 10}}},
            {"type": "ThrottlingValve", "name": "choke", "inlet": "riser.outlet",
              "properties": {"outletPressure": 10, "kv": 290.5, "percentValveOpening": 100}},
            {"type": "Separator", "name": "receiver", "inlet": "choke.outlet",
              "properties": {"internalDiameter": 2.5, "separatorLength": 8, "liquidLevel": 0.5}},
            {"type": "ThrottlingValve", "name": "PV", "inlet": "receiver.gasOut",
              "properties": {"outletPressure": 9, "percentValveOpening": 50}},
            {"type": "ThrottlingValve", "name": "LV", "inlet": "receiver.liquidOut",
              "properties": {"outletPressure": 9, "percentValveOpening": 50}}
          ],
          "controlPhilosophy": {"loops": [
             {"tag": "PC", "measurement": "pressure_bara", "source": "receiver.gasOut", "actuator": "PV",
               "setpoint": 10, "kp": 1, "ti_seconds": 20, "reverseActing": false},
             {"tag": "LC", "measurement": "levelFraction", "source": "receiver", "actuator": "LV",
               "setpoint": 0.5, "kp": 1.5, "ti_seconds": 70, "reverseActing": false}
          ]}
        },
        "events": [{"time_seconds": 1, "unit": "choke", "action": "close"}]
      }
      """;

  /** Run the native coupled train through the public runner, not a manual integration loop. */
  @Test
  void eventClosesNativeChokeAndConservesMass() {
    JsonObject reply = run(request());
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    assertTrue(data.has("coupledRiser"), reply::toString);
    JsonObject coupled = data.getAsJsonObject("coupledRiser");
    JsonObject history = coupled.getAsJsonObject("history");
    assertEquals("riser", coupled.get("pipe").getAsString());
    assertEquals("DYNAMIC_DISTRIBUTED", data.getAsJsonObject("dynamicCapabilities").get("riser").getAsString());
    assertEquals(9, data.getAsJsonArray("time_seconds").size());
    for (Map.Entry<String, com.google.gson.JsonElement> entry : history.entrySet()) {
      assertEquals(9, entry.getValue().getAsJsonArray().size(), entry.getKey());
    }
    assertEquals(data.getAsJsonObject("eventOpening_percent").getAsJsonArray("choke"),
        history.getAsJsonArray("chokeOpening_percent"));
    JsonArray gas = history.getAsJsonArray("signedGasOut_kg_s");
    JsonArray liquid = history.getAsJsonArray("liquidOut_kg_s");
    assertTrue(gas.get(0).isJsonNull());
    assertTrue(liquid.get(4).getAsDouble() > 0.0);
    assertEquals(0.0, gas.get(5).getAsDouble(), 1.0e-10);
    assertEquals(0.0, liquid.get(5).getAsDouble(), 1.0e-10);
    assertTrue(history.getAsJsonArray("preChokePressure_bara").get(8).getAsDouble() > history
        .getAsJsonArray("preChokePressure_bara").get(4).getAsDouble());
    assertEquals(2, data.getAsJsonArray("controllers").size());
    JsonObject balance = coupled.getAsJsonObject("massBalance");
    assertTrue(balance.get("independentBoundaryBalanceAvailable").getAsBoolean());
    assertEquals(17000.0 / 3600.0 * 2.0, balance.get("feedMass_kg").getAsDouble(), 1e-9);
    for (String field : new String[] {"pipeResidual_kg", "upstreamGasSpaceResidual_kg", "receiverResidual_kg",
        "combinedLocalResidual_kg", "independentBoundaryResidual_kg"}) {
      assertEquals(0.0, balance.get(field).getAsDouble(), 1e-7, field);
    }
  }

  /** A smaller vessel makes the engine subdivide; do not claim an independent sampled export ledger. */
  @Test
  void subdividedStepReportsLocalLedgersWithoutIndependentExport() {
    JsonObject input = request();
    input.addProperty("timeStep_seconds", 1.0);
    JsonObject vessel = input.getAsJsonObject("processJson").getAsJsonArray("process").get(3).getAsJsonObject()
        .getAsJsonObject("properties");
    vessel.addProperty("internalDiameter", 0.5);
    vessel.addProperty("separatorLength", 3.0);
    JsonObject reply = run(input);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    JsonObject coupled = reply.getAsJsonObject("data").getAsJsonObject("coupledRiser");
    JsonObject balance = coupled.getAsJsonObject("massBalance");
    assertFalse(balance.get("independentBoundaryBalanceAvailable").getAsBoolean());
    assertFalse(balance.has("exportedMass_kg"));
    assertEquals(0.0, balance.get("combinedLocalResidual_kg").getAsDouble(), 1e-7);
    assertEquals(3, coupled.getAsJsonObject("history").getAsJsonArray("pipeStepResidual_kg").size());
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("process subdivision"));
  }

  /** Missing explicit choke sizing may not silently select auto-sized Kv. */
  @Test
  void missingKvIsRefused() {
    JsonObject input = request();
    input.getAsJsonObject("processJson").getAsJsonArray("process").get(2).getAsJsonObject()
        .getAsJsonObject("properties").remove("kv");
    JsonObject reply = run(input);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertTrue(reply.toString().contains("Choke requires finite numeric kv"), reply::toString);
  }

  /** The mesh is not accepted with the wrong number of face elevations. */
  @Test
  void invalidMeshCannotFallBackToAnOrdinaryPipe() {
    JsonObject input = request();
    pipeProperties(input).getAsJsonArray("cellFaceElevationProfile_m").remove(0);
    JsonObject reply = run(input);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertTrue(reply.toString().contains("N+1 face elevations"), reply::toString);
  }

  /** The valve and receiver must be on the same direct material path. */
  @Test
  void wrongReceiverRefusesTheConnection() {
    JsonObject input = request();
    input.getAsJsonObject("processJson").getAsJsonArray("process").get(3).getAsJsonObject().addProperty("inlet",
        "feed");
    JsonObject reply = run(input);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertFalse(reply.has("data") && reply.getAsJsonObject("data").has("coupledRiser"), reply::toString);
  }

  /** An unqualified automatic-sizing request must not silently change the native topology. */
  @Test
  void autoSizingIsRejectedForThisCoupledModel() {
    JsonObject input = request();
    input.add("dynamicPreparation", new JsonObject());
    JsonObject reply = run(input);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertTrue(reply.toString().contains("without auto-sizing"), reply::toString);
  }

  private static JsonObject request() {
    return JsonParser.parseString(REQUEST).getAsJsonObject();
  }

  private static JsonObject pipeProperties(JsonObject request) {
    return request.getAsJsonObject("processJson").getAsJsonArray("process").get(1).getAsJsonObject()
        .getAsJsonObject("properties");
  }

  private static JsonObject run(JsonObject input) {
    return JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
  }
}
