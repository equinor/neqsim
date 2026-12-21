package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.process.equipment.stream.StreamInterface;

/** Process JSON regression cases for distinct, ordered exchanger sides. */
class MultistreamProcessJsonTest {
  private JsonObject example() throws Exception {
    try (InputStreamReader reader = new InputStreamReader(
        getClass().getResourceAsStream("/process/multistream-three-sides.json"), StandardCharsets.UTF_8)) {
      return JsonParser.parseReader(reader).getAsJsonObject();
    }
  }

  @Test
  void preservesThreeSidesAndFixedTemperatureAcrossRoundTrip() throws Exception {
    String json = example().toString();
    for (int pass = 0; pass < 2; pass++) {
      SimulationResult result = ProcessSystem.fromJsonAndRun(json);
      assertTrue(result.isSuccess(), () -> result.getErrors().toString());
      ProcessSystem process = result.getProcessSystem();
      double duty = 0;
      String[] feeds = {"Hot", "Cold A", "Cold B"};
      for (int side = 0; side < feeds.length; side++) {
        StreamInterface inlet = (StreamInterface) process.getUnit(feeds[side]);
        StreamInterface outlet = (StreamInterface) process.getUnit("Product " + side);
        assertEquals(inlet.getFlowRate("kg/hr"), outlet.getFlowRate("kg/hr"), 1e-5);
        assertEquals(inlet.getPressure("bara"), outlet.getPressure("bara"), 1e-5);
        double change = outlet.getThermoSystem().getEnthalpy() - inlet.getThermoSystem().getEnthalpy();
        assertTrue(side == 0 ? change < 0 : change > 0);
        duty += change;
      }
      assertEquals(0, duty, 0.5);
      assertEquals(65, ((StreamInterface) process.getUnit("Product 2")).getTemperature("C"), 0.0001);
      json = process.toJson();
    }
  }

  @Test
  void rejectsUnknownSideInsteadOfUsingDefaultOutlet() throws Exception {
    JsonObject result = JsonParser.parseString(ProcessRunner.run(example().toString().replace("E.hx2", "E.hx9")))
        .getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
  }

  @Test
  void rejectsMismatchedSpecifications() throws Exception {
    JsonObject model = example();
    model.getAsJsonArray("process").get(3).getAsJsonObject().getAsJsonObject("properties").getAsJsonArray("streamSpecs")
        .remove(2);
    JsonObject result = JsonParser.parseString(ProcessRunner.run(model.toString())).getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
  }
}
