package neqsim.process.equipment.pump;

/**
 * PumpCurve class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class PumpCurve implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Flow points of the curve. */
  public double[] flow;
  /** Head values corresponding to the flow points. */
  public double[] head;
  /** Efficiency values corresponding to the flow points. */
  public double[] efficiency;
  /** Rotational speed of the curve. */
  public double speed = 1000.0;

  /**
   * Constructor for PumpCurve.
   */
  public PumpCurve() {
    flow = new double[] {453.2, 600.0, 750.0};
    head = new double[] {1000.0, 900.0, 800.0};
    efficiency = new double[] {78.0, 79.0, 78.0};
  }

  /**
   * Constructor for PumpCurve.
   *
   * @param speed a double
   * @param flow an array of type double
   * @param head an array of type double
   * @param efficiency an array of type double
   */
  public PumpCurve(double speed, double[] flow, double[] head, double[] efficiency) {
    this.speed = speed;
    this.flow = flow;
    this.head = head;
    this.efficiency = efficiency;
  }
}
