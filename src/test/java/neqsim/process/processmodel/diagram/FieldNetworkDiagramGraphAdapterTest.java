package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.equipment.network.FieldNetworkTopology;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.FlowDirection;
import neqsim.process.equipment.network.FieldNetworkTopology.NodeRole;
import neqsim.process.equipment.network.FieldNetworkTopology.Service;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests for the canonical field-network to engineering-graph projection. */
class FieldNetworkDiagramGraphAdapterTest {
  /** Project production and injection identities without changing topology or hydraulic fidelity. */
  @Test
  void projectsMixedFidelityProductionAndInjectionDeterministically() {
    FieldNetworkTopology topology = mixedFieldTopology();
    String definitionBefore = topology.toJson();

    FieldNetworkDiagramGraphAdapter.Result first = FieldNetworkDiagramGraphAdapter.fromFieldNetworkTopology(topology,
        "FIELD-A", "A");
    FieldNetworkDiagramGraphAdapter.Result replay = FieldNetworkDiagramGraphAdapter
        .fromFieldNetworkTopology(topology.copyDefinition(), "FIELD-A", "A");

    assertTrue(first.isComplete(), first.getDiagnostics().toString());
    assertEquals(16, first.getNodeCount());
    assertEquals(24, first.getEdgeCount());
    assertEquals(first.getFingerprint(), replay.getFingerprint());
    assertEquals(first.getGraphJson(), replay.getGraphJson());
    assertEquals(definitionBefore, topology.toJson(), "read-only projection changed the canonical topology");

    EngineeringGraph graph = first.getGraph();
    EngineeringNode productionWell = findByFieldIdentity(graph, "prod-well");
    EngineeringNode template = findByFieldIdentity(graph, "template");
    EngineeringNode productionFlowline = findByFieldIdentity(graph, "production-flowline");
    EngineeringNode productionRiser = findByFieldIdentity(graph, "production-riser");
    EngineeringNode injectionLine = findByFieldIdentity(graph, "injection-line");

    assertEquals(EngineeringNode.Kind.BOUNDARY, productionWell.getKind());
    assertEquals("XT-101", productionWell.getProperties().get("equipmentTag"));
    assertEquals(EngineeringNode.Kind.EQUIPMENT, template.getKind());
    assertEquals("BEGGS_BRILL", productionFlowline.getProperties().get("hydraulicModel"));
    assertEquals("TWO_FLUID", productionRiser.getProperties().get("hydraulicModel"));
    assertEquals("DARCY_WEISBACH", injectionLine.getProperties().get("hydraulicModel"));
    assertEquals("INJECTION", injectionLine.getProperties().get("fieldService"));
    assertEquals("PIPELINE", injectionLine.getProperties().get("fieldEdgeRole"));
    assertTrue(graph.getNode(String.valueOf(injectionLine.getProperties().get("sourceEndpointId"))) != null);
    assertTrue(graph.getNode(String.valueOf(injectionLine.getProperties().get("targetEndpointId"))) != null);
    assertEquals("MATERIAL", injectionLine.getProperties().get("connectionType"));
    assertEquals(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL,
        topology.getHydraulicNetwork().getEffectiveHydraulicModelType("production-flowline"));
    assertEquals(LoopedPipeNetwork.PipeModelType.TWO_FLUID,
        topology.getHydraulicNetwork().getEffectiveHydraulicModelType("production-riser"));
  }

  /** Preserve fail-closed field validation findings in the agent/diagram-facing result. */
  @Test
  void reportsIncompleteProjectionForUnclassifiedHydraulicObjects() {
    LoopedPipeNetwork network = new LoopedPipeNetwork("incomplete field");
    network.addJunctionNode("typed-node");
    network.addJunctionNode("untyped-node");
    network.addPipe("typed-node", "untyped-node", "untyped-edge", 100.0, 0.2);
    FieldNetworkTopology topology = new FieldNetworkTopology(network);
    topology.registerExistingNode("typed-node", "TM-101", NodeRole.TEMPLATE, Service.PRODUCTION);

    FieldNetworkDiagramGraphAdapter.Result result = FieldNetworkDiagramGraphAdapter.fromFieldNetworkTopology(topology,
        "FIELD-B", "A");

    assertFalse(result.isComplete());
    assertTrue(hasDiagnostic(result, "UNCLASSIFIED_NODE"));
    assertTrue(hasDiagnostic(result, "UNCLASSIFIED_EDGE"));
  }

  private FieldNetworkTopology mixedFieldTopology() {
    FieldNetworkTopology topology = new FieldNetworkTopology("mixed SURF network");
    topology.getHydraulicNetwork().setFluidTemplate(gas());
    topology.getHydraulicNetwork().setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);

    topology.addPressureSource("prod-well", "XT-101", NodeRole.PRODUCTION_WELL, Service.PRODUCTION, 150.0, 3600.0,
        -300.0);
    topology.addJunction("template", "TM-101", NodeRole.TEMPLATE, Service.PRODUCTION, -300.0);
    topology.addFixedPressureSink("host", "HOST-01", NodeRole.HOST, Service.PRODUCTION, 40.0, 0.0);
    topology.addPipe("production-flowline", "FL-101", EdgeRole.FLOWLINE, Service.PRODUCTION, FlowDirection.FROM_TO,
        "prod-well", "production", "template", "slot-1", 5000.0, 0.25, LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
    topology.addPipe("production-riser", "RI-101", EdgeRole.RISER, Service.PRODUCTION, FlowDirection.FROM_TO,
        "template", "export", "host", "arrival", 1200.0, 0.30, LoopedPipeNetwork.PipeModelType.TWO_FLUID);

    topology.addPressureSource("injection-source", "P-201", NodeRole.INJECTION_SOURCE, Service.INJECTION, 180.0, 3600.0,
        0.0);
    topology.addDemandSink("injector", "XT-201", NodeRole.INJECTION_WELL, Service.INJECTION, 3600.0, -300.0);
    topology.addPipe("injection-line", "WI-201", EdgeRole.PIPELINE, Service.INJECTION, FlowDirection.FROM_TO,
        "injection-source", "discharge", "injector", "injection", 6500.0, 0.20,
        LoopedPipeNetwork.PipeModelType.DARCY_WEISBACH);
    return topology;
  }

  private SystemInterface gas() {
    SystemInterface fluid = new SystemSrkEos(298.15, 100.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("ethane", 0.05);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private EngineeringNode findByFieldIdentity(EngineeringGraph graph, String identity) {
    for (Map.Entry<String, EngineeringNode> entry : graph.getNodes().entrySet()) {
      EngineeringNode node = entry.getValue();
      if (identity.equals(node.getProperties().get("fieldIdentity"))) {
        return node;
      }
    }
    return fail("Missing engineering node for field identity " + identity);
  }

  private boolean hasDiagnostic(FieldNetworkDiagramGraphAdapter.Result result, String code) {
    for (FieldNetworkDiagramGraphAdapter.Diagnostic diagnostic : result.getDiagnostics()) {
      if (code.equals(diagnostic.getCode())) {
        return true;
      }
    }
    return false;
  }
}
