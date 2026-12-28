package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;

/**
 * Tests for {@link StratifiedFlowBalance}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class StratifiedFlowBalanceTest {
  private static final double DIAMETER = 0.2;
  private static final double LIQUID_DENSITY = 750.0;
  private static final double GAS_DENSITY = 50.0;
  private static final double LIQUID_VISCOSITY = 5.0e-4;
  private static final double GAS_VISCOSITY = 1.3e-5;

  /**
   * Solve the level with the properties of this test.
   *
   * @param liquid liquid superficial velocity in m/s
   * @param gas gas superficial velocity in m/s
   * @param degrees inclination in degrees
   * @return liquid holdup
   */
  private static double holdup(double liquid, double gas, double degrees) {
    return StratifiedFlowBalance.solveLiquidHoldup(liquid, gas, DIAMETER, Math.toRadians(degrees), LIQUID_DENSITY,
        GAS_DENSITY, LIQUID_VISCOSITY, GAS_VISCOSITY);
  }

  /**
   * Solve the slip with the properties of this test.
   *
   * @param massFlux mass flux in kg/(m2 s)
   * @param guess start value in m/s
   * @param liquidHoldup liquid holdup
   * @param degrees inclination in degrees
   * @return gas velocity in m/s
   */
  private static double gasVelocity(double massFlux, double guess, double liquidHoldup, double degrees) {
    return StratifiedFlowBalance.solveGasVelocity(massFlux, guess, liquidHoldup, DIAMETER, Math.toRadians(degrees),
        LIQUID_DENSITY, GAS_DENSITY, LIQUID_VISCOSITY, GAS_VISCOSITY);
  }

  /** The level agrees with separate solutions of the Taitel and Dukler balance in issue NeqSim-Colab 898. */
  @Test
  void levelAgreesWithIndependentSolution() {
    double[][] references = {{-1.0, 0.053}, {-0.001, 0.193}, {0.0, 0.195}, {0.001, 0.197}, {0.1, 0.497}, {1.0, 0.802}};
    for (double[] reference : references) {
      assertEquals(reference[1], holdup(0.05, 1.0, reference[0]), 0.003, "slope " + reference[0]);
    }
    assertEquals(0.138, holdup(0.2, 2.0, -1.0), 0.003);
    assertEquals(0.675, holdup(0.2, 2.0, 1.0), 0.005);
  }

  /** The public drift-flux model returns the same level, and a tiny slope does not change it much. */
  @Test
  void driftFluxModelHasNoJumpAtZeroSlope() {
    double[] holdups = new double[3];
    double[] slopes = {-0.001, 0.0, 0.001};
    for (int i = 0; i < slopes.length; i++) {
      PipeSection section = new PipeSection(0.0, 50.0, DIAMETER, Math.toRadians(slopes[i]));
      section.setLiquidDensity(LIQUID_DENSITY);
      section.setGasDensity(GAS_DENSITY);
      section.setLiquidViscosity(LIQUID_VISCOSITY);
      section.setGasViscosity(GAS_VISCOSITY);
      section.setFlowRegime(FlowRegime.STRATIFIED_SMOOTH);
      section.setGasHoldup(0.5);
      section.setLiquidHoldup(0.5);
      section.setGasVelocity(2.0);
      section.setLiquidVelocity(0.1);
      section.updateDerivedQuantities();
      holdups[i] = new DriftFluxModel().calculateDriftFlux(section).liquidHoldup;
      assertEquals(holdup(0.05, 1.0, slopes[i]), holdups[i], 1.0e-12);
    }
    assertEquals(holdups[1], holdups[0], 0.05 * holdups[1]);
    assertEquals(holdups[1], holdups[2], 0.05 * holdups[1]);
  }

  /** The slip at a solved level gives back the velocities that the level was solved for. */
  @Test
  void slipIsTheInverseOfTheLevel() {
    for (double degrees : new double[] {-5.0, -0.1, 0.0, 0.1, 1.0}) {
      double liquidHoldup = holdup(0.05, 1.0, degrees);
      double massFlux = LIQUID_DENSITY * 0.05 + GAS_DENSITY * 1.0;
      double expected = 1.0 / (1.0 - liquidHoldup);
      for (double guess : new double[] {-100.0, 0.0, expected, 100.0}) {
        assertEquals(expected, gasVelocity(massFlux, guess, liquidHoldup, degrees), 1.0e-5 * expected,
            "slope " + degrees + ", guess " + guess);
      }
    }
  }

  /** Reversing flow and slope gives the mirrored result. */
  @Test
  void flowTowardsTheInletIsMirrored() {
    assertEquals(holdup(0.05, 1.0, 1.0), holdup(-0.05, -1.0, -1.0), 1.0e-12);
    assertEquals(gasVelocity(90.0, 0.0, 0.3, 1.0), -gasVelocity(-90.0, 0.0, 0.3, -1.0), 1.0e-6);
  }

  /** With no net flow, liquid runs down and gas up. */
  @Test
  void countercurrentFlowIsSolved() {
    double gas = gasVelocity(0.0, 0.0, 0.3, 1.0);
    assertTrue(gas > 0.0 && Double.isFinite(gas), "gas goes uphill, got " + gas);
    assertEquals(0.0, gasVelocity(0.0, 1.0, 0.3, 0.0), 1.0e-6);
  }

  /** The share of an extra mass flux agrees with a difference between two solutions. */
  @Test
  void gasShareAgreesWithDifferenceQuotient() {
    double liquidHoldup = 0.15;
    for (double degrees : new double[] {-1.0, 0.0, 1.0}) {
      double massFlux = 170.0;
      double velocity = gasVelocity(massFlux, 0.0, liquidHoldup, degrees);
      double liquid = (massFlux - GAS_DENSITY * (1.0 - liquidHoldup) * velocity) / (LIQUID_DENSITY * liquidHoldup);
      double step = 0.01;
      double difference = gasVelocity(massFlux + step, velocity, liquidHoldup, degrees)
          - gasVelocity(massFlux - step, velocity, liquidHoldup, degrees);
      double expected = GAS_DENSITY * (1.0 - liquidHoldup) * difference / (2.0 * step);
      assertEquals(expected, StratifiedFlowBalance.gasShareOfMassFluxChange(velocity, liquid, liquidHoldup, DIAMETER,
          LIQUID_DENSITY, GAS_DENSITY, LIQUID_VISCOSITY, GAS_VISCOSITY), 0.01, "slope " + degrees);
    }
  }

  /** Input without a stratified solution gives NaN, which the callers check. */
  @Test
  void unusableInputGivesNoResult() {
    assertTrue(Double.isNaN(holdup(0.0, 1.0, 0.0)));
    assertTrue(Double.isNaN(holdup(0.05, 0.0, 0.0)));
    assertTrue(Double.isNaN(holdup(-0.05, 1.0, 0.0)));
    assertTrue(Double.isNaN(holdup(Double.NaN, 1.0, 0.0)));
    assertTrue(Double.isNaN(StratifiedFlowBalance.solveLiquidHoldup(0.05, 1.0, 0.0, 0.0, 750, 50, 5e-4, 1e-5)));
    assertTrue(Double.isNaN(gasVelocity(Double.NaN, 0.0, 0.3, 0.0)));
    assertTrue(Double.isNaN(gasVelocity(10.0, 0.0, 0.0, 0.0)));
    assertTrue(Double.isNaN(gasVelocity(10.0, 0.0, 1.0, 0.0)));
  }

  /** The level stays inside the pipe for extreme rates and slopes. */
  @Test
  void extremeInputStaysInsideThePipe() {
    for (double liquid : new double[] {1.0e-9, 1.0e-3, 10.0}) {
      for (double gas : new double[] {1.0e-9, 1.0e-3, 50.0}) {
        for (double degrees : new double[] {-90.0, 0.0, 90.0}) {
          double result = holdup(liquid, gas, degrees);
          assertFalse(Double.isNaN(result));
          assertTrue(result > 0.0 && result < 1.0);
        }
      }
    }
  }

  /** The wetted angle inverts the segment area. */
  @Test
  void wettedAngleInvertsHoldup() {
    for (double liquidHoldup : new double[] {0.001, 0.05, 0.5, 0.95, 0.999}) {
      double angle = StratifiedFlowBalance.wettedAngle(liquidHoldup);
      assertEquals(liquidHoldup, (angle - Math.sin(angle)) / (2.0 * Math.PI), 1.0e-10);
    }
  }
}
