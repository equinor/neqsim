package neqsim.process.equipment.mixer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.AdaptiveTransientOptions;
import neqsim.process.dynamics.AdaptiveTransientResult;
import neqsim.process.dynamics.TransientErrorStateBinding;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Checks the standalone mixer boundary of the large-plant rollback qualification in #6766. */
class MixerTransientTransactionTest extends neqsim.NeqSimTest {
  /**
   * Builds a methane feed with known flow and thermal state.
   *
   * @param name feed tag
   * @param kelvin inlet temperature in K
   * @param rate methane flow in kg/s
   * @return initialized feed
   */
  private Stream feed(String name, double kelvin, double rate) {
    SystemSrkEos fluid = new SystemSrkEos(kelvin, 35.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(rate, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Registers only the mixer so upstream stream participants cannot mask a missed feed restore.
   *
   * @param area independent area
   * @param mixer mixer under test
   */
  private void connect(ProcessSystem area, Mixer mixer) {
    area.setAutomaticInitialStateSnapshotEnabled(false);
    mixer.addStream(feed("fresh", 300.0, 2.0));
    mixer.addStream(feed("return", 330.0, 1.0));
    area.add(mixer);
    area.run();
  }

  /**
   * Single-component algebraic mixing has no holdup. Compare flow and both intensive state coordinates.
   *
   * @param mixer pressure, temperature and throughput owner
   * @return scaled outlet measurements for the full and half-step comparison
   */
  private TransientErrorStateBinding binding(Mixer mixer) {
    String owner = mixer.getTransientStateIdentity();
    StreamInterface out = mixer.getOutletStream();
    return new TransientErrorStateBinding(mixer,
        () -> Arrays.asList(
            new TransientErrorStateVariable(owner, "temperature", "K", out.getTemperature(), 1.0e-6, 1.0e-8),
            new TransientErrorStateVariable(owner, "pressure", "bar", out.getPressure(), 1.0e-7, 1.0e-8),
            new TransientErrorStateVariable(owner, "mass", "kg/sec", out.getFlowRate("kg/sec"), 1.0e-8, 1.0e-8)));
  }

  /** Roll back both areas after a setpoint change and retry with only the accepted flow disturbance. */
  @Test
  void rejectedTrialLeavesNoSettingsOrExtraClockAdvance() {
    ProcessModel plant = new ProcessModel();
    ProcessSystem left = new ProcessSystem("left");
    ProcessSystem right = new ProcessSystem("right");
    Mixer first = new Mixer("first");
    Mixer second = new StaticMixer("second");
    connect(left, first);
    connect(right, second);
    plant.add("left", left);
    plant.add("right", right);
    plant.getTransientTransactionCoverage().assertComplete();
    StreamInterface feed = first.getStream(0);
    StreamInterface outlet = first.getOutletStream();
    double temperature = outlet.getTemperature();
    UUID initial = first.getCalculationIdentifier();
    // Deliberately diverge the live specification from the last successful calculation.
    first.setOutletPressure(34.0);
    try (TransientStepTransaction trial = plant.beginTransientStepTransaction()) {
      first.setPressure(30.0);
      first.setOutletPressure(29.0);
      first.setOutletTemperature(350.0);
      first.setMultiPhaseCheck(false);
      first.setPressureMismatchTolerance(2.0);
      second.getStream(1).setFlowRate(2.0, "kg/sec");
      plant.runTransient(1.0, UUID.randomUUID());
      assertEquals(350.0, outlet.getTemperature(), 1.0e-6);
      assertEquals(4.0, second.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
      trial.rollback();
    }
    assertSame(feed, first.getStream(0));
    assertSame(outlet, first.getOutletStream());
    assertEquals(initial, first.getCalculationIdentifier());
    assertEquals(35.0, feed.getPressure(), 1.0e-8);
    assertEquals(34.0, first.getOutletPressure(), 1.0e-8);
    assertEquals(temperature, outlet.getTemperature(), 1.0e-8);
    assertEquals(0.5, first.getPressureMismatchTolerance(), 1.0e-12);
    assertFalse(first.isSetOutTemperature());
    assertTrue(first.isDoMultiPhaseCheck());
    assertEquals(1.0, second.getStream(1).getFlowRate("kg/sec"), 1.0e-8);
    assertEquals(0.0, left.getTime());
    assertEquals(0.0, right.getTime());

    feed.setFlowRate(2.1, "kg/sec");
    AdaptiveTransientOptions policy = new AdaptiveTransientOptions(0.125, 1.0, 4, 1,
        Arrays.asList(binding(first), binding(second)));
    AdaptiveTransientResult accepted = plant.runTransientAdaptive(1.0, UUID.randomUUID(), policy);
    assertEquals(1.0, accepted.getAcceptedStepSeconds());
    assertTrue(accepted.getNormalizedError() <= 1.0);
    assertEquals(1.0, left.getTime());
    assertEquals(1.0, right.getTime());
    assertEquals(3.1, outlet.getFlowRate("kg/sec"), 1.0e-8);
    assertEquals(34.0, outlet.getPressure(), 1.0e-8);
    assertEquals(3.0, second.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
    for (Mixer mixer : new Mixer[] {first, second}) {
      assertEquals(1.0, mixer.getTime());
      // With no shaft, heat or inventory, inlet enthalpy fluxes sum to the product flux in W.
      double incoming = mixer.getStream(0).getFluid().getEnthalpy() + mixer.getStream(1).getFluid().getEnthalpy();
      assertEquals(incoming, mixer.getOutletStream().getFluid().getEnthalpy(), 0.1);
    }
  }

  /** A checkpoint can be replayed only on its original mixer, even after inlet replacement. */
  @Test
  void replayRestoresOriginalConnectionsAndRejectsForeignState() {
    Mixer mixer = new Mixer("blend");
    connect(new ProcessSystem(), mixer);
    StreamInterface original = mixer.getStream(0);
    Mixer.TransientState checkpoint = mixer.captureTransientState();
    mixer.replaceStream(0, feed("other", 280.0, 0.5));
    mixer.restoreTransientState(checkpoint);
    assertSame(original, mixer.getStream(0));
    mixer.setTemperature(320.0);
    mixer.restoreTransientState(checkpoint);
    assertEquals(300.0, original.getTemperature(), 1.0e-8);
    Mixer foreign = new Mixer("blend");
    assertThrows(IllegalArgumentException.class, () -> foreign.restoreTransientState(checkpoint));
  }

  /** No general rollback claim for unconnected equipment, mutable constraints or subclass state. */
  @Test
  void incompleteCoverageStillBlocksTransactions() {
    Mixer mixer = new Mixer("blend");
    assertThrows(IllegalStateException.class, mixer::captureTransientState);
    ProcessSystem area = new ProcessSystem();
    connect(area, mixer);
    mixer.setCapacityAnalysisEnabled(true);
    assertFalse(area.getTransientTransactionCoverage().isComplete());
    assertThrows(IllegalStateException.class, area::beginTransientStepTransaction);
    Mixer custom = new Mixer("custom") {
      private static final long serialVersionUID = 1L;
    };
    custom.addStream(feed("gas", 300.0, 1.0));
    assertThrows(IllegalStateException.class, custom::captureTransientState);
  }
}
