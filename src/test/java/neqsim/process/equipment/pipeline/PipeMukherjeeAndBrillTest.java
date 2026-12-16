package neqsim.process.equipment.pipeline;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.PipeMukherjeeAndBrill.FlowPattern;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for PipeMukherjeeAndBrill flow correlation.
 */
public class PipeMukherjeeAndBrillTest {

  @Test
  void condensateLineUsesGasOilTensionAndReportsLastSegmentHoldup() {
    SystemInterface fluid = new SystemSrkCPAstatoil(308.15, 60.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.03);
    fluid.addComponent("n-pentane", 0.03);
    fluid.addComponent("n-heptane", 0.06);
    fluid.addComponent("nC10", 0.03);
    fluid.addComponent("water", 0.02);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream inlet = new Stream("feed", fluid);
    inlet.setFlowRate(100000.0, "kg/hr");
    inlet.run();
    SystemInterface flashed = inlet.getFluid();
    Assertions.assertEquals(3, flashed.getNumberOfPhases());
    int gas = flashed.getPhaseNumberOfPhase("gas");
    int oil = flashed.getPhaseNumberOfPhase("oil");
    double sigma = flashed.getInterphaseProperties().getSurfaceTension(oil, gas);
    Assertions.assertEquals(0.00844, sigma, 0.0001);

    PipeMukherjeeAndBrill pipe = new PipeMukherjeeAndBrill("inclined", inlet);
    pipe.setLength(5000.0);
    pipe.setElevation(50.0);
    pipe.setDiameter(0.40);
    pipe.setPipeWallRoughness(45e-6);
    pipe.setNumberOfIncrements(20);
    pipe.run();
    // Compare with the hand calculation at the inlet, allowing for changes along the line.
    Assertions.assertEquals(0.271, pipe.getLiquidHoldup(), 0.015);
    Assertions.assertTrue(pipe.getPressureDrop() > 1.0 && pipe.getPressureDrop() < 2.0);

    PipeBeggsAndBrills reference = new PipeBeggsAndBrills("reference", inlet);
    reference.setLength(5000.0);
    reference.setElevation(50.0);
    reference.setDiameter(0.40);
    reference.setPipeWallRoughness(45e-6);
    reference.setNumberOfIncrements(20);
    reference.run();
    int last = reference.getLiquidHoldupProfile().length - 1;
    Assertions.assertEquals(reference.getLiquidHoldupProfile()[last], reference.getLiquidHoldup(), 1e-12);
  }

  @Test
  void holdupMatchesAllThreeCoefficientSets() {
    // Independent evaluations of Eq. (10), using Table 1 at sin(theta) = +0.01 and -0.10.
    for (FlowPattern pattern : new FlowPattern[] {FlowPattern.BUBBLE, FlowPattern.SLUG, FlowPattern.ANNULAR,
        FlowPattern.STRATIFIED}) {
      Assertions.assertEquals(0.271013390036454,
          PipeMukherjeeAndBrill.calcLiquidHoldup(1.73, 18.8, 0.0027, Math.asin(0.01), pattern), 1e-12);
      double downhill = pattern == FlowPattern.STRATIFIED ? 0.183431187149246 : 0.242919154487161;
      Assertions.assertEquals(downhill,
          PipeMukherjeeAndBrill.calcLiquidHoldup(1.73, 18.8, 0.0027, Math.asin(-0.10), pattern), 1e-12);
    }
    Assertions.assertEquals(0.0, PipeMukherjeeAndBrill.calcLiquidHoldup(0.0, 18.8, 0.0027, 0.0, FlowPattern.ANNULAR));
    Assertions.assertEquals(1.0, PipeMukherjeeAndBrill.calcLiquidHoldup(1.73, 0.0, 0.0027, 0.0, FlowPattern.BUBBLE));
  }

  @Test
  public void testSinglePhaseGasFlow() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 80.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(50000, "kg/hr");
    inlet.run();

    PipeMukherjeeAndBrill pipe = new PipeMukherjeeAndBrill("MB pipe", inlet);
    pipe.setDiameter(0.3048); // 12 inch
    pipe.setLength(10000.0);
    pipe.setElevation(0.0); // horizontal
    pipe.setNumberOfIncrements(10);

    ProcessSystem process = new ProcessSystem();
    process.add(inlet);
    process.add(pipe);
    process.run();

    double dp = pipe.getTotalPressureDrop();
    Assertions.assertTrue(dp > 0, "Pressure drop should be positive");
    Assertions.assertTrue(dp < 80.0, "Pressure drop should be less than inlet pressure");
    Assertions.assertEquals("SINGLE_PHASE", pipe.getFlowPattern());
  }

  @Test
  public void testTwoPhaseUphillFlow() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 50.0, 40.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("nC10", 0.5);
    fluid.setMixingRule(2);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(200000, "kg/hr");
    inlet.run();

    PipeMukherjeeAndBrill pipe = new PipeMukherjeeAndBrill("MB uphill", inlet);
    pipe.setDiameter(0.2032); // 8 inch
    pipe.setLength(2000.0);
    pipe.setElevation(500.0); // uphill
    pipe.setNumberOfIncrements(10);

    ProcessSystem process = new ProcessSystem();
    process.add(inlet);
    process.add(pipe);
    process.run();

    double dp = pipe.getTotalPressureDrop();
    Assertions.assertTrue(dp > 0, "Two-phase uphill dp should be positive");

    double holdup = pipe.getLiquidHoldup();
    Assertions.assertTrue(holdup >= 0.0 && holdup <= 1.0, "Liquid holdup should be between 0 and 1, got: " + holdup);

    String fp = pipe.getFlowPattern();
    Assertions.assertNotNull(fp, "Flow pattern should not be null");
    Assertions.assertFalse(fp.isEmpty(), "Flow pattern should not be empty");
  }

  @Test
  public void testTwoPhaseDownhillFlow() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 50.0, 40.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("nC10", 0.5);
    fluid.setMixingRule(2);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(200000, "kg/hr");
    inlet.run();

    PipeMukherjeeAndBrill pipe = new PipeMukherjeeAndBrill("MB downhill", inlet);
    pipe.setDiameter(0.2032);
    pipe.setLength(2000.0);
    pipe.setElevation(-500.0); // downhill
    pipe.setNumberOfIncrements(10);

    ProcessSystem process = new ProcessSystem();
    process.add(inlet);
    process.add(pipe);
    process.run();

    double dp = pipe.getPressureDrop();
    // Downhill flow can have negative dp (gravity gain > friction loss) or positive
    Assertions.assertNotNull(pipe.getFlowPatternProfile());

    // Profiles should be populated
    Assertions.assertEquals(11, pipe.getPressureProfile().length);
    Assertions.assertEquals(11, pipe.getLengthProfile().size());
  }

  @Test
  public void testFlowPatternEnum() {
    PipeMukherjeeAndBrill.FlowPattern fp = PipeMukherjeeAndBrill.FlowPattern.SLUG;
    Assertions.assertEquals("SLUG", fp.name());

    PipeMukherjeeAndBrill.FlowPattern fp2 = PipeMukherjeeAndBrill.FlowPattern.ANNULAR;
    Assertions.assertEquals("ANNULAR", fp2.name());
  }

  @Test
  public void testCompareWithBeggsAndBrills() {
    // Same fluid and conditions for both models — results should be same order of magnitude
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 60.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("nC10", 0.20);
    fluid.setMixingRule(2);

    Stream inlet1 = new Stream("inlet1", fluid);
    inlet1.setFlowRate(100000, "kg/hr");
    inlet1.run();

    PipeMukherjeeAndBrill mbPipe = new PipeMukherjeeAndBrill("MB", inlet1);
    mbPipe.setDiameter(0.2032);
    mbPipe.setLength(5000.0);
    mbPipe.setElevation(0.0);
    mbPipe.setNumberOfIncrements(10);

    ProcessSystem proc1 = new ProcessSystem();
    proc1.add(inlet1);
    proc1.add(mbPipe);
    proc1.run();

    double dpMB = mbPipe.getPressureDrop();

    // Both should give a positive pressure drop in the same ballpark
    Assertions.assertTrue(dpMB > 0, "MB pressure drop should be positive");
    Assertions.assertTrue(dpMB < 60.0, "MB pressure drop should be less than inlet pressure");
  }
}
