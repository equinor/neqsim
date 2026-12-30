package neqsim.process.engineering.pid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests that the P&amp;ID proposal uses valves of the process model. */
class ModelledValveMatcherTest {
  /** Every valve next to a unit is taken from the model once, and its signals follow. */
  @Test
  void reusesModelledValvesInsteadOfDuplicates() {
    EngineeringProject project = project(false);
    PidDesignModel model = synthesize(project);
    List<String> tags = tags(model);
    for (String tag : new String[] {"ESDV-1", "ESDV-2", "PSV-1", "BDV-1", "LV-1", "NRV-1"}) {
      assertEquals(1, java.util.Collections.frequency(tags, tag), tag + " in " + tags);
    }
    PidElement shared = element(model, "ESDV-2");
    assertEquals("V-1", shared.getEquipmentTag());
    assertTrue(String.valueOf(shared.getAttributes().get("alsoServes")).contains("K-1 SUCTION-ISOLATION"));
    assertEquals(0, model.getElementsForEquipment("V-1").stream()
        .filter(e -> e.getType() == PidElementType.SAFETY_RELIEF_VALVE && !"PSV-1".equals(e.getTag())).count());
    assertTrue(model.getElements().stream().anyMatch(e -> e.getType() == PidElementType.CONTROLLER
        && e.getConnectedElementIds().contains(element(model, "LV-1").getId())));
    List<String> ids = new ArrayList<String>();
    for (PidElement element : model.getElements()) {
      ids.add(element.getId());
    }
    for (PidElement element : model.getElements()) {
      assertTrue(ids.containsAll(element.getConnectedElementIds()), element.getTag());
    }
    PidPhysicalProjection projection = PidPhysicalProjection.resolve(project.getEngineeringProcessSystem(), model,
        PidSimulationBindings.from(project, model));
    assertEquals(PidPhysicalProjection.Kind.EXISTING_EQUIPMENT, projection.getAttachments().get("PSV-1").getKind());
  }

  /** Finds the recycle valve behind a cooler and a scrubber, also with a control valve in the common suction line. */
  @Test
  void reusesAntisurgeValveThatReturnsThroughCoolerAndScrubber(@TempDir Path folder) throws Exception {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 40.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("n-heptane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("FEED", fluid);
    feed.setFlowRate(20000.0, "kg/hr");
    Stream recycled = feed.clone("RETURN");
    recycled.setFlowRate(500.0, "kg/hr");
    neqsim.process.equipment.mixer.Mixer mixer = new neqsim.process.equipment.mixer.Mixer("MIX-1");
    mixer.addStream(feed);
    mixer.addStream(recycled);
    Separator scrubber = new Separator("V-1", mixer.getOutletStream());
    ControlValve suction = new ControlValve("PV-1", scrubber.getGasOutStream());
    suction.setOutletPressure(38.0);
    Compressor compressor = new Compressor("K-1", suction.getOutletStream());
    compressor.setOutletPressure(80.0);
    neqsim.process.equipment.heatexchanger.Cooler cooler = new neqsim.process.equipment.heatexchanger.Cooler("E-1",
        compressor.getOutletStream());
    cooler.setOutTemperature(303.15);
    Splitter split = new Splitter("TEE-1", cooler.getOutletStream(), 2);
    split.setFlowRates(new double[] {-1.0, 500.0}, "kg/hr");
    ControlValve antisurge = new ControlValve("FV-1", split.getSplitStream(1));
    antisurge.setOutletPressure(40.0);
    neqsim.process.equipment.util.Recycle recycle = new neqsim.process.equipment.util.Recycle("REC-1");
    recycle.addStream(antisurge.getOutletStream());
    recycle.setOutletStream(recycled);
    ProcessSystem process = new ProcessSystem();
    for (neqsim.process.equipment.ProcessEquipmentInterface unit : new neqsim.process.equipment.ProcessEquipmentInterface[] {
        feed, recycled, mixer, scrubber, suction, compressor, cooler, split, antisurge, recycle}) {
      process.add(unit);
    }
    process.run();
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Recycle", process, "2.0.1").projectId("RECYCLE")
        .registerProposedInstruments(false).build().setRevision("A");
    PidDesignModel model = synthesize(project);
    PidElement reused = element(model, "FV-1");
    assertEquals("K-1", reused.getEquipmentTag());
    assertEquals("ANTISURGE-VALVE", reused.getAttributes().get("proposalPurpose"));
    assertTrue(PidDesignRuleCheck.run(process, model).stream()
        .noneMatch(r -> "PID-TAG-UNIQUE".equals(r.get("rule")) && "FAIL".equals(r.get("result"))));

    // Items at a tee outlet and a mixer inlet reach their own native line, and the recycle solver is no plant item.
    model.add(PidPipingItem.spectacleBlind("SB-1", "TEE-1", split.getSplitStream(1).getName(), 1, true));
    model.add(PidPipingItem.spectacleBlind("SB-2", "MIX-1", "RETURN", 1, true));
    Path target = ProfessionalPidPackageExporter.export(project, model, PidSimulationBindings.from(project, model),
        Dexpi20PlantExportMetadata.builder("2026-01-01T00:00:00Z", "NeqSim", "NeqSim", "test")
            .plantProperty(Dexpi20PlantExportMetadata.PlantProperty.PROCESS_PLANT_IDENTIFICATION_CODE, "T").build(),
        folder.resolve("recycle"));
    String projection = new String(Files.readAllBytes(target.resolve("plant.dexpi.xml.pid-projection.json")),
        StandardCharsets.UTF_8);
    com.google.gson.JsonObject unresolved = com.google.gson.JsonParser.parseString(projection).getAsJsonObject()
        .getAsJsonObject("unresolvedTags");
    assertFalse(unresolved.has("SB-1"), projection);
    assertFalse(unresolved.has("SB-2"), projection);
    String xml = new String(Files.readAllBytes(target.resolve("plant.dexpi.xml")), StandardCharsets.UTF_8);
    assertTrue(xml.contains("<String>SB-1</String>") && xml.contains("<String>SB-2</String>"));
    java.util.Map<String, Object> roundTrip = neqsim.process.engineering.dexpi.EngineeringDexpiRoundTripQualifier
        .qualify(neqsim.process.engineering.model.EngineeringGraphBuilder.fromProject(project),
            target.resolve("plant.dexpi.xml"), target.resolve("plant-proteus.xml"),
            target.resolve("plant-pydexpi.xml"));
    assertEquals("INTERNAL_STRUCTURAL_ROUNDTRIP_PASSED", roundTrip.get("status"), roundTrip.toString());
  }

  /** A duty and spare pair counts as one installation: the first valve is reused and no third one is proposed. */
  @Test
  void reusesDutyAndSpareReliefValves() {
    EngineeringProject project = project(true);
    ProcessSystem process = project.getEngineeringProcessSystem();
    process.getUnit("PSV-1").setName("PSV-1A");
    process.run();
    PidDesignModel model = synthesize(project);
    assertTrue(tags(model).contains("PSV-1A"));
    assertEquals(0, model.getElementsForEquipment("V-1").stream()
        .filter(e -> e.getType() == PidElementType.SAFETY_RELIEF_VALVE && !"PSV-1A".equals(e.getTag())).count());
  }

  /** Two equally near relief valves are ambiguous, so the proposal stays. */
  @Test
  void keepsProposalWhenTwoValvesAreEquallyNear() {
    List<String> tags = tags(synthesize(project(true)));
    assertFalse(tags.contains("PSV-1"));
    assertFalse(tags.contains("PSV-1B"));
  }

  /**
   * Runs all proposal rules.
   *
   * @param project project
   * @return P&amp;ID model
   */
  private static PidDesignModel synthesize(EngineeringProject project) {
    return PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.completeProposals());
  }

  /**
   * Lists tags.
   *
   * @param model model
   * @return tags
   */
  private static List<String> tags(PidDesignModel model) {
    List<String> tags = new ArrayList<String>();
    for (PidElement element : model.getElements()) {
      tags.add(element.getTag());
    }
    return tags;
  }

  /**
   * Finds an item.
   *
   * @param model model
   * @param tag tag
   * @return item
   */
  private static PidElement element(PidDesignModel model, String tag) {
    return model.getElements().stream().filter(e -> tag.equals(e.getTag())).findFirst().get();
  }

  /**
   * Builds a separator and compressor with valves.
   *
   * @param twoReliefValves true for a second relief valve on the same tee
   * @return project
   */
  private static EngineeringProject project(boolean twoReliefValves) {
    SystemSrkEos fluid = new SystemSrkEos(308.15, 40.0);
    fluid.addComponent("methane", .85);
    fluid.addComponent("n-heptane", .15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("FEED", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    ProcessSystem process = new ProcessSystem();
    ESDValve inlet = new ESDValve("ESDV-1", feed);
    Separator vessel = new Separator("V-1", inlet.getOutletStream());
    Splitter tee = new Splitter("TEE-1", vessel.getGasOutStream(), twoReliefValves ? 4 : 3);
    tee.setSplitFactors(twoReliefValves ? new double[] {0.97, 0.01, 0.01, 0.01} : new double[] {0.98, 0.01, 0.01});
    SafetyValve relief = new SafetyValve("PSV-1", tee.getSplitStream(1));
    BlowdownValve blowdown = new BlowdownValve("BDV-1", tee.getSplitStream(2));
    ESDValve outlet = new ESDValve("ESDV-2", tee.getSplitStream(0));
    Compressor compressor = new Compressor("K-1", outlet.getOutletStream());
    compressor.setOutletPressure(80.0);
    CheckValve check = new CheckValve("NRV-1", compressor.getOutletStream());
    ControlValve level = new ControlValve("LV-1", vessel.getLiquidOutStream());
    level.setOutletPressure(10.0);
    process.add(feed);
    process.add(inlet);
    process.add(vessel);
    process.add(tee);
    process.add(relief);
    process.add(blowdown);
    if (twoReliefValves) {
      process.add(new SafetyValve("PSV-1B", tee.getSplitStream(3)));
    }
    process.add(outlet);
    process.add(compressor);
    process.add(check);
    process.add(level);
    process.run();
    return NorsokOffshoreEngineeringBuilder.from("Valve reuse", process, "2.0.1").projectId("REUSE")
        .registerProposedInstruments(false).build();
  }
}
