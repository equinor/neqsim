package neqsim.process.controllerdevice;

import java.io.Serializable;

/**
 * Event log entry capturing controller state at a particular simulation time. Each entry stores the measurement,
 * set-point, error and controller response enabling post-run performance analysis.
 *
 * @author esol
 * @version 1.0
 */
public class ControllerEvent implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** Simulation time when the event was recorded. */
  private final double time;

  /** Measured process value at the event time. */
  private final double measuredValue;

  /** Active controller set point at the event time. */
  private final double setPoint;

  /** Controller error at the event time. */
  private final double error;

  /** Controller response recorded for the event. */
  private final double response;

  /**
   * Create a new event log entry.
   *
   * @param time simulation time of the event
   * @param measuredValue current transmitter measurement
   * @param setPoint active controller set-point
   * @param error controller error at this time
   * @param response controller output signal
   */
  public ControllerEvent(double time, double measuredValue, double setPoint, double error, double response) {
    this.time = time;
    this.measuredValue = measuredValue;
    this.setPoint = setPoint;
    this.error = error;
    this.response = response;
  }

  /**
   * Getter for the field <code>time</code>.
   *
   * @return simulation time of the event
   */
  public double getTime() {
    return time;
  }

  /**
   * Getter for the field <code>measuredValue</code>.
   *
   * @return measured process value
   */
  public double getMeasuredValue() {
    return measuredValue;
  }

  /**
   * Getter for the field <code>setPoint</code>.
   *
   * @return controller set-point
   */
  public double getSetPoint() {
    return setPoint;
  }

  /**
   * Getter for the field <code>error</code>.
   *
   * @return control error
   */
  public double getError() {
    return error;
  }

  /**
   * Getter for the field <code>response</code>.
   *
   * @return controller output
   */
  public double getResponse() {
    return response;
  }
}
