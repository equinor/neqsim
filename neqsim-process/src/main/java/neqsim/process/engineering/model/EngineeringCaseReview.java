package neqsim.process.engineering.model;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;

/**
 * Review proposal for results associated with two revisions of a registered engineering project. Connections may
 * transmit changes in either direction, including back pressure and feedback. Only explicit technical relationships
 * join components. Drawing membership and shared approvals do not. The caller supplies complete case sheets for both
 * snapshots and remains responsible for execution readiness, approval and storage of results.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class EngineeringCaseReview {
  private static final Set<EngineeringEdge.Kind> LINKS = EnumSet.of(EngineeringEdge.Kind.CONNECTS_TO,
      EngineeringEdge.Kind.HAS_PORT, EngineeringEdge.Kind.PROCESS_FLOW, EngineeringEdge.Kind.SIGNAL_FLOW,
      EngineeringEdge.Kind.ENERGY_FLOW, EngineeringEdge.Kind.PART_OF_LINE, EngineeringEdge.Kind.MEASURES,
      EngineeringEdge.Kind.PROTECTS, EngineeringEdge.Kind.APPLIES_TO, EngineeringEdge.Kind.GOVERNS,
      EngineeringEdge.Kind.DEPENDS_ON, EngineeringEdge.Kind.GENERATED_FROM, EngineeringEdge.Kind.CALCULATED_BY,
      EngineeringEdge.Kind.CONSUMED_BY_MODEL, EngineeringEdge.Kind.INVALIDATES);
  private final EngineeringGraphDiff diff;
  private final Map<String, Set<String>> previousTargets;
  private final Map<String, Set<String>> proposedTargets;
  private final Map<String, Set<String>> reasons = new TreeMap<>();
  private final Set<String> unresolved = new TreeSet<>();
  private final Set<String> retained = new TreeSet<>();
  private final Set<String> invalidated = new TreeSet<>();
  private final Set<String> held = new TreeSet<>();

  /**
   * Builds an independent review. An input change includes changes to evidence or units.
   *
   * @param previous baseline graph
   * @param proposed candidate graph for the same project
   * @param previousSheets baseline overlays, empty for a graph-only study
   * @param proposedSheets proposed overlays, empty for a graph-only study
   * @return proposed dispositions without modifying any supplied object
   * @throws IllegalArgumentException for invalid snapshots or duplicate case sheets
   */
  public static EngineeringCaseReview compare(EngineeringGraph previous, EngineeringGraph proposed,
      Collection<EngineeringCaseSheet> previousSheets, Collection<EngineeringCaseSheet> proposedSheets) {
    return new EngineeringCaseReview(previous, proposed, previousSheets, proposedSheets);
  }

  /**
   * Computes the complete proposal before publication.
   *
   * @param previous original graph
   * @param proposed revised graph
   * @param previousSheets original sheets
   * @param proposedSheets revised sheets
   */
  private EngineeringCaseReview(EngineeringGraph previous, EngineeringGraph proposed,
      Collection<EngineeringCaseSheet> previousSheets, Collection<EngineeringCaseSheet> proposedSheets) {
    diff = EngineeringGraphDiff.compare(previous, proposed);
    Map<String, Set<String>> links = new HashMap<>();
    Snapshot before = new Snapshot(previous, previousSheets, links);
    Snapshot after = new Snapshot(proposed, proposedSheets, links);
    // Retain only the case-to-name indexes, not the supplied graphs, sheets or live process.
    previousTargets = before.bindings;
    proposedTargets = after.bindings;
    trace(previous, proposed, links);
    Set<String> cases = new TreeSet<>(before.cases);
    cases.addAll(after.cases);
    for (String id : cases) {
      classify(id, before, after);
    }
    reasons.replaceAll((id, evidence) -> Collections.unmodifiableSet(evidence));
  }

  /**
   * Visits each affected component once across the union, including disconnected old endpoints.
   *
   * @param previous original graph
   * @param proposed revised graph
   * @param links bidirectional index across revisions
   */
  private void trace(EngineeringGraph previous, EngineeringGraph proposed, Map<String, Set<String>> links) {
    Set<String> visited = new HashSet<>();
    Queue<String> pending = new ArrayDeque<>();
    Set<String> impacted = diff.getImpactedNodeIds();
    for (String root : impacted) {
      if (!visited.add(root)) {
        continue;
      }
      Set<String> linkedCases = new HashSet<>();
      Set<String> changes = new TreeSet<>();
      pending.add(root);
      while (!pending.isEmpty()) {
        String node = pending.remove();
        if (impacted.contains(node)) {
          changes.add(node);
        }
        EngineeringGraph.collectCases(previous.getNode(node), linkedCases);
        EngineeringGraph.collectCases(proposed.getNode(node), linkedCases);
        for (String next : links.getOrDefault(node, Collections.emptySet())) {
          if (visited.add(next)) {
            pending.add(next);
          }
        }
      }
      if (linkedCases.isEmpty()) {
        unresolved.addAll(changes);
      }
      for (String id : linkedCases) {
        invalidated.add(id);
        reasons.computeIfAbsent(id, key -> new TreeSet<>()).add("GRAPH_CHANGE_AT:" + changes.iterator().next());
      }
    }
  }

  /**
   * Known changes take precedence over gaps in attribution.
   *
   * @param id case identifier
   * @param before original index
   * @param after revised index
   */
  private void classify(String id, Snapshot before, Snapshot after) {
    Set<String> evidence = reasons.computeIfAbsent(id, key -> new TreeSet<>());
    if (!before.cases.contains(id)) {
      evidence.add("NEW_CASE");
      invalidated.remove(id);
    } else if (!after.cases.contains(id)) {
      evidence.add("REMOVED_CASE");
      invalidated.add(id);
    } else if (before.recordInputChanges(id, after, evidence)) {
      invalidated.add(id);
    }
    if ((before.cases.contains(id) && !before.mapped(id)) || (after.cases.contains(id) && !after.mapped(id))) {
      evidence.add("INCOMPLETE_BINDINGS");
    }
    if (invalidated.contains(id)) {
      return;
    }
    if (!unresolved.isEmpty()) {
      evidence.add("UNATTRIBUTED_CHANGE");
    }
    if (evidence.isEmpty()) {
      retained.add(id);
      evidence.add("UNCHANGED");
    } else {
      held.add(id);
    }
  }

  /**
   * Checks both sides of a study comparison without allowing a name from a different case.
   *
   * @param caseId reviewed case
   * @param runtimeId exact executable element name
   * @return whether the case names this element in both revisions
   */
  boolean bindsBoth(String caseId, String runtimeId) {
    return previousTargets.getOrDefault(caseId, Collections.emptySet()).contains(runtimeId)
        && proposedTargets.getOrDefault(caseId, Collections.emptySet()).contains(runtimeId);
  }

  /**
   * Gets the underlying graph comparison, including changed and disconnected endpoints.
   *
   * @return graph difference
   */
  public EngineeringGraphDiff getGraphDiff() {
    return diff;
  }

  /**
   * Gets cases with changed evidence or technical dependencies.
   *
   * @return cases whose previous results are stale
   */
  public Set<String> getInvalidatedCaseIds() {
    return Collections.unmodifiableSet(invalidated);
  }

  /**
   * Gets registered cases eligible for retention subject to study preflight.
   *
   * @return candidate cases
   */
  public Set<String> getRetainedCaseIds() {
    return Collections.unmodifiableSet(retained);
  }

  /**
   * Gets cases needing manual attribution or initial calculation.
   *
   * @return cases for which reuse is undetermined
   */
  public Set<String> getHeldCaseIds() {
    return Collections.unmodifiableSet(held);
  }

  /**
   * Gets impacted nodes without reachable case evidence.
   *
   * @return identifiers requiring attribution
   */
  public Set<String> getUnresolvedNodeIds() {
    return Collections.unmodifiableSet(unresolved);
  }

  /**
   * Gets the decision basis including one impacted node per affected component.
   *
   * @return sorted evidence by case
   */
  public Map<String, Set<String>> getReasons() {
    return Collections.unmodifiableMap(reasons);
  }

  /**
   * Exports a review record without writing to the approval ledger.
   *
   * @return JSON evidence for human review
   */
  public String toJson() {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("graphDiff", diff.toMap());
    result.put("invalidatedCaseIds", invalidated);
    result.put("retainedCaseIds", retained);
    result.put("heldCaseIds", held);
    result.put("unresolvedNodeIds", unresolved);
    result.put("reasons", reasons);
    return new Gson().toJson(result);
  }

  /** Temporary indexes for one side of the review. */
  private static final class Snapshot {
    private final Set<String> cases = new HashSet<>();
    private final Map<String, Set<String>> bindings = new HashMap<>();
    private final Map<String, Map<String, Map<String, JsonObject>>> inputs = new HashMap<>();

    /**
     * Collects registered targets and indexes evidence by case, target and field.
     *
     * @param graph engineering snapshot
     * @param sheets unique cases
     * @param links shared technical adjacency
     */
    private Snapshot(EngineeringGraph graph, Collection<EngineeringCaseSheet> sheets, Map<String, Set<String>> links) {
      graph.validateAssetOccurrences();
      for (EngineeringNode node : graph.getNodes().values()) {
        EngineeringGraph.collectCases(node, cases);
        EngineeringAssetIdentity asset = node.getAssetIdentity();
        if (asset != null) {
          for (Map<String, String> binding : asset.getBindings()) {
            bindings.computeIfAbsent(binding.get("designCaseId"), key -> new HashSet<>()).add(binding.get("runtimeId"));
          }
        }
      }
      for (EngineeringEdge edge : graph.getEdges().values()) {
        if (LINKS.contains(edge.getKind())) {
          links.computeIfAbsent(edge.getSourceId(), key -> new HashSet<>()).add(edge.getTargetId());
          links.computeIfAbsent(edge.getTargetId(), key -> new HashSet<>()).add(edge.getSourceId());
        }
      }
      if (sheets == null) {
        throw new IllegalArgumentException("Case sheet collection is required");
      }
      for (EngineeringCaseSheet sheet : sheets) {
        if (sheet == null || inputs.containsKey(sheet.getCaseId())) {
          throw new IllegalArgumentException("Expected one non-null sheet per supplied case");
        }
        String id = sheet.getCaseId();
        cases.add(id);
        Map<String, Map<String, JsonObject>> targets = new HashMap<>();
        inputs.put(id, targets);
        for (JsonElement item : sheet.toJsonObject().getAsJsonArray("inputs")) {
          JsonObject row = item.getAsJsonObject();
          // Preserve the supplied numeric literal even outside the exact integer range of double.
          row.addProperty("value", row.get("value").toString());
          targets.computeIfAbsent(row.get("target").getAsString(), key -> new HashMap<>())
              .put(row.get("field").getAsString(), row);
        }
      }
    }

    /**
     * Records differing input locations without copying engineering values into the proposal.
     *
     * @param id shared case
     * @param after proposed snapshot
     * @param evidence case reasons
     * @return whether any input was added, edited or removed
     */
    private boolean recordInputChanges(String id, Snapshot after, Set<String> evidence) {
      Map<String, Map<String, JsonObject>> oldRows = inputs.getOrDefault(id, Collections.emptyMap());
      Map<String, Map<String, JsonObject>> newRows = after.inputs.getOrDefault(id, Collections.emptyMap());
      if (oldRows.equals(newRows)) {
        return false;
      }
      Set<String> targets = new HashSet<>(oldRows.keySet());
      targets.addAll(newRows.keySet());
      for (String target : targets) {
        Map<String, JsonObject> oldFields = oldRows.getOrDefault(target, Collections.emptyMap());
        Map<String, JsonObject> newFields = newRows.getOrDefault(target, Collections.emptyMap());
        Set<String> fields = new HashSet<>(oldFields.keySet());
        fields.addAll(newFields.keySet());
        for (String field : fields) {
          if (!Objects.equals(oldFields.get(field), newFields.get(field))) {
            evidence.add("SHEET_CHANGE:" + target + "." + field);
          }
        }
      }
      return true;
    }

    /**
     * Checks exact case-local identifiers. A sheet alone cannot prove the affected graph is complete.
     *
     * @param id case identifier
     * @return true when a runtime mapping exists for the case and each supplied target
     */
    private boolean mapped(String id) {
      return bindings.containsKey(id)
          && bindings.get(id).containsAll(inputs.getOrDefault(id, Collections.emptyMap()).keySet());
    }
  }
}
