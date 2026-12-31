package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link DrawioPfdExporter}, {@link DrawioSymbolClassifier} and {@link DrawioSymbolLibrary}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class DrawioPfdExporterTest {
  /**
   * Creates a gas-condensate-water test fluid.
   *
   * @return fluid
   */
  private static SystemInterface fluid() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 60.0, 50.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 6.0);
    fluid.addComponent("propane", 4.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.addComponent("n-heptane", 8.0);
    fluid.addComponent("water", 10.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Builds the separation area.
   *
   * @return separation process
   */
  private static ProcessSystem separation() {
    ProcessSystem process = new ProcessSystem("Separation");
    Stream feed = new Stream("well stream", fluid());
    feed.setFlowRate(100000.0, "kg/hr");
    process.add(feed);
    ThrottlingValve choke = new ThrottlingValve("inlet choke", feed);
    choke.setOutletPressure(40.0);
    process.add(choke);
    Heater heater = new Heater("inlet heater", choke.getOutletStream());
    heater.setOutTemperature(273.15 + 70.0);
    process.add(heater);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("HP separator", heater.getOutletStream());
    process.add(separator);
    Pump pump = new Pump("oil pump", separator.getOilOutStream());
    pump.setOutletPressure(60.0);
    process.add(pump);
    ThrottlingValve water = new ThrottlingValve("water valve", separator.getWaterOutStream());
    water.setOutletPressure(5.0);
    process.add(water);
    return process;
  }

  /**
   * Builds the compression area fed by the separator gas of the separation area.
   *
   * @param separation separation area
   * @return compression process
   */
  private static ProcessSystem compression(ProcessSystem separation) {
    ThreePhaseSeparator hp = (ThreePhaseSeparator) separation.getUnit("HP separator");
    ProcessSystem process = new ProcessSystem("Compression");
    Cooler cooler = new Cooler("suction cooler", hp.getGasOutStream());
    cooler.setOutTemperature(273.15 + 30.0);
    process.add(cooler);
    Separator scrubber = new Separator("suction scrubber", cooler.getOutletStream());
    process.add(scrubber);
    Compressor compressor = new Compressor("export compressor", scrubber.getGasOutStream());
    compressor.setOutletPressure(120.0);
    process.add(compressor);
    Mixer mixer = new Mixer("liquid collector");
    mixer.addStream(scrubber.getLiquidOutStream());
    process.add(mixer);
    return process;
  }

  /**
   * Parses draw.io XML.
   *
   * @param xml file content
   * @return DOM document
   * @throws Exception on parse failure
   */
  private static Document parse(String xml) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
  }

  /**
   * Writes an example drawing to {@code $DRAWIO_EXAMPLES_DIR} (set by the draw.io render workflow) for rendering with
   * the real draw.io; does nothing when the variable is not set.
   *
   * @param exporter exporter
   * @param name file stem
   * @throws java.io.IOException if writing fails
   */
  private static void writeExample(DrawioPfdExporter exporter, String name) throws java.io.IOException {
    String dir = System.getenv("DRAWIO_EXAMPLES_DIR");
    if (dir != null && !dir.trim().isEmpty()) {
      exporter.export(java.nio.file.Paths.get(dir, name + ".drawio"));
    }
  }

  /**
   * Counts occurrences of a text.
   *
   * @param text text
   * @param token token
   * @return count
   */
  private static int count(String text, String token) {
    int n = 0;
    int i = text.indexOf(token);
    while (i >= 0) {
      n++;
      i = text.indexOf(token, i + token.length());
    }
    return n;
  }

  /**
   * The stencil library loads, every symbol has ports and encodes to a draw.io stencil style.
   */
  @Test
  void symbolLibraryLoads() {
    DrawioSymbolLibrary library = DrawioSymbolLibrary.getInstance();
    assertTrue(library.getSymbols().size() >= 60);
    for (DrawioSymbolLibrary.Symbol symbol : library.getSymbols().values()) {
      assertTrue(symbol.getStyle().startsWith("shape=stencil("), symbol.getKey());
      assertTrue(symbol.getWidth() > 0 && symbol.getHeight() > 0, symbol.getKey());
    }
    assertTrue(library.get("separator_three_phase").hasPort("N"));
    assertTrue(library.get("compressor").hasPort("W"));
  }

  /**
   * A single process system becomes an editable black-and-white PFD with stream numbers, legend, title block and a
   * stream-data sheet.
   *
   * @param dir temporary directory
   * @throws Exception on failure
   */
  @Test
  void exportsProcessSystem(@TempDir Path dir) throws Exception {
    ProcessSystem process = separation();
    process.run();
    DrawioPfdExporter exporter = new DrawioPfdExporter(process).setDrawingNumber("T-PFD").setDate("2026-01-01");
    Path file = dir.resolve("separation.drawio");
    exporter.export(file);
    writeExample(exporter, "separation");
    String xml = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    Document document = parse(xml);
    NodeList diagrams = document.getElementsByTagName("diagram");
    assertEquals(2, diagrams.getLength(), "one process sheet and one stream-data sheet");
    assertTrue(xml.contains("HP separator"));
    assertTrue(xml.contains("oil pump"));
    assertTrue(xml.contains("T-PFD-001"));
    assertTrue(xml.contains("Process flow diagram"));
    assertTrue(xml.contains("well stream"));
    assertTrue(count(xml, "shape=stencil(") > 10);
    assertTrue(exporter.getWarnings().isEmpty(), exporter.getWarnings().toString());
    // Black and white by default: every stroke and font colour is black.
    Matcher m = Pattern.compile("(strokeColor|fontColor)=(#[0-9A-Fa-f]{6})").matcher(xml);
    while (m.find()) {
      assertEquals("#000000", m.group(2).toUpperCase(), "non-black " + m.group(1));
    }
    // Three-phase separator outlets: gas from the top (exitY=0), water from the bottom (exitY=1).
    assertTrue(xml.contains("exitX=0.50;exitY=0;"));
    assertTrue(xml.contains("exitX=0.45;exitY=1;"));
  }

  /**
   * A process model gives an overview sheet and reciprocal off-page connectors between areas.
   *
   * @throws Exception on failure
   */
  @Test
  void exportsProcessModelWithOffPageConnectors() throws Exception {
    ProcessSystem sep = separation();
    sep.run();
    ProcessSystem comp = compression(sep);
    comp.run();
    ProcessModel model = new ProcessModel();
    model.add("Separation", sep);
    model.add("Compression", comp);
    DrawioPfdExporter exporter = new DrawioPfdExporter(model).setDrawingNumber("M").setIncludeStreamTables(false);
    String xml = exporter.toXml();
    Document document = parse(xml);
    NodeList diagrams = document.getElementsByTagName("diagram");
    assertEquals(3, diagrams.getLength(), "overview + two area sheets");
    assertEquals("Overview", ((Element) diagrams.item(0)).getAttribute("name"));
    // Separation sheet (M-002) points to the compression sheet (M-003) and back.
    assertTrue(xml.contains("To Compression / suction cooler"));
    assertTrue(xml.contains("From Separation / HP separator"));
    assertTrue(xml.contains("&lt;b&gt;M-003&lt;/b&gt;"));
    assertTrue(xml.contains("&lt;b&gt;M-002&lt;/b&gt;"));
  }

  /**
   * The overview puts areas in flow order, draws platform frames from the groups, routes the declared hand-offs between
   * platforms and keeps every line inside the sheet.
   *
   * @throws Exception on failure
   */
  @Test
  void overviewShowsGroupsFlowOrderAndDeclaredHandOffs() throws Exception {
    ProcessSystem sep = separation();
    sep.run();
    ProcessSystem comp = compression(sep);
    comp.run();
    ProcessSystem sep2 = separation();
    sep2.run();
    ProcessModel model = new ProcessModel();
    model.add("P1 Compression", comp);
    model.add("P1 Separation", sep);
    model.add("P2 Separation", sep2);
    DrawioPfdExporter exporter = new DrawioPfdExporter(model).setDrawingNumber("M").setIncludeStreamTables(false)
        .setAreaGroup("P1 Compression", "P1").setAreaGroup("P1 Separation", "P1").setAreaGroup("P2 Separation", "P2")
        .addAreaConnection("P1", "P2", "Export gas B1").addAreaConnection("P2", "P1", "Return gas B2");
    String xml = exporter.toXml();
    Document document = parse(xml);
    NodeList diagrams = document.getElementsByTagName("diagram");
    Element overview = (Element) diagrams.item(0);
    assertEquals("Overview", overview.getAttribute("name"));
    double separationX = -1;
    double compressionX = -1;
    int frames = 0;
    NodeList cells = overview.getElementsByTagName("mxCell");
    for (int i = 0; i < cells.getLength(); i++) {
      Element cell = (Element) cells.item(i);
      String id = cell.getAttribute("id");
      NodeList geo = cell.getElementsByTagName("mxGeometry");
      if (geo.getLength() == 0 || !"1".equals(cell.getAttribute("vertex"))) {
        continue;
      }
      Element g = (Element) geo.item(0);
      if ("ov0".equals(id)) {
        compressionX = Double.parseDouble(g.getAttribute("x"));
      } else if ("ov1".equals(id)) {
        separationX = Double.parseDouble(g.getAttribute("x"));
      } else if (id.matches("ovg\\d+")) {
        frames++;
      }
    }
    assertEquals(2, frames, "one frame per platform");
    assertTrue(separationX < compressionX, "separation feeds compression, so it is drawn to the left");
    assertTrue(xml.contains("Export gas B1"));
    assertTrue(xml.contains("Return gas B2"));
    assertTrue(xml.contains("source=\"ovg0\" target=\"ovg1\""));
    assertTrue(xml.contains("source=\"ovg1\" target=\"ovg0\""));
  }

  /**
   * An area that holds only boundary streams without a line gets no sheet; the overview block names the streams and the
   * other area sheets keep their drawing numbers.
   *
   * @throws Exception on failure
   */
  @Test
  void areaWithOnlyUnconnectedStreamsGetsNoSheet() throws Exception {
    ProcessSystem sep = separation();
    sep.run();
    ProcessSystem imports = new ProcessSystem("Imports");
    Stream boundary = new Stream("B01 import", fluid());
    boundary.setFlowRate(1000.0, "kg/hr");
    imports.add(boundary);
    imports.run();
    ProcessModel model = new ProcessModel();
    model.add("Imports", imports);
    model.add("Separation", sep);
    DrawioPfdExporter exporter = new DrawioPfdExporter(model).setDrawingNumber("M").setIncludeStreamTables(false);
    String xml = exporter.toXml();
    NodeList diagrams = parse(xml).getElementsByTagName("diagram");
    for (int i = 0; i < diagrams.getLength(); i++) {
      assertTrue(!((Element) diagrams.item(i)).getAttribute("name").startsWith("Imports"), "no sheet for Imports");
    }
    assertTrue(xml.contains("boundary streams only&lt;br&gt;B01 import"));
    assertTrue(xml.contains("M-002"), "the separation sheet is the first process sheet");
  }

  /**
   * A long train is split into several sheets joined by off-page connectors.
   */
  @Test
  void splitsLargeProcessIntoSheets() {
    ProcessSystem process = new ProcessSystem("Long train");
    Stream feed = new Stream("feed", fluid());
    process.add(feed);
    StreamInterface inlet = feed;
    for (int i = 1; i <= 12; i++) {
      Heater heater = new Heater("heater " + i, inlet);
      heater.setOutTemperature(273.15 + 20.0 + i);
      process.add(heater);
      inlet = heater.getOutletStream();
    }
    String xml = new DrawioPfdExporter(process).setMaxEquipmentPerSheet(5).setIncludeStreamTables(false).toXml();
    assertTrue(count(xml, "<diagram ") >= 3, "expected at least three sheets");
    assertTrue(xml.contains("To heater"));
    assertTrue(xml.contains("From heater"));
  }

  /**
   * Compressors with anti-surge recycles: each anti-surge valve carries a UIC controller bubble, and a sheet split
   * keeps every compressor on the same sheet as its own anti-surge valve.
   */
  @Test
  void drawsAntiSurgeLoopsOnOneSheet() {
    ProcessSystem process = new ProcessSystem("Two-stage compression");
    Stream feed = new Stream("feed gas", fluid());
    feed.setFlowRate(60000.0, "kg/hr");
    process.add(feed);
    StreamInterface inlet = feed;
    double[] pressures = {90.0, 150.0};
    for (int stage = 1; stage <= 2; stage++) {
      Mixer suction = new Mixer("stage " + stage + " suction mixer");
      suction.addStream(inlet);
      process.add(suction);
      Cooler cooler = new Cooler("stage " + stage + " cooler", suction.getOutletStream());
      cooler.setOutTemperature(273.15 + 30.0);
      process.add(cooler);
      Separator scrubber = new Separator("stage " + stage + " scrubber", cooler.getOutletStream());
      process.add(scrubber);
      Compressor compressor = new Compressor("stage " + stage + " compressor", scrubber.getGasOutStream());
      compressor.setOutletPressure(pressures[stage - 1]);
      process.add(compressor);
      neqsim.process.equipment.splitter.Splitter tee = new neqsim.process.equipment.splitter.Splitter(
          "stage " + stage + " tee", compressor.getOutletStream(), 2);
      tee.setSplitFactors(new double[] {0.97, 0.03});
      process.add(tee);
      ThrottlingValve asv = new ThrottlingValve("stage " + stage + " anti-surge valve", tee.getSplitStream(1));
      asv.setOutletPressure(stage == 1 ? 60.0 : 90.0);
      process.add(asv);
      asv.setController(new neqsim.process.controllerdevice.AntiSurgeController("UIC-" + stage, compressor, asv));
      Stream guess = new Stream("stage " + stage + " recycle", tee.getSplitStream(1).getFluid().clone());
      guess.setFlowRate(1800.0, "kg/hr");
      neqsim.process.equipment.util.Recycle recycle = new neqsim.process.equipment.util.Recycle(
          "stage " + stage + " recycle block");
      recycle.addStream(asv.getOutletStream());
      recycle.setOutletStream(guess);
      process.add(recycle);
      suction.addStream(guess);
      inlet = tee.getSplitStream(0);
    }
    process.run();
    DrawioPfdExporter exporter = new DrawioPfdExporter(process).setDetail(DrawioPfdExporter.Detail.CONTROL)
        .setMaxEquipmentPerSheet(7).setIncludeStreamTables(false);
    String xml = exporter.toXml();
    assertTrue(count(xml, "<diagram ") >= 2, "expected the process to be split");
    assertEquals(2, count(xml, "instrument=\"UIC\""), "one UIC per anti-surge valve");
    for (String page : xml.split("<diagram ")) {
      for (int stage = 1; stage <= 2; stage++) {
        boolean compressor = page.contains("stage " + stage + " compressor");
        boolean valve = page.contains("stage " + stage + " anti-surge valve");
        assertEquals(compressor, valve, "stage " + stage + " compressor and its anti-surge valve on one sheet");
      }
    }
  }

  /**
   * Every exported sheet is checked and repaired before it is written: the quality report has one line per process
   * sheet, the example models end with no overlapping symbols, lines through symbols or content off the sheet, and the
   * self-check can be turned off.
   */
  @Test
  void checksAndRepairsEverySheet() {
    ProcessSystem separation = separation();
    ProcessSystem compression = compression(separation);
    separation.run();
    compression.run();
    ProcessModel model = new ProcessModel();
    model.add("Inlet separation", separation);
    model.add("Gas compression", compression);
    DrawioPfdExporter exporter = new DrawioPfdExporter(model).setIncludeStreamTables(false);
    String xml = exporter.toXml();
    List<String> report = exporter.getQualityReport();
    int processSheets = count(xml, "<diagram ") - 1;
    assertEquals(processSheets, report.size(), report.toString());
    for (String line : report) {
      assertTrue(line.startsWith("Sheet "), line);
      assertFalse(line.contains("SYMBOL_OVERLAP") || line.contains("LINE_THROUGH_SYMBOL") || line.contains("OFF_SHEET"),
          line);
    }
    for (String warning : exporter.getWarnings()) {
      assertFalse(warning.contains("drawing defect"), warning);
    }
    DrawioPfdExporter unchecked = new DrawioPfdExporter(model).setIncludeStreamTables(false).setSelfCheck(false);
    unchecked.toXml();
    assertTrue(unchecked.getQualityReport().isEmpty());
  }

  /**
   * A DEXPI P&amp;ID gives a PFD of its main equipment with the DEXPI connections; inline piping components are only
   * counted in the notes.
   *
   * @throws Exception on failure
   */
  @Test
  void exportsDexpiPid() throws Exception {
    File dexpi = new File("neqsim-process/src/test/resources/dexpi/C01V04-VER.EX01.xml");
    if (!dexpi.exists()) {
      return;
    }
    String xml = DrawioPfdExporter.fromDexpi(dexpi).setDrawingNumber("DX").toXml();
    Document document = parse(xml);
    assertEquals(1, document.getElementsByTagName("diagram").getLength());
    assertTrue(xml.contains("P4711"));
    assertTrue(xml.contains("Centrifugal pump"));
    assertTrue(xml.contains("Reciprocating pump"));
    assertTrue(xml.contains("T4750"));
    assertTrue(xml.contains("inline piping components"));
    assertTrue(count(xml, "edge=\"1\"") >= 5, "DEXPI connections drawn");
    assertEquals("pump_positive_displacement",
        DrawioSymbolClassifier.classify(new neqsim.process.processmodel.dexpi.DexpiProcessUnit("P1",
            "ReciprocatingPump", neqsim.process.equipment.EquipmentEnum.Pump, null, null)).getSymbol());
  }

  /** Distinct external feeds may have the same display name; both flows must appear in the material balance. */
  @Test
  void keepsDistinctMixerFeedsWithTheSameName() {
    ProcessSystem process = new ProcessSystem("Gas");
    Mixer mixer = new Mixer("Mixer");
    Stream first = new Stream("Feed", fluid());
    first.setFlowRate(100.0, "kg/hr");
    Stream second = new Stream("Feed", fluid());
    second.setFlowRate(300.0, "kg/hr");
    first.run();
    second.run();
    mixer.addStream(first);
    mixer.addStream(second);
    process.add(mixer);
    process.run();

    String xml = new DrawioPfdExporter(process).toXml();
    assertEquals(3, count(xml, "edge=\"1\""), "two inlet lines and one product line");
    assertTrue(xml.contains("value=\"100\""));
    assertTrue(xml.contains("value=\"300\""));
    assertTrue(xml.contains("value=\"400\""));
  }

  /** Two similar trains without a common process header remain separate on the drawing. */
  @Test
  void keepsIndependentTrainsEvenWhenTheirEquipmentMatches() {
    ProcessSystem process = new ProcessSystem("Independent systems");
    for (int i = 1; i <= 2; i++) {
      Stream feed = new Stream("Feed " + i, fluid());
      feed.setFlowRate(i * 100.0, "kg/hr");
      feed.setPressure(i * 20.0, "bara");
      process.add(feed);
      Heater heater = new Heater("Heater " + i, feed);
      heater.setOutletTemperature(60.0 + 5.0 * i, "C");
      process.add(heater);
      Cooler cooler = new Cooler("Cooler " + i, heater.getOutletStream());
      cooler.setOutletTemperature(25.0 + 5.0 * i, "C");
      process.add(cooler);
    }
    process.run();

    String xml = new DrawioPfdExporter(process).toXml();
    assertEquals(6, count(xml, "edge=\"1\""));
    assertTrue(xml.contains("neqsimName=\"Cooler 2\""));
    assertTrue(xml.contains("value=\"200\""));
    assertFalse(xml.contains("typical of 2"));
  }

  /**
   * Identical parallel trains are drawn once and marked typical; the header keeps one line marked with the count.
   */
  @Test
  void collapsesIdenticalParallelTrains() {
    ProcessSystem process = new ProcessSystem("Trains");
    neqsim.process.equipment.mixer.Mixer header = new neqsim.process.equipment.mixer.Mixer("gas header");
    for (int i = 1; i <= 3; i++) {
      Stream well = new Stream("well " + i, fluid());
      process.add(well);
      ThrottlingValve choke = new ThrottlingValve("choke " + i, well);
      choke.setOutletPressure(30.0);
      process.add(choke);
      Separator separator = new Separator("separator " + i, choke.getOutletStream());
      process.add(separator);
      header.addStream(separator.getGasOutStream());
    }
    process.add(header);
    String xml = new DrawioPfdExporter(process).setIncludeStreamTables(false).toXml();
    assertTrue(xml.contains("typical of 3"));
    assertTrue(xml.contains("separator 1"));
    assertTrue(!xml.contains("neqsimName=\"separator 2\""), "second train should not be drawn");
    assertTrue(xml.contains("value=\"x 3\""));
    String all = new DrawioPfdExporter(process).setCollapseParallelTrains(false).setIncludeStreamTables(false).toXml();
    assertTrue(all.contains("neqsimName=\"separator 2\""));
  }

  /**
   * Safety detail draws ESD and HIPPS interlocks, PSV set pressure, transmitters and control loops with ISA 5.1
   * symbols, and the layout spec of every sheet is written for the layout checker.
   *
   * @param dir temporary directory
   * @throws Exception on failure
   */
  @Test
  void drawsInstrumentationControlAndSafety(@TempDir Path dir) throws Exception {
    ProcessSystem process = new ProcessSystem("Safety");
    Stream feed = new Stream("feed", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    neqsim.process.equipment.valve.HIPPSValve hipps = new neqsim.process.equipment.valve.HIPPSValve("HIPPS valve",
        feed);
    process.add(hipps);
    neqsim.process.equipment.valve.ESDValve esd = new neqsim.process.equipment.valve.ESDValve("ESD valve",
        hipps.getOutletStream());
    process.add(esd);
    Separator separator = new Separator("HP separator", esd.getOutletStream());
    process.add(separator);
    neqsim.process.equipment.valve.SafetyValve psv = new neqsim.process.equipment.valve.SafetyValve("PSV",
        separator.getGasOutStream());
    psv.setPressureSpec(60.0);
    process.add(psv);
    ThrottlingValve lcv = new ThrottlingValve("oil LCV", separator.getLiquidOutStream());
    lcv.setOutletPressure(10.0);
    process.add(lcv);
    neqsim.process.measurementdevice.LevelTransmitter lt = new neqsim.process.measurementdevice.LevelTransmitter(
        "LT-100", separator);
    process.add(lt);
    neqsim.process.controllerdevice.ControllerDeviceBaseClass lic = new neqsim.process.controllerdevice.ControllerDeviceBaseClass(
        "LIC-100");
    lic.setTransmitter(lt);
    lcv.setController(lic);
    process.run();
    neqsim.process.logic.esd.ESDLogic esdLogic = new neqsim.process.logic.esd.ESDLogic("ESD-1");
    esdLogic.addAction(new neqsim.process.logic.action.EnergizeESDValveAction(esd, 0.0), 0.0);
    neqsim.process.logic.hipps.HIPPSLogic hippsLogic = new neqsim.process.logic.hipps.HIPPSLogic("HIPPS-1",
        neqsim.process.logic.sis.VotingLogic.TWO_OUT_OF_THREE);
    hippsLogic.addIsolationValve(hipps);
    DrawioPfdExporter exporter = new DrawioPfdExporter(process).setDetail(DrawioPfdExporter.Detail.SAFETY)
        .addSafetyLogic(esdLogic, hippsLogic).setIncludeStreamTables(false);
    String xml = exporter.toXml();
    writeExample(exporter, "safety_detail");
    assertTrue(xml.contains("instrument=\"LT\""), "level transmitter");
    assertTrue(xml.contains("instrument=\"LIC\""), "level controller");
    assertTrue(xml.contains("instrument=\"ESD\""), "ESD interlock");
    assertTrue(xml.contains("instrument=\"HIPPS\""), "HIPPS interlock");
    assertTrue(xml.contains("set 60.0 bara"), "PSV set pressure");
    assertTrue(xml.contains("Safety valve"));
    String plain = new DrawioPfdExporter(process).setIncludeStreamTables(false).toXml();
    assertTrue(!plain.contains("instrument=\""), "no instruments at the default PROCESS detail");
    List<Path> specs = exporter.exportLayoutSpecs(dir, "safety");
    assertEquals(1, specs.size());
    String spec = new String(Files.readAllBytes(specs.get(0)), StandardCharsets.UTF_8);
    assertTrue(spec.contains("neqsim.pfd_layout.v1"));
    assertTrue(spec.contains("\"points\": [["));
  }

  /**
   * Equipment tag and service are read from unit names that start with a tag; explicit settings win and the reading can
   * be turned off.
   */
  @Test
  void readsTagAndServiceFromUnitNames() {
    ProcessSystem process = new ProcessSystem("Tags");
    Stream feed = new Stream("crude", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    Heater heater = new Heater("HA20301 A/B crude heater", feed);
    heater.setOutTemperature(273.15 + 90.0);
    process.add(heater);
    Separator drum = new Separator("VA20300 crude flash drum", heater.getOutletStream());
    process.add(drum);
    Cooler cooler = new Cooler("HB20300 A-M", drum.getLiquidOutStream());
    cooler.setOutTemperature(273.15 + 40.0);
    process.add(cooler);
    process.run();
    String xml = new DrawioPfdExporter(process).setIncludeStreamTables(false).setService("HB20300 A-M", "Crude preheat")
        .toXml();
    assertTrue(xml.contains("tag=\"HA20301 A/B\""), "tag with train suffix read from the name");
    assertTrue(xml.contains("service=\"crude heater\""));
    assertTrue(xml.contains("tag=\"VA20300\"") && xml.contains("service=\"crude flash drum\""));
    assertTrue(xml.contains("service=\"Crude preheat\""), "explicit service wins");
    String off = new DrawioPfdExporter(process).setIncludeStreamTables(false).setTagFromUnitName(false).toXml();
    assertFalse(off.contains("tag=\"VA20300\""), "name reading can be switched off");
  }

  /**
   * The stream data page gives actual volume flow and the standard volume flow on gas and liquid basis.
   */
  @Test
  void streamDataGivesActualAndStandardVolumeFlow() {
    ProcessSystem process = new ProcessSystem("Volumes");
    Stream feed = new Stream("crude", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    Heater heater = new Heater("HA20301 heater", feed);
    heater.setOutTemperature(273.15 + 90.0);
    process.add(heater);
    process.run();
    String xml = new DrawioPfdExporter(process).toXml();
    assertTrue(xml.contains("Actual volume flow"));
    assertTrue(xml.contains("Am3/hr"));
    assertTrue(xml.contains("Std. gas volume flow"));
    assertTrue(xml.contains("idSm3/hr"));
  }

  /**
   * A long service text is broken into short label lines so it does not widen the column of the symbol.
   */
  @Test
  void wrapsLongServiceText() {
    ProcessSystem process = new ProcessSystem("Wrap");
    Stream feed = new Stream("crude", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    Heater heater = new Heater("HA20301 crude heater with a very long service description", feed);
    heater.setOutTemperature(273.15 + 90.0);
    process.add(heater);
    process.run();
    String xml = new DrawioPfdExporter(process).setIncludeStreamTables(false).toXml();
    assertTrue(xml.contains("crude heater with a very&lt;br&gt;long service description"));
  }

  /**
   * The heating medium of an exchanger and of a column reboiler is drawn as dashed supply and return lines with the
   * medium name, and the reboiler carries its tag and duty line.
   */
  @Tag("slow")
  @Test
  void drawsUtilityMediumAtExchangersAndReboilers() {
    ProcessSystem process = new ProcessSystem("Utility");
    Stream feed = new Stream("crude", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    Heater heater = new Heater("HA20301 crude heater", feed);
    heater.setOutTemperature(273.15 + 90.0);
    process.add(heater);
    neqsim.process.equipment.distillation.DistillationColumn column = new neqsim.process.equipment.distillation.DistillationColumn(
        "VE24300 deethaniser", 4, true, false);
    column.addFeedStream(heater.getOutletStream(), 2);
    process.add(column);
    process.run();
    String xml = new DrawioPfdExporter(process).setIncludeStreamTables(false)
        .setUtility("HA20301 crude heater", "Hot oil").setTag("VE24300 deethaniser reboiler", "HA24301")
        .setUtility("VE24300 deethaniser reboiler", "Hot oil").toXml();
    assertEquals(2, count(xml, "Hot oil supply"), "supply line of the heater and of the reboiler");
    assertEquals(2, count(xml, "Hot oil return"));
    assertTrue(xml.contains("utility=\"Hot oil\""));
    assertTrue(xml.contains("HA24301"), "reboiler tag");
    String plain = new DrawioPfdExporter(process).setIncludeStreamTables(false).toXml();
    assertFalse(plain.contains("supply"), "no utility lines unless a medium is set");
  }

  /**
   * A recycle that spans many columns is drawn as a connector pair with one stream number, a short one stays a line,
   * and the option can be turned off.
   */
  @Test
  void drawsLongRecycleAsConnectors() {
    ProcessSystem process = new ProcessSystem("Long recycle");
    Stream feed = new Stream("feed", fluid());
    feed.setFlowRate(50000.0, "kg/hr");
    process.add(feed);
    Stream guess = new Stream("recycle guess", fluid());
    guess.setFlowRate(2000.0, "kg/hr");
    Mixer mixer = new Mixer("feed mixer");
    mixer.addStream(feed);
    mixer.addStream(guess);
    process.add(mixer);
    StreamInterface inlet = mixer.getOutletStream();
    for (int i = 1; i <= 6; i++) {
      Cooler cooler = new Cooler("cooler " + i, inlet);
      cooler.setOutTemperature(273.15 + 60.0 - i);
      process.add(cooler);
      inlet = cooler.getOutletStream();
    }
    neqsim.process.equipment.splitter.Splitter tee = new neqsim.process.equipment.splitter.Splitter("tee", inlet, 2);
    tee.setSplitFactors(new double[] {0.96, 0.04});
    process.add(tee);
    ThrottlingValve valve = new ThrottlingValve("return valve", tee.getSplitStream(1));
    valve.setOutletPressure(40.0);
    process.add(valve);
    neqsim.process.equipment.util.Recycle recycle = new neqsim.process.equipment.util.Recycle("recycle block");
    recycle.addStream(valve.getOutletStream());
    recycle.setOutletStream(guess);
    process.add(recycle);
    process.run();
    String lines = new DrawioPfdExporter(process).setIncludeStreamTables(false).setLongRecycleConnectors(0).toXml();
    assertEquals(0, count(lines, "-cap\""), "recycle drawn as a line");
    String connectors = new DrawioPfdExporter(process).setIncludeStreamTables(false).setLongRecycleConnectors(5)
        .toXml();
    assertEquals(2, count(connectors, "-cap\""), "one connector pair for the recycle");
    String shortLoop = new DrawioPfdExporter(process).setIncludeStreamTables(false).setLongRecycleConnectors(20)
        .toXml();
    assertEquals(0, count(shortLoop, "-cap\""), "recycle shorter than the limit stays a line");
  }

  /**
   * Phase colouring is opt-in.
   */
  @Test
  void phaseColourIsOptIn() {
    ProcessSystem process = separation();
    process.run();
    String xml = new DrawioPfdExporter(process).setColorMode(DrawioPfdExporter.ColorMode.PHASE_COLOR)
        .setIncludeStreamTables(false).toXml();
    assertTrue(xml.contains("strokeColor=#C0392B") || xml.contains("strokeColor=#1E8449")
        || xml.contains("strokeColor=#1F618D") || xml.contains("strokeColor=#7D3C98"));
  }

  /**
   * Every concrete NeqSim unit operation has an explicit drawing rule (no package or fallback rule).
   *
   * @throws Exception on class scanning failure
   */
  @Test
  void everyUnitOperationHasADrawingRule() throws Exception {
    List<String> unmapped = new ArrayList<String>();
    Set<String> scanned = new HashSet<String>();
    for (String root : new String[] {"neqsim/process", "neqsim/chemistry"}) {
      URL url = DrawioPfdExporterTest.class.getClassLoader().getResource(root);
      if (url == null || !"file".equals(url.getProtocol())) {
        continue;
      }
      scan(new File(url.toURI()), root.replace('/', '.'), unmapped, scanned);
    }
    assertTrue(scanned.isEmpty() || scanned.size() > 150, "scanned " + scanned.size() + " unit operations");
    assertTrue(unmapped.isEmpty(), "unit operations without a draw.io rule: " + unmapped);
    assertEquals(DrawioSymbolClassifier.Role.EQUIPMENT, DrawioSymbolClassifier.classify(Separator.class).getRole());
  }

  /**
   * Scans a class directory for concrete unit operations.
   *
   * @param dir directory
   * @param pkg package name
   * @param unmapped collects unmapped classes
   * @param scanned collects scanned classes
   */
  private static void scan(File dir, String pkg, List<String> unmapped, Set<String> scanned) {
    File[] files = dir.listFiles();
    if (files == null) {
      return;
    }
    for (File file : files) {
      if (file.isDirectory()) {
        scan(file, pkg + "." + file.getName(), unmapped, scanned);
        continue;
      }
      String name = file.getName();
      if (!name.endsWith(".class") || name.contains("$")) {
        continue;
      }
      String className = pkg + "." + name.substring(0, name.length() - 6);
      Class<?> type;
      try {
        type = Class.forName(className, false, DrawioPfdExporterTest.class.getClassLoader());
      } catch (Throwable ex) {
        continue;
      }
      if (!ProcessEquipmentInterface.class.isAssignableFrom(type) || type.isInterface()
          || Modifier.isAbstract(type.getModifiers()) || type.getName().contains("Test")) {
        continue;
      }
      scanned.add(className);
      DrawioSymbolClassifier.Classification c = DrawioSymbolClassifier.classify(type);
      if ("fallback".equals(c.getRule()) || "package".equals(c.getRule())) {
        unmapped.add(className);
      }
      if (c.getSymbol() != null && !DrawioSymbolLibrary.getInstance().contains(c.getSymbol())) {
        unmapped.add(className + " (missing symbol " + c.getSymbol() + ")");
      }
    }
  }
}
