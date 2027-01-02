package neqsim.process.fielddevelopment.integrated;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.fielddevelopment.integrated.LinearProductionAllocator.LimitResult;
import neqsim.process.fielddevelopment.integrated.LinearProductionAllocator.Result;

/**
 * Linear production allocation with shadow prices, EvenSol/NeqSim-Colab#610 item 3.
 *
 * @author NeqSim
 * @version 1.0
 */
class LinearProductionAllocatorTest {
  /** Relative tolerance of rates and prices. */
  private static final double TOLERANCE = 1.0e-6;

  /**
   * Three wells with different gas/oil ratio, water cut and lift response.
   *
   * @return wells
   */
  private ChokeableGasLiftWell[] fleet() {
    return new ChokeableGasLiftWell[] {
        new ChokeableGasLiftWell("A", new GasLiftPerformanceCurve(900.0, 4.0, 0.006, 2.0e5)).setGor(120.0)
            .setWaterCut(0.2).setMaxChokeFraction(1.0),
        new ChokeableGasLiftWell("B", new GasLiftPerformanceCurve(600.0, 5.0, 0.008, 2.0e5)).setGor(300.0)
            .setWaterCut(0.5).setMaxChokeFraction(0.8),
        new ChokeableGasLiftWell("C", new GasLiftPerformanceCurve(400.0, 3.0, 0.004, 2.0e5)).setGor(80.0)
            .setWaterCut(0.7).setMaxChokeFraction(1.0)};
  }

  /**
   * Allocator for the fleet with gas, water and lift-gas limits.
   *
   * @param gas total gas limit in Sm3/day
   * @param water water limit in Sm3/day
   * @param lift lift-gas limit in Sm3/day
   * @return configured allocator
   */
  private LinearProductionAllocator allocator(double gas, double water, double lift) {
    LinearProductionAllocator allocator = new LinearProductionAllocator().addLimit("gas", 0, 0, 1, 0, gas)
        .addLimit("water", 0, 1, 0, 0, water).addLimit("lift gas", 0, 0, 0, 1, lift);
    for (ChokeableGasLiftWell well : fleet()) {
      allocator.addWell(well);
    }
    return allocator;
  }

  /** Two wells and one gas limit have a solution that can be worked out by hand. */
  @Test
  void matchesHandCalculation() {
    // Oil per gas is 1/100 for the first well and 1/200 for the second, so the first runs fully (100 000 Sm3/d gas)
    // and the second takes the remaining 50 000 Sm3/d: 250 Sm3/d oil. One more Sm3 gas gives 1/200 Sm3 oil.
    Result result = new LinearProductionAllocator()
        .addWell("low GOR", new double[] {0.0}, new double[] {1000.0}, new double[] {1.0e5}, new double[] {0.0})
        .addWell("high GOR", new double[] {0.0}, new double[] {800.0}, new double[] {1.6e5}, new double[] {100.0})
        .addLimit("gas", 0, 0, 1, 0, 1.5e5).addLimit("water", 0, 1, 0, 0, 500.0).solve();

    assertEquals(1000.0, result.getWells().get("low GOR").getOilRate(), 1.0e-3);
    assertEquals(250.0, result.getWells().get("high GOR").getOilRate(), 1.0e-3);
    assertEquals(0.3125, result.getWells().get("high GOR").getChokeFraction(), TOLERANCE);
    LimitResult gas = result.getLimits().get("gas");
    assertTrue(gas.isBinding());
    assertEquals(1.0 / 200.0, gas.getShadowPrice(), 1.0e-9);
    LimitResult water = result.getLimits().get("water");
    assertFalse(water.isBinding());
    assertEquals(31.25, water.getUsed(), 1.0e-3);
    assertEquals(0.0, water.getShadowPrice(), 1.0e-9);
    assertEquals(0.0, result.getDualityGap(), 1.0e-9);
  }

  /** The programme beats the greedy ranking when lift gas competes for the same compression capacity. */
  @Test
  void beatsGreedyRankingWithinTheSameLimits() {
    double gas = 3.5e5;
    double water = 1500.0;
    double lift = 2.5e5;
    ChokeAndGasLiftAllocationOptimizer greedy = new ChokeAndGasLiftAllocationOptimizer().setGasHandlingLimit(gas)
        .setWaterHandlingLimit(water).setLiftGasBudget(lift);
    for (ChokeableGasLiftWell well : fleet()) {
      greedy.addWell(well);
    }
    Result result = allocator(gas, water, lift).solve();

    assertTrue(result.getTotalOil() > 1.02 * greedy.optimize().getTotalOil(),
        "LP " + result.getTotalOil() + ", greedy " + greedy.optimize().getTotalOil());
    assertTrue(result.getTotalGas() <= gas * (1.0 + TOLERANCE));
    assertTrue(result.getTotalWater() <= water * (1.0 + TOLERANCE));
    assertTrue(result.getTotalLiftGas() <= lift * (1.0 + TOLERANCE));
    assertEquals(0.0, result.getDualityGap(), 1.0e-7);
    ChokeableGasLiftWell[] wells = fleet();
    for (ChokeableGasLiftWell well : wells) {
      LinearProductionAllocator.WellResult allocated = result.getWells().get(well.getName());
      assertFalse(allocated.isTimeShared());
      assertEquals(allocated.getOilRate(), well.oilRate(allocated.getChokeFraction(), allocated.getLiftGasRate()),
          0.01 * well.getCurve().oilRateAt(1.0e5));
    }
  }

  /** A shadow price is the change of the objective per unit of the limit. */
  @Test
  void shadowPricesMatchPerturbedLimits() {
    double gas = 3.5e5;
    double water = 1500.0;
    double lift = 2.5e5;
    Result base = allocator(gas, water, lift).solve();
    double step = 1.0e-4;
    double gasGain = (allocator(gas * (1 + step), water, lift).solve().getTotalOil() - base.getTotalOil())
        / (gas * step);
    double waterGain = (allocator(gas, water * (1 + step), lift).solve().getTotalOil() - base.getTotalOil())
        / (water * step);
    double gasPrice = base.getLimits().get("gas").getShadowPrice();
    double waterPrice = base.getLimits().get("water").getShadowPrice();
    assertTrue(gasPrice > 0.0);
    assertEquals(gasPrice, gasGain, 1.0e-3 * gasPrice);
    assertEquals(waterPrice, waterGain, 1.0e-3 * Math.max(waterPrice, 1.0e-3));
  }

  /** A well that needs lift gas to start cannot run steadily between shut-in and its kick-off point. */
  @Test
  void marksTimeSharedWells() {
    LinearProductionAllocator allocator = new LinearProductionAllocator().addWell("dead", new double[] {5.0e4, 1.0e5},
        new double[] {500.0, 600.0}, new double[] {1.0e5, 1.6e5}, new double[] {0.0, 0.0})
        .addLimit("lift gas", 0, 0, 0, 1, 2.5e4);
    LinearProductionAllocator.WellResult well = allocator.solve().getWells().get("dead");
    assertEquals(250.0, well.getOilRate(), 1.0e-3);
    assertTrue(well.isTimeShared());
    assertTrue(Double.isNaN(well.getChokeFraction()));

    allocator.addLimit("lift gas", 0, 0, 0, 1, 7.5e4);
    well = allocator.solve().getWells().get("dead");
    assertEquals(550.0, well.getOilRate(), 1.0e-3);
    assertFalse(well.isTimeShared());
  }

  /** Forced shut-in, well gas ceilings, zero capacity and costs in the objective are respected. */
  @Test
  void respectsWellLocksCeilingsAndCosts() {
    ChokeableGasLiftWell[] wells = fleet();
    wells[0].setForcedShut(true, "sand");
    wells[1].setGasHandlingLimit(1.0e5);
    LinearProductionAllocator allocator = new LinearProductionAllocator().addLimit("gas", 0, 0, 1, 0, 1.0e6);
    for (ChokeableGasLiftWell well : wells) {
      allocator.addWell(well);
    }
    Result result = allocator.solve();
    assertEquals(0.0, result.getWells().get("A").getOilRate(), 0.0);
    assertEquals(1.0e5, result.getWells().get("B").getGasRate(), 1.0);
    assertTrue(result.getWellGasCeilingShadowPrices().get("B") > 0.0);
    assertEquals(0.0, result.getLimits().get("gas").getShadowPrice(), 1.0e-12);

    double lift = result.getTotalLiftGas();
    assertTrue(allocator.setObjective(1.0, 0.0, 0.0, -0.01).solve().getTotalLiftGas() < lift);
    assertEquals(0.0, allocator.addLimit("gas", 0, 0, 1, 0, 0.0).solve().getTotalOil(), 1.0e-6);
  }

  /** The JSON result holds the wells and the limits with their shadow prices. */
  @Test
  void writesJson() {
    JsonObject json = JsonParser.parseString(allocator(3.5e5, 1500.0, 2.5e5).solve().toJson()).getAsJsonObject();
    assertEquals(3, json.getAsJsonArray("wells").size());
    JsonObject gas = json.getAsJsonArray("limits").get(0).getAsJsonObject();
    assertEquals("gas", gas.get("name").getAsString());
    assertTrue(gas.get("shadowPrice").getAsDouble() > 0.0);
  }

  /**
   * Two wells with the gas/oil ratios of the hand calculation, with rates multiplied by a scale.
   *
   * @param scale factor on every rate
   * @return allocator without limits
   */
  private LinearProductionAllocator twoWells(double scale) {
    return new LinearProductionAllocator().addWell("low GOR", new double[] {0.0}, new double[] {1000.0 * scale},
        new double[] {1.0e5 * scale}, new double[] {0.0}).addWell("high GOR", new double[] {0.0},
            new double[] {800.0 * scale}, new double[] {1.6e5 * scale}, new double[] {100.0 * scale});
  }

  /** Tied limits share one marginal value; how it is split between them is not unique. */
  @Test
  void splitsNoMoreThanTheMarginalValueBetweenTiedLimits() {
    Result result = twoWells(1.0).addLimit("gas", 0, 0, 1, 0, 1.5e5).addLimit("gas copy", 0, 0, 1, 0, 1.5e5).solve();

    assertEquals(1250.0, result.getTotalOil(), 1.0e-3);
    double first = result.getLimits().get("gas").getShadowPrice();
    double second = result.getLimits().get("gas copy").getShadowPrice();
    assertTrue(first >= -1.0e-12 && second >= -1.0e-12);
    assertEquals(1.0 / 200.0, first + second, 1.0e-9);
    assertEquals(0.0, result.getDualityGap(), 1.0e-9);
  }

  /** A limit that no well contributes to is free, and a harmful objective shuts every well. */
  @Test
  void handlesEmptyRowsAndNegativeObjective() {
    Result result = twoWells(1.0).addLimit("unused", 0, 0, 0, 0, 10.0).addLimit("gas", 0, 0, 1, 0, 1.5e5).solve();
    assertEquals(1250.0, result.getTotalOil(), 1.0e-3);
    assertEquals(0.0, result.getLimits().get("unused").getShadowPrice(), 1.0e-12);
    assertFalse(result.getLimits().get("unused").isBinding());

    result = twoWells(1.0).addLimit("gas", 0, 0, 1, 0, 1.5e5).setObjective(-1.0, 0.0, 0.0, 0.0).solve();
    assertEquals(0.0, result.getTotalOil(), 1.0e-9);
    assertEquals(0.0, result.getLimits().get("gas").getShadowPrice(), 1.0e-12);
    assertEquals(0.0, result.getDualityGap(), 1.0e-9);
  }

  /** Rates and limits many decades apart leave the allocation and the shadow price unchanged. */
  @Test
  void isInsensitiveToTheSizeOfTheRates() {
    for (double scale : new double[] {1.0e-6, 1.0e6}) {
      Result result = twoWells(scale).addLimit("gas", 0, 0, 1, 0, 1.5e5 * scale).solve();
      assertEquals(1250.0 * scale, result.getTotalOil(), 1.0e-6 * scale);
      assertEquals(1.0 / 200.0, result.getLimits().get("gas").getShadowPrice(), 1.0e-9);
    }
  }

  /** Unusable input is rejected with an exception. */
  @Test
  void rejectsInvalidInput() {
    LinearProductionAllocator allocator = new LinearProductionAllocator();
    assertThrows(IllegalStateException.class, allocator::solve);
    double[] one = {1.0};
    assertThrows(IllegalArgumentException.class, () -> allocator.addWell("w", one, one, one, new double[2]));
    assertThrows(IllegalArgumentException.class, () -> allocator.addWell("w", one, new double[] {-1.0}, one, one));
    allocator.addWell("w", one, one, one, one);
    assertThrows(IllegalArgumentException.class, () -> allocator.addWell("w", one, one, one, one));
    assertThrows(IllegalArgumentException.class, () -> allocator.addLimit("l", 1, 0, 0, 0, -1.0));
    assertThrows(IllegalArgumentException.class, () -> allocator.addLimit("l", Double.NaN, 0, 0, 0, 1.0));
  }
}
