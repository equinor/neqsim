package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Verifies that a column whose specifications admit no steady state is not reported as solved.
 *
 * <p>
 * The case is the TEG regeneration still from GitHub issue 4961: fixed reboiler and condenser temperatures at about 1.1
 * bara. The reboiler temperature fixes the water left in the lean TEG and the condenser temperature fixes how much
 * water the overhead gas can carry. At a 95 C condenser more water enters than those two outlets can carry, so the
 * surplus circulates between reboiler and condenser and the internal reflux grows without bound. At 100 C the problem
 * is well-posed.
 * </p>
 *
 * <p>
 * The same still is the case of GitHub issue 5515: a recycle loop solves the column again and again, and each of those
 * solves used to run to the iteration limit before it reported the accumulation. The solver now stops as soon as
 * internal traffic keeps growing while the products have settled with the overall material balance open.
 * </p>
 *
 * @author NeqSim / AI-assisted
 * @version 1.0
 */
class DistillationColumnInternalFlowStationarityTest extends neqsim.NeqSimTest {
  /** Still pressure in bara. */
  private static final double PRESSURE_BARA = 1.10325;

  /**
   * Build and run the TEG still with fixed reboiler and condenser temperatures.
   *
   * @param condenserTemperatureC condenser outlet temperature in Celsius
   * @return the solved column
   */
  private static DistillationColumn runTegStill(double condenserTemperatureC) {
    double richTegKgPerHour = 5500.0;
    double waterWeightPercent = 5.0;
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 120.0, PRESSURE_BARA);
    fluid.addComponent("nitrogen", 0.03, "kg/hr");
    fluid.addComponent("CO2", 2.0, "kg/hr");
    fluid.addComponent("methane", 5.0, "kg/hr");
    fluid.addComponent("ethane", 1.0, "kg/hr");
    fluid.addComponent("water", waterWeightPercent / 100.0 * richTegKgPerHour, "kg/hr");
    fluid.addComponent("TEG", (100.0 - waterWeightPercent) / 100.0 * richTegKgPerHour, "kg/hr");
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(false);

    Stream feed = new Stream("rich TEG", fluid);
    feed.setTemperature(120.0, "C");
    feed.setPressure(PRESSURE_BARA, "bara");

    SystemInterface strippingFluid = fluid.clone();
    strippingFluid.setMolarComposition(new double[] {0.0, 0.0, 1.0, 0.0, 0.0, 0.0});
    Stream strippingGas = new Stream("stripping gas", strippingFluid);
    strippingGas.setFlowRate(50.0, "kg/hr");
    strippingGas.setTemperature(204.0, "C");
    strippingGas.setPressure(PRESSURE_BARA, "bara");

    DistillationColumn column = new DistillationColumn("still", 1, true, true);
    column.addFeedStream(feed, 1);
    column.getTray(1).addStream(strippingGas);
    column.getReboiler().setOutTemperature(273.15 + 204.0);
    column.getCondenser().setOutTemperature(273.15 + condenserTemperatureC);
    column.setTopPressure(PRESSURE_BARA);
    column.setBottomPressure(PRESSURE_BARA);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(strippingGas);
    process.add(column);
    process.run();
    return column;
  }

  /** A condenser below the dew point of the net overhead has no steady state and must not report solved. */
  @Test
  void infeasibleFixedTemperatureStillIsNotReportedSolved() {
    DistillationColumn column = runTegStill(95.0);

    assertFalse(column.solved(), "A column accumulating water between reboiler and condenser must not be solved");
    assertEquals(DistillationColumn.SolveStatus.FAILED, column.getLastSolveStatus());
    assertTrue(column.getLastInternalFlowChange() > column.getInternalFlowStationarityTolerance(),
        "Internal flows should still be changing: " + column.getLastInternalFlowChange());
    assertTrue(column.getLastInternalFlowGrowth() > 0.0, "Internal traffic should be growing, not oscillating");
    assertTrue(column.isInternalInventoryAccumulating(), column.getConvergenceDiagnostics());
    assertTrue(column.getLastSolveStatusReason().contains("accumulating"),
        "The status reason should explain the accumulation: " + column.getLastSolveStatusReason());
    assertTrue(column.getConvergenceDiagnostics().contains("internal flow change per sweep"),
        "Diagnostics should report the internal flow change");
  }

  /** The same still with a condenser above the overhead dew point keeps solving to the established reflux. */
  @Test
  void wellPosedFixedTemperatureStillStillSolves() {
    DistillationColumn column = runTegStill(100.0);

    assertTrue(column.solved(), column.getConvergenceDiagnostics());
    assertEquals(DistillationColumn.SolveStatus.RIGOROUS_CONVERGED, column.getLastSolveStatus());
    assertTrue(column.getLastInternalFlowChange() <= column.getInternalFlowStationarityTolerance(),
        "Internal flows should be settled: " + column.getLastInternalFlowChange());
    assertFalse(column.isInternalInventoryAccumulating());
    assertEquals(9.2, column.getCondenser().getLiquidOutStream().getFlowRate("kg/hr"), 0.5,
        "Reflux should match the value reported by jneqsim 3.26 and 3.28");
  }

  /**
   * A still without a steady state is stopped before the iteration limit, and a repeated solve of it, as a recycle loop
   * makes, is stopped after a few sweeps with the same verdict.
   */
  @Test
  void infeasibleStillStopsBeforeTheIterationLimit() {
    DistillationColumn column = runTegStill(70.0);

    assertEquals(DistillationColumn.SolveStatus.FAILED, column.getLastSolveStatus());
    assertTrue(column.isInternalInventoryAccumulating(), column.getConvergenceDiagnostics());
    assertTrue(column.getLastIterationCount() < 86,
        "The first solve should stop before the 86 sweep limit of a three-stage column: "
            + column.getLastIterationCount());
    double refluxAfterFirstSolve = column.getCondenser().getLiquidOutStream().getFlowRate("kg/hr");

    column.run();

    assertTrue(column.getLastIterationCount() <= 20,
        "A repeated solve should stop within a few sweeps: " + column.getLastIterationCount());
    assertFalse(column.solved(), "The repeated solve must not be reported solved");
    assertEquals(DistillationColumn.SolveStatus.FAILED, column.getLastSolveStatus());
    assertTrue(column.isInternalInventoryAccumulating(), column.getConvergenceDiagnostics());
    assertTrue(column.getLastInternalFlowGrowth() > column.getInternalFlowStationarityTolerance(),
        "The reported growth should be above the tolerance: " + column.getLastInternalFlowGrowth());
    assertTrue(column.getLastSolveStatusReason().contains("accumulating"),
        "The status reason should explain the accumulation: " + column.getLastSolveStatusReason());
    assertTrue(column.getCondenser().getLiquidOutStream().getFlowRate("kg/hr") > refluxAfterFirstSolve,
        "Reflux keeps growing from one solve to the next");
  }

  /** The window of the early accumulation check follows the number of stages, is even, and is bounded. */
  @Test
  void accumulationExitWindowFollowsStageCount() {
    assertEquals(4, DistillationColumn.accumulationExitWindow(1));
    assertEquals(4, DistillationColumn.accumulationExitWindow(3));
    assertEquals(6, DistillationColumn.accumulationExitWindow(5));
    assertEquals(6, DistillationColumn.accumulationExitWindow(6));
    assertEquals(12, DistillationColumn.accumulationExitWindow(11));
    assertEquals(20, DistillationColumn.accumulationExitWindow(19));
    assertEquals(20, DistillationColumn.accumulationExitWindow(40));
  }

  /** Growth ratios from short windows are put on the scale of the 20 sweep windows of the end-of-solve verdict. */
  @Test
  void accumulationGrowthRatioScalesWithWindowLength() {
    assertEquals(0.8, DistillationColumn.accumulationGrowthRatio(20), 1.0e-12);
    assertEquals(Math.sqrt(0.8), DistillationColumn.accumulationGrowthRatio(10), 1.0e-12);
    assertEquals(Math.pow(0.8, 0.2), DistillationColumn.accumulationGrowthRatio(4), 1.0e-12);

    double[] converging = new double[] {0.0, 8.0, 12.0, 14.0, 15.0};
    assertEquals(Math.pow(0.25, 10.0),
        DistillationColumn.normalizedInternalTrafficGrowthRatio(converging, converging.length, 2), 1.0e-12);
    double[] accumulating = new double[] {0.0, 10.0, 20.0, 30.0, 40.0};
    assertEquals(1.0, DistillationColumn.normalizedInternalTrafficGrowthRatio(accumulating, accumulating.length, 2),
        1.0e-12);
    assertTrue(Double.isNaN(DistillationColumn.normalizedInternalTrafficGrowthRatio(accumulating, 4, 2)),
        "two full windows are needed");
  }

  /** The product histories fill up and then slide, like the internal traffic history they are aligned with. */
  @Test
  void sweepValueHistorySlidesWhenFull() {
    double[] history = new double[3];
    DistillationColumn.recordSweepValue(history, 0, 1.0);
    DistillationColumn.recordSweepValue(history, 1, 2.0);
    DistillationColumn.recordSweepValue(history, 2, 3.0);
    assertEquals(1.0, history[0], 0.0);
    assertEquals(3.0, history[2], 0.0);
    DistillationColumn.recordSweepValue(history, 3, 4.0);
    assertEquals(2.0, history[0], 0.0);
    assertEquals(3.0, history[1], 0.0);
    assertEquals(4.0, history[2], 0.0);
  }

  /**
   * Fill an array with a value that changes by a constant step per sweep.
   *
   * @param start value of the first sweep
   * @param step change per sweep
   * @param count number of sweeps
   * @return the series
   */
  private static double[] linearSeries(double start, double step, int count) {
    double[] series = new double[count];
    for (int i = 0; i < count; i++) {
      series[i] = start + step * i;
    }
    return series;
  }

  /** Steady traffic growth with settled products and an open overall balance is accumulation. */
  @Test
  void settledProductsWithOpenBalanceAreAccumulation() {
    int window = 4;
    int count = 2 * window + 1;
    double feed = 1000.0;
    double tolerance = 1.0e-3;
    double[] traffic = linearSeries(2000.0, 10.0, count);
    double[] bottom = linearSeries(900.0, 0.0, count);
    double[] overhead = linearSeries(80.0, 0.0, count);

    assertTrue(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, bottom, overhead, count, window, feed,
        tolerance, 30));
    assertTrue(DistillationColumn.isMaterialBalanceOpenWithSettledProducts(bottom, overhead, count, window, feed,
        tolerance, 30));
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, bottom, overhead, count - 1, window,
        feed, tolerance, 30), "two full windows are needed");
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, bottom, overhead, count, window, feed,
        Double.POSITIVE_INFINITY, 30), "an infinite tolerance switches the check off");
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, bottom, overhead, count, window, 0.0,
        tolerance, 30), "a column without feed is not judged");
  }

  /** Products that are still moving towards closing the balance are a column building up reflux, not accumulation. */
  @Test
  void movingProductsAreNotAccumulation() {
    int window = 4;
    int count = 2 * window + 1;
    double feed = 1000.0;
    double tolerance = 1.0e-3;
    double[] traffic = linearSeries(2000.0, 10.0, count);
    double[] overhead = linearSeries(80.0, 0.0, count);

    // Bottoms rise by 2 kg/hr per sweep and the gap is 4 kg/hr: two more sweeps close it.
    double[] closing = linearSeries(900.0, 2.0, count);
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, closing, overhead, count, window, feed,
        tolerance, 30));
    assertFalse(DistillationColumn.isMaterialBalanceOpenWithSettledProducts(closing, overhead, count, window, feed,
        tolerance, 30));

    // Bottoms rise by 0.01 kg/hr per sweep against a gap near 20 kg/hr: about 2000 sweeps to close. That is out of
    // reach with 30 sweeps left, but within the margin when 1000 sweeps are left.
    double[] creeping = linearSeries(900.0, 0.01, count);
    assertTrue(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, creeping, overhead, count, window, feed,
        tolerance, 30));
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, creeping, overhead, count, window, feed,
        tolerance, 1000));

    double[] closed = linearSeries(920.0, 0.0, count);
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(traffic, closed, overhead, count, window, feed,
        tolerance, 30), "a closed overall balance is not accumulation");
  }

  /** Traffic growth that shrinks, reverses or is close to the tolerance never stops a solve early. */
  @Test
  void decayingOrSmallTrafficGrowthIsNotAccumulation() {
    int window = 4;
    int count = 2 * window + 1;
    double feed = 1000.0;
    double tolerance = 1.0e-3;
    double[] bottom = linearSeries(900.0, 0.0, count);
    double[] overhead = linearSeries(80.0, 0.0, count);

    double[] decaying = new double[] {2000.0, 2010.0, 2020.0, 2030.0, 2040.0, 2045.0, 2050.0, 2055.0, 2060.0};
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(decaying, bottom, overhead, count, window, feed,
        tolerance, 30), "growth that halves between the windows is convergence");

    double[] reversing = linearSeries(2000.0, 10.0, count);
    reversing[6] = reversing[5] - 1.0;
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(reversing, bottom, overhead, count, window, feed,
        tolerance, 30), "traffic must grow on every sweep");

    double[] small = linearSeries(2000.0, 1.5, count);
    assertFalse(DistillationColumn.isAccumulationBeyondRemainingSweeps(small, bottom, overhead, count, window, feed,
        tolerance, 30), "growth below twice the tolerance is a solve about to settle");
  }

  /** The flow-step measure sums absolute tray outlet flow changes relative to the feed. */
  @Test
  void internalFlowStepIsRelativeToFeed() {
    double step = DistillationColumn.measureInternalFlowStep(new double[] {100.0, 10.0}, new double[] {20.0, 30.0},
        new double[] {104.0, 9.0}, new double[] {23.0, 30.0}, 100.0);
    assertEquals(0.08, step, 1.0e-12);
    assertTrue(Double.isInfinite(DistillationColumn.measureInternalFlowStep(new double[] {1.0}, new double[] {1.0},
        new double[] {2.0}, new double[] {1.0}, 0.0)));
  }

  /** The growth trend is averaged over a sliding window so one sweep against the trend does not flip its sign. */
  @Test
  void internalTrafficGrowthIsAveragedOverWindow() {
    double[] history = new double[4];
    int count = 0;
    double[] vapor = new double[] {0.0};
    assertTrue(Double.isNaN(DistillationColumn.averageInternalTrafficGrowth(history, count, 100.0)));
    double[] totals = new double[] {100.0, 110.0, 120.0, 130.0, 125.0};
    for (double total : totals) {
      count = DistillationColumn.recordInternalTraffic(history, count, new double[] {total}, vapor);
    }
    assertEquals(4, count);
    // Window holds 110, 120, 130, 125: net +15 over 3 sweeps despite the last sweep falling by 5.
    assertEquals(0.05, DistillationColumn.averageInternalTrafficGrowth(history, count, 100.0), 1.0e-12);
  }

  /** Shrinking growth is convergence; growth that does not shrink between windows is accumulation. */
  @Test
  void internalTrafficGrowthRatioSeparatesConvergenceFromAccumulation() {
    double[] converging = new double[] {0.0, 8.0, 12.0, 14.0, 15.0};
    assertEquals(0.25, DistillationColumn.internalTrafficGrowthRatio(converging, converging.length, 2), 1.0e-12);

    double[] accumulating = new double[] {0.0, 10.0, 20.0, 30.0, 40.0};
    assertEquals(1.0, DistillationColumn.internalTrafficGrowthRatio(accumulating, accumulating.length, 2), 1.0e-12);

    assertTrue(Double.isNaN(DistillationColumn.internalTrafficGrowthRatio(accumulating, 4, 2)),
        "two full windows are needed");
    double[] shrinking = new double[] {40.0, 30.0, 20.0, 10.0, 0.0};
    assertTrue(Double.isNaN(DistillationColumn.internalTrafficGrowthRatio(shrinking, shrinking.length, 2)),
        "falling traffic is not accumulation");
  }

  /** The stationarity tolerance must be positive; infinity switches the check off. */
  @Test
  void internalFlowStationarityToleranceIsValidated() {
    DistillationColumn column = new DistillationColumn("still", 1, true, true);
    assertEquals(1.0e-3, column.getInternalFlowStationarityTolerance(), 1.0e-15,
        "the default follows the default mass balance tolerance");
    column.setMassBalanceTolerance(0.16);
    assertEquals(1.0e-2, column.getInternalFlowStationarityTolerance(), 1.0e-15,
        "loosening the mass balance tolerance loosens the default internal flow tolerance");
    column.setMassBalanceTolerance(1.0e-8);
    assertEquals(1.0e-3, column.getInternalFlowStationarityTolerance(), 1.0e-15,
        "a very tight mass balance must not make the internal flow tolerance unattainable");
    assertThrows(IllegalArgumentException.class, () -> column.setInternalFlowStationarityTolerance(0.0));
    assertThrows(IllegalArgumentException.class, () -> column.setInternalFlowStationarityTolerance(Double.NaN));
    column.setInternalFlowStationarityTolerance(Double.POSITIVE_INFINITY);
    assertEquals(Double.POSITIVE_INFINITY, column.getInternalFlowStationarityTolerance(), 0.0);
  }
}
