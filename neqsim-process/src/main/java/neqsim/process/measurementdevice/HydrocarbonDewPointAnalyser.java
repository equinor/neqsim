package neqsim.process.measurementdevice;

import java.io.Serializable;
import java.util.UUID;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.IsNaNException;
import neqsim.util.unit.TemperatureUnit;

/**
 * HydrocarbonDewPointAnalyser class.
 *
 * <p>
 * Concrete local instances participate in transient-step transactions. The snapshot restores the stream binding,
 * reference pressure, method and inherited measurement/alarm state. Descendants and online-signal operation remain
 * fail-closed.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class HydrocarbonDewPointAnalyser extends StreamMeasurementDeviceBaseClass
    implements TransientStateParticipant<HydrocarbonDewPointAnalyser.HydrocarbonDewPointAnalyserState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Persistent identity used only for transient transaction provenance. */
  private String transientStateParticipantId = UUID.randomUUID().toString();
  /** Local stability probes on either side of the candidate temperature, in kelvin. */
  private static final double PROBE_K = 0.05;

  private double referencePressure = 50.0;
  private String method = "EOS";

  /**
   * Constructor for HydrocarbonDewPointAnalyser.
   *
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public HydrocarbonDewPointAnalyser(StreamInterface stream) {
    this("HydrocarbonDewPointAnalyser", stream);
  }

  /**
   * Constructor for HydrocarbonDewPointAnalyser.
   *
   * @param name Name of HydrocarbonDewPointAnalyser
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public HydrocarbonDewPointAnalyser(String name, StreamInterface stream) {
    super(name, "K", stream);
    setConditionAnalysisMaxDeviation(1.0);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    try {
      // System.out.println("total water production [kg/dag]" +
      // stream.getThermoSystem().getPhase(0).getComponent("water").getNumberOfmoles() *
      // stream.getThermoSystem().getPhase(0).getComponent("water").getMolarMass()*3600*24);
      // System.out.println("water in phase 1 (ppm) " +
      // stream.getThermoSystem().getPhase(0).getComponent("water").getx()*1e6);
    } finally {
    }
  }

  /**
   * Find the onset of hydrocarbon condensation on cooling at the reference pressure. A lower retrograde root is also a
   * solution of the dew equation, but its phase change is reversed.
   *
   * @param unit temperature unit for the result
   * @return temperature of a verified cooling boundary
   * @throws IllegalStateException if no cooling boundary can be verified
   * @throws IllegalArgumentException for an invalid pressure or temperature unit
   */
  @Override
  public double getMeasuredValue(String unit) {
    if (!Double.isFinite(referencePressure) || referencePressure <= 0.0) {
      throw new IllegalArgumentException("Hydrocarbon dew point requires a finite positive pressure in bara");
    }
    SystemInterface dry = stream.getThermoSystem().clone();
    if (dry.hasComponent("water")) {
      dry.removeComponent("water");
    }
    if (dry.getNumberOfComponents() == 0 || !(dry.getTotalNumberOfMoles() > 0.0)) {
      throw new IllegalStateException("No dry composition available for hydrocarbon dew point");
    }
    dry.setPressure(referencePressure, "bara");

    // Try a warmer initial estimate before the legacy seed. Never reuse a failed flash's working state.
    Exception failure = null;
    for (double startC : new double[] {20.0, -10.0, 50.0}) {
      double candidate;
      boolean verified;
      try {
        SystemInterface trial = dry.clone();
        trial.setTemperature(startC, "C");
        new ThermodynamicOperations(trial).dewPointTemperatureFlash(false);
        candidate = trial.getTemperature();
        verified = Double.isFinite(candidate) && candidate > PROBE_K && condensesOnCooling(dry, candidate);
      } catch (IsNaNException | RuntimeException ex) {
        failure = ex;
        continue;
      }
      if (verified) {
        return TemperatureUnit.convert(candidate, "K", unit);
      }
    }
    throw new IllegalStateException("No hydrocarbon dew point verified on cooling at " + referencePressure + " bara",
        failure);
  }

  /**
   * Check the phase direction on independent copies of the original dry composition. Pure substances pass directly from
   * vapour to liquid without a finite two-phase temperature interval.
   *
   * @param dry pressure-adjusted dry fluid
   * @param temperature candidate in kelvin
   * @return whether cooling introduces a liquid phase
   */
  private boolean condensesOnCooling(SystemInterface dry, double temperature) {
    SystemInterface warm = dry.clone();
    warm.setTemperature(temperature + PROBE_K);
    new ThermodynamicOperations(warm).TPflash();
    if (warm.getNumberOfPhases() != 1 || !warm.hasPhaseType("gas")) {
      return false;
    }
    SystemInterface cold = dry.clone();
    cold.setTemperature(temperature - PROBE_K);
    new ThermodynamicOperations(cold).TPflash();
    return cold.hasPhaseType("oil") && (dry.getNumberOfComponents() == 1 || cold.hasPhaseType("gas"));
  }

  /**
   * Getter for the field <code>referencePressure</code>.
   *
   * @return Reference pressure in bara
   */
  public double getReferencePressure() {
    return referencePressure;
  }

  /**
   * Setter for the field <code>referencePressure</code>.
   *
   * @param referencePressure Reference pressure to set in in bara
   */
  public void setReferencePressure(double referencePressure) {
    this.referencePressure = referencePressure;
  }

  /**
   * Getter for the field <code>method</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public String getMethod() {
    return method;
  }

  /**
   * Setter for the field <code>method</code>.
   *
   * @param method a {@link java.lang.String} object
   */
  public void setMethod(String method) {
    this.method = method;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateParticipantId == null || transientStateParticipantId.trim().isEmpty()) {
      transientStateParticipantId = UUID.randomUUID().toString();
    }
    return "measurement:hydrocarbon-dew-point:" + transientStateParticipantId;
  }

  /**
   * The snapshot is complete only for the concrete local analyser.
   *
   * @return blocking diagnostic for descendants or external online-signal operation, otherwise {@code null}
   */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != HydrocarbonDewPointAnalyser.class) {
      return "hydrocarbon-dew-point-analyser subclass " + getClass().getName()
          + " must provide a snapshot that includes subclass-owned mutable state";
    }
    return getMeasurementTransientStateCoverageIssue();
  }

  /** {@inheritDoc} */
  @Override
  public HydrocarbonDewPointAnalyserState captureTransientState() {
    return new HydrocarbonDewPointAnalyserState(getTransientStateIdentity(), stream, referencePressure, method,
        captureMeasurementDeviceTransientState());
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(HydrocarbonDewPointAnalyserState snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Hydrocarbon-dew-point analyser transient snapshot cannot be null");
    }
    if (!getTransientStateIdentity().equals(snapshot.stateIdentity)) {
      throw new IllegalArgumentException(
          "Hydrocarbon-dew-point analyser snapshot identity does not match " + getTransientStateIdentity());
    }
    stream = snapshot.stream;
    referencePressure = snapshot.referencePressure;
    method = snapshot.method;
    restoreMeasurementDeviceTransientState(snapshot.measurementState);
  }

  /** Immutable hydrocarbon-dew-point-analyser rollback point. */
  public static final class HydrocarbonDewPointAnalyserState implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String stateIdentity;
    private final StreamInterface stream;
    private final double referencePressure;
    private final String method;
    private final MeasurementDeviceTransientState measurementState;

    private HydrocarbonDewPointAnalyserState(String stateIdentity, StreamInterface stream, double referencePressure,
        String method, MeasurementDeviceTransientState measurementState) {
      this.stateIdentity = stateIdentity;
      this.stream = stream;
      this.referencePressure = referencePressure;
      this.method = method;
      this.measurementState = measurementState;
    }
  }
}
