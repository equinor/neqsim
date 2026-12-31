package neqsim.process.equipment.compressor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.math3.analysis.solvers.LaguerreSolver;
import org.apache.commons.math3.complex.Complex;

/**
 * Operating envelope for compressor performance tracking.
 *
 * <p>
 * This class defines and tracks the safe operating region for a compressor including:
 * </p>
 * <ul>
 * <li>Surge line - minimum stable flow at each speed</li>
 * <li>Stonewall line - maximum flow (choked flow) at each speed</li>
 * <li>Speed limits - minimum and maximum operating speeds</li>
 * <li>Power limits - driver power constraints</li>
 * <li>Head limits - maximum and minimum head at each speed</li>
 * </ul>
 *
 * <p>
 * <strong>Envelope Definition</strong>
 * </p>
 * <p>
 * The operating envelope is typically defined by arrays of flow and head values at different speeds. The surge line
 * represents the minimum flow below which the compressor becomes unstable. The stonewall (choke) line represents the
 * maximum flow where the compressor can no longer increase flow regardless of head.
 * </p>
 *
 * <p>
 * <strong>Example Usage</strong>
 * </p>
 *
 * <pre>
 * OperatingEnvelope envelope = new OperatingEnvelope();
 * envelope.setSurgeLine(surgeFlows, surgeHeads, surgeSpeeds);
 * envelope.setStonewallLine(stonewallFlows, stonewallHeads, stonewallSpeeds);
 * envelope.setMinSpeed(7000);
 * envelope.setMaxSpeed(10500);
 *
 * boolean inEnvelope = envelope.isWithinEnvelope(currentFlow, currentHead, currentSpeed);
 * double surgeMargin = envelope.getSurgeMargin(currentFlow, currentHead, currentSpeed);
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class OperatingEnvelope implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Surge line flow points (m3/h). */
  private double[] surgeFlows;

  /** Surge line head points (kJ/kg). */
  private double[] surgeHeads;

  /** Surge line speed points (RPM). */
  private double[] surgeSpeeds;

  /** Stonewall line flow points (m3/h). */
  private double[] stonewallFlows;

  /** Stonewall line head points (kJ/kg). */
  private double[] stonewallHeads;

  /** Stonewall line speed points (RPM). */
  private double[] stonewallSpeeds;

  /** Minimum operating speed (RPM). */
  private double minSpeed = 7000.0;

  /** Maximum operating speed (RPM). */
  private double maxSpeed = 10500.0;

  /** Rated speed (RPM). */
  private double ratedSpeed = 10000.0;

  /** Maximum power (kW). */
  private double maxPower = Double.MAX_VALUE;

  /** Minimum power for stable operation (kW). */
  private double minPower = 0.0;

  /** Maximum head (kJ/kg). */
  private double maxHead = Double.MAX_VALUE;

  /** Maximum discharge temperature (Kelvin). */
  private double maxDischargeTemperature = 473.15;

  /** Use polynomial fit for surge line. */
  private boolean usePolynomialFit = false;

  /** Surge line polynomial coefficients (head = a0 + a1*Q + a2*Q^2 + ...). */
  private double[] surgePolynomialCoeffs;

  /** Stonewall polynomial coefficients. */
  private double[] stonewallPolynomialCoeffs;

  /**
   * Default constructor.
   */
  public OperatingEnvelope() {
  }

  /**
   * Constructor with speed limits.
   *
   * @param minSpeed minimum operating speed in RPM
   * @param maxSpeed maximum operating speed in RPM
   */
  public OperatingEnvelope(double minSpeed, double maxSpeed) {
    this.minSpeed = minSpeed;
    this.maxSpeed = maxSpeed;
  }

  /**
   * Sets the surge line from discrete points.
   *
   * @param flows flow values in m3/h
   * @param heads head values in kJ/kg
   * @param speeds speed values in RPM
   */
  public void setSurgeLine(double[] flows, double[] heads, double[] speeds) {
    validateTable(flows, heads, speeds);
    usePolynomialFit = false;
    this.surgeFlows = flows.clone();
    this.surgeHeads = heads.clone();
    this.surgeSpeeds = speeds.clone();
  }

  /**
   * Sets the surge line from a polynomial.
   *
   * <p>
   * Head at surge = a0 + a1*Q + a2*Q^2 + ...
   * </p>
   *
   * @param coefficients polynomial coefficients
   */
  public void setSurgeLinePolynomial(double[] coefficients) {
    this.surgePolynomialCoeffs = coefficients.clone();
    this.usePolynomialFit = true;
  }

  /**
   * Sets the stonewall line from discrete points.
   *
   * @param flows flow values in m3/h
   * @param heads head values in kJ/kg
   * @param speeds speed values in RPM
   */
  public void setStonewallLine(double[] flows, double[] heads, double[] speeds) {
    validateTable(flows, heads, speeds);
    stonewallPolynomialCoeffs = null;
    this.stonewallFlows = flows.clone();
    this.stonewallHeads = heads.clone();
    this.stonewallSpeeds = speeds.clone();
  }

  /**
   * Sets the stonewall line from a polynomial.
   *
   * @param coefficients polynomial coefficients
   */
  public void setStonewallLinePolynomial(double[] coefficients) {
    this.stonewallPolynomialCoeffs = coefficients.clone();
  }

  /**
   * Checks if an operating point is within the envelope.
   *
   * @param flow actual flow in m3/h
   * @param head actual head in kJ/kg
   * @param speed actual speed in RPM
   * @return true if within envelope
   */
  public boolean isWithinEnvelope(double flow, double head, double speed) {
    if (!Double.isFinite(flow) || !Double.isFinite(head) || !Double.isFinite(speed)) {
      return false;
    }
    // Check speed limits
    if (speed < minSpeed || speed > maxSpeed) {
      return false;
    }

    // Check surge (minimum flow at this head)
    double surgeFlow = getSurgeFlowAtHead(head, speed);
    if (flow < surgeFlow) {
      return false;
    }

    // Check stonewall (maximum flow at this head)
    double stonewallFlow = getStonewallFlowAtHead(head, speed);
    if (flow > stonewallFlow) {
      return false;
    }

    // Check head limit
    if (head > maxHead) {
      return false;
    }

    return true;
  }

  /**
   * Gets the surge margin for an operating point.
   *
   * <p>
   * Surge margin = (Q_actual - Q_surge) / Q_surge
   * </p>
   *
   * @param flow actual flow in m3/h
   * @param head actual head in kJ/kg
   * @param speed actual speed in RPM
   * @return surge margin as fraction (positive = safe, negative = in surge)
   */
  public double getSurgeMargin(double flow, double head, double speed) {
    double surgeFlow = getSurgeFlowAtHead(head, speed);
    if (surgeFlow <= 0) {
      return 1.0; // No surge data, assume safe
    }
    return (flow - surgeFlow) / surgeFlow;
  }

  /**
   * Gets the stonewall margin for an operating point.
   *
   * <p>
   * Stonewall margin = (Q_stonewall - Q_actual) / Q_stonewall
   * </p>
   *
   * @param flow actual flow in m3/h
   * @param head actual head in kJ/kg
   * @param speed actual speed in RPM
   * @return stonewall margin as fraction (positive = safe, negative = choked)
   */
  public double getStonewallMargin(double flow, double head, double speed) {
    double stonewallFlow = getStonewallFlowAtHead(head, speed);
    if (stonewallFlow <= 0) {
      return 1.0; // No stonewall data, assume safe
    }
    return (stonewallFlow - flow) / stonewallFlow;
  }

  /**
   * Gets the surge flow at a given head and speed.
   *
   * @param head polytropic head in kJ/kg
   * @param speed shaft speed in RPM
   * @return surge flow in m3/h
   */
  public double getSurgeFlowAtHead(double head, double speed) {
    if (usePolynomialFit && surgePolynomialCoeffs != null) {
      return invertHead(surgePolynomialCoeffs, head, speed);
    }

    if (surgeFlows == null || surgeFlows.length == 0) {
      return 0.0; // No surge data
    }

    // Scale to current speed (affinity laws: Q ~ N, H ~ N^2)
    double speedRatio = speed / ratedSpeed;
    double scaledHead = head / (speedRatio * speedRatio);
    if (!Double.isFinite(scaledHead) || !Double.isFinite(speedRatio) || speedRatio <= 0.0) {
      throw new IllegalArgumentException("Expected finite head and positive speed ratio");
    }

    // Interpolate from surge curve
    return interpolateFlow(scaledHead, surgeHeads, surgeFlows) * speedRatio;
  }

  /**
   * Gets the stonewall flow at a given head and speed.
   *
   * @param head polytropic head in kJ/kg
   * @param speed shaft speed in RPM
   * @return stonewall flow in m3/h
   */
  public double getStonewallFlowAtHead(double head, double speed) {
    if (stonewallPolynomialCoeffs != null) {
      return invertHead(stonewallPolynomialCoeffs, head, speed);
    }

    if (stonewallFlows == null || stonewallFlows.length == 0) {
      return Double.MAX_VALUE; // No stonewall data
    }

    // Scale to current speed
    double speedRatio = speed / ratedSpeed;
    double scaledHead = head / (speedRatio * speedRatio);
    if (!Double.isFinite(scaledHead) || !Double.isFinite(speedRatio) || speedRatio <= 0.0) {
      throw new IllegalArgumentException("Expected finite head and positive speed ratio");
    }

    return interpolateFlow(scaledHead, stonewallHeads, stonewallFlows) * speedRatio;
  }

  /**
   * Gets the distance to the nearest envelope boundary.
   *
   * @param flow actual flow in m3/h
   * @param head actual head in kJ/kg
   * @param speed actual speed in RPM
   * @return distance as fraction (positive = inside, negative = outside)
   */
  public double getDistanceToEnvelope(double flow, double head, double speed) {
    double surgeMargin = getSurgeMargin(flow, head, speed);
    double stonewallMargin = getStonewallMargin(flow, head, speed);
    double speedMargin = getSpeedMargin(speed);

    return Math.min(Math.min(surgeMargin, stonewallMargin), speedMargin);
  }

  /**
   * Gets the speed margin.
   *
   * @param speed actual speed in RPM
   * @return margin as fraction of operating range
   */
  public double getSpeedMargin(double speed) {
    double range = maxSpeed - minSpeed;
    if (range <= 0) {
      return 0.0;
    }

    if (speed < minSpeed) {
      return (speed - minSpeed) / range;
    }
    if (speed > maxSpeed) {
      return (maxSpeed - speed) / range;
    }

    // Distance to nearest limit
    double distToMin = speed - minSpeed;
    double distToMax = maxSpeed - speed;
    return Math.min(distToMin, distToMax) / range;
  }

  /**
   * Gets the limiting constraint at an operating point.
   *
   * @param flow actual flow in m3/h
   * @param head actual head in kJ/kg
   * @param speed actual speed in RPM
   * @return string describing the limiting constraint, or null if within envelope
   */
  public String getLimitingConstraint(double flow, double head, double speed) {
    List<String> violations = new ArrayList<String>();

    if (speed < minSpeed) {
      violations.add("Speed below minimum (" + minSpeed + " RPM)");
    }
    if (speed > maxSpeed) {
      violations.add("Speed above maximum (" + maxSpeed + " RPM)");
    }

    double surgeMargin = getSurgeMargin(flow, head, speed);
    if (surgeMargin < 0) {
      violations.add("Surge (margin: " + String.format("%.1f%%", surgeMargin * 100) + ")");
    }

    double stonewallMargin = getStonewallMargin(flow, head, speed);
    if (stonewallMargin < 0) {
      violations.add("Stonewall (margin: " + String.format("%.1f%%", stonewallMargin * 100) + ")");
    }

    if (violations.isEmpty()) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < violations.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(violations.get(i));
    }
    return sb.toString();
  }

  /**
   * Check that head defines a unique flow and that the points are usable in either order.
   *
   * @param flows actual flows
   * @param heads polytropic heads
   * @param speeds map speeds
   */
  private static void validateTable(double[] flows, double[] heads, double[] speeds) {
    if (flows.length != heads.length || heads.length != speeds.length) {
      throw new IllegalArgumentException("Flow, head and speed arrays must have equal lengths");
    }
    for (int i = 0; i < heads.length; i++) {
      if (!Double.isFinite(heads[i]) || !Double.isFinite(flows[i]) || flows[i] < 0.0) {
        throw new IllegalArgumentException("Expected finite head and nonnegative finite flow");
      }
      for (int j = 0; j < i; j++) {
        if (heads[j] == heads[i] && flows[j] != flows[i]) {
          throw new IllegalArgumentException("Conflicting flows at the same head");
        }
      }
    }
  }

  /**
   * Interpolate between the nearest heads, holding the nearest endpoint outside the supplied range.
   *
   * @param head requested rated-speed head
   * @param heads map heads
   * @param flows map flows
   * @return interpolated rated-speed flow
   */
  private static double interpolateFlow(double head, double[] heads, double[] flows) {
    int lower = -1;
    int upper = -1;
    for (int i = 0; i < heads.length; i++) {
      if (head == heads[i]) {
        return flows[i];
      }
      if (heads[i] < head && (lower < 0 || heads[i] > heads[lower])) {
        lower = i;
      }
      if (heads[i] > head && (upper < 0 || heads[i] < heads[upper])) {
        upper = i;
      }
    }
    if (lower < 0) {
      return flows[upper];
    }
    if (upper < 0) {
      return flows[lower];
    }
    double fraction = (head - heads[lower]) / (heads[upper] - heads[lower]);
    return flows[lower] + fraction * (flows[upper] - flows[lower]);
  }

  /**
   * Invert the rated-speed head curve. A multivalued curve requires an explicit physical branch.
   *
   * @param coefficients head polynomial coefficients in ascending powers of flow
   * @param head actual head
   * @param speed operating speed
   * @return unique nonnegative flow at the operating speed
   */
  private double invertHead(double[] coefficients, double head, double speed) {
    double ratio = speed / ratedSpeed;
    double target = head / (ratio * ratio);
    if (!Double.isFinite(target) || !Double.isFinite(ratio) || ratio <= 0 || coefficients.length < 2) {
      throw new IllegalArgumentException("Expected finite head, positive speed ratio and a nonconstant curve");
    }
    double[] equation = coefficients.clone();
    equation[0] -= target;
    int degree = equation.length - 1;
    while (degree > 0 && equation[degree] == 0.0) {
      degree--;
    }
    for (double coefficient : equation) {
      if (!Double.isFinite(coefficient) || degree == 0) {
        throw new IllegalArgumentException("Expected finite, nonconstant head polynomial");
      }
    }
    Complex[] roots = new LaguerreSolver(1e-12, 1e-12).solveAllComplex(equation, 1.0, 1000);
    double flow = Double.NaN;
    for (Complex root : roots) {
      double candidate = root.getReal();
      double tolerance = 1e-8 * Math.max(1.0, Math.abs(candidate));
      if (!Double.isFinite(candidate) || candidate < 0 || Math.abs(root.getImaginary()) > tolerance) {
        continue;
      }
      double residual = equation[degree];
      for (int i = degree - 1; i >= 0; i--) {
        residual = residual * candidate + equation[i];
      }
      if (!Double.isFinite(residual) || Math.abs(residual) > 1e-8 * Math.max(1.0, Math.abs(target))) {
        throw new IllegalArgumentException("Head polynomial inversion failed the residual check");
      }
      if (Double.isFinite(flow) && Math.abs(flow - candidate) > tolerance) {
        throw new IllegalArgumentException("Multiple admissible flows at this head. Supply the physical map branch");
      }
      flow = candidate;
    }
    if (!Double.isFinite(flow * ratio)) {
      throw new IllegalArgumentException("No finite nonnegative flow at this head");
    }
    return flow * ratio;
  }

  // Getters and setters

  /**
   * Gets the minimum speed.
   *
   * @return minimum speed in RPM
   */
  public double getMinSpeed() {
    return minSpeed;
  }

  /**
   * Sets the minimum speed.
   *
   * @param speed minimum speed in RPM
   */
  public void setMinSpeed(double speed) {
    this.minSpeed = speed;
  }

  /**
   * Gets the maximum speed.
   *
   * @return maximum speed in RPM
   */
  public double getMaxSpeed() {
    return maxSpeed;
  }

  /**
   * Sets the maximum speed.
   *
   * @param speed maximum speed in RPM
   */
  public void setMaxSpeed(double speed) {
    this.maxSpeed = speed;
  }

  /**
   * Gets the rated speed.
   *
   * @return rated speed in RPM
   */
  public double getRatedSpeed() {
    return ratedSpeed;
  }

  /**
   * Sets the rated speed.
   *
   * @param speed rated speed in RPM
   */
  public void setRatedSpeed(double speed) {
    this.ratedSpeed = speed;
  }

  /**
   * Gets the maximum power.
   *
   * @return max power in kW
   */
  public double getMaxPower() {
    return maxPower;
  }

  /**
   * Sets the maximum power.
   *
   * @param power max power in kW
   */
  public void setMaxPower(double power) {
    this.maxPower = power;
  }

  /**
   * Gets the minimum power.
   *
   * @return min power in kW
   */
  public double getMinPower() {
    return minPower;
  }

  /**
   * Sets the minimum power.
   *
   * @param power min power in kW
   */
  public void setMinPower(double power) {
    this.minPower = power;
  }

  /**
   * Gets the maximum head.
   *
   * @return max head in kJ/kg
   */
  public double getMaxHead() {
    return maxHead;
  }

  /**
   * Sets the maximum head.
   *
   * @param head max head in kJ/kg
   */
  public void setMaxHead(double head) {
    this.maxHead = head;
  }

  /**
   * Gets the maximum discharge temperature.
   *
   * @return max discharge temp in Kelvin
   */
  public double getMaxDischargeTemperature() {
    return maxDischargeTemperature;
  }

  /**
   * Sets the maximum discharge temperature.
   *
   * @param temp max discharge temp in Kelvin
   */
  public void setMaxDischargeTemperature(double temp) {
    this.maxDischargeTemperature = temp;
  }

  /**
   * Gets the surge flow array.
   *
   * @return surge flow array
   */
  public double[] getSurgeFlows() {
    return surgeFlows != null ? surgeFlows.clone() : null;
  }

  /**
   * Gets the surge head array.
   *
   * @return surge head array
   */
  public double[] getSurgeHeads() {
    return surgeHeads != null ? surgeHeads.clone() : null;
  }

  /**
   * Gets the stonewall flow array.
   *
   * @return stonewall flow array
   */
  public double[] getStonewallFlows() {
    return stonewallFlows != null ? stonewallFlows.clone() : null;
  }

  /**
   * Gets the stonewall head array.
   *
   * @return stonewall head array
   */
  public double[] getStonewallHeads() {
    return stonewallHeads != null ? stonewallHeads.clone() : null;
  }
}
