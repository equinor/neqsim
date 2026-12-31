package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks PC-SAFT with hydrogen bonding against vapour pressures (NeqSim-Colab issue 803).
 *
 * @author NeqSim
 * @version 1.0
 */
class PcSaftAssociationTest {
  /**
   * The references are IAPWS for water and reference equations (CoolProp) for methanol and ethanol. The propanols are
   * from the Antoine equations in the DDB, with the normal boiling points 370.3 and 355.4 K.
   *
   * @param name component name
   * @param temperature temperature in K
   * @param reference vapour pressure in bara
   * @throws Exception if the bubble point is not found
   */
  @ParameterizedTest
  @CsvSource({"water,300,0.03537", "water,350,0.4168", "water,400,2.458", "water,453,9.994", "methanol,337.6,1.01325",
      "ethanol,351.4,1.01325", "1-propanol,370.3,1.01325", "i-propanol,355.4,1.01325"})
  void vapourPressureOfAssociatingFluids(String name, double temperature, double reference) throws Exception {
    SystemInterface fluid = new SystemPCSAFTa(temperature, reference);
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule(1);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    assertEquals(1.0, fluid.getPressure() / reference, 0.06, name + " at " + temperature + " K");
  }

  @Test
  void waterInMethaneIsRightAndCpaIsUnchanged() {
    double pcSaft = waterInGas(new SystemPCSAFTa(298.15, 50.0), 1);
    assertTrue(pcSaft > 700.0 && pcSaft < 1000.0, "ppm " + pcSaft);
    assertEquals(762.7, waterInGas(new SystemSrkCPAstatoil(298.15, 50.0), 10), 8.0);
  }

  private static double waterInGas(SystemInterface fluid, int mixingRule) {
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("water", 0.1);
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    return 1.0e6 * fluid.getPhase(0).getComponent("water").getx();
  }
}
