package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class TSFlashCoexistenceTest {
  /** Check the saturated endpoints, interior splits and repeated flashes from either side. */
  @Test
  void recoversQualityFromEitherSideOfSaturation() throws Exception {
    SystemInterface reference = new SystemSrkEos(300.0, 10.0);
    reference.addComponent("propane", 3.7);
    reference.setMixingRule(2);
    new ThermodynamicOperations(reference).bubblePointPressureFlash(false);
    reference.init(3);
    double sl = reference.getPhase(1).getEntropy("J/molK");
    double sv = reference.getPhase(0).getEntropy("J/molK");
    for (double factor : new double[] {0.9, 1.1}) {
      for (double quality : new double[] {0.0, 0.01, 0.5, 0.99, 1.0}) {
        SystemInterface result = reference.clone();
        result.setPressure(reference.getPressure() * factor);
        ThermodynamicOperations ops = new ThermodynamicOperations(result);
        ops.TPflash();
        double target = sl + quality * (sv - sl);
        ops.TSflash(target, "J/molK");
        boolean twoPhase = quality > 0.0 && quality < 1.0;
        assertEquals(twoPhase ? 2 : 1, result.getNumberOfPhases());
        assertEquals(reference.getPressure(), result.getPressure(), 1e-6);
        if (twoPhase) {
          assertEquals(quality, result.getBeta(0), 1e-6);
        } else {
          assertEquals(reference.getPhase(quality == 0.0 ? 1 : 0).getType(), result.getPhase(0).getType());
        }
        assertEquals(target, result.getEntropy("J/molK"), 1e-8);
        assertEquals(3.7, result.getTotalNumberOfMoles(), 1e-12);
        assertNotEquals(result.getPhaseIndex(0), result.getPhaseIndex(1), "Distinct slots for phase reappearance");
        ops.TSflash((sl + sv) * 0.5, "J/molK");
        assertEquals(2, result.getNumberOfPhases());
        assertEquals(0.5, result.getBeta(0), 1e-8);
      }
    }
  }

  /** Pure liquid and vapor specifications outside the coexistence interval still select the TP root. */
  @Test
  void recoversSinglePhasePressureAcrossSaturation() {
    for (double pressure : new double[] {5.0, 25.0}) {
      SystemInterface fluid = new SystemSrkEos(300.0, pressure);
      fluid.addComponent("propane", 1.0);
      fluid.setMixingRule(2);
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.init(3);
      double entropy = fluid.getEntropy();
      fluid.setPressure(pressure == 5.0 ? 25.0 : 5.0);
      ops.TSflash(entropy);
      assertEquals(pressure, fluid.getPressure(), 1e-5);
      assertEquals(1, fluid.getNumberOfPhases());
      assertEquals(entropy, fluid.getEntropy(), 1e-8);
    }
  }

  /** Infeasible targets must fail explicitly. */
  @Test
  void reportsUnreachableEntropy() {
    SystemInterface fluid = new SystemSrkEos(300.0, 30.0);
    fluid.addComponent("methane", 1.0);
    assertThrows(IllegalStateException.class, () -> new ThermodynamicOperations(fluid).TSflash(1e10));
  }
}
