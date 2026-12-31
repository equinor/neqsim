package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.EquipmentEnum;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.refrigeration.RefrigerationLoad;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;

/**
 * Native refrigeration process JSON regressions using a one MW ethane/propane cascade.
 *
 * @author NeqSim
 * @version 1.0
 */
class JsonRefrigerationSystemTest {
  private static final String COLD = """
      {"type":"RefrigerationSystem","name":"cold","properties":{
      "refrigerant":"ethane","condensingTemperature_C":-10.0,"isentropicEfficiency":0.75,
      "levels":[{"name":"cold level","evaporatingTemperature_C":-65.0,
      "superheat_K":3.0,"loads":[{"name":"process duty","duty_kW":1000.0,"processOutletTemperature_C":-60.0}]}]}}
      """;
  private static final String WARM = """
      {"type":"RefrigerationSystem","name":"warm","properties":{
      "refrigerant":"propane","condenserCoolingMedium":{"supplyTemperature_C":25.0,
      "returnTemperature_C":32.0,"approach_K":3.0},"isentropicEfficiency":0.78,
      "levels":[{"name":"warm level","evaporatingTemperature_C":-15.0,
      "loads":[{"cascadeCondenserOf":"cold"}]}]}}
      """;

  /**
   * Returns a complete process definition with the given ordered unit objects.
   *
   * @param units comma-separated unit definitions
   * @return process JSON
   */
  private static String definition(String units) {
    return "{\"process\":[" + units + "],\"autoRun\":true}";
  }

  /** Verifies the native enum is usable by the factory and by the declared JSON type. */
  @Test
  void supportsNativeEquipmentType() {
    assertTrue(EquipmentFactory.createEquipment("unit",
        EquipmentEnum.valueOf("RefrigerationSystem")) instanceof RefrigerationSystem);
    assertTrue(EquipmentFactory.getSupportedEquipmentTypes().contains("RefrigerationSystem"));
  }

  /** Qualifies the coupled duties and native state result with an independent direct-API configuration. */
  @Test
  void cascadeMatchesNativeApiAndEnergyBalances() {
    SimulationResult result = new JsonProcessBuilder().build(definition(COLD + "," + WARM));
    assertTrue(result.isSuccess(), result::toJson);
    RefrigerationSystem cold = (RefrigerationSystem) result.getProcessSystem().getUnit("cold");
    RefrigerationSystem warm = (RefrigerationSystem) result.getProcessSystem().getUnit("warm");
    assertTrue(cold.solved() && warm.solved());
    assertSame(cold, warm.getSignalSources().get(0));

    RefrigerationSystem directCold = new RefrigerationSystem("cold");
    directCold.setRefrigerant("ethane");
    directCold.setCondensingTemperature(-10.0, "C");
    directCold.setIsentropicEfficiency(0.75);
    directCold.addLevel("cold level", -65.0, "C").setSuperheat(3.0)
        .addLoad(RefrigerationLoad.fixed("process duty", 1.0e6, 213.15));
    RefrigerationSystem directWarm = new RefrigerationSystem("warm");
    directWarm.setRefrigerant("propane");
    directWarm.setCondenserCoolingMedium(25.0, 32.0, 3.0, "C");
    directWarm.setIsentropicEfficiency(0.78);
    directWarm.addLevel("warm level", -15.0, "C").addLoad(RefrigerationLoad.cascadeCondenser(directCold));
    directCold.run();
    directWarm.run();

    assertEquals(1.0e6, cold.getRefrigerationDuty(), 1.0e-5);
    assertEquals(cold.getCondenserDuty(), warm.getRefrigerationDuty(), 1.0e-5);
    assertEquals(1.0e6 + cold.getCompressorPower() + warm.getCompressorPower(), warm.getCondenserDuty(), 1.0e-3);
    assertEquals(directCold.getCompressorPower(), cold.getCompressorPower(), 1.0e-5);
    assertEquals(directWarm.getCompressorPower(), warm.getCompressorPower(), 1.0e-5);
    assertEquals(directWarm.getRefrigerantCirculation("kg/hr"), warm.getRefrigerantCirculation("kg/hr"), 1.0e-5);
    assertTrue(cold.getCOP() > 0.0 && warm.getCOP() > 0.0);
    JsonObject report = JsonParser.parseString(result.toJson()).getAsJsonObject().getAsJsonObject("report");
    JsonObject coldReport = report.getAsJsonObject("cold");
    assertEquals(1000.0, coldReport.getAsJsonObject("results").get("refrigerationDuty_kW").getAsDouble(), 1.0e-6);
    assertTrue(coldReport.getAsJsonObject("condenserOutlet").has("enthalpy_kJ_per_kg"));
    assertFalse(coldReport.getAsJsonArray("compressorStages").isEmpty());
  }

  /** Ensures the canonical definition retains the live link and condenser supply/return basis, even before solving. */
  @Test
  void roundTripRetainsNativeInputsAndCoupling() {
    String unsolved = definition(COLD + "," + WARM).replace("\"autoRun\":true", "\"autoRun\":false");
    SimulationResult built = new JsonProcessBuilder().build(unsolved);
    assertTrue(built.isSuccess(), built::toJson);
    String canonical = new JsonProcessExporter().toJson(built.getProcessSystem());
    JsonObject json = JsonParser.parseString(canonical).getAsJsonObject();
    json.addProperty("autoRun", true);
    SimulationResult replay = new JsonProcessBuilder().build(json.toString());
    assertTrue(replay.isSuccess(), replay::toJson);
    RefrigerationSystem cold = (RefrigerationSystem) replay.getProcessSystem().getUnit("cold");
    RefrigerationSystem warm = (RefrigerationSystem) replay.getProcessSystem().getUnit("warm");
    assertSame(cold, warm.getSignalSources().get(0));
    assertEquals(cold.getCondenserDuty(), warm.getRefrigerationDuty(), 1.0e-6);
    assertEquals(warm.getCondenserDuty() / (4186.0 * 7.0), warm.getCoolingMediumFlow("kg/sec"), 1.0e-8);
    String solvedCanonical = new JsonProcessExporter().toJson(replay.getProcessSystem());
    assertTrue(solvedCanonical.contains("cascadeCondenserOf"));
    assertTrue(solvedCanonical.contains("condenserCoolingMedium"));
  }

  /** A process cooler stays linked to the native load after a flow change, not frozen at its previous duty. */
  @Test
  void liveCoolerIsRecomputedAfterExportAndFeedChange() {
    String definition = """
        {"fluid":{"model":"SRK","temperature":310.0,"pressure":10.0,"components":{"methane":1.0}},
         "process":[{"type":"Stream","name":"feed","properties":{"flowRate":[10000.0,"kg/hr"]}},
           {"type":"Cooler","name":"chiller","inlet":"feed","properties":{"outTemperature":[0.0,"C"]}},
           {"type":"RefrigerationSystem","name":"loop","properties":{"refrigerant":"propane","condensingTemperature_C":35.0,
             "levels":[{"name":"evaporator","evaporatingTemperature_C":-5.0,"approachToProcess_K":5.0,
               "loads":[{"cooler":"chiller"}]}]}}],"autoRun":true}
        """;
    SimulationResult result = new JsonProcessBuilder().build(definition);
    assertTrue(result.isSuccess(), result::toJson);
    ProcessSystem process = result.getProcessSystem();
    RefrigerationSystem loop = (RefrigerationSystem) process.getUnit("loop");
    neqsim.process.equipment.heatexchanger.Heater cooler = (neqsim.process.equipment.heatexchanger.Heater) process
        .getUnit("chiller");
    assertSame(cooler, loop.getSignalSources().get(0));
    double firstDuty = loop.getRefrigerationDuty();
    assertTrue(firstDuty > 0.0);
    assertEquals(-cooler.getDuty(), firstDuty, 1.0e-6);
    JsonObject canonical = JsonParser.parseString(new JsonProcessExporter().toJson(process)).getAsJsonObject();
    canonical.addProperty("autoRun", true);
    SimulationResult replay = new JsonProcessBuilder().build(canonical.toString());
    assertTrue(replay.isSuccess(), replay::toJson);
    ProcessSystem replayed = replay.getProcessSystem();
    RefrigerationSystem replayedLoop = (RefrigerationSystem) replayed.getUnit("loop");
    assertEquals(firstDuty, replayedLoop.getRefrigerationDuty(), 1.0e-5);
    ((neqsim.process.equipment.stream.StreamInterface) replayed.getUnit("feed")).setFlowRate(20000.0, "kg/hr");
    replayed.run();
    assertEquals(2.0 * firstDuty, replayedLoop.getRefrigerationDuty(), 1.0e-3);
  }

  /** Refuses unsupported fields, wrong ordering, duplicated whole-duty links and impossible configurations. */
  @Test
  void rejectsMalformedAndInconsistentDefinitions() {
    for (String units : new String[] {WARM + "," + COLD, COLD + "," + WARM.replace("cold\"}", "missing\"}"),
        COLD.replace("duty_kW", "duty_MW"), COLD.replace("1000.0", "-1.0"), COLD.replace("-65.0", "10.0"),
        COLD.replace("0.75", "1.1"),
        COLD + "," + WARM + "," + WARM.replace("\"name\":\"warm\"", "\"name\":\"extra\"")}) {
      SimulationResult result = new JsonProcessBuilder().build(definition(units));
      assertTrue(result.isError(), result::toJson);
      assertTrue(result.toJson().contains("INVALID_REFRIGERATION_CONFIGURATION"), result::toJson);
    }
  }
}
