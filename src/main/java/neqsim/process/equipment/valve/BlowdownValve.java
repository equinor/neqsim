package neqsim.process.equipment.valve;

import java.util.UUID;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Blowdown Valve (BDValve) for emergency depressurization systems (ESD).
 *
 * <p>
 * A blowdown valve is a normally closed isolation valve that opens during emergency shutdown (ESD) events to rapidly
 * depressurize process equipment. The flow through the valve is controlled by a downstream orifice to ensure safe and
 * controlled depressurization rates.
 *
 * <p>
 * Key features:
 * <ul>
 * <li>Normally closed valve for emergency depressurization</li>
 * <li>Opens on ESD activation signal</li>
 * <li>Configurable opening time</li>
 * <li>Manual activation and reset capability</li>
 * <li>Typically used with downstream orifice for flow control</li>
 * </ul>
 *
 * <p>
 * Typical usage in ESD system:
 *
 * <pre>
 * // Create separator with gas outlet
 * Separator separator = new Separator("HP Separator", feedStream);
 * separator.run();
 *
 * // Split gas outlet - one to normal process, one to blowdown
 * Splitter splitter = new Splitter("Gas Splitter", separator.getGasOutStream());
 * splitter.setSplitFactors(new double[] {1.0, 0.0}); // Initially all to process
 *
 * // Create blowdown valve (normally closed). Cv sets the blowdown rate, also for a downstream orifice.
 * BlowdownValve bdValve = new BlowdownValve("BD-101", splitter.getSplitStream(1));
 * bdValve.setOpeningTime(5.0); // 5 seconds to fully open
 * bdValve.setCv(60.0);
 * bdValve.setOutletPressure(1.5); // Flare header pressure
 *
 * // In emergency situation. The valves decide the flow of each branch, so the splitter is not changed.
 * bdValve.activate(); // Open blowdown valve
 *
 * // In dynamic simulation loop
 * system.runTransient(dt, UUID.randomUUID());
 * // Valve gradually opens and gas flows to flare
 * </pre>
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class BlowdownValve extends ThrottlingValve {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Last physical-step identity that advanced the blowdown actuator state machine. */
  private UUID lastSafetyStepId = null;

  /** Indicates if blowdown valve has been activated (ESD triggered). */
  private boolean isActivated = false;

  /** Time required for valve to fully open (seconds). */
  private double openingTime = 5.0; // Default 5 seconds to open

  /** Track if valve opening is in progress. */
  private boolean isOpening = false;

  /** Time elapsed since activation started (seconds). */
  private double timeElapsed = 0.0;

  /**
   * Constructor for BlowdownValve.
   *
   * @param name name of blowdown valve
   */
  public BlowdownValve(String name) {
    super(name);
    // Blowdown valves start closed (fail-closed for safety)
    setPercentValveOpening(0.0);
  }

  /**
   * Constructor for BlowdownValve.
   *
   * @param name name of blowdown valve
   * @param inletStream inlet stream to valve
   */
  public BlowdownValve(String name, StreamInterface inletStream) {
    super(name, inletStream);
    // Blowdown valves start closed (fail-closed for safety)
    setPercentValveOpening(0.0);
  }

  /**
   * Sets the valve opening time.
   *
   * @param openingTime time in seconds for valve to open completely
   */
  public void setOpeningTime(double openingTime) {
    this.openingTime = Math.max(0.1, openingTime); // Minimum 0.1 seconds
    // Use the valve opening travel time mechanism
    setOpeningTravelTime(openingTime);
  }

  /**
   * Gets the configured opening time.
   *
   * @return opening time in seconds
   */
  public double getOpeningTime() {
    return openingTime;
  }

  /**
   * Checks if blowdown valve is activated.
   *
   * @return true if valve has been activated (ESD triggered)
   */
  public boolean isActivated() {
    return isActivated;
  }

  /**
   * Activates the blowdown valve (simulates ESD trigger).
   *
   * <p>
   * When activated, the valve will begin opening according to the configured opening time. This simulates the emergency
   * shutdown system triggering the blowdown valve to depressurize the equipment.
   * </p>
   */
  public void activate() {
    if (!isActivated) {
      isActivated = true;
      isOpening = true;
      timeElapsed = 0.0;
      // Start opening the valve
      setPercentValveOpening(0.0);
    }
  }

  /**
   * Resets the blowdown valve to its initial closed state.
   *
   * <p>
   * This simulates the process of resetting the ESD system after an emergency event. In real operations, this would
   * require operator action and verification that the system is safe to restart.
   * </p>
   */
  public void reset() {
    isActivated = false;
    isOpening = false;
    timeElapsed = 0.0;
    setPercentValveOpening(0.0);
  }

  /**
   * Manually closes the blowdown valve.
   *
   * <p>
   * This allows manual closure of the valve after depressurization is complete.
   * </p>
   */
  public void close() {
    setPercentValveOpening(0.0);
    isOpening = false;
  }

  /**
   * Gets the current time elapsed since activation.
   *
   * @return time elapsed in seconds
   */
  public double getTimeElapsed() {
    return timeElapsed;
  }

  /**
   * Performs dynamic simulation step with automatic opening logic.
   *
   * <p>
   * If the valve has been activated, it will gradually open according to the configured opening time until fully open
   * (100%).
   * </p>
   *
   * @param dt time step in seconds
   * @param id unique identifier for this calculation
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean advanceSafetyState = !isPhysicalStepIdempotencyEnabled() || id == null || !id.equals(lastSafetyStepId);
    if (advanceSafetyState && isActivated && isOpening) {
      // Increment time elapsed
      timeElapsed += dt;

      // Calculate opening percentage based on time
      double openingFraction = Math.min(1.0, timeElapsed / openingTime);
      double targetOpening = openingFraction * 100.0;

      // Set valve opening
      setPercentValveOpening(targetOpening);

      // Check if fully open
      if (openingFraction >= 1.0) {
        isOpening = false;
      }
    }
    if (advanceSafetyState && isPhysicalStepIdempotencyEnabled()) {
      lastSafetyStepId = id;
    }

    // Run base class transient calculation
    super.runTransient(dt, id);
  }

  /**
   * Lets an activated valve calculate its flow from Cv and pressure difference although it had no flow before.
   *
   * <p>
   * A blowdown valve is closed in normal operation, so it always starts from zero flow.
   * </p>
   *
   * @return true when the valve is activated and not closed
   */
  @Override
  protected boolean isZeroFlowPressureBoundaryEnabled() {
    return isActivated && getPercentValveOpening() > 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != BlowdownValve.class) {
      return "valve subclass " + getClass().getName() + " must extend the snapshot for subclass-owned mutable state";
    }
    return getValveTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture blowdown valve '" + getName() + "': " + coverageIssue);
    }
    return new BlowdownTransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  protected void restoreTransientStepState(TransientState snapshot) {
    if (!(snapshot instanceof BlowdownTransientState)) {
      throw new IllegalArgumentException("Blowdown valve requires a blowdown valve transient snapshot");
    }
    super.restoreTransientStepState(snapshot);
    BlowdownTransientState blowdownState = (BlowdownTransientState) snapshot;
    lastSafetyStepId = blowdownState.lastSafetyStepId;
    isActivated = blowdownState.activated;
    openingTime = blowdownState.openingTime;
    isOpening = blowdownState.opening;
    timeElapsed = blowdownState.timeElapsed;
  }

  /** Serializable checkpoint for blowdown activation and actuator state. */
  public static final class BlowdownTransientState extends TransientState {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Last step that advanced safety state. */
    private final UUID lastSafetyStepId;
    /** Activation state at capture. */
    private final boolean activated;
    /** Configured opening time in seconds. */
    private final double openingTime;
    /** Whether the valve was opening. */
    private final boolean opening;
    /** Elapsed opening time in seconds. */
    private final double timeElapsed;

    /**
     * Creates a blowdown valve checkpoint.
     *
     * @param source blowdown valve to capture
     */
    private BlowdownTransientState(BlowdownValve source) {
      super(source);
      lastSafetyStepId = source.lastSafetyStepId;
      activated = source.isActivated;
      openingTime = source.openingTime;
      opening = source.isOpening;
      timeElapsed = source.timeElapsed;
    }
  }

  /**
   * Checks if valve is currently in the process of opening.
   *
   * @return true if valve is opening
   */
  public boolean isOpening() {
    return isOpening;
  }

  /**
   * Gets a string representation of the blowdown valve state.
   *
   * @return string describing valve state including activation status
   */
  @Override
  public String toString() {
    return getName() + " [Blowdown Valve] - Opening: " + String.format("%.1f", getPercentValveOpening())
        + "%, Activated: " + (isActivated ? "YES" : "NO") + ", Opening: " + (isOpening ? "YES" : "NO")
        + ", Time Elapsed: " + String.format("%.1f", timeElapsed) + "s";
  }
}
