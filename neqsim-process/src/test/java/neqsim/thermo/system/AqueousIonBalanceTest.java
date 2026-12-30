package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseDesmukhMather;
import neqsim.thermo.phase.PhaseDuanSun;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;

/**
 * Cross-model inventory checks independent of native activity reference states.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AqueousIonBalanceTest extends neqsim.NeqSimTest {
  /**
   * Sets the inventory independently of cached mole fractions.
   *
   * @param species component to update
   * @param amount target amount in mol
   */
  private static void setInventory(ComponentInterface species, double amount) {
    species.addMoles(-species.getNumberOfMolesInPhase());
    species.addMoles(amount);
  }

  /** Mixed-valence salts, neutral cosolvent and phase-local water inventory. */
  @Test
  void waterBasisIsSharedAcrossModels() {
    SystemInterface[] models = {new SystemElectrolyteCPA(), new SystemElectrolyteCPAstatoil(),
        new SystemElectrolyteCPAAdvanced(), new SystemElectrolyteCPAMM(), new SystemFurstElectrolyteEos(),
        new SystemFurstElectrolyteEosMod2004(), new SystemPitzer(), new SystemDesmukhMather(),
        new SystemKentEisenberg()};
    for (SystemInterface model : models) {
      model.addComponent("water", 55.5);
      model.addComponent("Na+", 1.0);
      model.addComponent("Ca++", 0.25);
      model.addComponent("Cl-", 1.5);
      model.addComponent("MEG", 2.0);
      model.setMixingRule("classic");
      model.init(0);
      PhaseInterface phase = model.getPhase(1);
      ComponentInterface water = phase.getComponent("water");
      setInventory(water, 0.5 / water.getMolarMass());
      setInventory(phase.getComponent("Na+"), 1.0);
      setInventory(phase.getComponent("Ca++"), 0.25);
      setInventory(phase.getComponent("Cl-"), 1.5);
      assertEquals(3.5, phase.getIonicStrengthPerKgWater(), 1.0e-12);
      assertEquals(0.0, phase.getChargeResidualPerKgWater(), 1.0e-12);
      if (phase instanceof PhasePitzer || phase instanceof PhaseDesmukhMather) {
        double nativeStrength = phase instanceof PhasePitzer ? ((PhasePitzer) phase).getIonicStrength()
            : ((PhaseDesmukhMather) phase).getIonicStrength();
        double expected = 0.0;
        for (int i = 0; i < phase.getNumberOfComponents(); i++) {
          ComponentInterface species = phase.getComponent(i);
          expected += species.getMolality(phase) * Math.pow(species.getIonicCharge(), 2.0);
        }
        assertEquals(0.5 * expected, nativeStrength, 1.0e-12);
      }
      setInventory(phase.getComponent("Ca++"), 1.0e-18);
      setInventory(phase.getComponent("Cl-"), 1.0);
      assertEquals(4.0e-18, phase.getChargeResidualPerKgWater(), 1.0e-30);
      setInventory(water, 0.0);
      assertThrows(IllegalStateException.class, phase::getIonicStrengthPerKgWater);
    }
  }

  /** The Duan-Sun system restricts component admission, so exercise the inventory API on its phase directly. */
  @Test
  void duanSunPhaseInventory() {
    PhaseDuanSun phase = new PhaseDuanSun();
    phase.addComponent("water", 55.5, 55.5, 0);
    phase.addComponent("Na+", 1.0, 1.0, 1);
    phase.addComponent("Cl-", 1.0, 1.0, 2);
    assertEquals(1.0 / (55.5 * phase.getComponent("water").getMolarMass()), phase.getIonicStrengthPerKgWater(),
        1.0e-12);
    assertEquals(0.0, phase.getChargeResidualPerKgWater(), 0.0);
  }

  /** A zero gas inventory must retain the trace-loading Henry conversion in salt water. */
  @Test
  void pitzerZeroLoadingMatchesTraceLimit() {
    for (String gas : new String[] {"CO2", "hydrogen", "methane"}) {
      SystemPitzer model = new SystemPitzer(298.15, 20.0);
      model.addComponent(gas, 1.0e-12);
      model.addComponent("water", 55.5);
      model.addComponent("Na+", 1.0);
      model.addComponent("Cl-", 1.0);
      model.setMixingRule("classic");
      model.init(0);
      PhaseInterface phase = model.getGeLiquidPhase();
      ComponentInterface species = phase.getComponent(gas);
      double trace = species.fugcoef(phase);
      assertTrue(Double.isFinite(trace) && trace > 0.0);
      species.setx(0.0);
      species.setNumberOfMolesInPhase(0.0);
      assertEquals(1.0, species.fugcoef(phase) / trace, 1.0e-12);
    }
  }
}
