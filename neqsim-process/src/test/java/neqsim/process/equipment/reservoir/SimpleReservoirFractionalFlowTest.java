package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Water cut and gas breakthrough of oil producers in a tank (NeqSim-Colab issue 607, item 3).
 *
 * @author NeqSim
 * @version 1.0
 */
class SimpleReservoirFractionalFlowTest {
  /** Seconds in one day. */
  private static final double DAY = 86400.0;

  /**
   * Creates an undersaturated oil tank with water.
   *
   * @param methane methane amount per 70 mol of n-heptane and n-decane
   * @param oil oil volume in EOS m3
   * @param water water volume in EOS m3
   * @return the tank
   */
  private static SimpleReservoir tank(double methane, double oil, double water) {
    return tank(methane, oil, water, false);
  }

  /**
   * Creates the test tank on the requested volume basis.
   *
   * @param methane methane amount per 70 mol of n-heptane and n-decane
   * @param oil oil volume in m3 on the selected basis
   * @param water water volume in m3 on the selected basis
   * @param corrected whether to use density-corrected volumes
   * @return the tank
   */
  private static SimpleReservoir tank(double methane, double oil, double water, boolean corrected) {
    SystemInterface fluid = new SystemSrkEos(358.15, 235.0);
    fluid.addComponent("methane", methane);
    fluid.addComponent("n-heptane", 35.0);
    fluid.addComponent("nC10", 35.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    SimpleReservoir tank = new SimpleReservoir("tank");
    tank.setUseCorrectedVolume(corrected);
    tank.setReservoirFluid(fluid, 0.0, oil, water);
    return tank;
  }

  /** A corrected tank with 40% water must use that saturation when computing producer mobility. */
  @Test
  void correctedTankUsesCorrectedSaturationsForFractionalFlow() {
    SimpleReservoir tank = tank(30.0, 6.0e6, 4.0e6, true);
    SystemInterface fluid = tank.getReservoirFluid();
    double muOil = fluid.getPhase("oil").getViscosity("kg/msec");
    double muWater = fluid.getPhase("aqueous").getViscosity("kg/msec");
    CoreyFractionalFlow model = new CoreyFractionalFlow();
    double expected = model.calculate(new double[] {0.0, 0.6, 0.4}, new double[] {0.0, muOil, muWater})[2];

    SystemInterface produced = tank.addOilProducer("OP", model).getFluid();
    double water = produced.getPhase("aqueous").getCorrectedVolume();
    double oil = produced.getPhase("oil").getCorrectedVolume();
    assertEquals(expected, water / (water + oil), 1.0e-3);
  }

  /** Compare with hand calculations of the two-phase and three-phase equations. */
  @Test
  void coreyFractionsMatchHandCalculation() {
    CoreyFractionalFlow model = new CoreyFractionalFlow();
    model.setEndPointSaturations(0.2, 0.3, 0.1, 0.05);
    model.setEndPointPermeabilities(0.4, 0.9, 0.7);
    model.setExponents(3.0, 2.0, 1.5);
    double[] viscosity = {0.02, 1.0, 0.4};
    // Sw = 0.45: Swn = 0.25/0.5, krw = 0.4*0.5^3 = 0.05, kro = 0.9*(0.25/0.5)^2 = 0.225.
    double[] flow = model.calculate(new double[] {0.0, 0.55, 0.45}, viscosity);
    assertArrayEquals(new double[] {0.0, 0.225 / 0.35, 0.125 / 0.35}, flow, 1e-12);
    // Sg = 0.25, Sw = 0.2: krg = 0.7*(0.2/0.65)^1.5, kro = 0.9*(0.45/0.7)^2.
    double gas = 0.7 * Math.pow(0.2 / 0.65, 1.5) / 0.02;
    double oil = 0.9 * Math.pow(0.45 / 0.7, 2.0);
    flow = model.calculate(new double[] {0.25, 0.55, 0.2}, viscosity);
    assertArrayEquals(new double[] {gas / (gas + oil), oil / (gas + oil), 0.0}, flow, 1e-12);
    // Three phases: Sor = (0.3*0.2 + 0.1*0.1)/0.3 = 7/30.
    double sor = 7.0 / 30.0;
    gas = 0.7 * Math.pow(0.05 / 0.65, 1.5) / 0.02;
    oil = 0.9 * Math.pow((0.5 - sor) / (0.8 - sor), 2.0);
    double water = 0.4 * Math.pow(0.4, 3.0) / 0.4;
    double total = gas + oil + water;
    flow = model.calculate(new double[] {0.1, 0.5, 0.4}, viscosity);
    assertArrayEquals(new double[] {gas / total, oil / total, water / total}, flow, 1e-12);
  }

  /** Connate water and critical gas do not flow, and swept oil is residual. */
  @Test
  void endPoints() {
    CoreyFractionalFlow model = new CoreyFractionalFlow();
    double[] viscosity = {0.02, 1.0, 0.4};
    assertArrayEquals(new double[] {0.0, 1.0, 0.0}, model.calculate(new double[] {0.05, 0.75, 0.2}, viscosity), 1e-12);
    assertArrayEquals(new double[] {0.0, 0.0, 1.0}, model.calculate(new double[] {0.0, 0.2, 0.8}, viscosity), 1e-12);
    double uniform = model.calculate(new double[] {0.0, 0.6, 0.4}, viscosity)[2];
    model.setContactedFraction(0.5, 1.0);
    double partial = model.calculate(new double[] {0.0, 0.6, 0.4}, viscosity)[2];
    // Water in half of the pore volume behaves like a tank saturation of 0.2 + 0.2/0.5 = 0.6.
    model.setContactedFraction(1.0, 1.0);
    assertEquals(model.calculate(new double[] {0.0, 0.4, 0.6}, viscosity)[2], partial, 1e-12);
    assertTrue(partial > uniform);
  }

  /** Invalid input is refused. */
  @Test
  void invalidInput() {
    CoreyFractionalFlow model = new CoreyFractionalFlow();
    assertThrows(IllegalArgumentException.class, () -> model.setEndPointSaturations(0.5, 0.5, 0.1, 0.0));
    assertThrows(IllegalArgumentException.class, () -> model.setEndPointPermeabilities(0.0, 1.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> model.setExponents(2.0, Double.NaN, 2.0));
    assertThrows(IllegalArgumentException.class, () -> model.setContactedFraction(0.0, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> model.calculate(new double[] {0.0, 0.5, 0.5}, new double[] {0.0, 1.0, 0.0}));
    assertThrows(IllegalArgumentException.class, () -> tank(30.0, 8.0e6, 2.0e6).addOilProducer("OP", null));
  }

  /** The default producer has no free water, and the new one follows the saturations with an exact material balance. */
  @Test
  void waterCutFollowsTankSaturation() {
    SimpleReservoir tank = tank(30.0, 6.0e6, 4.0e6);
    tank.addOilProducer("oil phase only");
    assertNull(tank.getOilProducer(0).getFractionalFlow());
    assertTrue(tank.getOilProducer(0).getWaterCut() < 0.01);

    CoreyFractionalFlow model = new CoreyFractionalFlow();
    StreamInterface stream = tank.addOilProducer("OP", model);
    Well well = tank.getOilProducer("OP");
    SystemInterface fluid = tank.getReservoirFluid();
    double muOil = fluid.getPhase("oil").getViscosity("kg/msec");
    double muWater = fluid.getPhase("aqueous").getViscosity("kg/msec");
    double expected = model.calculate(new double[] {0.0, 0.6, 0.4}, new double[] {0.0, muOil, muWater})[2];
    stream.setFlowRate(1000.0, "Sm3/day");
    stream.run();
    double water = stream.getFluid().getPhase("aqueous").getCorrectedVolume();
    double oil = stream.getFluid().getPhase("oil").getCorrectedVolume();
    assertEquals(expected, water / (water + oil), 1e-3);
    assertEquals(1000.0, well.getStdOilProduction() * DAY, 0.1);
    assertTrue(well.getWaterCut() > 0.05, "water cut " + well.getWaterCut());

    double[] before = moles(fluid);
    double[] rate = moles(stream.getFluid());
    double[] first = moles(tank.getOilProducer(0).getStream().getFluid());
    tank.runTransient(DAY);
    double[] after = moles(tank.getReservoirFluid());
    for (int i = 0; i < before.length; i++) {
      assertEquals((rate[i] + first[i]) * DAY, before[i] - after[i], 1e-9 * before[i]);
    }
    assertEquals(1000.0, tank.getOilProductionTotal("Sm3"), 200.0);
    assertTrue(tank.getWaterProductionTotal("Sm3") > 50.0);
  }

  /** A waterflood agrees with an independent balance of an incompressible oil-water tank. */
  @Test
  void waterfloodMatchesIncompressibleBalance() {
    SimpleReservoir tank = tank(30.0, 8.0e6, 2.0e6);
    CoreyFractionalFlow model = new CoreyFractionalFlow();
    StreamInterface oil = tank.addOilProducer("OP", model);
    StreamInterface water = tank.addWaterInjector("WI");
    tank.run();
    SystemInterface fluid = tank.getReservoirFluid();
    double[] viscosity = {0.0, fluid.getPhase("oil").getViscosity("kg/msec"),
        fluid.getPhase("aqueous").getViscosity("kg/msec")};
    // EOS volume of water per corrected volume, because the tank is held on the EOS volume.
    double waterFactor = fluid.getPhase("aqueous").getVolume("m3") / fluid.getPhase("aqueous").getCorrectedVolume();
    double oilFactor = fluid.getPhase("oil").getVolume("m3") / fluid.getPhase("oil").getCorrectedVolume();
    double saturation = 0.2;
    double step = 0.02;
    double lastCut = -1.0;
    for (int i = 0; i < 40; i++) {
      // Replace the withdrawn EOS volume: 2 % of the pore volume in each step.
      double seconds = 60.0 * DAY;
      oil.setFlowRate(oil.getFlowRate("kg/sec") * step * 1.0e7 / (oil.getFluid().getVolume("m3") * seconds), "kg/sec");
      water.setFlowRate(water.getFlowRate("kg/sec") * step * 1.0e7 / (water.getFluid().getVolume("m3") * seconds),
          "kg/sec");
      tank.runTransient(seconds);
      double cut = model.calculate(new double[] {0.0, 1.0 - saturation, saturation}, viscosity)[2];
      double waterOut = cut * waterFactor / (cut * waterFactor + (1.0 - cut) * oilFactor);
      saturation += step * (1.0 - waterOut);
      double tankCut = tank.getOilProducer(0).getWaterCut();
      assertTrue(tankCut >= lastCut - 1e-9, "water cut falls in step " + i);
      lastCut = tankCut;
    }
    SystemInterface end = tank.getReservoirFluid();
    assertEquals(saturation, end.getPhase("aqueous").getVolume("m3") / 1.0e7, 0.01);
    assertEquals(235.0, end.getPressure("bara"), 0.5);
    assertTrue(lastCut > 0.7, "final water cut " + lastCut);
  }

  /** Depletion below the bubble point gives gas breakthrough only for the producer with fractional flow. */
  @Test
  void gasBreakthroughBelowBubblePoint() {
    SimpleReservoir reference = tank(60.0, 1.0e7, 1.0e6);
    SimpleReservoir tank = tank(60.0, 1.0e7, 1.0e6);
    StreamInterface oilPhase = reference.addOilProducer("OP");
    StreamInterface all = tank.addOilProducer("OP", new CoreyFractionalFlow());
    double initial = tank.getOilProducer(0).getGOR();
    assertEquals(reference.getOilProducer(0).getGOR(), initial, 1e-6 * initial);
    for (int i = 0; i < 20; i++) {
      oilPhase.setFlowRate(3.0e6, "kg/day");
      all.setFlowRate(3.0e6, "kg/day");
      reference.runTransient(20.0 * DAY);
      tank.runTransient(20.0 * DAY);
    }
    assertTrue(tank.getReservoirFluid().hasPhaseType("gas"));
    assertTrue(reference.getOilProducer(0).getGOR() < initial);
    assertTrue(tank.getOilProducer(0).getGOR() > 2.0 * initial,
        "GOR " + tank.getOilProducer(0).getGOR() + " from " + initial);
    assertTrue(tank.getReservoirFluid().getPressure("bara") < reference.getReservoirFluid().getPressure("bara"));
  }

  /** Run the example in docs/process/equipment/reservoirs.md. */
  @Tag("slow")
  @Test
  void documentedWaterfloodExample() {
    SimpleReservoir reservoir = tank(30.0, 8.0e6, 2.0e6);
    CoreyFractionalFlow flow = new CoreyFractionalFlow();
    flow.setEndPointSaturations(0.20, 0.25, 0.20, 0.05);
    flow.setEndPointPermeabilities(0.35, 1.0, 0.8);
    flow.setExponents(2.5, 2.0, 2.0);
    flow.setContactedFraction(0.6, 1.0);
    StreamInterface oil = reservoir.addOilProducer("OP-1", flow);
    StreamInterface water = reservoir.addWaterInjector("WI-1");
    reservoir.run();
    double initialCut = reservoir.getOilProducer(0).getWaterCut();
    for (int month = 0; month < 24; month++) {
      oil.setFlowRate(3000.0, "Sm3/day");
      water.setFlowRate(5000.0, "Sm3/day");
      reservoir.runTransient(30.4375 * DAY);
    }
    assertEquals(3000.0 * 24 * 30.4375, reservoir.getOilProductionTotal("Sm3"), 1.0);
    assertTrue(initialCut < 0.01);
    double waterCut = reservoir.getOilProducer(0).getWaterCut();
    assertTrue(waterCut > 0.3 && waterCut < 1.0, "water cut " + waterCut);
    assertTrue(reservoir.getOilProducer(0).getGOR() > 0.0);
  }

  /**
   * Gets component amounts.
   *
   * @param fluid the fluid
   * @return total moles of each component
   */
  private static double[] moles(SystemInterface fluid) {
    double[] result = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < result.length; i++) {
      result[i] = fluid.getComponent(i).getNumberOfmoles();
    }
    return result;
  }
}
