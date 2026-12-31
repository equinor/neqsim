package neqsim.process.equipment.flare;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.flare.dto.FlareDispersionSurrogateDTO;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Test of the Flare unit operation. */
public class FlareTest {
  ProcessSystem processOps;
  Flare flare;

  @BeforeEach
  public void setUp() {
    SystemSrkEos testSystem = new SystemSrkEos(298.15, 1.0);
    testSystem.addComponent("methane", 1.0);
    Stream gasStream = new Stream("gas stream", testSystem);
    gasStream.setFlowRate(1.0, "MSm3/day");

    processOps = new ProcessSystem();
    flare = new Flare("flare", gasStream);
    processOps.add(gasStream);
    processOps.add(flare);
    processOps.run();
  }

  /** Verify molar heating values, mixture composition and linear flow scaling without a volume conversion. */
  @Test
  public void molarHeatReleaseIsIndependentOfMeteringVolume() {
    for (double methaneFraction : new double[] {1.0, 0.8}) {
      SystemSrkEos fluid = new SystemSrkEos(298.15, 2.0);
      fluid.addComponent("methane", methaneFraction);
      fluid.addComponent("ethane", 1.0 - methaneFraction);
      fluid.setMixingRule("classic");
      Stream fuel = new Stream("fuel", fluid);
      // ISO 6976:1995 60 F combustion table, kJ/mol converted to J/mol.
      double molarLCV = 1000.0 * (methaneFraction * 802.69 + (1.0 - methaneFraction) * 1428.83);
      for (double flow : new double[] {1.0, 3.0}) {
        fuel.setFlowRate(flow, "mole/sec");
        fuel.run();
        Flare burner = new Flare("burner", fuel);
        burner.run();
        assertEquals(molarLCV * flow, burner.getHeatDuty(), 1.0e-5);
        assertEquals(fuel.LCV(), burner.getLCV(), 1.0e-6);
        burner.updateCumulative(2.0);
        assertEquals(molarLCV * flow * 2.0e-9, burner.getCumulativeHeatReleased("GJ"), 1.0e-12);
      }
    }
  }

  /** An idle flare releases no heat, even if its feed has no positive component amount. */
  @Test
  public void zeroFlowHasZeroHeatDuty() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.0);
    fluid.addComponent("methane", 1.0);
    Stream feed = new Stream("idle", fluid);
    feed.setFlowRate(0.0, "mole/sec");
    assertEquals(0.0, feed.getFlowRate("mole/sec"), 0.0);
    assertEquals(0.0, Flare.calculateAvailableHeatDuty(feed), 0.0);
  }

  private static Stream leanGas(double pressure) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, pressure);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.04);
    fluid.addComponent("nitrogen", 0.03);
    fluid.setMixingRule("classic");
    Stream gas = new Stream("relief", fluid);
    gas.setFlowRate(50000.0, "kg/hr");
    gas.run();
    return gas;
  }

  @Test
  void dispersionUsesTipDensityInsteadOfHeaderDensity() {
    Stream ambient = leanGas(1.01325);
    double density = ambient.getThermoSystem().getDensity("kg/m3");
    double mass = ambient.getFlowRate("kg/sec");
    double area = Math.PI * 0.6 * 0.6 / 4.0;
    double expected = mass / (density * area);
    assertEquals(64.3, expected, 0.03);
    for (double pressure : new double[] {1.01325, 2.0, 5.0, 10.0, 20.0, 50.0}) {
      Stream gas = leanGas(pressure);
      Flare burner = new Flare("flare", gas);
      burner.setTipDiameter(0.6);
      burner.run();
      double inletDensity = gas.getThermoSystem().getDensity("kg/m3");
      FlareDispersionSurrogateDTO dispersion = burner.getDispersionSurrogate();
      assertEquals(expected, dispersion.getExitVelocityMs(), 1.0e-6, "header bara " + pressure);
      assertEquals(density * expected * expected, dispersion.getMomentumFlux(), 1.0e-4);
      assertEquals(1.01325, dispersion.getTipExitPressureBar(), 1.0e-10);
      assertEquals(density, dispersion.getTipExitDensityKgM3(), 1.0e-8);
      assertEquals(expected / ambient.getThermoSystem().getPhase("gas").getSoundSpeed(), dispersion.getTipMachNumber(),
          1.0e-5);
      assertTrue(dispersion.getGasOnlyAtTip());
      assertEquals(pressure, gas.getPressure("bara"), 1.0e-10);
      assertEquals(inletDensity, gas.getThermoSystem().getDensity("kg/m3"), 1.0e-10);
      assertEquals(298.15, gas.getTemperature("K"), 1.0e-10);
    }
  }

  @Test
  void rejectsInvalidTipGeometry() {
    for (double bad : new double[] {0.0, -0.6, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> flare.setTipDiameter(bad));
    }
  }

  @Test
  void sonicTipAndScenarioMassFlowUseSharedFlareStackPhysics() {
    Stream gas = leanGas(1.01325);
    Flare burner = new Flare("flare", gas);
    burner.setTipDiameter(0.1);
    FlareDispersionSurrogateDTO tip = burner.getDispersionSurrogate();
    assertEquals(1.0, tip.getTipMachNumber(), 1.0e-7);
    assertTrue(tip.getTipExitPressureBar() > 1.01325);
    assertFalse(tip.getInletPressureAtLeastTipPressure());
    FlareStack stack = new FlareStack("stack");
    stack.setReliefInlet(gas);
    stack.setTipDiameter(0.1);
    stack.run();
    assertEquals(stack.getTipExitPressureBar(), tip.getTipExitPressureBar(), 1.0e-8);
    assertEquals(stack.getTipExitVelocity(), tip.getExitVelocityMs(), 1.0e-8);
    assertEquals(tip.getTipExitDensityKgM3() * tip.getExitVelocityMs() * tip.getExitVelocityMs(), tip.getMomentumFlux(),
        1.0e-6);
    burner.setTipDiameter(0.6);
    FlareDispersionSurrogateDTO normal = burner.getDispersionSurrogate();
    FlareDispersionSurrogateDTO half = burner.getDispersionSurrogate(gas.getFlowRate("kg/sec") / 2.0,
        gas.getFlowRate("mole/sec") / 2.0);
    assertEquals(normal.getExitVelocityMs() / 2.0, half.getExitVelocityMs(), 1.0e-8);
    assertEquals(normal.getMomentumFlux() / 4.0, half.getMomentumFlux(), 1.0e-8);
  }

  @Test
  void absentTipStateIsNotInvented() {
    Flare unconnected = new Flare("unconnected");
    FlareDispersionSurrogateDTO noFlow = unconnected.getDispersionSurrogate();
    assertEquals(0.0, noFlow.getExitVelocityMs(), 0.0);
    assertEquals(0.0, noFlow.getMomentumFlux(), 0.0);
    assertNull(noFlow.getTipExitPressureBar());
    assertNull(noFlow.getTipMachNumber());
    assertThrows(IllegalStateException.class, () -> unconnected.getDispersionSurrogate(1.0, 1.0));
  }

  @Test
  public void testFlareCalculations() {
    assertTrue(flare.getHeatDuty() > 0.0);
    assertTrue(flare.getCO2Emission() > 0.0);
  }
}
