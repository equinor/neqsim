package neqsim.process.sustainability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.powergeneration.CombinedCycleSystem;
import neqsim.process.equipment.powergeneration.FuelCell;
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineCatalog;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.powergeneration.gasturbine.PlatformPowerSystem;
import neqsim.process.equipment.powergeneration.gasturbine.PlatformPowerSystemUnit;
import neqsim.process.equipment.reactor.FurnaceBurner;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.CombustionEmissionsCalculator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.sustainability.EmissionsTracker.EmissionCategory;
import neqsim.process.sustainability.EmissionsTracker.EmissionsReport;
import neqsim.process.sustainability.EmissionsTracker.EquipmentEmissions;
import neqsim.process.sustainability.EmissionsTracker.HeaterEnergySource;
import neqsim.process.sustainability.EmissionsTracker.PowerSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that every CO2 source in a process is counted once, and that unknown sources are reported.
 *
 * @author ESOL
 * @version 1.0
 */
class EmissionsTrackerSourcesTest {
  /** Default grid emission factor in kg CO2 per kWh. */
  private static final double GRID_FACTOR = 0.4;

  /**
   * Creates a natural gas stream.
   *
   * @param name stream name
   * @param temperatureC temperature in C
   * @param pressureBara pressure in bara
   * @param flowKgPerHr mass flow in kg/hr
   * @return stream that has not run
   */
  private static Stream gas(String name, double temperatureC, double pressureBara, double flowKgPerHr) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("methane", 0.88);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.04);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flowKgPerHr, "kg/hr");
    return stream;
  }

  /**
   * Adds units to a process and runs it.
   *
   * @param units units in calculation order
   * @return solved process
   */
  private static ProcessSystem solve(ProcessEquipmentInterface... units) {
    ProcessSystem process = new ProcessSystem();
    for (ProcessEquipmentInterface unit : units) {
      process.add(unit);
    }
    process.run();
    return process;
  }

  /**
   * Creates a compressor to 90 bara.
   *
   * @param feed inlet stream
   * @return compressor that has not run
   */
  private static Compressor compressor(StreamInterface feed) {
    Compressor compressor = new Compressor("compressor", feed);
    compressor.setOutletPressure(90.0);
    return compressor;
  }

  /**
   * The plant of the issue: export compressor, gas/gas exchanger, gas turbine and flare.
   *
   * @return solved process
   */
  private static ProcessSystem plant() {
    Stream feed = gas("feed", 30.0, 40.0, 100000.0);
    Stream cold = gas("cold", 10.0, 60.0, 80000.0);
    Stream fuel = gas("fuel", 20.0, 25.0, 4000.0);
    Stream waste = gas("waste", 20.0, 2.0, 500.0);
    Compressor compressor = compressor(feed);
    HeatExchanger recovery = new HeatExchanger("recovery", compressor.getOutletStream());
    recovery.setFeedStream(1, cold);
    recovery.setUAvalue(200000.0);
    return solve(feed, cold, fuel, waste, compressor, recovery, new GasTurbine("turbine", fuel),
        new Flare("flare", waste));
  }

  /** The turbine is counted from the carbon in its fuel, and recovered heat gives no CO2. */
  @Test
  void countsTurbineFuelButNotRecoveredHeat() {
    EmissionsReport report = new EmissionsTracker(plant()).calculateEmissions();

    EquipmentEmissions turbine = report.equipmentEmissions.get("turbine");
    // Hand calculation: 1.18 mol carbon per mol gas with 18.565 g/mol
    assertEquals(4000.0 / 18.565 * 1.14 * 44.0095, turbine.directCO2eKgPerHr, 10809.0 * 0.01);
    assertEquals(10809.1, turbine.directCO2eKgPerHr, 1.0);
    assertEquals(EmissionCategory.COMBUSTION, turbine.category);

    EquipmentEmissions recovery = report.equipmentEmissions.get("recovery");
    assertEquals(0.0, recovery.getTotalCO2e());
    assertEquals(EmissionCategory.HEAT_RECOVERY, recovery.category);
    assertTrue(recovery.heatDutyKW > 1000.0);
    assertEquals(recovery.heatDutyKW, report.totalRecoveredHeatKW);

    double sum = report.equipmentEmissions.values().stream().mapToDouble(EquipmentEmissions::getTotalCO2e).sum();
    assertEquals(sum, report.getTotalCO2e("kg/hr"), 1.0e-9 * sum);
    assertTrue(report.notEvaluated.isEmpty(), report.notEvaluated.toString());
  }

  /** Flaring and total use the same units, and an unknown unit is an error. */
  @Test
  void convertsFlaringAndTotalWithTheSameUnits() {
    EmissionsReport report = new EmissionsTracker(plant()).calculateEmissions();
    double hourly = report.getFlaringCO2e("kg/hr");

    assertEquals(1351.15, hourly, 0.1);
    assertEquals(hourly * 8.76, report.getFlaringCO2e("ton/yr"), 1.0e-6);
    assertEquals(hourly * 0.024, report.getFlaringCO2e("tonne/day"), 1.0e-9);
    assertEquals(hourly * 0.001, report.getFlaringCO2e("ton/hr"), 1.0e-9);
    assertEquals(report.getTotalCO2e("kg/hr") * 8.76, report.getTotalCO2e("ton/yr"), 1.0e-6);
    assertThrows(IllegalArgumentException.class, () -> report.getFlaringCO2e("lb/hr"));
    assertThrows(IllegalArgumentException.class, () -> report.getTotalCO2e("lb/hr"));
    assertThrows(IllegalArgumentException.class, () -> report.getTotalCO2e(null));
  }

  /** The power source decides if machine power gets grid emissions, and a possible double count is noted. */
  @Test
  void doesNotCountOnSitePowerTwice() {
    EmissionsTracker tracker = new EmissionsTracker(plant());
    EmissionsReport grid = tracker.calculateEmissions();
    EquipmentEmissions fromGrid = grid.equipmentEmissions.get("compressor");
    assertEquals(fromGrid.powerConsumptionKW * GRID_FACTOR, fromGrid.indirectCO2eKgPerHr, 1.0e-9);
    assertEquals(1, grid.notes.size());
    assertTrue(grid.getSummary().contains("ON_SITE"));

    tracker.setPowerSource(PowerSource.ON_SITE);
    EmissionsReport onSite = tracker.calculateEmissions();
    EquipmentEmissions fromTurbine = onSite.equipmentEmissions.get("compressor");
    assertEquals(0.0, fromTurbine.indirectCO2eKgPerHr);
    assertEquals(fromGrid.powerConsumptionKW, fromTurbine.powerConsumptionKW);
    assertTrue(fromTurbine.suppliedOnSite);
    assertTrue(onSite.notes.isEmpty());
    assertEquals(PowerSource.ON_SITE, onSite.powerSource);
    assertEquals(grid.totalCO2eKgPerHr - fromGrid.indirectCO2eKgPerHr, onSite.totalCO2eKgPerHr, 1.0e-6);
    assertThrows(IllegalArgumentException.class, () -> tracker.setPowerSource(null));
  }

  /** On-site power without a turbine in the model has no CO2, so the report must say that it is missing. */
  @Test
  void notesOnSitePowerWithoutFuel() {
    Stream feed = gas("feed", 30.0, 40.0, 100000.0);
    EmissionsTracker tracker = new EmissionsTracker(solve(feed, compressor(feed)));
    assertTrue(tracker.calculateEmissions().notes.isEmpty());

    tracker.setPowerSource(PowerSource.ON_SITE);
    EmissionsReport report = tracker.calculateEmissions();
    assertEquals(0.0, report.totalCO2eKgPerHr);
    assertEquals(1, report.notes.size());

    Stream oil = gas("gas to heat", 10.0, 40.0, 10000.0);
    Heater heater = new Heater("heater", oil);
    heater.setOutletTemperature(323.15);
    EmissionsTracker heating = new EmissionsTracker(solve(oil, heater));
    heating.setPowerSource(PowerSource.ON_SITE);
    assertEquals(1, heating.calculateEmissions().notes.size());
  }

  /** A compressor on the shaft of a turbine has its CO2 in the turbine fuel, also with grid power selected. */
  @Test
  void countsTurbineDrivenCompressorOnce() {
    Stream feed = gas("feed", 30.0, 40.0, 100000.0);
    Stream fuel = gas("fuel", 20.0, 25.0, 100.0);
    Compressor compressor = compressor(feed);
    GasTurbine turbine = new GasTurbine("turbine", fuel);
    turbine.addDrivenLoad(compressor);
    turbine.setThermalEfficiency(0.35);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(fuel);
    process.add(compressor);
    process.add(turbine);
    // The turbine reads the compressor power, so the units must run in the order they were added
    process.runSequential(UUID.randomUUID());
    EmissionsReport report = new EmissionsTracker(process).calculateEmissions();

    assertTrue(report.equipmentEmissions.get("compressor").suppliedOnSite);
    assertEquals(turbine.getCO2Emission("kg/hr"), report.totalCO2eKgPerHr, 1.0e-6);
    assertTrue(report.totalCO2eKgPerHr > 0.0);
    assertTrue(report.notes.isEmpty());

    GasTurbineUnit unit = new GasTurbineUnit("catalogue turbine", fuel, GasTurbineCatalog.get("LM2500"));
    unit.addPowerConsumer(compressor);
    EmissionsReport unitReport = new EmissionsTracker(solve(feed, compressor, fuel, unit)).calculateEmissions();
    assertTrue(unit.getCO2EmissionKgPerHr() > 0.0);
    assertEquals(unit.getCO2EmissionKgPerHr(), unitReport.totalCO2eKgPerHr, 1.0e-6);
  }

  /** The turbine follows the carbon balance of its fuel, also with a heavy fraction that has no known formula. */
  @Test
  void turbineCO2FollowsFuelCarbon() {
    Stream fuel = gas("fuel", 20.0, 25.0, 4000.0);
    GasTurbine turbine = new GasTurbine("turbine", fuel);
    assertEquals(0.0, new GasTurbine("no fuel").getCO2Emission("kg/hr"));
    solve(fuel, turbine);
    double expected = new CombustionEmissionsCalculator("meter", fuel).getMeasuredValue("kg/hr");
    assertEquals(expected, turbine.getCO2Emission("kg/hr"), 1.0e-6 * expected);
    assertEquals(expected / 3600.0, turbine.getCO2Emission("kg/sec"), 1.0e-9 * expected);
    assertThrows(IllegalArgumentException.class, () -> turbine.getCO2Emission("lb/hr"));

    SystemInterface richGas = new SystemSrkEos(330.0, 25.0);
    richGas.addComponent("nitrogen", 0.02);
    richGas.addComponent("methane", 0.97);
    richGas.addTBPfraction("C7", 0.01, 0.0961, 0.73);
    richGas.setMixingRule("classic");
    Stream richFuel = new Stream("rich fuel", richGas);
    richFuel.setFlowRate(100.0, "mole/sec");
    GasTurbine richTurbine = new GasTurbine("rich turbine", richFuel);
    richTurbine.setInletStream(richFuel);
    richFuel.run();
    double carbonOfC7 = (96.1 - 2.016) / 14.027;
    assertEquals(100.0 * (0.97 + 0.01 * carbonOfC7) * 0.0440095, richTurbine.getCO2Emission("kg/sec"), 1.0e-4);
  }

  /** Other fuel users report their own CO2 to the tracker. */
  @Test
  void countsOtherCombustionUnits() {
    Stream fuel = gas("fuel", 20.0, 25.0, 4000.0);
    CombinedCycleSystem combined = new CombinedCycleSystem("combined cycle", fuel);
    assertEquals(0.0, combined.getCO2Emission("kg/hr"));
    PlatformPowerSystem powerSystem = new PlatformPowerSystem("power");
    powerSystem.addGenerator(
        new GasTurbineUnit("generator", gas("generator fuel", 20.0, 25.0, 4000.0), GasTurbineCatalog.get("LM2500")),
        0.97);
    PlatformPowerSystemUnit platform = new PlatformPowerSystemUnit("platform power", powerSystem);
    platform.setElectricDemand(15.0, "MW");
    EmissionsReport report = new EmissionsTracker(solve(fuel, combined, platform)).calculateEmissions();

    assertEquals(10809.1, report.equipmentEmissions.get("combined cycle").directCO2eKgPerHr, 1.0);
    assertEquals(platform.getLastResult().getCo2KgPerHr(),
        report.equipmentEmissions.get("platform power").directCO2eKgPerHr);
    assertTrue(platform.getLastResult().getCo2KgPerHr() > 0.0);
    assertTrue(report.notEvaluated.isEmpty(), report.notEvaluated.toString());
  }

  /** Heaters are electric unless the user says fired, and a fired heater keeps its own fuel data. */
  @Test
  void separatesElectricAndFiredHeaters() {
    Stream feed = gas("feed", 10.0, 40.0, 10000.0);
    Heater heater = new Heater("heater", feed);
    heater.setOutletTemperature(323.15);
    FiredHeater firedHeater = new FiredHeater("fired heater", heater.getOutletStream());
    firedHeater.setOutletTemperature(373.15);
    EmissionsTracker tracker = new EmissionsTracker(solve(feed, heater, firedHeater));

    EmissionsReport electric = tracker.calculateEmissions();
    double dutyKW = heater.getDuty() / 1000.0;
    assertEquals(dutyKW * GRID_FACTOR, electric.equipmentEmissions.get("heater").indirectCO2eKgPerHr, 1.0e-6);
    double firedCO2 = firedHeater.getCO2Emissions("kg/hr");
    assertTrue(firedCO2 > 0.0);
    assertEquals(firedCO2, electric.equipmentEmissions.get("fired heater").getTotalCO2e(), 1.0e-9);
    assertEquals(EmissionCategory.COMBUSTION, electric.equipmentEmissions.get("fired heater").category);

    tracker.setHeaterEnergySource(HeaterEnergySource.FIRED);
    tracker.setFiredHeaterEfficiency(0.8);
    EquipmentEmissions fired = tracker.calculateEmissions().equipmentEmissions.get("heater");
    // 48 MJ/kg fuel and 2.75 kg CO2 per kg fuel
    assertEquals(dutyKW * 3.6 / 0.8 / 48.0 * 2.75, fired.directCO2eKgPerHr, 1.0e-6);
    assertEquals(0.0, fired.indirectCO2eKgPerHr);
    assertThrows(IllegalArgumentException.class, () -> tracker.setFiredHeaterEfficiency(0.0));
    assertThrows(IllegalArgumentException.class, () -> tracker.setFiredHeaterEfficiency(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> tracker.setHeaterEnergySource(null));
  }

  /** Heat taken out by a heater model needs fans, not electric heating. */
  @Test
  void treatsHeaterWithNegativeDutyAsCooler() {
    Stream feed = gas("feed", 80.0, 40.0, 10000.0);
    Heater heater = new Heater("heater", feed);
    heater.setOutletTemperature(303.15);
    EquipmentEmissions emissions = new EmissionsTracker(solve(feed, heater)).calculateEmissions().equipmentEmissions
        .get("heater");
    assertTrue(heater.getDuty() < 0.0);
    assertEquals(EmissionCategory.COOLING, emissions.category);
    assertEquals(-heater.getDuty() / 1000.0 * 0.02 * GRID_FACTOR, emissions.indirectCO2eKgPerHr, 1.0e-6);
  }

  /** A unit without a calculation is listed in every output, but valves and separators are not. */
  @Test
  void listsUnitsThatAreNotEvaluated(@TempDir Path folder) throws Exception {
    Stream feed = gas("feed", 30.0, 40.0, 1000.0);
    ThrottlingValve valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(20.0);
    ProcessSystem process = solve(feed, valve, new Separator("separator", valve.getOutletStream()));
    process.add(new FuelCell("fuel cell"));
    process.add(new FurnaceBurner("burner that has not run"));
    EmissionsReport report = new EmissionsTracker(process).calculateEmissions();

    assertEquals(Arrays.asList("fuel cell (FuelCell)", "burner that has not run (FurnaceBurner)"), report.notEvaluated);
    assertFalse(report.equipmentEmissions.get("fuel cell").evaluated);
    assertTrue(report.getSummary().contains("fuel cell (FuelCell)"));
    assertTrue(report.toJson().contains("fuel cell (FuelCell)"));
    Path csv = folder.resolve("emissions.csv");
    report.exportToCSV(csv.toString());
    assertEquals(1,
        Collections.frequency(Files.readAllLines(csv), "# Not evaluated and counted as zero: fuel cell (FuelCell)"));
  }
}
