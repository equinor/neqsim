package neqsim.pvtsimulation.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.statistics.parameterfitting.SampleSet;
import neqsim.statistics.parameterfitting.SampleValue;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardt;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardtFunction;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Fits one parameter of a fluid to laboratory data for the oil phase.
 *
 * <p>
 * Each laboratory point gets its own clone of the fluid, flashed once at the temperature and pressure of that point.
 * The fitted parameters do not move the phase equilibrium, so the optimizer only recalculates the oil property and no
 * flash is repeated. Levenberg-Marquardt minimizes the sum of squared relative deviations. The fitted value is then
 * written to the fluid of the simulation, and the deviation is measured again from the values that the simulation
 * itself calculates.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class OilPropertyTuner {
  private static final Logger logger = LogManager.getLogger(OilPropertyTuner.class);

  /** Relative standard deviation of a laboratory value. It is the same for all points, so it does not move the fit. */
  private static final double RELATIVE_STANDARD_DEVIATION = 0.02;
  /** Parameter change used to test whether the model reacts to the parameter at all. */
  private static final double SENSITIVITY_STEP = 0.05;
  /** Relative model change below which the model does not react to the parameter. */
  private static final double MINIMUM_SENSITIVITY = 1.0e-9;
  /** Root mean square relative deviation below which the model already matches the data. */
  private static final double MATCH_TOLERANCE = 1.0e-4;
  /** Distance to a bound, relative to the parameter range, at which the parameter counts as stopped by the bound. */
  private static final double BOUND_TOLERANCE = 1.0e-9;
  /**
   * Offset between the fitted value and the optimizer variable. The optimizer uses a step relative to the variable for
   * its derivatives, which is too small near zero, where a volume shift starts.
   */
  private static final double OPTIMIZER_OFFSET = 1.0;

  /** Calculates the oil property of one laboratory point from its flashed fluid. */
  @FunctionalInterface
  interface PropertyCalculator {
    /**
     * Calculates the property without a new flash.
     *
     * @param fluid fluid that is flashed at the temperature and pressure of the point
     * @param pointIndex index of the laboratory point
     * @return property value in the unit of the laboratory data
     */
    double calculate(SystemInterface fluid, int pointIndex);
  }

  private final SystemInterface fluid;
  private final double[] temperatures;
  private final double[] pressures;
  private final double[] laboratoryValues;
  private final PropertyCalculator calculator;

  /**
   * Creates a tuner and checks the laboratory data.
   *
   * @param fluid fluid to tune
   * @param temperatures temperature of each laboratory point in K
   * @param pressures pressure of each laboratory point in bara
   * @param experimentalData laboratory data, where the first row has one value for each point
   * @param calculator calculation of the fitted property
   * @throws IllegalArgumentException if the data do not fit the points, or a value is not finite and positive
   */
  OilPropertyTuner(SystemInterface fluid, double[] temperatures, double[] pressures, double[][] experimentalData,
      PropertyCalculator calculator) {
    if (experimentalData == null || experimentalData.length == 0 || experimentalData[0] == null) {
      throw new IllegalArgumentException("No laboratory data. Call setExperimentalData before runTuning.");
    }
    if (temperatures == null || pressures == null || temperatures.length == 0 || pressures.length == 0) {
      throw new IllegalArgumentException("Provide at least one temperature and pressure point before runTuning.");
    }
    if (temperatures.length != pressures.length) {
      throw new IllegalArgumentException(
          "There are " + temperatures.length + " temperatures, but " + pressures.length + " pressures.");
    }
    if (experimentalData.length != 1 || experimentalData[0].length != temperatures.length) {
      throw new IllegalArgumentException("Laboratory data must be one row with one value for each of the "
          + temperatures.length + " temperature and pressure points, but have " + experimentalData.length
          + " row(s) and " + experimentalData[0].length + " value(s) in the first. Call setExperimentalData after "
          + "setTemperaturesAndPressures.");
    }
    for (int i = 0; i < temperatures.length; i++) {
      requirePositive(temperatures[i], "Temperature", i);
      requirePositive(pressures[i], "Pressure", i);
      requirePositive(experimentalData[0][i], "Laboratory value", i);
    }
    this.fluid = fluid;
    this.temperatures = temperatures;
    this.pressures = pressures;
    this.laboratoryValues = experimentalData[0];
    this.calculator = calculator;
  }

  /**
   * Fits the parameter and leaves the best value in the fluid.
   *
   * @param parameterSelector selects the parameter from a fluid that is flashed at the first laboratory point
   * @param optimizer optimizer to use; its sample set is replaced
   * @param modelValues runs the simulation and returns the model value of each laboratory point
   * @return parameter values, and the deviation before and after tuning
   * @throws IllegalStateException if a point has no oil phase, or the model does not react to the parameter. The
   * parameters of the fluid are then unchanged.
   */
  PvtTuningResult tune(Function<SystemInterface, OilTuningParameter> parameterSelector, LevenbergMarquardt optimizer,
      Supplier<double[]> modelValues) {
    List<SystemInterface> pointFluids = flashPoints();
    OilTuningParameter parameter = selectCommonParameter(pointFluids, parameterSelector);
    requireSensitivity(pointFluids, parameter);
    double deviationBefore = relativeDeviation(modelValues.get());

    optimizer.setSampleSet(new SampleSet(createSamples(pointFluids, parameter)));
    optimizer.solve();
    double fitted = optimizer.getSample(0).getFunction().getFittingParams(0) - OPTIMIZER_OFFSET;

    Runnable restore = parameter.captureRestoration(fluid);
    try {
      parameter.applyTo(fluid, fitted);
      double deviationAfter = relativeDeviation(modelValues.get());
      if (!(deviationAfter < deviationBefore)) {
        restore.run();
        fitted = parameter.getInitialValue();
        deviationAfter = relativeDeviation(modelValues.get());
      }
      PvtTuningResult result = new PvtTuningResult(parameter.getName(), parameter.getInitialValue(), fitted,
          deviationBefore, deviationAfter, isAtBound(parameter, fitted), optimizer.getResult().getConvergenceReason());
      report(result);
      return result;
    } catch (RuntimeException failure) {
      try {
        restore.run();
      } catch (RuntimeException restoreFailure) {
        failure.addSuppressed(restoreFailure);
      }
      throw failure;
    }
  }

  /**
   * Makes one flashed clone of the fluid for each laboratory point.
   *
   * @return flashed fluids in the order of the points
   * @throws IllegalStateException if a point has no oil phase
   */
  private List<SystemInterface> flashPoints() {
    List<SystemInterface> pointFluids = new ArrayList<>(temperatures.length);
    for (int i = 0; i < temperatures.length; i++) {
      SystemInterface pointFluid = fluid.clone();
      pointFluid.setTemperature(temperatures[i]);
      pointFluid.setPressure(pressures[i]);
      new ThermodynamicOperations(pointFluid).TPflash();
      if (!pointFluid.hasPhaseType("oil")) {
        throw new IllegalStateException("The model has no oil phase at " + temperatures[i] + " K and " + pressures[i]
            + " bara, so the laboratory value of point " + i + " cannot be used. Remove the point.");
      }
      pointFluid.initPhysicalProperties();
      pointFluids.add(pointFluid);
    }
    return pointFluids;
  }

  /**
   * Selects the parameter and checks that all points use the same property model.
   *
   * <p>
   * The oil can be in another phase slot at another pressure. A user who selected a viscosity model for the phases of
   * one state can therefore have another model at other states, and one parameter cannot fit both.
   * </p>
   *
   * @param pointFluids flashed fluid of each point
   * @param parameterSelector selects the parameter from a flashed fluid
   * @return the parameter to fit
   * @throws IllegalStateException if the points use different property models
   */
  private static OilTuningParameter selectCommonParameter(List<SystemInterface> pointFluids,
      Function<SystemInterface, OilTuningParameter> parameterSelector) {
    OilTuningParameter parameter = parameterSelector.apply(pointFluids.get(0));
    for (int i = 1; i < pointFluids.size(); i++) {
      String otherName = parameterSelector.apply(pointFluids.get(i)).getName();
      if (!parameter.getName().equals(otherName)) {
        throw new IllegalStateException("The oil uses different property models at laboratory points 0 and " + i
            + ", which are fitted with the " + parameter.getName() + " and the " + otherName
            + ". Select the same model for all phases of the fluid.");
      }
    }
    return parameter;
  }

  /**
   * Checks that the parameter changes the model value of at least one point.
   *
   * @param pointFluids flashed fluid of each point; left with the initial parameter value
   * @param parameter parameter to test
   * @throws IllegalStateException if no point reacts to the parameter
   */
  private void requireSensitivity(List<SystemInterface> pointFluids, OilTuningParameter parameter) {
    double largestChange = 0.0;
    double initial = parameter.getInitialValue();
    double direction = initial + SENSITIVITY_STEP <= parameter.getUpperBound() ? 1.0 : -1.0;
    for (int i = 0; i < pointFluids.size(); i++) {
      SystemInterface pointFluid = pointFluids.get(i);
      parameter.applyTo(pointFluid, initial);
      double original = calculator.calculate(pointFluid, i);
      if (!Double.isFinite(original) || original <= 0.0) {
        throw new IllegalStateException("The model value of laboratory point " + i + " is " + original
            + ", so the relative deviation has no meaning. Check the fluid and the input of this point.");
      }
      parameter.applyTo(pointFluid, initial + direction * SENSITIVITY_STEP);
      double changed = calculator.calculate(pointFluid, i);
      parameter.applyTo(pointFluid, initial);
      largestChange = Math.max(largestChange, Math.abs(changed / original - 1.0));
    }
    if (!(largestChange > MINIMUM_SENSITIVITY)) {
      throw new IllegalStateException("The model cannot be tuned: no laboratory point reacts to the "
          + parameter.getName() + ". " + parameter.getInsensitivityAdvice());
    }
  }

  /**
   * Creates one optimizer sample for each laboratory point.
   *
   * @param pointFluids flashed fluid of each point
   * @param parameter parameter to fit
   * @return samples in the order of the points
   */
  private ArrayList<SampleValue> createSamples(List<SystemInterface> pointFluids, OilTuningParameter parameter) {
    ArrayList<SampleValue> samples = new ArrayList<>(pointFluids.size());
    for (int i = 0; i < pointFluids.size(); i++) {
      SampleValue sample = new SampleValue(laboratoryValues[i], laboratoryValues[i] * RELATIVE_STANDARD_DEVIATION,
          new double[] {temperatures[i], pressures[i]});
      sample.setFunction(new PointFunction(parameter, calculator, i));
      sample.setThermodynamicSystem(pointFluids.get(i));
      samples.add(sample);
    }
    return samples;
  }

  /**
   * Calculates the root mean square relative deviation from the laboratory data.
   *
   * @param modelValues model value of each point
   * @return deviation as a fraction
   */
  private double relativeDeviation(double[] modelValues) {
    double sumOfSquares = 0.0;
    for (int i = 0; i < laboratoryValues.length; i++) {
      double deviation = modelValues[i] / laboratoryValues[i] - 1.0;
      sumOfSquares += deviation * deviation;
    }
    return Math.sqrt(sumOfSquares / laboratoryValues.length);
  }

  /**
   * Tells whether a value is at a limit of the parameter range.
   *
   * @param parameter fitted parameter
   * @param value value to test
   * @return true when the value is at the lower or upper limit
   */
  private static boolean isAtBound(OilTuningParameter parameter, double value) {
    double tolerance = BOUND_TOLERANCE * (parameter.getUpperBound() - parameter.getLowerBound());
    return value <= parameter.getLowerBound() + tolerance || value >= parameter.getUpperBound() - tolerance;
  }

  /**
   * Logs the outcome, as a warning when the user has to act on it.
   *
   * @param result outcome of the tuning
   */
  private static void report(PvtTuningResult result) {
    if (!result.isImproved() && result.deviationBefore() > MATCH_TOLERANCE) {
      logger.warn("Tuning did not improve the model. It still deviates {} % from the laboratory data: {}",
          100.0 * result.deviationAfter(), result);
    } else if (result.atBound()) {
      logger.warn("Tuning stopped at a limit of the parameter. Check the laboratory data and the fluid: {}", result);
    } else {
      logger.info("Tuning result: {}", result);
    }
  }

  /**
   * Checks one input value.
   *
   * @param value value to check
   * @param name name of the value, for the message
   * @param pointIndex index of the laboratory point, for the message
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  private static void requirePositive(double value, String name, int pointIndex) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(
          name + " of point " + pointIndex + " must be finite and positive, but is " + value + ".");
    }
  }

  /** Model value of one laboratory point as a function of the optimizer variable. */
  private static final class PointFunction extends LevenbergMarquardtFunction {
    private final OilTuningParameter parameter;
    private final PropertyCalculator calculator;
    private final int pointIndex;

    /**
     * Creates the function of one point.
     *
     * @param parameter parameter to fit
     * @param calculator calculation of the fitted property
     * @param pointIndex index of the laboratory point
     */
    private PointFunction(OilTuningParameter parameter, PropertyCalculator calculator, int pointIndex) {
      this.parameter = parameter;
      this.calculator = calculator;
      this.pointIndex = pointIndex;
      setInitialGuess(new double[] {parameter.getInitialValue() + OPTIMIZER_OFFSET});
      setBounds(new double[][] {
          {parameter.getLowerBound() + OPTIMIZER_OFFSET, parameter.getUpperBound() + OPTIMIZER_OFFSET}});
    }

    /** {@inheritDoc} */
    @Override
    public double calcValue(double[] dependentValues) {
      return calculator.calculate(system, pointIndex);
    }

    /** {@inheritDoc} */
    @Override
    public void setFittingParams(int i, double value) {
      params[i] = value;
      parameter.applyTo(system, value - OPTIMIZER_OFFSET);
    }
  }
}
