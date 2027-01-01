package neqsim.process.equipment.mixer;

import java.awt.Container;
import java.awt.FlowLayout;
import java.io.Serializable;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.mixer.MixerMechanicalDesign;
import neqsim.process.util.monitor.MixerResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermo.system.SystemSoreideWhitson;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Mixer class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Mixer extends ProcessEquipmentBaseClass
    implements MixerInterface, CapacityConstrainedEquipment, TransientStateParticipant<Mixer.TransientState> {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Mixer.class);

  /** Mechanical design for the mixer. */
  private MixerMechanicalDesign mechanicalDesign;

  /** Mixer capacity constraints map. */
  private java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> mixerCapacityConstraints = new java.util.LinkedHashMap<String, neqsim.process.equipment.capacity.CapacityConstraint>();

  /** Whether capacity analysis is enabled. */
  private boolean mixerCapacityAnalysisEnabled = false;

  /** Design pressure drop [bar]. */
  private double designPressureDrop = 0.1;

  /** Maximum design velocity [m/s]. */
  private double maxDesignVelocity = 30.0;

  /** Mixer inlet streams. */
  protected ArrayList<StreamInterface> streams = new ArrayList<StreamInterface>(0);
  /** Number of inlet streams. */
  private int numberOfInputStreams = 0;
  /** Mixed outlet stream. */
  protected StreamInterface mixedStream;
  /** Inlet cloned as the thermodynamic template for the current run. */
  private int templateStreamIndex = 0;
  /** Whether an outlet temperature has been specified. */
  private boolean isSetOutTemperature = false;
  /** Specified outlet temperature in K. */
  private double outTemperature = Double.NaN;
  /** Pressure selected for the last mix in bara. */
  double lowestPressure = Double.NEGATIVE_INFINITY;

  /** Highest active inlet pressure seen in the last mix, in the thermo-system pressure unit (bara). */
  private double highestInletPressure = Double.NaN;

  /**
   * Flag raised when the active inlet streams arrived at materially different pressures so the outlet had to collapse
   * to the lowest. Mixing at the lowest inlet pressure is correct physics, but a higher inlet being throttled down is
   * often the symptom of an upstream unit (e.g. a compressor that could not reach its target discharge) not meeting its
   * spec, so the condition is flagged for the caller.
   */
  private boolean pressureMismatch = false;

  /** Tolerance on the active inlet pressure spread before {@link #pressureMismatch} is raised, in bar. */
  private double pressureMismatchToleranceBar = 0.5;

  /**
   * Optional specified outlet pressure in bara, or {@link Double#NaN} when the outlet pressure is determined by the
   * lowest active inlet (the default).
   */
  private double specifiedOutletPressure = Double.NaN;

  /** Whether the mixed fluid may inherit multiphase checking from an active inlet. */
  private boolean doMultiPhaseCheck = true;
  /** Inlet temperatures in K at the last run. */
  private double[] lastInletTemperatures = null;
  /** Inlet pressures in bara at the last run. */
  private double[] lastInletPressures = null;
  /** Inlet mass flow rates in kg/h at the last run. */
  private double[] lastInletFlowRates = null;
  /** Inlet molar compositions at the last run. */
  private double[][] lastInletCompositions = null;
  // Replaced as a whole after each run; never mutate a published snapshot or its rows.
  private String[][] lastInletComponentNames;
  /** Inlet stream specifications at the last run. */
  private String[] lastInletSpecifications = null;
  /** Inlet stream count at the last run. */
  private int lastNumberOfInputStreams = -1;
  /** Outlet temperature specification flag at the last run. */
  private boolean lastIsSetOutTemperature = false;
  /** Multiphase-check setting at the last run. */
  private boolean lastDoMultiPhaseCheck = true;
  /** Specified outlet temperature in K at the last run. */
  private double lastOutTemperature = Double.NaN;
  /** Specified outlet pressure in bara at the last run. */
  private double lastSpecifiedOutletPressure = Double.NaN;

  /** Stable identity used to reject a checkpoint captured from another mixer. */
  private String transientStateIdentity = UUID.randomUUID().toString();

  /**
   * Controls whether the mixed fluid inherits multiphase checking from any active inlet that requests it.
   *
   * @param doMultiPhaseCheck {@code true} to honor inlet requests, {@code false} to disable checking
   */
  public void setMultiPhaseCheck(boolean doMultiPhaseCheck) {
    this.doMultiPhaseCheck = doMultiPhaseCheck;
  }

  /**
   * Returns whether the mixer permits multiphase checking.
   *
   * @return {@code true} if an active inlet can enable multiphase checking in the mixed fluid
   */
  public boolean isDoMultiPhaseCheck() {
    return doMultiPhaseCheck;
  }

  /**
   * Constructor for Mixer.
   *
   * @param name a {@link java.lang.String} object
   */
  public Mixer(String name) {
    super(name);
    initMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public MechanicalDesign getMechanicalDesign() {
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new MixerMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return mixedStream.getThermoSystem();
  }

  /** {@inheritDoc} */
  @Override
  public void replaceStream(int i, StreamInterface newStream) {
    streams.set(i, newStream);
    lastInletComponentNames = null;
  }

  /** {@inheritDoc} */
  @Override
  public void removeInputStream(int i) {
    streams.remove(i);
    lastInletComponentNames = null;
    numberOfInputStreams--;
  }

  /** {@inheritDoc} */
  @Override
  public void addStream(StreamInterface newStream) {
    streams.add(newStream);
    lastInletComponentNames = null;

    try {
      if (getNumberOfInputStreams() == 0) {
        mixedStream = streams.get(0).clone(this.getName() + " mixed stream");
        // mixedStream.getThermoSystem().setNumberOfPhases(2);
        // mixedStream.getThermoSystem().init(0);
        // mixedStream.getThermoSystem().init(3);
      }
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }

    numberOfInputStreams++;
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
    // Determine outlet pressure from the lowest pressure across ACTIVE inlet streams only.
    // Streams with negligible flow (bypassed / deactivated) must not influence the mixer
    // pressure — their stale pressure would otherwise drive the outlet to a wrong value.
    lowestPressure = Double.POSITIVE_INFINITY;
    highestInletPressure = Double.NEGATIVE_INFINITY;
    boolean hasAddedNewComponent = false;
    for (int k = 0; k < streams.size(); k++) {
      if (!hasTransportableMaterial(streams.get(k))) {
        continue;
      }
      double p = streams.get(k).getThermoSystem().getPhase(0).getPressure();
      if (p < lowestPressure) {
        lowestPressure = p;
      }
      if (p > highestInletPressure) {
        highestInletPressure = p;
      }
    }
    if (Double.isInfinite(lowestPressure)) {
      // All inlets are inactive — fall back to the template stream's pressure.
      lowestPressure = mixedStream.getThermoSystem().getPhase(0).getPressure();
      highestInletPressure = lowestPressure;
    }

    // An explicitly specified outlet pressure overrides the lowest-inlet rule. This represents a
    // header whose pressure is held by other equipment (a pump or compressor on the make-up line,
    // or a pressure controller), which is how a low-pressure water/make-up stream can legitimately
    // enter a high-pressure header. Without it the outlet would collapse to the make-up stream's
    // pressure and take the whole downstream train with it.
    boolean outletPressureSpecified = !Double.isNaN(specifiedOutletPressure);
    if (outletPressureSpecified) {
      lowestPressure = specifiedOutletPressure;
    }

    // Raise a flag when active inlets arrive at materially different pressures. The mixer outlet
    // (correctly) collapses to the lowest inlet pressure, so any higher inlet is being throttled
    // down to it — frequently the signature of an upstream unit (e.g. a compressor that could not
    // reach its target discharge on a single common shaft speed) not meeting its spec. The
    // behaviour is left unchanged; only a flag + warning are added so the caller is not left
    // silently losing pressure downstream.
    pressureMismatch = false;
    if (!outletPressureSpecified && !Double.isInfinite(highestInletPressure) && !Double.isNaN(highestInletPressure)) {
      double spread = highestInletPressure - lowestPressure;
      if (spread > pressureMismatchToleranceBar) {
        pressureMismatch = true;
        logger.warn("Mixer {}: active inlet pressures differ by {} bar (lowest {} bara, highest {} bara); "
            + "outlet set to the lowest inlet pressure. Check for an upstream unit not reaching its target pressure.",
            getName(), spread, lowestPressure, highestInletPressure);
      }
    }

    // The selected thermodynamic template is already cloned into mixedStream. Add every
    // other active inlet in canonical order so permuting addStream calls cannot change the
    // inventory accumulation order.
    for (int k : getCanonicalStreamIndices(true)) {
      if (k == templateStreamIndex) {
        continue;
      }
      // Skip streams with negligible flow to avoid mixing in zero/negative moles
      if (!hasTransportableMaterial(streams.get(k))) {
        continue;
      }

      for (int i = 0; i < streams.get(k).getThermoSystem().getPhase(0).getNumberOfComponents(); i++) {
        boolean gotComponent = false;
        String componentName = streams.get(k).getThermoSystem().getPhase(0).getComponent(i).getName();

        double moles = streams.get(k).getThermoSystem().getPhase(0).getComponent(i).getNumberOfmoles();

        double srcMolarMass = streams.get(k).getThermoSystem().getPhase(0).getComponent(i).getMolarMass();
        double destMolarMass = srcMolarMass;

        for (int p = 0; p < mixedStream.getThermoSystem().getPhase(0).getNumberOfComponents(); p++) {
          if (mixedStream.getThermoSystem().getPhase(0).getComponent(p).getName().equals(componentName)) {
            gotComponent = true;
            index = mixedStream.getThermoSystem().getPhase(0).getComponent(p).getComponentNumber();
            destMolarMass = mixedStream.getThermoSystem().getPhase(0).getComponent(p).getMolarMass();
            break;
          }
        }

        if (gotComponent) {
          // Two inlets may carry a component with the same name but a different molar
          // mass
          // (e.g. independently characterized pseudo/plus-fractions such as "C7" in
          // separate
          // trains). Adding source moles onto the destination component keeps the
          // destination's
          // molar mass, which conserves moles but NOT mass. Scale the added moles by the
          // source/destination molar-mass ratio so that the added MASS (moles * MW) is
          // preserved.
          double molesToAdd = moles;
          if (destMolarMass > 0.0 && Math.abs(srcMolarMass - destMolarMass) > 1.0e-9) {
            molesToAdd = moles * srcMolarMass / destMolarMass;
            logger.warn("Mixer '" + getName() + "': component '" + componentName
                + "' has different molar mass in inlet stream (" + srcMolarMass + " kg/mol) than in the mixed stream ("
                + destMolarMass + " kg/mol). Scaling moles to conserve mass.");
          }
          mixedStream.getThermoSystem().addComponent(index, molesToAdd);
        } else {
          hasAddedNewComponent = true;
          // Component present in this inlet but absent from the mixed-stream template
          // (stream 0). Adding it by name only routes through the component database,
          // which
          // (a) throws for pseudo/TBP fractions that are not in the database and (b)
          // assigns
          // the database default molar mass instead of the inlet's characterized value,
          // breaking mass conservation. For TBP/plus fractions, re-create the fraction
          // with
          // its characterized molar mass and density so the added mass (moles * MW) is
          // preserved; otherwise fall back to the database lookup for real components.
          neqsim.thermo.component.ComponentInterface srcComponent = streams.get(k).getThermoSystem().getPhase(0)
              .getComponent(i);
          if (srcComponent.isIsTBPfraction() || srcComponent.isIsPlusFraction()) {
            String rawName = componentName.replaceFirst("_PC$", "");
            mixedStream.getThermoSystem().addTBPfraction(rawName, moles, srcComponent.getMolarMass(),
                srcComponent.getNormalLiquidDensity());
          } else {
            mixedStream.getThermoSystem().addComponent(componentName, moles);
          }
        }
      }
    }
    if (hasAddedNewComponent) {
      mixedStream.getThermoSystem().setMixingRule(mixedStream.getThermoSystem().getMixingRule());
    }
  }

  /**
   * Keeps any positive passive inventory on the active material path, without a tracer-size cutoff.
   *
   * @param inlet candidate material stream
   * @return whether its carrier must participate in the physical mix
   */
  private boolean hasTransportableMaterial(StreamInterface inlet) {
    if (inlet.getFlowRate("kg/hr") > getMinimumFlow()) {
      return true;
    }
    if (!inlet.getFluid().getAqueousTracerState().hasPositiveMass()) {
      return false;
    }
    if (inlet.getFluid().getTotalNumberOfMoles() <= 0.0) {
      throw new IllegalStateException("Mixer cannot transport positive tracer without carrier inventory");
    }
    return true;
  }

  /**
   * Return inlet indices in a deterministic thermodynamic order.
   *
   * <p>
   * The active inlet with the largest mass flow is ranked first because it normally provides the most representative
   * thermodynamic model and component slate for the mixture. Equal-flow candidates are ranked by a stable fingerprint
   * of their thermodynamic configuration and stream name instead of their insertion position.
   * </p>
   *
   * @param activeOnly whether to exclude streams at or below the minimum flow threshold
   * @return canonically ordered inlet indices
   */
  private List<Integer> getCanonicalStreamIndices(boolean activeOnly) {
    List<Integer> indices = new ArrayList<Integer>();
    for (int streamIndex = 0; streamIndex < streams.size(); streamIndex++) {
      if (!activeOnly || hasTransportableMaterial(streams.get(streamIndex))) {
        indices.add(streamIndex);
      }
    }
    Collections.sort(indices, new Comparator<Integer>() {
      @Override
      public int compare(Integer firstIndex, Integer secondIndex) {
        return compareTemplateCandidates(secondIndex, firstIndex);
      }
    });
    return indices;
  }

  /**
   * Compare two candidate thermodynamic templates without using inlet position.
   *
   * @param firstIndex first inlet index
   * @param secondIndex second inlet index
   * @return positive when the first candidate is preferred
   */
  private int compareTemplateCandidates(int firstIndex, int secondIndex) {
    StreamInterface firstStream = streams.get(firstIndex);
    StreamInterface secondStream = streams.get(secondIndex);
    int comparison = Double.compare(firstStream.getFlowRate("kg/hr"), secondStream.getFlowRate("kg/hr"));
    if (comparison != 0) {
      return comparison;
    }

    SystemInterface firstSystem = firstStream.getThermoSystem();
    SystemInterface secondSystem = secondStream.getThermoSystem();
    comparison = Integer.compare(firstSystem.getNumberOfComponents(), secondSystem.getNumberOfComponents());
    if (comparison != 0) {
      return comparison;
    }
    return getTemplateFingerprint(firstStream).compareTo(getTemplateFingerprint(secondStream));
  }

  /**
   * Build a stable tie-break fingerprint for otherwise equally ranked inlet templates.
   *
   * @param stream inlet stream
   * @return fingerprint based on public thermodynamic configuration and state
   */
  private String getTemplateFingerprint(StreamInterface stream) {
    SystemInterface system = stream.getThermoSystem();
    StringBuilder fingerprint = new StringBuilder();
    fingerprint.append(system.getClass().getName()).append('|');
    fingerprint.append(system.getModelName()).append('|');
    fingerprint.append(system.getMixingRule()).append('|');
    fingerprint.append(system.doMultiPhaseCheck()).append('|');
    fingerprint.append(system.getTemperature()).append('|');
    fingerprint.append(system.getPressure()).append('|');
    for (int componentIndex = 0; componentIndex < system.getPhase(0).getNumberOfComponents(); componentIndex++) {
      neqsim.thermo.component.ComponentInterface component = system.getPhase(0).getComponent(componentIndex);
      fingerprint.append(component.getName()).append(':');
      fingerprint.append(component.getz()).append(':');
      fingerprint.append(component.getMolarMass()).append(':');
      fingerprint.append(component.getNormalLiquidDensity()).append(':');
      fingerprint.append(component.isIsTBPfraction()).append(':');
      fingerprint.append(component.isIsPlusFraction()).append('|');
    }
    fingerprint.append(stream.getName());
    return fingerprint.toString();
  }

  /**
   * Whether the last mix collapsed active inlets of materially different pressure to the lowest one. Correct physics,
   * but usually a sign that an upstream unit (e.g. a compressor) did not reach its target discharge pressure.
   *
   * @return {@code true} if the active inlet pressure spread exceeded {@link #getPressureMismatchTolerance()}
   */
  public boolean isPressureMismatch() {
    return pressureMismatch;
  }

  /**
   * Difference between the highest and lowest active inlet pressure seen in the last mix.
   *
   * @return the inlet pressure spread in bar, or {@code 0.0} if it could not be determined
   */
  public double getInletPressureSpread() {
    if (Double.isNaN(highestInletPressure) || Double.isInfinite(highestInletPressure)
        || Double.isInfinite(lowestPressure)) {
      return 0.0;
    }
    return highestInletPressure - lowestPressure;
  }

  /**
   * Highest active inlet pressure seen in the last mix.
   *
   * @return the highest active inlet pressure in bara, or {@link Double#NaN} if unknown
   */
  public double getMaxInletPressure() {
    return highestInletPressure;
  }

  /**
   * Lowest active inlet pressure seen in the last mix (equal to the outlet pressure).
   *
   * @return the lowest active inlet pressure in bara
   */
  public double getMinInletPressure() {
    return lowestPressure;
  }

  /**
   * Set the tolerance on the active inlet pressure spread before {@link #isPressureMismatch()} is raised.
   *
   * @param toleranceBar the tolerance in bar (must be non-negative)
   */
  public void setPressureMismatchTolerance(double toleranceBar) {
    double tolerance = Math.max(0.0, toleranceBar);
    if (Double.compare(pressureMismatchToleranceBar, tolerance) != 0) {
      lastInletComponentNames = null;
    }
    this.pressureMismatchToleranceBar = tolerance;
  }

  /**
   * Specify the mixer outlet pressure explicitly, overriding the default lowest-active-inlet rule.
   *
   * <p>
   * By default a mixer outlet takes the lowest active inlet pressure, which is the correct physics for a passive tee.
   * It is not correct for a header whose pressure is held by other equipment — for example a low-pressure water or
   * make-up stream boosted into a high-pressure production header, where the outlet stays at header pressure rather
   * than collapsing to the make-up pressure. Use this method for that case; clear it with
   * {@link #clearOutletPressureSpecification()} to return to the default behaviour.
   * </p>
   *
   * @param pressure the specified outlet pressure in bara (must be positive)
   */
  public void setOutletPressure(double pressure) {
    if (pressure <= 0.0 || Double.isNaN(pressure)) {
      throw new IllegalArgumentException("Mixer outlet pressure must be a positive number, got " + pressure);
    }
    this.specifiedOutletPressure = pressure;
  }

  /**
   * Specify the mixer outlet pressure explicitly in a given unit.
   *
   * @param pressure the specified outlet pressure (must be positive)
   * @param unit the pressure unit, e.g. "bara", "barg", "Pa" or "psia"
   */
  public void setOutletPressure(double pressure, String unit) {
    neqsim.util.unit.PressureUnit presConversion = new neqsim.util.unit.PressureUnit(pressure, unit);
    setOutletPressure(presConversion.getValue("bara"));
  }

  /**
   * Getter for the specified outlet pressure.
   *
   * @return the specified outlet pressure in bara, or {@link Double#NaN} when none is specified
   */
  public double getOutletPressure() {
    return specifiedOutletPressure;
  }

  /**
   * Whether an explicit outlet pressure has been specified.
   *
   * @return true when {@link #setOutletPressure(double)} has been called and not cleared
   */
  public boolean hasOutletPressureSpecification() {
    return !Double.isNaN(specifiedOutletPressure);
  }

  /**
   * Remove an explicit outlet pressure specification and return to the default behaviour of taking the lowest active
   * inlet pressure.
   */
  public void clearOutletPressureSpecification() {
    this.specifiedOutletPressure = Double.NaN;
  }

  /**
   * Get the tolerance on the active inlet pressure spread before {@link #isPressureMismatch()} is raised.
   *
   * @return the tolerance in bar
   */
  public double getPressureMismatchTolerance() {
    return pressureMismatchToleranceBar;
  }

  /**
   * guessTemperature.
   *
   * @return a double
   */
  public double guessTemperature() {
    double gtemp = 0;
    for (int k : getCanonicalStreamIndices(true)) {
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
    for (int k : getCanonicalStreamIndices(true)) {
      streams.get(k).getThermoSystem().init(2);
      enthalpy += streams.get(k).getThermoSystem().getEnthalpy();
    }
    return enthalpy;
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutletStream() {
    return mixedStream;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return Collections.unmodifiableList(streams);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    if (mixedStream != null) {
      return Collections.singletonList(mixedStream);
    }
    return Collections.emptyList();
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != Mixer.class && getClass() != StaticMixer.class) {
      return "mixer subclass must extend the snapshot for subclass-owned mutable state";
    }
    String issue = getBaseTransientStateCoverageIssue();
    if (issue != null) {
      return issue;
    }
    if (mixerCapacityAnalysisEnabled || !mixerCapacityConstraints.isEmpty()) {
      return "mixer capacity constraints are outside the transient snapshot";
    }
    if (streams.isEmpty() || numberOfInputStreams != streams.size()) {
      return "mixer requires a consistent, nonempty inlet list";
    }
    for (StreamInterface inlet : streams) {
      if (inlet == null || inlet.getClass() != Stream.class || inlet == mixedStream) {
        return "mixer requires concrete local inlets distinct from its outlet";
      }
      issue = ((Stream) inlet).getTransientStateCoverageIssue();
      if (issue != null) {
        return "mixer inlet: " + issue;
      }
    }
    return getInternalMixerCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException("Cannot capture mixer '" + getName() + "': " + issue);
    }
    return new TransientState(this, true);
  }

  /**
   * Captures the mutable state changed by {@link #run(UUID)} for an owning equipment transaction.
   *
   * <p>
   * A separator owns an internal mixer that is not registered independently in the process system. The separator uses
   * this checkpoint to restore the mixer in place if its subsequent vessel flash is rejected.
   * </p>
   *
   * @return immutable mixer checkpoint
   */
  public TransientState captureInternalMixerState() {
    String coverageIssue = getInternalMixerCoverageIssue();
    if (coverageIssue != null) {
      throw new IllegalStateException("Cannot capture mixer '" + getName() + "': " + coverageIssue);
    }
    return new TransientState(this, false);
  }

  /**
   * Checks only the state owned by a vessel's internal mixer. The vessel does not own the upstream feeds. Use
   * {@link #getTransientStateCoverageIssue()} for an independently registered mixer.
   *
   * @return null when coverage is complete, otherwise a deterministic blocker
   */
  public String getInternalMixerCoverageIssue() {
    if (!(mixedStream instanceof Stream) || mixedStream.getClass() != Stream.class) {
      return "mixer outlet must be a concrete local Stream";
    }
    return ((Stream) mixedStream).getTransientStateCoverageIssue();
  }

  /**
   * Restores mutable run state without replacing the mixer or its outlet stream object.
   *
   * @param snapshot checkpoint returned by {@link #captureTransientState()}
   */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    Objects.requireNonNull(snapshot, "mixer transient snapshot cannot be null");
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another mixer");
    }
    if (snapshot.inletStates != null) {
      // A standalone mixer can initialize unregistered feeds and its pressure/temperature setters write through to
      // them.
      streams.clear();
      streams.addAll(snapshot.inlets);
      numberOfInputStreams = streams.size();
      for (int i = 0; i < streams.size(); i++) {
        ((Stream) streams.get(i)).restoreTransientState(snapshot.inletStates.get(i));
      }
      mixedStream = snapshot.outlet;
    }
    if (!(mixedStream instanceof Stream) || mixedStream.getClass() != Stream.class) {
      throw new IllegalStateException("Mixer outlet topology changed during a rejected transient step");
    }

    restoreBaseTransientState(snapshot.baseState);
    ((Stream) mixedStream).restoreTransientState(snapshot.mixedStreamState);
    isSetOutTemperature = snapshot.isSetOutTemperature;
    outTemperature = snapshot.outTemperature;
    specifiedOutletPressure = snapshot.specifiedOutletPressure;
    doMultiPhaseCheck = snapshot.doMultiPhaseCheck;
    pressureMismatchToleranceBar = snapshot.pressureMismatchToleranceBar;
    reuseAdiabaticResult = snapshot.reuseAdiabaticResult;
    designPressureDrop = snapshot.designPressureDrop;
    maxDesignVelocity = snapshot.maxDesignVelocity;
    if (snapshot.inletStates != null) {
      // Standalone capture rejects installed constraints, so any here were added during the trial.
      mixerCapacityAnalysisEnabled = false;
      mixerCapacityConstraints.clear();
    }
    templateStreamIndex = snapshot.templateStreamIndex;
    lowestPressure = snapshot.lowestPressure;
    highestInletPressure = snapshot.highestInletPressure;
    pressureMismatch = snapshot.pressureMismatch;
    lastInletTemperatures = cloneArray(snapshot.lastInletTemperatures);
    lastInletPressures = cloneArray(snapshot.lastInletPressures);
    lastInletFlowRates = cloneArray(snapshot.lastInletFlowRates);
    lastInletCompositions = cloneArray(snapshot.lastInletCompositions);
    cachedInlets = null;
    lastInletComponentNames = snapshot.lastInletComponentNames;
    lastInletSpecifications = snapshot.lastInletSpecifications == null ? null
        : snapshot.lastInletSpecifications.clone();
    lastNumberOfInputStreams = snapshot.lastNumberOfInputStreams;
    lastIsSetOutTemperature = snapshot.lastIsSetOutTemperature;
    lastDoMultiPhaseCheck = snapshot.lastDoMultiPhaseCheck;
    lastOutTemperature = snapshot.lastOutTemperature;
    lastSpecifiedOutletPressure = snapshot.lastSpecifiedOutletPressure;
  }

  /**
   * Returns the stable identity for this mixer checkpoint owner.
   *
   * @return mixer checkpoint identity
   */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null || transientStateIdentity.trim().isEmpty()) {
      transientStateIdentity = UUID.randomUUID().toString();
    }
    return "equipment:mixer:" + transientStateIdentity;
  }

  /**
   * Clones a nullable primitive array.
   *
   * @param values values to clone
   * @return independent clone, or null
   */
  private static double[] cloneArray(double[] values) {
    return values == null ? null : values.clone();
  }

  /**
   * Deep-clones a nullable matrix.
   *
   * @param values values to clone
   * @return independent clone, or null
   */
  private static double[][] cloneArray(double[][] values) {
    if (values == null) {
      return null;
    }
    double[][] result = new double[values.length][];
    for (int row = 0; row < values.length; row++) {
      result[row] = cloneArray(values[row]);
    }
    return result;
  }

  /**
   * Serializable checkpoint for state mutated by one mixer run. The fields prefixed with {@code last} hold the
   * comparison values used by {@link Mixer#needRecalculation()}. A setting changed after a run can therefore differ
   * from its checkpointed comparison value.
   */
  public static final class TransientState implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Identity of the mixer that owns this checkpoint. */
    private final String stateIdentity;
    /** Captured base equipment state. */
    private final ProcessEquipmentTransientState baseState;
    /** Captured mixed outlet stream state. */
    private final Stream.TransientState mixedStreamState;
    /** Original connections and independent fluid snapshots for a standalone mixer only. */
    private final ArrayList<StreamInterface> inlets;
    private final ArrayList<Stream.TransientState> inletStates;
    private final StreamInterface outlet;
    /** Live specifications may differ from the comparison values cached by the previous run. */
    private final boolean isSetOutTemperature;
    private final double outTemperature;
    private final double specifiedOutletPressure;
    private final boolean doMultiPhaseCheck;
    private final double pressureMismatchToleranceBar;
    private final boolean reuseAdiabaticResult;
    private final double designPressureDrop;
    private final double maxDesignVelocity;
    /** Captured thermodynamic template inlet index. */
    private final int templateStreamIndex;
    /** Captured selected mix pressure in bara. */
    private final double lowestPressure;
    /** Captured highest active inlet pressure in bara. */
    private final double highestInletPressure;
    /** Captured inlet pressure mismatch flag. */
    private final boolean pressureMismatch;
    /** Captured inlet temperatures in K. */
    private final double[] lastInletTemperatures;
    /** Captured inlet pressures in bara. */
    private final double[] lastInletPressures;
    /** Captured inlet mass flow rates in kg/h. */
    private final double[] lastInletFlowRates;
    /** Captured inlet molar compositions. */
    private final double[][] lastInletCompositions;
    private final String[][] lastInletComponentNames;
    /** Captured inlet stream specifications. */
    private final String[] lastInletSpecifications;
    /** Captured inlet stream count. */
    private final int lastNumberOfInputStreams;
    /** Captured outlet temperature specification flag. */
    private final boolean lastIsSetOutTemperature;
    /** Captured multiphase-check setting. */
    private final boolean lastDoMultiPhaseCheck;
    /** Captured specified outlet temperature in K. */
    private final double lastOutTemperature;
    /** Captured specified outlet pressure in bara. */
    private final double lastSpecifiedOutletPressure;

    /**
     * Creates a mixer checkpoint.
     *
     * @param source mixer to capture
     * @param includeInlets capture feeds for a standalone participant, omit them for a vessel's internal mixer
     */
    private TransientState(Mixer source, boolean includeInlets) {
      if (includeInlets) {
        inlets = new ArrayList<StreamInterface>(source.streams);
        inletStates = new ArrayList<Stream.TransientState>(inlets.size());
        for (StreamInterface inlet : inlets) {
          inletStates.add(((Stream) inlet).captureTransientState());
        }
        outlet = source.mixedStream;
      } else {
        inlets = null;
        inletStates = null;
        outlet = null;
      }
      isSetOutTemperature = source.isSetOutTemperature;
      outTemperature = source.outTemperature;
      specifiedOutletPressure = source.specifiedOutletPressure;
      doMultiPhaseCheck = source.doMultiPhaseCheck;
      pressureMismatchToleranceBar = source.pressureMismatchToleranceBar;
      reuseAdiabaticResult = source.reuseAdiabaticResult;
      designPressureDrop = source.designPressureDrop;
      maxDesignVelocity = source.maxDesignVelocity;
      stateIdentity = source.getTransientStateIdentity();
      baseState = source.captureBaseTransientState();
      mixedStreamState = ((Stream) source.mixedStream).captureTransientState();
      templateStreamIndex = source.templateStreamIndex;
      lowestPressure = source.lowestPressure;
      highestInletPressure = source.highestInletPressure;
      pressureMismatch = source.pressureMismatch;
      lastInletTemperatures = cloneArray(source.lastInletTemperatures);
      lastInletPressures = cloneArray(source.lastInletPressures);
      lastInletFlowRates = cloneArray(source.lastInletFlowRates);
      lastInletCompositions = cloneArray(source.lastInletCompositions);
      lastInletComponentNames = source.lastInletComponentNames;
      lastInletSpecifications = source.lastInletSpecifications == null ? null : source.lastInletSpecifications.clone();
      lastNumberOfInputStreams = source.lastNumberOfInputStreams;
      lastIsSetOutTemperature = source.lastIsSetOutTemperature;
      lastDoMultiPhaseCheck = source.lastDoMultiPhaseCheck;
      lastOutTemperature = source.lastOutTemperature;
      lastSpecifiedOutletPressure = source.lastSpecifiedOutletPressure;
    }
  }

  private volatile boolean reuseAdiabaticResult;
  private transient volatile InletState[] cachedInlets;

  /**
   * Allows process reruns to reuse an adiabatic result for unchanged single-phase classic SRK feeds. Disabled by
   * default. Enable only while model parameters, flash settings and the solved outlet are held fixed. After editing
   * them in place, call run() directly or reset this option.
   *
   * @param enabled whether the caller guarantees fixed model configuration
   */
  public void setReuseAdiabaticResult(boolean enabled) {
    cachedInlets = null;
    reuseAdiabaticResult = enabled;
  }

  private boolean canCacheResult() {
    return isSetOutTemperature || (reuseAdiabaticResult && getClass() == Mixer.class);
  }

  private boolean canCacheFeed(SystemInterface fluid) {
    return isSetOutTemperature || (fluid.getClass() == SystemSrkEos.class && !fluid.isChemicalSystem()
        && fluid.getMixingRule() == EosMixingRuleType.CLASSIC && fluid.getNumberOfPhases() == 1 && fluid.isInitialized()
        && fluid.getFlowRate("kg/hr") > getMinimumFlow());
  }

  private static final class InletState {
    final SystemInterface fluid;
    final PhaseType phase;
    final PhaseType forcedPhase;
    final boolean multiPhaseCheck;
    final double enthalpy;
    final AqueousTracerState aqueousTracers;

    InletState(SystemInterface fluid, boolean adiabatic) {
      this.fluid = fluid;
      aqueousTracers = fluid.getAqueousTracerState();
      phase = fluid.getPhase(0).getType();
      forcedPhase = fluid.getForcedSinglePhaseType();
      multiPhaseCheck = fluid.doMultiPhaseCheck();
      enthalpy = adiabatic ? initializedEnthalpy(fluid) : 0.0;
    }

    private static double initializedEnthalpy(SystemInterface fluid) {
      fluid.init(2);
      return fluid.getEnthalpy();
    }

    boolean matches(SystemInterface current, boolean adiabatic) {
      return current == fluid && aqueousTracers.equals(current.getAqueousTracerState())
          && phase == current.getPhase(0).getType() && forcedPhase == current.getForcedSinglePhaseType()
          && multiPhaseCheck == current.doMultiPhaseCheck()
          && (!adiabatic || (Double.isFinite(enthalpy) && Double.compare(enthalpy, initializedEnthalpy(current)) == 0));
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    InletState[] inlets = cachedInlets;
    if (!canCacheResult() || inlets == null || streams.isEmpty() || mixedStream == null || lastInletCompositions == null
        || lastInletComponentNames == null || streams.size() != lastNumberOfInputStreams
        || streams.size() != lastInletFlowRates.length || isSetOutTemperature != lastIsSetOutTemperature
        || doMultiPhaseCheck != lastDoMultiPhaseCheck || Double.compare(outTemperature, lastOutTemperature) != 0
        || Double.compare(specifiedOutletPressure, lastSpecifiedOutletPressure) != 0) {
      return true;
    }
    for (int streamIndex = 0; streamIndex < streams.size(); streamIndex++) {
      StreamInterface stream = streams.get(streamIndex);
      if (stream == null || stream.getThermoSystem() == null) {
        return true;
      }
      SystemInterface inletSystem = stream.getThermoSystem();
      if (!canCacheFeed(inletSystem) || inletSystem.getTemperature() != lastInletTemperatures[streamIndex]
          || inletSystem.getPressure() != lastInletPressures[streamIndex]
          || !java.util.Objects.equals(stream.getSpecification(), lastInletSpecifications[streamIndex])) {
        return true;
      }
      double flow = inletSystem.getFlowRate("kg/hr");
      double lastFlow = lastInletFlowRates[streamIndex];
      if ((flow <= getMinimumFlow()) != (lastFlow <= getMinimumFlow())) {
        return true;
      }
      if (flow > getMinimumFlow() && Math.abs(flow - lastFlow) / flow >= 1e-6) {
        return true;
      }
      neqsim.thermo.phase.PhaseInterface phase = inletSystem.getPhase(0);
      double[] lastComposition = lastInletCompositions[streamIndex];
      int numberOfComponents = phase.getNumberOfComponents();
      if (lastComposition == null || numberOfComponents != lastComposition.length) {
        return true;
      }
      for (int componentIndex = 0; componentIndex < numberOfComponents; componentIndex++) {
        if (phase.getComponent(componentIndex).getz() != lastComposition[componentIndex]
            || !Objects.equals(phase.getComponent(componentIndex).getName(),
                lastInletComponentNames[streamIndex][componentIndex])) {
          return true;
        }
      }
      if (!inlets[streamIndex].matches(inletSystem, !isSetOutTemperature)) {
        return true;
      }
    }
    return false;
  }

  /** Records the current inlet and mixer settings for subsequent recalculation checks. */
  private void updateRecalculationState() {
    cachedInlets = null;
    if (!canCacheResult()) {
      return;
    }
    int streamCount = streams.size();
    InletState[] inlets = new InletState[streamCount];
    lastNumberOfInputStreams = streamCount;
    lastInletTemperatures = new double[streamCount];
    lastInletPressures = new double[streamCount];
    lastInletFlowRates = new double[streamCount];
    lastInletCompositions = new double[streamCount][];
    String[][] componentNames = new String[streamCount][];
    lastInletSpecifications = new String[streamCount];
    for (int streamIndex = 0; streamIndex < streamCount; streamIndex++) {
      StreamInterface stream = streams.get(streamIndex);
      SystemInterface inletSystem = stream.getThermoSystem();
      if (!canCacheFeed(inletSystem)) {
        return;
      }
      inlets[streamIndex] = new InletState(inletSystem, !isSetOutTemperature);
      lastInletTemperatures[streamIndex] = inletSystem.getTemperature();
      lastInletPressures[streamIndex] = inletSystem.getPressure();
      lastInletFlowRates[streamIndex] = inletSystem.getFlowRate("kg/hr");
      lastInletCompositions[streamIndex] = inletSystem.getMolarComposition();
      componentNames[streamIndex] = inletSystem.getComponentNames().clone();
      lastInletSpecifications[streamIndex] = stream.getSpecification();
    }
    lastInletComponentNames = componentNames;
    lastIsSetOutTemperature = isSetOutTemperature;
    lastDoMultiPhaseCheck = doMultiPhaseCheck;
    lastOutTemperature = outTemperature;
    lastSpecifiedOutletPressure = specifiedOutletPressure;
    cachedInlets = inlets;
  }

  /**
   * Updates the recalculation state and calculation identifiers after a run.
   *
   * @param id calculation identifier
   */
  private void finishRun(UUID id) {
    AqueousTracerState tracers = AqueousTracerState.empty();
    for (StreamInterface inlet : streams) {
      tracers = tracers.plus(inlet.getFluid().getAqueousTracerState());
    }
    if (!tracers.isEmpty()) {
      mixedStream.getFluid().setAqueousTracerState(tracers);
    }

    updateRecalculationState();
    mixedStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
  }

  /**
   * Lets the mixture split into phases unless every active inlet is held in the same single phase.
   *
   * <p>
   * The outlet fluid starts as a copy of one inlet and takes over a phase that is forced there. A solvent that is held
   * as liquid must not turn the gas from another inlet into liquid, so the mixture is then flashed freely.
   * </p>
   *
   * @param mixture copy of the template inlet that becomes the outlet fluid
   * @param activeStreamIndices inlets with flow
   */
  private void releaseForcedPhaseUnlessShared(SystemInterface mixture, List<Integer> activeStreamIndices) {
    PhaseType forced = mixture.getForcedSinglePhaseType();
    if (forced == null) {
      return;
    }
    for (int streamIndex : activeStreamIndices) {
      if (streams.get(streamIndex).getThermoSystem().getForcedSinglePhaseType() != forced) {
        logger.warn("{}: not all inlets are forced to one {} phase, so the outlet can split into several phases",
            getName(), forced.getDesc());
        mixture.setForcePhaseTypes(false);
        return;
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    cachedInlets = null;
    boolean fallback = false;
    double enthalpy = 0.0;
    // ((Stream) streams.get(0)).getThermoSystem().display();

    // Freshly composed feeds have a mole inventory before their bulk mole fractions and enthalpy are initialized.
    for (StreamInterface inlet : streams) {
      SystemInterface fluid = inlet.getThermoSystem();
      if (!fluid.isInitialized() && fluid.getTotalNumberOfMoles() > 0.0) {
        inlet.run(id);
      }
    }

    // Check if all streams have zero/negligible flow
    List<Integer> activeStreamIndices = getCanonicalStreamIndices(true);
    boolean hasFlow = !activeStreamIndices.isEmpty();

    if (!hasFlow) {
      // All streams have zero flow. Use the same deterministic template ranking as an active
      // mix so inlet insertion order does not leak into the inactive outlet state.
      List<Integer> allStreamIndices = getCanonicalStreamIndices(false);
      templateStreamIndex = allStreamIndices.get(0);
      SystemInterface thermoSystem2 = streams.get(templateStreamIndex).getThermoSystem().clone();
      // Set all component moles to zero to reflect no flow
      for (int i = 0; i < thermoSystem2.getPhase(0).getNumberOfComponents(); i++) {
        thermoSystem2.getPhase(0).getComponent(i).setNumberOfmoles(0.0);
      }
      mixedStream.setThermoSystem(thermoSystem2);
      isActive(false);
      finishRun(id);
      return;
    }

    templateStreamIndex = activeStreamIndices.get(0);
    boolean inletMultiPhaseCheck = false;
    for (int streamIndex : activeStreamIndices) {
      inletMultiPhaseCheck |= streams.get(streamIndex).getThermoSystem().doMultiPhaseCheck();
    }
    SystemInterface thermoSystem2 = streams.get(templateStreamIndex).getThermoSystem().clone();
    thermoSystem2.setMultiPhaseCheck(doMultiPhaseCheck && inletMultiPhaseCheck);
    releaseForcedPhaseUnlessShared(thermoSystem2, activeStreamIndices);
    isActive(true);
    // System.out.println("total number of moles " +
    // thermoSystem2.getTotalNumberOfMoles());
    mixedStream.setThermoSystem(thermoSystem2);
    // thermoSystem2.display();
    if (streams.size() >= 2) {
      mixStream();
      if (hasTransportableMaterial(mixedStream)) {
        mixedStream.setPressure(lowestPressure);
        enthalpy = calcMixStreamEnthalpy();
        // System.out.println("temp guess " + guessTemperature());
        if (isSetOutTemperature) {
          mixedStream.setTemperature(outTemperature, "K");
        } else {
          mixedStream.getThermoSystem().setTemperature(guessTemperature());
        }
        // System.out.println("filan temp " + mixedStream.getTemperature());
        if (mixedStream.getFluid().getClass().getName().equals("neqsim.thermo.system.SystemSoreideWhitson")) {
          ((SystemSoreideWhitson) mixedStream.getFluid()).setSalinity(getMixedSalinity(), "mole/sec");
        }
        mixedStream.run();
        ThermodynamicOperations testOps = new ThermodynamicOperations(mixedStream.getThermoSystem());

        if (isSetOutTemperature) {
          if (!Double.isNaN(getOutTemperature())) {
            mixedStream.getThermoSystem().setTemperature(getOutTemperature());
          }
          testOps.TPflashForModel();
          mixedStream.getThermoSystem().init(2);
        } else {
          try {
            testOps.PHflash(enthalpy);
          } catch (Exception ex) {
            fallback = true;
            logger.error(ex.getMessage(), ex);
            if (!Double.isNaN(guessTemperature())) {
              mixedStream.getThermoSystem().setTemperature(guessTemperature());
              testOps.TPflashForModel();
            }
          }
        }
      } else {
        isActive(false);
      }
    } else {
      if (hasTransportableMaterial(mixedStream)) {
        // testOps.TPflash();
        mixedStream.getThermoSystem().init(2);
      } else {
        mixedStream.getThermoSystem().initProperties();
        isActive(false);
      }
    }

    finishRun(id);
    if (fallback) {
      cachedInlets = null;
    }
  }

  /**
   * Advances an algebraic mixer during a transient process calculation.
   *
   * <p>
   * A mixer has no independent material or energy inventory, so its transient behavior is the instantaneous
   * steady-state material and energy balance evaluated from the current inlet streams. The calculation identifier guard
   * prevents the equipment clock from advancing more than once when a transient integration method evaluates the
   * flowsheet repeatedly within one physical timestep.
   * </p>
   *
   * @param dt timestep in seconds
   * @param id calculation identifier shared by the timestep
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());
    run(id);
    if (!alreadyEvaluatedForStep) {
      increaseTime(dt);
    }
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.#####E0");

    JDialog dialog = new JDialog(new JFrame(), "Results from TPflash");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new FlowLayout());

    SystemInterface thermoSystem = mixedStream.getThermoSystem();
    thermoSystem.initPhysicalProperties();
    String[][] table = new String[50][5];
    table[0][0] = "";
    table[0][1] = "";
    table[0][2] = "";
    table[0][3] = "";
    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
        table[j + 1][0] = thermoSystem.getPhases()[0].getComponent(j).getName();
        buf = new StringBuffer();
        table[j + 1][i + 1] = nf.format(thermoSystem.getPhases()[i].getComponent(j).getx(), buf, test).toString();
        table[j + 1][4] = "[-]";
      }
      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][0] = "Density";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getPhysicalProperties().getDensity(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 2][4] = "[kg/m^3]";

      // Double.longValue(thermoSystem.getPhases()[i].getBeta());

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][0] = "PhaseFraction";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getBeta(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][4] = "[-]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][0] = "MolarMass";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getMolarMass() * 1000, buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][4] = "[kg/kmol]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][0] = "Cp";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][i + 1] = nf
          .format((thermoSystem.getPhases()[i].getCp() / (thermoSystem.getPhases()[i].getNumberOfMolesInPhase()
              * thermoSystem.getPhases()[i].getMolarMass() * 1000)), buf, test)
          .toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][4] = "[kJ/kg*K]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][0] = "Viscosity";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][i + 1] = nf
          .format((thermoSystem.getPhases()[i].getPhysicalProperties().getViscosity()), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][4] = "[kg/m*sec]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][0] = "Conductivity";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][i + 1] = nf
          .format(thermoSystem.getPhases()[i].getPhysicalProperties().getConductivity(), buf, test).toString();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][4] = "[W/m*K]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][0] = "Pressure";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][i + 1] = Double
          .toString(thermoSystem.getPhases()[i].getPressure());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][4] = "[bar]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][0] = "Temperature";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][i + 1] = Double
          .toString(thermoSystem.getPhases()[i].getTemperature());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][4] = "[K]";
      Double.toString(thermoSystem.getPhases()[i].getTemperature());

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][0] = "Stream";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][i + 1] = name;
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][4] = "-";
    }

    String[] names = {"", "Phase 1", "Phase 2", "Phase 3", "Unit"};
    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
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
   * Getter for the outlet temperature.
   *
   * @return outlet temperature in Kelvin
   */
  public double getOutletTemperature() {
    return outTemperature;
  }

  /**
   * Getter for the field <code>outTemperature</code>.
   *
   * @return outlet temperature in Kelvin
   * @deprecated use {@link #getOutletTemperature()} instead
   */
  @Deprecated
  public double getOutTemperature() {
    return getOutletTemperature();
  }

  /**
   * Set the outlet temperature of the mixer.
   *
   * @param outTemperature outlet temperature in Kelvin
   */
  public void setOutletTemperature(double outTemperature) {
    isSetOutTemperature(true);
    this.outTemperature = outTemperature;
  }

  /**
   * Setter for the field <code>outTemperature</code>.
   *
   * @param outTemperature outlet temperature in Kelvin
   * @deprecated use {@link #setOutletTemperature(double)} instead
   */
  @Deprecated
  public void setOutTemperature(double outTemperature) {
    setOutletTemperature(outTemperature);
  }

  /**
   * isSetOutTemperature.
   *
   * @return a boolean
   */
  public boolean isSetOutTemperature() {
    return isSetOutTemperature;
  }

  /**
   * isSetOutTemperature.
   *
   * @param isSetOutTemperature a boolean
   */
  public void isSetOutTemperature(boolean isSetOutTemperature) {
    this.isSetOutTemperature = isSetOutTemperature;
  }

  /**
   * Getter for the field <code>numberOfInputStreams</code>.
   *
   * @return a int
   */
  public int getNumberOfInputStreams() {
    return numberOfInputStreams;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    getOutletStream().run();
    double entrop = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      getStream(i).getFluid().init(3);
      entrop += getStream(i).getFluid().getEntropy(unit);
    }
    getOutletStream().getThermoSystem().init(3);
    return getOutletStream().getThermoSystem().getEntropy(unit) - entrop;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double inletFlow = 0.0;
    // Only count streams that have significant flow (were actually mixed)
    // to match the logic in mixStream() which skips negligible flows
    for (int i = 0; i < numberOfInputStreams; i++) {
      double streamFlow = getStream(i).getFlowRate(unit);
      if (streamFlow > getMinimumFlow()) {
        inletFlow += streamFlow;
      }
    }
    return getOutletStream().getFlowRate(unit) - inletFlow;
  }

  /**
   * Calculates the flow-weighted average salinity of the mixed stream. Assumes each input stream provides getSalinity()
   * and getFlowRate("kg/hr").
   *
   * @return mixed salinity (same unit as getSalinity() returns)
   */
  public double getMixedSalinity() {
    double totalSalinity = 0.0;

    for (StreamInterface stream : streams) {
      // Assumes getSalinity() exists in StreamInterface
      double salinity = 0.0;
      try {
        salinity = ((SystemSoreideWhitson) stream.getFluid()).getSalinity();
      } catch (Exception e) {
        logger.warn("Error mixing salinity for stream: " + stream.getName(), e);
      }
      totalSalinity += salinity;
    }
    return totalSalinity;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new MixerResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    MixerResponse res = new MixerResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the mixer setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>At least one input stream is connected</li>
   * <li>Mixed stream is initialized</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Mixer has no name", "Set mixer name in constructor: new Mixer(\"MyMixer\")");
    }

    // Check: At least one input stream is connected
    if (numberOfInputStreams == 0 || streams.isEmpty()) {
      result.addError("stream", "No input streams connected",
          "Add input streams: mixer.addStream(stream1); mixer.addStream(stream2)");
    }

    // Check: Mixed stream is initialized
    if (mixedStream == null) {
      result.addError("stream", "Mixed output stream not initialized",
          "Ensure at least one stream is added before running");
    }

    // Check: All input streams have valid fluid systems
    for (int i = 0; i < streams.size(); i++) {
      StreamInterface stream = streams.get(i);
      if (stream == null) {
        result.addError("stream", "Input stream at index " + i + " is null", "Ensure all added streams are valid");
      } else if (stream.getThermoSystem() == null) {
        result.addWarning("stream", "Input stream '" + stream.getName() + "' has no fluid system",
            "Ensure stream has valid thermodynamic system before mixing");
      }
    }

    // Warning: Single stream mixer (not typical usage)
    if (numberOfInputStreams == 1) {
      result.addWarning("usage", "Mixer has only one input stream",
          "Mixers typically combine multiple streams; consider using Stream directly");
    }

    return result;
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /**
   * Initialize mixer capacity constraints.
   */
  private void initializeMixerCapacityConstraints() {
    mixerCapacityConstraints.clear();

    // Pressure drop constraint
    if (designPressureDrop > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint dpConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "pressureDrop", "bar", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      dpConstraint.setDesignValue(designPressureDrop);
      dpConstraint.setDescription("Pressure drop across mixer");
      dpConstraint.setValueSupplier(() -> {
        // Calculate pressure drop as difference between lowest inlet and outlet
        if (mixedStream != null && !streams.isEmpty()) {
          double minInletP = Double.MAX_VALUE;
          for (StreamInterface s : streams) {
            if (s != null && s.getPressure("bara") < minInletP) {
              minInletP = s.getPressure("bara");
            }
          }
          return minInletP - mixedStream.getPressure("bara");
        }
        return 0.0;
      });
      mixerCapacityConstraints.put("pressureDrop", dpConstraint);
    }

    // Velocity constraint (if mechanical design available)
    if (mechanicalDesign != null && maxDesignVelocity > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint velConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "velocity", "m/s", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      velConstraint.setDesignValue(maxDesignVelocity);
      velConstraint.setDescription("Velocity in mixing header");
      velConstraint.setValueSupplier(() -> {
        if (mixedStream != null && mechanicalDesign.getHeaderDiameter() > 0) {
          double volumeFlow = mixedStream.getFlowRate("m3/hr") / 3600.0;
          double area = Math.PI * Math.pow(mechanicalDesign.getHeaderDiameter() / 2.0, 2);
          return volumeFlow / area;
        }
        return 0.0;
      });
      mixerCapacityConstraints.put("velocity", velConstraint);
    }
  }

  /**
   * Sets the design pressure drop.
   *
   * @param pressureDrop design pressure drop in bar
   */
  public void setDesignPressureDrop(double pressureDrop) {
    this.designPressureDrop = pressureDrop;
    initializeMixerCapacityConstraints();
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
    initializeMixerCapacityConstraints();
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
    return mixerCapacityAnalysisEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void setCapacityAnalysisEnabled(boolean enabled) {
    this.mixerCapacityAnalysisEnabled = enabled;
    if (enabled && mixerCapacityConstraints.isEmpty()) {
      initializeMixerCapacityConstraints();
    }
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    return java.util.Collections.unmodifiableMap(mixerCapacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : mixerCapacityConstraints.values()) {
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
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : mixerCapacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : mixerCapacityConstraints.values()) {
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
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : mixerCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        maxUtil = Math.max(maxUtil, constraint.getUtilization());
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    mixerCapacityConstraints.put(constraint.getName(), constraint);
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return mixerCapacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    mixerCapacityConstraints.clear();
  }
}
