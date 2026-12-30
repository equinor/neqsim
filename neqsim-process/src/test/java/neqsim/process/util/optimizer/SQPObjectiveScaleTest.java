package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.util.optimizer.SQPoptimizer.OptimizationResult;

/**
 * Checks that the unit of the objective does not decide the answer, and that a point that breaks a limit is not
 * returned when a better one was found.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SQPObjectiveScaleTest {
  /** Lowest outlet pressure in bara. */
  private static final double OUTLET_PRESSURE = 120.0;

  /** Equal pressure ratios give the lowest power for two stages from 20 to 120 bara. */
  private static final double BEST_PRESSURE_BETWEEN_STAGES = Math.sqrt(20.0 * OUTLET_PRESSURE);

  /**
   * Calculate the power of two compressor stages with cooling to 30 C between them, for 10 kg/s methane from 20 bara.
   *
   * @param pressures pressure between the stages and outlet pressure, in bara
   * @return power in kW
   */
  private static double powerInKilowatt(double[] pressures) {
    double exponent = 0.23;
    double gasConstantTimesTemperature = 8.314 * 303.15 / 16.04;
    double workTerms = Math.pow(pressures[0] / 20.0, exponent) + Math.pow(pressures[1] / pressures[0], exponent) - 2.0;
    return 10.0 * gasConstantTimesTemperature / exponent / 0.75 * workTerms;
  }

  /**
   * Set up the two-stage compressor problem.
   *
   * @param unitsPerKilowatt objective units per kW
   * @param start start point in bara
   * @return optimizer ready to solve
   */
  private static SQPoptimizer twoStageCompressor(double unitsPerKilowatt, double... start) {
    SQPoptimizer solver = new SQPoptimizer(2);
    solver.setObjectiveFunction(x -> unitsPerKilowatt * powerInKilowatt(x));
    solver.addInequalityConstraint(x -> x[1] - OUTLET_PRESSURE);
    solver.setVariableBounds(new double[] {25.0, 60.0}, new double[] {100.0, 200.0});
    solver.setInitialPoint(start);
    return solver;
  }

  /**
   * The same problem in MW, kW and W has the same pressures, from start points that break and keep the limit.
   *
   * @param unitsPerKilowatt objective units per kW
   * @param firstPressure start value for the pressure between the stages
   * @param secondPressure start value for the outlet pressure
   */
  @ParameterizedTest
  @CsvSource({"0.001, 40, 80", "1, 40, 80", "1000, 40, 80", "0.001, 25, 60", "1, 25, 60", "1000, 25, 60",
      "0.001, 90, 190", "1, 90, 190", "1000, 90, 190"})
  void powerUnitDoesNotChangeTheAnswer(double unitsPerKilowatt, double firstPressure, double secondPressure) {
    OptimizationResult result = twoStageCompressor(unitsPerKilowatt, firstPressure, secondPressure).solve();
    assertTrue(result.isConverged());
    assertEquals(BEST_PRESSURE_BETWEEN_STAGES, result.getOptimalPoint()[0], 0.01);
    assertEquals(OUTLET_PRESSURE, result.getOptimalPoint()[1], 1.0e-5);
    assertEquals(0.0, result.getMaxConstraintViolation(), 1.0e-6);
  }

  /**
   * An equality constraint with a large multiplier is also reached.
   *
   * @param scale factor on the objective
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 1.0e3, 1.0e5})
  void equalityConstraintIsReachedForALargeObjective(double scale) {
    SQPoptimizer solver = new SQPoptimizer(2);
    solver.setObjectiveFunction(x -> scale * (x[0] * x[0] + 2.0 * x[1] * x[1]));
    solver.addEqualityConstraint(x -> x[0] + x[1] - 6.0);
    solver.setInitialPoint(new double[] {0.0, 0.0});
    OptimizationResult result = solver.solve();
    assertArrayEquals(new double[] {4.0, 2.0}, result.getOptimalPoint(), 1.0e-3);
    assertEquals(0.0, result.getMaxConstraintViolation(), 1.0e-6);
  }

  /** A start point that breaks a limit is replaced as soon as a better point is found, also without convergence. */
  @Test
  void startPointThatBreaksALimitIsNotReturned() {
    SQPoptimizer solver = twoStageCompressor(1.0, 40.0, 80.0);
    solver.setMaxIterations(3);
    OptimizationResult result = solver.solve();
    assertFalse(result.isConverged());
    assertEquals(0.0, result.getMaxConstraintViolation(), 1.0e-4);
    assertTrue(result.getOptimalValue() > powerInKilowatt(new double[] {40.0, 80.0}),
        "The start point has lower power only because it breaks the limit");
  }

  /** A feasible start point is not replaced by a point with a lower goal that breaks a limit. */
  @Test
  void feasiblePointIsKeptWhenTheStepsBreakTheLimit() {
    SQPoptimizer solver = new SQPoptimizer(1);
    solver.setObjectiveFunction(x -> x[0]);
    // The limit is not active at the start, so the first step goes past it.
    solver.addInequalityConstraint(x -> x[0] - 1.0);
    solver.setInitialPoint(new double[] {1.5});
    solver.setMaxIterations(1);
    OptimizationResult result = solver.solve();
    assertTrue(result.getMaxConstraintViolation() <= 1.0e-4, "violation " + result.getMaxConstraintViolation());
    assertTrue(result.getOptimalPoint()[0] >= 1.0 - 1.0e-4);
  }

  /** Limits that can not be met together give a result that says so. */
  @Test
  void conflictingLimitsAreReported() {
    SQPoptimizer solver = new SQPoptimizer(1);
    solver.setObjectiveFunction(x -> x[0] * x[0]);
    solver.addInequalityConstraint(x -> x[0] - 3.0);
    solver.addInequalityConstraint(x -> 1.0 - x[0]);
    solver.setInitialPoint(new double[] {0.0});
    OptimizationResult result = solver.solve();
    assertFalse(result.isConverged());
    assertTrue(result.getMaxConstraintViolation() >= 1.0 - 1.0e-9);
  }

  /** A limit that can not be calculated does not count as met. */
  @Test
  void constraintThatIsNotANumberIsNotFeasible() {
    SQPoptimizer solver = new SQPoptimizer(1);
    solver.setObjectiveFunction(x -> x[0] * x[0]);
    solver.addInequalityConstraint(x -> Double.NaN);
    solver.setInitialPoint(new double[] {2.0});
    OptimizationResult result = solver.solve();
    assertFalse(result.isConverged());
    assertEquals(Double.POSITIVE_INFINITY, result.getMaxConstraintViolation());
  }

  /** The penalty from one solve does not change the next one. */
  @Test
  void solvingTwiceGivesTheSameAnswer() {
    SQPoptimizer solver = twoStageCompressor(1.0, 40.0, 80.0);
    OptimizationResult first = solver.solve();
    OptimizationResult second = solver.solve();
    assertEquals(first.getIterations(), second.getIterations());
    assertArrayEquals(first.getOptimalPoint(), second.getOptimalPoint(), 0.0);
  }

  /** The older constructor has no violation, and must not claim that the limits are met. */
  @Test
  void resultWithoutViolationSaysNotCalculated() {
    OptimizationResult result = new OptimizationResult(new double[] {1.0}, 2.0, 3, true, 0.0);
    assertTrue(Double.isNaN(result.getMaxConstraintViolation()));
  }
}
