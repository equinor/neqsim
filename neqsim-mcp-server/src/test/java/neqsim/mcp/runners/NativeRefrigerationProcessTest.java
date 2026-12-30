package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Contract from public process runner through native refrigeration and canonical result replay.
 *
 * @author NeqSim
 * @version 1.0
 */
class NativeRefrigerationProcessTest {
  private static final String REQUEST = """
      {"process":[
      {"type":"RefrigerationSystem","name":"cold","properties":{"refrigerant":"ethane","condensingTemperature_C":-10.0,
       "levels":[{"name":"cold level","evaporatingTemperature_C":-65.0,"loads":[{"name":"duty","duty_kW":1000.0}]}]}},
      {"type":"RefrigerationSystem","name":"warm","properties":{"refrigerant":"propane","condensingTemperature_C":35.0,
       "levels":[{"name":"warm level","evaporatingTemperature_C":-15.0,"loads":[{"cascadeCondenserOf":"cold"}]}]}}]}
      """;

  /** The documented native input needs no unrelated default fluid, and both circuits report their duties and states. */
  @Test
  void runAndReplayNativeCascade() {
    JsonObject schema = JsonParser.parseString(SchemaCatalog.getSchema("run_process", "input")).getAsJsonObject();
    assertTrue(schema.has("x-refrigerationSystem"));
    JsonObject validation = JsonParser.parseString(Validator.validate(REQUEST)).getAsJsonObject();
    assertTrue(validation.get("valid").getAsBoolean(), validation::toString);
    assertEquals(0, validation.getAsJsonArray("issues").size(), validation::toString);
    JsonObject out = JsonParser.parseString(ProcessRunner.validateAndRun(REQUEST)).getAsJsonObject();
    assertEquals("success", out.get("status").getAsString(), out::toString);
    JsonObject report = out.getAsJsonObject("report");
    JsonObject cold = report.getAsJsonObject("cold").getAsJsonObject("results");
    JsonObject warm = report.getAsJsonObject("warm").getAsJsonObject("results");
    assertEquals(1000.0, cold.get("refrigerationDuty_kW").getAsDouble(), 1.0e-7);
    assertEquals(cold.get("condenserDuty_kW").getAsDouble(), warm.get("refrigerationDuty_kW").getAsDouble(), 1.0e-7);
    assertEquals(1000.0 + cold.get("compressorPower_kW").getAsDouble() + warm.get("compressorPower_kW").getAsDouble(),
        warm.get("condenserDuty_kW").getAsDouble(), 1.0e-7);
    JsonObject canonical = out.getAsJsonObject("processDefinition");
    assertTrue(canonical.toString().contains("cascadeCondenserOf"), canonical::toString);
    JsonObject replay = JsonParser.parseString(ProcessRunner.validateAndRun(canonical.toString())).getAsJsonObject();
    assertEquals("success", replay.get("status").getAsString(), replay::toString);
    assertEquals(warm.get("condenserDuty_kW").getAsDouble(), replay.getAsJsonObject("report").getAsJsonObject("warm")
        .getAsJsonObject("results").get("condenserDuty_kW").getAsDouble(), 1.0e-6);
    assertTrue(report.getAsJsonObject("cold").getAsJsonObject("condenserOutlet").has("enthalpy_kJ_per_kg"));
  }

  /** Failure must not be reported as a successful partially empty process. */
  @Test
  void badCascadeSourceFailsRun() {
    String invalid = REQUEST.replace("Of\":\"cold", "Of\":\"missing");
    JsonObject validation = JsonParser.parseString(Validator.validate(invalid)).getAsJsonObject();
    assertTrue(!validation.get("valid").getAsBoolean(), validation::toString);
    assertTrue(validation.toString().contains("INVALID_REFRIGERATION_CONFIGURATION"), validation::toString);
    JsonObject out = JsonParser.parseString(ProcessRunner.validateAndRun(invalid)).getAsJsonObject();
    assertEquals("error", out.get("status").getAsString(), out::toString);
    assertEquals("failed", out.getAsJsonObject("qualityGate").get("verdict").getAsString(), out::toString);
  }
}
