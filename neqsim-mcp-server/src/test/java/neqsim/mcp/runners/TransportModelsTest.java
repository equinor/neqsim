package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.server.NeqSimTools;

/**
 * Checks transport-model selection, evidence and warnings through the public flash and sweep entry points.
 *
 * @author NeqSim
 * @version 1.0
 */
class TransportModelsTest {
  /**
   * The selected and default methods agree with the reference at the reported high-pressure hydrogen state.
   */
  @Test
  void hydrogenFlashReportsReferenceViscosityAndModels() {
    NeqSimTools tools = new NeqSimTools();
    JsonObject chosen = json(tools.runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null, null, null,
        "Muzny_mod", "H2Model"));
    assertEquals("success", chosen.get("status").getAsString(), chosen.toString());
    assertEquals(11.873e-6, gasViscosity(chosen), 0.12e-6);
    JsonObject models = modelAt(chosen.getAsJsonObject("flash"));
    assertEquals("Muzny_mod", models.get("viscosityModel").getAsString());
    assertEquals("H2Model", models.get("conductivityModel").getAsString());

    JsonObject defaults = json(tools.runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null, null, null));
    assertEquals(gasViscosity(chosen), gasViscosity(defaults), 1e-10);
    assertEquals("HydrogenDefaultViscosityMethod",
        modelAt(defaults.getAsJsonObject("flash")).get("viscosityModel").getAsString());
  }

  /**
   * Friction-theory calls return a numerical estimate with a visible applicability warning.
   */
  @Test
  void hydrogenFrictionTheoryDoesNotPassSilently() {
    JsonObject result = json(new NeqSimTools().runFlash("{\"hydrogen\":1}", 25, "C", 900, "bara", "SRK", "TP", null,
        null, null, "friction theory", null));
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(result.getAsJsonArray("warnings").toString().contains("not fitted for hydrogen and helium"));
    assertTrue(gasViscosity(result) > 30e-6);
  }

  /**
   * A pressure sweep returns dense-CO2 transport values and the methods at every row.
   */
  @Test
  void denseCarbonDioxideSweepExposesConductivityAndViscosity() {
    JsonObject result = json(new NeqSimTools().getPropertyTable("{\"CO2\":1}", "pressure", 80, "bara", 100, "bara", 10,
        "C", 2, "SRK", "CO2Model", "CO2Model"));
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(2, result.get("pointsConverged").getAsInt(), result.toString());
    JsonObject row = result.getAsJsonArray("table").get(1).getAsJsonObject();
    assertEquals("CO2Model", modelAt(row).get("viscosityModel").getAsString());
    assertEquals("CO2Model", modelAt(row).get("conductivityModel").getAsString());
    assertEquals(0.0982, row.get("liquidViscosity_cP").getAsDouble(), 0.001);
    assertTrue(row.get("liquidThermalConductivity_W_mK").getAsDouble() > 0.05);
  }

  /**
   * Unsupported names and incompatible mixtures do not return a default viscosity under the requested label.
   */
  @Test
  void unknownAndIncompatibleSelectionsFailClearly() {
    JsonObject unknown = json(FlashRunner.run("{\"components\":{\"hydrogen\":1},\"viscosityModel\":\"muzny\"}"));
    assertEquals("TRANSPORT_MODEL_ERROR",
        unknown.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
    assertFalse(unknown.has("fluid"));

    JsonObject invalidType = json(PropertyTableRunner.run("{\"components\":{\"CO2\":1},\"conductivityModel\":false}"));
    assertEquals("TRANSPORT_MODEL_ERROR", invalidType.get("code").getAsString());

    JsonObject mixture = json(
        FlashRunner.run("{\"components\":{\"hydrogen\":0.2,\"methane\":0.8},\"viscosityModel\":\"Muzny_mod\"}"));
    assertEquals("error", mixture.get("status").getAsString());
    assertTrue(mixture.toString().contains("supports pure hydrogen only"));

    JsonObject incompatibleSweep = json(PropertyTableRunner.run("{\"components\":{\"methane\":1},"
        + "\"conductivityModel\":\"CO2Model\",\"sweep\":\"pressure\",\"sweepFrom\":80,\"sweepTo\":100,"
        + "\"points\":2,\"fixedTemperature\":283.15}"));
    assertEquals("error", incompatibleSweep.get("status").getAsString());
    assertTrue(incompatibleSweep.toString().contains("supports pure CO2 only"));
  }

  /**
   * Both runner schemas advertise optional case-sensitive transport model choices.
   */
  @Test
  void schemasAdvertiseOptionalChoices() {
    for (String schemaText : new String[] {SchemaCatalog.flashInputSchema(),
        SchemaCatalog.propertyTableInputSchema()}) {
      JsonObject schema = json(schemaText);
      JsonObject props = schema.getAsJsonObject("properties");
      assertTrue(props.getAsJsonObject("viscosityModel").getAsJsonArray("enum").toString().contains("\"Muzny_mod\""));
      assertTrue(props.getAsJsonObject("conductivityModel").getAsJsonArray("enum").toString().contains("\"CO2Model\""));
      assertFalse(schema.getAsJsonArray("required").toString().contains("viscosityModel"));
    }
  }

  /**
   * Gets the first phase's transport-method description.
   *
   * @param container flash metadata or table row
   * @return methods attached to the first phase
   */
  private static JsonObject modelAt(JsonObject container) {
    return container.getAsJsonArray("transportModels").get(0).getAsJsonObject();
  }

  /**
   * Reads the gas viscosity from a flash result.
   *
   * @param result flash result
   * @return gas viscosity in Pa s
   */
  private static double gasViscosity(JsonObject result) {
    return result.getAsJsonObject("fluid").getAsJsonObject("properties").getAsJsonObject("gas")
        .getAsJsonObject("viscosity").get("value").getAsDouble();
  }

  /**
   * Parses an object from a runner response or schema.
   *
   * @param source JSON string
   * @return parsed object
   */
  private static JsonObject json(String source) {
    return JsonParser.parseString(source).getAsJsonObject();
  }
}
