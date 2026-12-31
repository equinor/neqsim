package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Phase selection for the simplified SRK-CPA ammonia model in Colab 447.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AmmoniaSrkCpaTest {
  /**
   * Create the reported pure refrigerant.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param rule NeqSim mixing rule
   * @return unflashed ammonia
   */
  private static SystemInterface ammonia(double temperature, double pressure, int rule) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, pressure);
    fluid.addComponent("ammonia", 1.0);
    fluid.setMixingRule(rule);
    return fluid;
  }

  /** Check the superheated compressor suction against the pure ammonia reference EOS. */
  @Test
  void superheatedSuctionIsGas() {
    SystemInterface fluid = ammonia(268.15, 2.9, 10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertEquals(2.32956, fluid.getDensity("kg/m3"), 0.03);
  }

  /**
   * Compare the pressure and the actual phase change with the separate Gao ammonia EOS. Reference pressures in bara
   * were obtained by bisecting the TP gas-liquid transition.
   *
   * @param rule classic or CPA mixing rule
   * @throws Exception if a saturation calculation fails
   */
  @ParameterizedTest
  @ValueSource(ints = {2, 10})
  void bracketsReferenceSaturation(int rule) throws Exception {
    double[][] values = {{253.15, 1.900261}, {263.15, 2.906396}, {268.15, 3.546561}, {273.15, 4.292479},
        {293.15, 8.570401}, {313.15, 15.545338}, {333.15, 26.144938}, {353.15, 41.412962}};
    for (double[] point : values) {
      double pressure = point[1];
      SystemInterface fluid = ammonia(point[0], pressure, rule);
      new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
      assertEquals(pressure, fluid.getPressure(), 0.003 * pressure);
      for (double ratio : new double[] {0.3, 0.99, 1.01}) {
        SystemInterface trial = ammonia(point[0], pressure * ratio, rule);
        new ThermodynamicOperations(trial).TPflash();
        trial.initProperties();
        assertEquals(1, trial.getNumberOfPhases());
        assertEquals(ratio < 1.0, trial.getPhase(0).getType() == PhaseType.GAS);
        double density = trial.getDensity("kg/m3");
        assertTrue(ratio < 1.0 ? density > 0.0 && density < 100.0 : density > 400.0 && density < 800.0);
      }
    }
  }

  /** Registering ammonia must leave methanol's original association parameters unchanged. */
  @Test
  void componentParametersStaySeparate() {
    SystemInterface fluid = ammonia(298.15, 1.0, 10);
    fluid.addComponent("methanol", 1.0);
    assertEquals(5823.0, fluid.getComponent("ammonia").getAssociationEnergy(), 1e-8);
    assertEquals(24591.0, fluid.getComponent("methanol").getAssociationEnergy(), 1e-8);
    assertEquals(0.0161, fluid.getComponent("methanol").getAssociationVolume(), 1e-10);
  }
}
