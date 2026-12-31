package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;

/**
 * Screening tests on a gas compressor, and checks that a limit in a study is used as written or refused.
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

  private static final String SEPARATOR = "{model:{fluid:{model:'SRK',temperature:303.15,pressure:30,"
      + "mixingRule:'classic',components:{nitrogen:0.5,CO2:2,methane:80,ethane:8,propane:5,'n-butane':2,'n-hexane':2.5}},"
      + "process:[{type:'Stream',name:'feed',properties:{flowRate:[1000,'kg/hr']}},"
      + "{type:'Separator',name:'S',inlet:'feed'}]},";

  private static JsonObject separatorStudy(String fields) {
    return JsonParser.parseString(FlowsheetStudy.run(SEPARATOR + fields + "}")).getAsJsonObject();
  }

  /** NeqSim-Colab issue 647: a gas off specification is a successful check with one row for each limit. */
  @Test
  void tellsWhichLimitsTheProductBreaks() {
    JsonObject result = separatorStudy("constraints:[{path:'S',method:'ISO6976_WI_MJ_m3_0_15',min:47,max:53},"
        + "{path:'S',method:'HCdew_C',pressureBara:50,max:0,name:'Dew point'},{path:'S',method:'CO2_molPct',max:2.5}]");
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertFalse(result.get("onSpec").getAsBoolean());
    assertFalse(result.has("error") || result.has("best"));
    String[] expected = {"fail", "fail", "pass"};
    for (int i = 0; i < 3; i++) {
      JsonObject row = result.getAsJsonArray("specificationTable").get(i).getAsJsonObject();
      assertEquals(expected[i], row.get("result").getAsString(), row.toString());
      assertEquals("pass".equals(expected[i]), row.get("margin").getAsDouble() >= 0.0);
    }
    assertTrue(separatorStudy("constraints:[{path:'S',method:'CO2_molPct',max:2.5}]").get("onSpec").getAsBoolean());
    JsonObject unknown = separatorStudy("constraints:[{path:'Sep',method:'CO2_molPct',max:2.5}]");
    assertEquals("error", unknown.get("status").getAsString());
    assertTrue(unknown.get("reason").getAsString().contains("Unknown unit Sep"));
    assertFalse(unknown.has("onSpec"));
  }

  /** Published limits are selected by name, and a set that can not be used is refused. */
  @Test
  void checksAgainstPublishedLimits() {
    JsonObject result = separatorStudy("specification:{set:'easeeGasH',path:'S',leaveOut:['waterDew_C']}");
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(3, result.getAsJsonArray("specificationTable").size());
    assertFalse(result.get("onSpec").getAsBoolean());
    assertTrue(result.getAsJsonArray("specificationTable").get(0).getAsJsonObject().get("source").getAsString()
        .contains("ISO 13686"));
    assertEquals("fail",
        result.getAsJsonArray("specificationTable").get(2).getAsJsonObject().get("result").getAsString());
    assertTrue(refusal("specification:{set:'easyGas',path:'S'}").contains("easeeGasH"));
    assertTrue(refusal("specification:{set:'easeeGasH',unit:'S'}").contains("Allowed fields"));
  }

  /** Hydrogen with a trace of water, where the phase envelope is not completed. The amounts of gas are filled in. */
  private static final String HYDROGEN_BLEND = "{model:{fluid:{model:'SRK',temperature:288.15,pressure:70,"
      + "mixingRule:'classic',components:{hydrogen:5,methane:84,ethane:5.2,propane:1.7,'n-butane':0.6,'n-pentane':%s,"
      + "nitrogen:1.6,CO2:%s,water:0.004}},process:[{type:'Stream',name:'feed',properties:{flowRate:[1000,'kg/hr']}},"
      + "{type:'Compressor',name:'K',inlet:'feed',properties:{outletPressure:[80,'bara']}}]},";

  /**
   * Checks a hydrogen blend against limits.
   *
   * @param pentane relative amount of n-pentane
   * @param carbonDioxide relative amount of CO2
   * @param fields study fields after the model
   * @return study result
   */
  private static JsonObject blendStudy(double pentane, double carbonDioxide, String fields) {
    return JsonParser
        .parseString(FlowsheetStudy
            .run(String.format(java.util.Locale.ROOT, HYDROGEN_BLEND, pentane, carbonDioxide) + fields + "}"))
        .getAsJsonObject();
  }

  /**
   * Finds the row of a method in the specification table.
   *
   * @param result product check
   * @param method measurement method
   * @return row of the table
   */
  private static JsonObject row(JsonObject result, String method) {
    for (JsonElement element : result.getAsJsonArray("specificationTable")) {
      if (method.equals(element.getAsJsonObject().get("method").getAsString())) {
        return element.getAsJsonObject();
      }
    }
    throw new IllegalArgumentException("No row for " + method);
  }

  /** NeqSim-Colab issue 940: a dew point that can not be calculated must not hide the other limits. */
  @Test
  void reportsTheOtherLimitsWhenOneIsNotCalculated() {
    JsonObject result = blendStudy(0.2, 1.4, "specification:{set:'easeeGasH',path:'feed'}");
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(52.2, row(result, "ISO6976_WI_MJ_m3_0_15").get("value").getAsDouble(), 0.3);
    assertEquals("pass", row(result, "CO2_molPct").get("result").getAsString());
    assertEquals("pass", row(result, "waterDew_C").get("result").getAsString());
    JsonObject dewPoint = row(result, "CCT_C");
    assertEquals("not calculated", dewPoint.get("result").getAsString());
    assertFalse(dewPoint.has("value") || dewPoint.has("margin"));
    assertEquals(-25.0, dewPoint.get("lowestPossibleValue").getAsDouble(), 2.0);
    assertTrue(dewPoint.get("note").getAsString().startsWith("CCT_C of feed could not be calculated"));
    assertFalse(result.has("onSpec"));
    assertEquals("not fully checked", result.get("specificationResult").getAsString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, result.getAsJsonArray("warnings").size());
  }

  /** One broken limit is enough to say that the product is off specification. */
  @Test
  void brokenLimitDecidesWhenAnotherIsNotCalculated() {
    JsonObject result = blendStudy(0.2, 3.5, "specification:{set:'easeeGasH',path:'feed'}");
    assertFalse(result.get("onSpec").getAsBoolean());
    assertEquals("fail", row(result, "CO2_molPct").get("result").getAsString());
    assertEquals("not calculated", row(result, "CCT_C").get("result").getAsString());

    // The cricondentherm is not known, but a dew point above the limit at one pressure proves that it is broken.
    result = blendStudy(1.5, 1.4, "constraints:[{path:'feed',method:'CCT_C',max:28,unit:'F'}]");
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertFalse(result.get("onSpec").getAsBoolean());
    assertEquals("fail", row(result, "CCT_C").get("result").getAsString());
    // Without the trace of water the envelope is completed, and gives the value that the estimate must stay below.
    String dryBlend = String.format(java.util.Locale.ROOT, HYDROGEN_BLEND, 1.5, 1.4).replace(",water:0.004", "");
    JsonObject dry = JsonParser
        .parseString(FlowsheetStudy.run(dryBlend + "constraints:[{path:'feed',method:'CCT_C',max:28,unit:'F'}]}"))
        .getAsJsonObject();
    double cricondentherm = row(dry, "CCT_C").get("value").getAsDouble();
    double lowestPossible = row(result, "CCT_C").get("lowestPossibleValue").getAsDouble();
    assertTrue(lowestPossible <= cricondentherm + 0.05, lowestPossible + " F against " + cricondentherm + " F");
    assertEquals(cricondentherm, lowestPossible, 1.0);
  }

  /** A check without any value is an error that names the property. A grid point needs every limit. */
  @Test
  void refusesWhenNoLimitIsCalculated() {
    JsonObject result = blendStudy(0.2, 1.4, "constraints:[{path:'feed',method:'CCT_C',max:-2}]");
    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.get("reason").getAsString().startsWith("CCT_C of feed could not be calculated"));
    assertFalse(result.has("onSpec") || result.has("specificationTable"));

    result = blendStudy(0.2, 1.4,
        "variables:[{path:'K.outletPressure',min:80,max:90,points:2}],"
            + "constraints:[{path:'feed',method:'CCT_C',max:-2},{path:'feed',method:'CO2_molPct',max:2.5}],"
            + "objective:[{path:'K',method:'shaftKW',weight:1}]");
    assertEquals("error", result.get("status").getAsString());
    assertFalse(result.has("best"));
    assertTrue(result.get("reason").getAsString().startsWith("CCT_C of feed could not be calculated"));
  }

  /** A property that is only read does not change the conclusion, and a dry gas has no water dew point. */
  @Test
  void missingReadbackDoesNotChangeTheConclusion() {
    JsonObject result = blendStudy(0.2, 1.4,
        "constraints:[{path:'feed',method:'CCT_C',readOnly:true},{path:'feed',method:'CO2_molPct',max:2.5}]");
    assertTrue(result.get("onSpec").getAsBoolean());
    assertFalse(result.has("qualityGate"));
    assertEquals("not calculated", row(result, "CCT_C").get("result").getAsString());

    result = separatorStudy("constraints:[{path:'S',method:'waterDew_C',pressureBara:70,max:-8},"
        + "{path:'S',method:'CO2_molPct',max:2.5}]");
    assertFalse(result.has("onSpec"));
    assertTrue(row(result, "waterDew_C").get("note").getAsString().contains("no water component"));
  }

  /** A dry-carrier cricondenbar cannot satisfy a limit on the wet product. */
  @Test
  void reducedCompositionCannotPassCricondenbarLimit() {
    JsonObject result = blendStudy(0.2, 1.4, "constraints:[{path:'feed',method:'CCB_bara',max:500}]");
    assertEquals("error", result.get("status").getAsString(), result.toString());
    assertTrue(result.get("reason").getAsString().contains("excludes aqueous components"));
    assertFalse(result.has("onSpec"));
  }

  /** The quality gate does not say passed for a product that is off specification. */
  @Test
  void offSpecificationProductGetsWarning() {
    JsonObject result = separatorStudy("constraints:[{path:'S',method:'CO2_molPct',max:1.0}]");
    assertEquals("off specification", result.get("specificationResult").getAsString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    result = separatorStudy("constraints:[{path:'S',method:'CO2_molPct',max:2.5}]");
    assertEquals("on specification", result.get("specificationResult").getAsString());
    assertFalse(result.has("qualityGate"));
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

  /** Oil with a true vapour pressure of 1.09 bara at 37.8 degrees Celsius. */
  private static final String OIL_MODEL = "{fluid:{model:'SRK',temperature:313.15,pressure:10,mixingRule:'classic',"
      + "components:{propane:0.05,'n-butane':0.10,'n-pentane':0.15,'n-heptane':0.30,nC10:0.40}},process:["
      + "{type:'Stream',name:'feed',properties:{flowRate:[100000,'kg/hr']}},"
      + "{type:'Heater',name:'H',inlet:'feed',properties:{outletTemperature:[40,'C']}},"
      + "{type:'ThrottlingValve',name:'valve',inlet:'H.outlet',properties:{outletPressure:[1.8,'bara']}},"
      + "{type:'Separator',name:'LP',inlet:'valve.outlet'}]}";
  private static final String TVP = "path:'LP',method:'TVP37_8Bara',outletIndex:1,";
  private static final String GRID = "variables:[{path:'H.outletTemperature',min:40,max:80,points:3}],"
      + "objective:[{path:'LP',method:'flowKgHr',outletIndex:1,weight:-1}]";

  /**
   * Runs a study on the common model.
   *
   * @param fields study fields after the model
   * @return study result
   */
  private static JsonObject run(String fields) {
    return JsonParser.parseString(FlowsheetStudy.run("{model:" + OIL_MODEL + "," + fields + "}")).getAsJsonObject();
  }

  /**
   * Runs a product check with one constraint on the oil.
   *
   * @param limit limit fields of the constraint
   * @return study result
   */
  private static JsonObject check(String limit) {
    return run("constraints:[{" + TVP + limit + "}]");
  }

  /**
   * Runs a study that must be refused.
   *
   * @param fields study fields after the model
   * @return message of the refusal
   */
  private static String refusal(String fields) {
    return assertThrows(IllegalArgumentException.class, () -> run(fields)).getMessage();
  }

  /**
   * Reads the only reading of a product check.
   *
   * @param result study result
   * @return reading
   */
  private static JsonObject reading(JsonObject result) {
    return result.getAsJsonArray("history").get(0).getAsJsonObject().getAsJsonArray("readings").get(0)
        .getAsJsonObject();
  }

  /**
   * The same limit gives the same answer in every pressure unit, with value and slack in that unit.
   *
   * @param limit limit that the oil breaks
   * @param unit unit of the limit
   * @param unitsPerBar size of one bar in the unit
   */
  @ParameterizedTest
  @CsvSource({"1.0, bara, 1.0", "100, kPa, 100", "14.5038, psia, 14.5038", "0.1, MPa, 0.1"})
  void convertsPressureLimits(double limit, String unit, double unitsPerBar) {
    JsonObject result = check("max:" + limit + ",unit:'" + unit + "'");
    assertEquals("success", result.get("status").getAsString());
    assertFalse(result.get("onSpec").getAsBoolean());
    JsonObject reading = reading(result);
    assertEquals(unit, reading.get("unit").getAsString());
    assertEquals(1.09 * unitsPerBar, reading.get("value").getAsDouble(), 0.001 * unitsPerBar);
    assertEquals(limit - reading.get("value").getAsDouble(), reading.get("maxSlack").getAsDouble(), 1e-9);
    assertEquals("success", check("max:" + 1.2 * limit + ",unit:'" + unit + "'").get("status").getAsString());
  }

  /** Gauge pressure and Fahrenheit have an offset, which a plain factor would miss. */
  @Test
  void convertsUnitsWithOffset() {
    assertEquals(1.09 - 1.01325, reading(check("max:0.1,unit:'barg'")).get("value").getAsDouble(), 0.001);
    JsonObject spec = JsonParser.parseString("{method:'dischargeC',unit:'F'}").getAsJsonObject();
    assertEquals(212.0, FlowsheetStudyRequest.toReportedUnit(spec, 100.0), 1e-9);
    spec = JsonParser.parseString("{method:'shaftKW',unit:'MW'}").getAsJsonObject();
    assertEquals(1.5, FlowsheetStudyRequest.toReportedUnit(spec, 1500.0), 1e-12);
  }

  /** Without a unit the limit is in the unit of the method, which the reading shows. */
  @Test
  void showsUnitOfMethod() {
    JsonObject reading = reading(check("max:1.0"));
    assertEquals("bara", reading.get("unit").getAsString());
    assertEquals(-0.09, reading.get("maxSlack").getAsDouble(), 0.001);
  }

  /**
   * A misspelled limit stops both the product check and the optimization.
   *
   * @param limit limit that is not understood
   */
  @ParameterizedTest
  @ValueSource(strings = {"maximum:1.0", "Max:1.0", "mxx:1.0", "max:1.2,maxValue:1.0"})
  void refusesMisspelledLimit(String limit) {
    String constraint = "constraints:[{" + TVP + limit + "}]";
    for (String fields : new String[] {constraint, constraint + "," + GRID}) {
      String message = refusal(fields);
      assertTrue(message.contains("constraints[0] (LP)"), message);
      assertTrue(message.contains("Did you mean 'max'?"), message);
    }
  }

  /**
   * A constraint must have a limit that can be used.
   *
   * @param limit limit fields
   * @param expected part of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"limit:1.0|Unknown field 'limit'", "unit:'bara'|Give min or max",
      "readOnly:false|Give min or max", "readOnly:'yes'|must be true or false", "readOnly:true,max:1|Use either",
      "max:'1.0'|must be a finite number", "max:null|must be a finite number", "min:2,max:1|min 2 is above max 1",
      "max:1,unit:'C'|can not be used with method TVP37_8Bara", "max:1,unit:'mbar'|which gives bara",
      "max:1,unit:5|unit must be a text", "max:1,pressureBara:50|no effect"})
  void refusesUnusableLimit(String limit, String expected) {
    String message = refusal("constraints:[{" + TVP + limit + "}]");
    assertTrue(message.contains(expected), message);
  }

  /**
   * Other parts of the request are checked in the same way.
   *
   * @param fields study fields
   * @param expected part of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "constraint:[{path:'LP',method:'TVP37_8Bara',max:1}]|Did you mean 'constraints'?",
      "constraints:{path:'LP',method:'TVP37_8Bara',max:1}|must be a list", "constraints:[1]|must be an object",
      "constraints:[{method:'TVP37_8Bara',max:1}]|path must be a text",
      "constraints:[{path:'LP',method:'TVP',max:1}]|Unknown method 'TVP'",
      "constraints:[{path:'LP.gasOutStream.pressure',max:1}]|variable path with a unit",
      "constraints:[{path:'LP',method:'HCdew_C',max:1}]|pressureBara must be a finite number",
      "constraints:[{path:'LP',method:'flowKgHr',max:1,unit:'t/hr'}]|which gives kg/hr",
      "constraints:[{path:'H',method:'pressureRatio',max:4,unit:'bar'}]|a ratio without unit",
      "constraints:[{path:'LP',method:'flowKgHr',max:1,outletIndex:-1}]|outletIndex must be"})
  void refusesOtherMistakes(String fields, String expected) {
    String message = refusal(fields);
    assertTrue(message.contains(expected), message);
  }

  /** Objective terms and variables must not have a scale that would be ignored. */
  @Test
  void refusesUnclearObjectiveAndBounds() {
    String term = "weight:-1";
    assertTrue(refusal(GRID.replace(term, "wieght:-1")).contains("Did you mean 'weight'?"));
    assertTrue(refusal(GRID.replace(term, "weight:-1,priceKey:'oil'")).contains("either weight or priceKey"));
    assertTrue(refusal("objective:[{path:'H',method:'dutyKW',unit:'MW',weight:1}]").contains("Use kW"));
    assertTrue(refusal(GRID.replace("points:3", "points:3,unit:'K'")).contains("not \"K\""));
    assertTrue(refusal(GRID.replace("points:3", "point:3")).contains("Did you mean 'points'?"));
    assertEquals("success", run(GRID.replace("points:3", "points:3,unit:'C'")).get("status").getAsString());
  }

  /** The optimization follows a limit in kPa, and picks the coolest allowed heater setting. */
  @Test
  void optimizesWithConvertedLimit() {
    for (String limit : new String[] {"max:1.07", "max:107,unit:'kPa'"}) {
      JsonObject result = run(GRID + ",constraints:[{" + TVP + limit + "}]");
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertEquals(60.0, result.getAsJsonObject("best").getAsJsonObject("settings")
          .getAsJsonArray("H.outletTemperature").get(0).getAsDouble(), result.toString());
    }
  }

  /** A study without a feasible point tells which limit failed and how close it came. */
  @Test
  void summarizesFailedLimits() {
    JsonObject result = run(
        GRID + ",constraints:[{" + TVP + "max:0.01},{path:'LP',method:'flowKgHr',outletIndex:1,min:1}]");
    assertEquals("No feasible evaluated point", result.get("error").getAsString());
    JsonObject vapourPressure = result.getAsJsonArray("constraintSummary").get(0).getAsJsonObject();
    assertEquals(3, vapourPressure.get("evaluatedTrials").getAsInt());
    assertEquals(3, vapourPressure.get("failedTrials").getAsInt());
    double lowest = Double.POSITIVE_INFINITY;
    for (int i = 0; i < 3; i++) {
      lowest = Math.min(lowest, result.getAsJsonArray("history").get(i).getAsJsonObject().getAsJsonArray("readings")
          .get(0).getAsJsonObject().get("value").getAsDouble());
    }
    assertEquals(lowest, vapourPressure.get("closestValue").getAsDouble());
    assertEquals(0, result.getAsJsonArray("constraintSummary").get(1).getAsJsonObject().get("failedTrials").getAsInt());
  }

  /** Reading a value without a limit is possible, but only when asked for, and it is not presented as a check. */
  @Test
  void readsWithoutLimit() {
    JsonObject result = check("readOnly:true,name:'Oil TVP'");
    assertEquals("success", result.get("status").getAsString());
    assertEquals(1.09, reading(result).get("value").getAsDouble(), 0.001);
    assertTrue(result.get("warning").getAsString().contains("No limit was given"));
    assertFalse(check("max:2").has("warning"));
  }

  /** Colab 949: a whole-stream gas-containing pressure must not certify a liquid product. */
  @Test
  void wholeStreamVapourPressureIsScreeningOnly() {
    String live = "{model:{fluid:{model:'CPA',temperature:293.15,pressure:50,mixingRule:10,"
        + "components:{nitrogen:0.006,CO2:0.015,methane:0.330,ethane:0.055,propane:0.040,'i-butane':0.010,"
        + "'n-butane':0.022,'i-pentane':0.011,'n-pentane':0.014,'n-hexane':0.020,'n-heptane':0.025,"
        + "'n-octane':0.030,'n-decane':0.040,nC12:0.050}},process:[{type:'Stream',name:'feed',"
        + "properties:{flowRate:[100000,'kg/hr']}}]},";
    for (double max : new double[] {0.7, 1000}) {
      JsonObject result = JsonParser
          .parseString(FlowsheetStudy.run(live + "constraints:[{path:'feed',method:'VPCR4_37_8Bara',max:" + max
              + "},{path:'feed',method:'TVP37_8Bara',readOnly:true},{path:'feed',method:'CO2_molPct',max:100}]}"))
          .getAsJsonObject();
      assertEquals("success", result.get("status").getAsString(), result.toString());
      assertEquals("not fully checked", result.get("specificationResult").getAsString(), result.toString());
      assertFalse(result.has("onSpec") || result.has("best"), result.toString());
      assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
      JsonObject rvp = row(result, "VPCR4_37_8Bara");
      assertEquals("screening only", rvp.get("result").getAsString());
      assertEquals(2, rvp.get("sourcePhaseCount").getAsInt());
      assertTrue(rvp.get("sourceHasGas").getAsBoolean());
      assertTrue(rvp.get("sampleBasisWarning").getAsString().contains("separated liquid"));
      assertTrue(rvp.get("value").getAsDouble() > 10);
      assertFalse(rvp.has("margin"));
      JsonObject tvp = row(result, "TVP37_8Bara");
      assertEquals("screening only", tvp.get("result").getAsString());
      assertTrue(tvp.get("value").getAsDouble() > rvp.get("value").getAsDouble());
      assertEquals("pass", row(result, "CO2_molPct").get("result").getAsString());
      assertTrue(result.getAsJsonArray("warnings").size() >= 2);
    }
    JsonObject otherBroken = JsonParser.parseString(FlowsheetStudy.run(live
        + "constraints:[{path:'feed',method:'VPCR4_37_8Bara',max:1000}," + "{path:'feed',method:'CO2_molPct',max:0}]}"))
        .getAsJsonObject();
    assertEquals("off specification", otherBroken.get("specificationResult").getAsString());
    assertFalse(otherBroken.get("onSpec").getAsBoolean());
    JsonObject readOnly = JsonParser
        .parseString(FlowsheetStudy.run(live + "constraints:[{path:'feed',method:'VPCR4_37_8Bara',readOnly:true}]}"))
        .getAsJsonObject();
    assertEquals("success", readOnly.get("status").getAsString());
    assertFalse(readOnly.has("onSpec"));
    assertEquals("warning", readOnly.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject envelope = JsonParser
        .parseString(new neqsim.mcp.server.NeqSimTools()
            .checkProductSpecs(live + "constraints:[{path:'feed',method:'VPCR4_37_8Bara',max:1000}]}"))
        .getAsJsonObject();
    assertEquals("success", envelope.get("status").getAsString(), envelope.toString());
    assertEquals("warning", envelope.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject data = envelope.getAsJsonObject("data");
    assertEquals("not fully checked", data.get("specificationResult").getAsString(), envelope.toString());
    assertFalse(data.has("onSpec"));
    assertEquals("screening only", row(data, "VPCR4_37_8Bara").get("result").getAsString());
  }

  /** The separated liquid path still checks its limit and records a real source phase basis. */
  @Test
  void separatedLiquidVapourPressureStillChecked() {
    JsonObject result = check("max:2");
    assertEquals("success", result.get("status").getAsString());
    assertTrue(result.get("onSpec").getAsBoolean());
    JsonObject tvp = row(result, "TVP37_8Bara");
    assertEquals("pass", tvp.get("result").getAsString());
    assertEquals(1, tvp.get("sourcePhaseCount").getAsInt());
    assertFalse(tvp.get("sourceHasGas").getAsBoolean());
    assertFalse(tvp.has("sampleBasisWarning"));
    assertEquals(1.09, tvp.get("value").getAsDouble(), 0.001);
  }

  /** The published schema names the same fields as the check. */
  @Test
  void schemaListsAllowedFields() {
    JsonObject schema = JsonParser.parseString(SchemaCatalog.getSchema("run_optimization", "input")).getAsJsonObject();
    JsonObject study = schema.getAsJsonObject("properties").getAsJsonObject("studyJson");
    assertFalse(study.get("additionalProperties").getAsBoolean());
    for (String collection : new String[] {"variables", "constraints", "objective"}) {
      JsonObject item = study.getAsJsonObject("properties").getAsJsonObject(collection).getAsJsonObject("items");
      assertFalse(item.get("additionalProperties").getAsBoolean());
      String message = refusal(collection + ":[{zzzzzzzz:1}]");
      String[] allowed = message.substring(message.indexOf("Allowed fields: ") + 16).split(", ");
      assertEquals(new java.util.TreeSet<String>(java.util.Arrays.asList(allowed)),
          new java.util.TreeSet<String>(item.getAsJsonObject("properties").keySet()));
    }
  }

  /**
   * Checks that the characterization input is used as written, or refused with a message that names the problem.
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  @Nested
  class FluidCharacterizationInput {
    /** Invented near-critical oil. */
    private static final String OIL = "{componentsMolPct:{nitrogen:0.45,CO2:1.20,methane:52.10,ethane:8.40,propane:5.60,"
        + "'i-butane':1.10,'n-butane':2.40,'i-pentane':0.95,'n-pentane':1.25},"
        + "tbp:[{name:'C6',molPct:1.70,gMol:84,densityGcm3:0.685},{name:'C7',molPct:2.60,gMol:96,densityGcm3:0.722},"
        + "{name:'C8',molPct:2.45,gMol:107,densityGcm3:0.745},{name:'C9',molPct:1.80,gMol:121,densityGcm3:0.764}],"
        + "plus:{name:'C10+',molPct:18,gMol:255,densityGcm3:0.862},temperatureC:95,eos:'PR',groups:12}";
    /** Number of measured components and cuts in the oil. */
    private static final int MEASURED = 13;

    /**
     * Creates the oil with some changed fields.
     *
     * @param changes fields that replace those of the oil
     * @return laboratory data
     */
    private static JsonObject oil(String changes) {
      JsonObject input = JsonParser.parseString(OIL).getAsJsonObject();
      merge(input, JsonParser.parseString(changes).getAsJsonObject());
      return input;
    }

    /**
     * Replaces fields. An object is merged field by field.
     *
     * @param target record to change
     * @param changes new fields
     */
    private static void merge(JsonObject target, JsonObject changes) {
      for (String field : changes.keySet()) {
        JsonElement value = changes.get(field);
        if (value.isJsonObject() && target.has(field) && target.get(field).isJsonObject()) {
          merge(target.getAsJsonObject(field), value.getAsJsonObject());
        } else {
          target.add(field, value);
        }
      }
    }

    /**
     * Characterizes the oil with some changed fields.
     *
     * @param changes fields that replace those of the oil
     * @return reply of the runner
     * @throws Exception if the characterization fails
     */
    private static JsonObject run(String changes) throws Exception {
      return JsonParser.parseString(FluidCharacterizationRunner.run(oil(changes).toString())).getAsJsonObject();
    }

    /**
     * Requires that an input is refused.
     *
     * @param input laboratory data
     * @return message to the user
     */
    private static String refusal(JsonObject input) {
      return assertThrows(IllegalArgumentException.class, () -> FluidCharacterizationRunner.run(input.toString()))
          .getMessage();
    }

    /**
     * The checks must not change an ordinary oil.
     *
     * @throws Exception if the characterization fails
     */
    @Test
    void ordinaryOilIsUnchanged() throws Exception {
      JsonObject reply = run("{}");
      assertEquals(269.97, reply.getAsJsonObject("after").get("pbBara").getAsDouble(), 0.01);
      assertEquals(258.88, reply.getAsJsonObject("after").get("gor").getAsDouble(), 0.01);
      assertFalse(reply.has("qualityGate"));
      assertEquals(1, reply.getAsJsonArray("warnings").size());
    }

    /**
     * Every group count in the stated range gives that number of groups.
     *
     * @param groups requested group count
     * @param bubblePoint expected bubble point in bara
     * @throws Exception if the characterization fails
     */
    @ParameterizedTest
    @CsvSource({"1,254.15", "2,269.20", "3,271.20", "40,269.24"})
    void groupCountIsUsedAsWritten(int groups, double bubblePoint) throws Exception {
      JsonObject reply = run("{groups:" + groups + "}");
      assertEquals(MEASURED + groups, reply.getAsJsonObject("characterizedComponents").size());
      assertEquals(bubblePoint, reply.getAsJsonObject("after").get("pbBara").getAsDouble(), 0.01);
      assertEquals(groups == 1, reply.getAsJsonArray("warnings").toString().contains("coarse split"));
    }

    /**
     * A group count outside the range, or not a whole number, is refused by name.
     *
     * @param groups requested group count
     */
    @ParameterizedTest
    @ValueSource(strings = {"0", "41", "2.5", "'12'", "null"})
    void impossibleGroupCountIsRefused(String groups) {
      assertTrue(refusal(oil("{groups:" + groups + "}")).contains("groups"));
    }

    /**
     * A density that no hydrocarbon of this molar mass has is refused for the plus fraction and for a TBP cut.
     *
     * @param density density in g/cm3
     */
    @ParameterizedTest
    @ValueSource(doubles = {0.50, 1.60, 862.0})
    void impossibleDensityIsRefused(double density) {
      String message = refusal(oil("{plus:{densityGcm3:" + density + "}}"));
      assertTrue(message.contains("densityGcm3") && message.contains("0.69 and 1.29"), message);
      assertEquals(density > 100, message.contains("kg/m3"));

      JsonObject input = oil("{}");
      input.getAsJsonArray("tbp").get(1).getAsJsonObject().addProperty("densityGcm3", density);
      assertTrue(refusal(input).contains("C7"));
    }

    /**
     * A possible but unusual density gives the result with a warning.
     *
     * @param density density in g/cm3
     * @throws Exception if the characterization fails
     */
    @ParameterizedTest
    @ValueSource(doubles = {0.72, 1.05})
    void unusualDensityGivesWarning(double density) throws Exception {
      JsonObject reply = run("{plus:{densityGcm3:" + density + "}}");
      assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
      assertTrue(reply.getAsJsonArray("warnings").toString().contains("Watson factor"));
    }

    /**
     * Pure hydrocarbons at both ends of the range must be possible: naphthalene, benzene, n-hexane and n-octacosane.
     */
    @Test
    void watsonFactorOfPureHydrocarbons() {
      assertEquals(9.3, CharacterizationRequest.watsonFactor(128.17, 1.0275), 0.05);
      assertEquals(9.8, CharacterizationRequest.watsonFactor(78.11, 0.886), 0.05);
      assertEquals(12.7, CharacterizationRequest.watsonFactor(86.18, 0.664), 0.05);
      assertEquals(13.7, CharacterizationRequest.watsonFactor(394.77, 0.7976), 0.05);
    }

    /** An unknown field is refused at every level, with the field that was probably meant. */
    @Test
    void unknownFieldsAreRefused() {
      assertTrue(refusal(oil("{plusModel:'Whitson'}")).contains("Unknown field 'plusModel'"));
      assertTrue(refusal(oil("{groupss:12}")).contains("Did you mean 'groups'"));
      assertTrue(refusal(oil("{plus:{density:0.9}}")).contains("Unknown field 'density' in plus"));
      assertTrue(refusal(oil("{lab:{pbbara:270}}")).contains("Did you mean 'pbBara'"));
      assertTrue(refusal(oil("{fit:{minMass:200}}")).contains("Unknown field 'minMass' in fit"));
      assertTrue(refusal(oil("{flashLabMolPct:{oil:{}}}")).contains("Unknown field 'oil'"));
    }

    /** A missing or unusable field is named. */
    @Test
    void missingFieldsAreNamed() {
      for (String field : new String[] {"componentsMolPct", "plus", "groups", "eos", "temperatureC"}) {
        JsonObject input = oil("{}");
        input.remove(field);
        assertTrue(refusal(input).contains(field), field);
      }
      assertTrue(refusal(oil("{eos:'CPA'}")).contains("PR or SRK"));
      assertTrue(refusal(oil("{tbp:{name:'C6'}}")).contains("tbp"));
      assertTrue(refusal(oil("{plus:{name:'heavy'}}")).contains("C7+ or C10+"));
      assertTrue(refusal(oil("{plus:{gMol:-255}}")).contains("gMol of C10+ must be positive"));
    }

    /** A plus fraction that can not be split is refused with the reason. */
    @Test
    void plusFractionThatCanNotBeSplitIsRefused() {
      assertTrue(refusal(oil("{plus:{gMol:120}}")).contains("too low for C10+"));
      assertTrue(refusal(oil("{plus:{gMol:700,densityGcm3:0.95}}")).contains("605"));
      assertTrue(
          refusal(oil("{plus:{name:'C50+',gMol:600,densityGcm3:0.95},groups:35}")).contains("30 carbon numbers"));
      // The group boundaries follow equal mass, so a flat distribution can run out of carbon numbers.
      assertTrue(refusal(oil("{plus:{gMol:600,densityGcm3:0.95},groups:40}")).contains("gave 38 groups"));
    }

    /** The total is reported when it is wrong. */
    @Test
    void wrongTotalIsRefused() {
      String message = refusal(oil("{componentsMolPct:{methane:46.10}}"));
      assertTrue(message.contains("100 mol%") && message.contains("94.000"), message);
    }
  }
}
