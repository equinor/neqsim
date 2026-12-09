package neqsim.process.equipment.pump;

import java.io.Serializable;
import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;

/**
 * A manufacturer's head, efficiency or shaft power, and optional NPSHr at one speed and fixed impeller diameter.
 * Polynomial coefficients are ordered from constant term upwards. Tables use linear interpolation. All curves use
 * actual inlet flow in m3/h. Out-of-range queries warn and use the nearest endpoint by default. Select
 * {@link #withHighFlowTangent()} to extend head above the maximum reference flow.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class PumpReferenceCurve implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(PumpReferenceCurve.class);
  final double referenceSpeed;
  final double minimumFlow;
  final double maximumFlow;
  private final double[] knots;
  private final double[] head;
  private final double[] efficiencyOrPower;
  private final double[] npsh;
  private final double powerTestDensity;
  final boolean highFlowTangent;

  /**
   * Configure a reference-speed polynomial. Supply exactly one efficiency or power curve.
   *
   * @param speed reference rpm
   * @param minFlow minimum valid reference flow in m3/h
   * @param maxFlow maximum valid reference flow in m3/h
   * @param head head coefficients in the configured chart unit
   * @param efficiency efficiency coefficients in percent, or null for power input
   * @param power shaft power coefficients in watts, or null for efficiency input
   * @param density test liquid density in kg/m3, required only for power input
   * @param npsh required NPSH coefficients in metres, or null
   * @return a reference curve that owns a copy of the inputs
   */
  public static PumpReferenceCurve polynomial(double speed, double minFlow, double maxFlow, double[] head,
      double[] efficiency, double[] power, double density, double[] npsh) {
    return new PumpReferenceCurve(speed, minFlow, maxFlow, null, head, efficiency, power, density, npsh);
  }

  /**
   * Configure one tabulated speed line. Supply exactly one efficiency or power curve.
   *
   * @param speed reference rpm
   * @param flow strictly increasing reference flows in m3/h
   * @param head head at each flow in the configured chart unit
   * @param efficiency efficiencies in percent, or null for power input
   * @param power shaft powers in watts, or null for efficiency input
   * @param density test liquid density in kg/m3, required only for power input
   * @param npsh required NPSH in metres, or null
   * @return a piecewise linear reference curve
   */
  public static PumpReferenceCurve table(double speed, double[] flow, double[] head, double[] efficiency,
      double[] power, double density, double[] npsh) {
    if (flow == null || flow.length < 2) {
      throw new IllegalArgumentException("A reference table needs at least two flow points");
    }
    for (int i = 1; i < flow.length; i++) {
      if (!(flow[i] > flow[i - 1])) {
        throw new IllegalArgumentException("Reference flow must be strictly increasing");
      }
    }
    return new PumpReferenceCurve(speed, flow[0], flow[flow.length - 1], flow, head, efficiency, power, density, npsh);
  }

  /**
   * Store and validate the performance series.
   *
   * @param speed reference rpm
   * @param minFlow lower curve bound in m3/h
   * @param maxFlow upper curve bound in m3/h
   * @param flow flow knots, or null for polynomial data
   * @param head chart head series
   * @param efficiency efficiency series, or null for power
   * @param power shaft power series in watts, or null for efficiency
   * @param density power test density in kg/m3
   * @param npsh optional NPSHr series in metres
   */
  private PumpReferenceCurve(double speed, double minFlow, double maxFlow, double[] flow, double[] head,
      double[] efficiency, double[] power, double density, double[] npsh) {
    if (!Double.isFinite(speed) || speed <= 0 || !Double.isFinite(minFlow) || !Double.isFinite(maxFlow) || minFlow < 0
        || maxFlow <= minFlow) {
      throw new IllegalArgumentException("A positive reference speed and a finite increasing flow range are required");
    }
    if ((efficiency == null) == (power == null)) {
      throw new IllegalArgumentException("Supply exactly one efficiency or shaft power curve");
    }
    if (power != null && (!Double.isFinite(density) || density <= 0)) {
      throw new IllegalArgumentException("A shaft power curve requires positive test density in kg/m3");
    }
    highFlowTangent = false;
    referenceSpeed = speed;
    minimumFlow = minFlow;
    maximumFlow = maxFlow;
    knots = flow == null ? null : flow.clone();
    this.head = copySeries(head);
    efficiencyOrPower = copySeries(power == null ? efficiency : power);
    this.npsh = npsh == null ? null : copySeries(npsh);
    powerTestDensity = power == null ? 0.0 : density;
  }

  /**
   * Return a curve using the high-flow endpoint tangent for head beyond the measured range. Efficiency, shaft power and
   * NPSHr retain their endpoint values at reference speed.
   *
   * @return curve with high-flow head extrapolation enabled
   */
  public PumpReferenceCurve withHighFlowTangent() {
    return new PumpReferenceCurve(this);
  }

  /**
   * Share immutable vendor data while selecting tangent extrapolation.
   *
   * @param source original curve
   */
  private PumpReferenceCurve(PumpReferenceCurve source) {
    referenceSpeed = source.referenceSpeed;
    minimumFlow = source.minimumFlow;
    maximumFlow = source.maximumFlow;
    knots = source.knots;
    head = source.head;
    efficiencyOrPower = source.efficiencyOrPower;
    npsh = source.npsh;
    powerTestDensity = source.powerTestDensity;
    highFlowTangent = true;
  }

  /**
   * Evaluate reference-speed head at the equivalent reference flow.
   *
   * @param flow actual flow in m3/h
   * @param speed operating rpm
   * @return head before affinity scaling
   */
  double operatingHead(double flow, double speed) {
    double endpoint = referenceFlow(flow, speed);
    double equivalent = flow / (speed / referenceSpeed);
    double result = head(endpoint);
    if (highFlowTangent && equivalent > maximumFlow) {
      double slope = 0.0;
      if (knots == null) {
        for (int i = head.length - 1; i > 0; i--) {
          slope = slope * maximumFlow + i * head[i];
        }
      } else {
        int last = knots.length - 1;
        slope = (head[last] - head[last - 1]) / (knots[last] - knots[last - 1]);
      }
      result += slope * (equivalent - maximumFlow);
    }
    return result;
  }

  /**
   * Validate one series against the chosen curve representation and take ownership of a copy.
   *
   * @param series values or ascending-order coefficients
   * @return independent copy
   */
  private double[] copySeries(double[] series) {
    if (series == null || series.length == 0 || (knots != null && series.length != knots.length)) {
      throw new IllegalArgumentException("Empty series or table length different from flow");
    }
    for (double value : series) {
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException("Reference curve values must be finite");
      }
    }
    return series.clone();
  }

  /**
   * Find the bounded equivalent flow at the reference speed.
   *
   * @param flow actual flow in m3/h
   * @param speed operating rpm
   * @return equivalent reference flow in m3/h
   */
  double referenceFlow(double flow, double speed) {
    if (!Double.isFinite(flow) || !Double.isFinite(speed) || speed <= 0) {
      throw new IllegalArgumentException("A finite flow and positive operating speed are required");
    }
    double equivalent = flow / (speed / referenceSpeed);
    if (equivalent < minimumFlow || equivalent > maximumFlow) {
      logger.warn("Reference flow {} m3/h outside vendor range [{}, {}]", equivalent, minimumFlow, maximumFlow);
      return Math.max(minimumFlow, Math.min(maximumFlow, equivalent));
    }
    return equivalent;
  }

  /**
   * Evaluate a series at a bounded reference flow.
   *
   * @param series coefficients or values at the knots
   * @param flow reference flow in m3/h
   * @return interpolated or polynomial value
   */
  private double value(double[] series, double flow) {
    if (knots == null) {
      double result = series[series.length - 1];
      for (int i = series.length - 2; i >= 0; i--) {
        result = result * flow + series[i];
      }
      return result;
    }
    int index = Arrays.binarySearch(knots, flow);
    if (index >= 0) {
      return series[index];
    }
    int upper = -index - 1;
    int lower = upper - 1;
    double fraction = (flow - knots[lower]) / (knots[upper] - knots[lower]);
    return series[lower] + fraction * (series[upper] - series[lower]);
  }

  /**
   * Evaluate head at the reference speed.
   *
   * @param flow bounded reference flow in m3/h
   * @return reference head in chart units
   */
  double head(double flow) {
    return value(head, flow);
  }

  /**
   * Evaluate efficiency at the reference speed, deriving it from hydraulic and shaft power for a power curve.
   *
   * @param flow bounded reference flow in m3/h
   * @param headUnit unit of the stored head series
   * @return efficiency in percent
   */
  double efficiency(double flow, String headUnit) {
    double rated = value(efficiencyOrPower, flow);
    if (powerTestDensity == 0.0) {
      return rated;
    }
    if (!Double.isFinite(rated) || rated <= 0.0) {
      throw new IllegalArgumentException("Non-positive vendor shaft power at reference flow " + flow);
    }
    double headToEnergy = "meter".equals(headUnit) ? ThermodynamicConstantsInterface.gravity : 1000.0;
    return 100.0 * flow / 3600.0 * powerTestDensity * head(flow) * headToEnergy / rated;
  }

  /**
   * Evaluate the vendor shaft power at the actual flow, speed and density for the same impeller.
   *
   * @param flow actual flow in m3/h
   * @param speed operating rpm
   * @param density pumping liquid density in kg/m3
   * @return shaft power in W, or NaN if the supplied series describes efficiency
   */
  public double getShaftPower(double flow, double speed, double density) {
    if (powerTestDensity == 0.0) {
      return Double.NaN;
    }
    if (!Double.isFinite(density) || density <= 0) {
      throw new IllegalArgumentException("Operating liquid density must be positive");
    }
    double ratio = speed / referenceSpeed;
    double power = value(efficiencyOrPower, referenceFlow(flow, speed)) * ratio * ratio * ratio * density
        / powerTestDensity;
    if (!Double.isFinite(power) || power <= 0.0) {
      throw new IllegalArgumentException("Invalid vendor shaft power at operating flow " + flow);
    }
    return power;
  }

  /**
   * Check availability of NPSHr data.
   *
   * @return true if an NPSHr series was supplied
   */
  boolean hasNpsh() {
    return npsh != null;
  }

  /**
   * Evaluate NPSHr at the reference speed.
   *
   * @param flow bounded reference flow in m3/h
   * @return NPSHr in metres
   */
  double npsh(double flow) {
    double required = value(npsh, flow);
    if (!Double.isFinite(required) || required < 0.0) {
      throw new IllegalArgumentException("Invalid vendor NPSHr at reference flow " + flow);
    }
    return required;
  }

  /**
   * Select reference flow points for displaying the supplied data.
   *
   * @return a copy of the knots or 51 samples across the polynomial domain
   */
  double[] displayFlows() {
    if (knots != null) {
      return knots.clone();
    }
    double[] samples = new double[51];
    for (int i = 0; i < samples.length; i++) {
      samples[i] = minimumFlow + (maximumFlow - minimumFlow) * (i / 50.0);
    }
    samples[samples.length - 1] = maximumFlow;
    return samples;
  }
}
