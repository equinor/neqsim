package neqsim.process.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Characteristic;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Result;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Verdict;

/**
 * Tests for {@link ValveCapacityReserveAssessment}.
 *
 * @author ESOL
 */
class ValveCapacityReserveAssessmentTest {

  @Test
  void liquidEquationReproducesVendorSizingSheet() {
    // Fisher ED NPS 1 sizing sheet: Cv 4.428, dP 2.0 bar, SG 1.01 -> 5.39 m3/h
    double q = ValveCapacityReserveAssessment.liquidFlowM3h(4.428, 2.0, 1.01);
    assertEquals(5.39, q, 0.02);
    assertEquals(4.428, ValveCapacityReserveAssessment.impliedCv(q, 2.0, 1.01), 1e-9);
  }

  @Test
  void equalPercentageCharacteristicPredictsLargeReserve() {
    double cv57 = ValveCapacityReserveAssessment.characteristicCv(17.2, 0.57, Characteristic.EQUAL_PERCENTAGE, 50.0);
    assertEquals(17.2 * Math.pow(50.0, -0.43), cv57, 1e-9);
    assertEquals(17.2,
        ValveCapacityReserveAssessment.characteristicCv(17.2, 1.0, Characteristic.EQUAL_PERCENTAGE, 50.0), 1e-9);
    assertEquals(9.804, ValveCapacityReserveAssessment.characteristicCv(17.2, 0.57, Characteristic.LINEAR, 50.0), 1e-3);
  }

  @Test
  void saturatedValveWithoutReserveIsFlagged() {
    // Heidrun-type case: 4.82 m3/h at 57 percent output, 4.4 m3/h when saturated at 100 percent
    Result r = ValveCapacityReserveAssessment.assess(17.2, 57.0, 4.82, 4.4, 2.5, 0.8, 5.39, 1.014,
        Characteristic.EQUAL_PERCENTAGE, 50.0);
    assertEquals(Verdict.NO_RESERVE, r.getVerdict());
    assertTrue(r.getObservedReserveFactor() < 1.0);
    assertTrue(r.getExpectedReserveFactor() > 4.0);
    assertTrue(r.getFractionOfCvMax() < 0.25);
    assertTrue(r.getImpliedCvSaturated() > 2.5 && r.getImpliedCvSaturated() < 5.0);
  }

  @Test
  void healthyValveShowsAdequateReserve() {
    // Saturated state passes 3x the normal flow at similar dP
    Result r = ValveCapacityReserveAssessment.assess(17.2, 57.0, 4.8, 14.0, 3.5, 0.3, 5.4, 1.0, Characteristic.LINEAR,
        50.0);
    assertEquals(Verdict.ADEQUATE_RESERVE, r.getVerdict());
  }

  @Test
  void twoPhaseCapacityFactorDecreasesWithVoid() {
    double f0 = ValveCapacityReserveAssessment.twoPhaseMassCapacityFactor(0.0, 1014.0, 5.0);
    double f30 = ValveCapacityReserveAssessment.twoPhaseMassCapacityFactor(0.3, 1014.0, 5.0);
    double f90 = ValveCapacityReserveAssessment.twoPhaseMassCapacityFactor(0.9, 1014.0, 5.0);
    assertEquals(1.0, f0, 1e-12);
    assertTrue(f30 < f0 && f90 < f30);
    assertEquals(Math.sqrt(0.7 + 0.3 * 5.0 / 1014.0), f30, 1e-9);
  }

  @Test
  void invalidInputsRejected() {
    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.impliedCv(4.0, 0.0, 1.0));
    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(17.2, 57.0, 4.8, 4.4, 0.1, 0.8, 5.39, 1.0, Characteristic.LINEAR, 50.0));
  }

  /**
   * Undefined reserve ratios must not be classified as adequate.
   */
  @Test
  void undefinedReserveInputsAreRejected() {
    assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(17.2, 57.0, 0.0, 4.4, 2.5, 0.8, 5.39, 1.014, Characteristic.LINEAR, 50.0));
    assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(17.2, 57.0, 4.8, 4.4, 2.5, 0.0, 0.0, 1.014, Characteristic.LINEAR, 50.0));
    assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(17.2, 57.0, 4.8, Double.NaN, 2.5, 0.8, 5.39, 1.014, Characteristic.LINEAR, 50.0));
    assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(0.0, 57.0, 4.8, 4.4, 2.5, 0.8, 5.39, 1.014, Characteristic.LINEAR, 50.0));
    assertThrows(IllegalArgumentException.class, () -> ValveCapacityReserveAssessment
        .assess(17.2, 0.0, 4.8, 4.4, 2.5, 0.8, 5.39, 1.014, Characteristic.LINEAR, 50.0));
  }

  /**
   * A saturated valve with zero flow is a legitimate no-reserve case.
   */
  @Test
  void zeroSaturatedFlowHasNoReserve() {
    Result result = ValveCapacityReserveAssessment.assess(17.2, 57.0, 4.8, 0.0, 2.5, 0.8, 5.39, 1.014,
        Characteristic.LINEAR, 50.0);
    assertEquals(0.0, result.getObservedReserveFactor(), 0.0);
    assertEquals(Verdict.NO_RESERVE, result.getVerdict());
  }

  /**
   * Public screening helpers reject invalid physical inputs instead of returning NaN.
   */
  @Test
  void screeningHelpersRejectInvalidInputs() {
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.liquidFlowM3h(Double.NaN, 2.0, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.impliedCv(-1.0, 2.0, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.characteristicCv(17.2, 0.5, null, 50.0));
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.characteristicCv(17.2, 0.5, Characteristic.EQUAL_PERCENTAGE, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.twoPhaseMassCapacityFactor(0.5, 0.0, 5.0));
    assertThrows(IllegalArgumentException.class,
        () -> ValveCapacityReserveAssessment.twoPhaseMassCapacityFactor(Double.NaN, 1014.0, 5.0));
  }
}
