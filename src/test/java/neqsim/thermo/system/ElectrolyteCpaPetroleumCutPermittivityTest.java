package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the permittivity of petroleum cuts and the oil and brine flashes that depend on it (NeqSim-Colab #580).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ElectrolyteCpaPetroleumCutPermittivityTest {
  /** The estimate follows the squared refractive index of liquid hydrocarbons at 20 °C. */
  @Test
  void cutPermittivityFollowsRefractiveIndex() {
    // Molar mass kg/mol, density g/cm3 and sodium-D refractive index: n-hexane, n-decane, cyclohexane, toluene.
    double[][] liquids = {{0.08618, 0.659, 1.3749}, {0.14229, 0.730, 1.4102}, {0.08416, 0.7785, 1.4262},
        {0.09214, 0.867, 1.4961}};
    for (double[] liquid : liquids) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(293.15, 1.0);
      fluid.addTBPfraction("cut", 1.0, liquid[0], liquid[1]);
      ComponentInterface cut = fluid.getPhase(0).getComponent("cut_PC");
      assertEquals(liquid[2] * liquid[2], cut.getDielectricConstant(293.15), 0.04 * liquid[2] * liquid[2]);
      assertEquals(0.0, cut.getDielectricConstantdT(293.15), 0.0);
      assertEquals(0.0, cut.getDielectricConstantdTdT(293.15), 0.0);
    }
  }

  /** The cut keeps its estimate, not the correlation of water, after the mixing rule is set. */
  @Test
  void mixingRuleSetupDoesNotChangeTheCutPermittivity() {
    SystemInterface fluid = oilAndBrine(1.5);
    for (int phase = 0; phase < 2; phase++) {
      assertEquals(2.36, fluid.getPhase(phase).getComponent("C30+_PC").getDielectricConstant(353.15), 0.01);
    }
  }

  /** A heavy cut with brine at low pressure no longer stops with zero permittivity in the oil trial phase. */
  @Test
  void heavyCutWithBrineFlashesAtLowPressure() {
    for (double pressure : new double[] {1.5, 2.5, 5.0}) {
      SystemInterface fluid = oilAndBrine(pressure);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initProperties();
      assertEquals(3, fluid.getNumberOfPhases(), "phases at " + pressure + " bara");
      assertTrue(fluid.hasPhaseType("gas") && fluid.hasPhaseType("oil") && fluid.hasPhaseType("aqueous"));
      assertTrue(fluid.getPhase("oil").getComponent("C30+_PC").getx() > 0.9);
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        double inPhases = 0.0;
        for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
          inPhases += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(i).getx();
        }
        assertEquals(fluid.getComponent(i).getz(), inPhases, 1.0e-8);
      }
      double sodium = fluid.getPhase("aqueous").getComponent("Na+").getx();
      assertEquals(sodium, fluid.getPhase("aqueous").getComponent("Cl-").getx(), 1.0e-10);
      assertEquals(fluid.getComponent("Na+").getz(), sodium * fluid.getBeta(fluid.getPhaseNumberOfPhase("aqueous")),
          1.0e-8);
    }
  }

  /**
   * Creates methane, one heavy cut and concentrated brine at 80 °C.
   *
   * @param pressure pressure in bara
   * @return the fluid, not flashed
   */
  private static SystemInterface oilAndBrine(double pressure) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(353.15, pressure);
    fluid.addComponent("methane", 38.0);
    fluid.addTBPfraction("C30+", 3.0, 0.520, 0.930);
    fluid.addComponent("water", 30.0);
    fluid.addComponent("Na+", 3.0);
    fluid.addComponent("Cl-", 3.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }
}
