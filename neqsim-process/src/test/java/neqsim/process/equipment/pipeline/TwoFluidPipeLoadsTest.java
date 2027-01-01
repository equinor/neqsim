package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Forces of the fluid on the pipe, first for hand-made states with a known answer and then for calculated transients.
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeLoadsTest {
  private static final double GRAVITY = 9.80665;
  private static final double ATMOSPHERE = 101325.0;
  private static final double BORE = 0.0762;
  private static final double AREA = Math.PI * BORE * BORE / 4.0;

  /**
   * Make a pipe filled with one liquid in steady flow. The pressure has the hydrostatic head but no friction.
   *
   * @param degrees inclination of each cell in degrees
   * @param length cell length in m
   * @param density liquid density in kg/m3
   * @param velocity liquid velocity in m/s
   * @param inletPressure absolute pressure at the inlet face in Pa
   * @return loads of this state
   */
  private static TwoFluidPipeLoads steadyLiquid(double[] degrees, double length, double density, double velocity,
      double inletPressure) {
    int cells = degrees.length;
    double[] lengths = new double[cells];
    double[] sine = new double[cells];
    double[] cosine = new double[cells];
    double[] mass = new double[cells];
    double[] momentum = new double[cells];
    double[] flux = new double[cells + 1];
    double[] pressure = new double[cells + 1];
    pressure[0] = inletPressure;
    flux[0] = density * AREA * velocity * velocity;
    for (int i = 0; i < cells; i++) {
      lengths[i] = length;
      sine[i] = Math.sin(Math.toRadians(degrees[i]));
      cosine[i] = Math.cos(Math.toRadians(degrees[i]));
      mass[i] = density * AREA;
      momentum[i] = mass[i] * velocity;
      flux[i + 1] = flux[0];
      pressure[i + 1] = pressure[i] - density * GRAVITY * length * sine[i];
    }
    return new TwoFluidPipeLoads(new TwoFluidPipeLoads.Geometry(AREA, lengths, sine, cosine), 1.0, 0.01,
        new double[][] {mass, new double[cells], momentum, new double[cells]},
        new double[][] {new double[cells + 1], flux, pressure});
  }

  /**
   * Add the forces of all cells.
   *
   * @param forces force by cell and axis
   * @return total force by axis
   */
  private static double[] total(double[][] forces) {
    double[] sum = new double[3];
    for (double[] force : forces) {
      for (int axis = 0; axis < 3; axis++) {
        sum[axis] += force[axis];
      }
    }
    return sum;
  }

  /** Liquid at rest pushes only across an inclined pipe, with the normal part of its weight. */
  @Test
  void liquidAtRestGivesNoForceAlongTheStraightPipe() {
    double angle = Math.toRadians(30.0);
    double[][] forces = steadyLiquid(new double[] {30.0, 30.0, 30.0}, 2.0, 850.0, 0.0, 5.0e5)
        .resultantForces(ATMOSPHERE);
    double weight = 850.0 * AREA * 2.0 * GRAVITY;
    for (double[] force : forces) {
      assertEquals(0.0, force[0] * Math.cos(angle) + force[2] * Math.sin(angle), 1.0e-9);
      assertEquals(-weight * Math.cos(angle), -force[0] * Math.sin(angle) + force[2] * Math.cos(angle), 1.0e-9);
      assertEquals(0.0, force[1]);
    }
  }

  /** Without weight and gauge pressure, the force in a bend is that of the static slug force formula. */
  @Test
  void bendForceAgreesWithSlugImpactForce() {
    double[][] positions = {{0.0, 0.0, 0.0}, {1.0, 0.0, 0.0}, {2.0, 0.0, 0.0}, {2.0, 1.0, 0.0}, {2.0, 2.0, 0.0}};
    TwoFluidPipeLoads loads = steadyLiquid(new double[4], 1.0, 850.0, 3.0, ATMOSPHERE);
    double[][] forces = loads.resultantForces(positions, ATMOSPHERE);
    double[] sum = total(forces);

    assertEquals(SlugImpactForce.bendForce(850.0, AREA, 3.0, 90.0), Math.hypot(sum[0], sum[1]), 1.0e-9);
    assertTrue(sum[0] > 0.0 && sum[1] < 0.0, "The force points to the outside of the bend");
    assertEquals(-850.0 * AREA * 4.0 * GRAVITY, sum[2], 1.0e-9);
    // The two cells at the bend share it, and the straight cells have no horizontal force.
    assertEquals(0.0, Math.hypot(forces[0][0], forces[0][1]), 1.0e-9);
    assertEquals(Math.hypot(forces[1][0], forces[1][1]), Math.hypot(forces[2][0], forces[2][1]), 1.0e-9);

    double gauge = 2.0e5;
    double[] pressurized = total(
        steadyLiquid(new double[4], 1.0, 850.0, 0.0, ATMOSPHERE + gauge).resultantForces(positions, ATMOSPHERE));
    assertEquals(Math.sqrt(2.0) * gauge * AREA, Math.hypot(pressurized[0], pressurized[1]), 1.0e-9);
  }

  /** Positions in the plane of the model give the same forces as the model itself. */
  @Test
  void positionsInThePlaneReproduceTheModelDirections() {
    double[] degrees = {-3.0, 20.0, 90.0, 60.0};
    TwoFluidPipeLoads loads = steadyLiquid(degrees, 1.5, 850.0, 2.0, 3.0e5);
    double[][] positions = new double[5][3];
    for (int i = 0; i < 4; i++) {
      positions[i + 1][0] = positions[i][0] + 1.5 * Math.cos(Math.toRadians(degrees[i]));
      positions[i + 1][2] = positions[i][2] + 1.5 * Math.sin(Math.toRadians(degrees[i]));
    }
    double[][] expected = loads.resultantForces(ATMOSPHERE);
    double[][] actual = loads.resultantForces(positions, ATMOSPHERE);
    for (int cell = 0; cell < 4; cell++) {
      assertArrayEquals(expected[cell], actual[cell], 1.0e-9);
    }
  }

  /** Positions of another geometry and impossible pressures are refused. */
  @Test
  void wrongInputIsRefused() {
    TwoFluidPipeLoads loads = steadyLiquid(new double[2], 1.0, 850.0, 1.0, 2.0e5);
    assertRefused(loads, null);
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0, 0}});
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0}, {2, 0, 0}});
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0, 0}, {3, 0, 0}});
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0, 0}, {1, 0, 0}});
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}});
    assertRefused(loads, new double[][] {{0, 0, 0}, {1, 0, 0}, {Double.NaN, 0, 0}});
    for (double pressure : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> loads.resultantForces(pressure));
    }
    assertThrows(IllegalStateException.class,
        () -> loads.resultantForces(new double[][] {{0, 0, 0}, {1, 0, 0}, {0, 0, 0}}, ATMOSPHERE));
  }

  /**
   * Check that positions are refused.
   *
   * @param loads loads of a level pipe with two cells of 1 m
   * @param positions positions that do not fit
   */
  private static void assertRefused(TwoFluidPipeLoads loads, double[][] positions) {
    assertThrows(IllegalArgumentException.class, () -> loads.resultantForces(positions, ATMOSPHERE));
  }

  /**
   * Make the synthetic laboratory feed of the severe-slugging tests.
   *
   * @param gasRate nitrogen rate in kg/s
   * @param oilRate rate of the 220 g/mol oil in kg/s
   * @return solved stream at 25 degrees C and 2.3 bara
   */
  private static Stream feed(double gasRate, double oilRate) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", gasRate / 0.0280134);
    fluid.addTBPfraction("oil", oilRate / 0.220, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(oilRate + gasRate, "kg/sec");
    feed.run();
    return feed;
  }

  /**
   * Prepare a solved pipe in the severe-slugging mode.
   *
   * @param pipe pipe with geometry and feed
   * @param gasSpace upstream gas volume in m3
   * @return the same pipe after the steady solution
   */
  private static TwoFluidPipe solved(TwoFluidPipe pipe, double gasSpace) {
    pipe.setRoughness(1.5e-6);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.configureSevereSlugging(gasSpace);
    pipe.run();
    return pipe;
  }

  /**
   * Make the flowline and lazy-S riser of the severe-slugging tests.
   *
   * @param cell largest cell length in m
   * @return solved pipe that cycles with a period of about 70 s
   */
  private static TwoFluidPipe sRiser(double cell) {
    RiserConfiguration config = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S);
    config.setWaterDepth(12.6);
    config.setArchDepth(6.2);
    config.setArchRadius(0.5);
    config.setSagDepth(7.9);
    config.setTopAngle(10.0);
    config.setDepartureAngle(15.0);
    config.setInnerDiameter(BORE);
    Stream feed = feed(0.50 * AREA * 1.204, 0.30 * AREA * 856.0);
    return solved(config.createTwoFluidPipe("Flowline and S-riser", feed, 19.81, -3.0, cell, cell), 0.0784);
  }

  /** In steady level flow of liquid, the force along the pipe is the wall friction. */
  @Test
  void levelLiquidFlowGivesTheWallFriction() {
    TwoFluidPipe pipe = new TwoFluidPipe("Level line", feed(0.0, 4.0));
    pipe.setLength(20.0);
    pipe.setDiameter(BORE);
    pipe.setNumberOfSections(20);
    solved(pipe, 0.0).runTransient(200.0, UUID.randomUUID());

    var cell = pipe.getSectionSnapshots()[10];
    double density = cell.getLiquidDensity();
    double velocity = cell.getLiquidVelocity();
    // Blasius friction factor of a smooth pipe, which is not the correlation of the pipe model.
    double reynolds = density * velocity * BORE / cell.getLiquidViscosity();
    double friction = 0.3164 * Math.pow(reynolds, -0.25);
    double wallShear = friction / 8.0 * density * velocity * velocity;

    TwoFluidPipeLoads loads = pipe.getFlowInducedLoads();
    double[] sum = total(loads.resultantForces(ATMOSPHERE));
    double expected = wallShear * Math.PI * BORE * 20.0;
    assertEquals(expected, sum[0], 0.05 * expected);
    assertEquals(-density * AREA * 20.0 * GRAVITY, sum[2], 0.01);
    assertEquals(4.0 * velocity, loads.getFaceLiquidMomentumFlux()[10], 1.0e-3);
  }

  /** The cell forces of an unsteady S-riser add up to the momentum balance of the whole pipe. */
  @Test
  void totalForceClosesTheMomentumBalanceOfThePipe() {
    TwoFluidPipe pipe = sRiser(1.0);
    pipe.runTransient(40.0, UUID.randomUUID());
    TwoFluidPipeLoads loads = pipe.getFlowInducedLoads();
    int cells = loads.getNumberOfCells();
    double[] elevation = pipe.getCellFaceElevationProfile();
    double[] length = loads.getCellLengths();
    double[] rate = loads.getMomentumRatePerLength();
    double[] expected = {0.0, 0.0, -pipe.getTotalMassInventory() * GRAVITY};
    for (int i = 0; i < cells; i++) {
      double sine = (elevation[i + 1] - elevation[i]) / length[i];
      double cosine = Math.sqrt(1.0 - sine * sine);
      expected[0] -= rate[i] * length[i] * cosine;
      expected[2] -= rate[i] * length[i] * sine;
      if (i == 0 || i == cells - 1) {
        int face = i == 0 ? 0 : cells;
        double thrust = loads.getFaceGasMomentumFlux()[face] + loads.getFaceLiquidMomentumFlux()[face]
            + (loads.getFacePressure()[face] - ATMOSPHERE) * AREA;
        expected[0] += (i == 0 ? thrust : -thrust) * cosine;
        expected[2] += (i == 0 ? thrust : -thrust) * sine;
      }
    }
    assertArrayEquals(expected, total(loads.resultantForces(ATMOSPHERE)), 1.0e-6);

    assertEquals(40.0, loads.getTimeSeconds(), 1.0e-9);
    assertEquals(AREA, loads.getFlowArea(), 1.0e-12);
    assertEquals(ATMOSPHERE, loads.getFacePressure()[cells], 1.0e-9);
    double[] gasDensity = pipe.getGasDensityProfile();
    double[] pressure = pipe.getPressureProfile();
    for (int i = 0; i < cells; i++) {
      assertEquals(pipe.getSectionSnapshots()[i].getGasDensity(), gasDensity[i]);
      assertEquals(gasDensity[0] / pressure[0], gasDensity[i] / pressure[i], 0.02 * gasDensity[0] / pressure[0]);
    }
  }

  /** The history has every accepted step, and its rates add up to the change of momentum between two samples. */
  @Test
  void historyContainsEveryAcceptedStep() {
    TwoFluidPipe pipe = sRiser(1.0);
    pipe.setFlowLoadHistoryEnabled(true);
    assertThrows(IllegalStateException.class, pipe::getFlowLoadHistory);
    pipe.runTransient(20.0, UUID.randomUUID());
    TwoFluidPipeLoadHistory history = pipe.getFlowLoadHistory();
    double[] times = history.getTimeSeconds();
    double[][][] forces = history.resultantForces(ATMOSPHERE);

    assertEquals(pipe.getLastMassBalanceReport().getAcceptedSubsteps(), history.size());
    assertTrue(history.isComplete());
    assertEquals(20.0, times[times.length - 1], 1.0e-9);
    assertEquals(history.size(), forces.length);
    TwoFluidPipeLoads last = history.getLoads(history.size() - 1);
    assertArrayEquals(pipe.getFlowInducedLoads().getFacePressure(), last.getFacePressure());
    assertArrayEquals(last.resultantForces(ATMOSPHERE)[25], forces[forces.length - 1][25]);

    int cell = 25;
    double change = 0.0;
    for (int i = 1; i < times.length; i++) {
      assertEquals(times[i] - times[i - 1], history.getLoads(i).getTimeStepSeconds(), 1.0e-9);
      change += history.getLoads(i).getMomentumRatePerLength()[cell] * history.getLoads(i).getTimeStepSeconds();
    }
    TwoFluidPipeLoads first = history.getLoads(0);
    assertEquals(last.getGasMomentumPerLength()[cell] + last.getLiquidMomentumPerLength()[cell]
        - first.getGasMomentumPerLength()[cell] - first.getLiquidMomentumPerLength()[cell], change, 1.0e-9);
  }

  /** The stored loads follow the settings of the severe-slugging history. */
  @Test
  void historyFollowsTheSettings() {
    TwoFluidPipe pipe = sRiser(1.0);
    assertFalse(pipe.isFlowLoadHistoryEnabled());
    pipe.setFlowLoadHistoryEnabled(true);
    pipe.setFlowLoadHistoryInterval(0.5);
    assertEquals(0.5, pipe.getFlowLoadHistoryInterval());
    pipe.runTransient(5.0, UUID.randomUUID());
    pipe.runTransient(5.0, UUID.randomUUID());
    double[] lastCall = pipe.getFlowLoadHistory().getTimeSeconds();
    assertTrue(lastCall[0] > 5.0 && lastCall.length >= 9 && lastCall.length <= 10);

    pipe.setAccumulateSevereSluggingHistory(true);
    pipe.runTransient(5.0, UUID.randomUUID());
    pipe.runTransient(5.0, UUID.randomUUID());
    double[] times = pipe.getFlowLoadHistory().getTimeSeconds();
    assertTrue(times[0] > 10.0 && times[times.length - 1] > 19.0);
    for (int i = 1; i < times.length; i++) {
      assertTrue(times[i] - times[i - 1] >= 0.5 - 1.0e-6);
    }

    pipe.clearSevereSluggingHistory();
    assertEquals(0, pipe.getFlowLoadHistory().size());
    assertEquals(0, pipe.getFlowLoadHistory().resultantForces(ATMOSPHERE).length);
    for (double interval : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> pipe.setFlowLoadHistoryInterval(interval));
    }
    pipe.setFlowLoadHistoryEnabled(false);
    assertThrows(IllegalStateException.class, pipe::getFlowLoadHistory);
  }

  /** Copies, transactions and rollback keep the loads together with the state of the pipe. */
  @Test
  void loadsFollowCopiesAndRollback() {
    TwoFluidPipe pipe = sRiser(1.0);
    pipe.setFlowLoadHistoryEnabled(true);
    pipe.runTransient(2.0, UUID.randomUUID());
    int samples = pipe.getFlowLoadHistory().size();
    double[][] before = pipe.getFlowInducedLoads().resultantForces(ATMOSPHERE);
    TwoFluidPipe copy = SerializationUtils.clone(pipe);

    var candidate = pipe.prepareTransientCandidate(1.0, UUID.randomUUID());
    pipe.acceptTransientCandidate(candidate);
    double[][] after = pipe.getFlowInducedLoads().resultantForces(ATMOSPHERE);
    pipe.rollbackTransientCandidate(candidate);
    assertEquals(samples, pipe.getFlowLoadHistory().size());
    assertArrayEquals(before[25], pipe.getFlowInducedLoads().resultantForces(ATMOSPHERE)[25]);

    copy.runTransient(1.0, UUID.randomUUID());
    assertArrayEquals(after[25], copy.getFlowInducedLoads().resultantForces(ATMOSPHERE)[25], 1.0e-6);
  }

  /** Without a completed staggered interval there are no loads to report. */
  @Test
  void loadsNeedACompletedStaggeredTransient() {
    TwoFluidPipe pipe = sRiser(1.0);
    assertThrows(IllegalStateException.class, pipe::getFlowInducedLoads);
    pipe.setMaximumTransientSubsteps(1);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(5.0, UUID.randomUUID()));
    assertThrows(IllegalStateException.class, pipe::getFlowInducedLoads);
    assertThrows(IllegalStateException.class,
        () -> new TwoFluidPipe("Standard", feed(0.001, 1.0)).getFlowInducedLoads());
    assertEquals(0, new TwoFluidPipe("New", feed(0.001, 1.0)).getGasDensityProfile().length);
  }

  /** The example of docs/process/TWOFLUIDPIPE_MODEL.md works as written. */
  @Test
  void documentedExampleWorks() {
    TwoFluidPipe pipe = sRiser(1.0);

    pipe.setFlowLoadHistoryEnabled(true);
    pipe.runTransient(300.0, java.util.UUID.randomUUID());

    TwoFluidPipeLoadHistory history = pipe.getFlowLoadHistory();
    double[] seconds = history.getTimeSeconds();
    double[][][] newton = history.resultantForces(101325.0); // [time][cell][x, y, z]

    TwoFluidPipeLoads endState = pipe.getFlowInducedLoads();
    double[] kgPerMetre = endState.getFluidMassPerLength();
    double[] facePressurePa = endState.getFacePressure();

    assertEquals(seconds.length, newton.length);
    assertEquals(kgPerMetre.length, newton[0].length);
    assertEquals(kgPerMetre.length + 1, facePressurePa.length);

    // The arch and the sag get varying loads, and no single step gives an outlier.
    int arch = 28;
    double largest = 0.0;
    double smallest = Double.POSITIVE_INFINITY;
    for (int i = 0; i < seconds.length; i++) {
      if (seconds[i] > 100.0) {
        double size = Math.hypot(newton[i][arch][0], newton[i][arch][2]);
        largest = Math.max(largest, size);
        smallest = Math.min(smallest, size);
      }
    }
    assertTrue(largest > 2.0 * smallest && largest < 1000.0, smallest + " to " + largest + " N");
  }
}
