package neqsim.process.fielddevelopment.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.fielddevelopment.economics.CashFlowEngine;

/**
 * Tests for {@link MonteCarloRunner} with the project of NeqSim-Colab issue 785.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class MonteCarloRunnerTest {

  /**
   * Makes the project.
   *
   * @param capex investment in MUSD
   * @param factor factor for the production
   * @return project with UK tax
   */
  private static CashFlowEngine project(double capex, double factor) {
    CashFlowEngine engine = new CashFlowEngine("UK");
    engine.setCapex(capex, 2026);
    engine.setOpexPercentOfCapex(0.0);
    engine.setFixedOpexPerYear(20.0);
    engine.setOilPrice(75.0);
    Map<Integer, Double> oil = new LinkedHashMap<Integer, Double>();
    for (int i = 0; i < 8; i++) {
      oil.put(2027 + i, 3.0e6 * factor * Math.pow(0.86, i));
    }
    engine.setProductionProfile(oil, null, null);
    return engine;
  }

  /**
   * Runs with one uncertain input. All trials must be solved, the spread must be inside the values at the limits, and
   * the project must not change.
   *
   * @param name variable name
   * @param low lowest value
   * @param mode most likely value
   * @param high highest value
   */
  @ParameterizedTest
  @CsvSource({"oilPrice, 60, 75, 95", "oil price, 60, 75, 95", "capex, 400, 500, 650", "CAPEX, 400, 500, 650",
      "productionFactor, 0.8, 1.0, 1.2", "production_factor, 0.8, 1.0, 1.2"})
  void uncertainInputGivesASpread(String name, double low, double mode, double high) {
    CashFlowEngine engine = project(500.0, 1.0);
    double before = engine.calculateNPV(0.08);
    CashFlowEngine atLow = MonteCarloRunner.Input.of(name) == MonteCarloRunner.Input.CAPEX ? project(high, 1.0)
        : MonteCarloRunner.Input.of(name) == MonteCarloRunner.Input.PRODUCTION_FACTOR ? project(500.0, low)
            : project(500.0, 1.0);
    CashFlowEngine atHigh = MonteCarloRunner.Input.of(name) == MonteCarloRunner.Input.CAPEX ? project(low, 1.0)
        : MonteCarloRunner.Input.of(name) == MonteCarloRunner.Input.PRODUCTION_FACTOR ? project(500.0, high)
            : project(500.0, 1.0);
    if (MonteCarloRunner.Input.of(name) == MonteCarloRunner.Input.OIL_PRICE) {
      atLow.setOilPrice(low);
      atHigh.setOilPrice(high);
    }

    MonteCarloRunner runner = new MonteCarloRunner(engine, 42);
    runner.addTriangular(name, low, mode, high);
    runner.setIterations(1000);
    assertTrue(runner.run());

    assertEquals(1000, runner.getConvergedCount());
    double p10 = runner.getP10("npv");
    double p50 = runner.getP50("npv");
    double p90 = runner.getP90("npv");
    assertTrue(atLow.calculateNPV(0.08) < p10 && p10 < p50 - 10.0, "P10 " + p10 + ", P50 " + p50);
    assertTrue(p50 + 10.0 < p90 && p90 < atHigh.calculateNPV(0.08), "P50 " + p50 + ", P90 " + p90);
    assertEquals(before, engine.calculateNPV(0.08), 1.0e-9);
  }

  /** The most likely values must give the base case. */
  @Test
  void fixedValuesGiveTheBaseCase() {
    CashFlowEngine engine = project(500.0, 1.0);
    assertEquals(77.0, engine.calculateNPV(0.08), 0.1);
    MonteCarloRunner runner = new MonteCarloRunner(engine, 1);
    runner.addVariable("capex", MonteCarloRunner.DistributionType.FIXED, 500.0, 0.0, 0.0);
    runner.addVariable("productionFactor", MonteCarloRunner.DistributionType.FIXED, 1.0, 0.0, 0.0);
    runner.addVariable("fixedOpex", MonteCarloRunner.DistributionType.FIXED, 20.0, 0.0, 0.0);
    runner.setIterations(100);
    runner.run();
    assertEquals(engine.calculateNPV(0.08), runner.getP50("npv"), 1.0e-6);
    assertEquals(1.0, runner.getProbabilityIrrExceeds(0.08));
    assertFalse(runner.generateReport().contains("N/A"));
  }

  /**
   * A name without effect must not look like a project without risk.
   *
   * @param name unknown name
   */
  @ParameterizedTest
  @ValueSource(strings = {"recoveryFactor", "productionRate", "oilprise", ""})
  void unknownNameIsAnError(String name) {
    MonteCarloRunner runner = new MonteCarloRunner(project(500.0, 1.0));
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> runner.addUniform(name, 0.8, 1.2));
    assertTrue(error.getMessage().contains("productionFactor"), error.getMessage());
  }

  /** The example in the field economics skill and in the field development guide. */
  @Test
  void documentedExampleRuns() {
    CashFlowEngine engine = project(500.0, 1.0);
    MonteCarloRunner mc = new MonteCarloRunner(engine, 42);
    mc.addTriangular("oilPrice", 50.0, 70.0, 90.0);
    mc.addTriangular("capex", 400.0, 500.0, 700.0);
    mc.addTriangular("productionFactor", 0.8, 1.0, 1.2);
    mc.setIterations(1000);
    mc.run();

    double p10 = mc.getP10("npv");
    double p90 = mc.getP90("npv");
    double probabilityOfLoss = 1.0 - mc.getProbabilityPositiveNpv();
    assertTrue(p10 < p90);
    assertTrue(probabilityOfLoss > 0.1 && probabilityOfLoss < 0.9);
  }
}
