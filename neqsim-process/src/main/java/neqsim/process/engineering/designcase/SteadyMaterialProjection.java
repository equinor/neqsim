package neqsim.process.engineering.designcase;

import static neqsim.process.engineering.designcase.SteadyStateIntake.check;
import static neqsim.process.engineering.designcase.SteadyStateIntake.text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.engineering.model.EngineeringNode.Kind;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.equipment.stream.Stream;

/**
 * Projects the direct material relationships used by EngineeringGraphBuilder. A passive line or an off-page
 * continuation has no independent state in this study. Contract it only when there is exactly one way through it. An
 * equipment omission never authorizes a bypass. The canonical process remains the only executable model.
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class SteadyMaterialProjection {
  private final JsonObject model;
  private final EngineeringGraph graph;
  private final Map<String, JsonObject> units = new LinkedHashMap<>();
  private final Map<String, String> runtime = new LinkedHashMap<>();
  private final Map<String, List<EngineeringEdge>> incoming = new HashMap<>();
  private final Map<String, String> sourcePorts = new HashMap<>();
  private final Map<String, String> owners = new HashMap<>();
  private final Map<String, String> starts = new HashMap<>();
  private final Map<String, String> ends = new HashMap<>();
  private final Set<String> traversed = new HashSet<>();
  private final Map<String, String> lineStreams = new HashMap<>();
  private final Map<String, String> segmentLinks = new HashMap<>();
  private final Map<String, Set<String>> controlledLines = new HashMap<>();
  private final Map<String, String> materialSources = new HashMap<>();
  private final JsonObject paths = new JsonObject();

  /**
   * Indexes the equipment list for projection or verification of explicitly supplied inlets.
   *
   * @param model detached canonical template or resolved model
   * @param graph merged register
   */
  SteadyMaterialProjection(JsonObject model, EngineeringGraph graph) {
    this.model = model;
    this.graph = graph;
    check(model.has("process") && model.get("process").isJsonArray(), "Expected a process array");
    for (JsonElement row : model.getAsJsonArray("process")) {
      JsonObject unit = row.getAsJsonObject();
      String name = text(unit, "name");
      check(units.put(name, unit) == null, "Duplicate unit " + name);
    }
  }

  /**
   * Supplies the template names for the common evidence check.
   *
   * @return runtime names
   */
  Set<String> names() {
    return Collections.unmodifiableSet(units.keySet());
  }

  /**
   * Creates canonical references and checks the case cannot silently replace the selected physical nozzle.
   *
   * @param sheet engineering case
   * @param evidence register bindings to augment with path and measurement traceability
   * @return resolved canonical definition
   */
  JsonObject resolve(EngineeringCaseSheet sheet, JsonObject evidence) {
    bind(evidence.getAsJsonObject("bindings"));
    indexLinks();
    for (Map.Entry<String, String> entry : runtime.entrySet()) {
      wire(entry.getKey(), entry.getValue());
    }
    for (String edge : sourcePorts.keySet()) {
      check(traversed.contains(edge), edge + ": material path has no mapped destination");
    }
    check(!paths.entrySet().isEmpty(), "No material paths");
    evidence.add("materialPaths", paths);
    evidence.addProperty("wiringSource", "REGISTER");
    recordMeasurements(evidence);
    JsonObject resolved = sheet.resolve(model);
    for (JsonElement row : resolved.getAsJsonArray("process")) {
      JsonObject unit = row.getAsJsonObject();
      String name = text(unit, "name");
      if (unit.has("inlet")) {
        check(unit.get("inlet").equals(units.get(name).get("inlet")), name + ": case conflicts with graph phase");
      }
    }
    return resolved;
  }

  /**
   * Checks the supplied subset of a register against already validated canonical inlets. Unlike projection, this route
   * does not require a drawing owner for every unit and never creates or replaces a connection.
   *
   * @param evidence detached case bindings and omissions to augment with verified measurements
   * @param inlets canonical inlet references by runtime name
   */
  void verifyExplicit(JsonObject evidence, Map<String, List<String>> inlets) {
    JsonObject bindings = evidence.getAsJsonObject("bindings");
    indexLinks();
    Set<String> claimed = new HashSet<>();
    for (EngineeringEdge edge : graph.getEdges().values()) {
      if (edge.getKind() == EngineeringEdge.Kind.MEASURES && bindings.has(edge.getTargetId())) {
        // A measured line must select one stream even when neither adjacent unit was registered.
        String id = edge.getTargetId();
        JsonArray targets = bindings.getAsJsonArray(id);
        check(targets.size() == 1, id + ": ambiguous line binding");
        String name = targets.get(0).getAsString();
        check("Stream".equals(text(units.get(name), "type")), id + ": expected a stream line");
        runtime.put(id, name);
      } else if (edge.getKind() == EngineeringEdge.Kind.CONNECTS_TO) {
        String ref = matchInlet(edge, bindings, inlets);
        // The steady profile allows each material reference to be consumed only once, including mixer inlets.
        check(claimed.add(ref), edge.getId() + ": duplicate material link for " + ref);
        materialSources.put(edge.getId(), ref);
      }
    }
    evidence.addProperty("wiringSource", "EXPLICIT_INLETS");
    recordMeasurements(evidence);
  }

  /**
   * Identifies the stream selected by a registered direct connection. An asset may represent several units, so count
   * matches across all source and consumer bindings instead of choosing the first name.
   *
   * @param edge supplied connection with an indexed source port
   * @param bindings case-local runtime names by registered ID
   * @param inlets validated canonical connections
   * @return unique canonical stream reference
   */
  private String matchInlet(EngineeringEdge edge, JsonObject bindings, Map<String, List<String>> inlets) {
    JsonArray sources = bindings.getAsJsonArray(edge.getSourceId());
    JsonArray consumers = bindings.getAsJsonArray(edge.getTargetId());
    check(sources != null && consumers != null, edge.getId() + ": unmapped material endpoint");
    String port = sourcePorts.get(edge.getId());
    String match = null;
    for (JsonElement source : sources) {
      String name = source.getAsString();
      boolean feed = "Stream".equals(text(units.get(name), "type"));
      check(!feed || "outlet".equals(port), edge.getId() + ": expected stream outlet");
      String ref = feed ? name : name + "." + port;
      for (JsonElement consumer : consumers) {
        if (inlets.get(consumer.getAsString()).contains(ref)) {
          check(match == null, edge.getId() + ": ambiguous material link");
          match = ref;
        }
      }
    }
    check(match != null, edge.getId() + ": missing material link");
    return match;
  }

  /**
   * Requires a unique asset for each runtime object. Shared tags and multiple occurrences are handled by identity.
   *
   * @param bindings registered case bindings
   */
  private void bind(JsonObject bindings) {
    Set<String> assigned = new HashSet<>();
    for (Map.Entry<String, JsonElement> item : bindings.entrySet()) {
      EngineeringNode node = graph.getNode(item.getKey());
      JsonArray targets = item.getValue().getAsJsonArray();
      check(targets.size() == 1, node.getId() + ": ambiguous runtime binding");
      String name = targets.get(0).getAsString();
      check(assigned.add(name), name + ": multiple registered owners");
      String type = text(units.get(name), "type");
      check(node.getKind() == Kind.EQUIPMENT || (node.getKind() == Kind.LINE && "Stream".equals(type)),
          name + ": expected equipment or a stream line");
      runtime.put(node.getId(), name);
    }
    for (String name : names()) {
      check(assigned.contains(name), name + ": missing registered owner");
    }
  }

  /** Indexes direct connections and the optional detailed port and segment representation of those same links. */
  private void indexLinks() {
    for (EngineeringEdge edge : graph.getEdges().values()) {
      String from = edge.getSourceId();
      String to = edge.getTargetId();
      switch (edge.getKind()) {
      case CONNECTS_TO:
        String[] role = edge.getRole().split(":", -1);
        check(role.length == 3 && "MATERIAL".equals(role[0]) && !role[1].isEmpty() && "inlet".equals(role[2]),
            edge.getId() + ": expected MATERIAL:sourcePort:inlet");
        incoming.computeIfAbsent(to, key -> new ArrayList<>()).add(edge);
        sourcePorts.put(edge.getId(), role[1]);
        break;
      case HAS_PORT:
        EngineeringNode endpoint = graph.getNode(to);
        if (endpoint.getKind() == Kind.PORT || endpoint.getKind() == Kind.NOZZLE) {
          check(edge.getRole().equals(endpoint.getProperties().get("portName")), to + ": inconsistent port name");
        }
        if (endpoint.getKind() == Kind.PROCESS_TAP) {
          check(edge.getRole().isEmpty() || "processTap".equals(edge.getRole()),
              edge.getId() + ": expected processTap owner");
        }
        check(owners.put(to, from) == null, to + ": multiple port owners");
        break;
      case PROCESS_FLOW:
        if ("source".equals(edge.getRole())) {
          check(graph.getNode(to).getKind() == Kind.PIPE_SEGMENT && starts.put(to, from) == null,
              edge.getId() + ": invalid segment source");
        } else {
          check("target".equals(edge.getRole()) && graph.getNode(from).getKind() == Kind.PIPE_SEGMENT
              && ends.put(from, to) == null, edge.getId() + ": invalid segment target");
        }
        break;
      case PART_OF_LINE:
        check(graph.getNode(from).getKind() == Kind.PIPE_SEGMENT && graph.getNode(to).getKind() == Kind.LINE
            && "controlledLine".equals(edge.getRole()), edge.getId() + ": invalid controlled line association");
        controlledLines.computeIfAbsent(to, key -> new TreeSet<>()).add(from);
        break;
      case SIGNAL_FLOW:
      case ENERGY_FLOW:
        throw new IllegalArgumentException(edge.getId() + ": unsupported coupling in material study");
      default:
        break;
      }
    }
    checkSegments();
  }

  /** Cross-checks detailed PROCESS_FLOW evidence against the authoritative direct links. */
  private void checkSegments() {
    Set<String> detailed = new HashSet<>();
    for (EngineeringNode segment : graph.getNodes().values()) {
      if (segment.getKind() == Kind.SIGNAL_CONNECTION || segment.getKind() == Kind.ENERGY_CONNECTION) {
        throw new IllegalArgumentException(segment.getId() + ": unsupported coupling in material study");
      }
      if (segment.getKind() != Kind.PIPE_SEGMENT) {
        continue;
      }
      String id = segment.getId();
      EngineeringNode from = endpoint(segment, starts.get(id), "sourceEndpointId", "OUTLET");
      EngineeringNode to = endpoint(segment, ends.get(id), "targetEndpointId", "INLET");
      check("inlet".equals(to.getProperties().get("portName")), id + ": invalid target port");
      boolean matched = false;
      for (EngineeringEdge edge : incoming.getOrDefault(owners.get(to.getId()), Collections.emptyList())) {
        if (edge.getSourceId().equals(owners.get(from.getId()))
            && sourcePorts.get(edge.getId()).equals(from.getProperties().get("portName"))) {
          check(detailed.add(edge.getId()), id + ": duplicate segment");
          check(!matched, id + ": ambiguous direct link");
          // The direct edge also stands for its detailed path. Neither representation may hide equipment.
          verifyPassive(segment, edge);
          verifyPassive(from, edge);
          verifyPassive(to, edge);
          segmentLinks.put(id, edge.getId());
          matched = true;
        }
      }
      check(matched, id + ": no matching direct link");
    }
  }

  /**
   * Checks the declarations consumed when a material path is reduced to one upstream stream. This reduction preserves
   * the thermodynamic state. A valve, even one normally open, requires a separate operating decision. Only inspect
   * members on the path so a documented, disconnected standby device remains permissible.
   *
   * @param node continuation, matched segment or endpoint
   * @param edge direct material edge represented by this member
   */
  private static void verifyPassive(EngineeringNode node, EngineeringEdge edge) {
    Map<String, Object> properties = node.getProperties();
    Kind kind = node.getKind();
    boolean pipe = kind == Kind.LINE || kind == Kind.PIPE_SEGMENT;
    Object category = properties.get("physicalCategory");
    Object role = properties.get("pidElementType");
    Object implementation = properties.get("javaClass");
    String conflict;
    if (category != null && !kind.name().equals(category) && !(pipe && "LINE".equals(category))) {
      conflict = "physicalCategory";
    } else if (role != null && !isPassiveRole(kind, role.toString())) {
      conflict = "pidElementType";
    } else if (implementation != null && !(kind == Kind.LINE && Stream.class.getName().equals(implementation))) {
      conflict = "javaClass";
    } else if (properties.containsKey("NormalPosition")) {
      conflict = "NormalPosition";
    } else if (properties.containsKey("normalPosition")) {
      conflict = "normalPosition";
    } else {
      return;
    }
    throw new IllegalArgumentException(node.getId() + " on " + edge.getId() + ": incompatible " + conflict + "="
        + properties.get(conflict) + " on passive " + kind);
  }

  /**
   * Recognizes drawing annotations that introduce no independent operation in the lossless material profile. An
   * insulation or specification change alone does not specify a heat duty or a pressure loss.
   *
   * @param kind graph member on the path
   * @param role declared P&amp;ID element name
   * @return whether the annotation is compatible with this member
   */
  private static boolean isPassiveRole(Kind kind, String role) {
    switch (kind) {
    case BOUNDARY:
      return PidElementType.OFF_PAGE_CONNECTOR.name().equals(role);
    case NOZZLE:
      return PidElementType.NOZZLE.name().equals(role);
    case LINE:
    case PIPE_SEGMENT:
      return PidElementType.SPEC_BREAK.name().equals(role) || PidElementType.INSULATION.name().equals(role);
    default:
      return false;
    }
  }

  /**
   * Requires endpoint metadata to describe the same directed material port as the graph edges.
   *
   * @param segment physical connection
   * @param portId endpoint from PROCESS_FLOW
   * @param key endpoint identifier property
   * @param direction required flow direction
   * @return owned endpoint
   */
  private EngineeringNode endpoint(EngineeringNode segment, String portId, String key, String direction) {
    EngineeringNode port = graph.getNode(portId);
    if (port == null) {
      throw new IllegalArgumentException(segment.getId() + ": missing " + key);
    }
    check((port.getKind() == Kind.PORT || port.getKind() == Kind.NOZZLE) && owners.containsKey(portId)
        && portId.equals(segment.getProperties().get(key))
        && "MATERIAL".equals(segment.getProperties().get("connectionType"))
        && "MATERIAL".equals(port.getProperties().get("connectionType"))
        && direction.equals(port.getProperties().get("direction")), segment.getId() + ": inconsistent " + key);
    verifyProperty(port, "equipmentTag", graph.getNode(owners.get(portId)).getExternalKey());
    return port;
  }

  /**
   * Cross-checks optional EngineeringGraphBuilder evidence against the linked drawing record. Absence keeps minimal
   * registers usable. A stale value cannot redirect a stable identity to a similarly named stream.
   *
   * @param node detailed endpoint or tap
   * @param field optional property
   * @param expected current register value
   */
  private static void verifyProperty(EngineeringNode node, String field, String expected) {
    Object value = node.getProperties().get(field);
    check(value == null || expected.equals(value), node.getId() + ": inconsistent " + field + ", expected " + expected);
  }

  /**
   * Derives a single inlet or validates the producer's explicit mixer ordering. A set alone cannot choose a mixer's
   * primary stream, so never infer order from drawing traversal.
   *
   * @param id asset id
   * @param name canonical unit name
   */
  private void wire(String id, String name) {
    JsonObject unit = units.get(name);
    String type = text(unit, "type");
    List<EngineeringEdge> links = incoming.getOrDefault(id, Collections.emptyList());
    if ("Stream".equals(type)) {
      check(links.isEmpty(), name + ": feed or tear cannot receive a material link");
      return;
    }
    Set<String> refs = new HashSet<>();
    for (EngineeringEdge edge : links) {
      check(refs.add(trace(edge, name)), name + ": duplicate inlet path");
    }
    if ("Mixer".equals(type)) {
      check(unit.has("inlets") && unit.get("inlets").isJsonArray(), name + ": supply ordered mixer inlets");
      for (JsonElement ref : unit.getAsJsonArray("inlets")) {
        check(refs.remove(ref.getAsString()), name + ": missing mixer path for " + ref);
      }
      check(refs.isEmpty(), name + ": extra mixer path");
    } else {
      check(refs.size() == 1, name + ": expected one material path");
      String ref = refs.iterator().next();
      check(!unit.has("inlet") || ref.equals(text(unit, "inlet")), name + ": conflicting inlet");
      unit.addProperty("inlet", ref);
    }
  }

  /**
   * Walks upstream across explicitly excluded passive assets. Each edge must be consumed once. This also rejects a
   * branch without a splitter, a closed passive ring and repeated use of a continuation.
   *
   * @param edge last link before the consumer
   * @param consumer runtime destination
   * @return canonical reference to the physical source
   */
  private String trace(EngineeringEdge edge, String consumer) {
    List<String> route = new ArrayList<>();
    List<String> passive = new ArrayList<>();
    while (true) {
      String id = edge.getSourceId();
      String port = sourcePorts.get(edge.getId());
      check(traversed.add(edge.getId()), edge.getId() + ": reused material link");
      route.add(edge.getId());
      if (runtime.containsKey(id)) {
        String name = runtime.get(id);
        boolean stream = "Stream".equals(text(units.get(name), "type"));
        check(!stream || "outlet".equals(port), id + ": invalid stream outlet");
        String ref = stream ? name : name + "." + port;
        Collections.reverse(route);
        JsonArray links = new JsonArray();
        for (String link : route) {
          links.add(link);
          if (!controlledLines.isEmpty()) {
            materialSources.put(link, ref);
          }
        }
        JsonObject path = new JsonObject();
        path.addProperty("source", ref);
        path.addProperty("consumer", consumer);
        path.add("edges", links);
        paths.add(route.get(0), path);
        for (String line : passive) {
          lineStreams.put(line, ref);
        }
        return ref;
      }
      EngineeringNode node = graph.getNode(id);
      check("outlet".equals(port) && (node.getKind() == Kind.LINE || node.getKind() == Kind.BOUNDARY),
          id + ": cannot bypass unmapped equipment");
      if (node.getKind() == Kind.BOUNDARY) {
        Object reference = node.getProperties().get("connectedDocumentReference");
        check(Boolean.TRUE.equals(node.getProperties().get("resolved")) && reference instanceof String
            && !reference.toString().trim().isEmpty(), id + ": unresolved boundary");
      }
      List<EngineeringEdge> upstream = incoming.getOrDefault(id, Collections.emptyList());
      check(upstream.size() == 1, id + ": expected one continuation");
      verifyPassive(node, edge);
      passive.add(id);
      edge = upstream.get(0);
    }
  }

  /**
   * Associates excluded indicators with a material stream without adding a consumer or inventing a controller.
   *
   * @param evidence detached preparation record for either inlet source
   */
  private void recordMeasurements(JsonObject evidence) {
    JsonObject details = new JsonObject();
    // A line number can cover several segments. Resolve the material state of every associated segment,
    // since a measurement spanning both sides of a pressure change has no unique physical interpretation.
    JsonObject result = new JsonObject();
    Set<String> taps = new HashSet<>();
    for (EngineeringEdge edge : graph.getEdges().values()) {
      if (edge.getKind() != EngineeringEdge.Kind.MEASURES) {
        continue;
      }
      String tap = edge.getSourceId();
      String instrument = owners.get(tap);
      String line = edge.getTargetId();
      String ref = runtime.getOrDefault(line, lineStreams.get(line));
      JsonArray segments = new JsonArray();
      JsonArray materialEdges = new JsonArray();
      for (String segment : controlledLines.getOrDefault(line, Collections.emptySet())) {
        String link = segmentLinks.get(segment);
        String source = materialSources.get(link);
        check(source != null, segment + ": missing material source");
        // An omitted line used exclusively as tap evidence must also represent a passive connection.
        if (!runtime.containsKey(line)) {
          verifyPassive(graph.getNode(line), graph.getEdges().get(link));
        }
        check(ref == null || ref.equals(source), line + ": conflicting stream at segment " + segment);
        ref = source;
        segments.add(segment);
        materialEdges.add(link);
      }
      check(graph.getNode(tap).getKind() == Kind.PROCESS_TAP && instrument != null
          && graph.getNode(instrument).getKind() == Kind.INSTRUMENT && graph.getNode(line).getKind() == Kind.LINE
          && ref != null && !result.has(instrument), edge.getId() + ": unresolved or ambiguous measurement");
      check(edge.getRole().isEmpty() || "processMeasurement".equals(edge.getRole()),
          edge.getId() + ": expected processMeasurement");
      EngineeringNode point = graph.getNode(tap);
      verifyProperty(point, "instrumentTag", graph.getNode(instrument).getExternalKey());
      verifyProperty(point, "streamTag", graph.getNode(line).getExternalKey());
      verifyProperty(point, "direction", "SENSE");
      JsonObject record = new JsonObject();
      record.addProperty("tapId", tap);
      record.addProperty("lineId", line);
      record.addProperty("measurementEdge", edge.getId());
      record.add("segmentIds", segments);
      record.add("materialEdges", materialEdges);
      details.add(instrument, record);
      taps.add(tap);
      result.addProperty(instrument, ref);
    }
    for (EngineeringNode node : graph.getNodes().values()) {
      if (node.getKind() == Kind.PROCESS_TAP) {
        check(taps.contains(node.getId()), node.getId() + ": disconnected measurement tap");
      }
    }
    evidence.add("measurements", result);
    evidence.add("measurementEvidence", details);
  }
}
