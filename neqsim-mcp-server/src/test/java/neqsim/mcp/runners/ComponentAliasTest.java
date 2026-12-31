package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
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
      "2,2-DM-C7;2.2-DM-C7", "2,6-DM-C7;2.6-DM-C7", "1,1,3-TM-cy-C6;1.1.3-TM-cy-C6", "1,2,3-TMcyC6;1.2.3-TMcyC6",
      "1,2,3-TM-Benzene;1.2.3-TM-Benzene", "3-M-4,4-DE-heptane;3-M-4.4-DE-heptane",
      "1,2,4-TMcyC6;1.2.4-TMcyC6"}, delimiter = ';')
  void legacyCatalogLocantsResolveToDatabaseName(String catalogName, String canonical) {
    assertTrue(ComponentQuery.isValid(catalogName));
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

  /**
   * Components of refrigeration, amine and flue gas cases must be accepted (NeqSim-Colab issue 653).
   *
   * @param name component or common formula
   * @param canonical database name
   */
  @ParameterizedTest
  @CsvSource({"ammonia, ammonia", "NH3, ammonia", "MEA, MEA", "SO2, SO2", "NO2, NO2", "ethylene, ethylene",
      "ethene, ethylene", "propene, propene", "propylene, propene", "C3H6, propene", "asphaltene, asphaltene",
      "sulfur(S8), sulfur(S8)"})
  void databaseComponentsAreAccepted(String name, String canonical) {
    assertTrue(ComponentQuery.isValid(name), name);
    assertTrue(ComponentQuery.search(name).contains("\"" + canonical + "\""), ComponentQuery.search(name));
  }

  /** Every listed name must work in a fluid. */
  @Test
  void everyListedNameCanBeAddedToAFluid() {
    assertTrue(ComponentQuery.getAllNames().size() > 330);
    for (String name : ComponentQuery.getAllNames()) {
      SystemSrkEos fluid = new SystemSrkEos(300.0, 1.0);
      fluid.addComponent(name, 1.0);
      assertEquals(1, fluid.getNumberOfComponents(), name);
      assertTrue(ComponentQuery.isValid(name), name);
    }
  }

  /**
   * A suggestion must never be another substance.
   *
   * @param name name that is not accepted
   * @param message text of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {"SOx; Unknown component: 'SOx'", "CO3; Unknown component: 'CO3'",
      "metane; Unknown component: 'metane'. Did you mean 'methane'?", "n-dekane; Unknown component: 'n-dekane'",
      "nC61; Unknown component: 'nC61'",
      "HNO3; Component 'HNO3' has no usable critical data in the NeqSim database. Use 'nitric acid' for the same substance",
      "N2O5; Component 'N2O5' has no usable critical data in the NeqSim database"})
  void suggestionsAreSpellingMistakesOnly(String name, String message) {
    assertFalse(ComponentQuery.isValid(name));
    assertEquals(message, ComponentQuery.unknownMessage(name));
  }

  /**
   * Checks that corrected critical data make all eight small molecules available to MCP callers under their actual
   * database identities. Reference temperatures are documented in the component database guide.
   *
   * @param name exact database component name
   * @param criticalTemperature expected critical temperature in K
   */
  @ParameterizedTest
  @CsvSource({"NO, 180.0", "SO3, 491.0", "HCN, 456.8", "CS2, 552.0", "CH2O, 408.0", "N2H4, 653.0", "C2H4O, 468.92",
      "C2H4, 282.35"})
  void correctedSmallMoleculesAreAccepted(String name, double criticalTemperature) {
    assertTrue(ComponentQuery.isValid(name), name);
    assertEquals(name, ComponentQuery.closestMatch(name));
    JsonObject result = JsonParser.parseString(ComponentQuery.getInfo(name)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject component = result.getAsJsonObject("component");
    assertEquals(name, component.get("name").getAsString());
    assertEquals(criticalTemperature, component.get("criticalTemperature_C").getAsDouble() + 273.15, 1.0e-6);
  }

  /** Vapour pressure of ammonia at 300 K: 10.61 bara in CoolProp, 10.78 with SRK in the issue. */
  @Test
  void ammoniaCanBeFlashed() {
    String request = "{\"components\":{\"NH3\":1.0},\"temperature\":{\"value\":300,\"unit\":\"K\"},"
        + "\"pressure\":{\"value\":%s,\"unit\":\"bara\"},\"model\":\"SRK\",\"flashType\":\"TP\"}";
    assertTrue(FlashRunner.run(String.format(request, "10.4")).replaceAll("\\s", "").contains("\"phases\":[\"gas\"]"));
    String liquid = FlashRunner.run(String.format(request, "11.2")).replaceAll("\\s", "");
    assertFalse(liquid.contains("\"phases\":[\"gas\"]"), liquid);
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
  @Tag("slow")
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
