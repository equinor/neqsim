package neqsim.process.equipment.flare.network;

import java.io.Serializable;

/**
 * A node of a flare network that needs more than the default treatment: a tee, a knock-out drum or the flare tip.
 *
 * <p>
 * Nodes that are not declared are connectors between two pipes; a difference in diameter is treated as a sudden
 * enlargement or contraction. Every node where three pipes meet must be declared as a tee, and the node where the gas
 * leaves the network must be declared as the tip.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareNetworkNode implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Kind of node. */
  public enum NodeType {
    /** Two pipes joined, with a sudden size change if the diameters differ. */
    CONNECTOR,
    /** Three pipes joined. */
    TEE,
    /** Knock-out drum: inlet pipes expand into the vapour space and one outlet pipe leaves it. */
    KNOCK_OUT_DRUM,
    /** Flare tip or other outlet to atmosphere. */
    TIP
  }

  /** Method for the pressure change across a tee. */
  public enum TeeMethod {
    /** Gardel (1957) loss coefficients from flow ratio, area ratio and branch angle; total-pressure basis. */
    GARDEL,
    /** Constant static-pressure loss coefficients on the dynamic pressure in the common leg (API RP 521 values). */
    SIMPLE,
    /** The three legs have the same static pressure at the tee. */
    EQUAL_STATIC_PRESSURE,
    /** Each inflowing leg sees only a sudden size change to the outflowing leg. */
    SIZE_CHANGE,
    /** Loss coefficients given by the user for the run and the branch; total-pressure basis. */
    USER
  }

  private final String name;
  private final NodeType type;
  private TeeMethod teeMethod = TeeMethod.GARDEL;
  private String branchPipe;
  private String angleRunPipe;
  private double angleDeg = 90.0;
  private double filletRatio;
  private double runCoefficient = Double.NaN;
  private double branchCoefficient = Double.NaN;
  private double vapourAreaM2 = Double.NaN;
  private double[] tipMassFlowKgPerH = new double[0];
  private double[] tipPressureDropBar = new double[0];
  private double tipReferenceTemperatureK = Double.NaN;
  private double tipLossCoefficient;
  private double tipExitDiameterM = Double.NaN;
  private double tipExitMachLimit = Double.NaN;

  /**
   * Creates a node.
   *
   * @param name node name, as used in the pipes
   * @param type kind of node
   * @throws IllegalArgumentException if the name is empty or the type is null
   */
  private FlareNetworkNode(String name, NodeType type) {
    if (name == null || name.trim().isEmpty() || type == null) {
      throw new IllegalArgumentException("node name must not be empty and type must not be null");
    }
    this.name = name;
    this.type = type;
  }

  /**
   * Creates a tee with the Gardel loss method.
   *
   * @param name node name
   * @param branchPipe name of the pipe connected to the branch of the tee, or null if the branch is a dead leg that is
   * not part of the network
   * @param angleDeg angle between the branch and the run, degrees (90 for a straight tee)
   * @return tee node
   * @throws IllegalArgumentException if the angle is not between 0 and 180 degrees (exclusive)
   */
  public static FlareNetworkNode tee(String name, String branchPipe, double angleDeg) {
    if (!(angleDeg > 0.0) || !(angleDeg < 180.0)) {
      throw new IllegalArgumentException("tee " + name + ": angle must be between 0 and 180 degrees");
    }
    FlareNetworkNode node = new FlareNetworkNode(name, NodeType.TEE);
    node.branchPipe = branchPipe;
    node.angleDeg = angleDeg;
    return node;
  }

  /**
   * Creates a horizontal knock-out drum. The flow area of the drum is the cross-section above the liquid.
   *
   * @param name node name
   * @param diameterM inside diameter of the drum, m
   * @param liquidLevelM liquid level above the bottom of the drum, m
   * @return drum node
   * @throws IllegalArgumentException if the diameter is not positive or the level is outside the drum
   */
  public static FlareNetworkNode horizontalKnockOutDrum(String name, double diameterM, double liquidLevelM) {
    if (!(diameterM > 0.0) || !(liquidLevelM >= 0.0) || !(liquidLevelM < diameterM)) {
      throw new IllegalArgumentException("drum " + name + ": need diameter > 0 and 0 <= level < diameter");
    }
    double r = 0.5 * diameterM;
    double liquid = r * r * Math.acos((r - liquidLevelM) / r)
        - (r - liquidLevelM) * Math.sqrt(Math.max(2.0 * r * liquidLevelM - liquidLevelM * liquidLevelM, 0.0));
    FlareNetworkNode node = new FlareNetworkNode(name, NodeType.KNOCK_OUT_DRUM);
    node.vapourAreaM2 = Math.PI * r * r - liquid;
    return node;
  }

  /**
   * Creates a vertical knock-out drum. The flow area of the drum is its full cross-section.
   *
   * @param name node name
   * @param diameterM inside diameter of the drum, m
   * @return drum node
   * @throws IllegalArgumentException if the diameter is not positive
   */
  public static FlareNetworkNode verticalKnockOutDrum(String name, double diameterM) {
    if (!(diameterM > 0.0)) {
      throw new IllegalArgumentException("drum " + name + ": diameter must be positive");
    }
    FlareNetworkNode node = new FlareNetworkNode(name, NodeType.KNOCK_OUT_DRUM);
    node.vapourAreaM2 = 0.25 * Math.PI * diameterM * diameterM;
    return node;
  }

  /**
   * Creates a tip that is an open pipe end: the static pressure at the end of the connected pipe is the atmospheric
   * pressure, or the sonic pressure if the flow is choked.
   *
   * @param name node name
   * @return tip node
   */
  public static FlareNetworkNode tip(String name) {
    return new FlareNetworkNode(name, NodeType.TIP);
  }

  /**
   * Creates a tip with a loss coefficient: the static pressure at the end of the connected pipe is the atmospheric
   * pressure plus K &rho;v<sup>2</sup>/2 of the pipe.
   *
   * @param name node name
   * @param lossCoefficient loss coefficient K on the dynamic pressure at the end of the connected pipe
   * @return tip node
   * @throws IllegalArgumentException if the coefficient is negative
   */
  public static FlareNetworkNode tip(String name, double lossCoefficient) {
    if (!(lossCoefficient >= 0.0)) {
      throw new IllegalArgumentException("tip " + name + ": loss coefficient must be non-negative");
    }
    FlareNetworkNode node = new FlareNetworkNode(name, NodeType.TIP);
    node.tipLossCoefficient = lossCoefficient;
    return node;
  }

  /**
   * Creates a tip with a vendor pressure-drop curve. The pressure drop read from the curve is scaled with the absolute
   * gas temperature divided by the reference temperature of the curve.
   *
   * @param name node name
   * @param massFlowKgPerH mass flows of the curve in increasing order, kg/h
   * @param pressureDropBar pressure drop at each mass flow, bar
   * @param referenceTemperatureK gas temperature the curve is given for, K
   * @return tip node
   * @throws IllegalArgumentException if the arrays are shorter than two points, differ in length, are not increasing in
   * mass flow, or the temperature is not positive
   */
  public static FlareNetworkNode tip(String name, double[] massFlowKgPerH, double[] pressureDropBar,
      double referenceTemperatureK) {
    if (massFlowKgPerH == null || pressureDropBar == null || massFlowKgPerH.length != pressureDropBar.length
        || massFlowKgPerH.length < 2 || !(referenceTemperatureK > 0.0)) {
      throw new IllegalArgumentException(
          "tip " + name + ": need two or more curve points of equal count and a positive temperature");
    }
    for (int i = 1; i < massFlowKgPerH.length; i++) {
      if (!(massFlowKgPerH[i] > massFlowKgPerH[i - 1])) {
        throw new IllegalArgumentException("tip " + name + ": curve mass flows must increase");
      }
    }
    FlareNetworkNode node = new FlareNetworkNode(name, NodeType.TIP);
    node.tipMassFlowKgPerH = massFlowKgPerH.clone();
    node.tipPressureDropBar = pressureDropBar.clone();
    node.tipReferenceTemperatureK = referenceTemperatureK;
    return node;
  }

  /**
   * Sets the loss method of a tee.
   *
   * @param method loss method
   * @return this node
   * @throws IllegalArgumentException if the method is null
   * @throws IllegalStateException if the node is not a tee
   */
  public FlareNetworkNode setTeeMethod(TeeMethod method) {
    requireTee();
    if (method == null) {
      throw new IllegalArgumentException("tee " + name + ": method must not be null");
    }
    this.teeMethod = method;
    return this;
  }

  /**
   * Selects user loss coefficients for a tee. The total pressure of an upstream leg is the total pressure of the
   * downstream leg plus the coefficient times the dynamic pressure in the common leg (the leg carrying the whole flow).
   *
   * @param runCoefficient coefficient for flow between the two run legs
   * @param branchCoefficient coefficient for flow into or out of the branch
   * @return this node
   * @throws IllegalStateException if the node is not a tee
   */
  public FlareNetworkNode setUserCoefficients(double runCoefficient, double branchCoefficient) {
    requireTee();
    this.teeMethod = TeeMethod.USER;
    this.runCoefficient = runCoefficient;
    this.branchCoefficient = branchCoefficient;
    return this;
  }

  /**
   * Names the run pipe that the branch angle is measured against, for a tee with a branch that is not at 90 degrees.
   * Flow between the branch and this pipe turns by 180 degrees minus the angle; flow between the branch and the other
   * run pipe turns by the angle.
   *
   * @param angleRunPipe name of the run pipe that makes the given angle with the branch
   * @return this node
   * @throws IllegalStateException if the node is not a tee
   */
  public FlareNetworkNode setAngleRunPipe(String angleRunPipe) {
    requireTee();
    this.angleRunPipe = angleRunPipe;
    return this;
  }

  /**
   * Sets the fillet radius of the branch connection for the Gardel method.
   *
   * @param filletRatio fillet radius divided by the branch pipe radius (0 for a sharp edge)
   * @return this node
   * @throws IllegalArgumentException if the ratio is negative
   * @throws IllegalStateException if the node is not a tee
   */
  public FlareNetworkNode setFilletRatio(double filletRatio) {
    requireTee();
    if (!(filletRatio >= 0.0)) {
      throw new IllegalArgumentException("tee " + name + ": fillet ratio must be non-negative");
    }
    this.filletRatio = filletRatio;
    return this;
  }

  /**
   * Sets the inside diameter of the exit of a tip. With it the network calculates the pressure and the Mach number of
   * the gas leaving the tip ({@link FlareHeaderNetwork#getTipExitPressure()},
   * {@link FlareHeaderNetwork#getTipExitMach()}), which are not those of the stack below the tip.
   *
   * <p>
   * An exit that is narrower than the stack raises the pressure in the stack: the gas accelerates to the exit in a
   * loss-free nozzle, and a loss coefficient of the tip is added to that. A tip with a vendor curve keeps the pressure
   * of the curve; the network warns if the curve gives less than a sonic exit of this diameter needs.
   * </p>
   *
   * @param diameterM inside diameter of the tip exit, m
   * @return this node
   * @throws IllegalArgumentException if the diameter is not positive
   * @throws IllegalStateException if the node is not a tip
   */
  public FlareNetworkNode setExitDiameter(double diameterM) {
    requireTip();
    if (!(diameterM > 0.0)) {
      throw new IllegalArgumentException("tip " + name + ": exit diameter must be positive");
    }
    this.tipExitDiameterM = diameterM;
    return this;
  }

  /**
   * Sets the highest Mach number allowed at the exit of a tip. It needs {@link #setExitDiameter(double)}.
   *
   * @param machLimit Mach number limit, or NaN for no limit
   * @return this node
   * @throws IllegalArgumentException if the limit is zero or negative
   * @throws IllegalStateException if the node is not a tip
   */
  public FlareNetworkNode setExitMachLimit(double machLimit) {
    requireTip();
    if (machLimit <= 0.0) {
      throw new IllegalArgumentException("tip " + name + ": Mach limit must be positive");
    }
    this.tipExitMachLimit = machLimit;
    return this;
  }

  /**
   * Checks that the node is a tip.
   *
   * @throws IllegalStateException if the node is not a tip
   */
  private void requireTip() {
    if (type != NodeType.TIP) {
      throw new IllegalStateException("node " + name + " is not a tip");
    }
  }

  /**
   * Checks that the node is a tee.
   *
   * @throws IllegalStateException if the node is not a tee
   */
  private void requireTee() {
    if (type != NodeType.TEE) {
      throw new IllegalStateException("node " + name + " is not a tee");
    }
  }

  /**
   * Tells whether the pressure drop of the tip comes from a vendor curve.
   *
   * @return true if the tip has a curve
   */
  boolean hasPressureDropCurve() {
    return tipMassFlowKgPerH.length > 0;
  }

  /**
   * Pressure drop of the tip from its curve.
   *
   * @param massFlowKgPerS mass flow through the tip, kg/s
   * @param temperatureK gas temperature at the tip, K
   * @return pressure drop, Pa, or NaN if the tip has no curve
   */
  double tipCurvePressureDrop(double massFlowKgPerS, double temperatureK) {
    int n = tipMassFlowKgPerH.length;
    if (n == 0) {
      return Double.NaN;
    }
    double w = massFlowKgPerS * 3600.0;
    int i = 1;
    while (i < n - 1 && tipMassFlowKgPerH[i] < w) {
      i++;
    }
    double f = (w - tipMassFlowKgPerH[i - 1]) / (tipMassFlowKgPerH[i] - tipMassFlowKgPerH[i - 1]);
    double bar = tipPressureDropBar[i - 1] + f * (tipPressureDropBar[i] - tipPressureDropBar[i - 1]);
    return Math.max(bar, 0.0) * 1.0e5 * temperatureK / tipReferenceTemperatureK;
  }

  /**
   * Returns the node name.
   *
   * @return name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns the kind of node.
   *
   * @return node type
   */
  public NodeType getType() {
    return type;
  }

  /**
   * Returns the loss method of a tee.
   *
   * @return tee method
   */
  public TeeMethod getTeeMethod() {
    return teeMethod;
  }

  /**
   * Returns the name of the pipe on the branch of a tee.
   *
   * @return pipe name, or null
   */
  public String getBranchPipe() {
    return branchPipe;
  }

  /**
   * Returns the name of the run pipe the branch angle is measured against.
   *
   * @return pipe name, or null
   */
  public String getAngleRunPipe() {
    return angleRunPipe;
  }

  /**
   * Returns the branch angle of a tee.
   *
   * @return angle, degrees
   */
  public double getAngle() {
    return angleDeg;
  }

  /**
   * Returns the fillet ratio of a tee.
   *
   * @return fillet radius divided by the branch pipe radius
   */
  public double getFilletRatio() {
    return filletRatio;
  }

  /**
   * Returns the user loss coefficient for flow between the run legs of a tee.
   *
   * @return coefficient, or NaN if not set
   */
  public double getRunCoefficient() {
    return runCoefficient;
  }

  /**
   * Returns the user loss coefficient for flow into or out of the branch of a tee.
   *
   * @return coefficient, or NaN if not set
   */
  public double getBranchCoefficient() {
    return branchCoefficient;
  }

  /**
   * Returns the flow area of the vapour space of a knock-out drum.
   *
   * @return area, m2, or NaN for other nodes
   */
  public double getVapourArea() {
    return vapourAreaM2;
  }

  /**
   * Returns the loss coefficient of a tip.
   *
   * @return loss coefficient on the dynamic pressure of the connected pipe
   */
  public double getTipLossCoefficient() {
    return tipLossCoefficient;
  }

  /**
   * Returns the flow area of the exit of a tip.
   *
   * @return area, m2, or NaN if no exit diameter has been set
   */
  double getExitArea() {
    return 0.25 * Math.PI * tipExitDiameterM * tipExitDiameterM;
  }

  /**
   * Returns the inside diameter of the exit of a tip.
   *
   * @return diameter, m, or NaN if not set
   */
  public double getExitDiameter() {
    return tipExitDiameterM;
  }

  /**
   * Returns the highest Mach number allowed at the exit of a tip.
   *
   * @return Mach number limit, or NaN if not set
   */
  public double getExitMachLimit() {
    return tipExitMachLimit;
  }

  /**
   * Captures the tee and tip settings that can be changed, for a transient step checkpoint.
   *
   * @return checkpoint: method, pipe names and numbers
   */
  Object[] captureState() {
    return new Object[] {teeMethod, branchPipe, angleRunPipe,
        new double[] {angleDeg, filletRatio, runCoefficient, branchCoefficient, tipExitDiameterM, tipExitMachLimit}};
  }

  /**
   * Restores a checkpoint made by {@link #captureState()}.
   *
   * @param state checkpoint
   */
  void restoreState(Object[] state) {
    double[] v = (double[]) state[3];
    teeMethod = (TeeMethod) state[0];
    branchPipe = (String) state[1];
    angleRunPipe = (String) state[2];
    angleDeg = v[0];
    filletRatio = v[1];
    runCoefficient = v[2];
    branchCoefficient = v[3];
    tipExitDiameterM = v[4];
    tipExitMachLimit = v[5];
  }
}
