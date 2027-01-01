package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.equipment.network.LoopedPipeNetwork.SolverType;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Enthalpy custody on the canonical thermal Beggs-Brill route.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class LoopedPipeNetworkBeggsBrillEnthalpyTest {
  /**
   * Use a saturated pure-fluid junction where a TP reflash can erase latent enthalpy. Reverse the declared endpoints
   * without changing the physical route. Run each case again to exercise reinitialization from the previous accepted
   * state.
   */
  @Test
  void transportsMixedEnthalpyInEitherDeclaredDirectionAndAcrossReruns() {
    for (double pressure : new double[] {65.8, 66.0, 66.2}) {
      for (boolean profiled : new boolean[] {false, true}) {
        for (boolean reversed : new boolean[] {false, true}) {
          LoopedPipeNetwork network = new LoopedPipeNetwork("two feeders and one export");
          network.setSolverType(SolverType.NEWTON_RAPHSON);
          network.setThermalHydraulicsEnabled(true);
          SystemInterface coldFeed = feed(pressure, 295.0);
          network.setFluidTemplate(coldFeed);
          network.addSourceNode("cold", pressure, 7200.0);
          network.addSourceNode("hot", pressure, 7200.0);
          network.addJunctionNode("manifold", 0.0);
          network.addSinkNode("host", 14400.0, 1.0);
          network.setNodeFluid("cold", coldFeed);
          network.setNodeFluid("hot", feed(pressure, 305.0));
          NetworkPipe cold = pipe(network, "cold", "manifold", "cold jumper");
          NetworkPipe hot = pipe(network, "manifold", "hot", "hot jumper");
          NetworkPipe trunk = pipe(network, reversed ? "host" : "manifold", reversed ? "manifold" : "host", "export");
          trunk.setHydraulicModelType(PipeModelType.BEGGS_BRILL);
          trunk.setMultiphaseSegments(8);
          if (profiled) {
            trunk.setElevationProfile(new double[] {0.0, 10.0, 20.0},
                reversed ? new double[] {1.0, -1.0, 0.0} : new double[] {0.0, -1.0, 1.0});
          }
          for (int run = 0; run < 2; run++) {
            network.run(UUID.randomUUID());
            assertTrue(network.isConverged());
            assertTrue(reversed ? trunk.getFlowRate() < 0.0 : trunk.getFlowRate() > 0.0);
            double flow = Math.abs(trunk.getFlowRate());
            assertEquals(4.0, flow, 1.0e-8);
            double junctionH = network.getNodeFluid("manifold").getEnthalpy("J/kg");
            assertTrue(trunk.getInletFluid().hasPhaseType("gas"));
            assertTrue(trunk.getInletFluid().getPhase("gas").getBeta() > 0.1);
            assertEquals("BEGGS_BRILL", trunk.getHydraulicModelStatus());
            assertTrue(trunk.getHydraulicProfile().getGasSuperficialVelocityMs()[0] > 0.0);
            assertEquals(junctionH, trunk.getInletFluid().getEnthalpy("J/kg"), 0.1);
            double incomingPower = cold.getFlowRate() * cold.getOutletFluid().getEnthalpy("J/kg")
                - hot.getFlowRate() * hot.getOutletFluid().getEnthalpy("J/kg");
            // No wall duty or shaft work; lumped pipe energy omits kinetic energy and gains one metre in elevation.
            double hostH = network.getOutletStream("host").getFluid().getEnthalpy("J/kg");
            double outgoingPower = flow * (hostH + ThermodynamicConstantsInterface.gravity);
            assertEquals(incomingPower, outgoingPower, 0.4);
          }
        }
      }
    }
  }

  /**
   * Create an explicitly selected adiabatic Darcy pipe.
   *
   * @param network canonical network
   * @param from declared from node
   * @param to declared to node
   * @param name edge identity
   * @return the installed pipe
   */
  private static NetworkPipe pipe(LoopedPipeNetwork network, String from, String to, String name) {
    NetworkPipe edge = network.addPipe(from, to, name, 20.0, 0.075);
    edge.setOverallHeatTransferCoeff(0.0);
    edge.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    return edge;
  }

  /**
   * Prepare a fixed-temperature pure CO2 boundary.
   *
   * @param pressure absolute pressure in bar
   * @param temperature temperature in K
   * @return SRK boundary fluid
   */
  private static SystemInterface feed(double pressure, double temperature) {
    SystemInterface state = new SystemSrkEos(temperature, pressure);
    state.addComponent("CO2", 1.0);
    state.setMixingRule(2);
    state.setTotalFlowRate(2.0, "kg/sec");
    new ThermodynamicOperations(state).TPflash();
    state.initProperties();
    return state;
  }
}
