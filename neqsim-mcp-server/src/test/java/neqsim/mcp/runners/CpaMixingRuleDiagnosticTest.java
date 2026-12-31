package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests mixing-rule diagnostics in the flash response.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CpaMixingRuleDiagnosticTest {

  /** The reported wet CO₂ flash discloses the supplied rule and warns for the incompatible selection. */
  @Test
  void cpaClassicMixingRuleWarnsAndIsReported() {
    String request = """
        {"model":"CPA","temperature":{"value":5,"unit":"C"},
         "pressure":{"value":100,"unit":"bara"},"flashType":"TP","mixingRule":"%s",
         "components":{"CO2":0.9576,"nitrogen":0.01995,"oxygen":0.0049875,
         "argon":0.0049875,"methane":0.0069825,"hydrogen":0.0029925,"water":0.0025}}
        """;
    JsonObject classic = JsonParser.parseString(FlashRunner.run(String.format(Locale.ROOT, request, "classic")))
        .getAsJsonObject();
    assertEquals("success", classic.get("status").getAsString(), classic.toString());
    assertEquals("warning", classic.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(classic.getAsJsonArray("warnings").toString().contains("CLASSIC_TX_CPA (10)"));
    assertEquals("CLASSIC", classic.getAsJsonObject("fluid").getAsJsonObject("conditions").getAsJsonObject("overall")
        .getAsJsonObject("mixing rule").get("value").getAsString());

    JsonObject cpa = JsonParser.parseString(FlashRunner.run(String.format(Locale.ROOT, request, "CLASSIC_TX_CPA")))
        .getAsJsonObject();
    assertEquals("success", cpa.get("status").getAsString(), cpa.toString());
    assertFalse(cpa.getAsJsonArray("warnings").toString().contains("without the CPA binary interaction parameters"));
    assertEquals("CLASSIC_TX_CPA", cpa.getAsJsonObject("fluid").getAsJsonObject("conditions").getAsJsonObject("overall")
        .getAsJsonObject("mixing rule").get("value").getAsString());
  }
}
