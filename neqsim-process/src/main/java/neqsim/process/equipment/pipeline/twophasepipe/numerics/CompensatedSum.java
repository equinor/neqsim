package neqsim.process.equipment.pipeline.twophasepipe.numerics;

import java.io.Serializable;

/**
 * Numerically stable Neumaier accumulation for long signed transport ledgers.
 *
 * @author NeqSim
 * @version 1.0
 */
final class CompensatedSum implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** Running sum of accepted contributions. */
  private double sum;

  /** Low-order correction recovered by compensated accumulation. */
  private double correction;

  /**
   * Creates an empty compensated sum.
   */
  CompensatedSum() {
  }

  /**
   * Adds one finite ledger contribution.
   *
   * @param value finite contribution to accumulate
   */
  void add(double value) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Ledger contributions must be finite");
    }
    double next = sum + value;
    correction += Math.abs(sum) >= Math.abs(value) ? sum - next + value : value - next + sum;
    sum = next;
  }

  /**
   * Returns the accumulated value, including the lost-low-order correction.
   *
   * @return corrected accumulated sum
   */
  double value() {
    return sum + correction;
  }
}
