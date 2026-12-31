package neqsim.process.equipment.powergeneration.gasturbine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests that a gas turbine reports its load against the power available at site. */
class GasTurbineUnitCapacityTest {
  private GasTurbineUnit turbine;
  private ProcessSystem process;

  @BeforeEach
  void setUp() {
    SystemInterface gas = new SystemSrkEos(298.15, 30.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream fuel = new Stream("fuel", gas);
    fuel.setFlowRate(5000.0, "kg/hr");
    turbine = new GasTurbineUnit("GT", fuel, GasTurbineCatalog.get("LM2500"));
    turbine.setDemandedPower(15.0e6);
    process = new ProcessSystem();
    process.add(fuel);
    process.add(turbine);
    process.run();
  }

  @Test
  void utilizationFollowsAmbientTemperature() {
    double cold = turbine.getMaxUtilization();
    assertEquals(turbine.getDemandedPowerW() / turbine.getAvailablePowerW(), cold, 1.0e-9);
    turbine.setAmbientTemperatureC(35.0);
    process.run();
    assertTrue(turbine.getMaxUtilization() > cold);
    assertEquals(turbine.getLoadFraction(), turbine.getMaxUtilization(), 1.0e-9);
  }

  @Test
  void overloadIsAHardLimitAndTheProcessBottleneck() {
    assertFalse(turbine.isHardLimitExceeded());
    turbine.setDemandedPower(1.2 * turbine.getAvailablePowerW());
    process.run();
    assertTrue(turbine.isHardLimitExceeded());
    assertEquals(1.2, turbine.getMaxUtilization(), 1.0e-9);
    assertSame(turbine, process.getBottleneck());
  }

  @Test
  void processCopyKeepsLiveUtilizationAndUserLimits() {
    turbine.addCapacityConstraint(
        new CapacityConstraint("fuel", "kg/hr", CapacityConstraint.ConstraintType.SOFT).setDesignValue(4000.0));
    ProcessSystem copy = process.copy();
    GasTurbineUnit copied = (GasTurbineUnit) copy.getUnit("GT");
    copied.setDemandedPower(10.0e6);
    copy.run();
    assertEquals(10.0e6 / copied.getAvailablePowerW(), copied.getCapacityConstraints().get("power").getUtilization(),
        1.0e-9);
    assertTrue(copied.getCapacityConstraints().containsKey("fuel"));
    assertEquals(15.0e6 / turbine.getAvailablePowerW(), turbine.getMaxUtilization(), 1.0e-9);
  }

  @Test
  void userCanReplaceOrRemoveThePowerLimit() {
    turbine.addCapacityConstraint(new CapacityConstraint("power", "kW", CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(20000.0).setValueSupplier(() -> turbine.getDemandedPowerW() / 1000.0));
    assertEquals(0.75, turbine.getMaxUtilization(), 1.0e-9);
    assertTrue(turbine.removeCapacityConstraint("power"));
    assertTrue(turbine.getCapacityConstraints().isEmpty());
  }
}
