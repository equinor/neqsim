package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for {@link TransientForceCalculator} (NIP-01 transient fluid forces).
 */
public class TransientForceCalculatorTest {
  private static final double DIAMETER = 0.2; // m
  private static final double AREA = 0.25 * Math.PI * DIAMETER * DIAMETER;

  /**
   * The constructor must derive the flow area from the diameter.
   */
  @Test
  void areaDerivedFromDiameter() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, 1000.0);
    assertEquals(AREA, calc.getArea(), 1.0e-9);
  }

  /**
   * The pressure thrust must equal the Joukowsky pressure rise times the flow area.
   */
  @Test
  void joukowskyPressureThrustOnSegment() {
    double rho = 1000.0;
    double waveSpeed = 1200.0;
    double deltaV = 2.0;
    double deltaP = rho * waveSpeed * deltaV; // Joukowsky surge [Pa] = 2.4e6
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, rho);
    double thrust = calc.pressureThrust(deltaP);
    assertEquals(deltaP * AREA, thrust, deltaP * AREA * 0.05);
  }

  /**
   * The dynamic load factor must approach 2.0 for an instantaneous (step) load and 1.0 for a load that rises slowly
   * relative to the support natural period.
   */
  @Test
  void dynamicLoadFactorBounds() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, 1000.0);
    calc.setSupportNaturalPeriod(0.02);

    calc.setRiseTime(0.0);
    assertEquals(2.0, calc.getDynamicLoadFactor(), 1.0e-9);

    calc.setRiseTime(2.0); // rise time >> period
    assertTrue(calc.getDynamicLoadFactor() < 1.05, "slow load should give a DLF near 1.0");
  }

  /**
   * A wave front inside a straight leg gives rho a dv A. The bend angle and the leg length must not change it.
   *
   * @param bendAngle bend angle [deg]
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 45.0, 90.0})
  void waveFrontInLegGivesJoukowskyForce(double bendAngle) {
    double rho = 1000.0;
    double waveSpeed = 1200.0;
    double velocity = 2.0;
    double surge = rho * waveSpeed * velocity;
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, bendAngle, rho);
    calc.setSegmentLength(24.0);

    // The front moves upstream: it is at the outlet at 0.01 s and at the inlet 24 m / 1200 m/s = 0.02 s later.
    double[] time = {0.0, 0.01, 0.02, 0.03, 0.04};
    double[] inletPressure = {20.0e5, 20.0e5, 20.0e5, 20.0e5 + surge, 20.0e5 + surge};
    double[] outletPressure = {20.0e5, 20.0e5 + surge, 20.0e5 + surge, 20.0e5 + surge, 20.0e5 + surge};
    double[] inletVelocity = {velocity, velocity, velocity, 0.0, 0.0};
    double[] outletVelocity = {velocity, 0.0, 0.0, 0.0, 0.0};
    double[] force = calc.computeForceHistory(time, inletPressure, outletPressure, inletVelocity, outletVelocity);

    double expected = surge * AREA - rho * AREA * velocity * velocity;
    assertArrayEquals(new double[] {0.0, expected, expected, 0.0, 0.0}, force, 1.0e-6 * expected);
    assertEquals(expected, calc.getPeakUnbalancedForce("N"), 1.0e-6 * expected);
    assertEquals(0.01, calc.getTimeOfPeakForce(), 1.0e-12);
  }

  /**
   * In steady flow the wall friction balances the pressure loss, so there is no net force.
   */
  @Test
  void steadyFlowWithFrictionGivesNoForce() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 0.0, 1000.0);
    calc.computeForceHistory(new double[] {0.0, 1.0, 2.0}, new double[] {20.2e5, 20.2e5, 20.2e5},
        new double[] {20.0e5, 20.0e5, 20.0e5}, new double[] {2.0, 2.0, 2.0}, new double[] {2.0, 2.0, 2.0});
    assertEquals(0.0, calc.getPeakUnbalancedForce("N"), 1.0e-9);
    assertEquals(0.0, calc.getTimeOfPeakForce(), 1.0e-12);
  }

  /**
   * The force must equal the rate at which the fluid in the leg loses momentum (Newton's second law).
   */
  @Test
  void forceEqualsMomentumLossOfTheFluid() {
    double rho = 1000.0;
    double legLength = 10.0;
    double deceleration = 10.0;
    double pressureDifference = rho * legLength * deceleration;
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, rho);
    double[] force = calc.computeForceHistory(new double[] {0.0, 0.1, 0.2}, new double[] {5.0e5, 5.0e5, 5.0e5},
        new double[] {5.0e5, 5.0e5 + pressureDifference, 5.0e5}, new double[] {2.0, 1.0, 0.0},
        new double[] {2.0, 1.0, 0.0});
    double expected = rho * AREA * legLength * deceleration;
    assertEquals(expected, force[1], 1.0e-9 * expected);
    assertEquals(0.0, force[2], 1.0e-9);
  }

  /**
   * A fast closure in {@link WaterHammerPipe} must give the Joukowsky force on a leg, for any number of nodes.
   *
   * @param nodes number of nodes in the pipe
   */
  @ParameterizedTest
  @ValueSource(ints = {101, 201})
  void fastClosureInPipeGivesJoukowskyForce(int nodes) {
    WaterHammerPipe pipe = waterPipe(nodes);
    TransientForceCalculator leg = TransientForceCalculator.fromWaterHammerPipe(pipe, 500.0, 550.0);
    assertEquals(50.0, leg.getSegmentLength(), 1.0e-9);
    assertEquals((nodes - 1) / 2, leg.getInletNode());

    double joukowsky = pipe.calcJoukowskyPressureSurge(pipe.getVelocityProfile()[0]) * leg.getArea();
    closeValveAndComputeForce(pipe, leg, pipe.getMaxStableTimeStep());
    assertEquals(joukowsky, leg.getPeakUnbalancedForce("N"), 0.02 * joukowsky);
    assertEquals(1.0, pipe.getAverageCourantNumber(), 1.0e-6);
    assertFalse(pipe.isWaveFrontSmeared());
  }

  /**
   * Time steps of a tenth of the largest stable one hide the force, and the pipe must say so.
   */
  @Test
  void shortTimeStepsAreReported() {
    WaterHammerPipe pipe = waterPipe(101);
    assertTrue(Double.isNaN(pipe.getAverageCourantNumber()));
    TransientForceCalculator leg = TransientForceCalculator.fromWaterHammerPipe(pipe, 500.0, 550.0);
    double joukowsky = pipe.calcJoukowskyPressureSurge(pipe.getVelocityProfile()[0]) * leg.getArea();
    closeValveAndComputeForce(pipe, leg, 0.1 * pipe.getMaxStableTimeStep());
    assertTrue(leg.getPeakUnbalancedForce("N") < 0.6 * joukowsky);
    assertEquals(0.1, pipe.getAverageCourantNumber(), 1.0e-6);
    assertTrue(pipe.isWaveFrontSmeared());

    pipe.reset();
    assertFalse(pipe.isWaveFrontSmeared());
    assertTrue(Double.isNaN(pipe.getAverageCourantNumber()));
  }

  /**
   * A leg outside the pipe, or shorter than the grid can show, must be refused.
   */
  @Test
  void legMustFitThePipeAndItsGrid() {
    WaterHammerPipe pipe = waterPipe(11);
    assertThrows(IllegalArgumentException.class, () -> TransientForceCalculator.fromWaterHammerPipe(null));
    assertThrows(IllegalArgumentException.class, () -> TransientForceCalculator.fromWaterHammerPipe(null, 0.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> TransientForceCalculator.fromWaterHammerPipe(pipe, -1.0, 100.0));
    assertThrows(IllegalArgumentException.class,
        () -> TransientForceCalculator.fromWaterHammerPipe(pipe, 900.0, 1001.0));
    assertThrows(IllegalArgumentException.class,
        () -> TransientForceCalculator.fromWaterHammerPipe(pipe, 500.0, 500.0));
    assertThrows(IllegalArgumentException.class,
        () -> TransientForceCalculator.fromWaterHammerPipe(pipe, Double.NaN, 500.0));
    assertThrows(IllegalArgumentException.class,
        () -> TransientForceCalculator.fromWaterHammerPipe(pipe, 510.0, 540.0));

    TransientForceCalculator whole = TransientForceCalculator.fromWaterHammerPipe(pipe);
    assertEquals(0, whole.getInletNode());
    assertEquals(10, whole.getOutletNode());
    assertEquals(1000.0, whole.getSegmentLength(), 1.0e-9);
    assertEquals(-1, new TransientForceCalculator(DIAMETER, 90.0, 1000.0).getInletNode());
  }

  /**
   * Bad series must be refused and must not replace the last good result.
   */
  @Test
  void badSeriesAreRefused() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, 1000.0);
    double[] time = {0.0, 1.0};
    double[] good = {1.0e5, 2.0e5};
    double[] still = {0.0, 0.0};
    calc.computeForceHistory(time, still, good, still, still);
    double peak = calc.getPeakUnbalancedForce("N");
    assertEquals(1.0e5 * AREA, peak, 1.0e-6);

    double[] withNaN = {1.0e5, Double.NaN};
    assertThrows(IllegalArgumentException.class, () -> calc.computeForceHistory(time, still, withNaN, still, still));
    assertThrows(IllegalArgumentException.class,
        () -> calc.computeForceHistory(new double[] {1.0, 1.0}, still, good, still, still));
    assertThrows(IllegalArgumentException.class,
        () -> calc.computeForceHistory(new double[] {0.0}, still, good, still, still));
    assertThrows(IllegalArgumentException.class,
        () -> calc.computeForceHistory(time, still, new double[] {1.0}, still, still));
    assertThrows(IllegalArgumentException.class, () -> calc.computeForceHistory(time, still, null, still, still));
    assertThrows(IllegalArgumentException.class, () -> calc.computeForceHistory(null, still, good, still, still));
    assertEquals(peak, calc.getPeakUnbalancedForce("N"), 1.0e-9);
  }

  /**
   * Water at 20 C and 2 m/s in a pipe of 1000 m x 0.3 m with a valve at the end.
   *
   * @param nodes number of nodes
   * @return pipe in steady flow
   */
  private static WaterHammerPipe waterPipe(int nodes) {
    SystemInterface water = new SystemSrkEos(293.15, 20.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    Stream feed = new Stream("feed", water);
    feed.setFlowRate(141.4, "kg/sec");
    feed.run();
    WaterHammerPipe pipe = new WaterHammerPipe("pipe", feed);
    pipe.setLength(1000.0);
    pipe.setDiameter(0.3);
    pipe.setWallThickness(0.01);
    pipe.setNumberOfNodes(nodes);
    pipe.setDownstreamBoundary(WaterHammerPipe.BoundaryType.VALVE);
    pipe.run();
    return pipe;
  }

  /**
   * Close the valve in one step, follow the wave for 0.6 s and compute the force on the leg.
   *
   * @param pipe pipe in steady flow
   * @param leg calculator for the leg
   * @param timeStep time step [s]
   */
  private static void closeValveAndComputeForce(WaterHammerPipe pipe, TransientForceCalculator leg, double timeStep) {
    int steps = (int) Math.ceil(0.6 / timeStep);
    double[][] series = new double[5][steps + 1];
    for (int i = 0; i <= steps; i++) {
      if (i > 0) {
        pipe.setValveOpening(0.0);
        pipe.runTransient(timeStep, UUID.randomUUID());
      }
      series[0][i] = i * timeStep;
      series[1][i] = pipe.getPressureProfile()[leg.getInletNode()];
      series[2][i] = pipe.getPressureProfile()[leg.getOutletNode()];
      series[3][i] = pipe.getVelocityProfile()[leg.getInletNode()];
      series[4][i] = pipe.getVelocityProfile()[leg.getOutletNode()];
    }
    leg.computeForceHistory(series[0], series[1], series[2], series[3], series[4]);
  }

  /**
   * A bend force resultant must increase with the bend angle for fixed flow conditions.
   */
  @Test
  void bendForceIncreasesWithAngle() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 45.0, 1000.0);
    double f45 = calc.bendForce(1.0e6, 5.0);
    calc.setBendAngleDeg(90.0);
    double f90 = calc.bendForce(1.0e6, 5.0);
    assertTrue(f90 > f45, "90 deg bend reaction must exceed 45 deg reaction");
  }

  /**
   * Requesting the DLF before setting its inputs must fail clearly.
   */
  @Test
  void dlfRequiresInputs() {
    TransientForceCalculator calc = new TransientForceCalculator(DIAMETER, 90.0, 1000.0);
    assertThrows(IllegalStateException.class, calc::getDynamicLoadFactor);
  }
}
