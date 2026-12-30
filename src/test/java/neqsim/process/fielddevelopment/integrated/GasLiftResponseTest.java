package neqsim.process.fielddevelopment.integrated;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TubingPerformance;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.fielddevelopment.reservoir.RecombinationFluidFactory;
import neqsim.process.fielddevelopment.reservoir.TubingVlpProvider;
import neqsim.process.fielddevelopment.reservoir.VlpProvider;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests the calculated gas-lift response against closed-form operating points and a tubing model. */
class GasLiftResponseTest {
  private static final double PI = 10.0;
  private static final double RESERVOIR_PRESSURE = 200.0;
  private static final double SLIP = 20000.0;

  /**
   * U-shaped lift curve: head that falls with lift gas plus a slip term that falls with rate.
   *
   * @return analytic lift model
   */
  private static VlpProvider tubing() {
    return (rate, thp, wct, gor, lift) -> thp + 120.0 - 4.0e-4 * lift + 100.0 * wct + SLIP / rate;
  }

  /**
   * Larger root of {@code pr - q / PI = head + slip / q}.
   *
   * @param lift lift-gas rate in Sm3/day
   * @return oil rate in Sm3/day, zero without a real root
   */
  private static double exactRate(double lift) {
    double margin = RESERVOIR_PRESSURE - (20.0 + 120.0 - 4.0e-4 * lift);
    double root = margin * margin - 4.0 * SLIP / PI;
    return root < 0.0 ? 0.0 : 0.5 * PI * (margin + Math.sqrt(root));
  }

  /** The stable root is found at every lift rate, and the well starts where the curves touch. */
  @Test
  void matchesClosedFormRatesAndStartOfFlow() {
    double[] lift = {0.0, 50000.0, 100000.0, 150000.0};
    GasLiftResponse response = new GasLiftResponse(InflowPerformance.linear(PI, RESERVOIR_PRESSURE), tubing(), 20.0,
        0.0, 100.0, lift);
    double start = (2.0 * Math.sqrt(SLIP / PI) - 60.0) / 4.0e-4;
    assertTrue(start > 50000.0 && start < 100000.0);
    assertEquals(start, response.getKickOffLiftRate(), 5.0);
    GasLiftPerformanceCurve curve = response.getCurve();
    for (double rate : lift) {
      assertEquals(exactRate(rate), curve.oilRateAt(rate), 0.05);
    }
    assertEquals(0.0, curve.oilRateAt(start - 10.0), 0.0);
    // At the start of flow the oil rate jumps to the tangent point sqrt(slip * PI).
    assertEquals(Math.sqrt(SLIP * PI), curve.oilRateAt(start + 10.0), 10.0);
    assertEquals(0, response.getFailedEvaluations());
  }

  /** A budget below the start of flow gives no oil, so the allocator must not spend it on the dead well. */
  @Test
  void allocatorDoesNotFeedADeadWellBelowItsStartOfFlow() {
    GasLiftResponse dead = new GasLiftResponse(InflowPerformance.linear(PI, RESERVOIR_PRESSURE), tubing(), 20.0, 0.0,
        100.0, new double[] {0.0, 50000.0, 100000.0, 150000.0});
    GasLiftNetworkOptimizer optimizer = new GasLiftNetworkOptimizer();
    optimizer.addWell("dead", dead.getCurve());
    optimizer.addWell("flowing", new GasLiftPerformanceCurve(new double[] {0.0, 60000.0}, new double[] {500.0, 520.0}));
    GasLiftNetworkOptimizer.AllocationResult small = optimizer.allocate(60000.0);
    assertEquals(0.0, small.getOilRates().get("dead"), 0.0);
    assertEquals(520.0, small.getTotalOil(), 1.0e-6);
    GasLiftNetworkOptimizer.AllocationResult large = optimizer.allocate(100000.0);
    assertEquals(exactRate(100000.0), large.getOilRates().get("dead"), 30.0);
  }

  /** Inflow is on liquid and the lift model on oil. */
  @Test
  void waterCutSeparatesOilFromLiquid() {
    VlpProvider flat = (rate, thp, wct, gor, lift) -> thp + 100.0;
    GasLiftResponse response = new GasLiftResponse(InflowPerformance.linear(PI, RESERVOIR_PRESSURE), flat, 20.0, 0.4,
        100.0, new double[] {0.0, 1.0});
    assertEquals(0.6 * PI * 80.0, response.getOilRates()[0], 0.02);
    assertEquals(120.0, response.getBottomHolePressures()[0], 0.01);
  }

  /** Rates without a tubing solution count as not flowing and are reported. */
  @Test
  void failedTubingEvaluationsAreCounted() {
    VlpProvider none = (rate, thp, wct, gor, lift) -> Double.NaN;
    GasLiftResponse response = new GasLiftResponse(InflowPerformance.linear(PI, RESERVOIR_PRESSURE), none, 20.0, 0.0,
        100.0, new double[] {0.0, 1.0e5});
    assertEquals(0.0, response.getOilRates()[1], 0.0);
    assertTrue(Double.isNaN(response.getKickOffLiftRate()));
    assertEquals(response.getEvaluations(), response.getFailedEvaluations());
  }

  /** Invalid inputs are refused. */
  @Test
  void refusesInvalidInput() {
    InflowPerformance inflow = InflowPerformance.linear(PI, RESERVOIR_PRESSURE);
    assertThrows(IllegalArgumentException.class,
        () -> new GasLiftResponse(inflow, tubing(), 20.0, 1.0, 100.0, new double[] {0.0, 1.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new GasLiftResponse(inflow, tubing(), 20.0, 0.0, 100.0, new double[] {1.0, 1.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new GasLiftResponse(inflow, tubing(), 20.0, 0.0, 100.0, new double[] {1.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new GasLiftResponse(null, tubing(), 20.0, 0.0, 100.0, new double[] {0.0, 1.0}));
  }

  /** The documented example: a well that is dead without lift gas has an optimum lift rate with a tubing model. */
  @Test
  void tubingModelGivesStartOfFlowAndOptimum() {
    SystemInterface template = new SystemSrkEos(353.15, 100.0);
    template.addComponent("methane", 0.5);
    template.addComponent("ethane", 0.05);
    template.addComponent("nC10", 0.45);
    template.setMixingRule("classic");
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    SystemInterface oil = new SystemSrkEos(288.15, 1.01325);
    oil.addComponent("nC10", 1.0);
    oil.setMixingRule("classic");

    RecombinationFluidFactory wellStream = new RecombinationFluidFactory(template, gas, oil).setRateBasis("OIL")
        .setWaterRatioType("WCT").setGasRatioType("GOR");
    TubingVlpProvider tubing = new TubingVlpProvider(wellStream, 2500.0, 0.1)
        .setCorrelation(TubingPerformance.CorrelationType.HASAN_KABIR).setTemperatures(80.0, 40.0)
        .setNumberOfSegments(5);
    double[] lift = {0.0, 50000.0, 100000.0, 200000.0, 400000.0, 800000.0};
    GasLiftResponse response = new GasLiftResponse(InflowPerformance.linear(10.0, 160.0), tubing, 20.0, 0.0, 30.0,
        lift);
    GasLiftPerformanceCurve curve = response.getCurve();

    assertEquals(0.0, curve.oilRateAt(0.0), 0.0);
    assertTrue(response.getKickOffLiftRate() > 0.0);
    double optimum = curve.optimalLiftRate();
    assertTrue(optimum > response.getKickOffLiftRate() && optimum < 800000.0);
    double oilRate = curve.oilRateAt(optimum);
    assertEquals(160.0 - oilRate / 10.0, tubing.bottomHolePressure(oilRate, 20.0, 0.0, 30.0, optimum), 0.1);
  }
}
