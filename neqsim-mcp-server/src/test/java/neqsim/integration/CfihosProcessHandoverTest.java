package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Scanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.engineering.handover.Cfihos20HandoverExporter;
import neqsim.process.engineering.handover.Cfihos20HandoverExporter.Result;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Builder;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Edition;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Entry;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Kind;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.State;
import neqsim.process.engineering.model.EngineeringAssetIdentity;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;

/**
 * Exercises the public engineering trains with fictional project codes and input provenance.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class CfihosProcessHandoverTest {
  @TempDir
  Path directory;
  private final EngineeringGraph graph = new EngineeringGraph("public", "A");
  private final Map<String, Entry> index = new HashMap<>();
  private final Map<String, String> ids = new HashMap<>();
  private final Map<String, String> omissions = new HashMap<>();
  private JsonObject template;
  private JsonObject inputs;
  private Builder builder;
  private String digest;

  /**
   * Reads a public synthetic input.
   *
   * @param name resource stem
   * @return detached example
   * @throws IOException on read failure
   */
  private JsonObject fixture(String name) throws IOException {
    try (InputStream input = getClass().getResourceAsStream("/engineering-intake/" + name + ".json");
        Scanner scanner = new Scanner(input, "UTF-8")) {
      return JsonParser.parseString(scanner.useDelimiter("\\A").next()).getAsJsonObject();
    }
  }

  /**
   * Registers one synthetic code.
   *
   * @param id local code
   * @param kind reference family
   * @param dimension physical dimension
   * @param owner applicable class
   */
  private void code(String id, Kind kind, String dimension, String owner) {
    index.put(id,
        new Entry(Edition.CORE, "R1", digest, id, kind, State.ACTIVE, dimension, Collections.singleton(owner)));
  }

  /**
   * Registers a quantity without treating the supplied number as a tag attribute.
   *
   * @param owner tag class
   * @param field sheet field and source unit
   * @param property target property
   * @param unit target unit
   * @param dimension physical dimension
   */
  private void quantity(String owner, String field, String property, String unit, String dimension) {
    builder.mapProperty(owner, "case." + field, property, unit);
    code(property, Kind.PROPERTY, dimension, owner);
    code(unit, Kind.UNIT, dimension, "");
  }

  /**
   * Links activities through physical assets.
   *
   * @param from producer
   * @param port output selector
   * @param to consumer
   */
  private void link(String from, String port, String to) {
    graph.addEdge(new EngineeringEdge(from + "-" + to, ids.get(from), ids.get(to), EngineeringEdge.Kind.CONNECTS_TO,
        "MATERIAL:" + port + ":inlet"));
  }

  /**
   * Builds two study bindings on a single physical register. Leave the small train disconnected initially.
   *
   * @param recycle true for the recycle train
   * @throws IOException on fixture failure
   */
  private void setup(boolean recycle) throws IOException {
    template = fixture(recycle ? "recycle" : "three-phase");
    inputs = fixture("turndown.sheet");
    Path source = Files.write(directory.resolve("source"), new byte[] {1});
    builder = Cfihos20ReferenceDataMapping.builder(Edition.CORE).release("R1").verifiedSource("urn:demo", source);
    digest = builder.build().getSourceSha256();
    code("E", Kind.EQUIPMENT_CLASS, "", "");
    for (JsonElement item : template.getAsJsonArray("process")) {
      JsonObject unit = item.getAsJsonObject();
      unit.remove("inlet");
      String name = unit.get("name").getAsString();
      String type = unit.get("type").getAsString();
      EngineeringAssetIdentity asset = new EngineeringAssetIdentity("demo", name).addOccurrence("A", "01", name)
          .bind("normal", name).bind("turndown", name);
      graph.addNode(
          asset.toNode("Stream".equals(type) ? EngineeringNode.Kind.LINE : EngineeringNode.Kind.EQUIPMENT, name, name));
      ids.put(name, asset.getNodeId());
      builder.mapNode(asset.getNodeId(), type, "E", "U1", "ACTIVE");
      code(type, Kind.TAG_CLASS, "", "");
    }
    EngineeringAssetIdentity pi = new EngineeringAssetIdentity("demo", "PI").addOccurrence("A", "01", "PI");
    graph.addNode(pi.toNode(EngineeringNode.Kind.INSTRUMENT, "PI", "PI"));
    omissions.put(pi.getNodeId(), "Local indication only");
    builder.mapNode(pi.getNodeId(), "Indicator", null, "U1", "ACTIVE");
    code("Indicator", Kind.TAG_CLASS, "", "");
    quantity("Stream", "flowRate[kg/sec]", "FLOW", "MASS_RATE", "mass flow");
    quantity("Stream", "pressure[MPa]", "P", "MPA", "pressure");
    quantity("Stream", "pressure[bara]", "P", "BAR", "pressure");
    quantity("Stream", "temperature[C]", "T", "CEL", "temperature");
    if (recycle) {
      quantity("ThrottlingValve", "outletPressure[kPa]", "P_OUT", "KPA", "pressure");
      quantity("Cooler", "outTemperature[C]", "T_OUT", "CEL", "temperature");
      link("feed", "outlet", "mix");
      link("tear", "outlet", "mix");
      link("mix", "outlet", "HP");
      link("HP", "liquidOut", "letdown");
      link("letdown", "outlet", "LP");
      link("LP", "gasOut", "boost");
      link("boost", "outlet", "cool");
      link("cool", "outlet", "returnGas");
    } else {
      JsonArray rows = inputs.getAsJsonArray("inputs");
      while (rows.size() > 3) {
        rows.remove(3);
      }
    }
    builder.approvedBy("fixture", "1");
  }

  /**
   * Supplies a second basis with an equivalent pressure expressed in a different unit.
   *
   * @return normal sheet
   */
  private EngineeringCaseSheet normal() {
    JsonObject copy = inputs.deepCopy();
    copy.addProperty("caseId", "normal");
    JsonArray rows = copy.getAsJsonArray("inputs");
    rows.get(0).getAsJsonObject().add("value", JsonParser.parseString("[3,\"kg/sec\"]"));
    rows.get(2).getAsJsonObject().add("value", JsonParser.parseString("[40,\"bara\"]"));
    rows.get(2).getAsJsonObject().addProperty("source", "basis, normal");
    return new EngineeringCaseSheet(copy);
  }

  /**
   * Writes the process package.
   *
   * @param sheets ordered batch
   * @return inventory
   * @throws IOException on write failure
   */
  private Result export(EngineeringCaseSheet... sheets) throws IOException {
    return Cfihos20HandoverExporter.exportProcess(graph, builder.build(), directory.resolve("out"), index::get,
        template, Arrays.asList(sheets), omissions);
  }

  /**
   * Reads a staged file.
   *
   * @param name table stem
   * @return CSV text
   * @throws IOException on read failure
   */
  private String table(String name) throws IOException {
    return new String(Files.readAllBytes(directory.resolve("out/cfihos-" + name + ".csv")), StandardCharsets.UTF_8);
  }

  /**
   * Checks both case joins, the return and a stable package digest on reversed submission.
   *
   * @throws IOException on fixture failure
   */
  @Test
  void stagesTwoCasesAgainstTheSameTags() throws IOException {
    setup(true);
    EngineeringCaseSheet normal = normal();
    EngineeringCaseSheet low = new EngineeringCaseSheet(inputs);
    Result first = export(low, normal);
    byte[] manifest = Files.readAllBytes(first.getManifestFile());
    assertEquals(3, table("process-cases").split("\n").length, table("unmapped"));
    assertEquals(11, table("tags").split("\n").length);
    assertEquals(19, table("activities").split("\n").length);
    assertEquals(17, table("streams").split("\n").length);
    assertEquals(19, table("case-values").split("\n").length);
    for (String id : Arrays.asList("normal", "turndown")) {
      assertTrue(table("activities").contains(id + ",feed,Stream," + ids.get("feed") + ","));
      assertTrue(table("activities").contains(id + ",returnGas,Recycle," + ids.get("returnGas") + ",tear"));
      assertTrue(table("streams").contains(id + ",HP-letdown,HP,liquidOut,letdown,"));
      assertTrue(
          table("case-omissions").contains(id + "," + omissions.keySet().iterator().next() + ",Local indication"));
    }
    String values = table("case-values");
    assertTrue(values.contains("normal,feed,pressure,QUANTITY,40,bara,P,BAR,\"basis, normal\",A,false,REVIEW_REQUIRED"),
        values);
    assertTrue(values.contains("turndown,feed,pressure,QUANTITY,4,MPa,P,MPA,synthetic design basis"));
    assertTrue(values.contains("returnGas,tear,CHOICE,tear,,,,synthetic solver settings,A,true"));
    assertTrue(values.contains("returnGas,maxIterations,SOLVER,100,1,"));
    assertFalse(table("properties").contains("basis, normal"));
    JsonObject profile = JsonParser.parseString(new String(manifest, StandardCharsets.UTF_8)).getAsJsonObject();
    assertFalse(profile.get("partnerCardinalitiesVerified").getAsBoolean());
    assertEquals("CASE_SHEET_INPUTS", profile.get("processValueBasis").getAsString());
    assertEquals("neqsim_cfihos_20_staging_manifest.v3", profile.get("schemaVersion").getAsString());
    assertEquals(11, first.getReport().getFileDigests().size());
    assertTrue(first.getReport().isReadyForPrincipalTransformation(), table("unmapped"));
    Result second = export(normal, low);
    assertEquals(first.getReport().getFileDigests(), second.getReport().getFileDigests());
    assertArrayEquals(manifest, Files.readAllBytes(second.getManifestFile()));
  }

  /**
   * A missing path or tag prevents a dangling activity or stream.
   *
   * @throws IOException on fixture failure
   */
  @Test
  void requiresBothPhysicalPathAndTransferredOwner() throws IOException {
    setup(false);
    assertTrue(export(normal()).getReport().toJson().contains("INVALID_PROCESS_CASE"));
    assertEquals(1, table("activities").split("\n").length);
    link("feed", "outlet", "V101");
    export(normal());
    assertTrue(table("streams").contains("normal,feed-V101,feed,outlet,V101,"), table("unmapped"));
    index.remove("ThreePhaseSeparator");
    assertTrue(export(normal()).getReport().toJson().contains("INVALID_PROCESS_LINK"));
    assertEquals(1, table("streams").split("\n").length);
    assertEquals(1, table("case-values").split("\n").length);
  }

  /**
   * A rejected quantity blocks only the affected case, even if the unit has the correct physical dimension.
   *
   * @throws IOException on fixture failure
   */
  @Test
  void preservesValidSiblingAndRejectsAmbiguousBatch() throws IOException {
    setup(false);
    link("feed", "outlet", "V101");
    EngineeringCaseSheet normal = normal();
    inputs.getAsJsonArray("inputs").get(2).getAsJsonObject().add("value", JsonParser.parseString("[4000,\"kPa\"]"));
    Result partial = export(normal, new EngineeringCaseSheet(inputs));
    assertFalse(partial.getReport().isReadyForPrincipalTransformation());
    assertTrue(table("unmapped").contains("case.pressure[kPa]"), table("unmapped"));
    assertTrue(table("process-cases").contains("normal,public,A"));
    assertFalse(table("activities").contains("turndown"));
    assertTrue(export(normal, normal).getReport().toJson().contains("DUPLICATE_PROCESS_CASE"));
    assertEquals(1, table("process-cases").split("\n").length);
  }

  /**
   * Dimension checks use the same project lookup as static attributes. Empty requests cannot fall back to V2.
   *
   * @throws IOException on fixture failure
   */
  @Test
  void validatesUnitsAndRequiresCaseEvidence() throws IOException {
    setup(false);
    link("feed", "outlet", "V101");
    code("BAR", Kind.UNIT, "temperature", "");
    Result result = export(normal());
    assertTrue(result.getReport().toJson().contains("RDL_DIMENSION_MISMATCH"));
    assertEquals(1, table("activities").split("\n").length);
    Result empty = export();
    assertTrue(empty.getReport().toJson().contains("MISSING_PROCESS_INPUT"));
    assertFalse(empty.getReport().isReadyForPrincipalTransformation());
  }
}
