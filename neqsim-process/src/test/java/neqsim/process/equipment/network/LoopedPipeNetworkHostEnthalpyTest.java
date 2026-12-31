package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.equipment.network.LoopedPipeNetwork.SolverType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Conservative process-stream delivery from a steady network host.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class LoopedPipeNetworkHostEnthalpyTest {
  /**
   * Mix two synthetic SRK CO2 feeds across saturation at one host.
   */
  @Test
  void preservesMixedEnthalpyAndPhaseSplitAtTheHostAcrossFidelityChanges() {
    LoopedPipeNetwork network = new LoopedPipeNetwork("synthetic host");
    network.setSolverType(SolverType.NEWTON_RAPHSON);
    network.setThermalHydraulicsEnabled(true);
    SystemInterface cold = createFeed(295.0);
    SystemInterface hot = createFeed(305.0);
    network.setFluidTemplate(cold);
    network.addSourceNode("cold", 66.0, 7200.0);
    network.addSourceNode("hot", 66.0, 7200.0);
    network.addSinkNode("host", 14400.0);
    network.setNodeFluid("cold", cold);
    network.setNodeFluid("hot", hot);
    NetworkPipe coldLine = network.addPipe("cold", "host", "cold line", 20.0, 0.075);
    NetworkPipe hotLine = network.addPipe("host", "hot", "hot line", 20.0, 0.075);
    coldLine.setOverallHeatTransferCoeff(0.0);
    hotLine.setOverallHeatTransferCoeff(0.0);
    coldLine.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    hotLine.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    network.run(UUID.randomUUID());
    StreamInterface outlet = network.getOutletStream("host");
    assertTwoPhaseDelivery(network, coldLine, hotLine, outlet);

    hotLine.setHydraulicModelType(PipeModelType.BEGGS_BRILL);
    network.run(UUID.randomUUID());
    assertSame(outlet, network.getOutletStream("host"));
    assertTwoPhaseDelivery(network, coldLine, hotLine, outlet);
    outlet.run();
    assertTwoPhaseDelivery(network, coldLine, hotLine, outlet);

    network.setNodeFluid("hot", cold);
    network.run(UUID.randomUUID());
    assertTrue(network.isConverged());
    assertSame(outlet, network.getOutletStream("host"));
    assertFalse(outlet.getFluid().hasPhaseType("gas"));
    assertEquals("TP", outlet.getSpecification());

    network.setNodeFluid("hot", hot);
    network.run(UUID.randomUUID());
    assertSame(outlet, network.getOutletStream("host"));
    assertTwoPhaseDelivery(network, coldLine, hotLine, outlet);

    Stream receivingStream = new Stream("receiving process stream", outlet);
    ProcessSystem process = new ProcessSystem();
    process.add(network);
    process.add(receivingStream);
    process.run();
    assertSame(outlet, network.getOutletStream("host"));
    assertTwoPhaseDelivery(network, coldLine, hotLine, receivingStream);
  }

  /**
   * A near-bubble host state can lose a roundoff-sized vapour phase during PH publication without losing enthalpy. Test
   * the boundary against the accepted host state, not the upstream route's energy model.
   */
  @Test
  void publishesNearBubbleHostEnthalpyAfterAReversedProfiledRoute() {
    LoopedPipeNetwork network = new LoopedPipeNetwork("profiled synthetic host");
    network.setSolverType(SolverType.NEWTON_RAPHSON);
    network.setThermalHydraulicsEnabled(true);
    SystemInterface cold = createFeed(295.0);
    network.setFluidTemplate(cold);
    network.addSourceNode("cold", 66.0, 7200.0);
    network.addSourceNode("hot", 66.0, 7200.0);
    network.addJunctionNode("manifold", 0.0);
    network.addSinkNode("host", 14400.0, 1.0);
    network.setNodeFluid("cold", cold);
    network.setNodeFluid("hot", createFeed(305.0));
    NetworkPipe coldLine = network.addPipe("cold", "manifold", "cold jumper", 20.0, 0.075);
    NetworkPipe hotLine = network.addPipe("manifold", "hot", "hot jumper", 20.0, 0.075);
    NetworkPipe export = network.addPipe("host", "manifold", "profiled export", 20.0, 0.075);
    coldLine.setOverallHeatTransferCoeff(0.0);
    hotLine.setOverallHeatTransferCoeff(0.0);
    export.setOverallHeatTransferCoeff(0.0);
    coldLine.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    hotLine.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    export.setHydraulicModelType(PipeModelType.BEGGS_BRILL);
    export.setElevationProfile(new double[] {0.0, 10.0, 20.0}, new double[] {1.0, -1.0, 0.0});
    export.setMultiphaseSegments(8);
    network.run(UUID.randomUUID());
    assertTrue(network.isConverged());
    assertEquals(-4.0, export.getFlowRate(), 1.0e-8);
    SystemInterface accepted = network.getNodeFluid("host");
    StreamInterface outlet = network.getOutletStream("host");
    assertEquals(4.0, outlet.getFlowRate("kg/sec"), 1.0e-8);
    assertEquals(accepted.getPressure("Pa"), outlet.getPressure("Pa"), 1.0e-6);
    assertEquals(accepted.getEnthalpy("J/kg"), outlet.getFluid().getEnthalpy("J/kg"), 1.0e-6);
  }

  /**
   * Check a positive cold donor, a physically reversed hot donor and enthalpy delivery to a connected stream.
   *
   * @param network converged network
   * @param coldLine forward-flow cold branch
   * @param hotLine reverse-flow hot branch
   * @param outlet network-owned host stream
   */
  private static void assertTwoPhaseDelivery(LoopedPipeNetwork network, NetworkPipe coldLine, NetworkPipe hotLine,
      StreamInterface outlet) {
    assertTrue(network.isConverged());
    assertTrue(coldLine.getFlowRate() > 0.0);
    assertTrue(hotLine.getFlowRate() < 0.0);
    SystemInterface accepted = network.getNodeFluid("host");
    SystemInterface published = outlet.getFluid();
    assertTrue(accepted.hasPhaseType("gas") && accepted.hasPhaseType("oil"));
    assertTrue(published.hasPhaseType("gas") && published.hasPhaseType("oil"));
    assertEquals("PH", outlet.getSpecification());
    double massRate = outlet.getFlowRate("kg/sec");
    assertEquals(4.0, massRate, 1.0e-8);
    assertEquals(accepted.getPressure("Pa"), published.getPressure("Pa"), 1.0e-6);
    assertEquals(accepted.getTemperature(), published.getTemperature(), 1.0e-7);
    // Single-component molar phase fraction is also the phase mass fraction.
    assertEquals(accepted.getPhase("gas").getBeta(), published.getPhase("gas").getBeta(), 1.0e-8);
    double incomingEnthalpyRate = coldLine.getFlowRate() * coldLine.getOutletFluid().getEnthalpy("J/kg")
        - hotLine.getFlowRate() * hotLine.getOutletFluid().getEnthalpy("J/kg");
    assertEquals(incomingEnthalpyRate, massRate * published.getEnthalpy("J/kg"), 1.0e-4);
  }

  /**
   * Build a synthetic single-phase CO2 feed near the saturation line.
   *
   * @param temperatureK feed temperature in kelvin
   * @return initialized feed at 66 bara and 2 kg/s
   */
  private static SystemInterface createFeed(double temperatureK) {
    SystemInterface fluid = new SystemSrkEos(temperatureK, 66.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule(2);
    fluid.setTotalFlowRate(2.0, "kg/sec");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }
}
