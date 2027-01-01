package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests for EmulsionViscosityCalculator.
 */
public class EmulsionViscosityCalculatorTest {

  @Test
  void testEinstein_lowConcentration() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.05);
    calc.setModel("einstein");
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    // Einstein: mu_r = 1 + 2.5 * phi
    // For W/O at waterCut=0.05: mu = 5.0 * (1 + 2.5*0.05) = 5.625
    assertEquals(5.625, mu, 0.2, "Einstein model at 5% water cut");
    assertEquals("W/O", calc.getEmulsionType(), "Should be W/O emulsion");
  }

  @Test
  void testTaylor_visibleEffect() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.10);
    calc.setModel("taylor");
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    assertTrue(mu > 5.0, "Taylor model should increase viscosity");
    assertTrue(mu < 5.0 * 2.0, "Should not double at 10% water cut");
  }

  @Test
  void testBrinkman_concentration() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.20);
    calc.setModel("brinkman");
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    // Brinkman: mu = mu_c / (1-phi)^2.5
    // phi=0.2: mu = 5.0 / (0.8)^2.5 = 5.0 / 0.5724 = 8.73
    assertEquals(8.73, mu, 0.4, "Brinkman model at 20% water cut");
  }

  @Test
  void testPalRhodes_default() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.30);
    calc.calculate(); // Default model should be pal_rhodes

    double mu = calc.getEffectiveViscosity();
    assertTrue(mu > 5.0, "Pal-Rhodes should increase viscosity");
    assertNotNull(calc.getModel(), "Model should be set");
  }

  @Test
  void testPhaseInversion_detection() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(20.0);
    calc.setWaterViscosity(1.0);

    // Below inversion: W/O
    calc.setWaterCut(0.20);
    calc.calculate();
    assertEquals("W/O", calc.getEmulsionType());

    // Above inversion: O/W
    calc.setWaterCut(0.90);
    calc.calculate();
    assertEquals("O/W", calc.getEmulsionType());
  }

  @Test
  void testPhaseInversionPoint() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(10.0);
    calc.setWaterViscosity(1.0);
    calc.calculate();

    double pip = calc.getInversionWaterCut();
    assertTrue(pip > 0.2, "Inversion point should be > 0.2");
    assertTrue(pip < 0.9, "Inversion point should be < 0.9");
  }

  @Test
  void testWoelflin() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.20);
    calc.setModel("woelflin");
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    assertTrue(mu > 5.0, "Woelflin should increase viscosity for emulsions");
  }

  @Test
  void testRichardson() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.15);
    calc.setModel("richardson");
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    assertTrue(mu > 5.0, "Richardson should increase viscosity");
  }

  @Test
  void testZeroWaterCut() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(5.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.0);
    calc.calculate();

    double mu = calc.getEffectiveViscosity();
    assertEquals(5.0, mu, 0.01, "Zero water cut should give oil viscosity");
  }

  @Test
  void testViscosityCurve() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(10.0);
    calc.setWaterViscosity(1.0);
    calc.setModel("brinkman");

    double[][] curve = calc.calculateViscosityCurve(0.0, 0.6, 7);
    assertNotNull(curve);
    assertEquals(7, curve.length, "Should have 7 points");

    // Viscosity should be positive everywhere
    for (int i = 0; i < curve.length; i++) {
      assertTrue(curve[i][1] > 0, "Viscosity should be positive at all points");
    }
  }

  @Test
  void testDemulsifierCorrection() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(10.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.30);
    calc.setModel("brinkman");
    calc.calculate();
    double withoutDemulsifier = calc.getEffectiveViscosity();

    calc.setDemulsifierPresent(true);
    calc.setDemulsifierEfficiency(0.5);
    calc.calculate();
    double withDemulsifier = calc.getEffectiveViscosity();

    assertTrue(withDemulsifier < withoutDemulsifier, "Demulsifier should reduce emulsion viscosity");
  }

  @Test
  void testTightnessFactorEffect() {
    EmulsionViscosityCalculator calc1 = new EmulsionViscosityCalculator();
    calc1.setOilDensity(800.0);
    calc1.setWaterDensity(1000.0);
    calc1.setOilViscosity(10.0);
    calc1.setWaterViscosity(1.0);
    calc1.setWaterCut(0.25);
    calc1.setTightnessFactor(0.5);
    calc1.setModel("woelflin");
    calc1.calculate();
    double loose = calc1.getEffectiveViscosity();

    EmulsionViscosityCalculator calc2 = new EmulsionViscosityCalculator();
    calc2.setOilDensity(800.0);
    calc2.setWaterDensity(1000.0);
    calc2.setOilViscosity(10.0);
    calc2.setWaterViscosity(1.0);
    calc2.setWaterCut(0.25);
    calc2.setTightnessFactor(1.5);
    calc2.setModel("woelflin");
    calc2.calculate();
    double tight = calc2.getEffectiveViscosity();

    assertTrue(tight > loose, "Tight emulsion should have higher viscosity");
  }

  @Test
  void testToJsonNotNull() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(10.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.30);
    calc.calculate();

    String json = calc.toJson();
    assertNotNull(json);
    assertTrue(json.contains("effectiveViscosity_cP"));
    assertTrue(json.contains("emulsionType"));
    assertTrue(json.contains("inversionWaterCut"));
  }

  @Test
  void testRelativeViscosity() {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilDensity(800.0);
    calc.setWaterDensity(1000.0);
    calc.setOilViscosity(10.0);
    calc.setWaterViscosity(1.0);
    calc.setWaterCut(0.20);
    calc.setModel("brinkman");
    calc.calculate();

    double relVisc = calc.getRelativeViscosity();
    assertTrue(relVisc > 1.0, "Relative viscosity should be > 1");
  }

  /**
   * Creates a calculator for water of 0.5 cP.
   *
   * @param oilViscosity oil viscosity in cP
   * @return calculator with default settings
   */
  private static EmulsionViscosityCalculator calculator(double oilViscosity) {
    EmulsionViscosityCalculator calc = new EmulsionViscosityCalculator();
    calc.setOilViscosity(oilViscosity);
    calc.setWaterViscosity(0.5);
    return calc;
  }

  @ParameterizedTest
  @CsvSource({"3, 0.4471", "10, 0.3892", "30, 0.3363", "100, 0.2784", "500, 0.2748", "3000, 0.2748"})
  void inversionPointFollowsThePublishedCorrelation(double oilViscosity, double expected) {
    EmulsionViscosityCalculator calc = calculator(oilViscosity);
    calc.calculate();
    assertEquals(expected, calc.getInversionWaterCut(), 1e-4);
    // Above 100 cP the correlation gives oil drops that are packed too close to move.
    assertEquals(oilViscosity > 100.0 ? "packing limit" : "Arirachakaran et al. (1989)", calc.getInversionSource());
  }

  @ParameterizedTest
  @ValueSource(doubles = {3.0, 10.0, 30.0, 100.0, 500.0})
  void viscosityHasNoJumpAtAnyWaterCut(double oilViscosity) {
    for (double[] point : calculator(oilViscosity).calculateViscosityCurve(0.0, 1.0, 101)) {
      assertTrue(point[1] > 0.0 && point[1] < 100.0 * oilViscosity, point[1] + " cP at water cut " + point[0]);
    }
  }

  @Test
  void measuredInversionPointIsUsed() {
    EmulsionViscosityCalculator calc = calculator(30.0);
    calc.setMeasuredInversionWaterCut(0.60);
    double[] highest = {0.0, 0.0};
    for (double[] point : calc.calculateViscosityCurve(0.0, 1.0, 101)) {
      highest = point[1] > highest[1] ? point : highest;
    }
    assertEquals(0.59, highest[0], 1e-9);
    assertEquals(0.60, calc.getInversionWaterCut(), 0.0);
    assertEquals("measured", calc.getInversionSource());
  }

  @Test
  void packedDropsGiveAReasonAndNoNumber() {
    EmulsionViscosityCalculator calc = calculator(30.0);
    calc.setMeasuredInversionWaterCut(0.85);
    calc.setWaterCut(0.80);
    calc.calculate();
    assertTrue(Double.isNaN(calc.getEffectiveViscosity()));
    assertTrue(calc.getInvalidReason().contains("0.80 of the volume"), calc.getInvalidReason());
    calc.setModel("woelflin");
    calc.calculate();
    assertTrue(calc.getEffectiveViscosity() > 30.0);
    assertEquals("", calc.getInvalidReason());
  }

  /** Colab 1125: 50 bara and 850 kg/m3 were shown as inputs, whatever was given. */
  @Test
  void defaultsWithoutEffectAreNotShownAsInputs() {
    EmulsionViscosityCalculator calc = calculator(10.0);
    calc.calculate();
    Map<String, Object> reply = calc.toMap();
    assertEquals(
        Set.of("oilViscosity_cP", "waterViscosity_cP", "waterCut", "model", "tightnessFactor", "maxPackingFraction"),
        ((Map<?, ?>) reply.get("inputs")).keySet());
    assertEquals(Set.of("inputs", "results"), reply.keySet());
  }

  @Test
  void givenValuesWithoutEffectAreShownAsUnused() {
    EmulsionViscosityCalculator calc = calculator(10.0);
    calc.calculate();
    Object results = calc.toMap().get("results");
    calc.setOilDensity(700.0);
    calc.setWaterDensity(1000.0);
    calc.setTemperatureC(20.0);
    calc.setPressureBara(200.0);
    calc.setInterfacialTension(5.0);
    calc.setShearRate(10.0);
    calc.calculate();
    Map<String, Object> reply = calc.toMap();
    assertEquals(results, reply.get("results"));
    assertEquals(Map.of("oilDensity_kgm3", 700.0, "waterDensity_kgm3", 1000.0, "temperatureC", 20.0, "pressureBara",
        200.0, "interfacialTension_mNm", 5.0, "shearRate_1s", 10.0), reply.get("unusedInputs"));
  }

  @Test
  void everyValueThatChangesTheResultIsShownAsInput() {
    EmulsionViscosityCalculator calc = calculator(10.0);
    calc.setMeasuredInversionWaterCut(0.60);
    calc.setDemulsifierPresent(true);
    calc.setDemulsifierEfficiency(0.5);
    calc.setTightnessFactor(0.8);
    calc.setMaxPackingFraction(0.70);
    calc.calculate();
    Map<?, ?> inputs = (Map<?, ?>) calc.toMap().get("inputs");
    assertEquals(0.60, inputs.get("measuredInversionWaterCut"));
    assertEquals(0.5, inputs.get("demulsifierEfficiency"));
    assertEquals(0.8, inputs.get("tightnessFactor"));
    assertEquals(0.70, inputs.get("maxPackingFraction"));
  }

  @Test
  void impossibleInputIsRefused() {
    EmulsionViscosityCalculator percent = calculator(30.0);
    percent.setWaterCut(30.0);
    assertTrue(assertThrows(IllegalArgumentException.class, percent::calculate).getMessage().contains("waterCut"));
    assertTrue(assertThrows(IllegalArgumentException.class, calculator(-5.0)::calculate).getMessage()
        .contains("oilViscosity"));
    assertThrows(IllegalArgumentException.class, () -> calculator(5.0).setModel("SRK"));
  }
}
