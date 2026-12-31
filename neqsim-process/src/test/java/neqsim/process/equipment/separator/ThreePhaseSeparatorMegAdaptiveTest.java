package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import neqsim.process.dynamics.AdaptiveTransientOptions;
import neqsim.process.dynamics.AdaptiveTransientResult;
import neqsim.process.dynamics.TransientErrorStateBinding;
import neqsim.process.dynamics.TransientErrorStateProvider;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Timestep refinement for the real CPA MEG step, with explicit 45/33 m3 initial liquid inventories.
 *
 * @author Even Solbraa
 * @version 1.0
 */
@Tag("slow")
class ThreePhaseSeparatorMegAdaptiveTest {
  /**
   * Component-aware error control is checked against independently stepped fine reference trajectories.
   *
   * @param reporter structured numerical evidence retained by the JUnit runner
   */
  @Test
  void megTransportConvergesWithAndWithoutPressureDisturbance(TestReporter reporter) {
    for (boolean pressureStep : new boolean[] {false, true}) {
      Result quarter = runCase(0.25, false, false, pressureStep);
      reporter.publishEntry("dt0.25 pressureStep=" + pressureStep, quarter.toString());
      Result eighth = runCase(0.125, false, false, pressureStep);
      reporter.publishEntry("dt0.125 pressureStep=" + pressureStep, eighth.toString());
      Result coarse = runCase(20.0, false, false, pressureStep);
      reporter.publishEntry("coarse20 pressureStep=" + pressureStep, coarse.toString());
      Result adaptive = runCase(20.0, true, false, pressureStep);
      Result automatic = runCase(20.0, false, true, pressureStep);
      reporter.publishEntry(pressureStep ? "MEG and pressure step" : "MEG composition step", "dt0.25=" + quarter
          + "; dt0.125=" + eighth + "; coarse20=" + coarse + "; adaptive=" + adaptive + "; automatic=" + automatic);
      assertTrue(relativeError(quarter.outletMegKgPerHour, eighth.outletMegKgPerHour) < 5.0e-4,
          "The two independent fixed-step references must converge");
      assertTrue(relativeError(coarse.outletMegKgPerHour, eighth.outletMegKgPerHour) > 5.0e-3,
          "A 20-second no-subdivision step must expose the transport error hidden by pressure/level checks");
      assertTrue(relativeError(adaptive.outletMegKgPerHour, eighth.outletMegKgPerHour) < 2.0e-3,
          "Adaptive outlet MEG must agree with the refined trajectory within 0.2 percent");
      assertTrue(relativeError(adaptive.commonGridRecoveryKg, eighth.commonGridRecoveryKg) < 2.0e-3,
          "Compare recovery on the same 0/20/40/60-second quadrature grid");
      assertTrue(relativeError(automatic.outletMegKgPerHour, eighth.outletMegKgPerHour) < 2.0e-3);
      assertTrue(adaptive.rejectedAttempts > 0, "The requested coarse step must be rejected numerically");
      assertTrue(adaptive.maximumAcceptedError <= 1.0);
      assertEquals(60.0, adaptive.timeSeconds, 1.0e-8);
      assertTrue(eighth.outletMegKgPerHour > 1.0 && eighth.outletMegKgPerHour < 500.0);
    }
  }

  /**
   * Run one isolated six-unit case, preserving the original automatic subdivision policy unless explicitly selected.
   *
   * @param step requested outer step in seconds
   * @param adaptive use the existing full-step versus two-half-step coordinator
   * @param automatic use the original stability-based subdivision
   * @param pressureStep also raise upstream pressure from 29 to 30 bara
   * @return independently accumulated trajectory evidence
   */
  private static Result runCase(double step, boolean adaptive, boolean automatic, boolean pressureStep) {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    model.separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    model.separator.initializeTransientCalculation();
    model.applyMegStep();
    if (pressureStep) {
      model.feed.getFluid().setPressure(30.0);
      model.feed.run(UUID.randomUUID());
    }
    model.process.setAutomaticTransientSubstepping(automatic);
    AdaptiveTransientOptions options = adaptive ? options(model) : null;
    Result result = new Result();
    double[] samples = new double[4];
    samples[0] = megRate(model.separator);
    double nextStep = step;
    long start = System.nanoTime();
    for (int sample = 1; sample < samples.length; sample++) {
      double target = sample * 20.0;
      while (target - model.process.getTime() > 1.0e-9) {
        double dt = Math.min(nextStep, target - model.process.getTime());
        if (adaptive) {
          AdaptiveTransientResult accepted = model.process.runTransientAdaptive(dt, UUID.randomUUID(), options);
          result.rejectedAttempts += accepted.getRejectedAttempts();
          result.maximumAcceptedError = Math.max(result.maximumAcceptedError, accepted.getNormalizedError());
          nextStep = accepted.getSuggestedNextStepSeconds();
        } else {
          model.process.runTransient(dt, UUID.randomUUID());
          result.internalSubsteps += model.process.getLastTransientSubstepCount();
        }
        result.acceptedSteps++;
        assertTrue(result.acceptedSteps < 2000, "The bounded regression must make time progress");
      }
      samples[sample] = megRate(model.separator);
    }
    result.wallSeconds = (System.nanoTime() - start) * 1.0e-9;
    result.timeSeconds = model.process.getTime();
    result.outletMegKgPerHour = samples[3];
    result.commonGridRecoveryKg = 10.0 * (samples[0] + 2.0 * samples[1] + 2.0 * samples[2] + samples[3]) / 3600.0;
    return result;
  }

  /**
   * Bind every real participant, with fixed physical scales chosen explicitly for this regression.
   *
   * @param model solved and initialized six-unit model
   * @return existing adaptive options with component, phase and thermal coverage
   */
  private static AdaptiveTransientOptions options(ThreePhaseSeparatorPadInventoryTest.Case model) {
    Map<String, Double> scales = new LinkedHashMap<String, Double>();
    scales.put("mol", 0.05);
    scales.put("mol/s", 1.0e-5);
    scales.put("m3", 1.0e-4);
    scales.put("J", 1000.0);
    scales.put("W", 100.0);
    scales.put("Pa", 10.0);
    scales.put("K", 1.0e-3);
    scales.put("1", 1.0e-5);
    List<TransientErrorStateBinding> bindings = new ArrayList<TransientErrorStateBinding>();
    for (ProcessEquipmentInterface unit : model.process.getUnitOperations()) {
      if (unit == model.separator) {
        bindings.add(new SeparatorTransientErrorStateProvider(model.separator, scales, 1.0e-4).asBinding());
      } else {
        bindings.add(new TransientErrorStateBinding((TransientStateParticipant<?>) unit,
            new BoundaryErrorStateProvider(unit, scales, 1.0e-4)));
      }
    }
    return new AdaptiveTransientOptions(1.0e-4, 20.0, 20, 1, bindings);
  }

  /**
   * Read the actual aqueous product MEG rate without introducing a separate tracer model.
   *
   * @param separator current separator
   * @return MEG mass rate in kg/h
   */
  private static double megRate(ThreePhaseSeparator separator) {
    SystemInterface water = separator.getWaterOutStream().getFluid();
    return water.getComponent("MEG").getNumberOfmoles() * water.getComponent("MEG").getMolarMass() * 3600.0;
  }

  /**
   * Compare two positive breakthrough/recovery measurements.
   *
   * @param actual measured trajectory result
   * @param reference finer-step result
   * @return absolute relative discrepancy
   */
  private static double relativeError(double actual, double reference) {
    return Math.abs(actual - reference) / Math.abs(reference);
  }

  /** Compact recorded evidence, including cost rather than an assumed adaptive speedup. */
  private static final class Result {
    private double outletMegKgPerHour;
    private double commonGridRecoveryKg;
    private double wallSeconds;
    private double timeSeconds;
    private double maximumAcceptedError;
    private int acceptedSteps;
    private int rejectedAttempts;
    private int internalSubsteps;

    /** {@inheritDoc} */
    @Override
    public String toString() {
      return "MEG=" + outletMegKgPerHour + " kg/h, recovery=" + commonGridRecoveryKg + " kg, steps=" + acceptedSteps
          + ", rejected=" + rejectedAttempts + ", substeps=" + internalSubsteps + ", maxError=" + maximumAcceptedError
          + ", wall=" + wallSeconds + " s";
    }
  }

  /** Fixed-schema read-only numerical provider for this fixture's steady feed and four dynamic valves. */
  private static final class BoundaryErrorStateProvider implements TransientErrorStateProvider {
    private static final long serialVersionUID = 1000L;
    private final ProcessEquipmentInterface unit;
    private final Map<String, Double> scales;
    private final double relative;

    /**
     * Retain the live participant and test policy.
     *
     * @param unit feed or throttling valve
     * @param scales absolute physical-unit scales
     * @param relative relative scale
     */
    BoundaryErrorStateProvider(ProcessEquipmentInterface unit, Map<String, Double> scales, double relative) {
      this.unit = unit;
      this.scales = scales;
      this.relative = relative;
    }

    /** {@inheritDoc} */
    @Override
    public List<TransientErrorStateVariable> getTransientErrorState() {
      List<TransientErrorStateVariable> values = new ArrayList<TransientErrorStateVariable>();
      if (unit instanceof Stream) {
        addFluid(values, "stream", ((Stream) unit).getFluid());
      } else {
        ThrottlingValve valve = (ThrottlingValve) unit;
        addFluid(values, "inlet", valve.getInletStream().getFluid());
        addFluid(values, "outlet", valve.getOutletStream().getFluid());
        addFluid(values, "internal", valve.getThermoSystem());
        add(values, "opening", "1", valve.getPercentValveOpening() / 100.0);
        add(values, "targetOpening", "1", valve.getTargetPercentValveOpening() / 100.0);
      }
      return values;
    }

    /**
     * Capture every component and phase transport rate, including absent phases as zeros.
     *
     * @param values accumulated error state
     * @param prefix stream port identity
     * @param fluid current flow-basis thermodynamic system
     */
    private void addFluid(List<TransientErrorStateVariable> values, String prefix, SystemInterface fluid) {
      add(values, prefix + "/pressure", "Pa", fluid.getPressure("Pa"));
      add(values, prefix + "/temperature", "K", fluid.getTemperature());
      add(values, prefix + "/enthalpy", "W", fluid.getEnthalpy());
      for (String component : new String[] {"methane", "n-heptane", "nC10", "water", "MEG"}) {
        add(values, prefix + "/total/" + component, "mol/s", fluid.getComponent(component).getNumberOfmoles());
        for (String type : new String[] {"gas", "oil", "aqueous"}) {
          PhaseInterface phase = fluid.hasPhaseType(type) ? fluid.getPhase(type) : null;
          add(values, prefix + "/" + type + "/" + component, "mol/s",
              phase == null ? 0.0 : phase.getComponent(component).getNumberOfMolesInPhase());
        }
      }
    }

    /**
     * Append one explicitly scaled scalar.
     *
     * @param values accumulated state
     * @param identity stable variable identity
     * @param physicalUnit unit of value and absolute scale
     * @param value current finite value
     */
    private void add(List<TransientErrorStateVariable> values, String identity, String physicalUnit, double value) {
      values.add(new TransientErrorStateVariable(((TransientStateParticipant<?>) unit).getTransientStateIdentity(),
          identity, physicalUnit, value, scales.get(physicalUnit), relative));
    }
  }
}
