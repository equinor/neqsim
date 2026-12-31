/*
 * HeatExchanger.java
 *
 * Created on 15. mars 2001, 14:17
 */

package neqsim.process.equipment.heatexchanger;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import org.apache.commons.lang3.SerializationUtils;
import com.google.gson.GsonBuilder;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.process.conditionmonitor.ConditionMonitorSpecifications;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.ml.StateVector;
import neqsim.process.ml.StateVectorProvider;
import neqsim.process.util.monitor.HXResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSeawater;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * HeatExchanger class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class HeatExchanger extends Heater
    implements HeatExchangerInterface, StateVectorProvider, TransientStateParticipant<HeatExchanger.Snapshot> {
  /**
   * Estimate the stream heat capacity rate over the trial interval.
   *
   * @param side stream index
   * @param deltaH trial enthalpy change in W
   * @return heat capacity rate in W/K, using the inlet derivative at zero span
   */
  private double capacityRate(int side, double deltaH) {
    double span = Math.abs(outStream[side].getTemperature() - inStream[side].getTemperature());
    if (span == 0.0) {
      SystemInterface inlet = inStream[side].getThermoSystem();
      inlet.init(2);
      return inlet.getCp();
    }
    return Math.abs(deltaH) / span;
  }

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Design mode for the heat exchanger.
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  public enum DesignMode {
    /** Sizing mode: given UA, compute outlet temperatures (default). */
    SIZING,
    /**
     * Rating mode: compute UA from geometry and fluid properties, then find outlet temperatures.
     */
    RATING
  }

  /** Whether an exchanger outlet temperature is specified. */
  boolean setTemperature = false;
  /** Outlet streams for the two exchanger sides. */
  StreamInterface[] outStream = new Stream[2];
  /** Inlet streams for the two exchanger sides. */
  StreamInterface[] inStream = new Stream[2];
  /** Working fluid for the exchanger calculation. */
  SystemInterface system;
  /** Calculated number of transfer units. */
  volatile double NTU;
  /** Specified outlet temperature. */
  protected double temperatureOut = 0;
  /** Unit for the outlet-temperature specification. */
  protected String temperatureOutUnit = "K";

  /** Specified temperature difference. */
  protected double dT = 0.0;

  /** Calculated enthalpy difference. */
  double dH = 0.0;
  /** Overall heat-transfer conductance. */
  private double UAvalue = 500.0;
  /** Calculated heat duty. */
  volatile double duty = 0.0;
  /** Ratio used to balance hot and cold duties. */
  private double hotColdDutyBalance = 1.0;
  /** Whether initial calculation setup is pending. */
  volatile boolean firstTime = true;
  /** Initial outlet-temperature guess. */
  public double guessOutTemperature = 273.15 + 130.0;
  /** Unit of the initial outlet-temperature guess. */
  public String guessOutTemperatureUnit = "K";
  /** Side selected for the outlet-temperature specification. */
  int outStreamSpecificationNumber = 0;
  /** Calculated thermal effectiveness. */
  public volatile double thermalEffectiveness = 0.0;

  /** Optional prescribed Q/Qmax, separate from the result of the previous NTU calculation. */
  private volatile Double specifiedEffectiveness;
  private Double lastSpecifiedEffectiveness;
  /** Numerical guesses only. Discard across serialization and on entry to any new calculation. */
  private transient OutletStart[] outletStarts;
  /** Selected exchanger flow arrangement. */
  private String flowArrangement = "concentric tube counterflow";
  /** Last side-0 utility composition, atomically published for recalculation checks [g/kg solution]. */
  private volatile double lastSalinity0 = Double.NaN;
  /** Last bulk utility composition on side 1 [g/kg solution]. */
  private volatile double lastSalinity1 = Double.NaN;
  /** Whether the temperature-difference specification is enabled. */
  private boolean useDeltaT = false;
  /** Temperature-difference specification. */
  private double deltaT = 1.0;

  /** Design mode: SIZING (default, uses user-supplied UA) or RATING (calculates UA). */
  private DesignMode designMode = DesignMode.SIZING;

  /** Tube-side shell-and-tube geometry for rating mode. */
  private transient neqsim.process.mechanicaldesign.heatexchanger.ThermalDesignCalculator ratingCalculator;

  /** Number of shell passes for LMTD correction (1 = TEMA E, 2 = TEMA F). */
  private int shellPasses = 1;

  /** Calculated overall U value from rating mode (W/(m2*K)). */
  private double ratingU = 0.0;

  /** Heat transfer area used in rating mode (m2). */
  private double ratingArea = 0.0;

  /** Opt-in single-phase rating with correlated pressure losses on both outlet streams. */
  private boolean useRatingPressureDrop = false;

  // ============ Capacity Constraint Fields ============
  /** Design duty in Watts for capacity constraint. */
  private double designDuty = 0.0;
  /** Design UA value in W/K for capacity constraint. */
  private double designUAValue = 0.0;
  /** Minimum approach temperature in K. */
  private double minApproachTemperature = 5.0;
  /** Maximum shell-side pressure drop in bar. */
  private double maxShellPressureDrop = 0.5;
  /** Maximum tube-side pressure drop in bar. */
  private double maxTubePressureDrop = 0.5;
  /** Capacity constraints map. */
  private java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> hxCapacityConstraints = new java.util.LinkedHashMap<String, neqsim.process.equipment.capacity.CapacityConstraint>();
  /** Flag for HX-specific capacity analysis. */
  private boolean hxCapacityAnalysisEnabled = true;

  /** Cached inlet stream 2 temperature for needRecalculation check. */
  private double lastInStream2Temperature = 0.0;
  /** Cached inlet stream 2 pressure for needRecalculation check. */
  private double lastInStream2Pressure = 0.0;
  /** Cached inlet stream 2 flow rate for needRecalculation check. */
  private double lastInStream2FlowRate = 0.0;
  /** Cached UA value for needRecalculation check. */
  private double lastUAvalue = 0.0;
  /** Cached inlet stream 2 composition for needRecalculation check. */
  private double[] lastInStream2Composition = null;

  // Dynamic simulation fields
  /** Metal wall mass in kg. */
  private double wallMass = 0.0;
  /** Metal wall specific heat capacity in J/(kg*K). */
  private double wallCp = 500.0;
  /** Metal wall temperature in Kelvin — state variable for dynamic simulation. */
  private double wallTemperature = Double.NaN;
  /** Shell-side fluid holdup volume in m3. */
  private double shellHoldupVolume = 0.0;
  /** Tube-side fluid holdup volume in m3. */
  private double tubeHoldupVolume = 0.0;
  /** Shell-side heat transfer coefficient in W/(m2*K). */
  private double shellSideHtc = 500.0;
  /** Tube-side heat transfer coefficient in W/(m2*K). */
  private double tubeSideHtc = 1000.0;
  /** Heat transfer area in m2 (for dynamic model). */
  private double heatTransferArea = 0.0;
  /** Whether the dynamic heat exchanger model is enabled. */
  private volatile boolean dynamicModelEnabled = false;
  /** Allow imposed pressure changes at fixed mass in single-phase thermal cells. */
  private volatile boolean thermalVariablePressureEnabled;
  /** Number of counterflow cells; zero in older serialized models means one. */
  private volatile int thermalCellCount = 1;
  /** Whether thermal cells may hold several equilibrium phases; false in older serialized models. */
  private volatile boolean thermalPhaseEquilibriumEnabled;
  /** Whether the film temperature of a cell blends its upstream and own temperature; false in older models. */
  private volatile boolean thermalSecondOrderCellsEnabled;
  /** Relative energy-residual tolerance of the equilibrium-phase thermal solve. */
  private static final double EQUILIBRIUM_RELATIVE_TOLERANCE = 1.0e-8;
  /** Half temperature interval in K used for the equilibrium enthalpy derivative. */
  private static final double EQUILIBRIUM_DERIVATIVE_STEP = 0.02;
  /** Whether the newly selected execution mode still needs its first completed calculation. */
  private volatile boolean modeObservationPending;

  /** Stable identity of this live transaction participant. */
  private volatile String transientIdentity = UUID.randomUUID().toString();
  /** Atomic identity repair for fields absent from legacy serialized exchangers. */
  private static final AtomicReferenceFieldUpdater<HeatExchanger, String> TRANSIENT_IDENTITY_UPDATER = AtomicReferenceFieldUpdater
      .newUpdater(HeatExchanger.class, String.class, "transientIdentity");
  /**
   * Largest relative deviation from a constant heat capacity that the effectiveness-NTU method accepts. The duty then
   * differs by less than about 1.2 % from the zone method, in most cases by less than 0.1 %.
   */
  private static final double CONSTANT_CAPACITY_TOLERANCE = 0.05;
  /** Largest change of the gas mole fraction that counts as no phase change. */
  private static final double GAS_FRACTION_TOLERANCE = 1.0e-6;
  /**
   * Largest amount that the calculated inside of the exchanger may be below a specified approach before the inside
   * decides the duty [K]. The two heat curves are straight lines that can each miss the real curve by 0.02 K.
   */
  private static final double APPROACH_TOLERANCE = 0.05;
  /** Largest temperature change of a stream that is treated as constant temperature [K]. */
  private static final double ISOTHERMAL_TOLERANCE = 1.0e-3;
  /**
   * Internal temperatures of the last run, or null when they were not calculated (effectiveness-NTU method and
   * specified effectiveness).
   */
  private volatile HeatExchangerTemperatureProfile zoneProfile;
  /** Last committed inventory, independent of connected inlet flow magnitudes. */
  private ThermalState thermalState;
  /** Start state retained for repeated evaluations of one physical interval. */
  private ThermalState stepStart;
  /** Last physical interval identity. */
  private UUID lastPhysicalId;
  /** Duration of the retained interval in seconds. */
  private volatile double lastStepSeconds;
  /** Clock at the retained interval start. */
  private volatile double stepStartTime;
  /** Last accepted thermal first-law receipt. */
  private Balance lastBalance;

  /**
   * Constructor for HeatExchanger.
   *
   * @param name name of heat exchanger
   */
  public HeatExchanger(String name) {
    super(name);
  }

  /**
   * Constructor for HeatExchanger.
   *
   * @param name name of heat exchanger
   * @param inStream1 input stream
   */
  public HeatExchanger(String name, StreamInterface inStream1) {
    this(name, inStream1, inStream1);
  }

  /**
   * Constructor for HeatExchanger.
   *
   * @param name name of heat exchanger
   * @param inStream1 input stream 1
   * @param inStream2 input stream 2
   */
  public HeatExchanger(String name, StreamInterface inStream1, StreamInterface inStream2) {
    this(name);
    this.inStream[0] = inStream1;
    this.inStream[1] = inStream2;
    outStream[0] = inStream1.clone();
    outStream[1] = inStream2.clone();
    setName(name);
  }

  /**
   * Add inlet stream.
   *
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void addInStream(StreamInterface inStream) {
    // todo: this is probably intended to specifically set the second stream. should
    // be deprecated
    // and replaced by setFeedStream?
    this.inStream[1] = inStream;
  }

  /**
   * setFeedStream. Will also set name of outstreams.
   *
   * @param number a int
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setFeedStream(int number, StreamInterface inStream) {
    this.inStream[number] = inStream;
    outStream[number] = inStream.clone();
    setName(getName());
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerMechanicalDesign getMechanicalDesign() {
    return super.getMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    super.initMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public void setName(String name) {
    super.setName(name);
    if (outStream[0] != null) {
      outStream[0].setName(name + "_Sout1");
    }
    if (outStream[1] != null) {
      outStream[1].setName(name + "_Sout2");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setdT(double dT) {
    this.dT = dT;
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutStream(int i) {
    return outStream[i];
  }

  /**
   * Returns both inlet streams of the heat exchanger.
   *
   * @return a list containing the non-null inlet streams for side 0 and side 1
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> inlets = new ArrayList<StreamInterface>();
    if (inStream[0] != null) {
      inlets.add(inStream[0]);
    }
    if (inStream[1] != null) {
      inlets.add(inStream[1]);
    }
    return inlets;
  }

  /**
   * Returns the first outlet stream (side 0) of the heat exchanger.
   *
   * <p>
   * HeatExchanger has two outlet streams corresponding to the two feed sides. This method returns the outlet for feed
   * side 0. Use {@link #getOutStream(int)} to access a specific side.
   * </p>
   *
   * @return the outlet stream for feed side 0
   */
  @Override
  public StreamInterface getOutletStream() {
    return outStream[0];
  }

  /**
   * Returns both outlet streams of the heat exchanger.
   *
   * @return a list containing both outlet streams (side 0 and side 1)
   */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>();
    if (outStream[0] != null) {
      outlets.add(outStream[0]);
    }
    if (outStream[1] != null) {
      outlets.add(outStream[1]);
    }
    return outlets;
  }

  /**
   * Getter for the field <code>inStream</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getInStream(int i) {
    return inStream[i];
  }

  /** {@inheritDoc} */
  @Override
  public void setOutTemperature(double temperature) {
    this.temperatureOut = temperature;
    this.temperatureOutUnit = "K";
  }

  /**
   * Set a fixed outlet temperature for one side of the exchanger and use the {@code "outTemperature"} specification.
   * The specified side (see {@link #setOutStreamSpecificationNumber(int)}, default 0) is pinned to this temperature at
   * its inlet pressure and the opposite side is energy-balanced against it. This lets a caller reproduce a known
   * process-side outlet temperature exactly, independent of the flows.
   *
   * @param temperature outlet temperature value
   * @param unit temperature unit (e.g. "K" or "C")
   */
  public void setOutTemperature(double temperature, String unit) {
    this.temperatureOut = temperature;
    this.temperatureOutUnit = unit;
    setSpecification("outTemperature");
  }

  /**
   * Set which side (0 or 1) is pinned when using the {@code "out stream"} or {@code "outTemperature"} specification.
   *
   * @param streamNumber index of the specified outlet side (0 or 1)
   */
  public void setOutStreamSpecificationNumber(int streamNumber) {
    this.outStreamSpecificationNumber = streamNumber;
  }

  /**
   * Get temperature of outstream i.
   *
   * @param i a int
   * @return a double
   */
  public double getOutTemperature(int i) {
    return outStream[i].getThermoSystem().getTemperature();
  }

  /**
   * Get temperature of instream i.
   *
   * @param i a int
   * @return a double
   */
  public double getInTemperature(int i) {
    return inStream[i].getThermoSystem().getTemperature();
  }

  /**
   * Setter for the field <code>outStream</code>.
   *
   * @param outStream the outStream to set
   * @param streamNumber a int
   */
  public void setOutStream(int streamNumber, StreamInterface outStream) {
    this.outStream[streamNumber] = outStream;
    outStreamSpecificationNumber = streamNumber;
  }

  /**
   * runSpecifiedStream.
   *
   * @param id UUID of run
   */
  public void runSpecifiedStream(UUID id) {
    int nonOutStreamSpecifiedStreamNumber = 0;
    if (outStreamSpecificationNumber == 0) {
      nonOutStreamSpecifiedStreamNumber = 1;
    }

    SystemInterface systemOut0 = inStream[nonOutStreamSpecifiedStreamNumber].getThermoSystem().clone();
    // SystemInterface systemOut1 =
    // inStream[outStreamSpecificationNumber].getThermoSystem().clone();

    if (getSpecification().equals("out stream")) {
      outStream[outStreamSpecificationNumber]
          .setFlowRate(getInStream(outStreamSpecificationNumber).getFlowRate("kg/sec"), "kg/sec");
      outStream[outStreamSpecificationNumber].run(id);
      temperatureOut = outStream[outStreamSpecificationNumber].getTemperature();
      // system =
      // outStream[outStreamSpecificationNumber].getThermoSystem().clone();
    } else if (getSpecification().equals("outTemperature")) {
      // Pin the specified side to a fixed outlet temperature at its inlet
      // pressure, re-evaluated every iteration so the outlet pressure tracks the
      // live inlet and only the temperature is held constant.
      SystemInterface specifiedOut = inStream[outStreamSpecificationNumber].getThermoSystem().clone();
      specifiedOut.setTemperature(temperatureOut, temperatureOutUnit);
      ThermodynamicOperations specOps = new ThermodynamicOperations(specifiedOut);
      specOps.TPflashForModel();
      // Rebuild caloric properties before using the pinned side in the energy balance.
      specifiedOut.init(2);
      outStream[outStreamSpecificationNumber]
          .setFlowRate(getInStream(outStreamSpecificationNumber).getFlowRate("kg/sec"), "kg/sec");
      outStream[outStreamSpecificationNumber].setThermoSystem(specifiedOut);
      // Do NOT overwrite temperatureOut here: it is the user-specified pin, held
      // constant every iteration. Reading specifiedOut.getTemperature() returns
      // Kelvin and would corrupt the "C"-based pin, escalating on each recycle
      // pass.
    }

    double deltaEnthalpy = outStream[outStreamSpecificationNumber].getFluid().getEnthalpy()
        - inStream[outStreamSpecificationNumber].getFluid().getEnthalpy();
    double enthalpyOutRef = inStream[nonOutStreamSpecifiedStreamNumber].getFluid().getEnthalpy() - deltaEnthalpy;

    ThermodynamicOperations testOps = new ThermodynamicOperations(systemOut0);
    testOps.PHflash(enthalpyOutRef);
    outStream[nonOutStreamSpecifiedStreamNumber].setFluid(systemOut0);
    // Book the transferred heat with the same sign convention as the UA/NTU path: duty is the
    // enthalpy change of stream 1 [J/s]. Before this, getDuty() returned 0 for the "out stream"
    // and "outTemperature" specifications although heat was transferred.
    duty = outStreamSpecificationNumber == 1 ? deltaEnthalpy : -deltaEnthalpy;
    hotColdDutyBalance = 1.0;
    thermalEffectiveness = 0.0;
    calculateConductanceFromOutlets();
  }

  /**
   * Calculates the UA that belongs to the present inlets, outlets and duty, and keeps the temperature profile.
   *
   * <p>
   * UA is the sum of heat over log-mean temperature difference for all zones, so it is also right when a stream
   * condenses or evaporates. No UA can give outlets where the streams touch or cross, or where heat flows from the cold
   * to the hot stream. UA is then NaN, so that no area can be calculated from a leftover number.
   * </p>
   */
  private void calculateConductanceFromOutlets() {
    if (duty == 0.0) {
      UAvalue = 0.0;
      return;
    }
    UAvalue = Double.NaN;
    if (isHeatFlowReversed()) {
      return;
    }
    try {
      zoneProfile = profileBetweenInletsAndOutlets();
      double conductance = zoneProfile.getUA();
      UAvalue = Double.isInfinite(conductance) ? Double.NaN : conductance;
    } catch (IllegalStateException ex) {
      logger.warn("Heat exchanger {}: the heat curve could not be calculated, so UA is not available: {}", getName(),
          ex.getMessage());
    }
  }

  /**
   * Tells whether the specified outlet makes the stream with the highest inlet temperature take up heat.
   *
   * @return true when heat would flow from the cold to the hot stream; only possible with a specified outlet
   */
  private boolean isHeatFlowReversed() {
    double inletDifference = inStream[0].getTemperature() - inStream[1].getTemperature();
    return isOutletSpecified() && inletDifference * duty < 0.0;
  }

  /**
   * Tells whether one outlet is specified, by temperature or by a connected stream.
   *
   * @return true for the specifications {@code "out stream"} and {@code "outTemperature"}
   */
  private boolean isOutletSpecified() {
    return getSpecification().equals("out stream") || getSpecification().equals("outTemperature");
  }

  /**
   * Calculates the exchanger for a specified approach temperature.
   *
   * <p>
   * The approach is the smallest temperature difference between the streams. Each outlet can at best come within the
   * approach of the other inlet. The heat for this limit is calculated for both streams, and the smaller heat is an
   * upper limit for the duty: with more heat, one outlet would pass its limit. When a stream condenses or evaporates,
   * or in parallel flow, the smallest difference can be somewhere else. The duty is then reduced until the smallest
   * difference along the whole exchanger is the specified approach. Both outlets come from the energy balance, and UA
   * from the temperature profile.
   * </p>
   *
   * @param id UUID of run
   * @throws IllegalArgumentException if the approach is negative or not a number
   */
  public void runDeltaT(UUID id) {
    if (isOutletSpecified()) {
      runSpecifiedStream(id);
    } else {
      firstTime = false;
      for (StreamInterface stream : inStream) {
        stream.run();
      }
      for (int side = 0; side < 2; side++) {
        outStream[side].setThermoSystem(inStream[side].getThermoSystem().clone());
        outStream[side].setCalculationIdentifier(id);
      }
      runApproach();
    }

    updateLastState();
    setCalculationIdentifier(id);
  }

  /**
   * Finds the duty for the specified approach and sets both outlets. The outlet streams must hold copies of the inlets.
   *
   * <p>
   * Inlets that are closer to each other than the approach give no heat, and {@link #solved()} is then false. This is
   * not an exception, because a recycle loop often starts with equal temperatures and gets possible inlets in a later
   * pass.
   * </p>
   *
   * @throws IllegalArgumentException if the approach is negative or not a number
   */
  private void runApproach() {
    if (!(deltaT >= 0.0)) {
      throw new IllegalArgumentException("Heat exchanger " + getName()
          + ": the approach temperature must be zero or positive, but is " + deltaT + " K");
    }
    duty = 0.0;
    UAvalue = 0.0;
    hotColdDutyBalance = 1.0;
    thermalEffectiveness = 0.0;
    if (inStream[0].getThermoSystem().getTotalNumberOfMoles() == 0.0
        || inStream[1].getThermoSystem().getTotalNumberOfMoles() == 0.0) {
      return;
    }
    double inletDifference = inStream[1].getTemperature() - inStream[0].getTemperature();
    if (deltaT >= Math.abs(inletDifference)) {
      if (isApproachOutOfReach()) {
        isSolved = false;
        logger.warn("Heat exchanger {}", getInfeasibilityReason());
      }
      return;
    }

    // Positive when stream 0 is heated. Each limit is the other inlet temperature, less the approach.
    double direction = Math.signum(inletDifference);
    double[] limit = {inStream[1].getTemperature() - direction * deltaT,
        inStream[0].getTemperature() + direction * deltaT};
    double[] capacityRate = {capacityRateTo(0, limit[0]), capacityRateTo(1, limit[1])};
    double span = Math.abs(inletDifference) - deltaT;
    double heat = Math.min(capacityRate[0], capacityRate[1]) * span;
    heat = limitHeatToApproach(heat, limit, capacityRate);

    duty = -direction * heat;
    startOutletsFromZoneProfile();
    setOutletEnthalpy(0, -duty);
    setOutletEnthalpy(1, duty);
  }

  /**
   * Tells whether the inlets are too close to each other for the specified approach.
   *
   * @return true when both streams flow and their inlet temperatures differ by less than the approach
   */
  private boolean isApproachOutOfReach() {
    return useDeltaT && !isOutletSpecified()
        && deltaT > Math.abs(inStream[0].getTemperature() - inStream[1].getTemperature())
        && inStream[0].getThermoSystem().getTotalNumberOfMoles() > 0.0
        && inStream[1].getThermoSystem().getTotalNumberOfMoles() > 0.0;
  }

  /**
   * Calculates the mean heat capacity rate of a side between its inlet and a temperature limit. For seawater, the
   * interval stays inside the range of its model.
   *
   * @param side stream index
   * @param limitTemperature outlet temperature limit [K], different from the inlet temperature
   * @return heat capacity rate [W/K], including heat of condensation or evaporation
   */
  private double capacityRateTo(int side, double limitTemperature) {
    SystemInterface inlet = inStream[side].getThermoSystem();
    SystemInterface limitState = inlet.clone();
    double temperature = capacityEvaluationTemperature(inlet, limitTemperature);
    limitState.setTemperature(temperature);
    new ThermodynamicOperations(limitState).TPflashForModel();
    limitState.init(2);
    return Math.abs((limitState.getEnthalpy() - inlet.getEnthalpy()) / (temperature - inlet.getTemperature()));
  }

  /**
   * Reduces the heat until no place in the exchanger has a smaller temperature difference than the specified approach,
   * and stores the profile and UA. If a heat curve cannot be calculated, the heat is kept, a warning is logged and
   * {@link #solved()} returns false.
   *
   * @param maximumHeat heat that takes one outlet to its limit [W]
   * @param limit outlet temperature limit of each side [K]
   * @param capacityRate mean heat capacity rate of each side [W/K]
   * @return heat that keeps the approach everywhere [W]
   */
  private double limitHeatToApproach(double maximumHeat, double[] limit, double[] capacityRate) {
    int hot = inStream[0].getTemperature() > inStream[1].getTemperature() ? 0 : 1;
    try {
      StreamHeatCurve hotCurve = heatCurve(hot, limit[hot], maximumHeat, capacityRate[hot]);
      StreamHeatCurve coldCurve = heatCurve(1 - hot, limit[1 - hot], maximumHeat, capacityRate[1 - hot]);
      HeatExchangerTemperatureProfile profile = HeatExchangerTemperatureProfile.of(hotCurve, coldCurve, maximumHeat,
          isCounterCurrent());
      if (profile.getMinimumTemperatureDifference() < deltaT - Math.min(APPROACH_TOLERANCE, 0.5 * deltaT)) {
        profile = HeatExchangerTemperatureProfile.solveApproach(hotCurve, coldCurve, maximumHeat, deltaT,
            isCounterCurrent());
      }
      zoneProfile = profile;
      double conductance = profile.getUA();
      UAvalue = Double.isInfinite(conductance) ? Double.NaN : conductance;
      return profile.getDuty();
    } catch (IllegalStateException ex) {
      isSolved = false;
      UAvalue = Double.NaN;
      logger.warn("Heat exchanger {}: the heat curve could not be calculated, so the approach temperature is only "
          + "checked at the ends and UA is not available: {}", getName(), ex.getMessage());
      return maximumHeat;
    }
  }

  /**
   * Flashes an outlet to the inlet enthalpy plus the transferred heat. The present outlet temperature is the first
   * estimate.
   *
   * @param side stream index
   * @param heatTakenUp heat that the stream takes up [W], negative for a stream that is cooled
   */
  private void setOutletEnthalpy(int side, double heatTakenUp) {
    double enthalpy = inStream[side].getThermoSystem().getEnthalpy() + heatTakenUp;
    new ThermodynamicOperations(outStream[side].getThermoSystem()).PHflash(enthalpy, 0);
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    if (dynamicModelEnabled) {
      return true;
    }
    // The caller can change geometry or fouling through the mutable rating calculator.
    if (designMode == DesignMode.RATING) {
      return true;
    }
    if (firstTime || inStream[0] == null || inStream[1] == null) {
      return true;
    }
    if (utilitySalinity(inStream[0].getThermoSystem()) != lastSalinity0
        || utilitySalinity(inStream[1].getThermoSystem()) != lastSalinity1) {
      return true;
    }
    if (super.needRecalculation()) {
      return true;
    }
    if (inStream[1].getThermoSystem() == null) {
      return true;
    }
    SystemInterface sys2 = inStream[1].getThermoSystem();
    if (sys2.getTemperature() != lastInStream2Temperature || sys2.getPressure() != lastInStream2Pressure
        || Double.compare(UAvalue, lastUAvalue) != 0
        || !java.util.Objects.equals(specifiedEffectiveness, lastSpecifiedEffectiveness)) {
      return true;
    }
    double flow2 = sys2.getFlowRate("kg/hr");
    if (flow2 > 0 && Math.abs(flow2 - lastInStream2FlowRate) / flow2 > 1e-6) {
      return true;
    }
    if (lastInStream2Composition == null) {
      return true;
    }
    // Allocation-free composition comparison.
    neqsim.thermo.phase.PhaseInterface ph0 = sys2.getPhase(0);
    int n = ph0.getNumberOfComponents();
    if (n != lastInStream2Composition.length) {
      return true;
    }
    for (int i = 0; i < n; i++) {
      if (ph0.getComponent(i).getz() != lastInStream2Composition[i]) {
        return true;
      }
    }
    return false;
  }

  /**
   * Updates cached state for needRecalculation checks. Saves both HeatExchanger stream-2 state and Heater base-class
   * stream-1 state so that super.needRecalculation() returns false when inputs are unchanged.
   */
  private void updateLastState() {
    if (inStream[0] != null && inStream[1] != null) {
      lastSalinity0 = utilitySalinity(inStream[0].getThermoSystem());
      lastSalinity1 = utilitySalinity(inStream[1].getThermoSystem());
    }
    // Save stream 2 state (HeatExchanger-specific)
    if (inStream[1] != null && inStream[1].getThermoSystem() != null) {
      lastInStream2Temperature = inStream[1].getThermoSystem().getTemperature();
      lastInStream2Pressure = inStream[1].getThermoSystem().getPressure();
      lastInStream2FlowRate = inStream[1].getThermoSystem().getFlowRate("kg/hr");
    }
    lastUAvalue = UAvalue;
    lastSpecifiedEffectiveness = specifiedEffectiveness;

    // Save Heater base-class state (stream 0) so super.needRecalculation() works correctly.
    // The Heater's inStream field (not shadowed array) refers to stream 0 via the constructor.
    if (inStream[0] != null && inStream[0].getThermoSystem() != null) {
      lastTemperature = inStream[0].getThermoSystem().getTemperature();
      lastPressure = inStream[0].getThermoSystem().getPressure();
      lastFlowRate = inStream[0].getThermoSystem().getFlowRate("kg/hr");
    }
    lastDuty = getDuty();
    lastOutPressure = pressureOut;
    lastOutTemperature = temperatureOut;
    lastPressureDrop = getPressureDrop();
    // Composition tracking for both streams
    if (inStream[0] != null && inStream[0].getThermoSystem() != null) {
      lastComposition = inStream[0].getThermoSystem().getMolarComposition().clone();
    }
    if (inStream[1] != null && inStream[1].getThermoSystem() != null) {
      lastInStream2Composition = inStream[1].getThermoSystem().getMolarComposition().clone();
    }
  }

  /**
   * Starting temperature from one successful single-phase outlet. No equilibrium state is carried between flashes.
   *
   * @param kelvin previous outlet temperature
   * @param model fluid implementation
   * @param components component order
   * @param phase previous outlet phase
   * @author NeqSim contributors
   * @version 1.0
   */
  private record OutletStart(double kelvin, Class<?> model, String[] components, PhaseType phase) {
    /**
     * Remember only a finite single-phase solution. The IF97 flash starts from its own temperature bracket, so a
     * previous temperature cannot shorten it.
     *
     * @param fluid calculated outlet
     * @return numerical start or null if not eligible
     */
    static OutletStart from(SystemInterface fluid) {
      if (fluid instanceof neqsim.thermo.system.SystemWaterIF97 || fluid.getNumberOfPhases() != 1
          || !Double.isFinite(fluid.getTemperature())) {
        return null;
      }
      return new OutletStart(fluid.getTemperature(), fluid.getClass(), fluid.getComponentNames(),
          fluid.getPhase(0).getType());
    }

    /**
     * Check current fluid identity and temperature bounds before trying a previous result.
     *
     * @param inlet current inlet on this side
     * @param otherTemperature current opposite inlet temperature in kelvin
     * @return true for a compatible seed strictly inside the current temperature interval
     */
    boolean matches(SystemInterface inlet, double otherTemperature) {
      double t = inlet.getTemperature();
      return kelvin > Math.min(t, otherTemperature) && kelvin < Math.max(t, otherTemperature)
          && inlet.getClass() == model && inlet.getNumberOfPhases() == 1 && inlet.getPhase(0).getType() == phase
          && Arrays.equals(components, inlet.getComponentNames());
    }
  }

  /**
   * Flash to the original enthalpy target. A trial operates on a copy so a rejected phase split, infeasible temperature
   * or failed flash cannot contaminate the original starting state.
   *
   * @param side outlet index
   * @param target outlet enthalpy flow in W
   * @param previous temperatures from the previous eligible run, or null
   */
  private void flashOutlet(int side, double target, OutletStart[] previous) {
    SystemInterface outlet = outStream[side].getThermoSystem();
    OutletStart start = previous == null ? null : previous[side];
    SystemInterface inlet = inStream[side].getThermoSystem();
    double other = inStream[1 - side].getTemperature();
    if (start != null && start.matches(inlet, other) && Double.isFinite(target)) {
      SystemInterface trial = outlet.clone();
      try {
        trial.setTemperature(start.kelvin());
        new ThermodynamicOperations(trial).PHflash(target, 0);
        double t = trial.getTemperature();
        if (trial.getNumberOfPhases() == 1 && trial.getPhase(0).getType() == start.phase()
            && t > Math.min(inlet.getTemperature(), other) && t < Math.max(inlet.getTemperature(), other)
            && Math.abs(trial.getEnthalpy() - target) <= 1.0e-8 * Math.max(1.0, Math.abs(target))) {
          outStream[side].setThermoSystem(trial);
          return;
        }
      } catch (RuntimeException failure) {
        if (Thread.currentThread().isInterrupted()) {
          throw failure;
        }
        // The ordinary flash below still reports a failure if this state cannot be solved.
      }
    }
    new ThermodynamicOperations(outlet).PHflash(target, 0);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    OutletStart[] previous = outletStarts;
    outletStarts = null;
    if (dynamicModelEnabled) {
      runThermalSteadyState(id);
      return;
    }
    zoneProfile = null;
    isSolved = true;
    if (useRatingPressureDrop) {
      runThermalHydraulicRating(id);
      return;
    }
    if (useDeltaT) {
      runDeltaT(id);
      publishHeatDuty();
      updateLastState();
      return;
    }
    if (getSpecification().equals("out stream") || getSpecification().equals("outTemperature")) {
      runSpecifiedStream(id);
    } else if (firstTime) {
      firstTime = false;
      SystemInterface systemOut0 = inStream[0].getThermoSystem().clone();
      outStream[0].setThermoSystem(systemOut0);
      outStream[0].getThermoSystem().setTemperature(guessOutTemperature, guessOutTemperatureUnit);
      outStream[0].run(id);
      run(id);
    } else {
      int streamToCalculate = 0;

      // double cP0 = inStream[0].getThermoSystem().getCp();
      // double cP1 = inStream[1].getThermoSystem().getCp();
      // if (cP0 < cP1) {
      // streamToCalculate = 1;
      // streamToSet = 0;
      // }

      // Make sure these streams to run because of the issues with enthalpy
      // calculations if not run
      for (StreamInterface stream : inStream) {
        stream.run();
      }

      int streamToSet = 1;
      SystemInterface systemOut0 = inStream[streamToSet].getThermoSystem().clone();
      SystemInterface systemOut1 = inStream[streamToCalculate].getThermoSystem().clone();

      // systemOut1.setTemperature(inTemp1);
      outStream[streamToSet].setThermoSystem(systemOut0);
      outStream[streamToCalculate].setThermoSystem(systemOut1);
      if (systemOut0.getTotalNumberOfMoles() == 0.0 || systemOut1.getTotalNumberOfMoles() == 0.0) {
        duty = 0.0;
        thermalEffectiveness = 0.0;
        NTU = 0.0;
        hotColdDutyBalance = 1.0;
        for (StreamInterface outlet : outStream) {
          outlet.setCalculationIdentifier(id);
        }
        publishHeatDuty();
        setCalculationIdentifier(id);
        updateLastState();
        return;
      }

      outStream[streamToSet]
          .setTemperature(capacityEvaluationTemperature(systemOut0, inStream[streamToCalculate].getTemperature()), "K");
      if (!outStream[streamToSet].getSpecification().equals("TP")) {
        outStream[streamToSet].runTPflash();
      }
      outStream[streamToSet].run(id);
      double dEntalphy1 = outStream[streamToSet].getThermoSystem().getEnthalpy()
          - inStream[streamToSet].getThermoSystem().getEnthalpy();
      double C1 = capacityRate(streamToSet, dEntalphy1);

      outStream[streamToCalculate].setTemperature(
          capacityEvaluationTemperature(systemOut1, inStream[streamToSet].getThermoSystem().getTemperature()), "K");
      if (!outStream[streamToCalculate].getSpecification().equals("TP")) {
        outStream[streamToCalculate].runTPflash();
      }
      outStream[streamToCalculate].run(id);
      double dEntalphy2 = outStream[streamToCalculate].getThermoSystem().getEnthalpy()
          - inStream[streamToCalculate].getThermoSystem().getEnthalpy();
      double C2 = capacityRate(streamToCalculate, dEntalphy2);
      double Cmin = C1;
      double Cmax = C2;
      if (C2 < C1) {
        Cmin = C2;
        Cmax = C1;
      }
      double Cr = Cmin / Cmax;
      boolean referenceUtility = systemOut0 instanceof neqsim.thermo.system.SystemSeawater
          || systemOut1 instanceof neqsim.thermo.system.SystemSeawater;
      if (referenceUtility ? C1 > C2 : Math.abs(dEntalphy1) > Math.abs(dEntalphy2)) {
        int streamCHange = streamToCalculate;
        streamToCalculate = streamToSet;
        streamToSet = streamCHange;
      }

      double dEntalphy = outStream[streamToSet].getThermoSystem().getEnthalpy()
          - inStream[streamToSet].getThermoSystem().getEnthalpy();

      // A saline stream must not be evaluated at a fictitious hot-feed temperature
      // outside its range. Its secant Cp uses a bounded liquid interval; Qmax still
      // uses the actual inlet temperature difference, as required by the NTU model.
      if (referenceUtility) {
        dEntalphy = Cmin * (inStream[streamToCalculate].getTemperature() - inStream[streamToSet].getTemperature());
      }

      // Rating mode: compute UA from correlations instead of using user-supplied value
      if (designMode == DesignMode.RATING && ratingCalculator != null && ratingArea > 0) {
        updateRatingCalculatorFromStreams();
        ratingCalculator.calculate();
        ratingU = ratingCalculator.getOverallU();
        if (ratingU > 0) {
          UAvalue = ratingU * ratingArea;
        }
      }

      NTU = UAvalue / Cmin;

      Double fraction = specifiedEffectiveness;
      thermalEffectiveness = fraction == null ? calcThermalEffectivenes(NTU, Cr) : fraction;
      if (fraction == null && (!hasConstantHeatCapacity(0, C2) || !hasConstantHeatCapacity(1, C1))) {
        thermalEffectiveness = zoneEffectiveness(Math.abs(dEntalphy), C2, C1);
      }
      // double corrected_Entalphy = dEntalphy; // *
      // inStream[1].getThermoSystem().getNumberOfMoles() /
      // inStream[0].getThermoSystem().getNumberOfMoles();
      dEntalphy = thermalEffectiveness * dEntalphy;
      startOutletsFromZoneProfile();
      // A zone profile already provides both outlet estimates for this run.
      boolean reuse = isSolved && zoneProfile == null && !referenceUtility && designMode == DesignMode.SIZING
          && thermalEffectiveness > 0.0 && thermalEffectiveness < 1.0 - 1e-10;
      if (!reuse || lastUAvalue != UAvalue || !java.util.Objects.equals(lastSpecifiedEffectiveness, fraction)) {
        previous = null;
      }
      flashOutlet(streamToCalculate, inStream[streamToCalculate].getThermoSystem().getEnthalpy() - dEntalphy, previous);

      if (Math.abs(thermalEffectiveness - 1.0) > 1e-10) {
        flashOutlet(streamToSet, inStream[streamToSet].getThermoSystem().getEnthalpy() + dEntalphy, previous);
      }
      if (reuse) {
        outletStarts = new OutletStart[] {OutletStart.from(outStream[0].getThermoSystem()),
            OutletStart.from(outStream[1].getThermoSystem())};
      }
      duty = dEntalphy;
      hotColdDutyBalance = 1.0;
      // outStream[0].displayResult();
      // outStream[1].displayResult();
      // System.out.println("temperatur Stream 1 out " +
      // outStream[0].getTemperature());
      // System.out.println("temperatur Stream 0 out " +
      // outStream[1].getTemperature());
      // outStream[0].setThermoSystem(systemOut0);
      // System.out.println("temperature out " +
      // outStream[streamToCalculate].getTemperature());
      /*
       * if (systemOut0.getTemperature() <= inTemp1 - dT) { systemOut0.setTemperature(inTemp1);
       * outStream[0].setThermoSystem(systemOut0); outStream[0].run(); //inStream[0].run();
       *
       * dEntalphy = outStream[0].getThermoSystem().getEnthalpy() - inStream[0].getThermoSystem().getEnthalpy();
       * corrected_Entalphy = dEntalphy * inStream[0].getThermoSystem().getNumberOfMoles() /
       * inStream[1].getThermoSystem().getNumberOfMoles();
       *
       * systemOut1 = inStream[1].getThermoSystem().clone(); System.out.println("dent " + dEntalphy); testOps = new
       * ThermodynamicOperations(systemOut1); testOps.PHflash(systemOut1.getEnthalpy() - corrected_Entalphy, 0);
       * outStream[1].setThermoSystem(systemOut1); System.out.println("temperatur out " +
       * outStream[1].getTemperature()); }
       */
    }

    publishHeatDuty();
    updateLastState();
    setCalculationIdentifier(id);
  }

  /**
   * Tells whether one heat capacity can represent a side between its inlet temperature and the inlet temperature of the
   * other side. The outlet stream must hold the state at the other inlet temperature.
   *
   * <p>
   * The method compares both end states with the mean heat capacity between them. Condensation and evaporation make the
   * mean much larger than the heat capacity of the phases, also when both ends have the same phase.
   * </p>
   *
   * @param side stream index
   * @param meanCapacityRate mean heat capacity rate between the two states [W/K]
   * @return true when the amount of gas is equal and the heat capacity varies by at most 5 %
   */
  private boolean hasConstantHeatCapacity(int side, double meanCapacityRate) {
    SystemInterface inlet = inStream[side].getThermoSystem();
    if (inlet instanceof SystemSeawater) {
      return true;
    }
    SystemInterface end = outStream[side].getThermoSystem();
    if (Math.abs(gasMoleFraction(inlet) - gasMoleFraction(end)) > GAS_FRACTION_TOLERANCE) {
      return false;
    }
    inlet.init(2);
    end.init(2);
    double allowed = CONSTANT_CAPACITY_TOLERANCE * meanCapacityRate;
    return Math.abs(inlet.getCp() - meanCapacityRate) <= allowed && Math.abs(end.getCp() - meanCapacityRate) <= allowed;
  }

  /**
   * Gets the gas mole fraction of a flashed fluid.
   *
   * @param fluid flashed fluid
   * @return gas mole fraction, zero without gas
   */
  private static double gasMoleFraction(SystemInterface fluid) {
    return fluid.hasPhaseType("gas") ? fluid.getBeta(fluid.getPhaseNumberOfPhase("gas")) : 0.0;
  }

  /**
   * Calculates the effectiveness of an exchanger where a stream condenses, evaporates or changes heat capacity.
   *
   * <p>
   * The heat curve of each stream is calculated with TP flashes at its inlet pressure. The duty is the heat where the
   * sum of heat over log-mean temperature difference, taken over all zones, is equal to UA. The streams can then not
   * cross inside the exchanger. If a heat curve cannot be calculated, the effectiveness-NTU result is kept, a warning
   * is logged and {@link #solved()} returns false.
   * </p>
   *
   * @param maximumHeat heat that takes the limiting stream to the inlet temperature of the other stream [W]
   * @param capacityRate0 mean heat capacity rate of stream 0 [W/K]
   * @param capacityRate1 mean heat capacity rate of stream 1 [W/K]
   * @return duty divided by the maximum heat, from 0 to 1
   */
  private double zoneEffectiveness(double maximumHeat, double capacityRate0, double capacityRate1) {
    boolean firstIsHot = inStream[0].getTemperature() > inStream[1].getTemperature();
    if (!(UAvalue > 0.0) || !(maximumHeat > 0.0)
        || Math.abs(inStream[0].getTemperature() - inStream[1].getTemperature()) < 1.0e-6) {
      return thermalEffectiveness;
    }
    try {
      StreamHeatCurve first = heatCurve(0, inStream[1].getTemperature(), maximumHeat, capacityRate0);
      StreamHeatCurve second = heatCurve(1, inStream[0].getTemperature(), maximumHeat, capacityRate1);
      zoneProfile = HeatExchangerTemperatureProfile.solve(firstIsHot ? first : second, firstIsHot ? second : first,
          UAvalue, isCounterCurrent());
      return Math.min(1.0, zoneProfile.getDuty() / maximumHeat);
    } catch (IllegalStateException ex) {
      isSolved = false;
      logger.warn("Heat exchanger {}: the heat curve could not be calculated, so the duty assumes constant heat "
          + "capacities and can be too high: {}", getName(), ex.getMessage());
      return thermalEffectiveness;
    }
  }

  /**
   * Gives the outlet flashes the end temperatures of the zone profile as first estimate. The enthalpy of each outlet is
   * still solved by its own flash. Does nothing when the zone method was not used.
   */
  private void startOutletsFromZoneProfile() {
    if (zoneProfile == null) {
      return;
    }
    int hot = inStream[0].getTemperature() > inStream[1].getTemperature() ? 0 : 1;
    outStream[hot].getThermoSystem().setTemperature(zoneProfile.getHotOutletTemperature());
    outStream[1 - hot].getThermoSystem().setTemperature(zoneProfile.getColdOutletTemperature(isCounterCurrent()));
  }

  /**
   * Calculates the heat curve of one side from its inlet state.
   *
   * @param side stream index
   * @param endTemperature temperature where the curve ends [K]
   * @param heatSpan largest transferred heat [W]
   * @param meanCapacityRate mean heat capacity rate, used for seawater because its model has a limited range [W/K]
   * @return temperature as a function of transferred heat
   * @throws IllegalStateException if a flash on the curve fails
   */
  private StreamHeatCurve heatCurve(int side, double endTemperature, double heatSpan, double meanCapacityRate) {
    SystemInterface inlet = inStream[side].getThermoSystem();
    if (inlet instanceof SystemSeawater) {
      double direction = Math.signum(endTemperature - inlet.getTemperature());
      return StreamHeatCurve.linear(inlet.getTemperature(), direction * meanCapacityRate, heatSpan);
    }
    return StreamHeatCurve.fromFlashes(inlet, endTemperature, heatSpan);
  }

  /**
   * Calculates the temperature profile for the present outlets and duty.
   *
   * @return temperature profile, with a negative smallest difference when the streams cross
   * @throws IllegalStateException if a flash on a heat curve fails
   */
  private HeatExchangerTemperatureProfile profileBetweenInletsAndOutlets() {
    double heat = Math.abs(duty);
    StreamHeatCurve[] curve = new StreamHeatCurve[2];
    for (int side = 0; side < 2; side++) {
      double inletTemperature = inStream[side].getTemperature();
      double outletTemperature = outStream[side].getTemperature();
      // A pure component that only boils or condenses has no temperature interval to divide.
      curve[side] = Math.abs(outletTemperature - inletTemperature) < ISOTHERMAL_TOLERANCE
          ? StreamHeatCurve.linear(inletTemperature, Double.POSITIVE_INFINITY, heat)
          : heatCurve(side, outletTemperature, heat, outletCapacityRate(side));
    }
    int hot = inStream[0].getTemperature() > inStream[1].getTemperature() ? 0 : 1;
    return HeatExchangerTemperatureProfile.of(curve[hot], curve[1 - hot], heat, isCounterCurrent());
  }

  /**
   * Tells whether the streams flow in opposite directions. As in {@link #calcThermalEffectivenes(double, double)},
   * every arrangement except parallel flow is treated as counter-current.
   *
   * @return true for counter-current flow
   */
  private boolean isCounterCurrent() {
    return !flowArrangement.equals("concentric tube paralellflow");
  }

  /**
   * Tells whether the last steady run with a given UA divided the exchanger into zones because a stream changed phase
   * or heat capacity.
   *
   * @return true when the duty comes from the zone method, false for the effectiveness-NTU method and for a specified
   * outlet or approach
   */
  public boolean isZoneMethodUsed() {
    return !useDeltaT && !isOutletSpecified() && isTemperatureProfileStored();
  }

  /**
   * Gets the temperatures of both streams along the exchanger for the last steady result.
   *
   * <p>
   * This works for every steady specification, and shows whether a specified outlet temperature or effectiveness makes
   * the streams cross. If {@link #isTemperatureProfileStored()} is false, the profile is calculated here with TP
   * flashes at the inlet pressure of each stream, so keep the result instead of calling this method repeatedly.
   * </p>
   *
   * @return temperature profile, or null before a steady run, for the dynamic model, or when no heat is transferred
   * @throws IllegalStateException if a flash on a heat curve fails
   */
  public HeatExchangerTemperatureProfile getTemperatureProfile() {
    if (dynamicModelEnabled || firstTime && getCalculationIdentifier() == null) {
      return null;
    }
    HeatExchangerTemperatureProfile stored = zoneProfile;
    if (stored != null) {
      return stored;
    }
    return duty == 0.0 ? null : profileBetweenInletsAndOutlets();
  }

  /**
   * Tells whether the last steady run calculated the temperatures inside the exchanger. This is so for a specified
   * approach or outlet and for the zone method. {@link #getTemperatureProfile()} is then free of cost.
   *
   * @return true when the profile is stored
   */
  public boolean isTemperatureProfileStored() {
    return !dynamicModelEnabled && zoneProfile != null;
  }

  /**
   * Explains why the last steady result is physically impossible, or why the specified approach cannot be reached.
   * Nothing is flashed, so the check is cheap.
   *
   * <p>
   * The outlets are compared with the other inlets. When the temperature profile is stored, the inside of the exchanger
   * is checked too. A specified effectiveness has no stored profile, so call {@link #getTemperatureProfile()} to see
   * whether it makes the streams cross inside.
   * </p>
   *
   * @return one sentence, or an empty text when no problem is found
   */
  public String getInfeasibilityReason() {
    if (dynamicModelEnabled || getCalculationIdentifier() == null) {
      return "";
    }
    if (isApproachOutOfReach()) {
      return String.format(Locale.ROOT,
          "%s transfers no heat: the specified approach is %.1f K, but the inlet temperatures differ by only %.1f K",
          getName(), deltaT, Math.abs(inStream[0].getTemperature() - inStream[1].getTemperature()));
    }
    if (duty == 0.0) {
      return "";
    }
    int hot = inStream[0].getTemperature() > inStream[1].getTemperature() ? 0 : 1;
    double hotInlet = inStream[hot].getTemperature("C");
    double hotOutlet = outStream[hot].getTemperature("C");
    double coldInlet = inStream[1 - hot].getTemperature("C");
    double coldOutlet = outStream[1 - hot].getTemperature("C");
    if (isHeatFlowReversed()) {
      return String.format(Locale.ROOT,
          "%s moves heat from the cold stream (inlet %.1f C) to the hot stream (inlet %.1f C, outlet %.1f C)",
          getName(), coldInlet, hotInlet, hotOutlet);
    }
    if (hotOutlet < coldInlet - APPROACH_TOLERANCE) {
      return String.format(Locale.ROOT, "%s cools the hot stream to %.1f C, below the cold inlet of %.1f C", getName(),
          hotOutlet, coldInlet);
    }
    if (coldOutlet > hotInlet + APPROACH_TOLERANCE) {
      return String.format(Locale.ROOT, "%s heats the cold stream to %.1f C, above the hot inlet of %.1f C", getName(),
          coldOutlet, hotInlet);
    }
    HeatExchangerTemperatureProfile stored = zoneProfile;
    double smallest = stored == null ? 0.0 : stored.getMinimumTemperatureDifference();
    if (smallest < -APPROACH_TOLERANCE) {
      return String.format(Locale.ROOT,
          "the streams in %s cross: the cold stream is %.1f K warmer than the hot stream "
              + "after %.0f %% of the heat, counted from the hot inlet",
          getName(), -smallest, 100.0 * stored.getMinimumTemperatureDifferencePosition());
    }
    return "";
  }

  /**
   * Calculates the mean heat capacity rate between the inlet and the calculated outlet of one side.
   *
   * @param side stream index
   * @return heat capacity rate [W/K]
   */
  private double outletCapacityRate(int side) {
    return Math.abs(duty) / Math.abs(outStream[side].getTemperature() - inStream[side].getTemperature());
  }

  /**
   * Gets the smallest temperature difference between the streams for the last steady result, inside the exchanger or at
   * an end. See {@link #getTemperatureProfile()} for the cost of this call.
   *
   * @return hot minus cold temperature [K], negative when the streams cross, or NaN without a profile
   * @throws IllegalStateException if a flash on a heat curve fails
   */
  public double getMinimumInternalTemperatureDifference() {
    HeatExchangerTemperatureProfile profile = getTemperatureProfile();
    return profile == null ? Double.NaN : profile.getMinimumTemperatureDifference();
  }

  /**
   * Returns the bulk utility composition parameter, or zero for ordinary mixtures.
   *
   * @param fluid stream fluid, which may be null during equipment setup
   * @return salinity [g/kg solution]
   */
  private static double utilitySalinity(SystemInterface fluid) {
    return fluid instanceof neqsim.thermo.system.SystemSeawater
        ? ((neqsim.thermo.system.SystemSeawater) fluid).getSalinity()
        : 0.0;
  }

  /**
   * Keeps the capacity-rate probe of a saline utility inside its liquid property envelope.
   *
   * @param fluid fluid whose heat-capacity rate is being estimated
   * @param oppositeTemperature opposite inlet temperature [K]
   * @return temperature for the existing secant heat-capacity approximation [K]
   * @throws IllegalStateException if the utility has no remaining temperature interval inside the model envelope
   */
  private static double capacityEvaluationTemperature(SystemInterface fluid, double oppositeTemperature) {
    if (!(fluid instanceof neqsim.thermo.system.SystemSeawater)) {
      return oppositeTemperature;
    }
    double limit = Math.max(273.15, Math.min(353.0, oppositeTemperature));
    if (Math.abs(limit - fluid.getTemperature()) < 1e-10
        && Math.abs(oppositeTemperature - fluid.getTemperature()) > 1e-10) {
      throw new IllegalStateException("Seawater capacity evaluation has no interval inside 273.15-353 K");
    }
    return limit;
  }

  /**
   * Publishes recoverable exchanger duty to the inherited calculated heat port.
   */
  private void publishHeatDuty() {
    if (getEnergyPort("heatDuty").isConnected()
        && getEnergyPort("heatDuty").getMode() == neqsim.process.equipment.stream.EnergyPortMode.CALCULATED) {
      getEnergyPort("heatDuty").setDuty(Math.abs(duty));
    }
    modeObservationPending = false;
  }

  /** {@inheritDoc} */
  @Override
  public double getDuty() {
    return duty;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    outStream[0].displayResult();
    outStream[1].displayResult();
  }

  /**
   * Gets UA: the given value, or the value that belongs to a specified approach or outlet temperature.
   *
   * @return UA [W/K]; NaN when no finite UA can give the specified outlets, because the streams touch or cross
   */
  public double getUAvalue() {
    return UAvalue;
  }

  /**
   * Select UA-based operation, clearing any prescribed effectiveness.
   *
   * @param UAvalue the UAvalue to set
   */
  public void setUAvalue(double UAvalue) {
    this.UAvalue = UAvalue;
    specifiedEffectiveness = null;
  }

  /**
   * Returns the counter-flow end-point log-mean temperature difference of the last calculation, the definition used by
   * most commercial simulators for rating a UA.
   *
   * <p>
   * The hot side is the stream with the higher inlet temperature. The terminal differences are hot inlet minus cold
   * outlet and hot outlet minus cold inlet. The value does not depend on the thermal model (NTU, specified outlet or
   * dynamic) used to obtain the outlet temperatures.
   * </p>
   *
   * @return the log-mean temperature difference in K, or NaN if the terminal differences are not both positive
   */
  public double getLogMeanTemperatureDifference() {
    if (inStream[0] == null || inStream[1] == null || outStream[0] == null || outStream[1] == null) {
      return Double.NaN;
    }
    boolean firstIsHot = inStream[0].getTemperature("K") >= inStream[1].getTemperature("K");
    int hot = firstIsHot ? 0 : 1;
    int cold = 1 - hot;
    double deltaT1 = inStream[hot].getTemperature("K") - outStream[cold].getTemperature("K");
    double deltaT2 = outStream[hot].getTemperature("K") - inStream[cold].getTemperature("K");
    if (!(deltaT1 > 0.0) || !(deltaT2 > 0.0)) {
      return Double.NaN;
    }
    if (Math.abs(deltaT1 - deltaT2) < 1e-6) {
      return 0.5 * (deltaT1 + deltaT2);
    }
    return (deltaT1 - deltaT2) / Math.log(deltaT1 / deltaT2);
  }

  /**
   * Returns the UA implied by the last duty and the end-point log-mean temperature difference, i.e. |duty| divided by
   * {@link #getLogMeanTemperatureDifference()}. For constant heat-capacity rates this equals the UA of the
   * effectiveness-NTU model; with condensing or strongly varying heat capacity the two differ, and the difference is a
   * measure of how non-linear the heat curve is.
   *
   * @return the end-point UA in W/K, or NaN if the log-mean temperature difference is undefined
   */
  public double getEndPointUA() {
    double lmtd = getLogMeanTemperatureDifference();
    if (Double.isNaN(lmtd) || lmtd <= 0.0) {
      return Double.NaN;
    }
    return Math.abs(duty) / lmtd;
  }

  /**
   * Getter for the field <code>guessOutTemperature</code>.
   *
   * @return a double
   */
  public double getGuessOutTemperature() {
    return guessOutTemperature;
  }

  /**
   * Setter for the field <code>guessOutTemperature</code>.
   *
   * @param guessOutTemperature a double
   */
  public void setGuessOutTemperature(double guessOutTemperature) {
    this.guessOutTemperature = guessOutTemperature;
    this.guessOutTemperatureUnit = "K";
  }

  /**
   * Setter for the field <code>guessOutTemperature</code>.
   *
   * @param guessOutTemperature a double
   * @param unit a String
   */
  public void setGuessOutTemperature(double guessOutTemperature, String unit) {
    this.guessOutTemperature = guessOutTemperature;
    this.guessOutTemperatureUnit = unit;
  }

  /** {@inheritDoc} */
  @Override
  protected boolean usesExternalMedium() {
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    // Both streams lie inside one adiabatic control volume. Their entropy changes already
    // include the effect of internal heat transfer. Reflashing at TP would lose wet quality.
    double entropy = 0.0;
    for (int i = 0; i < 2; i++) {
      inStream[i].getFluid().init(2);
      outStream[i].getFluid().init(2);
      entropy += outStream[i].getThermoSystem().getEntropy(unit) - inStream[i].getThermoSystem().getEntropy(unit);
    }
    return entropy;
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    double change = 0.0;
    for (int i = 0; i < 2; i++) {
      inStream[i].getFluid().init(2);
      outStream[i].getFluid().init(2);
      change += outStream[i].getThermoSystem().getExergy(surroundingTemperature, unit)
          - inStream[i].getThermoSystem().getExergy(surroundingTemperature, unit);
    }
    return change;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double mass = 0.0;

    for (int i = 0; i < 2; i++) {
      inStream[i].run();
      inStream[i].getFluid().init(3);
      outStream[i].run();
      outStream[i].getFluid().init(3);
      mass += outStream[i].getThermoSystem().getFlowRate(unit) - inStream[i].getThermoSystem().getFlowRate(unit);
    }
    return mass;
  }

  /** {@inheritDoc} */
  @Override
  public void runConditionAnalysis(ProcessEquipmentInterface refExchanger) {
    double heatBalanceError = 0.0;
    conditionAnalysisMessage += name + " condition analysis started/";
    HeatExchanger refEx = (HeatExchanger) refExchanger;
    for (int i = 0; i < 2; i++) {
      inStream[i].getFluid().initProperties();
      outStream[i].getFluid().initProperties();
      heatBalanceError += outStream[i].getThermoSystem().getEnthalpy() - inStream[i].getThermoSystem().getEnthalpy();

      if (Math.abs(refEx.getInStream(i).getTemperature("C")
          - getInStream(i).getTemperature("C")) > ConditionMonitorSpecifications.HXmaxDeltaT) {
        conditionAnalysisMessage += ConditionMonitorSpecifications.HXmaxDeltaT_ErrorMsg;
      } else if (Math.abs(refEx.getOutStream(i).getTemperature("C")
          - getOutStream(i).getTemperature("C")) > ConditionMonitorSpecifications.HXmaxDeltaT) {
        conditionAnalysisMessage += ConditionMonitorSpecifications.HXmaxDeltaT_ErrorMsg;
      }
    }
    heatBalanceError = heatBalanceError
        / (outStream[0].getThermoSystem().getEnthalpy() - inStream[0].getThermoSystem().getEnthalpy()) * 100.0;
    if (Math.abs(heatBalanceError) > 10.0) {
      String error = "Heat balance not fulfilled. Error: " + heatBalanceError + " ";
      conditionAnalysisMessage += error;
    } else {
      String error = "Heat balance ok. Enthalpy balance deviation: " + heatBalanceError + " %";
      conditionAnalysisMessage += error;
    }

    conditionAnalysisMessage += name + "/analysis ended/";

    // this.run();
    double duty1 = Math.abs(outStream[0].getThermoSystem().getEnthalpy() - inStream[0].getThermoSystem().getEnthalpy());
    double duty2 = Math.abs(outStream[1].getThermoSystem().getEnthalpy() - inStream[1].getThermoSystem().getEnthalpy());
    thermalEffectiveness = ((HeatExchanger) refExchanger).getThermalEffectiveness() * (duty1 + duty2) / 2.0
        / Math.abs(((HeatExchanger) refExchanger).getDuty());
    hotColdDutyBalance = duty1 / duty2;
  }

  /**
   * runConditionAnalysis.
   */
  public void runConditionAnalysis() {
    runConditionAnalysis(this);
  }

  /**
   * Getter for the field <code>thermalEffectiveness</code>.
   *
   * @return a double
   */
  public double getThermalEffectiveness() {
    return thermalEffectiveness;
  }

  /**
   * Specify Q/Qmax for the steady effectiveness-NTU calculation until {@link #setUAvalue(double)} is called.
   *
   * @param thermalEffectiveness fraction of limiting duty from zero to one
   * @throws IllegalArgumentException for non-finite or out-of-range fractions
   */
  public void setThermalEffectiveness(double thermalEffectiveness) {
    if (!Double.isFinite(thermalEffectiveness) || thermalEffectiveness < 0.0 || thermalEffectiveness > 1.0) {
      throw new IllegalArgumentException("Thermal effectiveness must be between zero and one");
    }
    specifiedEffectiveness = thermalEffectiveness;
    this.thermalEffectiveness = thermalEffectiveness;
  }

  /**
   * Getter for the field <code>flowArrangement</code>.
   *
   * @return String
   */
  public String getFlowArrangement() {
    return flowArrangement;
  }

  /**
   * Setter for the field <code>flowArrangement</code>.
   *
   * @param flowArrangement name of flow arrangement
   */
  public void setFlowArrangement(String flowArrangement) {
    this.flowArrangement = flowArrangement;
  }

  /**
   * Gets the design mode.
   *
   * @return SIZING or RATING
   */
  public DesignMode getDesignMode() {
    return designMode;
  }

  /**
   * Updates the rating calculator with current stream fluid properties. Extracts density, viscosity, Cp, and thermal
   * conductivity from both inlet streams.
   */
  private void updateRatingCalculatorFromStreams() {
    if (ratingCalculator == null) {
      return;
    }

    // Tube-side properties from stream 0 (process side)
    try {
      SystemInterface tubeFluid = inStream[0].getThermoSystem();
      tubeFluid.initProperties();
      double tubeDensity = tubeFluid.getDensity("kg/m3");
      double tubeViscosity = tubeFluid.getViscosity("kg/msec");
      double tubeCp = tubeFluid.getCp("J/kgK");
      double tubeConductivity = tubeFluid.getThermalConductivity("W/mK");
      double tubeMassFlow = tubeFluid.getFlowRate("kg/sec");
      boolean heating = outStream[0].getTemperature() > inStream[0].getTemperature();
      ratingCalculator.setTubeSideFluid(tubeDensity, tubeViscosity, tubeCp, tubeConductivity, tubeMassFlow, heating);
    } catch (Exception ex) {
      if (useRatingPressureDrop) {
        throw new IllegalStateException("Could not extract tube-side rating properties", ex);
      }
      // Use defaults if property extraction fails
    }

    // Shell-side properties from stream 1 (utility side)
    try {
      SystemInterface shellFluid = inStream[1].getThermoSystem();
      shellFluid.initProperties();
      double shellDensity = shellFluid.getDensity("kg/m3");
      double shellViscosity = shellFluid.getViscosity("kg/msec");
      double shellCp = shellFluid.getCp("J/kgK");
      double shellConductivity = shellFluid.getThermalConductivity("W/mK");
      double shellMassFlow = shellFluid.getFlowRate("kg/sec");
      ratingCalculator.setShellSideFluid(shellDensity, shellViscosity, shellCp, shellConductivity, shellMassFlow);
    } catch (Exception ex) {
      if (useRatingPressureDrop) {
        throw new IllegalStateException("Could not extract shell-side rating properties", ex);
      }
      // Use defaults if property extraction fails
    }
  }

  /**
   * Sets the design mode. In RATING mode, the exchanger computes UA from geometry and fluid properties instead of using
   * a user-supplied value.
   *
   * @param mode SIZING or RATING
   */
  public void setDesignMode(DesignMode mode) {
    this.designMode = mode;
  }

  /**
   * Gets the ThermalDesignCalculator used in rating mode.
   *
   * @return rating calculator, or null if not in rating mode or not yet run
   */
  public neqsim.process.mechanicaldesign.heatexchanger.ThermalDesignCalculator getRatingCalculator() {
    return ratingCalculator;
  }

  /**
   * Sets the ThermalDesignCalculator for rating mode. The caller should configure the calculator with geometry and
   * fluid properties before calling run().
   *
   * @param calculator configured thermal design calculator
   */
  public void setRatingCalculator(neqsim.process.mechanicaldesign.heatexchanger.ThermalDesignCalculator calculator) {
    this.ratingCalculator = calculator;
    this.designMode = DesignMode.RATING;
  }

  /**
   * Sets the heat transfer area for rating mode.
   *
   * @param area heat transfer area (m2)
   */
  public void setRatingArea(double area) {
    this.ratingArea = area;
  }

  /**
   * Gets the heat transfer area used in rating mode.
   *
   * @return area (m2)
   */
  public double getRatingArea() {
    return ratingArea;
  }

  /**
   * Enables coupled single-phase thermal-hydraulic rating. Stream 0 is the tube side and stream 1 is the shell side,
   * independently of which stream is hotter. Correlations use inlet properties; outlet states are PH-flashed at inlet
   * pressure minus the correlated loss. Rating area is based on the nominal outside tube surface. This mode requires a
   * rating calculator, positive area and the ordinary UA specification; fixed-temperature and delta-T specifications
   * are rejected. The default is false, preserving the existing thermal-only rating behavior.
   *
   * @param enabled true to apply correlated pressure drops in single-phase rating
   */
  public void setUseRatingPressureDrop(boolean enabled) {
    useRatingPressureDrop = enabled;
  }

  /**
   * Reports whether single-phase thermal-hydraulic rating is enabled.
   *
   * @return true when correlated rating pressure drops are applied
   */
  public boolean isUseRatingPressureDrop() {
    return useRatingPressureDrop;
  }

  /**
   * Runs a fixed-geometry single-phase rating and commits outlet states only after both flashes succeed. The heat
   * capacity rates are enthalpy secants across the inlet temperature interval, consistent with the legacy rating
   * calculation. This is a lumped rating approximation, not a segmented boiling or condensation model.
   *
   * @param id calculation identifier
   * @throws IllegalStateException if configuration, phase envelope or pressure budget is unsuitable
   */
  private void runThermalHydraulicRating(UUID id) {
    if (designMode != DesignMode.RATING || ratingCalculator == null || !Double.isFinite(ratingArea) || ratingArea <= 0.0
        || useDeltaT || getSpecification().equals("out stream") || getSpecification().equals("outTemperature")) {
      throw new IllegalStateException("Thermal-hydraulic rating requires RATING mode, calculator, positive outside "
          + "area and a UA specification without fixed outlet temperature or delta-T");
    }
    SystemInterface[] inlet = new SystemInterface[2];
    SystemInterface[] outlet = new SystemInterface[2];
    double[] inletEnthalpy = new double[2];
    for (int side = 0; side < 2; side++) {
      if (inStream[side] == null) {
        throw new IllegalStateException("Thermal-hydraulic rating requires both inlet streams");
      }
      inStream[side].run(id);
      inlet[side] = inStream[side].getThermoSystem();
      inlet[side].initProperties();
      requireSinglePhaseRatingState(inlet[side]);
      inletEnthalpy[side] = inlet[side].getEnthalpy();
      outlet[side] = inlet[side].clone();
    }
    updateRatingCalculatorFromStreams();
    ratingCalculator.calculateStrict();
    double calculatedU = ratingCalculator.getOverallU();
    double calculatedUA = calculatedU * ratingArea;
    if (!Double.isFinite(calculatedUA) || calculatedUA <= 0.0) {
      throw new IllegalStateException("Thermal-hydraulic rating produced invalid UA");
    }
    double[] drops = {ratingCalculator.getTubeSidePressureDropBar(), ratingCalculator.getShellSidePressureDropBar()};
    for (int side = 0; side < 2; side++) {
      double pressure = inlet[side].getPressure() - drops[side];
      if (!Double.isFinite(drops[side]) || drops[side] < 0.0 || !Double.isFinite(pressure) || pressure <= 0.0) {
        throw new IllegalStateException("Correlated pressure drop exhausts the inlet pressure on side " + side);
      }
      outlet[side].setPressure(pressure);
    }
    double temperatureDifference = inlet[0].getTemperature() - inlet[1].getTemperature();
    double calculatedNtu = 0.0;
    double effectiveness = 0.0;
    double heatFromTube = 0.0;
    if (Math.abs(temperatureDifference) > 1e-10) {
      double[] capacities = new double[2];
      for (int side = 0; side < 2; side++) {
        SystemInterface limit = inlet[side].clone();
        double evaluationTemperature = capacityEvaluationTemperature(limit, inlet[1 - side].getTemperature());
        limit.setTemperature(evaluationTemperature);
        new ThermodynamicOperations(limit).TPflashForModel();
        limit.initProperties();
        requireSinglePhaseRatingState(limit);
        if (limit.getPhase(0).getType() != inlet[side].getPhase(0).getType()) {
          throw new IllegalStateException("Rating temperature interval crosses a phase transition on side " + side);
        }
        capacities[side] = Math
            .abs((limit.getEnthalpy() - inletEnthalpy[side]) / (evaluationTemperature - inlet[side].getTemperature()));
        if (!Double.isFinite(capacities[side]) || capacities[side] <= 0.0) {
          throw new IllegalStateException("Thermal-hydraulic rating requires positive finite heat capacity rates");
        }
      }
      double minimumCapacity = Math.min(capacities[0], capacities[1]);
      double capacityRatio = minimumCapacity / Math.max(capacities[0], capacities[1]);
      calculatedNtu = calculatedUA / minimumCapacity;
      // The counterflow limit also removes the 0/0 singularity of the legacy shell-and-tube alias at Cr=1.
      effectiveness = Math.abs(capacityRatio - 1.0) < 1e-10 && !flowArrangement.equals("concentric tube paralellflow")
          ? calculatedNtu / (1.0 + calculatedNtu)
          : calcThermalEffectivenes(calculatedNtu, capacityRatio);
      heatFromTube = effectiveness * minimumCapacity * temperatureDifference;
      if (!Double.isFinite(heatFromTube) || !Double.isFinite(effectiveness) || effectiveness < 0.0
          || effectiveness > 1.0) {
        throw new IllegalStateException("Thermal-hydraulic rating produced invalid effectiveness or heat duty");
      }
    }
    for (int side = 0; side < 2; side++) {
      double targetEnthalpy = inletEnthalpy[side] + (side == 0 ? -heatFromTube : heatFromTube);
      new ThermodynamicOperations(outlet[side]).PHflash(targetEnthalpy);
      outlet[side].initProperties();
      requireSinglePhaseRatingState(outlet[side]);
      if (outlet[side].getPhase(0).getType() != inlet[side].getPhase(0).getType()) {
        throw new IllegalStateException("Thermal-hydraulic rating outlet changed phase on side " + side);
      }
      if (!Double.isFinite(outlet[side].getEnthalpy())
          || Math.abs(outlet[side].getEnthalpy() - targetEnthalpy) > 1e-5 * Math.max(1.0, Math.abs(targetEnthalpy))) {
        throw new IllegalStateException("Thermal-hydraulic rating outlet PH flash failed energy closure");
      }
    }
    for (int side = 0; side < 2; side++) {
      outStream[side].setThermoSystem(outlet[side]);
      outStream[side].setCalculationIdentifier(id);
    }
    ratingU = calculatedU;
    UAvalue = calculatedUA;
    NTU = calculatedNtu;
    thermalEffectiveness = effectiveness;
    duty = Math.abs(heatFromTube);
    hotColdDutyBalance = 1.0;
    firstTime = false;
    publishHeatDuty();
    updateLastState();
    setCalculationIdentifier(id);
  }

  /**
   * Checks the applicability of the inlet-property single-phase correlations.
   *
   * @param fluid fluid state to check
   * @throws IllegalStateException for multiphase, zero-flow or invalid transport states
   */
  private static void requireSinglePhaseRatingState(SystemInterface fluid) {
    double[] properties = {fluid.getFlowRate("kg/sec"), fluid.getDensity("kg/m3"), fluid.getViscosity("kg/msec"),
        fluid.getCp("J/kgK"), fluid.getThermalConductivity("W/mK"), fluid.getTemperature(), fluid.getPressure()};
    if (fluid.getNumberOfPhases() != 1) {
      throw new IllegalStateException("Thermal-hydraulic rating currently supports single-phase streams only");
    }
    for (double value : properties) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalStateException("Thermal-hydraulic rating requires positive finite flow and fluid properties");
      }
    }
  }

  /**
   * Gets the overall U value computed from rating mode correlations.
   *
   * @return overall U (W/(m2*K)), or 0 if not in rating mode
   */
  public double getRatingU() {
    return ratingU;
  }

  /**
   * Sets the number of shell passes for LMTD correction factor calculation.
   *
   * @param shellPasses number of shell passes (1, 2, 3, ...)
   */
  public void setShellPasses(int shellPasses) {
    this.shellPasses = shellPasses;
  }

  /**
   * Gets the number of shell passes.
   *
   * @return number of shell passes
   */
  public int getShellPasses() {
    return shellPasses;
  }

  /**
   * calcThermalEffectivenes.
   *
   * @param NTU a double
   * @param Cr a double
   * @return a double
   */
  public double calcThermalEffectivenes(double NTU, double Cr) {
    if (Cr == 0.0) {
      return 1.0 - Math.exp(-NTU);
    }
    if (flowArrangement.equals("concentric tube counterflow")) {
      if (Cr == 1.0) {
        return NTU / (1.0 + NTU);
      } else {
        return (1.0 - Math.exp(-NTU * (1 - Cr))) / (1.0 - Cr * Math.exp(-NTU * (1 - Cr)));
      }
    } else if (flowArrangement.equals("concentric tube paralellflow")) {
      return (1.0 - Math.exp(-NTU * (1 + Cr))) / ((1 + Cr));
    } else if (flowArrangement.equals("shell and tube")) {
      return (1.0 - Math.exp(-NTU * (1 - Cr))) / (1.0 - Cr * Math.exp(-NTU * (1 - Cr)));
    } else {
      return (1.0 - Math.exp(-NTU * (1 - Cr))) / (1.0 - Cr * Math.exp(-NTU * (1 - Cr)));
    }
  }

  /**
   * Convert a temperature from Kelvin to the requested unit.
   *
   * @param tK temperature in Kelvin
   * @param unit target unit, one of "K", "C", "F" or "R" (case-insensitive)
   * @return the temperature expressed in {@code unit}
   * @throws IllegalArgumentException if {@code unit} is not a supported temperature unit
   */
  private static double convertFromKelvin(double tK, String unit) {
    String u = unit.trim();
    if (u.equalsIgnoreCase("K")) {
      return tK;
    } else if (u.equalsIgnoreCase("C")) {
      return tK - 273.15;
    } else if (u.equalsIgnoreCase("F")) {
      return (tK - 273.15) * 9.0 / 5.0 + 32.0;
    } else if (u.equalsIgnoreCase("R")) {
      return tK * 1.8;
    }
    throw new IllegalArgumentException("Unsupported temperature unit: " + unit + " (use K, C, F or R).");
  }

  /**
   * Run an effectiveness-NTU fouling / UA-degradation screening sweep for the two connected inlet streams.
   *
   * <p>
   * For each supplied UA fraction the operating UA is taken as {@code cleanUA * fraction} (a fraction of 1.0 is the
   * clean exchanger; 0.75 represents a 25&#37; UA loss). The classic effectiveness-NTU method with constant
   * heat-capacity rates is applied: the hot and cold heat-capacity rates are estimated from the inlet streams, NTU = UA
   * / Cmin, the effectiveness follows the exchanger's {@link #getFlowArrangement() flow arrangement} via
   * {@link #calcThermalEffectivenes(double, double)}, and the cold- and hot-side outlet temperatures follow from an
   * energy balance. This is a side-effect-free screening call: the exchanger's own inlet/outlet streams and UA value
   * are not modified. It is intended for quick cooling-medium / seawater fouling studies where the cold-outlet (e.g.
   * cooling-medium supply) temperature as a function of UA loss is required.
   * </p>
   *
   * @param cleanUA the clean (unfouled) overall UA value in W/K
   * @param uaFractions the UA fractions to evaluate (each &ge; 0; 1.0 = clean); must be non-empty
   * @param temperatureUnit the unit for the reported temperatures ("K", "C", "F" or "R"); defaults to "K" when null or
   * blank
   * @return a {@link FoulingScreeningResult} with, per UA fraction, the cold- and hot-side outlet temperatures, the
   * thermal effectiveness, NTU and duty (W)
   * @throws IllegalStateException if both inlet streams have not been connected
   * @throws IllegalArgumentException if {@code uaFractions} is null or empty
   */
  public FoulingScreeningResult foulingScreening(double cleanUA, double[] uaFractions, String temperatureUnit) {
    if (inStream[0] == null || inStream[1] == null) {
      throw new IllegalStateException("HeatExchanger.foulingScreening requires both inlet streams "
          + "to be connected (use setFeedStream/setInStream).");
    }
    if (uaFractions == null || uaFractions.length == 0) {
      throw new IllegalArgumentException("HeatExchanger.foulingScreening requires at least one UA fraction.");
    }
    String unit = (temperatureUnit == null || temperatureUnit.trim().isEmpty()) ? "K" : temperatureUnit;

    inStream[0].run();
    inStream[1].run();
    SystemInterface sysA = inStream[0].getThermoSystem();
    SystemInterface sysB = inStream[1].getThermoSystem();

    SystemInterface hotSys;
    SystemInterface coldSys;
    if (sysA.getTemperature() >= sysB.getTemperature()) {
      hotSys = sysA;
      coldSys = sysB;
    } else {
      hotSys = sysB;
      coldSys = sysA;
    }
    double tHotInK = hotSys.getTemperature();
    double tColdInK = coldSys.getTemperature();
    double hHotIn = hotSys.getEnthalpy();
    double hColdIn = coldSys.getEnthalpy();
    double dTspan = Math.abs(tHotInK - tColdInK);

    // Full driving-temperature-difference enthalpy changes (signed) via TPflash on clones, so
    // latent heat (e.g. condensation of a cooled hydrocarbon) is captured. The heat-capacity rate
    // is the secant |dH|/dTspan, matching the definition used in HeatExchanger.run().
    SystemInterface hotAtColdIn = hotSys.clone();
    double hotProbeTemperature = capacityEvaluationTemperature(hotAtColdIn, tColdInK);
    hotAtColdIn.setTemperature(hotProbeTemperature);
    new ThermodynamicOperations(hotAtColdIn).TPflashForModel();
    hotAtColdIn.init(2);
    double dHhotFull = hotAtColdIn.getEnthalpy() - hHotIn;

    SystemInterface coldAtHotIn = coldSys.clone();
    double coldProbeTemperature = capacityEvaluationTemperature(coldAtHotIn, tHotInK);
    coldAtHotIn.setTemperature(coldProbeTemperature);
    new ThermodynamicOperations(coldAtHotIn).TPflashForModel();
    double dHcoldFull = coldAtHotIn.getEnthalpy() - hColdIn;

    double cHot = (dTspan > 0.0) ? Math.abs(dHhotFull / (hotProbeTemperature - tHotInK)) : 0.0;
    double cCold = (dTspan > 0.0) ? Math.abs(dHcoldFull / (coldProbeTemperature - tColdInK)) : 0.0;
    double cMin = Math.min(cHot, cCold);
    double cMax = Math.max(cHot, cCold);
    double cr = (cMax > 0.0) ? cMin / cMax : 0.0;

    // The stream with the smaller enthalpy change (Cmin) is the "set" stream in the
    // effectiveness-NTU balance; the other is solved by PHflash, mirroring HeatExchanger.run().
    boolean setIsHot = cHot <= cCold;
    double dHset = setIsHot ? dHhotFull : dHcoldFull;
    if (hotSys instanceof neqsim.thermo.system.SystemSeawater
        || coldSys instanceof neqsim.thermo.system.SystemSeawater) {
      dHset = (setIsHot ? -1.0 : 1.0) * cMin * dTspan;
    }
    SystemInterface sysSet = setIsHot ? hotSys : coldSys;
    SystemInterface sysCalc = setIsHot ? coldSys : hotSys;
    double hSetIn = setIsHot ? hHotIn : hColdIn;
    double hCalcIn = setIsHot ? hColdIn : hHotIn;

    FoulingScreeningResult result = new FoulingScreeningResult(uaFractions.length, unit);
    for (int i = 0; i < uaFractions.length; i++) {
      double frac = uaFractions[i];
      double ua = cleanUA * frac;
      double ntu = (cMin > 0.0) ? ua / cMin : 0.0;
      double eff = calcThermalEffectivenes(ntu, cr);
      double dE = eff * dHset;

      SystemInterface calcOut = sysCalc.clone();
      new ThermodynamicOperations(calcOut).PHflash(hCalcIn - dE, 0);
      SystemInterface setOut = sysSet.clone();
      new ThermodynamicOperations(setOut).PHflash(hSetIn + dE, 0);

      double tHotOutK = setIsHot ? setOut.getTemperature() : calcOut.getTemperature();
      double tColdOutK = setIsHot ? calcOut.getTemperature() : setOut.getTemperature();
      result.set(i, frac, convertFromKelvin(tColdOutK, unit), convertFromKelvin(tHotOutK, unit), eff, ntu,
          Math.abs(dE));
    }
    return result;
  }

  /**
   * Convenience overload of {@link #foulingScreening(double, double[], String)} that uses the exchanger's current
   * {@link #getUAvalue() UA value} as the clean UA and reports temperatures in degrees Celsius.
   *
   * @param uaFractions the UA fractions to evaluate (each &ge; 0; 1.0 = clean); must be non-empty
   * @return a {@link FoulingScreeningResult} with temperatures in &#176;C
   */
  public FoulingScreeningResult foulingScreening(double[] uaFractions) {
    return foulingScreening(getUAvalue(), uaFractions, "C");
  }

  /**
   * Convenience overload of {@link #foulingScreening(double, double[], String)} that builds an evenly spaced sweep of
   * UA fractions between {@code minFraction} and {@code maxFraction}.
   *
   * @param cleanUA the clean (unfouled) overall UA value in W/K
   * @param steps the number of UA fractions to generate (&ge; 2)
   * @param minFraction the smallest UA fraction (e.g. 0.5 for 50&#37; UA loss)
   * @param maxFraction the largest UA fraction (e.g. 1.0 for the clean exchanger)
   * @param temperatureUnit the unit for the reported temperatures ("K", "C", "F" or "R")
   * @return a {@link FoulingScreeningResult} for the generated sweep
   * @throws IllegalArgumentException if {@code steps} is less than 2
   */
  public FoulingScreeningResult foulingScreening(double cleanUA, int steps, double minFraction, double maxFraction,
      String temperatureUnit) {
    if (steps < 2) {
      throw new IllegalArgumentException("HeatExchanger.foulingScreening requires at least 2 steps to build a sweep.");
    }
    double[] fractions = new double[steps];
    for (int i = 0; i < steps; i++) {
      fractions[i] = minFraction + (maxFraction - minFraction) * i / (steps - 1);
    }
    return foulingScreening(cleanUA, fractions, temperatureUnit);
  }

  /**
   * Result of an effectiveness-NTU fouling / UA-degradation screening sweep.
   *
   * <p>
   * Holds, per evaluated UA fraction, the cold- and hot-side outlet temperatures (in the requested unit), the thermal
   * effectiveness, the NTU and the duty in watts. Produced by
   * {@link HeatExchanger#foulingScreening(double, double[], String)}.
   * </p>
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  public static class FoulingScreeningResult implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    private final double[] uaFraction;
    private final double[] coldOutletTemperature;
    private final double[] hotOutletTemperature;
    private final double[] effectiveness;
    private final double[] ntu;
    private final double[] duty;
    private final String temperatureUnit;

    /**
     * Constructor.
     *
     * @param size the number of UA fractions in the sweep
     * @param temperatureUnit the unit of the reported temperatures
     */
    FoulingScreeningResult(int size, String temperatureUnit) {
      this.uaFraction = new double[size];
      this.coldOutletTemperature = new double[size];
      this.hotOutletTemperature = new double[size];
      this.effectiveness = new double[size];
      this.ntu = new double[size];
      this.duty = new double[size];
      this.temperatureUnit = temperatureUnit;
    }

    /**
     * Store one evaluated point of the sweep.
     *
     * @param i the point index
     * @param uaFraction the UA fraction (1.0 = clean)
     * @param coldOutletTemperature the cold-side outlet temperature in {@link #getTemperatureUnit()}
     * @param hotOutletTemperature the hot-side outlet temperature in {@link #getTemperatureUnit()}
     * @param effectiveness the thermal effectiveness (0-1)
     * @param ntu the number of transfer units
     * @param duty the exchanger duty in W
     */
    void set(int i, double uaFraction, double coldOutletTemperature, double hotOutletTemperature, double effectiveness,
        double ntu, double duty) {
      this.uaFraction[i] = uaFraction;
      this.coldOutletTemperature[i] = coldOutletTemperature;
      this.hotOutletTemperature[i] = hotOutletTemperature;
      this.effectiveness[i] = effectiveness;
      this.ntu[i] = ntu;
      this.duty[i] = duty;
    }

    /**
     * Getter for the evaluated UA fractions.
     *
     * @return the UA fractions (1.0 = clean exchanger)
     */
    public double[] getUaFraction() {
      return uaFraction.clone();
    }

    /**
     * Getter for the cold-side outlet temperatures.
     *
     * @return the cold-side outlet temperatures in {@link #getTemperatureUnit()}
     */
    public double[] getColdOutletTemperature() {
      return coldOutletTemperature.clone();
    }

    /**
     * Getter for the hot-side outlet temperatures.
     *
     * @return the hot-side outlet temperatures in {@link #getTemperatureUnit()}
     */
    public double[] getHotOutletTemperature() {
      return hotOutletTemperature.clone();
    }

    /**
     * Getter for the thermal effectiveness values.
     *
     * @return the thermal effectiveness (0-1) for each UA fraction
     */
    public double[] getEffectiveness() {
      return effectiveness.clone();
    }

    /**
     * Getter for the NTU values.
     *
     * @return the number of transfer units for each UA fraction
     */
    public double[] getNtu() {
      return ntu.clone();
    }

    /**
     * Getter for the duty values.
     *
     * @return the exchanger duty in W for each UA fraction
     */
    public double[] getDuty() {
      return duty.clone();
    }

    /**
     * Getter for the temperature unit of the reported temperatures.
     *
     * @return the temperature unit ("K", "C", "F" or "R")
     */
    public String getTemperatureUnit() {
      return temperatureUnit;
    }

    /**
     * Serialize the screening result to JSON.
     *
     * @return a JSON representation of the sweep
     */
    public String toJson() {
      return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(this);
    }
  }

  /**
   * Getter for the field <code>hotColdDutyBalance</code>.
   *
   * @return a double
   */
  public double getHotColdDutyBalance() {
    return hotColdDutyBalance;
  }

  /**
   * Setter for the field <code>hotColdDutyBalance</code>.
   *
   * @param hotColdDutyBalance a double
   */
  public void setHotColdDutyBalance(double hotColdDutyBalance) {
    this.hotColdDutyBalance = hotColdDutyBalance;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new HXResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    HXResponse res = new HXResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  // ============================================================================
  // AutoSizeable Implementation (overrides Heater methods for two-stream HX)
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (inStream[0] == null || inStream[1] == null) {
      throw new IllegalStateException("Both inlet streams must be connected before auto-sizing heat exchanger");
    }

    // Calculate duty from heat transfer
    double calculatedDuty = Math.abs(this.duty);
    if (calculatedDuty <= 0) {
      calculatedDuty = 1000000.0; // Default 1 MW if duty not calculable
    }

    // Apply safety factor to duty
    double designDuty = calculatedDuty * safetyFactor;

    // Update instance field so constraint init picks it up
    this.designDuty = designDuty;

    // Initialize and calculate mechanical design
    HeatExchangerMechanicalDesign mechDesign = getMechanicalDesign();
    if (mechDesign != null) {
      mechDesign.maxDesignDuty = designDuty;
      mechDesign.calcDesign();
    }

    // Reinitialize capacity constraints with the new design values
    initializeHxCapacityConstraints();

    // Mark as auto-sized (don't call super.autoSize as it will fail on inStream check)
    setAutoSized(true);
  }

  /**
   * Sets the autoSized flag. Protected to allow subclass access.
   *
   * @param autoSized true if equipment has been auto-sized
   */
  protected void setAutoSized(boolean autoSized) {
    // Access parent's autoSized field via reflection or use a setter
    // For now, we track our own state since HeatExchanger has different streams
    this.hxAutoSized = autoSized;
  }

  /** Internal auto-sized flag for heat exchanger. */
  private boolean hxAutoSized = false;

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return hxAutoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Heat Exchanger Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(isAutoSized()).append("\n");
    sb.append("Flow Arrangement: ").append(flowArrangement).append("\n");

    if (inStream[0] != null && inStream[1] != null) {
      sb.append("\n--- Hot Side (Stream 0) ---\n");
      sb.append("Inlet Temperature: ").append(String.format(Locale.US, "%.2f C", inStream[0].getTemperature("C")))
          .append("\n");
      sb.append("Outlet Temperature: ").append(String.format(Locale.US, "%.2f C", outStream[0].getTemperature("C")))
          .append("\n");
      sb.append("Flow Rate: ").append(String.format(Locale.US, "%.3f kg/s", inStream[0].getFlowRate("kg/sec")))
          .append("\n");

      sb.append("\n--- Cold Side (Stream 1) ---\n");
      sb.append("Inlet Temperature: ").append(String.format(Locale.US, "%.2f C", inStream[1].getTemperature("C")))
          .append("\n");
      sb.append("Outlet Temperature: ").append(String.format(Locale.US, "%.2f C", outStream[1].getTemperature("C")))
          .append("\n");
      sb.append("Flow Rate: ").append(String.format(Locale.US, "%.3f kg/s", inStream[1].getFlowRate("kg/sec")))
          .append("\n");

      sb.append("\n--- Heat Transfer ---\n");
      sb.append("Duty: ").append(String.format(Locale.US, "%.2f kW", duty / 1000.0)).append("\n");
      sb.append("UA Value: ").append(String.format(Locale.US, "%.2f W/K", UAvalue)).append("\n");
      sb.append("Thermal Effectiveness: ").append(String.format(Locale.US, "%.3f", thermalEffectiveness)).append("\n");

      // Calculate LMTD
      double hotIn = inStream[0].getTemperature("K");
      double hotOut = outStream[0].getTemperature("K");
      double coldIn = inStream[1].getTemperature("K");
      double coldOut = outStream[1].getTemperature("K");
      double deltaT1 = hotIn - coldOut;
      double deltaT2 = hotOut - coldIn;
      double lmtd = (Math.abs(deltaT1 - deltaT2) < 1e-6) ? (deltaT1 + deltaT2) / 2.0
          : (deltaT1 - deltaT2) / Math.log(deltaT1 / deltaT2);
      sb.append("LMTD: ").append(String.format(Locale.US, "%.2f K", lmtd)).append("\n");

      HeatExchangerMechanicalDesign mechDesign = getMechanicalDesign();
      if (mechDesign != null) {
        sb.append("\n--- Mechanical Design ---\n");
        sb.append("Max Design Duty: ").append(String.format(Locale.US, "%.2f kW", mechDesign.maxDesignDuty / 1000.0))
            .append("\n");
        sb.append("Duty Utilization: ")
            .append(String.format(Locale.US, "%.1f%%", Math.abs(duty) / mechDesign.maxDesignDuty * 100)).append("\n");
      }
    }

    return sb.toString();
  }

  /**
   * Selects the approach temperature as specification.
   *
   * @param useDeltaT true to calculate from the approach temperature
   */
  public void setUseDeltaT(boolean useDeltaT) {
    this.useDeltaT = useDeltaT;
  }

  /**
   * Gets the specified approach temperature.
   *
   * @return smallest temperature difference between the streams [K]
   */
  public double getDeltaT() {
    return deltaT;
  }

  /**
   * Specifies the approach temperature, the smallest temperature difference between the streams at the ends and inside
   * the exchanger. The duty, both outlets and UA are calculated from it. The run fails if the value is negative. If it
   * is larger than the difference between the inlet temperatures, no heat is transferred and {@link #solved()} is
   * false.
   *
   * @param deltaT approach temperature [K]
   */
  public void setDeltaT(double deltaT) {
    useDeltaT = true;
    this.deltaT = deltaT;
  }

  /**
   * Observes temperatures, flows and duty with features for the initialized execution mode.
   *
   * <p>
   * Thermal mode reports wall temperature in K. Steady mode retains the configured UA in W/K and finite thermal
   * effectiveness when available. Initialize the newly selected mode before capturing feature names or values.
   * </p>
   *
   * @return mode-specific operating observations, preserving feature order across subsequent thermal steps
   * @throws IllegalStateException if a mode change still needs a completed calculation
   */
  @Override
  public StateVector getStateVector() {
    if (modeObservationPending || (dynamicModelEnabled && thermalState == null)) {
      throw new IllegalStateException("Initialize the selected exchanger mode before observing its state vector");
    }
    StateVector state = new StateVector();

    // Hot side temperatures
    if (inStream[0] != null) {
      state.add("hot_inlet_temp", inStream[0].getTemperature("K"), 200.0, 600.0, "K");
      state.add("hot_flow", inStream[0].getFlowRate("kg/sec"), 0.0, 500.0, "kg/s");
    }
    if (outStream[0] != null) {
      state.add("hot_outlet_temp", outStream[0].getTemperature("K"), 200.0, 600.0, "K");
    }

    // Cold side temperatures
    if (inStream[1] != null) {
      state.add("cold_inlet_temp", inStream[1].getTemperature("K"), 200.0, 600.0, "K");
      state.add("cold_flow", inStream[1].getFlowRate("kg/sec"), 0.0, 500.0, "kg/s");
    }
    if (outStream[1] != null) {
      state.add("cold_outlet_temp", outStream[1].getTemperature("K"), 200.0, 600.0, "K");
    }

    // Performance
    state.add("duty", getDuty() / 1000.0, 0.0, 100000.0, "kW");
    if (dynamicModelEnabled) {
      state.add("wall_temperature", getWallTemperature(), 200.0, 600.0, "K");
    } else {
      state.add("ua_value", getUAvalue(), 0.0, 100000.0, "W/K");
      if (Double.isFinite(getThermalEffectiveness())) {
        state.add("effectiveness", getThermalEffectiveness(), 0.0, 1.0, "fraction");
      }
    }

    return state;
  }

  /**
   * Creates a new Builder for constructing a HeatExchanger with a fluent API.
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * HeatExchanger hx = HeatExchanger.builder("E-100").hotStream(hotFeed).coldStream(coldFeed).UAvalue(5000.0)
   *     .flowArrangement("counterflow").build();
   * </pre>
   *
   * @param name the name of the heat exchanger
   * @return a new Builder instance
   */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /**
   * Sets the design duty for capacity calculations.
   *
   * @param duty design duty in Watts
   */
  public void setDesignDuty(double duty) {
    this.designDuty = duty;
    initializeHxCapacityConstraints();
  }

  /**
   * Gets the design duty.
   *
   * @return design duty in Watts
   */
  public double getDesignDuty() {
    return designDuty;
  }

  /**
   * Sets the design UA value for capacity calculations.
   *
   * @param uaValue design UA value in W/K
   */
  public void setDesignUAValue(double uaValue) {
    this.designUAValue = uaValue;
    initializeHxCapacityConstraints();
  }

  /**
   * Gets the design UA value.
   *
   * @return design UA value in W/K
   */
  public double getDesignUAValue() {
    return designUAValue;
  }

  /**
   * Sets the minimum approach temperature.
   *
   * @param temperature minimum approach temperature in K
   */
  public void setMinApproachTemperature(double temperature) {
    this.minApproachTemperature = temperature;
    initializeHxCapacityConstraints();
  }

  /**
   * Gets the minimum approach temperature.
   *
   * @return minimum approach temperature in K
   */
  public double getMinApproachTemperature() {
    return minApproachTemperature;
  }

  /**
   * Sets the maximum shell-side pressure drop.
   *
   * @param pressureDrop maximum pressure drop in bar
   */
  public void setMaxShellPressureDrop(double pressureDrop) {
    this.maxShellPressureDrop = pressureDrop;
    initializeHxCapacityConstraints();
  }

  /**
   * Sets the maximum tube-side pressure drop.
   *
   * @param pressureDrop maximum pressure drop in bar
   */
  public void setMaxTubePressureDrop(double pressureDrop) {
    this.maxTubePressureDrop = pressureDrop;
    initializeHxCapacityConstraints();
  }

  /**
   * Calculates the current approach temperature.
   *
   * @return current approach temperature in K
   */
  public double getApproachTemperature() {
    if (inStream[0] == null || inStream[1] == null || outStream[0] == null || outStream[1] == null) {
      return Double.MAX_VALUE;
    }
    double hotOut = outStream[0].getTemperature("K");
    double coldIn = inStream[1].getTemperature("K");
    double hotIn = inStream[0].getTemperature("K");
    double coldOut = outStream[1].getTemperature("K");

    // For counterflow: min of (hot_out - cold_in) and (hot_in - cold_out)
    // For parallel flow: (hot_out - cold_out)
    if (flowArrangement.contains("counter")) {
      return Math.min(hotOut - coldIn, hotIn - coldOut);
    } else {
      return hotOut - coldOut;
    }
  }

  /**
   * Initialize heat exchanger specific capacity constraints.
   */
  private void initializeHxCapacityConstraints() {
    hxCapacityConstraints.clear();

    // Duty utilization constraint
    if (designDuty > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint dutyConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "dutyUtilization", "W", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN);
      dutyConstraint.setDesignValue(designDuty);
      dutyConstraint.setDescription("Heat duty utilization");
      dutyConstraint.setValueSupplier(() -> Math.abs(this.duty));
      hxCapacityConstraints.put("dutyUtilization", dutyConstraint);
    }

    // UA utilization constraint
    if (designUAValue > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint uaConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "uaUtilization", "W/K", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      uaConstraint.setDesignValue(designUAValue);
      uaConstraint.setDescription("UA value utilization");
      uaConstraint.setValueSupplier(() -> this.UAvalue);
      hxCapacityConstraints.put("uaUtilization", uaConstraint);
    }

    // Approach temperature is a minimum constraint: utilization = minimum approach / actual approach.
    // A zero or negative approach (temperature cross) reads as the maximum utilization.
    if (minApproachTemperature > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint approachConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "approachTemperature", "K", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      approachConstraint.setMinValue(minApproachTemperature);
      approachConstraint.setDescription("Minimum temperature approach");
      approachConstraint.setValueSupplier(this::getApproachTemperature);
      hxCapacityConstraints.put("approachTemperature", approachConstraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityAnalysisEnabled() {
    return hxCapacityAnalysisEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void setCapacityAnalysisEnabled(boolean enabled) {
    this.hxCapacityAnalysisEnabled = enabled;
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    return java.util.Collections.unmodifiableMap(hxCapacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : hxCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        double util = constraint.getUtilization();
        if (util > maxUtil) {
          maxUtil = util;
          bottleneck = constraint;
        }
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : hxCapacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : hxCapacityConstraints.values()) {
      if (constraint.isEnabled()
          && constraint.getType() == neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD
          && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : hxCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        maxUtil = Math.max(maxUtil, constraint.getUtilization());
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    hxCapacityConstraints.put(constraint.getName(), constraint);
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return hxCapacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    hxCapacityConstraints.clear();
  }

  // ============ Dynamic Simulation Getters/Setters ============

  /**
   * Gets the metal wall mass used in the dynamic heat exchanger model.
   *
   * @return wall mass in kg
   */
  public double getWallMass() {
    return wallMass;
  }

  /**
   * Sets the metal wall mass for the dynamic heat exchanger model.
   *
   * @param wallMass wall mass in kg (must be non-negative)
   */
  public void setWallMass(double wallMass) {
    this.wallMass = Math.max(0.0, wallMass);
  }

  /**
   * Gets the metal wall specific heat capacity.
   *
   * @return wall Cp in J/(kg*K)
   */
  public double getWallCp() {
    return wallCp;
  }

  /**
   * Sets the metal wall specific heat capacity.
   *
   * @param wallCp specific heat in J/(kg*K)
   */
  public void setWallCp(double wallCp) {
    this.wallCp = wallCp;
  }

  /**
   * Gets the current metal wall temperature (dynamic state variable).
   *
   * @return wall temperature in Kelvin (NaN if not yet initialized)
   */
  public double getWallTemperature() {
    return wallTemperature;
  }

  /**
   * Sets the metal wall temperature.
   *
   * @param wallTemperature wall temperature in Kelvin
   */
  public void setWallTemperature(double wallTemperature) {
    this.wallTemperature = wallTemperature;
  }

  /**
   * Gets the shell-side holdup volume.
   *
   * @return shell holdup volume in m3
   */
  public double getShellHoldupVolume() {
    return shellHoldupVolume;
  }

  /**
   * Sets the shell-side holdup volume.
   *
   * @param shellHoldupVolume volume in m3
   */
  public void setShellHoldupVolume(double shellHoldupVolume) {
    this.shellHoldupVolume = Math.max(0.0, shellHoldupVolume);
  }

  /**
   * Gets the tube-side holdup volume.
   *
   * @return tube holdup volume in m3
   */
  public double getTubeHoldupVolume() {
    return tubeHoldupVolume;
  }

  /**
   * Sets the tube-side holdup volume.
   *
   * @param tubeHoldupVolume volume in m3
   */
  public void setTubeHoldupVolume(double tubeHoldupVolume) {
    this.tubeHoldupVolume = Math.max(0.0, tubeHoldupVolume);
  }

  /**
   * Gets the shell-side heat transfer coefficient.
   *
   * @return heat transfer coefficient in W/(m2*K)
   */
  public double getShellSideHtc() {
    return shellSideHtc;
  }

  /**
   * Sets the shell-side heat transfer coefficient.
   *
   * @param shellSideHtc heat transfer coefficient in W/(m2*K)
   */
  public void setShellSideHtc(double shellSideHtc) {
    this.shellSideHtc = shellSideHtc;
  }

  /**
   * Gets the tube-side heat transfer coefficient.
   *
   * @return heat transfer coefficient in W/(m2*K)
   */
  public double getTubeSideHtc() {
    return tubeSideHtc;
  }

  /**
   * Sets the tube-side heat transfer coefficient.
   *
   * @param tubeSideHtc heat transfer coefficient in W/(m2*K)
   */
  public void setTubeSideHtc(double tubeSideHtc) {
    this.tubeSideHtc = tubeSideHtc;
  }

  /**
   * Gets the heat transfer area used in the dynamic model.
   *
   * @return heat transfer area in m2
   */
  public double getHeatTransferArea() {
    return heatTransferArea;
  }

  /**
   * Sets the heat transfer area for the dynamic model.
   *
   * @param heatTransferArea area in m2
   */
  public void setHeatTransferArea(double heatTransferArea) {
    this.heatTransferArea = Math.max(0.0, heatTransferArea);
  }

  /**
   * Returns whether the dynamic heat exchanger model is enabled.
   *
   * @return true if dynamic model is active
   */
  public boolean isDynamicModelEnabled() {
    return dynamicModelEnabled;
  }

  /**
   * Enables imposed inlet pressures on both single-phase circuits. Configure before initialization or call run() again.
   * Each cell retains its mass and has equal inlet and outlet mass flow. Its compliant volume follows the EOS. The
   * enthalpy balance uses the previous cell volume times the imposed pressure increment in Pa. This first-order
   * approximation assumes uniform pressure per circuit and does not model rigid-volume hydraulics or pressure loss.
   *
   * @param enabled true to allow varying pressure at fixed composition, false for fixed pressure (default)
   */
  public void setThermalVariablePressureEnabled(boolean enabled) {
    thermalVariablePressureEnabled = enabled;
  }

  /**
   * Reports the pressure boundary condition used for thermal dynamics.
   *
   * @return true for imposed variable pressure
   */
  public boolean isThermalVariablePressureEnabled() {
    return thermalVariablePressureEnabled;
  }

  /**
   * Returns the number of axial thermal cells.
   *
   * @return cell count; one is the original mixed model
   */
  public int getThermalCellCount() {
    return thermalCellCount == 0 ? 1 : thermalCellCount;
  }

  /**
   * Selects equal-area counterflow cells for thermal mode. Changing the count after initialization requires a new
   * {@link #run()} before the next transient interval.
   *
   * @param count number of cells, from 1 through 32
   * @throws IllegalArgumentException if the count is outside the supported range
   */
  public void setThermalCellCount(int count) {
    if (count < 1 || count > 32) {
      throw new IllegalArgumentException("Thermal cell count must be between 1 and 32");
    }
    thermalCellCount = count;
  }

  /**
   * Returns whether the thermal cells accept several equilibrium phases.
   *
   * @return true if the homogeneous-equilibrium thermal model is selected
   */
  public boolean isThermalPhaseEquilibriumEnabled() {
    return thermalPhaseEquilibriumEnabled;
  }

  /**
   * Selects the homogeneous-equilibrium thermal model for condensing or evaporating streams.
   *
   * <p>
   * Each cell keeps the overall inlet composition and pressure and is flashed to phase equilibrium at its temperature,
   * so its specific enthalpy includes latent heat. All phases leave a cell together: slip, liquid accumulation,
   * drainage and pressure drop are not modelled. The cell masses stay at their initialized nominal values. The default
   * (false) keeps the single-phase contract and rejects any phase change. Changing the selection after initialization
   * requires a new {@link #run()} before the next transient interval.
   * </p>
   *
   * @param enabled true to accept equilibrium phase change in the thermal cells
   */
  public void setThermalPhaseEquilibriumEnabled(boolean enabled) {
    thermalPhaseEquilibriumEnabled = enabled;
  }

  /**
   * Returns whether the second-order cell scheme is selected.
   *
   * @return true if the film temperature blends the upstream and cell temperatures
   */
  public boolean isThermalSecondOrderCellsEnabled() {
    return thermalSecondOrderCellsEnabled;
  }

  /**
   * Selects the second-order counterflow cell scheme.
   *
   * <p>
   * The default scheme drives the film heat transfer of a cell with the cell (outlet) temperature. It is monotone but
   * first-order accurate in the number of cells. The second-order scheme uses the weighted temperature
   * {@code w * T_upstream + (1 - w) * T_cell} with {@code w = min(0.5, 0.5 * m * cp / G)}, where {@code m} is the mass
   * flow, {@code cp} the inlet heat capacity and {@code G} the film conductance of one cell. The weight is 0.5
   * (arithmetic mean) for well-resolved cells and falls to zero at low flow, so a stagnant cell relaxes to its wall
   * temperature and an outlet cannot overshoot the wall. The stored energy and the first-law receipt are unchanged.
   * Changing the selection after initialization requires a new {@link #run()} before the next transient interval.
   * </p>
   *
   * @param enabled true to select the second-order scheme
   */
  public void setThermalSecondOrderCellsEnabled(boolean enabled) {
    thermalSecondOrderCellsEnabled = enabled;
  }

  /**
   * Selects the thermal execution mode on this existing equipment. Enabling uses the same mixed-fluid and wall enthalpy
   * equations in steady initialization and transient integration; disabling restores the default steady specification.
   * Changing mode clears thermal inventory and steady caches while preserving streams, ports and tags. On the first
   * transient call, inventory starts from the published outlet temperatures. Calling run() explicitly establishes the
   * lumped steady equilibrium. External heat boundaries are rejected before any mode change.
   *
   * @param enabled true to enable
   */
  public void setDynamicModelEnabled(boolean enabled) {
    if (dynamicModelEnabled == enabled) {
      return;
    }
    if (enabled) {
      requireInternalThermalPort();
    }
    dynamicModelEnabled = enabled;
    modeObservationPending = true;
    setCalculateSteadyState(!enabled);
    thermalState = null;
    stepStart = null;
    lastPhysicalId = null;
    lastBalance = null;
    firstTime = true;
    lastFlowRate = Double.NaN;
    NTU = Double.NaN;
    thermalEffectiveness = Double.NaN;
  }

  /**
   * Builder class for constructing HeatExchanger instances with a fluent API.
   *
   * <p>
   * Provides a readable and maintainable way to construct heat exchangers with hot and cold stream configurations,
   * thermal specifications, and flow arrangements.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class Builder {
    private final String name;
    private StreamInterface hotStream = null;
    private StreamInterface coldStream = null;
    private double uaValue = 500.0;
    private Double thermalEffectiveness;
    private double deltaT = -1.0;
    private double outTemperature = -1.0;
    private String outTemperatureUnit = "K";
    private int outStreamSpecificationNumber = -1;
    private String flowArrangement = "concentric tube counterflow";
    private double guessOutTemperature = 273.15 + 130.0;
    private String guessOutTemperatureUnit = "K";

    /**
     * Creates a new Builder with the specified heat exchanger name.
     *
     * @param name the name of the heat exchanger
     */
    public Builder(String name) {
      this.name = name;
    }

    /**
     * Sets the hot side inlet stream (stream index 0).
     *
     * @param stream the hot side inlet stream
     * @return this builder for chaining
     */
    public Builder hotStream(StreamInterface stream) {
      this.hotStream = stream;
      return this;
    }

    /**
     * Sets the cold side inlet stream (stream index 1).
     *
     * @param stream the cold side inlet stream
     * @return this builder for chaining
     */
    public Builder coldStream(StreamInterface stream) {
      this.coldStream = stream;
      return this;
    }

    /**
     * Sets the overall heat transfer coefficient times area (UA value) in W/K.
     *
     * @param ua the UA value in W/K
     * @return this builder for chaining
     */
    public Builder UAvalue(double ua) {
      this.uaValue = ua;
      return this;
    }

    /**
     * Sets the thermal effectiveness (0.0-1.0).
     *
     * @param effectiveness thermal effectiveness fraction
     * @return this builder for chaining
     */
    public Builder thermalEffectiveness(double effectiveness) {
      this.thermalEffectiveness = effectiveness;
      return this;
    }

    /**
     * Sets the approach temperature difference (minimum temperature difference).
     *
     * @param deltaT temperature difference in Kelvin
     * @return this builder for chaining
     */
    public Builder deltaT(double deltaT) {
      this.deltaT = deltaT;
      return this;
    }

    /**
     * Sets the outlet temperature for a specified stream.
     *
     * @param temperature outlet temperature value
     * @param unit temperature unit ("K", "C", or "F")
     * @param streamNumber 0 for hot stream, 1 for cold stream
     * @return this builder for chaining
     */
    public Builder outTemperature(double temperature, String unit, int streamNumber) {
      this.outTemperature = temperature;
      this.outTemperatureUnit = unit;
      this.outStreamSpecificationNumber = streamNumber;
      return this;
    }

    /**
     * Sets the flow arrangement type.
     *
     * @param arrangement flow arrangement (e.g., "counterflow", "parallel flow", "concentric tube counterflow", "cross
     * flow")
     * @return this builder for chaining
     */
    public Builder flowArrangement(String arrangement) {
      this.flowArrangement = arrangement;
      return this;
    }

    /**
     * Sets an initial guess for outlet temperature to help convergence.
     *
     * @param temperature guess temperature value
     * @param unit temperature unit ("K", "C", or "F")
     * @return this builder for chaining
     */
    public Builder guessOutTemperature(double temperature, String unit) {
      this.guessOutTemperature = temperature;
      this.guessOutTemperatureUnit = unit;
      return this;
    }

    /**
     * Builds and returns the configured HeatExchanger instance.
     *
     * @return a new HeatExchanger instance with the specified configuration
     * @throws IllegalStateException if required streams are not set
     */
    public HeatExchanger build() {
      if (hotStream == null) {
        throw new IllegalStateException("Hot stream must be set. Use hotStream(stream)");
      }

      HeatExchanger hx;
      if (coldStream != null) {
        hx = new HeatExchanger(name, hotStream, coldStream);
      } else {
        hx = new HeatExchanger(name, hotStream);
      }

      hx.setUAvalue(uaValue);
      hx.setFlowArrangement(flowArrangement);
      hx.guessOutTemperature = guessOutTemperature;
      hx.guessOutTemperatureUnit = guessOutTemperatureUnit;

      if (thermalEffectiveness != null) {
        hx.setThermalEffectiveness(thermalEffectiveness);
      }

      if (deltaT > 0) {
        hx.setUseDeltaT(true);
        hx.setDeltaT(deltaT);
      }

      if (outStreamSpecificationNumber >= 0 && outTemperature > 0) {
        hx.setOutletTemperature(outTemperature);
      }

      return hx;
    }
  }

  /**
   * Copies all equipment and thermal state with a fresh independent participant identity.
   *
   * @return independent deep copy
   */
  public HeatExchanger copy() {
    HeatExchanger result = SerializationUtils.clone(this);
    result.transientIdentity = UUID.randomUUID().toString();
    return result;
  }

  /**
   * Rejects external heat boundaries before changing the physical model or live state.
   *
   * @throws IllegalArgumentException if the heat port is externally connected or specified
   */
  private void requireInternalThermalPort() {
    if (!hasOnlyInternalCalculatedEnergyPort("heatDuty")) {
      throw new IllegalArgumentException("Closed two-fluid dynamics requires its internal calculated heatDuty port");
    }
  }

  /**
   * Solves the lumped steady equations and initializes the nominal-mass inventories without advancing time.
   *
   * @param id calculation identity
   * @throws IllegalArgumentException if configuration or inlet states are unsupported
   * @throws IllegalStateException if the nonlinear thermal balance does not converge
   */
  private void runThermalSteadyState(UUID id) {
    validateThermalConfiguration();
    SystemInterface[] fluids = inletWorkspaces();
    ThermalState initial = initialState(fluids);
    Evaluation result = solve(fluids, initial, Double.POSITIVE_INFINITY);
    int cells = getThermalCellCount();
    double[] mass = new double[2 * cells];
    for (int side = 0; side < 2; side++) {
      double volume = side == 0 ? getShellHoldupVolume() : getTubeHoldupVolume();
      for (int cell = 0; cell < cells; cell++) {
        int node = side * cells + cell;
        mass[node] = volume / cells * result.fluids[node].getDensity("kg/m3");
      }
    }
    ThermalState initialized = new ThermalState(result.temperatures, result.enthalpies, mass, initial.signatures,
        structuralConfiguration(), thermalVariablePressureEnabled ? result.fluids : null);
    publish(result, id);
    thermalState = initialized;
    stepStart = null;
    lastPhysicalId = null;
    lastBalance = null;
  }

  /**
   * Advances one implicit interval, or refines the same UUID from its retained start state.
   *
   * @param dt finite positive timestep in seconds
   * @param id non-null physical timestep identity; use a new identity for the next interval
   * @throws IllegalArgumentException if inputs, identity or fixed-inventory assumptions are invalid
   * @throws IllegalStateException if the nonlinear thermal balance does not converge
   */
  @Override
  public void runTransient(double dt, UUID id) {
    if (!Double.isFinite(dt) || dt <= 0.0 || id == null) {
      throw new IllegalArgumentException("A finite positive timestep and physical UUID are required");
    }
    if (!dynamicModelEnabled) {
      run(id);
      increaseTime(dt);
      return;
    }
    validateThermalConfiguration();
    SystemInterface[] fluids = inletWorkspaces();
    boolean repeated = id.equals(lastPhysicalId);
    if (repeated && Double.compare(dt, lastStepSeconds) != 0) {
      throw new IllegalArgumentException("One physical UUID cannot identify different interval durations");
    }
    ThermalState start = repeated ? stepStart : thermalState;
    if (start == null) {
      start = initialState(fluids);
    }
    requireSameInventory(start, fluids);
    Evaluation result = solve(fluids, start, dt);
    double oldEnergy = start.energy();
    ThermalState accepted = new ThermalState(result.temperatures, result.enthalpies, start.mass, start.signatures,
        start.structure, thermalVariablePressureEnabled ? result.fluids : null);
    double boundaryPower = 0.0;
    for (int side = 0; side < 2; side++) {
      boundaryPower += getInStream(side).getFlowRate("kg/sec")
          * (fluids[side].getEnthalpy("J/kg") - result.enthalpies[outletNode(side, getThermalCellCount())]);
    }
    double pressureWork = 0.0;
    if (thermalVariablePressureEnabled) {
      for (int node = 0; node < start.mass.length; node++) {
        pressureWork += start.pressureWork(node, fluids[node / getThermalCellCount()]);
      }
    }
    Balance receipt = new Balance(oldEnergy, accepted.energy(), dt * boundaryPower, dt, pressureWork,
        thermalVariablePressureEnabled);
    double startTime = repeated ? stepStartTime : getTime();
    if (!Double.isFinite(startTime + dt) || !Double.isFinite(receipt.getResidualJ())) {
      throw new IllegalArgumentException("Thermal interval overflows the finite clock or first-law receipt");
    }
    publish(result, id);
    thermalState = accepted;
    stepStart = start;
    lastPhysicalId = id;
    lastStepSeconds = dt;
    stepStartTime = startTime;
    lastBalance = receipt;
    setTime(startTime + dt);
  }

  /**
   * Returns the last accepted interval's thermal enthalpy accumulation receipt.
   *
   * @return immutable receipt, or null before the first transient interval
   */
  public Balance getLastThermalBalance() {
    return lastBalance;
  }

  /**
   * Returns fluid enthalpy plus wall sensible energy.
   *
   * @return thermal inventory in J, or NaN before initialization
   */
  public double getThermalInventoryEnergyJ() {
    return thermalState == null ? Double.NaN : thermalState.energy();
  }

  /** {@inheritDoc} */
  @Override
  public double getDuty(String unit) {
    return new neqsim.util.unit.PowerUnit(getDuty(), "W").getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = super.validateSetup();
    try {
      if (dynamicModelEnabled) {
        validateThermalConfiguration();
      }
    } catch (IllegalArgumentException ex) {
      result.addError("thermal configuration", ex.getMessage(),
          "Configure positive wall mass/Cp, films and area, nonnegative fluid volumes and closed thermal dynamics");
    }
    return result;
  }

  /**
   * Reads the physical thermal model inputs for a coordinated P&amp;ID/DEXPI handoff.
   *
   * @return detached parameter map with explicit units and model scope
   */
  public Map<String, Object> getThermalConfiguration() {
    Map<String, Object> values = new LinkedHashMap<String, Object>();
    values.put("dynamicModeEnabled", dynamicModelEnabled);
    values.put("thermalCellCount", getThermalCellCount());
    values.put("steadyOnlyUaWPerK", getUAvalue());
    String phaseBasis = thermalPhaseEquilibriumEnabled ? "HOMOGENEOUS_EQUILIBRIUM_FIXED_COMPOSITION" : "SINGLE_PHASE";
    values.put("model",
        phaseBasis + (thermalVariablePressureEnabled ? "_IMPOSED_PRESSURE" : "_FIXED_PRESSURE")
            + (getThermalCellCount() == 1 ? "_TWO_MIXED_FLUIDS_AND_WALL" : "_COUNTERFLOW_CELLS_AND_WALL")
            + (thermalSecondOrderCellsEnabled ? "_FLOW_WEIGHTED_FILM_TEMPERATURE" : ""));
    values.put("variablePressureEnabled", thermalVariablePressureEnabled);
    values.put("phaseEquilibriumEnabled", thermalPhaseEquilibriumEnabled);
    values.put("secondOrderCellsEnabled", thermalSecondOrderCellsEnabled);
    values.put("integrator", "BACKWARD_EULER_ENTHALPY_NEWTON_EJML");
    values.put("wallMassKg", getWallMass());
    values.put("wallCpJPerKgK", getWallCp());
    values.put("firstNominalVolumeM3", getShellHoldupVolume());
    values.put("secondNominalVolumeM3", getTubeHoldupVolume());
    values.put("firstFilmWPerM2K", getShellSideHtc());
    values.put("secondFilmWPerM2K", getTubeSideHtc());
    values.put("areaM2", getHeatTransferArea());
    return values;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    String identity = transientIdentity;
    if (identity == null || identity.isEmpty()) {
      String generated = UUID.randomUUID().toString();
      identity = TRANSIENT_IDENTITY_UPDATER.compareAndSet(this, identity, generated) ? generated : transientIdentity;
    }
    return "equipment:heat-exchanger:" + identity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != HeatExchanger.class || !dynamicModelEnabled) {
      return "Thermal snapshots require the concrete HeatExchanger in enabled dynamic mode";
    }
    if (ratingCalculator != null || designMode != DesignMode.SIZING || useRatingPressureDrop
        || !hxCapacityConstraints.isEmpty()) {
      return "Thermal snapshots do not cover mutable rating calculators or runtime capacity constraints";
    }
    if (!hasOnlyInternalCalculatedEnergyPort("heatDuty")) {
      return "Thermal snapshots require the original internal calculated heatDuty port";
    }
    String heaterIssue = getHeaterTransientStateCoverageIssue();
    if (heaterIssue != null) {
      return heaterIssue;
    }
    String baseIssue = getBaseTransientStateCoverageIssue(false, true);
    if (baseIssue != null) {
      return baseIssue;
    }
    for (int side = 0; side < 2; side++) {
      if (getOutStream(side).getClass() != Stream.class) {
        return "Dynamic exchanger outlets require concrete, independently owned streams";
      }
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public Snapshot captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException(issue);
    }
    return new Snapshot(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(Snapshot snapshot) {
    if (snapshot == null || !getTransientStateIdentity().equals(snapshot.identity)) {
      throw new IllegalArgumentException("Snapshot belongs to another exchanger");
    }
    restoreBaseTransientState(snapshot.base);
    setWallMass(snapshot.configuration[0]);
    setWallCp(snapshot.configuration[1]);
    setShellHoldupVolume(snapshot.configuration[2]);
    setTubeHoldupVolume(snapshot.configuration[3]);
    setShellSideHtc(snapshot.configuration[4]);
    setTubeSideHtc(snapshot.configuration[5]);
    setHeatTransferArea(snapshot.configuration[6]);
    thermalCellCount = snapshot.cellCount;
    thermalPhaseEquilibriumEnabled = snapshot.phaseEquilibrium;
    thermalVariablePressureEnabled = snapshot.variablePressure;
    thermalSecondOrderCellsEnabled = snapshot.secondOrderCells;
    dynamicModelEnabled = snapshot.enabled;
    setWallTemperature(snapshot.wallTemperature);
    thermalState = snapshot.state;
    stepStart = snapshot.start;
    lastPhysicalId = snapshot.physicalId;
    lastStepSeconds = snapshot.stepSeconds;
    stepStartTime = snapshot.startTime;
    lastBalance = snapshot.balance;
    duty = snapshot.dutyW;
    snapshot.steady.restore(this);
    outletStarts = null;
    restoreHeaterSpecificationState(snapshot.heater);
    restoreInternalCalculatedEnergyPort("heatDuty", snapshot.internalPort, snapshot.internalEnergyStream);
    getEnergyPort("heatDuty").setMode(snapshot.portMode);
    getEnergyPort("heatDuty").setRequestedPower(snapshot.requestedPower);
    getEnergyPort("heatDuty").setDuty(snapshot.portDuty);
    for (int side = 0; side < 2; side++) {
      ((Stream) getOutStream(side)).restoreTransientState(snapshot.outlets[side]);
    }
  }

  /**
   * Validates physical parameters before any live state is mutated.
   *
   * @throws IllegalArgumentException if a thermal model prerequisite is absent
   */
  private void validateThermalConfiguration() {
    if (thermalVariablePressureEnabled && thermalPhaseEquilibriumEnabled) {
      throw new IllegalArgumentException("Variable pressure requires single-phase thermal cells");
    }
    double[] positive = {getWallMass(), getWallCp(), getHeatTransferArea(), getShellSideHtc(), getTubeSideHtc()};
    for (double value : positive) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException("Wall mass/Cp, both film coefficients and area must be finite and positive");
      }
    }
    for (double volume : new double[] {getShellHoldupVolume(), getTubeHoldupVolume()}) {
      if (!Double.isFinite(volume) || volume < 0.0) {
        throw new IllegalArgumentException("Nominal fluid volumes must be finite and nonnegative");
      }
    }
    if (!dynamicModelEnabled) {
      throw new IllegalArgumentException("Enable thermal dynamics before running the thermal model");
    }
    requireInternalThermalPort();
  }

  /**
   * Creates normalized, detached property workspaces so zero flow cannot erase thermal inventory.
   *
   * @return initialized independent inlet fluids at one kg/s
   */
  private SystemInterface[] inletWorkspaces() {
    SystemInterface[] result = new SystemInterface[2];
    for (int side = 0; side < 2; side++) {
      double flow = getInStream(side).getFlowRate("kg/sec");
      if (!Double.isFinite(flow) || flow < 0.0) {
        throw new IllegalArgumentException("This thermal model requires finite nonnegative inlet mass flow");
      }
      double volume = side == 0 ? getShellHoldupVolume() : getTubeHoldupVolume();
      if (flow == 0.0 && volume <= 0.0) {
        throw new IllegalArgumentException("A zero-flow side requires positive nominal fluid holdup");
      }
      result[side] = getInStream(side).getFluid().clone();
      result[side].setTotalFlowRate(1.0, "kg/sec");
      flashThermal(result[side]);
    }
    return result;
  }

  /**
   * Initializes nominal masses and the explicitly configured or mean wall temperature.
   *
   * @param fluids initialized inlet property workspaces
   * @return detached starting inventory
   */
  private ThermalState initialState(SystemInterface[] fluids) {
    SystemInterface[] inventory = new SystemInterface[2];
    for (int side = 0; side < 2; side++) {
      inventory[side] = fluids[side].clone();
      inventory[side].setTemperature(getOutStream(side).getTemperature());
      flashThermal(inventory[side]);
      requireSameThermalPhase(fluids[side], inventory[side]);
    }
    double first = inventory[0].getTemperature();
    double second = inventory[1].getTemperature();
    double wall = Double.isNaN(getWallTemperature()) ? 0.5 * (first + second) : getWallTemperature();
    if (!Double.isFinite(wall) || wall <= 0.0) {
      throw new IllegalArgumentException("Initial wall temperature must be finite and positive");
    }
    int cells = getThermalCellCount();
    double[] temperatures = new double[3 * cells];
    double[] enthalpies = new double[2 * cells];
    double[] masses = new double[2 * cells];
    for (int side = 0; side < 2; side++) {
      double volume = side == 0 ? getShellHoldupVolume() : getTubeHoldupVolume();
      for (int cell = 0; cell < cells; cell++) {
        int node = side * cells + cell;
        temperatures[node] = inventory[side].getTemperature();
        enthalpies[node] = inventory[side].getEnthalpy("J/kg");
        masses[node] = volume / cells * inventory[side].getDensity("kg/m3");
      }
    }
    Arrays.fill(temperatures, 2 * cells, 3 * cells, wall);
    return new ThermalState(temperatures, enthalpies, masses, new String[] {signature(fluids[0]), signature(fluids[1])},
        structuralConfiguration(), thermalVariablePressureEnabled ? inventory : null);
  }

  /**
   * Rejects inventory-model changes that would otherwise silently create energy or components.
   *
   * @param start retained starting state
   * @param fluids current detached inlet fluids
   */
  private void requireSameInventory(ThermalState start, SystemInterface[] fluids) {
    if (thermalVariablePressureEnabled != (start.volume != null)
        || !Arrays.equals(start.structure, structuralConfiguration())
        || start.mass.length != 2 * getThermalCellCount()) {
      throw new IllegalArgumentException("Wall/holdup configuration changed; reinitialize with run() before dynamics");
    }
    for (int side = 0; side < 2; side++) {
      if (!sameInventorySignature(start.signatures[side], signature(fluids[side]))) {
        throw new IllegalArgumentException(
            "Pressure, composition, salinity or property package changed during dynamics at " + getName() + " side "
                + side + " (" + getInStream(side).getName() + "), check phase and pressure mode");
      }
    }
  }

  /**
   * Compares two inventory identities, accepting mole-fraction round-off below 1e-9.
   *
   * <p>
   * Resetting the flow of a connected stream every interval rescales its mole numbers, which moves a mole fraction by
   * round-off. Every other element of the identity must be identical.
   * </p>
   *
   * @param retained identity stored with the thermal inventory
   * @param current identity of the present inlet fluid
   * @return true if the two identities describe the same pressure, composition and property package
   */
  private static boolean sameInventorySignature(String retained, String current) {
    if (retained.equals(current)) {
      return true;
    }
    String[] first = retained.split("\\|", -1);
    String[] second = current.split("\\|", -1);
    if (first.length != second.length) {
      return false;
    }
    for (int token = 0; token < first.length; token++) {
      if (first[token].equals(second[token])) {
        continue;
      }
      String[] left = first[token].split(":", -1);
      String[] right = second[token].split(":", -1);
      if (left.length != right.length || left.length < 2) {
        return false;
      }
      for (int field = 0; field < left.length; field++) {
        if (left[field].equals(right[field])) {
          continue;
        }
        // Only the mole fraction, the second field of a component token, may differ by round-off.
        if (field != 1) {
          return false;
        }
        try {
          if (!(Math.abs(Double.parseDouble(left[field]) - Double.parseDouble(right[field])) <= 1.0e-9)) {
            return false;
          }
        } catch (NumberFormatException ex) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Captures invariant wall capacity and nominal fluid-volume inputs.
   *
   * @return detached invariant configuration
   */
  private double[] structuralConfiguration() {
    if (thermalPhaseEquilibriumEnabled || thermalSecondOrderCellsEnabled) {
      // The extra markers make a change of phase model or cell scheme require a new initialization.
      return new double[] {getWallMass(), getWallCp(), getShellHoldupVolume(), getTubeHoldupVolume(),
          thermalPhaseEquilibriumEnabled ? 1.0 : 0.0, thermalSecondOrderCellsEnabled ? 1.0 : 0.0};
    }
    return new double[] {getWallMass(), getWallCp(), getShellHoldupVolume(), getTubeHoldupVolume()};
  }

  /**
   * Identifies a supported fixed-composition property basis and pressure or phase constraint.
   *
   * @param fluid normalized initialized fluid
   * @return deterministic identity excluding temperature and throughput
   */
  private String signature(SystemInterface fluid) {
    Class<?> type = fluid.getClass();
    if (type != neqsim.thermo.system.SystemSrkEos.class && type != neqsim.thermo.system.SystemPrEos.class
        && type != neqsim.thermo.system.SystemWaterIF97.class && type != SystemSeawater.class) {
      throw new IllegalArgumentException("Audited thermal fluids are SRK, PR, reference IF97 water and seawater");
    }
    StringBuilder value = new StringBuilder(fluid.getClass().getName());
    if (thermalVariablePressureEnabled) {
      double pressure = fluid.getPressure("Pa");
      if (!Double.isFinite(pressure) || pressure <= 0.0) {
        throw new IllegalArgumentException("Thermal pressure must be positive and finite");
      }
      value.append('|').append(fluid.getPhase(0).getType());
    } else {
      value.append('|').append(fluid.getPressure("bara"));
    }
    value.append('|').append(fluid.getModelName()).append('|').append(fluid.getMixingRule());
    if (fluid instanceof SystemSeawater) {
      value.append('|').append(((SystemSeawater) fluid).getSalinity());
    }
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      ComponentInterface item = fluid.getComponent(component);
      value.append('|').append(item.getComponentName()).append(':').append(Math.rint(item.getz() * 1e12) / 1e12)
          .append(':').append(item.getTC()).append(':').append(item.getPC()).append(':').append(item.getMolarMass())
          .append(':').append(item.getAcentricFactor()).append(':').append(item.getCpA()).append(':')
          .append(item.getCpB()).append(':').append(item.getCpC()).append(':').append(item.getCpD()).append(':')
          .append(item.getCpE());
      if (item.getAttractiveTerm() != null) {
        value.append(':').append(item.getAttractiveTerm().getClass().getName()).append(':')
            .append(item.getAttractiveTerm().getm());
        for (int parameter = 0; parameter < item.getAttractiveTerm().getNumberOfParameters(); parameter++) {
          value.append(':').append(item.getAttractiveTerm().getParameters(parameter));
        }
      }
    }
    // All phases share one interaction-parameter set; the equilibrium model must not depend on the phase count.
    int describedPhases = thermalPhaseEquilibriumEnabled ? 1 : fluid.getNumberOfPhases();
    for (int phase = 0; phase < describedPhases; phase++) {
      if (fluid.getPhase(phase) instanceof PhaseEosInterface) {
        EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(phase)).getEosMixingRule();
        if (rule == null) {
          continue;
        }
        String ruleClass = rule.getClass().getSimpleName();
        if (!"ClassicVdW".equals(ruleClass) && !"ClassicSRK".equals(ruleClass)) {
          throw new IllegalArgumentException("Thermal inventory currently supports classic EOS mixing rules only");
        }
        value.append('|').append(rule.getClass().getName()).append(':').append(rule.getName()).append(':')
            .append(rule.getBmixType());
        for (int first = 0; first < fluid.getNumberOfComponents(); first++) {
          for (int second = 0; second < fluid.getNumberOfComponents(); second++) {
            value.append(':').append(rule.getBinaryInteractionParameter(first, second)).append(':')
                .append(rule.getBinaryInteractionParameterT1(first, second));
          }
        }
      }
    }
    return value.toString();
  }

  /**
   * Solves both enthalpy inventories and the metal wall simultaneously with bounded Newton iterations.
   *
   * @param inlet normalized inlet property states
   * @param start interval starting inventory
   * @param dt timestep, or positive infinity for the lumped steady equations
   * @return fully converged detached thermal evaluation
   */
  private Evaluation solve(SystemInterface[] inlet, ThermalState start, double dt) {
    double[] temperature = start.temperature.clone();
    double minimum = temperature[0];
    double maximum = temperature[0];
    for (double value : temperature) {
      minimum = Math.min(minimum, value);
      maximum = Math.max(maximum, value);
    }
    for (SystemInterface fluid : inlet) {
      minimum = Math.min(minimum, fluid.getTemperature());
      maximum = Math.max(maximum, fluid.getTemperature());
    }
    double tolerance = residualTolerance(inlet, start, dt, maximum - minimum);
    // Compression or expansion can move temperature outside the initial and inlet extrema.
    if (thermalVariablePressureEnabled
        && (start.pressure[0] != inlet[0].getPressure("Pa") || start.pressure[1] != inlet[1].getPressure("Pa"))) {
      minimum = 1.0e-6;
      maximum = Double.POSITIVE_INFINITY;
    }
    Evaluation evaluated = evaluate(inlet, start, temperature, dt);
    for (int iteration = 0; iteration < 40; iteration++) {
      // Bound the energy residual at small dt without asking for sub-ulp temperature changes.
      if (evaluated.maximumResidual < tolerance) {
        return evaluated;
      }
      double[] rhs = new double[temperature.length];
      for (int node = 0; node < rhs.length; node++) {
        rhs[node] = -evaluated.residual[node];
      }
      double[] change = new EjmlLinearAlgebra().solve(jacobian(evaluated, start, dt), rhs);
      boolean accepted = false;
      for (double fraction = 1.0; fraction >= 1.0e-6; fraction *= 0.5) {
        double[] trial = new double[temperature.length];
        boolean bounded = true;
        for (int node = 0; node < trial.length; node++) {
          trial[node] = temperature[node] + fraction * change[node];
          bounded &= Double.isFinite(trial[node]) && trial[node] >= minimum - 1.0e-8 && trial[node] <= maximum + 1.0e-8;
        }
        if (!bounded) {
          continue;
        }
        Evaluation candidate = evaluate(inlet, start, trial, dt);
        if (candidate.maximumResidual < evaluated.maximumResidual) {
          temperature = trial;
          evaluated = candidate;
          accepted = true;
          break;
        }
      }
      if (!accepted) {
        throw new IllegalStateException("Bounded exchanger enthalpy solve failed to reduce its residual");
      }
    }
    if (evaluated.maximumResidual < tolerance) {
      return evaluated;
    }
    throw new IllegalStateException("Exchanger enthalpy solve exceeded 40 iterations");
  }

  /**
   * Evaluates the nonlinear thermal first law at candidate temperatures.
   *
   * @param inlet normalized inlet workspaces
   * @param start fixed interval starting state
   * @param temperature candidate fluid and wall temperatures in K
   * @param dt timestep, or positive infinity for steady state
   * @return residual and candidate fluids
   */
  private Evaluation evaluate(SystemInterface[] inlet, ThermalState start, double[] temperature, double dt) {
    int cells = getThermalCellCount();
    SystemInterface[] fluids = new SystemInterface[2 * cells];
    double[] enthalpy = new double[2 * cells];
    double[] residual = new double[3 * cells];
    double[] conductance = {getShellSideHtc() * getHeatTransferArea() / cells,
        getTubeSideHtc() * getHeatTransferArea() / cells};
    double wallCapacity = getWallMass() * getWallCp() / cells;
    for (int cell = 0; cell < cells; cell++) {
      int wall = 2 * cells + cell;
      residual[wall] = wallCapacity / dt * (temperature[wall] - start.temperature[wall]);
    }
    double[] weight = upstreamWeights(inlet, conductance);
    double firstSideDuty = 0.0;
    for (int side = 0; side < 2; side++) {
      for (int cell = 0; cell < cells; cell++) {
        int node = side * cells + cell;
        fluids[node] = inlet[side].clone();
        fluids[node].setTemperature(temperature[node]);
        flashThermal(fluids[node]);
        requireSameThermalPhase(inlet[side], fluids[node]);
        enthalpy[node] = fluids[node].getEnthalpy("J/kg");
      }
    }
    for (int side = 0; side < 2; side++) {
      double massFlow = getInStream(side).getFlowRate("kg/sec");
      for (int cell = 0; cell < cells; cell++) {
        int node = side * cells + cell;
        int wall = 2 * cells + cell;
        int upstreamCell = side == 0 ? cell - 1 : cell + 1;
        int upstream = side * cells + upstreamCell;
        boolean atInlet = upstreamCell < 0 || upstreamCell >= cells;
        double upstreamEnthalpy = atInlet ? inlet[side].getEnthalpy("J/kg") : enthalpy[upstream];
        double filmTemperature = temperature[node];
        if (weight[side] > 0.0) {
          double upstreamTemperature = atInlet ? inlet[side].getTemperature() : temperature[upstream];
          filmTemperature = weight[side] * upstreamTemperature + (1.0 - weight[side]) * temperature[node];
        }
        double wallTransfer = conductance[side] * (filmTemperature - temperature[wall]);
        residual[node] = start.mass[node] / dt * (enthalpy[node] - start.enthalpy[node])
            + massFlow * (enthalpy[node] - upstreamEnthalpy) + wallTransfer;
        if (thermalVariablePressureEnabled) {
          residual[node] -= start.pressureWork(node, inlet[side]) / dt;
        }
        residual[wall] -= wallTransfer;
        if (side == 0) {
          firstSideDuty += wallTransfer;
        }
      }
    }
    return new Evaluation(temperature, enthalpy, fluids, residual, weight, firstSideDuty);
  }

  /**
   * Builds the derivative matrix of the thermal first law at an evaluated candidate.
   *
   * @param evaluated candidate with flashed cell fluids
   * @param start fixed interval starting state
   * @param dt timestep, or positive infinity for steady state
   * @return derivative of every residual with respect to every fluid and wall temperature
   */
  private double[][] jacobian(Evaluation evaluated, ThermalState start, double dt) {
    int cells = getThermalCellCount();
    double[][] jacobian = new double[3 * cells][3 * cells];
    double[] conductance = {getShellSideHtc() * getHeatTransferArea() / cells,
        getTubeSideHtc() * getHeatTransferArea() / cells};
    double wallCapacity = getWallMass() * getWallCp() / cells;
    double[] capacity = new double[2 * cells];
    for (int node = 0; node < capacity.length; node++) {
      capacity[node] = thermalCapacity(evaluated.fluids[node]);
    }
    for (int cell = 0; cell < cells; cell++) {
      jacobian[2 * cells + cell][2 * cells + cell] = wallCapacity / dt;
    }
    for (int side = 0; side < 2; side++) {
      double massFlow = getInStream(side).getFlowRate("kg/sec");
      for (int cell = 0; cell < cells; cell++) {
        int node = side * cells + cell;
        int wall = 2 * cells + cell;
        int upstreamCell = side == 0 ? cell - 1 : cell + 1;
        double own = conductance[side] * (1.0 - evaluated.weight[side]);
        jacobian[node][node] = (start.mass[node] / dt + massFlow) * capacity[node] + own;
        if (upstreamCell >= 0 && upstreamCell < cells) {
          int upstream = side * cells + upstreamCell;
          jacobian[node][upstream] = -massFlow * capacity[upstream];
          if (evaluated.weight[side] > 0.0) {
            jacobian[node][upstream] += conductance[side] * evaluated.weight[side];
            jacobian[wall][upstream] -= conductance[side] * evaluated.weight[side];
          }
        }
        jacobian[node][wall] = -conductance[side];
        jacobian[wall][node] -= own;
        jacobian[wall][wall] += conductance[side];
      }
    }
    return jacobian;
  }

  /**
   * Calculates the upstream share of the film temperature for each side.
   *
   * @param inlet normalized inlet property states
   * @param conductance film conductance of one cell for each side in W/K
   * @return upstream weights from zero (cell temperature) to one half (arithmetic mean)
   */
  @SuppressFBWarnings(value = "NEQSIM_CALORIC_WITHOUT_INIT", justification = "inletWorkspaces flashes and initializes each inlet before solve")
  private double[] upstreamWeights(SystemInterface[] inlet, double[] conductance) {
    double[] weight = new double[2];
    if (!thermalSecondOrderCellsEnabled) {
      return weight;
    }
    for (int side = 0; side < 2; side++) {
      double capacityRate = getInStream(side).getFlowRate("kg/sec") * inlet[side].getCp("J/kgK");
      if (Double.isFinite(capacityRate) && capacityRate > 0.0) {
        weight[side] = Math.min(0.5, 0.5 * capacityRate / conductance[side]);
      }
    }
    return weight;
  }

  /**
   * Returns the derivative of specific enthalpy with temperature at fixed pressure and overall composition.
   *
   * <p>
   * A single-phase state uses its heat capacity. An equilibrium state uses a central difference of flashed enthalpies,
   * which includes the latent heat of the phase change inside the interval.
   * </p>
   *
   * @param state flashed cell fluid
   * @return positive enthalpy derivative in J/(kg K)
   * @throws IllegalStateException if the equilibrium enthalpy does not increase with temperature
   */
  @SuppressFBWarnings(value = "NEQSIM_CALORIC_WITHOUT_INIT", justification = "evaluate initializes state; flashThermal initializes each shifted probe")
  private double thermalCapacity(SystemInterface state) {
    if (!thermalPhaseEquilibriumEnabled) {
      return state.getCp("J/kgK");
    }
    double[] enthalpy = new double[2];
    for (int probe = 0; probe < 2; probe++) {
      SystemInterface shifted = state.clone();
      shifted.setTemperature(state.getTemperature() + (probe == 0 ? -1.0 : 1.0) * EQUILIBRIUM_DERIVATIVE_STEP);
      flashThermal(shifted);
      enthalpy[probe] = shifted.getEnthalpy("J/kg");
    }
    double capacity = (enthalpy[1] - enthalpy[0]) / (2.0 * EQUILIBRIUM_DERIVATIVE_STEP);
    if (!Double.isFinite(capacity) || capacity <= 0.0) {
      throw new IllegalStateException("Equilibrium enthalpy does not increase with temperature at "
          + state.getTemperature() + " K; the flash result is not usable for the thermal inventory");
    }
    return capacity;
  }

  /**
   * Sets the largest accepted energy residual of one thermal solve.
   *
   * <p>
   * The single-phase model keeps its absolute bound. The equilibrium model adds a bound relative to the largest
   * possible duty, because an iterative flash returns enthalpy with a finite relative accuracy.
   * </p>
   *
   * @param inlet normalized inlet property states
   * @param start interval starting inventory
   * @param dt timestep, or positive infinity for steady state
   * @param temperatureSpan largest temperature difference available to the exchanger in K
   * @return residual bound in W
   */
  @SuppressFBWarnings(value = "NEQSIM_CALORIC_WITHOUT_INIT", justification = "inletWorkspaces flashes and initializes each inlet before solve")
  private double residualTolerance(SystemInterface[] inlet, ThermalState start, double dt, double temperatureSpan) {
    double tolerance = Math.max(1.0e-5, 1.0e-5 / dt);
    if (!thermalPhaseEquilibriumEnabled) {
      return tolerance;
    }
    int cells = getThermalCellCount();
    double scale = 0.0;
    for (int side = 0; side < 2; side++) {
      double rate = getInStream(side).getFlowRate("kg/sec");
      for (int cell = 0; cell < cells; cell++) {
        rate += start.mass[side * cells + cell] / dt;
      }
      scale += rate * Math.abs(inlet[side].getCp("J/kgK")) * temperatureSpan;
    }
    return Double.isFinite(scale) ? Math.max(tolerance, EQUILIBRIUM_RELATIVE_TOLERANCE * scale) : tolerance;
  }

  /**
   * Flashes a detached property state and enforces the selected thermal phase contract.
   *
   * <p>
   * The default contract requires one stable phase. The equilibrium contract accepts any number of phases and uses the
   * homogeneous mixture enthalpy and density.
   * </p>
   *
   * @param fluid normalized detached fluid
   * @throws IllegalArgumentException if the state violates the selected contract or has non-finite properties
   */
  private void flashThermal(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflashForModel();
    fluid.initProperties();
    boolean finite = Double.isFinite(fluid.getEnthalpy("J/kg")) && Double.isFinite(fluid.getDensity("kg/m3"))
        && fluid.getDensity("kg/m3") > 0.0;
    if (thermalPhaseEquilibriumEnabled) {
      if (!finite || fluid.getNumberOfPhases() < 1) {
        throw new IllegalArgumentException("Equilibrium thermal inventory requires finite enthalpy and density");
      }
      return;
    }
    if (fluid.getNumberOfPhases() != 1 || !finite || !Double.isFinite(fluid.getCp("J/kgK"))
        || fluid.getCp("J/kgK") <= 0.0) {
      throw new IllegalArgumentException("Thermal inventory requires a finite stable single-phase fluid");
    }
  }

  /**
   * Rejects a change between single-phase labels in the fixed-mass sensible-heat model.
   *
   * <p>
   * Endpoints can each be single phase even when the path between them crosses a boiling or condensation boundary. This
   * conservative check can also reject continuous supercritical states whose phase labels change. It is not a
   * phase-envelope or multiphase qualification. The equilibrium model does not use it.
   * </p>
   *
   * @param inlet flashed single-phase inlet reference
   * @param candidate flashed single-phase inventory or trial state
   * @throws IllegalArgumentException if the phase labels differ
   */
  private void requireSameThermalPhase(SystemInterface inlet, SystemInterface candidate) {
    if (thermalPhaseEquilibriumEnabled) {
      return;
    }
    if (inlet.getPhase(0).getType() != candidate.getPhase(0).getType()) {
      throw new IllegalArgumentException("Thermal inventory cannot cross a single-phase label change");
    }
  }

  /**
   * Publishes both solved mixed outlets atomically after every flash has succeeded.
   *
   * @param result detached converged evaluation
   * @param id calculation identity
   */
  private void publish(Evaluation result, UUID id) {
    int cells = getThermalCellCount();
    for (int side = 0; side < 2; side++) {
      SystemInterface outlet = result.fluids[outletNode(side, cells)];
      outlet.setTotalFlowRate(getInStream(side).getFlowRate("kg/sec"), "kg/sec");
      // Rescaling flow reinitializes phase counts in reference systems. Reflash
      // the detached state instead of publishing duplicated phase properties.
      flashThermal(outlet);
    }
    for (int side = 0; side < 2; side++) {
      getOutStream(side).setThermoSystem(result.fluids[outletNode(side, cells)]);
      getOutStream(side).setCalculationIdentifier(id);
    }
    double wallMean = 0.0;
    for (int cell = 0; cell < cells; cell++) {
      wallMean += result.temperatures[2 * cells + cell] / cells;
    }
    duty = result.firstSideDuty;
    setWallTemperature(wallMean);
    publishHeatDuty();
    firstTime = false;
    NTU = Double.NaN;
    thermalEffectiveness = Double.NaN;
    isSolved = true;
    setCalculationIdentifier(id);
  }

  /**
   * Finds the outlet node for the two oppositely directed streams.
   *
   * @param side stream index
   * @param cells number of axial cells
   * @return outlet node index
   */
  private static int outletNode(int side, int cells) {
    return side == 0 ? cells - 1 : cells;
  }

  /**
   * Immutable nonlinear solve workspace, never retained as live process state.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class Evaluation {
    private final double[] temperatures;
    private final double[] enthalpies;
    private final SystemInterface[] fluids;
    private final double[] residual;
    private final double[] weight;
    private final double firstSideDuty;
    private final double maximumResidual;

    /**
     * Stores one detached evaluation.
     *
     * @param temperatures candidate temperatures
     * @param enthalpies candidate specific enthalpies
     * @param fluids detached candidate fluids
     * @param residual thermal residuals in W
     * @param weight upstream share of the film temperature for each side
     * @param firstSideDuty heat leaving the first fluid to the wall in W
     */
    private Evaluation(double[] temperatures, double[] enthalpies, SystemInterface[] fluids, double[] residual,
        double[] weight, double firstSideDuty) {
      this.temperatures = temperatures.clone();
      this.enthalpies = enthalpies;
      this.fluids = fluids;
      this.residual = residual;
      this.weight = weight;
      this.firstSideDuty = firstSideDuty;
      double maximum = 0.0;
      for (double value : residual) {
        maximum = Math.max(maximum, Math.abs(value));
      }
      maximumResidual = maximum;
    }
  }

  /**
   * Immutable fixed-mass thermal inventory.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class ThermalState implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Fluid and wall temperatures. */
    private final double[] temperature;
    /** Fluid specific enthalpies. */
    private final double[] enthalpy;
    /** Nominal fixed fluid masses. */
    private final double[] mass;
    /** Cell volumes in cubic metres and circuit pressures in Pa for imposed pressure only. */
    private final double[] volume;
    private final double[] pressure;
    /** Composition and pressure identities. */
    private final String[] signatures;
    /** Wall and nominal-volume parameters. */
    private final double[] structure;

    /**
     * Copies the thermal state and its fixed-inventory assumptions.
     *
     * @param temperature fluid and wall temperatures
     * @param enthalpy fluid specific enthalpies
     * @param mass nominal fixed fluid masses
     * @param signatures composition and pressure identities
     * @param structure wall and nominal-volume parameters
     * @param states one state per circuit or per cell, null for fixed pressure
     */
    private ThermalState(double[] temperature, double[] enthalpy, double[] mass, String[] signatures,
        double[] structure, SystemInterface[] states) {
      volume = states == null ? null : new double[mass.length];
      pressure = states == null ? null : new double[2];
      if (states != null) {
        for (int node = 0; node < mass.length; node++) {
          int side = node / (mass.length / 2);
          SystemInterface fluid = states[states.length == 2 ? side : node];
          volume[node] = mass[node] / fluid.getDensity("kg/m3");
          pressure[side] = fluid.getPressure("Pa");
        }
      }
      this.temperature = temperature.clone();
      this.enthalpy = enthalpy.clone();
      this.mass = mass.clone();
      this.signatures = signatures.clone();
      this.structure = structure.clone();
    }

    /**
     * Integrates V dP with the start volume so the temperature Jacobian is unchanged.
     *
     * @param node fluid cell index
     * @param inlet imposed end state for this circuit
     * @return pressure contribution to enthalpy in J
     */
    private double pressureWork(int node, SystemInterface inlet) {
      return volume[node] * (inlet.getPressure("Pa") - pressure[node / (mass.length / 2)]);
    }

    /**
     * Calculates the total retained thermal inventory.
     *
     * @return fluid enthalpy inventory plus metal sensible energy in J
     */
    private double energy() {
      double energy = 0.0;
      for (int node = 0; node < mass.length; node++) {
        energy += mass[node] * enthalpy[node];
      }
      int cells = mass.length / 2;
      for (int cell = 0; cell < cells; cell++) {
        energy += structure[0] * structure[1] / cells * temperature[2 * cells + cell];
      }
      return energy;
    }
  }

  /**
   * Immutable accepted-interval first-law evidence.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Balance implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double initialEnergyJ;
    private final double finalEnergyJ;
    private final double boundaryEnergyJ;
    private final double pressureWorkJ;
    private final boolean variablePressure;
    private final double seconds;

    /**
     * Records actual inventory change against backward-Euler boundary quadrature.
     *
     * @param initial initial inventory in J
     * @param end final inventory in J
     * @param boundary net inlet-minus-outlet enthalpy over the interval in J
     * @param dt interval duration in seconds
     * @param work integrated pressure term in J
     * @param imposed true for variable pressure
     */
    private Balance(double initial, double end, double boundary, double dt, double work, boolean imposed) {
      pressureWorkJ = work;
      variablePressure = imposed;
      initialEnergyJ = initial;
      finalEnergyJ = end;
      boundaryEnergyJ = boundary;
      seconds = dt;
    }

    /**
     * Reads the accepted inventory accumulation.
     *
     * @return accumulated fluid-plus-metal thermal energy change in J
     */
    public double getAccumulationJ() {
      return finalEnergyJ - initialEnergyJ;
    }

    /**
     * Reads integrated inlet-minus-outlet boundary power.
     *
     * @return net boundary energy entering the two circuits in J
     */
    public double getBoundaryEnergyJ() {
      return boundaryEnergyJ;
    }

    /**
     * Reads the pressure term in the enthalpy balance, positive for compression.
     *
     * @return sum of initial cell volume times pressure change in J
     */
    public double getPressureWorkJ() {
      return pressureWorkJ;
    }

    /**
     * Compares accumulation against net boundary energy and pressure work.
     *
     * @return signed first-law residual in J
     */
    public double getResidualJ() {
      return getAccumulationJ() - boundaryEnergyJ - pressureWorkJ;
    }

    /**
     * Exports a detached thermal balance receipt.
     *
     * @return unit-explicit first-law receipt
     */
    public Map<String, Object> toMap() {
      Map<String, Object> values = new LinkedHashMap<String, Object>();
      values.put("initialThermalEnergyJ", initialEnergyJ);
      values.put("finalThermalEnergyJ", finalEnergyJ);
      values.put("boundaryEnergyJ", boundaryEnergyJ);
      values.put("accumulationJ", getAccumulationJ());
      values.put("residualJ", getResidualJ());
      values.put("timeStepSeconds", seconds);
      values.put("pressureWorkJ", pressureWorkJ);
      values.put("basis", variablePressure ? "FIXED_MASS_IMPOSED_PRESSURE_ENTHALPY_AND_METAL_WITH_V_DP"
          : "FIXED_MASS_CONSTANT_PRESSURE_ENTHALPY_INVENTORY_AND_METAL");
      return values;
    }
  }

  /**
   * Immutable snapshot preserving the live exchanger, outlet and measurement-reference identities.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Snapshot implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final SteadyStateSnapshot steady;
    private final HeaterSpecificationState heater;
    private final neqsim.process.equipment.stream.EnergyPort internalPort;
    private final neqsim.process.equipment.stream.EnergyStream internalEnergyStream;
    private final neqsim.process.equipment.stream.EnergyPortMode portMode;
    private final double portDuty;
    private final double requestedPower;
    private final String identity;
    private final ProcessEquipmentTransientState base;
    private final ThermalState state;
    private final ThermalState start;
    private final UUID physicalId;
    private final double stepSeconds;
    private final double startTime;
    private final double[] configuration;
    private final double wallTemperature;
    private final double dutyW;
    private final boolean enabled;
    private final int cellCount;
    private final boolean phaseEquilibrium;
    private final boolean variablePressure;
    private final boolean secondOrderCells;
    private final Balance balance;
    private final Stream.TransientState[] outlets;

    /**
     * Captures all fields changed by supported thermal execution and thermal-parameter setters.
     *
     * @param exchanger actual source participant
     */
    private Snapshot(HeatExchanger exchanger) {
      steady = new SteadyStateSnapshot(exchanger);
      heater = exchanger.captureHeaterSpecificationState();
      internalPort = exchanger.getEnergyPort("heatDuty");
      internalEnergyStream = exchanger.getEnergyStream();
      portMode = exchanger.getEnergyPort("heatDuty").getMode();
      portDuty = exchanger.getEnergyPort("heatDuty").getDuty();
      requestedPower = exchanger.getEnergyPort("heatDuty").getRequestedPower();
      identity = exchanger.getTransientStateIdentity();
      base = exchanger.captureBaseTransientState();
      state = exchanger.thermalState;
      start = exchanger.stepStart;
      physicalId = exchanger.lastPhysicalId;
      stepSeconds = exchanger.lastStepSeconds;
      startTime = exchanger.stepStartTime;
      configuration = new double[] {exchanger.getWallMass(), exchanger.getWallCp(), exchanger.getShellHoldupVolume(),
          exchanger.getTubeHoldupVolume(), exchanger.getShellSideHtc(), exchanger.getTubeSideHtc(),
          exchanger.getHeatTransferArea()};
      wallTemperature = exchanger.getWallTemperature();
      dutyW = exchanger.duty;
      enabled = exchanger.isDynamicModelEnabled();
      cellCount = exchanger.getThermalCellCount();
      phaseEquilibrium = exchanger.isThermalPhaseEquilibriumEnabled();
      variablePressure = exchanger.isThermalVariablePressureEnabled();
      secondOrderCells = exchanger.isThermalSecondOrderCellsEnabled();
      balance = exchanger.lastBalance;
      outlets = new Stream.TransientState[] {((Stream) exchanger.getOutStream(0)).captureTransientState(),
          ((Stream) exchanger.getOutStream(1)).captureTransientState()};
    }
  }

  /**
   * Detached specification and cache state used by the thermal transaction boundary.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class SteadyStateSnapshot implements java.io.Serializable {
    private static final long serialVersionUID = 1000L;
    private final double NTU;
    private final double temperatureOut;
    private final double dT;
    private final double dH;
    private final double UAvalue;
    private final double hotColdDutyBalance;
    private final double guessOutTemperature;
    private final double thermalEffectiveness;
    private final double lastSalinity0;
    private final double lastSalinity1;
    private final double deltaT;
    private final double ratingU;
    private final double ratingArea;
    private final double designDuty;
    private final double designUAValue;
    private final double minApproachTemperature;
    private final double maxShellPressureDrop;
    private final double maxTubePressureDrop;
    private final double lastInStream2Temperature;
    private final double lastInStream2Pressure;
    private final double lastInStream2FlowRate;
    private final double lastUAvalue;
    private final Double lastSpecifiedEffectiveness;
    private final double lastTemperature;
    private final double lastPressure;
    private final double lastFlowRate;
    private final double lastOutPressure;
    private final double lastOutTemperature;
    private final double lastDuty;
    private final double lastPressureDrop;
    private final boolean setTemperature;
    private final boolean firstTime;
    private final boolean useDeltaT;
    private final boolean useRatingPressureDrop;
    private final boolean hxCapacityAnalysisEnabled;
    private final boolean hxAutoSized;
    private final boolean modeObservationPending;
    private final String temperatureOutUnit;
    private final String guessOutTemperatureUnit;
    private final String flowArrangement;
    private final int outStreamSpecificationNumber;
    private final int shellPasses;
    private final DesignMode designMode;
    private final double[] lastInStream2Composition;
    private final double[] lastComposition;
    private final HeatExchangerTemperatureProfile zoneProfile;

    /**
     * Captures the current specification without replacing referenced data.
     *
     * @param source actual equipment instance
     */
    private SteadyStateSnapshot(HeatExchanger source) {
      NTU = source.NTU;
      temperatureOut = source.temperatureOut;
      dT = source.dT;
      dH = source.dH;
      UAvalue = source.UAvalue;
      hotColdDutyBalance = source.hotColdDutyBalance;
      guessOutTemperature = source.guessOutTemperature;
      thermalEffectiveness = source.thermalEffectiveness;
      lastSalinity0 = source.lastSalinity0;
      lastSalinity1 = source.lastSalinity1;
      deltaT = source.deltaT;
      ratingU = source.ratingU;
      ratingArea = source.ratingArea;
      designDuty = source.designDuty;
      designUAValue = source.designUAValue;
      minApproachTemperature = source.minApproachTemperature;
      maxShellPressureDrop = source.maxShellPressureDrop;
      maxTubePressureDrop = source.maxTubePressureDrop;
      lastInStream2Temperature = source.lastInStream2Temperature;
      lastInStream2Pressure = source.lastInStream2Pressure;
      lastInStream2FlowRate = source.lastInStream2FlowRate;
      lastUAvalue = source.lastUAvalue;
      lastSpecifiedEffectiveness = source.lastSpecifiedEffectiveness;
      lastTemperature = source.lastTemperature;
      lastPressure = source.lastPressure;
      lastFlowRate = source.lastFlowRate;
      lastOutPressure = source.lastOutPressure;
      lastOutTemperature = source.lastOutTemperature;
      lastDuty = source.lastDuty;
      lastPressureDrop = source.lastPressureDrop;
      setTemperature = source.setTemperature;
      firstTime = source.firstTime;
      useDeltaT = source.useDeltaT;
      useRatingPressureDrop = source.useRatingPressureDrop;
      hxCapacityAnalysisEnabled = source.hxCapacityAnalysisEnabled;
      hxAutoSized = source.hxAutoSized;
      modeObservationPending = source.modeObservationPending;
      temperatureOutUnit = source.temperatureOutUnit;
      guessOutTemperatureUnit = source.guessOutTemperatureUnit;
      flowArrangement = source.flowArrangement;
      outStreamSpecificationNumber = source.outStreamSpecificationNumber;
      shellPasses = source.shellPasses;
      designMode = source.designMode;
      lastInStream2Composition = source.lastInStream2Composition == null ? null
          : source.lastInStream2Composition.clone();
      lastComposition = source.lastComposition == null ? null : source.lastComposition.clone();
      zoneProfile = source.zoneProfile;
    }

    /**
     * Restores specification and cache values on the same live equipment.
     *
     * @param target original equipment instance
     */
    private void restore(HeatExchanger target) {
      target.NTU = NTU;
      target.temperatureOut = temperatureOut;
      target.dT = dT;
      target.dH = dH;
      target.UAvalue = UAvalue;
      target.hotColdDutyBalance = hotColdDutyBalance;
      target.guessOutTemperature = guessOutTemperature;
      target.thermalEffectiveness = thermalEffectiveness;
      target.lastSalinity0 = lastSalinity0;
      target.lastSalinity1 = lastSalinity1;
      target.deltaT = deltaT;
      target.ratingU = ratingU;
      target.ratingArea = ratingArea;
      target.designDuty = designDuty;
      target.designUAValue = designUAValue;
      target.minApproachTemperature = minApproachTemperature;
      target.maxShellPressureDrop = maxShellPressureDrop;
      target.maxTubePressureDrop = maxTubePressureDrop;
      target.lastInStream2Temperature = lastInStream2Temperature;
      target.lastInStream2Pressure = lastInStream2Pressure;
      target.lastInStream2FlowRate = lastInStream2FlowRate;
      target.lastUAvalue = lastUAvalue;
      target.lastSpecifiedEffectiveness = lastSpecifiedEffectiveness;
      target.lastTemperature = lastTemperature;
      target.lastPressure = lastPressure;
      target.lastFlowRate = lastFlowRate;
      target.lastOutPressure = lastOutPressure;
      target.lastOutTemperature = lastOutTemperature;
      target.lastDuty = lastDuty;
      target.lastPressureDrop = lastPressureDrop;
      target.setTemperature = setTemperature;
      target.firstTime = firstTime;
      target.useDeltaT = useDeltaT;
      target.useRatingPressureDrop = useRatingPressureDrop;
      target.hxCapacityAnalysisEnabled = hxCapacityAnalysisEnabled;
      target.hxAutoSized = hxAutoSized;
      target.modeObservationPending = modeObservationPending;
      target.temperatureOutUnit = temperatureOutUnit;
      target.guessOutTemperatureUnit = guessOutTemperatureUnit;
      target.flowArrangement = flowArrangement;
      target.outStreamSpecificationNumber = outStreamSpecificationNumber;
      target.shellPasses = shellPasses;
      target.designMode = designMode;
      target.lastInStream2Composition = lastInStream2Composition == null ? null : lastInStream2Composition.clone();
      target.lastComposition = lastComposition == null ? null : lastComposition.clone();
      target.zoneProfile = zoneProfile;
      target.ratingCalculator = null;
      target.hxCapacityConstraints.clear();
    }
  }

}
