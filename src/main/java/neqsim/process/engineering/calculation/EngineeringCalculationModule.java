package neqsim.process.engineering.calculation;

/**
 * Typed, readiness-gated engineering calculation contract.
 *
 * @param <I> calculation input type
 * @param <O> calculation output type
 */
public interface EngineeringCalculationModule<I, O> {
  /**
   * Gets the stable method identifier used in provenance and regression tests.
   *
   * @return method identifier
   */
  String getMethod();

  /**
   * Gets the implemented method version, independent of the NeqSim release version.
   *
   * @return method version
   */
  String getMethodVersion();

  /**
   * Evaluates whether the supplied input is sufficient to run the calculation.
   *
   * @param input calculation input
   * @param context calculation execution context
   * @return readiness assessment
   */
  CalculationReadiness assess(I input, EngineeringCalculationContext context);

  /**
   * Runs the calculation and returns a typed, review-gated result.
   *
   * @param input calculation input
   * @param context calculation execution context
   * @return calculation result
   */
  EngineeringCalculationResult<O> calculate(I input, EngineeringCalculationContext context);
}
