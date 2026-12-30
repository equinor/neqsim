package neqsim.process.util.fielddevelopment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.fielddevelopment.FieldProductionScheduler.ProductionSchedule;
import neqsim.process.util.fielddevelopment.FieldProductionScheduler.ScheduleStep;
import neqsim.process.util.fielddevelopment.WellScheduler.Intervention;
import neqsim.process.util.fielddevelopment.WellScheduler.InterventionType;
import neqsim.process.util.fielddevelopment.WellScheduler.WellStatus;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link FieldProductionScheduler}: the reported profile must be the production that leaves the reservoir, and
 * the plateau, the facility and the well schedule must all limit it (EvenSol/NeqSim-Colab#808).
 *
 * @author ESOL
 * @version 1.0
 */
class FieldProductionSchedulerTest {
  /** First day of all forecasts. */
  private static final LocalDate START = LocalDate.of(2027, 1, 1);

  /** A quarter of a year in days. */
  private static final double QUARTER = 91.25;

  /** Index of the step that starts after three years of quarters. */
  private static final int AFTER_THREE_YEARS = 12;

  /**
   * Creates the gas reservoir of the issue: 16 GSm3 at 200 bara and 100 °C.
   *
   * @param name reservoir name
   * @param pressure reservoir pressure in bara
   * @return reservoir without wells
   */
  private static SimpleReservoir gasReservoir(String name, double pressure) {
    SystemInterface gas = new SystemSrkEos(373.15, pressure);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.addComponent("water", 0.01);
    gas.setMixingRule("classic");
    gas.setMultiPhaseCheck(true);
    SimpleReservoir reservoir = new SimpleReservoir(name);
    reservoir.setReservoirFluid(gas, 1.0e8, 1.0, 1.0e7);
    return reservoir;
  }

  /**
   * Adds a gas producer.
   *
   * @param reservoir reservoir
   * @param name well name
   * @param rate rate in MSm3/day
   * @return producer stream
   */
  private static StreamInterface gasWell(SimpleReservoir reservoir, String name, double rate) {
    StreamInterface well = reservoir.addGasProducer(name);
    well.setFlowRate(rate, "MSm3/day");
    return well;
  }

  /**
   * Creates a plant with a choke and one compressor.
   *
   * @param feed stream that enters the plant
   * @param designPower design power of the compressor in kW
   * @return plant
   */
  private static ProcessSystem compressorPlant(StreamInterface feed, double designPower) {
    ThrottlingValve choke = new ThrottlingValve("choke", feed);
    choke.setOutletPressure(40.0);
    Compressor compressor = new Compressor("K-1", choke.getOutletStream());
    compressor.setOutletPressure(120.0);
    compressor.getMechanicalDesign().setMaxDesignPower(designPower);
    ProcessSystem plant = new ProcessSystem();
    plant.add(feed);
    plant.add(choke);
    plant.add(compressor);
    return plant;
  }

  /**
   * Creates a scheduler for one reservoir.
   *
   * @param reservoir reservoir
   * @return scheduler with a low pressure limit of 50 bara
   */
  private static FieldProductionScheduler scheduler(SimpleReservoir reservoir) {
    FieldProductionScheduler scheduler = new FieldProductionScheduler("Field");
    scheduler.addReservoir(reservoir);
    scheduler.setLowPressureLimit(50.0);
    return scheduler;
  }

  /**
   * Runs the gas field of the issue with a plateau of three years.
   *
   * @param reservoir reservoir
   * @param plateau plateau in MSm3/day, or 0 for no plateau
   * @return schedule for eight years
   */
  private static ProductionSchedule plateauSchedule(SimpleReservoir reservoir, double plateau) {
    FieldProductionScheduler scheduler = scheduler(reservoir);
    if (plateau > 0.0) {
      scheduler.setPlateauRate(plateau, "MSm3/day").setPlateauDuration(3.0, "years");
    }
    return scheduler.generateSchedule(START, 8.0, QUARTER);
  }

  /**
   * The plateau must limit what leaves the reservoir. The pressure after three years is checked against p/z by hand:
   * 5.48 of 16.0 GSm3 is produced, which leaves about 130 bara.
   */
  @Test
  void plateauLimitsTheProductionFromTheReservoir() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    StreamInterface well = gasWell(reservoir, "G-1", 10.0);
    ProductionSchedule schedule = plateauSchedule(reservoir, 5.0);
    double reported = schedule.getCumulativeGas("GSm3");

    assertEquals(12.29, reported, 0.02);
    assertEquals(reported, reservoir.getGasProductionTotal("GSm3"), 1.0e-3 * reported);
    ScheduleStep first = schedule.getSteps().get(0);
    assertEquals(5.0e6, first.getGasRate(), 1.0);
    assertEquals("Plateau", first.getLimitingFactor());
    assertEquals(5.0e6, first.getWellRates().get("G-1"), 1.0);
    ScheduleStep afterPlateau = schedule.getSteps().get(AFTER_THREE_YEARS);
    assertEquals(130.0, afterPlateau.getReservoirPressure(), 2.6);
    // This step starts one day before the three years are over, so the next one is the first without a plateau.
    assertEquals("Reservoir", schedule.getSteps().get(AFTER_THREE_YEARS + 1).getLimitingFactor());
    assertEquals("Low pressure limit reached", schedule.getEndReason());
    // The well is not left on the reduced rate.
    assertEquals(10.0, well.getFlowRate("MSm3/day"), 1.0e-6);
  }

  /** A schedule without a plateau keeps its old result, and a lower plateau gives a longer life. */
  @Test
  void lowerPlateauGivesLongerFieldLife() {
    SimpleReservoir free = gasReservoir("R", 200.0);
    gasWell(free, "G-1", 10.0);
    ProductionSchedule freeSchedule = plateauSchedule(free, 0.0);
    assertEquals(12.7265, freeSchedule.getCumulativeGas("GSm3"), 0.001);
    assertEquals(12.7265, free.getGasProductionTotal("GSm3"), 0.001);

    double previousLife = freeSchedule.getFieldLife("years");
    for (double plateau : new double[] {7.0, 5.0, 3.0}) {
      SimpleReservoir reservoir = gasReservoir("R", 200.0);
      gasWell(reservoir, "G-1", 10.0);
      double life = plateauSchedule(reservoir, plateau).getFieldLife("years");
      assertTrue(life > previousLife, "plateau " + plateau + " gives " + life + " years");
      previousLife = life;
    }
  }

  /** Oil, gas and water of an oil field are reduced together, and the reservoir gives what is reported. */
  @Test
  void plateauOnGasLimitsAnOilField() {
    SystemInterface oil = new SystemSrkEos(373.15, 250.0);
    oil.addComponent("methane", 30.0);
    oil.addComponent("propane", 5.0);
    oil.addComponent("n-heptane", 20.0);
    oil.addComponent("nC10", 40.0);
    oil.addComponent("water", 10.0);
    oil.setMixingRule("classic");
    oil.setMultiPhaseCheck(true);
    SimpleReservoir reservoir = new SimpleReservoir("Oil");
    reservoir.setReservoirFluid(oil, 0.0, 5.0e7, 1.0e6);
    reservoir.addOilProducer("O-1").setFlowRate(5000.0, "Sm3/day");
    double potentialOil = reservoir.getOilProducers().get(0).getStdOilProduction() * 86400.0;
    double potentialGas = reservoir.getOilProducers().get(0).getStdGasProduction() * 86400.0;

    FieldProductionScheduler scheduler = new FieldProductionScheduler("Oil field").addReservoir(reservoir, "oil");
    scheduler.setLowPressureLimit(20.0).setPlateauRate(0.5 * potentialGas, "Sm3/day").setPlateauDuration(1.0, "years");
    ProductionSchedule schedule = scheduler.generateSchedule(START, 1.0, 30.0);

    ScheduleStep first = schedule.getSteps().get(0);
    assertEquals(0.5 * potentialGas, first.getGasRate(), 1.0e-6 * potentialGas);
    assertEquals(0.5 * potentialOil, first.getOilRate(), 1.0e-6 * potentialOil);
    double cumulativeOil = schedule.getCumulativeOil("Sm3");
    assertEquals(cumulativeOil, reservoir.getOilProductionTotal("Sm3"), 1.0e-3 * cumulativeOil);
    double cumulativeGas = schedule.getCumulativeGas("Sm3");
    assertEquals(cumulativeGas, reservoir.getGasProductionTotal("Sm3"), 1.0e-3 * cumulativeGas);
  }

  /** A compressor that is too small reduces the rate until it is full, and is named as the limit. */
  @Test
  void facilityReducesTheRateAndIsNamed() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    ProcessSystem plant = compressorPlant(gasWell(reservoir, "G-1", 10.0), 8000.0);
    FieldProductionScheduler scheduler = scheduler(reservoir).setFacility(plant);
    ProductionSchedule schedule = scheduler.generateSchedule(START, 1.0, QUARTER);

    assertEquals(5, schedule.getSteps().size());
    for (ScheduleStep step : schedule.getSteps()) {
      assertTrue(step.getFacilityUtilization() <= 1.0 && step.getFacilityUtilization() >= 0.999,
          "utilization " + step.getFacilityUtilization());
      assertEquals("Facility: K-1 (power)", step.getLimitingFactor());
      // 16,362 kW is needed for the full 10 MSm3/day.
      assertEquals(4.85e6, step.getGasRate(), 0.1e6);
    }
    assertEquals(schedule.getCumulativeGas("GSm3"), reservoir.getGasProductionTotal("GSm3"), 1.0e-3);

    SimpleReservoir unlimited = gasReservoir("R", 200.0);
    ProcessSystem samePlant = compressorPlant(gasWell(unlimited, "G-1", 10.0), 8000.0);
    ProductionSchedule ignored = scheduler(unlimited).setFacility(samePlant).setRespectFacilityConstraints(false)
        .generateSchedule(START, 1.0, QUARTER);
    assertEquals(9.9e6, ignored.getSteps().get(0).getGasRate(), 0.1e6);
    assertEquals(0.0, ignored.getSteps().get(0).getFacilityUtilization(), 0.0);
  }

  /** The lower of plateau and facility counts, and a facility with room only reports its utilization. */
  @Test
  void lowerOfPlateauAndFacilityCounts() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    StreamInterface well = gasWell(reservoir, "G-1", 10.0);
    ProcessSystem plant = compressorPlant(new Stream("feed", well), 8000.0);
    FieldProductionScheduler scheduler = scheduler(reservoir).setFacility(plant);
    scheduler.setPlateauRate(2.0, "MSm3/day").setPlateauDuration(100.0, "days");
    List<ScheduleStep> steps = scheduler.generateSchedule(START, 1.0, QUARTER).getSteps();

    assertEquals("Plateau", steps.get(0).getLimitingFactor());
    assertEquals(2.0e6, steps.get(0).getGasRate(), 1.0);
    assertEquals(0.41, steps.get(0).getFacilityUtilization(), 0.02);
    assertEquals("Facility: K-1 (power)", steps.get(2).getLimitingFactor());
  }

  /** A facility that does not get the production, or cannot be calculated, is an error and not an unused limit. */
  @Test
  void unusableFacilityIsAnError() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    StreamInterface well = gasWell(reservoir, "G-1", 10.0);
    ProcessSystem otherPlant = compressorPlant(new Stream("other", well.getFluid().clone()), 8000.0);
    FieldProductionScheduler scheduler = scheduler(reservoir).setFacility(otherPlant);
    IllegalStateException notConnected = assertThrows(IllegalStateException.class,
        () -> scheduler.generateSchedule(START, 1.0, QUARTER));
    assertTrue(notConnected.getMessage().contains("G-1"));

    ProcessSystem brokenPlant = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      @Override
      public void run(UUID id) {
        throw new IllegalArgumentException("missing mixing rule");
      }
    };
    brokenPlant.add(well);
    IllegalStateException broken = assertThrows(IllegalStateException.class,
        () -> scheduler.setFacility(brokenPlant).generateSchedule(START, 1.0, QUARTER));
    assertTrue(broken.getMessage().contains("missing mixing rule"));
    assertEquals(10.0, well.getFlowRate("MSm3/day"), 1.0e-6);
  }

  /** A facility that stops working when the pressure falls ends the schedule, and the first years are kept. */
  @Test
  void facilityThatFailsLaterKeepsTheFirstSteps() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    StreamInterface well = gasWell(reservoir, "G-1", 10.0);
    ProcessSystem plant = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      @Override
      public void run(UUID id) {
        if (well.getPressure("bara") < 150.0) {
          throw new IllegalArgumentException("inlet pressure too low");
        }
        super.run(id);
      }
    };
    plant.add(well);
    ProductionSchedule schedule = scheduler(reservoir).setFacility(plant).generateSchedule(START, 5.0, QUARTER);
    assertTrue(schedule.getSteps().size() > 2);
    assertTrue(schedule.getEndReason().contains("inlet pressure too low"), schedule.getEndReason());
    double reported = schedule.getCumulativeGas("GSm3");
    assertEquals(reported, reservoir.getGasProductionTotal("GSm3"), 1.0e-3 * reported);
  }

  /** A compressor without room at any rate ends the schedule with a reason. */
  @Test
  void facilityThatIsFullAtAllRatesEndsTheSchedule() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    ProcessSystem plant = compressorPlant(gasWell(reservoir, "G-1", 10.0), 0.001);
    ProductionSchedule schedule = scheduler(reservoir).setFacility(plant).generateSchedule(START, 1.0, QUARTER);
    assertTrue(schedule.getSteps().isEmpty());
    assertTrue(schedule.getEndReason().contains("K-1"), schedule.getEndReason());
    assertEquals(0.0, reservoir.getGasProductionTotal("GSm3"), 0.0);
  }

  /** Potential, workover and gain of a well schedule change the rate of the well with the same name only. */
  @Test
  void wellSchedulerSetsPotentialAndDowntime() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    gasWell(reservoir, "G-1", 3.0);
    gasWell(reservoir, "G-2", 1.0);
    WellScheduler wells = new WellScheduler();
    wells.addWell("G-1", 2.0e6, "Sm3/day");
    // Closed for the first 15 of 30 days in the second step, and 10 % better afterwards.
    wells.scheduleIntervention(Intervention.builder("G-1").type(InterventionType.COILED_TUBING)
        .startDate(START.plusDays(30)).durationDays(15).expectedGain(0.10).build());
    ProductionSchedule schedule = scheduler(reservoir).setWellScheduler(wells).generateSchedule(START, 0.24, 30.0);

    List<ScheduleStep> steps = schedule.getSteps();
    assertEquals(2.0e6, steps.get(0).getWellRates().get("G-1"), 1.0);
    assertEquals(1.1e6, steps.get(1).getWellRates().get("G-1"), 1.0);
    assertEquals("Well availability", steps.get(1).getLimitingFactor());
    assertEquals(2.2e6, steps.get(2).getWellRates().get("G-1"), 1.0);
    assertEquals(steps.get(0).getWellRates().get("G-2"), steps.get(1).getWellRates().get("G-2"), 1.0e3);
    double reported = schedule.getCumulativeGas("Sm3");
    assertEquals(reported, reservoir.getGasProductionTotal("Sm3"), 1.0e-3 * reported);
  }

  /** A well can be closed for whole steps and opened again, and the field does not end while it is closed. */
  @Test
  void closedWellCanBeOpenedAgain() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    ProcessSystem plant = compressorPlant(gasWell(reservoir, "G-1", 2.0), 8000.0);
    WellScheduler wells = new WellScheduler();
    WellScheduler.WellRecord record = wells.addWell("G-1", 2.0, "MSm3/day");
    record.setStatus(WellStatus.PRODUCING, START.plusDays(75));
    record.setStatus(WellStatus.SHUT_IN, START.plusDays(30));
    assertEquals(WellStatus.PRODUCING, record.getStatusOn(START));
    assertEquals(WellStatus.SHUT_IN, record.getStatusOn(START.plusDays(74)));
    FieldProductionScheduler scheduler = scheduler(reservoir).setFacility(plant).setWellScheduler(wells);
    scheduler.setMinimumRate(1.5, "MSm3/day");
    List<ScheduleStep> steps = scheduler.generateSchedule(START, 0.32, 30.0).getSteps();

    assertEquals(4, steps.size());
    double openRate = steps.get(0).getGasRate();
    assertEquals(0.0, steps.get(1).getGasRate(), 0.0);
    assertEquals(0.5 * openRate, steps.get(2).getGasRate(), 1.0e-3 * openRate);
    assertEquals(openRate, steps.get(3).getGasRate(), 1.0e-3 * openRate);
  }

  /** A well name that is not a producer is an error, because the well would otherwise be left out. */
  @Test
  void unknownWellIsAnError() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    gasWell(reservoir, "G-1", 3.0);
    WellScheduler wells = new WellScheduler();
    wells.addWell("G-7", 2.0e6, "Sm3/day");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> scheduler(reservoir).setWellScheduler(wells).generateSchedule(START, 1.0, QUARTER));
    assertTrue(error.getMessage().contains("G-7") && error.getMessage().contains("G-1"));
  }

  /** A depleted reservoir does not produce, also when another reservoir keeps the field alive. */
  @Test
  void depletedReservoirStopsWhileTheOtherProduces() {
    SimpleReservoir rich = gasReservoir("Rich", 200.0);
    SimpleReservoir poor = gasReservoir("Poor", 52.0);
    gasWell(rich, "G-1", 5.0);
    gasWell(poor, "G-1", 5.0);
    FieldProductionScheduler scheduler = scheduler(rich).addReservoir(poor);
    ProductionSchedule schedule = scheduler.generateSchedule(START, 1.0, QUARTER);

    ScheduleStep last = schedule.getSteps().get(schedule.getSteps().size() - 1);
    assertEquals(0.0, last.getWellRates().get("Poor/G-1"), 0.0);
    assertTrue(last.getWellRates().get("G-1") > 4.9e6);
    double taken = rich.getGasProductionTotal("GSm3") + poor.getGasProductionTotal("GSm3");
    assertEquals(taken, schedule.getCumulativeGas("GSm3"), 1.0e-3 * taken);
  }

  /** Sales, operating cost and discounting are kept apart, and the table shows the discount rate that was used. */
  @Test
  void economicsUseTheGivenDiscountRate() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    gasWell(reservoir, "G-1", 5.0);
    FieldProductionScheduler scheduler = scheduler(reservoir).setGasPrice(0.3, "USD/Sm3");
    scheduler.setOperatingCost(20.0e6, "USD/year").setDiscountRate(0.08);
    ProductionSchedule schedule = scheduler.generateSchedule(START, 2.0, 365.25);

    double sales = 0.3 * schedule.getCumulativeGas("Sm3");
    assertEquals(sales, schedule.getGrossRevenue(), 1.0e-9 * sales);
    double expected = 0.0;
    for (ScheduleStep step : schedule.getSteps()) {
      double cashFlow = 0.3 * step.getGasRate() * 365.25 - 20.0e6;
      assertEquals(cashFlow, step.getRevenue(), 1.0);
      expected += cashFlow / Math.pow(1.08, step.getTimeYears());
    }
    assertEquals(expected, schedule.getDiscountedOperatingCashFlow(), 1.0);
    assertEquals(expected, schedule.getNPV(), 1.0);
    String table = schedule.toMarkdownTable();
    assertTrue(table.contains("Discounted operating cash flow (8.0%"), table);
    assertFalse(table.contains("NPV"));
  }

  /** Input that cannot be used is refused, and the schedule ends below the minimum rate. */
  @Test
  void badInputIsRefused() {
    FieldProductionScheduler empty = new FieldProductionScheduler("Empty");
    assertThrows(IllegalStateException.class, () -> empty.generateSchedule(START, 1.0, QUARTER));
    assertThrows(IllegalArgumentException.class, () -> empty.setPlateauRate(5.0, "MMscf/day"));
    assertThrows(IllegalArgumentException.class, () -> empty.setMinimumRate(Double.NaN, "Sm3/day"));
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    gasWell(reservoir, "G-1", 5.0);
    FieldProductionScheduler scheduler = scheduler(reservoir);
    assertThrows(IllegalArgumentException.class, () -> scheduler.generateSchedule(START, 1.0, 0.0));
    ProductionSchedule schedule = scheduler.setMinimumRate(6.0, "MSm3/day").generateSchedule(START, 1.0, QUARTER);
    assertTrue(schedule.getSteps().isEmpty());
    assertEquals("Gas rate below the minimum rate", schedule.getEndReason());
  }

  /**
   * Runs the examples of the field development and production optimization skills and of the integrated field
   * development guide. Change them together.
   */
  @Test
  void documentationExamplesRun() {
    SimpleReservoir reservoir = gasReservoir("R", 200.0);
    ProcessSystem facility = new ProcessSystem();
    Mixer inlet = new Mixer("inlet");
    inlet.addStream(gasWell(reservoir, "G-1", 10.0));
    inlet.addStream(gasWell(reservoir, "G-2", 10.0));
    facility.add(inlet);

    FieldProductionScheduler scheduler = new FieldProductionScheduler("Offshore field");
    scheduler.addReservoir(reservoir);
    scheduler.setFacility(facility);
    scheduler.setPlateauRate(5.0, "MSm3/day");
    scheduler.setPlateauDuration(3.0, "years");
    scheduler.setMinimumRate(0.5, "MSm3/day");
    scheduler.setLowPressureLimit(50.0);
    scheduler.setGasPrice(0.30, "USD/Sm3");
    scheduler.setDiscountRate(0.08);

    WellScheduler wells = new WellScheduler();
    wells.addWell("G-1", 4.0e6, "Sm3/day");
    WellScheduler.WellRecord newWell = wells.addWell("G-2", 4.0e6, "Sm3/day");
    newWell.setStatus(WellScheduler.WellStatus.DRILLING, LocalDate.of(2027, 1, 1));
    newWell.setStatus(WellScheduler.WellStatus.PRODUCING, LocalDate.of(2027, 7, 1));
    wells.scheduleIntervention(
        WellScheduler.Intervention.builder("G-1").type(WellScheduler.InterventionType.COILED_TUBING)
            .startDate(LocalDate.of(2028, 6, 1)).durationDays(14).expectedGain(0.10).build());
    scheduler.setWellScheduler(wells);

    ProductionSchedule schedule = scheduler.generateSchedule(LocalDate.of(2027, 1, 1), 20.0, 91.25);
    assertEquals(4.0e6, schedule.getSteps().get(0).getGasRate(), 1.0);
    assertEquals("Well availability", schedule.getSteps().get(0).getLimitingFactor());
    assertEquals(5.0e6, schedule.getSteps().get(2).getGasRate(), 1.0);
    assertEquals("Plateau", schedule.getSteps().get(2).getLimitingFactor());
    assertEquals("Low pressure limit reached", schedule.getEndReason());
    assertTrue(schedule.getDiscountedOperatingCashFlow() > 0.0);
    assertTrue(schedule.toMarkdownTable().contains("Low pressure limit reached"));
  }
}
