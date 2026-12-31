package neqsim.process.engineering.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.engineering.model.EngineeringEdge.Kind;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.engineering.pid.PidDesignModel;
import neqsim.process.engineering.pid.PidElement;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.engineering.pid.PidSimulationBindings;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Synthetic two-train register with independent results and a shared drawing.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class EngineeringCaseReviewTest {
  /**
   * Registers two lines in separate cases sharing the same local object name.
   *
   * @param revision drawing revision
   * @param line line owning the segment, empty for a disconnected segment
   * @return a new graph
   */
  private static EngineeringGraph plant(String revision, String line) {
    EngineeringGraph graph = new EngineeringGraph("demo", revision)
        .addNode(new EngineeringNode("plant", EngineeringNode.Kind.PROJECT, "P", "Plant"))
        .addNode(new EngineeringNode("segment", EngineeringNode.Kind.PIPE_SEGMENT, "S", "Pipe")
            .putProperty("diameterMm", 100))
        .addNode(new EngineeringNode("approval", EngineeringNode.Kind.APPROVAL, "A", "Signed").putProperty("decision",
            "approved"));
    for (String train : List.of("east", "west")) {
      EngineeringAssetIdentity asset = new EngineeringAssetIdentity("public", train).bind(train, "feed");
      graph.addNode(asset.toNode(EngineeringNode.Kind.LINE, "L-" + train, "Feed"));
      graph.addEdge(new EngineeringEdge(train, "plant", asset.getNodeId(), Kind.CONTAINS, "drawing"));
      if (line.equals(train)) {
        graph.addEdge(new EngineeringEdge("owner", "segment", asset.getNodeId(), Kind.PART_OF_LINE, "line"));
      }
    }
    return graph;
  }

  /** A segment edit is invisible to direct lookup. Review keeps the independent case and the approved record. */
  @Test
  void followsLineMembershipWithoutCrossingSharedContainment() {
    EngineeringGraph original = plant("01", "east");
    EngineeringGraph proposed = plant("02", "east");
    proposed.getNode("segment").putProperty("diameterMm", 150);
    String approved = original.toJson();
    String candidate = proposed.toJson();
    assertTrue(original.affectedDesignCaseIds(proposed).isEmpty());
    EngineeringCaseReview review = EngineeringCaseReview.compare(original, proposed, List.of(), List.of());
    assertEquals(Set.of("east"), review.getInvalidatedCaseIds());
    assertEquals(Set.of("west"), review.getRetainedCaseIds());
    assertEquals(Set.of("GRAPH_CHANGE_AT:segment"), review.getReasons().get("east"));
    assertTrue(review.getHeldCaseIds().isEmpty());
    assertEquals(approved, original.toJson());
    assertEquals(candidate, proposed.toJson());
    assertThrows(UnsupportedOperationException.class, () -> review.getReasons().get("east").clear());
    assertThrows(UnsupportedOperationException.class, () -> review.getRetainedCaseIds().clear());
    assertEquals("east", JsonParser.parseString(review.toJson()).getAsJsonObject().getAsJsonArray("invalidatedCaseIds")
        .get(0).getAsString());
  }

  /** A retained edge ID can move to a different line or lose its destination altogether. */
  @Test
  void tracesBothSidesOfRewiresAndDisconnects() {
    EngineeringGraph original = plant("01", "east");
    EngineeringCaseReview moved = EngineeringCaseReview.compare(original, plant("02", "west"), List.of(), List.of());
    assertEquals(Set.of("east", "west"), moved.getInvalidatedCaseIds());
    assertTrue(moved.getRetainedCaseIds().isEmpty());
    EngineeringCaseReview lost = EngineeringCaseReview.compare(original, plant("02", ""), List.of(), List.of());
    assertEquals(Set.of("east"), lost.getInvalidatedCaseIds());
    assertEquals(Set.of("west"), lost.getRetainedCaseIds());
  }

  /** Unassigned geometry cannot be presumed independent. */
  @Test
  void holdsCasesWhenAnUnmappedChangeHasNoPath() {
    EngineeringGraph proposed = plant("02", "");
    proposed.getNode("segment").putProperty("diameterMm", null);
    EngineeringCaseReview review = EngineeringCaseReview.compare(plant("01", ""), proposed, List.of(), List.of());
    assertEquals(Set.of("segment"), review.getUnresolvedNodeIds());
    assertEquals(Set.of("east", "west"), review.getHeldCaseIds());
    assertTrue(review.getRetainedCaseIds().isEmpty());
  }

  /**
   * Adds synthetic control and protection relationships containing a feedback cycle.
   *
   * @param revision register revision
   * @return plant with a control loop and two safeguards
   */
  private static EngineeringGraph controls(String revision) {
    EngineeringGraph graph = plant(revision, "east");
    for (String id : List.of("PIC", "ESD", "PSV")) {
      graph.addNode(new EngineeringNode(id, EngineeringNode.Kind.INSTRUMENT, id, id).putProperty("setPointBara", 40));
      graph.addEdge(new EngineeringEdge(id, id, "segment", id.equals("PIC") ? Kind.MEASURES : Kind.PROTECTS, "tap"));
    }
    return graph.addEdge(new EngineeringEdge("signal", "segment", "PIC", Kind.SIGNAL_FLOW, "feedback"));
  }

  /** A controller or safeguard edit and missing geometry each affect the connected train. */
  @Test
  void followsControlAndProtectionDependencies() {
    EngineeringGraph original = controls("01");
    for (String id : List.of("PIC", "ESD", "PSV", "segment")) {
      EngineeringGraph proposed = controls("02");
      if (id.equals("segment")) {
        proposed.getNode(id).putProperty("diameterMm", null);
      } else {
        proposed.getNode(id).putProperty("setPointBara", 42);
      }
      EngineeringCaseReview review = EngineeringCaseReview.compare(original, proposed, List.of(), List.of());
      assertEquals(Set.of("east"), review.getInvalidatedCaseIds(), id);
      assertEquals(Set.of("west"), review.getRetainedCaseIds(), id);
    }
  }

  /** A new binding cannot inherit prior results even when the register key survives a tag change. */
  @Test
  void separatesWithdrawnAndNewCases() {
    EngineeringAssetIdentity oldAsset = new EngineeringAssetIdentity("public", "1").bind("normal", "feed");
    EngineeringAssetIdentity newAsset = new EngineeringAssetIdentity("public", "1").bind("winter", "feed");
    EngineeringGraph original = new EngineeringGraph("demo", "01")
        .addNode(oldAsset.toNode(EngineeringNode.Kind.EQUIPMENT, "V1", "Vessel"));
    EngineeringGraph proposed = new EngineeringGraph("demo", "02")
        .addNode(newAsset.toNode(EngineeringNode.Kind.EQUIPMENT, "V2", "Vessel"));
    EngineeringCaseReview review = EngineeringCaseReview.compare(original, proposed, List.of(), List.of());
    assertEquals(List.of(oldAsset.getNodeId()), review.getGraphDiff().getModifiedNodeIds());
    assertEquals(Set.of("normal"), review.getInvalidatedCaseIds());
    assertEquals(Set.of("winter"), review.getHeldCaseIds());
    assertTrue(review.getReasons().get("winter").contains("NEW_CASE"));
  }

  /**
   * Builds a two-row overlay for the east train.
   *
   * @param revision evidence revision
   * @param target local runtime key
   * @param reverse whether to place temperature first
   * @return new detached sheet
   */
  private static EngineeringCaseSheet sheet(String revision, String target, boolean reverse) {
    JsonObject definition = new JsonObject();
    definition.addProperty("caseId", "east");
    JsonArray inputs = new JsonArray();
    definition.add("inputs", inputs);
    for (String field : reverse ? List.of("temperature", "pressure") : List.of("pressure", "temperature")) {
      JsonObject row = new JsonObject();
      row.addProperty("target", target);
      row.addProperty("field", field);
      row.add("value", JsonParser.parseString(field.equals("pressure") ? "[4,\"MPa\"]" : "[300,\"K\"]"));
      row.addProperty("source", "synthetic");
      row.addProperty("revision", revision);
      row.addProperty("assumed", false);
      row.addProperty("approval", "REVIEW_REQUIRED");
      inputs.add(row);
    }
    return new EngineeringCaseSheet(definition);
  }

  /** Row order carries no engineering meaning. A changed source revision invalidates only that case. */
  @Test
  void comparesValuesAndProvenanceByTargetAndField() {
    EngineeringGraph graph = plant("01", "east");
    EngineeringCaseSheet first = sheet("A", "feed", false);
    JsonObject evidence = first.toJsonObject();
    EngineeringCaseReview reordered = EngineeringCaseReview.compare(graph, graph, List.of(first),
        List.of(sheet("A", "feed", true)));
    assertEquals(Set.of("east", "west"), reordered.getRetainedCaseIds());
    EngineeringCaseReview edited = EngineeringCaseReview.compare(graph, graph, List.of(first),
        List.of(sheet("B", "feed", false)));
    assertTrue(edited.getGraphDiff().isEmpty());
    assertEquals(Set.of("east"), edited.getInvalidatedCaseIds());
    assertEquals(Set.of("west"), edited.getRetainedCaseIds());
    assertEquals(Set.of("SHEET_CHANGE:feed.pressure", "SHEET_CHANGE:feed.temperature"),
        edited.getReasons().get("east"));
    assertEquals(evidence, first.toJsonObject());
    JsonObject changed = first.toJsonObject();
    changed.getAsJsonArray("inputs").get(0).getAsJsonObject().add("value", JsonParser.parseString("[5,\"MPa\"]"));
    assertEquals(Set.of("east"), EngineeringCaseReview
        .compare(graph, graph, List.of(first), List.of(new EngineeringCaseSheet(changed))).getInvalidatedCaseIds());
  }

  /** Unknown targets, duplicate sheets and mixed projects must never authorize reuse. */
  @Test
  void rejectsAmbiguousEvidenceAndHoldsUnknownTargets() {
    EngineeringGraph graph = plant("01", "east");
    EngineeringCaseSheet unknown = sheet("A", "unknown", false);
    EngineeringCaseReview review = EngineeringCaseReview.compare(graph, graph, List.of(unknown), List.of(unknown));
    assertEquals(Set.of("east"), review.getHeldCaseIds());
    assertFalse(review.getRetainedCaseIds().contains("east"));
    assertThrows(IllegalArgumentException.class,
        () -> EngineeringCaseReview.compare(graph, graph, List.of(unknown, unknown), List.of()));
    assertThrows(IllegalArgumentException.class,
        () -> EngineeringCaseReview.compare(graph, new EngineeringGraph("other", "02"), List.of(), List.of()));
  }

  /** Graph eligibility alone cannot release a study with a missing or stale protection binding. */
  @Test
  void requiresCurrentShutdownAndReliefBindingsEvenForRetainedCase() {
    SystemSrkEos gas = new SystemSrkEos(300.0, 50.0);
    gas.addComponent("methane", 1.0);
    Stream feed = new Stream("feed", gas);
    ProcessSystem process = new ProcessSystem("synthetic");
    process.add(feed);
    process.add(new ESDValve("isolation", feed));
    process.add(new SafetyReliefValve("relief", feed));
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Synthetic", process).projectId("demo").build()
        .setRevision("02");
    PidDesignModel pid = new PidDesignModel("demo", "synthetic")
        .add(new PidElement("stop", "SDV-1", PidElementType.SHUTDOWN_VALVE).equipment("isolation"))
        .add(new PidElement("protect", "PSV-1", PidElementType.SAFETY_RELIEF_VALVE).equipment("relief"));
    EngineeringAssetIdentity asset = new EngineeringAssetIdentity("public", "feed").bind("west", "feed")
        .bind("west", "isolation").bind("west", "relief");
    EngineeringGraph before = new EngineeringGraph("demo", "01")
        .addNode(asset.toNode(EngineeringNode.Kind.LINE, "L-1", "Inlet"));
    EngineeringGraph after = new EngineeringGraph(project.getProjectId(), project.getRevision())
        .addNode(asset.toNode(EngineeringNode.Kind.LINE, "L-1", "Inlet"));
    EngineeringCaseReview review = EngineeringCaseReview.compare(before, after, List.of(), List.of());
    assertEquals(Set.of("west"), review.getRetainedCaseIds());
    PidSimulationBindings bindings = PidSimulationBindings.from(project, pid).bindEquipment("SDV-1", "isolation");
    List<String> required = List.of("SDV-1", "PSV-1");
    bindings.assertCurrent(project, pid);
    assertThrows(IllegalArgumentException.class, () -> bindings.requireBindings(required));
    assertThrows(IllegalArgumentException.class, () -> bindings.bindEquipment("PSV-1", "isolation"));
    bindings.bindEquipment("PSV-1", "relief");
    bindings.requireBindings(required);
    assertEquals("relief", bindings.getSimulationName("PSV-1"));
    project.setRevision("03");
    assertThrows(IllegalStateException.class, () -> bindings.assertCurrent(project, pid));
  }
}
