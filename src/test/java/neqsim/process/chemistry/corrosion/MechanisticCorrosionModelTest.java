package neqsim.process.chemistry.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.corrosion.NorsokM506CorrosionRate;

/**
 * Tests the units, the choice of baseline correlation and the input checks of {@link MechanisticCorrosionModel}.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MechanisticCorrosionModelTest {

  /**
   * Creates an ordinary CO2 case inside the NORSOK M-506 Rev. 2 range: 60 C, 80 bara, 2 mol% CO2 and 3 m/s in a 0.25 m
   * pipe.
   *
   * @param pH in-situ pH, or -1 when it is unknown
   * @param bicarbonateMgL bicarbonate concentration [mg/L]
   * @return configured model, not evaluated
   */
  private static MechanisticCorrosionModel ordinaryCase(double pH, double bicarbonateMgL) {
    return new MechanisticCorrosionModel().setTemperatureCelsius(60.0).setTotalPressureBara(80.0)
        .setGasComposition(0.02, 0.0).setWaterChemistry(pH, bicarbonateMgL, 0.5).setFlow(3.0, 0.25, 1000.0, 1.0e-3);
  }

  /**
   * Hand calculation of NORSOK M-506 Rev. 2 for this case: Kt 10.695, CO2 fugacity 1.31 bar, pH factor 0.672 and wall
   * shear stress 13.8 Pa give 8.08 mm/yr. Diffusion of CO2 is much faster and must not reduce the rate noticeably.
   */
  @Test
  void ordinaryCaseAgreesWithNorsokRev2() {
    MechanisticCorrosionModel model = ordinaryCase(5.0, 100.0).evaluate();

    assertEquals(13.8, model.getWallShearStressPa(), 0.1);
    assertEquals(8.08, model.getKineticRateMmYr(), 0.05);
    assertEquals(8.08, model.getMixedControlRateMmYr(), 0.03 * 8.08);
    assertEquals(MechanisticCorrosionModel.NORSOK_REV2_RATE_MODEL, model.getRateModel());
    assertTrue(model.getWarnings().isEmpty());
    assertEquals(2, model.getStandardsApplied().size());
  }

  /**
   * One mol/(m2 s) of iron is 55.845e-3 kg / 7874 kg/m3 of metal per second, or about 223 800 mm/yr. The CO2 flux is
   * rebuilt here from the reported Sherwood and Schmidt numbers.
   */
  @Test
  void diffusionLimitConvertsMolarFluxToWallLoss() {
    MechanisticCorrosionModel model = ordinaryCase(5.0, 100.0).evaluate();

    double diffusivityM2S = 1.0e-3 / (1000.0 * model.getSchmidtNumber());
    double massTransferCoefficientMS = model.getSherwoodNumber() * diffusivityM2S / 0.25;
    double dissolvedCO2MolM3 = 0.02 * 80.0 / 29.4 * 1000.0;
    double expected = massTransferCoefficientMS * dissolvedCO2MolM3 * 223800.0;
    assertEquals(expected, model.getMassTransferLimitedRateMmYr(), 1.0e-3 * expected);
  }

  /** The Rev. 2 rate depends on bicarbonate only through the pH, so a fixed pH gives a fixed rate. */
  @Test
  void bicarbonateDoesNotChangeTheRateAtFixedPH() {
    double reference = ordinaryCase(5.0, 0.0).evaluate().getMixedControlRateMmYr();
    for (double bicarbonate : new double[] {50.0, 100.0, 500.0, 2000.0}) {
      assertEquals(reference, ordinaryCase(5.0, bicarbonate).evaluate().getMixedControlRateMmYr(), 1.0e-12);
    }
  }

  /** Without a pH the legacy screening rate is kept, but the result must say so and must not claim NORSOK M-506. */
  @Test
  void missingPHUsesLegacyRateWithWarning() {
    MechanisticCorrosionModel model = ordinaryCase(-1.0, 100.0).evaluate();

    assertEquals(NorsokM506CorrosionRate.LEGACY_RATE_MODEL, model.getRateModel());
    assertSingleWarning(model, "No in-situ pH");
    assertTrue(model.getKineticRateMmYr() > 0.0);
  }

  /** An input outside the Rev. 2 range is evaluated at the nearest limit, with a warning that names the input. */
  @Test
  void inputsOutsideNorsokRangeAreLimitedWithWarning() {
    assertSingleWarning(ordinaryCase(5.0, 100.0).setGasComposition(0.30, 0.0).evaluate(), "CO2 fugacity");
    assertSingleWarning(ordinaryCase(5.0, 100.0).setGasComposition(0.0005, 0.0).evaluate(), "CO2 fugacity");
    assertSingleWarning(ordinaryCase(5.0, 100.0).setTemperatureCelsius(160.0).evaluate(), "temperature");
    assertSingleWarning(ordinaryCase(5.0, 100.0).setFlow(0.1, 0.25, 1000.0, 1.0e-3).evaluate(), "wall shear stress");

    MechanisticCorrosionModel alkaline = ordinaryCase(7.0, 100.0).evaluate();
    assertSingleWarning(alkaline, "in-situ pH");
    assertEquals(ordinaryCase(6.5, 100.0).evaluate().getKineticRateMmYr(), alkaline.getKineticRateMmYr(), 1.0e-12);
  }

  /** The rate must not jump where the CO2 fugacity leaves the range of the correlation, near 15.3 mol% CO2 here. */
  @Test
  void rateIsContinuousAtTheFugacityLimit() {
    double previous = ordinaryCase(5.0, 100.0).setGasComposition(0.14, 0.0).evaluate().getMixedControlRateMmYr();
    for (double co2 = 0.141; co2 < 0.17; co2 += 0.001) {
      double rate = ordinaryCase(5.0, 100.0).setGasComposition(co2, 0.0).evaluate().getMixedControlRateMmYr();
      assertTrue(rate >= previous, "rate must not fall with more CO2: " + rate + " after " + previous);
      assertEquals(previous, rate, 0.01 * previous);
      previous = rate;
    }
  }

  /** A trace of CO2 gives a rate close to zero, because the diffusion limit is proportional to the CO2 pressure. */
  @Test
  void traceCO2GivesRateCloseToZero() {
    double rate = ordinaryCase(5.0, 100.0).setGasComposition(1.0e-9, 0.0).evaluate().getMixedControlRateMmYr();
    assertTrue(rate > 0.0 && rate < 1.0e-3, "rate for a trace of CO2: " + rate);
  }

  /** In stagnant water diffusion is slow, so the limit governs and the series rate is below both single rates. */
  @Test
  void diffusionGovernsInStagnantWater() {
    MechanisticCorrosionModel model = ordinaryCase(5.0, 100.0).setFlow(0.0, 0.25, 1000.0, 1.0e-3).evaluate();

    assertEquals(3.66, model.getSherwoodNumber(), 1.0e-12);
    assertTrue(model.getMassTransferLimitedRateMmYr() < model.getKineticRateMmYr());
    assertTrue(model.getMixedControlRateMmYr() < model.getMassTransferLimitedRateMmYr());
    assertTrue(model.getMixedControlRateMmYr() > 0.0);
  }

  /** A gas without CO2 gives zero CO2 corrosion and needs no warning about the correlation range. */
  @Test
  void noCO2GivesZeroRateWithoutWarning() {
    MechanisticCorrosionModel model = ordinaryCase(5.0, 100.0).setGasComposition(0.0, 0.0).evaluate();

    assertEquals(0.0, model.getKineticRateMmYr(), 0.0);
    assertEquals(0.0, model.getInhibitedRateMmYr(), 0.0);
    assertTrue(model.getWarnings().isEmpty());
  }

  /** A warning belongs to one evaluation and must disappear when the case is corrected. */
  @Test
  void warningsAreClearedByTheNextEvaluation() {
    MechanisticCorrosionModel model = ordinaryCase(7.0, 100.0).evaluate();
    assertFalse(model.getWarnings().isEmpty());

    model.setWaterChemistry(5.0, 100.0, 0.5).evaluate();
    assertTrue(model.getWarnings().isEmpty());
    assertEquals(MechanisticCorrosionModel.NORSOK_REV2_RATE_MODEL, model.getRateModel());
  }

  /** Input that is not finite or not physical is rejected, and an earlier result is no longer marked as evaluated. */
  @Test
  void invalidInputIsRejected() {
    MechanisticCorrosionModel model = ordinaryCase(5.0, 100.0).evaluate();
    model.setTemperatureCelsius(Double.NaN);
    assertThrows(IllegalArgumentException.class, model::evaluate);
    assertFalse(model.isEvaluated());

    assertRejected(ordinaryCase(5.0, 100.0).setTotalPressureBara(0.0));
    assertRejected(ordinaryCase(5.0, 100.0).setTotalPressureBara(Double.POSITIVE_INFINITY));
    assertRejected(ordinaryCase(5.0, 100.0).setGasComposition(2.0, 0.0));
    assertRejected(ordinaryCase(5.0, 100.0).setGasComposition(-0.1, 0.0));
    assertRejected(ordinaryCase(Double.NaN, 100.0));
    assertRejected(ordinaryCase(5.0, -1.0));
    assertRejected(ordinaryCase(5.0, 100.0).setFlow(3.0, 0.0, 1000.0, 1.0e-3));
    assertRejected(ordinaryCase(5.0, 100.0).setFlow(-1.0, 0.25, 1000.0, 1.0e-3));
    assertRejected(ordinaryCase(5.0, 100.0).setFlow(3.0, 0.25, 1000.0, 0.0));
    assertRejected(ordinaryCase(5.0, 100.0).setInhibitor(null, -1.0));
  }

  /** Runs the worked example of docs/chemistry/mechanistic_corrosion.md and checks the numbers printed there. */
  @Test
  void documentedExampleGivesDocumentedNumbers() {
    MechanisticCorrosionModel model = new MechanisticCorrosionModel().setTemperatureCelsius(60.0)
        .setTotalPressureBara(80.0).setGasComposition(0.05, 0.0).setWaterChemistry(5.5, 250.0, 1.4)
        .setFlow(2.0, 0.15, 1000.0, 1.0e-3).setInhibitor(new LangmuirInhibitorIsotherm(), 50.0).evaluate();

    assertEquals(3.0e5, model.getReynoldsNumber(), 1.0);
    assertEquals(7.23, model.getKineticRateMmYr(), 0.005);
    assertEquals(2948.4, model.getMassTransferLimitedRateMmYr(), 0.5);
    assertEquals(7.21, model.getMixedControlRateMmYr(), 0.005);
    assertEquals(0.14, model.getInhibitorCoverage(), 0.005);
    assertEquals(6.26, model.getInhibitedRateMmYr(), 0.005);
  }

  /**
   * Checks that a result has one warning and does not claim to follow NORSOK M-506.
   *
   * @param model evaluated model
   * @param reason text that the warning must contain
   */
  private static void assertSingleWarning(MechanisticCorrosionModel model, String reason) {
    assertEquals(1, model.getWarnings().size());
    assertTrue(model.getWarnings().get(0).contains(reason), model.getWarnings().get(0));
    assertEquals(1, model.getStandardsApplied().size());
    assertTrue(Double.isFinite(model.getMixedControlRateMmYr()));
  }

  /**
   * Checks that the inputs are rejected.
   *
   * @param model configured model with one invalid input
   */
  private static void assertRejected(MechanisticCorrosionModel model) {
    assertThrows(IllegalArgumentException.class, model::evaluate);
  }
}
