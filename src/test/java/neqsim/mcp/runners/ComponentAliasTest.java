package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verifies that MCP component lookup and process validation accept the engine's exact aliases.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ComponentAliasTest {

  /**
   * Checks supported aliases against the actual component created by the thermodynamic engine.
   *
   * @param alias user-supplied component name
   * @param canonical expected database component name
   */
  @ParameterizedTest
  @CsvSource(value = {"n-decane;nC10", "' N-DECANE ';nC10", "nC7;n-heptane", "isobutane;i-butane", "co2;CO2",
      "carbon dioxide;CO2", "hydrogen sulfide;H2S", "2,2,4-trimethylpentane;224-TM-C5"}, delimiter = ';')
  void supportedAliasesPreserveComponentIdentity(String alias, String canonical) {
    SystemSrkEos fluid = new SystemSrkEos(333.15, 50.0);
    fluid.addComponent(alias, 1.0);
    fluid.setMixingRule("classic");
    assertEquals(canonical, fluid.getComponent(0).getComponentName());
    assertTrue(ComponentQuery.isValid(alias), alias);
    assertEquals(canonical, ComponentQuery.closestMatch(alias));

    JsonObject canonicalInfo = JsonParser.parseString(ComponentQuery.getInfo(canonical)).getAsJsonObject();
    JsonObject aliasInfo = JsonParser.parseString(ComponentQuery.getInfo(alias)).getAsJsonObject();
    assertEquals("success", aliasInfo.get("status").getAsString(), aliasInfo.toString());
    assertEquals(canonicalInfo.getAsJsonObject("component"), aliasInfo.getAsJsonObject("component"));

    JsonObject search = JsonParser.parseString(ComponentQuery.search(alias)).getAsJsonObject();
    int canonicalMatches = 0;
    for (JsonElement match : search.getAsJsonArray("components")) {
      if (canonical.equals(match.getAsString())) {
        canonicalMatches++;
      }
    }
    assertEquals(1, canonicalMatches, search.toString());
  }

  /**
   * Preserves legacy comma-separated catalog names while returning the actual database identity.
   *
   * @param catalogName name used by the component catalog
   * @param canonical name stored in the thermodynamic database
   */
  @ParameterizedTest
  @CsvSource(value = {"1,2-DM-cyC5;1.2-DM-cyC5", "1,3-dDM-cyC5;1.3-dDM-cyC5", "2,3-DM-C6;2.3-DM-C6",
      "2,2-DM-C7;2.2-DM-C7", "2,6-DM-C7;2.6-DM-C7", "1,1,3-TM-cy-C6;1.1.3-TM-cy-C6",
      "1,2,3-TMcyC6;1.2.3-TMcyC6", "1,2,3-TM-Benzene;1.2.3-TM-Benzene",
      "3-M-4,4-DE-heptane;3-M-4.4-DE-heptane", "1,2,4-TMcyC6;1.2.4-TMcyC6"}, delimiter = ';')
  void legacyCatalogLocantsResolveToDatabaseName(String catalogName, String canonical) {
    assertTrue(ComponentQuery.getAllNames().contains(catalogName));
    supportedAliasesPreserveComponentIdentity(catalogName, canonical);
    assertTrue(ComponentQuery.isValid(canonical));
    assertEquals(canonical, ComponentQuery.closestMatch(canonical));
    JsonObject info = JsonParser.parseString(ComponentQuery.getInfo(canonical)).getAsJsonObject();
    assertEquals("success", info.get("status").getAsString(), info.toString());
    assertEquals(canonical, info.getAsJsonObject("component").get("name").getAsString());
  }

  /**
   * Keeps spelling suggestions and ambiguous stereoisomers outside accepted component identity.
   *
   * @param name unsupported component input
   */
  @ParameterizedTest
  @ValueSource(strings = {"n-dekane", "metane", "n-water", "n-isobutane", "1,2-dimethylcyclohexane", "", " ",
      "unobtainium"})
  void unknownNamesAreNotAcceptedAsAliases(String name) {
    assertFalse(ComponentQuery.isValid(name), name);
    JsonObject info = JsonParser.parseString(ComponentQuery.getInfo(name)).getAsJsonObject();
    assertEquals("error", info.get("status").getAsString(), info.toString());
  }

  /** Checks both flash input and process fluid blocks through the shared preflight validator. */
  @Test
  void preflightAcceptsEngineAliases() {
    String fluid = "{\"model\":\"CPA\",\"temperature\":333.15,\"pressure\":50,\"mixingRule\":10,"
        + "\"multiPhaseCheck\":true,\"components\":{\"methane\":0.28,\"n-decane\":0.32,\"water\":0.4}}";
    JsonObject flashValidation = JsonParser.parseString(Validator.validate(fluid)).getAsJsonObject();
    assertTrue(flashValidation.get("valid").getAsBoolean(), flashValidation.toString());

    String process = "{\"fluid\":" + fluid + ",\"process\":[{\"type\":\"Stream\",\"name\":\"feed\"}]}";
    JsonObject processValidation = JsonParser.parseString(Validator.validate(process)).getAsJsonObject();
    assertTrue(processValidation.get("valid").getAsBoolean(), processValidation.toString());
  }

  /** Reproduces three-phase process execution through the same core runner used by the MCP tool. */
  @Test
  void threePhaseProcessMatchesCanonicalComponent() {
    String json = "{\"fluid\":{\"model\":\"CPA\",\"temperature\":333.15,\"pressure\":50,"
        + "\"mixingRule\":10,\"multiPhaseCheck\":true,"
        + "\"components\":{\"methane\":0.28,\"n-decane\":0.32,\"water\":0.4}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
        + "{\"type\":\"ThreePhaseSeparator\",\"name\":\"separator\",\"inlet\":\"feed\"}]}";
    JsonObject aliasResult = JsonParser.parseString(ProcessRunner.validateAndRun(json)).getAsJsonObject();
    assertEquals("success", aliasResult.get("status").getAsString(), aliasResult.toString());
    JsonObject canonicalResult = JsonParser.parseString(ProcessRunner.validateAndRun(json.replace("n-decane", "nC10")))
        .getAsJsonObject();
    assertEquals("success", canonicalResult.get("status").getAsString(), canonicalResult.toString());
    JsonObject aliasReport = aliasResult.getAsJsonObject("report");
    JsonObject canonicalReport = canonicalResult.getAsJsonObject("report");
    assertNotNull(aliasReport);
    assertNotNull(canonicalReport);
    assertTrue(aliasReport.has("separator"), aliasReport.toString());
    assertFalse(aliasReport.getAsJsonObject("separator").entrySet().isEmpty());
    assertTrue(canonicalReport.has("separator"), canonicalReport.toString());
    assertFalse(canonicalReport.getAsJsonObject("separator").entrySet().isEmpty());
    assertEquals(canonicalReport, aliasReport);
  }
}
