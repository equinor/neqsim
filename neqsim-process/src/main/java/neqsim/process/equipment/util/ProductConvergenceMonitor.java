package neqsim.process.equipment.util;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import neqsim.process.equipment.stream.StreamInterface;

/**
 * Decides when recycle loops are converged by looking at the product streams instead of the return streams.
 *
 * <p>
 * A small return stream can keep changing by several per cent per pass without any visible effect on the products. A
 * tolerance on the product flow asks the question that matters: how far is the product from its final value?
 * </p>
 *
 * <p>
 * The change from one pass to the next does not answer that question. A loop that returns most of its own flow creeps
 * towards the solution, so each step is small although the remaining distance is large. The monitor therefore estimates
 * the remaining distance. When successive changes shrink by a constant ratio {@code r}, the changes still to come form
 * a geometric series:
 * </p>
 *
 * <pre>
 * change * (r + r^2 + r^3 + ...) = change * r / (1 - r)
 * </pre>
 *
 * <p>
 * The estimate used here is {@code change / (1 - r)}, which also counts the last change and is on the safe side. It has
 * to be below the tolerance in two successive passes, because an acceleration method can make one step look small by
 * chance.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ProductConvergenceMonitor implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Successive passes that must be within the tolerance before the products are accepted. */
  private static final int REQUIRED_PASSES = 2;

  /** The monitored products. */
  private final List<Product> products = new ArrayList<Product>();

  /** Number of successive passes, up to the last one, in which all products were within their tolerance. */
  private int passesWithinTolerance = 0;

  /** Largest estimated product error divided by its tolerance after the last pass. */
  private double largestNormalizedError = Double.POSITIVE_INFINITY;

  /**
   * Adds a product, or changes the tolerance of a product that is already monitored.
   *
   * @param stream the product stream
   * @param relativeTolerance accepted relative error of the product mass flow, between 0 and 1
   * @throws IllegalArgumentException if the stream is null or the tolerance is outside the range
   */
  void setProduct(StreamInterface stream, double relativeTolerance) {
    if (stream == null || !(relativeTolerance > 0.0 && relativeTolerance < 1.0)) {
      throw new IllegalArgumentException("Specify a product stream and a relative tolerance between 0 and 1");
    }
    // Streams compare by value, so an existing entry is found by identity.
    products.removeIf(product -> product.stream == stream);
    products.add(new Product(stream, relativeTolerance));
    startNewSolve();
  }

  /** Removes all products, so that the tolerances of each recycle decide again. */
  void clear() {
    products.clear();
    startNewSolve();
  }

  /**
   * Checks whether any product is monitored.
   *
   * @return true if at least one product has a tolerance
   */
  boolean isEnabled() {
    return !products.isEmpty();
  }

  /**
   * Gets the monitored streams.
   *
   * @return a new list of the product streams
   */
  List<StreamInterface> getStreams() {
    List<StreamInterface> streams = new ArrayList<StreamInterface>();
    for (Product product : products) {
      streams.add(product.stream);
    }
    return streams;
  }

  /** Forgets the flows of the previous solve. */
  void startNewSolve() {
    passesWithinTolerance = 0;
    largestNormalizedError = Double.POSITIVE_INFINITY;
    for (Product product : products) {
      product.previousFlow = Double.NaN;
      product.previousChange = Double.NaN;
    }
  }

  /** Reads the product flows after a pass through the flowsheet and updates the error estimates. */
  void recordPass() {
    largestNormalizedError = 0.0;
    for (Product product : products) {
      largestNormalizedError = Math.max(largestNormalizedError, product.updateNormalizedError());
    }
    passesWithinTolerance = largestNormalizedError <= 1.0 ? passesWithinTolerance + 1 : 0;
  }

  /**
   * Checks whether all products are close enough to their final flow.
   *
   * @return true if the estimated errors were within the tolerances in the last two passes
   */
  boolean isConverged() {
    return isEnabled() && passesWithinTolerance >= REQUIRED_PASSES;
  }

  /**
   * Gets the largest estimated product error relative to its tolerance.
   *
   * @return the normalized error, at most one when the products are within tolerance and infinite when it is unknown
   */
  double getLargestNormalizedError() {
    return largestNormalizedError;
  }

  /**
   * Gets the smallest accepted product error as a mass flow.
   *
   * @return tolerance times product flow in kg/hr, the lowest value of all products
   */
  double getSmallestAcceptedError() {
    double smallest = Double.POSITIVE_INFINITY;
    for (Product product : products) {
      smallest = Math.min(smallest, product.getAcceptedError());
    }
    return smallest;
  }

  /** One product stream with its tolerance and the history needed for the error estimate. */
  private static final class Product implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** The product stream. */
    private final StreamInterface stream;
    /** Accepted relative error of the mass flow. */
    private final double relativeTolerance;
    /** Mass flow after the previous pass in kg/hr, NaN before the first pass. */
    private double previousFlow = Double.NaN;
    /** Absolute flow change in the previous pass in kg/hr, NaN before the second pass. */
    private double previousChange = Double.NaN;

    /**
     * Creates a product.
     *
     * @param stream the product stream
     * @param relativeTolerance accepted relative error of the mass flow
     */
    private Product(StreamInterface stream, double relativeTolerance) {
      this.stream = stream;
      this.relativeTolerance = relativeTolerance;
    }

    /**
     * Estimates the distance to the final flow from the last two changes and stores the new flow.
     *
     * @return the estimated error divided by the accepted error
     */
    private double updateNormalizedError() {
      double flow = stream.getFlowRate("kg/hr");
      double change = Math.abs(flow - previousFlow);
      double remainingError = estimateRemainingError(change, previousChange);
      previousFlow = flow;
      previousChange = change;
      if (remainingError == 0.0) {
        return 0.0;
      }
      double normalizedError = remainingError / getAcceptedError();
      return Double.isNaN(normalizedError) ? Double.POSITIVE_INFINITY : normalizedError;
    }

    /**
     * Gets the accepted error at the last recorded flow.
     *
     * @return accepted error in kg/hr
     */
    private double getAcceptedError() {
      return relativeTolerance * Math.abs(previousFlow);
    }

    /**
     * Sums the geometric series of the changes that are still to come.
     *
     * @param change flow change in the last pass
     * @param earlierChange flow change in the pass before
     * @return the estimated error, infinite if the changes are unknown or do not shrink
     */
    private static double estimateRemainingError(double change, double earlierChange) {
      if (change == 0.0) {
        return 0.0;
      }
      double ratio = change / earlierChange;
      boolean changesShrink = ratio < 1.0; // false for NaN, which means that there is no earlier change
      return changesShrink ? change / (1.0 - ratio) : Double.POSITIVE_INFINITY;
    }
  }
}
