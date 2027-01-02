package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link ProcessRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ProcessRunnerTest {

  /** The fuel feed is matched to the consumed fuel port for this particular driver and compressor load. */
  private static final String DRIVER_TRAIN = """
      {"fluid":{"model":"SRK","temperature":303.15,"pressure":30.0,"mixingRule":"classic",
      "components":{"methane":0.95,"ethane":0.05}},"process":[
      {"type":"Stream","name":"feed","properties":{"flowRate":[20000,"kg/hr"]}},
      {"type":"Stream","name":"fuel","properties":{"flowRate":[285.97,"kg/hr"]}},
      {"type":"Compressor","name":"K1","inlet":"feed","properties":{"outletPressure":60.0,"isentropicEfficiency":0.75}},
      {"type":"GasTurbineUnit","name":"GT1","inlet":"fuel","catalogModel":"TAURUS_60","compressors":["K1"]}]}
      """;

  @Test
  void gasTurbineDrivesCompressorAndSurvivesReplay() {
    JsonObject response = JsonParser.parseString(ProcessRunner.validateAndRun(DRIVER_TRAIN)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    assertEquals("passed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject report = response.getAsJsonObject("report");
    JsonObject gt = report.getAsJsonObject("GT1");
    double demand = report.getAsJsonObject("K1").get("power").getAsDouble() * 1000;
    assertTrue(demand > 790000 && demand < 810000);
    assertEquals(demand, gt.get("demandedPowerW").getAsDouble(), 1e-5);
    assertEquals(5700000, gt.get("availablePowerW").getAsDouble(), 1e-5);
    assertEquals(demand / 5700000, gt.get("loadFraction").getAsDouble(), 1e-9);
    assertFalse(gt.get("overloaded").getAsBoolean());
    String replay = ProcessRunner.validateAndRun(response.get("processDefinition").toString());
    JsonObject rerun = JsonParser.parseString(replay).getAsJsonObject().getAsJsonObject("report");
    assertEquals(demand, rerun.getAsJsonObject("GT1").get("demandedPowerW").getAsDouble(), 1.0);
  }

  @Test
  void turbineConfigurationIsSpecificToTheDriverAndRequiresFuel() {
    JsonObject train = JsonParser.parseString(DRIVER_TRAIN).getAsJsonObject();
    JsonObject gt = train.getAsJsonArray("process").get(3).getAsJsonObject();
    gt.add("shaft", JsonParser.parseString("""
        {"ratedRpm":3000,"minRpm":1800,"maxRpm":3300,"inertiaKgM2":30,"droop":0.04,"strokeRatePerS":0.5}
        """));
    assertTrue(
        JsonParser.parseString(Validator.validate(train.toString())).getAsJsonObject().get("valid").getAsBoolean());
    gt.remove("shaft");
    gt.remove("inlet");
    assertTrue(ProcessRunner.validateAndRun(train.toString()).contains("MISSING_TURBINE_FUEL"));
    gt.addProperty("inlet", "fuel");
    gt.addProperty("type", "Compressor");
    assertTrue(Validator.validate(train.toString()).contains("MISPLACED_UNIT_PARAMETERS"));
    gt.addProperty("type", "GasTurbineUnit");
    JsonObject nested = new JsonObject();
    nested.add("catalogModel", gt.remove("catalogModel"));
    nested.add("compressors", gt.remove("compressors"));
    gt.add("properties", nested);
    assertTrue(Validator.validate(train.toString()).contains("MISPLACED_TURBINE_CONFIGURATION"));
  }

  /**
   * Exercises the same validation and execution paths as the MCP tools, including a JSON export round trip.
   */
  @Test
  void recycleOutletIsAStreamReference() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"},{\"type\":\"Stream\",\"name\":\"tear\"},"
        + "{\"type\":\"Recycle\",\"name\":\"return\",\"inlet\":\"feed\",\"outlet\":\"tear\"}]}";
    assertTrue(JsonParser.parseString(Validator.validate(json)).getAsJsonObject().get("valid").getAsBoolean());
  }

  /** Checks the native SRK-to-CPA route and a missing destination component. */
  @Test
  void conservativeModelTransition() {
    String src = "{\"model\":\"SRK\",\"components\":{\"methane\":0.999,\"water\":0.001},"
        + "\"pressure\":50,\"temperature\":308.15,\"mixingRule\":\"classic\"}";
    String target = "{\"model\":\"CPA\",\"mixingRule\":\"CLASSIC_TX_CPA\","
        + "\"components\":{\"TEG\":0,\"water\":0,\"methane\":1}}";
    String json = "{\"fluid\":" + src + ",\"fluids\":{\"glycol\":" + target + "},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"Wet\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
        + "{\"type\":\"StreamTransition\",\"name\":\"Switch\",\"fluidRef\":\"glycol\",\"inlet\":\"Wet\"},"
        + "{\"type\":\"Stream\",\"name\":\"Product\",\"inlet\":\"Switch.out\"}]}";
    JsonObject validation = JsonParser.parseString(Validator.validate(json)).getAsJsonObject();
    assertTrue(validation.get("valid").getAsBoolean(), validation.toString());
    assertFalse(validation.toString().contains("UNKNOWN_EQUIPMENT_TYPE"));
    JsonObject response = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonObject handoff = response.getAsJsonObject("report").getAsJsonObject("Switch");
    assertTrue(handoff.get("outletModel").getAsString().contains("CPA"));
    assertEquals(0.0, handoff.get("massFlowDifferenceKgPerHour").getAsDouble(), 1e-7);
    neqsim.process.processmodel.SimulationResult built = neqsim.process.processmodel.ProcessSystem.fromJsonAndRun(json);
    String replay = new neqsim.process.processmodel.JsonProcessExporter().toJson(built.getProcessSystem(), false);
    JsonObject replayResult = JsonParser.parseString(ProcessRunner.run(replay)).getAsJsonObject();
    assertEquals("success", replayResult.get("status").getAsString(), replayResult.toString());
    assertTrue(replayResult.getAsJsonObject("report").getAsJsonObject("Switch").get("outletModel").getAsString()
        .contains("CPA"));
    String missing = json.replace("\"water\":0,\"methane\":1", "\"methane\":1");
    JsonObject preflight = JsonParser.parseString(Validator.validate(missing)).getAsJsonObject();
    assertFalse(preflight.get("valid").getAsBoolean(), preflight.toString());
    assertTrue(preflight.get("issues").toString().contains("INVALID_TRANSITION_MAPPING"));
    assertTrue(preflight.get("issues").toString().contains("water"));
    String unsupported = json.replace("\"TEG\":0", "\"not_a_component\":0");
    assertTrue(Validator.validate(unsupported).contains("UNKNOWN_COMPONENT"));
    String dry = missing.replace("\"water\":0.001", "\"water\":0.0");
    assertTrue(JsonParser.parseString(Validator.validate(dry)).getAsJsonObject().get("valid").getAsBoolean());
    JsonObject bad = JsonParser.parseString(ProcessRunner.run(missing)).getAsJsonObject();
    assertEquals("error", bad.get("status").getAsString());
    assertTrue(bad.getAsJsonObject("validation").get("issues").toString().contains("water"));
    String unknown = json.replace("\"fluidRef\":\"glycol\"", "\"fluidRef\":\"unknown\"");
    assertFalse(JsonParser.parseString(Validator.validate(unknown)).getAsJsonObject().get("valid").getAsBoolean());
  }

  @Test
  void testRun_simpleProcess() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}" + "]" + "}";

    String result = ProcessRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.has("report"));
    assertEquals("1.0", root.get("apiVersion").getAsString());
    assertTrue(root.has("data"));
    assertTrue(root.has("provenance"));
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertTrue(root.has("processDefinition"));
    assertTrue(root.getAsJsonObject("data").has("processDefinition"));
    assertTrue(root.has("pythonScript"));
    assertTrue(root.getAsJsonObject("data").has("pythonScript"));
    assertEquals("HP Sep", root.getAsJsonObject("processDefinition").getAsJsonArray("process").get(1).getAsJsonObject()
        .get("name").getAsString());
    assertTrue(root.get("pythonScript").getAsString().contains("ProcessSystem.fromJsonAndRun(PROCESS_JSON)"));
    assertTrue(root.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals("VALIDATED", root.getAsJsonObject("provenance").get("benchmarkTrustLevel").getAsString());
  }

  @Test
  void testRun_nullInput() {
    String result = ProcessRunner.run(null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("1.0", root.get("apiVersion").getAsString());
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertEquals("INPUT_ERROR", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testRun_emptyInput() {
    String result = ProcessRunner.run("");
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
  }

  @Test
  void testValidateAndRun_validProcess() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}" + "]" + "}";

    String result = ProcessRunner.validateAndRun(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testValidateAndRun_invalidComponents() {
    String json = "{" + "\"fluid\": {" + "  \"components\": {\"fakey\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"}" + "]" + "}";

    String result = ProcessRunner.validateAndRun(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("validation", root.get("phase").getAsString());
    assertEquals("1.0", root.get("apiVersion").getAsString());
    assertTrue(root.has("validation"));
    assertTrue(root.has("qualityGate"));
    assertTrue(root.has("processDefinition"));
    assertTrue(root.has("pythonScript"));
    assertFalse(root.getAsJsonObject("validation").get("valid").getAsBoolean());
  }

  @Test
  void testValidateAndRun_nullInput() {
    String result = ProcessRunner.validateAndRun(null);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
  }

  @Test
  void testRun_processWithCompressor() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 20.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [60.0, \"bara\"]}}" + "]" + "}";

    String result = ProcessRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testAutoSizingPreservesExplicitValveAndSizesCompressor() {
    String json = "{" + "\"autoSizing\": {\"enabled\": true, \"safetyFactor\": 1.15}," + "\"fluid\": {"
        + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15," + "  \"pressure\": 50.0,"
        + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"ThrottlingValve\", \"name\": \"Valve\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [40.0, \"bara\"], \"cv\": 5000.0}},"
        + "  {\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"Valve.out\","
        + "   \"properties\": {\"outletPressure\": [60.0, \"bara\"]}}" + "]" + "}";

    JsonObject root = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    JsonObject autoSizing = root.getAsJsonObject("autoSizing");

    assertEquals("success", root.get("status").getAsString());
    assertEquals(1, autoSizing.get("sizedCount").getAsInt());
    assertEquals(1, autoSizing.get("preservedCount").getAsInt());
    assertEquals("preserved",
        autoSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("status").getAsString());
    assertEquals("cv", autoSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("evidence").getAsString());
    assertEquals("sized", autoSizing.getAsJsonArray("equipment").get(1).getAsJsonObject().get("status").getAsString());
    assertEquals("generated_screening",
        autoSizing.getAsJsonArray("equipment").get(1).getAsJsonObject().get("provenance").getAsString());
    JsonObject processDefinition = root.getAsJsonObject("processDefinition");
    JsonObject valveProperties = processDefinition.getAsJsonArray("process").get(1).getAsJsonObject()
        .getAsJsonObject("properties");
    JsonObject compressorProperties = processDefinition.getAsJsonArray("process").get(2).getAsJsonObject()
        .getAsJsonObject("properties");
    assertEquals(5000.0, valveProperties.get("cv").getAsDouble(), 1.0e-12);
    assertTrue(compressorProperties.has("compressorChart"));
    assertTrue(compressorProperties.getAsJsonObject("compressorChart").get("useCompressorChart").getAsBoolean());
    assertTrue(root.get("pythonScript").getAsString().contains("compressorChart"));
    assertTrue(root.has("designReport"));
    assertTrue(root.has("utilizationSnapshot"));
    assertTrue(root.has("bottleneckRanking"));
    assertTrue(root.getAsJsonObject("data").has("designReport"));
    assertTrue(root.getAsJsonObject("data").has("utilizationSnapshot"));
    assertTrue(root.getAsJsonObject("data").has("bottleneckRanking"));
  }

  /** The refrigeration duty of NeqSim-Colab issue 859 is sized as a screw compressor with weight and footprint. */
  @Test
  void testAutoSizingReportsTheSelectedCompressorType() {
    String json = "{\"autoSizing\": {\"enabled\": true}, \"fluid\": {\"model\": \"PR\", \"temperature\": 198.15,"
        + "\"pressure\": 2.0, \"components\": {\"ethane\": 1.0}}, \"process\": ["
        + "{\"type\": \"Stream\", \"name\": \"feed\", \"properties\": {\"flowRate\": [10760.0, \"kg/hr\"]}},"
        + "{\"type\": \"Compressor\", \"name\": \"K-1\", \"inlet\": \"feed\", \"properties\": {"
        + "\"outletPressure\": [15.0, \"bara\"], \"isentropicEfficiency\": 0.75, \"compressorType\": \"TYPE\"}}]}";
    JsonObject root = JsonParser.parseString(ProcessRunner.run(json.replace("TYPE", "auto"))).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), root.toString());
    JsonObject item = root.getAsJsonObject("autoSizing").getAsJsonArray("equipment").get(0).getAsJsonObject();
    assertEquals("sized", item.get("status").getAsString());
    assertEquals("screw", item.get("compressorType").getAsString());
    assertTrue(item.get("compressorTypeReason").getAsString().contains("first type that fits"));
    assertEquals(321.0, item.getAsJsonObject("compressorDesign").get("rotorDiameter_mm").getAsDouble(), 1.0e-9);
    assertTrue(item.get("packageWeight_kg").getAsDouble() > 3000.0);
    assertTrue(item.get("packageLength_m").getAsDouble() >= 4.0);
    assertFalse(root.toString().contains("impeller sizing failed"));

    JsonObject refused = JsonParser.parseString(ProcessRunner.run(json.replace("TYPE", "scroll"))).getAsJsonObject();
    assertEquals("error", refused.get("status").getAsString());
    assertTrue(refused.toString().contains("INVALID_COMPRESSOR_TYPE"));
    assertTrue(neqsim.mcp.catalog.SchemaCatalog.processInputSchema().contains("compressorType"));
  }

  @Test
  void testAntiSurgeSystemBindsPhysicalColdRecycleTopology() {
    String json = "{" + "\"autoSizing\": {\"enabled\": true},"
        + "\"antiSurgeSystems\": [{\"name\": \"Export anti-surge\", \"stages\": [{"
        + "\"name\": \"Stage 1\", \"compressor\": \"Comp\", \"suctionMixer\": \"Suction Mixer\","
        + "\"aftercooler\": \"Aftercooler\", \"coldRecycleValve\": \"Cold ASV\"," + "\"coldRecycle\": \"Cold Recycle\","
        + "\"recycleDesign\": {\"controlMargin\": 0.1, \"valvePressureDrop\": 10.0,"
        + "\"pipingVolume\": 1.0, \"requiredResponseTime\": 5.0},"
        + "\"speedControl\": {\"dischargePressureSetPoint\": 40.0, \"minimumSpeed\": 5000.0,"
        + "\"maximumSpeed\": 15000.0, \"speedGain\": 40.0, \"recycleRunbackRate\": 80.0}}]}],"
        + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 20.0,"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}}, \"process\": ["
        + "{\"type\": \"Stream\", \"name\": \"feed\"," + "\"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "{\"type\": \"Mixer\", \"name\": \"Suction Mixer\"," + "\"inlets\": [\"feed\", \"Cold Recycle.out\"]},"
        + "{\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"Suction Mixer.out\","
        + "\"properties\": {\"outletPressure\": [40.0, \"bara\"]}},"
        + "{\"type\": \"Cooler\", \"name\": \"Aftercooler\", \"inlet\": \"Comp.out\","
        + "\"properties\": {\"outTemperature\": [303.15, \"K\"]}},"
        + "{\"type\": \"Splitter\", \"name\": \"Discharge Splitter\","
        + "\"inlet\": \"Aftercooler.out\", \"properties\": {\"splitFactors\": [0.95, 0.05]}},"
        + "{\"type\": \"ThrottlingValve\", \"name\": \"Cold ASV\"," + "\"inlet\": \"Discharge Splitter.splitStream_1\","
        + "\"properties\": {\"outletPressure\": [20.0, \"bara\"], \"cv\": 5000.0}},"
        + "{\"type\": \"Recycle\", \"name\": \"Cold Recycle\", \"inlet\": \"Cold ASV.out\"}]}";

    JsonObject root = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    JsonObject antiSurge = root.getAsJsonObject("antiSurgeSystems");
    JsonObject system = antiSurge.getAsJsonArray("systems").get(0).getAsJsonObject();
    JsonObject stage = system.getAsJsonArray("stages").get(0).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), root.toString());
    assertEquals(1, antiSurge.get("configuredCount").getAsInt());
    assertEquals(0, antiSurge.get("failedCount").getAsInt());
    assertEquals(1, antiSurge.get("generatedScreeningMapCount").getAsInt());
    assertEquals("NOT_CERTIFIED_FOR_PROTECTION", antiSurge.get("certificationStatus").getAsString());
    assertEquals("configured", system.get("status").getAsString());
    assertTrue(stage.get("physicalTopologyBound").getAsBoolean());
    assertTrue(stage.get("speedControlEnabled").getAsBoolean());
    assertTrue(stage.get("screeningGradeMap").getAsBoolean());
    assertEquals("auto_sized_screening", stage.get("mapProvenance").getAsString());
    assertEquals("Cold ASV", stage.get("coldRecycleValve").getAsString());
    assertEquals("Cold Recycle", stage.get("coldRecycle").getAsString());
    assertTrue(system.getAsJsonObject("commissioning").has("checks"));
    assertTrue(root.getAsJsonObject("processDefinition").has("antiSurgeSystems"));
    assertTrue(root.get("pythonScript").getAsString().contains("antiSurgeSystems"));

    JsonObject canonical = root.getAsJsonObject("processDefinition").deepCopy();
    canonical.remove("autoSizing");
    JsonObject replay = JsonParser.parseString(ProcessRunner.run(canonical.toString())).getAsJsonObject();
    JsonObject replayAntiSurge = replay.getAsJsonObject("antiSurgeSystems");
    JsonObject replayStage = replayAntiSurge.getAsJsonArray("systems").get(0).getAsJsonObject().getAsJsonArray("stages")
        .get(0).getAsJsonObject();
    assertEquals("success", replay.get("status").getAsString(), replay.toString());
    assertEquals(0, replayAntiSurge.get("generatedScreeningMapCount").getAsInt());
    assertFalse(replayStage.get("screeningGradeMap").getAsBoolean());
    assertEquals("submitted", replayStage.get("mapProvenance").getAsString());
  }

  @Test
  void testAntiSurgeSystemReportsWrongTopologyType() {
    String json = "{" + "\"antiSurgeSystems\": [{\"name\": \"Invalid anti-surge\", \"stages\": [{"
        + "\"compressor\": \"Comp\", \"suctionMixer\": \"Not a mixer\","
        + "\"coldRecycleValve\": \"Cold ASV\", \"coldRecycle\": \"Cold Recycle\","
        + "\"generateScreeningMap\": true}]}],"
        + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 20.0,"
        + "\"components\": {\"methane\": 1.0}}, \"process\": [" + "{\"type\": \"Stream\", \"name\": \"feed\","
        + "\"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "{\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"feed\","
        + "\"properties\": {\"outletPressure\": [40.0, \"bara\"]}},"
        + "{\"type\": \"Cooler\", \"name\": \"Not a mixer\", \"inlet\": \"Comp.out\","
        + "\"properties\": {\"outTemperature\": [303.15, \"K\"]}},"
        + "{\"type\": \"ThrottlingValve\", \"name\": \"Cold ASV\", \"inlet\": \"Comp.out\","
        + "\"properties\": {\"outletPressure\": [20.0, \"bara\"]}},"
        + "{\"type\": \"Recycle\", \"name\": \"Cold Recycle\", \"inlet\": \"Cold ASV.out\"}]}";

    JsonObject root = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    JsonObject antiSurge = root.getAsJsonObject("antiSurgeSystems");
    JsonObject system = antiSurge.getAsJsonArray("systems").get(0).getAsJsonObject();
    JsonObject stage = system.getAsJsonArray("stages").get(0).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), root.toString());
    assertEquals(1, antiSurge.get("failedCount").getAsInt());
    assertEquals("failed", system.get("status").getAsString());
    assertTrue(stage.get("error").getAsString().contains("must be Mixer"));
  }

  @Test
  void testProcessModelAntiSurgeSystemUsesAreaQualification() {
    String json = processModelJson().substring(0, processModelJson().length() - 1) + ","
        + "\"antiSurgeSystems\": [{\"name\": \"Compression anti-surge\", \"area\": \"compression\","
        + "\"stages\": [{\"compressor\": \"Comp\", \"suctionMixer\": \"Comp suction\","
        + "\"coldRecycleValve\": \"Cold ASV\", \"coldRecycle\": \"Cold Recycle\","
        + "\"generateScreeningMap\": true}]}]}";
    JsonObject rootDefinition = JsonParser.parseString(json).getAsJsonObject();
    JsonObject compression = rootDefinition.getAsJsonObject("areas").getAsJsonObject("compression");
    JsonArray process = compression.getAsJsonArray("process");
    process.remove(1);
    process.add(JsonParser
        .parseString(
            "{\"type\": \"Mixer\", \"name\": \"Comp suction\"," + "\"inlets\": [\"compFeed\", \"Cold Recycle.out\"]}")
        .getAsJsonObject());
    process.add(JsonParser
        .parseString("{\"type\": \"Compressor\", \"name\": \"Comp\","
            + "\"inlet\": \"Comp suction.out\", \"properties\": {\"outletPressure\": [80.0, \"bara\"]}}")
        .getAsJsonObject());
    process
        .add(JsonParser
            .parseString("{\"type\": \"ThrottlingValve\", \"name\": \"Cold ASV\","
                + "\"inlet\": \"Comp.out\", \"properties\": {\"outletPressure\": [50.0, \"bara\"]}}")
            .getAsJsonObject());
    process.add(
        JsonParser.parseString("{\"type\": \"Recycle\", \"name\": \"Cold Recycle\"," + "\"inlet\": \"Cold ASV.out\"}")
            .getAsJsonObject());

    JsonObject root = JsonParser.parseString(ProcessRunner.run(rootDefinition.toString())).getAsJsonObject();
    JsonObject antiSurge = root.getAsJsonObject("antiSurgeSystems");
    JsonObject system = antiSurge.getAsJsonArray("systems").get(0).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), root.toString());
    assertEquals(1, antiSurge.get("configuredCount").getAsInt());
    assertEquals(1, antiSurge.get("generatedScreeningMapCount").getAsInt());
    assertEquals("compression", system.get("area").getAsString());
    assertEquals("configured", system.get("status").getAsString());
    assertTrue(root.getAsJsonObject("processDefinition").has("antiSurgeSystems"));
  }

  @Test
  void testProcessModelAntiSurgeSystemReportsUnknownArea() {
    String json = processModelJson().substring(0, processModelJson().length() - 1) + ","
        + "\"antiSurgeSystems\": [{\"name\": \"Unknown area anti-surge\", \"area\": \"missing\"," + "\"stages\": []}]}";

    JsonObject root = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    JsonObject antiSurge = root.getAsJsonObject("antiSurgeSystems");
    JsonObject system = antiSurge.getAsJsonArray("systems").get(0).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), root.toString());
    assertEquals(0, antiSurge.get("configuredCount").getAsInt());
    assertEquals(1, antiSurge.get("failedCount").getAsInt());
    assertEquals("failed", system.get("status").getAsString());
    assertTrue(system.get("error").getAsString().contains("does not exist"));
  }

  @Test
  void testAutoSizingPreservesAndCanOverwriteSeparatorGeometry() {
    String processJson = "{" + "\"autoSizing\": {\"enabled\": true}," + "\"fluid\": {" + "  \"model\": \"SRK\","
        + "  \"temperature\": 298.15," + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"Separator\", \"inlet\": \"feed\","
        + "   \"properties\": {\"internalDiameter\": 2.4, \"separatorLength\": 8.5}}" + "]" + "}";

    JsonObject preserved = JsonParser.parseString(ProcessRunner.run(processJson)).getAsJsonObject();
    JsonObject preservedSizing = preserved.getAsJsonObject("autoSizing");
    JsonObject preservedProperties = preserved.getAsJsonObject("processDefinition").getAsJsonArray("process").get(1)
        .getAsJsonObject().getAsJsonObject("properties");
    assertEquals("preserved",
        preservedSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("status").getAsString());
    assertEquals("internalDiameter",
        preservedSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("evidence").getAsString());
    assertEquals(2.4, preservedProperties.get("internalDiameter").getAsDouble(), 1.0e-12);
    assertEquals(8.5, preservedProperties.get("separatorLength").getAsDouble(), 1.0e-12);

    String overwriteJson = processJson.replace("\"enabled\": true", "\"enabled\": true, \"overwriteExplicit\": true");
    JsonObject overwritten = JsonParser.parseString(ProcessRunner.run(overwriteJson)).getAsJsonObject();
    JsonObject overwrittenSizing = overwritten.getAsJsonObject("autoSizing");
    JsonObject overwrittenProperties = overwritten.getAsJsonObject("processDefinition").getAsJsonArray("process").get(1)
        .getAsJsonObject().getAsJsonObject("properties");
    assertEquals("sized",
        overwrittenSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("status").getAsString());
    assertTrue(Math.abs(overwrittenProperties.get("internalDiameter").getAsDouble() - 2.4) > 1.0e-6);

    String replaceJson = processJson.replace("\"enabled\": true", "\"enabled\": true, \"preserveExplicit\": false");
    JsonObject replaced = JsonParser.parseString(ProcessRunner.run(replaceJson)).getAsJsonObject();
    JsonObject replacedSizing = replaced.getAsJsonObject("autoSizing");
    JsonObject replacedProperties = replaced.getAsJsonObject("processDefinition").getAsJsonArray("process").get(1)
        .getAsJsonObject().getAsJsonObject("properties");
    assertEquals("sized",
        replacedSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("status").getAsString());
    assertTrue(Math.abs(replacedProperties.get("internalDiameter").getAsDouble() - 2.4) > 1.0e-6);
  }

  @Test
  void testValidateAndRun_catalogMixerSplitterRecycleExample() {
    String result = ProcessRunner.validateAndRun(ExampleCatalog.processMixerSplitterRecycle());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), result);
    assertTrue(root.has("report"));
    assertFalse(result.contains("Unresolved inlet"), result);
  }

  @Test
  void testValidateAndRun_disconnectedFlowsheetIsError() {
    // Reproduces the MCP probe: guessed grammar without a Stream unit and with parameters beside 'properties'.
    String json = "{\"fluid\": {\"model\": \"SRK\", \"temperature\": 303.15, \"pressure\": 5.0,"
        + " \"components\": {\"methane\": 0.9, \"ethane\": 0.07, \"propane\": 0.03}},"
        + " \"process\": [{\"type\": \"Compressor\", \"name\": \"K1\", \"inlet\": \"feed\", \"outletPressure_bara\": 15.0},"
        + " {\"type\": \"Cooler\", \"name\": \"E1\", \"inlet\": \"K1\", \"outletTemperature_C\": 35.0}]}";
    String result = ProcessRunner.validateAndRun(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString(), result);
    assertEquals("validation", root.get("phase").getAsString());
    assertTrue(result.contains("UNRESOLVED_INLET"), result);
    assertTrue(result.contains("MISPLACED_UNIT_PARAMETERS"), result);
    assertFalse(root.has("report"), "a disconnected flowsheet must not produce a report");
  }

  /** The tools that build a process themselves refuse a disconnected flowsheet like runProcess does. */
  @Test
  void parametricStudyRefusesDisconnectedFlowsheet() {
    String json = "{\"baseProcess\":{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":20.0,"
        + "\"components\":{\"methane\":1.0}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
        + "{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"secnd\"]}]},"
        + "\"sweeps\":[{\"address\":\"feed.flowRate\",\"unit\":\"kg/hr\",\"values\":[1000,2000]}],"
        + "\"outputs\":[{\"address\":\"mix.outletStream.flowRate\",\"unit\":\"kg/hr\"}]}";
    String result = ParametricStudyRunner.run(json);
    assertTrue(result.contains("UNRESOLVED_INLET"), result);
    assertFalse(result.contains("\"converged\": true"), result);
  }

  /** The area names in the operating report select the stream tables without requesting a downloadable report. */
  @Test
  void operatingReportExposesStreamTablesByAreaWithoutZip() {
    JsonObject request = JsonParser.parseString(processModelJson()).getAsJsonObject();
    request.addProperty("includeOperatingReport", true);
    JsonObject result = JsonParser.parseString(ProcessRunner.validateAndRun(request.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertFalse(result.has("fullReport"));
    JsonObject areas = result.getAsJsonObject("operatingReport");
    assertTrue(areas.getAsJsonObject("separation").getAsJsonObject("streams").has("feed"));
    JsonArray phases = areas.getAsJsonObject("separation").getAsJsonObject("streams").getAsJsonObject("feed")
        .getAsJsonArray("phases");
    for (JsonElement phase : phases) {
      // Subcritical hydrocarbon at separator pressure: a phase is dense exactly when it is not gas.
      assertEquals(!"gas".equals(phase.getAsJsonObject().get("type").getAsString()),
          phase.getAsJsonObject().get("denseFluid").getAsBoolean());
    }
    assertTrue(areas.getAsJsonObject("compression").getAsJsonObject("streams").size() > 0);
    assertEquals(areas, result.getAsJsonObject("data").get("operatingReport"));
  }

  /** A 31-unit chain should fit without trimming, with every outlet still identifiable. */
  @Test
  void compactLongTrainRetainsEveryTemperature() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.processSimpleSeparation()).getAsJsonObject();
    JsonArray units = request.getAsJsonArray("process");
    units.remove(1);
    String inlet = "feed";
    for (int i = 1; i <= 30; i++) {
      JsonObject heater = new JsonObject();
      heater.addProperty("type", "Heater");
      heater.addProperty("name", "H" + i);
      heater.addProperty("inlet", inlet);
      JsonArray temperature = new JsonArray();
      temperature.add(298.15 + i);
      temperature.add("K");
      JsonObject properties = new JsonObject();
      properties.add("outTemperature", temperature);
      heater.add("properties", properties);
      units.add(heater);
      inlet = "H" + i;
    }
    request.addProperty("includeStreamSummary", true);
    JsonObject response = JsonParser.parseString(ProcessRunner.validateAndRun(request.toString())).getAsJsonObject();
    ResponseSizeGuard.enforce(response, "runProcess");
    assertFalse(response.has("truncation"));
    JsonObject streams = response.getAsJsonObject("operatingReport").getAsJsonObject("streams");
    assertEquals(31, streams.size(), streams.keySet().toString());
    for (int i = 1; i <= 30; i++) {
      JsonObject row = streams.getAsJsonObject("H" + i + ".outlet");
      assertEquals(298.15 + i, row.get("temperature_K").getAsDouble(), 1e-6);
      assertEquals(10000.0, row.get("massFlow_kg_h").getAsDouble(), 1e-6);
    }
  }

  /** Verify final stream properties, duty signs and validation before and after transport selection. */
  @Test
  void compactStreamSummaryUsesSolvedPortsAndPreservesValidation() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.processCompressionWithCooling()).getAsJsonObject();
    request.addProperty("includeStreamSummary", true);
    JsonObject result = JsonParser.parseString(ProcessRunner.validateAndRun(request.toString())).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    // Automatic validation and explicit downloads consume the full result before transport projection.
    assertTrue(result.has("report"));
    JsonObject failed = result.deepCopy();
    failed.getAsJsonObject("qualityGate").addProperty("verdict", "failed");
    ResponseSizeGuard.enforce(failed, "runProcess");
    assertTrue(failed.has("report"));
    JsonObject validation = result.getAsJsonObject("validation").deepCopy();
    ResponseSizeGuard.enforce(result, "runProcess");
    assertEquals(validation, result.get("validation"));
    assertFalse(result.has("truncation"));
    for (JsonObject view : new JsonObject[] {result, result.getAsJsonObject("data")}) {
      assertFalse(view.has("report"));
      assertFalse(view.has("designReport"));
      assertFalse(view.has("processDefinition"));
      assertFalse(view.has("pythonScript"));
      JsonObject summary = view.getAsJsonObject("operatingReport");
      JsonObject feed = summary.getAsJsonObject("streams").getAsJsonObject("feed");
      assertEquals(1.0, feed.get("vaporMoleFraction").getAsDouble(), 1e-8);
      assertEquals(5000.0, feed.get("massFlow_kg_h").getAsDouble(), 1e-6);
      assertEquals(298.15, feed.get("temperature_K").getAsDouble(), 1e-6);
      assertEquals(10.0, feed.get("pressure_bara").getAsDouble(), 1e-6);
      assertFalse(feed.has("moleFractions"));
      assertFalse(feed.has("phases"));
      JsonObject equipment = summary.getAsJsonObject("equipment");
      assertTrue(equipment.getAsJsonObject("1st Stage").get("power_kW").getAsDouble() > 0.0);
      assertTrue(equipment.getAsJsonObject("Intercooler").get("duty_kW").getAsDouble() < 0.0);
    }
  }

  /** Compare the report to the property getters on the same solved stream. */
  @Test
  void streamSummaryExportsSpecificThermodynamicProperties() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.processCompressionWithCooling()).getAsJsonObject();
    request.addProperty("includeStreamSummary", true);
    java.util.concurrent.atomic.AtomicReference<neqsim.process.processmodel.ProcessSystem> solved = new java.util.concurrent.atomic.AtomicReference<>();
    JsonObject response = JsonParser.parseString(ProcessRunner.validateAndRun(request.toString(), solved::set))
        .getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.toString());
    JsonObject rows = response.getAsJsonObject("data").getAsJsonObject("operatingReport").getAsJsonObject("streams");
    assertTrue(rows.size() > 1, rows.toString());
    JsonObject row = rows.getAsJsonObject("feed");
    neqsim.thermo.system.SystemInterface fluid = solved.get().getAllStreams().stream()
        .filter(stream -> "feed".equals(stream.getName())).findFirst().orElseThrow().getFluid();
    assertEquals(fluid.getEnthalpy("kJ/kg"), row.get("specificEnthalpy_kJ_kg").getAsDouble(), 1e-9);
    assertEquals(fluid.getEntropy("kJ/kgK"), row.get("specificEntropy_kJ_kg_K").getAsDouble(), 1e-9);
    assertEquals(fluid.getDensity("kg/m3"), row.get("density_kg_m3").getAsDouble(), 1e-9);
    assertEquals(fluid.getModelName(), row.get("fluidModel").getAsString());
    assertEquals(fluid.isUsingIdealGasEnthalpyOfFormation(), row.get("includesFormationEnthalpy").getAsBoolean());
  }

  /** Compare the gas split to the independent outlet molar flows. */
  @Test
  void compactFractionUsesTheGasPhaseEvenWhenTheFirstPhaseIsLiquid() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.processSimpleSeparation()).getAsJsonObject();
    JsonObject mixture = new JsonObject();
    mixture.addProperty("methane", 0.6);
    mixture.addProperty("n-heptane", 0.4);
    request.getAsJsonObject("fluid").add("components", mixture);
    request.addProperty("includeStreamSummary", true);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    JsonObject streams = response.getAsJsonObject("operatingReport").getAsJsonObject("streams");
    double fraction = streams.getAsJsonObject("feed").get("vaporMoleFraction").getAsDouble();
    assertTrue(fraction > 0 && fraction < 1, streams.toString());
    JsonObject gas = streams.getAsJsonObject("HP Sep.gasOut");
    JsonObject liquid = streams.getAsJsonObject("HP Sep.liquidOut");
    assertEquals(1.0, gas.get("vaporMoleFraction").getAsDouble(), 1e-9);
    assertEquals(0.0, liquid.get("vaporMoleFraction").getAsDouble(), 1e-9);
    assertEquals(gas.get("molarFlow_mol_s").getAsDouble(),
        fraction * streams.getAsJsonObject("feed").get("molarFlow_mol_s").getAsDouble(), 1e-6);
  }

  /** Check area namespaces and explicit design report selection. */
  @Test
  void compactAreaTablesCanKeepDesignReport() {
    JsonObject request = JsonParser.parseString(processModelJson()).getAsJsonObject();
    request.addProperty("includeStreamSummary", true);
    request.addProperty("includeDesignReport", true);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    ResponseSizeGuard.enforce(response, "runProcess");
    assertTrue(response.has("designReport"));
    assertFalse(response.has("report"));
    JsonObject areas = response.getAsJsonObject("operatingReport");
    assertEquals(areas, response.getAsJsonObject("data").get("operatingReport"));
    assertTrue(areas.getAsJsonObject("separation").getAsJsonObject("streams").getAsJsonObject("feed")
        .has("vaporMoleFraction"));
    assertTrue(areas.getAsJsonObject("compression").getAsJsonObject("equipment").getAsJsonObject("Comp").get("power_kW")
        .getAsDouble() > 0);
  }

  /** Check legacy output, explicit suppression and conflicting or malformed requests. */
  @Test
  void detailedTablesKeepLegacyDefaultsAndCanOmitDesign() {
    JsonObject request = JsonParser.parseString(ExampleCatalog.processSimpleSeparation()).getAsJsonObject();
    request.addProperty("includeOperatingReport", true);
    for (boolean legacy : new boolean[] {true, false}) {
      if (!legacy) {
        request.addProperty("includeDesignReport", false);
      }
      JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
      ResponseSizeGuard.enforce(response, "runProcess");
      assertEquals(legacy, response.has("designReport"));
      assertEquals(legacy, response.getAsJsonObject("data").has("designReport"));
      assertTrue(response.has("report"));
      assertTrue(response.getAsJsonObject("operatingReport").getAsJsonObject("streams").getAsJsonObject("feed")
          .has("moleFractions"));
    }
    request.addProperty("includeStreamSummary", true);
    assertEquals("error",
        JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject().get("status").getAsString());
    request.remove("includeOperatingReport");
    for (String key : new String[] {"includeDesignReport", "includeStreamSummary"}) {
      request.addProperty(key, "yes");
      assertEquals("error",
          JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject().get("status").getAsString());
      request.remove(key);
    }
  }

  @Test
  void testRun_processModelAreas() {
    String result = ProcessRunner.run(processModelJson());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals("json-process-model", root.get("processModelName").getAsString());
    assertEquals(2, root.get("areaCount").getAsInt());
    assertTrue(root.has("areas"));
    assertTrue(root.has("report"));
    assertTrue(root.has("convergenceSummary"));
    assertTrue(root.get("convergenceSummary").getAsString().contains("ProcessModel"));
    assertTrue(root.get("pythonScript").getAsString().contains("ProcessRunner.validateAndRun(PROCESS_JSON)"));
  }

  @Test
  void testRun_processModelAutosizesEachAreaAndExportsLiveModel() {
    String json = processModelJson().replace("{\"areas\":", "{\"autoSizing\": {\"enabled\": true},\"areas\":").replace(
        "{\"type\": \"Separator\", \"name\": \"Sep\", \"inlet\": \"feed\"}",
        "{\"type\": \"Separator\", \"name\": \"Sep\", \"inlet\": \"feed\","
            + "\"properties\": {\"internalDiameter\": 2.4, \"separatorLength\": 8.5}}");

    JsonObject root = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    JsonObject autoSizing = root.getAsJsonObject("autoSizing");
    JsonObject processDefinition = root.getAsJsonObject("processDefinition");
    JsonArray separationUnits = processDefinition.getAsJsonObject("areas").getAsJsonObject("separation")
        .getAsJsonArray("process");
    JsonArray compressionUnits = processDefinition.getAsJsonObject("areas").getAsJsonObject("compression")
        .getAsJsonArray("process");

    assertEquals("success", root.get("status").getAsString());
    assertEquals(1, autoSizing.get("preservedCount").getAsInt());
    assertEquals(1, autoSizing.get("sizedCount").getAsInt());
    assertEquals("separation",
        autoSizing.getAsJsonArray("equipment").get(0).getAsJsonObject().get("area").getAsString());
    assertEquals("compression",
        autoSizing.getAsJsonArray("equipment").get(1).getAsJsonObject().get("area").getAsString());
    assertEquals(2.4,
        separationUnits.get(1).getAsJsonObject().getAsJsonObject("properties").get("internalDiameter").getAsDouble(),
        1.0e-12);
    JsonObject exportedCompressor = findProcessUnit(compressionUnits, "Comp");
    assertTrue(exportedCompressor.getAsJsonObject("properties").has("compressorChart"), processDefinition.toString());
    assertTrue(root.getAsJsonObject("designReport").getAsJsonObject("areas").has("separation"));
    assertTrue(root.getAsJsonObject("designReport").getAsJsonObject("areas").has("compression"));
    assertTrue(
        root.getAsJsonObject("utilizationSnapshot").getAsJsonArray("units").get(0).getAsJsonObject().has("area"));
    assertTrue(root.getAsJsonObject("data").has("bottleneckRanking"));
  }

  @Test
  void testRun_processModelHonorsExecutionSettings() {
    String json = processModelJson().replace("{\"areas\":",
        "{\"runStep\": true," + "\"maxIterations\": 7,\"flowTolerance\": 0.02,\"temperatureTolerance\": 0.03,"
            + "\"pressureTolerance\": 0.04,\"areas\":");

    String result = ProcessRunner.run(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.getAsJsonObject("provenance").get("converged").getAsBoolean());
    assertTrue(root.get("convergenceSummary").getAsString().contains("Iterations: 1 / 7"));
    assertTrue(root.get("convergenceSummary").getAsString().contains("Flow rate:    0.00e+00"));
  }

  @Test
  void testValidateAndRun_processModelAreas() {
    String result = ProcessRunner.validateAndRun(processModelJson());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertEquals(2, root.get("areaCount").getAsInt());
  }

  @Test
  void testValidateAndRun_processWithExpander() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 60.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Expander\", \"name\": \"Expander-1\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [20.0, \"bara\"]}}" + "]" + "}";

    String result = ProcessRunner.validateAndRun(json);
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testValidateAndRun_fromJsonFilePath(@TempDir Path tempDir) throws Exception {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"feed\"}" + "]" + "}";
    Path file = tempDir.resolve("process_def.json");
    Files.write(file, json.getBytes(StandardCharsets.UTF_8));

    String result = ProcessRunner.validateAndRun(file.toAbsolutePath().toString());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.has("report"));
  }

  @Test
  void testRun_fromJsonFilePath(@TempDir Path tempDir) throws Exception {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 20.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [60.0, \"bara\"]}}" + "]" + "}";
    Path file = tempDir.resolve("compression.json");
    Files.write(file, json.getBytes(StandardCharsets.UTF_8));

    String result = ProcessRunner.run(file.toAbsolutePath().toString());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
  }

  @Test
  void testValidateAndRun_missingJsonFilePath() {
    String result = ProcessRunner.validateAndRun("C:/does/not/exist/process_def.json");
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("error", root.get("status").getAsString());
    assertEquals("INPUT_ERROR", root.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void testResolveJsonInput_inlineJsonUnchanged() {
    String inline = "{\"fluid\": {}}";
    assertEquals(inline, ProcessRunner.resolveJsonInput(inline));
  }

  @Test
  void testValidateAndRun_pseudoComponentFluidFromFilePath(@TempDir Path tempDir) throws Exception {
    // A fluid with database light ends plus a characterized (pseudo) heavy component
    // defined by Tc/Pc/acentricFactor/MW/density, run through the MCP runner by file path.
    // This locks the characterizedComponents fluid path together with .json file input,
    // which together let a UniSim/E300-derived pseudo-component fluid run via run_process.
    String json = "{" + "\"fluid\": {" + "  \"model\": \"PR\"," + "  \"temperature\": 313.15," + "  \"pressure\": 30.0,"
        + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.6, \"ethane\": 0.05, \"propane\": 0.05, \"n-pentane\": 0.05},"
        + "  \"characterizedComponents\": [{" + "    \"name\": \"PC1\", \"moleFraction\": 0.25,"
        + "    \"molarMass\": 0.20, \"density\": 0.78, \"Tc\": 700.0, \"Pc\": 17.0,"
        + "    \"acentricFactor\": 0.72, \"isPlusFraction\": false}]" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"Well feed\","
        + "   \"properties\": {\"flowRate\": [100000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"inlet\": \"Well feed\"},"
        + "  {\"type\": \"Compressor\"," + "   \"name\": \"Export compressor\", \"inlet\": \"HP Sep.gasOutStream\","
        + "   \"properties\": {\"outletPressure\": [120.0, \"bara\"]}}" + "]" + "}";
    Path file = tempDir.resolve("pseudo_component_process.json");
    Files.write(file, json.getBytes(StandardCharsets.UTF_8));

    String result = ProcessRunner.validateAndRun(file.toAbsolutePath().toString());
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString());
    assertTrue(root.has("report"));
  }

  private static String processModelJson() {
    String fluid = "\"fluid\": {" + "\"model\": \"SRK\"," + "\"temperature\": 298.15," + "\"pressure\": 50.0,"
        + "\"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}";
    String separation = "{" + fluid + "," + "\"process\": [" + "{\"type\": \"Stream\", \"name\": \"feed\","
        + "\"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "{\"type\": \"Separator\", \"name\": \"Sep\", \"inlet\": \"feed\"}" + "]}";
    String compression = "{" + fluid + "," + "\"process\": [" + "{\"type\": \"Stream\", \"name\": \"compFeed\","
        + "\"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "{\"type\": \"Compressor\", \"name\": \"Comp\", \"inlet\": \"compFeed\","
        + "\"properties\": {\"outletPressure\": [80.0, \"bara\"]}}" + "]}";
    String interAreaLinks = "\"interAreaLinks\": [{\"sourceArea\": \"separation\","
        + "\"source\": \"Sep.gasOut\", \"targetArea\": \"compression\","
        + "\"targetUnit\": \"Comp\", \"targetInletIndex\": 0}]";
    return "{\"areas\": {\"separation\": " + separation + ", \"compression\": " + compression + "}," + interAreaLinks
        + "}";
  }

  /**
   * Finds a named process unit in exported canonical JSON.
   *
   * @param units exported process unit array
   * @param name required unit name
   * @return matching process unit
   * @throws AssertionError if no matching unit exists
   */
  private static JsonObject findProcessUnit(JsonArray units, String name) {
    for (int i = 0; i < units.size(); i++) {
      JsonObject unit = units.get(i).getAsJsonObject();
      if (name.equals(unit.get("name").getAsString())) {
        return unit;
      }
    }
    throw new AssertionError("Process unit not found: " + name);
  }

  /** Checks the runProcess gate for the ethane condenser in Colab #866. */
  @Test
  void coldCondenserWarnsWithoutFailing() {
    String model = ("{'fluid':{'model':'SRK','temperature':353.15,'pressure':30.0,'mixingRule':'classic',"
        + "'components':{'ethane':1.0}},'process':[{'type':'Stream','name':'feed',"
        + "'properties':{'flowRate':[10000.0,'kg/hr']}},{'type':'Cooler','name':'Condenser','inlet':'feed',"
        + "'properties':{'outTemperature':[8,'C']}}]}").replace('\'', '"');
    JsonObject result = JsonParser.parseString(ProcessRunner.run(model)).getAsJsonObject();
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result::toString);
    String validation = result.getAsJsonObject("validation").toString();
    assertTrue(validation.contains("COOLER_NEEDS_COLD_UTILITY"), validation);
    assertTrue(validation.contains("8.00 C") && validation.contains("cascade"), validation);
  }

  @Test
  void imposedOutletImbalanceFailsProcessGate() {
    String definition = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":0.7,\"n-heptane\":0.3}},"
        + "\"process\":[{\"type\":\"Stream\",\"name\":\"Feed\",\"properties\":{\"flowRate\":[10000,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"Sep\",\"inlet\":\"Feed\"}]}";
    neqsim.process.processmodel.SimulationResult simulation = neqsim.process.processmodel.ProcessSystem
        .fromJsonAndRun(definition);
    neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) simulation
        .getProcessSystem().getUnit("Sep");
    sep.getGasOutStream().setFlowRate(sep.getGasOutStream().getFlowRate("kg/hr") + 1000, "kg/hr");
    JsonObject result = JsonParser.parseString(simulation.toJson()).getAsJsonObject();
    JsonObject evidence = result.getAsJsonObject("report").getAsJsonObject("massBalanceEvidence");
    assertTrue(
        evidence.getAsJsonObject("units").getAsJsonObject("Sep").get("failedConfiguredThreshold").getAsBoolean());
    ProcessRunner.applyProcessValidation(result, null, true, new JsonArray(), false);
    assertFalse(result.getAsJsonObject("validation").get("valid").getAsBoolean());
    assertEquals("failed", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  @Test
  void separatorMassEvidenceUsesEveryPhysicalFeed() {
    for (String type : new String[] {"Separator", "ThreePhaseSeparator"}) {
      for (String inlets : new String[] {"\"inlet\":\"Feed\"", "\"inlets\":[\"Feed\",\"Second\"]"}) {
        String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":300,\"pressure\":30,"
            + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.7,\"n-heptane\":0.3}},"
            + "\"process\":[{\"type\":\"Stream\",\"name\":\"Feed\",\"properties\":{\"flowRate\":[10000,\"kg/hr\"]}},"
            + "{\"type\":\"Stream\",\"name\":\"Second\",\"properties\":{\"flowRate\":[2500,\"kg/hr\"]}},"
            + "{\"type\":\"" + type + "\",\"name\":\"Sep\"," + inlets + "}]}";
        JsonObject response = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
        JsonObject evidence = response.getAsJsonObject("report").getAsJsonObject("massBalanceEvidence");
        JsonObject sep = evidence.getAsJsonObject("units").getAsJsonObject("Sep");
        assertTrue(sep.get("evaluated").getAsBoolean(), evidence.toString());
        assertEquals(0.0, sep.get("absoluteError").getAsDouble(), 1e-7);
        assertFalse(sep.get("failedConfiguredThreshold").getAsBoolean());
        assertEquals("passed", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
      }
    }
  }

  /**
   * Builds a feed stream and one heater or cooler. All exchanger cases are synthetic.
   *
   * @param type Heater or Cooler
   * @param name unit name
   * @param component pure component and fluid name
   * @param flow mass flow in kg/hr
   * @param temperatureC feed temperature in C
   * @param pressure feed pressure in bara
   * @param properties unit properties as JSON members
   * @return two process units as JSON
   */
  private static String exchangerCase(String type, String name, String component, double flow, double temperatureC,
      double pressure, String properties) {
    return "{\"type\":\"Stream\",\"name\":\"" + name + " feed\",\"fluidRef\":\"" + component
        + "\",\"properties\":{\"flowRate\":[" + flow + ",\"kg/hr\"],\"temperature\":[" + temperatureC
        + ",\"C\"],\"pressure\":[" + pressure + ",\"bara\"]}},{\"type\":\"" + type + "\",\"name\":\"" + name
        + "\",\"inlet\":\"" + name + " feed\",\"properties\":{" + properties + "}}";
  }

  private static String utilitySide(double supply, double utilityReturn, double coefficient) {
    return "\"utilitySupplyTemperature\":[" + supply + ",\"C\"],\"utilityReturnTemperature\":[" + utilityReturn
        + ",\"C\"],\"utilityOverallHeatTransferCoefficient\":" + coefficient
        + ",\"heatExchangerType\":\"SHELL_AND_TUBE\"";
  }

  private static JsonObject runAutoSized(String... units) {
    String json = "{\"autoSizing\":{\"enabled\":true},\"fluids\":{"
        + "\"ethane\":{\"model\":\"PR\",\"temperature\":300.0,\"pressure\":10.0,\"components\":{\"ethane\":1.0}},"
        + "\"propane\":{\"model\":\"PR\",\"temperature\":300.0,\"pressure\":10.0,\"components\":{\"propane\":1.0}}},"
        + "\"process\":[" + String.join(",", units) + "]}";
    return JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
  }

  private static JsonObject sizedUnit(JsonObject reply, String name) {
    for (var element : reply.getAsJsonObject("autoSizing").getAsJsonArray("equipment")) {
      if (name.equals(element.getAsJsonObject().get("name").getAsString())) {
        return element.getAsJsonObject();
      }
    }
    throw new AssertionError("No sizing entry for " + name + ": " + reply);
  }

  @Test
  void cascadeExchangersGetAreaDimensionsAndWeight() {
    String[] names = {"Evaporator", "Cascade condenser", "Propane condenser", "Desuperheater"};
    JsonObject reply = runAutoSized(
        exchangerCase("Heater", names[0], "ethane", 10760.0, -80.0, 2.0,
            "\"duty\":1000000.0," + utilitySide(-60.0, -65.0, 600.0)),
        exchangerCase("Cooler", names[1], "ethane", 10760.0, 47.0, 15.0,
            "\"outTemperature\":[-25.0,\"C\"]," + utilitySide(-33.0, -33.0, 700.0)),
        exchangerCase("Cooler", names[2], "propane", 23690.0, 78.0, 15.0,
            "\"outTemperature\":[40.0,\"C\"]," + utilitySide(25.0, 35.0, 800.0)),
        exchangerCase("Cooler", names[3], "ethane", 10760.0, 90.0, 15.0,
            "\"outTemperature\":[45.0,\"C\"]," + utilitySide(25.0, 35.0, 200.0)));

    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    for (String name : names) {
      JsonObject design = sizedUnit(reply, name).getAsJsonObject("thermalDesign");
      assertEquals("SCREENING", design.get("status").getAsString(), design.toString());
      assertEquals("SPECIFIED", design.get("overallCoefficientSource").getAsString());
      double transferred = design.get("overallCoefficient_W_m2K").getAsDouble() * design.get("area_m2").getAsDouble()
          * design.get("lmtdCorrectionFactor").getAsDouble() * design.get("meanTemperatureDifference_K").getAsDouble();
      double duty = 1000.0 * design.get("duty_kW").getAsDouble();
      assertEquals(duty, transferred, 1.0e-6 * duty, name);
      assertTrue(design.get("shellInnerDiameter_m").getAsDouble() > 0.0);
      assertTrue(design.get("tubeCount").getAsInt() > 1);
      double dry = design.get("dryWeight_kg").getAsDouble();
      assertTrue(dry > 0.0 && design.get("waterFilledWeight_kg").getAsDouble() > dry);
    }
    double condenserArea = sizedUnit(reply, names[2]).getAsJsonObject("thermalDesign").get("area_m2").getAsDouble();
    assertEquals(227.0, condenserArea, 5.0);
  }

  @Test
  void coolerWithoutUtilitySaysThatNoAreaWasCalculated() {
    JsonObject reply = runAutoSized(
        exchangerCase("Cooler", "Cooler", "propane", 23690.0, 78.0, 15.0, "\"outTemperature\":[40.0,\"C\"]"));
    JsonObject design = sizedUnit(reply, "Cooler").getAsJsonObject("thermalDesign");
    assertEquals("NOT_CALCULATED", design.get("status").getAsString());
    assertFalse(design.has("area_m2"));
    assertTrue(design.getAsJsonArray("warnings").toString().contains("UTILITY_NOT_SPECIFIED"));
  }

  @Test
  void impossibleUtilityFailsTheSizingAndNamesTheTemperatures() {
    JsonObject reply = runAutoSized(exchangerCase("Cooler", "Cooler", "propane", 23690.0, 78.0, 15.0,
        "\"outTemperature\":[40.0,\"C\"]," + utilitySide(45.0, 50.0, 800.0)));
    JsonObject entry = sizedUnit(reply, "Cooler");
    assertEquals("failed", entry.get("status").getAsString());
    assertTrue(entry.get("error").getAsString().contains("temperature cross"), entry.toString());
    assertEquals(1, reply.getAsJsonObject("autoSizing").get("failedCount").getAsInt());
  }

  @Test
  void unknownExchangerTypeIsReported() {
    JsonObject reply = runAutoSized(exchangerCase("Cooler", "Cooler", "propane", 23690.0, 78.0, 15.0,
        "\"outTemperature\":[40.0,\"C\"],\"heatExchangerType\":\"KETTLE\""));
    assertTrue(reply.toString().contains("Unknown heat exchanger type 'KETTLE'"), reply.toString());
  }
}
