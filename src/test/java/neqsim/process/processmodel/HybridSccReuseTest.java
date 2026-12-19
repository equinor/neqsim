package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Three branches share a feed manifold and a downstream mixer. The fourth optional loop is fed by the mixer and must
 * follow changes in any of the upstream branches.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HybridSccReuseTest {
  private final ProcessSystem process = new ProcessSystem("shared header");
  private final Stream feed = stream("production", 60000.0);
  private final Stream side = stream("local gas", 3000.0);
  private final double[] cuts = {0.35, 0.34, 0.31};
  private final StreamInterface[] products = new StreamInterface[3];
  private final Mixer header = new Mixer("export mixer");
  private StreamInterface export;

  /**
   * Register a gas stream with a known composition.
   *
   * @param name stream name
   * @param rate gas mass flow in kg/h
   * @return registered stream
   */
  private Stream stream(String name, double rate) {
    SystemInterface gas = new SystemSrkEos(303.15, 22.0);
    gas.addComponent("methane", 0.94);
    gas.addComponent("ethane", 0.04);
    gas.addComponent("propane", 0.02);
    gas.setMixingRule("classic");
    Stream result = new Stream(name, gas);
    result.setFlowRate(rate, "kg/hr");
    process.add(result);
    return result;
  }

  /**
   * Add a direct substitution loop that returns twelve percent of the mixer discharge.
   *
   * @param name loop prefix
   * @param supply inlet gas
   * @param reverse insert the first splitter before its supplier to exercise the order guard
   * @return net gas product
   */
  private StreamInterface loop(String name, StreamInterface supply, boolean reverse) {
    Stream back = stream(name + " return", 0.0);
    Mixer mixer = new Mixer(name + " mixer");
    mixer.addStream(supply);
    mixer.addStream(back);
    Splitter split = new Splitter(name + " splitter", mixer.getOutletStream(), 2);
    split.setSplitFactors(new double[] {0.88, 0.12});
    if (reverse) {
      process.add(split);
      process.add(mixer);
    } else {
      process.add(mixer);
      process.add(split);
    }
    Recycle recycle = new Recycle(name + " recycle");
    recycle.addStream(split.getSplitStream(1));
    recycle.setOutletStream(back);
    recycle.setFlowTolerance(1e-7);
    recycle.setCompositionTolerance(1e-8);
    recycle.setTemperatureTolerance(1e-6);
    process.add(recycle);
    return split.getSplitStream(0);
  }

  /**
   * Run the plant to a reproducible prior state before disturbing it.
   *
   * @param downstream include the fourth loop after the common mixer
   * @param reverse reverse one branch in insertion order
   */
  private void settle(boolean downstream, boolean reverse) {
    Splitter manifold = new Splitter("manifold", feed, 3);
    manifold.setSplitFactors(cuts);
    process.add(manifold);
    Mixer connection = new Mixer("local connection");
    connection.addStream(manifold.getSplitStream(0));
    connection.addStream(side);
    process.add(connection);
    for (int i = 0; i < products.length; i++) {
      products[i] = loop("train" + i, i == 0 ? connection.getOutletStream() : manifold.getSplitStream(i),
          reverse && i == 1);
      header.addStream(products[i]);
    }
    process.add(header);
    export = downstream ? loop("delivery", header.getOutletStream(), false) : header.getOutletStream();
    assertEquals(downstream ? 4 : 3, process.buildGraph().findStronglyConnectedComponents().getRecycleLoops().size());
    process.setProfilingEnabled(true);
    for (int i = 0; i < 5; i++) {
      process.run();
      assertTrue(process.solved());
    }
  }

  /**
   * Check the external balance independently of the recycle solver and read actual equipment calls.
   *
   * @param production main feed in kg/h
   * @param makeup gas added only to the first train in kg/h
   * @return this solve's execution profile
   */
  private Map<String, double[]> solve(double production, double makeup) {
    feed.setFlowRate(production, "kg/hr");
    side.setFlowRate(makeup, "kg/hr");
    UUID id = UUID.randomUUID();
    process.run(id);
    assertTrue(process.solved());
    assertTrue(process.getRunStatus().isSuccess());
    assertTrue(process.getRunStatus().isConverged());
    assertEquals(id, process.getCalculationIdentifier());
    assertEquals(id, header.getCalculationIdentifier());
    for (int i = 0; i < products.length; i++) {
      double expected = production * cuts[i] + (i == 0 ? makeup : 0.0);
      assertEquals(expected, products[i].getFlowRate("kg/hr"), 0.05);
    }
    assertEquals(production + makeup, export.getFlowRate("kg/hr"), 0.1);
    assertEquals(303.15, export.getTemperature("K"), 1e-4);
    assertEquals(22.0, export.getPressure("bara"), 1e-7);
    assertArrayEquals(new double[] {0.94, 0.04, 0.02}, export.getFluid().getMolarComposition(), 1e-9);
    return process.getExecutionProfile();
  }

  /** A common feed and downstream mixer do not couple the three recycle equations. */
  @Test
  void localChangeOnlyIteratesOneBranch() {
    settle(false, false);
    double stable = products[1].getFluid().getEnthalpy();
    Map<String, double[]> calls = solve(60000.0, 3300.0);
    assertTrue(calls.get("train0 recycle")[1] > 1.0);
    assertEquals(1.0, calls.get("train1 recycle")[1]);
    assertEquals(1.0, calls.get("train2 mixer")[1]);
    assertEquals(1.0, calls.get("export mixer")[1]);
    assertEquals(stable, products[1].getFluid().getEnthalpy(), 0.01);
    solve(60000.0, 3000.0);
  }

  /** Membership in the finished set must never survive the current solve. */
  @Test
  void commonFeedChangeReopensAllLoops() {
    settle(false, false);
    solve(60000.0, 3300.0);
    Map<String, double[]> calls = solve(61200.0, 3300.0);
    for (int i = 0; i < 3; i++) {
      assertTrue(calls.get("train" + i + " recycle")[1] > 1.0);
    }
  }

  /** A separate downstream SCC has a changing inlet until its suppliers have settled. */
  @Test
  void downstreamLoopFollowsMovingHeader() {
    settle(true, false);
    Map<String, double[]> calls = solve(60000.0, 3300.0);
    assertTrue(calls.get("delivery recycle")[1] > 1.0);
    assertTrue(calls.get("export mixer")[1] > 1.0);
    assertEquals(1.0, calls.get("train2 recycle")[1]);
  }

  /** A backward material dependency can hide an update until a later iteration. */
  @Test
  void reversedBranchKeepsItsConfirmationPasses() {
    settle(false, true);
    Map<String, double[]> calls = solve(60000.0, 3300.0);
    assertTrue(calls.get("train1 recycle")[1] > 1.0);
  }

  /** Coordinated acceleration needs a fresh vector of all tear residuals. */
  @Test
  void coordinatedAccelerationKeepsAllTears() {
    settle(false, false);
    process.setUseCoordinatedRecycleAcceleration(true);
    Map<String, double[]> calls = solve(60000.0, 3300.0);
    assertTrue(calls.get("train0 recycle")[1] > 1.0);
    assertEquals(calls.get("train0 recycle")[1], calls.get("train1 recycle")[1]);
  }
}
