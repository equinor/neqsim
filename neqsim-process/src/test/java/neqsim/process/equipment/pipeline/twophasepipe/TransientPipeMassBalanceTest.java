package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pipeline.twophasepipe.TransientPipe.BoundaryCondition;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Mass balance tests for {@link TransientPipe}. The gas and oil case is the one in issue NeqSim-Colab 898.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TransientPipeMassBalanceTest {
  private static final double FEED = 5.556;
  private static final int CELLS = 10;

  /**
   * Create a pipe of 200 m x 0.2 m with gas and oil at 50 bara.
   *
   * @param slope slope in degrees, positive uphill
   * @return pipe that has not run
   */
  private static TransientPipe createPipe(double slope) {
    SystemInterface fluid = new SystemSrkEos(303.15, 50.0);
    fluid.addComponent("methane", 0.72);
    fluid.addComponent("n-heptane", 0.18);
    fluid.addComponent("nC10", 0.10);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(FEED, "kg/sec");
    feed.run();
    TransientPipe pipe = new TransientPipe("pipe", feed);
    double length = 200.0;
    pipe.setLength(length);
    pipe.setDiameter(0.2);
    pipe.setRoughness(4.5e-5);
    pipe.setNumberOfSections(CELLS);
    double rise = length * Math.sin(Math.toRadians(slope));
    double[] elevation = new double[CELLS];
    for (int i = 0; i < CELLS; i++) {
      elevation[i] = rise * (i + 0.5) / CELLS;
    }
    pipe.setElevationProfile(elevation);
    return pipe;
  }

  /**
   * Calculate the mass flow in a cell.
   *
   * @param section pipe section
   * @return mass flow in kg/s
   */
  private static double massFlow(PipeSection section) {
    return section.getArea() * (section.getSuperficialLiquidVelocity() * section.getLiquidDensity()
        + section.getSuperficialGasVelocity() * section.getGasDensity());
  }

  /**
   * After a long time with constant feed, every cell and the outlet stream carry the feed.
   *
   * @param slope slope in degrees
   */
  @Tag("slow")
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 0.1, 1.0, -1.0})
  void constantFeedGoesThroughEveryCell(double slope) {
    TransientPipe pipe = createPipe(slope);
    pipe.setMaxSimulationTime(1000.0);
    pipe.run();
    for (int i = 0; i < CELLS; i++) {
      assertEquals(FEED, massFlow(pipe.getSections()[i]), 0.05 * FEED, "cell " + i);
    }
    assertEquals(FEED, pipe.getOutletStream().getFlowRate("kg/sec"), 0.01 * FEED);
    assertEquals(pipe.getOutletMassFlow(), pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-6);
    assertEquals(0.0, pipe.getMassResidual(), 0.005 * FEED * 1000.0);
  }

  /** The profile changes little between a level pipe and one with a slope of 0.001 degrees. */
  @Test
  void tinySlopeGivesAlmostTheLevelResult() {
    TransientPipe level = createPipe(0.0);
    TransientPipe sloping = createPipe(0.001);
    for (TransientPipe pipe : new TransientPipe[] {level, sloping}) {
      pipe.setMaxSimulationTime(600.0);
      pipe.run();
    }
    for (int i = 0; i < CELLS; i++) {
      double holdup = level.getLiquidHoldupProfile()[i];
      assertEquals(holdup, sloping.getLiquidHoldupProfile()[i], 0.05 * holdup, "cell " + i);
    }
  }

  /** The outlet stream shows the solved flow and not the new inlet flow when the feed changes. */
  @Test
  void outletStreamFollowsTheSolvedFlow() {
    TransientPipe pipe = createPipe(0.0);
    pipe.setMaxSimulationTime(600.0);
    pipe.run();
    double before = pipe.getOutletStream().getFlowRate("kg/sec");
    pipe.getInletStream().setFlowRate(2.0 * FEED, "kg/sec");
    pipe.getInletStream().run();
    pipe.runTransient(0.2, UUID.randomUUID());
    // The first pressure wave needs more than half a second through the pipe
    assertEquals(before, pipe.getOutletStream().getFlowRate("kg/sec"), 0.05 * before);
    assertEquals(0.0, pipe.getMassResidual(), 0.05 * 2.0 * FEED * 0.2);
  }

  /** With both ends closed, no mass enters or leaves and the outlet stream is empty. */
  @Test
  void closedPipeKeepsItsMass() {
    TransientPipe pipe = createPipe(0.0);
    pipe.setInletBoundaryCondition(BoundaryCondition.CLOSED);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CLOSED);
    pipe.setUpdateThermodynamics(false);
    pipe.runTransient(5.0, UUID.randomUUID());
    assertEquals(0.0, pipe.getOutletMassFlow(), 1.0e-12);
    assertEquals(0.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-9);
    for (double pressure : pipe.getPressureProfile()) {
      assertTrue(Double.isFinite(pressure) && pressure > 0.0);
    }
  }

  /** A receiving pressure above the pipe pressure drives flow into the pipe. It must be shown, not hidden. */
  @Test
  void flowBackThroughTheOutletIsReportedAsNegative() {
    TransientPipe pipe = createPipe(0.0);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_PRESSURE);
    pipe.setOutletPressure(60.0);
    pipe.runTransient(0.5, UUID.randomUUID());
    assertTrue(pipe.getOutletMassFlow() < 0.0, "outlet flow " + pipe.getOutletMassFlow());
    assertEquals(0.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-9);
  }

  /** A specified outlet flow is kept and is not replaced by the inlet flow. */
  @Test
  void specifiedOutletFlowIsKept() {
    TransientPipe pipe = createPipe(0.0);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_FLOW);
    pipe.runTransient(0.0, UUID.randomUUID());
    pipe.setOutletMassFlow(4.0);
    pipe.getOutletStream().setFlowRate(4.0, "kg/sec");
    pipe.getOutletStream().run();
    double pressure = pipe.getPressureProfile()[CELLS / 2];
    pipe.runTransient(5.0, UUID.randomUUID());
    assertEquals(4.0, pipe.getOutletStream().getFlowRate("kg/sec"), 0.001);
    assertTrue(pipe.getPressureProfile()[CELLS / 2] > pressure, "more in than out must raise the pressure");
  }

  /** Dry gas loses no flow because of the trace holdup limit. */
  @Test
  void singlePhaseGasKeepsItsFlow() {
    SystemInterface fluid = new SystemSrkEos(303.15, 50.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("gas", fluid);
    feed.setFlowRate(5.0, "kg/sec");
    feed.run();
    TransientPipe pipe = new TransientPipe("gas pipe", feed);
    pipe.setLength(200.0);
    pipe.setDiameter(0.2);
    pipe.setNumberOfSections(CELLS);
    pipe.setMaxSimulationTime(200.0);
    pipe.run();
    for (PipeSection section : pipe.getSections()) {
      assertEquals(5.0, massFlow(section), 0.02 * 5.0);
    }
    assertEquals(5.0, pipe.getOutletStream().getFlowRate("kg/sec"), 0.01 * 5.0);
  }
}
