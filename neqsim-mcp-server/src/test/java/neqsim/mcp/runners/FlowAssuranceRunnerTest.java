package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.server.NeqSimTools;

/**
 * Tests for {@link FlowAssuranceRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FlowAssuranceRunnerTest {

  /** Executes the agent-facing CPA example and checks all three separately converged boundaries. */
  @Test
  void testCpaWaterPhaseBoundaries() {
    JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(waterBoundaryInput().toString()))
        .getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.get("complete").getAsBoolean());
    assertEquals("CPAs-SRK-EOS-statoil", data.get("model").getAsString());
    assertEquals(10, data.get("mixingRule").getAsInt());
    assertEquals(50.0, data.get("pressure_bara").getAsDouble(), 0.0);
    assertEquals(0.0001, data.get("waterMoleFraction").getAsDouble(), 1.0e-14);
    assertEquals(-6.73048, data.getAsJsonObject("liquidWater").get("temperature_C").getAsDouble(), 0.001);
    assertEquals(-5.99035, data.getAsJsonObject("ice").get("temperature_C").getAsDouble(), 0.001);
    assertEquals(-2.79076, data.getAsJsonObject("hydrate").get("temperature_C").getAsDouble(), 0.001);
    for (String name : new String[] {"liquidWater", "ice", "hydrate"}) {
      JsonObject boundary = data.getAsJsonObject(name);
      assertEquals("CONVERGED", boundary.get("status").getAsString());
      assertTrue(Double.isFinite(boundary.get("residual").getAsDouble()));
      assertTrue(boundary.get("waterActivity").getAsDouble() > 0.0);
      assertTrue(boundary.has("phaseReference") && boundary.has("diagnostic"));
    }
    assertTrue(data.get("explanation").getAsString().contains("not a sequential cooling path"));
    assertTrue(result.getAsJsonObject("provenance").get("converged").getAsBoolean());
    assertTrue(!result.toString().contains("NaN"));
  }

  /** A flat absolute-pressure input must override the legacy runner's default, with CPA selected by the analysis. */
  @Test
  void testWaterBoundariesHonorPressureAndDefaultCpaModel() {
    JsonObject input = waterBoundaryInput();
    input.remove("model");
    input.addProperty("pressure_bara", 20.0);
    JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(20.0, result.getAsJsonObject("data").get("pressure_bara").getAsDouble(), 0.0);
    assertEquals(-14.73267, result.getAsJsonObject("data").getAsJsonObject("ice").get("temperature_C").getAsDouble(),
        0.001);
  }

  /** Oil and MEG remain in the inventory, and an inapplicable gas dew point cannot become an overall success. */
  @Test
  void testWaterBoundariesRetainOilAndMegWithPartialStatus() {
    JsonObject input = waterBoundaryInput();
    input.add("components",
        JsonParser.parseString("{\"methane\":0.70,\"ethane\":0.05,\"n-heptane\":0.10,\"water\":0.10,\"MEG\":0.05}"));
    JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("partial", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(!data.get("complete").getAsBoolean());
    JsonObject liquid = data.getAsJsonObject("liquidWater");
    assertEquals("NOT_APPLICABLE", liquid.get("status").getAsString());
    assertTrue(liquid.get("temperature_C").isJsonNull());
    assertTrue(liquid.get("residual").isJsonNull());
    assertTrue(liquid.get("waterActivity").isJsonNull());
    assertEquals(0.05, data.getAsJsonObject("moleFractions").get("MEG").getAsDouble(), 1.0e-14);
    assertEquals(0.10, data.getAsJsonObject("moleFractions").get("n-heptane").getAsDouble(), 1.0e-14);
    assertTrue(data.getAsJsonObject("hydrate").get("phaseReference").getAsString().contains("x_MEG="));
    assertTrue(data.getAsJsonObject("ice").get("phaseReference").getAsString().contains("x_MEG="));
    assertTrue(!result.getAsJsonObject("provenance").get("converged").getAsBoolean());
  }

  /** A typed pseudo-component definition must be retained instead of discarded when building the CPA fluid. */
  @Test
  void testWaterBoundariesRetainCharacterizedOil() {
    JsonObject input = waterBoundaryInput();
    input.add("components", JsonParser.parseString("{\"methane\":0.75,\"water\":0.10,\"MEG\":0.05}"));
    input.add("tbpFractions", JsonParser.parseString(
        "[{\"name\":\"oil-cut\",\"moleFraction\":0.10," + "\"molarMass_kg_mol\":0.20,\"density_g_cm3\":0.85}]"));
    JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("partial", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.getAsJsonObject("moleFractions").toString().contains("oil-cut"));
    assertEquals(0.05, data.getAsJsonObject("moleFractions").get("MEG").getAsDouble(), 1.0e-14);
    assertEquals("NOT_APPLICABLE", data.getAsJsonObject("liquidWater").get("status").getAsString());
  }

  /** Dry gas and explicitly incompatible model settings must fail before reporting any usable boundary. */
  @Test
  void testWaterBoundariesRejectInvalidInputs() {
    JsonObject input = waterBoundaryInput();
    input.getAsJsonObject("components").remove("water");
    String result = FlowAssuranceRunner.run(input.toString());
    assertEquals("error", JsonParser.parseString(result).getAsJsonObject().get("status").getAsString());
    assertTrue(result.contains("water"));
    input = waterBoundaryInput();
    input.addProperty("model", "SRK");
    result = FlowAssuranceRunner.run(input.toString());
    assertEquals("error", JsonParser.parseString(result).getAsJsonObject().get("status").getAsString());
    assertTrue(result.contains("CPA"));
    input = waterBoundaryInput();
    input.remove("pressure_bara");
    result = FlowAssuranceRunner.run(input.toString());
    assertEquals("error", JsonParser.parseString(result).getAsJsonObject().get("status").getAsString());
    assertTrue(result.contains("pressure_bara"));
  }

  /** The discoverable tool schema exposes the complete boundary analysis and its oil-fraction input contract. */
  @Test
  void testWaterBoundarySchema() {
    JsonObject schema = JsonParser.parseString(SchemaCatalog.flowAssuranceInputSchema()).getAsJsonObject();
    JsonObject properties = schema.getAsJsonObject("properties");
    assertTrue(
        properties.getAsJsonObject("analysis").getAsJsonArray("enum").toString().contains("waterPhaseBoundaries"));
    assertTrue(properties.has("tbpFractions") && properties.has("plusFraction"));
    assertTrue(schema.has("allOf"));
    assertEquals("array", properties.getAsJsonObject("profilePoints").get("type").getAsString());
    JsonObject outputSchema = JsonParser.parseString(SchemaCatalog.getSchema("run_flow_assurance", "output"))
        .getAsJsonObject();
    assertTrue(outputSchema.getAsJsonObject("properties").getAsJsonObject("status").getAsJsonArray("enum").toString()
        .contains("partial"));
  }

  /** Check the resolved system, not just input labels or a plausible temperature at a single station. */
  @Test
  void hydrateMapReportsResolvedInhibitedFeed() {
    JsonObject input = JsonParser
        .parseString("{analysis:'hydrateRiskMap',model:'cpa',"
            + "components:{methane:891,water:99,MEG:10},profilePoints:[{km:2.5,pressure_bara:60,temperature_C:8}]}")
        .getAsJsonObject();
    JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    JsonObject feed = data.getAsJsonObject("feed");
    assertEquals("mole_fraction", feed.get("basis").getAsString());
    JsonObject fractions = feed.getAsJsonObject("components");
    assertEquals(3, fractions.size());
    assertEquals(0.891, fractions.get("methane").getAsDouble(), 1e-14);
    assertEquals(0.099, fractions.get("water").getAsDouble(), 1e-14);
    assertEquals(0.01, fractions.get("MEG").getAsDouble(), 1e-14);
    assertEquals("CPAs-SRK-EOS-statoil", data.get("model").getAsString());
    assertEquals(10, data.get("mixingRule").getAsInt());
    assertEquals("CLASSIC_TX_CPA", data.get("mixingRuleName").getAsString());
    JsonObject provenance = result.getAsJsonObject("provenance");
    assertEquals(data.get("model"), provenance.get("thermodynamicModel"));
    assertEquals("10", provenance.get("mixingRule").getAsString());

    // A trace can leave all profile outputs unchanged. Never use the boundary as a feed fingerprint.
    input.getAsJsonObject("components").addProperty("nitrogen", 1e-18);
    JsonObject traced = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", traced.get("status").getAsString(), traced.toString());
    JsonObject other = traced.getAsJsonObject("data");
    assertEquals(1e-21, other.getAsJsonObject("feed").getAsJsonObject("components").get("nitrogen").getAsDouble(),
        1e-34);
    assertEquals(data.get("minimumSubcooling_C").getAsDouble(), other.get("minimumSubcooling_C").getAsDouble(), 1e-7);
  }

  /** A profile must never silently replace a supplied operating point or ignore an inhibitor dose. */
  @Test
  void hydrateMapRejectsAmbiguousOrInvalidStations() {
    String point = "{km:0,pressure_bara:75,temperature_C:20}";
    String[] invalid = {"pressure_bara:60,temperature_C:8,profilePoints:[" + point + "]",
        "pressure_bara:60,profilePoints:[" + point + "]", "temperature_C:8,profilePoints:[" + point + "]",
        "pressure_bara:60,temperature_C:8,MEG_wt_pct:20", "pressure_bara:60,temperature_C:8,compositionBasis:'mass'",
        "pressure_bara:60,temperature_C:-273.15", "pressure_bara:60,temperature_C:'8'",
        "pressure_bara:[60],temperature_C:8", "profilePoints:[null]", "pressure_bara:0,temperature_C:8",
        "pressure_bara:60", "profilePoints:[]", "profilePoints:[{pressure_bara:60,temperature_C:8}]",
        "profilePoints:[{km:1,pressure_bara:60,temperature_C:8,MEG_wt_pct:20}]",
        "profilePoints:[{km:1e309,pressure_bara:60,temperature_C:8}]",
        "profilePoints:[" + point + ",{km:2,pressure_bara:-1,temperature_C:8}]"};
    for (String fields : invalid) {
      String input = "{analysis:'hydrateRiskMap',model:'CPA',components:{methane:0.9,water:0.1}," + fields + "}";
      JsonObject result = JsonParser.parseString(FlowAssuranceRunner.run(input)).getAsJsonObject();
      assertEquals("error", result.get("status").getAsString(), fields);
      assertTrue(!result.has("data") && !result.has("partialData"), fields);
    }
  }

  /** A single operating point is the zero-distance representation of the same one-station profile. */
  @Test
  void hydrateMapSinglePointMatchesProfile() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.flowAssuranceHydrate()).getAsJsonObject();
    JsonObject single = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    JsonObject point = new JsonObject();
    point.addProperty("km", 0);
    point.add("pressure_bara", input.remove("pressure_bara"));
    point.add("temperature_C", input.remove("temperature_C"));
    JsonArray points = new JsonArray();
    points.add(point);
    input.add("profilePoints", points);
    JsonObject profile = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", single.get("status").getAsString());
    assertEquals("success", profile.get("status").getAsString());
    assertEquals(single.get("data"), profile.get("data"));
  }

  /** An unsupported model or ignored dose must not silently produce a plausible untreated map. */
  @Test
  void hydrateMapRejectsUnresolvedBasis() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.flowAssuranceHydrate()).getAsJsonObject();
    input.addProperty("model", "not-an-eos");
    JsonObject unknown = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", unknown.get("status").getAsString(), unknown.toString());
    assertTrue(unknown.toString().contains("model"));
    input.addProperty("model", "CPA");
    input.add("analysisConfig", JsonParser.parseString("{MEG_wt_pct:20}"));
    JsonObject ignored = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", ignored.get("status").getAsString(), ignored.toString());
    assertTrue(ignored.toString().contains("analysisConfig"));
    input.remove("analysisConfig");
    for (String extra : new String[] {"inhibitor", "tbpFractions", "plusFraction"}) {
      input.addProperty(extra, "ignored");
      JsonObject rejected = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
      assertEquals("error", rejected.get("status").getAsString(), extra);
      input.remove(extra);
    }
    for (String amounts : new String[] {"{water:0,methane:0}", "{water:1,methane:-0.1}", "{water:1,methane:'NaN'}"}) {
      input.add("components", JsonParser.parseString(amounts));
      JsonObject invalid = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
      assertEquals("error", invalid.get("status").getAsString(), amounts);
    }
  }

  /**
   * Provides the executable JSON example used by the agent-facing CPA boundary workflow.
   *
   * @return normalized 90/8/2 dry-gas composition with 100 ppmv wet water at 50 bara
   */
  private JsonObject waterBoundaryInput() {
    return JsonParser.parseString("{\"analysis\":\"waterPhaseBoundaries\",\"model\":\"CPA\","
        + "\"temperature_C\":20.0,\"pressure_bara\":50.0,\"components\":{"
        + "\"methane\":0.89991,\"ethane\":0.079992,\"propane\":0.019998,\"water\":0.0001}}").getAsJsonObject();
  }

  @Test
  void testHydrateRisk() {
    String result = FlowAssuranceRunner.run(ExampleCatalog.flowAssuranceHydrate());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), result);
    JsonObject data = obj.getAsJsonObject("data");
    // The shipped example (CPA wet gas, 20 C, 100 bara) must give a real hydrate temperature, not NaN -> LOW.
    assertEquals(0, data.get("unknownPointCount").getAsInt(), result);
    JsonObject point = data.getAsJsonArray("profile").get(0).getAsJsonObject();
    double hydrateT = point.get("hydrateTemperature_C").getAsDouble();
    assertTrue(hydrateT > 5.0 && hydrateT < 30.0, "hydrate T at 100 bara should be ~15-25 C, got " + hydrateT);
    assertTrue(!"UNKNOWN".equals(data.get("overallRisk").getAsString()));
  }

  @Test
  void testCpaDefaultsToCpaMixingRule() {
    // With the SRK kij database ("classic") CPA gives ~0 C here; with the CPA rule ~16 C (SRK classic: 16.3 C).
    String input = "{\"model\":\"CPA\",\"temperature_C\":10.0,\"pressure_bara\":100.0,"
        + "\"components\":{\"methane\":0.9,\"ethane\":0.05,\"CO2\":0.02,\"water\":0.03},\"analysis\":\"hydrateRiskMap\"}";
    JsonObject obj = JsonParser.parseString(FlowAssuranceRunner.run(input)).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), obj.toString());
    double hydrateT = obj.getAsJsonObject("data").getAsJsonArray("profile").get(0).getAsJsonObject()
        .get("hydrateTemperature_C").getAsDouble();
    assertTrue(hydrateT > 10.0 && hydrateT < 22.0, "CPA hydrate T at 100 bara should be ~16 C, got " + hydrateT);
  }

  @Test
  void testHydrateRiskWithoutWaterIsErrorNotLowRisk() {
    String input = "{\"model\":\"SRK\",\"temperature_C\":10.0,\"pressure_bara\":100.0,"
        + "\"components\":{\"methane\":0.9,\"ethane\":0.1},\"analysis\":\"hydrateRiskMap\"}";
    JsonObject obj = JsonParser.parseString(FlowAssuranceRunner.run(input)).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString(), obj.toString());
    String text = obj.toString();
    assertTrue(text.contains("RESULT_NOT_AVAILABLE"), text);
    assertTrue(text.contains("water"), text);
    assertTrue(obj.has("partialData"));
    JsonObject partial = obj.getAsJsonObject("partialData");
    assertEquals("SRK-EOS", partial.get("model").getAsString());
    assertEquals(2, partial.get("mixingRule").getAsInt());
    assertEquals(0.1, partial.getAsJsonObject("feed").getAsJsonObject("components").get("ethane").getAsDouble(), 1e-14);
  }

  @Test
  void testNullInput() {
    String result = FlowAssuranceRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void testDemulsifierDoseOptimization() {
    String input = "{" + "\"analysis\":\"demulsifierDoseOptimization\"," + "\"untreatedOIW_mgL\":120.0,"
        + "\"waterRate_m3_h\":100.0," + "\"halfEffectDosePpm\":10.0," + "\"maxRemovalFraction\":0.85,"
        + "\"optimumDosePpm\":60.0," + "\"holdUpVolume_m3\":10.0," + "\"projectedDailyWater_m3\":2400.0,"
        + "\"monthlySamples\":[{\"oiw_mgL\":20.0,\"waterVolume_m3\":2400.0}]," + "\"dayOfMonth\":5" + "}";

    String result = FlowAssuranceRunner.run(input);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.getAsJsonObject("data").has("lastRecommendation"));
    assertTrue(
        obj.getAsJsonObject("data").getAsJsonObject("lastRecommendation").get("setpointDosePpm").getAsDouble() > 0.0);
  }

  /** Verify mass basis, aqueous partition and a positive bounded dose. */
  @Test
  void dose() {
    String input = "{analysis:'hydrateDose',components:{methane:0.9,water:0.1},pressure_bara:60,temperature_C:10,requiredMargin_C:2,waterBasis:'freeWater',waterKgPerHour:100,maxKgPerKgWater:0.5,inhibitor:'MEG'}";
    JsonObject response = JsonParser.parseString(FlowAssuranceRunner.run(input)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonObject data = response.getAsJsonObject("data");
    assertTrue(data.get("margin_C").getAsDouble() >= 2);
    assertTrue(data.get("aqueousWtPct").getAsDouble() > 0);
    assertEquals(100 * data.get("kgPerKgWater").getAsDouble(), data.get("injectionKgPerHour").getAsDouble(), 1e-7);
    assertEquals("error", JsonParser.parseString(FlowAssuranceRunner.run(input.replace("freeWater", "unknown")))
        .getAsJsonObject().get("status").getAsString());
  }

  /** Report a named field for each omitted or null input and the correct dose bound. */
  @Test
  void hydrateDoseValidatesRequiredInputs() {
    for (String field : new String[] {"inhibitor", "waterBasis", "pressure_bara", "temperature_C", "requiredMargin_C",
        "waterKgPerHour", "maxKgPerKgWater"}) {
      JsonObject input = hydrateDoseReportInput();
      input.remove(field);
      assertDoseError(input, field + " is required");
      input.add(field, com.google.gson.JsonNull.INSTANCE);
      assertDoseError(input, field + " is required");
    }
    JsonObject input = hydrateDoseReportInput();
    input.addProperty("maxKgPerKgWater", 3);
    assertDoseError(input, "at most 2 kg");
    input = hydrateDoseReportInput();
    input.addProperty("requiredMargin_C", -3);
    assertDoseError(input, "requiredMargin_C");
    input = hydrateDoseReportInput();
    input.addProperty("waterKgPerHour", "1800");
    assertDoseError(input, "waterKgPerHour must be a finite number");
    input = hydrateDoseReportInput();
    input.add("pressure_bara", JsonParser.parseString("1e999"));
    assertDoseError(input, "pressure_bara must be a finite number");
  }

  /** Preserve the reported fresh-reference physics and calculate only additional injection for an inhibited feed. */
  @Test
  void hydrateDoseWithInitialInhibitor() {
    JsonObject input = hydrateDoseReportInput();
    JsonObject fresh = doseData(input);
    assertEquals(51.95, fresh.get("aqueousWtPct").getAsDouble(), 0.2);
    assertEquals(21.885, fresh.get("uninhibited_C").getAsDouble(), 0.05);
    input.getAsJsonObject("components").addProperty("MEG", 0.0025);
    JsonObject lean = doseData(input);
    assertEquals(fresh.get("kgPerKgWater").getAsDouble(), fresh.get("totalKgPerKgWater").getAsDouble(), 1e-8);
    double initial = lean.get("initialKgPerKgWater").getAsDouble();
    double added = lean.get("kgPerKgWater").getAsDouble();
    assertEquals(0.0025 * 62.07 / (0.025 * 18.015), initial, 0.0002);
    assertTrue(added > 0 && added < fresh.get("kgPerKgWater").getAsDouble(), lean.toString());
    assertEquals(51.95, lean.get("aqueousWtPct").getAsDouble(), 0.2);
    assertEquals(fresh.get("totalKgPerKgWater").getAsDouble(), lean.get("totalKgPerKgWater").getAsDouble(), 0.001);
    assertEquals(initial + added, lean.get("totalKgPerKgWater").getAsDouble(), 1e-8);
    assertEquals(added * 1800, lean.get("injectionKgPerHour").getAsDouble(), 1e-6);
    assertEquals((initial + added) * 1800, lean.get("totalInhibitorKgPerHour").getAsDouble(), 1e-6);
    assertEquals(lean.get("totalInhibitorKgPerHour").getAsDouble(),
        lean.get("aqueousInhibitorKgPerHour").getAsDouble() + lean.get("nonAqueousKgPerHour").getAsDouble(), 1e-6);
    assertTrue(lean.get("margin_C").getAsDouble() >= 3 && !lean.has("uninhibited_C"), lean.toString());
    assertTrue(lean.get("initialHydrateTemperature_C").getAsDouble() < fresh.get("uninhibited_C").getAsDouble());
    input.addProperty("temperature_C", 40);
    JsonObject sufficient = doseData(input);
    assertEquals(0, sufficient.get("injectionKgPerHour").getAsDouble(), 0);
    assertEquals(initial, sufficient.get("totalKgPerKgWater").getAsDouble(), 1e-8);
    assertTrue(sufficient.get("aqueousWtPct").getAsDouble() > 0);
    input.addProperty("maxKgPerKgWater", 0.1);
    assertDoseError(input, "Initial inhibitor exceeds");
    input.addProperty("maxKgPerKgWater", 2);
    input.getAsJsonObject("components").addProperty("methanol", 0.001);
    assertDoseError(input, "only one inhibitor");
  }

  /** Colab 1122: a dose limit that is too low gives the temperature reached, the target and the difference. */
  @Test
  void hydrateDoseLimitTooLowReportsShortfall() {
    JsonObject input = hydrateDoseReportInput();
    JsonObject solved = doseData(input);
    double needed = solved.get("totalKgPerKgWater").getAsDouble();
    double limit = 0.9 * needed;
    input.addProperty("maxKgPerKgWater", limit);
    JsonObject error = doseLimitError(input);
    JsonObject partial = error.getAsJsonObject("partialData");
    double reached = partial.get("hydrateTemperatureAtMaxDose_C").getAsDouble();
    assertFalse(partial.get("marginMet").getAsBoolean());
    assertFalse(partial.has("kgPerKgWater"), "the limit must not look like a calculated dose");
    assertEquals(-1.0, partial.get("targetHydrateTemperature_C").getAsDouble(), 1e-12);
    assertTrue(reached > -1.0 && reached < solved.get("uninhibited_C").getAsDouble(), partial.toString());
    assertEquals(reached + 1.0, partial.get("shortfall_C").getAsDouble(), 1e-12);
    assertEquals(2.0 - reached, partial.get("marginAtMaxDose_C").getAsDouble(), 1e-12);
    assertEquals(3.0, partial.get("requiredMargin_C").getAsDouble(), 0.0);
    assertEquals(solved.get("uninhibited_C").getAsDouble(), partial.get("initialHydrateTemperature_C").getAsDouble(),
        1e-9);
    assertEquals(limit, partial.get("maxKgPerKgWater").getAsDouble(), 0.0);
    String message = error.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
    assertTrue(message.contains(String.format(java.util.Locale.ROOT, "is %.2f C", reached)), message);
    assertTrue(message.contains(String.format(java.util.Locale.ROOT, "%.4g kg MEG", limit)), message);
    assertTrue(message.contains("target of -1.00 C"), message);

    // The reported temperature belongs to the limit: a margin just inside it is solved with a dose close to the limit.
    input.addProperty("requiredMargin_C", partial.get("marginAtMaxDose_C").getAsDouble() - 0.01);
    assertEquals(limit, doseData(input).get("totalKgPerKgWater").getAsDouble(), 0.002);
  }

  /** The limit is the total dose, so inhibitor in the feed leaves less to add but gives the same temperature. */
  @Test
  void hydrateDoseLimitCountsInhibitorInFeed() {
    JsonObject input = hydrateDoseReportInput();
    input.addProperty("maxKgPerKgWater", 0.5);
    JsonObject fresh = doseLimitError(input).getAsJsonObject("partialData");
    assertEquals(0.0, fresh.get("initialKgPerKgWater").getAsDouble(), 0.0);
    assertEquals(0.5, fresh.get("maxAddedKgPerKgWater").getAsDouble(), 0.0);
    input.getAsJsonObject("components").addProperty("MEG", 0.0025);
    JsonObject lean = doseLimitError(input).getAsJsonObject("partialData");
    double initial = lean.get("initialKgPerKgWater").getAsDouble();
    assertEquals(0.0025 * 62.07 / (0.025 * 18.015), initial, 0.0002);
    assertEquals(0.5 - initial, lean.get("maxAddedKgPerKgWater").getAsDouble(), 1e-12);
    assertEquals(fresh.get("hydrateTemperatureAtMaxDose_C").getAsDouble(),
        lean.get("hydrateTemperatureAtMaxDose_C").getAsDouble(), 0.02);
    assertTrue(
        lean.get("initialHydrateTemperature_C").getAsDouble() < fresh.get("initialHydrateTemperature_C").getAsDouble());
  }

  /** The advice is to raise the limit only when the tool accepts a higher one. */
  @Test
  void hydrateDoseLimitAdviceDependsOnLimit() {
    JsonObject input = hydrateDoseReportInput();
    input.addProperty("maxKgPerKgWater", 0.5);
    assertTrue(remediation(doseLimitError(input)).startsWith("Raise maxKgPerKgWater"));
    input.addProperty("temperature_C", -15);
    input.addProperty("maxKgPerKgWater", 2);
    assertTrue(remediation(doseLimitError(input)).startsWith("maxKgPerKgWater is already at its upper limit"));
  }

  /** Methanol and ethanol behavior is preserved rather than treating all alcohols as equivalent. */
  @Test
  void hydrateDoseOtherAlcoholReferences() {
    JsonObject input = hydrateDoseReportInput();
    input.addProperty("inhibitor", "methanol");
    assertEquals(39.06, doseData(input).get("aqueousWtPct").getAsDouble(), 0.2);
    input.addProperty("inhibitor", "ethanol");
    assertDoseError(input, "not bracketed");
  }

  /** The seven fields are required only in the hydrate dose analysis, including the bound documentation. */
  @Test
  void hydrateDoseSchema() {
    JsonObject schema = JsonParser.parseString(SchemaCatalog.flowAssuranceInputSchema()).getAsJsonObject();
    JsonObject dose = null;
    for (com.google.gson.JsonElement condition : schema.getAsJsonArray("allOf")) {
      if (condition.getAsJsonObject().get("if").toString().contains("hydrateDose"))
        dose = condition.getAsJsonObject().getAsJsonObject("then");
    }
    assertNotNull(dose);
    JsonArray required = dose.getAsJsonArray("required");
    assertEquals(7, required.size());
    for (String field : new String[] {"inhibitor", "waterBasis", "pressure_bara", "temperature_C", "requiredMargin_C",
        "waterKgPerHour", "maxKgPerKgWater"})
      assertTrue(required.contains(new com.google.gson.JsonPrimitive(field)));
    assertEquals(2, dose.getAsJsonObject("properties").getAsJsonObject("maxKgPerKgWater").get("maximum").getAsInt());
    // The fluid is required by condition, because analyses such as emulsionViscosity do without it.
    assertEquals("[\"analysis\"]", schema.getAsJsonArray("required").toString());
  }

  private static JsonObject hydrateDoseReportInput() {
    return JsonParser.parseString("{analysis:'hydrateDose',components:{methane:0.845,ethane:0.060,"
        + "propane:0.028,'n-butane':0.012,nitrogen:0.008,CO2:0.022,water:0.025},model:'CPA',"
        + "pressure_bara:150,temperature_C:2,requiredMargin_C:3,waterBasis:'freeWater',"
        + "waterKgPerHour:1800,maxKgPerKgWater:2,inhibitor:'MEG'}").getAsJsonObject();
  }

  private static JsonObject doseData(JsonObject input) {
    JsonObject response = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    return response.getAsJsonObject("data");
  }

  /**
   * Runs a dose analysis whose limit is too low.
   *
   * @param input dose specification
   * @return the error response
   */
  private static JsonObject doseLimitError(JsonObject input) {
    JsonObject response = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString(), response.toString());
    assertFalse(response.has("data"), response.toString());
    assertEquals("DOSE_LIMIT_TOO_LOW",
        response.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString(), response.toString());
    return response;
  }

  /**
   * Reads the advice of the first error.
   *
   * @param response error response
   * @return remediation text
   */
  private static String remediation(JsonObject response) {
    return response.getAsJsonArray("errors").get(0).getAsJsonObject().get("remediation").getAsString();
  }

  private static void assertDoseError(JsonObject input, String message) {
    JsonObject response = JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString(), response.toString());
    assertTrue(
        response.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString().contains(message),
        response.toString());
  }

  /** Colab 945: retain computed fractions when the requested window misses the wax onset. */
  @Test
  void waxOnsetOutsideRequestedRange() {
    JsonObject input = JsonParser.parseString("{analysis:'waxAppearance',model:'PR',temperature_C:40,pressure_bara:100,"
        + "components:{nitrogen:0.004,CO2:0.012,methane:0.430,ethane:0.085,propane:0.055,'i-butane':0.011,"
        + "'n-butane':0.026,'i-pentane':0.012,'n-pentane':0.015,'n-hexane':0.022,'n-heptane':0.028,"
        + "'n-octane':0.030,'n-decane':0.045,nC12:0.050,nC16:0.055,nC20:0.060,nC24:0.060}}").getAsJsonObject();
    JsonObject cold = waxWindow(input, 0, 20);
    assertEquals("partial", cold.get("status").getAsString(), cold.toString());
    assertEquals("warning", cold.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject coldData = cold.getAsJsonObject("data");
    assertEquals("WAX_AT_WARM_BOUNDARY", coldData.get("waxOnsetStatus").getAsString());
    assertTrue(coldData.get("waxAppearanceTemperature_C").isJsonNull());
    assertEquals(5, coldData.get("successfulFlashCount").getAsInt());
    assertEquals(0.0815751, coldData.getAsJsonObject("warmBoundary").get("waxWeightFraction").getAsDouble(), 1e-4);
    assertEquals(0.410459, coldData.getAsJsonObject("coldBoundary").get("waxWeightFraction").getAsDouble(), 1e-4);

    JsonObject warm = waxWindow(input, 30, 100);
    assertEquals("partial", warm.get("status").getAsString(), warm.toString());
    JsonObject warmData = warm.getAsJsonObject("data");
    assertEquals("NO_WAX_IN_RANGE", warmData.get("waxOnsetStatus").getAsString());
    assertEquals(0.0, warmData.getAsJsonObject("coldBoundary").get("waxWeightFraction").getAsDouble());

    JsonObject bracketed = waxWindow(input, 0, 100);
    assertEquals("success", bracketed.get("status").getAsString(), bracketed.toString());
    JsonObject bracketedData = bracketed.getAsJsonObject("data");
    assertEquals("ONSET_FOUND", bracketedData.get("waxOnsetStatus").getAsString());
    assertEquals(22.5586, bracketedData.get("waxAppearanceTemperature_C").getAsDouble(), 0.03);

    input.add("components", JsonParser.parseString("{methane:0.90,ethane:0.07,propane:0.03}"));
    JsonObject dryGas = waxWindow(input, 0, 100);
    assertEquals("error", dryGas.get("status").getAsString());
    assertEquals("NO_WAX_FORMERS", dryGas.getAsJsonObject("partialData").get("waxOnsetStatus").getAsString());
  }

  /**
   * Runs a 5 C grid using the supplied feed.
   *
   * @param feed wax request with fluid conditions
   * @param low cold endpoint in degrees Celsius
   * @param high warm endpoint in degrees Celsius
   * @return runner response
   */
  private static JsonObject waxWindow(JsonObject feed, double low, double high) {
    JsonObject input = feed.deepCopy();
    JsonObject range = new JsonObject();
    range.addProperty("startC", low);
    range.addProperty("endC", high);
    range.addProperty("stepC", 5.0);
    input.add("temperatureRange", range);
    return JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
  }

  /** Check an independent stock-oil station and calibration using synthetic observations. */
  @Test
  void stockWax() {
    String base = "{analysis:'waxAppearance',model:'SRK',waxModel:'Coutinho',waxBasis:'stockOil',pressure_bara:1,components:{methane:6.78},tbpFractions:[{name:'C19',moleFraction:10.13,molarMass_kg_mol:0.170,density_g_cm3:0.7814}],plusFraction:{name:'C20',moleFraction:10.62,molarMass_kg_mol:0.381,density_g_cm3:0.85087},temperatureRange:{startC:-10,endC:90,stepC:10},";
    JsonObject result = JsonParser
        .parseString(FlowAssuranceRunner
            .run(base + "profilePoints:[{km:1,pressure_bara:1,temperature_C:20}],sensitivityFraction:0.05}"))
        .getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertTrue(data.getAsJsonArray("profile").get(0).getAsJsonObject().get("waxMassFraction").getAsDouble() > 0.024);
    assertEquals(2, data.getAsJsonArray("sensitivityFixedKij").size());
    JsonObject fit = JsonParser.parseString(FlowAssuranceRunner.run(base
        + "waxCalibration:{wat_C:62,watSigma_C:1,candidates:[{tripleFactor:0.99}],fractions:[{temperature_C:20,massFraction:0.05,sigma:0.01}]}}"))
        .getAsJsonObject();
    assertEquals("success", fit.get("status").getAsString(), fit.toString());
    assertEquals(2, fit.getAsJsonObject("data").getAsJsonArray("calibrationHistory").size());
  }

  /** The emulsion viscosity tool gives a usable number or an error. */
  @Nested
  class EmulsionViscosityRunner {

    private static JsonObject run(String fields) {
      return JsonParser.parseString(FlowAssuranceRunner
          .run(("{'analysis':'emulsionViscosity','components':{}," + "'waterViscosity_cP':0.5," + fields + "}")
              .replace('\'', '"')))
          .getAsJsonObject();
    }

    private static double viscosity(String fields) {
      return run(fields).getAsJsonObject("data").getAsJsonObject("results").get("effectiveViscosity_cP").getAsDouble();
    }

    @Test
    void mediumOilHasNoJump() {
      assertTrue(viscosity("'oilViscosity_cP':100,'waterCut':0.20") < 200.0);
      assertTrue(viscosity("'oilViscosity_cP':100,'waterCut':0.25") < 300.0);
      JsonObject data = run("'oilViscosity_cP':100,'waterCut':0.25").getAsJsonObject("data");
      assertEquals(21, data.getAsJsonArray("viscosityCurve").size());
    }

    @Test
    void thermodynamicModelIsNotTheViscosityEquation() {
      String input = "'oilViscosity_cP':30,'waterCut':0.15,";
      assertEquals(viscosity(input + "'model':'SRK'"), viscosity(input + "'emulsionModel':'pal_rhodes'"), 1e-9);
      assertEquals(viscosity(input + "'model':'woelflin'"), viscosity(input + "'emulsionModel':'woelflin'"), 1e-9);
      assertEquals(54.7, viscosity(input + "'emulsionModel':'woelflin'"), 0.05);
    }

    /** Colab 1125: the reply showed 50 bara and 850 kg/m3 as inputs, also for a request at 20 bara. */
    @Test
    void inputsAreThoseOfTheRequest() {
      String used = "'oilViscosity_cP':10,'waterCut':0.30";
      JsonObject plain = run(used).getAsJsonObject("data");
      assertEquals(
          JsonParser
              .parseString("{oilViscosity_cP:10.0,waterViscosity_cP:0.5,waterCut:0.3,emulsionModel:'pal_rhodes'}"),
          plain.get("inputs"));
      assertEquals(26.163222, plain.getAsJsonObject("results").get("effectiveViscosity_cP").getAsDouble(), 1e-6);

      JsonObject cold = run(used + ",'pressure_bara':20,'temperature_C':5,'model':'SRK','mixingRule':'classic'")
          .getAsJsonObject("data");
      assertEquals(plain.get("inputs"), cold.get("inputs"));
      assertEquals(plain.get("results"), cold.get("results"));
      assertEquals(
          JsonParser.parseString("{temperature_C:5,pressure_bara:20,model:'SRK',mixingRule:'classic',components:{}}"),
          cold.get("unusedInputs"));
      assertTrue(cold.get("notes").toString().contains("the pressure, the densities"), cold.toString());
    }

    @Test
    void usedFieldsAreNotListedAsUnused() {
      JsonObject data = run("'oilViscosity_cP':30,'waterCut':0.2,'inversionWaterCut':0.6,'model':'woelflin'")
          .getAsJsonObject("data");
      assertEquals("woelflin", data.getAsJsonObject("inputs").get("emulsionModel").getAsString());
      assertEquals(0.6, data.getAsJsonObject("inputs").get("inversionWaterCut").getAsDouble(), 0.0);
      assertEquals(Set.of("components"), data.getAsJsonObject("unusedInputs").keySet());

      JsonObject bare = analyse("analysis:'emulsionViscosity',oilViscosity_cP:30,waterViscosity_cP:0.5,waterCut:0.2");
      assertFalse(bare.getAsJsonObject("data").has("unusedInputs"), bare.toString());
      // The temperature has no effect, so a request without it has nothing assumed.
      assertFalse(bare.has("warnings"), bare.toString());
    }

    @Test
    void wrongInputGivesAnErrorThatNamesTheField() {
      String[][] cases = {{"'oilViscosity_cP':30,'waterCut':30", "waterCut"},
          {"'oilViscosity_cP':-5,'waterCut':0.2", "oilViscosity"},
          {"'oilViscosity_cP':30,'waterCut':0.2,'emulsionModel':'unknown'", "pal_rhodes"},
          {"'oilViscosity_cP':30,'waterCut':0.8,'inversionWaterCut':0.85", "0.80 of the volume"}};
      for (String[] wrong : cases) {
        JsonObject reply = run(wrong[0]);
        assertEquals("error", reply.get("status").getAsString());
        assertTrue(reply.get("errors").toString().contains(wrong[1]), reply.toString());
      }
    }
  }

  /**
   * Runs an analysis.
   *
   * @param input lenient JSON without the outer braces
   * @return the reply
   */
  private static JsonObject analyse(String input) {
    return JsonParser.parseString(FlowAssuranceRunner.run("{" + input + "}")).getAsJsonObject();
  }

  /** The case of NeqSim-Colab issue 635, where 2 and 45 mol% CO2 gave the same 79.6 bar and 65 mm/yr. */
  @Test
  void corrosionUsesTheSuppliedComposition() {
    String base = "analysis:'CO2Corrosion',model:'CPA',temperature_C:60,pressure_bara:80,flowVelocity_m_s:2,";
    JsonObject lean = analyse(base + "components:{methane:0.93,CO2:0.02,water:0.05}");
    JsonObject rich = analyse(base + "components:{methane:0.50,CO2:0.45,water:0.05}");
    assertEquals(80.0 * 0.02 / 0.95, partialPressure(lean, "co2"), 0.03);
    assertEquals(80.0 * 0.45 / 0.95, partialPressure(rich, "co2"), 0.6);
    double leanRate = lean.getAsJsonObject("data").getAsJsonObject("corrosionResults").get("correctedRate_mmyr")
        .getAsDouble();
    double richRate = rich.getAsJsonObject("data").getAsJsonObject("corrosionResults").get("correctedRate_mmyr")
        .getAsDouble();
    assertTrue(leanRate > 0.0 && leanRate < 0.5 * richRate, leanRate + " and " + richRate);

    JsonObject replaced = analyse(base + "components:{methane:0.50,CO2:0.45,water:0.05},CO2MoleFraction:0.02");
    assertEquals(1.6, partialPressure(replaced, "co2"), 0.03);
    assertTrue(replaced.get("warnings").toString().contains("replaces"));
    JsonObject alone = analyse(base + "CO2MoleFraction:0.02,H2SMoleFraction:0.001");
    assertEquals(1.6, partialPressure(alone, "co2"), 0.03);
    assertEquals(0.08, partialPressure(alone, "h2s"), 0.002);
    assertTrue(alone.get("warnings").toString().contains("Liquid water is assumed"));
  }

  /** Different unit representations of the same 60 Celsius, 80 bara corrosion case must agree. */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"temperature:333.15 | pressure:80",
      "temperature:{value:333.15} | pressure:{value:80}",
      "temperature:{value:60,unit:'C'} | pressure:{value:78.98675,unit:'barg'}",
      "temperature:{value:140,unit:'F'} | pressure:{value:8000000,unit:'Pa'}",
      "temperature:{value:599.67,unit:'R'} | pressure:{value:80,unit:'bara'}",
      "temperature:{value:333.15,unit:'K'} | pressure:{value:1160.30144632,unit:'psi'}",
      "temperature:{value:60,unit:'C'} | pressure:{value:1160.30144632,unit:'psia'}",
      "temperature:333.15 | pressure:{value:8000,unit:'kPa'}", "temperature:333.15 | pressure:{value:8,unit:'MPa'}",
      "temperature:333.15 | pressure:{value:78.9538613373,unit:'atm'}"})
  void equivalentCorrosionConditions(String temperature, String pressure) {
    String common = "analysis:'CO2Corrosion',CO2MoleFraction:0.02,flowVelocity_m_s:2,";
    JsonObject expected = analyse(common + "temperature_C:60,pressure_bara:80");
    JsonObject actual = analyse(common + temperature + "," + pressure);
    assertEquals(1.6, partialPressure(expected, "co2"), 0.03);
    assertEquals(partialPressure(expected, "co2"), partialPressure(actual, "co2"), 1e-7);
    double expectedRate = expected.getAsJsonObject("data").getAsJsonObject("corrosionResults").get("correctedRate_mmyr")
        .getAsDouble();
    double actualRate = actual.getAsJsonObject("data").getAsJsonObject("corrosionResults").get("correctedRate_mmyr")
        .getAsDouble();
    assertEquals(expectedRate, actualRate, 1e-6);
  }

  /** Nonfinite condition values must fail before they reach the corrosion model. */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"temperature:{value:1e309,unit:'K'} | pressure_bara:80",
      "temperature_C:60 | pressure:{value:1e309,unit:'bara'}"})
  void nonfiniteCorrosionConditions(String temperature, String pressure) {
    JsonObject actual = analyse(
        "analysis:'CO2Corrosion',CO2MoleFraction:0.02,flowVelocity_m_s:2," + temperature + "," + pressure);
    assertEquals("error", actual.get("status").getAsString(), actual.toString());
    assertTrue(actual.get("errors").toString().contains("finite"), actual.toString());
  }

  /** The rate was 79 mm/yr at 120 Celsius with a passed quality gate. */
  @Test
  void corrosionInHotWaterIsLimitedByTheFilm() {
    String base = "analysis:'CO2Corrosion',flowVelocity_m_s:3,pipeDiameter_m:0.25,pressure_bara:100,"
        + "components:{methane:0.88,CO2:0.02,water:0.10},temperature_C:";
    JsonObject hot = analyse(base + "120");
    JsonObject data = hot.getAsJsonObject("data");
    double rate = data.getAsJsonObject("corrosionResults").get("correctedRate_mmyr").getAsDouble();
    double norsokRate = data.getAsJsonObject("norsokM506").get("correctedRate_mmyr").getAsDouble();
    assertTrue(rate < 2.0 * norsokRate && rate > 0.5 * norsokRate, rate + " and " + norsokRate);
    assertTrue(!data.toString().contains("feCO3"));

    JsonObject cold = analyse(base + "25");
    assertTrue(cold.get("warnings").toString().contains("corrosion rate is uncertain"), cold.toString());
    assertEquals("warning", cold.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * Reads a partial pressure.
   *
   * @param reply reply of the corrosion analysis
   * @param gas co2 or h2s
   * @return partial pressure in bar
   */
  private static double partialPressure(JsonObject reply, String gas) {
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    return reply.getAsJsonObject("data").getAsJsonObject("flashResults").get(gas + "PartialPressure_bar").getAsDouble();
  }

  /** A supplied-fluid flash should keep both model limitations and missing input warnings. */
  @Test
  void erosionKeepsModelAndAssumptionWarnings() {
    JsonObject reply = analyse("analysis:'erosion',mixtureVelocity_m_s:15,model:'GERG2008',"
        + "components:{methane:0.999,benzene:0.001},temperature_C:25,pressure_bara:10");
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    String warnings = reply.getAsJsonArray("warnings").toString();
    assertTrue(warnings.contains("does not have benzene"), warnings);
    assertTrue(warnings.contains("sandRate_kg_day"), warnings);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  @Test
  void cooldownAndErosionUseTheSuppliedFluid() {
    String methane = "components:{methane:1.0},temperature_C:60,pressure_bara:80";
    String decane = "components:{nC10:1.0},temperature_C:20,pressure_bara:10";
    String cooldown = "analysis:'pipelineCooldown',targetTemperature_C:10,overallUValue_W_m2K:5,";
    JsonObject gas = analyse(cooldown + methane).getAsJsonObject("data");
    JsonObject oil = analyse(cooldown + decane).getAsJsonObject("data");
    // CoolProp 8.0.0: methane 50.16 kg/m3 and 2722 J/kgK, n-decane 731.1 kg/m3
    assertEquals(50.16, gas.getAsJsonObject("fluidProperties").get("density_kg_m3").getAsDouble(), 1.0);
    assertEquals(2722.0, gas.getAsJsonObject("fluidProperties").get("specificHeat_J_kgK").getAsDouble(), 100.0);
    assertEquals(731.1, oil.getAsJsonObject("fluidProperties").get("density_kg_m3").getAsDouble(), 40.0);
    assertTrue(gas.get("timeToTargetTemperature_hours").getAsDouble() > 0.0);

    String erosion = "analysis:'erosion',mixtureVelocity_m_s:15,";
    JsonObject gasLine = analyse(erosion + methane);
    // API RP 14E: 122 / sqrt(density)
    assertEquals(122.0 / Math.sqrt(50.16), findNumber(gasLine.getAsJsonObject("data"), "erosionalVelocity"), 0.4);
    assertTrue(findNumber(analyse(erosion + decane).getAsJsonObject("data"), "erosionalVelocity") < 5.0);
    assertTrue(gasLine.get("warnings").toString().contains("sandRate_kg_day"));
  }

  /** The original wet-feed reproducer varies U inversely and accepts aliases and the thermal config object. */
  @Test
  void cooldownReadsActualGeometryAndHeatTransfer() {
    String wet = "analysis:'pipelineCooldown',model:'CPA',temperature_C:45,pressure_bara:110,"
        + "components:{methane:0.82,ethane:0.06,propane:0.03,nC10:0.04,water:0.05}";
    JsonObject defaults = analyse(wet);
    assertEquals("success", defaults.get("status").getAsString(), defaults.toString());
    double tau = defaults.getAsJsonObject("data").get("timeConstant_hours").getAsDouble();
    assertEquals(8.41978144, tau, 0.001);
    for (double u : new double[] {1.0, 6.0, 20.0}) {
      JsonObject changed = analyse(wet + ",analysisConfig:{overallUValue_Wm2K:" + u + "}");
      assertEquals("success", changed.get("status").getAsString(), changed.toString());
      JsonObject data = changed.getAsJsonObject("data");
      assertEquals(u, data.get("overallUValue_Wm2K").getAsDouble(), 1e-12);
      assertEquals(tau * 3.0 / u, data.get("timeConstant_hours").getAsDouble(), 1e-10);
    }
    JsonObject flat = analyse(wet + ",overallUValue_W_m2K:20").getAsJsonObject("data");
    assertEquals(tau * 3.0 / 20.0, flat.get("timeConstant_hours").getAsDouble(), 1e-10);
    JsonObject geometry = analyse(wet + ",analysisConfig:{internalDiameter_m:0.6,wallThickness_mm:40,"
        + "insulationThickness_mm:200,ambientTemperature_C:-10,targetTemperature_C:20,overallUValue_Wm2K:3}");
    assertEquals("success", geometry.get("status").getAsString(), geometry.toString());
    JsonObject data = geometry.getAsJsonObject("data");
    assertEquals(0.6, data.get("internalDiameter_m").getAsDouble(), 1e-12);
    assertEquals(40.0, data.get("wallThickness_mm").getAsDouble(), 1e-12);
    assertEquals(200.0, data.get("insulationThickness_mm").getAsDouble(), 1e-12);
    assertEquals(-10.0, data.get("ambientTemperature_C").getAsDouble(), 1e-12);
    assertTrue(data.get("timeConstant_hours").getAsDouble() > tau);
    assertTrue(data.get("timeToTargetTemperature_hours").getAsDouble() > 0.0);
    for (String field : new String[] {"internalDiameter_m", "wallThickness_m", "insulationThickness_m",
        "ambientTemperature_C", "overallUValue_W_m2K"}) {
      assertTrue(!geometry.toString().contains(field + " is not given"), geometry.toString());
    }
  }

  /** Layer resistance is evaluated when insulation thickness is supplied instead of U. */
  @Test
  void cooldownUsesLayerResistanceForInsulationSweep() {
    String fluid = "analysis:'pipelineCooldown',temperature_C:45,fluidDensity_kg_m3:100,fluidSpecificHeat_J_kgK:2500";
    JsonObject thin = analyse(fluid + ",insulationThickness_mm:10").getAsJsonObject("data");
    JsonObject thick = analyse(fluid + ",analysisConfig:{insulationThickness_mm:200}").getAsJsonObject("data");
    assertEquals(10.0, thin.get("insulationThickness_mm").getAsDouble(), 1e-12);
    assertEquals(200.0, thick.get("insulationThickness_mm").getAsDouble(), 1e-12);
    assertTrue(thick.get("timeConstant_hours").getAsDouble() > thin.get("timeConstant_hours").getAsDouble());
    assertTrue(thick.get("overallUValue_Wm2K").getAsDouble() < thin.get("overallUValue_Wm2K").getAsDouble());
  }

  /** A misspelling, impossible value or ambiguous location must fail before reporting any cooldown curve. */
  @Test
  void cooldownRejectsInvalidAndAmbiguousThermalInput() {
    String fluid = "analysis:'pipelineCooldown',temperature_C:45,fluidDensity_kg_m3:100,fluidSpecificHeat_J_kgK:2500";
    String[][] invalid = {{"analysisConfig:{bananaThickness_mm:7}", "bananaThickness_mm"},
        {"analysisConfig:{overallUValue_Wm2K:-5}", "overallUValue_Wm2K"},
        {"overallUValue_W_m2K:0", "overallUValue_W_m2K"}, {"internalDiameter_m:-1", "internalDiameter_m"},
        {"wallThickness_mm:0", "wallThickness_mm"}, {"insulationThickness_mm:-1", "insulationThickness_mm"},
        {"ambientTemperature_C:-274", "ambientTemperature_C"}, {"overallUValue_Wm2K:'20'", "overallUValue_Wm2K"},
        {"overallUValue_Wm2K:3,analysisConfig:{overallUValue_W_m2K:20}", "Duplicate"},
        {"pipe:{overallUValue_Wm2K:20}", "pipe"}, {"cooldown:{overallUValue_Wm2K:20}", "cooldown"},
        {"analysisConfig:[]", "analysisConfig"}, {"totalTimeHours:1000000", "totalTimeHours"},
        {"overallUValue_W_m2K:1e100", "five-minute"}};
    for (String[] pair : invalid) {
      JsonObject failed = analyse(fluid + "," + pair[0]);
      assertEquals("error", failed.get("status").getAsString(), failed.toString());
      assertTrue(failed.toString().contains(pair[1]), failed.toString());
      assertTrue(!failed.toString().contains("cooldownProfile"), failed.toString());
    }
  }

  /** The schema exposes both input forms and the existing output-unit aliases. */
  @Test
  void cooldownSchemaDescribesConsumedFields() {
    JsonObject fields = JsonParser.parseString(SchemaCatalog.flowAssuranceInputSchema()).getAsJsonObject()
        .getAsJsonObject("properties");
    JsonObject config = fields.getAsJsonObject("analysisConfig");
    assertTrue(!config.get("additionalProperties").getAsBoolean());
    for (String field : new String[] {"overallUValue_W_m2K", "overallUValue_Wm2K", "wallThickness_mm",
        "insulationThickness_mm", "internalDiameter_m", "ambientTemperature_C", "targetTemperature_C"}) {
      assertTrue(fields.has(field) && config.getAsJsonObject("properties").has(field), field);
    }
  }

  /**
   * Finds a number by the start of its name.
   *
   * @param object JSON object to search, with the objects inside it
   * @param prefix start of the name
   * @return value, NaN when it is not found
   */
  private static double findNumber(JsonObject object, String prefix) {
    for (java.util.Map.Entry<String, com.google.gson.JsonElement> entry : object.entrySet()) {
      if (entry.getValue().isJsonObject()) {
        double inside = findNumber(entry.getValue().getAsJsonObject(), prefix);
        if (!Double.isNaN(inside)) {
          return inside;
        }
      } else if (entry.getKey().startsWith(prefix)) {
        return entry.getValue().getAsDouble();
      }
    }
    return Double.NaN;
  }

  @Test
  void missingGoverningInputIsNamed() {
    String fluid = "components:{methane:0.93,CO2:0.02,water:0.05},temperature_C:60,pressure_bara:80";
    assertTrue(analyse("analysis:'CO2Corrosion'," + fluid).toString().contains("needs flowVelocity_m_s"));
    assertTrue(analyse("analysis:'erosion'," + fluid).toString().contains("needs mixtureVelocity_m_s"));
    assertTrue(analyse("analysis:'asphalteneStability'," + fluid).toString().contains("needs SARA"));
    assertTrue(
        analyse("analysis:'pipelineCooldown',components:{methane:1}").toString().contains("temperature_C is needed"));
    assertTrue(analyse("analysis:'emulsionViscosity',waterCut:0.4").get("warnings").toString()
        .contains("oilViscosity_cP is not given, 10 cP is assumed"));
  }

  /** Invented light oil far above its bubble point, the kind of oil the De Boer method is made to find. */
  private static final String LIGHT_OIL = "components:{nitrogen:0.005,methane:0.5,ethane:0.09,propane:0.07,"
      + "'n-butane':0.05,'n-pentane':0.035,'n-hexane':0.03,'n-heptane':0.07,'n-decane':0.08,nC16:0.07}";

  /** SARA analysis that is stable alone. */
  private static final String STABLE_SARA = "SARA:{saturates:0.35,aromatics:0.40,resins:0.22,asphaltenes:0.03}";

  /**
   * Runs the asphaltene screening.
   *
   * @param input lenient JSON fields without the outer braces
   * @return the reply
   */
  private static JsonObject screenAsphaltenes(String input) {
    return JsonParser.parseString(FlowAssuranceRunner.run("{analysis:'asphalteneStability'," + input + "}"))
        .getAsJsonObject();
  }

  /** The case of NeqSim-Colab issue 791, which was STABLE because 300 bara, 200 bara and 800 kg/m3 were assumed. */
  @Test
  void asphalteneScreeningUsesTheSuppliedOil() {
    JsonObject reply = screenAsphaltenes(LIGHT_OIL + ",temperature_C:100,pressure_bara:400," + STABLE_SARA);
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals("HIGH_RISK", data.get("deBoerRisk").getAsString(), reply.toString());
    assertEquals("STABLE", data.get("saraStability").getAsString());
    assertTrue(!reply.has("warnings"));
    JsonObject basis = data.getAsJsonObject("deBoerBasis");
    assertEquals(400.0, basis.get("reservoirPressure_bara").getAsDouble(), 0.0);
    assertEquals(190.3, basis.get("saturationPressure_bara").getAsDouble(), 1.0);
    assertEquals(545.8, basis.get("density_kg_m3").getAsDouble(), 3.0);
    assertEquals("calculated from components", basis.get("densitySource").getAsString());

    JsonObject heavier = screenAsphaltenes(
        "components:{methane:0.2,'n-heptane':0.3,'n-decane':0.2,nC16:0.3},temperature_C:100,pressure_bara:400,"
            + STABLE_SARA)
        .getAsJsonObject("data").getAsJsonObject("deBoerBasis");
    assertTrue(heavier.get("saturationPressure_bara").getAsDouble() < 100.0, heavier.toString());
    assertTrue(heavier.get("density_kg_m3").getAsDouble() > 650.0, heavier.toString());
  }

  /** Lab weight percent and legacy fractions give identical SARA screening and recorded basis. */
  @Test
  void saraWeightPercentMatchesMassFractions() {
    String oil = "components:{methane:0.38,ethane:0.09,propane:0.07,'n-butane':0.05,'n-pentane':0.04,"
        + "'n-heptane':0.12,nC10:0.13,nC16:0.12},temperature_C:90,pressure_bara:260,";
    JsonObject pctReply = screenAsphaltenes(oil + "SARA:{saturates:62,aromatics:26,resins:9,asphaltenes:3}");
    JsonObject fracReply = screenAsphaltenes(oil + "SARA:{saturates:0.62,aromatics:0.26,resins:0.09,asphaltenes:0.03}");
    assertEquals("success", pctReply.get("status").getAsString(), pctReply.toString());
    assertEquals("success", fracReply.get("status").getAsString(), fracReply.toString());
    JsonObject pct = pctReply.getAsJsonObject("data");
    JsonObject frac = fracReply.getAsJsonObject("data");
    assertEquals("HIGH_RISK", pct.get("deBoerRisk").getAsString());
    assertEquals(frac.get("deBoerRisk"), pct.get("deBoerRisk"));
    assertEquals("SEVERE_RISK", pct.get("saraStability").getAsString());
    assertEquals(frac.get("saraStability"), pct.get("saraStability"));
    assertEquals(65.0 / 35.0, pct.get("colloidalInstabilityIndex").getAsDouble(), 1.0e-12);
    assertEquals(frac.get("colloidalInstabilityIndex"), pct.get("colloidalInstabilityIndex"));
    assertEquals(3.0, pct.get("resinToAsphalteneRatio").getAsDouble(), 1.0e-12);
    assertEquals(frac.get("resinToAsphalteneRatio"), pct.get("resinToAsphalteneRatio"));
    JsonObject pctBasis = pct.getAsJsonObject("saraBasis");
    JsonObject fracBasis = frac.getAsJsonObject("saraBasis");
    assertEquals("wt%", pctBasis.get("inputUnit").getAsString());
    assertEquals("massFraction", fracBasis.get("inputUnit").getAsString());
    assertEquals(100.0, pctBasis.get("inputSum").getAsDouble(), 1.0e-12);
    assertEquals(1.0, fracBasis.get("inputSum").getAsDouble(), 1.0e-12);
    assertEquals(fracBasis.getAsJsonObject("massFractions"), pctBasis.getAsJsonObject("massFractions"));
    JsonObject property = JsonParser.parseString(SchemaCatalog.flowAssuranceInputSchema()).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonObject("SARA");
    assertTrue(
        property.get("description").getAsString().contains("mass fractions summing to 1.0 or wt% summing to 100"));
  }

  /** Input errors are named before any thermodynamic calculation and never report a stable result. */
  @Test
  void saraRejectsMalformedAssays() {
    for (String input : new String[] {"SARA:null", "SARA:[]", "SARA:{saturates:62,aromatics:26,resins:9}",
        "SARA:{saturates:62,aromatics:26,resins:9,asphaltenes:30}",
        "SARA:{saturates:-1,aromatics:80,resins:20,asphaltenes:1}",
        "SARA:{saturates:'bad',aromatics:26,resins:9,asphaltenes:3}",
        "SARA:{saturates:1e999,aromatics:26,resins:9,asphaltenes:3}"}) {
      JsonObject reply = screenAsphaltenes(input);
      assertEquals("error", reply.get("status").getAsString(), reply.toString());
      JsonObject error = reply.getAsJsonArray("errors").get(0).getAsJsonObject();
      assertEquals("INPUT_ERROR", error.get("code").getAsString(), reply.toString());
      String message = error.get("message").getAsString();
      assertTrue(message.contains("SARA") && message.contains("1.0") && message.contains("100"), message);
      assertTrue(!reply.has("data"), reply.toString());
    }
  }

  /** Public MCP envelope must distinguish input rejection from a completed screen. */
  @Test
  void saraInputErrorsFailPublicQualityGate() {
    NeqSimTools tools = new NeqSimTools();
    String prefix = "{\"analysis\":\"asphalteneStability\",\"reservoirPressure_bara\":260,"
        + "\"saturationPressure_bara\":144,\"density_kg_m3\":607,\"SARA\":"
        + "{\"saturates\":62,\"aromatics\":26,\"resins\":9,\"asphaltenes\":";
    JsonObject passed = JsonParser.parseString(tools.runFlowAssurance(prefix + "3}}")).getAsJsonObject();
    assertEquals("passed", passed.getAsJsonObject("qualityGate").get("verdict").getAsString(), passed.toString());
    JsonObject failed = JsonParser.parseString(tools.runFlowAssurance(prefix + "30}}")).getAsJsonObject();
    assertEquals("failed", failed.getAsJsonObject("qualityGate").get("verdict").getAsString(), failed.toString());
    assertEquals("INPUT_ERROR", failed.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  /** SARA-only screening remains available and the legacy one-percent total tolerance is retained. */
  @Test
  void saraPercentToleranceAndIndependentScreening() {
    JsonObject pct = screenAsphaltenes("SARA:{saturates:61.5,aromatics:26,resins:9,asphaltenes:3}");
    assertEquals("success", pct.get("status").getAsString(), pct.toString());
    assertTrue(!pct.getAsJsonObject("data").has("deBoerRisk"), pct.toString());
    assertTrue(pct.get("warnings").toString().contains("De Boer screening is not made"));
    assertEquals(99.5, pct.getAsJsonObject("data").getAsJsonObject("saraBasis").get("inputSum").getAsDouble(), 1.0e-12);
  }

  /** Measured values go before calculated values. */
  @Test
  void asphalteneScreeningPrefersGivenValues() {
    JsonObject mixed = screenAsphaltenes(LIGHT_OIL + ",temperature_C:100,pressure_bara:50,reservoirPressure_bara:400,"
        + "saturationPressure_bara:210," + STABLE_SARA).getAsJsonObject("data").getAsJsonObject("deBoerBasis");
    assertEquals(400.0, mixed.get("reservoirPressure_bara").getAsDouble(), 0.0);
    assertEquals(210.0, mixed.get("saturationPressure_bara").getAsDouble(), 0.0);
    assertEquals("given", mixed.get("saturationPressureSource").getAsString());
    assertEquals(545.8, mixed.get("density_kg_m3").getAsDouble(), 3.0);

    JsonObject alone = screenAsphaltenes("reservoirPressure_bara:300,saturationPressure_bara:200,density_kg_m3:800");
    assertEquals("STABLE", alone.getAsJsonObject("data").get("deBoerRisk").getAsString());
    assertTrue(!alone.getAsJsonObject("data").has("saraStability"));
    assertTrue(alone.get("warnings").toString().contains("SARA screening is not made"));
    assertEquals("warning", alone.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** Missing or impossible input must never become STABLE. */
  @Test
  void asphalteneScreeningRefusesMissingInput() {
    String[] refused = {"temperature_C:100", "temperature_C:100,pressure_bara:400", LIGHT_OIL + ",temperature_C:100",
        LIGHT_OIL + ",pressure_bara:400", LIGHT_OIL + ",temperature_C:100,pressure_bara:-5",
        LIGHT_OIL + ",temperature_C:-300,pressure_bara:400",
        "reservoirPressure_bara:300,saturationPressure_bara:200,density_kg_m3:0",
        "components:{methane:0.9,ethane:0.07,propane:0.03},temperature_C:100,pressure_bara:300"};
    for (String input : refused) {
      JsonObject reply = screenAsphaltenes(input);
      assertEquals("error", reply.get("status").getAsString(), input + " " + reply);
      assertTrue(reply.toString().contains("needs SARA"), reply.toString());
    }
    JsonObject saraOnly = screenAsphaltenes(STABLE_SARA);
    assertEquals("success", saraOnly.get("status").getAsString());
    assertTrue(!saraOnly.getAsJsonObject("data").has("deBoerRisk"));
    assertTrue(saraOnly.get("warnings").toString().contains("De Boer screening is not made"));
  }

  /** Free water does not hide the bubble point, and a saturated reservoir is pointed out. */
  @Test
  void asphalteneScreeningHandlesWaterAndSaturatedOil() {
    JsonObject wet = screenAsphaltenes(LIGHT_OIL.replace("}", ",water:0.2}") + ",temperature_C:100,pressure_bara:400");
    assertEquals("HIGH_RISK", wet.getAsJsonObject("data").get("deBoerRisk").getAsString(), wet.toString());
    JsonObject saturated = screenAsphaltenes(LIGHT_OIL + ",temperature_C:100,pressure_bara:150," + STABLE_SARA);
    assertTrue(saturated.get("warnings").toString().contains("below the saturation pressure"), saturated.toString());
  }

  /** Input, messages and warnings of the shut-in and restart of a pipe. */
  @Nested
  class ShutInRestart {
    /** Fields without a default. */
    private static final List<String> REQUIRED = List.of("components", "temperature_C", "pressure_bara", "flow_kg_s",
        "length_m", "internalDiameter_m", "sections", "ambientTemperature_C", "overallUValue_W_m2K", "shutIn_s",
        "restart_s", "restart_kg_s", "restartPressure_bara", "sample_s", "wax_C");

    /**
     * Creates a study of a short pipe that runs in about a second.
     *
     * @return changeable input
     */
    private JsonObject shortStudy() {
      JsonObject input = JsonParser.parseString(ExampleCatalog.flowAssuranceShutInRestart()).getAsJsonObject();
      input.addProperty("sections", 5);
      input.addProperty("length_m", 500.0);
      input.addProperty("shutIn_s", 1.0);
      input.addProperty("restart_s", 1.0);
      input.addProperty("sample_s", 1.0);
      return input;
    }

    private JsonObject run(JsonObject input) {
      return JsonParser.parseString(FlowAssuranceRunner.run(input.toString())).getAsJsonObject();
    }

    /**
     * Runs an input that must be refused.
     *
     * @param input input with a problem
     * @return the message
     */
    private String refusal(JsonObject input) {
      JsonObject reply = run(input);
      assertEquals("error", reply.get("status").getAsString(), reply.toString());
      JsonObject error = reply.getAsJsonArray("errors").get(0).getAsJsonObject();
      assertEquals("INPUT_ERROR", error.get("code").getAsString(), reply.toString());
      assertTrue(error.get("remediation").getAsString().contains("shut-in-restart"), reply.toString());
      return error.get("message").getAsString();
    }

    @Test
    void oneReplyNamesAllMissingFields() {
      JsonObject input = new JsonObject();
      input.addProperty("analysis", "shutInRestart");
      String message = refusal(input);
      for (String field : REQUIRED) {
        assertTrue(message.contains(field + " ("), field + " is not in: " + message);
      }
      assertFalse(message.contains("wallThickness_m"), message);
    }

    /** The preflight and the runner must ask for the same fields, and a null is no value. */
    @Test
    void eachRequiredFieldIsNamedWhenItIsMissing() {
      for (String field : REQUIRED) {
        JsonObject input = shortStudy();
        input.remove(field);
        JsonObject arguments = new JsonObject();
        arguments.add("flowAssuranceJson", input);
        JsonObject call = new JsonObject();
        call.addProperty("tool", "runFlowAssurance");
        call.add("arguments", arguments);
        String preflight = Validator.validate(call.toString());
        assertFalse(JsonParser.parseString(preflight).getAsJsonObject().get("valid").getAsBoolean(), field);
        assertTrue(preflight.contains(field), field + " is not in: " + preflight);

        input.add(field, com.google.gson.JsonNull.INSTANCE);
        assertTrue(refusal(input).startsWith("shutInRestart needs these missing fields: " + field + " ("), field);
      }
    }

    @Test
    void invalidValuesAreNamedTogether() {
      JsonObject input = shortStudy();
      input.addProperty("sections", 4.5);
      input.addProperty("wax_C", "warm");
      input.addProperty("flow_kg_s", 0.0);
      input.addProperty("ambientTemperature_C", -300.0);
      input.addProperty("depressurizeTo_bara", -1.0);
      input.addProperty("diameter_m", 0.3);
      input.remove("length_m");
      input.add("pipe", new JsonObject());
      String message = refusal(input);
      for (String part : List.of("missing fields: length_m (", "sections must be a whole number from 3 to 100, not 4.5",
          "wax_C must be a finite number, not \"warm\"", "flow_kg_s must be above 0.0, not 0.0",
          "ambientTemperature_C must be above -273.15", "depressurizeTo_bara must be above 0.0",
          "diameter_m and internalDiameter_m are the same quantity", "'pipe' are not read")) {
        assertTrue(message.contains(part), part + " is not in: " + message);
      }
    }

    @Test
    void badFeedIsRefused() {
      JsonObject dry = shortStudy();
      dry.remove("hydrate_C");
      assertTrue(refusal(dry).contains("add water or give hydrate_C"));
      JsonObject list = shortStudy();
      list.add("components", new JsonArray());
      assertTrue(refusal(list).contains("components must be a map"));
    }

    /** The names of runPipeline give the same numbers, and no warning about unused input. */
    @Test
    void pipelineNamesGiveTheSameResult() {
      JsonObject renamed = shortStudy();
      renamed.add("diameter_m", renamed.remove("internalDiameter_m"));
      renamed.add("heatTransferCoefficient_W_m2K", renamed.remove("overallUValue_W_m2K"));
      renamed.add("surfaceTemperature_C", renamed.remove("ambientTemperature_C"));
      JsonObject reply = JsonParser.parseString(new NeqSimTools().runFlowAssurance(renamed.toString()))
          .getAsJsonObject();
      assertEquals("success", reply.get("status").getAsString(), reply.toString());
      assertFalse(reply.toString().contains("is not used by"), reply.toString());
      assertEquals(run(shortStudy()).getAsJsonObject("data").get("history"),
          reply.getAsJsonObject("data").get("history"));
    }

    /** At 200 bara the pipe is filled from the outlet, which the reply did not say before. */
    @Test
    void restartPressureAboveThePipePressureGivesAWarning() {
      JsonObject normal = run(shortStudy());
      assertEquals("success", normal.get("status").getAsString(), normal.toString());
      assertFalse(normal.has("warnings"), normal.toString());

      JsonObject input = shortStudy();
      input.addProperty("restartPressure_bara", 200.0);
      JsonObject reply = run(input);
      assertEquals("success", reply.get("status").getAsString(), reply.toString());
      assertTrue(reply.get("warnings").toString().contains("Fluid flows back into the pipe"), reply.toString());
      assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
      JsonArray history = reply.getAsJsonObject("data").getAsJsonArray("history");
      double last = history.get(history.size() - 1).getAsJsonObject().getAsJsonArray("sections").get(4)
          .getAsJsonObject().get("pressure_bara").getAsDouble();
      assertTrue(last > 150.0, "pressure at the outlet " + last);
    }

    @Test
    void waterPhaseBoundariesNamesBothMissingFields() {
      JsonObject input = new JsonObject();
      input.addProperty("analysis", "waterPhaseBoundaries");
      String reply = run(input).toString();
      assertTrue(reply.contains("pressure_bara and components"), reply);
    }

    /**
     * An analysis that the descriptions leave out cannot be found by a user of the tool.
     *
     * @throws NoSuchMethodException if the tool method is renamed
     */
    @Test
    void everyAnalysisIsInTheDescriptionsAndTheSchema() throws NoSuchMethodException {
      java.lang.reflect.Method method = NeqSimTools.class.getMethod("runFlowAssurance", String.class);
      String tool = method.getAnnotation(io.quarkiverse.mcp.server.Tool.class).description();
      String argument = method.getParameters()[0].getAnnotation(io.quarkiverse.mcp.server.ToolArg.class).description();
      String schema = SchemaCatalog.flowAssuranceInputSchema();
      for (String analysis : FlowAssuranceRunner.getSupportedAnalyses()) {
        assertTrue(tool.contains(analysis), analysis + " is not in the tool description");
        assertTrue(argument.contains(analysis), analysis + " is not in the argument description");
        assertTrue(schema.contains('"' + analysis + '"'), analysis + " is not in the schema");
      }
      for (String field : REQUIRED) {
        assertTrue(argument.contains(field), field + " is not in the argument description");
      }
    }
  }
}
