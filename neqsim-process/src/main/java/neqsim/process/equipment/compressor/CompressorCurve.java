package neqsim.process.equipment.compressor;

import java.util.Arrays;
import java.util.Objects;

/**
 * CompressorCurve class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class CompressorCurve implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Flow coordinates for the compressor curve. */
  public double[] flow;

  /** Flow coordinates for the polytropic-efficiency curve. */
  public double[] flowPolytropicEfficiency;

  /** Head coordinates for the compressor curve. */
  public double[] head;

  /** Polytropic-efficiency values corresponding to the curve coordinates. */
  public double[] polytropicEfficiency;

  /** Compressor speed associated with the curve. */
  public double speed = 1000.0;

  /**
   * Constructor for CompressorCurve.
   */
  public CompressorCurve() {
    flow = new double[] {453.2, 600.0, 750.0};
    flowPolytropicEfficiency = Arrays.copyOf(flow, flow.length);
    head = new double[] {1000.0, 900.0, 800.0};
    polytropicEfficiency = new double[] {78.0, 79.0, 78.0};
  }

  /**
   * Constructor for CompressorCurve.
   *
   * @param speed a double
   * @param flow an array of type double
   * @param head an array of type double
   * @param polytropicEfficiency an array of type double
   */
  public CompressorCurve(double speed, double[] flow, double[] head, double[] polytropicEfficiency) {
    this.speed = speed;
    this.flow = flow;
    flowPolytropicEfficiency = Arrays.copyOf(flow, flow.length);
    this.head = head;
    this.polytropicEfficiency = polytropicEfficiency;
  }

  /**
   * Constructor for CompressorCurve.
   *
   * @param speed a double
   * @param flow an array of type double
   * @param head an array of type double
   * @param flowPolytropicEfficiency an array of type double
   * @param polytropicEfficiency an array of type double
   */
  public CompressorCurve(double speed, double[] flow, double[] head, double[] flowPolytropicEfficiency,
      double[] polytropicEfficiency) {
    this.speed = speed;
    this.flow = flow;
    this.flowPolytropicEfficiency = flowPolytropicEfficiency;
    this.head = head;
    this.polytropicEfficiency = polytropicEfficiency;
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    final int prime = 31;
    int result = 1;
    result = prime * result + Arrays.hashCode(flow);
    result = prime * result + Arrays.hashCode(head);
    result = prime * result + Arrays.hashCode(polytropicEfficiency);
    result = prime * result + Arrays.hashCode(flowPolytropicEfficiency);
    result = prime * result + Objects.hash(speed);
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null) {
      return false;
    }
    if (getClass() != obj.getClass()) {
      return false;
    }
    CompressorCurve other = (CompressorCurve) obj;
    return Arrays.equals(flow, other.flow) && Arrays.equals(head, other.head)
        && Arrays.equals(flowPolytropicEfficiency, other.flowPolytropicEfficiency)
        && Arrays.equals(polytropicEfficiency, other.polytropicEfficiency)
        && Double.doubleToLongBits(speed) == Double.doubleToLongBits(other.speed);
  }
}
