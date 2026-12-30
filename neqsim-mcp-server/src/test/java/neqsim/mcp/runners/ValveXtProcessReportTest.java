package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Checks the public process reply and canonical replay of the basic IEC gas sizing provenance.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ValveXtProcessReportTest {
  /** The default gas sizing is reported as a warning, including after canonical replay. */
  @Test
  void legacyFactorIsNotSilentlyQualified() {
    JsonObject reply = run(model("methane", "'valveSizingStandard':'IEC 60534'"));
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", verdict(reply), reply::toString);
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("legacy xT"), reply::toString);
    assertTrue(reply.getAsJsonArray("validationIssues").toString().contains("VALVE_XT_DEFAULT"));
    assertTrue(basis(reply).get("xTFromDefault").getAsBoolean());
    assertEquals(0.137, basis(reply).get("xT").getAsDouble(), 0.0);
    JsonObject replay = run(reply.get("processDefinition").toString());
    assertEquals("warning", verdict(replay), replay::toString);
    assertTrue(basis(replay).get("xTFromDefault").getAsBoolean());
  }

  /** The user may explicitly provide even the legacy number, independent of JSON member order. */
  @Test
  void explicitFactorSurvivesMethodSelectionAndReplay() {
    for (String params : new String[] {"'valveSizingStandard':'IEC 60534','xT':0.75",
        "'xT':0.75,'valveSizingStandard':'IEC 60534'", "'xT':0.137,'valveSizingStandard':'IEC 60534'"}) {
      double expected = params.contains("0.137") ? 0.137 : 0.75;
      JsonObject reply = run(model("methane", params));
      assertEquals("success", reply.get("status").getAsString(), reply::toString);
      assertEquals("passed", verdict(reply), reply::toString);
      assertEquals(expected, basis(reply).get("xT").getAsDouble(), 0.0);
      assertFalse(basis(reply).get("xTFromDefault").getAsBoolean());
      assertFalse(basis(reply).has("xTWarning"));
      JsonObject replay = run(reply.get("processDefinition").toString());
      assertEquals("passed", verdict(replay), replay::toString);
      assertEquals(expected, basis(replay).get("xT").getAsDouble(), 0.0);
      assertFalse(basis(replay).get("xTFromDefault").getAsBoolean());
    }
  }

  /** Invalid trim factors are reported as rejected input, rather than being accepted as vendor data. */
  @Test
  void invalidFactorIsRejectedBeforeSolve() {
    for (String value : new String[] {"0", "1.01", "-0.1", "'0.75'"}) {
      JsonObject reply = run(model("methane", "'valveSizingStandard':'IEC 60534','xT':" + value));
      assertEquals("error", reply.get("status").getAsString(), reply::toString);
      assertTrue(reply.getAsJsonArray("errors").toString().contains("PROPERTY_NOT_APPLIED"), reply::toString);
      assertTrue(reply.getAsJsonArray("errors").toString().contains("Error setting 'xT'"), reply::toString);
      assertFalse(reply.has("designReport"), reply::toString);
    }
  }

  /** Multi-area process results qualify only the gas area using inherited xT. */
  @Test
  void multiAreaWarningNamesAffectedArea() {
    String definition = "{\"areas\":{\"gas\":" + model("methane", "'valveSizingStandard':'IEC 60534'") + ",\"liquid\":"
        + model("water", "'valveSizingStandard':'IEC 60534'") + "}}";
    JsonObject reply = run(definition);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals("warning", verdict(reply), reply::toString);
    String warnings = reply.getAsJsonArray("warnings").toString();
    assertTrue(warnings.contains("gas: VALVE_XT_DEFAULT"), reply::toString);
    assertFalse(warnings.contains("liquid: VALVE_XT_DEFAULT"), reply::toString);
  }

  /** A liquid-only valve is not assigned gas sizing evidence or a default-xT warning. */
  @Test
  void liquidDoesNotReceiveGasWarning() {
    JsonObject reply = run(model("water", "'valveSizingStandard':'IEC 60534'"));
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertFalse(reply.toString().contains("VALVE_XT_DEFAULT"), reply::toString);
    assertFalse(reply.toString().contains("currentIecGasSizingBasis"), reply::toString);
  }

  /**
   * Builds the same inlet and outlet pressures for gas or liquid and configures the sizing method.
   *
   * @param component single fluid component
   * @param params valve mechanical design JSON member text
   * @return process definition
   */
  private static String model(String component, String params) {
    return ("{'fluid':{'model':'SRK','temperature':298.15,'pressure':80.0,'mixingRule':'classic'," + "'components':{'"
        + component + "':1.0}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[120000.0,'kg/hr']}},"
        + "{'type':'ThrottlingValve','name':'PCV','inlet':'feed','properties':{'outletPressure':[40.0,'bara'],"
        + "'mechanicalDesign':{" + params + "}}}]}").replace('\'', '"');
  }

  /**
   * Runs the public process route.
   *
   * @param definition process JSON
   * @return parsed response
   */
  private static JsonObject run(String definition) {
    return JsonParser.parseString(ProcessRunner.run(definition)).getAsJsonObject();
  }

  /**
   * Reads the verdict.
   *
   * @param reply public response
   * @return verdict
   */
  private static String verdict(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /**
   * Finds the valve sizing data without assuming a report array index.
   *
   * @param reply public response
   * @return current gas sizing basis
   */
  private static JsonObject basis(JsonObject reply) {
    for (com.google.gson.JsonElement element : reply.getAsJsonObject("designReport").getAsJsonArray("equipment")) {
      JsonObject unit = element.getAsJsonObject();
      if (unit.get("name").getAsString().equals("PCV")) {
        JsonObject basis = unit.getAsJsonObject("sizingData").getAsJsonObject("currentIecGasSizingBasis");
        assertNotNull(basis, "Missing current gas sizing basis");
        return basis;
      }
    }
    throw new AssertionError("No valve sizing data");
  }
}
