package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.equipment.util.Recycle;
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
import neqsim.thermo.system.SystemSpanWagnerEos;
import neqsim.thermo.phase.PhaseType;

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
  void sharesSequenceOnlyWhenExportedAreaCodesCollide() {
    ProcessModel model = new ProcessModel();
    for (String name : new String[] {"Compression 1", "Compression 2", "Utilities"}) {
      ProcessSystem area = new ProcessSystem(name);
      SystemInterface fluid = new SystemSrkEos(300.0, 20.0);
      fluid.addComponent("methane", 1.0);
      fluid.setMixingRule("classic");
      Stream gas = new Stream("feed", fluid);
      gas.setFlowRate(1000.0, "kg/hr");
      area.add(gas);
      area.run();
      model.add(name, area);
    }

    LineList list = new LineList(model);
    for (int generation = 0; generation < 2; generation++) {
      assertEquals(3, list.generate().size());
      JsonArray lines = JsonParser.parseString(list.toJson()).getAsJsonObject().getAsJsonArray("lines");
      String[] csv = list.toCsv().split("\n");
      assertEquals(3, lines.size());
      assertEquals(4, csv.length);
      String[] expected = {"COMPRESSIO-G-001", "COMPRESSIO-G-002", "UTILITIES-G-001"};
      for (int i = 0; i < expected.length; i++) {
        assertEquals(expected[i], lines.get(i).getAsJsonObject().get("lineNumber").getAsString());
        assertEquals(expected[i], csv[i + 1].split(",", 2)[0]);
      }
    }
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

  @Test
  void rejectsMissingSourcesAndInvalidScreeningInputs() {
    assertThrows(IllegalArgumentException.class, () -> new LineList((ProcessSystem) null));
    assertThrows(IllegalArgumentException.class, () -> new LineList((ProcessModel) null));
    LineList list = new LineList(new ProcessSystem());
    assertThrows(IllegalArgumentException.class, () -> list.setMaximumPressureGradient(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> list.setPipeRoughness(-0.001));
    assertThrows(IllegalArgumentException.class, () -> list.setVelocityLimits(20, 4, 3));
    assertThrows(IllegalArgumentException.class, () -> list.setVelocityLimits(0, 0, 3));
    assertThrows(IllegalArgumentException.class, () -> list.setErosionalVelocity(122, Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> list.setDesignPressureMargin(0.1, -1));
    assertThrows(IllegalArgumentException.class, () -> list.setDesignTemperatureMargin(-10));
    list.setPipeRoughness(0).setVelocityLimits(20, 0, 3).setDesignPressureMargin(0).setDesignTemperatureMargin(0);
  }

  @Test
  void unsizedLineIsRejectedAndExportsNullInJson() {
    LineList list = new LineList(buildProcess()).setErosionalVelocity(1.0e-12, 0.8);
    List<LineListItem> items = list.generate();
    assertEquals(6, items.size());
    JsonArray rows = JsonParser.parseString(list.toJson()).getAsJsonObject().getAsJsonArray("lines");
    for (int i = 0; i < items.size(); i++) {
      assertFalse(items.get(i).isAcceptable());
      assertTrue(Double.isNaN(items.get(i).getNominalPipeSizeInch()));
      assertFalse(items.get(i).getWarnings().isEmpty());
      assertTrue(rows.get(i).getAsJsonObject().get("nominalPipeSizeInch").isJsonNull());
      assertTrue(rows.get(i).getAsJsonObject().get("pressureGradientPaPerM").isJsonNull());
    }
  }

  @Test
  void settingsRemainTraceableUntilRegeneration() {
    LineList list = new LineList(buildProcess());
    list.generate();
    String initial = list.toJson();
    list.setSchedule("80").setMaximumPressureGradient(1.0e-12);
    assertEquals(initial, list.toJson());
    List<LineListItem> items = list.generate();
    assertEquals("80",
        JsonParser.parseString(list.toJson()).getAsJsonObject().getAsJsonObject("basis").get("schedule").getAsString());
    assertEquals(6, items.size());
    for (LineListItem item : items) {
      assertEquals("80", item.getSchedule());
      assertFalse(item.isAcceptable());
      assertTrue(item.getPressureGradientPaPerM() > 1.0e-12);
    }
  }

  @Test
  void followsWrapperChainWithoutExplicitRegistration() {
    ProcessSystem process = buildProcess();
    Cooler cooler = (Cooler) process.getUnit("after cooler");
    Stream wrapper = new Stream("inner", cooler.getOutletStream());
    Stream outer = new Stream("outer", wrapper);
    Cooler next = new Cooler("next cooler", outer);
    next.setOutletTemperature(298.15);
    process.add(next);
    process.run();
    List<LineListItem> items = new LineList(process).generate();
    assertNotNull(line(items, "after cooler", "next cooler"));
    assertEquals(7, items.size());
  }

  @Test
  void multiInletRecycleKeepsDistinctLinesAtMixingPoint() {
    ProcessSystem process = new ProcessSystem();
    Stream feed = (Stream) buildProcess().getUnit("feed");
    Separator separator = new Separator("separator", feed);
    Recycle recycle = new Recycle("return header");
    recycle.addStream(separator.getGasOutStream());
    recycle.addStream(separator.getLiquidOutStream());
    recycle.setOutletStream(feed.clone("mixed"));
    process.add(feed);
    process.add(separator);
    process.add(recycle);
    process.run();

    List<LineListItem> items = new LineList(process).generate();
    assertEquals(4, items.size());
    int incoming = 0;
    double inletMassFlow = 0;
    for (LineListItem item : items) {
      if ("return header".equals(item.getToEquipment())) {
        assertEquals("separator", item.getFromEquipment());
        incoming++;
        inletMassFlow += item.getMassFlowKgPerHr();
      }
    }
    assertEquals(2, incoming);
    LineListItem mixed = line(items, "return header", LineList.BATTERY_LIMIT);
    assertNotNull(mixed);
    assertEquals(50000.0, inletMassFlow, 1e-6);
    assertEquals(inletMassFlow, mixed.getMassFlowKgPerHr(), 1e-6);
  }

  @Test
  void failedPropertyEvaluationIsVisibleAlongsideHealthyLines() {
    SystemInterface fluid = new SystemSrkEos(300, 30) {
      private static final long serialVersionUID = 1000L;

      @Override
      public void initProperties() {
        throw new IllegalStateException("test property failure");
      }
    };
    fluid.addComponent("methane", 1);
    fluid.setMixingRule("classic");
    fluid.init(0);
    ProcessSystem process = buildProcess();
    process.add(new Stream("unavailable", fluid));
    List<LineListItem> items = new LineList(process).generate();
    assertEquals(7, items.size());
    LineListItem failed = items.get(6);
    assertEquals("unavailable", failed.getStreamName());
    assertFalse(failed.isAcceptable());
    assertTrue(failed.getWarnings().toString().contains("test property failure"));
    assertTrue(line(items, "HP separator", "export compressor").isAcceptable());
  }

  /** Screens a flashed liquid CO2 stream whose EOS reports the generic liquid phase. */
  @Test
  void sizesSpanWagnerLiquidCarbonDioxide() {
    ProcessSystem process = new ProcessSystem();
    Stream feed = new Stream("liquid CO2", new SystemSpanWagnerEos(280.0, 50.0));
    feed.setFlowRate(10000.0, "kg/hr");
    process.add(feed);
    process.run();
    LineListItem item = new LineList(process).setVelocityLimits(35.0, 0.0, 1.0).generate().get(0);
    assertEquals("liquid", item.getService());
    assertTrue(item.isAcceptable(), item.getWarnings().toString());
    assertEquals(893.9, item.getMixtureDensityKgPerM3(), 0.5);
    assertEquals(3.0, item.getNominalPipeSizeInch(), 0.0);
    assertEquals(0.65, item.getVelocityMPerS(), 0.01);
    NorsokP002LineSizingValidator rule = new NorsokP002LineSizingValidator().setMaximumLiquidVelocityMPerS(1.0);
    assertEquals(item.getNominalPipeSizeInch(), rule.recommendNominalPipeSize(feed.getFluid(), "40").getAsDouble());
    LineListItem defaultSize = new LineList(process).generate().get(0);
    assertTrue(defaultSize.isAcceptable(), defaultSize.getWarnings().toString());
    assertEquals(2.0, defaultSize.getNominalPipeSizeInch(), 0.0);
    assertEquals(1.44, defaultSize.getVelocityMPerS(), 0.01);
    assertEquals(PhaseType.LIQUID, feed.getFluid().getPhase(0).getType());
  }
}
