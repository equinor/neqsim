package neqsim.process.processmodel.diagram;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.engineering.model.EngineeringEdge;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringIds;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.engineering.model.EngineeringProvenance;
import neqsim.process.equipment.network.FieldNetworkTopology;
import neqsim.process.equipment.network.FieldNetworkTopology.FieldEdge;
import neqsim.process.equipment.network.FieldNetworkTopology.FieldNode;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.ValidationIssue;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkElementType;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkNode;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;

/**
 * Projects a canonical {@link FieldNetworkTopology} into the exchange-independent engineering graph.
 *
 * <p>
 * The adapter is read-only. It does not create another hydraulic topology, solve the network, change edge fidelity or
 * copy runtime equipment bindings. Field node and edge identifiers remain explicit properties on the engineering
 * objects, while the existing {@link EngineeringGraph} supplies deterministic identities for diagram, DEXPI and
 * agent-facing consumers.
 * </p>
 */
public final class FieldNetworkDiagramGraphAdapter {
  private FieldNetworkDiagramGraphAdapter() {
  }

  /** Severity of a structured field-topology adaptation diagnostic. */
  public enum Severity {
    /** Informational mapping detail. */
    INFO,
    /** Reviewable topology finding. */
    WARNING,
    /** Finding that prevents a complete engineering projection. */
    ERROR
  }

  /** Immutable structured diagnostic produced while projecting a field topology. */
  public static final class Diagnostic implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final Severity severity;
    private final String code;
    private final String identity;
    private final String message;

    private Diagnostic(Severity severity, String code, String identity, String message) {
      this.severity = severity;
      this.code = code;
      this.identity = identity;
      this.message = message;
    }

    /** @return diagnostic severity */
    public Severity getSeverity() {
      return severity;
    }

    /** @return stable machine-readable diagnostic code */
    public String getCode() {
      return code;
    }

    /** @return canonical field node or edge identity, or an empty string */
    public String getIdentity() {
      return identity;
    }

    /** @return remediation-oriented diagnostic message */
    public String getMessage() {
      return message;
    }
  }

  /** Immutable engineering-graph snapshot and adaptation diagnostics. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String graphJson;
    private final String fingerprint;
    private final int nodeCount;
    private final int edgeCount;
    private final List<Diagnostic> diagnostics;

    private Result(EngineeringGraph graph, List<Diagnostic> diagnostics) {
      graphJson = graph.toJson();
      fingerprint = String.valueOf(graph.toMap().get("fingerprint"));
      nodeCount = graph.getNodes().size();
      edgeCount = graph.getEdges().size();
      this.diagnostics = Collections.unmodifiableList(new ArrayList<Diagnostic>(diagnostics));
    }

    /** @return defensive copy of the canonical engineering graph */
    public EngineeringGraph getGraph() {
      return EngineeringGraph.fromJson(graphJson);
    }

    /** @return deterministic canonical engineering-graph JSON */
    public String getGraphJson() {
      return graphJson;
    }

    /** @return SHA-256 fingerprint of the canonical graph content */
    public String getFingerprint() {
      return fingerprint;
    }

    /** @return canonical engineering node count */
    public int getNodeCount() {
      return nodeCount;
    }

    /** @return canonical engineering relationship count */
    public int getEdgeCount() {
      return edgeCount;
    }

    /** @return immutable topology and adaptation diagnostics */
    public List<Diagnostic> getDiagnostics() {
      return diagnostics;
    }

    /** @return true when neither topology validation nor adaptation produced an error */
    public boolean isComplete() {
      for (Diagnostic diagnostic : diagnostics) {
        if (diagnostic.getSeverity() == Severity.ERROR) {
          return false;
        }
      }
      return true;
    }
  }

  /**
   * Project a typed field topology without running or modifying it.
   *
   * @param topology canonical typed view over the hydraulic network
   * @param projectId persistent field or project identifier
   * @param revision controlled source-model revision
   * @return immutable canonical engineering snapshot and diagnostics
   */
  public static Result fromFieldNetworkTopology(FieldNetworkTopology topology, String projectId, String revision) {
    if (topology == null) {
      throw new IllegalArgumentException("topology must not be null");
    }
    String controlledProjectId = requireText(projectId, "projectId");
    String controlledRevision = requireText(revision, "revision");
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    EngineeringGraph graph = new EngineeringGraph(controlledProjectId, controlledRevision);
    List<Diagnostic> diagnostics = topologyDiagnostics(topology.validate());

    String projectNodeId = EngineeringIds.nodeId(EngineeringNode.Kind.PROJECT, controlledProjectId);
    graph.addNode(
        new EngineeringNode(projectNodeId, EngineeringNode.Kind.PROJECT, controlledProjectId, controlledProjectId)
            .putProperty("source", "FIELD_NETWORK_TOPOLOGY").putProperty("engineeringState", "CALCULATED")
            .putProperty("approvalStatus", "REVIEW_REQUIRED")
            .addProvenance(new EngineeringProvenance("SIMULATION_MODEL", network.getName())
                .setMethod("Canonical field-network engineering projection").setApprovalStatus("REVIEW_REQUIRED")));

    String areaExternalKey = controlledProjectId + "/field-network/" + network.getName();
    String areaNodeId = EngineeringIds.nodeId(EngineeringNode.Kind.AREA, areaExternalKey);
    graph.addNode(new EngineeringNode(areaNodeId, EngineeringNode.Kind.AREA, areaExternalKey, network.getName())
        .putProperty("areaName", network.getName()).putProperty("source", "FIELD_NETWORK_TOPOLOGY")
        .addProvenance(new EngineeringProvenance("FIELD_NETWORK_TOPOLOGY", network.getName())
            .setMethod("Typed field-network area projection")));
    addEdgeIfAbsent(graph, EngineeringEdge.Kind.CONTAINS, projectNodeId, areaNodeId, "fieldNetwork");

    Map<String, String> fieldNodeIds = new LinkedHashMap<String, String>();
    for (FieldNode fieldNode : topology.getNodes()) {
      NetworkNode hydraulicNode = network.getNode(fieldNode.getId());
      if (hydraulicNode == null) {
        diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_NETWORK_NODE_NOT_FOUND", fieldNode.getId(),
            "Typed field node is not present in the wrapped hydraulic network"));
        continue;
      }
      EngineeringNode.Kind kind = engineeringKind(fieldNode.getRole());
      String externalKey = areaExternalKey + "/node/" + fieldNode.getId();
      String nodeId = EngineeringIds.nodeId(kind, externalKey);
      EngineeringNode engineeringNode = new EngineeringNode(nodeId, kind, externalKey, fieldNode.getEquipmentTag())
          .putProperty("fieldIdentity", fieldNode.getId()).putProperty("equipmentTag", fieldNode.getEquipmentTag())
          .putProperty("fieldNodeRole", fieldNode.getRole().name())
          .putProperty("fieldService", fieldNode.getService().name())
          .putProperty("hydraulicNodeType", hydraulicNode.getType().name())
          .putProperty("elevation_m", Double.valueOf(hydraulicNode.getElevation()))
          .putProperty("pressureBoundary", Boolean.valueOf(hydraulicNode.isPressureFixed()))
          .putProperty("source", "FIELD_NETWORK_TOPOLOGY").putProperty("engineeringState", "CALCULATED")
          .putProperty("approvalStatus", "REVIEW_REQUIRED")
          .addProvenance(new EngineeringProvenance("FIELD_NETWORK_NODE", fieldNode.getId())
              .setMethod("Typed field node identity projection").setApprovalStatus("REVIEW_REQUIRED"));
      graph.addNode(engineeringNode);
      fieldNodeIds.put(fieldNode.getId(), nodeId);
      addEdgeIfAbsent(graph, EngineeringEdge.Kind.CONTAINS, areaNodeId, nodeId, "fieldNode");
    }

    Map<String, String> portIds = new LinkedHashMap<String, String>();
    for (FieldEdge fieldEdge : topology.getEdges()) {
      NetworkPipe pipe = network.getPipe(fieldEdge.getId());
      if (pipe == null) {
        diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_NETWORK_EDGE_NOT_FOUND", fieldEdge.getId(),
            "Typed field edge is not present in the wrapped hydraulic network"));
        continue;
      }
      String sourceNodeId = fieldNodeIds.get(pipe.getFromNode());
      String targetNodeId = fieldNodeIds.get(pipe.getToNode());
      if (sourceNodeId == null || targetNodeId == null) {
        diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_NETWORK_EDGE_ENDPOINT_NOT_FOUND", fieldEdge.getId(),
            "Field edge cannot be projected because a typed endpoint is missing"));
        continue;
      }

      String sourcePortId = ensurePort(graph, portIds, areaExternalKey, sourceNodeId, pipe.getFromNode(),
          fieldEdge.getFromPort(), fieldEdge.getFlowDirection(), true);
      String targetPortId = ensurePort(graph, portIds, areaExternalKey, targetNodeId, pipe.getToNode(),
          fieldEdge.getToPort(), fieldEdge.getFlowDirection(), false);

      String segmentExternalKey = areaExternalKey + "/edge/" + fieldEdge.getId();
      String segmentId = EngineeringIds.nodeId(EngineeringNode.Kind.PIPE_SEGMENT, segmentExternalKey);
      EngineeringNode segment = new EngineeringNode(segmentId, EngineeringNode.Kind.PIPE_SEGMENT, segmentExternalKey,
          fieldEdge.getEquipmentTag()).putProperty("fieldIdentity", fieldEdge.getId())
          .putProperty("equipmentTag", fieldEdge.getEquipmentTag())
          .putProperty("fieldEdgeRole", fieldEdge.getRole().name())
          .putProperty("fieldService", fieldEdge.getService().name())
          .putProperty("flowDirection", fieldEdge.getFlowDirection().name())
          .putProperty("sourceFieldNode", pipe.getFromNode()).putProperty("targetFieldNode", pipe.getToNode())
          .putProperty("sourcePort", fieldEdge.getFromPort()).putProperty("targetPort", fieldEdge.getToPort())
          .putProperty("networkElementType", pipe.getElementType().name())
          .putProperty("length_m", Double.valueOf(pipe.getLength()))
          .putProperty("insideDiameter_m", Double.valueOf(pipe.getDiameter()))
          .putProperty("roughness_m", Double.valueOf(pipe.getRoughness()))
          .putProperty("source", "FIELD_NETWORK_TOPOLOGY").putProperty("engineeringState", "CALCULATED")
          .putProperty("approvalStatus", "REVIEW_REQUIRED")
          .addProvenance(new EngineeringProvenance("FIELD_NETWORK_EDGE", fieldEdge.getId())
              .setMethod("Typed field edge identity projection").setApprovalStatus("REVIEW_REQUIRED"));
      if (isHydraulicPipe(pipe.getElementType())) {
        segment.putProperty("hydraulicModel", network.getEffectiveHydraulicModelType(fieldEdge.getId()).name());
      }
      graph.addNode(segment);
      addEdgeIfAbsent(graph, EngineeringEdge.Kind.CONTAINS, areaNodeId, segmentId, "fieldEdge");
      addEdgeIfAbsent(graph, EngineeringEdge.Kind.PROCESS_FLOW, sourcePortId, segmentId, "source");
      addEdgeIfAbsent(graph, EngineeringEdge.Kind.PROCESS_FLOW, segmentId, targetPortId, "target");
      addEdgeIfAbsent(graph, EngineeringEdge.Kind.CONNECTS_TO, sourceNodeId, targetNodeId, fieldEdge.getId());
    }

    return new Result(graph, diagnostics);
  }

  private static String ensurePort(EngineeringGraph graph, Map<String, String> portIds, String areaExternalKey,
      String ownerNodeId, String fieldNodeId, String portName, FlowDirection flowDirection, boolean source) {
    String key = fieldNodeId + "|" + portName;
    String existingId = portIds.get(key);
    String direction = flowDirection == FlowDirection.BIDIRECTIONAL ? "BIDIRECTIONAL" : source ? "OUTLET" : "INLET";
    if (existingId != null) {
      EngineeringNode existing = graph.getNode(existingId);
      Object existingDirection = existing.getProperties().get("direction");
      if (!direction.equals(existingDirection)) {
        existing.putProperty("direction", "BIDIRECTIONAL");
      }
      return existingId;
    }
    String externalKey = areaExternalKey + "/node/" + fieldNodeId + "/port/" + portName;
    String portId = EngineeringIds.nodeId(EngineeringNode.Kind.NOZZLE, externalKey);
    graph.addNode(new EngineeringNode(portId, EngineeringNode.Kind.NOZZLE, externalKey, portName)
        .putProperty("ownerNodeId", ownerNodeId).putProperty("fieldNodeIdentity", fieldNodeId)
        .putProperty("portName", portName).putProperty("direction", direction).putProperty("connectionType", "MATERIAL")
        .putProperty("source", "FIELD_NETWORK_TOPOLOGY")
        .addProvenance(new EngineeringProvenance("FIELD_NETWORK_PORT", fieldNodeId + "/" + portName)
            .setMethod("Typed field port projection")));
    portIds.put(key, portId);
    addEdgeIfAbsent(graph, EngineeringEdge.Kind.HAS_PORT, ownerNodeId, portId, portName);
    return portId;
  }

  private static EngineeringNode.Kind engineeringKind(NodeRole role) {
    switch (role) {
    case PRODUCTION_WELL:
    case INJECTION_WELL:
    case INJECTION_SOURCE:
    case HOST:
    case BROWNFIELD_TIE_IN:
      return EngineeringNode.Kind.BOUNDARY;
    case JUNCTION:
      return EngineeringNode.Kind.PROCESS_TAP;
    default:
      return EngineeringNode.Kind.EQUIPMENT;
    }
  }

  private static boolean isHydraulicPipe(NetworkElementType type) {
    return type == NetworkElementType.PIPE || type == NetworkElementType.MULTIPHASE_PIPE;
  }

  private static List<Diagnostic> topologyDiagnostics(List<ValidationIssue> issues) {
    List<Diagnostic> diagnostics = new ArrayList<Diagnostic>();
    for (ValidationIssue issue : issues) {
      Severity severity = issue.getSeverity() == FieldNetworkTopology.Severity.ERROR ? Severity.ERROR
          : Severity.WARNING;
      diagnostics.add(new Diagnostic(severity, issue.getCode(), issue.getIdentity(), issue.getMessage()));
    }
    return diagnostics;
  }

  private static void addEdgeIfAbsent(EngineeringGraph graph, EngineeringEdge.Kind kind, String sourceId,
      String targetId, String role) {
    String edgeId = EngineeringIds.edgeId(kind, sourceId, targetId, role);
    if (!graph.getEdges().containsKey(edgeId)) {
      graph.addEdge(new EngineeringEdge(edgeId, sourceId, targetId, kind, role));
    }
  }

  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value.trim();
  }
}
