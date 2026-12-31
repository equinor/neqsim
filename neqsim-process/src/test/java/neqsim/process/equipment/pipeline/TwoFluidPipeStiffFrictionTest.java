package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Low-rate transients with constant boundaries from EvenSol/NeqSim-Colab#1052. A liquid film that almost disappears has
 * a friction relaxation time far below the acoustic step, and explicit friction then drove it to several hundred m/s.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TwoFluidPipeStiffFrictionTest {
  private static final double CELL_LENGTH_METRES = 300.0;
  /** Far above every velocity of these lines, and far below the recovery bounds of 50 and 100 m/s. */
  private static final double HIGHEST_EXPECTED_SPEED = 20.0;

  /**
   * Gas and condensate in a line with one hill and one valley.
   *
   * @param flowKgPerHour constant feed in kg/h
   * @param hillHeight height of the hill and depth of the valley in metres
   * @param cells number of cells
   * @return configured line, before the steady solve
   */
  private static TwoFluidPipe hillyLine(double flowKgPerHour, double hillHeight, int cells) {
    SystemSrkEos fluid = new SystemSrkEos(333.15, 110.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("propane", 0.07);
    fluid.addComponent("n-heptane", 0.08);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flowKgPerHour, "kg/hr");
    feed.run();

    double[] lengths = new double[cells];
    double[] elevations = new double[cells + 1];
    for (int face = 0; face <= cells; face++) {
      elevations[face] = hillHeight * Math.sin(2.0 * Math.PI * face / cells);
      if (face < cells) {
        lengths[face] = CELL_LENGTH_METRES;
      }
    }
    TwoFluidPipe pipe = new TwoFluidPipe("hilly line", feed);
    pipe.setLength(cells * CELL_LENGTH_METRES);
    pipe.setDiameter(0.30);
    pipe.setRoughness(4.5e-5);
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(elevations);
    pipe.setEnableJouleThomson(false);
    pipe.setOutletPressure(98.0, "bara");
    pipe.setAllowOutletPhaseBackflow(false);
    pipe.setEnableCoupledPressureMomentum(true);
    pipe.setEnableInterfacialPressure(true);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
    pipe.setEnableAdaptiveTimestepping(true);
    return pipe;
  }

  /**
   * Advance in steps of 1 s and check the mass balance and the highest phase velocity after every step.
   *
   * @param pipe line after the steady solve
   * @param seconds number of steps
   */
  private static void advanceAndCheck(TwoFluidPipe pipe, int seconds) {
    for (int second = 1; second <= seconds; second++) {
      pipe.runTransient(1.0, UUID.randomUUID());
      assertEquals(0.0, pipe.getLastMassBalanceReport().getResidualKg(TwoFluidMassBalanceReport.Phase.TOTAL), 1.0e-6);
      for (TwoFluidSection cell : pipe.getSectionSnapshots()) {
        double speed = Math.max(Math.abs(cell.getGasVelocity()), Math.abs(cell.getOilVelocity()));
        assertTrue(speed < HIGHEST_EXPECTED_SPEED,
            speed + " m/s at " + cell.getPosition() + " m after " + second + " s");
      }
    }
    assertTrue(pipe.isSimulationValid(), () -> String.join("; ", pipe.getSimulationValidationErrors()));
    assertEquals(0L, pipe.getTransientVelocityLimiterRejectionCount());
  }

  /** Before the fix this line stopped after 157 s, with oil at -50 m/s. */
  @Test
  void lowRateCompletesWithConstantBoundaries() {
    TwoFluidPipe pipe = hillyLine(10000.0, 25.0, 8);
    pipe.run();
    assertTrue(pipe.isSteadyStateConverged());
    advanceAndCheck(pipe, 600);
  }

  /** Before the fix the trace film on the downhill side reached 435 m/s and stopped this line after 1096 s. */
  @Test
  @Tag("slow")
  void traceFilmDoesNotRunAway() {
    TwoFluidPipe pipe = hillyLine(30000.0, 35.0, 10);
    pipe.run();
    advanceAndCheck(pipe, 1500);
  }

  /** The multistage methods select the friction treatment once for all stages of a step. */
  @Test
  void lowRateCompletesWithRungeKutta() {
    TwoFluidPipe pipe = hillyLine(10000.0, 25.0, 8);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.SSP_RK3);
    pipe.run();
    advanceAndCheck(pipe, 300);
  }

  /** Stiff bubble drag has its own implicit friction, and must not meet a second owner. */
  @Test
  void stiffBubbleDragKeepsItsOwnFriction() {
    TwoFluidPipe pipe = hillyLine(10000.0, 25.0, 8);
    pipe.setEnableStiffBubbleDrag(true);
    pipe.run();
    pipe.runTransient(5.0, UUID.randomUUID());
    assertTrue(pipe.isSimulationValid());
  }

  /** A stopped interval keeps its accepted substeps, so the pipe is not at the time that was asked for. */
  @Test
  void stoppedTransientIsNotValid() {
    TwoFluidPipe pipe = hillyLine(20000.0, 10.0, 8);
    pipe.run();
    assertTrue(pipe.isSimulationValid());

    pipe.setMaximumTransientSubsteps(1);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(10.0, UUID.randomUUID()));
    assertFalse(pipe.isSimulationValid());
    assertTrue(pipe.getSimulationValidationErrors().stream().anyMatch(error -> error.contains("stopped before")));

    pipe.setMaximumTransientSubsteps(10000);
    pipe.runTransient(1.0, UUID.randomUUID());
    assertTrue(pipe.isSimulationValid(), "a completed interval is valid again");

    pipe.setMaximumTransientSubsteps(1);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(10.0, UUID.randomUUID()));
    pipe.run();
    assertTrue(pipe.isSimulationValid(), "a new steady state is valid again");
    assertTrue(pipe.getSimulationValidationErrors().isEmpty());
  }

  /** A transaction that fails leaves the pipe at the last complete interval, which is still valid. */
  @Test
  void failedTransactionKeepsTheValidInterval() {
    TwoFluidPipe pipe = hillyLine(20000.0, 10.0, 8);
    pipe.run();
    pipe.setTransactionalTransientEnabled(true);
    pipe.setMaximumTransientSubsteps(1);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(10.0, UUID.randomUUID()));
    assertEquals(0.0, pipe.getSimulationTime(), 0.0);
    assertTrue(pipe.isSimulationValid());
  }
}
