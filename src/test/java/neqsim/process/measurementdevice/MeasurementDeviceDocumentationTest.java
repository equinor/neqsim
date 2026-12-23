package neqsim.process.measurementdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Executes the MultiPhaseMeter, CompressorMonitor, and WellAllocator examples in
 * docs/process/equipment/measurement_devices.md.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MeasurementDeviceDocumentationTest {
  @Test
  void multiPhaseMeterExampleUsesGenericMeasurementApi() {
    Stream multiphaseStream = createStream("multiphase stream", 10.0, 5.0, 20.0, 1000.0);
    MultiPhaseMeter mpm = new MultiPhaseMeter("MPFM-1", multiphaseStream);
    mpm.setTemperature(15.0, "C");
    mpm.setPressure(1.01325, "bara");

    ProcessSystem process = new ProcessSystem();
    process.add(multiphaseStream);
    process.add(mpm);
    process.run();

    double gasFlow = mpm.getMeasuredValue("Gas Flow Rate", "Sm3/hr");
    double oilFlow = mpm.getMeasuredValue("Oil Flow Rate", "m3/hr");
    double waterFlow = mpm.getMeasuredValue("Water Flow Rate", "m3/hr");
    double liquidVolumeFlow = oilFlow + waterFlow;
    double waterCut =
        liquidVolumeFlow > 0.0 ? waterFlow / liquidVolumeFlow : Double.NaN;
    double gor = mpm.getMeasuredValue("GOR", "");

    assertTrue(Double.isFinite(gasFlow) && gasFlow > 0.0);
    assertTrue(Double.isFinite(oilFlow) && oilFlow > 0.0);
    assertTrue(Double.isFinite(waterFlow) && waterFlow > 0.0);
    assertTrue(waterCut >= 0.0 && waterCut <= 1.0);
    assertTrue(Double.isFinite(gor) && gor > 0.0);
  }

  @Test
  void compressorMonitorExampleReadsDistanceToSurge() {
    Stream compressorFeed = createStream("compressor feed", 10.0, 0.1, 0.0, 1000.0);
    Compressor compressor = new Compressor("compressor", compressorFeed);
    CompressorMonitor monitor = new CompressorMonitor("CM-1", compressor);

    double measured = monitor.getMeasuredValue("distance to surge");

    assertEquals(Double.doubleToLongBits(compressor.getDistanceToSurge()),
        Double.doubleToLongBits(measured));
  }

  @Test
  void wellAllocatorExampleUsesRepresentativeExportStreams() {
    Stream wellStream = createStream("Well-A", 7.0, 3.0, 0.1, 1200.0);
    Stream exportGasStream = createStream("export gas", 9.0, 1.0, 0.1, 800.0);
    Stream exportOilStream = createStream("export oil", 1.0, 9.0, 0.1, 400.0);

    WellAllocator allocator = new WellAllocator("Well-A allocation", wellStream);
    allocator.setExportGasStream(exportGasStream);
    allocator.setExportOilStream(exportOilStream);

    double allocatedGas = allocator.getMeasuredValue("gas export rate", "kg/hr");
    double allocatedOil = allocator.getMeasuredValue("oil export rate", "kg/hr");
    double allocatedTotal = allocator.getMeasuredValue("total export rate", "kg/hr");

    assertTrue(allocatedGas > 0.0);
    assertTrue(allocatedOil > 0.0);
    assertEquals(allocatedTotal, allocatedGas + allocatedOil, 1.0e-9 * allocatedTotal);
  }

  private static Stream createStream(String name, double methaneMoles, double heptaneMoles,
      double waterMoles, double flowKgPerHour) {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", methaneMoles);
    fluid.addComponent("n-heptane", heptaneMoles);
    if (waterMoles > 0.0) {
      fluid.addComponent("water", waterMoles);
    }
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    fluid.setTotalFlowRate(flowKgPerHour, "kg/hr");
    return new Stream(name, fluid);
  }
}
