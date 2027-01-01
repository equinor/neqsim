package neqsim.process.ml.controllers;

/**
 * Bang-bang (on-off) controller with hysteresis.
 *
 * <p>
 * Simple threshold-based control with deadband to prevent oscillation.
 *
 * @author ESOL
 * @version 1.0
 */
public class BangBangController implements Controller {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Controller name. */
  private final String name;

  /** Index of the controlled variable in each observation vector. */
  private final int valueIndex;

  /** Target value for the controlled variable. */
  private final double setpoint;

  /** Half-width of the hysteresis interval around the setpoint. */
  private final double deadband;

  /** Action selected when the controlled value is below the hysteresis interval. */
  private final double lowAction;

  /** Action selected when the controlled value is above the hysteresis interval. */
  private final double highAction;

  /** Most recently selected action, retained while the value remains in the deadband. */
  private double currentAction;

  /**
   * Create bang-bang controller.
   *
   * @param name controller name
   * @param valueIndex index of controlled variable in observation
   * @param setpoint target setpoint
   * @param deadband hysteresis band (±deadband around setpoint)
   * @param lowAction action when below setpoint
   * @param highAction action when above setpoint
   */
  public BangBangController(String name, int valueIndex, double setpoint, double deadband, double lowAction,
      double highAction) {
    this.name = name;
    this.valueIndex = valueIndex;
    this.setpoint = setpoint;
    this.deadband = deadband;
    this.lowAction = lowAction;
    this.highAction = highAction;
    this.currentAction = (lowAction + highAction) / 2.0;
  }

  /**
   * Selects an action from the current observation while preserving hysteresis state.
   *
   * @param observation current controlled-variable observations
   * @return one-element array containing the selected action
   */
  @Override
  public double[] computeAction(double[] observation) {
    double value = observation[valueIndex];

    if (value < setpoint - deadband) {
      currentAction = lowAction;
    } else if (value > setpoint + deadband) {
      currentAction = highAction;
    }
    // Within deadband: maintain previous action

    return new double[] {currentAction};
  }

  /**
   * Resets the retained action to the midpoint of the low and high actions.
   */
  @Override
  public void reset() {
    currentAction = (lowAction + highAction) / 2.0;
  }

  /**
   * Returns the controller name.
   *
   * @return controller name
   */
  @Override
  public String getName() {
    return name;
  }
}
