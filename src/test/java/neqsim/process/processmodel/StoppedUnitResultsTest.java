package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.SteamHeater;
import neqsim.process.equipment.heatexchanger.WaterCooler;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a unit without flow reports zero power and zero duty, and not the results of the last run with flow.
 */
class StoppedUnitResultsTest extends NeqSimTest {
  /** Flow of one train in kg/hr. */
  private static final double TRAIN_FLOW = 50000.0;

  /**
   * Creates a feed of light gas at 25 °C and 30 bara.
   *
   * @param flow mass flow in kg/hr
   * @return feed stream that has been run
   */
  private static Stream createFeed(double flow) {
    SystemInterface fluid = new SystemSrkEos(298.15, 30.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("ethane", 0.05);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Changes the feed flow and runs the feed.
   *
   * @param feed stream to change
   * @param flow mass flow in kg/hr
   */
  private static void changeFlow(Stream feed, double flow) {
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
  }

  /**
   * Creates a compressor from 30 to 90 bara.
   *
   * @param name unit name
   * @param inlet inlet stream
   * @return compressor that has not been run
   */
  private static Compressor createCompressor(String name, StreamInterface inlet) {
    Compressor compressor = new Compressor(name, inlet);
    compressor.setOutletPressure(90.0, "bara");
    compressor.setIsentropicEfficiency(0.75);
    return compressor;
  }

  /** Stops one of two equal trains and starts it again. The totals must follow. */
  @Test
  void plantTotalsWithOneStoppedTrainAreThoseOfOneTrain() {
    Stream feed = createFeed(2.0 * TRAIN_FLOW);
    Splitter splitter = new Splitter("splitter", feed, 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    ProcessSystem plant = new ProcessSystem();
    plant.add(feed);
    plant.add(splitter);
    Compressor[] compressors = new Compressor[2];
    Cooler[] coolers = new Cooler[2];
    for (int train = 0; train < 2; train++) {
      compressors[train] = createCompressor("compressor " + train, splitter.getSplitStream(train));
      coolers[train] = new Cooler("cooler " + train, compressors[train].getOutletStream());
      coolers[train].setOutletTemperature(303.15);
      plant.add(compressors[train]);
      plant.add(coolers[train]);
    }
    plant.run();
    double trainPower = compressors[0].getPower();
    double trainDuty = coolers[0].getDuty();
    assertEquals(3.272e6, trainPower, 1.0e4);
    assertEquals(-3.992e6, trainDuty, 1.0e4);
    assertEquals(2.0 * trainPower, plant.getPower("W"), 1.0);

    feed.setFlowRate(TRAIN_FLOW, "kg/hr");
    splitter.setSplitFactors(new double[] {1.0, 0.0});
    plant.run();
    assertFalse(compressors[1].isActive());
    assertEquals(0.0, compressors[1].getPower(), 0.0);
    assertEquals(0.0, coolers[1].getDuty(), 0.0);
    assertEquals(trainPower, plant.getPower("W"), 1.0);
    assertEquals(trainDuty, plant.getCoolerDuty("W"), 1.0);

    // Tools read the results by address, for example for a sweep down to zero flow
    ProcessAutomation automation = new ProcessAutomation(plant);
    assertEquals(0.0, automation.getVariableValue("compressor 1.power", "MW"), 0.0);
    assertEquals(0.0, automation.getVariableValue("cooler 1.duty", "MW"), 0.0);

    feed.setFlowRate(2.0 * TRAIN_FLOW, "kg/hr");
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    plant.run();
    assertTrue(compressors[1].isActive());
    assertEquals(trainPower, compressors[1].getPower(), 1.0);
    assertEquals(trainDuty, coolers[1].getDuty(), 1.0);
  }

  /** Checks power, shaft port, head and pressure ratio of a compressor before, during and after a stop. */
  @Test
  void stoppedCompressorHasNoOldResults() {
    Stream feed = createFeed(TRAIN_FLOW);
    Compressor compressor = createCompressor("compressor", feed);
    compressor.run();
    double power = compressor.getPower();
    double head = compressor.getPolytropicFluidHead();
    assertEquals(power, compressor.getEnergyPort("shaftPower").getDuty(), 1.0);

    changeFlow(feed, 0.0);
    compressor.run();
    assertEquals(0.0, compressor.getPower("MW"), 0.0);
    assertEquals(0.0, compressor.getEnergyPort("shaftPower").getDuty(), 0.0);
    assertEquals(0.0, compressor.getPolytropicFluidHead(), 0.0);
    assertEquals(0.0, compressor.getPolytropicHead(), 0.0);
    assertEquals(0.0, compressor.getPolytropicHeadMeter(), 0.0);
    assertEquals(3.0, compressor.getActualCompressionRatio(), 1.0e-9);
    assertEquals(90.0, compressor.getOutletStream().getPressure("bara"), 1.0e-9);
    assertEquals(298.15, compressor.getOutletStream().getTemperature("K"), 1.0e-9);
    // Unlocking a section marks its units active before they have run again
    compressor.isActive(true);
    assertEquals(0.0, compressor.getPower(), 1.0e-6);

    changeFlow(feed, TRAIN_FLOW);
    compressor.run();
    assertEquals(power, compressor.getPower(), 1.0);
    assertEquals(head, compressor.getPolytropicFluidHead(), 1.0e-6);
  }

  /** Checks a flow that is not zero, but below the limit given with setMinimumFlow. */
  @Test
  void flowBelowTheUserLimitCountsAsStopped() {
    Stream feed = createFeed(TRAIN_FLOW);
    Compressor compressor = createCompressor("compressor", feed);
    Cooler cooler = new Cooler("cooler", feed);
    cooler.setOutletTemperature(280.0);
    compressor.setMinimumFlow(1000.0);
    cooler.setMinimumFlow(1000.0);
    compressor.run();
    cooler.run();
    changeFlow(feed, 999.0);
    compressor.run();
    cooler.run();
    assertEquals(0.0, compressor.getPower(), 0.0);
    assertEquals(0.0, cooler.getDuty(), 0.0);
    assertFalse(cooler.needRecalculation());
  }

  /** Checks units that the user has switched off while there is flow. */
  @Test
  void lockedUnitsTakeNoPowerOrDuty() {
    Stream feed = createFeed(TRAIN_FLOW);
    Compressor compressor = createCompressor("compressor", feed);
    Cooler cooler = new Cooler("cooler", feed);
    cooler.setOutletTemperature(280.0);
    compressor.run();
    cooler.run();
    compressor.setLockedInactive(true);
    cooler.setLockedInactive(true);
    assertEquals(0.0, compressor.getPower(), 0.0);
    assertEquals(0.0, cooler.getDuty("kW"), 0.0);
  }

  /** Checks that a duty given by the user is used again when the flow comes back. */
  @Test
  void givenDutyIsKeptThroughZeroFlow() {
    double givenDuty = 1.0e6;
    Stream feed = createFeed(TRAIN_FLOW);
    Heater heater = new Heater("heater", feed);
    heater.setEnergyInput(givenDuty);
    heater.run();
    double outletTemperature = heater.getOutletStream().getTemperature("C");

    changeFlow(feed, 0.0);
    heater.run();
    assertEquals(0.0, heater.getDuty(), 0.0);
    assertEquals(0.0, heater.getDuty("MW"), 0.0);
    assertEquals(0.0, heater.getEnergyPort("heatDuty").getDuty(), 0.0);
    assertEquals(givenDuty, heater.getEnergyInput(), 1.0);

    changeFlow(feed, TRAIN_FLOW);
    heater.run();
    assertEquals(givenDuty, heater.getDuty(), 1.0);
    assertEquals(outletTemperature, heater.getOutletStream().getTemperature("C"), 1.0e-6);
  }

  /** Checks that a power given by the user is used again when the flow comes back. */
  @Test
  void givenPowerIsKeptThroughZeroFlow() {
    double givenPower = 2.0e6;
    Stream feed = createFeed(TRAIN_FLOW);
    Compressor compressor = createCompressor("compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.75);
    compressor.setCalcPressureOut(true);
    compressor.setPower(givenPower);
    compressor.run();
    double power = compressor.getPower();
    double outletPressure = compressor.getOutletStream().getPressure("bara");

    changeFlow(feed, 0.0);
    compressor.run();
    assertEquals(0.0, compressor.getPower(), 0.0);
    assertEquals(0.0, compressor.getEnergyPort("shaftPower").getDuty(), 0.0);

    changeFlow(feed, TRAIN_FLOW);
    compressor.run();
    assertEquals(power, compressor.getPower(), 1.0);
    assertEquals(outletPressure, compressor.getOutletStream().getPressure("bara"), 1.0e-6);
  }

  /** Checks that fuel, cooling water, fan power and steam stop together with the flow. */
  @Test
  void utilitiesOfStoppedHeatersAndCoolersAreZero() {
    Stream feed = createFeed(TRAIN_FLOW);
    FiredHeater firedHeater = new FiredHeater("fired heater", feed);
    firedHeater.setOutletTemperature(400.0);
    WaterCooler waterCooler = new WaterCooler("water cooler", feed);
    waterCooler.setOutletTemperature(290.0);
    waterCooler.setWaterInletTemperature(5.0, "C");
    waterCooler.setWaterOutletTemperature(12.0, "C");
    AirCooler airCooler = new AirCooler("air cooler", feed);
    airCooler.setOutletTemperature(297.0);
    SteamHeater steamHeater = new SteamHeater("steam heater", feed);
    steamHeater.setSteamPressure(5.0, "bara");
    steamHeater.setSteamInletTemperature(200.0, "C");
    steamHeater.setSteamOutletTemperature(100.0, "C");
    steamHeater.setEnergyInput(1.0e6);
    Heater[] units = {firedHeater, waterCooler, airCooler, steamHeater};
    for (Heater unit : units) {
      unit.run();
      assertTrue(Math.abs(unit.getDuty()) > 1.0e4, unit.getName());
    }
    assertTrue(steamHeater.getSteamFlowRate("kg/sec") > 0.1);
    assertTrue(airCooler.getFanPower("kW") > 0.0);

    changeFlow(feed, 0.0);
    for (Heater unit : units) {
      unit.run();
      assertEquals(0.0, unit.getDuty(), 0.0, unit.getName());
    }
    assertEquals(0.0, firedHeater.getFiredDuty("MW"), 0.0);
    assertEquals(0.0, waterCooler.getCoolingWaterFlowRate("kg/sec"), 0.0);
    assertEquals(0.0, airCooler.getFanPower("kW"), 0.0);
    assertEquals(0.0, steamHeater.getSteamFlowRate("kg/sec"), 0.0);
  }

  /** Checks that a dynamic step with flow reports power again after a step without flow. */
  @Test
  void compressorMapTransientReportsPowerWhenTheFlowComesBack() {
    Stream feed = createFeed(TRAIN_FLOW);
    Compressor compressor = createCompressor("compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setSpeed(10000);
    compressor.run();
    compressor.generateCompressorChart("normal curves");
    compressor.run();

    changeFlow(feed, 0.0);
    compressor.setCalculateSteadyState(false);
    compressor.runTransient(1.0, UUID.randomUUID());
    assertEquals(0.0, compressor.getPower(), 0.0);

    changeFlow(feed, TRAIN_FLOW);
    compressor.getOutletStream().setFlowRate(TRAIN_FLOW, "kg/hr");
    compressor.getOutletStream().setTemperature(120.0, "C");
    compressor.getOutletStream().run();
    compressor.runTransient(1.0, UUID.randomUUID());
    assertTrue(compressor.isActive());
    assertTrue(compressor.getPower() > 0.0);
  }
}
