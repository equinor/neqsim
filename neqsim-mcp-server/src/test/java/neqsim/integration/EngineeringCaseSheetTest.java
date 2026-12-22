package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Scanner;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;

/**
 * Independent inline and overlaid cases on the public engineering intake fixtures.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class EngineeringCaseSheetTest {
  /**
   * Loads a bundled synthetic example.
   *
   * @param name JSON resource stem
   * @return parsed example
   * @throws Exception for a missing or unreadable fixture
   */
  private JsonObject fixture(String name) throws Exception {
    try (InputStream input = getClass().getResourceAsStream("/engineering-intake/" + name + ".json");
        Scanner scanner = new Scanner(input, "UTF-8")) {
      return JsonParser.parseString(scanner.useDelimiter("\\A").next()).getAsJsonObject();
    }
  }

  /**
   * Builds one test sheet from an input row of the public example.
   *
   * @param target process name
   * @param field case parameter
   * @param json JSON value including units for quantities
   * @return independent case definition
   * @throws Exception for a missing fixture
   */
  private JsonObject single(String target, String field, String json) throws Exception {
    JsonObject sheet = fixture("turndown.sheet");
    JsonObject input = sheet.getAsJsonArray("inputs").get(0).getAsJsonObject();
    input.addProperty("target", target);
    input.addProperty("field", field);
    input.add("value", JsonParser.parseString(json));
    JsonArray inputs = new JsonArray();
    inputs.add(input);
    sheet.add("inputs", inputs);
    return sheet;
  }

  /**
   * Executes through the existing builder.
   *
   * @param model resolved canonical input
   * @return calculated flowsheet
   */
  private static ProcessSystem run(JsonObject model) {
    SimulationResult result = JsonProcessBuilder.buildAndRun(model.toString());
    assertTrue(result.isSuccess(), result::toString);
    return result.getProcessSystem();
  }

  /**
   * Compares an independently specified 9,000 kg/h feed to the case sheet and checks both external products.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void turndownMatchesInlineAndRunner() throws Exception {
    JsonObject base = fixture("recycle");
    JsonObject inline = base.deepCopy();
    inline.getAsJsonArray("process").get(0).getAsJsonObject().getAsJsonObject("properties").add("flowRate",
        JsonParser.parseString("[9000,\"kg/hr\"]"));
    ProcessSystem reference = run(inline);
    JsonObject model = new EngineeringCaseSheet(fixture("turndown.sheet")).resolve(base);
    ProcessSystem process = run(model);
    Stream feed = (Stream) process.getUnit("feed");
    assertEquals(9000.0, feed.getFlowRate("kg/hr"), 1e-7);
    assertEquals(40.0, feed.getPressure("bara"), 1e-9);
    assertEquals(298.15, feed.getTemperature("K"), 1e-9);
    Recycle recycle = (Recycle) process.getUnit("returnGas");
    assertTrue(recycle.solved());
    assertEquals(100, recycle.getMaxIterations());
    assertEquals(1e-9, recycle.getFlowTolerance(), 1e-15);
    double gas = ((Separator) process.getUnit("HP")).getGasOutStream().getFlowRate("kg/hr");
    double oil = ((Separator) process.getUnit("LP")).getLiquidOutStream().getFlowRate("kg/hr");
    assertEquals(((Separator) reference.getUnit("HP")).getGasOutStream().getFlowRate("kg/hr"), gas, 1e-6 * gas);
    assertEquals(((Separator) reference.getUnit("LP")).getLiquidOutStream().getFlowRate("kg/hr"), oil, 1e-6 * oil);
    assertEquals(9000.0, gas + oil, 9000.0e-6);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(model.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString());
    JsonObject flow = response.getAsJsonObject("report").getAsJsonObject("HP").getAsJsonObject("gas")
        .getAsJsonObject("conditions").getAsJsonObject("overall").getAsJsonObject("mass flow");
    assertEquals("kg/hr", flow.get("unit").getAsString());
    assertEquals(gas, flow.get("value").getAsDouble(), gas * 1e-6);
  }

  /**
   * Confirms independent cases and preservation of evidence even after callers modify their JSON.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void retainsEvidenceAndIsolatesDifferentOperatingPoints() throws Exception {
    JsonObject base = fixture("three-phase");
    JsonObject definition = single("feed", "temperature", "[32,\"F\"]");
    definition.addProperty("caseId", "cold");
    EngineeringCaseSheet cold = new EngineeringCaseSheet(definition);
    EngineeringCaseSheet warm = new EngineeringCaseSheet(single("feed", "temperature", "[35,\"C\"]"));
    assertEquals("cold", cold.getCaseId());
    JsonObject saved = definition.deepCopy();
    definition.remove("inputs");
    cold.toJsonObject().remove("caseId");
    JsonObject first = cold.resolve(base);
    first.remove("process");
    assertEquals(308.15, ((Stream) run(warm.resolve(base)).getUnit("feed")).getTemperature("K"), 1e-8);
    assertEquals(273.15, ((Stream) run(cold.resolve(base)).getUnit("feed")).getTemperature("K"), 1e-8);
    assertEquals(saved, cold.toJsonObject());
    assertEquals(fixture("three-phase"), base);
  }

  /**
   * Uses the public synthetic deck from JsonProcessBuilderTest to exercise checksum-preserving fluid selection.
   *
   * @throws Exception for unreadable resources or an unavailable SHA-256 digest
   */
  @Test
  void selectsEmbeddedE300WithoutRewritingIt() throws Exception {
    String deck = "METRIC\n\nNCOMPS\n3 /\n\nEOS\nPR /\nPRLKCORR\n\n" + "CNAMES\nC1\nOilPseudo*\nC7plus /\n\n"
        + "TCRIT\n190.560\n640.000\n700.000 /\n\n" + "PCRIT\n45.9900\n20.0000\n18.0000 /\n\n"
        + "ACF\n0.011000\n0.720000\n0.850000 /\n\n" + "MW\n16.043\n180.000\n230.000 /\n\n"
        + "PARACHOR\n77.000\n240.000\n290.000 /\n\n" + "SSHIFT\n0.000000\n0.045000\n0.055000 /\n\n"
        + "ZI\n0.8000000000\n0.1500000000\n0.0500000000 /\n\n" + "BIC\n0.0200\n0.0250 0.0150 /\n";
    StringBuilder hash = new StringBuilder();
    for (byte item : MessageDigest.getInstance("SHA-256").digest(deck.getBytes(StandardCharsets.UTF_8))) {
      hash.append(String.format("%02x", item & 255));
    }
    JsonObject source = new JsonObject();
    source.addProperty("text", deck);
    source.addProperty("sha256", hash.toString());
    JsonObject fluid = new JsonObject();
    fluid.add("e300", source);
    fluid.addProperty("pressure", 50.0);
    fluid.addProperty("temperature", 310.15);
    JsonObject fluids = new JsonObject();
    fluids.add("reservoir", fluid);
    JsonObject base = fixture("three-phase");
    base.getAsJsonArray("process").remove(1);
    base.add("fluids", fluids);
    JsonObject model = new EngineeringCaseSheet(single("feed", "fluidRef", "\"reservoir\"")).resolve(base);
    assertEquals(fluids, model.get("fluids"));
    Stream feed = (Stream) run(model).getUnit("feed");
    assertEquals(50.0, feed.getPressure("bara"), 1e-8);
    assertEquals(0.045, feed.getFluid().getPhase(0).getComponent(1).getVolumeCorrectionConst(), 1e-12);
  }

  /**
   * Checks actual downstream pressure, including the distinction between gauge and differential pressure.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void valveDropUsesOnlyPressureScale() throws Exception {
    JsonObject base = fixture("recycle");
    base.getAsJsonArray("process").get(3).getAsJsonObject().getAsJsonObject("properties").remove("outletPressure");
    EngineeringCaseSheet drop = new EngineeringCaseSheet(single("letdown", "deltaPressure", "[3000,\"kPa\"]"));
    assertEquals(10.0, ((Separator) run(drop.resolve(base)).getUnit("LP")).getGasOutStream().getPressure("bara"), 1e-5);
  }

  /**
   * Changes the role on the same upstream vessel and verifies the physical outlet consumed by the heater.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void switchesPhaseWithoutChangingTheSeparatorOrSourceModel() throws Exception {
    JsonObject base = fixture("three-phase");
    base.getAsJsonArray("process").add(JsonParser.parseString("{\"name\":\"trim\",\"type\":\"Heater\","
        + "\"inlet\":\"V101.gasOut\",\"properties\":{\"outTemperature\":310.15}}"));
    for (String phase : new String[] {"gas", "oil", "water"}) {
      JsonObject sheet = single("trim", "inletPhase", "\"" + phase + "\"");
      ProcessSystem process = run(new EngineeringCaseSheet(sheet).resolve(base));
      ThreePhaseSeparator vessel = (ThreePhaseSeparator) process.getUnit("V101");
      double expected = "gas".equals(phase) ? vessel.getGasOutStream().getFlowRate("kg/hr")
          : "oil".equals(phase) ? vessel.getOilOutStream().getFlowRate("kg/hr")
              : vessel.getWaterOutStream().getFlowRate("kg/hr");
      assertTrue(expected > 0);
      assertEquals(expected, process.getUnit("trim").getInletStreams().get(0).getFlowRate("kg/hr"), 1e-7);
    }
    assertEquals("V101.gasOut", base.getAsJsonArray("process").get(2).getAsJsonObject().get("inlet").getAsString());
  }

  /**
   * Checks a non-default limit and a changed setpoint so silently ignored values cannot pass on defaults.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void appliesDifferentSolverLimitsAndValveSetpoints() throws Exception {
    JsonObject sheet = fixture("turndown.sheet");
    for (JsonElement row : sheet.getAsJsonArray("inputs")) {
      JsonObject input = row.getAsJsonObject();
      if ("maxIterations".equals(input.get("field").getAsString())) {
        input.add("value", JsonParser.parseString("[87,\"1\"]"));
      } else if ("outletPressure".equals(input.get("field").getAsString())) {
        input.add("value", JsonParser.parseString("[1.2,\"MPa\"]"));
      }
    }
    ProcessSystem process = run(new EngineeringCaseSheet(sheet).resolve(fixture("recycle")));
    assertEquals(87, ((Recycle) process.getUnit("returnGas")).getMaxIterations());
    assertEquals(12.0, ((Separator) process.getUnit("LP")).getGasOutStream().getPressure("bara"), 1e-5);
  }

  /**
   * Assigns a spare stream to an explicitly connected return without turning an external feed into the tear.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void bindsAnUnassignedRecycleWithoutStealingFeed() throws Exception {
    JsonObject base = fixture("recycle");
    JsonArray process = base.getAsJsonArray("process");
    process.get(7).getAsJsonObject().remove("outlet");
    process.get(1).getAsJsonObject().add("inlets", JsonParser.parseString("[\"feed\",\"returnGas.outlet\"]"));
    EngineeringCaseSheet invalid = new EngineeringCaseSheet(single("returnGas", "tear", "\"feed\""));
    assertThrows(IllegalArgumentException.class, () -> invalid.resolve(base));
    EngineeringCaseSheet valid = new EngineeringCaseSheet(single("returnGas", "tear", "\"tear\""));
    ProcessSystem model = run(valid.resolve(base));
    Recycle recycle = (Recycle) model.getUnit("returnGas");
    assertTrue(recycle.solved());
    assertSame(model.getUnit("tear"), recycle.getOutletStream());
    assertSame(recycle.getOutletStream(), model.getUnit("mix").getInletStreams().get(1));
  }

  /**
   * Verifies that errors cannot leave partial edits on the source model.
   *
   * @throws Exception for unreadable resources
   */
  @Test
  void rejectsAmbiguousAndIncompatibleInputs() throws Exception {
    JsonObject base = fixture("recycle");
    for (String[] error : new String[][] {{"feed", "temperature", "[20,\"bara\"]"},
        {"feed", "flowRate", "[1,\"Sm3/hr\"]"}, {"feed", "pressure", "20"}, {"feed", "fluidRef", "\"missing\""},
        {"letdown", "deltaPressure", "[5,\"bara\"]"}, {"letdown", "inletPhase", "\"water\""},
        {"returnGas", "tear", "\"feed\""}, {"returnGas", "maxIterations", "[1.5,\"1\"]"},
        {"missing", "flowRate", "[1,\"kg/hr\"]"}}) {
      EngineeringCaseSheet sheet = new EngineeringCaseSheet(single(error[0], error[1], error[2]));
      IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> sheet.resolve(base));
      assertTrue(ex.getMessage().contains(error[0] + "." + error[1]), ex.getMessage());
    }
    JsonObject duplicate = fixture("turndown.sheet");
    JsonArray inputs = duplicate.getAsJsonArray("inputs");
    inputs.add(inputs.get(0).deepCopy());
    assertThrows(IllegalArgumentException.class, () -> new EngineeringCaseSheet(duplicate));
    JsonObject missing = fixture("turndown.sheet");
    missing.getAsJsonArray("inputs").get(0).getAsJsonObject().remove("revision");
    assertThrows(IllegalArgumentException.class, () -> new EngineeringCaseSheet(missing));
    assertEquals(fixture("recycle"), base);
  }
}
