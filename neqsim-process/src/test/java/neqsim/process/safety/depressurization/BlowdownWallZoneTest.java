package neqsim.process.safety.depressurization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests of the wall zone of the blowdown model against analytical slab solutions and energy balances.
 *
 * @author ESOL
 * @version 1.0
 */
class BlowdownWallZoneTest {
  private static final double THICKNESS = 0.05;
  private static final double CONDUCTIVITY = 15.0;
  private static final double HEAT_CAPACITY_PER_AREA = 7900.0 * 500.0 * THICKNESS;

  /** Cooling from one side: the exact series solution for a slab with convection and an adiabatic back. */
  @ParameterizedTest
  @CsvSource({"100.0, 60.0", "100.0, 600.0", "500.0, 60.0", "500.0, 600.0", "2000.0, 200.0"})
  void surfaceTemperatureFollowsAnalyticalSlabSolution(double filmCoefficient, double time) {
    BlowdownWallZone wall = new BlowdownWallZone(THICKNESS, CONDUCTIVITY, HEAT_CAPACITY_PER_AREA, 1.0, 300.0);
    double timeStep = 0.5;
    for (int i = 0; i < Math.round(time / timeStep); i++) {
      wall.advance(timeStep, 200.0, filmCoefficient, 0.0);
    }
    double biot = filmCoefficient * THICKNESS / CONDUCTIVITY;
    double fourier = CONDUCTIVITY * time / (HEAT_CAPACITY_PER_AREA * THICKNESS);
    assertEquals(200.0 + 100.0 * analyticalShare(biot, fourier, true), wall.getInnerTemperature(), 1.0);
    assertEquals(200.0 + 100.0 * analyticalShare(biot, fourier, false), wall.getOuterTemperature(), 1.0);
  }

  /** Remaining share of the start temperature difference at the cooled or the adiabatic surface. */
  private static double analyticalShare(double biot, double fourier, boolean cooledSurface) {
    double sum = 0.0;
    for (int n = 0; n < 50; n++) {
      // Root n of root * tan(root) = Bi lies between n pi and (n + 1/2) pi.
      double low = n * Math.PI;
      double high = low + 0.5 * Math.PI;
      for (int i = 0; i < 80; i++) {
        double middle = 0.5 * (low + high);
        if (middle * Math.sin(middle) * Math.signum(Math.cos(middle)) < biot * Math.abs(Math.cos(middle))) {
          low = middle;
        } else {
          high = middle;
        }
      }
      double root = 0.5 * (low + high);
      double amplitude = 4.0 * Math.sin(root) / (2.0 * root + Math.sin(2.0 * root));
      sum += amplitude * Math.exp(-root * root * fourier) * (cooledSurface ? Math.cos(root) : 1.0);
    }
    return sum;
  }

  /** With a constant fire flux and constant cooling the wall ends with a linear profile. */
  @Test
  void steadyFireFluxGivesLinearProfile() {
    BlowdownWallZone wall = new BlowdownWallZone(THICKNESS, CONDUCTIVITY, HEAT_CAPACITY_PER_AREA, 2.0, 300.0);
    double heat = 0.0;
    for (int i = 0; i < 2000; i++) {
      heat = wall.advance(100.0, 300.0, 200.0, 30000.0);
    }
    assertEquals(60000.0, heat, 1.0);
    assertEquals(300.0 + 30000.0 / 200.0, wall.getInnerTemperature(), 0.01);
    assertEquals(30000.0 * THICKNESS / CONDUCTIVITY, wall.getOuterTemperature() - wall.getInnerTemperature(), 0.01);
  }

  @Test
  void levelChangesAndHeatFlowsConserveEnergy() {
    BlowdownWallZone dry = new BlowdownWallZone(THICKNESS, CONDUCTIVITY, HEAT_CAPACITY_PER_AREA, 6.0, 300.0);
    BlowdownWallZone wetted = new BlowdownWallZone(THICKNESS, CONDUCTIVITY, HEAT_CAPACITY_PER_AREA, 4.0, 280.0);
    double expected = heatContent(dry) + heatContent(wetted);
    double[] wettedAreas = {4.0, 3.0, 0.5, 0.0, 0.0, 2.0, 10.0, 10.0, 1.0};
    for (double wettedArea : wettedAreas) {
      BlowdownWallZone.moveLevel(dry, wetted, wettedArea);
      assertEquals(10.0, dry.getArea() + wetted.getArea(), 1.0e-12);
      assertEquals(expected, heatContent(dry) + heatContent(wetted), 1.0e-9 * expected);
      double fireHeat = 5000.0 * 10.0 * (dry.getArea() + wetted.getArea());
      expected += fireHeat
          - 10.0 * (dry.advance(10.0, 250.0, 50.0, 5000.0) + wetted.advance(10.0, 260.0, 3000.0, 5000.0));
      assertEquals(expected, heatContent(dry) + heatContent(wetted), 1.0e-9 * expected);
    }
  }

  private static double heatContent(BlowdownWallZone zone) {
    return HEAT_CAPACITY_PER_AREA * zone.getArea() * zone.getMeanTemperature();
  }

  /** A foil with a huge film coefficient reaches the fluid temperature in one long step and does not pass it. */
  @Test
  void thinWallStaysStable() {
    BlowdownWallZone foil = new BlowdownWallZone(1.0e-6, 45.0, 4.0, 1.0, 300.0);
    foil.advance(10.0, 200.0, 1.0e5, 0.0);
    assertTrue(foil.getInnerTemperature() >= 200.0 && foil.getOuterTemperature() < 200.1);
  }
}
