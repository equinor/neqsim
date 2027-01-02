package neqsim.process.engineering.model;

import static neqsim.process.engineering.model.SeparatorStudyInputs.Study.DYNAMIC;
import static neqsim.process.engineering.model.SeparatorStudyInputs.Study.SAFETY;
import static neqsim.process.engineering.model.SeparatorStudyInputs.Study.STEADY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.engineering.pid.PidDesignModel;
import neqsim.process.engineering.pid.PidElement;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.engineering.pid.PidSimulationBindings;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/**
 * Synthetic separator input changes that need review even when the registered graph stays unchanged.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SeparatorStudyInputsTest {
  /** Synthetic process with one measured pressure controller and two independent valve roles. */
  static final class Plant {
    final ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("pressure control");
    final Separator vessel;
    final EngineeringProject project;
    final PidDesignModel pid;
    final PidSimulationBindings bindings;

    /**
     * Builds a revision without solving or sizing the vessel.
     *
     * @param revision project revision
     * @param protectedScope include both valve bindings
     */
    Plant(String revision, boolean protectedScope) {
      SystemSrkEos gas = new SystemSrkEos(300.0, 50.0);
      gas.addComponent("methane", 1.0);
      gas.setMixingRule("classic");
      Stream feed = new Stream("feed", gas);
      feed.setFlowRate(1000.0, "kg/hr");
      ESDValve isolation = new ESDValve("isolation", feed);
      vessel = new Separator("vessel", isolation.getOutletStream());
      vessel.setInternalDiameter(2.0);
      vessel.setSeparatorLength(5.0);
      PressureTransmitter sensor = new PressureTransmitter("pressure sensor", vessel.getGasOutStream());
      controller.setTransmitter(sensor);
      controller.setControllerSetPoint(50.0, "bara");
      controller.setActive(true);
      ProcessSystem process = new ProcessSystem("synthetic");
      process.add(feed);
      process.add(isolation);
      process.add(vessel);
      process.add(new SafetyReliefValve("relief", vessel.getGasOutStream()));
      process.add(sensor);
      process.add(new PressureTransmitter("other sensor", feed));
      process.add(controller);
      project = NorsokOffshoreEngineeringBuilder.from("Synthetic", process).projectId("demo").build()
          .setRevision(revision);
      pid = new PidDesignModel("demo", "synthetic")
          .add(new PidElement("measure", "PT-1", PidElementType.MEASUREMENT).equipment("vessel"))
          .add(new PidElement("other", "PT-2", PidElementType.MEASUREMENT).equipment("feed"))
          .add(new PidElement("control", "PIC-1", PidElementType.CONTROLLER).equipment("vessel"))
          .add(new PidElement("stop", "SDV-1", PidElementType.SHUTDOWN_VALVE).equipment("isolation"))
          .add(new PidElement("protect", "PSV-1", PidElementType.SAFETY_RELIEF_VALVE).equipment("relief"));
      bindings = PidSimulationBindings.from(project, pid).bindMeasurement("PT-1", "pressure sensor")
          .bindMeasurement("PT-2", "other sensor").bindController("PIC-1", "pressure control");
      if (protectedScope) {
        bindings.bindEquipment("SDV-1", "isolation").bindEquipment("PSV-1", "relief");
      }
    }

    /**
     * Captures the regular study scope.
     *
     * @return detached evidence
     */
    SeparatorStudyInputs capture() {
      return SeparatorStudyInputs.capture(project, pid, bindings, "vessel", "PT-1", "PIC-1", "SDV-1", "PSV-1");
    }
  }

  /**
   * The east case has no protection scope. Neither case may borrow the other's bindings.
   *
   * @param revision graph revision
   * @return public synthetic register
   */
  static EngineeringGraph graph(String revision) {
    EngineeringAssetIdentity asset = new EngineeringAssetIdentity("public", "asset");
    for (String id : List.of("west", "east")) {
      asset.bind(id, "vessel").bind(id, "pressure sensor").bind(id, "pressure control");
    }
    asset.bind("west", "isolation").bind("west", "relief");
    return new EngineeringGraph("demo", revision)
        .addNode(asset.toNode(EngineeringNode.Kind.EQUIPMENT, "V-1", "Vessel"));
  }

  private final EngineeringCaseReview review = EngineeringCaseReview.compare(graph("01"), graph("02"), List.of(),
      List.of());

  /** Input agreement applies to the named case, direction and revisions only. */
  @Test
  void scopesRetainedResultsToBothRevisionsAndRegisteredTargets() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", true);
    SeparatorStudyInputs candidate = next.capture();
    assertEquals(List.of(), old.blockersFor(review, "west", candidate, SAFETY));
    assertEquals(List.of(), old.blockersFor(review, "east", candidate, DYNAMIC));
    assertEquals(2, old.blockersFor(review, "east", candidate, SAFETY).size());
    assertEquals(List.of("Case is not retained unknown"), old.blockersFor(review, "unknown", candidate, STEADY));
    assertEquals(List.of("Project or revision mismatch"), candidate.blockersFor(review, "west", old, STEADY));
    next.project.setRevision("03");
    assertThrows(IllegalStateException.class, next::capture);
  }

  /** Agreement of live inputs cannot release invalidated cases or select the wrong equipment. */
  @Test
  void rejectsChangedRegisterAndWrongEquipmentEvenForSteady() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", true);
    EngineeringGraph changed = graph("02");
    changed.getNodes().values().iterator().next().putProperty("line", "L-2");
    EngineeringCaseReview stale = EngineeringCaseReview.compare(graph("01"), changed, List.of(), List.of());
    assertTrue(stale.getInvalidatedCaseIds().contains("west"));
    assertEquals(List.of("Case is not retained west"), old.blockersFor(stale, "west", next.capture(), STEADY));
    SeparatorStudyInputs wrong = SeparatorStudyInputs.capture(next.project, next.pid, next.bindings, "feed", null, null,
        null, null);
    assertEquals(List.of("Proposed / Ambiguous or wrong separator type for feed"),
        old.blockersFor(review, "west", wrong, STEADY));
  }

  /** Supplied dimensions must exist on both sides even if automatic sizing left the same values. */
  @Test
  void requiresExplicitInventoryForDynamicAndSafetyOnly() {
    Plant baseline = new Plant("01", true);
    Plant next = new Plant("02", true);
    baseline.vessel.setGeometrySpecified(false, true);
    next.vessel.setGeometrySpecified(true, false);
    SeparatorStudyInputs old = baseline.capture();
    SeparatorStudyInputs candidate = next.capture();
    assertTrue(old.blockersFor(review, "west", candidate, STEADY).isEmpty());
    List<String> expected = List.of("Previous / Missing explicit positive internal diameter (m)",
        "Proposed / Missing explicit positive length (m)");
    assertEquals(expected, old.blockersFor(review, "west", candidate, DYNAMIC));
    assertEquals(expected, old.blockersFor(review, "west", candidate, SAFETY));
    assertEquals(2.0, baseline.vessel.getInternalDiameter());
    assertEquals(5.0, next.vessel.getSeparatorLength());
  }

  /** Later live edits cannot rewrite the proposed snapshot or the caller's graph proposal. */
  @Test
  void comparesSetpointUnitAndGeometryWithoutRunningOrEditing() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", true);
    SeparatorStudyInputs original = next.capture();
    next.controller.setControllerSetPoint(49.0, "barg");
    next.vessel.setSeparatorLength(6.0);
    SeparatorStudyInputs candidate = next.capture();
    assertTrue(old.blockersFor(review, "west", original, SAFETY).isEmpty());
    assertTrue(old.blockersFor(review, "west", candidate, STEADY).isEmpty());
    List<String> changes = old.blockersFor(review, "west", candidate, DYNAMIC);
    assertEquals(List.of("Changed length (m) from 5.0 to 6.0", "Changed setpoint from 50.0 to 49.0",
        "Changed setpoint unit from bara to barg"), changes);
    assertEquals(changes, old.blockersFor(review, "west", candidate, SAFETY));
    assertThrows(UnsupportedOperationException.class, () -> changes.add("override"));
    assertTrue(review.getRetainedCaseIds().contains("west"));
    assertEquals(49.0, next.controller.getControllerSetPoint());
  }

  /** The pressure target alone can change without any drawing or equipment edits. */
  @Test
  void holdsOnlyDependentStudiesOnSetpointChange() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", true);
    next.controller.setControllerSetPoint(49.0, "bara");
    SeparatorStudyInputs candidate = next.capture();
    assertTrue(old.blockersFor(review, "west", candidate, STEADY).isEmpty());
    assertEquals(List.of("Changed setpoint from 50.0 to 49.0"), old.blockersFor(review, "west", candidate, DYNAMIC));
    assertEquals(List.of("Changed setpoint from 50.0 to 49.0"), old.blockersFor(review, "west", candidate, SAFETY));
    next.controller.setControllerSetPoint(50.0, "[?]");
    assertEquals(List.of("Proposed / Missing finite setpoint or unit for PIC-1"),
        old.blockersFor(review, "west", next.capture(), DYNAMIC));
  }

  /** A resolved transmitter still has to supply the specified active loop. */
  @Test
  void checksActualTransmitterAndControllerConfiguration() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", true);
    next.controller.setActive(false);
    next.controller.setControllerSetPoint(Double.NaN, "bara");
    SeparatorStudyInputs wrong = SeparatorStudyInputs.capture(next.project, next.pid, next.bindings, "vessel", "PT-2",
        "PIC-1", "SDV-1", "PSV-1");
    List<String> changes = old.blockersFor(review, "west", wrong, DYNAMIC);
    assertTrue(changes.contains("Proposed / PIC-1 does not use PT-2"));
    assertTrue(changes.contains("Proposed / Inactive controller PIC-1"));
    assertTrue(changes.contains("Proposed / Missing finite setpoint or unit for PIC-1"));
  }

  /** Missing and reversed protection roles block only the safety input check. */
  @Test
  void requiresDistinctShutdownAndReliefEvidence() {
    SeparatorStudyInputs old = new Plant("01", true).capture();
    Plant next = new Plant("02", false);
    SeparatorStudyInputs missing = next.capture();
    assertTrue(old.blockersFor(review, "west", missing, DYNAMIC).isEmpty());
    assertEquals(
        List.of("Proposed / Unbound SHUTDOWN_VALVE tag SDV-1", "Proposed / Unbound SAFETY_RELIEF_VALVE tag PSV-1"),
        old.blockersFor(review, "west", missing, SAFETY));
    next.bindings.bindEquipment("SDV-1", "isolation").bindEquipment("PSV-1", "relief");
    SeparatorStudyInputs reversed = SeparatorStudyInputs.capture(next.project, next.pid, next.bindings, "vessel",
        "PT-1", "PIC-1", "PSV-1", "SDV-1");
    assertEquals(2, old.blockersFor(review, "west", reversed, SAFETY).size());
    assertEquals(2, old.blockersFor(review, "west", missing, SAFETY).size());
    assertTrue(old.blockersFor(review, "west", next.capture(), SAFETY).isEmpty());
  }
}
