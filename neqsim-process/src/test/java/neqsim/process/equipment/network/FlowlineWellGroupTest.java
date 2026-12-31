package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.WellstreamRecombiner;

/**
 * Tests for {@link FlowlineWellGroup}: well masking, fixed choke pressure drops, operating branch selection and the
 * pressure balance of the shared flowline.
 *
 * @author NeqSim
 * @version 1.0
 */
class FlowlineWellGroupTest {
  private static final double DISCHARGE = 60.0;
  private static WellstreamRecombiner recombiner;

  /** Build the shared recombiner once; the characterization flash is the same for every test. */
  @BeforeAll
  static void createRecombiner() {
    SystemInterface f = new SystemSrkEos(273.15 + 90.0, 250.0);
    f.addComponent("methane", 0.50);
    f.addComponent("ethane", 0.06);
    f.addComponent("propane", 0.05);
    f.addComponent("n-pentane", 0.04);
    f.addComponent("n-heptane", 0.15);
    f.addComponent("nC10", 0.20);
    f.addComponent("water", 0.001);
    f.setMixingRule("classic");
    recombiner = new WellstreamRecombiner(f);
  }

  /**
   * Two wells on one flowline.
   *
   * @return group with a flowline and two wells named A and B
   */
  private static FlowlineWellGroup group() {
    FlowlineWellGroup g = new FlowlineWellGroup("FL1");
    List<FlowlineWellGroup.PipeSegment> flowline = Arrays.asList(
        new FlowlineWellGroup.PipeSegment(3000.0, 0.0, 0.25, 4.5e-5),
        new FlowlineWellGroup.PipeSegment(300.0, 120.0, 0.25, 4.5e-5));
    g.setFlowline(flowline, 335.0, 1.0, 1.0);
    g.setTopsideChokePressureDrop(3.0);
    addWell(g, "A", 40.0, 260.0, 4.0);
    addWell(g, "B", 25.0, 230.0, 4.0);
    return g;
  }

  private static void addWell(FlowlineWellGroup g, String name, double pi, double pr, double treeDp) {
    FlowlineWellGroup.Well w = g.addWell(name, recombiner.recombine(150.0, 0.1), InflowPerformance.linear(pi, pr));
    w.setTubing(2300.0, 2000.0, 0.1, 3.0e-5);
    w.setTreeChokePressureDrop(treeDp);
    w.setJumper(Arrays.asList(new FlowlineWellGroup.PipeSegment(600.0, 5.0, 0.2, 4.5e-5)), 340.0);
  }

  @Test
  void solvedGroupHonoursTheDischargePressure() {
    FlowlineWellGroup.Result r = group().solve(DISCHARGE);
    assertTrue(r.isConverged());
    assertEquals(FlowlineWellGroup.Status.CONVERGED, r.getStatus());
    assertFalse(r.isAllDead());
    assertEquals(DISCHARGE, r.getDischargePressure(), 1.0);
    assertTrue(r.getWellResult("A").getRate() > 100.0);
    assertTrue(r.getWellResult("B").getRate() > 100.0);
    double sum = r.getWellResult("A").getRate() + r.getWellResult("B").getRate();
    assertEquals(sum, r.getTotalLiquidRate(), 1.0e-9);
    FlowlineWellGroup.WellResult a = r.getWellResult("A");
    assertTrue(a.getFlowingBottomHolePressure() > a.getWellheadPressure());
    assertEquals(a.getWellheadPressure() - 4.0, a.getTreeOutletPressure(), 1.0e-9);
    assertTrue(a.getTreeOutletPressure() > a.getManifoldPressure() - 1.0e-9);
    assertEquals(r.getManifoldPressure(), a.getManifoldPressure(), 1.0);
  }

  @Test
  void maskedWellGetsNoRateAndTheOtherWellProducesMore() {
    FlowlineWellGroup g = group();
    FlowlineWellGroup.Result both = g.solve(DISCHARGE);
    g.getWell("B").setActive(false);
    FlowlineWellGroup.Result onlyA = g.solve(DISCHARGE);
    assertEquals(0.0, onlyA.getWellResult("B").getRate(), 0.0);
    assertTrue(Double.isNaN(onlyA.getWellResult("B").getWellheadPressure()));
    assertTrue(onlyA.getWellResult("A").getRate() > both.getWellResult("A").getRate());
    g.getWell("A").setActive(false);
    FlowlineWellGroup.Result none = g.solve(DISCHARGE);
    assertTrue(none.isAllDead());
    assertEquals(FlowlineWellGroup.Status.ALL_DEAD, none.getStatus());
    assertEquals(0.0, none.getTotalLiquidRate(), 0.0);
  }

  /** A tall riser prevents delivery even though the wells can flow at the lower pressure bound. */
  @Tag("slow")
  @Test
  void noOperatingPointDiscardsTrialRates() {
    FlowlineWellGroup g = group();
    g.setFlowline(Arrays.asList(new FlowlineWellGroup.PipeSegment(6000, 5500, 0.25, 4.5e-5)), 335, 1, 1);
    FlowlineWellGroup.Result r = g.solve(DISCHARGE);
    assertEquals(FlowlineWellGroup.Status.NO_OPERATING_POINT, r.getStatus());
    assertFalse(r.isConverged());
    assertTrue(Double.isNaN(r.getManifoldPressure()));
    assertEquals(0, r.getTotalLiquidRate());
    assertEquals(FlowlineWellGroup.Status.NO_OPERATING_POINT, g.solve(300).getStatus());
  }

  /** The gas meter is independent of the liquid rate, even for a non-producing active well. */
  @Tag("slow")
  @Test
  void fixedInjectionConservesGasAndIncreasesLowGorProduction() {
    FlowlineWellGroup g = group();
    g.getWell("A").setActive(false);
    g.getWell("B").setReservoirPressure(30);
    SystemInterface gas = new SystemSrkEos(300, 120);
    gas.addComponent("methane", 1);
    gas.setMixingRule("classic");
    g.getWell("B").setFixedLiftGas(10000, gas, 2000);
    WellstreamRecombiner.Wellstream feed = recombiner.recombine(50, 0.1);
    InflowPerformance ipr = InflowPerformance.backPressure(1.0, 0.8, 260);
    FlowlineWellGroup.Well w = g.addWell("C", feed, ipr);
    w.setTubing(2300, 2000, 0.12, 3e-5);
    double previous = g.solve(DISCHARGE).getTotalLiquidRate();
    assertTrue(previous > 0);
    for (double rate : new double[] {20000, 40000}) {
      w.setFixedLiftGas(rate, gas, 1800);
      FlowlineWellGroup.Result r = g.solve(DISCHARGE);
      assertTrue(r.isConverged());
      double liquid = r.getTotalLiquidRate();
      assertTrue(liquid > previous, previous + " to " + liquid);
      assertEquals(ipr.rate(r.getWellResult("C").getFlowingBottomHolePressure()), liquid, 1e-6);
      assertEquals((rate + 10000) * 101325 / (8.314462618 * 288.15 * 86400),
          r.getFlowlineMolarRate() - feed.molarFlowRate(liquid), 1e-8);
      previous = liquid;
    }
    assertThrows(IllegalArgumentException.class, () -> w.setFixedLiftGas(10000, gas, 2400));
  }

  @Test
  void largerFixedChokePressureDropLowersTheRate() {
    FlowlineWellGroup g = group();
    double base = g.solve(DISCHARGE).getWellResult("A").getRate();
    g.getWell("A").setTreeChokePressureDrop(20.0);
    double choked = g.solve(DISCHARGE).getWellResult("A").getRate();
    assertTrue(choked < base - 20.0, "base " + base + " choked " + choked);
  }

  @Test
  void referenceRateBranchGivesTheSameRootOnAMonotonicCurve() {
    FlowlineWellGroup g = group();
    double base = g.solve(DISCHARGE).getWellResult("A").getRate();
    g.getWell("A").setReferenceRate(0.6 * base);
    double near = g.solve(DISCHARGE).getWellResult("A").getRate();
    assertEquals(base, near, 0.03 * base);
  }

  @Test
  void higherDischargePressureLowersTotalRate() {
    FlowlineWellGroup g = group();
    double low = g.solve(DISCHARGE).getTotalLiquidRate();
    double high = g.solve(DISCHARGE + 15.0).getTotalLiquidRate();
    assertTrue(high < low);
  }

  @Test
  void documentationExampleRuns() {
    WellstreamRecombiner recombiner = FlowlineWellGroupTest.recombiner;
    FlowlineWellGroup group = new FlowlineWellGroup("PA11");
    group.setFlowline(Arrays.asList(new FlowlineWellGroup.PipeSegment(3000.0, 0.0, 0.25, 4.5e-5),
        new FlowlineWellGroup.PipeSegment(300.0, 120.0, 0.25, 4.5e-5)), 335.0, 1.0, 1.0);
    group.setTopsideChokePressureDrop(3.0);
    FlowlineWellGroup.Well well = group.addWell("A", recombiner.recombine(150.0, 0.1),
        InflowPerformance.linear(40.0, 260.0));
    well.setTubing(2300.0, 2000.0, 0.1, 3.0e-5);
    well.setTreeChokePressureDrop(4.0);
    FlowlineWellGroup.Result result = group.solve(60.0);
    assertTrue(result.getWellResult("A").getRate() > 100.0);
    assertFalse(result.isMarginal());
  }

  @Test
  void wellReservoirPressureCalibrationChangesTheRateButNotTheCallerInflow() {
    FlowlineWellGroup g = group();
    InflowPerformance callerInflow = InflowPerformance.linear(30.0, 240.0);
    FlowlineWellGroup.Well c = g.addWell("C", recombiner.recombine(150.0, 0.1), callerInflow);
    c.setTubing(2300.0, 2000.0, 0.1, 3.0e-5);
    c.setActive(false);
    FlowlineWellGroup.Well a = g.getWell("A");
    double base = g.solve(DISCHARGE).getWellResult("A").getRate();
    double pr = a.calibrateReservoirPressure(150.0, 40.0 * 130.0);
    assertEquals(280.0, pr, 1.0e-6);
    assertEquals(280.0, a.getReservoirPressure(), 1.0e-6);
    assertTrue(g.solve(DISCHARGE).getWellResult("A").getRate() > base);
    c.setReservoirPressure(250.0);
    assertEquals(240.0, callerInflow.getReservoirPressure(), 0.0);
  }

  @Test
  void invalidSetupIsRejected() {
    FlowlineWellGroup g = new FlowlineWellGroup("empty");
    assertThrows(IllegalStateException.class, () -> g.solve(DISCHARGE));
    assertThrows(IllegalArgumentException.class,
        () -> g.setFlowline(Arrays.<FlowlineWellGroup.PipeSegment>asList(), 300.0, 1.0, 1.0));
    FlowlineWellGroup two = group();
    assertThrows(IllegalArgumentException.class, () -> addWell(two, "A", 10.0, 200.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> new FlowlineWellGroup.PipeSegment(0.0, 0.0, 0.1, 0.0));
  }
}
