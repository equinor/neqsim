package neqsim.process.processmodel.diagram;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.graph.ProcessEdge;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessNode;

/**
 * A display-only projection. Retain the original boundary edges (even parallel edges and recycles) and omit only the
 * specific connections inside a recognised block.
 *
 * @author NeqSim
 * @version 1.0
 */
final class ConceptualDiagram {
  /** Map from original graph nodes to their representative nodes in the projection. */
  private final Map<ProcessNode, ProcessNode> aliases = new IdentityHashMap<>();
  /** Display stage assigned to each representative node. */
  private final Map<ProcessNode, String> stages = new IdentityHashMap<>();
  /** Edges internal to recognized blocks and omitted from the conceptual diagram. */
  private final Set<ProcessEdge> internal = Collections.newSetFromMap(new IdentityHashMap<ProcessEdge, Boolean>());

  /**
   * Identify stages before attaching any inline valves to downstream blocks.
   *
   * @param graph original equipment graph
   */
  ConceptualDiagram(ProcessGraph graph) {
    for (ProcessNode node : graph.getNodes()) {
      if (node.getEquipment().getClass() == Compressor.class) {
        groupStage(node);
      }
    }
    for (ProcessNode node : graph.getNodes()) {
      if (node.getEquipment().getClass() == ThrottlingValve.class) {
        groupValve(node);
      }
    }
  }

  /**
   * Checks whether the original layout can be reused.
   *
   * @return true if every unit is still visible
   */
  boolean isEmpty() {
    return aliases.isEmpty();
  }

  /**
   * Finds the visible endpoint without changing the underlying stream.
   *
   * @param node original endpoint
   * @return block representative or the node itself
   */
  ProcessNode representative(ProcessNode node) {
    return aliases.getOrDefault(node, node);
  }

  /**
   * Looks up the tooltip for a compression block.
   *
   * @param node visible node
   * @return member names or null for an ordinary unit
   */
  String stageMembers(ProcessNode node) {
    return stages.get(node);
  }

  /**
   * Tests edge identity so that distinct boundary streams remain separate.
   *
   * @param edge original connection
   * @return true if the connection was absorbed into a block
   */
  boolean isInternal(ProcessEdge edge) {
    return internal.contains(edge);
  }

  /**
   * Checks that grouping will retain recycle and non-material edges.
   *
   * @param edge candidate connection
   * @return true for a forward material stream
   */
  private static boolean isForwardMaterial(ProcessEdge edge) {
    return edge.getEdgeType() == ProcessEdge.EdgeType.MATERIAL && !edge.isBackEdge() && edge.getStream() != null;
  }

  /**
   * Finds an unambiguous input.
   *
   * @param node downstream equipment
   * @return sole forward feed or null for ambiguous or missing inputs
   */
  private static ProcessEdge singleFeed(ProcessNode node) {
    if (node.getIncomingEdges().size() != 1) {
      return null;
    }
    ProcessEdge feed = node.getIncomingEdges().get(0);
    return isForwardMaterial(feed) ? feed : null;
  }

  /**
   * Groups a dedicated cooler, scrubber and compressor using the actual gas outlet.
   *
   * @param compressor candidate compressor
   */
  private void groupStage(ProcessNode compressor) {
    ProcessEdge gas = singleFeed(compressor);
    if (gas == null || gas.getSource().getEquipment().getClass() != Separator.class) {
      return;
    }
    ProcessNode scrubber = gas.getSource();
    Separator vessel = (Separator) scrubber.getEquipment();
    if (gas.getStream() != vessel.getGasOutStream()) {
      return;
    }
    for (ProcessEdge outlet : scrubber.getOutgoingEdges()) {
      if (outlet != gas && outlet.getStream() == gas.getStream()) {
        return;
      }
    }
    ProcessEdge inlet = singleFeed(scrubber);
    if (inlet == null || inlet.getSource().getEquipment().getClass() != Cooler.class) {
      return;
    }
    ProcessNode cooler = inlet.getSource();
    if (cooler.getOutgoingEdges().size() != 1) {
      return;
    }
    aliases.put(cooler, compressor);
    aliases.put(scrubber, compressor);
    internal.add(inlet);
    internal.add(gas);
    stages.put(compressor, cooler.getName() + " + " + scrubber.getName() + " + " + compressor.getName());
  }

  /**
   * Attaches an inline valve to a downstream unit without bypassing a ported exchanger.
   *
   * @param valve candidate throttling valve
   */
  private void groupValve(ProcessNode valve) {
    ProcessEdge inlet = singleFeed(valve);
    if (inlet == null || valve.getOutgoingEdges().size() != 1) {
      return;
    }
    ProcessEdge outlet = valve.getOutgoingEdges().get(0);
    ProcessNode target = representative(outlet.getTarget());
    if (!isForwardMaterial(outlet) || outlet.getTarget().getEquipment() instanceof ThrottlingValve
        || outlet.getTarget().getEquipment() instanceof neqsim.process.equipment.heatexchanger.HeatExchanger
        || target == representative(inlet.getSource())) {
      return;
    }
    aliases.put(valve, target);
    internal.add(outlet);
  }
}
