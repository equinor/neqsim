package neqsim.process.util.optimizer;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Inlet mass-rate constraint relative to the measured normal operating point.
 *
 * @author NeqSim
 * @version 1.0
 */
final class DegradedFlowLimit implements FeedRateLimit {
  /** Inlet stream whose trial flow is limited. */
  private final StreamInterface inlet;

  /** Maximum permitted inlet mass flow in kilograms per hour. */
  private final double maximumKgPerHour;

  /** Fraction of the baseline inlet capacity retained by the failure mode. */
  private final double fraction;

  /**
   * Creates a degraded-flow limit for an inlet stream.
   *
   * @param inlet inlet stream to constrain
   * @param maximumKgPerHour maximum permitted flow in kilograms per hour
   * @param fraction retained fraction of baseline capacity
   */
  private DegradedFlowLimit(StreamInterface inlet, double maximumKgPerHour, double fraction) {
    this.inlet = inlet;
    this.maximumKgPerHour = maximumKgPerHour;
    this.fraction = fraction;
  }

  /**
   * Capture the unit inlet before changing the feed of the working copy.
   *
   * @param unit failed equipment in a copy of the solved baseline
   * @param mode requested failure
   * @return limit, or null when the mode does not specify a partial capacity
   */
  static DegradedFlowLimit from(ProcessEquipmentInterface unit, EquipmentFailureMode mode) {
    double factor = mode.getCapacityFactor();
    if (mode.isCompleteFailure() || factor == 1.0) {
      return null;
    }
    if (!(unit instanceof TwoPortInterface) || !Double.isFinite(factor)) {
      throw new IllegalArgumentException("Unresolved inlet capacity for " + unit.getName());
    }
    StreamInterface inlet = ((TwoPortInterface) unit).getInletStream();
    double normal = inlet == null ? Double.NaN : inlet.getFlowRate("kg/hr");
    if (!Double.isFinite(normal) || normal <= 0.0) {
      throw new IllegalArgumentException("No positive baseline inlet flow for " + unit.getName());
    }
    return new DegradedFlowLimit(inlet, factor * normal, factor);
  }

  /** {@inheritDoc} */
  @Override
  public double trialFeed(double feedKgPerHour) {
    return fraction * feedKgPerHour;
  }

  /** {@inheritDoc} */
  @Override
  public boolean acceptsFlow() {
    double flow = inlet.getFlowRate("kg/hr");
    return flow >= 0.0 && flow <= maximumKgPerHour * (1.0 + 1.0e-9);
  }

  /**
   * Find the failed unit.
   *
   * @param process operating copy
   * @param name failure target
   * @return equipment to modify
   */
  static ProcessEquipmentInterface failureTarget(ProcessSystem process, String name) {
    ProcessEquipmentInterface unit = process.getUnit(name);
    if (unit == null) {
      throw new IllegalArgumentException("Equipment not found: " + name);
    }
    return unit;
  }

  /**
   * Find the feed restriction of one failure, and isolate the unit when it is in a parallel train.
   *
   * @param process operating copy, not yet solved with the failure
   * @param unit failed equipment in that copy
   * @param mode requested failure
   * @param trains parallel trains that are already restricted in this case
   * @return restriction, or null when the failure does not limit the feed directly
   * @throws IllegalStateException when the consequence of a trip cannot be found from the model
   */
  static FeedRateLimit forFailure(ProcessSystem process, ProcessEquipmentInterface unit, EquipmentFailureMode mode,
      ParallelTrainLimit trains) {
    boolean stopped = mode.isCompleteFailure();
    boolean stoppedMachine = stopped && (unit instanceof Compressor || unit instanceof Pump);
    boolean partial = !stopped && mode.getCapacityFactor() < 1.0;
    boolean bypassed = mode.getType() == EquipmentFailureMode.FailureType.BYPASSED;
    if (!bypassed && (stoppedMachine || partial) && trains.restrict(unit, stopped ? 0.0 : mode.getCapacityFactor())) {
      return trains;
    }
    if (stoppedMachine && isFedBySplitter(process, unit)) {
      // The other outlets go elsewhere, or the unit is bypassed into the header of a running train.
      throw new IllegalStateException("Train trip unresolved for " + unit.getName()
          + ": model branch isolation and verify remaining train capacities before crediting production.");
    }
    return from(unit, mode);
  }

  /**
   * Check whether a unit takes its flow directly from one of several splitter outlets.
   *
   * @param process operating copy
   * @param unit two-port unit
   * @return true when other outlets exist
   */
  private static boolean isFedBySplitter(ProcessSystem process, ProcessEquipmentInterface unit) {
    StreamInterface inlet = ((TwoPortInterface) unit).getInletStream();
    for (ProcessEquipmentInterface candidate : process.getUnitOperations()) {
      if (candidate instanceof Splitter) {
        Splitter splitter = (Splitter) candidate;
        for (int i = 0; i < splitter.getSplitNumber(); i++) {
          if (splitter.getSplitNumber() > 1 && splitter.getSplitStream(i) == inlet) {
            return true;
          }
        }
      }
    }
    return false;
  }
}
