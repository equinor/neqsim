package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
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
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Exercises rejected liquid pump steps and accepted delivery to a downstream area.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PumpTransientTransactionTest extends neqsim.NeqSimTest {
  /**
   * Uses liquid decane well away from saturation, with a pressure target independent of the driver speed.
   *
   * @return pump at 20 bara discharge with a two-second pressure lag
   */
  private Pump pump() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 5.0);
    fluid.addComponent("nC10", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(2.0, "kg/sec");
    feed.run();
    Pump pump = new Pump("transfer", feed);
    pump.setOutletPressure(20.0);
    pump.setIsentropicEfficiency(0.75);
    pump.run();
    pump.setCalculateSteadyState(false);
    pump.setDynamicOutletPressure(20.0);
    pump.setOutletPressureTimeConstant(2.0);
    pump.setDynamicSpeed(1000.0);
    pump.setSpeedRampRate(100.0);
    return pump;
  }

  /** A new inlet iterate changes work, while the shaft ramp, driver load and clock advance only once. */
  @Test
  void repeatedStepRefreshesWorkOncePerPhysicalInterval() {
    Pump pump = pump();
    pump.setSpeed(1500.0);
    pump.setPowerRampRate(100.0);
    pump.setOutletPressure(30.0);
    UUID step = UUID.randomUUID();
    pump.runTransient(0.5, step);
    double work = pump.getPower();
    pump.getInletStream().setFlowRate(3.0, "kg/sec");
    pump.getInletStream().run();
    pump.runTransient(0.5, step);
    assertEquals(0.5, pump.getTime());
    assertEquals(1050.0, pump.getDynamicSpeed());
    assertEquals(50.0, pump.getDynamicPower());
    assertEquals(30.0 - 10.0 * Math.exp(-0.25), pump.getOutletPressure(), 1.0e-8);
    assertTrue(pump.getPower() > 1.4 * work);
    pump.setCalculateSteadyState(true);
    UUID steady = UUID.randomUUID();
    pump.runTransient(0.5, steady);
    pump.runTransient(0.5, steady);
    assertEquals(1.0, pump.getTime());
    pump.runTransient(0.5, null);
    pump.runTransient(0.5, null);
    assertEquals(2.0, pump.getTime());
  }

  /** A rejected stop cannot leave zero shaft work or an advanced coastdown in the accepted process. */
  @Test
  void rejectedStopRestoresLiveConnectionsAndCachedRun() {
    Pump pump = pump();
    ProcessSystem area = new ProcessSystem();
    area.setAutomaticInitialStateSnapshotEnabled(false);
    area.add(pump);
    UUID step = UUID.randomUUID();
    area.runTransient(1.0, step);
    var outlet = pump.getOutletStream();
    var feed = pump.getInletStream();
    EnergyStream shaft = pump.getEnergyStream();
    double power = pump.getPower();
    assertTrue(power > 0.0);
    assertFalse(pump.needRecalculation());
    try (TransientStepTransaction trial = area.beginTransientStepTransaction()) {
      pump.trip();
      pump.setTripCoastdownTimeConstant(0.1);
      pump.setStoppedSpeed(1.0);
      pump.setSpeed(2000.0);
      pump.setOutletPressure(35.0);
      feed.setPressure(6.0);
      feed.run();
      area.runTransient(1.0, UUID.randomUUID());
      assertEquals(0.0, pump.getPower());
      assertEquals(0.0, shaft.getDuty());
      assertEquals(6.0, pump.getOutletPressure(), 1.0e-8);
      trial.rollback();
    }
    assertSame(shaft, pump.getEnergyStream());
    assertSame(feed, pump.getInletStream());
    assertSame(outlet, pump.getOutletStream());
    assertSame(outlet.getThermoSystem(), pump.getThermoSystem());
    assertEquals(5.0, feed.getPressure(), 1.0e-8);
    assertEquals(20.0, outlet.getPressure(), 1.0e-8);
    assertEquals(1000.0, pump.getSpeed());
    assertEquals(1000.0, pump.getDynamicSpeed());
    assertEquals(power, pump.getPower());
    assertEquals(power, pump.getDynamicPower());
    assertEquals(power, shaft.getDuty());
    assertEquals(step, pump.getCalculationIdentifier());
    assertFalse(pump.isTripped());
    assertFalse(pump.needRecalculation());
    pump.runTransient(1.0, step);
    assertEquals(1.0, pump.getTime());
    assertEquals(1.0, area.getTime());
  }

  /** A pressure slew limit makes one long step differ from two half steps as the lag takes over. */
  @Test
  void adaptiveRetryAppliesOnePressureAndSpeedCommand() {
    Pump pump = pump();
    pump.setOutletPressureRampRate(3.5);
    ProcessSystem area = new ProcessSystem();
    area.setAutomaticInitialStateSnapshotEnabled(false);
    area.add(pump);
    ProcessModel model = new ProcessModel();
    model.add("transfer", area);
    EventScheduler scheduler = new EventScheduler();
    scheduler.scheduleTransactionalEvent(0.0, "raise delivery", () -> {
      pump.setSpeed(pump.getSpeed() + 100.0);
      pump.setOutletPressure(30.0);
    }, pump.getTransientStateIdentity());
    model.setEventScheduler(scheduler);
    TransientErrorStateBinding pressure = new TransientErrorStateBinding(pump,
        () -> List.of(new TransientErrorStateVariable(pump.getTransientStateIdentity(), "pressure", "bara",
            pump.getOutletPressure(), 0.01, 1.0e-9)));
    AdaptiveTransientOptions options = new AdaptiveTransientOptions(0.01, 2.0, 8, 1, List.of(pressure));
    AdaptiveTransientResult result = model.runTransientAdaptive(2.0, UUID.randomUUID(), options);
    double dt = result.getAcceptedStepSeconds();
    assertTrue(result.getRejectedAttempts() > 0);
    assertTrue(result.getNormalizedError() <= 1.0);
    assertTrue(dt >= 0.01 && dt < 2.0);
    assertEquals(dt, area.getTime(), 1.0e-12);
    assertEquals(dt, pump.getTime(), 1.0e-12);
    assertEquals(1, scheduler.getFiredEvents().size());
    assertEquals(1100.0, pump.getSpeed());
    assertEquals(20.0 + 3.5 * dt, pump.getOutletPressure(), 1.0e-8);
    assertEquals(1000.0 + 100.0 * Math.min(dt, 1.0), pump.getDynamicSpeed(), 1.0e-8);
  }

  /** Reject unsupported connections and foreign snapshots before changing the pump. */
  @Test
  void invalidCoverageFailsClosed() {
    Pump pump = pump();
    Pump.Snapshot state = pump.captureTransientState();
    Pump other = pump();
    assertThrows(IllegalArgumentException.class, () -> other.restoreTransientState(state));
    pump.setCheckNPSH(true);
    assertNotNull(pump.getTransientStateCoverageIssue());
    assertThrows(IllegalStateException.class, pump::captureTransientState);
    pump.setCheckNPSH(false);
    pump.setEnergyStream(new EnergyStream("motor"));
    assertThrows(IllegalStateException.class, pump::captureTransientState);
    assertThrows(IllegalStateException.class, () -> pump.restoreTransientState(state));
  }

  /** Compare common samples across the trip and restart at three step sizes and two area layouts. */
  @Test
  void splitDeliveryMatchesSingleAreaAfterRestart() {
    double[][] reference = delivery(1, false);
    for (int subdivisions : new int[] {1, 2, 4}) {
      double[][] split = delivery(subdivisions, true);
      double[][] serial = subdivisions == 1 ? reference : delivery(subdivisions, false);
      for (int second = 0; second < reference.length; second++) {
        for (int variable = 0; variable < reference[second].length; variable++) {
          assertEquals(serial[second][variable], split[second][variable], 1.0e-7);
          assertEquals(reference[second][variable], split[second][variable], 1.0e-6);
        }
      }
    }
  }

  /**
   * Pulses pressure, trips the driver at 2 s and restarts at 4 s. The coastdown crosses the stop threshold before the
   * first sample even at the finest resolution.
   *
   * @param subdivisions physical steps per second
   * @param split whether the pipe is in a separate process area
   * @return pump pressure in bara, downstream pressure in bara and work rate in W at whole seconds
   */
  private double[][] delivery(int subdivisions, boolean split) {
    Pump pump = pump();
    pump.setTripCoastdownTimeConstant(0.025);
    pump.setStoppedSpeed(1.0);
    AdiabaticPipe pipe = new AdiabaticPipe("delivery", pump.getOutletStream());
    pipe.setLength(100.0);
    pipe.setDiameter(0.1);
    pipe.run();
    ProcessSystem transfer = new ProcessSystem("transfer");
    transfer.setAutomaticInitialStateSnapshotEnabled(false);
    transfer.add(pump);
    ProcessModel model = new ProcessModel();
    model.add("transfer", transfer);
    ProcessSystem export = transfer;
    if (split) {
      export = new ProcessSystem("export");
      export.setAutomaticInitialStateSnapshotEnabled(false);
      model.add("export", export);
    }
    export.add(pipe);
    model.getTransientTransactionCoverage().assertComplete();
    double[][] samples = new double[6][3];
    pump.setOutletPressure(30.0);
    for (int second = 0; second < samples.length; second++) {
      if (second == 2) {
        pump.trip();
      } else if (second == 4) {
        pump.restart();
        pump.setOutletPressure(20.0);
      }
      for (int step = 1; step <= subdivisions; step++) {
        double dt = 1.0 / subdivisions;
        model.runTransientTransactional(dt, UUID.randomUUID());
        double time = second + step * dt;
        // Exact first-order response to each target. During a stop only the latent setpoint keeps moving.
        double rise = 10.0 * (1.0 - Math.exp(-Math.min(time, 4.0) / 2.0));
        double pressure = 20.0 + rise * Math.exp(-Math.max(time - 4.0, 0.0) / 2.0);
        assertEquals(pressure, pump.getDynamicOutletPressure(), 1.0e-8);
        assertEquals(pump.isTripped() ? 5.0 : pressure, pump.getOutletPressure(), 1.0e-8);
        assertSame(pump.getOutletStream(), pipe.getInletStream());
        assertEquals(2.0, pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
        assertTrue(pipe.getOutletPressure() < pump.getOutletPressure());
        assertEquals(pump.getInletStream().getFluid().getEnthalpy() + pump.getEnergyStream().getDuty(),
            pipe.getInletStream().getFluid().getEnthalpy(), 1.0e-5);
        assertEquals(time, pump.getTime(), 1.0e-12);
        assertEquals(time, pipe.getTime(), 1.0e-12);
        assertEquals(time, transfer.getTime(), 1.0e-12);
        assertEquals(time, export.getTime(), 1.0e-12);
      }
      samples[second] = new double[] {pump.getOutletPressure(), pipe.getOutletPressure(), pump.getPower()};
    }
    assertTrue(samples[1][2] > samples[0][2]);
    assertEquals(0.0, samples[2][2]);
    assertTrue(samples[4][2] > samples[5][2]);
    return samples;
  }
}
