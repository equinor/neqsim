package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class TSFlashCoexistenceTest {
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
      }
    }
  }

  @Test
  void reportsUnreachableEntropy() {
    SystemInterface fluid = new SystemSrkEos(300.0, 30.0);
    fluid.addComponent("methane", 1.0);
    assertThrows(IllegalStateException.class, () -> new ThermodynamicOperations(fluid).TSflash(1e10));
  }
}
