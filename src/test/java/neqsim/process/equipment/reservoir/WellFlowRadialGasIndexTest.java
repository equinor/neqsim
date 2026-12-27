package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression for the gas-standard pressure-squared radial Darcy index.
 *
 * @author EvenSol
 * @version 1.0
 */
class WellFlowRadialGasIndexTest {
  /** @return the reported synthetic reservoir gas stream at 250 bara and 363.15 K */
  private Stream reservoirGas() {
    SystemInterface fluid = new SystemSrkEos(363.15, 250.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.06);
    fluid.addComponent("propane", 0.04);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("reservoir", fluid);
    stream.setFlowRate(1.0, "MSm3/day");
    stream.run();
    return stream;
  }

  /**
   * Compare the reported well with the independent pressure-squared equation using the actual inlet Z.
   */
  @Test
  void inletPropertiesGiveMetricGasIndexAndDrawdown() {
    Stream inlet = reservoirGas();
    double z = inlet.getFluid().getPhase(0).getZ();
    double expected = 7.6181414e-6 * 10.0 * 20.0 / (0.02 * z * 363.15 * Math.log(500.0 / 0.1));
    WellFlow well = new WellFlow("gas well");
    well.setInletStream(inlet);
    well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 0.0);
    assertEquals(expected, well.getWellProductionIndex(), expected * 1e-6);
    well.run();
    assertEquals(Math.sqrt(250.0 * 250.0 - 1.0 / expected), well.getOutletStream().getPressure("bara"), 1e-6);
    assertEquals(250.0, inlet.getPressure("bara"), 1e-9);
    assertEquals(363.15, inlet.getTemperature("K"), 1e-9);
    assertEquals(1.0, inlet.getFlowRate("MSm3/day"), 1e-9);
  }

  /** Fixed representative gas properties give the stated hand-calculated result. */
  @Test
  void explicitTemperatureAndCompressibilityGiveHandCalculation() {
    WellFlow well = new WellFlow("gas well");
    well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 0.0, 363.15, 0.9);
    assertEquals(2.7366e-5, well.getWellProductionIndex(), 1e-9);
    well.setInletStream(reservoirGas());
    well.run();
    assertEquals(161.1, well.getOutletStream().getPressure("bara"), 0.1);
    well.setFlowingBottomHolePressure(200.0, "bara");
    well.run();
    assertEquals(0.6157, well.getOutletStream().getFlowRate("MSm3/day"), 1e-4);
  }

  /** No hidden reference gas is used if the inlet has not been configured. */
  @Test
  void missingInletRejected() {
    WellFlow well = new WellFlow("gas well");
    assertThrows(IllegalArgumentException.class,
        () -> well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 0.0));
  }

  /** Positive skin decreases deliverability, and invalid input is rejected atomically. */
  @Test
  void skinAndInvalidParameters() {
    WellFlow well = new WellFlow("gas well");
    well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 0.0, 363.15, 0.9);
    double initial = well.getWellProductionIndex();
    well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 3.0, 363.15, 0.9);
    double withSkin = well.getWellProductionIndex();
    assertTrue(withSkin < initial);
    assertEquals(initial * Math.log(5000.0) / (Math.log(5000.0) + 3.0), withSkin, 1e-12);
    assertThrows(IllegalArgumentException.class,
        () -> well.setDarcyLawParameters(10.0, 20.0, 0.0, 500.0, 0.1, 0.0, 363.15, 0.9));
    assertThrows(IllegalArgumentException.class,
        () -> well.setDarcyLawParameters(10.0, 20.0, 0.02, 0.1, 0.1, 0.0, 363.15, 0.9));
    assertThrows(IllegalArgumentException.class,
        () -> well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, -10.0, 363.15, 0.9));
    assertThrows(IllegalArgumentException.class,
        () -> well.setDarcyLawParameters(10.0, 20.0, 0.02, 500.0, 0.1, 0.0, 363.15, Double.NaN));
    assertEquals(withSkin, well.getWellProductionIndex(), 0.0);
  }
}
