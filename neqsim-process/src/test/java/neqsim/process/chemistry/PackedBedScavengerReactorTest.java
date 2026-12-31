package neqsim.process.chemistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.chemistry.scavenger.PackedBedScavengerReactor;

/**
 * Tests of the capacity, the breakthrough time and the input checks of {@link PackedBedScavengerReactor}. The invented
 * bed is 1.5 m x 4 m with 5 mol/kg, 1100 kg/m3, k = 0.2 1/s, 1 mol/m3 H2S and 0.05 m3/s.
 */
class PackedBedScavengerReactorTest {
  private static final double DAY = 86400.0;
  private static final double KG_PER_MOL_H2S = 0.03408;
  private static final double BED_VOLUME = Math.PI / 4.0 * 1.5 * 1.5 * 4.0;
  private static final double FEED_MOL_PER_S = 0.05;

  /** Builds the bed of the tests without calculating it. */
  private static PackedBedScavengerReactor bed(double ratio, double voidage, double days) {
    return new PackedBedScavengerReactor().setGeometry(1.5, 4.0, voidage).setMedia(5.0, 1100.0, ratio)
        .setRateConstant(0.2).setFeed(1.0, 0.05).setDiscretisation(200, 0).setSimulationTime(days * DAY, 0.05);
  }

  /** The used bed has taken volume x bulk density x loading x ratio. The voidage must not matter. */
  @ParameterizedTest
  @CsvSource({"1.0, 0.4", "1.0, 0.2", "0.6, 0.4", "0.6, 0.2", "0.3, 0.4"})
  void usedBedHasTakenItsCapacity(double ratio, double voidage) {
    double capacityKg = BED_VOLUME * 1100.0 * 5.0 * ratio * KG_PER_MOL_H2S;
    PackedBedScavengerReactor bed = bed(ratio, voidage, 90.0).evaluate();

    assertEquals(capacityKg, bed.getBedCapacityH2sKg(), 1e-9 * capacityKg);
    assertEquals(capacityKg, bed.getTotalH2sRemovedKg(), 1e-6 * capacityKg);
    assertEquals(1.0, bed.getFinalBedUtilisation(), 1e-6);
    assertEquals(capacityKg / KG_PER_MOL_H2S / FEED_MOL_PER_S, bed.getTimeToUseWholeBedS(), 1.0);
    assertTrue(bed.getBreakthroughTimeS() < bed.getTimeToUseWholeBedS());
  }

  /** Breakthrough times calculated by hand from the Bohart-Adams equation: 6.66 days for ratio 1.0. */
  @Test
  void lowerRatioGivesEarlierBreakthrough() {
    double fullRatio = bed(1.0, 0.4, 90.0).evaluate().getBreakthroughTimeS() / DAY;
    double lowRatio = bed(0.6, 0.4, 90.0).evaluate().getBreakthroughTimeS() / DAY;

    assertEquals(6.66, fullRatio, 0.01);
    assertEquals(0.6 * fullRatio, lowRatio, 1e-9);
  }

  /**
   * An independent finite-difference integration of the two balance equations gives the same outlet curve and removal.
   */
  @Test
  void agreesWithNumericalIntegrationOfTheBalances() {
    int cells = 400;
    int steps = 20000;
    double timeStep = 10.0 * DAY / steps;
    double voidTimePerCell = BED_VOLUME * 0.4 / 0.05 / cells;
    double capacityPerCell = BED_VOLUME * 1100.0 * 5.0 / cells;
    double[] left = new double[cells];
    java.util.Arrays.fill(left, 1.0);
    double removedMol = 0.0;
    PackedBedScavengerReactor bed = bed(1.0, 0.4, 10.0).setDiscretisation(1, 10).evaluate();
    for (int step = 1; step <= steps; step++) {
      double concentration = 1.0;
      for (int cell = 0; cell < cells; cell++) {
        double outlet = concentration * Math.exp(-0.2 * left[cell] * voidTimePerCell);
        double taken = 0.05 * (concentration - outlet) * timeStep;
        left[cell] -= taken / capacityPerCell;
        removedMol += taken;
        concentration = outlet;
      }
      if (step % (steps / 10) == 0) {
        int point = step / (steps / 10) - 1;
        assertEquals(concentration, bed.getOutletConcentrationProfile().get(point), 0.003);
        assertEquals(removedMol / (capacityPerCell * cells), bed.getBedUtilisationProfile().get(point), 0.002);
      }
    }
  }

  /** Before breakthrough almost all the H2S that is fed stays in the bed. */
  @Test
  void massBalanceClosesBeforeBreakthrough() {
    PackedBedScavengerReactor bed = bed(1.0, 0.4, 2.0).evaluate();
    double fedKg = FEED_MOL_PER_S * 2.0 * DAY * KG_PER_MOL_H2S;

    assertEquals(fedKg, bed.getTotalH2sRemovedKg(), 1e-3 * fedKg);
    assertTrue(bed.getTotalH2sRemovedKg() <= fedKg);
    assertFalse(bed.isBreakthroughReached());
    assertTrue(Double.isInfinite(bed.getBreakthroughTimeS()));
    assertTrue(Double.isNaN(bed.getH2sRemovedAtBreakthroughKg()));
    assertTrue(Double.isNaN(bed.getBedUtilisationAtBreakthrough()));
    assertTrue(bed.toJson().contains("\"bedUtilisationAtBreakthrough\": null"));
  }

  /** Values at breakthrough are those of a run that stops there, and do not depend on the simulated time. */
  @Test
  void reportsUseOfBedAtBreakthrough() {
    PackedBedScavengerReactor longRun = bed(1.0, 0.4, 90.0).evaluate();
    double breakthroughDays = longRun.getBreakthroughTimeS() / DAY;
    PackedBedScavengerReactor shortRun = bed(1.0, 0.4, breakthroughDays * (1.0 + 1e-12)).evaluate();

    assertTrue(longRun.isBreakthroughReached());
    assertEquals(shortRun.getTotalH2sRemovedKg(), longRun.getH2sRemovedAtBreakthroughKg(), 1e-6);
    assertEquals(shortRun.getFinalBedUtilisation(), longRun.getBedUtilisationAtBreakthrough(), 1e-9);
    List<Double> outlet = shortRun.getOutletConcentrationProfile();
    assertEquals(0.05, outlet.get(outlet.size() - 1), 1e-9);
  }

  /** The example in docs/chemistry/packed_bed_scavenger.md. The number of points must not change the answer. */
  @ParameterizedTest
  @CsvSource({"50, 0, 200", "50, 200, 200", "5, 10, 10", "50, 20000, 20000"})
  void documentationExample(int cells, int timeSteps, int points) {
    PackedBedScavengerReactor bed = new PackedBedScavengerReactor().setGeometry(0.5, 2.0, 0.4)
        .setMedia(5.0, 1100.0, 1.0).setRateConstant(8.0).setFeed(2.0, 0.005).setDiscretisation(cells, timeSteps)
        .setSimulationTime(60.0 * DAY, 0.05).evaluate();

    assertEquals(points, bed.getTimeSeriesS().size());
    assertEquals(2.47, bed.getBreakthroughTimeS() / DAY, 0.005);
    assertEquals(72.73, bed.getH2sRemovedAtBreakthroughKg(), 0.01);
    assertEquals(73.6, bed.getBedCapacityH2sKg(), 0.05);
    assertEquals(0.99, bed.getBedUtilisationAtBreakthrough(), 0.005);
    assertTrue(bed.getWarnings().isEmpty());
  }

  /** Very long and very short beds must not overflow or lose the answer. */
  @Test
  void extremeBedsStayFinite() {
    PackedBedScavengerReactor sharpFront = bed(1.0, 0.4, 90.0).setRateConstant(1.0e4).evaluate();
    assertEquals(sharpFront.getTimeToUseWholeBedS(), sharpFront.getBreakthroughTimeS(), 100.0);
    assertEquals(1.0, sharpFront.getFinalBedUtilisation(), 1e-12);
    for (double value : sharpFront.getOutletConcentrationProfile()) {
      assertTrue(value >= 0.0 && value <= 1.0);
    }

    PackedBedScavengerReactor tooShort = bed(1.0, 0.4, 90.0).setRateConstant(1.0e-4).evaluate();
    assertEquals(0.0, tooShort.getBreakthroughTimeS());
    assertEquals(0.0, tooShort.getH2sRemovedAtBreakthroughKg());
    assertEquals(1, tooShort.getWarnings().size());
    assertTrue(tooShort.getTotalH2sRemovedKg() > 0.0);
  }

  /** Impossible input is refused with the name of the input, not turned into a bed life. */
  @Test
  void refusesImpossibleInput() {
    assertRefused("Bed diameter", bed(1.0, 0.4, 90.0).setGeometry(0.0, 4.0, 0.4));
    assertRefused("Bed height", bed(1.0, 0.4, 90.0).setGeometry(1.5, -4.0, 0.4));
    assertRefused("Bed voidage", bed(1.0, 40.0, 90.0));
    assertRefused("Bed voidage", bed(1.0, 0.0, 90.0));
    assertRefused("Scavenger loading", bed(1.0, 0.4, 90.0).setMedia(0.0, 1100.0, 1.0));
    assertRefused("Bulk density", bed(1.0, 0.4, 90.0).setMedia(5.0, -1.0, 1.0));
    assertRefused("Stoichiometric ratio", bed(0.0, 0.4, 90.0));
    assertRefused("Rate constant", bed(1.0, 0.4, 90.0).setRateConstant(Double.NaN));
    assertRefused("Inlet H2S", bed(1.0, 0.4, 90.0).setFeed(-1.0, 0.05));
    assertRefused("Gas flow", bed(1.0, 0.4, 90.0).setFeed(1.0, -0.05));
    assertRefused("Gas flow", bed(1.0, 0.4, 90.0).setFeed(1.0, Double.POSITIVE_INFINITY));
    assertRefused("Simulation time", bed(1.0, 0.4, 0.0));
    assertRefused("Breakthrough fraction", bed(1.0, 0.4, 90.0).setSimulationTime(DAY, 1.0));
  }

  /** Checks that the calculation stops and names the input. */
  private static void assertRefused(String inputName, PackedBedScavengerReactor bed) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, bed::evaluate);
    assertTrue(error.getMessage().startsWith(inputName), error.getMessage());
    assertFalse(bed.isEvaluated());
  }
}
