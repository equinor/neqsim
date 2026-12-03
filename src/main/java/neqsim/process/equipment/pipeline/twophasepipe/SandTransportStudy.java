package neqsim.process.equipment.pipeline.twophasepipe;

import java.util.Arrays;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.equipment.pipeline.TwoFluidPipe;

/**
 * One-way, dilute, liquid-carried sand scenario on an existing two-fluid pipe. One instance represents one grain class.
 * The caller advances an explicit study clock over piecewise steady hydraulic states. No solid is added to the
 * thermodynamic fluid. Thresholds and exchange time require independent evidence for the regime being assessed.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SandTransportStudy {
  private final TwoFluidPipe pipe;
  private final double depositionVelocity;
  private final double pickupVelocity;
  private final double exchangeTime;
  private final double[] lengths;
  private final double[] mobile;
  private final double[] bed;
  private double time;
  private double inletMass;
  private double outletMass;
  private double pigReceiverMass;
  private double lastPigPassTime = -1;

  /**
   * Create an initially clean line on the current grid.
   *
   * @param pipe solved hydraulic model
   * @param depositionVelocity deposition threshold for in-situ liquid velocity (m/s)
   * @param pickupVelocity bed pickup threshold (m/s), at least the deposition threshold
   * @param exchangeTime first-order exchange time scale (s)
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "The study observes the same process equipment across rate changes. Copying the pipe would sever that connection.")
  public SandTransportStudy(TwoFluidPipe pipe, double depositionVelocity, double pickupVelocity, double exchangeTime) {
    if (pipe == null || !Double.isFinite(depositionVelocity) || depositionVelocity <= 0
        || !Double.isFinite(pickupVelocity) || pickupVelocity < depositionVelocity || !Double.isFinite(exchangeTime)
        || exchangeTime <= 0) {
      throw new IllegalArgumentException("Provide a pipe, positive ordered velocity thresholds and exchange time");
    }
    this.pipe = pipe;
    this.depositionVelocity = depositionVelocity;
    this.pickupVelocity = pickupVelocity;
    this.exchangeTime = exchangeTime;
    lengths = grid();
    mobile = new double[lengths.length];
    bed = new double[lengths.length];
    velocities();
  }

  /** @return cell lengths (m) on the current pipe grid */
  private double[] grid() {
    double[] values = pipe.getSectionLengths();
    if (values == null) {
      values = new double[pipe.getNumberOfSections()];
      Arrays.fill(values, pipe.getLength() / values.length);
    }
    for (double length : values) {
      if (!Double.isFinite(length) || length <= 0) {
        throw new IllegalStateException("Invalid hydraulic grid");
      }
    }
    return values;
  }

  /** @return in-situ forward liquid velocities on the original grid (m/s) */
  private double[] velocities() {
    if (!pipe.isSteadyStateConverged() || pipe.getSimulationTime() != 0 || !Arrays.equals(lengths, grid())) {
      throw new IllegalStateException("Run a converged steady hydraulic case on the original grid");
    }
    double[] velocity = pipe.getLiquidVelocityProfile();
    double[] holdup = pipe.getLiquidHoldupProfile();
    if (velocity.length == 0 || velocity.length != lengths.length || holdup.length != lengths.length) {
      throw new IllegalStateException("Missing hydraulic profiles");
    }
    for (int i = 0; i < velocity.length; i++) {
      if (!Double.isFinite(velocity[i]) || velocity[i] < 0 || !(holdup[i] > 0 && holdup[i] <= 1)) {
        throw new IllegalStateException("Forward liquid carrier required at section " + i);
      }
    }
    return velocity;
  }

  /** @return section-wise ratio of in-situ liquid speed to the supplied deposition threshold */
  public double[] getTransportMarginProfile() {
    double[] margin = velocities();
    for (int i = 0; i < margin.length; i++) {
      margin[i] /= depositionVelocity;
    }
    return margin;
  }

  /**
   * Advance to an absolute study time with hydraulics frozen over the interval. A repeated endpoint is idempotent.
   * Between stages rerun the same pipe with the new flow conditions.
   *
   * @param endSeconds absolute study time (s)
   * @param sandKgPerSecond forward inlet sand rate for this grain class (kg/s)
   * @return sand leaving the last cell in this interval (kg)
   */
  public double advanceTo(double endSeconds, double sandKgPerSecond) {
    if (!Double.isFinite(endSeconds) || endSeconds < time || !Double.isFinite(sandKgPerSecond) || sandKgPerSecond < 0) {
      throw new IllegalArgumentException("Supply a nondecreasing time and nonnegative finite sand feed");
    }
    double duration = endSeconds - time;
    if (duration == 0) {
      return 0;
    }
    double added = duration * sandKgPerSecond;
    if (!Double.isFinite(inletMass + added)) {
      throw new IllegalArgumentException("Cumulative sand feed is too large");
    }
    double[] velocity = velocities();
    double maxStep = exchangeTime;
    for (int i = 0; i < velocity.length; i++) {
      if (velocity[i] > 0) {
        maxStep = Math.min(maxStep, 0.5 * lengths[i] / velocity[i]);
      }
    }
    double required = Math.ceil(duration / maxStep);
    if (required > 1000000) {
      throw new IllegalArgumentException("Split the requested interval into shorter periods");
    }
    int steps = Math.max(1, (int) required);
    double dt = duration / steps;
    double[] fractionMoved = new double[lengths.length];
    double[] fractionExchanged = new double[lengths.length];
    for (int i = 0; i < lengths.length; i++) {
      double u = velocity[i];
      fractionMoved[i] = (u * dt) / lengths[i];
      double strength = u < depositionVelocity ? 1 - u / depositionVelocity : 0;
      if (u > pickupVelocity) {
        strength = 1 - pickupVelocity / u;
      }
      fractionExchanged[i] = -Math.expm1(-strength * (dt / exchangeTime));
    }
    double delivered = 0;
    for (int step = 0; step < steps; step++) {
      double incoming = sandKgPerSecond * dt;
      for (int i = 0; i < lengths.length; i++) {
        double toBed = fractionExchanged[i] * (velocity[i] < depositionVelocity ? mobile[i] : -bed[i]);
        bed[i] += toBed;
        mobile[i] -= toBed;
        double outgoing = mobile[i] * fractionMoved[i];
        mobile[i] = (mobile[i] - outgoing) + incoming;
        incoming = outgoing;
      }
      delivered += incoming;
    }
    inletMass += added;
    outletMass += delivered;
    time = endSeconds;
    return delivered;
  }

  /**
   * Book the recovered bed mass for one externally confirmed full pig traversal of this line at the current study time.
   * The supplied mass fraction applies uniformly to the bed of this grain class. Mobile inventory and previously
   * delivered hydraulic outlet mass are separate. Only apply after advancing to the event time.
   *
   * @param recoveredFraction measured or assumed recovered fraction of the bed (0 to 1)
   * @return mass credited to the receiver for this pass (kg), zero on a repeated event
   */
  public double recordCompletedPigPass(double recoveredFraction) {
    if (!(recoveredFraction >= 0 && recoveredFraction <= 1)) {
      throw new IllegalArgumentException("Pig recovery must be between zero and one");
    }
    if (time == lastPigPassTime) {
      return 0;
    }
    double recovered = 0;
    for (int cell = 0; cell < bed.length; cell++) {
      double removed = bed[cell] * recoveredFraction;
      bed[cell] -= removed;
      recovered += removed;
    }
    pigReceiverMass += recovered;
    lastPigPassTime = time;
    return recovered;
  }

  /** @return cumulative sand credited to completed pig passes (kg) */
  public double getPigReceiverMassKg() {
    return pigReceiverMass;
  }

  /** @return deposited sand mass by cell (kg) */
  public double[] getBedMassKg() {
    return bed.clone();
  }

  /** @return mobile sand mass by cell (kg) */
  public double[] getMobileMassKg() {
    return mobile.clone();
  }

  /** @return cumulative supplied sand (kg) */
  public double getInletMassKg() {
    return inletMass;
  }

  /** @return cumulative sand delivered downstream (kg) */
  public double getOutletMassKg() {
    return outletMass;
  }
}
