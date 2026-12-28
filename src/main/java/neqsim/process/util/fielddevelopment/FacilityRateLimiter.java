package neqsim.process.util.fielddevelopment;

import java.util.List;
import java.util.UUID;
import java.util.function.DoubleConsumer;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.BottleneckResult;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Finds the highest production that a facility can handle.
 *
 * <p>
 * All gas and oil producers are reduced by one common factor. The facility is run with the reduced rates, and its
 * utilization is the highest value of all enabled capacity constraints. The search first tries the wanted rate. If the
 * facility is overloaded, it lowers the factor until the facility has room. It then closes in on a utilization of 1
 * with the false position method. The Illinois variant and bisection keep it from stalling. The result is always a
 * factor for which the facility was run and was not overloaded.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class FacilityRateLimiter {
  /** Lowest utilization that is accepted as full. */
  private static final double FULL_UTILIZATION = 0.999;

  /** Utilization that the search aims at. It is inside the accepted range. */
  private static final double TARGET_UTILIZATION = 0.9995;

  /** Lowest share of the wanted rate that is tried. */
  private static final double LOWEST_SHARE = 1.0e-3;

  /** Relative width where the search stops, for example at a constraint that jumps past 1. */
  private static final double FACTOR_TOLERANCE = 1.0e-4;

  /** Highest number of facility runs while closing in. */
  private static final int MAX_ITERATIONS = 40;

  private final ProcessSystem facility;
  private final DoubleConsumer rateSetter;
  private double previousFactor = Double.NaN;
  private RuntimeException lastFailure;

  /**
   * Result of a search.
   */
  static final class Limit {
    private final double factor;
    private final double utilization;
    private final String equipment;

    /**
     * Creates a result.
     *
     * @param factor common factor on the producers, or 0 when no rate can be handled
     * @param utilization highest utilization at this factor, as a fraction
     * @param equipment unit and constraint with the highest utilization
     */
    private Limit(double factor, double utilization, String equipment) {
      this.factor = factor;
      this.utilization = utilization;
      this.equipment = equipment;
    }

    /**
     * Gets the common factor.
     *
     * @return factor on the producers, or 0 when the facility cannot handle any rate
     */
    double getFactor() {
      return factor;
    }

    /**
     * Gets the highest utilization.
     *
     * @return utilization as a fraction
     */
    double getUtilization() {
      return utilization;
    }

    /**
     * Gets the unit with the highest utilization.
     *
     * @return name of the unit and its constraint
     */
    String getEquipment() {
      return equipment;
    }
  }

  /**
   * Creates a limiter.
   *
   * @param facility facility that receives the production
   * @param wells wells of the forecast
   * @param rateSetter sets the common factor on all producer streams
   * @throws IllegalStateException if a gas or oil producer does not enter the facility
   */
  FacilityRateLimiter(ProcessSystem facility, List<ScheduledWell> wells, DoubleConsumer rateSetter) {
    this.facility = facility;
    this.rateSetter = rateSetter;
    for (ScheduledWell well : wells) {
      if (well.getProduct() != ScheduledWell.Product.WATER && !isConnected(well)) {
        throw new IllegalStateException("The facility does not receive well " + well.getKey()
            + ", so its limits cannot be used. Build the facility on the stream from addGasProducer or addOilProducer, "
            + "or call setRespectFacilityConstraints(false)");
      }
    }
  }

  /**
   * Checks whether a producer stream, or its reservoir, is part of the facility.
   *
   * @param well well to look for
   * @return true if the facility uses the stream of the well
   */
  private boolean isConnected(ScheduledWell well) {
    StreamInterface stream = well.getStream();
    SimpleReservoir reservoir = well.getReservoir().getReservoir();
    for (ProcessEquipmentInterface unit : facility.getUnitOperations()) {
      if (unit == stream || unit == reservoir) {
        return true;
      }
      for (StreamInterface inlet : unit.getInletStreams()) {
        if (inlet == stream) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Finds the highest factor that the facility can handle.
   *
   * @param wantedFactor factor from the wells and the plateau, above 0 and not above 1
   * @return highest factor with a utilization of at most 1, or the factor 0 when the facility is overloaded at all
   * rates
   * @throws IllegalStateException if the facility cannot be calculated at any rate
   */
  Limit findLimit(double wantedFactor) {
    lastFailure = null;
    // The limit moves slowly from step to step, so the last factor is often still right.
    if (previousFactor < wantedFactor) {
      Limit previous = evaluate(previousFactor);
      if (previous.utilization >= FULL_UTILIZATION && previous.utilization <= 1.0) {
        return previous;
      }
    }
    previousFactor = Double.NaN;
    Limit high = evaluate(wantedFactor);
    if (high.utilization <= 1.0) {
      return high;
    }
    Limit low = high;
    while (low.utilization > 1.0) {
      high = low;
      // Most constraints grow with the rate, so the rate for full use is close to factor / utilization.
      double share = Math.min(0.9, Math.max(0.1, 0.98 / high.utilization));
      double factor = high.factor * share;
      if (factor < LOWEST_SHARE * wantedFactor) {
        return reportNoRate(high);
      }
      low = evaluate(factor);
    }
    Limit limit = closeIn(low, high);
    previousFactor = limit.factor;
    return limit;
  }

  /**
   * Closes in on full utilization between a possible and an overloaded rate.
   *
   * @param possible result with a utilization of at most 1
   * @param overloaded result with a utilization above 1
   * @return best possible result
   */
  private Limit closeIn(Limit possible, Limit overloaded) {
    Limit low = possible;
    double highFactor = overloaded.factor;
    double highError = overloaded.utilization - TARGET_UTILIZATION;
    double lowError = low.utilization - TARGET_UTILIZATION;
    double lastFactor = low.factor;
    int sameSide = 0;
    for (int iteration = 0; iteration < MAX_ITERATIONS && low.utilization < FULL_UTILIZATION
        && highFactor - low.factor > FACTOR_TOLERANCE * highFactor; iteration++) {
      double factor = low.factor - lowError * (highFactor - low.factor) / (highError - lowError);
      if (iteration % 4 == 3 || !(factor > low.factor && factor < highFactor)) {
        factor = 0.5 * (low.factor + highFactor);
      }
      Limit trial = evaluate(factor);
      lastFactor = factor;
      if (trial.utilization <= 1.0) {
        low = trial;
        lowError = trial.utilization - TARGET_UTILIZATION;
        // Illinois: halve the error of an end that is kept twice, so that both ends move.
        sameSide = sameSide > 0 ? 2 : 1;
        highError *= sameSide == 2 ? 0.5 : 1.0;
      } else {
        highFactor = factor;
        highError = trial.utilization - TARGET_UTILIZATION;
        sameSide = sameSide < 0 ? -2 : -1;
        lowError *= sameSide == -2 ? 0.5 : 1.0;
      }
    }
    if (lastFactor != low.factor) {
      // The last trial was overloaded. Leave the facility in the state that is reported.
      evaluate(low.factor);
    }
    return low;
  }

  /**
   * Handles a facility that is overloaded at all rates.
   *
   * @param lowest result at the lowest rate
   * @return result with the factor 0
   * @throws IllegalStateException if the reason is that the facility could not be calculated
   */
  private Limit reportNoRate(Limit lowest) {
    if (lastFailure != null && Double.isInfinite(lowest.utilization)) {
      throw new IllegalStateException("The facility could not be calculated at any rate: " + lastFailure.getMessage(),
          lastFailure);
    }
    return new Limit(0.0, lowest.utilization, lowest.equipment);
  }

  /**
   * Runs the facility at one factor.
   *
   * <p>
   * A run that stops with an error counts as overloaded, because pipes and compressors stop when they cannot carry the
   * flow. If it stops at all rates, the error itself is reported.
   * </p>
   *
   * @param factor common factor on the producers
   * @return factor, utilization and limiting unit
   */
  private Limit evaluate(double factor) {
    rateSetter.accept(factor);
    try {
      facility.run(UUID.randomUUID());
    } catch (RuntimeException ex) {
      lastFailure = ex;
      return new Limit(factor, Double.POSITIVE_INFINITY, "no solution");
    }
    BottleneckResult bottleneck = facility.findBottleneck();
    if (!bottleneck.hasBottleneck()) {
      return new Limit(factor, 0.0, "");
    }
    return new Limit(factor, bottleneck.getUtilization(),
        bottleneck.getEquipmentName() + " (" + bottleneck.getConstraintName() + ")");
  }
}
