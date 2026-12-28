package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
}
