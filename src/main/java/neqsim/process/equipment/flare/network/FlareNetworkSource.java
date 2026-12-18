package neqsim.process.equipment.flare.network;

import java.io.Serializable;
import java.util.UUID;
import neqsim.process.SimulationInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * A relief source of a flare network: a pressure safety valve, a blowdown valve or a control valve.
 *
 * <p>
 * The source is defined by the gas upstream of the valve (composition, pressure and temperature) and the mass flow it
 * relieves. The gas enters the network at the enthalpy of the upstream conditions. After the network is run the source
 * holds the back pressure at the valve outlet and the outlet temperature.
 * </p>
 *
 * <p>
 * A source is given fixed values, or it is connected to a process stream or to a valve of a process model with
 * {@link #fromStream(String, String, StreamInterface)} or {@link #fromValve(String, String, TwoPortInterface)}. A
 * connected source reads its conditions and flow again every time the network is run, so the network follows the
 * process in steady-state and in transient calculations.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareNetworkSource implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String name;
  private final String node;
  private SystemInterface fluid;
  private double upstreamPressureBara;
  private double upstreamTemperatureK;
  private double massFlowKgPerS;
  private StreamInterface connectedStream;
  private TwoPortInterface connectedValve;
  private double outletFlangeDiameterM = Double.NaN;
  private double allowableBackPressureBara = Double.NaN;

  private double backPressurePa = Double.NaN;
  private double outletDynamicPressurePa = Double.NaN;
  private double outletTemperatureK = Double.NaN;
  private double molarMass = Double.NaN;
  private boolean choked;

  /**
   * Creates a source.
   *
   * @param name unique source name
   * @param node name of the node the source discharges to; exactly one pipe must leave this node
   * @param fluid NeqSim fluid with the gas composition and a mixing rule set; it is cloned
   * @param upstreamPressureBara pressure upstream of the valve (the relieving pressure of a safety valve), bara
   * @param upstreamTemperatureK temperature upstream of the valve, K
   * @param massFlowKgPerS relieved mass flow, kg/s
   * @throws IllegalArgumentException if a name is empty, the fluid is null or a value is out of range
   */
  public FlareNetworkSource(String name, String node, SystemInterface fluid, double upstreamPressureBara,
      double upstreamTemperatureK, double massFlowKgPerS) {
    if (name == null || name.trim().isEmpty() || node == null || node.trim().isEmpty()) {
      throw new IllegalArgumentException("source name and node name must not be empty");
    }
    if (fluid == null) {
      throw new IllegalArgumentException("source " + name + ": fluid must not be null");
    }
    if (!(upstreamPressureBara > 0.0) || !(upstreamTemperatureK > 0.0) || !(massFlowKgPerS >= 0.0)) {
      throw new IllegalArgumentException(
          "source " + name + ": pressure and temperature must be positive and mass flow non-negative");
    }
    this.name = name;
    this.node = node;
    this.fluid = fluid.clone();
    this.upstreamPressureBara = upstreamPressureBara;
    this.upstreamTemperatureK = upstreamTemperatureK;
    this.massFlowKgPerS = massFlowKgPerS;
  }

  /**
   * Creates a source connected to a process stream. The composition, pressure, temperature and mass flow of the stream
   * are the conditions upstream of the relief device and are read again every time the network is run.
   *
   * @param name unique source name
   * @param node name of the node the source discharges to
   * @param stream process stream upstream of the relief device
   * @return source
   * @throws IllegalArgumentException if the stream is null
   */
  public static FlareNetworkSource fromStream(String name, String node, StreamInterface stream) {
    if (stream == null) {
      throw new IllegalArgumentException("source " + name + ": stream must not be null");
    }
    FlareNetworkSource source = new FlareNetworkSource(name, node, stream.getFluid(), stream.getPressure("bara"),
        stream.getTemperature("K"), Math.max(stream.getFlowRate("kg/sec"), 0.0));
    source.connectedStream = stream;
    return source;
  }

  /**
   * Creates a source connected to a valve of a process model: a safety valve, a blowdown valve or a control valve. The
   * inlet stream of the valve gives the upstream conditions and the outlet stream of the valve gives the mass flow;
   * both are read again every time the network is run.
   *
   * @param name unique source name
   * @param node name of the node the source discharges to
   * @param valve valve or other two-port device discharging to the flare network
   * @return source
   * @throws IllegalArgumentException if the valve or one of its streams is null
   */
  public static FlareNetworkSource fromValve(String name, String node, TwoPortInterface valve) {
    if (valve == null || valve.getInletStream() == null || valve.getOutletStream() == null) {
      throw new IllegalArgumentException("source " + name + ": valve and its streams must not be null");
    }
    StreamInterface inlet = valve.getInletStream();
    FlareNetworkSource source = new FlareNetworkSource(name, node, inlet.getFluid(), inlet.getPressure("bara"),
        inlet.getTemperature("K"), Math.max(valve.getOutletStream().getFlowRate("kg/sec"), 0.0));
    source.connectedValve = valve;
    source.connectedStream = valve.getOutletStream();
    return source;
  }

  /**
   * Reads the conditions and the flow of the connected stream or valve again. A source that is not connected keeps its
   * values.
   */
  void refresh() {
    StreamInterface upstream = connectedValve != null ? connectedValve.getInletStream() : connectedStream;
    if (upstream == null) {
      return;
    }
    fluid = upstream.getFluid().clone();
    upstreamPressureBara = upstream.getPressure("bara");
    upstreamTemperatureK = upstream.getTemperature("K");
    double flow = connectedStream.getFlowRate("kg/sec");
    massFlowKgPerS = flow > 0.0 ? flow : 0.0;
  }

  /**
   * Sets the outlet pressure of the connected valve to the solved back pressure.
   *
   * <p>
   * A finite result is applied even at zero flow so a stopped source cannot retain the stale pressure of an earlier
   * relieving step.
   * </p>
   */
  void applyBackPressureToValve() {
    if (connectedValve != null && Double.isFinite(backPressurePa)) {
      connectedValve.setOutletPressure(backPressurePa / 1.0e5, "bara");
    }
  }

  /**
   * Recalculates the connected valve hydraulics without advancing its physical response state.
   *
   * <p>
   * A zero-duration transient call preserves the current lift or actuator position while updating flow for the latest
   * outlet pressure. Dynamic valves use the supplied physical-step identity to retain their idempotency contract.
   * </p>
   *
   * @param id physical-step calculation identity
   * @return true when a connected simulation element was recalculated
   */
  boolean recalculateConnectedValve(UUID id) {
    if (!(connectedValve instanceof SimulationInterface)) {
      return false;
    }
    ((SimulationInterface) connectedValve).runTransient(0.0, id);
    refresh();
    return true;
  }

  /**
   * Tells whether this source is connected to a valve.
   *
   * @return true for a valve-connected source
   */
  boolean hasConnectedValve() {
    return connectedValve != null;
  }

  /**
   * Numbers that identify the upstream state of the source: pressure, temperature and mole fractions. Two equal arrays
   * mean the gas properties of the source can be reused.
   *
   * @return state signature
   */
  double[] stateSignature() {
    int n = fluid.getNumberOfComponents();
    double[] signature = new double[n + 2];
    signature[0] = upstreamPressureBara;
    signature[1] = upstreamTemperatureK;
    for (int i = 0; i < n; i++) {
      signature[i + 2] = fluid.getComponent(i).getNumberOfmoles() / fluid.getTotalNumberOfMoles();
    }
    return signature;
  }

  /**
   * Sets the relieved mass flow, for example to step through a range of rates.
   *
   * @param massFlowKgPerS mass flow, kg/s
   * @return this source
   * @throws IllegalArgumentException if the flow is negative
   */
  public FlareNetworkSource setMassFlow(double massFlowKgPerS) {
    if (!(massFlowKgPerS >= 0.0)) {
      throw new IllegalArgumentException("source " + name + ": mass flow must be non-negative");
    }
    this.massFlowKgPerS = massFlowKgPerS;
    return this;
  }

  /**
   * Sets the inside diameter of the valve outlet flange when it differs from the connected pipe. The back pressure is
   * then taken at the flange, upstream of the size change to the pipe.
   *
   * @param outletFlangeDiameterM inside diameter of the outlet flange, m
   * @return this source
   * @throws IllegalArgumentException if the diameter is not positive
   */
  public FlareNetworkSource setOutletFlangeDiameter(double outletFlangeDiameterM) {
    if (!(outletFlangeDiameterM > 0.0)) {
      throw new IllegalArgumentException("source " + name + ": flange diameter must be positive");
    }
    this.outletFlangeDiameterM = outletFlangeDiameterM;
    return this;
  }

  /**
   * Sets the allowable back pressure, checked in {@link FlareHeaderNetwork#getLimitViolations()}.
   *
   * @param allowableBackPressureBara allowable back pressure, bara, or NaN for no limit
   * @return this source
   */
  public FlareNetworkSource setAllowableBackPressure(double allowableBackPressureBara) {
    this.allowableBackPressureBara = allowableBackPressureBara;
    return this;
  }

  /**
   * Stores the solved state of the source.
   *
   * @param backPa static pressure at the valve outlet, Pa
   * @param outletK temperature at the valve outlet, K
   * @param molarMassKgPerKmol molar mass of the gas, kg/kmol
   * @param isChoked true if the flow is sonic in the size change between the outlet flange and the pipe
   */
  void setResult(double backPa, double outletK, double molarMassKgPerKmol, boolean isChoked) {
    this.backPressurePa = backPa;
    this.outletTemperatureK = outletK;
    this.molarMass = molarMassKgPerKmol;
    this.choked = isChoked;
  }

  /**
   * Stores the dynamic pressure of the gas at the valve outlet.
   *
   * @param dynamicPa dynamic pressure, half the density times the velocity squared, Pa
   */
  void setOutletDynamicPressure(double dynamicPa) {
    this.outletDynamicPressurePa = dynamicPa;
  }

  /**
   * Returns the source name.
   *
   * @return name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns the node the source discharges to.
   *
   * @return node name
   */
  public String getNode() {
    return node;
  }

  /**
   * Returns the process stream that enters the network at this source: the connected stream, or the outlet stream of
   * the connected valve.
   *
   * @return stream, or null for a source with fixed values
   */
  StreamInterface connectedStream() {
    return connectedStream;
  }

  /**
   * Returns a copy of the fluid of the source.
   *
   * @return NeqSim fluid
   */
  public SystemInterface getFluid() {
    return fluid.clone();
  }

  /**
   * Returns the pressure upstream of the valve.
   *
   * @return pressure, bara
   */
  public double getUpstreamPressure() {
    return upstreamPressureBara;
  }

  /**
   * Returns the temperature upstream of the valve.
   *
   * @return temperature, K
   */
  public double getUpstreamTemperature() {
    return upstreamTemperatureK;
  }

  /**
   * Returns the relieved mass flow.
   *
   * @return mass flow, kg/s
   */
  public double getMassFlow() {
    return massFlowKgPerS;
  }

  /**
   * Returns the inside diameter of the outlet flange.
   *
   * @return diameter, m, or NaN if the flange has the size of the connected pipe
   */
  public double getOutletFlangeDiameter() {
    return outletFlangeDiameterM;
  }

  /**
   * Returns the allowable back pressure.
   *
   * @return allowable back pressure, bara, or NaN if not set
   */
  public double getAllowableBackPressure() {
    return allowableBackPressureBara;
  }

  /**
   * Returns the solved static back pressure at the valve outlet.
   *
   * @return back pressure, bara
   */
  public double getBackPressure() {
    return backPressurePa / 1.0e5;
  }

  /**
   * Returns the solved total back pressure at the valve outlet: the static pressure plus the dynamic pressure of the
   * gas in the outlet flange, or in the tail pipe if no outlet flange diameter is set.
   *
   * @return total back pressure, bara
   */
  public double getTotalBackPressure() {
    return (backPressurePa + outletDynamicPressurePa) / 1.0e5;
  }

  /**
   * Returns the solved temperature at the valve outlet.
   *
   * @return temperature, K
   */
  public double getOutletTemperature() {
    return outletTemperatureK;
  }

  /**
   * Returns the molar mass of the gas.
   *
   * @return molar mass, kg/kmol
   */
  public double getMolarMass() {
    return molarMass;
  }

  /**
   * Returns true if the flow is sonic in the size change between the outlet flange and the pipe.
   *
   * @return true if choked
   */
  public boolean isChoked() {
    return choked;
  }

  /**
   * Captures the values and the solved state of the source, for a transient step checkpoint.
   *
   * @return checkpoint: fluid, numbers and choke flag
   */
  Object[] captureState() {
    return new Object[] {fluid,
        new double[] {upstreamPressureBara, upstreamTemperatureK, massFlowKgPerS, outletFlangeDiameterM,
            allowableBackPressureBara, backPressurePa, outletTemperatureK, molarMass, outletDynamicPressurePa},
        choked};
  }

  /**
   * Restores a checkpoint made by {@link #captureState()}.
   *
   * @param state checkpoint
   */
  void restoreState(Object[] state) {
    double[] v = (double[]) state[1];
    fluid = (SystemInterface) state[0];
    upstreamPressureBara = v[0];
    upstreamTemperatureK = v[1];
    massFlowKgPerS = v[2];
    outletFlangeDiameterM = v[3];
    allowableBackPressureBara = v[4];
    backPressurePa = v[5];
    outletTemperatureK = v[6];
    molarMass = v[7];
    outletDynamicPressurePa = v[8];
    choked = (Boolean) state[2];
  }
}
