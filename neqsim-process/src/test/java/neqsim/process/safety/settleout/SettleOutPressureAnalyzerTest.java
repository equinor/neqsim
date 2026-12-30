package neqsim.process.safety.settleout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.safety.settleout.SettleOutPressureAnalyzer.SettleOutTemperatureBasis;
import neqsim.process.safety.settleout.SettleOutPressureAnalyzer.SettleOutVerdict;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link SettleOutPressureAnalyzer}.
 *
 * @author ESOL
 */
public class SettleOutPressureAnalyzerTest {

  /** Missing or unbounded inputs cannot support a pressure rating verdict. */
  @Test
  void rejectsNonFiniteInputs() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    for (double value : new double[] {Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> analyzer.setProtectedPressureRating(value, "bara"));
      assertThrows(IllegalArgumentException.class, () -> analyzer.setSettleOutTemperature(value, "K"));
      assertThrows(IllegalArgumentException.class, () -> analyzer.addVolume("a", value, "m3", 5.0, "bara", 300, "K"));
      assertThrows(IllegalArgumentException.class, () -> analyzer.addVolume("a", 1.0, "m3", value, "bara", 300, "K"));
      assertThrows(IllegalArgumentException.class, () -> analyzer.addVolume("a", 1.0, "m3", 5.0, "bara", value, "K"));
    }
  }

  /**
   * The settle-out pressure of a low-pressure suction volume mixed with a smaller high-pressure discharge volume must
   * lie between the two compartment pressures.
   */
  @Test
  void settleOutPressureLiesBetweenCompartmentPressures() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    analyzer.addVolume("suction", 8.0, "m3", 20.0, "bara", 30.0, "C");
    analyzer.addVolume("discharge", 2.0, "m3", 90.0, "bara", 110.0, "C");
    SettleOutPressureResult result = analyzer.analyze();

    assertTrue(result.getSettleOutPressureBara() > result.getMinCompartmentPressureBara(),
        "settle-out must exceed the lowest compartment pressure");
    assertTrue(result.getSettleOutPressureBara() < result.getMaxCompartmentPressureBara(),
        "settle-out must stay below the highest compartment pressure");
    assertEquals(10.0, result.getTotalVolumeM3(), 1.0e-9);
    assertEquals(2, result.getCompartments().size());
  }

  /**
   * With an ideal-gas basis and equal temperatures, the settle-out pressure equals the volume-weighted pressure average
   * so it can be checked in closed form.
   */
  @Test
  void idealGasIsothermalMatchesVolumeWeightedAverage() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    analyzer.addVolume("a", 6.0, "m3", 10.0, "bara", 25.0, "C");
    analyzer.addVolume("b", 4.0, "m3", 60.0, "bara", 25.0, "C");
    SettleOutPressureResult result = analyzer.analyze();

    double expected = (10.0 * 6.0 + 60.0 * 4.0) / 10.0;
    assertEquals(expected, result.getSettleOutPressureBara(), 1.0e-6);
    assertEquals(SettleOutVerdict.NO_RATING, result.getVerdict());
  }

  /**
   * When the settle-out pressure rises above the protected suction-system rating the verdict must flag an exceedance.
   */
  @Test
  void settleOutAboveProtectedRatingFlagsExceedance() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    analyzer.addVolume("suction", 5.0, "m3", 25.0, "bara", 40.0, "C");
    analyzer.addVolume("discharge", 5.0, "m3", 120.0, "bara", 120.0, "C");
    analyzer.setProtectedPressureRating(50.0, "bara");
    SettleOutPressureResult result = analyzer.analyze();

    assertTrue(result.isExceedsRating(), "settle-out should exceed the 50 bara protected rating");
    assertEquals(SettleOutVerdict.EXCEEDS_RATING, result.getVerdict());
    assertTrue(result.getMarginToRatingBar() < 0.0);
  }

  /**
   * Supplying a real-gas system must still produce a finite settle-out pressure between the compartment pressures.
   */
  @Test
  void realGasSystemProducesFiniteSettleOut() {
    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    analyzer.setGas(gas);
    analyzer.addVolume("suction", 8.0, "m3", 20.0, "bara", 30.0, "C");
    analyzer.addVolume("discharge", 2.0, "m3", 90.0, "bara", 110.0, "C");
    SettleOutPressureResult result = analyzer.analyze();

    assertTrue(result.getSettleOutPressureBara() > 20.0);
    assertTrue(result.getSettleOutPressureBara() < 90.0);
    assertTrue(result.getSettleOutZFactor() > 0.0);
    assertTrue(result.toJson().contains("settleOutPressureBara"));
  }

  /**
   * A single compartment is insufficient for a settle-out balance.
   */
  @Test
  void rejectsFewerThanTwoCompartments() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    analyzer.addVolume("only", 5.0, "m3", 30.0, "bara", 40.0, "C");
    assertThrows(IllegalStateException.class, analyzer::analyze);
  }

  /**
   * Non-physical compartment inputs are rejected at entry.
   */
  @Test
  void rejectsNonPhysicalCompartment() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer();
    assertThrows(IllegalArgumentException.class, () -> analyzer.addVolume("bad", -1.0, "m3", 30.0, "bara", 40.0, "C"));
    assertFalse(analyzer.toString().isEmpty());
  }

  /**
   * Creates a Peng-Robinson gas from pairs of component name and mole fraction.
   *
   * @param composition for example "methane 0.9 ethane 0.1"
   * @return gas with a mixing rule
   */
  private static SystemInterface prGas(String composition) {
    SystemInterface fluid = new SystemPrEos(293.15, 50.0);
    String[] parts = composition.split(" ");
    for (int i = 0; i < parts.length; i += 2) {
      fluid.addComponent(parts[i], Double.parseDouble(parts[i + 1]));
    }
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * The settle-out state must be that of an independent energy balance. The methane rows also agree with CoolProp
   * within 0.2 bar and 1 degree. The verdict must use a pressure that is not lower than that of the average
   * temperature.
   *
   * @param composition gas composition
   * @param lowVolume low-pressure volume in m3
   * @param lowPressure low pressure in bara
   * @param lowTemperature low-side temperature in degrees Celsius
   * @param highVolume high-pressure volume in m3
   * @param highPressure high pressure in bara
   * @param highTemperature high-side temperature in degrees Celsius
   * @param expectedPressure pressure from the energy balance in bara
   * @param expectedTemperature temperature from the energy balance in degrees Celsius
   * @param averagePressure pressure at the average of the start temperatures in bara
   */
  @ParameterizedTest
  @CsvSource({"methane 1.0, 20, 60, 30, 10, 120, 90, 79.5, 56.1, 79.8", //
      "methane 1.0, 30, 10, 30, 10, 200, 60, 50.3, 15.5, 59.5", //
      "methane 1.0, 50, 30, 5, 20, 250, 40, 74.4, -4.1, 90.3", //
      "methane 0.88 ethane 0.08 CO2 0.04, 30, 20, 30, 12, 180, 40, 57.1, 0.8, 68.9"})
  void gasGetsColderWhenItExpands(String composition, double lowVolume, double lowPressure, double lowTemperature,
      double highVolume, double highPressure, double highTemperature, double expectedPressure,
      double expectedTemperature, double averagePressure) {
    SettleOutPressureResult result = new SettleOutPressureAnalyzer().setGas(prGas(composition))
        .addVolume("low", lowVolume, "m3", lowPressure, "bara", lowTemperature, "C")
        .addVolume("high", highVolume, "m3", highPressure, "bara", highTemperature, "C")
        .setProtectedPressureRating(averagePressure - 0.3, "bara").analyze();

    assertEquals(expectedPressure, result.getSettleOutPressureBara(), 0.15);
    assertEquals(expectedTemperature, result.getSettleOutTemperatureK() - 273.15, 0.15);
    assertEquals(SettleOutTemperatureBasis.ENERGY_BALANCE, result.getTemperatureBasis());
    assertEquals(averagePressure, result.getRatingCheckPressureBara(), 0.15);
    assertEquals(SettleOutVerdict.EXCEEDS_RATING, result.getVerdict());
    assertTrue(result.getMarginToRatingBar() < 0.0);
  }

  /**
   * Two volumes with the same state must keep that state.
   */
  @Test
  void equalVolumesKeepTheirState() {
    SettleOutPressureResult result = new SettleOutPressureAnalyzer().setGas(prGas("methane 0.9 ethane 0.1"))
        .addVolume("a", 5.0, "m3", 70.0, "bara", 35.0, "C").addVolume("b", 5.0, "m3", 70.0, "bara", 35.0, "C")
        .analyze();

    assertEquals(70.0, result.getSettleOutPressureBara(), 0.01);
    assertEquals(35.0, result.getSettleOutTemperatureK() - 273.15, 0.01);
    assertEquals(70.0, result.getRatingCheckPressureBara(), 0.02);
  }

  /**
   * Liquid that is formed by the expansion must be reported. The average temperature hides it.
   */
  @Test
  void liquidAtSettleOutIsReported() {
    SettleOutPressureResult result = new SettleOutPressureAnalyzer()
        .setGas(prGas("methane 0.78 ethane 0.10 propane 0.07 n-butane 0.03 n-pentane 0.02"))
        .addVolume("low", 30.0, "m3", 15.0, "bara", 30.0, "C").addVolume("high", 10.0, "m3", 120.0, "bara", 60.0, "C")
        .analyze();

    assertEquals(26.7, result.getSettleOutTemperatureK() - 273.15, 0.3);
    assertEquals(2, result.getNumberOfPhases());
    assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("liquid")));
  }

  /**
   * A given settle-out temperature is used as it is, and a warm-up temperature only raises the pressure for the rating.
   */
  @Test
  void givenTemperaturesAreUsed() {
    SettleOutPressureAnalyzer analyzer = new SettleOutPressureAnalyzer().setGas(prGas("methane 1.0"))
        .addVolume("low", 30.0, "m3", 10.0, "bara", 30.0, "C").addVolume("high", 10.0, "m3", 200.0, "bara", 60.0, "C");
    double averagePressure = analyzer.analyze().getRatingCheckPressureBara();

    analyzer.setWarmUpTemperature(20.0, "C");
    assertEquals(averagePressure, analyzer.analyze().getRatingCheckPressureBara(), 1.0e-6);
    analyzer.setWarmUpTemperature(80.0, "C");
    SettleOutPressureResult warm = analyzer.analyze();
    assertTrue(warm.getRatingCheckPressureBara() > averagePressure + 3.0);
    assertEquals(353.15, warm.getRatingCheckTemperatureK(), 1.0e-9);
    assertEquals(50.3, warm.getSettleOutPressureBara(), 0.15);

    SettleOutPressureResult specified = new SettleOutPressureAnalyzer().setGas(prGas("methane 1.0"))
        .addVolume("low", 30.0, "m3", 10.0, "bara", 30.0, "C").addVolume("high", 10.0, "m3", 200.0, "bara", 60.0, "C")
        .setSettleOutTemperature(15.5, "C").analyze();
    assertEquals(SettleOutTemperatureBasis.SPECIFIED, specified.getTemperatureBasis());
    assertEquals(50.3, specified.getSettleOutPressureBara(), 0.15);
    assertEquals(specified.getSettleOutPressureBara(), specified.getRatingCheckPressureBara(), 1.0e-9);
    assertThrows(IllegalArgumentException.class, () -> analyzer.setWarmUpTemperature(-300.0, "C"));
  }

  /**
   * Without a gas the result is the ideal mixture at the average temperature, as before.
   */
  @Test
  void withoutGasTheAverageTemperatureIsUsed() {
    SettleOutPressureResult result = new SettleOutPressureAnalyzer().addVolume("a", 8.0, "m3", 20.0, "bara", 30.0, "C")
        .addVolume("b", 2.0, "m3", 90.0, "bara", 110.0, "C").analyze();

    double molesA = 20.0 * 8.0 / 303.15;
    double molesB = 90.0 * 2.0 / 383.15;
    double average = (molesA * 303.15 + molesB * 383.15) / (molesA + molesB);
    assertEquals(SettleOutTemperatureBasis.MOLE_WEIGHTED_AVERAGE, result.getTemperatureBasis());
    assertEquals(average, result.getSettleOutTemperatureK(), 1.0e-6);
    assertEquals(34.0, result.getSettleOutPressureBara(), 1.0e-6);
    assertEquals(34.0, result.getRatingCheckPressureBara(), 1.0e-6);
  }

  /**
   * Runs the example in docs/safety/settle_out_pressure.md. The pressure is below the rating right after the trip, but
   * above it when the gas is warm again.
   */
  @Test
  void documentationExample() {
    SystemInterface gas = new SystemPrEos(293.15, 50.0);
    gas.addComponent("methane", 0.88);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("CO2", 0.04);
    gas.setMixingRule("classic");

    SettleOutPressureResult result = new SettleOutPressureAnalyzer().setGas(gas)
        .addVolume("suction", 30.0, "m3", 20.0, "bara", 30.0, "C")
        .addVolume("discharge", 12.0, "m3", 180.0, "bara", 40.0, "C").setProtectedPressureRating(65.0, "bara")
        .analyze();

    double coldest = result.getSettleOutTemperatureK() - 273.15;
    double highestPressure = result.getRatingCheckPressureBara();
    assertEquals(0.8, coldest, 0.05);
    assertEquals(57.1, result.getSettleOutPressureBara(), 0.05);
    assertEquals(68.9, highestPressure, 0.05);
    assertEquals(38.1, result.getRatingCheckTemperatureK() - 273.15, 0.05);
    assertEquals(SettleOutVerdict.EXCEEDS_RATING, result.getVerdict());
  }
}
