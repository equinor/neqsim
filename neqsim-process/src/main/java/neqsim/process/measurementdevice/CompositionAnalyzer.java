package neqsim.process.measurementdevice;

import java.io.Serializable;
import java.util.UUID;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Online composition analyzer (gas chromatograph surrogate). Reports the mole fraction of a specified component in a
 * chosen phase of the attached stream.
 *
 * <p>
 * The analyzer is read-only: it does not modify the stream and does not implement {@code applyFieldValue}. The
 * measurement unit is dimensionless ("mole/mole").
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class CompositionAnalyzer extends StreamMeasurementDeviceBaseClass
    implements TransientMeasurementDevice, TransientStateParticipant<CompositionAnalyzer.CompositionAnalyzerState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();
  /** Whether process transient execution samples and holds one value per physical step. */
  private boolean transientSamplingEnabled = false;
  /** Physical-step identity associated with the held sample. */
  private UUID lastTransientSampleIdentifier;
  /** Held signal value in {@link #transientSampleUnit}. */
  private double transientSampleValue = Double.NaN;
  /** Engineering unit used when the held sample was produced. */
  private String transientSampleUnit = "mole/mole";

  /** Phase enumeration for the analyzer pickup point. */
  public enum AnalyzerPhase {
    /** Use the overall (total) feed composition. */
    OVERALL,
    /** First gas phase (phase index 0 when present). */
    GAS,
    /** First liquid phase (typically phase index 1 in a two-phase system). */
    LIQUID
  }

  private final String componentName;
  private final AnalyzerPhase analyzerPhase;

  /**
   * Constructor with default name derived from component.
   *
   * @param stream the stream to monitor
   * @param componentName the component to track
   * @param analyzerPhase the phase to sample
   */
  public CompositionAnalyzer(StreamInterface stream, String componentName, AnalyzerPhase analyzerPhase) {
    this("Composition Analyzer " + componentName, stream, componentName, analyzerPhase);
  }

  /**
   * Constructor.
   *
   * @param name device tag
   * @param stream the stream to monitor
   * @param componentName the component to track (must match a component in the stream)
   * @param analyzerPhase the phase to sample
   */
  public CompositionAnalyzer(String name, StreamInterface stream, String componentName, AnalyzerPhase analyzerPhase) {
    super(name, "mole/mole", stream);
    if (componentName == null || componentName.trim().isEmpty()) {
      throw new IllegalArgumentException("componentName must be non-blank");
    }
    if (analyzerPhase == null) {
      throw new IllegalArgumentException("analyzerPhase must be non-null");
    }
    this.componentName = componentName;
    this.analyzerPhase = analyzerPhase;
  }

  /**
   * Returns the tracked component name.
   *
   * @return component
   */
  public String getComponentName() {
    return componentName;
  }

  /**
   * Returns the analyzer pickup phase.
   *
   * @return phase
   */
  public AnalyzerPhase getAnalyzerPhase() {
    return analyzerPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getMeasuredValue(String unit) {
    return applySignalModifiers(getRawMoleFraction());
  }

  /**
   * Reads the unmodified composition at the configured pickup point.
   *
   * @return component mole fraction, or {@link Double#NaN} when the binding cannot be read
   */
  private double getRawMoleFraction() {
    SystemInterface fluid = stream == null ? null : stream.getThermoSystem();
    if (fluid == null || fluid.getNumberOfPhases() == 0 || !fluid.hasComponent(componentName, false)) {
      return Double.NaN;
    }
    if (analyzerPhase == AnalyzerPhase.OVERALL) {
      double totalMoles = fluid.getTotalNumberOfMoles();
      return totalMoles > 0.0 ? fluid.getComponent(componentName).getNumberOfmoles() / totalMoles : Double.NaN;
    }
    StateOfMatter pickup = analyzerPhase == AnalyzerPhase.GAS ? StateOfMatter.GAS : StateOfMatter.LIQUID;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      if (StateOfMatter.fromPhaseType(phase.getType()) == pickup) {
        return phase.getComponent(componentName).getx();
      }
    }
    return Double.NaN;
  }

  /**
   * Converts a mole fraction to a supported concentration unit.
   *
   * @param moleFraction component mole fraction
   * @param requestedUnit requested engineering unit
   * @return concentration in {@code requestedUnit}
   * @throws IllegalArgumentException if the unit is unsupported
   */
  private static double fromMoleFraction(double moleFraction, String requestedUnit) {
    String normalized = normalizeCompositionUnit(requestedUnit);
    if (normalized.equals("mole/mole") || normalized.equals("mol fraction") || normalized.equals("mole fraction")) {
      return moleFraction;
    }
    if (normalized.equals("mol%") || normalized.equals("mole%")) {
      return moleFraction * 100.0;
    }
    if (normalized.equals("ppm")) {
      return moleFraction * 1.0e6;
    }
    throw new IllegalArgumentException("Unsupported composition-analyser unit: " + requestedUnit);
  }

  /**
   * Converts a supported concentration value to mole fraction.
   *
   * @param value concentration value
   * @param sourceUnit source engineering unit
   * @return component mole fraction
   * @throws IllegalArgumentException if the unit is unsupported
   */
  private static double toMoleFraction(double value, String sourceUnit) {
    String normalized = normalizeCompositionUnit(sourceUnit);
    if (normalized.equals("mole/mole") || normalized.equals("mol fraction") || normalized.equals("mole fraction")) {
      return value;
    }
    if (normalized.equals("mol%") || normalized.equals("mole%")) {
      return value / 100.0;
    }
    if (normalized.equals("ppm")) {
      return value / 1.0e6;
    }
    throw new IllegalArgumentException("Unsupported composition-analyser unit: " + sourceUnit);
  }

  /**
   * Normalizes a composition engineering unit for comparison.
   *
   * @param unit engineering unit
   * @return lower-case trimmed unit
   * @throws IllegalArgumentException if the unit is null
   */
  private static String normalizeCompositionUnit(String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("Composition-analyser unit must not be null");
    }
    return unit.trim().toLowerCase(java.util.Locale.ROOT);
  }

  /** {@inheritDoc} */
  @Override
  public void setTransientSamplingEnabled(boolean enabled) {
    transientSamplingEnabled = enabled;
    if (!enabled) {
      clearTransientSample();
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isTransientSamplingEnabled() {
    return transientSamplingEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void sampleTransient(double dt, UUID physicalStepIdentifier) {
    if (!transientSamplingEnabled) {
      return;
    }
    if (physicalStepIdentifier == null) {
      throw new IllegalArgumentException("Composition-analyser physical-step identifier must not be null");
    }
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Composition-analyser sample interval must be finite and positive: " + dt);
    }
    if (physicalStepIdentifier.equals(lastTransientSampleIdentifier)) {
      return;
    }
    String sampleUnit = getUnit();
    double rawMoleFraction = getRawMoleFraction();
    if (!Double.isFinite(rawMoleFraction)) {
      throw new IllegalStateException("Composition analyser cannot sample the configured component and phase");
    }
    double rawValue = fromMoleFraction(rawMoleFraction, sampleUnit);
    transientSampleValue = applySignalModifiers(rawValue, dt);
    transientSampleUnit = sampleUnit;
    lastTransientSampleIdentifier = physicalStepIdentifier;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasTransientSample(UUID physicalStepIdentifier) {
    return transientSamplingEnabled && physicalStepIdentifier != null
        && physicalStepIdentifier.equals(lastTransientSampleIdentifier);
  }

  /** {@inheritDoc} */
  @Override
  public double getTransientSample(String requestedUnit) {
    if (lastTransientSampleIdentifier == null || !Double.isFinite(transientSampleValue)) {
      throw new IllegalStateException("Composition analyser has no held physical-step sample");
    }
    return fromMoleFraction(toMoleFraction(transientSampleValue, transientSampleUnit), requestedUnit);
  }

  /** Clears held physical-step sample state. */
  private void clearTransientSample() {
    lastTransientSampleIdentifier = null;
    transientSampleValue = Double.NaN;
    transientSampleUnit = getUnit();
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    System.out.println(getName() + " " + componentName + " [" + analyzerPhase + "] = " + getMeasuredValue("mole/mole"));
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "measurement:composition:" + transientStateParticipantId;
  }

  /**
   * The snapshot is complete only for the concrete local composition analyser.
   *
   * @return blocking diagnostic for descendants or external online-signal operation, otherwise {@code null}
   */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != CompositionAnalyzer.class) {
      return "composition-analyser subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return getMeasurementTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public CompositionAnalyzerState captureTransientState() {
    return new CompositionAnalyzerState(getTransientStateIdentity(), stream, captureMeasurementDeviceTransientState(),
        transientSamplingEnabled, lastTransientSampleIdentifier, transientSampleValue, transientSampleUnit);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(CompositionAnalyzerState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Composition analyser transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Composition analyser snapshot identity does not match " + getTransientStateIdentity());
    }
    stream = snapshot.stream;
    restoreMeasurementDeviceTransientState(snapshot.measurementState);
    transientSamplingEnabled = snapshot.transientSamplingEnabled;
    lastTransientSampleIdentifier = snapshot.lastTransientSampleIdentifier;
    transientSampleValue = snapshot.transientSampleValue;
    transientSampleUnit = snapshot.transientSampleUnit;
  }

  /** Immutable composition-analyser rollback point. */
  public static final class CompositionAnalyzerState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final StreamInterface stream;
    private final MeasurementDeviceTransientState measurementState;
    private final boolean transientSamplingEnabled;
    private final UUID lastTransientSampleIdentifier;
    private final double transientSampleValue;
    private final String transientSampleUnit;

    /**
     * Creates an immutable composition-analyser rollback point.
     *
     * @param stateIdentity stable participant identity
     * @param stream associated process stream
     * @param measurementState base measurement-device state
     * @param transientSamplingEnabled whether physical-step sampling is enabled
     * @param lastTransientSampleIdentifier held-sample physical-step identity
     * @param transientSampleValue held sample in the configured unit
     * @param transientSampleUnit configured unit at the sample instant
     */
    private CompositionAnalyzerState(String stateIdentity, StreamInterface stream,
        MeasurementDeviceTransientState measurementState, boolean transientSamplingEnabled,
        UUID lastTransientSampleIdentifier, double transientSampleValue, String transientSampleUnit) {
      this.stateIdentity = stateIdentity;
      this.stream = stream;
      this.measurementState = measurementState;
      this.transientSamplingEnabled = transientSamplingEnabled;
      this.lastTransientSampleIdentifier = lastTransientSampleIdentifier;
      this.transientSampleValue = transientSampleValue;
      this.transientSampleUnit = transientSampleUnit;
    }
  }
}
