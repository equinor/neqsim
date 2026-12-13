package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    assertEquals("success", result.get("status").getAsString());
    JsonObject after = result.getAsJsonObject("after");
    assertEquals(273.8, after.get("pbBara").getAsDouble(), 0.01);
    assertEquals(159.1, after.get("gor").getAsDouble(), 0.01);
    assertEquals(1.505, after.get("bo").getAsDouble(), 0.03);
    assertEquals(701, after.get("pbDensityKgM3").getAsDouble(), 15);
    assertEquals(883, after.get("stockDensityKgM3").getAsDouble(), 9);
    assertEquals(0.885, after.get("gasGravity").getAsDouble(), 0.01);
    java.nio.file.Path path = folder.resolve("case.e300");
    java.nio.file.Files.write(path, result.get("e300").getAsString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    neqsim.thermo.system.SystemInterface fluid = neqsim.thermo.util.readwrite.EclipseFluidReadWrite
        .read(path.toString());
    fluid.setTemperature(379.15);
    fluid.setPressure(200);
    JsonObject replay = FluidCharacterizationRunner.singleFlash(fluid);
    assertEquals(after.get("pbBara").getAsDouble(), replay.get("pbBara").getAsDouble(), 0.01);
    assertEquals(after.get("gor").getAsDouble(), replay.get("gor").getAsDouble(), 0.01);
  }
}
