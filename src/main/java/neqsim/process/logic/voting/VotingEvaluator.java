package neqsim.process.logic.voting;

import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Generic voting logic evaluator for redundant sensors or conditions.
 *
 * <p>
 * Voting logic is used throughout process control and safety systems to increase reliability by requiring multiple
 * independent signals to agree before taking action. This generic implementation supports:
 * <ul>
 * <li>Digital voting (boolean conditions: 1oo2, 2oo3, etc.)</li>
 * <li>Analog voting (continuous values: average, median, mid-value select)</li>
 * <li>Configurable voting patterns</li>
 * <li>Sensor fault detection and exclusion</li>
 * </ul>
 *
 * <p>
 * A faulty input is left out of the vote and the required number of votes stays the same, as in
 * {@link neqsim.process.logic.hipps.HIPPSLogic}. A 2oo3 group with one faulty input therefore needs both of the others.
 * When fewer valid inputs are left than the pattern requires, the vote cannot be met:
 * {@link #setTripOnLostVotingCapacity(boolean)} decides the answer. {@link #isDegraded()} tells whether any input is
 * lost. A value that is null, NaN or infinite counts as faulty.
 * </p>
 *
 * <p>
 * Common applications:
 * <ul>
 * <li>Safety systems (HIPPS, Fire &amp; Gas, ESD)</li>
 * <li>Critical process measurements (pressure, temperature, level)</li>
 * <li>Redundant control loops</li>
 * <li>Quality measurements</li>
 * </ul>
 *
 * <p>
 * Example usage:
 *
 * <pre>
 * // Digital voting: 2 out of 3 pressure switches must be high
 * VotingEvaluator&lt;Boolean&gt; pressureVoting = new VotingEvaluator&lt;&gt;(VotingPattern.TWO_OUT_OF_THREE);
 * pressureVoting.addInput(pt1.isHigh(), pt1.isFaulty());
 * pressureVoting.addInput(pt2.isHigh(), pt2.isFaulty());
 * pressureVoting.addInput(pt3.isHigh(), pt3.isFaulty());
 * boolean pressureHigh = pressureVoting.evaluateDigital();
 *
 * // Analog voting: median of 3 temperature sensors
 * VotingEvaluator&lt;Double&gt; tempVoting = new VotingEvaluator&lt;&gt;(VotingPattern.TWO_OUT_OF_THREE);
 * tempVoting.addInput(tt1.getValue(), tt1.isFaulty());
 * tempVoting.addInput(tt2.getValue(), tt2.isFaulty());
 * tempVoting.addInput(tt3.getValue(), tt3.isFaulty());
 * double temperature = tempVoting.evaluateMedian();
 * </pre>
 *
 * @param <T> type of input values (Boolean for digital, Double for analog)
 * @author ESOL
 * @version 1.0
 */
public class VotingEvaluator<T> {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(VotingEvaluator.class);

  private final VotingPattern pattern;
  private final List<VotingInput<T>> inputs = new ArrayList<>();
  private boolean tripOnLostVotingCapacity = false;

  /**
   * Creates a voting evaluator with specified pattern.
   *
   * @param pattern voting pattern (1oo1, 1oo2, 2oo2, 2oo3, etc.)
   */
  public VotingEvaluator(VotingPattern pattern) {
    this.pattern = pattern;
  }

  /**
   * Adds an input to the voting group.
   *
   * @param value current value (Boolean or Double)
   * @param faulty true if this input is faulty
   */
  public void addInput(T value, boolean faulty) {
    inputs.add(new VotingInput<>(value, faulty));
  }

  /**
   * Selects the digital answer when too few valid inputs are left to meet the pattern.
   *
   * @param enabled true to trip on lost voting capacity (the safe choice for a shutdown function), false for no trip.
   * The default is false, as in {@link neqsim.process.logic.hipps.HIPPSLogic}
   */
  public void setTripOnLostVotingCapacity(boolean enabled) {
    this.tripOnLostVotingCapacity = enabled;
  }

  /**
   * Tells whether at least one input is lost, so that the group has less redundancy than its pattern.
   *
   * @return true if any input is faulty
   */
  public boolean isDegraded() {
    return getFaultyInputCount() > 0;
  }

  /**
   * Clears all inputs.
   */
  public void clearInputs() {
    inputs.clear();
  }

  /**
   * Evaluates digital (boolean) voting.
   *
   * <p>
   * Counts how many non-faulty inputs are TRUE and applies voting pattern.
   * </p>
   *
   * @return true if voting condition is met, or if voting capacity is lost and
   * {@link #setTripOnLostVotingCapacity(boolean)} is enabled
   * @throws IllegalStateException if inputs are not Boolean type, or if the number of inputs does not match the pattern
   */
  public boolean evaluateDigital() {
    if (inputs.size() != pattern.getTotalSensors()) {
      throw new IllegalStateException(pattern.getNotation() + " voting needs " + pattern.getTotalSensors()
          + " inputs, but " + inputs.size() + " were added. Add a lost sensor as a faulty input");
    }
    int trueCount = 0;
    int validCount = 0;

    for (VotingInput<T> input : inputs) {
      if (input.isValid()) {
        if (!(input.value instanceof Boolean)) {
          throw new IllegalStateException("Digital voting needs Boolean inputs");
        }
        validCount++;
        if ((Boolean) input.value) {
          trueCount++;
        }
      }
    }

    if (validCount < pattern.getRequiredTrue()) {
      logger.warn("{} voting has only {} valid inputs and cannot be met; answer is {}", pattern.getNotation(),
          validCount, tripOnLostVotingCapacity);
      return tripOnLostVotingCapacity;
    }
    return pattern.evaluate(trueCount);
  }

  /**
   * Evaluates analog voting using median selection.
   *
   * <p>
   * Returns the median value of non-faulty inputs. Median is preferred over average for safety systems as it's less
   * sensitive to outliers.
   * </p>
   *
   * @return median value
   * @throws IllegalStateException if inputs are not Double type or insufficient valid inputs
   */
  public double evaluateMedian() {
    List<Double> validValues = getValidValues();

    if (validValues.isEmpty()) {
      throw new IllegalStateException("No valid inputs for median calculation");
    }

    validValues.sort(Double::compareTo);
    int size = validValues.size();

    if (size % 2 == 0) {
      return (validValues.get(size / 2 - 1) + validValues.get(size / 2)) / 2.0;
    } else {
      return validValues.get(size / 2);
    }
  }

  /**
   * Evaluates analog voting using average.
   *
   * @return average of non-faulty inputs
   * @throws IllegalStateException if no valid inputs
   */
  public double evaluateAverage() {
    List<Double> validValues = getValidValues();

    if (validValues.isEmpty()) {
      throw new IllegalStateException("No valid inputs for average calculation");
    }

    double sum = 0.0;
    for (double value : validValues) {
      sum += value;
    }
    return sum / validValues.size();
  }

  /**
   * Evaluates analog voting using mid-value select.
   *
   * <p>
   * For 3 inputs, returns the middle value (not highest, not lowest). This provides some outlier rejection like median
   * but is more intuitive for 3-input systems.
   * </p>
   *
   * @return mid-value
   * @throws IllegalStateException if insufficient valid inputs
   */
  public double evaluateMidValue() {
    List<Double> validValues = getValidValues();

    if (validValues.size() < 3) {
      throw new IllegalStateException("Mid-value select requires at least 3 valid inputs");
    }

    validValues.sort(Double::compareTo);
    // Return middle value
    return validValues.get(validValues.size() / 2);
  }

  /**
   * Collects the values of all valid analog inputs.
   *
   * @return new list with the finite values of non-faulty inputs, in the order they were added
   */
  private List<Double> getValidValues() {
    List<Double> validValues = new ArrayList<>();
    for (VotingInput<T> input : inputs) {
      if (input.isValid() && input.value instanceof Double) {
        validValues.add((Double) input.value);
      }
    }
    return validValues;
  }

  /**
   * Gets the voting pattern.
   *
   * @return voting pattern
   */
  public VotingPattern getPattern() {
    return pattern;
  }

  /**
   * Gets the number of valid (non-faulty) inputs.
   *
   * @return valid input count
   */
  public int getValidInputCount() {
    int count = 0;
    for (VotingInput<T> input : inputs) {
      if (input.isValid()) {
        count++;
      }
    }
    return count;
  }

  /**
   * Gets the number of faulty inputs.
   *
   * @return faulty input count
   */
  public int getFaultyInputCount() {
    int count = 0;
    for (VotingInput<T> input : inputs) {
      if (!input.isValid()) {
        count++;
      }
    }
    return count;
  }

  /**
   * Gets the total number of inputs.
   *
   * @return total input count
   */
  public int getTotalInputCount() {
    return inputs.size();
  }

  /**
   * Internal class to store voting input with fault status.
   *
   * @param <T> the type of value stored in this voting input
   */
  private static class VotingInput<T> {
    final T value;
    final boolean faulty;

    VotingInput(T value, boolean faulty) {
      this.value = value;
      this.faulty = faulty;
    }

    /**
     * Tells whether this input can take part in the vote.
     *
     * @return false if the input is marked faulty or has no finite value
     */
    boolean isValid() {
      return !faulty && value != null && !(value instanceof Double && !Double.isFinite((Double) value));
    }
  }
}
