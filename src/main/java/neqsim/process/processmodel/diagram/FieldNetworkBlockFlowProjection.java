package neqsim.process.processmodel.diagram;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.equipment.network.FieldNetworkTopology;

/**
 * Builds an assessed block-flow projection from the canonical field-network engineering graph.
 *
 * <p>
 * This is a read-only document projection. {@link FieldNetworkTopology} remains the topology and hydraulic owner,
 * {@link FieldNetworkDiagramGraphAdapter} remains the identity bridge, and {@link EngineeringBlockFlowProjection}
 * remains the shared block-flow implementation. The result records where every canonical field edge appears in the
 * block-flow graph and reports information intentionally omitted by the schematic profile.
 * </p>
 *
 * @author esolbra
 * @version 1.0
 */
public final class FieldNetworkBlockFlowProjection {
  private FieldNetworkBlockFlowProjection() {
  }

  /** Severity of a projection or assessment diagnostic. */
  public enum Severity {
    /** Informational mapping detail. */
    INFO,
    /** Review-required semantic loss. */
    WARNING,
    /** Error that prevents a complete projection. */
    ERROR
  }

  /** Immutable structured projection diagnostic. */
  public static final class Diagnostic implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final Severity severity;
    private final String code;
    private final String identity;
    private final String message;

    /**
     * Creates a diagnostic.
     *
     * @param severity diagnostic severity
     * @param code stable machine-readable code
     * @param identity canonical identity, or an empty string
     * @param message remediation-oriented message
     */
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

    /** @return canonical identity, or an empty string */
    public String getIdentity() {
      return identity;
    }

    /** @return remediation-oriented diagnostic message */
    public String getMessage() {
      return message;
    }
  }

  /** Immutable block-flow graph and source-edge traceability assessment. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String graphJson;
    private final String sourceFingerprint;
    private final Map<String, String> projectedLocationByFieldEdge;
    private final Map<String, Map<String, String>> fieldEdgeProperties;
    private final List<Diagnostic> diagnostics;

    /**
     * Creates an immutable result.
     *
     * @param graph projected graph
     * @param sourceFingerprint source engineering-graph fingerprint
     * @param projectedLocationByFieldEdge field edge to block or projected connection identity
     * @param fieldEdgeProperties retained source-edge properties
     * @param diagnostics structured diagnostics
     */
    private Result(EngineeringGraph graph, String sourceFingerprint, Map<String, String> projectedLocationByFieldEdge,
        Map<String, Map<String, String>> fieldEdgeProperties, List<Diagnostic> diagnostics) {
      graphJson = graph.toJson();
      this.sourceFingerprint = sourceFingerprint;
      this.projectedLocationByFieldEdge = Collections
          .unmodifiableMap(new LinkedHashMap<String, String>(projectedLocationByFieldEdge));
      Map<String, Map<String, String>> propertyCopy = new LinkedHashMap<String, Map<String, String>>();
      for (Map.Entry<String, Map<String, String>> entry : fieldEdgeProperties.entrySet()) {
        propertyCopy.put(entry.getKey(),
            Collections.unmodifiableMap(new LinkedHashMap<String, String>(entry.getValue())));
      }
      this.fieldEdgeProperties = Collections.unmodifiableMap(propertyCopy);
      this.diagnostics = Collections.unmodifiableList(new ArrayList<Diagnostic>(diagnostics));
    }

    /** @return fresh, independently editable block-flow graph */
    public EngineeringGraph getGraph() {
      return EngineeringGraph.fromJson(graphJson);
    }

    /** @return deterministic block-flow graph JSON */
    public String getGraphJson() {
      return graphJson;
    }

    /** @return fingerprint of the canonical source engineering graph */
    public String getSourceFingerprint() {
      return sourceFingerprint;
    }

    /** @return immutable field-edge to projected block or connection identity map */
    public Map<String, String> getProjectedLocationByFieldEdge() {
      return projectedLocationByFieldEdge;
    }

    /**
     * Returns source properties needed to assess hydraulic identity at the document boundary.
     *
     * @return immutable map keyed by canonical field edge identity
     */
    public Map<String, Map<String, String>> getFieldEdgeProperties() {
      return fieldEdgeProperties;
    }

    /** @return immutable structured diagnostics */
    public List<Diagnostic> getDiagnostics() {
      return diagnostics;
    }

    /** @return true when every canonical field edge is represented exactly once and no error exists */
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
   * Projects field nodes into declared process sections using canonical field identities.
   *
   * <p>
   * A field node omitted from {@code sectionByFieldNodeId} remains a separate block. Assigning several field nodes to
   * one section makes their connecting field edges internal to that block. No connectivity, direction, or grouping is
   * inferred from labels.
   * </p>
   *
   * @param topology canonical typed field network
   * @param projectId persistent field or project identifier
   * @param revision controlled source-model revision
   * @param sectionByFieldNodeId field-node identity to reviewed block-flow section name
   * @return assessed immutable block-flow projection
   * @throws IllegalArgumentException for null inputs or unknown field-node assignments
   */
  public static Result fromFieldNetworkTopology(FieldNetworkTopology topology, String projectId, String revision,
      Map<String, String> sectionByFieldNodeId) {
    if (sectionByFieldNodeId == null) {
      throw new IllegalArgumentException("sectionByFieldNodeId must not be null");
    }
    FieldNetworkDiagramGraphAdapter.Result canonical = FieldNetworkDiagramGraphAdapter
        .fromFieldNetworkTopology(topology, projectId, revision);
    EngineeringGraph source = canonical.getGraph();
    List<Diagnostic> diagnostics = copyDiagnostics(canonical);
    Map<String, EngineeringNode> sourceEdges = sourceEdges(source);
    if (!canonical.isComplete()) {
      diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_BFD_SOURCE_GRAPH_INCOMPLETE", "",
          "Block-flow projection is withheld until canonical field-topology errors are resolved"));
      return new Result(new EngineeringGraph(projectId + ":BFD", revision), canonical.getFingerprint(),
          new LinkedHashMap<String, String>(), fieldEdgeProperties(sourceEdges), diagnostics);
    }
    Map<String, String> sourceNodeByFieldIdentity = fieldNodeIds(source);
    Map<String, String> sectionBySourceNode = new TreeMap<String, String>();
    for (Map.Entry<String, String> entry : sectionByFieldNodeId.entrySet()) {
      String sourceNodeId = sourceNodeByFieldIdentity.get(entry.getKey());
      if (sourceNodeId == null) {
        throw new IllegalArgumentException("Unknown field node identity: " + entry.getKey());
      }
      sectionBySourceNode.put(sourceNodeId, entry.getValue());
    }
    EngineeringGraph projected = EngineeringBlockFlowProjection.fromGraph(source, sectionBySourceNode).toGraph();
    Map<String, String> locations = projectedLocations(projected, sourceEdges, diagnostics);
    Map<String, Map<String, String>> properties = fieldEdgeProperties(sourceEdges);
    if (locations.size() != sourceEdges.size()) {
      diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_BFD_EDGE_COVERAGE_INCOMPLETE", "",
          "Every canonical field edge must appear exactly once in a projected connection or internal block"));
    }
    diagnostics.add(new Diagnostic(Severity.WARNING, "FIELD_BFD_GEOMETRY_AGGREGATED", "",
        "The block-flow profile retains edge identities but omits route geometry and detailed equipment layout"));
    diagnostics.add(new Diagnostic(Severity.WARNING, "FIELD_BFD_RUNTIME_STATE_NOT_INCLUDED", "",
        "The identity projection contains no solved pressure, temperature, holdup, phase velocity, or transient state"));
    diagnostics.add(new Diagnostic(Severity.WARNING, "FIELD_BFD_DEXPI_EXCHANGE_NOT_ASSESSED", "",
        "This block-flow graph is DEXPI-ready source identity evidence; DEXPI XML exchange and rendered drawing quality require separate assessment"));
    return new Result(projected, canonical.getFingerprint(), locations, properties, diagnostics);
  }

  /**
   * Copies canonical adaptation diagnostics.
   *
   * @param canonical canonical field graph result
   * @return mutable diagnostic list
   */
  private static List<Diagnostic> copyDiagnostics(FieldNetworkDiagramGraphAdapter.Result canonical) {
    List<Diagnostic> result = new ArrayList<Diagnostic>();
    for (FieldNetworkDiagramGraphAdapter.Diagnostic diagnostic : canonical.getDiagnostics()) {
      Severity severity = diagnostic.getSeverity() == FieldNetworkDiagramGraphAdapter.Severity.ERROR ? Severity.ERROR
          : diagnostic.getSeverity() == FieldNetworkDiagramGraphAdapter.Severity.WARNING ? Severity.WARNING
              : Severity.INFO;
      result.add(new Diagnostic(severity, diagnostic.getCode(), diagnostic.getIdentity(), diagnostic.getMessage()));
    }
    return result;
  }

  /**
   * Indexes source owner nodes by field identity.
   *
   * @param graph canonical source graph
   * @return field identity to engineering node identity map
   */
  private static Map<String, String> fieldNodeIds(EngineeringGraph graph) {
    Map<String, String> result = new TreeMap<String, String>();
    for (EngineeringNode node : graph.getNodes().values()) {
      if (isOwner(node)) {
        Object identity = node.getProperties().get("fieldIdentity");
        if (identity != null) {
          result.put(identity.toString(), node.getId());
        }
      }
    }
    return result;
  }

  /**
   * Indexes canonical field-edge connection nodes.
   *
   * @param graph canonical source graph
   * @return source engineering connection identity to node map
   */
  private static Map<String, EngineeringNode> sourceEdges(EngineeringGraph graph) {
    Map<String, EngineeringNode> result = new TreeMap<String, EngineeringNode>();
    for (EngineeringNode node : graph.getNodes().values()) {
      if (node.getKind() == EngineeringNode.Kind.PIPE_SEGMENT && node.getProperties().containsKey("fieldIdentity")) {
        result.put(node.getId(), node);
      }
    }
    return result;
  }

  /**
   * Finds exactly one projected location for each source edge.
   *
   * @param projected block-flow graph
   * @param sourceEdges canonical source edge nodes
   * @param diagnostics diagnostic sink
   * @return field edge identity to projected location map
   */
  private static Map<String, String> projectedLocations(EngineeringGraph projected,
      Map<String, EngineeringNode> sourceEdges, List<Diagnostic> diagnostics) {
    Map<String, String> result = new TreeMap<String, String>();
    for (EngineeringNode node : projected.getNodes().values()) {
      collectLocations(node, "sourceConnectionIds", sourceEdges, result, diagnostics);
      collectLocations(node, "internalConnectionIds", sourceEdges, result, diagnostics);
    }
    return result;
  }

  /**
   * Collects source connection identities from one projected node property.
   *
   * @param projectedNode projected connection or block
   * @param property list property containing source connection identities
   * @param sourceEdges canonical source edge nodes
   * @param result field edge identity to projected location map
   * @param diagnostics diagnostic sink
   */
  private static void collectLocations(EngineeringNode projectedNode, String property,
      Map<String, EngineeringNode> sourceEdges, Map<String, String> result, List<Diagnostic> diagnostics) {
    Object value = projectedNode.getProperties().get(property);
    if (!(value instanceof List<?>)) {
      return;
    }
    for (Object sourceId : (List<?>) value) {
      EngineeringNode source = sourceEdges.get(String.valueOf(sourceId));
      if (source == null) {
        continue;
      }
      String fieldIdentity = String.valueOf(source.getProperties().get("fieldIdentity"));
      String previous = result.put(fieldIdentity, projectedNode.getId());
      if (previous != null) {
        diagnostics.add(new Diagnostic(Severity.ERROR, "FIELD_BFD_EDGE_DUPLICATED", fieldIdentity,
            "Canonical field edge appears in more than one projected block-flow location"));
      }
    }
  }

  /**
   * Retains source edge semantics needed to assess document fidelity.
   *
   * @param sourceEdges canonical source edge nodes
   * @return map keyed by canonical field edge identity
   */
  private static Map<String, Map<String, String>> fieldEdgeProperties(Map<String, EngineeringNode> sourceEdges) {
    Map<String, Map<String, String>> result = new TreeMap<String, Map<String, String>>();
    for (EngineeringNode edge : sourceEdges.values()) {
      Map<String, String> properties = new LinkedHashMap<String, String>();
      copyProperty(edge, properties, "equipmentTag");
      copyProperty(edge, properties, "fieldEdgeRole");
      copyProperty(edge, properties, "fieldService");
      copyProperty(edge, properties, "flowDirection");
      copyProperty(edge, properties, "hydraulicModel");
      result.put(String.valueOf(edge.getProperties().get("fieldIdentity")), properties);
    }
    return result;
  }

  /**
   * Copies one source property when present.
   *
   * @param source source node
   * @param target string property map
   * @param name property name
   */
  private static void copyProperty(EngineeringNode source, Map<String, String> target, String name) {
    Object value = source.getProperties().get(name);
    if (value != null) {
      target.put(name, value.toString());
    }
  }

  /**
   * Tests whether an engineering node owns field connectivity.
   *
   * @param node engineering node
   * @return true for equipment, boundary, line, or process-tap owners
   */
  private static boolean isOwner(EngineeringNode node) {
    return node.getKind() == EngineeringNode.Kind.EQUIPMENT || node.getKind() == EngineeringNode.Kind.BOUNDARY
        || node.getKind() == EngineeringNode.Kind.LINE || node.getKind() == EngineeringNode.Kind.PROCESS_TAP;
  }
}
