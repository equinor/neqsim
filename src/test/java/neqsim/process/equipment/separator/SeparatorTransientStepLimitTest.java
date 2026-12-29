package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the longest explicit step of a dynamic separator, and the filling of a vessel with a closed liquid outlet
 * (EvenSol/NeqSim-Colab#835).
 */
class SeparatorTransientStepLimitTest extends neqsim.NeqSimTest {
  private static final double GAS_CAP_FRACTION = Separator.TRANSIENT_STABILITY_FACTOR;
  private static final double DIAMETER = 5.046;
  private static final double AREA = Math.PI / 4.0 * DIAMETER * DIAMETER;
  private static final double FEED_KG_PER_HOUR = 50000.0;

  private Separator vessel;

  /** A pump feeds a vertical vessel that is half full. The valve on the liquid outlet closes at time zero. */
  private ProcessSystem fillingVessel(double nitrogen, Double valveCv) {
    SystemInterface fluid = new SystemSrkCPAstatoil(288.15, 1.01325);
    fluid.addComponent("water", 1.0 - nitrogen);
    if (nitrogen > 0.0) {
      fluid.addComponent("nitrogen", nitrogen);
    }
    fluid.setMixingRule(10);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(FEED_KG_PER_HOUR, "kg/hr");
    Pump pump = new Pump("pump", feed);
    pump.setOutletPressure(2.2, "bara");
    vessel = new Separator("vessel", pump.getOutletStream());
    vessel.setInternalDiameter(DIAMETER);
    vessel.setSeparatorLength(10.0);
    vessel.setOrientation("vertical");
    vessel.setLiquidLevel(0.5);
    ThrottlingValve draw = new ThrottlingValve("draw", vessel.getLiquidOutStream());
    draw.setOutletPressure(1.01325);
    if (valveCv != null) {
      draw.setCv(valveCv);
    }
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.add(vessel);
    process.add(draw);
    process.run();
    feed.setCalculateSteadyState(false);
    pump.setCalculateSteadyState(false);
    vessel.setCalculateSteadyState(false);
    draw.setCalculateSteadyState(false);
    draw.setPercentValveOpening(0.0);
    return process;
  }

  /** The outlets follow the valve after the first step, so the balance is taken from there. */
  private void assertFillsAtFeedRate(ProcessSystem process, double step, int steps, int mostSubsteps) {
    process.runTransient(step, UUID.randomUUID());
    double startVolume = vessel.calcLiquidVolume();
    for (int i = 0; i < steps; i++) {
      process.runTransient(step, UUID.randomUUID());
      assertEquals(0.0, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1.0e-6);
      assertTrue(process.getLastTransientSubstepCount() <= mostSubsteps,
          process.getLastTransientSubstepCount() + " sub-steps");
    }
    double liquidDensity = vessel.getThermoSystem().getPhase("aqueous").getMass()
        / vessel.getThermoSystem().getPhase("aqueous").getVolume("m3");
    double expectedRise = FEED_KG_PER_HOUR / 3600.0 * step * steps / liquidDensity / AREA;
    assertEquals(expectedRise, (vessel.calcLiquidVolume() - startVolume) / AREA, 0.02 * expectedRise);
    assertEquals(0.0, vessel.getTransientMassBalanceErrorFraction(), 1.0e-10);
  }

  @Test
  void pureWaterFillsTheVesselInFewSteps() {
    // Water vapour at 0.017 bara weighs 1.3 kg here. Compared with that, the feed would need steps of 9 ms.
    assertFillsAtFeedRate(fillingVessel(0.0, null), 5.0, 8, 1);
    assertEquals(0.0173, vessel.getPressure(), 5.0e-4);
  }

  @Test
  void waterFillsAndCompressesNitrogen() {
    ProcessSystem process = fillingVessel(0.01, null);
    assertFillsAtFeedRate(process, 5.0, 24, 1);
    double pressure = vessel.getPressure();
    double level = vessel.getLiquidLevel();

    ProcessSystem fine = fillingVessel(0.01, null);
    // One step of 5 s closes the outlet at the same time as above.
    fine.setAutomaticTransientSubstepping(false);
    fine.runTransient(5.0, UUID.randomUUID());
    fine.setMaxTransientSubstep(1.0);
    for (int i = 0; i < 24; i++) {
      fine.runTransient(5.0, UUID.randomUUID());
    }
    assertEquals(vessel.getPressure(), pressure, 1.0e-3 * pressure);
    assertEquals(vessel.getLiquidLevel(), level, 1.0e-4);
  }

  @Test
  void valveWithoutCapacityKeepsTheLiquid() {
    assertFillsAtFeedRate(fillingVessel(0.01, 0.0), 5.0, 4, 1);
  }

  private static SystemInterface flashed(double temperature, double pressure, Object... composition) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  private static Stream stream(SystemInterface fluid, double kgPerSecond) {
    Stream stream = new Stream("stream", fluid.clone());
    stream.setFlowRate(kgPerSecond, "kg/sec");
    stream.run();
    return stream;
  }

  private static Stream closed(SystemInterface fluid) {
    Stream stream = stream(fluid, 1.0);
    stream.getThermoSystem().setEmptyFluid();
    return stream;
  }

  private static double step(SystemInterface vesselFluid, double gasVolume, double liquidVolume, Stream feed,
      Stream gasOutlet, Stream... liquidOutlets) {
    return new SeparatorTransientStepLimit(vesselFluid, gasVolume, liquidVolume, GAS_CAP_FRACTION).longestStep(feed,
        gasOutlet, liquidOutlets);
  }

  private final SystemInterface oilAndGas = flashed(300.0, 5.0, "methane", 0.5, "nC10", 0.5);

  private double strictStep(SystemInterface fluid, double gasVolume, double flow) {
    return GAS_CAP_FRACTION * fluid.getPhase("gas").getDensity("kg/m3") * gasVolume / flow;
  }

  @Test
  void gasFeedKeepsTheGasCapLimit() {
    SystemInterface gas = flashed(300.0, 5.0, "methane", 1.0);
    double step = step(oilAndGas, 10.0, 10.0, stream(gas, 2.0), closed(gas), closed(gas));
    assertEquals(strictStep(oilAndGas, 10.0, 2.0), step, 1.0e-9);
  }

  @Test
  void deadLiquidIsLimitedByTheLiquidInventory() {
    SystemInterface oil = flashed(300.0, 5.0, "nC10", 1.0);
    double step = step(oilAndGas, 10.0, 40.0, stream(oil, 2.0), closed(oil), closed(oil));
    double liquidMass = oilAndGas.getPhase("oil").getMass() / oilAndGas.getPhase("oil").getVolume("m3") * 40.0;
    assertEquals(SeparatorTransientStepLimit.LIQUID_EXCHANGE_FRACTION * liquidMass / 2.0, step, 1.0e-6 * step);
    assertTrue(step > 5.0 * strictStep(oilAndGas, 10.0, 2.0));
  }

  @Test
  void nearlyFullVesselIsLimitedByTheRoomForLiquid() {
    SystemInterface oil = flashed(300.0, 5.0, "nC10", 1.0);
    double roomy = step(oilAndGas, 10.0, 90.0, stream(oil, 2.0), closed(oil), closed(oil));
    double full = step(oilAndGas, 0.5, 99.5, stream(oil, 2.0), closed(oil), closed(oil));
    assertTrue(full < 0.3 * roomy);
    assertTrue(full >= strictStep(oilAndGas, 0.5, 2.0));
  }

  @Test
  void feedThatBoilsInTheVesselCountsAsGas() {
    SystemInterface propane = flashed(300.0, 20.0, "propane", 1.0, "nC10", 0.01);
    assertEquals(1, propane.getNumberOfPhases());
    SystemInterface cold = flashed(240.0, 20.0, "propane", 1.0, "nC10", 0.01);
    double boiling = step(oilAndGas, 10.0, 50.0, stream(propane, 2.0), closed(propane), closed(propane));
    double notBoiling = step(oilAndGas, 10.0, 50.0, stream(cold, 2.0), closed(cold), closed(cold));
    assertTrue(boiling < 0.5 * notBoiling, boiling + " s and " + notBoiling + " s");
    assertTrue(boiling >= strictStep(oilAndGas, 10.0, 2.0));
  }

  @Test
  void allLiquidOutletsCount() {
    SystemInterface oil = flashed(300.0, 5.0, "nC10", 1.0);
    double one = step(oilAndGas, 10.0, 10.0, closed(oil), closed(oil), stream(oil, 2.0));
    double two = step(oilAndGas, 10.0, 10.0, closed(oil), closed(oil), stream(oil, 2.0), stream(oil, 2.0));
    assertEquals(0.5 * one, two, 1.0e-9 * one);
  }

  @Test
  void emptyVesselAndUnusableFeedFallBackToTheGasCapLimit() {
    SystemInterface oil = flashed(300.0, 5.0, "nC10", 1.0);
    double strict = strictStep(oilAndGas, 10.0, 2.0);
    assertEquals(strict, step(oilAndGas, 10.0, 0.0, stream(oil, 2.0), closed(oil), closed(oil)), 1.0e-9);
    Stream broken = stream(oil, 2.0);
    broken.getThermoSystem().getPhase(0).getComponent(0).setNumberOfMolesInPhase(Double.NaN);
    assertTrue(step(oilAndGas, 10.0, 10.0, broken, closed(oil), closed(oil)) >= strict * (1.0 - 1.0e-12));
  }

  @Test
  void closedVesselHasNoLimit() {
    SystemInterface oil = flashed(300.0, 5.0, "nC10", 1.0);
    assertEquals(Double.POSITIVE_INFINITY, step(oilAndGas, 10.0, 10.0, closed(oil), closed(oil), closed(oil)));
  }
}
