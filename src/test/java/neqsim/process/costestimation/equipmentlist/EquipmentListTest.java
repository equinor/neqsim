package neqsim.process.costestimation.equipmentlist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the equipment list for cost estimation.
 *
 * @author esol
 */
public class EquipmentListTest {
  /**
   * Returns a wet gas-condensate fluid with CO2.
   *
   * @return fluid
   */
  private static SystemInterface fluid() {
    SystemInterface f = new SystemSrkEos(273.15 + 60.0, 70.0);
    f.addComponent("nitrogen", 0.5);
    f.addComponent("CO2", 2.5);
    f.addComponent("methane", 70.0);
    f.addComponent("ethane", 7.0);
    f.addComponent("propane", 4.0);
    f.addComponent("n-butane", 2.0);
    f.addComponent("n-hexane", 2.0);
    f.addComponent("n-octane", 3.0);
    f.addComponent("water", 9.0);
    f.setMixingRule("classic");
    f.setMultiPhaseCheck(true);
    return f;
  }

  /**
   * Builds a separation process: inlet separator, gas cooling, scrubbing and compression, oil letdown and pumping.
   *
   * @return solved process system
   */
  private static ProcessSystem separation() {
    ProcessSystem p = new ProcessSystem("Separation");
    Stream feed = new Stream("well stream", fluid());
    feed.setFlowRate(150000.0, "kg/hr");
    p.add(feed);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("HP separator", feed);
    p.add(separator);
    Cooler cooler = new Cooler("gas cooler", separator.getGasOutStream());
    cooler.setOutTemperature(273.15 + 30.0);
    p.add(cooler);
    Separator scrubber = new Separator("suction scrubber", cooler.getOutletStream());
    p.add(scrubber);
    Compressor compressor = new Compressor("export compressor", scrubber.getGasOutStream());
    compressor.setOutletPressure(140.0);
    p.add(compressor);
    ThrottlingValve valve = new ThrottlingValve("oil LCV", separator.getOilOutStream());
    valve.setOutletPressure(10.0);
    p.add(valve);
    Mixer mixer = new Mixer("oil header");
    mixer.addStream(valve.getOutletStream());
    p.add(mixer);
    Pump pump = new Pump("oil pump", mixer.getOutletStream());
    pump.setOutletPressure(60.0);
    p.add(pump);
    p.run();
    return p;
  }

  /**
   * Returns the item of a unit.
   *
   * @param list list
   * @param name unit name
   * @return item
   */
  private static EquipmentListItem item(EquipmentList list, String name) {
    for (EquipmentListItem item : list.getItems()) {
      if (item.getName().equals(name)) {
        return item;
      }
    }
    for (EquipmentListItem item : list.getValves()) {
      if (item.getName().equals(name)) {
        return item;
      }
    }
    throw new AssertionError("not listed: " + name);
  }

  /** Equipment is classified, tagged and given design data by the documented rules. */
  @Test
  void listsEquipmentWithDesignData() {
    EquipmentList list = new EquipmentList(separation());
    List<EquipmentListItem> items = list.generate();
    assertEquals(5, items.size(), "separator, cooler, scrubber, compressor, pump");
    assertEquals(1, list.getValves().size(), "the level valve is a bulk item");
    assertTrue(list.getNotListed().toString().contains("oil header"), "mixer is piping, not equipment");

    EquipmentListItem separator = item(list, "HP separator");
    assertEquals(Category.VESSEL, separator.getCategory());
    assertEquals("10-V-001", separator.getTag());
    assertEquals("Horizontal", separator.getOrientation());
    assertTrue(separator.getInnerDiameterMm() > 0 && separator.getLengthMm() > separator.getInnerDiameterMm());
    double mop = separator.getOperatingPressureBarg();
    double dp = separator.getDesignPressureBarg();
    assertTrue(dp >= Math.max(1.1 * mop, mop + 2.0) - 1e-9, "design pressure margin");
    assertEquals(0.0, dp * 2.0 - Math.rint(dp * 2.0), 1e-9, "rounded to 0.5 bar");
    assertEquals(Math.ceil((separator.getOperatingTemperatureMaxC() + 30.0) / 5.0) * 5.0,
        separator.getDesignTemperatureMaxC(), 1e-9);
    assertTrue(separator.getDesignTemperatureMinC() <= -10.0);
    assertEquals("22Cr duplex", separator.getMaterial(), "wet CO2 service at about 1.7 bara CO2");
    assertTrue(separator.getDryWeightTonnes() > 0);
    assertTrue(separator.getOperatingWeightTonnes() > separator.getDryWeightTonnes());
    assertTrue(separator.getTestWeightTonnes() > separator.getOperatingWeightTonnes());
    assertTrue(separator.getPurchasedCostEach() > 0 && separator.getBareModuleCostEach() > separator
        .getPurchasedCostEach());

    EquipmentListItem cooler = item(list, "gas cooler");
    assertEquals("10-E-001", cooler.getTag());
    assertTrue(cooler.getAreaM2() > 0, "area from the exchanger sizing");
    assertTrue(cooler.getEquipmentType().contains("shell and tube"), "above the gasketed-plate pressure limit");

    EquipmentListItem compressor = item(list, "export compressor");
    assertEquals("10-K-001", compressor.getTag());
    assertTrue(compressor.getDriverRatingKw() >= 1.10 * compressor.getPowerKw());
    assertEquals(compressor.getDriverRatingKw(), EquipmentList.motorRating(compressor.getDriverRatingKw()), 1e-9);
    assertTrue(compressor.getDryWeightTonnes() < 100.0, "casing weight in a sensible range");
    assertFalse(compressor.getHolds().isEmpty(), "settle-out pressure is a hold");

    EquipmentListItem pump = item(list, "oil pump");
    assertEquals("10-P-001", pump.getTag());
    assertTrue(pump.getDriverRatingKw() >= 1.10 * pump.getPowerKw());
    assertTrue(pump.getSize().contains("m3/h"));

    EquipmentListItem valve = item(list, "oil LCV");
    assertEquals(Category.VALVE, valve.getCategory());
    assertTrue(valve.getTag().startsWith("10-CV-"));
  }

  /** Sparing, project tags and area numbers change quantities, totals and tags. */
  @Test
  void appliesSparingTagsAndAreas() {
    ProcessSystem p = separation();
    EquipmentList single = new EquipmentList(p);
    double pumpCost = item(single, "oil pump").getPurchasedCostEach();
    EquipmentList spared = new EquipmentList(p).setInstalledSpares(Category.PUMP, 1).setTag("HP separator",
        "20-VA-001");
    EquipmentListItem pump = item(spared, "oil pump");
    assertEquals(1, pump.getOperating());
    assertEquals(2, pump.getInstalled());
    assertEquals("2 x 100%", pump.getSparing());
    assertEquals(2.0 * pumpCost, pump.getPurchasedCostTotal(), 1e-6 * pumpCost);
    assertEquals("20-VA-001", item(spared, "HP separator").getTag());

    ProcessModel model = new ProcessModel();
    model.add("Separation", p);
    EquipmentList areas = new EquipmentList(model).setAreaNumber("Separation", "21");
    assertEquals("21-V-001", item(areas, "HP separator").getTag());
  }

  /**
   * The workbook is a valid Office Open XML package with the cover, basis, list, valve, summary and holds sheets;
   * HTML, CSV and JSON carry the same items.
   *
   * @param dir temporary directory
   * @throws Exception on failure
   */
  @Test
  void writesWorkbookHtmlCsvAndJson(@TempDir Path dir) throws Exception {
    EquipmentList list = new EquipmentList(separation()).setProjectName("Test project").setDocumentNumber("T-001");
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    list.writeXlsx(bytes);
    Set<String> entries = new HashSet<String>();
    ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    String sheet3 = "";
    for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
      entries.add(e.getName());
      ByteArrayOutputStream part = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int n = zip.read(buffer); n > 0; n = zip.read(buffer)) {
        part.write(buffer, 0, n);
      }
      factory.newDocumentBuilder().parse(new ByteArrayInputStream(part.toByteArray()));
      if (e.getName().equals("xl/worksheets/sheet3.xml")) {
        sheet3 = new String(part.toByteArray(), StandardCharsets.UTF_8);
      }
    }
    assertTrue(entries.contains("[Content_Types].xml"));
    assertTrue(entries.contains("xl/workbook.xml"));
    for (int i = 1; i <= 6; i++) {
      assertTrue(entries.contains("xl/worksheets/sheet" + i + ".xml"), "sheet " + i);
    }
    assertTrue(sheet3.contains("10-V-001") && sheet3.contains("HP separator"));
    assertTrue(sheet3.contains("paperSize=\"8\""), "A3");

    String html = list.toHtml();
    assertTrue(html.contains("EQUIPMENT LIST") && html.contains("10-K-001") && html.contains("T-001"));
    String csv = list.toCsv();
    assertEquals(1 + list.getItems().size() + list.getValves().size(), csv.trim().split("\n").length);
    @SuppressWarnings("unchecked")
    Map<String, Object> json = new com.google.gson.Gson().fromJson(list.toJson(), Map.class);
    assertEquals("neqsim.equipment_list.v1", json.get("schema"));
    assertEquals(list.getItems().size(), ((List<?>) json.get("equipment")).size());

    Path xlsx = dir.resolve("list.xlsx");
    list.export(xlsx);
    assertTrue(Files.size(xlsx) > 1000);
    list.export(dir.resolve("list.html"));
    assertTrue(Files.exists(dir.resolve("list.html")));
  }

  /** The heat exchanger mechanical design reports its sized area, so the cost uses the area. */
  @Test
  void heatExchangerDesignReportsSizedArea() {
    ProcessSystem p = separation();
    Cooler cooler = (Cooler) p.getUnit("gas cooler");
    cooler.initMechanicalDesign();
    HeatExchangerMechanicalDesign design = (HeatExchangerMechanicalDesign) cooler.getMechanicalDesign();
    design.calcDesign();
    assertTrue(design.getHeatTransferArea() > 0);
    assertEquals(design.getSelectedSizingResult().getRequiredArea(), design.getHeatTransferArea(), 1e-9);
  }

  /** Standard motor sizes are selected upwards. */
  @Test
  void selectsStandardMotorRatings() {
    assertEquals(75.0, EquipmentList.motorRating(70.0), 1e-9);
    assertEquals(90.0, EquipmentList.motorRating(75.1), 1e-9);
    assertEquals(5600.0, EquipmentList.motorRating(5500.0), 1e-9);
  }
}
