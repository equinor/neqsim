package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.BatchRunner;
import neqsim.mcp.runners.ResponseSizeGuard;
import org.junit.jupiter.api.Test;

/**
 * Verifies the byte limit on the actual serialized MCP tool response.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ResponseWireSizeTest {
  /**
   * A compact response that fits the budget must not exceed it due to pretty printing.
   */
  @Test
  void compactPayloadFitsWireBudget() {
    int limit = ResponseSizeGuard.getMaxBytes();
    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    JsonArray values = new JsonArray();
    for (int i = 0; i < limit / 8; i++) {
      values.add(0);
    }
    response.add("values", values);

    String wire = NeqSimTools.standardizeResponse("runProcess", response.toString(), "general");
    JsonObject result = JsonParser.parseString(wire).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertEquals(values, result.getAsJsonArray("values"));
    assertFalse(result.has("truncation"));
    assertTrue(wire.getBytes(StandardCharsets.UTF_8).length <= limit);
  }

  /**
   * Truncation metadata must describe the bytes actually returned by the server.
   */
  @Test
  void trimmedWireSizeMatchesMetadata() {
    int limit = ResponseSizeGuard.getMaxBytes();
    char[] payload = new char[limit + 100];
    Arrays.fill(payload, 'x');
    JsonObject response = new JsonObject();
    response.addProperty("status", "success");
    response.addProperty("report", new String(payload));

    String wire = NeqSimTools.standardizeResponse("runProcess", response.toString(), "general");
    JsonObject result = JsonParser.parseString(wire).getAsJsonObject();
    int bytes = wire.getBytes(StandardCharsets.UTF_8).length;
    assertTrue(bytes <= limit);
    assertFalse(result.has("report"));
    assertFalse(result.getAsJsonObject("data").has("report"));
    assertEquals("success", result.get("status").getAsString());
    assertEquals(bytes, result.getAsJsonObject("truncation").get("returnedBytes").getAsInt());
  }

  /**
   * A malformed oversized response must not bypass the guard in the error path.
   */
  @Test
  void malformedResponseIsGuarded() {
    int limit = ResponseSizeGuard.getMaxBytes();
    char[] payload = new char[limit + 100];
    Arrays.fill(payload, 'x');

    String wire = NeqSimTools.standardizeResponse("runProcess", "]" + new String(payload), "general");
    JsonObject result = JsonParser.parseString(wire).getAsJsonObject();
    int bytes = wire.getBytes(StandardCharsets.UTF_8).length;
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.has("rawResponse"));
    assertTrue(result.has("qualityGate"));
    assertTrue(bytes <= limit);
    assertEquals(bytes, result.getAsJsonObject("truncation").get("returnedBytes").getAsInt());
  }

  /** Checks the normal wire budget against the reported six-component flash sweep. */
  @Test
  void batchResponseFitsTwentyFiveCasesAndKeepsAUsefulPrefixWhenOverBudget() {
    String inputJson = "{\"components\":{\"methane\":0.82,\"ethane\":0.08,\"propane\":0.05,"
        + "\"n-butane\":0.02,\"CO2\":0.02,\"nitrogen\":0.01},\"model\":\"SRK\",\"flashType\":\"TP\"}";
    JsonObject input = JsonParser.parseString(inputJson).getAsJsonObject();
    JsonArray cases = new JsonArray();
    for (int i = 0; i < 100; i++) {
      cases.add(JsonParser.parseString("{\"temperature\":{\"value\":" + (20 + 2 * i)
          + ",\"unit\":\"C\"},\"pressure\":{\"value\":" + (40 + i) + ",\"unit\":\"bara\"}}"));
    }
    JsonArray small = new JsonArray();
    for (int i = 0; i < 25; i++) {
      small.add(cases.get(i));
    }
    input.add("cases", small);
    String completeWire = NeqSimTools.standardizeResponse("runBatch", BatchRunner.run(input.toString()), "general");
    JsonObject complete = JsonParser.parseString(completeWire).getAsJsonObject();
    assertFalse(complete.has("truncation"));
    assertTrue(completeWire.getBytes(StandardCharsets.UTF_8).length <= ResponseSizeGuard.getMaxBytes());
    assertEquals(25, complete.getAsJsonArray("results").size());
    assertFalse(complete.getAsJsonObject("data").has("results"));
    assertEquals("success", complete.get("status").getAsString());

    input.add("cases", cases);
    String largeWire = NeqSimTools.standardizeResponse("runBatch", BatchRunner.run(input.toString()), "general");
    JsonObject large = JsonParser.parseString(largeWire).getAsJsonObject();
    assertTrue(large.has("truncation"));
    JsonArray remaining = large.getAsJsonArray("results");
    assertTrue(remaining.size() >= 25);
    assertEquals("partial", large.get("status").getAsString());
    assertEquals("warning", large.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(100, large.getAsJsonObject("summary").get("totalCases").getAsInt());
    JsonObject truncation = large.getAsJsonObject("truncation");
    JsonObject omission = truncation.getAsJsonArray("omitted").get(0).getAsJsonObject();
    assertEquals(remaining.size(), omission.get("keptCases").getAsInt());
    JsonArray dropped = omission.getAsJsonArray("droppedCaseIndices");
    assertEquals(100 - remaining.size(), dropped.size());
    for (int i = 0; i < remaining.size(); i++) {
      assertEquals(i, remaining.get(i).getAsJsonObject().get("caseIndex").getAsInt());
    }
    for (int i = 0; i < dropped.size(); i++) {
      assertEquals(remaining.size() + i, dropped.get(i).getAsInt());
    }
    int bytes = largeWire.getBytes(StandardCharsets.UTF_8).length;
    assertEquals(bytes, truncation.get("returnedBytes").getAsInt());
    assertTrue(bytes <= ResponseSizeGuard.getMaxBytes());
  }

  /** The description gives the reply limit, and the smallest case count that it promises fits for a rich fluid. */
  @Test
  void batchDescriptionStatesTheReplyLimitAndAFittingCaseCount() {
    String description = Arrays.stream(NeqSimTools.class.getMethods())
        .filter(method -> "runBatch".equals(method.getName())).findFirst().orElseThrow()
        .getAnnotation(io.quarkiverse.mcp.server.Tool.class).description();
    assertTrue(description.contains(ResponseSizeGuard.getMaxBytes() + "-byte reply limit"), description);
    assertTrue(description.contains("about 20 to 55 TP flashes") && description.contains("truncation.omitted"),
        description);

    JsonObject input = JsonParser.parseString("{\"components\":{\"methane\":0.70,\"ethane\":0.08,\"propane\":0.05,"
        + "\"n-butane\":0.03,\"nitrogen\":0.02,\"CO2\":0.02,\"i-butane\":0.02,\"n-pentane\":0.02,\"i-pentane\":0.02,"
        + "\"n-hexane\":0.02,\"n-heptane\":0.01,\"n-octane\":0.01},\"model\":\"SRK\",\"flashType\":\"TP\"}")
        .getAsJsonObject();
    JsonArray cases = new JsonArray();
    for (int i = 0; i < 20; i++) {
      cases.add(JsonParser.parseString("{\"temperature\":{\"value\":" + (-20 + 0.3 * i)
          + ",\"unit\":\"C\"},\"pressure\":{\"value\":" + (20 + 0.2 * i) + ",\"unit\":\"bara\"}}"));
    }
    input.add("cases", cases);
    JsonObject reply = JsonParser
        .parseString(NeqSimTools.standardizeResponse("runBatch", BatchRunner.run(input.toString()), "general"))
        .getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString());
    assertEquals(20, reply.getAsJsonArray("results").size());
  }
}
