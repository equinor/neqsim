package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.designstandards.StandardType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Facility;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationRouteDesign.FacilitySection;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationRouteDesign.SegmentDesign;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BoundaryPolicy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Building;

/**
 * Independent annulus-mass and explicit class/division/facility selection tests.
 *
 * @author NeqSim
 * @version 1.0
 */
class ClassLocationRouteDesignTest {
  /**
   * Uses the accepted catalogue thickness, not the trial input thickness, in independent mass totals.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void developmentChangesWallAndIndependentAnnulusMassOverExactLength() throws Exception {
    ClassLocationStudy existing = ClassLocationStudy.calculate(5000.0,
        Arrays.asList(ClassLocationStudyTest.building("a", 1100.0, 20.0, 5),
            ClassLocationStudyTest.building("b", 1200.0, 200.0, 5)),
        ClassLocationStudyTest.rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    ClassLocationStudy future = existing
        .withDevelopment(Collections.singletonList(ClassLocationStudyTest.building("planned", 1250.0, -10.0, 1)))
        .getFuture();
    AsmePipelineDesignInput class1 = designCase(1, 2, Facility.LINE_PIPE, 0.72);
    AsmePipelineDesignInput class2 = designCase(2, 0, Facility.LINE_PIPE, 0.60);
    ClassLocationRouteDesign before = ClassLocationRouteDesign.calculate(existing, Arrays.asList(class1, class2),
        Collections.<FacilitySection>emptyList());
    ClassLocationRouteDesign after = ClassLocationRouteDesign.calculate(future, Arrays.asList(class1, class2),
        Collections.<FacilitySection>emptyList());
    double class1Wall = 0.00953;
    double class2Wall = 0.01191;
    assertEquals(annulusTonnes(class1Wall, 5000.0), before.getTotalSteelTonnes(), 1.0e-9);
    assertEquals(annulusTonnes(class2Wall, 2700.0) + annulusTonnes(class1Wall, 2300.0), after.getTotalSteelTonnes(),
        1.0e-9);
    assertEquals(annulusTonnes(class2Wall, 2700.0), after.getSteelTonnesByClass().get(2), 1.0e-9);
    assertEquals(0.01031, class1.getNominalWallM(), 0.0);
    for (SegmentDesign segment : after.getSegments()) {
      double wall = segment.getLocationClass() == 1 ? class1Wall : class2Wall;
      assertEquals(wall, segment.getSelectedNominalWallM(), 0.0);
      assertEquals(annulusTonnes(wall, segment.getToM() - segment.getFromM()), segment.getSteelTonnes(), 1.0e-10);
      assertTrue(segment.getReceipt().getValue().areAllChecksPassing());
    }
    assertTrue(after.getTotalSteelTonnes() > before.getTotalSteelTonnes());
    assertEquals(Boolean.TRUE, after.toMap().get("engineeringApprovalRequired"));
    assertEquals("EXTERNAL_REVIEW_REQUIRED", after.toMap().get("codeTableVerification"));
  }

  /**
   * Keeps Division 1 and 2 cases separate and selects only explicitly supplied factors.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void divisionChangesRequireMatchingExplicitDesignCase() throws Exception {
    ClassLocationStudy division1 = emptyStudy(1);
    ClassLocationStudy division2 = emptyStudy(2);
    AsmePipelineDesignInput first = designCase(1, 1, Facility.LINE_PIPE, 0.80);
    AsmePipelineDesignInput second = designCase(1, 2, Facility.LINE_PIPE, 0.72);
    ClassLocationRouteDesign one = ClassLocationRouteDesign.calculate(division1, Arrays.asList(first, second),
        Collections.<FacilitySection>emptyList());
    ClassLocationRouteDesign two = ClassLocationRouteDesign.calculate(division2, Arrays.asList(first, second),
        Collections.<FacilitySection>emptyList());
    assertEquals(0.0088, one.getSegments().get(0).getSelectedNominalWallM(), 0.0);
    assertEquals(0.00953, two.getSegments().get(0).getSelectedNominalWallM(), 0.0);
    ClassLocationRouteDesign absent = ClassLocationRouteDesign.calculate(division1, Collections.singletonList(second),
        Collections.<FacilitySection>emptyList());
    assertNull(absent.getTotalSteelTonnes());
    assertEquals("MISSING_DESIGN_CASE", absent.getSegments().get(0).toMap().get("status"));
  }

  /**
   * Applies a source-labelled crossing case over its exact extent without changing the route class.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void facilityFactorControlsOnlyItsDeclaredInterval() throws Exception {
    FacilitySection crossing = new FacilitySection("road-1", 1000.0, 1100.0, Facility.ROAD_CROSSING,
        "Synthetic road survey and project factor applicability");
    ClassLocationRouteDesign result = ClassLocationRouteDesign.calculate(emptyStudy(2),
        Arrays.asList(designCase(1, 2, Facility.LINE_PIPE, 0.72), designCase(1, 2, Facility.ROAD_CROSSING, 0.50)),
        Collections.singletonList(crossing));
    assertEquals(annulusTonnes(0.00953, 4900.0) + annulusTonnes(0.014, 100.0), result.getTotalSteelTonnes(), 1.0e-9);
    double crossingLength = 0.0;
    for (SegmentDesign segment : result.getSegments()) {
      if ("ROAD_CROSSING".equals(segment.toMap().get("facility"))) {
        crossingLength += segment.getToM() - segment.getFromM();
        assertEquals(0.014, segment.getSelectedNominalWallM(), 0.0);
        assertEquals("road-1", segment.toMap().get("facilityId"));
      }
    }
    assertEquals(100.0, crossingLength, 0.0);
    ClassLocationRouteDesign missing = ClassLocationRouteDesign.calculate(emptyStudy(2),
        Collections.singletonList(designCase(1, 2, Facility.LINE_PIPE, 0.72)), Collections.singletonList(crossing));
    assertNull(missing.getTotalSteelTonnes());
    assertNull(missing.getSteelTonnesByClass().get(1));
    assertEquals(0.0, missing.getSteelTonnesByClass().get(2), 0.0);
  }

  /**
   * Preserves unavailable catalogue, failed test basis and unsupported-edition evidence as incomplete results.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void unresolvedOrFailedCasesDoNotManufactureSteelTotals() throws Exception {
    JsonObject noWall = caseJson(1, 2, Facility.LINE_PIPE, 0.72);
    JsonArray tooThin = new JsonArray();
    tooThin.add(0.005);
    noWall.add("standardWallsM", tooThin);
    ClassLocationRouteDesign unavailable = singleCase(noWall);
    assertNull(unavailable.getTotalSteelTonnes());
    assertEquals("NO_SUITABLE_CATALOGUE_WALL", unavailable.getSegments().get(0).toMap().get("status"));
    JsonObject failedTest = caseJson(1, 2, Facility.LINE_PIPE, 0.72);
    failedTest.getAsJsonObject("factors").getAsJsonObject("MINIMUM_TEST_RATIO").addProperty("value", 1.5);
    ClassLocationRouteDesign failed = singleCase(failedTest);
    assertNull(failed.getTotalSteelTonnes());
    assertEquals("SELECTED_WALL_CHECKS_FAILED", failed.getSegments().get(0).toMap().get("status"));
    assertFalse(failed.getSegments().get(0).getReceipt().getValue().areAllChecksPassing());
    JsonObject edition = caseJson(1, 2, Facility.LINE_PIPE, 0.72);
    edition.addProperty("edition", "1999");
    ClassLocationRouteDesign unsupported = singleCase(edition);
    assertNull(unsupported.getTotalSteelTonnes());
    assertNotNull(unsupported.getSegments().get(0).getReceipt());
    assertEquals("INVALID_DESIGN_CASE", unsupported.getSegments().get(0).toMap().get("status"));
  }

  /**
   * Rejects ambiguous duplicate design keys and overlapping facility interpretations.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void overlappingFacilitiesAndDuplicateCasesNeedExplicitResolution() throws Exception {
    AsmePipelineDesignInput input = designCase(1, 2, Facility.LINE_PIPE, 0.72);
    ClassLocationStudy study = emptyStudy(2);
    assertThrows(IllegalArgumentException.class, () -> ClassLocationRouteDesign.calculate(study,
        Arrays.asList(input, input), Collections.<FacilitySection>emptyList()));
    FacilitySection road = new FacilitySection("road", 1000.0, 1100.0, Facility.ROAD_CROSSING, "Survey fixture");
    FacilitySection bridge = new FacilitySection("bridge", 1050.0, 1200.0, Facility.BRIDGE, "Survey fixture");
    assertThrows(IllegalArgumentException.class,
        () -> ClassLocationRouteDesign.calculate(study, Collections.singletonList(input), Arrays.asList(road, bridge)));
    FacilitySection outside = new FacilitySection("outside", 4900.0, 5100.0, Facility.ROAD_CROSSING, "Survey fixture");
    assertThrows(IllegalArgumentException.class, () -> ClassLocationRouteDesign.calculate(study,
        Collections.singletonList(input), Collections.singletonList(outside)));
  }

  /**
   * Evaluates one class/division/facility case over an empty synthetic route.
   *
   * @param json full typed B31.8 input
   * @return exact route result
   */
  private static ClassLocationRouteDesign singleCase(JsonObject json) {
    return ClassLocationRouteDesign.calculate(emptyStudy(2),
        Collections.singletonList(OnshorePipelineScreening.designInput(json, StandardType.ASME_B31_8)),
        Collections.<FacilitySection>emptyList());
  }

  /**
   * Creates a route requiring only the supplied Class 1 division.
   *
   * @param division explicit division
   * @return immutable empty-inventory route
   */
  private static ClassLocationStudy emptyStudy(int division) {
    return ClassLocationStudy.calculate(5000.0, Collections.<Building>emptyList(),
        ClassLocationStudyTest.rules(BoundaryPolicy.CONSERVATIVE_WINDOW, division));
  }

  /**
   * Independently computes the cross-sectional annulus mass in tonnes.
   *
   * @param wall selected nominal wall in m
   * @param length route interval length in m
   * @return steel mass from outside/inside area difference
   */
  private static double annulusTonnes(double wall, double length) {
    double outside = 0.6096;
    double inside = outside - 2.0 * wall;
    return Math.PI / 4.0 * (outside * outside - inside * inside) * 7850.0 * length / 1000.0;
  }

  /**
   * Builds an explicitly sourced test case without relying on a hard-coded standard factor table.
   *
   * @param locationClass chosen class
   * @param division Class 1 division or zero otherwise
   * @param facility chosen facility
   * @param factor project-supplied factor
   * @return immutable native input
   * @throws Exception if the fixture cannot be read
   */
  private static AsmePipelineDesignInput designCase(int locationClass, int division, Facility facility, double factor)
      throws Exception {
    return OnshorePipelineScreening.designInput(caseJson(locationClass, division, facility, factor),
        StandardType.ASME_B31_8);
  }

  /**
   * Creates a complete source-labelled case with an expanded illustrative catalogue.
   *
   * @param locationClass chosen class
   * @param division Class 1 division or zero otherwise
   * @param facility chosen facility
   * @param factor project-supplied factor
   * @return mutable test-owned JSON input
   * @throws Exception if the fixture cannot be read
   */
  static JsonObject caseJson(int locationClass, int division, Facility facility, double factor) throws Exception {
    JsonObject input = JsonParser.parseString(fixture("onshore_project_basis.json")).getAsJsonObject();
    input.getAsJsonObject("site").addProperty("locationClass", locationClass);
    input.getAsJsonObject("site").addProperty("classDivision", division);
    input.getAsJsonObject("site").addProperty("facility", facility.name());
    input.getAsJsonObject("factors").getAsJsonObject("DESIGN_FACTOR").addProperty("value", factor);
    input.getAsJsonObject("factors").getAsJsonObject("MINIMUM_TEST_RATIO").addProperty("value", 1.0);
    input.getAsJsonObject("pressures").addProperty("testPressureMPa", 10.0);
    input.getAsJsonObject("temperatures").addProperty("operatingTemperatureC", 5.0);
    JsonArray walls = new JsonArray();
    for (double wall : new double[] {0.018, 0.0088, 0.014, 0.00953, 0.01191}) {
      walls.add(wall);
    }
    input.add("standardWallsM", walls);
    return input;
  }

  /**
   * Reads an executable input fixture shared with the JSON and documentation tests.
   *
   * @param name resource filename
   * @return UTF-8 resource content
   * @throws Exception if the fixture cannot be read
   */
  static String fixture(String name) throws Exception {
    try (InputStreamReader reader = new InputStreamReader(
        ClassLocationRouteDesignTest.class.getResourceAsStream("/pipeline/" + name), StandardCharsets.UTF_8)) {
      StringBuilder result = new StringBuilder();
      char[] buffer = new char[2048];
      int count;
      while ((count = reader.read(buffer)) >= 0) {
        result.append(buffer, 0, count);
      }
      return result.toString();
    }
  }
}
