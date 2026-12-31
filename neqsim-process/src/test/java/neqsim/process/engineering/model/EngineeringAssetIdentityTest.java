package neqsim.process.engineering.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.Collections;
import java.util.TreeSet;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.engineering.model.EngineeringNode.Kind;

/**
 * Public synthetic register examples for multi-sheet intake and revision review.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class EngineeringAssetIdentityTest {
  /** Same asset and different tags yield a modification without removing the original graph key. */
  @Test
  void renameSurvivesPersistenceAndRetainsSourceOccurrences() {
    EngineeringAssetIdentity asset = new EngineeringAssetIdentity("example", "001").addOccurrence("P-02", "A", "42")
        .addOccurrence("P-01", "B", "42").bind("normal", "train/vessel").bind("normal", "train/drain");
    EngineeringGraph original = new EngineeringGraph("demo", "01")
        .addNode(asset.toNode(Kind.EQUIPMENT, "V-101", "Inlet vessel"));
    String snapshot = original.toJson();
    asset.addOccurrence("P-01", "B", "42").bind("normal", "train/drain");
    EngineeringGraph renamed = new EngineeringGraph("demo", "02")
        .addNode(asset.toNode(Kind.EQUIPMENT, "V-201", "Inlet vessel"));
    EngineeringGraph restored = EngineeringGraph.fromJson(snapshot);
    EngineeringNode node = restored.getNode(asset.getNodeId());
    assertEquals("001", node.getAssetIdentity().getAssetId());
    assertEquals("example", node.getAssetIdentity().getNamespace());
    assertEquals("V-101", node.getExternalKey());
    assertEquals(2, node.getAssetIdentity().getOccurrences().size());
    assertEquals(2, node.getAssetIdentity().getBindings().size());
    assertEquals(snapshot, restored.toJson());
    assertTrue(restored.compareTo(renamed).getRemovedNodeIds().isEmpty());
    assertTrue(restored.compareTo(renamed).getAddedNodeIds().isEmpty());
    assertEquals(Collections.singletonList(asset.getNodeId()), restored.compareTo(renamed).getModifiedNodeIds());
    assertEquals(Collections.singleton("normal"), restored.affectedDesignCaseIds(renamed));
    asset.bind("winter", "other");
    assertThrows(UnsupportedOperationException.class, () -> node.getAssetIdentity().addOccurrence("P-03", "C", "42"));
    assertEquals(snapshot, original.toJson());
    assertEquals(snapshot, restored.toJson());
  }

  /** Normalized tags can collide while distinct register identities and case mappings stay unambiguous. */
  @Test
  void keepsManyToManyBindingsExplicit() {
    assertEquals(EngineeringIds.nodeId(Kind.EQUIPMENT, "V 101"), EngineeringIds.nodeId(Kind.EQUIPMENT, "V-101"));
    EngineeringAssetIdentity first = new EngineeringAssetIdentity("R", "A").bind("base", "skid").bind("base", "pump");
    EngineeringAssetIdentity second = new EngineeringAssetIdentity("R", "a").bind("base", "skid");
    EngineeringAssetIdentity other = new EngineeringAssetIdentity("r", "A").bind("peak", "skid");
    EngineeringGraph graph = new EngineeringGraph("demo", "A").addNode(first.toNode(Kind.EQUIPMENT, "V 101", "One"))
        .addNode(second.toNode(Kind.EQUIPMENT, "V-101", "Two")).addNode(other.toNode(Kind.EQUIPMENT, "V-101", "Three"));
    assertEquals(2, graph.assetsForRuntime("base", "skid").size());
    assertEquals(first.getNodeId(), graph.assetsForRuntime("base", "pump").get(0).getId());
    assertEquals(other.getNodeId(), graph.assetsForRuntime("peak", "skid").get(0).getId());
    assertTrue(graph.assetsForRuntime("winter", "skid").isEmpty());
    assertNotEquals(EngineeringIds.edgeId(EngineeringEdge.Kind.CONNECTS_TO, first.getNodeId(), "X", "flow"),
        EngineeringIds.edgeId(EngineeringEdge.Kind.CONNECTS_TO, second.getNodeId(), "X", "flow"));
    assertThrows(IllegalArgumentException.class, () -> graph.addNode(first.toNode(Kind.EQUIPMENT, "new", "Duplicate")));
  }

  /** Sheet and revision are part of the occurrence key. A conflicting owner must be reviewed before export. */
  @Test
  void rejectsConflictingDrawingOwners() {
    EngineeringAssetIdentity first = new EngineeringAssetIdentity("R", "1").addOccurrence("01", "A", "5");
    EngineeringAssetIdentity second = new EngineeringAssetIdentity("R", "2").addOccurrence("01", "B", "5");
    EngineeringGraph graph = new EngineeringGraph("demo", "A").addNode(first.toNode(Kind.LINE, "L-1", "First"))
        .addNode(second.toNode(Kind.LINE, "L-2", "Second"));
    graph.validateAssetOccurrences();
    graph.addNode(
        new EngineeringAssetIdentity("R", "3").addOccurrence("01", "A", "5").toNode(Kind.LINE, "L-3", "Conflict"));
    assertThrows(IllegalArgumentException.class, graph::toJson);
    assertThrows(IllegalArgumentException.class, () -> first.bind("base", " "));
    assertThrows(IllegalArgumentException.class, () -> new EngineeringAssetIdentity("", "1"));
  }

  /** A reused edge id must account for the disconnected endpoint even when it still exists. */
  @Test
  void includesBothSidesOfRewiringAndRemovedBindings() {
    EngineeringGraph before = new EngineeringGraph("demo", "A");
    EngineeringGraph after = new EngineeringGraph("demo", "B");
    for (String id : Arrays.asList("a", "b", "c", "unrelated")) {
      EngineeringAssetIdentity asset = new EngineeringAssetIdentity("register", id).bind(id, "train");
      before.addNode(asset.toNode(Kind.EQUIPMENT, id, id));
      after.addNode(asset.toNode(Kind.EQUIPMENT, id, id));
    }
    String a = new EngineeringAssetIdentity("register", "a").getNodeId();
    String b = new EngineeringAssetIdentity("register", "b").getNodeId();
    String c = new EngineeringAssetIdentity("register", "c").getNodeId();
    before.addEdge(new EngineeringEdge("pipe", a, b, EngineeringEdge.Kind.CONNECTS_TO, "flow"));
    after.addEdge(new EngineeringEdge("pipe", a, c, EngineeringEdge.Kind.CONNECTS_TO, "flow"));
    assertEquals(new TreeSet<>(Arrays.asList("a", "b", "c")), before.affectedDesignCaseIds(after));
    before.addNode(new EngineeringAssetIdentity("register", "retired").bind("old", "train").toNode(Kind.EQUIPMENT,
        "A-10", "Retired"));
    after.addNode(new EngineeringAssetIdentity("register", "replacement").toNode(Kind.EQUIPMENT, "A-10", "New"));
    assertTrue(before.affectedDesignCaseIds(after).contains("old"));
    assertTrue(after.assetsForRuntime("old", "train").isEmpty());
    assertFalse(before.affectedDesignCaseIds(after).contains("unrelated"));
  }

  /** Retiring a binding affects its previous case, including when only the case link changed. */
  @Test
  void reportsReplacedCaseAndDownstreamCalculations() {
    EngineeringAssetIdentity first = new EngineeringAssetIdentity("R", "1").bind("normal", "pump");
    EngineeringAssetIdentity next = new EngineeringAssetIdentity("R", "1").bind("winter", "pump");
    EngineeringGraph before = new EngineeringGraph("demo", "A").addNode(first.toNode(Kind.EQUIPMENT, "P-1", "Pump"));
    EngineeringGraph after = new EngineeringGraph("demo", "B").addNode(next.toNode(Kind.EQUIPMENT, "P-1", "Pump"));
    for (EngineeringGraph graph : Arrays.asList(before, after)) {
      graph.addNode(new EngineeringNode("calc", Kind.CALCULATION, "duty", "Duty").putProperty("designCaseId", "peak"));
      graph.addEdge(new EngineeringEdge("input", "calc", first.getNodeId(), EngineeringEdge.Kind.DEPENDS_ON, "input"));
    }
    assertEquals(new TreeSet<>(Arrays.asList("normal", "winter", "peak")), before.affectedDesignCaseIds(after));
  }

  /** A missing fingerprint does not permit replacing the asset on a persisted node. */
  @Test
  void rejectsRelinkingEvenWithoutFingerprint() {
    EngineeringNode node = new EngineeringAssetIdentity("R", "1").toNode(Kind.LINE, "L-1", "Line");
    JsonObject json = JsonParser.parseString(new EngineeringGraph("demo", "A").addNode(node).toJson())
        .getAsJsonObject();
    json.remove("fingerprint");
    JsonObject record = json.getAsJsonArray("nodes").get(0).getAsJsonObject().getAsJsonArray("provenance").get(0)
        .getAsJsonObject();
    record.getAsJsonObject("assetIdentity").addProperty("namespace", "another");
    assertThrows(IllegalArgumentException.class, () -> EngineeringGraph.fromJson(json.toString()));
    record.getAsJsonObject("assetIdentity").addProperty("assetId", 1);
    assertThrows(IllegalArgumentException.class, () -> EngineeringGraph.fromJson(json.toString()));
  }

  /** The expected hash was generated by the unmodified graph writer for these three nodes and one edge. */
  @Test
  void legacyGraphsRemainByteCompatible() {
    EngineeringGraph graph = new EngineeringGraph("plant", "v");
    for (String id : Arrays.asList("A", "B", "C")) {
      graph.addNode(new EngineeringNode(id, Kind.EQUIPMENT, id, id));
    }
    graph.addEdge(new EngineeringEdge("pipe", "A", "B", EngineeringEdge.Kind.CONNECTS_TO, "flow"));
    assertEquals("5629f3412e5ce8e76d8278c0983b105a465bb7be6bca48a29a61617cfcdf5407", graph.toMap().get("fingerprint"));
    assertNull(EngineeringGraph.fromJson(graph.toJson()).getNode("A").getAssetIdentity());
  }
}
