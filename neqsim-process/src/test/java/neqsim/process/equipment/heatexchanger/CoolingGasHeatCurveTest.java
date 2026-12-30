package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests the heat that a cooling gas takes up against the known solutions for one metal temperature.
 *
 * @author NeqSim
 * @version 1.0
 */
class CoolingGasHeatCurveTest {
  /** With constant heat capacity the effectiveness is 1 - exp(-UA/C), also when the curve has several points. */
  @ParameterizedTest
  @CsvSource({"0.1", "1.0", "5.0", "50.0"})
  void constantHeatCapacityGivesTheKnownEffectiveness(double transferUnits) {
    double capacity = 2.0;
    CoolingGasHeatCurve curve = new CoolingGasHeatCurve(new double[] {-150.0, -90.0, -10.0, 20.0},
        new double[] {0.0, 120.0, 280.0, 340.0});
    for (double metal : new double[] {-149.0, -90.0, -50.0, 20.0}) {
      double effectiveness = -Math.expm1(-transferUnits);
      double[] outlet = curve.outletAt(metal, transferUnits * capacity);
      assertEquals(-150.0 + effectiveness * (metal + 150.0), outlet[0], 1.0e-9);
      assertEquals(capacity * effectiveness * (metal + 150.0), outlet[1], 1.0e-9);
    }
  }

  /** A boiling pure fluid keeps its temperature, so it takes up UA times the difference until it is dry. */
  @Test
  void boilingFluidKeepsItsTemperatureUntilItIsDry() {
    CoolingGasHeatCurve curve = new CoolingGasHeatCurve(new double[] {-160.0, -160.0, 0.0},
        new double[] {0.0, 500.0, 820.0});
    assertArrayEquals(new double[] {-160.0, 300.0}, curve.outletAt(-60.0, 3.0), 1.0e-9);
    // 5 kW/K evaporates everything. The other 2 kW/K warm the vapor of 2 kW/K, which is one transfer unit.
    double vaporRise = 100.0 * -Math.expm1(-1.0);
    assertArrayEquals(new double[] {-160.0 + vaporRise, 500.0 + 2.0 * vaporRise}, curve.outletAt(-60.0, 7.0), 1.0e-9);
  }

  /** Metal that is as cold as the gas gives no heat. */
  @Test
  void noHeatWithoutATemperatureDifference() {
    CoolingGasHeatCurve curve = new CoolingGasHeatCurve(new double[] {-150.0, 20.0}, new double[] {0.0, 340.0});
    assertArrayEquals(new double[] {-150.0, 0.0}, curve.outletAt(-150.0, 10.0), 0.0);
    assertArrayEquals(new double[] {-150.0, 0.0}, curve.outletAt(-160.0, 10.0), 0.0);
  }

  /** A curve that a failed flash has broken is refused. */
  @Test
  void refusesHeatThatIsNotFiniteOrFalls() {
    double[] temperature = {-150.0, -50.0, 20.0};
    assertThrows(IllegalArgumentException.class,
        () -> new CoolingGasHeatCurve(temperature, new double[] {0.0, Double.NaN, 340.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new CoolingGasHeatCurve(temperature, new double[] {0.0, 350.0, 340.0}));
    assertThrows(IllegalArgumentException.class,
        () -> new CoolingGasHeatCurve(temperature, new double[] {0.0, 0.0, 0.0}));
    assertThrows(IllegalArgumentException.class, () -> new CoolingGasHeatCurve(temperature, new double[] {0.0, 1.0}));
  }
}
