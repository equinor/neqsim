package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
   * A DEXPI P&amp;ID gives a PFD of its main equipment with the DEXPI connections; inline piping components are only
   * counted in the notes.
   *
   * @throws Exception on failure
   */
  @Test
  void exportsDexpiPid() throws Exception {
    File dexpi = new File("src/test/resources/dexpi/C01V04-VER.EX01.xml");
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
    assertEquals("pump_positive_displacement", DrawioSymbolClassifier.classify(
        new neqsim.process.processmodel.dexpi.DexpiProcessUnit("P1", "ReciprocatingPump",
            neqsim.process.equipment.EquipmentEnum.Pump, null, null)).getSymbol());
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
