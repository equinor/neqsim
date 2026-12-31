package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests for {@link NorsokM506ElectrolyteBridge}, verifying that a rigorous electrolyte in-situ pH is coupled into the
 * NORSOK M-506 CO2 corrosion model.
 *
 * @author ESOL
 * @version 1.0
 */
public class NorsokM506ElectrolyteBridgeTest {

  /**
   * Builds a CO2 / water / methane / NaCl electrolyte fluid at the given conditions.
   *
   * @param temperatureC temperature in degrees Celsius
   * @param pressureBara total pressure in bara
   * @return a configured (but not yet flashed) electrolyte fluid
   */
  private SystemInterface buildBrine(double temperatureC, double pressureBara) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperatureC + 273.15, pressureBara);
    // Mirrors the proven CO2CorrosionAnalyzer brine case (small ion fractions avoid numerical issues).
    fluid.addComponent("CO2", 0.10);
    fluid.addComponent("water", 0.88);
    fluid.addComponent("Na+", 0.01);
    fluid.addComponent("Cl-", 0.01);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Verifies that the bridge extracts a free aqueous phase, uses the rigorous in-situ pH, and produces a physically
   * plausible NORSOK M-506 corrosion rate.
   */
  @Test
  void bridgeUsesRigorousPHAndProducesRate() {
    SystemInterface fluid = buildBrine(60.0, 50.0);

    NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
    bridge.setFlowVelocityMs(3.0);
    bridge.setPipeDiameterM(0.254);
    bridge.run();

    assertTrue(bridge.isFreeWaterPresent(), "a free water phase should be present");
    assertTrue(bridge.isPHFromElectrolyteModel(), "the rigorous electrolyte pH should be used");
    assertFalse(bridge.isElectrolytePhaseSuspect(), "a clean brine phase should pass the plausibility checks");

    double pH = bridge.getInSituPH();
    assertTrue(pH > 2.0 && pH < 7.0, "in-situ pH should be in a plausible CO2-brine band, was " + pH);

    NorsokM506CorrosionRate model = bridge.getModel();
    assertNotNull(model, "the corrosion model should be created");

    double rate = model.getCorrectedCorrosionRate();
    assertTrue(rate > 0.0, "corrosion rate should be positive, was " + rate);
    assertTrue(rate < 1000.0, "corrosion rate should be a finite, sane magnitude, was " + rate);

    // The model must have adopted the bridge's in-situ pH (effective-pH override) rather than its own correlation.
    assertEquals(pH, model.getEffectivePH(), 1.0e-6, "the model effective pH should equal the rigorous in-situ pH");
  }

  /**
   * The default reaction data give a pH about 0.9 too high. The bridge must use the molality scale also when the caller
   * did not select it, and must not depend on that choice.
   */
  @Test
  void carbonateBrineUsesMolalityScaleChemistry() {
    NorsokM506ElectrolyteBridge fromDefault = new NorsokM506ElectrolyteBridge(buildBrine(60.0, 50.0));
    fromDefault.run();

    SystemElectrolyteCPAstatoil molal = new SystemElectrolyteCPAstatoil(60.0 + 273.15, 50.0);
    molal.setUseMolalCarbonateChemistry(true);
    molal.addComponent("CO2", 0.10);
    molal.addComponent("water", 0.88);
    molal.addComponent("Na+", 0.01);
    molal.addComponent("Cl-", 0.01);
    molal.chemicalReactionInit();
    molal.createDatabase(true);
    molal.setMixingRule(10);
    molal.setMultiPhaseCheck(true);
    NorsokM506ElectrolyteBridge fromMolal = new NorsokM506ElectrolyteBridge(molal);
    fromMolal.run();

    assertTrue(fromDefault.isMolalityBasis());
    assertTrue(fromDefault.getWarnings().isEmpty());
    assertEquals(3.26, fromDefault.getInSituPH(), 0.02);
    assertEquals(fromMolal.getInSituPH(), fromDefault.getInSituPH(), 1.0e-3);
  }

  /**
   * H2S has reactions outside the carbonate set, so the default data are kept and the result carries a warning.
   */
  @Test
  void sourFluidKeepsDefaultReactionsAndWarns() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(60.0 + 273.15, 50.0);
    fluid.addComponent("CO2", 0.10);
    fluid.addComponent("H2S", 0.01);
    fluid.addComponent("water", 0.87);
    fluid.addComponent("Na+", 0.01);
    fluid.addComponent("Cl-", 0.01);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
    bridge.run();

    assertFalse(bridge.isMolalityBasis());
    assertEquals(1, bridge.getWarnings().size());
    assertTrue(bridge.toJson().contains("too high"));
  }

  /**
   * Verifies that the caller's fluid is not mutated by the bridge (the flash runs on a clone).
   */
  @Test
  void bridgeDoesNotMutateInputFluid() {
    SystemInterface fluid = buildBrine(60.0, 50.0);
    int phasesBefore = fluid.getNumberOfPhases();

    NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
    bridge.run();

    assertEquals(phasesBefore, fluid.getNumberOfPhases(),
        "the input fluid's phase count should be unchanged after run()");
    assertNotNull(bridge.toJson());
  }

  /**
   * Verifies that a dry fluid (no free water) falls back to the model's own pH correlation.
   */
  @Test
  void dryFluidFallsBackToCorrelation() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(60.0 + 273.15, 100.0);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("methane", 0.98);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
    bridge.run();

    assertFalse(bridge.isFreeWaterPresent(), "no free water phase should be present in a dry fluid");
    assertFalse(bridge.isPHFromElectrolyteModel(), "the correlation pH should be used when there is no free water");
    assertNotNull(bridge.getModel());
  }

  /**
   * Isolates the mol/L basis of Sun, Nesic and Woollam (2009), Eqs. (2), (3) and (15), using a prescribed two-litre
   * aqueous inventory. This is a concentration-conversion regression, not an equilibrium or density prediction.
   *
   * @throws ReflectiveOperationException if the private bridge calculation cannot be invoked
   */
  @Test
  void sideriteSaturationUsesSourceMolarBasis() throws ReflectiveOperationException {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 50.0);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("Na+", 3.0);
    fluid.addComponent("Cl-", 3.00396);
    fluid.addComponent("Fe++", 0.002);
    fluid.addComponent("CO3--", 0.00002);
    fluid.setMixingRule(10);
    PhaseInterface aqueous = fluid.getPhase(0);
    double totalMoles = fluid.getTotalNumberOfMoles();
    aqueous.init(totalMoles, aqueous.getNumberOfComponents(), 0, PhaseType.AQUEOUS, 1.0);
    aqueous.setType(PhaseType.AQUEOUS);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    fluid.setNumberOfPhases(1);
    fluid.setBeta(0, 1.0);
    // NeqSim's internal molar-volume unit is 1e-5 m3/mol; prescribe a two-litre phase.
    aqueous.setMolarVolume(2.0e-3 / totalMoles * 1.0e5);
    assertEquals(0.001, aqueous.getComponent("Fe++").getMolarity(aqueous), 1.0e-15);
    assertEquals(0.00001, aqueous.getComponent("CO3--").getMolarity(aqueous), 1.0e-17);

    // The charge-balanced inventory gives I = 1.50301 mol/L. An independent evaluation of source Eq. (15) at
    // 298.15 K gives Ksp = 1.6166116052501879e-9 mol2/L2; the concentration product is 1.0e-8 mol2/L2.
    Method calculation = NorsokM506ElectrolyteBridge.class.getDeclaredMethod("computeFeCO3SaturationRatio",
        SystemInterface.class);
    calculation.setAccessible(true);
    double saturationRatio = ((Double) calculation.invoke(new NorsokM506ElectrolyteBridge(fluid), fluid)).doubleValue();
    assertEquals(1.0e-8 / 1.6166116052501879e-9, saturationRatio, 1.0e-10);
  }

  /**
   * Verifies that a brine containing dissolved iron produces a finite FeCO3 supersaturation ratio and, when
   * supersaturated, applies the protective-film feedback to the corrosion model.
   */
  @Test
  void ironBrineProducesFeCO3SaturationRatio() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(60.0 + 273.15, 50.0);
    fluid.addComponent("CO2", 0.10);
    fluid.addComponent("water", 0.88);
    fluid.addComponent("Na+", 0.01);
    fluid.addComponent("Cl-", 0.005);
    fluid.addComponent("Fe++", 5.0e-5);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    NorsokM506ElectrolyteBridge bridge = new NorsokM506ElectrolyteBridge(fluid);
    bridge.run();

    double sr = bridge.getFeCO3SaturationRatio();
    // Either the ratio was computed (finite) or the ions were not both present in the aqueous phase (-1).
    assertTrue(sr == -1.0 || (!Double.isNaN(sr) && sr >= 0.0),
        "FeCO3 saturation ratio should be -1 or a finite non-negative value, was " + sr);
    // When supersaturated, the model must carry the film feedback.
    if (sr > 1.0) {
      assertTrue(bridge.getModel().getFeCO3SaturationRatio() > 1.0,
          "a supersaturated FeCO3 ratio should be passed to the corrosion model");
      assertTrue(bridge.getModel().calculateFeCO3FilmFactor() < 1.0,
          "supersaturation should give a protective film factor below 1");
    }
    assertNotNull(bridge.toJson());
  }
}
