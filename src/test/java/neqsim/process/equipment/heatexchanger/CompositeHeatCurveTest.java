package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link StreamHeatProfile} and {@link CompositeHeatCurve} with values that can be checked by hand.
 *
 * @author NeqSim
 */
class CompositeHeatCurveTest {
  /**
   * Create a profile without entropy.
   *
   * @param temperatureC temperatures in degrees Celsius
   * @param heatKW heat from the cold end in kW
   * @return heat profile
   */
  private static StreamHeatProfile profile(double[] temperatureC, double[] heatKW) {
    return new StreamHeatProfile(temperatureC, heatKW, new double[temperatureC.length]);
  }

  /** Two streams overlap between 10 and 20 degrees, where 3 kW/K are exchanged instead of 1 or 2. */
  @Test
  void addsStreamsAtEqualTemperature() {
    CompositeHeatCurve curve = CompositeHeatCurve
        .combine(List.of(profile(new double[] {0.0, 20.0}, new double[] {0.0, 20.0}),
            profile(new double[] {10.0, 30.0}, new double[] {0.0, 40.0})));

    assertEquals(60.0, curve.getTotalHeatKW(), 1.0e-12);
    assertEquals(0.0, curve.getTemperatureC(0.0, true), 1.0e-12);
    assertEquals(10.0, curve.getTemperatureC(10.0 / 60.0, true), 1.0e-9);
    assertEquals(15.0, curve.getTemperatureC(25.0 / 60.0, true), 1.0e-9);
    assertEquals(20.0, curve.getTemperatureC(40.0 / 60.0, false), 1.0e-9);
    assertEquals(30.0, curve.getTemperatureC(1.0, false), 1.0e-12);
  }

  /** A pure fluid that boils at 10 degrees takes up 80 of its 100 kW there. */
  @Test
  void keepsTheTemperatureConstantDuringPhaseChange() {
    CompositeHeatCurve curve = CompositeHeatCurve
        .combine(List.of(new StreamHeatProfile(new double[] {0.0, 10.0, 10.0, 20.0},
            new double[] {0.0, 10.0, 90.0, 100.0}, new double[] {0.0, 1.0, 9.0, 10.0})));

    assertEquals(5.0, curve.getTemperatureC(0.05, true), 1.0e-9);
    assertEquals(10.0, curve.getTemperatureC(0.1, true), 1.0e-9);
    assertEquals(10.0, curve.getTemperatureC(0.5, true), 1.0e-9);
    assertEquals(10.0, curve.getTemperatureC(0.9, false), 1.0e-9);
    assertEquals(15.0, curve.getTemperatureC(0.95, true), 1.0e-9);
    assertEquals(5.0, curve.getEntropyKWPerK(0.5), 1.0e-9);
    assertEquals(10.0, curve.getEntropyKWPerK(1.0), 1.0e-12);
  }

  /** No stream covers 10 to 50 degrees, so the curve has two temperatures at the same heat. */
  @Test
  void separatesTheTwoSidesOfATemperatureGap() {
    CompositeHeatCurve curve = CompositeHeatCurve
        .combine(List.of(profile(new double[] {0.0, 10.0}, new double[] {0.0, 25.0}),
            profile(new double[] {50.0, 60.0}, new double[] {0.0, 75.0})));

    assertEquals(10.0, curve.getTemperatureC(0.25, false), 1.0e-9);
    assertEquals(50.0, curve.getTemperatureC(0.25, true), 1.0e-9);
  }

  /** A stream can change phase at one temperature from inlet to outlet. */
  @Test
  void acceptsAStreamAtConstantTemperature() {
    CompositeHeatCurve curve = CompositeHeatCurve
        .combine(List.of(profile(new double[] {-38.0, -38.0}, new double[] {0.0, 100.0})));

    for (double share : new double[] {0.0, 0.3, 1.0}) {
      assertEquals(-38.0, curve.getTemperatureC(share, true), 0.0);
      assertEquals(-38.0, curve.getTemperatureC(share, false), 0.0);
    }
  }

  /** One wrong flash must not turn the curve back, and the change must be reported. */
  @Test
  void movesAPointThatBreaksTheOrder() {
    StreamHeatProfile corrected = profile(new double[] {0.0, 10.0, 20.0, 30.0}, new double[] {0.0, 40.0, 25.0, 60.0});

    assertEquals(15.0, corrected.getLargestHeatCorrectionKW(), 1.0e-12);
    assertEquals(60.0, corrected.getTotalHeatKW(), 0.0);
    double[] sum = new double[2];
    corrected.addAt(20.0, true, sum);
    assertEquals(40.0, sum[0], 1.0e-12);
  }

  /** Input that cannot describe a stream is refused. */
  @Test
  void refusesInvalidProfiles() {
    double[] twoPoints = {0.0, 1.0};
    assertThrows(IllegalArgumentException.class, () -> profile(new double[] {1.0}, new double[] {0.0}));
    assertThrows(IllegalArgumentException.class, () -> profile(twoPoints, new double[] {0.0}));
    assertThrows(IllegalArgumentException.class, () -> profile(new double[] {1.0, 0.0}, twoPoints));
    assertThrows(IllegalArgumentException.class, () -> profile(twoPoints, new double[] {0.0, -1.0}));
    assertThrows(IllegalArgumentException.class, () -> profile(twoPoints, new double[] {0.0, Double.NaN}));
    assertThrows(IllegalArgumentException.class, () -> CompositeHeatCurve.combine(List.of()));
    assertThrows(IllegalArgumentException.class,
        () -> CompositeHeatCurve.combine(List.of(profile(twoPoints, new double[] {0.0, 0.0}))));
  }

  /** A side without heat keeps its temperature. */
  @Test
  void describesASideWithoutHeat() {
    CompositeHeatCurve curve = CompositeHeatCurve.withoutHeat(12.0);
    assertEquals(0.0, curve.getTotalHeatKW(), 0.0);
    assertEquals(12.0, curve.getTemperatureC(0.4, true), 0.0);
    assertEquals(0.0, curve.getEntropyKWPerK(1.0), 0.0);
  }
}
