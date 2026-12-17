package neqsim.process.processmodel.dexpi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.mechanicaldesign.DesignConditions;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the distinction between supplied equipment data and simulation defaults in Proteus files.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class DexpiEquipmentDataTest {
  @TempDir
  File directory;

  /** Source gas at the feed conditions of the compressor round trip. */
  private final SystemSrkEos gas = new SystemSrkEos(308.15, 90.0);

  /**
   * Construct the source train with an optional HIPPS final element.
   *
   * @param hipps include the safety valve
   * @return simulated process
   */
  private ProcessSystem train(boolean hipps) {
    gas.addComponent("nitrogen", 0.01);
    gas.addComponent("CO2", 0.02);
    gas.addComponent("methane", 0.86);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.04);
    gas.setMixingRule(2);
    Stream feed = new Stream("Feed", gas);
    feed.setFlowRate(60000.0, "kg/hr");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    HIPPSValve valve = new HIPPSValve("HIPPS-XV-101", feed);
    if (hipps) {
      valve.setOutletPressure(85.0);
      process.add(valve);
    }
    Separator separator = new Separator("V-101", hipps ? valve.getOutletStream() : feed);
    Compressor compressor = new Compressor("K-101", separator.getGasOutStream());
    compressor.setOutletPressure(105.0);
    compressor.setIsentropicEfficiency(0.75);
    process.add(separator);
    process.add(compressor);
    process.run();
    return process;
  }

  /**
   * Rebuild with the original boundary conditions.
   *
   * @param file Proteus file
   * @return configured builder
   */
  private DexpiSimulationBuilder builder(File file) {
    return new DexpiSimulationBuilder(file).setFluidTemplate(gas.clone()).setFeedFlowRate(60000.0, "kg/hr")
        .setFeedPressure(90.0, "bara").setFeedTemperature(35.0, "C");
  }

  /**
   * The source and rebuilt compressors must do the same work at the same pressure ratio.
   *
   * @throws Exception if export or reconstruction fails
   */
  @Test
  void preservesCompressorDutyAndTemperature() throws Exception {
    ProcessSystem source = train(false);
    File file = new File(directory, "train.xml");
    DexpiXmlWriter.write(source, file);
    DexpiSimulationBuilder reader = builder(file);
    ProcessSystem result = reader.build();
    result.run();
    Compressor before = (Compressor) source.getUnit("K-101");
    Compressor after = (Compressor) result.getUnit("K-101");
    assertEquals(0.75, after.getIsentropicEfficiency(), 1e-12);
    assertTrue(before.getPower("kW") > 300.0);
    assertEquals(before.getPower("kW"), after.getPower("kW"), 1e-4);
    assertEquals(before.getOutletStream().getTemperature("C"), after.getOutletStream().getTemperature("C"), 1e-5);
    assertFalse(reader.getDiagnostics().stream().anyMatch(d -> d.getCode().contains("PERFORMANCE")));
  }

  /**
   * A legacy or damaged file must not silently imply ideal compression.
   *
   * @throws Exception if file handling or reconstruction fails
   */
  @Test
  void reportsMissingAndInvalidFractions() throws Exception {
    File file = new File(directory, "legacy.xml");
    DexpiXmlWriter.write(train(false), file);
    String xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    String key = "NeqSimIsentropicEfficiencyFraction";
    for (String value : new String[] {"", "bad", "NaN", "Infinity", "-1", "0", "75"}) {
      String edited = value.isEmpty() ? xml.replace(key, "Unavailable")
          : xml.replace(key + "\" Value=\"0.75\"", key + "\" Value=\"" + value + "\"");
      Files.write(file.toPath(), edited.getBytes(StandardCharsets.UTF_8));
      DexpiSimulationBuilder reader = builder(file);
      Compressor compressor = (Compressor) reader.build().getUnit("K-101");
      assertEquals(1.0, compressor.getIsentropicEfficiency(), 0.0);
      assertTrue(
          reader.getDiagnostics().stream()
              .anyMatch(d -> "K-101".equals(d.getElementId())
                  && d.getCode().equals("DEXPI_BUILD_PERFORMANCE_DEFAULT_APPLIED") && d.getMessage().contains("1.0")),
          value);
    }
  }

  /**
   * Safety attributes alone do not recreate protection logic.
   *
   * @throws Exception if file handling or reconstruction fails
   */
  @Test
  void warnsWhenHippsIsOnlyAHydraulicValve() throws Exception {
    File file = new File(directory, "hipps.xml");
    DexpiXmlWriter.write(train(true), file);
    DexpiSimulationBuilder reader = builder(file);
    reader.build();
    assertTrue(
        reader.getDiagnostics().stream().anyMatch(
            d -> "DEXPI_BUILD_HIPPS_NOT_SIMULATED".equals(d.getCode()) && d.getMessage().contains("HIPPS-XV-101")),
        reader.getDiagnostics().toString());
  }

  /**
   * A nameplate takes priority in the label. An explicit 100 bara remains distinct from an unset limit.
   *
   * @throws Exception if export or rendering fails
   */
  @Test
  void distinguishesExplicitLimitsFromPlaceholders() throws Exception {
    ProcessSystem process = train(false);
    Separator vessel = (Separator) process.getUnit("V-101");
    vessel.setDesignConditions(new DesignConditions().setDesignPressure(100.0));
    Compressor compressor = (Compressor) process.getUnit("K-101");
    compressor.setOutletPressure(150.0);
    process.run();
    File file = new File(directory, "limits.xml");
    DexpiXmlWriter.write(process, file);
    String xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    assertTrue(xml.contains("Name=\"OperatingPressureValue\" Unit=\"bara\" Value=\"150\""));
    assertFalse(xml.contains("Name=\"MaxDesignPressure\""));
    assertFalse(xml.contains("Name=\"MaxOperationPressure\""));
    assertFalse(xml.contains("Name=\"DesignTemperature\""));
    String svg = DexpiXmlSvgRenderer.render(file);
    assertTrue(svg.contains(">100 bara<"));
    assertFalse(svg.contains(">110 bara<"));
    vessel.getMechanicalDesign().setMaxOperationPressure(100.0, "bara");
    vessel.getMechanicalDesign().setMaxOperationTemperature(80.0, "C");
    compressor.getMechanicalDesign().setMaxOperationPressure(160.0);
    DexpiXmlWriter.write(process, file);
    xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    assertTrue(xml.contains("Name=\"MaxOperationPressure\" Unit=\"bara\" Value=\"100\""));
    assertTrue(xml.contains("Name=\"MaxDesignPressure\" Unit=\"bara\" Value=\"176\""));
    assertTrue(xml.contains("Name=\"DesignTemperature\" Unit=\"C\" Value=\"80\""));
    assertFalse(DexpiXmlSvgRenderer.render(file).contains(">110 bara<"));
  }
}
