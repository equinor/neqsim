package neqsim.process.equipment.util;

import static neqsim.util.util.ArrayUtils.copyArray;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.monitor.RecycleResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Recycle class for handling tear streams in process simulations.
 *
 * <p>
 * This class implements convergence acceleration methods for recycle calculations, including direct substitution,
 * Wegstein acceleration, and Broyden's method. Per-recycle acceleration acts on overall component mole fractions.
 * Temperature, pressure and total molar flow retain the current mixed/flashed return-stream values. Accelerated
 * compositions are applied through component inventories and a new TP flash, rather than by overwriting phase
 * fractions.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Recycle extends ProcessEquipmentBaseClass
    implements MixerInterface, TransientStateParticipant<Recycle.TransientState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Stable identity used for transaction provenance and foreign-snapshot rejection. */
  private String transientStateIdentity = UUID.randomUUID().toString();
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Recycle.class);

  protected ArrayList<StreamInterface> streams = new ArrayList<StreamInterface>(0);
  private ArrayList<String> downstreamProperty = new ArrayList<String>(0);
  private boolean preserveTransientInletState;
  protected int numberOfInputStreams = 0;
  protected StreamInterface mixedStream;
  StreamInterface lastIterationStream = null;
  private StreamInterface outletStream = null;
  private int priority = 100;
  boolean firstTime = true;
  int iterations = 0;
  int maxIterations = 10;
  /** Largest number of iterations kept for {@link #getTearStreamDiagnostics()}. */
  public static final int MAX_RECORDED_ITERATIONS = 200;
  /** Residuals of the current solve, oldest first. */
  private transient List<TearStreamDiagnostics.Iteration> recordedIterations;
  private double errorComposition = 1e10;
  private double errorFlow = 1e10;
  private double errorTemperature = 1e10;
  private double errorPressure = 1e10;
  private volatile boolean phaseStructureChanged;
  private double flowTolerance = 1e-2;
  private double compositionTolerance = 1e-2;
  private double temperatureTolerance = 1e-2;
  private double pressureTolerance = 1e-2;

  /**
   * Absolute change in loop mass flow (kg/hr) between the last two iterations. Unlike {@link #getErrorFlow()} this is
   * always a mass flow, so it can be compared against a physically meaningful tolerance.
   */
  private double absoluteFlowChange = Double.NaN;

  /**
   * Absolute flow tolerance in kg/hr. A value of 0.0 (the default) disables the criterion and restores pure
   * {@link #getErrorFlow()} checking.
   */
  private double absoluteFlowTolerance = 0.0;

  /** True once the caller has set an absolute flow tolerance, which then survives auto-tuning. */
  private boolean absoluteFlowToleranceExplicit = false;

  // Copy on write so a transaction can retain both maps by reference. Null also covers legacy serialized recycles.
  private Map<String, Double> componentTolerances;
  private Map<String, Double> componentFlowResiduals;
  /** Copy-on-write raw residual maps; null keeps absent-tracer execution allocation-free. */
  private Map<String, Double> aqueousTracerResiduals;
  private Map<String, Double> aqueousTracerAbsoluteResiduals;
  /** Native inlet fingerprint at the last raw comparison; detects stale accepted zero residuals. */
  private AqueousTracerState measuredAqueousTracerInputs;
  /** Null means the version-safe default relative tolerance of 1e-6. */
  private Double aqueousTracerRelativeTolerance;
  /** Null means no absolute tracer-flow tolerance. */
  private Double aqueousTracerAbsoluteToleranceKgPerHour;

  private double minimumFlow = 1e-20;

  // Acceleration method settings
  private AccelerationMethod accelerationMethod = AccelerationMethod.DIRECT_SUBSTITUTION;

  /** True once the caller has chosen an acceleration method; the adaptive upgrade then stands down. */
  private boolean accelerationMethodExplicit = false;
  /** Whether a stalling direct-substitution loop may upgrade itself to Wegstein. */
  private boolean adaptiveAcceleration = false;
  /** True once the caller has explicitly enabled or disabled adaptive acceleration. */
  private boolean adaptiveAccelerationExplicit = false;
  /** True when automatic convergence tuning, rather than the caller, enabled adaptive acceleration. */
  private boolean adaptiveAccelerationAutoManaged = false;
  /** True when the adaptive logic (not the caller) selected the current acceleration method. */
  private boolean accelerationAutoUpgraded = false;
  /** Flow error of the previous pass, used to detect a stalling loop. */
  private double previousErrorFlow = Double.NaN;
  /** Consecutive passes whose flow error failed to shrink materially. */
  private int stallingPasses = 0;
  /** A pass counts as stalling when the flow error is still above this fraction of the previous one. */
  private static final double ADAPTIVE_STALL_RATIO = 0.7;
  /** Consecutive stalling passes required before switching to Wegstein. */
  private static final int ADAPTIVE_STALL_PASSES = 3;
  /** q-factor ceiling applied on an adaptive upgrade so an oscillating loop can damp rather than only accelerate. */
  private static final double ADAPTIVE_WEGSTEIN_Q_MAX = 0.9;
  /** True once the caller has chosen a Wegstein q-factor ceiling. */
  private boolean wegsteinQMaxExplicit = false;

  // Wegstein acceleration fields
  /** Minimum bound for Wegstein q-factor to prevent divergence. */
  private double wegsteinQMin = -5.0;
  /** Maximum bound for Wegstein q-factor to prevent divergence. */
  private double wegsteinQMax = 0.0;
  /** Delay iterations before applying Wegstein (allows system to stabilize). */
  private int wegsteinDelayIterations = 2;
  /** Whether the accelerator works on component flows instead of overall mole fractions. */
  private boolean flowAcceleration = false;
  /** Largest change of the total return flow in one accelerated step, as a factor of the calculated return. */
  private static final double MAX_FLOW_EXTRAPOLATION = 3.0;
  /** Previous iteration input values for Wegstein slope calculation. */
  private double[] previousInputValues = null;
  /** Previous iteration output values for Wegstein slope calculation. */
  private double[] previousOutputValues = null;
  /** Current Wegstein q-factor values per variable. */
  private double[] wegsteinQFactors = null;

  // Broyden acceleration
  /** Broyden accelerator instance for multi-variable acceleration. */
  private BroydenAccelerator broydenAccelerator = null;

  /**
   * Constructor for Recycle.
   *
   * @param name a {@link java.lang.String} object
   */
  public Recycle(String name) {
    super(name);
  }

  /**
   * Setter for the field <code>compositionTolerance</code>.
   *
   * @param compositionTolerance a double
   */
  public void setCompositionTolerance(double compositionTolerance) {
    this.compositionTolerance = compositionTolerance;
  }

  /**
   * Getter for the field <code>compositionTolerance</code>.
   *
   * @return a double
   */
  public double getCompositionTolerance() {
    return this.compositionTolerance;
  }

  /**
   * Setter for the field <code>temperatureTolerance</code>.
   *
   * @param temperatureTolerance a double in % error
   */
  public void setTemperatureTolerance(double temperatureTolerance) {
    this.temperatureTolerance = temperatureTolerance;
  }

  /**
   * Getter for the field <code>temperatureTolerance</code>.
   *
   * @return a double
   */
  public double getTemperatureTolerance() {
    return this.temperatureTolerance;
  }

  /**
   * Sets the legacy flow tolerance: kg/sec below 1 kg/sec loop flow, percent otherwise. For example, 0.01 permits 0.01
   * kg/sec change on a 0.02 kg/sec loop (50%). The optional absolute tolerance is an OR criterion and cannot tighten
   * this threshold.
   *
   * @param flowTolerance tolerance in the units returned by flowBalanceCheck()
   */
  public void setFlowTolerance(double flowTolerance) {
    this.flowTolerance = flowTolerance;
  }

  /**
   * Getter for the field <code>flowTolerance</code>.
   *
   * @return a double
   */
  public double getFlowTolerance() {
    return this.flowTolerance;
  }

  /**
   * Setter for the pressure convergence tolerance.
   *
   * @param pressureTolerance relative pressure tolerance used to decide recycle convergence
   */
  public void setPressureTolerance(double pressureTolerance) {
    this.pressureTolerance = pressureTolerance;
  }

  /**
   * Getter for the pressure convergence tolerance.
   *
   * @return relative pressure tolerance used to decide recycle convergence
   */
  public double getPressureTolerance() {
    return this.pressureTolerance;
  }

  /**
   * Setter for the maximum number of recycle iterations.
   *
   * @param maxIterations maximum number of recycle iterations before validation flags the recycle
   */
  public void setMaxIterations(int maxIterations) {
    this.maxIterations = maxIterations;
  }

  /**
   * Getter for the maximum number of recycle iterations.
   *
   * @return maximum number of recycle iterations before validation flags the recycle
   */
  public int getMaxIterations() {
    return this.maxIterations;
  }

  /**
   * resetIterations.
   *
   * <p>
   * Called at the start of every process pass. The adaptive-acceleration bookkeeping deliberately survives it: a tear
   * stream that closes across process areas is updated only once per outer pass, so a stall counter that reset here
   * could never reach its threshold and the loop would stay on direct substitution forever. Use
   * {@link #resetAdaptiveAcceleration()} for a genuine fresh start.
   * </p>
   */
  public void resetIterations() {
    iterations = 0;
    recordedIterations = null;
    phaseStructureChanged = false;
    resetAccelerationState();
  }

  /** Clears the adaptive-acceleration bookkeeping and returns the loop to direct substitution. */
  public void resetAdaptiveAcceleration() {
    previousErrorFlow = Double.NaN;
    stallingPasses = 0;
    if (accelerationAutoUpgraded) {
      accelerationMethod = AccelerationMethod.DIRECT_SUBSTITUTION;
      accelerationAutoUpgraded = false;
    }
    resetAccelerationState();
  }

  /**
   * Gets the convergence record of the last solve: iterations, residual of each variable and limiting variable.
   *
   * @return the convergence record
   */
  public TearStreamDiagnostics getTearStreamDiagnostics() {
    List<TearStreamDiagnostics.Iteration> recorded = recordedIterations == null
        ? Collections.<TearStreamDiagnostics.Iteration>emptyList()
        : recordedIterations;
    return new TearStreamDiagnostics(this, recorded);
  }

  /** Records the residuals of the current iteration, keeping the latest {@link #MAX_RECORDED_ITERATIONS}. */
  private void recordIteration() {
    if (recordedIterations == null) {
      recordedIterations = new ArrayList<TearStreamDiagnostics.Iteration>();
    } else if (recordedIterations.size() >= MAX_RECORDED_ITERATIONS) {
      recordedIterations.remove(0);
    }
    recordedIterations.add(new TearStreamDiagnostics.Iteration(iterations, mixedStream.getFlowRate("kg/hr"), errorFlow,
        errorComposition, errorTemperature, errorPressure));
  }

  /**
   * Gets the current iteration count.
   *
   * @return number of iterations performed since last reset
   */
  public int getIterations() {
    return iterations;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return mixedStream.getThermoSystem();
  }

  /**
   * Setter for the field <code>downstreamProperty</code>.
   *
   * @param property a {@link java.util.ArrayList} object
   */
  public void setDownstreamProperty(ArrayList<String> property) {
    this.downstreamProperty = property;
  }

  /**
   * Setter for the field <code>downstreamProperty</code>.
   *
   * @param property a {@link java.lang.String} object
   */
  public void setDownstreamProperty(String property) {
    downstreamProperty.add(property);
  }

  /** {@inheritDoc} */
  @Override
  public void replaceStream(int i, StreamInterface newStream) {
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
    streams.set(i, newStream);
  }

  /** {@inheritDoc} */
  @Override
  public void addStream(StreamInterface newStream) {
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
    streams.add(newStream);

    if (numberOfInputStreams == 0) {
      mixedStream = streams.get(0).clone(this.getName() + " mixed stream");
      // mixedStream.getThermoSystem().setNumberOfPhases(2);
      // mixedStream.getThermoSystem().init(0);
      // mixedStream.getThermoSystem().init(3);
    }
    mixedStream.setEmptyThermoSystem(streams.get(0).getThermoSystem());
    numberOfInputStreams++;
    lastIterationStream = mixedStream.clone(this.getName() + " last iteration stream");
  }

  /**
   * getStream.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getStream(int i) {
    return streams.get(i);
  }

  /**
   * mixStream.
   */
  public void mixStream() {
    int index = 0;
    // String compName = new String();

    for (int k = 1; k < streams.size(); k++) {
      for (int i = 0; i < streams.get(k).getThermoSystem().getPhase(0).getNumberOfComponents(); i++) {
        boolean gotComponent = false;
        String componentName = streams.get(k).getThermoSystem().getPhase(0).getComponent(i).getName();
        // logger.info("adding: " + componentName);
        // int numberOfPhases = streams.get(k).getThermoSystem().getNumberOfPhases();

        double moles = streams.get(k).getThermoSystem().getPhase(0).getComponent(i).getNumberOfmoles();
        // logger.info("moles: " + moles + " " +
        // mixedStream.getThermoSystem().getPhase(0).getNumberOfComponents());
        for (int p = 0; p < mixedStream.getThermoSystem().getPhase(0).getNumberOfComponents(); p++) {
          if (mixedStream.getThermoSystem().getPhase(0).getComponent(p).getName().equals(componentName)) {
            gotComponent = true;
            index = mixedStream.getThermoSystem().getPhase(0).getComponent(p).getComponentNumber();
            break;
          }
        }

        if (gotComponent) {
          mixedStream.getThermoSystem().addComponent(index, moles);
        } else {
          mixedStream.getThermoSystem().addComponent(componentName, moles);
        }
      }
    }
    // mixedStream.getThermoSystem().init_x_y();
    // mixedStream.getThermoSystem().initBeta();
    // mixedStream.getThermoSystem().init(2);
    AqueousTracerState tracers = inputAqueousTracerState();
    if (!tracers.isEmpty()) {
      mixedStream.getFluid().setAqueousTracerState(tracers);
    }

  }

  /**
   * guessTemperature.
   *
   * @return a double
   */
  public double guessTemperature() {
    double gtemp = 0;
    for (int k = 0; k < streams.size(); k++) {
      gtemp += streams.get(k).getThermoSystem().getTemperature() * streams.get(k).getThermoSystem().getNumberOfMoles()
          / mixedStream.getThermoSystem().getNumberOfMoles();
    }
    return gtemp;
  }

  /**
   * calcMixStreamEnthalpy.
   *
   * @return a double
   */
  public double calcMixStreamEnthalpy() {
    double enthalpy = 0;
    for (int k = 0; k < streams.size(); k++) {
      streams.get(k).getThermoSystem().init(3);
      enthalpy += streams.get(k).getThermoSystem().getEnthalpy();
      // logger.info("total enthalpy k : " + ( ((Stream)
      // streams.get(k)).getThermoSystem()).getEnthalpy());
    }
    // logger.info("total enthalpy of streams: " + enthalpy);
    return enthalpy;
  }

  /** {@inheritDoc} */
  @Override
  @Deprecated
  public StreamInterface getOutStream() {
    return mixedStream;
  }

  /**
   * initiateDownstreamProperties.
   *
   * @param outstream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void initiateDownstreamProperties(StreamInterface outstream) {
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
    lastIterationStream = outstream.clone();
  }

  /**
   * setDownstreamProperties.
   */
  public void setDownstreamProperties() {
    if (downstreamProperty.size() > 0) {
      for (int i = 0; i < downstreamProperty.size(); i++) {
        if (downstreamProperty.get(i).equals("flow rate")) {
          mixedStream.setFlowRate(outletStream.getFlowRate("kg/hr"), "kg/hr");
        }
      }
    }
  }

  /**
   * Deactivates this recycle because its loop flow has collapsed below the configured {@link #getMinimumFlow()} cutoff.
   *
   * <p>
   * A recycle below the cutoff carries no physically meaningful inventory, so it is marked inactive and its four
   * residuals are reported as exactly zero. The previous-iteration snapshot is refreshed at the same time; without that
   * refresh the flow, temperature and pressure balance checks would keep comparing the (negligible) current stream
   * against a stale pre-collapse snapshot, so the recycle would report {@code solved() == false} forever. That in turn
   * makes the owning {@link neqsim.process.processmodel.ProcessSystem} report NOT SOLVED and spend its whole iteration
   * budget on a dead leg.
   * </p>
   *
   * @param inletSystem clone of the (negligible) inlet thermodynamic system to publish on the outlet
   * @param id current calculation identifier; {@code null} leaves existing recycle and outlet identifiers unchanged
   */
  private void deactivateOnLowFlow(SystemInterface inletSystem, UUID id) {
    // Units upstream of the tear still carry the previous return flow in the pass where the loop collapses.
    double previousFlow = lastIterationStream.getFlowRate("kg/hr");
    boolean collapsed = iterations > 0 && previousFlow >= minimumFlow && previousFlow > absoluteFlowTolerance;
    measureAqueousTracerFlows(lastIterationStream.getFluid(), inletSystem);
    isActive(collapsed || !aqueousTracersConverged());
    mixedStream.setThermoSystem(inletSystem);
    setErrorCompositon(0.0);
    setErrorFlow(collapsed ? flowBalanceCheck() : 0.0);
    setErrorTemperature(0.0);
    setErrorPressure(0.0);
    phaseStructureChanged = collapsed;
    absoluteFlowChange = collapsed ? previousFlow : 0.0;
    recordIteration();
    lastIterationStream = mixedStream.clone();
    outletStream.setThermoSystem(mixedStream.getThermoSystem());
    if (id != null) {
      outletStream.setCalculationIdentifier(id);
      setCalculationIdentifier(id);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    evaluateReturn(id, false);
  }

  /**
   * Enables direct transfer of an already equilibrated single inlet during transient stepping. The caller must supply a
   * flashed inlet. Mixing or specifying downstream properties still requires the normal flash.
   *
   * @param enabled true to preserve the incoming phase split and enthalpy without a redundant TP flash
   */
  public void setPreserveTransientInletState(boolean enabled) {
    preserveTransientInletState = enabled;
  }

  /**
   * Evaluates the return stream and convergence diagnostics.
   *
   * @param id calculation identifier
   * @param preserveInlet transfer a single unconstrained equilibrium inlet unchanged
   */
  private void evaluateReturn(UUID id, boolean preserveInlet) {
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
    requireOutletStream();
    iterations++;
    isActive(true);
    /*
     * if(firstTime || iterations>maxIterations) { firstTime=false; return; }
     */
    double enthalpy = 0.0;
    SystemInterface thermoSystem2 = streams.get(0).getThermoSystem().clone();
    if (numberOfInputStreams == 1 && thermoSystem2.getFlowRate("kg/hr") < minimumFlow) {
      deactivateOnLowFlow(thermoSystem2, id);
      return;
    }
    mixedStream.setThermoSystem(thermoSystem2);
    ThermodynamicOperations testOps = new ThermodynamicOperations(thermoSystem2);
    if (streams.size() > 1) {
      mixedStream.getThermoSystem().setNumberOfPhases(2);
      mixedStream.getThermoSystem().reInitPhaseType();
      mixedStream.getThermoSystem().init(0);

      mixStream();

      if (mixedStream.getFlowRate("kg/hr") < minimumFlow) {
        deactivateOnLowFlow(thermoSystem2, id);
        return;
      }

      setDownstreamProperties();
      try {
        enthalpy = calcMixStreamEnthalpy();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        return;
      }
      // logger.info("temp guess " + guessTemperature());
      mixedStream.getThermoSystem().setTemperature(guessTemperature());
      testOps.PHflash(enthalpy, 0);
      // logger.info("filan temp " + mixedStream.getTemperature());
    } else if (!preserveInlet || !downstreamProperty.isEmpty()) {
      setDownstreamProperties();
      testOps.TPflashForModel();
    }
    mixedStream.setCalculationIdentifier(id);

    // Test the fixed-point residual before damping or clipping can hide a nonconverged return.
    setErrorCompositon(compositionBalanceCheck());
    setErrorFlow(flowBalanceCheck());
    phaseStructureChanged = !sameActivePhases(mixedStream.getThermoSystem(), lastIterationStream.getThermoSystem());
    setErrorTemperature(temperatureBalanceCheck());
    setErrorPressure(pressureBalanceCheck());
    recordIteration();
    if (componentTolerances != null) {
      measureComponentFlows(lastIterationStream.getFluid(), mixedStream.getFluid());
    }

    measureAqueousTracerFlows(lastIterationStream.getFluid(), mixedStream.getFluid());

    // A changed component list invalidates all previous secant information.
    boolean sameComponents = hasSameComponentOrder(lastIterationStream, mixedStream);
    if (!sameComponents) {
      resetAccelerationState();
    }

    // Apply convergence acceleration if enabled and past delay period.
    if (sameComponents && accelerationMethod == AccelerationMethod.WEGSTEIN && iterations > wegsteinDelayIterations
        && lastIterationStream != null) {
      applyWegsteinToStream();
    } else if (sameComponents && accelerationMethod == AccelerationMethod.BROYDEN && lastIterationStream != null) {
      applyBroydenToStream();
    }

    updateAdaptiveAcceleration();
    lastIterationStream = mixedStream.clone();
    outletStream.setThermoSystem(mixedStream.getThermoSystem());
    outletStream.setCalculationIdentifier(id);

    // logger.info("enthalpy: " +
    // mixedStream.getThermoSystem().getEnthalpy());
    // logger.info("enthalpy: " + enthalpy);
    // logger.info("temperature: " +
    // mixedStream.getThermoSystem().getTemperature());

    // logger.info("beta " + mixedStream.getThermoSystem().getBeta());
    // outStream.setThermoSystem(mixedStream.getThermoSystem());
    setCalculationIdentifier(id);
  }

  /**
   * Publishes an already flashed coordinated estimate and seeds the next comparison with the same material. The
   * residuals measured on the raw physical pass remain authoritative.
   *
   * @param candidate thermodynamically consistent tear estimate
   */
  void publishCoordinatedEstimate(SystemInterface candidate) {
    mixedStream.setThermoSystem(candidate);
    lastIterationStream = mixedStream.clone();
    outletStream.setThermoSystem(candidate);
  }

  /**
   * Advances this recycle by one transient process evaluation.
   *
   * <p>
   * The same recycle object is used in both simulation modes. A steady-state {@link ProcessSystem} may call
   * {@link #run(UUID)} repeatedly until the tear stream converges. A transient process calls this method once in
   * flowsheet order. A consumer scheduled before this unit sees the previous return. For an explicit dynamic separator
   * with an algebraic outlet train, evaluate the train on the start-of-step withdrawals, then this recycle, then the
   * inlet mixer and finally the separator. This returns material and energy in the same interval without integrating
   * the vessel twice. A purely algebraic loop without an inventory requires a separate convergence solve.
   * </p>
   *
   * <p>
   * Steady-state Wegstein or Broyden acceleration is temporarily disabled during the transient evaluation. Applying
   * convergence acceleration between physical timesteps would introduce a non-physical state correction. The configured
   * acceleration method is restored unchanged for the next steady-state solve. This method deliberately works
   * regardless of {@link #getCalculateSteadyState()}, because a recycle has no independent differential inventory and
   * its transient role is an ordered algebraic transport evaluation.
   * </p>
   *
   * @param dt timestep in seconds
   * @param id calculation identifier shared by the physical timestep
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());
    AccelerationMethod configuredAccelerationMethod = accelerationMethod;
    boolean configuredAdaptiveAcceleration = adaptiveAcceleration;
    try {
      accelerationMethod = AccelerationMethod.DIRECT_SUBSTITUTION;
      adaptiveAcceleration = false;
      if (preserveTransientInletState && getClass() == Recycle.class) {
        evaluateReturn(id, true);
      } else {
        run(id);
      }
    } finally {
      accelerationMethod = configuredAccelerationMethod;
      adaptiveAcceleration = configuredAdaptiveAcceleration;
    }
    if (!alreadyEvaluatedForStep) {
      increaseTime(dt);
    }
  }

  /**
   * Flow residual between this iteration and the previous one.
   *
   * <p>
   * <b>The returned value is not dimensionally uniform.</b> Below 1 kg/sec it is the ABSOLUTE change in kg/sec; at or
   * above 1 kg/sec it is the RELATIVE change in PERCENT. A {@link #setFlowTolerance(double)} of 0.1 therefore means
   * "0.1 kg/sec" on a small loop but "0.1 %" on a large one, and the meaning flips discontinuously across the 1 kg/sec
   * threshold. A returned value of exactly 100 means the loop carried no flow on the previous iteration (a recycle that
   * collapsed and re-opened), not "100 kg/sec".
   * </p>
   *
   * <p>
   * This behaviour is retained for backward compatibility. Use {@link #getAbsoluteFlowChange()} for a properly
   * dimensioned residual (kg/hr) and {@link #setAbsoluteFlowTolerance(double)} for a scale-independent convergence
   * criterion.
   * </p>
   *
   * @return the flow residual, in kg/sec below 1 kg/sec and in percent at or above 1 kg/sec
   */
  public double flowBalanceCheck() {
    absoluteFlowChange = Math.abs(mixedStream.getFlowRate("kg/hr") - lastIterationStream.getFlowRate("kg/hr"));
    double abs_sum_errorFlow = 0.0;
    if (mixedStream.getFlowRate("kg/sec") < 1.0) {
      abs_sum_errorFlow += Math.abs(mixedStream.getFlowRate("kg/sec") - lastIterationStream.getFlowRate("kg/sec"));
    } else {
      abs_sum_errorFlow += Math.abs(mixedStream.getFlowRate("kg/sec") - lastIterationStream.getFlowRate("kg/sec"))
          / mixedStream.getFlowRate("kg/sec") * 100.0;
    }
    return abs_sum_errorFlow;
  }

  /**
   * Calculates the sum of absolute overall mole-fraction residuals. Phase fractions are not independent tear
   * coordinates and may change when the stream crosses a phase boundary.
   *
   * @return overall composition residual, or 10 when the component lists do not match
   */
  public double compositionBalanceCheck() {
    if (!hasSameComponentOrder(lastIterationStream, mixedStream)) {
      return 10.0;
    }

    double abs_sum_error = 0.0;
    for (int i = 0; i < mixedStream.getThermoSystem().getPhase(0).getNumberOfComponents(); i++) {
      abs_sum_error += Math.abs(mixedStream.getThermoSystem().getComponent(i).getz()
          - lastIterationStream.getThermoSystem().getComponent(i).getz());
    }

    return abs_sum_error;
  }

  /**
   * Compares temperatures of phases active in both iterations.
   *
   * @return sum of absolute relative differences, in percent
   */
  public double temperatureBalanceCheck() {
    return phaseBalanceCheck(true);
  }

  /**
   * Compares pressures of phases active in both iterations.
   *
   * @return sum of absolute relative differences, in percent
   */
  public double pressureBalanceCheck() {
    return phaseBalanceCheck(false);
  }

  private double phaseBalanceCheck(boolean temperature) {
    SystemInterface current = mixedStream.getThermoSystem();
    SystemInterface previous = lastIterationStream.getThermoSystem();
    double error = 0.0;
    for (int i = 0; i < current.getNumberOfPhases(); i++) {
      int j = matchingPhase(current, i, previous);
      if (j >= 0) {
        PhaseInterface now = current.getPhase(i);
        PhaseInterface then = previous.getPhase(j);
        double value = temperature ? now.getTemperature() : now.getPressure();
        double reference = temperature ? then.getTemperature() : then.getPressure();
        error += Math.abs((value - reference) / reference) * 100.0;
      }
    }
    return error;
  }

  private static boolean sameActivePhases(SystemInterface current, SystemInterface previous) {
    if (current.getNumberOfPhases() != previous.getNumberOfPhases()) {
      return false;
    }
    for (int i = 0; i < current.getNumberOfPhases(); i++) {
      if (matchingPhase(current, i, previous) < 0) {
        return false;
      }
    }
    return true;
  }

  // Match by type and occurrence so repeated types never reuse the same previous phase.
  private static int matchingPhase(SystemInterface current, int index, SystemInterface previous) {
    PhaseType type = current.getPhase(index).getType();
    int occurrence = 0;
    for (int i = 0; i < index; i++) {
      if (current.getPhase(i).getType() == type) {
        occurrence++;
      }
    }
    for (int j = 0; j < previous.getNumberOfPhases(); j++) {
      if (previous.getPhase(j).getType() == type && occurrence-- == 0) {
        return j;
      }
    }
    return -1;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pres) {
    for (int k = 0; k < streams.size(); k++) {
      streams.get(k).getThermoSystem().setPressure(pres);
    }
    mixedStream.getThermoSystem().setPressure(pres);
  }

  /** {@inheritDoc} */
  @Override
  public void setTemperature(double temp) {
    for (int k = 0; k < streams.size(); k++) {
      streams.get(k).getThermoSystem().setTemperature(temp);
    }
    mixedStream.getThermoSystem().setTemperature(temp);
  }

  /**
   * Require a relative change in the selected overall component flow below the given fraction. This is an additional
   * fixed-point check, independent of the bulk tolerances. Each call adds or replaces one component. Use its exact
   * fluid name, for example {@code methanol}.
   *
   * @param name component name in the recycle return
   * @param tolerance dimensionless fraction in (0, 1], for example 1e-4 for 0.01 percent
   * @throws IllegalArgumentException for a blank name or invalid tolerance. An unknown component raises the same
   * exception when the active return is evaluated.
   */
  public void setComponentTolerance(String name, double tolerance) {
    if (name == null || name.trim().isEmpty() || !Double.isFinite(tolerance) || tolerance <= 0 || tolerance > 1) {
      throw new IllegalArgumentException("Specify a component name and a finite relative tolerance in (0, 1]");
    }
    Map<String, Double> updated = new HashMap<String, Double>();
    if (componentTolerances != null) {
      updated.putAll(componentTolerances);
    }
    updated.put(name.trim(), tolerance);
    componentTolerances = Collections.unmodifiableMap(updated);
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
  }

  /** Remove all component flow checks and return to the bulk convergence criteria. */
  public void clearComponentTolerances() {
    componentTolerances = null;
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
  }

  /**
   * Return the last relative flow change before acceleration. For successive overall molar rates a and b, this is |a-b|
   * / max(|a|, |b|), or zero if both are zero. A constant molar mass cancels in the ratio.
   *
   * @param name exact name supplied to {@link #setComponentTolerance(String, double)}
   * @return dimensionless residual, or NaN without a comparable measurement
   */
  public double getComponentFlowResidual(String name) {
    Double residual = componentFlowResiduals == null ? null : componentFlowResiduals.get(name);
    return residual == null ? Double.NaN : residual;
  }

  /**
   * Sets explicit tracer convergence tolerances without changing the bulk recycle algorithm.
   *
   * <p>
   * All transported tracer identities are checked automatically. The default relative tolerance is 1e-6 and the
   * absolute tolerance is zero; a one-sided zero therefore has residual one at any positive trace size. Passive amounts
   * use direct substitution even when bulk composition uses Wegstein or Broyden acceleration.
   * </p>
   *
   * @param relative positive finite relative mass-flow tolerance
   * @param absoluteKgPerHour nonnegative finite optional absolute mass-flow tolerance in kg/hr
   */
  public void setAqueousTracerTolerance(double relative, double absoluteKgPerHour) {
    if (!Double.isFinite(relative) || relative <= 0.0 || !Double.isFinite(absoluteKgPerHour)
        || absoluteKgPerHour < 0.0) {
      throw new IllegalArgumentException("Tracer tolerances require positive relative and nonnegative absolute values");
    }
    aqueousTracerRelativeTolerance = relative;
    aqueousTracerAbsoluteToleranceKgPerHour = absoluteKgPerHour;
  }

  /**
   * Returns the last raw relative tracer residual measured before any bulk acceleration.
   *
   * @param name tracer identity
   * @return absolute change divided by the larger amount, zero for both-zero, or NaN if unmeasured
   */
  public double getAqueousTracerResidual(String name) {
    Double value = aqueousTracerResiduals == null ? null : aqueousTracerResiduals.get(name);
    return value == null ? Double.NaN : value;
  }

  /**
   * Returns the independently measured absolute raw tracer-flow change.
   *
   * @param name tracer identity
   * @return absolute change in kg/hr, or NaN if unmeasured
   */
  public double getAqueousTracerAbsoluteResidualKgPerHour(String name) {
    Double value = aqueousTracerAbsoluteResiduals == null ? null : aqueousTracerAbsoluteResiduals.get(name);
    return value == null ? Double.NaN : value;
  }

  /**
   * Returns the immutable raw relative tracer residuals from the latest comparison.
   *
   * @return raw relative tracer residuals, or an empty map when no tracer comparison was measured
   */
  public Map<String, Double> getAqueousTracerResiduals() {
    return aqueousTracerResiduals == null ? Collections.<String, Double>emptyMap() : aqueousTracerResiduals;
  }

  /**
   * Measures every identity present on either side of the raw fixed-point comparison.
   *
   * @param previous previous published tear material
   * @param current current unaccelerated return material
   */
  private void measureAqueousTracerFlows(SystemInterface previous, SystemInterface current) {
    AqueousTracerState before = previous.getAqueousTracerState();
    AqueousTracerState after = current.getAqueousTracerState();
    if (before.isEmpty() && after.isEmpty()) {
      return;
    }
    measuredAqueousTracerInputs = inputAqueousTracerState();
    Set<String> identities = new LinkedHashSet<String>(before.getTracers().keySet());
    identities.addAll(after.getTracers().keySet());
    Map<String, Double> relative = new LinkedHashMap<String, Double>();
    Map<String, Double> absolute = new LinkedHashMap<String, Double>();
    for (String name : identities) {
      double a = before.getMassKg(name);
      double b = after.getMassKg(name);
      double scale = Math.max(a, b);
      relative.put(name, scale == 0.0 ? 0.0 : Math.abs(b - a) / scale);
      absolute.put(name, Math.abs(b - a) * 3600.0);
    }
    aqueousTracerResiduals = Collections.unmodifiableMap(relative);
    aqueousTracerAbsoluteResiduals = Collections.unmodifiableMap(absolute);
  }

  /**
   * Applies passive residual criteria before inactive, zero-flow or bulk-convergence shortcuts.
   *
   * @return whether all raw tracer comparisons meet an explicitly stated tolerance
   */
  private boolean aqueousTracersConverged() {
    return getMaxNormalizedAqueousTracerError() <= 1.0;
  }

  /**
   * Exposes the same passive convergence criterion to controller residual and accepted-state checks.
   *
   * @return largest normalized raw passive error, zero when absent, infinity when unmeasured
   */
  double getMaxNormalizedAqueousTracerError() {
    if (aqueousTracerResiduals == null) {
      if (lastIterationStream != null && !lastIterationStream.getFluid().getAqueousTracerState().isEmpty()) {
        return Double.POSITIVE_INFINITY;
      }
      for (StreamInterface inlet : streams) {
        if (!inlet.getFluid().getAqueousTracerState().isEmpty()) {
          return Double.POSITIVE_INFINITY;
        }
      }
      return 0.0;
    }
    if (measuredAqueousTracerInputs == null || !measuredAqueousTracerInputs.equals(inputAqueousTracerState())) {
      return Double.POSITIVE_INFINITY;
    }
    double relativeTolerance = aqueousTracerRelativeTolerance == null ? 1e-6 : aqueousTracerRelativeTolerance;
    double absoluteTolerance = aqueousTracerAbsoluteToleranceKgPerHour == null ? 0.0
        : aqueousTracerAbsoluteToleranceKgPerHour;
    double worst = 0.0;
    for (Map.Entry<String, Double> entry : aqueousTracerResiduals.entrySet()) {
      double absolute = aqueousTracerAbsoluteResiduals.get(entry.getKey());
      double absoluteRatio = absolute == 0.0 ? 0.0
          : absoluteTolerance > 0.0 ? absolute / absoluteTolerance : Double.POSITIVE_INFINITY;
      worst = Math.max(worst, Math.min(entry.getValue() / relativeTolerance, absoluteRatio));
    }
    return worst;
  }

  /**
   * Samples the complete incoming passive material without an allocation for absent tracer states.
   *
   * @return immutable aggregate amount/provenance fingerprint
   */
  private AqueousTracerState inputAqueousTracerState() {
    AqueousTracerState state = AqueousTracerState.empty();
    for (StreamInterface inlet : streams) {
      state = state.plus(inlet.getFluid().getAqueousTracerState());
    }
    return state;
  }

  private void measureComponentFlows(SystemInterface previous, SystemInterface current) {
    Map<String, Double> measured = new HashMap<String, Double>();
    for (String name : componentTolerances.keySet()) {
      if (!current.hasComponent(name, false)) {
        throw new IllegalArgumentException("Recycle '" + getName() + "' has no return component '" + name + "'");
      }
      if (previous.hasComponent(name, false)) {
        // The phase inventory can change on flashing. Compare the whole stream, before publishing the new tear.
        double a = previous.getComponent(name).getNumberOfmoles();
        double b = current.getComponent(name).getNumberOfmoles();
        double scale = Math.max(Math.abs(a), Math.abs(b));
        measured.put(name, scale == 0.0 ? 0.0 : Math.abs(b - a) / scale);
      }
    }
    componentFlowResiduals = Collections.unmodifiableMap(measured);
  }

  /**
   * Largest component change divided by its tolerance, shared with the solver's stagnation check.
   *
   * @return zero when disabled, positive infinity when a requested comparison is unavailable
   */
  double getMaxNormalizedComponentError() {
    if (componentTolerances == null) {
      return 0.0;
    }
    double worst = 0.0;
    for (Map.Entry<String, Double> entry : componentTolerances.entrySet()) {
      double error = getComponentFlowResidual(entry.getKey());
      if (!Double.isFinite(error)) {
        return Double.POSITIVE_INFINITY;
      }
      worst = Math.max(worst, error / entry.getValue());
    }
    return worst;
  }

  /**
   * Set the four bulk tolerances. Separately configured component tolerances are retained.
   *
   * @param tolerance the tolerance to set
   */
  public void setTolerance(double tolerance) {
    this.flowTolerance = tolerance;
    this.temperatureTolerance = tolerance;
    this.compositionTolerance = tolerance;
    this.pressureTolerance = tolerance;
  }

  /**
   * Gets the current acceleration method used for convergence.
   *
   * @return the acceleration method
   */
  public AccelerationMethod getAccelerationMethod() {
    return accelerationMethod;
  }

  /**
   * Sets the acceleration method for convergence.
   *
   * @param method the acceleration method to use
   */
  public void setAccelerationMethod(AccelerationMethod method) {
    this.accelerationMethod = method;
    this.accelerationMethodExplicit = true;
    this.accelerationAutoUpgraded = false;
    // Reset acceleration state when method changes
    resetAccelerationState();
  }

  /**
   * Whether a direct-substitution loop that stops converging may switch itself to Wegstein acceleration.
   *
   * @return true if adaptive acceleration is enabled
   */
  public boolean isAdaptiveAcceleration() {
    return adaptiveAcceleration;
  }

  /**
   * Enables or disables adaptive acceleration explicitly.
   *
   * <p>
   * Direct substitution is robust but converges slowly, and a low-flow loop can oscillate instead of settling, forcing
   * the surrounding process to iterate to its budget. When enabled, a loop whose flow error stops shrinking for
   * {@value #ADAPTIVE_STALL_PASSES} consecutive passes switches itself to {@link AccelerationMethod#WEGSTEIN}, which
   * damps the oscillation and converges to the same solution. Calling
   * {@link #setAccelerationMethod(AccelerationMethod)} pins the method and disables the upgrade.
   * </p>
   *
   * <p>
   * Adaptive acceleration is disabled for an ordinary legacy {@code ProcessSystem.run()}. Automatic convergence tuning
   * may enable it for {@code runUntilConverged(...)} unless the caller has made an explicit choice here.
   * </p>
   *
   * @param adaptiveAcceleration true to let a stalling loop accelerate itself
   */
  public void setAdaptiveAcceleration(boolean adaptiveAcceleration) {
    this.adaptiveAcceleration = adaptiveAcceleration;
    adaptiveAccelerationExplicit = true;
    adaptiveAccelerationAutoManaged = false;
    if (!adaptiveAcceleration && accelerationAutoUpgraded) {
      resetAdaptiveAcceleration();
    }
  }

  /**
   * Enables adaptive acceleration on behalf of automatic convergence tuning.
   *
   * @return true when the tuner owns adaptive acceleration for this recycle
   */
  public boolean applyAutoAdaptiveAcceleration() {
    if (adaptiveAccelerationExplicit) {
      return false;
    }
    adaptiveAcceleration = true;
    adaptiveAccelerationAutoManaged = true;
    return true;
  }

  /**
   * Clears an automatically enabled adaptive-acceleration setting without touching a caller-owned choice.
   *
   * @return true when an automatic setting was cleared
   */
  public boolean resetAutoAdaptiveAcceleration() {
    if (!adaptiveAccelerationAutoManaged) {
      return false;
    }
    adaptiveAcceleration = false;
    adaptiveAccelerationAutoManaged = false;
    resetAdaptiveAcceleration();
    return true;
  }

  /**
   * Whether automatic convergence tuning owns the adaptive-acceleration setting.
   *
   * @return true when the setting is auto-managed
   */
  public boolean isAdaptiveAccelerationAutoManaged() {
    return adaptiveAccelerationAutoManaged;
  }

  /**
   * Whether the current acceleration method was selected by the adaptive logic rather than by the caller.
   *
   * @return true if this loop upgraded itself to an accelerated method
   */
  public boolean isAccelerationAutoUpgraded() {
    return accelerationAutoUpgraded;
  }

  /**
   * Upgrades a stalling direct-substitution loop to Wegstein acceleration.
   *
   * <p>
   * Called once per pass after the errors have been evaluated. A pass counts as stalling when the flow error is still
   * above {@value #ADAPTIVE_STALL_RATIO} of the previous one - i.e. the loop is oscillating or crawling rather than
   * contracting.
   * </p>
   */
  private void updateAdaptiveAcceleration() {
    if (!adaptiveAcceleration || accelerationMethodExplicit
        || accelerationMethod != AccelerationMethod.DIRECT_SUBSTITUTION) {
      return;
    }
    double error = Math.abs(getErrorFlow());
    if (Double.isNaN(error) || Double.isInfinite(error)) {
      return;
    }
    if (!Double.isNaN(previousErrorFlow) && error > ADAPTIVE_STALL_RATIO * previousErrorFlow) {
      stallingPasses++;
    } else {
      stallingPasses = 0;
    }
    previousErrorFlow = error;
    if (stallingPasses >= ADAPTIVE_STALL_PASSES) {
      accelerationMethod = AccelerationMethod.WEGSTEIN;
      accelerationAutoUpgraded = true;
      stallingPasses = 0;
      // The default ceiling of 0.0 only permits extrapolation; an oscillating loop needs a positive q to damp.
      if (!wegsteinQMaxExplicit) {
        wegsteinQMax = ADAPTIVE_WEGSTEIN_Q_MAX;
      }
      resetAccelerationState();
      logger.debug("Recycle {} stalled on direct substitution - switching to Wegstein acceleration", getName());
    }
  }

  /**
   * Gets the minimum bound for Wegstein q-factor.
   *
   * @return the minimum q-factor
   */
  public double getWegsteinQMin() {
    return wegsteinQMin;
  }

  /**
   * Sets the minimum bound for Wegstein q-factor. Default is -5.0. More negative values allow stronger acceleration but
   * risk instability.
   *
   * @param qMin the minimum q-factor
   */
  public void setWegsteinQMin(double qMin) {
    this.wegsteinQMin = qMin;
  }

  /**
   * Gets the maximum bound for Wegstein q-factor.
   *
   * @return the maximum q-factor
   */
  public double getWegsteinQMax() {
    return wegsteinQMax;
  }

  /**
   * Sets the maximum bound for Wegstein q-factor. Default is 0.0 (no acceleration beyond direct substitution). Positive
   * values can help with oscillating systems.
   *
   * @param qMax the maximum q-factor
   */
  public void setWegsteinQMax(double qMax) {
    this.wegsteinQMax = qMax;
    this.wegsteinQMaxExplicit = true;
  }

  /**
   * Returns whether the total return flow is accelerated together with its composition.
   *
   * @return true when the accelerator works on component flows
   */
  public boolean isFlowAcceleration() {
    return flowAcceleration;
  }

  /**
   * Selects the variables of the {@link AccelerationMethod#WEGSTEIN} and {@link AccelerationMethod#BROYDEN} methods.
   *
   * <p>
   * The default accelerates overall mole fractions only, and the total flow follows the calculated return. A loop that
   * returns most of its own flow, such as scrubber condensate that flashes off again in a hot separator, is slow in the
   * flow itself and gains little from that. With flow acceleration the variables are the component molar flows, so
   * composition and total flow are extrapolated together. One step changes the total flow by at most a factor of three
   * from the calculated return, and a component is never extrapolated to zero. Convergence is still tested on the
   * unaccelerated return. The setting has no effect with {@link AccelerationMethod#DIRECT_SUBSTITUTION}.
   * </p>
   *
   * @param flowAcceleration true to accelerate component molar flows, false for overall mole fractions only
   */
  public void setFlowAcceleration(boolean flowAcceleration) {
    if (this.flowAcceleration != flowAcceleration) {
      resetAccelerationState();
    }
    this.flowAcceleration = flowAcceleration;
  }

  /**
   * Gets the number of delay iterations before Wegstein acceleration is applied.
   *
   * @return the delay iterations
   */
  public int getWegsteinDelayIterations() {
    return wegsteinDelayIterations;
  }

  /**
   * Sets the number of delay iterations before Wegstein acceleration is applied. This allows the system to stabilize
   * before acceleration. Default is 2.
   *
   * @param delayIterations number of iterations to delay
   */
  public void setWegsteinDelayIterations(int delayIterations) {
    this.wegsteinDelayIterations = delayIterations;
  }

  /**
   * Gets the current Wegstein q-factors in the legacy layout [T, P, molar flow, composition...]. The first three
   * entries are always zero because these properties use direct substitution. The remaining entries describe overall
   * mole fractions in component order, before clipping and normalization. Use {@link #getCompositionWegsteinQFactors()}
   * for the actual composition-only accelerator coordinates.
   *
   * @return defensive copy with three reserved zero entries, or null if not yet calculated
   */
  public double[] getWegsteinQFactors() {
    if (wegsteinQFactors == null) {
      return null;
    }
    double[] factors = new double[3 + wegsteinQFactors.length];
    System.arraycopy(wegsteinQFactors, 0, factors, 3, wegsteinQFactors.length);
    return factors;
  }

  /**
   * Gets the Wegstein factors in component order. They refer to the accelerated overall mole fractions, or to the
   * component molar flows with {@link #setFlowAcceleration(boolean) flow acceleration}.
   *
   * @return defensive copy of composition factors before clipping and normalization, or null before calculation
   */
  public double[] getCompositionWegsteinQFactors() {
    return wegsteinQFactors != null ? wegsteinQFactors.clone() : null;
  }

  /**
   * Resets the acceleration state for a new convergence cycle.
   */
  public void resetAccelerationState() {
    previousInputValues = null;
    previousOutputValues = null;
    wegsteinQFactors = null;
    if (broydenAccelerator != null) {
      broydenAccelerator.reset();
    }
  }

  /**
   * Gets the Broyden accelerator instance, creating one if needed.
   *
   * @return the Broyden accelerator
   */
  public BroydenAccelerator getBroydenAccelerator() {
    if (broydenAccelerator == null) {
      broydenAccelerator = new BroydenAccelerator();
    }
    return broydenAccelerator;
  }

  /**
   * Checks the identity and order of the component coordinates in two streams.
   *
   * @param first previous tear estimate
   * @param second current return stream
   * @return true when the coordinates can share acceleration history
   */
  private boolean hasSameComponentOrder(StreamInterface first, StreamInterface second) {
    if (first == null || second == null
        || first.getFluid().getNumberOfComponents() != second.getFluid().getNumberOfComponents()) {
      return false;
    }
    for (int i = 0; i < first.getFluid().getNumberOfComponents(); i++) {
      if (!first.getFluid().getComponent(i).getComponentName()
          .equals(second.getFluid().getComponent(i).getComponentName())) {
        return false;
      }
    }
    return true;
  }

  /**
   * Extracts only the variables that are actually accelerated: overall mole fractions, or component molar flows with
   * {@link #setFlowAcceleration(boolean) flow acceleration}. Neither phase compositions nor the independently flashed
   * temperature and pressure enter the secant system.
   *
   * @param stream the stream to extract values from
   * @return accelerated variables in component order
   */
  private double[] extractStreamValues(StreamInterface stream) {
    SystemInterface fluid = stream.getThermoSystem();
    double[] values = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < values.length; i++) {
      values[i] = flowAcceleration ? fluid.getComponent(i).getNumberOfmoles() : fluid.getComponent(i).getz();
    }
    return values;
  }

  /**
   * Applies Wegstein acceleration to calculate accelerated values.
   *
   * <p>
   * The Wegstein method uses the formula: x_{n+1} = q * x_n + (1-q) * g(x_n) where q = s / (s - 1) and s is the slope
   * estimate.
   *
   * <p>
   * The q-factor is bounded to prevent divergence: - q between qMin and qMax (typically -5 to 0) - q = 0 corresponds to
   * direct substitution - Negative q provides acceleration for monotonic convergence
   *
   * @param currentInput the input values for current iteration (x_n)
   * @param currentOutput the output values from current iteration (g(x_n))
   * @return accelerated values for next iteration input
   */
  private double[] applyWegsteinAcceleration(double[] currentInput, double[] currentOutput) {
    int n = currentInput.length;
    double[] acceleratedValues = new double[n];

    // Initialize q-factors array if needed
    if (wegsteinQFactors == null || wegsteinQFactors.length != n) {
      wegsteinQFactors = new double[n];
    }

    // Check if we have previous values for slope calculation
    if (previousInputValues == null || previousOutputValues == null || previousInputValues.length != n) {
      // First iteration with Wegstein - use direct substitution
      wegsteinQFactors = new double[n]; // all zeros = direct substitution
      return currentOutput.clone();
    }

    // Calculate Wegstein acceleration for each variable
    for (int i = 0; i < n; i++) {
      double deltaInput = currentInput[i] - previousInputValues[i];
      double deltaOutput = currentOutput[i] - previousOutputValues[i];

      // Calculate slope s = (g(x_n) - g(x_{n-1})) / (x_n - x_{n-1})
      double slope;
      if (Math.abs(deltaInput) > 1e-15) {
        slope = deltaOutput / deltaInput;
      } else {
        slope = 0.0; // No change, use direct substitution
      }

      // Calculate q-factor: q = s / (s - 1)
      double q;
      if (Math.abs(slope - 1.0) > 1e-10) {
        q = slope / (slope - 1.0);
      } else {
        // slope ≈ 1 has an unbounded secant factor; use the configured lower bound
        q = wegsteinQMin;
      }

      // Bound the q-factor to prevent divergence
      q = Math.max(wegsteinQMin, Math.min(wegsteinQMax, q));
      wegsteinQFactors[i] = q;

      // Apply Wegstein formula: x_{n+1} = q * x_n + (1-q) * g(x_n)
      acceleratedValues[i] = q * currentInput[i] + (1.0 - q) * currentOutput[i];
    }

    return acceleratedValues;
  }

  /**
   * Applies a proposed overall composition as a new, thermodynamically consistent tear estimate. Temperature, pressure
   * and total molar flow are retained from the flashed return. Negative proposals are clipped and the remainder is
   * normalized. Invalid proposals or a failed flash retain the unaccelerated return and reset the accelerator.
   *
   * @param values overall mole fractions in component order
   */
  private void applyStreamValues(double[] values) {
    SystemInterface fluid = mixedStream.getThermoSystem();
    int numComponents = fluid.getNumberOfComponents();
    if (values.length != numComponents) {
      resetAccelerationState();
      return;
    }
    double[] fractions = new double[numComponents];
    double sum = 0.0;
    for (int i = 0; i < numComponents; i++) {
      if (!Double.isFinite(values[i])) {
        resetAccelerationState();
        return;
      }
      fractions[i] = Math.max(0.0, values[i]);
      sum += fractions[i];
    }
    if (!Double.isFinite(sum) || sum <= 1e-15) {
      resetAccelerationState();
      return;
    }
    boolean changed = false;
    for (int i = 0; i < numComponents; i++) {
      fractions[i] /= sum;
      changed |= Math.abs(fractions[i] - fluid.getComponent(i).getz()) > 1e-15;
    }
    if (!changed) {
      return;
    }
    // Work on a clone so a rejected flash cannot corrupt the valid return stream.
    SystemInterface candidate = fluid.clone();
    try {
      candidate.setMolarComposition(fractions);
      new ThermodynamicOperations(candidate).TPflashForModel();
      mixedStream.setThermoSystem(candidate);
    } catch (RuntimeException ex) {
      resetAccelerationState();
      logger.debug("Recycle {} rejected accelerated composition: {}", getName(), ex.getMessage());
    }
  }

  /**
   * Applies proposed component molar flows as a new, flashed tear estimate at the temperature and pressure of the
   * calculated return. A component proposed at zero or below keeps its calculated flow, and the change of the total
   * flow is limited. Invalid proposals or a failed flash retain the unaccelerated return and reset the accelerator.
   *
   * @param values component molar flows in component order
   */
  private void applyComponentFlows(double[] values) {
    SystemInterface fluid = mixedStream.getThermoSystem();
    double[] flows = new double[fluid.getNumberOfComponents()];
    double total = 0.0;
    double calculatedTotal = 0.0;
    for (int i = 0; i < flows.length; i++) {
      double calculated = fluid.getComponent(i).getNumberOfmoles();
      if (!Double.isFinite(values[i])) {
        resetAccelerationState();
        return;
      }
      flows[i] = values[i] > 0.0 ? values[i] : calculated;
      total += flows[i];
      calculatedTotal += calculated;
    }
    if (!(total > 0.0) || !(calculatedTotal > 0.0)) {
      resetAccelerationState();
      return;
    }
    double limited = Math.max(calculatedTotal / MAX_FLOW_EXTRAPOLATION,
        Math.min(calculatedTotal * MAX_FLOW_EXTRAPOLATION, total));
    for (int i = 0; i < flows.length; i++) {
      flows[i] *= limited / total;
    }
    // Work on a clone so a rejected flash cannot corrupt the valid return stream.
    SystemInterface candidate = fluid.clone();
    try {
      candidate.setMolarFlowRates(flows);
      new ThermodynamicOperations(candidate).TPflashForModel();
      mixedStream.setThermoSystem(candidate);
    } catch (RuntimeException ex) {
      resetAccelerationState();
      logger.debug("Recycle {} rejected accelerated component flows: {}", getName(), ex.getMessage());
    }
  }

  /**
   * Applies an accelerated proposal in the variables selected by {@link #setFlowAcceleration(boolean)}.
   *
   * @param values proposed variables in component order
   */
  private void applyAcceleratedValues(double[] values) {
    if (flowAcceleration) {
      applyComponentFlows(values);
    } else {
      applyStreamValues(values);
    }
  }

  /**
   * Applies Wegstein acceleration to the mixed stream using previous iteration data. This method is called during run()
   * when Wegstein acceleration is enabled.
   */
  private void applyWegsteinToStream() {
    // Extract current input (from lastIterationStream) and output (from mixedStream)
    double[] currentInput = extractStreamValues(lastIterationStream);
    double[] currentOutput = extractStreamValues(mixedStream);

    // Apply Wegstein acceleration
    double[] accelerated = applyWegsteinAcceleration(currentInput, currentOutput);

    // Apply accelerated values to stream
    applyAcceleratedValues(accelerated);

    // Store current values for next iteration
    previousInputValues = currentInput;
    previousOutputValues = currentOutput;
  }

  /**
   * Applies Broyden's quasi-Newton acceleration to the mixed stream. This method is called during run() when Broyden
   * acceleration is enabled.
   */
  private void applyBroydenToStream() {
    // Extract current input (from lastIterationStream) and output (from mixedStream)
    double[] currentInput = extractStreamValues(lastIterationStream);
    double[] currentOutput = extractStreamValues(mixedStream);

    // Get or create Broyden accelerator
    BroydenAccelerator accelerator = getBroydenAccelerator();

    // Apply Broyden acceleration
    double[] accelerated = accelerator.accelerate(currentInput, currentOutput);

    // Apply accelerated values to stream
    applyAcceleratedValues(accelerated);
  }

  /**
   * Setter for the field <code>errorTemperature</code>.
   *
   * @param errorTemperature the errorTemperature to set
   */
  public void setErrorTemperature(double errorTemperature) {
    this.errorTemperature = errorTemperature;
  }

  /**
   * Setter for the field <code>errorPressure</code>.
   *
   * @param errorPressure the errorPressure to set
   */
  public void setErrorPressure(double errorPressure) {
    this.errorPressure = errorPressure;
  }

  /**
   * Setter for the field <code>errorFlow</code>.
   *
   * @param errorFlow the error to set
   */
  public void setErrorFlow(double errorFlow) {
    this.errorFlow = errorFlow;
  }

  /**
   * Getter for the field <code>errorFlow</code>.
   *
   * @return a double
   */
  public double getErrorFlow() {
    return errorFlow;
  }

  /**
   * Getter for the field <code>errorTemperature</code>.
   *
   * @return a double
   */
  public double getErrorTemperature() {
    return errorTemperature;
  }

  /**
   * Getter for the field <code>errorPressure</code>.
   *
   * @return a double
   */
  public double getErrorPressure() {
    return errorPressure;
  }

  /**
   * Setter for the field <code>errorComposition</code>.
   *
   * @param errorComposition the error to set
   */
  public void setErrorCompositon(double errorComposition) {
    this.errorComposition = errorComposition;
  }

  /**
   * Getter for the field <code>errorComposition</code>.
   *
   * @return a double
   */
  public double getErrorComposition() {
    return errorComposition;
  }

  /**
   * Getter for the field <code>priority</code>.
   *
   * @return a int
   */
  public int getPriority() {
    return priority;
  }

  /**
   * Setter for the field <code>priority</code>.
   *
   * @param priority a int
   */
  public void setPriority(int priority) {
    this.priority = priority;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A recycle that has been deactivated by the low-flow cutoff (see {@link #setMinimumFlow(double)}) is reported as
   * solved: it carries no meaningful inventory, so there is nothing left to converge and holding the flowsheet open for
   * it would only burn the iteration budget on a dead leg. A recycle that the user locked inactive is likewise treated
   * as solved, because it never executes.
   * </p>
   *
   * <p>
   * On an active loop each configured component must independently meet its
   * {@link #setComponentTolerance(String, double) relative flow tolerance}. The bulk flow criterion is satisfied when
   * EITHER the {@link #getErrorFlow()} residual is below {@link #getFlowTolerance()} OR the absolute loop-flow change
   * is below {@link #getAbsoluteFlowTolerance()} (kg/hr). The absolute term is disabled by default; enabling it gives a
   * scale-independent criterion, which matters because {@link #flowBalanceCheck()} is an absolute kg/sec residual on
   * small loops and a percentage on large ones.
   * </p>
   */
  @Override
  public boolean solved() {
    if (!aqueousTracersConverged()) {
      return false;
    }
    if (isLockedInactive() || (!isActive() && iterations > 0)) {
      return true;
    }
    if (phaseStructureChanged || getMaxNormalizedComponentError() >= 1.0) {
      return false;
    }

    double zeroFlowFloor = Math.max(minimumFlow, 1e-20);
    if (getOutletStream().getFlowRate("kg/hr") < zeroFlowFloor
        && lastIterationStream.getFlowRate("kg/hr") < zeroFlowFloor && iterations > 1) {
      return true;
    }

    boolean flowConverged = Math.abs(this.errorFlow) < flowTolerance || (absoluteFlowTolerance > 0.0
        && Double.isFinite(absoluteFlowChange) && absoluteFlowChange < absoluteFlowTolerance);

    if (Math.abs(this.errorComposition) < compositionTolerance && flowConverged
        && Math.abs(this.errorTemperature) < temperatureTolerance && Math.abs(this.errorPressure) < pressureTolerance
        && iterations > 1) {
      return true;
    } else {
      return false;
    }
  }

  /**
   * Getter for the field <code>downstreamProperty</code>.
   *
   * @return a {@link java.util.ArrayList} object
   */
  public ArrayList<String> getDownstreamProperty() {
    return downstreamProperty;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns {@code null} until the tear outlet is configured. Process-module assembly inspects this getter before
   * wiring the recycle; {@link #run(UUID)} requires an outlet and reports a configuration error if it is absent.
   * </p>
   */
  @Override
  public StreamInterface getOutletStream() {
    return outletStream;
  }

  /**
   * Returns the configured tear stream or explains the missing recycle connection.
   *
   * @return configured outlet stream
   * @throws IllegalStateException if the caller has not configured an outlet stream
   */
  private StreamInterface requireOutletStream() {
    if (outletStream == null) {
      throw new IllegalStateException(
          "Recycle '" + getName() + "' has no outlet stream; call setOutletStream(...) before wiring or running it");
    }
    return outletStream;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A recycle is a calculation step and not a physical unit. The difference between its streams is only what is left of
   * the convergence error, so the exergy change is 0.
   * </p>
   */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the tear (recycle) streams fed into this recycle unit via {@link #addStream(StreamInterface)}. Exposing
   * them through the standard inlet accessor lets topology walkers (DOT/Graphviz export, JSON DTO export, DEXPI,
   * auto-instrumentation) trace the recycle loop instead of rendering the recycle unit as an isolated node.
   * </p>
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    return Collections.unmodifiableList(streams);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the converged recycle outlet stream so the recycle loop closes back to its downstream consumer in topology
   * graphs. Falls back to the internal mixed stream when no explicit outlet stream has been assigned via
   * {@link #setOutletStream(StreamInterface)}.
   * </p>
   */
  @Override
  public List<StreamInterface> getOutletStreams() {
    if (outletStream != null) {
      return Collections.singletonList(outletStream);
    }
    if (mixedStream != null) {
      return Collections.singletonList(mixedStream);
    }
    return Collections.emptyList();
  }

  /**
   * Setter for the field <code>outletStream</code>.
   *
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setOutletStream(StreamInterface outletStream) {
    componentFlowResiduals = null;
    aqueousTracerResiduals = null;
    aqueousTracerAbsoluteResiduals = null;
    measuredAqueousTracerInputs = null;
    this.outletStream = outletStream;
    lastIterationStream = this.outletStream.clone();
  }

  /**
   * Absolute change in loop mass flow between the last two iterations.
   *
   * <p>
   * Unlike {@link #getErrorFlow()}, which is an absolute kg/sec residual on loops below 1 kg/sec and a percentage above
   * it, this is always a mass flow and can therefore be compared against a physically meaningful limit.
   * </p>
   *
   * @return the absolute loop-flow change in kg/hr, or NaN before the first balance check
   */
  public double getAbsoluteFlowChange() {
    return absoluteFlowChange;
  }

  /**
   * Absolute flow tolerance used by the recycle convergence check.
   *
   * @return the absolute flow tolerance in kg/hr (0.0 means the criterion is disabled)
   */
  public double getAbsoluteFlowTolerance() {
    return absoluteFlowTolerance;
  }

  /**
   * Sets an absolute flow tolerance for the recycle convergence check.
   *
   * <p>
   * The recycle counts as flow-converged when EITHER {@link #getErrorFlow()} is below {@link #getFlowTolerance()} OR
   * the absolute loop-flow change is below this value. This is the standard industrial form of the criterion and is the
   * recommended way to get a scale-independent tolerance, because {@link #flowBalanceCheck()} switches between an
   * absolute kg/sec residual and a percentage at 1 kg/sec. It mirrors
   * {@link neqsim.process.processmodel.ProcessModel#setAbsoluteFlowTolerance(double)} at the recycle level.
   * </p>
   *
   * @param absoluteFlowTolerance the absolute flow tolerance in kg/hr; must be finite and non-negative. Use 0.0 to
   * disable the criterion (the default)
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  public void setAbsoluteFlowTolerance(double absoluteFlowTolerance) {
    if (!Double.isFinite(absoluteFlowTolerance) || absoluteFlowTolerance < 0.0) {
      throw new IllegalArgumentException(
          "absoluteFlowTolerance must be a finite non-negative number, was " + absoluteFlowTolerance);
    }
    this.absoluteFlowTolerance = absoluteFlowTolerance;
    this.absoluteFlowToleranceExplicit = true;
  }

  /**
   * Applies an automatically derived absolute flow tolerance, unless the caller already set one.
   *
   * <p>
   * Used by the process-level auto-tuner so a tear stream is judged on the same flow noise floor as the plant-wide
   * convergence gate. Without it a recycle keeps iterating on a residual the surrounding model already accepts, or -
   * worse - reports itself solved on a looser criterion than the plant demands.
   * </p>
   *
   * @param absoluteFlowTolerance the absolute flow tolerance in kg/hr; must be finite and non-negative
   * @return true if the value was applied, false if an explicit tolerance is already in force
   */
  public boolean applyAutoAbsoluteFlowTolerance(double absoluteFlowTolerance) {
    if (absoluteFlowToleranceExplicit || !Double.isFinite(absoluteFlowTolerance) || absoluteFlowTolerance < 0.0) {
      return false;
    }
    this.absoluteFlowTolerance = absoluteFlowTolerance;
    return true;
  }

  /**
   * Clears an automatically assigned absolute flow tolerance before a fresh process scenario.
   *
   * @return true when an automatic value was cleared, false when the caller owns the tolerance
   */
  public boolean resetAutoAbsoluteFlowTolerance() {
    if (absoluteFlowToleranceExplicit) {
      return false;
    }
    boolean changed = absoluteFlowTolerance != 0.0;
    absoluteFlowTolerance = 0.0;
    return changed;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double inletFlow = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      inletFlow += streams.get(i).getThermoSystem().getFlowRate(unit);
    }
    return getOutletStream().getThermoSystem().getFlowRate(unit) - inletFlow;
  }

  /** {@inheritDoc} */
  @Override
  public void removeInputStream(int i) {
    streams.remove(i);
  }

  /** {@inheritDoc} */
  @Override
  public double getMinimumFlow() {
    return minimumFlow;
  }

  /** {@inheritDoc} */
  @Override
  public void setMinimumFlow(double minimumFlow) {
    this.minimumFlow = minimumFlow;
    super.setMinimumFlow(minimumFlow);
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:recycle:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Recycle.class) {
      return "recycle subclass " + getClass().getName() + " must extend the snapshot for subclass-owned mutable state";
    }
    String baseIssue = getBaseTransientStateCoverageIssue();
    if (baseIssue != null) {
      return baseIssue;
    }
    if (numberOfInputStreams != streams.size()) {
      return "input-stream count does not match the registered stream identities";
    }
    if (streams.isEmpty() || mixedStream == null || lastIterationStream == null || outletStream == null) {
      return "recycle streams must be fully connected before transient state can be captured";
    }
    for (StreamInterface stream : streams) {
      if (stream == null || stream.getThermoSystem() == null) {
        return "recycle contains a null stream or thermodynamic system";
      }
    }
    if (mixedStream.getThermoSystem() == null || lastIterationStream.getThermoSystem() == null
        || outletStream.getThermoSystem() == null) {
      return "recycle-owned stream thermodynamic state is incomplete";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture recycle '" + getName() + "': " + coverageIssue);
    }
    return new TransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    Objects.requireNonNull(snapshot, "recycle transient snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another recycle");
    }

    restoreBaseTransientState(snapshot.baseState);
    streams.clear();
    streams.addAll(snapshot.streams);
    preserveTransientInletState = snapshot.preserveTransientInletState;
    downstreamProperty = new ArrayList<String>(snapshot.downstreamProperty);
    numberOfInputStreams = snapshot.numberOfInputStreams;
    mixedStream = snapshot.mixedStream;
    lastIterationStream = snapshot.lastIterationStream;
    outletStream = snapshot.outletStream;
    for (StreamTransientState streamState : snapshot.streamStates) {
      streamState.restore();
    }

    priority = snapshot.priority;
    firstTime = snapshot.firstTime;
    iterations = snapshot.iterations;
    maxIterations = snapshot.maxIterations;
    componentTolerances = snapshot.componentTolerances;
    componentFlowResiduals = snapshot.componentFlowResiduals;
    measuredAqueousTracerInputs = snapshot.measuredAqueousTracerInputs;
    aqueousTracerAbsoluteToleranceKgPerHour = snapshot.aqueousTracerAbsoluteToleranceKgPerHour;
    aqueousTracerRelativeTolerance = snapshot.aqueousTracerRelativeTolerance;
    aqueousTracerAbsoluteResiduals = snapshot.aqueousTracerAbsoluteResiduals;
    aqueousTracerResiduals = snapshot.aqueousTracerResiduals;
    errorComposition = snapshot.errorComposition;
    errorFlow = snapshot.errorFlow;
    errorTemperature = snapshot.errorTemperature;
    errorPressure = snapshot.errorPressure;
    phaseStructureChanged = snapshot.phaseStructureChanged;
    flowTolerance = snapshot.flowTolerance;
    compositionTolerance = snapshot.compositionTolerance;
    temperatureTolerance = snapshot.temperatureTolerance;
    pressureTolerance = snapshot.pressureTolerance;
    absoluteFlowChange = snapshot.absoluteFlowChange;
    absoluteFlowTolerance = snapshot.absoluteFlowTolerance;
    absoluteFlowToleranceExplicit = snapshot.absoluteFlowToleranceExplicit;
    minimumFlow = snapshot.minimumFlow;
    accelerationMethod = snapshot.accelerationMethod;
    accelerationMethodExplicit = snapshot.accelerationMethodExplicit;
    adaptiveAcceleration = snapshot.adaptiveAcceleration;
    adaptiveAccelerationExplicit = snapshot.adaptiveAccelerationExplicit;
    adaptiveAccelerationAutoManaged = snapshot.adaptiveAccelerationAutoManaged;
    accelerationAutoUpgraded = snapshot.accelerationAutoUpgraded;
    previousErrorFlow = snapshot.previousErrorFlow;
    stallingPasses = snapshot.stallingPasses;
    wegsteinQMaxExplicit = snapshot.wegsteinQMaxExplicit;
    flowAcceleration = snapshot.flowAcceleration;
    wegsteinQMin = snapshot.wegsteinQMin;
    wegsteinQMax = snapshot.wegsteinQMax;
    wegsteinDelayIterations = snapshot.wegsteinDelayIterations;
    previousInputValues = copyArray(snapshot.previousInputValues);
    previousOutputValues = copyArray(snapshot.previousOutputValues);
    wegsteinQFactors = copyArray(snapshot.wegsteinQFactors);
    if (snapshot.broydenState == null) {
      broydenAccelerator = null;
    } else {
      if (broydenAccelerator == null) {
        broydenAccelerator = new BroydenAccelerator();
      }
      broydenAccelerator.restoreState(snapshot.broydenState);
    }
  }

  private static ArrayList<StreamTransientState> captureStreamStates(Recycle source) {
    ArrayList<StreamTransientState> states = new ArrayList<StreamTransientState>();
    Map<StreamInterface, Boolean> captured = new IdentityHashMap<StreamInterface, Boolean>();
    for (StreamInterface stream : source.streams) {
      captureStreamState(stream, captured, states);
    }
    captureStreamState(source.mixedStream, captured, states);
    captureStreamState(source.lastIterationStream, captured, states);
    captureStreamState(source.outletStream, captured, states);
    return states;
  }

  private static void captureStreamState(StreamInterface stream, Map<StreamInterface, Boolean> captured,
      ArrayList<StreamTransientState> states) {
    if (stream != null && captured.put(stream, Boolean.TRUE) == null) {
      states.add(new StreamTransientState(stream));
    }
  }

  /** Immutable serializable state for one configured recycle. */
  public static final class TransientState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final ProcessEquipmentTransientState baseState;
    private final ArrayList<StreamInterface> streams;
    private final boolean preserveTransientInletState;
    private final ArrayList<String> downstreamProperty;
    private final int numberOfInputStreams;
    private final StreamInterface mixedStream;
    private final StreamInterface lastIterationStream;
    private final StreamInterface outletStream;
    private final ArrayList<StreamTransientState> streamStates;
    private final int priority;
    private final boolean firstTime;
    private final int iterations;
    private final int maxIterations;
    private final Map<String, Double> componentTolerances;
    private final Map<String, Double> componentFlowResiduals;
    private final AqueousTracerState measuredAqueousTracerInputs;
    private final Double aqueousTracerAbsoluteToleranceKgPerHour;
    private final Double aqueousTracerRelativeTolerance;
    private final Map<String, Double> aqueousTracerAbsoluteResiduals;
    private final Map<String, Double> aqueousTracerResiduals;
    private final double errorComposition;
    private final double errorFlow;
    private final double errorTemperature;
    private final double errorPressure;
    private final boolean phaseStructureChanged;
    private final double flowTolerance;
    private final double compositionTolerance;
    private final double temperatureTolerance;
    private final double pressureTolerance;
    private final double absoluteFlowChange;
    private final double absoluteFlowTolerance;
    private final boolean absoluteFlowToleranceExplicit;
    private final double minimumFlow;
    private final AccelerationMethod accelerationMethod;
    private final boolean accelerationMethodExplicit;
    private final boolean adaptiveAcceleration;
    private final boolean adaptiveAccelerationExplicit;
    private final boolean adaptiveAccelerationAutoManaged;
    private final boolean accelerationAutoUpgraded;
    private final double previousErrorFlow;
    private final int stallingPasses;
    private final boolean wegsteinQMaxExplicit;
    private final boolean flowAcceleration;
    private final double wegsteinQMin;
    private final double wegsteinQMax;
    private final int wegsteinDelayIterations;
    private final double[] previousInputValues;
    private final double[] previousOutputValues;
    private final double[] wegsteinQFactors;
    private final BroydenAccelerator.Snapshot broydenState;

    private TransientState(Recycle source) {
      stateIdentity = source.getTransientStateIdentity();
      baseState = source.captureBaseTransientState();
      streams = new ArrayList<StreamInterface>(source.streams);
      preserveTransientInletState = source.preserveTransientInletState;
      downstreamProperty = new ArrayList<String>(source.downstreamProperty);
      numberOfInputStreams = source.numberOfInputStreams;
      mixedStream = source.mixedStream;
      lastIterationStream = source.lastIterationStream;
      outletStream = source.outletStream;
      streamStates = captureStreamStates(source);
      priority = source.priority;
      firstTime = source.firstTime;
      iterations = source.iterations;
      maxIterations = source.maxIterations;
      componentTolerances = source.componentTolerances;
      componentFlowResiduals = source.componentFlowResiduals;
      measuredAqueousTracerInputs = source.measuredAqueousTracerInputs;
      aqueousTracerAbsoluteToleranceKgPerHour = source.aqueousTracerAbsoluteToleranceKgPerHour;
      aqueousTracerRelativeTolerance = source.aqueousTracerRelativeTolerance;
      aqueousTracerAbsoluteResiduals = source.aqueousTracerAbsoluteResiduals;
      aqueousTracerResiduals = source.aqueousTracerResiduals;
      errorComposition = source.errorComposition;
      errorFlow = source.errorFlow;
      errorTemperature = source.errorTemperature;
      errorPressure = source.errorPressure;
      phaseStructureChanged = source.phaseStructureChanged;
      flowTolerance = source.flowTolerance;
      compositionTolerance = source.compositionTolerance;
      temperatureTolerance = source.temperatureTolerance;
      pressureTolerance = source.pressureTolerance;
      absoluteFlowChange = source.absoluteFlowChange;
      absoluteFlowTolerance = source.absoluteFlowTolerance;
      absoluteFlowToleranceExplicit = source.absoluteFlowToleranceExplicit;
      minimumFlow = source.minimumFlow;
      accelerationMethod = source.accelerationMethod;
      accelerationMethodExplicit = source.accelerationMethodExplicit;
      adaptiveAcceleration = source.adaptiveAcceleration;
      adaptiveAccelerationExplicit = source.adaptiveAccelerationExplicit;
      adaptiveAccelerationAutoManaged = source.adaptiveAccelerationAutoManaged;
      accelerationAutoUpgraded = source.accelerationAutoUpgraded;
      previousErrorFlow = source.previousErrorFlow;
      stallingPasses = source.stallingPasses;
      wegsteinQMaxExplicit = source.wegsteinQMaxExplicit;
      flowAcceleration = source.flowAcceleration;
      wegsteinQMin = source.wegsteinQMin;
      wegsteinQMax = source.wegsteinQMax;
      wegsteinDelayIterations = source.wegsteinDelayIterations;
      previousInputValues = copyArray(source.previousInputValues);
      previousOutputValues = copyArray(source.previousOutputValues);
      wegsteinQFactors = copyArray(source.wegsteinQFactors);
      broydenState = source.broydenAccelerator == null ? null : source.broydenAccelerator.captureState();
    }
  }

  /** Identity-preserving checkpoint for one stream owned or referenced by the recycle. */
  private static final class StreamTransientState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final StreamInterface stream;
    private final String name;
    private final SystemInterface thermoSystem;
    private final UUID calculationIdentifier;
    private final boolean calculateSteadyState;
    private final double time;
    private final boolean runInSteps;
    private final boolean active;
    private final boolean lockedInactive;

    private StreamTransientState(StreamInterface stream) {
      this.stream = stream;
      name = stream.getName();
      thermoSystem = stream.getThermoSystem().clone();
      calculationIdentifier = stream.getCalculationIdentifier();
      calculateSteadyState = stream.getCalculateSteadyState();
      time = stream.getTime();
      runInSteps = stream.isRunInSteps();
      active = stream.isActive();
      lockedInactive = stream.isLockedInactive();
    }

    private void restore() {
      stream.setName(name);
      stream.setThermoSystem(thermoSystem.clone());
      stream.setCalculationIdentifier(calculationIdentifier);
      stream.setCalculateSteadyState(calculateSteadyState);
      stream.setTime(time);
      stream.setRunInSteps(runInSteps);
      stream.setLockedInactive(lockedInactive);
      stream.isActive(active);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new RecycleResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    RecycleResponse res = new RecycleResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the recycle setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>At least one input stream is connected</li>
   * <li>Outlet stream is set</li>
   * <li>Tolerance values are positive</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Recycle has no name",
          "Set recycle name in constructor: new Recycle(\"MyRecycle\")");
    }

    // Check: At least one input stream is connected
    if (numberOfInputStreams == 0 || streams.isEmpty()) {
      result.addError("stream", "No input streams connected", "Add input stream: recycle.addStream(stream)");
    }

    // Check: Outlet stream is set
    if (outletStream == null) {
      result.addWarning("stream", "Outlet stream not set", "Set outlet stream: recycle.setOutletStream(stream)");
    }

    // Check: Mixed stream is initialized
    if (mixedStream == null) {
      result.addWarning("stream", "Mixed stream not initialized", "Ensure streams are added before running");
    }

    // Check: Tolerance values are positive
    if (flowTolerance <= 0) {
      result.addError("tolerance", "Flow tolerance must be positive: " + flowTolerance,
          "Set positive tolerance: recycle.setFlowTolerance(1e-2)");
    }

    if (compositionTolerance <= 0) {
      result.addError("tolerance", "Composition tolerance must be positive: " + compositionTolerance,
          "Set positive tolerance: recycle.setCompositionTolerance(1e-2)");
    }

    if (temperatureTolerance <= 0) {
      result.addError("tolerance", "Temperature tolerance must be positive: " + temperatureTolerance,
          "Set positive tolerance: recycle.setTemperatureTolerance(1e-2)");
    }

    if (pressureTolerance <= 0) {
      result.addError("tolerance", "Pressure tolerance must be positive: " + pressureTolerance,
          "Set positive tolerance: recycle.setPressureTolerance(1e-2)");
    }

    // Check: Max iterations is reasonable
    if (maxIterations <= 0) {
      result.addError("iterations", "Max iterations must be positive: " + maxIterations,
          "Set positive max iterations: recycle.setMaxIterations(10)");
    }

    return result;
  }
}
