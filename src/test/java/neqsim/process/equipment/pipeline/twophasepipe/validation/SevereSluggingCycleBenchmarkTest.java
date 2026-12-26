package neqsim.process.equipment.pipeline.twophasepipe.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingPipeGeometry;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingBenchmarkHarness.ConfusionMatrix;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.AggregateStatistics;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.CaseDefinition;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.Comparison;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.ErrorStatistics;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.Facility;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.ObservedBehaviour;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.Prediction;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingCycleBenchmark.PressureSignal;

/**
 * Fast tests of the published-data readers and the aggregation of {@link SevereSluggingCycleBenchmark}.
 *
 * <p>
 * No simulation is run here. The comparison with the measurements is in {@code PublishedSevereSluggingValidationTest}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SevereSluggingCycleBenchmarkTest {
  /** Class-path folder of the curated data files. */
  private static final String RESOURCE_FOLDER = "/neqsim/process/equipment/pipeline/twophasepipe/slugging/";

  /**
   * Locate a curated data file.
   *
   * @param fileName file name inside the resource folder
   * @return path of the file
   * @throws URISyntaxException if the resource location is not a valid URI
   */
  private static Path resource(String fileName) throws URISyntaxException {
    URL url = SevereSluggingCycleBenchmarkTest.class.getResource(RESOURCE_FOLDER + fileName);
    if (url == null) {
      throw new IllegalStateException("missing test resource " + fileName);
    }
    return Paths.get(url.toURI());
  }

  /**
   * Count the cases with one observed behaviour.
   *
   * @param cases cases to scan
   * @param behaviour behaviour to count
   * @return number of cases with that behaviour
   */
  private static int count(List<CaseDefinition> cases, ObservedBehaviour behaviour) {
    int number = 0;
    for (CaseDefinition definition : cases) {
      if (definition.getObservedBehaviour() == behaviour) {
        number++;
      }
    }
    return number;
  }

  /**
   * Build a synthetic case with a measured period and swing.
   *
   * @param caseId case identifier
   * @param behaviour observed behaviour
   * @param measuredPeriod measured period in s, or NaN
   * @param referencePeriod period of the source's model in s, or NaN
   * @return case on the Tengesdal facility with a measured maximum of 200 kPa and minimum of 100 kPa
   */
  private static CaseDefinition syntheticCase(String caseId, ObservedBehaviour behaviour, double measuredPeriod,
      double referencePeriod) {
    return new CaseDefinition("synthetic", caseId, Facility.tengesdal(-3.0), 0.5, 1.0, behaviour, PressureSignal.INLET,
        measuredPeriod, 200.0e3, 100.0e3, 100.0e3, referencePeriod, Double.NaN, "");
  }

  /**
   * The Tengesdal cycle file has the twelve cycles with the digitized Test 3 values.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsTengesdalCycles() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readTengesdalCycles(resource("tengesdal_2002_cycles.csv"));

    assertEquals(12, cases.size());
    assertEquals(12, count(cases, ObservedBehaviour.CYCLIC));
    CaseDefinition testThree = cases.get(2);
    assertEquals("tengesdal_test3", testThree.getCaseId());
    assertEquals(0.50, testThree.getLiquidSuperficialVelocityMPerS(), 1.0e-12);
    assertEquals(1.00, testThree.getGasStandardSuperficialVelocityMPerS(), 1.0e-12);
    assertEquals(-3.0, testThree.getFacility().getFlowlineInclinationsDeg()[0], 1.0e-12);
    assertEquals(37.4, testThree.getMeasuredPeriodSeconds(), 1.0e-9);
    assertEquals(227414.0, testThree.getMeasuredMaximumPressurePa(), 1.0e-6);
    assertEquals(132609.0, testThree.getMeasuredMinimumPressurePa(), 1.0e-6);
    assertEquals(227414.0 - 132609.0, testThree.getMeasuredAmplitudePa(), 1.0e-6);
    assertEquals(PressureSignal.INLET, testThree.getPressureSignal());
    for (CaseDefinition definition : cases) {
      assertTrue(definition.getMeasuredPeriodSeconds() > 30.0 && definition.getMeasuredPeriodSeconds() < 90.0);
      assertTrue(definition.getMeasuredMaximumPressurePa() > definition.getMeasuredMinimumPressurePa());
    }
  }

  /**
   * The Tengesdal Table 4-3 file has seventeen swings converted from psi.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsTengesdalPressureAmplitudes() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readTengesdalAmplitudes(resource("tengesdal_2002_pressure_amplitudes.csv"));

    assertEquals(17, cases.size());
    assertEquals(17, count(cases, ObservedBehaviour.UNCLASSIFIED));
    assertEquals(14.3 * 6894.757, cases.get(0).getMeasuredAmplitudePa(), 1.0);
    assertEquals(6.0 * 6894.757, cases.get(16).getMeasuredAmplitudePa(), 1.0);
    assertTrue(Double.isNaN(cases.get(0).getMeasuredPeriodSeconds()));
    assertEquals(-3.0, cases.get(0).getFacility().getFlowlineInclinationsDeg()[0], 1.0e-12);
  }

  /**
   * The Tengesdal flow-map file has the three maps with six unclassified rows.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsTengesdalFlowMaps() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readTengesdalFlowMaps(resource("tengesdal_2002_flow_maps.csv"));

    assertEquals(172, cases.size());
    assertEquals(80, count(cases, ObservedBehaviour.CYCLIC));
    assertEquals(42, count(cases, ObservedBehaviour.TRANSITION));
    assertEquals(44, count(cases, ObservedBehaviour.STEADY));
    assertEquals(6, count(cases, ObservedBehaviour.UNCLASSIFIED));
    int[] perAngle = new int[3];
    for (CaseDefinition definition : cases) {
      double angle = definition.getFacility().getFlowlineInclinationsDeg()[0];
      perAngle[angle == -1.0 ? 0 : angle == -3.0 ? 1 : 2]++;
    }
    assertEquals(56, perAngle[0]);
    assertEquals(55, perAngle[1]);
    assertEquals(61, perAngle[2]);
  }

  /**
   * The Taitel file has the three tables with the measured and the authors' model cycle times.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsTaitelCycleTimes() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readTaitelCycleTimes(resource("taitel_1990_cycle_times.csv"));

    assertEquals(122, cases.size());
    assertEquals(82, count(cases, ObservedBehaviour.CYCLIC));
    assertEquals(6, count(cases, ObservedBehaviour.TRANSITION));
    assertEquals(34, count(cases, ObservedBehaviour.STEADY));
    int withPeriod = 0;
    for (CaseDefinition definition : cases) {
      if (!Double.isNaN(definition.getMeasuredPeriodSeconds())) {
        withPeriod++;
        assertTrue(definition.getObservedBehaviour() != ObservedBehaviour.STEADY);
      }
    }
    assertEquals(88, withPeriod);
    CaseDefinition first = cases.get(0);
    assertEquals(0.124, first.getLiquidSuperficialVelocityMPerS(), 1.0e-12);
    assertEquals(0.063, first.getGasStandardSuperficialVelocityMPerS(), 1.0e-12);
    assertEquals(24.0, first.getMeasuredPeriodSeconds(), 1.0e-12);
    assertEquals(22.0, first.getReferencePeriodSeconds(), 1.0e-12);
    double area = 0.25 * Math.PI * 0.0254 * 0.0254;
    assertEquals(1.69 * area, first.getFacility().getUpstreamGasVolumeM3(), 1.0e-12);
    assertEquals(10.0 * area, cases.get(121).getFacility().getUpstreamGasVolumeM3(), 1.0e-12);
  }

  /**
   * The Jansen files have the choking and gas-lift tables with the facility settings of each.
   *
   * @throws Exception if a file cannot be read
   */
  @Test
  void readsJansenTables() throws Exception {
    List<CaseDefinition> choking = SevereSluggingCycleBenchmark.readJansenChoking(resource("jansen_1996_choking.csv"));
    List<CaseDefinition> gasLift = SevereSluggingCycleBenchmark.readJansenGasLift(resource("jansen_1996_gas_lift.csv"));

    assertEquals(15, choking.size());
    assertEquals(7, count(choking, ObservedBehaviour.CYCLIC));
    assertEquals(1, count(choking, ObservedBehaviour.TRANSITION));
    assertEquals(7, count(choking, ObservedBehaviour.STEADY));
    assertEquals(46.6, choking.get(0).getMeasuredPeriodSeconds(), 1.0e-12);
    assertEquals(44.9, choking.get(0).getReferencePeriodSeconds(), 1.0e-12);
    assertEquals(2.0 * 120000.0 / 998.0, choking.get(0).getFacility().getChokeLossCoefficient(), 1.0e-9);
    assertEquals(0.0, choking.get(0).getFacility().getGasLiftStandardVelocityMPerS(), 0.0);

    assertEquals(19, gasLift.size());
    assertEquals(13, count(gasLift, ObservedBehaviour.CYCLIC));
    assertEquals(2, count(gasLift, ObservedBehaviour.TRANSITION));
    assertEquals(4, count(gasLift, ObservedBehaviour.STEADY));
    assertEquals(21.5, gasLift.get(0).getMeasuredPeriodSeconds(), 1.0e-12);
    assertEquals(0.091, gasLift.get(0).getFacility().getGasLiftStandardVelocityMPerS(), 1.0e-12);
    assertEquals(0.0, gasLift.get(0).getFacility().getChokeLossCoefficient(), 0.0);
  }

  /**
   * The Malekzadeh file has Table 7.1 with the OLGA values as the reference model.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsMalekzadehTable() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark
        .readMalekzadehTable71(resource("malekzadeh_2012_table_7_1.csv"));

    assertEquals(46, cases.size());
    assertEquals(29, count(cases, ObservedBehaviour.CYCLIC));
    assertEquals(9, count(cases, ObservedBehaviour.TRANSITION));
    assertEquals(8, count(cases, ObservedBehaviour.STEADY));
    CaseDefinition first = cases.get(0);
    assertEquals(179.0, first.getMeasuredPeriodSeconds(), 1.0e-12);
    assertEquals(211.0, first.getReferencePeriodSeconds(), 1.0e-12);
    assertEquals(144000.0, first.getMeasuredAmplitudePa(), 1.0e-6);
    assertEquals(139000.0, first.getReferenceAmplitudePa(), 1.0e-6);
    assertEquals(PressureSignal.RISER_DP, first.getPressureSignal());
    assertEquals(92.0, cases.get(10).getMeasuredPeriodSeconds(), 1.0e-12);
    assertTrue(cases.get(10).getNote().contains("138"));
    assertEquals(2, first.getFacility().getFlowlineLengthsM().length);
    assertEquals(0.250, first.getFacility().getUpstreamGasVolumeM3(), 1.0e-12);
  }

  /**
   * The Fabre file has the single case with the digitized riser-base pressure cycle.
   *
   * @throws Exception if the file cannot be read
   */
  @Test
  void readsFabreCase() throws Exception {
    List<CaseDefinition> cases = SevereSluggingCycleBenchmark.readFabreCase(resource("fabre_1990_case.csv"));

    assertEquals(1, cases.size());
    CaseDefinition definition = cases.get(0);
    assertEquals(55.0, definition.getMeasuredPeriodSeconds(), 1.0e-12);
    assertEquals(41250.0, definition.getMeasuredAmplitudePa(), 1.0e-6);
    assertEquals(110.0, definition.getReferencePeriodSeconds(), 1.0e-12);
    assertEquals(PressureSignal.RISER_BASE, definition.getPressureSignal());
    Facility facility = definition.getFacility();
    double gasRate = definition.getGasStandardSuperficialVelocityMPerS() * facility.getAreaM2()
        * facility.getGasStandardDensityKgM3();
    double liquidRate = definition.getLiquidSuperficialVelocityMPerS() * facility.getAreaM2()
        * facility.getLiquidDensityKgM3();
    assertEquals(0.001173, gasRate, 1.0e-6);
    assertEquals(0.1412, liquidRate, 2.0e-4);
  }

  /** The facility constants reproduce the documented derived values. */
  @Test
  void facilityConstantsMatchTheDocumentedAssumptions() {
    Facility tengesdal = Facility.tengesdal(-3.0);
    assertEquals(17.19, tengesdal.getUpstreamGasVolumeM3() / tengesdal.getAreaM2(), 0.01);
    assertEquals(856.0 * 9.80665 * 14.94, tengesdal.getRiserLiquidHeadPa(), 1.0e-6);
    assertEquals(240.5, Facility.jansenChoke().getChokeLossCoefficient(), 0.05);
    assertEquals(48.1, Facility.malekzadeh().getChokeLossCoefficient(), 0.05);
    assertEquals(1.2067, Facility.malekzadeh().getGasStandardDensityKgM3(), 1.0e-3);
    assertEquals(0.05, Facility.tengesdal(-3.0).withUpstreamGasVolume(0.05).getUpstreamGasVolumeM3(), 0.0);

    SluggingPipeGeometry geometry = SevereSluggingCycleBenchmark.buildGeometry(Facility.malekzadeh(), 1.0);
    assertEquals(115.5, geometry.getTotalLength(), 1.0e-9);
    assertEquals(15.5, geometry.getRiserHeight(), 1.0e-9);
    assertEquals(100, geometry.getRiserBaseCell());
    assertEquals(-35.0 * Math.sin(Math.toRadians(2.54)), geometry.getFaceElevation(100), 1.0e-9);
    assertEquals(0.0, geometry.getFaceElevation(65), 1.0e-12);
  }

  /** Cycle starts of a noisy sine wave are one period apart, and a constant signal has none. */
  @Test
  void findsCycleStartsOfASineWave() {
    int samples = 2000;
    double period = 40.0;
    double step = 0.25;
    double[] signal = new double[samples];
    for (int i = 0; i < samples; i++) {
      signal[i] = 150.0e3 - 50.0e3 * Math.cos(2.0 * Math.PI * i * step / period)
          + 2.0e3 * Math.sin(2.0 * Math.PI * i * step / 1.7);
    }

    int[] starts = SevereSluggingCycleBenchmark.findCycleStarts(signal);

    assertEquals(13, starts.length);
    for (int i = 1; i < starts.length; i++) {
      assertEquals(period, (starts[i] - starts[i - 1]) * step, 1.0);
    }
    assertEquals(0, SevereSluggingCycleBenchmark.findCycleStarts(new double[] {1.0, 1.0, 1.0, 1.0}).length);
  }

  /** Relative errors skip missing values. */
  @Test
  void relativeErrorIsNaNWhenAValueIsMissing() {
    assertEquals(0.10, SevereSluggingCycleBenchmark.relativeError(110.0, 100.0), 1.0e-12);
    assertEquals(-0.25, SevereSluggingCycleBenchmark.relativeError(75.0, 100.0), 1.0e-12);
    assertTrue(Double.isNaN(SevereSluggingCycleBenchmark.relativeError(Double.NaN, 100.0)));
    assertTrue(Double.isNaN(SevereSluggingCycleBenchmark.relativeError(100.0, Double.NaN)));
    assertTrue(Double.isNaN(SevereSluggingCycleBenchmark.relativeError(100.0, 0.0)));
  }

  /** Error statistics give the mean absolute error, the bias and the counts within 20 and 30 percent. */
  @Test
  void errorStatisticsOfKnownNumbers() {
    List<Double> errors = new ArrayList<Double>();
    errors.add(0.10);
    errors.add(-0.20);
    errors.add(0.25);
    errors.add(-0.45);
    errors.add(Double.NaN);

    ErrorStatistics statistics = new ErrorStatistics(errors);

    assertEquals(4, statistics.getCount());
    assertEquals(0.25, statistics.getMeanAbsoluteError(), 1.0e-12);
    assertEquals(-0.075, statistics.getBias(), 1.0e-12);
    assertEquals(2, statistics.getWithin20Percent());
    assertEquals(3, statistics.getWithin30Percent());
    assertEquals("n=4 MAE 25.0 % bias -7.5 % within20 2 within30 3", statistics.toSummary());
    ErrorStatistics empty = new ErrorStatistics(new ArrayList<Double>());
    assertEquals(0, empty.getCount());
    assertTrue(Double.isNaN(empty.getMeanAbsoluteError()));
    assertEquals("n=0", empty.toSummary());
  }

  /** The aggregate separates period errors, swing errors, the reference model and the cyclic-steady matrix. */
  @Test
  void aggregatesSyntheticComparisons() {
    double head = Facility.tengesdal(-3.0).getRiserLiquidHeadPa();
    List<Comparison> comparisons = new ArrayList<Comparison>();
    // measured cyclic 100 s, predicted cyclic 110 s, swing 120 kPa against 100 kPa measured; reference 80 s
    comparisons.add(new Comparison(syntheticCase("a", ObservedBehaviour.CYCLIC, 100.0, 80.0),
        Prediction.ofCycle(PressureSignal.INLET, head, 110.0, 5, 220.0e3, 100.0e3)));
    // measured cyclic 50 s, predicted cyclic 35 s, swing 90 kPa; no reference
    comparisons.add(new Comparison(syntheticCase("b", ObservedBehaviour.CYCLIC, 50.0, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 35.0, 6, 190.0e3, 100.0e3)));
    // measured cyclic, predicted steady: swing far below the threshold
    comparisons.add(new Comparison(syntheticCase("c", ObservedBehaviour.CYCLIC, 60.0, 60.0),
        Prediction.ofCycle(PressureSignal.INLET, head, 3.0, 40, 150.5e3, 150.0e3)));
    // measured steady, predicted cyclic
    comparisons.add(new Comparison(syntheticCase("d", ObservedBehaviour.STEADY, Double.NaN, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 70.0, 4, 200.0e3, 120.0e3)));
    // measured steady, predicted steady: only one cycle
    comparisons.add(new Comparison(syntheticCase("e", ObservedBehaviour.STEADY, Double.NaN, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 70.0, 1, 200.0e3, 120.0e3)));
    // transition, predicted cyclic; unclassified is not scored
    comparisons.add(new Comparison(syntheticCase("f", ObservedBehaviour.TRANSITION, 40.0, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 40.0, 9, 180.0e3, 100.0e3)));
    comparisons.add(new Comparison(syntheticCase("g", ObservedBehaviour.UNCLASSIFIED, Double.NaN, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 40.0, 9, 180.0e3, 100.0e3)));

    AggregateStatistics aggregate = SevereSluggingCycleBenchmark.aggregate(comparisons, 0.10);

    assertEquals(7, aggregate.getCaseCount());
    assertEquals(0, aggregate.getFailedCount());
    // period errors: +10 %, -30 %, 0 % (transition case); the steady predictions and cases without a measured
    // period are left out
    assertEquals(3, aggregate.getPeriod().getCount());
    assertEquals((0.10 + 0.30 + 0.0) / 3.0, aggregate.getPeriod().getMeanAbsoluteError(), 1.0e-12);
    assertEquals((0.10 - 0.30 + 0.0) / 3.0, aggregate.getPeriod().getBias(), 1.0e-12);
    assertEquals(2, aggregate.getPeriod().getWithin20Percent());
    assertEquals(3, aggregate.getPeriod().getWithin30Percent());
    // only case a has a reference period and a predicted period
    assertEquals(1, aggregate.getReferencePeriod().getCount());
    assertEquals(-0.20, aggregate.getReferencePeriod().getBias(), 1.0e-12);
    assertEquals(0.10, aggregate.getPeriodOnReferenceCases().getBias(), 1.0e-12);
    // swing errors over all seven: +20, -10, -99.5, -20, -20, -20, -20 %
    assertEquals(7, aggregate.getAmplitude().getCount());
    assertEquals((0.20 + 0.10 + 0.995 + 4 * 0.20) / 7.0, aggregate.getAmplitude().getMeanAbsoluteError(), 1.0e-12);
    assertEquals(0, aggregate.getReferenceAmplitude().getCount());
    // maximum errors of the predicted-cyclic cases: +10, -5, 0, -10, -10 %
    assertEquals(5, aggregate.getMaximumPressure().getCount());
    assertEquals((0.10 + 0.05 + 0.0 + 0.10 + 0.10) / 5.0, aggregate.getMaximumPressure().getMeanAbsoluteError(),
        1.0e-12);
    ConfusionMatrix matrix = aggregate.getConfusionMatrix();
    assertEquals(2, matrix.getTruePositive());
    assertEquals(1, matrix.getFalseNegative());
    assertEquals(1, matrix.getFalsePositive());
    assertEquals(1, matrix.getTrueNegative());
    assertEquals(1, matrix.getTransitionPredictedSevere());
    assertEquals(0, matrix.getTransitionPredictedStable());
    assertTrue(aggregate.toMarkdown().contains("period: n=3"));

    // with an 80 percent threshold only case a (swing 120 kPa of a 125 kPa head) stays cyclic
    ConfusionMatrix strict = SevereSluggingCycleBenchmark.confusionMatrix(comparisons, 0.80);
    assertEquals(1, strict.getTruePositive());
    assertEquals(2, strict.getFalseNegative());
    assertEquals(0, strict.getFalsePositive());
    assertEquals(2, strict.getTrueNegative());
  }

  /** The markdown table has one row per case and prints missing values as a dash. */
  @Test
  void formatsAMarkdownTable() {
    double head = Facility.tengesdal(-3.0).getRiserLiquidHeadPa();
    List<Comparison> comparisons = new ArrayList<Comparison>();
    comparisons.add(new Comparison(syntheticCase("a", ObservedBehaviour.CYCLIC, 100.0, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, 110.0, 5, 220.0e3, 100.0e3)));
    comparisons.add(new Comparison(syntheticCase("b", ObservedBehaviour.STEADY, Double.NaN, Double.NaN),
        Prediction.ofCycle(PressureSignal.INLET, head, Double.NaN, 0, 150.0e3, 149.0e3)));

    String[] lines = SevereSluggingCycleBenchmark.toMarkdownTable(comparisons, 0.10).split(System.lineSeparator());

    assertEquals(4, lines.length);
    assertTrue(lines[0].startsWith("| case | vsl m/s | vsg m/s | observed | T meas s | T pred s | T err %"));
    assertTrue(lines[2].startsWith("| a | 0.500 | 1.000 | cyclic | 100.0 | 110.0 | +10 | - | 100.0 | 120.0 | +20"));
    assertTrue(lines[2].endsWith("| 5 | cyclic |"));
    assertTrue(lines[3].startsWith("| b | 0.500 | 1.000 | steady | - | - | - | - | 100.0 | 1.0 | -99"));
    assertTrue(lines[3].endsWith("| 0 | steady |"));
  }

  /** The simulated time covers the requested number of measured periods within the limits. */
  @Test
  void simulatedTimeFollowsTheMeasuredPeriod() {
    CaseDefinition cyclic = syntheticCase("a", ObservedBehaviour.CYCLIC, 40.0, Double.NaN);
    CaseDefinition steady = syntheticCase("b", ObservedBehaviour.STEADY, Double.NaN, Double.NaN);

    assertEquals(10.0 * 40.0 / 0.6, SevereSluggingCycleBenchmark.simulatedTimeFor(cyclic, 10.0, 300.0, 900.0), 1.0e-9);
    assertEquals(300.0, SevereSluggingCycleBenchmark.simulatedTimeFor(cyclic, 2.0, 300.0, 900.0), 1.0e-9);
    assertEquals(500.0, SevereSluggingCycleBenchmark.simulatedTimeFor(cyclic, 10.0, 300.0, 500.0), 1.0e-9);
    assertEquals(900.0, SevereSluggingCycleBenchmark.simulatedTimeFor(steady, 10.0, 300.0, 900.0), 1.0e-9);
  }

  /** Invalid arguments are rejected before a simulation starts. */
  @Test
  void rejectsInvalidArguments() {
    final CaseDefinition definition = syntheticCase("a", ObservedBehaviour.CYCLIC, 40.0, Double.NaN);

    assertThrows(IllegalArgumentException.class, () -> SevereSluggingCycleBenchmark.simulate(definition, 0.0, 100.0));
    assertThrows(IllegalArgumentException.class, () -> SevereSluggingCycleBenchmark.simulate(definition, 0.5, -1.0));
    assertThrows(IllegalArgumentException.class, () -> new CaseDefinition("s", "c", Facility.tengesdal(-3.0), 0.0, 1.0,
        ObservedBehaviour.CYCLIC, PressureSignal.INLET, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, ""));
    assertThrows(IllegalArgumentException.class, () -> new Comparison(definition, null));
    assertThrows(IllegalArgumentException.class, () -> SevereSluggingCycleBenchmark.aggregate(null, 0.1));
    assertFalse(Prediction.ofCycle(PressureSignal.INLET, 1.0e5, 40.0, 1, 2.0e5, 1.0e5).isCyclic(0.1));
    assertTrue(Prediction.ofCycle(PressureSignal.INLET, 1.0e5, 40.0, 2, 2.0e5, 1.0e5).isCyclic(0.1));
  }
}
