package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Scanner;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.engineering.designcase.SteadyStateIntake;
import neqsim.process.engineering.model.EngineeringAssetIdentity;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode.Kind;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;

/**
 * Projects the public synthetic train across two sheets and compares it with the explicit canonical topology.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SteadyMaterialProjectionTest {
  /**
   * Reads a synthetic producer model.
   *
   * @param name example stem
   * @return detached input
   */
  private JsonObject fixture(String name) {
    try (InputStream input = getClass().getResourceAsStream("/engineering-intake/" + name + ".json");
        Scanner scanner = new Scanner(input, "UTF-8")) {
      return JsonParser.parseString(scanner.useDelimiter("\\A").next()).getAsJsonObject();
    } catch (java.io.IOException ex) {
      throw new IllegalStateException(ex);
    }
  }

  /**
   * Checks a failed release without leaving a process that could be run accidentally.
   *
   * @param result intake result
   * @param message expected diagnostic fragment
   */
  private static void blocked(SimulationResult result, String message) {
    assertFalse(result.isSuccess());
    assertNull(result.getProcessSystem());
    assertTrue(result.getErrors().toString().contains(message), result::toString);
  }

  private final JsonObject template = fixture("recycle");
  private final JsonObject inputs = fixture("turndown.sheet");
  private final EngineeringGraph graph = new EngineeringGraph("public", "A");
  private final Map<String, String> omissions = new LinkedHashMap<>();
  private final Map<String, EngineeringNode> assets = new LinkedHashMap<>();

  /** Builds an independent drawing register. The mixer order and tear are study choices. */
  SteadyMaterialProjectionTest() {
    for (JsonElement item : template.getAsJsonArray("process")) {
      JsonObject unit = item.getAsJsonObject();
      String name = unit.get("name").getAsString();
      add(name, "Stream".equals(unit.get("type").getAsString()) ? Kind.LINE : Kind.EQUIPMENT, null);
      unit.remove("inlet");
    }
    assets.get("letdown").putProperty("physicalCategory", "VALVE");
    add("tie", Kind.BOUNDARY, "Sheet continuation").putProperty("resolved", true)
        .putProperty("connectedDocumentReference", "B-01");
    add("pipe", Kind.LINE, "Negligible pressure loss");
    add("PI", Kind.INSTRUMENT, "Local indication only");
    graph.addNode(new EngineeringNode("tap", Kind.PROCESS_TAP, "tap", "Pressure tap"));
    edge("owner", id("PI"), "tap", EngineeringEdge.Kind.HAS_PORT, "processTap");
    edge("reading", "tap", id("pipe"), EngineeringEdge.Kind.MEASURES, "processMeasurement");
    link("feed", "outlet", "mix");
    link("tear", "outlet", "mix");
    link("mix", "outlet", "HP");
    link("HP", "liquidOut", "tie");
    link("tie", "outlet", "pipe");
    link("pipe", "outlet", "letdown");
    link("letdown", "outlet", "LP");
    link("LP", "gasOut", "boost");
    link("boost", "outlet", "cool");
    link("cool", "outlet", "returnGas");
  }

  /**
   * Records the physical asset independently of its drawing tag.
   *
   * @param name asset key
   * @param kind graph kind
   * @param reason exclusion reason or null for a runtime binding
   * @return registered node
   */
  private EngineeringNode add(String name, Kind kind, String reason) {
    EngineeringAssetIdentity asset = new EngineeringAssetIdentity("example", name).addOccurrence("A", "01", name);
    if (reason == null) {
      asset.bind("turndown", name);
    } else {
      omissions.put(asset.getNodeId(), reason);
    }
    if ("tie".equals(name)) {
      asset.addOccurrence("B", "01", "continuation");
    }
    EngineeringNode node = asset.toNode(kind, name, name);
    graph.addNode(node);
    assets.put(name, node);
    return node;
  }

  /**
   * Looks up a stable graph key.
   *
   * @param name fixture key
   * @return asset node id
   */
  private String id(String name) {
    return assets.get(name).getId();
  }

  /**
   * Records an explicit physical path.
   *
   * @param from source asset
   * @param port outlet role
   * @param to receiving asset
   */
  private void link(String from, String port, String to) {
    edge(from + "-" + to, id(from), id(to), EngineeringEdge.Kind.CONNECTS_TO, "MATERIAL:" + port + ":inlet");
  }

  /**
   * Adds an engineering relation.
   *
   * @param key stable relation id
   * @param from source node
   * @param to destination node
   * @param kind relation type
   * @param role meaning
   */
  private void edge(String key, String from, String to, EngineeringEdge.Kind kind, String role) {
    graph.addEdge(new EngineeringEdge(key, from, to, kind, role));
  }

  /**
   * Prepares a fresh model for the current fixture.
   *
   * @return validation result
   */
  SimulationResult project() {
    return SteadyStateIntake.prepareFromGraph(template, new EngineeringCaseSheet(inputs), graph, omissions);
  }

  /** A case overlay cannot turn the registered pressure letdown into a pressure source. */
  @Test
  void checksTheResolvedPressureBasis() {
    JsonObject target = inputs.getAsJsonArray("inputs").get(4).getAsJsonObject();
    target.add("value", JsonParser.parseString("[4100,\"kPa\"]"));
    JsonObject original = template.deepCopy();
    blocked(project(), "letdown: valve");
    assertEquals(original, template);
    target.add("value", JsonParser.parseString("[1000,\"kPa\"]"));
    SimulationResult corrected = project();
    assertTrue(corrected.isSuccess(), corrected::toString);
  }

  /** Compares against explicit canonical wiring, excluding internal circulation from product flow. */
  @Test
  void projectsTrainAndRetainsEvidence() {
    JsonObject original = template.deepCopy();
    String drawing = graph.toJson();
    SimulationResult result = project();
    assertTrue(result.isSuccess(), result::toString);
    assertNull(result.getReportJson());
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    JsonObject path = evidence.getAsJsonObject("materialPaths").getAsJsonObject("HP-tie");
    assertEquals(JsonParser.parseString("[\"HP-tie\",\"tie-pipe\",\"pipe-letdown\"]"), path.get("edges"));
    assertEquals("HP.liquidOut", evidence.getAsJsonObject("measurements").get(id("PI")).getAsString());
    assertEquals(3, evidence.getAsJsonObject("omissions").size());
    ProcessSystem train = result.getProcessSystem();
    assertSame(((Separator) train.getUnit("HP")).getLiquidOutStream(),
        train.getUnit("letdown").getInletStreams().get(0));
    ProcessSystem reference = SteadyStateIntake.prepare(new EngineeringCaseSheet(inputs).resolve(fixture("recycle")))
        .getProcessSystem();
    reference.run();
    train.run();
    assertTrue(((Recycle) train.getUnit("returnGas")).solved());
    assertTrue(((Recycle) reference.getUnit("returnGas")).solved());
    double gas = ((Separator) train.getUnit("HP")).getGasOutStream().getFlowRate("kg/hr");
    double liquid = ((Separator) train.getUnit("LP")).getLiquidOutStream().getFlowRate("kg/hr");
    assertEquals(((Separator) reference.getUnit("HP")).getGasOutStream().getFlowRate("kg/hr"), gas, 1e-6);
    assertEquals(9000, gas + liquid, 9000e-6);
    assertEquals(original, template);
    assertEquals(drawing, graph.toJson());
  }

  /** A drawing conflict must not be masked by a later case overlay. */
  @Test
  void refusesConflictingSourcesAndPhases() {
    JsonObject valve = template.getAsJsonArray("process").get(3).getAsJsonObject();
    valve.addProperty("inlet", "HP.gasOut");
    blocked(project(), "conflicting inlet");
    valve.remove("inlet");
    inputs.getAsJsonArray("inputs").get(3).getAsJsonObject().addProperty("value", "gas");
    blocked(project(), "case conflicts");
  }

  /** Requires explicit agreement on the boundary, valve function and the order of mixer inputs. */
  @Test
  void requiresResolvedPaths() {
    assets.get("tie").putProperty("resolved", false);
    blocked(project(), "unresolved boundary");
    assets.get("tie").putProperty("resolved", true);
    assets.get("boost").putProperty("physicalCategory", "VALVE");
    blocked(project(), "expected a throttling valve");
    assets.get("boost").putProperty("physicalCategory", "EQUIPMENT");
    template.getAsJsonArray("process").get(1).getAsJsonObject().remove("inlets");
    blocked(project(), "ordered mixer");
  }

  /** No implicit bypass across an excluded valve. */
  @Test
  void refusesOmittedValveInPath() {
    add("block", Kind.EQUIPMENT, "Maintenance isolation").putProperty("physicalCategory", "VALVE");
    link("block", "outlet", "cool");
    blocked(project(), "cannot bypass");
  }

  /** An unmapped branch or a disconnected passive cycle must not silently disappear. */
  @Test
  void rejectsUnconsumedEdges() {
    add("extra", Kind.LINE, "Unmodelled branch");
    link("HP", "gasOut", "extra");
    blocked(project(), "no mapped destination");
  }

  /** One drawing continuation cannot silently combine separate material flows. */
  @Test
  void rejectsImplicitMixing() {
    link("LP", "liquidOut", "tie");
    blocked(project(), "one continuation");
  }

  /** Conflicting measurement sources are not a single pressure reading. */
  @Test
  void rejectsAmbiguousMeasurement() {
    edge("other", "tap", id("feed"), EngineeringEdge.Kind.MEASURES, "processMeasurement");
    blocked(project(), "ambiguous measurement");
  }

  /** Registers a segment whose endpoint IDs must agree with the graph. */
  private void addSegment() {
    graph.addNode(new EngineeringNode("segment", Kind.PIPE_SEGMENT, "s", "s").putProperty("connectionType", "MATERIAL")
        .putProperty("sourceEndpointId", "out").putProperty("targetEndpointId", "in"));
  }

  /** Connects the first sheet's liquid outlet to the registered segment and boundary inlet. */
  private void connectSegment() {
    EngineeringNode port = new EngineeringNode("out", Kind.NOZZLE, "out", "out").putProperty("portName", "liquidOut")
        .putProperty("direction", "OUTLET").putProperty("connectionType", "MATERIAL");
    graph.addNode(port);
    graph.addNode(new EngineeringNode("in", Kind.PORT, "in", "in").putProperty("portName", "inlet")
        .putProperty("direction", "INLET").putProperty("connectionType", "MATERIAL"));
    edge("from", id("HP"), "out", EngineeringEdge.Kind.HAS_PORT, "liquidOut");
    edge("to", id("tie"), "in", EngineeringEdge.Kind.HAS_PORT, "inlet");
    edge("start", "out", "segment", EngineeringEdge.Kind.PROCESS_FLOW, "source");
    edge("end", "segment", "in", EngineeringEdge.Kind.PROCESS_FLOW, "target");
  }

  /** Both representations of a material path must agree, including the endpoint names. */
  @Test
  void checksExpandedSegment() {
    addSegment();
    blocked(project(), "sourceEndpointId");
    connectSegment();
    EngineeringNode port = graph.getNode("out").putProperty("portName", "gasOut");
    blocked(project(), "inconsistent port name");
    port.putProperty("portName", "liquidOut");
    assertTrue(project().isSuccess());
    graph.getNode("segment").putProperty("targetEndpointId", "out");
    blocked(project(), "targetEndpointId");
  }

  /**
   * Varies one declaration at a time so a second conflicting field cannot hide a missing check.
   *
   * @param node passive path member
   * @param edgeId direct material edge identifying the affected path
   */
  private void checkContradictions(EngineeringNode node, String edgeId) {
    Map<String, String> fields = Map.of("physicalCategory", "VALVE", "NormalPosition", "Closed", "normalPosition",
        "Closed", "javaClass", "neqsim.process.equipment.valve.ThrottlingValve");
    fields.forEach((key, value) -> rejectDeclaration(node, edgeId, key, value));
    rejectDeclaration(node, edgeId, "NormalPosition", "Open");
    for (String role : new String[] {"CONTROL_VALVE", "ISOLATION_VALVE", "SHUTDOWN_VALVE", "BLOWDOWN_VALVE",
        "CHECK_VALVE", "SAFETY_RELIEF_VALVE", "RUPTURE_DISK", "BLIND_FLANGE", "SPECTACLE_BLIND", "UNKNOWN"}) {
      rejectDeclaration(node, edgeId, "pidElementType", role);
    }
  }

  /**
   * Checks persisted evidence and confirms the diagnostic locates the conflict without publishing a model.
   *
   * @param node passive path member
   * @param edgeId matching edge
   * @param key property to change
   * @param value incompatible declaration
   */
  private void rejectDeclaration(EngineeringNode node, String edgeId, String key, String value) {
    node.putProperty(key, value);
    EngineeringGraph restored = EngineeringGraph.fromJson(graph.toJson());
    node.putProperty(key, null);
    SimulationResult result = SteadyStateIntake.prepareFromGraph(template, new EngineeringCaseSheet(inputs), restored,
        omissions);
    blocked(result, node.getId());
    String errors = result.getErrors().toString();
    assertTrue(errors.contains(edgeId) && errors.contains(key), errors);
  }

  /** An omission reason does not make in-line equipment passive. */
  @Test
  void refusesEquipmentOnContinuations() {
    checkContradictions(assets.get("tie"), "tie-pipe");
    checkContradictions(assets.get("pipe"), "pipe-letdown");
  }

  /** The direct material edge cannot override a contradiction in the detailed representation. */
  @Test
  void refusesEquipmentOnDetailedPath() {
    addSegment();
    connectSegment();
    for (String member : new String[] {"segment", "out", "in"}) {
      checkContradictions(graph.getNode(member), "HP-tie");
    }
  }

  /** A closed standby valve has no path. Passive declarations and an open valve's fail action are retained. */
  @Test
  void preservesPassiveEvidenceAndStandbyIsolation() {
    addSegment();
    connectSegment();
    assets.get("tie").putProperty("pidElementType", "OFF_PAGE_CONNECTOR");
    assets.get("pipe").putProperty("physicalCategory", "LINE").putProperty("javaClass",
        "neqsim.process.equipment.stream.Stream");
    assets.get("pipe").putProperty("pidElementType", "INSULATION");
    graph.getNode("segment").putProperty("pidElementType", "SPEC_BREAK").putProperty("physicalCategory", "LINE");
    graph.getNode("out").putProperty("pidElementType", "NOZZLE");
    assets.get("letdown").putProperty("NormalPosition", "Open").putProperty("FailPosition", "Closed");
    add("standby", Kind.EQUIPMENT, "Standby isolation").putProperty("pidElementType", "SHUTDOWN_VALVE")
        .putProperty("NormalPosition", "Closed");
    String before = graph.toJson();
    SimulationResult result = project();
    assertTrue(result.isSuccess(), result::toString);
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    assertEquals("Standby isolation", evidence.getAsJsonObject("omissions").get(id("standby")).getAsString());
    assertEquals("HP.liquidOut", evidence.getAsJsonObject("measurements").get(id("PI")).getAsString());
    assertEquals(before, graph.toJson());

    // A resolved tie and the existing omission reason must not mask conflicting valve data on the next sheet.
    assets.get("pipe").putProperty("physicalCategory", "VALVE").putProperty("pidElementType", "SHUTDOWN_VALVE")
        .putProperty("NormalPosition", "Closed");
    blocked(project(), "pipe-letdown");
  }

  /** A tap without a measured line cannot be silently dropped from evidence. */
  @Test
  void rejectsOrphanTap() {
    graph.addNode(new EngineeringNode("spare", Kind.PROCESS_TAP, "spare", "Spare tap"));
    blocked(project(), "disconnected measurement tap");
  }

  /** The three-phase drawing selects three distinct live nozzles, independent of asset insertion order. */
  @Test
  void projectsThreePhaseNozzles() {
    JsonObject model = fixture("three-phase");
    model.getAsJsonArray("process").get(1).getAsJsonObject().remove("inlet");
    EngineeringGraph drawing = new EngineeringGraph("public", "A");
    EngineeringAssetIdentity feed = new EngineeringAssetIdentity("example", "F").bind("turndown", "feed");
    EngineeringAssetIdentity vessel = new EngineeringAssetIdentity("example", "V").bind("turndown", "V101");
    drawing.addNode(vessel.toNode(Kind.EQUIPMENT, "V", "Vessel")).addNode(feed.toNode(Kind.LINE, "F", "Feed"));
    drawing.addEdge(new EngineeringEdge("feed", feed.getNodeId(), vessel.getNodeId(), EngineeringEdge.Kind.CONNECTS_TO,
        "MATERIAL:outlet:inlet"));
    for (String port : new String[] {"waterOut", "oilOut", "gasOut"}) {
      JsonObject heater = JsonParser.parseString("{\"type\":\"Heater\",\"properties\":{\"outTemperature\":315}}")
          .getAsJsonObject();
      heater.addProperty("name", port);
      model.getAsJsonArray("process").add(heater);
      EngineeringAssetIdentity outlet = new EngineeringAssetIdentity("example", port).bind("turndown", port);
      drawing.addNode(outlet.toNode(Kind.EQUIPMENT, port, port));
      drawing.addEdge(new EngineeringEdge(port, vessel.getNodeId(), outlet.getNodeId(),
          EngineeringEdge.Kind.CONNECTS_TO, "MATERIAL:" + port + ":inlet"));
    }
    while (inputs.getAsJsonArray("inputs").size() > 1) {
      inputs.getAsJsonArray("inputs").remove(1);
    }
    SimulationResult result = SteadyStateIntake.prepareFromGraph(model, new EngineeringCaseSheet(inputs),
        EngineeringGraph.fromJson(drawing.toJson()), java.util.Collections.emptyMap());
    assertTrue(result.isSuccess(), result::toString);
    ProcessSystem process = result.getProcessSystem();
    ThreePhaseSeparator separator = (ThreePhaseSeparator) process.getUnit("V101");
    assertSame(separator.getGasOutStream(), process.getUnit("gasOut").getInletStreams().get(0));
    assertSame(separator.getOilOutStream(), process.getUnit("oilOut").getInletStreams().get(0));
    assertSame(separator.getWaterOutStream(), process.getUnit("waterOut").getInletStreams().get(0));
    process.run();
    double products = separator.getGasOutStream().getFlowRate("kg/hr")
        + separator.getOilOutStream().getFlowRate("kg/hr") + separator.getWaterOutStream().getFlowRate("kg/hr");
    assertEquals(9000, products, 9000e-6);
  }
}
