package neqsim.process.util.optimizer;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/** Inlet mass-rate constraint relative to the measured normal operating point. */
final class DegradedFlowLimit {
  private final StreamInterface inlet;
  private final double maximumKgPerHour;
  private final double fraction;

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

  /**
   * Scale the normal feed to obtain a trial point. Separations, other feeds and recycles may break proportionality.
   *
   * @param feedKgPerHour normal feed
   * @return first trial feed
   */
  double trialFeed(double feedKgPerHour) {
    return fraction * feedKgPerHour;
  }

  /**
   * Check actual unit throughput after solving the trial, allowing round-off at the bound.
   *
   * @return whether the simulated inlet is within its limit
   */
  boolean acceptsFlow() {
    double flow = inlet.getFlowRate("kg/hr");
    return flow >= 0.0 && flow <= maximumKgPerHour * (1.0 + 1.0e-9);
  }

  /**
   * Resolve a failure target. Sending low-pressure bypass flow to a common header cannot establish the consequence of
   * isolating a parallel train.
   *
   * @param process operating copy
   * @param name failure target
   * @param mode requested failure
   * @return equipment to modify
   */
  static ProcessEquipmentInterface failureTarget(ProcessSystem process, String name, EquipmentFailureMode mode) {
    ProcessEquipmentInterface unit = process.getUnit(name);
    if (unit == null) {
      throw new IllegalArgumentException("Equipment not found: " + name);
    }
    if (mode.isCompleteFailure() && (unit instanceof Compressor || unit instanceof Pump)) {
      StreamInterface inlet = ((TwoPortInterface) unit).getInletStream();
      for (ProcessEquipmentInterface candidate : process.getUnitOperations()) {
        if (candidate instanceof Splitter) {
          Splitter splitter = (Splitter) candidate;
          for (int i = 0; i < splitter.getSplitNumber(); i++) {
            if (splitter.getSplitNumber() > 1 && splitter.getSplitStream(i) == inlet) {
              throw new IllegalStateException("Train trip unresolved for " + name
                  + ": model branch isolation and verify remaining train capacities before crediting production.");
            }
          }
        }
      }
    }
    return unit;
  }
}
