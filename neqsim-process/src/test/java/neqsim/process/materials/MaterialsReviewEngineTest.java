package neqsim.process.materials;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.corrosion.NelsonCurveAssessment;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for process-wide materials review functionality.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MaterialsReviewEngineTest {

  /**
   * Verifies that a wet sour CO2 line produces corrosion and material recommendations.
   */
  @Test
  void testWetSourLineProducesMaterialRecommendation() {
    MaterialsReviewInput input = new MaterialsReviewInput();
    MaterialServiceEnvelope service = new MaterialServiceEnvelope().set("temperature_C", 85.0)
        .set("pressure_bara", 95.0).set("co2_mole_fraction", 0.04).set("h2s_mole_fraction", 0.0008)
        .set("free_water", Boolean.TRUE).set("chloride_mg_per_l", 55000.0).set("pH", 5.2)
        .set("flow_velocity_m_per_s", 7.5).set("nominal_wall_thickness_mm", 18.0).set("current_wall_thickness_mm", 15.2)
        .set("minimum_required_thickness_mm", 11.0);
    input.addItem(new MaterialReviewItem().setTag("DEMO-LINE-001").setEquipmentType("Pipeline")
        .setExistingMaterial("Carbon Steel API 5L X65").setServiceEnvelope(service)
        .addSourceReference("synthetic STID line-list row 1"));

    MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(input);
    JsonObject json = JsonParser.parseString(report.toJson()).getAsJsonObject();

    assertEquals("success", json.get("status").getAsString());
    assertEquals(1, json.get("itemCount").getAsInt());
    JsonObject firstItem = json.getAsJsonArray("items").get(0).getAsJsonObject();
    assertNotNull(firstItem.getAsJsonObject("recommendation").get("recommendedMaterial"));
    assertTrue(report.toJson().contains("CO2 corrosion"));
    assertTrue(report.toJson().contains("Sour service"));
    assertTrue(report.toJson().contains("NORSOK M-001"));
  }

  /**
   * The yield strength comes from the input, else from the grade, and is only assumed when neither gives it.
   *
   * @param material material text
   * @param given given yield strength in MPa, or zero when not given
   * @param strength strength that must be used in MPa
   * @param source start of the source text
   * @param factor hydrogen derating factor at 100 bara
   */
  @ParameterizedTest
  @CsvSource({"API 5L X52, 0, 358, material grade, 1.0", "API 5L X70, 0, 483, material grade, 0.776",
      "API 5L X52, 414, 414, input, 0.874", "Steel, 0, 450, assumed, 0.776"})
  void hydrogenCheckUsesTheStrengthOfTheGrade(String material, double given, double strength, String source,
      double factor) {
    MaterialServiceEnvelope service = new MaterialServiceEnvelope().set("temperature_C", 40.0)
        .set("pressure_bara", 100.0).set("h2_mole_fraction", 1.0).set("free_water", Boolean.FALSE);
    if (given > 0.0) {
      service.set("smysMPa", given);
    }
    MaterialsReviewInput input = new MaterialsReviewInput();
    input.addItem(new MaterialReviewItem().setTag("H2-1").setEquipmentType("Pipeline").setExistingMaterial(material)
        .setServiceEnvelope(service));
    JsonObject item = JsonParser.parseString(new MaterialsReviewEngine().evaluate(input).toJson()).getAsJsonObject()
        .getAsJsonArray("items").get(0).getAsJsonObject();
    JsonObject details = null;
    for (JsonElement assessment : item.getAsJsonArray("damageMechanisms")) {
      if (assessment.toString().contains("hydrogenDeratingFactor")) {
        details = assessment.getAsJsonObject().getAsJsonObject("details");
      }
    }
    assertNotNull(details);
    assertEquals(strength, details.get("yieldStrength_MPa").getAsDouble(), 0.0);
    assertTrue(details.get("yieldStrengthSource").getAsString().startsWith(source));
    assertEquals(factor, details.get("hydrogenDeratingFactor").getAsDouble(), 1e-9);
  }

  /**
   * Verifies that dry CO2 service is treated as a dry-operation check rather than wet corrosion.
   */
  @Test
  void testDryCo2ServiceUsesDryOperationScreening() {
    MaterialsReviewInput input = new MaterialsReviewInput();
    MaterialServiceEnvelope service = new MaterialServiceEnvelope().set("temperature_C", 45.0)
        .set("pressure_bara", 70.0).set("co2_mole_fraction", 0.03).set("free_water", Boolean.FALSE);
    input.addItem(new MaterialReviewItem().setTag("G-100").setEquipmentType("Gas piping")
        .setExistingMaterial("Carbon Steel").setServiceEnvelope(service));

    MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(input);
    JsonObject json = JsonParser.parseString(report.toJson()).getAsJsonObject();

    assertEquals("success", json.get("status").getAsString());
    assertTrue(report.toJson().contains("free water was not indicated"));
    assertTrue(json.get("failedItems").getAsInt() == 0);
  }

  /**
   * Verifies that normalized STID records from different arrays merge into a single reviewed item.
   */
  @Test
  void testStidSourceMergesMaterialAndInspectionRecordsByTag() {
    String stidJson = "{\n" + "  \"projectName\": \"Synthetic STID merge test\",\n" + "  \"materialsRegister\": [{\n"
        + "    \"tag\": \"DEMO-PIPING-010\",\n" + "    \"equipmentType\": \"Piping\",\n"
        + "    \"material\": \"316L\",\n" + "    \"service\": {\"temperature_C\": 95.0, \"pressure_bara\": 20.0, "
        + "\"free_water\": true, \"chloride_mg_per_l\": 120000.0}\n" + "  }],\n" + "  \"inspectionData\": [{\n"
        + "    \"tag\": \"DEMO-PIPING-010\",\n" + "    \"nominalWallThicknessMm\": 10.0,\n"
        + "    \"currentWallThicknessMm\": 7.0,\n" + "    \"minimumRequiredThicknessMm\": 5.5\n" + "  }]\n" + "}";

    MaterialsReviewInput input = new StidMaterialsDataSource(stidJson).read();
    assertEquals(1, input.getItems().size());

    MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(input);
    assertTrue(report.toJson().contains("remainingLife_years"));
    assertTrue(report.toJson().contains("Chloride SCC"));
  }

  /**
   * Verifies that top-level payload fields are retained when stidData is supplied.
   */
  @Test
  void testTopLevelPayloadMergesStidData() {
    String json = "{\n" + "  \"projectName\": \"Synthetic STID payload\",\n" + "  \"stidData\": {\n"
        + "    \"lineList\": [{\n" + "      \"tag\": \"DEMO-LINE-020\",\n" + "      \"equipmentType\": \"Piping\",\n"
        + "      \"material\": \"Carbon Steel\",\n"
        + "      \"service\": {\"temperature_C\": 70.0, \"pressure_bara\": 60.0, "
        + "\"free_water\": true, \"co2_mole_fraction\": 0.03}\n" + "    }]\n" + "  }\n" + "}";

    MaterialsReviewInput input = MaterialsReviewInput.fromJson(json);
    assertEquals("Synthetic STID payload", input.getProjectName());
    assertEquals(1, input.getItems().size());
    assertEquals("DEMO-LINE-020", input.getItems().get(0).getTag());
  }

  /**
   * Verifies process-condition extraction and material-register overlay by tag.
   */
  @Test
  void testProcessSystemReviewWithMaterialRegisterOverlay() {
    SystemSrkEos fluid = new SystemSrkEos(273.15 + 40.0, 80.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("CO2", 0.05);
    fluid.addComponent("water", 0.05);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator separator = new Separator("HP separator", feed);
    ProcessSystem process = new ProcessSystem("materials process");
    process.add(feed);
    process.add(separator);
    process.run();

    MaterialsReviewInput register = new MaterialsReviewInput();
    register.addItem(new MaterialReviewItem().setTag("HP separator").setEquipmentType("Separator")
        .setExistingMaterial("Carbon Steel").setServiceEnvelope(
            new MaterialServiceEnvelope().set("free_water", Boolean.TRUE).set("chloride_mg_per_l", 25000.0)));

    MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(process, register);
    assertEquals("success", JsonParser.parseString(report.toJson()).getAsJsonObject().get("status").getAsString());
    assertTrue(report.toJson().contains("HP separator"));
    assertTrue(report.toJson().contains("Carbon Steel"));
  }

  /**
   * Reviews one item and returns the report.
   *
   * @param material existing material
   * @param serviceJson service values as JSON members
   * @return report as JSON
   */
  private static JsonObject review(String material, String serviceJson) {
    String json = "{\"materialsRegister\": [{\"tag\": \"DEMO-1\", \"existingMaterial\": \"" + material
        + "\", \"service\": {" + serviceJson + "}}]}";
    MaterialsReviewReport report = new MaterialsReviewEngine().evaluate(MaterialsReviewInput.fromJson(json));
    return JsonParser.parseString(report.toJson()).getAsJsonObject();
  }

  /**
   * Finds the CO2 corrosion finding of the first item.
   *
   * @param report report as JSON
   * @return CO2 corrosion finding
   */
  private static JsonObject co2Finding(JsonObject report) {
    JsonObject item = report.getAsJsonArray("items").get(0).getAsJsonObject();
    for (JsonElement finding : item.getAsJsonArray("damageMechanisms")) {
      if ("CO2 corrosion".equals(finding.getAsJsonObject().get("mechanism").getAsString())) {
        return finding.getAsJsonObject();
      }
    }
    throw new AssertionError("no CO2 corrosion finding");
  }

  /**
   * Reads the recommended corrosion allowance of the first item.
   *
   * @param report report as JSON
   * @return corrosion allowance in mm
   */
  private static double corrosionAllowance(JsonObject report) {
    return report.getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonObject("recommendation")
        .get("recommendedCorrosionAllowance_mm").getAsDouble();
  }

  /** Wet carbon steel with an M-506 rate near 2 mm/year must not pass. */
  @Test
  void testWetCarbonSteelUsesNorsokRev2Rate() {
    JsonObject report = review("Carbon Steel",
        "\"temperature_C\": 40, \"pressure_bara\": 30, "
            + "\"co2_mole_fraction\": 0.02, \"pH\": 6.0, \"free_water\": true, \"flow_velocity_m_per_s\": 3.0, "
            + "\"pipe_diameter_m\": 0.25");
    JsonObject finding = co2Finding(report);
    JsonObject details = finding.getAsJsonObject("details");
    assertEquals(1.91, details.get("corrosionRate_mm_per_year").getAsDouble(), 0.01);
    assertEquals("NORSOK M-506 Rev. 2 section 5.2", details.get("rateModel").getAsString());
    assertEquals("NORSOK M-506", finding.get("standard").getAsString());
    assertEquals("FAIL", finding.get("status").getAsString());
    assertEquals("FAIL", report.get("overallVerdict").getAsString());
    assertEquals(0, report.getAsJsonArray("warnings").size());
  }

  /** A missing pH is estimated from the CO2 and reported. */
  @Test
  void testMissingPHIsEstimatedWithWarning() {
    JsonObject report = review("Carbon Steel",
        "\"temperature_C\": 60, \"pressure_bara\": 100, \"co2_mole_fraction\": 0.02, \"free_water\": true, "
            + "\"flow_velocity_m_per_s\": 3.0, \"pipe_diameter_m\": 0.25");
    JsonObject details = co2Finding(report).getAsJsonObject("details");
    assertEquals(3.99, details.get("effectivePH").getAsDouble(), 0.01);
    assertEquals(14.9, details.get("corrosionRate_mm_per_year").getAsDouble(), 0.1);
    assertEquals(1, report.getAsJsonArray("warnings").size());
    assertTrue(report.getAsJsonArray("warnings").get(0).getAsString().startsWith("DEMO-1: No water pH was given."));
  }

  /** A small rate with an input outside the range of the standard is a warning under another model name. */
  @Test
  void testRateOutsideStandardRangeIsNotCalledNorsok() {
    JsonObject finding = co2Finding(review("Carbon Steel", "\"temperature_C\": 60, \"pressure_bara\": 10, "
        + "\"co2_mole_fraction\": 0.00001, \"pH\": 6.0, \"free_water\": true"));
    assertEquals("WARNING", finding.get("status").getAsString());
    assertFalse(finding.get("standard").getAsString().contains("NORSOK"));
    assertTrue(finding.getAsJsonObject("details").get("rateModel").getAsString().contains("outside the range"));
  }

  /** The carbon steel rate is only information for an alloy, and does not consume its wall. */
  @Test
  void testAlloyDoesNotFailOnCarbonSteelRate() {
    JsonObject report = review("22Cr duplex",
        "\"temperature_C\": 60, \"pressure_bara\": 100, \"co2_mole_fraction\": 0.02, \"pH\": 4.5, "
            + "\"free_water\": true, \"nominal_wall_thickness_mm\": 10, \"current_wall_thickness_mm\": 10, "
            + "\"minimum_required_thickness_mm\": 8");
    JsonObject finding = co2Finding(report);
    assertEquals("INFO", finding.get("status").getAsString());
    assertTrue(finding.getAsJsonObject("details").get("carbonSteelRate_mm_per_year").getAsDouble() > 5.0);
    assertFalse(finding.getAsJsonObject("details").has("corrosionRate_mm_per_year"));
    assertEquals("PASS", report.getAsJsonArray("items").get(0).getAsJsonObject().getAsJsonObject("integrityLife")
        .get("verdict").getAsString());
  }

  /** The wet rate must not give a dry line a larger corrosion allowance or a shorter life. */
  @Test
  void testDryLineDoesNotGetTheWetRate() {
    JsonObject report = review("Carbon Steel",
        "\"temperature_C\": 45, \"pressure_bara\": 70, \"co2_mole_fraction\": 0.03, \"free_water\": false, "
            + "\"nominal_wall_thickness_mm\": 10, \"current_wall_thickness_mm\": 10, "
            + "\"minimum_required_thickness_mm\": 8");
    assertEquals("PASS", report.get("overallVerdict").getAsString());
    assertEquals(1.0, corrosionAllowance(report), 1.0e-12);
  }

  /** Gauge pressure is converted to absolute pressure. */
  @Test
  void testGaugePressureIsConverted() {
    String service = ", \"temperature_C\": 40, \"co2_mole_fraction\": 0.9, \"pH\": 5.0, \"free_water\": true";
    JsonObject gauge = co2Finding(review("Carbon Steel", "\"pressure_barg\": 0" + service)).getAsJsonObject("details");
    JsonObject absolute = co2Finding(review("Carbon Steel", "\"pressure_bara\": 1.01325" + service))
        .getAsJsonObject("details");
    assertEquals(absolute, gauge);
    assertTrue(gauge.get("corrosionRate_mm_per_year").getAsDouble() > 1.0);
  }

  /** Missing pressure and temperature are named when the service has CO2 and free water. */
  @Test
  void testMissingTemperatureAndPressureGiveWarnings() {
    JsonObject report = review("Carbon Steel", "\"co2_mole_fraction\": 0.02, \"pH\": 6.0, \"free_water\": true");
    String warnings = report.getAsJsonArray("warnings").toString();
    assertTrue(warnings.contains("No temperature was given"));
    assertTrue(warnings.contains("No pressure was given"));
  }

  /** Values that are not possible are refused in one message that names the item and the value. */
  @Test
  void testImpossibleValuesAreRefused() {
    for (String value : new String[] {"\"temperature_C\": -300", "\"pressure_bara\": -5", "\"pressure_barg\": -2",
        "\"pH\": 20", "\"pH\": \"unknown\"", "\"co2_mole_fraction\": -0.1", "\"inhibitor_efficiency\": 95"}) {
      IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
          () -> review("Carbon Steel", value));
      assertTrue(refused.getMessage().contains("DEMO-1: " + value.substring(1, value.indexOf('"', 1))),
          refused.getMessage());
    }
    IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
        () -> review("Carbon Steel", "\"temperature_C\": -300, \"pH\": 20"));
    assertTrue(both.getMessage().contains("temperature_C = -300.0; DEMO-1: pH = 20.0"), both.getMessage());
  }

  /** Alloys are told apart from low-alloy steels with chromium in the name. */
  @Test
  void testAlloyRecognition() {
    for (String alloy : new String[] {"22Cr duplex", "25Cr", "Super 13Cr", "13 Cr", "SS316L", "AISI 304", "UNS S31803",
        "Alloy 625", "6Mo", "SDSS", "Titanium Gr. 2", "Carbon steel clad with 316L", "CuNi 90/10"}) {
      assertTrue(MaterialsReviewEngine.isCorrosionResistantAlloy(alloy), alloy);
    }
    for (String steel : new String[] {"Carbon Steel API 5L X65", "2.25Cr-1Mo", "13CrMo4-5", "25CrMo4", "9Cr-1Mo",
        "A106", "X65 with 316L valve trim", "unknown", "", null}) {
      assertFalse(MaterialsReviewEngine.isCorrosionResistantAlloy(steel), steel);
    }
  }

  /**
   * Reviews a carbon steel tank for ammonia, as in NeqSim-Colab issue 797.
   *
   * @param more name and value of further service inputs
   * @return the ammonia assessment
   */
  private static JsonObject ammoniaTank(Object... more) {
    MaterialServiceEnvelope service = new MaterialServiceEnvelope().set("nh3_wt_percent", 99.8)
        .set("temperature_C", -10.0).set("pressure_bara", 6.0).set("pwht", Boolean.TRUE).set("hardness_HRC", 18.0);
    for (int i = 0; i < more.length; i += 2) {
      service.set((String) more[i], more[i + 1]);
    }
    MaterialsReviewInput input = new MaterialsReviewInput();
    input.addItem(new MaterialReviewItem().setTag("T-1").setEquipmentType("Tank").setExistingMaterial("Carbon steel")
        .setServiceEnvelope(service));
    JsonObject item = JsonParser.parseString(new MaterialsReviewEngine().evaluate(input).toJson()).getAsJsonObject()
        .getAsJsonArray("items").get(0).getAsJsonObject();
    for (JsonElement assessment : item.getAsJsonArray("damageMechanisms")) {
      if ("Ammonia compatibility".equals(assessment.getAsJsonObject().get("mechanism").getAsString())) {
        return assessment.getAsJsonObject();
      }
    }
    throw new AssertionError("No ammonia assessment in " + item);
  }

  @Test
  void waterAndNotOxygenProtectsCarbonSteelInAmmonia() {
    // 99.8 wt% ammonia is anhydrous, also when the input does not say so.
    assertEquals("PASS", ammoniaTank("water_wt_percent", 0.2, "dissolved_o2_ppm", 1.0).get("status").getAsString());
    assertEquals("FAIL", ammoniaTank("water_wt_percent", 0.0, "dissolved_o2_ppm", 1.0).get("status").getAsString());
    // The older input in wt% oxygen: 0.15 wt% is 1,500 ppm.
    assertEquals("FAIL",
        ammoniaTank("water_wt_percent", 0.2, "o2_inhibitor_wt_percent", 0.15).get("status").getAsString());
    JsonObject unknown = ammoniaTank();
    assertEquals("WARNING", unknown.get("status").getAsString());
    assertTrue(unknown.toString().contains("water content, dissolved oxygen"), unknown.toString());
    assertEquals("PASS", ammoniaTank("anhydrous", Boolean.FALSE).get("status").getAsString());
  }

  /** The steel names of NeqSim-Colab issue 849 find their own Nelson curve, in both hydrogen findings. */
  @ParameterizedTest
  @CsvSource({"Carbon steel, 380, FAIL, 199.1, 1.25Cr-0.5Mo", "1.25Cr-0.5Mo, 380, PASS, 399.1, ''",
      "2.25Cr-1Mo, 380, PASS, 476.9, ''", "2_25cr_1mo, 380, PASS, 476.9, ''", "316L, 380, PASS, 588.0, ''",
      "1.25Cr-0.5Mo, 450, FAIL, 399.1, 2.25Cr-1Mo", "C-0.5Mo, 230, FAIL, 199.1, 1Cr-0.5Mo",
      "Carbon steel, 199.5, FAIL, 199.1, 1Cr-0.5Mo", "Carbon steel, 170, PASS, 199.1, ''"})
  void testHotHydrogenSteelNames(String steel, double temperatureC, String status, double limitC, String upgrade) {
    JsonObject attack = reactorFinding(steel, temperatureC, "High-temperature hydrogen attack");
    assertEquals(status, attack.get("status").getAsString());
    JsonObject details = attack.getAsJsonObject("details");
    assertEquals(limitC, details.get("maxAllowableTemperature_C").getAsDouble(), 0.1);
    assertEquals(upgrade, details.get("recommendedUpgrade").getAsString());
    assertEquals("C-0.5Mo".equals(steel), details.has("warnings"));
    String risk = reactorFinding(steel, temperatureC, "Hydrogen service").getAsJsonObject("details").get("hthaRisk")
        .getAsString();
    assertEquals("FAIL".equals(status), "Very High".equals(risk), risk);
  }

  @Test
  void testHotHydrogenWithoutCurveIsNotChecked() {
    for (String material : new String[] {"9Cr-1Mo", "Inconel 625"}) {
      for (String mechanism : new String[] {"High-temperature hydrogen attack", "Hydrogen service"}) {
        JsonObject finding = reactorFinding(material, 380.0, mechanism);
        assertEquals("WARNING", finding.get("status").getAsString(), finding.toString());
        assertTrue(finding.get("message").getAsString().contains("was not checked"), finding.toString());
      }
    }
  }

  /**
   * Reviews a 60 bara reactor with 48 bar hydrogen. A material without a curve gets 1.2 bar, so that only the curve is
   * missing and no other hydrogen check fails.
   *
   * @param material steel name
   * @param temperatureC temperature in Celsius
   * @param mechanism name of the finding
   * @return the finding
   */
  private static JsonObject reactorFinding(String material, double temperatureC, String mechanism) {
    boolean known = NelsonCurveAssessment.findMaterialType(material) != null;
    MaterialServiceEnvelope service = new MaterialServiceEnvelope().set("temperature_C", temperatureC)
        .set("pressure_bara", 60.0).set("h2_mole_fraction", known ? 0.8 : 0.02).set("smysMPa", 275.0)
        .set("hardness_HRC", 18.0).set("pwht", Boolean.TRUE);
    MaterialsReviewInput input = new MaterialsReviewInput();
    input.addItem(new MaterialReviewItem().setTag("R-1").setEquipmentType("Reactor").setExistingMaterial(material)
        .setServiceEnvelope(service));
    JsonObject item = JsonParser.parseString(new MaterialsReviewEngine().evaluate(input).toJson()).getAsJsonObject()
        .getAsJsonArray("items").get(0).getAsJsonObject();
    for (JsonElement assessment : item.getAsJsonArray("damageMechanisms")) {
      if (mechanism.equals(assessment.getAsJsonObject().get("mechanism").getAsString())) {
        return assessment.getAsJsonObject();
      }
    }
    throw new AssertionError("No finding " + mechanism + " in " + item);
  }

  /** The chloride finding follows the alloy, and an unknown name is a warning and not the answer for another steel. */
  @ParameterizedTest
  @CsvSource({"13Cr, 200, 60000, 0, FAIL", "Super 13Cr, 200, 60000, 0, FAIL", "22Cr duplex, 120, 20000, 5000, FAIL",
      "22Cr duplex, 120, 20000, 0, PASS", "6Mo, 60, 20000, 5000, PASS", "Super austenitic 6Mo, 170, 60000, 0, FAIL",
      "Titanium, 60, 20000, 0, PASS", "Unobtainium 7, 60, 20000, 5000, WARNING", "Alloy 825, 60, 20000, 0, WARNING"})
  void chlorideCrackingFollowsTheAlloyFamily(String material, double temperatureC, double chlorideMgL, double oxygenPpb,
      String status) {
    MaterialsReviewInput input = new MaterialsReviewInput();
    input.addItem(new MaterialReviewItem().setTag("P-1").setEquipmentType("Pipeline").setExistingMaterial(material)
        .setServiceEnvelope(new MaterialServiceEnvelope().set("temperature_C", temperatureC).set("pressure_bara", 100.0)
            .set("chloride_mg_per_l", chlorideMgL).set("pH", 5.5).set("dissolved_o2_ppb", oxygenPpb)));
    JsonObject json = JsonParser.parseString(new MaterialsReviewEngine().evaluate(input).toJson()).getAsJsonObject();
    JsonObject finding = null;
    for (JsonElement element : json.getAsJsonArray("items").get(0).getAsJsonObject()
        .getAsJsonArray("damageMechanisms")) {
      if ("Chloride SCC".equals(element.getAsJsonObject().get("mechanism").getAsString())) {
        finding = element.getAsJsonObject();
      }
    }
    assertNotNull(finding);
    assertEquals(status, finding.get("status").getAsString(), finding.toString());
    assertEquals("WARNING".equals(status), json.get("warnings").toString().contains("Chloride SCC is not assessed"));
  }
}
