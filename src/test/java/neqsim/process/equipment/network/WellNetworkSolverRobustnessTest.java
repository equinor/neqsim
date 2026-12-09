package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression tests for pressure-balanced well networks with static-head dominated elements.
 *
 * <p>
 * The cases are synthetic. They check solver behaviour for a gathering network with inflow, tubing, choke and flowline
 * elements: convergence in a bounded number of Newton iterations, a well that cannot lift against the network back
 * pressure, a fully closed choke and rejection of solvers that do not model these elements.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class WellNetworkSolverRobustnessTest {
  /** Productivity index of 1 kg/s per bar expressed in kg/s/Pa. */
  private static final double PI_ONE_KG_PER_S_PER_BAR = 1.0e-5;

  /**
   * Create a live oil that is single-phase liquid at reservoir pressure.
   *
   * @return initialized SRK fluid at 80 C and 250 bara
   */
  private SystemInterface oil() {
    SystemInterface fluid = new SystemSrkEos(353.15, 250.0);
    fluid.addComponent("methane", 0.45);
    fluid.addComponent("propane", 0.10);
    fluid.addComponent("n-heptane", 0.20);
    fluid.addComponent("nC10", 0.25);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    return fluid;
  }

  /**
   * Add one well as reservoir boundary, inflow, tubing and choke.
   *
   * @param network network to extend
   * @param name well name used as node and element prefix
   * @param manifold downstream manifold node
   * @param reservoirPressureBara reservoir pressure in bara
   * @param productivityIndex productivity index in kg/s/Pa
   */
  private void addWell(LoopedPipeNetwork network, String name, String manifold, double reservoirPressureBara,
      double productivityIndex) {
    network.addSourceNode(name + "_res", reservoirPressureBara, 0.0);
    network.getNode(name + "_res").setElevation(-2850.0);
    network.addJunctionNode(name + "_bh", -2850.0);
    network.addJunctionNode(name + "_wh", -350.0);
    network.addWellIPR(name + "_res", name + "_bh", name + "_ipr", productivityIndex, false);
    network.addTubing(name + "_bh", name + "_wh", name + "_tubing", 2800.0, 0.124, 63.0);
    network.addChoke(name + "_wh", manifold, name + "_choke", 120.0, 100.0);
  }

  /**
   * Build two wells on one manifold with a flowline and riser to a fixed-pressure host.
   *
   * @param secondReservoirPressureBara reservoir pressure of the second well in bara
   * @return configured Newton-Raphson network
   */
  private LoopedPipeNetwork network(double secondReservoirPressureBara) {
    LoopedPipeNetwork network = new LoopedPipeNetwork("two well gathering network");
    network.setFluidTemplate(oil());
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(10.0);
    network.setMaxIterations(60);
    network.addJunctionNode("manifold", -350.0);
    network.addJunctionNode("riser base", -345.0);
    network.addFixedPressureSinkNode("host", 30.0, 25.0);
    addWell(network, "W1", "manifold", 260.0, 1.2 * PI_ONE_KG_PER_S_PER_BAR);
    addWell(network, "W2", "manifold", secondReservoirPressureBara, 0.6 * PI_ONE_KG_PER_S_PER_BAR);
    network.addPipe("manifold", "riser base", "flowline", 8000.0, 0.2032);
    network.addPipe("riser base", "host", "riser", 500.0, 0.2032);
    return network;
  }

  /**
   * Verify every element residual of a solved network.
   *
   * @param network solved network
   * @param toleranceBar accepted pressure residual in bar
   */
  private void assertElementPressureBalance(LoopedPipeNetwork network, double toleranceBar) {
    for (String name : network.getPipeNames()) {
      LoopedPipeNetwork.NetworkPipe element = network.getPipe(name);
      double nodeDifference = network.getNodePressure(element.getFromNode())
          - network.getNodePressure(element.getToNode());
      assertEquals(nodeDifference, element.getHeadLoss() / 1.0e5, toleranceBar, "pressure balance of " + name);
    }
  }

  /** Static-head dominated tubing must not slow the Newton iteration to hundreds of steps. */
  @Test
  void convergesStaticHeadDominatedWellsInFewIterations() {
    LoopedPipeNetwork network = network(255.0);

    network.run();

    assertTrue(network.isConverged(), "max residual " + network.getMaxResidual() + " Pa");
    assertTrue(network.getIterationCount() <= 40, "iterations " + network.getIterationCount());
    assertEquals(0.0, network.getMassBalanceError(), 1.0e-9);
    assertElementPressureBalance(network, 1.0e-3);
    double firstRate = network.getPipe("W1_ipr").getFlowRate();
    double secondRate = network.getPipe("W2_ipr").getFlowRate();
    assertTrue(firstRate > 0.0 && secondRate > 0.0);
    assertEquals(firstRate + secondRate, network.getPipe("riser").getFlowRate(), 1.0e-6);
    assertEquals(260.0 - firstRate / 1.2, network.getNodePressure("W1_bh"), 1.0e-3);
    assertTrue(network.getPipe("W1_tubing").getHeadLoss() > 100.0e5, "tubing loss is static-head dominated");
  }

  /** The first Newton step must keep the converged well-to-host solution on the requested correlations. */
  @Test
  void retainsBeggsBrillOperatingPointWithHagedornBrownTubing() {
    LoopedPipeNetwork network = network(255.0);
    network.getPipe("W1_tubing").setTubingModel(LoopedPipeNetwork.TubingModel.HAGEDORN_BROWN);
    network.getPipe("W2_tubing").setTubingModel(LoopedPipeNetwork.TubingModel.HAGEDORN_BROWN);
    network.getPipe("flowline").setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
    network.getPipe("riser").setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);

    network.run();

    assertTrue(network.isConverged());
    assertEquals("TUBING_HAGEDORN_BROWN", network.getPipe("W1_tubing").getTubingModelStatus());
    assertEquals("TUBING_HAGEDORN_BROWN", network.getPipe("W2_tubing").getTubingModelStatus());
    assertEquals("BEGGS_BRILL", network.getPipe("flowline").getHydraulicModelStatus());
    assertEquals("BEGGS_BRILL", network.getPipe("riser").getHydraulicModelStatus());
    // Independent replay with the pre-change solver at the same 10 Pa residual tolerance.
    assertEquals(28.76377, network.getPipe("W1_ipr").getFlowRate(), 0.001);
    assertEquals(18.48618, network.getPipe("W2_ipr").getFlowRate(), 0.001);
    assertEquals(0.0, network.getMassBalanceError(), 1.0e-9);
  }

  /** A well below the lift limit must reach a converged cross-flow state instead of stalling at zero rate. */
  @Test
  void wellBelowLiftLimitConvergesWithReverseInflow() {
    LoopedPipeNetwork network = network(190.0);

    network.run();

    assertTrue(network.isConverged(), "max residual " + network.getMaxResidual() + " Pa");
    assertElementPressureBalance(network, 1.0e-3);
    double weakWellRate = network.getPipe("W2_ipr").getFlowRate();
    assertTrue(weakWellRate < 0.0, "the weak well takes cross-flow, rate " + weakWellRate);
    assertTrue(network.getNodePressure("W2_bh") > 190.0);
    assertEquals(190.0 - weakWellRate / 0.6, network.getNodePressure("W2_bh"), 1.0e-3);
    // The static head still acts from bottom to top with reverse flow.
    assertTrue(network.getPipe("W2_tubing").getHeadLoss() > 100.0e5);
    assertEquals(network.getPipe("W1_ipr").getFlowRate() + weakWellRate, network.getPipe("riser").getFlowRate(),
        1.0e-6);
  }

  /** A fully closed choke is an exact shut-in and leaves the remaining network solvable. */
  @Test
  void closedChokeShutsInWellAndRemainingNetworkConverges() {
    LoopedPipeNetwork open = network(255.0);
    open.run();
    LoopedPipeNetwork network = network(255.0);
    network.getPipe("W2_choke").setChokeOpening(0.0);

    network.run();

    assertTrue(network.isConverged(), "max residual " + network.getMaxResidual() + " Pa");
    assertEquals("CLOSED", network.getPipe("W2_choke").getChokeModelStatus());
    assertEquals(0.0, network.getPipe("W2_ipr").getFlowRate(), 1.0e-6);
    assertEquals(0.0, network.getPipe("W2_choke").getFlowRate(), 1.0e-12);
    assertEquals(255.0, network.getNodePressure("W2_bh"), 1.0e-3);
    assertTrue(network.getNodePressure("W2_wh") > network.getNodePressure("manifold"),
        "the shut-in wellhead pressure is above the flowing manifold pressure");
    assertEquals(network.getPipe("W1_ipr").getFlowRate(), network.getPipe("riser").getFlowRate(), 1.0e-6);
    assertTrue(network.getPipe("W1_ipr").getFlowRate() > open.getPipe("W1_ipr").getFlowRate(),
        "the remaining well gains rate when the other well is shut in");
  }

  /**
   * A Beggs-Brill edge must start from the mixed junction temperature in both flow directions.
   *
   * @param reversed whether the second edge is defined from the sink toward the junction
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void beggsBrillEdgeAfterJunctionKeepsUpstreamTemperatureInCoupledRun(boolean reversed) {
    LoopedPipeNetwork network = new LoopedPipeNetwork("two pipes in series");
    SystemInterface hotFluid = oil();
    hotFluid.setTemperature(343.15);
    network.setFluidTemplate(hotFluid);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setTolerance(100.0);
    network.setMaxIterations(60);
    network.addSourceNode("inlet", 90.0, 0.0);
    network.getNode("inlet").setTemperature(343.15);
    network.addJunctionNode("junction");
    network.addFixedPressureSinkNode("outlet", 70.0);
    LoopedPipeNetwork.NetworkPipe first = network.addPipe("inlet", "junction", "first", 2000.0, 0.2032);
    LoopedPipeNetwork.NetworkPipe second = network.addPipe(reversed ? "outlet" : "junction",
        reversed ? "junction" : "outlet", "second", 2000.0, 0.2032);
    first.setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
    second.setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
    network.setNodeFluid("inlet", hotFluid.clone());
    network.setCompositionalHydraulicsEnabled(true);
    network.setThermalHydraulicsEnabled(true);

    network.run();

    assertTrue(network.isConverged(), "max residual " + network.getMaxResidual() + " Pa");
    assertEquals(288.15, network.getNode("junction").getTemperature(), 1.0e-9,
        "the junction input temperature stays at its default and must not be used as the edge inlet state");
    double junctionTemperature = network.getNodeFluid("junction").getTemperature();
    assertTrue(junctionTemperature > 333.15 && junctionTemperature <= 343.15 + 1.0e-6,
        "junction temperature " + junctionTemperature + " K");
    assertTrue(reversed ? second.getFlowRate() < 0.0 : second.getFlowRate() > 0.0);
    assertEquals(junctionTemperature, second.getBBModel().getInletStream().getTemperature("K"), 0.001,
        "the physical inlet to the second pipe must match the mixed junction");
    // Without heat transfer the second pipe can only cool by expansion. It previously restarted from 15 C.
    assertTrue(second.getOutletTemperature() > 328.15, "second pipe outlet " + second.getOutletTemperature() + " K");
    assertTrue(second.getOutletTemperature() <= junctionTemperature + 1.0e-6);
  }

  /** A closed gas choke cannot determine trapped pressure from a Newton starting value. */
  @Test
  void closedScreeningChokeRejectsAnUnreferencedPocket() {
    for (double initialPressureBar : new double[] {3.0, 7.0}) {
      SystemInterface gas = new SystemSrkEos(288.15, 60.0);
      gas.addComponent("methane", 1.0);
      gas.setMixingRule("classic");
      LoopedPipeNetwork network = new LoopedPipeNetwork("isolated gas pocket");
      network.setFluidTemplate(gas);
      network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
      network.addSourceNode("source", 60.0, 0.0);
      network.addFixedPressureSinkNode("host", 50.0, 0.0);
      network.addJunctionNode("pocket");
      network.getNode("pocket").setPressure(initialPressureBar * 1.0e5);
      network.addWellIPR("source", "host", "producing well", PI_ONE_KG_PER_S_PER_BAR, false);
      network.addChoke("source", "pocket", "isolation", 30.0, 0.0);

      IllegalStateException error = assertThrows(IllegalStateException.class, network::run);
      assertTrue(error.getMessage().contains("Undetermined pressure at node 'pocket' beside closed choke 'isolation'"));
    }
  }

  /**
   * A flat elevation profile must use the same configured inlet as a uniform pipe in either orientation.
   *
   * @param reversed whether the pipe is defined in the opposite direction to the flow
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void flatBeggsBrillProfileUsesConfiguredPhysicalInlet(boolean reversed) {
    SystemInterface gas = new SystemSrkEos(288.15, 60.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    LoopedPipeNetwork network = new LoopedPipeNetwork("profiled gas pipe");
    network.setFluidTemplate(gas);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.addSourceNode("inlet", 60.0, 0.0);
    network.getNode("inlet").setTemperature(343.15);
    network.addFixedPressureSinkNode("host", 59.5, 0.0);
    LoopedPipeNetwork.NetworkPipe pipe = network.addPipe(reversed ? "host" : "inlet", reversed ? "inlet" : "host",
        "pipe", 2000.0, 0.2);
    pipe.setHydraulicModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
    pipe.setElevationProfile(new double[] {0.0, 1000.0, 2000.0}, new double[] {0.0, 0.0, 0.0});

    network.run();

    assertTrue(network.isConverged());
    assertEquals("BEGGS_BRILL", pipe.getHydraulicModelStatus());
    assertTrue(reversed ? pipe.getFlowRate() < 0.0 : pipe.getFlowRate() > 0.0);
    assertEquals(343.15, pipe.getInletFluid().getTemperature(), 1.0e-6);
  }

  /** Hardy Cross and sequential solvers must reject well elements and pressure boundaries. */
  @Test
  void legacySolversRejectWellElementsAndPressureBoundaries() {
    LoopedPipeNetwork wells = network(255.0);
    wells.setSolverType(LoopedPipeNetwork.SolverType.HARDY_CROSS);
    IllegalStateException wellError = assertThrows(IllegalStateException.class, wells::run);
    assertTrue(wellError.getMessage().contains("NEWTON_RAPHSON"));

    wells.setSolverType(LoopedPipeNetwork.SolverType.SEQUENTIAL);
    assertThrows(IllegalStateException.class, wells::run);

    LoopedPipeNetwork pressureBoundaries = new LoopedPipeNetwork("pressure to pressure");
    pressureBoundaries.setFluidTemplate(oil());
    pressureBoundaries.addSourceNode("inlet", 100.0, 0.0);
    pressureBoundaries.addFixedPressureSinkNode("outlet", 80.0);
    pressureBoundaries.addPipe("inlet", "outlet", "line", 5000.0, 0.2);
    IllegalStateException boundaryError = assertThrows(IllegalStateException.class, pressureBoundaries::run);
    assertTrue(boundaryError.getMessage().contains("Fixed-pressure sink"));
  }
}
