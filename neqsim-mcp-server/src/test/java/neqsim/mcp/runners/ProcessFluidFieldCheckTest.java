package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.mcp.catalog.SchemaCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks that misspelled fluid fields cannot silently change the calculated case.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ProcessFluidFieldCheckTest {
  private static final String FLUID = "{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
      + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.85,\"ethane\":0.1,\"propane\":0.05}}";
  private static final String FEED = "{\"type\":\"Stream\",\"name\":\"feed\","
      + "\"properties\":{\"flowRate\":[1000.0,\"kg/hr\"]}}";

  /**
   * Parses a tool result.
   *
   * @param json result text
   * @return result object
   */
  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /**
   * Builds a single-feed process.
   *
   * @param fluid fluid JSON
   * @return process JSON
   */
  private static String process(String fluid) {
    return "{\"fluid\":" + fluid + ",\"process\":[" + FEED + "]}";
  }

  /**
   * Reads the quality gate.
   *
   * @param response tool result
   * @return verdict
   */
  private static String verdict(JsonObject response) {
    return response.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /**
   * Requires both the input path and suggested field name.
   *
   * @param issues validation findings
   * @param path qualified misspelled name
   * @param suggestion expected correct name
   */
  private static void assertWarning(JsonArray issues, String path, String suggestion) {
    assertTrue(issues.asList().stream().map(e -> e.getAsJsonObject())
        .anyMatch(issue -> "UNKNOWN_PROCESS_FLUID_FIELD".equals(issue.get("code").getAsString())
            && issue.get("message").getAsString().contains(path)
            && issue.get("message").getAsString().contains("'" + suggestion + "'")),
        issues.toString());
  }

  /**
   * Misspelled fields produce a diagnostic without rewriting the calculation.
   *
   * @param expected correct name
   * @param misspelled misspelled field
   */
  @ParameterizedTest
  @CsvSource({"pressure,pressur", "temperature,temperatur", "mixingRule,mixingRul", "model,mode"})
  void misspelledFluidFieldIsVisibleInPreflightAndExecution(String expected, String misspelled) {
    String input = process(FLUID.replace("\"" + expected + "\"", "\"" + misspelled + "\""));
    JsonObject preflight = parse(Validator.validate(input));
    assertTrue(preflight.get("valid").getAsBoolean());
    assertWarning(preflight.getAsJsonArray("issues"), "fluid." + misspelled, expected);
    JsonObject result = parse(ProcessRunner.run(input));
    assertEquals("success", result.get("status").getAsString());
    assertEquals("warning", verdict(result));
    assertWarning(result.getAsJsonArray("validationIssues"), "fluid." + misspelled, expected);
    assertTrue(result.getAsJsonArray("warnings").toString().contains("fluid." + misspelled));
    if ("pressure".equals(expected)) {
      assertEquals(1.01325,
          result.getAsJsonObject("processDefinition").getAsJsonObject("fluid").get("pressure").getAsDouble(), 1.0e-8);
    }
  }

  /** Correct canonical fields and supported aliases remain valid. */
  @Test
  void canonicalAndSupportedLegacyFieldsDoNotWarn() {
    for (String fluid : new String[] {FLUID, FLUID.replace("\"temperature\":298.15", "\"temperature_C\":25.0")
        .replace("\"pressure\":50.0", "\"pressure_bara\":50.0")}) {
      String input = process(fluid);
      assertFalse(Validator.validate(input).contains("UNKNOWN_PROCESS_FLUID_FIELD"));
      JsonObject result = parse(ProcessRunner.run(input));
      assertEquals("passed", verdict(result));
      assertEquals(50.0,
          result.getAsJsonObject("processDefinition").getAsJsonObject("fluid").get("pressure").getAsDouble(), 1.0e-8);
    }
  }

  /** Nested named fluids retain their qualified area and fluid name. */
  @Test
  void namedFluidAndAreaAreQualifiedWithoutTreatingNamesAsFields() {
    String input = "{\"areas\":{\"area-A\":{\"fluids\":{\"feed-template\":"
        + FLUID.replace("\"pressure\"", "\"pressur\"") + "},\"process\":["
        + FEED.replace("\"properties\"", "\"fluidRef\":\"feed-template\",\"properties\"") + "]}}}";
    JsonObject preflight = parse(Validator.validate(input));
    assertTrue(preflight.get("valid").getAsBoolean(), preflight.toString());
    assertWarning(preflight.getAsJsonArray("issues"), "fluids.feed-template.pressur", "pressure");
    assertTrue(preflight.toString().contains("Area 'area-A'"));
    JsonObject result = parse(ProcessRunner.run(input));
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", verdict(result));
    assertWarning(result.getAsJsonArray("validationIssues"), "fluids.feed-template.pressur", "pressure");
  }

  /** Preflight errors take priority over a field warning. */
  @Test
  void realValidationErrorIsNotDowngradedByTypo() {
    String input = process(FLUID.replace("\"pressure\"", "\"pressur\"").replace("methane", "not_a_component"));
    JsonObject result = parse(ProcessRunner.run(input));
    assertEquals("error", result.get("status").getAsString());
    assertEquals("failed", verdict(result));
  }

  /**
   * Prevents the fluid-field check drifting from the builder's directly consumed fields.
   *
   * @throws IOException if the builder source cannot be read
   */
  @Test
  void advertisedFluidFieldNamesMatchBuilder() throws IOException {
    Path builder = Path.of("src/main/java/neqsim/process/processmodel/JsonProcessBuilder.java");
    if (!Files.isRegularFile(builder)) {
      builder = Path.of("..").resolve(builder);
    }
    String source = Files.readString(builder);
    Matcher matcher = Pattern.compile("fluidDef\\.(?:has|get|getAsJsonArray|getAsJsonObject)\\(\"([^\"]+)\"\\)")
        .matcher(source);
    Set<String> consumed = new HashSet<>();
    while (matcher.find()) {
      consumed.add(matcher.group(1));
    }
    assertFalse(consumed.isEmpty());
    Set<String> advertised = parse(SchemaCatalog.processInputSchema()).getAsJsonObject("properties")
        .getAsJsonObject("fluid").getAsJsonObject("properties").keySet();
    assertEquals(consumed, advertised);
  }

}
