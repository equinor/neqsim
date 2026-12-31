package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Phase set of brine with hydrocarbons in the multiphase flash of electrolyte CPA.
 */
public class TPmultiflashIonicStabilityTrialTest extends neqsim.NeqSimTest {
  /**
   * The stability analysis tries water before the heavy hydrocarbon and stops at the first unstable trial. In these
   * states that trial duplicated the aqueous phase, was rejected, and the flash returned gas and oil as one phase of
   * 123 kg/m3 at 50 bara. The analysis must go on to the hydrocarbon trial.
   */
  @Test
  @DisplayName("gas, oil and brine: the oil phase is found after a rejected aqueous trial")
  public void gasOilBrineKeepsTheOilPhase() {
    double[][] states = {{313.15, 50.0, 0.0, 3.5, 0.103}, {313.15, 200.0, 0.0, 3.5, 0.220},
        {313.15, 200.0, 30.0, 3.0, 0.208}, {353.15, 20.0, 50.0, 5.0, 0.063}};
    for (double[] state : states) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(state[0], state[1]);
      fluid.addComponent("methane", 40.0);
      fluid.addComponent("ethane", 4.0);
      fluid.addComponent("propane", 2.0);
      fluid.addComponent("n-heptane", 4.0);
      fluid.addComponent("nC10", 4.0);
      addBrine(fluid, state[2], state[3]);
      new ThermodynamicOperations(fluid).TPflash();

      String label = state[0] + " K, " + state[1] + " bara, MEG " + state[2] + ", NaCl " + state[3];
      assertEquals(3, fluid.getNumberOfPhases(), label);
      assertTrue(fluid.hasPhaseType(PhaseType.GAS), label);
      assertTrue(fluid.hasPhaseType(PhaseType.OIL), label);
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), label);
      assertEquals(state[4], fluid.getPhase(PhaseType.OIL).getBeta(), 0.01, label + ": oil fraction");
      for (String component : new String[] {"methane", "nC10", "water"}) {
        double reference = fluid.getPhase(0).getFugacity(component);
        for (int phase = 1; phase < 3; phase++) {
          assertEquals(reference, fluid.getPhase(phase).getFugacity(component), 1.0e-4 * reference,
              label + ": fugacity of " + component + " in phase " + phase);
        }
      }
    }
  }

  /**
   * Without a gas phase the flash seeds a vapour trial, which converged to a copy of the ion-free aqueous phase. Only
   * one copy received the ions; the other stayed as a salt-free water phase (fraction 0.0014) with a water fugacity of
   * 0.0379 bara against 0.0338 bara in the brine.
   */
  @Tag("slow")
  @Test
  @DisplayName("oil and brine without gas: one aqueous phase")
  public void oilAndBrineHaveOneAqueousPhase() {
    for (double saltWeightPercent : new double[] {3.5, 15.0}) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(300.0, 100.0);
      fluid.addComponent("n-heptane", 10.0);
      addBrine(fluid, 0.0, saltWeightPercent);
      new ThermodynamicOperations(fluid).TPflash();

      assertEquals(2, fluid.getNumberOfPhases(), "NaCl " + saltWeightPercent + " wt%");
      assertTrue(fluid.hasPhaseType(PhaseType.OIL));
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
      double oilWater = fluid.getPhase(PhaseType.OIL).getFugacity("water");
      double brineWater = fluid.getPhase(PhaseType.AQUEOUS).getFugacity("water");
      assertEquals(brineWater, oilWater, 1.0e-5 * brineWater, "water fugacity");
      assertTrue(fluid.getPhase(PhaseType.OIL).getComponent("Na+").getx() < 1.0e-20);
    }
  }

  /**
   * Add 1 kg water with MEG and NaCl, set mixing rule 10 and enable the multiphase check.
   *
   * @param fluid fluid holding the hydrocarbons
   * @param megWeightPercent MEG as weight percent of water and MEG
   * @param saltWeightPercent NaCl as weight percent of water and NaCl
   */
  private static void addBrine(SystemInterface fluid, double megWeightPercent, double saltWeightPercent) {
    fluid.addComponent("water", 1.0 / 0.01801528);
    if (megWeightPercent > 0.0) {
      fluid.addComponent("MEG", megWeightPercent / (100.0 - megWeightPercent) / 0.06207);
    }
    double salt = saltWeightPercent / (100.0 - saltWeightPercent) / 0.05844;
    fluid.addComponent("Na+", salt);
    fluid.addComponent("Cl-", salt);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
  }
}
