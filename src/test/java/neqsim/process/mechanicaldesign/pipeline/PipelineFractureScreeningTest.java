package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.mechanicaldesign.pipeline.DuctileFractureArrestScreening.Parameters;
import neqsim.process.mechanicaldesign.pipeline.DuctileFractureArrestScreening.Service;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Executable small JSON contracts and the native documentation example.
 *
 * @author NeqSim
 * @version 1.0
 */
class PipelineFractureScreeningTest extends NeqSimTest {
  /**
   * Executes both resource fixtures through the same bounded static entry points used by MCP.
   *
   * @throws Exception if a fixture cannot be read
   */
  @Test
  void smallStaticJsonFixturesCalculateBothNativeModels() throws Exception {
    Map<String, Object> curve = PipelineFractureScreening.calculateDecompression(resource("decompression-static.json"));
    assertEquals("CALCULATED", curve.get("status"));
    assertEquals("SUPPLIED_SINGLE_STATE_ONLY", curve.get("initialStateSelection"));
    assertEquals(5, curve.get("genericMcpTimeoutSeconds"));
    assertNotNull(curve.get("decompression"));
    Map<String, Object> fracture = PipelineFractureScreening
        .calculateFractureArrest(resource("fracture-arrest-static.json"));
    assertEquals("NUMERICAL_SCREENING_ONLY", fracture.get("status"));
    assertNotNull(fracture.get("fractureArrest"));
    JsonObject scalar = JsonParser
        .parseString(PipelineFractureScreening.calculateDecompressionJson(resource("decompression-static.json")))
        .getAsJsonObject();
    assertEquals("CALCULATED", scalar.get("status").getAsString());
  }

  /**
   * A declared unsupported service retains a curve but no qualified toughness result.
   *
   * @throws Exception if a fixture cannot be read
   */
  @Test
  void staticJsonRetainsReferralStatus() throws Exception {
    JsonObject input = JsonParser.parseString(resource("fracture-arrest-static.json")).getAsJsonObject();
    input.getAsJsonObject("parameters").addProperty("service", "HYDROGEN_SERVICE");
    Map<String, Object> result = PipelineFractureScreening.calculateFractureArrest(input.toString());
    assertEquals("REFERRAL_REQUIRED", result.get("status"));
    assertTrue(result.containsKey("decompression"));
    assertTrue(result.get("fractureArrest") instanceof Map);
    assertEquals(null, ((Map<?, ?>) result.get("fractureArrest")).get("minimumCorrectedCharpyJ"));
    JsonObject scalar = JsonParser.parseString(PipelineFractureScreening.calculateFractureArrestJson(input.toString()))
        .getAsJsonObject();
    assertTrue(scalar.getAsJsonObject("fractureArrest").get("minimumCorrectedCharpyJ").isJsonNull());
  }

  /**
   * Rejects missing mixing rules, malformed numbers, unbounded grids and arbitrary process/file fields.
   *
   * @throws Exception if a fixture cannot be read
   */
  @Test
  void staticJsonContractIsStrictAndBounded() throws Exception {
    String fixture = resource("decompression-static.json");
    JsonObject missingRule = JsonParser.parseString(fixture).getAsJsonObject();
    missingRule.getAsJsonObject("fluid").remove("mixingRuleNumber");
    assertThrows(IllegalArgumentException.class,
        () -> PipelineFractureScreening.calculateDecompression(missingRule.toString()));
    JsonObject tooLarge = JsonParser.parseString(fixture).getAsJsonObject();
    tooLarge.addProperty("intervals", 97);
    assertThrows(IllegalArgumentException.class,
        () -> PipelineFractureScreening.calculateDecompression(tooLarge.toString()));
    JsonObject file = JsonParser.parseString(fixture).getAsJsonObject();
    file.addProperty("processFile", "ignored-file-path");
    assertThrows(IllegalArgumentException.class,
        () -> PipelineFractureScreening.calculateDecompression(file.toString()));
    JsonObject stringPressure = JsonParser.parseString(fixture).getAsJsonObject();
    stringPressure.getAsJsonObject("fluid").addProperty("pressurePa", "4000000");
    assertThrows(IllegalArgumentException.class,
        () -> PipelineFractureScreening.calculateDecompression(stringPressure.toString()));
    JsonObject fractions = JsonParser.parseString(fixture).getAsJsonObject();
    fractions.getAsJsonObject("fluid").getAsJsonObject("components").addProperty("methane", 0.5);
    assertThrows(IllegalArgumentException.class,
        () -> PipelineFractureScreening.calculateDecompression(fractions.toString()));
  }

  /** Executes the complete Java snippet in the decompression/fracture guide. */
  @Test
  void nativeDocumentationExample() {
    SystemInterface fluid = new SystemSrkEos(315.0, 40.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculate(fluid, 500000.0, 64);
    Parameters inputs = new Parameters(0.6, 0.01, 359.0e6, 420.0e6, 207.0e9, 40.0, 8.0e-5, 2.75e-4, 1.0, 101325.0,
        Service.HYDROCARBON_GAS, "Synthetic example; APGA 2021 section 3.4 soil-backfill coefficient",
        "Explicit uncorrected example");
    DuctileFractureArrestScreening assessment = DuctileFractureArrestScreening.assess(curve, inputs);
    Map<String, Object> report = assessment.toMap();
    assertEquals("NUMERICAL_SCREENING_ONLY", report.get("status"));
    assertTrue(assessment.getChecks().get(0).isPassing());
  }

  /**
   * Reads a small public regression fixture with Java 8-compatible APIs.
   *
   * @param name fixture filename
   * @return UTF-8 JSON text
   * @throws Exception if the fixture is missing or cannot be read
   */
  private String resource(String name) throws Exception {
    try (InputStream input = getClass().getResourceAsStream("/pipeline/" + name);
        ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      assertNotNull(input, "fixture must be packaged");
      byte[] buffer = new byte[1024];
      int read;
      while ((read = input.read(buffer)) != -1) {
        output.write(buffer, 0, read);
      }
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }
}
