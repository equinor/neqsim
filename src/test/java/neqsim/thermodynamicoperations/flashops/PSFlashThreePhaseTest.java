package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class PSFlashThreePhaseTest {
  static SystemInterface mixture(double temperature) {
    SystemInterface fluid = new SystemSrkEos(temperature, 25.0);
    fluid.addComponent("methane", 0.65);
    fluid.addComponent("n-hexane", 0.25);
    fluid.addComponent("water", 0.10);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    return fluid;
  }

  @Test
  void recoversThreePhaseTpSplitFromBothSides() {
    SystemInterface reference = mixture(310.0);
    assertEquals(3, reference.getNumberOfPhases());
    for (double temperature : new double[] {285.0, 345.0}) {
      SystemInterface state = mixture(temperature);
      new ThermodynamicOperations(state).PSflash(reference.getEntropy());
      state.init(2);
      assertEquals(25.0, state.getPressure(), 1.0e-10);
      assertEquals(reference.getEntropy(), state.getEntropy(), PSFlash.entropyTolerance(state, reference.getEntropy()));
      assertEquals(310.0, state.getTemperature(), 1.0e-5);
      assertEquals(3, state.getNumberOfPhases());
      for (String phase : new String[] {"gas", "oil", "aqueous"}) {
        assertEquals(reference.getPhase(phase).getBeta(), state.getPhase(phase).getBeta(), 1.0e-8);
      }
    }
  }
}
