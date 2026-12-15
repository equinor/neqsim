package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemWaterIF97;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Safety checks for the fixed-mass exchanger's single-phase thermal contract. */
class HeatExchangerPhaseGuardTest {
  /**
   * Builds a four-cell liquid-water exchanger with different side pressures.
   *
   * @return initialized exchanger
   */
  private HeatExchanger exchanger() {
    SystemWaterIF97 hotFluid = new SystemWaterIF97(400.0, 10.0);
    SystemWaterIF97 coldFluid = new SystemWaterIF97(330.0, 5.0);
    hotFluid.setTotalFlowRate(1.0, "kg/sec");
    coldFluid.setTotalFlowRate(0.2, "kg/sec");
    Stream hot = new Stream("hot", hotFluid);
    Stream cold = new Stream("cold", coldFluid);
    hot.run();
    cold.run();
    HeatExchanger hx = new HeatExchanger("hx", hot, cold);
    hx.setDynamicModelEnabled(true);
    hx.setCalculateSteadyState(false);
    hx.setThermalCellCount(4);
    hx.setWallMass(250.0);
    hx.setWallCp(500.0);
    hx.setShellHoldupVolume(0.2);
    hx.setTubeHoldupVolume(0.15);
    hx.setHeatTransferArea(10.0);
    hx.setShellSideHtc(2000.0);
    hx.setTubeSideHtc(2000.0);
    hx.run();
    return hx;
  }

  /** A liquid-to-vapour inlet jump must not overwrite the retained liquid inventory. */
  @Test
  void rejectsSinglePhaseInletJumpWithoutChangingAcceptedState() {
    HeatExchanger hx = exchanger();
    hx.runTransient(1.0, UUID.randomUUID());
    StreamInterface outlet = hx.getOutStream(1);
    double beforeTemperature = outlet.getTemperature();
    double beforeEnergy = hx.getThermalInventoryEnergyJ();
    double beforeTime = hx.getTime();
    assertEquals(PhaseType.AQUEOUS, outlet.getFluid().getPhase(0).getType());
    hx.getInStream(1).setTemperature(440.0);
    hx.getInStream(1).run();
    assertEquals(1, hx.getInStream(1).getFluid().getNumberOfPhases());
    assertEquals(PhaseType.GAS, hx.getInStream(1).getFluid().getPhase(0).getType());
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> hx.runTransient(1.0, UUID.randomUUID()));
    assertTrue(error.getMessage().contains("phase label"));
    assertSame(outlet, hx.getOutStream(1));
    assertSame(outlet, hx.getOutletStreams().get(1));
    assertEquals(beforeTemperature, outlet.getTemperature(), 0.0);
    assertEquals(beforeEnergy, hx.getThermalInventoryEnergyJ(), 0.0);
    assertEquals(beforeTime, hx.getTime(), 0.0);
  }

  /** Rejects a trial cell that becomes steam although both inlet feeds remain liquid. */
  @Test
  void rejectsCellPhaseJumpAndRetainsLastAcceptedState() {
    HeatExchanger hx = exchanger();
    StreamInterface first = hx.getOutStream(0);
    StreamInterface second = hx.getOutStream(1);
    double firstTemperature = first.getTemperature();
    double secondTemperature = second.getTemperature();
    double energy = hx.getThermalInventoryEnergyJ();
    hx.getInStream(0).setTemperature(443.0);
    hx.getInStream(0).run();
    assertEquals(PhaseType.AQUEOUS, hx.getInStream(0).getFluid().getPhase(0).getType());
    assertEquals(PhaseType.AQUEOUS, hx.getInStream(1).getFluid().getPhase(0).getType());
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> hx.runTransient(100000.0, UUID.randomUUID()));
    assertTrue(error.getMessage().contains("phase label"));
    assertSame(first, hx.getOutStream(0));
    assertSame(second, hx.getOutStream(1));
    assertEquals(firstTemperature, first.getTemperature(), 0.0);
    assertEquals(secondTemperature, second.getTemperature(), 0.0);
    assertEquals(energy, hx.getThermalInventoryEnergyJ(), 0.0);
    assertEquals(0.0, hx.getTime(), 0.0);
  }

  /** The multicell path must still reject an actual two-phase inlet. */
  @Test
  void rejectsTwoPhaseInletWithoutChangingInventory() {
    HeatExchanger hx = exchanger();
    double energy = hx.getThermalInventoryEnergyJ();
    SystemSrkEos fluid = new SystemSrkEos(293.15, 5.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("n-decane", 0.5);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate(1.0, "kg/sec");
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    hx.getInStream(0).setThermoSystem(fluid);
    assertThrows(IllegalArgumentException.class, () -> hx.runTransient(1.0, UUID.randomUUID()));
    assertEquals(energy, hx.getThermalInventoryEnergyJ(), 0.0);
    assertEquals(0.0, hx.getTime(), 0.0);
  }
}
