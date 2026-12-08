package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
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
import org.junit.jupiter.api.Test;

/** Tests the assessed canonical field-network block-flow projection. */
class FieldNetworkBlockFlowProjectionTest {
  /** Preserve every field edge once while retaining mixed hydraulic identity outside the schematic. */
  @Test
  void projectsProductionAndInjectionSectionsWithCompleteEdgeTraceability() {
    FieldNetworkTopology topology = mixedFieldTopology();
    String definitionBefore = topology.toJson();
    Map<String, String> sections = new LinkedHashMap<String, String>();
    sections.put("prod-well", "Production gathering");
    sections.put("template", "Production gathering");
    sections.put("host", "Host reception");
    sections.put("injection-source", "Injection supply");
    sections.put("injector", "Injection wells");

    FieldNetworkBlockFlowProjection.Result result = FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(topology,
        "FIELD-A", "A", sections);
    FieldNetworkBlockFlowProjection.Result replay = FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(topology,
        "FIELD-A", "A", sections);

    assertTrue(result.isComplete(), result.getDiagnostics().toString());
    assertEquals(result.getGraphJson(), replay.getGraphJson());
    assertEquals(result.getSourceFingerprint(), replay.getSourceFingerprint());
    assertEquals(definitionBefore, topology.toJson());
    assertEquals(3, result.getProjectedLocationByFieldEdge().size());
    assertTrue(result.getProjectedLocationByFieldEdge().get("production-flowline").startsWith("block:section:"));
    assertFalse(result.getProjectedLocationByFieldEdge().get("production-riser")
        .equals(result.getProjectedLocationByFieldEdge().get("injection-line")));
    assertEquals("BEGGS_BRILL", result.getFieldEdgeProperties().get("production-flowline").get("hydraulicModel"));
    assertEquals("TWO_FLUID", result.getFieldEdgeProperties().get("production-riser").get("hydraulicModel"));
    assertEquals("DARCY_WEISBACH", result.getFieldEdgeProperties().get("injection-line").get("hydraulicModel"));
    assertEquals("INJECTION", result.getFieldEdgeProperties().get("injection-line").get("fieldService"));
    assertTrue(hasDiagnostic(result, "FIELD_BFD_GEOMETRY_AGGREGATED"));
    assertTrue(hasDiagnostic(result, "FIELD_BFD_RUNTIME_STATE_NOT_INCLUDED"));
    assertTrue(hasDiagnostic(result, "FIELD_BFD_DEXPI_EXCHANGE_NOT_ASSESSED"));

    EngineeringGraph graph = result.getGraph();
    int blocks = 0;
    int projectedConnections = 0;
    for (EngineeringNode node : graph.getNodes().values()) {
      if (node.getKind() == EngineeringNode.Kind.EQUIPMENT) {
        blocks++;
      } else if (node.getKind() == EngineeringNode.Kind.PIPE_SEGMENT) {
        projectedConnections++;
      }
    }
    assertEquals(4, blocks);
    assertEquals(2, projectedConnections);
  }

  /** Reject assignments that are not exact canonical field-node identities. */
  @Test
  void rejectsUnknownFieldNodeAssignment() {
    Map<String, String> sections = new LinkedHashMap<String, String>();
    sections.put("not-a-node", "Unknown");
    assertThrows(IllegalArgumentException.class,
        () -> FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(mixedFieldTopology(), "FIELD-A", "A", sections));
  }

  /** Propagate fail-closed topology findings into the assessed document projection. */
  @Test
  void retainsIncompleteTopologyDiagnostics() {
    LoopedPipeNetwork network = new LoopedPipeNetwork("incomplete field");
    network.addJunctionNode("typed-node");
    network.addJunctionNode("untyped-node");
    network.addPipe("typed-node", "untyped-node", "untyped-edge", 100.0, 0.2);
    FieldNetworkTopology topology = new FieldNetworkTopology(network);
    topology.registerExistingNode("typed-node", "TM-101", NodeRole.TEMPLATE, Service.PRODUCTION);

    FieldNetworkBlockFlowProjection.Result result = FieldNetworkBlockFlowProjection.fromFieldNetworkTopology(topology,
        "FIELD-B", "A", new LinkedHashMap<String, String>());
    assertFalse(result.isComplete());
    assertTrue(hasDiagnostic(result, "UNCLASSIFIED_NODE"));
    assertTrue(hasDiagnostic(result, "UNCLASSIFIED_EDGE"));
    assertTrue(hasDiagnostic(result, "FIELD_BFD_SOURCE_GRAPH_INCOMPLETE"));
  }

  /**
   * Builds a mixed-fidelity production and injection field.
   *
   * @return canonical typed topology
   */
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

  /**
   * Creates a small gas fluid template.
   *
   * @return configured thermodynamic system
   */
  private SystemInterface gas() {
    SystemInterface fluid = new SystemSrkEos(298.15, 100.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("ethane", 0.05);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Checks for a diagnostic code.
   *
   * @param result projection result
   * @param code diagnostic code
   * @return true when present
   */
  private boolean hasDiagnostic(FieldNetworkBlockFlowProjection.Result result, String code) {
    for (FieldNetworkBlockFlowProjection.Diagnostic diagnostic : result.getDiagnostics()) {
      if (code.equals(diagnostic.getCode())) {
        return true;
      }
    }
    return false;
  }
}
