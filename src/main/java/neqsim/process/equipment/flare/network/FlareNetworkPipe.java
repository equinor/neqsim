package neqsim.process.equipment.flare.network;

import java.io.Serializable;

/**
 * One pipe of a flare network: tail pipe, sub-header, header or flare stack.
 *
 * <p>
 * The pipe is given from the node named {@code fromNode} to the node named {@code toNode}, which is the direction the
 * flow is expected to take. In a loop the network can turn the pipe if the gas flows the other way
 * ({@link FlareHeaderNetwork#setAutomaticFlowDirection(boolean)}); {@link #isFlowReversed()}, {@link #getInletNode()}
 * and {@link #getOutletNode()} tell the direction of the solved flow, and inlet and outlet results always follow it.
 * Fittings are given as a loss coefficient K = A + B f<sub>T</sub>, where f<sub>T</sub> is the Darcy friction factor
 * for fully rough flow at the pipe roughness. After {@link FlareHeaderNetwork#solve()} the pipe holds the calculated
 * flow, pressures, temperatures, velocities, Mach numbers and &rho;v<sup>2</sup> at both ends.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareNetworkPipe implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String name;
  private final String fromNode;
  private final String toNode;
  private final double insideDiameterM;
  private final double lengthM;
  private double elevationChangeM;
  private double roughnessM = 4.572e-5;
  private double fittingA;
  private double fittingB;
  private double wallThicknessM = Double.NaN;
  private double machLimit = Double.NaN;
  private double rhoV2Limit = Double.NaN;
  private boolean flowReversed;

  private double massFlowKgPerS;
  private double inletPressurePa = Double.NaN;
  private double outletPressurePa = Double.NaN;
  private double inletTemperatureK = Double.NaN;
  private double outletTemperatureK = Double.NaN;
  private double inletDensity = Double.NaN;
  private double outletDensity = Double.NaN;
  private double inletMach = Double.NaN;
  private double outletMach = Double.NaN;
  private double frictionFactor = Double.NaN;
  private boolean choked;
  private FlareGasStream stream;

  /**
   * Creates a pipe.
   *
   * @param name unique pipe name
   * @param fromNode name of the node at the upstream end
   * @param toNode name of the node at the downstream end
   * @param insideDiameterM inside diameter, m
   * @param lengthM length, m (zero is allowed for a pipe that only carries a fitting loss)
   * @throws IllegalArgumentException if a name is empty, the diameter is not positive or the length is negative
   */
  public FlareNetworkPipe(String name, String fromNode, String toNode, double insideDiameterM, double lengthM) {
    if (name == null || name.trim().isEmpty() || fromNode == null || fromNode.trim().isEmpty() || toNode == null
        || toNode.trim().isEmpty()) {
      throw new IllegalArgumentException("pipe name and node names must not be empty");
    }
    if (!(insideDiameterM > 0.0) || !(lengthM >= 0.0)) {
      throw new IllegalArgumentException("pipe " + name + ": diameter must be positive and length non-negative");
    }
    this.name = name;
    this.fromNode = fromNode;
    this.toNode = toNode;
    this.insideDiameterM = insideDiameterM;
    this.lengthM = lengthM;
  }

  /**
   * Sets the rise of the pipe from its from node to its to node.
   *
   * @param elevationChangeM elevation of the to node minus elevation of the from node, m
   * @return this pipe
   */
  public FlareNetworkPipe setElevationChange(double elevationChangeM) {
    this.elevationChangeM = elevationChangeM;
    return this;
  }

  /**
   * Sets the absolute wall roughness. The default is 0.04572 mm (commercial steel).
   *
   * @param roughnessM roughness, m
   * @return this pipe
   * @throws IllegalArgumentException if the roughness is negative
   */
  public FlareNetworkPipe setRoughness(double roughnessM) {
    if (!(roughnessM >= 0.0)) {
      throw new IllegalArgumentException("pipe " + name + ": roughness must be non-negative");
    }
    this.roughnessM = roughnessM;
    return this;
  }

  /**
   * Sets the fitting loss of the pipe as K = A + B f<sub>T</sub>.
   *
   * @param a constant part of the loss coefficient
   * @param b part proportional to the fully turbulent friction factor (the equivalent length in diameters)
   * @return this pipe
   * @throws IllegalArgumentException if a value is negative
   */
  public FlareNetworkPipe setFittingLoss(double a, double b) {
    if (!(a >= 0.0) || !(b >= 0.0)) {
      throw new IllegalArgumentException("pipe " + name + ": fitting loss terms must be non-negative");
    }
    this.fittingA = a;
    this.fittingB = b;
    return this;
  }

  /**
   * Sets the wall thickness. It is not used in the hydraulic solution; it is kept for acoustic-induced vibration
   * screening of the solved network.
   *
   * @param wallThicknessM wall thickness, m
   * @return this pipe
   */
  public FlareNetworkPipe setWallThickness(double wallThicknessM) {
    this.wallThicknessM = wallThicknessM;
    return this;
  }

  /**
   * Sets the allowable Mach number of the pipe, checked in {@link FlareHeaderNetwork#getLimitViolations()}.
   *
   * @param machLimit allowable Mach number, or NaN for no limit
   * @return this pipe
   */
  public FlareNetworkPipe setMachLimit(double machLimit) {
    this.machLimit = machLimit;
    return this;
  }

  /**
   * Sets the allowable momentum flux &rho;v<sup>2</sup> of the pipe, checked in
   * {@link FlareHeaderNetwork#getLimitViolations()}.
   *
   * @param rhoV2Limit allowable &rho;v<sup>2</sup>, kg/(m s2), or NaN for no limit
   * @return this pipe
   */
  public FlareNetworkPipe setRhoV2Limit(double rhoV2Limit) {
    this.rhoV2Limit = rhoV2Limit;
    return this;
  }

  /**
   * Stores the solved state of the pipe.
   *
   * @param stream gas stream in the pipe, or null without flow
   * @param massFlow mass flow, kg/s
   * @param inletPa static pressure at the inlet, Pa
   * @param outletPa static pressure at the outlet, Pa
   * @param friction Darcy friction factor at the outlet
   * @param isChoked true if the flow is sonic at the outlet
   */
  void setResult(FlareGasStream stream, double massFlow, double inletPa, double outletPa, double friction,
      boolean isChoked) {
    this.stream = stream;
    this.massFlowKgPerS = stream == null ? 0.0 : massFlow;
    this.inletPressurePa = inletPa;
    this.outletPressurePa = outletPa;
    this.frictionFactor = friction;
    this.choked = isChoked;
    if (stream == null || massFlow <= 0.0) {
      this.massFlowKgPerS = 0.0;
      inletTemperatureK = Double.NaN;
      outletTemperatureK = Double.NaN;
      inletDensity = Double.NaN;
      outletDensity = Double.NaN;
      inletMach = 0.0;
      outletMach = 0.0;
      return;
    }
    double flux = massFlow / getFlowArea();
    inletTemperatureK = stream.temperature(inletPa);
    outletTemperatureK = stream.temperature(outletPa);
    inletDensity = stream.density(inletPa);
    outletDensity = stream.density(outletPa);
    inletMach = flux / inletDensity / stream.soundSpeed(inletPa);
    outletMach = flux / outletDensity / stream.soundSpeed(outletPa);
  }

  /**
   * Returns the pipe name.
   *
   * @return name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns the name of the node the pipe was given from: the upstream node unless the flow is reversed.
   *
   * @return node name
   */
  public String getFromNode() {
    return fromNode;
  }

  /**
   * Returns the name of the node the pipe was given to: the downstream node unless the flow is reversed.
   *
   * @return node name
   */
  public String getToNode() {
    return toNode;
  }

  /**
   * Tells whether the gas flows against the direction the pipe was given in, from its to node to its from node.
   *
   * @return true if the flow is reversed
   */
  public boolean isFlowReversed() {
    return flowReversed;
  }

  /**
   * Sets the flow direction used by the network.
   *
   * @param reversed true if the gas flows from the to node to the from node
   */
  void setFlowReversed(boolean reversed) {
    this.flowReversed = reversed;
  }

  /**
   * Returns the name of the node at the inlet of the pipe in the flow direction.
   *
   * @return node name
   */
  public String getInletNode() {
    return flowReversed ? toNode : fromNode;
  }

  /**
   * Returns the name of the node at the outlet of the pipe in the flow direction.
   *
   * @return node name
   */
  public String getOutletNode() {
    return flowReversed ? fromNode : toNode;
  }

  /**
   * Returns the inside diameter.
   *
   * @return inside diameter, m
   */
  public double getInsideDiameter() {
    return insideDiameterM;
  }

  /**
   * Returns the flow area.
   *
   * @return flow area, m2
   */
  public double getFlowArea() {
    return 0.25 * Math.PI * insideDiameterM * insideDiameterM;
  }

  /**
   * Returns the pipe length.
   *
   * @return length, m
   */
  public double getLength() {
    return lengthM;
  }

  /**
   * Returns the rise of the pipe from its from node to its to node.
   *
   * @return elevation change, m
   */
  public double getElevationChange() {
    return elevationChangeM;
  }

  /**
   * Returns the rise of the pipe in the flow direction.
   *
   * @return outlet elevation minus inlet elevation, m
   */
  public double getFlowElevationChange() {
    return flowReversed ? -elevationChangeM : elevationChangeM;
  }

  /**
   * Returns the wall roughness.
   *
   * @return roughness, m
   */
  public double getRoughness() {
    return roughnessM;
  }

  /**
   * Returns the constant part of the fitting loss coefficient.
   *
   * @return A in K = A + B f<sub>T</sub>
   */
  public double getFittingA() {
    return fittingA;
  }

  /**
   * Returns the friction-factor part of the fitting loss coefficient.
   *
   * @return B in K = A + B f<sub>T</sub>
   */
  public double getFittingB() {
    return fittingB;
  }

  /**
   * Returns the wall thickness.
   *
   * @return wall thickness, m, or NaN if not set
   */
  public double getWallThickness() {
    return wallThicknessM;
  }

  /**
   * Returns the allowable Mach number.
   *
   * @return Mach limit, or NaN if not set
   */
  public double getMachLimit() {
    return machLimit;
  }

  /**
   * Returns the allowable &rho;v<sup>2</sup>.
   *
   * @return limit, kg/(m s2), or NaN if not set
   */
  public double getRhoV2Limit() {
    return rhoV2Limit;
  }

  /**
   * Returns the solved mass flow.
   *
   * @return mass flow, kg/s
   */
  public double getMassFlow() {
    return massFlowKgPerS;
  }

  /**
   * Returns the gas stream in the pipe.
   *
   * @return stream, or null before the network is solved or without flow
   */
  public FlareGasStream getStream() {
    return stream;
  }

  /**
   * Returns the static pressure at the inlet.
   *
   * @return pressure, bara
   */
  public double getInletPressure() {
    return inletPressurePa / 1.0e5;
  }

  /**
   * Returns the static pressure at the outlet.
   *
   * @return pressure, bara
   */
  public double getOutletPressure() {
    return outletPressurePa / 1.0e5;
  }

  /**
   * Returns the total pressure (static plus &rho;v<sup>2</sup>/2) at the inlet.
   *
   * @return pressure, bara
   */
  public double getInletTotalPressure() {
    return (inletPressurePa + 0.5 * getInletRhoV2()) / 1.0e5;
  }

  /**
   * Returns the total pressure (static plus &rho;v<sup>2</sup>/2) at the outlet.
   *
   * @return pressure, bara
   */
  public double getOutletTotalPressure() {
    return (outletPressurePa + 0.5 * getOutletRhoV2()) / 1.0e5;
  }

  /**
   * Returns the temperature at the inlet.
   *
   * @return temperature, K
   */
  public double getInletTemperature() {
    return inletTemperatureK;
  }

  /**
   * Returns the temperature at the outlet.
   *
   * @return temperature, K
   */
  public double getOutletTemperature() {
    return outletTemperatureK;
  }

  /**
   * Returns the gas density at the inlet.
   *
   * @return density, kg/m3
   */
  public double getInletDensity() {
    return inletDensity;
  }

  /**
   * Returns the gas density at the outlet.
   *
   * @return density, kg/m3
   */
  public double getOutletDensity() {
    return outletDensity;
  }

  /**
   * Returns the velocity at the inlet.
   *
   * @return velocity, m/s
   */
  public double getInletVelocity() {
    return massFlowKgPerS > 0.0 ? massFlowKgPerS / getFlowArea() / inletDensity : 0.0;
  }

  /**
   * Returns the velocity at the outlet.
   *
   * @return velocity, m/s
   */
  public double getOutletVelocity() {
    return massFlowKgPerS > 0.0 ? massFlowKgPerS / getFlowArea() / outletDensity : 0.0;
  }

  /**
   * Returns the Mach number at the inlet.
   *
   * @return Mach number
   */
  public double getInletMach() {
    return inletMach;
  }

  /**
   * Returns the Mach number at the outlet.
   *
   * @return Mach number
   */
  public double getOutletMach() {
    return outletMach;
  }

  /**
   * Returns the larger of the inlet and outlet Mach numbers.
   *
   * @return Mach number
   */
  public double getMaxMach() {
    return Math.max(inletMach, outletMach);
  }

  /**
   * Returns &rho;v<sup>2</sup> at the inlet.
   *
   * @return momentum flux, kg/(m s2)
   */
  public double getInletRhoV2() {
    double v = getInletVelocity();
    return massFlowKgPerS > 0.0 ? inletDensity * v * v : 0.0;
  }

  /**
   * Returns &rho;v<sup>2</sup> at the outlet.
   *
   * @return momentum flux, kg/(m s2)
   */
  public double getOutletRhoV2() {
    double v = getOutletVelocity();
    return massFlowKgPerS > 0.0 ? outletDensity * v * v : 0.0;
  }

  /**
   * Returns the larger of the inlet and outlet &rho;v<sup>2</sup>.
   *
   * @return momentum flux, kg/(m s2)
   */
  public double getMaxRhoV2() {
    return Math.max(getInletRhoV2(), getOutletRhoV2());
  }

  /**
   * Returns the Darcy friction factor at the outlet.
   *
   * @return friction factor
   */
  public double getFrictionFactor() {
    return frictionFactor;
  }

  /**
   * Returns true if the flow is sonic at the pipe outlet, so that the outlet pressure is above the pressure of the
   * downstream node.
   *
   * @return true if choked
   */
  public boolean isChoked() {
    return choked;
  }

  /**
   * Captures the settings that can be changed and the solved state of the pipe, for a transient step checkpoint.
   *
   * @return checkpoint: gas stream, numbers, choke flag and flow direction
   */
  Object[] captureState() {
    return new Object[] {stream, new double[] {elevationChangeM, roughnessM, fittingA, fittingB, wallThicknessM,
        machLimit, rhoV2Limit, massFlowKgPerS, inletPressurePa, outletPressurePa, frictionFactor}, choked,
        flowReversed};
  }

  /**
   * Restores a checkpoint made by {@link #captureState()}.
   *
   * @param state checkpoint
   */
  void restoreState(Object[] state) {
    double[] v = (double[]) state[1];
    elevationChangeM = v[0];
    roughnessM = v[1];
    fittingA = v[2];
    fittingB = v[3];
    wallThicknessM = v[4];
    machLimit = v[5];
    rhoV2Limit = v[6];
    flowReversed = (Boolean) state[3];
    setResult((FlareGasStream) state[0], v[7], v[8], v[9], v[10], (Boolean) state[2]);
  }
}
