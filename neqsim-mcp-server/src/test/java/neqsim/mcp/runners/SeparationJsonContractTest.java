package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.util.AntiSurgeCalculator;
import neqsim.process.equipment.valve.SafetyReliefValve;

/**
 * Exercises JSON port balances, protective actions and relief bindings through public runners.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SeparationJsonContractTest {
  /** Small feed and valve topology for transient and relief cases. */
  private static final String PROCESS = "{'fluid':{'model':'SRK','temperature':300,'pressure':60,"
      + "'components':{'methane':0.9,'nC10':0.1}},'process':[{'type':'Stream','name':'feed',"
      + "'properties':{'flowRate':[1000,'kg/hr']}},{'type':'ESDValve','name':'XV','inlet':'feed',"
      + "'properties':{'strokeTime':2,'outletPressure':50}},{'type':'Separator','name':'V','inlet':'XV.outlet',"
      + "'properties':{'internalDiameter':2,'separatorLength':4}}]}";

  /**
   * Runs a full train with stabiliser overhead and two recycle loops. Internal gas appears only once in the balance.
   *
   * @throws Exception if the example cannot be read
   */
  @Test
  void threeStageFacilityClosesWithRecycledStabiliserOverhead() throws Exception {
    String example = new String(Files.readAllBytes(Paths.get("examples/process-json/three-stage-recompression.json")),
        StandardCharsets.UTF_8);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(example)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonObject operating = response.getAsJsonObject("data").getAsJsonObject("operatingReport");
    JsonObject streams = operating.getAsJsonObject("streams");
    String[] products = {"Stabiliser flash.liquidOut", "LP KO.liquidOut", "IP KO.liquidOut", "Export.outlet"};
    double total = 0;
    for (String product : products) {
      total += streams.getAsJsonObject(product).get("massFlow_kg_h").getAsDouble();
    }
    assertEquals(50000.0, total, 0.5);
    JsonObject feed = streams.getAsJsonObject("Feed");
    for (String component : feed.getAsJsonObject("moleFractions").keySet()) {
      double inlet = feed.get("molarFlow_mol_s").getAsDouble()
          * feed.getAsJsonObject("moleFractions").get(component).getAsDouble();
      double outlet = 0;
      for (String product : products) {
        JsonObject row = streams.getAsJsonObject(product);
        outlet += row.get("molarFlow_mol_s").getAsDouble()
            * row.getAsJsonObject("moleFractions").get(component).getAsDouble();
      }
      assertEquals(inlet, outlet, 1e-5 * inlet, component);
    }
    assertTrue(streams.getAsJsonObject("LP recycle.outlet").get("massFlow_kg_h").getAsDouble() > 0);
    assertTrue(streams.getAsJsonObject("Stabiliser flash.gasOut").get("massFlow_kg_h").getAsDouble() > 0);
    assertEquals(2, streams.getAsJsonObject("Feed").getAsJsonArray("phases").size());
    assertEquals(0.66, streams.getAsJsonObject("Feed").getAsJsonObject("moleFractions").get("methane").getAsDouble(),
        1e-9);
    JsonObject equipment = operating.getAsJsonObject("equipment");
    assertTrue(equipment.getAsJsonObject("IP aftercooler").get("duty_kW").getAsDouble() < 0);
    assertEquals(6.0, equipment.getAsJsonObject("HP").get("length_m").getAsDouble(), 1e-10);
    assertTrue(equipment.getAsJsonObject("IP compressor").get("chartActive").getAsBoolean());
  }

  /** Checks that the demand latches on the sampled ramp and the final element takes its configured stroke time. */
  @Test
  void scheduledPressureTripsPhysicalValve() {
    JsonObject request = JsonParser.parseString("{'duration_seconds':4.5,'timeStep_seconds':1,"
        + "'boundarySchedule':{'stream':'feed','time_seconds':[0,2,4],'pressure_bara':[60,64,60],"
        + "'massFlow_kg_h':[1000,800,1000]}}").getAsJsonObject();
    JsonObject process = JsonParser.parseString(PROCESS).getAsJsonObject();
    process.add("highPressureTrip", JsonParser.parseString("{'stream':'feed','setpoint_bara':63,'esdValve':'XV'}"));
    request.add("processJson", process);
    JsonObject response = JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonObject data = response.getAsJsonObject("data");
    JsonObject trip = data.getAsJsonObject("highPressureTrip");
    assertEquals(2, trip.get("tripTime_seconds").getAsDouble());
    JsonArray opening = trip.getAsJsonArray("opening_percent");
    assertTrue(opening.get(3).getAsDouble() > 0 && opening.get(3).getAsDouble() < opening.get(2).getAsDouble());
    assertEquals(0, opening.get(4).getAsDouble(), 1e-9);
    assertEquals(0, opening.get(5).getAsDouble(), 1e-9);
    assertEquals(4.5, data.getAsJsonArray("time_seconds").get(5).getAsDouble());
    assertEquals(900, data.getAsJsonObject("boundarySchedule").getAsJsonArray("massFlow_kg_h").get(1).getAsDouble(),
        1e-6);
  }

  /** Geometry and gas load must come from the selected vessel and phase outlet. */
  @Test
  void reliefScreeningsUseFinalStreamAndGeometry() {
    JsonObject request = JsonParser.parseString(PROCESS).getAsJsonObject();
    request.addProperty("includeOperatingReport", true);
    request.add("reliefCases", JsonParser.parseString("[{'case':'fireHeatInput','vessel':'V'},"
        + "{'case':'gas','loadStream':'V.gasOut','temperature_K':320,'setPressure_bara':70}]"));
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonObject operating = response.getAsJsonObject("operatingReport");
    JsonArray cases = response.getAsJsonArray("reliefCases");
    assertEquals(operating.getAsJsonObject("equipment").getAsJsonObject("V").get("wettedArea_m2"),
        cases.get(0).getAsJsonObject().getAsJsonObject("fireHeatInput").get("wettedArea_m2"));
    double gasFlow = operating.getAsJsonObject("streams").getAsJsonObject("V.gasOut").get("massFlow_kg_h")
        .getAsDouble();
    assertEquals(gasFlow / 3600,
        cases.get(1).getAsJsonObject().getAsJsonObject("sizingInput").get("massFlowRate_kg_s").getAsDouble(), 1e-9);
    request.getAsJsonArray("reliefCases").get(1).getAsJsonObject().addProperty("loadStream", "V.liquidOut");
    assertEquals("error",
        JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject().get("status").getAsString());
  }

  /** A relief load above the largest orifice must be visible at the top of the process reply. */
  @Test
  void largeReliefLoadGivesProcessWarning() {
    JsonObject request = JsonParser.parseString(PROCESS.replace("[1000,'kg/hr']", "[5000000,'kg/hr']"))
        .getAsJsonObject();
    request.add("reliefCases",
        JsonParser.parseString("[{'case':'gas','loadStream':'V.gasOut','temperature_K':320,'setPressure_bara':70}]"));
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonObject sizing = response.getAsJsonArray("reliefCases").get(0).getAsJsonObject().getAsJsonObject("sizing");
    assertTrue(sizing.get("numberOfValves").getAsInt() > 1, sizing::toString);
    assertTrue(response.getAsJsonArray("warnings").toString().contains("Relief case V.gasOut: One valve"),
        () -> response.get("warnings").toString());
  }

  /**
   * Exercises changing inventories, explicit level controllers, recycles and a shutdown on the same train.
   *
   * @throws Exception if the example cannot be read
   */
  @Tag("slow")
  @Test
  void transientThreeStageTrainRunsDeclaredPhilosophy() throws Exception {
    JsonObject process = JsonParser
        .parseString(new String(Files.readAllBytes(Paths.get("examples/process-json/three-stage-recompression.json")),
            StandardCharsets.UTF_8))
        .getAsJsonObject();
    JsonObject input = JsonParser.parseString("{'duration_seconds':5,'timeStep_seconds':0.5,"
        + "'boundarySchedule':{'stream':'Feed','time_seconds':[0,3],'pressure_bara':[60,65],'massFlow_kg_h':[50000,51000]}}")
        .getAsJsonObject();
    input.add("processJson", process);
    JsonObject response = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonObject data = response.getAsJsonObject("data");
    JsonArray levels = data.getAsJsonObject("transmitters").getAsJsonObject("LIC-HP-PV").getAsJsonArray("values");
    assertNotEquals(levels.get(0), levels.get(5));
    assertEquals(11, data.getAsJsonObject("controllerOutput").getAsJsonArray("LIC-HP").size());
    JsonArray margin = data.getAsJsonObject("transmitters").getAsJsonObject("ASC-LP-PV").getAsJsonArray("values");
    JsonArray output = data.getAsJsonObject("controllerOutput").getAsJsonArray("ASC-LP");
    assertTrue(margin.get(1).getAsDouble() > 0.1);
    assertTrue(output.get(4).getAsDouble() < output.get(1).getAsDouble(), "Valve closes with margin above target");
    assertEquals(11, data.getAsJsonObject("equipmentHistory").getAsJsonArray("LP recycle valve").size());
    assertEquals(2, data.getAsJsonObject("highPressureTrip").get("tripTime_seconds").getAsDouble());
    assertEquals(0, data.getAsJsonObject("highPressureTrip").getAsJsonArray("opening_percent").get(8).getAsDouble(),
        1e-8);
    process.getAsJsonObject("controlPhilosophy").getAsJsonArray("loops").get(2).getAsJsonObject()
        .addProperty("setpoint", 0.55);
    JsonObject lowMargin = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", lowMargin.get("status").getAsString(), () -> lowMargin.get("errors").toString());
    JsonArray openingCommand = lowMargin.getAsJsonObject("data").getAsJsonObject("controllerOutput")
        .getAsJsonArray("ASC-LP");
    assertTrue(openingCommand.get(4).getAsDouble() > openingCommand.get(1).getAsDouble(),
        "Valve opens with margin below target");
  }

  /** Two independent high-high indications latch the native HIPPS. A single vote does not trip. */
  @Test
  void votedProtectionUsesIndependentTransmitterThresholds() {
    JsonObject process = JsonParser
        .parseString(PROCESS.replace("ESDValve", "HIPPSValve").replace("strokeTime", "closureTime")).getAsJsonObject();
    JsonObject philosophy = JsonParser.parseString("{'pressureProtection':[{'valve':'XV','voting':'TWO_OUT_OF_THREE',"
        + "'sensors':[{'tag':'PT-A','stream':'feed','highHigh_bara':61},{'tag':'PT-B','stream':'feed','highHigh_bara':63},"
        + "{'tag':'PT-C','stream':'feed','highHigh_bara':90}]}]}").getAsJsonObject();
    process.add("controlPhilosophy", philosophy);
    JsonObject request = JsonParser.parseString("{'duration_seconds':8,'timeStep_seconds':1,'boundarySchedule':"
        + "{'stream':'feed','time_seconds':[0,4,6],'pressure_bara':[60,64,60]}}").getAsJsonObject();
    request.add("processJson", process);
    JsonObject response = JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    JsonArray history = response.getAsJsonObject("data").getAsJsonObject("equipmentHistory").getAsJsonArray("XV");
    assertFalse(history.get(3).getAsJsonObject().get("tripped").getAsBoolean());
    assertTrue(history.get(8).getAsJsonObject().get("tripped").getAsBoolean());
    philosophy.getAsJsonArray("pressureProtection").get(0).getAsJsonObject().getAsJsonArray("sensors").remove(2);
    assertEquals("error",
        JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject().get("status").getAsString());
  }

  /**
   * An open anti-surge valve with no flow must not silently pass, even without equipment histories.
   *
   * @throws Exception if the example cannot be read
   */
  @Test
  void zeroRecycleBranchReportsMissingAuthority() throws Exception {
    JsonObject process = JsonParser
        .parseString(new String(Files.readAllBytes(Paths.get("examples/process-json/three-stage-recompression.json")),
            StandardCharsets.UTF_8))
        .getAsJsonObject();
    for (com.google.gson.JsonElement element : process.getAsJsonArray("process")) {
      JsonObject unit = element.getAsJsonObject();
      if ("LP split".equals(unit.get("name").getAsString())) {
        unit.getAsJsonObject("properties").add("splitFactors", JsonParser.parseString("[1,0]"));
      }
    }
    process.getAsJsonObject("controlPhilosophy").remove("recordEquipment");
    JsonObject input = JsonParser.parseString("{'duration_seconds':2,'timeStep_seconds':0.5}").getAsJsonObject();
    input.add("processJson", process);
    JsonObject response = JsonParser.parseString(DynamicRunner.run(input.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    assertTrue(response.getAsJsonArray("warnings").toString().contains("ASC-LP"));
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** Verifies that explicit manual output reaches the control valve and safety devices keep separate authority. */
  @Test
  void manualValveOutputAndProtectiveActuatorOwnership() {
    JsonObject process = JsonParser
        .parseString(PROCESS.replace("ESDValve", "ThrottlingValve").replace("'strokeTime':2,", "")).getAsJsonObject();
    process.add("controlPhilosophy",
        JsonParser.parseString("{'loops':[{'tag':'FIC','actuator':'XV',"
            + "'measurement':'massFlow_kg_h','source':'feed','setpoint':1000,'kp':1,'ti_seconds':30,"
            + "'reverseActing':true,'mode':'MANUAL','manualOutput':42}]}"));
    JsonObject request = JsonParser.parseString("{'duration_seconds':2,'timeStep_seconds':1}").getAsJsonObject();
    request.add("processJson", process);
    JsonObject response = JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), () -> response.get("errors").toString());
    assertEquals(42, response.getAsJsonObject("data").getAsJsonObject("controllerOutput").getAsJsonArray("FIC").get(2)
        .getAsDouble());
    process.getAsJsonArray("process").get(1).getAsJsonObject().addProperty("type", "ESDValve");
    assertEquals("error",
        JsonParser.parseString(DynamicRunner.run(request.toString())).getAsJsonObject().get("status").getAsString());
  }

  /**
   * Checks typed protection settings and typed anti-surge calculator wiring across JSON replay.
   *
   * @throws Exception if the example cannot be read
   */
  @Test
  void protectionAndAntiSurgeEquipmentRoundTrip() throws Exception {
    JsonObject process = JsonParser
        .parseString(new String(Files.readAllBytes(Paths.get("examples/process-json/three-stage-recompression.json")),
            StandardCharsets.UTF_8))
        .getAsJsonObject();
    JsonArray units = process.getAsJsonArray("process");
    units.add(JsonParser.parseString("{'type':'SafetyReliefValve','name':'PSV','inlet':'HP.gasOut',"
        + "'properties':{'setPressureBar':72,'valveType':'BALANCED_BELLOWS'}}"));
    JsonObject calculator = JsonParser
        .parseString("{'type':'Calculator','name':'AS-1','properties':"
            + "{'calculationType':'antiSurge','calculatorInputs':['LP compressor'],'calculatorOutput':'LP split'}}")
        .getAsJsonObject();
    units.add(calculator);
    JsonProcessBuilder builder = new JsonProcessBuilder();
    SimulationResult initial = builder.buildFromJsonObject(process);
    assertTrue(initial.isSuccess(), () -> initial.getErrors().toString());
    SimulationResult replay = builder.build(new JsonProcessExporter().toJson(initial.getProcessSystem()));
    assertTrue(replay.isSuccess(), () -> replay.getErrors().toString());
    SafetyReliefValve psv = (SafetyReliefValve) replay.getProcessSystem().getUnit("PSV");
    assertEquals(72, psv.getSetPressureBar());
    assertEquals(SafetyReliefValve.ValveType.BALANCED_BELLOWS, psv.getValveType());
    AntiSurgeCalculator asc = (AntiSurgeCalculator) replay.getProcessSystem().getUnit("AS-1");
    assertEquals(replay.getProcessSystem().getUnit("LP split"), asc.getOutputVariable());
    calculator.getAsJsonObject("properties").addProperty("calculatorOutput", "PSV");
    assertFalse(builder.buildFromJsonObject(process).isSuccess());
  }

  /** Builds every type advertised by the process schema with its required construction context. */
  @Test
  void allAdvertisedEquipmentCanBeDeclaredInJson() {
    JsonObject base = JsonParser.parseString(PROCESS).getAsJsonObject();
    JsonObject feed = base.getAsJsonArray("process").get(0).getAsJsonObject();
    JsonObject fluids = new JsonObject();
    fluids.add("target", base.get("fluid"));
    base.add("fluids", fluids);
    base.addProperty("autoRun", false);
    for (String type : EquipmentFactory.getSupportedEquipmentTypes()) {
      JsonArray units = new JsonArray();
      units.add(feed);
      JsonObject unit = new JsonObject();
      unit.addProperty("type", type);
      unit.addProperty("name", "test unit");
      if (EquipmentFactory.createEquipment("construction context", type) instanceof Mixer) {
        unit.add("inlets", JsonParser.parseString("['feed']"));
      } else if ("StreamTransition".equals(type)) {
        unit.addProperty("fluidRef", "target");
        unit.addProperty("inlet", "feed");
      } else if ("AntiSurgeCalculator".equals(type)) {
        units.add(JsonParser.parseString("{'type':'Compressor','name':'K','inlet':'feed'}"));
        units.add(JsonParser
            .parseString("{'type':'Splitter','name':'S','inlet':'K.outlet','properties':{'splitFactors':[0.9,0.1]}}"));
        unit.add("properties", JsonParser.parseString("{'calculatorInputs':['K'],'calculatorOutput':'S'}"));
      } else if ("RefrigerationSystem".equals(type)) {
        unit.add("properties",
            JsonParser.parseString("{'refrigerant':'propane','condensingTemperature_C':35.0,"
                + "'levels':[{'name':'chiller','evaporatingTemperature_C':-15.0,"
                + "'loads':[{'name':'duty','duty_kW':100.0}]}]}"));
      }
      units.add(unit);
      base.add("process", units);
      SimulationResult result = new JsonProcessBuilder().buildFromJsonObject(base);
      assertTrue(result.isSuccess(), () -> type + ": " + result.getErrors());
      assertNotNull(result.getProcessSystem().getUnit("test unit"), type);
    }
  }

  /** Match solved phase quality, compressor and pump diagnostics across both report tables. */
  @Test
  void producedWaterOperatingLimits() {
    String request = "{'includeOperatingReport':true,'maxDischargeTemperature_C':40,"
        + "'fluid':{'model':'SRK','pressure':30,'temperature':300,'multiPhaseCheck':true,"
        + "'components':{'methane':0.6,'water':0.2,'nC10':0.2}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[3000,'kg/hr']}},"
        + "{'type':'ThreePhaseSeparator','name':'Sep','inlet':'feed','properties':{'internalDiameter':2,'separatorLength':4}},"
        + "{'type':'Compressor','name':'K','inlet':'Sep.gasOut','properties':{'outletPressure':100}},"
        + "{'type':'Pump','name':'P','inlet':'Sep.waterOut','properties':{'outletPressure':60}}]}";
    request = JsonParser.parseString(request).toString();
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request)).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response::toString);
    JsonObject operating = response.getAsJsonObject("operatingReport");
    JsonObject equipment = operating.getAsJsonObject("equipment");
    JsonObject streams = operating.getAsJsonObject("streams");
    JsonObject quality = equipment.getAsJsonObject("Sep").getAsJsonObject("liquidQuality");
    assertEquals(quality, streams.getAsJsonObject("Sep.waterOut").get("separatorQuality"));
    assertTrue(quality.has("oilInWaterPpmMass"));
    assertTrue(quality.has("waterInOilPpmMass"));
    assertTrue(quality.get("waterRetention_min").getAsDouble() > quality.get("waterMinimum_min").getAsDouble());
    assertTrue(equipment.getAsJsonObject("K").getAsJsonObject("dischargeCheck").has("warning"));
    assertTrue(streams.getAsJsonObject("P.outlet").has("pressure_bara"));
    JsonObject suction = equipment.getAsJsonObject("P").getAsJsonObject("suctionCheck");
    assertEquals(suction, streams.getAsJsonObject("Sep.waterOut").get("suctionCheck_P"));
    assertTrue(suction.has("warning"));
  }
}
