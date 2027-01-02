/*
 * Stream.java
 *
 * Created on 12. mars 2001, 13:11
 */

package neqsim.process.equipment.stream;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.measurementdevice.HydrocarbonDewPointAnalyser;
import neqsim.process.util.monitor.StreamResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.standards.oilquality.Standard_ASTM_D6377;
import neqsim.standards.oilquality.VaporPressureSolver;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermo.tracer.AqueousTracerPartition;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.InvalidInputException;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Stream class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Stream extends ProcessEquipmentBaseClass
    implements StreamInterface, Cloneable, TransientStateParticipant<Stream.TransientState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Stream.class);
  /**
   * Tolerance used when testing whether a cricondenpoint merely echoes the source fluid state. Applied in Kelvin to the
   * temperature and in bara to the pressure.
   */
  private static final double CRICONDEN_ECHO_TOLERANCE = 1.0e-6;
  /** Initial value for the criconden-envelope input fingerprint. */
  private static final long CRICONDEN_SIGNATURE_SEED = 1125899906842597L;

  /** Stable transaction identity retained by Java serialization. */
  private String transientStateIdentity = UUID.randomUUID().toString();

  /** Non-null only on a liquid reservoir boundary. */
  private String standardLiquidPhase;

  /** Fingerprint of the fluid state used for the cached criconden envelope. */
  private transient long cachedCricondenInputSignature = Long.MIN_VALUE;
  /** Whether both cached cricondenpoints were resolved successfully. */
  private transient boolean hasCachedCricondenEnvelope = false;
  /** Cached cricondentherm as temperature in Kelvin and pressure in bara. */
  private transient double[] cachedCricondenTherm = null;
  /** Cached cricondenbar as temperature in Kelvin and pressure in bara. */
  private transient double[] cachedCricondenBar = null;
  /** Whether the cached envelope extrema exclude traceable aqueous components. */
  private transient boolean cachedCricondenAqueousSeparated;

  protected SystemInterface thermoSystem;

  // todo: is streamNumber ever anything besides 0 and 1? consider removing along
  // with
  // numberOfStreams?
  protected int streamNumber = 0;
  /** Constant <code>numberOfStreams=0</code>. */
  protected static int numberOfStreams = 0;
  private double gasQuality = 0.5;
  protected StreamInterface stream = null;

  // Results from previous run
  protected double lastTemperature = 0.0;
  protected double lastPressure = 0.0;
  protected double lastFlowRate = 0.0;
  protected double[] lastComposition = null;
  /** Cached specification for skip-if-unchanged check in {@link #run(UUID)}. */
  protected String lastSpecification = null;
  /** Immutable passive material used by the last successful run. */
  private AqueousTracerState lastAqueousTracerState;

  /**
   * Level of physical-property initialization performed at the end of {@link Stream#run(java.util.UUID)}.
   *
   * <p>
   * {@link #FULL} evaluates every physical property (mass density, viscosity, thermal conductivity and diffusivity),
   * which is what a stream needs when transport properties are read downstream (pipelines, heat exchangers, mechanical
   * design). {@link #DENSITY_ONLY} evaluates the mass density alone and skips the transport-property correlations,
   * which is roughly an order of magnitude cheaper and sufficient for pure material-balance flowsheets.
   * </p>
   *
   * <p>
   * <b>Warning.</b> Under {@link #DENSITY_ONLY} the skipped properties are not flagged as unavailable - they read back
   * as {@code 0.0}. See {@link Stream#setPropertyInitLevel(PropertyInitLevel)}.
   * </p>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum PropertyInitLevel {
    /** init(2) followed by all physical properties - the historical (default) behaviour. */
    FULL,
    /** init(2) followed by mass density only - skips viscosity, conductivity and diffusivity. */
    DENSITY_ONLY
  }

  /** Property-initialization level applied after the flash in {@link #run(java.util.UUID)}. */
  private PropertyInitLevel propertyInitLevel = PropertyInitLevel.FULL;

  /** Cached vapor-pressure standard, reused while the fluid composition and reference temperature are unchanged. */
  private transient Standard_ASTM_D6377 cachedRvpStandard = null;
  /** Fluid instance the cached vapor-pressure standard was evaluated for. */
  private transient SystemInterface cachedRvpFluid = null;
  /** Molar composition the cached vapor-pressure standard was evaluated for. */
  private transient double[] cachedRvpComposition = null;
  /** Reference temperature the cached vapor-pressure standard was evaluated for. */
  private transient double cachedRvpReferenceTemperature = Double.NaN;
  /** Reference-temperature unit the cached vapor-pressure standard was evaluated for. */
  private transient String cachedRvpReferenceTemperatureUnit = null;

  /**
   * Constructor for Stream.
   *
   * @param name name of stream
   */
  public Stream(String name) {
    super(name);
  }

  /**
   * Constructor for Stream.
   *
   * <p>
   * NB! This construct uses the input stream object internally, i.e., it is not cloned. Use
   * <code>streamObject.clone(newName)</code> rather than <code>new Stream(newName,streamObject)</code>
   * </p>
   *
   * @param name name of stream
   * @param stream Stream to use as internal Stream.
   */
  public Stream(String name, StreamInterface stream) {
    this(name);
    this.setStream(stream);
    numberOfStreams++;
    streamNumber = numberOfStreams;
  }

  /**
   * Constructor for Stream.
   *
   * <p>
   * NB! This construct uses the input thermoSystem object internally, i.e., it is not cloned.
   * </p>
   *
   * @param name name of stream
   * @param thermoSystem System to use as internal System.
   */
  public Stream(String name, SystemInterface thermoSystem) {
    super(name);
    this.thermoSystem = thermoSystem;
    numberOfStreams++;
    streamNumber = numberOfStreams;
  }

  /**
   * Getter for the field <code>gasQuality</code>.
   *
   * @return the gasQuality
   */
  public double getGasQuality() {
    return gasQuality;
  }

  /**
   * Setter for the field <code>gasQuality</code>.
   *
   * @param gasQuality the gasQuality to set
   */
  public void setGasQuality(double gasQuality) {
    this.gasQuality = gasQuality;
  }

  /**
   * Getter for the field <code>propertyInitLevel</code>.
   *
   * @return the physical-property initialization level used by {@link #run(java.util.UUID)}; never null
   */
  public PropertyInitLevel getPropertyInitLevel() {
    return propertyInitLevel;
  }

  /**
   * Setter for the field <code>propertyInitLevel</code>.
   *
   * <p>
   * Use {@link PropertyInitLevel#DENSITY_ONLY} to skip the viscosity, thermal-conductivity and diffusivity correlations
   * when the flowsheet only needs mass balances and densities. This makes {@link #run(java.util.UUID)} substantially
   * cheaper on large flowsheets.
   * </p>
   *
   * <p>
   * <b>Warning - transport properties read back as zero.</b> {@link PropertyInitLevel#DENSITY_ONLY} does not throw when
   * a transport property is requested afterwards: {@code getViscosity()}, {@code getThermalConductivity()} and the
   * diffusion coefficients simply return {@code 0.0}. Set the level back to {@link PropertyInitLevel#FULL} (or call
   * {@code getFluid().initProperties()} explicitly) before any pipeline, heat-exchanger, mechanical-design or
   * flow-assurance calculation that reads transport properties from this stream.
   * </p>
   *
   * @param propertyInitLevel the level to use; null is treated as {@link PropertyInitLevel#FULL}
   */
  public void setPropertyInitLevel(PropertyInitLevel propertyInitLevel) {
    this.propertyInitLevel = propertyInitLevel == null ? PropertyInitLevel.FULL : propertyInitLevel;
  }

  /**
   * Initializes the physical properties of the internal fluid at the configured {@link PropertyInitLevel}.
   *
   * <p>
   * Called at the end of {@link #run(java.util.UUID)} after the flash has converged.
   * </p>
   */
  protected void initStreamProperties() {
    if (propertyInitLevel == PropertyInitLevel.DENSITY_ONLY) {
      thermoSystem.init(2);
      thermoSystem.initPhysicalProperties(neqsim.physicalproperties.PhysicalPropertyType.MASS_DENSITY);
    } else {
      thermoSystem.initProperties();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getHydrateEquilibriumTemperature() {
    if (!getFluid().getPhase(0).hasComponent("water")) {
      logger.info("no hydrate: no water in stream: " + name);
      return 0.0;
    }
    try {
      SystemInterface copySystem = getFluid().clone();
      copySystem.setHydrateCheck(true);
      ThermodynamicOperations thermoOps = new ThermodynamicOperations(copySystem);
      thermoOps.hydrateFormationTemperature();
      return copySystem.getTemperature();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    return 0.0;
  }

  /**
   * getSolidFormationTemperature.
   *
   * @param solidName a {@link java.lang.String} object
   * @return a double
   */
  public double getSolidFormationTemperature(String solidName) {
    SystemInterface copySystem = getFluid().clone();

    try {
      if (solidName.equals("hydrate")) {
        copySystem.setHydrateCheck(true);
        ThermodynamicOperations thermoOps = new ThermodynamicOperations(copySystem);
        thermoOps.hydrateFormationTemperature();
      } else {
        copySystem.setSolidPhaseCheck(false);
        copySystem.setSolidPhaseCheck(solidName);
        ThermodynamicOperations thermoOps = new ThermodynamicOperations(copySystem);
        thermoOps.freezingPointTemperatureFlash();
      }
      return copySystem.getTemperature();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public Stream clone() {
    Stream clonedSystem;
    try {
      clonedSystem = (Stream) super.clone();
    } catch (Exception ex) {
      logger.error("Failed to clone stream {}", getName(), ex);
      throw new IllegalStateException("Unable to clone stream '" + getName() + "'", ex);
    }
    if (stream != null) {
      clonedSystem.setStream(stream.clone());
    }
    if (thermoSystem != null) {
      clonedSystem.thermoSystem = thermoSystem.clone();
    }
    clonedSystem.transientStateIdentity = UUID.randomUUID().toString();
    clonedSystem.lastComposition = lastComposition == null ? null : lastComposition.clone();
    clonedSystem.invalidateDerivedTransientCaches();

    return clonedSystem;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:stream:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Stream.class) {
      return "stream subclass " + getClass().getName() + " must extend the snapshot for subclass-owned mutable state";
    }
    String baseIssue = getBaseTransientStateCoverageIssue();
    if (baseIssue != null) {
      return baseIssue;
    }
    if (stream != null) {
      return "wrapper streams delegate mutations to another stream and require coordinated state ownership";
    }
    if (thermoSystem == null) {
      return "stream has no thermodynamic system to capture";
    }
    return null;
  }

  /** A port can be owned by both adjacent units. Only a single read-only capture pass may share its snapshot. */
  private static final ThreadLocal<IdentityHashMap<Stream, TransientState>> CAPTURED_STREAMS = new ThreadLocal<>();

  /**
   * Captures a group of participants at the same instant, copying each concrete stream once by object identity.
   * Equipment can reach the same stream through different ports. Each owner retains a complete checkpoint and restore
   * still clones the stored fluid. Distinct streams with equal values must remain independent.
   *
   * <p>
   * Use only for synchronous, read-only snapshot collection. Never run a step, dispatch events or mutate a stream
   * inside the supplier. Nested captures start a separate group and exceptions discard the unfinished group.
   * </p>
   *
   * @param <T> aggregate checkpoint type
   * @param capture read-only collection of participant checkpoints
   * @return the checkpoints collected by the supplier
   */
  public static <T> T captureWithSharedStreamStates(Supplier<T> capture) {
    IdentityHashMap<Stream, TransientState> previous = CAPTURED_STREAMS.get();
    CAPTURED_STREAMS.set(new IdentityHashMap<>());
    try {
      return capture.get();
    } finally {
      if (previous == null) {
        CAPTURED_STREAMS.remove();
      } else {
        CAPTURED_STREAMS.set(previous);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture stream '" + getName() + "': " + coverageIssue);
    }
    IdentityHashMap<Stream, TransientState> shared = CAPTURED_STREAMS.get();
    return shared == null ? new TransientState(this) : shared.computeIfAbsent(this, TransientState::new);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    Objects.requireNonNull(snapshot, "stream transient snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another stream");
    }

    restoreBaseTransientState(snapshot.baseState);
    thermoSystem = snapshot.thermoSystem.clone();
    stream = null;
    streamNumber = snapshot.streamNumber;
    gasQuality = snapshot.gasQuality;
    lastTemperature = snapshot.lastTemperature;
    lastPressure = snapshot.lastPressure;
    lastFlowRate = snapshot.lastFlowRate;
    lastComposition = snapshot.lastComposition == null ? null : snapshot.lastComposition.clone();
    lastSpecification = snapshot.lastSpecification;
    lastAqueousTracerState = snapshot.lastAqueousTracerState;
    propertyInitLevel = snapshot.propertyInitLevel;
    invalidateDerivedTransientCaches();
  }

  /** Clears derived property caches so rejected trials cannot leak cached results. */
  private void invalidateDerivedTransientCaches() {
    cachedCricondenInputSignature = Long.MIN_VALUE;
    hasCachedCricondenEnvelope = false;
    cachedCricondenTherm = null;
    cachedCricondenBar = null;
    cachedCricondenAqueousSeparated = false;
    cachedRvpStandard = null;
    cachedRvpFluid = null;
    cachedRvpComposition = null;
    cachedRvpReferenceTemperature = Double.NaN;
    cachedRvpReferenceTemperatureUnit = null;
  }

  /** Immutable serializable checkpoint for a concrete local stream. */
  public static final class TransientState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final ProcessEquipmentTransientState baseState;
    private final SystemInterface thermoSystem;
    private final int streamNumber;
    private final double gasQuality;
    private final double lastTemperature;
    private final double lastPressure;
    private final double lastFlowRate;
    private final double[] lastComposition;
    private final String lastSpecification;
    private final AqueousTracerState lastAqueousTracerState;
    private final PropertyInitLevel propertyInitLevel;

    private TransientState(Stream source) {
      stateIdentity = source.getTransientStateIdentity();
      baseState = source.captureBaseTransientState();
      thermoSystem = source.thermoSystem.clone();
      streamNumber = source.streamNumber;
      gasQuality = source.gasQuality;
      lastTemperature = source.lastTemperature;
      lastPressure = source.lastPressure;
      lastFlowRate = source.lastFlowRate;
      lastComposition = source.lastComposition == null ? null : source.lastComposition.clone();
      lastSpecification = source.lastSpecification;
      lastAqueousTracerState = source.lastAqueousTracerState;
      propertyInitLevel = source.propertyInitLevel;
    }
  }

  /** {@inheritDoc} */
  @Override
  public Stream clone(String name) {
    if (this.getName().equals(name)) {
      throw new RuntimeException(new InvalidInputException(this, "clone", "name", "- Same name as in original object"));
    }
    Stream s = this.clone();
    s.standardLiquidPhase = null;
    s.setName(name);
    return s;
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature() {
    return getFluid().getTemperature();
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature(String unit) {
    return getFluid().getTemperature(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarRate() {
    return getFluid().getTotalNumberOfMoles();
  }

  /** {@inheritDoc} */
  @Override
  public void setThermoSystem(SystemInterface thermoSystem) {
    if (stream != null) {
      stream.setThermoSystem(thermoSystem);
    } else {
      this.thermoSystem = thermoSystem;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setFluid(SystemInterface fluid) {
    if (stream != null) {
      stream.setFluid(fluid);
    } else {
      this.setThermoSystem(fluid);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setThermoSystemFromPhase(SystemInterface thermoSystem, String phaseTypeName) {
    if (stream != null) {
      stream.setThermoSystemFromPhase(thermoSystem, phaseTypeName);
      return;
    }
    if (phaseTypeName.equals("liquid")) {
      // A CO2-rich liquid and a hydrocarbon liquid can both be OIL. Identify each active
      // liquid by its logical index so that repeated phase types contribute independently.
      int liquidCount = 0;
      int liquidIndex = -1;
      for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
        if (StateOfMatter.isLiquid(thermoSystem.getPhase(i).getType())) {
          liquidIndex = i;
          liquidCount++;
        }
      }
      if (liquidCount == 1) {
        this.thermoSystem = thermoSystem.phaseToSystem(liquidIndex);
      } else if (liquidCount == 2 && thermoSystem.hasPhaseType("oil") && thermoSystem.hasPhaseType("aqueous")) {
        this.thermoSystem = thermoSystem.phaseToSystem(thermoSystem.getPhaseNumberOfPhase("oil"),
            thermoSystem.getPhaseNumberOfPhase("aqueous"));
      } else if (liquidCount > 1) {
        this.thermoSystem = liquidCount == thermoSystem.getNumberOfPhases() ? thermoSystem.clone()
            : extractLiquidPhases(thermoSystem);
      } else {
        logger.warn("no phase of type " + phaseTypeName);
        logger.warn("...returning empty system ");
        setEmptyThermoSystem(thermoSystem);
      }
      return;
    }
    if (thermoSystem.hasPhaseType(phaseTypeName)) {
      this.thermoSystem = thermoSystem.phaseToSystem(phaseTypeName);
    } else {
      logger.warn("no phase of type " + phaseTypeName);
      logger.warn("...returning empty system ");
      setEmptyThermoSystem(thermoSystem);
    }
  }

  /**
   * Retains the equilibrium split on an independent outlet when the liquids cannot be identified by unique names.
   *
   * @param source flashed fluid with at least two liquid phases
   * @return liquid inventory at the source temperature and pressure
   */
  private static SystemInterface extractLiquidPhases(SystemInterface source) {
    SystemInterface liquid = source.clone();
    if (!source.getAqueousTracerState().isEmpty()) {
      liquid.setAqueousTracerState(
          AqueousTracerPartition.equilibriumSelection(source, AqueousTracerPartition.selectedPhases(source, "liquid")));
    }
    // Removing a phase shifts the logical indices above it. Retain the liquid phase compositions.
    for (int i = source.getNumberOfPhases() - 1; i >= 0; i--) {
      if (!StateOfMatter.isLiquid(source.getPhase(i).getType())) {
        liquid.getPhase(i).setEmptyFluid();
        liquid.getPhase(i).setBeta(0.0);
        liquid.setBeta(i, 0.0);
        liquid.removePhaseKeepTotalComposition(i);
      }
    }
    // Sum liquid amounts directly to avoid subtracting nearly equal feed and gas inventories.
    // Keep every storage slot in sync. Molar mass uses slot zero even when the gas was removed,
    // and a downstream init(0) can reactivate other slots.
    double[] moles = new double[source.getNumberOfComponents()];
    double total = 0.0;
    for (int j = 0; j < liquid.getNumberOfPhases(); j++) {
      PhaseInterface phase = liquid.getPhase(j);
      total += phase.getNumberOfMolesInPhase();
      for (int i = 0; i < moles.length; i++) {
        moles[i] += phase.getComponent(i).getNumberOfMolesInPhase();
      }
    }
    if (total == 0.0) {
      return source.getEmptySystemClone();
    }
    liquid.setTotalNumberOfMolesRaw(total);
    for (PhaseInterface slot : liquid.getPhases()) {
      if (slot == null) {
        continue;
      }
      for (int i = 0; i < Math.min(moles.length, slot.getNumberOfComponents()); i++) {
        slot.getComponent(i).setNumberOfmoles(moles[i]);
        slot.getComponent(i).setz(moles[i] / total);
      }
    }
    // Phase amounts, x, T and P are unchanged. Only the phase fractions need renormalizing.
    liquid.initBeta();
    for (int j = 0; j < liquid.getNumberOfPhases(); j++) {
      liquid.getPhase(j).setBeta(liquid.getBeta(j));
    }
    return liquid;
  }

  /** {@inheritDoc} */
  @Override
  public void setEmptyThermoSystem(SystemInterface thermoSystem) {
    this.thermoSystem = thermoSystem.getEmptySystemClone();
    this.thermoSystem.setNumberOfPhases(0);
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return this.getFluid();
  }

  /**
   * Create a liquid well boundary. Unprefixed Sm3 rates refer to the specified phase at 15 C and 1.01325 bara. MSm3/day
   * retains its legacy gas-equivalent meaning for gas IPRs. Ordinary process outlets cloned from this boundary retain
   * the ordinary Stream convention.
   *
   * @param name stream name
   * @param phase oil or aqueous
   * @return liquid well boundary
   */
  public static Stream liquidWellBoundary(String name, String phase) {
    if (!"oil".equals(phase) && !"aqueous".equals(phase)) {
      throw new IllegalArgumentException("Expected oil or aqueous");
    }
    Stream boundary = new Stream(name);
    boundary.standardLiquidPhase = phase;
    return boundary;
  }

  /**
   * Determine the interval of an unprefixed standard-volume rate.
   *
   * @param unit flow rate unit
   * @return seconds per interval or zero for ordinary conversions
   */
  static double liquidInterval(String unit) {
    if ("Sm3/day".equals(unit)) {
      return 86400.0;
    }
    if ("Sm3/hr".equals(unit)) {
      return 3600.0;
    }
    if ("Sm3/min".equals(unit)) {
      return 60.0;
    }
    return "Sm3/sec".equals(unit) ? 1.0 : 0.0;
  }

  /**
   * Flash a positive reference flow without disturbing the live stream.
   *
   * @return stock-tank phase volume in m3 per kg of total well stream
   */
  private double standardLiquidYield() {
    SystemInterface reference = getFluid().clone();
    reference.setTotalFlowRate(1.0, "kg/sec");
    reference.setTemperature(288.15);
    reference.setPressure(1.01325);
    new ThermodynamicOperations(reference).TPflash();
    reference.initProperties();
    if (!reference.hasPhaseType(standardLiquidPhase)) {
      throw new IllegalStateException("No standard " + standardLiquidPhase + " phase in " + getName());
    }
    double yieldVolume = "aqueous".equals(standardLiquidPhase) ? reference.getPhase("aqueous").getCorrectedVolume()
        : reference.getPhase(standardLiquidPhase).getVolume("m3");
    if (!(yieldVolume > 0) || !Double.isFinite(yieldVolume)) {
      throw new IllegalStateException("Invalid stock-tank liquid volume in " + getName());
    }
    return yieldVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getFlowRate(String unit) {
    if (standardLiquidPhase != null && liquidInterval(unit) > 0) {
      double mass = getFluid().getFlowRate("kg/sec");
      return mass == 0 ? 0.0 : mass * standardLiquidYield() * liquidInterval(unit);
    }
    return getFluid().getFlowRate(unit);
  }

  /**
   * Identifies actual volume units shared with the stream getter.
   *
   * @param unit flow unit
   * @return true for volumes at stream conditions
   */
  private static boolean isActualVolumeRate(String unit) {
    return "m3/sec".equals(unit) || "m3/min".equals(unit) || "m3/hr".equals(unit) || "m3/day".equals(unit)
        || "Am3/sec".equals(unit) || "Am3/min".equals(unit) || "Am3/hr".equals(unit) || "Am3/day".equals(unit);
  }

  /**
   * Converts an actual volume rate at the current TP specification before scaling resets the phase split. Reuse a
   * solved state. Otherwise flash a separate positive reference so the live feed stays unchanged.
   *
   * @param fluid current stream fluid
   * @param rate positive actual volume rate
   * @param unit actual volume unit
   * @param solved whether the current equilibrium state can be reused
   * @return corresponding total mass flow in kg/sec
   */
  private double massRateForActualVolume(SystemInterface fluid, double rate, String unit, boolean solved) {
    SystemInterface reference = fluid;
    if (!solved || fluid.getFlowRate("kg/sec") <= 0.0) {
      reference = fluid.clone();
      reference.setTotalFlowRate(1.0, "kg/sec");
      new ThermodynamicOperations(reference).TPflashForModel();
    }
    double volumeRate = reference.getFlowRate(unit);
    if (!(volumeRate > 0.0) || !Double.isFinite(volumeRate)) {
      throw new IllegalStateException("Invalid actual volume at stream conditions for " + getName());
    }
    return rate * (reference.getFlowRate("kg/sec") / volumeRate);
  }

  /** {@inheritDoc} */
  @Override
  public void setFlowRate(double flowrate, String unit) {
    // The fluid stores a negative rate as zero, so every unit downstream would report 0 kW without a message.
    if (flowrate < 0 || !Double.isFinite(flowrate)) {
      throw new IllegalArgumentException(
          "Expected a finite nonnegative flow rate for stream '" + getName() + "', but got " + flowrate + " " + unit);
    }
    if (standardLiquidPhase != null && liquidInterval(unit) > 0) {
      setFlowRate(flowrate == 0 ? 0 : flowrate / (liquidInterval(unit) * standardLiquidYield()), "kg/sec");
      return;
    }
    SystemInterface fluid = getFluid();
    boolean solved = !needRecalculation() && fluid.isInitialized();
    if (solved && flowrate == fluid.getFlowRate(unit)) {
      return;
    }
    if (stream == null && flowrate > 0.0 && isActualVolumeRate(unit) && "TP".equals(getSpecification())) {
      flowrate = massRateForActualVolume(fluid, flowrate, unit, solved);
      unit = "kg/sec";
    }
    // setTotalFlowRate initializes phase information, even for a rate change below the
    // scalar cache tolerance. The resulting phase split must be flashed before reuse.
    lastComposition = null;
    if (stream != null) {
      stream.setFlowRate(flowrate, unit);
    } else {
      fluid.setTotalFlowRate(flowrate, unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pressure) {
    // The equation of state also solves a negative pressure, with a negative density and a duty that looks normal.
    if (pressure < 0.0) {
      throw new IllegalArgumentException(
          "Expected a nonnegative absolute pressure for stream '" + getName() + "', but got " + pressure + " bara");
    }
    super.setPressure(pressure);
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pressure, String unit) {
    setPressure(new PressureUnit(pressure, unit).getValue("bara"));
  }

  /** {@inheritDoc} */
  @Override
  public void setTemperature(double temperature, String unit) {
    double temperatureK = "K".equals(unit) ? temperature : new TemperatureUnit(temperature, unit).getValue("K");
    if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) {
      throw new IllegalArgumentException("Expected a finite positive absolute temperature for stream '" + getName()
          + "', but got " + temperature + " " + unit + " (" + temperatureK + " K)");
    }
    getFluid().setTemperature(temperature, unit);
  }

  /** {@inheritDoc} */
  @Override
  public void runTPflash() {
    if (stream != null) {
      thermoSystem = stream.getThermoSystem().clone();
    }

    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    thermoOps.TPflashForModel();
    thermoSystem.initProperties();
    if (stream != null) {
      stream.setFluid(thermoSystem);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    if (stream != null) {
      // If wrapping another stream, check if upstream needs recalculation first
      if (stream.needRecalculation()) {
        return true;
      }
      thermoSystem = stream.getFluid();
    }
    SystemInterface fluid = getFluid();
    if (fluid == null || lastComposition == null) {
      return true;
    }
    if (!fluid.getAqueousTracerState()
        .equals(lastAqueousTracerState == null ? AqueousTracerState.empty() : lastAqueousTracerState)) {
      return true;
    }
    // Specification change (e.g., TP -> PH) produces a different flash even with same inputs.
    if (!java.util.Objects.equals(getSpecification(), lastSpecification)) {
      return true;
    }
    // Cheap scalar checks first - avoid allocating the composition array if any fail.
    if (fluid.getTemperature() != lastTemperature || fluid.getPressure() != lastPressure) {
      return true;
    }
    double flow = fluid.getFlowRate("kg/hr");
    if (flow <= 0.0 || lastFlowRate <= 0.0 || Math.abs(flow - lastFlowRate) / flow >= 1e-6) {
      return true;
    }
    // Allocation-free composition comparison: read component z() values directly against
    // the cached array instead of calling getMolarComposition() which allocates a double[].
    neqsim.thermo.phase.PhaseInterface ph0 = fluid.getPhase(0);
    int n = ph0.getNumberOfComponents();
    if (n != lastComposition.length) {
      return true;
    }
    for (int i = 0; i < n; i++) {
      if (ph0.getComponent(i).getz() != lastComposition[i]) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    SystemInterface fluid = getFluid();
    if (fluid == null) {
      // A named but unconfigured stream is a valid inactive topology placeholder. Treat it as
      // solved for this pass so ProcessSystem execution, diagram generation, and exchange export
      // can retain the placeholder without inventing a thermodynamic state.
      isActive(false);
      lastFlowRate = 0.0;
      lastTemperature = Double.NaN;
      lastPressure = Double.NaN;
      lastComposition = null;
      lastSpecification = getSpecification();
      lastAqueousTracerState = fluid == null ? null : thermoSystem.getAqueousTracerState();
      setCalculationIdentifier(id);
      return;
    }
    if (!fluid.isInitialized()) {
      fluid.init(0);
    }
    thermoSystem = fluid.clone();

    if (getFlowRate("kg/hr") < getMinimumFlow() && !fluid.getAqueousTracerState().hasPositiveMass()) {
      isActive(false);

      lastFlowRate = thermoSystem.getFlowRate("kg/hr");
      lastTemperature = thermoSystem.getTemperature();
      lastPressure = thermoSystem.getPressure();
      lastComposition = thermoSystem.getMolarComposition();
      lastSpecification = getSpecification();
      lastAqueousTracerState = fluid == null ? null : thermoSystem.getAqueousTracerState();

      if (stream != null) {
        stream.setFluid(thermoSystem);
      }
      // logger.info("number of phases: " + thermoSystem.getNumberOfPhases());
      // logger.info("beta: " + thermoSystem.getBeta());
      setCalculationIdentifier(id);
      return;
    }

    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);

    if (stream != null && thermoSystem.getNumberOfComponents() == 1 && getSpecification().equals("TP")) {
      setSpecification("PH");
    }
    if (getSpecification().equals("TP")) {
      thermoOps.TPflashForModel();
    } else if (getSpecification().equals("dewP")) {
      try {
        thermoOps.dewPointTemperatureFlash();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else if (getSpecification().equals("dewT")) {
      try {
        thermoOps.dewPointPressureFlash();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else if (getSpecification().equals("gas quality")) {
      try {
        thermoSystem.setPressure(getPressure());
        thermoOps.constantPhaseFractionTemperatureFlash(getGasQuality());
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else if (getSpecification().equals("bubP")) {
      try {
        thermoOps.bubblePointTemperatureFlash();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else if (getSpecification().equals("bubT")) {
      try {
        thermoOps.bubblePointPressureFlash(false);
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else if (getSpecification().equals("PH")) {
      try {
        thermoOps.PHflash(thermoSystem.getEnthalpy(), 0);
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        thermoOps.TPflashForModel();
      }
    } else {
      thermoOps.TPflashForModel();
    }

    initStreamProperties();

    lastFlowRate = thermoSystem.getFlowRate("kg/hr");
    lastTemperature = thermoSystem.getTemperature();
    lastPressure = thermoSystem.getPressure();
    lastComposition = thermoSystem.getMolarComposition();
    lastSpecification = getSpecification();
    lastAqueousTracerState = thermoSystem.getAqueousTracerState();

    if (stream != null) {
      // initProperties() already called above at line ~428; the duplicate call here
      // was pure overhead on every Stream.run() invocation.
      stream.setFluid(thermoSystem);
    }
    // logger.info("number of phases: " + thermoSystem.getNumberOfPhases());
    // logger.info("beta: " + thermoSystem.getBeta());
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    getFluid().display(name);
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return getFluid().calcResultTable();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (hasController) {
      // This adjusts the flow rate through this stream.
      // Typically used to match/manipulate mass balance.
      runController(dt, id);
      // A stream can not flow backwards, so a controller that asks for less than zero gives a closed stream.
      this.setFlowRate(Math.max(0.0, getController().getResponse()), "kg/hr");
    }

    run(id);
    increaseTime(dt);
  }

  /**
   * runController.
   *
   * @param dt a double
   * @param id UUID of run
   */
  public void runController(double dt, UUID id) {
    if (hasController) {
      getController().runTransient(this.getFlowRate("kg/hr"), dt, id);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void flashStream() {
    ThermodynamicOperations ops = new ThermodynamicOperations(getFluid());
    ops.TPflashForModel();
  }

  /**
   * phaseEnvelope.
   */
  public void phaseEnvelope() {
    SystemInterface localSyst = getFluid().clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(localSyst);
    ops.setRunAsThread(true);
    ops.calcPTphaseEnvelope();
    ops.waitAndCheckForFinishedCalculation(10000);
    ops.displayResult();
    // ops.getJfreeChart();
  }

  /**
   * Compute a cricondenpoint of the stream fluid from its PT phase envelope.
   *
   * <p>
   * The envelope is traced with the two-argument {@code calcPTphaseEnvelope(true, 1.0)} overload because the
   * no-argument overload fails to trace some fluids - notably lean export gases that carry heavy pseudo-components at
   * (near) zero moles.
   * </p>
   *
   * <p>
   * A single envelope contains both cricondenpoints. The result is therefore cached against a fingerprint of the EOS
   * inputs inspected below, so repeated {@link #CCT(String)} and {@link #CCB(String)} calls do not repeat the expensive
   * envelope calculation. Temperature and pressure are part of the fingerprint because they seed the numerical trace.
   * Composition, pseudo-component properties, attractive-term types and coefficients, covolume mixing rules and EOS
   * binary-interaction parameters in every allocated phase are included to prevent stale reuse after direct tuning of
   * those inputs.
   * </p>
   *
   * <p>
   * When the trace fails, {@code PTphaseEnvelope} falls back to reporting the source fluid's own temperature and
   * pressure. That fallback is indistinguishable from a real result to the caller, so it is detected here and reported
   * as unresolved rather than returned as a value. A genuine cricondenpoint that coincides with the stream temperature
   * <em>and</em> the stream pressure to within {@value #CRICONDEN_ECHO_TOLERANCE} is treated as unresolved as well; a
   * stream sitting exactly on its own cricondenpoint is not distinguishable from the fallback and is vanishingly rare
   * in practice.
   * </p>
   *
   * @param pointName envelope point to read, either {@code "cricondentherm"} or {@code "cricondenbar"}
   * @return a two-element array holding the temperature in Kelvin at index 0 and the pressure in bara at index 1, or
   * {@code null} when the point could not be resolved
   */
  private synchronized double[] calcCricondenPoint(String pointName) {
    SystemInterface sourceSystem = getFluid();
    long inputSignature = calculateCricondenInputSignature(sourceSystem);
    if (!hasCachedCricondenEnvelope || inputSignature != cachedCricondenInputSignature) {
      SystemInterface localSyst = sourceSystem.clone();
      // Captured before the trace runs, because tracing mutates the cloned system's state.
      double sourceTemperatureK = localSyst.getTemperature();
      double sourcePressureBara = localSyst.getPressure();

      ThermodynamicOperations ops = createCricondenOperations(localSyst);
      ops.setRunAsThread(true);
      ops.calcPTphaseEnvelope(true, 1.0);
      ops.waitAndCheckForFinishedCalculation(10000);

      cachedCricondenTherm = validateCricondenPoint(ops.get("cricondentherm"), "cricondentherm", sourceTemperatureK,
          sourcePressureBara);
      cachedCricondenBar = validateCricondenPoint(ops.get("cricondenbar"), "cricondenbar", sourceTemperatureK,
          sourcePressureBara);
      cachedCricondenAqueousSeparated = ops.getOperation() instanceof PTPhaseEnvelopeMichelsen
          && ((PTPhaseEnvelopeMichelsen) ops.getOperation()).isAqueousDewLineSeparated();
      cachedCricondenInputSignature = inputSignature;
      hasCachedCricondenEnvelope = cachedCricondenTherm != null && cachedCricondenBar != null;
    }

    if ("cricondentherm".equals(pointName)) {
      return cachedCricondenTherm;
    }
    return cachedCricondenBar;
  }

  /**
   * Create the operations object used to trace a criconden envelope.
   *
   * <p>
   * Package access keeps the production API unchanged while allowing the cache behavior to be counted in a focused
   * regression test.
   * </p>
   *
   * @param system cloned thermodynamic system to trace
   * @return operations object for the supplied system
   */
  ThermodynamicOperations createCricondenOperations(SystemInterface system) {
    return new ThermodynamicOperations(system);
  }

  /**
   * Validate an envelope point and copy the two values retained by the stream cache.
   *
   * @param point raw point returned by the envelope operation
   * @param pointName name used in diagnostics
   * @param sourceTemperatureK source-stream temperature in Kelvin
   * @param sourcePressureBara source-stream pressure in bara
   * @return copied temperature-pressure pair, or {@code null} when unresolved
   */
  private double[] validateCricondenPoint(double[] point, String pointName, double sourceTemperatureK,
      double sourcePressureBara) {
    if (point == null || point.length < 2 || !Double.isFinite(point[0]) || !Double.isFinite(point[1])) {
      logger.error("{}: phase envelope did not resolve {} for stream {}", getClass().getSimpleName(), pointName,
          getName());
      return null;
    }

    boolean echoesSourceState = Math.abs(point[0] - sourceTemperatureK) <= CRICONDEN_ECHO_TOLERANCE
        && Math.abs(point[1] - sourcePressureBara) <= CRICONDEN_ECHO_TOLERANCE;
    if (echoesSourceState) {
      logger.error(
          "{}: phase envelope failed to trace for stream {}; {} returned the stream's own state "
              + "({} K, {} bara) and is reported as unresolved",
          getClass().getSimpleName(), getName(), pointName, sourceTemperatureK, sourcePressureBara);
      return null;
    }
    return new double[] {point[0], point[1]};
  }

  /**
   * Calculate a fingerprint of the stream state and phase-local EOS tuning inputs.
   *
   * @param system stream fluid to fingerprint
   * @return criconden-envelope input fingerprint
   */
  private long calculateCricondenInputSignature(SystemInterface system) {
    long signature = CRICONDEN_SIGNATURE_SEED;
    signature = updateCricondenInputSignature(signature, system.getClass().getName());
    signature = updateCricondenInputSignature(signature, system.getModelName());
    signature = updateCricondenInputSignature(signature, system.getMixingRuleName());
    signature = updateCricondenInputSignature(signature, system.getTemperature());
    signature = updateCricondenInputSignature(signature, system.getPressure());

    int componentCount = system.getNumberOfComponents();
    signature = updateCricondenInputSignature(signature, componentCount);
    signature = updateCricondenInputSignature(signature, system.getMaxNumberOfPhases());
    for (int phaseIndex = 0; phaseIndex < system.getMaxNumberOfPhases(); phaseIndex++) {
      if (system.getPhase(phaseIndex) == null) {
        signature = updateCricondenInputSignature(signature, -1L);
        continue;
      }
      signature = updateCricondenInputSignature(signature, system.getPhase(phaseIndex).getClass().getName());
      for (int componentIndex = 0; componentIndex < componentCount; componentIndex++) {
        ComponentInterface component = system.getPhase(phaseIndex).getComponent(componentIndex);
        signature = updateCricondenInputSignature(signature, component.getComponentName());
        signature = updateCricondenInputSignature(signature, component.getz());
        signature = updateCricondenInputSignature(signature, component.getMolarMass());
        signature = updateCricondenInputSignature(signature, component.getNormalLiquidDensity());
        signature = updateCricondenInputSignature(signature, component.getTC());
        signature = updateCricondenInputSignature(signature, component.getPC());
        signature = updateCricondenInputSignature(signature, component.getAcentricFactor());
        signature = updateCricondenInputSignature(signature, component.getAttractiveTermNumber());
        AttractiveTermInterface attractiveTerm = component.getAttractiveTerm();
        if (attractiveTerm != null) {
          // Replacing a term may also replace coefficients not exposed by the indexed parameter API.
          signature = updateCricondenInputSignature(signature, System.identityHashCode(attractiveTerm));
          signature = updateCricondenInputSignature(signature, attractiveTerm.getClass().getName());
          signature = updateCricondenInputSignature(signature, attractiveTerm.getm());
          int parameterCount = attractiveTerm.getNumberOfParameters();
          signature = updateCricondenInputSignature(signature, parameterCount);
          for (int parameterIndex = 0; parameterIndex < parameterCount; parameterIndex++) {
            signature = updateCricondenInputSignature(signature, attractiveTerm.getParameters(parameterIndex));
          }
        }
      }

      if (system.getPhase(phaseIndex) instanceof PhaseEosInterface) {
        EosMixingRulesInterface mixingRule = ((PhaseEosInterface) system.getPhase(phaseIndex)).getEosMixingRule();
        if (mixingRule != null) {
          signature = updateCricondenInputSignature(signature, mixingRule.getClass().getName());
          signature = updateCricondenInputSignature(signature, mixingRule.getBmixType());
          signature = updateCricondenInputSignature(signature, ((long) componentCount) * componentCount);
          for (int componentIndex = 0; componentIndex < componentCount; componentIndex++) {
            for (int otherComponentIndex = 0; otherComponentIndex < componentCount; otherComponentIndex++) {
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameter(componentIndex, otherComponentIndex));
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameterT1(componentIndex, otherComponentIndex));
              // The two limits of a composition-dependent pair and their temperature coefficients.
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameterij(componentIndex, otherComponentIndex));
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameterji(componentIndex, otherComponentIndex));
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameterijT1(componentIndex, otherComponentIndex));
              signature = updateCricondenInputSignature(signature,
                  mixingRule.getBinaryInteractionParameterjiT1(componentIndex, otherComponentIndex));
            }
          }
        }
      }
    }
    return signature;
  }

  /**
   * Add one numeric input to a criconden-envelope fingerprint.
   *
   * @param signature fingerprint accumulated so far
   * @param value numeric input value
   * @return updated fingerprint
   */
  private long updateCricondenInputSignature(long signature, double value) {
    return updateCricondenInputSignature(signature, Double.doubleToLongBits(value));
  }

  /**
   * Add one integral input to a criconden-envelope fingerprint.
   *
   * @param signature fingerprint accumulated so far
   * @param value integral input value
   * @return updated fingerprint
   */
  private long updateCricondenInputSignature(long signature, long value) {
    return 31L * signature + value;
  }

  /**
   * Add complete text content to a criconden-envelope fingerprint.
   *
   * @param signature fingerprint accumulated so far
   * @param value text input, which may be null
   * @return updated fingerprint
   */
  private long updateCricondenInputSignature(long signature, String value) {
    if (value == null) {
      return updateCricondenInputSignature(signature, -1L);
    }
    long updatedSignature = updateCricondenInputSignature(signature, value.length());
    for (int index = 0; index < value.length(); index++) {
      updatedSignature ^= value.charAt(index);
      updatedSignature *= 0x100000001b3L;
    }
    return updatedSignature;
  }

  /**
   * Convert a cricondenpoint to the requested unit.
   *
   * @param point envelope point as returned by {@link #calcCricondenPoint(String)}, holding the temperature in Kelvin
   * at index 0 and the pressure in bara at index 1, or {@code null} when unresolved
   * @param unit {@code "bara"} or {@code "bar"} for the pressure in bara, {@code "C"} for the temperature in degrees
   * Celsius, anything else for the temperature in Kelvin
   * @return the requested value, or {@link Double#NaN} when {@code point} is {@code null}
   */
  private double convertCricondenPoint(double[] point, String unit) {
    if (point == null) {
      return Double.NaN;
    }
    if (unit.equals("bara") || unit.equals("bar")) {
      return point[1];
    }
    if (unit.equals("C")) {
      return point[0] - 273.15;
    }
    return point[0];
  }

  /** {@inheritDoc} */
  @Override
  public double CCB(String unit) {
    return convertCricondenPoint(calcCricondenPoint("cricondenbar"), unit);
  }

  /** {@inheritDoc} */
  @Override
  public double CCT(String unit) {
    return convertCricondenPoint(calcCricondenPoint("cricondentherm"), unit);
  }

  /**
   * Reports whether the current criconden envelope is for a reduced carrier composition after separating the aqueous
   * dew line. A finite criconden value on this basis is suitable for screening, but does not confirm a wet product
   * specification. The envelope trace is shared with {@link #CCT(String)} and {@link #CCB(String)}.
   *
   * @return true if the trace excluded one or more components from the envelope used for the extrema
   */
  public synchronized boolean isCricondenEnvelopeAqueousSeparated() {
    calcCricondenPoint("cricondentherm");
    return cachedCricondenAqueousSeparated;
  }

  /** {@inheritDoc} */
  @Override
  public double TVP(double temperature, String unit) {
    SystemInterface localSyst = getFluid().clone();
    localSyst.setTemperature(temperature, unit);
    return VaporPressureSolver.bubblePressure(localSyst, localSyst.getTemperature());
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Runs the bubble-point calculation on a state clone; no water-basis conversion is applied.
   */
  @Override
  public double getTVP(double referenceTemperature, String unit, String returnUnit) {
    SystemInterface localSyst = getFluid().clone();
    localSyst.setTemperature(referenceTemperature, unit);
    double pressure = VaporPressureSolver.bubblePressure(localSyst, localSyst.getTemperature());
    if (Double.isNaN(pressure)) {
      return Double.NaN;
    }
    localSyst.setPressure(pressure);
    return localSyst.getPressure(returnUnit);
  }

  /**
   * Returns a {@link Standard_ASTM_D6377} evaluated for the current fluid at the given reference temperature.
   *
   * <p>
   * A single {@code calculate()} populates the direct RVP variants; water-free variants are evaluated lazily. The
   * standard overrides temperature and pressure itself. The evaluated standard is therefore cached and reused until the
   * fluid instance, its composition or the reference temperature changes, which removes the repeated bubble-point and
   * vapor-fraction flashes when several RVP variants are read from the same stream.
   * </p>
   *
   * @param referenceTemperature the reference temperature, e.g. 37.8
   * @param unit the reference-temperature unit, e.g. "C"
   * @return the evaluated standard, or null if the calculation failed
   */
  private Standard_ASTM_D6377 getVapourPressureStandard(double referenceTemperature, String unit) {
    SystemInterface fluid = getFluid();
    double[] composition = fluid.getMolarComposition();
    if (cachedRvpStandard != null && cachedRvpFluid == fluid && cachedRvpReferenceTemperature == referenceTemperature
        && (unit == null ? cachedRvpReferenceTemperatureUnit == null : unit.equals(cachedRvpReferenceTemperatureUnit))
        && java.util.Arrays.equals(cachedRvpComposition, composition)) {
      return cachedRvpStandard;
    }
    SystemInterface localSyst = fluid.clone();
    Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(localSyst);
    standard.setReferenceTemperature(referenceTemperature, unit);
    try {
      standard.calculate();
    } catch (Exception ex) {
      logger.debug("RVP calculation failed: {}", ex.getMessage());
      cachedRvpStandard = null;
      cachedRvpFluid = null;
      cachedRvpComposition = null;
      cachedRvpReferenceTemperature = Double.NaN;
      cachedRvpReferenceTemperatureUnit = null;
      return null;
    }
    cachedRvpStandard = standard;
    cachedRvpFluid = fluid;
    cachedRvpComposition = composition;
    cachedRvpReferenceTemperature = referenceTemperature;
    cachedRvpReferenceTemperatureUnit = unit;
    return standard;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Selects raw VPCR4 explicitly, even if an earlier call selected a correlated method.
   */
  @Override
  public double getRVP(double referenceTemperature, String unit, String returnUnit) {
    Standard_ASTM_D6377 standard = getVapourPressureStandard(referenceTemperature, unit);
    if (standard == null) {
      return Double.NaN;
    }
    standard.setMethodRVP(Standard_ASTM_D6377.RvpMethod.VPCR4);
    return standard.getValue("RVP", returnUnit);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Delegates the method label to the standard; no external water saturation pressure is added.
   */
  @Override
  public double getRVP(double referenceTemperature, String unit, String returnUnit, String rvpMethod) {
    // Refuse a wrong label first, also when the calculation itself fails.
    Standard_ASTM_D6377.RvpMethod method = Standard_ASTM_D6377.RvpMethod.fromLabel(rvpMethod);
    Standard_ASTM_D6377 standard = getVapourPressureStandard(referenceTemperature, unit);
    if (standard == null) {
      return Double.NaN;
    }
    standard.setMethodRVP(method);
    return standard.getValue("RVP", returnUnit);
  }

  /** {@inheritDoc} */
  @Override
  public String[][] reportResults() {
    return getFluid().getResultTable();
  }

  /**
   * getProperty.
   *
   * @param propertyName a {@link java.lang.String} object
   * @param unit a {@link java.lang.String} object
   * @param phase a {@link java.lang.String} object
   * @param component a {@link java.lang.String} object
   * @return a {@link java.lang.Object} object
   */
  public Object getProperty(String propertyName, String unit, String phase, String component) {
    throw new RuntimeException(new neqsim.util.exception.NotImplementedException(this, "getProperty"));
    // getFluid().getProperties.containsKey(propertyName)) {
    // if(properties.containsKey(propertyName)) {
    // }
    // else

    // return null;
  }

  /** {@inheritDoc} */
  @Override
  public double GCV() {
    Standard_ISO6976 standard = new Standard_ISO6976(getFluid().clone(), 0, 15.55, "volume");
    standard.setReferenceState("real");
    standard.calculate();
    return standard.getValue("GCV") * 1.0e3;
  }

  /** {@inheritDoc} */
  @Override
  public double getHydrocarbonDewPoint(String temperatureUnit, double refpressure, String refPressureUnit) {
    HydrocarbonDewPointAnalyser dewPointAnalyser = new HydrocarbonDewPointAnalyser("dew point analyser", this);
    dewPointAnalyser.setReferencePressure(PressureUnit.convert(refpressure, refPressureUnit, "bara"));
    return dewPointAnalyser.getMeasuredValue(temperatureUnit);
  }

  /** {@inheritDoc} */
  @Override
  public double getGCV(String unit, double refTVolume, double refTCombustion) {
    return iso6976Energy("SuperiorCalorificValue", unit, refTVolume, refTCombustion);
  }

  /** {@inheritDoc} */
  @Override
  public double getWI(String unit, double refTVolume, double refTCombustion) {
    return iso6976Energy("SuperiorWobbeIndex", unit, refTVolume, refTCombustion);
  }

  /**
   * ISO 6976 returns kJ per selected basis. Keep the historical basis names in joules and apply an explicit energy
   * conversion only after the standard has calculated the requested basis.
   */
  private double iso6976Energy(String property, String unit, double refTVolume, double refTCombustion) {
    String requested = unit == null ? "" : unit.trim().replace('³', '3');
    if ("volume".equals(requested) || "mass".equals(requested) || "molar".equals(requested)) {
      Standard_ISO6976 standard = getISO6976(requested, refTVolume, refTCombustion);
      standard.calculate();
      return standard.getValue(property) * 1000.0;
    }
    int slash = requested.indexOf('/');
    if (slash <= 0) {
      throw new IllegalArgumentException("Expected an ISO 6976 energy unit such as MJ/Sm3, got " + unit);
    }
    String denominator = requested.substring(slash + 1);
    String basis;
    switch (denominator) {
    case "kg":
      basis = "mass";
      break;
    case "mol":
      basis = "molar";
      break;
    case "Sm3":
    case "Nm3":
    case "m3":
      basis = "volume";
      break;
    default:
      throw new IllegalArgumentException("Unsupported ISO 6976 basis in " + unit);
    }
    double factor;
    switch (requested.substring(0, slash)) {
    case "J":
      factor = 1000.0;
      break;
    case "kJ":
      factor = 1.0;
      break;
    case "MJ":
      factor = 1.0e-3;
      break;
    case "kWh":
      factor = 1.0 / 3600.0;
      break;
    default:
      throw new IllegalArgumentException("Unsupported ISO 6976 energy unit in " + unit);
    }
    Standard_ISO6976 standard = getISO6976(basis, refTVolume, refTCombustion);
    standard.checkReferenceCondition();
    if (("Sm3".equals(denominator) && standard.getVolRefT() != 15.0)
        || ("Nm3".equals(denominator) && standard.getVolRefT() != 0.0)) {
      throw new IllegalArgumentException(
          "Sm3 requires 15 degC and Nm3 requires 0 degC. Use m3 for other volume references.");
    }
    standard.calculate();
    return standard.getValue(property) * factor;
  }

  /** {@inheritDoc} */
  @Override
  public Standard_ISO6976 getISO6976(String unit, double refTVolume, double refTCombustion) {
    Standard_ISO6976 standard = new Standard_ISO6976(getFluid().clone(), refTVolume, refTCombustion, unit);
    standard.setReferenceState("real");
    return standard;
  }

  /** {@inheritDoc} */
  @Override
  public double LCV() {
    Standard_ISO6976 standard = new Standard_ISO6976(getFluid().clone(), 0, 15.55, "volume");
    standard.setReferenceState("real");
    standard.calculate();
    return standard.getValue("InferiorCalorificValue") * 1.0e3;
  }

  /**
   * Setter for the field <code>stream</code>.
   *
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setStream(StreamInterface stream) {
    this.stream = stream;
  }

  /**
   * Setter for the field <code>stream</code>.
   *
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setInletStream(StreamInterface stream) {
    this.setStream(stream);
  }

  /**
   * Returns the stream wrapped by this stream unit, when present.
   *
   * <p>
   * A stream constructed from another stream is a topology node as well as a fluid-state view. Reporting that wrapped
   * stream as its inlet lets graph, exchange, and diagram APIs retain explicit terminal product streams. A standalone
   * feed or empty stream has no inlet.
   * </p>
   *
   * @return an immutable singleton containing the wrapped stream, or an empty list
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    return stream == null || stream == this ? Collections.<StreamInterface>emptyList()
        : Collections.singletonList(stream);
  }

  /**
   * Gets the outlet stream.
   *
   * @return the outlet stream as a {@link neqsim.process.equipment.stream.StreamInterface} object.
   */
  public StreamInterface getOutletStream() {
    return this;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getFluid() {
    if (stream != null) {
      return stream.getFluid();
    } else {
      return thermoSystem;
    }
  }

  /**
   * getReport.
   *
   * @return a String object
   */
  public ArrayList<String[]> getReport() {
    HashMap<String, String> gasprops = new HashMap<String, String>();
    ArrayList<String> phases = new ArrayList<String>();

    phases.add("Total");
    if (getFluid().hasPhaseType("gas")) {
      phases.add("Gas");
      gasprops.put("temperature", Double.toString(getTemperature(neqsim.util.unit.Units.getSymbol("temperature"))));
    }
    if (getFluid().hasPhaseType("oil")) {
      phases.add("oil");
    }
    if (getFluid().hasPhaseType("aqueous")) {
      phases.add("aqueous");
    }

    ArrayList<String[]> report = new ArrayList<String[]>();
    report.add(phases.toArray(new String[0]));
    report.add(
        new String[] {"temperature", Double.toString(getTemperature(neqsim.util.unit.Units.getSymbol("temperature"))),
            neqsim.util.unit.Units.getSymbol("temperature")});
    report.add(new String[] {"pressure", Double.toString(getPressure(neqsim.util.unit.Units.getSymbol("pressure"))),
        neqsim.util.unit.Units.getSymbol("pressure")});
    report.add(new String[] {"mass flow", Double.toString(getFlowRate(neqsim.util.unit.Units.getSymbol("mass flow"))),
        neqsim.util.unit.Units.getSymbol("mass flow")});
    report.add(new String[] {"molar flow", Double.toString(getFlowRate(neqsim.util.unit.Units.getSymbol("molar flow"))),
        neqsim.util.unit.Units.getSymbol("molar flow")});
    report
        .add(new String[] {"volume flow", Double.toString(getFlowRate(neqsim.util.unit.Units.getSymbol("volume flow"))),
            neqsim.util.unit.Units.getSymbol("volume flow")});
    return report;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new StreamResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    StreamResponse res = new StreamResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the stream setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>Thermodynamic system is set and valid</li>
   * <li>Temperature and pressure are in valid ranges</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Stream has no name",
          "Set stream name in constructor: new Stream(\"MyStream\", thermoSystem)");
    }

    // Check: Thermodynamic system is set
    SystemInterface fluid = getFluid();
    if (fluid == null) {
      result.addError("thermo", "Stream has no thermodynamic system",
          "Create stream with fluid: new Stream(\"name\", thermoSystem)");
      return result; // Can't check further without fluid
    }

    // Check: Has components
    if (fluid.getNumberOfComponents() == 0) {
      result.addError("thermo", "Stream fluid has no components",
          "Add components: thermoSystem.addComponent(\"methane\", 1.0)");
    }

    // Check: Temperature is valid
    if (fluid.getTemperature() < 1.0) {
      result.addError("thermo", "Stream temperature too low: " + fluid.getTemperature() + " K",
          "Set temperature above 1 K: stream.setTemperature(298.15, \"K\")");
    }

    // Check: Pressure is valid
    if (fluid.getPressure() <= 0) {
      result.addError("thermo", "Stream pressure must be positive: " + fluid.getPressure() + " bar",
          "Set positive pressure: stream.setPressure(1.0, \"bar\")");
    }

    // Check: Mixing rule for multi-component systems
    if (fluid.getNumberOfComponents() > 1 && fluid.getMixingRuleName() == null) {
      result.addWarning("thermo", "Mixing rule not set for multi-component stream",
          "Set mixing rule: thermoSystem.setMixingRule(\"classic\")");
    }

    return result;
  }
}
