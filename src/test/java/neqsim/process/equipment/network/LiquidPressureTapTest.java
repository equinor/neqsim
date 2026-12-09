package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.pump.PumpReferenceCurve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Gauge pressures at liquid-line tappings and pump discharge non-return valves.
 *
 * @author NeqSim
 * @version 1.0
 */
class LiquidPressureTapTest {
  /** @return pure n-decane at the reported template conditions */
  private static SystemInterface decane() {
    SystemInterface fluid = new SystemSrkEos(288.15, 5.0);
    fluid.addComponent("nC10", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /** @return liquid Newton network */
  private static LoopedPipeNetwork network() {
    LoopedPipeNetwork network = new LoopedPipeNetwork("pressure tappings");
    network.setFluidTemplate(decane());
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    return network;
  }

  /**
   * Compare the gauge reading across a millimetre of pipe, with the flow reversed relative to the tap edge.
   *
   * @param table use a pressure-dependent liquid density
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void adjacentTaps(boolean table) {
    LoopedPipeNetwork net = network();
    if (table) {
      net.setLiquidPropertyTable(1, 11, 11);
    }
    net.addSourceNode("inlet", 10, 0);
    net.addJunctionNode("a");
    net.addFixedPressureSinkNode("outlet", 5);
    net.addPipe("a", "inlet", "line", 100, 0.2, 4.5e-5);
    net.addPipe("a", "outlet", "tap", 0.001, 0.2, 4.5e-5);
    net.setStaticPressureBoundaryBore("outlet", 0.2);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(5, net.getNodeStaticPressure("a"), 0.01);
    assertEquals(5, net.getNodeStaticPressure("a", "tap"), 0.001);
    assertEquals(5, net.getNodeStaticPressure("outlet"), 0);
    assertEquals(5, net.getNodeStaticPressure("outlet", "tap"), 0);
    assertTrue(net.getNodePressure("a") > 5.5);
    assertTrue(net.getPipeFlowRate("line") < 0);
    assertTrue(assertThrows(IllegalStateException.class, () -> net.getNodeStaticPressure("inlet")).getMessage()
        .contains("inlet"));
    assertThrows(IllegalArgumentException.class, () -> net.getNodeStaticPressure("inlet", "tap"));
  }

  /**
   * Add a branch with a 100 m shutoff head at reference speed.
   *
   * @param net liquid network with a header
   * @param name branch name
   * @param speed impeller speed in rpm
   * @return curve pump edge
   */
  private static NetworkPipe branch(LoopedPipeNetwork net, String name, double speed) {
    net.addSourceNode(name + " tank", 1.5, 0, 0);
    net.addJunctionNode(name + " discharge", 0);
    net.addJunctionNode(name + " top", 20);
    net.addJunctionNode(name + " outlet", 20);
    Pump pump = new Pump(name);
    pump.getPumpChart().setHeadUnit("meter");
    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.polynomial(1500, 0, 500, new double[] {100, 0, -2e-4},
        null, new double[] {50000, 300}, 730, null));
    pump.setSpeed(speed);
    NetworkPipe edge = net.addPumpWithCurve(name + " tank", name + " discharge", name, pump);
    net.addPipe(name + " discharge", name + " top", name + " riser", 20, 0.2, 4.5e-5);
    net.addChoke(name + " top", name + " outlet", name + " valve", 2000, 100);
    net.addPipe(name + " outlet", "header", name + " line", 10, 0.2, 4.5e-5);
    return edge;
  }

  /** Compare the isolated riser tapping to the shutoff head less its hydrostatic lift. */
  @Test
  void closedValveHoldsHeaderPressureAtTheValve() {
    LoopedPipeNetwork net = network();
    net.addFixedPressureSinkNode("header", 12, 20);
    NetworkPipe pump = branch(net, "P1", 1500);
    net.getPipe("P1 valve").setCheckValve(true);
    net.run();
    assertTrue(net.isConverged());
    double discharge = pump.getPumpDischargePressurePa() / 1e5;
    assertEquals("CHECK_VALVE_CLOSED", pump.getPumpOperatingStatus());
    assertEquals("CLOSED", net.getPipe("P1 valve").getChokeModelStatus());
    assertEquals(0, net.getPipeFlowRate("P1 valve"), 0);
    assertEquals(12, net.getNodePressure("P1 outlet"), 1e-7);
    assertEquals(discharge, net.getNodePressure("P1 discharge"), 1e-6);
    assertEquals(net.getNodePressure("P1 top"), net.getNodeStaticPressure("P1 top", "P1 riser"), 1e-8);
    assertEquals(12 - net.getNodePressure("P1 top"), pump.getCheckValveDifferentialPa() / 1e5, 1e-6);
    assertEquals(discharge - decane().getDensity("kg/m3") * 9.80665 * 20 / 1e5, net.getNodePressure("P1 top"), 0.005);
  }

  /** Lower the header until the valve opens, and compare with an ordinary Kv valve. */
  @Test
  void checkValveReopensAtTheOrdinaryKvOperatingPoint() {
    LoopedPipeNetwork net = network();
    net.addFixedPressureSinkNode("header", 12, 20);
    NetworkPipe pump = branch(net, "P1", 1500);
    NetworkPipe valve = net.getPipe("P1 valve");
    valve.setCheckValve(true);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(0, pump.getFlowRate(), 0);
    net.setNodePressure("header", 5);
    net.run();
    assertTrue(net.isConverged());
    double flow = pump.getFlowRate();
    double top = net.getNodePressure("P1 top");
    assertTrue(flow > 0);
    valve.setCheckValve(false);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(flow, pump.getFlowRate(), 1e-6);
    assertEquals(top, net.getNodePressure("P1 top"), 1e-7);
  }

  /** Stopping the pump isolates the branch even under a forward gravity head. */
  @Test
  void stoppedPumpIsIsolatedAtItsPhysicalValve() {
    LoopedPipeNetwork net = network();
    net.addFixedPressureSinkNode("header", 10, 20);
    NetworkPipe pump = branch(net, "P1", 1500);
    net.getPipe("P1 valve").setCheckValve(true);
    net.setNodePressure("P1 tank", 20);
    pump.setPumpSpeed(0);
    net.run();
    assertTrue(net.isConverged());
    assertEquals("STOPPED", pump.getPumpOperatingStatus());
    assertEquals(0, pump.getFlowRate(), 0);
    assertEquals(20, net.getNodePressure("P1 discharge"), 1e-7);
    assertEquals(20, pump.getPumpDischargePressurePa() / 1e5, 1e-7);
    assertEquals(10, net.getNodePressure("P1 outlet"), 1e-7);
    pump.setPumpSpeed(1500);
    net.setNodePressure("header", 22);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(pump.getFlowRate() > 0);
  }

  /** A closed branch contributes no flow to the shared delivery line. */
  @Test
  void parallelBranchRetainsItsOperatingPoint() {
    LoopedPipeNetwork net = network();
    net.addJunctionNode("header", 20);
    net.addFixedPressureSinkNode("export", 8, 20);
    net.addPipe("header", "export", "common line", 50, 0.3, 4.5e-5);
    NetworkPipe running = branch(net, "running", 2000);
    net.getPipe("running valve").setCheckValve(true);
    net.run();
    assertTrue(net.isConverged());
    double flow = running.getFlowRate();
    double pressure = net.getNodePressure("header");
    assertTrue(flow > 0);
    NetworkPipe idle = branch(net, "idle", 1500);
    net.getPipe("idle valve").setCheckValve(true);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(flow, running.getFlowRate(), 1e-6);
    assertEquals(pressure, net.getNodePressure("header"), 1e-7);
    assertEquals(0, idle.getFlowRate(), 0);
    assertEquals("CHECK_VALVE_CLOSED", idle.getPumpOperatingStatus());
    assertEquals(idle.getPumpDischargePressurePa() / 1e5, net.getNodePressure("idle discharge"), 1e-6);
  }

  /** The two static readings at a reducer differ by the change in velocity head. */
  @Test
  void reducerHasOneReadingPerBore() {
    LoopedPipeNetwork net = network();
    net.addSourceNode("supply", 10, 0);
    net.addJunctionNode("reducer");
    net.addFixedPressureSinkNode("sink", 5);
    net.addPipe("supply", "reducer", "wide", 100, 0.2, 4.5e-5);
    net.addPipe("reducer", "sink", "narrow", 100, 0.1, 4.5e-5);
    net.run();
    assertTrue(net.isConverged());
    double velocity = net.getPipe("wide").getVelocity();
    double wideHead = 0.5 * decane().getDensity("kg/m3") * velocity * velocity / 1e5;
    assertEquals(net.getNodeStaticPressure("reducer", "wide"), net.getNodeStaticPressure("reducer"), 0);
    assertEquals(15 * wideHead, net.getNodeStaticPressure("reducer") - net.getNodeStaticPressure("reducer", "narrow"),
        1e-6);
  }

  /** A mixing junction needs an explicit tapping bore. Compare to an independent upstream density. */
  @Test
  void mixingJunctionAndReducer() {
    LoopedPipeNetwork net = network();
    net.addSourceNode("high", 80, 0);
    net.addSourceNode("other", 75, 0);
    net.addJunctionNode("mix");
    net.addFixedPressureSinkNode("out", 5);
    net.addPipe("mix", "high", "small", 350, 0.1, 4.5e-5);
    net.addPipe("other", "mix", "large", 300, 0.2, 4.5e-5);
    net.addPipe("mix", "out", "outgoing", 150, 0.3, 4.5e-5);
    net.setLiquidPropertyTable(5, 80, 16);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(
        assertThrows(IllegalStateException.class, () -> net.getNodeStaticPressure("mix")).getMessage().contains("mix"));
    for (String edge : new String[] {"small", "large"}) {
      double pressure = edge.equals("small") ? 80 : 75;
      SystemInterface oil = decane();
      oil.setPressure(pressure, "bara");
      new ThermodynamicOperations(oil).TPflash();
      oil.initProperties();
      NetworkPipe pipe = net.getPipe(edge);
      double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4;
      double massFlux = pipe.getFlowRate() / area;
      assertEquals(net.getNodePressure("mix") - 0.5 * massFlux * massFlux / oil.getDensity("kg/m3") / 1e5,
          net.getNodeStaticPressure("mix", edge), 1e-7);
    }
  }

  /**
   * Closing the only connection of a liquid pocket must not turn its initial pressure into a gauge reading.
   *
   * @param guessBara initial pressure of the pocket, not a pressure boundary
   */
  @ParameterizedTest
  @ValueSource(doubles = {3.0, 7.0})
  void closedValveRejectsAnUnreferencedLiquidPocket(double guessBara) {
    LoopedPipeNetwork net = network();
    net.addSourceNode("header", 12.0, 0.0);
    net.addJunctionNode("pocket");
    net.addChoke("pocket", "header", "check", 2000.0, 100.0).setCheckValve(true);
    net.setNodePressure("pocket", guessBara);

    IllegalStateException error = assertThrows(IllegalStateException.class, net::run);
    assertTrue(error.getMessage().contains("Undetermined pressure"));
    assertTrue(error.getMessage().contains("pocket"));
    assertTrue(error.getMessage().contains("check"));
    assertFalse(net.isConverged());
    assertThrows(IllegalStateException.class, () -> net.getNodeStaticPressure("pocket", "check"));

    // A separate feed anchors the pocket while the check valve remains closed.
    net.addSourceNode("feed", 5.0, 0.0);
    net.addPipe("feed", "pocket", "feed line", 10.0, 0.2, 4.5e-5);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(0.0, net.getPipeFlowRate("check"), 0.0);
    assertEquals(5.0, net.getNodeStaticPressure("pocket", "check"), 1.0e-6);
  }

  /** A standalone valve follows its oriented hydraulic head and its configuration survives JSON. */
  @Test
  void standaloneValveWithElevation() {
    LoopedPipeNetwork net = network();
    net.addSourceNode("low", 5, 0, 0);
    net.addFixedPressureSinkNode("high", 4.5, 20);
    net.addChoke("low", "high", "valve", 2000, 100).setCheckValve(true);
    net = LoopedPipeNetwork.fromJson(net.toJson());
    net.setFluidTemplate(decane());
    net.run();
    assertTrue(net.isConverged());
    assertEquals(0, net.getPipeFlowRate("valve"), 0);
    assertEquals(5, net.getNodeStaticPressure("low", "valve"), 0);
    net.setNodePressure("high", 3);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(net.getPipeFlowRate("valve") > 0);
  }
}
