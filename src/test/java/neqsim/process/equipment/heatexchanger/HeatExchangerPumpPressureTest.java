package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Coupled pump and exchanger pressure boundary regressions for issue 6636.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HeatExchangerPumpPressureTest {
  private final Stream hot = liquid("hot", 345);
  private final Stream cold = liquid("cold", 295);
  private final Pump pump = new Pump("P", cold);
  private final HeatExchanger hx;

  /** Initializes the four-cell example at 8 bara. */
  HeatExchangerPumpPressureTest() {
    pump.setOutletPressure(8, "bara");
    pump.setIsentropicEfficiency(0.72);
    pump.setSpeed(1800);
    pump.run();
    pump.setCalculateSteadyState(false);
    pump.setSpeedTimeConstant(2);
    pump.setOutletPressureTimeConstant(3);
    hx = new HeatExchanger("HX", hot, pump.getOutletStream());
    hx.setUAvalue(2000);
    hx.setShellHoldupVolume(0.06);
    hx.setTubeHoldupVolume(0.05);
    hx.setWallMass(80);
    hx.setWallCp(500);
    hx.setShellSideHtc(400);
    hx.setTubeSideHtc(400);
    hx.setHeatTransferArea(10);
    hx.setThermalCellCount(4);
    hx.run();
    hx.setDynamicModelEnabled(true);
    hx.setCalculateSteadyState(false);
  }

  /**
   * Builds a single-phase feed at 5 bara.
   *
   * @param name stream tag
   * @param temperature temperature in K
   * @return flashed feed
   */
  private static Stream liquid(String name, double temperature) {
    SystemSrkEos fluid = new SystemSrkEos(temperature, 5);
    fluid.addComponent("n-heptane", 1.0);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(2, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Advances both units once.
   *
   * @param dt interval in seconds
   * @return physical interval identifier
   */
  private UUID advance(double dt) {
    UUID id = UUID.randomUUID();
    pump.runTransient(dt, id);
    hx.runTransient(dt, id);
    return id;
  }

  /** Warns before stepping and keeps the original fixed-pressure guard atomic. */
  @Test
  void warnsBeforeStepping() {
    ProcessSystem process = new ProcessSystem();
    process.add(pump);
    process.add(hx);
    assertTrue(process.validateSetup().getIssues().stream()
        .anyMatch(issue -> issue.getMessage().contains("HX side 1 requires fixed pressure but pump P")));
    hx.setThermalVariablePressureEnabled(true);
    assertFalse(process.validateSetup().getIssues().stream()
        .anyMatch(issue -> issue.getCategory().contains("thermalPressure")));
    hx.setThermalVariablePressureEnabled(false);
    advance(0.5);
    double energy = hx.getThermalInventoryEnergyJ();
    pump.setOutletPressure(10, "bara");
    assertThrows(IllegalArgumentException.class, () -> advance(0.5));
    assertEquals(energy, hx.getThermalInventoryEnergyJ());
    assertEquals(0.5, hx.getTime());
  }

  /** Checks parity, pressure work, conservation, replay and reversal. */
  @Test
  void accountsForPressureWorkOnce() {
    HeatExchangerPumpPressureTest fixed = new HeatExchangerPumpPressureTest();
    hx.setThermalVariablePressureEnabled(true);
    advance(0.5);
    fixed.advance(0.5);
    assertEquals(fixed.hx.getThermalInventoryEnergyJ(), hx.getThermalInventoryEnergyJ());
    assertEquals(0.0, hx.getLastThermalBalance().getPressureWorkJ());
    double initial = hx.getThermalInventoryEnergyJ();
    pump.setOutletPressure(10, "bara");
    UUID id = advance(0.5);
    double pressure = hx.getOutStream(1).getPressure("bara");
    assertEquals(8.30703655, pressure, 1.0e-8);
    assertEquals(2.0, hx.getOutStream(1).getFlowRate("kg/sec"), 1.0e-9);
    HeatExchanger.Balance balance = hx.getLastThermalBalance();
    assertEquals(0.05 * (pressure - 8) * 1.0e5, balance.getPressureWorkJ(), 0.5);
    double energy = hx.getThermalInventoryEnergyJ();
    assertEquals(energy - initial, balance.getBoundaryEnergyJ() + balance.getPressureWorkJ(), 1.0e-5);
    hx.runTransient(0.5, id);
    assertEquals(energy, hx.getThermalInventoryEnergyJ(), 1.0e-7);
    assertEquals(1.0, hx.getTime());
    pump.setOutletPressure(7, "bara");
    advance(0.5);
    assertTrue(hx.getLastThermalBalance().getPressureWorkJ() < 0);
    assertEquals(0, hx.getLastThermalBalance().getResidualJ(), 1.0e-4);
  }

  /** Rejects unsupported phase equilibrium and changes in fluid identity. */
  @Test
  void retainsInventoryRestrictions() {
    hx.setThermalVariablePressureEnabled(true);
    hx.setThermalPhaseEquilibriumEnabled(true);
    assertThrows(IllegalArgumentException.class, () -> advance(0.5));
    hx.setThermalPhaseEquilibriumEnabled(false);
    advance(0.5);
    SystemSrkEos changed = new SystemSrkEos(345, 5);
    changed.addComponent("n-heptane", 0.9);
    changed.addComponent("n-octane", 0.1);
    changed.setMixingRule(2);
    hot.setThermoSystem(changed);
    hot.run();
    assertThrows(IllegalArgumentException.class, () -> advance(0.5));
  }

  /**
   * Integrates the same two seconds after the pressure request.
   *
   * @param steps number of intervals
   * @return final tube outlet temperature in K
   */
  private double trajectory(int steps) {
    hx.setThermalVariablePressureEnabled(true);
    advance(0.5);
    pump.setOutletPressure(10, "bara");
    for (int i = 0; i < steps; i++) {
      advance(2.0 / steps);
      assertEquals(0, hx.getLastThermalBalance().getResidualJ(), 1.0e-4);
    }
    return hx.getOutStream(1).getTemperature();
  }

  /** Verifies decreasing differences under time refinement. */
  @Test
  void refinesPumpStep() {
    double coarse = trajectory(4);
    double medium = new HeatExchangerPumpPressureTest().trajectory(8);
    double fine = new HeatExchangerPumpPressureTest().trajectory(16);
    assertTrue(Math.abs(fine - medium) < Math.abs(medium - coarse));
  }
}
