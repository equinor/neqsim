package neqsim.process.equipment.splitter;

import java.io.Serializable;
import java.util.Arrays;
import neqsim.process.dynamics.TransientStateParticipant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.splitter.SplitterMechanicalDesign;
import neqsim.process.util.monitor.SplitterResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Divides one stream into several outlets with the same composition, temperature and pressure.
 *
 * <p>
 * Give the split with {@link #setSplitFactors(double[])} or {@link #setFlowRates(double[], String)}. Without either,
 * the feed is divided evenly over the outlets, so that no parallel leg runs without flow unnoticed.
 * {@link #isEvenSplitAssumed()} and {@link #validateSetup()} tell when that default is in use.
 * </p>
 *
 * <pre>{@code
 * Splitter splitter = new Splitter("compressor trains", gas, 2); // 50 % to each outlet
 * splitter.setSplitFactors(new double[] {0.7, 0.3}); // 70 % to outlet 0 and 30 % to outlet 1
 * }</pre>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Splitter extends ProcessEquipmentBaseClass implements SplitterInterface, CapacityConstrainedEquipment,
    TransientStateParticipant<Splitter.TransientState>, neqsim.process.design.AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Splitter.class);

  /**
   * Sentinel value for {@link #setFlowRates(double[], String)} marking an outlet that receives the remaining
   * (undetermined) inlet flow after the fixed outlets are met.
   */
  public static final double REMAINDER = -1.0;

  /** Direction of information flow used when the splitter participates in a dynamic process. */
  public enum TransientSplitMode {
    /**
     * Pressure-driven network: downstream equipment (valves) owns the branch flows and the splitter aggregates their
     * demand onto the inlet stream.
     */
    DOWNSTREAM_DEMAND,
    /**
     * Explicit algebraic pressure-network mode. Aggregates downstream demand even when calculateSteadyState is true; no
     * inventory or difference equation is introduced. The original DOWNSTREAM_DEMAND/steady-flag dispatch remains
     * unchanged.
     */
    DOWNSTREAM_DEMAND_ALWAYS,
    /** Prescribed split: the configured split factors or flow rates distribute the current inlet flow. */
    PRESCRIBED_SPLIT
  }

  /** Mechanical design for the splitter. */
  private SplitterMechanicalDesign mechanicalDesign;

  /** Splitter capacity constraints map. */
  private java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> splitterCapacityConstraints = new java.util.LinkedHashMap<String, neqsim.process.equipment.capacity.CapacityConstraint>();

  /** Whether capacity analysis is enabled. */
  private boolean splitterCapacityAnalysisEnabled = false;

  /** Design pressure drop [bar]. */
  private double designPressureDrop = 0.05;

  /** Maximum design velocity [m/s]. */
  private double maxDesignVelocity = 30.0;

  /** Whether the design flow has been set by auto-sizing. */
  private boolean autoSized = false;

  /** Direction of information flow in transient evaluations. */
  private TransientSplitMode transientSplitMode = TransientSplitMode.DOWNSTREAM_DEMAND;
  /** Stable identity used to associate checkpoints with this splitter. */
  private String transientStateIdentity = UUID.randomUUID().toString();

  /** Working thermodynamic system reference. */
  SystemInterface thermoSystem;
  /** Gas system reference. */
  SystemInterface gasSystem;
  /** Water system reference. */
  SystemInterface waterSystem;
  /** Liquid system reference. */
  SystemInterface liquidSystem;
  /** Cloned thermodynamic system reference. */
  SystemInterface thermoSystemCloned;
  /** Splitter inlet stream. */
  StreamInterface inletStream;
  /** Splitter outlet streams. */
  StreamInterface[] splitStream;
  /** Number of configured outlets. */
  protected int splitNumber = 1;
  /** Fractions of inlet flow directed to the outlets. */
  double[] splitFactor = evenSplit(1);
  /**
   * True while the split factors are the even default. False in files saved before this field existed, whose factors
   * are then taken as given.
   */
  private boolean evenSplitAssumed = true;
  /** Whether the use of the even default has been logged, so that repeated runs do not repeat the message. */
  private transient boolean evenSplitLogged = false;
  /** Configured outlet flow rates, including any remainder marker. */
  double[] flowRates;
  /** Unit used for configured outlet flow rates. */
  String flowUnit = "mole/sec";
  /** Split factors retained for recalculation checks. */
  protected double[] oldSplitFactor = null;
  /** Inlet temperature in K retained for recalculation checks. */
  protected double lastTemperature = 0.0;
  /** Inlet pressure in bara retained for recalculation checks. */
  protected double lastPressure = 0.0;
  /** Inlet mass flow rate in kg/h retained for recalculation checks. */
  protected double lastFlowRate = 0.0;
  /** Inlet molar composition retained for recalculation checks. */
  protected double[] lastComposition = null;
  /** Passive feed fingerprint from the last successful material split. */
  private AqueousTracerState lastAqueousTracerState;

  /**
   * Constructor for Splitter.
   *
   * @param name name of splitter
   */
  public Splitter(String name) {
    super(name);
    initMechanicalDesign();
  }

  /**
   * Constructor for Splitter.
   *
   *
   * @param name name of splitter
   *
   * @param inStream input stream
   */
  public Splitter(String name, StreamInterface inStream) {
    this(name);
    this.setInletStream(inStream);
  }

  /** {@inheritDoc} */
  @Override
  public MechanicalDesign getMechanicalDesign() {
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new SplitterMechanicalDesign(this);
  }

  /**
   * Getter for the field <code>inletStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getInletStream() {
    return inletStream;
  }

  /**
   * Creates a splitter that divides the inlet evenly until split factors or outlet flow rates are set.
   *
   * @param name name of splitter
   *
   * @param inletStream stream to divide
   *
   * @param number_of_splits number of outlets, at least one
   */
  public Splitter(String name, StreamInterface inletStream, int number_of_splits) {
    this(name);
    setSplitNumber(number_of_splits);
    this.setInletStream(inletStream);
  }

  /**
   * Creates split factors that give every outlet the same share of the feed.
   *
   * @param outlets number of outlets, at least one
   * @return one factor per outlet, with the sum 1.0
   */
  private static double[] evenSplit(int outlets) {
    double[] factors = new double[outlets];
    Arrays.fill(factors, 1.0 / outlets);
    return factors;
  }

  /**
   * Tells whether the outlets share the feed evenly only because no split has been given.
   *
   * @return true if there are several outlets and neither split factors nor outlet flow rates have been set for them
   */
  public boolean isEvenSplitAssumed() {
    return evenSplitAssumed && splitNumber > 1;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A split that was given for the same number of outlets is kept. With a new number of outlets the earlier split no
   * longer applies, and the feed is divided evenly until a new split is set.
   * </p>
   *
   * @throws IllegalArgumentException if the number of outlets is less than one
   */
  @Override
  public void setSplitNumber(int number_of_splits) {
    if (number_of_splits < 1) {
      throw new IllegalArgumentException(
          "Splitter '" + getName() + "' needs at least one outlet, but got " + number_of_splits);
    }
    if (number_of_splits != splitNumber || evenSplitAssumed) {
      flowRates = null;
      splitNumber = number_of_splits;
      splitFactor = evenSplit(number_of_splits);
      evenSplitAssumed = true;
    }
    if (inletStream != null) {
      setInletStream(inletStream);
    }
  }

  /**
   * Sets the share of the feed that goes to each outlet. The values are weights and are normalized to the sum 1.0.
   *
   * @param splitFact one weight per outlet; negative values are set to zero
   */
  public void setSplitFactors(double[] splitFact) {
    double sum = 0.0;
    for (int i = 0; i < splitFact.length; i++) {
      if (splitFact[i] < 0.0) {
        splitFact[i] = 0.0;
      }
      sum += splitFact[i];
    }
    splitFactor = new double[splitFact.length];
    for (int i = 0; i < splitFact.length; i++) {
      splitFactor[i] = splitFact[i] / sum;
    }
    splitNumber = splitFact.length;
    flowRates = null;
    evenSplitAssumed = false;
    setInletStream(inletStream);
  }

  /**
   * Set outlet flow targets for the next calculation. Retained outlet indices keep their stream connections.
   *
   *
   * @param flowRates an array of type double
   *
   * @param flowUnit a {@link java.lang.String} object
   */
  public void setFlowRates(double[] flowRates, String flowUnit) {
    this.flowRates = flowRates.clone();
    this.flowUnit = flowUnit;
    // The placeholder fractions may match the previous solution even when the new targets do not.
    oldSplitFactor = null;

    evenSplitAssumed = false;
    splitNumber = flowRates.length;
    splitFactor = new double[flowRates.length];
    splitFactor[0] = 1.0;
    setInletStream(inletStream);
  }

  /**
   * Gets the configured outlet flow rates used to calculate split factors.
   *
   * @return a copy of the configured flow rates, or null if the splitter uses fixed split factors
   */
  public double[] getFlowRates() {
    return flowRates == null ? null : Arrays.copyOf(flowRates, flowRates.length);
  }

  /**
   * Gets the unit used for configured outlet flow rates.
   *
   * @return the flow-rate unit string used by {@link #setFlowRates(double[], String)}
   */
  public String getFlowUnit() {
    return flowUnit;
  }

  /**
   * Checks whether a configured outlet flow rate is the {@link #REMAINDER} sentinel.
   *
   *
   * @param flowRate the configured outlet flow rate to test
   *
   * @return {@code true} if the value marks a remainder outlet, {@code false} otherwise
   */
  private static boolean isRemainderMarker(double flowRate) {
    return Math.abs(flowRate - REMAINDER) < 1e-6;
  }

  /**
   * calcSplitFactors.
   */
  public void calcSplitFactors() {
    // Sanitize the configured flow rates before deriving split factors. Only the
    // REMAINDER sentinel (-1) marks an outlet as taking the remaining (undetermined)
    // flow. Any other negative value is physically invalid - for example a faulty
    // sensor reading fed through as a fixed setpoint - and is clamped to zero. Without
    // this, a negative fixed flow collided with the remainder detection and was itself
    // treated as a remainder stream, silently driving the real remainder outlet to zero
    // and producing a split that did not conserve mass.
    double[] fixedFlowRates = new double[flowRates.length];
    for (int i = 0; i < flowRates.length; i++) {
      if (isRemainderMarker(flowRates[i])) {
        fixedFlowRates[i] = REMAINDER;
      } else if (flowRates[i] < 0.0) {
        logger.warn(
            "Splitter {} received a negative fixed outlet flow {} on outlet {}; clamping to "
                + "zero. Use {} to mark an outlet as taking the remaining flow.",
            getName(), flowRates[i], i, REMAINDER);
        fixedFlowRates[i] = 0.0;
      } else {
        fixedFlowRates[i] = flowRates[i];
      }
    }

    double sum = 0.0;
    for (int i = 0; i < fixedFlowRates.length; i++) {
      if (fixedFlowRates[i] > 0.0) {
        sum += fixedFlowRates[i];
      }
    }

    double inletFlow = inletStream.getFlowRate(flowUnit);

    // Guard against fixed positive split flows exceeding the available inlet flow.
    // Without this, the remainder ("-1") stream would receive a negative flow and
    // the split would not conserve mass. Scale the fixed flows down proportionally
    // so their sum does not exceed the inlet and the remainder stream(s) get zero
    // flow. This makes, for example, a deep-turndown anti-surge recycle (recycle
    // demand larger than the compressor throughput) converge to a mass-consistent
    // full-recycle state instead of producing an oscillating mass imbalance.
    double scale = 1.0;
    if (sum > inletFlow && sum > 0.0) {
      scale = inletFlow / sum;
    }

    double effectiveSum = 0.0;
    for (int i = 0; i < fixedFlowRates.length; i++) {
      if (fixedFlowRates[i] > 0.0) {
        effectiveSum += fixedFlowRates[i] * scale;
      }
    }

    // Count the remainder outlets so the leftover inlet flow can be shared among all of
    // them. Computing the leftover once (rather than per marker) is essential: when more
    // than one outlet is set to REMAINDER, recomputing inletFlow - effectiveSum inside the
    // loop drove every remainder outlet after the first to zero flow, breaking mass
    // conservation and silently forcing outlet 0 to absorb the mismatch in run().
    int remainderCount = 0;
    for (int i = 0; i < fixedFlowRates.length; i++) {
      if (isRemainderMarker(fixedFlowRates[i])) {
        remainderCount++;
      }
    }

    double missingFlowRate = 0.0;
    if (remainderCount > 0) {
      missingFlowRate = inletFlow - effectiveSum;
      if (missingFlowRate < 0.0) {
        missingFlowRate = 0.0;
      }
      effectiveSum += missingFlowRate;
    }

    // Distribute the leftover flow equally among all remainder outlets so multiple
    // REMAINDER markers each receive a deterministic, mass-conserving share.
    double perRemainderFlow = remainderCount > 0 ? missingFlowRate / remainderCount : 0.0;

    splitFactor = new double[fixedFlowRates.length];
    for (int i = 0; i < fixedFlowRates.length; i++) {
      if (isRemainderMarker(fixedFlowRates[i])) {
        splitFactor[i] = effectiveSum > 0.0 ? perRemainderFlow / effectiveSum : 0.0;
      } else {
        splitFactor[i] = effectiveSum > 0.0 ? (fixedFlowRates[i] * scale) / effectiveSum : 0.0;
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    if (this.inletStream != inletStream) {
      oldSplitFactor = null;
    }
    this.inletStream = inletStream;
    if (inletStream == null) {
      return;
    }
    if (splitStream == null || splitStream.length != splitNumber) {
      int retained = splitStream == null ? 0 : Math.min(splitStream.length, splitNumber);
      StreamInterface[] outlets = splitStream == null ? new StreamInterface[splitNumber]
          : Arrays.copyOf(splitStream, splitNumber);
      for (int i = retained; i < splitNumber; i++) {
        outlets[i] = new Stream("Split Stream_" + i, inletStream.getThermoSystem().clone());
      }
      oldSplitFactor = null;
      splitStream = outlets;
    }
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getSplitStream(int i) {
    return splitStream[i];
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    if (inletStream != null) {
      return Collections.singletonList(inletStream);
    }
    return Collections.emptyList();
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    if (splitStream != null) {
      return Collections.unmodifiableList(Arrays.asList(splitStream));
    }
    return Collections.emptyList();
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    // Check if inlet stream needs recalculation first
    if (inletStream.needRecalculation()) {
      return true;
    }
    if (lastComposition == null || inletStream.getFluid().getFlowRate("kg/hr") <= 0.0 || lastFlowRate <= 0.0
        || !inletStream.getFluid().getAqueousTracerState()
            .equals(lastAqueousTracerState == null ? AqueousTracerState.empty() : lastAqueousTracerState)) {
      return true;
    }
    if (inletStream.getFluid().getTemperature() == lastTemperature
        && inletStream.getFluid().getPressure() == lastPressure
        && Math.abs(inletStream.getFluid().getFlowRate("kg/hr") - lastFlowRate)
            / inletStream.getFluid().getFlowRate("kg/hr") < 1e-6
        && Arrays.equals(splitFactor, oldSplitFactor)
        && Arrays.equals(inletStream.getFluid().getMolarComposition(), lastComposition)) {
      return false;
    } else {
      return true;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    oldSplitFactor = null;
    if (!inletStream.getFluid().getAqueousTracerState().hasPositiveMass() && checkAndHandleLowFlow(inletStream, id)) {
      // Propagate zero flow to all split outlets so downstream equipment also auto-bypasses.
      propagateZeroFlow(id, splitStream);
      for (StreamInterface branch : splitStream) {
        branch.getFluid().setAqueousTracerState(inletStream.getFluid().getAqueousTracerState());
      }
      lastAqueousTracerState = inletStream.getFluid().getAqueousTracerState();
      return;
    }
    double totSplit = 0.0;
    if (isEvenSplitAssumed() && !evenSplitLogged) {
      logger.warn(
          "Splitter '{}' has no split factors or outlet flow rates. The feed is divided evenly over {} outlets.",
          getName(), splitNumber);
      evenSplitLogged = true;
    }

    if (flowRates != null) {
      calcSplitFactors();
    }

    for (int i = 0; i < splitNumber; i++) {
      if (splitFactor[i] < 0) {
        logger.debug("split factor negative = " + splitFactor[i]);
        splitFactor[i] = 0.0;
      }
      totSplit += splitFactor[i];
    }
    if (!Double.isFinite(totSplit) || totSplit <= 0.0) {
      logger.debug("total split factor is not positive and finite in splitter - totsplit = " + totSplit);
      Arrays.fill(splitFactor, 0.0);
      splitFactor[0] = 1.0;
    } else if (Math.abs(totSplit - 1.0) > 1e-10) {
      logger.debug("total split factor different from 1.0 in splitter - totsplit = " + totSplit);
      for (int i = 0; i < splitNumber; i++) {
        splitFactor[i] /= totSplit;
      }
    }

    SystemInterface inlet = inletStream.getThermoSystem();
    // Specialized fluids can rebuild model-specific state (e.g. reactions) during clone().
    boolean reuseEqualLoads = inlet.getClass() == SystemSrkEos.class && !inlet.isChemicalSystem()
        && inlet.getMixingRule() == EosMixingRuleType.CLASSIC;
    int flashedOutlet = -1;
    for (int i = 0; i < splitNumber; i++) {
      // Equal train loads have identical flash inputs, including the extensive component amounts.
      // Clone the calculated state, not the stream: downstream equipment can mutate each outlet.
      if (reuseEqualLoads && flashedOutlet >= 0 && splitFactor[i] == splitFactor[flashedOutlet]) {
        thermoSystem = splitStream[flashedOutlet].getThermoSystem().clone();
        splitStream[i].setThermoSystem(thermoSystem);
        continue;
      }
      thermoSystem = inlet.clone();
      splitStream[i].setThermoSystem(thermoSystem);
      if (splitFactor[i] <= 0.0) {
        // Preserve the feed phase/composition template. An empty branch has no equilibrium to flash.
        thermoSystem.setTotalFlowRate(0.0, "kg/hr");
        continue;
      }
      thermoSystem.init(0);
      for (int j = 0; j < inletStream.getThermoSystem().getPhase(0).getNumberOfComponents(); j++) {
        int index = inletStream.getThermoSystem().getPhase(0).getComponent(j).getComponentNumber();
        double moles = inletStream.getThermoSystem().getPhase(0).getComponent(j).getNumberOfmoles();
        double change = (moles * splitFactor[i] - moles > 0) ? 0.0 : moles * splitFactor[i] - moles;
        splitStream[i].getThermoSystem().addComponent(index, change);
      }
      if (!inlet.getAqueousTracerState().isEmpty()) {
        splitStream[i].getFluid().setAqueousTracerState(inlet.getAqueousTracerState().scaled(splitFactor[i]));
      }
      ThermodynamicOperations thermoOps = new ThermodynamicOperations(splitStream[i].getThermoSystem());
      thermoOps.TPflashForModel();
      // Mole scaling invalidates the cached extensive caloric properties.
      splitStream[i].getThermoSystem().init(2);
      flashedOutlet = i;
    }

    // Store inlet stream values for needRecalculation check (not split stream values)
    lastFlowRate = inletStream.getFluid().getFlowRate("kg/hr");
    lastTemperature = inletStream.getFluid().getTemperature();
    lastPressure = inletStream.getFluid().getPressure();
    lastComposition = inletStream.getFluid().getMolarComposition().clone();
    lastAqueousTracerState = inletStream.getFluid().getAqueousTracerState();
    oldSplitFactor = Arrays.copyOf(splitFactor, splitFactor.length);

    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());

    if ((getCalculateSteadyState() && transientSplitMode != TransientSplitMode.DOWNSTREAM_DEMAND_ALWAYS)
        || transientSplitMode == TransientSplitMode.PRESCRIBED_SPLIT) {
      // A splitter has no material or energy inventory of its own, so a prescribed split is an
      // algebraic evaluation: each accepted step recalculates the outlet streams from the current
      // inlet and the configured split.
      run(id);
      if (!alreadyEvaluatedForStep) {
        increaseTime(dt);
      }
      return;
    }

    // Pressure-driven network: the downstream valves have already calculated their own branch
    // flows from Cv and pressure difference, so the splitter aggregates that demand onto the
    // inlet stream and reports the resulting split fractions.
    if (!alreadyEvaluatedForStep) {
      increaseTime(dt);
    }
    Mixer mixer = new Mixer("tmpMixer");
    for (int i = 0; i < splitStream.length; i++) {
      splitStream[i].setPressure(inletStream.getPressure());
      splitStream[i].setTemperature(inletStream.getTemperature("C"), "C");
      splitStream[i].run();
      mixer.addStream(splitStream[i]);
    }
    mixer.run();

    inletStream.setThermoSystem(mixer.getThermoSystem());
    inletStream.run();

    lastFlowRate = inletStream.getFluid().getFlowRate("kg/hr");
    lastTemperature = inletStream.getFluid().getTemperature();
    lastPressure = inletStream.getFluid().getPressure();
    lastComposition = inletStream.getFluid().getMolarComposition().clone();
    lastAqueousTracerState = inletStream.getFluid().getAqueousTracerState();

    double[] branchFlows = new double[splitStream.length];
    double totalFlow = 0.0;
    for (int i = 0; i < splitStream.length; i++) {
      branchFlows[i] = splitStream[i].getFlowRate("kg/hr");
      totalFlow += branchFlows[i];
    }
    if (totalFlow > 0.0) {
      double[] splits = new double[splitFactor.length];
      for (int i = 0; i < splitFactor.length; i++) {
        splits[i] = branchFlows[i] / totalFlow;
      }
      splitFactor = splits;
      evenSplitAssumed = false; // the downstream units have now decided the split
    }

    oldSplitFactor = Arrays.copyOf(splitFactor, splitFactor.length);
    setCalculationIdentifier(id);
  }

  /**
   * Refreshes branch pressure, temperature and composition before downstream hydraulic solves.
   *
   * <p>
   * Each branch retains its prior total molar demand (mol/s), including exact zero. Individual component amounts and
   * mass flow can change when composition changes; this is an initial demand guess, not an independently conserved
   * withdrawal. Downstream valves must next solve actual flow, then this splitter aggregates that demand before the
   * upstream inventory consumes it. This method neither advances clocks nor commits a calculation UUID.
   * </p>
   */
  public void refreshTransientBranchIntensiveState() {
    if (inletStream == null || splitStream == null || inletStream.getFluid() == null) {
      throw new IllegalStateException("Splitter inlet and branches must be initialized");
    }
    for (StreamInterface branch : splitStream) {
      double demand = branch.getFluid().getTotalNumberOfMoles();
      if (!Double.isFinite(demand) || demand < 0.0) {
        throw new IllegalStateException("Branch molar demand must be finite and nonnegative");
      }
      SystemInterface refreshed = inletStream.getFluid().clone();
      refreshed.setTotalNumberOfMoles(demand);
      if (demand > 0.0) {
        refreshed.initProperties();
      }
      branch.setThermoSystem(refreshed);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:splitter:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Splitter.class) {
      return "splitter subclass must extend its owned snapshot";
    }
    String issue = getBaseTransientStateCoverageIssue();
    if (issue != null) {
      return issue;
    }
    // The design-flow limit is rebuilt from its captured value on restore; other constraints are not captured.
    boolean onlyDesignFlowLimit = getMaxDesignVolumeFlow() > 0 && splitterCapacityConstraints.size() == 1
        && splitterCapacityConstraints.containsKey("volumeFlow");
    if (!onlyDesignFlowLimit && (splitterCapacityAnalysisEnabled || !splitterCapacityConstraints.isEmpty())) {
      return "splitter capacity constraints are not covered by the hydraulic snapshot";
    }
    if (!(inletStream instanceof Stream) || splitStream == null) {
      return "concrete initialized splitter streams required";
    }
    for (StreamInterface branch : splitStream) {
      if (branch == null || branch.getClass() != Stream.class) {
        return "concrete initialized splitter branches required";
      }
      if (branch.getFluid() == inletStream.getFluid()) {
        return "branch fluid must not alias the independently owned inlet fluid";
      }
      issue = ((Stream) branch).getTransientStateCoverageIssue();
      if (issue != null) {
        return "splitter branch: " + issue;
      }
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException("Cannot capture splitter '" + getName() + "': " + issue);
    }
    return new TransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState state) {
    if (state == null || !getTransientStateIdentity().equals(state.identity)) {
      throw new IllegalArgumentException("Snapshot belongs to another splitter");
    }
    if (splitStream.length != state.branches.length
        || !((Stream) inletStream).getTransientStateIdentity().equals(state.inletIdentity)) {
      throw new IllegalStateException("Splitter graph membership changed since checkpoint");
    }
    restoreBaseTransientState(state.base);
    splitterCapacityConstraints.clear();
    for (int i = 0; i < splitStream.length; i++) {
      ((Stream) splitStream[i]).restoreTransientState(state.branches[i]);
    }
    SystemInterface[] systems = new SystemInterface[5];
    for (int i = 0; i < systems.length; i++) {
      int alias = state.aliases[i];
      systems[i] = alias == -2 ? inletStream.getFluid()
          : alias >= 0 ? splitStream[alias].getFluid() : state.systems[i] == null ? null : state.systems[i].clone();
    }
    thermoSystem = systems[0];
    gasSystem = systems[1];
    waterSystem = systems[2];
    liquidSystem = systems[3];
    thermoSystemCloned = systems[4];
    splitNumber = state.branches.length;
    splitFactor = copy(state.splitFactor);
    evenSplitAssumed = state.evenSplitAssumed;
    flowRates = copy(state.flowRates);
    oldSplitFactor = copy(state.oldSplitFactor);
    lastComposition = copy(state.lastComposition);
    lastAqueousTracerState = state.lastAqueousTracerState;
    flowUnit = state.flowUnit;
    transientSplitMode = state.mode;
    lastTemperature = state.values[0];
    lastPressure = state.values[1];
    lastFlowRate = state.values[2];
    designPressureDrop = state.values[3];
    maxDesignVelocity = state.values[4];
    splitterCapacityAnalysisEnabled = state.capacityEnabled;
    if (mechanicalDesign != null) {
      mechanicalDesign.setMaxDesignVolumeFlow(state.values[5]);
    }
    if (state.values[5] > 0) {
      addDesignFlowConstraint();
    } else {
      splitterCapacityConstraints.remove("volumeFlow"); // a limit added after the checkpoint
    }
  }

  /**
   * Clones an optional scalar vector.
   *
   * @param values optional scalar vector
   * @return independent optional vector
   */
  private static double[] copy(double[] values) {
    return values == null ? null : values.clone();
  }

  /**
   * Bounded hydraulic checkpoint retaining stream identities and all transient caches/configuration. The inlet is an
   * independent graph participant, as for native hydraulic valves.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class TransientState implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;
    /** Identity of the splitter that owns this checkpoint. */
    private final String identity;
    /** Identity of the inlet stream. */
    private final String inletIdentity;
    /** Captured base equipment state. */
    private final ProcessEquipmentTransientState base;
    /** Captured outlet branch states. */
    private final Stream.TransientState[] branches;
    /** Cloned systems not aliased to an inlet or branch fluid. */
    private final SystemInterface[] systems;
    /** System aliases: -2 for inlet, a branch index, or -1 for an independent system. */
    private final int[] aliases;
    /** Captured outlet split factors. */
    private final double[] splitFactor;
    /** Captured flag for split factors that are the even default. */
    private final boolean evenSplitAssumed;
    /** Captured configured outlet flow rates. */
    private final double[] flowRates;
    /** Captured split factors used for recalculation checks. */
    private final double[] oldSplitFactor;
    /** Captured inlet composition used for recalculation checks. */
    private final double[] lastComposition;
    /** Captured immutable passive feed fingerprint. */
    private final AqueousTracerState lastAqueousTracerState;
    /** Captured inlet state and design scalars, in restore order. */
    private final double[] values;
    /** Unit for the captured outlet flow rates. */
    private final String flowUnit;
    /** Captured transient split mode. */
    private final TransientSplitMode mode;
    /** Captured capacity-analysis flag. */
    private final boolean capacityEnabled;

    /**
     * Captures the splitter's owned state.
     *
     * @param source actual splitter whose owned state is captured
     */
    private TransientState(Splitter source) {
      identity = source.getTransientStateIdentity();
      inletIdentity = ((Stream) source.inletStream).getTransientStateIdentity();
      base = source.captureBaseTransientState();
      branches = new Stream.TransientState[source.splitStream.length];
      for (int i = 0; i < branches.length; i++) {
        branches[i] = ((Stream) source.splitStream[i]).captureTransientState();
      }
      SystemInterface[] current = {source.thermoSystem, source.gasSystem, source.waterSystem, source.liquidSystem,
          source.thermoSystemCloned};
      systems = new SystemInterface[current.length];
      aliases = new int[current.length];
      Arrays.fill(aliases, -1);
      for (int i = 0; i < current.length; i++) {
        if (current[i] != null && current[i] == source.inletStream.getFluid()) {
          aliases[i] = -2;
        } else {
          for (int j = 0; j < branches.length; j++) {
            if (current[i] != null && current[i] == source.splitStream[j].getFluid()) {
              aliases[i] = j;
              break;
            }
          }
        }
        systems[i] = aliases[i] == -1 && current[i] != null ? current[i].clone() : null;
      }
      splitFactor = copy(source.splitFactor);
      evenSplitAssumed = source.evenSplitAssumed;
      flowRates = copy(source.flowRates);
      oldSplitFactor = copy(source.oldSplitFactor);
      lastComposition = copy(source.lastComposition);
      lastAqueousTracerState = source.lastAqueousTracerState;
      flowUnit = source.flowUnit;
      mode = source.transientSplitMode;
      values = new double[] {source.lastTemperature, source.lastPressure, source.lastFlowRate,
          source.designPressureDrop, source.maxDesignVelocity, source.getMaxDesignVolumeFlow()};
      capacityEnabled = source.splitterCapacityAnalysisEnabled;
    }
  }

  /**
   * Get the direction of information flow used in transient evaluations.
   *
   * @return configured transient split mode
   */
  public TransientSplitMode getTransientSplitMode() {
    return transientSplitMode;
  }

  /**
   * Select how the splitter participates in a dynamic process network.
   *
   * <p>
   * {@link TransientSplitMode#DOWNSTREAM_DEMAND} keeps the pressure-driven behaviour where downstream valves calculate
   * the branch flows. {@link TransientSplitMode#PRESCRIBED_SPLIT} distributes the current inlet flow according to the
   * configured split factors or flow rates, which is required when an upstream unit owns the flow.
   * </p>
   *
   * @param mode transient split mode; must not be null
   */
  public void setTransientSplitMode(TransientSplitMode mode) {
    if (mode == null) {
      throw new IllegalArgumentException("Transient split mode cannot be null");
    }
    this.transientSplitMode = mode;
  }

  /**
   * Getter for the field <code>splitFactor</code>.
   *
   *
   * @param i a int
   *
   * @return a double
   */
  public double getSplitFactor(int i) {
    return splitFactor[i];
  }

  /**
   * Gets the share of the feed that goes to each outlet. With outlet flow rates, the shares are known after a run.
   *
   * @return one fraction per outlet; the same fraction for all outlets if no split has been set
   */
  public double[] getSplitFactors() {
    return splitFactor;
  }

  /**
   * getSplitNumber.
   *
   * @return number of split outlets
   */
  public int getSplitNumber() {
    return splitNumber;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double inletFlow = getInletStream().getThermoSystem().getFlowRate(unit);
    double outletFlow = 0.0;
    for (int i = 0; i < splitStream.length; i++) {
      outletFlow += splitStream[i].getThermoSystem().getFlowRate(unit);
    }
    return outletFlow - inletFlow;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new SplitterResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    SplitterResponse res = new SplitterResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the splitter setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>Inlet stream is connected</li>
   * <li>Split factors are valid (sum to 1.0, all non-negative)</li>
   * <li>At least one split outlet is defined</li>
   * <li>A split has been given; otherwise a warning says that the feed is divided evenly</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Splitter has no name",
          "Set splitter name in constructor: new Splitter(\"MySplitter\")");
    }

    // Check: Inlet stream is connected
    if (inletStream == null) {
      result.addError("stream", "No inlet stream connected",
          "Set inlet stream: splitter.setInletStream(stream) or use constructor");
    } else if (inletStream.getThermoSystem() == null) {
      result.addError("stream", "Inlet stream has no fluid system",
          "Ensure inlet stream has a valid thermodynamic system");
    }

    // Check: At least one split outlet
    if (splitNumber <= 0) {
      result.addError("split", "No split outlets defined (splitNumber=" + splitNumber + ")",
          "Set number of splits: splitter.setSplitNumber(2)");
    }

    // Check: The user has decided the split
    if (isEvenSplitAssumed()) {
      result.addWarning("split",
          "No split factors or outlet flow rates are set; the feed is divided evenly over " + splitNumber + " outlets",
          "Set the split: splitter.setSplitFactors(new double[]{0.5, 0.5}) or splitter.setFlowRates(...)");
    }

    // Check: Split factors are valid
    if (splitFactor != null && splitFactor.length > 0) {
      double sum = 0.0;
      boolean hasNegative = false;
      for (int i = 0; i < splitFactor.length; i++) {
        if (splitFactor[i] < 0) {
          hasNegative = true;
        }
        sum += splitFactor[i];
      }

      if (hasNegative) {
        result.addError("split", "Split factors contain negative values",
            "All split factors must be >= 0: splitter.setSplitFactors(new double[]{0.5, 0.5})");
      }

      if (Math.abs(sum - 1.0) > 1e-6 && flowRates == null) {
        result.addWarning("split", "Split factors sum to " + sum + " (expected 1.0)",
            "Split factors are normalized automatically, but verify intended distribution");
      }
    }

    // Check: Split streams are initialized
    if (splitStream == null || splitStream.length != splitNumber) {
      result.addWarning("stream", "Split streams not fully initialized",
          "Call setInletStream() to initialize split streams");
    }

    return result;
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /**
   * Initialize splitter capacity constraints.
   */
  private void initializeSplitterCapacityConstraints() {
    splitterCapacityConstraints.clear();

    // Pressure drop constraint
    if (designPressureDrop > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint dpConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "pressureDrop", "bar", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      dpConstraint.setDesignValue(designPressureDrop);
      dpConstraint.setDescription("Pressure drop across splitter");
      dpConstraint.setValueSupplier(() -> {
        // Splitter typically has minimal pressure drop
        // In ideal case, all outlets have same pressure as inlet
        return 0.0; // Ideal splitter
      });
      splitterCapacityConstraints.put("pressureDrop", dpConstraint);
    }

    // Velocity constraint (if mechanical design available)
    if (mechanicalDesign != null && maxDesignVelocity > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint velConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "velocity", "m/s", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      velConstraint.setDesignValue(maxDesignVelocity);
      velConstraint.setDescription("Velocity in distribution header");
      velConstraint.setValueSupplier(() -> {
        if (inletStream != null && mechanicalDesign.getHeaderDiameter() > 0) {
          double volumeFlow = inletStream.getFlowRate("m3/hr") / 3600.0;
          double area = Math.PI * Math.pow(mechanicalDesign.getHeaderDiameter() / 2.0, 2);
          return volumeFlow / area;
        }
        return 0.0;
      });
      splitterCapacityConstraints.put("velocity", velConstraint);
    }

    if (getMaxDesignVolumeFlow() > 0) {
      addDesignFlowConstraint();
    }
  }

  /**
   * Adds or replaces the constraint comparing the actual inlet volume flow with the design flow.
   */
  private void addDesignFlowConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint flowConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
        "volumeFlow", "m3/hr", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN);
    flowConstraint.setDesignValue(getMaxDesignVolumeFlow());
    flowConstraint.setDescription("Inlet volume flow vs design flow");
    flowConstraint.setValueSupplier(() -> inletStream == null ? 0.0 : inletStream.getFlowRate("m3/hr"));
    splitterCapacityConstraints.put("volumeFlow", flowConstraint);
  }

  /**
   * Sets the design flow of the splitter, for instance from the velocity limit of its nozzles or branch piping. The
   * value is stored as the mechanical design maximum volume flow. Setting a limit enables capacity analysis. A value of
   * zero or less removes the limit.
   *
   * @param volumeFlow design actual inlet volume flow in m3/hr
   */
  public void setMaxDesignVolumeFlow(double volumeFlow) {
    if (mechanicalDesign == null) {
      initMechanicalDesign();
    }
    mechanicalDesign.setMaxDesignVolumeFlow(Math.max(volumeFlow, 0.0));
    if (volumeFlow > 0) {
      addDesignFlowConstraint();
      splitterCapacityAnalysisEnabled = true;
    } else {
      splitterCapacityConstraints.remove("volumeFlow");
      splitterCapacityAnalysisEnabled = splitterCapacityAnalysisEnabled && !splitterCapacityConstraints.isEmpty();
    }
  }

  /**
   * Gets the design flow of the splitter.
   *
   * @return design actual inlet volume flow in m3/hr, or zero when no limit is set
   */
  public double getMaxDesignVolumeFlow() {
    return mechanicalDesign == null ? 0.0 : mechanicalDesign.getMaxDesignVolumeFlow();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Runs the splitter and sets the design flow to the current actual inlet volume flow times the safety factor. Without
   * flow no limit is set.
   * </p>
   */
  @Override
  public void autoSize(double safetyFactor) {
    run();
    double volumeFlow = inletStream.getFlowRate("m3/hr");
    if (Double.isFinite(volumeFlow) && inletStream.getFlowRate("kg/hr") > 1e-6) {
      setMaxDesignVolumeFlow(volumeFlow * safetyFactor);
      autoSized = true;
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    return "Splitter " + getName() + ": design inlet volume flow " + getMaxDesignVolumeFlow() + " m3/hr";
  }

  /**
   * Sets the design pressure drop.
   *
   * @param pressureDrop design pressure drop in bar
   */
  public void setDesignPressureDrop(double pressureDrop) {
    this.designPressureDrop = pressureDrop;
    initializeSplitterCapacityConstraints();
  }

  /**
   * Gets the design pressure drop.
   *
   * @return design pressure drop in bar
   */
  public double getDesignPressureDrop() {
    return designPressureDrop;
  }

  /**
   * Sets the maximum design velocity.
   *
   * @param velocity max design velocity in m/s
   */
  public void setMaxDesignVelocity(double velocity) {
    this.maxDesignVelocity = velocity;
    initializeSplitterCapacityConstraints();
  }

  /**
   * Gets the maximum design velocity.
   *
   * @return max design velocity in m/s
   */
  public double getMaxDesignVelocity() {
    return maxDesignVelocity;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityAnalysisEnabled() {
    return splitterCapacityAnalysisEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void setCapacityAnalysisEnabled(boolean enabled) {
    this.splitterCapacityAnalysisEnabled = enabled;
    if (enabled && splitterCapacityConstraints.isEmpty()) {
      initializeSplitterCapacityConstraints();
    }
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    return java.util.Collections.unmodifiableMap(splitterCapacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : splitterCapacityConstraints.values()) {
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
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : splitterCapacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : splitterCapacityConstraints.values()) {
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
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : splitterCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        maxUtil = Math.max(maxUtil, constraint.getUtilization());
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    splitterCapacityConstraints.put(constraint.getName(), constraint);
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return splitterCapacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    splitterCapacityConstraints.clear();
  }
}
