package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.failure.EquipmentFailureMode;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.risk.OperationalRiskResult;
import neqsim.process.safety.risk.OperationalRiskSimulator;
import neqsim.thermo.system.SystemSrkEos;

/** A trip in one of several parallel compressor trains leaves the production of the others (Colab 872). */
class ParallelTrainTripTest {
  /** Gas from the separator at 100,000 kg/h feed, and thereby the normal export. */
  private static final double NORMAL_EXPORT = 21770.0;

  private static SystemSrkEos wellFluid() {
    SystemSrkEos fluid = new SystemSrkEos(323.15, 40.0);
    fluid.addComponent("methane", 0.55);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.07);
    fluid.addComponent("n-heptane", 0.15);
    fluid.addComponent("nC10", 0.15);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /** Builds the plant of the issue: separator, header with trains from 40 to 100 bara, common cooler, export. */
  private static final class Plant {
    final ProcessSystem process = new ProcessSystem();
    final Splitter header;
    final Mixer discharge = new Mixer("discharge");

    Plant(double... shares) {
      Stream feed = new Stream("feed", wellFluid());
      feed.setFlowRate(100000.0, "kg/hr");
      Separator separator = new Separator("separator", feed);
      header = new Splitter("header", separator.getGasOutStream(), shares.length);
      header.setSplitFactors(shares);
      process.add(feed);
      process.add(separator);
      process.add(header);
    }

    Compressor compressor(String name, StreamInterface suction) {
      Compressor compressor = new Compressor(name, suction);
      compressor.setOutletPressure(100.0);
      process.add(compressor);
      return compressor;
    }

    void train(int outlet) {
      discharge.addStream(compressor("K" + (outlet + 1), header.getSplitStream(outlet)).getOutletStream());
    }

    ProcessSystem finish() {
      Cooler cooler = new Cooler("cooler", discharge.getOutletStream());
      cooler.setOutTemperature(303.15);
      process.add(discharge);
      process.add(cooler);
      process.add(new Stream("export", cooler.getOutletStream()));
      process.run();
      return process;
    }
  }

  private static ProcessSystem plant(double... shares) {
    Plant plant = new Plant(shares);
    for (int i = 0; i < shares.length; i++) {
      plant.train(i);
    }
    return plant.finish();
  }

  private static DegradedOperationOptimizer optimizer(ProcessSystem process) {
    return new DegradedOperationOptimizer(process, "feed", "export").setMinimumProductPressure(90, "bara");
  }

  private static ProductionImpactAnalyzer analyzer(ProcessSystem process) {
    return new ProductionImpactAnalyzer(process, "feed", "export").setMinimumProductPressure(90, "bara");
  }

  private static void assertProduction(double expected, ProcessSystem process, String unit, EquipmentFailureMode mode) {
    DegradedOperationResult best = optimizer(process).optimizeWithEquipmentDown(unit, mode);
    assertTrue(best.isConverged(), best.getNotes());
    assertEquals(expected, best.getOptimalProduction(), 2.0);
    ProductionImpactResult impact = analyzer(process).analyzeFailureImpact(unit, mode);
    assertTrue(impact.isConverged(), impact.getAnalysisNotes());
    assertEquals(expected, impact.getProductionWithFailure(), 2.0);
  }

  private static void assertUnresolved(ProcessSystem process, String unit, EquipmentFailureMode mode) {
    assertFalse(optimizer(process).optimizeWithEquipmentDown(unit, mode).isConverged());
    assertFalse(analyzer(process).analyzeFailureImpact(unit, mode).isConverged());
  }

  @Test
  void oneOfTwoEqualTrainsLeavesHalfTheProduction() {
    ProcessSystem process = plant(0.5, 0.5);
    assertProduction(NORMAL_EXPORT / 2, process, "K1", EquipmentFailureMode.trip("K1"));
    DegradedOperationResult best = optimizer(process).optimizeWithEquipmentDown("K1");
    assertEquals(50000.0, best.getOptimalFlowRate(), 0.01);
    assertTrue(best.getNotes().contains("normal flow"), best.getNotes());
    ProductionImpactResult impact = analyzer(process).analyzeFailureImpact("K1");
    assertEquals("header", impact.getParallelTrainHeader());
    assertEquals(50.0, impact.getPercentLoss(), 0.01);
    // One machine at its normal load uses half of the normal power.
    assertEquals(0.5, impact.getPowerWithFailure() / impact.getBaselinePower(), 1e-3);
    assertEquals(100000.0, ((Stream) process.getUnit("feed")).getFlowRate("kg/hr"), 0.01);
    assertEquals(0.5, ((Splitter) process.getUnit("header")).getSplitFactor(0), 1e-12);
  }

  @Test
  void closedTrainNeedsNoDeliveryPressureToBeResolved() {
    ProductionImpactResult impact = new ProductionImpactAnalyzer(plant(0.5, 0.5), "feed", "export")
        .analyzeFailureImpact("K1");
    assertTrue(impact.isConverged(), impact.getAnalysisNotes());
    assertEquals(NORMAL_EXPORT / 2, impact.getProductionWithFailure(), 2.0);
  }

  @Test
  void unequalTrainsLoseTheirOwnShare() {
    ProcessSystem process = plant(0.3, 0.7);
    assertProduction(0.7 * NORMAL_EXPORT, process, "K1", EquipmentFailureMode.trip("K1"));
    assertProduction(0.3 * NORMAL_EXPORT, process, "K2", EquipmentFailureMode.trip("K2"));
  }

  @Test
  void reducedCapacityOfOneTrainDoesNotLimitTheOther() {
    ProcessSystem process = plant(0.5, 0.5);
    assertProduction(0.75 * NORMAL_EXPORT, process, "K1", EquipmentFailureMode.degraded(50.0));
    assertProduction(0.55 * NORMAL_EXPORT, process, "K1", EquipmentFailureMode.degraded(10.0));
  }

  @Test
  void statedSpareCapacityIsUsed() {
    ProcessSystem process = plant(0.5, 0.5);
    double[][] factorAndShare = {{1.0, 0.5}, {1.5, 0.75}, {2.0, 1.0}, {3.0, 1.0}};
    for (double[] item : factorAndShare) {
      DegradedOperationResult best = optimizer(process).setTrainCapacityFactor(item[0]).optimizeWithEquipmentDown("K1");
      assertTrue(best.isConverged(), best.getNotes());
      assertEquals(item[1] * NORMAL_EXPORT, best.getOptimalProduction(), 2.0);
      ProductionImpactResult impact = analyzer(process).setTrainCapacityFactor(item[0]).analyzeFailureImpact("K1");
      assertTrue(impact.isConverged(), impact.getAnalysisNotes());
      assertEquals(item[1] * NORMAL_EXPORT, impact.getProductionWithFailure(), 2.0);
    }
    for (double invalid : new double[] {0.9, 0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> optimizer(process).setTrainCapacityFactor(invalid));
      assertThrows(IllegalArgumentException.class, () -> analyzer(process).setTrainCapacityFactor(invalid));
      assertThrows(IllegalArgumentException.class,
          () -> new OperationalRiskSimulator(process).setTrainCapacityFactor(invalid));
    }
  }

  @Test
  void combinedTripsAddUpAndAllTrainsDownGiveZero() {
    ProcessSystem process = plant(0.2, 0.3, 0.5);
    DegradedOperationResult two = optimizer(process).optimizeWithMultipleFailures(Arrays.asList("K1", "K2"));
    assertTrue(two.isConverged(), two.getNotes());
    assertEquals(0.5 * NORMAL_EXPORT, two.getOptimalProduction(), 2.0);
    ProductionImpactResult impact = analyzer(process).analyzeMultipleFailures(Arrays.asList("K1", "K2"));
    assertTrue(impact.isConverged(), impact.getAnalysisNotes());
    assertEquals(0.5 * NORMAL_EXPORT, impact.getProductionWithFailure(), 2.0);

    DegradedOperationResult all = optimizer(process).optimizeWithMultipleFailures(Arrays.asList("K1", "K2", "K3"));
    assertTrue(all.isConverged(), all.getNotes());
    assertEquals(0.0, all.getOptimalProduction(), 0.0);
    // Without a delivery pressure the answer is the same, because no train is open.
    ProductionImpactResult none = new ProductionImpactAnalyzer(process, "feed", "export")
        .analyzeMultipleFailures(Arrays.asList("K1", "K2", "K3"));
    assertTrue(none.isConverged(), none.getAnalysisNotes());
    assertEquals(0.0, none.getProductionWithFailure(), 0.0);
    assertEquals(100.0, none.getPercentLoss(), 1e-9);
  }

  /** The machine is not directly at the splitter. This case gave a confirmed 100 % loss before. */
  @Test
  void scrubberBeforeTheCompressorBelongsToTheTrain() {
    Plant plant = new Plant(0.5, 0.5);
    Separator scrubber = new Separator("scrubber", plant.header.getSplitStream(0));
    plant.process.add(scrubber);
    plant.discharge.addStream(plant.compressor("K1", scrubber.getGasOutStream()).getOutletStream());
    plant.train(1);
    assertProduction(NORMAL_EXPORT / 2, plant.finish(), "K1", EquipmentFailureMode.trip("K1"));
  }

  /**
   * Builds two trains. The first has two stages with a recycle of 10 % from the first discharge to its suction.
   *
   * @param otherRecycleSource whether the recycle also takes gas from outside the train
   */
  private static ProcessSystem plantWithRecycle(boolean otherRecycleSource) {
    Plant plant = new Plant(0.5, 0.5);
    StreamInterface recycled = plant.header.getSplitStream(0).clone("recycled");
    recycled.setFlowRate(100.0, "kg/hr");
    plant.process.add(recycled);
    Mixer suction = new Mixer("suction");
    suction.addStream(plant.header.getSplitStream(0));
    suction.addStream(recycled);
    plant.process.add(suction);
    Compressor first = plant.compressor("K1", suction.getOutletStream());
    first.setOutletPressure(65.0);
    Cooler aftercooler = new Cooler("aftercooler", first.getOutletStream());
    aftercooler.setOutTemperature(323.15);
    plant.process.add(aftercooler);
    Splitter antiSurge = new Splitter("anti-surge", aftercooler.getOutletStream(), 2);
    antiSurge.setSplitFactors(new double[] {0.9, 0.1});
    plant.process.add(antiSurge);
    ThrottlingValve valve = new ThrottlingValve("recycle valve", antiSurge.getSplitStream(1));
    valve.setOutletPressure(40.0);
    plant.process.add(valve);
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(valve.getOutletStream());
    if (otherRecycleSource) {
      StreamInterface other = plant.header.getSplitStream(0).clone("other gas");
      other.setFlowRate(500.0, "kg/hr");
      plant.process.add(other);
      recycle.addStream(other);
    }
    recycle.setOutletStream(recycled);
    plant.process.add(recycle);
    plant.discharge.addStream(plant.compressor("K1 stage 2", antiSurge.getSplitStream(0)).getOutletStream());
    plant.train(1);
    return plant.finish();
  }

  /**
   * The splitter for the recycle after stage 1 is not a train header, so the search continues upstream. The gas in the
   * loop must not reach the common header. A trip of K1 gave full production here before.
   */
  @Test
  void recycleInsideATrainFollowsItsTrain() {
    ProcessSystem process = plantWithRecycle(false);
    for (String unit : new String[] {"K1", "K1 stage 2", "K2"}) {
      assertProduction(NORMAL_EXPORT / 2, process, unit, EquipmentFailureMode.trip(unit));
    }
    assertProduction(0.75 * NORMAL_EXPORT, process, "K1", EquipmentFailureMode.degraded(50.0));
  }

  @Test
  void gasFromElsewhereIntoAClosedTrainIsUnresolvedAtEveryFeedRate() {
    ProcessSystem process = plantWithRecycle(true);
    assertUnresolved(process, "K1", EquipmentFailureMode.trip("K1"));
    assertUnresolved(process, "K1 stage 2", EquipmentFailureMode.trip("K1 stage 2"));
  }

  @Test
  void fixedTrainFlowsAndFuelTakeOffKeepTheirLimits() {
    Plant fixed = new Plant(0.5, 0.5);
    fixed.header.setFlowRates(new double[] {8000.0, Splitter.REMAINDER}, "kg/hr");
    fixed.train(0);
    fixed.train(1);
    ProcessSystem process = fixed.finish();
    double export = ((Stream) process.getUnit("export")).getFlowRate("kg/hr");
    assertProduction(export - 8000.0, process, "K1", EquipmentFailureMode.trip("K1"));
    assertProduction(8000.0, process, "K2", EquipmentFailureMode.trip("K2"));

    Plant withFuel = new Plant(0.4, 0.5, 0.1);
    withFuel.train(0);
    withFuel.train(1);
    withFuel.process.add(new Stream("fuel", withFuel.header.getSplitStream(2)));
    process = withFuel.finish();
    assertProduction(0.5 * NORMAL_EXPORT, process, "K1", EquipmentFailureMode.trip("K1"));
    ProductionImpactResult all = analyzer(process).analyzeMultipleFailures(Arrays.asList("K1", "K2"));
    assertTrue(all.isConverged(), all.getAnalysisNotes());
    assertEquals(0.0, all.getProductionWithFailure(), 0.0);
  }

  @Test
  void casesThatTheModelCannotAnswerStayUnresolved() {
    // A standby machine has no flow in the normal case, so its capacity is not known.
    ProcessSystem standby = plant(1.0, 0.0);
    assertUnresolved(standby, "K1", EquipmentFailureMode.trip("K1"));
    assertTrue(optimizer(standby).optimizeWithEquipmentDown("K1").getNotes().contains("standby"));
    assertProduction(NORMAL_EXPORT, standby, "K2", EquipmentFailureMode.trip("K2"));

    // A bypassed machine still delivers low-pressure gas to the common header.
    assertUnresolved(plant(0.5, 0.5), "K1", EquipmentFailureMode.bypassed());

    // The two outlets never meet, so they are not parallel trains.
    Plant separate = new Plant(0.5, 0.5);
    separate.train(0);
    separate.compressor("other", separate.header.getSplitStream(1));
    ProcessSystem process = separate.finish();
    assertUnresolved(process, "K1", EquipmentFailureMode.trip("K1"));
    assertNull(analyzer(process).analyzeFailureImpact("K1").getParallelTrainHeader());
  }

  @Test
  void reducingAnUnrelatedFeedCannotUnloadTheTrains() {
    ProcessSystem process = plant(0.5, 0.5);
    Stream other = new Stream("other", wellFluid());
    other.setFlowRate(1000.0, "kg/hr");
    process.add(other);
    process.run();
    assertFalse(
        new DegradedOperationOptimizer(process, "other", "export").optimizeWithEquipmentDown("K1").isConverged());
    ProductionImpactAnalyzer analyzer = new ProductionImpactAnalyzer(process, "other", "export");
    assertFalse(analyzer.analyzeFailureImpact("K1").isConverged());
    assertFalse(analyzer.analyzeMultipleFailures(Arrays.asList("K1")).isConverged());
  }

  private static OperationalRiskSimulator simulator(ProcessSystem process, String... units) {
    OperationalRiskSimulator simulator = new OperationalRiskSimulator(process).setFeedStreamName("feed")
        .setProductStreamName("export").setMinimumProductPressure(90.0, "bara").setRandomSeed(1);
    for (String unit : units) {
      simulator.addEquipmentReliability(unit, 12.0, 72.0);
    }
    return simulator;
  }

  /**
   * Failures can start during a repair, so a unit is down for 1 - exp(-rate * repair time) of the time, apart from the
   * start of the year. Independent trains then lose production in proportion to their downtime.
   */
  @Test
  void riskSimulatorAddsTheLossesOfParallelTrains() {
    ProcessSystem process = plant(0.5, 0.5);
    double up = Math.exp(-12.0 * 72.0 / 8760.0);
    OperationalRiskResult year = simulator(process, "K1", "K2").runSimulation(4000, 365.0);
    assertTrue(year.getUnresolvedEquipment().isEmpty(), year.getUnresolvedEquipment().toString());
    assertEquals(100.0 * up, year.getProductionEfficiency(), 0.3);

    // With full spare capacity, production stops only when both trains are down.
    OperationalRiskResult spare = simulator(process, "K1", "K2").setTrainCapacityFactor(2.0).runSimulation(4000, 365.0);
    assertEquals(100.0 * (1.0 - (1.0 - up) * (1.0 - up)), spare.getProductionEfficiency(), 0.3);

    // A machine in series stops everything while it is down.
    Compressor booster = new Compressor("booster", ((Stream) process.getUnit("export")).getOutletStream());
    booster.setOutletPressure(150.0);
    process.add(booster);
    OperationalRiskResult series = simulator(process, "K1", "booster").setProductStreamName("booster")
        .setMinimumProductPressure(120.0, "bara").runSimulation(4000, 365.0);
    assertTrue(series.getUnresolvedEquipment().isEmpty(), series.getUnresolvedEquipment().toString());
    assertEquals(100.0 * up * (1.0 + up) / 2.0, series.getProductionEfficiency(), 0.3);
  }
}
