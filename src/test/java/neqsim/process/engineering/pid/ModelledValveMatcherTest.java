package neqsim.process.engineering.pid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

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
