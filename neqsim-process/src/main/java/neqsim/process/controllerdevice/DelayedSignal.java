package neqsim.process.controllerdevice;

import java.io.Serializable;

/**
 * Recent history of a signal, used to read the value the signal had a given time ago.
 *
 * <p>
 * Each sample is stored together with the time it was taken. A delayed value is found by linear interpolation between
 * the two samples on either side of the wanted time, so the delay is right for any time step, also when the step does
 * not divide the delay or changes during the run. Before the first sample the signal is taken as constant.
 * </p>
 *
 * <p>
 * The samples are kept in a ring buffer. The wanted time only moves forward, so samples that are too old are dropped
 * when a value is read. The work per time step is therefore constant on average, and the buffer holds only the samples
 * within one delay.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class DelayedSignal implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Number of samples there is room for at the start. The buffer grows when it is full. */
  private static final int INITIAL_CAPACITY = 16;

  /**
   * Fraction of the delay within which the wanted time counts as equal to a sample time. It keeps rounding in the
   * summed time steps from blending in a neighbouring sample.
   */
  private static final double RELATIVE_TIME_TOLERANCE = 1.0e-9;

  /** Time of each sample since the first one [s]. */
  private double[] sampleTimes = new double[INITIAL_CAPACITY];

  /** Value of each sample. */
  private double[] sampleValues = new double[INITIAL_CAPACITY];

  /** Buffer position of the oldest sample. */
  private int oldestPosition = 0;

  /** Number of stored samples. It is never less than one. */
  private int sampleCount = 1;

  /**
   * Starts the history with one sample at time zero.
   *
   * @param initialValue value of the signal at and before time zero
   */
  DelayedSignal(double initialValue) {
    sampleValues[0] = initialValue;
  }

  /**
   * Makes an independent copy.
   *
   * @param original history to copy
   */
  private DelayedSignal(DelayedSignal original) {
    sampleTimes = original.sampleTimes.clone();
    sampleValues = original.sampleValues.clone();
    oldestPosition = original.oldestPosition;
    sampleCount = original.sampleCount;
  }

  /**
   * Makes an independent copy, for example for a snapshot of the state.
   *
   * @return copy that does not change when this history changes
   */
  DelayedSignal copy() {
    return new DelayedSignal(this);
  }

  /**
   * Stores the value of the signal at the end of a time step. A step of zero length replaces the newest value.
   *
   * @param timeStep time since the previous sample in seconds, finite and not negative
   * @param value value of the signal now
   */
  void addSample(double timeStep, double value) {
    int newestPosition = positionOf(sampleCount - 1);
    double newTime = sampleTimes[newestPosition] + timeStep;
    if (newTime > sampleTimes[newestPosition]) {
      if (sampleCount == sampleTimes.length) {
        doubleCapacity();
      }
      sampleCount++;
      newestPosition = positionOf(sampleCount - 1);
      sampleTimes[newestPosition] = newTime;
    }
    sampleValues[newestPosition] = value;
  }

  /**
   * Finds the value the signal had a given time before the newest sample, and drops the samples that are older than
   * needed for it. The delay must therefore not increase from one call to the next.
   *
   * @param delay time before the newest sample in seconds, not negative
   * @return interpolated value of the signal at that time
   */
  double readDelayed(double delay) {
    double wantedTime = sampleTimes[positionOf(sampleCount - 1)] - delay;
    double latestAcceptedTime = wantedTime + RELATIVE_TIME_TOLERANCE * delay;
    while (sampleCount > 1 && sampleTimes[positionOf(1)] <= latestAcceptedTime) {
      oldestPosition = positionOf(1);
      sampleCount--;
    }

    double timeAfterOldest = wantedTime - sampleTimes[oldestPosition];
    double oldestValue = sampleValues[oldestPosition];
    if (sampleCount == 1 || timeAfterOldest <= RELATIVE_TIME_TOLERANCE * delay) {
      return oldestValue;
    }
    int nextPosition = positionOf(1);
    double fraction = timeAfterOldest / (sampleTimes[nextPosition] - sampleTimes[oldestPosition]);
    return oldestValue + fraction * (sampleValues[nextPosition] - oldestValue);
  }

  /**
   * Gets the number of stored samples.
   *
   * @return number of samples
   */
  int getSampleCount() {
    return sampleCount;
  }

  /**
   * Converts a sample number, counted from the oldest sample, to its position in the ring buffer.
   *
   * @param sampleNumber zero for the oldest sample
   * @return position in the buffer arrays
   */
  private int positionOf(int sampleNumber) {
    return (oldestPosition + sampleNumber) % sampleTimes.length;
  }

  /** Doubles the size of the ring buffer and moves the oldest sample to its start. */
  private void doubleCapacity() {
    int oldCapacity = sampleTimes.length;
    double[] largerTimes = new double[2 * oldCapacity];
    double[] largerValues = new double[2 * oldCapacity];
    int samplesBeforeWrap = oldCapacity - oldestPosition;
    System.arraycopy(sampleTimes, oldestPosition, largerTimes, 0, samplesBeforeWrap);
    System.arraycopy(sampleTimes, 0, largerTimes, samplesBeforeWrap, oldestPosition);
    System.arraycopy(sampleValues, oldestPosition, largerValues, 0, samplesBeforeWrap);
    System.arraycopy(sampleValues, 0, largerValues, samplesBeforeWrap, oldestPosition);
    sampleTimes = largerTimes;
    sampleValues = largerValues;
    oldestPosition = 0;
  }
}
