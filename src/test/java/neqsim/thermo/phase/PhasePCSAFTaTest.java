package neqsim.thermo.phase;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentPCSAFTa;
import neqsim.thermo.system.SystemPCSAFTa;

/**
 * Checks the PC-SAFT association site balances and their thermodynamic contributions.
 *
 * @author NeqSim
 * @version 1.0
 */
public class PhasePCSAFTaTest {
  static PhasePCSAFTa p;

  @BeforeEach
  void setUp() {
    p = new PhasePCSAFTa();
  }

  @Test
  void testAddcomponent() {
    Assertions.assertEquals(0, p.getNumberOfComponents());

    p.addComponent("ethane", 0, 0, 0);
    Assertions.assertEquals(1, p.getNumberOfComponents());

    p.addComponent("methane", 0, 0, 1);
    Assertions.assertEquals(2, p.getNumberOfComponents());
  }

  /** Check the closed-form 2B solution, the pressure derivative and the pure-fluid fugacity identity. */
  @Test
  void methanolAssociationContributesToHelmholtzPressureAndFugacity() {
    SystemPCSAFTa fluid = new SystemPCSAFTa(300.0, 10.0);
    fluid.addComponent("methanol", 1.0);
    fluid.setMixingRule(1);
    fluid.init(0);
    fluid.init(1);
    for (int root = 0; root < 2; root++) {
      PhasePCSAFTa phase = (PhasePCSAFTa) fluid.getPhase(root);
      ComponentPCSAFTa component = (ComponentPCSAFTa) phase.getComponent(0);
      double delta = phase.cpamix.calcDelta(0, 1, 0, 0, phase, 300.0, 10.0, 1);
      double x = 2.0 / (1.0 + Math.sqrt(1.0 + 4.0 * delta / phase.getMolarVolume()));
      Assertions.assertTrue(x > 0.0 && x < 1.0);
      Assertions.assertArrayEquals(new double[] {x, x}, component.getXsite(), 1e-10);
      double moles = phase.getNumberOfMolesInPhase();
      Assertions.assertEquals(2.0 * moles * (1.0 - x), phase.getHcpatot(), 1e-10);
      double physical = phase.F_HC_SAFT() + phase.F_DISP1_SAFT() + phase.F_DISP2_SAFT();
      Assertions.assertEquals(moles * (2.0 * Math.log(x) - x + 1.0), phase.getF() - physical, 1e-10);
      Assertions.assertEquals(10.0, phase.calcPressure(), 1e-7);
      PhasePCSAFTa perturbed = phase.clone();
      double h = 1e-5;
      perturbed.setMolarVolume(phase.getMolarVolume() * (1.0 + h));
      perturbed.volInit();
      double plus = perturbed.getF();
      perturbed.setMolarVolume(phase.getMolarVolume() * (1.0 - h));
      perturbed.volInit();
      Assertions.assertEquals((plus - perturbed.getF()) / (2.0 * h * phase.getTotalVolume()), phase.dFdV(), 1e-7);
      double z = phase.getZ();
      Assertions.assertEquals(phase.getF() / moles + z - 1.0 - Math.log(z),
          Math.log(component.getFugacityCoefficient()), 1e-8);
    }
  }

  /**
   * Check distinct vapour and liquid solutions with one compatible partner per site, since PC-SAFT uses two sites (2B)
   * for water.
   */
  @Test
  void waterAssociatesOnBothLowPressureRoots() {
    SystemPCSAFTa fluid = new SystemPCSAFTa(300.0, 0.05);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(1);
    fluid.init(0);
    fluid.init(1);
    Assertions.assertTrue(fluid.getPhase(0).getZ() > 0.9);
    Assertions.assertTrue(fluid.getPhase(1).getZ() < 0.01);
    for (int root = 0; root < 2; root++) {
      PhasePCSAFTa phase = (PhasePCSAFTa) fluid.getPhase(root);
      double delta = phase.cpamix.calcDelta(0, 1, 0, 0, phase, 300.0, 0.05, 1);
      double x = 2.0 / (1.0 + Math.sqrt(1.0 + 4.0 * delta / phase.getMolarVolume()));
      Assertions.assertArrayEquals(new double[] {x, x}, ((ComponentPCSAFTa) phase.getComponent(0)).getXsite(), 1e-10);
      Assertions.assertTrue(phase.FCPA() < 0.0);
      Assertions.assertEquals(0.05, phase.calcPressure(), 1e-8);
    }
  }

  /** Each site has one compatible water partner and one compatible methanol partner. */
  @Test
  void waterMethanolSitesIncludeCrossAssociation() {
    SystemPCSAFTa fluid = new SystemPCSAFTa(280.0, 10.0);
    fluid.addComponent("water", 0.5);
    fluid.addComponent("methanol", 0.5);
    fluid.setMixingRule(1);
    fluid.init(0);
    fluid.init(1);
    for (int root = 0; root < 2; root++) {
      PhasePCSAFTa phase = (PhasePCSAFTa) fluid.getPhase(root);
      for (int i = 0; i < 2; i++) {
        double sum = 0.0;
        for (int j = 0; j < 2; j++) {
          ComponentPCSAFTa partner = (ComponentPCSAFTa) phase.getComponent(j);
          double delta = phase.cpamix.calcDelta(0, 1, i, j, phase, 280.0, 10.0, 2);
          sum += partner.getNumberOfMolesInPhase() * partner.getXsite()[0] * delta;
        }
        for (double x : ((ComponentPCSAFTa) phase.getComponent(i)).getXsite()) {
          Assertions.assertEquals(1.0, x * (1.0 + sum / phase.getTotalVolume()), 1e-10);
        }
      }
      Assertions.assertEquals(10.0, phase.calcPressure(), 1e-7);
    }
  }
}
