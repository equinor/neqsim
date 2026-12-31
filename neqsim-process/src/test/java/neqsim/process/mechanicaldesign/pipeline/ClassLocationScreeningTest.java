package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Facility;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BoundaryPolicy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Building;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BuildingKind;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.DevelopmentComparison;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Rules;

/**
 * Executable guide examples and strict String JSON facade contracts.
 *
 * @author NeqSim
 * @version 1.0
 */
class ClassLocationScreeningTest {
  /** Executes the guide's native example without a process model or hidden design-factor table. */
  @Test
  void executesDocumentedNativeStudy() {
    Rules rules = new Rules(1600.0, 200.0, 10, 45, 2, BoundaryPolicy.CONSERVATIVE_WINDOW, 200.0, 91.0, 200.0,
        "Synthetic metric project interpretation; separate ASME edition review required");
    List<Building> existing = Arrays.asList(
        new Building("housing-a", 1100.0, 20.0, 5, BuildingKind.OCCUPIED_BUILDING, "Synthetic existing survey"),
        new Building("housing-b", 1200.0, 200.0, 5, BuildingKind.OCCUPIED_BUILDING, "Synthetic existing survey"));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, existing, rules);
    DevelopmentComparison development = study.withDevelopment(Collections.singletonList(new Building("planned-unit",
        1250.0, -10.0, 1, BuildingKind.OCCUPIED_BUILDING, "Synthetic planned dwelling scenario")));
    assertEquals(10L, study.atChainage(1200.0).getGoverningBuildingCount());
    assertEquals(0L, study.atChainage(1200.0).getCountHeadroomBeforeNextClass());
    assertEquals(2, development.getFuture().atChainage(1200.0).getLocationClass());
    assertEquals(2700.0, development.getChangedLengthM(), 0.0);
  }

  /**
   * Exercises the same small fixture used by generic MCP without a Map return contract.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void scalarJsonFixturePreservesGeometryAndReviewStatus() throws Exception {
    JsonObject result = JsonParser
        .parseString(
            ClassLocationScreening.calculateJson(ClassLocationRouteDesignTest.fixture("class-location-static.json")))
        .getAsJsonObject();
    assertEquals("GEOMETRY_SCREENING_REQUIRES_CODE_AND_SURVEY_REVIEW", result.get("status").getAsString());
    assertTrue(result.get("engineeringApprovalRequired").getAsBoolean());
    assertEquals("EXTERNAL_REVIEW_REQUIRED", result.get("codeTableVerification").getAsString());
    assertEquals(2700.0, result.getAsJsonObject("development").get("changedLengthM").getAsDouble(), 0.0);
    JsonObject queried = result.getAsJsonArray("queryObservations").get(1).getAsJsonObject();
    assertEquals(10L, queried.get("governingBuildingCount").getAsLong());
    assertEquals(0L, queried.get("countHeadroomBeforeNextClass").getAsLong());
  }

  /**
   * Carries complete typed wall receipts through JSON and preserves null for an unresolved future class.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void optionalWallCasesPreserveIndependentMassAndIncompleteTotals() throws Exception {
    JsonObject input = JsonParser.parseString(ClassLocationRouteDesignTest.fixture("class-location-static.json"))
        .getAsJsonObject();
    JsonArray cases = new JsonArray();
    cases.add(ClassLocationRouteDesignTest.caseJson(1, 2, Facility.LINE_PIPE, 0.72));
    input.add("designCases", cases);
    JsonObject incomplete = JsonParser.parseString(ClassLocationScreening.calculateJson(input.toString()))
        .getAsJsonObject();
    assertTrue(incomplete.getAsJsonObject("existingDesign").get("totalSteelTonnes").getAsDouble() > 0.0);
    assertTrue(incomplete.getAsJsonObject("futureDesign").get("totalSteelTonnes").isJsonNull());
    assertTrue(incomplete.get("steelTonnageChange").isJsonNull());
    cases.add(ClassLocationRouteDesignTest.caseJson(2, 0, Facility.LINE_PIPE, 0.60));
    JsonObject complete = JsonParser.parseString(ClassLocationScreening.calculateJson(input.toString()))
        .getAsJsonObject();
    assertTrue(complete.get("steelTonnageChange").getAsDouble() > 0.0);
    JsonObject receipt = complete.getAsJsonObject("futureDesign").getAsJsonArray("segments").get(0).getAsJsonObject()
        .getAsJsonObject("receipt");
    assertEquals("CALCULATED_REVIEW_REQUIRED", receipt.get("status").getAsString());
    assertTrue(receipt.getAsJsonObject("value").get("allImplementedChecksPassing").getAsBoolean());
  }

  /**
   * Rejects ambiguous JSON, unknown fields, coerced numbers and an excessive input inventory.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void rejectsAmbiguousOrSilentlyCoercedInput() throws Exception {
    String fixture = ClassLocationRouteDesignTest.fixture("class-location-static.json");
    String duplicate = fixture.replace("\"routeLengthM\":", "\"routeLengthM\": 1, \"routeLengthM\":");
    for (String malformed : new String[] {duplicate, fixture + "{}", "{\"x\":[[[[[[[1]]]]]]]}", "{x:1}", "[]"}) {
      assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculateJson(malformed));
    }
    JsonObject input = JsonParser.parseString(fixture).getAsJsonObject();
    input.addProperty("hiddenFactor", 0.72);
    assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculate(input.toString()));
    input.remove("hiddenFactor");
    JsonObject first = input.getAsJsonArray("buildings").get(0).getAsJsonObject();
    first.addProperty("occupancyUnits", 5.5);
    assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculate(input.toString()));
    first.addProperty("occupancyUnits", "5");
    assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculate(input.toString()));
    first.addProperty("occupancyUnits", 5);
    input.add("facilities", new JsonArray());
    assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculate(input.toString()));
    input.remove("facilities");
    JsonArray queries = new JsonArray();
    for (int index = 0; index <= 256; index++) {
      queries.add(0.0);
    }
    input.add("queryStationsM", queries);
    assertThrows(IllegalArgumentException.class, () -> ClassLocationScreening.calculate(input.toString()));
  }
}
