package neqsim.process.equipment.distillation.internals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PackingHydraulicsCalculator}.
 *
 * <p>
 * Tests packing hydraulics including flooding, pressure drop, HETP, mass transfer coefficients, wetting check, and
 * column sizing for random and structured packings.
 * </p>
 */
public class PackingHydraulicsCalculatorTest {

  /**
   * Tests random packing (Pall Ring 50mm) with typical absorber conditions.
   */
  @Test
  public void testPallRing50Hydraulics() {
    PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
    calc.setPackingPreset("Pall-Ring-50");
    calc.setColumnDiameter(1.2);
    calc.setPackedHeight(6.0);
    calc.setDesignFloodFraction(0.70);

    calc.setVaporMassFlow(2.0); // kg/s
    calc.setLiquidMassFlow(5.0); // kg/s
    calc.setVaporDensity(3.0); // kg/m3
    calc.setLiquidDensity(800.0); // kg/m3
    calc.setVaporViscosity(1.2e-5); // Pa·s
    calc.setLiquidViscosity(0.001); // Pa·s
    calc.setSurfaceTension(0.030); // N/m

    calc.calculate();

    // Flooding velocity should be 1-4 m/s for random packing
    assertTrue(calc.getFloodingVelocity() > 0.5, "Flooding velocity too low");
    assertTrue(calc.getFloodingVelocity() < 6.0, "Flooding velocity too high");

    // Percent flood — should be moderate
    assertTrue(calc.getPercentFlood() > 0, "Percent flood positive");

    // Pressure drop per meter — typical 100-800 Pa/m below flood
    assertTrue(calc.getPressureDropPerMeter() > 0, "DP/m positive");

    // Total pressure drop
    assertEquals(calc.getPressureDropPerMeter() * 6.0, calc.getTotalPressureDrop(), 0.1);

    // HETP for 50mm Pall Ring: typically 0.5-1.0 m
    assertTrue(calc.getHETP() > 0.1, "HETP too low: " + calc.getHETP());
    assertTrue(calc.getHETP() < 3.0, "HETP too high: " + calc.getHETP());

    // Number of theoretical stages
    assertTrue(calc.getNumberOfTheoreticalStages() > 0, "Stages should be positive");

    // Fs factor should be reasonable
    assertTrue(calc.getFsFactor() > 0, "Fs factor positive");
  }

  /**
   * Tests structured packing (Mellapak 250Y) — should give lower HETP than random packing.
   */
  @Test
  public void testStructuredPackingLowerHETP() {
    PackingHydraulicsCalculator randomCalc = new PackingHydraulicsCalculator();
    randomCalc.setPackingPreset("Pall-Ring-50");
    randomCalc.setColumnDiameter(1.5);
    randomCalc.setPackedHeight(6.0);
    randomCalc.setVaporMassFlow(2.0);
    randomCalc.setLiquidMassFlow(5.0);
    randomCalc.setVaporDensity(3.0);
    randomCalc.setLiquidDensity(800.0);
    randomCalc.setVaporViscosity(1.2e-5);
    randomCalc.setLiquidViscosity(0.001);
    randomCalc.setSurfaceTension(0.030);
    randomCalc.calculate();

    PackingHydraulicsCalculator structCalc = new PackingHydraulicsCalculator();
    structCalc.setStructuredPackingPreset("Mellapak-250Y");
    structCalc.setColumnDiameter(1.5);
    structCalc.setPackedHeight(6.0);
    structCalc.setVaporMassFlow(2.0);
    structCalc.setLiquidMassFlow(5.0);
    structCalc.setVaporDensity(3.0);
    structCalc.setLiquidDensity(800.0);
    structCalc.setVaporViscosity(1.2e-5);
    structCalc.setLiquidViscosity(0.001);
    structCalc.setSurfaceTension(0.030);
    structCalc.calculate();

    // Structured packing should have lower HETP (better mass transfer)
    assertTrue(structCalc.getHETP() < randomCalc.getHETP(),
        "Structured packing (Mellapak-250Y) should have lower HETP than Pall-Ring-50. Struct=" + structCalc.getHETP()
            + " Random=" + randomCalc.getHETP());

    // Structured packing should give more theoretical stages for same bed height
    assertTrue(structCalc.getNumberOfTheoreticalStages() > randomCalc.getNumberOfTheoreticalStages(),
        "Structured packing should give more stages");
  }

  /**
   * Tests column diameter sizing from flow conditions.
   */
  @Test
  public void testColumnDiameterSizing() {
    PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
    calc.setPackingPreset("IMTP-50");
    calc.setDesignFloodFraction(0.70);

    calc.setVaporMassFlow(3.0);
    calc.setLiquidMassFlow(8.0);
    calc.setVaporDensity(4.0);
    calc.setLiquidDensity(700.0);
    calc.setLiquidViscosity(0.0005);
    calc.setSurfaceTension(0.025);

    double diameter = calc.sizeColumnDiameter();

    // Should be a reasonable standard vessel size
    assertTrue(diameter >= 0.3, "Diameter too small: " + diameter);
    assertTrue(diameter <= 8.0, "Diameter too large: " + diameter);
  }

  /**
   * Tests various random packing presets can be set without errors.
   */
  @Test
  public void testPackingPresets() {
    String[] presets = {"Pall-Ring-25", "Pall-Ring-38", "Raschig-Ring-25", "IMTP-40", "Berl-Saddle-25"};

    for (String preset : presets) {
      PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
      calc.setPackingPreset(preset);

      assertTrue(calc.getSpecificSurfaceArea() > 50, preset + " should have specific surface area > 50");
      assertTrue(calc.getVoidFraction() > 0.5, preset + " should have void fraction > 0.5");
      assertTrue(calc.getPackingFactor() > 10, preset + " should have packing factor > 10");
    }
  }

  /**
   * Tests structured packing presets.
   */
  @Test
  public void testStructuredPackingPresets() {
    String[] presets = {"Mellapak-125Y", "Mellapak-250Y", "Mellapak-500Y", "Flexipac-2Y"};

    for (String preset : presets) {
      PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
      calc.setStructuredPackingPreset(preset);

      assertTrue(calc.getSpecificSurfaceArea() > 100, preset + " should have specific surface area > 100");
      assertTrue(calc.getVoidFraction() > 0.9, preset + " should have void fraction > 0.9");
      assertEquals("structured", calc.getPackingCategory(), preset + " should set category to structured");
    }
  }

  /**
   * Tests mass transfer coefficients are positive when inputs are provided.
   */
  @Test
  public void testMassTransferCoefficients() {
    PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
    calc.setPackingPreset("Pall-Ring-50");
    calc.setColumnDiameter(1.5);
    calc.setPackedHeight(8.0);

    calc.setVaporMassFlow(2.5);
    calc.setLiquidMassFlow(6.0);
    calc.setVaporDensity(3.5);
    calc.setLiquidDensity(750.0);
    calc.setVaporViscosity(1.5e-5);
    calc.setLiquidViscosity(0.0008);
    calc.setSurfaceTension(0.025);
    calc.setVaporDiffusivity(1e-5);
    calc.setLiquidDiffusivity(1e-9);

    calc.calculate();

    // Mass transfer coefficients should be positive
    assertTrue(calc.getKGa() > 0, "kG*a should be positive: " + calc.getKGa());
    assertTrue(calc.getKLa() > 0, "kL*a should be positive: " + calc.getKLa());

    // Wetted area
    assertTrue(calc.getWettedArea() > 0, "Wetted area should be positive");

    // HTU values should be positive
    assertTrue(calc.getHtuG() > 0, "HTU_G should be positive");
    assertTrue(calc.getHtuL() > 0, "HTU_L should be positive");
    assertTrue(calc.getHtuOG() > 0, "HTU_OG should be positive");
  }

  /**
   * Tests pressure drop increases with higher vapor flow.
   */
  @Test
  public void testPressureDropIncreasesWithFlow() {
    PackingHydraulicsCalculator calcLow = new PackingHydraulicsCalculator();
    calcLow.setPackingPreset("Pall-Ring-50");
    calcLow.setColumnDiameter(1.5);
    calcLow.setPackedHeight(5.0);
    calcLow.setVaporMassFlow(1.0);
    calcLow.setLiquidMassFlow(3.0);
    calcLow.setVaporDensity(3.0);
    calcLow.setLiquidDensity(800.0);
    calcLow.setVaporViscosity(1.2e-5);
    calcLow.setLiquidViscosity(0.001);
    calcLow.setSurfaceTension(0.030);
    calcLow.calculate();

    PackingHydraulicsCalculator calcHigh = new PackingHydraulicsCalculator();
    calcHigh.setPackingPreset("Pall-Ring-50");
    calcHigh.setColumnDiameter(1.5);
    calcHigh.setPackedHeight(5.0);
    calcHigh.setVaporMassFlow(3.0); // 3x higher
    calcHigh.setLiquidMassFlow(3.0);
    calcHigh.setVaporDensity(3.0);
    calcHigh.setLiquidDensity(800.0);
    calcHigh.setVaporViscosity(1.2e-5);
    calcHigh.setLiquidViscosity(0.001);
    calcHigh.setSurfaceTension(0.030);
    calcHigh.calculate();

    assertTrue(calcHigh.getPressureDropPerMeter() > calcLow.getPressureDropPerMeter(),
        "Higher vapor flow should give higher DP");
  }

  /**
   * Tests an explicit vendor-supported high-capacity factor scales flood velocity without changing actual Fs.
   */
  @Test
  public void testHighCapacityPackingFactor() {
    PackingHydraulicsCalculator baseline = createStructuredPackingRating(1.0);
    PackingHydraulicsCalculator highCapacity = createStructuredPackingRating(1.30);

    assertEquals(1.30, highCapacity.getHydraulicCapacityFactor(), 1.0e-12);
    assertEquals(1.30, highCapacity.getFloodingVelocity() / baseline.getFloodingVelocity(), 1.0e-12);
    assertEquals(baseline.getPercentFlood() / 1.30, highCapacity.getPercentFlood(), 1.0e-10);
    assertEquals(baseline.getFsFactor(), highCapacity.getFsFactor(), 1.0e-12);
  }

  /**
   * Create a fixed-geometry structured-packing rating for the capacity-factor test.
   *
   * @param capacityFactor relative packing hydraulic capacity factor
   * @return calculated packing hydraulics
   */
  private static PackingHydraulicsCalculator createStructuredPackingRating(double capacityFactor) {
    PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
    calc.setStructuredPackingPreset("Mellapak-250Y");
    calc.setHydraulicCapacityFactor(capacityFactor);
    calc.setColumnDiameter(1.5);
    calc.setPackedHeight(6.0);
    calc.setDesignFloodFraction(0.70);
    calc.setVaporMassFlow(2.0);
    calc.setLiquidMassFlow(5.0);
    calc.setVaporDensity(3.0);
    calc.setLiquidDensity(800.0);
    calc.setVaporViscosity(1.2e-5);
    calc.setLiquidViscosity(0.001);
    calc.setSurfaceTension(0.030);
    calc.calculate();
    return calc;
  }

  /**
   * Transfer unit heights for cyclohexane and n-heptane against the Onda (1968) equations worked out by hand. The film
   * coefficients at load 1.0 are 1.63 1/s and 0.0555 1/s for the 50 mm ring.
   */
  @Test
  public void testHetpAgainstOndaByHand() {
    double[] loads = {0.5, 1.0, 1.5};
    double[] expected50 = {0.449, 0.545, 0.613};
    double[] expected25 = {0.205, 0.247, 0.277};
    double[] expected250Y = {0.129, 0.156, 0.176};
    for (int i = 0; i < loads.length; i++) {
      assertEquals(expected50[i], rateHydrocarbons("Pall-Ring-50", loads[i]).getHETP(), 0.01 * expected50[i]);
      assertEquals(expected25[i], rateHydrocarbons("Pall-Ring-25", loads[i]).getHETP(), 0.01 * expected25[i]);
      assertEquals(expected250Y[i], rateHydrocarbons("Mellapak-250Y", loads[i]).getMassTransferHETP(),
          0.01 * expected250Y[i]);
    }
    PackingHydraulicsCalculator calc = rateHydrocarbons("Pall-Ring-50", 1.0);
    assertEquals(1.63, calc.getKGa(), 0.01 * 1.63);
    assertEquals(0.0555, calc.getKLa(), 0.01 * 0.0555);
    assertEquals(0.460, calc.getHtuG(), 0.01 * 0.460);
    assertEquals(0.0847, calc.getHtuL(), 0.01 * 0.0847);
    assertEquals("Onda (1968) mass transfer", calc.getHetpBasis());
    assertTrue(calc.getWarnings().isEmpty(), "Unexpected warnings: " + calc.getWarnings());
    assertEquals(6.0 / calc.getHETP(), calc.getNumberOfTheoreticalStages(), 1.0e-10);
  }

  /**
   * HETP follows the liquid diffusivity, and Onda's lower gas film constant is used for packings of 15 mm.
   */
  @Test
  public void testHetpDependsOnDiffusivityAndPackingSize() {
    PackingHydraulicsCalculator calc = rateHydrocarbons("Pall-Ring-50", 1.0);
    double htuL = calc.getHtuL();
    double hetp = calc.getHETP();
    calc.setLiquidDiffusivity(1.5e-9);
    calc.calculate();
    assertEquals(2.0 * htuL, calc.getHtuL(), 1.0e-10);
    assertTrue(calc.getHETP() > hetp);

    calc.setNominalSize(15.0);
    calc.calculate();
    double smallPacking = calc.getKGa() * 15.0 * 15.0;
    calc.setNominalSize(15.1);
    calc.calculate();
    assertEquals(5.23 / 2.0, calc.getKGa() * 15.1 * 15.1 / smallPacking, 1.0e-10);
  }

  /**
   * Structured packing uses the rule of thumb, because Onda gives a third of it.
   */
  @Test
  public void testStructuredPackingUsesRuleOfThumb() {
    PackingHydraulicsCalculator calc = rateHydrocarbons("Mellapak-250Y", 1.0);
    assertEquals(0.5, calc.getHETP(), 1.0e-12);
    assertEquals(0.5, calc.getRuleOfThumbHETP(), 1.0e-12);
    assertEquals("rule of thumb", calc.getHetpBasis());
  }

  /**
   * A calculated HETP far from the rule of thumb is not cut, but it gives a warning.
   */
  @Test
  public void testLargeHetpIsReportedWithWarning() {
    PackingHydraulicsCalculator calc = rateHydrocarbons("Pall-Ring-50", 1.0);
    calc.setLiquidDiffusivity(1.0e-12);
    calc.calculate();
    assertTrue(calc.getHETP() > 2.0 * calc.getRuleOfThumbHETP(), "HETP " + calc.getHETP());
    assertEquals(1, calc.getWarnings().size());
    assertTrue(calc.getWarnings().get(0).contains("rule of thumb"));
  }

  /**
   * Pressure drop against the Robbins implementation in the Python library fluids 1.x, which reproduces the example in
   * Perry's handbook, and against the flooding pressure drop of Kister and Gill.
   */
  @Test
  public void testPressureDropAgainstPublishedMethods() {
    // Perry example: air and water, 2.03 and 12.2 kg/(m2.s), packing factor 24 1/ft, 309.83 Pa/m
    PackingHydraulicsCalculator perry = new PackingHydraulicsCalculator();
    perry.setPackingFactor(24.0 * 3.28084);
    double area = Math.PI / 4.0;
    perry.setColumnDiameter(1.0);
    perry.setPackedHeight(2.0);
    perry.setVaporMassFlow(2.03 * area);
    perry.setLiquidMassFlow(12.2 * area);
    perry.setVaporDensity(1.1853);
    perry.setLiquidDensity(1000.0);
    perry.setLiquidViscosity(0.001);
    perry.calculate();
    assertEquals(619.66, perry.getTotalPressureDrop(), 0.5);

    String[] packings = {"Pall-Ring-50", "Pall-Ring-25"};
    for (String packing : packings) {
      double loadAtFlooding = 100.0 / rateHydrocarbons(packing, 1.0).getPercentFlood();
      assertEquals(130.0, rateHydrocarbons(packing, 0.4 * loadAtFlooding).getPressureDropPerMeter(), 2.0);
      assertEquals(488.0, rateHydrocarbons(packing, 0.7 * loadAtFlooding).getPressureDropPerMeter(), 5.0);
    }
    double loadAtFlooding = 100.0 / rateHydrocarbons("Pall-Ring-50", 1.0).getPercentFlood();
    PackingHydraulicsCalculator flooding = rateHydrocarbons("Pall-Ring-50", 0.9999 * loadAtFlooding);
    assertEquals(802.0, flooding.getPressureDropPerMeter(), 5.0);
    assertTrue(flooding.getWarnings().get(0).contains("Kister and Gill"));
    PackingHydraulicsCalculator flooded = rateHydrocarbons("Pall-Ring-50", 1.5 * loadAtFlooding);
    assertEquals(802.0, flooded.getPressureDropPerMeter(), 5.0);
    assertTrue(flooded.getWarnings().get(0).contains("flooded"));
  }

  /**
   * Without a vapor flow the calculator falls back to the rule of thumb with a warning, and no old result stays.
   */
  @Test
  public void testMissingFlowClearsOldResults() {
    PackingHydraulicsCalculator calc = rateHydrocarbons("Pall-Ring-50", 1.0);
    calc.setVaporMassFlow(0.0);
    calc.calculate();
    assertEquals(0.0, calc.getKGa(), 0.0);
    assertEquals(0.0, calc.getHtuOG(), 0.0);
    assertEquals(0.0, calc.getPercentFlood(), 0.0);
    assertEquals(0.0, calc.getPressureDropPerMeter(), 0.0);
    assertTrue(Double.isNaN(calc.getMassTransferHETP()));
    assertEquals(calc.getRuleOfThumbHETP(), calc.getHETP(), 0.0);
    assertEquals("rule of thumb", calc.getHetpBasis());
    assertEquals(1, calc.getWarnings().size());
  }

  /**
   * Rate a 1.2 m packed bed with cyclohexane and n-heptane at 1.65 bara and total reflux.
   *
   * @param packing packing name
   * @param load multiplier on the vapor and liquid mass velocity
   * @return calculated packing hydraulics
   */
  private static PackingHydraulicsCalculator rateHydrocarbons(String packing, double load) {
    double area = Math.PI / 4.0 * 1.2 * 1.2;
    PackingHydraulicsCalculator calc = new PackingHydraulicsCalculator();
    calc.setPackingPreset(packing);
    calc.setColumnDiameter(1.2);
    calc.setPackedHeight(6.0);
    calc.setVaporMassFlow(3.45 * load * area);
    calc.setLiquidMassFlow(3.10 * load * area);
    calc.setVaporDensity(4.6);
    calc.setLiquidDensity(660.0);
    calc.setVaporViscosity(8.5e-6);
    calc.setLiquidViscosity(2.4e-4);
    calc.setSurfaceTension(0.0145);
    calc.setVaporDiffusivity(3.2e-6);
    calc.setLiquidDiffusivity(6.0e-9);
    calc.calculate();
    return calc;
  }
}
