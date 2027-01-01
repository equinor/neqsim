package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Regression for the temperature and pressure units accepted by runPipeline (Colab #744).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipelineConditionUnitsTest {
  /**
   * Creates a JSON scalar or value-with-unit from the supplied text.
   *
   * @param json JSON value
   * @return parsed element
   */
  private static JsonElement value(String json) {
    return JsonParser.parseString(json);
  }

  /**
   * Runs a small, single-phase gas line using the supplied condition specifications.
   *
   * @param solver pipeline solver
   * @param temperature temperature JSON
   * @param pressure pressure JSON
   * @return runner response
   */
  private static JsonObject run(String solver, String temperature, String pressure) {
    String json = "{\"solver\":\"" + solver + "\",\"detailLevel\":\"SUMMARY\",\"components\":{\"methane\":1},"
        + "\"temperature\":" + temperature + ",\"pressure\":" + pressure
        + ",\"flowRate\":{\"value\":1000,\"unit\":\"kg/hr\"},"
        + "\"pipe\":{\"diameter_m\":0.2,\"length_m\":1000,\"roughness_m\":1e-5,\"numberOfIncrements\":10}}";
    return JsonParser.parseString(PipelineRunner.run(json)).getAsJsonObject();
  }

  /** Bare values and omitted unit members retain their default K and bara conventions. */
  @Test
  void defaultsAreUnchanged() {
    assertEquals(300.0, PipelineRunner.parseTemperature(value("300")), 1e-12);
    assertEquals(300.0, PipelineRunner.parseTemperature(value("{\"value\":300}")), 1e-12);
    assertEquals(50.0, PipelineRunner.parsePressure(value("50")), 1e-12);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":50}")), 1e-12);
  }

  /** The schema's Celsius, Fahrenheit, Kelvin and Rankine have the same absolute temperature. */
  @Test
  void allTemperatureUnitsUseTheSameState() {
    assertEquals(300.0, PipelineRunner.parseTemperature(value("{\"value\":300,\"unit\":\"K\"}")), 1e-10);
    assertEquals(300.0, PipelineRunner.parseTemperature(value("{\"value\":26.85,\"unit\":\"C\"}")), 1e-10);
    assertEquals(300.0, PipelineRunner.parseTemperature(value("{\"value\":80.33,\"unit\":\"F\"}")), 1e-10);
    assertEquals(300.0, PipelineRunner.parseTemperature(value("{\"value\":540,\"unit\":\"R\"}")), 1e-10);
  }

  /** Absolute psi and psia use the bar conversion, not the number of psi in one atmosphere. */
  @Test
  void allPressureUnitsUseTheSameState() {
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":50,\"unit\":\"bara\"}")), 1e-10);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":48.98675,\"unit\":\"barg\"}")), 1e-10);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":5000000,\"unit\":\"Pa\"}")), 1e-10);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":5000,\"unit\":\"kPa\"}")), 1e-10);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":5,\"unit\":\"MPa\"}")), 1e-10);
    // 50 bar / 0.0689475729 bar per psi. The shared flash parser rounds that conversion to 0.0689476.
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":725.18868865,\"unit\":\"psi\"}")), 3e-5);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":725.18868865,\"unit\":\"psia\"}")), 3e-5);
    assertEquals(50.0, PipelineRunner.parsePressure(value("{\"value\":49.34616334,\"unit\":\"atm\"}")), 1e-7);
  }

  /** An explicit unsupported unit is not the same thing as an absent unit. */
  @Test
  void unknownUnitsCannotBeParsedAsKelvinOrBar() {
    assertThrows(IllegalArgumentException.class,
        () -> PipelineRunner.parseTemperature(value("{\"value\":300,\"unit\":\"degC\"}")));
    assertThrows(IllegalArgumentException.class,
        () -> PipelineRunner.parsePressure(value("{\"value\":50,\"unit\":\"psig\"}")));
  }

  /** Both hydraulic solvers reject invalid units before computing an outlet. */
  @Test
  void wrongUnitsReturnInputErrorInBothSolvers() {
    for (String solver : new String[] {"beggsBrill", "twoFluid"}) {
      JsonObject temperature = run(solver, "{\"value\":300,\"unit\":\"degC\"}", "50");
      assertEquals("error", temperature.get("status").getAsString(), temperature.toString());
      assertTrue(temperature.toString().contains("degC"), temperature.toString());
      assertTrue(temperature.toString().contains("INPUT_ERROR"), temperature.toString());
      JsonObject pressure = run(solver, "300", "{\"value\":50,\"unit\":\"psig\"}");
      assertEquals("error", pressure.get("status").getAsString(), pressure.toString());
      assertTrue(pressure.toString().contains("psig"), pressure.toString());
      assertTrue(pressure.toString().contains("INPUT_ERROR"), pressure.toString());
    }
  }

  /** Equivalent schema-approved representations give the same pipeline inlet and outlet state. */
  @Test
  void rankineAndPsiaGiveTheSamePipelineInletAndOutlet() {
    JsonObject base = run("beggsBrill", "300", "50");
    JsonObject converted = run("beggsBrill", "{\"value\":540,\"unit\":\"R\"}",
        "{\"value\":725.18868865,\"unit\":\"psia\"}");
    assertEquals("success", base.get("status").getAsString(), base.toString());
    assertEquals("success", converted.get("status").getAsString(), converted.toString());
    JsonObject a = base.getAsJsonObject("data");
    JsonObject b = converted.getAsJsonObject("data");
    for (String name : new String[] {"inletPressure_bara", "outletPressure_bara", "inletTemperature_C",
        "outletTemperature_C"}) {
      assertEquals(a.get(name).getAsDouble(), b.get(name).getAsDouble(), 1e-4, name);
    }
  }
}
