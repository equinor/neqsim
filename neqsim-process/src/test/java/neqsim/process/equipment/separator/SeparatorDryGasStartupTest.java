package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Steady-to-transient inventory regressions for the dry vessel in Colab #901. */
class SeparatorDryGasStartupTest {
  private ProcessSystem solvedVessel(double heptane, String orientation, double level) {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 60.0);
    fluid.addComponent("methane", 0.9 - heptane);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    if (heptane > 0.0) {
      fluid.addComponent("n-heptane", heptane);
    }
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(2.0, "MSm3/day");
    feed.setTemperature(30.0, "C");
    feed.setPressure(60.0, "bara");
    Separator vessel = new Separator("V", feed);
    vessel.setOrientation(orientation);
    vessel.setInternalDiameter(1.5);
    vessel.setSeparatorLength(3.4);
    if (level >= 0.0) {
      vessel.setLiquidLevel(level);
    }
    ThrottlingValve valve = new ThrottlingValve("PV", vessel.getGasOutStream());
    valve.setOutletPressure(55.0);
    valve.setPercentValveOpening(50.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.add(valve);
    process.run();
    vessel.setCalculateSteadyState(false);
    valve.setCalculateSteadyState(false);
    process.setTimeStep(1.0);
    return process;
  }

  @ParameterizedTest
  @ValueSource(doubles = {-1.0, 0.0, 0.01, 0.2, 0.5})
  void dryVerticalVesselHoldsPressureWithoutPreparation(double level) {
    ProcessSystem process = solvedVessel(0.0, "vertical", level);
    Separator vessel = (Separator) process.getUnit("V");
    assertEquals(level < 0.0 ? 0.5 : level, vessel.getLiquidLevel(), 1e-12);
    assertEquals(1, vessel.getThermoSystem().getNumberOfPhases());
    for (int step = 1; step <= 10; step++) {
      process.runTransient(1.0);
      assertEquals(60.0, vessel.getGasOutStream().getPressure("bara"), 0.01, "step " + step);
      assertEquals(0.0, vessel.getLiquidLevel(), 1e-12);
      assertEquals(0.0, vessel.getTransientMassBalanceError(), 1e-6);
    }
  }

  @Test
  void explicitHeightSurvivesPreparationButCannotCreateASecondPhase() {
    Separator vessel = (Separator) solvedVessel(1.0e-7, "horizontal", 0.2).getUnit("V");
    assertEquals(1, vessel.getThermoSystem().getNumberOfPhases());
    vessel.prepareDryGasStartup();
    assertEquals(0.2, vessel.getLiquidLevel(), 1e-12);
    double volume = Math.PI * 1.5 * 1.5 * 3.4 / 4.0;
    double expectedMoles = volume * vessel.getThermoSystem().getTotalNumberOfMoles()
        / vessel.getThermoSystem().getPhase(0).getVolume("m3");
    vessel.initializeTransientCalculation();
    assertEquals(0.0, vessel.getLiquidLevel(), 1e-12);
    assertEquals(expectedMoles, vessel.getThermoSystem().getTotalNumberOfMoles(), expectedMoles * 1e-8);
    assertEquals(volume, vessel.getThermoSystem().getVolume("m3"), 1e-7);
  }

  @Test
  void preparationStillExposesZeroBeforeInstrumentationAndLeavesWetInventoryAlone() {
    Separator dry = (Separator) solvedVessel(0.0, "vertical", -1.0).getUnit("V");
    dry.prepareDryGasStartup();
    assertEquals(0.0, dry.getLiquidLevel(), 1e-12);
    Separator wet = (Separator) solvedVessel(0.07, "vertical", 0.2).getUnit("V");
    assertTrue(wet.getThermoSystem().hasPhaseType("oil"));
    wet.prepareDryGasStartup();
    assertEquals(0.2, wet.getLiquidLevel(), 1e-12);
    wet.initializeTransientCalculation();
    assertEquals(0.2, wet.getLiquidLevel(), 1e-6);
    wet.prepareDryGasStartup();
    assertEquals(0.2, wet.getLiquidLevel(), 1e-6);
  }
}
