package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe.BoundaryCondition;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the opt-in semi-implicit slugging solver of {@link TwoFluidPipe}.
 *
 * <p>
 * The severe-slugging case is Test 3 of Tengesdal (2002): 19.81 m of 3 in. pipe at -3 degrees and a 14.94 m riser, air
 * and mineral oil at 0.50 and 1.00 m/s (standard), with the measured inlet-pressure cycle of 37.4 s between 132.6 and
 * 227.4 kPa. The upstream gas volume of the rig is not reported; 0.0784 m3 was fitted to that period with the solver's
 * own property model and is used unchanged here.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TwoFluidPipeSluggingSolverTest {
  private static final double FLOWLINE_LENGTH_M = 19.81;
  private static final double RISER_HEIGHT_M = 14.94;
  private static final double DIAMETER_M = 0.0762;
  private static final double AREA_M2 = Math.PI * DIAMETER_M * DIAMETER_M / 4.0;

  /**
   * Build and solve the steady state of the Tengesdal rig at Test 3 rates.
   *
   * @param flowlineCells cells in the flowline
   * @param riserCells cells in the riser
   * @return pipe after its steady-state run
   */
  private static TwoFluidPipe tengesdalTestThree(int flowlineCells, int riserCells) {
    double liquidRate = 0.50 * AREA_M2 * 856.0;
    double gasRate = 1.00 * AREA_M2 * 1.204;
    SystemInterface fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", gasRate / 0.0280134);
    fluid.addTBPfraction("Crystex", liquidRate / 0.220, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream inlet = new Stream("Tengesdal test 3", fluid);
    inlet.setFlowRate(liquidRate + gasRate, "kg/sec");
    inlet.setTemperature(25.0, "C");
    inlet.setPressure(2.3, "bara");
    inlet.run();

    int cells = flowlineCells + riserCells;
    double[] lengths = new double[cells];
    double[] faces = new double[cells + 1];
    for (int i = 0; i < cells; i++) {
      boolean flowline = i < flowlineCells;
      lengths[i] = flowline ? FLOWLINE_LENGTH_M / flowlineCells : RISER_HEIGHT_M / riserCells;
      faces[i + 1] = faces[i] + lengths[i] * (flowline ? Math.sin(Math.toRadians(-3.0)) : 1.0);
    }
    TwoFluidPipe pipe = new TwoFluidPipe("riser", inlet);
    pipe.setLength(FLOWLINE_LENGTH_M + RISER_HEIGHT_M);
    pipe.setDiameter(DIAMETER_M);
    pipe.setRoughness(1.5e-6);
    pipe.setNumberOfSections(cells);
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(faces);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setInletBoundaryCondition(BoundaryCondition.STREAM_CONNECTED);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_PRESSURE);
    pipe.setIncludeMassTransfer(false);
    pipe.setUseStreamPhaseSplit(true);
    pipe.setEnableSlugTracking(false);
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.run();
    return pipe;
  }

  /** The solver is off by default and its kernel exists only after a slugging transient step. */
  @Test
  void isOptInAndResetByASteadyRun() {
    TwoFluidPipe pipe = tengesdalTestThree(10, 8);
    assertFalse(pipe.isSluggingSolverEnabled());
    assertNull(pipe.getSluggingSolver());
    pipe.setSluggingSolverEnabled(true);
    pipe.setSluggingUpstreamGasVolume(0.0784);
    assertEquals(0.0784, pipe.getSluggingUpstreamGasVolume(), 0.0);
    pipe.runTransient(0.5, UUID.randomUUID());
    assertNotNull(pipe.getSluggingSolver());
    assertEquals(0.5, pipe.getSimulationTime(), 1.0e-12);
    assertEquals(0.5, pipe.getSluggingSolver().getTime(), 1.0e-9);
    pipe.setSluggingSolverEnabled(false);
    pipe.run();
    assertNull(pipe.getSluggingSolver());
    assertThrows(IllegalArgumentException.class, () -> pipe.setSluggingUpstreamGasVolume(-1.0));
    assertThrows(IllegalArgumentException.class, () -> pipe.setSluggingOutletChokeLossCoefficient(-1.0));
  }

  /** Options that the solver does not model are rejected with a message that names them. */
  @Test
  void rejectsConfigurationsItDoesNotModel() {
    TwoFluidPipe pipe = tengesdalTestThree(10, 8);
    pipe.setSluggingSolverEnabled(true);
    pipe.setIncludeMassTransfer(true);
    IllegalStateException massTransfer = assertThrows(IllegalStateException.class,
        () -> pipe.runTransient(0.5, UUID.randomUUID()));
    assertTrue(massTransfer.getMessage().contains("setIncludeMassTransfer(false)"), massTransfer.getMessage());
    pipe.setIncludeMassTransfer(false);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CLOSED);
    IllegalStateException outlet = assertThrows(IllegalStateException.class,
        () -> pipe.runTransient(0.5, UUID.randomUUID()));
    assertTrue(outlet.getMessage().contains("CONSTANT_PRESSURE"), outlet.getMessage());
    assertNull(pipe.getSluggingSolver());
  }

  /** Shutting in the feed stream keeps the pipe running while the riser still delivers fluid. */
  @Test
  void keepsRunningAfterTheFeedIsShutIn() {
    TwoFluidPipe pipe = tengesdalTestThree(10, 8);
    pipe.setSluggingSolverEnabled(true);
    pipe.setSluggingUpstreamGasVolume(0.0784);
    pipe.setSluggingGasLift(FLOWLINE_LENGTH_M, 0.002);
    UUID id = UUID.randomUUID();
    for (int call = 0; call < 20; call++) {
      pipe.runTransient(0.5, id);
    }
    assertEquals(10, pipe.getSluggingSolver().getGeometry().getRiserBaseCell());
    assertTrue(pipe.getSluggingSolver().getCumulativeGasLiftMassKg() > 0.0);
    Stream feed = (Stream) pipe.getInletStream();
    feed.setFlowRate(0.0, "kg/sec");
    feed.run();
    for (int call = 0; call < 20; call++) {
      pipe.runTransient(0.5, id);
      assertTrue(pipe.getLastMassBalanceReport().getRelativeResidual(Phase.TOTAL) < 1.0e-9);
      assertTrue(Double.isFinite(pipe.getOutletStream().getFlowRate("kg/sec")));
    }
    assertEquals(20.0, pipe.getSimulationTime(), 1.0e-9);
  }

  /**
   * The pipe reproduces the measured severe-slugging cycle of Tengesdal (2002) Test 3 and publishes a consistent state
   * after every call.
   */
  @Test
  @Tag("slow")
  void reproducesTengesdalTestThreeThroughThePipe() {
    int flowlineCells = 20;
    int riserCells = 15;
    TwoFluidPipe pipe = tengesdalTestThree(flowlineCells, riserCells);
    pipe.setSluggingSolverEnabled(true);
    pipe.setSluggingUpstreamGasVolume(0.0784);
    UUID id = UUID.randomUUID();
    double step = 0.5;
    int calls = 660;
    double[] times = new double[calls];
    double[] inletPressure = new double[calls];
    double maximumResidual = 0.0;
    double liquidOut = 0.0;
    double lowestLiquidOut = 0.0;
    for (int call = 0; call < calls; call++) {
      pipe.runTransient(step, id);
      TwoFluidMassBalanceReport report = pipe.getLastMassBalanceReport();
      for (Phase phase : new Phase[] {Phase.GAS, Phase.OIL, Phase.WATER}) {
        maximumResidual = Math.max(maximumResidual, report.getRelativeResidual(phase));
      }
      liquidOut += report.getOutletMassKg(Phase.LIQUID);
      lowestLiquidOut = Math.min(lowestLiquidOut, report.getOutletMassKg(Phase.LIQUID));
      times[call] = pipe.getSimulationTime();
      inletPressure[call] = pipe.getPressureProfile()[0];
      if (call % 60 == 0) {
        double[] holdup = pipe.getLiquidHoldupProfile();
        double[] pressure = pipe.getPressureProfile();
        for (int i = 0; i < holdup.length; i++) {
          assertTrue(holdup[i] >= 0.0 && holdup[i] <= 1.0, "holdup " + holdup[i]);
          assertTrue(pressure[i] > 9.0e4 && pressure[i] < 3.0e5, "pressure " + pressure[i]);
        }
        assertTrue(pipe.isSimulationValid(), "published state must be valid at t=" + times[call]);
      }
    }

    double minimum = Double.POSITIVE_INFINITY;
    double maximum = 0.0;
    for (int call = 240; call < calls; call++) {
      minimum = Math.min(minimum, inletPressure[call]);
      maximum = Math.max(maximum, inletPressure[call]);
    }
    double middle = 0.5 * (minimum + maximum);
    double band = 0.15 * (maximum - minimum);
    int crossings = 0;
    double first = Double.NaN;
    double last = Double.NaN;
    boolean above = inletPressure[240] > middle;
    for (int call = 241; call < calls; call++) {
      if (!above && inletPressure[call] > middle + band) {
        above = true;
        crossings++;
        if (Double.isNaN(first)) {
          first = times[call];
        }
        last = times[call];
      } else if (above && inletPressure[call] < middle - band) {
        above = false;
      }
    }
    double period = (last - first) / (crossings - 1);

    assertTrue(crossings >= 4, "cycles " + crossings);
    assertEquals(37.4, period, 0.20 * 37.4, "cycle period in s; maximum " + maximum + " minimum " + minimum);
    assertEquals(227.4e3, maximum, 0.08 * 227.4e3, "cycle maximum in Pa");
    assertEquals(132.6e3, minimum, 0.12 * 132.6e3, "cycle minimum in Pa");
    assertTrue(maximumResidual < 1.0e-9, "relative mass residual " + maximumResidual);
    assertEquals(0.0, lowestLiquidOut, 1.0e-12, "liquid must not return through the outlet");
    double liquidIn = 0.50 * AREA_M2 * 856.0 * calls * step;
    assertEquals(liquidIn, liquidOut, 0.15 * liquidIn, "liquid produced over the run in kg");
    assertEquals(calls * step, pipe.getSimulationTime(), 1.0e-9);
    assertEquals(calls * step, pipe.getSluggingSolver().getTime(), 1.0e-6);
    assertTrue(Double.isFinite(pipe.getOutletStream().getFlowRate("kg/sec")));
  }
}
