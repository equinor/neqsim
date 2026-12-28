package neqsim.process.engineering.handover;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.engineering.handover.Cfihos20HandoverExporter.Result;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Builder;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Edition;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Entry;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Kind;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Lookup;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.State;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;

/**
 * Synthetic project codes only. Two classes expose pressure in the same unit under different property identities.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class Cfihos20ClassMappingTest {
  @TempDir
  Path directory;
  private final EngineeringGraph graph = new EngineeringGraph("example", "A");
  private final Map<String, Entry> index = new LinkedHashMap<>();
  private Builder builder;
  private String digest;

  /**
   * Pins synthetic delivery bytes independently of subsequent mapping edits.
   *
   * @throws IOException if fixture creation fails
   */
  @BeforeEach
  void setUp() throws IOException {
    Path file = Files.write(directory.resolve("source"), "public synthetic fixture".getBytes(StandardCharsets.UTF_8));
    builder = Cfihos20ReferenceDataMapping.builder(Edition.CORE).release("R1").verifiedSource("urn:demo", file);
    digest = builder.build().getSourceSha256();
    for (String id : new String[] {"B", "A"}) {
      graph.addNode(new EngineeringNode(id, EngineeringNode.Kind.LINE, id, "Line " + id).putProperty("pressure", 40.0)
          .putProperty("note", "optional"));
      builder.mapNode(id, id, null, "Unit,1", "ACTIVE").mapProperty(id, "pressure", "P-" + id, "bar");
      code(id, Kind.TAG_CLASS, State.ACTIVE, "", "");
      code("P-" + id, Kind.PROPERTY, State.ACTIVE, "pressure", id);
    }
    code("bar", Kind.UNIT, State.ACTIVE, "pressure", "");
    builder.approvedBy("fixture", "1");
  }

  /**
   * Configures the synthetic adapter.
   *
   * @param id lookup identifier
   * @param kind code family
   * @param state release status
   * @param dimension synthetic dimension
   * @param owner applicable tag class
   */
  private void code(String id, Kind kind, State state, String dimension, String owner) {
    index.put(id, new Entry(Edition.CORE, "R1", digest, id, kind, state, dimension, Collections.singleton(owner)));
  }

  /**
   * Exports the current fixture to a temporary directory.
   *
   * @param lookup adapter or null
   * @return staging result
   * @throws IOException if staging fails
   */
  private Result export(Lookup lookup) throws IOException {
    return Cfihos20HandoverExporter.exportValidated(graph, builder.build(), directory.resolve("out"), lookup);
  }

  /**
   * Reads a UTF-8 package artifact.
   *
   * @param file staging path
   * @return file text
   * @throws IOException if reading fails
   */
  private static String read(Path file) throws IOException {
    return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
  }

  /**
   * Requires actionable evidence in both representations of a validation gap.
   *
   * @param result staging result
   * @param reason blocking reason
   * @throws IOException if reading fails
   */
  private static void blocked(Result result, String reason) throws IOException {
    assertFalse(result.getReport().isReadyForPrincipalTransformation());
    assertTrue(read(result.getAssessmentFile()).contains(reason), reason);
    assertTrue(read(result.getUnmappedFile()).contains(reason), reason);
    assertTrue(read(result.getManifestFile()).contains("\"cfihosConformanceClaim\": false"));
  }

  /**
   * Verifies independent property ids, deterministic sorting, CSV escaping and one lookup per distinct code.
   *
   * @throws IOException if staging fails
   */
  @Test
  void scopesByClassAndCachesOnlyWithinOnePackage() throws IOException {
    AtomicInteger calls = new AtomicInteger();
    Result result = export(id -> {
      calls.incrementAndGet();
      return index.get(id);
    });
    assertEquals(5, calls.get());
    assertTrue(result.getReport().isReadyForPrincipalTransformation());
    assertTrue(result.getReport().isClassAware());
    assertTrue(read(result.getManifestFile()).contains("STAGING_V2"));
    assertTrue(read(result.getAssessmentFile()).contains("tagClassProperties"));
    assertTrue(read(result.getUnmappedFile()).contains("UNMAPPED_OPTIONAL_PROPERTY"));
    String tags = read(result.getOutputDirectory().resolve("cfihos-tags.csv"));
    assertTrue(tags.contains("process_unit,tag_status\n"));
    assertTrue(tags.contains("\"Unit,1\",ACTIVE"));
    assertEquals(
        "owner_id,cfihos_property_id,value,cfihos_uom_id,source_property\n"
            + "A,P-A,40.0,bar,pressure\nB,P-B,40.0,bar,pressure\n",
        read(result.getOutputDirectory().resolve("cfihos-properties.csv")));
    String manifest = read(result.getManifestFile());
    assertEquals(manifest, read(export(index::get).getManifestFile()));
    index.remove("bar");
    blocked(export(index::get), "RDL_UNKNOWN_CODE");
  }

  /**
   * A shared property code still requires a separate applicability check for each owner.
   *
   * @throws IOException if staging fails
   */
  @Test
  void checksEachOwnerEvenOnCacheHits() throws IOException {
    graph.getNode("B").putProperty("otherPressure", 12.0);
    builder.mapProperty("B", "otherPressure", "P-A", "bar").approvedBy("fixture", "2");
    Result result = export(index::get);
    blocked(result, "RDL_PROPERTY_NOT_APPLICABLE");
    assertFalse(read(result.getOutputDirectory().resolve("cfihos-properties.csv")).contains("B,P-A"));
  }

  /**
   * Validates externally supplied kind, state, identity and dimensions without inferring from names.
   *
   * @throws IOException if staging fails
   */
  @Test
  void rejectsWrongCodesAndDimensions() throws IOException {
    code("bar", Kind.UNIT, State.ACTIVE, "length", "");
    blocked(export(index::get), "RDL_DIMENSION_MISMATCH");
    code("bar", Kind.PROPERTY, State.ACTIVE, "pressure", "");
    blocked(export(index::get), "RDL_WRONG_KIND");
    code("bar", Kind.UNIT, State.ABSTRACT, "pressure", "");
    blocked(export(index::get), "RDL_ABSTRACT");
    code("bar", Kind.UNIT, State.TERMINATED, "pressure", "");
    blocked(export(index::get), "RDL_TERMINATED");
    index.put("bar", index.get("A"));
    blocked(export(index::get), "RDL_UNKNOWN_CODE");
  }

  /**
   * No evidence from a different edition, release or digest can validate this package.
   *
   * @throws IOException if staging fails
   */
  @Test
  void rejectsStaleEvidence() throws IOException {
    index.put("A", new Entry(Edition.EXTENDED, "R1", digest, "A", Kind.TAG_CLASS, State.ACTIVE, "", null));
    blocked(export(index::get), "RDL_STALE_EVIDENCE");
    index.put("A", new Entry(Edition.CORE, "R2", digest, "A", Kind.TAG_CLASS, State.ACTIVE, "", null));
    blocked(export(index::get), "RDL_STALE_EVIDENCE");
    String other = (digest.startsWith("0") ? "1" : "0") + digest.substring(1);
    index.put("A", new Entry(Edition.CORE, "R1", other, "A", Kind.TAG_CLASS, State.ACTIVE, "", null));
    blocked(export(index::get), "RDL_STALE_EVIDENCE");
    builder.source("urn:demo", digest).approvedBy("fixture", "2");
    blocked(export(index::get), "RDL_DIGEST_NOT_VERIFIED");
  }

  /**
   * The optional adapter is unnecessary for legacy V1. Checked mappings cannot silently downgrade.
   *
   * @throws IOException if staging fails
   */
  @Test
  void missingAdapterAndOutageBlockCheckedStaging() throws IOException {
    blocked(Cfihos20HandoverExporter.export(graph, builder.build(), directory.resolve("legacyCall")),
        "RDL_LOOKUP_UNAVAILABLE");
    Result missing = export(null);
    blocked(missing, "RDL_LOOKUP_UNAVAILABLE");
    assertTrue(read(missing.getUnmappedFile()).contains("UNMAPPED_OPTIONAL_PROPERTY"));
    assertTrue(read(missing.getUnmappedFile()).contains("RDL_UNVERIFIED_PROPERTY_OWNER"));
    AtomicInteger calls = new AtomicInteger();
    Result result = export(id -> {
      calls.incrementAndGet();
      throw new IOException("private adapter detail");
    });
    blocked(result, "RDL_LOOKUP_UNAVAILABLE");
    assertEquals(1, calls.get());
    assertFalse(read(result.getAssessmentFile()).contains("private adapter"));
  }

  /**
   * Missing fields, unscoped fallback and changes after approval block release.
   *
   * @throws IOException if staging fails
   */
  @Test
  void requiresCompleteFieldsAndCurrentApproval() throws IOException {
    Cfihos20ReferenceDataMapping original = builder.build();
    builder.mapNode("A", "A", null, " ", null);
    Result result = export(index::get);
    blocked(result, "MISSING_PROCESS_UNIT");
    blocked(result, "MISSING_TAG_STATUS");
    assertTrue(read(result.getAssessmentFile()).contains("MAPPING_NOT_PROJECT_APPROVED"));
    assertTrue(original.isApprovedForProject());
    assertEquals("ACTIVE", original.getNodeClassification("A").getTagStatus());
    builder.mapNode("A", "A", null, "X", "ACTIVE").mapProperty("note", "global", null).approvedBy("fixture", "3");
    assertNull(builder.build().getPropertyDefinition("A", "note"));
    blocked(export(index::get), "MISSING_CLASS_PROPERTY_MAPPING");
    assertThrows(IllegalArgumentException.class, () -> builder.mapProperty("A", "pressure", "second", "bar"));
  }

  /**
   * Physical equipment and documents must use their respective code families.
   *
   * @throws IOException if staging fails
   */
  @Test
  void checksEquipmentAndDocumentTypes() throws IOException {
    graph.addNode(new EngineeringNode("pump", EngineeringNode.Kind.EQUIPMENT, "P", "Pump"));
    graph.addNode(new EngineeringNode("sheet", EngineeringNode.Kind.DOCUMENT, "D", "Sheet"));
    builder.mapNode("pump", "A", "equip", "U1", "ACTIVE").mapDocument("D", "doc").approvedBy("fixture", "2");
    code("equip", Kind.TAG_CLASS, State.ACTIVE, "", "");
    code("doc", Kind.TAG_CLASS, State.ACTIVE, "", "");
    blocked(export(index::get), "RDL_WRONG_KIND");
    code("equip", Kind.EQUIPMENT_CLASS, State.ACTIVE, "", "");
    code("doc", Kind.DOCUMENT_TYPE, State.ACTIVE, "", "");
    assertTrue(export(index::get).getReport().isReadyForPrincipalTransformation());
  }

  /** A repeated global key must never silently relabel the first owner's value. */
  @Test
  void rejectsConflictingLegacyDefinitions() {
    Builder legacy = Cfihos20ReferenceDataMapping.builder(Edition.CORE).mapProperty("pressure", "P-A", "bar");
    legacy.mapProperty("pressure", "P-A", "bar");
    assertThrows(IllegalArgumentException.class, () -> legacy.mapProperty("pressure", "P-B", "bar"));
    assertThrows(IllegalArgumentException.class, () -> legacy.mapProperty("pressure", "P-A", "Pa"));
    assertEquals("P-A", legacy.build().getPropertyDefinition("pressure").getPropertyId());
  }

  /**
   * A source pin and project approval are independent of successful external lookups.
   *
   * @throws IOException if staging fails
   */
  @Test
  void requiresReleaseAndApprovalAfterLastEdit() throws IOException {
    builder = Cfihos20ReferenceDataMapping.builder(Edition.CORE).verifiedSource("urn:demo", directory.resolve("source"))
        .mapNode("A", "A", null, "X", "ACTIVE").mapNode("B", "B", null, "X", "ACTIVE").approvedBy("fixture", "1");
    blocked(export(index::get), "MISSING_RDL_RELEASE");
    builder.release("R1");
    Result changed = export(index::get);
    assertFalse(changed.getReport().isReadyForPrincipalTransformation());
    assertTrue(read(changed.getAssessmentFile()).contains("MAPPING_NOT_PROJECT_APPROVED"));
    builder.approvedBy("fixture", "2");
    assertTrue(export(index::get).getReport().isReadyForPrincipalTransformation());
  }
}
