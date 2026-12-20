package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.SchemaCatalog;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.processmodel.dexpi.Dexpi201ProcessModelWriter;
import neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata;
import neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata.PlantProperty;
import neqsim.thermo.system.SystemSrkEos;

/** Qualifies synthetic engineering inputs against independently wired Java flowsheets. */
class EngineeringIntakeTest {
  // Surefire runs from the repository root. Keep the schema beside the XML files where the offline checker reads it.
  private static final Path OUTPUT = Paths.get("neqsim-agentic", "target", "engineering-intake");

  private static Stream feed(boolean wet, String name, double rate) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 40.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-heptane", wet ? 0.2 : 0.3);
    if (wet) {
      fluid.addComponent("water", 0.1);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(wet);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(rate, "kg/hr");
    return stream;
  }

  private static ProcessSystem reference(boolean wet) {
    ProcessSystem process = new ProcessSystem();
    Stream inlet = feed(wet, "feed", 10000.0);
    process.add(inlet);
    if (wet) {
      process.add(new ThreePhaseSeparator("V101", inlet));
    } else {
      Stream tear = feed(false, "tear", 1e-6);
      Mixer mix = new Mixer("mix");
      mix.addStream(inlet);
      mix.addStream(tear);
      Separator hp = new Separator("HP", mix.getOutletStream());
      ThrottlingValve valve = new ThrottlingValve("letdown", hp.getLiquidOutStream());
      valve.setOutletPressure(10.0);
      Separator lp = new Separator("LP", valve.getOutletStream());
      Compressor boost = new Compressor("boost", lp.getGasOutStream());
      boost.setOutletPressure(40.0);
      boost.setIsentropicEfficiency(0.75);
      Cooler cool = new Cooler("cool", boost.getOutletStream());
      cool.setOutletTemperature(298.15, "K");
      Recycle recycle = new Recycle("returnGas");
      recycle.addStream(cool.getOutletStream());
      recycle.setOutletStream(tear);
      recycle.setTolerance(1e-9);
      process.add(tear);
      process.add(mix);
      process.add(hp);
      process.add(valve);
      process.add(lp);
      process.add(boost);
      process.add(cool);
      process.add(recycle);
    }
    process.run();
    return process;
  }

  private static ProcessSystem build(String json) {
    SimulationResult result = JsonProcessBuilder.buildAndRun(json);
    assertTrue(result.isSuccess(), result::toString);
    return result.getProcessSystem();
  }

  private static StreamInterface[] products(ProcessSystem process, boolean wet) {
    if (wet) {
      ThreePhaseSeparator vessel = (ThreePhaseSeparator) process.getUnit("V101");
      return new StreamInterface[] {vessel.getGasOutStream(), vessel.getOilOutStream(), vessel.getWaterOutStream()};
    }
    Recycle recycle = (Recycle) process.getUnit("returnGas");
    assertTrue(recycle.solved());
    assertSame(process.getUnit("tear"), recycle.getOutletStream());
    assertSame(recycle.getOutletStream(), ((Mixer) process.getUnit("mix")).getInletStreams().get(1));
    return new StreamInterface[] {((Separator) process.getUnit("HP")).getGasOutStream(),
        ((Separator) process.getUnit("LP")).getLiquidOutStream()};
  }

  private static void balance(ProcessSystem process, StreamInterface[] outlets, boolean wet) {
    StreamInterface inlet = (StreamInterface) process.getUnit("feed");
    double mass = inlet.getFlowRate("kg/hr");
    double energy = inlet.getFluid().getEnthalpy();
    if (!wet) {
      energy += ((Compressor) process.getUnit("boost")).getPower("W") + ((Cooler) process.getUnit("cool")).getDuty();
    }
    double scale = Math.max(1.0, Math.abs(energy));
    for (StreamInterface outlet : outlets) {
      mass -= outlet.getFlowRate("kg/hr");
      energy -= outlet.getFluid().getEnthalpy();
    }
    assertEquals(0.0, mass, 1e-6 * inlet.getFlowRate("kg/hr"));
    assertEquals(0.0, energy, 1e-5 * scale);
    for (int i = 0; i < inlet.getFluid().getNumberOfComponents(); i++) {
      String name = inlet.getFluid().getComponent(i).getComponentName();
      double flow = inlet.getFluid().getComponent(name).getNumberOfmoles();
      double residual = flow;
      for (StreamInterface outlet : outlets) {
        residual -= outlet.getFluid().getComponent(name).getNumberOfmoles();
      }
      assertEquals(0.0, residual, Math.max(1e-10, flow * 1e-6), name);
    }
  }

  private static double reported(JsonObject report, String port) {
    String[] keys = port.split("\\.");
    JsonObject flow = report.getAsJsonObject(keys[0]).getAsJsonObject(keys[1]).getAsJsonObject("conditions")
        .getAsJsonObject("overall").getAsJsonObject("mass flow");
    assertEquals("kg/hr", flow.get("unit").getAsString());
    return flow.get("value").getAsDouble();
  }

  private void qualify(String name, boolean wet, String... ports) throws Exception {
    String json;
    try (InputStream input = getClass().getResourceAsStream("/engineering-intake/" + name + ".json");
        Scanner scanner = new Scanner(input, "UTF-8")) {
      json = scanner.useDelimiter("\\A").next();
    }
    ProcessSystem baseline = reference(wet);
    ProcessSystem imported = build(json);
    ProcessSystem replay = build(new JsonProcessExporter().toJson(imported));
    JsonObject result = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    StreamInterface[] expected = products(baseline, wet);
    if (!wet) {
      double returned = ((Stream) baseline.getUnit("tear")).getFlowRate("kg/hr");
      assertTrue(returned > 0.0);
      for (ProcessSystem model : new ProcessSystem[] {imported, replay}) {
        assertEquals(returned, ((Stream) model.getUnit("tear")).getFlowRate("kg/hr"), returned * 1e-6);
      }
      assertEquals(returned, reported(result.getAsJsonObject("report"), "LP.gas"), returned * 1e-6);
    }
    for (ProcessSystem model : new ProcessSystem[] {baseline, imported, replay}) {
      StreamInterface[] actual = products(model, wet);
      balance(model, actual, wet);
      for (int i = 0; i < ports.length; i++) {
        double rate = expected[i].getFlowRate("kg/hr");
        assertTrue(rate > 0.0);
        assertEquals(rate, actual[i].getFlowRate("kg/hr"), rate * 1e-6, ports[i]);
        assertEquals(rate, reported(result.getAsJsonObject("report"), ports[i]), rate * 1e-6, ports[i]);
      }
    }
    Dexpi20PlantExportMetadata metadata = Dexpi20PlantExportMetadata
        .builder("2026-12-19T00:00:00Z", "NeqSim", "NeqSim", "1.0").plantProperty(PlantProperty.PLANT_AREA_NAME, name)
        .build();
    Files.createDirectories(OUTPUT);
    Path xml = OUTPUT.resolve(name + ".xml");
    boolean valid = Dexpi201ProcessModelWriter.writeAndAssess(baseline, xml.toFile(), metadata)
        .isSchemaAndProfileConformant();
    assertTrue(valid);
  }

  @Test
  void threePhase() throws Exception {
    qualify("three-phase", true, "V101.gas", "V101.oil", "V101.water");
  }

  @Test
  void recycleTrain() throws Exception {
    qualify("recycle", false, "HP.gas", "LP.liquid");
  }

  @Test
  void publishSharedSchemaForOfflineValidation() throws Exception {
    Path output = OUTPUT.resolve("process-input.json");
    Files.createDirectories(output.getParent());
    Files.write(output, SchemaCatalog.processInputSchema().getBytes(StandardCharsets.UTF_8));
  }
}
