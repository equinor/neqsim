package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import neqsim.process.dynamics.EventScheduler;
import neqsim.process.dynamics.TransientErrorStateBinding;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verifies thermal trials, rollback and area handoff across a cooler and its export pipe.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CoolerTransientTransactionTest extends neqsim.NeqSimTest {
  /**
   * Builds a dry-gas case with 45 K of cooling at design flow and a ten-second thermal lag.
   *
   * @return cooler initialized at the design point
   */
  private Cooler cooler() {
    SystemSrkEos fluid = new SystemSrkEos(353.15, 70.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(6.0, "kg/sec");
    feed.run();
    Cooler cooler = new Cooler("aftercooler", feed);
    cooler.configureDynamicTemperatureControl(21600.0, 80.0, 35.0, 20.0, "C");
    cooler.setDynamicTimeConstants(5.0, 10.0);
    cooler.run();
    cooler.setCalculateSteadyState(false);
    return cooler;
  }

  /** A repeated steady flash refreshes duty and outlet state but consumes no extra physical time. */
  @Test
  void steadyReevaluationAdvancesOnlyOnce() {
    Cooler cooler = cooler();
    cooler.setCalculateSteadyState(true);
    UUID id = UUID.randomUUID();
    cooler.runTransient(0.5, id);
    double duty = cooler.getDuty();
    cooler.setOutletTemperature(315.0);
    cooler.runTransient(0.5, id);
    assertEquals(0.5, cooler.getTime());
    assertEquals(315.0, cooler.getOutletTemperature(), 1.0e-8);
    assertTrue(cooler.getDuty() > duty);
    cooler.runTransient(0.5, null);
    cooler.runTransient(0.5, null);
    assertEquals(1.5, cooler.getTime());
  }

  /** An unconfigured transient cooler inherits pressure feedback that can mutate an unregistered inlet. */
  @Test
  void inheritedPressureFeedbackRestoresTheInlet() {
    StreamInterface feed = cooler().getInletStream();
    Cooler cooler = new Cooler("inherited", feed);
    cooler.setPressureDrop(1.0);
    cooler.setOutletTemperature(310.0);
    cooler.run();
    cooler.setCalculateSteadyState(false);
    Cooler.Snapshot snapshot = cooler.captureTransientState();
    UUID step = UUID.randomUUID();
    cooler.runTransient(1.0, step);
    assertEquals(69.0, feed.getPressure(), 1.0e-8);
    cooler.runTransient(1.0, step);
    assertEquals(69.0, feed.getPressure(), 1.0e-8);
    assertEquals(68.0, cooler.getOutletPressure(), 1.0e-8);
    assertEquals(1.0, cooler.getTime());
    cooler.restoreTransientState(snapshot);
    assertSame(feed, cooler.getInletStream());
    assertEquals(70.0, feed.getPressure(), 1.0e-8);
    assertEquals(69.0, cooler.getOutletPressure(), 1.0e-8);
    assertEquals(0.0, cooler.getTime());
  }

  /** Alter the live design and reuse the accepted scan after a rollback with no separate feed participant. */
  @Test
  void rejectionRestoresPolicyDutyAndPhysicalScan() {
    Cooler cooler = cooler();
    ProcessSystem area = new ProcessSystem();
    area.setAutomaticInitialStateSnapshotEnabled(false);
    area.add(cooler);
    cooler.setDynamicCoolingUtilityAvailable(false);
    UUID step = UUID.randomUUID();
    area.runTransient(1.0, step);
    StreamInterface feed = cooler.getInletStream();
    StreamInterface outlet = cooler.getOutletStream();
    EnergyStream heat = cooler.getEnergyStream();
    double duty = cooler.getDuty();
    double temperature = outlet.getTemperature();
    // A backward Euler step from 35 C toward 80 C with tau = 10 s.
    assertEquals(308.15 + 45.0 / 11.0, temperature, 1.0e-7);
    var originalPolicy = cooler.getDynamicTemperatureControlConfiguration();
    var utility = cooler.getUtilitySpecification();
    try (TransientStepTransaction trial = area.beginTransientStepTransaction()) {
      cooler.configureDynamicTemperatureControl(18000.0, 90.0, 45.0, 25.0, "C");
      cooler.setDynamicTimeConstants(2.0, 1.0);
      cooler.setDynamicCoolingUtilityAvailable(true);
      cooler.setCoolingValveOpening(80.0);
      cooler.setUtilitySupplyTemperature(25.0, "C");
      feed.setPressure(65.0);
      feed.run();
      area.runTransient(2.0, UUID.randomUUID());
      assertTrue(Math.abs(duty - heat.getDuty()) > 1.0);
      trial.rollback();
    }
    assertSame(feed, cooler.getInletStream());
    assertSame(outlet, cooler.getOutletStream());
    assertSame(outlet.getThermoSystem(), cooler.system);
    assertSame(heat, cooler.getEnergyStream());
    assertSame(utility, cooler.getUtilitySpecification());
    assertEquals(70.0, feed.getPressure(), 1.0e-8);
    assertEquals(originalPolicy, cooler.getDynamicTemperatureControlConfiguration());
    assertEquals(50.0, cooler.getCoolingValveOpening());
    assertEquals(duty, heat.getDuty());
    assertEquals(duty, cooler.getDuty());
    assertEquals(step, cooler.getCalculationIdentifier());
    assertEquals(1.0, area.getTime());
    cooler.runTransient(1.0, step);
    assertEquals(1.0, cooler.getTime());
    assertEquals(temperature, outlet.getTemperature(), 1.0e-8);
    assertEquals(duty, cooler.getDuty(), 1.0e-6);
  }

  /**
   * Builds an independent temperature scale for step doubling.
   *
   * @param owner equipment being measured
   * @param stream measured outlet
   * @return temperature binding with 0.02 K absolute tolerance
   */
  private TransientErrorStateBinding binding(neqsim.process.dynamics.TransientStateParticipant<?> owner,
      StreamInterface stream) {
    return new TransientErrorStateBinding(owner,
        () -> Arrays.asList(new TransientErrorStateVariable(owner.getTransientStateIdentity(), "temperature", "K",
            stream.getTemperature(), 0.02, 1.0e-9)));
  }

  /**
   * Tests an actual rejected full step at loss of cooling and compares the accepted result with two implicit half
   * steps. The cooler passes its live outlet to the pipe across the area boundary.
   */
  @Test
  void connectedAreasRejectThenAcceptOnePhysicalStep() {
    Cooler cooler = cooler();
    AdiabaticPipe pipe = new AdiabaticPipe("export", cooler.getOutletStream());
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    pipe.run();
    ProcessSystem upstream = new ProcessSystem("cooling");
    ProcessSystem downstream = new ProcessSystem("export");
    upstream.setAutomaticInitialStateSnapshotEnabled(false);
    downstream.setAutomaticInitialStateSnapshotEnabled(false);
    upstream.add(cooler);
    downstream.add(pipe);
    ProcessModel model = new ProcessModel();
    model.add("cooling", upstream);
    model.add("export", downstream);
    EventScheduler scheduler = new EventScheduler();
    scheduler.scheduleTransactionalEvent(0.0, "utility trip", () -> {
      cooler.setDynamicCoolingUtilityAvailable(false);
      // A non-idempotent valve change detects a replay that leaks a rejected trial into the next one.
      cooler.setCoolingValveOpening(cooler.getCoolingValveOpening() - 10.0);
    }, cooler.getTransientStateIdentity());
    model.setEventScheduler(scheduler);
    model.getTransientTransactionCoverage().assertComplete();
    AdaptiveTransientOptions options = new AdaptiveTransientOptions(0.01, 2.0, 8, 1,
        Arrays.asList(binding(cooler, cooler.getOutletStream()), binding(pipe, pipe.getOutletStream())));
    AdaptiveTransientResult result = model.runTransientAdaptive(2.0, UUID.randomUUID(), options);
    double dt = result.getAcceptedStepSeconds();
    assertTrue(result.getRejectedAttempts() > 0);
    assertTrue(result.getNormalizedError() <= 1.0);
    assertEquals(1, scheduler.getFiredEvents().size());
    assertTrue(scheduler.getPendingEvents().isEmpty());
    assertEquals(40.0, cooler.getCoolingValveOpening());
    assertTrue(dt < 2.0 && dt >= 0.01);
    assertEquals(dt, upstream.getTime(), 1.0e-12);
    assertEquals(dt, downstream.getTime(), 1.0e-12);
    assertEquals(dt, cooler.getTime(), 1.0e-12);
    assertEquals(dt, pipe.getTime(), 1.0e-12);
    assertSame(cooler.getOutletStream(), pipe.getInletStream());
    // Each accepted half step divides the approach to the 353.15 K inlet by 1 + (dt/2)/tau.
    double expected = 353.15 - 45.0 / Math.pow(1.0 + dt / 20.0, 2);
    assertEquals(expected, cooler.getOutletTemperature(), 1.0e-7);
    assertEquals(cooler.getInletStream().getFluid().getEnthalpy() + cooler.getDuty(),
        pipe.getInletStream().getFluid().getEnthalpy(), 1.0e-5);
    assertEquals(6.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
    assertTrue(pipe.getOutletPressure() < 70.0);
  }

  /**
   * A serialized cooler resumes at the same physical scan and can return to steady calculation.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void restartPreservesScanAndSteadyDispatch() throws Exception {
    Cooler cooler = cooler();
    cooler.setCoolingUtilityAvailabilityFraction(0.4);
    UUID step = UUID.randomUUID();
    cooler.runTransient(1.0, step);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(cooler);
    }
    Cooler copy;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      copy = (Cooler) input.readObject();
    }
    copy.runTransient(1.0, step);
    assertEquals(1.0, copy.getTime());
    assertEquals(cooler.getOutletTemperature(), copy.getOutletTemperature(), 1.0e-8);
    UUID next = UUID.randomUUID();
    cooler.runTransient(1.0, next);
    copy.runTransient(1.0, next);
    assertEquals(cooler.getDuty(), copy.getDuty(), 1.0e-6);
    copy.setCalculateSteadyState(true);
    copy.setOutletTemperature(310.0);
    copy.runTransient(1.0, UUID.randomUUID());
    assertEquals(310.0, copy.getOutletTemperature(), 1.0e-8);
    assertEquals(3.0, copy.getTime());
  }

  /**
   * Compares serial and partitioned trajectories at whole seconds, including a pressure pulse during the outage.
   */
  @Test
  void utilityTripPressurePulseAndRestartAgreeAcrossAreas() {
    double[][] coarse = null;
    double previousError = Double.POSITIVE_INFINITY;
    for (int subdivisions : new int[] {1, 2, 4}) {
      double[][] serial = trajectory(subdivisions, false);
      double[][] split = trajectory(subdivisions, true);
      for (int i = 0; i < serial.length; i++) {
        for (int j = 0; j < serial[i].length; j++) {
          assertEquals(serial[i][j], split[i][j], 1.0e-7);
          if (coarse != null) {
            assertEquals(serial[i][j], coarse[i][j], 0.01 * serial[i][j]);
          }
        }
      }
      // During the outage dT/dt = (353.15 K - T) / 10 s. Its closed-form solution is independent
      // of the numerical time integrator and gives the peak at the 10 s restart boundary.
      double peak = 353.15 - 45.0 * Math.exp(-6.0 / 10.0);
      double error = Math.abs(peak - serial[9][0]);
      assertTrue(error < previousError);
      assertTrue(error < 1.0 / subdivisions);
      previousError = error;
      coarse = serial;
    }
  }

  /**
   * Applies a six-second cooling outage at 4 s and a 2 bar feed pressure pulse from 6 to 12 s.
   *
   * @param subdivisions number of equal physical steps per second
   * @param partitioned whether export is in a downstream process area
   * @return cooler temperature in K and export pressure in bara at successive whole seconds
   */
  private double[][] trajectory(int subdivisions, boolean partitioned) {
    Cooler cooler = cooler();
    AdiabaticPipe pipe = new AdiabaticPipe("export", cooler.getOutletStream());
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    pipe.run();
    ProcessSystem cooling = new ProcessSystem("cooling");
    cooling.setAutomaticInitialStateSnapshotEnabled(false);
    cooling.add(cooler);
    ProcessModel model = new ProcessModel();
    model.add("cooling", cooling);
    ProcessSystem export = cooling;
    if (partitioned) {
      export = new ProcessSystem("export");
      export.setAutomaticInitialStateSnapshotEnabled(false);
      model.add("export", export);
    }
    export.add(pipe);
    double[][] samples = new double[16][2];
    double dt = 1.0 / subdivisions;
    double expected = 308.15;
    for (int second = 0; second < samples.length; second++) {
      boolean available = second < 4 || second >= 10;
      cooler.setDynamicCoolingUtilityAvailable(available);
      if (second == 6 || second == 12) {
        cooler.getInletStream().setPressure(second == 6 ? 72.0 : 70.0);
        cooler.getInletStream().run();
      }
      for (int step = 0; step < subdivisions; step++) {
        model.runTransientTransactional(dt, UUID.randomUUID());
        // Backward Euler at design flow with tau = 10 s. Utility loss makes the inlet the equilibrium.
        double equilibrium = available ? 308.15 : 353.15;
        expected = (10.0 * expected + dt * equilibrium) / (10.0 + dt);
        assertEquals(expected, cooler.getOutletTemperature(), 1.0e-7);
        assertEquals(cooler.getInletStream().getFluid().getEnthalpy() + cooler.getDuty(),
            pipe.getInletStream().getFluid().getEnthalpy(), 1.0e-5);
        assertEquals(6.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
        assertTrue(pipe.getOutletPressure() < cooler.getInletPressure());
      }
      assertEquals(second + 1.0, cooling.getTime());
      assertEquals(cooling.getTime(), export.getTime());
      assertEquals(cooling.getTime(), cooler.getTime());
      assertEquals(cooling.getTime(), pipe.getTime());
      samples[second][0] = cooler.getOutletTemperature();
      samples[second][1] = pipe.getOutletPressure();
    }
    assertTrue(samples[9][0] > samples[3][0]);
    assertTrue(samples[15][0] < samples[9][0]);
    assertTrue(samples[6][1] > samples[5][1] + 1.0);
    assertTrue(samples[12][1] < samples[11][1] - 1.0);
    return samples;
  }

  /** Reject foreign state, rewiring, external heat specifications and mutable subclass state. */
  @Test
  void unsupportedOwnershipBlocksReplay() {
    Cooler original = cooler();
    Cooler other = cooler();
    Cooler.Snapshot state = original.captureTransientState();
    assertThrows(IllegalArgumentException.class, () -> other.restoreTransientState(state));
    original.setOutletStream(other.getOutletStream());
    assertThrows(IllegalStateException.class, () -> original.restoreTransientState(state));
    other.setEnergyStream(new EnergyStream("external"));
    assertThrows(IllegalStateException.class, other::captureTransientState);
    Cooler extended = new Cooler("custom", original.getInletStream()) {
      private static final long serialVersionUID = 1L;
    };
    assertThrows(IllegalStateException.class, extended::captureTransientState);
    Cooler incomplete = new Cooler("empty");
    assertNotNull(incomplete.getTransientStateCoverageIssue());
  }
}
