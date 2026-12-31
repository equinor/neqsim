package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks conceptual topology without requiring Graphviz or a converged process.
 *
 * @author NeqSim
 * @version 1.0
 */
class ConceptualDiagramTest {
  private final ProcessSystem process = new ProcessSystem();

  /**
   * Adds a methane feed to the test flowsheet.
   *
   * @return feed stream
   */
  private Stream feed() {
    SystemSrkEos gas = new SystemSrkEos(300.0, 20.0);
    gas.addComponent("methane", 1.0);
    Stream feed = new Stream("Feed", gas);
    process.add(feed);
    return feed;
  }

  /** Checks stage boundaries, recycles and repeated detail changes with both label settings. */
  @Test
  void stageKeepsBothProductsAndRecycleAcrossStylesAndLabelSettings() {
    Stream feed = feed();
    Cooler cooler = new Cooler("E-1", feed);
    Separator scrubber = new Separator("V-1", cooler.getOutletStream());
    Compressor compressor = new Compressor("K-1", scrubber.getGasOutStream());
    Recycle recycle = new Recycle("Return");
    recycle.addStream(scrubber.getLiquidOutStream());
    recycle.setOutletStream(feed);
    process.add(cooler);
    process.add(scrubber);
    process.add(compressor);
    process.add(new Stream("Product", compressor.getOutletStream()));
    process.add(recycle);
    ProcessDiagramExporter exporter = process.createDiagramExporter().setShowLegend(false).setHighlightRecycles(true);
    for (DiagramStyle style : new DiagramStyle[] {DiagramStyle.NEQSIM, DiagramStyle.ISO_10628}) {
      for (boolean values : new boolean[] {false, true}) {
        exporter.setDiagramStyle(style).setShowStreamValues(values);
        String engineering = exporter.setDetailLevel(DiagramDetailLevel.ENGINEERING).toDOT();
        String blocks = exporter.setDetailLevel(DiagramDetailLevel.CONCEPTUAL).toDOT();
        assertTrue(blocks.contains("Compression stage"));
        assertTrue(blocks.contains("\"Feed\" -> \"K-1\""));
        assertTrue(blocks.contains("\"K-1\" -> \"Product\""));
        assertTrue(blocks.contains("\"K-1\" -> \"Return\""));
        assertTrue(blocks.contains("\"Return\" -> \"Feed\""));
        assertTrue(blocks.contains("dashed,bold"));
        assertFalse(blocks.contains("\"E-1\""));
        assertFalse(blocks.contains("\"V-1\""));
        assertEquals(4, blocks.split(" -> ").length - 1);
        assertTrue(engineering.contains("\"V-1\" -> \"K-1\""));
        assertTrue(exporter.setDetailLevel(DiagramDetailLevel.DEBUG).toDOT().contains("\"E-1\" -> \"V-1\""));
        assertEquals(engineering, exporter.setDetailLevel(DiagramDetailLevel.ENGINEERING).toDOT());
      }
    }
  }

  /** Keeps parallel compressors separate when they share the scrubber gas outlet. */
  @Test
  void sharedGasOutletIsNotAStage() {
    Cooler cooler = new Cooler("C", feed());
    Separator scrubber = new Separator("S", cooler.getOutletStream());
    process.add(cooler);
    process.add(scrubber);
    process.add(new Compressor("A", scrubber.getGasOutStream()));
    process.add(new Compressor("B", scrubber.getGasOutStream()));
    String dot = process.createDiagramExporter().setDetailLevel(DiagramDetailLevel.CONCEPTUAL).toDOT();
    assertFalse(dot.contains("Compression stage"));
    assertTrue(dot.contains("\"S\" -> \"A\""));
    assertTrue(dot.contains("\"S\" -> \"B\""));
  }

  /** Retains distinct phase connections even when the visible endpoints coincide. */
  @Test
  void separateGasAndLiquidConnectionsToOneMixerStayParallel() {
    Cooler cooler = new Cooler("E", feed());
    Separator scrubber = new Separator("V", cooler.getOutletStream());
    Compressor compressor = new Compressor("K", scrubber.getGasOutStream());
    neqsim.process.equipment.mixer.Mixer mixer = new neqsim.process.equipment.mixer.Mixer("Mixer");
    mixer.addStream(compressor.getOutletStream());
    mixer.addStream(scrubber.getLiquidOutStream());
    process.add(cooler);
    process.add(scrubber);
    process.add(compressor);
    process.add(mixer);
    String dot = process.createDiagramExporter().setDetailLevel(DiagramDetailLevel.CONCEPTUAL).toDOT();
    assertEquals(2, dot.split("\"K\" -> \"Mixer\"").length - 1);
  }

  /** Keeps boundary valves visible while hiding a single forward letdown. */
  @Test
  void bypassesOnlyInlineValves() {
    ThrottlingValve valve = new ThrottlingValve("Inline", feed());
    Separator separator = new Separator("Vessel", valve.getOutletStream());
    process.add(valve);
    process.add(separator);
    process.add(new ThrottlingValve("Terminal", separator.getGasOutStream()));
    String dot = process.createDiagramExporter().setDetailLevel(DiagramDetailLevel.CONCEPTUAL).toDOT();
    assertFalse(dot.contains("\"Inline\""));
    assertTrue(dot.contains("\"Feed\" -> \"Vessel\""));
    assertTrue(dot.contains("\"Vessel\" -> \"Terminal\""));
  }

  /** Clears the control warning on re-export after a controller is attached. */
  @Test
  void warnsOnlyWhenRequestedControlLoopsAreAbsent() {
    ThrottlingValve valve = new ThrottlingValve("Valve", feed());
    process.add(valve);
    DrawioPfdExporter exporter = new DrawioPfdExporter(process);
    exporter.setDetail(DrawioPfdExporter.Detail.PROCESS).toXml();
    assertFalse(exporter.getWarnings().stream().anyMatch(w -> w.contains("No controllers")));
    exporter.setDetail(DrawioPfdExporter.Detail.CONTROL).toXml();
    assertEquals(1, exporter.getWarnings().stream().filter(w -> w.contains("No controllers")).count());
    valve.setController(new ControllerDeviceBaseClass("PIC"));
    exporter.toXml();
    assertFalse(exporter.getWarnings().stream().anyMatch(w -> w.contains("No controllers")));
  }
}
