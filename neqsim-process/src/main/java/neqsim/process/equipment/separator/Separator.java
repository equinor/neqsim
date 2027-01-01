/*
 * Separator.java
 *
 * Created on 12. mars 2001, 19:48
 */

package neqsim.process.equipment.separator;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.design.AutoSizeable;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.electricaldesign.separator.SeparatorElectricalDesign;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.StandardConstraintType;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport.CoverageIssue;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport.EnergyVerdict;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport.TrackingStatus;
import neqsim.process.equipment.separator.entrainment.EntrainmentProviderRegistry;
import neqsim.process.equipment.separator.entrainment.EntrainmentResult;
import neqsim.process.equipment.separator.entrainment.InletDeviceModel;
import neqsim.process.equipment.separator.entrainment.MultiphaseFlowRegime;
import neqsim.process.equipment.separator.entrainment.SeparatorPerformanceCalculator;
import neqsim.process.equipment.separator.entrainment.SpecCarryOverProvider;
import neqsim.process.equipment.separator.sectiontype.ManwaySection;
import neqsim.process.equipment.separator.sectiontype.MeshSection;
import neqsim.process.equipment.separator.sectiontype.NozzleSection;
import neqsim.process.equipment.separator.sectiontype.SeparatorSection;
import neqsim.process.equipment.separator.sectiontype.ValveSection;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.instrumentdesign.separator.SeparatorInstrumentDesign;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.process.ml.StateVector;
import neqsim.process.ml.StateVectorProvider;
import neqsim.process.util.fire.SeparatorFireExposure;
import neqsim.process.util.monitor.SeparatorResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerPartition;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermo.tracer.AqueousTracerBalance;
import neqsim.thermo.system.SystemSoreideWhitson;
import neqsim.thermo.util.mercury.MercuryPhaseEquilibrium;
import neqsim.thermodynamicoperations.OperationInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.OptimizedVUflash;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Separator class.
 *
 * <h2>Capacity Utilization Calculations</h2>
 *
 * <p>
 * To get meaningful capacity utilization results from {@link #getCapacityUtilization()}, the following parameters must
 * be set on the separator:
 * </p>
 *
 * <ol>
 * <li><b>Internal diameter</b> — {@link #setInternalDiameter(double)} [m]. Default: 1.0 m. Defines the cross-sectional
 * area available for gas flow.</li>
 * <li><b>Separator length</b> — {@link #setSeparatorLength(double)} [m]. Default: 5.0 m. Used for volume
 * calculations.</li>
 * <li><b>Orientation</b> — {@link #setOrientation(String)}, either {@code "horizontal"} (default) or
 * {@code "vertical"}. Determines how gas cross-sectional area is computed.</li>
 * <li><b>Design gas load factor (K-factor)</b> — {@link #setDesignGasLoadFactor(double)} [m/s]. Default: 0.11 m/s. This
 * is the design K-factor from the Souders-Brown equation. Typical range: 0.07–0.15 m/s for horizontal separators,
 * 0.04–0.10 m/s for vertical scrubbers.</li>
 * <li><b>Design liquid level fraction</b> (horizontal only) — {@link #setDesignLiquidLevelFraction(double)}. Default:
 * 0.8. The fraction of cross-sectional area occupied by liquid at design conditions. A vertical separator uses the full
 * cross-section for gas flow, so this value does not affect it.</li>
 * </ol>
 *
 * <p>
 * <b>Gas-only (dry gas) operation:</b> If the feed contains no liquid phase, the utilization is still computed using a
 * default liquid density of 1000 kg/m³ ({@link #DEFAULT_LIQUID_DENSITY_FOR_SIZING}). This ensures scrubbers and dry-gas
 * separators still report a meaningful gas velocity utilization.
 * </p>
 *
 * <p>
 * <b>Example usage:</b>
 * </p>
 *
 * <pre>
 * Separator scrubber = new Separator("inlet scrubber", feedStream);
 * scrubber.setInternalDiameter(1.5); // 1.5 m ID
 * scrubber.setSeparatorLength(4.0); // 4.0 m length
 * scrubber.setOrientation("vertical");
 * scrubber.setDesignGasLoadFactor(0.08); // K = 0.08 m/s
 * scrubber.run();
 *
 * double utilization = scrubber.getCapacityUtilization(); // e.g. 0.75 = 75%
 * </pre>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Separator extends ProcessEquipmentBaseClass implements SeparatorInterface, StateVectorProvider,
    CapacityConstrainedEquipment, AutoSizeable, TransientStateParticipant<Separator.TransientState> {
  /**
   * Lazily initializes {@link #gasOutStream} and {@link #liquidOutStream} from the inlet stream mixer if they have not
   * yet been created.
   *
   * <p>
   * The constructor {@code Separator(String name)} does not create the gas/liquid outlet streams — they are normally
   * created by {@link #setInletStream(StreamInterface)}. Some construction paths (notably the JSON process builder used
   * by the MCP server's {@code runDynamic} tool, and code that takes a separator's outlet stream before any inlet has
   * been wired) can therefore trigger an NPE when the dynamic engine calls {@link #runTransient(double, UUID)} or when
   * downstream equipment dereferences {@code separator.getGasOutStream().getFluid()}.
   * </p>
   *
   * <p>
   * This helper makes that initialization defensive: if at least one inlet stream is present in
   * {@link #inletStreamMixer}, both outlet streams are created from a clone of the first inlet's thermo system. If no
   * inlet has been wired, an {@link IllegalStateException} with an actionable message is thrown instead of a silent NPE
   * further down the call stack.
   * </p>
   */
  private void ensureOutputStreamsInitialized() {
    if (gasOutStream != null && liquidOutStream != null) {
      return;
    }
    if (inletStreamMixer.getNumberOfInputStreams() == 0) {
      throw new IllegalStateException(
          "Separator '" + getName() + "' has no inlet stream — gas/liquid outlet streams cannot be initialized. Wire an"
              + " inlet via setInletStream(...) (Java) or the 'inlet' field on the separator (JSON"
              + " process builder) before accessing gasOutStream/liquidOutStream or running transient.");
    }
    StreamInterface inlet = inletStreamMixer.getStream(0);
    SystemInterface inletFluid = inlet.getThermoSystem();
    if (inletFluid == null) {
      throw new IllegalStateException("Separator '" + getName() + "' inlet stream '" + inlet.getName()
          + "' has no thermo system — cannot initialize outlet streams.");
    }
    if (gasOutStream == null) {
      gasOutStream = new Stream("gasOutStream", inletFluid.clone());
    }
    if (liquidOutStream == null) {
      liquidOutStream = new Stream("liquidOutStream", inletFluid.clone());
    }
  }

  /**
   * Initializes separator inventory for transient calculations. A gas-only flash fills the vessel with gas. An explicit
   * positive liquid level is reported and discarded if there is no liquid phase to supply it.
   */
  public void initializeTransientCalculation() {
    requireNoTransientAqueousTracers();
    initializeTransientCalculation(true);
  }

  /**
   * Initializes inventory while optionally starting a caller-visible diagnostic epoch.
   *
   * @param newTrackingEpoch true for explicit initialization, false for an already flagged steady reevaluation
   */
  private void initializeTransientCalculation(boolean newTrackingEpoch) {
    requireNoTransientAqueousTracers();
    transientOwedMoles = null;
    transientLedgerMass = Double.NaN;
    returnGasLedger = null;
    transientMassWarningLogged = false;
    resetConservativeTransientEnergyIntegration();
    if (newTrackingEpoch && transientEnergyBalanceTracker != null) {
      resetTransientEnergyBalanceTracking();
    }
    try {
      // Scale the gas to the volume it will occupy in the first VU flash. A level alone cannot
      // supply a liquid inventory, even when the caller specified it explicitly.
      if (hasGasOnlyStartupBasis()) {
        if (operatingLevelSpecified && liquidLevel > 0.0) {
          logger.warn("Separator '{}' has only gas at transient initialization. Ignoring specified liquid level "
              + "fraction {} and filling the entire vessel with gas.", getName(), getLiquidLevel());
        }
        liquidVolume = 0.0;
      } else {
        liquidVolume = calcLiquidVolume();
      }
      enforceHeadspace();

      thermoSystem = thermoSystem2.clone();
      thermoSystem.init(1);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      thermoSystem2.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      // The set level gives the volume of all liquid together. Every liquid phase is therefore scaled
      // by the same factor, which keeps the oil to water ratio of the feed. Scaling each phase to the
      // whole liquid volume would count the liquid once per phase and overfill the vessel.
      double feedLiquidVolume = totalLiquidVolume(thermoSystem2);
      for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
        double relFact = 1.0;
        if (thermoSystem.getPhase(j).getPhaseTypeName().equals("gas")) {
          relFact = gasVolume / (thermoSystem2.getPhase(j).getVolume("m3"));
        } else {
          relFact = liquidVolume / feedLiquidVolume;
        }
        for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
          thermoSystem.addComponent(i,
              (relFact - 1.0) * thermoSystem2.getPhase(j).getComponent(i).getNumberOfMolesInPhase(), j);
        }
      }
      ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);
      if (thermoSystem.getNumberOfComponents() > 1) {
        ops.TPflashForModel();
      } else {
        // Pure-fluid saturation fixes T at a given P but leaves the phase split free.
        // Use the phase moles just scaled to the vessel volumes. The inlet
        // vapour fraction describes flow and would overwrite that inventory.
        thermoSystem.initBeta();
      }
      thermoSystem.init(3);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
        liquidLevel = levelFromVolume(totalLiquidVolume(thermoSystem));
        liquidVolume = calcLiquidVolume();
      } else {
        liquidLevel = 0.0;
        liquidVolume = 0.0;
      }
      enforceHeadspace();
    } catch (Exception ex) {
      if (transientEnergyBalanceTracker != null) {
        transientEnergyBalanceTracker.noteIssue(CoverageIssue.INITIALIZATION_FAILED);
      }
      logger.error(ex.getMessage(), ex);
    }
    isInitTransient = true;
  }

  /**
   * Exposes zero liquid level before instrumentation samples a solved gas-only vessel. This optional preparation leaves
   * explicit levels and initialized inventories untouched. The standard separator also checks the available phases at
   * transient initialization, independently of this call.
   */
  public void prepareDryGasStartup() {
    if (!isInitTransient && !operatingLevelSpecified && hasGasOnlyStartupBasis()) {
      liquidLevel = 0.0;
    }
  }

  /**
   * Checks whether the solved separator flash contains only a gas phase.
   *
   * @return true when the solved flash has gas and no other phase
   */
  private boolean hasGasOnlyStartupBasis() {
    return thermoSystem2 != null && thermoSystem2.getNumberOfPhases() == 1 && thermoSystem2.hasPhaseType("gas");
  }

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Separator.class);

  /** Separator inventory thermodynamic system. */
  SystemInterface thermoSystem;
  /** Gas-phase thermodynamic system. */
  volatile SystemInterface gasSystem;
  /** Water-phase thermodynamic system. */
  SystemInterface waterSystem;
  /** Liquid-phase thermodynamic system. */
  volatile SystemInterface liquidSystem;
  /** Cloned separator thermodynamic system. */
  SystemInterface thermoSystemCloned;
  /** Most recently flashed thermodynamic system. */
  SystemInterface thermoSystem2;
  /** Whether transient inventory initialization has been attempted. */
  boolean isInitTransient = false;

  /** Orientation of separator. "horizontal" or "vertical" */
  private String orientation = "horizontal";
  /** Gas outlet stream. */
  StreamInterface gasOutStream;
  /** Liquid outlet stream. */
  StreamInterface liquidOutStream;

  /** Pressure drop across the separator in bar. */
  private double pressureDrop = 0.0;
  /** Number of inlet streams. */
  public volatile int numberOfInputStreams = 0;
  /** Mixer collecting the inlet streams. */
  Mixer inletStreamMixer = new Mixer("Separator Inlet Stream Mixer");
  /** Separator efficiency. */
  private double efficiency = 1.0;
  /** Liquid carry-over fraction. */
  private double liquidCarryoverFraction = 0.0;
  /** Gas carry-under fraction. */
  private double gasCarryunderFraction = 0.0;

  /** Reference stream for entrainment specifications. */
  private String specifiedStream = "feed";

  /** Specified oil entrainment in gas. */
  private double oilInGas = 0.0;
  /** Basis of the oil-in-gas entrainment specification. */
  private String oilInGasSpec = "mole";

  /** Specified water entrainment in gas. */
  private double waterInGas = 0.0;
  /** Basis of the water-in-gas entrainment specification. */
  private String waterInGasSpec = "mole";

  /** Specified gas entrainment in liquid. */
  private double gasInLiquid = 0.0;
  /** Basis of the gas-in-liquid entrainment specification. */
  private String gasInLiquidSpec = "mole";

  /**
   * Liquid level height in meters. Initialised to 50% of internal diameter during construction.
   */
  protected volatile double liquidLevel = 0.0;

  /** Explicit operating height takes precedence over design levels for horizontal rating. */
  private volatile boolean operatingLevelSpecified;

  /** Minimum fraction of vessel volume reserved for gas headspace. */
  private static final double MIN_HEADSPACE_FRACTION = 0.05;
  /** Minimum absolute gas headspace volume in m3. */
  private static final double MIN_HEADSPACE_VOLUME = 1.0e-6;

  /**
   * Default liquid density for sizing calculations when no liquid phase is present [kg/m³]. Assumes water density for
   * conservative sizing.
   */
  public static final double DEFAULT_LIQUID_DENSITY_FOR_SIZING = 1000.0;

  /** Part of the mass in the vessel that a dynamic run may lose or create before a warning is logged. */
  private static final double MASS_BALANCE_WARNING_FRACTION = 1.0e-3;

  /** Time in which the liquid above the gas outlet leaves with the gas in s. A shorter time gives an unsteady flow. */
  static final double CARRY_OVER_TIME = 10.0;

  /** Moles of each component that have left through the outlets, but were not in the vessel yet. */
  private double[] transientOwedMoles;
  /** Mass from the start mass and all flow in and out of a dynamic run in kg, or NaN before the first step. */
  private double transientLedgerMass = Double.NaN;
  /** Equipment before the inlet that can take gas back from the vessel, or null. */
  private ReturnGasSource returnGasSource;
  /** Gas that left through the inlet in this dynamic run, or null before the first return. */
  private ReturnGasLedger returnGasLedger;
  /** True after the warning about the mass balance is logged. */
  private boolean transientMassWarningLogged;

  /** Liquid inventory volume in m3. */
  double liquidVolume;
  /** Gas inventory volume in m3. */
  double gasVolume;

  /** Configured separator internals. */
  ArrayList<SeparatorSection> separatorSection = new ArrayList<SeparatorSection>();

  /** Mechanical design associated with this separator. */
  SeparatorMechanicalDesign separatorMechanicalDesign;
  /** Electrical design associated with this separator. */
  SeparatorElectricalDesign electricalDesign;
  /** Instrument design associated with this separator. */
  SeparatorInstrumentDesign instrumentDesign;
  /*
   * Run-skip cache. Transient so a deserialized or cloned separator always recalculates its outlets on the first run
   * instead of returning the stored (possibly modified) outlet states.
   */
  /** Inlet enthalpy cached for run-skip detection. */
  private transient volatile double lastEnthalpy;
  /** Inlet flow rate cached for run-skip detection. */
  private transient double lastFlowRate;
  /** Inlet pressure cached for run-skip detection. */
  private transient double lastPressure;
  /** Pressure drop cached for run-skip detection. */
  private transient double lastPressureDrop;
  /** Passive feed fingerprint prevents stale products on tracer-only changes. */
  protected AqueousTracerState lastAqueousTracerState;
  /** Immutable independently sampled balance from the last completed steady tracer operation. */
  protected AqueousTracerBalance lastAqueousTracerBalance;

  /**
   * Returns the native steady tracer balance from the last completed operation.
   *
   * @return last balance, or null when the last feed had no tracer identities
   */
  public AqueousTracerBalance getAqueousTracerBalance() {
    return lastAqueousTracerBalance;
  }

  /**
   * Checks both vessel inventory and every current inlet before unqualified dynamic tracer mutation.
   */
  protected void requireNoTransientAqueousTracers() {
    AqueousTracerPartition.requireSteadyVessel(thermoSystem);
    AqueousTracerPartition.requireSteadyVessel(thermoSystem2);
    if (inletStreamMixer != null) {
      for (int inlet = 0; inlet < inletStreamMixer.getNumberOfInputStreams(); inlet++) {
        AqueousTracerPartition.requireSteadyVessel(inletStreamMixer.getStream(inlet).getFluid());
      }
    }
  }

  /**
   * Checks the immutable passive feed fingerprint without an allocation on the no-tracer path.
   *
   * @return whether the passive feed is identical to the completed steady operation
   */
  protected boolean sameAqueousTracerFeed() {
    AqueousTracerState current = inletStreamMixer.getOutletStream().getFluid().getAqueousTracerState();
    return lastAqueousTracerState == null ? current.isEmpty() : lastAqueousTracerState.equals(current);
  }

  /** True when mercury above its solubility is separated and held back in the vessel. */
  private volatile boolean freeMercuryAccumulation = false;

  /** Free mercury held back in the vessel in the last steady-state calculation, in mole/sec. */
  private volatile double freeMercuryAccumulationMoles = 0.0;

  /** Molar mass of mercury in kg/mol, read from the fluid in the last steady-state calculation. */
  private volatile double freeMercuryMolarMass = 0.20059;

  /** State of the free mercury in the last steady-state calculation: none, liquid or solid. */
  private volatile String freeMercuryState = "none";

  /** Stable identity for transient transaction diagnostics. */
  private String transientStateIdentity = UUID.randomUUID().toString();

  /** Opt-in constant-storage diagnostic; null is the allocation-free disabled state. */
  private SeparatorTransientEnergyBalanceTracker transientEnergyBalanceTracker;
  /** Separator-local epoch counter retained by serialization and transient snapshots. */
  private long transientEnergyBalanceEpoch;

  /**
   * Opt-in conservative discrete energy integration. Disabled preserves the legacy step-from-published-state equation
   * exactly.
   */
  private boolean conservativeTransientEnergyIntegrationEnabled;

  /** Exact accumulated target energy for the enabled integration epoch, J. */
  private double conservativeTransientEnergyTargetJ = Double.NaN;
  /** Optional VU defect limit relative to the initial energy of the conservative integration epoch. */
  private volatile double conservativeTransientEnergyTolerance;
  /** Initial energy normalization, in joules. Zero indicates an unbaselined or older serialized epoch. */
  private volatile double conservativeTransientEnergyScaleJ;

  /**
   * Selects conservative accumulated-target energy integration for transient steps.
   *
   * <p>
   * When enabled, the first accepted equation is baselined from the current vessel internal energy. Each subsequent
   * target is the prior exact target plus the consumed boundary-energy rate multiplied by the physical timestep. The
   * accepted local numerical defect is therefore corrected in the next target instead of being accumulated. No
   * tolerance is hidden or changed. Disabling this policy preserves the legacy equation based directly on the published
   * post-flash energy.
   * </p>
   *
   * @param enabled true to enable; changing the selection begins a new unbaselined integration epoch
   * @throws UnsupportedOperationException if enabling an unqualified runtime subclass
   */
  public void setConservativeTransientEnergyIntegrationEnabled(boolean enabled) {
    if (enabled && getClass() != Separator.class) {
      throw new UnsupportedOperationException(
          "Conservative transient energy integration supports exact Separator only; " + getClass().getName()
              + " has no independently qualified energy contract");
    }
    if (conservativeTransientEnergyIntegrationEnabled != enabled) {
      conservativeTransientEnergyIntegrationEnabled = enabled;
      resetConservativeTransientEnergyIntegration();
    }
  }

  /**
   * Indicates whether conservative transient energy integration is enabled.
   *
   * @return true when conservative accumulated-target energy integration is enabled
   */
  public boolean isConservativeTransientEnergyIntegrationEnabled() {
    return conservativeTransientEnergyIntegrationEnabled;
  }

  /**
   * Optionally limit the absolute VU defect to a fraction of max(abs(initial vessel energy), 1 J) in a conservative
   * integration epoch. A locally accepted state outside this tighter limit is rejected and the same physical target is
   * retried once with the explicit tighter VU acceptance tolerance. Both attempts start from independent clones of the
   * same pre-flash inventory seed, so a rejected candidate cannot bias the retry. The attempt count and solver margin
   * are returned by {@link #getConservativeTransientVuMaximumAttempts()} and
   * {@link #getConservativeTransientVuSolverMargin()}. A persistent defect rejects the step through the existing
   * snapshot rollback.
   *
   * @param relativeTolerance finite nonnegative fraction; zero retains the single-flash policy
   */
  public void setConservativeTransientEnergyTolerance(double relativeTolerance) {
    if (!Double.isFinite(relativeTolerance) || relativeTolerance < 0.0) {
      throw new IllegalArgumentException("Conservative transient energy tolerance must be finite and nonnegative");
    }
    conservativeTransientEnergyTolerance = relativeTolerance;
  }

  /**
   * Returns the conservative transient energy tolerance.
   *
   * @return configured fraction of initial energy, or zero when additional refinement is disabled
   */
  public double getConservativeTransientEnergyTolerance() {
    return conservativeTransientEnergyTolerance;
  }

  /**
   * Returns the bounded same-equation VU attempt count used by the conservative energy policy.
   *
   * @return maximum VU attempts before the physical step is rejected and rolled back
   */
  public int getConservativeTransientVuMaximumAttempts() {
    return CONSERVATIVE_TRANSIENT_VU_MAX_ATTEMPTS;
  }

  /**
   * Returns the fraction of the equipment energy limit required from an explicit-tolerance VU retry.
   *
   * @return dimensionless solver margin in (0, 1]
   */
  public double getConservativeTransientVuSolverMargin() {
    return CONSERVATIVE_TRANSIENT_VU_SOLVER_MARGIN;
  }

  /** Starts a new unbaselined conservative integration epoch without changing the selected policy. */
  public void resetConservativeTransientEnergyIntegration() {
    conservativeTransientEnergyTargetJ = Double.NaN;
    conservativeTransientEnergyScaleJ = 0.0;
  }

  /**
   * Returns the exact accumulated target used by the most recently accepted conservative step.
   *
   * @return target internal energy in J, or {@link Double#NaN} when disabled or not yet baselined
   */
  public double getConservativeTransientEnergyTargetJ() {
    return conservativeTransientEnergyIntegrationEnabled ? conservativeTransientEnergyTargetJ : Double.NaN;
  }

  /**
   * Enables observational energy accounting for the exact concrete two-outlet separator algorithm.
   *
   * @param enabled true to begin a new epoch, false to discard tracking state
   * @throws UnsupportedOperationException if enabling an uninstrumented runtime subclass
   */
  public void setTransientEnergyBalanceTrackingEnabled(boolean enabled) {
    if (enabled && getClass() != Separator.class) {
      throw new UnsupportedOperationException("Transient energy tracking supports exact Separator only; "
          + getClass().getName() + " has no independently instrumented energy contract");
    }
    if (!enabled) {
      transientEnergyBalanceTracker = null;
    } else if (transientEnergyBalanceTracker == null) {
      transientEnergyBalanceTracker = new SeparatorTransientEnergyBalanceTracker(++transientEnergyBalanceEpoch);
    }
  }

  /**
   * Indicates whether transient energy balance tracking is enabled.
   *
   * @return true when the opt-in tracker is enabled
   */
  public boolean isTransientEnergyBalanceTrackingEnabled() {
    return transientEnergyBalanceTracker != null;
  }

  /** Clears the enabled tracker and begins a new epoch, lazily baselined at its first accepted update. */
  public void resetTransientEnergyBalanceTracking() {
    if (transientEnergyBalanceTracker != null) {
      transientEnergyBalanceTracker = new SeparatorTransientEnergyBalanceTracker(++transientEnergyBalanceEpoch);
    }
  }

  /**
   * Returns the latest transient energy balance report.
   *
   * @return immutable current-coverage report, or null when disabled or no measured update has been accepted
   */
  public SeparatorTransientEnergyBalanceReport getLastTransientEnergyBalanceReport() {
    return transientEnergyBalanceTracker == null ? null : transientEnergyBalanceTracker.report();
  }

  /**
   * Returns the transient energy balance tracking status.
   *
   * @return explicit availability and complete-window coverage of this diagnostic
   */
  public TrackingStatus getTransientEnergyBalanceTrackingStatus() {
    if (getClass() != Separator.class) {
      return TrackingStatus.UNSUPPORTED;
    }
    return transientEnergyBalanceTracker == null ? TrackingStatus.DISABLED : transientEnergyBalanceTracker.status();
  }

  /**
   * Returns the first transient energy balance coverage issue.
   *
   * @return first bounded coverage issue, including gaps before a first report exists
   */
  public CoverageIssue getTransientEnergyBalanceCoverageIssue() {
    return transientEnergyBalanceTracker == null ? CoverageIssue.NONE : transientEnergyBalanceTracker.coverageIssue;
  }

  /**
   * Applies an explicit maximum-relative-cumulative-energy policy without assigning process or safety qualification.
   *
   * @param maximumRelativeResidual finite nonnegative caller limit
   * @return disabled, unsupported, not started, incomplete, pass, or fail
   */
  public EnergyVerdict assessTransientEnergyBalance(double maximumRelativeResidual) {
    SeparatorTransientEnergyBalanceReport.requireValidPolicy(maximumRelativeResidual);
    TrackingStatus status = getTransientEnergyBalanceTrackingStatus();
    if (status == TrackingStatus.UNSUPPORTED) {
      return EnergyVerdict.UNSUPPORTED;
    }
    if (status == TrackingStatus.DISABLED) {
      return EnergyVerdict.DISABLED;
    }
    if (status == TrackingStatus.INCOMPLETE) {
      return EnergyVerdict.INCOMPLETE;
    }
    if (status == TrackingStatus.NOT_STARTED) {
      return EnergyVerdict.NOT_STARTED;
    }
    return transientEnergyBalanceTracker.report().assess(maximumRelativeResidual);
  }

  /** Relative volume residual accepted for a transient VU state. */
  protected static final double TRANSIENT_VU_VOLUME_TOLERANCE = 1.0e-3;

  /**
   * Fraction of the gas-cap inventory time constant (gas mass divided by the largest boundary mass flow) used as the
   * largest explicit transient step. See {@link #getMaxStableTransientTimeStep()}. Measured on the controlled separator
   * of GitHub discussion 1574 (2026-11-14): 0.4 is stable for the open-loop vessel but let the pressure loop drift to
   * 4.2 bara against a 5.0 bara reference after 2000 s; 0.1 matched the 1 s reference within 0.01 bara at 2.7 times its
   * speed.
   */
  protected static final double TRANSIENT_STABILITY_FACTOR = 0.1;
  /** Relative internal-energy residual accepted for a transient VU state. */
  protected static final double TRANSIENT_VU_ENERGY_TOLERANCE = 1.0e-3;
  /** Maximum same-target VU attempts used to meet an explicit conservative energy policy. */
  protected static final int CONSERVATIVE_TRANSIENT_VU_MAX_ATTEMPTS = 2;
  /** Fraction of the equipment energy limit required from each explicit-tolerance VU retry. */
  protected static final double CONSERVATIVE_TRANSIENT_VU_SOLVER_MARGIN = 0.1;

  // Heat input capabilities
  /** Whether heat input is specified. */
  private boolean setHeatInput = false;
  /** Specified heat input in watts. */
  private double heatInput = 0.0; // W (watts)
  /** Unit used for the heat input specification. */
  private String heatInputUnit = "W";

  // Design capacity parameters
  /**
   * Default design gas load factor (K-factor) [m/s]. Used to detect user overrides.
   */
  private static final double DEFAULT_DESIGN_GAS_LOAD_FACTOR = 0.11;
  /**
   * Default liquid density [kg/m3] used for the Souders-Brown gas-load factor when the vessel is dry (single phase) or
   * when the second phase is gas-like and would otherwise collapse the denominator.
   */
  private static final double DEFAULT_LIQUID_DENSITY = 1000.0;
  /**
   * Minimum liquid-minus-gas density difference [kg/m3] required for a meaningful Souders-Brown gas-load factor. Below
   * this the second phase is treated as gas-like (near-dry) and {@link #DEFAULT_LIQUID_DENSITY} is used to avoid a
   * divide-by-near-zero that returns a nonsensically large K.
   */
  private static final double MIN_LIQUID_GAS_DENSITY_DIFFERENCE = 10.0;
  /**
   * Liquid density [kg/m3] used by the gas-load factor when the vessel is dry. NaN means
   * {@link #DEFAULT_LIQUID_DENSITY}.
   */
  private double dryLiquidDensity = Double.NaN;
  /** Design gas load factor (K-factor) from mechanical design [m/s]. */
  private double designGasLoadFactor = DEFAULT_DESIGN_GAS_LOAD_FACTOR;
  /** Liquid level fraction (Fg) from mechanical design. */
  private double designLiquidLevelFraction = 0.8;
  /** True once {@link #setOrientation(String)} has been called explicitly by the user. */
  private boolean orientationExplicitlySet = false;
  /** One-shot guard so the horizontal-orientation gas-load warning is logged at most once per instance. */
  private transient boolean gasLoadOrientationWarned = false;
  /** Maximum gas volumetric flow rate from design [m3/s]. */
  private double maxDesignGasFlowRate = Double.MAX_VALUE;

  // Separator internals parameters
  /** Weir height in meters — liquid spills over the weir to the outlet. */
  private double weirHeight = 0.0;
  /** Weir length (crest length) in meters across the separator. */
  private double weirLength = 0.0;
  /** Boot (sump) volume in m3 for water/heavy liquid collection. */
  private double bootVolume = 0.0;
  /** Mist eliminator pressure drop coefficient (dP = coeff * rho * v^2 / 2). */
  private double mistEliminatorDpCoeff = 0.0;
  /** Mist eliminator thickness in meters. */
  private double mistEliminatorThickness = 0.0;
  /** Whether to enforce capacity limits during simulation. */
  private boolean enforceCapacityLimits = false;

  /** Capacity constraints map for this separator. */
  private Map<String, CapacityConstraint> capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();

  /**
   * Optional detailed performance calculator using droplet size distributions and grade efficiency curves. When
   * enabled, this replaces the simple entrainment fractions with physics-based calculations. Marked transient because
   * it is not serializable by default.
   */
  private transient SeparatorPerformanceCalculator performanceCalculator;

  /**
   * Phase flows and properties of the last steady-state flash, read before the carry-over was moved between the phases.
   * Only used while it belongs to the current {@code thermoSystem2}.
   */
  private transient SeparatorPhaseState flashedPhaseState;

  /**
   * Internal diameter that was given to the model [m], or NaN. The operating diameter itself is stored in the
   * mechanical design, which a sizing calculation overwrites. Keeping the given value here shows whether the operating
   * value is still the given one, whichever sizing route was used in between.
   */
  private double specifiedInternalDiameter = Double.NaN;

  /** Tangent length that was given to the model [m], or NaN. */
  private double specifiedSeparatorLength = Double.NaN;

  /** Id of the selected entrainment model; null means the default applies. */
  private String entrainmentProviderId = null;

  /**
   * Whether to use the detailed performance calculator for entrainment computation. When false (default), the simple
   * entrainment fraction model is used.
   */
  private boolean useDetailedEntrainmentCalculation = false;

  /**
   * Constructor for Separator.
   *
   * @param name Name of separator
   */
  public Separator(String name) {
    super(name);
    initMechanicalDesign();
    // Set backward-compatible geometry defaults on MechanicalDesign (single source
    // of truth)
    separatorMechanicalDesign.setInnerDiameter(1.0);
    separatorMechanicalDesign.setTantanLength(5.0);
    liquidLevel = 0.5 * getInternalDiameter();
    liquidVolume = calcLiquidVolume();
    enforceHeadspace();
    setCalculateSteadyState(true);
    initElectricalDesign();
    initInstrumentDesign();
    initializeCapacityConstraints();
  }

  /**
   * Constructor for Separator.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Separator(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
    numberOfInputStreams = 1;
  }

  /** {@inheritDoc} */
  @Override
  public SeparatorMechanicalDesign getMechanicalDesign() {
    return separatorMechanicalDesign;
  }

  /**
   * Creates the mechanical design backing both the reported and the operating geometry.
   *
   * @return mechanical design for this vessel
   */
  protected SeparatorMechanicalDesign createMechanicalDesign() {
    return new SeparatorMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    // Preserve existing geometry when re-initializing
    double prevDiameter = getInternalDiameter();
    double prevLength = getSeparatorLength();
    separatorMechanicalDesign = createMechanicalDesign();
    if (prevDiameter > 0) {
      separatorMechanicalDesign.setInnerDiameter(prevDiameter);
    }
    if (prevLength > 0) {
      separatorMechanicalDesign.setTantanLength(prevLength);
    }
  }

  /** {@inheritDoc} */
  @Override
  public SeparatorElectricalDesign getElectricalDesign() {
    return electricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    electricalDesign = new SeparatorElectricalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public SeparatorInstrumentDesign getInstrumentDesign() {
    return instrumentDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initInstrumentDesign() {
    instrumentDesign = new SeparatorInstrumentDesign(this);
  }

  /**
   * Connects an inlet to the inlet mixer. Subsequent connections retain the existing product stream objects.
   *
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public synchronized void setInletStream(StreamInterface inletStream) {
    inletStreamMixer.addStream(inletStream);
    numberOfInputStreams = inletStreamMixer.getNumberOfInputStreams();
    invalidateRunCache();
    if (gasOutStream != null && liquidOutStream != null) {
      return;
    }
    thermoSystem = inletStream.getThermoSystem().clone();
    if (thermoSystem.getTotalNumberOfMoles() == 0.0) {
      // Phase extraction initializes an empty phase and can manufacture a numerical
      // inventory or NaN CPA state. Empty topology connections need no phase flash.
      gasSystem = thermoSystem.clone();
      liquidSystem = thermoSystem.clone();
      gasOutStream = new Stream("gasOutStream", gasSystem);
      liquidOutStream = new Stream("liquidOutStream", liquidSystem);
      return;
    }
    gasSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[0]);
    gasOutStream = new Stream("gasOutStream", gasSystem);

    thermoSystem = inletStream.getThermoSystem().clone();
    liquidSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[1]);
    liquidOutStream = new Stream("liquidOutStream", liquidSystem);
  }

  /**
   * Reconnects the separate port fields used by older serialized scrubbers to the separator.
   *
   * @param inlet saved scrubber inlet
   * @param gas saved gas product
   * @param liquid saved liquid product
   */
  synchronized void restoreScrubberPorts(StreamInterface inlet, StreamInterface gas, StreamInterface liquid) {
    if (inletStreamMixer.getNumberOfInputStreams() == 0 && inlet != null) {
      inletStreamMixer.addStream(inlet);
      numberOfInputStreams = 1;
      gasOutStream = gas;
      liquidOutStream = liquid;
      invalidateRunCache();
    }
  }

  /**
   * addStream.
   *
   * @param newStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public synchronized void addStream(StreamInterface newStream) {
    if (numberOfInputStreams == 0) {
      setInletStream(newStream);
      numberOfInputStreams = 1;
    } else {
      inletStreamMixer.addStream(newStream);
      numberOfInputStreams = inletStreamMixer.getNumberOfInputStreams();
      invalidateRunCache();
    }
  }

  /**
   * Getter for the field <code>liquidOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getLiquidOutStream() {
    ensureOutputStreamsInitialized();
    if (liquidOutStream.getFluid().getClass().getName().equals("neqsim.thermo.system.SystemSoreideWhitson")) {
      if (!liquidOutStream.getFluid().hasPhaseType("aqueous")) {
        ((SystemSoreideWhitson) liquidOutStream.getFluid()).setSalinity(0.0, "mole/sec");
      }
    }
    return liquidOutStream;
  }

  /**
   * Getter for the field <code>gasOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getGasOutStream() {
    ensureOutputStreamsInitialized();
    if (gasOutStream.getFluid().getClass().getName().equals("neqsim.thermo.system.SystemSoreideWhitson")) {
      // if the fluid is a soreide whitson system, we need to clone it to avoid
      // problems with the thermo system
      ((SystemSoreideWhitson) gasOutStream.getFluid()).setSalinity(0.0, "mole/sec");
    }
    return gasOutStream;
  }

  /**
   * getGas.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getGas() {
    return getGasOutStream();
  }

  /**
   * getLiquid.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getLiquid() {
    return getLiquidOutStream();
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return inletStreamMixer.getInletStreams();
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>(2);
    if (gasOutStream != null) {
      outlets.add(gasOutStream);
    }
    if (liquidOutStream != null) {
      outlets.add(liquidOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    if (gasOutStream != null) {
      state.put("gas flow", ProcessEquipmentInterface.createStateEntry(gasOutStream.getFlowRate(flowUnit), flowUnit));
    }
    if (liquidOutStream != null) {
      state.put("liquid flow",
          ProcessEquipmentInterface.createStateEntry(liquidOutStream.getFlowRate(flowUnit), flowUnit));
    }
    if (gasOutStream != null) {
      state.put("pressure",
          ProcessEquipmentInterface.createStateEntry(gasOutStream.getPressure(pressureUnit), pressureUnit));
      state.put("temperature",
          ProcessEquipmentInterface.createStateEntry(gasOutStream.getTemperature(temperatureUnit), temperatureUnit));
    }
    return state;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /**
   * Sets a simple entrainment (carry-over) fraction describing imperfect phase separation, i.e. the separation
   * efficiency of the vessel. A fraction of the {@code phaseFrom} phase is carried over into the {@code phaseTo} phase
   * when the separator is run, instead of leaving in its own product stream. Calling this method repeatedly with
   * different phase pairs accumulates independent entrainment paths; the fractions are applied during {@link #run()}.
   *
   * <p>
   * The meaning of {@code val} depends on {@code specifiedStream}:
   * </p>
   * <ul>
   * <li><b>"feed"</b> — {@code val} is the fraction of the {@code phaseFrom} phase <i>in the feed</i> that is carried
   * over to {@code phaseTo} (e.g. {@code val = 0.01} carries 1&nbsp;% of the inlet phase over).</li>
   * <li><b>"product"</b> — {@code val} is the carry-over expressed relative to the receiving (<i>product</i>)
   * {@code phaseTo} stream (e.g. {@code val = 0.01} means the carried-over amount equals 1&nbsp;% of the
   * {@code phaseTo} product). The transferred amount is clamped to what is available in the {@code phaseFrom} phase:
   * {@code val <= 0} transfers nothing and {@code val >= 1} transfers the entire {@code phaseFrom} phase.</li>
   * </ul>
   *
   * <p>
   * The base {@link Separator} (two-phase) supports the entrainment directions {@code oil&rarr;gas},
   * {@code aqueous&rarr;gas} and {@code gas&rarr;liquid}. For full three-phase carry-over in all six directions use
   * {@link ThreePhaseSeparator}. Phase pairs that are not supported are silently ignored.
   * </p>
   *
   * @param val the entrainment fraction (typically in the range {@code 0.0}–{@code 1.0}); interpreted against the feed
   * or the product stream according to {@code specifiedStream}
   * @param specType the basis used to quantify {@code val}: {@code "mole"}, {@code "mass"} or {@code "volume"}
   * @param specifiedStream the reference stream for {@code val}: {@code "feed"} or {@code "product"}
   * @param phaseFrom the phase the entrained material originates from: {@code "gas"}, {@code "oil"}, {@code "aqueous"}
   * (or {@code "liquid"})
   * @param phaseTo the phase the entrained material is carried over into: {@code "gas"}, {@code "oil"},
   * {@code "aqueous"} (or {@code "liquid"})
   */
  public void setEntrainment(double val, String specType, String specifiedStream, String phaseFrom, String phaseTo) {
    this.specifiedStream = specifiedStream;
    if (phaseFrom.equals("oil") && phaseTo.equals("gas")) {
      oilInGas = val;
      oilInGasSpec = specType;
    }
    if (phaseFrom.equals("aqueous") && phaseTo.equals("gas")) {
      waterInGas = val;
      waterInGasSpec = specType;
    }
    if (phaseFrom.equals("gas") && phaseTo.equals("liquid")) {
      gasInLiquid = val;
      gasInLiquidSpec = specType;
    }
  }

  /**
   * Runs the detailed performance calculator against the current flashed thermodynamic system and vessel geometry
   * <b>without</b> mutating the separator entrainment fractions. This provides a read-only physics evaluation used by
   * the mechanical-design efficiency report; the entrainment applied during {@link #run()} is unaffected.
   *
   * <p>
   * The most recently flashed system ({@code thermoSystem2}) is used when available, otherwise the vessel inventory
   * system is used. When no thermodynamic system is available the calculator is returned unchanged.
   * </p>
   *
   * <p>
   * Gas velocity, inlet nozzle velocity and residence times use the actual gas, oil and water volume flows of that
   * flashed system. When the carry-over of the last {@code run()} was calculated, the flows from before the carry-over
   * was moved are used, so a call right after {@code run()} repeats the numbers of the run.
   * </p>
   *
   * @return the performance calculator populated with the latest results
   */
  public SeparatorPerformanceCalculator computeSeparationPerformance() {
    SeparatorPerformanceCalculator calc = getPerformanceCalculator();
    SystemInterface sys = (thermoSystem2 != null) ? thermoSystem2 : thermoSystem;
    if (sys == null) {
      return calc;
    }
    SeparatorPhaseState state = flashedPhaseState;
    if (state == null || !state.isReadFrom(sys)) {
      state = new SeparatorPhaseState(sys);
    }
    evaluatePerformance(calc, state, state.gas.volumeFlow, state.oil.volumeFlow, state.water.volumeFlow,
        gasAreaForRating());
    return calc;
  }

  /**
   * Runs the performance calculator with one consistent set of phase properties and actual volume flows.
   *
   * @param calc calculator to run
   * @param state phase densities and viscosities
   * @param gasVolumeFlow actual gas flow through the vessel [m3/s]
   * @param oilVolumeFlow actual oil flow through the vessel [m3/s]
   * @param waterVolumeFlow actual water flow through the vessel [m3/s]
   * @param gasArea cross-section available for the gas [m2]
   */
  private void evaluatePerformance(SeparatorPerformanceCalculator calc, SeparatorPhaseState state, double gasVolumeFlow,
      double oilVolumeFlow, double waterVolumeFlow, double gasArea) {
    double gasVelocity = gasArea > 1e-10 ? gasVolumeFlow / gasArea : 0.0;
    double liquidVolumeFlow = oilVolumeFlow + waterVolumeFlow;
    if (liquidVolumeFlow > 1e-30) {
      calc.setOilVolumeFraction(oilVolumeFlow / liquidVolumeFlow);
    }
    calc.setActualVolumeFlows(gasVolumeFlow, oilVolumeFlow, waterVolumeFlow);
    // getLiquidLevel() is a fraction of the diameter (horizontal) or of the length (vertical), as the calculator needs.
    double liquidLevelFraction = Math.max(0.0, Math.min(1.0, getLiquidLevel()));
    calc.calculate(state.gas.density, state.oil.density, state.water.density, state.gas.viscosity, state.oil.viscosity,
        state.water.viscosity, gasVelocity, getInternalDiameter(), getSeparatorLength(), orientation,
        liquidLevelFraction);
  }

  /**
   * Reads the phase flows of the state that was just flashed and runs the performance calculator with them. Must be
   * called before the carry-over is moved between the phases.
   *
   * @return the performance calculator with new results
   */
  SeparatorPerformanceCalculator evaluateFlashedPerformance() {
    flashedPhaseState = new SeparatorPhaseState(thermoSystem2);
    return computeSeparationPerformance();
  }

  /**
   * Runs the performance calculator for the live vessel during a dynamic run.
   *
   * <p>
   * {@code thermoSystem} is then the vessel inventory. It gives the phase properties, but its amounts are a hold-up and
   * not a flow. The gas flow is therefore the gas outlet flow of the previous time step. The total liquid flow is that
   * of the feed, which is also known while a level controller keeps the liquid outlet closed. It is split between oil
   * and water as the liquid in the vessel, because that decides the height of the two layers.
   * </p>
   *
   * @return the performance calculator with new results
   */
  SeparatorPerformanceCalculator evaluateTransientPerformance() {
    SeparatorPerformanceCalculator calc = getPerformanceCalculator();
    SeparatorPhaseState inventory = new SeparatorPhaseState(thermoSystem);
    SeparatorPhaseState feed = new SeparatorPhaseState(inletStreamMixer.getOutletStream().getFluid());
    double gasVolumeFlow = 0.0;
    if (inventory.gas.density > 0.0 && gasOutStream != null) {
      double outletFlow = gasOutStream.getFluid().getFlowRate("m3/sec");
      gasVolumeFlow = Double.isFinite(outletFlow) ? Math.max(0.0, outletFlow) : 0.0;
    }
    double gasArea = "horizontal".equals(orientation) ? getSepCrossArea() - liquidArea(liquidLevel) : getSepCrossArea();
    double liquidVolumeFlow = feed.oil.volumeFlow + feed.water.volumeFlow;
    double liquidHoldUp = inventory.oil.volumeFlow + inventory.water.volumeFlow;
    double oilShare = liquidHoldUp > 0.0 ? inventory.oil.volumeFlow / liquidHoldUp : 0.0;
    evaluatePerformance(calc, inventory, gasVolumeFlow, liquidVolumeFlow * oilShare,
        liquidVolumeFlow * (1.0 - oilShare), gasArea);
    return calc;
  }

  /**
   * Updates the entrainment fractions from the detailed performance calculator. Called during {@code run()} when
   * detailed entrainment calculation is enabled. Extracts fluid properties from the flashed thermodynamic system and
   * runs the performance calculator.
   */
  protected void updateEntrainmentFromPerformanceCalculator() {
    evaluateFlashedPerformance();
    applyCalculatedEntrainment();
  }

  /** Copies the calculated carry-over to the entrainment fractions, as volume fractions. */
  private void applyCalculatedEntrainment() {
    if (performanceCalculator.getOilInGasFraction() > 0) {
      oilInGas = performanceCalculator.getOilInGasFraction();
      oilInGasSpec = "volume";
    }
    if (performanceCalculator.getWaterInGasFraction() > 0) {
      waterInGas = performanceCalculator.getWaterInGasFraction();
      waterInGasSpec = "volume";
    }
    if (performanceCalculator.getGasInOilFraction() > 0) {
      gasInLiquid = performanceCalculator.getGasInOilFraction();
      gasInLiquidSpec = "volume";
    }
  }

  /**
   * Runs a transient VU flash and rejects any returned iterate that does not satisfy the caller-owned vessel contract.
   *
   * <p>
   * Pure-component VU implementations do not expose a convergence flag, so every operation is checked independently
   * against the specified volume and internal energy. The optimized multicomponent operation must additionally report
   * convergence. This prevents its documented last rejected iterate from becoming published separator state.
   * </p>
   *
   * @param specifiedVolumeM3 vessel volume in m3
   * @param specifiedEnergyJ target internal energy in J
   * @param warmStartInitialization whether the initialization TP flash may reuse current K-values
   */
  protected final void runAcceptedTransientVUFlash(double specifiedVolumeM3, double specifiedEnergyJ,
      boolean warmStartInitialization) {
    double relativeTolerance = conservativeTransientEnergyTolerance;
    boolean refineEnergy = conservativeTransientEnergyIntegrationEnabled && relativeTolerance > 0.0;
    double limitJ = relativeTolerance * conservativeTransientEnergyScaleJ;
    SystemInterface flashSeed = thermoSystem.clone();
    for (int attempt = 0; attempt < CONSERVATIVE_TRANSIENT_VU_MAX_ATTEMPTS; attempt++) {
      if (attempt > 0) {
        thermoSystem = flashSeed.clone();
      }
      ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
      if (refineEnergy) {
        // Request the configured accuracy on the first solve. Reserve the stricter margin for a retry.
        double margin = attempt == 0 ? 1.0 : CONSERVATIVE_TRANSIENT_VU_SOLVER_MARGIN;
        double solverEnergyTolerance = Math.min(TRANSIENT_VU_ENERGY_TOLERANCE,
            margin * limitJ / Math.max(Math.abs(specifiedEnergyJ), 1.0));
        thermoOps.VUflash(specifiedVolumeM3, specifiedEnergyJ, "m3", "J", warmStartInitialization,
            solverEnergyTolerance);
      } else {
        thermoOps.VUflash(specifiedVolumeM3, specifiedEnergyJ, "m3", "J", warmStartInitialization);
      }
      thermoSystem.init(2);
      double actualVolumeM3 = thermoSystem.getVolume("m3");
      double actualEnergyJ = thermoSystem.getInternalEnergy();
      validateTransientVuState(thermoOps, specifiedVolumeM3, specifiedEnergyJ, actualVolumeM3, actualEnergyJ);
      double signedDefectJ = actualEnergyJ - specifiedEnergyJ;
      double defectJ = Math.abs(signedDefectJ);
      if (!refineEnergy || defectJ <= limitJ) {
        if (transientEnergyBalanceTracker != null) {
          transientEnergyBalanceTracker.recordAcceptedVu(specifiedVolumeM3, actualEnergyJ, actualVolumeM3);
        }
        return;
      }
      if (attempt + 1 == CONSERVATIVE_TRANSIENT_VU_MAX_ATTEMPTS) {
        throw new IllegalStateException("Separator " + getName() + " exceeded its conservative VU energy limit: "
            + defectJ + " J > " + limitJ + " J after " + CONSERVATIVE_TRANSIENT_VU_MAX_ATTEMPTS + " attempts");
      }
    }
  }

  /**
   * Checks the native convergence flag and the actual physical state before recording or refining a VU result.
   *
   * @param thermoOps evaluated flash operation
   * @param specifiedVolumeM3 specified volume, m3
   * @param specifiedEnergyJ specified internal energy, J
   * @param actualVolumeM3 actual volume, m3
   * @param actualEnergyJ actual internal energy, J
   */
  private void validateTransientVuState(ThermodynamicOperations thermoOps, double specifiedVolumeM3,
      double specifiedEnergyJ, double actualVolumeM3, double actualEnergyJ) {
    double volumeResidual = relativeResidual(actualVolumeM3, specifiedVolumeM3);
    double energyResidual = relativeResidual(actualEnergyJ, specifiedEnergyJ);
    OperationInterface operation = thermoOps.getOperation();
    boolean operationConverged = !(operation instanceof OptimizedVUflash)
        || ((OptimizedVUflash) operation).isLastRunConverged();
    boolean finiteState = Double.isFinite(thermoSystem.getPressure()) && thermoSystem.getPressure() > 0.0
        && Double.isFinite(thermoSystem.getTemperature()) && thermoSystem.getTemperature() > 0.0
        && Double.isFinite(actualVolumeM3) && Double.isFinite(actualEnergyJ);

    if (!finiteState || !operationConverged || volumeResidual > TRANSIENT_VU_VOLUME_TOLERANCE
        || energyResidual > TRANSIENT_VU_ENERGY_TOLERANCE) {
      throw new IllegalStateException(String.format(java.util.Locale.ROOT,
          "Separator '%s' rejected transient VU state: operation=%s, converged=%s, volumeResidual=%.12g,"
              + " energyResidual=%.12g, volumeTolerance=%.12g, energyTolerance=%.12g",
          getName(), operation == null ? "unknown" : operation.getClass().getSimpleName(), operationConverged,
          volumeResidual, energyResidual, TRANSIENT_VU_VOLUME_TOLERANCE, TRANSIENT_VU_ENERGY_TOLERANCE)
          + (thermoSystem.hasPhaseType("gas")
              ? ". The vessel inventory is usually non-physical after a too-large explicit step: reduce the time"
                  + " step or keep ProcessSystem automatic transient sub-stepping enabled (largest stable step for"
                  + " this separator is about "
                  + String.format(java.util.Locale.ROOT, "%.3g", getMaxStableTransientTimeStep()) + " s)."
              : ". The vessel has no gas cap left, i.e. it is liquid-full: more liquid has entered than has left."
                  + " Liquid overfill and carry-over into the gas outlet are not modelled. Check that the level"
                  + " control can make the liquid outflow exceed the inflow (setpoint below the maximum level,"
                  + " inlet valve minimum opening, liquid outlet capacity)."));
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The separator inventory is integrated explicitly while the inlet and outlet valve flows are evaluated at the
   * pressure of the previous step. When the boundary mass flow is large compared with the gas-cap inventory, a long
   * step overshoots the pressure (it can rise above the upstream pressure) and the next VU flash has no physical
   * solution. The estimate is {@link #TRANSIENT_STABILITY_FACTOR} times the gas-cap time constant: gas mass (gas
   * density times gas-cap volume) divided by the larger of the inlet and the total outlet mass flow. It is valid both
   * before and after the transient inventory is initialized. Steady-state separators, liquid-full vessels and vessels
   * without flow return positive infinity.
   * </p>
   */
  @Override
  public double getMaxStableTransientTimeStep() {
    if (getCalculateSteadyState() || thermoSystem == null || gasOutStream == null || inletStreamMixer == null
        || !thermoSystem.hasPhaseType("gas")) {
      return Double.POSITIVE_INFINITY;
    }
    try {
      double gasVolumeM3 = getSeparatorVolume() - calcLiquidVolume();
      double gasMassKg = thermoSystem.getPhase("gas").getDensity("kg/m3") * gasVolumeM3;
      double inletKgPerSec = inletStreamMixer.getOutletStream().getFlowRate("kg/sec");
      double outletKgPerSec = gasOutStream.getFlowRate("kg/sec");
      if (liquidOutStream != null && liquidOutStream.getThermoSystem() != null
          && liquidOutStream.getThermoSystem().getTotalNumberOfMoles() > 0.0) {
        outletKgPerSec += liquidOutStream.getFlowRate("kg/sec");
      }
      if (returnGasSource != null) {
        outletKgPerSec += returnGasSource.getReturnGasRate();
      }
      double boundaryKgPerSec = Math.max(inletKgPerSec, outletKgPerSec);
      if (!(gasMassKg > 0.0) || !(boundaryKgPerSec > 1.0e-12)) {
        return Double.POSITIVE_INFINITY;
      }
      double stableStep = TRANSIENT_STABILITY_FACTOR * gasMassKg / boundaryKgPerSec;
      return Double.isFinite(stableStep) && stableStep > 0.0 ? stableStep : Double.POSITIVE_INFINITY;
    } catch (RuntimeException ex) {
      logger.debug("Could not estimate stable transient step for separator " + getName() + ": " + ex.getMessage());
      return Double.POSITIVE_INFINITY;
    }
  }

  /**
   * Calculates a scale-safe relative residual.
   *
   * @param actual returned value
   * @param specified specified value
   * @return absolute residual divided by the larger of the specified magnitude and one
   */
  private static double relativeResidual(double actual, double specified) {
    if (!Double.isFinite(actual) || !Double.isFinite(specified)) {
      return Double.POSITIVE_INFINITY;
    }
    return Math.abs(actual - specified) / Math.max(Math.abs(specified), 1.0);
  }

  /**
   * Captures separator-owned state before one transient step.
   *
   * @return snapshot of separator-owned transient state
   */
  protected TransientState captureTransientStepState() {
    return new TransientState(this);
  }

  /**
   * Restores separator-owned state after a rejected transient step.
   *
   * @param snapshot state captured before the step
   */
  protected void restoreTransientStepState(TransientState snapshot) {
    Objects.requireNonNull(snapshot, "separator transient snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another separator");
    }
    restoreBaseTransientState(snapshot.baseState);
    thermoSystem = cloneSystem(snapshot.thermoSystem);
    gasSystem = cloneSystem(snapshot.gasSystem);
    waterSystem = cloneSystem(snapshot.waterSystem);
    liquidSystem = cloneSystem(snapshot.liquidSystem);
    thermoSystemCloned = cloneSystem(snapshot.thermoSystemCloned);
    thermoSystem2 = cloneSystem(snapshot.thermoSystem2);
    restoreStreamState(gasOutStream, snapshot.gasOutState);
    restoreStreamState(liquidOutStream, snapshot.liquidOutState);
    inletStreamMixer.restoreTransientState(snapshot.mixerState);
    isInitTransient = snapshot.initTransient;
    liquidLevel = snapshot.liquidLevel;
    operatingLevelSpecified = snapshot.operatingLevelSpecified;
    liquidVolume = snapshot.liquidVolume;
    gasVolume = snapshot.gasVolume;
    lastEnthalpy = snapshot.lastEnthalpy;
    lastFlowRate = snapshot.lastFlowRate;
    lastPressure = snapshot.lastPressure;
    lastPressureDrop = snapshot.lastPressureDrop;
    lastAqueousTracerState = snapshot.lastAqueousTracerState;
    lastAqueousTracerBalance = snapshot.lastAqueousTracerBalance;
    oilInGas = snapshot.oilInGas;
    oilInGasSpec = snapshot.oilInGasSpec;
    waterInGas = snapshot.waterInGas;
    waterInGasSpec = snapshot.waterInGasSpec;
    gasInLiquid = snapshot.gasInLiquid;
    gasInLiquidSpec = snapshot.gasInLiquidSpec;
    transientEnergyBalanceEpoch = snapshot.energyBalanceEpoch;
    transientEnergyBalanceTracker = snapshot.energyBalanceTracker == null ? null : snapshot.energyBalanceTracker.copy();
    conservativeTransientEnergyIntegrationEnabled = snapshot.conservativeEnergyIntegrationEnabled;
    conservativeTransientEnergyTargetJ = snapshot.conservativeEnergyTargetJ;
    transientOwedMoles = snapshot.owedMoles == null ? null : snapshot.owedMoles.clone();
    transientLedgerMass = snapshot.ledgerMass;
    returnGasLedger = snapshot.returnGasLedger;
    conservativeTransientEnergyScaleJ = snapshot.conservativeEnergyScaleJ;
    conservativeTransientEnergyTolerance = snapshot.conservativeEnergyTolerance;
  }

  /**
   * Clones a nullable thermodynamic system.
   *
   * @param system system to clone
   * @return independent clone, or null
   */
  private static SystemInterface cloneSystem(SystemInterface system) {
    return system == null ? null : system.clone();
  }

  /**
   * Captures a concrete separator-owned stream.
   *
   * @param stream stream to capture
   * @return immutable stream checkpoint
   */
  protected static Stream.TransientState captureStreamState(StreamInterface stream) {
    if (!(stream instanceof Stream) || stream.getClass() != Stream.class) {
      throw new IllegalStateException("Separator outlet must be a concrete local Stream");
    }
    return ((Stream) stream).captureTransientState();
  }

  /**
   * Restores a separator-owned stream without replacing the stream object.
   *
   * @param stream stream to restore
   * @param snapshot captured stream state
   */
  protected static void restoreStreamState(StreamInterface stream, Stream.TransientState snapshot) {
    if (!(stream instanceof Stream) || stream.getClass() != Stream.class) {
      throw new IllegalStateException("Separator outlet topology changed during a rejected transient step");
    }
    ((Stream) stream).restoreTransientState(snapshot);
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:separator:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Separator.class && getClass() != ThreePhaseSeparator.class) {
      return "separator subclass " + getClass().getName()
          + " must extend the snapshot for subclass-owned mutable state";
    }
    String baseIssue = getBaseTransientStateCoverageIssue();
    if (baseIssue != null) {
      return baseIssue;
    }
    if (thermoSystem == null) {
      return "separator has no vessel thermodynamic system to capture";
    }
    if (gasOutStream == null || liquidOutStream == null || inletStreamMixer.getOutletStream() == null) {
      return "separator outlet or inlet-mixer stream topology is incomplete";
    }
    if (gasOutStream.getClass() != Stream.class || liquidOutStream.getClass() != Stream.class) {
      return "separator outlets must be concrete local Stream instances";
    }
    String gasIssue = ((Stream) gasOutStream).getTransientStateCoverageIssue();
    if (gasIssue != null) {
      return "gas outlet: " + gasIssue;
    }
    String liquidIssue = ((Stream) liquidOutStream).getTransientStateCoverageIssue();
    if (liquidIssue != null) {
      return "liquid outlet: " + liquidIssue;
    }
    String mixerIssue = inletStreamMixer.getInternalMixerCoverageIssue();
    if (mixerIssue != null) {
      return "inlet mixer: " + mixerIssue;
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String coverageIssue = getTransientStateCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture separator '" + getName() + "': " + coverageIssue);
    }
    return captureTransientStepState();
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    restoreTransientStepState(snapshot);
  }

  /** Serializable separator-owned checkpoint for one transient step. */
  public static class TransientState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final ProcessEquipmentTransientState baseState;
    private final SystemInterface thermoSystem;
    private final SystemInterface gasSystem;
    private final SystemInterface waterSystem;
    private final SystemInterface liquidSystem;
    private final SystemInterface thermoSystemCloned;
    private final SystemInterface thermoSystem2;
    private final Stream.TransientState gasOutState;
    private final Stream.TransientState liquidOutState;
    private final Mixer.TransientState mixerState;
    private final boolean initTransient;
    private final double liquidLevel;
    private final boolean operatingLevelSpecified;
    private final double liquidVolume;
    private final double gasVolume;
    private final double lastEnthalpy;
    private final double lastFlowRate;
    private final double lastPressure;
    private final double lastPressureDrop;
    private final AqueousTracerState lastAqueousTracerState;
    private final AqueousTracerBalance lastAqueousTracerBalance;
    private final double oilInGas;
    private final String oilInGasSpec;
    private final double waterInGas;
    private final String waterInGasSpec;
    private final double gasInLiquid;
    private final String gasInLiquidSpec;
    private final long energyBalanceEpoch;
    private final SeparatorTransientEnergyBalanceTracker energyBalanceTracker;
    private final boolean conservativeEnergyIntegrationEnabled;
    private final double conservativeEnergyTargetJ;
    private final double conservativeEnergyScaleJ;
    private final double conservativeEnergyTolerance;
    private final double[] owedMoles;
    private final double ledgerMass;
    private final ReturnGasLedger returnGasLedger;

    /**
     * Creates a checkpoint.
     *
     * @param source separator to capture
     */
    protected TransientState(Separator source) {
      stateIdentity = source.getTransientStateIdentity();
      baseState = source.captureBaseTransientState();
      thermoSystem = cloneSystem(source.thermoSystem);
      gasSystem = cloneSystem(source.gasSystem);
      waterSystem = cloneSystem(source.waterSystem);
      liquidSystem = cloneSystem(source.liquidSystem);
      thermoSystemCloned = cloneSystem(source.thermoSystemCloned);
      thermoSystem2 = cloneSystem(source.thermoSystem2);
      gasOutState = captureStreamState(source.gasOutStream);
      liquidOutState = captureStreamState(source.liquidOutStream);
      mixerState = source.inletStreamMixer.captureInternalMixerState();
      initTransient = source.isInitTransient;
      liquidLevel = source.liquidLevel;
      operatingLevelSpecified = source.operatingLevelSpecified;
      liquidVolume = source.liquidVolume;
      gasVolume = source.gasVolume;
      lastEnthalpy = source.lastEnthalpy;
      lastFlowRate = source.lastFlowRate;
      lastPressure = source.lastPressure;
      lastPressureDrop = source.lastPressureDrop;
      lastAqueousTracerState = source.lastAqueousTracerState;
      lastAqueousTracerBalance = source.lastAqueousTracerBalance;
      oilInGas = source.oilInGas;
      oilInGasSpec = source.oilInGasSpec;
      waterInGas = source.waterInGas;
      waterInGasSpec = source.waterInGasSpec;
      gasInLiquid = source.gasInLiquid;
      gasInLiquidSpec = source.gasInLiquidSpec;
      energyBalanceEpoch = source.transientEnergyBalanceEpoch;
      energyBalanceTracker = source.transientEnergyBalanceTracker == null ? null
          : source.transientEnergyBalanceTracker.copy();
      conservativeEnergyIntegrationEnabled = source.conservativeTransientEnergyIntegrationEnabled;
      conservativeEnergyTargetJ = source.conservativeTransientEnergyTargetJ;
      conservativeEnergyScaleJ = source.conservativeTransientEnergyScaleJ;
      conservativeEnergyTolerance = source.conservativeTransientEnergyTolerance;
      owedMoles = source.transientOwedMoles == null ? null : source.transientOwedMoles.clone();
      ledgerMass = source.transientLedgerMass;
      returnGasLedger = source.returnGasLedger;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (!getCalculateSteadyState()) {
      requireNoTransientAqueousTracers();
    }
    resetConservativeTransientEnergyIntegration();
    if (transientEnergyBalanceTracker != null) {
      transientEnergyBalanceTracker.invalidate(CoverageIssue.STEADY_STATE_REEVALUATION, getTime());
    }
    inletStreamMixer.run(id);
    if (!inletStreamMixer.getOutletStream().getFluid().getAqueousTracerState().hasPositiveMass()
        && checkAndHandleLowFlow(inletStreamMixer.getOutletStream(), id)) {
      // Clearing both products invalidates the last successful split, even if the same feed returns.
      invalidateRunCache();
      // Propagate zero flow to both outlet products so downstream equipment also auto-bypasses.
      propagateZeroFlow(id, gasOutStream, liquidOutStream);
      AqueousTracerState zero = inletStreamMixer.getOutletStream().getFluid().getAqueousTracerState();
      gasOutStream.getFluid().setAqueousTracerState(zero);
      liquidOutStream.getFluid().setAqueousTracerState(zero);
      lastAqueousTracerState = zero;
      lastAqueousTracerBalance = null;
      return;
    }
    double enthalpy = inletStreamMixer.getOutletStream().getFluid().getEnthalpy();
    double flow = inletStreamMixer.getOutletStream().getFlowRate("kg/hr");
    double pres = inletStreamMixer.getOutletStream().getPressure();
    if (Math.abs((lastEnthalpy - enthalpy) / enthalpy) < 1e-6 && Math.abs((lastFlowRate - flow) / flow) < 1e-6
        && Math.abs((lastPressure - pres) / pres) < 1e-6 && lastPressureDrop == pressureDrop
        && sameAqueousTracerFeed()) {
      setCalculationIdentifier(id);
      return;
    }
    invalidateRunCache();
    lastAqueousTracerBalance = null;
    lastAqueousTracerState = null;
    thermoSystem2 = inletStreamMixer.getOutletStream().getThermoSystem().clone();
    thermoSystem2.setPressure(thermoSystem2.getPressure() - pressureDrop);

    // Handle heat input for steady-state operations
    if (setHeatInput && heatInput != 0.0) {
      // Add heat input to the system enthalpy
      double currentEnthalpy = thermoSystem2.getEnthalpy(); // Default unit is J
      double newEnthalpy = currentEnthalpy + heatInput; // heatInput is in watts (J/s) - for steady
      // state we add directly

      // Perform HP flash (enthalpy-pressure flash) with heat input
      ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem2);
      ops.PHflash(newEnthalpy, 0); // Second parameter is typically 0
      thermoSystem2.initProperties();
    } else if (Math.abs(pressureDrop) > 1e-6) {
      ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem2);
      ops.TPflashForModel();
      thermoSystem2.initProperties();
    }
    separateFreeMercury();
    AqueousTracerPartition tracerPartition = AqueousTracerPartition.capture(thermoSystem2);

    // If detailed entrainment model is enabled, compute entrainment from droplet
    // physics
    if (useDetailedEntrainmentCalculation && performanceCalculator != null && thermoSystem2.getNumberOfPhases() >= 2) {
      updateEntrainmentFromPerformanceCalculator();
    }

    AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, oilInGas, oilInGasSpec, specifiedStream, "oil",
        "gas");
    AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, waterInGas, waterInGasSpec, specifiedStream,
        "aqueous", "gas");
    if (thermoSystem2.hasPhaseType("liquid")) {
      AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, gasInLiquid, gasInLiquidSpec, specifiedStream,
          "gas", "liquid");
    } else if (thermoSystem2.hasPhaseType("oil") && thermoSystem2.hasPhaseType("aqueous")) {
      double oilMoles = thermoSystem2.getPhase("oil").getNumberOfMolesInPhase();
      double waterMoles = thermoSystem2.getPhase("aqueous").getNumberOfMolesInPhase();
      double totalMoles = oilMoles + waterMoles;
      if (totalMoles > 0.0) {
        double oilShare = oilMoles / totalMoles;
        double waterShare = waterMoles / totalMoles;
        AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, gasInLiquid * oilShare, gasInLiquidSpec,
            specifiedStream, "gas", "oil");
        AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, gasInLiquid * waterShare, gasInLiquidSpec,
            specifiedStream, "gas", "aqueous");
      }
    } else if (thermoSystem2.hasPhaseType("oil")) {
      AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, gasInLiquid, gasInLiquidSpec, specifiedStream,
          "gas", "oil");
    } else if (thermoSystem2.hasPhaseType("aqueous")) {
      AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, gasInLiquid, gasInLiquidSpec, specifiedStream,
          "gas", "aqueous");
    }

    if (tracerPartition != null) {
      tracerPartition.prepareProductExtraction();
    }
    if (thermoSystem2.hasPhaseType("gas")) {
      gasOutStream.setThermoSystemFromPhase(thermoSystem2, "gas");
      gasOutStream.getFluid().init(2);
    } else {
      // No gas phase - set empty system with very low flow
      SystemInterface emptyGasSystem = thermoSystem2.getEmptySystemClone();
      emptyGasSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyGasSystem.init(0);
      gasOutStream.setThermoSystem(emptyGasSystem);
    }
    boolean hasLiquid = false;
    for (int i = 0; i < thermoSystem2.getNumberOfPhases(); i++) {
      if (StateOfMatter.isLiquid(thermoSystem2.getPhase(i).getType())) {
        hasLiquid = true;
        break;
      }
    }
    if (hasLiquid) {
      liquidOutStream.setThermoSystemFromPhase(thermoSystem2, "liquid");
      liquidOutStream.getFluid().init(2);
    } else {
      // No liquid phase - set empty system with very low flow
      SystemInterface emptyLiquidSystem = thermoSystem2.getEmptySystemClone();
      emptyLiquidSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyLiquidSystem.init(0);
      liquidOutStream.setThermoSystem(emptyLiquidSystem);
    }
    if (tracerPartition != null) {
      tracerPartition.assign(gasOutStream.getFluid(), "gas");
      tracerPartition.assign(liquidOutStream.getFluid(), "liquid");
      tracerPartition.restoreSourceState();
    }
    if (thermoSystem2.hasPhaseType("gas") && thermoSystem2.getNumberOfComponents() > 1
        && (oilInGas != 0.0 || waterInGas != 0.0)) {
      gasOutStream.run(id);
    } else {
      finalizePhaseOutlet(gasOutStream, id);
    }
    // Water-bearing liquid outlets still need a stream flash to recover the expected
    // oil/aqueous split after extracting the bulk separator liquid phases. The no-rerun
    // safeguard only applies to dry hydrocarbon liquid outlets, where an unnecessary
    // outlet flash can reclassify a heavy reflux stream.
    if (hasLiquid && thermoSystem2.getNumberOfComponents() > 1
        && (gasInLiquid != 0.0 || thermoSystem2.hasPhaseType("aqueous"))) {
      liquidOutStream.run(id);
    } else {
      finalizePhaseOutlet(liquidOutStream, id);
    }
    lastAqueousTracerBalance = tracerPartition == null ? null
        : tracerPartition.snapshot(new String[] {"gas", "liquid"}, new String[] {"gas", "liquid"},
            new SystemInterface[] {gasOutStream.getFluid(), liquidOutStream.getFluid()});
    lastEnthalpy = enthalpy;
    lastFlowRate = flow;
    lastPressure = pres;
    lastPressureDrop = pressureDrop;
    lastAqueousTracerState = inletStreamMixer.getOutletStream().getFluid().getAqueousTracerState();
    if (getCalculateSteadyState()) {
      thermoSystem = thermoSystem2;
    } else {
      if (transientEnergyBalanceTracker == null) {
        initializeTransientCalculation();
      } else {
        initializeTransientCalculation(false);
      }
    }
    setCalculationIdentifier(id);
  }

  /**
   * Initialize an outlet already created from the flashed separator phases without running another stream flash.
   *
   * @param outletStream phase outlet stream
   * @param id calculation identifier
   */
  protected void finalizePhaseOutlet(StreamInterface outletStream, UUID id) {
    if (outletStream == null || outletStream.getFluid() == null) {
      return;
    }
    try {
      if (outletStream.getFluid().getNumberOfPhases() > 0) {
        // Level 3 includes the caloric derivatives computed at level 2. Calling initProperties()
        // here would repeat that EOS work on every retained phase before evaluating transport.
        outletStream.getFluid().init(3);
        outletStream.getFluid().initPhysicalProperties();
      }
    } catch (Exception e) {
      logger.error(e.getMessage(), e);
    }
    outletStream.setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display();
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return thermoSystem.getResultTable();
  }

  /**
   * Updates entrainment fractions from the performance calculator using the live vessel state. This method is used
   * during transient simulation where {@code thermoSystem} (the vessel inventory) is the post-VU-flash system, as
   * opposed to steady-state which uses {@code thermoSystem2}. The gas flow is taken from the gas outlet stream and the
   * liquid flows from the feed, never from the amounts in the vessel. The method updates {@code oilInGas},
   * {@code waterInGas}, and {@code gasInLiquid} fields in the same way as the steady-state version.
   */
  protected void updateEntrainmentForTransient() {
    evaluateTransientPerformance();
    applyCalculatedEntrainment();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (!getCalculateSteadyState()) {
      requireNoTransientAqueousTracers();
    }
    if ((transientEnergyBalanceTracker != null || conservativeTransientEnergyIntegrationEnabled)
        && (!Double.isFinite(dt) || dt <= 0.0)) {
      throw new IllegalArgumentException("Audited separator timestep must be finite and positive");
    }
    if (getCalculateSteadyState()) {
      if (transientEnergyBalanceTracker != null) {
        transientEnergyBalanceTracker.beginAttempt(dt, id, getTime());
      }
      run(id);
      increaseTime(dt);
      setCalculationIdentifier(id);
      if (transientEnergyBalanceTracker != null) {
        recordSkippedEnergyUpdate(CoverageIssue.STEADY_STATE_REEVALUATION);
      }
    } else {
      // Defensive: outlet streams must exist before any dynamic step uses them. They are normally
      // created by setInletStream(); ensureOutputStreamsInitialized() handles construction paths
      // (e.g. JSON/MCP runDynamic) that may have skipped that wiring.
      ensureOutputStreamsInitialized();
      TransientState checkpoint = captureTransientStepState();
      try {
        if (!isInitTransient) {
          initializeTransientCalculation();
        }
        if (transientEnergyBalanceTracker != null) {
          transientEnergyBalanceTracker.beginAttempt(dt, id, getTime());
        }
        inletStreamMixer.run(id);
        double returnGasRate = requestedReturnGasRate();

        // Check if separator has enough moles for calculation
        if (thermoSystem.getTotalNumberOfMoles() < 1e-10) {
          // Separator is essentially empty - just update time and return
          increaseTime(dt);
          setCalculationIdentifier(id);
          if (transientEnergyBalanceTracker != null) {
            recordSkippedEnergyUpdate(CoverageIssue.SKIPPED_EMPTY_INVENTORY);
          }
          resetConservativeTransientEnergyIntegration();
          return;
        }

        try {
          thermoSystem.init(2);
        } catch (Exception e) {
          // If init fails due to low moles, skip this step
          logger.debug("Separator init(2) failed, likely due to low moles: " + e.getMessage());
          increaseTime(dt);
          setCalculationIdentifier(id);
          if (transientEnergyBalanceTracker != null) {
            recordSkippedEnergyUpdate(CoverageIssue.SKIPPED_PROPERTY_INITIALIZATION);
          }
          resetConservativeTransientEnergyIntegration();
          return;
        }
        thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        // An open liquid outlet can carry gas from a dry vessel. Initialize its enthalpy on the same
        // basis as the energy and component balances, including a first withdrawal after zero flow.
        boolean hasliq = thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")
            || hasTransientFlow(liquidOutStream);
        try {
          if (gasOutStream.getThermoSystem().getTotalNumberOfMoles() != 0.0) {
            gasOutStream.getThermoSystem().init(2);
          }
          if (hasliq && liquidOutStream.getThermoSystem().getTotalNumberOfMoles() != 0.0) {
            liquidOutStream.getThermoSystem().init(2);
          }
        } catch (Exception e) {
          logger.error(e.getMessage());
        }
        double deliq = hasliq ? -transientBoundaryEnthalpy(liquidOutStream) : 0.0;
        double inletEnthalpyRate = transientBoundaryEnthalpy(inletStreamMixer.getOutletStream());
        double gasEnthalpyRate = transientBoundaryEnthalpy(gasOutStream);
        // Gas that went back through the inlet leaves with the composition and enthalpy of the vessel gas.
        double[] returnMolarRates = returnGasMolarRates(returnGasRate);
        double returnMolarRate = Arrays.stream(returnMolarRates).sum();
        gasEnthalpyRate += returnGasEnthalpyRate(returnMolarRate);
        double deltaEnergy = inletEnthalpyRate - gasEnthalpyRate + deliq;

        // Add external heat input (e.g., from flare radiation)
        if (setHeatInput && heatInput != 0.0) {
          deltaEnergy += heatInput; // Heat input in watts (J/s)
        }

        double beforeEnergy = thermoSystem.getInternalEnergy();
        double integrationBaseEnergy = beforeEnergy;
        if (conservativeTransientEnergyIntegrationEnabled) {
          if (!Double.isFinite(conservativeTransientEnergyTargetJ)) {
            conservativeTransientEnergyTargetJ = beforeEnergy;
          }
          if (conservativeTransientEnergyScaleJ == 0.0) {
            conservativeTransientEnergyScaleJ = Math.max(1.0, Math.abs(beforeEnergy));
          }
          integrationBaseEnergy = conservativeTransientEnergyTargetJ;
        }
        double newEnergy = integrationBaseEnergy + dt * deltaEnergy;
        if (transientEnergyBalanceTracker != null) {
          recordConsumedEnergyEquation(beforeEnergy, newEnergy, deltaEnergy, inletEnthalpyRate, gasEnthalpyRate,
              hasliq ? -deliq : 0.0, setHeatInput && heatInput != 0.0 ? heatInput : 0.0, returnMolarRate, hasliq);
        }
        recordReturnGas(returnGasRate * dt);
        thermoSystem.init(0);
        for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
          double dncomp = 0.0;
          dncomp += inletStreamMixer.getOutletStream().getThermoSystem().getComponent(i).getNumberOfmoles();
          double dniliq = 0.0;
          if (hasliq) {
            dniliq = -liquidOutStream.getThermoSystem().getComponent(i).getNumberOfmoles();
          }
          dncomp += -gasOutStream.getThermoSystem().getComponent(i).getNumberOfmoles() + dniliq - returnMolarRates[i];

          double molesChange = limitedMolesChange(i, dncomp * dt);
          thermoSystem.addComponent(i, molesChange);
        }
        updateTransientMassLedger(
            (inletStreamMixer.getOutletStream().getFlowRate("kg/sec") - gasOutStream.getFlowRate("kg/sec")
                - (hasliq ? liquidOutStream.getFlowRate("kg/sec") : 0.0) - returnGasRate) * dt);

        // Skip VU flash if system has too few moles (essentially empty separator)
        if (thermoSystem.getTotalNumberOfMoles() < 1e-10) {
          increaseTime(dt);
          setCalculationIdentifier(id);
          if (transientEnergyBalanceTracker != null) {
            recordSkippedEnergyUpdate(CoverageIssue.SKIPPED_DEPLETED_INVENTORY);
          }
          resetConservativeTransientEnergyIntegration();
          return;
        }

        // Preserve the nearby equilibrium seed only for associating fluids. Cubic EOS dynamics
        // retain the legacy cold initialization and its established trajectory.
        boolean warmStartInitialization = !neqsim.thermo.ThermodynamicModelSettings
            .isInnerFlashWarmStartSafe(thermoSystem);
        runAcceptedTransientVUFlash(gasVolume + liquidVolume, newEnergy, warmStartInitialization);
        thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

        // Update entrainment fractions from performance calculator during transient
        if (useDetailedEntrainmentCalculation && performanceCalculator != null
            && thermoSystem.getNumberOfPhases() >= 2) {
          updateEntrainmentForTransient();
        }

        // Determine whether entrainment corrections apply to outlet compositions
        boolean applyEntrainment = (oilInGas > 1e-10 || waterInGas > 1e-10 || gasInLiquid > 1e-10)
            && thermoSystem.getNumberOfPhases() >= 2;

        if (thermoSystem.getNumberOfComponents() > 1) {
          if (applyEntrainment) {
            // Clone the vessel state and redistribute moles to model imperfect separation.
            // The original thermoSystem (vessel inventory) remains unmodified.
            SystemInterface entrainedSystem = thermoSystem.clone();
            entrainedSystem.addPhaseFractionToPhase(oilInGas, oilInGasSpec, specifiedStream, "oil", "gas");
            entrainedSystem.addPhaseFractionToPhase(waterInGas, waterInGasSpec, specifiedStream, "aqueous", "gas");
            if (entrainedSystem.hasPhaseType("liquid")) {
              entrainedSystem.addPhaseFractionToPhase(gasInLiquid, gasInLiquidSpec, specifiedStream, "gas", "liquid");
            } else if (entrainedSystem.hasPhaseType("oil") && entrainedSystem.hasPhaseType("aqueous")) {
              double oilMoles = entrainedSystem.getPhase("oil").getNumberOfMolesInPhase();
              double waterMoles = entrainedSystem.getPhase("aqueous").getNumberOfMolesInPhase();
              double totalMoles = oilMoles + waterMoles;
              if (totalMoles > 0.0) {
                double oilShare = oilMoles / totalMoles;
                double waterShare = waterMoles / totalMoles;
                entrainedSystem.addPhaseFractionToPhase(gasInLiquid * oilShare, gasInLiquidSpec, specifiedStream, "gas",
                    "oil");
                entrainedSystem.addPhaseFractionToPhase(gasInLiquid * waterShare, gasInLiquidSpec, specifiedStream,
                    "gas", "aqueous");
              }
            } else if (entrainedSystem.hasPhaseType("oil")) {
              entrainedSystem.addPhaseFractionToPhase(gasInLiquid, gasInLiquidSpec, specifiedStream, "gas", "oil");
            } else if (entrainedSystem.hasPhaseType("aqueous")) {
              entrainedSystem.addPhaseFractionToPhase(gasInLiquid, gasInLiquidSpec, specifiedStream, "gas", "aqueous");
            }
            if (entrainedSystem.hasPhaseType("gas")) {
              setTransientOutletComposition(gasOutStream, entrainedSystem.getPhase("gas").getMolarComposition());
            }
            if (entrainedSystem.hasPhaseType("oil") || entrainedSystem.hasPhaseType("aqueous")) {
              if (entrainedSystem.getNumberOfPhases() > 1) {
                setTransientOutletComposition(liquidOutStream, totalLiquidComposition(entrainedSystem));
              }
            }
          } else {
            if (thermoSystem.hasPhaseType("gas")) {
              setTransientOutletComposition(gasOutStream, thermoSystem.getPhase("gas").getMolarComposition());
            }
            if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
              if (thermoSystem.getNumberOfPhases() > 1) {
                setTransientOutletComposition(liquidOutStream, totalLiquidComposition(thermoSystem));
              }
            }
          }
        }
        mixOutletsNearEmptyOrFull(dt);
        setTempPres(thermoSystem.getTemperature(), thermoSystem.getPressure());

        // --- Separator internals: weir-controlled liquid outflow ---
        // When weir geometry is configured, limit the liquid outlet flow rate to the
        // Francis weir overflow rate. This models the physical constraint of liquid
        // flowing over the weir to the outlet nozzle.
        if (weirHeight > 0.0 && weirLength > 0.0
            && (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous"))) {
          double weirFlowRate = getWeirOverflowRate(); // m3/s
          if (weirFlowRate > 0.0) {
            double currentLiqOutRate = liquidOutStream.getThermoSystem().getFlowRate("m3/sec");
            if (currentLiqOutRate > weirFlowRate) {
              double scaleFactor = weirFlowRate / currentLiqOutRate;
              liquidOutStream.setFlowRate(liquidOutStream.getThermoSystem().getFlowRate("kg/hr") * scaleFactor,
                  "kg/hr");
            }
          } else {
            // Liquid below weir — no outflow
            liquidOutStream.setFlowRate(0.0, "kg/hr");
          }
        }

        // --- Separator internals: mist eliminator pressure drop ---
        // When a mist eliminator is configured, apply a pressure drop to the gas outlet
        // stream. This gives the controller a realistic pressure signal.
        if (mistEliminatorDpCoeff > 0.0 && thermoSystem.hasPhaseType("gas")) {
          double meDp = getMistEliminatorPressureDrop(); // Pa
          double meDpBar = meDp / 1.0e5;
          double gasPres = gasOutStream.getPressure();
          if (meDpBar > 0.0 && meDpBar < gasPres * 0.5) {
            gasOutStream.setPressure(gasPres - meDpBar, "bara");
          }
        }

        liquidLevel = 0.0;
        if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
          liquidLevel = levelFromVolume(totalLiquidVolume(thermoSystem));
        }
        liquidVolume = calcLiquidVolume();
        enforceHeadspace();

        increaseTime(dt);
        setCalculationIdentifier(id);
        if (conservativeTransientEnergyIntegrationEnabled) {
          conservativeTransientEnergyTargetJ = newEnergy;
        }
        if (transientEnergyBalanceTracker != null) {
          publishAcceptedEnergyUpdate();
        }
      } catch (RuntimeException ex) {
        try {
          restoreTransientStepState(checkpoint);
        } catch (RuntimeException rollbackFailure) {
          ex.addSuppressed(rollbackFailure);
        }
        throw ex;
      }
    }
  }

  /**
   * Sets the equipment before the inlet that can take gas back from this vessel. Use
   * {@link neqsim.process.equipment.pipeline.TwoFluidPipe#connectReceivingSeparator(Separator)} for a pipe, which also
   * gives the pipe the pressure of the vessel.
   *
   * <p>
   * In each transient step, the separator takes the returned mass out of its gas phase, with the composition and
   * enthalpy that the gas had at the start of the step. The gas and liquid outlet streams are not changed.
   * </p>
   *
   * @param source equipment that reports the returned gas, or null for none
   */
  public void setReturnGasSource(ReturnGasSource source) {
    returnGasSource = source;
  }

  /**
   * Gets the equipment that can take gas back from this vessel.
   *
   * @return source of the returned gas rate, or null for none
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "The source is connected equipment, not internal state")
  public ReturnGasSource getReturnGasSource() {
    return returnGasSource;
  }

  /**
   * Gets the gas that left through the inlet since the start of the dynamic run.
   *
   * @return immutable sums, or null when no gas has gone back
   */
  public ReturnGasLedger getReturnGasLedger() {
    return returnGasLedger;
  }

  /**
   * Gets the rate of gas going back through the inlet, and checks that the vessel can supply it.
   *
   * @return rate in kg/s, zero when no gas goes back
   * @throws IllegalStateException if the rate is negative or not finite, or if the vessel holds no gas
   */
  final double requestedReturnGasRate() {
    if (returnGasSource == null) {
      return 0.0;
    }
    double rate = returnGasSource.getReturnGasRate();
    if (!Double.isFinite(rate) || rate < 0.0) {
      throw new IllegalStateException(getName() + ": return gas rate must be finite and not negative, but is " + rate);
    }
    if (rate > 0.0 && (thermoSystem.getTotalNumberOfMoles() < 1e-10 || !thermoSystem.hasPhaseType("gas"))) {
      throw new IllegalStateException(getName() + ": gas went back through the inlet, but the vessel holds no gas");
    }
    return rate;
  }

  /**
   * Divides the returned gas on the components with the composition of the vessel gas.
   *
   * @param rate returned gas in kg/s
   * @return rate of each component in mol/s
   */
  final double[] returnGasMolarRates(double rate) {
    double[] rates = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    if (rate > 0.0) {
      PhaseInterface gas = thermoSystem.getPhase("gas");
      double molarRate = rate / gas.getMolarMass();
      for (int i = 0; i < rates.length; i++) {
        rates[i] = molarRate * gas.getComponent(i).getx();
      }
    }
    return rates;
  }

  /**
   * Gives the enthalpy of the returned gas. The vessel fluid must be initialized with init(2).
   *
   * @param molarRate returned gas in mol/s
   * @return enthalpy rate in W, exactly zero without return flow
   */
  final double returnGasEnthalpyRate(double molarRate) {
    if (molarRate == 0.0) {
      return 0.0;
    }
    PhaseInterface gas = thermoSystem.getPhase("gas");
    return molarRate * gas.getEnthalpy() / gas.getNumberOfMolesInPhase();
  }

  /**
   * Adds the returned gas of one step to the ledger, while the vessel still has the composition it was taken with.
   *
   * @param mass returned gas in kg
   */
  final void recordReturnGas(double mass) {
    if (mass > 0.0) {
      ReturnGasLedger before = returnGasLedger == null
          ? new ReturnGasLedger(thermoSystem.getPhase(0).getNumberOfComponents())
          : returnGasLedger;
      returnGasLedger = before.plus(thermoSystem.getPhase("gas"), mass, returnGasSource);
    }
  }

  /** Forgets the returned gas of an earlier dynamic run. */
  final void clearReturnGasLedger() {
    returnGasLedger = null;
  }

  /**
   * Tells whether an outlet had flow in the last step.
   *
   * @param stream outlet stream
   * @return true when the stream takes material from the vessel
   */
  static boolean hasTransientFlow(StreamInterface stream) {
    return stream.getThermoSystem().getTotalNumberOfMoles() > 1.0e-10;
  }

  /**
   * Limits the change of a component to the moles in the vessel. The rest is remembered and taken in later steps, since
   * it has already been sent to the equipment after the vessel. No mass is then created.
   *
   * @param component component number
   * @param molesChange moles in minus moles out in the step
   * @return change that leaves the vessel with a positive amount
   */
  final double limitedMolesChange(int component, double molesChange) {
    int number = thermoSystem.getPhase(0).getNumberOfComponents();
    if (transientOwedMoles == null || transientOwedMoles.length != number) {
      transientOwedMoles = new double[number];
    }
    double available = thermoSystem.getComponent(component).getNumberOfmoles();
    double change = molesChange - transientOwedMoles[component];
    if (available + change < 1e-20) {
      transientOwedMoles[component] = -(available + change);
      if (transientEnergyBalanceTracker != null) {
        transientEnergyBalanceTracker.recordRemovalLimited();
      }
      return -available + 1e-20;
    }
    transientOwedMoles[component] = 0.0;
    return change;
  }

  /**
   * Adds the flow of one step to the mass ledger, and warns when the vessel holds another mass than the flows give.
   *
   * @param netMass mass in minus mass out in the step in kg, after the moles in the vessel are changed
   */
  final void updateTransientMassLedger(double netMass) {
    double vesselMass = vesselMass();
    transientLedgerMass = Double.isNaN(transientLedgerMass) ? vesselMass : transientLedgerMass + netMass;
    double error = getTransientMassBalanceError();
    if (!transientMassWarningLogged && Math.abs(error) > MASS_BALANCE_WARNING_FRACTION * Math.max(vesselMass, 1.0e-3)) {
      transientMassWarningLogged = true;
      logger.warn("{}: the vessel holds {} kg more than the flows in and out give. The outlets take more than the "
          + "vessel has. Use a shorter time step", getName(), error);
    }
  }

  private double vesselMass() {
    double mass = 0.0;
    for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
      mass += thermoSystem.getComponent(i).getNumberOfmoles() * thermoSystem.getComponent(i).getMolarMass();
    }
    return mass;
  }

  /**
   * Gets the error in the mass balance of the dynamic run: the mass in the vessel, minus the start mass and all flow in
   * and out since the first step.
   *
   * @return error in kg, zero before the first dynamic step
   */
  public double getTransientMassBalanceError() {
    return Double.isNaN(transientLedgerMass) ? 0.0 : vesselMass() - transientLedgerMass;
  }

  /**
   * Gets the error in the mass balance of the dynamic run as part of the mass in the vessel.
   *
   * @return absolute error divided by the mass in the vessel
   */
  public double getTransientMassBalanceErrorFraction() {
    return Math.abs(getTransientMassBalanceError()) / Math.max(vesselMass(), 1.0e-12);
  }

  /**
   * Lets gas leave with the liquid when the vessel has less liquid than the outlet takes in one step (gas blow-by), and
   * liquid leave with the gas when the liquid reaches the gas outlet (carry-over).
   *
   * @param dt time step in s
   */
  private void mixOutletsNearEmptyOrFull(double dt) {
    PhaseInterface gas = thermoSystem.hasPhaseType("gas") ? thermoSystem.getPhase("gas") : null;
    PhaseInterface liquid = null;
    double liquidMoles = 0.0;
    double liquidPhaseVolume = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      PhaseInterface phase = thermoSystem.getPhase(i);
      if (phase != gas) {
        liquid = i == 1 || liquid == null ? phase : liquid;
        liquidMoles += phase.getNumberOfMolesInPhase();
        liquidPhaseVolume += phase.getVolume("m3");
      }
    }
    if (hasTransientFlow(liquidOutStream) && gas != null) {
      double needed = liquidOutStream.getThermoSystem().getTotalNumberOfMoles() * dt;
      if (liquidMoles < needed) {
        double[] composition = gas.getMolarComposition();
        if (liquidMoles > 0.0) {
          composition = mix(totalLiquidComposition(thermoSystem), composition, liquidMoles / needed);
        }
        setTransientOutletComposition(liquidOutStream, composition);
      }
    }
    double excessVolume = liquidPhaseVolume - (getSeparatorVolume() - getMinGasVolume());
    if (liquid != null && hasTransientFlow(gasOutStream) && getSeparatorVolume() > 0.0 && excessVolume > 0.0) {
      double excess = liquidMoles * excessVolume / liquidPhaseVolume;
      double needed = gasOutStream.getThermoSystem().getTotalNumberOfMoles() * Math.max(dt, CARRY_OVER_TIME);
      double share = gas == null ? 1.0 : Math.min(1.0, excess / needed);
      setTransientOutletComposition(gasOutStream, mix(liquid, gas, share));
    }
  }

  /**
   * Mixes the compositions of two phases.
   *
   * @param liquid first phase, or null
   * @param gas second phase, or null
   * @param liquidShare mole fraction of the first phase in the mixture
   * @return mole fractions of the mixture
   */
  static double[] mix(PhaseInterface liquid, PhaseInterface gas, double liquidShare) {
    if (liquid == null || gas == null) {
      return (liquid == null ? gas : liquid).getMolarComposition();
    }
    return mix(liquid.getMolarComposition(), gas.getMolarComposition(), liquidShare);
  }

  /**
   * Mixes two compositions.
   *
   * @param liquid mole fractions of the first part
   * @param gas mole fractions of the second part
   * @param liquidShare mole fraction of the first part in the mixture
   * @return mole fractions of the mixture
   */
  private static double[] mix(double[] liquid, double[] gas, double liquidShare) {
    double[] composition = gas.clone();
    for (int i = 0; i < composition.length; i++) {
      composition[i] += liquidShare * (liquid[i] - composition[i]);
    }
    return composition;
  }

  /**
   * Adds the volumes of all phases except gas, for example oil and water. The volumes are those of the equation of
   * state, without volume correction, because the VU flash fills the vessel with the same volumes.
   *
   * @param system fluid with calculated phase volumes
   * @return total liquid volume in m3, zero when there is only gas
   */
  private static double totalLiquidVolume(SystemInterface system) {
    double volume = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      if (system.getPhase(i).getType() != PhaseType.GAS) {
        volume += system.getPhase(i).getVolume("m3");
      }
    }
    return volume;
  }

  /**
   * Gives the composition of all liquid in the vessel. This separator has one liquid outlet, so oil and water leave
   * together, each in proportion to its amount in the vessel. The steady state calculation does the same.
   *
   * @param system fluid with at least one liquid phase
   * @return mole fractions of the liquid phases taken together
   */
  private static double[] totalLiquidComposition(SystemInterface system) {
    double[] composition = new double[system.getPhase(0).getNumberOfComponents()];
    double liquidMoles = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      PhaseInterface phase = system.getPhase(i);
      if (phase.getType() != PhaseType.GAS) {
        double phaseMoles = phase.getNumberOfMolesInPhase();
        double[] phaseComposition = phase.getMolarComposition();
        for (int component = 0; component < composition.length; component++) {
          composition[component] += phaseMoles * phaseComposition[component];
        }
        liquidMoles += phaseMoles;
      }
    }
    for (int component = 0; component < composition.length; component++) {
      composition[component] /= liquidMoles;
    }
    return composition;
  }

  /**
   * Records a skipped update without querying an invalid or empty thermodynamic inventory.
   *
   * @param issue missing-coverage reason
   */
  private void recordSkippedEnergyUpdate(CoverageIssue issue) {
    if (transientEnergyBalanceTracker != null) {
      transientEnergyBalanceTracker.skip(issue, getTime());
    }
  }

  /**
   * Observes supplied material rates at the exact existing integration point without changing their state.
   *
   * @param before pre-update inventory energy, J
   * @param target target energy, J
   * @param netRate exact native grouped net energy rate, W
   * @param inletRate consumed inlet enthalpy flux, W
   * @param gasRate consumed gas outlet enthalpy flux, W
   * @param liquidRate applied liquid outlet enthalpy flux, W
   * @param heatRate applied external heat, W
   * @param returnMolarRate gas that left through the inlet, mol/s; its enthalpy is part of gasRate
   * @param liquidApplied whether the vessel phase condition included the liquid outlet
   */
  private void recordConsumedEnergyEquation(double before, double target, double netRate, double inletRate,
      double gasRate, double liquidRate, double heatRate, double returnMolarRate, boolean liquidApplied) {
    try {
      transientEnergyBalanceTracker.recordEquation(before, target, netRate, inletRate, gasRate, liquidRate, heatRate,
          inletStreamMixer.getOutletStream().getThermoSystem().getTotalNumberOfMoles(),
          gasOutStream.getThermoSystem().getTotalNumberOfMoles() + returnMolarRate,
          liquidOutStream.getThermoSystem().getTotalNumberOfMoles(), liquidApplied);
    } catch (RuntimeException ex) {
      transientEnergyBalanceTracker.noteIssue(CoverageIssue.NONFINITE_DIAGNOSTIC);
    }
  }

  /** Publishes final inventory energy only after all legacy physical postprocessing has succeeded. */
  private void publishAcceptedEnergyUpdate() {
    try {
      transientEnergyBalanceTracker.accept(thermoSystem.getInternalEnergy(), thermoSystem.getVolume("m3"), getTime());
    } catch (RuntimeException ex) {
      transientEnergyBalanceTracker.skip(CoverageIssue.NONFINITE_DIAGNOSTIC, getTime());
    }
  }

  /**
   * Returns an extensive boundary energy flux without evaluating undefined zero-mole properties.
   *
   * @param stream inventory-boundary stream
   * @return enthalpy flux in watts, exactly zero for zero molar flux
   */
  private double transientBoundaryEnthalpy(StreamInterface stream) {
    return stream.getThermoSystem().getTotalNumberOfMoles() == 0.0 ? 0.0 : stream.getThermoSystem().getEnthalpy();
  }

  /**
   * Refreshes the intensive composition of a stopped outlet without publishing material flow.
   *
   * @param stream outlet stream
   * @param composition current vessel-phase mole fractions
   */
  private void setTransientOutletComposition(StreamInterface stream, double[] composition) {
    SystemInterface fluid = stream.getFluid();
    double flow = fluid.getTotalNumberOfMoles();
    if (flow >= 1e-100) {
      fluid.setMolarComposition(composition);
      return;
    }
    try {
      fluid.setTotalNumberOfMoles(1.0);
      fluid.setMolarComposition(composition);
      fluid.init(0);
    } finally {
      fluid.setTotalNumberOfMoles(flow);
    }
  }

  /**
   * Refreshes outlet pressure and temperature while preserving exact zero material flow.
   *
   * @param stream outlet stream
   * @param id calculation identifier
   * @param runFlash true to use the regular stream flash
   */
  private void refreshTransientOutlet(StreamInterface stream, UUID id, boolean runFlash) {
    double flow = stream.getFluid().getTotalNumberOfMoles();
    boolean normalize = flow == 0.0;
    try {
      if (normalize) {
        stream.getFluid().setTotalNumberOfMoles(1.0);
      }
      if (runFlash) {
        stream.run(id);
      } else {
        stream.getFluid().init(2);
        stream.getFluid().initPhysicalProperties("density");
      }
    } finally {
      if (normalize) {
        stream.getFluid().setTotalNumberOfMoles(0.0);
      }
    }
  }

  /**
   * setTempPres.
   *
   * @param temp a double
   * @param pres a double
   */
  public void setTempPres(double temp, double pres) {
    gasOutStream.getThermoSystem().setTemperature(temp);
    gasOutStream.getThermoSystem().setPressure(pres);

    boolean liquidOutlet = thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")
        || !getCalculateSteadyState() && hasTransientFlow(liquidOutStream);
    if (liquidOutlet) {
      liquidOutStream.getThermoSystem().setTemperature(temp);
      liquidOutStream.getThermoSystem().setPressure(pres);
    }

    inletStreamMixer.setPressure(pres);

    UUID id = UUID.randomUUID();

    inletStreamMixer.run(id);
    if (getThermoSystem().getNumberOfComponents() > 1) {
      refreshTransientOutlet(gasOutStream, id, true);
      if (liquidOutlet) {
        refreshTransientOutlet(liquidOutStream, id, true);
      }
    } else {
      refreshTransientOutlet(gasOutStream, id, false);
      if (liquidOutlet) {
        refreshTransientOutlet(liquidOutStream, id, false);
      }
    }
  }

  /**
   * Getter for the field <code>efficiency</code>.
   *
   * @return a double
   */
  public double getEfficiency() {
    return efficiency;
  }

  /**
   * Setter for the field <code>efficiency</code>.
   *
   * @param efficiency a double
   */
  public void setEfficiency(double efficiency) {
    this.efficiency = efficiency;
  }

  /**
   * Getter for the field <code>liquidCarryoverFraction</code>.
   *
   * @return a double
   */
  public double getLiquidCarryoverFraction() {
    return liquidCarryoverFraction;
  }

  /**
   * Setter for the field <code>liquidCarryoverFraction</code>.
   *
   * @param liquidCarryoverFraction a double
   */
  public void setLiquidCarryoverFraction(double liquidCarryoverFraction) {
    this.liquidCarryoverFraction = liquidCarryoverFraction;
  }

  /**
   * Getter for the field <code>gasCarryunderFraction</code>.
   *
   * @return a double
   */
  public double getGasCarryunderFraction() {
    return gasCarryunderFraction;
  }

  /**
   * Setter for the field <code>gasCarryunderFraction</code>.
   *
   * @param gasCarryunderFraction a double
   */
  public void setGasCarryunderFraction(double gasCarryunderFraction) {
    this.gasCarryunderFraction = gasCarryunderFraction;
  }

  /**
   * Enables or disables the detailed droplet-based entrainment calculation. When enabled, the separator uses a
   * {@link SeparatorPerformanceCalculator} with droplet size distributions and grade efficiency curves instead of
   * simple entrainment fractions.
   *
   * @param enabled true to enable detailed calculation, false to use simple fractions
   */
  public void setDetailedEntrainmentCalculation(boolean enabled) {
    this.useDetailedEntrainmentCalculation = enabled;
    if (enabled && performanceCalculator == null) {
      performanceCalculator = new SeparatorPerformanceCalculator();
    }
  }

  /**
   * Returns whether detailed entrainment calculation is enabled.
   *
   * @return true if detailed calculation is enabled
   */
  public boolean isDetailedEntrainmentCalculation() {
    return useDetailedEntrainmentCalculation;
  }

  /**
   * Gets the detailed performance calculator. Creates one if it does not exist.
   *
   * @return the performance calculator
   */
  public SeparatorPerformanceCalculator getPerformanceCalculator() {
    if (performanceCalculator == null) {
      performanceCalculator = new SeparatorPerformanceCalculator();
    }
    return performanceCalculator;
  }

  /**
   * Sets the detailed performance calculator.
   *
   * @param calculator the performance calculator to use
   */
  public void setPerformanceCalculator(SeparatorPerformanceCalculator calculator) {
    this.performanceCalculator = calculator;
  }

  /**
   * Selects the entrainment model used by {@link #getEntrainmentResult()}.
   *
   * <p>
   * Models are discovered through {@link java.util.ServiceLoader}, so the set available depends on what is on the
   * classpath. Public NeqSim ships {@code "zero"} (no carry-over), {@code "spe-0.1gal-mmscf"} (a fixed 13.4 L per MSm3,
   * the default) and {@code "neqsim-7stage"} (the physics chain). Private plug-ins such as {@code "eqn-pi-v1"} appear
   * only when their JAR is present.
   * </p>
   *
   * <p>
   * This selection affects {@link #getEntrainmentResult()} only. It does not change the entrainment applied during
   * {@link #run()}, so setting it cannot move the results of an existing model.
   * </p>
   *
   * @param providerId the model id, or null to fall back to the default
   * @throws IllegalStateException if no model with that id is on the classpath
   */
  public void setEntrainmentProvider(String providerId) {
    if (providerId == null) {
      this.entrainmentProviderId = null;
      return;
    }
    EntrainmentProviderRegistry.find(providerId);
    this.entrainmentProviderId = providerId;
  }

  /**
   * Returns the id of the selected entrainment model.
   *
   * @return the model id, or null when none has been set and the default applies
   */
  public String getEntrainmentProvider() {
    return entrainmentProviderId;
  }

  /**
   * Computes carry-over using the selected entrainment model, or the default when none has been selected.
   *
   * <p>
   * The default is {@code "spe-0.1gal-mmscf"} — a fixed 13.4 L per MSm3 of gas. That figure is an assumption rather
   * than a prediction: it does not respond to gas load or overload. Select {@code "neqsim-7stage"} for a
   * performance-based estimate, or {@code "zero"} to exclude carry-over deliberately.
   * </p>
   *
   * @return the carry-over result produced by the selected model; never null
   * @throws IllegalStateException if the selected model is not on the classpath
   */
  public EntrainmentResult getEntrainmentResult() {
    String id = (entrainmentProviderId == null) ? SpecCarryOverProvider.ID : entrainmentProviderId;
    return EntrainmentProviderRegistry.find(id).compute(this);
  }

  /**
   * Enables the enhanced (state-of-the-art) entrainment calculation with flow regime prediction, inlet device modeling,
   * detailed vessel geometry, and database-driven internals. This automatically enables the detailed entrainment
   * calculation.
   *
   * @param enabled true to enable enhanced calculation
   */
  public void setEnhancedEntrainmentCalculation(boolean enabled) {
    setDetailedEntrainmentCalculation(enabled);
    getPerformanceCalculator().setUseEnhancedCalculation(enabled);
  }

  /**
   * Returns whether the enhanced entrainment calculation is enabled.
   *
   * @return true if enhanced calculation is enabled
   */
  public boolean isEnhancedEntrainmentCalculation() {
    return useDetailedEntrainmentCalculation && performanceCalculator != null
        && performanceCalculator.isUseEnhancedCalculation();
  }

  /**
   * Sets the inlet device type for the enhanced entrainment calculation.
   *
   * @param deviceType the inlet device type
   */
  public void setInletDeviceType(InletDeviceModel.InletDeviceType deviceType) {
    getPerformanceCalculator().setInletDeviceModel(new InletDeviceModel(deviceType));
  }

  /**
   * Sets the inlet pipe diameter for flow regime calculation. This affects the DSD generated from inlet pipe flow
   * regime correlations.
   *
   * @param diameter inlet pipe internal diameter [m]
   */
  public void setInletPipeDiameter(double diameter) {
    getPerformanceCalculator().setInletPipeDiameter(diameter);
  }

  /**
   * Sets the gas-liquid interfacial tension for DSD generation in the enhanced model.
   *
   * @param sigma interfacial tension [N/m]
   */
  public void setGasLiquidSurfaceTension(double sigma) {
    getPerformanceCalculator().setSurfaceTension(sigma);
  }

  /**
   * Gets the predicted inlet flow regime from the last enhanced calculation.
   *
   * @return flow regime enum or null if not calculated
   */
  public MultiphaseFlowRegime.FlowRegime getInletFlowRegime() {
    if (performanceCalculator != null) {
      return performanceCalculator.getInletFlowRegime();
    }
    return null;
  }

  /**
   * Gets the K-factor (Souders-Brown) from the last enhanced calculation.
   *
   * @return K-factor [m/s] or 0 if not calculated
   */
  public double getKFactor() {
    if (performanceCalculator != null) {
      return performanceCalculator.getKFactor();
    }
    return 0.0;
  }

  /**
   * Gets the K-factor utilization from the last enhanced calculation.
   *
   * @return utilization ratio (operating/design), values above 1.0 indicate flooding
   */
  public double getKFactorUtilization() {
    if (performanceCalculator != null) {
      return performanceCalculator.getKFactorUtilization();
    }
    return 0.0;
  }

  /**
   * Returns whether the mist eliminator was detected as flooded in the last calculation.
   *
   * @return true if flooded
   */
  public boolean isMistEliminatorFlooded() {
    if (performanceCalculator != null) {
      return performanceCalculator.isMistEliminatorFlooded();
    }
    return false;
  }

  /**
   * Sets operating liquid height as a fraction of the available height. For horizontal vessels this selects the
   * operating gas area and retention volumes without changing the mechanical design levels.
   *
   * @param liquidlev fraction of diameter for a horizontal vessel or of length for a vertical vessel
   */
  @Override
  public void setLiquidLevel(double liquidlev) {
    initializeLiquidHeight(liquidlev);
    operatingLevelSpecified = true;
  }

  private void initializeLiquidHeight(double liquidlev) {
    double maxHeight = getMaxLiquidHeight();
    if (maxHeight <= 0.0) {
      liquidLevel = 0.0;
    } else {
      liquidLevel = clampLiquidHeight(liquidlev * maxHeight);
    }
    updateHoldupVolumes();
  }

  /**
   * Gets the level of all liquid in the vessel as a fraction of the available height. In a dynamic run the level comes
   * from the phase volumes of the equation of state, without volume correction, so it is not the same as the liquid
   * mass divided by the reported density.
   *
   * @return liquid level from 0.0 to 1.0
   */
  public double getLiquidLevel() {
    double maxHeight = getMaxLiquidHeight();
    if (maxHeight <= 0.0) {
      return 0.0;
    }
    return liquidLevel / maxHeight;
  }

  /**
   * Getter for the field <code>pressureDrop</code>.
   *
   * @return the pressureDrop
   */
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Setter for the field <code>pressureDrop</code>.
   *
   * @param pressureDrop the pressureDrop to set
   */
  public void setPressureDrop(double pressureDrop) {
    this.pressureDrop = pressureDrop;
  }

  /**
   * Returns the vessel internal diameter [m]. The value is stored in the MechanicalDesign (single source of truth) and
   * accessed here via delegation.
   *
   * @return internal diameter in metres
   */
  public double getInternalDiameter() {
    return separatorMechanicalDesign != null ? separatorMechanicalDesign.getInnerDiameter() : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setInternalDiameter(double diameter) {
    double levelFraction = getLiquidLevel();
    if (separatorMechanicalDesign != null) {
      separatorMechanicalDesign.setInnerDiameter(diameter);
    }
    specifiedInternalDiameter = diameter;
    this.liquidLevel = clampLiquidHeight(levelFraction * getMaxLiquidHeight());
    updateHoldupVolumes();
  }

  /**
   * Tells whether the current internal diameter was given to the model, and is not the constructor default or the
   * result of a sizing calculation.
   *
   * @return true when {@link #setInternalDiameter(double)} gave the current value
   */
  public boolean isInternalDiameterSpecified() {
    return isSpecified(specifiedInternalDiameter, getInternalDiameter());
  }

  /**
   * Tells whether the current tangent length was given to the model, and is not the constructor default or the result
   * of a sizing calculation.
   *
   * @return true when {@link #setSeparatorLength(double)} gave the current value
   */
  public boolean isSeparatorLengthSpecified() {
    return isSpecified(specifiedSeparatorLength, getSeparatorLength());
  }

  /**
   * Compares a given dimension with the operating one. A sizing calculation replaces the operating value, so the two
   * are then no longer equal. Zero covers models saved before the given values were recorded.
   *
   * @param given value given to the model [m]
   * @param current operating value [m]
   * @return true for a finite positive given value that is still in use
   */
  private static boolean isSpecified(double given, double current) {
    return Double.isFinite(given) && given > 0.0 && given == current;
  }

  /**
   * Records where the current dimensions come from. Code that writes a calculated size, or puts back an earlier one,
   * through the ordinary setters calls this afterwards, so that the size is not taken for one given by the user.
   *
   * @param diameterSpecified true if the current internal diameter was given by the user
   * @param lengthSpecified true if the current tangent length was given by the user
   */
  public void setGeometrySpecified(boolean diameterSpecified, boolean lengthSpecified) {
    specifiedInternalDiameter = diameterSpecified ? getInternalDiameter() : Double.NaN;
    specifiedSeparatorLength = lengthSpecified ? getSeparatorLength() : Double.NaN;
  }

  /**
   * Returns the internal radius [m], computed from the internal diameter.
   *
   * @return half of the internal diameter
   */
  private double getInternalRadius() {
    return getInternalDiameter() / 2.0;
  }

  /**
   * Returns the cross-sectional area of the separator [m2], computed from the internal diameter.
   *
   * @return pi/4 * D^2
   */
  private double getSepCrossArea() {
    double d = getInternalDiameter();
    return Math.PI * d * d / 4.0;
  }

  /**
   * Returns the total separator volume [m3], computed from cross-sectional area and length.
   *
   * @return cross-sectional area * length
   */
  protected double getSeparatorVolume() {
    return getSepCrossArea() * getSeparatorLength();
  }

  /**
   * Checks whether vessel geometry has been explicitly set on this separator. When false, methods that depend on
   * geometry (capacity utilization, gas velocity, dynamic volumes) may return NaN or zero.
   *
   * @return true if internal diameter is greater than zero
   */
  public boolean hasGeometry() {
    return getInternalDiameter() > 0.0;
  }

  /**
   * Gas flow area for rating. An explicit operating height selects the circular segment above the liquid.
   *
   * @return available cross-sectional area in square metres
   */
  double gasAreaForRating() {
    if ("horizontal".equals(orientation)) {
      return operatingLevelSpecified ? calcGasAreaAboveLevel(liquidLevel)
          : getSepCrossArea() * (1.0 - designLiquidLevelFraction);
    }
    return "vertical".equals(orientation) ? getSepCrossArea() : 0.0;
  }

  /**
   * Gas superficial velocity at the explicit operating height or, by default, the design area fraction.
   *
   * @return gas superficial velocity [m/s]
   */
  public double getGasSuperficialVelocity() {
    double gasArea = gasAreaForRating();
    if (gasArea <= 0) {
      return 0;
    }
    return thermoSystem.getPhase(0).getFlowRate("m3/sec") / gasArea;
  }

  /**
   * Logs a one-time warning when the gas-load factor is requested on a vessel that is still using the default
   * horizontal orientation with a high design liquid level. Such a vessel derates the gas area by the design liquid
   * level, which over-reads the gas-load factor for a vessel that is physically a vertical scrubber. Use a
   * {@code *GasScrubber} class or call {@link #setOrientation(String)} to silence this.
   */
  private void warnIfHorizontalOrientationNotSet() {
    if (!operatingLevelSpecified && !gasLoadOrientationWarned && !orientationExplicitlySet
        && "horizontal".equals(orientation) && designLiquidLevelFraction >= 0.5) {
      gasLoadOrientationWarned = true;
      logger.warn(
          "getGasLoadFactor() on '{}' uses the default HORIZONTAL orientation with a {} design liquid level, "
              + "so the gas area is derated to {}x. If this is a vertical scrubber, use a GasScrubber/"
              + "ThreePhaseGasScrubber class or call setOrientation(\"vertical\").",
          getName(), designLiquidLevelFraction, 1.0 - designLiquidLevelFraction);
    }
  }

  /**
   * Sets the liquid density used by the Souders-Brown gas-load, allowable-velocity and sizing calculations when the
   * vessel carries no liquid phase.
   *
   * <p>
   * A scrubber that flips between dry gas and a trace of condensate otherwise jumps between the 1000 kg/m3 default and
   * the real condensate density (often 500-650 kg/m3 at high pressure), a 20-30 % step in the reported gas load for an
   * insignificant change in duty. Setting the design condensate density here makes both states use the same basis.
   * </p>
   *
   * @param density liquid density in kg/m3; a non-positive value or NaN restores the 1000 kg/m3 default
   */
  public void setDryLiquidDensity(double density) {
    this.dryLiquidDensity = density > 0.0 ? density : Double.NaN;
  }

  /**
   * Returns the liquid density used by the gas-load factor when the vessel is dry.
   *
   * @return liquid density in kg/m3
   */
  public double getDryLiquidDensity() {
    return Double.isNaN(dryLiquidDensity) ? DEFAULT_LIQUID_DENSITY : dryLiquidDensity;
  }

  /**
   * getGasLoadFactor.
   *
   * @return a double
   */
  public double getGasLoadFactor() {
    warnIfHorizontalOrientationNotSet();
    thermoSystem.initPhysicalProperties();
    double gasDensity = thermoSystem.getPhase(0).getPhysicalProperties().getDensity();
    double liquidDensity;
    // For dry gas (single phase), use the dry-vessel liquid density (default 1000 kg/m3)
    if (thermoSystem.getNumberOfPhases() < 2
        || !thermoSystem.hasPhaseType("oil") && !thermoSystem.hasPhaseType("aqueous")) {
      liquidDensity = getDryLiquidDensity();
    } else {
      liquidDensity = thermoSystem.getPhase(1).getPhysicalProperties().getDensity();
    }
    // Guard: a near-dry or gas-like second phase (liquidDensity approximately equal to
    // gasDensity) would collapse the Souders-Brown denominator and return a
    // nonsensically large K. Fall back to the dry-vessel liquid density in that case.
    if (liquidDensity - gasDensity < MIN_LIQUID_GAS_DENSITY_DIFFERENCE) {
      liquidDensity = getDryLiquidDensity();
    }
    double term1 = (liquidDensity - gasDensity) / gasDensity;
    return getGasSuperficialVelocity() * Math.sqrt(1.0 / term1);
  }

  /**
   * getGasLoadFactor.
   *
   * @param phaseNumber a int
   * @return a double
   */
  public double getGasLoadFactor(int phaseNumber) {
    double gasAreaFraction = 1.0;
    if (orientation.equals("horizontal")) {
      gasAreaFraction = 1.0 - (liquidVolume / getSeparatorVolume());
    }
    thermoSystem.initPhysicalProperties();
    double gasDensity = thermoSystem.getPhase(0).getPhysicalProperties().getDensity();
    double liquidDensity;
    // For dry gas (single phase), use default liquid density of 1000 kg/m3
    if (thermoSystem.getNumberOfPhases() < 2 || phaseNumber >= thermoSystem.getNumberOfPhases()) {
      liquidDensity = getDryLiquidDensity();
    } else {
      liquidDensity = thermoSystem.getPhase(phaseNumber).getPhysicalProperties().getDensity();
    }
    // Guard against a gas-like second phase collapsing the Souders-Brown denominator.
    if (liquidDensity - gasDensity < MIN_LIQUID_GAS_DENSITY_DIFFERENCE) {
      liquidDensity = getDryLiquidDensity();
    }
    double term1 = 1.0 / gasAreaFraction * (liquidDensity - gasDensity) / gasDensity;
    return getGasSuperficialVelocity() * Math.sqrt(1.0 / term1);
  }

  /**
   * getDeRatedGasLoadFactor.
   *
   * @return a double
   */
  public double getDeRatedGasLoadFactor() {
    thermoSystem.initPhysicalProperties();
    double derating = 1.0;
    if (thermoSystem.getNumberOfPhases() >= 2) {
      double surfaceTension = thermoSystem.getInterphaseProperties().getSurfaceTension(0, 1);
      if (surfaceTension < 10.0e-3) {
        derating = 1.0 - 0.5 * (10.0e-3 - surfaceTension) / 10.0e-3;
      }
    }
    double gasDensity = thermoSystem.getPhase(0).getPhysicalProperties().getDensity();
    double liquidDensity;
    if (thermoSystem.getNumberOfPhases() < 2
        || !thermoSystem.hasPhaseType("oil") && !thermoSystem.hasPhaseType("aqueous")) {
      liquidDensity = getDryLiquidDensity();
    } else {
      liquidDensity = thermoSystem.getPhase(1).getPhysicalProperties().getDensity();
    }
    double term1 = (liquidDensity - gasDensity) / gasDensity;
    return derating * getGasSuperficialVelocity() * Math.sqrt(1.0 / term1);
  }

  /**
   * getDeRatedGasLoadFactor.
   *
   * @param phaseNum a int
   * @return a double
   */
  public double getDeRatedGasLoadFactor(int phaseNum) {
    thermoSystem.initPhysicalProperties();
    double derating = 1.0;
    double surfaceTension = thermoSystem.getInterphaseProperties().getSurfaceTension(phaseNum - 1, phaseNum);
    if (surfaceTension < 10.0e-3) {
      derating = 1.0 - 0.5 * (10.0e-3 - surfaceTension) / 10.0e-3;
    }
    // System.out.println("derating " + derating);
    double term1 = (thermoSystem.getPhase(phaseNum).getPhysicalProperties().getDensity()
        - thermoSystem.getPhase(0).getPhysicalProperties().getDensity())
        / thermoSystem.getPhase(0).getPhysicalProperties().getDensity();
    return derating * getGasSuperficialVelocity() * Math.sqrt(1.0 / term1);
  }

  // ============================================================================
  // Design Capacity Methods
  // ============================================================================

  /**
   * Gets the design gas load factor (K-factor) that the separator is designed for.
   *
   * @return design gas load factor [m/s]
   */
  public double getDesignGasLoadFactor() {
    return designGasLoadFactor;
  }

  /**
   * Sets the design gas load factor (K-factor) for the separator. This is the key parameter for capacity utilization
   * calculations via the Souders-Brown equation. Also updates the associated capacity constraint if one exists.
   *
   * <p>
   * Typical values:
   * </p>
   * <ul>
   * <li>Horizontal separator: 0.07–0.15 m/s</li>
   * <li>Vertical separator/scrubber: 0.04–0.10 m/s</li>
   * <li>With mesh/vane demister: towards upper end of range</li>
   * <li>Without internals: towards lower end of range</li>
   * </ul>
   *
   * @param kFactor design gas load factor [m/s], typically 0.04–0.15 depending on type
   * @see #getCapacityUtilization()
   */
  public void setDesignGasLoadFactor(double kFactor) {
    this.designGasLoadFactor = kFactor;
    // Update the capacity constraint if it exists
    // Note: This does NOT enable the constraint - users must explicitly call
    // enableConstraint("gasLoadFactor") or useXxxConstraints() to enable capacity
    // tracking
    CapacityConstraint constraint = capacityConstraints.get("gasLoadFactor");
    if (constraint != null) {
      constraint.setDesignValue(kFactor).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Calculates the maximum allowable gas velocity based on the design K-factor. Uses the Souders-Brown equation: V_max
   * = K * sqrt((rho_liq - rho_gas) / rho_gas)
   *
   * <p>
   * If no liquid phase is present, a default liquid density of 1000 kg/m³ is assumed for sizing purposes.
   * </p>
   *
   * @return maximum allowable gas velocity [m/s]
   */
  public double getMaxAllowableGasVelocity() {
    if (thermoSystem == null) {
      return Double.MAX_VALUE;
    }
    thermoSystem.initPhysicalProperties();
    double gasDensity = thermoSystem.hasPhaseType("gas")
        ? thermoSystem.getPhase("gas").getPhysicalProperties().getDensity()
        : 50.0; // Default gas density if no gas phase

    double liqDensity = getDryLiquidDensity();
    if (thermoSystem.hasPhaseType("oil")) {
      liqDensity = thermoSystem.getPhase("oil").getPhysicalProperties().getDensity();
    } else if (thermoSystem.hasPhaseType("aqueous")) {
      liqDensity = thermoSystem.getPhase("aqueous").getPhysicalProperties().getDensity();
    }

    return designGasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity);
  }

  /**
   * Calculates the maximum allowable gas volumetric flow rate based on separator design. This combines the max
   * allowable gas velocity (from the Souders-Brown equation) with the available gas flow area, which depends on the
   * separator orientation, internal diameter, and liquid level.
   *
   * @return maximum allowable gas flow rate [m3/s]
   * @see #getMaxAllowableGasVelocity()
   * @see #setInternalDiameter(double)
   * @see #setOrientation(String)
   */
  public double getMaxAllowableGasFlowRate() {
    return getMaxAllowableGasVelocity() * gasAreaForRating();
  }

  /**
   * Gets the capacity utilization as a fraction (current gas flow / max design gas flow). A value greater than 1.0
   * indicates the separator is overloaded.
   *
   * <p>
   * For single-phase gas (no liquid), the utilization is still computed using a default liquid density of 1000 kg/m³
   * ({@link #DEFAULT_LIQUID_DENSITY_FOR_SIZING}). This is important for scrubbers that handle dry gas — the gas
   * velocity capacity limit still applies.
   * </p>
   *
   * <p>
   * The calculation depends on the following parameters being set:
   * </p>
   * <ul>
   * <li>{@link #setInternalDiameter(double)} — separator inner diameter [m]</li>
   * <li>{@link #setSeparatorLength(double)} — separator length [m]</li>
   * <li>{@link #setDesignGasLoadFactor(double)} — design K-factor [m/s]</li>
   * <li>{@link #setOrientation(String)} — "horizontal" or "vertical"</li>
   * <li>{@link #setDesignLiquidLevelFraction(double)} — for horizontal separators</li>
   * </ul>
   *
   * @return capacity utilization fraction (0.0 to 1.0+ if overloaded), or 0.0 if liquid-only (no gas separation
   * needed), or Double.NaN if calculation error
   * @see #getMaxAllowableGasVelocity()
   * @see #getMaxAllowableGasFlowRate()
   */
  public double getCapacityUtilization() {
    if (thermoSystem == null) {
      return Double.NaN; // No thermo system
    }

    // No gas phase - liquid-only, no gas separation needed
    if (!thermoSystem.hasPhaseType("gas")) {
      return 0.0;
    }

    double currentGasFlow = thermoSystem.getPhase(0).getFlowRate("m3/sec");
    double maxFlow = getMaxAllowableGasFlowRate();

    // Check for invalid max flow calculations
    if (maxFlow <= 0 || Double.isInfinite(maxFlow) || maxFlow == Double.MAX_VALUE || Double.isNaN(maxFlow)) {
      return Double.NaN; // Cannot calculate utilization
    }

    return currentGasFlow / maxFlow;
  }

  /**
   * Captures a detached, fail-closed gas-capacity assessment for optimization and reporting.
   *
   * @param designBasisProvenance non-blank source for geometry and K-factor limits
   * @return immutable separator capacity evidence
   */
  public SeparatorCapacityAssessment getCapacityAssessment(String designBasisProvenance) {
    return SeparatorCapacityAssessment.from(this, designBasisProvenance);
  }

  /**
   * Checks if the separator feed is single-phase (no separation required).
   *
   * @return true if the thermodynamic system has only one phase
   */
  public boolean isSinglePhase() {
    if (thermoSystem == null) {
      return true; // No system - treat as single phase
    }
    return thermoSystem.getNumberOfPhases() < 2;
  }

  /**
   * Checks if the separator is overloaded (operating above design capacity).
   *
   * @return true if capacity utilization is greater than 1.0
   */
  public boolean isOverloaded() {
    double util = getCapacityUtilization();
    if (Double.isNaN(util)) {
      return false; // Cannot determine
    }
    return util > 1.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates that the separator simulation produced physically reasonable results.
   * </p>
   */
  @Override
  public boolean isSimulationValid() {
    if (thermoSystem == null) {
      return false;
    }

    // Check for NaN in basic properties
    if (Double.isNaN(thermoSystem.getTemperature()) || Double.isNaN(thermoSystem.getPressure())) {
      return false;
    }

    // Check phase fractions sum to approximately 1.0
    double totalFraction = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      double phaseFraction = thermoSystem.getPhase(i).getBeta();
      if (Double.isNaN(phaseFraction) || phaseFraction < 0) {
        return false;
      }
      totalFraction += phaseFraction;
    }
    if (Math.abs(totalFraction - 1.0) > 0.01) {
      return false; // Phase fractions don't sum to 1
    }

    return true;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public List<String> getSimulationValidationErrors() {
    List<String> errors = new ArrayList<String>();

    if (thermoSystem == null) {
      errors.add(getName() + ": No thermodynamic system - simulation not run");
      return errors;
    }

    if (Double.isNaN(thermoSystem.getTemperature())) {
      errors.add(getName() + ": Temperature is NaN");
    }
    if (Double.isNaN(thermoSystem.getPressure())) {
      errors.add(getName() + ": Pressure is NaN");
    }

    // Check phase fractions
    double totalFraction = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      double phaseFraction = thermoSystem.getPhase(i).getBeta();
      if (Double.isNaN(phaseFraction)) {
        errors.add(getName() + ": Phase " + i + " fraction is NaN");
      } else if (phaseFraction < 0) {
        errors.add(getName() + ": Phase " + i + " has negative fraction: " + phaseFraction);
      }
      totalFraction += phaseFraction;
    }
    if (Math.abs(totalFraction - 1.0) > 0.01) {
      errors.add(String.format("%s: Phase fractions sum to %.3f, expected 1.0", getName(), totalFraction));
    }

    return errors;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Checks if the separator is operating within its valid envelope. For separators, this means not overloaded (gas
   * velocity within design limits).
   * </p>
   */
  @Override
  public boolean isWithinOperatingEnvelope() {
    if (!isSimulationValid()) {
      return false;
    }

    // Single phase is valid (no separation needed)
    if (isSinglePhase()) {
      return true;
    }

    // Check if severely overloaded (e.g., > 200% utilization is likely invalid)
    double util = getCapacityUtilization();
    if (!Double.isNaN(util) && util > 2.0) {
      return false; // Severely overloaded - likely simulation issue
    }

    return true;
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public String getOperatingEnvelopeViolation() {
    if (!isSimulationValid()) {
      List<String> errors = getSimulationValidationErrors();
      if (!errors.isEmpty()) {
        return errors.get(0);
      }
      return "Invalid simulation result";
    }

    double util = getCapacityUtilization();
    if (!Double.isNaN(util) && util > 2.0) {
      return String.format("Severely overloaded: %.0f%% utilization (max design velocity exceeded)", util * 100);
    }

    return null;
  }

  /**
   * Gets whether capacity limits are enforced during simulation.
   *
   * @return true if capacity limits are enforced
   */
  public boolean isEnforceCapacityLimits() {
    return enforceCapacityLimits;
  }

  /**
   * Sets whether to enforce capacity limits during simulation. When enabled, the simulation will check if flow exceeds
   * separator design capacity.
   *
   * @param enforce true to enforce capacity limits
   */
  public void setEnforceCapacityLimits(boolean enforce) {
    this.enforceCapacityLimits = enforce;
  }

  /**
   * Sizes the separator diameter based on the current flow conditions and design K-factor. Uses the Souders-Brown
   * equation to calculate the required diameter.
   *
   * <p>
   * If no liquid phase is present, a default liquid density of 1000 kg/m³ is assumed for sizing purposes.
   * </p>
   *
   * @param safetyFactor design safety factor (typically 1.1-1.5)
   */
  public void sizeFromFlow(double safetyFactor) {
    if (thermoSystem == null) {
      return;
    }
    thermoSystem.initPhysicalProperties();

    // Get gas density and flow
    double gasDensity;
    double gasVolumeFlow;
    if (thermoSystem.hasPhaseType("gas")) {
      gasDensity = thermoSystem.getPhase("gas").getPhysicalProperties().getDensity();
      gasVolumeFlow = thermoSystem.getPhase("gas").getFlowRate("m3/sec") * safetyFactor;
    } else {
      // No gas phase - cannot size based on gas flow
      return;
    }

    double liqDensity = getDryLiquidDensity();
    if (thermoSystem.hasPhaseType("oil")) {
      liqDensity = thermoSystem.getPhase("oil").getPhysicalProperties().getDensity();
    } else if (thermoSystem.hasPhaseType("aqueous")) {
      liqDensity = thermoSystem.getPhase("aqueous").getPhysicalProperties().getDensity();
    }

    // Max gas velocity from Souders-Brown
    double maxVelocity = designGasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity);

    // Required gas area
    double requiredGasArea = gasVolumeFlow / maxVelocity;

    // Calculate diameter using the orientation-specific gas flow area.
    double gasAreaFraction = orientation.equals("horizontal") ? (1.0 - designLiquidLevelFraction) : 1.0;
    double requiredTotalArea = requiredGasArea / gasAreaFraction;
    double requiredDiameter = Math.sqrt(4.0 * requiredTotalArea / Math.PI);

    boolean lengthSpecified = isSeparatorLengthSpecified();
    setInternalDiameter(requiredDiameter);
    setGeometrySpecified(false, lengthSpecified);
    logger.info("Separator " + getName() + " sized to diameter: " + String.format("%.3f", requiredDiameter) + " m");
  }

  // ==================== AutoSizeable Implementation ====================

  /** Flag indicating if separator has been auto-sized. */
  private boolean autoSized = false;

  /** Minimum default design volume flow in m3/hr for zero flow cases. */
  private static final double MIN_DEFAULT_VOLUME_FLOW = 100.0; // 100 m3/hr

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    // Initialize mechanical design if not already done
    if (separatorMechanicalDesign == null) {
      initMechanicalDesign();
    }

    // Match calcDesign's default standard when no explicit wall or standard has been set.
    if (!separatorMechanicalDesign.isHasSetCompanySpecificDesignStandards()
        && separatorMechanicalDesign.getWallThickness() <= 0.0) {
      separatorMechanicalDesign.setCompanySpecificDesignStandards("default");
    }
    separatorMechanicalDesign.readDesignSpecifications();

    // Then override with safety factor
    separatorMechanicalDesign.setVolumeSafetyFactor(safetyFactor);

    // If user has set a specific K-factor on separator, use it
    // Otherwise use the value from design standards
    if (designGasLoadFactor != DEFAULT_DESIGN_GAS_LOAD_FACTOR) {
      separatorMechanicalDesign.setGasLoadFactor(designGasLoadFactor);
    } else {
      // Use K-factor from design standards, apply to separator for consistency
      designGasLoadFactor = separatorMechanicalDesign.getGasLoadFactor();
    }

    // Check for zero/very low flow and set minimum design values
    double gasFlow = 0.0;
    double liquidFlow = 0.0;
    if (thermoSystem != null) {
      if (thermoSystem.hasPhaseType("gas")) {
        gasFlow = thermoSystem.getPhase("gas").getFlowRate("m3/hr");
      }
      if (thermoSystem.hasPhaseType("oil")) {
        liquidFlow += thermoSystem.getPhase("oil").getFlowRate("m3/hr");
      }
      if (thermoSystem.hasPhaseType("aqueous")) {
        liquidFlow += thermoSystem.getPhase("aqueous").getFlowRate("m3/hr");
      }
    }

    // If both flows are zero or very small, set minimum design values
    boolean hasFlow = gasFlow > 1e-6 || liquidFlow > 1e-6;
    if (!hasFlow) {
      // Set minimum design values for zero-flow separator
      separatorMechanicalDesign.setMaxDesignGassVolumeFlow(MIN_DEFAULT_VOLUME_FLOW);
      separatorMechanicalDesign.setMaxDesignVolumeFlow(MIN_DEFAULT_VOLUME_FLOW);
      logger.info("Separator '{}' has zero flow, using minimum design values", getName());
    }

    // Use mechanical design for complete sizing (diameter, length, wall thickness,
    // etc.)
    // Note: we skip super.calcDesign() to avoid re-reading design specs
    separatorMechanicalDesign.performSizingCalculations();

    // Apply calculated dimensions back to separator
    separatorMechanicalDesign.setDesign();

    // Preserve which constraints were enabled before re-initialization
    java.util.Set<String> enabledConstraints = new java.util.HashSet<String>();
    for (Map.Entry<String, CapacityConstraint> entry : capacityConstraints.entrySet()) {
      if (entry.getValue().isEnabled()) {
        enabledConstraints.add(entry.getKey());
      }
    }

    // Clear capacity constraints to force re-initialization with new design values
    capacityConstraints.clear();
    initializeCapacityConstraints();

    // Restore previously enabled constraints
    for (String constraintName : enabledConstraints) {
      CapacityConstraint constraint = capacityConstraints.get(constraintName);
      if (constraint != null) {
        constraint.setEnabled(true);
      }
    }

    // Enable the gasLoadFactor constraint since autoSize uses K-factor sizing
    CapacityConstraint gasLoadConstraint = capacityConstraints.get("gasLoadFactor");
    if (gasLoadConstraint != null) {
      gasLoadConstraint.setEnabled(true).setDataSource("mechanicalDesign")
          .setSource(CapacityConstraint.ConstraintSource.AUTO_SIZE);
    }

    autoSized = true;
    logger.info("Separator " + getName() + " auto-sized: diameter=" + String.format("%.3f", getInternalDiameter())
        + " m, length=" + String.format("%.3f", getSeparatorLength()) + " m");
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    // Set company standard on mechanical design to load correct design parameters
    if (separatorMechanicalDesign == null) {
      initMechanicalDesign();
    }

    // Set company-specific design standards which triggers database lookup
    separatorMechanicalDesign.setCompanySpecificDesignStandards(company);

    // Read design specifications from database (loads GasLoadFactor, Fg, etc.)
    separatorMechanicalDesign.readDesignSpecifications();

    // Get company-specific K-factor from design standards if available
    if (separatorMechanicalDesign.getDesignStandard().containsKey("separator process design")) {
      double companyKFactor = ((neqsim.process.mechanicaldesign.designstandards.SeparatorDesignStandard) separatorMechanicalDesign
          .getDesignStandard().get("separator process design")).getGasLoadFactor();
      if (companyKFactor > 0) {
        setDesignGasLoadFactor(companyKFactor);
      }
    }

    // Use default safety factor (could also be loaded from TR document)
    double safetyFactor = 1.2;

    // Size using company parameters
    sizeFromFlow(safetyFactor);
    autoSized = true;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /**
   * Reports the two independent gas screens even if excluded from aggregate utilization.
   *
   * @return area bases, activation and HLL operating margin
   */
  private Map<String, Object> gasRatingBasis() {
    Map<String, Object> basis = new LinkedHashMap<>();
    if (separatorMechanicalDesign != null) {
      basis.put("lastGeometryCalculation", separatorMechanicalDesign.getLastGeometryCalculation());
    }
    CapacityConstraint normal = capacityConstraints.get("gasLoadFactor");
    CapacityConstraint hll = capacityConstraints.get("kValue");
    basis.put("capacityConstraintsEnabled",
        capacityConstraints.values().stream().anyMatch(CapacityConstraint::isEnabled));
    basis.put("gasLoadFactorEnabled", normal != null && normal.isEnabled());
    if (normal != null) {
      basis.put("gasLoadFactorLimit_mps", normal.getApplicableLimit());
      basis.put("gasLoadFactorSource", normal.getApplicableLimitSource());
    }
    basis.put("gasLoadFactorBasis",
        "horizontal".equals(orientation)
            ? (operatingLevelSpecified ? "operating liquid height" : "design liquid area fraction")
            : "full cross section");
    basis.put("gasArea_m2", gasAreaForRating());
    basis.put("hllKEnabled", hll != null && hll.isEnabled());
    if (hll != null && thermoSystem != null && thermoSystem.hasPhaseType("gas")
        && thermoSystem.getNumberOfPhases() > 1) {
      double height = highLiquidLevelForRating();
      double limit = hll.getApplicableLimit();
      double k = calcKValue(height);
      basis.put("hllHeight_m", height);
      basis.put("hllGasArea_m2", calcGasAreaAboveLevel(height));
      basis.put("hllKLimit_mps", limit);
      if (limit > 0.0 && Double.isFinite(k / limit)) {
        basis.put("hllKUtilization", k / limit);
      }
      basis.put("hllKExceeded", k > limit);
    }
    return basis;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Separator Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");
    sb.append("Internal Diameter: ").append(String.format("%.3f m", getInternalDiameter())).append("\n");
    sb.append("Length: ").append(String.format("%.3f m", getSeparatorLength())).append("\n");
    sb.append("Design K-factor: ").append(String.format("%.4f m/s", designGasLoadFactor)).append("\n");
    sb.append("Orientation: ").append(orientation).append("\n");

    if (thermoSystem != null && thermoSystem.hasPhaseType("gas")) {
      thermoSystem.initPhysicalProperties();
      double gasDensity = thermoSystem.getPhase("gas").getPhysicalProperties().getDensity();

      double liqDensity = getDryLiquidDensity();
      if (thermoSystem.hasPhaseType("oil")) {
        liqDensity = thermoSystem.getPhase("oil").getPhysicalProperties().getDensity();
      } else if (thermoSystem.hasPhaseType("aqueous")) {
        liqDensity = thermoSystem.getPhase("aqueous").getPhysicalProperties().getDensity();
      }

      double gasVolumeFlow = thermoSystem.getPhase("gas").getFlowRate("m3/hr");
      double maxVelocity = designGasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity);
      double actualVelocity = gasVolumeFlow / 3600.0 / gasAreaForRating();

      sb.append("\n--- Operating Conditions ---\n");
      sb.append("Gas Volume Flow: ").append(String.format("%.1f m3/hr", gasVolumeFlow)).append("\n");
      sb.append("Gas Density: ").append(String.format("%.2f kg/m3", gasDensity)).append("\n");
      sb.append("Liquid Density: ").append(String.format("%.2f kg/m3", liqDensity));
      if (!thermoSystem.hasPhaseType("oil") && !thermoSystem.hasPhaseType("aqueous")) {
        sb.append(" (assumed - no liquid phase)");
      }
      sb.append("\n");
      sb.append("Max Gas Velocity: ").append(String.format("%.3f m/s", maxVelocity)).append("\n");
      sb.append("Actual Gas Velocity: ").append(String.format("%.3f m/s", actualVelocity)).append("\n");
      sb.append("K-factor Utilization: ").append(String.format("%.1f%%", actualVelocity / maxVelocity * 100))
          .append("\n");
    }

    for (Map.Entry<String, Object> basis : gasRatingBasis().entrySet()) {
      sb.append(basis.getKey()).append(": ").append(basis.getValue()).append("\n");
    }
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("equipmentName", getName());
    report.put("autoSized", autoSized);
    report.put("internalDiameter_m", getInternalDiameter());
    report.put("length_m", getSeparatorLength());
    report.put("designKFactor_mps", designGasLoadFactor);
    report.put("orientation", orientation);

    if (thermoSystem != null && thermoSystem.hasPhaseType("gas")) {
      thermoSystem.initPhysicalProperties();
      double gasDensity = thermoSystem.getPhase("gas").getPhysicalProperties().getDensity();

      double liqDensity = getDryLiquidDensity();
      boolean liquidDensityAssumed = true;
      if (thermoSystem.hasPhaseType("oil")) {
        liqDensity = thermoSystem.getPhase("oil").getPhysicalProperties().getDensity();
        liquidDensityAssumed = false;
      } else if (thermoSystem.hasPhaseType("aqueous")) {
        liqDensity = thermoSystem.getPhase("aqueous").getPhysicalProperties().getDensity();
        liquidDensityAssumed = false;
      }

      double gasVolumeFlow = thermoSystem.getPhase("gas").getFlowRate("m3/hr");
      double maxVelocity = designGasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity);
      double actualVelocity = gasVolumeFlow / 3600.0 / gasAreaForRating();

      report.put("gasVolumeFlow_m3hr", gasVolumeFlow);
      report.put("gasDensity_kgm3", gasDensity);
      report.put("liquidDensity_kgm3", liqDensity);
      report.put("liquidDensityAssumed", liquidDensityAssumed);
      report.put("maxGasVelocity_mps", maxVelocity);
      if (Double.isFinite(actualVelocity) && maxVelocity > 0.0) {
        report.put("actualGasVelocity_mps", actualVelocity);
        report.put("kFactorUtilization", actualVelocity / maxVelocity);
      }
    }

    report.putAll(gasRatingBasis());
    return new GsonBuilder().setPrettyPrinting().create().toJson(report);
  }

  /**
   * Initializes separator dimensions from mechanical design calculations. This uses the mechanical design module to
   * size the separator based on flow.
   */
  public void initDesignFromFlow() {
    if (separatorMechanicalDesign == null) {
      initMechanicalDesign();
    }
    separatorMechanicalDesign.calcDesign();
    separatorMechanicalDesign.setDesign();

    // Copy design parameters back to separator
    this.designGasLoadFactor = separatorMechanicalDesign.getGasLoadFactor();
  }

  /**
   * Getter for the field <code>orientation</code>.
   *
   * @return the orientation
   */
  public String getOrientation() {
    return orientation;
  }

  /**
   * Setter for the field <code>orientation</code>.
   *
   * @param orientation the orientation to set
   */
  public void setOrientation(String orientation) {
    double levelFraction = getLiquidLevel();
    if (orientation != null) {
      this.orientation = orientation;
      this.orientationExplicitlySet = true;
    }
    this.liquidLevel = clampLiquidHeight(levelFraction * getMaxLiquidHeight());
    updateHoldupVolumes();
  }

  /**
   * Calculates both gas and liquid fluid section areas for horizontal separators. Results can be used for volume
   * calculation, gas superficial velocity, and settling time.
   *
   * @param level current liquid level inside the separator [m]
   * @return separator liquid area.
   */
  public double liquidArea(double level) {
    double lArea = 0;

    if (level <= 0) {
      return 0;
    } else if (level >= getInternalDiameter()) {
      return getSepCrossArea();
    }

    if (orientation.equals("horizontal")) {
      if (level < getInternalRadius()) {
        double d = getInternalRadius() - level;
        double theta = Math.acos(d / getInternalRadius());
        double a = getInternalRadius() * Math.sin(theta);
        double triArea = a * d;
        double circArea = theta * Math.pow(getInternalRadius(), 2);
        lArea = circArea - triArea;
        // System.out.printf("Area func: radius %f d %f theta %f a %f area %f\n",
        // getInternalRadius(), d,
        // theta, a, lArea);
      } else if (level > getInternalRadius()) {
        double d = level - getInternalRadius();
        double theta = Math.acos(d / getInternalRadius());
        double a = getInternalRadius() * Math.sin(theta);
        double triArea = a * d;
        double circArea = (Math.PI - theta) * Math.pow(getInternalRadius(), 2);
        lArea = circArea + triArea;
        // System.out.printf("Area func: radius %f d %f theta %f a %f area %f\n",
        // getInternalRadius(), d,
        // theta, a, lArea);
      } else {
        lArea = 0.5 * Math.PI * Math.pow(getInternalRadius(), 2);
      }
    } else if (orientation.equals("vertical")) {
      lArea = getSepCrossArea();
    } else {
      lArea = 0;
    }

    return lArea;
  }

  /**
   * calculates liquid volume based on separator type.
   *
   * @return liquid level in the separator
   */
  public double calcLiquidVolume() {
    double lVolume = 0.0;

    if (orientation.equals("horizontal")) {
      lVolume = liquidArea(liquidLevel) * getSeparatorLength();
      // System.out.printf("from function: LVL %f Area %f\n", liquidLevel,
      // liquidArea(liquidLevel));
    } else if (orientation.equals("vertical")) {
      lVolume = getSepCrossArea() * liquidLevel;
    } else {
      lVolume = 0;
    }

    return lVolume;
  }

  /**
   * Keeps cached gas/liquid holdup volumes aligned with current geometry and level.
   */
  private void updateHoldupVolumes() {
    liquidVolume = calcLiquidVolume();
    enforceHeadspace();
  }

  protected void enforceHeadspace() {
    double rawGasVolume = getSeparatorVolume() - liquidVolume;
    double minGasVolume = getMinGasVolume();
    if (rawGasVolume < minGasVolume) {
      gasVolume = Math.max(minGasVolume, 0.0);
      if (getSeparatorVolume() > 0.0) {
        double adjustedLiquidVolume = Math.max(getSeparatorVolume() - gasVolume, 0.0);
        if (Math.abs(adjustedLiquidVolume - liquidVolume) > 1.0e-12) {
          liquidLevel = levelFromVolume(adjustedLiquidVolume);
          liquidVolume = calcLiquidVolume();
        } else {
          liquidVolume = adjustedLiquidVolume;
        }
      }
    } else {
      gasVolume = rawGasVolume;
    }
  }

  /**
   * Returns the maximum liquid height [m] that the vessel can hold, i.e. the full extent of the liquid space in the
   * direction the level is measured. For a horizontal separator this is the internal diameter; for a vertical
   * separator/scrubber it is the tan-tan length (falling back to the internal diameter when the length has not been
   * set). This is the physical upper bound for water/oil level readings and level-transmitter ranges.
   *
   * @return maximum liquid height in metres
   */
  public double getMaxLiquidHeight() {
    if ("vertical".equalsIgnoreCase(orientation)) {
      return getSeparatorLength() > 0.0 ? getSeparatorLength() : getInternalDiameter();
    }
    return getInternalDiameter();
  }

  /**
   * Returns the minimum gas space required by the existing vessel geometry policy.
   *
   * @return minimum gas volume in cubic meters
   */
  protected double getMinGasVolume() {
    if (getSeparatorVolume() <= 0.0) {
      return 0.0;
    }
    double candidate = Math.max(getSeparatorVolume() * MIN_HEADSPACE_FRACTION, MIN_HEADSPACE_VOLUME);
    if (candidate >= getSeparatorVolume()) {
      return 0.5 * getSeparatorVolume();
    }
    return candidate;
  }

  private double clampLiquidHeight(double height) {
    double maxHeight = getMaxLiquidHeight();
    if (maxHeight <= 0.0) {
      return 0.0;
    }
    if (Double.isNaN(height)) {
      return 0.0;
    }
    double clamped = Math.max(0.0, Math.min(height, maxHeight));
    if (clamped >= maxHeight) {
      double epsilon = Math.max(maxHeight * 1.0e-6, 1.0e-6);
      clamped = Math.max(0.0, maxHeight - epsilon);
    }
    return clamped;
  }

  /**
   * Calculates the total inner surface area of the separator, including shell and heads.
   *
   * @return inner surface area in square meters
   */
  public double getInnerSurfaceArea() {
    if (getInternalRadius() <= 0.0 || getSeparatorLength() <= 0.0) {
      return 0.0;
    }
    double shellArea = 2.0 * Math.PI * getInternalRadius() * getSeparatorLength();
    double headArea = 2.0 * getSepCrossArea();
    return shellArea + headArea;
  }

  /**
   * Estimates the wetted inner surface area based on current liquid level and orientation.
   *
   * <p>
   * For horizontal separators, the wetted area uses the circular segment defined by the liquid level to apportion the
   * cylindrical shell and head areas. For vertical separators, the wetted area is the side area up to the current level
   * plus the bottom head.
   *
   * @return wetted area in square meters
   */
  public double getWettedArea() {
    if (getInternalRadius() <= 0.0 || getSeparatorLength() <= 0.0) {
      return 0.0;
    }

    if (orientation.equalsIgnoreCase("horizontal")) {
      double level = clampLiquidHeight(liquidLevel);
      if (level <= 0.0) {
        return 0.0;
      }

      double r = getInternalRadius();
      double cappedLevel = Math.min(level, 2.0 * r);
      double theta = 2.0 * Math.acos((r - cappedLevel) / r); // central angle of liquid segment

      double wettedShellArea = r * theta * getSeparatorLength(); // arc length * length
      double wettedHeadArea = 2.0 * liquidArea(cappedLevel);
      return wettedShellArea + wettedHeadArea;
    }

    if (orientation.equalsIgnoreCase("vertical")) {
      double level = clampLiquidHeight(liquidLevel);
      if (level <= 0.0) {
        return 0.0;
      }

      double wettedShellArea = 2.0 * Math.PI * getInternalRadius() * level;
      double wettedHeadArea = getSepCrossArea(); // bottom head is always wetted when level > 0
      if (level >= getSeparatorLength()) {
        wettedHeadArea += getSepCrossArea(); // top head becomes wetted when full
      }
      return wettedShellArea + wettedHeadArea;
    }

    return 0.0;
  }

  /**
   * Estimates the unwetted (dry) area as the remaining inner area not in contact with liquid.
   *
   * @return unwetted area in square meters
   */
  public double getUnwettedArea() {
    double wetted = getWettedArea();
    double total = getInnerSurfaceArea();
    if (total <= 0.0) {
      return 0.0;
    }
    return Math.max(total - wetted, 0.0);
  }

  /**
   * Evaluates fire exposure using the separator geometry and process conditions.
   *
   * @param config fire scenario configuration
   * @return aggregated fire exposure result
   */
  public SeparatorFireExposure.FireExposureResult evaluateFireExposure(
      SeparatorFireExposure.FireScenarioConfig config) {
    return SeparatorFireExposure.evaluate(this, config);
  }

  /**
   * Evaluates fire exposure using separator geometry and process conditions while accounting for flare radiation based
   * on the real flaring heat duty.
   *
   * @param config fire scenario configuration
   * @param flare flare supplying heat duty and radiation parameters
   * @param flareGroundDistanceM horizontal distance from flare base to separator [m]
   * @return aggregated fire exposure result
   */
  public SeparatorFireExposure.FireExposureResult evaluateFireExposure(SeparatorFireExposure.FireScenarioConfig config,
      neqsim.process.equipment.flare.Flare flare, double flareGroundDistanceM) {
    return SeparatorFireExposure.evaluate(this, config, flare, flareGroundDistanceM);
  }

  /**
   * Estimates liquid level based on volume for horizontal separators using bisection method. Vertical separators too.
   * tol and maxIter are bisection loop parameters.
   *
   * @param volumeTarget desired liquid volume to be held in the separator [m3]
   * @return liquid level in the separator
   */
  public double levelFromVolume(double volumeTarget) {
    double tol = 1e-4;
    int maxIter = 100;

    double headspace = getMinGasVolume();
    double maxLiquidVolume = getSeparatorVolume() > 0.0 ? Math.max(getSeparatorVolume() - headspace, 0.0) : 0.0;
    double limitedVolume = Math.max(0.0, Math.min(volumeTarget, maxLiquidVolume));

    double a = 0.0;
    double b = getInternalDiameter();

    if (orientation.equalsIgnoreCase("horizontal")) {
      if (getInternalDiameter() <= 0.0) {
        return 0.0;
      }

      if (getSeparatorLength() <= 0.0) {
        return 0.0;
      }

      double areaTarget = limitedVolume / getSeparatorLength();

      double fa = liquidArea(a) - areaTarget;
      double fb = liquidArea(b) - areaTarget;

      if (Math.abs(fa) < tol) {
        return a;
      }

      if (Math.abs(fb) < tol) {
        return b;
      }

      if (fa * fb > 0) {
        throw new IllegalArgumentException("No root in interval — check volumeTarget");
      }

      double h = 0.0;

      for (int i = 0; i < maxIter; i++) {
        h = 0.5 * (a + b);
        double fh = liquidArea(h) - areaTarget;

        if (Math.abs(fh) < tol) {
          return h;
        }

        if (fa * fh < 0) {
          b = h;
          fb = fh;
        } else {
          a = h;
          fa = fh;
        }
      }

      return 0.5 * (a + b);
    } else if (orientation.equalsIgnoreCase("vertical")) {
      if (getSepCrossArea() <= 0.0) {
        return 0.0;
      }

      return clampLiquidHeight(limitedVolume / getSepCrossArea());
    } else {
      return 0.0;
    }
  }

  /**
   * Returns the separator tan-tan length [m]. The value is stored in the MechanicalDesign (single source of truth).
   *
   * @return separator length in metres
   */

  public double getSeparatorLength() {
    return separatorMechanicalDesign != null ? separatorMechanicalDesign.getTantanLength() : 0.0;
  }

  /**
   * Sets the separator tan-tan length [m]. The value is stored in the MechanicalDesign (single source of truth).
   *
   * @param length the separator length to set [m]
   */
  public void setSeparatorLength(double length) {
    double levelFraction = getLiquidLevel();
    if (separatorMechanicalDesign != null) {
      separatorMechanicalDesign.setTantanLength(length);
    }
    specifiedSeparatorLength = length;
    this.liquidLevel = clampLiquidHeight(levelFraction * getMaxLiquidHeight());
    updateHoldupVolumes();
  }

  /**
   * Sets the weir height in meters. Liquid overflows the weir to the outlet. The liquid outlet flow is modelled as
   * Francis weir flow: Q = Cw * Lw * h_ow^1.5 where h_ow is the liquid height above the weir.
   *
   * @param height weir height in meters (must be positive, less than internal diameter)
   */
  public void setWeirHeight(double height) {
    this.weirHeight = Math.max(0.0, Math.min(height, getInternalDiameter()));
  }

  /**
   * Gets the weir height in meters.
   *
   * @return the weir height
   */
  public double getWeirHeight() {
    return weirHeight;
  }

  /**
   * Sets the weir length (crest length) in meters.
   *
   * @param length the weir crest length in meters
   */
  public void setWeirLength(double length) {
    this.weirLength = Math.max(0.0, length);
  }

  /**
   * Gets the weir length in meters.
   *
   * @return the weir length
   */
  public double getWeirLength() {
    return weirLength;
  }

  /**
   * Sets the boot (sump) volume in cubic meters. The boot is used for water or heavy liquid collection below the main
   * separator body.
   *
   * @param volume boot volume in m3
   */
  public void setBootVolume(double volume) {
    this.bootVolume = Math.max(0.0, volume);
  }

  /**
   * Gets the boot volume in cubic meters.
   *
   * @return the boot volume
   */
  public double getBootVolume() {
    return bootVolume;
  }

  /**
   * Sets the mist eliminator pressure drop coefficient. The pressure drop across the mist eliminator is calculated as
   * dP = coeff * 0.5 * rho_gas * v_gas^2.
   *
   * @param coefficient the pressure drop coefficient (dimensionless)
   */
  public void setMistEliminatorDpCoeff(double coefficient) {
    this.mistEliminatorDpCoeff = Math.max(0.0, coefficient);
  }

  /**
   * Gets the mist eliminator pressure drop coefficient.
   *
   * @return the pressure drop coefficient
   */
  public double getMistEliminatorDpCoeff() {
    return mistEliminatorDpCoeff;
  }

  /**
   * Sets the mist eliminator thickness in meters.
   *
   * @param thickness the mist eliminator pad thickness in meters
   */
  public void setMistEliminatorThickness(double thickness) {
    this.mistEliminatorThickness = Math.max(0.0, thickness);
  }

  /**
   * Gets the mist eliminator thickness in meters.
   *
   * @return the thickness in meters
   */
  public double getMistEliminatorThickness() {
    return mistEliminatorThickness;
  }

  /**
   * Calculates the liquid overflow rate over the weir using the Francis weir formula. Q = Cw * Lw * h_ow^1.5 where Cw
   * is the weir coefficient (1.84 for SI units), Lw is the weir crest length, and h_ow is the liquid height above the
   * weir.
   *
   * @return the volumetric overflow rate in m3/s, or 0 if liquid is below the weir
   */
  public double getWeirOverflowRate() {
    if (weirHeight <= 0.0 || weirLength <= 0.0) {
      return 0.0;
    }
    double howOver = liquidLevel - weirHeight;
    if (howOver <= 0.0) {
      return 0.0;
    }
    double cw = 1.84; // Francis weir coefficient for SI units
    return cw * weirLength * Math.pow(howOver, 1.5);
  }

  /**
   * Calculates the mist eliminator pressure drop in Pascal based on the current gas velocity and density.
   *
   * @return pressure drop in Pa, or 0 if no mist eliminator is configured
   */
  public double getMistEliminatorPressureDrop() {
    if (mistEliminatorDpCoeff <= 0.0) {
      return 0.0;
    }
    if (thermoSystem == null || !thermoSystem.hasPhaseType("gas")) {
      return 0.0;
    }
    double rhoGas = thermoSystem.getPhase("gas").getDensity("kg/m3");
    double gasVol = gasVolume > 0 ? gasVolume : getSeparatorVolume() * 0.5;
    double crossArea = getSepCrossArea();
    if (crossArea <= 0 || gasVol <= 0) {
      return 0.0;
    }
    double gasFlowRate = gasOutStream.getThermoSystem().getFlowRate("m3/sec");
    double vGas = gasFlowRate / crossArea;
    return mistEliminatorDpCoeff * 0.5 * rhoGas * vGas * vGas;
  }

  /**
   * Getter for the field <code>separatorSection</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.separator.sectiontype.SeparatorSection} object
   */
  public SeparatorSection getSeparatorSection(int i) {
    return separatorSection.get(i);
  }

  /**
   * Getter for the field <code>separatorSection</code>.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.separator.sectiontype.SeparatorSection} object
   */
  public SeparatorSection getSeparatorSection(String name) {
    for (SeparatorSection sec : separatorSection) {
      if (sec.getName().equals(name)) {
        return sec;
      }
    }
    // System.out.println("no section with name: " + name + " found.....");
    return null;
  }

  /**
   * getSeparatorSections.
   *
   * @return a {@link java.util.ArrayList} object
   */
  public ArrayList<SeparatorSection> getSeparatorSections() {
    return separatorSection;
  }

  /**
   * addSeparatorSection.
   *
   * @param name a {@link java.lang.String} object
   * @param type a {@link java.lang.String} object
   */
  public void addSeparatorSection(String name, String type) {
    if (type.equalsIgnoreCase("vane")) {
      separatorSection.add(new SeparatorSection(name, type, this));
    } else if (type.equalsIgnoreCase("meshpad")) {
      separatorSection.add(new MeshSection(name, type, this));
    } else if (type.equalsIgnoreCase("manway")) {
      separatorSection.add(new ManwaySection(name, type, this));
    } else if (type.equalsIgnoreCase("valve")) {
      separatorSection.add(new ValveSection(name, type, this));
    } else if (type.equalsIgnoreCase("nozzle")) {
      separatorSection.add(new NozzleSection(name, type, this));
    } else {
      separatorSection.add(new SeparatorSection(name, type, this));
    }
  }

  /**
   * Getter for the field <code>designLiquidLevelFraction</code>.
   *
   * <p>
   * The fraction of the vessel cross-sectional area occupied by liquid at design conditions. It derates the gas area
   * for a horizontal separator; a vertical separator uses the full cross-section for gas flow and is therefore
   * unaffected.
   * </p>
   *
   * @return the design liquid level fraction (0.0 to 1.0)
   */
  public double getDesignLiquidLevelFraction() {
    return designLiquidLevelFraction;
  }

  /**
   * Setter for the field <code>designLiquidLevelFraction</code>.
   *
   * <p>
   * Used for horizontal design sizing and as the rating basis until {@link #setLiquidLevel(double)} supplies an
   * operating height. Vertical separators use the full cross-section for gas flow.
   * </p>
   *
   * @param designLiquidLevelFraction fraction of the cross-sectional area occupied by liquid at design conditions, in
   * the range 0.0 to 1.0
   */
  public void setDesignLiquidLevelFraction(double designLiquidLevelFraction) {
    this.designLiquidLevelFraction = designLiquidLevelFraction;
  }

  /** {@inheritDoc} */
  @Override
  public double getPressure() {
    return getThermoSystem().getPressure();
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    double entrop = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      // The method argument is an entropy unit, so use an explicit flow unit for screening.
      if (inletStreamMixer.getStream(i).getFlowRate("kg/sec") > 1e-10) {
        inletStreamMixer.getStream(i).getFluid().init(3);
        entrop += inletStreamMixer.getStream(i).getFluid().getEntropy();
      }
    }

    double liquidEntropy = 0.0;
    if (thermoSystem.hasPhaseType("aqueous") || thermoSystem.hasPhaseType("oil")) {
      try {
        getLiquidOutStream().getThermoSystem().init(3);
        liquidEntropy = getLiquidOutStream().getThermoSystem().getEntropy();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
      }
    }

    double gasEntropy = 0.0;
    if (thermoSystem.hasPhaseType("gas")) {
      getGasOutStream().getThermoSystem().init(3);
      gasEntropy = getGasOutStream().getThermoSystem().getEntropy();
    }

    return liquidEntropy + gasEntropy - entrop;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double residual = getHeldBackMercuryFlow(unit);
    for (StreamInterface outlet : getOutletStreams()) {
      residual += outlet.getFlowRate(unit);
    }
    for (StreamInterface inlet : getInletStreams()) {
      residual -= inlet.getFlowRate(unit);
    }
    return residual;
  }

  /**
   * Get the free mercury held back in the vessel for use in a mass balance.
   *
   * @param unit flow unit of the mass balance
   * @return accumulation rate of free mercury in the unit, zero when no free mercury is held back or the unit is not
   * supported by {@link #getFreeMercuryAccumulationRate(String)}
   */
  protected double getHeldBackMercuryFlow(String unit) {
    if (freeMercuryAccumulationMoles <= 0.0) {
      return 0.0;
    }
    try {
      return getFreeMercuryAccumulationRate(unit);
    } catch (IllegalArgumentException ex) {
      logger.debug("free mercury not included in the mass balance in unit {}", unit);
      return 0.0;
    }
  }

  /**
   * Choose whether mercury above its solubility in the fluid phases is separated and held back in the vessel.
   *
   * <p>
   * When enabled, the steady-state calculation finds the mercury that the gas, oil and aqueous phases cannot dissolve
   * with {@link MercuryPhaseEquilibrium}. That mercury, liquid above 234.321 K and solid below, stays in the vessel:
   * the outlet streams leave saturated with mercury and the held back amount is given by
   * {@link #getFreeMercuryAccumulationRate(String)}. Results are unchanged when the fluid has no mercury or dissolves
   * all of it. The option is not used in transient calculations.
   * </p>
   *
   * @param freeMercuryAccumulation true to hold back free mercury in the vessel
   */
  public void setFreeMercuryAccumulation(boolean freeMercuryAccumulation) {
    this.freeMercuryAccumulation = freeMercuryAccumulation;
    freeMercuryAccumulationMoles = 0.0;
    freeMercuryState = "none";
    invalidateRunCache();
  }

  /**
   * Check whether free mercury is separated and held back in the vessel.
   *
   * @return true when the option is enabled
   */
  public boolean isFreeMercuryAccumulation() {
    return freeMercuryAccumulation;
  }

  /**
   * Get the state of the free mercury held back in the vessel in the last steady-state calculation.
   *
   * @return "none", "liquid" or "solid"
   */
  public String getFreeMercuryState() {
    return freeMercuryState;
  }

  /**
   * Get the rate at which free mercury is held back in the vessel in the last steady-state calculation.
   *
   * @param unit "mole/sec", "mole/hr", "kg/sec", "kg/min", "kg/hr", "kg/day", "kg/yr", "g/sec", "g/hr", "g/day" or
   * "g/yr"
   * @return accumulation rate of free mercury, zero when the option is disabled or no free mercury forms
   * @throws IllegalArgumentException if the unit is not supported
   */
  public double getFreeMercuryAccumulationRate(String unit) {
    return MercuryPhaseEquilibrium.convertMercuryFlow(freeMercuryAccumulationMoles, freeMercuryMolarMass, unit);
  }

  /**
   * Make the next steady-state calculation recalculate the outlets even when the inlet is unchanged.
   */
  protected void invalidateRunCache() {
    lastEnthalpy = Double.NaN;
  }

  /**
   * Take the mercury that the fluid phases cannot dissolve out of the flashed separator fluid.
   *
   * <p>
   * Does nothing unless {@link #setFreeMercuryAccumulation(boolean)} is enabled and the fluid holds mercury together
   * with other components. The flashed fluid is replaced only when free mercury forms, so that the ordinary flash
   * result is kept in all other cases.
   * </p>
   */
  protected void separateFreeMercury() {
    if (!freeMercuryAccumulation) {
      // Ordinary calculation: no mercury work.
      return;
    }
    freeMercuryAccumulationMoles = 0.0;
    freeMercuryState = "none";
    if (thermoSystem2 == null || !thermoSystem2.getPhase(0).hasComponent(MercuryPhaseEquilibrium.MERCURY)
        || thermoSystem2.getPhase(0).getNumberOfComponents() < 2
        || thermoSystem2.getPhase(0).getComponent(MercuryPhaseEquilibrium.MERCURY).getNumberOfmoles() <= 0.0) {
      return;
    }
    try {
      MercuryPhaseEquilibrium equilibrium = new MercuryPhaseEquilibrium(thermoSystem2);
      equilibrium.run();
      if (!equilibrium.hasFreeMercury()) {
        return;
      }
      SystemInterface saturatedFluid = equilibrium.getFluid();
      saturatedFluid.setMultiPhaseCheck(thermoSystem2.doMultiPhaseCheck());
      saturatedFluid.initProperties();
      freeMercuryMolarMass = saturatedFluid.getPhase(0).getComponent(MercuryPhaseEquilibrium.MERCURY).getMolarMass();
      freeMercuryAccumulationMoles = equilibrium.getFreeMercuryMoles();
      freeMercuryState = equilibrium.getFreeMercuryState();
      thermoSystem2 = saturatedFluid;
    } catch (RuntimeException ex) {
      logger.warn("free mercury was not separated in {}: {}", getName(), ex.getMessage());
    }
  }

  /**
   * getFeedStream.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getFeedStream() {
    return inletStreamMixer.getOutletStream();
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new SeparatorResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    SeparatorResponse res = new SeparatorResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * Set heat input to the separator (e.g., from flare radiation, external heating).
   *
   * @param heatInput heat duty in watts
   */
  @Override
  public void setHeatInput(double heatInput) {
    this.heatInput = heatInput;
    this.heatInputUnit = "W";
    this.setHeatInput = true;
  }

  /**
   * Set heat input to the separator with specified unit.
   *
   * @param heatInput heat duty value
   * @param unit heat duty unit (W, kW, MW, J/s, etc.)
   */
  @Override
  public void setHeatInput(double heatInput, String unit) {
    this.heatInputUnit = unit;
    // Convert to watts for internal calculations
    switch (unit.toLowerCase()) {
    case "kw":
      this.heatInput = heatInput * 1000.0;
      break;
    case "mw":
      this.heatInput = heatInput * 1.0e6;
      break;
    case "j/s":
    case "w":
    default:
      this.heatInput = heatInput;
      break;
    }
    this.setHeatInput = true;
  }

  /**
   * Set heat duty (alias for setHeatInput).
   *
   * @param heatDuty heat duty in watts
   */
  public void setHeatDuty(double heatDuty) {
    setHeatInput(heatDuty);
  }

  /**
   * Set heat duty with unit (alias for setHeatInput).
   *
   * @param heatDuty heat duty value
   * @param unit heat duty unit
   */
  public void setHeatDuty(double heatDuty, String unit) {
    setHeatInput(heatDuty, unit);
  }

  /**
   * Set heat duty (alias preserved for compatibility with energy-stream style naming).
   *
   * @param heatDuty heat duty in watts
   */
  public void setDuty(double heatDuty) {
    setHeatInput(heatDuty);
  }

  /**
   * Set heat duty with unit (alias preserved for compatibility with energy-stream style naming).
   *
   * @param heatDuty heat duty value
   * @param unit heat duty unit
   */
  public void setDuty(double heatDuty, String unit) {
    setHeatInput(heatDuty, unit);
  }

  /**
   * Get heat input in watts.
   *
   * @return heat input in watts
   */
  @Override
  public double getHeatInput() {
    return heatInput;
  }

  /**
   * Get heat input in specified unit.
   *
   * @param unit desired unit (W, kW, MW)
   * @return heat input in specified unit
   */
  @Override
  public double getHeatInput(String unit) {
    switch (unit.toLowerCase()) {
    case "kw":
      return heatInput / 1000.0;
    case "mw":
      return heatInput / 1.0e6;
    case "j/s":
    case "w":
    default:
      return heatInput;
    }
  }

  /**
   * Get heat duty (alias for getHeatInput).
   *
   * @return heat duty in watts
   */
  public double getHeatDuty() {
    return getHeatInput();
  }

  /**
   * Get heat duty in specified unit.
   *
   * @param unit desired unit
   * @return heat duty in specified unit
   */
  public double getHeatDuty(String unit) {
    return getHeatInput(unit);
  }

  /**
   * Check if heat input is set.
   *
   * @return true if heat input is explicitly set
   */
  @Override
  public boolean isSetHeatInput() {
    return setHeatInput;
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit) {
    return getExergyChange(unit, 288.15);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For separators, capacity duty is defined as the gas outlet volumetric flow rate in m³/hr. This is used in
   * conjunction with {@link #getCapacityMax()} for bottleneck analysis via
   * {@link neqsim.process.processmodel.ProcessSystem#getBottleneck()}.
   * </p>
   *
   * @return gas outlet flow rate in m³/hr
   */
  @Override
  public double getCapacityDuty() {
    return getGasOutStream().getFlowRate("m3/hr");
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For separators, maximum capacity is defined by the mechanical design's maximum gas volume flow in m³/hr. If not
   * set, the value is the Souders-Brown gas rate {@code K * sqrt((rhoL - rhoG) / rhoG) * gasArea * 3600}, the same
   * basis as {@link #getCapacityUtilization()}. Returns 0 when that rate cannot be calculated.
   * </p>
   *
   * @return maximum design gas volume flow in m³/hr
   * @see neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign#getMaxDesignGassVolumeFlow()
   */
  @Override
  public double getCapacityMax() {
    double mechMax = getMechanicalDesign().getMaxDesignGassVolumeFlow();
    if (mechMax > 1e-12) {
      return mechMax;
    }
    // Fall back to gas load factor based capacity if mechanical design not set
    if (designGasLoadFactor > 0 && getInternalDiameter() > 0) {
      double maxFlow = getMaxAllowableGasFlowRate();
      if (maxFlow > 0.0 && maxFlow < Double.MAX_VALUE) {
        return maxFlow * 3600.0; // m3/s to m3/hr
      }
    }
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns state vector containing:
   * <ul>
   * <li>pressure - Separator pressure [bar]</li>
   * <li>temperature - Separator temperature [K]</li>
   * <li>liquid_level - Liquid level fraction [0-1]</li>
   * <li>gas_density - Gas phase density [kg/m³]</li>
   * <li>liquid_density - Liquid phase density [kg/m³]</li>
   * <li>gas_flow - Gas outlet flow [kg/s]</li>
   * <li>liquid_flow - Liquid outlet flow [kg/s]</li>
   * <li>gas_load_factor - Gas load factor [-]</li>
   * </ul>
   */
  @Override
  public StateVector getStateVector() {
    StateVector state = new StateVector();

    // Basic thermodynamic state
    state.add("pressure", getPressure(), 0.0, 200.0, "bar");
    state.add("temperature", getTemperature(), 200.0, 500.0, "K");

    // Level
    state.add("liquid_level", getLiquidLevel(), 0.0, 1.0, "fraction");

    // Phase properties
    if (thermoSystem != null) {
      if (thermoSystem.hasPhaseType("gas")) {
        state.add("gas_density", thermoSystem.getPhase("gas").getDensity("kg/m3"), 0.0, 300.0, "kg/m3");
      }
      if (thermoSystem.hasPhaseType("oil")) {
        state.add("liquid_density", thermoSystem.getPhase("oil").getDensity("kg/m3"), 400.0, 1000.0, "kg/m3");
      } else if (thermoSystem.hasPhaseType("aqueous")) {
        state.add("liquid_density", thermoSystem.getPhase("aqueous").getDensity("kg/m3"), 900.0, 1100.0, "kg/m3");
      }
    }

    // Flow rates
    if (gasOutStream != null) {
      state.add("gas_flow", gasOutStream.getFlowRate("kg/sec"), 0.0, 100.0, "kg/s");
    }
    if (liquidOutStream != null) {
      state.add("liquid_flow", liquidOutStream.getFlowRate("kg/sec"), 0.0, 100.0, "kg/s");
    }

    // Performance indicator
    state.add("gas_load_factor", getGasLoadFactor(), 0.0, 2.0, "factor");

    return state;
  }

  /*
   * private class SeparatorReport extends Object{ public Double gasLoadFactor; SeparatorReport(){ gasLoadFactor =
   * getGasLoadFactor(); } }
   *
   * public SeparatorReport getReport(){ return this.new SeparatorReport(); }
   */

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the separator setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>At least one inlet stream is connected</li>
   * <li>Separator dimensions are positive</li>
   * <li>Liquid level is within valid range</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name (from interface default)
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Separator has no name",
          "Set separator name in constructor: new Separator(\"MySeparator\")");
    }

    // Check: At least one inlet stream is connected
    if (numberOfInputStreams == 0) {
      result.addError("stream", "No inlet stream connected",
          "Connect inlet stream: separator.setInletStream(stream) or separator.addStream(stream)");
    }

    // Check: Inlet stream has valid fluid
    if (numberOfInputStreams > 0 && thermoSystem == null) {
      result.addError("stream", "Inlet stream has no fluid system",
          "Ensure inlet stream has a valid thermodynamic system");
    }

    // Check: Separator dimensions are positive
    if (getSeparatorLength() <= 0) {
      result.addError("dimensions", "Separator length must be positive: " + getSeparatorLength() + " m",
          "Set positive length: separator.setSeparatorLength(5.0)");
    }

    if (getInternalDiameter() <= 0) {
      result.addError("dimensions", "Separator diameter must be positive: " + getInternalDiameter() + " m",
          "Set positive diameter: separator.setInternalDiameter(1.0)");
    }

    // Check: Liquid level is within valid range (0-1)
    if (liquidLevel < 0 || liquidLevel > getInternalDiameter()) {
      result.addWarning("level",
          "Liquid level may be outside valid range: " + liquidLevel + " m (diameter: " + getInternalDiameter() + " m)",
          "Set liquid level between 0 and separator diameter");
    }

    // Check: Pressure drop is non-negative
    if (pressureDrop < 0) {
      result.addWarning("pressure", "Negative pressure drop: " + pressureDrop + " bar",
          "Pressure drop should typically be >= 0");
    }

    // Check: Efficiency is in valid range
    if (efficiency < 0 || efficiency > 1) {
      result.addError("efficiency", "Efficiency must be between 0 and 1: " + efficiency,
          "Set valid efficiency: separator.setEfficiency(0.95)");
    }

    return result;
  }

  // ==================== CapacityConstrainedEquipment Interface Implementation
  // ====================

  /**
   * Initializes default capacity constraints for this separator.
   *
   * <p>
   * Creates constraints for gas load factor based on the separator's design parameters. Additional constraints like
   * liquid residence time can be added after construction.
   * </p>
   *
   * <p>
   * Note: All separator constraints (gas load factor, K-value, droplet cut size, inlet momentum, retention times) are
   * disabled by default for backwards compatibility with the optimizer. Use {@link #useEquinorConstraints()},
   * {@link #useAPIConstraints()}, or {@link #useAllConstraints()} to enable them explicitly for capacity analysis.
   * </p>
   */
  protected void initializeCapacityConstraints() {
    // Built-in limits are defaults, even when inspired by a named standard.
    // A vessel datasheet basis must be declared explicitly by the caller.
    // Gas load factor constraint (legacy) - disabled by default for backwards
    // compatibility with optimizer which uses getLiquidLevel() for separators.
    // Enable via useGasCapacityConstraints(), useEquinorConstraints(), or
    // useAllConstraints().
    addCapacityConstraint(StandardConstraintType.SEPARATOR_GAS_LOAD_FACTOR.createConstraint()
        .setDesignValue(designGasLoadFactor).setWarningThreshold(0.9).setEnabled(false).setValueSupplier(() -> {
          try {
            return getGasLoadFactor();
          } catch (Exception e) {
            return 0.0;
          }
        }));

    // K-value constraint per TR3500 (limit 0.15 m/s)
    // Disabled by default - enable via useEquinorConstraints() or
    // useAllConstraints()
    addCapacityConstraint(
        StandardConstraintType.SEPARATOR_K_VALUE.createConstraint().setDesignValue(DEFAULT_K_VALUE_LIMIT)
            .setMaxValue(DEFAULT_K_VALUE_LIMIT).setWarningThreshold(0.9).setEnabled(false).setValueSupplier(() -> {
              try {
                return calcKValueAtHLL();
              } catch (Exception e) {
                return 0.0;
              }
            }));

    // Droplet cut size constraint per TR3500 (limit 150 µm)
    // Disabled by default - enable via useEquinorConstraints() or
    // useAllConstraints()
    addCapacityConstraint(StandardConstraintType.SEPARATOR_DROPLET_CUTSIZE.createConstraint()
        .setDesignValue(DEFAULT_DROPLET_CUTSIZE_LIMIT * 1e6).setMaxValue(DEFAULT_DROPLET_CUTSIZE_LIMIT * 1e6)
        .setWarningThreshold(0.9).setEnabled(false).setValueSupplier(() -> {
          try {
            return calcDropletCutSizeAtHLL() * 1e6; // Convert to µm
          } catch (Exception e) {
            return 0.0;
          }
        }));

    // Inlet momentum constraint (limit 16000 Pa)
    // Disabled by default - enable via useEquinorConstraints() or
    // useAllConstraints()
    addCapacityConstraint(StandardConstraintType.SEPARATOR_INLET_MOMENTUM.createConstraint()
        .setDesignValue(DEFAULT_INLET_MOMENTUM_LIMIT).setMaxValue(DEFAULT_INLET_MOMENTUM_LIMIT).setWarningThreshold(0.9)
        .setEnabled(false).setValueSupplier(() -> {
          try {
            return calcInletMomentumFlux();
          } catch (Exception e) {
            return 0.0;
          }
        }));

    // Oil retention time constraint per API 12J (minimum 3 minutes)
    // Note: For retention time, we want ABOVE the minimum, so utilization is
    // inverted: utilization = minValue / currentValue
    // Disabled by default - enable via useEquinorConstraints() or
    // useAllConstraints()
    addCapacityConstraint(StandardConstraintType.SEPARATOR_OIL_RETENTION_TIME.createConstraint()
        .setMinValue(DEFAULT_MIN_OIL_RETENTION_TIME) // Only set minValue for minimum
                                                     // constraints
        .setWarningThreshold(1.2).setEnabled(false) // Warn if close to minimum
        .setValueSupplier(() -> {
          try {
            double retention = calcOilRetentionTime();
            return Double.isInfinite(retention) ? 999.0 : retention;
          } catch (Exception e) {
            return 999.0; // Return high value if no oil
          }
        }));

    // Water retention time constraint per API 12J (minimum 3 minutes)
    // Disabled by default - enable via useEquinorConstraints() or
    // useAllConstraints()
    addCapacityConstraint(StandardConstraintType.SEPARATOR_WATER_RETENTION_TIME.createConstraint()
        .setMinValue(DEFAULT_MIN_WATER_RETENTION_TIME) // Only set minValue for minimum
                                                       // constraints
        .setWarningThreshold(1.2).setEnabled(false).setValueSupplier(() -> {
          try {
            double retention = calcWaterRetentionTime();
            return Double.isInfinite(retention) ? 999.0 : retention;
          } catch (Exception e) {
            return 999.0; // Return high value if no water
          }
        }));
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if ("not_set".equals(constraint.getDataSource())) {
        constraint.setDataSource("default");
      }
    }
  }

  /**
   * Set custom K-value limit for the separator constraint.
   *
   * @param limit K-value limit in m/s (default 0.15 per TR3500)
   */
  public void setKValueLimit(double limit) {
    CapacityConstraint constraint = capacityConstraints.get("kValue");
    if (constraint != null) {
      constraint.setDesignValue(limit).setMaxValue(limit).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Set custom droplet cut size limit for the separator constraint.
   *
   * @param limitMicrons droplet cut size limit in micrometers (default 150 µm per TR3500)
   */
  public void setDropletCutSizeLimit(double limitMicrons) {
    CapacityConstraint constraint = capacityConstraints.get("dropletCutSize");
    if (constraint != null) {
      constraint.setDesignValue(limitMicrons).setMaxValue(limitMicrons).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Set custom inlet momentum limit for the separator constraint.
   *
   * @param limitPa momentum flux limit in Pa (default 16000 Pa per Equinor Revamp)
   */
  public void setInletMomentumLimit(double limitPa) {
    CapacityConstraint constraint = capacityConstraints.get("inletMomentum");
    if (constraint != null) {
      constraint.setDesignValue(limitPa).setMaxValue(limitPa).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Set custom minimum oil retention time for the separator constraint.
   *
   * @param minMinutes minimum oil retention time in minutes (default 3 min per API 12J)
   */
  public void setMinOilRetentionTime(double minMinutes) {
    CapacityConstraint constraint = capacityConstraints.get("oilRetentionTime");
    if (constraint != null) {
      constraint.setDesignValue(Double.MAX_VALUE).setMinValue(minMinutes).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Set custom minimum water retention time for the separator constraint.
   *
   * @param minMinutes minimum water retention time in minutes (default 3 min per API 12J)
   */
  public void setMinWaterRetentionTime(double minMinutes) {
    CapacityConstraint constraint = capacityConstraints.get("waterRetentionTime");
    if (constraint != null) {
      constraint.setDesignValue(Double.MAX_VALUE).setMinValue(minMinutes).setDataSource("equipment")
          .setSource(CapacityConstraint.ConstraintSource.USER_RULE);
    }
  }

  /**
   * Get a summary of all constraint utilizations.
   *
   * @return constraint summary as formatted string
   */
  public String getConstraintSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Separator Constraint Summary: ").append(getName()).append(" ===\n");
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (!constraint.isEnabled()) {
        continue;
      }
      double util = constraint.getUtilization();
      String status = constraint.isViolated() ? "VIOLATED" : (constraint.isNearLimit() ? "WARNING" : "OK");
      sb.append(String.format("%s: %.2f %s (%.1f%% utilization) - %s%n", constraint.getName(),
          constraint.getCurrentValue(), constraint.getUnit(), util * 100, status));
    }
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    return Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (!constraint.isEnabled()) {
        continue;
      }
      double util = constraint.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
        bottleneck = constraint;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      if (!constraint.isEnabled()) {
        continue;
      }
      double util = constraint.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
      }
      // Log constraint details if utilization is unusually high
      if (constraint.isEnabled() && util > 5.0) {
        logger.warn("Separator {} constraint {} has high utilization: {}%, " + "currentValue={}, designValue={}",
            getName(), constraint.getName(), util * 100, constraint.getCurrentValue(), constraint.getDesignValue());
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(CapacityConstraint constraint) {
    if (constraint != null) {
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    capacityConstraints.clear();
  }

  // ==================== Constraint Selection Methods ====================

  /**
   * Enable only the specified constraints by name. All other constraints are removed.
   *
   * <p>
   * Available constraint names:
   * <ul>
   * <li>"gasLoadFactor" - Gas load factor (K-factor)</li>
   * <li>"kValue" - K-value (Souders-Brown) at HLL per TR3500</li>
   * <li>"dropletCutSize" - Droplet cut size per TR3500</li>
   * <li>"inletMomentum" - Inlet nozzle momentum flux</li>
   * <li>"oilRetentionTime" - Oil retention time per API 12J</li>
   * <li>"waterRetentionTime" - Water retention time per API 12J</li>
   * </ul>
   *
   * @param constraintNames names of constraints to enable (all others will be disabled)
   */
  public void useConstraints(String... constraintNames) {
    // Convert to set for efficient lookup
    java.util.Set<String> enabled = new java.util.HashSet<String>(java.util.Arrays.asList(constraintNames));
    // Enable only the requested constraints, disable others
    for (Map.Entry<String, CapacityConstraint> entry : capacityConstraints.entrySet()) {
      entry.getValue().setEnabled(enabled.contains(entry.getKey()));
    }
  }

  /**
   * Enable specific constraints by name (additive - doesn't disable others). Use this to add constraints to the
   * existing set without clearing others.
   *
   * @param constraintNames names of constraints to enable
   */
  public void enableConstraints(String... constraintNames) {
    // Ensure constraints are initialized
    if (capacityConstraints.isEmpty()) {
      initializeCapacityConstraints();
    }
    for (String name : constraintNames) {
      CapacityConstraint constraint = capacityConstraints.get(name);
      if (constraint != null) {
        constraint.setEnabled(true);
      }
    }
  }

  /**
   * Disable specific constraints by name.
   *
   * @param constraintNames names of constraints to disable
   */
  public void disableConstraints(String... constraintNames) {
    // Ensure constraints are initialized
    if (capacityConstraints.isEmpty()) {
      initializeCapacityConstraints();
    }
    for (String name : constraintNames) {
      CapacityConstraint constraint = capacityConstraints.get(name);
      if (constraint != null) {
        constraint.setEnabled(false);
      }
    }
  }

  /**
   * Use Equinor TR3500 constraints (K-value, droplet cut size, inlet momentum, retention times). Enables these
   * constraints in addition to the default gas load factor.
   */
  public void useEquinorConstraints() {
    enableConstraints("gasLoadFactor", "kValue", "dropletCutSize", "inletMomentum", "oilRetentionTime",
        "waterRetentionTime");
  }

  /**
   * Use API 12J constraints (K-value, retention times). Enables these constraints in addition to the default gas load
   * factor.
   */
  public void useAPIConstraints() {
    enableConstraints("gasLoadFactor", "kValue", "oilRetentionTime", "waterRetentionTime");
  }

  /**
   * Use gas scrubber constraints (gas load factor and inlet momentum). For gas scrubbers, the gas load factor
   * (K-factor) is the primary performance metric as liquid retention is not relevant - the focus is on removing liquid
   * droplets from gas. Inlet momentum is also checked to ensure the inlet nozzle velocity does not re-entrain separated
   * liquid.
   */
  public void useGasScrubberConstraints() {
    enableConstraints("gasLoadFactor", "inletMomentum");
  }

  /**
   * Use gas capacity constraints (gas load factor, K-value, droplet cut size, inlet momentum).
   */
  public void useGasCapacityConstraints() {
    enableConstraints("gasLoadFactor", "kValue", "dropletCutSize", "inletMomentum");
  }

  /**
   * Use liquid capacity constraints (retention times).
   */
  public void useLiquidCapacityConstraints() {
    enableConstraints("oilRetentionTime", "waterRetentionTime");
  }

  /**
   * Use all available constraints. Enables all constraints including the new TR3500/API 12J constraints.
   */
  public void useAllConstraints() {
    for (CapacityConstraint constraint : capacityConstraints.values()) {
      constraint.setEnabled(true);
    }
  }

  /**
   * Disable a specific constraint by name.
   *
   * @param constraintName name of constraint to disable
   * @return true if constraint was found and disabled
   */
  public boolean disableConstraint(String constraintName) {
    CapacityConstraint constraint = capacityConstraints.get(constraintName);
    if (constraint != null) {
      constraint.setEnabled(false);
      return true;
    }
    return false;
  }

  /**
   * Check if a specific constraint is enabled.
   *
   * @param constraintName name of constraint to check
   * @return true if constraint exists and is enabled
   */
  public boolean isConstraintEnabled(String constraintName) {
    CapacityConstraint constraint = capacityConstraints.get(constraintName);
    return constraint != null && constraint.isEnabled();
  }

  /**
   * Get list of all enabled constraint names.
   *
   * @return list of constraint names that are enabled
   */
  public java.util.List<String> getEnabledConstraintNames() {
    java.util.List<String> enabled = new java.util.ArrayList<String>();
    for (Map.Entry<String, CapacityConstraint> entry : capacityConstraints.entrySet()) {
      if (entry.getValue().isEnabled()) {
        enabled.add(entry.getKey());
      }
    }
    return enabled;
  }

  // ==================== Separator Performance Calculations ====================
  // These methods calculate operating performance parameters as used in
  // separator rating studies per Equinor TR3500 and API 12J standards.

  /**
   * Default K-value limit per Equinor TR3500 SR-50535 [m/s]. K-value must be less than this limit related to HLL.
   */
  public static final double DEFAULT_K_VALUE_LIMIT = 0.15;

  /**
   * Default droplet cut size limit per Equinor TR3500 SR-50535 [m]. Droplet cut size must be less than 150 µm (150e-6
   * m).
   */
  public static final double DEFAULT_DROPLET_CUTSIZE_LIMIT = 150e-6;

  /**
   * Default inlet momentum flux limit per Equinor Revamp Limit [Pa].
   */
  public static final double DEFAULT_INLET_MOMENTUM_LIMIT = 16000.0;

  /**
   * Default minimum oil retention time per API 12J [minutes]. Typically 3-5 minutes for oil gravities above 35° API.
   */
  public static final double DEFAULT_MIN_OIL_RETENTION_TIME = 3.0;

  /**
   * Default minimum water retention time per API 12J [minutes].
   */
  public static final double DEFAULT_MIN_WATER_RETENTION_TIME = 3.0;

  /**
   * Calculate the gas area above the specified liquid level for horizontal separator.
   *
   * @param liquidLevelHeight liquid level height in meters
   * @return gas area in m²
   */
  public double calcGasAreaAboveLevel(double liquidLevelHeight) {
    if (!orientation.equalsIgnoreCase("horizontal")) {
      // For vertical separator, gas area is above the liquid
      return getSepCrossArea();
    }
    double h = Math.min(liquidLevelHeight, getInternalDiameter());
    if (h <= 0) {
      return getSepCrossArea(); // Full cross-section is gas
    }
    if (h >= getInternalDiameter()) {
      return 0.0; // No gas area
    }
    // Gas area = total area - liquid area
    return getSepCrossArea() - liquidArea(h);
  }

  /**
   * Calculate gas velocity above the specified liquid level.
   *
   * @param liquidLevelHeight liquid level height in meters (e.g., HLL)
   * @return gas velocity in m/s
   */
  public double calcGasVelocityAboveLevel(double liquidLevelHeight) {
    if (thermoSystem == null || !thermoSystem.hasPhaseType("gas")) {
      return 0.0;
    }
    double gasArea = calcGasAreaAboveLevel(liquidLevelHeight);
    if (gasArea <= 0) {
      return Double.POSITIVE_INFINITY;
    }
    double gasVolumeFlow = thermoSystem.getPhase(0).getFlowRate("m3/sec");
    return gasVolumeFlow / gasArea;
  }

  /**
   * Calculate the K-value (Souders-Brown factor) above the specified liquid level. K = v_gas * sqrt(ρ_gas / (ρ_liquid -
   * ρ_gas))
   *
   * <p>
   * Per Equinor TR3500 SR-50535: K-value must be less than 0.15 m/s related to HLL.
   * </p>
   *
   * @param liquidLevelHeight liquid level height in meters (typically HLL)
   * @return K-value in m/s
   */
  public double calcKValue(double liquidLevelHeight) {
    if (thermoSystem == null || thermoSystem.getNumberOfPhases() < 2) {
      return 0.0;
    }
    if (!thermoSystem.hasPhaseType("gas")) {
      return 0.0;
    }

    double gasDensity = thermoSystem.getPhase(0).getDensity("kg/m3");
    double liquidDensity = thermoSystem.getPhase(1).getDensity("kg/m3");

    if (liquidDensity <= gasDensity) {
      return Double.POSITIVE_INFINITY;
    }

    double gasVelocity = calcGasVelocityAboveLevel(liquidLevelHeight);
    return gasVelocity * Math.sqrt(gasDensity / (liquidDensity - gasDensity));
  }

  /**
   * Calculate the K-value at the design HLL from mechanical design. Uses HLL fraction from SeparatorMechanicalDesign if
   * available.
   *
   * @return K-value in m/s at HLL
   */
  public double calcKValueAtHLL() {
    return calcKValue(highLiquidLevelForRating());
  }

  /**
   * Returns the high-liquid-level value used for separator rating.
   *
   * @return HLL in metres, defaulting to 70% of diameter when unset
   */
  private double highLiquidLevelForRating() {
    double hll = getMechanicalDesign().getHLL();
    return hll <= 0.0 ? getInternalDiameter() * 0.70 : hll;
  }

  /**
   * Check if K-value is within the specified limit.
   *
   * @param limit K-value limit in m/s (default 0.15 per TR3500)
   * @return true if K-value is below the limit
   */
  public boolean isKValueWithinLimit(double limit) {
    return calcKValueAtHLL() <= limit;
  }

  /**
   * Check if K-value is within the default limit (0.15 m/s per TR3500).
   *
   * @return true if K-value is below the default limit
   */
  public boolean isKValueWithinLimit() {
    return isKValueWithinLimit(DEFAULT_K_VALUE_LIMIT);
  }

  /**
   * Calculate the oil droplet cut size in the gas section above liquid level. Based on Stokes law for terminal settling
   * velocity.
   *
   * <p>
   * Per Equinor TR3500 SR-50535: Droplet cut size must be less than 150 µm.
   * </p>
   *
   * @param effectiveGasLength effective gas separation length in meters
   * @param freeHeightAboveLiquid free height above liquid level in meters
   * @return droplet cut size in meters (multiply by 1e6 for µm)
   */
  public double calcDropletCutSize(double effectiveGasLength, double freeHeightAboveLiquid) {
    if (thermoSystem == null || thermoSystem.getNumberOfPhases() < 2) {
      return 0.0;
    }
    if (!thermoSystem.hasPhaseType("gas")) {
      return 0.0;
    }

    double gasDensity = thermoSystem.getPhase(0).getDensity("kg/m3");
    double oilDensity = thermoSystem.getPhase(1).getDensity("kg/m3");
    double temperature = thermoSystem.getTemperature() - 273.15; // Celsius

    // Gas velocity above liquid
    double gasVelocity = calcGasVelocityAboveLevel(getInternalDiameter() - freeHeightAboveLiquid);
    if (gasVelocity <= 0 || effectiveGasLength <= 0) {
      return 0.0;
    }

    // Terminal velocity required for droplet to settle in available time
    double residenceTime = effectiveGasLength / gasVelocity;
    double terminalVelocity = freeHeightAboveLiquid / residenceTime;

    // Gas viscosity using Sutherland equation for methane (conservative)
    double gasViscosity = 11e-6 * (293.0 + 169.0) / (273.0 + temperature + 169.0)
        * Math.pow((273.0 + temperature) / 293.0, 1.5);

    // Stokes law: D = 2 * sqrt(9/2 * v_terminal * µ / ((ρ_oil - ρ_gas) * g))
    double dropletDiameter = 2.0
        * Math.sqrt(4.5 * terminalVelocity * gasViscosity / ((oilDensity - gasDensity) * 9.81));

    return dropletDiameter;
  }

  /**
   * Calculate the oil droplet cut size at HLL using mechanical design parameters.
   *
   * @return droplet cut size in meters
   */
  public double calcDropletCutSizeAtHLL() {
    double hll = getMechanicalDesign().getHLL();
    if (hll <= 0) {
      hll = getInternalDiameter() * 0.70;
    }
    double freeHeight = getInternalDiameter() - hll;
    double effGasLength = getMechanicalDesign().getEffectiveLengthGas();
    if (effGasLength <= 0) {
      effGasLength = getSeparatorLength() * 0.64; // Default 64% of length
    }
    return calcDropletCutSize(effGasLength, freeHeight);
  }

  /**
   * Check if droplet cut size is within the specified limit.
   *
   * @param limitMicrons droplet cut size limit in micrometers (default 150 µm per TR3500)
   * @return true if droplet cut size is below the limit
   */
  public boolean isDropletCutSizeWithinLimit(double limitMicrons) {
    return calcDropletCutSizeAtHLL() <= limitMicrons * 1e-6;
  }

  /**
   * Check if droplet cut size is within the default limit (150 µm per TR3500).
   *
   * @return true if droplet cut size is below the default limit
   */
  public boolean isDropletCutSizeWithinLimit() {
    return isDropletCutSizeWithinLimit(150.0);
  }

  /**
   * Calculate the inlet nozzle momentum flux. M = ρ_mix * v_mix²
   *
   * <p>
   * Per Equinor Revamp Limit: Momentum flux should be less than 16000 Pa.
   * </p>
   *
   * @param nozzleDiameter inlet nozzle internal diameter in meters
   * @return momentum flux in Pa
   */
  public double calcInletMomentumFlux(double nozzleDiameter) {
    if (thermoSystem == null || nozzleDiameter <= 0) {
      return 0.0;
    }

    double nozzleArea = Math.PI * Math.pow(nozzleDiameter / 2.0, 2);

    // Get actual volumetric flows
    double gasFlow = 0.0;
    double oilFlow = 0.0;
    double waterFlow = 0.0;
    double gasDensity = 1.0;
    double oilDensity = 800.0;
    double waterDensity = 1000.0;

    if (thermoSystem.hasPhaseType("gas")) {
      int gasIndex = thermoSystem.getPhaseNumberOfPhase("gas");
      gasFlow = thermoSystem.getPhase(gasIndex).getFlowRate("m3/hr");
      gasDensity = thermoSystem.getPhase(gasIndex).getDensity("kg/m3");
    }
    if (thermoSystem.hasPhaseType("oil")) {
      int oilIndex = thermoSystem.getPhaseNumberOfPhase("oil");
      oilFlow = thermoSystem.getPhase(oilIndex).getFlowRate("m3/hr");
      oilDensity = thermoSystem.getPhase(oilIndex).getDensity("kg/m3");
    }
    if (thermoSystem.hasPhaseType("aqueous")) {
      int waterIndex = thermoSystem.getPhaseNumberOfPhase("aqueous");
      waterFlow = thermoSystem.getPhase(waterIndex).getFlowRate("m3/hr");
      waterDensity = thermoSystem.getPhase(waterIndex).getDensity("kg/m3");
    }

    double totalVolumeFlow = gasFlow + oilFlow + waterFlow; // m³/hr
    if (totalVolumeFlow <= 0) {
      return 0.0;
    }

    double mixVelocity = (totalVolumeFlow / 3600.0) / nozzleArea; // m/s
    double mixDensity = (gasDensity * gasFlow + oilDensity * oilFlow + waterDensity * waterFlow) / totalVolumeFlow;

    return mixDensity * mixVelocity * mixVelocity;
  }

  /**
   * Calculate the inlet momentum flux using mechanical design nozzle size.
   *
   * @return momentum flux in Pa
   */
  public double calcInletMomentumFlux() {
    double nozzleID = getMechanicalDesign().getInletNozzleID();
    if (nozzleID <= 0) {
      // Estimate nozzle size if not set
      nozzleID = getInternalDiameter() * 0.15; // Rough estimate: 15% of vessel ID
    }
    return calcInletMomentumFlux(nozzleID);
  }

  /**
   * Check if inlet momentum flux is within the specified limit.
   *
   * @param limitPa momentum flux limit in Pa (default 16000 Pa for revamp)
   * @return true if momentum flux is below the limit
   */
  public boolean isInletMomentumWithinLimit(double limitPa) {
    return calcInletMomentumFlux() <= limitPa;
  }

  /**
   * Check if inlet momentum flux is within the default limit (16000 Pa).
   *
   * @return true if momentum flux is below the default limit
   */
  public boolean isInletMomentumWithinLimit() {
    return isInletMomentumWithinLimit(DEFAULT_INLET_MOMENTUM_LIMIT);
  }

  /**
   * Calculate the liquid area (circular segment) at a given level height.
   *
   * @param diameter vessel internal diameter in meters
   * @param levelHeight liquid level height in meters
   * @return segment area in m²
   */
  public static double calcSegmentArea(double diameter, double levelHeight) {
    double r = diameter / 2.0;
    double h = Math.min(levelHeight, diameter);
    if (h <= 0) {
      return 0.0;
    }
    if (h <= r) {
      // Lower segment
      double theta = Math.acos((r - h) / r);
      return r * r * theta - (r - h) * Math.sqrt(2 * r * h - h * h);
    } else {
      // Upper segment - calculate complement
      double h2 = diameter - h;
      double theta2 = Math.acos((r - h2) / r);
      double lowerArea = r * r * theta2 - (r - h2) * Math.sqrt(2 * r * h2 - h2 * h2);
      return Math.PI * r * r - lowerArea;
    }
  }

  /**
   * Liquid height used for oil and water retention, in metres.
   *
   * @return explicit horizontal operating height or mechanical normal liquid level
   */
  private double retentionHeight() {
    if (operatingLevelSpecified && "horizontal".equals(orientation)) {
      return liquidLevel;
    }
    double nll = getMechanicalDesign().getNLL();
    return nll > 0 ? nll : getInternalDiameter() * 0.50;
  }

  /**
   * Water interface for retention calculations, bounded by the liquid surface.
   *
   * @return interface height in metres
   */
  private double retentionInterfaceHeight() {
    double nil = getMechanicalDesign().getNIL();
    if (operatingLevelSpecified && "horizontal".equals(orientation)) {
      if (!thermoSystem.hasPhaseType("aqueous")) {
        return 0.0;
      }
      if (!thermoSystem.hasPhaseType("oil")) {
        return liquidLevel;
      }
      return Math.min(liquidLevel, nil > 0 ? nil : getInternalDiameter() * 0.20);
    }
    return nil > 0 ? nil : getInternalDiameter() * 0.20;
  }

  /**
   * Calculate oil retention between the interface and liquid surface using the effective liquid length.
   *
   * @return oil retention time in minutes
   */
  public double calcOilRetentionTime() {
    if (thermoSystem == null || !thermoSystem.hasPhaseType("oil")) {
      return Double.POSITIVE_INFINITY; // No oil - infinite retention
    }

    double nll = retentionHeight();
    double nil = retentionInterfaceHeight();
    double effLiquidLength = getMechanicalDesign().getEffectiveLengthLiquid();
    if (effLiquidLength <= 0) {
      effLiquidLength = getSeparatorLength() * 0.82;
    }

    // Oil volume above the interface
    double oilArea = calcSegmentArea(getInternalDiameter(), nll) - calcSegmentArea(getInternalDiameter(), nil);
    double oilVolume = oilArea * effLiquidLength; // m³

    // Oil flow rate
    int oilIndex = thermoSystem.getPhaseNumberOfPhase("oil");
    double oilFlowRate = thermoSystem.getPhase(oilIndex).getFlowRate("m3/hr") / 60.0; // m³/min

    if (oilFlowRate <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    return oilVolume / oilFlowRate; // minutes
  }

  /**
   * Calculate water retention below the interface using the effective liquid length.
   *
   * @return water retention time in minutes
   */
  public double calcWaterRetentionTime() {
    if (thermoSystem == null || !thermoSystem.hasPhaseType("aqueous")) {
      return Double.POSITIVE_INFINITY; // No water - infinite retention
    }

    double nil = retentionInterfaceHeight();
    double effLiquidLength = getMechanicalDesign().getEffectiveLengthLiquid();
    if (effLiquidLength <= 0) {
      effLiquidLength = getSeparatorLength() * 0.82;
    }

    // Water volume below the interface
    double waterArea = calcSegmentArea(getInternalDiameter(), nil);
    double waterVolume = waterArea * effLiquidLength; // m³

    // Water flow rate
    int waterIndex = thermoSystem.getPhaseNumberOfPhase("aqueous");
    double waterFlowRate = thermoSystem.getPhase(waterIndex).getFlowRate("m3/hr") / 60.0; // m³/min

    if (waterFlowRate <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    return waterVolume / waterFlowRate; // minutes
  }

  /**
   * Check if oil retention time meets the minimum requirement.
   *
   * @param minMinutes minimum retention time in minutes (default 3 minutes per API 12J)
   * @return true if retention time is above the minimum
   */
  public boolean isOilRetentionTimeAboveMinimum(double minMinutes) {
    return calcOilRetentionTime() >= minMinutes;
  }

  /**
   * Check if oil retention time meets the default minimum (3 minutes).
   *
   * @return true if retention time is above the default minimum
   */
  public boolean isOilRetentionTimeAboveMinimum() {
    return isOilRetentionTimeAboveMinimum(DEFAULT_MIN_OIL_RETENTION_TIME);
  }

  /**
   * Check if water retention time meets the minimum requirement.
   *
   * @param minMinutes minimum retention time in minutes (default 3 minutes per API 12J)
   * @return true if retention time is above the minimum
   */
  public boolean isWaterRetentionTimeAboveMinimum(double minMinutes) {
    return calcWaterRetentionTime() >= minMinutes;
  }

  /**
   * Check if water retention time meets the default minimum (3 minutes).
   *
   * @return true if retention time is above the default minimum
   */
  public boolean isWaterRetentionTimeAboveMinimum() {
    return isWaterRetentionTimeAboveMinimum(DEFAULT_MIN_WATER_RETENTION_TIME);
  }

  /**
   * Check if all separator performance parameters are within limits. Uses default limits from Equinor TR3500 and API
   * 12J.
   *
   * @return true if all parameters are within limits
   */
  public boolean isWithinAllLimits() {
    return isKValueWithinLimit() && isDropletCutSizeWithinLimit() && isInletMomentumWithinLimit()
        && isOilRetentionTimeAboveMinimum() && isWaterRetentionTimeAboveMinimum();
  }

  /**
   * Get a summary of all performance parameters with limit checks.
   *
   * @return performance summary as formatted string
   */
  public String getPerformanceSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Separator Performance Summary: ").append(getName()).append(" ===\n");

    double kValue = calcKValueAtHLL();
    sb.append(String.format("K-value at HLL: %.4f m/s (limit: %.2f m/s) - %s%n", kValue, DEFAULT_K_VALUE_LIMIT,
        isKValueWithinLimit() ? "OK" : "EXCEEDED"));

    double cutSize = calcDropletCutSizeAtHLL() * 1e6;
    sb.append(String.format("Droplet cut size: %.1f µm (limit: %.0f µm) - %s%n", cutSize,
        DEFAULT_DROPLET_CUTSIZE_LIMIT * 1e6, isDropletCutSizeWithinLimit() ? "OK" : "EXCEEDED"));

    double momentum = calcInletMomentumFlux();
    sb.append(String.format("Inlet momentum: %.0f Pa (limit: %.0f Pa) - %s%n", momentum, DEFAULT_INLET_MOMENTUM_LIMIT,
        isInletMomentumWithinLimit() ? "OK" : "EXCEEDED"));

    double oilRetention = calcOilRetentionTime();
    sb.append(String.format("Oil retention time: %.1f min (min: %.1f min) - %s%n", oilRetention,
        DEFAULT_MIN_OIL_RETENTION_TIME, isOilRetentionTimeAboveMinimum() ? "OK" : "BELOW MINIMUM"));

    double waterRetention = calcWaterRetentionTime();
    sb.append(String.format("Water retention time: %.1f min (min: %.1f min) - %s%n", waterRetention,
        DEFAULT_MIN_WATER_RETENTION_TIME, isWaterRetentionTimeAboveMinimum() ? "OK" : "BELOW MINIMUM"));

    sb.append(String.format("%nOverall: %s%n", isWithinAllLimits() ? "ALL WITHIN LIMITS" : "LIMITS EXCEEDED"));

    return sb.toString();
  }

  /**
   * Custom deserialization to reinitialize transient fields.
   *
   * <p>
   * After deserialization, the capacity constraints need to be reinitialized because the valueSupplier lambdas are
   * transient and cannot be serialized. Fresh built-in suppliers are bound to this separator while retaining the
   * serialized limits, enabled flags and provenance.
   * </p>
   *
   * @param in the ObjectInputStream to read from
   * @throws java.io.IOException if an I/O error occurs
   * @throws ClassNotFoundException if the class of a serialized object cannot be found
   */
  private void readObject(java.io.ObjectInputStream in) throws java.io.IOException, ClassNotFoundException {
    in.defaultReadObject();
    Map<String, CapacityConstraint> saved = capacityConstraints;
    capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();
    initializeCapacityConstraints();
    if (saved != null) {
      for (Map.Entry<String, CapacityConstraint> entry : saved.entrySet()) {
        CapacityConstraint fresh = capacityConstraints.get(entry.getKey());
        if (fresh != null) {
          CapacityConstraint original = entry.getValue();
          original.setValueSupplier(fresh::getCurrentValue);
          capacityConstraints.put(entry.getKey(), original);
        } else {
          capacityConstraints.put(entry.getKey(), entry.getValue());
        }
      }
    }
  }

  /**
   * Creates a new Builder for constructing a Separator with a fluent API.
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * Separator sep = Separator.builder("V-100").inletStream(feed).orientation("horizontal").length(5.0).diameter(2.0)
   *     .liquidLevel(0.5).build();
   * </pre>
   *
   * @param name the name of the separator
   * @return a new Builder instance
   */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  /**
   * Builder class for constructing Separator instances with a fluent API.
   *
   * <p>
   * Provides a readable and maintainable way to construct separators with geometry, orientation, efficiency, and
   * entrainment specifications.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class Builder {
    private final String name;
    private StreamInterface inletStream = null;
    private String orientation = "horizontal";
    private double separatorLength = 5.0;
    private double internalDiameter = 1.0;
    private boolean lengthSpecified = false;
    private boolean diameterSpecified = false;
    private double liquidLevel = -1.0;
    private double designLiquidLevelFraction = 0.8;
    private double pressureDrop = 0.0;
    private double efficiency = 1.0;
    private double liquidCarryoverFraction = 0.0;
    private double gasCarryunderFraction = 0.0;
    private double oilInGas = 0.0;
    private String oilInGasSpec = "mole";
    private double waterInGas = 0.0;
    private String waterInGasSpec = "mole";
    private double gasInLiquid = 0.0;
    private String gasInLiquidSpec = "mole";
    private String specifiedStream = "feed";
    private double heatInput = 0.0;
    private boolean calculateSteadyState = true;

    /**
     * Creates a new Builder with the specified separator name.
     *
     * @param name the name of the separator
     */
    public Builder(String name) {
      this.name = name;
    }

    /**
     * Sets the inlet stream for the separator.
     *
     * @param stream the inlet stream
     * @return this builder for chaining
     */
    public Builder inletStream(StreamInterface stream) {
      this.inletStream = stream;
      return this;
    }

    /**
     * Sets the separator orientation.
     *
     * @param orientation "horizontal" or "vertical"
     * @return this builder for chaining
     */
    public Builder orientation(String orientation) {
      this.orientation = orientation;
      return this;
    }

    /**
     * Sets the separator as horizontal orientation.
     *
     * @return this builder for chaining
     */
    public Builder horizontal() {
      this.orientation = "horizontal";
      return this;
    }

    /**
     * Sets the separator as vertical orientation.
     *
     * @return this builder for chaining
     */
    public Builder vertical() {
      this.orientation = "vertical";
      return this;
    }

    /**
     * Sets the separator length in meters.
     *
     * @param length separator length in meters
     * @return this builder for chaining
     */
    public Builder length(double length) {
      this.separatorLength = length;
      this.lengthSpecified = true;
      return this;
    }

    /**
     * Sets the internal diameter in meters.
     *
     * @param diameter internal diameter in meters
     * @return this builder for chaining
     */
    public Builder diameter(double diameter) {
      this.internalDiameter = diameter;
      this.diameterSpecified = true;
      return this;
    }

    /**
     * Sets the liquid level in meters.
     *
     * @param level liquid level height in meters
     * @return this builder for chaining
     */
    public Builder liquidLevel(double level) {
      this.liquidLevel = level;
      return this;
    }

    /**
     * Sets the design liquid level as a fraction of diameter (0.0-1.0).
     *
     * @param fraction liquid level fraction
     * @return this builder for chaining
     */
    public Builder designLiquidLevelFraction(double fraction) {
      this.designLiquidLevelFraction = fraction;
      return this;
    }

    /**
     * Sets the pressure drop across the separator in bar.
     *
     * @param dp pressure drop in bar
     * @return this builder for chaining
     */
    public Builder pressureDrop(double dp) {
      this.pressureDrop = dp;
      return this;
    }

    /**
     * Sets the separation efficiency (0.0-1.0).
     *
     * @param eff efficiency value
     * @return this builder for chaining
     */
    public Builder efficiency(double eff) {
      this.efficiency = eff;
      return this;
    }

    /**
     * Sets the liquid carryover fraction to gas outlet (0.0-1.0).
     *
     * @param fraction liquid carryover fraction
     * @return this builder for chaining
     */
    public Builder liquidCarryover(double fraction) {
      this.liquidCarryoverFraction = fraction;
      return this;
    }

    /**
     * Sets the gas carryunder fraction to liquid outlet (0.0-1.0).
     *
     * @param fraction gas carryunder fraction
     * @return this builder for chaining
     */
    public Builder gasCarryunder(double fraction) {
      this.gasCarryunderFraction = fraction;
      return this;
    }

    /**
     * Sets oil entrainment in gas phase.
     *
     * @param value entrainment value
     * @param spec specification type ("mole", "mass", "volume")
     * @return this builder for chaining
     */
    public Builder oilInGas(double value, String spec) {
      this.oilInGas = value;
      this.oilInGasSpec = spec;
      return this;
    }

    /**
     * Sets water entrainment in gas phase.
     *
     * @param value entrainment value
     * @param spec specification type ("mole", "mass", "volume")
     * @return this builder for chaining
     */
    public Builder waterInGas(double value, String spec) {
      this.waterInGas = value;
      this.waterInGasSpec = spec;
      return this;
    }

    /**
     * Sets gas entrainment in liquid phase.
     *
     * @param value entrainment value
     * @param spec specification type ("mole", "mass", "volume")
     * @return this builder for chaining
     */
    public Builder gasInLiquid(double value, String spec) {
      this.gasInLiquid = value;
      this.gasInLiquidSpec = spec;
      return this;
    }

    /**
     * Sets the reference stream for entrainment specifications.
     *
     * @param streamType "feed", "gas", or "liquid"
     * @return this builder for chaining
     */
    public Builder specifiedStream(String streamType) {
      this.specifiedStream = streamType;
      return this;
    }

    /**
     * Sets heat input to the separator in Watts.
     *
     * @param heat heat input in W
     * @return this builder for chaining
     */
    public Builder heatInput(double heat) {
      this.heatInput = heat;
      return this;
    }

    /**
     * Enables transient (dynamic) calculation mode.
     *
     * @return this builder for chaining
     */
    public Builder transientMode() {
      this.calculateSteadyState = false;
      return this;
    }

    /**
     * Enables steady-state calculation mode (default).
     *
     * @return this builder for chaining
     */
    public Builder steadyStateMode() {
      this.calculateSteadyState = true;
      return this;
    }

    /**
     * Builds and returns the configured Separator instance.
     *
     * @return a new Separator instance with the specified configuration
     */
    public Separator build() {
      Separator sep;
      if (inletStream != null) {
        sep = new Separator(name, inletStream);
      } else {
        sep = new Separator(name);
      }

      sep.setOrientation(orientation);
      sep.setSeparatorLength(separatorLength);
      sep.setInternalDiameter(internalDiameter);
      sep.setGeometrySpecified(diameterSpecified, lengthSpecified);

      if (liquidLevel >= 0) {
        sep.setLiquidLevel(liquidLevel);
      } else {
        sep.initializeLiquidHeight(designLiquidLevelFraction);
      }

      sep.setDesignLiquidLevelFraction(designLiquidLevelFraction);
      sep.setPressureDrop(pressureDrop);
      sep.setEfficiency(efficiency);
      sep.setLiquidCarryoverFraction(liquidCarryoverFraction);
      sep.setGasCarryunderFraction(gasCarryunderFraction);

      if (oilInGas > 0) {
        sep.setEntrainment(oilInGas, oilInGasSpec, specifiedStream, "oil", "gas");
      }
      if (waterInGas > 0) {
        sep.setEntrainment(waterInGas, waterInGasSpec, specifiedStream, "aqueous", "gas");
      }
      if (gasInLiquid > 0) {
        sep.setEntrainment(gasInLiquid, gasInLiquidSpec, specifiedStream, "gas", "liquid");
      }

      if (heatInput != 0.0) {
        sep.setHeatInput(heatInput, "W");
      }

      sep.setCalculateSteadyState(calculateSteadyState);

      return sep;
    }
  }
}
