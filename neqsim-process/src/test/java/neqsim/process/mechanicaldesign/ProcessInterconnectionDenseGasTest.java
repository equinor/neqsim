package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the pipe size for dense CO2 that is named gas (NeqSim-Colab issue 1031).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ProcessInterconnectionDenseGasTest {
  /**
   * Finds the pipe size after a heater with a small temperature change.
   *
   * @param component pure component
   * @param temperatureC outlet temperature in Celsius
   * @param pressure pressure in bara
   * @return nominal pipe size in inches
   */
  private static double pipeSize(String component, double temperatureC, double pressure) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(200000.0, "kg/hr");
    Heater heater = new Heater("heater", feed);
    heater.setOutletTemperature(temperatureC, "C");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(heater);
    process.run();
    ProcessInterconnectionDesign piping = new ProcessInterconnectionDesign(process);
    piping.calculatePipingEstimates();
    assertEquals(1, piping.getPipeSegments().size());
    return piping.getPipeSegments().get(0).getNominalSizeInch();
  }

  @Test
  void pipeSizeDoesNotCollapseWhenDenseCo2IsNamedGas() {
    double liquid = pipeSize("CO2", 25.0, 100.0);
    double denseGas = pipeSize("CO2", 32.0, 100.0);
    // 200 t/h is 0.083 m3/s at 666 kg/m3. The limit is 4.7 m/s, so the inner diameter is at least 150 mm.
    assertEquals(8.0, denseGas);
    assertTrue(liquid >= denseGas && liquid <= 1.5 * denseGas, "liquid " + liquid + ", dense gas " + denseGas);
  }

  @Test
  void ordinaryGasKeepsTheFixedLimit() {
    // 200 t/h is 0.74 m3/s at 74.9 kg/m3. With 20 m/s the inner diameter is at least 217 mm.
    assertEquals(10.0, pipeSize("methane", 25.0, 100.0));
  }
}
