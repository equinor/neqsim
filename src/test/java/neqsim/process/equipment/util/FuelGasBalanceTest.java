package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineCatalog;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests for fuel gas conditioning, turbine demand and withdrawal of fuel from the process. */
class FuelGasBalanceTest {
  private Stream feed;
  private Splitter takeOff;
  private Compressor compressor;
  private FuelGasSystem fuel;
  private GasTurbineUnit turbine;
  private FuelGasBalance balance;

  private static SystemInterface gas(double co2, double propane, double hexane) {
    SystemInterface fluid = new SystemSrkEos(313.15, 45.0);
    fluid.addComponent("methane", 1.0 - co2 - propane - hexane);
    fluid.addComponent("CO2", co2);
    fluid.addComponent("propane", propane);
    fluid.addComponent("n-hexane", hexane);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /** Fuel is taken before the compressor, so the withdrawal changes the load that sets the demand. */
  private ProcessSystem plant() {
    feed = new Stream("feed", gas(0.02, 0.04, 0.001));
    feed.setFlowRate(300000.0, "kg/hr");
    feed.run();
    takeOff = new Splitter("fuel take-off", feed, 2);
    compressor = new Compressor("export compressor", takeOff.getSplitStream(0));
    compressor.setOutletPressure(150.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    Cooler cooler = new Cooler("aftercooler", compressor.getOutletStream());
    cooler.setOutTemperature(40.0, "C");
    fuel = new FuelGasSystem("fuel gas", takeOff.getSplitStream(1));
    turbine = new GasTurbineUnit("GT", fuel.getOutletStream(), GasTurbineCatalog.get("LM2500"));
    turbine.addPowerConsumer(compressor);
    fuel.addConsumer(turbine);
    balance = new FuelGasBalance("fuel balance", fuel, takeOff, 1);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(takeOff);
    process.add(compressor);
    process.add(cooler);
    process.add(fuel);
    process.add(turbine);
    process.add(balance);
    return process;
  }

  private void assertBalanced(double relativeTolerance) {
    double burned = turbine.getFuelMassFlowKgPerHr();
    assertTrue(burned > 1000.0);
    assertEquals(burned, fuel.getOutletStream().getFlowRate("kg/hr"), relativeTolerance * burned);
    assertEquals(feed.getFlowRate("kg/hr"),
        compressor.getOutletStream().getFlowRate("kg/hr") + balance.getWithdrawnFlow(), 1.0);
  }

  @Test
  void withdrawsTurbineFuelFromTheProcess() {
    ProcessSystem process = plant();
    process.run();
    assertTrue(balance.solved());
    assertBalanced(1.0e-4);
    assertFalse(turbine.isOverloaded());
    // Shaft power divided by fuel heat must reproduce the turbine efficiency.
    double fuelHeat = turbine.getFuelMassFlowKgPerS() * fuel.getLowerHeatingValue() * 1.0e6;
    assertEquals(turbine.getThermalEfficiency(), compressor.getPower() / fuelHeat, 0.005);
    double power = compressor.getPower();

    feed.setFlowRate(240000.0, "kg/hr");
    process.run();
    assertTrue(compressor.getPower() < power);
    assertBalanced(1.0e-4);
  }

  @Test
  void optimizedExecutionGivesTheSameBalance() {
    ProcessSystem process = plant();
    process.runOptimized();
    assertBalanced(1.0e-4);
  }

  @Test
  void withdrawalFollowsLoadInADynamicRun() {
    ProcessSystem process = plant();
    process.run();
    double before = balance.getWithdrawnFlow();
    feed.setFlowRate(240000.0, "kg/hr");
    for (int i = 0; i < 5; i++) {
      process.runTransient(1.0);
    }
    assertTrue(balance.getWithdrawnFlow() < before);
    assertBalanced(1.0e-3);
  }

  @Test
  void reportsShortfallWhenTheGasCannotCoverTheDemand() {
    ProcessSystem process = plant();
    fuel.addConsumer("heater", FuelGasSystem.ConsumerType.FIRED_HEATER, 600000.0);
    process.run();
    assertTrue(balance.getShortfall() > 90000.0);
  }

  @Test
  void requiresTheFuelSystemOnTheControlledOutlet() {
    plant();
    assertThrows(IllegalArgumentException.class, () -> new FuelGasBalance("wrong", fuel, takeOff, 0));
    Splitter three = new Splitter("three", feed, 3);
    FuelGasSystem other = new FuelGasSystem("other", three.getSplitStream(2));
    assertThrows(IllegalArgumentException.class, () -> new FuelGasBalance("undefined", other, three, 2));
    three.setFlowRates(new double[] {-1.0, 1000.0, 100.0}, "kg/hr");
    assertNotNull(new FuelGasBalance("ok", other, three, 2));
  }

  private static FuelGasSystem conditioned(SystemInterface fluid) {
    fluid.setPressure(70.0);
    StreamInterface source = new Stream("source", fluid);
    source.setFlowRate(100000.0, "kg/hr");
    source.run();
    FuelGasSystem system = new FuelGasSystem("fuel", source);
    system.addConsumer("GT", FuelGasSystem.ConsumerType.GAS_TURBINE, 5000.0);
    system.run();
    return system;
  }

  @Test
  void heatingValueFollowsComposition() {
    FuelGasSystem lean = conditioned(gas(0.01, 0.02, 0.0));
    FuelGasSystem acid = conditioned(gas(0.20, 0.03, 0.0));
    assertEquals(48.5, lean.getLowerHeatingValue(), 0.5);
    assertEquals(30.3, acid.getLowerHeatingValue(), 0.5);
    assertTrue(acid.getWobbeIndex() < lean.getWobbeIndex() - 10.0);
    assertNull(lean.getKnockoutLiquidStream());
  }

  @Test
  void heatsRichGasAboveItsRealDewPointAndRemovesLiquid() {
    FuelGasSystem rich = conditioned(gas(0.02, 0.10, 0.01));
    // Liquid forms at 21 C after letdown from 70 to 31 bara.
    assertEquals(21.3, rich.getDewPoint(), 1.0);
    assertEquals(25.0, rich.getSuperheat(), 1.0e-6);
    assertEquals(rich.getDewPoint() + 25.0, rich.getOutletStream().getTemperature("C"), 1.0e-6);
    assertNotNull(rich.getKnockoutLiquidStream());
    assertEquals(rich.getRequiredInletFlow(),
        rich.getOutletStream().getFlowRate("kg/hr") + rich.getKnockoutLiquidStream().getFlowRate("kg/hr"), 5.0);
    assertTrue(rich.getHeaterDutyKW() > 0.0);
  }

  @Test
  void userDeliveryConditionsAreKept() {
    FuelGasSystem system = conditioned(gas(0.01, 0.02, 0.0));
    system.setOutletTemperature(60.0);
    system.setOutletPressure(25.0);
    system.addConsumer("GT 2", FuelGasSystem.ConsumerType.GAS_TURBINE, 1000.0);
    system.run();
    assertEquals(60.0, system.getOutletStream().getTemperature("C"), 1.0e-6);
    assertEquals(25.0, system.getOutletPressure(), 0.0);
    assertFalse(system.getOutletStream().getFluid().getNumberOfPhases() > 1);
  }
}
