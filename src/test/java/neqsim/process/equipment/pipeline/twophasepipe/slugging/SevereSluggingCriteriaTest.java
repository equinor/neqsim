package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Checks the published severe-slugging screening criteria against hand calculations.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SevereSluggingCriteriaTest {
  private static final double G = SevereSluggingCriteria.GRAVITY;

  /** Boe (1981): U_SL at or above P U_SG / (rho g (alpha l + L)) gives severe slugging. */
  @Test
  void boeCriterionMatchesHandCalculation() {
    double critical = SevereSluggingCriteria.boeCriticalLiquidSuperficialVelocity(1.2e5, 998.0, 0.85, 9.1, 5.1, 0.2);
    assertEquals(1.2e5 * 0.2 / (998.0 * G * (0.85 * 9.1 + 5.1)), critical, 1.0e-12);
    double longer = SevereSluggingCriteria.boeCriticalLiquidSuperficialVelocity(1.2e5, 998.0, 0.85, 9.1, 10.0, 0.2);
    assertTrue(longer < critical, "more upstream gas volume widens the severe-slugging region");
  }

  /** Pots et al. (1987): the group is the Boe critical velocity divided by the liquid velocity. */
  @Test
  void potsNumberMatchesHandCalculation() {
    double boe = SevereSluggingCriteria.boeCriticalLiquidSuperficialVelocity(1.2e5, 998.0, 0.85, 9.1, 5.1, 0.2);
    double pots = SevereSluggingCriteria.potsNumber(1.2e5, 998.0, 0.85, 9.1, 5.1, 0.2, 0.25);
    assertEquals(boe / 0.25, pots, 1.0e-12);
    double gasRate = 0.2 * 5.0e-4 * 1.2e5 * 0.028965 / (8.314462618 * 293.15);
    double liquidRate = 0.25 * 5.0e-4 * 998.0;
    assertEquals(pots,
        SevereSluggingCriteria.potsNumberFromMassRates(gasRate, liquidRate, 1.0, 293.15, 0.028965, 0.85, 9.1, 5.1),
        1.0e-6 * pots);
    assertEquals(3.0 / (0.25 * pots), SevereSluggingCriteria.potsCyclePeriodEstimate(3.0, 0.25, pots), 1.0e-12);
  }

  /** Taitel (1986) with the buffer form of Taitel et al. (1990). */
  @Test
  void taitelCriterionMatchesHandCalculation() {
    double ratio = SevereSluggingCriteria.taitelStableSeparatorPressureRatio(998.0, 0.85, 9.1, 5.1, 0.89, 3.0, 0.7,
        101325.0);
    assertEquals(0.7 * 998.0 * G * ((0.85 * 9.1 + 5.1) / 0.89 - 3.0) / 101325.0, ratio, 1.0e-12);
    assertTrue(SevereSluggingCriteria.taitelStableSeparatorPressureRatio(998.0, 0.85, 9.1, 10.0, 0.89, 3.0, 0.7,
        101325.0) > ratio);
    double holdup = SevereSluggingCriteria.taitelRiserLiquidHoldup(0.2, 0.2, 101325.0, 101325.0, 998.0, 3.0, 0.0254);
    assertTrue(holdup > 0.5 && holdup < 0.9, "riser holdup " + holdup);
  }

  /** Jansen et al. (1996): a choke lowers the separator pressure needed for stability; gas lift lowers the holdup. */
  @Test
  void jansenCriteriaFollowTheirTrends() {
    double open = SevereSluggingCriteria.jansenChokeStableSeparatorPressureRatio(998.0, 0.85, 9.1, 10.0, 0.75, 3.0, 0.7,
        0.0, 0.2, 101325.0);
    assertEquals(
        SevereSluggingCriteria.taitelStableSeparatorPressureRatio(998.0, 0.85, 9.1, 10.0, 0.75, 3.0, 0.7, 101325.0),
        open, 1.0e-12);
    double choked = SevereSluggingCriteria.jansenChokeStableSeparatorPressureRatio(998.0, 0.85, 9.1, 10.0, 0.75, 3.0,
        0.7, 120000.0, 0.2, 101325.0);
    assertTrue(choked < open);
    double noLift = SevereSluggingCriteria.jansenGasLiftRiserLiquidHoldup(0.0, 0.1, 0.2, 0.0254);
    double lift = SevereSluggingCriteria.jansenGasLiftRiserLiquidHoldup(0.091, 0.1, 0.2, 0.0254);
    assertEquals(1.0 - 0.1 / (1.2 * 0.3 + 0.35 * Math.sqrt(G * 0.0254)), noLift, 1.0e-12);
    assertTrue(lift < noLift);
  }

  /** Invalid arguments are rejected. */
  @Test
  void rejectsInvalidArguments() {
    assertThrows(IllegalArgumentException.class,
        () -> SevereSluggingCriteria.boeCriticalLiquidSuperficialVelocity(-1.0, 998.0, 0.85, 9.1, 5.1, 0.2));
    assertThrows(IllegalArgumentException.class, () -> SevereSluggingCriteria.potsCyclePeriodEstimate(3.0, 0.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> SevereSluggingCriteria.taitelStableSeparatorPressureRatio(998.0,
        0.85, 9.1, 5.1, 0.89, 3.0, 1.5, 101325.0));
    assertThrows(IllegalArgumentException.class,
        () -> SevereSluggingCriteria.jansenGasLiftRiserLiquidHoldup(0.1, 0.1, 0.2, 0.0));
  }
}
