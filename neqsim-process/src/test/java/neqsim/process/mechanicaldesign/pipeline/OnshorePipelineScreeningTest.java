package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Strict adapter and documented input examples for the native B31/hydrotest APIs.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class OnshorePipelineScreeningTest {
  /** Checks executes documented b31 input with native values and provenance. */
  @Test
  void executesDocumentedB31InputWithNativeValuesAndProvenance() throws Exception {
    Map<String, Object> result = OnshorePipelineScreening.calculateB318(fixture("onshore_project_basis.json"));
    assertEquals("CALCULATED_REVIEW_REQUIRED", result.get("status"));
    AsmePipelineAssessment value = (AsmePipelineAssessment) result.get("value");
    assertEquals(-20.294908341416101, value.getLongitudinalStressMPa(), 1.0e-11);
    assertTrue(result.toString().contains("Code-table verification"));
    assertEquals(Boolean.TRUE, result.get("engineeringApprovalRequired"));
  }

  /** Checks rejects unknown fields numeric strings fractional classes and nonfinite values. */
  @Test
  void rejectsUnknownFieldsNumericStringsFractionalClassesAndNonfiniteValues() throws Exception {
    JsonObject input = JsonParser.parseString(fixture("onshore_project_basis.json")).getAsJsonObject();
    input.addProperty("silentOverride", 0.8);
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(input.toString()));
    input.remove("silentOverride");
    input.getAsJsonObject("site").addProperty("locationClass", 1.5);
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(input.toString()));
    input.getAsJsonObject("site").addProperty("locationClass", 1);
    input.getAsJsonObject("pressures").addProperty("designPressureMPa", "10");
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(input.toString()));
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318("[]"));
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(null));
  }

  /** Checks rejects ambiguous malformed and excessively nested json. */
  @Test
  void rejectsAmbiguousMalformedAndExcessivelyNestedJson() throws Exception {
    String input = fixture("onshore_project_basis.json");
    String duplicate = input.replace("\"edition\":", "\"edition\":\"2022\",\"edition\":");
    assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(duplicate));
    for (String malformed : new String[] {input + "{}", "{\"x\": NaN}", "{x:1}", "{\"x\":[[[[[[[1]]]]]]]}",
        "{\"x\":1,}"}) {
      assertThrows(IllegalArgumentException.class, () -> OnshorePipelineScreening.calculateB318(malformed));
    }
    JsonObject result = JsonParser.parseString(OnshorePipelineScreening.calculateB318Json(input)).getAsJsonObject();
    assertEquals("CALCULATED_REVIEW_REQUIRED", result.get("status").getAsString());
  }

  /** Checks exposes bounded hydrotest evidence and thermal response. */
  @Test
  void exposesBoundedHydrotestEvidenceAndThermalResponse() throws Exception {
    String input = fixture("hydrotest_hold.json");
    Map<String, Object> summary = OnshorePipelineScreening.calculateHydrotest(input);
    assertEquals(1, summary.get("minimumSectionCount"));
    assertFalse(summary.toString().contains("spanId="), "Summary excludes unbounded endpoint rows");
    List<Map<String, Object>> rows = OnshorePipelineScreening.getHydrotestEndpoints(input, 0, 0, 1);
    assertEquals(1, rows.size());
    assertEquals(8.0, ((Number) rows.get(0).get("pressureMPa")).doubleValue(), 0.0);
    assertEquals(1, OnshorePipelineScreening.getHydrotestEndpoints(input, 0, 1, 1).size());
    assertTrue(OnshorePipelineScreening.getHydrotestEndpoints(input, 0, 2, 1).isEmpty());
    assertThrows(IllegalArgumentException.class,
        () -> OnshorePipelineScreening.getHydrotestEndpoints(input, 0, 0, 129));
    Map<String, Object> hold = OnshorePipelineScreening.calculateHydrotestThermal(input, 0, 12.0, 5.0, 210e-6, 4.5e-10,
        200e9, 0.3, 12e-6, true, "Synthetic liquid/material basis");
    assertEquals(0.26391143911439114, ((Number) hold.get("pressureRiseMPaPerK")).doubleValue(), 1.0e-14);
    assertEquals(Boolean.TRUE, hold.get("withinTestWindow"));
  }

  /**
   * @param name fixture filename
   * @return resource contents
   * @throws Exception if the fixture cannot be read
   */
  private static String fixture(String name) throws Exception {
    try (InputStreamReader reader = new InputStreamReader(
        OnshorePipelineScreeningTest.class.getResourceAsStream("/pipeline/" + name), StandardCharsets.UTF_8)) {
      StringBuilder text = new StringBuilder();
      char[] buffer = new char[2048];
      int count;
      while ((count = reader.read(buffer)) >= 0) {
        text.append(buffer, 0, count);
      }
      return text.toString();
    }
  }
}
