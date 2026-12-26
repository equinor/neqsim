package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.FlashRequest;
import neqsim.mcp.model.FlashResult;
import neqsim.mcp.model.ValueWithUnit;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks that the MCP flash tools find the water phase next to gas and oil (EvenSol/NeqSim-Colab#720).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class WaterPhaseDetectionTest {
  /** Gas, oil and water at 20 °C and 50 bara. */
  private static final String WET_OIL = "\"components\":{\"methane\":0.70,\"ethane\":0.10,\"propane\":0.08,"
      + "\"n-heptane\":0.07,\"water\":0.05}";

  /** Temperature and pressure of the reference case. */
  private static final String STATE = "\"temperature\":{\"value\":20.0,\"unit\":\"C\"},"
      + "\"pressure\":{\"value\":50.0,\"unit\":\"bara\"}";

  /**
   * Runs a flash and requires a successful reply.
   *
   * @param fields JSON fields of the request
   * @return the parsed reply
   */
  private static JsonObject flash(String fields) {
    JsonObject reply = JsonParser.parseString(FlashRunner.run("{" + fields + "}")).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    return reply;
  }

  /**
   * Reads the mole fraction of water in one phase of a flash reply.
   *
   * @param reply flash reply
   * @param phase phase name
   * @return mole fraction of water
   */
  private static double waterIn(JsonObject reply, String phase) {
    return reply.getAsJsonObject("fluid").getAsJsonObject("composition").getAsJsonObject(phase).getAsJsonObject("water")
        .get("value").getAsDouble();
  }

  /**
   * Reads the verdict of the quality gate.
   *
   * @param reply tool reply
   * @return the verdict
   */
  private static String verdict(JsonObject reply) {
    return reply.getAsJsonObject("qualityGate").get("verdict").getAsString();
  }

  /**
   * Finds three phases and nearly pure water with each model that can describe the water phase.
   *
   * @param model equation of state
   */
  @ParameterizedTest
  @ValueSource(strings = {"SRK", "PR", "CPA", "UMRPRU"})
  void findsWaterPhaseNextToGasAndOil(String model) {
    JsonObject reply = flash("\"model\":\"" + model + "\",\"flashType\":\"TP\"," + STATE + "," + WET_OIL);
    JsonObject summary = reply.getAsJsonObject("flash");
    assertEquals(3, summary.get("numberOfPhases").getAsInt());
    assertTrue(summary.get("multiPhaseCheck").getAsBoolean());
    assertTrue(waterIn(reply, "aqueous") > 0.99);
    assertTrue(waterIn(reply, "oil") < 0.01);
    assertTrue(waterIn(reply, "gas") < 0.001);
  }

  /** The CPA water content of the gas is the stable value, and CPA gets no warning. */
  @Test
  void cpaGivesTheStableWaterContent() {
    JsonObject reply = flash("\"model\":\"CPA\"," + STATE + "," + WET_OIL);
    assertEquals(570.0e-6, waterIn(reply, "gas"), 10.0e-6);
    assertEquals("passed", verdict(reply));
  }

  /**
   * PH, PS and TV flashes return to the state that gave the specification, with all three phases.
   *
   * @param type flash type
   * @param field name of the specification field
   * @param unit unit of the specification
   */
  @ParameterizedTest
  @CsvSource({"PH,enthalpy,J/mol", "PS,entropy,J/molK", "TV,volume,m3/mol"})
  void otherStateFlashesFindTheSameThreePhases(String type, String field, String unit) {
    double temperature = "TV".equals(type) ? 293.15 : 303.15;
    SystemInterface reference = new SystemSrkCPAstatoil(temperature, 50.0);
    reference.addComponent("methane", 0.70);
    reference.addComponent("ethane", 0.10);
    reference.addComponent("propane", 0.08);
    reference.addComponent("n-heptane", 0.07);
    reference.addComponent("water", 0.05);
    reference.setMixingRule(10);
    reference.setMultiPhaseCheck(true);
    new ThermodynamicOperations(reference).TPflash();
    reference.init(3);
    double specification = "PH".equals(type) ? reference.getEnthalpy("J/mol")
        : "PS".equals(type) ? reference.getEntropy("J/molK")
            : reference.getVolume("m3") / reference.getTotalNumberOfMoles();

    JsonObject reply = flash("\"model\":\"CPA\",\"flashType\":\"" + type + "\"," + STATE + "," + WET_OIL + ",\"" + field
        + "\":{\"value\":" + specification + ",\"unit\":\"" + unit + "\"}");
    assertEquals(3, reply.getAsJsonObject("flash").get("numberOfPhases").getAsInt());
    JsonObject overall = reply.getAsJsonObject("fluid").getAsJsonObject("conditions").getAsJsonObject("overall");
    assertEquals(temperature - 273.15, overall.getAsJsonObject("temperature").get("value").getAsDouble(), 0.05);
    assertEquals(50.0, overall.getAsJsonObject("pressure").get("value").getAsDouble(), 0.05);
  }

  /** The typed entry point gives the same phases as the JSON one. */
  @Test
  void typedFlashFindsWaterPhase() {
    FlashRequest request = new FlashRequest().setModel("CPA").setTemperature(new ValueWithUnit(20.0, "C"))
        .setPressure(new ValueWithUnit(50.0, "bara")).addComponent("methane", 0.70).addComponent("ethane", 0.10)
        .addComponent("propane", 0.08).addComponent("n-heptane", 0.07).addComponent("water", 0.05);
    ApiEnvelope<FlashResult> envelope = FlashRunner.runTyped(request);
    assertTrue(envelope.isSuccess());
    assertEquals(3, envelope.getData().getNumberOfPhases());
    assertTrue(envelope.getData().isMultiPhaseCheck());
  }

  /** A gas without water keeps its single phase, and a pure component does not need the check. */
  @Test
  void dryGasAndPureComponentStayTheSame() {
    JsonObject dry = flash("\"model\":\"SRK\"," + STATE + ",\"components\":{\"methane\":0.90,\"ethane\":0.10}");
    assertEquals(1, dry.getAsJsonObject("flash").get("numberOfPhases").getAsInt());
    assertEquals("passed", verdict(dry));
    JsonObject pure = flash("\"model\":\"SRK\"," + STATE + ",\"components\":{\"methane\":1.0}");
    assertFalse(pure.getAsJsonObject("flash").get("multiPhaseCheck").getAsBoolean());
  }

  /** Saturation points do not use the check, so the reply does not claim it. */
  @Test
  void saturationPointDoesNotReportTheCheck() {
    JsonObject reply = flash("\"model\":\"SRK\",\"flashType\":\"dewPointT\"," + STATE
        + ",\"components\":{\"methane\":0.80,\"ethane\":0.10,\"propane\":0.06,\"n-butane\":0.04}");
    assertFalse(reply.getAsJsonObject("flash").get("multiPhaseCheck").getAsBoolean());
  }

  /** Two liquids of the same type both appear in the reply, and their amounts add up to the feed. */
  @Test
  void twoOilPhasesAreBothReported() {
    JsonObject reply = flash("\"model\":\"SRK\",\"temperature\":{\"value\":232.0,\"unit\":\"K\"},"
        + "\"pressure\":{\"value\":12.7,\"unit\":\"bara\"},\"components\":{\"CO2\":0.853,\"methane\":0.0765,"
        + "\"H2S\":0.0202,\"nitrogen\":0.0037,\"nC10\":0.107}");
    assertEquals(3, reply.getAsJsonObject("flash").get("numberOfPhases").getAsInt());
    JsonObject conditions = reply.getAsJsonObject("fluid").getAsJsonObject("conditions");
    double phaseSum = 0.0;
    int phases = 0;
    for (String key : conditions.keySet()) {
      if (conditions.get(key).isJsonObject() && !"overall".equals(key)) {
        phaseSum += conditions.getAsJsonObject(key).getAsJsonObject("molar flow").get("value").getAsDouble();
        phases++;
      }
    }
    assertEquals(3, phases, conditions.keySet().toString());
    double feed = conditions.getAsJsonObject("overall").getAsJsonObject("molar flow").get("value").getAsDouble();
    assertEquals(feed, phaseSum, 1.0e-6 * feed);
  }

  /**
   * Models that can not split water from oil give a warning, not a passed answer.
   *
   * @param model equation of state
   */
  @ParameterizedTest
  @ValueSource(strings = {"PCSAFT", "GERG2008"})
  void modelsThatMissTheWaterPhaseWarn(String model) {
    JsonObject reply = flash("\"model\":\"" + model + "\"," + STATE + "," + WET_OIL);
    assertEquals("warning", verdict(reply));
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("water phase is missing"));
  }

  /**
   * The warning about a missing water phase recommends other models, and never the one that was used.
   *
   * @param model equation of state that was used
   * @param advice models that the warning must name
   */
  @ParameterizedTest
  @CsvSource({"CPA,'SRK, PR or UMRPRU'", "SRK,'CPA, PR or UMRPRU'", "PR,'CPA, SRK or UMRPRU'",
      "UMRPRU,'CPA, SRK or PR'", "PCSAFT,'CPA, SRK, PR or UMRPRU'"})
  void missingWaterWarningDoesNotRecommendTheUsedModel(String model, String advice) {
    SystemInterface fluid = FlashRunner.createFluid(model, 293.15, 50.0);
    fluid.addComponent("n-heptane", 0.5);
    fluid.addComponent("water", 0.5);
    fluid.setMixingRule("CPA".equals(model) ? 10 : 2);
    // One liquid with the feed composition, as after a flash that missed the water phase.
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.getPhase(0).setType(PhaseType.LIQUID);
    String warning = FlashRunner.unsplitWaterWarning(fluid);
    assertTrue(warning != null && warning.contains("Use " + advice + " for this fluid"), warning);
  }

  /** CPA splits water from an aromatic oil that had the CPA parameters of water (EvenSol/NeqSim-Colab#802). */
  @Test
  void cpaSplitsAromaticOilFromWater() {
    JsonObject reply = flash("\"model\":\"CPA\"," + STATE
        + ",\"components\":{\"methane\":0.40,\"1,2,4-trimethylbenzene\":0.20,\"water\":0.40}");
    assertEquals(3, reply.getAsJsonObject("flash").get("numberOfPhases").getAsInt());
    assertEquals("passed", verdict(reply));
  }

  /** PC-SAFT keeps 10 % water in the gas at 20 °C, which has no liquid to check, so the model itself is reported. */
  @Test
  void pcSaftWarnsForWaterInGas() {
    JsonObject reply = flash("\"model\":\"PCSAFT\"," + STATE + ",\"components\":{\"methane\":0.90,\"water\":0.10}");
    assertEquals("warning", verdict(reply));
    assertTrue(reply.getAsJsonArray("warnings").toString().contains("no association term"));
  }

  /** Water and glycol in one liquid is normal and gives no warning about a missing water phase. */
  @Test
  void glycolSolutionGivesNoSplitWarning() {
    JsonObject reply = flash("\"model\":\"CPA\"," + STATE
        + ",\"components\":{\"methane\":0.80,\"n-heptane\":0.10,\"MEG\":0.05,\"water\":0.05}");
    assertEquals(3, reply.getAsJsonObject("flash").get("numberOfPhases").getAsInt());
    assertEquals("passed", verdict(reply));
  }

  /** A batch case and a property table row at the same state agree with the single flash. */
  @Test
  void batchAndPropertyTableAgreeWithFlash() {
    JsonObject single = flash("\"model\":\"CPA\"," + STATE + "," + WET_OIL);
    String batchJson = "{\"cases\":[{\"model\":\"CPA\"," + STATE + "," + WET_OIL + "}]}";
    assertTrue(BatchRunner.run(batchJson).contains("aqueous"));

    JsonObject table = JsonParser.parseString(PropertyTableRunner.run(
        "{\"model\":\"CPA\"," + WET_OIL + ",\"sweep\":\"temperature\",\"sweepFrom\":{\"value\":10.0,\"unit\":\"C\"},"
            + "\"sweepTo\":{\"value\":30.0,\"unit\":\"C\"},\"points\":3,"
            + "\"fixedPressure\":{\"value\":50.0,\"unit\":\"bara\"}}"))
        .getAsJsonObject();
    assertEquals("passed", verdict(table));
    JsonArray rows = table.getAsJsonArray("table");
    assertEquals(3, rows.size());
    for (JsonElement row : rows) {
      assertEquals(3, row.getAsJsonObject().get("numberOfPhases").getAsInt());
      assertEquals(3, row.getAsJsonObject().getAsJsonArray("phases").size());
    }
    double density = single.getAsJsonObject("fluid").getAsJsonObject("properties").get("density_kgm3").getAsDouble();
    assertEquals(density, rows.get(1).getAsJsonObject().get("density_kg_m3").getAsDouble(), 1.0e-6 * density);
  }

  /** A property table with a model that misses the water phase does not pass. */
  @Test
  void propertyTableWarnsWhenWaterIsNotSplit() {
    JsonObject table = JsonParser.parseString(PropertyTableRunner.run("{\"model\":\"GERG2008\"," + WET_OIL
        + ",\"sweep\":\"pressure\",\"sweepFrom\":{\"value\":45.0,\"unit\":\"bara\"},"
        + "\"sweepTo\":{\"value\":50.0,\"unit\":\"bara\"},\"points\":2,"
        + "\"fixedTemperature\":{\"value\":20.0,\"unit\":\"C\"}}")).getAsJsonObject();
    assertEquals("warning", verdict(table));
    assertTrue(table.getAsJsonArray("warnings").toString().contains("water phase is missing"));
  }

  /**
   * A streamed sweep finds the water phase and uses the same mixing rule as runFlash.
   *
   * @throws InterruptedException if the wait for the background sweep is interrupted
   */
  @Test
  void streamedSweepAgreesWithFlash() throws InterruptedException {
    JsonObject single = flash("\"model\":\"CPA\"," + STATE + "," + WET_OIL);
    JsonObject started = JsonParser.parseString(StreamingRunner.run("{\"action\":\"startSweep\",\"model\":\"CPA\","
        + WET_OIL + ",\"sweepVariable\":\"pressure\",\"from\":45.0,\"to\":50.0,\"points\":2,\"unit\":\"bara\","
        + "\"fixedTemperature\":20.0}")).getAsJsonObject();
    assertEquals("success", started.get("status").getAsString(), started.toString());
    String poll = "{\"action\":\"poll\",\"operationId\":\"" + started.get("operationId").getAsString() + "\"}";
    JsonObject last = null;
    for (int attempt = 0; attempt < 600 && last == null; attempt++) {
      JsonObject reply = JsonParser.parseString(StreamingRunner.run(poll)).getAsJsonObject();
      for (JsonElement point : reply.getAsJsonArray("newResults")) {
        if (point.getAsJsonObject().get("index").getAsInt() == 1) {
          last = point.getAsJsonObject();
        }
      }
      if (last == null) {
        Thread.sleep(50L);
      }
    }
    assertNotNull(last, "sweep did not finish");
    assertEquals(3, last.get("numberOfPhases").getAsInt());
    double density = single.getAsJsonObject("fluid").getAsJsonObject("properties").get("density_kgm3").getAsDouble();
    assertEquals(density, last.get("density_kg_m3").getAsDouble(), 1.0e-6 * density);
  }

  /** A two-phase separator in runProcess sends gas with the stable water content to the gas outlet. */
  @Test
  void processWithTwoPhaseSeparatorFindsWaterPhase() {
    JsonObject reply = JsonParser.parseString(ProcessRunner.run("{\"fluid\":{\"model\":\"CPA\",\"temperature\":293.15,"
        + "\"pressure\":50.0," + WET_OIL + "},\"process\":[{\"type\":\"Stream\",\"name\":\"feed\","
        + "\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"feed\"}]}")).getAsJsonObject();
    assertEquals("success", reply.get("status").getAsString());
    assertTrue(reply.getAsJsonObject("report").getAsJsonObject("feed").toString().contains("aqueous"));
  }
}
