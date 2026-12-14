package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.StreamSaturatorUtil;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the glycol-phase identity diagnostics of {@link SimpleTEGAbsorber}: at a high gas to glycol ratio with a rich
 * gas the two-phase absorber flash lumps condensed hydrocarbon with the glycol, which must be reported.
 */
class SimpleTEGAbsorberPhaseDiagnosticsTest extends NeqSimTest {
  private static SimpleTEGAbsorber runCase(double gasMSm3PerDay) {
    SystemInterface gas = new SystemSrkCPAstatoil(273.15 + 24.0, 59.3);
    gas.addComponent("nitrogen", 0.008);
    gas.addComponent("CO2", 0.016);
    gas.addComponent("methane", 0.844);
    gas.addComponent("ethane", 0.078);
    gas.addComponent("propane", 0.030);
    gas.addComponent("i-butane", 0.004);
    gas.addComponent("n-butane", 0.008);
    gas.addComponent("i-pentane", 0.002);
    gas.addComponent("n-pentane", 0.003);
    gas.addComponent("n-hexane", 0.0025);
    gas.addComponent("n-octane", 0.0034);
    gas.addComponent("m-Xylene", 0.0019);
    gas.addComponent("water", 0.0);
    gas.addComponent("TEG", 0.0);
    gas.setMixingRule(10);
    gas.setMultiPhaseCheck(false);

    Stream dry = new Stream("dry gas", gas);
    dry.setFlowRate(gasMSm3PerDay, "MSm3/day");
    dry.setTemperature(24.0, "C");
    dry.setPressure(59.3, "bara");
    dry.run();
    StreamSaturatorUtil saturator = new StreamSaturatorUtil("saturator", dry);
    saturator.run();
    Stream wet = new Stream("wet gas", saturator.getOutletStream());
    wet.run();

    SystemInterface lean = gas.clone();
    double[] z = new double[lean.getNumberOfComponents()];
    double nTeg = 0.999 / 150.17;
    double nWater = 0.001 / 18.015;
    z[z.length - 1] = nTeg / (nTeg + nWater);
    z[z.length - 2] = nWater / (nTeg + nWater);
    lean.setMolarComposition(z);
    Stream leanTeg = new Stream("lean TEG", lean);
    leanTeg.setFlowRate(11.7 * 1114.0, "kg/hr");
    leanTeg.setTemperature(29.0, "C");
    leanTeg.setPressure(59.3, "bara");
    leanTeg.run();

    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("contactor");
    absorber.addGasInStream(wet);
    absorber.addSolventInStream(leanTeg);
    absorber.setNumberOfStages(4);
    absorber.setStageEfficiency(0.65);
    absorber.setInternalDiameter(3.1);
    absorber.run();
    return absorber;
  }

  @Test
  void normalLoadKeepsGlycolRichLiquidAndPositiveAbsorptionFactor() {
    SimpleTEGAbsorber absorber = runCase(14.4); // 600 kSm3/h
    assertTrue(absorber.isEquilibriumLiquidGlycolRich(), "liquid should be glycol-rich at normal load");
    assertTrue(absorber.getEquilibriumLiquidTEGWeightFraction() > 0.5);
    assertTrue(absorber.getAbsorptionFactor() > 1.0, "absorption factor should exceed 1 at normal load");
  }

  @Test
  void highGasToGlycolRatioSeparatesHydrocarbonLiquidFromGlycol() {
    SimpleTEGAbsorber absorber = runCase(21.6); // 900 kSm3/h with the same glycol rate
    // The three-phase contactor flash keeps condensed hydrocarbon out of the glycol phase used for the K-value.
    assertTrue(absorber.hasHydrocarbonLiquid(), "the condensed hydrocarbon must be reported as a separate liquid");
    assertTrue(absorber.isEquilibriumLiquidGlycolRich(),
        "glycol phase must stay glycol-rich; TEG wt frac = " + absorber.getEquilibriumLiquidTEGWeightFraction());
  }

  /** A valid two-phase contactor can have equal gas and liquid capacities. */
  @Test
  void kremserLimitIsContinuousAtOne() {
    for (double factor : new double[] {Math.nextDown(1.0), 1.0, Math.nextUp(1.0)}) {
      assertEquals(2.5 / 3.5, SimpleTEGAbsorber.kremserEfficiency(factor, 2.5), 1.0e-14);
    }
    assertEquals(0.0, SimpleTEGAbsorber.kremserEfficiency(0.0, 2.5), 0.0);
    assertEquals(1.0, SimpleTEGAbsorber.kremserEfficiency(100.0, 200.0), 1.0e-14);
  }

  /** Check both the mole-based notebook recipe and the separate 99 wt% design basis. */
  @Test
  void denseCarbonDioxideRetainsSolventAndWaterBalance() {
    double previous = Double.POSITIVE_INFINITY;
    for (double rate : new double[] {8000.0, 9000.0, 15000.0, 30000.0}) {
      double water = dryWaterFraction(rate, false);
      assertTrue(water > 0 && water < previous);
      previous = water;
    }
    double massBasis = dryWaterFraction(15000.0, true);
    assertTrue(massBasis > dryWaterFraction(15000.0, false));
    assertTrue(massBasis > dryWaterFraction(30000.0, true));
  }

  /**
   * Run the dense gas through the process API and account for all four components on both outlets.
   *
   * @param rate lean solution flow in kg/h
   * @param weightBasis whether 99 percent is a mass fraction
   * @return dry gas water mole fraction
   */
  private static double dryWaterFraction(double rate, boolean weightBasis) {
    SystemInterface gas = new SystemSrkCPAstatoil(303.15, 110.0);
    gas.addComponent("CO2", 98.5);
    gas.addComponent("nitrogen", 1.0);
    gas.addComponent("water", 5.0);
    gas.addComponent("TEG", 1.0e-12);
    gas.setMixingRule(10);
    gas.setMultiPhaseCheck(true);
    new ThermodynamicOperations(gas).TPflash();
    Stream wet = new Stream("saturated CO2", gas.phaseToSystem("gas"));
    wet.setFlowRate(500000.0, "kg/hr");

    SystemInterface solvent = new SystemSrkCPAstatoil(303.15, 110.0);
    solvent.addComponent("CO2", 1.0e-12);
    solvent.addComponent("nitrogen", 1.0e-12);
    solvent.addComponent("water", weightBasis ? 1.0 / gas.getComponent("water").getMolarMass() : 1.0);
    solvent.addComponent("TEG", weightBasis ? 99.0 / gas.getComponent("TEG").getMolarMass() : 99.0);
    solvent.setMixingRule(10);
    solvent.setMultiPhaseCheck(true);
    Stream lean = new Stream("lean", solvent);
    lean.setFlowRate(rate, "kg/hr");
    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("contactor");
    absorber.addGasInStream(wet);
    absorber.addSolventInStream(lean);
    absorber.setNumberOfStages(5);
    absorber.setStageEfficiency(0.5);
    absorber.setInternalDiameter(3.0);
    ProcessSystem process = new ProcessSystem();
    process.add(wet);
    process.add(lean);
    process.add(absorber);
    process.run();
    assertTrue(absorber.isEquilibriumLiquidGlycolRich());
    assertTrue(absorber.getAbsorptionFactor() > 1.0);
    SystemInterface dry = absorber.getGasOutStream().getFluid();
    SystemInterface rich = absorber.getSolventOutStream().getFluid();
    for (String name : new String[] {"CO2", "nitrogen", "water", "TEG"}) {
      double inlet = wet.getFluid().getComponent(name).getNumberOfmoles()
          + lean.getFluid().getComponent(name).getNumberOfmoles();
      double outlet = dry.getComponent(name).getNumberOfmoles() + rich.getComponent(name).getNumberOfmoles();
      assertEquals(inlet, outlet, 1.0e-8 * inlet, name);
    }
    return dry.getComponent("water").getz();
  }
}
