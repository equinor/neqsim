package neqsim.process.engineering.designcase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.engineering.model.EngineeringAssetIdentity;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringEdge.Kind;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.SimulationResult;

/**
 * Checks detailed register evidence on a synthetic pressure letdown with taps on opposite sides of the valve.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SteadyRegisterEvidenceTest {
  private final EngineeringGraph graph = new EngineeringGraph("public", "A");
  private final Map<String, String> omissions = new LinkedHashMap<>();
  private final JsonObject model = JsonParser.parseString("""
      {"fluid":{"model":"SRK","temperature":298.15,"pressure":40,"mixingRule":"classic",
      "components":{"methane":0.7,"n-heptane":0.3}},
      "process":[{"name":"feed","type":"Stream","properties":{"flowRate":[10000,"kg/hr"]}},
      {"name":"letdown","type":"ThrottlingValve","properties":{"outletPressure":10}},
      {"name":"LP","type":"Separator"}]}
      """).getAsJsonObject();
  private final EngineeringCaseSheet sheet = new EngineeringCaseSheet(JsonParser.parseString("""
      {"caseId":"normal","inputs":[{"target":"feed","field":"pressure","value":[4,"MPa"],
      "source":"synthetic","revision":"A","assumed":false,"approval":"REVIEW_REQUIRED"}]}
      """).getAsJsonObject());

  private final EngineeringNode feed = asset("L-10", EngineeringNode.Kind.LINE, "feed");
  private final EngineeringNode valve = asset("V-20", EngineeringNode.Kind.EQUIPMENT, "letdown")
      .putProperty("physicalCategory", "VALVE").putProperty("javaClass", ThrottlingValve.class.getName());
  private final EngineeringNode vessel = asset("D-30", EngineeringNode.Kind.EQUIPMENT, "LP");
  private final EngineeringNode indicator = asset("PI-20", EngineeringNode.Kind.INSTRUMENT, null);
  private final EngineeringNode tap = new EngineeringNode("tap", EngineeringNode.Kind.PROCESS_TAP, "sense", "sense")
      .putProperty("direction", "SENSE").putProperty("instrumentTag", "PI-20");

  /** Uses different drawing tags and runtime names to expose tag-based wiring. */
  SteadyRegisterEvidenceTest() {
    graph.addNode(tap);
    edge("owner", indicator.getId(), "tap", Kind.HAS_PORT, "processTap");
    segment("up", feed, valve);
    segment("down", valve, vessel);
  }

  /**
   * Creates a registered asset with an explicit binding or an exclusion.
   *
   * @param tag drawing tag
   * @param kind physical kind
   * @param unit runtime name or null for passive evidence
   * @return graph node
   */
  private EngineeringNode asset(String tag, EngineeringNode.Kind kind, String unit) {
    EngineeringAssetIdentity identity = new EngineeringAssetIdentity("public", tag).addOccurrence("P1", "01", tag);
    if (unit == null) {
      omissions.put(identity.getNodeId(), "Indication only");
    } else {
      identity.bind("normal", unit);
    }
    EngineeringNode node = identity.toNode(kind, tag, tag);
    graph.addNode(node);
    return node;
  }

  /**
   * Adds a typed graph relationship.
   *
   * @param id relationship key
   * @param from source id
   * @param to target id
   * @param kind semantic relation
   * @param role port or relation role
   */
  private void edge(String id, String from, String to, Kind kind, String role) {
    graph.addEdge(new EngineeringEdge(id, from, to, kind, role));
  }

  /**
   * Creates an owned port in the same convention as EngineeringGraphBuilder.
   *
   * @param id port key
   * @param owner registered asset
   * @param name port name
   * @return port key
   */
  private String port(String id, EngineeringNode owner, String name) {
    graph.addNode(new EngineeringNode(id, EngineeringNode.Kind.PORT, id, id)
        .putProperty("equipmentTag", owner.getExternalKey()).putProperty("connectionType", "MATERIAL")
        .putProperty("direction", "inlet".equals(name) ? "INLET" : "OUTLET").putProperty("portName", name));
    edge("owner-" + id, owner.getId(), id, Kind.HAS_PORT, name);
    return id;
  }

  /**
   * Provides both direct and expanded evidence for one physical path.
   *
   * @param id segment key
   * @param from producer
   * @param to consumer
   */
  private void segment(String id, EngineeringNode from, EngineeringNode to) {
    String source = port(id + "-out", from, "outlet");
    String target = port(id + "-in", to, "inlet");
    graph.addNode(
        new EngineeringNode(id, EngineeringNode.Kind.PIPE_SEGMENT, id, id).putProperty("sourceEndpointId", source)
            .putProperty("targetEndpointId", target).putProperty("connectionType", "MATERIAL"));
    edge(id + "-source", source, id, Kind.PROCESS_FLOW, "source");
    edge(id + "-target", id, target, Kind.PROCESS_FLOW, "target");
    edge(id + "-link", from.getId(), to.getId(), Kind.CONNECTS_TO, "MATERIAL:outlet:inlet");
  }

  /**
   * Associates the pressure indicator with a registered line.
   *
   * @param line measured line
   */
  private void measure(EngineeringNode line) {
    tap.putProperty("streamTag", line.getExternalKey());
    edge("reading", tap.getId(), line.getId(), Kind.MEASURES, "processMeasurement");
  }

  /**
   * Prepares the detached engineering case.
   *
   * @return unrun model or diagnostic
   */
  SimulationResult prepare() {
    return SteadyStateIntake.prepareFromGraph(model, sheet, graph, omissions);
  }

  /** Resolve a registered downstream line without adding a third material connection. */
  @Test
  void tracesControlledLineAcrossPressureLetdown() {
    EngineeringNode line = asset("L-20", EngineeringNode.Kind.LINE, null);
    measure(line);
    edge("drawing", "down", line.getId(), Kind.PART_OF_LINE, "controlledLine");
    String drawing = graph.toJson();
    SimulationResult result = prepare();
    assertTrue(result.isSuccess(), () -> result.getErrors().toString());
    assertNull(result.getReportJson());
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    assertEquals("letdown.outlet", evidence.getAsJsonObject("measurements").get(indicator.getId()).getAsString());
    assertEquals("down-link", evidence.getAsJsonObject("measurementEvidence").getAsJsonObject(indicator.getId())
        .getAsJsonArray("materialEdges").get(0).getAsString());
    assertEquals(2, evidence.getAsJsonObject("materialPaths").size());
    assertEquals(2, evidence.getAsJsonObject("omissions").size());
    assertEquals(drawing, graph.toJson());
    result.getProcessSystem().run();
    Separator lp = (Separator) result.getProcessSystem().getUnit("LP");
    // The pressure setpoint is 10 bara downstream. The upstream tap would read 4 MPa absolute.
    assertEquals(10.0, lp.getInletStreams().get(0).getPressure("bara"), 1e-9);
    double product = lp.getGasOutStream().getFlowRate("kg/hr") + lp.getLiquidOutStream().getFlowRate("kg/hr");
    assertEquals(10000.0, product, 1e-6);
  }

  /** A matching direct binding and segment are independent evidence for the same upstream state. */
  @Test
  void preservesBothIdentitiesForAnUpstreamTap() {
    measure(feed);
    edge("drawing", "up", feed.getId(), Kind.PART_OF_LINE, "controlledLine");
    SimulationResult result = prepare();
    assertTrue(result.isSuccess(), () -> result.getErrors().toString());
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    assertEquals("feed", evidence.getAsJsonObject("measurements").get(indicator.getId()).getAsString());
    JsonObject trace = evidence.getAsJsonObject("measurementEvidence").getAsJsonObject(indicator.getId());
    assertEquals("tap", trace.get("tapId").getAsString());
    assertEquals(feed.getId(), trace.get("lineId").getAsString());
    assertEquals("reading", trace.get("measurementEdge").getAsString());
    assertEquals("up", trace.getAsJsonArray("segmentIds").get(0).getAsString());
    assertEquals("up-link", trace.getAsJsonArray("materialEdges").get(0).getAsString());
  }

  /** A line association must originate at the segment, never directly at a valve. */
  @Test
  void rejectsMisplacedLineAssociation() {
    measure(feed);
    edge("wrong", valve.getId(), feed.getId(), Kind.PART_OF_LINE, "controlledLine");
    rejectBoth("invalid controlled line");
  }

  /** A line spanning two pressure states cannot locate a single measurement. */
  @Test
  void rejectsTwoDifferentSourcesForOneLine() {
    EngineeringNode line = asset("L-20", EngineeringNode.Kind.LINE, null);
    measure(line);
    edge("first", "up", line.getId(), Kind.PART_OF_LINE, "controlledLine");
    edge("second", "down", line.getId(), Kind.PART_OF_LINE, "controlledLine");
    rejectBoth("conflicting stream");
  }

  /** A direct binding cannot hide a conflicting segment association. */
  @Test
  void rejectsConflictingDirectAndDetailedSources() {
    measure(feed);
    edge("wrong", "down", feed.getId(), Kind.PART_OF_LINE, "controlledLine");
    rejectBoth("conflicting stream");
  }

  /** A declared specialized valve cannot be silently replaced by a generic throttling function. */
  @Test
  void checksDeclaredEquipmentClass() {
    measure(feed);
    valve.putProperty("javaClass", "example.ShutdownValve");
    rejectBoth("example.ShutdownValve");
    valve.putProperty("javaClass", ThrottlingValve.class.getName());
    assertTrue(prepare().isSuccess());
  }

  /** Check the drawing evidence against the register, independently of the runtime name. */
  @Test
  void rejectsStaleTapAndPortTags() {
    measure(feed);
    tap.putProperty("instrumentTag", "PI-other");
    rejectBoth("instrumentTag");
    tap.putProperty("instrumentTag", "PI-20").putProperty("streamTag", "L-other");
    rejectBoth("streamTag");
    tap.putProperty("streamTag", "L-10").putProperty("direction", "OUTLET");
    rejectBoth("direction");
    tap.putProperty("direction", "SENSE");
    graph.getNode("down-out").putProperty("equipmentTag", "V-other");
    rejectBoth("equipmentTag");
  }

  /** A disconnected signal declaration is still outside the steady material profile. */
  @Test
  void rejectsUnwiredSignalConnections() {
    measure(feed);
    graph.addNode(new EngineeringNode("sig", EngineeringNode.Kind.SIGNAL_CONNECTION, "sig", "signal"));
    rejectBoth("unsupported coupling");
  }

  /**
   * Prepares the same circuit on either side of the register completeness boundary.
   *
   * @param projectLinks true to project the material links from the register
   * @return construction result without execution
   */
  SimulationResult prepareRoute(boolean projectLinks) {
    if (projectLinks) {
      return prepare();
    }
    return prepareExplicit(graph);
  }

  /**
   * Retains the canonical wiring even when the register covers only a subset of the plant.
   *
   * @param register supplied register
   * @return detached preparation result
   */
  private SimulationResult prepareExplicit(EngineeringGraph register) {
    JsonObject wired = model.deepCopy();
    wired.getAsJsonArray("process").get(1).getAsJsonObject().addProperty("inlet", "feed");
    wired.getAsJsonArray("process").get(2).getAsJsonObject().addProperty("inlet", "letdown.outlet");
    return SteadyStateIntake.prepare(wired, sheet, register, omissions);
  }

  /**
   * Neither path may return a runnable process after a conflict.
   *
   * @param detail expected diagnostic fragment
   */
  private void rejectBoth(String detail) {
    String original = graph.toJson();
    for (boolean projectLinks : new boolean[] {false, true}) {
      SimulationResult result = prepareRoute(projectLinks);
      assertFalse(result.isSuccess(), detail);
      assertNull(result.getProcessSystem());
      assertTrue(result.getErrors().toString().contains(detail), () -> result.getErrors().toString());
    }
    assertEquals(original, graph.toJson());
  }

  /** An upstream pressure indication requires neither an LP register entry nor an inferred drawing connection. */
  @Test
  void checksPartialRegisterWithoutInventingPaths() {
    measure(feed);
    EngineeringGraph partial = new EngineeringGraph("public", "B").addNode(feed).addNode(indicator).addNode(tap)
        .addEdge(graph.getEdges().get("owner")).addEdge(graph.getEdges().get("reading"));
    String original = partial.toJson();
    SimulationResult result = prepareExplicit(partial);
    assertTrue(result.isSuccess(), result::toString);
    JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
    assertTrue(evidence.has("wiringSource"));
    assertEquals("EXPLICIT_INLETS", evidence.get("wiringSource").getAsString());
    assertFalse(evidence.has("materialPaths"));
    assertEquals("feed", evidence.getAsJsonObject("measurements").get(indicator.getId()).getAsString());
    assertEquals(0, evidence.getAsJsonObject("measurementEvidence").getAsJsonObject(indicator.getId())
        .getAsJsonArray("segmentIds").size());
    assertEquals(original, partial.toJson());
    assertFalse(SteadyStateIntake.prepareFromGraph(model, sheet, partial, omissions).isSuccess());
  }

  /** A missing instrument connection cannot be treated as a verified site on an otherwise valid line. */
  @Test
  void rejectsDisconnectedTapOnBothRoutes() {
    rejectBoth("disconnected measurement tap");
  }

  /** Omission does not allow a shutdown valve to serve as the measured line of a controlled segment. */
  @Test
  void rejectsConflictingMeasuredLineRole() {
    EngineeringNode line = asset("L-20", EngineeringNode.Kind.LINE, null).putProperty("pidElementType",
        "SHUTDOWN_VALVE");
    measure(line);
    edge("drawing", "down", line.getId(), Kind.PART_OF_LINE, "controlledLine");
    rejectBoth("down-link");
  }

  /** The explicit register cannot treat a unit name as a measured stream. */
  @Test
  void rejectsEquipmentBoundAsMeasuredStream() {
    measure(asset("L-20", EngineeringNode.Kind.LINE, "letdown"));
    SimulationResult result = prepareRoute(false);
    assertFalse(result.isSuccess());
    assertNull(result.getProcessSystem());
    assertTrue(result.getErrors().toString().contains("expected a stream line"));
  }

  /** A tap may not repeat a measurement or belong to two instruments. */
  @Test
  void rejectsRepeatedMeasurementsAndOwners() {
    measure(feed);
    edge("duplicate", "tap", feed.getId(), Kind.MEASURES, "processMeasurement");
    rejectBoth("ambiguous measurement");
    EngineeringNode other = asset("PI-21", EngineeringNode.Kind.INSTRUMENT, null);
    edge("second-owner", other.getId(), "tap", Kind.HAS_PORT, "processTap");
    rejectBoth("multiple port owners");
  }

  /** A canonical inlet cannot make a contradictory detailed segment or endpoint disappear. */
  @Test
  void rejectsValveHiddenInExplicitConnection() {
    measure(feed);
    graph.getNode("down").putProperty("pidElementType", "SHUTDOWN_VALVE");
    rejectBoth("down-link");
    graph.getNode("down").putProperty("pidElementType", null);
    graph.getNode("up-in").putProperty("NormalPosition", "Closed");
    rejectBoth("up-link");
  }

  /** Two direct records for the same canonical inlet are ambiguous even without detailed segments. */
  @Test
  void rejectsRepeatedDirectEvidence() {
    EngineeringGraph partial = new EngineeringGraph("public", "B").addNode(feed).addNode(valve).addNode(indicator)
        .addEdge(graph.getEdges().get("up-link"));
    SimulationResult accepted = prepareExplicit(partial);
    assertTrue(accepted.isSuccess(), accepted::toString);
    assertEquals(0, accepted.getMetadata().getAsJsonObject("engineeringIntake").getAsJsonObject("measurements").size());
    partial
        .addEdge(new EngineeringEdge("copy", feed.getId(), valve.getId(), Kind.CONNECTS_TO, "MATERIAL:outlet:inlet"));
    SimulationResult result = prepareExplicit(partial);
    assertFalse(result.isSuccess());
    assertNull(result.getProcessSystem());
    assertTrue(result.getErrors().toString().contains("duplicate material link"));
  }

  /** The measured stream and segment identities must be independent of the source of inlet definitions. */
  @Test
  void verifiesBothSidesOfLetdownAgainstExplicitInlets() {
    EngineeringNode line = asset("L-20", EngineeringNode.Kind.LINE, null);
    measure(line);
    edge("drawing", "down", line.getId(), Kind.PART_OF_LINE, "controlledLine");
    for (int pressure : new int[] {10, 12}) {
      model.getAsJsonArray("process").get(1).getAsJsonObject().getAsJsonObject("properties")
          .addProperty("outletPressure", pressure);
      SimulationResult projected = prepare();
      SimulationResult explicit = prepareRoute(false);
      assertTrue(projected.isSuccess(), projected::toString);
      assertTrue(explicit.isSuccess(), explicit::toString);
      JsonObject derived = projected.getMetadata().getAsJsonObject("engineeringIntake");
      JsonObject wired = explicit.getMetadata().getAsJsonObject("engineeringIntake");
      assertTrue(derived.has("wiringSource"));
      assertEquals("REGISTER", derived.get("wiringSource").getAsString());
      assertEquals(derived.get("measurementEvidence"), wired.get("measurementEvidence"));
      assertEquals(derived.get("measurements"), wired.get("measurements"));
      assertEquals("letdown.outlet", wired.getAsJsonObject("measurements").get(indicator.getId()).getAsString());
      explicit.getProcessSystem().run();
      ThrottlingValve throttle = (ThrottlingValve) explicit.getProcessSystem().getUnit("letdown");
      assertEquals(40.0, throttle.getInletStreams().get(0).getPressure("bara"), 1e-9);
      assertEquals(pressure, throttle.getOutletStream().getPressure("bara"), 1e-9);
    }
  }

  /** A class conflict must also block a caller that supplies its own material inlets. */
  @Test
  void rejectsSpecializedClassOnExplicitTopology() {
    measure(feed);
    valve.putProperty("javaClass", "example.ShutdownValve");
    rejectBoth("example.ShutdownValve");
  }

  /** Functional intent cannot be established from a generic valve class or a plausible pressure. */
  @Test
  void rejectsSpecialFunctionsEvenWithoutJavaClass() {
    measure(feed);
    valve.putProperty("javaClass", null);
    for (PidElementType role : new PidElementType[] {PidElementType.SHUTDOWN_VALVE, PidElementType.SAFETY_RELIEF_VALVE,
        PidElementType.BLOWDOWN_VALVE, PidElementType.RUPTURE_DISK, PidElementType.CHECK_VALVE,
        PidElementType.ISOLATION_VALVE}) {
      valve.putProperty("pidElementType", role.name());
      rejectBoth(role.name());
    }
    valve.putProperty("pidElementType", "UNRECOGNIZED");
    rejectBoth("pidElementType");
  }

  /** Normal operating position is distinct from an actuator's fail action. */
  @Test
  void rejectsClosedOrUncertainFlowPath() {
    measure(feed);
    valve.putProperty("NormalPosition", "Closed");
    rejectBoth("NormalPosition");
    valve.putProperty("NormalPosition", "unknown");
    rejectBoth("NormalPosition");
    valve.putProperty("NormalPosition", "Open").putProperty("normalPosition", "Closed");
    rejectBoth("normalPosition");
  }

  /** A role-bearing valve cannot point at a separator even without a category or implementation. */
  @Test
  void rejectsMisassignedValveFunction() {
    measure(feed);
    vessel.putProperty("pidElementType", PidElementType.CONTROL_VALVE.name());
    rejectBoth(vessel.getId());
    vessel.putProperty("pidElementType", null).putProperty("physicalCategory", "VALVE");
    rejectBoth("expected a throttling valve");
  }

  /** Both routes must preserve case-local evidence and the material balance over the pressure reduction. */
  @Test
  void recordsNormalControlValveAndClosesBalance() {
    measure(feed);
    valve.putProperty("pidElementType", PidElementType.CONTROL_VALVE.name()).putProperty("NormalPosition", "Open")
        .putProperty("failAction", "Closed");
    String original = graph.toJson();
    for (boolean projectLinks : new boolean[] {false, true}) {
      SimulationResult result = prepareRoute(projectLinks);
      assertTrue(result.isSuccess(), () -> result.getErrors().toString());
      JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake").getAsJsonObject("valveEvidence")
          .getAsJsonObject(valve.getId()).getAsJsonObject("letdown");
      assertEquals("CONTROL_VALVE", evidence.get("pidElementType").getAsString());
      assertEquals("Open", evidence.get("NormalPosition").getAsString());
      assertEquals(ThrottlingValve.class.getName(), evidence.get("javaClass").getAsString());
      result.getProcessSystem().run();
      Separator lp = (Separator) result.getProcessSystem().getUnit("LP");
      assertEquals(10.0, lp.getInletStreams().get(0).getPressure("bara"), 1e-9);
      double product = lp.getGasOutStream().getFlowRate("kg/hr") + lp.getLiquidOutStream().getFlowRate("kg/hr");
      assertEquals(10000.0, product, 1e-6);
    }
    assertEquals(original, graph.toJson());
  }

  /** A pressure difference is a loss, independent of the valve's fail action or drawing tag. */
  @Test
  void retainsLegacyThrottleWithoutInferringAControlLoop() {
    measure(feed);
    JsonObject properties = model.getAsJsonArray("process").get(1).getAsJsonObject().getAsJsonObject("properties");
    properties.remove("outletPressure");
    properties.add("deltaPressure", JsonParser.parseString("[2800,\"kPa\"]"));
    EngineeringNode spare = asset("PSV-90", EngineeringNode.Kind.EQUIPMENT, null).putProperty("pidElementType",
        PidElementType.SAFETY_RELIEF_VALVE.name());
    omissions.put(spare.getId(), "Standby relief branch outside normal flow");
    for (boolean projectLinks : new boolean[] {false, true}) {
      SimulationResult result = prepareRoute(projectLinks);
      assertTrue(result.isSuccess(), () -> result.getErrors().toString());
      JsonObject evidence = result.getMetadata().getAsJsonObject("engineeringIntake");
      assertTrue(evidence.getAsJsonObject("omissions").has(spare.getId()));
      JsonObject valves = evidence.getAsJsonObject("valveEvidence");
      assertEquals(1, valves.size());
      JsonObject detail = valves.getAsJsonObject(valve.getId()).getAsJsonObject("letdown");
      assertFalse(detail.has("pidElementType"));
      assertFalse(detail.has("NormalPosition"));
      result.getProcessSystem().run();
      Separator lp = (Separator) result.getProcessSystem().getUnit("LP");
      // The absolute feed pressure is 40 bara. A 2800 kPa differential is 28 bar.
      assertEquals(12.0, lp.getInletStreams().get(0).getPressure("bara"), 1e-9);
    }
  }
}
