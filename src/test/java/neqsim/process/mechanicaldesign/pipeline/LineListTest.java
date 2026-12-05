package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.InstrumentScheduleGenerator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link LineList}.
 */
class LineListTest extends neqsim.NeqSimTest {

  /**
   * Builds a separator, compressor and cooler process with a liquid let-down valve.
   *
   * @return solved process
   */
  private static ProcessSystem buildProcess() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 30.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-heptane", 0.10);
    fluid.addComponent("nC10", 0.05);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    Separator separator = new Separator("HP separator", feed);
    Compressor compressor = new Compressor("export compressor", separator.getGasOutStream());
    compressor.setOutletPressure(90.0);
    Cooler cooler = new Cooler("after cooler", compressor.getOutletStream());
    cooler.setOutletTemperature(273.15 + 35.0);
    ThrottlingValve valve = new ThrottlingValve("oil valve", separator.getLiquidOutStream());
    valve.setOutletPressure(5.0);

    ProcessSystem process = new ProcessSystem("test");
    process.add(feed);
    process.add(separator);
    process.add(compressor);
    process.add(cooler);
    process.add(valve);
    process.run();
    return process;
  }

  /**
   * Finds the line between two units.
   *
   * @param items line items
   * @param from from-equipment
   * @param to to-equipment
   * @return matching item or null
   */
  private static LineListItem line(List<LineListItem> items, String from, String to) {
    for (LineListItem item : items) {
      if (item.getFromEquipment().equals(from) && item.getToEquipment().equals(to)) {
        return item;
      }
    }
    return null;
  }

  @Test
  void generatesPhysicallySensibleLineList() {
    ProcessSystem process = buildProcess();
    double feedPressure = ((Stream) process.getUnit("feed")).getPressure("bara");
    LineList lineList = new LineList(process).setLineNumberPrefix("20");
    List<LineListItem> items = lineList.generate();

    // feed, separator gas, separator liquid, compressor discharge, cooler outlet, valve outlet
    assertEquals(6, items.size(), lineList.toJson());

    LineListItem gas = line(items, "HP separator", "export compressor");
    assertNotNull(gas, "separator gas line");
    assertEquals("gas", gas.getService());
    assertTrue(gas.getLineNumber().startsWith("20-G-"), gas.getLineNumber());
    assertTrue(gas.getNominalPipeSizeInch() > 0.0);
    assertTrue(gas.getVelocityMPerS() > 0.0 && gas.getVelocityMPerS() <= 35.0,
        "gas velocity below NORSOK gas limit: " + gas.getVelocityMPerS());
    assertTrue(gas.getErosionalVelocityRatio() <= 0.8 + 1e-9);
    assertTrue(gas.getDesignPressureBara() >= gas.getOperatingPressureBara());
    assertEquals(feedPressure, gas.getOperatingPressureBara(), 1e-6);

    LineListItem liquid = line(items, "HP separator", "oil valve");
    assertNotNull(liquid, "separator liquid line");
    assertEquals("liquid", liquid.getService());
    assertTrue(liquid.getMixtureDensityKgPerM3() > 400.0);
    assertTrue(liquid.getVelocityMPerS() <= 5.0);

    LineListItem discharge = line(items, "export compressor", "after cooler");
    assertNotNull(discharge);
    assertTrue(discharge.getOperatingTemperatureC() > gas.getOperatingTemperatureC());
    assertTrue(discharge.getDesignPressureBarg() >= discharge.getOperatingPressureBara() - LineList.ATM_BAR);
    assertTrue(discharge.getDesignTemperatureC() >= discharge.getOperatingTemperatureC() + 30.0 - 1e-9);

    assertEquals(LineList.BATTERY_LIMIT, line(items, LineList.BATTERY_LIMIT, "HP separator").getFromEquipment());
    for (LineListItem item : items) {
      assertTrue(item.getDesignPressureBarg() >= item.getOperatingPressureBara() - LineList.ATM_BAR,
          item.getLineNumber());
      assertTrue(item.getPressureGradientPaPerM() <= 500.0 || !item.isAcceptable(), item.getLineNumber());
    }

    // the process fluid must not be modified
    assertEquals(feedPressure, ((Stream) process.getUnit("feed")).getPressure("bara"), 1e-12);

    String csv = lineList.toCsv();
    assertEquals(items.size() + 1, csv.split("\n").length);
    String json = lineList.toJson();
    assertTrue(json.contains("\"lines\"") && json.contains("20-L-"));
  }

  @Test
  void skipsZeroFlowStreamsWithWarning() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 30.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("dry gas", fluid);
    feed.setFlowRate(10000.0, "kg/hr");
    Separator separator = new Separator("scrubber", feed);
    ProcessSystem process = new ProcessSystem("dry");
    process.add(feed);
    process.add(separator);
    process.run();

    LineList lineList = new LineList(process).setDesignPressureMargin(0.10, 2.0).setSchedule("80");
    List<LineListItem> items = lineList.generate();
    assertEquals(2, items.size(), lineList.toJson());
    assertFalse(lineList.getWarnings().isEmpty());
    boolean skipped = false;
    for (String warning : lineList.getWarnings()) {
      skipped |= warning.contains("skipped");
    }
    assertTrue(skipped, lineList.getWarnings().toString());
    LineListItem inlet = items.get(0);
    double opBarg = inlet.getOperatingPressureBara() - LineList.ATM_BAR;
    assertTrue(inlet.getDesignPressureBarg() >= opBarg + 2.0 - 1e-9);
    assertEquals("80", inlet.getSchedule());
  }

  /** Mirrors the usage snippet in docs/process/mechanical_design/line_list_and_signal_budget.md. */
  @Test
  void documentationExample() {
    ProcessSystem process = buildProcess();

    LineList lineList = new LineList(process);
    lineList.setSchedule("40").setLineNumberPrefix("20");
    lineList.generate();
    for (LineListItem item : lineList.getItems()) {
      String row = item.getLineNumber() + " " + item.getService() + " NPS " + item.getNominalPipeSizeInch() + " "
          + item.getVelocityMPerS() + " m/s";
      assertNotNull(row);
    }
    String csv = lineList.toCsv();
    String json = lineList.toJson();

    InstrumentScheduleGenerator instruments = new InstrumentScheduleGenerator(process);
    instruments.generate();
    Map<String, Integer> installed = instruments.getSignalBudget();
    Map<String, Integer> withSpare = instruments.getSignalBudget(0.20);

    assertFalse(csv.isEmpty());
    assertFalse(json.isEmpty());
    assertTrue(withSpare.get("AI") >= installed.get("AI"));
  }
}
