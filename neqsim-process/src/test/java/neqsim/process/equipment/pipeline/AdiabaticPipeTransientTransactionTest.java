package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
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

/**
 * Tests the fixed-topology algebraic export pipe in the #6766 trial and retry sequence.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AdiabaticPipeTransientTransactionTest extends neqsim.NeqSimTest {
  /**
   * Creates a dry methane export line with an independently owned feed.
   *
   * @param name equipment tag
   * @return uncalculated pipe with a flashed inlet
   */
  private AdiabaticPipe pipe(String name) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    Stream inlet = new Stream(name + " feed", fluid);
    inlet.setFlowRate(6.0, "kg/sec");
    inlet.run();
    AdiabaticPipe pipe = new AdiabaticPipe(name, inlet);
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    return pipe;
  }

  /**
   * Registers only the pipe so a separate feed checkpoint cannot hide a missing restore.
   *
   * @param plant owning model
   * @param pipe independent export line
   * @return initialized process area
   */
  private ProcessSystem area(ProcessModel plant, AdiabaticPipe pipe) {
    ProcessSystem area = new ProcessSystem(pipe.getName());
    area.setAutomaticInitialStateSnapshotEnabled(false);
    area.add(pipe);
    area.run();
    plant.add(area.getName(), area);
    return area;
  }

  /**
   * Compares flow and both outlet state coordinates on full and half steps.
   *
   * @param pipe export line
   * @return scaled measurements for the adaptive driver
   */
  private TransientErrorStateBinding binding(AdiabaticPipe pipe) {
    String owner = pipe.getTransientStateIdentity();
    StreamInterface out = pipe.getOutletStream();
    return new TransientErrorStateBinding(pipe,
        () -> Arrays.asList(
            new TransientErrorStateVariable(owner, "temperature", "K", out.getTemperature(), 1.0e-6, 1.0e-8),
            new TransientErrorStateVariable(owner, "pressure", "bar", out.getPressure(), 1.0e-7, 1.0e-8),
            new TransientErrorStateVariable(owner, "mass", "kg/sec", out.getFlowRate("kg/sec"), 1.0e-8, 1.0e-8)));
  }

  /** Refine an algebraic step using the updated feed, with a single clock advance per non-null identifier. */
  @Test
  void repeatedEvaluationRefreshesOutletWithoutAdvancingTwice() {
    AdiabaticPipe pipe = pipe("export");
    UUID step = UUID.randomUUID();
    pipe.runTransient(0.5, step);
    double pressure = pipe.getOutletPressure();
    pipe.getInletStream().setFlowRate(7.0, "kg/sec");
    pipe.getInletStream().run();
    pipe.runTransient(0.5, step);
    assertEquals(0.5, pipe.getTime());
    assertTrue(pipe.getOutletPressure() < pressure);
    assertEquals(7.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
    pipe.runTransient(0.5, UUID.randomUUID());
    pipe.runTransient(0.5, null);
    pipe.runTransient(0.5, null);
    assertEquals(2.0, pipe.getTime());
  }

  /** An unchanged delivery pressure gives the same flow on repeated solves and from a different initial guess. */
  @Test
  void imposedPressureHasARepeatableFlow() {
    AdiabaticPipe first = pipe("first");
    AdiabaticPipe second = pipe("second");
    second.getInletStream().setFlowRate(12.0, "kg/sec");
    second.getInletStream().run();
    first.setOutletPressure(69.0);
    second.setOutletPressure(69.0);
    first.run();
    double flow = first.getOutletStream().getFlowRate("kg/sec");
    second.run();
    assertEquals(flow, second.getOutletStream().getFlowRate("kg/sec"), 1.0e-7);
    for (int step = 0; step < 4; step++) {
      first.runTransient(0.25, UUID.randomUUID());
      assertEquals(flow, first.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
    }
    assertEquals(1.0, first.getTime());
  }

  /** Reject an imposed-pressure flow solution and a thermal change, then accept the real one-second step. */
  @Test
  void rejectedPressureSolveRestoresFeedAndBothAreaClocks() {
    ProcessModel plant = new ProcessModel();
    AdiabaticPipe first = pipe("first");
    AdiabaticPipe second = pipe("second");
    ProcessSystem left = area(plant, first);
    ProcessSystem right = area(plant, second);
    plant.getTransientTransactionCoverage().assertComplete();
    StreamInterface feed = first.getInletStream();
    StreamInterface outlet = first.getOutletStream();
    UUID original = first.getCalculationIdentifier();
    double temperature = first.getOutletTemperature();
    double velocity = first.getVelocity();
    double pressureDrop = first.getPressureDrop();
    double enthalpy = feed.getFluid().getEnthalpy();
    // A pending specification may differ from the last solution.
    second.setOutletPressure(69.0);
    try (TransientStepTransaction trial = plant.beginTransientStepTransaction()) {
      first.setOutletPressure(68.0);
      first.setEnergyBalanceEnabled(false);
      first.setLength(4000.0);
      second.setOutletPressure(67.0);
      second.setOutletTemperature(325.0);
      plant.runTransient(1.0, UUID.randomUUID());
      assertTrue(Math.abs(feed.getFlowRate("kg/sec") - 6.0) > 0.01);
      assertEquals(68.0, first.getOutletPressure(), 1.0e-8);
      assertEquals(325.0, second.getOutletTemperature(), 1.0e-6);
      trial.rollback();
    }
    assertSame(feed, first.getInletStream());
    assertSame(outlet, first.getOutletStream());
    assertSame(first.system, outlet.getThermoSystem());
    assertEquals(original, first.getCalculationIdentifier());
    assertEquals(6.0, feed.getFlowRate("kg/sec"), 1.0e-8);
    assertEquals(enthalpy, feed.getFluid().getEnthalpy(), 1.0e-6);
    assertEquals(velocity, first.getVelocity());
    assertEquals(pressureDrop, first.getPressureDrop());
    assertEquals(5000.0, first.getLength());
    assertEquals(temperature, first.getOutletTemperature(), 1.0e-8);
    assertEquals(0.0, first.getTime());
    assertEquals(0.0, second.getTime());
    assertEquals(0.0, left.getTime());
    assertEquals(0.0, right.getTime());
    AdaptiveTransientOptions options = new AdaptiveTransientOptions(0.125, 1.0, 4, 1,
        Arrays.asList(binding(first), binding(second)));
    AdaptiveTransientResult accepted = plant.runTransientAdaptive(1.0, UUID.randomUUID(), options);
    assertEquals(1.0, accepted.getAcceptedStepSeconds());
    assertTrue(accepted.getNormalizedError() <= 1.0);
    assertEquals(1.0, left.getTime());
    assertEquals(1.0, right.getTime());
    assertEquals(1.0, first.getTime());
    assertEquals(1.0, second.getTime());
    assertEquals(temperature, first.getOutletTemperature(), 1.0e-6);
    assertEquals(69.0, second.getOutletPressure(), 1.0e-8);
    assertTrue(second.getOutletTemperature() < 313.15);
    assertEquals(second.getInletStream().getFlowRate("kg/sec"), second.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
  }

  /**
   * Replay a serialized checkpoint twice and reject unrelated owners and changed connections.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void serializedStateReplaysOnlyOnOriginalConnections() throws Exception {
    AdiabaticPipe first = pipe("export");
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(buffer)) {
      out.writeObject(first.captureTransientState());
    }
    AdiabaticPipe.TransientState checkpoint;
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(buffer.toByteArray()))) {
      checkpoint = (AdiabaticPipe.TransientState) in.readObject();
    }
    for (int i = 0; i < 2; i++) {
      first.setOutletPressure(69.0);
      first.runTransient(0.5, UUID.randomUUID());
      first.restoreTransientState(checkpoint);
      assertEquals(0.0, first.getTime());
      assertFalse(first.setPressureOut);
      assertEquals(6.0, first.getInletStream().getFlowRate("kg/sec"), 1.0e-8);
    }
    AdiabaticPipe other = pipe("export");
    assertThrows(IllegalArgumentException.class, () -> other.restoreTransientState(checkpoint));
    first.setOutletStream(other.getOutletStream());
    assertThrows(IllegalStateException.class, () -> first.restoreTransientState(checkpoint));
  }

  /** Block incomplete stream ownership and mutable state outside the algebraic snapshot. */
  @Test
  void unsupportedConfigurationsBlockCapture() {
    AdiabaticPipe empty = new AdiabaticPipe("empty");
    assertThrows(IllegalStateException.class, empty::captureTransientState);
    AdiabaticPipe aliased = pipe("shared");
    aliased.setOutletStream(aliased.getInletStream());
    assertThrows(IllegalStateException.class, aliased::captureTransientState);
    AdiabaticPipe constrained = pipe("limited");
    constrained.setMaxDesignPressureDrop(2.0);
    assertThrows(IllegalStateException.class, constrained::captureTransientState);
    AdiabaticPipe subclass = new AdiabaticPipe("extended", pipe("feed").getInletStream()) {
      private static final long serialVersionUID = 1L;
    };
    assertThrows(IllegalStateException.class, subclass::captureTransientState);
  }
}
