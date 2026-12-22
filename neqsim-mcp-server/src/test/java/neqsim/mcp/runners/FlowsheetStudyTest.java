package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Screening tests on a gas compressor.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class FlowsheetStudyTest {
  /**
   * A missing bubble point must not discard the independently computed cut split.
   *
   * @throws Exception if characterization or deck export fails
   */
  @Test
  void characterizesCondensateWithoutOilFit() throws Exception {
    JsonObject input = JsonParser.parseString("{'eos':'PR','temperatureC':120,'groups':6,"
        + "'componentsMolPct':{'nitrogen':0.388,'CO2':1.94,'methane':69.84,'ethane':7.275,'propane':4.074,"
        + "'i-butane':0.873,'n-butane':1.552,'i-pentane':0.679,'n-pentane':0.776,'water':3},"
        + "'tbp':[{'name':'C6','molPct':1.164,'gMol':86.2,'densityGcm3':0.664}],"
        + "'plus':{'name':'C7+','molPct':8.439,'gMol':150,'densityGcm3':0.79}}").getAsJsonObject();
    for (boolean wet : new boolean[] {true, false}) {
      JsonObject components = input.getAsJsonObject("componentsMolPct");
      if (!wet) {
        components.remove("water");
        components.addProperty("methane", 72.84);
      }
      JsonObject report = JsonParser.parseString(FluidCharacterizationRunner.run(input.toString())).getAsJsonObject();
      assertEquals("success", report.get("status").getAsString());
      assertEquals("warning", report.getAsJsonObject("qualityGate").get("verdict").getAsString());
      assertEquals(components.size() + 7, report.getAsJsonObject("characterizedComponents").size());
      assertTrue(report.get("e300").getAsString().contains("CNAMES"));
      assertTrue(report.getAsJsonObject("before").get("pbBara").isJsonNull());
      assertTrue(report.getAsJsonObject("after").get("gor").isJsonNull());
      assertTrue(report.getAsJsonObject("after").get("bo").isJsonNull());
      if (wet) {
        assertFalse(report.getAsJsonObject("after").has("upperDewBara"));
      }
    }
    input.add("fit", new JsonObject());
    assertTrue(assertThrows(IllegalArgumentException.class, () -> FluidCharacterizationRunner.run(input.toString()))
        .getMessage().contains("bubble point"));
  }

  private static final String INPUT = "{model:{fluid:{model:'SRK',temperature:298.15,pressure:20,mixingRule:'classic',components:{methane:0.95,CO2:0.05}},process:[{type:'Stream',name:'feed',properties:{flowRate:[1000,'kg/hr']}},{type:'Compressor',name:'K',inlet:'feed',properties:{outletPressure:[40,'bara']}}]},variables:[{path:'K.outletPressure',min:30,max:50,points:3}],constraints:[{path:'feed',method:'CO2_molPct',max:5.1}],objective:[{path:'K',method:'shaftKW',priceKey:'power'}],utilities:{power:0.1,status:'assumed'}}";

  /** Check that compressed power changes with pressure and the lower bound is reported. */
  @Test
  void grid() {
    JsonObject r = JsonParser.parseString(FlowsheetStudy.run(INPUT)).getAsJsonObject();
    assertTrue(r.has("best"), r.toString());
    assertEquals(3, r.getAsJsonArray("history").size());
    assertTrue(r.has("warning"));
    assertEquals(30,
        r.getAsJsonObject("best").getAsJsonObject("settings").getAsJsonArray("K.outletPressure").get(0).getAsDouble());
    assertTrue(r.getAsJsonArray("history").get(2).getAsJsonObject().get("objective").getAsDouble() > r
        .getAsJsonObject("best").get("objective").getAsDouble());
  }

  /** Missing prices and off-spec points must not become an optimum. */
  @Test
  void rejects() {
    for (String input : new String[] {INPUT.replace("max:5.1", "max:4"), INPUT.replace("power:0.1", "other:0.1")}) {
      assertEquals("error",
          JsonParser.parseString(FlowsheetStudy.run(input)).getAsJsonObject().get("status").getAsString());
    }
    assertThrows(IllegalArgumentException.class, () -> FlowsheetStudy.run(INPUT.replace("points:3", "points:257")));
  }

  private static final String COOLING = "{service:'cooling',medium:'water',supplyC:10,returnC:20,minApproachK:5,price:0.02}";

  /**
   * Evaluate three outlet settings for a methane-rich feed at 25 degrees Celsius.
   *
   * @param type Heater or Cooler
   * @param lower lowest outlet temperature in degrees Celsius
   * @param utility JSON definition or scalar price
   * @return grid result
   */
  private static JsonObject thermalStudy(String type, int lower, String utility) {
    String request = "{model:{fluid:{model:'SRK',temperature:298.15,pressure:20,mixingRule:'classic',"
        + "components:{methane:0.95,CO2:0.05}},process:[{type:'Stream',name:'feed',properties:{flowRate:[1000,'kg/hr']}},"
        + "{type:'" + type + "',name:'E',inlet:'feed',properties:{outletTemperature:[15,'C']}}]},"
        + "variables:[{path:'E.outletTemperature',min:" + lower + ",max:" + (lower + 10) + ",points:3}],"
        + "objective:[{path:'E',method:'dutyKW',priceKey:'water'}],utilities:{water:" + utility + "}}";
    return JsonParser.parseString(FlowsheetStudy.run(request)).getAsJsonObject();
  }

  /** Reject a cold target, allow equality and retain both approaches and the priced duty. */
  @Test
  void coolingTerminals() {
    JsonObject study = thermalStudy("Cooler", 10, COOLING);
    assertTrue(study.has("best"), study.toString());
    assertEquals("assumed", study.getAsJsonObject("utilities").get("status").getAsString());
    com.google.gson.JsonArray rows = study.getAsJsonArray("history");
    assertFalse(rows.get(0).getAsJsonObject().get("feasible").getAsBoolean());
    JsonObject boundary = rows.get(1).getAsJsonObject();
    assertTrue(boundary.get("feasible").getAsBoolean(), boundary.toString());
    assertEquals("E", boundary.getAsJsonArray("activeConstraints").get(0).getAsString());
    JsonObject term = boundary.getAsJsonArray("contributions").get(0).getAsJsonObject();
    assertEquals(5, term.get("supplyApproachK").getAsDouble(), 1e-8);
    assertEquals(5, term.get("returnApproachK").getAsDouble(), 1e-8);
    assertEquals(0, term.get("approachSlackK").getAsDouble(), 1e-8);
    assertTrue(term.get("value").getAsDouble() > 0);
    assertEquals(term.get("value").getAsDouble() * 0.02, boundary.get("objective").getAsDouble(), 1e-10);
    assertEquals("error",
        thermalStudy("Cooler", 10, COOLING.replace("returnC:20", "returnC:22")).get("status").getAsString());
  }

  /** Check the reverse heat direction and reject inconsistent and incomplete utility records. */
  @Test
  void heatingTerminals() {
    String steam = "{service:'heating',medium:'steam',supplyC:45,returnC:45,minApproachK:5,price:0.08}";
    JsonObject study = thermalStudy("Heater", 35, steam);
    assertTrue(study.has("best"), study.toString());
    JsonObject row = study.getAsJsonArray("history").get(2).getAsJsonObject();
    assertFalse(row.get("feasible").getAsBoolean());
    assertEquals(-5, row.getAsJsonArray("contributions").get(0).getAsJsonObject().get("approachSlackK").getAsDouble(),
        1e-8);
    for (String invalid : new String[] {COOLING, steam.replace("returnC:45", "returnC:50"),
        steam.replace("minApproachK:5", "minApproachK:-1"), steam.replace("supplyC:45,", "")}) {
      assertEquals("error", thermalStudy("Heater", 35, invalid).get("status").getAsString());
    }
    assertEquals("success", thermalStudy("Heater", 35, "0.08").get("status").getAsString());
  }

  /** Thermal utilities cannot silently price compressor shaft work. */
  @Test
  void rejectsThermalPriceForShaftPower() {
    JsonObject result = JsonParser.parseString(FlowsheetStudy.run(INPUT.replace("power:0.1", "power:" + COOLING)))
        .getAsJsonObject();
    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.getAsJsonArray("history").get(0).getAsJsonObject().get("error").getAsString()
        .contains("requires dutyKW"));
  }

  /** Expand a 3 to 79 bara train and verify solved interstage losses, gas routing and final pressure. */
  @Test
  void stagedCompression() {
    JsonObject model = JsonParser.parseString(INPUT).getAsJsonObject().getAsJsonObject("model");
    model.getAsJsonObject("fluid").addProperty("pressure", 3);
    com.google.gson.JsonArray units = model.getAsJsonArray("process");
    units.remove(1);
    units.addAll(neqsim.process.processmodel.JsonProcessBuilder.compressionTrain("A", "feed", 3, 79, 3, 30, 0.2));
    assertEquals(8, units.size());
    neqsim.process.processmodel.SimulationResult result = neqsim.process.processmodel.JsonProcessBuilder
        .buildAndRun(model.toString());
    assertTrue(result.isSuccess(), result.toJson());
    neqsim.process.processmodel.ProcessSystem process = result.getProcessSystem();
    double ratio = 0;
    for (int i = 1; i <= 3; i++) {
      neqsim.process.equipment.compressor.Compressor k = (neqsim.process.equipment.compressor.Compressor) process
          .getUnit("A-K" + i);
      double pressure = k.getOutletStream().getPressure("bara");
      double current = pressure / k.getInletStream().getPressure("bara");
      if (i > 1)
        assertEquals(ratio, current, 1e-6);
      ratio = current;
      if (i == 3)
        assertEquals(79, pressure, 1e-6);
      else {
        neqsim.process.equipment.separator.Separator drum = (neqsim.process.equipment.separator.Separator) process
            .getUnit("A-V" + i);
        assertEquals(pressure - 0.2, drum.getGasOutStream().getPressure("bara"), 1e-6);
        assertEquals(30, drum.getGasOutStream().getTemperature("C"), 1e-6);
      }
    }
  }

  /**
   * Fit two targets from PROLAB 93.104, check held-out observations, then reflash the exported deck.
   *
   * @param folder isolated round-trip directory
   * @throws Exception on flash or I/O failure
   */
  @Test
  void volve(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
    String input = new String(
        java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("neqsim-mcp-server/examples/volve-single-flash.json")),
        java.nio.charset.StandardCharsets.UTF_8);
    JsonObject result = JsonParser.parseString(FluidCharacterizationRunner.run(input)).getAsJsonObject();
    JsonObject repeat = JsonParser.parseString(FluidCharacterizationRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    JsonObject deterministicResult = result.deepCopy();
    JsonObject deterministicRepeat = repeat.deepCopy();
    String resultDeck = deterministicResult.remove("e300").getAsString();
    String repeatDeck = deterministicRepeat.remove("e300").getAsString();
    assertEquals(deterministicResult, deterministicRepeat,
        "same public bottle must produce stable structured evidence");
    assertEquals(resultDeck.replaceFirst("(?m)^-- Generated by NeqSim on .*\\R", ""),
        repeatDeck.replaceFirst("(?m)^-- Generated by NeqSim on .*\\R", ""),
        "same public bottle must produce a stable E300 deck apart from its generation timestamp");
    assertEquals(317.08, result.get("effectiveGmol").getAsDouble(), 0.05);
    assertEquals(0.02851, result.get("methanePlusKij").getAsDouble(), 0.0001);
    JsonObject after = result.getAsJsonObject("after");
    assertEquals(273.8, after.get("pbBara").getAsDouble(), 0.01);
    assertEquals(159.1, after.get("gor").getAsDouble(), 0.01);
    assertEquals(1.505, after.get("bo").getAsDouble(), 0.03);
    assertEquals(701, after.get("pbDensityKgM3").getAsDouble(), 15);
    assertEquals(883, after.get("stockDensityKgM3").getAsDouble(), 9);
    assertEquals(0.885, after.get("gasGravity").getAsDouble(), 0.01);
    JsonObject errors = result.getAsJsonObject("afterErrorPct");
    assertEquals(0.0, errors.get("pbBara").getAsDouble(), 0.01);
    assertEquals(0.0, errors.get("gor").getAsDouble(), 0.01);
    assertEquals(-1.2, errors.get("bo").getAsDouble(), 0.2);
    assertEquals(1.6, errors.get("pbDensityKgM3").getAsDouble(), 0.3);
    assertEquals(0.5, errors.get("stockDensityKgM3").getAsDouble(), 0.2);
    assertEquals(-0.3, errors.get("gasGravity").getAsDouble(), 0.2);
    assertTrue(result.getAsJsonObject("flashErrorPercentagePoints").has("oilMolPct"));
    assertTrue(result.getAsJsonObject("flashErrorPercentagePoints").has("gasMolPct"));
    assertTrue(result.getAsJsonArray("warnings").toString().contains("Single bottle fit"));
    java.nio.file.Path path = folder.resolve("case.e300");
    java.nio.file.Files.write(path, result.get("e300").getAsString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    neqsim.thermo.system.SystemInterface fluid = neqsim.thermo.util.readwrite.EclipseFluidReadWrite
        .read(path.toString());
    fluid.setTemperature(379.15);
    fluid.setPressure(200);
    JsonObject replay = FluidCharacterizationRunner.singleFlash(fluid);
    assertEquals(after.get("pbBara").getAsDouble(), replay.get("pbBara").getAsDouble(), 0.01);
    assertEquals(after.get("gor").getAsDouble(), replay.get("gor").getAsDouble(), 0.01);

    JsonObject invalid = JsonParser.parseString(input).getAsJsonObject();
    invalid.getAsJsonObject("plus").addProperty("molPct", 20.0);
    assertTrue(assertThrows(IllegalArgumentException.class, () -> FluidCharacterizationRunner.run(invalid.toString()))
        .getMessage().contains("100 mol%"));
  }
}
