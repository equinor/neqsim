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
import neqsim.process.costestimation.CostEstimationCalculator;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.DriverType;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerType;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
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
    assertTrue(
        separator.getPurchasedCostEach() > 0 && separator.getBareModuleCostEach() > separator.getPurchasedCostEach());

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
   * The workbook is a valid Office Open XML package with the cover, basis, list, valve, summary and holds sheets; HTML,
   * CSV and JSON carry the same items.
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

  /**
   * Core correlations use their published basis: Turton escalated from CEPCI 397, Turton vessel bare module with B1/B2,
   * Seider sieve trays (D in ft, CE 567), Towler and Sinnott explosion-proof motor (CEPCI 532.9), the minimum practical
   * vessel wall and a shell-and-tube dry weight of 15 to 45 kg per m2.
   */
  @Test
  void coreCorrelationsUseTheirPublishedBasis() {
    CostEstimationCalculator turton = new CostEstimationCalculator(CostEstimationCalculator.CEPCI_TURTON_2001);
    CostEstimationCalculator doubled = new CostEstimationCalculator(2.0 * CostEstimationCalculator.CEPCI_TURTON_2001);
    assertEquals(2.0 * turton.calcShellTubeHeatExchangerCost(100.0), doubled.calcShellTubeHeatExchangerCost(100.0),
        1e-6);
    assertEquals(1000.0 * (1.49 + 1.52), turton.calcVesselBareModuleCost(1000.0, 0.0, 0.5, true), 1e-6);
    assertEquals(1000.0 * (2.25 + 1.82 * CostEstimationCalculator.getVesselPressureFactor(50.0, 2.0)),
        turton.calcVesselBareModuleCost(1000.0, 50.0, 2.0, false), 1e-6);

    CostEstimationCalculator seider = new CostEstimationCalculator(CostEstimationCalculator.CEPCI_SEIDER_2013);
    assertEquals(20 * 468.0 * Math.exp(0.1482 * 1.8 * 3.28084), seider.calcSieveTraysCost(1.8, 20), 1e-6);
    CostEstimationCalculator towler = new CostEstimationCalculator(CostEstimationCalculator.CEPCI_TOWLER_2010);
    assertEquals(-1100.0 + 2100.0 * Math.pow(100.0, 0.6), towler.calcExplosionProofMotorCost(100.0), 1e-6);

    assertEquals(0.010, SeparatorMechanicalDesign.minimumPracticalWallThickness(2.8), 1e-12);
    assertEquals(0.012, SeparatorMechanicalDesign.minimumPracticalWallThickness(3.5), 1e-12);

    ProcessSystem p = separation();
    Cooler cooler = (Cooler) p.getUnit("gas cooler");
    cooler.initMechanicalDesign();
    HeatExchangerMechanicalDesign design = (HeatExchangerMechanicalDesign) cooler.getMechanicalDesign();
    design.setManualSelection(HeatExchangerType.SHELL_AND_TUBE);
    design.calcDesign();
    double kgPerM2 = design.getSelectedSizingResult().getEstimatedWeight() / design.getHeatTransferArea();
    assertTrue(kgPerM2 > 15.0 && kgPerM2 < 45.0, "shell and tube kg/m2 " + kgPerM2);
  }

  /**
   * Multistage pumps carry the square root of their stages, compressors are priced per compression section from the
   * pressure ratio, the vessel pressure factor follows the code wall, and a reference below the fabrication floor is
   * left out of the median.
   */
  @Test
  void stageSectionWallAndFloorRules() {
    ProcessSystem p = separation();
    Pump pump = (Pump) p.getUnit("oil pump");
    pump.initMechanicalDesign();
    pump.getMechanicalDesign().calcDesign();
    int stages = ((neqsim.process.mechanicaldesign.pump.PumpMechanicalDesign) pump.getMechanicalDesign())
        .getNumberOfStages();
    neqsim.process.costestimation.pump.PumpCostEstimate pumpCost = new neqsim.process.costestimation.pump.PumpCostEstimate(
        (neqsim.process.mechanicaldesign.pump.PumpMechanicalDesign) pump.getMechanicalDesign());
    assertTrue(stages > 1, "high-head oil pump is multistage");
    assertEquals(Math.sqrt(stages), pumpCost.getStageFactor(), 1e-12);

    Compressor compressor = (Compressor) p.getUnit("export compressor");
    compressor.initMechanicalDesign();
    compressor.getMechanicalDesign().calcDesign();
    neqsim.process.costestimation.compressor.CompressorCostEstimate compressorCost = new neqsim.process.costestimation.compressor.CompressorCostEstimate(
        (neqsim.process.mechanicaldesign.compressor.CompressorMechanicalDesign) compressor.getMechanicalDesign());
    double ratio = compressor.getOutletStream().getPressure("bara") / compressor.getInletStream().getPressure("bara");
    compressorCost.setMaxPressureRatioPerSection(1.5);
    assertEquals((int) Math.ceil(Math.log(ratio) / Math.log(1.5) - 1e-9), compressorCost.getNumberOfSections());
    compressorCost.setNumberOfStages(1);
    assertEquals(1, compressorCost.getNumberOfSections());

    assertEquals(10.0, CostEstimationCalculator.getVesselPressureFactorFromWall(0.063), 1e-9);
    assertEquals(1.0, CostEstimationCalculator.getVesselPressureFactorFromWall(0.004), 1e-12);

    List<EquipmentCostBenchmark.Reference> refs = new java.util.ArrayList<EquipmentCostBenchmark.Reference>();
    refs.add(new EquipmentCostBenchmark.Reference("A", 300.0, true));
    refs.add(new EquipmentCostBenchmark.Reference("B", 50.0, true));
    refs.get(1).markBelowFloor();
    assertEquals(200.0, EquipmentCostBenchmark.median(100.0, refs), 1e-12, "reference below floor left out");
  }

  /** Standard motor sizes are selected upwards. */
  @Test
  void selectsStandardMotorRatings() {
    assertEquals(75.0, EquipmentList.motorRating(70.0), 1e-9);
    assertEquals(90.0, EquipmentList.motorRating(75.1), 1e-9);
    assertEquals(5600.0, EquipmentList.motorRating(5500.0), 1e-9);
  }

  /**
   * The reference correlations reproduce published values: Turton vessel pressure factor (1.1 barg, 3.0 m: 1.09),
   * Towler and Sinnott U-tube exchanger (100 m2: 28 000 + 54 x 100^1.2 USD at CEPCI 532.9) and the median rule.
   */
  @Test
  void benchmarkCorrelationsReproducePublishedValues() {
    assertEquals(1.09, EquipmentCostBenchmark.turtonVesselPressureFactor(1.1, 3.0), 0.005);
    assertEquals(1.0, EquipmentCostBenchmark.turtonVesselPressureFactor(0.0, 0.5), 1e-12);
    assertEquals(1.25, EquipmentCostBenchmark.turtonVesselPressureFactor(-0.8, 2.0), 1e-12);

    EquipmentListItem hx = new EquipmentListItem();
    hx.category = Category.HEAT_EXCHANGER;
    hx.equipmentType = "Heat exchanger, shell and tube (cooler)";
    hx.areaM2 = 100.0;
    hx.designPressureBarg = 0.0;
    List<EquipmentCostBenchmark.Reference> refs = EquipmentCostBenchmark.references(hx,
        EquipmentCostBenchmark.CEPCI_TOWLER_SINNOTT_2010);
    assertEquals(28000.0 + 54.0 * Math.pow(100.0, 1.2), refs.get(0).getCost(), 1e-6);
    assertTrue(refs.get(0).isInRange() && refs.get(1).isInRange());

    assertEquals(1.0, EquipmentCostBenchmark.towlerMaterialFactor("CS"), 1e-12);
    assertEquals(1.3, EquipmentCostBenchmark.towlerMaterialFactor("SS316L"), 1e-12);
    assertEquals(3.2, EquipmentCostBenchmark.towlerInstallationFactor(1.0), 1e-12);

    List<EquipmentCostBenchmark.Reference> two = new java.util.ArrayList<EquipmentCostBenchmark.Reference>();
    two.add(new EquipmentCostBenchmark.Reference("A", 300.0, true));
    two.add(new EquipmentCostBenchmark.Reference("B", 900.0, false));
    assertEquals(200.0, EquipmentCostBenchmark.median(100.0, two), 1e-12, "extrapolated reference left out");
  }

  /**
   * Every costed item is benchmarked; the median method sets purchased cost = median x material factor and installed
   * cost by the factorial method, while the NeqSim method keeps the NeqSim estimate.
   */
  @Test
  void benchmarksCostsAgainstPublishedMethods() {
    ProcessSystem p = separation();
    EquipmentList median = new EquipmentList(p);
    EquipmentList neqsim = new EquipmentList(p).setCostMethod(EquipmentList.CostMethod.NEQSIM);
    EquipmentListItem sep = item(median, "HP separator");
    assertTrue(sep.getBenchmarkMedian() > 0);
    assertTrue(
        sep.getBenchmarkReferences().contains("Towler & Sinnott") && sep.getBenchmarkReferences().contains("Seider"));
    double fm = EquipmentCostBenchmark.towlerMaterialFactor(sep.getMaterial());
    assertEquals(sep.getBenchmarkMedian() * fm, sep.getPurchasedCostEach(), 1e-6 * sep.getPurchasedCostEach());
    assertEquals(sep.getBenchmarkMedian() * EquipmentCostBenchmark.towlerInstallationFactor(fm),
        sep.getBareModuleCostEach(), 1e-6 * sep.getBareModuleCostEach());
    EquipmentListItem sepNeqsim = item(neqsim, "HP separator");
    assertEquals(sepNeqsim.getNeqsimBareModuleCost(), sepNeqsim.getBareModuleCostEach(), 1e-9);
    for (EquipmentListItem i : median.getItems()) {
      assertFalse(Double.isNaN(i.getBenchmarkMedian()), "benchmarked: " + i.getName());
    }
    EquipmentList calibrated = new EquipmentList(p).setCalibrationFactor(Category.PUMP, 1.2);
    assertEquals(1.2 * item(median, "oil pump").getPurchasedCostEach(),
        item(calibrated, "oil pump").getPurchasedCostEach(), 1e-6 * item(median, "oil pump").getPurchasedCostEach());
  }

  /** Subsequent getters and exports use the current currency, tags and installed drivers. */
  @Test
  void refreshesListAfterSettingsChange() {
    EquipmentList list = new EquipmentList(separation());
    EquipmentListItem initial = item(list, "export compressor");
    double usd = initial.getPurchasedCostEach();
    double priorPower = (Double) list.totals().get("installedDriverPower_kW");
    list.setTag("export compressor", "20-K-100").setCurrency("NOK", 10.0).setInstalledSpares(Category.COMPRESSOR, 1);
    EquipmentListItem revised = item(list, "export compressor");
    assertEquals("20-K-100", revised.getTag());
    assertEquals(10.0 * usd, revised.getPurchasedCostEach(), usd * 1e-9);
    assertEquals(2, revised.getInstalled());
    assertEquals(priorPower + revised.getDriverRatingKw(), (Double) list.totals().get("installedDriverPower_kW"), 1e-6);
  }

  /** Gas turbines and electric motors have different purchase estimates and reference scopes. */
  @Test
  void costsSelectedCompressorDriver() {
    EquipmentList list = new EquipmentList(separation()).setCostMethod(EquipmentList.CostMethod.NEQSIM);
    EquipmentListItem motor = item(list, "export compressor");
    list.setGasTurbineDriverAbove(0.0);
    EquipmentListItem turbine = item(list, "export compressor");
    assertEquals("Gas turbine", turbine.getDriver());
    assertTrue(turbine.getPurchasedCostEach() > motor.getPurchasedCostEach());
    list.setCostMethod(EquipmentList.CostMethod.MEDIAN_OF_METHODS);
    EquipmentListItem checked = item(list, "export compressor");
    assertEquals(turbine.getPurchasedCostEach(), checked.getPurchasedCostEach(), 1e-6);
    assertTrue(Double.isNaN(checked.getBenchmarkMedian()));
  }

  /** A configured drive and nameplate control the reported package, regardless of the inference threshold. */
  @Test
  void costsExplicitDriverAndPreservesItsRating() {
    ProcessSystem process = separation();
    Compressor compressor = (Compressor) process.getUnit("export compressor");
    EquipmentList list = new EquipmentList(process).setCostMethod(EquipmentList.CostMethod.NEQSIM);
    compressor.setDriver(DriverType.GAS_TURBINE, 5000.0);
    EquipmentListItem first = item(list, compressor.getName());
    assertEquals(DriverType.GAS_TURBINE.getDisplayName(), first.getDriver());
    assertEquals(5000.0, first.getDriverRatingKw(), 0.0);
    assertTrue(Double.isNaN(first.getBenchmarkMedian()));
    compressor.setDriver(DriverType.GAS_TURBINE, 10000.0);
    list.generate();
    EquipmentListItem bigger = item(list, compressor.getName());
    assertTrue(bigger.getPurchasedCostEach() > first.getPurchasedCostEach());

    list.setGasTurbineDriverAbove(0.0);
    for (DriverType type : DriverType.values()) {
      compressor.setDriver(type, 5000.0);
      list.generate();
      EquipmentListItem row = item(list, compressor.getName());
      assertEquals(type.getDisplayName(), row.getDriver());
      assertEquals(5000.0, row.getDriverRatingKw(), 0.0);
      assertEquals(type == DriverType.ELECTRIC_MOTOR, Double.isFinite(row.getBenchmarkMedian()));
      if (type == DriverType.VFD_MOTOR) {
        assertTrue(Double.isNaN(row.getPurchasedCostEach()));
        assertEquals("Vendor quote", row.getCostBasis());
      } else {
        assertTrue(row.getPurchasedCostEach() > 0);
      }
    }
  }

  /** Turboexpanders use expander service and code irrespective of the compressor superclass. */
  @Test
  void describesExpanderAsTurbine() {
    ProcessSystem process = new ProcessSystem();
    SystemSrkEos gas = new SystemSrkEos(300.0, 40.0);
    gas.addComponent("methane", 1.0);
    Stream feed = new Stream("gas", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    Expander expander = new Expander("recovery", feed);
    expander.setOutletPressure(20.0);
    process.add(feed);
    process.add(expander);
    process.run();
    EquipmentListItem turbine = item(new EquipmentList(process), "recovery");
    assertEquals(Category.EXPANDER, turbine.getCategory());
    assertTrue(turbine.getCostBasis().contains("Expander correlation"), turbine.getCostBasis());
    assertTrue(turbine.getPurchasedCostEach() > 0);
    assertEquals("Expander / turbine", turbine.getEquipmentType());
    assertEquals("API 617", turbine.getDesignCode());
  }

  /** Extreme single stage and non-costed header must remain visible in the geometry export. */
  @Test
  void reviewGeometry() {
    ProcessSystem process = separation();
    Compressor compressor = (Compressor) process.getUnit("export compressor");
    compressor.setOutletPressure(5.0 * compressor.getInletStream().getPressure("bara"));
    process.run();
    EquipmentList list = new EquipmentList(process);
    assertEquals("Needs review", item(list, "export compressor").getDataStatus());
    String json = list.toJson();
    assertTrue(com.google.gson.JsonParser.parseString(json).getAsJsonObject().get("connections").toString()
        .contains("oil header"));
    assertTrue(json.contains("moduleWidth_m"));
  }
}
