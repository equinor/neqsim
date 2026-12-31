package neqsim.process.equipment.powergeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks combined-cycle delivery of the same fuel energy used by the detailed combustor.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CombinedCycleFuelTest {
  /**
   * Test a methane or mixed fuel at 30 bara.
   *
   * @param blend whether to include ethane, propane and inerts
   * @param rate mass flow in kg/s
   * @return reported fuel power in W
   */
  private double checkFuel(boolean blend, double rate) {
    SystemSrkEos gas = new SystemSrkEos(blend ? 288.15 : 298.15, 30.0);
    gas.addComponent("methane", blend ? 0.9 : 1.0);
    if (blend) {
      gas.addComponent("ethane", 0.05);
      gas.addComponent("propane", 0.015);
      gas.addComponent("CO2", 0.02);
      gas.addComponent("nitrogen", 0.015);
    }
    gas.setMixingRule("classic");
    Stream stream = new Stream("fuel", gas);
    stream.setFlowRate(rate, "kg/sec");
    stream.run();
    Standard_ISO6976 standard = stream.getISO6976("molar", 0.0, 0.0);
    standard.calculate();
    double watts = standard.getValue("InferiorCalorificValue") * 1000.0 * rate / stream.getFluid().getMolarMass();
    CombinedCycleSystem plant = new CombinedCycleSystem("CCGT", stream);
    plant.run();
    assertEquals(watts, plant.getFuelEnergyInput(), watts * 1e-8);
    assertTrue(plant.getTotalPower() > 0.0 && plant.getTotalPower() < watts);
    assertEquals(plant.getTotalPower() / watts, plant.getOverallEfficiency(), 1e-9);
    return plant.getFuelEnergyInput();
  }

  /** One kg/s of methane supplies approximately 50 MW on the lower heating value basis. */
  @Test
  void methaneFuelRate() {
    assertEquals(50.0e6, checkFuel(false, 1.0), 0.5e6);
  }

  /** Fuel input scales with mass flow for the same gas analysis. */
  @Test
  void mixedGasRate() {
    assertEquals(2.58 * checkFuel(true, 1.0), checkFuel(true, 2.58), 0.01);
  }

  /** The combined cycle lets its HRSG reach the pinch by default, and a lower effectiveness scales the steam power. */
  @Test
  void steamPowerUsesFullHeatRecoveryByDefault() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 30.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream stream = new Stream("fuel", gas);
    stream.setFlowRate(1.0, "kg/sec");
    stream.run();
    CombinedCycleSystem plant = new CombinedCycleSystem("CCGT", stream);
    plant.run();
    double fullSteamPower = plant.getSteamTurbinePower();
    plant.setHrsgEffectiveness(0.85);
    plant.run();
    assertTrue(fullSteamPower > 0.0);
    assertEquals(0.85 * fullSteamPower, plant.getSteamTurbinePower(), 1.0e-6 * fullSteamPower);
  }
}
