package neqsim.process.processmodel.dexpi;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.TemperatureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Exports a synthetic plant with safety valves, instruments, a control loop, a multi-outlet tee, a pipe run and
 * declared utility lines.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class DexpiFullPidExportTest {
  private static ProcessSystem process;

  /** Builds and runs the synthetic plant once. */
  @BeforeAll
  static void build() {
    SystemSrkEos fluid = new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("n-heptane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    ESDValve esd = new ESDValve("ESDV-1", feed);
    Separator separator = new Separator("V-1", esd.getOutletStream());
    Splitter tee = new Splitter("TEE-1", separator.getGasOutStream(), 4);
    tee.setSplitFactors(new double[] {0.97, 0.01, 0.01, 0.01});
    SafetyValve relief = new SafetyValve("PSV-1", tee.getSplitStream(1));
    relief.setPressureSpec(55.0);
    relief.setFullOpenPressure(60.0);
    relief.setOutletPressure(2.0);
    BlowdownValve blowdown = new BlowdownValve("BDV-1", tee.getSplitStream(2));
    blowdown.setOutletPressure(2.0);
    RuptureDisk disc = new RuptureDisk("PSE-1", tee.getSplitStream(3));
    disc.setOutletPressure(2.0);
    CheckValve check = new CheckValve("NRV-1", tee.getSplitStream(0));
    AdiabaticPipe pipe = new AdiabaticPipe("L-100", check.getOutletStream());
    pipe.setDiameter(0.3);
    pipe.setLength(20.0);
    ControlValve control = new ControlValve("PV-1", pipe.getOutletStream());
    control.setOutletPressure(40.0);
    PressureTransmitter pressure = new PressureTransmitter("PT-1", separator.getGasOutStream());
    LevelTransmitter level = new LevelTransmitter("LT-1", separator);
    TemperatureTransmitter temperature = new TemperatureTransmitter("TT-1", control.getOutletStream());
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("TIC-1");
    controller.setTransmitter(temperature);
    controller.setControllerSetPoint(20.0);
    control.setController(controller);
    process = new ProcessSystem();
    process.add(feed);
    process.add(esd);
    process.add(separator);
    process.add(tee);
    process.add(relief);
    process.add(blowdown);
    process.add(disc);
    process.add(check);
    process.add(pipe);
    process.add(control);
    process.add(pressure);
    process.add(level);
    process.add(temperature);
    process.run();
  }

  /**
   * Declares line data and one instrument air line.
   *
   * @return line list
   */
  private static DexpiLineList lines() {
    DexpiLineList list = new DexpiLineList();
    list.line("V-1", "TEE-1").number("101").nominalDiameter("DN 300").fluidCode("PG").pipingClass("AS20");
    list.utilityLine("instrument air supply", "V-1").number("IA-1").nominalDiameter("DN 40").fluidCode("IA")
        .valve("HV-901", DexpiLineList.ValveKind.MANUAL).valve("NRV-901", DexpiLineList.ValveKind.CHECK);
    return list;
  }

  /**
   * DEXPI 2.0.1 conforms and carries valve classes, instruments, actuators, sizes and the utility line.
   *
   * @param directory temporary directory
   * @throws Exception if export or parsing fails
   */
  @Test
  void dexpi201CarriesTheWholeDrawingContent(@TempDir File directory) throws Exception {
    File file = new File(directory, "plant.xml");
    Dexpi20PlantExportMetadata metadata = Dexpi20PlantExportMetadata
        .builder("2026-01-01T00:00:00Z", "NeqSim", "NeqSim", "test")
        .plantProperty(Dexpi20PlantExportMetadata.PlantProperty.PLANT_SECTION_NAME, "synthetic").build();
    Dexpi20ConformanceAssessment.Report report = Dexpi201XmlWriter.writeAndAssess(process, file,
        Dexpi20PlantExportOptions.builder(metadata).specification201(true)
            .boundaryConnectionMode(Dexpi20PlantExportOptions.BoundaryConnectionMode.EXPLICIT_OFF_PAGE_CONNECTORS)
            .lineList(lines()).build());
    assertTrue(report.toJson().contains("\"CONFORMANT\""), report.toJson());
    Document document = parse(file);
    Map<String, Integer> types = new LinkedHashMap<String, Integer>();
    NodeList objects = document.getElementsByTagName("Object");
    for (int i = 0; i < objects.getLength(); i++) {
      types.merge(((Element) objects.item(i)).getAttribute("type"), 1, Integer::sum);
    }
    assertEquals(1, types.get("Plant/Piping.SafetyValveOrFitting"));
    assertEquals(1, types.get("Plant/Piping.RuptureDisc"));
    assertEquals(2, types.get("Plant/Piping.CheckValve"));
    assertEquals(3, types.get("Plant/Piping.PipeTee"));
    assertEquals(3, types.get("Plant/Instrumentation.ProcessSignalGeneratingFunction"));
    assertEquals(3, types.get("Plant/Instrumentation.ActuatingSystem"));
    assertEquals(1, types.get("Plant/Instrumentation.SignalLineFunction"));
    String text = document.getDocumentElement().getTextContent();
    for (String expected : new String[] {"PT-1", "LT-1", "TT-1", "TIC-1", "DN 300", "AS20", "101", "L-100", "ID 300 mm",
        "IA-1", "DN 40", "HV-901", "NRV-901", "instrument air supply"}) {
      assertTrue(text.contains(expected), expected);
    }
  }

  /**
   * DEXPI 2.0 carries measurement functions and valve classes.
   *
   * @param directory temporary directory
   * @throws IOException if export fails
   */
  @Test
  void dexpi20CarriesInstrumentsAndValveClasses(@TempDir File directory) throws IOException {
    File file = new File(directory, "plant20.xml");
    Dexpi20XmlWriter.write(process, file);
    String xml = new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(xml.contains("Plant/Instrumentation.ProcessSignalGeneratingFunction"));
    assertTrue(xml.contains("Plant/Piping.SafetyValveOrFitting"));
    assertTrue(xml.contains("PT-1"));
  }

  /**
   * The Proteus writer uses safety valve classes and declared line data.
   *
   * @param directory temporary directory
   * @throws Exception if export or parsing fails
   */
  @Test
  void proteusUsesValveClassesAndDeclaredLines(@TempDir File directory) throws Exception {
    File file = new File(directory, "proteus.xml");
    DexpiXmlWriter.write(process, file, lines());
    String xml = new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(xml.contains("ComponentClass=\"SafetyValveOrFitting\""));
    assertTrue(xml.contains("ComponentClass=\"RuptureDisc\""));
    assertTrue(xml.contains("ComponentClass=\"OperatedValve\""));
    assertTrue(xml.contains("DN 300"));
    Document document = parse(file);
    Set<String> defined = new HashSet<String>();
    Element catalogue = (Element) document.getElementsByTagName("ShapeCatalogue").item(0);
    NodeList shapes = catalogue.getElementsByTagName("*");
    for (int i = 0; i < shapes.getLength(); i++) {
      defined.add(((Element) shapes.item(i)).getAttribute("ComponentName"));
    }
    NodeList components = document.getElementsByTagName("PipingComponent");
    for (int i = 0; i < components.getLength(); i++) {
      String shape = ((Element) components.item(i)).getAttribute("ComponentName");
      assertTrue(defined.contains(shape), "No symbol for " + shape);
    }
  }

  /** A route through an unrelated symbol takes a detour, and a clear route is unchanged. */
  @Test
  void routeAvoidsUnrelatedSymbols() {
    Map<String, DexpiLayoutEngine.EquipmentPosition> positions = new LinkedHashMap<String, DexpiLayoutEngine.EquipmentPosition>();
    positions.put("middle", new DexpiLayoutEngine.EquipmentPosition(100.0, 0.0, 1.0, 1.0));
    double[][] detour = DexpiLayoutEngine.routeAvoiding(0.0, 0.0, 200.0, 0.0, positions, "a", "b");
    assertEquals(6, detour.length);
    assertTrue(Math.abs(detour[2][1]) > 8.0);
    double[][] clear = DexpiLayoutEngine.routeAvoiding(0.0, 100.0, 200.0, 100.0, positions, "a", "b");
    assertArrayEquals(new double[] {200.0, 100.0}, clear[1]);
  }

  /**
   * Parses an XML file.
   *
   * @param file file
   * @return document
   * @throws Exception if parsing fails
   */
  private static Document parse(File file) throws Exception {
    return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
  }
}
