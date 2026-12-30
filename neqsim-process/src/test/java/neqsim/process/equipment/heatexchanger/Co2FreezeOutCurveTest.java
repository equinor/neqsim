package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Tests the search for solid CO2 along one stream.
 *
 * @author NeqSim
 * @version 1.0
 */
class Co2FreezeOutCurveTest {
  private static final double TRIPLE_POINT_C = -56.6;

  /** The logarithm of the ratio is linear between two points, so 0.1 and 10 give 1 in the middle. */
  @Test
  void interpolatesTheLogarithmOfTheRatio() {
    Co2FreezeOutCurve curve = new Co2FreezeOutCurve(new double[] {-120.0, -100.0, 0.0}, new double[] {10.0, 0.1, 0.001},
        TRIPLE_POINT_C);
    assertEquals(-110.0, curve.getFreezeOutTemperatureC(), 1.0e-9);
    assertEquals(1.0, curve.largestRatio(-110.0, -105.0), 1.0e-9);
    assertEquals(10.0, curve.largestRatio(-200.0, 50.0), 0.0);
    assertEquals(0.0, curve.largestRatio(-50.0, 0.0), 0.0);
    assertEquals(0.0, curve.largestRatio(-200.0, -121.0), 0.0);
  }

  /** Solid that forms only in the middle of the stream is found, although the cold end is free of it. */
  @Test
  void findsSolidThatDissolvesAgainAtTheColdEnd() {
    Co2FreezeOutCurve curve = new Co2FreezeOutCurve(new double[] {-140.0, -130.0, -120.0, 0.0},
        new double[] {0.5, 2.0, 0.5, 0.001}, TRIPLE_POINT_C);
    assertEquals(-125.0, curve.getFreezeOutTemperatureC(), 1.0e-9);
    assertEquals(2.0, curve.largestRatio(-140.0, -120.0), 0.0);
    assertTrue(curve.largestRatio(-140.0, -136.0) < 1.0);
  }

  /** Nothing freezes above the triple point, whatever the extrapolated solid says. */
  @Test
  void ignoresTheRangeAboveTheTriplePoint() {
    Co2FreezeOutCurve curve = new Co2FreezeOutCurve(new double[] {-80.0, 0.0}, new double[] {4.0, 2.0}, TRIPLE_POINT_C);
    assertEquals(TRIPLE_POINT_C, curve.getFreezeOutTemperatureC(), 0.0);
    assertEquals(0.0, curve.largestRatio(-50.0, 0.0), 0.0);
    Co2FreezeOutCurve warm = new Co2FreezeOutCurve(new double[] {-50.0, 0.0}, new double[] {4.0, 2.0}, TRIPLE_POINT_C);
    assertTrue(Double.isNaN(warm.getFreezeOutTemperatureC()));
    assertTrue(warm.isComplete());
  }

  /** A missing value stays visible and is never read as free of solid. */
  @Test
  void keepsMissingValuesVisible() {
    Co2FreezeOutCurve curve = new Co2FreezeOutCurve(new double[] {-120.0, -100.0, 0.0},
        new double[] {Double.NaN, 0.1, 0.001}, TRIPLE_POINT_C);
    assertFalse(curve.isComplete());
    assertTrue(Double.isNaN(curve.largestRatio(-120.0, -90.0)));
    assertTrue(Double.isNaN(curve.largestRatio(-110.0, -105.0)));
    assertTrue(Double.isNaN(curve.getFreezeOutTemperatureC()));
  }
}
