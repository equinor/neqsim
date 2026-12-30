package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.ProductionOptimizer.ConstraintSeverity;
import neqsim.process.util.optimizer.ProductionOptimizer.ManipulatedVariable;
import neqsim.process.util.optimizer.ProductionOptimizer.ObjectiveType;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationConfig;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationConstraint;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationObjective;
import neqsim.process.util.optimizer.ProductionOptimizer.OptimizationResult;
import neqsim.process.util.optimizer.ProductionOptimizer.SearchMode;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests {@code GRADIENT_DESCENT_SCORE} on compressor trains with known answers.
 *
 * @author NeqSim
 * @version 1.0
 */
class ProductionOptimizerGradientSearchTest {
  private static final double FEED_FLOW = 20000.0;

  /**
   * Builds a methane compressor train with cooling to 35 °C between the stages, 20,000 kg/hr.
   *
   * @param inletPressure suction pressure in bara
   * @param outletPressures discharge pressure of each stage in bara
   * @return solved process
   */
  private static ProcessSystem compressorTrain(double inletPressure, double... outletPressures) {
    SystemSrkEos methane = new SystemSrkEos(308.15, inletPressure);
    methane.addComponent("methane", 1.0);
    methane.setMixingRule("classic");
    Stream feed = new Stream("feed", methane);
    feed.setFlowRate(FEED_FLOW, "kg/hr");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    StreamInterface suction = feed;
    for (int stage = 1; stage <= outletPressures.length; stage++) {
      Compressor compressor = new Compressor("K" + stage, suction);
      compressor.setOutletPressure(outletPressures[stage - 1]);
      compressor.setIsentropicEfficiency(0.78);
      process.add(compressor);
      Cooler cooler = new Cooler("E" + stage, compressor.getOutletStream());
      cooler.setOutletTemperature(308.15);
      process.add(cooler);
      suction = cooler.getOutletStream();
    }
    process.run();
    return process;
  }

  /**
   * Adds the power of all compressors.
   *
   * @param process solved process
   * @return total power in kW
   */
  private static double totalPower(ProcessSystem process) {
    return process.getUnitOperations().stream().filter(Compressor.class::isInstance)
        .mapToDouble(unit -> ((Compressor) unit).getPower("kW")).sum();
  }

  /**
   * Makes a variable for the feed flow.
   *
   * @param kilogramsPerUnit size of the unit in kg, 1 for kg/hr and 1000 for tonnes/hr
   * @return variable from 10,000 to 60,000 kg/hr
   */
  private static ManipulatedVariable flow(double kilogramsPerUnit) {
    return new ManipulatedVariable("flow", 10000.0 / kilogramsPerUnit, 60000.0 / kilogramsPerUnit, "mass/hr",
        (process, value) -> ((Stream) process.getUnit("feed")).setFlowRate(value * kilogramsPerUnit, "kg/hr"));
  }

  /**
   * Makes a variable for the discharge pressure of a stage.
   *
   * @param stage stage number from 1
   * @param lower lower bound in bara
   * @param upper upper bound in bara
   * @return variable
   */
  private static ManipulatedVariable pressure(int stage, double lower, double upper) {
    return new ManipulatedVariable("p" + stage, lower, upper, "bara",
        (process, value) -> ((Compressor) process.getUnit("K" + stage)).setOutletPressure(value));
  }

  /**
   * Finds the largest flow for a power limit.
   *
   * @param process compressor train
   * @param kilogramsPerUnit size of the flow unit in kg
   * @param powerLimit largest power in kW
   * @param start start value in kg/hr
   * @return optimization result
   */
  private static OptimizationResult maximizeFlow(ProcessSystem process, double kilogramsPerUnit, double powerLimit,
      double start) {
    OptimizationObjective objective = new OptimizationObjective("flow",
        p -> ((Stream) p.getUnit("feed")).getFlowRate("kg/hr") / kilogramsPerUnit, 1.0, ObjectiveType.MAXIMIZE);
    OptimizationConstraint driver = OptimizationConstraint.lessThan("power",
        ProductionOptimizerGradientSearchTest::totalPower, powerLimit, ConstraintSeverity.HARD, 1.0, "driver");
    OptimizationConfig config = new OptimizationConfig(10000.0 / kilogramsPerUnit, 60000.0 / kilogramsPerUnit)
        .searchMode(SearchMode.GRADIENT_DESCENT_SCORE).tolerance(10.0 / kilogramsPerUnit).maxIterations(100)
        .initialGuess(new double[] {start / kilogramsPerUnit});
    return new ProductionOptimizer().optimize(process, Collections.singletonList(flow(kilogramsPerUnit)), config,
        Collections.singletonList(objective), Collections.singletonList(driver));
  }

  /**
   * Finds the pressures with the lowest power.
   *
   * @param process compressor train
   * @param variables pressures to change
   * @param mode search method
   * @param tolerance tolerance in bar
   * @param start start values in bara, or null
   * @return optimization result
   */
  private static OptimizationResult minimizePower(ProcessSystem process, List<ManipulatedVariable> variables,
      SearchMode mode, double tolerance, double... start) {
    OptimizationObjective objective = new OptimizationObjective("power",
        ProductionOptimizerGradientSearchTest::totalPower, 1.0, ObjectiveType.MINIMIZE);
    OptimizationConfig config = new OptimizationConfig(variables.get(0).getLowerBound(),
        variables.get(0).getUpperBound()).searchMode(mode).tolerance(tolerance).maxIterations(100)
        .initialGuess(start.length == 0 ? null : start);
    return new ProductionOptimizer().optimize(process, variables, config, Collections.singletonList(objective), null);
  }

  /**
   * The flow at the power limit is known, because power is proportional to flow. The start value, also an infeasible
   * one, and the unit of the flow must not matter.
   *
   * @param start start value in kg/hr
   * @param kilogramsPerUnit size of the flow unit in kg
   */
  @ParameterizedTest
  @CsvSource({"15000, 1", "20000, 1", "30000, 1", "55000, 1", "10000, 1", "20000, 1000", "55000, 1000"})
  void findsLargestFlowForPowerLimit(double start, double kilogramsPerUnit) {
    ProcessSystem process = compressorTrain(20.0, 60.0);
    double exactFlow = FEED_FLOW * 3000.0 / totalPower(process);

    OptimizationResult result = maximizeFlow(process, kilogramsPerUnit, 3000.0, start);

    assertEquals(exactFlow, result.getOptimalRate() * kilogramsPerUnit, 10.0);
    assertTrue(result.isFeasible());
    assertEquals(SearchTermination.CONVERGED, result.getSearchTermination());
    assertFalse(result.isStartValueReturned());
    assertTrue(result.exportIterationHistoryAsJson().contains("\"searchTermination\": \"CONVERGED\""));
  }

  /** Two stages with a power limit. */
  @Test
  void findsLargestFlowForTwoStages() {
    ProcessSystem process = compressorTrain(5.0, 20.0, 80.0);
    double exactFlow = FEED_FLOW * 5000.0 / totalPower(process);
    assertEquals(exactFlow, maximizeFlow(process, 1.0, 5000.0, 20000.0).getOptimalRate(), 10.0);
  }

  /**
   * The best pressure between two stages does not depend on the tolerance as strongly as before.
   *
   * @param tolerance tolerance in bar
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 0.1, 0.01, 0.0001})
  void findsBestIntermediatePressure(double tolerance) {
    List<ManipulatedVariable> variables = Collections.singletonList(pressure(1, 8.0, 50.0));
    double reference = minimizePower(compressorTrain(5.0, 20.0, 80.0), variables, SearchMode.GOLDEN_SECTION_SCORE, 1e-4)
        .getOptimalRate();

    OptimizationResult result = minimizePower(compressorTrain(5.0, 20.0, 80.0), variables,
        SearchMode.GRADIENT_DESCENT_SCORE, tolerance, 29.0);

    assertEquals(reference, result.getOptimalRate(), 0.005 * reference);
    assertEquals(SearchTermination.CONVERGED, result.getSearchTermination());
  }

  /** Replays the two-stage export compressor in the reported iteration-budget defect. */
  @Test
  void reportsCappedAndCompletedInterstageSearch() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 15.0);
    String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane"};
    double[] fractions = {0.008, 0.018, 0.880, 0.055, 0.025, 0.014};
    for (int i = 0; i < names.length; i++) {
      gas.addComponent(names[i], fractions[i]);
    }
    gas.setMixingRule(2);
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(300000.0, "kg/hr");
    Compressor first = new Compressor("K1", feed);
    first.setOutletPressure(45.0);
    first.setIsentropicEfficiency(0.78);
    Cooler intercooler = new Cooler("E1", first.getOutletStream());
    intercooler.setOutTemperature(303.15);
    Compressor second = new Compressor("K2", intercooler.getOutletStream());
    second.setOutletPressure(150.0);
    second.setIsentropicEfficiency(0.78);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(first);
    process.add(intercooler);
    process.add(second);
    process.run();
    List<ManipulatedVariable> variables = Collections.singletonList(pressure(1, 20.0, 100.0));
    OptimizationObjective objective = new OptimizationObjective("power",
        ProductionOptimizerGradientSearchTest::totalPower, 1.0, ObjectiveType.MINIMIZE);
    for (int budget : new int[] {3, 60}) {
      OptimizationResult result = new ProductionOptimizer()
          .optimize(
              process, variables, new OptimizationConfig(20.0, 100.0).searchMode(SearchMode.GOLDEN_SECTION_SCORE)
                  .tolerance(0.05).maxIterations(budget),
              Collections.singletonList(objective), Collections.emptyList());
      assertTrue(result.isFeasible());
      assertEquals(result.getDecisionVariables().get("p1"), first.getOutletPressure(), 1e-8);
      if (budget == 3) {
        assertEquals(SearchTermination.ITERATION_LIMIT, result.getSearchTermination());
        assertEquals(3, result.getIterations());
        assertTrue(result.getFinalSearchWidths().get("p1") > 5.0);
        assertEquals(50.557, result.getOptimalRate(), 0.01);
      } else {
        assertEquals(SearchTermination.CONVERGED, result.getSearchTermination());
        assertTrue(result.getFinalSearchWidths().get("p1") <= 0.05);
        assertEquals(53.15, result.getOptimalRate(), 0.05);
        assertEquals(35329.07, totalPower(process), 1.0);
      }
    }
  }

  /** Two intermediate pressures agree with the simplex method, which uses no slopes. */
  @Test
  void findsTwoIntermediatePressures() {
    List<ManipulatedVariable> variables = Arrays.asList(pressure(1, 5.0, 30.0), pressure(2, 30.0, 90.0));
    OptimizationResult reference = minimizePower(compressorTrain(3.0, 15.0, 40.0, 120.0), variables,
        SearchMode.NELDER_MEAD_SCORE, 1e-3);
    OptimizationResult result = minimizePower(compressorTrain(3.0, 15.0, 40.0, 120.0), variables,
        SearchMode.GRADIENT_DESCENT_SCORE, 1e-3);
    for (String name : new String[] {"p1", "p2"}) {
      double expected = reference.getDecisionVariables().get(name);
      assertEquals(expected, result.getDecisionVariables().get(name), 0.005 * expected, name);
    }
    assertEquals(SearchTermination.ITERATION_LIMIT, reference.getSearchTermination());
    assertTrue(reference.getFinalSearchWidths().containsKey("p1"));
    assertTrue(reference.getFinalSearchWidths().containsKey("p2"));
  }

  /** An objective that the variable cannot change gives the start value, and the result tells so. */
  @Test
  void tellsWhenStartValueIsReturned() {
    ManipulatedVariable unused = new ManipulatedVariable("unused", 0.0, 10.0, "-", (process, value) -> {
    });
    OptimizationResult result = minimizePower(compressorTrain(20.0, 60.0), Collections.singletonList(unused),
        SearchMode.GRADIENT_DESCENT_SCORE, 0.01, 2.0);
    assertEquals(2.0, result.getOptimalRate(), 1e-12);
    assertTrue(result.isStartValueReturned());
  }

  /** A variable with equal bounds stays fixed while the other one is optimized. */
  @Test
  void keepsVariableWithEqualBounds() {
    OptimizationResult result = minimizePower(compressorTrain(3.0, 15.0, 40.0, 120.0),
        Arrays.asList(pressure(2, 40.0, 40.0), pressure(1, 5.0, 30.0)), SearchMode.GRADIENT_DESCENT_SCORE, 1e-3);
    assertEquals(40.0, result.getDecisionVariables().get("p2"), 0.0);
    // Near the geometric mean of 3 and 40 bara, sqrt(120) = 10.95.
    assertEquals(Math.sqrt(120.0), result.getDecisionVariables().get("p1"), 0.4);
  }

  /** Start values and bounds that are not finite numbers are refused with the name of the variable. */
  @Test
  void refusesBadInput() {
    ProcessSystem process = compressorTrain(20.0, 60.0);
    IllegalArgumentException badStart = assertThrows(IllegalArgumentException.class,
        () -> maximizeFlow(process, 1.0, 3000.0, Double.NaN));
    assertTrue(badStart.getMessage().contains("flow"));
    assertThrows(IllegalArgumentException.class,
        () -> minimizePower(process, Collections.singletonList(pressure(1, 50.0, Double.POSITIVE_INFINITY)),
            SearchMode.GRADIENT_DESCENT_SCORE, 1.0));
  }
}
