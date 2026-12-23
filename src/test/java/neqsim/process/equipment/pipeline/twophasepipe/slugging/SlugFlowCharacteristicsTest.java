package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.validation.MohmmedSlugFlowBenchmark;
import neqsim.process.equipment.pipeline.twophasepipe.validation.MohmmedSlugFlowBenchmark.ComparisonRow;
import neqsim.process.equipment.pipeline.twophasepipe.validation.MohmmedSlugFlowBenchmark.Point;

/**
 * Checks the hydrodynamic slug-flow estimates against hand values and the public Mohmmed et al. (2018) measurements.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SlugFlowCharacteristicsTest {
  private static final String MOHMMED_RESOURCE = "neqsim/process/equipment/pipeline/twophasepipe/validation/"
      + "mohmmed_2018_slug_measurements.csv";

  /** Hand calculation for a horizontal 0.1 m pipe below the critical Froude number. */
  @Test
  void matchesHandCalculationInAHorizontalPipe() {
    SlugFlowCharacteristics slug = SlugFlowCharacteristics.estimate(1.0, 1.0, 0.1, 0.0);
    double scale = Math.sqrt(9.80665 * 0.1);
    assertEquals(2.0, slug.getMixtureVelocity(), 1.0e-12);
    assertEquals(1.05, slug.getDistributionParameter(), 1.0e-12);
    assertEquals(0.54 * scale, slug.getDriftVelocity(), 1.0e-12);
    assertEquals(1.05 * 2.0 + 0.54 * scale, slug.getTranslationalVelocity(), 1.0e-12);
    double body = 1.0 / (1.0 + Math.pow(2.0 / 8.66, 1.39));
    assertEquals(body, slug.getSlugBodyHoldup(), 1.0e-12);
    double translational = slug.getTranslationalVelocity();
    assertEquals((translational * body + 2.0 * (1.0 - body) - 1.0) / translational, slug.getMeanLiquidHoldup(),
        1.0e-12);
    double frequency = 0.0226 * Math.pow(1.0 / (9.80665 * 0.1) * (19.75 / 2.0 + 2.0), 1.2);
    assertEquals(frequency, slug.getSlugFrequency(), 1.0e-12);
    assertEquals(1.0 / frequency, slug.getSlugPeriod(), 1.0e-12);
    assertEquals(translational / frequency, slug.getSlugUnitLength(), 1.0e-12);
  }

  /** A vertical pipe uses the Taylor-bubble drift and the high distribution parameter. */
  @Test
  void usesTaylorBubbleDriftInAVerticalPipe() {
    SlugFlowCharacteristics slug = SlugFlowCharacteristics.estimate(0.5, 0.5, 0.05, 0.5 * Math.PI);
    assertEquals(1.2, slug.getDistributionParameter(), 1.0e-12);
    assertEquals(0.35 * Math.sqrt(9.80665 * 0.05), slug.getDriftVelocity(), 1.0e-9);
  }

  /** Above the critical Froude number the horizontal drift vanishes and C0 is 1.2. */
  @Test
  void dropsTheHorizontalDriftAtHighFroudeNumber() {
    SlugFlowCharacteristics slug = SlugFlowCharacteristics.estimate(4.0, 2.0, 0.05, 0.0);
    assertEquals(1.2, slug.getDistributionParameter(), 1.0e-12);
    assertEquals(0.0, slug.getDriftVelocity(), 1.0e-12);
    assertEquals(7.2, slug.getTranslationalVelocity(), 1.0e-12);
  }

  /**
   * An upward slope raises the slug frequency. On a down slope a slow flow lets the bubble drift up the slope against
   * the flow, while a faster flow turns it so that it travels with the flow, as on a level pipe.
   */
  @Test
  void respondsToInclination() {
    SlugFlowCharacteristics level = SlugFlowCharacteristics.estimate(1.0, 0.5, 0.1, 0.0);
    SlugFlowCharacteristics upward = SlugFlowCharacteristics.estimate(1.0, 0.5, 0.1, Math.toRadians(5.0));
    SlugFlowCharacteristics downward = SlugFlowCharacteristics.estimate(1.0, 0.5, 0.1, Math.toRadians(-5.0));
    assertTrue(upward.getSlugFrequency() > level.getSlugFrequency());
    assertEquals(level.getSlugFrequency(), downward.getSlugFrequency(), 1.0e-12);
    assertTrue(downward.getDriftVelocity() > 0.0);
    assertEquals(level.getTranslationalVelocity(), downward.getTranslationalVelocity(),
        0.05 * level.getTranslationalVelocity());
    assertEquals(level.getTranslationalVelocity(),
        SlugFlowCharacteristics.estimate(1.0, 0.5, 0.1, -1.0e-9).getTranslationalVelocity(), 1.0e-6);

    SlugFlowCharacteristics slow = SlugFlowCharacteristics.estimate(0.1, 0.1, 0.1, Math.toRadians(-5.0));
    assertTrue(slow.getDriftVelocity() < 0.0);
    assertTrue(slow.getTranslationalVelocity() < 0.0);
    assertTrue(Double.isNaN(slow.getSlugUnitLength()));
  }

  /** Invalid arguments are rejected. */
  @Test
  void rejectsInvalidArguments() {
    assertThrows(IllegalArgumentException.class, () -> SlugFlowCharacteristics.estimate(0.0, 1.0, 0.1, 0.0));
    assertThrows(IllegalArgumentException.class, () -> SlugFlowCharacteristics.estimate(1.0, -1.0, 0.1, 0.0));
    assertThrows(IllegalArgumentException.class, () -> SlugFlowCharacteristics.estimate(1.0, 1.0, Double.NaN, 0.0));
    assertThrows(IllegalArgumentException.class, () -> SlugFlowCharacteristics.estimate(1.0, 1.0, 0.1, 2.0));
  }

  /**
   * Translational velocity and frequency meet the fixed tolerances of the public Mohmmed et al. (2018) benchmark for
   * most points. Measured 2026-12-23: velocity 14 of 15 within 20 % (mean absolute error 0.114), frequency 27 of 30
   * within 30 % (mean absolute error 0.196). The slug lengths of that short test section are not predicted.
   *
   * @throws IOException if the measurement file cannot be read
   */
  @Test
  void reproducesMohmmedTranslationalVelocityAndFrequency() throws IOException {
    List<Point> points;
    try (InputStream stream = getClass().getClassLoader().getResourceAsStream(MOHMMED_RESOURCE);
        Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
      points = MohmmedSlugFlowBenchmark.readCsv(reader);
    }
    Map<String, Double> predictions = new HashMap<String, Double>();
    for (Point point : points) {
      SlugFlowCharacteristics slug = SlugFlowCharacteristics.estimate(point.superficialGasVelocity,
          point.superficialLiquidVelocity, point.diameter, 0.0);
      if ("translation_velocity".equals(point.quantity)) {
        predictions.put(point.id, slug.getTranslationalVelocity());
      } else if ("frequency".equals(point.quantity)) {
        predictions.put(point.id, slug.getSlugFrequency());
      }
    }
    int velocityCount = 0;
    int velocityPassed = 0;
    double velocityError = 0.0;
    int frequencyCount = 0;
    int frequencyPassed = 0;
    double frequencyError = 0.0;
    for (ComparisonRow row : MohmmedSlugFlowBenchmark.compare(points, predictions)) {
      if ("translation_velocity".equals(row.point.quantity)) {
        velocityCount++;
        velocityPassed += row.withinEngineeringTolerance ? 1 : 0;
        velocityError += row.absoluteRelativeError;
      } else if ("frequency".equals(row.point.quantity)) {
        frequencyCount++;
        frequencyPassed += row.withinEngineeringTolerance ? 1 : 0;
        frequencyError += row.absoluteRelativeError;
      }
    }
    assertEquals(15, velocityCount);
    assertEquals(30, frequencyCount);
    assertTrue(velocityPassed >= 14, "translational velocities within 20 %: " + velocityPassed);
    assertTrue(velocityError / velocityCount < 0.13, "velocity mean absolute error " + velocityError / velocityCount);
    assertTrue(frequencyPassed >= 27, "frequencies within 30 %: " + frequencyPassed);
    assertTrue(frequencyError / frequencyCount < 0.22,
        "frequency mean absolute error " + frequencyError / frequencyCount);
  }
}
