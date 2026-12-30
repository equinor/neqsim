package neqsim.process.util.uncertainty;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.automation.SimulationVariable;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.vfm.UncertaintyBounds;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Performs uncertainty propagation analysis for process simulations.
 *
 * <p>
 * Supports both analytical (linear) uncertainty propagation and Monte Carlo simulation for comprehensive uncertainty
 * quantification.
 * </p>
 *
 * <p>
 * An input is a variable that can be set. It is given by its address in {@link ProcessAutomation}, for example
 * "feed.pressure" or "compressor.isentropicEfficiency". An output is the name of a measuring device, or an address.
 * Uncertainties are absolute standard deviations: 1.0 for a pressure in bara is 1 bar, not 1 %. The inputs are treated
 * as independent of each other.
 * </p>
 *
 * <p>
 * The analysis works on a copy of the process. The given process keeps its inputs and results.
 * </p>
 *
 * @author ESOL
 * @version 1.1
 */
public class UncertaintyAnalyzer {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(UncertaintyAnalyzer.class);

  /** Finite difference step as a fraction of the input value. */
  private static final double RELATIVE_STEP = 1.0e-3;
  /** Smallest finite difference step as a fraction of the standard deviation. Needed when the input value is near 0. */
  private static final double STEP_PER_STANDARD_DEVIATION = 0.1;
  /** Smallest finite difference step, for an input that is zero and has no uncertainty. */
  private static final double MINIMUM_STEP = 1.0e-6;
  /** Part of a change in an input that may be missing after the run before the input counts as not changed. */
  private static final double CHANGE_TOLERANCE = 0.01;
  /** Rounding error that is accepted when an input is read back, as a fraction of its value. */
  private static final double ROUNDING_TOLERANCE = 1.0e-9;
  /** Number of failed samples in a row at the start that stops Monte Carlo, because the setup must be wrong. */
  private static final int MAX_FAILURES_AT_START = 20;

  /** Process that is analyzed. It is never changed. */
  private final ProcessSystem processSystem;
  /** Copy of the process that is changed and run during an analysis, and null between analyses. */
  private ProcessSystem workingCopy;
  /** Unit used to read and set each input during an analysis. Null means the default unit of the variable. */
  private final Map<String, String> inputUnits = new HashMap<>();
  /** Uncertain inputs by address, in the order they were added. */
  private final Map<String, InputUncertainty> inputUncertainties;
  /** Names of measuring devices, or addresses, to monitor. */
  private final List<String> outputVariables;
  /** Random generator for Monte Carlo. */
  private final Random random;

  /**
   * Configuration for input variable uncertainty.
   *
   * @author ESOL
   * @version 1.1
   */
  public static class InputUncertainty {
    /** Address of the input. */
    private final String variableName;
    /** Absolute standard deviation. */
    private final double standardDeviation;
    /** Shape of the distribution. */
    private final DistributionType distribution;
    /** Unit of the input value and the standard deviation, or null for the default unit of the variable. */
    private final String unit;

    /** Shape of the distribution. All shapes have the given standard deviation and the input value as mean. */
    public enum DistributionType {
      /** Normal distribution. */
      NORMAL,
      /** Uniform distribution. */
      UNIFORM,
      /** Symmetric triangular distribution. */
      TRIANGULAR,
      /** Lognormal distribution, for inputs that are always positive. */
      LOGNORMAL
    }

    /**
     * Creates a normally distributed input in the default unit of the variable.
     *
     * @param variableName address of the input, e.g. "feed.pressure"
     * @param standardDeviation absolute standard deviation
     */
    public InputUncertainty(String variableName, double standardDeviation) {
      this(variableName, standardDeviation, DistributionType.NORMAL);
    }

    /**
     * Creates an input in the default unit of the variable.
     *
     * @param variableName address of the input, e.g. "feed.pressure"
     * @param standardDeviation absolute standard deviation
     * @param distribution shape of the distribution
     */
    public InputUncertainty(String variableName, double standardDeviation, DistributionType distribution) {
      this(variableName, standardDeviation, distribution, null);
    }

    /**
     * Creates an input.
     *
     * @param variableName address of the input, e.g. "feed.pressure"
     * @param standardDeviation absolute standard deviation in the given unit
     * @param distribution shape of the distribution
     * @param unit unit of the standard deviation, e.g. "bara", or null for the default unit of the variable
     * @throws IllegalArgumentException if the name is empty, the distribution is missing, or the standard deviation is
     * negative or not a number
     */
    public InputUncertainty(String variableName, double standardDeviation, DistributionType distribution, String unit) {
      if (variableName == null || variableName.trim().isEmpty()) {
        throw new IllegalArgumentException("The name of an uncertain input must not be empty");
      }
      if (!Double.isFinite(standardDeviation) || standardDeviation < 0.0) {
        throw new IllegalArgumentException(
            "The standard deviation of " + variableName + " must be zero or positive, was " + standardDeviation);
      }
      if (distribution == null) {
        throw new IllegalArgumentException("The distribution of " + variableName + " must not be null");
      }
      this.variableName = variableName;
      this.standardDeviation = standardDeviation;
      this.distribution = distribution;
      this.unit = unit;
    }

    /**
     * Gets the address of the input.
     *
     * @return the address
     */
    public String getVariableName() {
      return variableName;
    }

    /**
     * Gets the absolute standard deviation.
     *
     * @return the standard deviation in the unit of {@link #getUnit()}
     */
    public double getStandardDeviation() {
      return standardDeviation;
    }

    /**
     * Gets the shape of the distribution.
     *
     * @return the distribution type
     */
    public DistributionType getDistribution() {
      return distribution;
    }

    /**
     * Gets the unit of the standard deviation.
     *
     * @return the unit, or null for the default unit of the variable
     */
    public String getUnit() {
      return unit;
    }
  }

  /**
   * Creates an uncertainty analyzer for a process system.
   *
   * @param processSystem the process system to analyze
   */
  public UncertaintyAnalyzer(ProcessSystem processSystem) {
    this.processSystem = processSystem;
    this.inputUncertainties = new LinkedHashMap<>();
    this.outputVariables = new ArrayList<>();
    this.random = new Random();
  }

  /**
   * Adds a normally distributed input in the default unit of the variable (bara, K and kg/hr for a stream).
   *
   * @param variableName address of the input, e.g. "feed.pressure"
   * @param standardDeviation the absolute standard deviation
   */
  public void addInputUncertainty(String variableName, double standardDeviation) {
    addInputUncertainty(new InputUncertainty(variableName, standardDeviation));
  }

  /**
   * Adds a normally distributed input with a unit.
   *
   * @param variableName address of the input, e.g. "feed.pressure"
   * @param standardDeviation the absolute standard deviation in the given unit
   * @param unit unit of the standard deviation, e.g. "bara", "C" or "kg/hr"
   */
  public void addInputUncertainty(String variableName, double standardDeviation, String unit) {
    addInputUncertainty(
        new InputUncertainty(variableName, standardDeviation, InputUncertainty.DistributionType.NORMAL, unit));
  }

  /**
   * Adds an input variable with uncertainty and distribution type.
   *
   * @param uncertainty the input uncertainty configuration
   */
  public void addInputUncertainty(InputUncertainty uncertainty) {
    inputUncertainties.put(uncertainty.getVariableName(), uncertainty);
  }

  /**
   * Adds an output variable to monitor.
   *
   * @param variableName name of a measuring device, or an address such as "compressor.power". A device gives the value
   * in its own unit, and an address gives it in the default unit of the variable
   */
  public void addOutputVariable(String variableName) {
    outputVariables.add(variableName);
  }

  /**
   * Performs analytical uncertainty propagation using linear approximation.
   *
   * <p>
   * The derivative of each output with respect to each input is found with central differences. The variance of an
   * output is the sum of (derivative times standard deviation) squared over the inputs. This needs two runs per input
   * and is right when the outputs are nearly linear within the uncertainty. Use {@link #analyzeMonteCarlo(int)} when
   * they are not.
   * </p>
   *
   * @return uncertainty result with bounds for all outputs
   * @throws IllegalArgumentException if an input or output does not exist
   * @throws IllegalStateException if no input or output is given, if the process does not converge, or if an input
   * cannot be changed
   */
  public UncertaintyResult analyzeAnalytical() {
    try {
      Map<String, Double> baseInputs = runBaseCase();
      double[] baseOutputs = readOutputs();
      SensitivityMatrix matrix = calculateSensitivityMatrix(baseInputs, baseOutputs);

      double[] inputStdDevs = inputUncertainties.values().stream().mapToDouble(InputUncertainty::getStandardDeviation)
          .toArray();
      double[] outputStdDevs = matrix.propagateUncertainty(inputStdDevs);

      Map<String, UncertaintyBounds> results = new HashMap<>();
      for (int i = 0; i < baseOutputs.length; i++) {
        String output = outputVariables.get(i);
        results.put(output, new UncertaintyBounds(baseOutputs[i], outputStdDevs[i], getOutputUnit(output)));
      }
      return new UncertaintyResult(results, matrix);
    } finally {
      workingCopy = null;
    }
  }

  /**
   * Performs Monte Carlo uncertainty analysis.
   *
   * <p>
   * Every sample draws all inputs around their base values and runs the process. A sample is left out when the process
   * fails or does not converge, for example because a drawn value is not possible. The result has the number of these,
   * see {@link UncertaintyResult#getFailedSamples()}. Many failed samples make the result too narrow, because they are
   * often the most extreme ones. The analysis stops early when all of the first samples fail.
   * </p>
   *
   * @param samples number of Monte Carlo samples, at least 2
   * @return uncertainty result with bounds for all outputs
   * @throws IllegalArgumentException if there are fewer than 2 samples, or if an input or output does not exist
   * @throws IllegalStateException if no input or output is given, if the base case does not converge, or if fewer than
   * 2 samples succeed
   */
  public UncertaintyResult analyzeMonteCarlo(int samples) {
    if (samples < 2) {
      throw new IllegalArgumentException("Monte Carlo needs at least 2 samples, was " + samples);
    }
    try {
      Map<String, Double> baseInputs = runBaseCase();
      readOutputs();
      checkLognormalInputs(baseInputs);

      List<double[]> sampleOutputs = new ArrayList<>();
      RuntimeException lastFailure = null;
      int run = 0;
      while (run < samples && !(sampleOutputs.isEmpty() && run >= MAX_FAILURES_AT_START)) {
        Map<String, Double> drawnInputs = drawInputs(baseInputs);
        try {
          sampleOutputs.add(runWithInputs(drawnInputs, baseInputs));
        } catch (RuntimeException ex) {
          lastFailure = ex;
          logger.debug("Monte Carlo sample {} failed", run, ex);
        }
        run++;
      }

      int failedSamples = run - sampleOutputs.size();
      if (sampleOutputs.size() < 2) {
        throw new IllegalStateException(
            failedSamples + " of " + run + " Monte Carlo samples failed. Last failure: " + lastFailure.getMessage(),
            lastFailure);
      }
      if (failedSamples > 0) {
        logger.warn("{} of {} Monte Carlo samples failed and are left out. Last failure: {}", failedSamples, samples,
            lastFailure.getMessage());
      }
      return summarizeSamples(sampleOutputs, failedSamples);
    } finally {
      workingCopy = null;
    }
  }

  /**
   * Calculates mean and standard deviation of all outputs.
   *
   * @param sampleOutputs output values of each successful sample
   * @param failedSamples number of samples that failed
   * @return uncertainty result
   */
  private UncertaintyResult summarizeSamples(List<double[]> sampleOutputs, int failedSamples) {
    int count = sampleOutputs.size();
    Map<String, UncertaintyBounds> results = new HashMap<>();
    double largestVariation = 0.0;
    for (int i = 0; i < outputVariables.size(); i++) {
      final int column = i;
      double mean = sampleOutputs.stream().mapToDouble(values -> values[column]).average().orElse(Double.NaN);
      double squares = sampleOutputs.stream().mapToDouble(values -> Math.pow(values[column] - mean, 2)).sum();
      double standardDeviation = Math.sqrt(squares / (count - 1));
      String output = outputVariables.get(i);
      results.put(output, new UncertaintyBounds(mean, standardDeviation, getOutputUnit(output)));
      if (Math.abs(mean) > 1e-10) {
        largestVariation = Math.max(largestVariation, standardDeviation / Math.abs(mean));
      }
    }
    return new UncertaintyResult(results, count, largestVariation / Math.sqrt(count), failedSamples);
  }

  /**
   * Calculates the sensitivity matrix using central differences.
   *
   * <p>
   * An input can be at the end of its range, for example an efficiency of 1. If the run on one side fails, the base
   * case is used for that side, which gives a one-sided difference.
   * </p>
   *
   * @param baseInputs input values of the base case
   * @param baseOutputs output values of the base case
   * @return sensitivity matrix with finite-difference derivatives for configured inputs and outputs
   */
  private SensitivityMatrix calculateSensitivityMatrix(Map<String, Double> baseInputs, double[] baseOutputs) {
    String[] inputs = inputUncertainties.keySet().toArray(new String[0]);
    String[] outputs = outputVariables.toArray(new String[0]);
    SensitivityMatrix matrix = new SensitivityMatrix(inputs, outputs);

    for (String input : inputs) {
      double base = baseInputs.get(input);
      double step = Math.max(MINIMUM_STEP, Math.max(RELATIVE_STEP * Math.abs(base),
          STEP_PER_STANDARD_DEVIATION * inputUncertainties.get(input).getStandardDeviation()));

      double[] outputsAbove = baseOutputs;
      double[] outputsBelow = baseOutputs;
      double distance = 0.0;
      RuntimeException failure = null;
      try {
        outputsAbove = runWithInputs(withChangedInput(baseInputs, input, base + step), baseInputs);
        distance += step;
      } catch (RuntimeException ex) {
        failure = ex;
      }
      try {
        outputsBelow = runWithInputs(withChangedInput(baseInputs, input, base - step), baseInputs);
        distance += step;
      } catch (RuntimeException ex) {
        failure = ex;
      }
      if (distance == 0.0) {
        throw new IllegalStateException("No sensitivity for input " + input + ": " + failure.getMessage(), failure);
      }

      for (int i = 0; i < outputs.length; i++) {
        matrix.setSensitivity(outputs[i], input, (outputsAbove[i] - outputsBelow[i]) / distance);
      }
    }
    return matrix;
  }

  /**
   * Copies the base inputs and changes one of them.
   *
   * @param baseInputs input values of the base case
   * @param name input to change
   * @param value new value
   * @return copy with the change
   */
  private static Map<String, Double> withChangedInput(Map<String, Double> baseInputs, String name, double value) {
    Map<String, Double> changed = new LinkedHashMap<>(baseInputs);
    changed.put(name, value);
    return changed;
  }

  /**
   * Draws a value for every input. The draws always start from the base values, so that they do not drift away from
   * sample to sample.
   *
   * @param baseInputs input values of the base case
   * @return drawn input values
   */
  private Map<String, Double> drawInputs(Map<String, Double> baseInputs) {
    Map<String, Double> drawn = new LinkedHashMap<>();
    for (InputUncertainty input : inputUncertainties.values()) {
      double base = baseInputs.get(input.getVariableName());
      drawn.put(input.getVariableName(), drawValue(input, base));
    }
    return drawn;
  }

  /**
   * Draws one value with the base value as mean and the given standard deviation.
   *
   * @param input uncertain input
   * @param base base value
   * @return drawn value
   */
  private double drawValue(InputUncertainty input, double base) {
    double deviation = input.getStandardDeviation();
    switch (input.getDistribution()) {
    case UNIFORM:
      // A uniform distribution of half width h has the variance h^2 / 3.
      return base + (2.0 * random.nextDouble() - 1.0) * Math.sqrt(3.0) * deviation;
    case TRIANGULAR:
      // The sum of two uniform numbers is triangular. With half width h the variance is h^2 / 6.
      return base + (random.nextDouble() + random.nextDouble() - 1.0) * Math.sqrt(6.0) * deviation;
    case LOGNORMAL:
      double sigma = Math.sqrt(Math.log(1.0 + Math.pow(deviation / base, 2)));
      double mu = Math.log(base) - 0.5 * sigma * sigma;
      return Math.exp(mu + sigma * random.nextGaussian());
    case NORMAL:
    default:
      return base + random.nextGaussian() * deviation;
    }
  }

  /**
   * Checks that all inputs with a lognormal distribution are positive.
   *
   * @param baseInputs input values of the base case
   * @throws IllegalArgumentException if a value is zero or negative
   */
  private void checkLognormalInputs(Map<String, Double> baseInputs) {
    for (InputUncertainty input : inputUncertainties.values()) {
      double base = baseInputs.get(input.getVariableName());
      if (input.getDistribution() == InputUncertainty.DistributionType.LOGNORMAL && base <= 0.0) {
        throw new IllegalArgumentException(
            "A lognormal input must be positive, but " + input.getVariableName() + " is " + base);
      }
    }
  }

  /**
   * Copies the process, runs the base case and reads the inputs.
   *
   * @return input values by address
   * @throws IllegalArgumentException if an input does not exist or does not support its unit
   * @throws IllegalStateException if no input or output is given, or if the process does not converge
   */
  private Map<String, Double> runBaseCase() {
    if (inputUncertainties.isEmpty() || outputVariables.isEmpty()) {
      throw new IllegalStateException("Add at least one uncertain input and one output before the analysis");
    }
    workingCopy = processSystem.copy();
    runToConvergence();
    Map<String, Double> values = new LinkedHashMap<>();
    for (String input : inputUncertainties.keySet()) {
      inputUnits.put(input, resolveInputUnit(input));
      double value = getInputValue(input);
      if (!Double.isFinite(value)) {
        throw new IllegalStateException("Input " + input + " has no value in the base case");
      }
      values.put(input, value);
    }
    return values;
  }

  /**
   * Sets the inputs, runs the process and reads the outputs.
   *
   * @param inputs input values to use
   * @param baseInputs input values of the base case
   * @return output values in the order of the output variables
   * @throws IllegalStateException if the process does not converge, or if an input lost its value during the run
   */
  private double[] runWithInputs(Map<String, Double> inputs, Map<String, Double> baseInputs) {
    inputs.forEach(this::setInputValue);
    runToConvergence();
    for (Map.Entry<String, Double> input : inputs.entrySet()) {
      checkInputWasUsed(input.getKey(), input.getValue(), baseInputs.get(input.getKey()));
    }
    return readOutputs();
  }

  /**
   * Checks that an input still has the value that was set. A variable that the process calculates itself gets another
   * value during the run. Its uncertainty would then be reported as zero, although it was never tested.
   *
   * @param name address of the input
   * @param wanted value that was set before the run
   * @param base value in the base case
   * @throws IllegalStateException if the value was replaced
   */
  private void checkInputWasUsed(String name, double wanted, double base) {
    double actual = getInputValue(name);
    double tolerance = CHANGE_TOLERANCE * Math.abs(wanted - base) + ROUNDING_TOLERANCE * Math.abs(wanted);
    if (!(Math.abs(actual - wanted) <= tolerance)) {
      throw new IllegalStateException("Input " + name + " was set to " + wanted + " but is " + actual
          + " after the run. The process calculates it, so it is not an input");
    }
  }

  /**
   * Finds the unit to read and set an input in, and checks that the input supports it. The automation layer converts
   * and validates known quantities, including equivalent unit aliases whose numerical value need not change. For
   * extension quantities without declared units, retain the legacy check for silently ignored units.
   *
   * @param name address of the input
   * @return the given unit, or null when it is the default unit of the variable
   * @throws IllegalArgumentException if the input does not exist, is a measuring device or ignores the unit
   */
  private String resolveInputUnit(String name) {
    inputUnits.remove(name);
    double defaultValue = getInputValue(name);
    String unit = inputUncertainties.get(name).getUnit();
    if (unit == null || unit.trim().isEmpty()) {
      return null;
    }
    ProcessAutomation automation = workingCopy.getAutomation();
    double explicitValue = automation.getVariableValue(name, unit);
    if (explicitValue != defaultValue || !automation.getAllowedUnits(name).isEmpty()) {
      return unit;
    }
    String defaultUnit = getDefaultUnit(name);
    boolean sameUnit = unit.equalsIgnoreCase(defaultUnit) || "bar".equals(unit) && "bara".equals(defaultUnit);
    if (!sameUnit && defaultValue != 0.0) {
      throw new IllegalArgumentException("Input " + name + " does not support the unit \"" + unit
          + "\". Leave out the unit, and give the uncertainty in the default unit of the variable"
          + (defaultUnit.isEmpty() ? "" : ", " + defaultUnit));
    }
    return sameUnit ? null : unit;
  }

  /**
   * Gets the default unit of an input.
   *
   * @param name address of the input
   * @return the default unit, or an empty text when it is not known
   */
  private String getDefaultUnit(String name) {
    String unitName = name.substring(0, Math.max(0, name.indexOf('.')));
    for (SimulationVariable variable : workingCopy.getAutomation().getVariableList(unitName)) {
      if (variable.getAddress().equals(name) && variable.getDefaultUnit() != null) {
        return variable.getDefaultUnit();
      }
    }
    return "";
  }

  /**
   * Runs the process and checks that it converged.
   *
   * @throws IllegalStateException if the process does not converge
   */
  private void runToConvergence() {
    workingCopy.run();
    if (!workingCopy.getRunStatus().isConverged()) {
      throw new IllegalStateException(
          "The process did not converge: " + workingCopy.getRunStatus().getTerminationReason());
    }
  }

  /**
   * Gets the value of an input.
   *
   * @param name address of the input
   * @return value in the unit of the input
   * @throws IllegalArgumentException if the input does not exist or is a measuring device
   */
  private double getInputValue(String name) {
    if (workingCopy.getMeasurementDevice(name) != null) {
      throw new IllegalArgumentException("Input " + name + " is a measuring device, which only shows a value. Use the"
          + " address of the variable that it measures, for example \"feed.pressure\"");
    }
    return workingCopy.getAutomation().getVariableValue(name, inputUnits.get(name));
  }

  /**
   * Sets the value of an input.
   *
   * @param name address of the input
   * @param value value in the unit of the input
   * @throws IllegalArgumentException if the input does not exist or cannot be set
   */
  private void setInputValue(String name, double value) {
    workingCopy.getAutomation().setVariableValue(name, value, inputUnits.get(name));
  }

  /**
   * Reads all outputs.
   *
   * @return output values in the order of the output variables
   * @throws IllegalArgumentException if an output does not exist
   * @throws IllegalStateException if an output has no value
   */
  private double[] readOutputs() {
    double[] values = new double[outputVariables.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = getOutputValue(outputVariables.get(i));
      if (!Double.isFinite(values[i])) {
        throw new IllegalStateException("Output " + outputVariables.get(i) + " has no value: " + values[i]);
      }
    }
    return values;
  }

  /**
   * Gets the value of an output.
   *
   * @param name name of a measuring device, or an address
   * @return the value
   * @throws IllegalArgumentException if there is no device or variable with this name
   */
  private double getOutputValue(String name) {
    MeasurementDeviceInterface device = workingCopy.getMeasurementDevice(name);
    if (device != null) {
      return device.getMeasuredValue();
    }
    try {
      return workingCopy.getAutomation().getVariableValue(name, null);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(
          "Output " + name + " is not a measuring device and not a variable: " + ex.getMessage(), ex);
    }
  }

  /**
   * Gets the unit of an output.
   *
   * @param name name of a measuring device, or an address
   * @return unit of the device, or an empty text for an address
   */
  private String getOutputUnit(String name) {
    MeasurementDeviceInterface device = workingCopy.getMeasurementDevice(name);
    return device == null || device.getUnit() == null ? "" : device.getUnit();
  }

  /**
   * Sets the random seed for reproducible Monte Carlo.
   *
   * @param seed the random seed
   */
  public void setRandomSeed(long seed) {
    random.setSeed(seed);
  }
}
