package neqsim.process.measurementdevice.simpleflowregime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;

public class SevereSlugTest {
  private static SystemInterface threePhaseFluid() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos((273.15 + 15.0), 10);
    fluid.addComponent("methane", 0.00015, "MSm^3/day");
    fluid.addComponent("n-heptane", 0.0015, "MSm^3/day");
    fluid.addComponent("propane", 0.00015, "MSm^3/day");
    fluid.addComponent("water", 0.00015, "MSm^3/day");
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    return fluid;
  }

  private static Pipe labPipe() {
    return new Pipe("lab", 0.05, 167.0, 7.7, 2.0);
  }

  private static FluidSevereSlug airWater() {
    return new FluidSevereSlug(1000.0, 0.001, 0.029);
  }

  private static SevereSlugAnalyser heptaneLab(double methaneRate) {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(288.15, 10.0);
    fluid.addComponent("methane", methaneRate, "MSm^3/day");
    fluid.addComponent("n-heptane", 0.0055, "MSm^3/day");
    fluid.setMixingRule(2);
    fluid.init(0);
    return new SevereSlugAnalyser("lab", new Stream("feed", fluid), 0.05, 167.0, 7.7, 2.0, 1.0e5, 20.0, 200.0, 20000);
  }

  @Test
  void streamBasedVelocityOverridesReachBothPublicEvaluations() {
    SevereSlugAnalyser analyser = heptaneLab(0.015);
    assertThrows(IllegalStateException.class, analyser::getFlowPattern);
    assertEquals("Stratified Flow", analyser.getPredictedFlowRegime());
    assertEquals(8.6417, analyser.getSuperficialGasVelocity(), 0.01);
    analyser.setSuperficialLiquidVelocity(0.2);
    analyser.setSuperficialGasVelocity(0.1);
    assertEquals("Severe Slug", analyser.getPredictedFlowRegime());
    assertEquals(0.2, analyser.getSuperficialLiquidVelocity(), 0.0);
    assertEquals(0.1, analyser.getSuperficialGasVelocity(), 0.0);
    assertEquals(1.0e6, analyser.getGasReferencePressure(), 0.0);
    double slugValue = analyser.getSlugValue();
    assertTrue(slugValue > 0.1);
    assertEquals(slugValue, analyser.getMeasuredValue(), 1.0e-12);
    assertEquals(0.1, analyser.getSuperficialGasVelocity(), 0.0);
    assertEquals("Severe Slug", analyser.getFlowPattern());

    analyser.clearSuperficialVelocityOverrides();
    assertEquals("Stratified Flow", analyser.getPredictedFlowRegime());
    assertEquals(8.6417, analyser.getSuperficialGasVelocity(), 0.01);
  }

  @Test
  void independentOverridesRetainReferencePressureAndDefaultsFollowLiveStream() {
    SevereSlugAnalyser analyser = heptaneLab(0.015);
    double autoLiquid = analyser.getSuperficialLiquidVelocity();
    analyser.setSuperficialGasVelocity(0.4);
    analyser.setGasReferencePressure(2.5e5);
    analyser.streamS.setFlowRate(analyser.streamS.getFlowRate("kg/hr") * 2.0, "kg/hr");
    analyser.getMeasuredValue();
    assertEquals(2.0 * autoLiquid, analyser.getSuperficialLiquidVelocity(), 1.0e-6);
    assertEquals(0.4, analyser.getSuperficialGasVelocity(), 0.0);
    assertEquals(2.5e5, analyser.getGasReferencePressure(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> analyser.setSuperficialGasVelocity(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> analyser.setSuperficialLiquidVelocity(-0.1));
    assertEquals(0.4, analyser.getSuperficialGasVelocity(), 0.0);
    analyser.clearSuperficialVelocityOverrides();
    analyser.setSuperficialLiquidVelocity(0.2);
    analyser.getPredictedFlowRegime();
    assertEquals(0.2, analyser.getSuperficialLiquidVelocity(), 0.0);
    assertEquals(17.2834, analyser.getSuperficialGasVelocity(), 0.02);
    assertEquals(1.0e6, analyser.getGasReferencePressure(), 0.0);
  }

  @Test
  void labCaseStillCyclesAndSinglePhaseClearsOldResults() {
    SevereSlugAnalyser analyser = heptaneLab(0.0005);
    assertEquals("Severe Slug", analyser.getPredictedFlowRegime());
    assertEquals(0.4476, analyser.getPressureAmplitude(), 0.01);
    double ceiling = analyser.fluidSevereS.getLiqDensity() * ThermodynamicConstantsInterface.gravity * 7.7 / 1.0e5;
    assertTrue(analyser.getPressureAmplitude() < ceiling);
    SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(288.15, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    analyser.streamS.setThermoSystem(gas);
    assertEquals(0.0, analyser.getMeasuredValue(), 0.0);
    assertEquals("Single Phase", analyser.getFlowPattern());
    assertEquals("Single Phase", analyser.getPredictedFlowRegime());
    assertEquals(0.0, analyser.getPressureAmplitude(), 0.0);
    assertEquals(0.0, analyser.getMeanPressure(), 0.0);
    assertEquals(0, analyser.getPressureTrend().length);
    assertEquals(0, analyser.getTimeTrend().length);
  }

  @Test
  void testCheckFlowRegime1() {
    Stream inputStream = new Stream("test stream", threePhaseFluid());
    // Stream at 10 bara delivering to a riser outlet at 1 bara
    SevereSlugAnalyser analyser = new SevereSlugAnalyser("tmp", inputStream, 0.05, 167, 7.7, 0.1, 1.0e5, 15.0, 500.0,
        50000);
    assertEquals("Severe Slug", analyser.getPredictedFlowRegime());
    assertEquals(0.175, analyser.getMeasuredValue(), 0.02);
    // The pressure swing is a large part of, but cannot exceed, the liquid head of the full riser
    double riserHeadBar = analyser.fluidSevereS.getLiqDensity() * ThermodynamicConstantsInterface.gravity * 7.7 / 1.0e5;
    assertTrue(analyser.getPressureAmplitude() > 0.5 * riserHeadBar);
    assertTrue(analyser.getPressureAmplitude() < 1.05 * riserHeadBar);
  }

  @Test
  void higherOutletPressureStabilisesTheRiser() {
    Stream inputStream = new Stream("test stream", threePhaseFluid());
    // Default constructor uses the stream pressure (10 bara) as riser outlet pressure
    SevereSlugAnalyser highPressure = new SevereSlugAnalyser("tmp", inputStream, 0.05, 167, 7.7, 0.1);
    assertEquals(10.0e5, highPressure.getOutletPressure(), 1.0);
    assertEquals(10.0e5, highPressure.getGasReferencePressure(), 1.0);
    assertEquals("Stratified Flow", highPressure.getPredictedFlowRegime());
    assertTrue(highPressure.getMeasuredValue() < 0.01);
    assertTrue(highPressure.getMeanPressure() > 10.0);
  }

  @Test
  void lumpsOilAndWaterByVolumeAndUsesSpecificGasConstant() {
    SystemInterface fluid = threePhaseFluid();
    FluidSevereSlug lumped = new FluidSevereSlug(fluid);

    double oilDensity = fluid.getPhase("oil").getDensity("kg/m3");
    double waterDensity = fluid.getPhase("aqueous").getDensity("kg/m3");
    double oilVolume = fluid.getPhase("oil").getFlowRate("m3/sec");
    double waterVolume = fluid.getPhase("aqueous").getFlowRate("m3/sec");
    double expectedDensity = (oilVolume * oilDensity + waterVolume * waterDensity) / (oilVolume + waterVolume);

    assertEquals(expectedDensity, lumped.getLiqDensity(), 1.0e-9);
    assertTrue(lumped.getLiqDensity() >= oilDensity && lumped.getLiqDensity() <= waterDensity);
    assertEquals(waterVolume / (oilVolume + waterVolume), lumped.getWaterVolumeFraction(), 1.0e-12);
    assertEquals(ThermodynamicConstantsInterface.R / fluid.getPhase("gas").getMolarMass(), lumped.getGasConstant(),
        1.0e-9);
  }

  @Test
  void explicitFluidGasConstantFollowsMolarMass() {
    FluidSevereSlug air = airWater();
    assertEquals(286.7, air.getGasConstant(), 0.1);
    air.setMolecularWeight(0.016);
    assertEquals(519.7, air.getGasConstant(), 0.1);
    assertThrows(IllegalArgumentException.class, () -> new FluidSevereSlug(-1.0, 0.001, 0.029));
  }

  @Test
  void lowRatesSlugAndHighGasRateIsStable() {
    SevereSlugAnalyser lowRate = new SevereSlugAnalyser("low", 0.1, 0.5, 1.0e5, 20.0, 500.0, 20000);
    assertEquals("Severe Slug", lowRate.getPredictedFlowRegime(airWater(), labPipe(), lowRate));
    assertTrue(lowRate.getSlugValue() > 0.1);

    SevereSlugAnalyser highGas = new SevereSlugAnalyser("high", 0.1, 5.0, 1.0e5, 20.0, 500.0, 20000);
    String regime = highGas.getPredictedFlowRegime(airWater(), labPipe(), highGas);
    assertFalse(regime.startsWith("Severe Slug"));
    assertEquals(0.0, highGas.getSlugValue(), 1.0e-6);
    assertEquals(0.0, highGas.getPressureAmplitude(), 1.0e-6);
  }

  @Test
  void trappedGasInventoryIsConservedThroughBendReopening() {
    Pipe pipe = labPipe();
    FluidSevereSlug fluid = airWater();
    // One output per integration step so the step that first reopens the bend is observable.
    SevereSlugAnalyser analyser = new SevereSlugAnalyser("inventory", 0.1, 0.5, 1.0e5, 20.0, 250.0, 250000);
    double gasFraction = 1.0 - analyser.stratifiedHoldUp(fluid, pipe, analyser);
    analyser.runSevereSlug(fluid, pipe, analyser);

    boolean blocked = false;
    boolean reopened = false;
    for (int i = 1; i < analyser.resLiqHeight.length; i++) {
      double oldLevel = analyser.resLiqHeight[i - 1];
      double newLevel = analyser.resLiqHeight[i];
      double dt = analyser.resTime[i] - analyser.resTime[i - 1];
      double oldPressure = analyser.resPres[i - 1] * 1.0e5;
      double oldPV = oldPressure * gasFraction * (pipe.getLeftLength() + oldLevel);
      double newPV = analyser.resPres[i] * 1.0e5 * gasFraction * (pipe.getLeftLength() + newLevel);
      // Independently recover the liquid volume that crossed the bend from the change in
      // flowline liquid inventory. The rest of the mixture volume crossing the bend is gas.
      double liquidToRiser = dt * analyser.getSuperficialLiquidVelocity() + gasFraction * (newLevel - oldLevel);
      double gasToRiser = dt * analyser.resMixVelocity[i] - liquidToRiser;
      double feed = dt * analyser.getGasReferencePressure() * analyser.getSuperficialGasVelocity();
      assertEquals(feed - oldPressure * gasToRiser, newPV - oldPV, 1.0e-6);
      if (oldLevel == 0.0 && newLevel < 0.0) {
        assertEquals(0.0, gasToRiser, 1.0e-12);
        blocked = true;
      }
      if (oldLevel < 0.0 && newLevel == 0.0) {
        assertTrue(gasToRiser > 0.0);
        reopened = true;
      }
    }
    assertTrue(blocked && reopened, "Expected both closing and partial-step reopening of the bend");
  }

  @Test
  void simulationTimeIsHonouredAndResultIsResolutionIndependent() {
    SevereSlugAnalyser fine = new SevereSlugAnalyser("fine", 0.1, 0.5, 1.0e5, 20.0, 500.0, 20000);
    fine.checkFlowRegime(airWater(), labPipe(), fine);
    double[] time = fine.getTimeTrend();
    assertEquals(20000, time.length);
    assertEquals(500.0, time[time.length - 1], 1.0e-9);
    assertEquals(20000, fine.getPressureTrend().length);

    SevereSlugAnalyser coarse = new SevereSlugAnalyser("coarse", 0.1, 0.5, 1.0e5, 20.0, 500.0, 5000);
    coarse.checkFlowRegime(airWater(), labPipe(), coarse);
    assertEquals(fine.getSlugValue(), coarse.getSlugValue(), 0.02 * fine.getSlugValue());
  }

  @Test
  void repeatedRunsAreReproducible() {
    SevereSlugAnalyser analyser = new SevereSlugAnalyser("repeat", 0.3, 0.3, 1.0e5, 20.0, 300.0, 6000);
    analyser.checkFlowRegime(airWater(), labPipe(), analyser);
    double first = analyser.getSlugValue();
    analyser.checkFlowRegime(airWater(), labPipe(), analyser);
    assertEquals(first, analyser.getSlugValue(), 0.0);
    assertFalse(Double.isNaN(first));
  }

  @Test
  void stratifiedHoldUpIsBoundedMonotonicAndInputsAreValidated() {
    Pipe pipe = labPipe();
    FluidSevereSlug fluid = airWater();
    double previous = 0.0;
    for (double usl : new double[] {0.01, 0.05, 0.1, 0.5, 1.0}) {
      SevereSlugAnalyser analyser = new SevereSlugAnalyser("holdup", usl, 0.5);
      double holdUp = analyser.stratifiedHoldUp(fluid, pipe, analyser);
      assertTrue(holdUp > previous && holdUp < 1.0, "holdup at usl=" + usl + " was " + holdUp);
      previous = holdUp;
    }
    SevereSlugAnalyser noLiquid = new SevereSlugAnalyser("dry", 0.0, 0.5);
    assertEquals(0.0, noLiquid.stratifiedHoldUp(fluid, pipe, noLiquid), 0.0);

    assertThrows(IllegalArgumentException.class, () -> new Pipe("bad", -0.05, 167.0, 7.7, 2.0));
    assertThrows(IllegalArgumentException.class, () -> new SevereSlugAnalyser("bad", 1.0e5, 20.0, -1.0, 100));

    Stream inputStream = new Stream("test stream", threePhaseFluid());
    SevereSlugAnalyser upward = new SevereSlugAnalyser("up", inputStream, 0.05, 167, 7.7, -1.0);
    assertTrue(upward.getPredictedFlowRegime().startsWith("Regime cannot be detected"));
    assertEquals(0.0, upward.getMeasuredValue(), 0.0);
  }
}
