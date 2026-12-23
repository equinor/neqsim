package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Checks that validateInput and runProcess refuse or report wrong stream connections. */
class ProcessStreamConnectionTest {
  private static final String FEEDS = "{\"type\":\"Stream\",\"name\":\"gas A\","
      + "\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
      + "{\"type\":\"Stream\",\"name\":\"gas B\",\"properties\":{\"flowRate\":[50000,\"kg/hr\"]}}";

  private static String area(String units) {
    return "{\"fluid\":{\"model\":\"SRK\",\"temperature\":313.15,\"pressure\":60.0,\"components\":"
        + "{\"methane\":0.85,\"CO2\":0.05,\"n-heptane\":0.10}},\"process\":[" + units + "]}";
  }

  private static JsonObject validate(String request) {
    return JsonParser.parseString(Validator.validate(request)).getAsJsonObject();
  }

  private static JsonObject onlyIssue(JsonObject validation) {
    JsonArray issues = validation.getAsJsonArray("issues");
    assertEquals(1, issues.size(), validation::toString);
    return issues.get(0).getAsJsonObject();
  }

  @Test
  void wrongConnectionsStopBothTools() {
    String twoFeeds = area(FEEDS + ",{\"type\":\"Cooler\",\"name\":\"cooler\",\"inlets\":[\"gas A\",\"gas B\"]}");
    String wrongPort = area(FEEDS + ",{\"type\":\"Separator\",\"name\":\"sep\",\"inlets\":[\"gas A\",\"gas B\"]},"
        + "{\"type\":\"Cooler\",\"name\":\"oil cooler\",\"inlet\":\"sep.oilOut\"}");

    assertEquals("TOO_MANY_INLETS", onlyIssue(validate(twoFeeds)).get("code").getAsString());
    assertEquals("UNKNOWN_OUTLET_PORT", onlyIssue(validate(wrongPort)).get("code").getAsString());
    for (String request : new String[] {twoFeeds, wrongPort}) {
      JsonObject reply = JsonParser.parseString(ProcessRunner.validateAndRun(request)).getAsJsonObject();
      assertEquals("error", reply.get("status").getAsString());
      assertEquals("failed", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
    }
  }

  @Test
  void unusedFeedGivesAWarningAndFreeOutletDoesNot() {
    String separator = ",{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"gas A\"}";
    JsonObject issue = onlyIssue(validate(area(FEEDS + separator)));
    assertEquals("UNUSED_FEED", issue.get("code").getAsString());
    assertEquals("warning", issue.get("severity").getAsString());
    assertTrue(issue.get("message").getAsString().contains("gas B"));

    String reply = ProcessRunner.validateAndRun(area(FEEDS + separator));
    assertTrue(JsonParser.parseString(reply).getAsJsonObject().getAsJsonObject("provenance").toString()
        .contains("'gas B' is not used"), reply);

    JsonObject complete = validate(
        area(FEEDS + ",{\"type\":\"Separator\",\"name\":\"sep\",\"inlets\":[\"gas A\",\"gas B\"]}"));
    assertEquals(0, complete.getAsJsonArray("issues").size(), complete::toString);
  }

  @Test
  void feedUsedInAnotherAreaIsNotReported() {
    String areas = "\"areas\":{\"wells\":"
        + area(FEEDS + ",{\"type\":\"Heater\",\"name\":\"heater\"," + "\"inlet\":\"gas A\"}") + ",\"plant\":"
        + area("{\"type\":\"Stream\",\"name\":\"tie-in\"},{\"type\":\"Separator\",\"name\":\"sep\","
            + "\"inlet\":\"tie-in\"}")
        + "}";
    String link = ",\"interAreaLinks\":[{\"sourceArea\":\"wells\",\"source\":\"gas B\",\"targetArea\":\"plant\","
        + "\"targetUnit\":\"sep\",\"targetInletIndex\":0}]";

    assertTrue(validate("{" + areas + "}").toString().contains("UNUSED_FEED"));
    assertFalse(validate("{" + areas + link + "}").toString().contains("UNUSED_FEED"));
  }
}
