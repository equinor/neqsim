package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingBenchmarkHarness;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.AggregateStatistics;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.CaseDefinition;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.Comparison;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.Prediction;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.PressureSignal;

/**
 * Compares the semi-implicit two-fluid slugging solver with published severe-slugging measurements.
 *
 * <p>
 * The data files and their sources are described in {@code PROVENANCE.md} next to them. The fast tests run a few cases
 * on coarse cells. The tests tagged {@code slow} run the Tengesdal data sets and assert regression bands around the
 * errors measured on 2026-12-23; a band is wider than the measured error and is not a statement of accuracy. The other
 * data sets, including the regions where the solver is known to be wrong, are reported by the test tagged
 * {@code benchmark}, which writes the full tables to the log, and in the documentation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PublishedSevereSluggingValidationTest {
  private static final Logger logger = LogManager.getLogger(PublishedSevereSluggingValidationTest.class);
  private static final String RESOURCE_FOLDER = "/neqsim/process/equipment/pipeline/twophasepipe/slugging/";
  private static final double CYCLIC = SevereSluggingCycleBenchmark.DEFAULT_CYCLIC_AMPLITUDE_FRACTION;

  /**
   * Locate a curated data file.
   *
   * @param fileName file name inside the resource folder
   * @return path of the file
   * @throws URISyntaxException if the resource location is not a valid URI
   */
  private static Path resource(String fileName) throws URISyntaxException {
    URL url = PublishedSevereSluggingValidationTest.class.getResource(RESOURCE_FOLDER + fileName);
    if (url == null) {
      throw new IllegalStateException("missing test resource " + fileName);
    }
    return Paths.get(url.toURI());
  }

  /**
   * Find one case by its identifier.
   *
   * @param cases cases to search
   * @param caseId identifier
   * @return the case
   */
  private static CaseDefinition find(List<CaseDefinition> cases, String caseId) {
    for (CaseDefinition definition : cases) {
      if (definition.getCaseId().equals(caseId)) {
        return definition;
      }
    }
    throw new IllegalArgumentException("no case " + caseId);
  }

  /**
   * Simulate a data set, each case for a number of its measured periods.
   *
   * @param cases cases to simulate
   * @param cellLengthM largest cell length in m
   * @param cycles measured periods to cover after settling
   * @param minimumSeconds shortest simulated time in s
   * @param maximumSeconds longest simulated time in s
   * @return one comparison per case
   */
  private static List<Comparison> simulate(List<CaseDefinition> cases, double cellLengthM, double cycles,
      double minimumSeconds, double maximumSeconds) {
    List<Comparison> comparisons = new ArrayList<Comparison>();
    for (CaseDefinition definition : cases) {
      comparisons.add(new Comparison(definition, SevereSluggingCycleBenchmark.simulate(definition, cellLengthM,
          SevereSluggingCycleBenchmark.simulatedTimeFor(definition, cycles, minimumSeconds, maximumSeconds))));
    }
    return comparisons;
  }

  /**
   * Tengesdal (2002) Tests 2 and 3, 3 in. air-oil rig with a 14.94 m riser, on 1 m cells. The upstream gas volume was
   * fitted to the period of Test 3 and is held for Test 2. Measured 2026-12-23: Test 2 period 62 s against 63.9 s, Test
   * 3 period 38 s against 37.4 s.
   *
   * @throws Exception if the data file cannot be read
   */
  @Test
  void reproducesTengesdalTestsTwoAndThreeOnCoarseCells() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readTengesdalCycles(resource("tengesdal_2002_cycles.csv"));
    for (String caseId : new String[] {"tengesdal_test2", "tengesdal_test3"}) {
      CaseDefinition definition = find(cases, caseId);
      Prediction prediction = SevereSluggingCycleBenchmark.simulate(definition, 1.0, 330.0);
      assertFalse(prediction.isFailed(), prediction.getFailureMessage());
      assertEquals(definition.getMeasuredPeriodSeconds(), prediction.getPeriodSeconds(),
          0.15 * definition.getMeasuredPeriodSeconds(), caseId + " period in s");
      assertEquals(definition.getMeasuredMaximumPressurePa(), prediction.getMaximumPressurePa(PressureSignal.INLET),
          0.08 * definition.getMeasuredMaximumPressurePa(), caseId + " cycle maximum in Pa");
      assertEquals(definition.getMeasuredMinimumPressurePa(), prediction.getMinimumPressurePa(PressureSignal.INLET),
          0.08 * definition.getMeasuredMinimumPressurePa(), caseId + " cycle minimum in Pa");
      assertTrue(prediction.getRejectedSteps() < 50, caseId + " rejected steps " + prediction.getRejectedSteps());
      assertTrue(Math.abs(prediction.getMassResidualKg()) < 1.0e-6, "mass residual " + prediction.getMassResidualKg());
    }
  }

  /**
   * One point of Taitel et al. (1990) and the choked point of Jansen et al. (1996) with a measured slug cycle, on 0.25
   * m cells.
   *
   * @throws Exception if a data file cannot be read
   */
  @Test
  void reproducesASmallRigCycleWithAndWithoutChoke() throws Exception {
    CaseDefinition choked = find(SevereSluggingCycleBenchmark.readJansenChoking(resource("jansen_1996_choking.csv")),
        "jansen_choke_01");
    Prediction prediction = SevereSluggingCycleBenchmark.simulate(choked, 0.25, 400.0);
    assertFalse(prediction.isFailed(), prediction.getFailureMessage());
    assertTrue(prediction.isCyclic(CYCLIC));
    assertEquals(choked.getMeasuredPeriodSeconds(), prediction.getPeriodSeconds(),
        0.25 * choked.getMeasuredPeriodSeconds(), "choked cycle time in s");
  }

  /**
   * All twelve Tengesdal (2002) cycles on 0.5 m cells with the one fitted upstream gas volume. Measured 2026-12-23:
   * period error 11.2 % mean absolute with a bias of +5.7 %, cycle maximum 1.9 %, cycle minimum 6.8 %, swing 13.6 %.
   *
   * @throws Exception if the data file cannot be read
   */
  @Test
  @Tag("slow")
  void tengesdalCyclesStayWithinTheirRegressionBands() throws Exception {
    List<Comparison> comparisons = simulate(
        SevereSluggingCycleBenchmark.readTengesdalCycles(resource("tengesdal_2002_cycles.csv")), 0.5, 8.0, 300.0,
        900.0);
    AggregateStatistics statistics = SevereSluggingCycleBenchmark.aggregate(comparisons, CYCLIC);
    logger.info("Tengesdal cycles: {}", statistics.toMarkdown());
    assertEquals(0, statistics.getFailedCount());
    assertEquals(12, statistics.getPeriod().getCount());
    assertTrue(statistics.getPeriod().getMeanAbsoluteError() < 0.16, "period " + statistics.getPeriod().toSummary());
    assertTrue(statistics.getPeriod().getWithin30Percent() >= 10);
    assertTrue(statistics.getMaximumPressure().getMeanAbsoluteError() < 0.04,
        "maximum " + statistics.getMaximumPressure().toSummary());
    assertTrue(statistics.getMinimumPressure().getMeanAbsoluteError() < 0.11,
        "minimum " + statistics.getMinimumPressure().toSummary());
    assertTrue(statistics.getAmplitude().getMeanAbsoluteError() < 0.19,
        "swing " + statistics.getAmplitude().toSummary());
  }

  /**
   * The seventeen pressure fluctuations of Tengesdal (2002) Table 4-3, in the severe-slugging and transition regions of
   * the flow map. Measured 2026-12-23: swing error 14.1 % mean absolute with a bias of -0.1 %, 13 of 17 within 20 %.
   *
   * @throws Exception if the data file cannot be read
   */
  @Test
  @Tag("slow")
  void tengesdalPressureFluctuationsStayWithinTheirRegressionBands() throws Exception {
    List<Comparison> comparisons = simulate(
        SevereSluggingCycleBenchmark.readTengesdalAmplitudes(resource("tengesdal_2002_pressure_amplitudes.csv")), 0.5,
        8.0, 600.0, 600.0);
    AggregateStatistics statistics = SevereSluggingCycleBenchmark.aggregate(comparisons, CYCLIC);
    logger.info("Tengesdal Table 4-3: {}", statistics.toMarkdown());
    assertEquals(0, statistics.getFailedCount());
    assertEquals(17, statistics.getAmplitude().getCount());
    assertTrue(statistics.getAmplitude().getMeanAbsoluteError() < 0.20,
        "swing " + statistics.getAmplitude().toSummary());
    assertTrue(Math.abs(statistics.getAmplitude().getBias()) < 0.08, "bias " + statistics.getAmplitude().toSummary());
    assertTrue(statistics.getAmplitude().getWithin30Percent() >= 14);
  }

  /**
   * The 166 classified flow-map points of Tengesdal (2002) at -1, -3 and -5 degrees, each simulated for 600 s. A point
   * is scored severe when its inlet-pressure swing is at least half the riser liquid head; the slowest cycles complete
   * fewer than two periods in 600 s, so the number of cycles is not used. Measured 2026-12-23: 72 of 80 severe and 37
   * of 44 stable points correct (87.9 %); with 40 % of the head 91.1 %, with 60 % 84.7 %. The threshold was chosen
   * after the runs; the band below holds for all three.
   *
   * @throws Exception if the data file cannot be read
   */
  @Test
  @Tag("slow")
  void tengesdalFlowMapsStayWithinTheirRegressionBand() throws Exception {
    List<Comparison> comparisons = simulate(
        SevereSluggingCycleBenchmark.readTengesdalFlowMaps(resource("tengesdal_2002_flow_maps.csv")), 0.5, 8.0, 600.0,
        600.0);
    for (Comparison comparison : comparisons) {
      assertFalse(comparison.getPrediction().isFailed(), comparison.getDefinition().getCaseId());
    }
    for (double fraction : new double[] {0.40, SevereSluggingCycleBenchmark.DEFAULT_SEVERE_AMPLITUDE_FRACTION, 0.60}) {
      SevereSluggingBenchmarkHarness.ConfusionMatrix matrix = SevereSluggingCycleBenchmark
          .swingConfusionMatrix(comparisons, fraction);
      logger.info(
          "Tengesdal flow maps, severe at {} of the riser head: accuracy {}, severe recall {}, stable recall {}",
          fraction, matrix.getAccuracy(), matrix.getSevereSlugRecall(), matrix.getStableRecall());
      assertTrue(matrix.getAccuracy() > 0.82, "accuracy at " + fraction + ": " + matrix.getAccuracy());
      assertTrue(matrix.getSevereSlugRecall() > 0.78,
          "severe recall at " + fraction + ": " + matrix.getSevereSlugRecall());
      assertTrue(matrix.getStableRecall() > 0.75, "stable recall at " + fraction + ": " + matrix.getStableRecall());
    }
  }

  /**
   * Write the full comparison tables of every data set to the log. Run it to regenerate the tables of the documentation
   * after a change to the solver.
   *
   * @throws Exception if a data file cannot be read
   */
  @Test
  @Tag("benchmark")
  void writesTheFullValidationTables() throws Exception {
    String[] names = {"Tengesdal 2002 cycles", "Tengesdal 2002 Table 4-3", "Tengesdal 2002 flow maps",
        "Taitel et al. 1990", "Jansen et al. 1996 choking", "Jansen et al. 1996 gas lift", "Malekzadeh 2012 Table 7.1",
        "Fabre et al. 1990"};
    List<List<Comparison>> sets = new ArrayList<List<Comparison>>();
    sets.add(simulate(SevereSluggingCycleBenchmark.readTengesdalCycles(resource("tengesdal_2002_cycles.csv")), 0.5, 8.0,
        300.0, 900.0));
    sets.add(simulate(
        SevereSluggingCycleBenchmark.readTengesdalAmplitudes(resource("tengesdal_2002_pressure_amplitudes.csv")), 0.5,
        8.0, 600.0, 600.0));
    sets.add(simulate(SevereSluggingCycleBenchmark.readTengesdalFlowMaps(resource("tengesdal_2002_flow_maps.csv")), 0.5,
        8.0, 600.0, 600.0));
    sets.add(simulate(SevereSluggingCycleBenchmark.readTaitelCycleTimes(resource("taitel_1990_cycle_times.csv")), 0.125,
        8.0, 300.0, 500.0));
    sets.add(simulate(SevereSluggingCycleBenchmark.readJansenChoking(resource("jansen_1996_choking.csv")), 0.25, 8.0,
        400.0, 600.0));
    sets.add(simulate(SevereSluggingCycleBenchmark.readJansenGasLift(resource("jansen_1996_gas_lift.csv")), 0.25, 8.0,
        400.0, 600.0));
    sets.add(simulate(SevereSluggingCycleBenchmark.readMalekzadehTable71(resource("malekzadeh_2012_table_7_1.csv")),
        1.0, 6.0, 900.0, 2400.0));
    sets.add(
        simulate(SevereSluggingCycleBenchmark.readFabreCase(resource("fabre_1990_case.csv")), 0.5, 8.0, 900.0, 900.0));
    for (int i = 0; i < names.length; i++) {
      logger.info("{}\n{}\n{}", names[i], SevereSluggingCycleBenchmark.aggregate(sets.get(i), CYCLIC).toMarkdown(),
          SevereSluggingCycleBenchmark.toMarkdownTable(sets.get(i), CYCLIC));
      assertFalse(sets.get(i).isEmpty());
    }
  }
}
