package neqsim.pvtsimulation.simulation;

import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardtResult.ConvergenceReason;

/**
 * Outcome of {@code runTuning()} in {@link ViscositySim}, {@link DensitySim} and {@link ViscosityWaxOilSim}.
 *
 * <p>
 * The deviations are root mean square relative deviations between the model and the laboratory data. They are
 * calculated from the same model values that the simulation returns after tuning, so they describe the fluid as it is
 * left.
 * </p>
 *
 * @param parameterName name and meaning of the fitted parameter
 * @param initialValue parameter value before tuning
 * @param fittedValue parameter value that is left in the fluid
 * @param deviationBefore root mean square relative deviation before tuning, as a fraction
 * @param deviationAfter root mean square relative deviation after tuning, as a fraction
 * @param atBound true when the parameter stopped at a limit of its allowed range
 * @param stopReason reason why the optimizer stopped
 * @author NeqSim
 * @version 1.0
 */
public record PvtTuningResult(String parameterName, double initialValue, double fittedValue, double deviationBefore,
    double deviationAfter, boolean atBound, ConvergenceReason stopReason) {

  /**
   * Tells whether the tuned model is closer to the laboratory data than the original model.
   *
   * @return true when the deviation became smaller; false also when the model matched the data from the start
   */
  public boolean isImproved() {
    return deviationAfter < deviationBefore;
  }
}
