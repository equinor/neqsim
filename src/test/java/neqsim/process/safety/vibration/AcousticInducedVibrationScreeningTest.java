package neqsim.process.safety.vibration;

import neqsim.process.mechanicaldesign.designstandards.VibrationAssessment;
import neqsim.process.mechanicaldesign.manifold.ManifoldMechanicalDesignCalculator;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AcousticInducedVibrationScreening}.
 *
 * @author ESOL
 * @version 1.0
 */
class AcousticInducedVibrationScreeningTest {

  @Test
  void lowLikelihoodForBenignLetdown() {
    // Small flow, small pressure drop, thick small-bore pipe -> low PWL, low risk.
    AcousticInducedVibrationResult r = AcousticInducedVibrationScreening.screen("Benign", 0.5, 10.0, 8.0, 300.0, 20.0,
        0.114, 0.0057);
    assertEquals(PipingFivLikelihood.LOW, r.getLikelihood());
    assertTrue(r.getMarginDb() < 0.0);
  }

  @Test
  void veryHighLikelihoodForSevereLetdown() {
    // Large flow, deep pressure drop, thin large-bore pipe -> high PWL, very high risk.
    AcousticInducedVibrationResult r = AcousticInducedVibrationScreening.screen("Severe", 50.0, 100.0, 5.0, 350.0, 16.0,
        0.6, 0.006);
    assertEquals(PipingFivLikelihood.VERY_HIGH, r.getLikelihood());
    assertTrue(r.getMarginDb() >= 10.0);
  }

  @Test
  void pwlIncreasesWithPressureDrop() {
    AcousticInducedVibrationResult low = AcousticInducedVibrationScreening.screen("A", 10.0, 50.0, 45.0, 320.0, 18.0,
        0.3, 0.008);
    AcousticInducedVibrationResult high = AcousticInducedVibrationScreening.screen("B", 10.0, 50.0, 5.0, 320.0, 18.0,
        0.3, 0.008);
    assertTrue(high.getPwlDb() > low.getPwlDb());
  }

  @Test
  void thinnerWallReducesAllowableAndRaisesMargin() {
    AcousticInducedVibrationResult thick = AcousticInducedVibrationScreening.screen("Thick", 20.0, 60.0, 10.0, 330.0,
        17.0, 0.3, 0.012);
    AcousticInducedVibrationResult thin = AcousticInducedVibrationScreening.screen("Thin", 20.0, 60.0, 10.0, 330.0,
        17.0, 0.3, 0.004);
    assertTrue(thin.getAllowablePwlDb() < thick.getAllowablePwlDb());
    assertTrue(thin.getMarginDb() > thick.getMarginDb());
  }

  @Test
  void bandForBoundaries() {
    assertEquals(PipingFivLikelihood.LOW, AcousticInducedVibrationScreening.bandFor(-15.0));
    assertEquals(PipingFivLikelihood.MEDIUM, AcousticInducedVibrationScreening.bandFor(-5.0));
    assertEquals(PipingFivLikelihood.HIGH, AcousticInducedVibrationScreening.bandFor(5.0));
    assertEquals(PipingFivLikelihood.VERY_HIGH, AcousticInducedVibrationScreening.bandFor(15.0));
  }

  @Test
  void invalidInputsRejected() {
    assertThrows(IllegalArgumentException.class,
        () -> AcousticInducedVibrationScreening.screen("X", 0.0, 50.0, 10.0, 300.0, 18.0, 0.3, 0.008));
    assertThrows(IllegalArgumentException.class,
        () -> AcousticInducedVibrationScreening.screen("X", 10.0, 50.0, 60.0, 300.0, 18.0, 0.3, 0.008));
    assertThrows(IllegalArgumentException.class,
        () -> AcousticInducedVibrationScreening.screen("X", 10.0, 50.0, 10.0, 300.0, 18.0, 0.0, 0.008));
  }

  @Test
  void tr1951PwlMatchesHandCalculation() {
    // W = 36000 kg/h = 10 kg/s, P1 = 11 bara, P2 = 2 bara, T1 = 60 C, M = 21.7
    double x = (11.0 - 2.0) / 11.0;
    double expected = 10.0
        * Math.log10(Math.pow(x, 3.6) * Math.pow(36000.0 / 3600.0, 2) * Math.pow((60.0 + 273.0) / 21.7, 1.2)) + 126.1;
    double pwl = AcousticInducedVibrationScreening.pwlTr1951(10.0, 11.0, 2.0, 333.0, 21.7);
    assertEquals(expected, pwl, 1.0e-9);
  }

  @Test
  void tr1951AcceptanceAndAttenuation() {
    // Di = 300 mm, t = 10 mm -> 173.6 - 0.125*30 = 169.85 dB; +5 dB PSV credit
    assertEquals(169.85, AcousticInducedVibrationScreening.acceptanceLevelTr1951(300.0, 10.0, false), 1.0e-9);
    assertEquals(174.85, AcousticInducedVibrationScreening.acceptanceLevelTr1951(300.0, 10.0, true), 1.0e-9);
    assertEquals(0.6, AcousticInducedVibrationScreening.attenuationTr1951(3000.0, 300.0), 1.0e-12);
    assertEquals(63.0103, AcousticInducedVibrationScreening.sumPwlTr1951(60.0, 60.0), 1.0e-3);
  }

  @Test
  void tr1951MaxFlowSitsExactlyOnAcceptanceLevel() {
    double wMax = AcousticInducedVibrationScreening.maxMassFlowTr1951(11.0, 2.0, 333.0, 21.7, 300.0, 10.0, false, 0.0,
        0.0);
    double pwl = AcousticInducedVibrationScreening.pwlTr1951(wMax, 11.0, 2.0, 333.0, 21.7);
    assertEquals(AcousticInducedVibrationScreening.acceptanceLevelTr1951(300.0, 10.0, false), pwl, 1.0e-9);
    AcousticInducedVibrationResult r = AcousticInducedVibrationScreening.screenTr1951("max", wMax, 11.0, 2.0, 333.0,
        21.7, 0.3, 0.010, false, 0.0);
    assertEquals(0.0, r.getMarginDb(), 1.0e-9);
  }

  /**
   * Relief valve and recycle valve in worked example D of the Energy Institute guideline (2nd edition, 2008): 53482
   * kg/h, 410 K, molecular weight 21.75. The published levels are 164.7 and 159.4 dB.
   */
  @Test
  void allMethodsGiveTheLevelsOfTheEnergyInstituteExample() {
    double[][] valves = {{99.0, 1.0, 164.7}, {88.0, 26.0, 159.4}};
    for (double[] valve : valves) {
      assertEquals(valve[2],
          AcousticInducedVibrationScreening.screen("EI", 14.86, valve[0], valve[1], 410.0, 21.75, 0.3, 0.01).getPwlDb(),
          0.1);
      assertEquals(valve[2], AcousticInducedVibrationScreening.pwlTr1951(14.86, valve[0], valve[1], 410.0, 21.75), 0.1);
      assertEquals(valve[2], VibrationAssessment.acousticPowerLevel(14.86, valve[0], valve[1], 410.0, 21.75), 0.1);
      ManifoldMechanicalDesignCalculator manifold = new ManifoldMechanicalDesignCalculator();
      manifold.setMassFlowRate(14.86);
      double power = manifold.calculateAcousticPowerLevel(valve[0], valve[1], 410.0 - 273.15, 21.75);
      assertEquals(valve[2], 10.0 * Math.log10(power / 1.0e-12), 0.1);
    }
  }

  @Test
  void theOtherScreeningUsesTheSameAcceptanceLevel() {
    // 320 mm outside, 10 mm wall: inside 300 mm, 173.6 - 0.125 * 30 = 169.85 dB
    assertEquals(169.85, VibrationAssessment.aivScreeningLimit(320.0, 10.0), 1.0e-9);
    assertEquals(0.0, VibrationAssessment.acousticPowerLevel(10.0, 20.0, 20.0, 300.0, 18.0), 0.0);
  }

  @Test
  void jsonExport() {
    AcousticInducedVibrationResult r = AcousticInducedVibrationScreening.screen("Severe", 50.0, 100.0, 5.0, 350.0, 16.0,
        0.6, 0.006);
    String json = r.toJson();
    assertTrue(json.contains("\"pwlDb\""));
    assertTrue(json.contains("\"likelihood\""));
  }
}
