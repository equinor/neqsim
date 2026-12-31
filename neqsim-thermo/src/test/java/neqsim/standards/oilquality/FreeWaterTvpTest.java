package neqsim.standards.oilquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Wet-oil gas onset from EvenSol/NeqSim-Colab issue 461.
 *
 * @author EvenSol
 * @version 1.0
 */
class FreeWaterTvpTest {
  /**
   * Build the reported SRK oil without preselecting multiphase analysis.
   *
   * @param water added water in mol
   * @return oil with the original dry component amounts
   */
  private SystemInterface feed(double water) {
    SystemInterface oil = new SystemSrkEos(298.15, 10.0);
    oil.addComponent("methane", 0.0007);
    oil.addComponent("ethane", 0.0065);
    oil.addComponent("propane", 0.065);
    oil.addComponent("i-butane", 0.035);
    oil.addComponent("n-butane", 0.055);
    oil.addComponent("i-pentane", 0.06);
    oil.addComponent("n-pentane", 0.15);
    oil.addComponent("n-hexane", 0.11);
    oil.addComponent("n-heptane", 0.11);
    oil.addComponent("n-octane", 0.10);
    oil.addComponent("n-nonane", 0.08);
    oil.addComponent("nC10", 0.23);
    if (water > 0.0) {
      oil.addComponent("water", water);
    }
    oil.setMixingRule("classic");
    oil.setMultiPhaseCheck(false);
    return oil;
  }

  /** Verify both sides of the reported transition and preserve the caller's state. */
  @Test
  void gasOnsetWithFreeWaterIsStableAcrossLoadings() {
    for (double water : new double[] {0.005, 0.010, 0.020}) {
      SystemInterface oil = feed(water);
      Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(oil);
      standard.setReferenceTemperature(37.8, "C");
      double tvp = standard.calculateFreeWaterTVP(1.7, 2.0);
      assertEquals(1.8293, tvp, 1e-4);
      assertEquals(298.15, oil.getTemperature(), 1e-9);
      assertEquals(10.0, oil.getPressure(), 1e-9);
      assertFalse(oil.doMultiPhaseCheck());
      for (double delta : new double[] {-0.001, 0.001}) {
        SystemInterface trial = feed(water);
        trial.setMultiPhaseCheck(true);
        trial.setTemperature(310.95);
        trial.setPressure(tvp + delta);
        new ThermodynamicOperations(trial).TPflash();
        assertTrue(trial.hasPhaseType("aqueous"));
        assertTrue(trial.hasPhaseType("oil"));
        assertEquals(delta < 0.0, trial.hasPhaseType("gas"));
      }
    }
  }

  /** The explicit gas-onset search preserves the earlier two-phase TVP and VPCR4 values. */
  @Test
  void keepsConventionalResultsSeparate() {
    SystemInterface oil = feed(0.020);
    oil.setMultiPhaseCheck(true);
    Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(oil);
    standard.calculate();
    double tvp = standard.getValue("TVP", "bara");
    double vpcr = standard.getRvpResult(Standard_ASTM_D6377.RvpMethod.VPCR4).getValue();
    assertEquals(1.8293, standard.calculateFreeWaterTVP(1.7, 2.0), 1e-4);
    assertEquals(tvp, standard.getValue("TVP", "bara"), 1e-10);
    assertEquals(vpcr, standard.getRvpResult(Standard_ASTM_D6377.RvpMethod.VPCR4).getValue(), 1e-10);
  }

  /** Reject invalid brackets and dissolved-only water instead of returning a pressure endpoint. */
  @Test
  void requiresBracketAndBothLiquids() {
    Standard_ASTM_D6377 wet = new Standard_ASTM_D6377(feed(0.01));
    assertThrows(IllegalArgumentException.class, () -> wet.calculateFreeWaterTVP(2.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> wet.calculateFreeWaterTVP(1.0, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> wet.calculateFreeWaterTVP(2.0, 3.0));
    assertThrows(IllegalArgumentException.class, () -> wet.calculateFreeWaterTVP(1.0, 1.5));
    Standard_ASTM_D6377 dry = new Standard_ASTM_D6377(feed(0.0));
    assertThrows(IllegalArgumentException.class, () -> dry.calculateFreeWaterTVP(1.0, 3.0));
    // For the smallest wet sample, 1 bara vaporizes enough water to lose the separate aqueous phase.
    Standard_ASTM_D6377 lowWater = new Standard_ASTM_D6377(feed(0.005));
    assertThrows(IllegalStateException.class, () -> lowWater.calculateFreeWaterTVP(1.0, 3.0));
    Standard_ASTM_D6377 trace = new Standard_ASTM_D6377(feed(1e-6));
    assertThrows(IllegalStateException.class, () -> trace.calculateFreeWaterTVP(1.0, 3.0));
  }
}
