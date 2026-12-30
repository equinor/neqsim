package neqsim.process.equipment.valve;

import java.util.UUID;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Level control valve (LCV) for automatic level regulation in vessels.
 *
 * <p>
 * The embedded controller uses an incremental proportional command. In transient mode the command is evaluated before
 * the actuator and hydraulic calculation, so configured travel, deadband, stiction, and hysteresis remain active.
 * </p>
 */
public class LevelControlValve extends ControlValve {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Control action enumeration. */
  public enum ControlAction {
    /** Increasing measured level increases the valve opening. */
    DIRECT,
    /** Increasing measured level decreases the valve opening. */
    REVERSE
  }

  /** Level setpoint in percent. */
  private double levelSetpoint = 50.0;
  /** Measured level in percent. */
  private double measuredLevel = 50.0;
  /** Direction of control action. */
  private ControlAction controlAction = ControlAction.DIRECT;
  /** Incremental proportional gain in percent opening per percent error. */
  private double controllerGain = 3.0;
  /** Setpoint minus measured level in percent. */
  private double controlError = 0.0;
  /** Whether embedded automatic control is enabled. */
  private boolean autoMode = true;
  /** Configured fail-safe opening percentage. */
  private double failSafePosition = 0.0;
  /** Last physical-step identity that advanced the embedded control calculation. */
  private UUID lastControlStepId = null;

  /**
   * Creates a named level control valve.
   *
   * @param name name of the level control valve
   */
  public LevelControlValve(String name) {
    super(name);
  }

  /**
   * Creates a level control valve with an inlet stream.
   *
   * @param name name of the level control valve
   * @param inStream inlet stream
   */
  public LevelControlValve(String name, StreamInterface inStream) {
    super(name, inStream);
  }

  /**
   * Sets the level setpoint.
   *
   * @param setpoint level setpoint in percent
   */
  public void setLevelSetpoint(double setpoint) {
    levelSetpoint = Math.max(0.0, Math.min(100.0, setpoint));
  }

  /**
   * Returns the level setpoint.
   *
   * @return level setpoint in percent
   */
  public double getLevelSetpoint() {
    return levelSetpoint;
  }

  /**
   * Sets the measured level.
   *
   * @param level measured level in percent
   */
  public void setMeasuredLevel(double level) {
    measuredLevel = Math.max(0.0, Math.min(100.0, level));
  }

  /**
   * Returns the measured level.
   *
   * @return measured level in percent
   */
  public double getMeasuredLevel() {
    return measuredLevel;
  }

  /**
   * Sets the control action.
   *
   * @param action control action
   */
  public void setControlAction(ControlAction action) {
    controlAction = action;
  }

  /**
   * Returns the control action.
   *
   * @return current control action
   */
  public ControlAction getControlAction() {
    return controlAction;
  }

  /**
   * Sets the controller gain.
   *
   * @param gain incremental proportional gain in percent opening per percent error
   */
  public void setControllerGain(double gain) {
    controllerGain = gain;
  }

  /**
   * Returns the controller gain.
   *
   * @return controller gain
   */
  public double getControllerGain() {
    return controllerGain;
  }

  /**
   * Returns the control error.
   *
   * @return control error (setpoint minus measured level) in percent
   */
  public double getControlError() {
    return controlError;
  }

  /**
   * Sets automatic or manual mode.
   *
   * @param auto true for automatic, false for manual
   */
  public void setAutoMode(boolean auto) {
    autoMode = auto;
  }

  /**
   * Reports whether automatic mode is enabled.
   *
   * @return true in automatic mode
   */
  public boolean isAutoMode() {
    return autoMode;
  }

  /**
   * Sets the configured fail-safe position.
   *
   * @param position fail-safe position in percent opening
   */
  public void setFailSafePosition(double position) {
    failSafePosition = Math.max(0.0, Math.min(100.0, position));
  }

  /**
   * Returns the configured fail-safe position.
   *
   * @return fail-safe position in percent opening
   */
  public double getFailSafePosition() {
    return failSafePosition;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    run(UUID.randomUUID());
  }

  /**
   * Runs one UUID-aware steady evaluation. Repeated evaluations advance the embedded controller once when physical-step
   * idempotency is enabled.
   *
   * @param id calculation or physical-step identity
   */
  @Override
  public void run(UUID id) {
    if (autoMode && shouldAdvanceControl(id)) {
      applyControlCommand(false);
    }
    super.run(id);
  }

  /**
   * Runs one transient scan in measurement-command-actuator-hydraulics order.
   *
   * @param dt physical timestep in seconds
   * @param id physical-step identity
   */
  @Override
  public void runTransient(double dt, UUID id) {
    if (getCalculateSteadyState()) {
      super.runTransient(dt, id);
      return;
    }
    if (autoMode && shouldAdvanceControl(id)) {
      applyControlCommand(true);
    }
    super.runTransient(dt, id);
  }

  /** {@inheritDoc} */
  @Override
  public void setPhysicalStepIdempotencyEnabled(boolean enabled) {
    super.setPhysicalStepIdempotencyEnabled(enabled);
    if (!enabled) {
      lastControlStepId = null;
    }
  }

  /**
   * Determines whether the controller should advance for this step.
   *
   * @param id physical-step identity
   * @return true when the control calculation should advance
   */
  private boolean shouldAdvanceControl(UUID id) {
    boolean advance = !isPhysicalStepIdempotencyEnabled() || id == null || !id.equals(lastControlStepId);
    if (advance && isPhysicalStepIdempotencyEnabled()) {
      lastControlStepId = id;
    }
    return advance;
  }

  /**
   * Applies an incremental level-control command.
   *
   * @param transientMode true to update the transient actuator target
   */
  private void applyControlCommand(boolean transientMode) {
    controlError = levelSetpoint - measuredLevel;
    double currentCommand = transientMode ? getTargetPercentValveOpening() : getPercentValveOpening();
    double adjustment = controllerGain * controlError;
    double newCommand = controlAction == ControlAction.DIRECT ? currentCommand - adjustment
        : currentCommand + adjustment;
    if (transientMode) {
      setTargetPercentValveOpening(newCommand);
    } else {
      setPercentValveOpening(newCommand);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != LevelControlValve.class) {
      return "valve subclass " + getClass().getName() + " must extend the snapshot for subclass-owned mutable state";
    }
    return getValveTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture level control valve '" + getName() + "': " + coverageIssue);
    }
    return new LevelControlTransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  protected void restoreTransientStepState(TransientState snapshot) {
    if (!(snapshot instanceof LevelControlTransientState)) {
      throw new IllegalArgumentException("Level control valve requires a level control transient snapshot");
    }
    super.restoreTransientStepState(snapshot);
    LevelControlTransientState state = (LevelControlTransientState) snapshot;
    levelSetpoint = state.levelSetpoint;
    measuredLevel = state.measuredLevel;
    controlAction = state.controlAction;
    controllerGain = state.controllerGain;
    controlError = state.controlError;
    autoMode = state.autoMode;
    failSafePosition = state.failSafePosition;
    lastControlStepId = state.lastControlStepId;
  }

  /** Serializable checkpoint for embedded level-control state. */
  public static final class LevelControlTransientState extends TransientState {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Level setpoint in percent. */
    private final double levelSetpoint;
    /** Measured level in percent. */
    private final double measuredLevel;
    /** Control action at capture. */
    private final ControlAction controlAction;
    /** Controller gain at capture. */
    private final double controllerGain;
    /** Level control error in percent. */
    private final double controlError;
    /** Automatic-mode state at capture. */
    private final boolean autoMode;
    /** Configured fail-safe opening percentage. */
    private final double failSafePosition;
    /** Last physical step that advanced control. */
    private final UUID lastControlStepId;

    /**
     * Captures the level-control state.
     *
     * @param source valve to capture
     */
    private LevelControlTransientState(LevelControlValve source) {
      super(source);
      levelSetpoint = source.levelSetpoint;
      measuredLevel = source.measuredLevel;
      controlAction = source.controlAction;
      controllerGain = source.controllerGain;
      controlError = source.controlError;
      autoMode = source.autoMode;
      failSafePosition = source.failSafePosition;
      lastControlStepId = source.lastControlStepId;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String toString() {
    return String.format(
        "%s [Level Control Valve] - Mode: %s, Action: %s, SP: %.1f%%, PV: %.1f%%, Error: %.1f%%, Opening: %.1f%%",
        getName(), autoMode ? "AUTO" : "MANUAL", controlAction, levelSetpoint, measuredLevel, controlError,
        getPercentValveOpening());
  }
}
